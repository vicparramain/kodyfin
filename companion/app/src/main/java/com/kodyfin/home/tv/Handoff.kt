package com.kodyfin.home.tv

import com.kodyfin.home.merge.ContinueCard
import org.json.JSONArray
import org.json.JSONObject

/** An installed app as Kodyfin's Aplicaciones row shows it. */
data class AppEntry(
    val packageName: String,
    val label: String,
    /** File name of its TV banner (or icon) beside apps.json, null when it has neither. */
    val image: String?,
    /** "banner" (16:9 TV banner) or "icon" (square launcher icon, drawn on a tile). */
    val imageKind: String?,
)

/**
 * What the companion hands to Kodyfin: apps.json in its own folder of shared storage
 * (Android/media/<this app>/kodyfin/), which Kodi reads with its All files access, plus the
 * banners beside it. continue[] holds every app's Continue watching (and watchlist) rows:
 * "source" is the service (TvRows.provider: netflix, primevideo, disneyplus, max... or the package
 * itself), "kind" continue|next|new|watchlist, "last" the last activity in milliseconds since the
 * epoch. Kodyfin keeps the services in its Mis servicios, merges them with its own row by "last"
 * (Jellyfin winning a duplicate), and launches what it shows through this app (LaunchActivity) or
 * by package (StartAndroidActivity).
 */
object Handoff {
    /** 2: continue[] from every app, "source" a service key, "kind" added. */
    const val VERSION = 2
    const val FOLDER = "kodyfin"
    const val FILE = "apps.json"

    fun json(
        nowMs: Long,
        listingsGranted: Boolean,
        apps: List<AppEntry>,
        continueCards: List<ContinueCard>,
        youtube: Pair<TvChannel, List<PreviewProgram>>?,
        system: Map<String, String>,
    ): JSONObject {
        val root = JSONObject()
            .put("version", VERSION)
            .put("written", nowMs)
            .put("listings", listingsGranted)
        root.put("apps", JSONArray().also { array ->
            apps.forEach { app ->
                array.put(JSONObject().put("package", app.packageName).put("label", app.label)
                    .put("image", app.image ?: JSONObject.NULL).put("kind", app.imageKind ?: JSONObject.NULL))
            }
        })
        root.put("continue", JSONArray().also { array ->
            continueCards.forEach { card ->
                val action = card.action as? com.kodyfin.home.merge.CardAction.TvRow ?: return@forEach
                array.put(JSONObject()
                    .put("source", card.source).put("package", action.packageName).put("row", action.rowId)
                    .put("kind", card.kind)
                    .put("title", card.title).put("episode", card.episode).put("label", card.label)
                    .put("progress", card.progress).put("image", card.image ?: JSONObject.NULL)
                    .put("last", card.lastActivity))
            }
        })
        root.put("youtube", youtube?.let { (channel, programs) ->
            JSONObject().put("channel", channel.displayName).put("items", JSONArray().also { array ->
                programs.forEach { program ->
                    array.put(JSONObject().put("row", program.id).put("title", program.title)
                        .put("image", (program.thumbnailUri ?: program.posterUri) ?: JSONObject.NULL)
                        .put("duration", program.durationMs)
                        .put("author", program.author ?: JSONObject.NULL))
                }
            })
        } ?: JSONObject.NULL)
        root.put("system", JSONObject().also { obj -> system.toSortedMap().forEach { (k, v) -> obj.put(k, v) } })
        return root
    }

    /**
     * status.json beside apps.json (0.7.0 on): the companion itself, for Kodyfin. apps.json keeps its
     * format; a Kodyfin that knows this file starts no SyncActivity while it says [status]'s background.
     */
    const val STATUS_FILE = "status.json"
    const val STATUS_VERSION = 1

    /**
     * [appVersion] and [appCode] as installed; [background]: it syncs by itself (BackgroundSync's
     * observers are up), so Kodyfin asks it nothing while [aliveMs], refreshed at each of its syncs, at
     * wake, when the clock is set and hourly, is recent; [sinceMs] when the observers came up, [syncedMs]
     * its last sync of its own (0 before one). Times in milliseconds since the epoch.
     */
    fun status(
        appVersion: String,
        appCode: Long,
        background: Boolean,
        sinceMs: Long,
        aliveMs: Long,
        syncedMs: Long,
    ): JSONObject = JSONObject()
        .put("version", STATUS_VERSION)
        .put("app", appVersion)
        .put("code", appCode)
        .put("background", background)
        .put("since", sinceMs)
        .put("alive", aliveMs)
        .put("synced", syncedMs)

    /** A banner's file name: the package, which is all letters, digits, dots and underscores. */
    fun bannerFile(packageName: String): String = "banners/${checked(packageName)}.png"

    /**
     * Its small copy beside it, for Kodyfin's smaller tiles. A package name holds no "-", so no
     * app's small copy can be another app's banner.
     */
    fun smallBannerFile(packageName: String): String = "banners/${checked(packageName)}-small.png"

    private fun checked(packageName: String): String {
        require(Regex("^[A-Za-z0-9_.]+$").matches(packageName)) { "not a package name" }
        return packageName
    }
}

/**
 * Each app's banner (or icon) beside apps.json, drawn twice from the app's densest drawable, as Kodi
 * 22 does not resize a picture when it caches it: [BIG] for Inicio's 320x180 tiles, which Kodi only
 * ever draws smaller; [SMALL] for the smaller tiles (Ajustes' 176x99, the app picker's 71x40), where
 * the big one, shrunk 3.6 to 9 times on the GPU, aliases. Kodyfin falls back to the big one.
 */
object Banners {
    data class Size(val width: Int, val height: Int)

    val BIG = Size(640, 360)
    val SMALL = Size(352, 198)

    /** The drawings for [packageName]: each file beside apps.json and its size. */
    fun of(packageName: String): List<Pair<String, Size>> =
        listOf(Handoff.bannerFile(packageName) to BIG, Handoff.smallBannerFile(packageName) to SMALL)

    /**
     * Whether a drawing is drawn (again): when it is missing, older than the app's install or last
     * update, or drawn at another size ([drawn] null when it cannot be read); else it is left alone,
     * so a sync redraws nothing.
     */
    fun stale(exists: Boolean, modifiedMs: Long, appUpdatedMs: Long, drawn: Size?, wanted: Size): Boolean =
        !exists || modifiedMs < appUpdatedMs || drawn != wanted
}
