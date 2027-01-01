package app.torsher.androidtv

import android.content.BroadcastReceiver
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.Programs
import android.net.Uri
import android.os.Build
import android.provider.BaseColumns._ID
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import androidx.tvprovider.media.tv.PreviewChannel
import androidx.tvprovider.media.tv.PreviewChannelHelper
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.TvContractCompat.BaseTvColumns.COLUMN_PACKAGE_NAME
import androidx.tvprovider.media.tv.TvContractCompat.Channels
import androidx.tvprovider.media.tv.TvContractCompat.WatchNextPrograms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal class LauncherPublisher(context: Context) {
    private val app = context.applicationContext

    fun publish(channel: List<LauncherCard>?, watchNext: List<LauncherCard>?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return synchronized(launcherProviderLock) {
            val provider = LauncherProvider(app)
            val channelOk = providerOperation { provider.publishChannel(channel.orEmpty()) }
            val watchNextOk = providerOperation { provider.publishWatchNext(watchNext.orEmpty()) }
            channelOk && watchNextOk
        }
    }
}

class LauncherProgramDismissedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val feed = when (intent.action) {
            TvContractCompat.ACTION_PREVIEW_PROGRAM_BROWSABLE_DISABLED -> LauncherFeed.PREVIEW
            TvContractCompat.ACTION_WATCH_NEXT_PROGRAM_BROWSABLE_DISABLED -> LauncherFeed.WATCH_NEXT
            else -> return
        }
        val id = intent.getLongExtra(feed.dismissedRowExtra, -1L)
        if (id < 0) return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                synchronized(launcherProviderLock) {
                    providerOperation { LauncherProvider(app).dismiss(feed, id) }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

private val launcherProviderLock = Any()

private fun providerOperation(block: () -> Unit): Boolean = try {
    block()
    true
} catch (error: Exception) {
    Log.w("LauncherPublisher", "TV provider operation failed (${error.javaClass.simpleName})")
    false
}

private enum class LauncherFeed(val table: Uri, val keyPrefix: String, val dismissedRowExtra: String) {
    PREVIEW(
        TvContractCompat.PreviewPrograms.CONTENT_URI,
        "preview:",
        TvContractCompat.EXTRA_PREVIEW_PROGRAM_ID,
    ),
    WATCH_NEXT(
        WatchNextPrograms.CONTENT_URI,
        "resume:",
        TvContractCompat.EXTRA_WATCH_NEXT_PROGRAM_ID,
    );

    fun rowUri(id: Long): Uri = ContentUris.withAppendedId(table, id)
}

private const val CHANNEL_PROVIDER_ID = "touch.tv.home"
private const val DISMISSALS_PREFS = "launcher_dismissals"

@RequiresApi(Build.VERSION_CODES.O)
private class LauncherProvider(private val app: Context) {
    private val resolver = app.contentResolver
    private val dismissals = app.getSharedPreferences(DISMISSALS_PREFS, Context.MODE_PRIVATE)

    fun publishChannel(cards: List<LauncherCard>) {
        val channels = rows(
            Channels.CONTENT_URI,
            arrayOf(_ID, COLUMN_PACKAGE_NAME, Channels.COLUMN_TYPE, Channels.COLUMN_INTERNAL_PROVIDER_ID),
        ) { cursor ->
            cursor.getLong(0).takeIf {
                cursor.getString(1) == app.packageName &&
                    cursor.getString(2) == Channels.TYPE_PREVIEW &&
                    cursor.getString(3) == CHANNEL_PROVIDER_ID
            }
        }
        if (cards.isEmpty()) {
            for (id in channels) {
                reconcilePreview(id, emptyList())
                resolver.delete(TvContractCompat.buildChannelUri(id), null, null)
            }
            return
        }

        val feed = LauncherFeed.PREVIEW
        val id = channels.firstOrNull() ?: run {
            if (cards.all { dismissals.getBoolean(feed.keyPrefix + it.key, false) }) return
            createChannel()
        }
        reconcilePreview(id, cards)
    }

    private fun reconcilePreview(id: Long, cards: List<LauncherCard>) {
        val uri = TvContractCompat.buildPreviewProgramsUriForChannel(id)
        reconcile(LauncherFeed.PREVIEW, cards, uri) { _, _, weight, values ->
            values.put(PreviewPrograms.COLUMN_CHANNEL_ID, id)
            values.put(PreviewPrograms.COLUMN_WEIGHT, weight)
        }
    }

    private fun createChannel(): Long {
        val launchIntent = checkNotNull(app.packageManager.getLeanbackLaunchIntentForPackage(app.packageName))
        val logo = checkNotNull(app.getDrawable(R.mipmap.ic_launcher)).toBitmap(80, 80)
        val channel = PreviewChannel.Builder()
            .setDisplayName("Torsher Touch TV")
            .setInternalProviderId(CHANNEL_PROVIDER_ID)
            .setAppLinkIntent(launchIntent)
            .setLogo(logo)
            .build()
        val id = PreviewChannelHelper(app).publishChannel(channel)
        check(id >= 0)
        TvContractCompat.requestChannelBrowsable(app, id)
        return id
    }

    fun publishWatchNext(cards: List<LauncherCard>) {
        val feed = LauncherFeed.WATCH_NEXT
        val now = System.currentTimeMillis()
        reconcile(feed, cards, feed.table) { card, current, weight, values ->
            val type = if (card.episode > 0 && card.positionMs <= 0) WatchNextPrograms.WATCH_NEXT_TYPE_NEXT
                else WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE
            values.put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, type)
            val unchanged = current != null && playbackColumns.all { column ->
                current.values[column] == values.getAsString(column)
            }
            val engaged = current?.values?.get(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS)?.toLongOrNull()
            values.put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, if (unchanged && engaged != null) {
                engaged
            } else {
                now - (cards.size - weight)
            })
        }
    }

    private fun reconcile(
        feed: LauncherFeed,
        cards: List<LauncherCard>,
        queryUri: Uri,
        completeValues: (LauncherCard, ProgramRow?, Int, ContentValues) -> Unit,
    ) {
        val existing = programRows(feed, queryUri)
        val byKey = existing.groupBy(ProgramRow::key)
        val hidden = existing.filter(ProgramRow::dismissed)
        if (hidden.isNotEmpty()) {
            dismissals.edit(commit = true) {
                for (row in hidden) putBoolean(row.key, true)
            }
        }
        val operations = ArrayList<ContentProviderOperation>()
        val keptIds = mutableSetOf<Long>()
        for ((index, card) in cards.distinctBy(LauncherCard::key).withIndex()) {
            val key = feed.keyPrefix + card.key
            if (dismissals.getBoolean(key, false)) continue
            val current = byKey[key]?.firstOrNull()
            val values = cardValues(card, key)
            completeValues(card, current, cards.size - index, values)
            if (current == null) {
                operations += ContentProviderOperation.newInsert(feed.table).withValues(values).build()
            } else {
                keptIds += current.id
                if (feed == LauncherFeed.PREVIEW) values.remove(PreviewPrograms.COLUMN_CHANNEL_ID)
                if (values.keySet().any { column -> current.values[column] != values.getAsString(column) }) {
                    operations += ContentProviderOperation.newUpdate(feed.rowUri(current.id))
                        .withValues(values).withExpectedCount(1).build()
                }
            }
        }
        for (row in existing) {
            if (row.id !in keptIds) operations += ContentProviderOperation.newDelete(feed.rowUri(row.id)).build()
        }
        if (operations.isNotEmpty()) resolver.applyBatch(TvContractCompat.AUTHORITY, operations)
    }

    fun dismiss(feed: LauncherFeed, id: Long) {
        val uri = feed.rowUri(id)
        val row = programRows(feed, uri).singleOrNull() ?: return
        // A launcher broadcast cannot be trusted to change the state of a visible item.
        if (!row.dismissed) return
        dismissals.edit(commit = true) { putBoolean(row.key, true) }
        resolver.delete(uri, null, null)
    }

    private data class ProgramRow(val id: Long, val key: String, val values: Map<String, String?>) {
        val dismissed get() = values[PreviewPrograms.COLUMN_BROWSABLE] == "0"
    }

    private fun programRows(feed: LauncherFeed, uri: Uri): List<ProgramRow> {
        val feedColumns = when (feed) {
            LauncherFeed.PREVIEW -> arrayOf(PreviewPrograms.COLUMN_CHANNEL_ID, PreviewPrograms.COLUMN_WEIGHT)
            LauncherFeed.WATCH_NEXT -> arrayOf(
                WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
                WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            )
        }
        val projection = programColumns + feedColumns
        return rows(uri, projection) { cursor ->
            val key = cursor.getString(2)
            if (cursor.getString(1) == app.packageName && key != null && key.startsWith(feed.keyPrefix)) {
                val values = projection.withIndex().associate { (index, column) -> column to cursor.getString(index) }
                ProgramRow(cursor.getLong(0), key, values)
            } else null
        }
    }

    private fun <T> rows(uri: Uri, columns: Array<String>, convert: (Cursor) -> T?): List<T> =
        checkNotNull(resolver.query(uri, columns, null, null, null)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) convert(cursor)?.let(::add)
            }
        }

    private fun cardValues(card: LauncherCard, key: String) = ContentValues().apply {
        put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, key)
        put(PreviewPrograms.COLUMN_CONTENT_ID, card.key)
        put(Programs.COLUMN_TITLE, card.title)
        put(PreviewPrograms.COLUMN_INTENT_URI, card.intent.toUri(Intent.URI_INTENT_SCHEME))
        put(Programs.COLUMN_POSTER_ART_URI, card.artwork.toString())
        put(Programs.COLUMN_SEARCHABLE, 0)
        put(PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, PreviewPrograms.ASPECT_RATIO_16_9)
        put(PreviewPrograms.COLUMN_TYPE, if (card.episode > 0) PreviewPrograms.TYPE_TV_EPISODE else PreviewPrograms.TYPE_MOVIE)
        put(Programs.COLUMN_EPISODE_DISPLAY_NUMBER, card.episode.takeIf { it > 0 }?.toString())
        put(Programs.COLUMN_SEASON_DISPLAY_NUMBER, card.season.takeIf { card.episode > 0 && it >= 0 }?.toString())
        val duration = card.durationMs.coerceAtLeast(0)
        put(PreviewPrograms.COLUMN_DURATION_MILLIS, duration)
        val position = card.positionMs.coerceAtLeast(0)
        put(PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, if (duration > 0) position.coerceAtMost(duration) else position)
    }

    private val playbackColumns = arrayOf(
        PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
        Programs.COLUMN_EPISODE_DISPLAY_NUMBER,
        Programs.COLUMN_SEASON_DISPLAY_NUMBER,
    )
    private val programColumns = arrayOf(
        _ID,
        COLUMN_PACKAGE_NAME,
        PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID,
        PreviewPrograms.COLUMN_BROWSABLE,
        PreviewPrograms.COLUMN_CONTENT_ID,
        Programs.COLUMN_TITLE,
        PreviewPrograms.COLUMN_INTENT_URI,
        Programs.COLUMN_POSTER_ART_URI,
        Programs.COLUMN_SEARCHABLE,
        PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
        PreviewPrograms.COLUMN_TYPE,
        PreviewPrograms.COLUMN_DURATION_MILLIS,
    ) + playbackColumns
}
