package com.vesper.tv

import com.vesper.tv.subs.OpenSubtitlesClient
import com.vesper.tv.subs.SubsError
import com.vesper.tv.subs.SubsLink
import com.vesper.tv.subs.SubsQuery
import com.vesper.tv.subs.SubsRanking
import com.vesper.tv.subs.SubsReply
import com.vesper.tv.subs.SubsTracks
import com.vesper.tv.subs.SubsTransport
import com.vesper.tv.subs.SubsWhy
import com.vesper.tv.subs.SubtitleResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

/**
 * OpenSubtitles.com's client (subs/OpenSubtitles.kt) against made-up answers: what a search asks and how its answer reads,
 * the list's order, the login, a file's link and the file, and why each fails. Invented ids, releases, key and token; no
 * request leaves the computer.
 */
class OpenSubtitlesTest {
    private val key = "a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5"

    /** The network stand-in: keeps each request and answers the next of [replies] (an IOException: nothing answered). */
    private class Fake(vararg replies: Any) : SubsTransport {
        val queue = ArrayDeque(replies.toList())
        val sent = mutableListOf<Sent>()

        class Sent(val method: String, val url: String, val headers: Map<String, String>, val body: String?)

        override fun send(method: String, url: String, headers: Map<String, String>, body: String?): SubsReply {
            sent += Sent(method, url, headers, body)
            return when (val next = queue.removeFirst()) {
                is IOException -> throw next
                is SubsReply -> next
                else -> error("a reply or an IOException")
            }
        }
    }

    private fun client(fake: Fake) = OpenSubtitlesClient(key, "0.0.1-spike", fake)

    private fun why(block: () -> Unit): SubsError = runCatching(block).exceptionOrNull() as SubsError

    @Test
    fun aTitleIsLookedForByItsIdsAndAnEpisodeByItsSeries() {
        val film = mapOf("Imdb" to "tt0099999", "Tmdb" to "12345")
        assertEquals(SubsQuery(imdb = 99999), SubsQuery.of(false, film, null, null, null))
        assertEquals(SubsQuery(tmdb = 12345), SubsQuery.of(false, mapOf("tmdb" to "12345", "imdb" to ""), null, null, null))
        assertNull(SubsQuery.of(false, mapOf("Tvdb" to "777"), null, null, null))
        assertNull(SubsQuery.of(false, null, null, null, null))
        // An episode by its series' ids with its season and number; specials are season 0
        val series = mapOf("Imdb" to "tt0088888", "Tmdb" to "4321")
        val episode = mapOf("Imdb" to "tt0077777")
        assertEquals(SubsQuery(parentImdb = 88888, season = 2, episode = 3), SubsQuery.of(true, episode, series, 2, 3))
        assertEquals(SubsQuery(parentImdb = 88888, season = 0, episode = 1), SubsQuery.of(true, episode, series, 0, 1))
        assertEquals(SubsQuery(parentTmdb = 4321, season = 2, episode = 3), SubsQuery.of(true, episode, mapOf("Tmdb" to "4321"), 2, 3))
        // Without its numbers or its series' ids, by its own
        assertEquals(SubsQuery(imdb = 77777), SubsQuery.of(true, episode, series, null, 3))
        assertEquals(SubsQuery(imdb = 77777), SubsQuery.of(true, episode, null, 2, 3))
        assertNull(SubsQuery.of(true, null, null, 2, 3))
        // Ids as OpenSubtitles takes them: no "tt", no leading zeros, digits alone
        assertEquals(99999L, SubsQuery.imdbNumber(" TT0099999 "))
        assertNull(SubsQuery.imdbNumber("tt"))
        assertNull(SubsQuery.imdbNumber("nm0099999"))
        assertNull(SubsQuery.imdbNumber("tt0000000"))
        assertNull(SubsQuery.tmdbNumber("12a"))
    }

