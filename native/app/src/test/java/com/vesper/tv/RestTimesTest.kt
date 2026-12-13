package com.vesper.tv

import com.vesper.tv.dream.RestState
import com.vesper.tv.dream.RestTimes
import com.vesper.tv.dream.RestTimes.HOUR
import com.vesper.tv.dream.RestTimes.MINUTE
import com.vesper.tv.dream.RestTimes.NEVER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ajustes › Reposo's choices and the TV's settings (dream/Rest.kt): Atenuar tras is System's screen_off_timeout, Apagar la
 * tele tras Secure's sleep_timeout, Nunca the longest int for the first and -1 for the second. The TV's own values (10
 * minutes, 30 minutes, 4 hours) and made-up ones.
 */
class RestTimesTest {
    /** The TV as it is on 13 December 2026: the screensaver Vesper's after 10 minutes, its sleep after 30, the question at 4 h. */
    private val tv = RestState(screenOff = 10 * MINUTE, sleep = 30 * MINUTE, attentive = 4 * HOUR, dreams = true, ours = true)

    @Test
    fun theChoicesAreTheHouseholds() {
        assertEquals(listOf(5 * MINUTE, 10 * MINUTE, 15 * MINUTE, 30 * MINUTE, NEVER), RestTimes.DIM)
        assertEquals(listOf(15 * MINUTE, 30 * MINUTE, HOUR, 2 * HOUR, 4 * HOUR, NEVER), RestTimes.OFF)
    }

    @Test
    fun eachChoiceIsItsSettingsValue() {
        assertEquals(listOf(300_000L, 600_000L, 900_000L, 1_800_000L, 2_147_483_647L), RestTimes.DIM.map(RestTimes::dimSetting))
        assertEquals(listOf(900_000L, 1_800_000L, 3_600_000L, 7_200_000L, 14_400_000L, -1L), RestTimes.OFF.map(RestTimes::offSetting))
    }

    @Test
    fun neverIsNeverAFewSeconds() {
        // Android floors the screen's time at a few seconds: its never is the longest int, never -1 or 0
        assertEquals(Int.MAX_VALUE.toLong(), RestTimes.dimSetting(NEVER))
        assertEquals(Int.MAX_VALUE.toLong(), RestTimes.dimSetting(0))
        // The sleep's own never is -1 (sleep_timeout's, as the music's hold writes it)
        assertEquals(-1L, RestTimes.offSetting(NEVER))
        assertEquals(-1L, RestTimes.offSetting(0))
    }

    @Test
    fun theTvsValuesShow() {
        assertEquals(10 * MINUTE, tv.dim)
        assertEquals(30 * MINUTE, tv.off)
        assertEquals(4 * HOUR, RestTimes.asksAt(tv))
        assertFalse(RestTimes.sleepsFirst(tv.dim, tv.off))
    }

    @Test
    fun neverReadsBackAsNever() {
        // Vesper's never, and anything past a day, is Nunca
        assertEquals(NEVER, tv.copy(screenOff = Int.MAX_VALUE.toLong()).dim)
        assertEquals(NEVER, tv.copy(screenOff = 2 * 24 * HOUR).dim)
        assertEquals(20 * HOUR, tv.copy(screenOff = 20 * HOUR).dim)
        // The sleep's never, and a sleep never written (Android's default: never)
        assertEquals(NEVER, tv.copy(sleep = -1L).off)
        assertEquals(NEVER, tv.copy(sleep = null).off)
        assertEquals(NEVER, tv.copy(sleep = 0L).off)
        // A time none of the chips has (set in Google TV's settings) shows as it is
        assertEquals(20 * MINUTE, tv.copy(screenOff = 20 * MINUTE).dim)
        assertEquals(8 * HOUR, tv.copy(sleep = 8 * HOUR).off)
    }

    @Test
    fun anUnknownScreenTimeChoosesNoChip() {
        assertNull(tv.copy(screenOff = null).dim)
        assertNull(tv.copy(screenOff = -1L).dim)
        // No question where Android asks none
        assertNull(RestTimes.asksAt(tv.copy(attentive = -1L)))
        assertNull(RestTimes.asksAt(tv.copy(attentive = null)))
    }

