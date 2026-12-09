package com.vesper.tv

import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Guard
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections

/**
 * What the Guard lets reach Trakt: its reads, and by POST with no query its few writes, each on its own host; and what the
 * PC's dry run keeps back (every write that changes the account) while the sign-in's own requests go. Nothing leaves the
 * computer: the last interceptor stands in for the network.
 */
class TraktGuardTest {
    private val home = Guard.Home("media.example.test", 8096, "")

    @After
    fun dryRunOff() {
        DryRun.standIn(false)
    }

    @Test
    fun traktsWritesGoByPostToTheirOwnHostAlone() {
        val auth = listOf("/oauth/device/code", "/oauth/device/token", "/oauth/token", "/oauth/revoke")
        val api = listOf("/scrobble/start", "/scrobble/pause", "/scrobble/stop", "/sync/history", "/sync/ratings", "/sync/ratings/remove")
        for (path in auth) {
            assertNull(path, Guard.verdict("POST", path, Guard.TRAKT_AUTH, 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, Guard.TRAKT_API, 443, null, home))
        }
        for (path in api) {
            assertNull(path, Guard.verdict("POST", path, Guard.TRAKT_API, 443, null, home))
            assertNull(path, Guard.verdict("POST", path, Guard.TRAKT_API, 443, "", home))
            assertNotNull(path, Guard.verdict("POST", path, Guard.TRAKT_AUTH, 443, null, home))
            // A query, another method, another host: refused
            assertNotNull(path, Guard.verdict("POST", path, Guard.TRAKT_API, 443, "extended=full", home))
            assertNotNull(path, Guard.verdict("PUT", path, Guard.TRAKT_API, 443, null, home))
            assertNotNull(path, Guard.verdict("DELETE", path, Guard.TRAKT_API, 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, "trakt.tv", 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, "api.trakt.tv.example.test", 443, null, home))
        }
        // Writes Vesper never makes: removing plays, lists, check-ins, comments, another shape of a route
        for (path in listOf("/sync/history/remove", "/sync/watchlist", "/sync/collection", "/checkin", "/comments",
                "/scrobble/start/x", "/sync/ratings/removeall", "/users/me/lists", "/oauth/authorize")) {
            assertNotNull(path, Guard.verdict("POST", path, Guard.TRAKT_API, 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, Guard.TRAKT_AUTH, 443, null, home))
        }
        // The reads Vesper makes are GETs, which nothing of Jellyfin's never-list stops
        for (path in listOf("/users/settings", "/sync/last_activities", "/sync/watched/movies", "/sync/watched/shows",
                "/sync/watched/episodes", "/sync/history/episodes", "/sync/history/episodes/73640", "/sync/ratings/movies",
                "/sync/ratings/shows")) {
            assertNull(path, Guard.verdict("GET", path, Guard.TRAKT_API, 443, "page=1&limit=250", null))
        }
    }

    @Test
    fun theDryRunKeepsTheAccountsWritesAlone() {
        assertTrue(Guard.traktAccountWrite("POST", Guard.TRAKT_API, "/scrobble/stop"))
        assertTrue(Guard.traktAccountWrite("POST", Guard.TRAKT_API, "/sync/history"))
        assertTrue(Guard.traktAccountWrite("POST", Guard.TRAKT_API, "/sync/ratings"))
        assertTrue(Guard.traktAccountWrite("POST", Guard.TRAKT_API, "/sync/ratings/remove"))
        assertTrue(Guard.traktAccountWrite("POST", Guard.TRAKT_AUTH, "/oauth/revoke"))
        // The sign-in and the renewal change nothing on the account: they go
        assertFalse(Guard.traktAccountWrite("POST", Guard.TRAKT_AUTH, "/oauth/device/code"))
        assertFalse(Guard.traktAccountWrite("POST", Guard.TRAKT_AUTH, "/oauth/device/token"))
        assertFalse(Guard.traktAccountWrite("POST", Guard.TRAKT_AUTH, "/oauth/token"))
        assertFalse(Guard.traktAccountWrite("GET", Guard.TRAKT_API, "/sync/history/episodes"))
    }

    /** An app client behind the Guard; the network stand-in answers 200 and keeps what reached it. */
    private class Net {
        val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(Guard { "http://media.example.test:8096" })
            .addInterceptor { chain ->
                val request = chain.request()
                heard += "${request.method} ${request.url.host}${request.url.encodedPath}"
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType())).build()
            }
            .build()

        fun send(method: String, url: String): Int {
            val body = if (method == "GET") null else "{}".toRequestBody("application/json".toMediaType())
            return client.newCall(Request.Builder().url(url).method(method, body).build()).execute().use { it.code }
        }
    }

    @Test
    fun withTheDryRunOnTheAccountsWritesAreAnsweredUnsent() {
        val net = Net()
        DryRun.standIn(true)
        assertEquals(204, net.send("POST", "https://api.trakt.tv/scrobble/start"))
        assertEquals(204, net.send("POST", "https://api.trakt.tv/sync/history"))
        assertEquals(204, net.send("POST", "https://api.trakt.tv/sync/ratings/remove"))
        assertEquals(204, net.send("POST", "https://auth.trakt.tv/oauth/revoke"))
        assertEquals(204, net.send("POST", "http://media.example.test:8096/UserPlayedItems/0f1e2d3c4b5a49788796a5b4c3d2e1f0"))
        assertEquals(listOf<String>(), net.heard)
        // The sign-in's requests and the reads go
        assertEquals(200, net.send("POST", "https://auth.trakt.tv/oauth/device/code"))
        assertEquals(200, net.send("POST", "https://auth.trakt.tv/oauth/device/token"))
        assertEquals(200, net.send("GET", "https://api.trakt.tv/sync/last_activities"))
        assertEquals(listOf("POST auth.trakt.tv/oauth/device/code", "POST auth.trakt.tv/oauth/device/token",
            "GET api.trakt.tv/sync/last_activities"), net.heard)
        // What the Guard refuses stays refused in the dry run too
        assertTrue(runCatching { net.send("POST", "https://api.trakt.tv/sync/history/remove") }.exceptionOrNull() is IOException)
        DryRun.standIn(false)
        net.heard.clear()
        assertEquals(200, net.send("POST", "https://api.trakt.tv/scrobble/stop"))
        assertEquals(listOf("POST api.trakt.tv/scrobble/stop"), net.heard)
    }
}
