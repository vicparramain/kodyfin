package com.vesper.tv.services

import android.content.Context
import com.vesper.tv.Out
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.resumen.PlayLogFile
import com.vesper.tv.resumen.ResumenKeeper
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Kodyfin's records of Mi lista and of the household's taste, brought from Kodi's data on the TV as Kodi stops
 * being used, so nothing is lost (Kodyfin's tools/vesper_import.py wrote each file through DevProvider's import/<name>,
 * on 8 December 2026):
 *
 * - mylist.json, when each favourite was saved: its dates fill [MyListDates]' (a date Vesper has stays);
 * - elsewhere.json, Mi lista's titles the library lacks, which exist only there: they join [SavedTitles] at the
 *   dates Kodyfin saved them, in its order;
 * - ratings.json (what Kodyfin rated, No me gusta included, which Jellyfin cannot list) and dismissed.json (the
 *   services' titles put aside: No me interesa, Ya la he visto) have no store in Vesper yet. They are kept as they
 *   came, under filesDir/kodyfin/ ([kept]), for the stores that come later: the ratings record reads ratings.json.
 * - approw.json, Inicio's Aplicaciones as the household arranged them (kodyfin.apps: version 1, the order, the apps
 *   taken off, the new ones, those known, the last opened), is kept as it came too, at filesDir/kodyfin/approw.json:
 *   the apps row's record (apps/AppRow.kt) takes it over when that file is newer than what it took last, so it is
 *   never converted here, and the same file taken again keeps its time.
 *
 * - playlog.jsonl, service.kodyfin's log of each play (from December 2026), joins Tu resumen's play log (resumen/PlayLog.kt)
 *   from its first day on: a play already there is not added twice.
 *
 * Each file is taken only whole and in Kodyfin's format, then kept as it came: the same file taken again changes
 * nothing, not even bringing back a title taken out of Mi lista since. The log counts; it never names a title.
 */
object KodyfinImport {
    const val MY_LIST = "mylist.json"
    const val ELSEWHERE = "elsewhere.json"
    const val RATINGS = "ratings.json"
    const val DISMISSED = "dismissed.json"
    const val APP_ROW = "approw.json"
    /** service.kodyfin's play log (its own profile's playlog.jsonl): Tu resumen's plays of December. */
    const val PLAY_LOG = "playlog.jsonl"
    /** The files taken, by the names Kodyfin gave them in its plugin's profile (addon_data/plugin.video.kodyfin). */
    val NAMES = listOf(MY_LIST, ELSEWHERE, RATINGS, DISMISSED, APP_ROW, PLAY_LOG)

    const val TAKEN = "taken"
    const val UNCHANGED = "unchanged"
    const val REFUSED = "refused"

    private const val FOLDER = "kodyfin"
    private const val NOTES = "imports.json"
    private val DIGITS = Regex("^[0-9]+$")
    /** Kodyfin's three ratings: No me gusta, Me gusta, Me encanta (kodyfin.ratings.CHOICES). */
    private val CHOICES = setOf("down", "up", "love")
    /** An Android package as Kodyfin's apps row reads one (kodyfin.apps.PACKAGE). */
    private val PACKAGE = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")

    /**
     * What came of one file: [entries] in it and, for the two merged, [added] new to Vesper's record; [at] when,
     * in Unix seconds, as noted.
     */
    data class Outcome(val name: String, val result: String, val entries: Int = 0, val added: Int = 0, val at: Long = 0) {
        override fun toString(): String = when (result) {
            TAKEN -> if (name == MY_LIST || name == ELSEWHERE) "$name taken: $entries entries, $added new"
                else "$name kept as it came: $entries entries"
            UNCHANGED -> "$name unchanged: the same $entries entries were taken before"
            else -> "$name refused: incomplete, or not Kodyfin's"
        }
    }

    /**
     * Kodyfin's file [name] as it was taken: ratings.json and dismissed.json wait here for their stores, and the apps
     * row takes approw.json over from here (filesDir/kodyfin/approw.json: AppRow reads that path).
     */
    fun kept(context: Context, name: String): File = File(folder(context), name)

    /** Where the computer writes [name] before it is taken. */
    fun incoming(context: Context, name: String): File = File(folder(context).apply { mkdirs() }, "$name.new")

    private fun folder(context: Context) = File(context.filesDir, FOLDER)

