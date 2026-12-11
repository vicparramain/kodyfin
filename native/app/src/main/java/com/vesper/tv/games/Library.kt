package com.vesper.tv.games

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/** A version of a game: its file and what tells it from the game's other versions ("Europe", "USA, Rev 1"). */
data class Version(val path: String, val label: String)

/**
 * One game of Juegos as its rows list it (Kodyfin's kodyfin.games.Game): its [key] (its system and title,
 * which its versions share), the [path] of the version that stands for it (Spain's or Europe's first) and its
 * others ([versions], empty when it has one), when its newest file came ([added], ms), the dump's own name
 * its fingerprint found ([name], from the [dat]), and a free game's [licence] and [author] (Kodyfin's
 * titles.json, which Kodyfin's tools/tvnight.py wrote beside them).
 */
data class Game(
    val key: String,
    val system: String,
    val title: String,
    val path: String,
    val versions: List<Version> = emptyList(),
    val added: Long = 0,
    val name: String = "",
    val dat: String = "",
    val licence: String = "",
    val author: String = "",
) {
    /** Where the version that stands for it keeps its saves (Saves): its system and its file's name. */
    val saveKey: String get() = Saves.keyOf(system, path)
}

/** Juegos as last read: its games by system then title, and the games of systems it does not list, counted. */
data class Library(val games: List<Game>, val hidden: Map<String, Int> = emptyMap(), val made: Long = 0) {
    /** Juegos without a game deleted from it (GameDelete): its index forgets it at once. */
    fun without(key: String): Library = copy(games = games.filter { it.key != key })

    fun toJson(): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("made", made)
        .put("games", JSONArray().apply { games.forEach { put(gameJson(it)) } })
        .put("hidden", JSONObject().apply { hidden.forEach { (key, count) -> put(key, count) } })

    companion object {
        const val VERSION = 1

        private fun gameJson(game: Game) = JSONObject()
            .put("key", game.key).put("system", game.system).put("title", game.title).put("path", game.path)
            .put("versions", JSONArray().apply { game.versions.forEach { put(JSONArray().put(it.path).put(it.label)) } })
            .put("added", game.added).put("name", game.name).put("dat", game.dat)
            .put("licence", game.licence).put("author", game.author)

        fun fromJson(json: JSONObject): Library? {
            if (json.optInt("version") != VERSION) return null
            val games = json.optJSONArray("games") ?: return null
            val list = (0 until games.length()).mapNotNull { index ->
                val entry = games.optJSONObject(index) ?: return@mapNotNull null
                val versions = entry.optJSONArray("versions")
                Game(entry.optString("key"), entry.optString("system"), entry.optString("title"), entry.optString("path"),
                    (0 until (versions?.length() ?: 0)).mapNotNull { at ->
                        versions?.optJSONArray(at)?.let { Version(it.optString(0), it.optString(1)) }
                    },
                    entry.optLong("added"), entry.optString("name"), entry.optString("dat"), entry.optString("licence"),
                    entry.optString("author"))
            }.filter { it.key.isNotEmpty() && it.path.isNotEmpty() && Systems.BY_KEY[it.system]?.status == Status.PLAYS }
            val hidden = json.optJSONObject("hidden")
            return Library(list, hidden?.keys()?.asSequence()?.associateWith { hidden.optInt(it) } ?: emptyMap(), json.optLong("made"))
        }
    }
}

/** A free game's title, licence and author, as Kodyfin's titles.json keeps them by file name. */
data class FreeTitle(val title: String, val licence: String, val author: String)

/**
 * Reading Juegos (Kodyfin's kodyfin.games.library): a folder per system, named as people say them, each read
 * three folders deep; and its top level, where a game whose extension, or a zip's one game, says its system is
 * listed where it is (Vesper never moves a file). Dot-folders (Kodyfin's .kodyfin, Vesper's .vesper) and files
 * still arriving (.part) are left out; a cue sheet or playlist stands for the tracks and discs it names.
 */
