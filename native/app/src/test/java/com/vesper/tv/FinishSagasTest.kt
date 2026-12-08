package com.vesper.tv

import com.vesper.tv.daily.FinishSagas
import com.vesper.tv.daily.FinishedFilm
import com.vesper.tv.daily.IndexEntry
import com.vesper.tv.daily.SagaPicks
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

/** Termina la saga: the next film of each saga begun, in order, never skipping one. Invented ids. */
class FinishSagasTest {
    private fun id(n: Int) = UUID(0L, n.toLong())
    private val all = { _: String -> true }

    @Test
    fun theNextFilmFollowsTheLastFinished() {
        val parts = listOf("1", "2", "3")
        assertEquals("2", FinishSagas.nextPart(parts, setOf("1"), all))
        assertEquals("3", FinishSagas.nextPart(parts, setOf("1", "2"), all))
        // The first one skipped: the household went on from the second
        assertEquals("3", FinishSagas.nextPart(parts, setOf("2"), all))
        // One left out before the last finished comes once the rest are seen
        assertEquals("2", FinishSagas.nextPart(parts, setOf("1", "3"), all))
        assertNull(FinishSagas.nextPart(parts, setOf("1", "2", "3"), all))
        assertNull(FinishSagas.nextPart(parts, emptySet(), all))
    }

    @Test
    fun aFilmMissingFromTheLibraryIsNeverSkipped() {
        val parts = listOf("1", "2", "3")
        assertNull(FinishSagas.nextPart(parts, setOf("1"), inLibrary = { it != "2" }))
        assertEquals("2", FinishSagas.nextPart(parts, setOf("1"), inLibrary = { it != "3" }))
    }

    @Test
    fun theNextFilmTheLibraryLacksIsOneForTheServices() {
        val parts = listOf("1", "2", "3")
        assertEquals("2", FinishSagas.gapPart(parts, setOf("1"), inLibrary = { it != "2" }))
        // The library has the next one: the row's, not a service's
        assertNull(FinishSagas.gapPart(parts, setOf("1"), inLibrary = { it != "3" }))
        assertEquals("3", FinishSagas.gapPart(parts, setOf("1", "2"), inLibrary = { it != "3" }))
        assertNull(FinishSagas.gapPart(parts, setOf("1", "2", "3"), inLibrary = { false }))
        assertNull(FinishSagas.gapPart(parts, emptySet(), inLibrary = { false }))
    }

    @Test
    fun eachSagaBegunGivesItsNextFilmTheLatestFirst() {
        val index = ServerIndex(0, 0, linkedMapOf(
            id(1) to IndexEntry(Kind.MOVIE, "900001"), id(2) to IndexEntry(Kind.MOVIE, "900002"),
            id(3) to IndexEntry(Kind.MOVIE, "900003"), id(11) to IndexEntry(Kind.MOVIE, "900011"),
            id(12) to IndexEntry(Kind.MOVIE, "900012"), id(21) to IndexEntry(Kind.MOVIE, "900021"),
            id(31) to IndexEntry(Kind.MOVIE, "900031"), id(32) to IndexEntry(Kind.MOVIE, "900032"),
            // A series sharing a film's TMDb id is no film of a saga
            id(40) to IndexEntry(Kind.SERIES, "900033"),
        ))
        val finished = listOf(
            FinishedFilm("900011", "800200"),  // its next film is not out yet
            FinishedFilm("900031", null),      // its collection as kept or as TMDb said
            FinishedFilm("900001", "800100"),
            FinishedFilm("900021", "800300"),  // its next film is not in the library
            FinishedFilm("900050", null),      // in no saga
        )
        val collectionOf = mapOf("900011" to "800200", "900031" to "800400", "900001" to "800100", "900021" to "800300",
            "900050" to "")
        val parts = mapOf(
            "800100" to listOf("900001" to "2001-11-16", "900002" to "2002-11-15", "900003" to "2004-05-31"),
            "800200" to listOf("900011" to "2021-09-15", "900012" to "2027-03-01"),
            "800300" to listOf("900021" to "1999-03-30", "900022" to "2003-05-15"),
            "800400" to listOf("900031" to "1984-10-26", "900032" to "1991-07-03", "900033" to "1994-05-20"),
        )
        val day = LocalDate.of(2026, 12, 8).toEpochDay()
        val picks = FinishSagas.pick(finished, collectionOf, parts, day, index)
        assertEquals(listOf(id(32), id(2)), picks.next)
        // The films after the next one wait, so no other row offers them out of order
        assertEquals(setOf(id(3)), picks.rest)
        // The saga whose next film the library lacks: that film, for the household's services
        assertEquals(listOf(900022), picks.gaps)
        assertEquals(day, picks.day)
    }

    @Test
    fun theDaysPicksAreKeptForAFewDays() {
        val picks = SagaPicks(20430, listOf(id(3), id(1)), setOf(id(7)), gaps = listOf(900022, 900041))
        val kept = FinishSagas.read(FinishSagas.write(picks))
        assertEquals(picks, kept)
        assertEquals(picks, FinishSagas.current(kept, today = 20430L + FinishSagas.KEEP_DAYS))
        assertNull(FinishSagas.current(kept, today = 20430L + FinishSagas.KEEP_DAYS + 1))
        assertNull(FinishSagas.read("vesper-top10 1 20430\n"))
    }
}
