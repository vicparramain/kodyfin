package com.vesper.tv

import com.vesper.tv.ai.Cue
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.player.Chapter
import com.vesper.tv.player.EndCredits
import com.vesper.tv.player.EndFor
import com.vesper.tv.player.EndRules
import com.vesper.tv.player.Segments
import com.vesper.tv.player.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Where a film's credits start (Kodyfin's kodyfin.endcredits, kept) and when the end panel shows, on invented
 * subtitles, chapters and titles: the last line of dialogue, what is no dialogue, a scene after the credits,
 * the order of the guesses, the panel's windows and Más como esta.
 */
class EndCreditsTest {
    private fun s(seconds: Double) = (seconds * 1000).toLong()
    private fun span(from: Double, until: Double) = Span(s(from), s(until))

    /** 1 h 40 min. */
    private val length = s(6000.0)

    /** A stretch of dialogue: a line every few seconds. */
    private fun talk(start: Double, end: Double, every: Double = 4.0): List<Cue> {
        val found = mutableListOf<Cue>()
        var at = start
        while (at < end) {
            found += Cue(at, at + 2.5, "Línea a los ${at.toInt()} s.")
            at += every
        }
        return found
    }

    /** The invented film: dialogue until 5560 s, the credits at 5600 s. */
    private val film = talk(4800.0, 5560.0) + Cue(5557.5, 5560.0, "Hasta mañana, Inés.")

    @Test
    fun theLastLineSaysWhereTheFilmEnds() {
        val found = EndCredits.lines(film)
        assertEquals(span(5557.5, 5560.0), found.last())
        assertEquals(s(5560.0) to emptyList<Span>(), EndCredits.filmEnd(found, length))
        // 5 s after it
        assertEquals(EndCredits.Ending(s(5565.0), emptyList(), EndCredits.Source.DIALOGUE),
            EndCredits.guess(length, null, null, found, film = true))
    }

    @Test
    fun whatIsNotDialogueIsLeftOut() {
        val late = listOf(Cue(5580.0, 5583.0, "[Música]"), Cue(5600.0, 5604.0, "♪ Volveré a la orilla ♪"),
            Cue(5604.0, 5608.0, "♪ Volveré a la orilla\ncuando caiga el sol"), Cue(5608.0, 5612.0, "cuando caiga el sol ♪"),
            Cue(5620.0, 5624.0, "LA ORILLA NORTE"), Cue(5650.0, 5654.0, "Subtítulos: Ana Ruiz"),
            Cue(5700.0, 5704.0, "Traducción:\nAna Ruiz"), Cue(5750.0, 5754.0, "Subtitles by Ana Ruiz"),
            Cue(5800.0, 5804.0, "www.subtitulos-inventados.es"), Cue(5830.0, 5833.0, "(Risas)"))
        val found = EndCredits.lines(film + late)
        assertEquals(span(5557.5, 5560.0), found.last())
        assertEquals(s(5565.0), EndCredits.guess(length, null, null, found, film = true)?.startMs)
    }

    @Test
    fun capitalsAreSignsUnlessTheTrackWritesEverythingSo() {
        assertEquals(listOf(span(14.0, 16.0), span(20.0, 22.0)),
            EndCredits.lines(listOf(Cue(10.0, 12.0, "EL FARO DE LA ORILLA"), Cue(14.0, 16.0, "¡NO!"), Cue(20.0, 22.0, "Bien."))))
        val oldCaptions = (0 until 5).map { Cue(10.0 * it, 10.0 * it + 2, "WHERE ARE YOU GOING?") }
        assertEquals(5, EndCredits.lines(oldCaptions).size)
    }

