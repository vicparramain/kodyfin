package com.vesper.tv.dream

import android.content.Context
import com.vesper.tv.Out
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random

/**
 * Vistas aéreas' list: Apple TV's aerial videos as Apple's server lists them, the household's choice of 12 December 2026
 * (CLAUDE.md: Vesper streams Apple's own aerials from Apple's server, as Apple TV shows them). The TV reads the list
 * itself, a tar of about 2 MB: entries.json (each video's id, category, points of interest and addresses) and the names
 * of the categories and the points of interest in each language Apple TV speaks (binary plists). It is kept in the app's
 * files in Vesper's own JSON and read again a week later, kept as it was when Apple's server does not answer. Nothing of
 * it is in the repo (native/tools/check_aerials.py checks the list still answers in this shape). Apple's server
 * answers with a certificate of Apple's own root, which Android does not carry: res/xml/network_security_config.xml
 * trusts it for that one host. Pure but for the fetch and the files (AppleAerialsTest).
 */
object AppleAerials {
    const val LIST = "https://sylvan.apple.com/Aerials/resources-16.tar"
    const val HOST = "sylvan.apple.com"
    /** How long a list read is kept before it is asked for again. */
    const val WEEK_MS = 7 * 86_400_000L
    /** A list larger than this is not Apple's (it is about 2 MB). */
    private const val LONGEST = 16 * 1_048_576
    private const val ENTRIES = "entries.json"
    private val STRINGS = mapOf("es" to "TVIdleScreenStrings.bundle/es.lproj/Localizable.nocache.strings",
        "en" to "TVIdleScreenStrings.bundle/en.lproj/Localizable.nocache.strings")
    /** Apple's categories, by their names' keys: the key Vesper keeps. */
    private val CATEGORIES = mapOf("AerialCategorySpace" to "space", "AerialCategoryLandscapes" to "landscape",
        "AerialCategoryCities" to "city", "AerialCategoryUnderwater" to "underwater")

    /** A point of interest: from [atMs] into its video, what it shows, in Spanish and English. */
    data class Poi(val atMs: Long, val es: String?, val en: String?) {
        fun text(spanish: Boolean): String? = if (spanish) es ?: en else en ?: es
    }

    data class Aerial(val id: String, val category: String, val url4k: String, val url1080: String, val pois: List<Poi>) {
        /** The point of interest on show [positionMs] into the video: the last one begun. */
        fun at(positionMs: Long): Poi? = pois.lastOrNull { it.atMs <= positionMs } ?: pois.firstOrNull()

        /** The id its clip goes by in ClipStore (its failures). */
        val clipId: String get() = "apple-$id"
    }

    data class Catalog(val names: Map<String, Pair<String?, String?>>, val aerials: List<Aerial>, val readAt: Long) {
        /** A category's name, in Spanish or English. */
        fun category(key: String, spanish: Boolean): String? =
            names[key]?.let { (es, en) -> if (spanish) es ?: en else en ?: es }
    }

