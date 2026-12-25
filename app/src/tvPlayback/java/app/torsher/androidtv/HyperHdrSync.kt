package app.torsher.androidtv

import android.graphics.Bitmap
import android.os.Handler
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
            session.withLock {
                val bitmap = createBitmap(HDR_WIDTH, HDR_HEIGHT)
                val pixels = IntArray(HDR_WIDTH * HDR_HEIGHT)
                var backoff = 2000L
                while (isActive) {
                    withHyperHdr(settings.host) { receiver ->
                        val stats = HyperHdrStats(fast)
                        streamLatestFrames(capture = {
                            val start = System.nanoTime()
                            val copied = if (fast) copyTextureSample(texture, bitmap) else copyVideoSample(surface, bitmap)
                            if (copied) {
                                stats.captureNs = System.nanoTime() - start
                                bitmap.getPixels(pixels, 0, HDR_WIDTH, 0, 0, HDR_WIDTH, HDR_HEIGHT)
                                // The sender may still own the previous frame.
                                ByteArray(pixels.size * 3).also { packRgb(pixels, it) }
                            } else null
                        }) { rgb ->
                            val start = System.nanoTime()
                            receiver.image(rgb)
                            stats.acknowledged(start, System.nanoTime())
                            backoff = 2000L
                        }
                    }
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(30_000L)
                }
            }
        }
    }
}

/** Only timings from this process are shown after playback, never images or addresses. */
internal class HyperHdrStats(private val fast: Boolean) {
    data class Sample(val fastCapture: Boolean, val captureMs: Int, val sendMs: Int, val fpsTenths: Int)
    companion object {
        @Volatile var last: Sample? = null
            private set
    }

    @Volatile var captureNs = 0L
    private var startNs: Long? = null
    private var count = 0
    private var totalCapture = 0L
    private var totalSend = 0L

    fun acknowledged(sentNs: Long, nowNs: Long) {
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

/** Capture at most 10 times/s. A slow acknowledgement only keeps the newest sample. */
internal suspend fun streamLatestFrames(
    capture: suspend () -> ByteArray?,
    send: suspend (ByteArray) -> Unit
) {
    flow {
        while (currentCoroutineContext().isActive) {
            val start = System.nanoTime()
            val frame = capture()
            emit(frame)
            val elapsedMs = (System.nanoTime() - start) / 1_000_000L
            delay(if (frame == null) 500L else (100L - elapsedMs).coerceAtLeast(0L))
        }
    }.conflate().collect { frame ->
        currentCoroutineContext().ensureActive()
        if (frame != null) send(frame)
    }
}

internal suspend fun copyVideoSample(surface: SurfaceView, target: Bitmap): Boolean {
    val source = withContext(Dispatchers.Main.immediate) {
        if (surface.isShown) surface.holder.surface.takeIf { it.isValid } else null
    } ?: return false
    return suspendCancellableCoroutine { result ->
        try {
            PixelCopy.request(source, target, { status ->
                result.resume(status == PixelCopy.SUCCESS)
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            // Surface may be destroyed between isValid and the request.
            result.resume(false)
        }
    }
}