    @Test
    fun aSearchIsSortedInLowerCaseWithTheKeyAndTheAppsName() {
        val fake = Fake(SubsReply(200, """{"total_count":0,"data":[]}"""))
        val query = SubsQuery(parentImdb = 88888, season = 2, episode = 3)
        assertEquals(emptyList<SubtitleResult>(), client(fake).search(query, "ES"))
        val sent = fake.sent.single()
        assertEquals("GET", sent.method)
        assertEquals("https://api.opensubtitles.com/api/v1/subtitles?episode_number=3&languages=es&machine_translated=include" +
            "&parent_imdb_id=88888&season_number=2", sent.url)
        assertEquals(key, sent.headers["Api-Key"])
        assertEquals("Vesper v0.0.1", sent.headers["User-Agent"])
        assertEquals("application/json", sent.headers["Accept"])
        assertNull(sent.headers["Authorization"])
        assertNull(sent.body)
        assertEquals(listOf("imdb_id" to "99999", "languages" to "en", "machine_translated" to "include"),
            SubsQuery(imdb = 99999).params("en"))
    }

    private fun entry(language: String, release: String?, downloads: Long, vararg files: Pair<Long, String>,
                      impaired: Boolean = false, machine: Boolean = false, ai: Boolean = false, foreign: Boolean = false) =
        JSONObject().put("id", "9").put("type", "subtitle").put("attributes", JSONObject()
            .put("language", language).put("release", release ?: JSONObject.NULL).put("download_count", downloads)
            .put("hearing_impaired", impaired).put("machine_translated", machine).put("ai_translated", ai)
            .put("foreign_parts_only", foreign)
            .put("files", files.fold(org.json.JSONArray()) { list, (id, name) ->
                list.put(JSONObject().put("file_id", id).put("cd_number", list.length() + 1).put("file_name", name))
            }))

    @Test
    fun aSearchsAnswerReadsAsOneRowAFile() {
        val data = org.json.JSONArray()
            .put(entry("es", "Invented.Film.2019.1080p.WEB", 1200, 1001L to "invented.film.web.srt"))
            .put(entry("es", null, 50, 1002L to "Invented Film DVDRip", impaired = true))
            // Two discs need two files: left out
            .put(entry("es", "Invented.Film.2019.CD", 900, 1003L to "cd1", 1004L to "cd2"))
            // Another language, the same file again, no file, a file without its id: left out
            .put(entry("en", "Invented.Film.2019.English", 3000, 1005L to "en"))
            .put(entry("es", "Invented.Film.2019.1080p.WEB", 1200, 1001L to "again"))
            .put(entry("es", "Invented.Film.Nothing", 10))
            .put(entry("es", "Invented.Film.Zero", 10, 0L to "zero"))
            .put(entry("ES", "Invented.Film.Machine", 5, 1006L to "machine", machine = true, ai = true, foreign = true))
        val found = OpenSubtitlesClient.results(JSONObject().put("data", data).toString(), "es")
        assertEquals(listOf(1001L, 1002L, 1006L), found.map { it.fileId })
        assertEquals(SubtitleResult(1001L, "es", "Invented.Film.2019.1080p.WEB", 1200), found[0])
        // No release: the file's name says it
        assertEquals(SubtitleResult(1002L, "es", "Invented Film DVDRip", 50, hearingImpaired = true), found[1])
        assertEquals(SubtitleResult(1006L, "es", "Invented.Film.Machine", 5, machineTranslated = true, aiTranslated = true,
            foreignPartsOnly = true), found[2])
        assertEquals(emptyList<SubtitleResult>(), OpenSubtitlesClient.results("""{"data":[]}""", "es"))
        assertEquals(SubsWhy.REFUSED, why { OpenSubtitlesClient.results("<html>", "es") }.why)
    }

    @Test
    fun theListPutsTheDevicesFilesFirstThenTheMostDownloaded() {
        val found = listOf(
            SubtitleResult(1L, "en", "b", 900), SubtitleResult(2L, "es", "b", 10), SubtitleResult(3L, "es", "c", 500),
            SubtitleResult(4L, "es", "a", 500, machineTranslated = true), SubtitleResult(5L, "es", "a", 500),
            SubtitleResult(6L, "fr", "f", 9000), SubtitleResult(3L, "es", "c", 500),
        )
        // Spanish first; a kept file before all; at equal downloads a person's translation, then by release
        assertEquals(listOf(2L, 5L, 3L, 4L, 1L), SubsRanking.ranked(found, listOf("es", "en"), kept = setOf(2L)).map { it.fileId })
        assertEquals(listOf(5L, 3L, 4L, 2L), SubsRanking.ranked(found, listOf("es")).map { it.fileId })
        val many = (1..30).map { SubtitleResult(it.toLong(), "es", "r$it", it.toLong()) }
        assertEquals(SubsRanking.PER_LANGUAGE, SubsRanking.ranked(many, listOf("es", "en")).size)
        assertEquals(30L, SubsRanking.ranked(many, listOf("es")).first().fileId)
    }

