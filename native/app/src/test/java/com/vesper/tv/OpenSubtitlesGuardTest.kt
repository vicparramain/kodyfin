package com.vesper.tv

import com.vesper.tv.dev.DryRun
import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.subs.OpenSubtitlesClient
import com.vesper.tv.subs.SubsError
import com.vesper.tv.subs.SubsQuery
import com.vesper.tv.subs.SubsTransport
import com.vesper.tv.subs.SubsWhy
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
 * What the Guard lets reach OpenSubtitles: its searches (reads), and by POST with no query its two writes, the login on its
 * own server and a file's link on either of its two (the login's base_url); and what the PC's dry run keeps back (the
 * download, which counts against the household's quota) while the login and the searches go. Nothing leaves the computer:
 * the last interceptor stands in for the network.
 */
class OpenSubtitlesGuardTest {
    private val home = Guard.Home("media.example.test", 8096, "")

    @After
    fun dryRunOff() {
        DryRun.standIn(false)
    }

    @Test
    fun theLoginAndTheDownloadAloneGoAsWrites() {
        assertNull(Guard.verdict("POST", "/api/v1/login", Guard.OPENSUBTITLES_API, 443, null, home))
        assertNull(Guard.verdict("POST", "/api/v1/login", Guard.OPENSUBTITLES_API, 443, "", null))
        assertNull(Guard.verdict("POST", "/api/v1/download", Guard.OPENSUBTITLES_API, 443, null, home))
        assertNull(Guard.verdict("POST", "/api/v1/download", Guard.OPENSUBTITLES_VIP, 443, null, home))
        // The login is made on the default server alone
        assertNotNull(Guard.verdict("POST", "/api/v1/login", Guard.OPENSUBTITLES_VIP, 443, null, home))
        for (path in listOf("/api/v1/login", "/api/v1/download")) {
            // A query, another method, another port, another host: refused
            assertNotNull(path, Guard.verdict("POST", path, Guard.OPENSUBTITLES_API, 443, "file_id=1", home))
            assertNotNull(path, Guard.verdict("PUT", path, Guard.OPENSUBTITLES_API, 443, null, home))
            assertNotNull(path, Guard.verdict("DELETE", path, Guard.OPENSUBTITLES_API, 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, Guard.OPENSUBTITLES_API, 80, null, home))
            assertNotNull(path, Guard.verdict("POST", path, "opensubtitles.com", 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, "www.opensubtitles.com", 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, "api.opensubtitles.com.example.test", 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, "api.opensubtitles.org", 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path + "/", Guard.OPENSUBTITLES_API, 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path.removePrefix("/api/v1"), Guard.OPENSUBTITLES_API, 443, null, home))
        }
        // Writes Vesper never makes: the logout, uploads, votes, a user's lists, another shape of a route
        for (path in listOf("/api/v1/logout", "/api/v1/subtitles", "/api/v1/upload", "/api/v1/infos/user", "/api/v1/guessit",
                "/api/v1/download/1", "/api/v2/download", "/api/v1/utilities/guessit")) {
            assertNotNull(path, Guard.verdict("POST", path, Guard.OPENSUBTITLES_API, 443, null, home))
            assertNotNull(path, Guard.verdict("POST", path, Guard.OPENSUBTITLES_VIP, 443, null, home))
        }
        assertNotNull(Guard.verdict("DELETE", "/api/v1/logout", Guard.OPENSUBTITLES_API, 443, null, home))
        // The searches are GETs, as every read
        assertNull(Guard.verdict("GET", "/api/v1/subtitles", Guard.OPENSUBTITLES_API, 443,
            "imdb_id=99999&languages=es&machine_translated=include", null))
    }

    @Test
    fun theDryRunKeepsTheDownloadAlone() {
        assertTrue(Guard.openSubtitlesDownload("POST", Guard.OPENSUBTITLES_API, "/api/v1/download"))
        assertTrue(Guard.openSubtitlesDownload("POST", Guard.OPENSUBTITLES_VIP, "/api/v1/download"))
        // The login spends nothing of the quota, and a search is a read: they go
        assertFalse(Guard.openSubtitlesDownload("POST", Guard.OPENSUBTITLES_API, "/api/v1/login"))
        assertFalse(Guard.openSubtitlesDownload("GET", Guard.OPENSUBTITLES_API, "/api/v1/subtitles"))
        assertFalse(Guard.openSubtitlesDownload("POST", "media.example.test", "/api/v1/download"))
    }

    /** An app client behind the Guard; the network stand-in answers 200 with [answer] and keeps what reached it. */
    private class Net(val answer: String = "{}") {
        val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(Guard { "http://media.example.test:8096" })
            .addInterceptor { chain ->
                val request = chain.request()
                heard += "${request.method} ${request.url.host}${request.url.encodedPath}"
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(answer.toResponseBody("application/json".toMediaType())).build()
            }
            .build()

        fun send(method: String, url: String): Int {
            val body = if (method == "GET") null else "{}".toRequestBody("application/json".toMediaType())
            return client.newCall(Request.Builder().url(url).method(method, body).build()).execute().use { it.code }
        }
    }

    @Test
    fun withTheDryRunOnTheDownloadIsAnsweredUnsent() {
        val net = Net()
        DryRun.standIn(true)
        assertEquals(204, net.send("POST", "https://api.opensubtitles.com/api/v1/download"))
        assertEquals(204, net.send("POST", "https://vip-api.opensubtitles.com/api/v1/download"))
        assertEquals(listOf<String>(), net.heard)
        // The login and the searches go
        assertEquals(200, net.send("POST", "https://api.opensubtitles.com/api/v1/login"))
        assertEquals(200, net.send("GET", "https://api.opensubtitles.com/api/v1/subtitles?imdb_id=99999&languages=es"))
        assertEquals(listOf("POST api.opensubtitles.com/api/v1/login", "GET api.opensubtitles.com/api/v1/subtitles"), net.heard)
        // What the Guard refuses stays refused in the dry run too
        assertTrue(runCatching { net.send("POST", "https://api.opensubtitles.com/api/v1/upload") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { net.send("DELETE", "https://api.opensubtitles.com/api/v1/logout") }.exceptionOrNull() is IOException)
        DryRun.standIn(false)
        net.heard.clear()
        assertEquals(200, net.send("POST", "https://vip-api.opensubtitles.com/api/v1/download"))
        assertEquals(listOf("POST vip-api.opensubtitles.com/api/v1/download"), net.heard)
    }

    @Test
    fun theClientThroughTheGuardSaysTheDryRunKeptTheDownload() {
        val net = Net(answer = """{"data":[],"total_count":0}""")
        val client = OpenSubtitlesClient("k".repeat(32), "0.0.1-spike", SubsTransport.okhttp(net.client))
        DryRun.standIn(true)
        val why = runCatching { client.download(1001L, "an.invented.token", OpenSubtitlesClient.VIP_HOST) }.exceptionOrNull()
        assertEquals(SubsWhy.NOT_SENT, (why as SubsError).why)
        assertEquals(listOf<String>(), net.heard)
        // A search goes, sorted as the app sends it
        assertEquals(emptyList<Any>(), client.search(SubsQuery(imdb = 99999), "es"))
        assertEquals(listOf("GET api.opensubtitles.com/api/v1/subtitles"), net.heard)
    }
}
