package app.torsher.androidtv

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal data class HyperHdrSettings(
    val enabled: Boolean,
    val host: String,
    val fastCapture: Boolean = false,
    val preferFlat: Boolean = true,
    val lowPower: Boolean = false,
    val matchFrames: Boolean = false,
) {
    fun save(context: Context) {
        context.getSharedPreferences("hyperhdr", Context.MODE_PRIVATE).edit {
            putString("host", host)
            putBoolean("sdrTexture", fastCapture)
            putBoolean("preferFlat", preferFlat)
            putBoolean("lowPower", lowPower)
            putBoolean("matchFrames", matchFrames && !lowPower)
            putBoolean("enabled", enabled && isHyperHdrHost(host))
        }
    }

    companion object {
        fun load(context: Context): HyperHdrSettings {
            val prefs = context.getSharedPreferences("hyperhdr", Context.MODE_PRIVATE)
            val host = prefs.getString("host", "").orEmpty()
            val lowPower = prefs.getBoolean("lowPower", false)
            return HyperHdrSettings(
                enabled = prefs.getBoolean("enabled", false) && isHyperHdrHost(host),
                host = host,
                // Retire the pre-adaptive fast path on upgrade. SDR remains opt-in.
                fastCapture = prefs.getBoolean("sdrTexture", false),
                preferFlat = prefs.getBoolean("preferFlat", true),
                lowPower = lowPower,
                matchFrames = !lowPower && prefs.getBoolean("matchFrames", false),
            )
        }
    }
}

// Never follow redirects or resolve a hostname supplied by a server page.
internal fun isHyperHdrHost(host: String): Boolean {
    val parts = host.split('.')
    if (parts.size != 4) return false
    val octets = parts.map {
        if (it.length !in 1..3 || it.any { c -> c !in '0'..'9' } ||
            (it.length > 1 && it.startsWith('0')) || it.toInt() > 255) return false
        it.toInt()
    }
    return octets[0] == 10 || (octets[0] == 172 && octets[1] in 16..31) ||
        (octets[0] == 192 && octets[1] == 168)
}

internal const val HDR_WIDTH = 48
internal const val HDR_HEIGHT = 27
internal const val PRIORITY = 150
// Includes decoder backoff and stalls on Wi-Fi. Never refresh the timer with a stale frame.
internal const val FRAME_LEASE_MS = 60_000
internal const val TV_ORIGIN = "Torsher Touch TV"

/** Ephemeral label for reconnects. A second TV using the same priority must be left alone. */
internal class LightingLease(private val clockMs: () -> Long = android.os.SystemClock::elapsedRealtime) {
    val origin = "$TV_ORIGIN #${UUID.randomUUID().toString().take(12)}"
    private var lastFrameAt = clockMs()
    var pending = false
        set(value) {
            if (value) lastFrameAt = clockMs()
            field = value
        }

    fun expired(): Boolean = pending && clockMs() - lastFrameAt >= FRAME_LEASE_MS

    fun owns(source: JSONObject): Boolean =
        pending && source.optString("origin").substringBefore('@') == origin
}

/** Release on intentional stop, but let the receiver hold the last frame during a transport failure. */
internal suspend fun <T> whileStreaming(clear: () -> Unit, stream: suspend () -> T): T {
    var failed = false
    try {
        return stream()
    } catch (e: IOException) {
        failed = true
        throw e
    } catch (e: JSONException) {
        failed = true
        throw e
    } finally {
        if (!failed || !currentCoroutineContext().isActive) clear()
    }
}

internal class LightingReplyTimeout(initialMs: Int) {
    var millis = initialMs
        private set

    fun acknowledged(elapsedMs: Long) {
        val target = (elapsedMs.coerceIn(0L, 8000L) * 3 + 250).coerceIn(3500L, 8000L).toInt()
        millis = maxOf(target, millis * 7 / 8)
    }

    fun expired() {
        millis = (millis * 2).coerceAtMost(8000)
    }
}

// Quick control replies must not shrink a frame deadline learned before reconnecting.
internal class LightingReplyTimeouts(initialMs: Int = 3500) {
    val command = LightingReplyTimeout(initialMs)
    val frame = LightingReplyTimeout(initialMs)
}