    @Test
    fun aTitleCardCreditsInCapitalsAndTheDubsCreditsAreSigns() {
        val found = EndCredits.lines(listOf(Cue(5560.0, 5562.0, "Lo hice yo."),
            Cue(5590.0, 5594.0, "BASADA EN LOS\ncómics de la Orilla"),
            Cue(5690.0, 5694.0, "Orilla Norte, ¿quién si no?"),
            Cue(5700.0, 5704.0, "Supervisión creativa\nAna Ruiz")), titles = listOf("Orilla norte, ¿quien si no?"))
        assertEquals(listOf(span(5560.0, 5562.0)), found)
    }

    @Test
    fun signsReadFromPicturesAreSignsToo() {
        // A track read from pictures takes I for l and ¡ for i: the end card is still a sign
        val found = EndCredits.lines(talk(3000.0, 3260.0) + listOf(Cue(3269.0, 3271.0, "iSí!"), Cue(3378.0, 3381.0, "FlN"),
            Cue(3382.0, 3386.0, "iHASTA LA PRÓXlMA AVENTURA!"), Cue(3390.0, 3392.0, "DÍA 1")))
        assertEquals(span(3269.0, 3271.0), found.last())
    }

    @Test
    fun aSceneAfterTheCreditsIsSteppedAsideFor() {
        // The credits roll from 5600 s; at the very end a short scene with three lines
        val post = listOf(Cue(5962.0, 5964.0, "¿Hay alguien?"), Cue(5966.0, 5968.0, "Aquí."), Cue(5970.0, 5973.0, "Ya era hora."))
        val found = EndCredits.lines(film + post)
        assertEquals(s(5560.0) to listOf(span(5952.0, 5978.0)), EndCredits.filmEnd(found, length))
        assertEquals(EndCredits.Ending(s(5565.0), listOf(span(5952.0, 5978.0)), EndCredits.Source.DIALOGUE),
            EndCredits.guess(length, null, null, found, film = true))
        // A lone line at the very end too: the panel goes before it
        val lone = EndCredits.lines(film + Cue(5990.0, 5992.0, "¿Inés?"))
        assertEquals(listOf(span(5980.0, 5997.0)), EndCredits.guess(length, null, null, lone, film = true)?.scenes)
    }

    @Test
    fun linesAfterALongSilenceCountAsTheFilmAwayFromTheEnd() {
        // A wordless stretch of three minutes, then the film's last words, then the credits: never covered
        val found = EndCredits.lines(film + Cue(5745.0, 5748.0, "Vuelvo a casa, Tomás."))
        assertEquals(s(5748.0) to emptyList<Span>(), EndCredits.filmEnd(found, length))
        assertEquals(s(5753.0), EndCredits.guess(length, null, null, found, film = true)?.startMs)
    }

    @Test
    fun aTrackThatStopsShortSaysNothing() {
        // Its last line 2000 s before the end: another cut, a partial track
        val found = EndCredits.lines(talk(100.0, 4000.0))
        assertNull(EndCredits.filmEnd(found, length))
        assertEquals(EndCredits.Source.LENGTH, EndCredits.guess(length, null, null, found, film = true)?.source)
        assertNull(EndCredits.filmEnd(emptyList(), length))
    }

    @Test
    fun theFilesCreditsChapterNearTheEndDecides() {
        val found = EndCredits.lines(film)
        // Taken whatever the dialogue says (a song written as lines plays over it)
        assertEquals(EndCredits.Ending(s(5520.0), emptyList(), EndCredits.Source.MARK),
            EndCredits.guess(length, s(5520.0), null, found, film = true))
        assertTrue(EndCredits.decided(s(5600.0), length))
        // Not near the end: not believed, the dialogue says
        assertFalse(EndCredits.decided(s(2000.0), length))
        assertEquals(s(5565.0), EndCredits.guess(length, s(2000.0), null, found, film = true)?.startMs)
        assertFalse(EndCredits.decided(null, length))
        // The picture after it, a scene the panel steps aside for
        assertEquals(listOf(span(5900.0, 5990.0)),
            EndCredits.guess(length, s(5600.0), span(5900.0, 5990.0), found, film = true)?.scenes)
    }

