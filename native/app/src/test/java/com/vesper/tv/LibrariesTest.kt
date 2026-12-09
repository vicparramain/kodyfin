package com.vesper.tv

import com.vesper.tv.daily.IndexEntry
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.Hidden
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Libraries
import com.vesper.tv.jellyfin.Library
import com.vesper.tv.jellyfin.Shelf
import com.vesper.tv.jellyfin.Title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The server's libraries as Bibliotecas, its rows and the switches read them: invented libraries and titles. */
class LibrariesTest {
    private fun id(n: Long) = UUID(0x11B5L, n)

    private val novedades = Library(id(1), "01.- Novedades Películas", series = false)
    private val estrenos = Library(id(2), "02 - Estrenos cine", series = false)
    private val peliculas = Library(id(3), "03. Películas", series = false)
    private val series = Library(id(4), "Series", series = true)
    private val anime = Library(id(5), "4K Anime", series = true)
    private val all = listOf(novedades, estrenos, peliculas, series, anime)

    @Test
    fun theNumericPrefixGoesAndOtherDigitsStay() {
        assertEquals("Novedades Películas", Libraries.stripPrefix("01.- Novedades Películas"))
        assertEquals("Cine", Libraries.stripPrefix("1. Cine"))
        assertEquals("Estrenos", Libraries.stripPrefix("03 - Estrenos"))
        assertEquals("4K Películas", Libraries.stripPrefix("4K Películas"))
        assertEquals("2001 Odisea", Libraries.stripPrefix("2001 Odisea"))
        // Nothing but a prefix keeps its name
        assertEquals("07.", Libraries.stripPrefix("07."))
    }

    @Test
    fun everyLibraryOnHasItsTileAndRowAndNovedadesItsTileAlone() {
        // Estrenos cine too: its switch decides, as every library's
        assertEquals(listOf(novedades, estrenos, peliculas, series, anime), Libraries.tiles(all, emptySet()))
        assertEquals(listOf(estrenos, peliculas, series, anime), Libraries.rows(all, emptySet()))
        assertEquals(novedades, Libraries.novedades(all))
    }

    @Test
    fun estrenosCineSwitchedOffHasNeither() {
        assertEquals(listOf(novedades, peliculas, series, anime), Libraries.tiles(all, setOf(estrenos.id)))
        assertEquals(listOf(peliculas, series, anime), Libraries.rows(all, setOf(estrenos.id)))
    }

    @Test
    fun aLibrarySwitchedOffLosesItsTileAndRowAndNovedadesStaysTheSame() {
        assertEquals(listOf(estrenos, peliculas, anime), Libraries.tiles(all, setOf(novedades.id, series.id)))
        // Novedades switched off: the next library of films does not lose its row in its place
        assertEquals(listOf(estrenos, peliculas, anime), Libraries.rows(all, setOf(novedades.id, series.id)))
    }

    @Test
    fun eachPlaceOfTheRailListsItsLibrariesButThoseSwitchedOff() {
        // Películas the films', Series the series', Anime and Documentales every one (by name and by genre)
        assertEquals(listOf(novedades, estrenos, peliculas), Libraries.forPlace(all, Shelf.MOVIES, emptySet()))
        assertEquals(listOf(series, anime), Libraries.forPlace(all, Shelf.SERIES, emptySet()))
        assertEquals(all, Libraries.forPlace(all, Shelf.ANIME, emptySet()))
        // A library switched off is nowhere, its place's list included
        assertEquals(listOf(novedades, peliculas, series, anime), Libraries.forPlace(all, Shelf.DOCUMENTARIES, setOf(estrenos.id)))
        // A library's grid and a genre's have no choice of their own
        assertEquals(emptyList<Library>(), Libraries.forPlace(all, Shelf.Genre("Drama"), emptySet()))
        assertTrue(Libraries.chosenPerPlace(Shelf.SERIES))
        assertFalse(Libraries.chosenPerPlace(Shelf.Library(anime.id, anime.shown, series = true)))
        assertFalse(Libraries.chosenPerPlace(Shelf.Genre("Drama")))
    }

    @Test
    fun theLibrariesKeptReadBack() {
        assertEquals(all, Libraries.read(Libraries.write(all)))
        assertEquals(emptyList<Library>(), Libraries.read("not json"))
        assertEquals(emptyList<Library>(), Libraries.read(null))
    }

    @Test
    fun aLibrarySwitchedOffHidesItsTitlesAndTheirEpisodes() {
        val film = id(10)
        val show = id(11)
        val hidden = Hidden(setOf(film, show))
        assertTrue(hidden.hides(film))
        assertTrue(hidden.hides(id(99), series = show))
        assertFalse(hidden.hides(id(12)))
        assertTrue(hidden.hides(Title(id(13), Kind.EPISODE, "Episodio", seriesId = show)))
        assertTrue(Hidden.NONE.none)
        assertFalse(Hidden.NONE.hides(film))
    }

    @Test
    fun aDailyListsTitleTakesItsCopyInALibraryOn() {
        val index = ServerIndex(0, 0, linkedMapOf(
            id(20) to IndexEntry(Kind.MOVIE, "900020"), id(21) to IndexEntry(Kind.MOVIE, "900020"),
            id(22) to IndexEntry(Kind.MOVIE, "900022")))
        val hidden = Hidden(setOf(id(20), id(22)))
        assertEquals(id(21), hidden.visible(id(20), index))
        assertNull(hidden.visible(id(22), index))
        assertEquals(id(23), hidden.visible(id(23), index))
        // Before the first index, a copy of a library switched off has no other
        assertNull(hidden.visible(id(20), null))
    }
}
