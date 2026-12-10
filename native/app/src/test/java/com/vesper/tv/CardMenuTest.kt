package com.vesper.tv

import com.vesper.tv.jellyfin.Copies
import com.vesper.tv.jellyfin.Copies.Copy
import com.vesper.tv.jellyfin.ElsewhereMark
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.jellyfin.elsewhereId
import com.vesper.tv.tmdb.TmdbRef
import com.vesper.tv.ui.CardChoices
import com.vesper.tv.ui.CardMenu
import com.vesper.tv.ui.CardMenus
import com.vesper.tv.ui.Choice
import com.vesper.tv.ui.Choice.ADD_TO_LIST
import com.vesper.tv.ui.Choice.CONTINUE_ON
import com.vesper.tv.ui.Choice.HIDE_FROM_CONTINUE
import com.vesper.tv.ui.Choice.HIDE_SERVICE_CARD
import com.vesper.tv.ui.Choice.MARK_UNWATCHED
import com.vesper.tv.ui.Choice.MARK_WATCHED
import com.vesper.tv.ui.Choice.MOVE_APP
import com.vesper.tv.ui.Choice.NOT_INTERESTED
import com.vesper.tv.ui.Choice.OPEN_APP
import com.vesper.tv.ui.Choice.PAGE
import com.vesper.tv.ui.Choice.PLAY
import com.vesper.tv.ui.Choice.REMOVE_APP
import com.vesper.tv.ui.Choice.REMOVE_FROM_LIST
import com.vesper.tv.ui.Choice.RESTART
import com.vesper.tv.ui.Choice.RESUME
import com.vesper.tv.ui.Choice.SEEN_IT
import com.vesper.tv.ui.Choice.SERIES
import com.vesper.tv.ui.Choice.SORT_APPS
import com.vesper.tv.ui.Choice.VERSION
import com.vesper.tv.ui.Choice.WATCH_ON
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.ui.ContinueHidden
import com.vesper.tv.ui.InicioShelves
import com.vesper.tv.ui.ShelfItem
import com.vesper.tv.ui.InicioPrefs
import com.vesper.tv.ui.Marked
import com.vesper.tv.ui.MenuAt
import com.vesper.tv.ui.keeps
import com.vesper.tv.ui.tmdbPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

/**
 * A card's menu (ui/CardMenu.kt, OK held on a card): what each card offers where, the copies a mark goes to, and what
 * Inicio's rows keep after a pick. Invented ids and titles.
 */
class CardMenuTest {
    private fun id(n: Int) = UUID(0L, n.toLong())
    private val film = Title(id(1), Kind.MOVIE, "Polvo de cometa", year = 2023, minutes = 132)
    private val series = Title(id(2), Kind.SERIES, "Bruma", seasons = 3)
    private val episode = Title(id(3), Kind.EPISODE, "Bruma", episodeName = "El puente", season = 2, episode = 4,
        progress = .35f, resumeSeconds = 1092, seriesId = id(2))
    private val outsideRef = TmdbRef(Kind.SERIES, 990_001)
    private val outside = Title(elsewhereId(outsideRef), Kind.SERIES, "Los años de Ébano", progress = .4f,
        elsewhere = ElsewhereMark(outsideRef, "filmin", "Filmin", null))

    private fun choices(title: Title, at: MenuAt = MenuAt.ROW, favourite: Boolean = false, played: Boolean = false,
                        saved: Boolean = false, resumable: Boolean = false, trailer: Boolean = false, versions: Boolean = false) =
        CardChoices.of(title, at, favourite, played, saved, resumable, trailer = trailer, versions = versions)

    @Before
    @After
    fun noMarks() = Marked.forget()

    @Test
    fun aFilmPlaysOpensItsPageAndTakesItsMarks() {
        assertEquals(listOf(PLAY, PAGE, ADD_TO_LIST, MARK_WATCHED), choices(film))
        assertEquals(listOf(RESUME, RESTART, PAGE, REMOVE_FROM_LIST, MARK_UNWATCHED),
            choices(film, favourite = true, played = true, resumable = true))
        // Seguir viendo's film can be taken off it
        assertEquals(listOf(RESUME, RESTART, PAGE, ADD_TO_LIST, MARK_WATCHED, HIDE_FROM_CONTINUE),
            choices(film, MenuAt.CONTINUE, resumable = true))
    }

