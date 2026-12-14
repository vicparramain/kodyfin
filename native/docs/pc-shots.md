# Seeing Vesper on the PC

While the TV is busy (the household watches it), Vesper's screens can be drawn on the computer: the app's
own composables at the TV's 1920x1080, with Vesper's scale (1 dp is 1 px), in Vesper Home's themes (Mono, the
household's, unless others are asked for), with invented titles and painted pictures. Look at them after every visual change, before the TV.

```bash
python native/tools/shots.py                         # the suite: every screen, in Mono
python native/tools/shots.py ajustes --themes all     # one screen in the eight themes
python native/tools/shots.py inicio serie            # some screens of the suite
python native/tools/shots.py serie --keys "down down right*3"   # your keys on one screen
python native/tools/shots.py --list                  # the screens
python native/tools/shots.py ajustes --cost --keys "down*12 up*12"   # what composing costs, no shots
```

The PNGs go to `native/captures/shots/` (git ignores `captures/`), named `<screen>-<shot>-<theme>.png`, and
`captures/shots/index.html` shows each shot's themes side by side. Options: `--themes ember,mono` (or `all`),
`--settle 600` (what each key lets pass, in ms), `--clean` (empty the folder first).

Without the script: `cd native && ./gradlew.bat testDebugUnitTest -Pshots` (the suite),
`-Pshots.only=inicio,buscarFaro` (some of its tests), `-Pshots.screen=serie "-Pshots.keys=down down"`
(keys), and `-Pshots.themes`, `.settle`. Without `-Pshots` the tests leave the shots out, so
`testDebugUnitTest` takes no longer than before.

`--cost` (`-Pshots.cost`, `shots/PaneCost.kt`) takes no shots: it plays the keys on one screen six times (the first two
warm the JVM) and times Compose's own trace marks, every composable's start and end, frame by frame for 40 frames after
each key. It prints, for each key, what the key's own frame composed, the worst frame and all of it, then every
composable's own time (its modifiers and inline layouts included), its time with what it calls, and its calls, per key.
The PC is about 33 times quicker than the Streamer at this (Ajustes' Reposo: 5.9 ms here, 170 to 190 ms on the TV,
14 December 2026), but what costs most here costs most there. A worst frame over 0.5 ms here is a stop on the TV.

### How long it takes

