package com.vesper.tv

import com.vesper.tv.ui.look.MarkRing
import com.vesper.tv.ui.look.MarkTiming
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The loading mark (ui/look/Loading.kt): a quick load never flashes it; it comes and goes by its opacity, and its arc turns
 * steadily round a ring kept within its square.
 */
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
    fun theArcTurnsSteadilyOnceASecond() {
        assertEquals(0f, MarkTiming.angle(0), near)
        assertEquals(90f, MarkTiming.angle(250), near)
        assertEquals(180f, MarkTiming.angle(500), near)
        // Round again with no jump
        assertEquals(0f, MarkTiming.angle(1000), near)
        assertEquals(36f, MarkTiming.angle(1100), near)
        // Steady: the same turn in every frame, wherever in the turn
        val step = MarkTiming.angle(16) - MarkTiming.angle(0)
        assertEquals(step, MarkTiming.angle(516) - MarkTiming.angle(500), near)
        assertEquals(step, MarkTiming.angle(5_016) - MarkTiming.angle(5_000), near)
    }

    @Test
    fun theRingKeepsItsStrokeInsideItsSquare() {
        // 56: a 5 px stroke, the ring's middle 51 across, so the stroke stays in the mark's square
        assertEquals(5.04f, MarkRing.stroke(56f), .01f)
        assertEquals(56f - 5.04f, MarkRing.diameter(56f), .01f)
        // The smallest keeps a stroke a pixel and a half wide at least
        assertEquals(2.88f, MarkRing.stroke(32f), .01f)
        assertEquals(1.5f, MarkRing.stroke(10f), .01f)
    }
}
