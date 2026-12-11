package com.vesper.tv.apps

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.tv.TvContract
import android.net.Uri
import com.vesper.tv.Out

/**
 * A row of Android's Watch Next (TvProvider's watch_next_program), as an app wrote it: what the household left
 * half-watched in it ([type] continue) or the next episode it offers ([type] next), its pictures, where OK goes ([intent],
 * an intent URI) and when the app last dated it.
 */
data class WatchNextRow(
    val packageName: String,
    val type: Int,
    val title: String,
    val episodeTitle: String? = null,
    val season: String? = null,
    val episode: String? = null,
    val poster: String? = null,
    val thumbnail: String? = null,
    val intent: String? = null,
    val engagedMs: Long = 0L,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

/** A channel an app publishes to Google TV's home (TvProvider's channel): YouTube's «Recomendados». */
data class TvChannel(val id: Long, val packageName: String, val name: String)

/** A program of such a channel (preview_program): a video of YouTube's recommended channel, with its channel as [author]. */
data class PreviewProgram(
    val id: Long,
    val packageName: String,
    val channelId: Long,
    val title: String,
    val poster: String? = null,
    val thumbnail: String? = null,
    val intent: String? = null,
    val weight: Int = 0,
    val durationMs: Long = 0L,
    val author: String? = null,
)

/**
 * What the TV's apps publish to Android's TvProvider for Google TV's home, read with READ_TV_LISTINGS (Kodyfin's companion's
 * TvListings, on this TV since 1 December 2026): Watch Next, which Seguir viendo takes the household's services' cards from,
 * and the apps' channels, which Recomendado en YouTube takes YouTube's from. A runtime permission: Ajustes › Inicio asks
 * Android's question as its switch is turned on, and the TV session grants it from the computer (tvspike.py, pm grant). No
 * selection (the provider refuses one without ACCESS_ALL_EPG_DATA, and shows such a reader only the rows marked searchable,
 * every app's default) and named columns (some builds fail on the default projection): every row, filtered in code. Nothing
 * of it is logged but counts.
 */
object TvListings {
    const val PERMISSION = "android.permission.READ_TV_LISTINGS"
    const val YOUTUBE = "com.google.android.youtube.tv"
    /** TvContract.WatchNextPrograms' kinds Seguir viendo takes: in progress and next (not new, nor the watchlist). */
    const val CONTINUE = 0
    const val NEXT = 1

    private val WATCH_NEXT = arrayOf(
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

    fun granted(context: Context): Boolean = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Every app's Watch Next rows; none without the permission or when the provider refuses. */
    fun watchNext(context: Context): List<WatchNextRow> =
        query(context, TvContract.WatchNextPrograms.CONTENT_URI, WATCH_NEXT) { c ->
            WatchNextRow(packageName = c.text(0).orEmpty(), type = c.number(1)?.toInt() ?: -1, title = c.text(2).orEmpty(),
                episodeTitle = c.text(3), season = c.text(4), episode = c.text(5), poster = c.text(6), thumbnail = c.text(7),
                intent = c.text(8), engagedMs = c.number(9) ?: 0L, positionMs = c.number(10) ?: 0L, durationMs = c.number(11) ?: 0L)
        }

    /** Every app's channels. */
    fun channels(context: Context): List<TvChannel> =
        query(context, TvContract.Channels.CONTENT_URI, CHANNELS) { c ->
            TvChannel(c.number(0) ?: -1L, c.text(1).orEmpty(), c.text(2).orEmpty())
        }

    /** Every app's channels' programs. */
    fun previewPrograms(context: Context): List<PreviewProgram> =
        query(context, TvContract.PreviewPrograms.CONTENT_URI, PREVIEW) { c ->
            PreviewProgram(id = c.number(0) ?: -1L, packageName = c.text(1).orEmpty(), channelId = c.number(2) ?: -1L,
                title = c.text(3).orEmpty(), poster = c.text(4), thumbnail = c.text(5), intent = c.text(6),
                weight = c.number(7)?.toInt() ?: 0, durationMs = c.number(8) ?: 0L, author = c.text(9))
        }

    private fun <T> query(context: Context, table: Uri, columns: Array<String>, row: (Cursor) -> T): List<T> {
        if (!granted(context)) return emptyList()
        val resolver: ContentResolver = context.contentResolver
        return try {
            resolver.query(table, columns, null, null, null)?.use { cursor ->
                buildList(cursor.count) { while (cursor.moveToNext()) add(row(cursor)) }
            }.orEmpty()
        } catch (e: RuntimeException) {
            // A SecurityException, or an SQLiteException on a build with other columns
            Out.failure("tv listings: ${table.lastPathSegment} not read", e)
            emptyList()
        }
    }

    private fun Cursor.text(column: Int): String? = if (isNull(column)) null else getString(column)?.takeIf { it.isNotBlank() }
    private fun Cursor.number(column: Int): Long? = if (isNull(column)) null else getLong(column)

    /**
     * An app opened on one of its rows' own intents ([uri], as Intent.toUri wrote it): YouTube on its video, Netflix on the
     * episode where it was left. Kept to [packageName], as the companion kept it: an intent naming another app's component,
     * or Vesper's own, is refused, its selector and any grant of Vesper's files dropped. At the app's home when the intent
     * cannot be read or nothing takes it; false when the app is not on the TV.
     */
    fun open(context: Context, packageName: String, uri: String?): Boolean {
        intentOf(uri, packageName)?.let { intent ->
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
            Out.i("tv listings: $packageName took no intent of its row, its home instead")
        }
        return AppCatalog.launch(context, packageName)
    }

    private fun intentOf(uri: String?, packageName: String): Intent? {
        if (uri.isNullOrBlank() || packageName.isBlank()) return null
        val intent = try {
            Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
        } catch (_: Exception) {
            return null
        }
        val named = intent.component?.packageName ?: intent.`package`
        if (named != null && named != packageName) return null
        intent.selector = null
        intent.flags = (intent.flags and GRANTS.inv()) or Intent.FLAG_ACTIVITY_NEW_TASK
        if (intent.component == null) intent.setPackage(packageName)
        return intent
    }

    private const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
}
