package com.vesper.tv.subs

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit

/** OpenSubtitles' answer to one request: its status and its body (its API speaks JSON, its files are UTF-8). */
class SubsReply(val status: Int, val body: String)

/** One request: the method, the whole address, the headers, a JSON body or none. Throws IOException when nothing answers. */
fun interface SubsTransport {
    fun send(method: String, url: String, headers: Map<String, String>, body: String?): SubsReply

    companion object {
        /**
         * Through the app's client (VesperApp.http), whose Guard lets OpenSubtitles' reads and its two writes alone through
         * (and the dry run answers a download itself). Reads follow redirects, as OpenSubtitles asks of its clients; a write
         * never does, so it goes where it was meant to. A body over [largest] bytes is refused as it comes.
         */
        fun okhttp(http: OkHttpClient, timeoutMs: Long = 20_000L, largest: Long = LARGEST): SubsTransport {
            val reads = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
            val writes = reads.newBuilder().followRedirects(false).followSslRedirects(false).build()
            val json = "application/json".toMediaType()
            return SubsTransport { method, url, headers, body ->
                val request = Request.Builder().url(url).apply {
                    headers.forEach { (name, value) -> header(name, value) }
                    method(method, if (method == "GET") null else (body ?: "").toRequestBody(json))
                }.build()
                (if (method == "GET") reads else writes).newCall(request).execute().use { response ->
                    val source = response.body?.source() ?: return@use SubsReply(response.code, "")
                    val read = Buffer()
                    while (true) {
                        if (source.read(read, 8192L) == -1L) break
                        if (read.size > largest) throw IOException("an answer over $largest bytes")
                    }
                    SubsReply(response.code, read.readUtf8())
                }
            }
        }

        /** A subtitle file is tens of kilobytes; a search's answer a few hundred. */
        const val LARGEST = 4L * 1024 * 1024
    }
}

/** Why OpenSubtitles did not give what was asked. */
enum class SubsWhy {
    /** It could not be reached. */
    NETWORK,
    /** It does not take the app's key (401 or 403 to the key alone). */
    KEY,
    /** It does not take the account: no more logins with it until it changes (its own rule). */
    ACCOUNT,
    /** No downloads left today; [SubsError.resetUtc] says when they come back. */
    QUOTA,
    /** Too many requests, or its own trouble: later. */
    BUSY,
    /** The PC's dry run kept the download (jellyfin/Guard.kt): nothing was spent. */
    NOT_SENT,
    /** What came is no subtitle file. */
    FILE,
    /** The title has no IMDb or TMDb id to look for. */
    NO_IDS,
    /** Anything else it said no to. */
    REFUSED,
}

/** A request that failed, and why; [resetUtc]: when a spent quota comes back (OpenSubtitles' reset_time_utc). Never a key or a token. */
class SubsError(val why: SubsWhy, val status: Int? = null, val resetUtc: Instant? = null) :
    IOException("opensubtitles: ${why.name.lowercase(Locale.ROOT)}${status?.let { " (HTTP $it)" } ?: ""}")

/**
 * One subtitle file OpenSubtitles offers: its file id (what a download names), its language, its release's name, how many
 * downloaded it, and what it is: for the deaf (hearing_impaired), machine-translated, translated with AI, or only the parts
 * in another language (foreign_parts_only, a forced track).
 */
data class SubtitleResult(
    val fileId: Long,
    val language: String,
    val release: String,
    val downloads: Long,
    val hearingImpaired: Boolean = false,
    val machineTranslated: Boolean = false,
    val aiTranslated: Boolean = false,
    val foreignPartsOnly: Boolean = false,
) {
    override fun toString(): String = "SubtitleResult($language, $downloads downloads)"
}

/**
 * What a search looks for, by OpenSubtitles' own rules (its /subtitles route): a film by its IMDb id, else its TMDb id; an
 * episode by its series' id with its season and number, as OpenSubtitles recommends, else by its own id alone. Ids are
 * numbers with no "tt" and no leading zeros.
 */
