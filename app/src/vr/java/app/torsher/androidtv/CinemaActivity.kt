package app.torsher.androidtv

import android.app.Activity
import android.content.Context
import androidx.core.graphics.withScale
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

/** Media3 owns video. Only the transparent Android controls and captions go into this surface. */
private class CinemaLayer(context: Context) : FrameLayout(context) {
    var failure: () -> Unit = {}
    var target: Surface? = null
        set(value) {
            field = value
            invalidate()
        }
    private var down: Long? = null

    // Hardware acceleration can update a child display list without redrawing this parent.
    // Repost the overlay only for changed content, including WebView controls and captions.
    @androidx.annotation.RequiresApi(26)
    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        if (this.target != null) invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val output = target ?: return
        if (!output.isValid || width == 0 || height == 0) return
        try {
            val ui = output.lockHardwareCanvas()
            try {
                ui.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                ui.withScale(ui.width.toFloat() / this@CinemaLayer.width, ui.height.toFloat() / this@CinemaLayer.height) {
                    super.dispatchDraw(ui)
                }
            } finally {
                output.unlockCanvasAndPost(ui)
            }
        } catch (_: IllegalArgumentException) {
            post(failure)
        } catch (_: IllegalStateException) {
            post(failure)
        } catch (_: Surface.OutOfResourcesException) {
            post(failure)
        }
    }

    fun pointer(action: Int, x: Float, y: Float) {
        if (target == null || !x.isFinite() || !y.isFinite()) return
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_HOVER_ENTER || action == MotionEvent.ACTION_HOVER_MOVE ||
            action == MotionEvent.ACTION_HOVER_EXIT) {
            val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
            val position = MotionEvent.PointerCoords().also { it.x = x * width; it.y = y * height }
            val hover = MotionEvent.obtain(now, now, action, 1, arrayOf(pointer), arrayOf(position),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
            try {
                dispatchGenericMotionEvent(hover)
            } finally {
                hover.recycle()
            }
            return
        }
        if (action == MotionEvent.ACTION_DOWN) down = now
        val event = MotionEvent.obtain(down ?: return, now, action, x * width, y * height, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            dispatchTouchEvent(event)
        } finally {
            event.recycle()
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) down = null
        }
    }
}

class CinemaActivity : ComponentActivity() {
    private var owner: QuestHeadset? = null
    private var session: VrSession? = null
    private lateinit var controls: CinemaLayer
    private var closing = false
    private var attached = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val panel = QuestHeadset.take() ?: return finish()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        controls = CinemaLayer(this).apply { failure = ::failed }
        setContentView(controls)
        if (!panel.attach(this, controls)) return finish()
        owner = panel
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (owner?.consumeBack() != true) leave() }
        })
        try {
            System.loadLibrary("openxr_loader")
            System.loadLibrary("torsher_vr")
        } catch (_: UnsatisfiedLinkError) {
            failed()
            return
        }
        val renderer = VrSession(this)
        session = renderer
        thread(name = "Touch-OpenXR") {
            try {
                renderer.run(this)
            } catch (_: UnsatisfiedLinkError) {
                runOnUiThread { failed() }
            } finally {
                runOnUiThread { complete() }
            }
        }
        controls.postDelayed({ if (!attached && !closing) failed() }, 12_000)
    }

    internal fun adjust(
        aspect: Float, size: Float, recenter: Boolean, visible: Boolean,
        format: VrFormat, width: Int, height: Int, browsing: Boolean, surfaceFlip: Boolean,
    ) {
        if (!closing) session?.configure(
            aspect, size, recenter, visible, format.projection.nativeCode, format.stereo.nativeCode,
            format.packing == VrPacking.Full, format.swapEyes, width, height, browsing, format.orientation.nativeCode, surfaceFlip,
        )
    }

    internal fun capabilities(stereo: Boolean, panorama: Boolean, curve: Boolean, flip: Boolean, defaultFlip: Boolean) {
        owner?.capabilities(stereo, panorama, curve, flip, defaultFlip)
    }

    internal fun surfaces(video: Surface?, ui: Surface?) {
        if (closing && video != null) return
        if (ui != null) {
            val canvas = ui.lockHardwareCanvas()
            try { canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR) }
            finally { ui.unlockCanvasAndPost(canvas) }
        }
        controls.target = ui
        attached = ui != null
        owner?.output(video)
    }

    internal fun pointer(action: Int, x: Float, y: Float) {
        if (!closing) {
            if (action == MotionEvent.ACTION_DOWN) owner?.interaction()
            controls.pointer(action, x, y)
        }
    }

    internal fun back() {
        if (!closing) onBackPressedDispatcher.onBackPressed()
    }

    internal fun scaleChanged(value: Float) { owner?.scaleChanged(value) }

    internal fun failed() {
        if (!closing) owner?.unavailable()
        leave()
    }

    internal fun leave() {
        if (closing) return
        closing = true
        session?.stop()
        complete()
    }

    private fun complete() {
        closing = true
        session = null
        if (::controls.isInitialized) controls.target = null
        owner?.detach(this)
        owner = null
        if (!isFinishing && !isDestroyed) finish()
    }

    override fun onPause() {
        if (!closing) owner?.background()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        owner?.foreground()
    }

    override fun onDestroy() {
        leave()
        super.onDestroy()
    }
}

/** JNI callbacks are serialized on the UI thread. Only surface hand-off blocks the XR thread. */
internal class VrSession(private val cinema: CinemaActivity) {
    external fun run(activity: Activity)
    external fun stop()
    external fun configure(
        aspect: Float, size: Float, recenter: Boolean, videoVisible: Boolean,
        projection: Int, stereo: Int, full: Boolean, swap: Boolean, width: Int, height: Int, browsing: Boolean,
        orientation: Int, surfaceFlip: Boolean,
    )

    fun capabilities(stereo: Boolean, panorama: Boolean, curve: Boolean, flip: Boolean, defaultFlip: Boolean) =
        cinema.runOnUiThread { cinema.capabilities(stereo, panorama, curve, flip, defaultFlip) }

    fun surfaces(video: Surface?, ui: Surface?) {
        val swap = FutureTask<Unit> { cinema.surfaces(video, ui) }
        cinema.runOnUiThread(swap)
        swap.get()
    }
    fun pointer(action: Int, x: Float, y: Float) = cinema.runOnUiThread { cinema.pointer(action, x, y) }
    fun back() = cinema.runOnUiThread { cinema.back() }
    fun scaleChanged(scale: Float) = cinema.runOnUiThread { cinema.scaleChanged(scale) }
    fun failure(reason: String) = cinema.runOnUiThread {
        android.util.Log.w("TouchXR", reason.take(160))
        cinema.failed()
    }
}
