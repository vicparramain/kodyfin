package com.kodyfin.home.jellyfin

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** One request to Jellyfin: documented routes only (tools/check_routes.py checks each one). */
data class Request(
    val method: String,
    val path: String,
    val params: List<Pair<String, String>> = emptyList(),
    val body: String? = null,
) {
    fun target(): String =
        path + if (params.isEmpty()) "" else "?" + params.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }

    companion object {
        fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    }
}

/**
 * The routes the launcher uses. The Seguir viendo trio asks what Kodyfin's plugin asks
 * (kodyfin.jellyfin.Client.resume, next_up and played), so both see the same row.
 */
object Routes {
    /** DateCreated dates a next episode's arrival; ProviderIds tell two copies of a film apart. */
    const val FIELDS = "DateCreated,ProviderIds"
    const val LIMIT = 20

    fun publicInfo() = Request("GET", "/System/Info/Public")
    fun quickConnectEnabled() = Request("GET", "/QuickConnect/Enabled")
    fun quickConnectInitiate() = Request("POST", "/QuickConnect/Initiate")
    fun quickConnectState(secret: String) = Request("GET", "/QuickConnect/Connect", listOf("secret" to secret))
    fun authenticateWithQuickConnect(secret: String) = Request(
        "POST", "/Users/AuthenticateWithQuickConnect", body = JSONObject().put("Secret", secret).toString(),
    )

    fun me() = Request("GET", "/Users/Me")

    fun resume(userId: String, limit: Int = LIMIT) = Request(
        "GET", "/UserItems/Resume", listOf(
            "userId" to userId, "limit" to "$limit", "mediaTypes" to "Video", "fields" to FIELDS,
            "enableUserData" to "true", "imageTypeLimit" to "1",
        ),
    )

    fun nextUp(userId: String, since: String, limit: Int = LIMIT) = Request(
        "GET", "/Shows/NextUp", listOf(
            "userId" to userId, "limit" to "$limit", "fields" to FIELDS, "enableResumable" to "false",
            "enableRewatching" to "false", "enableUserData" to "true", "imageTypeLimit" to "1",
            "nextUpDateCutoff" to since,
        ),
    )

    /** The episodes watched last, which date each next episode by its series' last play. */
    fun playedEpisodes(userId: String, limit: Int = ContinueWatching.PLAYED_WINDOW) = Request(
        "GET", "/Items", listOf(
            "userId" to userId, "recursive" to "true", "includeItemTypes" to "Episode", "isPlayed" to "true",
            "sortBy" to "DatePlayed,SortName", "sortOrder" to "Descending,Ascending", "startIndex" to "0",
            "limit" to "$limit", "enableImages" to "false", "enableUserData" to "true",
            "enableTotalRecordCount" to "false",
        ),
    )

    /** An image resized by Jellyfin. A public route: the URL carries no token. */
    fun imageUrl(base: String, itemId: String, type: String, tag: String, index: Int?, size: ImageSize): String {
        val path = "/Items/$itemId/Images/$type" + (index?.let { "/$it" } ?: "")
        val params = listOf("tag" to tag, "quality" to "90") + size.params()
        return base.trimEnd('/') + Request("GET", path, params).target()
    }
}

/** Pictures no larger than they are drawn: fill* covers a box (Kodyfin's present.LANDSCAPE). */
data class ImageSize(val fillWidth: Int, val fillHeight: Int) {
    fun params() = listOf("fillWidth" to "$fillWidth", "fillHeight" to "$fillHeight")

    companion object {
        /** Landscape cards of 352x198 at 1080p, zoomed 1.06 on focus, with headroom. */
        val LANDSCAPE = ImageSize(480, 270)
    }
}

class JellyfinException(message: String, val status: Int? = null) : IOException(message)

/** Who is asking: Jellyfin's MediaBrowser authorization (no token until Quick Connect signs in). */
data class Identity(
    val client: String,
    val device: String,
    val deviceId: String,
    val version: String,
    val token: String? = null,
) {
    fun header(): String {
        fun clean(value: String) = value.replace("\"", "").replace(",", " ")
        val parts = listOf(
            "Client=\"${clean(client)}\"", "Device=\"${clean(device)}\"",
            "DeviceId=\"${clean(deviceId)}\"", "Version=\"${clean(version)}\"",
        ) + listOfNotNull(token?.let { "Token=\"$it\"" })
        return "MediaBrowser " + parts.joinToString(", ")
    }
}