    /** Elegir versión: a film of Jellyfin's in several copies, after its playing, wherever its card is. */
    @Test
    fun aFilmInSeveralCopiesOffersItsVersionsAfterItsPlaying() {
        assertEquals(listOf(PLAY, VERSION, PAGE, ADD_TO_LIST, MARK_WATCHED), choices(film, versions = true))
        assertEquals(listOf(RESUME, RESTART, VERSION, PAGE, ADD_TO_LIST, MARK_WATCHED, HIDE_FROM_CONTINUE),
            choices(film, MenuAt.CONTINUE, resumable = true, versions = true))
        assertEquals(listOf(PLAY, VERSION, PAGE, REMOVE_FROM_LIST, MARK_WATCHED), choices(film, MenuAt.MY_LIST, favourite = true,
            versions = true))
        // Only a film has copies to choose from: a series, an episode or a service's title never offer it
        for (title in listOf(series, episode, outside)) {
            assertFalse(title.name, MenuAt.entries.any { at -> VERSION in choices(title, at, versions = true) })
        }
    }

    /**
     * Elegir versión's steps (CardMenus.follow and gone): what a pick asked for once its menu has faded out, Back's step
     * back from the second step, else the focus back on the card.
     */
    @Test
    fun aMenuGoneLeadsOnToWhatItsPickAskedFor() {
        val menus = CardMenus()
        val done = mutableListOf<String>()
        fun menu(back: (() -> Unit)? = null) =
            CardMenu("POLVO DE COMETA", "Elegir versión", emptyList(), focusBack = { done += "card" }, back = back)
        // Elegir versión picked in a card's menu: the versions follow once it has gone, not the focus on the card
        val first = menu()
        menus.show(first)
        first.picked = true
        menus.follow { done += "versions" }
        menus.gone(first)
        assertNull(menus.shown)
        // Back on the second step goes back to the versions; a pick there plays, the focus back on the card
        val second = menu(back = { done += "back" })
        menus.show(second)
        menus.gone(second)
        val third = menu(back = { done += "back" })
        menus.show(third)
        third.picked = true
        menus.gone(third)
        // Back on a menu with no step back: the card
        val fourth = menu()
        menus.show(fourth)
        menus.gone(fourth)
        assertEquals(listOf("versions", "back", "card", "card"), done)
    }

    @Test
    fun aSeriesOpensItsPageAndIsMarkedWhole() {
        assertEquals(listOf(PAGE, ADD_TO_LIST, MARK_WATCHED), choices(series))
        assertEquals(listOf(PAGE, REMOVE_FROM_LIST, MARK_UNWATCHED), choices(series, MenuAt.MY_LIST, favourite = true, played = true))
    }

    /** Próximamente's card (live/Reminders.kt): Avísame after Ver ficha, Quitar aviso once asked. */
    @Test
    fun aSeriesComingAsksToBeTold() {
        assertEquals(listOf(PAGE, Choice.REMIND, ADD_TO_LIST, MARK_WATCHED),
            CardChoices.of(series, MenuAt.ROW, favourite = false, played = false, saved = false, resumable = false, reminded = false))
        assertEquals(listOf(PAGE, Choice.UNREMIND, ADD_TO_LIST, MARK_WATCHED),
            CardChoices.of(series, MenuAt.ROW, favourite = false, played = false, saved = false, resumable = false, reminded = true))
    }

    @Test
    fun anEpisodeGoesToItsSeriesExceptOnTheSeriesOwnPage() {
        assertEquals(listOf(RESUME, RESTART, SERIES, MARK_WATCHED, HIDE_FROM_CONTINUE),
            choices(episode, MenuAt.CONTINUE, resumable = true))
        assertEquals(listOf(PLAY, MARK_UNWATCHED), choices(episode, MenuAt.SERIES_PAGE, played = true))
        // Without its series' id there is nowhere to go
        assertEquals(listOf(PLAY, MARK_WATCHED), choices(episode.copy(seriesId = null)))
    }

