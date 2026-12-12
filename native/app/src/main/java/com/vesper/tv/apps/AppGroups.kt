package com.vesper.tv.apps

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** Todas las apps' sections (Vesper Home's All apps: Watch, Play, Listen, Tools, Everything else), in this order. */
enum class AppGroup { WATCH, PLAY, LISTEN, TOOLS, OTHER }

/**
 * Which section an app goes in when the household has not put it in one: Vesper Home's Apps.guess and its table of known
 * apps (github.com/KC900/vesper-home: Copyright (c) 2026 Horizon Home Kit contributors and Vesper Home contributors, MIT
 * licence, assets/licenses/VesperHome-MIT.txt), pure (AppGroupsTest).
 */
object AppGroups {
    private val KNOWN: Map<String, AppGroup> = buildMap {
        listOf("com.netflix.ninja", "com.google.android.youtube.tv", "com.amazon.amazonvideo.livingroom", "com.disney.disneyplus",
            "com.wbd.stream", "com.hbo.hbonow", "com.apple.atve.androidtv.appletv", "com.google.android.videos",
            "com.plexapp.android", "org.jellyfin.androidtv", "org.xbmc.kodi", "org.videolan.vlc", "com.mxtech.videoplayer.ad",
            "com.crunchyroll.crunchyroid", "com.ted.android.tv", "net.gtvbox.videoplayer", "com.stremio.one",
            "com.liskovsoft.smarttubetv.beta", "org.smarttube.stable", "org.smarttube.beta", "com.teamsmart.videomanager.tv",
        ).forEach { put(it, AppGroup.WATCH) }
        listOf("com.nvidia.geforcenow", "com.google.android.play.games", "com.microsoft.xcloud", "com.valvesoftware.steamlink",
            "com.retroarch", "com.moonlight_stream.moonlight", "com.redphx.betterxc",
        ).forEach { put(it, AppGroup.PLAY) }
        listOf("com.google.android.youtube.tvmusic", "com.spotify.tv.android", "com.soundcloud.android", "com.amazon.music.tv",
            "com.apple.android.music", "com.aspiro.tidal", "com.audible.application",
        ).forEach { put(it, AppGroup.LISTEN) }
        listOf("com.android.vending", "com.esaba.downloader", "net.gtvbox.installer", "com.termux", "com.android.documentsui",
            "com.cxinventor.file.explorer", "com.estrongs.android.pop", "com.analiti.fastest.android",
        ).forEach { put(it, AppGroup.TOOLS) }
    }

    private val LISTEN = Regex(".*(music|radio|audio|podcast|\\.fm|spotify).*")
    private val PLAY = Regex(".*(game|games|xcloud|steam|emulat|arcade).*")
    private val WATCH = Regex(".*(video|movie|stream|player|tv|ott|anime|cinema|film|iptv|live).*")
    private val TOOLS = Regex(".*(file|install|download|manager|setting|clean|vpn|browser|remote).*")

    /**
     * [packageName]'s section: the known apps' own, then what Android says of it ([category], ApplicationInfo's, and [game],
     * its FLAG_IS_GAME), then words in its package's name; Todo lo demás when nothing says.
     */
    fun guess(packageName: String, category: Int = ApplicationInfo.CATEGORY_UNDEFINED, game: Boolean = false): AppGroup {
        KNOWN[packageName]?.let { return it }
        if (game) return AppGroup.PLAY
        when (category) {
            ApplicationInfo.CATEGORY_GAME -> return AppGroup.PLAY
            ApplicationInfo.CATEGORY_AUDIO -> return AppGroup.LISTEN
            ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> return AppGroup.WATCH
            ApplicationInfo.CATEGORY_PRODUCTIVITY, ApplicationInfo.CATEGORY_NEWS, ApplicationInfo.CATEGORY_MAPS,
            ApplicationInfo.CATEGORY_SOCIAL -> return AppGroup.TOOLS
        }
        val name = packageName.lowercase()
        return when {
            LISTEN.matches(name) -> AppGroup.LISTEN
            PLAY.matches(name) -> AppGroup.PLAY
            WATCH.matches(name) -> AppGroup.WATCH
            TOOLS.matches(name) -> AppGroup.TOOLS
            else -> AppGroup.OTHER
        }
    }
}

/**
 * What the household changed in Todas las apps, on the device (Vesper Home's cat_ and hide_ keys): the section they moved an
 * app to, and the apps they hid (out of their section and off Inicio, until Mostrar de nuevo). [version] changes with
 * each change, so the screen lists the apps again.
 */
object AllAppsPrefs {
    private const val FILE = "all-apps"
    private const val GROUP = "group_"
    private const val HIDDEN = "hidden"

    var version by mutableIntStateOf(0)
        private set

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun group(context: Context, packageName: String): AppGroup? =
        prefs(context).getString(GROUP + packageName, null)?.let { name -> AppGroup.entries.firstOrNull { it.name == name } }

    fun setGroup(context: Context, packageName: String, group: AppGroup) {
        prefs(context).edit().putString(GROUP + packageName, group.name).apply()
        version++
    }

    fun hidden(context: Context): Set<String> = prefs(context).getStringSet(HIDDEN, null)?.toSet().orEmpty()

    /** Hidden ([hide]) or shown again; a hidden app leaves Inicio too (its dock), and nothing takes its place. */
    fun setHidden(context: Context, packageName: String, hide: Boolean) {
        val now = hidden(context)
        prefs(context).edit().putStringSet(HIDDEN, if (hide) now + packageName else now - packageName).apply()
        if (hide) AppRowStore.change(context) { AppRow.remove(it, packageName) }
        version++
    }
}