data class SubsQuery(
    val imdb: Long? = null,
    val tmdb: Long? = null,
    val parentImdb: Long? = null,
    val parentTmdb: Long? = null,
    val season: Int? = null,
    val episode: Int? = null,
) {
    /**
     * The query for one [language], sorted by name, in lower case and without the defaults, so OpenSubtitles answers
     * without a redirect (its best practices). Machine-translated files come too (excluded by default), marked in the list.
     */
    fun params(language: String): List<Pair<String, String>> = buildList {
        imdb?.let { add("imdb_id" to it.toString()) }
        tmdb?.let { add("tmdb_id" to it.toString()) }
        parentImdb?.let { add("parent_imdb_id" to it.toString()) }
        parentTmdb?.let { add("parent_tmdb_id" to it.toString()) }
        season?.let { add("season_number" to it.toString()) }
        episode?.let { add("episode_number" to it.toString()) }
        add("languages" to language.lowercase(Locale.ROOT))
        add("machine_translated" to "include")
    }.sortedBy { it.first }

    companion object {
        /** An IMDb id ("tt0133093") as OpenSubtitles takes it (133093); null for anything else. */
        fun imdbNumber(id: String?): Long? =
            id?.trim()?.lowercase(Locale.ROOT)?.removePrefix("tt")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
                ?.toLongOrNull()?.takeIf { it > 0 }

        /** A TMDb id ("603"); null for anything else. */
        fun tmdbNumber(id: String?): Long? =
            id?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toLongOrNull()?.takeIf { it > 0 }

        /** Jellyfin's ProviderIds hold "Imdb" and "Tmdb" (any case). */
        private fun Map<String, String?>.id(name: String): String? = entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        /**
         * What to look for: a film ([episode] false) by its own ids, an episode by [seriesIds] with its [season] and
         * [number] when both are known, else by its own [ids] alone. Null when nothing can be looked for.
         */
        fun of(episode: Boolean, ids: Map<String, String?>?, seriesIds: Map<String, String?>?, season: Int?, number: Int?): SubsQuery? {
            val own = ids.orEmpty()
            val imdb = imdbNumber(own.id("Imdb"))
            val tmdb = tmdbNumber(own.id("Tmdb"))
            if (!episode) return imdb?.let { SubsQuery(imdb = it) } ?: tmdb?.let { SubsQuery(tmdb = it) }
            val series = seriesIds.orEmpty()
            if (season != null && number != null && season >= 0 && number > 0) {
                imdbNumber(series.id("Imdb"))?.let { return SubsQuery(parentImdb = it, season = season, episode = number) }
                tmdbNumber(series.id("Tmdb"))?.let { return SubsQuery(parentTmdb = it, season = season, episode = number) }
            }
            return imdb?.let { SubsQuery(imdb = it) } ?: tmdb?.let { SubsQuery(tmdb = it) }
        }
    }
}

/** A login: its token, the server the next requests go to (base_url), and the account's downloads a day. */
class SubsLogin(val token: String, val host: String, val allowed: Int?) {
    override fun toString(): String = "SubsLogin(token of ${token.length} characters, $host)"
}

/** A download's link (temporary: three hours) and what is left of the day's quota. */
class SubsLink(val link: String, val remaining: Int?, val resetUtc: Instant?) {
    override fun toString(): String = "SubsLink(remaining $remaining)"
}

/**
 * OpenSubtitles.com's REST API (api.opensubtitles.com/api/v1) for the household's app [key], as its OpenAPI document says
 * (native/tools/check_opensubtitles.py checks every route against it): the search (GET /subtitles), the login (POST /login)
 * and a file's link (POST /download), each with the Api-Key header and a User-Agent of the app's name and version, as it
 * asks. Blocking: called on an IO thread, one request at a time. Nothing it logs or throws holds the key or a token.
 */
class OpenSubtitlesClient(private val key: String, version: String, private val transport: SubsTransport) {
    /** "Vesper v0.0.1": OpenSubtitles turns away a User-Agent that is not an app's name and version (its 403). */
    val agent = "Vesper v" + version.substringBefore('-').ifEmpty { "0" }

