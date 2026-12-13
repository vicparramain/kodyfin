package com.vesper.tv.ui.look

/**
 * Whether a clear logo vanishes on the dark scrim (Kodyfin's logo.is_dark): the mean luma of its pixels
 * weighted by their alpha, under [DARK]. A dark one gives way to the name.
 */
object LogoTone {
    const val DARK = 0.30

    /** Non-premultiplied ARGB pixels; null when every pixel is clear. */
    fun luma(pixels: IntArray): Double? {
        var total = 0.0
        var weight = 0.0
        for (pixel in pixels) {
            val alpha = pixel ushr 24
            if (alpha == 0) continue
            val red = (pixel shr 16) and 0xFF
            val green = (pixel shr 8) and 0xFF
            val blue = pixel and 0xFF
            total += (0.2126 * red + 0.7152 * green + 0.0722 * blue) * alpha
            weight += alpha
        }
        return if (weight == 0.0) null else total / weight / 255.0
    }

    fun dark(pixels: IntArray): Boolean = luma(pixels)?.let { it < DARK } == true
}
