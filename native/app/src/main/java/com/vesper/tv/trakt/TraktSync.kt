package com.vesper.tv.trakt

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs

/**
 * What Vesper tells Trakt, and when, worked out with no device and no network (Kodyfin's traktsync.py; Kodyfin's spec: Trakt):
 *
 * - [Scrobble]: one play's events from Jellyfin's playback reports: start once the title is known and plays, pause, start
 *   again after a pause or a seek, and stop with the progress as it ends (Trakt adds a play past 80 %).
 * - [Ledger]: what Vesper itself told Trakt was watched, or brought from Trakt, by title, under every key the title goes by: a
 *   scrobble from its start to its stop, a play the catch-up sent or the import marked at its date. A play is never sent twice,
 *   and one brought from Trakt never goes back.
 * - [Watched]: what Trakt already has, from its own watched lists (films, shows, and episodes by their own ids, whatever their
 *   numbering), read again when its last_activities say they moved. The catch-up checks it as well as the ledger, so another
 *   device's sends, another app's scrobbles and the household's own entries are never sent again.
 * - The catch-up ([plays], [due]): Jellyfin's played films and episodes since the last one, one play per title however many
 *   copies the server keeps (copies share their ids), each at its date; those Trakt lacks go in batches of [BATCH].
 */
object TraktSync {
    /** Seconds off where playback should be: a seek, which Trakt hears as a new start. */
    const val SEEK = 30.0
    /** Seconds at least between two starts for seeks. */
    const val RESTART = 10.0
    /** Percent: Trakt refuses a stop under it (422). */
    const val STOP_FLOOR = 1.0
    /** Seconds: a play this close to one Trakt or the ledger has is the same play. */
    const val SLACK = 2 * 3600L
    /** Spans the ledger keeps per title, the newest. */
    const val KEEP = 4
    /** Plays per request of the catch-up. */
    const val BATCH = 50
    /** Seconds: each catch-up looks a day further back than the last one began, as clocks may disagree. */
    const val OVERLAP = 86_400L

    /** Whether Trakt's last_activities moved for any of [parts] since [before] (null: never seen). */
    fun activitiesChanged(before: JSONObject?, after: JSONObject,
                          parts: List<Pair<String, String>> = listOf("movies" to "watched_at", "episodes" to "watched_at")): Boolean {
        if (before == null) return true
        return parts.any { (kind, name) ->
            before.optJSONObject(kind)?.optString(name).orEmpty() != after.optJSONObject(kind)?.optString(name).orEmpty()
        }
    }

    /** The parts of last_activities that say Trakt's ratings moved. */
    val RATED = listOf("movies" to "rated_at", "shows" to "rated_at")

    /** A play the catch-up may send: the title's first key and every key it goes by, what Trakt knows it by, when it was watched. */
    data class Play(val key: String, val keys: List<String>, val ref: TraktRef, val at: Long)

    /**
     * Jellyfin's played films and episodes as plays, one per title at its newest date ([series]: each series with its ids
     * and DisplayOrder). Copies of a title share its ids, so they count once; a copy with fewer ids still meets the others
     * through the one they share. An episode without ids of its own is left to its scrobble: Trakt lists what it watched by
     * them, so it could not tell it from a play it already has. Returns the plays, oldest first, and how many were left out.
     */
    fun plays(items: List<JItem>, series: Map<UUID, JItem>): Pair<List<Play>, Int> {
        val found = ArrayList<Play>()
        val byKey = HashMap<String, Int>()
        var left = 0
        for (item in items) {
            if (!item.played) continue
            val at = item.lastPlayed
            var ref = TraktRefs.media(item, if (item.type == JItem.Type.EPISODE) item.seriesId?.let(series::get) else null)
            if (ref is TraktRef.Episode && ref.ids == null) ref = null
            val keys = ref?.keys().orEmpty()
            if (ref == null || keys.isEmpty() || at == null) {
                left++
                continue
            }
            val matches = keys.mapNotNull(byKey::get).toSortedSet()
            if (matches.isEmpty()) {
                keys.forEach { byKey[it] = found.size }
                found += Play(keys[0], keys, ref, at)
                continue
            }
            val place = matches.first()
            val kept = found[place]
            val merged = kept.keys + keys.filter { it !in kept.keys }
            found[place] = Play(merged[0], merged, if (at > kept.at) ref else kept.ref, maxOf(at, kept.at))
            merged.forEach { byKey[it] = place }
        }
        return found.sortedWith(compareBy({ it.at }, { it.key })) to left
    }

    /**
     * The plays Trakt lacks: none the device sent or brought (the [ledger]), and newer than Trakt's own last watch of the title
     * ([watched], which another device's sends reach too).
     */
    fun due(found: List<Play>, ledger: Ledger, watched: Watched, slack: Long = SLACK): List<Play> = found.filter { play ->
        if (ledger.covers(play.keys, play.at, slack)) return@filter false
        val latest = watched.latest(play.keys)
        latest == null || latest < play.at - slack
    }

    /** The catch-up's next starting point (Jellyfin's minDateLastSavedForUser) from when this one began: a day earlier. */
    fun since(started: Long): Long = started - OVERLAP

