package com.vesper.tv.services

import android.content.Context
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * A title the household saved in Mi lista that neither the library nor their services have (Mi lista para
 * todo; docs/redesign: PersonaFicha): TMDb's id, name, poster and date ("2024-05-01"; only the year for those
 * Kodyfin kept, which noted no more), and when it was saved, in milliseconds.
 */
data class SavedTitle(val ref: TmdbRef, val name: String, val poster: String?, val date: String, val savedAt: Long)

/**
 * Mi lista's titles from elsewhere, kept on the device only: nothing is written to Jellyfin for them, nor
 * sent anywhere (Kodyfin's rule). Mi lista keeps one unseen until Vesper or a service of theirs has it.
 */
object SavedTitles {
    private const val FILE = "mylist-elsewhere.json"
    private var held: List<SavedTitle>? = null

    fun all(context: Context): List<SavedTitle> = synchronized(this) {
        held ?: (File(context.filesDir, FILE).takeIf { it.isFile }?.let { file -> runCatching { decode(file.readText()) }.getOrNull() }
            ?: emptyList()).also { held = it }
    }

    fun has(context: Context, ref: TmdbRef): Boolean = all(context).any { it.ref == ref }

    /** The tests' own: the next read is the file's. */
    internal fun forget() = synchronized(this) { held = null }

    /** Saved, the newest first; saved again, it stays where it was. */
    fun add(context: Context, title: SavedTitle) = change(context) { titles ->
        if (titles.any { it.ref == title.ref }) titles else listOf(title) + titles
    }

    fun remove(context: Context, ref: TmdbRef) = change(context) { titles -> titles.filter { it.ref != ref } }

    /**
     * Kodyfin's titles from elsewhere ([KodyfinImport]) joined to the saved ones ([merged]): how many were new.
     * Throws when the file cannot be written, so the import says so.
     */
    fun imported(context: Context, titles: List<SavedTitle>): Int = synchronized(this) {
        val before = all(context)
        val after = merged(before, titles)
        if (after != before) {
            File(context.filesDir, FILE).writeText(encode(after))
            held = after
        }
        after.size - before.size
    }

    /**
     * [saved] with [titles] joined: one saved already stays as it is, the others take their places by when they
     * were saved, the last saved first, [titles]' own order kept among equal dates (Kodyfin's Mi lista sorted
     * its titles from elsewhere so). Joining the same titles again changes nothing.
     */
    fun merged(saved: List<SavedTitle>, titles: List<SavedTitle>): List<SavedTitle> {
        val known = saved.mapTo(HashSet()) { it.ref }
        return (saved + titles.filter { known.add(it.ref) }).sortedByDescending { it.savedAt }
    }

    private fun change(context: Context, how: (List<SavedTitle>) -> List<SavedTitle>) = synchronized(this) {
        val titles = how(all(context))
        held = titles
        runCatching { File(context.filesDir, FILE).writeText(encode(titles)) }
    }

    fun encode(titles: List<SavedTitle>): String = JSONArray().apply {
        titles.forEach { title ->
            put(JSONObject().put("kind", if (title.ref.kind == Kind.SERIES) "tv" else "movie").put("id", title.ref.id)
                .put("name", title.name).put("poster", title.poster ?: "").put("date", title.date).put("saved", title.savedAt))
        }
    }.toString()

    fun decode(text: String): List<SavedTitle> = try {
        val list = JSONArray(text)
        (0 until list.length()).mapNotNull { position ->
            val item = list.optJSONObject(position) ?: return@mapNotNull null
            val kind = when (item.optString("kind")) {
                "movie" -> Kind.MOVIE
                "tv" -> Kind.SERIES
                else -> return@mapNotNull null
            }
            val id = item.optInt("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            SavedTitle(TmdbRef(kind, id), item.optString("name"), item.optString("poster").takeIf { it.startsWith("/") },
                item.optString("date"), item.optLong("saved"))
        }.distinctBy { it.ref }
    } catch (_: JSONException) {
        emptyList()
    }
}
