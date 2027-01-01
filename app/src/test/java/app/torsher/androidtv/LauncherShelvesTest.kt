package app.torsher.androidtv

import android.content.Intent
import androidx.core.net.toUri
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherShelvesTest {
    private val item = JSONObject("""{"title":"Test","id":"tmdb:tv:11","position":35.5,"duration":600,"season":1,"episode":2}""")

    @Test fun noHistoryPublishedWithoutOptInAndNoDuplicatesOrFinishedTitles() {
        val finished = JSONObject(item.toString()).put("id","done").put("position",600)
        val rows = listOf(HomeShelfData("Continue", "continue", listOf(item, item, finished)),
            HomeShelfData("Top", "top10", listOf(item)))
        assertTrue(launcherEntries(rows, TvOptions()).isEmpty())
        val resume = launcherEntries(rows, TvOptions(resume = true)).single()
        assertTrue(resume.resume)
        assertEquals(35500, resume.millis("position"))
        assertFalse(launcherEntries(rows, TvOptions(channel = true)).single().resume)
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
}