class JellyfinClient(base: String, val identity: Identity, private val timeoutMs: Int = 15_000) {
    val base: String = base.trimEnd('/')

    /** The answer: a JSONObject, a JSONArray, a Boolean, or null for an empty body. */
    fun send(request: Request): Any? {
        val connection = URL(base + request.target()).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = request.method
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.setRequestProperty("Authorization", identity.header())
            connection.setRequestProperty("Accept", "application/json")
            if (request.body != null || request.method == "POST") {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write((request.body ?: "").toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            if (status >= 400) throw JellyfinException("${request.method} ${request.path}: HTTP $status", status)
            val text = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            return parse(text)
        } finally {
            connection.disconnect()
        }
    }

    fun get(request: Request): JSONObject =
        send(request) as? JSONObject ?: throw JellyfinException("${request.path}: not an object")

    // ----- Quick Connect: the code is typed in another Jellyfin app, which approves it -----

    data class Code(val secret: String, val code: String)
    data class SignedIn(val token: String, val userId: String, val userName: String)

    fun serverName(): String = get(Routes.publicInfo()).str("ServerName") ?: ""
    fun quickConnectEnabled(): Boolean = send(Routes.quickConnectEnabled()) == true
    fun initiate(): Code = get(Routes.quickConnectInitiate()).let {
        Code(it.str("Secret") ?: throw JellyfinException("no secret"), it.str("Code") ?: "")
    }

    fun approved(secret: String): Boolean = get(Routes.quickConnectState(secret)).optBoolean("Authenticated")
    fun authenticate(secret: String): SignedIn = get(Routes.authenticateWithQuickConnect(secret)).let {
        val user = it.optJSONObject("User") ?: JSONObject()
        SignedIn(it.str("AccessToken") ?: throw JellyfinException("no token"), user.str("Id") ?: "", user.str("Name") ?: "")
    }

    companion object {
        fun parse(text: String): Any? {
            val trimmed = text.trim()
            return when {
                trimmed.isEmpty() -> null
                trimmed.startsWith("{") -> JSONObject(trimmed)
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed == "true" -> true
                trimmed == "false" -> false
                else -> trimmed
            }
        }
    }
}

/** Seguir viendo from Jellyfin, as Kodyfin's Inicio lists it (router.continue_entries). */
class SeguirViendo(private val client: JellyfinClient, private val userId: String) {
    fun load(now: Instant = Instant.now()): List<ContinueWatching.Entry> {
        val since = DateTimeFormatter.ISO_INSTANT.format(
            now.minus(ContinueWatching.CUTOFF_DAYS, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS),
        )
        // The three requests together: the played window is the slowest (about half a second)
        val pool = Executors.newFixedThreadPool(3)
        try {
            val resume = pool.submit(Callable { MediaItem.list(client.send(Routes.resume(userId))) })
            val nextUp = pool.submit(Callable { MediaItem.list(client.send(Routes.nextUp(userId, since))) })
            val played = pool.submit(Callable {
                // The row still shows without it, in the server's orders
                try { MediaItem.list(client.send(Routes.playedEpisodes(userId))) } catch (e: IOException) { emptyList() }
            })
            val merged = ContinueWatching.merge(
                resume.get(), nextUp.get(), Routes.LIMIT, played = played.get(),
                since = ContinueWatching.moment(since),
            )
            return oneCopyEach(merged)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause as? IOException) ?: IOException(e.cause)
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
        /** A film started in two libraries' copies shows once, its latest play (Kodyfin's
         *  one_copy_each, which goes by its server index: here by the film's TMDb or IMDb id). */
        fun oneCopyEach(entries: List<ContinueWatching.Entry>): List<ContinueWatching.Entry> {
            val seen = HashSet<String>()
            return entries.filter { entry ->
                val item = entry.item
                if (!item.isMovie) return@filter true
                val key = item.providerIds["Tmdb"]?.let { "tmdb:$it" } ?: item.providerIds["Imdb"]?.let { "imdb:$it" }
                key == null || seen.add(key)
            }
        }
    }
}