    /** One of Trakt's ratings, kept small: its kind, its ids, 1 to 10, when (epoch seconds). */
    data class Rated(val kind: Kind, val ids: TraktIds, val rating: Int, val at: Long)

    /** GET /sync/ratings/movies and /shows, kept small (Kodyfin's traktsync.rated). */
    fun rated(movies: JSONArray?, shows: JSONArray?): List<Rated> {
        val found = ArrayList<Rated>()
        for ((kind, field, entries) in listOf(Triple(Kind.MOVIE, "movie", movies), Triple(Kind.SERIES, "show", shows))) {
            if (entries == null) continue
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                val rating = entry.opt("rating")
                if (rating !is Int || rating !in 1..10) continue
                val ids = TraktIds.ofTrakt(entry.optJSONObject(field)?.optJSONObject("ids")).outside()
                if (!ids.any) continue
                found += Rated(kind, ids, rating, TraktRefs.epoch(entry.optString("rated_at")) ?: 0L)
            }
        }
        return found
    }

    fun writeRated(rows: List<Rated>): String = JSONArray().apply {
        for (row in rows) put(JSONObject().put("kind", if (row.kind == Kind.SERIES) "Series" else "Movie").put("ids", row.ids.json())
            .put("rating", row.rating).put("at", row.at))
    }.toString()

    fun readRated(text: String?): List<Rated> = runCatching {
        val array = JSONArray(text ?: return emptyList())
        (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            val kind = if (row.optString("kind") == "Series") Kind.SERIES else Kind.MOVIE
            val rating = row.optInt("rating", 0).takeIf { it in 1..10 } ?: return@mapNotNull null
            Rated(kind, TraktIds.ofTrakt(row.optJSONObject("ids")), rating, row.optLong("at", 0L))
        }
    }.getOrDefault(emptyList())

    /** What Trakt held for a title when its ratings were last read, by any of its [keys]; null for none. */
    fun ratingOf(rows: List<Rated>, keys: List<String>): Int? = rows.firstOrNull { row ->
        val prefix = if (row.kind == Kind.SERIES) "show" else "movie"
        TraktRef.idKeys(prefix, row.ids, listOf("tmdb", "imdb", "tvdb")).any { it in keys }
    }?.rating
}

/**
 * One play after another as Trakt hears them (Kodyfin's traktsync.Scrobble). [tick] at each of Jellyfin's playback reports,
 * [stop] as the play ends; both return the events to send, in order.
 */
class Scrobble {
    /** One of a play's events: "start", "pause" or "stop"; a stop with when its play began and ended (epoch seconds). */
    data class Event(val action: String, val ref: TraktRef, val progress: Double, val began: Long? = null, val ended: Long? = null)

    var key: String? = null
        private set
    private var ref: TraktRef? = null
    /** The last told: "start" or "pause"; null before the first start. */
    private var sent: String? = null
    private var position = 0.0
    private var total = 0.0
    /** The monotonic clock (seconds) at the last position read. */
    private var checked: Double? = null
    /** Epoch seconds this play began. */
    private var began: Long? = null
    private var lastStart = 0.0
    /** A seek too soon after a start: that start goes once [TraktSync.RESTART] has passed. */
    private var restart = false

    private fun reset(key: String?, wall: Long?) {
        this.key = key
        ref = null
        sent = null
        position = 0.0
        total = 0.0
        checked = null
        began = wall
        lastStart = 0.0
        restart = false
    }

    fun progress(): Double = if (total > 0) 100.0 * minOf(position, total) / total else 0.0

    /**
     * [key]: the play (its session), null for nothing; [ref]: what Trakt knows its title by, null until the look-up found it;
     * [position] and [total] in seconds; [now] a monotonic clock in seconds; [wall] epoch seconds.
     */
    fun tick(key: String?, ref: TraktRef?, paused: Boolean, position: Double, total: Double, now: Double, wall: Long): List<Event> {
        val events = ArrayList<Event>()
        if (key != this.key) {
            events += stop(wall)
            reset(key, wall)
        }
        if (key == null) return events
        if (ref != null && this.ref == null) this.ref = ref
        val last = checked
        val playing = sent == "start" && last != null
        val jumped = playing && last != null && abs(position - (this.position + now - last)) > TraktSync.SEEK
        this.position = position
        checked = now
        if (total > 0) this.total = total
        val known = this.ref
        if (known == null || this.total <= 0) return events
        if (paused) {
            if (sent == "start") {
                sent = "pause"
                events += Event("pause", known, progress())
            }
            return events
        }
        restart = restart || jumped
        if (sent != "start" || (restart && now - lastStart >= TraktSync.RESTART)) {
            sent = "start"
            lastStart = now
            restart = false
            events += Event("start", known, progress())
        }
        return events
    }

    /**
     * The play ended, or another took its place, at [position] when its last report says where: a stop with the progress,
     * which Trakt counts as watched past 80 % and as a pause below. None under 1 %, which Trakt refuses.
     */
    fun stop(wall: Long, position: Double? = null): List<Event> {
        if (position != null) this.position = position
        val known = ref
        val progress = progress()
        key = null
        ref = null
        if (known == null || progress < TraktSync.STOP_FLOOR) return emptyList()
        return listOf(Event("stop", known, progress, began, wall))
    }
}

