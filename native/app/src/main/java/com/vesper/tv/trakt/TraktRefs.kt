package com.vesper.tv.trakt

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.services.Ratings
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * The ids Trakt knows a title by, those that count (Kodyfin's trakt.ids_of and traktimport._id): TMDb and TVDb as digits
 * (none for 0), IMDb as "tt" and digits, and Trakt's own where Trakt gave it. A missing one, or one of another form, is null.
 */
data class TraktIds(val tmdb: String? = null, val imdb: String? = null, val tvdb: String? = null, val trakt: String? = null) {
    /** Whether an outside database's id is here (Trakt's own apart). */
    val any: Boolean get() = tmdb != null || imdb != null || tvdb != null

    fun value(name: String): String? = when (name) {
        "tmdb" -> tmdb
        "imdb" -> imdb
        "tvdb" -> tvdb
        "trakt" -> trakt
        else -> null
    }

    /** As Trakt's bodies carry them: TMDb's, TVDb's and Trakt's as numbers, IMDb's as text. */
    fun json(): JSONObject = JSONObject().apply {
        trakt?.let { put("trakt", it.toLong()) }
        tmdb?.let { put("tmdb", it.toLong()) }
        imdb?.let { put("imdb", it) }
        tvdb?.let { put("tvdb", it.toLong()) }
    }

    /** An id of the same database with another value: two different titles (Kodyfin's traktimport.contradicts). */
    fun contradicts(other: TraktIds): Boolean = OUTSIDE.any { name ->
        val mine = value(name)
        val theirs = other.value(name)
        mine != null && theirs != null && mine != theirs
    }

    /** The outside databases' alone, Trakt's own left out. */
    fun outside(): TraktIds = copy(trakt = null)

    override fun toString(): String = OUTSIDE.plus("trakt").mapNotNull { name -> value(name)?.let { "$name:$it" } }.joinToString(",")

    companion object {
        /** The outside databases, in the order an import matches them (Kodyfin's traktimport.IDS). */
        val OUTSIDE = listOf("tvdb", "tmdb", "imdb")

        /** One id as the matching compares them: TVDb's, TMDb's and Trakt's digits (none for 0), IMDb's "tt" and digits. */
        fun clean(name: String, raw: Any?): String? {
            val text = when (raw) {
                null, JSONObject.NULL -> return null
                is Number -> raw.toLong().toString()
                else -> raw.toString()
            }.trim().lowercase()
            if (name == "imdb") return text.takeIf { it.length > 2 && it.startsWith("tt") && it.substring(2).all(Char::isDigit) }
            if (text.isEmpty() || !text.all(Char::isDigit)) return null
            return text.toLongOrNull()?.takeIf { it > 0 }?.toString()
        }

        /** Trakt's own ids object ({"trakt": 16, "slug": "…", "imdb": "tt…", "tmdb": 603, "tvdb": null}). */
        fun ofTrakt(ids: JSONObject?): TraktIds {
            if (ids == null) return TraktIds()
            return TraktIds(clean("tmdb", ids.opt("tmdb")), clean("imdb", ids.opt("imdb")), clean("tvdb", ids.opt("tvdb")),
                clean("trakt", ids.opt("trakt")))
        }

        /** A Jellyfin item's ProviderIds, whatever their names' case ("Tmdb", "Imdb", "Tvdb"). */
        fun ofJellyfin(providerIds: Map<String, String?>?): TraktIds {
            if (providerIds.isNullOrEmpty()) return TraktIds()
            fun find(name: String) = providerIds.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
            return TraktIds(clean("tmdb", find("tmdb")), clean("imdb", find("imdb")), clean("tvdb", find("tvdb")))
        }
    }
}

/** A film or a show as Trakt is told it: its name, its year and its ids (Kodyfin's trakt._title). */
data class TraktTitle(val title: String, val year: Int?, val ids: TraktIds) {
    fun json(): JSONObject = JSONObject().put("title", title).apply { year?.let { put("year", it) } }.put("ids", ids.json())

    companion object {
        fun read(json: JSONObject?): TraktTitle? {
            if (json == null) return null
            val year = json.optInt("year", 0).takeIf { it > 0 }
            return TraktTitle(json.optString("title"), year, TraktIds.ofTrakt(json.optJSONObject("ids")))
        }
    }
}

/**
 * What Trakt knows a title by (Kodyfin's trakt.media): a film by its ids; an episode by its own ids, which Trakt is sent
 * instead of the numbers (they are exact whatever the order), else by its show's ids, season and number, which stand for it
 * only in a series numbered as it aired ([Episode.aired]); a show by its ids (a rating, a key).
 */
sealed class TraktRef {
    data class Movie(val movie: TraktTitle) : TraktRef()

    /** An episode; [numberEnd]: a double episode's last number (one file, S01E01-E02). */
    data class Episode(val show: TraktTitle, val season: Int, val number: Int, val ids: TraktIds? = null,
                       val aired: Boolean = false, val numberEnd: Int? = null) : TraktRef()

    data class Show(val show: TraktTitle) : TraktRef()

    /**
     * The names a title is filed under, one per id it has (Kodyfin's trakt.keys_of): "movie:tmdb:603", "movie:imdb:tt0133093";
     * an episode by its show's ids, season and number, "episode:tmdb:1396:1:2", then by its own, "ep:tvdb:349232" (Trakt's
     * watched episodes and its history name them so, whatever the numbering); a show "show:tmdb:1396". The first is the one
     * written; any of them finds it.
     */
    fun keys(): List<String> = when (this) {
        is Movie -> idKeys("movie", movie.ids, listOf("tmdb", "imdb", "tvdb"))
        is Show -> idKeys("show", show.ids, SHOW_ORDER)
        is Episode -> idKeys("episode", show.ids, SHOW_ORDER, ":$season:$number") + episodeKeys(ids)
    }

    /** As kept on the device (a play waiting for the history): Kodyfin's ref, {"movie": …} or {"show": …, "episode": …}. */
    fun json(): JSONObject = when (this) {
        is Movie -> JSONObject().put("movie", movie.json())
        is Show -> JSONObject().put("show", show.json())
        is Episode -> JSONObject().put("show", show.json()).put("episode", JSONObject().put("season", season).put("number", number).apply {
            ids?.let { put("ids", it.json()) }
            if (aired) put("aired", true)
            numberEnd?.let { put("number_end", it) }
        })
    }

    companion object {
        private val SHOW_ORDER = listOf("tmdb", "tvdb", "imdb")

        fun idKeys(prefix: String, ids: TraktIds, order: List<String>, suffix: String = ""): List<String> =
            order.mapNotNull { name -> ids.value(name)?.let { "$prefix:$name:$it$suffix" } }

        /** An episode by its own ids: "ep:tvdb:349232", "ep:tmdb:62085", "ep:imdb:tt0959621". */
        fun episodeKeys(ids: TraktIds?): List<String> = if (ids == null) emptyList() else idKeys("ep", ids, listOf("tvdb", "tmdb", "imdb"))

        fun read(json: JSONObject?): TraktRef? {
            if (json == null) return null
            json.optJSONObject("movie")?.let { movie -> return TraktTitle.read(movie)?.let(::Movie) }
            val show = TraktTitle.read(json.optJSONObject("show")) ?: return null
            val episode = json.optJSONObject("episode") ?: return Show(show)
            val season = episode.optInt("season", -1)
            val number = episode.optInt("number", -1)
            if (season < 0 || number < 0) return null
            val ids = episode.optJSONObject("ids")?.let(TraktIds::ofTrakt)?.takeIf { it.any }
            return Episode(show, season, number, ids, episode.optBoolean("aired", false),
                episode.optInt("number_end", 0).takeIf { it > number })
        }
    }
}

/**
 * A Jellyfin item as Trakt's side reads it (trakt/TraktJellyfin.kt): its kind, name, year and ids; an episode's series and
 * numbers (and a double episode's last); the household's mark and when it was last watched (epoch seconds); a series'
 * DisplayOrder; its length.
 */
data class JItem(
    val id: UUID,
    val type: Type,
    val name: String = "",
    val year: Int? = null,
    val ids: TraktIds = TraktIds(),
    val seriesId: UUID? = null,
    val season: Int? = null,
    val number: Int? = null,
    val numberEnd: Int? = null,
    val played: Boolean = false,
    val lastPlayed: Long? = null,
    val displayOrder: String? = null,
    val runtimeTicks: Long? = null,
) {
    enum class Type { MOVIE, SERIES, EPISODE, OTHER }
}

/** What Vesper tells Trakt and how it reads Trakt's answers (Kodyfin's trakt.py: media, the bodies, the dates). */
object TraktRefs {
    /** Jellyfin's DisplayOrder of a series numbered as it aired, as Trakt numbers it ("" is the default). */
    private val AIRED_ORDERS = setOf("", "aired")

    /** No me gusta, Me gusta and Me encanta out of 10, as Nuvio Arc sends its three thumbs (Kodyfin's RATINGS). */
    val RATINGS = mapOf(Ratings.DOWN to 3, Ratings.UP to 7, Ratings.LOVE to 10)

    /** The series is numbered in its aired order, as Trakt numbers it: its numbers can stand for an episode. */
    fun airedOrder(series: JItem?): Boolean = series?.displayOrder.orEmpty().trim().lowercase() in AIRED_ORDERS

    fun title(item: JItem, ids: TraktIds = item.ids.outside()): TraktTitle = TraktTitle(item.name, item.year, ids)

    /**
     * What Trakt knows a Jellyfin film or episode by (Kodyfin's trakt.media); null when Trakt could not know it surely: no ids,
     * or an episode without ids of its own in a series not in its aired order (absolute anime), or without numbers.
     */
    fun media(item: JItem, series: JItem? = null): TraktRef? {
        if (item.type == JItem.Type.MOVIE) {
            val ids = item.ids.outside()
            return if (ids.any) TraktRef.Movie(title(item, ids)) else null
        }
        if (item.type != JItem.Type.EPISODE || series == null) return null
        val ids = series.ids.outside()
        val season = item.season ?: return null
        val number = item.number ?: return null
        if (!ids.any) return null
        val own = item.ids.outside().takeIf { it.any }
        val aired = airedOrder(series)
        if (own == null && !aired) return null
        return TraktRef.Episode(title(series, ids), season, number, own, aired, item.numberEnd?.takeIf { it > number })
    }

    /** A rating's target: ("movies" or "shows", the title) of a Jellyfin film or series, or null without ids. */
    fun ratingTarget(item: JItem): Pair<String, TraktTitle>? {
        val ids = item.ids.outside()
        if (!ids.any) return null
        return when (item.type) {
            JItem.Type.MOVIE -> "movies" to title(item, ids)
            JItem.Type.SERIES -> "shows" to title(item, ids)
            else -> null
        }
    }

    // ----- the bodies ----------------------------------------------------------------------------------------------

    /**
     * A scrobble's body: the film, or the episode by its own ids (else its show and numbers, in a series in its aired order),
     * and the progress in percent, 0 to 100 with two decimals.
     */
    fun scrobbleBody(ref: TraktRef, progress: Double): JSONObject {
        val body = when (ref) {
            is TraktRef.Movie -> JSONObject().put("movie", ref.movie.json())
            is TraktRef.Episode -> if (ref.ids != null) JSONObject().put("episode", JSONObject().put("ids", ref.ids.json()))
                else JSONObject().put("show", ref.show.json()).put("episode", JSONObject().put("season", ref.season).put("number", ref.number))
            is TraktRef.Show -> JSONObject().put("show", ref.show.json())
        }
        return body.put("progress", Math.round(progress.coerceIn(0.0, 100.0) * 100) / 100.0)
    }

    /**
     * POST /sync/history for plays (a title and when it was watched, epoch seconds): films with their watched_at; an episode
     * by its own ids when it has them, else in its show by season and number (a series in its aired order); the second half of
     * a double episode by its number, in the aired order only (Kodyfin's trakt.history_body).
     */
    fun historyBody(plays: List<Pair<TraktRef, Long>>): JSONObject {
        val movies = JSONArray()
        val episodes = JSONArray()
        val shows = LinkedHashMap<String, Pair<JSONObject, LinkedHashMap<Int, JSONArray>>>()
        for ((ref, at) in plays) {
            when (ref) {
                is TraktRef.Movie -> movies.put(ref.movie.json().put("watched_at", stamp(at)))
                is TraktRef.Show -> Unit
                is TraktRef.Episode -> {
                    val last = ref.numberEnd ?: ref.number
                    val numbers = if (ref.ids != null) {
                        episodes.put(JSONObject().put("ids", ref.ids.json()).put("watched_at", stamp(at)))
                        if (ref.aired) (ref.number + 1..last).toList() else emptyList()
                    } else if (ref.aired) (ref.number..last).toList() else emptyList()
                    if (numbers.isEmpty()) continue
                    val key = TraktRef.Show(ref.show).keys().firstOrNull() ?: ref.show.toString()
                    val (_, seasons) = shows.getOrPut(key) { ref.show.json() to LinkedHashMap() }
                    val list = seasons.getOrPut(ref.season) { JSONArray() }
                    for (number in numbers) list.put(JSONObject().put("number", number).put("watched_at", stamp(at)))
                }
            }
        }
        val body = JSONObject()
        if (movies.length() > 0) body.put("movies", movies)
        if (episodes.length() > 0) body.put("episodes", episodes)
        if (shows.isNotEmpty()) body.put("shows", JSONArray().apply {
            for ((show, seasons) in shows.values) {
                put(show.put("seasons", JSONArray().apply {
                    for ((season, list) in seasons) put(JSONObject().put("number", season).put("episodes", list))
                }))
            }
        })
        return body
    }

    /**
     * POST /sync/ratings (with a rating of 1 to 10 and when it was given) or /sync/ratings/remove (without) for one film
     * ([kind] "movies") or show ("shows").
     */
    fun ratingBody(kind: String, title: TraktTitle, rating: Int? = null, ratedAt: Long? = null): JSONObject {
        val entry = title.json()
        if (rating != null) {
            entry.put("rating", rating)
            ratedAt?.let { entry.put("rated_at", stamp(it)) }
        }
        return JSONObject().put(kind, JSONArray().put(entry))
    }

    /**
     * POST /sync/history for a title of the household's services marked Ya la he visto on its card: a film, or a whole series
     * by its show (with no seasons: every episode of it, as Trakt documents it), by its TMDb id, with its name and year.
     */
    fun seenBody(kind: Kind, tmdb: Int, title: String, year: Int?, at: Long?): JSONObject {
        val entry = JSONObject().put("ids", JSONObject().put("tmdb", tmdb))
        if (title.isNotEmpty()) entry.put("title", title)
        year?.takeIf { it > 0 }?.let { entry.put("year", it) }
        at?.let { entry.put("watched_at", stamp(it)) }
        return JSONObject().put(if (kind == Kind.SERIES) "shows" else "movies", JSONArray().put(entry))
    }

    // ----- dates ---------------------------------------------------------------------------------------------------

    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'.000Z'").withZone(ZoneOffset.UTC)

    /** Epoch seconds as Trakt's dates: 2026-11-29T18:21:00.000Z. */
    fun stamp(epoch: Long): String = STAMP.format(Instant.ofEpochSecond(epoch))

    /** A date of Jellyfin's or Trakt's ("2026-11-29T18:21:00.0000000Z", "2026-11-29T18:21:00.000Z") as epoch seconds, or null. */
    fun epoch(value: String?): Long? {
        val text = value?.trim()?.takeIf { it.length >= 19 } ?: return null
        return runCatching { OffsetDateTime.parse(text).toEpochSecond() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(text.substring(0, 19)).toEpochSecond(ZoneOffset.UTC) }.getOrNull()
    }
}
