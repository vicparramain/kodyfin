package com.vesper.tv.tmdb

import com.vesper.tv.Out
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.services.Services
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject

/** A film or a series on TMDb, by its TMDb id. */
data class TmdbRef(val kind: Kind, val id: Int)

/** This week's trending titles in TMDb's order, and how many pages TMDb has of them. */
data class Trending(val refs: List<TmdbRef>, val pages: Int)

/** A TMDb collection as a saga row needs it: its name and its films' TMDb ids with their release dates, in order. */
data class TmdbCollection(val name: String, val parts: List<Pair<String, String>>)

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

    /** A collection's name and films, none for one TMDb no longer has; null when TMDb did not answer. */
    suspend fun collection(id: String): TmdbCollection? = get("collection/$id", null)?.let { body ->
        if (body == GONE) TmdbCollection("", emptyList()) else TmdbRead.collection(body)
    }

    private suspend fun get(route: String, query: String?): String? = withContext(Dispatchers.IO) {
        val token = isToken(key)
        val url = BASE + route + "?language=" + LANGUAGE + (query?.let { "&$it" } ?: "") + if (token) "" else "&api_key=$key"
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
        const val AGENT = "vesper (Android TV)"
        /** What [get] gives for an id TMDb does not have (404): an answer, unlike a failure. */
        private const val GONE = ""

        /** A v4 read access token (a JWT: three dotted parts) rather than a v3 API key. */
        fun isToken(key: String): Boolean = key.count { it == '.' } == 2 && key.length > 60
    }
}