/** The plays Vesper told Trakt about, or brought from it, by title: {key: [[from, to], ...]} in epoch seconds. */
class Ledger(data: JSONObject? = null) {
    private val plays = HashMap<String, MutableList<LongArray>>()

    init {
        data?.keys()?.forEach { key ->
            val spans = data.optJSONArray(key) ?: return@forEach
            val kept = (0 until spans.length()).mapNotNull { index ->
                val span = spans.optJSONArray(index)?.takeIf { it.length() == 2 } ?: return@mapNotNull null
                longArrayOf(span.optLong(0), span.optLong(1))
            }
            if (kept.isNotEmpty()) plays[key] = kept.toMutableList()
        }
    }

    /** How many keys it holds plays under. */
    val size: Int get() = plays.size

    /** A play of the title (under any of its [keys]) close enough to [at]. */
    fun covers(keys: List<String>, at: Long, slack: Long = TraktSync.SLACK): Boolean =
        keys.any { key -> plays[key]?.any { (start, end) -> start - slack <= at && at <= end + slack } == true }

    /** A play under each of the title's [keys], the newest [TraktSync.KEEP] spans kept. */
    fun add(keys: List<String>, start: Long, end: Long = start) {
        for (key in keys) {
            val spans = plays.getOrPut(key) { ArrayList() }
            spans += longArrayOf(start, end)
            spans.sortWith(compareBy({ it[0] }, { it[1] }))
            while (spans.size > TraktSync.KEEP) spans.removeAt(0)
        }
    }

    fun json(): JSONObject = JSONObject().apply {
        for ((key, spans) in plays) put(key, JSONArray().apply { spans.forEach { put(JSONArray().put(it[0]).put(it[1])) } })
    }
}

/** When Trakt last saw each title watched, under every key the title goes by: {key: epoch seconds} (Kodyfin's Watched). */
class Watched(val last: Map<String, Long> = emptyMap()) {
    fun latest(keys: List<String>): Long? = keys.mapNotNull(last::get).maxOrNull()

    /** The films and series Trakt has watched by TMDb id, for the daily rows to leave out. */
    fun titles(): Set<TmdbRef> = last.keys.mapNotNullTo(HashSet()) { key ->
        val parts = key.split(':')
        if (parts.size < 3 || parts[1] != "tmdb") return@mapNotNullTo null
        val kind = when (parts[0]) {
            "movie" -> Kind.MOVIE
            "show", "episode" -> Kind.SERIES
            else -> return@mapNotNullTo null
        }
        parts[2].toIntOrNull()?.takeIf { it > 0 }?.let { TmdbRef(kind, it) }
    }

    fun json(): JSONObject = JSONObject().apply { last.forEach { (key, at) -> put(key, at) } }

    companion object {
        fun read(json: JSONObject?): Watched {
            if (json == null) return Watched()
            val last = HashMap<String, Long>()
            json.keys().forEach { key -> json.optLong(key, 0L).takeIf { it > 0 }?.let { last[key] = it } }
            return Watched(last)
        }

        /**
         * From GET /sync/watched/movies, /shows and /episodes: films by their ids, shows by theirs (the daily rows' titles),
         * episodes by their own ids (Trakt's watched shows no longer carry their seasons; a list that still does files them by
         * show, season and number too).
         */
        fun fromTrakt(movies: JSONArray?, shows: JSONArray?, episodes: JSONArray?): Watched {
            val last = HashMap<String, Long>()
            fun note(keys: List<String>, at: Long?) {
                if (at == null) return
                keys.forEach { key -> last[key] = maxOf(last[key] ?: 0L, at) }
            }
            each(movies) { entry ->
                val movie = TraktTitle.read(entry.optJSONObject("movie")) ?: return@each
                note(TraktRef.Movie(movie).keys(), TraktRefs.epoch(entry.optString("last_watched_at")))
            }
            each(shows) { entry ->
                val show = TraktTitle.read(entry.optJSONObject("show")) ?: return@each
                note(TraktRef.Show(show).keys(), TraktRefs.epoch(entry.optString("last_watched_at")))
                each(entry.optJSONArray("seasons")) { season ->
                    each(season.optJSONArray("episodes")) { episode ->
                        note(TraktRef.Episode(show, season.optInt("number"), episode.optInt("number")).keys(),
                            TraktRefs.epoch(episode.optString("last_watched_at")))
                    }
                }
            }
            each(episodes) { entry ->
                note(TraktRef.episodeKeys(TraktIds.ofTrakt(entry.optJSONObject("episode")?.optJSONObject("ids"))),
                    TraktRefs.epoch(entry.optString("last_watched_at")))
            }
            return Watched(last)
        }

        private inline fun each(array: JSONArray?, block: (JSONObject) -> Unit) {
            if (array == null) return
            for (index in 0 until array.length()) array.optJSONObject(index)?.let(block)
        }
    }
}