    /**
     * Apple's list read: its videos with a 4K SDR and a 1080p H.264 address on Apple's server, a category Vesper knows
     * and a point of interest at least; null when it is not the list (no entries.json, no names).
     */
    fun parse(tar: ByteArray, readAt: Long): Catalog? {
        val files = untar(tar, STRINGS.values.toSet() + ENTRIES)
        val entries = files[ENTRIES]?.let { runCatching { JSONObject(String(it, Charsets.UTF_8)) }.getOrNull() } ?: return null
        val es = files[STRINGS.getValue("es")]?.let(::strings).orEmpty()
        val en = files[STRINGS.getValue("en")]?.let(::strings).orEmpty()
        if (es.isEmpty() && en.isEmpty()) return null
        fun name(key: String?) = key?.let { es[it] } to key?.let { en[it] }
        val categoryOf = HashMap<String, String>()
        val names = LinkedHashMap<String, Pair<String?, String?>>()
        val categories = entries.optJSONArray("categories") ?: JSONArray()
        for (index in 0 until categories.length()) {
            val category = categories.optJSONObject(index) ?: continue
            val nameKey = category.optString("localizedNameKey")
            val key = CATEGORIES[nameKey] ?: continue
            categoryOf[category.optString("id")] = key
            names[key] = name(nameKey)
        }
        val assets = entries.optJSONArray("assets") ?: return null
        val aerials = (0 until assets.length()).mapNotNull { index ->
            val asset = assets.optJSONObject(index) ?: return@mapNotNull null
            val id = asset.optString("id").takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '-' } }
                ?: return@mapNotNull null
            val url4k = asset.optString("url-4K-SDR").takeIf(::onHost) ?: return@mapNotNull null
            val url1080 = asset.optString("url-1080-H264").takeIf(::onHost) ?: return@mapNotNull null
            val category = asset.optJSONArray("categories")?.optString(0)?.let { categoryOf[it] } ?: return@mapNotNull null
            val points = asset.optJSONObject("pointsOfInterest") ?: return@mapNotNull null
            val pois = points.keys().asSequence().mapNotNull { at ->
                val seconds = at.toLongOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
                val (spanish, english) = name(points.optString(at))
                if (spanish == null && english == null) null else Poi(seconds * 1000, spanish, english)
            }.sortedBy { it.atMs }.toList()
            if (pois.isEmpty()) null else Aerial(id, category, url4k, url1080, pois)
        }
        return Catalog(names, aerials, readAt)
    }

    private fun onHost(url: String) = url.startsWith("https://$HOST/") && url.endsWith(".mov")

    /**
     * The files named [wanted] in a tar (POSIX ustar, as Apple's): each header's name (with its prefix, or a PAX
     * header's path), its size in octal, its data in 512-byte blocks; links, folders and others passed over.
     */
    internal fun untar(tar: ByteArray, wanted: Set<String>): Map<String, ByteArray> {
        val found = HashMap<String, ByteArray>()
        var at = 0
        var longName: String? = null
        while (at + 512 <= tar.size) {
            if ((at until at + 512).all { tar[it] == 0.toByte() }) break
            val name = longName ?: run {
                val prefix = field(tar, at + 345, 155)
                val plain = field(tar, at, 100)
                if (prefix.isNotEmpty() && String(tar, at + 257, 5, Charsets.US_ASCII) == "ustar") "$prefix/$plain" else plain
            }
            longName = null
            val size = field(tar, at + 124, 12).trim().takeIf { it.isNotEmpty() }?.toLongOrNull(8) ?: return found
            val type = tar[at + 156].toInt().toChar()
            val start = at + 512
            if (size < 0 || start + size > tar.size) return found
            val data = { tar.copyOfRange(start, start + size.toInt()) }
            when (type) {
                // A PAX header: its path, when it gives one, is the next file's name
                'x' -> longName = pax(data())["path"]
                // A GNU long name: the next file's name
                'L' -> longName = String(data(), Charsets.UTF_8).trimEnd('\u0000')
                '0', '\u0000' -> if (name in wanted) found[name] = data()
            }
            at = start + ((size + 511) / 512 * 512).toInt()
        }
        return found
    }

    private fun field(tar: ByteArray, from: Int, length: Int): String {
        var end = from
        while (end < from + length && tar[end] != 0.toByte()) end++
        return String(tar, from, end - from, Charsets.UTF_8)
    }

    /** A PAX header's records ("27 path=folder/name\n"). */
    private fun pax(data: ByteArray): Map<String, String> {
        val text = String(data, Charsets.UTF_8)
        val records = HashMap<String, String>()
        var at = 0
        while (at < text.length) {
            val space = text.indexOf(' ', at).takeIf { it > at } ?: break
            val length = text.substring(at, space).toIntOrNull()?.takeIf { it > 0 } ?: break
            val record = text.substring(space + 1, minOf(text.length, at + length)).trimEnd('\n')
            val equals = record.indexOf('=')
            if (equals > 0) records[record.substring(0, equals)] = record.substring(equals + 1)
            at += length
        }
        return records
    }

    /**
     * A binary plist's dictionary of strings (bplist00, as Apple's Localizable.strings): its keys and values that are
     * strings, ASCII or UTF-16; Apple's no-break spaces made plain, so a long name can wrap. Empty when it is not one.
     */
    internal fun strings(plist: ByteArray): Map<String, String> = try {
        BinaryPlist(plist).strings()
    } catch (broken: RuntimeException) {
        // Not one, or broken: an index out of its bytes, a length that is none
        emptyMap()
    }

    private class BinaryPlist(private val bytes: ByteArray) {
        private val offsetSize: Int
        private val refSize: Int
        private val count: Int
        private val top: Int
        private val table: Int

        init {
            require(bytes.size > 40 && String(bytes, 0, 8, Charsets.US_ASCII) == "bplist00") { "not a binary plist" }
            val trailer = bytes.size - 32
            offsetSize = bytes[trailer + 6].toInt() and 0xFF
            refSize = bytes[trailer + 7].toInt() and 0xFF
            count = number(trailer + 8, 8).toInt()
            top = number(trailer + 16, 8).toInt()
            table = number(trailer + 24, 8).toInt()
            require(offsetSize in 1..8 && refSize in 1..8 && count > 0 && top in 0 until count && table in 8 until trailer) { "trailer" }
        }

        private fun number(at: Int, size: Int): Long {
            var value = 0L
            for (i in 0 until size) value = (value shl 8) or (bytes[at + i].toLong() and 0xFF)
            return value
        }

        private fun offset(ref: Int): Int {
            require(ref in 0 until count) { "ref" }
            return number(table + ref * offsetSize, offsetSize).toInt()
        }

        /** An object's length and where its contents start: its marker's low nibble, or an int after it (0xF). */
        private fun length(at: Int): Pair<Int, Int> {
            val low = bytes[at].toInt() and 0x0F
            if (low != 0x0F) return low to at + 1
            val marker = bytes[at + 1].toInt() and 0xFF
            require(marker shr 4 == 0x1) { "length" }
            val size = 1 shl (marker and 0x0F)
            return number(at + 2, size).toInt() to at + 2 + size
        }

        private fun string(ref: Int): String? {
            val at = offset(ref)
            val type = (bytes[at].toInt() and 0xFF) shr 4
            val (length, start) = length(at)
            return when (type) {
                0x5 -> String(bytes, start, length, Charsets.US_ASCII)
                0x6 -> String(bytes, start, length * 2, Charsets.UTF_16BE)
                else -> null
            }
        }

        fun strings(): Map<String, String> {
            val at = offset(top)
            require((bytes[at].toInt() and 0xFF) shr 4 == 0xD) { "not a dictionary" }
            val (size, start) = length(at)
            val out = LinkedHashMap<String, String>()
            for (i in 0 until size) {
                val key = string(number(start + i * refSize, refSize).toInt()) ?: continue
                val value = string(number(start + (size + i) * refSize, refSize).toInt()) ?: continue
                out[key] = value.replace(' ', ' ').replace(' ', ' ')
            }
            return out
        }
    }

    // What the TV keeps: Vesper's own JSON of the list

    internal fun toJson(catalog: Catalog): String = JSONObject()
        .put("readAt", catalog.readAt)
        .put("categories", JSONObject().apply {
            catalog.names.forEach { (key, name) -> put(key, JSONObject().put("es", name.first ?: "").put("en", name.second ?: "")) }
        })
        .put("aerials", JSONArray().apply {
            for (aerial in catalog.aerials) put(JSONObject().put("id", aerial.id).put("category", aerial.category)
                .put("url4k", aerial.url4k).put("url1080", aerial.url1080)
                .put("pois", JSONArray().apply {
                    aerial.pois.forEach { put(JSONObject().put("at", it.atMs).put("es", it.es ?: "").put("en", it.en ?: "")) }
                }))
        }).toString()

    internal fun fromJson(text: String): Catalog? = try {
        val json = JSONObject(text)
        val categories = json.getJSONObject("categories")
        val names = categories.keys().asSequence().associateWith { key ->
            categories.getJSONObject(key).let { it.optString("es").ifEmpty { null } to it.optString("en").ifEmpty { null } }
        }
        val list = json.getJSONArray("aerials")
        val aerials = (0 until list.length()).map { index ->
            val item = list.getJSONObject(index)
            val pois = item.getJSONArray("pois")
            Aerial(item.getString("id"), item.getString("category"), item.getString("url4k"), item.getString("url1080"),
                (0 until pois.length()).map { p ->
                    pois.getJSONObject(p).let { Poi(it.getLong("at"), it.optString("es").ifEmpty { null }, it.optString("en").ifEmpty { null }) }
                })
        }
        Catalog(names, aerials, json.getLong("readAt"))
    } catch (broken: JSONException) {
        null
    }

    /**
     * The next video: the first of the round left ([deck]) that is still in the list, else a new round, all of [ids]
     * shuffled, which never opens with the one the last round closed with ([last]); and the round left after it.
     */
    internal fun deal(deck: List<String>, ids: List<String>, last: String?, random: Random): Pair<String, List<String>> {
        val known = ids.toSet()
        var left = deck.filter { it in known }
        if (left.isEmpty()) {
            left = ids.shuffled(random)
            if (left.size > 1 && left.first() == last) left = left.drop(1) + left.first()
        }
        return left.first() to left.drop(1)
    }

    // On the device

    @Volatile
    private var kept: Catalog? = null

    private fun file(context: Context) = File(context.filesDir, "dream/aerials.json")

    /** The list kept on the device, if any. */
    fun kept(context: Context): Catalog? = kept ?: file(context).takeIf { it.isFile }
        ?.let { runCatching { fromJson(it.readText()) }.getOrNull() }?.also { kept = it }

    /** The list: the one kept, or Apple's read now when none is (the scene's first start). Blocking: off the main thread. */
    fun catalog(context: Context, http: OkHttpClient): Catalog? = kept(context) ?: refresh(context, http, System.currentTimeMillis())

    /** Apple's list read again when the one kept is a week old or there is none; the one kept stays when it fails. */
    fun refresh(context: Context, http: OkHttpClient, now: Long): Catalog? {
        val old = kept(context)
        if (old != null && now - old.readAt in 0 until WEEK_MS) return old
        val tar = try {
            http.newCall(Request.Builder().url(LIST).build()).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful || body == null || body.contentLength() > LONGEST) null
                else body.byteStream().use { atMost(it, LONGEST) }
            }
        } catch (failed: IOException) {
            Out.i("dream: Apple's aerials list not read (${failed.javaClass.simpleName})")
            null
        } ?: return old
        val read = parse(tar, now)?.takeIf { it.aerials.isNotEmpty() } ?: return old.also { Out.i("dream: Apple's aerials list not understood") }
        val target = file(context)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        part.writeText(toJson(read))
        if (!part.renameTo(target)) part.delete()
        kept = read
        Out.i("dream: Apple's aerials list read (${read.aerials.size} videos)")
        return read
    }

    /** All of [input], or null when it holds more than [most] bytes. */
    private fun atMost(input: InputStream, most: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val got = input.read(buffer)
            if (got < 0) return out.toByteArray()
            out.write(buffer, 0, got)
            if (out.size() > most) return null
        }
    }

    /** The next video of [aerials] to show, the round kept on the device so each start goes on from the last. */
    fun next(context: Context, aerials: List<Aerial>): Aerial {
        val prefs = context.getSharedPreferences("dream", Context.MODE_PRIVATE)
        val deck = prefs.getString(DECK, null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        val (id, left) = deal(deck, aerials.map { it.id }, prefs.getString(LAST, null), Random.Default)
        prefs.edit().putString(DECK, left.joinToString(",")).putString(LAST, id).apply()
        return aerials.first { it.id == id }
    }

    private const val DECK = "aerial_deck"
    private const val LAST = "aerial_last"

    /** The video as the screensaver's player takes it: from its address, in 4K (HEVC) when the device decodes it. */
    fun clip(aerial: Aerial, fourK: Boolean) = Clip(id = aerial.clipId, scene = Scene.AERIAL, sound = false, soundId = null,
        captionEs = null, captionEn = null, source = "Apple", page = "https://$HOST/", licence = "Apple", author = null,
        url = if (fourK) aerial.url4k else aerial.url1080, bytes = 0L, codec = if (fourK) "hvc1" else "avc1",
        width = if (fourK) 3840 else 1920, height = if (fourK) 2160 else 1080, fps = 29.97, seconds = 0.0, stream = true)
}
