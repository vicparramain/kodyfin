package com.vesper.tv.games

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Deleting a game from Juegos (Kodyfin's kodyfin.gamedelete; Kodyfin's retro study, Deleting a game): every file of it and
 * nothing else.
 *
 * A game is its entry of the library ([Game]): its file and its other versions (another region, a revision), each of
 * which may be more than one file:
 * - a cue sheet (.cue, .gdi, .ccd) with the tracks it names beside it, and a .bin, .img, .iso or .sub of its name;
 * - an .m3u with the discs it lists, each with its own tracks;
 * - a game whose main file names its folder (ScummVM's .scummvm, Quake's pak0.pak): that folder, whole, when no other
 *   game lives in it;
 * - any other file alone (a ROM, a zip, an engine's .wad).
 * A version's folder left empty goes too; a system's folder never does.
 *
 * Only what lies inside Juegos' own systems' folders is ever deleted (real paths, links followed: a sheet naming
 * ../../somewhere is ignored), and a game Vesper lists where it was dropped, at Juegos' top level, as its file alone;
 * never Juegos' own data (.vesper, Kodyfin's .kodyfin) nor another game's file. Copies of a deleted file waiting where
 * Kodyfin's intake looks (Juegos' top level and its folders that are no system's, Download: the same name and the same
 * size) go too, or the intake would bring the game back. Its saves (Juegos/.vesper/saves) stay unless asked, so a game
 * added again goes on where it was left.
 */
object GameDelete {
    /** Kodyfin's main files that stand for their folder (Quake's pak0.pak), and the folders a game's own lies under. */
    private val GENERIC = setOf("pak0")
    private val GENERIC_FOLDERS = setOf("id1", "data", "game")
    private val SHEETS = setOf(".cue", ".gdi", ".ccd", ".m3u")
    /** What a sheet stands for beside it when it has its name, named in it or not (Scan.hiddenBySheets). */
    private val IMAGES = setOf(".bin", ".img", ".iso", ".sub")

    /** Where the intake looks (Kodyfin's kodyfin.games.inboxes): a folder, read this many folders down. */
    data class Inbox(val folder: File, val depth: Int)

    /**
     * What deleting a game takes: its [files], the [folders] that are wholly its, the copies of its files waiting for
     * the intake ([leftovers]) and what the first two free ([size], bytes).
     */
    data class Plan(val files: List<File>, val folders: List<File>, val leftovers: List<File>, val size: Long)

    /** What a deletion freed (bytes) and what it could not delete. */
    data class Outcome(val freed: Long, val failed: List<File>)

    /** Juegos' top level (its folders that are no system's), and Download, each two folders down. */
    fun inboxes(root: File, download: File?): List<Inbox> =
        listOfNotNull(Inbox(root, 2), download?.let { Inbox(it, 2) })

    // ----- where a path lies -----------------------------------------------------------------------------

    /** A file's real path, links followed, or null when it cannot be told. */
    private fun real(file: File): Path? = try {
        file.canonicalFile.toPath()
    } catch (failed: IOException) {
        null
    } catch (failed: SecurityException) {
        null
    }

    /** A path as two of them are compared: real, and in one case (Android's shared storage takes names in any). */
    internal fun keyOf(file: File): String = (real(file)?.toString() ?: file.absolutePath).lowercase(Locale.ROOT)

    private fun keyInside(folder: String, path: String) = path.startsWith(folder + File.separator)

    /** Whether [path] lies inside [folder] (links followed), not [folder] itself. */
    fun inside(folder: File, path: File): Boolean {
        val outer = real(folder) ?: return false
        val inner = real(path) ?: return false
        return inner != outer && inner.startsWith(outer)
    }

    /**
     * The system's folder of Juegos [path] lies in (its first folder under [root], a system's), or null: never the root
     * itself, Juegos' own data (.vesper, .kodyfin) nor a folder that is no system's.
     */
    fun systemFolder(root: File, path: File): File? {
        val base = real(root) ?: return null
        val target = real(path) ?: return null
        if (target == base || !target.startsWith(base)) return null
        val first = base.relativize(target).getName(0).toString()
        if (first.startsWith(".") || Systems.ofFolder(first) == null) return null
        val folder = File(root, first)
        return if (inside(folder, path)) folder else null
    }

