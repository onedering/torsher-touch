package app.torsher.androidtv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h800dp")
class TouchMotionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun posterGrowsForPointerRemoteAndTouchAndReturnsToRest() {
        val source = MutableInteractionSource()
        compose.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(Modifier.size(160.dp).posterFeedback(source).testTag("art"))
            }
        }
        fun bounds() = compose.onNodeWithTag("art").fetchSemanticsNode().boundsInRoot
        val rest = bounds()
        val hover = HoverInteraction.Enter()
        val focus = FocusInteraction.Focus()
        val press = PressInteraction.Press(Offset.Zero)
        for ((enter, exit) in listOf(
            hover to HoverInteraction.Exit(hover),
            focus to FocusInteraction.Unfocus(focus),
            press to PressInteraction.Cancel(press),
        )) {
            compose.runOnIdle { source.tryEmit(enter) }
            compose.waitForIdle()
            val active = bounds()
            assertTrue(active.width > rest.width)
            assertEquals(rest.center.x, active.center.x, 1f)
            assertEquals(rest.center.y, active.center.y, 1f)
            compose.runOnIdle { source.tryEmit(exit) }
            compose.waitForIdle()
            assertEquals(rest.width, bounds().width, 1f)
        }
    }
}
