package com.vesper.tv.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/**
 * Where a row of cards keeps its focus, as Netflix's rows do: entered from anywhere, by a key or by
 * [restore], it lands on the card it was left on (its first, or the one it starts at, before that). While
 * the row has no focus only that card takes it, so a key from the row above can land nowhere else; inside
 * the row every card does.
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
    private var inside by mutableStateOf(false)
    private val requesters = HashMap<Int, FocusRequester>()
    /** The row's cards as last composed: a reload with fewer leaves [current] past its end. */
    private var count = 0

    /** On the row (its LazyRow or Row): whether the focus is in it. */
    fun row(modifier: Modifier = Modifier): Modifier = modifier.onFocusChanged { inside = it.hasFocus }

    /** On card [index] of [count], before the card's own focus target. */
    fun card(index: Int, count: Int): Modifier {
        this.count = count
        return Modifier
            .focusRequester(requesters.getOrPut(index) { FocusRequester() })
            .focusProperties { canFocus = inside || index == current.coerceIn(0, maxOf(count - 1, 0)) }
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
