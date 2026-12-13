package com.vesper.tv

import com.vesper.tv.music.AwakeSteps
import com.vesper.tv.music.AwakeSteps.Chosen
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

    // ----- Ajustes › Reposo's Apagar la tele tras (13 December 2026) ---------------------------------------------------

    @Test
    fun ajustesShowsTheValueKeptWhileTheHoldIsOn() {
        assertEquals(halfHour, AwakeSteps.theirs(AwakeSteps.NEVER, halfHour))
        assertEquals(hour, AwakeSteps.theirs(hour, null))
        assertEquals(AwakeSteps.NEVER, AwakeSteps.theirs(AwakeSteps.NEVER, null))
        assertEquals(null, AwakeSteps.theirs(null, null))
        // A hold the household broke in Google TV's settings meanwhile: theirs is the setting
        assertEquals(hour, AwakeSteps.theirs(hour, halfHour))
    }

    @Test
    fun aChoiceWhileTheHoldIsOnIsTheValueKept() {
        // Music playing, or paused within its minute: the setting stays Vesper's -1, the choice is what comes back
        assertEquals(Chosen.Keep(hour), AwakeSteps.whenChosen(AwakeSteps.NEVER, halfHour, hour, playing = true))
        assertEquals(Chosen.Keep(hour), AwakeSteps.whenChosen(AwakeSteps.NEVER, halfHour, hour, playing = false))
        assertEquals(Chosen.Keep(AwakeSteps.NEVER), AwakeSteps.whenChosen(AwakeSteps.NEVER, halfHour, AwakeSteps.NEVER, playing = true))
    }

    @Test
    fun aChoiceWhileMusicPlaysWithNoHoldHoldsItOff() {
        // The TV never slept when the music began (no hold): a sleep chosen now is held off at once, as the music's own hold
        assertEquals(Chosen.Hold(halfHour), AwakeSteps.whenChosen(AwakeSteps.NEVER, null, halfHour, playing = true))
        assertEquals(Chosen.Hold(hour), AwakeSteps.whenChosen(null, null, hour, playing = true))
        // Never needs no hold
        assertEquals(Chosen.Write(AwakeSteps.NEVER), AwakeSteps.whenChosen(AwakeSteps.NEVER, null, AwakeSteps.NEVER, playing = true))
    }

    @Test
    fun aChoiceWithNoMusicIsWritten() {
        assertEquals(Chosen.Write(hour), AwakeSteps.whenChosen(halfHour, null, hour, playing = false))
        assertEquals(Chosen.Write(AwakeSteps.NEVER), AwakeSteps.whenChosen(halfHour, null, AwakeSteps.NEVER, playing = false))
        // A hold the household broke in Google TV's settings meanwhile: the choice is written, the value kept forgotten
        assertEquals(Chosen.Write(hour), AwakeSteps.whenChosen(2 * hour, halfHour, hour, playing = false))
    }

    @Test
    fun theHoldPutsBackTheNewChoice() {
        // 30 minutes; a song plays (held off); 1 hour chosen meanwhile; the music quiet: 1 hour, nothing kept
        val tv = Tv(setting = halfHour)
        tv.step(AwakeSteps.whilePlaying(tv.setting))
        assertEquals(AwakeSteps.NEVER, tv.setting)
        tv.chosen(AwakeSteps.whenChosen(tv.setting, tv.kept, hour, playing = true))
        assertEquals(AwakeSteps.NEVER, tv.setting)
        tv.step(AwakeSteps.whenQuiet(tv.setting, tv.kept))
        assertEquals(hour, tv.setting)
        assertEquals(null, tv.kept)
        // Music again: the new choice is the one held off and put back
        tv.step(AwakeSteps.whilePlaying(tv.setting))
        assertEquals(hour, tv.kept)
        tv.step(AwakeSteps.whenQuiet(tv.setting, tv.kept))
        assertEquals(hour, tv.setting)
    }

    @Test
    fun nuncaChosenDuringTheHoldStaysNever() {
        val tv = Tv(setting = halfHour)
        tv.step(AwakeSteps.whilePlaying(tv.setting))
        tv.chosen(AwakeSteps.whenChosen(tv.setting, tv.kept, AwakeSteps.NEVER, playing = true))
        tv.step(AwakeSteps.whenQuiet(tv.setting, tv.kept))
        assertEquals(AwakeSteps.NEVER, tv.setting)
        assertEquals(null, tv.kept)
    }

    @Test
    fun aSleepChosenOverMusicOnANeverTvComesOnceTheMusicIsQuiet() {
        // The TV never slept, so the music held nothing; 30 minutes chosen while it plays: held off, then put back
        val tv = Tv(setting = AwakeSteps.NEVER)
        tv.step(AwakeSteps.whilePlaying(tv.setting))
        assertEquals(null, tv.kept)
        tv.chosen(AwakeSteps.whenChosen(tv.setting, tv.kept, halfHour, playing = true))
        assertEquals(AwakeSteps.NEVER, tv.setting)
        tv.step(AwakeSteps.whenQuiet(tv.setting, tv.kept))
        assertEquals(halfHour, tv.setting)
    }

    /** Settings.Secure's sleep_timeout ([setting]) and the music's prefs ([kept]), as MusicAwake applies its steps. */
    private class Tv(var setting: Long?, var kept: Long? = null) {
        fun step(step: Step) {
            when (step) {
                Step.None -> Unit
                is Step.Hold -> {
                    kept = step.value
                    setting = AwakeSteps.NEVER
                }
                is Step.PutBack -> {
                    setting = step.value
                    kept = null
                }
                Step.Forget -> kept = null
            }
        }

        fun chosen(chosen: Chosen) {
            when (chosen) {
                is Chosen.Keep -> kept = chosen.value
                is Chosen.Hold -> {
                    kept = chosen.value
                    setting = AwakeSteps.NEVER
                }
                is Chosen.Write -> {
                    setting = chosen.value
                    kept = null
                }
            }
        }
    }
}
