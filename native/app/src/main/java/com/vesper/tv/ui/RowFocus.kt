package com.vesper.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.vesper.tv.ui.look.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Where a row of cards keeps its focus: the household's rule (29 November 2026, again on 13 December): a row starts at
 * its first title, and goes back to it when the focus leaves it by a key (Up or Down to another row, the dock, the
 * hero), scrolling back to its start; only the focus taken from it by what opens over it (a title's page, a card's menu)
 * leaves it where it was, so that Back from that page lands on the exact title ([restore]). Its "first title" is the one
 * it starts at ([home]): a series' next episode, the season shown, the dock's first app.
 *
 * The row is a focus group whose entry goes on to that card (the grid's letters do the same, Rejilla); inside the row
 * every card takes the focus.
 *
 * Until 9 December 2026 only that card could take the focus while the row had none (canFocus, read from a flag the row
 * set as the focus came in), and the first Right after coming into a row went nowhere, on Inicio and in Música alike
 * (the TV: Down onto Seguir viendo, Right, and the focus stayed on its first card; the second Right moved). The cards'
 * focus properties had been read while the row had no focus.
 *
 * Compose's focusRestorer told a lazy row's cards apart by their place in the composition: Back from a series' page gave
 * Inicio's focus to Películas nuevas, the row above the one the page was opened from (the TV, 8 December 2026). Each card
 * has a requester of its own: one requester on every card is asked of each of them in turn (FocusRequester.requestFocus
 * goes on after the first that takes it), and as the first made the row's cards focusable, the focus ran along to the
 * last card composed.
 *
 * The cards read [current] only as the focus asks, so a move along the row recomposes no card.
 */
@Stable
class RowFocus(private val home: Int = 0) {
    /** The card the focus is on, or the row was left on by what opened over it; else the row's start. */
    var current by mutableIntStateOf(home)
        private set
    private val requesters = HashMap<Int, FocusRequester>()
    /** The row's cards as last composed: a reload with fewer leaves [current] past its end. */
    private var count = 0
    /** The row's list and a scope to move it, as last composed ([row]), and where the list stood as it came. */
    private var list: LazyListState? = null
    private var scope: CoroutineScope? = null
    private var restIndex = 0
    private var restOffset = 0

    /** Whether the row stands at its start (Back on a page of rows: from there it goes out). */
    val atHome: Boolean get() = current == home

    /**
     * On the row (its LazyRow or Row), with its [list] where it has one: the focus coming in from elsewhere (a key from
     * the row above or below, the hero, the dock) goes on to [current]; a card not composed (the row scrolled away under
     * a page) leaves the move its own choice. A key taking the focus out of the row sends it back to its start.
     */
    @Composable
    fun row(modifier: Modifier = Modifier, list: LazyListState? = null): Modifier {
        val scope = rememberCoroutineScope()
        if (list !== this.list && list != null) {
            restIndex = list.firstVisibleItemIndex
            restOffset = list.firstVisibleItemScrollOffset
        }
        this.list = list
        this.scope = scope
        return modifier
            .focusProperties {
                onEnter = {
                    requesters[current.coerceIn(0, maxOf(count - 1, 0))]?.let { runCatching { it.requestFocus() } }
                }
                onExit = {
                    val key = requestedFocusDirection
                    if (key == FocusDirection.Up || key == FocusDirection.Down || key == FocusDirection.Left ||
                        key == FocusDirection.Right) backToStart()
                }
            }
            .focusGroup()
    }

    /** On card [index] of [count], before the card's own focus target. */
    fun card(index: Int, count: Int): Modifier {
        this.count = count
        return Modifier
            .focusRequester(requesters.getOrPut(index) { FocusRequester() })
            .onFocusChanged { if (it.isFocused) current = index }
    }

    /**
     * The card at [index] now holds the one the row was left on: Inicio's apps, a tile moved along the row with the focus
     * on show elsewhere (Mover), give it back to the tile where it went.
     */
    fun moved(index: Int) {
        current = index
    }

    /** The focus back on the card the row was left on; false when that card is not there. */
    fun restore(): Boolean = runCatching {
        requesters[current.coerceIn(0, maxOf(count - 1, 0))]?.requestFocus() == true
    }.getOrDefault(false)

    /**
     * The focus to the row's start (Back on a page of rows, [backOnRows]), the row first scrolled back to where it stood
     * as it came where its start is out of sight; false when the row has neither the card nor its list.
     */
    fun home(): Boolean {
        current = home
        if (restore()) {
            list?.let { state -> scope?.launch { toRest(state) } }
            return true
        }
        val state = list ?: return false
        val scope = scope ?: return false
        scope.launch {
            state.scrollToItem(restIndex, restOffset)
            withFrameNanos {}
            restore()
        }
        return true
    }

    /** The row back at its start, its list where it stood as it came: the focus left it by a key. */
    private fun backToStart() {
        current = home
        val state = list ?: return
        scope?.launch { toRest(state) }
    }

    private suspend fun toRest(state: LazyListState) {
        if (state.firstVisibleItemIndex == restIndex && state.firstVisibleItemScrollOffset == restOffset) return
        if (Motion.less) state.scrollToItem(restIndex, restOffset) else state.animateScrollToItem(restIndex, restOffset)
    }
}

/**
 * Back on a page of rows, the same on every one (look.md, rule 8; the household's rule): from anywhere in its rows to
 * the first title of its first row ([toStart], which also brings the page back to its top), and from there ([atStart])
 * out of the page.
 */
inline fun backOnRows(atStart: Boolean, toStart: () -> Boolean, out: () -> Unit) {
    if (atStart || !toStart()) out()
}
