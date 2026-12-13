package com.vesper.tv

import com.vesper.tv.ui.look.Frost
import org.junit.Assert.assertEquals
import org.junit.Test

/** The glass's frost across a change of artwork: the mix of the two at the glass's strength, nothing left at the end. */
class FrostMixTest {
    /** One channel of the glass: the frost before at [under], then the new one at [over], over [ground]. */
    private fun laid(ground: Float, before: Float, now: Float, under: Float, over: Float): Float {
        val first = under * before + (1f - under) * ground
        return over * now + (1f - over) * first
    }

    @Test
    fun theGlassShowsTheMixOfTheTwoFrostsAtItsStrength() {
        for (alpha in listOf(.055f, .13f, .5f, .78f, .92f, 1f)) {
            for (mix in listOf(0f, .1f, .25f, .5f, .75f, .9f)) {
                val shown = laid(ground = .2f, before = .9f, now = .1f, under = Frost.underAlpha(alpha, mix, alone = false),
                    over = alpha * mix)
                val wanted = alpha * mix * .1f + alpha * (1f - mix) * .9f + (1f - alpha) * .2f
                assertEquals("alpha $alpha, mix $mix", wanted, shown, 1e-4f)
            }
        }
    }

    @Test
    fun atTheFadesEndNothingOfTheFrostBeforeIsLeft() {
        // So clearing it as the fade settles changes nothing on the screen: no step after the canvas has settled
        for (alpha in listOf(.055f, .13f, .78f, .92f, 1f)) {
            assertEquals(0f, Frost.underAlpha(alpha, 1f, alone = false), 1e-6f)
            assertEquals(0f, Frost.underAlpha(alpha, 1f, alone = true), 1e-6f)
        }
    }

    @Test
    fun atTheFadesStartTheGlassIsAsItWas() {
        assertEquals(.78f, Frost.underAlpha(.78f, 0f, alone = false), 1e-6f)
        assertEquals(.78f, Frost.underAlpha(.78f, 0f, alone = true), 1e-6f)
    }
}
