package com.vesper.tv.trakt

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Trakt's answer to one request: its status, its headers (names in lower case) and its body. */
class TraktReply(val status: Int, val headers: Map<String, String>, val body: String)

/** One request to Trakt: the whole address, the headers, a JSON body or none. Throws IOException when Trakt cannot be reached. */
fun interface TraktTransport {
    fun send(method: String, url: String, headers: Map<String, String>, body: String?): TraktReply

    companion object {
        /**
         * Through the app's client (VesperApp.http), whose Guard lets Trakt's reads and its few writes alone through (and the
         * dry run answers the writes itself); no redirect, so a write goes where it was meant to, and [timeoutMs] at most.
         */
        fun okhttp(http: OkHttpClient, timeoutMs: Long = 20_000L): TraktTransport {
            val client = http.newBuilder().followRedirects(false).followSslRedirects(false)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
            val json = "application/json".toMediaType()
            return TraktTransport { method, url, headers, body ->
                val request = Request.Builder().url(url).apply {
                    headers.forEach { (name, value) -> header(name, value) }
                    method(method, if (method == "GET") null else (body ?: "").toRequestBody(json))
                }.build()
                client.newCall(request).execute().use { response ->
                    TraktReply(response.code, response.headers.names().associate { it.lowercase() to (response.header(it) ?: "") },
                        response.body?.string().orEmpty())
                }
            }
        }
    }
}

/**
 * Trakt could not be reached ([status] null) or answered with an error status (Kodyfin's TraktError). [retryAfter]: the
 * seconds a 429 asks to wait; [limit]: Trakt's X-Ratelimit header, for the log. The message never holds the token or the
 * Client ID.
 */
class TraktError(message: String, val status: Int? = null, val retryAfter: Int? = null, val limit: String? = null) : IOException(message) {
    /** Worth sending again later: no answer, too many requests, or Trakt's own trouble. */
    val temporary: Boolean get() = status == null || status == 429 || status >= 500

    /** The token no longer works (revoked, or expired with no renewal). */
    val signedOut: Boolean get() = status == 401
}

/**
 * Why a sign-in stopped: "unreachable", "refused" (Trakt does not take the Client ID), "expired" (the code's ten minutes went
 * by), "denied" (the household said no at trakt.tv), "used" or "invalid" (a code Trakt no longer knows).
 */
class TraktLoginError(val reason: String, val status: Int? = null) : Exception(reason)

/** A code for Trakt's activation page: the user types [userCode] at [verificationUrl]; asked every [interval] s, [expiresIn] s. */
data class DeviceCode(val deviceCode: String, val userCode: String, val verificationUrl: String, val expiresIn: Int, val interval: Int) {
    override fun toString(): String = "DeviceCode(${userCode.length} characters, $expiresIn s, every $interval s)"
}

/**
 * Trakt's API for one app ([clientId]) and, once connected, one account ([accessToken]) (Kodyfin's trakt.Client), against
 * Trakt's current API document (developer.trakt.tv's openapi.json, which native/tools/check_routes.py checks): the OAuth
 * routes on auth.trakt.tv, taking the Client ID alone (the household's app has no secret), the rest on api.trakt.tv. Writes
 * go at least a second apart (Trakt's AUTHED_API_POST_LIMIT). Blocking: called on an IO thread, one request at a time
 * (TraktSession). [clock] in milliseconds and [sleep] pace the writes (the tests pass their own).
 */
