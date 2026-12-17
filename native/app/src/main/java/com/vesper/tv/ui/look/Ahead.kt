package com.vesper.tv.ui.look

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeLayoutState
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Which of several contents a place shows ([shown]), and which it should show next ([next]), composed ahead by [AheadHost].
 * [composed] false: the first content too is composed ahead, and nothing shows until it is ([whole]).
 */
@Stable
class Ahead<T : Any>(first: T, composed: Boolean = true) {
    /** What shows: [first], then each [next] once it is composed whole. */
    var shown by mutableStateOf(first)
        internal set

    /** What should show: where the focus is (Ajustes' rail). */
    var next by mutableStateOf(first)

    /** Finish [next] at once, whatever it costs, as OK asks to go in. */
    var hurry by mutableStateOf(false)

    /** Whether [shown] has been composed: at first, only where the first content was not to be composed ahead. */
    var whole by mutableStateOf(composed)
        internal set
}

/**
 * A page as it opens (MainActivity's PageHost), for a page composed ahead (look.md 13): [warm] while it is composed before it
 * is opened (Ajustes, while the focus rests on its button), nothing of it showing and the focus kept out; [whole] once the
 * page says it is composed whole, and it comes in only then. A page composed as it opens, as most are, is whole from the
 * start and says nothing.
 */
@Stable
class PageOpening(ahead: Boolean = false) {
    var warm by mutableStateOf(false)
    var whole by mutableStateOf(!ahead)
}

/** The page being composed's [PageOpening]; outside a page (the PC's shots), one opened and whole. */
val LocalPageOpening = staticCompositionLocalOf { PageOpening() }

/**
 * The place that shows [ahead]'s content, the next one composed a piece at a time (look.md 13). Composing a whole pane in one
 * frame stopped the Streamer's main thread for 100 to 450 ms (Ajustes' sections, measured 14 December 2026), the rail's
 * ring and every key pressed meanwhile waiting. Here the next content is composed in the time each frame leaves free, after it
 * is drawn, while what moves keeps moving and the keys are heard; once whole, and measured, it takes the shown one's place in
 * a single frame, so it still comes as one piece. A content the focus leaves before it is whole is dropped.
 *
 * [content] gives each key's content once, kept for as long as this place stands: it reads what changes from state, never
 * from values caught when it was made. [ready] holds a key back until what it shows has been read.
 */
@Composable
fun <T : Any> AheadHost(ahead: Ahead<T>, content: (T) -> (@Composable () -> Unit), modifier: Modifier = Modifier,
                        ready: (T) -> Boolean = { true }) {
    val state = remember { SubcomposeLayoutState() }
    val made = remember { HashMap<T, @Composable () -> Unit>() }
    fun of(key: T) = made.getOrPut(key) { content(key) }
    // The place's last constraints, to measure the next content before it shows
    val last = remember { arrayOfNulls<Constraints>(1) }
    val main = remember { Handler(Looper.getMainLooper()) }

    /** Once the coming frame is drawn: what is left of it until the next one is due is free. Its start, in ns. */
    suspend fun afterFrame(): Long {
        val frame = withFrameNanos { it }
        suspendCancellableCoroutine { going -> main.post { if (going.isActive) going.resume(Unit) } }
        return frame
    }

    LaunchedEffect(ahead) {
        snapshotFlow { ahead.next }.collectLatest { next ->
            if (next == ahead.shown && ahead.whole) {
                ahead.hurry = false
                return@collectLatest
            }
            snapshotFlow { ready(next) }.first { it }
            val paused = state.createPausedPrecomposition(next, of(next))
            var handle: SubcomposeLayoutState.PrecomposedSlotHandle? = null
            try {
                while (!paused.isComplete) {
                    val frame = afterFrame()
                    val until = maxOf(frame + SHARE_NS, System.nanoTime() + LEAST_NS)
                    paused.resume { !ahead.hurry && System.nanoTime() > until }
                }
                val whole = paused.apply()
                handle = whole
                // Measured after a frame of its own, so the frame it shows in does no more than place and draw it
                val constraints = last[0]
                if (constraints != null && !ahead.hurry) {
                    afterFrame()
                    for (index in 0 until whole.placeablesCount) whole.premeasure(index, constraints)
                }
                ahead.shown = next
                ahead.whole = true
                ahead.hurry = false
                // The coming measure takes it from here
                handle = null
            } catch (cancelled: CancellationException) {
                runCatching { handle?.dispose() ?: paused.cancel() }
                throw cancelled
            }
        }
    }
    SubcomposeLayout(state, modifier) { constraints ->
        last[0] = constraints
        // The first content too waits until what it shows has been read (Aplicaciones opened from Inicio's row), and until
        // it is composed where it is composed ahead
        val key = ahead.shown
        val placeables = if (ahead.whole && ready(key)) subcompose(key, of(key)).map { it.measure(constraints) } else emptyList()
        layout(constraints.maxWidth, constraints.maxHeight) { placeables.forEach { it.place(0, 0) } }
    }
}

/** How far into a frame the next content may be composed, from its start (16.7 ms at the TV's 60 Hz). */
private const val SHARE_NS = 13_000_000L

/** What each frame gives it at least, however late the frame ends: it always goes on. */
private const val LEAST_NS = 2_000_000L
