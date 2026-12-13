package com.vesper.tv

import com.vesper.tv.daily.AiRows
import com.vesper.tv.jellyfin.InicioData
import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.Kind
import com.vesper.tv.jellyfin.Libraries
import com.vesper.tv.jellyfin.Library
import com.vesper.tv.jellyfin.LibraryShelf
import com.vesper.tv.jellyfin.Row
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.jellyfin.Title
import com.vesper.tv.live.Channel
import com.vesper.tv.live.Group
import com.vesper.tv.live.Guide
import com.vesper.tv.live.Origin
import com.vesper.tv.live.Programme
import com.vesper.tv.ui.FillTurn
import com.vesper.tv.ui.HourOrder
import com.vesper.tv.ui.InicioPrefs
import com.vesper.tv.ui.InicioShelf
import com.vesper.tv.ui.InicioShelves
import com.vesper.tv.ui.LiveApps
import com.vesper.tv.ui.LiveNow
import com.vesper.tv.ui.Moment
import com.vesper.tv.ui.RowFill
import com.vesper.tv.ui.ShelfItem
import com.vesper.tv.ui.fills
import com.vesper.tv.ui.filledRow
import com.vesper.tv.ui.keeps
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Inicio's own rows (Ahora en directo, Seguir escuchando and jugando, each library's) and when Inicio fills them, and every
 * kind of row Inicio lists still on show once filled, whatever the hour. The TV, 13 December 2026: after Inicio's redesign
 * the household missed rows it had before, as a row the focus had passed held back every row of Inicio's own after it.
 * Every title, library and channel here is invented.
 */
class InicioFillTest {
    @After
    fun noProviders() {
        InicioShelves.listening = null
        InicioShelves.games = null
    }

    // ----- When each fills (FillTurn) -----

    @Test
    fun withTheShelvesClosedTheRowsNearTheDockFillAtOnceTheOthersAfterAWhile() {
        // The focus on the dock (-1): Seguir escuchando risen first while music plays, Ahora en directo further down
        assertEquals(0, FillTurn.next(listOf(0, 6), focusRow = -1, settled = false))
        assertNull(FillTurn.next(listOf(6, 18), focusRow = -1, settled = false))
        assertEquals(0, FillTurn.next(listOf(6, 18), focusRow = -1, settled = true))
    }

    @Test
    fun theNearestRowAheadOfTheFocusFillsFirst() {
        assertEquals(1, FillTurn.next(listOf(18, 9, 14), focusRow = 7, settled = false))
        assertEquals(1, FillTurn.next(listOf(18, 9, 14), focusRow = 7, settled = true))
        assertEquals(2, FillTurn.next(listOf(18, 4, 14), focusRow = 7, settled = true))
    }

    @Test
    fun aRowAboveTheFocusWaitsWithoutHoldingBackTheRowsAfterIt() {
        // Ahora en directo (6) passed before its turn: the libraries' rows under the focus fill all the same
        assertEquals(1, FillTurn.next(listOf(6, 19, 20), focusRow = 18, settled = false))
        assertEquals(1, FillTurn.next(listOf(6, 19, 20), focusRow = 18, settled = true))
        assertNull(FillTurn.next(listOf(6, 18), focusRow = 18, settled = true))
    }

    @Test
    fun aRowNotOnShowFillsLastOnceInicioHasShownAWhile() {
        assertNull(FillTurn.next(listOf(-1), focusRow = -1, settled = false))
        assertEquals(1, FillTurn.next(listOf(-1, 12), focusRow = 3, settled = true))
        assertEquals(0, FillTurn.next(listOf(-1), focusRow = 3, settled = true))
    }

