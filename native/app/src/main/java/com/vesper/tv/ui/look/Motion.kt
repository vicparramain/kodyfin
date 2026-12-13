package com.vesper.tv.ui.look

import android.content.Context
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.pow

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

    /**
     * The app's one set of motions (look.md, rule 9), so the same kind of change feels the same on every screen:
     * - a focus, 160 ms ([Cinema.FOCUS_MS]), and a fade, [FADE_MS], both decelerating ([Decelerate], Vesper Home's);
     * - a page coming in over the one under, a fade of [PAGE_IN_MS] (it never rises: its artwork is the screen's), and
     *   going, [PAGE_OUT_MS]; a sheet (Ajustes) grows from [SHEET_FROM] as it fades in; a part come late fades in where
     *   it stands ([appear]);
     * - a move of the screen (from row to row, a page down to its next part), [GLIDE_MS] along [Glide], at once with
     *   Menos animaciones ([glide]).
     * The zooms with the focus: a card or a round pill [ZOOM_CARD], a text pill [ZOOM_PILL], a row [ZOOM_ROW].
     */
    const val FADE_MS = 240
    const val PAGE_IN_MS = 320
    const val PAGE_OUT_MS = 240
    const val GLIDE_MS = 260
    /** The artwork changing under a screen (HeroBackdrop): a crossfade a little longer than a fade, the glass following. */
    const val ART_MS = 300
    const val SHEET_FROM = .94f
    const val ZOOM_CARD = .06f
    const val ZOOM_PILL = .04f
    const val ZOOM_ROW = .025f

    /** Android's DecelerateInterpolator: a focus and a fade. */
    val Decelerate = Easing { 1f - (1f - it) * (1f - it) }

    /** A move's ease: fast away, settling softly (Inicio's shelves). */
    val Glide = Easing { 1f - (1f - it).pow(3) }

    /** A fade in or out: [FADE_MS], decelerating. Fades stay with Menos animaciones. */
    fun <T> fade(ms: Int = FADE_MS): FiniteAnimationSpec<T> = tween(ms, easing = Decelerate)

    /** A move of the screen: [GLIDE_MS] along [Glide]; at once with Menos animaciones. */
    fun <T> glide(ms: Int = GLIDE_MS): FiniteAnimationSpec<T> = if (less) snap() else tween(ms, easing = Glide)
}
