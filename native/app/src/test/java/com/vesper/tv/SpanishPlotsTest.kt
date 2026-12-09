package com.vesper.tv

import com.vesper.tv.jellyfin.PlotLanguage
import com.vesper.tv.jellyfin.SpanishPlots
import com.vesper.tv.tmdb.SeasonEpisode
import com.vesper.tv.tmdb.TmdbRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

/** The Spanish plots kept on the device, and when a title TMDb had none for is asked again: invented ids and plots. */
class SpanishPlotsTest {
    private val film = UUID.fromString("0f0e0d0c-0b0a-4909-8807-060504030201")
    private val series = UUID.fromString("11111111-2222-4333-8444-555555555555")

    @Test
    fun whatIsKeptReadsBack() {
        val plots = mapOf(film to "Un barquero cruza el río cada noche con un pasajero que nunca habla.")
        val missed = mapOf(series to 20_400L)
        val (readPlots, readMissed) = SpanishPlots.decode(SpanishPlots.encode(plots, missed))!!
        assertEquals(plots, readPlots)
        assertEquals(missed, readMissed)
    }

    @Test
    fun geminisTranslationsAndItsDaysCountAreKeptAndAnOlderFileReadsWithNone() {
        val episode = UUID.fromString("22222222-3333-4444-8555-666666666666")
        val plots = mapOf(film to "Un barquero cruza el río cada noche con un pasajero que nunca habla.")
        // Only a plot kept is a translation kept: the episode has none
        val kept = SpanishPlots.decode(SpanishPlots.encode(plots, mapOf(series to 20_400L), setOf(film, episode),
            mapOf(episode to 20_401L), aiDay = 20_402L, aiAsked = 3))!!
        assertEquals(SpanishPlots.Kept(plots, mapOf(series to 20_400L), setOf(film), mapOf(episode to 20_401L), 20_402L, 3), kept)
        // A file of before the translations
        assertEquals(SpanishPlots.Kept(plots, emptyMap()), SpanishPlots.decode("""{"plots": {"$film": "${plots.getValue(film)}"}, "missed": {}}"""))
    }

    @Test
    fun aPlotKeptWithMarkdownsAsterisksReadsWithoutThem() {
        // Kept before PlotText, as TMDb wrote it
        val kept = SpanishPlots.decode("""{"plots": {"$film": "Basada en *El barquero del alba* de Inés Valdeolmos."}, "missed": {}}""")!!
        assertEquals(mapOf(film to "Basada en El barquero del alba de Inés Valdeolmos."), kept.plots)
    }

    @Test
    fun aBrokenFileOrStrangeEntriesReadAsNothing() {
        assertNull(SpanishPlots.decode("not json"))
        val (plots, missed) = SpanishPlots.decode("""{"plots": {"not-an-id": "x", "$film": "  "}, "missed": {"$series": -3}}""")!!
        assertTrue(plots.isEmpty())
        assertTrue(missed.isEmpty())
    }

    @Test
    fun aTitleWithNoSpanishPlotIsAskedAgainAfterAWeek() {
        assertTrue(SpanishPlots.lately(100, 100))
        assertTrue(SpanishPlots.lately(100, 100 + SpanishPlots.RETRY_DAYS - 1))
        assertFalse(SpanishPlots.lately(100, 100 + SpanishPlots.RETRY_DAYS))
        // A day ahead of today (a clock put back) is not kept
        assertFalse(SpanishPlots.lately(101, 100))
    }

    @Test
    fun theWalkReadsAsTheWordsDo() {
        // Apostrophes stay in a word, digits and signs split them, long words only count
        assertTrue(PlotLanguage.looksEnglish("It's 1999: the twins' father, a retired boxer, returns to their town with a debt and a secret."))
        assertFalse(PlotLanguage.looksEnglish("the the the"))
        assertFalse(PlotLanguage.looksEnglish(""))
        assertFalse(PlotLanguage.looksEnglish(null))
    }

    private val season = listOf(
        SeasonEpisode(1, "2031-03-04", "Una cartógrafa encuentra en el desván un mapa de un pueblo que no existe."),
        SeasonEpisode(2, "2031-03-11", "The mapmaker follows the old road north, where the river has changed its course."),
        SeasonEpisode(3, "2031-03-18", ""),
        SeasonEpisode(4, "", "Nadie recuerda quién trazó la última línea del mapa."),
    )

    @Test
    fun anEpisodesPlotIsTakenOnlyWhereItsNumberAndDateAgree() {
        val first = LocalDate.parse("2031-03-04")
        assertEquals(season[0].overview, SpanishPlots.episodePlot(season, 1, first))
        // A day apart: a premiere at midnight in another time zone
        assertEquals(season[0].overview, SpanishPlots.episodePlot(season, 1, first.plusDays(1)))
        assertEquals(season[0].overview, SpanishPlots.episodePlot(season, 1, first.minusDays(1)))
        // Three days apart, the numbering may not agree: nothing
        assertNull(SpanishPlots.episodePlot(season, 1, first.plusDays(3)))
        // An English plot, an empty one, a missing date or number: nothing
        assertNull(SpanishPlots.episodePlot(season, 2, LocalDate.parse("2031-03-11")))
        assertNull(SpanishPlots.episodePlot(season, 3, LocalDate.parse("2031-03-18")))
        assertNull(SpanishPlots.episodePlot(season, 4, LocalDate.parse("2031-03-25")))
        assertNull(SpanishPlots.episodePlot(season, 9, first))
    }

    @Test
    fun aSeasonReadsItsEpisodesNumbersDatesAndPlots() {
        val body = """{"episodes": [
            {"episode_number": 1, "air_date": "2031-03-04", "overview": "Una cartógrafa encuentra un mapa."},
            {"episode_number": 2, "air_date": null, "overview": null},
            {"episode_number": 0, "air_date": "2031-03-18", "overview": "Un especial sin número."},
            {"name": "Sin número"}
        ]}"""
        assertEquals(
            listOf(SeasonEpisode(1, "2031-03-04", "Una cartógrafa encuentra un mapa."), SeasonEpisode(2, "", "")),
            TmdbRead.seasonEpisodes(body),
        )
        assertEquals(emptyList<SeasonEpisode>(), TmdbRead.seasonEpisodes("{}"))
        assertNull(TmdbRead.seasonEpisodes("not json"))
    }

    @Test
    fun aTitlesPlotInAnotherLanguageReadsAlone() {
        assertEquals("Una cartógrafa encuentra un mapa.", TmdbRead.overview("""{"id": 7, "overview": " Una cartógrafa encuentra un mapa. "}"""))
        assertEquals("", TmdbRead.overview("""{"overview": null}"""))
        assertEquals("", TmdbRead.overview("{}"))
        assertNull(TmdbRead.overview("not json"))
    }
}