    /** A file the computer wrote at [incoming]: taken whole and valid, or not at all, and its outcome noted. */
    fun receive(context: Context, name: String, incoming: File): Outcome {
        val outcome = try {
            take(context, name, incoming)
        } catch (failed: Exception) {
            Out.failure("kodyfin import: $name not taken", failed)
            Outcome(name, REFUSED)
        } finally {
            incoming.delete()
        }
        note(context, outcome)
        return outcome
    }

    /** A write that broke off before its end: nothing of it is taken. */
    fun brokenOff(context: Context, name: String, incoming: File): Outcome {
        incoming.delete()
        return Outcome(name, REFUSED).also { note(context, it) }
    }

    private fun take(context: Context, name: String, incoming: File): Outcome {
        val bytes = incoming.readBytes()
        val text = bytes.toString(Charsets.UTF_8)
        val count = entries(name, text) ?: return Outcome(name, REFUSED)
        val target = kept(context, name)
        if (target.isFile && target.readBytes().contentEquals(bytes)) return Outcome(name, UNCHANGED, count)
        val added = when (name) {
            MY_LIST -> MyListDates.imported(context, myListDates(text).orEmpty())
            ELSEWHERE -> SavedTitles.imported(context, elsewhere(text).orEmpty())
            PLAY_LOG -> ResumenKeeper.imported(context, text)
            else -> 0
        }
        // Kept only once merged: a file that failed half way is taken whole the next time
        if (!incoming.renameTo(target)) {
            target.delete()
            if (!incoming.renameTo(target)) throw IOException("$name not kept")
        }
        return Outcome(name, TAKEN, count, added)
    }

    /**
     * What Vesper holds of Kodyfin's, for the computer to compare (DevProvider's "imports"), counts only: the dates
     * (those with one, and all), Mi lista's titles from elsewhere (all, and Kodyfin's among them), the ratings and
     * the titles put aside kept, the apps row's apps in order and taken off, Tu resumen's plays, and each file's last outcome ("none"
     * before any) and when it came.
     */
    fun counts(context: Context): Map<String, Any> {
        val dates = MyListDates.read(context)
        val saved = SavedTitles.all(context).mapTo(HashSet()) { it.ref }
        fun keptText(name: String) = kept(context, name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }
        val apps = keptText(APP_ROW)?.let(::appRow)
        val counts = linkedMapOf<String, Any>(
            "dates" to dates.values.count { it > 0 },
            "dates_all" to dates.size,
            "saved" to saved.size,
            "saved_kodyfin" to keptText(ELSEWHERE)?.let(::elsewhere).orEmpty().count { it.ref in saved },
            "ratings" to (keptText(RATINGS)?.let(::ratings) ?: 0),
            "dismissed" to (keptText(DISMISSED)?.let(::dismissed) ?: 0),
            "apps" to (apps?.order ?: 0),
            "apps_removed" to (apps?.removed ?: 0),
            "plays" to com.vesper.tv.resumen.PlayLog.read(context).size,
        )
        val notes = notes(context)
        for (name in NAMES) {
            val stem = name.substringBefore('.')
            val note = notes[name]
            counts["${stem}_result"] = note?.result ?: "none"
            counts["${stem}_entries"] = note?.entries ?: 0
            counts["${stem}_added"] = note?.added ?: 0
            counts["${stem}_at"] = note?.at ?: 0L
        }
        return counts
    }

