package com.vesper.tv

import com.vesper.tv.ui.look.SoftBlur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The soft light's blur (Música's backdrop): one box pass, on invented pixels. */
class SoftBlurTest {
    private fun grey(level: Int) = (0xFF shl 24) or (level shl 16) or (level shl 8) or level

    private fun level(pixel: Int) = pixel and 0xFF

    @Test
    fun aPlainPictureStaysAsItWas() {
        val src = IntArray(12) { grey(120) }
        val dst = IntArray(12)
        SoftBlur.pass(src, dst, 4, 3, 2, horizontal = true)
        assertTrue(dst.all { it == grey(120) })
        SoftBlur.pass(src, dst, 4, 3, 2, horizontal = false)
        assertTrue(dst.all { it == grey(120) })
    }

    @Test
    fun aBrightPixelSpreadsEvenlyOverItsWindow() {
        val src = IntArray(9) { grey(0) }.also { it[4] = grey(255) }
        val dst = IntArray(9)
        SoftBlur.pass(src, dst, 9, 1, 1, horizontal = true)
        assertEquals(listOf(0, 0, 0, 85, 85, 85, 0, 0, 0), dst.map(::level))
        assertTrue(dst.all { it ushr 24 == 0xFF })
    }

    @Test
    fun theEdgesHoldTheirOwnColour() {
        // A white first pixel: past the edge counts as white too, so the edge stays brighter than a middle would
        val src = IntArray(5) { grey(0) }.also { it[0] = grey(255) }
        val dst = IntArray(5)
        SoftBlur.pass(src, dst, 5, 1, 1, horizontal = true)
        assertEquals(listOf(170, 85, 0, 0, 0), dst.map(::level))
    }

    @Test
    fun aColumnPassReadsDownTheColumns() {
        // 2 wide, 3 tall: the bright pixel in the middle of the first column reaches its neighbours above and below only
        val src = IntArray(6) { grey(0) }.also { it[2] = grey(255) }
        val dst = IntArray(6)
        SoftBlur.pass(src, dst, 2, 3, 1, horizontal = false)
        assertEquals(listOf(85, 0, 85, 0, 85, 0), dst.map(::level))
    }
}
