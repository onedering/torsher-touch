package app.torsher.androidtv

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnPreDraw
import kotlin.math.roundToInt

internal class LaunchMotion {
    private var firstLaunch = true

    fun takeLaunch(intent: Intent, restored: Boolean): Boolean {
        val first = firstLaunch
        firstLaunch = false
        return first && !restored && intent.action == Intent.ACTION_MAIN && intent.data == null
    }

    fun install(activity: Activity, root: ViewGroup, restored: Boolean, canShow: () -> Boolean) {
        if (!takeLaunch(activity.intent, restored)) return

        fun allowed() = !activity.isFinishing && !activity.isInPictureInPictureMode &&
            canShow() && launchAnimationsEnabled(activity)

        if (!allowed()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            installSystemExit(activity, ::allowed)
        } else {
            root.doOnPreDraw {
                if (allowed()) showLegacyExit(root)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun installSystemExit(activity: Activity, allowed: () -> Boolean) {
        activity.splashScreen.setOnExitAnimationListener { splash ->
            activity.splashScreen.clearOnExitAnimationListener()
            if (allowed()) reveal(splash, splash.iconView, splash::remove) else splash.remove()
        }
    }

    private fun showLegacyExit(root: ViewGroup) {
        val mark = ImageView(root.context).apply { setImageResource(R.drawable.touch_mark) }
        val size = (216 * root.resources.displayMetrics.density).roundToInt()
        val cover = FrameLayout(root.context).apply {
            setBackgroundResource(R.color.background)
            addView(mark, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            measure(
                View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, root.width, root.height)
        }
        // The overlay only draws; touches and remote focus go to the activity underneath.
        root.overlay.add(cover)
        reveal(cover, mark) { root.overlay.remove(cover) }
    }

    private fun reveal(cover: View, mark: View?, remove: () -> Unit) {
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val opacity = it.animatedValue as Float
                cover.alpha = opacity
                val scale = 0.94f + 0.06f * opacity
                mark?.scaleX = scale
                mark?.scaleY = scale
            }
            doOnEnd { remove() }
            start()
        }
    }

    companion object {
        val process = LaunchMotion()
    }
}

internal fun launchAnimationsEnabled(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ValueAnimator.areAnimatorsEnabled()
    else Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