    @Test
    fun theLoginGivesATokenAndTheServerToUse() {
        val fake = Fake(SubsReply(200, """{"user":{"allowed_downloads":20,"level":"Sub leecher","vip":false},
            "base_url":"vip-api.opensubtitles.com","token":"an.invented.token","status":200}"""))
        val login = client(fake).login("invented-user", "invented password")
        assertEquals("an.invented.token", login.token)
        assertEquals(OpenSubtitlesClient.VIP_HOST, login.host)
        assertEquals(20, login.allowed)
        val sent = fake.sent.single()
        assertEquals("POST", sent.method)
        assertEquals("https://api.opensubtitles.com/api/v1/login", sent.url)
        assertEquals("application/json", sent.headers["Content-Type"])
        assertEquals(key, sent.headers["Api-Key"])
        assertNull(sent.headers["Authorization"])
        val body = JSONObject(sent.body!!)
        assertEquals("invented-user", body.getString("username"))
        assertEquals("invented password", body.getString("password"))
        assertFalse(login.toString().contains("invented"))
        // A server the document does not name: the default one
        val elsewhere = client(Fake(SubsReply(200, """{"base_url":"api.example.test","token":"t"}"""))).login("u", "p")
        assertEquals(OpenSubtitlesClient.API_HOST, elsewhere.host)
        assertNull(elsewhere.allowed)
    }

    @Test
    fun aLoginSaysWhyItFailed() {
        fun failed(reply: Any) = why { client(Fake(reply)).login("u", "p") }
        assertEquals(SubsWhy.ACCOUNT, failed(SubsReply(401, """{"message":"Error, invalid username/password"}""")).why)
        assertEquals(SubsWhy.KEY, failed(SubsReply(403, "")).why)
        assertEquals(SubsWhy.BUSY, failed(SubsReply(429, "")).why)
        assertEquals(SubsWhy.BUSY, failed(SubsReply(503, "")).why)
        assertEquals(SubsWhy.REFUSED, failed(SubsReply(400, "")).why)
        assertEquals(SubsWhy.REFUSED, failed(SubsReply(200, """{"status":200}""")).why)
        assertEquals(SubsWhy.NETWORK, failed(IOException("no route")).why)
        // Nothing it says holds the key
        assertFalse(failed(SubsReply(403, "")).message!!.contains(key))
    }

    @Test
    fun aDownloadAsksForTheFilesLinkWithTheToken() {
        val fake = Fake(SubsReply(200, """{"link":"https://files.example.test/download/1001/invented.srt",
            "file_name":"invented.srt","requests":3,"remaining":17,"message":"","reset_time":"7 hours",
            "reset_time_utc":"2026-12-10T00:00:00.000Z"}"""))
        val link = client(fake).download(1001L, "an.invented.token", OpenSubtitlesClient.VIP_HOST)
        assertEquals("https://files.example.test/download/1001/invented.srt", link.link)
        assertEquals(17, link.remaining)
        assertEquals(Instant.parse("2026-12-10T00:00:00Z"), link.resetUtc)
        val sent = fake.sent.single()
        assertEquals("POST", sent.method)
        assertEquals("https://vip-api.opensubtitles.com/api/v1/download", sent.url)
        assertEquals("Bearer an.invented.token", sent.headers["Authorization"])
        assertEquals(key, sent.headers["Api-Key"])
        val body = JSONObject(sent.body!!)
        assertEquals(1001L, body.getLong("file_id"))
        assertEquals("srt", body.getString("sub_format"))
        assertEquals(setOf("file_id", "sub_format"), body.keys().asSequence().toSet())
        // No token: the key's own quota; a server no login named: the default one
        val bare = Fake(SubsReply(200, """{"link":"https://files.example.test/x.srt"}"""))
        assertNull(client(bare).download(7L, null, "api.example.test").remaining)
        assertEquals("https://api.opensubtitles.com/api/v1/download", bare.sent.single().url)
        assertNull(bare.sent.single().headers["Authorization"])
    }

