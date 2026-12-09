package com.vesper.tv.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Vesper's QR codes against Kodyfin's encoder (script.module.kodyfin's qr.py, which the household's phones have read):
 * invented texts, made by qr.py module for module, each row as hex digits (dark is 1, padded to whole digits).
 */
class QrTest {
    private class Case(val text: String, val level: Char, val mask: Int?, val size: Int, val rows: String)

    @Test
    fun matchesKodyfinsEncoder() {
        for (case in CASES) {
            val made = Qr.matrix(case.text, case.level, case.mask)
            assertEquals(case.text, case.size, made.size)
            val expected = case.rows.split(',')
            assertEquals(case.text, case.size, expected.size)
            made.forEachIndexed { y, row ->
                assertEquals(case.text, case.size, row.size)
                assertEquals("${case.text}: row $y", expected[y], hex(row))
            }
        }
    }

    @Test
    fun findersSitInTheCorners() {
        val made = Qr.matrix("http://192.168.1.31:8095/?code=482915")
        val last = made.size - 1
        for ((x, y) in listOf(0 to 0, last - 6 to 0, 0 to last - 6)) {
            // A finder's outer ring is dark all round, its centre's 3 x 3 dark too
            for (i in 0..6) {
                assertTrue(made[y][x + i] && made[y + 6][x + i] && made[y + i][x] && made[y + i][x + 6])
            }
            for (i in 2..4) for (j in 2..4) assertTrue(made[y + i][x + j])
        }
    }

    private fun hex(row: BooleanArray): String {
        val bits = row.joinToString("") { if (it) "1" else "0" }.let { it + "0".repeat((4 - it.length % 4) % 4) }
        return bits.chunked(4).joinToString("") { Integer.toHexString(it.toInt(2)) }
    }

    private companion object {
        val CASES = listOf(
            Case("Vesper", 'M', null, 21,
                "fedbf8,821a08,ba2ae8,badae8,ba9ae8,82aa08,feabf8,00e000,8bafc8,b4ae70,b7ec10,9c7908,e273c8," +
                "00b828,fed3b0,826708,baae48,ba4fb8,ba4cc0,821880,fed308"),
            Case("http://192.168.1.31:8095/?code=482915", 'M', null, 29,
                "fe8c8bf8,82dcba08,baa792e8,ba6a62e8,ba8e5ae8,82164208,feaaabf8,00221800,9fde6cb8,790bfcb0," +
                "12bb08a0,35b3d188,fe2f2608,51f14ed8,1f73dc68,58968b28,da988500,9da9f1f0,e757b108,cddc8ae0," +
                "e62d5ff0,00adf8c0,fee59ac0,82b44898,bac41f88,bac33168,ba270898,826823a8,fe810940"),
            Case("http://10.0.0.7:8097/?code=000123", 'L', 3, 29,
                "fec1bbf8,82030208,ba9f2ae8,bad0dae8,baf41ae8,824a7a08,feaaabf8,00567000,f286e4e8,5d41b288," +
                "7e8361b0,691f0bc8,57504c60,99b45b18,86ea3c78,ccac0690,52909090,68ede430,ae990060,29496ea0," +
                "563c5fe0,00ce18f8,fe3cdad0,820098d8,ba6beff0,babb69a8,baf49c08,82d33e90,feca8b50"),
            Case("https://jellyfin.example.org/web/index.html#!/quickconnect.html?vesper=" +
                "abcdefghij".repeat(9), 'M', null, 53,
                "fe31109e0ce3f8,824813c4e23208,bac56286bd92e8,baa4d0466a6ae8,ba8c5fff1de2e8,82f1b0896ba208," +
                "feaaaaaaaaabf8,0094218a618000,be18f8fffe0be0,ccf2127e9d7548,a73bb861fa12c0,a99745c285b050," +
                "8fb4c17f7c6df8,05203eca9c3098,36e5d626e39620,7dc5cfcca18850,77cb78a97c0fa0,d90cdebe2461b8," +
                "5a5c8231539e80,a0243eced3e448,c64a1a23180fa0,5cac8cd69df1d8,ca2fa6a9fa1fc0,8c21695e8bbf40," +
                "4fea10f9144fb0,1896cf8e0478d8,3aff85a9f39a80,48b9e78b43e8d0,5f978cf81e7fe0,f806b32f0ce1b8," +
                "26d838f87b0080,a0e1a8a485de00,9a8359f13a4730,d9632f050c6f98,92e8c4dae244e0,807919e4c0bec8," +
                "d7b108551a6230,18eb373fd561b8,ee5c044c129140,38c801d4a3f7d8,23d324d61c4020,f811a16e046bd8," +
                "dec2d419321020,609b9646cff640,120fa0fd2a2fa8,00ea1f8e0178d8,fe426aa8239a80,82f45e8a41d8d8," +
                "bae7dafdfe3fe8,bad6ddde95ec78,ba8aceb1eb13b8,82346642e4a8d0,fec1fff75e6fa0"),
            Case("\u00f1and\u00fa \u2726 Vesper", 'H', null, 29,
                "fe0473f8,82004a08,bab7aae8,baf07ae8,ba277ae8,82797208,feaaabf8,00201000,1b122860,2cda0af0," +
                "4a0ee578,80a745d0,82d71598,f1b17f68,46d48088,b01c99e0,0385aa00,f47aaa88,ebce6c80,c4d403a8," +
                "dbedefb8,009028b8,feea7ae0,8270b8c8,baaaefd8,babe9870,ba6c75d8,827a1a68,fe466800"),
        )
    }
}
