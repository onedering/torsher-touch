package app.torsher.androidtv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VrStereoStoreTest {
    private val server = "https://example.invalid"
    private val prefs by lazy {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("test-vr", Context.MODE_PRIVATE)
    }
    private var now = 1_800_000_000_000L
    private var profile = "adult"
    private var count = 0
    private var failure = 0
    private var result = """{"indexers":{"total":1,"failed":[]},"candidates":[
        {"title":"Film.1080p24fpsH264FullSBS3D.mkv","confidence":"high"},
        {"title":"Film.HOU","confidence":"medium"},
        {"title":"Film.2D.SBS","confidence":"high"}]}"""
    private val api = NativeCatalog(server, jsonLoader = { url ->
        when {
            url.path == "/api/profiles" -> JSONObject(
                """{"selected":true,"currentId":"$profile","items":[{"id":"$profile","language":"en-US"}]}"""
            )
            url.path.matches(Regex("/api/titles/tmdb:movie:[0-9]+/sources")) -> {
                assertNull(url.query)
                count++
                if (failure != 0) throw NativeCatalog.Failure(failure)
                JSONObject(result)
            }
            else -> throw AssertionError("Unexpected route ${url.path}")
        }
    })
    private val ids = (1..6).map { "tmdb:movie:$it" }

    private fun store(viewer: NativeCatalog.Viewer, account: String = "default") =
        VrStereoStore(prefs, server, account) { now }.apply { bind(viewer) }

    @Test fun matchingTitlesAreScopedCachedAndOverridableWithoutSavingSourceNames() = runBlocking {
        val viewer = api.viewer()
        val initial = store(viewer)
        initial.checkNext(api, viewer, emptyList())
        initial.checkNext(api, viewer, listOf("tmdb:movie:1/invalid"))
        assertEquals(0, count)
        initial.checkNext(api, viewer, ids)
        assertEquals(mapOf(ids.first() to setOf("SBS")), initial.matches)
        assertFalse(prefs.all.toString().contains("1080p"))
        assertTrue(store(viewer, "other").matches.isEmpty())
        assertTrue(store(viewer.copy(ageLimit = 12)).matches.isEmpty())
        assertTrue(store(viewer.copy(id = "child")).matches.isEmpty())
        val guest = viewer.copy(guest = true)
        store(guest).checkNext(api, guest, ids)
        now += 60_000
        val reopened = store(viewer)
        assertEquals(initial.matches, reopened.matches)
        reopened.checkNext(api, viewer, ids.take(1))
        assertEquals(1, count)
        reopened.manual(viewer, ids.first(), listOf("3D", "SBS", "OU", "bad"))
        assertEquals(setOf("SBS", "OU"), store(viewer).matches[ids.first()])
        now += 86_400_000
        assertTrue(store(viewer).matches.isEmpty())
    }

    @Test fun perServerBudgetSurvivesAccountChangesAndReopening() = runBlocking {
        val viewer = api.viewer()
        for (i in 0..4) {
            store(viewer, "account-$i").checkNext(api, viewer, ids)
            now += 29_999
            store(viewer, "second-$i").checkNext(api, viewer, ids)
            now++
        }
        assertEquals(4, count)
        now += 450_000
        store(viewer, "last").checkNext(api, viewer, ids)
        assertEquals(5, count)
    }

    @Test fun partialFailuresAndPermissionsBackOffWithoutPoisoningEmptyCache() = runBlocking {
        val viewer = api.viewer()
        result = """{"indexers":{"total":1,"failed":[{"kind":"timeout"}]},"candidates":[]}"""
        store(viewer).checkNext(api, viewer, ids)
        now += 1_799_999
        store(viewer).checkNext(api, viewer, ids)
        assertEquals(1, count)
        now++
        failure = 403
        store(viewer).checkNext(api, viewer, ids)
        assertEquals(2, count)
        now += 1_800_000
        failure = 0
        result = """{"indexers":{"total":1,"failed":[]},"candidates":[]}"""
        store(viewer).checkNext(api, viewer, ids)
        now += 21_599_999
        store(viewer).checkNext(api, viewer, ids.take(1))
        assertEquals(3, count)
        now++
        store(viewer).checkNext(api, viewer, ids.take(1))
        assertEquals(4, count)
    }

    @Test fun viewerChangeRejectsPendingSourceMatches() = runBlocking {
        val viewer = api.viewer()
        val store = store(viewer)
        profile = "child"
        val error = runCatching { store.checkNext(api, viewer, ids) }.exceptionOrNull()
        assertEquals(409, (error as NativeCatalog.Failure).status)
        assertNull(store.checking)
        assertTrue(store.matches.isEmpty())
    }
}
