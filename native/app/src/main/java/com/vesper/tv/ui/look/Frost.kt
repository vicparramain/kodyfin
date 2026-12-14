package com.vesper.tv.ui.look

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.isUnspecified
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Scale
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.vesper.tv.Tuning
import kotlin.math.roundToInt

/*
 * The glass's frost follows Vesper Home's (github.com/KC900/vesper-home, Copyright (c) 2026 Horizon Home Kit
 * contributors and Vesper Home contributors, MIT licence, assets/licenses/VesperHome-MIT.txt: a small copy
 * of the backdrop, blurred on the CPU, of which each glass panel paints its part), written again here for Compose.
 */

/**
 * The frost under Vesper's glass: the artwork on the screen at 192x108, box-blurred on the CPU once for each picture, of
 * which every glass panel paints its own part under its tint ([Modifier.glass]). Real blur over a still picture, and never
 * a full-screen blur each frame (CLAUDE.md, Look and motion). With no artwork (the bare ground, or playing video, whose
 * pixels never reach the app's window) there is no frost and the glass is its tint alone. Inicio's, and one for each page
 * over it ([over], MainActivity's [LocalFrost]): a page's own artwork changes only its own, so Back finds the glass of the
 * screen under it as it was left.
 */
@Stable
class Frost {
    /** The frost now, and the one before it while [mix] (how much of [now] shows) goes from 0 to 1 as the artwork changes. */
    internal var now by mutableStateOf<ImageBitmap?>(null)
    internal var before by mutableStateOf<ImageBitmap?>(null)
    private val own = Animatable(1f)

    /** The canvas's own fade while the frost follows it ([follow]); else the frost's own ([show]). */
    private var lead by mutableStateOf<(() -> Float)?>(null)

    /** How much of [now] shows over [before], 0 to 1: read where the glass draws, so it changes in the frame the canvas does. */
    internal val mix: Float get() = lead?.invoke() ?: own.value

    /** The artwork itself, for the sheets that lie over it (Ajustes: [ArtUnder]); null over the bare ground or a wash. */
    var art by mutableStateOf<ImageBitmap?>(null)
        private set

    /** Shows [next] (null: no artwork), fading from the last over the canvas's own 300 ms; [picture] the artwork. */
    suspend fun show(next: ImageBitmap?, picture: ImageBitmap?) {
        settle()
        art = picture
        if (next === now) return
        own.snapTo(0f)
        before = now
        now = next
        own.animateTo(1f, tween(FADE_MS))
        before = null
    }

    /**
     * Shows [next] in step with the canvas's own fade, [fade] (its new picture's alpha, 0 to 1), frame for frame; [settle]
     * at its end. Made and faded apart, the glass took the new colour a moment after the picture behind it, as if drawn
     * again (the household, 13 December 2026): call it in the step that starts the canvas's fade, with the frost ready.
     */
    fun follow(next: ImageBitmap?, picture: ImageBitmap?, fade: () -> Float) {
        settle()
        art = picture
        if (next === now) return
        before = now
        now = next
        lead = fade
    }

    /** The canvas's fade is over (or cut short): [now] alone, whole. */
    fun settle() {
        if (lead == null && before == null) return
        lead = null
        before = null
    }

    /** A page's own frost, starting from this one's: the page shows what lay under it until its own artwork comes. */
    fun over(): Frost = Frost().also {
        it.now = now
        it.art = art
    }

    /** [frosted] and [picture] at once, without the fade: the PC's shots, whose stage has no hero before Ajustes. */
    fun preset(frosted: ImageBitmap?, picture: ImageBitmap?) {
        now = frosted
        art = picture
    }

