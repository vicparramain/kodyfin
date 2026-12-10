package com.vesper.tv

import com.vesper.tv.music.AwakeSteps
import com.vesper.tv.music.AwakeSteps.Step
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Music keeps the TV awake (music/MusicAwake.kt's AwakeSteps): while it plays, Google TV's sleep (Settings.Secure's
 * sleep_timeout) is held off at never (-1), the household's value kept; once the music is quiet it goes back, only where
 * Vesper's -1 still holds. The values are the TV's (30 minutes, 1 hour, never) and made-up ones.
 */
class MusicAwakeTest {
    private val halfHour = 1_800_000L
    private val hour = 3_600_000L

    @Test
    fun aSleepIsHeldOffWhileMusicPlays() {
        assertEquals(Step.Hold(halfHour), AwakeSteps.whilePlaying(halfHour))
        assertEquals(Step.Hold(hour), AwakeSteps.whilePlaying(hour))
    }

    @Test
    fun aTvThatNeverSleepsIsLeftAlone() {
        // Never already (the household's own, or Vesper's -1 still there after a pause), never written, or nonsense
        assertEquals(Step.None, AwakeSteps.whilePlaying(AwakeSteps.NEVER))
        assertEquals(Step.None, AwakeSteps.whilePlaying(null))
        assertEquals(Step.None, AwakeSteps.whilePlaying(0))
        assertEquals(Step.None, AwakeSteps.whilePlaying(-5))
    }

    @Test
    fun theTvsOwnSleepComesBackWhereVespersNeverStillHolds() {
        assertEquals(Step.PutBack(halfHour), AwakeSteps.whenQuiet(AwakeSteps.NEVER, halfHour))
        // Nothing kept: nothing to put back, whatever the setting says
        assertEquals(Step.None, AwakeSteps.whenQuiet(AwakeSteps.NEVER, null))
        assertEquals(Step.None, AwakeSteps.whenQuiet(halfHour, null))
    }

    @Test
    fun theHouseholdsChangeWins() {
        // Changed meanwhile (an hour, or no value at all): theirs stays, and Vesper forgets what it kept
        assertEquals(Step.Forget, AwakeSteps.whenQuiet(hour, halfHour))
        assertEquals(Step.Forget, AwakeSteps.whenQuiet(null, halfHour))
        // Music again later: their new value is the one kept
        assertEquals(Step.Hold(hour), AwakeSteps.whilePlaying(hour))
    }

    @Test
    fun aRunThatEndedMidSongPutsItBackAtTheStart() {
        // Vesper's start (no music can play yet) is the quiet rule: the kept value back over Vesper's -1
        assertEquals(Step.PutBack(halfHour), AwakeSteps.whenQuiet(AwakeSteps.NEVER, halfHour))
    }
}