    private fun headers(token: String? = null, json: Boolean = false) = linkedMapOf(
        "Api-Key" to key, "User-Agent" to agent, "Accept" to "application/json",
    ).apply {
        if (json) put("Content-Type", "application/json")
        token?.let { put("Authorization", "Bearer $it") }
    }

    private fun send(method: String, url: String, headers: Map<String, String>, body: String? = null): SubsReply = try {
        transport.send(method, url, headers, body)
    } catch (error: SubsError) {
        throw error
    } catch (error: IOException) {
        throw SubsError(SubsWhy.NETWORK)
    }

    /** The files in [language] OpenSubtitles has for [query] (its first page), in its order. */
    fun search(query: SubsQuery, language: String): List<SubtitleResult> {
        val params = query.params(language).joinToString("&") { (name, value) -> name + "=" + value }
        val reply = send("GET", "https://$API_HOST$BASE/subtitles?$params", headers())
        if (reply.status != 200) throw failure(reply)
        return results(reply.body, language)
    }

    /** A token for the household's account. A 401 means the account is refused: OpenSubtitles asks that nobody try again. */
    fun login(user: String, password: String): SubsLogin {
        val body = JSONObject().put("username", user).put("password", password).toString()
        val reply = send("POST", "https://$API_HOST$BASE/login", headers(json = true), body)
        if (reply.status == 401) throw SubsError(SubsWhy.ACCOUNT, 401)
        if (reply.status != 200) throw failure(reply)
        val json = parse(reply.body) ?: throw SubsError(SubsWhy.REFUSED, reply.status)
        val token = json.optString("token").takeIf { it.isNotBlank() } ?: throw SubsError(SubsWhy.REFUSED, reply.status)
        // The next requests go where the login says, one of its two documented servers; anything else stays on the default
        val host = json.optString("base_url").trim().lowercase(Locale.ROOT).takeIf { it in HOSTS } ?: API_HOST
        val allowed = json.optJSONObject("user")?.optInt("allowed_downloads", -1)?.takeIf { it >= 0 }
        return SubsLogin(token, host, allowed)
    }

    /**
     * A link to file [fileId] as SRT, counted against the quota of the account whose [token] goes with it (the key's own
     * small one without). The PC's dry run answers 204 without sending it ([SubsWhy.NOT_SENT]).
     */
    fun download(fileId: Long, token: String?, host: String = API_HOST): SubsLink {
        val server = host.takeIf { it in HOSTS } ?: API_HOST
        val body = JSONObject().put("file_id", fileId).put("sub_format", "srt").toString()
        val reply = send("POST", "https://$server$BASE/download", headers(token, json = true), body)
        if (reply.status == 204) throw SubsError(SubsWhy.NOT_SENT, 204)
        if (reply.status != 200) throw failure(reply, download = true)
        val json = parse(reply.body) ?: throw SubsError(SubsWhy.REFUSED, reply.status)
        val link = json.optString("link").trim()
        val remaining = if (json.has("remaining")) json.optInt("remaining") else null
        val reset = resetOf(json)
        if (link.isEmpty()) {
            throw if (remaining != null && remaining < 0) SubsError(SubsWhy.QUOTA, reply.status, reset) else SubsError(SubsWhy.REFUSED, reply.status)
        }
        // The file comes by https alone, as everything Vesper asks for
        if (!link.startsWith("https://", ignoreCase = true)) throw SubsError(SubsWhy.FILE, reply.status)
        return SubsLink(link, remaining, reset)
    }

    /** The file a link gives: SRT text, or [SubsWhy.FILE] for anything else. */
    fun file(link: SubsLink): String {
        val reply = send("GET", link.link, mapOf("User-Agent" to agent))
        if (reply.status != 200) throw if (reply.status == 429 || reply.status >= 500) SubsError(SubsWhy.BUSY, reply.status)
        else SubsError(SubsWhy.FILE, reply.status)
        val text = reply.body.removePrefix("\uFEFF")
        if (!looksLikeSrt(text)) throw SubsError(SubsWhy.FILE, reply.status)
        return text
    }

