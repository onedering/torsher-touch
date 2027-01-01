package app.torsher.androidtv

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.TvContractCompat.PreviewPrograms
import androidx.tvprovider.media.tv.TvContractCompat.WatchNextPrograms
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherShelvesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val base = "https://example.invalid"
    private val item = JSONObject("""{"title":"Test","id":"tmdb:tv:11","position":35.5,"duration":600,"season":1,"episode":2}""")

    @Test fun noHistoryPublishedWithoutOptInAndNoDuplicatesOrFinishedTitles() {
        val finished = JSONObject(item.toString()).put("id","done").put("position",600)
        val rows = listOf(HomeShelfData("Continue", "continue", listOf(item, item, finished)),
            HomeShelfData("Top", "top10", listOf(item)))
        assertTrue(launcherEntries(rows, TvOptions()).isEmpty())
        val resume = launcherEntries(rows, TvOptions(resume = true)).single()
        assertTrue(resume.resume)
        assertEquals(35500, resume.millis("position"))
        val suggestion = launcherEntries(rows, TvOptions(channel = true)).single()
        assertFalse(suggestion.resume)
        assertEquals(0, suggestion.millis("position"))
        assertEquals(0, suggestion.episode)
    }

    @Test fun anotherProfileCannotInheritConsentAndWithdrawalSurvivesProviderFailure() = runBlocking {
        var viewer = "A"
        val api = NativeCatalog(base, cookieFor = { null }, jsonLoader = { uri ->
            if (uri.path == "/api/profiles") profile(viewer)
            else JSONObject("""{"rows":[]}""")
        })
        val shelves = LauncherShelves(context)
        shelves.saveShelfOptions(api, shelves.forProfile(api).copy(resume = true))
        assertTrue(shelves.forProfile(api).resume)
        viewer = "B"
        val other = shelves.forProfile(api)
        assertFalse(other.enabled)
        shelves.savePlayerOptions(other.copy(intro = true))
        shelves.saveShelfOptions(api, other)
        assertFalse(shelves.options().enabled)
        assertTrue(shelves.options().intro)
        assertTrue(LauncherShelves(context).pendingRemoval)
    }

    @Test fun coldAccountSelectionWithdrawsExistingCardsOnlyAfterAccountChanges() = runBlocking {
        TouchAccounts(context, base).add("Second", remember = false)
        val accounts = TouchAccounts(context, base)
        val second = accounts.current.id
        val first = accounts.accounts.first().id
        accounts.choose(first, remember = false)
        val provider = provider()
        val api = NativeCatalog(base, cookieFor = { null }, jsonLoader = { uri ->
            if (uri.path == "/api/profiles") profile("A") else JSONObject("""{"rows":[]}""")
        })
        val shelves = LauncherShelves(context)
        assertTrue(shelves.saveShelfOptions(api, shelves.forProfile(api).copy(resume = true)))
        provider.insert(WatchNextPrograms.CONTENT_URI, ContentValues().apply {
            put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, "resume:episode")
        })
        val rows = provider.tables.getValue(WatchNextPrograms.CONTENT_URI)

        assertFalse(shelves.onAccountSelected(base, first))
        assertFalse(shelves.pendingRemoval)
        assertEquals(1, rows.size)

        accounts.choose(second, remember = false)
        assertTrue(shelves.onAccountSelected(base, first))
        val restarted = LauncherShelves(context)
        assertTrue(restarted.pendingRemoval)
        assertTrue(restarted.clear())
        assertTrue(rows.isEmpty())
        assertFalse(restarted.pendingRemoval)
    }

    @Test fun offlinePlayerSaveKeepsShelfConsentAndCannotPublish() = runBlocking {
        provider()
        var offline = false
        var requests = 0
        val api = NativeCatalog(base, cookieFor = { null }, jsonLoader = { uri ->
            requests++
            if (offline) throw NativeCatalog.Failure(502)
            if (uri.path == "/api/profiles") profile("A") else JSONObject("""{"rows":[]}""")
        })
        val shelves = LauncherShelves(context)
        assertTrue(shelves.saveShelfOptions(api, shelves.forProfile(api).copy(resume = true, channel = true)))

        offline = true
        val next = shelves.forProfile(api).copy(intro = true, credits = true)
        assertFalse(next.canEditShelves)
        assertFalse(next.enabled)
        val requestsBeforeSave = requests
        shelves.savePlayerOptions(next)
        assertFalse(shelves.saveShelfOptions(api, next))
        assertEquals(requestsBeforeSave, requests)
        assertFalse(shelves.pendingRemoval)

        offline = false
        val restored = LauncherShelves(context).forProfile(api)
        assertTrue(restored.canEditShelves)
        assertTrue(restored.resume)
        assertTrue(restored.channel)
        assertTrue(restored.intro)
        assertTrue(restored.credits)
    }

    @Test fun localFrameFallsBackToPublicPoster() {
        item.put("image", "/api/local/artwork/episode.jpg")
        item.put("poster", "/api/img/w342/public-poster.jpg")
        assertEquals(listOf("/api/img/w185/public-poster.jpg"), ShelfEntry(item, true).previewPaths)
    }

    @Test fun localFrameAloneHasNoLauncherPreview() {
        item.put("image", "/api/local/artwork/episode.jpg")
        assertTrue(ShelfEntry(item, true).previewPaths.isEmpty())
    }

    @Test fun directPlaybackUsesOnlyKnownFileAndEpisodeOrFallsBackToDetails() {
        val entry = ShelfEntry(item, true)
        assertEquals("/title/tmdb:tv:11", entry.route())
        item.put("mediaFileId", "../../foreign")
        assertEquals("/title/tmdb:tv:11", entry.route())
        item.put("file", JSONObject("""{"torrentId":"source-12","fileIndex":1}"""))
        assertEquals("/play/source-12/1?title=tmdb%3Atv%3A11&season=1&episode=2", entry.route())
        item.put("mediaFileId","library-2")
        assertTrue(entry.route().startsWith("/play/library/library-2?"))
        assertEquals("/title/tmdb:tv:11", ShelfEntry(item, false).route())
    }

    @Test fun onlyOpaqueLinksQualifyForResolution() {
        val id = "a".repeat(64)
        fun key(path: String) = LauncherShelves.key(Intent(Intent.ACTION_VIEW, path.toUri()))
        assertEquals(id, key("torsher-touch://home/$id"))
        assertNull(key("torsher-touch://home/$id?file=1"))
        assertNull(key("torsher-touch://home/play/path"))
        assertNull(key("https://home/$id"))
    }

    private fun profile(viewer: String) =
        JSONObject("""{"selected":true,"currentId":"$viewer","items":[{"id":"$viewer"}]}""")

    private fun provider() =
        Robolectric.setupContentProvider(LauncherPublisherTest.TestTvProvider::class.java, TvContractCompat.AUTHORITY)
}
