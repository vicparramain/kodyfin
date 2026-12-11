package com.vesper.tv.trakt

import com.vesper.tv.jellyfin.Kind
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Where the import finds the library's titles by their ids: the daily index's copies, and a series' newest arrival. */
interface ImportIndex {
    /** Every copy of the library that shares one of [ids] (the daily index's, by TMDb id). */
    fun byIds(kind: Kind, ids: TraktIds): List<UUID>

    /** The newest arrival among [copies] (a series' newest episode's day), "" for none. */
    fun newest(copies: List<UUID>): String
}

/** The Jellyfin reads an import makes, each one request after the background work's pause. */
interface ImportLibrary {
    /** These items with their ids, the household's marks and a series' DisplayOrder. */
    suspend fun items(ids: List<UUID>): List<JItem>

    /** A series' episodes, with their ids, numbers and the household's marks. */
    suspend fun episodes(seriesId: UUID): List<JItem>
}

/** Trakt's watched lists: films, shows and episodes (by their own ids, in pages). */
class TraktLists(val movies: JSONArray, val shows: JSONArray, val episodes: JSONArray)

/** A Jellyfin item to mark watched at Trakt's date, every key its title goes by (for the ledger), and how it was matched. */
data class Mark(val itemId: UUID, val at: Long, val keys: List<String>, val how: String)

/**
 * What an import marks and leaves, films and episodes apart, for its log line: marked (titles), marks (items: every copy),
 * played (Jellyfin has them already), ambiguous (the server may have them, not surely), missing (the server's series lacks
 * the episode) and absent (no film or series of the server shares their ids).
 */
class Tally {
    val films = REASONS.associateWithTo(LinkedHashMap()) { 0 }
    val episodes = REASONS.associateWithTo(LinkedHashMap()) { 0 }
    /** New episodes left for the next import ([TraktImport.LOOKUPS]). */
    var later = 0

    fun line(): String {
        fun part(name: String, counts: Map<String, Int>) = "${counts["marked"]} $name to mark (${counts["marks"]} marks), " +
            "${counts["played"]} played already, ${counts["ambiguous"]} ambiguous, " +
            "${(counts["missing"] ?: 0) + (counts["absent"] ?: 0)} not on the server"
        return part("films", films) + "; " + part("episodes", episodes) + if (later > 0) "; $later episodes for the next import" else ""
    }

    companion object {
        val REASONS = listOf("marked", "marks", "played", "ambiguous", "missing", "absent")
    }
}

/**
 * Trakt to Jellyfin: what the household watched elsewhere, marked watched in Jellyfin with Trakt's date (Kodyfin's
 * traktimport.py; Kodyfin's spec: Trakt). Pure: the keeper gathers the inputs and makes the marks.
 *
 * - What is new. The first import reads Trakt's whole history: every play with its episode's own ids and its show's. Later
 *   ones compare Trakt's watched lists (films, and episodes by their own ids) with the snapshot the last one kept: a film or
 *   episode watched later than the snapshot says, a play added with a past date too. Those Vesper itself sent or brought (the
 *   ledger) are not new; for each new episode Trakt's history gives its show.
 * - Films match by their TMDb id through the daily index, which finds every copy that shares it; each copy not yet watched
 *   gets the mark, the same date on all. A copy whose ids contradict Trakt's is another title and is left alone.
 * - Episodes match by their own ids first (Trakt's against Jellyfin's ProviderIds), in every series of the server that shares
 *   the show's ids; then by season and number only where the numbering surely agrees: the series is in its aired order and
 *   every episode matched by ids sits at the same numbers on both sides (specials apart). Absolute numbering (anime) and
 *   anything else in doubt is skipped: a wrong mark is worse than a missing one.
 * - Only what Jellyfin does not have as watched: nothing is ever unmarked, and nothing removed from Trakt.
 * - What the server lacks waits for it: a film no copy has, an episode no copy of its series has. Each look finds the films
 *   in the index with no request; a show's episodes are looked at again once its series' newest arrival moved, or when the
 *   show has a new play.
 */
