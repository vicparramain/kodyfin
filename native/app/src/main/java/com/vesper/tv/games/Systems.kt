package com.vesper.tv.games

import java.text.Normalizer

/**
 * Whether Juegos lists a system's games (Kodyfin's kodyfin.games statuses, Kodyfin's retro study):
 * [PLAYS] with its core; [LATER], a system Vesper can run but does not offer yet (Nintendo 64, whose
 * recompiler took the TV's whole process down; the computers and the engines, whose games want a
 * keyboard); [BIOS], one whose core needs a BIOS file Vesper does not handle; [CANNOT], beyond the Streamer.
 * Only [PLAYS] is listed: the others' games stay where they are, counted, never touched.
 */
enum class Status { PLAYS, LATER, BIOS, CANNOT }

/**
 * One system of Juegos (Kodyfin's kodyfin.games.SYSTEMS): [key] the code's name; [name] its folder in
 * Juegos and what the UI calls it ("Super Nintendo"); [maker] the row's first word ("Nintendo · NES");
 * [extensions] those only it takes, which say it wherever a file is; [folderOnly] those it shares (.bin,
 * .cue, .zip), which say it only inside its folder; [aliases] other folder names taken as it (the
 * household's own sorting wins); [core] libretro's name of the core that plays it on the Streamer
 * (`<core>_libretro_android.so`, the 32-bit ARM build: native/docs/retroarch.md's table); [dats] the
 * No-Intro or Redump dats that name its dumps, and [thumbnails] libretro-thumbnails' repositories of its
 * pictures, both in the order they are looked in.
 */
data class GameSystem(
    val key: String,
    val name: String,
    val maker: String,
    val core: String?,
    val extensions: List<String>,
    val folderOnly: List<String> = emptyList(),
    val aliases: List<String> = emptyList(),
    val status: Status = Status.PLAYS,
    val dats: List<Dat> = emptyList(),
    val thumbnails: List<String> = emptyList(),
    /** The core reads an .m3u of a game's discs (PCSX ReARMed). */
    val discs: Boolean = false,
)

/** A dat of libretro-database (metadat/<folder>/<name>.dat): No-Intro's for cartridges, Redump's for discs. */
data class Dat(val folder: String, val name: String) {
    val redump get() = folder == REDUMP

    companion object {
        const val NO_INTRO = "no-intro"
        const val REDUMP = "redump"
    }
}

object Systems {
    private fun noIntro(vararg names: String) = names.map { Dat(Dat.NO_INTRO, it) }

    val DISC_IMAGES = listOf(".cue", ".chd", ".iso", ".m3u")

