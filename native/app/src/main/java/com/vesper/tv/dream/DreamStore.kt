package com.vesper.tv.dream

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.jellyfin.Title
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * What Inicio keeps for the screensaver, so it asks for nothing but pictures: the carousel's picks as Inicio last listed
 * them (Para esta noche first while it leads), each trimmed to what the spotlight draws, and this week's Top 10, which
 * Buscar shows while nothing is typed. In the app's own files; the library's titles alone.
 */
object DreamStore {
    private const val INICIO = "dream_inicio.json"
    private const val VERSION = 2
    /** The most of a row kept. */
    private const val KEEP = 30

    /**
     * The pick Inicio's spotlight showed last ([Title.id]), so the screensaver opens on it and the change from Inicio to
     * the screensaver is the dock and the rows fading away. In memory only: the screensaver runs in Vesper's process.
     */
    @Volatile
    var lastPick: String? = null

    fun keepInicio(context: Context, data: InicioData) {
        val picks = (listOfNotNull(data.tonight) + data.picks).distinctBy { it.id }.filter { it.elsewhere == null }.take(KEEP)
        val rows = JSONObject()
        data.rows.firstOrNull { it.key == "top10" }?.let { row ->
            rows.put("top10", JSONArray(row.titles.filter { it.elsewhere == null }.take(KEEP).map(TitleJson::write)))
        }
        write(File(context.filesDir, INICIO), JSONObject().put("version", VERSION).put("saved", System.currentTimeMillis())
            .put("picks", JSONArray(picks.map(TitleJson::write))).put("tonight", data.tonight?.id?.toString())
            .put("rows", rows))
    }

    /**
     * This week's Top 10 as Inicio last listed it, Jellyfin's titles alone, read from what it kept: Buscar shows them with
     * nothing typed, with no request. None when Inicio kept no such row (hidden in Ajustes, or not listed yet).
     */
    fun top10(context: Context): List<Title> =
        TitleJson.list(readJson(File(context.filesDir, INICIO))?.optJSONObject("rows")?.optJSONArray("top10"))

    /** The carousel's picks as Inicio kept them, and which of them is Para esta noche (none until Inicio first listed). */
    fun picks(context: Context): KeptPicks {
        val kept = readJson(File(context.filesDir, INICIO)) ?: return KeptPicks(emptyList(), null)
        return KeptPicks(TitleJson.list(kept.optJSONArray("picks")), kept.optString("tonight").takeIf { it.isNotEmpty() && it != "null" })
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

    /**
     * What the old screensaver's scenes left in the app's own files (their clips, Apple's list, Mi lista's copy, the
     * photos' index), gone once: the household dropped those scenes on 13 December 2026. The photos themselves, in the
     * TV's shared storage, are the household's and stay where they are.
     */
    fun forgetOldScenes(context: Context) {
        val prefs = context.getSharedPreferences("dream", Context.MODE_PRIVATE)
        if (prefs.getBoolean("old_scenes_gone", false)) return
        var files = 0
        var bytes = 0L
        fun gone(file: File) {
            if (!file.exists()) return
            file.walkBottomUp().forEach { each ->
                if (each.isFile) {
                    files++
                    bytes += each.length()
                }
                each.delete()
            }
        }
        // Their clips, paintings and Apple's list (filesDir/dream), Mi lista's copy, the photos' index
        gone(File(context.filesDir, "dream"))
        gone(File(context.filesDir, "dream_list.json"))
        gone(File(context.filesDir, "dream_photos.json"))
        gone(File(context.filesDir, "art.json"))
        for (old in listOf("dream_settings", "dream_clips", "dream_art")) context.deleteSharedPreferences(old)
        prefs.edit().clear().putBoolean("old_scenes_gone", true).apply()
        Out.i("dream: the old scenes' files gone ($files files, ${bytes / (1024 * 1024)} MB)")
    }
}

/** The carousel's picks as Inicio kept them; [tonight] is Para esta noche's id while it leads. */
data class KeptPicks(val titles: List<Title>, val tonight: String?)

/** A title as Inicio keeps it for the screensaver and Buscar: what the spotlight draws, and its poster. */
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
        title.rating?.let { put("rating", it.toDouble()) }
        title.ageRating?.let { put("age", it) }
        if (title.badges.isNotEmpty()) put("badges", JSONArray(title.badges))
        title.reason?.let { put("reason", it) }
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
            genres = json.texts("genres"),
            overview = PlotText.shown(json.text("overview")),
            seasons = json.int("seasons"),
            backdrop = json.text("backdrop"),
            logo = json.text("logo"),
            art = json.text("art"),
            remainingMinutes = json.int("remaining"),
            nextUp = json.optBoolean("next_up"),
            dateAdded = if (json.isNull("added")) null else json.getLong("added"),
            rating = if (json.isNull("rating")) null else json.getDouble("rating").toFloat(),
            ageRating = json.text("age"),
            badges = json.texts("badges"),
            reason = json.text("reason"),
        )
    } catch (_: Exception) {
        null
    }

    fun list(array: JSONArray?): List<Title> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { at -> array.optJSONObject(at)?.let(::read) }

    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun JSONObject.int(key: String): Int? = if (isNull(key)) null else optInt(key)

    private fun JSONObject.texts(key: String): List<String> =
        optJSONArray(key)?.let { array -> (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotEmpty) } }
            .orEmpty()
}