On this PC (8 December 2026, other agents building at the same time), a run is Gradle's start and checks
(20 to 70 s), the Kotlin that changed (about 30 s for a change in the app, a few seconds in the tests,
five minutes after merging a day of main), Robolectric's start and its first screen (10 to 30 s), then
the screens: 0.1 to 1 s a key and 0.2 to 1 s a shot (Persona's and Rejilla's keys up to 3 s, their frames
costing more). The whole suite, 183 shots in three modes, took 3 to 4 min (186 and 249 s, nearly all of
it in the tests) and up to 10 min while other agents' builds held the memory (573 s). Persona, Rejilla
and Inicio take longest (20 to 100 s each for their three modes, by the PC's load), the others under
20 s; four screens in one mode, Gradle warm, 95 s; one screen alone 30 to 50 s (timed in the three modes of the tvOS look; a run is now Mono alone
unless `--themes` asks for more, and `--themes all` takes eight times the screens' part).

## How it works

`app/src/test/java/com/vesper/tv/shots/`:

| File | What it holds |
|---|---|
| `ShotTest.kt` | Robolectric with its native graphics (Skia, as Android draws) at `w960dp-h540dp-xhdpi` in Spanish, Compose's test rule with the clock held, the keys through the activity as Android delivers them, and Roborazzi's capture of the whole screen (dialogs included). |
| `Screens.kt` | Each screen through the content function the app calls once its data has come (`InicioContent`, `FichaContent`, `MiListaContent`...), layered as `MainActivity` layers it: `VesperTheme`, the look, `Board`, the place, and the cards' menus over it (`CardMenuHost`; the `menu` screens). |
| `Fakes.kt` | The household of the shots: films, series, episodes, people, rows, Mi lista, a search, a career, a grid. All invented: never a title, id, name or picture of the server's. |
| `Pictures.kt` | Coil's loader for the shots: every web address is painted (a landscape for backdrops, cards and stills, a poster with its title, a logo cut to its words, a silhouette for people, a banner for apps) at the size the screen asks for. Nothing is downloaded. |
| `PlayerShot.kt` | The player's controls (`PlayerControls`) over a painted frame: a `Playback` never started, its film set by hand, and a stand-in for ExoPlayer that tells a place and a length. |
| `EndShot.kt` | The end panel (`EndPanel`) over a painted frame, its state set by hand as its read ahead sets it from Jellyfin: a film rated Me gusta with Más como esta (`fin`), and a series' last episode, the rating alone (`fin-serie`). |
| `LoadingShots.kt` | The loading mark (`ui/look/Loading.kt`): alone in its three sizes, OK starting a wait and ending it (`marca`, its strip showing nothing until 400 ms); the player waiting (`PlayerWait`) before the next episode's first frame on its cover (`espera`) and stalled mid-play over a painted frame (`espera-carga`); and pages before their data, given `loading` as their screens give it (`ficha-carga`, `serie-carga`, `persona-carga`, `milista-carga`, `rejilla-carga`, and `buscar-ia` while Gemini answers). |
| `Device.kt` | Ajustes' device, through Robolectric's PackageManager: invented apps with a TV entry and a painted banner (Aplicaciones; Filmin's package, so Mis servicios finds that service's app on), and Android's settings pages answering as the Streamer's do (Ajustes de Android). |
| `Suite.kt` | The suite: each screen at rest and after the keys that show its other parts. |
| `Keys.kt` | One screen and the keys from the command line. |

The app's code only had to open its content functions to the tests (`private` to `internal`) and let a
series' page take its episodes (`FichaContent(..., episodes = ...)`, empty by default). A page's marks
(Mi lista, Valorar, Marcar como vista) come as `FichaScreen` makes them (`rememberPageMarks`), from the
invented page's; Inicio has the day's AI rows as `Server.inicio` places them (Elegidas para ti and a
themed row, the picks' reasons), written by hand rather than asked of Gemini.

### Plans

A shot is taken after a plan of words, played in each mode from a fresh screen:

| Word | Does |
|---|---|
| `up` `down` `left` `right` `ok` `back` `menu` | the key, then 900 ms (`--settle`): the longest move, fade and the hero's rest |
| `hold` | OK held as the remote holds it (a card's menu): pressed, repeated every 50 ms from 400 ms, let go at 700 ms, then the settle |
| `right*3` | three times |
| `right@0,60,120,200` | the key, and shots 0, 60, 120 and 200 ms after it, with a strip of them (`...-strip-<mode>.png`) |
| `shot`, `shot:name` | a shot now |
| `wait:15s` | the clock runs on, no key (`wait:600`, `wait:600ms`) |
| `frames:name@0,150,300` | shots 0, 150 and 300 ms from now, and their strip |
| `settle:400` | what each key lets pass from here on |

`--keys` takes a shot at the start and after every key (`serie-03-down-mono.png`). The clock moves
only as the plan says, one 16 ms frame at a time (Compose's clock and Android's looper together), so a
shot 120 ms after a key shows the animation at 120 ms, every time. Two things run on the PC's time
instead, and the harness waits for them so a shot shows the screen as the TV would:

- Kotlin's background threads (`Dispatchers.IO` and `Default`: Ajustes reading the device, a page's
  files). Before a `shot` (not before a key's frames, whose times stay exact) the run lets frames pass
  while one of them works, at most 5 s of the PC's, then 600 ms of the plan's after one was last seen
  working, for what it brought to come in: Mis servicios' rows, read after a key's 900 ms had passed,
  were once shot halfway through their fade. It says so when it waited over a second of the PC's:
  `waited 3012 ms for background work: <what it was doing>`.
- What changes outside a composition (a state the plan or an effect sets). Each frame tells Compose of
  it, as Android's main thread does on the TV; without that, a test after Inicio's drew nothing for its
  first seconds, as Compose's own notice was left waiting by the test before.

The keys go to the activity as the remote's do, with the window out of touch mode as a TV's always is, and
an arrow the app leaves goes through Android's own focus search (ViewRootImpl's), so a key does here what
it does on the TV. The run says where the focus is as each screen opens and after each key (the words
inside the focused element, else "(no words)", and its box on the 1920x1080 screen), when nothing took
the key, and the PC's seconds since the test began:

```
  open serie-mono: Seguir con T2 · E4 at 168,370 303x64 (0,3 s)
  focus serie-08-left-mono: Seguir con T2 · E4 at 168,370 303x64 (1,0 s)
  focus serie-09-down-mono: Temporada 2 at 340,470 168x44 (1,0 s)
  focus serie-10-down-mono: (no words) at 168,536 352x198 (1,3 s)
  shot serie-episodios-mono.png (1,5 s)
  focus persona-02-down-mono: (no words) at 168,850 128x192 (the key went nowhere) (5,9 s)
```

A key that went nowhere did nothing in the app either: Compose's own focus search found nothing that way.
Read the focus lines before the pictures: a plan whose first key is lost shows every later shot one step
off.

To add a screen: its entry in `Screens.kt` (name, place, a line saying what it is, its content), its data
in `Fakes.kt`, and its plan in `Suite.kt`.

## What it shows and what it cannot

It draws the app's own composables, fonts (Manrope; Instrument Serif, in the debug build alone, for the
invented titles' logos), colours, scrims (`Baked`), focus rings, lifts and fades, with the focus moved by the same keys as on the TV. It cannot show:

- Video. The player's controls draw over a painted frame; no picture, no subtitles (libass), no sound,
  no refresh-rate switch. What depends on playback events (paused, a track change, the end panel) stays
  as the stand-in left it, and Audio y subtítulos lists no tracks: the stand-in has none.
- The real pictures. Every picture is painted: backdrops, posters and logos have the right sizes and
  places, not their real contents, brightness or transparency. A logo is its title in white.
- Going from one screen to another. Each screen is composed alone, its callbacks doing nothing: OK on a
  card or a place of the rail opens nothing, so a page's opening over Inicio, Back's return and the
  focus given back are not drawn (`MainActivity` does those).
- The server's answers, timing and failures. A screen gets its data at once; loading states and
  Jellyfin's errors are not drawn unless a screen is given them. Nothing reaches the server: there is no
  config, and every web address is painted. A pick in a page's trays (Valorar, Marcar como vista) would
  find no server and show the line that says it was not saved; the suite only opens them.
- The device: Inicio's apps are invented banners, and Ajustes' apps and Android's pages are stood in
  (`Device.kt`); everything else Ajustes reads from Robolectric's device, which has no display modes and
  no passthrough, so Reproducción says what such a device has, not what the TV has.
- Speed. The clock is virtual: an animation lands where its curve says, however long the PC takes, so
  dropped frames and jank never show. The TV's numbers stay with `tools/tvspike.py fluidity`.
- The TV's own look: its 4K upscale and sharpening, its panel's colours, its HDR. Skia draws on the CPU
  here and on the GPU there: antialiasing may differ by a pixel, and blur (`RenderEffect`) is the
  software one.

## The Android Emulator

Google's TV emulator runs on this PC without admin rights (WHPX answers `emulator -accel-check` as
usable): the AVD `vesper-tv`, Google TV's Android 14 image (`system-images;android-34;google-tv;x86`,
1920x1080 at 320 dpi, 2 GB of memory) in the portable SDK of `tools/gradle.ps1`. The image translates ARM
code (`ro.product.cpu.abilist=x86,armeabi-v7a,armeabi`, with `libndk_translation`), so the release APK
installs as it is. On 8 December 2026 it did not fit (C: left with 1.3 GB, five agents in 15.5 GB of
memory); on 9 December, with about 54 GB free and no agent running, it booted in 24 s with a window the
household drove from the PC's keyboard:

```bash
SDK="$LOCALAPPDATA/kodyfin-launcher-tools/android-sdk"
ANDROID_SDK_ROOT="$SDK" "$SDK/emulator/emulator.exe" -avd vesper-tv -gpu host -no-boot-anim -no-snapshot -port 5584
TVSESSION_TV=emulator-5584 python native/tools/tvspike.py install --yes --session emulador
adb -s emulator-5584 shell cmd locale set-app-locales com.vesper.tv --user 0 --locales es-ES
```

- `-gpu host` draws with the PC's graphics card and held; `swiftshader_indirect` crashed twice as Vesper's
  screen opened (launcher.md).
- The PC's keyboard reaches Android only with `hw.keyboard = yes` in the AVD's `config.ini` (it was `no`,
  and keys did nothing): the arrows, Enter for OK, Esc for Back (Android's fallback for Escape), Alt+Esc
  for Home. A change there needs the emulator started again.
- The image's Android is in English: `cmd locale set-app-locales` gives Vesper alone Spanish, as the TV
  shows it, and it lasts across boots.
- `TVSESSION_TV` sends tvspike.py's adb to the emulator, and a session of its own (`--session emulador`, a
  name no TV run picks as its newest) keeps its journal apart: a `restore` of the TV's session never
  replays the emulator's steps (`config`'s undo clears the config).
- Vesper there is not the home: making it so is the TV's ritual (`home apply`, three Google apps
  disabled). `am start -n com.vesper.tv/.MainActivity` brings it in front, and logcat's `VESPER_READY`
  says when it is.

Then `adb -s emulator-5584` presses keys (`input keyevent`) and captures (`exec-out screencap -p`), always
naming the emulator: the TV answers adb too. Vesper there has the household's server configured
(`tools/tvspike.py config`) and the dry run on (`content call --uri content://com.vesper.tv.dev --method
dryrun --arg on`, kept across updates): still never press OK on Seguir viendo or a play button, which
streams the household's files from the server.
