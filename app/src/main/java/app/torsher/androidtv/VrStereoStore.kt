package app.torsher.androidtv

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

private const val MINUTE = 60_000L
private const val STEREO_TTL = 24 * 60 * MINUTE
private const val EMPTY_TTL = 6 * 60 * MINUTE
private const val BACKOFF = 30 * MINUTE
private const val WINDOW = 10 * MINUTE
private const val MAX_PROBES = 4
private const val MAX_ENTRIES = 128
internal val vrMovieId = Regex("tmdb:movie:[0-9]{1,12}")

private fun scopeKey(vararg parts: String) = MessageDigest.getInstance("SHA-256")
    .digest(parts.joinToString("\u0000").toByteArray()).toHexString()

internal fun stereoLabels(values: Collection<String>): Set<String> =
    setOf("SBS", "OU").intersect(values.toSet()).ifEmpty {
        if ("3D" in values) setOf("3D") else emptySet()
    }

internal data class VrSourceResult(val labels: Set<String>, val complete: Boolean)

internal fun readVrSources(data: JSONObject): VrSourceResult {
    val indexers = data.optJSONObject("indexers")
    val rows = data.getJSONArray("candidates")
    val labels = mutableSetOf<String>()
    for (i in 0 until rows.length()) {
        val row = rows.optJSONObject(i) ?: continue
        if (row.optString("confidence") != "high") continue
        labels += vrSourceLabels(row.optString("title").take(1024))
        if ("SBS" in labels && "OU" in labels) break
    }
    return VrSourceResult(
        stereoLabels(labels),
        indexers != null && indexers.optInt("total") > 0 && indexers.optJSONArray("failed")?.length() == 0,
    )
}

// A search can fan out to multiple indexers. Reserve a slot before I/O, even if the
// view goes away during the request. The budget survives reopening the app.
internal class VrStereoStore(
    private val prefs: SharedPreferences,
    private val server: String,
    private val account: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context, server: String) : this(
        context.getSharedPreferences("vr-stereo", Context.MODE_PRIVATE),
        server, TouchAccounts(context, server).current.id,
    )

    private data class Entry(val at: Long, val labels: Set<String>) {
        fun valid(now: Long) = now - at in 0 until (if (labels.isEmpty()) EMPTY_TTL else STEREO_TTL)
    }

    private val budget = "limit-" + scopeKey(server)
    private var scope = ""
    private val records = linkedMapOf<String, Entry>()
    var viewer: NativeCatalog.Viewer? = null
        private set
    var matches by mutableStateOf<Map<String, Set<String>>>(emptyMap())
        private set
    var checking by mutableStateOf<String?>(null)
        private set

    fun bind(active: NativeCatalog.Viewer) {
        viewer = active
        scope = scopeKey(server, account, active.id, active.ageLimit.toString(), active.language)
        records.clear()
        if (!active.guest) {
            val now = clock()
            val json = runCatching { JSONObject(prefs.getString(scope, null) ?: "{}") }.getOrNull()
            json?.keys()?.forEach { id ->
                val row = json.optJSONArray(id) ?: return@forEach
                val entry = Entry(row.optLong(0), stereoLabels(row.optString(1).split(',')))
                if (vrMovieId.matches(id) && entry.valid(now)) records[id] = entry
            }
        }
        publish()
    }

    private fun publish() {
        matches = records.filterValues { it.labels.isNotEmpty() }.mapValues { it.value.labels }
    }

    private fun save(id: String, labels: Set<String>) {
        records.remove(id)
        records[id] = Entry(clock(), labels)
        while (records.size > MAX_ENTRIES) records.remove(records.keys.first())
        val serialized = JSONObject()
        records.forEach { (key, value) ->
            serialized.put(key, JSONArray().put(value.at).put(value.labels.joinToString(",")))
        }
        prefs.edit { putString(scope, serialized.toString()) }
        publish()
    }

    fun manual(active: NativeCatalog.Viewer, id: String, values: Collection<String>) {
        if (viewer != active || active.guest || !vrMovieId.matches(id)) return
        val labels = stereoLabels(values)
        if (labels.isNotEmpty()) save(id, labels)
    }

    private fun reserve(now: Long): Boolean {
        val until = prefs.getLong("$budget-pause", 0)
        if (until - now in 1..BACKOFF) return false
        val recent = prefs.getString(budget, null).orEmpty().split(',')
            .mapNotNull { it.toLongOrNull() }.filter { now - it in 0 until WINDOW }
        if (recent.size >= MAX_PROBES || recent.any { now - it < 30_000L }) return false
        prefs.edit { putString(budget, (recent + now).joinToString(",")) }
        return true
    }

    private fun pause() = prefs.edit { putLong("$budget-pause", clock() + BACKOFF) }

    /** Called serially from the visible Quest tab. Never refresh, launch, or download a source. */
    suspend fun checkNext(api: NativeCatalog, active: NativeCatalog.Viewer, visible: Collection<String>) {
        if (active.guest || viewer != active || checking != null) return
        val now = clock()
        if (records.entries.removeAll { !it.value.valid(now) }) publish()
        val id = visible.firstOrNull { vrMovieId.matches(it) && it !in records } ?: return
        api.checkEpoch(active.epoch)
        if (!reserve(now)) return
        checking = id
        try {
            val payload = try {
                api.get("/api/titles/$id/sources")
            } catch (e: NativeCatalog.Failure) {
                if (e.status != 403) throw e
                // A viewer may browse titles without permission to search for sources.
                pause()
                return
            }
            val result = withContext(Dispatchers.Default) { readVrSources(payload) }
            currentCoroutineContext().ensureActive()
            if (!result.complete) pause()
            if (viewer != active || id in records || (!result.complete && result.labels.isEmpty())) return
            // The sources endpoint checks access but does not echo the profile ID.
            if (api.viewer(keepGuest = true) != active) throw NativeCatalog.Failure(409)
            api.checkEpoch(active.epoch)
            if (viewer == active && id !in records) save(id, result.labels)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pause()
            if (e is NativeCatalog.Failure && e.sessionChanged) throw e
        } finally {
            checking = null
        }
    }
}
