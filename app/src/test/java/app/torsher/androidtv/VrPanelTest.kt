package app.torsher.androidtv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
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
        compose.onNodeWithText("3D & VR").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(TouchAction.VrCatalog, selections.last())
            route.value = "/vr"
        }
        compose.onNodeWithText("3D & VR").assertIsSelected()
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

    @Test fun playerOrientationCanBeRecoveredOutsideTheImmersiveView() {
        val supported = mutableStateOf(false)
        val enabled = mutableStateOf(true)
        compose.setContent {
            VrCinemaControls(
                immersive = false, scalePercent = 100, canShrink = true, canEnlarge = true,
                onEnter = {}, onShrink = {}, onEnlarge = {}, onRecenter = {}, onBrowse = {}, onExit = {},
                canFlip = supported.value, surfaceFlip = enabled.value, onSurfaceFlip = { enabled.value = !enabled.value },
            )
        }
        compose.onNodeWithText("Flip VR player vertically · On").assertDoesNotExist()
        compose.runOnIdle { supported.value = true }
        compose.onNodeWithText("Flip VR player vertically · On").assertIsDisplayed().performClick()
        compose.onNodeWithText("Flip VR player vertically · Off").assertIsDisplayed()
        compose.onNodeWithText("Cinema").assertIsDisplayed()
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

    @Test fun formatControlsScrollInANarrowWindowAndRestoreAutomaticSettings() {
        val format = mutableStateOf(VrFormat())
        val detected = VrFormat(VrProjection.HalfSphere, VrStereo.SideBySide, VrPacking.Half, swapEyes = true)
        compose.setContent {
            Box(Modifier.size(208.dp, 252.dp)) {
                FormatControls(format.value, detected, onFormat = { format.value = it })
            }
        }

        compose.onNodeWithText("Screen").performClick()
        compose.onNodeWithText("180° panorama · Side by side (SBS)").assertIsDisplayed()
        compose.onNodeWithContentDescription("Make screen larger").assertDoesNotExist()
        compose.onNodeWithText("Video format").performClick()
        compose.onNode(hasText("Auto") and hasText("180° panorama")).assertIsSelected()
        compose.onNode(hasText("Auto") and hasText("Side by side (SBS)")).performScrollTo().assertIsSelected()
        compose.onNodeWithText("Swap left and right eyes").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithText("Swap left and right eyes").assertIsOff()

        compose.onNodeWithText("Fill view").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Fit frame").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Curved screen").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("360° panorama").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Over/under (OU)").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Full").performScrollTo().performClick().assertIsSelected()
        compose.runOnIdle {
            assertEquals(VrFormat(VrProjection.Sphere, VrStereo.TopBottom, VrPacking.Full, swapEyes = true), format.value)
        }
        compose.onNodeWithText("Flip vertically").performScrollTo().performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(VrOrientation.FlipY, format.value.orientation) }
        compose.onNodeWithText("Rotate 180°").performScrollTo().performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(VrOrientation.Rotate180, format.value.orientation) }
        compose.onNodeWithText("Mono").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("Stereo packing").assertDoesNotExist()
        compose.onNodeWithText("Swap left and right eyes").assertDoesNotExist()

        compose.onNodeWithText("Reset to automatic").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(VrFormat(), format.value) }
        compose.onNodeWithText("Reset to automatic").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Back to screen controls").assertIsDisplayed().performClick()
        compose.onNodeWithText("Center in front of me").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Browse").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Video format").assertDoesNotExist()
    }

    @Test fun formatControlsShowFlatMonoFallbackAndHideUnsupportedChoices() {
        val format = mutableStateOf(VrFormat(VrProjection.Sphere, VrStereo.SideBySide, VrPacking.Full, swapEyes = true))
        val detected = VrFormat(VrProjection.HalfSphere, VrStereo.SideBySide, VrPacking.Half)
        compose.setContent {
            FormatControls(format.value, detected, supported = false, onFormat = { format.value = it })
        }

        compose.onNodeWithText("Screen").performClick()
        compose.onNodeWithText("Flat screen · Mono").assertIsDisplayed()
        compose.onNodeWithContentDescription("Make screen larger").assertIsDisplayed()
        compose.onNodeWithText("Video format").performClick()
        compose.onNode(hasText("Flat screen") and !hasText("Auto")).assertIsSelected()
        for (label in listOf("Curved screen", "180° panorama", "360° panorama", "Stereo layout", "Stereo packing")) {
            compose.onNodeWithText(label).assertDoesNotExist()
        }
        compose.onNodeWithText("Flip vertically").assertDoesNotExist()
        compose.onNodeWithText("Reset to automatic").performScrollTo().performClick()
        compose.onNode(hasText("Auto") and hasText("Flat screen")).assertIsSelected()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Flat screen · Mono").assertIsDisplayed()
    }

    @Composable
    private fun FormatControls(format: VrFormat, detected: VrFormat, supported: Boolean = true, onFormat: (VrFormat) -> Unit) {
        VrCinemaControls(
            immersive = true,
            scalePercent = 100,
            canShrink = true,
            canEnlarge = true,
            onEnter = {},
            onShrink = {},
            onEnlarge = {},
            onRecenter = {},
            onBrowse = {},
            onExit = {},
            format = format,
            detected = detected,
            canStereo = supported,
            canPanorama = supported,
            canCurve = supported,
            canFlip = supported,
            onFormat = onFormat,
        )
    }
}
