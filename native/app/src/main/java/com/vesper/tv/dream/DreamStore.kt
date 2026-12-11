package com.vesper.tv.dream

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.MyList
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Title
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * What the screensaver keeps, so it asks for nothing but pictures (Kodyfin's): Seguir viendo, the Top 10 and
 * the new films and series as Inicio last listed them, and Mi lista as its page last listed it (Jellyfin's
 * titles alone), each trimmed to what a slide needs, in the app's own files. The screensaver asks Mi lista
 * itself only when no copy of a day is kept. Buscar shows the Top 10 kept so while nothing is typed.
 */
object DreamStore {
    private const val INICIO = "dream_inicio.json"
    private const val LIST = "dream_list.json"
    private const val VERSION = 1
    /** The most of each row a screensaver goes through. */
    private const val KEEP = 30

    /** Inicio's rows the screensaver shows, by their keys (Server.inicio). */
    private val ROWS = listOf("continue", "top10", "movies", "series")
    /** The most posters Mosaico keeps. */
    private const val POSTERS = 80

    fun keepInicio(context: Context, data: InicioData) {
        val rows = JSONObject()
        for (key in ROWS) data.rows.firstOrNull { it.key == key }?.let { row ->
            // The library's titles alone: the screensaver shows what Vesper has
            rows.put(key, JSONArray(row.titles.filter { it.elsewhere == null }.take(KEEP).map(TitleJson::write)))
        }
        // Mosaico's posters: every row of posters, each title once
        val posters = data.rows.filter { it.shape == RowShape.POSTER }.flatMap { it.titles }
        // Reloj y agenda's Próximamente: what comes of the followed series, with its day (a film's release left out)
        val upcoming = data.rows.firstOrNull { it.key == "upcoming" }?.titles.orEmpty().mapNotNull { title ->
            title.coming?.takeIf { it.season > 0 }?.let { coming ->
                JSONObject().put("name", title.name).put("season", coming.season).put("episode", coming.episode)
                    .put("day", coming.day ?: -1L)
            }
        }
        write(File(context.filesDir, INICIO), JSONObject().put("version", VERSION).put("saved", System.currentTimeMillis())
            .put("rows", rows).put("posters", posterJson(posters)).put("upcoming", JSONArray(upcoming)))
    }

    /**
     * This week's Top 10 as Inicio last listed it, Jellyfin's titles alone, read from what it kept: Buscar shows them with
     * nothing typed, with no request. None when Inicio kept no such row (hidden in Ajustes, or not listed yet).
     */
    fun top10(context: Context): List<Title> =
        TitleJson.list(readJson(File(context.filesDir, INICIO))?.optJSONObject("rows")?.optJSONArray("top10"))

    fun keepMyList(context: Context, list: MyList) {
        val titles = DreamOrder.alternate(list.movies, list.series).filter { it.elsewhere == null }.take(KEEP)
        write(File(context.filesDir, LIST), JSONObject().put("version", VERSION).put("saved", System.currentTimeMillis())
            .put("titles", JSONArray(titles.map(TitleJson::write))).put("posters", posterJson(list.movies + list.series)))
    }

    /** The library's titles' posters, each title once, at most [POSTERS]. */
    private fun posterJson(titles: List<Title>): JSONArray = JSONArray(titles.filter { it.elsewhere == null && it.art != null }
        .distinctBy { DreamOrder.key(it) }.take(POSTERS).map { JSONObject().put("name", it.name).put("art", it.art) })

    private fun posters(array: JSONArray?): List<KeptPoster> = if (array == null) emptyList() else
        (0 until array.length()).mapNotNull { at ->
            array.optJSONObject(at)?.let { item -> item.optString("art").takeIf { it.isNotEmpty() }?.let { KeptPoster(item.optString("name"), it) } }
        }

    fun read(context: Context): DreamRows {
        val kept = readJson(File(context.filesDir, INICIO))
        val inicio = kept?.optJSONObject("rows")
        val list = readJson(File(context.filesDir, LIST))
        fun row(key: String) = TitleJson.list(inicio?.optJSONArray(key))
        val upcoming = kept?.optJSONArray("upcoming")
        return DreamRows(
            resume = row("continue"),
            myList = TitleJson.list(list?.optJSONArray("titles")),
            myListSaved = list?.optLong("saved")?.takeIf { it > 0 },
            top10 = row("top10"),
            movies = row("movies"),
            series = row("series"),
            posters = (posters(kept?.optJSONArray("posters")) + posters(list?.optJSONArray("posters"))).distinctBy { it.art },
            upcoming = if (upcoming == null) emptyList() else (0 until upcoming.length()).mapNotNull { at ->
                upcoming.optJSONObject(at)?.let { item ->
                    KeptComing(item.optString("name"), item.optInt("season"), item.optInt("episode"),
                        item.optLong("day", -1L).takeIf { it >= 0 })
                }
            },
        )
    }

    private fun readJson(file: File): JSONObject? {
        if (!file.exists()) return null
        return try {
            JSONObject(file.readText()).takeIf { it.optInt("version") == VERSION }
        } catch (failed: Exception) {
            Out.failure("dream: a kept file did not read", failed)
            null
        }
    }

    private fun write(file: File, json: JSONObject) {
        try {
            val part = File(file.parentFile, file.name + ".part")
            part.writeText(json.toString())
            if (!part.renameTo(file)) {
                file.delete()
                part.renameTo(file)
            }
        } catch (failed: Exception) {
            Out.failure("dream: keeping failed", failed)
        }
    }
}

/** A title as the screensaver keeps it: what its slide draws and its line needs, and its poster for Buscar's Top 10. */
internal object TitleJson {
    fun write(title: Title): JSONObject = JSONObject().apply {
        put("id", title.id.toString())
        put("kind", title.kind.name)
        put("name", title.name)
        title.episodeName?.let { put("episode_name", it) }
        title.season?.let { put("season", it) }
        title.episode?.let { put("episode", it) }
        title.year?.let { put("year", it) }
        title.minutes?.let { put("minutes", it) }
        if (title.genres.isNotEmpty()) put("genres", JSONArray(title.genres))
        title.overview?.let { put("overview", it) }
        title.seasons?.let { put("seasons", it) }
        title.backdrop?.let { put("backdrop", it) }
        title.logo?.let { put("logo", it) }
        title.art?.let { put("art", it) }
        title.remainingMinutes?.let { put("remaining", it) }
        if (title.nextUp) put("next_up", true)
        title.dateAdded?.let { put("added", it) }
    }

    fun read(json: JSONObject): Title? = try {
        Title(
            id = UUID.fromString(json.getString("id")),
            kind = Kind.valueOf(json.getString("kind")),
            name = json.getString("name"),
            episodeName = json.text("episode_name"),
            season = json.int("season"),
            episode = json.int("episode"),
            year = json.int("year"),
            minutes = json.int("minutes"),
            genres = json.optJSONArray("genres")?.let { array -> (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotEmpty) } }
                .orEmpty(),
            overview = PlotText.shown(json.text("overview")),
            seasons = json.int("seasons"),
            backdrop = json.text("backdrop"),
            logo = json.text("logo"),
            art = json.text("art"),
            remainingMinutes = json.int("remaining"),
            nextUp = json.optBoolean("next_up"),
            dateAdded = if (json.isNull("added")) null else json.getLong("added"),
        )
    } catch (_: Exception) {
        null
    }

    fun list(array: JSONArray?): List<Title> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { at -> array.optJSONObject(at)?.let(::read) }

    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun JSONObject.int(key: String): Int? = if (isNull(key)) null else optInt(key)
}
