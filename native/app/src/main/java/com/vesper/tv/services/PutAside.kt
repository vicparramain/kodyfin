package com.vesper.tv.services

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.trakt.TraktFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * The services' titles put aside with a card's No me interesa or Ya la he visto (Kodyfin's dismissed): kept on the device
 * and never sent anywhere (Ya la he visto goes to the Trakt account's history on its own way, trakt/Trakt.kt), a title put
 * aside never shows again as a suggestion (Inicio's rows, a person's Para ver, Próximamente). Mi lista is the household's
 * own list, not a suggestion: a title saved there stays.
 *
 * The file is Kodyfin's dismissed.json in its own format, {"titles": {"Movie:603": {"why": "no", "at": seconds}}},
 * the newest [KEEP] kept; what Kodyfin put aside (KodyfinImport's copy, its Ya la he visto too) counts as well, and so
 * does what the Trakt account has watched (trakt/titles.json, as the last look read it): never suggest what the household
 * watched, as far as Vesper can know.
 */
object PutAside {
    const val FILE = "dismissed.json"
    /** Titles kept, the newest: years of No me interesa (Kodyfin's KEEP). */
    const val KEEP = 5000
    /** Why a title was put aside: No me interesa (Kodyfin's NOT_FOR_ME)... */
    const val NOT_FOR_ME = "no"
    /** ...or Ya la he visto (Kodyfin's SEEN). */
    const val SEEN = "seen"

    data class Entry(val why: String, val at: Long)

    private var own: Map<String, Entry>? = null
    private var kodyfin: Set<TmdbRef> = emptySet()
    private var kodyfinRead = Long.MIN_VALUE
    private var trakt: Set<TmdbRef> = emptySet()
    private var traktRead = Long.MIN_VALUE
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Changes as a title is put aside: what is on show leaves it out at once. */
    var version by mutableIntStateOf(0)
        private set

    /**
     * Every title put aside, Vesper's and Kodyfin's, and every one the Trakt account watched. Reads the files the first time
     * and again as they change (on a background thread where it can).
     */
    fun refs(context: Context): Set<TmdbRef> = synchronized(this) {
        val entries = load(context)
        val imported = KodyfinImport.kept(context, KodyfinImport.DISMISSED)
        val changed = if (imported.isFile) imported.lastModified() else 0L
        if (changed != kodyfinRead) {
            kodyfin = if (changed == 0L) emptySet()
                else runCatching { refsOf(imported.readText()) }.getOrDefault(emptySet())
            kodyfinRead = changed
        }
        // Desconectar deletes the file: nothing of the account counts after
        val watched = File(File(context.filesDir, TraktFiles.FOLDER), TraktFiles.TITLES)
        val stamp = if (watched.isFile) watched.lastModified() else 0L
        if (stamp != traktRead) {
            trakt = if (stamp == 0L) emptySet() else TraktFiles.readTitles(runCatching { watched.readText() }.getOrNull())
            traktRead = stamp
        }
        entries.keys.mapNotNullTo(HashSet(), ::refOf) + kodyfin + trakt
    }

    /**
     * The titles put aside with No me interesa alone, Vesper's and Kodyfin's (Kodyfin's upcoming.not_for_me): Próximamente
     * still follows a series marked Ya la he visto, or watched on Trakt.
     */
    fun notForMe(context: Context): Set<TmdbRef> = synchronized(this) {
        val imported = KodyfinImport.kept(context, KodyfinImport.DISMISSED)
        val theirs = if (imported.isFile) runCatching { decode(imported.readText()) }.getOrDefault(emptyMap()) else emptyMap()
        listOf(load(context), theirs).flatMap { entries -> entries.filterValues { it.why == NOT_FOR_ME }.keys }
            .mapNotNullTo(HashSet(), ::refOf)
    }

    /**
     * No me interesa ([why] [NOT_FOR_ME]) or Ya la he visto ([SEEN]): [ref] put aside now, at once for what is on show, in
     * the file a moment later.
     */
    fun add(context: Context, ref: TmdbRef, now: Long = System.currentTimeMillis() / 1000, why: String = NOT_FOR_ME) {
        val app = context.applicationContext
        val next = synchronized(this) {
            added(load(app), keyOf(ref), Entry(why, now)).also { own = it }
        }
        version++
        writes.launch {
            runCatching {
                val target = File(app.filesDir, FILE)
                val temporary = File(app.filesDir, "$FILE.tmp")
                temporary.writeText(encode(next))
                if (!temporary.renameTo(target)) target.writeText(encode(next))
            }
        }
    }

    /** The tests' own: the next read is the files'. */
    internal fun forget() = synchronized(this) {
        own = null
        kodyfin = emptySet()
        kodyfinRead = Long.MIN_VALUE
        trakt = emptySet()
        traktRead = Long.MIN_VALUE
    }

    private fun load(context: Context): Map<String, Entry> = own ?: run {
        val file = File(context.filesDir, FILE)
        (if (file.isFile) runCatching { decode(file.readText()) }.getOrNull() else null).orEmpty().also { own = it }
    }

    /** [entries] with [key] put aside (again: its time moves on), the newest [keep] kept. */
    fun added(entries: Map<String, Entry>, key: String, entry: Entry, keep: Int = KEEP): Map<String, Entry> {
        val next = LinkedHashMap(entries).apply {
            remove(key)
            put(key, entry)
        }
        if (next.size <= keep) return next
        return next.entries.sortedByDescending { it.value.at }.take(keep).associateTo(LinkedHashMap()) { it.key to it.value }
    }

    /** Kodyfin's key of a title: "Movie:603", "Series:1399". */
    fun keyOf(ref: TmdbRef): String = (if (ref.kind == Kind.SERIES) "Series" else "Movie") + ":" + ref.id

    fun refOf(key: String): TmdbRef? {
        val kind = when (key.substringBefore(':')) {
            "Movie" -> Kind.MOVIE
            "Series" -> Kind.SERIES
            else -> return null
        }
        return key.substringAfter(':', "").toIntOrNull()?.takeIf { it > 0 }?.let { TmdbRef(kind, it) }
    }

    /** The titles a dismissed.json in Kodyfin's format puts aside, whatever the reason. */
    fun refsOf(text: String?): Set<TmdbRef> = decode(text).keys.mapNotNullTo(HashSet(), ::refOf)

    fun encode(entries: Map<String, Entry>): String = JSONObject().put("titles", JSONObject().apply {
        entries.forEach { (key, entry) -> put(key, JSONObject().put("why", entry.why).put("at", entry.at)) }
    }).toString()

    fun decode(text: String?): Map<String, Entry> = try {
        val titles = text?.let(::JSONObject)?.optJSONObject("titles")
        if (titles == null) emptyMap() else titles.keys().asSequence().mapNotNull { key ->
            val entry = titles.optJSONObject(key) ?: return@mapNotNull null
            key to Entry(entry.optString("why", NOT_FOR_ME), entry.optLong("at", 0L))
        }.toMap(LinkedHashMap())
    } catch (_: JSONException) {
        emptyMap()
    }
}
