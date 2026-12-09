package com.vesper.tv.jellyfin

import com.vesper.tv.dev.DryRun
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import com.vesper.tv.Out
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * What may leave Vesper through its OkHttp client (Jellyfin's API, its pictures, its streams; Pluto TV's boot and HLS;
 * TMDb; Gemini). Reads, GET and HEAD, anywhere but the routes that mark titles, set favourites or user data, or open
 * a session's socket. And an allowlist of writes, each to one host alone ([WRITES]):
 * - Jellyfin's writes the household approved on 8 December 2026, to the configured server's host and port, under its
 *   path, with no query but the rating's likes: the playback reports (player/PlayReports.kt: POST /Sessions/Playing,
 *   /Sessions/Playing/Progress, /Sessions/Playing/Stopped), so Seguir viendo, the resume points and the watched state
 *   follow what is watched in Vesper; and the marks a page and its menu set (jellyfin/Marks.kt): a favourite (POST and
 *   DELETE /UserFavoriteItems/{itemId}, Mi lista), a watched mark (POST and DELETE /UserPlayedItems/{itemId}) and the
 *   like or dislike (POST /UserItems/{itemId}/Rating?likes=, DELETE to take it back).
 * - A question to Gemini (Ponme al día, ¿Qué me he perdido?): a POST to Google's generateContent route alone, which
 *   holds no Jellyfin address, token or id.
 * - YouTube's reads, which its internal API (InnerTube) asks by POST (youtube/, trailer/, music/; the household's choice
 *   of 8 December 2026): a video's player answer, what comes next, a page, a search, a visitor's id, the account menu
 *   (its name, which Música leaves out of YouTube Music's lines), on YouTube's and
 *   YouTube Music's hosts alone; and the streams' own requests to googlevideo (POST /videoplayback, as YouTube's apps
 *   ask for their bytes). Nothing that writes to an account: no like, playlist, subscription, feedback or setting.
 *   What plays counts in YouTube Music's history through its GET ping, as the household wants.
 *
 * Everything else fails here, whatever the code above it does: user data, /Sessions/Capabilities, the socket, the
 * legacy /Users/{userId}/... routes, any other POST, PUT or DELETE, a write to another host. Nothing goes to Trakt.
 */
class Guard(
    /** The configured Jellyfin server's address (Config.server), null while none is: the reports go to its host only. */
    private val jellyfin: () -> String? = { null },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val home = if (request.method == "GET" || request.method == "HEAD") null else Home.of(jellyfin())
        verdict(request.method, url.encodedPath, url.host, url.port, url.encodedQuery, home)?.let { why ->
            Out.w("guard refused ${request.method} ${masked(url.encodedPath)}: $why")
            throw IOException("Vesper never sends this: $why")
        }
        // The PC's emulator (DryRun): a write to Jellyfin is logged and answered here, never sent
        if (DryRun.on && home != null && url.host == home.host && url.port == home.port) {
            Out.i("dry run: not sent ${request.method} ${masked(url.encodedPath)}")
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
            // Marcar como vista, and taken back
            Write("POST", "/UserPlayedItems/{itemId}"),
            Write("DELETE", "/UserPlayedItems/{itemId}"),
            // Valorar: No me gusta and Me gusta (likes false or true), and taken back
            Write("POST", "/UserItems/{itemId}/Rating", setOf("likes")),
            Write("DELETE", "/UserItems/{itemId}/Rating"),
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

        private val ID = Regex("[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}")

        /** A path for the log: ids out. */
        fun masked(path: String): String = ID.replace(path, "{id}")

        /**
         * Null when the request may go; else why not. [host], [port] and [query]: the request's; [home]: the configured
         * Jellyfin server, for its writes (none without one).
         */
        fun verdict(method: String, path: String, host: String = "", port: Int = -1, query: String? = null,
                    home: Home? = null): String? {
            if (method == "POST" && host == GEMINI_HOST && GEMINI_ASK.matches(path)) return null
            if (method == "POST" && host in YOUTUBE_HOSTS && YOUTUBE_READS.matches(path)) return null
            if (method == "POST" && host.endsWith(STREAM_HOST) && path == "/videoplayback") return null
            if (home != null && jellyfinWrite(method, path, host, port, query, home)) return null
            if (method != "GET" && method != "HEAD") {
                return "only reads, Jellyfin's approved writes, Gemini's question and YouTube's reads leave Vesper ($method)"
            }
            val lower = path.lowercase()
            return NEVER.firstOrNull { lower.contains(it) }?.let { "no marks, favourites, user data, capabilities or sockets ($it)" }
        }

        private fun jellyfinWrite(method: String, path: String, host: String, port: Int, query: String?, home: Home): Boolean {
            if (!host.equals(home.host, ignoreCase = true) || port != home.port) return false
            if (!path.startsWith(home.base)) return false
            val route = path.substring(home.base.length)
            val names = query?.takeIf { it.isNotEmpty() }?.split('&')?.map { it.substringBefore('=') }.orEmpty()
            return WRITES.any { write -> write.method == method && write.pattern.matches(route) && write.query.containsAll(names) }
        }
    }
}
