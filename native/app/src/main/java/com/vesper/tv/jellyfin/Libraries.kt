package com.vesper.tv.jellyfin

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.Out
import com.vesper.tv.VesperApp
import com.vesper.tv.daily.ServerIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A library of films or of series on the server (Kodyfin's rows.Library), as Jellyfin names it. */
data class Library(val id: UUID, val name: String, val series: Boolean) {
    /** Its name as the household reads it: "01.- Novedades Películas" is "Novedades Películas". */
    val shown: String get() = Libraries.stripPrefix(name)
}

/**
 * The server's libraries as Inicio, Ajustes and the grids read them (Kodyfin's kodyfin.rows): films and series only,
 * in the server's order. Pure.
 */
object Libraries {
    /** "01.- Novedades Películas", "1. Cine", "03 - Estrenos": digits and punctuation, or a spaced dash, go; "4K Películas" stays. */
    private val PREFIX = Regex("""^\s*\d+\s*(?:[.)\]:_]+\s*[-–—]?|[-–—])\s*""")

    fun stripPrefix(name: String): String = PREFIX.replaceFirst(name, "").ifEmpty { name }

    /**
     * Bibliotecas' tiles: every library on (none of [off]), in the server's order. Its switch in Ajustes decides alone:
     * Kodyfin gave Estrenos cine neither a tile nor a row (its HIDDEN_LIBRARIES), and with its switch on the household
     * found it nowhere on Inicio (9 December 2026).
     */
    fun tiles(libraries: List<Library>, off: Set<UUID>): List<Library> = libraries.filter { it.id !in off }

    /**
     * The library Novedades en pelis already shows, so it keeps its tile but gets no row (Kodyfin's novedades_library):
     * the server's first library of films, whether on or not, so switching it off moves the rule to no other library.
     */
    fun novedades(libraries: List<Library>): Library? = libraries.firstOrNull { !it.series }

    /** The libraries with a row of their own after Bibliotecas: the tiles' but the one Novedades en pelis shows. */
    fun rows(libraries: List<Library>, off: Set<UUID>): List<Library> {
        val novedades = novedades(libraries)?.id
        return tiles(libraries, off).filter { it.id != novedades }
    }

    /**
     * The libraries one of the rail's grids may draw on, as Ajustes › Inicio lists them (Kodyfin's Bibliotecas en Películas,
     * en Series, en Anime, en Documentales): Películas the libraries of films, Series those of series, Anime and Documentales
     * every one (they gather films and series by the library's name and the genre). None switched off ([off]): those are
     * nowhere in Vesper. Any other shelf (a library's, a genre's) has no choice.
     */
    fun forPlace(libraries: List<Library>, shelf: Shelf, off: Set<UUID>): List<Library> = libraries.filter { library ->
        library.id !in off && when (shelf) {
            Shelf.MOVIES -> !library.series
            Shelf.SERIES -> library.series
            Shelf.ANIME, Shelf.DOCUMENTARIES -> true
            else -> false
        }
    }

    /** Whether [shelf] is one of the rail's grids, whose libraries Ajustes › Inicio chooses. */
    fun chosenPerPlace(shelf: Shelf): Boolean = shelf in PLACES

    /** The rail's grids whose libraries Ajustes › Inicio chooses, in the rail's order. */
    val PLACES = listOf(Shelf.MOVIES, Shelf.SERIES, Shelf.ANIME, Shelf.DOCUMENTARIES)

    /** A library row's key on Inicio (its place, Ajustes' Mover moving every library row as one). */
    fun rowKey(id: UUID): String = "$ROWS_KEY:$id"

    const val ROWS_KEY = "library"
    const val TILES_KEY = "libraries"

    // ----- kept on the device -----

    fun write(libraries: List<Library>): String = JSONArray(libraries.map { library ->
        JSONObject().put("id", library.id.toString()).put("name", library.name).put("series", library.series)
    }).toString()

    fun read(text: String?): List<Library> = try {
        val list = JSONArray(text ?: return emptyList())
        (0 until list.length()).mapNotNull { at ->
            val item = list.optJSONObject(at) ?: return@mapNotNull null
            val id = runCatching { UUID.fromString(item.optString("id")) }.getOrNull() ?: return@mapNotNull null
            Library(id, item.optString("name"), item.optBoolean("series"))
        }
    } catch (_: JSONException) {
        emptyList()
    }
}

/**
 * The titles of the libraries the household switched off (Ajustes › Inicio › Bibliotecas de Jellyfin): their films and
 * series by id, and an episode by its series. Every place that shows titles asks it, so a library switched off is
 * nowhere in Vesper, as if Vesper never had it, and comes back when switched on. [NONE] hides nothing.
 */
class Hidden(private val ids: Set<UUID>) {
    val none: Boolean get() = ids.isEmpty()
    val size: Int get() = ids.size

    fun hides(id: UUID?, series: UUID? = null): Boolean = (id != null && id in ids) || (series != null && series in ids)

    fun hides(title: Title): Boolean = hides(title.id, title.seriesId)

    /**
     * [id]'s title as the household sees it: itself while its library is on, else another copy of it in a library on
     * (the daily index's copies), else none. A daily list (Top 10, Termina la saga) names one copy.
     */
    fun visible(id: UUID, index: ServerIndex?): UUID? =
        if (id !in ids) id else index?.copies(id)?.firstOrNull { it !in ids }

    companion object {
        val NONE = Hidden(emptySet())
    }
}

/**
 * The household's library switches and the libraries Vesper last heard of, kept on the device (SharedPreferences
 * "libraries"): every library is on until switched off. [version] changes as a switch flips or the titles of a
 * library switched off are read, so Inicio and the grids read again.
 */
object LibraryPrefs {
    private const val FILE = "libraries"
    private const val OFF = "off"
    private const val KNOWN = "known"
    /** Each of the rail's grids' libraries taken out of it ("place.MOVIES"...), by the grid's key. */
    private const val PLACE = "place."

    private var loaded = false
    private var offIds by mutableStateOf(emptySet<UUID>())
    private var knownList by mutableStateOf(emptyList<Library>())
    private var placeOffIds by mutableStateOf(emptyMap<String, Set<UUID>>())
    var version by mutableIntStateOf(0)
        private set
    /** Changes as a library is taken out of one of the rail's grids or put back: those grids read again, Inicio needs not. */
    var placesVersion by mutableIntStateOf(0)
        private set

    /** What a grid of the rail is heard under: every switch and every place's choice (both only grow, so their sum changes). */
    val gridVersion: Int get() = version + placesVersion

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun load(context: Context) = synchronized(this) {
        if (loaded) return@synchronized
        val prefs = prefs(context)
        offIds = prefs.getString(OFF, null).orEmpty().split(',').mapNotNull { runCatching { UUID.fromString(it.trim()) }.getOrNull() }
            .toSet()
        knownList = Libraries.read(prefs.getString(KNOWN, null))
        placeOffIds = Libraries.PLACES.associate { place -> place.key to ids(prefs.getString(PLACE + place.key, null)) }
        loaded = true
    }

    private fun ids(text: String?): Set<UUID> =
        text.orEmpty().split(',').mapNotNull { runCatching { UUID.fromString(it.trim()) }.getOrNull() }.toSet()

    /** The libraries taken out of one of the rail's grids ([shelf], Ajustes › Inicio): none until the household takes one out. */
    fun placeOff(context: Context, shelf: Shelf): Set<UUID> {
        load(context)
        return placeOffIds[shelf.key].orEmpty()
    }

    /** Takes [id] out of [shelf]'s grid or puts it back: that grid reads again at once, every other place stays as it was. */
    fun setPlaceOff(context: Context, shelf: Shelf, id: UUID, off: Boolean) {
        load(context)
        val now = placeOffIds[shelf.key].orEmpty()
        val next = if (off) now + id else now - id
        if (next == now) return
        placeOffIds = placeOffIds + (shelf.key to next)
        prefs(context).edit().putString(PLACE + shelf.key, next.joinToString(",")).apply()
        placesVersion++
    }

    /** The libraries switched off. */
    fun off(context: Context): Set<UUID> {
        load(context)
        return offIds
    }

    /** Switches [id] off or on: its titles are read at once when it goes off, and every screen follows. */
    fun setOff(context: Context, id: UUID, off: Boolean) {
        load(context)
        val next = if (off) offIds + id else offIds - id
        if (next == offIds) return
        offIds = next
        prefs(context).edit().putString(OFF, next.joinToString(",")).apply()
        version++
        if (off) LibraryMembers.refreshSoon(context)
    }

    /** The server's libraries as last heard (Inicio's Bibliotecas, Ajustes' list), in its order. */
    fun known(context: Context): List<Library> {
        load(context)
        return knownList
    }

    /** What the server said its libraries are now. */
    fun keep(context: Context, libraries: List<Library>) {
        load(context)
        if (libraries == knownList) return
        knownList = libraries
        prefs(context).edit().putString(KNOWN, Libraries.write(libraries)).apply()
    }

    /** The titles of a library switched off came: the screens read again. */
    internal fun changed() {
        version++
    }

    /** The shots' household: libraries and switches set by hand, never saved. */
    fun standIn(libraries: List<Library>, off: Set<UUID> = emptySet(), placeOff: Map<Shelf, Set<UUID>> = emptyMap()) {
        knownList = libraries
        offIds = off
        placeOffIds = placeOff.mapKeys { it.key.key }
        loaded = true
    }
}

/**
 * The titles of each library switched off, by id (films and series; an episode goes by its series), kept in the app's
 * files: read as the library goes off, and again once a day by the daily pass, so a title added to it since leaves
 * too. Nothing is read while every library is on.
 */
object LibraryMembers {
    private const val FILE = "library-off.json"
    /** A library's titles are read again after this long. */
    private const val KEEP_S = 20 * 3_600L
    private const val PAGE = 1000
    private const val VERSION = 1

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = Mutex()

    @Volatile
    private var held: Triple<Long, Set<UUID>, Hidden>? = null

    /** What [Hidden] reads: the titles of the libraries off now; [Hidden.NONE] while every library is on. */
    fun hidden(context: Context): Hidden {
        val off = LibraryPrefs.off(context)
        if (off.isEmpty()) return Hidden.NONE
        val file = File(context.filesDir, FILE)
        val stamp = if (file.isFile) file.lastModified() else -1L
        held?.let { (seen, wanted, hidden) -> if (seen == stamp && wanted == off) return hidden }
        val kept = read(file)
        val hidden = Hidden(off.flatMap { kept[it]?.second.orEmpty() }.toSet())
        held = Triple(stamp, off, hidden)
        return hidden
    }

    /** A switch went off: its titles are read now, off the main thread, and every screen reads again. */
    fun refreshSoon(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                VesperApp.of(app).server()?.let { refresh(app, it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Out.failure("libraries: the titles of a library switched off were not read", failed)
            }
        }
    }

    /**
     * Each library off whose titles are missing or a day old: read again, a page at a time ([pause] before each, the
     * daily pass's); those of libraries on again are forgotten. True when anything changed.
     */
    suspend fun refresh(context: Context, server: Server, pause: suspend () -> Unit = {}): Boolean = busy.withLock {
        val off = LibraryPrefs.off(context)
        val file = File(context.filesDir, FILE)
        val kept = read(file)
        val now = System.currentTimeMillis() / 1000
        val due = off.filter { id -> kept[id]?.let { now - it.first !in 0 until KEEP_S } ?: true }
        if (due.isEmpty() && kept.keys.all { it in off }) return false
        val next = LinkedHashMap(kept.filterKeys { it in off })
        for (library in due) {
            val ids = LinkedHashSet<UUID>()
            var start = 0
            while (true) {
                pause()
                val page = server.libraryIds(library, start, PAGE)
                ids += page
                if (page.size < PAGE) break
                start += page.size
            }
            next[library] = now to ids
        }
        write(file, next)
        Out.i("libraries: the titles of ${due.size} libraries switched off read, ${next.values.sumOf { it.second.size }} in all")
        LibraryPrefs.changed()
        true
    }

    private fun read(file: File): Map<UUID, Pair<Long, Set<UUID>>> = try {
        if (!file.isFile) emptyMap() else {
            val json = JSONObject(file.readText())
            if (json.optInt("version") != VERSION) emptyMap() else {
                val libraries = json.optJSONObject("libraries") ?: JSONObject()
                libraries.keys().asSequence().mapNotNull { key ->
                    val id = runCatching { UUID.fromString(key) }.getOrNull() ?: return@mapNotNull null
                    val entry = libraries.optJSONObject(key) ?: return@mapNotNull null
                    val list = entry.optJSONArray("ids") ?: JSONArray()
                    id to (entry.optLong("at") to (0 until list.length()).mapNotNull {
                        runCatching { UUID.fromString(list.optString(it)) }.getOrNull()
                    }.toSet())
                }.toMap()
            }
        }
    } catch (_: Exception) {
        emptyMap()
    }

    private fun write(file: File, libraries: Map<UUID, Pair<Long, Set<UUID>>>) {
        val json = JSONObject().put("version", VERSION).put("libraries", JSONObject().apply {
            libraries.forEach { (id, entry) ->
                put(id.toString(), JSONObject().put("at", entry.first).put("ids", JSONArray(entry.second.map { it.toString() })))
            }
        })
        val incoming = File(file.parentFile, file.name + ".new")
        incoming.writeText(json.toString())
        if (!incoming.renameTo(file)) {
            file.delete()
            incoming.renameTo(file)
        }
    }
}
