package com.vesper.tv

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.vesper.tv.ui.look.FaceCrop
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a person's photo is cut to its round frame: the face kept whole, never the middle of a portrait. */
class FacesTest {
    @Test
    fun aPortraitIsCutFromItsTop() {
        // TMDb's 2:3 portrait in a 164 circle: drawn 164 x 246, the top 164 shown (cut from the middle, 41 px were lost)
        assertEquals(0, FaceCrop.offset(246, 164))
        assertEquals(IntOffset(0, 0), FaceCrop.align(IntSize(164, 246), IntSize(164, 164), LayoutDirection.Ltr))
    }

    @Test
    fun aTallerPictureKeepsItsUpperThirdInTheMiddle() {
        // 1:2: its third at 109 of 328 sits at the frame's middle, 82
        assertEquals(-27, FaceCrop.offset(328, 164))
        // 1:3: never past its foot
        assertEquals(-82, FaceCrop.offset(492, 164))
    }

    @Test
    fun aSquareOrWidePictureIsNotMovedUpOrDown() {
        assertEquals(0, FaceCrop.offset(164, 164))
        // Wider than tall, cropped at its sides: centred across
        assertEquals(IntOffset(-41, 0), FaceCrop.align(IntSize(246, 164), IntSize(164, 164), LayoutDirection.Ltr))
    }

    @Test
    fun theFrameIsAlwaysCovered() {
        for (content in 164..600 step 7) {
            val y = FaceCrop.offset(content, 164)
            assert(y <= 0 && y + content >= 164) { "$content: $y" }
        }
    }
}
