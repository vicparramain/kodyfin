package com.vesper.tv

import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.jellyfin.Marks
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.UUID

/**
 * The writes Vesper may make to Jellyfin, and the marks among them (a favourite, a watched mark, a rating), through the
 * SDK and the Guard to a made-up server: nothing leaves the computer. Every id and address here is made up.
 */
class MarksTest {
    companion object {
        init {
            // The SDK logs through kotlin-logging, which looks for slf4j (none here) unless told otherwise, as VesperApp does
            System.setProperty("kotlin-logging-to-android-native", "true")
        }
    }

    private val film = UUID.fromString("0f1e2d3c-4b5a-4978-8796-a5b4c3d2e1f0")
    private val id = "0f1e2d3c4b5a49788796a5b4c3d2e1f0"
    private val home = Guard.Home("media.example.test", 8096, "")

    /** A made-up server behind the Guard: what reached it, answered with the title's user data (or [status], [empty]). */
    private class Server(status: Int = 200, empty: Boolean = false) {
        val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val api: ApiClient

        init {
            val client = OkHttpClient.Builder()
                .addInterceptor(Guard { "http://media.example.test:8096" })
                .addInterceptor { chain ->
                    val request = chain.request()
                    heard += request.method + " " + Guard.masked(request.url.encodedPath) +
                        (request.url.encodedQuery?.let { "?$it" } ?: "")
                    val body = """{"PlaybackPositionTicks":0,"PlayCount":1,"IsFavorite":true,"Played":true,"Likes":true,""" +
                        """"Key":"k","ItemId":"0f1e2d3c4b5a49788796a5b4c3d2e1f0"}"""
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Answer")
                        .body((if (empty) "" else body).toResponseBody("application/json".toMediaType())).build()
                }
                .build()
            val factory = OkHttpFactory(client)
            api = factory.create("http://media.example.test:8096", "t0k3n", ClientInfo("Vesper", "0.0.1"),
                DeviceInfo("d3v1c3", "TV"), HttpClientOptions(), factory)
        }
    }

    @After
    fun dryRunOff() {
        DryRun.standIn(false)
    }

    @Test
    fun inTheDryRunAMarkStandsAsAskedAndNothingIsSent() {
        val server = Server()
        DryRun.standIn(true)
        runBlocking {
            assertTrue(Marks.played(server.api, film, true).played)
            assertFalse(Marks.played(server.api, film, false).played)
            assertTrue(Marks.favourite(server.api, film, true).isFavorite)
            assertFalse(Marks.favourite(server.api, film, false).isFavorite)
            assertEquals(true, Marks.likes(server.api, film, true).likes)
            assertEquals(false, Marks.likes(server.api, film, false).likes)
            assertNull(Marks.likes(server.api, film, null).likes)
            assertTrue(Marks.playedOn(server.api, film, 1_796_000_000L).played)
        }
        assertEquals(listOf<String>(), server.heard)
    }

    @Test
    fun outOfTheDryRunAnAnswerWithNoUserDataIsAFailure() {
        val server = Server(status = 204, empty = true)
        assertTrue(runBlocking { runCatching { Marks.played(server.api, film, true) } }.isFailure)
        assertEquals(1, server.heard.size)
    }

    @Test
    fun theGuardsWritesAreExactlyTheApprovedOnes() {
        assertEquals(setOf(
            "POST /Sessions/Playing", "POST /Sessions/Playing/Progress", "POST /Sessions/Playing/Stopped",
            "POST /UserFavoriteItems/{itemId}", "DELETE /UserFavoriteItems/{itemId}",
            "POST /UserPlayedItems/{itemId}", "DELETE /UserPlayedItems/{itemId}",
            "POST /UserItems/{itemId}/Rating", "DELETE /UserItems/{itemId}/Rating",
        ), Guard.WRITES.map { "${it.method} ${it.route}" }.toSet())
        // Only the rating and a mark brought from Trakt take a query: the likes, and the play's date
        assertEquals(setOf("likes", "datePlayed"), Guard.WRITES.flatMap { it.query }.toSet())
        assertEquals(setOf("datePlayed"), Guard.WRITES.single { it.method == "POST" && it.route == "/UserPlayedItems/{itemId}" }.query)
    }

