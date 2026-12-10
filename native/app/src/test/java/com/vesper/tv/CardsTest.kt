package com.vesper.tv

import com.vesper.tv.ui.look.CardShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vesper's one table of cards: Inicio's sizes everywhere, and a row's title clear of a focused card at full lift. */
class CardsTest {
    @Test
    fun aFocusedCardAtFullLiftNeverReachesItsRowsTitle() {
        for (shape in CardShape.entries) {
            assertTrue("$shape: ${shape.titleToCards} under the title, its lift rises ${shape.rise}",
                shape.titleToCards >= CardShape.TITLE_LINE + shape.rise)
        }
    }

    @Test
    fun theStandardShapesAreInicios() {
        assertEquals(240 to 360, CardShape.POSTER.w to CardShape.POSTER.h)
        assertEquals(352 to 198, CardShape.LAND.w to CardShape.LAND.h)
        assertEquals(320 to 180, CardShape.TILE.w to CardShape.TILE.h)
        // A cover as wide as a poster, a face larger than the boards' 150
        assertEquals(CardShape.POSTER.w, CardShape.SQUARE.w)
        assertEquals(CardShape.SQUARE.w, CardShape.SQUARE.h)
        assertTrue(CardShape.PERSON.w > 150)
        assertEquals(CardShape.PERSON.w / 2, CardShape.PERSON.radius)
    }

    /**
     * The apps' banners are made at the focused card's size, its lift and its picture's zoom together, so the tile looked at
     * shows them pixel for pixel: 346x194 counted the lift alone, and the zoom stretched them 5 % (the household's «los logos
     * de apps se ven un poco blurry», 10 December 2026).
     */
    @Test
    fun aFocusedCardsPictureIsCountedWithItsLiftAndItsZoom() {
        assertEquals(363 to 204, CardShape.TILE.focusedW to CardShape.TILE.focusedH)
        assertEquals(200 to 112, CardShape.APP_SMALL.focusedW to CardShape.APP_SMALL.focusedH)
        for (shape in CardShape.entries) {
            val drawn = shape.w * (1 + CardShape.LIFT_SCALE) * (1 + CardShape.ART_ZOOM)
            assertTrue("$shape: made at ${shape.focusedW}, drawn at $drawn", kotlin.math.abs(shape.focusedW - drawn) <= .5f)
        }
    }
}