// One deadline for the entire reply. Short socket read slices let cancellation interrupt an ACK.
internal class LightingExchange(
    source: InputStream,
    private val timeouts: LightingReplyTimeouts,
    private val job: Job? = null,
    private val nowNs: () -> Long = System::nanoTime,
) {
    private var deadline = 0L
    private var usable = true
    private var cleaningUp = false

    val input: InputStream = object : FilterInputStream(source) {
        override fun read(): Int {
            val byte = ByteArray(1)
            return if (read(byte, 0, 1) == -1) -1 else byte[0].toInt() and 0xff
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            while (true) {
                checkDeadline()
                try {
                    return super.read(bytes, offset, length)
                } catch (e: SocketTimeoutException) {
                    if (job == null) throw e
                }
            }
        }
    }

    fun <T> request(isFrame: Boolean = false, write: () -> Unit, read: () -> T): T {
        if (!cleaningUp) job?.ensureActive()
        if (!usable) throw IOException("A failed HyperHDR exchange requires a fresh connection")
        usable = false
        write()
        val timeout = if (isFrame) timeouts.frame else timeouts.command
        val started = nowNs()
        deadline = started + timeout.millis * 1_000_000L
        try {
            val result = read()
            checkDeadline()
            timeout.acknowledged((nowNs() - started) / 1_000_000)
            usable = true
            return result
        } catch (e: SocketTimeoutException) {
            timeout.expired()
            throw e
        }
    }

    fun cleanup(clear: () -> Unit): Boolean {
        if (!usable) return false // An unread reply could be mistaken for the clear acknowledgement.
        cleaningUp = true
        try {
            clear()
        } finally {
            cleaningUp = false
        }
        return true
    }

    private fun checkDeadline() {
        if (!cleaningUp) job?.ensureActive()
        if (nowNs() - deadline >= 0) throw SocketTimeoutException("HyperHDR reply timeout")
    }
}

private const val READ_SLICE_MS = 250
private const val CONNECT_TIMEOUT_MS = 2000

internal fun packRgb(pixels: IntArray, rgb: ByteArray) {
    require(rgb.size == pixels.size * 3)
    var index = 0
    for (pixel in pixels) {
        rgb[index++] = (pixel ushr 16).toByte()
        rgb[index++] = (pixel ushr 8).toByte()
        rgb[index++] = pixel.toByte()
    }
}

/** HyperHDR's newline-delimited JSON service. One request in flight, no frame queue. */
internal class HyperHdrConnection(
    socket: Socket,
    val lease: LightingLease? = null,
    job: Job? = null,
    timeouts: LightingReplyTimeouts = LightingReplyTimeouts(),
    nowNs: () -> Long = System::nanoTime,
) {
    private val exchange = LightingExchange(socket.getInputStream(), timeouts, job, nowNs)
    private val input = exchange.input.buffered()
    private val output = socket.getOutputStream()
    private var transaction = 0
    private var sent = false

    private fun request(command: String, data: JSONObject = JSONObject()): JSONObject {
        data.put("command", command).put("tan", ++transaction)
        return exchange.request(isFrame = command == "image", write = {
            output.write((data.toString() + "\n").toByteArray())
        }) {
            val bytes = java.io.ByteArrayOutputStream()
            while (true) {
                if (bytes.size() >= 256 * 1024) throw IOException("HyperHDR response limit")
                when (val c = input.read()) {
                    -1 -> throw EOFException()
                    10 -> break
                    else -> bytes.write(c)
                }
            }
            val response = JSONObject(bytes.toString("UTF-8"))
            if (!response.optBoolean("success") || response.optString("command") != command ||
                response.optInt("tan") != transaction) throw IOException("HyperHDR rejected request")
            response
        }
    }

    fun handshake() {
        val system = request("sysinfo").optJSONObject("info")?.optJSONObject("hyperhdr")
        if (system?.optString("version").isNullOrBlank()) throw IOException("Missing HyperHDR version")
        val sources = request("serverinfo").getJSONObject("info").getJSONArray("priorities")
        sent = false
        for (i in 0 until sources.length()) {
            val source = sources.getJSONObject(i)
            if (source.optInt("priority") == PRIORITY && source.optBoolean("active")) {
                if (lease?.owns(source) != true) throw IOException("HyperHDR priority occupied")
                sent = true
            }
        }
        if (!sent) lease?.pending = false
    }

    // Another source may have claimed this priority while the decoder was idle for a minute.
    fun verifyAfterStall() {
        if (lease?.expired() == true) handshake()
    }

    fun image(rgb: ByteArray, isCurrent: () -> Boolean = { true }): Boolean {
        require(rgb.size == HDR_WIDTH * HDR_HEIGHT * 3)
        verifyAfterStall()
        if (!isCurrent()) return false
        // The receiver may have accepted the image even if the acknowledgement is lost.
        sent = true
        lease?.pending = true
        request("image", JSONObject()
            .put("origin", lease?.origin ?: TV_ORIGIN).put("priority", PRIORITY).put("duration", FRAME_LEASE_MS)
            .put("format", "rgb").put("imagewidth", HDR_WIDTH).put("imageheight", HDR_HEIGHT)
            .put("imagedata", Base64.encodeToString(rgb, Base64.NO_WRAP)))
        return true
    }

    fun clear() {
        exchange.cleanup {
            verifyAfterStall()
            if (!sent || lease?.pending == false) return@cleanup
            request("clear", JSONObject().put("priority", PRIORITY))
            sent = false
            lease?.pending = false
        }
    }

    fun clearFlat(flat: HyperHdrFlat) {
        exchange.cleanup {
            verifyAfterStall()
            if (lease?.pending != false && flat.clear()) lease?.pending = false
        }
    }
}

