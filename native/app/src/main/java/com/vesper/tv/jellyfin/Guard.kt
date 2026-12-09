package com.vesper.tv.jellyfin

import com.vesper.tv.dev.DryRun
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import com.vesper.tv.Out
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy

/**
 * What may leave Vesper through its OkHttp client (Jellyfin's API, its pictures, its streams; Pluto TV's boot and HLS;
 * TMDb; Gemini; Trakt). Reads, GET and HEAD, anywhere but the routes that mark titles, set favourites or user data, or
 * open a session's socket. And an allowlist of writes, each to one host alone ([WRITES]):
 * - Jellyfin's writes the household approved on 8 December 2026, to the configured server's host and port, under its
 *   path, with no query but the rating's likes and a watched mark's date: the playback reports (player/PlayReports.kt:
 *   POST /Sessions/Playing, /Sessions/Playing/Progress, /Sessions/Playing/Stopped), so Seguir viendo, the resume points
 *   and the watched state follow what is watched in Vesper; and the marks a page and its menu set (jellyfin/Marks.kt): a
 *   favourite (POST and DELETE /UserFavoriteItems/{itemId}, Mi lista), a watched mark (POST and DELETE
 *   /UserPlayedItems/{itemId}; with datePlayed, a play brought from Trakt at Trakt's date, trakt/TraktKeeper.kt) and the
 *   like or dislike (POST /UserItems/{itemId}/Rating?likes=, DELETE to take it back).
 * - Trakt's (trakt/; the household's choice of 9 December 2026), by POST on its two hosts alone, with no query
 *   ([TRAKT_WRITES]): on auth.trakt.tv the device sign-in, the token's renewal and Desconectar's revoke; on api.trakt.tv
 *   the scrobbles (start, pause, stop), plays for its history (the catch-up, Ya la he visto) and the ratings, added or
 *   taken back. Its reads (the account's name, its activities, watched lists, history and ratings) are GETs.
 * - A question to Gemini (Ponme al día, ¿Qué me he perdido?): a POST to Google's generateContent route alone, which
 *   holds no Jellyfin address, token or id.
 * - YouTube's reads, which its internal API (InnerTube) asks by POST (youtube/, trailer/, music/; the household's choice
 *   of 8 December 2026): a video's player answer, what comes next, a page, a search, a visitor's id, the account menu
 *   (its name, which Música leaves out of YouTube Music's lines), on YouTube's and
 *   YouTube Music's hosts alone; and the streams' own requests to googlevideo (POST /videoplayback, as YouTube's apps
 *   ask for their bytes). Nothing that writes to an account: no like, playlist, subscription, feedback or setting.
 *   What plays counts in YouTube Music's history through its GET ping, as the household wants.
 * - The first-run wizard's sign-in (setup/; 9 December 2026), to the Jellyfin it is signing into alone ([SIGN_IN]).
 *
 * Everything else fails here, whatever the code above it does: user data, /Sessions/Capabilities, the socket, the
 * legacy /Users/{userId}/... routes, any other POST, PUT or DELETE, a write to another host.
 *
 * The PC's dry run ([DryRun]) answers here, unsent, every write to Jellyfin and every Trakt write that changes the
 * account (the scrobbles, the history, the ratings, the revoke): the sign-in's own requests change nothing and go,
 * Trakt's and Jellyfin's ([SIGN_IN]) alike.
 */