    private fun note(context: Context, outcome: Outcome) = synchronized(this) {
        runCatching {
            val file = File(folder(context).apply { mkdirs() }, NOTES)
            val json = file.takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() } ?: JSONObject()
            json.put(outcome.name, JSONObject().put("result", outcome.result).put("entries", outcome.entries)
                .put("added", outcome.added).put("at", System.currentTimeMillis() / 1000))
            file.writeText(json.toString())
        }.onFailure { Out.failure("kodyfin import: outcome not noted", it) }
    }

    private fun notes(context: Context): Map<String, Outcome> {
        val json = synchronized(this) {
            File(folder(context), NOTES).takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        } ?: return emptyMap()
        return NAMES.mapNotNull { name ->
            json.optJSONObject(name)?.let {
                name to Outcome(name, it.optString("result"), it.optInt("entries"), it.optInt("added"), it.optLong("at"))
            }
        }.toMap()
    }

    // ----- Kodyfin's formats (pure) --------------------------------------------------------------------------

    /** How many entries Kodyfin's file [name] holds; null when it is not Kodyfin's (no JSON, or not its shape). */
    fun entries(name: String, text: String): Int? = when (name) {
        MY_LIST -> myListDates(text)?.size
        ELSEWHERE -> elsewhere(text)?.size
        RATINGS -> ratings(text)
        DISMISSED -> dismissed(text)
        APP_ROW -> appRow(text)?.order
        PLAY_LOG -> PlayLogFile.count(text)
        else -> null
    }

    /** Kodyfin's mylist.json, {item id: Unix seconds, or 0}, as [MyListDates] keeps it; null when it is no JSON object. */
    fun myListDates(text: String): Map<String, Long>? = MyListDates.decode(text)

    /**
     * Kodyfin's elsewhere.json, {"titles": [{"kind": "Movie" or "Series", "tmdb": "550", "title", "year", "poster",
     * "added": Unix seconds}]}, as saved titles in its order, the last saved first; an entry Kodyfin would not read
     * left out (kodyfin.elsewhere.load). Kodyfin kept the year alone, which stands for the date. Null when the text
     * is not Kodyfin's.
     */
    fun elsewhere(text: String): List<SavedTitle>? {
        val titles = jsonObject(text)?.optJSONArray("titles") ?: return null
        return (0 until titles.length()).mapNotNull { titles.optJSONObject(it)?.let(::savedTitle) }.distinctBy { it.ref }
    }

    private fun savedTitle(entry: JSONObject): SavedTitle? {
        val kind = when (entry.optString("kind")) {
            "Movie" -> Kind.MOVIE
            "Series" -> Kind.SERIES
            else -> return null
        }
        val tmdb = entry.opt("tmdb")?.toString()?.takeIf { DIGITS.matches(it) }?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val name = entry.optString("title").takeIf { it.isNotBlank() } ?: return null
        val year = when (val value = entry.opt("year")) {
            is Number -> value.toInt()
            is String -> value.toIntOrNull()
            else -> null
        }?.takeIf { it > 0 }
        val added = (entry.opt("added") as? Number)?.toDouble()?.toLong()?.coerceAtLeast(0) ?: 0L
        return SavedTitle(TmdbRef(kind, tmdb), name, entry.optString("poster").takeIf { it.startsWith("/") },
            year?.toString().orEmpty(), added * 1000)
    }

    /** How many titles Kodyfin's ratings.json rates, {item id: {"r": "down", "up" or "love", "t", "f"}}; null when it is not Kodyfin's. */
    fun ratings(text: String): Int? {
        val json = jsonObject(text) ?: return null
        return json.keys().asSequence().count { json.optJSONObject(it)?.optString("r") in CHOICES }
    }

    /** How many titles Kodyfin's dismissed.json put aside, {"titles": {"Movie:603": {"why", "at"}}}; null when it is not Kodyfin's. */
    fun dismissed(text: String): Int? {
        val titles = jsonObject(text)?.optJSONObject("titles") ?: return null
        return titles.keys().asSequence().count { titles.optJSONObject(it) != null }
    }

    /** How many apps Kodyfin's apps row holds in its [order] and how many it took off Inicio ([removed]). */
    data class AppRowCounts(val order: Int, val removed: Int)

    /**
     * Kodyfin's approw.json, {"version": 1, "order": [package...], "removed": [...], "new", "known", "last", ...},
     * counted as Kodyfin's apps.load reads it (packages only); null when it is not Kodyfin's: no JSON object, or a
     * version other than 1.
     */
    fun appRow(text: String): AppRowCounts? {
        val json = jsonObject(text) ?: return null
        val version = json.opt("version")
        if (version !is Number || version.toDouble() != 1.0) return null
        fun packages(key: String): Int {
            val values = json.optJSONArray(key) ?: return 0
            return (0 until values.length()).count { (values.opt(it) as? String)?.let(PACKAGE::matches) == true }
        }
        return AppRowCounts(packages("order"), packages("removed"))
    }

    /** The text as a JSON object; null when it is none (not JSON, cut short, or another kind of value). */
    private fun jsonObject(text: String): JSONObject? = try {
        JSONObject(text)
    } catch (_: JSONException) {
        null
    }
}
