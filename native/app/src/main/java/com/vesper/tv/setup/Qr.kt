package com.vesper.tv.setup

/**
 * QR codes for the phone: the wizard shows one that opens its page on the phone ([PhonePage]). Kodyfin's encoder
 * (script.module.kodyfin's qr.py) in Kotlin, after ISO/IEC 18004 as Project Nayuki's reference library writes it (MIT):
 * byte mode only, versions 1 to 40, level M (a phone reads it across the room), the mask with the lowest penalty. QrTest
 * holds codes qr.py made, module for module.
 */
object Qr {
    /** The error correction levels: their row in the tables below, and their two bits in the format. */
    private val LEVELS = mapOf('L' to (0 to 1), 'M' to (1 to 0), 'Q' to (2 to 3), 'H' to (3 to 2))

    private val ECC_PER_BLOCK = arrayOf(
        intArrayOf(-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28,
            30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        intArrayOf(-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28,
            28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28),
        intArrayOf(-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28,
            30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
        intArrayOf(-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30,
            30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
    )
    private val BLOCKS = arrayOf(
        intArrayOf(-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17,
            18, 19, 19, 20, 21, 22, 24, 25),
        intArrayOf(-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28,
            29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49),
        intArrayOf(-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38,
            40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68),
        intArrayOf(-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45,
            48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81),
    )

    /** The penalty rules' weights. */
    private const val N1 = 3
    private const val N2 = 3
    private const val N3 = 40
    private const val N4 = 10

    private fun masked(mask: Int, x: Int, y: Int): Boolean = when (mask) {
        0 -> (x + y) % 2
        1 -> y % 2
        2 -> x % 3
        3 -> (x + y) % 3
        4 -> (x / 3 + y / 2) % 2
        5 -> x * y % 2 + x * y % 3
        6 -> (x * y % 2 + x * y % 3) % 2
        else -> ((x + y) % 2 + x * y % 3) % 2
    } == 0

    /**
     * The QR code of [text] (its UTF-8 bytes, in byte mode): rows of modules, true for dark, without the quiet zone.
     * [mask]: 0 to 7, else the one with the lowest penalty.
     */
    fun matrix(text: String, level: Char = 'M', mask: Int? = null): Array<BooleanArray> {
        val order = LEVELS[level]?.first ?: throw IllegalArgumentException("level is L, M, Q or H")
        val bytes = text.toByteArray(Charsets.UTF_8)
        val version = (1..40).firstOrNull { version ->
            bytes.size < (if (version <= 9) 256 else 65536) && bitCount(bytes, version) <= dataCodewords(version, order) * 8
        } ?: throw IllegalArgumentException("too long for a QR code")
        val bits = ArrayList<Int>()
        fun put(value: Int, length: Int) {
            for (i in length - 1 downTo 0) bits.add((value shr i) and 1)
        }
        put(0b0100, 4)
        put(bytes.size, if (version <= 9) 8 else 16)
        for (byte in bytes) put(byte.toInt() and 0xFF, 8)
        val capacity = dataCodewords(version, order) * 8
        repeat(minOf(4, capacity - bits.size)) { bits.add(0) }
        repeat(Math.floorMod(-bits.size, 8)) { bits.add(0) }
        val data = ArrayList<Int>()
        for (i in bits.indices step 8) data.add((0 until 8).fold(0) { acc, j -> (acc shl 1) or bits[i + j] })
        var pad = 0xEC
        while (data.size < capacity / 8) {
            data.add(pad)
            pad = pad xor 0xEC xor 0x11
        }
        val grid = Grid(version)
        grid.drawFunctionPatterns()
        grid.drawCodewords(codewords(data, version, order))
        val chosen = mask ?: (0 until 8).minBy { candidate ->
            grid.applyMask(candidate)
            grid.drawFormat(candidate, level)
            val score = grid.penalty()
            // The mask is its own inverse: applied again, it is undone
            grid.applyMask(candidate)
            score
        }
        grid.applyMask(chosen)
        grid.drawFormat(chosen, level)
        return grid.dark
    }

    private fun bitCount(bytes: ByteArray, version: Int) = 4 + (if (version <= 9) 8 else 16) + bytes.size * 8

    /** Modules left for data and error correction once the function patterns are drawn. */
    private fun rawModules(version: Int): Int {
        var result = (16 * version + 128) * version + 64
        if (version >= 2) {
            val count = version / 7 + 2
            result -= (25 * count - 10) * count - 55
            if (version >= 7) result -= 36
        }
        return result
    }

    private fun dataCodewords(version: Int, order: Int) =
        rawModules(version) / 8 - ECC_PER_BLOCK[order][version] * BLOCKS[order][version]

    /** In GF(2^8) modulo x^8 + x^4 + x^3 + x^2 + 1. */
    private fun multiply(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }

    private fun divisor(degree: Int): IntArray {
        val result = IntArray(degree)
        result[degree - 1] = 1
        var root = 1
        repeat(degree) {
            for (j in 0 until degree) {
                result[j] = multiply(result[j], root)
                if (j + 1 < degree) result[j] = result[j] xor result[j + 1]
            }
            root = multiply(root, 0x02)
        }
        return result
    }

    private fun remainder(data: List<Int>, divisor: IntArray): List<Int> {
        val result = ArrayDeque(List(divisor.size) { 0 })
        for (byte in data) {
            val factor = byte xor result.removeFirst()
            result.addLast(0)
            for (i in divisor.indices) result[i] = result[i] xor multiply(divisor[i], factor)
        }
        return result
    }

    /** The data with its error correction, split into blocks and interleaved. */
    private fun codewords(data: List<Int>, version: Int, order: Int): List<Int> {
        val count = BLOCKS[order][version]
        val ecc = ECC_PER_BLOCK[order][version]
        val raw = rawModules(version) / 8
        val shortCount = count - raw % count
        val shortLength = raw / count
        val divisor = divisor(ecc)
        val blocks = ArrayList<List<Int>>()
        var k = 0
        for (i in 0 until count) {
            val length = shortLength - ecc + if (i < shortCount) 0 else 1
            val part = data.subList(k, k + length).toMutableList()
            k += length
            val check = remainder(part, divisor)
            // Room for the long blocks' extra byte, skipped below
            if (i < shortCount) part.add(0)
            blocks.add(part + check)
        }
        val result = ArrayList<Int>()
        for (i in blocks[0].indices) {
            for ((j, block) in blocks.withIndex()) {
                if (i != shortLength - ecc || j >= shortCount) result.add(block[i])
            }
        }
        return result
    }

    private class Grid(val version: Int) {
        val size = version * 4 + 17
        val dark = Array(size) { BooleanArray(size) }
        private val function = Array(size) { BooleanArray(size) }

        fun put(x: Int, y: Int, on: Boolean) {
            dark[y][x] = on
            function[y][x] = true
        }

        private fun alignmentPositions(): List<Int> {
            if (version == 1) return emptyList()
            val count = version / 7 + 2
            val step = (version * 8 + count * 3 + 5) / (count * 4 - 4) * 2
            return listOf(6) + (count - 2 downTo 0).map { i -> size - 7 - i * step }
        }

        fun drawFunctionPatterns() {
            for (i in 0 until size) {
                put(6, i, i % 2 == 0)
                put(i, 6, i % 2 == 0)
            }
            for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) {
                for (dy in -4..4) for (dx in -4..4) {
                    val x = cx + dx
                    val y = cy + dy
                    if (x in 0 until size && y in 0 until size) put(x, y, maxOf(Math.abs(dx), Math.abs(dy)) !in setOf(2, 4))
                }
            }
            val positions = alignmentPositions()
            val last = positions.size - 1
            for ((i, ax) in positions.withIndex()) {
                for ((j, ay) in positions.withIndex()) {
                    // The finder patterns' corners
                    if ((i == 0 && j == 0) || (i == 0 && j == last) || (i == last && j == 0)) continue
                    for (dy in -2..2) for (dx in -2..2) put(ax + dx, ay + dy, maxOf(Math.abs(dx), Math.abs(dy)) != 1)
                }
            }
            // Reserves the format's modules; the real ones go in with the mask
            drawFormat(0, 'M')
            drawVersion()
        }

        fun drawFormat(mask: Int, level: Char) {
            val data = (LEVELS.getValue(level).second shl 3) or mask
            var rem = data
            repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
            val bits = ((data shl 10) or rem) xor 0x5412
            fun bit(i: Int) = ((bits ushr i) and 1) == 1
            for (i in 0 until 6) put(8, i, bit(i))
            put(8, 7, bit(6))
            put(8, 8, bit(7))
            put(7, 8, bit(8))
            for (i in 9 until 15) put(14 - i, 8, bit(i))
            for (i in 0 until 8) put(size - 1 - i, 8, bit(i))
            for (i in 8 until 15) put(8, size - 15 + i, bit(i))
            // Always dark
            put(8, size - 8, true)
        }

        private fun drawVersion() {
            if (version < 7) return
            var rem = version
            repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
            val bits = (version shl 12) or rem
            for (i in 0 until 18) {
                val on = ((bits ushr i) and 1) == 1
                val a = size - 11 + i % 3
                val b = i / 3
                put(a, b, on)
                put(b, a, on)
            }
        }

        fun drawCodewords(codewords: List<Int>) {
            var i = 0
            val total = codewords.size * 8
            var right = size - 1
            while (right >= 1) {
                // The vertical timing pattern
                if (right == 6) right = 5
                for (vert in 0 until size) {
                    for (j in 0 until 2) {
                        val x = right - j
                        val upward = ((right + 1) and 2) == 0
                        val y = if (upward) size - 1 - vert else vert
                        if (!function[y][x] && i < total) {
                            dark[y][x] = ((codewords[i ushr 3] ushr (7 - (i and 7))) and 1) == 1
                            i++
                        }
                    }
                }
                right -= 2
            }
        }

        fun applyMask(mask: Int) {
            for (y in 0 until size) for (x in 0 until size) {
                if (!function[y][x] && masked(mask, x, y)) dark[y][x] = !dark[y][x]
            }
        }

        fun penalty(): Int {
            var result = 0
            val columns = Array(size) { x -> BooleanArray(size) { y -> dark[y][x] } }
            for (lines in listOf(dark, columns)) {
                for (line in lines) {
                    var color = false
                    var run = 0
                    val history = IntArray(7)
                    for (cell in line) {
                        if (cell == color) {
                            run++
                            if (run == 5) result += N1 else if (run > 5) result += 1
                        } else {
                            addRun(run, history)
                            if (!color) result += finderLike(history) * N3
                            color = cell
                            run = 1
                        }
                    }
                    result += finish(color, run, history) * N3
                }
            }
            for (y in 0 until size - 1) for (x in 0 until size - 1) {
                val c = dark[y][x]
                if (c == dark[y][x + 1] && c == dark[y + 1][x] && c == dark[y + 1][x + 1]) result += N2
            }
            val count = dark.sumOf { row -> row.count { it } }
            val total = size * size
            val k = (Math.abs(count * 20 - total * 10) + total - 1) / total - 1
            return result + k * N4
        }

        /** A run's length at the front of [history], the light border before the first run counted in. */
        private fun addRun(length: Int, history: IntArray) {
            val run = if (history[0] == 0) length + size else length
            for (i in history.size - 1 downTo 1) history[i] = history[i - 1]
            history[0] = run
        }

        private fun finderLike(history: IntArray): Int {
            val n = history[1]
            val core = n > 0 && history[2] == n && history[4] == n && history[5] == n && history[3] == n * 3
            return (if (core && history[0] >= n * 4 && history[6] >= n) 1 else 0) +
                (if (core && history[6] >= n * 4 && history[0] >= n) 1 else 0)
        }

        private fun finish(color: Boolean, length: Int, history: IntArray): Int {
            var run = length
            if (color) {
                addRun(run, history)
                run = 0
            }
            // The light border after the last run
            addRun(run + size, history)
            return finderLike(history)
        }
    }
}