    /** Kodyfin's table, in its order (the rows' order), with the cores of native/docs/retroarch.md. */
    val ALL: List<GameSystem> = listOf(
        GameSystem("nes", "NES", "Nintendo", "nestopia", listOf(".nes", ".unf", ".unif"), listOf(".zip"),
            listOf("Nintendo", "Famicom", "Nintendo Entertainment System"),
            dats = noIntro("Nintendo - Nintendo Entertainment System"),
            thumbnails = listOf("Nintendo - Nintendo Entertainment System")),
        GameSystem("fds", "Famicom Disk System", "Nintendo", "nestopia", listOf(".fds"), listOf(".zip"), listOf("FDS"),
            status = Status.BIOS),
        GameSystem("snes", "Super Nintendo", "Nintendo", "snes9x", listOf(".sfc", ".smc", ".swc", ".fig", ".bs"), listOf(".zip"),
            listOf("SNES", "Super Famicom", "Super NES"),
            dats = noIntro("Nintendo - Super Nintendo Entertainment System", "Nintendo - Satellaview", "Nintendo - Sufami Turbo"),
            thumbnails = listOf("Nintendo - Super Nintendo Entertainment System", "Nintendo - Satellaview", "Nintendo - Sufami Turbo")),
        // Every N64 core for 32-bit ARM recompiles with new_dynarec, which ended Kodi's whole process on the TV
        // (1 December 2026): left out until it is tried in Vesper (the coordinator, 8 December 2026)
        GameSystem("n64", "Nintendo 64", "Nintendo", "mupen64plus_next_gles3", listOf(".n64", ".z64", ".v64"), listOf(".zip"),
            listOf("N64"), status = Status.LATER, dats = noIntro("Nintendo - Nintendo 64"),
            thumbnails = listOf("Nintendo - Nintendo 64")),
        GameSystem("gb", "Game Boy", "Nintendo", "gambatte", listOf(".gb"), listOf(".dmg", ".gbc", ".zip"), listOf("GB", "Gameboy"),
            dats = noIntro("Nintendo - Game Boy", "Nintendo - Game Boy Color"),
            thumbnails = listOf("Nintendo - Game Boy", "Nintendo - Game Boy Color")),
        GameSystem("gbc", "Game Boy Color", "Nintendo", "gambatte", listOf(".gbc"), listOf(".gb", ".zip"), listOf("GBC", "Gameboy Color"),
            dats = noIntro("Nintendo - Game Boy Color", "Nintendo - Game Boy"),
            thumbnails = listOf("Nintendo - Game Boy Color", "Nintendo - Game Boy")),
        GameSystem("gba", "Game Boy Advance", "Nintendo", "mgba", listOf(".gba"), listOf(".zip"), listOf("GBA", "Gameboy Advance"),
            dats = noIntro("Nintendo - Game Boy Advance"), thumbnails = listOf("Nintendo - Game Boy Advance")),
        GameSystem("vb", "Virtual Boy", "Nintendo", "mednafen_vb", listOf(".vboy"), listOf(".vb", ".bin", ".zip"),
            dats = noIntro("Nintendo - Virtual Boy"), thumbnails = listOf("Nintendo - Virtual Boy")),
        GameSystem("pokemini", "Pokémon Mini", "Nintendo", "pokemini", listOf(".min"), listOf(".zip"), listOf("Pokemon Mini"),
            dats = noIntro("Nintendo - Pokemon Mini"), thumbnails = listOf("Nintendo - Pokemon Mini")),
        GameSystem("md", "Mega Drive", "Sega", "genesis_plus_gx", listOf(".gen", ".smd"), listOf(".md", ".bin", ".zip"),
            listOf("Megadrive", "Genesis", "Sega Genesis", "Sega Mega Drive"),
            dats = noIntro("Sega - Mega Drive - Genesis"), thumbnails = listOf("Sega - Mega Drive - Genesis")),
        GameSystem("sms", "Master System", "Sega", "genesis_plus_gx", listOf(".sms"), listOf(".zip"), listOf("Sega Master System", "SMS"),
            dats = noIntro("Sega - Master System - Mark III"), thumbnails = listOf("Sega - Master System - Mark III")),
        GameSystem("gg", "Game Gear", "Sega", "genesis_plus_gx", listOf(".gg"), listOf(".zip"), listOf("Sega Game Gear", "GG"),
            dats = noIntro("Sega - Game Gear"), thumbnails = listOf("Sega - Game Gear")),
        GameSystem("sg1000", "SG-1000", "Sega", "genesis_plus_gx", listOf(".sg"), listOf(".zip"), listOf("Sega SG-1000"),
            dats = noIntro("Sega - SG-1000"), thumbnails = listOf("Sega - SG-1000")),
        GameSystem("32x", "32X", "Sega", "picodrive", listOf(".32x"), listOf(".zip"), listOf("Sega 32X", "Mega Drive 32X"),
            dats = noIntro("Sega - 32X"), thumbnails = listOf("Sega - 32X")),
        GameSystem("megacd", "Mega CD", "Sega", "genesis_plus_gx", emptyList(), DISC_IMAGES, listOf("Sega CD", "Mega-CD"),
            status = Status.BIOS, discs = true),
        // PCSX ReARMed's own BIOS (HLE) needs no file; its dynarec was written for 32-bit ARM
        GameSystem("ps1", "PlayStation", "Sony", "pcsx_rearmed", emptyList(), DISC_IMAGES + listOf(".pbp", ".img", ".bin", ".mdf", ".toc"),
            listOf("PS1", "PSX", "PSOne", "PS One", "PlayStation 1", "Sony PlayStation"),
            dats = listOf(Dat(Dat.REDUMP, "Sony - PlayStation")), thumbnails = listOf("Sony - PlayStation"), discs = true),
        GameSystem("pce", "PC Engine", "NEC", "mednafen_pce_fast", listOf(".pce"), listOf(".zip"),
            listOf("TurboGrafx-16", "TurboGrafx 16", "PCE", "TG16"),
            dats = noIntro("NEC - PC Engine - TurboGrafx 16", "NEC - PC Engine SuperGrafx"),
            thumbnails = listOf("NEC - PC Engine - TurboGrafx 16", "NEC - PC Engine SuperGrafx")),
        GameSystem("pcecd", "PC Engine CD", "NEC", "mednafen_pce_fast", emptyList(), listOf(".cue", ".chd", ".ccd", ".m3u"),
            listOf("TurboGrafx-CD", "PCE CD"), status = Status.BIOS, discs = true),
        GameSystem("ngp", "Neo Geo Pocket", "SNK", "race", listOf(".ngp", ".ngc", ".ngpc", ".npc"), listOf(".zip"),
            listOf("Neo Geo Pocket Color", "NGP", "NGPC"),
            dats = noIntro("SNK - Neo Geo Pocket Color", "SNK - Neo Geo Pocket"),
            thumbnails = listOf("SNK - Neo Geo Pocket Color", "SNK - Neo Geo Pocket")),
        GameSystem("wswan", "WonderSwan", "Bandai", "mednafen_wswan", listOf(".ws", ".wsc", ".pc2"), listOf(".zip"), listOf("WonderSwan Color"),
            dats = noIntro("Bandai - WonderSwan Color", "Bandai - WonderSwan"),
            thumbnails = listOf("Bandai - WonderSwan Color", "Bandai - WonderSwan")),
        // Arcade games are zip sets named as FinalBurn Neo knows them (sf2.zip): the zip is the game
        GameSystem("arcade", "Arcade", "Arcade", "fbneo", emptyList(), listOf(".zip", ".7z"),
            listOf("Arcades", "Recreativas", "MAME", "FBNeo", "FinalBurn Neo", "FBA", "Neo Geo"),
            thumbnails = listOf("FBNeo - Arcade Games", "MAME")),
        GameSystem("a2600", "Atari 2600", "Atari", "stella", listOf(".a26"), listOf(".bin", ".zip"), listOf("2600", "Atari VCS"),
            dats = noIntro("Atari - 2600"), thumbnails = listOf("Atari - 2600")),
        GameSystem("a7800", "Atari 7800", "Atari", "prosystem", listOf(".a78"), listOf(".bin", ".zip"), listOf("7800"),
            dats = noIntro("Atari - 7800"), thumbnails = listOf("Atari - 7800")),
        GameSystem("lynx", "Atari Lynx", "Atari", "handy", listOf(".lnx"), listOf(".lyx", ".o", ".zip"), listOf("Lynx"), status = Status.BIOS),
        GameSystem("jaguar", "Atari Jaguar", "Atari", null, listOf(".j64", ".jag"), listOf(".zip"), listOf("Jaguar"), status = Status.CANNOT),
        GameSystem("vectrex", "Vectrex", "GCE", "vecx", listOf(".vec"), listOf(".bin", ".zip"),
            dats = noIntro("GCE - Vectrex"), thumbnails = listOf("GCE - Vectrex")),
        // The computers and the engines want a keyboard or a mouse: later
        GameSystem("zx", "ZX Spectrum", "Sinclair", "fuse", listOf(".tzx", ".z80", ".szx", ".rzx", ".scl", ".trd"),
            listOf(".tap", ".sna", ".dsk", ".zip"), listOf("Spectrum", "Sinclair ZX Spectrum", "ZX"), status = Status.LATER),
        GameSystem("cpc", "Amstrad CPC", "Amstrad", "cap32", listOf(".cdt", ".cpr"), listOf(".dsk", ".sna", ".tap", ".zip"),
            listOf("Amstrad", "CPC"), status = Status.LATER),
        GameSystem("msx", "MSX", "MSX", "fmsx", listOf(".mx1", ".mx2"), listOf(".rom", ".dsk", ".cas", ".zip"), listOf("MSX2"),
            status = Status.BIOS),
        GameSystem("c64", "Commodore 64", "Commodore", "vice_x64", listOf(".d64", ".t64", ".prg", ".g64", ".x64", ".p00", ".d71", ".d81"),
            listOf(".crt", ".tap", ".zip"), listOf("C64", "Commodore"), status = Status.LATER),
        GameSystem("amiga", "Amiga", "Commodore", "puae", listOf(".adf", ".adz", ".dms", ".ipf"), listOf(".hdf", ".lha", ".zip"),
            listOf("Commodore Amiga"), status = Status.BIOS),
        GameSystem("dos", "DOS", "PC", "dosbox_pure", listOf(".dosz"), listOf(".zip", ".exe", ".com", ".bat", ".iso", ".img", ".conf"),
            listOf("MS-DOS", "MSDOS", "PC"), status = Status.LATER),
        GameSystem("scummvm", "ScummVM", "ScummVM", "scummvm", listOf(".scummvm"), status = Status.LATER),
        GameSystem("doom", "Doom", "id Software", "prboom", emptyList(), listOf(".wad", ".iwad", ".pwad"), status = Status.LATER),
        GameSystem("pico8", "PICO-8", "Lexaloffle", "retro8", listOf(".p8", ".p8.png"), aliases = listOf("PICO8", "Pico 8"),
            status = Status.LATER),
        // Beyond the Streamer: their games stay in their folders, never listed
        GameSystem("psp", "PSP", "Sony", null, listOf(".cso"), listOf(".iso", ".pbp", ".chd"), listOf("PlayStation Portable"), status = Status.CANNOT),
        GameSystem("nds", "Nintendo DS", "Nintendo", null, listOf(".nds"), listOf(".zip"), listOf("DS", "NDS"), status = Status.CANNOT),
        GameSystem("n3ds", "Nintendo 3DS", "Nintendo", null, listOf(".3dsx"), listOf(".3ds", ".cia", ".cci", ".cxi"), listOf("3DS"),
            status = Status.CANNOT),
        GameSystem("saturn", "Saturn", "Sega", null, emptyList(), DISC_IMAGES + listOf(".ccd", ".mds", ".bin"), listOf("Sega Saturn"),
            status = Status.CANNOT),
        GameSystem("dreamcast", "Dreamcast", "Sega", null, listOf(".cdi", ".gdi"), listOf(".chd", ".cue", ".m3u"), listOf("Sega Dreamcast"),
            status = Status.CANNOT),
        GameSystem("gamecube", "GameCube", "Nintendo", null, listOf(".gcm"), listOf(".iso", ".gcz", ".rvz", ".wia", ".ciso"),
            listOf("Nintendo GameCube", "NGC"), status = Status.CANNOT),
        GameSystem("wii", "Wii", "Nintendo", null, listOf(".wbfs"), listOf(".iso", ".gcz", ".rvz", ".wia", ".ciso", ".wad"),
            listOf("Nintendo Wii"), status = Status.CANNOT),
        GameSystem("ps2", "PlayStation 2", "Sony", null, emptyList(), listOf(".iso", ".chd", ".bin", ".cue"), listOf("PS2"),
            status = Status.CANNOT),
    )

