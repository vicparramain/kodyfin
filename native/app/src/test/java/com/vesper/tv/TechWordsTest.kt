package com.vesper.tv

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import com.vesper.tv.player.TechDetails
import com.vesper.tv.player.TechWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** Detalles técnicos' words: what Media3 names, said plainly, in Spanish's numbers. */
class TechWordsTest {
    private val es = Locale.forLanguageTag("es-ES")

    @Test
    fun framesAndScreensReadAsTheySay() {
        assertEquals("3840 × 2160 · 23,976 fps", TechWords.size(3840, 2160, 23.976f, es))
        assertEquals("1920 × 1080 · 25 fps", TechWords.size(1920, 1080, 25f, es))
        assertEquals("1920 × 1080", TechWords.size(1920, 1080, -1f, es))
        assertEquals("3840 × 2160 · 59,94 Hz", TechWords.screen(3840, 2160, 59.94f, es))
        assertEquals("44,1 kHz", TechWords.rate(44_100, es))
        assertEquals("48 kHz", TechWords.rate(48_000, es))
        assertNull(TechWords.rate(-1, es))
    }

    @Test
    fun theRangeComesFromDolbyVisionOrTheTransfer() {
        assertEquals(TechDetails.Range.DOLBY_VISION, TechWords.range(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.05.06", null))
        assertEquals(TechDetails.Range.DOLBY_VISION, TechWords.range(MimeTypes.VIDEO_H265, "dvh1.08.06", C.COLOR_TRANSFER_ST2084))
        assertEquals(TechDetails.Range.HDR10, TechWords.range(MimeTypes.VIDEO_H265, "hvc1.2.4.L153.B0", C.COLOR_TRANSFER_ST2084))
        assertEquals(TechDetails.Range.HLG, TechWords.range(MimeTypes.VIDEO_H265, "hvc1.2.4.L153.B0", C.COLOR_TRANSFER_HLG))
        assertEquals(TechDetails.Range.SDR, TechWords.range(MimeTypes.VIDEO_H264, "avc1.640028", C.COLOR_TRANSFER_SDR))
        assertEquals(8, TechWords.visionProfile("dvhe.08.06"))
        assertNull(TechWords.visionProfile("hvc1.2.4.L153.B0"))
    }

    @Test
    fun codecsAndDecodersByTheirNames() {
        assertEquals("HEVC · Main 10", TechWords.videoCodec(MimeTypes.VIDEO_H265, "hvc1.2.4.L153.B0"))
        assertEquals("HEVC", TechWords.videoCodec(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06"))
        assertEquals("H.264", TechWords.videoCodec(MimeTypes.VIDEO_H264, "avc1.640028"))
        assertEquals(true, TechWords.hardware("c2.amlogic.hevc.decoder"))
        assertEquals(false, TechWords.hardware("c2.android.avc.decoder"))
        assertEquals(false, TechWords.hardware("OMX.google.h264.decoder"))
        assertNull(TechWords.hardware(null))
        assertEquals("E-AC-3 Atmos · 5.1 · 48 kHz", TechWords.audio(MimeTypes.AUDIO_E_AC3_JOC, 6, 48_000, es, "Mono", "Estéreo"))
        assertEquals("AAC · Estéreo · 44,1 kHz", TechWords.audio(MimeTypes.AUDIO_AAC, 2, 44_100, es, "Mono", "Estéreo"))
        assertEquals("TrueHD · 7.1", TechWords.audio(MimeTypes.AUDIO_TRUEHD, 8, -1, es, "Mono", "Estéreo"))
    }
}
