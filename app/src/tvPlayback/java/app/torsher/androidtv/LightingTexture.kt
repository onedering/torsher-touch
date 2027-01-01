package app.torsher.androidtv

import android.view.Gravity
import android.view.TextureView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.isVisible

/** Reuse the player's aspect-ratio calculation, even when the SurfaceView is invisible. */
internal class LightingTexture(private val surface: VideoSurface) {
    val view = TextureView(surface.context)

    init {
        view.isVisible = false
        view.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)
        surface.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            if (view.isVisible) matchSize(r - l, b - t)
        }
    }

    private fun matchSize(w: Int, h: Int) {
        if (w > 0 && h > 0 && (view.layoutParams.width != w || view.layoutParams.height != h)) {
            view.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }
    }

    fun select(settings: HyperHdrSettings): TextureView? {
        val useTexture = settings.enabled && !settings.lowPower && !settings.matchFrames &&
            settings.fastCapture && view.isHardwareAccelerated
        surface.visibility = if (useTexture) View.INVISIBLE else View.VISIBLE
        view.isVisible = useTexture
        if (useTexture) matchSize(surface.width, surface.height)
        return if (useTexture) view else null
    }

    fun hideOutput() {
        view.isVisible = false
        surface.isVisible = false
    }
}