    /**
     * Down held from the dock as Inicio shows (a key every 100 ms): the focus runs past Ahora en directo before its turn.
     * The libraries' rows still fill and the walk goes on into them; back on the dock, the rows passed fill too.
     */
    @Test
    fun aQuickWalkDownStillReachesEveryRowAndTheRowsPassedFillLater() {
        // Inicio's rows as listed: 1 Recomendado en YouTube (TvRows fills it, not this), 6 Ahora en directo, 10 Seguir
        // escuchando, 15 Seguir jugando, 18 Bibliotecas' tiles (a library with no row of its own fills them), 19 to 22
        // the libraries' rows
        val waiting = mutableSetOf(1, 6, 10, 15, 19, 20, 21, 22)
        val left = mutableListOf(6, 10, 15, 18, 19, 20, 21, 22)
        val rows = 23
        var focus = -1
        var busyUntil = 0L

        fun step(at: Long, key: Boolean) {
            if (key) {
                // Down: the next row with something on show (a row still waiting takes no room, so no focus)
                (focus + 1 until rows).firstOrNull { it !in waiting }?.let { focus = it }
            }
            // The filling looks every 200 ms, one fill at a time, each taking 300 ms
            if (at % 200 == 0L && at >= busyUntil) {
                val turn = FillTurn.next(left, focus, settled = at >= 4_000) ?: return
                val anchor = left.removeAt(turn)
                assertTrue("row $anchor filled above the focus ($focus)", focus < 0 || anchor > focus)
                waiting -= anchor
                busyUntil = at + 300
            }
        }

        var at = 0L
        while (at < 8_000) {
            step(at, key = at % 100 == 0L)
            at += 50
        }
        // The walk reached the last library's row
        assertEquals(22, focus)
        // Back to the dock: the shelves close, and the rows the focus ran past fill
        focus = -1
        while (at < 12_000) {
            step(at, key = false)
            at += 50
        }
        assertEquals(emptyList<Int>(), left)
        assertEquals(setOf(1), waiting)
    }

    // ----- Every kind of row -----

    private fun id(name: String) = UUID.nameUUIDFromBytes(name.toByteArray())
    private fun film(name: String) = Title(id(name), Kind.MOVIE, name, art = "https://example.invalid/$name.jpg")
    private fun films(stem: String) = (1..4).map { film("$stem $it") }

    private val library = Library(id("library:cine"), "03.- Cine de prueba", series = false)
    private val tilesOnly = Library(id("library:novedades"), "01.- Novedades de prueba", series = false)
    private val channel = Channel("library:docs", "Vesper Documentales", Group.LIBRARY, Origin.LIBRARY)

    /** Inicio's rows as Server.inicio lists them, one of each kind, those Inicio fills itself still waiting. */
    private fun listed(): List<Row> = listOf(
        Row(InicioRows.CONTINUE, "Seguir viendo", RowShape.LANDSCAPE, films("Seguir")),
        Row(InicioRows.YOUTUBE, "Recomendado en YouTube", RowShape.LANDSCAPE, emptyList(), pending = true),
        Row(InicioRows.TOP10, "Top 10", RowShape.POSTER, films("Top"), ranked = true),
        Row(AiRows.CHOSEN_KEY, "Elegidas para ti", RowShape.POSTER, films("Elegida"), spark = true),
        Row(InicioRows.BECAUSE, "Porque viste", RowShape.POSTER, films("Porque")),
        Row(AiRows.themedKey(0), "Una fila temática", RowShape.POSTER, films("Tema uno"), spark = true),
        Row(InicioRows.LIVE, "Ahora en directo", RowShape.LANDSCAPE, emptyList(), pending = true),
        Row(InicioRows.RECOMMENDED, "Recomendado para ti", RowShape.POSTER, films("Recomendada")),
        Row(InicioRows.MOVIES, "Novedades en películas", RowShape.POSTER, films("Nueva")),
        Row(InicioRows.SERIES, "Novedades en series", RowShape.POSTER, films("Serie nueva")),
        Row(InicioRows.LISTENING, "Seguir escuchando", RowShape.COVER, emptyList(), pending = true),
        Row(AiRows.themedKey(1), "Otra fila temática", RowShape.POSTER, films("Tema dos"), spark = true),
        Row(InicioRows.GENRES, "Explorar por género", RowShape.TILE, films("Género")),
        Row(InicioRows.UNWATCHED, "De tus géneros sin ver", RowShape.POSTER, films("Sin ver")),
        Row(InicioRows.UPCOMING, "Próximamente", RowShape.POSTER, films("Pronto")),
        Row(InicioRows.GAMES, "Seguir jugando", RowShape.LANDSCAPE, emptyList(), pending = true),
        Row(AiRows.themedKey(2), "La última temática", RowShape.POSTER, films("Tema tres"), spark = true),
        Row(InicioRows.SAGA, "Termina la saga", RowShape.POSTER, films("Saga")),
        Row(Libraries.TILES_KEY, "Bibliotecas", RowShape.TILE, listOf(tilesOnly, library).map { film(it.shown) }),
        Row(Libraries.rowKey(library.id), library.shown, RowShape.POSTER, emptyList(), pending = true),
    )

