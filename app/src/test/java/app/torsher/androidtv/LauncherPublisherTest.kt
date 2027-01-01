package app.torsher.androidtv

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.MatrixCursor
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.Programs
import android.net.Uri
import android.provider.BaseColumns._ID
import androidx.test.core.app.ApplicationProvider
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.TvContractCompat.BaseTvColumns.COLUMN_PACKAGE_NAME
import androidx.tvprovider.media.tv.TvContractCompat.Channels
import androidx.tvprovider.media.tv.TvContractCompat.WatchNextPrograms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherPublisherTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val publisher = LauncherPublisher(context)

    @Test
    @Config(sdk = [25])
    fun unsupportedAndroidVersionDoesNotPublish() {
        assertFalse(publisher.publish(listOf(card("first")), null))
    }

    @Test fun missingProviderReturnsFailure() {
        assertFalse(publisher.publish(null, null))
    }

    @Test fun previewCardsAreOrderedAndTurningTheFeedOffClearsItsChannel() {
        val provider = provider()
        val channel = provider.insert(Channels.CONTENT_URI, channelValues(context.packageName))
        val otherChannel = provider.insert(Channels.CONTENT_URI, channelValues("other.app"))
        val channelId = ContentUris.parseId(channel)
        val first = card("first")
        val second = card("second")

        assertTrue(publisher.publish(listOf(first, second, first), null))
        val rows = provider.tables.getValue(PreviewPrograms.CONTENT_URI)
        val firstId = rows.entries.single { it.value.getAsString(Programs.COLUMN_TITLE) == first.title }.key
        val secondId = rows.entries.single { it.value.getAsString(Programs.COLUMN_TITLE) == second.title }.key
        assertEquals(2, rows.size)
        assertEquals(channelId, rows.getValue(firstId).getAsLong(PreviewPrograms.COLUMN_CHANNEL_ID).toLong())
        assertTrue(rows.getValue(firstId).weight > rows.getValue(secondId).weight)

        assertTrue(publisher.publish(listOf(second, first), null))
        assertTrue(rows.getValue(firstId).weight < rows.getValue(secondId).weight)

        assertTrue(publisher.publish(emptyList(), null))
        assertTrue(rows.isEmpty())
        assertEquals(setOf(ContentUris.parseId(otherChannel)), provider.tables.getValue(Channels.CONTENT_URI).keys)
    }

    @Test fun watchNextUpdatesInPlaceAndKeepsDismissalsAcrossClearAndReenable() {
        val provider = provider()
        val otherProgram = provider.insert(WatchNextPrograms.CONTENT_URI, ContentValues().apply {
            put(COLUMN_PACKAGE_NAME, "other.app")
            put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, "resume:episode")
        })
        val savedByViewer = provider.insert(WatchNextPrograms.CONTENT_URI, ContentValues().apply {
            put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST)
            put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, "preview:episode")
        })
        val otherIds = setOf(ContentUris.parseId(otherProgram), ContentUris.parseId(savedByViewer))
        val card = card("episode")
        assertTrue(publisher.publish(null, listOf(card)))
        val rows = provider.tables.getValue(WatchNextPrograms.CONTENT_URI)
        val id = rows.keys.single { it !in otherIds }
        val original = rows.getValue(id)
        val engaged = original.getAsLong(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS)
        assertEquals("2", original.getAsString(Programs.COLUMN_SEASON_DISPLAY_NUMBER))
        assertEquals("3", original.getAsString(Programs.COLUMN_EPISODE_DISPLAY_NUMBER))
        assertEquals(card.intent.data, Intent.parseUri(
            original.getAsString(PreviewPrograms.COLUMN_INTENT_URI), Intent.URI_INTENT_SCHEME,
        ).data)

        val renamed = card.copy(title = "Updated title")
        assertTrue(publisher.publish(null, listOf(renamed)))
        assertEquals(engaged, rows.getValue(id).getAsLong(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS))
        assertTrue(publisher.publish(null, listOf(renamed.copy(positionMs = 180_000))))
        assertEquals(180_000, rows.getValue(id).getAsInteger(PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS).toInt())
        assertEquals(otherIds + id, rows.keys)

        rows.getValue(id).put(PreviewPrograms.COLUMN_BROWSABLE, 0)
        assertTrue(publisher.publish(null, emptyList()))
        assertTrue(LauncherPublisher(context).publish(null, listOf(renamed)))
        assertEquals(otherIds, rows.keys)
    }

    private fun card(key: String) = LauncherCard(
        key = key, title = key, episode = 3, season = 2, positionMs = 60_000, durationMs = 400_000,
        artwork = Uri.parse("content://launcher-art/$key"),
        intent = Intent(Intent.ACTION_VIEW, Uri.parse("touch://title/$key")),
    )

    private fun channelValues(owner: String) = ContentValues().apply {
        put(COLUMN_PACKAGE_NAME, owner)
        put(Channels.COLUMN_TYPE, Channels.TYPE_PREVIEW)
        put(Channels.COLUMN_INTERNAL_PROVIDER_ID, "touch.tv.home")
    }

    private val ContentValues.weight get() = getAsInteger(PreviewPrograms.COLUMN_WEIGHT).toInt()

    private fun provider() = Robolectric.setupContentProvider(TestTvProvider::class.java, TvContractCompat.AUTHORITY)

    class TestTvProvider : ContentProvider() {
        val tables = mutableMapOf<Uri, MutableMap<Long, ContentValues>>()
        private var nextId = 1L

        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null

        private fun table(uri: Uri): MutableMap<Long, ContentValues> =
            tables.getOrPut(Uri.parse("content://${uri.authority}/${uri.pathSegments.first()}")) { linkedMapOf() }

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): MatrixCursor {
            val columns = checkNotNull(projection)
            val channel = uri.getQueryParameter("channel")?.toLong()
            val id = uri.pathSegments.getOrNull(1)?.toLong()
            return MatrixCursor(columns).apply {
                for ((rowId, values) in table(uri)) {
                    if (id != null && id != rowId) continue
                    if (channel != null && channel != values.getAsLong(PreviewPrograms.COLUMN_CHANNEL_ID)) continue
                    addRow(columns.map { values.get(it) })
                }
            }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = nextId++
            table(uri)[id] = ContentValues(checkNotNull(values)).apply {
                put(_ID, id)
                if (!containsKey(COLUMN_PACKAGE_NAME)) put(COLUMN_PACKAGE_NAME, checkNotNull(context).packageName)
                if (!containsKey(PreviewPrograms.COLUMN_BROWSABLE)) put(PreviewPrograms.COLUMN_BROWSABLE, 1)
            }
            return ContentUris.withAppendedId(uri, id)
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val row = table(uri)[ContentUris.parseId(uri)] ?: return 0
            row.putAll(checkNotNull(values))
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
            if (table(uri).remove(ContentUris.parseId(uri)) == null) 0 else 1
    }
}
