package app.torsher.androidtv

import android.graphics.Bitmap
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Only sample the decoder's surface. Never copy the Activity, controls or system UI. */
internal class HyperHdrSync(
    private val surface: SurfaceView,
    private val scope: CoroutineScope,
    private val texture: TextureView,
    private val onSlowTexture: () -> Unit,
) {
    private val session = Mutex()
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
        running = scope.launch(Dispatchers.IO) {
            // A fast seek or resume must not let the previous session clear the new one.
            session.withLock { sync(settings.host, fast) }
        }
    }

    private suspend fun sync(host: String, fast: Boolean) {
        val bitmap = createBitmap(HDR_WIDTH, HDR_HEIGHT)
        val pixels = IntArray(HDR_WIDTH * HDR_HEIGHT)
        // PixelCopy completion can resume capture even when the TV UI thread is busy.
        val copyThread = if (fast) null else HandlerThread("HyperHdrPixelCopy").apply { start() }
        try {
            val callbackHandler = copyThread?.let { Handler(it.looper) }
            val budget = TextureCaptureBudget()
            var backoff = 2000L
            while (currentCoroutineContext().isActive) {
                withHyperHdr(host) { receiver ->
                    val stats = HyperHdrStats(fast)
                    streamLatestFrames(capture = {
                        val start = System.nanoTime()
                        val status = when {
                            callbackHandler != null -> videoSampleStatus(surface, bitmap, callbackHandler)
                            copyTextureSample(texture, bitmap) -> {
                                if (budget.overloaded(System.nanoTime() - start)) {
                                    // A cancelled collector must never change the next video's output.
                                    withContext(Dispatchers.Main.immediate) {
                                        ensureActive()
                                        onSlowTexture()
                                    }
                                    return@streamLatestFrames null
                                }
                                PixelCopy.SUCCESS
                            }
                            else -> PixelCopy.ERROR_SOURCE_INVALID
                        }
                        if (status != PixelCopy.SUCCESS) {
                            if (!isTransientVideoSampleError(status)) delay(500L)
                            return@streamLatestFrames null
                        }
                        val captureNs = System.nanoTime() - start
                        bitmap.getPixels(pixels, 0, HDR_WIDTH, 0, 0, HDR_WIDTH, HDR_HEIGHT)
                        // The sender may still own the previous frame.
                        val rgb = ByteArray(pixels.size * 3).also { packRgb(pixels, it) }
                        HyperHdrFrame(rgb, captureNs)
                    }) { frame ->
                        val start = System.nanoTime()
                        receiver.image(frame.rgb)
                        stats.acknowledged(frame.captureNs, start, System.nanoTime())
                        backoff = 2000L
                    }
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        } finally {
            copyThread?.quitSafely()
        }
    }
}

/** getBitmap runs on the UI thread. Allow one startup hiccup, never sustained stalls. */
internal class TextureCaptureBudget {
    private var slow = 0
    fun overloaded(elapsedNs: Long): Boolean {
        slow = if (elapsedNs >= 20_000_000L) slow + 1 else 0
        return slow >= 2 || elapsedNs >= 100_000_000L
    }
}

internal data class HyperHdrFrame(val rgb: ByteArray, val captureNs: Long)

/** Only timings from this process are shown after playback, never images or addresses. */
internal class HyperHdrStats(private val fast: Boolean) {
    data class Sample(val fastCapture: Boolean, val captureMs: Int, val sendMs: Int, val fpsTenths: Int)
    companion object {
        @Volatile var last: Sample? = null
            private set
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
            (totalSend / count / 1_000_000).toInt(), (10_000_000_000L * count / elapsed).toInt())
        startNs = nowNs
        totalCapture = 0
        totalSend = 0
        count = 0
    }
}

internal suspend fun copyTextureSample(view: TextureView, target: Bitmap): Boolean =
    withContext(Dispatchers.Main.immediate) {
        if (!view.isShown || !view.isAvailable) return@withContext false
        view.getBitmap(target)
        true
    }

/** Capture at most 10 times/s. A slow acknowledgement only keeps the newest successful sample. */
internal suspend fun streamLatestFrames(
    capture: suspend () -> HyperHdrFrame?,
    send: suspend (HyperHdrFrame) -> Unit,
) {
    flow {
        while (currentCoroutineContext().isActive) {
            val start = System.nanoTime()
            capture()?.let { emit(it) }
            val elapsedMs = (System.nanoTime() - start) / 1_000_000L
            delay((100L - elapsedMs).coerceAtLeast(0L))
        }
    }.conflate().collect { frame ->
        currentCoroutineContext().ensureActive()
        send(frame)
    }
}

internal fun isTransientVideoSampleError(status: Int): Boolean =
    status == PixelCopy.ERROR_SOURCE_NO_DATA || status == PixelCopy.ERROR_TIMEOUT

internal suspend fun copyVideoSample(surface: SurfaceView, target: Bitmap): Boolean =
    videoSampleStatus(surface, target, Handler(Looper.getMainLooper())) == PixelCopy.SUCCESS

private suspend fun videoSampleStatus(surface: SurfaceView, target: Bitmap, callbackHandler: Handler): Int {
    val source = withContext(Dispatchers.Main.immediate) {
        if (surface.isShown) surface.holder.surface.takeIf { it.isValid } else null
    } ?: return PixelCopy.ERROR_SOURCE_INVALID
    return suspendCancellableCoroutine { result ->
        try {
            PixelCopy.request(source, target, { status -> result.resume(status) }, callbackHandler)
        } catch (_: IllegalArgumentException) {
            // Surface may be destroyed between isValid and the request.
            result.resume(PixelCopy.ERROR_SOURCE_INVALID)
        }
    }
}