object TraktImport {
    /** Episodes whose show one import asks Trakt's history for; the rest at the next. */
    const val LOOKUPS = 100
    /** Plays of films, and of episodes, that wait for the server: the latest kept. */
    const val WAITING_MOST = 1000

    private fun ids(json: JSONObject?): TraktIds = TraktIds.ofTrakt(json?.optJSONObject("ids")).outside()

    private fun traktId(json: JSONObject?): String = TraktIds.ofTrakt(json?.optJSONObject("ids")).trakt.orEmpty()

    /** The ids a play that waits keeps: Trakt's own and those the matching reads. */
    private fun kept(json: JSONObject?): JSONObject = TraktIds.ofTrakt(json?.optJSONObject("ids")).json()

    private inline fun each(array: JSONArray?, block: (JSONObject) -> Unit) {
        if (array == null) return
        for (index in 0 until array.length()) array.optJSONObject(index)?.let(block)
    }

    private fun longs(json: JSONObject?): MutableMap<String, Long> {
        val found = LinkedHashMap<String, Long>()
        json?.keys()?.forEach { key -> found[key] = json.optLong(key, 0L) }
        return found
    }

    private fun Map<String, Long>.json(): JSONObject = JSONObject().also { json -> forEach { (key, at) -> json.put(key, at) } }

    // ----- what is new on Trakt -------------------------------------------------------------------------------------

    /**
     * Trakt's films (GET /sync/watched/movies) watched later than the snapshot says ([seen]: {key: epoch}, empty the first
     * time), but those Vesper sent or brought at that date (the [ledger]).
     */
    fun freshFilms(movies: JSONArray?, seen: Map<String, Long>, ledger: Ledger): List<Pair<JSONObject, Long>> {
        val found = ArrayList<Pair<JSONObject, Long>>()
        each(movies) { entry ->
            val movie = entry.optJSONObject("movie") ?: return@each
            val at = TraktRefs.epoch(entry.optString("last_watched_at")) ?: return@each
            val keys = TraktRef.Movie(TraktTitle.read(movie) ?: return@each).keys()
            if (keys.isEmpty() || at <= keys.maxOf { seen[it] ?: 0L } || ledger.covers(keys, at)) return@each
            found += movie to at
        }
        return found
    }

    /**
     * Trakt's watched episodes (GET /sync/watched/episodes: by their own ids, without their show) watched later than the
     * snapshot says ([seen]: {Trakt id: epoch}), but those Vesper sent or brought at that date: the latest first.
     */
    fun freshEpisodes(episodes: JSONArray?, seen: Map<String, Long>, ledger: Ledger): List<Triple<String, JSONObject, Long>> {
        val found = ArrayList<Triple<String, JSONObject, Long>>()
        each(episodes) { entry ->
            val episode = entry.optJSONObject("episode") ?: return@each
            val id = traktId(episode).takeIf { it.isNotEmpty() } ?: return@each
            val at = TraktRefs.epoch(entry.optString("last_watched_at")) ?: return@each
            if (at <= (seen[id] ?: 0L)) return@each
            if (ledger.covers(TraktRef.episodeKeys(ids(episode)), at)) return@each
            found += Triple(id, episode, at)
        }
        return found.sortedByDescending { it.third }
    }

    /** {Trakt id: when it was last watched} of Trakt's watched episodes, for the next import. */
    fun episodesSnapshot(episodes: JSONArray?): MutableMap<String, Long> {
        val seen = LinkedHashMap<String, Long>()
        each(episodes) { entry ->
            val id = traktId(entry.optJSONObject("episode")).takeIf { it.isNotEmpty() } ?: return@each
            val at = TraktRefs.epoch(entry.optString("last_watched_at")) ?: return@each
            seen[id] = maxOf(seen[id] ?: 0L, at)
        }
        return seen
    }