object Scan {
    /** Juegos' own folder: Kodyfin's free games' titles (titles.json) live here. */
    const val KODYFIN_META = ".kodyfin"
    private const val DEPTH = 3
    private val SHEETS = listOf(".cue", ".gdi", ".ccd", ".m3u")
    private val NOT_GAMES = listOf(".txt", ".nfo", ".diz", ".url", ".htm", ".html", ".pdf", ".jpg", ".jpeg", ".png", ".gif",
        ".sfv", ".md5", ".sha1", ".xml", ".dat", ".ini", ".cfg", ".srm", ".sav", ".state", ".log", ".doc", ".rtf")
    val BIOS_FILES = setOf("scph1001.bin", "scph5500.bin", "scph5501.bin", "scph5502.bin", "scph7001.bin", "scph101.bin",
        "lynxboot.img", "disksys.rom", "syscard1.pce", "syscard2.pce", "syscard3.pce", "gexpress.pce", "bios_cd_e.bin",
        "bios_cd_u.bin", "bios_cd_j.bin", "gba_bios.bin", "gb_bios.bin", "gbc_bios.bin", "bios7.bin", "bios9.bin",
        "firmware.bin", "dc_boot.bin", "dc_flash.bin", "sega_101.bin", "mpr-17933.bin", "msx.rom", "msx2.rom", "msx2ext.rom",
        "msx2p.rom", "msx2pext.rom", "disk.rom", "kick13.rom", "kick20.rom", "kick31.rom", "kick34005.a500",
        "kick40068.a1200", "7800 bios (u).rom", "neogeo.zip", "pgm.zip", "skns.zip", "decocass.zip", "stvbios.zip",
        "naomi.zip", "awbios.zip", "cpzn1.zip", "cpzn2.zip", "qsound.zip", "isgsm.zip", "nmk004.zip", "ym2608.zip",
        "neocdz.zip", "panafz10.bin", "bios.min")

    /**
     * Juegos' games under [root]: one per game, its versions grouped by their title (Spain's or Europe's
     * standing for it), by system then title; and the count of games sorted into a folder no row lists.
     * [named] is each file's dump name and dat by its path (Fingerprints), [free] Kodyfin's titles.json, [arcade]
     * the arcade sets' table (lazily: read only when an arcade folder is there).
     */
    fun library(root: File, named: Map<String, Pair<String, String>> = emptyMap(), free: Map<String, FreeTitle> = emptyMap(),
                arcade: () -> Map<String, ArcadeSet> = { emptyMap() }, now: Long = System.currentTimeMillis()): Library {
        val groups = LinkedHashMap<String, MutableList<Candidate>>()
        val hidden = HashMap<String, Int>()
        var sets: Map<String, ArcadeSet>? = null
        fun add(system: GameSystem, file: File) {
            val name = file.name
            val found = named[file.path]
            val known = free[name]
            val key: String
            val title: String
            val label: String
            val order: Preference
            var status = system.status
            if (system.key == "arcade") {
                val table = sets ?: arcade().also { sets = it }
                val set = table[Names.stem(name).lowercase()]
                // A BIOS set is no game; a game that needs one waits with the BIOS systems
                if (set?.isBios == true) return
                if (!set?.needs.isNullOrEmpty()) status = Status.BIOS
                title = known?.title ?: set?.title ?: Names.titleOf(name)
                key = "arcade:set:" + (set?.parent?.ifEmpty { null } ?: set?.name ?: Systems.fold(title))
                label = set?.label ?: Names.variantLabel(name)
                order = Names.preference("($label)")
            } else {
                val official = found?.first.orEmpty()
                // Its tags as the database names them, its file's otherwise
                val tagged = if (official.isNotEmpty()) official + Names.extension(name) else name
                // Accents given back (Pokémon: Edición Verde Hoja) change no key: fold leaves them out
                title = known?.title ?: Names.accented((if (official.isNotEmpty()) Names.clean(official) else "")
                    .ifEmpty { Names.titleOf(name) }, tagged)
                key = system.key + ":" + Systems.fold(title)
                label = Names.variantLabel(tagged)
                order = Names.preference(tagged)
            }
            if (status != Status.PLAYS) {
                hidden[system.key] = (hidden[system.key] ?: 0) + 1
                return
            }
            groups.getOrPut(key) { mutableListOf() } += Candidate(system, file, title, label, order, found, known)
        }
        val tops = root.listFiles()?.sortedBy { it.name.lowercase() } ?: emptyList()
        for (top in tops) {
            if (top.name.startsWith(".")) continue
            if (top.isDirectory) {
                val system = Systems.ofFolder(top.name) ?: continue
                walk(top, 0) { folder, files ->
                    val skip = hiddenBySheets(folder, files.map { it.name })
                    for (file in files.sortedBy { it.name.lowercase() }) {
                        if (file.name in skip || !takes(system, file.name) || isBios(file.name)) continue
                        add(system, file)
                    }
                }
            } else if (top.isFile && !top.name.lowercase().endsWith(".part") && !isBios(top.name)) {
                // A file dropped at the top: listed where it is when it says its system itself
                looseSystem(top)?.let { add(it, top) }
            }
        }
        val games = groups.map { (key, versions) ->
            val sorted = versions.sortedWith(compareBy({ it.order }, { it.file.name.lowercase() }))
            val first = sorted.first()
            Game(key, first.system.key, first.title, first.file.path,
                if (sorted.size > 1) sorted.map { Version(it.file.path, it.label) } else emptyList(),
                sorted.maxOf { it.file.lastModified() }, first.named?.first.orEmpty(), first.named?.second.orEmpty(),
                first.free?.licence.orEmpty(), first.free?.author.orEmpty())
        }.sortedWith(compareBy({ Systems.order(it.system) }, { Systems.fold(it.title) }))
        return Library(games, hidden, now)
    }

