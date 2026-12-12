package com.vesper.tv.games

import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * A .zip or .7z opened into a console's folder of Juegos (a game sent from the phone, phone/PhoneServer.kt): the
 * household's own PS1 games come as .7z (12 December 2026), which no core reads, and a disc's .cue and .bin play only
 * loose. What it holds goes into a folder named after the archive, or beside the console's other games when it holds one
 * file alone; one folder that holds everything is not repeated. Nothing goes outside it: a name with "..", a drive or a
 * leading slash is left out, as are hidden files and macOS' __MACOSX. It is written in a dot-folder first, which Juegos
 * never reads, and named at the end, so Juegos never meets half a game. Pure but for the files (UnpackTest).
 */
object Unpack {
    /**
     * What a 7z's decoder may take for its dictionary, in KB, at most: 7-Zip's Normal takes 16 MB, its Ultra 64 MB, its
     * largest by hand far more. Never more than a third of what Android gives Vesper ([memoryFor]): the TV's other threads
     * allocate meanwhile.
     */
    const val MEMORY_KB = 256 * 1024

    /** The decoder's limit, in KB, for a heap of [maxMemory] bytes (Runtime.maxMemory). */
    internal fun memoryFor(maxMemory: Long): Int = minOf(MEMORY_KB.toLong(), maxMemory / 1024 / 3).toInt()

    sealed interface Result {
        /** Opened: the folder, or the one file, it left in the console's folder. */
        data class Done(val made: File) : Result

        /**
         * Why not, a word for the phone's page: "broken" (not an archive this reads, or one with a password), "room" (it
         * holds more than the room), "memory" (a 7z whose dictionary is larger than [MEMORY_KB]), "empty".
         */
        data class Failed(val why: String) : Result
    }

    /** Whether a file is an archive this opens, by its name. */
    fun archive(name: String): Boolean = Names.extension(name).let { it == ".zip" || it == ".7z" }

    /** Opens [archive] (sent as [name]) into [into], writing [room] bytes at most. */
    fun open(archive: File, name: String, into: File, room: Long,
             memoryKb: Int = memoryFor(Runtime.getRuntime().maxMemory())): Result {
        val work = File(into, ".unpacking-" + System.nanoTime())
        try {
            if (!work.mkdirs()) return Result.Failed("broken")
            val written = when (Names.extension(name)) {
                ".zip" -> zip(archive, work, room)
                ".7z" -> sevenZ(archive, work, room, memoryKb)
                else -> return Result.Failed("broken")
            }
            if (written.isEmpty()) return Result.Failed("empty")
            return Result.Done(place(work, written, into, name))
        } catch (e: TooLarge) {
            return Result.Failed("room")
        } catch (e: MemoryLimitException) {
            return Result.Failed("memory")
        } catch (e: OutOfMemoryError) {
            return Result.Failed("memory")
        } catch (e: Exception) {
            // Broken: an IOException mostly, but a malformed header can throw others (a size that overflows, an index)
            return Result.Failed("broken")
        } finally {
            work.deleteRecursively()
        }
    }

    /** Whether [made] (a file, or a folder down three levels) holds a file [takes] says is a game. */
    fun holds(made: File, takes: (String) -> Boolean): Boolean =
        if (made.isFile) takes(made.name) else made.walkTopDown().maxDepth(3).any { it.isFile && takes(it.name) }

    /**
     * An entry's name as a path inside the folder ("Juego/Juego.cue"), or null: hidden files and macOS' leftovers, and
     * anything that would leave the folder (a "..", a drive, a leading slash).
     */
    internal fun safePath(name: String): String? {
        val slashed = name.replace('\\', '/')
        if (slashed.startsWith("/") || DRIVE.containsMatchIn(slashed)) return null
        val parts = slashed.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." || it.startsWith(".") } || parts.first() == "__MACOSX") return null
        val cleaned = parts.map { part -> part.filter { it >= ' ' && it !in FORBIDDEN }.trim() }
        if (cleaned.any { it.isEmpty() }) return null
        return cleaned.joinToString("/")
    }

    private val DRIVE = Regex("^[A-Za-z]:")
    private const val FORBIDDEN = "<>:\"|?*"

