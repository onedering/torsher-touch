package app.torsher.androidtv

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class LauncherCard(
    val key: String, val title: String, val episode: Int, val season: Int,
    val positionMs: Int, val durationMs: Int, val artwork: Uri, val intent: Intent,
)

internal data class TvOptions(
    val channel: Boolean = false, val resume: Boolean = false,
    val intro: Boolean = false, val credits: Boolean = false, val viewerKey: String = "",
) {
    val enabled get() = channel || resume
    val canEditShelves get() = viewerKey.isNotEmpty()
    fun script() = "window.ttSkipSegments && window.ttSkipSegments($intro,$credits)"
}

internal data class ShelfEntry(val data: JSONObject, val resume: Boolean) {
    val id = data.homeId()
    val keyPrefix = if (resume) "resume" else "title"
    val previewPaths = listOf("image", "backdrop", "poster")
        .mapNotNull { launcherPreviewPath(data.valueOfField(it)) }.distinct()
    val episode = if (resume) data.optInt("episode").coerceAtLeast(0) else 0
    val season = if (resume) data.optInt("season").coerceAtLeast(0) else 0
    fun millis(name: String): Int = if (resume) (data.optDouble(name, 0.0) * 1000).toInt().coerceAtLeast(0) else 0

    fun route(): String {
        val title = Uri.encode(id, ":")
        val detail = "/title/$title"
        if (!resume || data.optBoolean("addonHttp")) return detail
        val file = data.optJSONObject("file")
        val torrent = file?.valueOfField("torrentId").orEmpty()
        val index = file?.optInt("fileIndex", -1) ?: -1
        val local = data.valueOfField("mediaFileId")
        val path = when {
            local.matches(sourceId) -> "/play/library/$local"
            torrent.matches(sourceId) && index >= 0 -> "/play/$torrent/$index"
            else -> return detail
        }
        val query = Uri.Builder().appendQueryParameter("title", id)
        if (episode > 0) query.appendQueryParameter("season", season.toString())
            .appendQueryParameter("episode", episode.toString())
        data.valueOfField("cycleId").takeIf { it.matches(sourceId) }?.let { query.appendQueryParameter("cycleId", it) }
        return path + query.build().toString()
    }

    companion object {
        private val sourceId = Regex("[A-Za-z0-9_-]{1,128}")
    }
}

internal fun launcherEntries(rows: List<HomeShelfData>, options: TvOptions): List<ShelfEntry> {
    fun entries(resume: Boolean) = rows.asSequence()
        .filter { if (resume) it.kind == "continue" else it.kind == "top10" || it.kind == "posters" }
        .flatMap { it.cards.asSequence() }.map { ShelfEntry(it, resume) }
        .filter { it.id.matches(Regex("[A-Za-z0-9:_-]{1,180}")) && it.data.homeName().isNotBlank() }
        .filter { !resume || it.millis("position") > 0 && (it.millis("duration") == 0 || it.millis("position") < it.millis("duration")) }
        .distinctBy { it.id }.take(if (resume) 5 else 10).toList()
    return (if (options.resume) entries(true) else emptyList()) +
        (if (options.channel) entries(false) else emptyList())
}

private fun fingerprint(value: String) = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).toHexString()