    @Test
    fun withoutLinesOrAChapterAShareOfAFilmsLengthOrAnEpisodesLastMinute() {
        // 7 % before the end, at least 3 minutes
        assertEquals(EndCredits.Ending(s(5580.0), emptyList(), EndCredits.Source.LENGTH),
            EndCredits.guess(length, null, null, null, film = true))
        assertEquals(s(2220.0), EndCredits.guess(s(2400.0), null, null, null, film = true)?.startMs)
        assertEquals(s(2340.0), EndCredits.guess(s(2400.0), null, null, null, film = false)?.startMs)
        assertNull(EndCredits.guess(0L, null, null, null, film = true))
    }

    @Test
    fun theChaptersSayTheCreditsAndTheSceneAfterThem() {
        val filmLength = s(6300.0)
        // Credits, a scene, the rest of the credits
        val pieces = Segments.of(listOf(Chapter(0, "Capítulo 1"), Chapter(s(5900.0), "Credits"), Chapter(s(6100.0), "Escena"),
            Chapter(s(6200.0), "End Credits")), filmLength)
        val (mark, scene) = EndCredits.chapterMark(pieces, filmLength)
        assertEquals(s(5900.0), mark)
        assertEquals(span(6100.0, 6200.0), scene)
        val ending = EndCredits.guess(filmLength, mark, scene, null, film = true)!!
        assertEquals(listOf(span(5900.0, 6100.0), span(6200.0, 6301.0)), EndCredits.windows(ending, filmLength))
        // A scene to the end: the panel goes as it starts
        val toTheEnd = Segments.of(listOf(Chapter(0, "Capítulo 1"), Chapter(s(5900.0), "Credits"), Chapter(s(6100.0), "Escena")),
            filmLength)
        val (start, after) = EndCredits.chapterMark(toTheEnd, filmLength)
        assertEquals(listOf(span(5900.0, 6100.0)),
            EndCredits.windows(EndCredits.guess(filmLength, start, after, null, film = true)!!, filmLength))
        // Credits to the end, or under 20 s of picture after them: no scene
        val whole = Segments.of(listOf(Chapter(0, "Capítulo 1"), Chapter(s(5980.0), "Créditos"), Chapter(s(6290.0), "Logo")),
            filmLength)
        assertEquals(s(5980.0) to null, EndCredits.chapterMark(whole, filmLength))
        assertEquals(null to null, EndCredits.chapterMark(Segments.of(listOf(Chapter(0, "Capítulo 1")), filmLength), filmLength))
    }

    @Test
    fun theWindowsFollowTheDialogueAndStepAsideForAScene() {
        val filmLength = s(6300.0)
        // Until the dialogue is read: the share of the length
        assertEquals(listOf(span(5859.0, 6301.0)),
            EndCredits.windows(EndCredits.guess(filmLength, null, null, null, film = true)!!, filmLength))
        // The last line ends at 5954 s: the credits 5 s after it; a scene with words at the very end
        val lines = (0 until 14).map { span(5900.0 + 4 * it, 5902.0 + 4 * it) } + listOf(span(6270.0, 6272.0), span(6275.0, 6280.0))
        assertEquals(listOf(span(5959.0, 6260.0), span(6285.0, 6301.0)),
            EndCredits.windows(EndCredits.guess(filmLength, null, null, lines, film = true)!!, filmLength))
        // A series' last episode without a mark: its dialogue, else its last minute
        val episode = s(3060.0)
        assertEquals(listOf(span(3000.0, 3061.0)), EndCredits.windows(EndCredits.guess(episode, null, null, null, film = false)!!, episode))
        val said = (0 until 10).map { span(2900.0 + 4 * it, 2902.0 + 4 * it) }
        assertEquals(span(2943.0, 3061.0), EndCredits.windows(EndCredits.guess(episode, null, null, said, film = false)!!, episode).first())
        // A window left under 5 s by a scene is none
        val tight = EndCredits.Ending(s(5000.0), listOf(span(5003.0, 6302.0)), EndCredits.Source.DIALOGUE)
        assertEquals(emptyList<Span>(), EndCredits.windows(tight, filmLength))
    }

