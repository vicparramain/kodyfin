package com.vesper.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.vesper.tv.ui.look.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * How a column of rows moves as the focus goes from row to row (Buscar's results, Mi lista): the focused row's heading
 * lands on one line, every time, in one decelerating glide from where the row was ([MOVE_MS]); with Menos animaciones it
 * is there at once, and the rows come up in a short fade ([fade]). [shift] is how far below that line the focused row is
 * drawn: 0 once it has landed. The column is drawn from it and from where the focused row lies in the same frame, so a
 * row that comes or goes above the focused one never moves it; a key held down retargets the glide from where the row
 * is, never queueing a move after another.
 */
internal class Landing(private val scope: CoroutineScope) {
    var shift by mutableFloatStateOf(0f)
        private set
    val fade = Animatable(1f)
    private var glide: Job? = null

    /** The focus went to a row now drawn [from] px below the line: it glides up to it (above it, a negative [from], down). */
    fun land(from: Float) {
        glide?.cancel()
        if (from == 0f) {
            shift = 0f
            return
        }
        if (Motion.less) {
            shift = 0f
            glide = scope.launch {
                fade.snapTo(.2f)
                fade.animateTo(1f, tween(MOVE_FADE_MS))
            }
            return
        }
        shift = from
        glide = scope.launch {
            val start = withFrameNanos { it }
            while (true) {
                val t = ((withFrameNanos { it } - start) / 1_000_000f / MOVE_MS).coerceAtMost(1f)
                shift = from * (1f - LinearOutSlowInEasing.transform(t))
                if (t >= 1f) break
            }
        }
    }

    fun stop() {
        glide?.cancel()
    }

    companion object {
        /** The glide, as the look's moves (docs/look.md, Motion). */
        const val MOVE_MS = 250
        /** With Menos animaciones, no glide: the rows come up in this fade. */
        const val MOVE_FADE_MS = 140
    }
}

/** A [Landing] for the column, new (at its first line) whenever one of [keys] changes. */
@Composable
internal fun rememberLanding(vararg keys: Any?): Landing {
    val scope = rememberCoroutineScope()
    val landing = remember(*keys) { Landing(scope) }
    DisposableEffect(landing) { onDispose { landing.stop() } }
    return landing
}
