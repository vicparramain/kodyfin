package com.vesper.tv

import com.vesper.tv.player.AudioMark
import com.vesper.tv.player.SeriesMemory
import com.vesper.tv.player.SubtitleMark
import com.vesper.tv.player.SubtitlePick
import com.vesper.tv.player.TrackInfo
import com.vesper.tv.player.TrackName
import com.vesper.tv.player.TrackRules
import com.vesper.tv.player.TrackWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * En directo's Audio y subtítulos: whether a channel's stream offers anything to choose, how its closed captions are
 * named, and how a pick kept for the channel is found again in its stream the next time it is put on (invented streams).
 */
class LiveTracksTest {
    private val spanish = Locale.forLanguageTag("es-ES")
    private val words = TrackWords(mono = "Mono", stereo = "Estéreo", forced = "(forzados)",
        forcedNote = "Solo carteles y otros idiomas", full = "completos", unknown = "Desconocido", captions = "Subtítulos",
        captionsNote = "Si el canal los emite")

    /** A broadcaster's HLS stream: its sounds (AAC, stereo) and the captions Media3 supposes where it declares none. */
    private val spanishAudio = TrackInfo("es", null, 2, "audio/mp4a-latm")
    private val described = TrackInfo("es", "Audiodescripción", 2, "audio/mp4a-latm")
    private val original = TrackInfo("en", "Versión original", 2, "audio/mp4a-latm")
    private val supposedCaptions = TrackInfo(null, null, mime = "application/cea-608")
    private val declaredCaptions = TrackInfo("es", "Español", mime = "application/cea-608")

    @Test
    fun aStreamWithOneSoundAndNoSubtitlesOffersNothing() {
        assertFalse(TrackRules.offersChoice(audios = 1, texts = 0))
        assertFalse(TrackRules.offersChoice(audios = 0, texts = 0))
        assertTrue(TrackRules.offersChoice(audios = 2, texts = 0))
        assertTrue(TrackRules.offersChoice(audios = 1, texts = 1))
    }

    @Test
    fun closedCaptionsAreNamedByTheirLanguageOrAsSubtitles() {
        assertTrue(TrackRules.captions(supposedCaptions))
        assertTrue(TrackRules.captions(TrackInfo(null, null, mime = "application/cea-708")))
        assertFalse(TrackRules.captions(TrackInfo("es", null, mime = "text/vtt")))
        // Declared by the stream: its language, and the stream's own name for them says nothing more
        assertEquals(TrackName("Español (CC)"), TrackRules.subtitleName(declaredCaptions, listOf(declaredCaptions), spanish, words))
        // Supposed by Media3 in a stream that declares none: they may never come, and the row says so
        assertEquals(TrackName("Subtítulos (CC)", "Si el canal los emite"),
            TrackRules.subtitleName(supposedCaptions, listOf(supposedCaptions), spanish, words))
        // Declared with no language, by a channel's number alone
        val numbered = TrackInfo(null, "CC1", mime = "application/cea-608")
        assertEquals(TrackName("Subtítulos (CC)"), TrackRules.subtitleName(numbered, listOf(numbered), spanish, words))
        // A stream's subtitles that are not captions keep their own names
        val vtt = TrackInfo("es", null, mime = "text/vtt")
        assertEquals(TrackName("Español"), TrackRules.subtitleName(vtt, listOf(vtt, supposedCaptions), spanish, words))
    }

    @Test
    fun aSoundPickedForTheChannelIsFoundAgainInItsStream() {
        // Audiodescripción picked: the same rendition the next time, by its name
        val mark = SeriesMemory.mark(described, 1, 3)
        assertEquals(AudioMark("es", "Audiodescripción", 2, "audio/mp4a-latm", 1, 3), mark)
        assertEquals(1, SeriesMemory.audioIn(mark, listOf(spanishAudio, described, original)))
        // The stream lists its sounds in another order now: still the description
        assertEquals(2, SeriesMemory.audioIn(mark, listOf(original, spanishAudio, described)))
    }

    @Test
    fun captionsPickedForTheChannelAreFoundAgainInItsStream() {
        // The captions Media3 supposes, picked: found again by having no language, as they are named
        val mark = SubtitleMark(off = false, language = TrackRules.language(supposedCaptions), forced = false)
        assertEquals(SubtitlePick.Track(0), SeriesMemory.subtitleIn(mark, listOf(supposedCaptions)))
        // A stream without them this time: nothing found, and a broadcaster's subtitles stay off
        assertNull(SeriesMemory.subtitleIn(mark, emptyList()))
        // Spanish captions picked where the stream declares them beside English ones
        val spanishMark = SubtitleMark(off = false, language = TrackRules.language(declaredCaptions), forced = false)
        assertEquals(SubtitlePick.Track(1), SeriesMemory.subtitleIn(spanishMark,
            listOf(TrackInfo("en", "English", mime = "application/cea-608"), declaredCaptions)))
        // Desactivados picked: off, whatever the stream has
        assertEquals(SubtitlePick.Off, SeriesMemory.subtitleIn(SubtitleMark(off = true, language = null, forced = false),
            listOf(declaredCaptions)))
    }
}
