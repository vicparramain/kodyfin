package com.vesper.tv

import com.vesper.tv.games.Game
import com.vesper.tv.games.Library
import com.vesper.tv.ui.GameFrames
import com.vesper.tv.ui.gameRows
import com.vesper.tv.ui.rowInPlaceOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Juegos' screens' pure parts on the computer: its rows, and a save's picture cut from the game's frame. Invented games. */
class JuegosTest {
    @Test
    fun aSavesPictureLeavesTheBlackBarsOut() {
        val width = 100
        val height = 50
        val box = GameFrames.content(width, height) { x, _ -> if (x < 20 || x >= 80) 0xFF000000.toInt() else 0xFF336699.toInt() }
        assertEquals(GameFrames.Box(20, 0, 80, 50), box)
        val all = GameFrames.content(width, height) { _, _ -> 0xFF000000.toInt() }
        assertEquals(GameFrames.Box(33, 16, 67, 34), all)
    }

    @Test
    fun theRowsAreSeguirJugandoThenEachConsole() {
        val games = listOf(
            Game("gba:quest", "gba", "Quest", "/q.gba"),
            Game("nes:hop", "nes", "Hop", "/h.nes"),
            Game("nes:jump", "nes", "Jump", "/j.nes"),
            Game("arcade:set:run", "arcade", "Run", "/run.zip"),
        )
        val rows = gameRows("Seguir jugando", Library(games), mapOf("nes:jump" to 10L, "gba:quest" to 20L))
        assertEquals(listOf("Seguir jugando", "Nintendo · NES", "Nintendo · Game Boy Advance", "Arcade"), rows.map { it.label })
        assertEquals(listOf("gba:quest", "nes:jump"), rows.first().games.map { it.key })
    }

    /** A game deleted, the last of its row: the focus goes to the row now in its place, the one before it at the end. */
    @Test
    fun aRowGoneGivesTheFocusToTheRowInItsPlace() {
        val before = listOf("continue", "gb", "gba", "nes", "md")
        assertEquals("gba", rowInPlaceOf("gb", before, listOf("continue", "gba", "nes", "md")))
        // Seguir jugando gone with it too: still the next console's
        assertEquals("gba", rowInPlaceOf("gb", before, listOf("gba", "nes", "md")))
        // The last row: the one before it
        assertEquals("nes", rowInPlaceOf("md", before, listOf("continue", "gb", "gba", "nes")))
        // A row never drawn: the first
        assertEquals("continue", rowInPlaceOf("pce", before, listOf("continue", "gba")))
        assertNull(rowInPlaceOf("gb", listOf("gb"), emptyList()))
    }
}