    companion object {
        const val WIDTH = 192
        const val HEIGHT = 108
        private const val FADE_MS = 300
        /**
         * The alpha to draw the frost before a change at, under the new one drawn at [alpha] × [mix] (a glass shows its
         * frost at [alpha]): so the two read as their mix shown at [alpha], a·m·new + a·(1 − m)·before, and the one before
         * is gone as [mix] reaches 1 ([alone]: no new frost, the one before fades out by itself). Drawn whole under the new
         * one, a share of it (alpha × (1 − alpha): 17 % on the top bar's glass) stayed to the fade's end and went at once,
         * a step after the canvas had settled (the household, 13 December 2026: «de manera rara y escalonada»).
         */
        internal fun underAlpha(alpha: Float, mix: Float, alone: Boolean): Float {
            if (alone) return alpha * (1f - mix)
            val rest = 1f - alpha * mix
            return if (rest <= 1e-4f) 0f else (alpha * (1f - mix) / rest).coerceIn(0f, 1f)
        }

        /** Three passes of a box this wide come near a Gaussian of about 7 px here: some 70 px on the TV's screen. */
        private const val RADIUS = 4
        private const val PASSES = 3

        /** [url]'s frost: its picture from Coil's cache at twice the frost's size, as software pixels; null if none. */
        suspend fun of(context: PlatformContext, url: String): ImageBitmap? {
            val request = ImageRequest.Builder(context).data(url).size(WIDTH * 2, HEIGHT * 2).scale(Scale.FILL)
                .allowHardware(false).build()
            val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return null
            return withContext(Dispatchers.Default) { make(bitmap).asImageBitmap() }
        }

        /** A software picture's frost ([source] not a hardware bitmap): a baked wash's, for one. */
        suspend fun of(source: ImageBitmap): ImageBitmap? = withContext(Dispatchers.Default) {
            val bitmap = source.asAndroidBitmap()
            if (bitmap.config == Bitmap.Config.HARDWARE) null else make(bitmap).asImageBitmap()
        }

        /** [source]'s middle at 16:9 (as a picture cropped to the screen shows it), at 192x108, box-blurred. */
        internal fun make(source: Bitmap): Bitmap {
            val width = source.width
            val height = source.height
            val wide = width.toLong() * HEIGHT > height.toLong() * WIDTH
            val cropWidth = if (wide) height * WIDTH / HEIGHT else width
            val cropHeight = if (wide) height else width * HEIGHT / WIDTH
            val small = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            val left = (width - cropWidth) / 2
            val top = (height - cropHeight) / 2
            android.graphics.Canvas(small).drawBitmap(source, Rect(left, top, left + cropWidth, top + cropHeight),
                Rect(0, 0, WIDTH, HEIGHT), Paint(Paint.FILTER_BITMAP_FLAG))
            val pixels = IntArray(WIDTH * HEIGHT)
            small.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
            val spare = IntArray(pixels.size)
            repeat(PASSES) {
                box(pixels, spare, WIDTH, HEIGHT, step = 1, line = WIDTH)
                box(spare, pixels, HEIGHT, WIDTH, step = WIDTH, line = 1)
            }
            small.setPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
            small.prepareToDraw()
            return small
        }

        /**
         * One pass of a box [RADIUS] wide over [lines] lines of [length] pixels each, from [from] into [into]: [step] from
         * a pixel to the next along a line, [line] from a line's first pixel to the next line's. The edges are repeated.
         */
        private fun box(from: IntArray, into: IntArray, length: Int, lines: Int, step: Int, line: Int) {
            val span = 2 * RADIUS + 1
            for (l in 0 until lines) {
                val first = l * line
                fun at(i: Int) = from[first + i.coerceIn(0, length - 1) * step]
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                for (i in -RADIUS..RADIUS) {
                    val c = at(i)
                    a += c ushr 24; r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255
                }
                for (i in 0 until length) {
                    into[first + i * step] = ((a / span) shl 24) or ((r / span) shl 16) or ((g / span) shl 8) or (b / span)
                    val out = at(i - RADIUS)
                    val come = at(i + RADIUS + 1)
                    a += (come ushr 24) - (out ushr 24)
                    r += ((come shr 16) and 255) - ((out shr 16) and 255)
                    g += ((come shr 8) and 255) - ((out shr 8) and 255)
                    b += (come and 255) - (out and 255)
                }
            }
        }
    }
}

/** The app's frost (MainActivity, the PC's shots); none, and the glass is its tint alone. */
val LocalFrost = staticCompositionLocalOf<Frost?> { null }

/** Where a glass panel lies in the window, in the window's pixels, and how many of them one of its own pixels covers. */
private class Spot {
    var left by mutableStateOf(0f)
    var top by mutableStateOf(0f)
    var scale by mutableStateOf(1f)
    var window by mutableStateOf(IntSize.Zero)

    fun place(at: LayoutCoordinates) {
        val origin = at.localToRoot(Offset.Zero)
        val far = at.localToRoot(Offset(at.size.width.toFloat(), 0f))
        left = origin.x
        top = origin.y
        scale = if (at.size.width > 0) (far.x - origin.x) / at.size.width else 1f
        window = at.findRootCoordinates().size
    }

    /**
     * As [place], with a growth round the piece's own middle undone (a sheet growing as it opens, Motion.SHEET_FROM): the
     * spot where the piece stands once whole, in whole pixels, so its glass draws the same thing in every frame of the
     * growth and a layer of its own is drawn once.
     */
    fun placeWhole(at: LayoutCoordinates) {
        val origin = at.localToRoot(Offset.Zero)
        val far = at.localToRoot(Offset(at.size.width.toFloat(), 0f))
        val grown = if (at.size.width > 0) (far.x - origin.x) / at.size.width else 1f
        left = (origin.x + (grown - 1f) * at.size.width / 2f).roundToInt().toFloat()
        top = (origin.y + (grown - 1f) * at.size.height / 2f).roundToInt().toFloat()
        scale = 1f
        window = at.findRootCoordinates().size
    }
}

/**
 * Vesper Home's glass (Glass.Panel): the frost's part under this panel ([LocalFrost]) toned as its own is (a little more
 * saturated, then darkened to 78 %, the blue a shade less) and shown as much as the [pane] shows it; then the pane's tint
 * and its finish ([panel]). [radius] its corners, a capsule's (half its height) if not said; [dense] the top bar's pane
 * (the clock's capsule, the round buttons). With no frost, or before it has a picture, the tint is denser, as Vesper
 * Home's without its blur: so over the player, whose video the frost never shows ([LocalFrost] is null there). [whole]:
 * a piece that grows round its middle as it comes (Ajustes' sheet) takes its frost as it will stand once whole
 * ([Spot.placeWhole]), so its glass is drawn once, not again in each frame of the growth.
 */
