package com.vesper.tv.ui.look

import android.graphics.Bitmap
import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation

/**
 * A cover drawn a screen wide as the light behind a page (Música, the song playing): asked small ([SIDE]) and blurred as it
 * is decoded ([SoftBlur]), so drawn large it has no edges. Asked at 24 and drawn as it came, the steps of its pixels showed
 * along every edge (Biblioteca's "Música que me gusta", its thumb's outline across the page, 9 December 2026).
 */
object SoftLight {
    /** The side the cover is asked at, its address sized by the caller. */
    const val SIDE = 64

    /** The blur's reach, in the small picture's pixels: three passes of it, a Gaussian's likeness of about 4.5. */
    private const val RADIUS = 4

    /** The request for [url], already sized to [SIDE] by its service. */
    fun request(context: PlatformContext, url: String?): ImageRequest = ImageRequest.Builder(context).data(url)
        .size(SIDE, SIDE).scale(Scale.FILL).allowHardware(false).transformations(SoftBlur(RADIUS)).build()
}

/**
 * Coil's step that blurs a small picture as it is decoded: three box passes each way, the edges held, kept in Coil's
 * memory as any picture. Cheap at [SoftLight.SIDE] (a few thousand pixels); never for a picture drawn at its size.
 */
class SoftBlur(private val radius: Int) : Transformation() {
    override val cacheKey: String = "vesper.soft.$radius"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        if (w < 2 || h < 2 || radius < 1) return input
        val pixels = IntArray(w * h)
        val source = if (input.config == Bitmap.Config.ARGB_8888) input else input.copy(Bitmap.Config.ARGB_8888, false)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val scratch = IntArray(w * h)
        repeat(PASSES) {
            pass(pixels, scratch, w, h, radius, horizontal = true)
            pass(scratch, pixels, w, h, radius, horizontal = false)
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    override fun equals(other: Any?): Boolean = other is SoftBlur && other.radius == radius

    override fun hashCode(): Int = radius

    companion object {
        private const val PASSES = 3

        /** One box pass along each row ([horizontal]) or column of [src] into [dst], the pixels past an edge its own. */
        internal fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
            val lines = if (horizontal) h else w
            val length = if (horizontal) w else h
            val step = if (horizontal) 1 else w
            val window = 2 * r + 1
            for (line in 0 until lines) {
                val start = if (horizontal) line * w else line
                var a = 0
                var red = 0
                var green = 0
                var blue = 0
                for (k in -r..r) {
                    val p = src[start + k.coerceIn(0, length - 1) * step]
                    a += p ushr 24
                    red += (p shr 16) and 0xFF
                    green += (p shr 8) and 0xFF
                    blue += p and 0xFF
                }
                for (i in 0 until length) {
                    dst[start + i * step] = ((a / window) shl 24) or ((red / window) shl 16) or ((green / window) shl 8) or (blue / window)
                    val leaving = src[start + (i - r).coerceIn(0, length - 1) * step]
                    val coming = src[start + (i + r + 1).coerceIn(0, length - 1) * step]
                    a += (coming ushr 24) - (leaving ushr 24)
                    red += ((coming shr 16) and 0xFF) - ((leaving shr 16) and 0xFF)
                    green += ((coming shr 8) and 0xFF) - ((leaving shr 8) and 0xFF)
                    blue += (coming and 0xFF) - (leaving and 0xFF)
                }
            }
        }
    }
}