    /** Whether [path] is a game Vesper lists where it was dropped, at Juegos' top level: its file, which says its system. */
    fun looseGame(root: File, path: File): Boolean {
        val base = real(root) ?: return false
        val target = real(path) ?: return false
        if (target.parent != base) return false
        val name = target.fileName.toString()
        if (name.startsWith(".") || name.lowercase().endsWith(".part") || Scan.isBios(name)) return false
        val file = target.toFile()
        return file.isFile && Scan.looseSystem(file) != null
    }

    // ----- a game's files --------------------------------------------------------------------------------

    /** Each path of a game: the version that stands for it, then its others. */
    fun pathsOf(game: Game): List<String> =
        (listOf(game.path) + game.versions.map { it.path }).filter { it.isNotEmpty() }.distinct()

    /**
     * The folder a game's main file stands for (ScummVM/<game>/x.scummvm, Quake/<game>/id1/pak0.pak), strictly inside its
     * system's folder [base], or null.
     */
    private fun gameFolder(path: File, base: File): File? {
        var folder = path.absoluteFile.parentFile ?: return null
        while (folder.name.lowercase() in GENERIC_FOLDERS) {
            val up = folder.parentFile ?: break
            if (!inside(base, up)) break
            folder = up
        }
        return if (inside(base, folder)) folder else null
    }

    /** The files a sheet names (and, for an .m3u, its discs' own), existing, inside [base]. */
    private fun sheetMembers(sheet: File, base: File, seen: MutableSet<String>): List<File> {
        val found = ArrayList<File>()
        val folder = sheet.absoluteFile.parentFile ?: return found
        for (name in Scan.sheetFiles(sheet)) {
            val member = File(folder, name).normalize()
            val key = keyOf(member)
            if (key in seen || !member.isFile || !inside(base, member)) continue
            seen += key
            found += member
            if (Names.extension(member.name) in SHEETS) found += sheetMembers(member, base, seen)
        }
        return found
    }

    /**
     * The files and folders of one version of a game; nothing for a path outside Juegos' systems' folders (but a game at
     * Juegos' top level, its file alone). [others]: every other game's files ([keyOf]), never part of this one.
     */
    fun versionFiles(root: File, path: File, others: Set<String> = emptySet()): Pair<List<File>, List<File>> {
        val base = systemFolder(root, path)
            ?: return (if (looseGame(root, path) && keyOf(path) !in others) listOf(path) else emptyList<File>()) to emptyList()
        if (!path.exists()) return emptyList<File>() to emptyList()
        val name = path.name
        if (Names.extension(name) == ".scummvm" || Names.stem(name).lowercase() in GENERIC) {
            val folder = gameFolder(path, base)
            if (folder != null) {
                val inFolder = keyOf(folder)
                if (others.none { keyInside(inFolder, it) }) return emptyList<File>() to listOf(folder)
            }
        }
        val files = mutableListOf(path)
        val own = keyOf(path)
        val seen = hashSetOf(own)
        if (Names.extension(name) in SHEETS) {
            files += sheetMembers(path, base, seen)
            // A sheet stands for an image of its own name beside it, named or not (Scan.hiddenBySheets)
            val stem = Names.stem(name).lowercase()
            val beside = path.absoluteFile.parentFile?.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
            for (candidate in beside) {
                if (Names.extension(candidate.name) !in IMAGES || Names.stem(candidate.name).lowercase() != stem) continue
                val key = keyOf(candidate)
                if (key in seen || !candidate.isFile) continue
                seen += key
                files += candidate
            }
        }
        return files.filter { file -> keyOf(file).let { it == own || it !in others } } to emptyList()
    }

    /** A file's size, or a folder's files' together (links not followed); 0 when it cannot be read. */
    fun sizeOf(file: File): Long {
        val path = file.toPath()
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return if (file.isFile) file.length() else 0L
        return file.listFiles()?.sumOf { sizeOf(it) } ?: 0L
    }

