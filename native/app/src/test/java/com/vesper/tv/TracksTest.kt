package com.vesper.tv

import com.vesper.tv.player.TrackInfo
import com.vesper.tv.player.TrackWords
import com.vesper.tv.player.TrackRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The player's tracks: their languages, their names in the panel and the subtitles that set themselves. */
class TracksTest {
    private val spanish = Locale.forLanguageTag("es-ES")
    private val words = TrackWords(mono = "Mono", stereo = "Estéreo", forced = "(forzados)",
        forcedNote = "Solo carteles y otros idiomas", full = "completos", unknown = "Desconocido", captions = "Subtítulos",
        captionsNote = "Si el canal los emite")

    @Test
    fun aTracksLanguageComesFromItsCodeElseItsTitle() {
        assertEquals("es", TrackRules.language(TrackInfo("es", null)))
        assertEquals("es", TrackRules.language(TrackInfo("spa", null)))
        assertEquals("es", TrackRules.language(TrackInfo("es-419", "Latino")))
        assertEquals("ja", TrackRules.language(TrackInfo("jpn", null)))
        assertEquals("es", TrackRules.language(TrackInfo(null, "Castellano [Forzado]")))
        assertEquals("en", TrackRules.language(TrackInfo(null, "1.[Eng].srt")))
        assertEquals("ja", TrackRules.language(TrackInfo("und", "Japonés")))
        assertNull(TrackRules.language(TrackInfo("und", null)))
        // A Spanish word that is also a code elsewhere names no language
        assertNull(TrackRules.language(TrackInfo(null, "Comentario por el director")))
    }

    @Test
    fun aTrackOfTheSignsIsForcedByItsFlagOrItsTitle() {
        assertTrue(TrackRules.forced(TrackInfo("es", null, forcedFlag = true)))
        assertTrue(TrackRules.forced(TrackInfo("en", "Signs & Songs")))
        assertTrue(TrackRules.forced(TrackInfo(null, "Forzados Castellano")))
        assertFalse(TrackRules.forced(TrackInfo("es", "Castellano")))
    }

    @Test
    fun subtitlesInSpanishWhenTheAudioIsNot() {
        val forcedEs = TrackInfo("es", "Castellano [Forzado]")
        val fullEs = TrackInfo("es", "Castellano")
        val english = TrackInfo("en", null)
        // Japanese audio: the full Spanish track, never the signs
        assertEquals(1, TrackRules.subtitleFor(TrackInfo("ja", null), listOf(forcedEs, fullEs, english)))
        // Spanish audio: only the signs and the other languages on screen
        assertEquals(1, TrackRules.subtitleFor(TrackInfo("es", null), listOf(fullEs, forcedEs)))
        assertNull(TrackRules.subtitleFor(TrackInfo("es", null), listOf(fullEs, english)))
        // Spanish audio known only by its title
        assertNull(TrackRules.subtitleFor(TrackInfo(null, "Castellano"), listOf(fullEs)))
        // No full Spanish track: the forced one is better than nothing
        assertEquals(1, TrackRules.subtitleFor(TrackInfo("en", null), listOf(english, forcedEs)))
        // Audio of no known language counts as another
        assertEquals(0, TrackRules.subtitleFor(TrackInfo("und", null), listOf(fullEs)))
        assertNull(TrackRules.subtitleFor(TrackInfo("en", null), listOf(english)))
    }

    @Test
    fun aTracksNameSaysItsLanguageChannelsAndFormat() {
        assertEquals("Español · 5.1 · Dolby Digital+", TrackRules.audioName(TrackInfo("es", null, 6, "audio/eac3"), spanish, words).name)
        assertEquals("Japonés · Estéreo · AAC", TrackRules.audioName(TrackInfo("ja", "Japanese", 2, "audio/mp4a-latm"), spanish, words).name)
        assertEquals("Inglés · 7.1 · Dolby Atmos", TrackRules.audioName(TrackInfo("en", null, 8, "audio/eac3-joc"), spanish, words).name)
        // A title that says more than the language goes under the name
        assertEquals("Castellano", TrackRules.audioName(TrackInfo("es", "Castellano", 6, "audio/ac3"), spanish, words).note)
        assertNull(TrackRules.audioName(TrackInfo("ja", "Japanese", 2, "audio/aac"), spanish, words).note)
        assertEquals("Desconocido", TrackRules.audioName(TrackInfo(null, null), spanish, words).name)
    }

    @Test
    fun subtitleNamesTellTheSignsFromTheFullTrack() {
        val forcedEs = TrackInfo("es", "Castellano [Forzado]")
        val fullEs = TrackInfo("es", "Castellano")
        val english = TrackInfo("en", "1.[Eng].srt")
        val sdh = TrackInfo("en", "SDH")
        val all = listOf(forcedEs, fullEs, english, sdh)
        val forcedName = TrackRules.subtitleName(forcedEs, all, spanish, words)
        assertEquals("Español (forzados)", forcedName.name)
        assertEquals("Solo carteles y otros idiomas", forcedName.note)
        assertEquals("Español completos", TrackRules.subtitleName(fullEs, all, spanish, words).name)
        assertEquals("Inglés", TrackRules.subtitleName(english, all, spanish, words).name)
        assertNull(TrackRules.subtitleName(english, all, spanish, words).note)
        assertEquals("SDH", TrackRules.subtitleName(sdh, all, spanish, words).note)
        // Alone, a full track is just its language
        assertEquals("Español", TrackRules.subtitleName(fullEs, listOf(fullEs), spanish, words).name)
    }
}
