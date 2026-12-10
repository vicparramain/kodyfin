package com.vesper.tv

import com.vesper.tv.anime.AnimeMap
import com.vesper.tv.player.Segment
import com.vesper.tv.player.SegmentCache
import com.vesper.tv.player.SegmentGet
import com.vesper.tv.player.SegmentKind.INTRO
import com.vesper.tv.player.SegmentKind.OUTRO
import com.vesper.tv.player.SegmentLookup
import com.vesper.tv.player.SegmentSource.ANISKIP
import com.vesper.tv.player.SegmentSource.CHAPTERS
import com.vesper.tv.player.SegmentSource.INTRODB
import com.vesper.tv.player.SegmentSource.JELLYFIN
import com.vesper.tv.player.SegmentSource.SERIES
import com.vesper.tv.player.SegmentSource.THEINTRODB
import com.vesper.tv.player.SegmentSources
import com.vesper.tv.player.SegmentSources.State
import com.vesper.tv.player.SkipPlan
import com.vesper.tv.player.SkipPlans
import com.vesper.tv.player.Span
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

/**
 * The skips' look-up (Kodyfin's skips.find): every source not kept asked at once, each within its time, the answers
 * kept and the plan made from them. The databases are stand-ins; ids and answers are made up.
 */
class SegmentLookupTest {
    /** The three databases, answering after a moment; they count how many questions are open at once. */
    private class Databases {
        val asked = mutableListOf<String>()
        var open = 0
        var most = 0
        var theIntroDb: Pair<Int, JSONObject?> = 404 to null
        var introDb: Pair<Int, JSONObject?> = 404 to null
        var aniSkip: Pair<Int, JSONObject?> = 404 to null
        var slow = emptySet<String>()
        var unreachable = emptySet<String>()
        val get: SegmentGet = { url ->
            asked += url
            open++
            most = maxOf(most, open)
            try {
                delay(if (slow.any { it in url }) 10_000L else 20L)
                if (unreachable.any { it in url }) throw IOException("unreachable")
                when {
                    "theintrodb" in url -> theIntroDb
                    "introdb.app" in url -> introDb
                    else -> aniSkip
                }
            } finally {
                open--
            }
        }
    }

    private var now = 1_900_000_000_000L
    private val length = 1_441_200L
    private val episode = SegmentLookup.Title(UUID.nameUUIDFromBytes("an invented episode".toByteArray()).toString(), "series-a",
        SegmentSources.Target(false, tvdb = 900001, tmdb = 800001, imdb = "tt9900001", episodeTvdb = 9000011, season = 1,
            episode = 3, lengthMs = length), emptyList(), 0)
    private val anime = AnimeMap(listOf(AnimeMap.Row(70001, 900001, 1, 0, null, null, 0)))
    private val opening = JSONObject("""{"found": true, "results": [{"interval": {"startTime": 85.2, "endTime": 175.1},
        "skipType": "op", "episodeLength": 1441.0}]}""")

    private companion object {
        const val MINUTE = 60_000L
        const val DAY = 86_400_000L
    }

    @Test
    fun everySourceIsAskedAtOnceAndThenKept() {
        val db = Databases()
        db.theIntroDb = 200 to JSONObject("""{"group_duration_ms": 1441000,
            "intro": [{"start_ms": 85000, "end_ms": 175000, "submission_count": 3}], "recap": [],
            "credits": [{"start_ms": 1350000, "end_ms": null, "submission_count": 2}], "preview": []}""")
        db.aniSkip = 200 to opening
        var served = 0
        val lookup = SegmentLookup(SegmentCache(null) { now }, db.get, anime = { anime })
        val plan = runBlocking {
            lookup.find(episode, { served++; delay(20); SegmentSources.jellyfin(emptyList()) }, "plays")
        }
        assertEquals(3, db.most)
        assertEquals(1, served)
        assertEquals(listOf("api.theintrodb.org", "api.introdb.app", "api.aniskip.com"), db.asked.map { it.toHttpUrl().host })
        assertTrue(db.asked.last().contains("/v2/skip-times/70001/3?"))
        // TheIntroDB's intro and AniSkip's agree; TheIntroDB's credits run to the file's end
        assertEquals(listOf(Segment(INTRO, 85_000, 175_000, true, THEINTRODB), Segment(OUTRO, 1_350_000, length, true, THEINTRODB)),
            plan.segments)
        assertEquals("intro theintrodb, credits theintrodb", SegmentLookup.described(plan))
        // It plays again: everything kept, nothing asked
        assertEquals(plan, runBlocking { lookup.find(episode, { served++; SegmentSources.jellyfin(emptyList()) }, "plays") })
        assertEquals(3, db.asked.size)
        assertEquals(1, served)
        assertEquals(plan, lookup.kept(episode))
    }