    @Test
    fun aDownloadSaysWhyItFailed() {
        fun failed(reply: Any) = why { client(Fake(reply)).download(1001L, "t") }
        // The PC's dry run answered it unsent
        assertEquals(SubsWhy.NOT_SENT, failed(SubsReply(204, "")).why)
        val spent = failed(SubsReply(406, """{"requests":21,"remaining":-1,"message":"You have downloaded your allowed 20 subtitles for 24h",
            "reset_time":"5 hours","reset_time_utc":"2026-12-10T03:04:05.000Z"}"""))
        assertEquals(SubsWhy.QUOTA, spent.why)
        assertEquals(Instant.parse("2026-12-10T03:04:05Z"), spent.resetUtc)
        assertEquals(SubsWhy.QUOTA, failed(SubsReply(200, """{"link":"","remaining":-1}""")).why)
        assertEquals(SubsWhy.QUOTA, failed(SubsReply(406, "")).why)
        assertEquals(SubsWhy.ACCOUNT, failed(SubsReply(401, "")).why)
        assertEquals(SubsWhy.KEY, failed(SubsReply(403, "")).why)
        assertEquals(SubsWhy.BUSY, failed(SubsReply(429, "")).why)
        assertEquals(SubsWhy.REFUSED, failed(SubsReply(200, """{"link":""}""")).why)
        // The file by https alone
        assertEquals(SubsWhy.FILE, failed(SubsReply(200, """{"link":"http://files.example.test/x.srt","remaining":3}""")).why)
        assertEquals(SubsWhy.NETWORK, failed(IOException("reset")).why)
    }

    @Test
    fun theFileIsSubRipTextAndTheKeyNeverGoesWithIt() {
        val srt = "\uFEFF1\r\n00:00:01,000 --> 00:00:02,500\r\nHola.\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\nAdiós.\r\n"
        val fake = Fake(SubsReply(200, srt))
        val link = SubsLink("https://files.example.test/download/1001/invented.srt", 3, null)
        val text = client(fake).file(link)
        assertTrue(text.startsWith("1\r\n00:00:01,000"))
        val sent = fake.sent.single()
        assertEquals("GET", sent.method)
        assertEquals(link.link, sent.url)
        assertNull(sent.headers["Api-Key"])
        assertNull(sent.headers["Authorization"])
        assertEquals("Vesper v0.0.1", sent.headers["User-Agent"])
        fun failed(reply: Any) = why { client(Fake(reply)).file(link) }
        assertEquals(SubsWhy.FILE, failed(SubsReply(200, "<html><body>Not found</body></html>")).why)
        assertEquals(SubsWhy.FILE, failed(SubsReply(404, "")).why)
        assertEquals(SubsWhy.BUSY, failed(SubsReply(503, "")).why)
        assertTrue(OpenSubtitlesClient.looksLikeSrt("7\n0:01:02.500 --> 0:01:04.000\nUna línea\n"))
        assertFalse(OpenSubtitlesClient.looksLikeSrt("WEBVTT\n\nNOTE nothing timed\n"))
    }

    @Test
    fun theTracksAreKnownByTheirIdsAndLabelled() {
        assertEquals("opensubtitles:1001", SubsTracks.id(1001L))
        assertTrue(SubsTracks.matches("opensubtitles:1001", "opensubtitles:1001"))
        // Media3 puts the source's place in front of a side-loaded file's id
        assertTrue(SubsTracks.matches("1:opensubtitles:1001", "opensubtitles:1001"))
        assertFalse(SubsTracks.matches("1:opensubtitles:10011", "opensubtitles:1001"))
        assertFalse(SubsTracks.matches(null, "opensubtitles:1001"))
        assertTrue(SubsTracks.isOurs("2:opensubtitles:5"))
        assertFalse(SubsTracks.isOurs("0:3"))
        assertFalse(SubsTracks.isOurs(null))
        assertEquals("OpenSubtitles · Invented.Film.2019.1080p.WEB", SubsTracks.label(" Invented.Film.2019.1080p.WEB ", false))
        assertEquals("OpenSubtitles", SubsTracks.label("", false))
        // A name the rules would read as a forced track's stays out of a full file's label
        assertEquals("OpenSubtitles", SubsTracks.label("Invented.Film.Forced.Signs", false))
        assertEquals("OpenSubtitles · Invented.Film.Forced", SubsTracks.label("Invented.Film.Forced", true))
        assertEquals("OpenSubtitles · ".length + 80, SubsTracks.label("x".repeat(200), false).length)
    }
}