    /** {key: when it was last watched} of Trakt's watched films, for the next import. */
    fun filmsSnapshot(movies: JSONArray?): Map<String, Long> {
        val seen = LinkedHashMap<String, Long>()
        each(movies) { entry ->
            val at = TraktRefs.epoch(entry.optString("last_watched_at")) ?: return@each
            val movie = TraktTitle.read(entry.optJSONObject("movie")) ?: return@each
            TraktRef.Movie(movie).keys().forEach { key -> seen[key] = maxOf(seen[key] ?: 0L, at) }
        }
        return seen
    }

    /** One show's plays: the show, and each episode at its latest play, by (season, number). */
    class ShowPlays(val show: JSONObject, val watched: MutableMap<Pair<Int, Int>, Pair<JSONObject, Long>> = LinkedHashMap())

    /**
     * Trakt's plays of episodes (its history: {"watched_at", "episode", "show"}) by show (its Trakt id, as text), each
     * episode at its latest play.
     */
    fun byShow(plays: JSONArray?): MutableMap<String, ShowPlays> {
        val shows = LinkedHashMap<String, ShowPlays>()
        each(plays) { entry ->
            val show = entry.optJSONObject("show") ?: return@each
            val episode = entry.optJSONObject("episode") ?: return@each
            val showId = traktId(show).takeIf { it.isNotEmpty() } ?: return@each
            if (!episode.has("season") || !episode.has("number")) return@each
            val place = episode.optInt("season") to episode.optInt("number")
            val at = TraktRefs.epoch(entry.optString("watched_at")) ?: return@each
            val watched = shows.getOrPut(showId) { ShowPlays(show) }.watched
            val known = watched[place]
            if (known == null || at > known.second) watched[place] = episode to at
        }
        return shows
    }

    // ----- films ----------------------------------------------------------------------------------------------------

    /**
     * The marks for a Trakt film: each copy Jellyfin does not have as watched ([copies]: the server's items that share one
     * of its ids), at Trakt's date. A copy whose ids contradict Trakt's is another title, left alone.
     */
    fun filmMarks(movie: JSONObject, at: Long, copies: List<JItem>): List<Mark> {
        val wanted = ids(movie)
        return copies.filter { !it.played && !wanted.contradicts(it.ids) }.map { item ->
            Mark(item.id, at, TraktRefs.media(item)?.keys().orEmpty(), "ids")
        }
    }

    // ----- episodes ---------------------------------------------------------------------------------------------------

    /**
     * One series of the server against its show's episodes on Trakt: which Jellyfin episode each is ([watched]: Trakt's
     * episodes of the show by (season, number), their own ids in each; [episodes]: the series' Jellyfin episodes; [series]:
     * the Jellyfin series, its DisplayOrder and the ids that file the marks for the ledger).
     */
    class EpisodeMap(watched: Map<Pair<Int, Int>, Pair<JSONObject, Long>>, episodes: List<JItem>, val series: JItem) {
        private val trakt: Map<Pair<Int, Int>, TraktIds> = watched.mapValues { (_, value) -> ids(value.first) }
        private val byId = HashMap<Pair<String, String>, MutableList<JItem>>()
        private val places = HashMap<Pair<Int, Int>, MutableList<JItem>>()
        val agree: Int
        val disagree: Int
        /** The numbering surely agrees: the aired order, and the ids say so without an exception. */
        val numbering: Boolean

        init {
            for (episode in episodes.filter { it.type == JItem.Type.EPISODE }) {
                for (name in TraktIds.OUTSIDE) episode.ids.value(name)?.let { byId.getOrPut(name to it) { ArrayList() } += episode }
                val season = episode.season
                val number = episode.number
                if (season != null && number != null) places.getOrPut(season to number) { ArrayList() } += episode
            }
            var yes = 0
            var no = 0
            for ((place, wanted) in trakt) {
                val found = byIds(wanted)
                if (found.size != 1 || place.first == 0 || found[0].season == 0) continue
                if (found[0].season == place.first && found[0].number == place.second) yes++ else no++
            }
            agree = yes
            disagree = no
            numbering = TraktRefs.airedOrder(series) && agree > 0 && disagree == 0
        }

