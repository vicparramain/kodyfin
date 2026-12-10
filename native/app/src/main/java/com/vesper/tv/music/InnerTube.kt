package com.vesper.tv.music

import com.vesper.tv.Out
import com.vesper.tv.jellyfin.Guard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest

/** A request YouTube Music refused or could not answer; [signedOut] when it no longer takes the household's cookies. */
class MusicException(val code: Int, val signedOut: Boolean = false) : IOException("youtube music answered $code")

/** What became of a like ([InnerTube.like]): YouTube Music took it, or the PC's dry run kept it unsent. */
enum class LikeSent { SENT, KEPT }

/**
 * YouTube Music's internal API (InnerTube), as its web app asks it (the WEB_REMIX client), signed in with the
 * household's cookies when there are some ([MusicAuth]): Para ti, the library, a page, a search, a queue, a song's lyrics
 * and its history's ping; and one write, a song's Me gusta ([like]). The Guard lets only these routes through
 * (jellyfin/Guard.kt's YouTube reads and [Guard.youtubeLike]): nothing else here saves or changes anything of the
 * account. Not YouTube's public API: it may change without notice (the household's choice, 8 December 2026). The log
 * names routes and codes, never a query, an id or a cookie.
 */
class InnerTube(private val http: OkHttpClient, private val account: () -> MusicAccount?) {

    /** The visitor's id YouTube gives an anonymous session, kept for this process (continuations need the same one). */
    @Volatile
    private var visitor: String? = null

    suspend fun home(): JSONObject = post("browse", JSONObject().put("browseId", "FEmusic_home"))

    suspend fun browse(browseId: String, params: String? = null): JSONObject =
        post("browse", JSONObject().put("browseId", browseId).apply { params?.let { put("params", it) } })

    /**
     * A page as anyone in Spain sees it, without the household's cookies: YouTube Music's Pódcasts, which answers the
     * household's account with a 404 (the TV's probe, 10 December 2026) and anyone with its rows.
     */
    suspend fun browseAsAnyone(browseId: String): JSONObject =
        post("browse", JSONObject().put("browseId", browseId), anonymous = true)

    /** More of a browse answer (Para ti's rows, a playlist's songs, a library page). */
    suspend fun more(token: String): JSONObject = post("browse", JSONObject().put("continuation", token))

    suspend fun search(query: String, params: String?): JSONObject =
        post("search", JSONObject().put("query", query).apply { params?.let { put("params", it) } })

