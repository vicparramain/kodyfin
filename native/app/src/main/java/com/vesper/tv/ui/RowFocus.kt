package com.vesper.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/**
 * Where a row of cards keeps its focus, as Netflix's rows do: entered from anywhere, by a key or by
 * [restore], it lands on the card it was left on (its first, or the one it starts at, before that), never
 * on the card nearest the key. The row is a focus group whose entry goes on to that card (the grid's
 * letters do the same, Rejilla); inside the row every card takes the focus.
 *
 * Until 9 December 2026 only that card could take the focus while the row had none (canFocus, read from a
 * flag the row set as the focus came in), and the first Right after coming into a row went nowhere, on
 * Inicio and in Música alike (the TV: Down onto Seguir viendo, Right, and the focus stayed on its first
 * card; the second Right moved). The cards' focus properties had been read while the row had no focus.
 *
 * Compose's focusRestorer told a lazy row's cards apart by their place in the composition: Back from a
 * series' page gave Inicio's focus to Películas nuevas, the row above the one the page was opened from
 * (the TV, 8 December 2026). Each card has a requester of its own: one requester on every card is asked
 * of each of them in turn (FocusRequester.requestFocus goes on after the first that takes it), and as the
 * first made the row's cards focusable, the focus ran along to the last card composed.
 *
 * The cards read [current] only as the focus asks, so a move along the row recomposes no card.
 */
@Stable
class RowFocus(start: Int = 0) {
    /** The card the row was left on, or starts at. */
    var current by mutableIntStateOf(start)
        private set
    private val requesters = HashMap<Int, FocusRequester>()
    /** The row's cards as last composed: a reload with fewer leaves [current] past its end. */
    private var count = 0

    /**
     * On the row (its LazyRow or Row): the focus coming in from elsewhere (a key from the row above or below,
     * the hero, the rail) goes on to the card the row was left on; a card not composed (the row scrolled
     * away under a page) leaves the move its own choice.
     */
    fun row(modifier: Modifier = Modifier): Modifier = modifier
        .focusProperties {
            onEnter = {
                requesters[current.coerceIn(0, maxOf(count - 1, 0))]?.let { runCatching { it.requestFocus() } }
            }
        }
        .focusGroup()

    /** On card [index] of [count], before the card's own focus target. */
    fun card(index: Int, count: Int): Modifier {
        this.count = count
        return Modifier
            .focusRequester(requesters.getOrPut(index) { FocusRequester() })
            .onFocusChanged { if (it.isFocused) current = index }
    }

    /**
     * The card at [index] now holds the one the row was left on: Inicio's apps, a tile moved along the row
     * with the focus on show elsewhere (Mover), give it back to the tile where it went.
     */
    fun moved(index: Int) {
        current = index
    }

    /** The focus back on the card the row was left on; false when that card is not there. */
    fun restore(): Boolean = runCatching {
        requesters[current.coerceIn(0, maxOf(count - 1, 0))]?.requestFocus() == true
    }.getOrDefault(false)
}