    /**
     * The files of an inbox, by folder (Kodyfin's _candidates): at Juegos' top level, its folders that are no system's
     * (and none of ours); elsewhere the folder and its folders up to [Inbox.depth]. Dot-files and files still arriving
     * (.part) are left out, and no link to a folder is followed.
     */
    private fun candidates(folder: File, depth: Int, top: Boolean, level: Int = 0, visit: (File, List<String>) -> Unit) {
        val entries = folder.listFiles() ?: return
        visit(folder, entries.filter { it.isFile && !it.name.startsWith(".") && !it.name.lowercase().endsWith(".part") }
            .map { it.name }.sortedBy { it.lowercase() })
        if (level + 1 > depth) return
        for (sub in entries.sortedBy { it.name.lowercase() }) {
            if (sub.name.startsWith(".") || !Files.isDirectory(sub.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
            if (top && level == 0 && Systems.ofFolder(sub.name) != null) continue // a system's folder is the library
            candidates(sub, depth, top, level + 1, visit)
        }
    }

    /**
     * Copies of deleted files waiting where the intake looks ([inboxes]): the same name and the same size. [keep]: every
     * other game's files ([keyOf]), never one of them.
     */
    fun leftovers(root: File, files: List<File>, boxes: List<Inbox>, keep: Set<String> = emptySet()): List<File> {
        val wanted = HashMap<String, MutableSet<Long>>()
        for (file in files) {
            if (file.isFile) wanted.getOrPut(file.name.lowercase()) { HashSet() } += file.length()
        }
        if (wanted.isEmpty()) return emptyList()
        val deleted = files.map(::keyOf).toSet()
        val rootKey = keyOf(root)
        val found = ArrayList<File>()
        val seen = HashSet<String>()
        for (box in boxes) {
            if (!box.folder.isDirectory) continue
            candidates(box.folder, box.depth, keyOf(box.folder) == rootKey) { folder, names ->
                for (name in names) {
                    val sizes = wanted[name.lowercase()] ?: continue
                    val path = File(folder, name)
                    val key = keyOf(path)
                    if (key in deleted || key in keep || key in seen) continue
                    if (path.length() in sizes) {
                        seen += key
                        found += path
                    }
                }
            }
        }
        return found
    }

    /**
     * What deleting [game] takes ([Plan]). [games]: every game of the library, so that no other game's file or folder is
     * ever in it; [boxes]: where to look for copies waiting for the intake.
     */
    fun plan(root: File, game: Game, games: List<Game> = emptyList(), boxes: List<Inbox> = emptyList()): Plan {
        val mine = pathsOf(game)
        val mineKeys = mine.map { keyOf(File(it)) }.toSet()
        // Only a game of its system's folders, or one at Juegos' top level, can share a file or a folder with it
        val top = root.path
        val near = games.filter { other ->
            other.key != game.key && (other.system == game.system || pathsOf(other).any { File(it).parent == top })
        }
        val others = near.flatMap(::pathsOf).map { keyOf(File(it)) }.filter { it !in mineKeys }.toSet()
        val files = ArrayList<File>()
        val folders = ArrayList<File>()
        val fileKeys = HashSet<String>()
        val folderKeys = HashSet<String>()
        for (path in mine) {
            val (version, whole) = versionFiles(root, File(path), others)
            for (file in version) if (fileKeys.add(keyOf(file))) files += file
            for (folder in whole) if (folderKeys.add(keyOf(folder))) folders += folder
        }
        // A file in a folder that goes whole goes with it
        if (folders.isNotEmpty()) files.removeAll { file -> folderKeys.any { keyInside(it, keyOf(file)) } }
        val copies = leftovers(root, files, boxes, others)
        return Plan(files, folders, copies, (files + folders).sumOf { sizeOf(it) })
    }

    /** Whether [file] lies where the intake looks: inside an inbox, within its depth, in no dot-folder nor system's folder. */
    private fun inInbox(root: File, boxes: List<Inbox>, file: File): Boolean {
        val target = real(file) ?: return false
        val rootPath = real(root)
        return boxes.any { box ->
            val base = real(box.folder) ?: return@any false
            if (target == base || !target.startsWith(base)) return@any false
            val parts = base.relativize(target).map { it.toString() }
            if (parts.size > box.depth + 1 || parts.any { it.startsWith(".") }) return@any false
            !(base == rootPath && parts.size > 1 && Systems.ofFolder(parts[0]) != null)
        }
    }

    /** Deletes a file, or a link as itself; true once it is gone. */
    private fun remove(file: File): Boolean = try {
        Files.deleteIfExists(file.toPath())
        true
    } catch (failed: IOException) {
        false
    } catch (failed: SecurityException) {
        false
    }

    /** Deletes a folder and everything in it, never following a link out of it; true once it is gone. */
    private fun removeTree(file: File): Boolean {
        val path = file.toPath()
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) file.listFiles()?.forEach { removeTree(it) }
        return remove(file)
    }

    /**
     * Deletes what a plan holds, each path checked again first (a plan made by hand with a path outside is refused);
     * then the folders a version leaves empty, up to its system's folder (never that one). Copies for the intake are
     * deleted only where the intake looks ([boxes]) and are not counted as freed.
     */
    fun apply(root: File, plan: Plan, boxes: List<Inbox> = emptyList()): Outcome {
        var freed = 0L
        val failed = ArrayList<File>()
        val parents = LinkedHashSet<File>()
        for (file in plan.files) {
            if (systemFolder(root, file) == null && !looseGame(root, file)) {
                failed += file
                continue
            }
            if (!file.exists()) continue
            val size = sizeOf(file)
            if (remove(file)) {
                freed += size
                file.absoluteFile.parentFile?.let { parents += it }
            } else {
                failed += file
            }
        }
        for (file in plan.leftovers) {
            if (!file.isFile || !inInbox(root, boxes, file)) continue
            if (!remove(file)) failed += file
        }
        for (folder in plan.folders) {
            val base = systemFolder(root, folder)
            if (base == null || !inside(base, folder)) {
                failed += folder
                continue
            }
            val size = sizeOf(folder)
            if (removeTree(folder)) {
                freed += size
                folder.absoluteFile.parentFile?.let { parents += it }
            } else {
                failed += folder
            }
        }
        for (folder in parents.sortedByDescending { it.path.length }) {
            val base = systemFolder(root, folder) ?: continue
            var current: File? = folder
            while (current != null && inside(base, current)) {
                if (current.list()?.isEmpty() != true || !remove(current)) break
                current = current.parentFile
            }
        }
        return Outcome(freed, failed)
    }

    // ----- its saves -------------------------------------------------------------------------------------

    /** Where Vesper keeps the saves of every game (Saves): Juegos/.vesper/saves. */
    private fun savesRoot(root: File) = File(root, "${Saves.FOLDER}/saves")

    /**
     * A game's saves' folders (Saves.folder, one per version's file name), those that hold anything; never one another
     * game of [games] keeps its own in.
     */
    fun saveFolders(root: File, game: Game, games: List<Game>): List<File> {
        val theirs = games.filter { it.key != game.key }.flatMap { other -> pathsOf(other).map { Saves.keyOf(other.system, it) } }.toSet()
        val saves = savesRoot(root)
        return pathsOf(game).map { Saves.keyOf(game.system, it) }.distinct().filter { it !in theirs }
            .map { Saves.folder(root, it) }
            .filter { it.isDirectory && inside(saves, it) && it.list()?.isNotEmpty() == true }
    }

    /** Deletes a game's saves' folders ([saveFolders]), each checked again; their system's folder goes once empty. */
    fun deleteSaves(root: File, folders: List<File>): Outcome {
        val saves = savesRoot(root)
        var freed = 0L
        val failed = ArrayList<File>()
        for (folder in folders) {
            if (!inside(saves, folder)) {
                failed += folder
                continue
            }
            val size = sizeOf(folder)
            if (removeTree(folder)) freed += size else failed += folder
            folder.absoluteFile.parentFile?.takeIf { inside(saves, it) && it.list()?.isEmpty() == true }?.let { remove(it) }
        }
        return Outcome(freed, failed)
    }

    // ----- as the household reads it ----------------------------------------------------------------------

    /** A size as the household reads it: 0,3 MB, 48 MB, 1,2 GB ([locale]'s decimal mark). */
    fun sizeText(total: Long, locale: Locale = Locale.getDefault()): String {
        val mark = DecimalFormatSymbols.getInstance(locale).decimalSeparator
        val megabytes = total / 1_000_000.0
        if (megabytes >= 1000) return String.format(Locale.ROOT, "%.1f GB", megabytes / 1000).replace('.', mark)
        if (megabytes >= 10) return "${megabytes.roundToLong()} MB"
        val shown = if (total > 0) maxOf(megabytes, 0.1) else 0.0
        return String.format(Locale.ROOT, "%.1f MB", shown).replace('.', mark)
    }
}
