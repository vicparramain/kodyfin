package com.vesper.tv

import com.vesper.tv.ui.look.Face
import com.vesper.tv.ui.look.FaceFrame
import com.vesper.tv.ui.look.Square
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Where a person's photo is cut to its round frame: about the face found in it, the whole head with room above, and the
 * picture's upper part where no face is found. Invented portraits: TMDb's 2:3 at 320 x 480, faces high, low, small, large,
 * near an edge, two of them, none.
 */
class FacesTest {
    private val w = 320
    private val h = 480

    /** The frame holds the picture whole: inside it, square. */
    private fun inside(square: Square) {
        assert(square.left >= 0 && square.top >= 0 && square.left + square.side <= w && square.top + square.side <= h) { "$square" }
    }

    @Test
    fun withNoFaceAPortraitIsCutFromItsTopAndASquareOneNotAtAll() {
        assertEquals(Square(0, 0, 320), FaceFrame.square(w, h, null))
        assertEquals(Square(0, 0, 300), FaceFrame.square(300, 300, null))
        // Wider than tall: its middle across
        assertEquals(Square(60, 0, 300), FaceFrame.square(420, 300, null))
        // Much taller: its upper third at the frame's middle, never past its foot
        assertEquals(Square(0, 107, 320), FaceFrame.square(320, 800, null))
    }

    @Test
    fun aFaceIsCentredWithTheWholeHeadAndRoomAbove() {
        // Eyes at the middle across, 40 % down, 50 px apart: 2.2 of them over the eyes, 2.6 under, a square of 240
        val square = FaceFrame.square(w, h, Face(.5f, .4f, 50f / w))
        assertEquals(240, square.side)
        assertEquals(40, square.left)
        assertEquals(192 - 110, square.top)
        inside(square)
    }

    @Test
    fun aFaceHighInThePictureKeepsTheFrameAtItsTop() {
        // The room above would reach past the picture's top: the frame starts at it
        val square = FaceFrame.square(w, h, Face(.5f, .12f, 50f / w))
        assertEquals(0, square.top)
        inside(square)
    }

    @Test
    fun aFaceLowInThePictureMovesTheFrameDown() {
        val square = FaceFrame.square(w, h, Face(.5f, .62f, 40f / w))
        // 192 square, the eyes (at 297.6) 88 under its top
        assertEquals(192, square.side)
        assertEquals(210, square.top)
        inside(square)
    }

    @Test
    fun aSmallFaceIsNotBlownUpPastHalfThePicture() {
        // Eyes 10 px apart would want a frame of 48: it keeps half the narrower side, the face at its middle
        val square = FaceFrame.square(w, h, Face(.5f, .3f, 10f / w))
        assertEquals(160, square.side)
        assertEquals(80, square.left)
        inside(square)
    }

    @Test
    fun aLargeFaceTakesThePictureWhole() {
        // Eyes 120 px apart want 576: as wide as the picture, no more
        val square = FaceFrame.square(w, h, Face(.5f, .45f, 120f / w))
        assertEquals(320, square.side)
        assertEquals(0, square.left)
        inside(square)
    }

    @Test
    fun aFaceNearAnEdgeKeepsTheFrameInsideThePicture() {
        val square = FaceFrame.square(w, h, Face(.92f, .3f, 50f / w))
        assertEquals(w - square.side, square.left)
        inside(square)
    }

    @Test
    fun ofTwoFacesTheLargerIsFollowedAndOfTwoAlikeTheHigher() {
        val near = Face(.35f, .4f, .16f)
        val behind = Face(.75f, .3f, .08f)
        assertEquals(near, FaceFrame.main(listOf(behind, near)))
        val upper = Face(.3f, .25f, .12f)
        val lower = Face(.7f, .5f, .12f)
        assertEquals(upper, FaceFrame.main(listOf(lower, upper)))
        assertNull(FaceFrame.main(emptyList()))
    }

    @Test
    fun theFrameIsAlwaysInsideThePicture() {
        for (x in 0..10) for (y in 0..10) for (eyes in listOf(.02f, .1f, .2f, .4f)) {
            inside(FaceFrame.square(w, h, Face(x / 10f, y / 10f, eyes)))
        }
    }
}