    private class Candidate(val system: GameSystem, val file: File, val title: String, val label: String,
                            val order: Preference, val named: Pair<String, String>?, val free: FreeTitle?)

    /** Each folder from [folder] down to [DEPTH], its files (dot-files and .part aside), dot-folders left out. */
    private fun walk(folder: File, level: Int, visit: (File, List<File>) -> Unit) {
        val entries = folder.listFiles() ?: return
        visit(folder, entries.filter { it.isFile && !it.name.startsWith(".") && !it.name.lowercase().endsWith(".part") })
        if (level >= DEPTH) return
        entries.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
            .forEach { walk(it, level + 1, visit) }
    }

    /** Whether a file in a system's folder is one of its games, by its extension. */
    fun takes(system: GameSystem, name: String): Boolean {
        val ext = Names.extension(name)
        return ext in system.extensions || ext in system.folderOnly
    }

    fun isBios(name: String): Boolean = name.lowercase() in BIOS_FILES

    /** A loose file's system: its extension when only one system takes it, a zip's when its one game's does. */
    fun looseSystem(file: File): GameSystem? {
        val ext = Names.extension(file.name)
        if (ext == ".zip") return zipGame(file)?.let { Systems.UNIQUE[Names.extension(it)] }
        return Systems.UNIQUE[ext]
    }

    /**
     * The one game a zip holds: its member's name when exactly one file in it is a game (readmes and pictures
     * aside), or one alone has an extension a system takes; null otherwise, or when it cannot be read.
     */
    fun zipGame(file: File): String? = runCatching {
        ZipFile(file).use { zip ->
            val members = zip.entries().asSequence().filter { !it.isDirectory && !it.name.startsWith("__MACOSX/") }
                .map { it.name }.toList()
            gameAmong(members)
        }
    }.getOrNull()

    /** [zipGame]'s choice among a zip's member names. */
    fun gameAmong(members: List<String>): String? {
        var games = members.filter { name -> NOT_GAMES.none { name.lowercase().endsWith(it) } }
        val known = games.filter { Names.extension(it) in Systems.UNIQUE }
        if (known.size == 1) games = known
        return games.singleOrNull()
    }