    @Test
    fun aFilmAndASeriesLastEpisodeGetThePanel() {
        assertEquals(EndFor.FILM, EndRules.endFor(Kind.MOVIE, nextKnown = false, hasNext = false, on = true))
        assertEquals(EndFor.SERIES, EndRules.endFor(Kind.EPISODE, nextKnown = true, hasNext = false, on = true))
        // An episode with one after it gets the next episode's card; one not looked up yet, nothing
        assertNull(EndRules.endFor(Kind.EPISODE, nextKnown = true, hasNext = true, on = true))
        assertNull(EndRules.endFor(Kind.EPISODE, nextKnown = false, hasNext = false, on = true))
        // Al acabar una película: No mostrar, for films and series alike
        assertNull(EndRules.endFor(Kind.MOVIE, nextKnown = false, hasNext = false, on = false))
        assertNull(EndRules.endFor(Kind.EPISODE, nextKnown = true, hasNext = false, on = false))
    }

    @Test
    fun thePanelReadsAheadShowsInItsWindowsAndBackHidesItUntilASeekBeforeIt() {
        val minute = 60_000L
        assertFalse(EndRules.readNow(49 * minute, 100 * minute))
        assertTrue(EndRules.readNow(50 * minute, 100 * minute))
        assertFalse(EndRules.readNow(50 * minute, 0L))
        // The dialogue 45 s after where playback began
        assertFalse(EndRules.dialogueNow(20 * minute, 20 * minute + 44_000L))
        assertTrue(EndRules.dialogueNow(20 * minute, 20 * minute + 45_000L))
        val windows = listOf(span(5900.0, 6100.0), span(6200.0, 6301.0))
        assertFalse(EndRules.due(windows, s(5899.0)))
        assertTrue(EndRules.due(windows, s(5900.0)))
        assertFalse(EndRules.due(windows, s(6150.0)))
        assertTrue(EndRules.due(windows, s(6250.0)))
        // Hidden with Back: still in the credits it stays hidden, back before them it comes again
        assertFalse(EndRules.hiddenEnds(windows, s(6100.0)))
        assertTrue(EndRules.hiddenEnds(windows, s(3000.0)))
        assertFalse(EndRules.hiddenEnds(emptyList(), s(3000.0)))
    }

    @Test
    fun masComoEstaLeavesOutTheFilmItsCopiesAndWhatWasDislikedAndPutsWhatWasWatchedLast() {
        var next = 0L
        fun title(name: String, year: Int, played: Boolean = false) =
            Title(id = UUID(0L, ++next), kind = Kind.MOVIE, name = name, year = year, played = played)
        val playing = title("Orilla Norte", 2021)
        val disliked = title("El Faro Mudo", 2019)
        val similar = listOf(
            title("Orilla Norte", 2021),
            title("La Marea Lenta", 2018, played = true),
            disliked,
            title("Cielo de Sal", 2016),
            title("Cielo de Sal", 2016),
            title("Puerto Gris", 2020),
        ) + (1..10).map { title("Invento $it", 2000 + it) }
        val picks = EndRules.picks(similar, playing, setOf(EndRules.recordKey(disliked)))
        assertEquals(EndRules.CARDS, picks.size)
        assertEquals(listOf("Cielo de Sal", "Puerto Gris", "Invento 1"), picks.take(3).map { it.name })
        assertFalse(picks.any { it.name == "Orilla Norte" || it.name == "El Faro Mudo" })
        // Watched ones after the rest: past the eight here
        assertFalse(picks.any { it.played })
        val few = EndRules.picks(similar.take(4), playing, emptySet())
        assertEquals(listOf("El Faro Mudo", "Cielo de Sal", "La Marea Lenta"), few.map { it.name })
        assertEquals(32, EndRules.recordKey(playing).length)
    }
}
