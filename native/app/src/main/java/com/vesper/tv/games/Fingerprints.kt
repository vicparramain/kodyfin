package com.vesper.tv.games

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URLEncoder
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * Games known by their fingerprint (Kodyfin's kodyfin.gamedats): the CRC32 of a dump, as libretro's database
 * lists each one, so a file named in the household's own words ("pokemon verde hoja.zip") still finds its
 * official name, its versions' tags and its pictures (Covers: the thumbnails are named after the database's names).
 *
 * A zip's game has its CRC in the zip's own directory, read for free; any other file is read once in the
 * background, a band at a time, and kept by its path, size and time. A NES file without its iNES header and a
 * Super Nintendo file without a copier's 512 bytes give a second CRC, as the database lists them so. A
 * PlayStation game's is its first track's (a .cue's first file), as Redump lists it.
 *
 * What leaves the TV: the names of the systems Juegos holds (their dats' addresses). Never a file, a CRC nor a name.
 */
object Fingerprints {
    const val DATABASE = "https://raw.githubusercontent.com/libretro/libretro-database/master/metadat/"
    /** A dat is asked again after a week at the soonest, and only while a game of its system is still unknown. */
    const val WEEK_MS = 7 * 86_400_000L
    const val BAND = 2 shl 20
    private val NO_CRC = listOf(".7z", ".chd", ".pbp", ".iso", ".img", ".mdf", ".toc", ".ccd", ".cso")
    private val ROM = Regex("""^rom \( name "(.*)" size \d+ crc ([0-9A-Fa-f]{8})\b""")
    private val NAME = Regex("""^name "(.*)"$""")
    private val EXT = Regex("^[A-Za-z0-9]{1,4}$")

    fun url(dat: Dat): String = DATABASE + dat.folder + "/" + URLEncoder.encode(dat.name, "UTF-8").replace("+", "%20") + ".dat"

    /** How many bytes at a file's start the database leaves out of a second CRC: a NES iNES header, a SNES copier's. */
    fun headerless(system: String, head: ByteArray, size: Long): Int = when {
        system == "nes" && head.size >= 4 && head[0] == 'N'.code.toByte() && head[1] == 'E'.code.toByte() &&
            head[2] == 'S'.code.toByte() && head[3] == 0x1A.toByte() -> 16
        system == "snes" && size % 1024 == 512L -> 512
        else -> 0
    }

    /** What a listed file's CRC is of: the zip itself (its game's), the file, a sheet's first track; null when none applies. */
    fun source(file: File, system: GameSystem): File? {
        if (system.dats.isEmpty()) return null
        val ext = Names.extension(file.name)
        if (ext == ".zip") return file
        if (ext == ".cue" || ext == ".m3u") {
            val first = Scan.sheetFiles(file).firstOrNull() ?: return null
            val inner = File(file.parentFile, first)
            return if (ext == ".m3u") source(inner, system) else inner
        }
        if (ext in NO_CRC || (system.key == "ps1" && ext != ".bin")) return null
        return file
    }

    /** (crc, alt) of a stream: alt is of what follows its first [skip] bytes ("" without one). */
    fun crcs(input: InputStream, skip: Int, between: () -> Unit = {}): Pair<String, String> {
        val whole = CRC32()
        val after = CRC32()
        val buffer = ByteArray(BAND)
        var offset = 0L
        while (true) {
            between()
            val read = fill(input, buffer)
            if (read <= 0) break
            whole.update(buffer, 0, read)
            if (skip > 0) {
                val start = (skip - offset).coerceAtLeast(0).toInt()
                if (start < read) after.update(buffer, start, read - start)
            }
            offset += read
        }
        return hex(whole.value) to (if (skip > 0) hex(after.value) else "")
    }

    fun hex(value: Long) = "%08X".format(value)

    /** As much of [buffer] as the stream fills before it ends (InputStream.readNBytes is Android 13's). */
    fun fill(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    /** A file's first 16 bytes, or fewer. */
    fun head(input: InputStream): ByteArray {
        val buffer = ByteArray(16)
        return buffer.copyOf(fill(input, buffer))
    }

    /** A file's (crc, alt), read through; a zip's from its directory, its game read only for a headerless second CRC. */
    fun fingerprint(file: File, system: GameSystem, between: () -> Unit = {}): Pair<String, String>? = runCatching {
        if (Names.extension(file.name) == ".zip") {
            ZipFile(file).use { zip ->
                val member = Scan.gameAmong(zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList())
                    ?: return@runCatching null
                val entry = zip.getEntry(member)
                val crc = hex(entry.crc)
                val head = zip.getInputStream(entry).use { head(it) }
                val skip = headerless(system.key, head, entry.size)
                if (skip == 0) crc to "" else crc to zip.getInputStream(entry).use { crcs(it, skip, between).second }
            }
        } else {
            val head = file.inputStream().use { head(it) }
            file.inputStream().buffered(BAND).use { crcs(it, headerless(system.key, head, file.length()), between) }
        }
    }.getOrNull()

    /**
     * {CRC: name} of a clrmamepro dat as libretro-database keeps them: No-Intro's each rom's own name (its file
     * name, which the thumbnails follow), Redump's each game's name by its first track. A CRC two entries share
     * keeps the one that stands for its game best (Names.preference); an empty file's is no game.
     */
    fun parseDat(lines: Sequence<String>, redump: Boolean): Map<String, String> {
        val table = HashMap<String, String>()
        var game: String? = null
        var first = false
        for (raw in lines) {
            val line = raw.trim()
            when {
                line.startsWith("game (") -> {
                    game = ""
                    first = true
                }
                line == ")" -> game = null
                game == null -> Unit
                line.startsWith("name ") -> NAME.matchEntire(line)?.let { game = it.groupValues[1] }
                line.startsWith("rom (") -> {
                    val found = ROM.find(line) ?: continue
                    if (redump && !first) continue
                    first = false
                    val file = found.groupValues[1]
                    val stem = file.substringBeforeLast('.', "")
                    val ext = file.substringAfterLast('.', "")
                    val name = if (redump) game.orEmpty() else if (stem.isNotEmpty() && EXT.matches(ext)) stem else file
                    if (name.isEmpty()) continue
                    val crc = found.groupValues[2].uppercase()
                    if (crc == "00000000") continue
                    val known = table[crc]
                    if (known == null || Names.preference(name) < Names.preference(known)) table[crc] = name
                }
            }
        }
        return table
    }
}

/**
 * What Vesper keeps of the fingerprints, in its own files (games/crcs.json; games/dats/<dat>.tsv, "CRC<TAB>name"
 * a line; games/dats/dats.json, when each dat was asked and its ETag): Kodyfin's Identifier, a step at a time.
 */
class FingerprintStore(private val folder: File) {
    private class Entry(val size: Long, val time: Long, val crc: String, val alt: String, var name: String, var dat: String,
                        var looked: Long)

    private val files = HashMap<String, Entry>()
    private val dats = HashMap<String, JSONObject>()
    private val tables = HashMap<String, Map<String, String>>()
    private var loaded = false
    var dirty = false
        private set

    private fun load() {
        if (loaded) return
        loaded = true
        runCatching {
            val json = JSONObject(File(folder, "crcs.json").readText())
            val all = json.getJSONObject("files")
            for (path in all.keys()) {
                val entry = all.getJSONObject(path)
                files[path] = Entry(entry.optLong("size"), entry.optLong("time"), entry.optString("crc"), entry.optString("alt"),
                    entry.optString("name"), entry.optString("dat"), entry.optLong("looked"))
            }
        }
        runCatching {
            val json = JSONObject(File(folder, "dats/dats.json").readText())
            for (name in json.keys()) dats[name] = json.getJSONObject(name)
        }
    }

    fun save() {
        if (!dirty) return
        val all = JSONObject()
        for ((path, entry) in files) {
            all.put(path, JSONObject().put("size", entry.size).put("time", entry.time).put("crc", entry.crc).put("alt", entry.alt)
                .put("name", entry.name).put("dat", entry.dat).put("looked", entry.looked))
        }
        write(File(folder, "crcs.json"), JSONObject().put("version", 1).put("files", all).toString())
        val state = JSONObject()
        for ((name, entry) in dats) state.put(name, entry)
        write(File(folder, "dats/dats.json"), state.toString())
        dirty = false
    }

    /** {path: (the dump's name, its dat)} of the files named. */
    fun names(): Map<String, Pair<String, String>> {
        load()
        return files.filterValues { it.name.isNotEmpty() }.mapValues { it.value.name to it.value.dat }
    }

    /** The files whose fingerprint is missing or stale (a file changed since). */
    fun stale(listed: List<Pair<File, GameSystem>>): List<Pair<File, GameSystem>> {
        load()
        return listed.filter { (file, system) ->
            val source = Fingerprints.source(file, system) ?: return@filter false
            val entry = files[file.path]
            entry == null || entry.size != source.length() || entry.time != source.lastModified()
        }
    }

    fun keep(file: File, system: GameSystem, crcs: Pair<String, String>?) {
        load()
        val source = Fingerprints.source(file, system) ?: return
        val old = files[file.path]
        val entry = Entry(source.length(), source.lastModified(), crcs?.first.orEmpty(), crcs?.second.orEmpty(), "", "", 0)
        if (old != null && old.crc == entry.crc && old.alt == entry.alt) {
            entry.name = old.name
            entry.dat = old.dat
            entry.looked = old.looked
        }
        files[file.path] = entry
        dirty = true
    }

    /** The dat a fingerprinted file still waits for (never read, or changed since it was looked up), else null. */
    fun wanted(listed: List<Pair<File, GameSystem>>): Dat? {
        load()
        for ((file, system) in listed) {
            val entry = files[file.path] ?: continue
            if (entry.crc.isEmpty()) continue
            val changed = system.dats.maxOfOrNull { dats[it.name]?.optLong("changed") ?: 0L } ?: 0L
            if (entry.looked > 0 && entry.looked >= changed) continue
            var named = false
            for (dat in system.dats) {
                if (dat.name !in dats) return dat
                val table = table(dat.name)
                val hit = table[entry.crc] ?: entry.alt.takeIf { it.isNotEmpty() }?.let { table[it] }
                if (hit != null) {
                    entry.name = hit
                    entry.dat = dat.name
                    named = true
                    break
                }
            }
            if (!named) {
                entry.name = ""
                entry.dat = ""
            }
            entry.looked = System.currentTimeMillis()
            dirty = true
        }
        // A week-old dat of a system with a game still unknown is asked again
        val unknown = listed.filter { (file, _) -> files[file.path]?.let { it.crc.isNotEmpty() && it.name.isEmpty() } == true }
        for ((_, system) in unknown) {
            for (dat in system.dats) {
                val checked = dats[dat.name]?.optLong("checked") ?: 0L
                if (System.currentTimeMillis() - checked > Fingerprints.WEEK_MS) return dat
            }
        }
        return null
    }

    fun etag(dat: Dat): String? = dats[dat.name]?.optString("etag")?.takeIf { it.isNotEmpty() && File(folder, "dats/${dat.name}.tsv").isFile }

    /** A dat's answer: its table kept ([table] null for a 304, nothing new), the time it was checked. */
    fun heard(dat: Dat, table: Map<String, String>?, etag: String?, now: Long = System.currentTimeMillis()) {
        load()
        val entry = dats[dat.name] ?: JSONObject()
        entry.put("checked", now)
        if (table != null) {
            write(File(folder, "dats/${dat.name}.tsv"), table.entries.sortedBy { it.key }.joinToString("") { "${it.key}\t${it.value}\n" })
            tables[dat.name] = table
            entry.put("changed", now).put("etag", etag.orEmpty()).put("count", table.size)
        }
        dats[dat.name] = entry
        dirty = true
    }

    private fun table(name: String): Map<String, String> = tables.getOrPut(name) {
        runCatching {
            File(folder, "dats/$name.tsv").readLines().mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null else line.substring(0, tab) to line.substring(tab + 1)
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    /** The tables leave memory once every name is in. */
    fun rest() {
        tables.clear()
    }

    private fun write(target: File, text: String) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        part.writeText(text)
        if (!part.renameTo(target)) {
            target.delete()
            part.renameTo(target)
        }
    }
}
