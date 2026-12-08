package com.vesper.tv.services

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * No me gusta, Me gusta, Me encanta: the household's rating of a film or series, by Kodyfin's rules
 * (kodyfin.ratings), with its record in Kodyfin's format.
 *
 * - No me gusta and Me gusta set the title's likes false or true in Jellyfin (/UserItems/{itemId}/Rating); Me encanta
 *   sets a like and makes the title a favourite, which is Mi lista.
 * - The rating on show is marked, and pressing it again takes it back ([target]).
 * - Jellyfin cannot list what was disliked, and a like on a favourite reads as Me encanta. So Vesper keeps a record
 *   of what it rated ([FILE] in the app's files: {item id: {"r": "down", "up" or "love", "t": Unix seconds, "f": 1
 *   when Me encanta added the favourite}}). It tells Me gusta from Me encanta on a title that is a favourite anyway
 *   ([reconcile]), and whether leaving Me encanta removes the favourite: only when Me encanta added it ([steps]).
 * - Until Vesper writes a record of its own, it reads Kodyfin's as it came from the TV (KodyfinImport's
 *   ratings.json), and its first write starts from it.
 *
 * Pure but for the record's file, read and written on the caller's thread: never the main one.
 */
object Ratings {
    const val FILE = "ratings.json"
    const val DOWN = "down"
    const val UP = "up"
    const val LOVE = "love"
    const val NONE = ""
    /** Jellyfin's MinLikeValue: a Rating of 6.5 or more is a like. */
    const val LIKE_FROM = 6.5
    private val CHOICES = setOf(DOWN, UP, LOVE)
    private val ID = Regex("^[0-9a-f]{32}$")

    /** One title's entry: its [rating], when it was given ([at], Unix seconds), and whether Me encanta added its favourite. */
    data class Entry(val rating: String, val at: Long, val loveAdded: Boolean)

    /** What a rating sends: the likes (true, false, or null to take them back) or the favourite (on or off). */
    sealed interface Step {
        data class Likes(val likes: Boolean?) : Step
        data class Favourite(val on: Boolean) : Step
    }

    /** The likes in user data: Likes, else a Rating of 6.5 or more; null when not rated (Kodyfin's likes_of). */
    fun likesOf(likes: Boolean?, rating: Double?): Boolean? = likes ?: rating?.let { it >= LIKE_FROM }

    /** The rating user data says: Me encanta (a like and a favourite), Me gusta, No me gusta or none. */
    fun state(likes: Boolean?, favourite: Boolean): String = when (likes) {
        true -> if (favourite) LOVE else UP
        false -> DOWN
        null -> NONE
    }

    /** The rating to show: the server's, but Me gusta where the record says Me gusta of a title that is a favourite anyway. */
    fun reconcile(server: String, recorded: String): String = if (server == LOVE && recorded == UP) UP else server

    /** What pressing [pressed] asks for: it, or none when it is the rating on show (taken back). */
    fun target(shown: String, pressed: String): String = if (pressed == shown) NONE else pressed

    /**
     * What to send for a title to be rated [after], from its [likes] and [favourite] now and its [entry] in the
     * record, and whether Me encanta's favourite stands after (Kodyfin's steps, for the one item): the likes when they
     * change; Me encanta makes it a favourite unless it is one; leaving Me encanta removes the favourite only when Me
     * encanta added it.
     */
    fun steps(after: String, likes: Boolean?, favourite: Boolean, entry: Entry?): Pair<List<Step>, Boolean> {
        val want = if (after == NONE) null else after != DOWN
        val found = mutableListOf<Step>()
        if (likes != want) found += Step.Likes(want)
        var added = entry != null && entry.loveAdded && entry.rating == LOVE
        if (after == LOVE) {
            if (!favourite) {
                found += Step.Favourite(true)
                added = true
            }
        } else if (added) {
            if (favourite) found += Step.Favourite(false)
            added = false
        }
        return found to added
    }

    /**
     * The record once a rating was sent as far as it went ([done], the first of [todo]): unchanged when the server
     * refused the likes; else [itemId] rated [after], with Me encanta's favourite as it stands (an add refused was not
     * made, a removal refused is still there). Kodyfin's save_after.
     */
    fun recorded(records: Map<String, Entry>, itemId: String, after: String, todo: List<Step>, done: List<Step>,
                 loveAdded: Boolean, now: Long): Map<String, Entry> {
        if (todo.getOrNull(done.size) is Step.Likes) return records
        val favourite = todo.firstOrNull { it is Step.Favourite } as Step.Favourite?
        val added = if (favourite != null) (favourite in done) == favourite.on else loveAdded
        return withRating(records, itemId, after, added, now)
    }

    /** The record once [itemId] is rated [rating] (none: no longer rated). */
    fun withRating(records: Map<String, Entry>, itemId: String, rating: String, loveAdded: Boolean, now: Long): Map<String, Entry> {
        val id = MyListDates.key(itemId)
        if (!ID.matches(id)) return records
        return if (rating !in CHOICES) records - id else records + (id to Entry(rating, now, loveAdded && rating == LOVE))
    }

    // ----- the record ----------------------------------------------------------------------------------

    /** The record: Vesper's own once it wrote one, else Kodyfin's as it came from the TV, else empty. */
    fun read(context: Context): Map<String, Entry> = read(own(context), KodyfinImport.kept(context, KodyfinImport.RATINGS))

    /** [own] once it exists, else [kodyfin]; empty when neither can be read. */
    fun read(own: File, kodyfin: File): Map<String, Entry> = synchronized(this) {
        val file = if (own.isFile) own else kodyfin
        if (!file.isFile) return emptyMap()
        runCatching { decode(file.readText()) }.getOrNull() ?: emptyMap()
    }

    /** The record written whole, then put in place. Throws when it cannot be. */
    fun write(context: Context, records: Map<String, Entry>) = write(own(context), records)

    fun write(file: File, records: Map<String, Entry>) = synchronized(this) {
        val part = File(file.parentFile, file.name + ".part")
        part.writeText(encode(records))
        if (!part.renameTo(file)) {
            file.delete()
            if (!part.renameTo(file)) throw IOException("${file.name} not replaced")
        }
    }

    private fun own(context: Context) = File(context.filesDir, FILE)

    /** The record from its text, Kodyfin's or Vesper's: ids normalised, entries of the three ratings alone; null when no JSON object. */
    fun decode(text: String): Map<String, Entry>? = try {
        val json = JSONObject(text)
        val records = LinkedHashMap<String, Entry>()
        for (name in json.keys()) {
            val id = MyListDates.key(name)
            val entry = json.optJSONObject(name) ?: continue
            val rating = entry.optString("r")
            if (!ID.matches(id) || rating !in CHOICES) continue
            val at = (entry.opt("t") as? Number)?.toDouble()?.toLong()?.coerceAtLeast(0) ?: 0L
            val added = when (val f = entry.opt("f")) {
                is Number -> f.toInt() != 0
                is Boolean -> f
                else -> false
            }
            records[id] = Entry(rating, at, added)
        }
        records
    } catch (_: JSONException) {
        null
    }

    /** Kodyfin's format: {"id": {"r": rating, "t": seconds, "f": 0 or 1}}. */
    fun encode(records: Map<String, Entry>): String = JSONObject().apply {
        records.forEach { (id, entry) ->
            put(id, JSONObject().put("r", entry.rating).put("t", entry.at).put("f", if (entry.loveAdded) 1 else 0))
        }
    }.toString()
}
