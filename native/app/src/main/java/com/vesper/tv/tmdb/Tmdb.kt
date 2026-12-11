package com.vesper.tv.tmdb

import com.vesper.tv.Out
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.PlotText
import com.vesper.tv.services.Services
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A film or a series on TMDb, by its TMDb id. */
data class TmdbRef(val kind: Kind, val id: Int)

/** This week's trending titles in TMDb's order, and how many pages TMDb has of them. */
data class Trending(val refs: List<TmdbRef>, val pages: Int)

/** A film or series TMDb's search found (Buscar): its name, year, poster (its path) and how popular it is. */
data class Found(val ref: TmdbRef, val name: String, val year: Int?, val poster: String?, val popularity: Double,
                 val votes: Int = 0, val original: String = "")

/** A TMDb collection as a saga row needs it: its name and its films' TMDb ids with their release dates, in order. */
data class TmdbCollection(val name: String, val parts: List<Pair<String, String>>)

/**
 * A title in someone's career on TMDb: its name, its date ("2017-11-24", "" when unknown), poster, the part
 * they play (none for a job behind the camera), how popular it is, its plot as TMDb has it in Spanish, its
 * genres' ids and, for a series, in how many episodes they took part.
 */
data class CareerCredit(val ref: TmdbRef, val name: String, val date: String, val poster: String?, val role: String?,
                        val popularity: Double, val overview: String, val genres: List<Int> = emptyList(),
                        val adult: Boolean = false, val episodes: Int? = null)

/** A page of discover's answer: its titles' ids, and how many pages there are. */
data class Discovered(val ids: List<Int>, val pages: Int)

/**
 * A title of discover's answer as a grid's card needs it (the free titles of the household's services): its name and
 * year, poster, genres' ids, original language, TMDb's rating with its votes, and how popular it is.
 */
data class DiscoveredTitle(val ref: TmdbRef, val name: String, val year: Int?, val poster: String?, val genres: List<Int>,
                           val language: String, val rating: Float?, val votes: Int, val popularity: Double,
                           val adult: Boolean = false)

/**
 * A title's details for its sheet and Mi lista's hero: its genres' names, length, plot, a trailer on YouTube
 * (its video key), its backdrop's path and TMDb's rating (0 to 10, none without votes); for a card of
 * Inicio's rows, its name, poster, year, how many voted, whether it is for adults and a series' seasons.
 */
data class TitleDetails(val genres: List<String>, val minutes: Int?, val overview: String, val trailer: String?,
                        val backdrop: String? = null, val rating: Float? = null, val name: String = "",
                        val poster: String? = null, val year: Int? = null, val votes: Int = 0, val adult: Boolean = false,
                        val seasons: Int? = null)

/** A title's details with where it is in Spain (watch/providers appended): Mi lista's daily look. */
data class DetailsAndOffers(val details: TitleDetails, val offers: List<Pair<String, Int>>)

/** An episode of a series by its numbers, with its air date as TMDb writes it ("2027-01-16", "" for none). */
data class EpisodeDate(val season: Int, val episode: Int, val date: String)

/** An episode of a season's page: its number, its air date ("" for none) and its plot in the language asked ("" for none). */
data class SeasonEpisode(val number: Int, val date: String, val overview: String)

/**
 * What TMDb says comes next of a series (Próximamente): its status ("Returning Series", "Ended"...), the
 * next episode to air and the last one aired, and its seasons' numbers with their air dates.
 */
data class SeriesNext(val status: String, val next: EpisodeDate?, val last: EpisodeDate?, val seasons: List<Pair<Int, String>>)

/**
 * A film's release in a country as TMDb lists it (movie/{id}/release_dates): its day ("2027-01-16"), its type (1 premiere,
 * 2 limited, 3 theatrical, 4 digital, 5 physical, 6 TV) and its note ("Netflix", "Amazon Prime Video", often "").
 */
data class FilmRelease(val date: String, val type: Int, val note: String)

/** TMDb's answers as Vesper reads them (the fields native/tools/check_routes.py checks). Pure. */
object TmdbRead {
    /** The collection a film belongs to (belongs_to_collection.id), "" for none; null when unreadable. */
    fun movieCollection(body: String): String? = try {
        val data = JSONObject(body)
        data.optJSONObject("belongs_to_collection")?.optInt("id", 0)?.takeIf { it > 0 }?.toString() ?: ""
    } catch (_: JSONException) {
        null
    }

