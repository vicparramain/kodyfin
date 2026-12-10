package com.vesper.tv.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** One GET of a segment database: its HTTP status and its body as JSON (null when it is none). Throws when unreachable. */
typealias SegmentGet = suspend (url: String) -> Pair<Int, JSONObject?>

/**
 * The segment databases behind the skips (Kodyfin's kodyfin.segmentsources; spec: Skips and the next episode), asked by
 * GET alone, each within 3 s; playback never waits for one.
 * - TheIntroDB (/v4/media): by the series' TVDb id (else TMDb, else IMDb), season and episode, the episode's own TVDb id,
 *   which pins it whatever the numbering, and the file's length, which picks the release. Its terms allow this use:
 *   client-side, non-commercial, cached for the household's own library, never collected in bulk.
 * - IntroDB (/segments): by IMDb id, season and episode, or is_movie for a film.
 * - AniSkip (/v2/skip-times/{malId}/{episode}): anime alone, its MyAnimeList id from Fribb's map (anime/AnimeMap.kt), asked
 *   with the file's length (it answers releases within 20 s of it, the best voted first; [SkipPlans] checks 3 s).
 *
 * An answer is found, none (the database has nothing for it) or failed (an outage, a limit), which [SegmentCache] keeps
 * 30 days, 3 days and an hour; only what the plan reads of it is kept. Pure but for [SegmentGet]: the tests answer for
 * the databases. jellyfin/Guard.kt lets these three routes through by GET alone, and native/tools/check_routes.py checks
 * them against the databases' own API documents.
 */
object SegmentSources {
    const val THEINTRODB = "https://api.theintrodb.org/v4/media"
    const val INTRODB = "https://api.introdb.app/segments"
    const val ANISKIP = "https://api.aniskip.com/v2/skip-times"
    /** Each request's time at most. */
    const val TIMEOUT_MS = 3_000L
    /** A generic client's name, nothing of the household's. */
    const val AGENT = "vesper (Android TV)"

    enum class State { FOUND, NONE, FAILED }

    /** A source's answer; [data], what the cache keeps of it, when something was [State.FOUND]. */
    data class Answer(val state: State, val data: JSONObject? = null)

    /**
     * What to ask about: a film by its own ids; an episode by its series' ids, its own TVDb id, its season and number.
     * [lengthMs]: the file's, which picks the release.
     */
    data class Target(val film: Boolean, val tvdb: Int? = null, val tmdb: Int? = null, val imdb: String? = null,
                      val episodeTvdb: Int? = null, val season: Int? = null, val episode: Int? = null, val lengthMs: Long = 0L)

    /** A film's target from its ProviderIds. */
    fun film(ids: Map<String, String?>?, lengthMs: Long) = Target(true, id(ids, "Tvdb"), id(ids, "Tmdb"), imdb(ids), lengthMs = lengthMs)

    /** An episode's target from its own ProviderIds and its series'. */
    fun episode(ids: Map<String, String?>?, seriesIds: Map<String, String?>?, season: Int?, episode: Int?, lengthMs: Long) =
        Target(false, id(seriesIds, "Tvdb"), id(seriesIds, "Tmdb"), imdb(seriesIds), id(ids, "Tvdb"), season, episode, lengthMs)

    /** A provider id as a positive number, Jellyfin's key in any case; null otherwise. */
    fun id(ids: Map<String, String?>?, key: String): Int? = value(ids, key)?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    private val IMDB = Regex("tt[0-9]{7,8}")

    /** An IMDb id as IMDb writes it (tt and seven or eight digits); null otherwise. */
    fun imdb(ids: Map<String, String?>?): String? = value(ids, "Imdb")?.trim()?.takeIf { IMDB.matches(it) }

    private fun value(ids: Map<String, String?>?, key: String): String? =
        ids?.entries?.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    // ----- TheIntroDB -----

    private val THEINTRODB_KINDS = listOf("intro", "recap", "credits", "preview")

    /** /v4/media's address for [target], or null when nothing addresses it (an episode needs its season and number). */
    fun theIntroDbUrl(target: Target): String? {
        val (name, value) = when {
            target.tvdb != null -> "tvdb_id" to target.tvdb.toString()
            target.tmdb != null -> "tmdb_id" to target.tmdb.toString()
            target.imdb != null -> "imdb_id" to target.imdb
            else -> return null
        }
        val url = THEINTRODB.toHttpUrl().newBuilder().addQueryParameter(name, value)
        if (!target.film) {
            val season = target.season ?: return null
            val episode = target.episode ?: return null
            url.addQueryParameter("season", season.toString()).addQueryParameter("episode", episode.toString())
            target.episodeTvdb?.let { url.addQueryParameter("tvdb_episode_id", it.toString()) }
        }
        if (target.lengthMs > 0) url.addQueryParameter("duration_ms", target.lengthMs.toString())
        return url.addQueryParameter("details", "true").build().toString()
    }

