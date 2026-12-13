package com.vesper.tv.ui.look

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Menos animaciones (Ajustes › Inicio, Kodyfin's): the moves that only decorate become plain fades. No zoom or rise on
 * focus (cards, buttons, keys, rows of Ajustes, faces), a card's focus then drawn as a ring, dialogs and Leer más without
 * their scale, and the player's Saltar intro, next episode and end panel without their rise. Inicio's shelves go to their
 * place at once, from row to row and along a row (look.md, rule 9: moves become fades or instant); other pages still
 * scroll, and the player's side panels still slide with its work. Inicio's atmosphere (AtmosphereLayer) goes off, whatever
 * Ajustes › Pantalla y aspecto's Ambiente says.
 */
object Motion {
    private const val FILE = "motion"
    private const val LESS = "less"

    /** Menos animaciones is on. Read where it is drawn (a layer's block), so a change shows at once. */
    var less by mutableStateOf(false)
        private set

    fun load(context: Context) {
        less = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(LESS, false)
    }

    fun set(context: Context, on: Boolean) {
        less = on
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(LESS, on).apply()
    }

    /** A focus zoom of [by] (.08 a card's), none with Menos animaciones. */
    fun zoom(by: Float): Float = if (less) 0f else by

    /** A move that only decorates (a card's rise, its picture's parallax): 1, or 0 with Menos animaciones. */
    val moves: Float get() = if (less) 0f else 1f
}