    /**
     * A collection's name as TMDb gives it in Spanish ("Dune - Colección") and its films, those with a
     * release date first in date order, the rest (not announced yet) after.
     */
    fun collection(body: String): TmdbCollection? = try {
        val data = JSONObject(body)
        val parts = data.optJSONArray("parts")
        val films = (0 until (parts?.length() ?: 0)).mapNotNull { position ->
            val part = parts!!.optJSONObject(position) ?: return@mapNotNull null
            val id = part.optInt("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            id.toString() to part.optString("release_date").trim()
        }.sortedWith(compareBy({ it.second.isEmpty() }, { it.second }))
        TmdbCollection(data.optString("name").trim(), films)
    } catch (_: JSONException) {
        null
    }

    /**
     * Someone's films and series: the parts they play, or with [jobs] the films and series where they did one
     * of those jobs (Director, Screenplay...), as combined_credits lists them (a title once per part or job).
     */
    fun personCredits(body: String, jobs: Set<String>?): List<CareerCredit>? = try {
        val data = JSONObject(body)
        val list = if (jobs != null) data.optJSONArray("crew") else data.optJSONArray("cast")
        (0 until (list?.length() ?: 0)).mapNotNull { position ->
            val credit = list!!.optJSONObject(position) ?: return@mapNotNull null
            if (jobs != null && credit.optString("job") !in jobs) return@mapNotNull null
            val kind = when (credit.optString("media_type")) {
                "movie" -> Kind.MOVIE
                "tv" -> Kind.SERIES
                else -> return@mapNotNull null
            }
            val id = credit.optInt("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            val name = (if (kind == Kind.MOVIE) credit.optString("title") else credit.optString("name")).trim()
            if (name.isEmpty()) return@mapNotNull null
            val genres = credit.optJSONArray("genre_ids")?.let { ids -> (0 until ids.length()).map { ids.optInt(it) } }.orEmpty()
            CareerCredit(TmdbRef(kind, id), name,
                (if (kind == Kind.MOVIE) credit.optString("release_date") else credit.optString("first_air_date")).trim(),
                credit.optString("poster_path").takeIf { it.startsWith("/") },
                (if (jobs != null) null else credit.optString("character").trim()).takeIf { !it.isNullOrEmpty() },
                credit.optDouble("popularity", 0.0), PlotText.plain(credit.optString("overview")), genres, credit.optBoolean("adult"),
                credit.optInt("episode_count", 0).takeIf { kind == Kind.SERIES && it > 0 })
        }
    } catch (_: JSONException) {
        null
    }

    /** A page of discover's answer: its titles' ids and the number of pages. */
    fun discover(body: String): Discovered? = try {
        val data = JSONObject(body)
        val results = data.getJSONArray("results")
        Discovered((0 until results.length()).mapNotNull { results.optJSONObject(it)?.optInt("id", 0)?.takeIf { id -> id > 0 } },
            data.optInt("total_pages", 1).coerceAtLeast(1))
    } catch (_: JSONException) {
        null
    }

    /** A page of discover's answer with each title's card ([DiscoveredTitle]) and the number of pages. */
    fun discoverTitles(body: String, kind: Kind): Pair<List<DiscoveredTitle>, Int>? = try {
        val data = JSONObject(body)
        val results = data.getJSONArray("results")
        (0 until results.length()).mapNotNull { position ->
            val result = results.optJSONObject(position) ?: return@mapNotNull null
            val id = result.optInt("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            val name = result.text(if (kind == Kind.MOVIE) "title" else "name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val date = result.text(if (kind == Kind.MOVIE) "release_date" else "first_air_date")
            val votes = result.optInt("vote_count", 0)
            DiscoveredTitle(TmdbRef(kind, id), name, date.take(4).toIntOrNull(), result.text("poster_path").takeIf { it.startsWith("/") },
                result.optJSONArray("genre_ids")?.let { ids -> (0 until ids.length()).map { ids.optInt(it) }.filter { it > 0 } }.orEmpty(),
                result.text("original_language"), result.optDouble("vote_average", 0.0).takeIf { it > 0 && votes > 0 }?.toFloat(),
                votes, result.optDouble("popularity", 0.0), result.optBoolean("adult"))
        } to data.optInt("total_pages", 1).coerceAtLeast(1)
    } catch (_: JSONException) {
        null
    }

    /** Where a title is in [region]: each offer's kind (flatrate, free, ads, rent, buy) and provider, in that order. */
    fun watchOffers(body: String, region: String): List<Pair<String, Int>>? = try {
        offersIn(JSONObject(body), region)
    } catch (_: JSONException) {
        null
    }

    private fun offersIn(data: JSONObject, region: String): List<Pair<String, Int>> {
        val country = data.optJSONObject("results")?.optJSONObject(region)
        return listOf("flatrate", "free", "ads", "rent", "buy").flatMap { kind ->
            val offers = country?.optJSONArray(kind)
            (0 until (offers?.length() ?: 0)).mapNotNull { position ->
                offers!!.optJSONObject(position)?.optInt("provider_id", 0)?.takeIf { it > 0 }?.let { kind to it }
            }
        }
    }

    /** A title's details with its offers in [region], appended as "watch/providers". */
    fun detailsAndOffers(body: String, region: String): DetailsAndOffers? = try {
        val data = JSONObject(body)
        details(body)?.let { found -> DetailsAndOffers(found, data.optJSONObject("watch/providers")?.let { offersIn(it, region) }.orEmpty()) }
    } catch (_: JSONException) {
        null
    }

    /** A title's details with its videos: a trailer in Spanish first, then in English, on YouTube. */
    fun details(body: String): TitleDetails? = try {
        val data = JSONObject(body)
        val genres = data.optJSONArray("genres")?.let { list ->
            (0 until list.length()).mapNotNull { list.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty) }
        }.orEmpty()
        val minutes = data.optInt("runtime", 0).takeIf { it > 0 }
            ?: data.optJSONArray("episode_run_time")?.optInt(0, 0)?.takeIf { it > 0 }
        val videos = data.optJSONObject("videos")?.optJSONArray("results")
        val trailers = (0 until (videos?.length() ?: 0)).mapNotNull { videos!!.optJSONObject(it) }
            .filter { it.optString("site") == "YouTube" && it.optString("type") == "Trailer" && it.optString("key").isNotEmpty() }
        val trailer = (trailers.firstOrNull { it.optString("iso_639_1") == "es" } ?: trailers.firstOrNull())?.optString("key")
        val votes = data.optInt("vote_count", 0)
        val rating = data.optDouble("vote_average", 0.0).takeIf { it > 0 && votes > 0 }?.toFloat()
        // A film has a title and a release date, a series a name and its first air date
        val date = data.text("release_date").ifEmpty { data.text("first_air_date") }
        TitleDetails(genres, minutes, PlotText.plain(data.optString("overview")), trailer,
            data.optString("backdrop_path").takeIf { it.startsWith("/") }, rating,
            name = data.text("title").ifEmpty { data.text("name") }, poster = data.text("poster_path").takeIf { it.startsWith("/") },
            year = date.take(4).toIntOrNull(), votes = votes, adult = data.optBoolean("adult"),
            seasons = data.optInt("number_of_seasons", 0).takeIf { it > 0 })
    } catch (_: JSONException) {
        null
    }

    /**
     * A film's or a series' videos (movie/{id}/videos, tv/{id}/videos): each one's key, site, kind, language, country,
     * whether it is the studio's own, its height and when it came out; null when unreadable.
     */
    fun videos(body: String): List<com.vesper.tv.trailer.TmdbVideo>? = try {
        val results = JSONObject(body).getJSONArray("results")
        (0 until results.length()).mapNotNull { position ->
            val video = results.optJSONObject(position) ?: return@mapNotNull null
            val key = video.text("key").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            com.vesper.tv.trailer.TmdbVideo(key, video.text("site"), video.text("type"),
                video.text("iso_639_1").lowercase().takeIf { it.isNotEmpty() },
                video.text("iso_3166_1").uppercase().takeIf { it.isNotEmpty() }, video.optBoolean("official"),
                video.optInt("size", 0), video.text("published_at"), video.text("name"))
        }
    } catch (_: JSONException) {
        null
    }

    /** A series' next episode, its last and its seasons (tv/{id}); null when unreadable. */
    fun seriesNext(body: String): SeriesNext? = try {
        val data = JSONObject(body)
        val seasons = data.optJSONArray("seasons")?.let { list ->
            (0 until list.length()).mapNotNull { list.optJSONObject(it) }.mapNotNull { season ->
                season.optInt("season_number", -1).takeIf { it >= 0 }?.let { it to season.text("air_date") }
            }
        }.orEmpty()
        SeriesNext(data.text("status"), episodeOf(data.optJSONObject("next_episode_to_air")),
            episodeOf(data.optJSONObject("last_episode_to_air")), seasons)
    } catch (_: JSONException) {
        null
    }

    private fun episodeOf(data: JSONObject?): EpisodeDate? {
        data ?: return null
        val season = data.optInt("season_number", -1)
        val episode = data.optInt("episode_number", 0)
        return if (season < 0 || episode <= 0) null else EpisodeDate(season, episode, data.text("air_date"))
    }

    /**
     * A film's releases in [region] (movie/{id}/release_dates: results.iso_3166_1, and each of its release_dates' day, type
     * and note), by day; null when unreadable.
     */
    fun releaseDates(body: String, region: String): List<FilmRelease>? = try {
        val results = JSONObject(body).optJSONArray("results") ?: JSONArray()
        (0 until results.length()).mapNotNull { results.optJSONObject(it) }.filter { it.text("iso_3166_1") == region }
            .flatMap { country ->
                val dates = country.optJSONArray("release_dates") ?: JSONArray()
                (0 until dates.length()).mapNotNull { dates.optJSONObject(it) }.mapNotNull { release ->
                    release.text("release_date").take(10).takeIf { it.length == 10 }
                        ?.let { FilmRelease(it, release.optInt("type", 0), release.text("note")) }
                }
            }.sortedBy { it.date }
    } catch (_: JSONException) {
        null
    }

    /** A season's episodes (episodes.episode_number, air_date and overview), as TMDb numbers them; null when unreadable. */
    fun seasonEpisodes(body: String): List<SeasonEpisode>? = try {
        val episodes = JSONObject(body).optJSONArray("episodes")
        (0 until (episodes?.length() ?: 0)).mapNotNull { at ->
            val episode = episodes!!.optJSONObject(at) ?: return@mapNotNull null
            val number = episode.optInt("episode_number", 0)
            if (number <= 0) null else SeasonEpisode(number, episode.text("air_date"), PlotText.plain(episode.text("overview")))
        }
    } catch (_: JSONException) {
        null
    }

    /** A film's or a series' plot (overview), "" for none; null when unreadable. */
    fun overview(body: String): String? = try {
        PlotText.plain(JSONObject(body).text("overview"))
    } catch (_: JSONException) {
        null
    }

    /** A string field, "" when missing or null (org.json's optString gives "null" for a JSON null). */
    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key).trim()

    /** TMDb's list of providers in a country: each one's logo path, by its id. */
    fun providers(body: String): Map<Int, String>? = try {
        val results = JSONObject(body).getJSONArray("results")
        (0 until results.length()).mapNotNull { position ->
            val provider = results.optJSONObject(position) ?: return@mapNotNull null
            val id = provider.optInt("provider_id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            provider.optString("logo_path").takeIf { it.startsWith("/") }?.let { id to it }
        }.toMap()
    } catch (_: JSONException) {
        null
    }

    /** A page of trending/all: its films and series (people left out) and the number of pages. */
    fun trending(body: String): Trending? = try {
        val data = JSONObject(body)
        val results = data.getJSONArray("results")
        val refs = (0 until results.length()).mapNotNull { position ->
            val result = results.optJSONObject(position) ?: return@mapNotNull null
            val id = result.optInt("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            when (result.optString("media_type")) {
                "movie" -> TmdbRef(Kind.MOVIE, id)
                "tv" -> TmdbRef(Kind.SERIES, id)
                else -> null
            }
        }
        Trending(refs, data.optInt("total_pages", 1).coerceAtLeast(1))
    } catch (_: JSONException) {
        null
    }

    /**
     * TMDb's recommendations for a film or a series, in its order: titles of the same [kind] (adult ones
     * left out), with their names, years, posters and how popular they are.
     */
    fun recommendations(body: String, kind: Kind): List<Found>? = try {
        val results = JSONObject(body).getJSONArray("results")
        (0 until results.length()).mapNotNull { position ->
            val result = results.optJSONObject(position) ?: return@mapNotNull null
            val id = result.optInt("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            if (result.optBoolean("adult")) return@mapNotNull null
            val name = result.text(if (kind == Kind.MOVIE) "title" else "name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val date = result.text(if (kind == Kind.MOVIE) "release_date" else "first_air_date")
            Found(TmdbRef(kind, id), name, date.take(4).toIntOrNull(), result.text("poster_path").takeIf { it.startsWith("/") },
                result.optDouble("popularity", 0.0))
        }
    } catch (_: JSONException) {
        null
    }

    /** search/multi's films and series in its order (people and adult titles left out). */
    fun search(body: String): List<Found>? = try {
        val results = JSONObject(body).getJSONArray("results")
        (0 until results.length()).mapNotNull { position ->
            val result = results.optJSONObject(position) ?: return@mapNotNull null
            val kind = when (result.optString("media_type")) {
                "movie" -> Kind.MOVIE
                "tv" -> Kind.SERIES
                else -> return@mapNotNull null
            }
            val id = result.optInt("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            if (result.optBoolean("adult")) return@mapNotNull null
            val name = result.text(if (kind == Kind.MOVIE) "title" else "name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val date = result.text(if (kind == Kind.MOVIE) "release_date" else "first_air_date")
            // Its votes and original name tell Buscar's AI row a title TMDb knows well from a request's words
            Found(TmdbRef(kind, id), name, date.take(4).toIntOrNull(), result.text("poster_path").takeIf { it.startsWith("/") },
                result.optDouble("popularity", 0.0), result.optInt("vote_count", 0),
                result.text(if (kind == Kind.MOVIE) "original_title" else "original_name"))
        }
    } catch (_: JSONException) {
        null
    }
}

/**
 * TMDb with the household's own key (Kodyfin's kodyfin.tmdb): a v3 API key goes as api_key, a v4 read
 * token as a bearer header. Reads only, in Spanish. The key is in the address, so nothing here logs one:
 * a failure is logged by the route and the error's kind alone.
 */
class Tmdb(private val http: OkHttpClient, private val key: String) {

    /** This week's trending films and series, a page of 20. Null when TMDb did not answer. */
    suspend fun trending(page: Int): Trending? = get("trending/all/week", "page=$page")?.takeIf { it != GONE }?.let(TmdbRead::trending)

    /**
     * The collection a film belongs to, "" for none or for a film TMDb no longer has (its answer kept, so one
     * film never holds the daily work back); null when TMDb did not answer.
     */
    suspend fun movieCollection(film: String): String? = get("movie/$film", null)?.let { body ->
        if (body == GONE) "" else TmdbRead.movieCollection(body)
    }

    /** The providers in Spain of films ("movie") or series ("tv"), each one's logo; null when TMDb did not answer. */
    suspend fun providers(kind: String): Map<Int, String>? =
        get("watch/providers/$kind", "watch_region=${Services.REGION}")?.takeIf { it != GONE }?.let(TmdbRead::providers)

    /** Someone's films and series (their parts, or their [jobs]); null when TMDb did not answer. */
    suspend fun personCredits(person: String, jobs: Set<String>?): List<CareerCredit>? =
        get("person/$person/combined_credits", null)?.let { if (it == GONE) emptyList() else TmdbRead.personCredits(it, jobs) }

    /**
     * A page of someone's films on [providers] (one service's), with a subscription, free or with ads, or for
     * rent and to buy too ([kinds]), the most popular first; null when TMDb did not answer.
     */
    suspend fun filmsOn(person: String, providers: List<Int>, kinds: List<String>, page: Int): Discovered? =
        get("discover/movie", "with_people=$person&with_watch_providers=${providers.joinToString("|")}" +
            "&watch_region=${Services.REGION}&with_watch_monetization_types=${kinds.joinToString("|")}" +
            "&sort_by=popularity.desc&include_adult=false&page=$page")
            ?.let { if (it == GONE) Discovered(emptyList(), 1) else TmdbRead.discover(it) }

    /**
     * A page of films or series ([kind]) of any of [genres] that one of [providers] has in Spain as one of [kinds], that
     * TMDb knows well ([MIN_VOTES] votes), the most popular first (De tus géneros' titles of the household's services,
     * Kodyfin's discover_titles); null when TMDb did not answer.
     */
    suspend fun discover(kind: Kind, genres: List<Int>, providers: List<Int>, kinds: List<String>, page: Int): Discovered? =
        get(if (kind == Kind.SERIES) "discover/tv" else "discover/movie",
            "with_genres=${genres.joinToString("|")}&with_watch_providers=${providers.joinToString("|")}" +
                "&watch_region=${Services.REGION}&with_watch_monetization_types=${kinds.joinToString("|")}" +
                "&sort_by=popularity.desc&include_adult=false&vote_count.gte=$MIN_VOTES&page=$page")
            ?.let { if (it == GONE) Discovered(emptyList(), 1) else TmdbRead.discover(it) }

    /**
     * A page of the films or series ([kind]) one of [providers] has in Spain free or with ads, the most popular first (the
     * grids' free titles of the household's services); null when TMDb did not answer. Discover matches the provider and the
     * kind of offer each on its own: a title free elsewhere and for rent on [providers] comes back too (Services.looked).
     */
    suspend fun freeTitles(kind: Kind, providers: List<Int>, page: Int): Pair<List<DiscoveredTitle>, Int>? =
        get(if (kind == Kind.SERIES) "discover/tv" else "discover/movie",
            "with_watch_providers=${providers.joinToString("|")}&watch_region=${Services.REGION}" +
                "&with_watch_monetization_types=free|ads&sort_by=popularity.desc&include_adult=false&page=$page")
            ?.let { if (it == GONE) emptyList<DiscoveredTitle>() to 1 else TmdbRead.discoverTitles(it, kind) }

    /** Films and series for Buscar's words, the first page (TMDb's 20); null when TMDb did not answer. */
    suspend fun search(query: String): List<Found>? =
        get("search/multi", "query=" + java.net.URLEncoder.encode(query, "UTF-8") + "&include_adult=false&page=1")
            ?.let { if (it == GONE) emptyList() else TmdbRead.search(it) }

    /**
     * TMDb's recommendations for a film or series, the first page (Porque viste's titles of the household's
     * services): none for one TMDb no longer has; null when TMDb did not answer.
     */
    suspend fun recommendations(ref: TmdbRef): List<Found>? =
        get("${route(ref)}/recommendations", "page=1")?.let { if (it == GONE) emptyList() else TmdbRead.recommendations(it, ref.kind) }

    /** Where a film or series is in Spain; null when TMDb did not answer. */
    suspend fun offers(ref: TmdbRef): List<Pair<String, Int>>? =
        get("${route(ref)}/watch/providers", null)?.let { if (it == GONE) emptyList() else TmdbRead.watchOffers(it, Services.REGION) }

    /**
     * A film's or series' videos in Spanish and English, and those with no language (trailer/Trailers.kt orders them);
     * none for one TMDb no longer has; null when TMDb did not answer.
     */
    suspend fun videos(ref: TmdbRef): List<com.vesper.tv.trailer.TmdbVideo>? =
        get("${route(ref)}/videos", "include_video_language=es,en,null")?.let { if (it == GONE) emptyList() else TmdbRead.videos(it) }

    /** A film's or series' details and trailer, for its sheet; null when TMDb did not answer. */
    suspend fun details(ref: TmdbRef): TitleDetails? =
        get(route(ref), "append_to_response=videos&include_video_language=es,en")?.takeIf { it != GONE }?.let(TmdbRead::details)

    /**
     * A title's details and where it is in Spain, in one request: nothing and nowhere for one TMDb no longer
     * has (an answer, so it never holds the daily look back); null when TMDb did not answer.
     */
    suspend fun detailsAndOffers(ref: TmdbRef): DetailsAndOffers? =
        get(route(ref), "append_to_response=watch/providers")?.let { body ->
            if (body == GONE) DetailsAndOffers(TitleDetails(emptyList(), null, "", null), emptyList())
            else TmdbRead.detailsAndOffers(body, Services.REGION)
        }

    private fun route(ref: TmdbRef) = (if (ref.kind == Kind.MOVIE) "movie/" else "tv/") + ref.id

    /**
     * What comes next of a series, for Próximamente: nothing for one TMDb no longer has (an answer, so it never
     * holds the daily work back); null when TMDb did not answer.
     */
    suspend fun seriesNext(id: Int): SeriesNext? = get("tv/$id", null)?.let { body ->
        if (body == GONE) SeriesNext("", null, null, emptyList()) else TmdbRead.seriesNext(body)
    }

    /**
     * A film's releases in Spain, for Próximamente (a film of Mi lista coming to a service of theirs): none for a film TMDb
     * no longer has; null when TMDb did not answer. The route takes no language.
     */
    suspend fun releaseDates(id: Int): List<FilmRelease>? = get("movie/$id/release_dates", null, language = null)?.let { body ->
        if (body == GONE) emptyList() else TmdbRead.releaseDates(body, Services.REGION)
    }

    /** A collection's name and films, none for one TMDb no longer has; null when TMDb did not answer. */
    suspend fun collection(id: String): TmdbCollection? = get("collection/$id", null)?.let { body ->
        if (body == GONE) TmdbCollection("", emptyList()) else TmdbRead.collection(body)
    }

    /**
     * A season's episodes with their plots in [language] where TMDb has them (jellyfin/SpanishPlots.kt): none for a season
     * TMDb does not have; null when TMDb did not answer.
     */
    suspend fun season(series: Int, season: Int, language: String = LANGUAGE): List<SeasonEpisode>? =
        get("tv/$series/season/$season", null, language)?.let { body ->
            if (body == GONE) emptyList() else TmdbRead.seasonEpisodes(body)
        }

    /** A film's or a series' plot in [language], "" for none or a title TMDb no longer has; null when TMDb did not answer. */
    suspend fun overview(ref: TmdbRef, language: String): String? = get(route(ref), null, language)?.let { body ->
        if (body == GONE) "" else TmdbRead.overview(body)
    }

    /** A route's answer: its body, [GONE] for an id TMDb does not have, null for a failure. [language] null: none sent. */
    private suspend fun get(route: String, query: String?, language: String? = LANGUAGE): String? = withContext(Dispatchers.IO) {
        val token = isToken(key)
        val params = listOfNotNull(language?.let { "language=$it" }, query, if (token) null else "api_key=$key")
        val url = BASE + route + if (params.isEmpty()) "" else "?" + params.joinToString("&")
        val request = Request.Builder().url(url).header("User-Agent", AGENT)
            .apply { if (token) header("Authorization", "Bearer $key") }.build()
        try {
            http.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else if (response.code == 404) GONE else {
                    Out.i("tmdb: ${route.substringBefore('/')} answered ${response.code}")
                    null
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            Out.i("tmdb: ${route.substringBefore('/')} failed (${failed.javaClass.simpleName})")
            null
        }
    }

    companion object {
        const val BASE = "https://api.themoviedb.org/3/"
        const val LANGUAGE = "es-ES"
        /** Latin American Spanish: a plot where TMDb has none in Spain's (Lobezno y los X-Men's episodes, 9 December 2026). */
        const val LATIN = "es-MX"
        const val AGENT = "vesper (Android TV)"

        /** A TMDb picture at one of its widths (w185, w342: a poster's), as TMDb serves them. */
        fun picture(path: String, width: Int): String = "https://image.tmdb.org/t/p/w$width$path"
        /** What [get] gives for an id TMDb does not have (404): an answer, unlike a failure. */
        private const val GONE = ""
        /** Discover's titles TMDb knows well (Kodyfin's min_votes): the library has the best known anyway. */
        const val MIN_VOTES = 200

        /** A v4 read access token (a JWT: three dotted parts) rather than a v3 API key. */
        fun isToken(key: String): Boolean = key.count { it == '.' } == 2 && key.length > 60
    }
}
