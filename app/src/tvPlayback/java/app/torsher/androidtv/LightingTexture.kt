package app.torsher.androidtv

import android.view.Gravity
import android.view.TextureView
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout

/** Reuse the player's aspect-ratio calculation, even when the SurfaceView is invisible. */
internal class LightingTexture(private val surface: VideoSurface) : TextureView(surface.context) {
    init {
        visibility = GONE
        layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)
        surface.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            if (visibility == VISIBLE) matchSize(r - l, b - t)
        }
    }

    private fun matchSize(w: Int, h: Int) {
        if (w > 0 && h > 0 && (layoutParams.width != w || layoutParams.height != h)) {
            layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }
    }

    fun select(settings: HyperHdrSettings): TextureView? {
        val useTexture = settings.enabled && settings.fastCapture && isHardwareAccelerated
        surface.visibility = if (useTexture) INVISIBLE else VISIBLE
        visibility = if (useTexture) VISIBLE else GONE
        if (useTexture) matchSize(surface.width, surface.height)
        return if (useTexture) this else null
    }

    fun hideOutput() {
        visibility = GONE
        surface.visibility = GONE
    }
}