    @Test
    fun aServicesTitleOpensItsAppAndIsNeverMarkedWatched() {
        assertEquals(listOf(WATCH_ON, ADD_TO_LIST, SEEN_IT, NOT_INTERESTED), choices(outside))
        assertEquals(listOf(WATCH_ON, REMOVE_FROM_LIST, SEEN_IT, NOT_INTERESTED), choices(outside, saved = true))
        // Mi lista is no suggestion: nothing there to put aside, but what was watched elsewhere can still be told to Trakt
        assertEquals(listOf(WATCH_ON, REMOVE_FROM_LIST, SEEN_IT), choices(outside, MenuAt.MY_LIST, saved = true))
        // Seguir viendo's card of a service: on in its app, or off the row
        assertEquals(listOf(CONTINUE_ON, HIDE_SERVICE_CARD), choices(outside, MenuAt.CONTINUE, played = true, saved = true))
        val everywhere = MenuAt.entries.flatMap { at -> choices(outside, at) }
        assertFalse(everywhere.any { it in setOf(MARK_WATCHED, MARK_UNWATCHED, PLAY, RESUME) })
    }

    @Test
    fun anAppOpensMovesAndLeavesTheRowButThePlayStoreStays() {
        assertEquals(listOf(OPEN_APP, MOVE_APP, REMOVE_APP, SORT_APPS), CardChoices.app(removable = true))
        assertEquals(listOf(OPEN_APP, MOVE_APP, SORT_APPS), CardChoices.app(removable = false))
    }

    /** A game of Juegos: as its hero's buttons, then Eliminar de la tele, last (Kodyfin's game menu). */
    @Test
    fun aGameGoesOnOrStartsAndCanBeDeleted() {
        assertEquals(listOf(Choice.GAME_PLAY, Choice.GAME_DELETE), CardChoices.game(saved = false, moments = false))
        assertEquals(listOf(Choice.GAME_CONTINUE, Choice.GAME_RESTART, Choice.GAME_DELETE), CardChoices.game(saved = true, moments = false))
        assertEquals(listOf(Choice.GAME_CONTINUE, Choice.GAME_RESTART, Choice.GAME_SAVES, Choice.GAME_DELETE),
            CardChoices.game(saved = true, moments = true))
    }

    /** Seguir jugando forgets a game deleted from Juegos at once, before Inicio fills the row again. */
    @Test
    fun seguirJugandoLeavesOutADeletedGame() {
        val card = InicioShelves.title(InicioRows.GAMES, ShelfItem("gba:faro", "Faro de Estano", "Game Boy Advance"))
        assertTrue(keeps(InicioRows.GAMES, card, emptyList(), emptySet(), deletedGames = emptySet()))
        assertFalse(keeps(InicioRows.GAMES, card, emptyList(), emptySet(), deletedGames = setOf("gba:faro")))
        assertTrue(keeps(InicioRows.GAMES, card, emptyList(), emptySet(), deletedGames = setOf("gba:otro")))
    }

    @Test
    fun everyChoiceIsOfferedSomewhere() {
        val offered = MenuAt.entries.flatMap { at ->
            listOf(film, series, episode, outside).flatMap { title ->
                listOf(true, false).flatMap { on -> choices(title, at, on, on, on, on, trailer = on, versions = on) }
            }
        } + CardChoices.app(true) +
            // Próximamente's series: Avísame and Quitar aviso
            listOf(true, false).flatMap { on -> CardChoices.of(series, MenuAt.ROW, false, false, false, false, reminded = on) } +
            // Juegos' games
            listOf(true, false).flatMap { on -> CardChoices.game(saved = on, moments = on) } +
            // Música's cards: Escuchar a station, Abrir the rest
            listOf(true, false).flatMap { on -> CardChoices.music(station = on, saved = on) }
        assertEquals(Choice.entries.toSet(), offered.toSet())
    }

    /** A card of Música's (a station, an album, a playlist, an artist, a podcast): what OK does, then Mi lista, kept on the device. */
    @Test
    fun aMusicCardOpensOrPlaysAndGoesInMiLista() {
        assertEquals(listOf(Choice.MUSIC_OPEN, ADD_TO_LIST), CardChoices.music(station = false, saved = false))
        assertEquals(listOf(Choice.MUSIC_OPEN, REMOVE_FROM_LIST), CardChoices.music(station = false, saved = true))
        assertEquals(listOf(Choice.MUSIC_LISTEN, ADD_TO_LIST), CardChoices.music(station = true, saved = false))
        assertEquals(listOf(Choice.MUSIC_LISTEN, REMOVE_FROM_LIST), CardChoices.music(station = true, saved = true))
    }