    /**
     * Of a folder's file names, those a cue sheet or playlist there stands for (its tracks, the discs an .m3u
     * lists), and a .bin, .img or .iso with a sheet's stem.
     */
    fun hiddenBySheets(folder: File, names: List<String>): Set<String> {
        val hidden = HashSet<String>()
        val lowered = names.associateBy { it.lowercase() }
        val stems = HashSet<String>()
        for (name in names) {
            if (Names.extension(name) !in SHEETS) continue
            stems += Names.stem(name).lowercase()
            for (listed in sheetFiles(File(folder, name))) {
                if ('/' !in listed) lowered[listed.lowercase()]?.let { hidden += it }
            }
        }
        for (name in names) {
            if (Names.extension(name) in listOf(".bin", ".img", ".iso", ".sub") && Names.stem(name).lowercase() in stems) hidden += name
        }
        return hidden
    }

    /** The files a .cue, .gdi or .m3u names, as written, in order; empty when it cannot be read. */
    fun sheetFiles(sheet: File): List<String> {
        val lines = runCatching { sheet.readText(Charsets.UTF_8).take(65536).lines() }.getOrElse { return emptyList() }
        val quoted = Regex("\"([^\"]+)\"")
        val names = when (Names.extension(sheet.name)) {
            ".cue" -> lines.map { it.trim() }.filter { it.uppercase().startsWith("FILE ") }.mapNotNull { line ->
                quoted.find(line)?.groupValues?.get(1) ?: line.split(Regex("\\s+")).getOrNull(1)
            }
            ".gdi" -> lines.drop(1).mapNotNull { line ->
                Regex("\"[^\"]+\"|\\S+").findAll(line).map { it.value }.toList().getOrNull(4)?.trim('"')
            }
            ".m3u" -> lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            else -> emptyList()
        }
        return names.map { it.replace('\\', '/') }
    }

    /** Kodyfin's titles.json of the free games (Juegos/.kodyfin/titles.json): by file name. */
    fun freeTitles(root: File): Map<String, FreeTitle> = runCatching {
        val json = JSONObject(File(File(root, KODYFIN_META), "titles.json").readText())
        json.keys().asSequence().mapNotNull { name ->
            val entry = json.optJSONObject(name) ?: return@mapNotNull null
            val title = entry.optString("title")
            if (title.isEmpty()) null else name to FreeTitle(title, entry.optString("licence"), entry.optString("author"))
        }.toMap()
    }.getOrDefault(emptyMap())
}

/**
 * An arcade set of Kodyfin's table (arcade.tsv.gz, native/tools/arcade_dat.py: FinalBurn Neo's arcade DAT and MAME
 * 2003-Plus' metadata): its name, its parent, the BIOS set it [needs] (Neo Geo's), whether it is one
 * ([isBios]), its title and what tells its version.
 */
data class ArcadeSet(val name: String, val parent: String, val needs: String, val isBios: Boolean, val title: String,
                     val label: String)

object ArcadeSets {
    /** The table's lines (name, parent, BIOS set, cores, description) as sets by name. */
    fun parse(lines: Sequence<String>): Map<String, ArcadeSet> {
        val found = HashMap<String, ArcadeSet>()
        for (line in lines) {
            if (line.startsWith("#")) continue
            val parts = line.split('\t', limit = 5)
            if (parts.size < 5) continue
            val (name, parent, needs, cores, description) = parts
            found[name] = ArcadeSet(name, parent, needs, cores.startsWith("b"), Names.clean(description),
                Names.tags(description).joinToString(", ").ifEmpty { name })
        }
        return found
    }

    /**
     * The table shipped in the app's assets (Kodyfin's arcade.tsv.gz), read once when an arcade folder is there. The
     * build packs a .gz asset unpacked, under its name without .gz (the APK compresses it itself): [open] is asked for
     * that name first, then for the gzipped one.
     */
    fun load(open: (String) -> java.io.InputStream): Map<String, ArcadeSet> = runCatching {
        open("games/arcade.tsv").bufferedReader(Charsets.UTF_8).useLines { parse(it) }
    }.recoverCatching {
        java.util.zip.GZIPInputStream(open("games/arcade.tsv.gz")).bufferedReader(Charsets.UTF_8).useLines { parse(it) }
    }.getOrDefault(emptyMap())
}
