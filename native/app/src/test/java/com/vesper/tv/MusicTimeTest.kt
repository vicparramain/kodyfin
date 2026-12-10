package com.vesper.tv

import com.vesper.tv.ui.MUSIC_STEP_MS
import com.vesper.tv.ui.MusicTime
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Sonando ahora's bar moved by the remote (the household, 10 December 2026: «la barra de progreso de reproducción de
 * música no es navegable»): Left and Right add up while they come, the knob running ahead, and the music goes there once
 * they stop, as on the video player's bar.
 */
class MusicTimeTest {
    @Test
    fun stepsAddUpAndTheMusicGoesThereOnceTheKeysStop() = runTest {
        var at = 60_000L
        val seeks = mutableListOf<Long>()
        val time = MusicTime(this, playing = { at }, length = { 200_000L }, seek = { seeks += it; at = it })
        time.step(MUSIC_STEP_MS)
        advanceTimeBy(200)
        time.step(MUSIC_STEP_MS)
        advanceTimeBy(200)
        time.step(MUSIC_STEP_MS)
        // Ahead of the music, which has not moved yet
        assertEquals(90_000L, time.shown)
        assertEquals(60_000L, time.position)
        advanceTimeBy(600)
        assertEquals(emptyList<Long>(), seeks)
        advanceTimeBy(100)
        assertEquals(listOf(90_000L), seeks)
        assertNull(time.target)
        assertEquals(90_000L, time.shown)
    }

    @Test
    fun theKnobStaysWithinTheMusic() = runTest {
        val seeks = mutableListOf<Long>()
        val time = MusicTime(this, playing = { 5_000L }, length = { 200_000L }, seek = { seeks += it })
        time.step(-MUSIC_STEP_MS)
        assertEquals(0L, time.target)
        // Never past the last second
        repeat(30) { time.step(MUSIC_STEP_MS) }
        assertEquals(199_000L, time.target)
        time.commit()
        assertEquals(listOf(199_000L), seeks)
    }

    @Test
    fun okOrTheFocusLeavingSendsTheKnobAtOnceAndOnlyOnce() = runTest {
        val seeks = mutableListOf<Long>()
        val time = MusicTime(this, playing = { 60_000L }, length = { 200_000L }, seek = { seeks += it })
        time.step(-MUSIC_STEP_MS)
        time.commit()
        assertEquals(listOf(50_000L), seeks)
        advanceTimeBy(2_000)
        assertEquals(listOf(50_000L), seeks)
        // Nothing ahead: nothing to send
        time.commit()
        assertEquals(listOf(50_000L), seeks)
    }

    @Test
    fun beforeTheMusicKnowsItsLengthTheKeysDoNothing() = runTest {
        val seeks = mutableListOf<Long>()
        val time = MusicTime(this, playing = { 0L }, length = { 0L }, seek = { seeks += it })
        time.step(MUSIC_STEP_MS)
        assertNull(time.target)
        advanceTimeBy(2_000)
        assertEquals(emptyList<Long>(), seeks)
    }
}
