package com.vesper.tv

import com.vesper.tv.live.Channel
import com.vesper.tv.live.Group
import com.vesper.tv.live.Guide
import com.vesper.tv.live.GuideDue
import com.vesper.tv.live.GuideFile
import com.vesper.tv.live.GuideSource
import com.vesper.tv.live.LiveCatalog
import com.vesper.tv.live.LiveChannels
import com.vesper.tv.live.Lineup
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Programme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the guide's sources are read again: once a day, and within the hour for a channel newly offered or renamed that has
 * nothing kept (La Séptima's guide showed only "En directo" on the TV, 9 December 2026); never every hour for a channel the
 * source lacks. Invented programmes.
 */
class GuideDueTest {
    private val now = 1_800_000_000L
    private fun show(start: Long, stop: Long) = Programme(start, stop, "Algo")
    private val hour = 3_600L

    @Test
    fun aSourceIsReadOnceADay() {
        assertTrue(GuideDue.due(null, emptySet(), emptyList(), Guide.EMPTY, now))
        assertTrue(GuideDue.due(now - GuideDue.DAY_S - 1, emptySet(), emptyList(), Guide.EMPTY, now))
        assertFalse(GuideDue.due(now - 2 * hour, emptySet(), emptyList(), Guide.EMPTY, now))
        // A clock put back reads it again
        assertTrue(GuideDue.due(now + hour, emptySet(), emptyList(), Guide.EMPTY, now))
    }

    @Test
    fun aChannelNewlyOfferedOrRenamedIsAskedForWithinTheHour() {
        val guide = Guide(now, mapOf("tdt:la1" to listOf(show(now - hour, now + hour)),
            "app:laseptima" to listOf(show(now - hour, now + 2 * hour))))
        val wanted = listOf("tdt:la1", "yt:laseptima")
        // Read two hours ago for La Séptima's old key: its new one has nothing kept, so the source is read again
        assertTrue(GuideDue.due(now - 2 * hour, setOf("tdt:la1", "app:laseptima"), wanted, guide, now))
        // Not within the hour of the last read
        assertFalse(GuideDue.due(now - hour / 2, setOf("tdt:la1", "app:laseptima"), wanted, guide, now))
        // Read for it already, and the source gave nothing: the next day's read, not every hour
        assertFalse(GuideDue.due(now - 2 * hour, setOf("tdt:la1", "yt:laseptima"), wanted, guide, now))
        // A channel with something kept for the next hours needs nothing
        val covered = Guide(now, guide.channels + ("yt:laseptima" to listOf(show(now + hour, now + 2 * hour))))
        assertFalse(GuideDue.due(now - 2 * hour, setOf("tdt:la1"), wanted, covered, now))
        // What ended, or starts after the next three hours, is nothing for now
        assertFalse(GuideDue.covered(listOf(show(now - 2 * hour, now - hour), show(now + 4 * hour, now + 5 * hour)), now))
        assertTrue(GuideDue.covered(listOf(show(now + 2 * hour, now + 3 * hour)), now))
    }

    @Test
    fun theGuideKeepsWhatEachSourceWasReadFor() {
        val kept = GuideFile.Kept(Guide(now, mapOf("tdt:la1" to listOf(show(now, now + hour)))), mapOf(GuideFile.TDT to now),
            mapOf(GuideFile.TDT to setOf("tdt:la1", "yt:laseptima"), GuideFile.RAKUTEN to emptySet()))
        val read = GuideFile.read(GuideFile.write(kept))!!
        assertEquals(kept.asked, read.asked)
        assertEquals(kept.sources, read.sources)
        // A file of before has none: each source once more for a channel it lacks now
        val old = GuideFile.read("""{"made": 1, "sources": {"tdt": 5}, "channels": {}}""")!!
        assertTrue(old.asked.isEmpty())
    }

    @Test
    fun theGuideKeepsEveryOfferedChannel() {
        val lineup = Lineup.of(1000, mapOf("tdt:la1" to "https://rtvelivestream.rtve.es/b.m3u8"), emptyList(),
            listOf(Channel("pluto:p1", "Cine", Group.FILM, Origin.PLUTO)),
            listOf(Channel("rakuten:r1", "Comedia", Group.FILM, Origin.RAKUTEN)))
        val guided = LiveChannels.guided(lineup)
        // La Séptima's programmes, under its YouTube key, were dropped as no lineup's nor app's (until 9 December 2026)
        assertTrue("yt:laseptima" in guided)
        assertTrue(setOf("tdt:la1", "pluto:p1", "rakuten:r1", "app:telecinco", "app:infinitycomedia").all { it in guided })
        assertEquals("yt:laseptima", LiveCatalog.guideIds(GuideSource.TDT)["LaSeptima.TV"])
        // With no lineup yet, the apps' and YouTube's still
        assertTrue("yt:laseptima" in LiveChannels.guided(null))
        val merged = GuideFile.merged(Guide.EMPTY, mapOf("yt:laseptima" to listOf(show(now, now + hour)),
            "tdt:gone" to listOf(show(now, now + hour))), now - hour, now + 36 * hour, guided, now)
        assertEquals(setOf("yt:laseptima"), merged.channels.keys)
    }
}
