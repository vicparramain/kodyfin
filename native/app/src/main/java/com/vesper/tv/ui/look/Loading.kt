package com.vesper.tv.ui.look

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateValue
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The loading mark's sizes, in board pixels: inline (in a button, a row's line), a page's area, the player. */
enum class MarkSize(val px: Int) { SMALL(32), MEDIUM(56), LARGE(88) }

/**
 * When and how the loading mark shows (pure: LoadingMarkTest). Only once a wait has lasted [DELAY_MS], so a quick load
 * never flashes it; then it comes in over [IN_MS] and goes over [OUT_MS] once the wait ends, opacity alone. The light
 * goes round its [SPOKES] spokes once a [TURN_MS], a spoke a step, as tvOS's activity indicator ticks.
 */
internal object MarkTiming {
    const val DELAY_MS = 400L
    const val IN_MS = 200L
    const val OUT_MS = 160L
    const val TURN_MS = 1000
    const val SPOKES = 8
    /** The spoke the light reaches next: the faintest. */
    const val FAINTEST = .22f

    /** The mark's opacity [waitedMs] into a wait that began with nothing on show. */
    fun opacity(waitedMs: Long): Float = if (waitedMs < DELAY_MS) 0f else coming(waitedMs - DELAY_MS, 0f)

    /** Coming in, [sinceMs] after it began to, from [from] (what showed then). */
    fun coming(sinceMs: Long, from: Float): Float = (from + sinceMs.coerceAtLeast(0L).toFloat() / IN_MS).coerceIn(0f, 1f)

    /** Going, [sinceMs] after the wait ended with the mark at [from]: as fast as a whole mark goes in [OUT_MS]. */
    fun going(sinceMs: Long, from: Float): Float = (from - sinceMs.coerceAtLeast(0L).toFloat() / OUT_MS).coerceIn(0f, 1f)

    /** Spoke [index]'s opacity (0 at the top, then clockwise) while the light is on spoke [lit]: whole there, fainter the further behind it. */
    fun spoke(index: Int, lit: Int): Float = 1f - (1f - FAINTEST) * Math.floorMod(lit - index, SPOKES) / (SPOKES - 1)
}

/**
 * How much of the loading mark shows, 0 to 1, while [loading] says a wait is under way: nothing for its first
 * [MarkTiming.DELAY_MS], then in over 200 ms; out over 160 ms once it ends. What shows with the mark (the player's
 * cover) follows the same, so the two come and go together.
 */
@Composable
fun rememberLoadingShown(loading: Boolean): State<Float> {
    val shown = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(loading) {
        val from = shown.floatValue
        if (!loading && from == 0f) return@LaunchedEffect
        // While the wait is still short nothing asks for frames
        if (loading && from == 0f) delay(MarkTiming.DELAY_MS)
        val begun = withFrameMillis { it }
        while (true) {
            val since = withFrameMillis { it } - begun
            val now = if (loading) MarkTiming.coming(since, from) else MarkTiming.going(since, from)
            shown.floatValue = now
            if (now == (if (loading) 1f else 0f)) break
        }
    }
    return shown
}

/**
 * Vesper's loading mark, tvOS's activity indicator: eight short rounded spokes round a ring, the light ticking round
 * them once a second, opacity alone (nothing turns or grows). It shows only after [loading] has held 400 ms, comes in
 * over 200 ms and goes over 160 ([rememberLoadingShown]). One node draws it, centred in whatever room [modifier] gives
 * it (its own [size] at least), so a screen places it where its content will come. In the page's text colour; over
 * video or artwork [color] is light in every mode (Look.Dark.text), and a [halo] keeps it on a bright picture: a soft
 * dark glow under it (baked once, [Glows]) and a thin rim round each spoke, both in that colour.
 */
