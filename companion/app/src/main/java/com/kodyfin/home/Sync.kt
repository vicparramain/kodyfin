package com.kodyfin.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import com.kodyfin.home.merge.CardTexts
import com.kodyfin.home.merge.Timeline
import com.kodyfin.home.tv.AppEntry
import com.kodyfin.home.tv.Banners
import com.kodyfin.home.tv.Handoff
import com.kodyfin.home.tv.TvListings
import com.kodyfin.home.tv.TvRows
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Writes what Kodyfin needs from Android to the companion's folder in shared storage
 * (Android/media/com.kodyfin.home/kodyfin/): apps.json with the TV apps, Netflix's Continue
 * watching (with each card's last activity) and YouTube's preview channel, and the apps' banners.
 * Kodi reads it there with its All files access. Runs by itself as TvProvider's rows or the apps
 * change (BackgroundSync, from 0.7.0), and as before at Home's cold start and at an older Kodyfin's
 * request (SyncActivity). Returns whether anything changed.
 */
object Sync {
    private const val TAG = "KodyfinHome"
    // Banners.BIG is twice the 320x180 Kodyfin draws on Inicio: the GUI only ever draws them smaller
    // (exactly half at rest; zoomed 1.06 in focus, still smaller), never stretched. At 352x198 from the
    // TV's xhdpi banner (320x180) each was stretched 1.1 here and shrunk 0.91 by Kodi: soft on the TV
    // (the user, 1 December 2026: the logos "un poco borrosos"). Banners.SMALL, beside it, is for the
    // smaller tiles, which the big one aliases in (Kodi 22 does not resize pictures as it caches them).

    /** The apps as the last run that read them listed them: what a run with apps = false reuses. */
    private var lastApps: List<AppEntry>? = null

    /** When the last run ended (SystemClock.elapsedRealtime), 0 before the first. */
    @Volatile
    var lastRunAt = 0L
        private set

    fun folder(context: Context): File? =
        @Suppress("DEPRECATION") context.externalMediaDirs.firstOrNull()?.let { File(it, Handoff.FOLDER) }

    /**
     * One run at a time: BackgroundSync's and KodiCommandService's share the files. [apps] false reuses
     * the apps the last run read, and their banners as it left them, when nothing was installed, removed or
     * updated since (BackgroundSync hears it): a change of TvProvider's rows reads only TvProvider. They are
     * read all the same when no run has read them yet or the folder had to be made again.
     */
    @Synchronized
    fun run(context: Context, texts: CardTexts = AndroidTexts(context), apps: Boolean = true): Boolean {
        val dir = folder(context) ?: return false
        val made = !dir.isDirectory
        if (made && !dir.mkdirs()) return false
        val now = System.currentTimeMillis()
        val granted = TvListings.granted(context)
        val watchNext = if (granted) TvListings.watchNext(context) else emptyList()
        val channels = if (granted) TvListings.channels(context) else emptyList()
        val programs = if (granted) TvListings.previewPrograms(context) else emptyList()
        Log.i(TAG, "listings ${if (granted) "granted" else "not granted"}: " + TvRows.summary(watchNext, channels, programs))

        // Every service that publishes, not only Netflix: Kodyfin keeps the ones in Mis servicios
        val continued = TvRows.continueWatchingAll(watchNext, now, exclude = setOf(context.packageName))
        if (granted) Log.i(TAG, "continue kept: " + continued.groupingBy { it.packageName }.eachCount().toSortedMap()
            .entries.joinToString("; ") { "${it.key}=${it.value}" }.ifEmpty { "none" })
        val others = Timeline.fromWatchNext(continued, texts)
        val youtube = TvRows.channelPrograms(channels, programs, TvRows.YOUTUBE)

        var changed = false
        val kept = lastApps
        val entries = if (apps || made || kept == null) {
            val (read, drawn) = installedApps(context, dir)
            lastApps = read
            changed = drawn
            read
        } else kept
        val watchlist = Timeline.fromWatchNext(TvRows.watchlist(watchNext), texts)
        val lastApp = context.getSharedPreferences("kodyfin_home", Context.MODE_PRIVATE).getString("last_app", null)
        val json = Handoff.json(now, granted, entries, others + watchlist, youtube, SystemTargets.describe(context))
            .put("last_app", lastApp ?: JSONObject.NULL)
        // "written" changes every time: compare without it
        val stable = json.toString().replace(Regex("\"written\":\\d+,?"), "")
        val stamp = File(dir, ".digest")
        val digest = sha1(stable.toByteArray())
        if (!stamp.exists() || stamp.readText() != digest) {
            writeIfChanged(File(dir, Handoff.FILE), json.toString(2).toByteArray())
            stamp.writeText(digest)
            changed = true
        }
        lastRunAt = SystemClock.elapsedRealtime()
        return changed
    }

    /** The TV apps as apps.json lists them, each banner drawn again where it is stale; and whether any was. */
    private fun installedApps(context: Context, dir: File): Pair<List<AppEntry>, Boolean> {
        var drawn = false
        val apps = AppCatalog.tvApps(context).map { app ->
            val drawable = app.banner ?: app.icon
            if (drawable != null) {
                // Each drawing once per install or update of the app, not at every sync, and again when
                // drawn at another size; both from the same drawable, at the app's highest density
                for ((name, size) in Banners.of(app.packageName)) {
                    val file = File(dir, name)
                    if (Banners.stale(file.exists(), file.lastModified(), app.updated, drawnSize(file), size)) {
                        val written = writeIfChanged(file, png(AppCatalog.render(drawable, size.width, size.height)))
                        // An app updated with the same banner: its drawing is current again, or every
                        // later sync would draw it once more
                        if (!written) file.setLastModified(System.currentTimeMillis())
                        drawn = written || drawn
                    }
                }
            }
            AppEntry(app.packageName, app.label, drawable?.let { Handoff.bannerFile(app.packageName) },
                if (app.banner != null) "banner" else if (app.icon != null) "icon" else null)
        }
        return apps to drawn
    }

    /** status.json (Handoff.status) beside apps.json, through a temporary file as the rest. */
    fun writeStatus(context: Context, status: JSONObject): Boolean {
        val dir = folder(context) ?: return false
        if (!dir.isDirectory && !dir.mkdirs()) return false
        return writeIfChanged(File(dir, Handoff.STATUS_FILE), status.toString(2).toByteArray())
    }

    /** The size of the PNG at [file] (its header only), or null when there is none or it cannot be read. */
    private fun drawnSize(file: File): Banners.Size? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) Banners.Size(bounds.outWidth, bounds.outHeight) else null
    }

    private fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        out.toByteArray()
    }

    /** Writes through a temporary file and a rename, so Kodi never reads half a file. */
    private fun writeIfChanged(file: File, bytes: ByteArray): Boolean {
        if (file.exists() && file.length() == bytes.size.toLong() && file.readBytes().contentEquals(bytes)) return false
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
        return true
    }

    private fun sha1(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
}

class AndroidTexts(private val context: Context) : CardTexts {
    override fun episode(season: Int?, number: Int?): String = when {
        season != null && number != null -> context.getString(R.string.episode_ref, season, number)
        number != null -> context.getString(R.string.episode_only, number)
        else -> ""
    }

    override fun nextUp(): String = context.getString(R.string.next_up)

    override fun remaining(minutes: Long): String =
        if (minutes >= 60) context.getString(R.string.remaining_hours, (minutes / 60).toInt(), (minutes % 60).toInt())
        else context.getString(R.string.remaining_minutes, minutes.toInt())
}
