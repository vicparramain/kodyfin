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
    internal val mix = Animatable(1f)

    /** The artwork itself, for the sheets that lie over it (Ajustes: [ArtUnder]); null over the bare ground or a wash. */
    var art by mutableStateOf<ImageBitmap?>(null)
        private set

    /** Shows [next] (null: no artwork), fading from the last over the canvas's own 300 ms; [picture] the artwork. */
    suspend fun show(next: ImageBitmap?, picture: ImageBitmap?) {
        art = picture
        if (next === now) return
        mix.snapTo(0f)
        before = now
        now = next
        mix.animateTo(1f, tween(FADE_MS))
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
}

/**
 * Vesper Home's glass: the frost's part under this panel ([LocalFrost]), then the look's tint, its sheen from the top
 * and its bright rim ([glass]). [radius] its corners, a capsule's (half its height) if not said; [dense] the denser tint
 * of a panel that lies on any artwork (the clock's capsule). Without a frost, the tint alone: so over the player, whose
 * video the frost never shows, [LocalFrost] is null.
 */
fun Modifier.glass(radius: Dp = Dp.Unspecified, dense: Boolean = false): Modifier = composed {
    val look = LocalLook.current
    val frost = LocalFrost.current
    val spot = remember { Spot() }
    onGloballyPositioned { spot.place(it) }
        .drawBehind {
            val corner = if (radius.isUnspecified) size.height / 2 else radius.toPx()
            if (frost != null) frosted(frost, spot, corner)
            glass(look, corner, if (dense) look.glassDense else look.glassTint)
        }
}

/** [frost] laid over the whole window and seen through this panel's rounded shape: its own part of the blur. */
private fun DrawScope.frosted(frost: Frost, spot: Spot, radius: Float) {
    val now = frost.now
    val before = frost.before
    if (now == null && before == null || spot.window == IntSize.Zero) return
    val mix = frost.mix.value
    val offset = IntOffset((-spot.left / spot.scale).roundToInt(), (-spot.top / spot.scale).roundToInt())
    val size = IntSize((spot.window.width / spot.scale).roundToInt(), (spot.window.height / spot.scale).roundToInt())
    val shape = Path().apply { addRoundRect(RoundRect(0f, 0f, this@frosted.size.width, this@frosted.size.height, CornerRadius(radius))) }
    clipPath(shape) {
        before?.let {
            drawImage(it, dstOffset = offset, dstSize = size, alpha = if (now == null) 1f - mix else 1f, filterQuality = FilterQuality.Low)
        }
        now?.let { drawImage(it, dstOffset = offset, dstSize = size, alpha = mix, filterQuality = FilterQuality.Low) }
    }
}

/**
 * The canvas under a sheet (Ajustes): the last artwork full screen, dimmed by [dim] so the sheet's glass stands out over
 * it, as Vesper Home's Ajustes lies over its home; nothing over the bare ground (a fresh install, before any hero).
 */
@Composable
fun ArtUnder(dim: Float = .45f) {
    val art = LocalFrost.current?.art ?: return
    Image(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    Spacer(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
}
