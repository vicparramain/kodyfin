package com.vesper.tv

import com.vesper.tv.games.Game
import com.vesper.tv.games.GameDelete
import com.vesper.tv.games.Library
import com.vesper.tv.games.Saves
import com.vesper.tv.games.Version
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

/**
 * Deleting a game from Juegos (Kodyfin's tests/test_gamedelete.py; Kodyfin's retro study, Deleting a game) takes every file of
 * it and nothing else, never outside Juegos' systems' folders but for a game Vesper lists at Juegos' top level. Every
 * game and file name here is invented.
 */
class GameDeleteTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun write(root: File, path: String, data: ByteArray = byteArrayOf('x'.code.toByte())): File =
        File(root, path).apply {
            parentFile?.mkdirs()
            writeBytes(data)
        }

    private fun bytes(count: Int, char: Char = 'x') = ByteArray(count) { char.code.toByte() }

    private fun game(key: String, path: File, system: String, vararg versions: Pair<File, String>) =
        Game(key, system, key.substringAfter(':'), path.path, versions.map { (file, label) -> Version(file.path, label) })

    private fun names(paths: List<File>, root: File) = paths.map { it.relativeTo(root).path.replace('\\', '/') }.sorted()

    private fun juegos() = File(temp.root, "Juegos").apply { mkdirs() }

    @Test
    fun aRomAloneAndNothingBesideIt() {
        val root = juegos()
        val rom = write(root, "NES/Faro de Estano (Europe).nes", bytes(300))
        write(root, "NES/Isla Bruma (Europe).nes")
        val plan = GameDelete.plan(root, game("nes:faro", rom, "nes"))
        assertEquals(listOf("NES/Faro de Estano (Europe).nes"), names(plan.files, root))
        assertTrue(plan.folders.isEmpty())
        assertEquals(300L, plan.size)
    }

    @Test
    fun aCueWithItsTracksAndAnImageOfItsName() {
        val root = juegos()
        write(root, "PlayStation/Rally Cumbre (Track 1).bin", bytes(10, 'a'))
        write(root, "PlayStation/Rally Cumbre (Track 2).bin", bytes(20, 'b'))
        val cue = write(root, "PlayStation/Rally Cumbre.cue", ("FILE \"Rally Cumbre (Track 1).bin\" BINARY\n  TRACK 01 MODE2/2352\n" +
            "FILE \"Rally Cumbre (Track 2).bin\" BINARY\n  TRACK 02 AUDIO\n").toByteArray())
        write(root, "PlayStation/Rally Cumbre.bin", bytes(1, 'c')) // an image of the sheet's name, which it stands for
        write(root, "PlayStation/Otro (Track 1).bin") // another game's track
        val plan = GameDelete.plan(root, game("ps1:rally", cue, "ps1"))
        assertEquals(listOf("PlayStation/Rally Cumbre (Track 1).bin", "PlayStation/Rally Cumbre (Track 2).bin",
            "PlayStation/Rally Cumbre.bin", "PlayStation/Rally Cumbre.cue"), names(plan.files, root))
        assertEquals(cue.length() + 31, plan.size)
    }

    @Test
    fun anM3uWithItsDiscsAndTheirTracks() {
        val root = juegos()
        for (disc in 1..2) {
            write(root, "PlayStation/discs/Brujas (Disc $disc).bin", bytes(5, 'd'))
            write(root, "PlayStation/discs/Brujas (Disc $disc).cue",
                "FILE \"Brujas (Disc $disc).bin\" BINARY\n  TRACK 01 MODE2/2352\n".toByteArray())
        }
        val playlist = write(root, "PlayStation/Brujas.m3u", "discs/Brujas (Disc 1).cue\ndiscs/Brujas (Disc 2).cue\n".toByteArray())
        val plan = GameDelete.plan(root, game("ps1:brujas", playlist, "ps1"))
        assertEquals(listOf("PlayStation/Brujas.m3u", "PlayStation/discs/Brujas (Disc 1).bin", "PlayStation/discs/Brujas (Disc 1).cue",
            "PlayStation/discs/Brujas (Disc 2).bin", "PlayStation/discs/Brujas (Disc 2).cue"), names(plan.files, root))
        val outcome = GameDelete.apply(root, plan)
        assertTrue(outcome.failed.isEmpty())
        assertEquals(plan.size, outcome.freed)
        // Its emptied folder goes, the system's stays
        assertFalse(File(root, "PlayStation/discs").exists())
        assertTrue(File(root, "PlayStation").isDirectory)
    }

    @Test
    fun neverOutsideJuegosSystemsFolders() {
        val root = juegos()
        val outside = write(temp.root, "Documentos/importante.bin", "keep".toByteArray())
        val kodyfins = write(root, ".kodyfin/titles.json", "{}".toByteArray())
        val vespers = write(root, ".vesper/saves/nes/faro/sram.srm", "keep".toByteArray())
        val unsorted = write(root, "notas.bin", "keep".toByteArray()) // at the top, and no system's alone: not a game
        val cue = write(root, "PlayStation/Trampa.cue", "FILE \"../../Documentos/importante.bin\" BINARY\n  TRACK 01 MODE1/2352\n".toByteArray())
        assertEquals(listOf("PlayStation/Trampa.cue"), names(GameDelete.plan(root, game("ps1:trampa", cue, "ps1")).files, root))
        for (path in listOf(outside, kodyfins, vespers, unsorted, File(temp.root, "Documentos"))) {
            assertTrue(path.path, GameDelete.plan(root, game("nes:y", path, "nes")).files.isEmpty())
            assertNull(GameDelete.systemFolder(root, path))
        }
        assertNull(GameDelete.systemFolder(root, root))
        assertNull(GameDelete.systemFolder(root, File(root, "NES").apply { mkdirs() }))
        // A plan made by hand with paths outside is refused as it is applied: copies outside the inboxes are not touched
        val outcome = GameDelete.apply(root, GameDelete.Plan(listOf(outside, unsorted), listOf(File(temp.root, "Documentos")),
            listOf(kodyfins, vespers), 0), GameDelete.inboxes(root, null))
        assertEquals(0L, outcome.freed)
        assertEquals(3, outcome.failed.size)
        for (path in listOf(outside, kodyfins, vespers, unsorted)) assertTrue(path.path, path.exists())
    }

    @Test
    fun aGameListedAtJuegosTopLevelIsItsFileAlone() {
        val root = juegos()
        val loose = write(root, "Suelto (Europe).nes", bytes(40))
        write(root, "NES/Otro (Europe).nes")
        val plan = GameDelete.plan(root, game("nes:suelto", loose, "nes"))
        assertEquals(listOf("Suelto (Europe).nes"), names(plan.files, root))
        assertTrue(GameDelete.looseGame(root, loose))
        val outcome = GameDelete.apply(root, plan)
        assertTrue(outcome.failed.isEmpty())
        assertEquals(40L, outcome.freed)
        // Juegos itself is never taken as a folder left empty
        assertFalse(loose.exists())
        assertTrue(root.isDirectory && File(root, "NES/Otro (Europe).nes").exists())
    }

    @Test
    fun aScummvmGameIsItsFolderButNeverItsSystems() {
        val root = juegos()
        val torre = write(root, "ScummVM/Torre Nimbo/torre.scummvm", "torre".toByteArray())
        write(root, "ScummVM/Torre Nimbo/DATA.001", bytes(100, 'y'))
        val pico = write(root, "ScummVM/Pico Pirata/pico.scummvm", "pico".toByteArray())
        val suelto = write(root, "ScummVM/suelto.scummvm", "suelto".toByteArray())
        val listed = listOf(game("scummvm:torre", torre, "scummvm"), game("scummvm:pico", pico, "scummvm"),
            game("scummvm:suelto", suelto, "scummvm"))
        val plan = GameDelete.plan(root, listed[0], listed)
        assertEquals(listOf("ScummVM/Torre Nimbo"), names(plan.folders, root))
        assertTrue(plan.files.isEmpty())
        assertEquals(105L, plan.size)
        GameDelete.apply(root, plan)
        assertFalse(File(root, "ScummVM/Torre Nimbo").exists())
        assertTrue(pico.exists() && suelto.exists())
        val loose = GameDelete.plan(root, listed[2], listed)
        assertEquals(listOf("ScummVM/suelto.scummvm"), names(loose.files, root))
        assertTrue(loose.folders.isEmpty())
    }

    @Test
    fun anEnginesFolderOfTwoGamesKeepsTheOther() {
        val root = juegos()
        val one = write(root, "Doom/Libre/libre1.wad", "IWAD".toByteArray() + ByteArray(10))
        val two = write(root, "Doom/Libre/libre2.wad", "IWAD".toByteArray() + ByteArray(10))
        write(root, "Doom/Libre/LEEME.txt")
        val listed = listOf(game("doom:libre1", one, "doom"), game("doom:libre2", two, "doom"))
        val plan = GameDelete.plan(root, listed[0], listed)
        assertEquals(listOf("Doom/Libre/libre1.wad"), names(plan.files, root))
        assertTrue(plan.folders.isEmpty())
        GameDelete.apply(root, plan)
        assertTrue(two.exists() && File(root, "Doom/Libre/LEEME.txt").exists())
    }

    @Test
    fun aGamesFolderPastItsId1() {
        // Kodyfin's Quake: a pak0.pak stands for the folder above its id1 (Vesper's table has no Quake: Doom's folder here)
        val root = juegos()
        val pak = write(root, "Doom/Mision/id1/pak0.pak", "PACK".toByteArray())
        write(root, "Doom/Mision/id1/config.cfg")
        val plan = GameDelete.plan(root, game("doom:mision", pak, "doom"))
        assertEquals(listOf("Doom/Mision"), names(plan.folders, root))
        assertTrue(plan.files.isEmpty())
    }

    @Test
    fun everyVersionGoes() {
        val root = juegos()
        val europe = write(root, "Super Nintendo/Faro (Europe).sfc")
        val usa = write(root, "Super Nintendo/Faro (USA).sfc")
        val plan = GameDelete.plan(root, game("snes:faro", europe, "snes", europe to "Europe", usa to "USA"))
        assertEquals(listOf("Super Nintendo/Faro (Europe).sfc", "Super Nintendo/Faro (USA).sfc"), names(plan.files, root))
    }

    @Test
    fun anotherGamesFileIsNeverTaken() {
        val root = juegos()
        write(root, "PlayStation/Comun.bin", bytes(8))
        val one = write(root, "PlayStation/Uno.cue", "FILE \"Comun.bin\" BINARY\n  TRACK 01 MODE2/2352\n".toByteArray())
        val shared = File(root, "PlayStation/Comun.bin")
        val listed = listOf(game("ps1:uno", one, "ps1"), game("ps1:comun", shared, "ps1"))
        assertEquals(listOf("PlayStation/Uno.cue"), names(GameDelete.plan(root, listed[0], listed).files, root))
    }

    @Test
    fun copiesWaitingForTheIntakeGoToo() {
        val root = juegos()
        val download = File(temp.root, "Download")
        val rom = write(root, "Game Boy/Cueva Clara (World).gb", bytes(64, 'g'))
        val same = write(root, "Cueva Clara (World).gb", bytes(64, 'g')) // left at the top: its name was taken
        val sent = write(download, "Cueva Clara (World).gb", bytes(64, 'g'))
        val otherSize = write(download, "sub/Cueva Clara (World).gb", bytes(10, 'g'))
        val deep = write(download, "a/b/c/Cueva Clara (World).gb", bytes(64, 'g')) // past the intake's two folders
        val unrelated = write(download, "foto.jpg", "jpg".toByteArray())
        val boxes = GameDelete.inboxes(root, download)
        val plan = GameDelete.plan(root, game("gb:cueva", rom, "gb"), boxes = boxes)
        assertEquals(listOf(same.path, sent.path).sorted(), plan.leftovers.map { it.path }.sorted())
        val outcome = GameDelete.apply(root, plan, boxes)
        assertTrue(outcome.failed.isEmpty())
        // The copies are not counted as freed: the game's own file is
        assertEquals(64L, outcome.freed)
        assertFalse(rom.exists() || same.exists() || sent.exists())
        assertTrue(otherSize.exists() && deep.exists() && unrelated.exists())
    }

    @Test
    fun aCopyThatIsAnotherListedGameStays() {
        val root = juegos()
        val rom = write(root, "Game Boy Color/Cueva Clara (World).gb", bytes(64, 'g'))
        val loose = write(root, "Cueva Clara (World).gb", bytes(64, 'g')) // listed where it is, as a Game Boy game
        val listed = listOf(game("gbc:cueva", rom, "gbc"), game("gb:cueva", loose, "gb"))
        val plan = GameDelete.plan(root, listed[0], listed, GameDelete.inboxes(root, null))
        assertTrue(plan.leftovers.isEmpty())
    }

    @Test
    fun aFileAlreadyGoneIsNoFailure() {
        val root = juegos()
        val rom = write(root, "NES/Faro (Europe).nes", bytes(12))
        val plan = GameDelete.plan(root, game("nes:faro", rom, "nes"))
        rom.delete()
        val outcome = GameDelete.apply(root, plan)
        assertTrue(outcome.failed.isEmpty())
        assertEquals(0L, outcome.freed)
    }

    @Test
    fun savesStayUnlessAskedAndAreNeverAnotherGames() {
        val root = juegos()
        val europe = write(root, "Game Boy Advance/Faro (Europe).gba")
        val usa = write(root, "Game Boy Advance/Faro (USA).gba")
        val other = write(root, "Game Boy Advance/Isla/Faro (USA).gba") // another game with a file of the same name
        val faro = game("gba:faro", europe, "gba", europe to "Europe", usa to "USA")
        val isla = game("gba:isla", other, "gba")
        val mine = Saves.folder(root, Saves.keyOf("gba", europe.path)).apply { mkdirs() }
        File(mine, "sram.srm").writeBytes(bytes(32))
        val shared = Saves.folder(root, Saves.keyOf("gba", usa.path)).apply { mkdirs() }
        File(shared, "auto.state").writeBytes(bytes(16))
        val folders = GameDelete.saveFolders(root, faro, listOf(faro, isla))
        assertEquals(listOf(mine.canonicalPath), folders.map { it.canonicalPath })
        // A plan of its files never holds them
        val plan = GameDelete.plan(root, faro, listOf(faro, isla))
        assertTrue(plan.files.none { it.path.contains(Saves.FOLDER) })
        val outcome = GameDelete.deleteSaves(root, folders)
        assertTrue(outcome.failed.isEmpty())
        assertEquals(32L, outcome.freed)
        assertFalse(mine.exists())
        assertTrue(File(shared, "auto.state").exists())
        // Nothing outside the saves' folder, ever
        val refused = GameDelete.deleteSaves(root, listOf(File(root, "Game Boy Advance")))
        assertEquals(1, refused.failed.size)
        assertTrue(europe.exists())
    }

    @Test
    fun theIndexForgetsTheGame() {
        val root = juegos()
        val a = game("nes:a", File(root, "NES/A.nes"), "nes")
        val b = game("nes:b", File(root, "NES/B.nes"), "nes")
        val library = Library(listOf(a, b), made = 1)
        val kept = Library.fromJson(JSONObject(library.without("nes:a").toJson().toString()))
        assertEquals(listOf("nes:b"), kept?.games?.map { it.key })
        assertEquals(library, library.without("nes:c"))
    }

    @Test
    fun sizesAsTheHouseholdReadsThem() {
        val spanish = Locale.forLanguageTag("es-ES")
        assertEquals("0,3 MB", GameDelete.sizeText(262_160, spanish))
        assertEquals("48 MB", GameDelete.sizeText(48_000_000, spanish))
        assertEquals("1,2 GB", GameDelete.sizeText(1_234_000_000, spanish))
        assertEquals("0,0 MB", GameDelete.sizeText(0, spanish))
        assertEquals("0,1 MB", GameDelete.sizeText(12, spanish))
        assertEquals("0.3 MB", GameDelete.sizeText(262_160, Locale.UK))
    }
}