    @Test
    fun aFailureIsAskedAgainAfterAnHourAndNothingFoundAfterThreeDays() {
        val db = Databases()
        db.theIntroDb = 429 to null
        val lookup = SegmentLookup(SegmentCache(null) { now }, db.get, anime = { null })
        fun find() = runBlocking { lookup.find(episode, null, "plays") }
        val start = now
        find()
        assertEquals(listOf("api.theintrodb.org", "api.introdb.app"), db.asked.map { it.toHttpUrl().host })
        now = start + 59 * MINUTE
        find()
        assertEquals(2, db.asked.size)
        now = start + 61 * MINUTE
        find()
        assertEquals(listOf("api.theintrodb.org"), db.asked.drop(2).map { it.toHttpUrl().host })
        now = start + 3 * DAY + MINUTE
        find()
        assertEquals(listOf("api.theintrodb.org", "api.introdb.app"), db.asked.drop(3).map { it.toHttpUrl().host })
    }

    @Test
    fun aSlowOrUnreachableSourceFailsAloneAndTheRestStands() {
        val db = Databases()
        db.slow = setOf("theintrodb")
        db.unreachable = setOf("introdb.app")
        db.aniSkip = 200 to opening
        val cache = SegmentCache(null) { now }
        val lookup = SegmentLookup(cache, db.get, anime = { anime }, timeoutMs = 200)
        val title = episode.copy(chapters = listOf(Segment(OUTRO, 1_340_000, length)), chapterCount = 5)
        val started = System.nanoTime()
        val plan = runBlocking { lookup.find(title, { throw IllegalStateException("the server is down") }, "plays") }
        assertTrue("waited for the slow one", System.nanoTime() - started < 5_000_000_000L)
        assertEquals(mapOf(CHAPTERS to State.FOUND, JELLYFIN to State.FAILED, THEINTRODB to State.FAILED, INTRODB to State.FAILED,
            ANISKIP to State.FOUND), cache.answers(title.id, length).mapValues { it.value.state })
        assertEquals(listOf(Segment(INTRO, 85_200, 175_100, true, ANISKIP), Segment(OUTRO, 1_340_000, length, true, CHAPTERS)),
            plan.segments)
    }

    @Test
    fun withoutTheIdsADatabaseNeedsNothingIsAsked() {
        val db = Databases()
        val cache = SegmentCache(null) { now }
        val lookup = SegmentLookup(cache, db.get, anime = { anime })
        val bare = episode.copy(target = SegmentSources.Target(false, season = 1, episode = 3, lengthMs = length))
        assertEquals(SkipPlan(), runBlocking { lookup.find(bare, null, "plays") })
        assertTrue(db.asked.isEmpty())
        assertEquals(mapOf(CHAPTERS to State.NONE, THEINTRODB to State.NONE, INTRODB to State.NONE),
            cache.answers(bare.id, length).mapValues { it.value.state })
        // Nor without the file's length
        val unknown = episode.copy(target = episode.target.copy(lengthMs = 0))
        assertEquals(SkipPlan(), runBlocking { lookup.find(unknown, null, "plays") })
        assertTrue(db.asked.isEmpty())
    }

