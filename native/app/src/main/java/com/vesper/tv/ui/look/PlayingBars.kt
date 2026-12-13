package com.vesper.tv.ui.look

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * The mark of what plays, its three bars ([com.vesper.tv.ui.MusicIcons.playing]'s, in its 24-unit box) moving as a sound's
 * levels while it plays ([moving]): the household's wish, 13 December 2026, «como si fuera un gráfico de sonido real». Paused,
 * with Menos animaciones, or not [moving], they settle to the still mark. The levels change [STEP_MS] apart, on the same beats
 * for every mark on the screen (one frame draws them all), and only their drawing is done again, nothing composed. [shadow]:
 * the top bar's soft shadow under them, as its other glyphs have ([BarGlyph]).
 */
@Composable
fun PlayingBars(size: Dp, color: Color, moving: Boolean, modifier: Modifier = Modifier, shadow: Boolean = false) {
    val live = moving && !Motion.less
    val sway by animateFloatAsState(if (live) 1f else 0f, tween(SETTLE_MS), label = "playing bars")
    val beat = remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    if (live) LaunchedEffect(Unit) {
        while (true) {
            val now = SystemClock.uptimeMillis()
            beat.longValue = now - now % STEP_MS
            delay(STEP_MS - now % STEP_MS)
        }
    }
    Spacer(modifier.size(size).drawBehind {
        val unit = this.size.width / BOX
        // In doubles: the TV runs for weeks, and a float of its uptime in seconds would step a quarter of a second at a time
        val seconds = beat.longValue / 1000.0
        val drop = 2.dp.toPx()
        for (i in 0 until 3) {
            val still = REST[i]
            val swaying = LOW + (HIGH - LOW) * level(i, seconds)
            val height = (still + (swaying - still) * sway) * unit
            val left = LEFT[i] * unit
            val top = BOTTOM * unit - height
            if (shadow) bar(left, top + drop, unit, height, SHADOW)
            bar(left, top, unit, height, color)
        }
    })
}

private fun DrawScope.bar(left: Float, top: Float, unit: Float, height: Float, color: Color) {
    drawRoundRect(color, topLeft = Offset(left, top), size = Size(WIDTH * unit, height), cornerRadius = CornerRadius(unit))
}

/**
 * How high [bar] stands at [seconds], 0 to 1: three waves of its own, a strong slow one and two quicker ones over it, so the
 * three bars never move together and none repeats soon, as a song's levels do.
 */
private fun level(bar: Int, seconds: Double): Float {
    val hz = WAVES[bar]
    val phase = PHASES[bar]
    var sum = 0.0
    for (wave in 0 until 3) sum += WEIGHTS[wave] * sin(2.0 * PI * hz[wave] * seconds + phase[wave])
    return (.5 + .5 * sum).toFloat().coerceIn(0f, 1f)
}

/** How often the levels change: about 15 times a second, lively from the sofa, a light load for the TV's GPU. */
private const val STEP_MS = 66L
/** How long the bars take to settle to the still mark, or to start moving. */
private const val SETTLE_MS = 420

/** The mark's box, its bars' left edges, width and foot, and their still heights, in its units (MusicIcons.playing). */
private const val BOX = 24f
private val LEFT = floatArrayOf(3.5f, 10f, 16.5f)
private const val WIDTH = 4f
private const val BOTTOM = 20f
private val REST = floatArrayOf(10f, 16f, 12f)
/** The lowest and highest a moving bar stands. */
private const val LOW = 3f
private const val HIGH = 16f

private val WAVES = arrayOf(floatArrayOf(1.7f, 3.1f, 5.3f), floatArrayOf(2.3f, 3.7f, 6.1f), floatArrayOf(1.9f, 2.9f, 4.7f))
private val PHASES = arrayOf(floatArrayOf(0f, 1.3f, 2.9f), floatArrayOf(2.1f, .4f, 4.4f), floatArrayOf(4.0f, 2.6f, 1.1f))
private val WEIGHTS = floatArrayOf(.55f, .3f, .15f)

/** The top bar's glyph shadow (BarGlyph's): black at 45 %. */
private val SHADOW = Color.Black.copy(alpha = .45f)

/**
 * Vesper's own listening's mark (ui/VoiceInput.kt; the household, 13 December 2026, in place of Google's window): three
 * bars standing from their middle as the voice's [level] (0 to 1), each with its own share of it, easing up quickly and
 * down slower, frame by frame; before a word, a slow breath, so the listening shows. Only its drawing is done again, and
 * only while it shows. [still]: the shots' frame, no motion. With Menos animaciones the bars follow the voice alone.
 */
@Composable
fun VoiceBars(size: Dp, color: Color, level: () -> Float, modifier: Modifier = Modifier, still: Boolean = false) {
    val shown = remember { mutableFloatStateOf(0f) }
    val time = remember { mutableLongStateOf(0L) }
    if (!still) LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { now ->
            val passed = if (last == 0L) 0f else (now - last) / 1e9f
            last = now
            val target = level()
            val rate = if (target > shown.floatValue) VOICE_RISE else VOICE_FALL
            shown.floatValue += (target - shown.floatValue) * min(1f, passed * rate)
            time.longValue = now
        }
    }
    Spacer(modifier.size(size).drawBehind {
        val unit = this.size.width / BOX
        val voice = if (still) level() else shown.floatValue
        // In doubles, as the playing bars: the frame clock counts from the TV's start
        val seconds = time.longValue / 1e9
        val breathes = !still && !Motion.less
        for (i in 0 until 3) {
            val breath = if (breathes) .5 + .5 * sin(2.0 * PI * BREATH_HZ * seconds + i * 1.9) else .5
            val flutter = if (breathes) .8 + .2 * sin(2.0 * PI * FLUTTER_HZ * seconds + i * 2.3) else 1.0
            val lift = (VOICE_BREATH * breath + voice * VOICE_SHARE[i] * flutter).toFloat().coerceIn(0f, 1f)
            val height = (VOICE_LOW + (VOICE_HIGH - VOICE_LOW) * lift) * unit
            bar(LEFT[i] * unit, (BOX * unit - height) / 2f, unit, height, color)
        }
    })
}

/** The listening bars: their least and most height, the breath's share of it, and each bar's share of the voice. */
private const val VOICE_LOW = 4f
private const val VOICE_HIGH = 22f
private const val VOICE_BREATH = .16f
private val VOICE_SHARE = floatArrayOf(.78f, 1f, .62f)
/** How quickly the bars follow the voice: up within about 60 ms, down within about 170. */
private const val VOICE_RISE = 16f
private const val VOICE_FALL = 6f
/** The breath before a word, and the flutter over the voice. */
private const val BREATH_HZ = .8
private const val FLUTTER_HZ = 3.3