    @Test
    fun withTheScreensaverOffTheTvSleepsAtTheScreensTime() {
        val off = tv.copy(dreams = false)
        assertEquals(NEVER, off.dim)
        assertEquals(10 * MINUTE, off.off)
        assertEquals(NEVER, off.copy(screenOff = Int.MAX_VALUE.toLong()).off)
    }

    @Test
    fun aScreensaverIsOnUnlessTurnedOff() {
        // Never written: a TV's own default, on
        assertTrue(RestTimes.dreamsOn(null, null))
        assertTrue(RestTimes.dreamsOn(1, 1))
        assertFalse(RestTimes.dreamsOn(0, 1))
        assertFalse(RestTimes.dreamsOn(1, 0))
    }

    @Test
    fun vespersScreensaverIsKnownByItsName() {
        val ours = "com.vesper.tv/.dream.VesperDream"
        assertTrue(RestTimes.isOurs("com.vesper.tv/.dream.VesperDream", ours))
        assertTrue(RestTimes.isOurs("com.vesper.tv/com.vesper.tv.dream.VesperDream", ours))
        assertTrue(RestTimes.isOurs("com.example.dreams/.Clock, com.vesper.tv/.dream.VesperDream", ours))
        assertFalse(RestTimes.isOurs("com.example.dreams/.Clock", ours))
        assertFalse(RestTimes.isOurs(null, ours))
        assertFalse(RestTimes.isOurs("", ours))
    }

    @Test
    fun atenuarTrasWritesTheScreensTime() {
        assertEquals(RestTimes.Writes(screenOff = 15 * MINUTE, sleep = null, dreams = false), RestTimes.forDim(tv, 15 * MINUTE))
        assertEquals(RestTimes.Writes(screenOff = Int.MAX_VALUE.toLong(), sleep = null, dreams = false), RestTimes.forDim(tv, NEVER))
        // Another screensaver: a time makes it Vesper's (Inicio en reposo is what dims), never leaves it
        val theirs = tv.copy(ours = false)
        assertTrue(RestTimes.forDim(theirs, 5 * MINUTE).dreams)
        assertFalse(RestTimes.forDim(theirs, NEVER).dreams)
        // The screensaver off: on again, and the TV's sleep keeps the time it slept at
        val off = tv.copy(dreams = false)
        assertEquals(RestTimes.Writes(screenOff = 15 * MINUTE, sleep = 10 * MINUTE, dreams = true), RestTimes.forDim(off, 15 * MINUTE))
    }

    @Test
    fun apagarLaTeleTrasWritesTheSleep() {
        assertEquals(RestTimes.Writes(screenOff = null, sleep = HOUR, dreams = false), RestTimes.forOff(tv, HOUR))
        assertEquals(RestTimes.Writes(screenOff = null, sleep = -1L, dreams = false), RestTimes.forOff(tv, NEVER))
        // The screensaver off: on again, its time never, as Atenuar tras showed it
        assertEquals(RestTimes.Writes(screenOff = Int.MAX_VALUE.toLong(), sleep = 2 * HOUR, dreams = true),
            RestTimes.forOff(tv.copy(dreams = false), 2 * HOUR))
    }

    @Test
    fun theTvCanSleepBeforeItDims() {
        assertTrue(RestTimes.sleepsFirst(30 * MINUTE, 15 * MINUTE))
        assertTrue(RestTimes.sleepsFirst(15 * MINUTE, 15 * MINUTE))
        assertFalse(RestTimes.sleepsFirst(10 * MINUTE, 30 * MINUTE))
        assertFalse(RestTimes.sleepsFirst(NEVER, 15 * MINUTE))
        assertFalse(RestTimes.sleepsFirst(10 * MINUTE, NEVER))
        assertFalse(RestTimes.sleepsFirst(null, 30 * MINUTE))
    }

    @Test
    fun aTimesWords() {
        assertEquals(Triple(1L, 30L, 0L), RestTimes.parts(90 * MINUTE))
        assertEquals(Triple(4L, 0L, 0L), RestTimes.parts(4 * HOUR))
        assertEquals(Triple(0L, 10L, 0L), RestTimes.parts(10 * MINUTE))
        assertEquals(Triple(0L, 0L, 45L), RestTimes.parts(45_000L))
    }
}