    @Test
    fun aFilmIsAskedByItsOwnIdsAndNeverOfAniSkip() {
        val db = Databases()
        db.introDb = 200 to JSONObject("""{"intro": null, "recap": null, "outro": {"start_ms": 6300000, "end_ms": 6440000},
            "post_credits": {"start_ms": 6450000, "end_ms": 6500000}}""")
        val film = SegmentLookup.Title(UUID.nameUUIDFromBytes("an invented film".toByteArray()).toString(), null,
            SegmentSources.Target(true, tmdb = 800002, imdb = "tt9900002", lengthMs = 6_600_000), emptyList(), 0)
        val map = AnimeMap(listOf(AnimeMap.Row(70002, null, null, 0, 800002, 1, 0)))
        val lookup = SegmentLookup(SegmentCache(null) { now }, db.get, anime = { map })
        val plan = runBlocking { lookup.find(film, null, "plays") }
        assertEquals(listOf("https://api.theintrodb.org/v4/media?tmdb_id=800002&duration_ms=6600000&details=true",
            "https://api.introdb.app/segments?imdb_id=tt9900002&is_movie=true"), db.asked)
        assertEquals(listOf(Segment(OUTRO, 6_300_000, 6_440_000, false, INTRODB)), plan.segments)
        assertEquals(Span(6_450_000, 6_500_000), plan.scene)
        assertEquals("credits introdb?, a scene after the credits", SegmentLookup.described(plan))
    }

    @Test
    fun theSeriesOtherEpisodesLendTheirCreditsAsAGuess() {
        val db = Databases()
        val lookup = SegmentLookup(SegmentCache(null) { now }, db.get, anime = { null })
        for ((id, fromEnd) in listOf("e1" to 90_000L, "e2" to 92_000L)) {
            val other = episode.copy(id = id, chapters = listOf(Segment(OUTRO, length - fromEnd, length)), chapterCount = 4)
            runBlocking { lookup.find(other, null, "plays") }
        }
        val plan = runBlocking { lookup.find(episode, null, "plays") }
        assertEquals(listOf(Segment(OUTRO, length - 92_000, length, false, SERIES)), plan.segments)
        // A guess: the card does not count down, and the title is not watched by it
        assertFalse(SkipPlans.counts(plan, length))
        assertNull(SkipPlans.watchedFrom(plan, length))
    }

    @Test
    fun whatIsKeptIsReadWithNoRequest() {
        val db = Databases()
        val lookup = SegmentLookup(SegmentCache(null) { now }, db.get, anime = { anime })
        val title = episode.copy(chapters = listOf(Segment(INTRO, 60_000, 150_000), Segment(OUTRO, 1_340_000, length)), chapterCount = 2)
        assertEquals(SegmentLookup.chaptersPlan(title), lookup.kept(title))
        assertTrue(db.asked.isEmpty())
        // A file of two chapters: its marks are probable
        assertTrue(lookup.kept(title).segments.none { it.sure })
        assertEquals("none", SegmentLookup.described(SkipPlan()))
    }

    @Test
    fun anEpisodeIsLookedUpByItsSeriesIds() {
        val seriesId = UUID.nameUUIDFromBytes("an invented series".toByteArray())
        val item = BaseItemDto(id = UUID.nameUUIDFromBytes("an invented episode".toByteArray()), type = BaseItemKind.EPISODE,
            providerIds = mapOf("Tvdb" to "9000011"), parentIndexNumber = 1, indexNumber = 3, seriesId = seriesId)
        val series = BaseItemDto(id = seriesId, type = BaseItemKind.SERIES,
            providerIds = mapOf("Tvdb" to "900001", "Imdb" to "tt9900001"), displayOrder = "absolute")
        val title = SegmentLookup.titleOf(item, series, length, emptyList(), 0)
        assertEquals(SegmentSources.Target(false, 900001, null, "tt9900001", 9000011, 1, 3, length), title.target)
        assertEquals(seriesId.toString(), title.series)
        assertTrue(title.absolute)
        val film = BaseItemDto(id = UUID.nameUUIDFromBytes("an invented film".toByteArray()), type = BaseItemKind.MOVIE,
            providerIds = mapOf("Tmdb" to "800002", "Imdb" to "tt9900002"))
        val looked = SegmentLookup.titleOf(film, null, 6_600_000, emptyList(), 0)
        assertEquals(SegmentSources.Target(true, null, 800002, "tt9900002", lengthMs = 6_600_000), looked.target)
        assertNull(looked.series)
        assertFalse(looked.absolute)
    }
}
