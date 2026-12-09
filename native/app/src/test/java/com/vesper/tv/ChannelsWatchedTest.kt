package com.vesper.tv

import com.vesper.tv.live.Watch
import com.vesper.tv.live.WatchMinute
import com.vesper.tv.live.Watched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The channels watched lately (live/Watched.kt), which Ahora en directo puts first: a play counts after a minute of its
 * picture, the newest first, one entry a channel, a few weeks and a few dozen at most. Invented channels and times.
 */
class ChannelsWatchedTest {
    /** A moment of the invented household, in seconds. */
    private val now = 1_800_000_000L
    private val day = 86_400L

    @Test
    fun aChannelWatchedGoesFirstAndOnce() {
        val watched = Watched.NONE.noted("tdt:noticias", now - 300).noted("pluto:cine-1", now - 200).noted("tdt:noticias", now)
        assertEquals(listOf("tdt:noticias", "pluto:cine-1"), watched.recent(now))
    }

    @Test
    fun aFewDozenChannelsAreKeptTheNewest() {
        var watched = Watched.NONE
        for (index in 1..50) watched = watched.noted("samsung:canal-$index", now - 50 + index)
        val recent = watched.recent(now)
        assertEquals(Watched.KEEP, recent.size)
        assertEquals("samsung:canal-50", recent.first())
        assertEquals("samsung:canal-${50 - Watched.KEEP + 1}", recent.last())
    }

    @Test
    fun aChannelWatchedWeeksAgoIsForgotten() {
        val watched = Watched(listOf(Watch("tdt:noticias", now - 2 * day), Watch("pluto:cine-1", now - (Watched.KEEP_DAYS + 1) * day)))
        assertEquals(listOf("tdt:noticias"), watched.recent(now))
        // And it goes from the device as the next one is noted, or as the history is read again
        assertEquals(listOf("library:anime", "tdt:noticias"), watched.noted("library:anime", now).entries.map { it.key })
        assertEquals(listOf("tdt:noticias"), Watched.decode(watched.encode(), now).entries.map { it.key })
    }

    @Test
    fun theHistoryReadsBackAsItWasWritten() {
        val watched = Watched.NONE.noted("pluto:cine-1", now - 60).noted("tdt:noticias", now)
        assertEquals(watched, Watched.decode(watched.encode(), now))
        // Out of order on the device, it reads back the newest first, one entry a channel
        val stored = Watched(listOf(Watch("tdt:noticias", now - 500), Watch("pluto:cine-1", now - 10), Watch("tdt:noticias", now - 900)))
        assertEquals(listOf("pluto:cine-1", "tdt:noticias"), Watched.decode(stored.encode(), now).recent(now))
    }

    @Test
    fun anythingElseReadsAsNoHistory() {
        assertEquals(Watched.NONE, Watched.decode(null, now))
        assertEquals(Watched.NONE, Watched.decode("", now))
        assertEquals(Watched.NONE, Watched.decode("{not json", now))
        assertEquals(Watched.NONE, Watched.decode("""[{"key":"sin-dos-puntos","at":1},{"at":5},{"key":"tdt:la2"}]""", now))
    }

    @Test
    fun aPlayCountsOnceItsPictureHasRunAMinute() {
        val minute = WatchMinute()
        repeat(59) { assertFalse(minute.add("tdt:noticias", 1000)) }
        assertTrue(minute.add("tdt:noticias", 1000))
        // Once a play: watching on notes nothing more
        repeat(120) { assertFalse(minute.add("tdt:noticias", 1000)) }
    }

    @Test
    fun anotherChannelCountsFromNothing() {
        val minute = WatchMinute()
        repeat(50) { minute.add("tdt:noticias", 1000) }
        // Zapped away before its minute: the next channel's count starts at nothing
        repeat(59) { assertFalse(minute.add("pluto:cine-1", 1000)) }
        assertTrue(minute.add("pluto:cine-1", 1000))
        // Back on the first one, it counts anew
        repeat(59) { assertFalse(minute.add("tdt:noticias", 1000)) }
        assertTrue(minute.add("tdt:noticias", 1000))
    }
}
