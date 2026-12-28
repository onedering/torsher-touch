package app.torsher.androidtv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w1000dp-h700dp")
class VrPanelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun panelRoutesToExistingDestinationsAndTracksLibraryAndProfile() {
        val route = mutableStateOf("/mine?section=continue")
        val selections = mutableListOf<TouchAction>()
        compose.setContent { VrPanel(route.value) { selections.add(it) } }

        compose.onNodeWithText("Library").assertIsSelected()
        for (label in listOf("Home", "Discover", "Search", "Library", "Profile")) {
            compose.onNodeWithText(label).assertIsDisplayed().performClick()
        }
        compose.runOnIdle {
            assertEquals(
                listOf(TouchAction.Home, TouchAction.Discover, TouchAction.Search, TouchAction.Library, TouchAction.Profile),
                selections,
            )
            route.value = "/profile"
        }
        compose.onNodeWithText("Profile").assertIsSelected()
    }

    @Config(qualifiers = "ru-w412dp-h700dp")
    @Test fun narrowPanelKeepsLocalizedNamesForIconTargets() {
        var selected: TouchAction? = null
        compose.setContent {
            Box(Modifier.width(360.dp)) { VrPanel("/search") { selected = it } }
        }

        compose.onNodeWithContentDescription("Поиск").assertIsSelected()
        compose.onNodeWithContentDescription("Библиотека").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(TouchAction.Library, selected) }
    }

    @Test fun smallPanelScrollsToTheLastDestination() {
        var selected: TouchAction? = null
        compose.setContent {
            Box(Modifier.width(260.dp)) { VrPanel("/") { selected = it } }
        }

        compose.onNodeWithContentDescription("Profile").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(TouchAction.Profile, selected) }
    }

    @Test fun cinemaControlsSwitchModeAndDelegateTheActiveCommands() {
        val immersive = mutableStateOf(false)
        val scale = mutableIntStateOf(100)
        var centers = 0
        var browses = 0
        compose.setContent {
            VrCinemaControls(
                immersive = immersive.value,
                scalePercent = scale.intValue,
                canShrink = scale.intValue > 100,
                canEnlarge = true,
                onEnter = { immersive.value = true },
                onShrink = { scale.intValue -= 10 },
                onEnlarge = { scale.intValue += 10 },
                onRecenter = { centers++ },
                onBrowse = { browses++ },
                onExit = { immersive.value = false },
            )
        }

        compose.onNodeWithText("Browse").performClick()
        compose.onNodeWithText("Screen").assertDoesNotExist()
        compose.onNodeWithText("Cinema").performClick()
        compose.onNodeWithText("Center in front of me").assertDoesNotExist()
        compose.onNodeWithText("Screen").performClick()
        compose.onNodeWithContentDescription("Make screen smaller").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Make screen larger").performClick()
        compose.onNodeWithText("110%").assertIsDisplayed()
        compose.onNodeWithContentDescription("Make screen smaller").performClick()
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.onNodeWithText("Center in front of me").performClick()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Center in front of me").assertDoesNotExist()
        compose.onNodeWithText("Screen").performClick()
        compose.onNodeWithText("Browse").performClick()
        compose.onNodeWithText("Center in front of me").assertDoesNotExist()
        compose.onNodeWithText("Screen").performClick()
        compose.onNodeWithText("Return to panel").performClick()
        compose.onNodeWithText("Cinema").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, centers)
            assertEquals(2, browses)
        }
    }
}
