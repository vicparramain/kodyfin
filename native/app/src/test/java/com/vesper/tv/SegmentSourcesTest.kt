package com.vesper.tv

import com.vesper.tv.jellyfin.Guard
import com.vesper.tv.player.Segment
import com.vesper.tv.player.SegmentKind.INTRO
import com.vesper.tv.player.SegmentSource.ANISKIP
import com.vesper.tv.player.SegmentSource.JELLYFIN
import com.vesper.tv.player.SegmentSources
import com.vesper.tv.player.SegmentSources.Answer
import com.vesper.tv.player.SegmentSources.State
import com.vesper.tv.player.SegmentSources.Target
import com.vesper.tv.player.SkipPlans
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.util.Locale

/**
 * What the skips ask the segment databases and what they keep of the answers (Kodyfin's kodyfin.segmentsources), and
 * what the Guard lets reach them. Every id and answer is made up; nothing leaves the computer.
 */
class SegmentSourcesTest {
    private val episode = Target(false, tvdb = 900001, tmdb = 800001, imdb = "tt9900001", episodeTvdb = 9000011, season = 1,
        episode = 3, lengthMs = 1_441_200)
    private val film = Target(true, tmdb = 800002, imdb = "tt9900002", lengthMs = 6_600_000)

    @Test
    fun theIdsAreReadAsJellyfinWritesThemAndOnlyWhenRight() {
        assertEquals(Target(true, null, 800002, "tt9900002", lengthMs = 6_600_000),
            SegmentSources.film(mapOf("Tmdb" to " 800002 ", "IMDB" to "tt9900002", "Tvdb" to "0"), 6_600_000))
        assertEquals(Target(false, 900001, 800001, "tt9900001", 9000011, 1, 3, 1_441_200),
            SegmentSources.episode(mapOf("tvdb" to "9000011", "Imdb" to "tt9900003"),
                mapOf("Tvdb" to "900001", "Tmdb" to "800001", "Imdb" to "tt9900001"), 1, 3, 1_441_200))
        assertNull(SegmentSources.imdb(mapOf("Imdb" to "nm9900001")))
        assertNull(SegmentSources.imdb(mapOf("Imdb" to "tt99")))
        assertNull(SegmentSources.id(mapOf("Tvdb" to "abc"), "Tvdb"))
        assertNull(SegmentSources.id(mapOf("Tvdb" to "-4"), "Tvdb"))
        assertNull(SegmentSources.id(null, "Tvdb"))
    }

    @Test
    fun theIntroDbIsAskedByTheSeriesBestIdAndTheFilesLength() {
        assertEquals("https://api.theintrodb.org/v4/media?tvdb_id=900001&season=1&episode=3&tvdb_episode_id=9000011" +
            "&duration_ms=1441200&details=true", SegmentSources.theIntroDbUrl(episode))
        assertEquals("https://api.theintrodb.org/v4/media?tmdb_id=800002&duration_ms=6600000&details=true",
            SegmentSources.theIntroDbUrl(film))
        assertEquals("https://api.theintrodb.org/v4/media?imdb_id=tt9900002&duration_ms=6600000&details=true",
            SegmentSources.theIntroDbUrl(film.copy(tmdb = null)))
        // An episode needs its season and number; nothing without an id
        assertNull(SegmentSources.theIntroDbUrl(episode.copy(season = null)))
        assertNull(SegmentSources.theIntroDbUrl(episode.copy(tvdb = null, tmdb = null, imdb = null)))
    }

    @Test
    fun introDbIsAskedByImdbAloneAndNeverForSpecials() {
        assertEquals("https://api.introdb.app/segments?imdb_id=tt9900001&season=1&episode=3", SegmentSources.introDbUrl(episode))
        assertEquals("https://api.introdb.app/segments?imdb_id=tt9900002&is_movie=true", SegmentSources.introDbUrl(film))
        assertNull(SegmentSources.introDbUrl(episode.copy(season = 0)))
        assertNull(SegmentSources.introDbUrl(episode.copy(imdb = null)))
    }

