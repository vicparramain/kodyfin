package com.vesper.tv

import com.vesper.tv.daily.IndexEntry
import com.vesper.tv.daily.ServerIndex
import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.ShelfTitle
import com.vesper.tv.jellyfin.Shelves
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.player.EndRules
import com.vesper.tv.ui.InicioPrefs
import com.vesper.tv.ui.Marked
import com.vesper.tv.ui.Seen
import com.vesper.tv.ui.keeps
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

/**
 * The one watched mark of every card (ui/Seen.kt): a card shows a title watched as its page does, a film when any of
 * its copies in the household's libraries is, a series by its own episodes, a mark set on this device first. Invented
 * ids and titles.
 */
class SeenTest {
    private fun id(n: Int) = UUID(0L, n.toLong())

    /** "Polvo de luna" in two libraries (a 4K copy beside the HD one), "Bahía quieta" in one, "Sal y ceniza" a series in two. */
    private val hd = id(1)
    private val uhd = id(2)
    private val single = id(3)
    private val seriesHere = id(4)
    private val seriesThere = id(5)
    private val index = ServerIndex(100, 100, linkedMapOf(
        hd to IndexEntry(Kind.MOVIE, "900101"),
        single to IndexEntry(Kind.MOVIE, "900102"),
        uhd to IndexEntry(Kind.MOVIE, "900101"),
        seriesHere to IndexEntry(Kind.SERIES, "900103"),
        seriesThere to IndexEntry(Kind.SERIES, "900103"),
        id(6) to IndexEntry(Kind.MOVIE, null),
    ))
    private val film = Title(hd, Kind.MOVIE, "Polvo de luna", year = 2021)
    private val filmUhd = film.copy(id = uhd)

    @Before
    @After
    fun nothingHeard() {
        Seen.forget()
        Marked.forget()
    }

    @Test
    fun theIndexGroupsTheCopiesOfFilmsInSeveralLibrariesOnly() {
        val groups = index.filmGroups()
        assertEquals(setOf(hd, uhd), groups.keys)
        assertEquals(listOf(hd, uhd), groups[uhd])
        // A series in two libraries is two titles, each with its own episodes: its page counts its own
        assertNull(groups[seriesHere])
        assertNull(groups[single])
        assertTrue(ServerIndex(0, 0, emptyMap()).filmGroups().isEmpty())
    }

    @Test
    fun aFilmWatchedInOneCopyIsWatchedInEvery() {
        val groups = index.filmGroups()
        assertEquals(setOf(hd, uhd), Copies.watchedCopies(listOf(uhd), groups))
        // A film in one library is itself
        assertEquals(setOf(single), Copies.watchedCopies(listOf(single), groups))
        assertTrue(Copies.watchedCopies(emptyList(), groups).isEmpty())
    }

    @Test
    fun aCardShowsWhatItsPageSays() {
        // Before anything is heard, a card says what its listing says
        assertFalse(Seen.of(film))
        assertTrue(Seen.of(film.copy(played = true)))
        // Mi lista keeps the HD copy, the household watched the 4K one
        Seen.hold(index.filmGroups(), Copies.watchedCopies(listOf(uhd), index.filmGroups()))
        assertTrue(Seen.of(film))
        assertTrue(Seen.of(filmUhd))
        assertFalse(Seen.of(Title(single, Kind.MOVIE, "Bahía quieta", year = 2019)))
        // A mark set on this device comes first, either way
        Marked.setPlayed(hd, false)
        assertFalse(Seen.of(film))
        assertFalse(Seen.of(filmUhd.copy(played = true)))
        Marked.setPlayed(single, true)
        assertTrue(Seen.of(single, listed = false))
    }

    @Test
    fun aMarkSetHereGoesOnEveryCopyAndComesBackTogether() {
        // Before the copies are heard a mark goes on the card's copy alone
        Marked.setPlayed(hd, true)
        assertNull(Marked.played(uhd))
        Marked.forget()
        Seen.hold(index.filmGroups(), emptySet())
        Marked.setPlayed(hd, true)
        assertEquals(true, Marked.played(uhd))
        // Jellyfin refused it: both as they were
        Marked.restorePlayed(hd, after = true, before = null)
        assertNull(Marked.played(hd))
        assertNull(Marked.played(uhd))
        // Taken back from the other copy's card, then played: Jellyfin's own counts again for both
        Marked.setPlayed(uhd, false)
        assertEquals(false, Marked.played(hd))
        Marked.forgetPlayed(hd)
        assertNull(Marked.played(uhd))
        // A series' mark is its own
        Marked.setPlayed(seriesHere, true)
        assertNull(Marked.played(seriesThere))
    }

    @Test
    fun inicioLetsAFilmMarkedWatchedLeaveInEveryCopy() {
        Seen.hold(index.filmGroups(), emptySet())
        Marked.setPlayed(hd, true)
        // The suggestions never show it, whichever copy they hold; Seguir viendo's card of the other copy goes too
        assertFalse(keeps(InicioRows.RECOMMENDED, filmUhd, emptyList(), emptySet()))
        assertFalse(keeps(InicioPrefs.CONTINUE, filmUhd.copy(progress = .4f, resumeSeconds = 2400), emptyList(), emptySet()))
        // Novedades lists what came, watched or not
        assertTrue(keeps(InicioRows.MOVIES, filmUhd, emptyList(), emptySet()))
    }

    @Test
    fun aGridsCardIsAFilmWatchedInAnyVersionAndASeriesByItsOwnEpisodes() {
        fun card(title: Title, played: Boolean, is4k: Boolean = false) =
            ShelfTitle(title, Shelves.orderKey(title.name), Shelves.letterOf(Shelves.orderKey(title.name)), played, is4k,
                emptyList(), 0L)
        val films = Shelves.merge(listOf(card(film, played = true), card(filmUhd, played = false, is4k = true)))
        assertEquals(listOf(uhd), films.map { it.title.id })
        assertTrue(films.single().played)
        val series = Title(seriesHere, Kind.SERIES, "Sal y ceniza", year = 2022)
        val there = series.copy(id = seriesThere)
        // Watched in the other library's copy, not in the one shown: its page would say not watched
        val shown = Shelves.merge(listOf(card(series, played = false), card(there, played = true)))
        assertEquals(listOf(seriesHere), shown.map { it.title.id })
        assertFalse(shown.single().played)
        // The 4K copy shown has its own mark
        val uhdShown = Shelves.merge(listOf(card(series, played = true), card(there, played = false, is4k = true)))
        assertEquals(listOf(seriesThere), uhdShown.map { it.title.id })
        assertFalse(uhdShown.single().played)
    }

    @Test
    fun theEndPanelPutsLastWhatTheCardsShowWatched() {
        var next = 100L
        fun title(name: String) = Title(id = UUID(0L, ++next), kind = Kind.MOVIE, name = name, year = 2020)
        val playing = title("Faro de niebla")
        val other = title("Tres mareas")
        val watchedElsewhere = title("La colina azul")
        val picks = EndRules.picks(listOf(watchedElsewhere, other), playing, emptySet()) { it.id == watchedElsewhere.id }
        assertEquals(listOf(other, watchedElsewhere), picks)
    }
}