@Composable
fun LoadingMark(loading: Boolean, modifier: Modifier = Modifier, size: MarkSize = MarkSize.MEDIUM,
                color: Color = LocalLook.current.text, halo: Color? = null) {
    val shown = rememberLoadingShown(loading)
    val visible by remember { derivedStateOf { shown.value > 0f } }
    // The light goes round only while the mark shows: a transition left running would ask for every frame. Its spoke (0 at
    // the top, then clockwise) is an Int, so the mark draws again eight times a second, not at every frame
    val lit = if (visible) {
        rememberInfiniteTransition(label = "mark").animateValue(0, MarkTiming.SPOKES, Int.VectorConverter,
            infiniteRepeatable(tween(MarkTiming.TURN_MS, easing = LinearEasing)), label = "lit")
    } else null
    val words = stringResource(R.string.loading)
    Spacer(modifier
        .defaultMinSize(size.px.dp, size.px.dp)
        .then(if (visible) Modifier.semantics { contentDescription = words } else Modifier)
        .drawBehind {
            val opacity = shown.value
            val spoke = lit?.value ?: return@drawBehind
            if (opacity <= 0f) return@drawBehind
            val diameter = size.px.dp.toPx()
            if (halo != null) {
                val glow = Glows.of(diameter.roundToInt(), halo)
                drawImage(glow, Offset(center.x - glow.width / 2f, center.y - glow.height / 2f), alpha = opacity)
            }
            spokes(diameter, spoke, opacity, color, halo)
        })
}

/**
 * The glow under a mark over video: this many times the mark's diameter across, and how much of its colour shows from
 * its middle out ([GLOW_STOPS], parts of its radius): a soft shadow that fades smoothly, not a disc.
 */
private const val GLOW = 2.2f
private val GLOW_STOPS = floatArrayOf(0f, .3f, .6f, 1f)
private val GLOW_SHARES = floatArrayOf(.75f, .6f, .22f, 0f)

/**
 * The soft dark glow under a mark over video, made once a size and colour on the CPU and then only copied (a gradient
 * drawn every frame costs the Streamer; native/docs/spike.md).
 */
private object Glows {
    private val made = HashMap<Pair<Int, Int>, ImageBitmap>()

    @Synchronized
    fun of(diameter: Int, color: Color): ImageBitmap = made.getOrPut(diameter to color.toArgb()) {
        val side = (diameter * GLOW).roundToInt().coerceAtLeast(2)
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val half = side / 2f
        val colors = GLOW_SHARES.map { share -> color.copy(alpha = color.alpha * share).toArgb() }.toIntArray()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
            shader = RadialGradient(half, half, half, colors, GLOW_STOPS, Shader.TileMode.CLAMP)
        }
        android.graphics.Canvas(bitmap).drawCircle(half, half, half, paint)
        bitmap.prepareToDraw()
        bitmap.asImageBitmap()
    }
}

/** A spoke's width, and where it starts and ends, as parts of the mark's diameter (UIActivityIndicatorView's .large). */
private const val SPOKE_WIDTH = .1f
private const val SPOKE_FROM = .2f
private const val SPOKE_TO = .5f
/** How much wider than its spoke a halo is, in board pixels. */
private const val HALO = 3

/** The eight spokes round the node's centre, [diameter] across, the light on spoke [lit]; halos first, under them all. */
private fun DrawScope.spokes(diameter: Float, lit: Int, opacity: Float, color: Color, halo: Color?) {
    val width = diameter * SPOKE_WIDTH
    // The round ends stay within the ring: the line runs half a width short at both ends
    val from = diameter * SPOKE_FROM + width / 2
    val to = diameter * SPOKE_TO - width / 2
    val haloWidth = width + HALO.dp.toPx()
    for (pass in 0..1) {
        if (pass == 0 && halo == null) continue
        for (index in 0 until MarkTiming.SPOKES) {
            val angle = 2 * PI * index / MarkTiming.SPOKES - PI / 2
            val x = cos(angle).toFloat()
            val y = sin(angle).toFloat()
            val start = Offset(center.x + x * from, center.y + y * from)
            val end = Offset(center.x + x * to, center.y + y * to)
            val alpha = opacity * MarkTiming.spoke(index, lit)
            if (pass == 0) drawLine(halo!!, start, end, haloWidth, StrokeCap.Round, alpha = alpha)
            else drawLine(color, start, end, width, StrokeCap.Round, alpha = alpha)
        }
    }
}
