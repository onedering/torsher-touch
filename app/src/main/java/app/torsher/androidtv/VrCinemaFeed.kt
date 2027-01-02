package app.torsher.androidtv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// TMDB's "3d" keyword is a discovery hint, not proof of a stereo copy or a theatrical release.
// One discover response contains up to 20 complete cards. Never fetch detail pages for these.
private const val THREE_D = "314698"
private const val PAGE_LIMIT = 12

internal class VrCinemaFeed(
    private val api: NativeCatalog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var viewer: NativeCatalog.Viewer? = null
    private var expires = 0L
    private var next = 0
    private var result = VrCatalogShelf<VrCatalogMovie>()
    val hasMore get() = next > 0

    suspend fun load(
        active: NativeCatalog.Viewer,
        requests: Semaphore,
        refresh: Boolean,
        update: (VrCatalogShelf<VrCatalogMovie>) -> Unit,
    ) {
        api.checkEpoch(active.epoch)
        if (!refresh && viewer == active && clock() < expires) {
            update(result)
            return
        }
        next = 0
        expires = 0L
        viewer = active
        // Keep the existing hand-picked films when the keyword is incomplete or unavailable.
        api.loadVrCinema(active, requests) {
            result = it
            if (it.items.isNotEmpty()) update(it.copy(loading = true))
        }
        next = 1
        more(active, requests, update)
        expires = clock() + if (result.incomplete) 120_000L else 3_600_000L
    }

    suspend fun more(
        active: NativeCatalog.Viewer,
        requests: Semaphore,
        update: (VrCatalogShelf<VrCatalogMovie>) -> Unit,
    ) {
        val page = next
        if (page == 0 || viewer != active) return
        try {
            val data = requests.withPermit {
                api.checkEpoch(active.epoch)
                api.get("/api/catalog/discover", mapOf(
                    "keyword" to THREE_D, "type" to "movies", "sort" to "date",
                    "language" to active.language, "page" to page.toString(),
                ))
            }
            if (data.has("profileId") && data.opt("profileId") != active.id) throw NativeCatalog.Failure(409)
            require(data.getInt("page") == page)
            val rows = data.getJSONArray("items")
            val additional = (0 until minOf(rows.length(), 20)).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val id = row.vrText("id")
                val title = row.homeName()
                if (!vrMovieId.matches(id) || row.opt("kind") != "movie" || title.isBlank()) return@mapNotNull null
                VrCatalogMovie(
                    id, title, row.vrText("year"), row.vrText("poster"), "", "",
                    animated = false, canSearch = !active.guest, tagged = true,
                )
            }
            api.vrCatalogCheckViewer(active, requests)
            if (viewer != active || page != next) return
            result = result.copy(items = (result.items + additional).distinctBy { it.id }, loading = false)
            next = if (page < data.optInt("totalPages", 1).coerceIn(1, PAGE_LIMIT)) page + 1 else 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is NativeCatalog.Failure && e.sessionChanged) throw e
            next = 0
            result = result.copy(loading = false, incomplete = true)
        }
        update(result)
    }
}
