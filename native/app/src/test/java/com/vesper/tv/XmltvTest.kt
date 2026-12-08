package com.vesper.tv

import com.vesper.tv.live.Genre
import com.vesper.tv.live.Genres
import com.vesper.tv.live.Xmltv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Reader
import java.io.StringReader

/** The guides read as streams: an invented XMLTV in the shapes of TDTChannels', dobleM's and Samsung's. */
class XmltvTest {
    /** 8 December 2026, 10:00 UTC. */
    private val ten = 1796724000L

    private val guide = """
        <?xml version="1.0" encoding="UTF-8"?>
        <tv generator-info-name="test">
          <channel id="Uno.TV"><display-name>Uno</display-name></channel>
          <programme channel="Uno.TV" start="20261208093000 +0000" stop="20261208100000 +0000">
            <title>Primera mañana</title>
            <desc>Un programa de la mañana.</desc>
            <icon src="https://pictures.example.invalid/m1.jpg" />
            <category>ENTERTAINMENT</category>
          </programme>
          <programme channel="Uno.TV" start="20261208110000 +0100" stop="20261208123000 +0100">
            <title lang="en">Noticias &amp; tiempo</title>
            <title lang="es">[COLOR gold]Noticias &amp; tiempo[/COLOR]</title>
            <sub-title lang="es">[COLOR SlateBlue]Informativo[/COLOR] | 2026 | TP</sub-title>
            <desc lang="es">· Las noticias del d&#237;a, con &quot;directos&quot;.
        [COLOR teal]· País:[/COLOR] España
        · Presenta: Nadie Inventado.</desc>
            <category>News / Current affairs</category>
          </programme>
          <programme channel="Dos.TV" start="20261208100000 +0000" stop="20261208110000 +0000">
            <title>Fuera de lista</title>
          </programme>
          <programme channel="Uno.TV" start="20261208113000 +0000" stop="20261208130000 +0000">
            <title>Cine: El faro invisible</title>
            <sub-title>El faro invisible</sub-title>
            <desc>Un farero que no existe.</desc>
            <category>Movie / Drama</category>
          </programme>
          <programme channel="Uno.TV" start="20261210100000 +0000" stop="20261210110000 +0000">
            <title>Pasado mañana</title>
          </programme>
        </tv>
    """.trimIndent()

    private fun read(reader: Reader = StringReader(guide), stopEarly: Boolean = false, art: Boolean = false) =
        Xmltv.read(reader, mapOf("Uno.TV" to "tdt:uno"), ten - 3600, ten + 36 * 3600, stopEarly, art)

    @Test
    fun theWantedChannelsProgrammesInTheWindow() {
        val programmes = read()["tdt:uno"]!!
        // Dos.TV is nobody's; the day after tomorrow is past the day and a half
        assertEquals(listOf("Primera mañana", "Noticias & tiempo", "Cine: El faro invisible"), programmes.map { it.title })
        assertEquals(setOf("tdt:uno"), read().keys)
        // Times with their offsets: 11:00 +0100 is 10:00 UTC
        assertEquals(ten, programmes[1].start)
        assertEquals(ten + 5400, programmes[1].stop)
        assertEquals(ten - 1800, programmes[0].start)
    }

    @Test
    fun theTextIsMadePlain() {
        val news = read()["tdt:uno"]!![1]
        // The Spanish title, its Kodi markup gone and its entities read
        assertEquals("Noticias & tiempo", news.title)
        // dobleM's sub-title is a line of facts, never an episode
        assertNull(news.subtitle)
        // The bullet gone, the lines of facts left out
        assertEquals("Las noticias del día, con \"directos\".", news.plot)
        assertEquals(Genre.NEWS, news.genre)
        val film = read()["tdt:uno"]!![2]
        assertEquals(Genre.FILM, film.genre)
        // A sub-title the title already holds is none
        assertNull(film.subtitle)
    }

    @Test
    fun picturesOnlyWhenAsked() {
        assertNull(read()["tdt:uno"]!![0].art)
        assertEquals("https://pictures.example.invalid/m1.jpg", read(art = true)["tdt:uno"]!![0].art)
    }

    @Test
    fun aGuideInSmallPiecesReadsTheSame() {
        // Tags and entities cut between two reads
        val drip = object : Reader() {
            private val inner = StringReader(guide)
            override fun read(cbuf: CharArray, off: Int, len: Int) = inner.read(cbuf, off, minOf(len, 7))
            override fun close() = inner.close()
        }
        assertEquals(read(), read(drip))
    }

    @Test
    fun readingStopsOnceTheWantedChannelsPassed() {
        // With the stop, Uno's programmes after Dos's are never read: dobleM lists each channel in one block
        val early = read(stopEarly = true)["tdt:uno"]!!
        assertEquals(listOf("Primera mañana", "Noticias & tiempo"), early.map { it.title })
    }

    @Test
    fun aLongPlotIsCutAtAWord() {
        val long = "palabra ".repeat(60)
        val plot = Xmltv.plot(long)!!
        assertTrue(plot.length <= Xmltv.MAX_PLOT + 1)
        assertTrue(plot.endsWith("palabra…"))
        assertNull(Xmltv.plot("· País: España\n· Reparto: Nadie"))
        // A line with a colon that is no fact stays
        assertEquals("Pazy: Que te recuerden.", Xmltv.plot("· Pazy: Que te recuerden.\n· País: España"))
    }

    @Test
    fun timesAndEntities() {
        assertEquals(ten, Xmltv.time("20261208100000 +0000"))
        assertEquals(ten, Xmltv.time("20261208100000"))
        assertEquals(ten, Xmltv.time("20261208050000 -0500"))
        assertNull(Xmltv.time("2026-12-08"))
        assertNull(Xmltv.time(null))
        assertEquals("a < b > c & 'd' é é", Xmltv.entities("a &lt; b &gt; c &amp; &apos;d&apos; &#233; &#xE9;"))
        assertEquals("&unknown; & alone", Xmltv.entities("&unknown; & alone"))
        assertEquals("x", Xmltv.attribute(" lang=\"x\" other='y'", "lang"))
        assertEquals("y", Xmltv.attribute(" lang=\"x\" other='y'", "other"))
        assertNull(Xmltv.attribute(" xlang=\"x\"", "lang"))
    }

    @Test
    fun theGuidesWordsForGenres() {
        assertEquals(Genre.WEATHER, Genres.of("News / Weather report"))
        assertEquals(Genre.NEWS, Genres.of("NEWS"))
        assertEquals(Genre.KIDS, Genres.of("Entertainment programmes for 6 to 14"))
        assertEquals(Genre.ENTERTAINMENT, Genres.of("Variety show"))
        assertEquals(Genre.DRAMA, Genres.of("Serious / Classical / Religious / Historical movie / Drama"))
        assertEquals(Genre.SCIFI, Genres.of("Science fiction / Fantasy / Horror"))
        assertEquals(Genre.SCIENCE, Genres.of("Education / Science / Factual topics"))
        assertEquals(Genre.SPORT, Genres.of("SPORTS"))
        assertEquals(Genre.ADVENTURE, Genres.of("Acción y aventura"))
        assertEquals(Genre.SCIFI, Genres.of("Ciencia ficción"))
        assertEquals(Genre.SERIES, Genres.of("SERIES"))
        assertNull(Genres.of("0"))
        assertNull(Genres.of(""))
        assertNull(Genres.of(null))
    }
}
