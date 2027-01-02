package app.torsher.androidtv

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LaunchMotionTest {
    @Test fun firstLauncherEntryGetsMotionOnEachPlatform() {
        val categories = listOf(
            Intent.CATEGORY_LAUNCHER,
            Intent.CATEGORY_LEANBACK_LAUNCHER,
            "com.oculus.intent.category.2D",
        )
        for (category in categories) {
            val motion = LaunchMotion()
            val launch = Intent(Intent.ACTION_MAIN).addCategory(category)
            assertTrue(motion.takeLaunch(launch, restored = false))
            assertFalse(motion.takeLaunch(launch, restored = false))
        }
    }

    @Test fun restoredActivityDoesNotAnimate() {
        val motion = LaunchMotion()
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        assertFalse(motion.takeLaunch(launch, restored = true))
        assertFalse(motion.takeLaunch(launch, restored = false))
    }

    @Test fun contentIntentDoesNotAnimateOrLeaveMotionPending() {
        val motion = LaunchMotion()
        val title = Uri.parse("touch://title/42")
        assertFalse(motion.takeLaunch(Intent(Intent.ACTION_VIEW, title), restored = false))
        assertFalse(motion.takeLaunch(Intent(Intent.ACTION_MAIN), restored = false))
        assertFalse(LaunchMotion().takeLaunch(Intent(Intent.ACTION_MAIN, title), restored = false))
    }

    @Config(sdk = [25])
    @Test fun legacyMotionHonorsAnimatorScale() {
        val context = RuntimeEnvironment.getApplication()
        val resolver = context.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        assertFalse(launchAnimationsEnabled(context))
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        assertTrue(launchAnimationsEnabled(context))
    }
}