    /**
     * A zip's files under [work], their paths in order; names in UTF-8, else in the old DOS code page of Windows' zips (a
     * name that is not UTF-8 makes the JDK's ZipFile turn the whole zip down, its CEN "bad entry name"). A zip broken
     * otherwise fails the second time too.
     */
    private fun zip(archive: File, work: File, room: Long): List<String> {
        fun again(): List<String> {
            work.listFiles()?.forEach { it.deleteRecursively() }
            return zip(archive, work, room, DOS)
        }
        return try {
            zip(archive, work, room, Charsets.UTF_8)
        } catch (badName: ZipException) {
            again()
        } catch (badName: IllegalArgumentException) {
            again()
        }
    }

    /** Windows' zips' code page, where Android has it; Latin-1, which reads every byte too, where not. */
    private val DOS: Charset by lazy { runCatching { Charset.forName("IBM437") }.getOrDefault(Charsets.ISO_8859_1) }

    private fun zip(archive: File, work: File, room: Long, charset: Charset): List<String> {
        val written = mutableListOf<String>()
        var total = 0L
        ZipFile(archive, charset).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory) continue
                val path = safePath(entry.name) ?: continue
                zip.getInputStream(entry).use { input -> total = write(input, File(work, path), total, room) }
                written += path
            }
        }
        return written
    }

    /** A 7z's files under [work], read in order (a solid archive is decoded once, start to end). */
    private fun sevenZ(archive: File, work: File, room: Long, memoryKb: Int): List<String> {
        val written = mutableListOf<String>()
        var total = 0L
        // KiB: Commons Compress 1.28's setMaxMemoryLimitKb takes 1024 times less (4096 gave a limit of 4 KiB)
        SevenZFile.builder().setFile(archive).setMaxMemoryLimitKiB(memoryKb).get().use { seven ->
            val current = object : InputStream() {
                override fun read(): Int = seven.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = seven.read(b, off, len)
            }
            while (true) {
                val entry = seven.nextEntry ?: break
                if (entry.isDirectory || !entry.hasStream()) continue
                val path = safePath(entry.name) ?: continue
                total = write(current, File(work, path), total, room)
                written += path
            }
        }
        return written
    }

    private fun write(input: InputStream, target: File, before: Long, room: Long): Long {
        target.parentFile?.mkdirs()
        var total = before
        val buffer = ByteArray(256 * 1024)
        target.outputStream().use { out ->
            while (true) {
                val got = input.read(buffer)
                if (got < 0) break
                total += got
                if (total > room) throw TooLarge()
                out.write(buffer, 0, got)
            }
        }
        return total
    }

    /** The files written under [work] moved to their place in [into]: one alone beside the others, more in a folder. */
    private fun place(work: File, written: List<String>, into: File, name: String): File {
        val tops = written.map { it.substringBefore('/') }.toSet()
        // One folder that holds everything: what it holds, not the folder again
        val inner = tops.size == 1 && written.all { '/' in it }
        val root = if (inner) File(work, tops.first()) else work
        val files = if (inner) written.map { it.substringAfter('/') } else written
        val target = if (files.size == 1 && '/' !in files[0]) {
            free(File(into, File(files[0]).name)).also { if (!File(root, files[0]).renameTo(it)) throw IOException("rename") }
        } else {
            free(File(into, name.substringBeforeLast('.').trim().ifEmpty { "Juego" })).also {
                if (!root.renameTo(it)) throw IOException("rename")
            }
        }
        return target
    }

    /** A name not taken in its folder: "Juego", else "Juego (2)", "Juego (3)"... (an extension kept after it). */
    internal fun free(target: File): File {
        if (!target.exists()) return target
        val dot = if (target.isDirectory || '.' !in target.name) target.name.length else target.name.lastIndexOf('.').coerceAtLeast(1)
        val stem = target.name.substring(0, dot)
        val ext = target.name.substring(dot)
        return (2..999).asSequence().map { File(target.parentFile, "$stem ($it)$ext") }.firstOrNull { !it.exists() }
            ?: File(target.parentFile, "$stem (${System.nanoTime()})$ext")
    }

    private class TooLarge : IOException("larger than the room")
}