class Guard(
    /**
     * The Jellyfin the first-run wizard is signing into (setup/SignInTarget), null while it is not: its sign-in goes to
     * that one alone. First, so that a trailing lambda (Guard { ... }) stays the configured server's.
     */
    private val signIn: () -> String? = { null },
    /** The configured Jellyfin server's address (Config.server), null while none is: the reports go to its host only. */
    private val jellyfin: () -> String? = { null },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val write = request.method != "GET" && request.method != "HEAD"
        val home = if (write) Home.of(jellyfin()) else null
        val target = if (write) Home.of(signIn()) else null
        verdict(request.method, url.encodedPath, url.host, url.port, url.encodedQuery, home, target)?.let { why ->
            Out.w("guard refused ${request.method} ${masked(url.encodedPath)}: $why")
            throw IOException("Vesper never sends this: $why")
        }
        // The PC's emulator (DryRun): a write to Jellyfin, or one to the Trakt account, is logged and answered here, never
        // sent; the sign-in changes nothing and goes, as Trakt's does
        val signingIn = target != null && allowed(SIGN_IN, request.method, url.encodedPath, url.host, url.port,
            url.encodedQuery, target)
        val jellyfinWrite = !signingIn && home != null && url.host == home.host && url.port == home.port
        if (DryRun.on && (jellyfinWrite || traktAccountWrite(request.method, url.host, url.encodedPath))) {
            Out.i("dry run: not sent ${request.method} ${masked(url.encodedPath)}" + if (jellyfinWrite) "" else " (Trakt)")
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(204).message("dry run")
                .body(ByteArray(0).toResponseBody(null)).build()
        }
        return chain.proceed(request)
    }

    /** The configured Jellyfin server: its host, its port and the path its routes start under ("" at the root). */
    data class Home(val host: String, val port: Int, val base: String) {
        companion object {
            fun of(address: String?): Home? =
                address?.toHttpUrlOrNull()?.let { Home(it.host, it.port, it.encodedPath.trimEnd('/')) }
        }
    }

    /** A write Jellyfin may hear: its method, its route under the server's base path, and the query names it may carry. */
    class Write(val method: String, val route: String, val query: Set<String> = emptySet()) {
        val pattern = Regex(Regex.escape(route).replace("{itemId}", "\\E[0-9a-fA-F-]{32,36}\\Q"), RegexOption.IGNORE_CASE)
    }

    companion object {
        private val NEVER = listOf(
            "/sessions/playing", // playback start, progress, stopped: writes alone, and only as WRITES says
            "/sessions/capabilities",
            "/playeditems", "/userplayeditems", // watched marks
            "/userfavoriteitems", "/userdata", // favourites, user data
            "/socket", // the session's web socket
        )

        /** The writes Jellyfin may hear, on its configured host alone (Server.kt; check_routes.py checks each). */
        val WRITES = listOf(
            // The playback reports (player/PlayReports.kt)
            Write("POST", "/Sessions/Playing"),
            Write("POST", "/Sessions/Playing/Progress"),
            Write("POST", "/Sessions/Playing/Stopped"),
            // Mi lista's heart and Me encanta's favourite
            Write("POST", "/UserFavoriteItems/{itemId}"),
            Write("DELETE", "/UserFavoriteItems/{itemId}"),
            // Marcar como vista, and taken back; a play brought from Trakt, at its date (datePlayed)
            Write("POST", "/UserPlayedItems/{itemId}", setOf("datePlayed")),
            Write("DELETE", "/UserPlayedItems/{itemId}"),
            // Valorar: No me gusta and Me gusta (likes false or true), and taken back
            Write("POST", "/UserItems/{itemId}/Rating", setOf("likes")),
            Write("DELETE", "/UserItems/{itemId}/Rating"),
        )

        /**
         * The first-run wizard's sign-in (setup/; 9 December 2026), by POST with no query, to the Jellyfin it is signing
         * into alone (the Guard's signIn: set while the wizard waits on that server, null otherwise): Quick Connect's
         * request for a code, the token once the household approved that code on the phone, and the user name and password
         * where Quick Connect is off. They sign in; they change none of the household's data. Approving a code
         * (/QuickConnect/Authorize) is a signed-in user's, on the phone: never Vesper's. Its reads (GET /System/Info/Public,
         * /QuickConnect/Enabled, /QuickConnect/Connect) go as reads do. check_routes.py checks each against the server.
         */
        val SIGN_IN = listOf(
            Write("POST", "/QuickConnect/Initiate"),
            Write("POST", "/Users/AuthenticateWithQuickConnect"),
            Write("POST", "/Users/AuthenticateByName"),
        )

        /** Gemini's host and the one route a question takes there (ai/Gemini.kt). */
        const val GEMINI_HOST = "generativelanguage.googleapis.com"
        private val GEMINI_ASK = Regex("/v1beta/models/[a-z0-9.-]+:generateContent")

        /** YouTube's InnerTube hosts (NewPipe Extractor's and music/InnerTube.kt's) and the reads asked there. */
        val YOUTUBE_HOSTS = setOf("www.youtube.com", "youtubei.googleapis.com", "music.youtube.com")
        private val YOUTUBE_READS =
            Regex("/youtubei/v1/(player|next|browse|search|visitor_id|guide|music/get_search_suggestions|account/account_menu)")
        /** Where a video's bytes come from: its stream hosts' one route. */
        private const val STREAM_HOST = ".googlevideo.com"

        /** Trakt's API and its OAuth host (trakt/TraktApi.kt). */
        const val TRAKT_API = "api.trakt.tv"
        const val TRAKT_AUTH = "auth.trakt.tv"

        /**
         * The writes Trakt may hear, by POST with no query, each on its host (check_routes.py checks them against Trakt's
         * API document): the device sign-in, its polling, the token's renewal and Desconectar's revoke; the scrobbles, plays
         * for the history and the ratings.
         */
        val TRAKT_WRITES = mapOf(
            TRAKT_AUTH to Regex("/oauth/(device/code|device/token|token|revoke)"),
            TRAKT_API to Regex("/scrobble/(start|pause|stop)|/sync/history|/sync/ratings(/remove)?"),
        )

        /** Of those, what changes the account, which the dry run keeps: all but the sign-in's and the renewal's. */
        private val TRAKT_ACCOUNT = Regex("/scrobble/(start|pause|stop)|/sync/history|/sync/ratings(/remove)?|/oauth/revoke")

        /** Whether a request writes to the Trakt account (a scrobble, a play, a rating, the revoke). */
        fun traktAccountWrite(method: String, host: String, path: String): Boolean =
            method == "POST" && (host == TRAKT_API || host == TRAKT_AUTH) && TRAKT_ACCOUNT.matches(path)

        private val ID = Regex("[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}")

        /** A path for the log: ids out. */
        fun masked(path: String): String = ID.replace(path, "{id}")

        /**
         * Null when the request may go; else why not. [host], [port] and [query]: the request's; [home]: the configured
         * Jellyfin server, for its writes (none without one); [signIn]: the one the wizard signs into, for [SIGN_IN].
         */
        fun verdict(method: String, path: String, host: String = "", port: Int = -1, query: String? = null,
                    home: Home? = null, signIn: Home? = null): String? {
            if (signIn != null && allowed(SIGN_IN, method, path, host, port, query, signIn)) return null
            if (method == "POST" && host == GEMINI_HOST && GEMINI_ASK.matches(path)) return null
            if (method == "POST" && host in YOUTUBE_HOSTS && YOUTUBE_READS.matches(path)) return null
            if (method == "POST" && host.endsWith(STREAM_HOST) && path == "/videoplayback") return null
            if (method == "POST" && query.isNullOrEmpty() && TRAKT_WRITES[host]?.matches(path) == true) return null
            if (home != null && allowed(WRITES, method, path, host, port, query, home)) return null
            if (method != "GET" && method != "HEAD") {
                return "only reads, Jellyfin's approved writes, Gemini's question, YouTube's reads and Trakt's few writes " +
                    "leave Vesper ($method)"
            }
            val lower = path.lowercase()
            return NEVER.firstOrNull { lower.contains(it) }?.let { "no marks, favourites, user data, capabilities or sockets ($it)" }
        }

        /** Whether [writes] has this request, sent to [home]'s host and port, under its path, with only its query names. */
        private fun allowed(writes: List<Write>, method: String, path: String, host: String, port: Int, query: String?,
                            home: Home): Boolean {
            if (!host.equals(home.host, ignoreCase = true) || port != home.port) return false
            if (!path.startsWith(home.base)) return false
            val route = path.substring(home.base.length)
            val names = query?.takeIf { it.isNotEmpty() }?.split('&')?.map { it.substringBefore('=') }.orEmpty()
            return writes.any { write -> write.method == method && write.pattern.matches(route) && write.query.containsAll(names) }
        }
    }

    /**
     * Plain http within the home network alone (the first-run wizard's choice, 9 December 2026). A Jellyfin found on the
     * home network answers at its own address over http (its discovery gives http://<address>:8096), so Android's policy
     * lets cleartext through (res/xml/network_security.xml), and this keeps it to the home network whatever the name: the
     * connection's own address must be private (RFC 1918, IPv6's unique local), link-local or the device itself, reached
     * directly. Anything else over http fails here before a byte of the request leaves, a token or a password with it. A
     * network interceptor, after the connection is made: it sees each one, a redirect's too.
     */
    object HomeNetworkOnly : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (!request.url.isHttps) {
                val route = chain.connection()?.route()
                if (route == null || route.proxy.type() != Proxy.Type.DIRECT || !homeNetwork(route.socketAddress.address)) {
                    Out.w("guard refused plain http outside the home network")
                    throw CleartextRefused()
                }
            }
            return chain.proceed(request)
        }

        /** Whether [address] lies on the home network: private, link-local or this device. */
        fun homeNetwork(address: InetAddress?): Boolean = when (address) {
            is Inet4Address -> address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress
            // fc00::/7, the unique local addresses, besides link-local and loopback
            is Inet6Address -> address.isLinkLocalAddress || address.isLoopbackAddress ||
                (address.address[0].toInt() and 0xFE) == 0xFC
            else -> false
        }
    }

    /** Plain http outside the home network: never sent ([HomeNetworkOnly]). */
    class CleartextRefused : IOException("Vesper sends plain http only within the home network")
}