        /** The Jellyfin episodes that share an id with Trakt's, each once. */
        fun byIds(wanted: TraktIds): List<JItem> {
            val found = LinkedHashMap<UUID, JItem>()
            for (name in TraktIds.OUTSIDE) {
                val value = wanted.value(name) ?: continue
                byId[name to value]?.forEach { found[it.id] = it }
            }
            return found.values.toList()
        }

        /**
         * The Jellyfin episode for Trakt's, and "ids" or "numbers"; or none and why: "missing" (this series has no such
         * episode) or "ambiguous" (it may, but not surely). A double episode is taken only when Trakt has both halves watched.
         */
        fun find(season: Int, number: Int): Pair<JItem?, String> {
            val wanted = trakt[season to number] ?: TraktIds()
            val found = byIds(wanted)
            if (found.size == 1) return if (halvesMissing(found[0], season, number)) null to "ambiguous" else found[0] to "ids"
            if (found.size > 1) return null to "ambiguous"
            val candidates = places[season to number].orEmpty()
            if (!numbering || season == 0) return null to if (candidates.isNotEmpty() || !numbering) "ambiguous" else "missing"
            if (candidates.isEmpty()) return null to "missing"
            if (candidates.size > 1) return null to "ambiguous"
            val episode = candidates[0]
            if (wanted.contradicts(episode.ids) || halvesMissing(episode, season, number)) return null to "ambiguous"
            return episode to "numbers"
        }

        /** A double episode whose other halves Trakt does not have watched, from Trakt's season and number on. */
        fun halvesMissing(episode: JItem, season: Int, number: Int): Boolean {
            val start = episode.number ?: return false
            val end = episode.numberEnd ?: return false
            if (end <= start) return false
            return (1..(end - start)).any { step -> (season to number + step) !in trakt }
        }

        fun mark(episode: JItem, at: Long, how: String): Mark =
            Mark(episode.id, at, TraktRefs.media(episode, series)?.keys().orEmpty(), how)
    }

