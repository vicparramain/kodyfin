package com.vesper.tv.ui.look

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vesper.tv.R
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** The loading mark's sizes, in board pixels: inline (in a button, a row's line), a page's area, the player. */
enum class MarkSize(val px: Int) { SMALL(32), MEDIUM(56), LARGE(88) }

/**
 * When and how the loading mark shows (pure: LoadingMarkTest). Only once a wait has lasted [DELAY_MS], so a quick load
 * never flashes it; then it comes in over [IN_MS] and goes over [OUT_MS] once the wait ends, opacity alone. Its arc turns
 * steadily, once round every [TURN_MS].
 */
internal object MarkTiming {
    const val DELAY_MS = 400L
    const val IN_MS = 200L
    const val OUT_MS = 160L
    const val TURN_MS = 1000L

    /** The mark's opacity [waitedMs] into a wait that began with nothing on show. */
    fun opacity(waitedMs: Long): Float = if (waitedMs < DELAY_MS) 0f else coming(waitedMs - DELAY_MS, 0f)

    /** Coming in, [sinceMs] after it began to, from [from] (what showed then). */
    fun coming(sinceMs: Long, from: Float): Float = (from + sinceMs.coerceAtLeast(0L).toFloat() / IN_MS).coerceIn(0f, 1f)

    /** Going, [sinceMs] after the wait ended with the mark at [from]: as fast as a whole mark goes in [OUT_MS]. */
    fun going(sinceMs: Long, from: Float): Float = (from - sinceMs.coerceAtLeast(0L).toFloat() / OUT_MS).coerceIn(0f, 1f)

    /** Where the arc has turned [ms] after it began, in degrees clockwise: a whole turn each [TURN_MS], steady. */
    fun angle(ms: Long): Float = (Math.floorMod(ms, TURN_MS) * 360f / TURN_MS)
}

/** The ring's shape, as parts of the mark's size (pure: LoadingMarkTest). */
internal object MarkRing {
    /** The stroke of the track and the arc. */
    const val STROKE = .09f
    /** How much of the ring the arc covers, in degrees, round caps beyond it. */
    const val SWEEP = 96f
    /** The track under the arc: the mark's colour at this opacity, a little more over video. */
    const val TRACK = .16f
    const val TRACK_ON_ART = .24f

    /** The stroke for a mark [size] across, at least a pixel and a half so the smallest stays crisp. */
    fun stroke(size: Float): Float = (size * STROKE).coerceAtLeast(1.5f)

    /** The ring's diameter: the stroke kept inside the mark's square. */
    fun diameter(size: Float): Float = size - stroke(size)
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
 * Vesper's loading mark: a short arc in the household's accent, round at its ends, turning steadily over a faint ring
 * (the user, 8 December 2026: tvOS's eight spokes were «bastante feo y poco tematizado»). It shows only after [loading]
 * has held 400 ms, comes in over 200 ms and goes over 160 ([rememberLoadingShown]). It is drawn centred in whatever room
 * [modifier] gives it (its own [size] at least), so a screen places it where its content will come. On a page, the arc
 * in the page's accent over a track of the text's colour; a light [color] (Look.Dark.text) says it lies on video or
 * artwork, where the arc takes the accent's bright shade, the track is a little stronger, and a [halo] keeps both on a
 * bright picture: a soft dark glow under the ring, baked once ([Glows]). The ring and its glow are drawn once; only the
 * arc's layer turns, a rotation of one node (Motion's one exception: a mark that waits turns).
 */
@Composable
fun LoadingMark(loading: Boolean, modifier: Modifier = Modifier, size: MarkSize = MarkSize.MEDIUM,
                color: Color = LocalLook.current.text, halo: Color? = null) {
    val look = LocalLook.current
    val shown = rememberLoadingShown(loading)
    val visible by remember { derivedStateOf { shown.value > 0f } }
    val arc = if (color.luminance() > .5f) look.accentOnArt else look.accent
    val track = color.copy(alpha = color.alpha * if (halo != null) MarkRing.TRACK_ON_ART else MarkRing.TRACK)
    // The arc turns only while the mark shows: frames are asked for then alone
    val turn = remember { mutableFloatStateOf(0f) }
    if (visible) {
        LaunchedEffect(Unit) {
            val begun = withFrameMillis { it }
            while (true) turn.floatValue = MarkTiming.angle(withFrameMillis { it } - begun)
        }
    }
    val words = stringResource(R.string.loading)
    Box(modifier
        .defaultMinSize(size.px.dp, size.px.dp)
        .then(if (visible) Modifier.semantics { contentDescription = words } else Modifier)
        .drawBehind {
            val opacity = shown.value
            if (opacity <= 0f) return@drawBehind
            val side = size.px.dp.toPx()
            if (halo != null) {
                val glow = Glows.of(side.roundToInt(), halo)
                drawImage(glow, Offset(center.x - glow.width / 2f, center.y - glow.height / 2f), alpha = opacity)
            }
            val stroke = MarkRing.stroke(side)
            drawCircle(track, radius = MarkRing.diameter(side) / 2, center = center, alpha = opacity, style = Stroke(stroke))
        }, contentAlignment = Alignment.Center) {
        if (visible) {
            Spacer(Modifier
                .size(size.px.dp)
                .graphicsLayer {
                    rotationZ = turn.floatValue
                    alpha = shown.value
                }
                .drawBehind {
                    val stroke = MarkRing.stroke(this.size.width)
                    val inset = stroke / 2
                    drawArc(arc, startAngle = -90f - MarkRing.SWEEP / 2, sweepAngle = MarkRing.SWEEP, useCenter = false,
                        topLeft = Offset(inset, inset), size = Size(this.size.width - stroke, this.size.height - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round))
                })
        }
    }
}

/**
 * The glow under a mark over video: this many times the mark's size across, and how much of its colour shows from its
 * middle out ([GLOW_STOPS], parts of its radius): a soft shadow that fades smoothly, darkest under the ring.
 */
private const val GLOW = 2.2f
private val GLOW_STOPS = floatArrayOf(0f, .3f, .45f, .7f, 1f)
private val GLOW_SHARES = floatArrayOf(.45f, .7f, .7f, .25f, 0f)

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
