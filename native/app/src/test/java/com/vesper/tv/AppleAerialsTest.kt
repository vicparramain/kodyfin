package com.vesper.tv

import com.vesper.tv.dream.AppleAerials
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * Vistas aéreas' list as the TV reads it from Apple's server (dream/AppleAerials.kt): the tar, its binary plists of
 * names, the videos kept (4K SDR and 1080p H.264 on Apple's host, a category, a point of interest), the JSON the TV
 * keeps, the point of interest on show, and the shuffled rounds. Invented lists only, made here in Apple's formats.
 */
class AppleAerialsTest {
    /** A POSIX tar of [files], a PAX header before the names that ask for one ([pax]), a folder's entry first. */
    private fun tar(files: List<Pair<String, ByteArray>>, pax: Set<String> = emptySet()): ByteArray {
        val out = ByteArrayOutputStream()
        fun header(name: String, size: Int, type: Char) {
            val block = ByteArray(512)
            name.take(100).toByteArray().copyInto(block, 0)
            "%011o".format(size).toByteArray().copyInto(block, 124)
            block[156] = type.code.toByte()
            "ustar".toByteArray().copyInto(block, 257)
            out.write(block)
        }
        fun data(bytes: ByteArray) {
            out.write(bytes)
            out.write(ByteArray((512 - bytes.size % 512) % 512))
        }
        header("TVIdleScreenStrings.bundle/", 0, '5')
        for ((name, bytes) in files) {
            if (name in pax) {
                val record = "path=$name\n"
                var length = record.length + 3
                if ("$length $record".length != length) length = "$length $record".length
                val text = "$length $record".toByteArray()
                header("PaxHeader/x", text.size, 'x')
                data(text)
                header("cortado", bytes.size, '0')
            } else header(name, bytes.size, '0')
            data(bytes)
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }

    /** A binary plist (bplist00) of one dictionary of strings, UTF-16 for those that are not ASCII. */
    private fun bplist(strings: Map<String, String>): ByteArray {
        val objects = mutableListOf<ByteArray>()
        fun string(text: String): Int {
            val ascii = text.all { it.code < 128 }
            val body = if (ascii) text.toByteArray(Charsets.US_ASCII) else text.toByteArray(Charsets.UTF_16BE)
            val marker = if (ascii) 0x50 else 0x60
            val count = text.length
            val head = if (count < 15) byteArrayOf((marker or count).toByte())
                else byteArrayOf((marker or 0x0F).toByte(), 0x11, (count shr 8).toByte(), count.toByte())
            objects += head + body
            return objects.size - 1
        }
        objects += ByteArray(0) // the dictionary, written last
        val keys = strings.keys.map(::string)
        val values = strings.values.map(::string)
        val count = strings.size
        val dictHead = if (count < 15) byteArrayOf((0xD0 or count).toByte())
            else byteArrayOf(0xDF.toByte(), 0x11, (count shr 8).toByte(), count.toByte())
        objects[0] = dictHead + (keys + values).flatMap { listOf((it shr 8).toByte(), it.toByte()) }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("bplist00".toByteArray())
        val offsets = objects.map { bytes -> out.size().also { out.write(bytes) } }
        val table = out.size()
        offsets.forEach { out.write(byteArrayOf((it shr 24).toByte(), (it shr 16).toByte(), (it shr 8).toByte(), it.toByte())) }
        val trailer = ByteArray(32)
        trailer[6] = 4
        trailer[7] = 2
        fun long(at: Int, value: Long) { for (i in 0 until 8) trailer[at + i] = (value shr (56 - 8 * i)).toByte() }
        long(8, objects.size.toLong())
        long(16, 0)
        long(24, table.toLong())
        out.write(trailer)
        return out.toByteArray()
    }

    private val es = mapOf("AerialCategoryCities" to "Ciudades inventadas", "AerialCategoryUnderwater" to "Bajo el agua",
        "P1_0" to "Una costa inventada", "P1_30" to "Un faro de ningún sitio", "P2_0" to "Un arrecife imaginario")
    private val en = mapOf("AerialCategoryCities" to "Made-up cities", "AerialCategoryUnderwater" to "Underwater",
        "P1_0" to "A made-up coast", "P1_30" to "A lighthouse from nowhere", "P2_0" to "An imaginary reef")

    private fun asset(id: String, category: String, pois: Map<String, String>, host: String = "sylvan.apple.com",
                      fourK: Boolean = true) = JSONObject().put("id", id).put("categories", JSONArray().put(category))
        .put("pointsOfInterest", JSONObject(pois))
        .apply { if (fourK) put("url-4K-SDR", "https://$host/Aerials/2x/Videos/${id}_SDR_4K_HEVC.mov") }
        .put("url-1080-H264", "https://$host/Videos/${id}_SDR_2K_AVC.mov")

    private fun entries() = JSONObject()
        .put("categories", JSONArray()
            .put(JSONObject().put("id", "CAT-CITY").put("localizedNameKey", "AerialCategoryCities"))
            .put(JSONObject().put("id", "CAT-SEA").put("localizedNameKey", "AerialCategoryUnderwater"))
            .put(JSONObject().put("id", "CAT-NEW").put("localizedNameKey", "AerialCategoryMoon")))
        .put("assets", JSONArray()
            .put(asset("AAA-1", "CAT-CITY", mapOf("30" to "P1_30", "0" to "P1_0")))
            .put(asset("BBB-2", "CAT-SEA", mapOf("0" to "P2_0")))
            // Not kept: no 4K address, another host, a category Vesper does not know, no point of interest named
            .put(asset("CCC-3", "CAT-SEA", mapOf("0" to "P2_0"), fourK = false))
            .put(asset("DDD-4", "CAT-SEA", mapOf("0" to "P2_0"), host = "example.com"))
            .put(asset("EEE-5", "CAT-NEW", mapOf("0" to "P2_0")))
            .put(asset("FFF-6", "CAT-SEA", mapOf("0" to "P9_0"))))

    private fun list(pax: Set<String> = emptySet()) = tar(listOf(
        "entries.json" to entries().toString().toByteArray(),
        "TVIdleScreenStrings.bundle/es.lproj/Localizable.nocache.strings" to bplist(es),
        "TVIdleScreenStrings.bundle/en.lproj/Localizable.nocache.strings" to bplist(en),
        "otro.mat" to "114\n8\n".toByteArray()), pax)

    @Test
    fun applesListGivesItsVideosWithTheirNamesInSpanishAndEnglish() {
        for (pax in listOf(emptySet(), setOf("TVIdleScreenStrings.bundle/es.lproj/Localizable.nocache.strings"))) {
            val catalog = AppleAerials.parse(list(pax), readAt = 1_000L)!!
            assertEquals(listOf("AAA-1", "BBB-2"), catalog.aerials.map { it.id })
            val coast = catalog.aerials.first()
            assertEquals("city", coast.category)
            assertEquals("https://sylvan.apple.com/Aerials/2x/Videos/AAA-1_SDR_4K_HEVC.mov", coast.url4k)
            assertEquals("https://sylvan.apple.com/Videos/AAA-1_SDR_2K_AVC.mov", coast.url1080)
            // In their order, from seconds; Apple's no-break spaces made plain
            assertEquals(listOf(0L, 30_000L), coast.pois.map { it.atMs })
            assertEquals("Una costa inventada", coast.pois[0].text(spanish = true))
            assertEquals("A lighthouse from nowhere", coast.pois[1].text(spanish = false))
            assertEquals("Ciudades inventadas", catalog.category("city", spanish = true))
            assertEquals("Underwater", catalog.category("underwater", spanish = false))
            assertEquals(1_000L, catalog.readAt)
        }
    }

    @Test
    fun whatIsNotApplesListIsNone() {
        assertNull(AppleAerials.parse(ByteArray(0), 0L))
        assertNull(AppleAerials.parse(ByteArray(4096) { 7 }, 0L))
        assertNull(AppleAerials.parse(tar(listOf("entries.json" to "{".toByteArray())), 0L))
        // A list without its names
        assertNull(AppleAerials.parse(tar(listOf("entries.json" to entries().toString().toByteArray())), 0L))
        assertTrue(AppleAerials.strings("bplist00 nothing more".toByteArray()).isEmpty())
        assertTrue(AppleAerials.strings(ByteArray(64)).isEmpty())
    }

    @Test
    fun aTarsFilesAreFoundByTheirNames() {
        val files = AppleAerials.untar(tar(listOf("a.json" to "{}".toByteArray(), "b/c.txt" to ByteArray(700) { 1 }),
            pax = setOf("b/c.txt")), setOf("a.json", "b/c.txt", "missing"))
        assertEquals("{}", String(files.getValue("a.json")))
        assertEquals(700, files.getValue("b/c.txt").size)
        assertEquals(setOf("a.json", "b/c.txt"), files.keys)
        // Cut short: what came whole
        val whole = tar(listOf("a.json" to "{}".toByteArray(), "b.json" to ByteArray(2000)))
        assertEquals(setOf("a.json"), AppleAerials.untar(whole.copyOf(1600), setOf("a.json", "b.json")).keys)
    }

    @Test
    fun whatTheTvKeepsIsReadBackAsItWas() {
        val catalog = AppleAerials.parse(list(), readAt = 42L)!!
        assertEquals(catalog, AppleAerials.fromJson(AppleAerials.toJson(catalog)))
        assertNull(AppleAerials.fromJson("{\"aerials\": 3}"))
    }

    @Test
    fun thePointOfInterestOnShowIsTheLastBegun() {
        val coast = AppleAerials.parse(list(), 0L)!!.aerials.first()
        assertEquals("P1_0", es.entries.first { it.value.replace(' ', ' ') == coast.at(0)?.text(true) }.key)
        assertEquals(coast.pois[0], coast.at(29_999))
        assertEquals(coast.pois[1], coast.at(30_000))
        assertEquals(coast.pois[1], coast.at(600_000))
        assertEquals("apple-AAA-1", coast.clipId)
        val clip = AppleAerials.clip(coast, fourK = true)
        assertTrue(clip.stream && clip.codec == "hvc1" && clip.width == 3840 && clip.url == coast.url4k)
        assertEquals(coast.url1080, AppleAerials.clip(coast, fourK = false).url)
    }

    @Test
    fun eachVideoComesOnceARoundAndANewRoundNeverOpensWithTheLastOne() {
        val ids = (1..6).map { "V$it" }
        var deck = emptyList<String>()
        var last: String? = null
        val random = Random(7)
        repeat(20) { round ->
            val seen = mutableListOf<String>()
            repeat(ids.size) {
                val (id, left) = AppleAerials.deal(deck, ids, last, random)
                if (it == 0 && round > 0) assertTrue(id != last)
                seen += id
                deck = left
                last = id
            }
            assertEquals(ids.toSet(), seen.toSet())
        }
        // A video gone from the list is passed over
        assertEquals("V3" to listOf("V4"), AppleAerials.deal(listOf("V9", "V3", "V4"), ids, null, random))
        // One video alone comes again and again
        assertEquals("V1", AppleAerials.deal(emptyList(), listOf("V1"), "V1", random).first)
    }
}
