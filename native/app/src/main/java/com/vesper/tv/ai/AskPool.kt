package com.vesper.tv.ai

import com.vesper.tv.daily.OutsideCard
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.tmdb.TmdbRef
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max

/** A title the household watched, began or rated (or saved): for "como …", and so a service's title they saw stays out. */
data class KnownTitle(val name: String, val year: Int?, val kind: Kind, val genres: List<String>, val seen: Boolean) {
    val key: String get() = keyOf(name, year)
}

/**
 * What Buscar's AI row chooses from (Kodyfin's searchpool): the library's films and series never begun nor
 * rated as the daily pass last read them ([titles], the children's libraries' marked [kids]), the history
 * sent with a request ([history], the latest first, without what was rated No me gusta and without the
 * ratings) and the series under way ([watching]), what the household knows ([known]) and its taste
 * ([profile]). Made by the daily pass ([com.vesper.tv.daily.DailyKeeper]), never as Buscar opens: a request
 * reads it and sends at most [Ask.CANDIDATES] of it.
 */
class AskPool(
    val day: Long,
    val titles: List<LibraryTitle>,
    val kids: Set<UUID>,
    val history: List<AiEntry>,
    val watching: List<AiEntry>,
    val known: List<KnownTitle>,
    val profile: Map<String, Double>,
) {
    private val byKey: Map<String, LibraryTitle> = titles.associateBy { it.key }
    private val knownByKey: Map<String, KnownTitle> = known.associateBy { it.key }
    private val words: Map<String, List<String>> = titles.associate { it.key to Plain.of(nameOf(it)).split(' ') }

    /** Plain names to keys, the library's and what the household knows, for "como <title>". */
    val names: Map<String, String> by lazy {
        val found = HashMap<String, String>()
        known.forEach { found.putIfAbsent(Plain.of(it.name), it.key) }
        titles.forEach { found.putIfAbsent(Plain.of(nameOf(it)), it.key) }
        found
    }

    /** The keys of what the household began, finished or rated: never suggested, the services' titles neither. */
    val seen: Set<String> by lazy { known.filter { it.seen }.mapTo(HashSet()) { it.key } }

    fun wish(request: String, year: Int): Wish = Wishes.read(request, names, year)

    /** The kind and genres of the title a wish names after "como": the library's or one the household knows. */
    private fun liked(wish: Wish): Pair<Kind, List<String>>? = wish.like?.let { key ->
        byKey[key]?.let { it.kind to it.genres } ?: knownByKey[key]?.let { it.kind to it.genres }
    }

    /** The genres a wish counts, by weight: its own 1, the liked title's 0.8. */
    fun wanted(wish: Wish): Map<String, Double> {
        val wanted = LinkedHashMap<String, Double>()
        wish.genres.forEach { wanted[it] = 1.0 }
        liked(wish)?.second?.forEach { wanted[it] = max(wanted[it] ?: 0.0, LIKED) }
        return wanted
    }

    /** The kinds a wish takes: a liked title's kind when it names neither. */
    fun kinds(wish: Wish): Set<Kind> = liked(wish)?.first?.takeIf { wish.kinds.size == 2 }?.let { setOf(it) } ?: wish.kinds

    /**
     * The titles to send for a wish, the likeliest first (Kodyfin's Pool.candidates): of its kinds, years and
     * length, sharing its genres (or the liked title's) when it names any, ranked by how many they share, a
     * name its words make, their rating, the household's taste and how new they are; varied by genre when it
     * names none. The children's libraries only when it asks for children, or when nothing else fits; none of
     * [exclude] (the keys on show: Más ideas).
     */
    fun candidates(wish: Wish, year: Int, count: Int = Ask.CANDIDATES, exclude: Set<String> = emptySet()): List<LibraryTitle> {
        val wanted = wanted(wish)
        val kinds = kinds(wish)
        var scored = scored(wish, wanted, kinds, wish.kids, exclude, year)
        if (scored.isEmpty() && !wish.kids) scored = scored(wish, wanted, kinds, true, exclude, year)
        if (wanted.isNotEmpty()) return scored.take(count).map { it.second }
        return varied(scored.map { it.second }, count, max(PER_GENRE, count / 8), if (kinds.size == 2) SERIES_SHARE else 0.0)
    }

    private fun scored(wish: Wish, wanted: Map<String, Double>, kinds: Set<Kind>, withKids: Boolean, exclude: Set<String>,
                       year: Int): List<Pair<Double, LibraryTitle>> {
        val out = ArrayList<Pair<Double, LibraryTitle>>()
        for (title in titles) {
            val key = title.key
            if (key == wish.like || key in exclude || title.kind !in kinds || (!withKids && title.id in kids)) continue
            if (wish.years != null && (title.year == null || title.year !in wish.years)) continue
            if (!lasts(title, wish)) continue
            val (overlap, tier) = Ask.overlap(title.kind, title.genres, wanted)
            if (wanted.isNotEmpty() && overlap == 0.0) continue
            if (wish.genres.isNotEmpty() && title.genres.none { it in Ask.must(title.kind, wish.genres) }) continue
            val named = wish.words.isNotEmpty() && words[key].orEmpty().any { word -> wish.words.any { word.startsWith(it) } }
            out += (1.5 * overlap + Ask.baseScore(title.rating, title.year, title.genres, profile, year) +
                (if (named) NAMED else 0.0) - tier) to title
        }
        return out.sortedWith(compareByDescending<Pair<Double, LibraryTitle>> { it.first }.thenBy { it.second.key })
    }

    /** [count] of [scored], at most [perGenre] led by one genre and a [seriesShare] of series when there are (Kodyfin's varied). */
    private fun varied(scored: List<LibraryTitle>, count: Int, perGenre: Int, seriesShare: Double): List<LibraryTitle> =
        Taste.varied(scored, count, profile, perGenre, seriesShare)

    companion object {
        /** A liked title's genres count this much of a genre the request names. */
        const val LIKED = .8
        /** What a title a request's words name gains (Kodyfin's 2.5). */
        const val NAMED = 2.5
        const val PER_GENRE = 8
        const val SERIES_SHARE = .3
        /** "Cortito": a film of this many minutes at most, a series' episode of this many (Kodyfin's reasons.SHORT_FILM, SHORT_EPISODE). */
        const val SHORT_FILM = 100
        const val SHORT_EPISODE = 30
        /** A length asks for an evening's film, not a short subject. */
        const val SHORT_SUBJECT = 40
        /** "Una peli larga": a film of this many minutes or more. */
        const val LONG_FILM = 120
        const val VERSION = 1

        private val YEAR_IN_NAME = Regex("\\s*\\((?:19|20)\\d\\d\\)\\s*$")

        fun nameOf(title: LibraryTitle): String = YEAR_IN_NAME.replace(title.name, "").trim()

        /** Whether a wish sets a length for a title of [kind]: a long one ("una serie larga") none of a series' episodes. */
        fun timed(wish: Wish, kind: Kind): Boolean =
            wish.short || wish.minutes != null || wish.least != null || (wish.long && kind != Kind.SERIES)

        /**
         * Whether a title runs as a wish asks: any length when it sets none ([timed]); else its runtime known, a film or
         * an episode no longer than the shorter of what was said ("cortito": [SHORT_FILM], [SHORT_EPISODE]), and a
         * film no short subject when a most was said (Kodyfin's Pool.short_only); no shorter than a least said, and a
         * long film ("una peli larga") of [LONG_FILM] or more.
         */
        fun lasts(title: LibraryTitle, wish: Wish): Boolean {
            if (!timed(wish, title.kind)) return true
            val minutes = title.minutes ?: return false
            val film = title.kind != Kind.SERIES
            if (wish.short || wish.minutes != null) {
                val limit = listOfNotNull(if (wish.short) (if (film) SHORT_FILM else SHORT_EPISODE) else null, wish.minutes).min()
                if (film && wish.minutes != null && minutes < SHORT_SUBJECT) return false
                if (minutes > limit) return false
            }
            val floor = listOfNotNull(wish.least, if (wish.long && film) LONG_FILM else null).maxOrNull() ?: return true
            return minutes >= floor
        }

        /**
         * The pool from the daily pass's reads: the library's [library] (never played, well rated), the
         * [kids]' libraries' ids, the [history], and the films and episodes played and begun ([plays]), for
         * the series under way.
         */
        fun of(day: Long, history: History, library: List<LibraryTitle>, kids: Set<UUID>, plays: List<LibraryTitle>): AskPool {
            val seen = HashSet<String>(history.started)
            seen += history.finished.keys
            seen += history.said.filterValues { it != Said.SAVED }.keys
            val taken = HashSet<String>()
            val titles = library.filter {
                (it.kind == Kind.MOVIE || it.kind == Kind.SERIES) && !it.begun && it.likes == null && it.key !in seen &&
                    it.genres.isNotEmpty() && taken.add(it.key)
            }
            val sample = Taste.sample(history, Ask.HISTORY, HISTORY_RATED).filter { it.said != Said.DOWN }.map { it.copy(said = null) }
            // The series under way: begun, not all watched, never disliked, the one played last first
            val latest = HashMap<UUID, Long>()
            for (play in plays) {
                val series = play.seriesId ?: continue
                latest[series] = max(latest[series] ?: 0L, play.lastPlayed ?: 0L)
            }
            val watching = history.titles.values.filter {
                it.kind == Kind.SERIES && !it.played && it.key in history.started && history.said[it.key] != Said.DOWN
            }.sortedByDescending { latest[it.id] ?: it.lastPlayed ?: 0L }.take(Ask.WATCHING).map { AiEntry.of(it) }
            val known = history.titles.values.filter { it.kind == Kind.MOVIE || it.kind == Kind.SERIES }
                .map { KnownTitle(nameOf(it), it.year, it.kind, it.genres, it.key in seen) }
            return AskPool(day, titles, titles.filter { it.id in kids }.mapTo(HashSet()) { it.id }, sample, watching, known,
                Taste.profile(history))
        }

        /** The rated titles sure to be among the history sent. */
        const val HISTORY_RATED = 10

        // ----- the file -----

        private fun kindOf(text: String) = if (text == "s") Kind.SERIES else Kind.MOVIE
        private fun letter(kind: Kind) = if (kind == Kind.SERIES) "s" else "m"
        private fun strings(list: List<String>) = JSONArray().apply { list.forEach { put(it) } }
        private fun stringsOf(array: JSONArray?): List<String> = (0 until (array?.length() ?: 0)).mapNotNull { array!!.optString(it).ifEmpty { null } }
        private fun intOrNull(array: JSONArray, index: Int): Int? = if (array.isNull(index)) null else array.optInt(index)

        private fun entryJson(entry: AiEntry) = JSONArray().put(entry.name).put(entry.year ?: JSONObject.NULL).put(letter(entry.kind))
            .put(strings(entry.genres))

        private fun entryOf(array: JSONArray): AiEntry {
            val name = array.getString(0)
            val year = intOrNull(array, 1)
            return AiEntry(keyOf(name, year), name, year, kindOf(array.getString(2)), stringsOf(array.optJSONArray(3)))
        }

        /** The pool as the app keeps it: compact arrays, read again in a moment on the TV. */
        fun write(pool: AskPool): String = JSONObject()
            .put("version", VERSION)
            .put("day", pool.day)
            .put("titles", JSONArray().apply {
                pool.titles.forEach { title ->
                    put(JSONArray().put(title.id.toString()).put(letter(title.kind)).put(title.name).put(title.year ?: JSONObject.NULL)
                        .put(title.rating?.toDouble() ?: JSONObject.NULL).put(strings(title.genres)).put(title.minutes ?: JSONObject.NULL)
                        .put(if (title.id in pool.kids) 1 else 0))
                }
            })
            .put("history", JSONArray().apply { pool.history.forEach { put(entryJson(it)) } })
            .put("watching", JSONArray().apply { pool.watching.forEach { put(entryJson(it)) } })
            .put("known", JSONArray().apply {
                pool.known.forEach { put(JSONArray().put(it.name).put(it.year ?: JSONObject.NULL).put(letter(it.kind)).put(strings(it.genres)).put(if (it.seen) 1 else 0)) }
            })
            .put("profile", JSONObject().apply { pool.profile.forEach { (genre, weight) -> put(genre, weight) } })
            .toString()

        /** The pool written by [write]; null when the file is of another layout or broken. */
        fun read(text: String): AskPool? = try {
            val json = JSONObject(text)
            if (json.optInt("version") != VERSION) null else {
                val titles = ArrayList<LibraryTitle>()
                val kids = HashSet<UUID>()
                val rows = json.getJSONArray("titles")
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONArray(index)
                    val id = UUID.fromString(row.getString(0))
                    titles += LibraryTitle(id, kindOf(row.getString(1)), row.getString(2), intOrNull(row, 3),
                        if (row.isNull(4)) null else row.getDouble(4).toFloat(), stringsOf(row.optJSONArray(5)),
                        minutes = intOrNull(row, 6))
                    if (row.optInt(7) == 1) kids += id
                }
                val history = json.getJSONArray("history").let { array -> (0 until array.length()).map { entryOf(array.getJSONArray(it)) } }
                val watching = json.getJSONArray("watching").let { array -> (0 until array.length()).map { entryOf(array.getJSONArray(it)) } }
                val known = json.getJSONArray("known").let { array ->
                    (0 until array.length()).map { index ->
                        val row = array.getJSONArray(index)
                        KnownTitle(row.getString(0), intOrNull(row, 1), kindOf(row.getString(2)), stringsOf(row.optJSONArray(3)), row.optInt(4) == 1)
                    }
                }
                val weights = json.getJSONObject("profile")
                val profile = weights.keys().asSequence().associateWith { weights.getDouble(it) }
                AskPool(json.getLong("day"), titles, kids, history, watching, known, profile)
            }
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        // ----- the household's services' titles -----

        /**
         * The titles of the household's services to send with a request (the daily rows' cards, [cards]: Top 10's,
         * Porque viste's, Termina la saga's and the themed rows' candidates, of the services theirs now): of the
         * wish's kinds and years, sharing its genres when it names any (a series by what TMDb files it under),
         * none the library has ([inLibrary]), the household saw ([seen]) or is on show ([exclude]), the best
         * matched and rated first, [count] at most. None a length is set for ([timed]): only the library's runtimes
         * are known.
         */
        fun theirs(cards: List<OutsideCard>, wish: Wish, wanted: Map<String, Double>, kinds: Set<Kind>, seen: Set<String>,
                   inLibrary: (TmdbRef) -> Boolean, exclude: Set<TmdbRef>, year: Int, count: Int = Ask.THEIRS_SENT): List<OutsideCard> {
            val taken = HashSet<TmdbRef>()
            val scored = ArrayList<Pair<Double, OutsideCard>>()
            for (card in cards) {
                if (!taken.add(card.ref) || card.ref in exclude || card.ref.kind !in kinds || inLibrary(card.ref)) continue
                if (timed(wish, card.ref.kind)) continue
                if (keyOf(card.name, card.year) in seen) continue
                if (wish.years != null && (card.year == null || card.year !in wish.years)) continue
                val genres = Genres.distinct(card.genres)
                val (overlap, tier) = Ask.overlap(card.ref.kind, genres, wanted)
                if (wanted.isNotEmpty() && overlap == 0.0) continue
                if (wish.genres.isNotEmpty() && genres.none { it in Ask.must(card.ref.kind, wish.genres) }) continue
                scored += (1.5 * overlap + Ask.baseScore(card.rating, card.year, genres, emptyMap(), year) - tier) to card
            }
            return scored.sortedWith(compareByDescending<Pair<Double, OutsideCard>> { it.first }.thenBy { it.second.name })
                .take(count).map { it.second }
        }
    }
}
