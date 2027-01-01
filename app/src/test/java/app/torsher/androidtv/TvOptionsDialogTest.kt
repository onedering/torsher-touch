package app.torsher.androidtv

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-w960dp-h540dp-land")
class TvOptionsDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun unverifiedProfileLocksShelfControlsWhilePlayerOptionsCanBeSaved() {
        var saved: TvOptions? = null
        compose.setContent {
            TvOptionsDialog(TvOptions(), close = {}) { saved = it }
        }

        node(R.string.tv_shelves_unverified).assertIsDisplayed()
        node(R.string.tv_watch_next).assertIsNotEnabled()
        node(R.string.tv_own_channel).assertIsNotEnabled()
        node(R.string.tv_auto_intro).performScrollTo().performClick()
        node(R.string.tv_hyperhdr_save).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(TvOptions(intro = true), saved) }
    }

    private fun node(resourceId: Int) = compose.onNodeWithText(compose.activity.getString(resourceId))
}