    /** What plays after [videoId] (a song's radio with [playlistId] "RDAMVM…"), or a playlist's songs from one of them. */
    suspend fun next(videoId: String?, playlistId: String?, params: String? = null): JSONObject =
        post("next", JSONObject().put("isAudioOnly", true).put("enablePersistentPlaylistPanel", true)
            .put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL").apply {
                videoId?.let { put("videoId", it) }
                playlistId?.let { put("playlistId", it) }
                params?.let { put("params", it) }
            })

    /** More of a queue (a radio goes on as long as it is asked). */
    suspend fun nextMore(token: String, playlistId: String?): JSONObject =
        post("next", JSONObject().put("continuation", token).put("isAudioOnly", true).put("enablePersistentPlaylistPanel", true)
            .apply { playlistId?.let { put("playlistId", it) } })

    /** The account menu (signed in): the account's name, which Música leaves out of YouTube Music's lines (AccountWords). */
    suspend fun accountMenu(): JSONObject = post("account/account_menu", JSONObject())

    /** A song's lyrics' page: with [timed], as YouTube Music's Android app asks it, which gets them line by line in time. */
    suspend fun lyrics(browseId: String, timed: Boolean): JSONObject =
        post("browse", JSONObject().put("browseId", browseId), client = if (timed) ANDROID else WEB)

    /**
     * A song's player answer as the account's, for its history's ping alone (its streams come from NewPipe's): [sts] is
     * the player code's signature timestamp, without which YouTube Music answers that it cannot be played.
     */
    suspend fun player(videoId: String, playlistId: String?, sts: Int?): JSONObject =
        post("player", JSONObject().put("videoId", videoId).apply {
            playlistId?.let { put("playlistId", it) }
            sts?.let { put("playbackContext", JSONObject().put("contentPlaybackContext", JSONObject().put("signatureTimestamp", it))) }
        })

    /**
     * A play in the account's history: the player answer's ping, asked by GET on YouTube Music's host as its web app does
     * (Metrolist's registerPlayback), with the play's own [cpn].
     */
    suspend fun ping(url: String, cpn: String, playlistId: String?) = withContext(Dispatchers.IO) {
        val parsed = url.replace("https://s.youtube.com", "https://music.youtube.com").toHttpUrl().newBuilder()
            .addQueryParameter("ver", "2").addQueryParameter("c", WEB.name).addQueryParameter("cpn", cpn)
            .apply { playlistId?.let { addQueryParameter("list", it) } }.build()
        val request = Request.Builder().url(parsed).get().apply { headers(this, WEB) }.build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) Out.i("music: the history's ping answered ${response.code}")
        }
    }

    /**
     * A song liked, or its like taken back ([liked] false): YouTube Music's own Me gusta (like/like, like/removelike, as
     * its web app sends them, the song as the target), which puts the song in the account's «Canciones que te gustan»
     * (the LM list) or takes it out. Signed in only: signed out it is never sent. [LikeSent.KEPT] where the PC's dry run
     * answered in YouTube's place; a refusal throws [MusicException].
     */
    suspend fun like(videoId: String, liked: Boolean): LikeSent = withContext(Dispatchers.IO) {
        val signed = account() ?: throw MusicException(0, signedOut = true)
        val body = JSONObject().put("target", JSONObject().put("videoId", videoId))
        if (exchange(if (liked) "like/like" else "like/removelike", body, WEB, signed) == null) LikeSent.KEPT else LikeSent.SENT
    }

    private suspend fun post(endpoint: String, body: JSONObject, client: Client = WEB, anonymous: Boolean = false): JSONObject =
        withContext(Dispatchers.IO) {
        val signed = if (anonymous) null else account()
        // Only a write meets the dry run: a read always has its answer
        val text = exchange(endpoint, body, client, signed) ?: throw MusicException(0)
        val answer = try {
            JSONObject(text)
        } catch (e: JSONException) {
            Out.i("music: $endpoint failed (${e.javaClass.simpleName})")
            throw MusicException(0)
        }
        // The anonymous visitor's id, kept only while no account is signed in (continuations need the same one)
        if (signed == null && (!anonymous || account() == null)) {
            answer.optJSONObject("responseContext")?.optString("visitorData")?.takeIf { it.isNotEmpty() }?.let { visitor = it }
        }
        answer
    }

    /**
     * One call to InnerTube as [signed]'s (or anyone's): the answer's text, or null where the PC's dry run answered in
     * YouTube's place (the Guard's 204 "dry run", which has no body: a like alone). A refusal, or no answer, throws
     * [MusicException].
     */
    private suspend fun exchange(endpoint: String, body: JSONObject, client: Client, signed: MusicAccount?): String? =
        withContext(Dispatchers.IO) {
            val context = JSONObject().put("client", JSONObject()
                .put("clientName", client.name).put("clientVersion", client.version).put("hl", "es").put("gl", "ES")
                .apply {
                    (signed?.visitorData ?: visitor)?.let { put("visitorData", it) }
                    if (client == ANDROID) put("androidSdkVersion", 30).put("osName", "Android").put("osVersion", "11")
                })
                .put("user", JSONObject().put("lockedSafetyMode", false).apply {
                    // The account (or its brand page) speaks as itself: the data sync id's first part (Metrolist's onBehalfOfUser)
                    signed?.dataSyncId?.substringBefore("||")?.takeIf { it.isNotEmpty() }?.let { put("onBehalfOfUser", it) }
                })
            body.put("context", context)
            val request = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
                .post(body.toString().toRequestBody(JSON))
                .apply { headers(this, client, signed) }
                .build()
            call(endpoint, request, signed)
        }

    /** [request] sent: its answer's text, or null for the dry run's (an empty 204 the Guard made: nothing was sent). */
    private fun call(endpoint: String, request: Request, signed: MusicAccount?): String? {
        try {
            http.newCall(request).execute().use { response ->
                if (response.code == 204 && response.message == Guard.DRY_RUN) return null
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Out.i("music: $endpoint answered ${response.code}")
                    throw MusicException(response.code, signedOut = signed != null && (response.code == 401 || response.code == 403))
                }
                return text
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: MusicException) {
            throw e
        } catch (e: Exception) {
            Out.i("music: $endpoint failed (${e.javaClass.simpleName})")
            throw MusicException(0)
        }
    }

    /** The headers of YouTube Music's web app, with the account's cookies and their hash where it is signed in. */
    private fun headers(builder: Request.Builder, client: Client, signed: MusicAccount? = account()) {
        builder.header("User-Agent", client.agent)
            .header("Origin", ORIGIN).header("Referer", "$ORIGIN/")
            .header("X-YouTube-Client-Name", client.id).header("X-YouTube-Client-Version", client.version)
            .header("Accept-Language", "es-ES,es;q=0.9")
        val visitorId = signed?.visitorData ?: visitor
        visitorId?.let { builder.header("X-Goog-Visitor-Id", it) }
        if (signed != null) {
            builder.header("Cookie", signed.cookie).header("X-Goog-AuthUser", "0").header("X-Origin", ORIGIN)
            MusicAuth.authorization(signed.cookie, ORIGIN, System.currentTimeMillis() / 1000)?.let { builder.header("Authorization", it) }
        }
    }

    /** An InnerTube client: its name and number, version and agent. */
    private class Client(val name: String, val id: String, val version: String, val agent: String)

    companion object {
        const val ORIGIN = "https://music.youtube.com"
        private val JSON = "application/json".toMediaType()

        /** YouTube Music's web app, the version NewPipe Extractor 0.27.1 names (November 2026). */
        private val WEB = Client("WEB_REMIX", "67", "1.20260804.16.00",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0")
        /** YouTube Music's Android app, for lyrics line by line in time (ytmusicapi's get_lyrics with timestamps). */
        private val ANDROID = Client("ANDROID_MUSIC", "21", "7.21.50",
            "com.google.android.apps.youtube.music/7.21.50 (Linux; U; Android 11) gzip")

        /** A play's own id (cpn): 16 characters of YouTube's 64. */
        fun cpn(random: java.util.Random = java.util.Random()): String {
            val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
            return (1..16).map { alphabet[random.nextInt(64)] }.joinToString("")
        }
    }
}

