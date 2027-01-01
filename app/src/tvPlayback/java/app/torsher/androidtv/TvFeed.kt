package app.torsher.androidtv

import android.content.res.Resources
import androidx.annotation.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

private val popularHomeRows = setOf(
    "trending", "trendingMovies", "trendingSeries", "popularMovies", "popularSeries",
)

private fun List<JSONObject>.tvHomeShelves(resources: Resources) =
    JSONObject().put("rows", JSONArray(this)).homeShelves(resources)

/** Emits a growing list so visible shelves keep their positions while the catalog loads. */
@StringRes
internal suspend fun loadTvFeed(
    api: NativeCatalog,
    resources: Resources,
    mix: HomeMix,
    section: String,
    fresh: Boolean,
    onViewer: (NativeCatalog.Viewer) -> Unit = {},
    emit: (List<HomeShelfData>) -> Unit,
): Int {
    val round = mix.round(section)
    var notice = 0

    suspend fun <T> recover(@StringRes message: Int, load: suspend () -> T): T? = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        if (e is NativeCatalog.Failure && e.sessionChanged) throw e
        notice = message
        null
    }

    val home = recover(R.string.catalog_section_failed) { api.home(section, fresh = fresh) } ?: return notice
    onViewer(home.viewer)
    val (resume, rest) = home.payload.objects("rows").partition { it.valueOfField("kind") == "continue" }
    val rows = mutableListOf<HomeShelfData>()
    val shown = mutableSetOf<String>()

    suspend fun append(shelves: List<HomeShelfData>, deduplicate: Boolean = true) {
        currentCoroutineContext().ensureActive()
        api.checkEpoch(home.viewer.epoch)
        var added = false
        for (shelf in shelves) {
            val cards = if (deduplicate) shelf.cards.filter { card ->
                card.homeId().let { it.isNotBlank() && shown.add(it) }
            } else shelf.cards.distinctBy(JSONObject::homeId)
            if (cards.isEmpty()) continue
            rows += shelf.copy(cards = cards)
            added = true
        }
        if (added) emit(rows.toList())
    }

    append(resume.tvHomeShelves(resources))
    val catalogError = home.payload.valueOfField("catalogError")
    if (catalogError.isNotEmpty() || section == "library") {
        append(rest.tvHomeShelves(resources), deduplicate = false)
        return when (catalogError) {
            "" -> 0
            "notConfigured" -> R.string.catalog_not_configured
            else -> R.string.catalog_unavailable
        }
    }

    if (section == "all") {
        val suggestions = recover(R.string.catalog_unavailable) { api.suggestions(home.viewer) }.orEmpty()
        append(suggestions.sortedBy { it.label != R.string.pick_for_you }.map { shelf ->
            val label = if (shelf.label == R.string.pick_for_you) R.string.tv_feed_for_you else shelf.label
            HomeShelfData(resources.getString(label), "posters", shelf.items)
        })
    }

    val (popular, remaining) = rest.partition { row ->
        row.valueOfField("id") in popularHomeRows ||
            row.valueOfField("title").substringAfterLast('.') in popularHomeRows
    }
    append(popular.tvHomeShelves(resources))
    for (topic in homeTopics(section, mix.seed, round).take(3)) {
        val cards = recover(R.string.catalog_unavailable) {
            home.extras.load(topic, shown) {
                api.grid(null, topic.type, previous = home.viewer, genre = topic.genre).items
            }
        }.orEmpty()
        append(listOf(HomeShelfData(topic.label(resources), "posters", cards)))
    }
    append(remaining.tvHomeShelves(resources), deduplicate = false)
    return notice
}
