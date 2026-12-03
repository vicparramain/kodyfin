package com.kodyfin.home.home

import com.kodyfin.home.home.InsideHome.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsideHomeTest {
    private val home = InsideHome(longPressMs = 400)

    private fun down(at: Long, inKodyfin: Boolean = true, repeat: Int = 0) =
        home.onKey(down = true, repeatCount = repeat, downTimeMs = at, eventTimeMs = at, canceled = false, inKodyfin = inKodyfin)

    private fun up(downAt: Long, at: Long, canceled: Boolean = false, inKodyfin: Boolean = true) =
        home.onKey(down = false, repeatCount = 0, downTimeMs = downAt, eventTimeMs = at, canceled = canceled, inKodyfin = inKodyfin)

    @Test
    fun aShortPressInsideKodyfinIsKodyfinsWhole() {
        assertEquals(Verdict.TAKE, down(1_000))
        assertEquals(Verdict.SHORT, up(1_000, 1_120))
    }

    @Test
    fun aLongPressIsGoogleTvsOwnPlayedByTheCompanion() {
        assertEquals(Verdict.TAKE, down(1_000))
        assertEquals(Verdict.TAKE, down(1_000, repeat = 1)) // a repeat of the press taken
        assertEquals(Verdict.LONG, up(1_000, 1_400))
    }

    @Test
    fun outsideKodyfinHomeStaysTheSystems() {
        assertEquals(Verdict.PASS, down(1_000, inKodyfin = false))
        assertEquals(Verdict.PASS, up(1_000, 1_100))
    }

    @Test
    fun aPressIsDecidedAtItsDownAndTakenOrLeftWhole() {
        // Kodi went behind another app while Home was held: the press taken stays ours
        assertEquals(Verdict.TAKE, down(1_000))
        assertEquals(Verdict.SHORT, up(1_000, 1_100, inKodyfin = false))
        // A press begun before Kodyfin was in front (the filter came on meanwhile) goes on to the system
        assertEquals(Verdict.PASS, up(2_000, 2_100))
        assertEquals(Verdict.PASS, down(3_000, repeat = 2))
    }

    @Test
    fun theFilterIsNeededWhileAPressTakenIsHeld() {
        assertFalse(home.holding)
        down(1_000)
        assertTrue(home.holding) // its up must come through the filter too
        up(1_000, 1_100)
        assertFalse(home.holding)
        down(2_000, inKodyfin = false)
        assertFalse(home.holding)
    }

    @Test
    fun aCanceledPressDoesNothing() {
        assertEquals(Verdict.TAKE, down(1_000))
        assertEquals(Verdict.TAKE, up(1_000, 1_100, canceled = true))
        // and the next one is a press of its own
        assertEquals(Verdict.TAKE, down(2_000))
        assertEquals(Verdict.SHORT, up(2_000, 2_090))
    }

    @Test
    fun anUpOfAnotherPressIsNotOurs() {
        assertEquals(Verdict.TAKE, down(1_000))
        assertEquals(Verdict.PASS, up(500, 1_050)) // a stray up of an older press
        assertEquals(Verdict.SHORT, up(1_000, 1_080))
    }
}
