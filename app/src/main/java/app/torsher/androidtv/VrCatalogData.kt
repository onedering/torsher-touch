package app.torsher.androidtv

import androidx.media3.common.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

// These films had theatrical stereo releases. This list says nothing about a
// viewer's sources. The server supplies all titles, artwork and profile checks.
private val theatricalMovies = listOf(19995, 76600, 49047, 87827, 49051, 333339, 24428, 329)
private val animatedMovies = listOf(324857, 10191, 109445, 137106)
private val libraryFileId = Regex("[A-Za-z0-9_:-]{1,160}")

internal data class VrCatalogMovie(
    val id: String,
    val title: String,
    val year: String,
    val poster: String,
    val backdrop: String,
    val overview: String,
    val animated: Boolean,
    val canSearch: Boolean,
    val tagged: Boolean = false,
)

internal data class VrCatalogFile(
    val id: String,
    val name: String,
    val thumb: String,
    val projection: VrProjection,
) {
    val path get() = "/play/library/$id"
}

internal data class VrCatalogShelf<T>(
    val items: List<T> = emptyList(),
    val loading: Boolean = true,
    val incomplete: Boolean = false,
)

internal suspend fun NativeCatalog.loadVrCinema(
    active: NativeCatalog.Viewer,
    requests: Semaphore,
    update: (VrCatalogShelf<VrCatalogMovie>) -> Unit,
) {
    val ids = theatricalMovies + animatedMovies
    // Publish the hero early, then check the viewer again before showing the rest.
    val batches = listOf(ids.take(2), ids.drop(2))
    val movies = mutableListOf<VrCatalogMovie>()
    var incomplete = false
    for ((index, batch) in batches.withIndex()) {
        val titles = coroutineScope {
            batch.map { tmdb ->
                async {
                    vrCatalogRead(missingIsEmpty = true) {
                        val id = "tmdb:movie:$tmdb"
                        val details = requests.withPermit { title(id, active) }
                        val name = details.homeName()
                        if (details.opt("id") != id || details.opt("kind") != "movie" || name.isBlank()) {
                            throw IllegalArgumentException("Invalid catalog title")
                        }
                        VrCatalogMovie(
                            id = id,
                            title = name,
                            year = details.vrText("year"),
                            poster = details.vrText("poster"),
                            backdrop = details.vrText("backdrop"),
                            overview = details.vrText("overview"),
                            animated = tmdb in animatedMovies,
                            canSearch = !active.guest,
                        )
                    }
                }
            }.awaitAll()
        }
        vrCatalogCheckViewer(active, requests)
        incomplete = incomplete || titles.any { it.isFailure }
        movies += titles.mapNotNull { it.getOrNull() }
        update(VrCatalogShelf(movies.toList(), index < batches.lastIndex, incomplete))
    }
}

internal suspend fun NativeCatalog.loadVrPanoramas(
    active: NativeCatalog.Viewer,
    requests: Semaphore,
): VrCatalogShelf<VrCatalogFile> {
    // Both viewer endpoints enforce the server's own age and folder restrictions.
    val files = coroutineScope {
        val homeVideos = async {
            vrCatalogRead {
                requests.withPermit {
                    checkEpoch(active.epoch)
                    get("/api/library/home/videos").vrItems("items")
                }
            }
        }
        val library = async {
            vrCatalogRead {
                requests.withPermit {
                    checkEpoch(active.epoch)
                    get("/api/home", mapOf(
                        "mode" to "library", "language" to active.language,
                        "personalContinue" to "1", "expectedProfileId" to active.id,
                    )).vrItems("rows")
                        .filter { it.opt("id") == "libraryUntitled" && it.opt("kind") == "files" }
                        .flatMap { it.vrItems("items") }
                }
            }
        }
        listOf(homeVideos.await(), library.await())
    }
    vrCatalogCheckViewer(active, requests)
    return VrCatalogShelf(
        items = files.flatMap { it.getOrNull().orEmpty() }.mapNotNull { it.vrPanorama() }.distinctBy { it.id },
        loading = false,
        incomplete = files.any { it.isFailure },
    )
}

internal suspend fun NativeCatalog.vrCatalogCheckViewer(active: NativeCatalog.Viewer, requests: Semaphore) {
    requests.withPermit {
        checkEpoch(active.epoch)
        // The title and home-video endpoints do not echo the selected profile.
        if (viewer(keepGuest = true) != active) throw NativeCatalog.Failure(409)
    }
}

private suspend fun <T> vrCatalogRead(missingIsEmpty: Boolean = false, load: suspend () -> T): Result<T?> {
    return try {
        Result.success(load())
    } catch (e: CancellationException) {
        throw e
    } catch (e: NativeCatalog.Failure) {
        if (e.sessionChanged) throw e
        // An unavailable or restricted title legitimately returns no card.
        if (missingIsEmpty && e.status == 404) Result.success(null) else Result.failure(e)
    } catch (e: Exception) {
        Result.failure(e)
    }
}

internal fun JSONObject.vrText(field: String) = if (isNull(field)) "" else optString(field).trim()

private fun JSONObject.vrItems(field: String): List<JSONObject> {
    val rows = getJSONArray(field)
    return (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
}

private fun JSONObject.vrPanorama(): VrCatalogFile? {
    val id = opt("id") as? String ?: return null
    if (!libraryFileId.matches(id) || id == "room") return null
    val name = (opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val projection = detectVrFormat(name, Format.NO_VALUE, 0, 0).projection
    if (projection != VrProjection.HalfSphere && projection != VrProjection.Sphere) return null
    val thumb = vrText("thumb").takeIf { it.substringBefore('?') == "/api/library/files/$id/thumb" }.orEmpty()
    return VrCatalogFile(id, name, thumb, projection)
}
