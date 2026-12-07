package com.vesper.tv.ui

/**
 * A box blur run three times over ARGB pixels (close to a Gaussian), for the glass bench's
 * "cached" variant: a backdrop blurred once on the CPU at a quarter of its size, then only drawn.
 * Pure Kotlin over an IntArray, so the unit tests run it on the computer.
 */
object Blur {
    fun boxBlur3(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
        if (radius < 1 || width < 2 || height < 2) return pixels.copyOf()
        var source = pixels.copyOf()
        val scratch = IntArray(pixels.size)
        repeat(3) {
            horizontal(source, scratch, width, height, radius)
            vertical(scratch, source, width, height, radius)
        }
        return source
    }

    private fun horizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val window = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var a = 0; var red = 0; var g = 0; var b = 0
            for (i in -r..r) {
                val p = src[row + i.coerceIn(0, w - 1)]
                a += p ushr 24; red += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = ((a / window) shl 24) or ((red / window) shl 16) or ((g / window) shl 8) or (b / window)
                val out = src[row + (x - r).coerceIn(0, w - 1)]
                val into = src[row + (x + r + 1).coerceIn(0, w - 1)]
                a += (into ushr 24) - (out ushr 24)
                red += ((into shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((into shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (into and 0xFF) - (out and 0xFF)
            }
        }
    }

    private fun vertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val window = 2 * r + 1
        for (x in 0 until w) {
            var a = 0; var red = 0; var g = 0; var b = 0
            for (i in -r..r) {
                val p = src[i.coerceIn(0, h - 1) * w + x]
                a += p ushr 24; red += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = ((a / window) shl 24) or ((red / window) shl 16) or ((g / window) shl 8) or (b / window)
                val out = src[(y - r).coerceIn(0, h - 1) * w + x]
                val into = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                a += (into ushr 24) - (out ushr 24)
                red += ((into shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((into shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (into and 0xFF) - (out and 0xFF)
            }
        }
    }
}
