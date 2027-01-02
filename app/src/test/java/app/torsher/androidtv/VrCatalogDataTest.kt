package app.torsher.androidtv

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VrCatalogDataTest {
    @Test fun cinemaKeepsLocalizedSuccessfulTitlesInOrderWithTwoRequestsAtATime() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val profiles = AtomicInteger()
        val inFlight = AtomicInteger()
        val peak = AtomicInteger()
        val firstPair = CompletableDeferred<Unit>()
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            if (url.path == "/api/profiles") {
                profiles.incrementAndGet()
                profile()
            } else {
                assertTrue(url.path.startsWith("/api/catalog/titles/"))
                assertEquals("language=zh-CN", url.query)
                val id = url.path.substringAfterLast('/')
                requests += id
                val active = inFlight.incrementAndGet()
                peak.updateAndGet { maxOf(it, active) }
                if (active == 2) firstPair.complete(Unit)
                try {
                    if (requests.size <= 2) withTimeout(5_000) { firstPair.await() }
                    when (id) {
                        "tmdb:movie:19995" -> title(id, "阿凡达").put("poster", "/api/img/w342/title.jpg")
                        "tmdb:movie:76600" -> throw NativeCatalog.Failure(404)
                        "tmdb:movie:49047" -> throw NativeCatalog.Failure(502)
                        "tmdb:movie:324857" -> title(id, "蜘蛛侠")
                        else -> title("tmdb:movie:0", "Unexpected identity")
                    }
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        })
        val snapshots = mutableListOf<VrCatalogShelf<VrCatalogMovie>>()
        api.loadVrCinema(api.viewer(), Semaphore(2)) { snapshots += it }

        assertEquals(2, peak.get())
        assertEquals(12, requests.size)
        assertEquals(3, profiles.get())
        assertEquals(setOf("tmdb:movie:19995", "tmdb:movie:76600"), requests.take(2).toSet())
        assertEquals(listOf("阿凡达"), snapshots.first().items.map { it.title })
        assertEquals("/api/img/w342/title.jpg", snapshots.first().items.single().poster)
        assertFalse(snapshots.first().incomplete)
        assertTrue(snapshots.first().loading)
        assertEquals(listOf("阿凡达", "蜘蛛侠"), snapshots.last().items.map { it.title })
        assertTrue(snapshots.last().items.last().animated)
        assertTrue(snapshots.last().incomplete)
        assertFalse(snapshots.last().loading)
    }

    @Test fun changedViewerPreventsPublishingAnyTitleFromTheBatch() = runBlocking {
        val profiles = AtomicInteger()
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            if (url.path == "/api/profiles") {
                profile(if (profiles.incrementAndGet() == 1) "adult" else "child")
            } else {
                title(url.path.substringAfterLast('/'), "Private movie")
            }
        })
        val snapshots = mutableListOf<VrCatalogShelf<VrCatalogMovie>>()
        val failure = runCatching {
            api.loadVrCinema(api.viewer(), Semaphore(2)) { snapshots += it }
        }.exceptionOrNull()
        assertEquals(409, (failure as NativeCatalog.Failure).status)
        assertTrue(snapshots.isEmpty())
    }

    @Test fun considersOnlyExplicitPanoramasInViewerFileEndpoints() = runBlocking {
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile()
                "/api/library/home/videos" -> JSONObject(
                    """{"items":[
                        {"id":"hike","name":"Hike_VR180_SBS","thumb":"/api/library/files/hike/thumb?v=5"},
                        {"id":"almost","name":"360 Days","album":"VR360"},
                        {"id":"dual","name":"Both VR180 VR360"},
                        {"id":"a/b","name":"Invalid VR360"},
                        {"id":"room","name":"Reserved route VR360"}
                    ]}"""
                )
                "/api/home" -> {
                    assertEquals(
                        setOf("mode=library", "language=zh-CN", "personalContinue=1", "expectedProfileId=viewer"),
                        url.query.split('&').toSet(),
                    )
                    JSONObject(
                        """{"rows":[
                            {"id":"libraryUnmatched","kind":"releases","items":[{"id":"private","name":"Private VR360"}]},
                            {"id":"libraryUntitled","kind":"files","items":[
                                {"id":"hike","name":"Hike VR180 SBS"},
                                {"id":"city","name":"City 360°","thumb":"/api/library/files/private/thumb"},
                                {"id":"mesh","name":"Mesh_VR360_EAC"},
                                {"id":"half","name":"SBS"}
                            ]}
                        ]}"""
                    )
                }
                else -> throw AssertionError("Unexpected route: ${url.path}")
            }
        })
        val shelf = api.loadVrPanoramas(api.viewer(), Semaphore(2))
        assertEquals(listOf(VrProjection.HalfSphere, VrProjection.Sphere), shelf.items.map { it.projection })
        assertEquals(listOf("/play/library/hike", "/play/library/city"), shelf.items.map { it.path })
        assertEquals(listOf("/api/library/files/hike/thumb?v=5", ""), shelf.items.map { it.thumb })
        assertFalse(shelf.loading)
        assertFalse(shelf.incomplete)
    }

    @Test fun libraryEndpointFailureKeepsPanoramasFromTheOtherEndpoint() = runBlocking {
        val api = NativeCatalog("https://example.invalid", jsonLoader = { url ->
            when (url.path) {
                "/api/profiles" -> profile()
                "/api/library/home/videos" -> throw NativeCatalog.Failure(404)
                "/api/home" -> JSONObject(
                    """{"rows":[{"id":"libraryUntitled","kind":"files","items":[{"id":"lake","name":"Lake VR360"}]}]}"""
                )
                else -> throw AssertionError("Unexpected route: ${url.path}")
            }
        })
        val shelf = api.loadVrPanoramas(api.viewer(), Semaphore(2))
        assertEquals(listOf("lake"), shelf.items.map { it.id })
        assertTrue(shelf.incomplete)
    }

    private fun profile(id: String = "viewer") = JSONObject(
        """{"selected":true,"currentId":"$id","items":[{"id":"$id","language":"zh-CN"}]}"""
    )

    private fun title(id: String, name: String) = JSONObject().put("id", id).put("kind", "movie").put("title", name)
}
