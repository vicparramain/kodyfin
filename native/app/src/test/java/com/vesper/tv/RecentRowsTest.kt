package com.vesper.tv

import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.ui.InicioShelves
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Inicio's Seguir escuchando and Seguir jugando read again as Inicio shows again, the item just played first: only the rows
 * whose part moved on since they were read, while Inicio is out of sight or as it comes back, never while it shows.
 */
class RecentRowsTest {
    private val read = mapOf(InicioRows.LISTENING to 3, InicioRows.GAMES to 7)

    @Test
    fun nothingMovedNothingIsReadAgain() {
        assertEquals(emptyList<String>(), InicioShelves.stale(read, read, away = true, back = false))
        assertEquals(emptyList<String>(), InicioShelves.stale(read, read, away = false, back = true))
    }

    @Test
    fun aRowWhosePartMovedOnIsReadAgainOutOfSight() {
        // A game left under the game's layer, a collection played in Música over Inicio
        val now = mapOf(InicioRows.LISTENING to 3, InicioRows.GAMES to 8)
        assertEquals(listOf(InicioRows.GAMES), InicioShelves.stale(read, now, away = true, back = false))
        val both = mapOf(InicioRows.LISTENING to 4, InicioRows.GAMES to 8)
        assertEquals(listOf(InicioRows.LISTENING, InicioRows.GAMES), InicioShelves.stale(read, both, away = true, back = false))
    }

    @Test
    fun aRowThatMovedAsInicioCameBackIsReadThen() {
        // The game's layer goes in the frame the games' version moves: Inicio is already in sight
        val now = mapOf(InicioRows.LISTENING to 3, InicioRows.GAMES to 8)
        assertEquals(listOf(InicioRows.GAMES), InicioShelves.stale(read, now, away = false, back = true))
    }

    @Test
    fun whileInicioShowsNothingMovesUnderTheFocus() {
        // Music put on from Seguir escuchando's own card: the row waits until Inicio is next out of sight
        val now = mapOf(InicioRows.LISTENING to 4, InicioRows.GAMES to 7)
        assertEquals(emptyList<String>(), InicioShelves.stale(read, now, away = false, back = false))
    }

    @Test
    fun aRowNotFilledYetIsLeftToTheFilling() {
        val now = mapOf(InicioRows.LISTENING to 4, InicioRows.GAMES to 8)
        assertEquals(listOf(InicioRows.LISTENING), InicioShelves.stale(mapOf(InicioRows.LISTENING to 3), now, away = true, back = false))
        assertEquals(emptyList<String>(), InicioShelves.stale(emptyMap(), now, away = true, back = true))
    }
}