    /**
     * The marks for one show's episodes ([watched]) in every series copy of the server ([maps]): the marks, the counts
     * ("marked": episodes with a mark, "played": already watched in every copy that has them, "ambiguous", "missing") and
     * the places no copy matched, which wait for the server.
     */
    fun episodeMarks(watched: Map<Pair<Int, Int>, Pair<JSONObject, Long>>, maps: List<EpisodeMap>):
        Triple<List<Mark>, Map<String, Int>, List<Pair<Int, Int>>> {
        val marks = ArrayList<Mark>()
        val unmatched = ArrayList<Pair<Int, Int>>()
        val counts = linkedMapOf("marked" to 0, "played" to 0, "ambiguous" to 0, "missing" to 0)
        for ((place, play) in watched.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))) {
            val reasons = HashSet<String>()
            var matched = false
            var added = false
            for (map in maps) {
                val (episode, how) = map.find(place.first, place.second)
                if (episode == null) {
                    reasons += how
                    continue
                }
                matched = true
                if (!episode.played) {
                    marks += map.mark(episode, play.second, how)
                    added = true
                }
            }
            when {
                added -> counts["marked"] = counts.getValue("marked") + 1
                matched -> counts["played"] = counts.getValue("played") + 1
                else -> {
                    val reason = if ("ambiguous" in reasons) "ambiguous" else "missing"
                    counts[reason] = counts.getValue(reason) + 1
                    unmatched += place
                }
            }
        }
        return Triple(marks, counts, unmatched)
    }

    // ----- what waits for the server ----------------------------------------------------------------------------------

    /** Whether the last import left plays for the server to get: each look then looks again. */
    fun waits(snapshot: JSONObject?): Boolean {
        val waiting = snapshot?.optJSONObject("waiting") ?: return false
        return (waiting.optJSONArray("films")?.length() ?: 0) > 0 || (waiting.optJSONObject("shows")?.length() ?: 0) > 0
    }

    /** A show's plays that wait, as the snapshot keeps them (ids, numbers and dates, no titles), with its series' arrival then. */
    private fun waitingShow(show: JSONObject, arrival: String, watched: Map<Pair<Int, Int>, Pair<JSONObject, Long>>): JSONObject =
        JSONObject().put("show", JSONObject().put("ids", kept(show))).put("arrival", arrival).put("episodes", JSONArray().apply {
            for ((place, play) in watched.entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))) {
                put(JSONObject().put("episode", JSONObject().put("season", place.first).put("number", place.second)
                    .put("ids", kept(play.first))).put("when", play.second))
            }
        })

    /** What waits: the latest [WAITING_MOST] plays of films and of episodes. */
    private fun latest(films: List<JSONObject>, shows: Map<String, JSONObject>): JSONObject {
        val keptFilms = films.sortedByDescending { it.optLong("when") }.take(WAITING_MOST)
        val plays = shows.flatMap { (showId, entry) ->
            val episodes = entry.optJSONArray("episodes")
            (0 until (episodes?.length() ?: 0)).mapNotNull { episodes?.optJSONObject(it) }.map { it to showId }
        }.sortedByDescending { it.first.optLong("when") }.take(WAITING_MOST)
        val keptShows = LinkedHashMap<String, JSONObject>()
        for ((one, showId) in plays) {
            val entry = keptShows.getOrPut(showId) {
                val source = shows.getValue(showId)
                JSONObject().put("show", source.optJSONObject("show")).put("arrival", source.optString("arrival"))
                    .put("episodes", JSONArray())
            }
            entry.getJSONArray("episodes").put(one)
        }
        return JSONObject().put("films", JSONArray(keptFilms)).put("shows", JSONObject().apply { keptShows.forEach { (id, entry) -> put(id, entry) } })
    }

    // ----- one import -------------------------------------------------------------------------------------------------

    /**
     * One import, read only: the marks, the snapshot for the next one, and a [Tally].
     *
     * [lists]: Trakt's watched lists, null when Trakt did not move since the last import: then only what waits for the server
     * is looked at again; [seen]: the last import's snapshot ({"films": {key: epoch}, "episodes": {Trakt id: epoch},
     * "waiting": Trakt's plays the server lacked}), null the first time; [history]: Trakt's history of episodes, all of it for
     * null, else that episode's latest play; [ledger]: what Vesper sent or brought.
     */
    suspend fun plan(lists: TraktLists?, seen: JSONObject?, library: ImportLibrary, index: ImportIndex,
                     history: suspend (String?) -> JSONArray, ledger: Ledger): Triple<List<Mark>, JSONObject, Tally> {
        val tally = Tally()
        val first = seen == null
        val waiting = seen?.optJSONObject("waiting") ?: JSONObject()
        val marks = ArrayList<Mark>()
        // Films: watched on Trakt since the last import, and those that waited for the server
        val films = ArrayList<Pair<JSONObject, Long>>()
        if (lists != null) films += freshFilms(lists.movies, longs(seen?.optJSONObject("films")), ledger)
        val taken = films.map { traktId(it.first) }.toSet()
        each(waiting.optJSONArray("films")) { entry ->
            val movie = entry.optJSONObject("movie") ?: return@each
            val at = entry.optLong("when", 0L).takeIf { it > 0 } ?: return@each
            if (traktId(movie) !in taken) films += movie to at
        }
        val leftFilms = ArrayList<JSONObject>()
        for ((movie, at) in films) {
            val wanted = ids(movie)
            val copies = index.byIds(Kind.MOVIE, wanted)
            val items = if (copies.isEmpty()) emptyList() else library.items(copies)
            if (items.isEmpty()) {
                tally.films["absent"] = tally.films.getValue("absent") + 1
                leftFilms += JSONObject().put("movie", JSONObject().put("ids", kept(movie))).put("when", at)
                continue
            }
            val found = filmMarks(movie, at, items)
            when {
                found.isNotEmpty() -> {
                    tally.films["marked"] = tally.films.getValue("marked") + 1
                    tally.films["marks"] = tally.films.getValue("marks") + found.size
                    marks += found
                }
                items.all { wanted.contradicts(it.ids) } -> tally.films["ambiguous"] = tally.films.getValue("ambiguous") + 1
                else -> tally.films["played"] = tally.films.getValue("played") + 1
            }
        }
        // Episodes: by their shows, from Trakt's history
        val before = longs(seen?.optJSONObject("episodes"))
        val nextEpisodes = if (lists != null) episodesSnapshot(lists.episodes) else LinkedHashMap(before)
        val plays = JSONArray()
        if (lists != null && first) {
            val all = history(null)
            for (index2 in 0 until all.length()) plays.put(all.opt(index2))
        } else if (lists != null) {
            val new = freshEpisodes(lists.episodes, before, ledger)
            tally.later = maxOf(0, new.size - LOOKUPS)
            // Left for the next import: their snapshot stays as it was
            for ((id, _, _) in new.drop(LOOKUPS)) nextEpisodes[id] = before[id] ?: 0L
            for ((id, _, _) in new.take(LOOKUPS)) {
                val latest = history(id)
                if (latest.length() > 0) plays.put(latest.opt(0))
            }
        }
        val shows = byShow(plays)
        val leftShows = LinkedHashMap<String, JSONObject>()
        val waitingShows = waiting.optJSONObject("shows")
        waitingShows?.keys()?.forEach { showId ->
            val entry = waitingShows.optJSONObject(showId) ?: return@forEach
            val show = entry.optJSONObject("show") ?: JSONObject()
            val copies = index.byIds(Kind.SERIES, ids(show))
            if (showId !in shows && (copies.isEmpty() || index.newest(copies) == entry.optString("arrival"))) {
                // Nothing new of it on the server: it waits as it was
                leftShows[showId] = entry
                return@forEach
            }
            val watched = shows.getOrPut(showId) { ShowPlays(show) }.watched
            each(entry.optJSONArray("episodes")) { one ->
                val episode = one.optJSONObject("episode") ?: return@each
                if (!episode.has("season") || !episode.has("number")) return@each
                val at = one.optLong("when", 0L).takeIf { it > 0 } ?: return@each
                val place = episode.optInt("season") to episode.optInt("number")
                val known = watched[place]
                if (known == null || at > known.second) watched[place] = episode to at
            }
        }
        for ((showId, plays2) in shows) {
            val wanted = ids(plays2.show)
            val copies = index.byIds(Kind.SERIES, wanted)
            val items = if (copies.isEmpty()) emptyList() else library.items(copies)
            val series = items.filter { !wanted.contradicts(it.ids) }
            if (series.isEmpty()) {
                val reason = if (items.isNotEmpty()) "ambiguous" else "absent"
                tally.episodes[reason] = tally.episodes.getValue(reason) + plays2.watched.size
                // Not on the server (yet): its plays wait
                if (items.isEmpty()) leftShows[showId] = waitingShow(plays2.show, if (copies.isEmpty()) "" else index.newest(copies), plays2.watched)
                continue
            }
            val maps = series.map { item -> EpisodeMap(plays2.watched, library.episodes(item.id), item) }
            val (found, counts, unmatched) = episodeMarks(plays2.watched, maps)
            counts.forEach { (reason, count) -> tally.episodes[reason] = tally.episodes.getValue(reason) + count }
            tally.episodes["marks"] = tally.episodes.getValue("marks") + found.size
            marks += found
            if (unmatched.isNotEmpty()) {
                leftShows[showId] = waitingShow(plays2.show, index.newest(copies), unmatched.associateWith { plays2.watched.getValue(it) })
            }
        }
        val snapshot = JSONObject()
            .put("films", if (lists != null) filmsSnapshot(lists.movies).json() else (seen?.optJSONObject("films") ?: JSONObject()))
            .put("episodes", nextEpisodes.json())
            .put("waiting", latest(leftFilms, leftShows))
        return Triple(marks, snapshot, tally)
    }
}
