package com.vesper.tv

import com.vesper.tv.ui.RANK_OVERLAP
import com.vesper.tv.ui.figurePlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Top 10's figures laid by their outlines (Manrope at 800, 440 px): each starts at the picture's edge, its poster over its right side. */
class RankFigureTest {
    private val size = 440f
    private val pad = 6f
    private val unit = size / 2000f

    @Test
    fun everyPlaceStartsWhereARowsPictureDoes() {
        // The first figure's ink at the pad, whatever it is: a 1 and a 7 sit as far in as a 0
        for (rank in 1..10) {
            val place = figurePlace(rank, size, pad)
            val first = rank.toString().first() - '0'
            val inkStart = intArrayOf(140, 120, 100, 80, 100, 100, 140, 80, 120, 100)[first]
            assertEquals(pad, place.x + (-.06f * size) / 2 + inkStart * unit, .01f)
        }
    }

    @Test
    fun aOnesStemShowsMostlyBesideItsPoster() {
        // The 1's ink runs to 668 units; its poster covers the overlap's share of its width, no more
        val place = figurePlace(1, size, pad)
        val inkEnd = pad + (668 - 120) * unit
        assertEquals(inkEnd - RANK_OVERLAP * (668 - 120) * unit, place.poster, .01f)
        assertTrue(place.poster > pad + .7f * (668 - 120) * unit)
    }

    @Test
    fun aTenShowsBothFigures() {
        // Its 0 begins after the 1 and shows most of its width before the poster
        val place = figurePlace(10, size, pad)
        val zeroStart = place.x + (-.06f * size) / 2 + 908 * unit + (-.06f * size) + 140 * unit
        assertTrue(place.poster - zeroStart > .7f * (1208 - 140) * unit)
        assertTrue(figurePlace(10, size, pad).poster > figurePlace(9, size, pad).poster)
    }
}
