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
 */
class Guard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        verdict(request.method, request.url.encodedPath)?.let { why ->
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

        /** Null when the request may go; else why not. */
        fun verdict(method: String, path: String): String? {
            if (method != "GET" && method != "HEAD") return "only GET and HEAD leave Vesper ($method)"
            val lower = path.lowercase()
            return NEVER.firstOrNull { lower.contains(it) }?.let { "no playback reports, marks, favourites or sockets ($it)" }
        }
    }
}