fun Modifier.glass(radius: Dp = Dp.Unspecified, dense: Boolean = false, pane: Pane = if (dense) Pane.BAR else Pane.SHEET,
                   whole: Boolean = false): Modifier =
    composed {
        val look = LocalLook.current
        val frost = LocalFrost.current
        val spot = remember { Spot() }
        // The sheen baked and kept with the piece: its shader is made once a size, never as it draws (sheenBrush)
        val sheen = remember(pane) { sheenBrush(pane) }
        onGloballyPositioned { if (whole) spot.placeWhole(it) else spot.place(it) }
            .drawBehind {
                val corner = if (radius.isUnspecified) size.height / 2 else radius.toPx()
                val tint = pane.tint(look)
                val shown = frost != null && frosted(frost, spot, corner, pane.blur)
                panel(corner, if (shown) tint else unblurred(tint), pane, sheen)
            }
    }

/**
 * Glass.Panel's tone for the blur behind it: ColorMatrix.setSaturation(1.12), then 0.78, 0.78 and 0.80 of red, green and
 * blue with 4, 4 and 6 added (on 255).
 */
private val TONE: ColorFilter = ColorFilter.colorMatrix(ColorMatrix().apply {
    setToSaturation(1.12f)
    val scale = floatArrayOf(.78f, .78f, .80f)
    val add = floatArrayOf(4f, 4f, 6f)
    for (row in 0..2) {
        for (column in 0..4) this[row, column] = this[row, column] * scale[row]
        this[row, 4] = this[row, 4] + add[row]
    }
})

/**
 * [frost] laid over the whole window and seen through this panel's rounded shape: its own part of the blur, toned
 * ([TONE]) and at [blur] of its strength. False when the frost has no picture yet.
 */
private fun DrawScope.frosted(frost: Frost, spot: Spot, radius: Float, blur: Float): Boolean {
    val now = frost.now
    val before = frost.before
    if (now == null && before == null || spot.window == IntSize.Zero) return false
    val mix = frost.mix
    val offset = IntOffset((-spot.left / spot.scale).roundToInt(), (-spot.top / spot.scale).roundToInt())
    val size = IntSize((spot.window.width / spot.scale).roundToInt(), (spot.window.height / spot.scale).roundToInt())
    val shape = Path().apply { addRoundRect(RoundRect(0f, 0f, this@frosted.size.width, this@frosted.size.height, CornerRadius(radius))) }
    clipPath(shape) {
        before?.let {
            drawImage(it, dstOffset = offset, dstSize = size, alpha = Frost.underAlpha(blur, mix, alone = now == null),
                colorFilter = TONE, filterQuality = FilterQuality.Low)
        }
        now?.let { drawImage(it, dstOffset = offset, dstSize = size, alpha = blur * mix, colorFilter = TONE, filterQuality = FilterQuality.Low) }
    }
    return true
}

/**
 * A whole page of glass (Buscar, the whole screen since 13 December 2026): the frost full screen, toned as the glass's,
 * under the sheet's tint; without a sheet's sheen and rim, two plain layers that the TV's GPU draws cheaply (a large
 * gradient drawn live costs it dearly). With no frost, or before it has a picture, the tint denser, as the glass's is.
 */
@Composable
fun FrostUnder() {
    val look = LocalLook.current
    val frost = LocalFrost.current
    Spacer(Modifier.fillMaxSize().drawBehind {
        val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
        val now = frost?.now
        val before = frost?.before
        val mix = frost?.mix ?: 1f
        before?.let {
            drawImage(it, dstSize = whole, alpha = Frost.underAlpha(1f, mix, alone = now == null), colorFilter = TONE,
                filterQuality = FilterQuality.Low)
        }
        now?.let { drawImage(it, dstSize = whole, alpha = mix, colorFilter = TONE, filterQuality = FilterQuality.Low) }
        drawRect(if (now != null || before != null) look.glassTint else unblurred(look.glassTint))
    })
}

/**
 * The canvas under a sheet (Ajustes): the last artwork full screen, dimmed by [dim] so the sheet's glass stands out over
 * it, as Vesper Home's Ajustes lies over its home; nothing over the bare ground (a fresh install, before any hero). The dim
 * is the picture's own colour filter (black at [dim] over a whole picture is the picture at 1 − [dim]): one full-screen
 * layer where a black one over it was two, and none at all where [dim] is nothing (Buscar's, a person's page). The bench's
 * "dimfilter" off draws the two, to measure.
 */
@Composable
fun ArtUnder(dim: Float = .45f) {
    val art = LocalFrost.current?.art ?: return
    if (!Tuning.on("dimfilter")) {
        Image(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Spacer(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
        return
    }
    val darker = remember(dim) {
        val keep = (1f - dim).coerceIn(0f, 1f)
        if (keep >= 1f) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(keep, keep, keep, 1f) })
    }
    Image(art, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = darker, modifier = Modifier.fillMaxSize())
}
