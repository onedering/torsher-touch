package app.torsher.androidtv

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru")
class TvFeedTest {
    private val resources get() = RuntimeEnvironment.getApplication().resources

    @Test fun continueAppearsBeforeRequestsAndLaterShelvesPreserveItsPosition() = runBlocking {
        val snapshots = mutableListOf<List<HomeShelfData>>()
        var historyLoads = 0
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile()
                "/api/home" -> home()
                "/api/mine/v1/watched" -> {
                    assertEquals(listOf("resume"), snapshots.first().ids())
                    assertTrue("expectedProfileId=one" in url.query)
                    historyLoads++
                    JSONObject("""{"total":1,"items":[{"kind":"movie","titleId":"watched","metadata":{"genres":["Drama"]}}]}""")
                }
                "/api/mine/v1/diary" -> emptyPage()
                "/api/mine/v1/recommendations" -> {
                    val items = listOf("resume", "personal", "recent").joinToString(",") { id ->
                        """{"card":${card(id)},"genres":[{"name":"Drama"}]}"""
                    }
                    JSONObject("""{"items":[$items]}""")
                }
                "/api/mine/v1/recommendation-exclusions", "/api/mine/items" -> emptyPage()
                "/api/catalog/titles/watched/extras" -> JSONObject("""{"similar":[]}""")
                "/api/catalog/discover" -> {
                    val genre = url.query.substringAfter("genre=")
                    JSONObject("""{"items":[${card("resume")},${card("personal")},${card("genre-$genre")}]}""")
                }
                else -> throw AssertionError(url.path)
            }
        })
        val mix = HomeMix(api)

        assertEquals(0, loadTvFeed(api, resources, mix, "all", false) { snapshots.add(it) })
        val final = snapshots.last()
        val genres = homeTopics("all", mix.seed).take(3).map { "genre-${it.genre}" }
        assertEquals(listOf("resume", "personal", "recent", "trend") + genres + "saved", final.ids())
        assertEquals("Для вас", final[1].label)
        assertEquals(resources.getString(R.string.pick_recent), final[2].label)
        assertTrue(snapshots.zipWithNext().all { (before, after) -> after.take(before.size) == before })

        val revisited = mutableListOf<List<HomeShelfData>>()
        assertEquals(0, loadTvFeed(api, resources, mix, "all", false) { revisited.add(it) })
        assertEquals(final.ids(), revisited.last().ids())
        assertEquals(1, historyLoads)
    }

    @Test fun emptyHistoryUsesThePopularLabel() = runBlocking {
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile()
                "/api/home" -> home()
                "/api/mine/v1/watched", "/api/mine/v1/diary", "/api/mine/v1/recommendation-exclusions",
                "/api/mine/items", "/api/home/continue", "/api/catalog/discover" -> emptyPage()
                "/api/catalog/trending" -> JSONObject("""{"items":[${card("trend")}]}""")
                else -> throw AssertionError(url.path)
            }
        })
        val snapshots = mutableListOf<List<HomeShelfData>>()

        assertEquals(0, loadTvFeed(api, resources, HomeMix(api), "all", false) { snapshots.add(it) })
        val shelves = snapshots.last()
        assertEquals(listOf("resume", "trend", "saved"), shelves.ids())
        assertEquals(resources.getString(R.string.pick_popular), shelves[1].label)
        assertFalse(shelves.any { it.label == resources.getString(R.string.tv_feed_for_you) })
    }

    @Test fun sectionSelectsTheMatchingCatalogAndLibraryStaysPersonal() = runBlocking {
        for (section in listOf("movies", "series", "library")) {
            val topics = mutableListOf<String>()
            val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
                when (url.path) {
                    "/api/profiles" -> profile()
                    "/api/home" -> {
                        assertTrue("mode=$section" in url.query)
                        home()
                    }
                    "/api/catalog/discover" -> {
                        assertTrue(section != "library")
                        assertTrue("type=$section" in url.query)
                        topics += url.query.substringAfter("genre=")
                        emptyPage()
                    }
                    else -> throw AssertionError(url.path)
                }
            })
            val mix = HomeMix(api)
            val snapshots = mutableListOf<List<HomeShelfData>>()

            assertEquals(0, loadTvFeed(api, resources, mix, section, false) { snapshots.add(it) })
            assertEquals(homeTopics(section, mix.seed).take(3).map { it.genre }, topics)
            assertFalse(snapshots.last().any { it.label == resources.getString(R.string.tv_feed_for_you) })
        }
    }

    @Test fun recoverableRecommendationFailureKeepsTheServerRows() = runBlocking {
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile()
                "/api/home" -> home()
                "/api/mine/v1/watched" -> throw NativeCatalog.Failure(503)
                "/api/catalog/discover" -> emptyPage()
                else -> throw AssertionError(url.path)
            }
        })
        val snapshots = mutableListOf<List<HomeShelfData>>()

        val notice = loadTvFeed(api, resources, HomeMix(api), "all", false) { snapshots.add(it) }

        assertEquals(R.string.catalog_unavailable, notice)
        assertEquals(listOf("resume", "trend", "saved"), snapshots.last().ids())
    }

    @Test fun profileConflictStopsTheFeedAndLetsTheCallerClearIt() = runBlocking {
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile()
                "/api/home" -> home()
                "/api/mine/v1/watched" -> JSONObject("""{"profileId":"two","total":0,"items":[]}""")
                else -> throw AssertionError(url.path)
            }
        })
        val snapshots = mutableListOf<List<HomeShelfData>>()

        val failure = runCatching {
            loadTvFeed(api, resources, HomeMix(api), "all", false) { snapshots.add(it) }
        }.exceptionOrNull()

        assertEquals(409, (failure as NativeCatalog.Failure).status)
        assertEquals(listOf("resume"), snapshots.single().ids())
    }

    private fun profile() =
        JSONObject("""{"selected":true,"currentId":"one","items":[{"id":"one","language":"ru-RU"}]}""")

    private fun home() = JSONObject(
        """{"rows":[
            {"id":"watchlist","kind":"posters","items":[${card("saved")}]},
            {"id":"continue","kind":"continue","items":[{"id":"event","titleId":"resume","title":"Resume"}]},
            {"id":"trending","kind":"top10","items":[${card("trend")}]}
        ]}"""
    )

    private fun card(id: String) = """{"id":"$id","title":"$id","kind":"movie"}"""
    private fun emptyPage() = JSONObject("""{"total":0,"items":[]}""")
    private fun List<HomeShelfData>.ids() = flatMap { shelf -> shelf.cards.map(JSONObject::homeId) }
}