    private fun items(stem: String) = (1..3).map { ShelfItem("$stem-$it", "$stem $it", art = "https://example.invalid/$stem$it.jpg") }

    private fun provider(stem: String) = object : InicioShelf {
        override suspend fun recent(context: android.content.Context) = items(stem)
        override fun open(context: android.content.Context, item: ShelfItem) = Unit
    }

    @Test
    fun everyRowThatWaitsHasItsFilling() {
        InicioShelves.listening = provider("Disco")
        InicioShelves.games = provider("Juego")
        val data = InicioData(emptyList(), listed(), libraries = listOf(tilesOnly, library))
        val anchors = fills(data, emptySet()).map { it.anchor }
        // Recomendado en YouTube is TvRows', read as Inicio comes to the front
        val waiting = data.rows.filter { it.pending && it.key != InicioRows.YOUTUBE }.map { it.key }
        assertTrue("every row that waits has its filling: $anchors", anchors.containsAll(waiting))
        // The library with no row of its own fills its tile, near Bibliotecas
        assertTrue(fills(data, emptySet()).any { it is RowFill.Lib && it.library == tilesOnly && it.anchor == Libraries.TILES_KEY })
        // A library already filled before a reload is not asked for again
        assertTrue(fills(data, setOf(library.id)).none { it is RowFill.Lib && it.library == library })
    }

    @Test
    fun everyKindOfRowIsOnInicioOnceFilledAtEveryHour() {
        val live = LiveNow(listOf(channel), Guide(0, mapOf(channel.key to listOf(Programme(start = 1_000, stop = 4_600,
            title = "Un programa")))), LiveApps.NONE)
        val shelves = mapOf(library.id to LibraryShelf(films("Cine"), 4, null, null, listOf("Cine 1")))
        val ownItems = mapOf(InicioRows.LISTENING to items("Disco"), InicioRows.GAMES to items("Juego"))
        val videos = listOf(film("Un vídeo").copy(kind = Kind.OTHER))
        val filled = listed().map { filledRow(it, shelves, live, ownItems, videos = videos) }
        val kinds = listed().map { it.key }
        // Ajustes › Inicio's every row is among them
        assertTrue(InicioPrefs.ORDER.all { stem -> kinds.any { it.substringBefore(':') == stem } })
        for (moment in Moment.entries) for (listening in listOf(false, true)) {
            val shown = HourOrder.arrange(filled, { it.key }, emptySet(), moment, listening)
            assertEquals("$moment, music $listening", kinds.sorted(), shown.map { it.key }.sorted())
            for (row in shown) {
                assertTrue("${row.key} still waits", !row.pending && row.titles.isNotEmpty())
                assertTrue("${row.key} drops a card", row.titles.all { keeps(row.key, it, emptyList(), emptySet(), emptySet()) })
            }
        }
    }
}
