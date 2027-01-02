package app.torsher.androidtv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-w1000dp-h700dp")
class VrCatalogUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val avatar = "tmdb:movie:19995"
    private val otherFilm = "tmdb:movie:76600"
    private val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
        when (url.path) {
            "/api/profiles" -> JSONObject(
                """{"selected":true,"currentId":"viewer","items":[{"id":"viewer","language":"ru-RU"}]}"""
            )
            "/api/catalog/discover" -> JSONObject(
                """{"page":1,"items":[{"id":"tmdb:movie:801","kind":"movie","title":"Из каталога"}]}"""
            )
            "/api/catalog/titles/$avatar" -> JSONObject(
                """{"id":"$avatar","kind":"movie","title":"Серверное название","year":2009}"""
            )
            "/api/catalog/titles/$otherFilm" -> JSONObject(
                """{"id":"$otherFilm","kind":"movie","title":"Другой фильм"}"""
            )
            "/api/library/home/videos" -> JSONObject("""{"items":[{"id":"coast","name":"Побережье VR180"}]}""")
            "/api/home" -> JSONObject("""{"rows":[]}""")
            else -> throw NativeCatalog.Failure(404)
        }
    })

    private val store by lazy { VrStereoStore(compose.activity, api.base) }
    private val feed = VrCinemaFeed(api)

    @Test fun releaseAndSourceMatchUseDifferentLabelsAndActions() {
        val actions = mutableListOf<Pair<String, String>>()
        compose.setContent {
            VrCatalogPage(api, store, feed, { actions += "open" to it }, { actions += "search" to it }, { false }, {})
        }
        awaitText("Найти 3D-источники")
        compose.onNodeWithText("3D и VR").assertIsDisplayed()
        tab("Кино 3D").assertIsSelected()
        compose.onNodeWithText("Выходил в 3D").assertIsDisplayed()
        compose.onNodeWithText("3D-источник найден").assertDoesNotExist()
        compose.onNodeWithText("Найти 3D-источники").performClick()
        compose.onNodeWithText("О фильме").performClick()
        compose.onNodeWithTag("vr-sections").performScrollToKey("cinema-theatrical")
        compose.onNodeWithText("Другой фильм").performScrollTo().performClick()
        awaitText("Найти 3D-источники")
        compose.onNodeWithText("Найти 3D-источники").performClick()
        compose.runOnIdle { store.manual(checkNotNull(store.viewer), otherFilm, listOf("SBS")) }
        awaitText("Открыть 3D-источники")
        compose.onNodeWithText("Открыть 3D-источники").performClick()
        compose.onAllNodesWithText("SBS")[0].assertIsDisplayed()
        compose.onNodeWithTag("vr-sections").performScrollToKey("cinema-tagged")
        compose.onNodeWithText("Из каталога").performScrollTo().performClick()
        awaitText("3D · TMDB")
        compose.runOnIdle {
            assertEquals(listOf("search" to avatar, "open" to avatar, "search" to otherFilm, "search" to otherFilm), actions)
        }
    }

    @Test fun shortLandscapePanelShowsActionsAndPanoramasWithoutScrolling() {
        var searched: String? = null
        compose.setContent {
            Box(Modifier.size(860.dp, 250.dp)) {
                VrCatalogPage(api, store, feed, {}, { searched = it }, { false }, {})
            }
        }
        awaitText("Найти 3D-источники")
        compose.onNodeWithText("О фильме").assertIsDisplayed()
        compose.onNodeWithText("Найти 3D-источники").performClick()
        compose.runOnIdle { assertEquals(avatar, searched) }
        tab("VR180").performClick()
        awaitText("Побережье VR180")
    }

    @Config(qualifiers = "ru-w412dp-h700dp-port")
    @Test fun panoramaTabsOpenMatchingVideosAndOfferLibraryWhenEmpty() {
        val paths = mutableListOf<String>()
        compose.setContent { VrCatalogPage(api, store, feed, {}, {}, { false }, { paths += it?.path ?: "/library" }) }

        tab("VR180").performClick().assertIsSelected()
        awaitText("Побережье VR180")
        compose.onNodeWithText("Побережье VR180").performClick()
        tab("360°").performClick().assertIsSelected()
        awaitText("Открыть библиотеку")
        compose.onNodeWithText("Побережье VR180").assertDoesNotExist()
        compose.onNodeWithText("Открыть библиотеку").performClick()
        compose.runOnIdle { assertEquals(listOf("/play/library/coast", "/library"), paths) }
    }

    @Test fun changingViewerDuringLaterBatchClearsThePublishedFilm() {
        val profile = AtomicReference("first")
        val remaining = CompletableDeferred<Unit>()
        val changing = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> {
                    val id = profile.get()
                    JSONObject("""{"selected":true,"currentId":"$id","items":[{"id":"$id","language":"ru-RU"}]}""")
                }
                "/api/catalog/titles/$avatar" -> JSONObject(
                    """{"id":"$avatar","kind":"movie","title":"Фильм первого профиля"}"""
                )
                "/api/catalog/titles/tmdb:movie:49047" -> {
                    remaining.await()
                    throw NativeCatalog.Failure(404)
                }
                else -> throw NativeCatalog.Failure(404)
            }
        })
        val changingFeed = VrCinemaFeed(changing)
        compose.setContent { VrCatalogPage(changing, store, changingFeed, {}, {}, { false }, {}) }
        awaitText("Найти 3D-источники")
        profile.set("second")
        remaining.complete(Unit)
        awaitText("Не удалось проверить активный профиль. Повтори загрузку каталога.")
        compose.onNodeWithText("Фильм первого профиля").assertDoesNotExist()
        compose.onNodeWithText("Найти 3D-источники").assertDoesNotExist()
    }

    private fun awaitText(text: String) {
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun tab(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
}