    private fun failure(reply: SubsReply, download: Boolean = false): SubsError {
        val json = parse(reply.body)
        return when {
            download && (reply.status == 406 || (json?.has("remaining") == true && json.optInt("remaining") < 0)) ->
                SubsError(SubsWhy.QUOTA, reply.status, json?.let(::resetOf))
            reply.status == 401 && download -> SubsError(SubsWhy.ACCOUNT, 401)
            reply.status == 401 || reply.status == 403 -> SubsError(SubsWhy.KEY, reply.status)
            reply.status == 429 || reply.status >= 500 -> SubsError(SubsWhy.BUSY, reply.status)
            else -> SubsError(SubsWhy.REFUSED, reply.status)
        }
    }

    companion object {
        /** OpenSubtitles' two documented servers (its OpenAPI document's): the default, and the VIP one a login may name. */
        const val API_HOST = "api.opensubtitles.com"
        const val VIP_HOST = "vip-api.opensubtitles.com"
        private val HOSTS = setOf(API_HOST, VIP_HOST)
        private const val BASE = "/api/v1"

        private fun parse(body: String): JSONObject? = try {
            body.takeIf { it.isNotBlank() }?.let(::JSONObject)
        } catch (error: JSONException) {
            null
        }

        private fun resetOf(json: JSONObject): Instant? =
            json.optString("reset_time_utc").takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }

        /** What a search answered: one result per file, for files of a single part ([language]'s alone). */
        fun results(body: String, language: String): List<SubtitleResult> {
            val data = (parse(body) ?: throw SubsError(SubsWhy.REFUSED)).optJSONArray("data") ?: JSONArray()
            val wanted = language.lowercase(Locale.ROOT)
            val found = ArrayList<SubtitleResult>()
            for (index in 0 until data.length()) {
                val attributes = data.optJSONObject(index)?.optJSONObject("attributes") ?: continue
                // A film split over several discs needs several files: one video file takes one
                val files = attributes.optJSONArray("files") ?: continue
                if (files.length() != 1) continue
                val file = files.optJSONObject(0) ?: continue
                val fileId = file.optLong("file_id", -1L).takeIf { it > 0 } ?: continue
                val code = attributes.optString("language").lowercase(Locale.ROOT)
                if (code != wanted) continue
                val release = attributes.optString("release").trim().takeIf { it.isNotEmpty() && it != "null" }
                    ?: file.optString("file_name").trim().takeIf { it != "null" }.orEmpty()
                found += SubtitleResult(
                    fileId = fileId,
                    language = code,
                    release = release,
                    downloads = attributes.optLong("download_count", 0L).coerceAtLeast(0L),
                    hearingImpaired = attributes.optBoolean("hearing_impaired"),
                    machineTranslated = attributes.optBoolean("machine_translated"),
                    aiTranslated = attributes.optBoolean("ai_translated"),
                    foreignPartsOnly = attributes.optBoolean("foreign_parts_only"),
                )
            }
            return found.distinctBy { it.fileId }
        }

        private val SRT_TIME = Regex("\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{1,3}\\s*-->\\s*\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{1,3}")

        /** Whether a text reads as SubRip: a cue's timing line within its first lines. */
        fun looksLikeSrt(text: String): Boolean = SRT_TIME.containsMatchIn(text.take(4096))
    }
}

/**
 * The list Buscar subtítulos shows (the household's order): the languages in [languages]' order (Spanish, then English),
 * in each the files on the device for this title first, then the most downloaded; [PER_LANGUAGE] at most of each.
 */
object SubsRanking {
    const val PER_LANGUAGE = 20

    fun ranked(found: List<SubtitleResult>, languages: List<String>, kept: Set<Long> = emptySet()): List<SubtitleResult> =
        languages.flatMap { language ->
            found.filter { it.language == language }.distinctBy { it.fileId }
                .sortedWith(compareByDescending<SubtitleResult> { it.fileId in kept }
                    .thenByDescending { it.downloads }
                    .thenBy { it.machineTranslated }
                    .thenBy { it.release.lowercase(Locale.ROOT) })
                .take(PER_LANGUAGE)
        }
}
