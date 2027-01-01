package app.torsher.androidtv

import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-w1280dp-h720dp-land")
class TvTitleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var target = ""

    @Test fun watchHasInitialFocusAndOpensTheMovieSources() {
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile()
                "/api/catalog/titles/tmdb:movie:12" -> JSONObject(
                    """{"id":"tmdb:movie:12","title":"Тестовый фильм","kind":"movie",
                        "year":2024,"overview":"Описание","hasSources":true}"""
                )
                else -> throw AssertionError(url.path)
            }
        })
        show(api, "tmdb:movie:12")

        val watch = string(R.string.catalog_watch)
        await(watch)
        compose.onNodeWithText("Тестовый фильм").assertIsDisplayed()
        compose.onNodeWithText("Описание").assertIsDisplayed()
        compose.onNodeWithText(watch).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("/title/tmdb:movie:12/sources", target)
        compose.onNodeWithText(string(R.string.catalog_open_trailer)).performClick()
        assertEquals("trailer", target)
        compose.onNodeWithText(string(R.string.tv_title_details)).performClick()
        assertEquals("details", target)
        val activity = compose.activity
        compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals("back", target)
    }

    @Test fun remoteSelectsASeasonAndOpensSourcesForTheChosenEpisode() {
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile()
                "/api/catalog/titles/tmdb:tv:12" -> JSONObject(
                    """{"id":"tmdb:tv:12","title":"Тестовый сериал","kind":"series",
                        "hasSources":false,"hasAddonStreams":true,"seasons":[{"number":1},{"number":2}]}"""
                )
                "/api/catalog/titles/tmdb:tv:12/seasons/1" ->
                    JSONObject("""{"number":1,"episodes":[{"number":1,"title":"Начало"}]}""")
                "/api/catalog/titles/tmdb:tv:12/seasons/2" ->
                    JSONObject("""{"number":2,"episodes":[{"number":4,"title":"Продолжение"}]}""")
                else -> throw AssertionError(url.path)
            }
        })
        show(api, "tmdb:tv:12")

        await(string(R.string.catalog_watch))
        press(Key.DirectionCenter)
        assertEquals("/title/tmdb:tv:12/sources?addonSeason=1&addonEpisode=1", target)
        press(Key.DirectionDown)
        compose.onNodeWithText(compose.activity.getString(R.string.catalog_season, 1)).assertIsFocused()
        press(Key.DirectionRight)
        val second = compose.activity.getString(R.string.catalog_season, 2)
        compose.onNodeWithText(second).assertIsFocused()
        press(Key.DirectionCenter)
        await(compose.activity.getString(R.string.tv_title_season_episodes, second))
        val episode = "S2E4  ·  Продолжение"
        await(episode)
        press(Key.DirectionDown)
        compose.onNodeWithText(episode).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("/title/tmdb:tv:12/sources?season=2&episode=4", target)
    }

    @Test fun guestsOpenTheServerTitleWithoutARestrictedSourceAction() {
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> throw NativeCatalog.Failure(403)
                "/api/guests/me" -> JSONObject("""{"profileId":"guest","profile":{"id":"guest","language":"ru-RU"}}""")
                "/api/catalog/titles/movie:12" ->
                    JSONObject("""{"id":"movie:12","title":"Тестовый фильм","kind":"movie","hasSources":true}""")
                else -> throw AssertionError(url.path)
            }
        })
        show(api, "movie:12")

        val details = string(R.string.tv_title_details)
        await(details)
        compose.onNodeWithText(details).assertIsFocused()
        compose.onNodeWithText(string(R.string.catalog_watch)).assertDoesNotExist()
        press(Key.DirectionCenter)
        assertEquals("details", target)
    }

    @Test fun viewerChangeDuringTheTitleRequestSuppressesTheOldTitle() {
        var viewer = "one"
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile(viewer)
                "/api/catalog/titles/movie:12" -> {
                    viewer = "two"
                    JSONObject("""{"id":"movie:12","title":"Старая карточка","kind":"movie"}""")
                }
                else -> throw AssertionError(url.path)
            }
        })
        show(api, "movie:12")

        await(string(R.string.catalog_title_failed))
        compose.onNodeWithText("Старая карточка").assertDoesNotExist()
        compose.onNodeWithText(string(R.string.catalog_retry)).assertIsFocused()
        compose.onNodeWithText(string(R.string.catalog_open_showcase)).performClick()
        assertEquals("details", target)
    }

    private fun profile(id: String = "one") =
        JSONObject("""{"selected":true,"currentId":"$id","items":[{"id":"$id","language":"ru-RU"}]}""")

    private fun string(id: Int) = compose.activity.getString(id)

    private fun show(api: NativeCatalog, id: String) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            TvTitle(api, id, watch = { target = it }, details = { target = "details" },
                trailer = { target = "trailer" }, back = { target = "back" })
        }
    }

    private fun await(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }
}
