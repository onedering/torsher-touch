package app.torsher.androidtv

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import java.io.EOFException
import java.io.FilterInputStream
import java.net.SocketTimeoutException
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal data class HyperHdrSettings(
    val enabled: Boolean,
    val host: String,
    val fastCapture: Boolean = false,
    val preferFlat: Boolean = true,
) {
    fun save(context: Context) {
        context.getSharedPreferences("hyperhdr", Context.MODE_PRIVATE).edit {
            putString("host", host)
            putBoolean("sdrTexture", fastCapture)
            putBoolean("preferFlat", preferFlat)
            putBoolean("enabled", enabled && isHyperHdrHost(host))
        }
    }

    companion object {
        fun load(context: Context): HyperHdrSettings {
            val prefs = context.getSharedPreferences("hyperhdr", Context.MODE_PRIVATE)
            val host = prefs.getString("host", "").orEmpty()
            return HyperHdrSettings(prefs.getBoolean("enabled", false) && isHyperHdrHost(host), host,
                // Retire the pre-adaptive fast path on upgrade. SDR remains opt-in.
                prefs.getBoolean("sdrTexture", false), prefs.getBoolean("preferFlat", true))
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
internal const val FRAME_REPLY_MS = 6_000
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

// Read in short slices so a slow frame acknowledgement cannot block a pause for six seconds.
internal fun Socket.lightingInput(job: Job?, maxWaitMs: Int) = object : FilterInputStream(getInputStream()) {
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        val deadline = System.nanoTime() + maxWaitMs * 1_000_000L
        while (true) {
            try {
                return super.read(bytes, offset, length)
            } catch (e: SocketTimeoutException) {
                if (job?.isActive != true || soTimeout != READ_SLICE_MS || System.nanoTime() >= deadline) throw e
            }
        }
    }
}
private const val READ_SLICE_MS = 250
private const val TIMEOUT_MS = 1500
private const val HANDSHAKE_TIMEOUT_MS = 3500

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
internal class HyperHdrConnection(socket: Socket, val lease: LightingLease? = null, job: Job? = null) {
    private val input = socket.lightingInput(job, FRAME_REPLY_MS).buffered()
    private val output = socket.getOutputStream()
    private var transaction = 0
    private var sent = false

    private fun request(command: String, data: JSONObject = JSONObject(), timeout: Int = TIMEOUT_MS): JSONObject {
        data.put("command", command).put("tan", ++transaction)
        output.write((data.toString() + "\n").toByteArray())
        val limit = System.nanoTime() + timeout * 1_000_000L
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            if (bytes.size() >= 256 * 1024 || (bytes.size() % 1024 == 0 && System.nanoTime() > limit)) {
                throw IOException("HyperHDR response limit")
            }
            when (val c = input.read()) {
                -1 -> throw EOFException()
                10 -> break
                else -> bytes.write(c)
            }
        }
        val response = JSONObject(bytes.toString("UTF-8"))
        if (!response.optBoolean("success") || response.optString("command") != command ||
            response.optInt("tan") != transaction) throw IOException("HyperHDR rejected request")
        return response
    }

    fun handshake() {
        val system = request("sysinfo", timeout = HANDSHAKE_TIMEOUT_MS).optJSONObject("info")?.optJSONObject("hyperhdr")
        if (system?.optString("version").isNullOrBlank()) throw IOException("Missing HyperHDR version")
        val sources = request("serverinfo", timeout = HANDSHAKE_TIMEOUT_MS).getJSONObject("info").getJSONArray("priorities")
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

    fun image(rgb: ByteArray) {
        require(rgb.size == HDR_WIDTH * HDR_HEIGHT * 3)
        verifyAfterStall()
        // The receiver may have accepted the image even if the acknowledgement is lost.
        sent = true
        lease?.pending = true
        request("image", JSONObject()
            .put("origin", lease?.origin ?: TV_ORIGIN).put("priority", PRIORITY).put("duration", FRAME_LEASE_MS)
            .put("format", "rgb").put("imagewidth", HDR_WIDTH).put("imageheight", HDR_HEIGHT)
            .put("imagedata", Base64.encodeToString(rgb, Base64.NO_WRAP)), FRAME_REPLY_MS)
    }

    fun clear() {
        verifyAfterStall()
        if (!sent || lease?.pending == false) return
        request("clear", JSONObject().put("priority", PRIORITY))
        sent = false
        lease?.pending = false
    }
}

internal suspend fun checkHyperHdr(host: String): Boolean = withHyperHdr(host) { }

internal suspend fun withHyperHdr(host: String, lease: LightingLease? = null, send: suspend (HyperHdrConnection) -> Unit): Boolean {
    if (!isHyperHdrHost(host)) return false
    return withContext(Dispatchers.IO) {
        try {
            Socket().use { socket ->
                socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, 19444), TIMEOUT_MS)
                val receiver = HyperHdrConnection(socket, lease, currentCoroutineContext()[Job])
                receiver.handshake()
                socket.soTimeout = READ_SLICE_MS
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
    private var preferFlat: Boolean,
    private val open: () -> Socket = { Socket() },
) {
    suspend fun stream(json: HyperHdrConnection, run: suspend (Boolean, (HyperHdrFrame) -> Unit) -> Unit) {
        if (preferFlat && isHyperHdrHost(host)) {
            var registered = false
            try {
                open().use { socket ->
                    socket.soTimeout = TIMEOUT_MS
                    socket.tcpNoDelay = true
                    socket.connect(InetSocketAddress(host, HYPERHDR_FLAT_PORT), TIMEOUT_MS)
                    val flat = HyperHdrFlat(socket.lightingInput(currentCoroutineContext()[Job], FRAME_REPLY_MS),
                        socket.getOutputStream(), FRAME_REPLY_MS, json.lease?.origin ?: TV_ORIGIN)
                    currentCoroutineContext().ensureActive()
                    flat.register()
                    registered = true
                    socket.soTimeout = READ_SLICE_MS
                    whileStreaming({
                        json.verifyAfterStall()
                        if (json.lease?.pending != false) flat.clear()
                        json.lease?.pending = false
                    }) {
                        currentCoroutineContext().ensureActive()
                        run(true) { frame ->
                            json.verifyAfterStall()
                            json.lease?.pending = true
                            flat.image(frame)
                        }
                    }
                }
                return
            } catch (failure: IOException) {
                currentCoroutineContext().ensureActive()
                preferFlat = false
                // After a streaming error recheck ownership on a fresh JSON connection.
                if (registered) throw failure
            }
        }
        currentCoroutineContext().ensureActive()
        run(false) { frame -> json.image(frame.rgb) }
    }
}
