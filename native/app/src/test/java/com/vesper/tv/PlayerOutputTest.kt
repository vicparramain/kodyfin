package com.vesper.tv

import com.vesper.tv.player.DvPlay
import com.vesper.tv.player.SubtitleFrame
import com.vesper.tv.player.SubtitleFrame.Box
import com.vesper.tv.player.subtitlesAway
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
    fun theLinesKeepAwayWhileTheControlsShowAndStayBesideASidePanel() {
        // Playing with nothing on screen: the lines show
        assertEquals(false, subtitlesAway(controlsShown = false, panelOpen = false, covered = false))
        // The controls up, paused or playing: the lines fade out rather than rise to the picture's middle
        assertEquals(true, subtitlesAway(controlsShown = true, panelOpen = false, covered = false))
        // Audio y subtítulos, Info, Episodios: they stay, left of the panel, at their height
        assertEquals(false, subtitlesAway(controlsShown = false, panelOpen = true, covered = false))
        assertEquals(false, subtitlesAway(controlsShown = true, panelOpen = true, covered = false))
        // The pause screen, ¿Qué me he perdido? and the end panel cover the picture
        assertEquals(true, subtitlesAway(controlsShown = false, panelOpen = false, covered = true))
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
