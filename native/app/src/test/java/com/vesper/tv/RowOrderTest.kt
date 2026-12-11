package com.vesper.tv

import com.vesper.tv.ui.RowOrder
import org.junit.Assert.assertEquals
import org.junit.Test

/** Inicio's rows in the household's order (Ajustes › Inicio's Mover), on the computer. */
class RowOrderTest {
    private val first = listOf("continue", "top10", "because", "movies", "series", "upcoming", "saga")

    @Test
    fun nothingSavedIsInicioOwnOrder() {
        assertEquals(first, RowOrder.arrange(emptyList(), first))
    }

    @Test
    fun theSavedOrderHoldsAndKeysGoneAreDropped() {
        val saved = listOf("movies", "continue", "gone", "top10", "because", "series", "upcoming", "saga", "movies")
        assertEquals(listOf("movies", "continue", "top10", "because", "series", "upcoming", "saga"),
            RowOrder.arrange(saved, first))
    }

    @Test
    fun aRowNewSinceComesAfterTheRowItFollows() {
        val saved = listOf("top10", "continue", "because", "movies", "series", "upcoming", "saga")
        val now = listOf("continue", "picks", "top10", "because", "movies", "series", "upcoming", "saga")
        assertEquals(listOf("top10", "continue", "picks", "because", "movies", "series", "upcoming", "saga"),
            RowOrder.arrange(saved, now))
        // New before every saved one: first of all
        assertEquals(listOf("lead", "top10", "continue", "because", "movies", "series", "upcoming", "saga"),
            RowOrder.arrange(saved, listOf("lead") + first))
    }

    @Test
    fun rowsTakeTheirKeysPlaces() {
        val rows = listOf("continue", "top10", "movies", "series")
        val order = listOf("series", "continue", "top10", "because", "movies", "upcoming", "saga")
        assertEquals(listOf("series", "continue", "top10", "movies"), RowOrder.sort(rows, order) { it })
    }

    @Test
    fun aRowOfADayGoesByItsKeysStemAndAnUnknownOneFollowsItsRow() {
        val rows = listOf("continue", "themed:0", "themed:1", "top10", "mystery", "movies")
        val order = listOf("movies", "top10", "continue", "themed")
        assertEquals(listOf("movies", "top10", "mystery", "continue", "themed:0", "themed:1"),
            RowOrder.sort(rows, order) { it })
    }

    /** The order of 8 December 2026, with Recomendado en YouTube under Seguir viendo (Kodyfin's place, 11 December 2026). */
    @Test
    fun inicioFirstOrderIsTheOneTheHouseholdApproved() {
        assertEquals(listOf("continue", "youtube", "top10", "picks", "because", "themed", "live", "recommended", "movies", "series",
            "listening", "genres", "unwatched", "upcoming", "games", "saga", "libraries", "library"),
            com.vesper.tv.ui.InicioPrefs.ORDER)
    }

    @Test
    fun aNewOrderMovesEveryRowButThoseMovedByHand() {
        val now = listOf("continue", "top10", "picks", "because", "themed", "live", "recommended", "movies", "series", "upcoming", "saga")
        // Saved while Inicio's order was the former one, Termina la saga moved up by hand
        val saved = listOf("continue", "saga", "top10", "picks", "because", "themed", "movies", "series", "upcoming")
        assertEquals(listOf("continue", "saga", "top10", "picks", "because", "themed", "live", "recommended", "movies", "series",
            "upcoming"), RowOrder.effective(saved, setOf("saga"), now))
        // Nothing moved by hand: Inicio's own order, whatever was saved
        assertEquals(now, RowOrder.effective(saved, emptySet(), now))
        // Nothing saved
        assertEquals(now, RowOrder.effective(emptyList(), emptySet(), now))
    }

    @Test
    fun theRowsMovedByHandAreTheFewestThatLeaveTheRestInOrder() {
        val former = listOf("continue", "top10", "picks", "because", "themed", "movies", "series", "upcoming", "saga")
        assertEquals(setOf("saga"), RowOrder.moved(listOf("saga") + former.dropLast(1), former))
        assertEquals(setOf("continue"), RowOrder.moved(former.drop(1) + "continue", former))
        assertEquals(emptySet<String>(), RowOrder.moved(former, former))
        assertEquals(emptySet<String>(), RowOrder.moved(emptyList(), former))
        // Two moved: both found
        assertEquals(setOf("saga", "movies"), RowOrder.moved(listOf("saga", "continue", "top10", "picks", "because", "themed", "series",
            "upcoming", "movies"), former))
    }

    @Test
    fun onlyAKindsFirstRowMovesAndTheOthersKeepTheirPlaces() {
        val rows = listOf("continue", "because", "themed:0", "movies", "series", "themed:1", "upcoming", "themed:2")
        val order = listOf("themed", "continue", "because", "movies", "series", "upcoming")
        assertEquals(listOf("themed:0", "continue", "because", "movies", "series", "themed:1", "upcoming", "themed:2"),
            RowOrder.sort(rows, order) { it })
    }
}
