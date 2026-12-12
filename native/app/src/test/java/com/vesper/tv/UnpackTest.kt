package com.vesper.tv

import com.vesper.tv.games.Unpack
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Juegos' archives opened on the TV (games/Unpack.kt): a 7z's disc into a folder named after it, its own folder not
 * repeated, one file beside the others, names that would leave the folder or are hidden left out, the room, the decoder's
 * memory, Windows' old zip names, broken and empty archives, and nothing half written left behind. Invented files only.
 */
class UnpackTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun bytes(n: Int, seed: Int = 7) = ByteArray(n) { ((it * 31 + seed) % 251).toByte() }

    /** A 7z of [files] (path to contents), LZMA2 with a dictionary of [dictionary] bytes. */
    private fun sevenZ(name: String, files: List<Pair<String, ByteArray>>, dictionary: Int = 1 shl 20): File {
        val file = File(folder.root, name)
        SevenZOutputFile(file).use { out ->
            out.setContentMethods(listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, dictionary)))
            for ((path, contents) in files) {
                out.putArchiveEntry(SevenZArchiveEntry().apply { this.name = path })
                out.write(contents)
                out.closeArchiveEntry()
            }
        }
        return file
    }

    private fun zip(name: String, files: List<Pair<String, ByteArray>>, charset: Charset = Charsets.UTF_8): File {
        val file = File(folder.root, name)
        ZipOutputStream(file.outputStream(), charset).use { out ->
            for ((path, contents) in files) {
                out.putNextEntry(ZipEntry(path))
                out.write(contents)
                out.closeEntry()
            }
        }
        return file
    }

    private fun console(): File = folder.newFolder("PlayStation")

    private fun made(result: Unpack.Result): File = (result as Unpack.Result.Done).made

    @Test
    fun aSevenZipsDiscGoesIntoAFolderNamedAfterItAndItsOwnFolderIsNotRepeated() {
        val into = console()
        val archive = sevenZ("Juego (Europa).7z", listOf(
            "Juego (Europa)/Juego.cue" to "FILE \"Juego (Track 1).bin\" BINARY".toByteArray(),
            "Juego (Europa)/Juego (Track 1).bin" to bytes(200_000),
            "Juego (Europa)/Juego (Track 2).bin" to bytes(50_000, seed = 3)))
        val made = made(Unpack.open(archive, "Juego (Europa).7z", into, room = Long.MAX_VALUE))
        assertEquals(File(into, "Juego (Europa)"), made)
        assertEquals(setOf("Juego.cue", "Juego (Track 1).bin", "Juego (Track 2).bin"), made.list()!!.toSet())
        assertTrue(File(made, "Juego (Track 1).bin").readBytes().contentEquals(bytes(200_000)))
        assertTrue(Unpack.holds(made) { it.endsWith(".cue") })
        assertFalse(Unpack.holds(made) { it.endsWith(".chd") })
        // The work folder went: Juegos never meets half a game
        assertEquals(listOf("Juego (Europa)"), into.list()!!.toList())
        // The same archive again: kept apart
        assertEquals("Juego (Europa) (2)", made(Unpack.open(archive, "Juego (Europa).7z", into, Long.MAX_VALUE)).name)
    }

    @Test
    fun looseFilesGoInAFolderNamedAfterTheArchiveAndOneFileAloneBesideTheOthers() {
        val into = console()
        val loose = sevenZ("Mi disco.7z", listOf("Disco.cue" to bytes(100), "Disco.bin" to bytes(5_000)))
        assertEquals(File(into, "Mi disco"), made(Unpack.open(loose, "Mi disco.7z", into, Long.MAX_VALUE)))
        assertEquals(setOf("Disco.cue", "Disco.bin"), File(into, "Mi disco").list()!!.toSet())
        // One file alone, even inside a folder: beside the others, under a free name
        File(into, "Juego.chd").writeText("otro")
        val one = zip("Juego.zip", listOf("Carpeta/Juego.chd" to bytes(3_000)))
        val made = made(Unpack.open(one, "Juego.zip", into, Long.MAX_VALUE))
        assertEquals(File(into, "Juego (2).chd"), made)
        assertTrue(made.readBytes().contentEquals(bytes(3_000)))
        assertTrue(Unpack.holds(made) { it.endsWith(".chd") })
    }

    @Test
    fun namesThatWouldLeaveTheFolderOrAreHiddenAreLeftOut() {
        val into = console()
        val archive = sevenZ("Raro.7z", listOf(
            "../fuera.bin" to bytes(10),
            "/raiz.bin" to bytes(10),
            "C:/unidad.bin" to bytes(10),
            ".oculto" to bytes(10),
            "__MACOSX/._Juego.cue" to bytes(10),
            "Juego/.DS_Store" to bytes(10),
            "Juego/Juego.cue" to bytes(10),
            "Juego/Juego.bin" to bytes(10)))
        val made = made(Unpack.open(archive, "Raro.7z", into, Long.MAX_VALUE))
        assertEquals(File(into, "Raro"), made)
        assertEquals(setOf("Juego.cue", "Juego.bin"), made.list()!!.toSet())
        assertEquals(listOf("Raro"), into.list()!!.toList())
        assertFalse(File(folder.root, "fuera.bin").exists())
    }

    @Test
    fun anEntrysPathStaysInsideTheFolder() {
        assertEquals("Juego/Juego.cue", Unpack.safePath("Juego/Juego.cue"))
        assertEquals("Juego/Juego.cue", Unpack.safePath("Juego\\Juego.cue"))
        assertEquals("Juego.cue", Unpack.safePath("./Juego.cue"))
        assertEquals("Juego.cue", Unpack.safePath("Jue<go>.cue"))
        for (outside in listOf("../fuera.bin", "Juego/../../fuera.bin", "/etc/fuera", "\\fuera.bin", "C:/fuera.bin", "c:fuera.bin",
                ".oculto", "Juego/.DS_Store", "__MACOSX/._Juego.cue", "", "/", "Juego/<>/x.bin")) {
            assertNull(outside, Unpack.safePath(outside))
        }
    }

    @Test
    fun anArchiveThatHoldsMoreThanTheRoomLeavesNothing() {
        val into = console()
        val archive = sevenZ("Grande.7z", listOf("Grande/Grande.cue" to bytes(100), "Grande/Grande.bin" to bytes(300_000)))
        assertEquals(Unpack.Result.Failed("room"), Unpack.open(archive, "Grande.7z", into, room = 200_000))
        assertTrue(into.list()!!.isEmpty())
        val zipped = zip("Grande.zip", listOf("Grande.bin" to bytes(300_000)))
        assertEquals(Unpack.Result.Failed("room"), Unpack.open(zipped, "Grande.zip", into, room = 200_000))
        assertTrue(into.list()!!.isEmpty())
    }

    @Test
    fun aSevenZipWhoseDictionaryIsLargerThanTheLimitIsTurnedDown() {
        val into = console()
        // 1 MB of dictionary: a limit of 512 KB never makes its decoder, one of 4 MB does
        val archive = sevenZ("Juego.7z", listOf("Juego.bin" to bytes(10_000)), dictionary = 1 shl 20)
        assertEquals(Unpack.Result.Failed("memory"), Unpack.open(archive, "Juego.7z", into, Long.MAX_VALUE, memoryKb = 512))
        assertTrue(into.list()!!.isEmpty())
        assertEquals(File(into, "Juego.bin"), made(Unpack.open(archive, "Juego.7z", into, Long.MAX_VALUE, memoryKb = 4096)))
        // A third of what Android gives Vesper, 256 MB at most
        assertEquals(64 * 1024, Unpack.memoryFor(192L * 1_048_576))
        assertEquals(Unpack.MEMORY_KB, Unpack.memoryFor(4L * 1_073_741_824))
    }

    @Test
    fun aWindowsZipsOldNamesAreReadToo() {
        val into = console()
        val archive = zip("Año.zip", listOf("Año/Año.cue" to bytes(10), "Año/Año.bin" to bytes(10)), Charset.forName("IBM437"))
        val made = made(Unpack.open(archive, "Año.zip", into, Long.MAX_VALUE))
        assertEquals(File(into, "Año"), made)
        assertEquals(setOf("Año.cue", "Año.bin"), made.list()!!.toSet())
    }

    @Test
    fun whatIsNotAnArchiveOrHoldsNothingSaysSo() {
        val into = console()
        val junk = File(folder.root, "Roto.7z").apply { writeBytes(bytes(5_000)) }
        assertEquals(Unpack.Result.Failed("broken"), Unpack.open(junk, "Roto.7z", into, Long.MAX_VALUE))
        assertEquals(Unpack.Result.Failed("broken"), Unpack.open(junk, "Roto.zip", into, Long.MAX_VALUE))
        assertEquals(Unpack.Result.Failed("broken"), Unpack.open(junk, "Roto.rar", into, Long.MAX_VALUE))
        // A 7z cut short
        val whole = sevenZ("Entero.7z", listOf("Juego.bin" to bytes(50_000)))
        val cut = File(folder.root, "Cortado.7z").apply { writeBytes(whole.readBytes().copyOf(whole.length().toInt() / 2)) }
        assertEquals(Unpack.Result.Failed("broken"), Unpack.open(cut, "Cortado.7z", into, Long.MAX_VALUE))
        // Hidden files alone, or folders alone
        assertEquals(Unpack.Result.Failed("empty"),
            Unpack.open(sevenZ("Oculto.7z", listOf(".oculto" to bytes(5))), "Oculto.7z", into, Long.MAX_VALUE))
        assertEquals(Unpack.Result.Failed("empty"),
            Unpack.open(zip("Mac.zip", listOf("__MACOSX/._x" to bytes(5), "Carpeta/" to ByteArray(0))), "Mac.zip", into, Long.MAX_VALUE))
        assertTrue(into.list()!!.isEmpty())
        assertTrue(Unpack.archive("Juego.7Z") && Unpack.archive("Juego.zip") && !Unpack.archive("Juego.rar"))
    }

    @Test
    fun aFreeNameIsFoundForAFolderAndForAFile() {
        val into = console()
        File(into, "Juego").mkdirs()
        File(into, "Juego (2)").mkdirs()
        assertEquals("Juego (3)", Unpack.free(File(into, "Juego")).name)
        File(into, "Juego.chd").writeText("")
        assertEquals("Juego (2).chd", Unpack.free(File(into, "Juego.chd")).name)
        assertEquals("Nuevo", Unpack.free(File(into, "Nuevo")).name)
        File(into, "Vol. 1").mkdirs()
        assertEquals("Vol. 1 (2)", Unpack.free(File(into, "Vol. 1")).name)
    }
}