class TraktClient(
    private val clientId: String,
    private val accessToken: String = "",
    version: String = "",
    private val transport: TraktTransport,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private val agent = "vesper/${version.ifEmpty { "0" }}"
    private var lastWrite: Long? = null
    var requests = 0
        private set

    /** One answer: its status, its headers (lower case) and its JSON (an object, an array, or null for none). */
    class Answer(val status: Int, val headers: Map<String, String>, val json: Any?)

    private fun pace(method: String) {
        if (method == "GET") return
        lastWrite?.let { last ->
            val wait = WRITE_GAP_MS - (clock() - last)
            if (wait > 0) sleep(wait)
        }
        lastWrite = clock()
    }

    /** One request. A status of 400 or more throws [TraktError] unless it is one of [expect]. */
    fun send(method: String, path: String, body: JSONObject? = null, params: Map<String, String> = emptyMap(),
             host: String = API_HOST, auth: Boolean = true, expect: Set<Int> = emptySet()): Answer {
        val query = if (params.isEmpty()) "" else "?" + params.entries.joinToString("&") { (name, value) ->
            java.net.URLEncoder.encode(name, "UTF-8") + "=" + java.net.URLEncoder.encode(value, "UTF-8")
        }
        val headers = linkedMapOf("Content-Type" to "application/json", "Accept" to "application/json", "User-Agent" to agent,
            "trakt-api-key" to clientId, "trakt-api-version" to API_VERSION)
        if (auth && accessToken.isNotEmpty()) headers["Authorization"] = "Bearer $accessToken"
        pace(method)
        requests++
        val reply = try {
            transport.send(method, "https://$host$path$query", headers, body?.toString())
        } catch (error: TraktError) {
            throw error
        } catch (error: IOException) {
            throw TraktError("$method $path: ${error.javaClass.simpleName}")
        }
        val lower = reply.headers.mapKeys { it.key.lowercase() }
        if (reply.status >= 400 && reply.status !in expect) {
            throw TraktError("$method $path: HTTP ${reply.status}", reply.status, retryAfter(lower["retry-after"]), lower["x-ratelimit"])
        }
        val json = try {
            if (reply.body.isBlank()) null else JSONTokener(reply.body).nextValue()
        } catch (error: JSONException) {
            if (reply.status < 400) throw TraktError("$method $path: not JSON", reply.status)
            null
        }
        return Answer(reply.status, lower, json)
    }

    private fun obj(answer: Answer): JSONObject = answer.json as? JSONObject ?: JSONObject()

    private fun array(answer: Answer): JSONArray = answer.json as? JSONArray ?: JSONArray()

    fun get(path: String, params: Map<String, String> = emptyMap()): Answer = send("GET", path, params = params)

    /** A body for the OAuth routes: they take the Client ID alone. */
    private fun app(vararg fields: Pair<String, String>): JSONObject =
        JSONObject().apply { fields.forEach { (name, value) -> put(name, value) } }.put("client_id", clientId)

    // ----- the device sign-in ---------------------------------------------------------------------------------------

    /** A new code for the household to type at Trakt's address. [TraktError] when Trakt refuses the Client ID or cannot be reached. */
    fun deviceCode(): DeviceCode {
        val data = obj(send("POST", "/oauth/device/code", app(), host = AUTH_HOST, auth = false))
        val code = data.optString("device_code")
        val user = data.optString("user_code")
        if (code.isEmpty() || user.isEmpty()) throw TraktError("POST /oauth/device/code: no code")
        return DeviceCode(code, user, data.optString("verification_url").ifEmpty { ACTIVATE },
            data.optInt("expires_in", 600).takeIf { it > 0 } ?: 600, maxOf(1, data.optInt("interval", 5)))
    }

    /** What polling a code gives: the token's answer once approved, [PENDING] while Trakt waits, [SLOW] when asked too often. */
    sealed class Poll {
        class Token(val answer: JSONObject) : Poll()
        object Pending : Poll()
        object Slow : Poll()
    }

    /** One poll of [deviceCode]. [TraktLoginError] when the code is denied, expired, used or unknown; [TraktError] when unreachable. */
    fun deviceToken(deviceCode: String): Poll {
        val answer = send("POST", "/oauth/device/token", app("code" to deviceCode), host = AUTH_HOST, auth = false,
            expect = setOf(400, 404, 409, 410, 418, 429))
        val data = answer.json as? JSONObject
        if (answer.status == 200 && data != null && data.optString("access_token").isNotEmpty()) return Poll.Token(data)
        return when (answer.status) {
            400 -> Poll.Pending
            429 -> Poll.Slow
            else -> throw TraktLoginError(mapOf(404 to "invalid", 409 to "used", 410 to "expired", 418 to "denied")[answer.status]
                ?: "refused", answer.status)
        }
    }

    /** A new token for the refresh token, which serves once. [TraktError] (400) when Trakt no longer takes it. */
    fun refresh(refreshToken: String): JSONObject = obj(send("POST", "/oauth/token",
        app("refresh_token" to refreshToken, "redirect_uri" to REDIRECT_URI, "grant_type" to "refresh_token"), host = AUTH_HOST, auth = false))

    /** Desconectar: the token stops working and Vesper leaves the account's connected apps. */
    fun revoke(token: String = accessToken) {
        send("POST", "/oauth/revoke", app("token" to token), host = AUTH_HOST, auth = false)
    }

    // ----- the account ------------------------------------------------------------------------------------------------

    /** The account's settings: {"user": {"username", "name", "ids": {"slug"}}, ...}. */
    fun settings(): JSONObject = obj(get("/users/settings"))

    /** When each kind of data last changed on Trakt: {"movies": {"watched_at", "rated_at"}, "episodes": {...}, "shows": {...}}. */
    fun lastActivities(): JSONObject = obj(get("/sync/last_activities"))

    // ----- what Vesper sends ------------------------------------------------------------------------------------------

    /**
     * start, pause or stop (TraktRefs.scrobbleBody). Trakt's answer: its action ("start", "pause", "scrobble" when a stop
     * past 80 % added a play); "duplicate" when that play was just added (409); null for a progress Trakt ignores (422).
     */
    fun scrobble(action: String, body: JSONObject): String? {
        val answer = send("POST", "/scrobble/$action", body, expect = setOf(409, 422))
        return when (answer.status) {
            409 -> "duplicate"
            422 -> null
            else -> (answer.json as? JSONObject)?.optString("action")?.takeIf { it.isNotEmpty() } ?: ""
        }
    }

    /** Plays with when they were watched: {"added": {"movies", "episodes"}, "not_found": {...}}. */
    fun addHistory(body: JSONObject): JSONObject = obj(send("POST", "/sync/history", body))

    fun addRatings(body: JSONObject): JSONObject = obj(send("POST", "/sync/ratings", body))

    fun removeRatings(body: JSONObject): JSONObject = obj(send("POST", "/sync/ratings/remove", body))

    /** Everything the account has watched of [kind] ("movies" or "shows"), the last watched first. Not paged. */
    fun watched(kind: String): JSONArray = array(get("/sync/watched/$kind"))

    /** One page of a paged list, [PAGE] entries at most: its entries, and whether another page follows. */
    fun page(path: String, page: Int, params: Map<String, String> = emptyMap()): Pair<JSONArray, Boolean> {
        val answer = get(path, params + mapOf("page" to page.toString(), "limit" to PAGE.toString()))
        val data = array(answer)
        val pages = answer.headers["x-pagination-page-count"]?.toIntOrNull() ?: 0
        return data to (data.length() > 0 && (if (pages > 0) page < pages else data.length() >= PAGE))
    }

    /** Every page of a paged list, [PAGE] at a time, following X-Pagination-Page-Count (the keeper pauses between them). */
    fun pages(path: String, params: Map<String, String> = emptyMap(), most: Int = MAX_PAGES): JSONArray {
        val found = JSONArray()
        for (number in 1..most) {
            val (data, more) = page(path, number, params)
            for (index in 0 until data.length()) found.put(data.opt(index))
            if (!more) break
        }
        return found
    }

    /** Every episode the account has watched, with its own ids, season and number (no show), in pages. */
    fun watchedEpisodes(): JSONArray = pages(WATCHED_EPISODES)

    /**
     * The account's plays of [kind], the latest first: [{"watched_at", "action", "episode", "show"}]. [itemId]: one item's
     * (its Trakt id), its latest play only.
     */
    fun history(kind: String = "episodes", itemId: String? = null): JSONArray =
        if (itemId != null) array(get("/sync/history/$kind/$itemId", mapOf("page" to "1", "limit" to "1")))
        else pages("/sync/history/$kind")

    /** Every rating of [kind] ("movies", "shows"), in pages. */
    fun ratings(kind: String): JSONArray = pages("/sync/ratings/$kind")

    /**
     * The account's shows airing from [start] (a UTC day, "2026-12-10") for [days] days, read only (Próximamente):
     * [{"first_aired", "episode": {"season", "number"}, "show": {"ids": {"tmdb"}}}].
     */
    fun calendar(start: String, days: Int): JSONArray = array(get("/calendars/my/shows/$start/$days"))

    companion object {
        const val API_HOST = "api.trakt.tv"
        /** The OAuth routes, as Trakt's API document serves them. */
        const val AUTH_HOST = "auth.trakt.tv"
        const val API_VERSION = "2"
        /** The app's redirect URI for a device, as the household's Trakt app was made with it. */
        const val REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob"
        /** Where Trakt sends people today; its answer says it. */
        const val ACTIVATE = "https://trakt.tv/activate"
        /** Milliseconds between two writes: Trakt's AUTHED_API_POST_LIMIT is one a second. */
        const val WRITE_GAP_MS = 1_000L
        /** Trakt's usual most per page. */
        const val PAGE = 250
        /** 50,000 entries of a kind: enough, and never a loop without end. */
        const val MAX_PAGES = 200
        /** The paged lists the keeper reads a page at a time. */
        const val WATCHED_EPISODES = "/sync/watched/episodes"
        const val HISTORY_EPISODES = "/sync/history/episodes"
        const val RATINGS_MOVIES = "/sync/ratings/movies"
        const val RATINGS_SHOWS = "/sync/ratings/shows"

        fun retryAfter(value: String?): Int? = value?.trim()?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
    }
}

