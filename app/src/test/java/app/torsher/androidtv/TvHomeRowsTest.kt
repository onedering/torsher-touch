package app.torsher.androidtv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-w960dp-h540dp-land")
class TvHomeRowsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Volatile private var selected = true
    @Volatile private var file = ""
    private var target = ""
    private val visible = mutableStateOf(true)
    private val topics = CopyOnWriteArrayList<String>()
    private val api = NativeCatalog(
        base = "https://example.invalid",
        cookieFor = { null },
        jsonLoader = { uri ->
            when (uri.path) {
                "/api/profiles" -> JSONObject(
                    """{"selected":$selected,"currentId":"one","items":[{"id":"one","language":"ru-RU"}]}"""
                )
                "/api/home" -> JSONObject(
                    """{"rows":[{"kind":"continue","title":"home.continue","items":[
                        {"id":"entry","titleId":"resume","title":"Продолжение","mediaFileId":"$file","season":2,"episode":5}
                    ]}]}"""
                )
                "/api/mine/v1/watched", "/api/mine/v1/diary", "/api/mine/v1/recommendation-exclusions",
                "/api/mine/items", "/api/home/continue", "/api/catalog/trending" ->
                    JSONObject("""{"total":0,"items":[]}""")
                "/api/catalog/discover" -> {
                    val genre = uri.query.substringAfter("genre=").substringBefore('&')
                    topics.add(genre)
                    JSONObject("""{"items":[{"id":"resume","title":"Повтор"},
                        {"id":"genre-$genre","title":"Жанр $genre"}]}""")
                }
                else -> error("Unexpected path: ${uri.path}")
            }
        }
    )
    private val mix = HomeMix(api)

    private fun show() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            if (visible.value) holder.SaveableStateProvider("home") {
                TvHomeRows(api, mix, open = { target = it }, fallback = { target = "server" },
                    resume = { target = "play:$it" }) {
                    TvTopTabs(TvLayer.MIX) { if (it == TvLayer.MIX) mix.shuffle("all") else target = it.name }
                }
            }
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

    @Test fun nativeHomeSurvivesVisitsAndAccountResetDropsAllHistory() {
        val nav = TvNavigation()
        assertEquals(TvLayer.MIX, nav.current)
        assertEquals(null, nav.returnTo)
        nav.show(TvLayer.MOVIES)
        nav.show(TvLayer.PICKER)
        nav.show(TvLayer.HUB)
        assertEquals(TvLayer.PICKER, nav.content)
        nav.back()
        nav.openTitle("tmdb:movie:12")
        nav.openServer()
        assertEquals(TvLayer.SHOWCASE, nav.current)
        assertEquals(TvLayer.PICKER, nav.returnTo)
        nav.resume()
        assertEquals(TvLayer.PICKER, nav.current)
        assertEquals("tmdb:movie:12", nav.title)
        nav.back()
        assertEquals(null, nav.title)
        nav.back()
        assertEquals(TvLayer.MOVIES, nav.current)
        nav.openServer()
        nav.reset()
        nav.resume()
        assertEquals(TvLayer.MIX, nav.current)
        assertEquals(null, nav.returnTo)
        assertEquals(false, nav.back())
    }

    @Test fun touchPanelOpensPickerCollectionsLightingAndUpdateWithRemote() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            TvHub(onShowcase = { target = "server" }, onCollections = { target = "mix" },
                onPick = { target = "pick" }, onPlayer = { target = "player" }, onExit = {}, onTrailers = {}, onPrivacy = {},
                onAccounts = {}, onLanguage = {}, onLighting = { target = "light" }, onUpdate = { target = "update" }, onOptions = { target = "options" })
        }
        compose.onNodeWithText("Что посмотреть").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("pick", target)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("mix", target)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("player", target)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("server", target)
        repeat(3) { press(Key.DirectionDown) }
        compose.onNodeWithText("HyperHDR").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("light", target)
        press(Key.DirectionDown)
        compose.onNodeWithText(compose.activity.getString(R.string.touch_update_title)).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("update", target)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("options", target)
    }

    @Test fun centerOnAnAvailableEpisodeOpensItsExactFileWithoutTitlePage() {
        file = "library-file"
        show()
        await("Продолжение")
        compose.onNodeWithText("Продолжение").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("play:/play/library/library-file?title=resume&season=2&episode=5", target)
    }

    @Test fun playerTabOffersResumeWithoutRequestingDiscoveryGenres() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            TvHomeRows(api, mix, open = { target = it }, fallback = {}, playerOnly = true) {
                TvTopTabs(TvLayer.PLAYER) { target = it.name }
            }
        }
        await("Продолжение")
        compose.onNodeWithText("Плеер").assertIsFocused()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("resume", target)
        assertEquals(emptyList<String>(), topics.toList())
    }

    @Test fun server112DownloadsAreLocalizedOnlyWhenPresent() {
        val resources = compose.activity.resources
        val row = JSONObject("""{"id":"libraryDownloading","kind":"posters",
            "title":"home.rows.libraryDownloading","items":[{"id":"movie:9","title":"Фильм"}]}""")
        val page = JSONObject().put("rows", org.json.JSONArray().put(row))
        val shelf = page.homeShelves(resources).single()
        assertEquals("Сейчас загружается", shelf.label)
        assertEquals("movie:9", shelf.cards.single().homeId())
        assertEquals(0, JSONObject().homeShelves(resources).size)
    }

    @Test fun remoteNavigatesTheTopTabsWithoutReloadingOnFocus() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.setContent {
            TvTopTabs(TvLayer.MIX, profileName = "Мира") {
                if (it == TvLayer.MIX) mix.shuffle("all") else target = it.name
            }
        }
        val settings = compose.activity.getString(R.string.nav_settings)
        compose.onNodeWithContentDescription("$settings · Мира").assertIsDisplayed()
        compose.onNodeWithText("Главная").assertIsFocused()
        for (page in listOf(TvLayer.MOVIES, TvLayer.SERIES, TvLayer.PICKER, TvLayer.MINE, TvLayer.SEARCH, TvLayer.HUB)) {
            press(Key.DirectionRight)
            assertEquals(0, mix.round("all"))
            press(Key.DirectionCenter)
            assertEquals(page.name, target)
        }
        assertEquals(0, mix.round("all"))
    }

    @Test fun remoteOpensResumeAndGenreCardsAndRefreshesTheMix() {
        show()
        val initial = homeTopics("all", mix.seed).take(3).map { it.genre }
        await("Продолжение")
        await("Жанр ${initial.first()}")
        compose.waitUntil(5_000) { topics.size == 3 }
        compose.onNodeWithText("Продолжение").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("resume", target)
        press(Key.DirectionDown)
        compose.onNodeWithText("Жанр ${initial.first()}").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals("genre-${initial.first()}", target)
        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        compose.runOnIdle { visible.value = true }
        await("Жанр ${initial.first()}")
        compose.onNodeWithText("Жанр ${initial.first()}").assertIsFocused()
        press(Key.DirectionUp)
        press(Key.DirectionUp)
        compose.onNodeWithText("Главная").assertIsFocused()
        press(Key.DirectionCenter)
        val refreshed = homeTopics("all", mix.seed, round = 1).take(3).map { it.genre }
        await("Жанр ${refreshed.first()}")
        compose.waitUntil(5_000) { topics.size == 6 }
        assertEquals(initial + refreshed, topics.toList())
    }

    @Test fun profileFailureOffersRemoteRetryAndServerFallback() {
        selected = false
        show()
        await("Повторить")
        press(Key.DirectionDown)
        compose.onNodeWithText("Повторить").assertIsFocused()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("server", target)
        selected = true
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        await("Продолжение")
    }
}
