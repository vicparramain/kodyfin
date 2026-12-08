package com.vesper.tv

import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.ShelfTitle
import com.vesper.tv.jellyfin.ShelfView
import com.vesper.tv.jellyfin.Shelves
import com.vesper.tv.jellyfin.Show
import com.vesper.tv.jellyfin.Sort
import com.vesper.tv.jellyfin.Title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The rail's grids: their order, filters, counts and letters, on the computer. Every title is made up. */
class ShelvesTest {

    private var next = 0L

    private fun card(name: String, year: Int? = 2020, kind: Kind = Kind.MOVIE, played: Boolean = false, is4k: Boolean = false,
                     genres: List<String> = emptyList(), added: Long = 0L, rating: Float? = null): ShelfTitle {
        val key = Shelves.orderKey(name)
        val title = Title(id = UUID(0L, ++next), kind = kind, name = name, year = year, rating = rating)
        return ShelfTitle(title, key, Shelves.letterOf(key), played, is4k, genres, added)
    }

    @Test
    fun theTitleOrderPassesOverArticlesAccentsAndSigns() {
        assertEquals("padrino", Shelves.orderKey("El Padrino"))
        assertEquals("batman", Shelves.orderKey("The Batman"))
        assertEquals("vamonos, pena!", Shelves.orderKey("¡Vámonos, Peña!"))
        // An article alone is the name itself
        assertEquals("el", Shelves.orderKey("El"))
        assertEquals('P', Shelves.letterOf(Shelves.orderKey("El Padrino")))
        assertEquals('N', Shelves.letterOf(Shelves.orderKey("Ñandú salvaje")))
        assertEquals(Shelves.OTHER, Shelves.letterOf(Shelves.orderKey("1917")))
        assertEquals(Shelves.OTHER, Shelves.letterOf(Shelves.orderKey("七人の侍")))
    }

    @Test
    fun twoVersionsOfATitleAreOneCardShowingThe4kOne() {
        val hd = card("Arrival", 2016, played = true, added = 10)
        val uhd = card("Arrival", 2016, is4k = true, added = 20)
        val other = card("Arrival", 1996)
        val merged = Shelves.merge(listOf(hd, uhd, other))
        assertEquals(2, merged.size)
        val arrival = merged.first { it.title.year == 2016 }
        assertEquals(uhd.title.id, arrival.title.id)
        assertTrue(arrival.is4k)
        // Watched in one version is watched; the newest addition counts
        assertTrue(arrival.played)
        assertEquals(20L, arrival.added)
    }

    @Test
    fun theOrdersPutTitlesWithoutALetterLast() {
        val titles = listOf(card("Zodiac", added = 3, rating = 7f), card("1917", added = 5, rating = 8f),
            card("Amélie", added = 1, rating = 9f), card("The Batman", year = 2022, added = 2))
        assertEquals(listOf("Amélie", "The Batman", "Zodiac", "1917"),
            Shelves.apply(titles, ShelfView(sort = Sort.TITLE)).map { it.title.name })
        assertEquals(listOf("1917", "Zodiac", "The Batman", "Amélie"),
            Shelves.apply(titles, ShelfView(sort = Sort.ADDED)).map { it.title.name })
        assertEquals(listOf("Amélie", "1917", "Zodiac", "The Batman"),
            Shelves.apply(titles, ShelfView(sort = Sort.RATING)).map { it.title.name })
        assertEquals("The Batman", Shelves.apply(titles, ShelfView(sort = Sort.YEAR)).first().title.name)
    }

    @Test
    fun theFiltersAddUp() {
        val titles = listOf(card("A", played = true, is4k = true, genres = listOf("Drama")),
            card("B", is4k = true, genres = listOf("Drama", "Comedia")),
            card("C", genres = listOf("Comedia"), kind = Kind.SERIES),
            card("D", is4k = true, kind = Kind.SERIES, genres = listOf("Drama")))
        fun names(view: ShelfView) = Shelves.apply(titles, view.copy(sort = Sort.TITLE)).map { it.title.name }
        assertEquals(listOf("B", "C", "D"), names(ShelfView(unwatched = true)))
        assertEquals(listOf("B", "D"), names(ShelfView(unwatched = true, only4k = true)))
        assertEquals(listOf("B"), names(ShelfView(unwatched = true, only4k = true, genre = "Comedia")))
        assertEquals(listOf("C", "D"), names(ShelfView(show = Show.SERIES)))
        assertFalse(ShelfView(sort = Sort.TITLE).filtered)
        assertTrue(ShelfView(show = Show.MOVIES).filtered)
    }

    @Test
    fun theGenresCountWhatTheOtherFiltersLeave() {
        val titles = listOf(card("A", played = true, genres = listOf("Drama")),
            card("B", genres = listOf("Drama", "Comedia")),
            card("C", genres = listOf("Ciencia ficción")),
            card("D", genres = listOf("Animación")))
        // Sin ver on: A goes; the genre in force does not narrow its own list; Spanish order, accents as letters
        assertEquals(listOf("Animación" to 1, "Ciencia ficción" to 1, "Comedia" to 1, "Drama" to 1),
            Shelves.genres(titles, ShelfView(unwatched = true, genre = "Drama")))
    }

    @Test
    fun eachLetterStartsWhereItsFirstTitleIs() {
        val shown = Shelves.apply(listOf(card("Brazil"), card("Alien"), card("Akira"), card("9"), card("El Bosque")),
            ShelfView(sort = Sort.TITLE))
        assertEquals(mapOf('A' to 0, 'B' to 2, Shelves.OTHER to 4), Shelves.letters(shown))
    }
}