/**
 * Trakt's device flow (Kodyfin's trakt.login): a code ([ask]), shown ([show]) until the household approves it at the
 * address Trakt gives, then the token's answer. Polls ([poll]) at Trakt's interval, a second slower after each 429, until
 * the code's own end, ten minutes at most. A moment without Trakt while polling is waited out; anything else stops with
 * [TraktLoginError]. Cancelled with its coroutine ([wait] is a delay).
 */
suspend fun traktLogin(ask: suspend () -> DeviceCode, poll: suspend (String) -> TraktClient.Poll, show: (DeviceCode) -> Unit,
                       wait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
                       clock: () -> Long = System::currentTimeMillis): JSONObject {
    val code = try {
        ask()
    } catch (error: TraktError) {
        throw TraktLoginError(if (error.status == 401 || error.status == 403) "refused" else "unreachable", error.status)
    }
    show(code)
    var interval = code.interval
    val deadline = clock() + minOf(code.expiresIn, LOGIN_MOST_S) * 1000L
    while (true) {
        wait(interval * 1000L)
        if (clock() > deadline) throw TraktLoginError("expired")
        val answer = try {
            poll(code.deviceCode)
        } catch (error: TraktError) {
            if (error.temporary) continue
            throw TraktLoginError("refused", error.status)
        }
        when (answer) {
            is TraktClient.Poll.Token -> return answer.answer
            TraktClient.Poll.Slow -> interval++
            TraktClient.Poll.Pending -> Unit
        }
    }
}

/** A code is polled ten minutes at most, whatever Trakt says. */
const val LOGIN_MOST_S = 600
