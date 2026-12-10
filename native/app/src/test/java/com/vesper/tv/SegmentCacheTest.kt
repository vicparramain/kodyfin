package com.vesper.tv

import com.vesper.tv.player.Segment
import com.vesper.tv.player.SegmentCache
import com.vesper.tv.player.SegmentKind.OUTRO
import com.vesper.tv.player.SegmentSource
import com.vesper.tv.player.SegmentSource.ANISKIP
import com.vesper.tv.player.SegmentSource.CHAPTERS
import com.vesper.tv.player.SegmentSource.INTRODB
import com.vesper.tv.player.SegmentSource.THEINTRODB
import com.vesper.tv.player.SegmentSources.Answer
import com.vesper.tv.player.SegmentSources.State
import com.vesper.tv.player.SkipPlans
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

/**
 * The skips' answers kept on the device (Kodyfin's kodyfin.segmentcache): found 30 days, none 3 days, a failure an hour,
 * per item and file length, in a file that outlives the app. Ids and answers are made up.
 */
class SegmentCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** An invented moment. */
    private var now = 1_900_000_000_000L
    private val item = UUID.nameUUIDFromBytes("an invented episode".toByteArray()).toString()
    private val length = 1_441_200L
    private val found = Answer(State.FOUND,
        JSONObject("""{"group_duration_ms": 1441000, "intro": [{"end_ms": 90000, "submission_count": 3}]}"""))

    private fun minutes(n: Long) = n * 60_000L
    private fun days(n: Long) = n * 86_400_000L

    @Test
    fun eachAnswerLastsAsLongAsItsKind() {
        val cache = SegmentCache(null) { now }
        val start = now
        cache.put(item, length, THEINTRODB, found)
        cache.put(item, length, INTRODB, Answer(State.NONE))
        cache.put(item, length, ANISKIP, Answer(State.FAILED))
        fun kept() = cache.answers(item, length).keys
        assertEquals(found.data.toString(), cache.answers(item, length).getValue(THEINTRODB).data.toString())
        now = start + minutes(59)
        assertEquals(setOf(THEINTRODB, INTRODB, ANISKIP), kept())
        now = start + minutes(61)
        assertEquals(setOf(THEINTRODB, INTRODB), kept())
        now = start + days(3) - minutes(1)
        assertEquals(setOf(THEINTRODB, INTRODB), kept())
        now = start + days(3) + minutes(1)
        assertEquals(setOf(THEINTRODB), kept())
        now = start + days(30) - minutes(1)
        assertEquals(setOf(THEINTRODB), kept())
        now = start + days(30) + minutes(1)
        assertEquals(emptySet<SegmentSource>(), kept())
    }

    @Test
    fun aFileWithinThreeSecondsIsTheSameFile() {
        val cache = SegmentCache(null) { now }
        cache.put(item, length, THEINTRODB, found)
        assertEquals(setOf(THEINTRODB), cache.answers(item, length + 2_500).keys)
        assertEquals(setOf(THEINTRODB), cache.answers(item, length - 3_000).keys)
        // Another cut of the episode, and another item: their own
        assertTrue(cache.answers(item, length + 3_500).isEmpty())
        assertTrue(cache.answers(item, length + 20_000).isEmpty())
        assertTrue(cache.answers(UUID.nameUUIDFromBytes("another".toByteArray()).toString(), length).isEmpty())
    }

    @Test
    fun whatIsKeptOutlivesTheAppAndExpiredAnswersAreLeftOut() {
        val file = File(folder.root, SegmentCache.FILE)
        val start = now
        val first = SegmentCache(file) { now }
        first.put(item, length, THEINTRODB, found, series = "series-a")
        first.put(item, length, ANISKIP, Answer(State.FAILED), series = "series-a")
        first.save()
        assertTrue(file.isFile)
        assertFalse(File(folder.root, SegmentCache.FILE + ".new").exists())
        val written = JSONObject(file.readText())
        assertEquals(1, written.getInt("version"))
        assertEquals(listOf("$item@1441"), written.getJSONObject("items").keys().asSequence().toList())
        // The app starts again: the same answers
        val again = SegmentCache(file) { now }
        val answers = again.answers(item, length)
        assertEquals(setOf(THEINTRODB, ANISKIP), answers.keys)
        assertEquals(found.data.toString(), answers.getValue(THEINTRODB).data.toString())
        assertNull(answers.getValue(ANISKIP).data)
        // Two hours on, the failure is gone from the file too
        now = start + minutes(120)
        again.put(item, length, INTRODB, Answer(State.NONE))
        again.save()
        assertEquals(setOf(THEINTRODB, INTRODB), SegmentCache(file) { now }.answers(item, length).keys)
        val stored = JSONObject(file.readText()).getJSONObject("items").getJSONObject("$item@1441")
        assertEquals(setOf("theintrodb", "introdb"), stored.getJSONObject("answers").keys().asSequence().toSet())
        assertEquals("series-a", stored.getString("series"))
    }

    @Test
    fun aFileChangedByAnotherPlayerIsReadAgain() {
        val file = File(folder.root, SegmentCache.FILE)
        val one = SegmentCache(file) { now }
        val other = SegmentCache(file) { now }
        assertTrue(other.answers(item, length).isEmpty())
        one.put(item, length, THEINTRODB, found)
        one.save()
        assertEquals(setOf(THEINTRODB), other.answers(item, length).keys)
        one.put(item, length, INTRODB, Answer(State.NONE))
        one.save()
        // Whatever the file system's clock: a new stamp
        file.setLastModified(file.lastModified() + 5_000)
        assertEquals(setOf(THEINTRODB, INTRODB), other.answers(item, length).keys)
    }

    @Test
    fun theNewestItemsAreKept() {
        val cache = SegmentCache(null) { now }
        for (n in 0..SegmentCache.MOST) {
            now += 1_000
            cache.put("item-$n", length, THEINTRODB, Answer(State.NONE))
        }
        cache.save()
        assertTrue(cache.answers("item-0", length).isEmpty())
        assertEquals(setOf(THEINTRODB), cache.answers("item-1", length).keys)
        assertEquals(setOf(THEINTRODB), cache.answers("item-${SegmentCache.MOST}", length).keys)
    }

    @Test
    fun theSeriesOtherEpisodesSayWhereTheirCreditsStart() {
        val cache = SegmentCache(null) { now }
        fun credits(id: String, series: String, lengthMs: Long, fromEnd: Long) = cache.put(id, lengthMs, CHAPTERS,
            Answer(State.FOUND, SkipPlans.chaptersKept(listOf(Segment(OUTRO, lengthMs - fromEnd, lengthMs)), 4)), series)
        credits("e1", "series-a", 1_441_000, 90_000)
        credits("e2", "series-a", 1_500_000, 92_000)
        credits("e3", "series-a", 1_420_000, 91_000)
        credits("b1", "series-b", 1_441_000, 30_000)
        assertEquals(listOf(90_000L, 92_000L), cache.seriesDistances("series-a", exclude = "e3").sorted())
        // An episode where nothing was found lends nothing
        cache.put("e4", 1_441_000, THEINTRODB, Answer(State.NONE), "series-a")
        assertEquals(3, cache.seriesDistances("series-a", exclude = "e9").size)
    }
}