internal suspend fun checkHyperHdr(host: String): Boolean = withHyperHdr(host) { }

internal suspend fun withHyperHdr(
    host: String,
    lease: LightingLease? = null,
    timeouts: LightingReplyTimeouts = LightingReplyTimeouts(),
    send: suspend (HyperHdrConnection) -> Unit,
): Boolean {
    if (!isHyperHdrHost(host)) return false
    return withContext(Dispatchers.IO) {
        try {
            Socket().use { socket ->
                socket.soTimeout = READ_SLICE_MS
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, 19444), CONNECT_TIMEOUT_MS)
                val receiver = HyperHdrConnection(socket, lease, currentCoroutineContext()[Job], timeouts)
                receiver.handshake()
                currentCoroutineContext().ensureActive()
                whileStreaming(receiver::clear) { send(receiver) }
            }
            true
        } catch (_: IOException) {
            false
        } catch (_: JSONException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}

/** Always validate the JSON endpoint and priority first. Never send a frame twice. */
internal class LightingTransport(
    private val host: String,
    private val preferFlat: Boolean,
    private val clockMs: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val open: () -> Socket = { Socket() },
) {
    private val flatTimeouts = LightingReplyTimeouts()
    private var retryAt: Long? = null
    private var retryDelay = 15_000L

    private fun canTryFlat(): Boolean = preferFlat && isHyperHdrHost(host) &&
        (retryAt?.let { clockMs() >= it } ?: true)

    suspend fun stream(json: HyperHdrConnection, run: suspend (Boolean, (HyperHdrFrame) -> Boolean) -> Unit) {
        if (canTryFlat()) {
            var registered = false
            try {
                open().use { socket ->
                    socket.soTimeout = READ_SLICE_MS
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(host, HYPERHDR_FLAT_PORT), CONNECT_TIMEOUT_MS)
                    val exchange = LightingExchange(socket.getInputStream(), flatTimeouts, currentCoroutineContext()[Job])
                    val flat = HyperHdrFlat(exchange, socket.getOutputStream(), json.lease?.origin ?: TV_ORIGIN)
                    flat.register()
                    registered = true
                    whileStreaming({ json.clearFlat(flat) }) {
                        currentCoroutineContext().ensureActive()
                        run(true) { frame ->
                            json.verifyAfterStall()
                            if (!frame.isCurrent()) false else {
                                json.lease?.pending = true
                                flat.image(frame)
                                retryDelay = 15_000L
                                true
                            }
                        }
                    }
                }
                return
            } catch (failure: IOException) {
                currentCoroutineContext().ensureActive()
                retryAt = clockMs() + retryDelay
                retryDelay = (retryDelay * 2).coerceAtMost(120_000L)
                // After a streaming error recheck ownership on a fresh JSON connection.
                if (registered) throw failure
            }
        }
        currentCoroutineContext().ensureActive()
        run(false) { frame ->
            // Reconnect between requests, leaving the last acknowledged frame in place.
            if (canTryFlat()) throw IOException("Retry HyperHDR FlatBuffers")
            json.image(frame.rgb, frame::isCurrent)
        }
    }
}
