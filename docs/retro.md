# Retro games in Kodyfin: feasibility

Study of 1 December 2026, for later: nothing is built. The user's request: *"Cuando terminemos con TODO y se quede perfecto, me gustaría añadir juegos retro, sé que Kodi lo maneja, y me gustaría poder usar mi mando de la PS5 inalámbrico para poder jugarlos."* And, the same day: *"Ya lo he probado varias veces y antes de Android 14 funcionaba medio decente; después de Android 14 ha sido imposible hacerlo funcionar. Lo que quiero es simple: lista de juegos que pueda elegir, y jugar, nada de cosas extrañas de RetroArch."*

The designs are boards 136 to 146 in [docs/mockups](mockups/README.md).

## The answer

1. **Feasible, and one short test on the TV decides how.** No source blames Android 14 itself: Kodi already loads its emulator cores the way Android allows, and the sources point instead at a missing controller map in Kodi 21.0 and 21.1, at Android's storage rules, and, for emulator apps, at Google TV's 32-bit system without the folder picker. The TV now runs Kodi 22 RC2, which maps the DualSense by itself.
2. **Path A, the recommended one: Kodi plays the games (RetroPlayer).** The list, the game's page, the pause menu, the saves and the controller help are all Kodyfin's, in its look; OK on Jugar plays; the remote's Back, a held Options or (to check) the pad's PS button pauses. The official repository has 150 cores for Android ARM 32-bit on Kodi 21 and 151 on Kodi 22, covering the 8- and 16-bit consoles, the handhelds, PlayStation and arcade, which the Streamer's CPU should run at full speed (to measure).
3. **Path B, only if A fails on the TV: an emulator app started by intent.** Kodyfin keeps the list and the page; OK opens the game straight in the emulator, which draws its own pause menu; Back there, or Home, returns to Kodyfin. Lemuroid cannot be started with a game. The EX Plus Alpha emulators (NES.emu, MD.emu, GBA.emu…) can, with no setup, on Kodi 22. RetroArch can, hidden, but it is what the user turned down.
4. **Main risks:** whether RetroPlayer runs smoothly on the Streamer with our skin (Kodi's main loop must stay under one frame: the service and the skin go quiet while a game plays); the PS button, which Android may turn into Home; sound lag through the Frame and the Sonos Beam (the Frame's Game mode); where the games live (not the Jellyfin server).
5. **Not offered:** Nintendo 64 (its renderer needs Kodi 22's new path and more GPU than the Streamer has), Saturn, Dreamcast, DS and anything newer.

## The setup

| Part | What it is | Source |
|---|---|---|
| Device | Google TV Streamer: MediaTek MT8696, four Cortex-A55 cores up to 2.0 GHz, PowerVR GE9215 GPU, 4 GB of RAM, 32 GB of storage; one USB-C port for power, which takes a USB stick (exFAT) through a hub with power delivery | Android Authority (2024); 9to5Google (2024); Google's help on moving files; AFTVnews |
| System | Android TV 14 with a 32-bit userland: only Kodi's armeabi-v7a APK installs | CLAUDE.md, Testing on the TV |
| Kodi | 22 RC2 (Piers) sideloaded; Kodyfin keeps Kodi 21 (Omega) support | CLAUDE.md |
| Screen | 65" Samsung The Frame (2022): about 10.5 ms of input lag at 1080p 60 Hz in Game mode | T3 review |
| Sound | Sonos Beam Gen 2, through the TV's HDMI eARC | the household |

Kodi draws its interface at 1920×1080 on the Streamer and the TV scales it (spec, Visual system); a game is drawn into that same picture.

## Why games failed after Android 14, and whether it is fixable

What the sources show, in order of weight:

1. **The controller (Kodi 21.0 and 21.1).** In September 2024 Kodi's games developer (garbear) wrote on the forum that *"v21.1 is missing a default controller map"*, so a controller acted like a keyboard in games, and that the fix was in the Omega nightlies for 21.2, after work begun in January because *"Android's joystick support is literally so terrible"*. That fix is in Kodi 21 and 22 today: on Android Kodi maps the default controller itself from Android's standard gamepad keys (buttons, D-pad, triggers, sticks) and recognises a PlayStation pad, setting its look to `game.controller.ps.dualanalog` (`AndroidJoystickState.cpp`, `InitializeButtonMap` and `GetAppearance`). A new Android 14 device with a Kodi from before 21.2 made games look impossible.
2. **Storage (Android 11 and later).** An app reads files that are not pictures, video or music in shared storage only with *All files access* (`MANAGE_EXTERNAL_STORAGE`). Kodi asks for it (its manifest, 21 and 22); without it a folder of games on the device lists empty. Google TV shows it as the app's *Allow all the time* for files, and adb can grant it (`appops set --uid org.xbmc.kodi MANAGE_EXTERNAL_STORAGE allow`). Kodi's own folder and network shares never need it.
3. **Emulator apps on this kind of TV.** ES-DE's Android FAQ explains why most Google TV devices fail with emulators: they run a 32-bit Android, and Google's own TV products leave out the Storage Access Framework's folder picker (DocumentsUI), which most emulators need to be given their games. This is why emulator *apps* feel impossible here, whatever Kodi does.
4. **Missing BIOS files** could crash Kodi rather than say so (the same forum thread: *"Kodi should DEFINITELY not crash if they are missing"*). The cartridge systems' cores proposed below need none; the CD systems (Mega-CD, PC Engine CD) and Neo Geo do, so Kodyfin checks for the file before playing and says what is missing.
5. **Android 14 itself: no evidence.** Its *safer dynamic code loading* rule applies to apps targeting Android 14 and to code loaded by class loaders (*"such as a DEX, JAR, or APK file"*, Android's behaviour changes). Kodi loads each game add-on's native library by copying it from its add-ons folder into its private `special://xbmcaltbinaddons/` folder first (`CAddonDll::GetDllPath`, 21 and 22), the libretro wrapper and the core alike (`CGameClient::LibPath`, `CGameClientProperties::GetLibraryPath`). It is the same path `inputstream.adaptive`, a binary add-on from the same index for `android-armv7`, takes for the YouTube add-on behind Kodyfin's trailers. Android 10's W^X rule forbids `exec()` from the app's home, not this.

**Fixable: probably, on Kodi 22.** It is proven or ruled out by steps 1 to 8 of the TV checklist below: about twenty minutes with a free homebrew game in Kodi's own folder. If it plays, path A; if Kodi crashes, shows black or ignores the pad, path B.

## Path A: Kodi plays the games

### The cores for Android ARM 32-bit

Read from Kodi's official indexes on 1 December 2026 (`mirrors.kodi.tv/addons/omega/addons.xml.gz` and `…/piers/…`): 150 add-ons named `game.libretro*` for `android-armv7` on Kodi 21 (the wrapper `game.libretro` 21.0.11 and 149 cores) and 151 on Kodi 22 (wrapper 22.9.3), the same set as for 64-bit Android. Missing for ARM 32-bit, against Windows: gpSP (a fast GBA core) and RemoteJoy, and Parallel N64 on 21. On no Android build: Dolphin, LRPS2, MAME 2014 and 2015, HBMAME.

The core proposed per system (one each, so the household never picks an emulator; Ajustes can change it), with its versions on 21 and 22. *Network share* means the core reads a game straight from a share (`supports_vfs`); the others need the file on the device (Kodi says *"This game can only be played directly from a hard drive or partition"* otherwise), so Kodyfin copies such a game into its own folder the first time it is played.

| System | Core | 21 / 22 | Network share | On the Streamer (estimate, to measure) |
|---|---|---|---|---|
| NES / Famicom | Nestopia (`nestopia`) | 2.0.0.67 / .70 | yes | Full speed, light |
| Super Nintendo | Snes9x (`snes9x`) | 1.63.0.63 / .65 | yes | Full speed; Snes9x 2010 (`snes9x2010`) as the lighter fallback |
| Mega Drive, Master System, Game Gear, Mega-CD | Genesis Plus GX (`genplus`) | 1.7.4.85 / .87 | no | Full speed |
| 32X | PicoDrive (`picodrive`) | 2.05.0.63 / .65 | no | Full speed for most |
| Game Boy, Game Boy Color | Gambatte (`gambatte`) | 0.5.0.72 / .74 | yes | Full speed, light |
| Game Boy Advance | mGBA (`mgba`) | 0.11.0.58 / .62 | yes | Probably full speed; VBA Next (`vba-next`) if not (gpSP is missing here) |
| PlayStation | PCSX ReARMed (`pcsx-rearmed`) | 26.0.0.83 / .85 | no | Full speed: written for ARMv7 with its own recompiler; its built-in BIOS needs no file |
| Arcade | FinalBurn Neo (`fbneo`); MAME 2003-Plus (`mame2003_plus`) | 1.0.0.105 / .113; 0.0.1.103 / .112 | no | 1980s and early 1990s boards (CPS1, CPS2, Neo Geo) mostly full speed; a game's set must match the core's version |
| PC Engine / TurboGrafx | Beetle PCE FAST (`beetle-pce-fast`) | 1.31.0.69 / .71 | no | Full speed |
| Neo Geo Pocket | RACE (`race`) | 2.16.0.39 / .41 | no | Full speed |
| Atari 2600 / 7800 / Lynx | Stella (`stella`), ProSystem (`prosystem`), Handy (`handy`) | 8.0.0.86 / .93; 1.3.0.51 / .52; 0.97.0.50 / .51 | yes | Full speed |
| Nintendo 64 | Mupen64Plus-Next (`mupen64plus-nx`) | 2.8.0.68 / 3.0.0.70 | yes | Not offered: it renders with the GPU, which RetroPlayer can host only on Kodi 22 (its new `RPRendererFBO`; Kodi 21 has no such renderer), and the PowerVR GE9215 is a small GPU |
| Saturn, Dreamcast, DS, PSP | Beetle Saturn, Flycast, melonDS… | listed | — | Not offered: beyond the Streamer |

The estimates come from the CPU's class (four Cortex-A55 cores, the Chromecast with Google TV's class) and what these cores are known to need; the checklist measures them.

### Saves, rewind, shaders and filters on Android

- **Saves.** Kodi keeps savestates in `special://home/saves/<game file>/`, each a `.sav` and a `.jpg` screenshot (`SavestateDatabase.cpp`), so Kodyfin can show *Seguir jugando* with the picture of where you left, with no database. *Guardar automáticamente* (`gamesgeneral.enableautosave`) is on by default: *"Resume playing where you left off."* Kodi loads a save in two places only: the question it asks as a game starts with no emulator named, when the game has saves (*Select savestate*, with *New*: `CGameUtils::FillInGameClient`, `GUIDialogSelectSavestate`), and the in-game *Save / Load* window, which lists the saves with their screenshots (`DialogInGameSaves`, Kodi 20 on). No action, builtin or JSON-RPC call loads one (Kodi 22's player actions for games are Reset and the OSD).
- **Rewind** (`gamesgeneral.enablerewind`, off by default, 10 to 600 s) keeps every frame's state in memory, and its buffer has no limit (Kodi issue #29383, Kodi killed for memory): keep it off on a 32-bit device with 950 MB free.
- **Filters and shaders.** Kodi 21 offers two scalings only, nearest neighbour and linear (`DialogGameVideoFilter.cpp`, Omega). Kodi 22 adds shader presets from the `game.shader.presets` add-on, with GLSL presets for OpenGL ES (`ShaderPresetsGLSLP_GLES.xml`), and the Piers index has it for `android-armv7` (22.1.5). A CRT preset costs GPU time on every frame: to try on the TV, off by default.
- **Also in Kodi 22:** *sync to display* (`gamesgeneral.synctodisplay`, on by default), disc control for multi-disc games, RetroAchievements and cheats; Kodyfin would leave the last two out.

### What Kodyfin would draw

Kodi's game windows have no file in Kodyfin's skin today, on purpose (spec, Visual system: *MyGames, DialogGameControllers and the games' dialogs* are out of reach). With games they become ours:

- `VideoFullScreen.xml` is also the full-screen *game* window (`CGameWindowFullScreen`), so its video-only controls must hide for a game (`Player.HasGame`) and stay cheap every frame.
- `GameOSD.xml`, the pause menu (board 140): Kodi pauses the game while it is open (*"the OSD pauses the game"*, `GameWindowFullScreen.cpp`).
- `DialogSelect.xml` already exists; Kodi reuses it for the saves (board 141), the emulator choice, the video filter, the stretch mode and the rotation, so its game uses need checking, with a picture per save.
- `DialogGameControllers.xml`, for remapping a pad (board 144 is our help; the dialog is only for fixing a wrong map).
- Not needed: `MyGames.xml` (Kodi's file browser for games): Kodyfin lists the games itself.

### How Kodyfin plays a game

The plugin builds a `ListItem` for the game file with its game tag (`getGameInfoTag()`: `setTitle`, `setPlatform`, `setGenres`, `setYear`, `setGameClient`) and plays it (`xbmc.Player().play`). A missing core is installed first, the way the setup wizard installs add-ons (`InstallAddon`, its confirmation answered by Kodyfin).

- *Jugar,* a game with no saves: Kodyfin names the system's core (`setGameClient`), so Kodi asks nothing.
- *Continuar* and *Desde el principio,* a game with saves: Kodyfin names no core, so Kodi asks its *Select savestate* question, and the save names its own core. Kodyfin answers it itself (the newest save, or *New*), the question drawn hidden, as the setup wizard answers Kodi's install question; *Partidas guardadas* on the page shows the same choice in our look (board 139's row). To prove on the TV (checklist, step 7).

The service sees a game playing (`Player.HasGame`), keeps quiet while it does, and notes the play for *Seguir jugando*.

## Path B: an emulator app, started by intent

If Kodi cannot play games on the Streamer, Kodyfin can still keep the list and the page and hand the chosen game to an emulator app: Kodi's `StartAndroidActivity` with the app's package, `android.intent.action.VIEW` and the game's path.

- **Kodi 22 only.** Kodi 22 turns a path under `/storage/` into a `content://` address of its own file provider and lets the app read that file (`CXBMCApp::StartActivity`, `file_paths.xml`; *"[Android] Share files using FileProvider"*, December 2024). Kodi 21 has no file provider, and Android refuses `file://` addresses between apps.
- **The emulator needs no folder access** when it takes such an address: ES-DE lists the emulators that do (2600.emu, GBA.emu, GBC.emu, Lynx.emu, MD.emu, NES.emu, NGP.emu, PCE.emu, Swan.emu among them). Others want the folder picker that Google TV lacks.
- **Kodi cannot draw over another app.** There is no Kodyfin pause menu in path B: the emulator's own shows, and Kodyfin only says, as the game opens, how to come back (board 142).
- **Coming back.** Leaving through the emulator's menu (Back, then its exit) returns to Kodyfin, where Kodi was (the game's page). Home goes to the home app: Kodyfin itself with Kodyfin Home (the companion), else Google TV's launcher. Android freezes Kodi while the emulator runs, as with any app (spec, Aplicaciones).

The candidates, ranked by *a simple list, choose, play*:

| Rank | Candidate | Started with a game | What the household sees | Verdict |
|---|---|---|---|---|
| 1 | EX Plus Alpha emulators, one app per system (NES.emu, MD.emu, GBA.emu, GBC.emu, PCE.emu, NGP.emu, Lynx.emu, Swan.emu, 2600.emu) | Yes: a `VIEW` intent with the file provider's address (ES-DE's launch rules) | The game at once; Back opens a small menu with its exit; no library screens | The best fit. Run on 32-bit Android; GPL, paid on Google Play or built nightly on GitHub. Gaps: Snes9x EX+ is given its games through the folder picker in ES-DE's rules (to test with a file address), and the family has no PlayStation |
| 2 | RetroArch, 32-bit (`com.retroarch.ra32` from retroarch.com), hidden behind its intent (`ROM`, `LIBRETRO`, `CONFIGFILE` extras, ES-DE's rules) | Yes | The game at once; RetroArch's Quick Menu as the pause menu; its first setup (cores, storage access) is done in RetroArch's own menus | One app for every system, but it is what the user turned down; ES-DE calls Google Play's build problematic for launching |
| 3 | Other single-system apps (ePSXe for PlayStation, paid; M64Plus FZ for Nintendo 64) | Yes, by ES-DE's rules | Each its own look and menus | Only to fill a gap |
| — | Lemuroid | **No**: no intent starts a game (issue #803, open since August 2023); Daijishō's tracker reports that it only opens Lemuroid's home screen, and Console Launcher closed its request as unsupported | Lemuroid's own library | Out: it cannot be *chosen in Kodyfin and played* |

Daijishō-style launch templates (a package, an activity, the action, the data address and extras per system) are what Kodyfin would keep per system in path B, filled from ES-DE's rules.

## The DualSense on Google TV

- **Pairing** (Sony's guide, Android 12 or later): with the controller off, hold Create and then the PS button until the light bar blinks; then Google TV's *Mandos y accesorios › Vincular accesorio*. Kodyfin cannot pair Bluetooth itself; it explains the steps and opens Android's screen (board 143).
- **What Android reports** (AOSP's key layout for Sony's product `0ce6`, which needs the kernel's `HID_PLAYSTATION`): Cross `BUTTON_A`, Circle `BUTTON_B`, Square `BUTTON_X`, Triangle `BUTTON_Y`, L1 and R1, L2 and R2 as buttons *and* as `LTRIGGER`/`RTRIGGER` axes, the sticks and their clicks, the D-pad as `HAT` axes, Create `BUTTON_SELECT`, Options `BUTTON_START`, PS `BUTTON_MODE`, plus motion sensors. The touchpad is no gamepad button.
- **How Kodi sees it:** as Kodi's default controller, mapped by itself (above); the triggers' dual input is what tells Kodi it is a PlayStation pad, and it then ignores their digital half. `peripheral.joystick` (21.1.23 and 22.0.12 for `android-armv7`) has no DualSense map for Android, and needs none. Kodi's *Configurar mandos conectados* is only for correcting a map.
- **Which button is which in a game.** Board 144 puts each console's buttons where that console had them (on a Super Nintendo game Cross is B, Circle A, Square Y, Triangle X), as the household expects. Kodi carries the default controller over to each console's pad (`game.controller.snes` names its buttons `a`, `b`, `x`, `y`) through `peripheral.joystick`'s button maps; where its result differs, Kodyfin writes the pad's map for that console: checklist step 6.
- **The PS button.** Android sends `BUTTON_MODE`; when the app in front does not take it, Android's fallback turns it into **Home** (`Generic.kcm`: `BUTTON_MODE` falls back to `HOME`, `BUTTON_B` to `BACK`, `BUTTON_A` to `DPAD_CENTER`). In a game Kodi's keymap gives `guide` the pause menu (`joystick.xml`, `FullscreenGame`), so whether Kodi takes it first decides between *pause* and *leave to Home*: checklist step 6. Holding Options for a second also opens the pause menu.
- **Outside games** the pad moves around Kodyfin with Kodi's own keymap for pads (`joystick.xml`, `global`): Cross is OK (held, the item menu), Circle Back, Square the item menu, the D-pad and left stick move, and PS and Create open Inicio. Kodi's map also gives Options its *PlayerControls* window (which Kodyfin's skin leaves out), R3 the power menu and L3 a screenshot: Kodyfin's keymap sends those three to nothing, so a pad in a lap never turns the TV off.
- **Unknowns:** the touchpad as a pointer, rumble, a second pad for two players, the battery level (Kodi lists it only after 22, on master).

## The games: where they live, their pictures and data

- **Not on the Jellyfin server.** Jellyfin has no game library (its `CollectionType`: movies, tvshows, music, musicvideos, trailers, homevideos, boxsets, books, photos, livetv, playlists, folders), and the server is a friend's: Kodyfin never changes or requires anything there (hard rule).
- **Where (decided 1 December 2026):** one folder on the Streamer, *Almacenamiento interno › Juegos* (`/storage/emulated/0/Juegos`; on a computer's Kodi, `special://home/Juegos`: `kodyfin.games.library_root`), Kodi with *All files access*. It is the library and the drop zone at once: a folder per system named as people say them (NES, Super Nintendo, Nintendo 64, Game Boy, Game Boy Color, Game Boy Advance, Mega Drive, Master System, Game Gear, PlayStation, PC Engine, Arcade...; `kodyfin.games.SYSTEMS`, one table of system, folder, extensions and core), and its top level, where anything dropped is sorted. A file put in a system's folder is that system's (the user's sorting wins; other names such as SNES or PSX count too). Send Files to TV saves to Descargas (`/sdcard/Download`), read too, and only the games found there are ever touched. The TV's own page (*Enviar juegos*, another agent's) writes `<name>.part` at the top level and renames it whole. SMB shares and USB sticks: later, if wanted.
- **The intake** (service.kodyfin's `gamesservice.py`, the thinking in `kodyfin.games`): a pass at start, every five minutes while Kodi is idle, and at once when Juegos opens or Enviar juegos receives a file (`NotifyAll(service.kodyfin,games.scan)`); never while a game or a video plays. A file moves once its size and time have held 10 s (a renamed `.part` needs no wait), with a rename on the same storage, never a copy: by its extension, or its header where several systems share one (`.bin`, `.iso`, `.cue`'s data track, `.pbp`, `.md`, `.3ds`...), a zip by its one game, an arcade set by its name in FinalBurn Neo's or MAME 2003-Plus' DAT (`arcade.tsv.gz`, offline). A `.cue` moves with its tracks, a "(Disc N)" set gets its `.m3u` (PCSX ReARMed reads one). What it cannot sort stays where it is (said once for Juegos, never for Download); BIOS files stay too, noted in the log. Systems this device cannot run (PSP, DS, 3DS, Saturn, Dreamcast, GameCube, Wii, PS2, Jaguar) and those needing a BIOS (Lynx, Famicom Disk System, MSX, Amiga, Mega CD, PC Engine CD, Neo Geo sets) are sorted into their folder but never listed, and a plain toast says so. A missing core is installed from Kodi's repository while Juegos is on show, after a toast. `tvnight.py games add <folder>` sends the household's own games from a computer to Juegos' top level (one sorter: the service's).
- **Which games:** the household's own copies of games they own, and free homebrew; the repository, the boards and the tests never hold a game or a box, and tests use invented names.
- **Pictures and data.** Kodi has no game library (*"Kodi does not have a game-library yet"*, Kodi wiki) and no scraper for games. Two free sources without accounts: libretro's database (each game by the CRC of its file; its `metadat` folders give the release year, genre, developer, publisher and *maxusers*, the number of players) and libretro's thumbnails (per system, box fronts, title screens and in-game shots, named after the database's names). Kodyfin would fetch them on the device only, at drawn size, and keep them, as it does TMDb's posters. ScreenScraper, TheGamesDB and IGDB give more (plots, 3D boxes) but need an account or a key: later, if wanted.
- **How the plugin lists them.** The service writes an index (`games.json` in its profile: `kodyfin.games.make_index`) after each pass that changed Juegos; the Juegos page lists from it, never scanning on opening, and refreshes when a pass changed what it lists. One entry per game: a game's regional versions are grouped by their No-Intro tags, Spain's or Europe's standing for it, then the USA's, then Japan's, the others in the game's item menu; titles are cleaned ("Legend of Zelda, The - A Link to the Past (Europe)" is "The Legend of Zelda: A Link to the Past"; an arcade set takes its DAT's title). Pictures: later, from libretro's thumbnails. *Seguir jugando* reads `special://home/saves/` (path A) or Kodyfin's own record of what it launched (path B).

## Fit with Kodyfin

- **A place on the rail, not rows on Inicio** (built 1 December 2026). *Juegos*, a game pad (Lucide's gamepad-2, `tools/skin_assets.py rail`), after Mi lista: Buscar stays at the top and Ajustes at the bottom, Inicio, Mi lista and Juegos sit centred on the screen's middle (their tops 430, 508 and 586, 39 px higher than Inicio's and Mi lista's without Juegos). It shows while Juegos has something to list, a game whose core is in or a game that is a core of its own: the skin setting `kodyfin.games`, which service.kodyfin keeps, so the rail is drawn the same from Kodi's start. Juegos on show marks its own place, whatever it was opened from (RailGames), never Mi lista. Inicio stays about watching and keeps its frame budget (Performance: *Rows asleep away from the focus*); a *Seguir jugando* row on Inicio could come later as one of Ajustes › Inicio's switches, off by default.
- **The place** (boards 136 to 138, 146 in Claro) is a page of the video window, like Mi lista: a hero for the game in focus, *Seguir jugando* first (the last save's picture, the system, when), then one row per system, each card in the shape of that system's box (portrait for Mega Drive and NES, landscape for Super Nintendo, square for Game Boy Advance and PlayStation, the 4:3 screen for arcade), and *Todos los juegos*, the grid. Same keys as Inicio.
- **A game's page** (board 139): the box in its shape over the game's picture, the system, year, players, genre and studio, where it was left (the newest save's picture, when, the time played); *Continuar* (from the newest save) or *Jugar*, *Desde el principio*, *Partidas guardadas* and *Mando*; then its saves as a row and more of its system. In path B, a line says which app opens it.
- **The pause menu** (path A, boards 140 and 141, and the controller's help, 144): the player's look, dark in every mode, a side panel as the player's (768 px from 1152): *Seguir jugando*, *Guardar partida*, *Cargar partida*, *Mando*, *Reiniciar* and *Salir del juego* (the automatic save keeps the place). Back or Circle closes it and the game goes on.
- **Path B** (board 142): Kodyfin's own frame as the app opens (the game's box, *Abriendo en NES.emu*, how to come back), then the emulator, then Kodyfin on the game's page with *Seguir jugando* updated.
- **The remote and CEC while a game plays.** On Android the remote's keys reach Kodi as a keyboard's (`AndroidKey.cpp`: Back is Backspace, the centre key Return, Menu Menu), and in a game Kodi's keyboard keymap opens the pause menu with each of them and stops the game on a long Back (`keyboard.xml`, `FullscreenGame`; no fallback to the video's keys). The arrows do nothing there. The Frame's own remote reaches Kodi through CEC as the same Android keys. The pad's buttons never pass as keys (`XBMCK_LAST`): they go to the game.
- **Performance.** A game runs inside Kodi's main loop, so whatever slows that loop drops the game's frames. Kodi lets add-ons' calls that take the GUI lock through once a pass and sleeps up to 80 ms in each pass one waits (CLAUDE.md, Performance and the main-loop notes): one Python thread polling a window property during a game would make it stutter. So while `Player.HasGame` holds, the service reads only lock-free infolabels and does no background work (the daily pass already waits for nothing playing: a game must count), JellyCon stays at 1.0.2 (no poll), the screensaver never starts (Kodi starts none during playback), `VideoFullScreen.xml` shows nothing of the video's for a game, and the pause menu's controls are few. Rewind and shaders stay off until measured. `tools/fpsdiag.py` and `tvprobe.py` measure frame times on the TV as for Inicio.
- **Sound and lag.** The Frame needs its Game mode for a short lag (about 10.5 ms at 1080p in Game mode, T3); the sound goes through the Beam, whose delay is to judge by ear on the first session.

## Nintendo 64 on the Streamer

The user's partner wants Nintendo 64 most.

- **Kodi:** Mupen64Plus-Next (`game.libretro.mupen64plus-nx`, 2.8.0.68 on Kodi 21, 3.0.0.70 on 22) for ARM 32-bit; on Kodi 22's index also the older Mupen64Plus (2.8.0.24) and ParaLLEl N64, whose Android build is an old 1.0.0.53 (2.14.6 on Windows). All three draw with the GPU through GLideN64 (Angrylion is software, ParaLLEl's RDP needs Vulkan, which Kodi's game API cannot host) and use HLE for the RSP by default. The Streamer's four Cortex-A55 cores and PowerVR GE9215 are the class of the Chromecast with Google TV, where N64 emulation is known to be poor: expect a few light games playable at best, most slow.
- **What took Kodi down (TV, 1 December 2026):** the N64brew Game Jam 2024 on Mupen64Plus-Next. Kodi's log ended in the core's recompiler ("Starting R4300 emulator: Dynamic Recompiler … Init new dynarec … oops, branch at end of block with no delay slot"), Android's crash buffer showed SIGABRT, "FORTIFY: pthread_mutex_lock called on a destroyed mutex" in the joystick add-on's thread. The recompiler (new_dynarec, Ari64's, in all three cores above) runs `DebugMessage(..., "oops, branch at end of block with no delay slot"); exit(1);` (new_dynarec.c, mupen64plus-libretro-nx's develop) when a block it compiles runs to its length limit on a branch: the core ends Kodi's whole process, and the joystick thread then aborts on a mutex exit() had destroyed. Blocks so long come from modern compilers' code: the jam is libdragon's (its IPL3 reads "Libdragon IPL3 Coded by Rasky"), loaded at run time; the cartridges Nintendo licensed were built with SGI's and Nintendo's compilers, and the recompiler was tuned on them for a decade on ARM. The cached interpreter (portable C) has no such exit.
- **Kodyfin's rule (agent/retro3):** before each start Juegos sets the core's CPU core (`kodyfin.games.core_options`): the recompiler for a cartridge that boots with one of Nintendo's IPL3 (the sums mupen64plus' cic.c knows) and names a region, which the household's own games need for speed; the cached interpreter for anything else (homebrew, the jam, a 2020 libdragon ROM with a copied IPL3 but no region). A start on the recompiler is noted (`games-start.json`) until it ends; if Kodi goes down with it, the service finds the note as Kodi starts again, plays that game on the interpreter from then on (`games-unsafe.json`) and says so once ("… cerró Kodyfin: la próxima vez arrancará en modo seguro").
- **The other options, kept as they are:** RDP GLideN64 (the only GPU renderer Kodi can host here), RSP HLE (fast; commercial games use Nintendo's microcodes, which it knows), threaded renderer off. ParaLLEl N64 brings nothing: its Android build is old and has the same recompiler. Free homebrew made with libdragon draws with its own microcode, which HLE cannot run: such games may start on the interpreter and still show little (the TV session tries the RSP's LLE, cxd4, on the jam); they say nothing of how a commercial game plays.
- **The TV session (agent/retro3's tools; never with the household watching):**
  1. `python tools/tvnight.py kodi --yes`: the add-ons from main (agent/retro3 merged), a clean restart.
  2. `python tools/tvnight.py games apply --yes --with n64`: the second free ROM, Ryzee119's N64 Controller Test (MIT, plain 2020 libdragon code), into Juegos › Nintendo 64.
  3. `python tools/tvnight.py games n64`, then with `--yes` (it installs the newer dev bridge itself if the old one refuses the core's options). Four cases, each started, watched for Kodi's process going (a crash is told by `logcat -b crash`, and Kodi started again), captured and stopped: the jam through Juegos (the interpreter by Kodyfin's rule); the pad test with the recompiler forced; the pad test through Juegos; the jam on the interpreter with the RSP on cxd4. Mupen64Plus-Next's options are put back after each (and by `games restore --yes`). The verdict: the pad test alive on the recompiler means the recompiler works here and the jam's crash is that ROM's; if it too takes Kodi down, the recompiler is not usable on this TV and every N64 game should get the interpreter (or plan C).
  4. With one of the household's own cartridge dumps (`tvnight.py games add <folder>`): a minute of it from Juegos (the recompiler, by the rule): is it full speed, does Kodi stay up.
- **If Kodi cannot do N64 here reliably: plan C for N64 alone.** RetroArch 32-bit (`com.retroarch.ra32`, the buildbot's armeabi-v7a APK, the user's OK) with Mupen64Plus-Next and its per-game options (`config/Mupen64Plus-Next/<game>.opt`, the interpreter for homebrew), started by Kodyfin with the game (StartAndroidActivity with its ROM, LIBRETRO and CONFIGFILE extras, as Plan C below), its menus hidden, Back closing it: a core's exit then ends RetroArch, not Kodyfin, and Kodi comes back to the front. ParaLLEl's Vulkan RDP and RSP could draw libdragon homebrew there if the GPU's Vulkan carries it; commercial games still want the recompiler and the same CPU.

## Plan C: RetroArch, configured so nobody meets it

The user's fallback if Kodi cannot play ("configurar un RetroArch en Android listo para usar"). Prepared, not built:

- **Which build:** RetroArch's own 32-bit APK, `RetroArch_ra32.apk` (package `com.retroarch.ra32`), from `buildbot.libretro.com/stable/1.22.2/android/` (checked 1 December 2026), installed with `adb install` with the user's OK. Not Google Play's (ES-DE: it lacks cores and launches badly from frontends), and not the 64-bit one, which a 32-bit system cannot install.
- **Storage:** `appops set --uid com.retroarch.ra32 MANAGE_EXTERNAL_STORAGE allow`, so it reads the games' folder (`/storage/emulated/0/Juegos`, the same one Juegos lists).
- **Cores:** RetroArch keeps them in its private folder, which adb cannot write; its Online Updater fetches the `armeabi-v7a` builds (Nestopia, Snes9x, Genesis Plus GX, Gambatte, mGBA, Mupen64Plus-Next): one pass with the remote, two minutes, once. The same updater brings the controller profiles (the DualSense's autoconfig).
- **retroarch.cfg** (pushed to `/storage/emulated/0/Android/data/com.retroarch.ra32/files/retroarch.cfg` before its first start; RetroArch may rewrite it, so it is pushed again after the updater pass):

  ```
  menu_driver = "ozone"
  ozone_menu_color_theme = "1"
  rgui_browser_directory = "/storage/emulated/0/Juegos"
  savestate_auto_save = "true"
  savestate_auto_load = "true"
  input_menu_toggle_btn = "110"
  input_enable_hotkey_btn = "109"
  input_exit_emulator_btn = "108"
  quit_press_twice = "false"
  pause_nonactive = "true"
  video_smooth = "false"
  video_scale_integer = "false"
  aspect_ratio_index = "22"
  video_shader_enable = "false"
  video_threaded = "true"
  audio_latency = "64"
  ```

  Create (`109`, Android's `BUTTON_SELECT`) is the hotkey key: held with PS (`110`, `BUTTON_MODE`) it opens RetroArch's Quick Menu, held with Options (`108`, `BUTTON_START`) it quits back to Kodyfin; saves come and go by themselves; the picture keeps the core's aspect (`22`, core provided), unsmoothed and unshaded; threaded video and a 64 ms audio buffer for this CPU and the Beam. The values are RetroArch's documented options; the button codes are Android's key codes, as RetroArch reads them on Android: to check in the TV hour.
- **Launch from Kodyfin:** RetroArch takes a game by intent, its core and config as extras (ES-DE's rule for `com.retroarch.ra32`): `am start -n com.retroarch.ra32/com.retroarch.browser.retroactivity.RetroActivityFuture -e ROM <game> -e LIBRETRO /data/data/com.retroarch.ra32/cores/<core>_libretro_android.so -e CONFIGFILE /storage/emulated/0/Android/data/com.retroarch.ra32/files/retroarch.cfg`. The game starts directly; quitting ends the activity and Android returns to Kodi. From Juegos, Kodi's `StartAndroidActivity` takes the same component and extras (its parameters split on commas, so the extras' JSON goes in double quotes).

## Later: a catalogue of free games (design only)

The user's wish: "una lista infinita de juegos que poder descargar, sin que las descargas sean un blocker". Only what may be given away:

- **Sources:** an index Kodyfin keeps (a JSON file in the repository's Pages site, reviewed by hand): free homebrew whose licence allows redistribution (GPL, MIT, Zlib, CC BY, CC BY-SA; freeware only with the author's written permission to redistribute), from the authors' own pages and releases (GitHub releases, itch.io pages the author marks free, the N64brew Game Jam entries), and archive.org items only where the rights holder released them. Never a ROM site, never scraping, never a commercial game; the household's own copies stay in their folder.
- **Each entry:** title, system, author, licence (shown on the card's line and the game's page), size, SHA-256, source page, a picture from the author's page.
- **No waiting:** *Catálogo* is a row of Juegos; OK on a game not yet here starts its download in the service's background work (Background work's rules: one at a time, a pause before each, never during playback) and the card shows its progress; the game joins its system's row when it is in, checked against its SHA-256. Nothing blocks the list.
- **Antstream Arcade** (a legal subscription of licensed retro games): a retailer lists it for Android TV devices and Samsung TVs from 2021, which would put it on the Frame itself; Google's TV quality rules ask for 64-bit builds from August 2026 while 32-bit devices stay served. To check on the TV: whether Google Play offers it to the Streamer, and whether the DualSense works in it. In Kodyfin it would sit as an app (Aplicaciones) or a service of Mis servicios, never inside Juegos' own lists.

## Risks and unknowns: the first TV session, in order

Ask the household first (the TV is shared); Kodi in front; the session's backup and undo as `tools/tvnight.py` does. Nothing writes to the Jellyfin server or Trakt.

1. **Read the device:** `getprop ro.product.cpu.abilist` (32-bit), whether `com.android.documentsui` is installed (the folder picker emulators need), Kodi's `appops get org.xbmc.kodi MANAGE_EXTERNAL_STORAGE`, free storage.
2. **Pair the DualSense** (Create and PS, then *Vincular accesorio*); `dumpsys input` should show it with vendor `054c`, product `0ce6`.
3. **The pad in Kodyfin, no game yet:** Cross as OK, Circle as Back, the D-pad; the PS button (Kodi's Inicio, by its keymap, or Android's Home?); the touchpad (a pointer?).
4. **Install `game.libretro` and `game.libretro.nestopia`** from the official index through the dev bridge; Kodi's log should show the libraries cached into its private folder and loaded.
5. **Play a free homebrew NES game from Kodi's own folder** (async `PlayMedia`); the log's `GameClient: Loading`; picture, sound, speed.
6. **The pad in the game:** Kodi's log (*Setting appearance to game.controller.ps.dualanalog*); buttons and D-pad; Options held and PS (pause menu, or Home?); the remote's OK, Back and a long Back; Left and Right.
7. **Saves:** quit and look in `special://home/saves/<game>/` for the automatic `.sav` and its `.jpg`; start again with no core named (Kodi's *Select savestate*, answered by a `SendClick` on the newest save: does it resume there?) and with one named (no question, the game from its start).
8. **Decision:** if 4 to 7 work, path A; if Kodi crashes, draws black or ignores the pad, step 13.
9. **Speed:** a homebrew game each for Snes9x, Genesis Plus GX, mGBA and PCSX ReARMed; frame times (`tvprobe.py`), Kodi's CPU, any door sleep (`fpsdiag.py`), with the service and JellyCon as installed.
10. **Sound and lag** with the Frame's Game mode on and off, through the Beam.
11. **Kodi 22 extras:** a CRT preset from `game.shader.presets` (frame time), *sync to display*.
12. **Where games live:** a share (a network-capable core plays directly; a local-only one says so), a USB stick on a hub, a folder on the device with and without *All files access*.
13. **Path B, only if needed:** NES.emu (or GBA.emu) started by `StartAndroidActivity` with a game under `/storage/` (Kodi 22's file provider); straight into the game?; its Back and exit; Home (to Kodyfin or the launcher); Kodi as it was. Then Snes9x EX+ with the same kind of address.
14. **Two pads**, if a second one is at hand.

## The first TV hour (1 December 2026, 17:00)

Exact commands, from the `agent/retro` worktree, `.env` beside it. Ask the household first; Kodi in front (`python tools/dev.py front`). Every step writes its undo first; nothing reaches the Jellyfin server or Trakt.

1. **The user pairs the DualSense by hand** (no command): on the controller, with it off, hold Create and then PS until the light bar blinks; on the TV, Google TV's *Ajustes › Mandos y accesorios* and its entry to pair a remote or accessory (Google TV's settings: the gear at the top right of Google TV's home, or Kodyfin's Ajustes › Ajustes de Android), then *DualSense Wireless Controller*; the light bar stays lit once paired.
2. **Read the TV:** `python tools/tvnight.py games plan` (Kodi's all-files access, the games folder, the cores, Kodi's game settings).
3. **Kodyfin's Juegos on the TV:** this branch's six add-ons (main 5aeb703 merged, plus Juegos and the game OSD), one base as CLAUDE.md asks: `python tools/dev.py push plugin.video.kodyfin script.module.kodyfin service.kodyfin skin.kodyfin.tv screensaver.kodyfin script.kodyfin.setup --restart`. The TV runs an older main (38e8804, its skin held back for speed): the coordinator decides whether today's main goes with it; without this step the games still play (step 5 falls back to PlayMedia), with no Juegos list and no pause menu (Kodi then has no game OSD to open: a long Back quits).
4. **Apply:** `python tools/tvnight.py games apply --yes` (add `--with n64` for the N64 test): the six free games and their licences, the five cores through Kodi's installer, Kodi's game settings.
5. **The verdict:** `python tools/tvnight.py games verify --yes`: Nova the Squirrel starts through Juegos for eight seconds, Kodi's log is read, the game stops. *VEREDICTO: camino A* or *camino B (o C)*, with the log lines and a capture in the session folder.
6. **The user plays** (path A): `python tools/dev.py rpc Addons.ExecuteAddon '{"addonid":"script.kodyfin.devbridge","params":["async","ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=games,return)"]}'` opens Juegos; the user picks a game with the pad and plays. Back on the remote, PS or a held Options pauses; *Salir del juego* returns to the list.
7. **The checklist's remaining steps** (above): the pad's buttons in a game (step 6), saves (7), speed with each core (9), sound and lag with the Frame's Game mode (10), Kodi 22's shaders (11), N64 with the jam's game (`--with n64` first), two pads.
8. **Restore, if wanted:** `python tools/tvnight.py games restore --yes` (removes the games, disables the cores Kodi installed: Kodi cannot uninstall over JSON-RPC; Kodi's add-on browser can) and `python tools/dev.py push plugin.video.kodyfin skin.kodyfin.tv --restart` from main.

**Path B, if the verdict says so:** install NES.emu from Google Play on the TV (the user's account; a paid app) and open it once; then, through Kodi so its file provider shares the game: `python tools/dev.py rpc Addons.ExecuteAddon '{"addonid":"script.kodyfin.devbridge","params":["async","StartAndroidActivity(com.explusalpha.NesEmu,android.intent.action.VIEW,,file:///storage/emulated/0/Juegos/NES/nova.nes)"]}'`. It should open straight into the game; its Back opens its menu, whose exit returns to Kodyfin. Then GBA.emu with `240pee_mb.gba` the same way.

**Plan C, if B is no better:** with the user's OK, `adb install RetroArch_ra32.apk` (downloaded from the buildbot's 1.22.2 folder), `adb shell appops set --uid com.retroarch.ra32 MANAGE_EXTERNAL_STORAGE allow`, open RetroArch once and run its Online Updater (Core Downloader: Nestopia, Gambatte, mGBA; Update Controller Profiles), push the retroarch.cfg above with `adb push`, then `adb shell am start -n com.retroarch.ra32/com.retroarch.browser.retroactivity.RetroActivityFuture -e ROM /storage/emulated/0/Juegos/NES/nova.nes -e LIBRETRO /data/data/com.retroarch.ra32/cores/nestopia_libretro_android.so -e CONFIGFILE /storage/emulated/0/Android/data/com.retroarch.ra32/files/retroarch.cfg`. Undo: `adb uninstall com.retroarch.ra32`.

## Sources

Read on 1 December 2026.

- Kodi's official add-on indexes: [Omega](https://mirrors.kodi.tv/addons/omega/addons.xml.gz) and [Piers](https://mirrors.kodi.tv/addons/piers/addons.xml.gz).
- Kodi's source, branches [Omega](https://github.com/xbmc/xbmc/tree/Omega) and [Piers](https://github.com/xbmc/xbmc/tree/Piers): [AddonDll.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/addons/binary-addons/AddonDll.cpp), [GameClient.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/games/addons/GameClient.cpp), [GameClientProperties.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/games/addons/GameClientProperties.cpp), [AndroidJoystickState.cpp (Omega)](https://github.com/xbmc/xbmc/blob/Omega/xbmc/platform/android/peripherals/AndroidJoystickState.cpp) and [(Piers)](https://github.com/xbmc/xbmc/blob/Piers/xbmc/platform/android/peripherals/AndroidJoystickState.cpp), [ControllerIDs.h](https://github.com/xbmc/xbmc/blob/Piers/xbmc/games/controllers/ControllerIDs.h), [XBMCApp.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/platform/android/activity/XBMCApp.cpp), [file_paths.xml](https://github.com/xbmc/xbmc/blob/Piers/tools/android/packaging/xbmc/res/xml/file_paths.xml), [Share files using FileProvider](https://github.com/xbmc/xbmc/commit/563e283aa9c876f8da413690071405a4c463e076), [AndroidManifest.xml.in](https://github.com/xbmc/xbmc/blob/Piers/tools/android/packaging/xbmc/AndroidManifest.xml.in), [settings.xml](https://github.com/xbmc/xbmc/blob/Piers/system/settings/settings.xml), [joystick.xml](https://github.com/xbmc/xbmc/blob/Piers/system/keymaps/joystick.xml), [keyboard.xml](https://github.com/xbmc/xbmc/blob/Piers/system/keymaps/keyboard.xml), [AndroidKey.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/platform/android/activity/AndroidKey.cpp), [WindowTranslator.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/input/WindowTranslator.cpp), [DialogGameVideoFilter.cpp (Omega)](https://github.com/xbmc/xbmc/blob/Omega/xbmc/games/dialogs/osd/DialogGameVideoFilter.cpp) and [(Piers)](https://github.com/xbmc/xbmc/blob/Piers/xbmc/games/dialogs/osd/DialogGameVideoFilter.cpp), [SavestateDatabase.cpp](https://github.com/xbmc/xbmc/blob/Omega/xbmc/cores/RetroPlayer/savestates/SavestateDatabase.cpp), [RetroPlayer's renderers (Piers)](https://github.com/xbmc/xbmc/tree/Piers/xbmc/cores/RetroPlayer/rendering/VideoRenderers), [GameWindowFullScreen.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/cores/RetroPlayer/guiwindows/GameWindowFullScreen.cpp), [DialogGameOSD.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/games/dialogs/osd/DialogGameOSD.cpp), [DialogGameSaves.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/games/dialogs/osd/DialogGameSaves.cpp), [GameUtils.cpp](https://github.com/xbmc/xbmc/blob/Piers/xbmc/games/GameUtils.cpp), [InfoTagGame.h](https://github.com/xbmc/xbmc/blob/Omega/xbmc/interfaces/legacy/InfoTagGame.h), [Estuary's windows](https://github.com/xbmc/xbmc/tree/Piers/addons/skin.estuary/xml).
- [Kodi issue #29383](https://github.com/xbmc/xbmc/issues/29383): the rewind buffer has no memory limit.
- [peripheral.joystick's Android button maps](https://github.com/xbmc/peripheral.joystick/tree/Piers/peripheral.joystick/resources/buttonmaps/xml/android).
- Kodi's controller profiles: [game.controller.snes's layout](https://github.com/kodi-game/controller-topology-project/blob/master/addons/game.controller.snes/resources/layout.xml) (the controller topology project).
- Kodi forum, [*Trying to make games work in Kodi. Not succeeding.*](https://forum.kodi.tv/showthread.php?tid=378606&pid=3208461) (garbear, 1 to 4 September 2024).
- Kodi wiki: [Game management](https://kodi.wiki/view/Game_management), [Game add-ons](https://kodi.wiki/view/Game_add-ons).
- Android: [behaviour changes for apps targeting Android 14](https://developer.android.com/about/versions/14/behavior-changes-14), [Manage all files on a storage device](https://developer.android.com/training/data-storage/manage-all-files), [DualSense key layout](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/data/keyboards/Vendor_054c_Product_0ce6.kl), [Generic.kcm](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/data/keyboards/Generic.kcm), [64-bit apps for Google TV and Android TV](https://android-developers.googleblog.com/2025/08/64-bit-app-compatibility-for-google-tv-android-tv.html) (32-bit devices stay supported).
- PlayStation: [Use a DualSense with other devices](https://www.playstation.com/en-gb/support/hardware/pair-dualsense-controller-bluetooth/).
- The Streamer: [Android Authority](https://www.androidauthority.com/google-tv-streamer-processor-3468418/), [9to5Google](https://9to5google.com/2024/08/06/google-tv-streamer-specs-memory-storage-chip/), [Google's help: move files to a Google TV Streamer](https://support.google.com/chromecast/answer/13988807), [AFTVnews: exFAT drives, not NTFS](https://aftvnews.com/google-tv-streamer-supports-external-exfat-usb-drives-and-app-storage-but-not-ntfs-drives).
- The Frame (2022): [T3's review](https://www.t3.com/reviews/samsung-the-frame-2022-review).
- ES-DE: [Android documentation](https://gitlab.com/es-de/emulationstation-de/-/blob/master/ANDROID.md), [Android FAQ](https://gitlab.com/es-de/emulationstation-de/-/blob/master/FAQ-ANDROID.md) (*Why aren't most Android TV devices supported*), [launch rules](https://gitlab.com/es-de/emulationstation-de/-/blob/master/resources/systems/android/es_find_rules.xml) and [systems](https://gitlab.com/es-de/emulationstation-de/-/blob/master/resources/systems/android/es_systems.xml).
- Lemuroid: [issue #803, frontend and intent launching](https://github.com/Swordfish90/Lemuroid/issues/803); Daijishō: [issue #929](https://github.com/TapiocaFox/Daijishou/issues/929); Console Launcher: [issue #210](https://github.com/likeich/console-launcher/issues/210); Argosy: [platform limitations](https://github.com/rommapp/argosy-launcher/wiki/Platform-Limitations).
- [EX Plus Alpha emulators](https://github.com/Rakashazi/emu-ex-plus-alpha) (GPL-3.0; 32-bit and 64-bit Android).
- Jellyfin: [CollectionType.cs](https://github.com/jellyfin/jellyfin/blob/master/Jellyfin.Data/Enums/CollectionType.cs).
- libretro: [database metadata](https://github.com/libretro/libretro-database/tree/master/metadat), [thumbnails](https://github.com/libretro-thumbnails/libretro-thumbnails).
- RetroArch: [stable 1.22.2 for Android](https://buildbot.libretro.com/stable/1.22.2/android/) (`RetroArch_ra32.apk`), [nightly cores for armeabi-v7a](https://buildbot.libretro.com/nightly/android/latest/armeabi-v7a/).
- The free games: [Nova the Squirrel](https://github.com/NovaSquirrel/NovaTheSquirrel) (GPL-3.0), [µCity](https://github.com/AntonioND/ucity) (GPL-3.0-or-later, CC BY-SA 4.0), [Libbet and the Magic Floor](https://github.com/pinobatch/libbet) (Zlib), [240p Test Suite](https://github.com/pinobatch/240p-test-mini) (GPL-2.0), [N64brew Game Jam 2024](https://github.com/n64brew/N64brew-GameJam2024) (MIT); Tobu Tobu Girl (MIT, CC BY 4.0) is free on [itch.io](https://tangramgames.itch.io/tobutobugirl) only, to download by hand.
- Antstream Arcade's platforms: [a retailer's page](https://www.greenmangaming.com/games/antstream-arcade-annual-pass-pc/); Google's [TV app quality](https://developer.android.com/docs/quality-guidelines/tv-app-quality) (64-bit from August 2026).
