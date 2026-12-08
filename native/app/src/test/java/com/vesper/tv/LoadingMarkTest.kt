package com.vesper.tv

import com.vesper.tv.ui.look.MarkTiming
import org.junit.Assert.assertEquals
import org.junit.Test

/** The loading mark's timing (ui/look/Loading.kt): a quick load never flashes it; it comes and goes by its opacity. */
class LoadingMarkTest {
    private val near = 1e-4f

    @Test
    fun aWaitUnder400MsShowsNothing() {
        assertEquals(0f, MarkTiming.opacity(0), near)
        assertEquals(0f, MarkTiming.opacity(250), near)
        assertEquals(0f, MarkTiming.opacity(399), near)
        assertEquals(0f, MarkTiming.opacity(400), near)
    }

    @Test
    fun thenItComesInOver200Ms() {
        assertEquals(.25f, MarkTiming.opacity(450), near)
        assertEquals(.5f, MarkTiming.opacity(500), near)
        assertEquals(1f, MarkTiming.opacity(600), near)
        assertEquals(1f, MarkTiming.opacity(60_000), near)
    }

    @Test
    fun itGoesOver160MsOnceTheWaitEnds() {
        assertEquals(1f, MarkTiming.going(0, 1f), near)
        assertEquals(.5f, MarkTiming.going(80, 1f), near)
        assertEquals(0f, MarkTiming.going(160, 1f), near)
        // A mark that had only begun to come goes as quickly, from where it was
        assertEquals(0f, MarkTiming.going(40, .25f), near)
        assertEquals(0f, MarkTiming.going(5_000, 1f), near)
    }

    @Test
    fun aWaitThatStartsAgainWhileItGoesComesBackAtOnce() {
        // Halfway out when the next wait begins: back in from there, with no new delay
        assertEquals(.5f, MarkTiming.coming(0, .5f), near)
        assertEquals(.75f, MarkTiming.coming(50, .5f), near)
        assertEquals(1f, MarkTiming.coming(100, .5f), near)
    }

    @Test
    fun theLightIsWholeOnItsSpokeAndFainterBehindIt() {
        val lit = 3
        assertEquals(1f, MarkTiming.spoke(lit, lit), near)
        // The one it left a step ago, then on round the ring to the one it reaches next, the faintest
        assertEquals(1f - (1f - MarkTiming.FAINTEST) / 7, MarkTiming.spoke(lit - 1, lit), near)
        assertEquals(MarkTiming.FAINTEST, MarkTiming.spoke(lit + 1, lit), near)
        // Round the top: the spoke before the first is the last
        assertEquals(MarkTiming.FAINTEST, MarkTiming.spoke(0, MarkTiming.SPOKES - 1), near)
        assertEquals(1f, MarkTiming.spoke(0, MarkTiming.SPOKES), near)
        val all = (0 until MarkTiming.SPOKES).map { MarkTiming.spoke(it, lit) }
        assertEquals(MarkTiming.SPOKES, all.distinct().size)
    }
}