    val BY_KEY: Map<String, GameSystem> = ALL.associateBy { it.key }

    /** The consoles Juegos plays, by name: those the phone's page offers when it asks which console a file is for. */
    val PLAYABLE: List<GameSystem> by lazy { ALL.filter { it.status == Status.PLAYS && it.core != null }.sortedBy { fold(it.name) } }

    /** A name compared loosely: no accents, no case, letters and digits only (Kodyfin's _fold). */
    fun fold(text: String): String {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFKD)
        val out = StringBuilder(plain.length)
        for (char in plain.lowercase()) if (char.isLetterOrDigit()) out.append(char)
        return out.toString()
    }

    private val byFolder: Map<String, GameSystem> = buildMap {
        for (system in ALL) for (name in listOf(system.name, system.key) + system.aliases) putIfAbsent(fold(name), system)
    }

    /** Extensions only one system takes say it wherever a file is. */
    val UNIQUE: Map<String, GameSystem> = ALL.flatMap { system -> system.extensions.map { it to system } }
        .groupBy({ it.first }, { it.second }).filterValues { it.size == 1 }.mapValues { it.value.first() }

    /** The system a folder of Juegos stands for, by its name, an alias or the code's name. */
    fun ofFolder(name: String): GameSystem? = byFolder[fold(name)]

    /** The order Juegos' rows follow. */
    fun order(key: String): Int = ALL.indexOfFirst { it.key == key }.let { if (it < 0) Int.MAX_VALUE else it }
}
