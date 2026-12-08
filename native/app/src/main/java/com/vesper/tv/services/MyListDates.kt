package com.vesper.tv.services

import android.content.Context
import com.vesper.tv.Out
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * When each of Mi lista's favourites was saved, in the exact format of Kodyfin's mylist.json: {Jellyfin item id:
 * Unix seconds when it was saved, or 0 for a favourite a listing saw that was saved elsewhere}. Jellyfin keeps no
 * date for a favourite, so Mi lista orders by this record ([ordered], Kodyfin's mylist.ordered): the last saved
 * first, then the others in the server's order.
 *
 * The heart notes what it saves and takes out ([saved], [dropped]); a listing that saw every favourite tells it
 * which ones there are ([synced]); Kodyfin's own dates come once, as Kodi stops being used ([imported], through
 * [KodyfinImport]). Kept in the app's files, the ids as Jellyfin writes them (no dashes, lower case) whatever form
 * they come in. Pure but for the file, which is read and written on the caller's thread: never the main one.
 */
object MyListDates {
    const val FILE = "mylist-dates.json"
    private val ID = Regex("^[0-9a-f]{32}$")
    private var held: Map<String, Long>? = null

    /** The record: {item id: seconds, or 0}. Empty while there is none. */
    fun read(context: Context): Map<String, Long> = synchronized(this) {
        held ?: (file(context).takeIf { it.isFile }?.let { runCatching { decode(it.readText()) }.getOrNull() }
            ?: emptyMap()).also { held = it }
    }

    /** [itemId] saved in Mi lista at [atSeconds] (Unix seconds): the heart's. */
    fun saved(context: Context, itemId: String, atSeconds: Long) {
        keep(context, "saved") { added(it, itemId, atSeconds) }
    }

    /** [itemId] taken out of Mi lista: the heart's. */
    fun dropped(context: Context, itemId: String) {
        keep(context, "dropped") { removed(it, listOf(itemId)) }
    }

    /**
     * After a listing that saw every favourite ([ids], each copy's): their dates kept, 0 for the ones saved
     * elsewhere, nothing for titles that are no longer favourites (Kodyfin's synced). A listing of none forgets
     * nothing: a server that answered empty for a moment would take every date with it. Returns the record.
     */
    fun synced(context: Context, ids: Collection<String>): Map<String, Long> =
        if (ids.isEmpty()) read(context) else keep(context, "synced") { synced(it, ids) }

    /**
     * Kodyfin's dates (its mylist.json, [KodyfinImport]): each fills an id that has no date here, or only 0.
     * Returns how many it filled; throws when the record cannot be written.
     */
    fun imported(context: Context, kodyfin: Map<String, Long>): Int = synchronized(this) {
        val before = read(context)
        val after = filled(before, kodyfin)
        if (after != before) {
            write(file(context), encode(after))
            held = after
        }
        after.count { (id, at) -> at > 0 && (before[id] ?: 0L) == 0L }
    }

    /** The tests' own: the next read is the file's. */
    internal fun forget() = synchronized(this) { held = null }

    private fun keep(context: Context, what: String, how: (Map<String, Long>) -> Map<String, Long>): Map<String, Long> =
        synchronized(this) {
            val before = read(context)
            val after = how(before)
            if (after != before) {
                try {
                    write(file(context), encode(after))
                } catch (failed: IOException) {
                    Out.failure("mylist dates: not written ($what)", failed)
                }
                held = after
            }
            after
        }

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** Written whole, then put in place: a reader never sees half a record. */
    private fun write(file: File, text: String) {
        val part = File(file.parentFile, file.name + ".part")
        part.writeText(text)
        if (!part.renameTo(file)) {
            file.delete()
            if (!part.renameTo(file)) throw IOException("${file.name} not replaced")
        }
    }

    // ----- pure ------------------------------------------------------------------------------------------

    /** An item id as Jellyfin writes it, whatever form it came in: "1a2b…" for "1A2B-…" or a UUID's text. */
    fun key(itemId: String): String = itemId.trim().replace("-", "").lowercase()

    /** The record once [itemId] is saved at [atSeconds]. */
    fun added(records: Map<String, Long>, itemId: String, atSeconds: Long): Map<String, Long> {
        val id = key(itemId)
        return if (ID.matches(id)) records + (id to atSeconds.coerceAtLeast(0)) else records
    }

    /** The record once [itemIds] are out of the list. */
    fun removed(records: Map<String, Long>, itemIds: Collection<String>): Map<String, Long> {
        val gone = itemIds.mapTo(HashSet(), ::key)
        return records.filterKeys { it !in gone }
    }

    /** The record after a listing that saw every favourite ([ids]): Kodyfin's mylist.synced. */
    fun synced(records: Map<String, Long>, ids: Collection<String>): Map<String, Long> =
        ids.map(::key).filter { ID.matches(it) }.associateWith { records[it] ?: 0L }

    /** The record with Kodyfin's dates filling the ids it has no date for, or only 0; Vesper's own dates stay. */
    fun filled(records: Map<String, Long>, kodyfin: Map<String, Long>): Map<String, Long> =
        records + kodyfin.filter { (id, at) -> at > 0 && ID.matches(id) && (records[id] ?: 0L) == 0L }

    /**
     * [items] in the server's order as Mi lista shows them (Kodyfin's mylist.ordered): those with a date first,
     * the last saved first, then the rest in the order they came. [idOf] gives an item's Jellyfin id.
     */
    fun <T> ordered(items: List<T>, records: Map<String, Long>, idOf: (T) -> String): List<T> {
        val dates = items.map { records[key(idOf(it))] ?: 0L }
        return items.indices.sortedWith(compareBy<Int>({ if (dates[it] > 0) 0 else 1 }, { -dates[it] }, { it })).map { items[it] }
    }

    /**
     * The record from its text, Kodyfin's or Vesper's: ids normalised, dates whole seconds (Kodyfin writes them
     * with a fraction); anything else in it left out. Null when the text is no JSON object.
     */
    fun decode(text: String): Map<String, Long>? = try {
        val json = JSONObject(text)
        val records = LinkedHashMap<String, Long>()
        for (name in json.keys()) {
            val id = key(name)
            val value = json.opt(name)
            if (ID.matches(id) && value is Number) records[id] = value.toDouble().toLong().coerceAtLeast(0)
        }
        records
    } catch (_: JSONException) {
        null
    }

    fun encode(records: Map<String, Long>): String =
        JSONObject().apply { records.forEach { (id, at) -> put(id, at) } }.toString()
}
