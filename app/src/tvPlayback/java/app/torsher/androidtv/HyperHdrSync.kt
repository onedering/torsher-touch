package app.torsher.androidtv

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import androidx.core.graphics.createBitmap
import androidx.core.view.isVisible
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Only sample the decoder's surface. Never copy the Activity, controls or system UI. */
internal class HyperHdrSync(
    private val surface: SurfaceView,
    private val scope: CoroutineScope,
    private val texture: TextureView,
    private val player: () -> NativePlayer,
) {
    private val session = Mutex()
    private val lease = LightingLease()
    private var running: Job? = null
    private var playing = false
    private var foreground = false

    fun playback(active: Boolean) {
        playing = active
        reconcile()
    }

    fun foreground(active: Boolean) {
        foreground = active
        reconcile()
    }

    private fun reconcile() {
        if (!foreground || !playing) {
            running?.cancel()
            running = null
            return
        }
        if (running?.isActive == true) return
        val settings = HyperHdrSettings.load(surface.context)
        if (!settings.enabled) return
        val fast = texture.isVisible
        val clock = player().frameClock()
        val events = if (settings.matchFrames) player().frameEvents() else null
        running = scope.launch(Dispatchers.IO) {
            // A fast seek or resume must not let the previous session clear the new one.
            session.withLock { sync(settings, fast, clock, events) }
        }
    }

    private suspend fun sync(settings: HyperHdrSettings, fast: Boolean, clock: () -> NativeFrame?,
                             events: StateFlow<NativeFrame?>?) {
        val transport = LightingTransport(settings.host, settings.preferFlat)
        val replyTimeouts = LightingReplyTimeouts()
        val cadence = LightingCadence(settings.lowPower, settings.matchFrames)
        val budget = TextureCaptureBudget()
        val standard = createBitmap(HDR_WIDTH, HDR_HEIGHT)
        var bitmap = standard
        val target = CaptureTarget()
        val diagnostics = LightingStatus().also { HyperHdrStats.start(it) }
        val pixels = IntArray(HDR_WIDTH * HDR_HEIGHT)
        // Sequential delivery never overwrites a sample that is still in flight.
        val sequential = settings.lowPower || settings.matchFrames
        val reusableRgb = if (sequential) ByteArray(pixels.size * 3) else null
        val copyThread = if (!fast && Build.VERSION.SDK_INT < 34) {
            HandlerThread("HyperHdrPixelCopy").apply { start() }
        } else null
        try {
            val handler = copyThread?.let { Handler(it.looper) }
            var backoff = 2000L
            var nextPoll = 0L
            val gate = VideoSampleGate()

            suspend fun capture(): HyperHdrFrame? {
                val now = monotonicMs()
                var rendered: Int? = null
                if (now >= nextPoll) {
                    val progress = withContext(Dispatchers.Main.immediate) { player().videoProgress() }
                    progress?.let { cadence.observe(now, it.renderedFrames, it.droppedFrames) }
                    rendered = progress?.renderedFrames
                    nextPoll = now + 500
                }
                if (cadence.isSuspended(now)) {
                    diagnostics.issue = LightingStatus.Issue.OVERLOAD
                    return null
                }
                val wait = gate.next(clock(), System.nanoTime(), rendered) ?: return null
                if (wait > 0) delay(wait)
                val start = System.nanoTime()
                diagnostics.copyStarted()
                val textureCopyNs = if (fast) copyTextureSampleNs(texture, bitmap) else null
                val status = when {
                    !fast -> videoSampleStatus(surface, bitmap, handler)
                    textureCopyNs != null -> PixelCopy.SUCCESS
                    else -> PixelCopy.ERROR_SOURCE_INVALID
                }
                val captureNs = System.nanoTime() - start
                if (!fast) cadence.captured(captureNs)
                if (textureCopyNs != null) cadence.captured(textureCopyNs)
                if (textureCopyNs != null && budget.overloaded(textureCopyNs)) {
                    withContext(Dispatchers.Main.immediate) {
                        ensureActive()
                        player().useDirectSurface()
                    }
                    return null
                }
                if (status != PixelCopy.SUCCESS) {
                    diagnostics.copyFailed(status)
                    // Some GPU drivers cannot convert an HDR buffer into an 8-bit target.
                    // Only change the tiny copy destination, never the decoder output.
                    if (!fast && Build.VERSION.SDK_INT >= 26 && target.record(status)) {
                        bitmap = if (target.halfFloat) createBitmap(HDR_WIDTH, HDR_HEIGHT, Bitmap.Config.RGBA_F16)
                            else standard
                    }
                    gate.retry()
                    if (!isTransientVideoSampleError(status)) delay(500L)
                    return null
                }
                target.record(status)
                diagnostics.copied()
                bitmap.getPixels(pixels, 0, HDR_WIDTH, 0, 0, HDR_WIDTH, HDR_HEIGHT)
                val rgb = reusableRgb ?: ByteArray(pixels.size * 3)
                packRgb(pixels, rgb)
                return HyperHdrFrame(rgb, captureNs, start)
            }

            while (currentCoroutineContext().isActive) {
                val connected = withHyperHdr(settings.host, lease, replyTimeouts) { receiver ->
                    transport.stream(receiver) { flat, send ->
                        diagnostics.connected()
                        val stats = HyperHdrStats(fast, flat)
                        streamLatestFrames(
                            interval = { cadence.intervalMs(monotonicMs()).coerceAtMost(500L) },
                            sequential = sequential,
                            frameEvents = events,
                            capture = ::capture,
                        ) { frame ->
                            val start = System.nanoTime()
                            if (send(frame)) {
                                diagnostics.sent()
                                stats.acknowledged(frame.captureNs, start, System.nanoTime())
                                backoff = 2000L
                            }
                        }
                    }
                }
                if (!connected) diagnostics.issue = LightingStatus.Issue.CONNECTION
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        } finally {
            copyThread?.quitSafely()
            // Cancellation can land during reconnect backoff with no open socket to clear.
            if (lease.pending) withContext(NonCancellable) {
                withHyperHdr(settings.host, lease) { /* handshake only reclaims this TV's own input */ }
            }
        }
    }
}

private const val MAX_FRAME_AGE_NS = 1_000_000_000L

private fun monotonicMs() = System.nanoTime() / 1_000_000L

/** Media3 announces a frame just before release. Wait off the playback thread, never enqueue copies. */
internal class VideoSampleGate {
    private var last: NativeFrame? = null
    private var rendered: Int? = null
    private var sampledSincePoll = false

    fun next(frame: NativeFrame?, nowNs: Long, renderedCount: Int? = null): Long? {
        val advanced = renderedCount != null && renderedCount > (rendered ?: renderedCount)
        val sampled = sampledSincePoll
        if (renderedCount != null) {
            rendered = renderedCount
            sampledSincePoll = false
        }
        if (frame == null || frame === last || nowNs - frame.releaseNs >= MAX_FRAME_AGE_NS) {
            // Some decoders keep rendering without timely frame metadata. Once per
            // progress sample at most, and never during a pause, seek reset or stall.
            return if (advanced && !sampled) 0L else null
        }
        sampledSincePoll = true
        last = frame
        val ahead = frame.releaseNs - nowNs
        return if (ahead in 1..50_000_000L) (ahead + 999_999L) / 1_000_000L else 0
    }

    fun retry() { last = null }
}

/** getBitmap runs on the UI thread. Allow one startup hiccup, never sustained stalls. */
internal class TextureCaptureBudget {
    private val costs = CaptureCostWindow()

    fun overloaded(elapsedNs: Long): Boolean {
        costs.record(elapsedNs)
        return costs.consecutiveSlowCopies >= 2 || costs.overBudget
    }
}

internal data class HyperHdrFrame(
    val rgb: ByteArray,
    val captureNs: Long,
    val sampledAtNs: Long = System.nanoTime(),
) {
    fun isCurrent(): Boolean = System.nanoTime() - sampledAtNs < MAX_FRAME_AGE_NS
}

/** Only timings from this process are shown after playback, never images or addresses. */
internal class HyperHdrStats(private val fast: Boolean, private val flat: Boolean = false) {
    data class Sample(val fastCapture: Boolean, val captureMs: Int, val sendMs: Int, val fpsTenths: Int, val flat: Boolean = false)
    companion object {
        @Volatile var last: Sample? = null
            private set
        @Volatile var status: LightingStatus? = null
            private set

        fun start(session: LightingStatus) {
            last = null
            status = session
        }
    }

    private var startNs: Long? = null
    private var count = 0
    private var totalCapture = 0L
    private var totalSend = 0L

    fun acknowledged(captureNs: Long, sentNs: Long, nowNs: Long) {
        val start = startNs
        if (start == null) {
            startNs = nowNs
            return
        }
        count++
        totalCapture += captureNs
        totalSend += nowNs - sentNs
        val elapsed = nowNs - start
        if (elapsed < 2_000_000_000L) return
        last = Sample(fast, (totalCapture / count / 1_000_000).toInt(),
            (totalSend / count / 1_000_000).toInt(), (10_000_000_000L * count / elapsed).toInt(), flat)
        startNs = nowNs
        totalCapture = 0
        totalSend = 0
        count = 0
    }
}

internal suspend fun copyTextureSample(view: TextureView, target: Bitmap): Boolean =
    copyTextureSampleNs(view, target) != null

private suspend fun copyTextureSampleNs(view: TextureView, target: Bitmap): Long? =
    withContext(Dispatchers.Main.immediate) {
        if (!view.isShown || !view.isAvailable) return@withContext null
        val started = System.nanoTime()
        view.getBitmap(target)
        System.nanoTime() - started
    }

/** A slow acknowledgement only keeps the newest successful sample. */
internal suspend fun streamLatestFrames(
    interval: () -> Long = { 100L },
    sequential: Boolean = false,
    frameEvents: StateFlow<NativeFrame?>? = null,
    capture: suspend () -> HyperHdrFrame?,
    send: suspend (HyperHdrFrame) -> Unit,
) {
    val samples = flow {
        var previous: NativeFrame? = null
        while (currentCoroutineContext().isActive) {
            // Wait for a new frame rather than polling at a fixed multiple of the film rate.
            // With a slow receiver only the latest Media3 timestamp survives.
            if (frameEvents != null) {
                val latest = frameEvents.value
                if (latest != null && latest !== previous) previous = latest
                else withTimeoutOrNull(500L) {
                    previous = frameEvents.first { it != null && it !== previous }
                }
            }
            val start = System.nanoTime()
            capture()?.let { emit(it) }
            val elapsedMs = (System.nanoTime() - start) / 1_000_000L
            // Even a copy that exceeded its entire budget must yield some GPU time to playback.
            val period = interval()
            delay((period - elapsedMs).coerceAtLeast(if (elapsedMs >= period) period / 4 else 1L))
        }
    }
    // With no flow buffer, emit suspends until send completes. On slow receivers
    // this saves PixelCopy work and prevents discarded captures on low-end TVs.
    val frames = if (sequential) samples else samples.conflate()
    frames.collect { frame ->
        currentCoroutineContext().ensureActive()
        if (frame.isCurrent()) send(frame)
    }
}

internal fun isTransientVideoSampleError(status: Int): Boolean =
    status == PixelCopy.ERROR_SOURCE_NO_DATA || status == PixelCopy.ERROR_TIMEOUT

internal suspend fun copyVideoSample(surface: SurfaceView, target: Bitmap): Boolean =
    videoSampleStatus(surface, target, Handler(Looper.getMainLooper())) == PixelCopy.SUCCESS

private suspend fun videoSampleStatus(surface: SurfaceView, target: Bitmap, callbackHandler: Handler?): Int {
    val source = withContext(Dispatchers.Main.immediate) {
        if (surface.isShown) surface.holder.surface.takeIf { it.isValid } else null
    } ?: return PixelCopy.ERROR_SOURCE_INVALID
    return suspendCancellableCoroutine { result ->
        try {
            // Android HWUI downsamples the decoder buffer directly into a 48 × 27 GPU render target.
            // No GL effect or extra compositor is inserted between the decoder and the HDR display.
            if (Build.VERSION.SDK_INT >= 34) {
                val request = PixelCopy.Request.Builder.ofSurface(source).setDestinationBitmap(target).build()
                PixelCopy.request(request, Dispatchers.IO.asExecutor()) { result.resume(it.status) }
            } else {
                PixelCopy.request(source, target, { result.resume(it) }, requireNotNull(callbackHandler))
            }
        } catch (_: IllegalArgumentException) {
            // Surface may be destroyed between isValid and the request.
            result.resume(PixelCopy.ERROR_SOURCE_INVALID)
        }
    }
}