    suspend fun theIntroDb(target: Target, get: SegmentGet, timeoutMs: Long = TIMEOUT_MS): Answer {
        val url = theIntroDbUrl(target) ?: return Answer(State.NONE)
        val answer = ask(url, get, timeoutMs) { data -> THEINTRODB_KINDS.any { (data.optJSONArray(it)?.length() ?: 0) > 0 } }
        val data = answer.data ?: return answer
        val kept = JSONObject()
        copy(data, kept, "group_duration_ms")
        for (kind in THEINTRODB_KINDS) {
            val found = data.optJSONArray(kind) ?: JSONArray()
            kept.put(kind, JSONArray((0 until found.length()).mapNotNull { found.optJSONObject(it) }.map { segment ->
                JSONObject().also { one -> for (key in listOf("start_ms", "end_ms", "submission_count")) copy(segment, one, key) }
            }))
        }
        return Answer(State.FOUND, kept)
    }

    // ----- IntroDB -----

    private val INTRODB_KEYS = listOf("intro", "recap", "outro", "post_credits")

    /** /segments' address for [target], or null: it asks by IMDb id alone, and counts seasons and episodes from 1 (no specials). */
    fun introDbUrl(target: Target): String? {
        val imdb = target.imdb ?: return null
        val url = INTRODB.toHttpUrl().newBuilder().addQueryParameter("imdb_id", imdb)
        if (target.film) return url.addQueryParameter("is_movie", "true").build().toString()
        val season = target.season?.takeIf { it >= 1 } ?: return null
        val episode = target.episode?.takeIf { it >= 1 } ?: return null
        return url.addQueryParameter("season", season.toString()).addQueryParameter("episode", episode.toString()).build().toString()
    }

    suspend fun introDb(target: Target, get: SegmentGet, timeoutMs: Long = TIMEOUT_MS): Answer {
        val url = introDbUrl(target) ?: return Answer(State.NONE)
        val answer = ask(url, get, timeoutMs) { data -> INTRODB_KEYS.any { data.optJSONObject(it) != null } }
        val data = answer.data ?: return answer
        val kept = JSONObject()
        for (key in INTRODB_KEYS) {
            val segment = data.optJSONObject(key) ?: continue
            kept.put(key, JSONObject().also { one -> copy(segment, one, "start_ms"); copy(segment, one, "end_ms") })
        }
        return Answer(State.FOUND, kept)
    }

    // ----- AniSkip -----

    private val ANISKIP_TYPES = listOf("op", "ed", "mixed-op", "mixed-ed", "recap")

    /** /v2/skip-times' address for a MyAnimeList entry's episode, with the file's length in seconds. */
    fun aniSkipUrl(mal: Int, episode: Int, lengthMs: Long): String {
        val url = ANISKIP.toHttpUrl().newBuilder().addPathSegment(mal.toString()).addPathSegment(episode.toString())
        for (type in ANISKIP_TYPES) url.addQueryParameter("types", type)
        // A dot whatever the device's language: Spanish writes a comma
        return url.addQueryParameter("episodeLength", String.format(Locale.ROOT, "%.3f", lengthMs.coerceAtLeast(0L) / 1000.0))
            .build().toString()
    }

    suspend fun aniSkip(mal: Int, episode: Int, lengthMs: Long, get: SegmentGet, timeoutMs: Long = TIMEOUT_MS): Answer {
        val answer = ask(aniSkipUrl(mal, episode, lengthMs), get, timeoutMs) { data ->
            data.optBoolean("found") && (data.optJSONArray("results")?.length() ?: 0) > 0
        }
        val data = answer.data ?: return answer
        val found = data.optJSONArray("results") ?: JSONArray()
        val results = (0 until found.length()).mapNotNull { found.optJSONObject(it) }.map { result ->
            val interval = result.optJSONObject("interval") ?: JSONObject()
            JSONObject().also { one ->
                one.put("interval", JSONObject().also { copy(interval, it, "startTime"); copy(interval, it, "endTime") })
                copy(result, one, "skipType")
                copy(result, one, "episodeLength")
            }
        }
        return Answer(State.FOUND, JSONObject().put("results", JSONArray(results)))
    }

    // ----- the server's own media segments -----

    /** The server's media segments ([type] as Jellyfin names it, start and end in ticks), as the cache keeps them. */
    fun jellyfin(segments: List<Triple<String, Long, Long>>): Answer =
        if (segments.isEmpty()) Answer(State.NONE)
        else Answer(State.FOUND, JSONObject().put("segments", JSONArray(segments.map { (type, start, end) ->
            JSONObject().put("type", type).put("start", start).put("end", end)
        })))

    // ----- asking -----

    /**
     * An answer from a status: 200 with something in it found, else none; 404, or a question the database turns down (400,
     * 422), none; anything else (429, 5xx) failed.
     */
    fun classify(status: Int, data: JSONObject?, found: (JSONObject) -> Boolean): Answer = when (status) {
        200 -> if (data != null && found(data)) Answer(State.FOUND, data) else Answer(State.NONE)
        400, 404, 422 -> Answer(State.NONE)
        else -> Answer(State.FAILED)
    }

    /** One question: failed when the database cannot be reached or takes longer than [timeoutMs]. */
    suspend fun ask(url: String, get: SegmentGet, timeoutMs: Long, found: (JSONObject) -> Boolean): Answer {
        val (status, data) = try {
            withTimeoutOrNull(timeoutMs) { get(url) } ?: return Answer(State.FAILED)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            return Answer(State.FAILED)
        }
        return classify(status, data, found)
    }

    /** [key] of [from] into [to] as it is; a null is left out (the plan reads a missing value as null). */
    private fun copy(from: JSONObject, to: JSONObject, key: String) {
        if (from.has(key) && !from.isNull(key)) to.put(key, from.get(key))
    }
}