/** Cards carry only opaque identifiers. Resolve them against the active server and profile on every tap. */
internal class LauncherShelves(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("tv-home", Context.MODE_PRIVATE)
    private val publisher = LauncherPublisher(app)
    private val art = LauncherArtwork(app)

    fun options() = TvOptions(prefs.getBoolean("channel", false), prefs.getBoolean("resume", false),
        prefs.getBoolean("intro", false), prefs.getBoolean("credits", false))

    private fun scope(api: NativeCatalog, viewer: NativeCatalog.Viewer) =
        fingerprint("${api.base}|${viewer.guest}|${viewer.id}")

    val pendingRemoval get() = prefs.getBoolean("pendingRemoval", false)

    fun onAccountSelected(base: String, previousAccount: String): Boolean {
        if (TouchAccounts(app, base).current.id == previousAccount) return false
        if (options().enabled) markForRemoval()
        return true
    }

    suspend fun forProfile(api: NativeCatalog): TvOptions {
        val viewer = try {
            scope(api, api.viewer(keepGuest = true))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }
        val current = options().copy(viewerKey = viewer)
        if (current.canEditShelves && viewer == prefs.getString("owner", null)) return current
        return current.copy(channel = false, resume = false)
    }

    fun savePlayerOptions(next: TvOptions) {
        prefs.edit {
            putBoolean("intro", next.intro)
            putBoolean("credits", next.credits)
        }
    }

    suspend fun saveShelfOptions(api: NativeCatalog, next: TvOptions): Boolean {
        if (!next.canEditShelves) return false
        val before = options()
        val remove = pendingRemoval || before.enabled && (
            before.resume && !next.resume || before.channel && !next.channel ||
                next.viewerKey != prefs.getString("owner", null)
            )
        // Commit withdrawals before any network request, including a partial opt-out.
        prefs.edit {
            putString("owner", if (next.enabled) next.viewerKey else "")
            putBoolean("channel", next.channel)
            putBoolean("resume", next.resume)
            putBoolean("pendingRemoval", remove)
        }
        if (remove && !clear()) return false
        if (!next.enabled) return true
        return update(api)
    }

    private fun markForRemoval() = prefs.edit { putBoolean("pendingRemoval", true) }

    suspend fun clear(): Boolean {
        markForRemoval()
        return withContext(Dispatchers.IO) {
            lock.withLock {
                publisher.publish(null, null).also { ok ->
                    art.prune(emptySet())
                    if (ok) prefs.edit { putBoolean("pendingRemoval", false) }
                }
            }
        }
    }

    private fun entries(api: NativeCatalog, home: NativeCatalog.Home): Map<String, ShelfEntry> {
        val owner = scope(api, home.viewer)
        if (owner != prefs.getString("owner", null)) return emptyMap()
        // Only public catalog rows may populate recommendations. Lists and library stay private.
        val rows = home.payload.getJSONArray("rows")
        val publicRows = org.json.JSONArray()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            if (row.optString("kind") == "continue" || row.optString("id") in publicCatalog) publicRows.put(row)
        }
        val visible = JSONObject().put("rows", publicRows).homeShelves(app.resources)
        return launcherEntries(visible, options()).associateBy {
            fingerprint("$owner|${it.keyPrefix}|${it.id}")
        }
    }

    suspend fun resolve(api: NativeCatalog, key: String): String? {
        if (!options().enabled) return null
        return entries(api, api.home("all", fresh = true))[key]?.route()
    }

    suspend fun update(api: NativeCatalog): Boolean {
        if (pendingRemoval && !clear()) return false
        if (!options().enabled) return true
        val home = api.home("all")
        val cards = entries(api, home)
        if (cards.isEmpty()) return clear()
        return withContext(Dispatchers.IO) {
            lock.withLock {
                val channel = mutableListOf<LauncherCard>()
                val watch = mutableListOf<LauncherCard>()
                for ((key, entry) in cards) {
                    currentCoroutineContext().ensureActive()
                    val image = entry.previewPaths.firstNotNullOfOrNull { art.image(api, it) } ?: continue
                    val link = Intent(app, TouchTvActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.Builder().scheme("torsher-touch").authority("home").appendPath(key).build()
                    }
                    val target = if (entry.resume) watch else channel
                    target += LauncherCard(key, entry.data.homeName(), entry.episode, entry.season,
                        entry.millis("position"), entry.millis("duration"), image, link)
                }
                currentCoroutineContext().ensureActive()
                api.checkEpoch(home.viewer.epoch)
                publisher.publish(channel, watch).also { ok ->
                    if (ok) art.prune((channel + watch).map { it.artwork }.toSet())
                }
            }
        }
    }

    companion object {
        private val publicCatalog = setOf("trending", "trendingMovies", "trendingSeries", "popularMovies",
            "popularSeries", "nowPlaying", "onTheAir", "topRatedMovies", "topRatedSeries")
        private val lock = Mutex()
        fun key(intent: Intent): String? {
            if (intent.action != Intent.ACTION_VIEW) return null
            val uri = intent.data ?: return null
            if (uri.scheme != "torsher-touch" || uri.authority != "home" || uri.query != null || uri.fragment != null) return null
            return uri.pathSegments.singleOrNull()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        }
    }
}
