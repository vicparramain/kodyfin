package com.vesper.tv

import com.vesper.tv.ui.look.SpotDotsWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Inicio's carousel dots: a dot for each pick. Vesper Home's seven at most put the TV's first two picks on one dot, which
 * seemed not to move on (the user, 13 December 2026).
 */
class SpotDotsTest {
    @Test
    fun theCarouselsPicksHaveADotEach() {
        // Eight picks and Para esta noche
        for (count in 2..SpotDotsWindow.MOST) for (index in 0 until count) {
            assertEquals(0 until count, SpotDotsWindow.of(count, index))
        }
    }

    @Test
    fun pastNineAWindowFollowsThePick() {
        val count = 14
        var before = SpotDotsWindow.of(count, 0)
        for (index in 0 until count) {
            val window = SpotDotsWindow.of(count, index)
            assertEquals(SpotDotsWindow.MOST, window.count())
            assertTrue("pick $index has its dot in $window", index in window)
            // One step of the pick moves the window a dot at most
            assertTrue(window.first - before.first in 0..1)
            before = window
        }
        assertEquals(0 until 9, SpotDotsWindow.of(count, 2))
        assertEquals(5 until 14, SpotDotsWindow.of(count, 13))
    }

    @Test
    fun aDotAtAnEdgeWithMoreBeyondItIsSmaller() {
        val window = SpotDotsWindow.of(14, 7)
        assertTrue(SpotDotsWindow.edge(window, 14, window.first))
        assertTrue(SpotDotsWindow.edge(window, 14, window.last))
        assertFalse(SpotDotsWindow.edge(window, 14, 7))
        val all = SpotDotsWindow.of(8, 0)
        assertFalse(SpotDotsWindow.edge(all, 8, 0))
        assertFalse(SpotDotsWindow.edge(all, 8, 7))
    }
}
