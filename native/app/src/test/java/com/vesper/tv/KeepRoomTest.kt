package com.vesper.tv

import com.vesper.tv.ui.look.KeepRoom
import com.vesper.tv.ui.look.ScrollEnds
import org.junit.Assert.assertEquals
import org.junit.Test

/** The lists' rule for bringing the focused row into view, with the room round it, resting at the list's ends near them. */
class KeepRoomTest {
    private fun ends(fromStart: Float, toEnd: Float) = object : ScrollEnds {
        override val fromStart = fromStart
        override val toEnd = toEnd
    }

    @Test
    fun aRowBroughtBackNearTheStartTakesTheListBackToIt() {
        // A panel 600 high, 140 down; its first row, 60 high, 20 under the top: back at the start it shows whole, so the
        // list goes all the way back, the heading over the row with it (the photo of 13 December 2026: «AUDIO» cut)
        val room = KeepRoom(24f, 24f, ends(140f, 400f))
        assertEquals(-140f, room.calculateScrollDistance(offset = 20f, size = 60f, containerSize = 600f))
    }

    @Test
    fun withoutItsEndsAListKeepsTheRoomAlone() {
        assertEquals(-4f, KeepRoom(24f).calculateScrollDistance(offset = 20f, size = 60f, containerSize = 600f))
    }

    @Test
    fun aRowNearTheEndTakesTheListToIt() {
        // 100 left below; the row shows whole with its room at the end too, so the list rests there, its last words in view
        val room = KeepRoom(24f, 24f, ends(300f, 100f))
        assertEquals(100f, room.calculateScrollDistance(offset = 480f, size = 60f, containerSize = 600f))
    }

    @Test
    fun aRowFarFromBothEndsMovesTheListOnlyAsItMust() {
        val room = KeepRoom(24f, 24f, ends(2000f, 2000f))
        assertEquals(0f, room.calculateScrollDistance(offset = 200f, size = 60f, containerSize = 600f))
        assertEquals(-14f, room.calculateScrollDistance(offset = 10f, size = 60f, containerSize = 600f))
        assertEquals(14f, room.calculateScrollDistance(offset = 530f, size = 60f, containerSize = 600f))
    }

    @Test
    fun aLazyListWhoseFirstRowIsOutOfSightKeepsTheRoomAlone() {
        val room = KeepRoom(24f, 24f, ends(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))
        assertEquals(-4f, room.calculateScrollDistance(offset = 20f, size = 60f, containerSize = 600f))
    }

    @Test
    fun aListAtItsStartStaysThere() {
        val room = KeepRoom(24f, 24f, ends(0f, 900f))
        assertEquals(0f, room.calculateScrollDistance(offset = 120f, size = 60f, containerSize = 600f))
    }

    @Test
    fun aRowTallerThanTheListShowsItsTop() {
        val room = KeepRoom(24f, 24f, ends(140f, 400f))
        assertEquals(76f, room.calculateScrollDistance(offset = 100f, size = 700f, containerSize = 600f))
    }
}