    @Test
    fun aFilmInSeveralLibrariesIsMarkedAsAPageMarksIt() {
        val copies = listOf(Copy(id(1), favourite = false, played = false), Copy(id(7), favourite = true, played = true),
            Copy(id(8), favourite = true, played = false))
        // In Mi lista as the card's copy; out of it from every copy that keeps it there
        assertEquals(listOf(id(1)), Copies.favouriteTargets(copies, id(1), on = true))
        assertEquals(listOf(id(7), id(8)), Copies.favouriteTargets(copies, id(1), on = false))
        assertEquals(listOf(id(1)), Copies.favouriteTargets(emptyList(), id(1), on = false))
        // Watched in the card's copy and every other not marked yet; taken back the same way
        assertEquals(listOf(id(1), id(8)), Copies.playedTargets(copies, id(1), on = true))
        assertEquals(listOf(id(1), id(7)), Copies.playedTargets(copies, id(1), on = false))
        assertEquals(listOf(id(1)), Copies.playedTargets(emptyList(), id(1), on = true))
    }

    @Test
    fun aTmdbPictureKeepsItsPathAsTheDeviceFilesKeepIt() {
        assertEquals("/abc123.jpg", tmdbPath("https://image.tmdb.org/t/p/w342/abc123.jpg"))
        assertEquals("/abc123.jpg", tmdbPath("https://image.tmdb.org/t/p/original/abc123.jpg"))
        assertNull(tmdbPath("https://example.invalid/Items/1/Images/Primary"))
        assertNull(tmdbPath(null))
    }

    @Test
    fun seguirViendoLeavesOutWhatWasTakenOffOrMarkedWatched() {
        val row = InicioPrefs.CONTINUE
        assertTrue(keeps(row, episode, emptyList(), emptySet()))
        // Taken off: gone until something new happens in it
        val hidden = listOf(ContinueHidden.Mark(ContinueHidden.keyOf(episode), ContinueHidden.markerOf(episode), 100L))
        assertFalse(keeps(row, episode, hidden, emptySet()))
        assertTrue(keeps(row, episode.copy(resumeSeconds = 1500), hidden, emptySet()))
        // The next episode is the same card, and new
        assertTrue(keeps(row, episode.copy(id = id(4), episode = 5, resumeSeconds = 0), hidden, emptySet()))
        // Marked watched, the episode or its whole series
        Marked.setPlayed(episode.id, true)
        assertFalse(keeps(row, episode, emptyList(), emptySet()))
        Marked.forget()
        Marked.setPlayed(series.id, true)
        assertFalse(keeps(row, episode, emptyList(), emptySet()))
        // A service's card put aside stays: No me interesa is not on its menu there, and only the suggestions follow it
        assertTrue(keeps(row, outside, emptyList(), setOf(outsideRef)))
    }

    @Test
    fun suggestionsLeaveOutWhatWasMarkedWatchedOrPutAside() {
        Marked.setPlayed(film.id, true)
        for (row in listOf("top10", "because", "saga", "picks", "themed:0")) assertFalse(row, keeps(row, film, emptyList(), emptySet()))
        // Novedades lists what came, watched or not
        assertTrue(keeps("movies", film, emptyList(), emptySet()))
        for (row in listOf("top10", "because", "themed:1", "movies")) {
            assertFalse(row, keeps(row, outside, emptyList(), setOf(outsideRef)))
            assertTrue(row, keeps(row, outside, emptyList(), emptySet()))
        }
    }

    @Test
    fun aMarkRefusedGoesBackOnlyIfNothingChangedItSince() {
        Marked.setFavourite(film.id, true)
        Marked.restoreFavourite(film.id, after = true, before = null)
        assertNull(Marked.favourite(film.id))
        Marked.setPlayed(film.id, true)
        Marked.setPlayed(film.id, false) // pressed again before the first answer
        Marked.restorePlayed(film.id, after = true, before = null)
        assertEquals(false, Marked.played(film.id))
        assertTrue(Marked.played(series.id, listed = true))
    }

    @Test
    fun playingATitleForgetsItsWatchedMarkNotItsList() {
        // Marked unwatched with its menu, then watched to the end: the listing after the player says so
        Marked.setPlayed(film.id, false)
        Marked.setFavourite(film.id, true)
        Marked.forgetPlayed(film.id)
        assertTrue(Marked.played(film.id, listed = true))
        assertEquals(true, Marked.favourite(film.id))
    }
}