    @Test
    fun aniSkipIsAskedWithADotWhateverTheLanguage() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("es-ES"))
        try {
            assertEquals("https://api.aniskip.com/v2/skip-times/70001/3?types=op&types=ed&types=mixed-op&types=mixed-ed" +
                "&types=recap&episodeLength=1441.200", SegmentSources.aniSkipUrl(70001, 3, 1_441_200))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun anAnswersStatusSaysFoundNoneOrFailed() {
        val found = { data: JSONObject -> data.has("intro") }
        val something = JSONObject("""{"intro": 1}""")
        assertEquals(State.FOUND, SegmentSources.classify(200, something, found).state)
        assertEquals(Answer(State.NONE), SegmentSources.classify(200, JSONObject("{}"), found))
        assertEquals(Answer(State.NONE), SegmentSources.classify(200, null, found))
        for (status in listOf(400, 404, 422)) assertEquals("$status", Answer(State.NONE), SegmentSources.classify(status, something, found))
        // A limit, an outage, a moved route: failed, asked again in an hour
        for (status in listOf(429, 500, 502, 503, 301)) {
            assertEquals("$status", Answer(State.FAILED), SegmentSources.classify(status, something, found))
        }
    }

    @Test
    fun anUnreachableOrSlowDatabaseFails() {
        runBlocking {
            val url = SegmentSources.theIntroDbUrl(episode)!!
            assertEquals(Answer(State.FAILED), SegmentSources.ask(url, { throw IOException("unreachable") }, 3_000) { true })
            assertEquals(Answer(State.FAILED), SegmentSources.ask(url, { delay(2_000); 200 to JSONObject("""{"a": 1}""") }, 50) { true })
            assertEquals(State.FOUND, SegmentSources.ask(url, { 200 to JSONObject("""{"a": 1}""") }, 3_000) { true }.state)
            // Nothing asked without an address
            assertEquals(Answer(State.NONE), SegmentSources.theIntroDb(episode.copy(season = null), { throw AssertionError("asked") }))
            assertEquals(Answer(State.NONE), SegmentSources.introDb(episode.copy(imdb = null), { throw AssertionError("asked") }))
        }
    }

    @Test
    fun theIntroDbsAnswerIsKeptBare() {
        runBlocking {
            val asked = mutableListOf<String>()
            val answer = JSONObject("""{"tmdb_id": 800001, "type": "tv", "group_duration_ms": 1441000,
                "intro": [{"id": "x1", "start_ms": null, "end_ms": 90000, "submission_count": 3, "updated_at": "2026-01-01"}],
                "recap": [], "credits": [{"start_ms": 1350000, "end_ms": null, "submission_count": 2}], "preview": []}""")
            val got = SegmentSources.theIntroDb(episode, { url -> asked += url; 200 to answer })
            assertEquals(listOf(SegmentSources.theIntroDbUrl(episode)), asked)
            assertEquals(State.FOUND, got.state)
            val kept = got.data!!
            assertEquals(setOf("group_duration_ms", "intro", "recap", "credits", "preview"), kept.keys().asSequence().toSet())
            assertEquals(setOf("end_ms", "submission_count"), kept.getJSONArray("intro").getJSONObject(0).keys().asSequence().toSet())
            assertEquals(SkipPlans.fromTheIntroDb(answer, episode.lengthMs), SkipPlans.fromTheIntroDb(kept, episode.lengthMs))
            // Empty lists: nothing found
            val empty = JSONObject("""{"intro": [], "recap": [], "credits": [], "preview": []}""")
            assertEquals(Answer(State.NONE), SegmentSources.theIntroDb(episode, { 200 to empty }))
        }
    }

    @Test
    fun introDbsAnswerIsKeptBare() {
        runBlocking {
            val answer = JSONObject("""{"imdb_id": "tt9900001", "season": 1, "episode": 3,
                "intro": {"start_ms": 85000, "end_ms": 175000, "confidence": 0.92, "submission_count": 7},
                "recap": null, "outro": null, "post_credits": null}""")
            val kept = SegmentSources.introDb(episode, { 200 to answer }).data!!
            assertEquals(setOf("intro"), kept.keys().asSequence().toSet())
            assertEquals(setOf("start_ms", "end_ms"), kept.getJSONObject("intro").keys().asSequence().toSet())
            val nothing = JSONObject("""{"intro": null, "recap": null, "outro": null, "post_credits": null}""")
            assertEquals(Answer(State.NONE), SegmentSources.introDb(episode, { 200 to nothing }))
        }
    }

    @Test
    fun aniSkipsAnswerIsKeptBare() {
        runBlocking {
            val answer = JSONObject("""{"found": true, "results": [{"interval": {"startTime": 85.5, "endTime": 175.5},
                "skipType": "op", "skipId": "00000000-0000-4000-8000-0000000000a1", "episodeLength": 1441.2}],
                "message": "Successfully found skip times", "statusCode": 200}""")
            val asked = mutableListOf<String>()
            val got = SegmentSources.aniSkip(70001, 3, 1_441_200, { url -> asked += url; 200 to answer })
            assertEquals(listOf(SegmentSources.aniSkipUrl(70001, 3, 1_441_200)), asked)
            val result = got.data!!.getJSONArray("results").getJSONObject(0)
            assertEquals(setOf("interval", "skipType", "episodeLength"), result.keys().asSequence().toSet())
            assertEquals(listOf(Segment(INTRO, 85_500, 175_500, true, ANISKIP)), SkipPlans.fromAniSkip(got.data, 1_441_200))
            // Nothing for the episode: AniSkip says so with a 404
            val missing = JSONObject("""{"found": false, "results": [], "message": "No episode found", "statusCode": 404}""")
            assertEquals(Answer(State.NONE), SegmentSources.aniSkip(70001, 3, 1_441_200, { 404 to missing }))
            assertEquals(Answer(State.NONE), SegmentSources.aniSkip(70001, 3, 1_441_200, { 200 to JSONObject("""{"found": false}""") }))
            assertEquals(Answer(State.FAILED), SegmentSources.aniSkip(70001, 3, 1_441_200, { 429 to null }))
        }
    }

    @Test
    fun theServersOwnSegmentsAreSure() {
        assertEquals(Answer(State.NONE), SegmentSources.jellyfin(emptyList()))
        val answer = SegmentSources.jellyfin(listOf(Triple("Intro", 600_000_000L, 1_500_000_000L), Triple("Commercial", 0L, 100_000_000L)))
        assertEquals(listOf(Segment(INTRO, 60_000, 150_000, true, JELLYFIN)), SkipPlans.fromJellyfin(answer.data))
    }

    @Test
    fun theGuardLetsEachDatabaseHearItsOneReadAlone() {
        val urls = listOf(SegmentSources.theIntroDbUrl(episode)!!, SegmentSources.theIntroDbUrl(film)!!,
            SegmentSources.introDbUrl(episode)!!, SegmentSources.introDbUrl(film)!!, SegmentSources.aniSkipUrl(70001, 3, 1_441_200))
        for (url in urls.map { it.toHttpUrl() }) {
            val what = url.toString()
            assertNull(what, Guard.verdict("GET", url.encodedPath, url.host, url.port, url.encodedQuery))
            for (method in listOf("POST", "PUT", "DELETE", "PATCH")) {
                assertNotNull(what, Guard.verdict(method, url.encodedPath, url.host, url.port, url.encodedQuery))
            }
            assertNotNull(what, Guard.verdict("GET", url.encodedPath, url.host, 80, url.encodedQuery))
            assertNotNull(what, Guard.verdict("GET", url.encodedPath, url.host, url.port, url.encodedQuery + "&api_key=x"))
        }
        // Their other routes: submissions, votes, accounts, another version
        val others = listOf("api.theintrodb.org" to "/v4/submit", "api.theintrodb.org" to "/v3/media", "api.theintrodb.org" to "/v4/media/x",
            "api.introdb.app" to "/submit", "api.introdb.app" to "/segments/vote", "api.aniskip.com" to "/v2/skip-times/70001",
            "api.aniskip.com" to "/v2/skip-times/70001/3/vote", "api.aniskip.com" to "/v2/relation-rules/70001")
        for ((host, path) in others) {
            assertNotNull("$host$path", Guard.verdict("GET", path, host, 443, null))
            assertNotNull("$host$path", Guard.verdict("POST", path, host, 443, null))
        }
        assertNotNull(Guard.verdict("POST", "/v4/media", "API.THEINTRODB.ORG", 443, null))
        assertFalse(Guard.SEGMENT_READS.keys.any { it != it.lowercase() })
    }
}
