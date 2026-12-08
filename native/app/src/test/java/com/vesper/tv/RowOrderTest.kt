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

    @Test
    fun onlyAKindsFirstRowMovesAndTheOthersKeepTheirPlaces() {
        val rows = listOf("continue", "because", "themed:0", "movies", "series", "themed:1", "upcoming", "themed:2")
        val order = listOf("themed", "continue", "because", "movies", "series", "upcoming")
        assertEquals(listOf("themed:0", "continue", "because", "movies", "series", "themed:1", "upcoming", "themed:2"),
            RowOrder.sort(rows, order) { it })
    }
}
