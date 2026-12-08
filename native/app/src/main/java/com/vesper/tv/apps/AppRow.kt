package com.vesper.tv.apps

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Aplicaciones as the household arranged it (Kodyfin's kodyfin.apps, its approw.json):
 * - [order]: their own order, never reshuffled;
 * - [removed]: the apps taken off Inicio, which stay off while installed;
 * - [new]: the installs that joined the row by themselves, until first opened;
 * - [known]: every app installed at the last look, so an app not among them is a new install;
 * - [last]: the app opened last.
 *
 * [seeded] once the first look made the row; [adopted] the time of Kodyfin's file it took over, if any; [join]
 * Ajustes' Apps nuevas a la fila (new installs join at the end, before the Play Store while it closes the row).
 */
data class AppRowState(
    val order: List<String> = emptyList(),
    val removed: List<String> = emptyList(),
    val new: List<String> = emptyList(),
    val known: List<String> = emptyList(),
    val last: String = "",
    val seeded: Boolean = false,
    val adopted: Long = 0L,
    val join: Boolean = true,
)

/** The row's rules, pure (AppRowTest), as Kodyfin's: nothing here asks Android. */
object AppRow {
    const val PLAY_STORE = "com.android.vending"

    /**
     * Never a tile: the launchers and setup Vesper stands in for, the companion, the dream, and Android's settings
     * (Ajustes › Ajustes de Android opens them). Kodi stays an app like any other.
     */
    val EXCLUDED = setOf(
        "com.kodyfin.home",
        "com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher", "com.google.android.leanbacklauncher",
        "com.google.android.tungsten.setupwraith", "com.google.android.apps.tv.dreamx",
        "com.android.tv.settings", "com.google.android.tv.settings", "com.android.settings",
    )

    /** The first row's first apps, in this order (the user's, in Kodyfin); the rest follow by name. */
    val FIRST = listOf(
        "com.netflix.ninja", "com.google.android.youtube.tv", "com.amazon.amazonvideo.livingroom",
        "com.disney.disneyplus", "com.wbd.stream", "com.hbo.hbonow", "com.apple.atve.androidtv.appletv",
    )

    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    fun isPackage(value: String?) = value != null && PACKAGE.matches(value)

    /** The first row: [installed] (package to name) with the big ones first, the rest by name, the Play Store last. */
    fun defaultOrder(installed: Map<String, String>): List<String> {
        val apps = installed.filterKeys { it !in EXCLUDED && it != PLAY_STORE }
        val first = FIRST.filter { it in apps }
        val rest = apps.keys.filter { it !in FIRST }.sortedWith(compareBy({ apps.getValue(it).lowercase() }, { it }))
        return first + rest + if (PLAY_STORE in installed) listOf(PLAY_STORE) else emptyList()
    }

    /** A package at the end of the household's apps: before the Play Store while it closes the row. */
    private fun insert(order: List<String>, packageName: String): List<String> =
        if (order.lastOrNull() == PLAY_STORE) order.dropLast(1) + packageName + PLAY_STORE else order + packageName

    /**
     * The row after a look at [installed] (package to name). The first look makes the default row; later ones
     * drop the apps no longer installed and, with [AppRowState.join], put a new install at the end of the
     * household's apps, marked new. Nothing is reordered.
     */
    fun reconcile(state: AppRowState, installed: Map<String, String>): AppRowState {
        val apps = installed.filterKeys { it !in EXCLUDED }
        if (!state.seeded) {
            return state.copy(order = defaultOrder(apps), new = emptyList(), removed = emptyList(),
                known = apps.keys.sorted(), seeded = true)
        }
        var order = state.order.filter { it in apps }
        val known = state.known.toSet()
        val removed = state.removed.toSet()
        var new = state.new.filter { it in order }
        if (state.join) {
            apps.keys.filter { it !in known && it !in removed && it !in order }
                .sortedWith(compareBy({ apps.getValue(it).lowercase() }, { it }))
                .forEach { arrival ->
                    order = insert(order, arrival)
                    new = new + arrival
                }
        }
        // The Play Store always closes a first row, and once there it only moves where the household put it
        if (PLAY_STORE in apps && PLAY_STORE !in order && PLAY_STORE !in removed) order = order + PLAY_STORE
        return state.copy(order = order, new = new,
            // Off Inicio while installed; one uninstalled and installed again is a new one
            removed = state.removed.filter { it in apps && it !in order },
            known = apps.keys.sorted(),
            last = state.last.takeIf { it in apps }.orEmpty())
    }

    /** An app opened from its tile: the last one opened, no longer new. */
    fun opened(state: AppRowState, packageName: String): AppRowState =
        state.copy(last = packageName, new = state.new - packageName)

    /** The app put at [index] of the row (kept within it); the others keep their order. */
    fun move(state: AppRowState, packageName: String, index: Int): AppRowState {
        if (packageName !in state.order) return state
        val rest = state.order - packageName
        val at = index.coerceIn(0, rest.size)
        return state.copy(order = rest.take(at) + packageName + rest.drop(at))
    }

    /** Quitar de Inicio: the app leaves the row and stays installed (Añadir app offers it again). The Play Store stays. */
    fun remove(state: AppRowState, packageName: String): AppRowState {
        if (!removable(packageName) || packageName !in state.order) return state
        return state.copy(order = state.order - packageName, new = state.new - packageName,
            removed = if (packageName in state.removed) state.removed else state.removed + packageName)
    }

    /** Añadir app: at the end of the household's apps, before the Play Store while it closes the row. */
    fun add(state: AppRowState, packageName: String, installed: Set<String>): AppRowState {
        if (packageName in state.order || packageName !in installed || packageName in EXCLUDED) return state
        return state.copy(order = insert(state.order, packageName), removed = state.removed - packageName)
    }

    /** The installed apps not on the row, for Añadir app, by name. */
    fun addable(state: AppRowState, installed: Map<String, String>): List<String> =
        installed.keys.filter { it !in state.order && it !in EXCLUDED }
            .sortedWith(compareBy({ installed.getValue(it).lowercase() }, { it }))

    fun removable(packageName: String) = packageName != PLAY_STORE

    /**
     * Kodyfin's approw.json (version 1) as Vesper's row, taken over at [at] (the file's time): its order, the
     * apps taken off, the new ones, what it knew and the last opened. Null when it is not that file.
     */
    fun fromKodyfin(text: String, at: Long, join: Boolean = true): AppRowState? = runCatching {
        val data = JSONObject(text)
        if (data.optInt("version") != 1) return null
        fun list(key: String): List<String> {
            val values = data.optJSONArray(key) ?: return emptyList()
            return (0 until values.length()).mapNotNull { values.optString(it).takeIf(::isPackage) }.distinct()
        }
        val order = list("order")
        if (order.isEmpty()) return null
        AppRowState(order = order, removed = list("removed"), new = list("new"), known = list("known"),
            last = data.optString("last").takeIf(::isPackage).orEmpty(), seeded = true, adopted = at, join = join)
    }.getOrNull()

    fun encode(state: AppRowState): String = JSONObject()
        .put("version", 1)
        .put("order", JSONArray(state.order)).put("removed", JSONArray(state.removed))
        .put("new", JSONArray(state.new)).put("known", JSONArray(state.known))
        .put("last", state.last).put("seeded", state.seeded).put("adopted", state.adopted).put("join", state.join)
        .toString()

    fun decode(text: String): AppRowState? = runCatching {
        val data = JSONObject(text)
        if (data.optInt("version") != 1) return null
        fun list(key: String): List<String> {
            val values = data.optJSONArray(key) ?: return emptyList()
            return (0 until values.length()).mapNotNull { values.optString(it).takeIf(::isPackage) }.distinct()
        }
        AppRowState(order = list("order"), removed = list("removed"), new = list("new"), known = list("known"),
            last = data.optString("last").takeIf(::isPackage).orEmpty(), seeded = data.optBoolean("seeded"),
            adopted = data.optLong("adopted"), join = data.optBoolean("join", true))
    }.getOrNull()
}

/**
 * The row's record on the device (app-row.json). Kodyfin's own, once the import put it in filesDir/kodyfin/
 * (approw.json, native/docs/launcher.md), is taken over whole when it is newer than the last one taken: the
 * household's order survives the move from Kodi. [version] changes with every change, so Inicio lists its apps
 * again.
 */
object AppRowStore {
    private const val FILE = "app-row.json"
    private const val KODYFIN = "kodyfin/approw.json"
    private var held: AppRowState? = null

    var version by mutableIntStateOf(0)
        private set

    private fun file(context: Context) = File(context.filesDir, FILE)

    private fun stored(context: Context): AppRowState = held
        ?: file(context).takeIf { it.isFile }?.let { runCatching { AppRow.decode(it.readText()) }.getOrNull() }
        ?: AppRowState()

    /** The row after a look at [installed] (package to name), saved when it changed. */
    fun look(context: Context, installed: Map<String, String>): AppRowState = synchronized(this) {
        var state = stored(context)
        val kodyfin = File(context.filesDir, KODYFIN)
        if (kodyfin.isFile && kodyfin.lastModified() > state.adopted) {
            AppRow.fromKodyfin(runCatching { kodyfin.readText() }.getOrDefault(""), kodyfin.lastModified(), state.join)
                ?.let { state = it }
        }
        val after = AppRow.reconcile(state, installed)
        keep(context, after)
        after
    }

    fun current(context: Context): AppRowState = synchronized(this) { stored(context) }

    /** The row changed by [how] and kept; with [notify], Inicio lists its apps again. */
    fun change(context: Context, notify: Boolean = true, how: (AppRowState) -> AppRowState): AppRowState =
        synchronized(this) {
            val after = how(stored(context))
            if (keep(context, after) && notify) version++
            after
        }

    /** Saved when it differs from what was held; true then. */
    private fun keep(context: Context, state: AppRowState): Boolean {
        if (state == held) return false
        held = state
        runCatching {
            val target = file(context)
            val temporary = File(target.parentFile, "$FILE.tmp")
            temporary.writeText(AppRow.encode(state))
            temporary.renameTo(target)
        }
        return true
    }
}
