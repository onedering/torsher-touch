package app.torsher.androidtv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.test.platform.app.InstrumentationRegistry
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-w960dp-h540dp-land")
class TvLibraryPagesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val requests = CopyOnWriteArrayList<URI>()
    @Volatile private var watchlistProfile = "one"
    private var target = ""
    private val api = NativeCatalog(
        base = "https://example.invalid",
        cookieFor = { null },
        jsonLoader = { uri ->
            requests.add(uri)
            when (uri.path) {
                "/api/profiles" -> JSONObject(
                    """{"selected":true,"currentId":"one","items":[{"id":"one","language":"ru-RU"}]}"""
                )
                "/api/catalog/trending" -> JSONObject("""{"items":[{"id":"trending","title":"Популярный фильм"}]}""")
                "/api/catalog/search" -> JSONObject("""{"items":[{"id":"movie:9","title":"Найденный фильм"}]}""")
                "/api/mine/items" -> JSONObject(
                    """{"profileId":"$watchlistProfile","items":[{"id":"movie:1","title":"Отложенный фильм"}]}"""
                )
                "/api/mine/v1/watched" -> JSONObject(
                    """{"profileId":"one","items":[{"titleId":"series:2","metadata":{"title":"Просмотренный сериал"}}]}"""
                )
                else -> error("Unexpected path: ${uri.path}")
            }
        },
    )

    private fun show(content: @Composable () -> Unit) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            val first = remember { FocusRequester() }
            Column {
                TvAction("Вкладка", Modifier.padding(horizontal = tvInset).focusRequester(first)) {}
                content()
            }
            LaunchedEffect(first) { first.requestFocus() }
        }
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun await(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    @Test fun remoteEntersSearchExplicitlyAndOpensTheResult() {
        show { TvSearch(api, open = { target = it }, fallback = { target = "server" }) }
        await("Популярный фильм")
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("Вкладка").assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithText("Фильмы и сериалы").assertIsFocused()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        press(Key.DirectionCenter)
        val field = compose.onNode(hasSetTextAction()).assertIsFocused()
        field.performTextReplacement("  Кино  ")
        field.performImeAction()
        await("Найденный фильм")
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("Кино").assertIsFocused()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("movie:9", target)
        val search = requests.single { it.path == "/api/catalog/search" }
        assertTrue(search.query.split('&').containsAll(listOf("language=ru-RU", "query=Кино")))
    }

    @Test fun remoteSelectsWatchedAndOpensNormalizedTitle() {
        show { TvMine(api, open = { target = it }, fallback = { target = "server" }, library = { target = "library" }) }
        await("Отложенный фильм")
        assertTrue(requests.single { it.path == "/api/mine/items" }.query.contains("section=watchlist"))
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        compose.onNodeWithText("Просмотрено").assertIsFocused()
        assertTrue(requests.none { it.path == "/api/mine/v1/watched" })
        press(Key.DirectionCenter)
        await("Просмотренный сериал")
        compose.onNodeWithText("Отложенный фильм").assertDoesNotExist()
        press(Key.DirectionDown)
        compose.onNodeWithText("Просмотренный сериал").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("series:2", target)
        val watched = requests.single { it.path == "/api/mine/v1/watched" }
        assertTrue(watched.query.split('&').containsAll(listOf("expectedProfileId=one", "language=ru-RU")))
    }

    @Test fun mineRejectsAnotherProfileAndOffersRetryAndServerRoutes() {
        watchlistProfile = "other"
        show { TvMine(api, open = { target = it }, fallback = { target = "server" }, library = { target = "library" }) }
        await("Повторить")
        compose.onNodeWithText("Отложенный фильм").assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.catalog_all_sections)).performClick()
        assertEquals("server", target)
        compose.onNodeWithText(compose.activity.getString(R.string.nav_library)).performClick()
        assertEquals("library", target)
        watchlistProfile = "one"
        compose.onNodeWithText("Повторить").performClick()
        await("Отложенный фильм")
    }
}
