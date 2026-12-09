package com.vesper.tv.quick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Home held for Panel rápido, timed from the key's own times as KeyService sees them (quick/QuickHold.kt), with Android's
 * long press at 400 ms: a press Android takes to the home never opens the panel, one it kept always does, once.
 */
class HoldWatchTest {
    private val watch = HoldWatch { LONG }

    @Test
    fun aShortPressGoesHomeAndOpensNothing() {
        val look = watch.down(1_000, 0)
        assertEquals(1_000 + LONG + HoldWatch.SLACK, look)
        assertFalse(watch.up(1_200, canceled = false))
        // The look after the release finds no press
        assertFalse(watch.due(look!!))
    }

    @Test
    fun aReleaseJustBeforeAndroidsLongPressStillGoesHome() {
        watch.down(1_000, 0)
        assertFalse(watch.up(1_000 + LONG - 1, canceled = false))
    }

    @Test
    fun aHeldPressOpensOnceAtItsLook() {
        val look = watch.down(1_000, 0)!!
        assertFalse(watch.due(look - 1))
        assertTrue(watch.due(look))
        assertFalse(watch.due(look + 50))
        assertFalse(watch.up(look + 300, canceled = false))
    }

    @Test
    fun aReleaseWithinTheSlackOpensItAsAndroidKeptThatHome() {
        watch.down(1_000, 0)
        assertTrue(watch.up(1_000 + LONG + 10, canceled = false))
    }

    @Test
    fun aLateLookIsMadeUpForByTheRelease() {
        watch.down(1_000, 0)
        // The main thread was busy: no look came before the release
        assertTrue(watch.up(1_000 + 900, canceled = false))
        assertFalse(watch.due(1_000 + 950))
    }

    @Test
    fun aRepeatIsNoNewPress() {
        val look = watch.down(1_000, 0)!!
        assertNull(watch.down(1_000 + LONG, 1))
        assertTrue(watch.due(look))
    }

    @Test
    fun aCanceledPressOpensNothing() {
        watch.down(1_000, 0)
        assertFalse(watch.up(1_000 + 900, canceled = true))
    }

    @Test
    fun eachPressIsTimedFromItsOwnStart() {
        watch.down(1_000, 0)
        assertFalse(watch.up(1_100, canceled = false))
        val look = watch.down(5_000, 0)!!
        assertEquals(5_000 + LONG + HoldWatch.SLACK, look)
        assertTrue(watch.due(look))
    }

    private companion object {
        const val LONG = 400L
    }
}
