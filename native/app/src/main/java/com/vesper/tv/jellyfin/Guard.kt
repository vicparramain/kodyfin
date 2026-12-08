package com.vesper.tv.jellyfin

import com.vesper.tv.Out
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * The spike reads and never writes: every request through Vesper's OkHttp client (Jellyfin's API,
 * its pictures, its streams; Pluto TV's boot and HLS) must be a GET or a HEAD, and none may reach the
 * routes that report playback, mark titles, set favourites or open a session's socket. So the
 * household's watch history cannot change, whatever the code above it does: the request fails here.
 * The one write that leaves is a question to Gemini (Ponme al día, ¿Qué me he perdido?): a POST to
 * Google's generateContent route alone, which holds no Jellyfin address, token or id.
 */
class Guard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        verdict(request.method, request.url.encodedPath, request.url.host)?.let { why ->
            Out.w("guard refused ${request.method} ${request.url.encodedPath}: $why")
            throw IOException("Vesper's spike never writes to the server: $why")
        }
        return chain.proceed(request)
    }

    companion object {
        private val NEVER = listOf(
            "/sessions/playing", // playback start, progress, stopped
            "/sessions/capabilities",
            "/playeditems", "/userplayeditems", // watched marks
            "/userfavoriteitems", "/userdata", // favourites, user data
            "/socket", // the session's web socket
        )

        /** Gemini's host and the one route a question takes there (ai/Gemini.kt). */
        const val GEMINI_HOST = "generativelanguage.googleapis.com"
        private val GEMINI_ASK = Regex("/v1beta/models/[a-z0-9.-]+:generateContent")

        /** Null when the request may go; else why not. [host]: the request's, for Gemini's one exception. */
        fun verdict(method: String, path: String, host: String = ""): String? {
            if (method == "POST" && host == GEMINI_HOST && GEMINI_ASK.matches(path)) return null
            if (method != "GET" && method != "HEAD") return "only GET and HEAD leave Vesper ($method)"
            val lower = path.lowercase()
            return NEVER.firstOrNull { lower.contains(it) }?.let { "no playback reports, marks, favourites or sockets ($it)" }
        }
    }
}
