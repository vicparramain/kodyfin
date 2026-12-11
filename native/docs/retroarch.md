# RetroArch from Vesper: feasibility notes

**Decided on 8 December 2026: the recommendation below was taken.** Vesper embeds libretro with LibretroDroid
(0.14.0, from JitPack) and plays the games itself; RetroArch is never installed nor started. What was built and the TV
session's steps are in [spike.md](spike.md#juegos-phase-1-8-december-2026-built-not-yet-seen-on-the-tv). What follows
stays as the study that led there.

Notes only: nothing is installed. Today Kodyfin's Juegos plays games in Kodi's RetroPlayer, path A in
Kodyfin's retro study (docs/retro.md, in git history), with 38 cores on the TV. Vesper replaces Kodi, so games need
another player. The user's wish is "RetroArch… si consigues configurarlo a la perfección".

## Launching a game with its core, by intent

RetroArch's Android activity reads its start-up from the intent's extras. Its native code takes
`ROM`, `LIBRETRO`, `CONFIGFILE`, `IME`, `DATADIR`, `APK`, `SDCARD` and `EXTERNAL`
(`frontend/drivers/platform_unix.c`, read on 7 December 2026). Front ends such as ES-DE start games
this way.

```kotlin
val retroarch = "com.retroarch.ra32" // or com.retroarch: whichever the TV installs (see below)
startActivity(Intent(Intent.ACTION_MAIN)
    .setComponent(ComponentName(retroarch, "com.retroarch.browser.retroactivity.RetroActivityFuture"))
    .putExtra("ROM", "/storage/emulated/0/Juegos/Super Nintendo/game.sfc")
    .putExtra("LIBRETRO", "/data/data/$retroarch/cores/snes9x_libretro_android.so")
    .putExtra("CONFIGFILE", "/storage/emulated/0/Vesper/retroarch/retroarch.cfg")
    .putExtra("DATADIR", "/data/data/$retroarch")
    .putExtra("SDCARD", "/storage/emulated/0")
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
```

- **The game starts with no menu shown.** Leaving it through RetroArch's quick menu (Quit) finishes
  its activity, and Android brings Vesper back.
- **Which RetroArch.** The Streamer's userland is 32-bit, so it needs RetroArch's 32-bit build:
  `RetroArch_ra32.apk` from the libretro buildbot (`com.retroarch.ra32`), or the Play Store's
  RetroArch if Play serves its armeabi-v7a variant. Never RetroArch Plus, which is 64-bit only. After
  installing, check with `dumpsys package <pkg> | grep primaryCpuAbi`.
- **The cores' paths.** Cores live in RetroArch's private folder, which Vesper cannot list. It names
  them by libretro's convention (`<core>_libretro_android.so`). Whether `LIBRETRO` also takes a bare
  file name, as ES-DE passes it, is to try on the TV.
- **"Perfectly configured", without RetroArch's menus.** One `retroarch.cfg` of Vesper's, on shared
  storage, passed as `CONFIGFILE`:
  - `config_save_on_exit = "false"` (the file stays Vesper's);
  - `input_autodetect_enable = "true"`, and `joypad_autoconfig_dir` pointing at a folder Vesper fills;
  - `input_menu_toggle_gamepad_combo` set to L3+R3 or Select+Start, not the PS button (on some Google
    TV builds it goes to Android's Home);
  - `savestate_auto_save` and `savestate_auto_load = "true"` ("Seguir jugando");
  - `pause_nonactive = "true"`;
  - notifications and on-screen messages off;
  - the video driver and frame delay tuned per system.

  RetroArch needs All files access to read the file. The PC grants it once:
  `appops set <pkg> MANAGE_EXTERNAL_STORAGE allow`, as was done for Kodi.

## The DualSense, set up by itself

Android 13+ reports the pad as Sony's (054c:0ce6) with a proper key layout. RetroArch's autoconfig
repository has a profile for exactly that: `android/DualSense Wireless Controller (Android 13).cfg`.
Older `(Android 11)` and `(Google TV 12)` variants ship off by default.

With autodetect on and that profile in the autoconfig folder, pairing the pad is the only step. The
household pairs it once in Google TV's Settings › Remotes & Accessories, and the pad is mapped as
soon as it connects.

The profile ships with RetroArch's own set, which its online updater refreshes. Vesper can also copy
it into its own folder, so it never depends on an update.

## The armeabi-v7a cores worth having

These are the libretro buildbot's 32-bit ARM cores, judged for a Cortex-A55-class box.

| Systems | Cores | Verdict |
|---|---|---|
| NES, SNES, Master System, Mega Drive, Mega CD, 32X, Game Gear | Mesen or Nestopia; Snes9x (snes9x2010 if a heavy game stutters); Genesis Plus GX; PicoDrive (32X) | Full speed |
| Game Boy, Color, Advance | Gambatte or SameBoy; mGBA (gpSP has an ARM dynarec in reserve) | Full speed |
| PlayStation | PCSX ReARMed: its dynarec was written for 32-bit ARM | Full speed, the best fit here |
| PC Engine and CD, Atari 2600/7800/Lynx, Neo Geo Pocket, WonderSwan | Beetle PCE Fast, Stella, ProSystem, Handy, Beetle NeoPop, Beetle Cygne | Full speed |
| Arcade | FBNeo, MAME 2003-Plus | Most games |
| DOS, adventure games | DOSBox Pure, ScummVM | Fine |
| Nintendo 64 | Mupen64Plus-Next, ParaLLEl N64 | **Risky.** Both use new_dynarec on 32-bit ARM. On this TV that dynarec took Kodi's whole process down ("oops, branch at end of block with no delay slot", 1–2 Dec 2026); RetroArch's core is the same code. The interpreter is too slow for most games |
| Dreamcast, PSP | Flycast, PPSSPP | A few light games at best |
| DS, Saturn, PS2, GameCube | | Beyond a 32-bit box |

## Recommendation

RetroArch by intent works and reaches every core above. But "configured to perfection" means owning
RetroArch's configuration from outside it: a config file, a permission, autoconfig, and a quick menu
that still looks like RetroArch.

The cleaner road for Vesper is to **embed libretro** with a library such as LibretroDroid, the one
Lemuroid is built on:

- the same cores, loaded by Vesper itself;
- Vesper's own pause menu and save slots;
- the DualSense read straight from Android's InputDevice;
- no second app, no menus to hide.

It is worth a small spike of its own before deciding: one core (mGBA or PCSX ReARMed), one free game,
the DualSense, on the TV. Until then, Kodyfin's path A keeps playing.