/**
 * The household's YouTube Music session: the cookies Google set as they signed in on the TV (never shown, never logged),
 * the visitor's data and data sync id the page named, and the account's name where it said it.
 */
data class MusicAccount(val cookie: String, val visitorData: String?, val dataSyncId: String?, val name: String? = null) {
    override fun toString(): String = "MusicAccount(${cookie.length} chars of cookies, named=${name != null})"
}

/** How a signed-in request proves the session (SAPISIDHASH, as YouTube's web apps send it). Pure, tested. */
object MusicAuth {
    /** The cookie that signs the hash: SAPISID, else its secure twins. */
    fun sapisid(cookie: String): String? {
        val parts = cookie.split(';').map { it.trim() }.mapNotNull { part ->
            val at = part.indexOf('=')
            if (at <= 0) null else part.substring(0, at) to part.substring(at + 1)
        }.toMap()
        return parts["SAPISID"] ?: parts["__Secure-3PAPISID"] ?: parts["__Secure-1PAPISID"]
    }

    /** "SAPISIDHASH <time>_<sha1 of time, SAPISID and origin>", or null where the cookies have no SAPISID (signed out). */
    fun authorization(cookie: String, origin: String, now: Long): String? {
        val sapisid = sapisid(cookie) ?: return null
        val digest = MessageDigest.getInstance("SHA-1").digest("$now $sapisid $origin".toByteArray())
        return "SAPISIDHASH ${now}_" + digest.joinToString("") { "%02x".format(it) }
    }

    /** Whether cookies are a signed-in session's: SAPISID and one of Google's session ids. */
    fun signedIn(cookie: String?): Boolean =
        cookie != null && sapisid(cookie) != null && Regex("(^|;\\s*)(__Secure-3PSID|SID)=").containsMatchIn(cookie)
}
