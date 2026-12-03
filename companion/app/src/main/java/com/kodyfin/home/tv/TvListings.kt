package com.kodyfin.home.tv

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.tv.TvContract
import android.net.Uri
import android.util.Log

/**
 * Reads TvProvider with READ_TV_LISTINGS, a runtime permission: the companion asks once, or
 * `adb shell pm grant com.kodyfin.home android.permission.READ_TV_LISTINGS` grants it.
 * No selection (the provider refuses one without ACCESS_ALL_EPG_DATA) and named columns
 * (some builds fail on the default projection): every row, filtered in code.
 */
object TvListings {
    const val PERMISSION = "android.permission.READ_TV_LISTINGS"
    private const val TAG = "KodyfinHome"

    fun granted(context: Context) = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    private val WATCH_NEXT = arrayOf(
        TvContract.WatchNextPrograms._ID,
        TvContract.WatchNextPrograms.COLUMN_PACKAGE_NAME,
        TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
        TvContract.WatchNextPrograms.COLUMN_TITLE,
        TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE,
        TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
        TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
        TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI,
        TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI,
        TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
        TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
        TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
        TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS,
    )

    private val CHANNELS = arrayOf(
        TvContract.Channels._ID,
        TvContract.Channels.COLUMN_PACKAGE_NAME,
        TvContract.Channels.COLUMN_DISPLAY_NAME,
        TvContract.Channels.COLUMN_BROWSABLE,
    )

    private val PREVIEW = arrayOf(
        TvContract.PreviewPrograms._ID,
        TvContract.PreviewPrograms.COLUMN_PACKAGE_NAME,
        TvContract.PreviewPrograms.COLUMN_CHANNEL_ID,
        TvContract.PreviewPrograms.COLUMN_TITLE,
        TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI,
        TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI,
        TvContract.PreviewPrograms.COLUMN_INTENT_URI,
        TvContract.PreviewPrograms.COLUMN_WEIGHT,
        TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS,
        TvContract.PreviewPrograms.COLUMN_AUTHOR,
    )

    fun watchNext(context: Context): List<WatchNextRow> =
        query(context.contentResolver, TvContract.WatchNextPrograms.CONTENT_URI, WATCH_NEXT) { c ->
            WatchNextRow(
                id = c.getLong(0), packageName = c.str(1) ?: "", watchNextType = c.int(2) ?: -1,
                title = c.str(3) ?: "", episodeTitle = c.str(4), season = c.str(5), episode = c.str(6),
                posterUri = c.str(7), thumbnailUri = c.str(8), intentUri = c.str(9),
                lastEngagementMs = c.long(10) ?: 0, positionMs = c.long(11) ?: 0, durationMs = c.long(12) ?: 0,
            )
        }

    fun channels(context: Context): List<TvChannel> =
        query(context.contentResolver, TvContract.Channels.CONTENT_URI, CHANNELS) { c ->
            TvChannel(c.getLong(0), c.str(1) ?: "", c.str(2) ?: "", (c.int(3) ?: 0) == 1)
        }

    fun previewPrograms(context: Context): List<PreviewProgram> =
        query(context.contentResolver, TvContract.PreviewPrograms.CONTENT_URI, PREVIEW) { c ->
            PreviewProgram(
                id = c.getLong(0), packageName = c.str(1) ?: "", channelId = c.long(2) ?: -1,
                title = c.str(3) ?: "", posterUri = c.str(4), thumbnailUri = c.str(5), intentUri = c.str(6),
                weight = c.int(7) ?: 0, durationMs = c.long(8) ?: 0, author = c.str(9),
            )
        }

    /** One row's own intent, read back by id: what a card launches, never an intent passed in. */
    fun intentUriOf(context: Context, table: Uri, rowId: Long, packageName: String): String? {
        val uri = if (table == TvContract.PreviewPrograms.CONTENT_URI) TvContract.buildPreviewProgramUri(rowId)
        else TvContract.buildWatchNextProgramUri(rowId)
        return query(context.contentResolver, uri, arrayOf(
            TvContract.BaseTvColumns.COLUMN_PACKAGE_NAME, TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
        )) { c -> c.str(0) to c.str(1) }.firstOrNull { it.first == packageName }?.second
    }

    private fun <T> query(resolver: ContentResolver, uri: Uri, projection: Array<String>, row: (Cursor) -> T): List<T> =
        try {
            resolver.query(uri, projection, null, null, null)?.use { cursor ->
                val found = ArrayList<T>(cursor.count)
                while (cursor.moveToNext()) found.add(row(cursor))
                found
            } ?: emptyList()
        } catch (e: SecurityException) {
            Log.w(TAG, "TvProvider refused $uri: ${e.message}")
            emptyList()
        } catch (e: RuntimeException) { // SQLiteException on builds with odd columns
            Log.w(TAG, "TvProvider failed on $uri: ${e.message}")
            emptyList()
        }

    private fun Cursor.str(i: Int): String? = if (isNull(i)) null else getString(i)
    private fun Cursor.int(i: Int): Int? = if (isNull(i)) null else getInt(i)
    private fun Cursor.long(i: Int): Long? = if (isNull(i)) null else getLong(i)
}
