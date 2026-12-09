package com.vesper.tv.setup

import com.vesper.tv.jellyfin.InicioRows
import com.vesper.tv.jellyfin.RowShape
import com.vesper.tv.ui.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ahora no's Inicio with the apps alone: the rail's places without Jellyfin, and Inicio's own rows. */
class AppsOnlyTest {
    @Test
    fun theRailKeepsThePlacesThatNeedNoJellyfin() {
        assertEquals(listOf(Place.HOME, Place.LIVE, Place.MUSIC, Place.GAMES, Place.SETTINGS),
            AppsOnly.places(Place.entries, alone = true))
        // With Jellyfin, every place, in the rail's order
        assertEquals(Place.entries.toList(), AppsOnly.places(Place.entries, alone = false))
    }

    @Test
    fun inicioHasItsOwnRowsAloneWaitingToBeFilled() {
        val rows = AppsOnly.rows("Ahora en directo", "nota", "Seguir escuchando", "Seguir jugando", hidden = emptySet())
        assertEquals(listOf(InicioRows.LIVE, InicioRows.LISTENING, InicioRows.GAMES), rows.map { it.key })
        // Nothing to show until Inicio fills them: no empty row ever takes room
        assertTrue(rows.all { it.pending && it.titles.isEmpty() })
        assertEquals(listOf(RowShape.LANDSCAPE, RowShape.COVER, RowShape.LANDSCAPE), rows.map { it.shape })
        assertEquals("nota", rows.first().note)
    }

    @Test
    fun aRowHiddenInAjustesStaysAway() {
        val rows = AppsOnly.rows("a", "b", "c", "d", hidden = setOf(InicioRows.LISTENING, InicioRows.TOP10))
        assertEquals(listOf(InicioRows.LIVE, InicioRows.GAMES), rows.map { it.key })
    }
}
