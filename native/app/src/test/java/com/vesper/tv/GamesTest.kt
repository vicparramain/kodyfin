package com.vesper.tv

import android.view.KeyEvent
import com.vesper.tv.games.ArcadeSets
import com.vesper.tv.games.CoreFailure
import com.vesper.tv.games.Cores
import com.vesper.tv.games.Covers
import com.vesper.tv.games.Dat
import com.vesper.tv.games.FingerprintStore
import com.vesper.tv.games.Fingerprints
import com.vesper.tv.games.FreeTitle
import com.vesper.tv.games.Library
import com.vesper.tv.games.Names
import com.vesper.tv.games.PadInput
import com.vesper.tv.games.PadInput.Routed
import com.vesper.tv.games.Pads
import com.vesper.tv.games.Play
import com.vesper.tv.games.Saves
import com.vesper.tv.games.Scan
import com.vesper.tv.games.Systems
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Juegos' pure parts on the computer (Kodyfin's retro study, native/docs/spike.md: Juegos): the systems' table, names, the
 * folder's reading (versions grouped, sheets standing for their tracks, zips, Kodyfin's free titles), fingerprints
 * and their dats, the pictures' matching, the cores' files, the saves, and the keys while a game plays. Every game,
 * file and name here is invented.
 */
class GamesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun file(root: File, path: String, bytes: ByteArray = ByteArray(64) { it.toByte() }): File =
        File(root, path).apply {
            parentFile?.mkdirs()
            writeBytes(bytes)
        }

    private fun zip(target: File, vararg members: Pair<String, ByteArray>): File {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream()).use { out ->
            for ((name, data) in members) {
                out.putNextEntry(ZipEntry(name))
                out.write(data)
                out.closeEntry()
            }
        }
        return target
    }

    // ----- systems and names -----------------------------------------------------------------------------

    @Test
    fun foldersAreNamedAsPeopleSayThem() {
        assertEquals("gba", Systems.ofFolder("Game Boy Advance")?.key)
        assertEquals("gba", Systems.ofFolder("GBA")?.key)
        assertEquals("gba", Systems.ofFolder("gameboy advance")?.key)
        assertEquals("snes", Systems.ofFolder("SNES")?.key)
        assertEquals("md", Systems.ofFolder("Génesis")?.key)
        assertEquals("ps1", Systems.ofFolder("PSX")?.key)
        assertNull(Systems.ofFolder("Fotos"))
    }

    @Test
    fun onlyAnExtensionOfOneSystemSaysItAnywhere() {
        assertEquals("gba", Systems.UNIQUE[".gba"]?.key)
        assertEquals("gb", Systems.UNIQUE[".gb"]?.key)
        assertEquals("snes", Systems.UNIQUE[".sfc"]?.key)
        assertNull(Systems.UNIQUE[".bin"])
        assertNull(Systems.UNIQUE[".zip"])
    }

    @Test
    fun theStreamerPlaysTheCartridgeConsolesAndLeavesTheRestOut() {
        for (key in listOf("nes", "snes", "gb", "gbc", "gba", "md", "sms", "gg", "ps1", "pce", "arcade", "a2600")) {
            assertEquals(key, com.vesper.tv.games.Status.PLAYS, Systems.BY_KEY.getValue(key).status)
            assertNotNull(key, Systems.BY_KEY.getValue(key).core)
        }
        // N64's recompiler took the TV's whole process down: later; Saturn, Dreamcast, DS and PSP never
        assertEquals(com.vesper.tv.games.Status.LATER, Systems.BY_KEY.getValue("n64").status)
        for (key in listOf("saturn", "dreamcast", "nds", "psp")) {
            assertEquals(key, com.vesper.tv.games.Status.CANNOT, Systems.BY_KEY.getValue(key).status)
        }
    }

    @Test
    fun titlesPutBackMovedArticlesAndSubtitles() {
        assertEquals("The Castle of Glass: Lost Ring", Names.clean("Castle of Glass, The - Lost Ring (Europe) (Rev 1)"))
        assertEquals("Starlight Quest", Names.clean("Starlight_Quest_(USA)"))
        assertEquals("La Torre Hueca", Names.clean("Torre Hueca, La (Spain)"))
        assertEquals("Moon Ride", Names.titleOf("Moon Ride (Europe) (Disc 2).cue"))
        assertEquals("Zigzag Racer", Names.clean("Zigzag Racer / Zig Zag Racer (World)"))
    }

    @Test
    fun spainOrEuropeStandsForAGame() {
        val names = listOf("Starlight Quest (Japan).gba", "Starlight Quest (USA).gba", "Starlight Quest (Europe).gba",
            "Starlight Quest (Spain).gba", "Starlight Quest (Europe) (Beta).gba")
        assertEquals("Starlight Quest (Spain).gba", names.minBy { Names.preference(it) })
        assertEquals("Starlight Quest (Europe).gba", names.filter { "Spain" !in it }.minBy { Names.preference(it) })
        // A later revision, and Spanish among its languages
        assertTrue(Names.preference("Quest (Europe) (Rev 2)") < Names.preference("Quest (Europe)"))
        assertTrue(Names.preference("Quest (Europe) (En,Es)") < Names.preference("Quest (Europe) (En,Fr)"))
    }

    @Test
    fun aVersionIsToldByItsTags() {
        assertEquals("Europe, Rev 1", Names.variantLabel("Quest (Europe) (Rev 1).gba"))
        assertEquals("USA", Names.variantLabel("Moon Ride (USA) (Disc 1).cue"))
        assertEquals("quest", Names.variantLabel("quest.gba"))
        assertEquals(".p8.png", Names.extension("cart.p8.png"))
        assertEquals("", Names.extension("README"))
    }

    @Test
    fun spanishTitlesGetTheirAccentsBackAndOthersKeepTheirWords() {
        // A brand's always; a Spanish word in a title its tags or its words say is Spanish
        assertEquals("Pokémon: Edición Coral", Names.accented("Pokemon: Edicion Coral", "Pokemon - Edicion Coral (Spain).gba"))
        assertEquals("Faro Fútbol: Versión Liga", Names.accented("Faro Futbol: Version Liga", "Faro Futbol - Version Liga (Spain).gba"))
        assertEquals("Faro Rubí", Names.accented("Faro Rubi", "Faro Rubi (Europe) (Es,Pt).gba"))
        assertEquals("Faro: Edición Versión Rubí", Names.accented("Faro: Edicion Version Rubi", "Faro - Edicion Version Rubi (Europe) (En,Es).gba"))
        // English titles keep their words, French and Portuguese and Catalan ones too: only the brand changes
        assertEquals("Pokémon: Coral Version", Names.accented("Pokemon: Coral Version", "Pokemon - Coral Version (USA, Europe).gba"))
        assertEquals("Pokémon: Version Corail", Names.accented("Pokemon: Version Corail", "Pokemon - Version Corail (France).gba"))
        assertEquals("Faro: Version 2", Names.accented("Faro: Version 2", "Faro - Version 2 (Europe) (En,Fr,De,Es,It).gba"))
        assertEquals("The Version Quest", Names.accented("The Version Quest", "Version Quest, The (USA).gba"))
        assertEquals("Version Quest", Names.accented("Version Quest", "Version Quest.gba"))
        assertEquals("Faro Rubi", Names.accented("Faro Rubi", "Faro Rubi (Brazil).gba"))
        assertEquals("Faro Futbol", Names.accented("Faro Futbol", "Faro Futbol (Spain) (Ca).gba"))
        // Capitals kept letter by letter; whole words only
        assertEquals("POKÉMON EDICIÓN", Names.accented("POKEMON EDICION", "POKEMON EDICION.gba"))
        assertEquals("Faro Versionado", Names.accented("Faro Versionado", "Faro Versionado (Spain).gba"))
        assertEquals("Ya Acentuado: Edición", Names.accented("Ya Acentuado: Edición", "Ya Acentuado - Edición (Spain).gba"))
    }

    // ----- the folder ---------------------------------------------------------------------------------------

    @Test
    fun versionsOfAGameAreOneEntrySpainOrEuropeFirst() {
        val root = temp.newFolder("Juegos")
        file(root, "Game Boy Advance/Starlight Quest (USA).gba")
        file(root, "Game Boy Advance/Starlight Quest (Europe).gba")
        file(root, "GBA/Other Tale (Spain).gba")
        val library = Scan.library(root)
        assertEquals(listOf("Other Tale", "Starlight Quest"), library.games.map { it.title })
        val quest = library.games.single { it.title == "Starlight Quest" }
        assertTrue(quest.path.endsWith("Starlight Quest (Europe).gba"))
        assertEquals(listOf("Europe", "USA"), quest.versions.map { it.label })
        assertEquals("gba:starlightquest", quest.key)
    }

    @Test
    fun aSpanishTitleShowsItsAccentsUnderTheSameKey() {
        val root = temp.newFolder("Juegos")
        file(root, "Game Boy Advance/Pokemon - Edicion Coral (Spain).gba")
        file(root, "Game Boy Advance/Pokemon - Coral Version (USA).gba")
        val games = Scan.library(root).games
        assertEquals(listOf("Pokémon: Coral Version", "Pokémon: Edición Coral"), games.map { it.title })
        // Seguir jugando, the saves and the pictures find it by the key it always had
        assertEquals(listOf("gba:pokemoncoralversion", "gba:pokemonedicioncoral"), games.map { it.key })
    }

    @Test
    fun aSheetStandsForItsTracksAndDotFoldersArariveNever() {
        val root = temp.newFolder("Juegos")
        File(root, "PlayStation").mkdirs()
        File(root, "PlayStation/Moon Ride (Europe).cue").writeText(
            "FILE \"Moon Ride (Europe) (Track 1).bin\" BINARY\n  TRACK 01 MODE2/2352\nFILE \"Moon Ride (Europe) (Track 2).bin\" BINARY\n")
        file(root, "PlayStation/Moon Ride (Europe) (Track 1).bin")
        file(root, "PlayStation/Moon Ride (Europe) (Track 2).bin")
        file(root, "PlayStation/scph1001.bin")
        file(root, "NES/readme.txt")
        file(root, "NES/Half Sent.nes.part")
        file(root, "NES/.hidden.nes")
        file(root, ".vesper/saves/nes/x/auto.state")
        file(root, "Fotos/Holiday.gba")
        val library = Scan.library(root)
        assertEquals(1, library.games.size)
        assertTrue(library.games.single().path.endsWith("Moon Ride (Europe).cue"))
    }

    @Test
    fun systemsTheStreamerDoesNotOfferAreCountedNotListed() {
        val root = temp.newFolder("Juegos")
        file(root, "Nintendo 64/Kart Dash (Europe).z64")
        file(root, "Dreamcast/Sky Line.gdi")
        file(root, "NES/Hop (Europe).nes")
        val library = Scan.library(root)
        assertEquals(listOf("Hop"), library.games.map { it.title })
        assertEquals(mapOf("n64" to 1, "dreamcast" to 1), library.hidden)
    }

    @Test
    fun aGameDroppedAtTheTopIsListedWhereItIs() {
        val root = temp.newFolder("Juegos")
        file(root, "Loose Hero (Spain).gb")
        zip(File(root, "packed.zip"), "Packed Hero (Europe).gba" to ByteArray(32), "readme.txt" to ByteArray(4))
        zip(File(root, "photos.zip"), "a.jpg" to ByteArray(4))
        file(root, "notes.txt")
        val library = Scan.library(root)
        assertEquals(mapOf("gb" to "Loose Hero", "gba" to "Packed"), library.games.associate { it.system to it.title })
    }

    @Test
    fun aZipInAConsolesFolderIsItsGameAndItsOneMemberIsPlayed() {
        val root = temp.newFolder("Juegos")
        val packed = zip(File(root, "Game Boy Advance/Zipped Tale (Spain).zip"), "zipped.gba" to ByteArray(300) { 7 },
            "file_id.diz" to ByteArray(4))
        val game = Scan.library(root).games.single()
        assertEquals("Zipped Tale", game.title)
        val system = Systems.BY_KEY.getValue("gba")
        val cache = temp.newFolder("cache")
        val rom = Play.romFor(packed, system, cache)
        assertEquals("zipped.gba", rom.name)
        assertEquals(300L, rom.length())
        // Asked again, the same file; an arcade set stays its zip
        assertEquals(rom, Play.romFor(packed, system, cache))
        assertEquals(packed, Play.romFor(packed, Systems.BY_KEY.getValue("arcade"), cache))
    }

    @Test
    fun kodyfinsFreeTitlesAndTheDumpsNamesComeFirst() {
        val root = temp.newFolder("Juegos")
        file(root, "NES/hop.nes")
        val renamed = file(root, "Game Boy Advance/mi juego.gba")
        File(root, ".kodyfin").mkdirs()
        File(root, ".kodyfin/titles.json").writeText("""{"hop.nes": {"title": "Hop Hop", "licence": "MIT", "author": "Somebody"}}""")
        val library = Scan.library(root, named = mapOf(renamed.path to ("Starlight Quest (Spain)" to "Nintendo - Game Boy Advance")),
            free = Scan.freeTitles(root))
        val hop = library.games.single { it.system == "nes" }
        assertEquals("Hop Hop", hop.title)
        assertEquals("MIT", hop.licence)
        assertEquals("Somebody", hop.author)
        val named = library.games.single { it.system == "gba" }
        assertEquals("Starlight Quest", named.title)
        assertEquals("Starlight Quest (Spain)", named.name)
    }

    @Test
    fun arcadeSetsAreNamedByTheirTableAndBiosSetsAreNoGames() {
        val sets = ArcadeSets.parse(sequenceOf("# header", "tstrun\t\t\tf\tTest Runner (World)", "tstrunj\ttstrun\t\tf\tTest Runner (Japan)",
            "neotst\t\t\tb\tNeo Test BIOS", "needy\t\tneotst\tf\tNeedy Game (World)"))
        val root = temp.newFolder("Juegos")
        file(root, "Arcade/tstrun.zip")
        file(root, "Arcade/tstrunj.zip")
        file(root, "Arcade/neotst.zip")
        file(root, "Arcade/needy.zip")
        val library = Scan.library(root, arcade = { sets })
        val game = library.games.single()
        assertEquals("Test Runner", game.title)
        assertEquals("arcade:set:tstrun", game.key)
        assertEquals(2, game.versions.size)
        assertEquals(mapOf("arcade" to 1), library.hidden)
    }

    @Test
    fun theIndexIsKeptAndReadBack() {
        val root = temp.newFolder("Juegos")
        file(root, "Game Boy/Bit Hero (Europe).gb")
        file(root, "Game Boy/Bit Hero (USA).gb")
        val library = Scan.library(root, now = 1234)
        val back = Library.fromJson(JSONObject(library.toJson().toString()))
        assertEquals(library, back)
    }

    @Test
    fun aZipsGameIsItsOneGameFile() {
        assertEquals("game.gba", Scan.gameAmong(listOf("game.gba", "readme.txt")))
        assertNull(Scan.gameAmong(listOf("a.gba", "b.gba")))
        assertEquals("game.sfc", Scan.gameAmong(listOf("group.eat", "game.sfc", "file_id.diz")))
    }

    // ----- fingerprints -------------------------------------------------------------------------------------

    @Test
    fun aDatGivesEachDumpsNameTheBestRegionFirst() {
        val dat = """
            clrmamepro ( name "Invented" )
            game (
                name "Starlight Quest (USA)"
                rom ( name "Starlight Quest (USA).gba" size 1024 crc 1A2B3C4D md5 00 )
            )
            game (
                name "Starlight Quest (Europe)"
                rom ( name "Starlight Quest (Europe).gba" size 1024 crc 1A2B3C4D md5 00 )
            )
            game (
                name "Empty"
                rom ( name "Empty.gba" size 0 crc 00000000 )
            )
        """.trimIndent()
        assertEquals(mapOf("1A2B3C4D" to "Starlight Quest (Europe)"), Fingerprints.parseDat(dat.lineSequence(), redump = false))
        val redump = """
            game (
                name "Moon Ride (Europe)"
                rom ( name "Moon Ride (Europe) (Track 1).bin" size 99 crc AABBCCDD )
                rom ( name "Moon Ride (Europe) (Track 2).bin" size 99 crc 11223344 )
            )
        """.trimIndent()
        assertEquals(mapOf("AABBCCDD" to "Moon Ride (Europe)"), Fingerprints.parseDat(redump.lineSequence(), redump = true))
    }

    @Test
    fun aNesHeaderAndASnesCopiersBytesGiveASecondCrc() {
        val header = byteArrayOf('N'.code.toByte(), 'E'.code.toByte(), 'S'.code.toByte(), 0x1A) + ByteArray(12)
        assertEquals(16, Fingerprints.headerless("nes", header, 16 + 1024))
        assertEquals(512, Fingerprints.headerless("snes", ByteArray(16), 512 + 4096))
        assertEquals(0, Fingerprints.headerless("gba", header, 4096))
        val body = ByteArray(5000) { (it * 7).toByte() }
        val (whole, after) = Fingerprints.crcs(ByteArrayInputStream(header + body), 16)
        assertEquals(Fingerprints.hex(CRC32().apply { update(header + body) }.value), whole)
        assertEquals(Fingerprints.hex(CRC32().apply { update(body) }.value), after)
    }

    @Test
    fun aZipsFingerprintIsReadFromItsDirectory() {
        val data = ByteArray(2048) { (it % 251).toByte() }
        val packed = zip(File(temp.root, "x.zip"), "game.gba" to data, "readme.txt" to ByteArray(3))
        val crcs = Fingerprints.fingerprint(packed, Systems.BY_KEY.getValue("gba"))
        assertEquals(Fingerprints.hex(CRC32().apply { update(data) }.value) to "", crcs)
    }

    @Test
    fun aDatsAddressNamesItsSystemAlone() {
        assertEquals("https://raw.githubusercontent.com/libretro/libretro-database/master/metadat/no-intro/" +
            "Nintendo%20-%20Game%20Boy%20Advance.dat", Fingerprints.url(Dat(Dat.NO_INTRO, "Nintendo - Game Boy Advance")))
    }

    @Test
    fun theStoreAsksForADatOnceAndNamesTheGame() {
        val root = temp.newFolder("Juegos")
        val data = ByteArray(1024) { 3 }
        val game = file(root, "Game Boy Advance/mi juego.gba", data)
        val gba = Systems.BY_KEY.getValue("gba")
        val store = FingerprintStore(temp.newFolder("games"))
        val listed = listOf(game to gba)
        assertEquals(listed, store.stale(listed))
        store.keep(game, gba, Fingerprints.fingerprint(game, gba))
        assertTrue(store.stale(listed).isEmpty())
        val wanted = store.wanted(listed)
        assertEquals(gba.dats.first(), wanted)
        val crc = Fingerprints.hex(CRC32().apply { update(data) }.value)
        store.heard(wanted!!, mapOf(crc to "Starlight Quest (Spain)"), "\"etag\"")
        assertNull(store.wanted(listed))
        assertEquals(mapOf(game.path to ("Starlight Quest (Spain)" to "Nintendo - Game Boy Advance")), store.names())
        store.save()
        assertEquals(store.names(), FingerprintStore(File(temp.root, "games")).names())
    }

    // ----- pictures -------------------------------------------------------------------------------------------

    @Test
    fun aPictureIsTheGamesOwnNameElseItsTitleNearestItsRegion() {
        val listing = Covers.Listing(listOf("Starlight Quest (Europe)", "Starlight Quest (USA)", "Starlight Quest (Japan)",
            "Starlight Quest II (Europe)", "Starlight Quest (Europe) (Beta)"))
        assertEquals("Starlight Quest (USA)", Covers.best(listing, "Starlight Quest (USA)"))
        assertEquals("Starlight Quest (Europe)", Covers.best(listing, "Starlight Quest (Spain)"))
        assertEquals("Starlight Quest (Europe)", Covers.best(listing, "starlight quest"))
        assertNull(Covers.best(listing, "Moon Ride (Europe)"))
        // libretro's substitutions
        assertEquals("Up_Down_ The _Game_", Covers.pictureName("Up/Down: The *Game?"))
    }

    @Test
    fun aLinkInTheRepositoryNamesItsTarget() {
        assertEquals("Starlight Quest (Europe)", Covers.linkTarget("Starlight Quest (Europe).png".toByteArray()))
        assertNull(Covers.linkTarget(ByteArray(2000)))
        assertTrue(Covers.isPng(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0)))
        assertEquals("https://raw.githubusercontent.com/libretro-thumbnails/Nintendo_-_Game_Boy/HEAD/Named_Titles/A%20B%20%28Europe%29.png",
            Covers.pictureUrl("Nintendo - Game Boy", "title", "A B (Europe)"))
    }

    @Test
    fun pixelArtGrowsByWholePixels() {
        assertEquals(2, Covers.growth(240, 160, 440, 960))
        assertEquals(3, Covers.growth(160, 144, 440, 960))
        assertEquals(1, Covers.growth(640, 480, 440, 960))
        assertEquals(4, Covers.growth(240, 160, 900, 1100))
    }

    @Test
    fun aPictureLookedForInVainIsAskedAgainLater() {
        val now = 100L * 86_400_000L
        assertTrue(Covers.due(null, now, ""))
        val found = JSONObject().put("card", true).put("at", now)
        assertFalse(Covers.due(found, now, ""))
        val none = JSONObject().put("card", false).put("hero", false).put("at", now - 86_400_000L).put("by", "")
        assertFalse(Covers.due(none, now, ""))
        assertTrue(Covers.due(none, now + Covers.RETRY_DAYS * 86_400_000L, ""))
        // Named since by its fingerprint: looked for again at once
        assertTrue(Covers.due(none, now, "Starlight Quest (Spain)"))
    }

    // ----- cores ------------------------------------------------------------------------------------------------

    @Test
    fun aCoreComesFromLibretrosBuildbotForThirtyTwoBitArm() {
        assertEquals("mgba_libretro_android.so", Cores.fileName("mgba"))
        assertEquals("https://buildbot.libretro.com/nightly/android/latest/armeabi-v7a/mgba_libretro_android.so.zip", Cores.url("mgba"))
    }

    @Test
    fun aCoresLibraryIsTakenOutOfItsZipReadOnly() {
        val library = ByteArray(4096) { 0x7F }
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("fake_libretro_android.so"))
                zip.write(library)
                zip.closeEntry()
            }
        }.toByteArray()
        val target = File(temp.newFolder("cores"), "fake_libretro_android.so")
        Cores.extract(ByteArrayInputStream(bytes), target.name, target)
        assertTrue(target.readBytes().contentEquals(library))
        assertFalse(target.canWrite())
        val other = File(target.parentFile, "other_libretro_android.so")
        val failed = runCatching { Cores.extract(ByteArrayInputStream(bytes), other.name, other) }.exceptionOrNull()
        assertTrue(failed is CoreFailure)
        assertFalse(other.exists())
    }

    // ----- saves -------------------------------------------------------------------------------------------------

    @Test
    fun aGamesSavesLiveByItsSystemAndFileName() {
        assertEquals("gba/pokemon-edicion-de-prueba-spain", Saves.keyOf("gba", "/x/Juegos/Pokémon Edición de Prueba (Spain).zip"))
        assertEquals(File("/x/Juegos/.vesper/saves/gba/hop"), Saves.folder(File("/x/Juegos"), "gba/hop"))
    }

    @Test
    fun theLastThreeAutomaticSavesAreKeptNewestFirst() {
        val folder = temp.newFolder("saves")
        Saves.writeAuto(folder, byteArrayOf(1), byteArrayOf(11), now = 1_000_000)
        Saves.writeAuto(folder, byteArrayOf(2), null, now = 2_000_000)
        Saves.writeAuto(folder, byteArrayOf(3), byteArrayOf(33), now = 3_000_000)
        Saves.writeAuto(folder, byteArrayOf(4), byteArrayOf(44), now = 4_000_000)
        val slots = Saves.slots(folder)
        assertEquals(listOf("auto", "auto-1", "auto-2"), slots.map { it.name })
        assertEquals(listOf(4, 3, 2), slots.map { it.state.readBytes().single().toInt() })
        // The second one had no picture: none follows it along
        assertEquals(listOf(true, true, false), slots.map { it.picture != null })
        assertEquals("auto", Saves.latestAuto(folder)?.name)
        assertEquals(4_000_000L, Saves.lastPlayed(folder))
    }

    @Test
    fun handMadeSavesKeepTheNewestNine() {
        val folder = temp.newFolder("saves")
        for (index in 1..11) Saves.writeManual(folder, byteArrayOf(index.toByte()), null, now = index * 1_000_000L)
        val manual = Saves.slots(folder).filter { !it.auto }
        assertEquals(Saves.MANUAL_KEPT, manual.size)
        assertEquals(11, manual.first().state.readBytes().single().toInt())
        assertNull(Saves.lastPlayed(folder))
    }

    @Test
    fun theCartridgesMemoryIsWrittenWhole() {
        val folder = temp.newFolder("saves")
        assertNull(Saves.readSram(folder))
        Saves.writeSram(folder, ByteArray(0))
        assertNull(Saves.readSram(folder))
        Saves.writeSram(folder, byteArrayOf(9, 8, 7))
        assertTrue(Saves.readSram(folder)!!.contentEquals(byteArrayOf(9, 8, 7)))
        assertFalse(File(folder, "sram.srm.part").exists())
    }

    // ----- the keys while a game plays ----------------------------------------------------------------------------

    @Test
    fun aPadsButtonsGoToTheGameByWhereTheySit() {
        // Cross, at the bottom, is RetroPad's B; Circle, at the right, its A
        assertEquals(Routed.Core(KeyEvent.KEYCODE_BUTTON_B, true, 0), PadInput.route(KeyEvent.KEYCODE_BUTTON_A, true, 1))
        assertEquals(Routed.Core(KeyEvent.KEYCODE_BUTTON_A, false, 0), PadInput.route(KeyEvent.KEYCODE_BUTTON_B, false, 1))
        assertEquals(Routed.Core(KeyEvent.KEYCODE_BUTTON_X, true, 0), PadInput.route(KeyEvent.KEYCODE_BUTTON_Y, true, 1))
        assertEquals(Routed.Core(KeyEvent.KEYCODE_BUTTON_START, true, 1), PadInput.route(KeyEvent.KEYCODE_BUTTON_START, true, 2))
    }

    @Test
    fun theFirstRealPadIsTheFirstPlayerWhateverNumberAndroidGaveIt() {
        // The TV on 12 December 2026: the phone's virtual remotes took 1 and 2, the DualSense 3; only real pads count
        assertEquals(1, PadInput.player(3, listOf(3)))
        assertEquals(Routed.Core(KeyEvent.KEYCODE_BUTTON_START, true, 0),
            PadInput.route(KeyEvent.KEYCODE_BUTTON_START, true, PadInput.player(3, listOf(3))))
        // Two pads: by Android's order; a device not among them (the remote) is none
        assertEquals(2, PadInput.player(5, listOf(5, 3)))
        assertEquals(0, PadInput.player(1, listOf(3, 5)))
    }

    @Test
    fun thePsButtonAndBackPauseAndTheVolumeIsAndroids() {
        assertEquals(Routed.Pause, PadInput.route(KeyEvent.KEYCODE_BUTTON_MODE, true, 1))
        assertEquals(Routed.Swallow, PadInput.route(KeyEvent.KEYCODE_BUTTON_MODE, false, 1))
        assertEquals(Routed.Pause, PadInput.route(KeyEvent.KEYCODE_BACK, true, 0))
        assertEquals(Routed.Pass, PadInput.route(KeyEvent.KEYCODE_VOLUME_UP, true, 0))
        assertEquals(Routed.Pass, PadInput.route(KeyEvent.KEYCODE_HOME, true, 0))
    }

    @Test
    fun theRemotePlaysTooItsOkIsA() {
        assertEquals(Routed.Core(KeyEvent.KEYCODE_BUTTON_A, true, 0), PadInput.route(KeyEvent.KEYCODE_DPAD_CENTER, true, 0))
        assertEquals(Routed.Core(KeyEvent.KEYCODE_DPAD_LEFT, true, 0), PadInput.route(KeyEvent.KEYCODE_DPAD_LEFT, true, 0))
    }

    @Test
    fun onlyRealPadsShowAndTheirBatteryOnlyWhereKnown() {
        val pad = android.view.InputDevice.SOURCE_GAMEPAD or android.view.InputDevice.SOURCE_JOYSTICK
        // A DualSense: a gamepad with its sticks and a controller's number
        assertTrue(Pads.isPad("DualSense Wireless Controller", pad, 1, virtual = false))
        // The phone's remote has a gamepad's buttons, no sticks, and says it is virtual by its name
        assertFalse(Pads.isPad("virtual-remote", android.view.InputDevice.SOURCE_GAMEPAD or android.view.InputDevice.SOURCE_KEYBOARD, 1,
            virtual = false))
        assertFalse(Pads.isPad("Virtual Gamepad", pad, 2, virtual = false))
        assertFalse(Pads.isPad("DualSense Wireless Controller", pad, 0, virtual = false))
        assertFalse(Pads.isPad("DualSense Wireless Controller Touchpad", android.view.InputDevice.SOURCE_TOUCHPAD, 0, virtual = false))
        assertFalse(Pads.isPad("Keyboard", pad, 1, virtual = true))
        // Its battery: the percentage where Android knows it, none where it says 0 or nothing
        assertEquals(80, Pads.percent(true, .8f))
        assertNull(Pads.percent(true, 0f))
        assertNull(Pads.percent(false, .5f))
        assertNull(Pads.percent(true, Float.NaN))
    }

    @Test
    fun theLeftStickWalksWhereTheHatRests() {
        assertEquals(1f to 0f, PadInput.dpad(1f, 0f, -1f, 0f))
        assertEquals(-1f to 1f, PadInput.dpad(0f, 0f, -.8f, .9f))
        assertEquals(0f to 0f, PadInput.dpad(0f, 0f, .3f, -.4f))
    }

    @Test
    fun aPadsNameIsShort() {
        assertEquals("DualSense", Pads.shortName("DualSense Wireless Controller"))
        assertEquals("DualSense", Pads.shortName("Sony Interactive Entertainment DualSense Wireless Controller"))
        assertEquals("Xbox", Pads.shortName("Xbox Wireless Controller"))
    }
}
