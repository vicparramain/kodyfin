package com.vesper.tv

import com.vesper.tv.player.Chapter
import com.vesper.tv.player.Segment
import com.vesper.tv.player.SegmentKind
import com.vesper.tv.player.Segments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts of a file by its chapters' names: what the skip button and the next episode's card read. */
class SegmentsTest {
    private fun s(seconds: Int) = seconds * 1000L

    @Test
    fun anAnimeEpisodesChaptersNameItsParts() {
        val chapters = listOf(Chapter(0, "Avant"), Chapter(s(90), "Opening"), Chapter(s(180), "Part A"),
            Chapter(s(700), "Part B"), Chapter(s(1300), "Ending"), Chapter(s(1390), "Preview"))
        val parts = Segments.of(chapters, s(1420))
        assertEquals(listOf(Segment(SegmentKind.INTRO, s(90), s(180)), Segment(SegmentKind.OUTRO, s(1300), s(1390)),
            Segment(SegmentKind.PREVIEW, s(1390), s(1420))), parts)
        assertEquals(s(1300), Segments.cardAt(parts, s(1420)))
        assertEquals(SegmentKind.INTRO, Segments.skippable(parts, s(100))?.kind)
        assertNull(Segments.skippable(parts, s(180)))
    }

    @Test
    fun neighboursOfOneKindJoinAndShortOrLongOnesAreNone() {
        val joined = Segments.of(listOf(Chapter(0, "Part A"), Chapter(s(1300), "ED"), Chapter(s(1350), "Credits")), s(1420))
        assertEquals(listOf(Segment(SegmentKind.OUTRO, s(1300), s(1420))), joined)
        // A chapter mark's slip of 2 s, and the whole file named Credits, are no parts
        assertTrue(Segments.of(listOf(Chapter(0, "Part A"), Chapter(s(600), "OP"), Chapter(s(602), "Part B")), s(1420)).isEmpty())
        assertTrue(Segments.of(listOf(Chapter(0, "Credits")), s(1420)).isEmpty())
    }

    @Test
    fun aRecapBeforeTheOpeningIsSkippedToo() {
        val parts = Segments.of(listOf(Chapter(0, "Recap"), Chapter(s(60), "OP"), Chapter(s(150), "Episode")), s(1440))
        assertEquals(SegmentKind.RECAP, Segments.skippable(parts, s(10))?.kind)
        assertEquals(s(150), Segments.skippable(parts, s(70))?.endMs)
    }

    @Test
    fun withoutItsCreditsTheCardComesBeforeTheEnd() {
        val numbered = Segments.of(listOf(Chapter(0, "Chapter 1"), Chapter(s(600), "Chapter 2")), s(1440))
        assertTrue(numbered.isEmpty())
        assertEquals(s(1410), Segments.cardAt(numbered, s(1440)))
        // An "Ending" chapter early in the file is not the credits
        val early = Segments.of(listOf(Chapter(0, "Part A"), Chapter(s(200), "Ending"), Chapter(s(400), "Part B")), s(1440))
        assertEquals(s(1410), Segments.cardAt(early, s(1440)))
        assertNull(Segments.kindOf("Edward's story"))
        assertEquals(SegmentKind.OUTRO, Segments.kindOf("ED 2"))
        assertEquals(SegmentKind.INTRO, Segments.kindOf("OP"))
    }
}