    @Test
    fun aPlayBroughtFromTraktIsMarkedAtItsDate() {
        val server = Server()
        val at = 1_796_000_000L
        runBlocking { Marks.playedOn(server.api, film, at) }
        val heard = server.heard.single()
        assertTrue(heard, heard.startsWith("POST /UserPlayedItems/{id}?datePlayed="))
        // The SDK sends the device's wall time with its offset: the same instant
        val date = java.net.URLDecoder.decode(heard.substringAfter("datePlayed="), "UTF-8")
        assertEquals(at, java.time.OffsetDateTime.parse(date).toEpochSecond())
        // The Guard takes that query on that route alone
        assertNull(Guard.verdict("POST", "/UserPlayedItems/$id", "media.example.test", 8096, "datePlayed=2026-11-29T19%3A21%3A00%2B01%3A00", home))
        assertNotNull(Guard.verdict("DELETE", "/UserPlayedItems/$id", "media.example.test", 8096, "datePlayed=2026-11-29", home))
        assertNotNull(Guard.verdict("POST", "/UserFavoriteItems/$id", "media.example.test", 8096, "datePlayed=2026-11-29", home))
        assertNotNull(Guard.verdict("POST", "/UserPlayedItems/$id", "media.example.test", 8096, "datePlayed=2026-11-29&userId=$id", home))
    }

    @Test
    fun eachMarkTakesItsOwnRouteToTheConfiguredServer() {
        val server = Server()
        runBlocking {
            assertTrue(Marks.favourite(server.api, film, true).isFavorite)
            Marks.favourite(server.api, film, false)
            Marks.played(server.api, film, true)
            Marks.played(server.api, film, false)
            Marks.likes(server.api, film, true)
            Marks.likes(server.api, film, false)
            Marks.likes(server.api, film, null)
        }
        assertEquals(listOf("POST /UserFavoriteItems/{id}", "DELETE /UserFavoriteItems/{id}", "POST /UserPlayedItems/{id}",
            "DELETE /UserPlayedItems/{id}", "POST /UserItems/{id}/Rating?likes=true", "POST /UserItems/{id}/Rating?likes=false",
            "DELETE /UserItems/{id}/Rating"), server.heard)
    }

    @Test
    fun aMarkTheServerRefusesThrows() {
        val server = Server(status = 500)
        assertTrue(runBlocking { runCatching { Marks.favourite(server.api, film, true) } }.isFailure)
        assertEquals(1, server.heard.size)
    }

    @Test
    fun theGuardLetsTheMarksReachTheConfiguredServerAlone() {
        for ((method, path) in listOf("POST" to "/UserFavoriteItems/$id", "DELETE" to "/UserFavoriteItems/$id",
                "POST" to "/UserPlayedItems/$id", "DELETE" to "/UserPlayedItems/$id", "DELETE" to "/UserItems/$id/Rating",
                "POST" to "/UserFavoriteItems/0f1e2d3c-4b5a-4978-8796-a5b4c3d2e1f0")) {
            assertNull("$method $path", Guard.verdict(method, path, "media.example.test", 8096, null, home))
            // Another host, another port, a query, no server configured: refused
            assertNotNull("$method $path", Guard.verdict(method, path, "other.example.test", 8096, null, home))
            assertNotNull("$method $path", Guard.verdict(method, path, "media.example.test", 8920, null, home))
            assertNotNull("$method $path", Guard.verdict(method, path, "media.example.test", 8096, "userId=$id", home))
            assertNotNull("$method $path", Guard.verdict(method, path, "media.example.test", 8096, null, null))
        }
        assertNull(Guard.verdict("POST", "/UserItems/$id/Rating", "media.example.test", 8096, "likes=true", home))
        assertNull(Guard.verdict("POST", "/UserItems/$id/Rating", "media.example.test", 8096, "likes=false", home))
        assertNotNull(Guard.verdict("POST", "/UserItems/$id/Rating", "media.example.test", 8096, "likes=true&userId=$id", home))
        assertNotNull(Guard.verdict("DELETE", "/UserItems/$id/Rating", "media.example.test", 8096, "likes=true", home))
        // Not the approved writes: user data, the legacy routes, another shape, another method
        for ((method, path) in listOf("POST" to "/UserItems/$id/UserData", "POST" to "/Users/$id/FavoriteItems/$id",
                "POST" to "/Users/$id/PlayedItems/$id", "POST" to "/Users/$id/Items/$id/Rating", "POST" to "/UserFavoriteItems/tt0133093",
                "POST" to "/UserPlayedItems/$id/extra", "PUT" to "/UserFavoriteItems/$id", "POST" to "/UserItems/$id",
                "DELETE" to "/Items/$id")) {
            assertNotNull("$method $path", Guard.verdict(method, path, "media.example.test", 8096, null, home))
        }
    }
}
