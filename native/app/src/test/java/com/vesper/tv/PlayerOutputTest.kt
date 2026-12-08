package com.vesper.tv

import androidx.media3.common.text.Cue
import com.vesper.tv.player.DvPlay
import com.vesper.tv.player.SubtitleFrame
import com.vesper.tv.player.SubtitleFrame.Box
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the player's subtitles draw, and how Dolby Vision plays. */
class PlayerOutputTest {
    @Test
    fun aWidePictureIsFittedBetweenBandsAboveAndBelow() {
        // 2.39:1 on a 1920x1080 screen: 803 px tall, centred
        assertEquals(Box(0, 138, 1920, 941), SubtitleFrame.picture(1920, 1080, 2.39f))
        // 16:9 fills the screen
        assertEquals(Box(0, 0, 1920, 1080), SubtitleFrame.picture(1920, 1080, 16f / 9f))
    }

    @Test
    fun aNarrowPictureIsFittedBetweenBandsAtItsSides() {
        // 4:3: 1440 px wide, centred
        assertEquals(Box(240, 0, 1680, 1080), SubtitleFrame.picture(1920, 1080, 4f / 3f))
    }

    @Test
    fun anUnknownPictureTakesTheScreen() {
        assertEquals(Box(0, 0, 1920, 1080), SubtitleFrame.picture(1920, 1080, 0f))
        assertEquals(Box(0, 0, 0, 0), SubtitleFrame.picture(0, 0, 16f / 9f))
    }

    @Test
    fun theLinesKeepLeftOfASidePanel() {
        val picture = SubtitleFrame.picture(1920, 1080, 16f / 9f)
        assertEquals(picture, SubtitleFrame.lines(picture, 1920, 0))
        // Audio y subtítulos: 780 px at the right
        assertEquals(Box(0, 0, 1140, 1080), SubtitleFrame.lines(picture, 1920, 780))
        // A 4:3 picture ends before the panel begins only where the panel reaches into it
        val narrow = SubtitleFrame.picture(1920, 1080, 4f / 3f)
        assertEquals(Box(240, 0, 1140, 1080), SubtitleFrame.lines(narrow, 1920, 780))
        assertEquals(narrow, SubtitleFrame.lines(narrow, 1920, 200))
    }

    @Test
    fun theLinesNeverGetNarrowerThanAThirdOfThePicture() {
        val picture = SubtitleFrame.picture(1920, 1080, 16f / 9f)
        assertEquals(Box(0, 0, 640, 1080), SubtitleFrame.lines(picture, 1920, 1800))
    }

    @Test
    fun theLastLineEndsOverTheLooksMargin() {
        // Normal (8 %) on a 16:9 screen: 86 px over its foot; Más alta (16 %) twice that
        assertEquals(993.6f, SubtitleFrame.textFoot(Box(0, 0, 1920, 1080), .08f), .01f)
        assertEquals(907.2f, SubtitleFrame.textFoot(Box(0, 0, 1920, 1080), .16f), .01f)
        // A 2.39:1 film's lines end inside its picture, over the lower band
        assertEquals(876.76f, SubtitleFrame.textFoot(Box(0, 138, 1920, 941), .08f), .01f)
    }

    @Test
    fun aPictureEndsWhereItsPlaceAndHeightSay() {
        // PGS: placed by its top, 12 % high from 81 %
        assertEquals(.93f, SubtitleFrame.pictureFoot(.81f, Cue.ANCHOR_TYPE_START, .12f), .0001f)
        assertEquals(.87f, SubtitleFrame.pictureFoot(.81f, Cue.ANCHOR_TYPE_MIDDLE, .12f), .0001f)
        assertEquals(.81f, SubtitleFrame.pictureFoot(.81f, Cue.ANCHOR_TYPE_END, .12f), .0001f)
    }

    @Test
    fun theLinesKeepJustOverTheControlsFoot() {
        // The bar's parts named at 842: the last line, at 994, ends 24 px over it, 176 px higher
        assertEquals(175.6f, SubtitleFrame.lift(993.6f, 842f, 24f), .01f)
        // The skip over them, at 764: further up
        assertEquals(253.6f, SubtitleFrame.lift(993.6f, 764f, 24f), .01f)
        // Lines already over the foot (Más alta in a wide film) stay where they are
        assertEquals(0f, SubtitleFrame.lift(700f, 842f, 24f), .01f)
        assertEquals(0f, SubtitleFrame.lift(818f, 842f, 24f), .01f)
    }

    @Test
    fun dolbyVisionPlaysAsHevcWhereTheDisplayLacksIt() {
        // The household's Frame: HDR10 and HDR10+, no Dolby Vision
        assertEquals(DvPlay.HEVC, DvPlay.of("auto", displayDolbyVision = false))
        assertEquals(DvPlay.MEDIA3, DvPlay.of("auto", displayDolbyVision = true))
        assertEquals(DvPlay.HEVC, DvPlay.of("", displayDolbyVision = false))
        // The switches, whatever the display
        assertEquals(DvPlay.MEDIA3, DvPlay.of("media3", displayDolbyVision = false))
        assertEquals(DvPlay.DOLBY, DvPlay.of("dolby", displayDolbyVision = false))
        assertEquals(DvPlay.HEVC, DvPlay.of("hevc", displayDolbyVision = true))
    }
}
