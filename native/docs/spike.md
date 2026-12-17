# Vesper, step 0: the spike

Vesper is the native Android TV app that will replace both Kodyfin (Kodi) and Google TV's launcher on
the household's Google TV Streamer. This step proves the risky parts before the full build. Nothing
in it has run on the TV yet: the TV script below runs each measurement, with the user present.

## What is built

`native/` is a Gradle project of its own (applicationId `com.vesper.tv`). It lived beside Kodyfin's add-ons and its
companion app until Kodi left the repo on 11 December 2026.

| Part | Where | What it proves |
|---|---|---|
| Inicio | `ui/Inicio.kt` | Compose for TV on the Streamer: a full-bleed hero (the focused card's backdrop, crossfaded after the focus rests), the apps row with the TV's banners, four Jellyfin rows (Seguir viendo, Siguientes episodios, Películas añadidas, Series) with focus lift and scale. Focused cards stay at the row's start, the focused row near the top third. |
| Glass | `ui/Glass.kt` | Six panels over a backdrop: plain tint, RenderEffect blur over a still backdrop, the same over a drifting backdrop, a CPU blur made once, Jellyfin's server-side blur. And a tinted panel over playing video (`player/PlayerScreen.kt`). |
| Player | `player/Playback.kt` | Media3 1.11.1 on Jellyfin's files as they are: platform decoders and passthrough first, Jellyfin's FFmpeg decoder (1.9.0+1) for DTS, libass through ass-media 0.5.1 (MKV fonts included), display-mode switching three ways, Pluto TV's stitched HLS. Every run writes one report. |
| Jellyfin | `jellyfin/Server.kt`, `Guard.kt` | The official SDK 1.9.4 (the first for the server's API 12.4.0). `Guard` lets reads (GET, HEAD) through, but not the routes that mark titles, set favourites or user data, or open a session socket; and of the writes only an allowlist (`Guard.WRITES`), each to one host. Jellyfin's writes the household approved on 8 December 2026 go to the configured server's host and port alone, under its path, with no query but the rating's `likes` and a play's `datePlayed` (one brought from Trakt): the playback reports (POST `/Sessions/Playing`, `/Sessions/Playing/Progress` and `/Sessions/Playing/Stopped`) and the marks (`jellyfin/Marks.kt`: POST and DELETE `/UserFavoriteItems/{itemId}`, `/UserPlayedItems/{itemId}` and `/UserItems/{itemId}/Rating`). A question to Gemini's `generateContent` route (the recaps) holds nothing of Jellyfin's. Everything else fails there: user data, capabilities, the socket, the legacy `/Users/{userId}/...` routes, any other POST, PUT or DELETE. Trakt's few writes go by POST to its own two hosts alone, with no query (see Trakt, below). The spike's own runs from the computer are never reported. |
| Benches | `bench/` | Frame timings from FrameMetrics (UI thread, render thread, GPU, deadline) and an autopilot that presses the D-pad at a set pace, tapped or held. |
| The computer's way in | `dev/DevProvider.kt` | `content write` takes the config from adb's stdin, so the token is never in a command line or log. `content call` runs a bench or turns the HOME alias on or off. It answers the shell and root users only. |
| HOME | `AndroidManifest.xml` | A HOME activity-alias that stays disabled until `tvspike.py home apply` asks the app to enable it. |
| The remote's buttons | `keys/KeyService.kt` | A key-filtering accessibility service for YouTube, Netflix and the star, for when launcherx is off. Enabled only by `home keys`. |
| Cast's keeper | `apps/CastKeeper.kt`, `CastRitual.kt`, `CastWatch.kt`, `SelfAdb.kt`, `AdbRoute.kt`, `AdbTls.kt`, `AdbFinder.kt`, `PairingReader.kt` | Cast's credentials back by itself after every reboot without Google TV: Vesper's own adb connection (dadb at the legacy port; after a reboot, wireless debugging's TLS with libadb-android, and `tcpip:5555` last), allowed once on the TV, runs the ritual at every boot and when its watch sees the receiver restarted or failing ([launcher.md](launcher.md#cast-without-google-tv-vespers-keeper)). |

The stack is Kotlin 2.5, AGP 9.5.3, compileSdk 37.2, minSdk 31, Compose BOM 2026.12.00, tv-material
1.1.0 and Coil 3.6.3. The APK is armeabi-v7a only, since the Streamer's userland is 32-bit. These are
the versions jellyfin-androidtv ships together. Cast's keeper adds dadb 2.0.0 (pure JVM, Apache-2.0), and for
wireless debugging libadb-android 3.1.1 (GPL-3.0-or-later OR Apache-2.0) with Conscrypt 2.10.0 and BouncyCastle 1.81.

## Build

```powershell
powershell -ExecutionPolicy Bypass -File native\tools\gradle.ps1 testDebugUnitTest assembleRelease assemblePlain
```

- `app-release.apk` (11 MB, R8) is what the TV measures. It is not debuggable, it is minified, and it
  carries the libraries' baseline profiles.
- `app-plain.apk` (38 MB) is the same build without R8. Nothing on this PC can run the app, so if the
  minified build crashes on the TV, `install --variant plain` is the fallback.
- R8 keeps the two `MatroskaExtractor` fields that ass-media reads by name (checked in `mapping.txt`).
- The portable SDK in `%LOCALAPPDATA%\kodyfin-launcher-tools` gained `platforms;android-37.0` and
  `37.2` for this. The companion still builds against 36.

Check the routes against the server's OpenAPI document:

```
python -I native/tools/check_routes.py .env
```

On 7 December 2026 all ten routes were present on API 12.4.0. None is deprecated and none is legacy.

No CI runs since Kodi left the repo (11 December 2026): the Kotlin tests run in the build above, and the tools' own
with `python -m pytest native/tools/tests`: `test_tvspike_home.py`, the home steps of Cast's keeper (`selfadb`, `cast`,
`apply`'s RescueParty check), and `test_tvsession.py`, the session, its journal and adb, both against a fake adb.

## The TV session

`python native/tools/tvspike.py <step>` keeps its session folder, journal and adb in `native/tools/tvsession.py` (taken from Kodyfin's `tools/tvnight.py`):

- Without `--yes`, a step prints what it would do.
- Every change writes its undo first.
- The TV's address and the token are never printed.

Before each step, ask whether the TV is free. Steps that take the screen refuse while something plays.

| Step | What it measures | Pass mark |
|---|---|---|
| `check` | Model, ABIs, display modes, the frame-rate preference, sound, the HOME candidates and their priorities | Read only |
| `install --yes` | Installs, starts once, then `cmd package compile -m speed-profile -f`. A crash at start says so | Installs, no crash |
| `config --yes` | The config through stdin. `status` then confirms it | `configured=true` |
| `items` | From the server, read only: 4K HDR HEVC with E-AC3/Atmos, an anime episode with ASS (fonts counted), a DTS film, a 1080p 24p film, plus their resume points | Four picks |
| `fluidity --yes` | Inicio walked three ways: rows tapped 120 ms apart, rows held (50 ms repeats), the column. App frames (p50/p95/p99/max, janky %, >33 and >50 ms, missed vsyncs) next to `dumpsys gfxinfo`, CPU %, PSS. `--trace` adds a perfetto trace of the first walk | p95 ≤ 16.7 ms, jank ≤ 5 %, no gap > 50 ms. Kodi on 1–2 Dec: median 16.7–19 ms, 6–14 % over 25 ms |
| `fluidity remote --yes` | 20 s of the real remote (the whole input path) | Same |
| `glass --yes` | The five variants walked alike, the one-time costs (CPU blur ms, the server picture's load ms), then the tinted panel over video with the video's drops during the walk | A variant is affordable if it stays within Inicio's own numbers |
| `player hdr\|ass\|dts\|film24\|all --yes` | Decoders, the HDR format, the AudioTrack encoding (passthrough or PCM), AudioFlinger's output format, SurfaceFlinger's dataspace, display-mode changes and the frames in the 3 s after each, stalls, drops, errors. Questions for the user after each run | HDR shown, E-AC3-JOC passes (Atmos on the Beam), ASS styled, DTS heard as PCM 5.1, 24p switch with no lost frames |
| `live --yes` | Pluto TV in Media3's HLS: boot and channel list time, first frame, stitched ad breaks (EXT-X-DISCONTINUITY) that went by, stalls, errors, a mid-playback refresh switch and the frames after it | Starts in a few seconds, breaks pass, no black after the switch |
| `history` | Every picked title's UserData read again and compared | Unchanged |
| `apks` | The installed Atresplayer, Mediaset, YouTube and Netflix APKs pulled, their intent filters read with aapt2. Read only | Read only |
| `home …` | See [launcher.md](launcher.md) | |
| `restore --yes` | The spike's config and app removed | |

Results are written in three places:

- the Vesper log lines on the TV (`VESPER_READY`, `VESPER_RESULT` in parts);
- `Android/data/com.vesper.tv/files/results/` on the TV;
- the session folder (`vesper/*.json`, dumps, traces), outside the repo.

## Results (the TV, 7 and 8 December 2026)

Release build (R8), compiled with its profile, the display at 4K 60 Hz, the app drawn at 1920x1080.

**Three bugs found on the TV, fixed:**

- The SDK never got the app's context: inside `createJellyfin { }` a bare `context` is the builder's own.
- kotlin-logging's Android build logs through slf4j unless the system property
  `kotlin-logging-to-android-native` is set. With no slf4j in the APK, the SDK's first log line threw
  `NoClassDefFoundError`. `-dontwarn org.slf4j.**` had hidden R8's warning.
- Jellyfin writes ids without dashes, which `UUID.fromString` refuses. Use the SDK's `toUUID()`.

**Inicio:**

- Drawn as gradients every frame, the hero's two full-screen scrims cost the GPU about 30 ms a frame:
  41 fps, 47 % janky.
- `fluidity --off` measured each part on its own. Without the glow: 42 fps. Without the hero's
  backdrop: 42. Without the scrims: 59.5.
- Drawn once into a dithered picture of the screen's size (`scrimPicture`), the scrims cost what the
  backdrop does:

  | Walk | fps | Janky | Gaps > 50 ms |
  |---|---|---|---|
  | Rows tapped 120 ms apart | 59.4 | 1.2 % | 0 |
  | Rows held (50 ms repeats) | 58.3 | 3.5 % | 0 |
  | The column | 59.1 | 2.9 % | 0 |

- **The rule for every screen: no gradient shader over a large area. Bake gradients into pictures.**
- The pass mark "p95 ≤ 16.7 ms" reads FrameMetrics' total duration, which on this GPU includes about
  two frames of pipeline (p50 29 ms at a steady 59.4 fps). Judge by fps, janky % and gaps instead.

**Glass** (still backdrop, six panels, the focus moving):

| Variant | Frame p50 | fps | Note |
|---|---|---|---|
| Plain | 10 ms | 60 | |
| Live blur (still) | 22 ms | 60 | |
| Live blur (moving) | 28–45 ms | 60 | CPU 111 % |
| Cached blur | 13 ms | 60 | Made once on the CPU in 151–161 ms |
| Server blur | 13 ms | 60 | |
| Tinted panel over video | 8 ms | 60 | The video drew 440 frames and dropped none |

**Player** (Media3, each file for 45 s; no dropped frames, stalls or underruns in any run):

| File | Video | Audio | Refresh rate | First frame |
|---|---|---|---|---|
| Dolby Vision P8 4K | The HEVC decoder (`c2.mtk.hevc.decoder`) decodes the HDR10 base layer (PQ), but the screen stays black (see the afternoon's plan) | E-AC3 passthrough | 24 Hz | 5.4 s |
| Anime with ASS | libass, the GL overlay | AC3 passthrough | 23.976 Hz | 5.9 s |
| DTS | | Decoded by FFmpeg (`dca`) to PCM | 24 Hz | 2.2 s |

- The first frames include the TV's HDMI resync.
- 24p refresh strategies:
  - `mode` (Kodi's: the mode set before the first frame) switches at +0.5 s, with no drops.
  - `surface` switches at +2.6 s, mid-playback.
  - `seamless` never switches, so 24p plays at 60 Hz.
  - **Use `mode`.**

**Live:**

- Pluto TV's channel 1 in Media3's HLS: 1216x684 at 30 fps.
- The channel list in 1.6 s, the first frame at 3.4 s, two minutes with no stall and no drop.
- No ad break went by: the stitched breaks are still to be watched.

**History:** the four titles' resume points, play counts and watched flags were unchanged.

**With the user at the remote (8 December 2026):**

- An earlier version of this note said the user saw HDR on the TV. No answer was recorded behind it,
  and at 00:42 the user saw the 4K Dolby Vision run black throughout. There were no long black
  screens at the 24p switches. Whether the Beam shows Atmos is still to be checked in the Sonos app
  (Media3 sent `audio/eac3`, the JOC stream passed through whole).
- `fluidity remote` (90 s of the user walking Inicio): 54.8 fps, 3 % janky, GPU p95 33 ms.
- `home keys`, launcherx still on: Vesper's accessibility service took the remote's YouTube
  (`BUTTON_3`), Netflix (`BUTTON_4`) and ☆ (`MACRO_1`) buttons 11 to 75 ms after each press.
- The 20 and 40 s windows missed the user's presses: both steps take `--seconds` now.

**The hero's fade.** Walking Inicio with rests long enough for the hero to change
(`fluidity --plan walk:rows:600:tap`, a key every 600 ms for 80 s) showed hitches the fast walks never
did. Compose's `Crossfade` and `AnimatedContent` give each child a layer that renders offscreen at an
alpha under 1: a full-screen buffer per picture while the fade runs. The fix draws the old picture
opaque under the new one and applies the new one's alpha to its own draw
(`CompositingStrategy.ModulateAlpha`), the hero's text alike:

| Walk with rests | Janky | Frames > 50 ms | GPU p95 | Memory |
|---|---|---|---|---|
| `Crossfade` | 93 (2.3 %) | 490 | 33.4 ms | 164 MB |
| ModulateAlpha | 50 (1.2 %) | 153 | 30.2 ms | 130 MB |

- **The rule for every screen: fade with ModulateAlpha, never Compose's `Crossfade` or
  `AnimatedContent`, over anything large.** `--off modulate` brings the old fades back.
- The bench's gaps count any pause between two frames, a rest where nothing moves too: with rests,
  judge by the janky frames.

**Subtitles.** The user saw none in the anime's first run. Two causes, both fixed:

- The file's default ASS track was the forced one, only the signs on screen ("Castellano [Forzado]"):
  a minute of dialogue showed nothing. `selectAss` takes the first track that is not forced (its flag
  or its name). Media3 hands embedded ASS over already parsed (`application/x-media3-cues`, its codecs
  `text/x-ssa`): the old check on the sample MIME type found none.
- libass's GL overlay never shows in a screencap; its canvas render does, so the canvas is the
  default now (`--es ass gl` for the comparison). Whether the GL overlay shows on the TV itself is the
  user's to say.

**Still to do:** Atmos in the Sonos app; a longer Pluto run for its ad breaks.

**Inicio from the boards (phase 1, 8 December 2026).** The first build of the boards' Inicio dropped a
fifth of its frames on a tapped walk. The GPU was not the cause (its p50 10 ms, p95 17 ms): the main
thread was. The bench's switches (`--off heroinfo,rail`, `--off marks,captions,shade,bars`,
`--off lift,clip,pictures`) found three costs:

| Walk | First build | Hero after a rest | One node a card | |
|---|---|---|---|---|
| Tapped, 120 ms | 21.1 % janky | 2.1 % | 2.3 % | |
| Held, 50 ms, pictures loaded | 8.5 % | 9.1 % | 4.9 % | |
| Held, 50 ms, from a fresh start | | 16.4 % | 10.2 % | with the preload |
| Rests of 600 ms | | 4.4 % | | the hero changing at each card |

- **The hero followed every press** until the focus first rested, where it was meant to wait for a
  rest of 350 ms: a walk along a row rebuilt its logo, facts and plot at each card. It now takes the
  first card at once as the focus comes down from the top, then only a card the focus rests on.
- **A card's parts are drawn, not composed.** The shade, the title's logo (through its painter), the V
  mark (one picture, baked once) and the bar are one node's drawing; captions are `BasicText`. A held
  key brings a new card every 50 ms, and each node it adds is composed then.
- **The preload.** Once Inicio shows, every card's pictures go to Coil's memory cache with the cards'
  own requests (address, size, scale), one at a time, the rows' first cards first: 106 pictures in
  4.2 s. A walk started before it ends still waits for some.

## The player on the TV: the afternoon's plan (8 December 2026)

**What the night's runs said** (00:13 to 00:47, the session's reports):

- **The HDR run was black.** The 4K Dolby Vision 8 file decoded on `c2.mtk.hevc.decoder` with no error:
  1067 and 1094 frames rendered, none dropped. "hdr: time" was the run ending on its clock, not an error.
  - Media3 1.11.1 configures that HEVC decoder with the Dolby profile (MediaFormat `profile` 256, in
    `MediaCodecVideoRenderer.getMediaFormat`). No HEVC decoder knows that profile.
  - Kodi showed the same file on the same chain. It opens such a file as plain HEVC.
- **No subtitles.** Every run that night used libass's GL overlay (`render_type: OVERLAY_OPEN_GL` in the
  reports: the APK predated the canvas default). That overlay never draws here. The ASS track itself was
  found and selected.
  - Played from a page, the lines drew in PlayerView's own view, under the whole Compose screen. The
    controls' gradients and the panels' dims darkened them, and a side panel covered them.
- **Sound out of step.** Media3 sent the sound to the Beam as raw E-AC3 or AC3 on a direct AudioTrack, and
  timed the picture by that track's position. Kodi was in step on the same chain, sending IEC 61937.
  - The likely cause: the chain's latency is missing from that position. The chain is the MediaTek's MS12,
    the TV's ARC and the Beam's decoder.
  - Not measured yet.

**What changed** (agent/player). The switches are PlayerArgs extras, and `tvspike player` takes them.
Playing from a page takes the defaults.

- `--dv`:
  - `auto` (the default) plays Dolby Vision 8 as plain HEVC where the display has no Dolby Vision. The
    Dolby profile is taken out of the decoder's MediaFormat, as Kodi does.
  - `media3` is the night's way. `dolby` asks for the device's DV decoder.
- `--tunnel`:
  - `on` (the default) plays tunneled where the decoder takes it, as Netflix and YouTube play here. The SoC
    shows each frame as the sound's timestamps reach it, its own latency counted.
  - A decoder or sound track that refuses tunneling turns it off once and playback goes on. The run's line
    then says `quitado tras <error>`.
  - Retraso del audio moves the sound's timestamps when tunneled, and the position when not.
  - The report lists the device's tunneled decoders.
- `--audio pcm`: everything is decoded in the device. It is the sync's comparison arm and loses Atmos.
- Subtitles have their own layer (SubtitleLayer), drawn over the video and over the controls' and panels'
  dims.
  - While the controls show, paused or playing, the lines of the picture's lower half keep just above the controls'
    foot (below). Until 8 December 2026 it rose 340 px above them, to the middle of the picture («en pausa, los
    subtítulos se ven en el centro»), and then faded out under them.
  - It keeps left of a side panel, libass's lines too.
  - It fades out under the pause screen and ¿Qué me he perdido?.
  - Kodyfin's look: white Inter Medium at 44 px for 1080p, a thin black outline, a light shadow, no band.
  - libass draws on a canvas by default. `--ass gl` is the night's way. `--ass text` reads ASS as plain
    lines with Media3's own parser.
  - Subtitle files beside the video (.srt, .vtt, .ass) come in as tracks, so the rules pick among them.
  - ASS lines follow Retraso de los subtítulos now.

**Before the runs**, with agent/player merged:

```
powershell -ExecutionPolicy Bypass -File native\tools\gradle.ps1 assembleRelease
python native/tools/tvspike.py install --yes --session 2026-12-07_2325
```

- `--session 2026-12-07_2325` keeps the night's picks (`picks.json`) and puts the results beside the
  night's. After 17:25 the default session would be a new one, with no picks.
- Each run takes about a minute and a half, and tvspike asks its questions at the end.
- After each run, read its lines: `interruptores`, `salida del decodificador`, `túnel`, `audio` and
  `SurfaceFlinger: capa de vídeo`.
- The whole dumps go to the session's `vesper/` folder, named by the run's label.

### 1. The black HDR picture

```
python native/tools/tvspike.py player hdr --yes --session 2026-12-07_2325 --tunnel off --dv hevc
python native/tools/tvspike.py player hdr --yes --session 2026-12-07_2325 --tunnel on --dv hevc
python native/tools/tvspike.py player hdr --yes --session 2026-12-07_2325 --tunnel off --dv media3
```

- **What to look at:**
  - a picture within about 6 s (the TV's HDMI resync), not black;
  - the TV's HDR notice;
  - the Beam's Dolby Atmos or Dolby Digital Plus.
- **What the lines say:**
  - Untunneled, the decoder's output line says `estándar 6 transferencia 6` for HDR10. Tunneled, the
    decoder may report no output format, and that line then stays empty.
  - Tunneled, the line says `túnel: pedido True · activo True` and the video layer shows as `SIDEBAND`.
- **Reading the three runs:**
  - The first shows a picture and the third (Media3's way, the control) is black: the Dolby profile was the
    cause.
  - The first is black but the second shows a picture: the cause is the untunneled path for 4K 10-bit.
  - All three are black: run `--dv dolby` once, then send the printed lines and the session's
    `vesper/surfaceflinger-hdr-*.txt`.
  - All three show a picture: the night's black came from something else. Send the lines.

### 2. Sound and picture in step (A/B)

Use one dialogue scene with faces in view. film24 starts at minute 10 (`--start <seconds>` for another).
Keep the same scene for every arm.

```
python native/tools/tvspike.py player film24 --yes --session 2026-12-07_2325 --refresh mode --tunnel off
python native/tools/tvspike.py player film24 --yes --session 2026-12-07_2325 --refresh mode --tunnel on
python native/tools/tvspike.py player film24 --yes --session 2026-12-07_2325 --refresh mode --tunnel off --audio pcm
python native/tools/tvspike.py player dts --yes --session 2026-12-07_2325
```

- The arms, in order:
  - A, the night's player;
  - B, the new default;
  - C, the sound decoded in the device;
  - D, DTS decoded by FFmpeg, tunneled.
- tvspike asks after each: «¿El sonido va a la par con los labios, tarde o antes?»
- The `audio` line says whether the sound passed through (`PASSTHROUGH`) and whether it was tunneled.
- **Reading:**
  - B in step where A is late: tunneling fixes it, and the default stays on.
  - C alone in step: the lag lives in the encoded path.
  - If B's line says `quitado tras ...`, the device refused tunneling. Send that line.
- If one arm is still a little late or early, measure the delay that puts it in step:
  `... player film24 --yes --session 2026-12-07_2325 --refresh mode --overlay osd --seconds 180`.
  - Press Up, open the Audio y subtítulos pill, then Sincronización.
  - Move Retraso del audio until the sound is in step, and note the value.
  - Tunneled, one step of more than 200 ms makes the sound resync once, which is harmless.

### 3. Subtitles

```
python native/tools/tvspike.py player ass --yes --session 2026-12-07_2325
python native/tools/tvspike.py player ass --yes --session 2026-12-07_2325 --subs auto --overlay osd --seconds 120
python native/tools/tvspike.py player ass --yes --session 2026-12-07_2325 --ass text
```

- **The first run:** the anime's dialogue lines in their own ASS style, from libass's canvas.
- **The second run plays as from a page:** the rules' subtitles and the real controls. With Japanese
  audio, full Spanish should come on by itself; with Spanish audio, only forced Spanish (the rule).
  - Press Up: the controls show, and the lines fade out; they come back as the controls go.
  - Open the Audio y subtítulos pill: the lines stay left of the panel, not darkened.
  - Pause and wait 5 s: the pause screen comes and hides the lines.
- **The third run:** the same dialogue as plain lines in Kodyfin's look.

**Last, confirm that nothing was reported:**

```
python native/tools/tvspike.py history --session 2026-12-07_2325
```

It should say `Unchanged` for every title. The bench runs (`case` other than `free`, `PlayerArgs.bench`)
must never reach Jellyfin.

**If tunneling misbehaves on the TV** (black, stutter, no sound) without an error that turns it off, set
`tunnel`'s default to `off` in `PlayerArgs` (`Playback.kt`: the field's default and `from`'s). Playing
from a page then times the picture as the night's runs did.

## Title pages (phase 1, 8 December 2026)

Ver ficha and every card but Seguir viendo's open a title's page (`ui/Ficha.kt`, the boards Pelicula,
PeliculaFilas and Serie): kind, logo, facts, plot, credits, the progress and its buttons, Reparto and Más
como esta; a series adds its seasons as tabs and the season's episodes from the next one. Down into the
rows raises the backdrop and brings the compact header. Jellyfin answers the page in about 400 ms.

The page and the player are layers over Inicio, which stays composed under them, draws nothing and
keeps its carousel still, so Back finds it as it was. The player draws outside the board, at the
device's size. After a playback Inicio and the page load again.

- **Focus never enters a covered layer.** `coverable()` cancels any entry while something covers it: a
  page's Up from its first button found Inicio's hero button, which only asks whether Inicio is at its
  top. Making the covered controls unfocusable instead cleared the focus by force, and nothing noted where
  it had been.
- **Each row remembers its card (`RowFocus`).** Compose's `focusRestorer` told a lazy row's cards apart by
  their place in the composition, and Back from a series' page focused Películas nuevas, the row above.
  While a row has no focus, only its last card can take it. Each card has a requester of its own: one
  requester shared by every card is asked of each in turn, and the focus ran along to the last card.
- **The season tabs are entered at the season on show.** The focus picks the season, so Up from an
  episode had passed over another season and changed it.
- **The player takes the focus as it opens.** Left on the page under it, the focus let Back close the
  page while the film went on playing.
- **A film in several libraries is one title (Kodyfin's Duplicates, `jellyfin/Copies.kt`).** The server
  keeps hundreds of films in two libraries, most of them a 4K copy beside an HD one, and the daily index
  groups them by TMDb id (`ServerIndex.copies`). The player plays the copy with the highest resolution,
  then the highest bitrate, the one asked for among equals, from wherever it was told to start: one more
  request before a film in two copies starts, and none for the spike's runs, which measure the very file
  they name. A page goes on from the latest unfinished play of any copy, shows the best copy's 4K and the
  title's marks from every copy: its heart leaves Mi lista from each copy in it, Marcar como vista marks
  each copy, and a rating takes back another copy's that disagrees. Once Jellyfin hears a film end
  watched, its other copies are marked watched too, as a resume point left on one would bring the film
  back to Seguir viendo, and the pages read again. The player's Info names the copy playing and what
  else there is («4K HDR · hay otra en HD», ReproductorInfo), and its Versión lists the copies: a pick goes
  on in that one from where the video is (Kodyfin's Elegir versión), as Jellyfin hears the old one stop
  and the new one start. Elegir versión before playing, from a page or a card's menu: see Elegir versión, below.
- **The daily sweep of watched copies (`DailyKeeper.markCopies`, `Copies.sweep`; Kodyfin's mark_copies,
  the household's choice of 9 December 2026).** Once a day, before the taste is read: the films watched
  (their ids, 500 a request), the daily index's films in several libraries among them with a copy not
  watched, those copies' marks and lengths (a hundred a request), and a mark on each copy of the watched
  one's length (within 10 %: a copy cut short, or another film under the same TMDb id, is left) at the
  date of that play, 300 a day at most, a pause before each. At the play's date, never now: Trakt's
  catch-up and Tu resumen see the play they had (a copy whose twins carry no date is left). Read only
  on 9 December: 857 films in several libraries, 105 watched, and no copy left to mark, as Kodyfin swept
  daily; so it marks a film watched on Jellyfin's phone app. After a play in Vesper the copies of the
  same length are marked at once, as before (`Copies.toMark`). The dry run counts and marks nothing.
- **The SDK's dates are the device's wall time.** Its DateTimeSerializer turns the server's UTC into
  the system's zone, and back as it sends one; Server.kt read them as UTC (an hour or two late), so Tu
  resumen counted a play at half past eleven at night on the next day, and a page's «Visto el» could
  name the next day. `Server.epochOf` reads them in the device's zone.

On the TV a film page played its film (24 Hz, E-AC3 passed through, first frame in 1.6 s). Back went
to the page on Reproducir, and Back again to Inicio on Ver ficha. The Guard kept Jellyfin's resume point
untouched.

## People and the rail's grids (phase 1, 8 December 2026: built, not yet seen on the TV)

The TV went to sleep before these could be walked (about 3:40 at night). It was left asleep, as waking
it would have turned on the television and the soundbar. The new build is installed; its screens are
still to be checked against the boards.

- **Someone's page** (`ui/Persona.kt`, the board Persona). OK on a photo in Reparto opens it over the
  title's page. It shows:
  - the photo (Jellyfin's, 240 for a drawn 220), its face framed (below);
  - what they do most in the library's credits, in words that name no gender (Interpretación,
    Dirección...);
  - where and when they were born, one line of their bio, and the three titles the public rates
    highest;
  - Para ver: their films and series in the library, newest first, each with the V (and a tick once
    watched); then those on the household's services (Mis servicios), newest first, TMDb's poster with
    the service's logo where the V goes. The note counts both ("5 en Vesper · 3 en tus servicios");
  - the focused title beside the row's name, with the part they play; a service's title adds "en
    Netflix, según JustWatch", whose data it is;
  - También en su carrera: what else they did that neither has, newest first, small posters with the
    year under them, or Próximamente on one still to come with its date;
  - Todo, Películas and Series when the page has both, counting and filtering both rows.

  The light behind it is the page's backdrop, which Jellyfin blurs at 480x270; the app draws it large.
  `/Items` with `personIds` gives their titles in one request.
  - **TMDb's part** (`services/Career.kt`, `services/CareerKeeper.kt`; Kodyfin's person page). It comes
    a moment after the library's, from the person's TMDb id (their item's ProviderIds), and is kept in
    memory six hours by person, services and rentals. The requests:
    - combined_credits: their parts, or for someone who mostly directs, writes, scores or produces,
      those jobs;
    - discover/movie for each of the household's services (its plans, its store only with Mostrar
      alquiler y compra), up to three pages;
    - watch/providers for their twelve most popular series the library lacks: discover/tv has no
      with_people.

    So 6 to 16 requests a page on the library's people (8 December 2026, read only).
  - **How the titles split.** Jellyfin first: a title the daily index has is the library's, whatever
    else has it, and one Jellyfin's short cast lists leave out joins Para ver after the others (one
    `/Items` request by ids). Then a title on a service of theirs is that service's; a series no one asked
    about is left out, as it may be on one. Still to come, it is what else they did until it is out. Left
    out everywhere: adult titles, talk shows, news and reality, their appearances as themselves or in
    archive footage, a series of under three episodes of theirs, and outside the library a title with no
    poster or no date. If a service's discover goes unanswered, nothing is shown, as nothing could be
    said of where their films are. The people of the newest films' documentaries (Self, talk shows) so
    get an empty career row, and the rest 9 to 28 titles in it.
  - **OK on a service's title** opens its app (Kodyfin's elsewhere): Netflix, Prime Video and Disney+ on
    a search for the title (`nflx://www.netflix.com/search?q=`, `https://app.primevideo.com/search?phrase=`,
    `https://www.disneyplus.com/search?q=`), the others at their home; nothing without its app on the TV
    (logged).
  - **A title of no one's** (`ui/PersonaFicha.kt`, the board PersonaFicha). OK on a title of También en
    su carrera dims the page and opens its sheet over it (rising and fading in 220 ms, going in 160):
    - its poster, its year (its date, still to come), two genres and the part they play ("Timothée
      Chalamet es **Elio**"; "Dirigida por..." for someone who directs);
    - its plot (TMDb's details, kept for the app's life);
    - Añadir a Mi lista: kept on the device only (`services/SavedTitles.kt`), never written to Jellyfin
      nor sent anywhere; Quitar de Mi lista once saved;
    - Ver tráiler when TMDb has one on YouTube (Spanish first, then English), played in Vesper (Trailers, below);
    - the note on what Mi lista does with it, and "Datos de TMDb".

    Back closes it and the focus goes back to its poster. Mi lista shows such a title once Vesper or a
    service of theirs has it, and Inicio says so (Mi lista para todo, under Mi lista).
- **Faces** (`ui/look/Faces.kt`, `FacesTest`; the user on the TV, 8 December 2026: «Las caras del reparto, cuando entramos
  en ellos, son redondas y tienen un recorte que es malo y a veces corta mal las caras»). Every board draws people round
  (a title's Reparto, someone's page, the player's Reparto and ¿Quién es este?, Buscar), and so does the app.
  - Jellyfin's people are TMDb's 2:3 portraits, the face in their upper part, and Jellyfin's fill keeps the whole
    picture: cut from its middle, a round photo lost the top of the head and showed the chest. `FaceCrop` holds the
    point a third of the way down the photo at the circle's middle, as far as the photo reaches: a 2:3 portrait is cut
    from its top, the whole head in the circle; a taller one a little lower; a square one not at all. Someone's page
    had the board's `object-position: 50% 20%`, which cut a face sitting high: it frames the same way now.
  - No photo, or one that cannot be had after two more tries: Iconos' Persona on the circle's ground, never initials
    nor a cut face (`PersonPhoto`, for every place). While a photo loads, the ground alone.
  - A focused card's picture moved 5 px the other way inside it, more than its 5 % zoom gained on a card narrower
    than 200: a crescent of the card's ground showed at the right of a focused face (150 round). The
    move is kept within what the zoom gained (`LiftCard`).
  - Drawn on the PC with painted portraits whose faces sit at 24 to 40 % of their height, one square, and someone with
    no photo (`fichaReparto`, `ficha`, `serie`, `persona`, `buscarFaro`, `osd`); not yet seen on the TV.
- **The grids** (`ui/Rejilla.kt`, `jellyfin/Shelves.kt`; the boards Rejilla, RejillaSeries,
  RejillaAnime, RejillaDocumentales). Películas, Series, Anime and Documentales open from the rail
  wherever it is. Each grid replaces whatever was open over Inicio, and Back goes back to Inicio.
  - **Loading.** Jellyfin sends a shelf once, the newest 60 at once and the rest in pages of 1000.
    Every order and filter is then worked out on the device: Recién añadidas, Título, Año and
    Valoración, with Sin ver, 4K and Género (the genres panel says how many titles each leaves).
  - **Shelves.** Anime and Documentales gather films and series from the libraries with that word in
    their name and from the genres (Anime; Documental, Documentary), as Kodyfin's grid did, with
    Todo, Películas and Series pills.
  - **One card per title.** A title is one card, its 4K version shown when there is one; it counts as
    watched when any version is.
  - **The letters.** With Título's order the letters run down the right. Up and Down along them move
    the grid; Left goes into it at that letter. Titles that start with a digit or another script come
    last, under #.
  - **Kept between visits.** The order is kept per shelf. A shelf opened again draws what was heard last
    while it asks again.
  - **Gratis en tus servicios** (9 December 2026): after Jellyfin's titles, those free on the household's services
    (below, "The household's free services").
  - **In one look** (13 December 2026, docs/look.md; built, seen on the TV that morning): the grid is Inicio's page. The
    title the focus last rested on fills the screen under Inicio's shade; top left the clock's capsule, top right
    the round buttons (Buscar, Mi lista, Ajustes; reached by Up from the pills, and by Right from the music's pause).
    The place's name, how many titles it holds and what the filters leave («1 de 21 · solo en Vesper, acción»), then
    the pills as the big streaming apps offer them: Todo, Películas and Series where the place mixes them, Ordenar
    (its order's name), Sin ver, 4K, Género, Solo en Vesper where the services add titles, and Quitar filtros once
    one is on; an active pill carries the accent's ring and a tick, and Ordenar and Género open their choices in the
    glass dialog (each genre with how many titles it leaves). Six whole posters (2:3) a row between the 128
    margins, the watched tick top left, 4K, a series' «Nuevo episodio» or «Nueva temporada», each picture fading in
    over a card of its size. The focused row lands on the grid's first line in one 250 ms glide (a held key takes
    it on), the rows passing above fading; with Título the letters run down the right on glass, those with no title
    dimmed and passed over. OK held opens the card's menu. A place with nothing in it says so on glass over the last
    artwork, dimmed, without the count and the pills (nothing to sort); Jellyfin silent with nothing on show, the
    same with why; before the first answer, Vesper's loading mark where the posters come. Drawn on the PC:
    `rejilla`, `rejilla-gratis`, `rejilla-series`, `rejilla-vacia`, `rejilla-sin-jellyfin`, `rejilla-carga`.
- **Buscar** (`ui/Buscar.kt`, the board Buscar). It opens from the rail.
  - **Typing.** Words come from the keys on the left, which have a page of digits and signs. The
    remote's digits and a keyboard type too. Voz uses the TV's own recogniser
    (`RecognizerIntent`).
  - **Results.** A pause of 300 ms in the typing asks Jellyfin for films and series (`/Items` with
    `searchTerm`, one card per title) and for people (`/Persons`), both at once.
  - **Suggestions.** Under the keys: the titles and the person found, each to take whole.
  - **OK** on a title opens its page; on someone, their page.
  - **Read from the sofa** (the user on the TV, 9 December 2026: «Los resultados de la búsqueda son muy pequeños y
    cuesta verlos»). The boards drew the results smaller than Inicio's (posters of 168 by 252, Para lo que pides' of
    200 by 300, people 112 round). They now take Inicio's posters, 240 by 360, and Ficha's round photos, 150
    (Tipografía's Cartel and Persona; Jellyfin's photo asked at Ficha's size too): four whole posters a row beside the
    keys, the fifth cut at the screen's edge. Each row's name sits 62 over its cards, as Inicio's poster rows; the year
    or the service goes 14 under them at 19 px (Tipografía's Pie, as Inicio's captions), Para lo que pides' reasons and
    Más ideas' note at 19 too (the board's 17), people's names at Ficha's 20 in two lines; the names and their counts
    share a baseline, as Inicio's. The column scrolls as little as it must to show the focused card's row whole, its
    name over it and its line or reasons under it (`KeepRoom`): the card alone brought into view left its row's name
    above the screen. Drawn on the PC with Para lo que pides, films with a service's, a series and people
    (`buscarTodo`, Oscuro and Claro), beside the boards and Inicio's poster rows; not yet seen on the TV.
  - **The household's services' titles** (`services/OutsideSearch.kt`, tested in `OutsideSearchTest`; the
    board's "1 en tus servicios", "2024 · HBO Max"). Once Jellyfin's titles show and the typing rests 600 ms
    more, TMDb's search (`search/multi`, one request) gives films and series. Those the library has go (by
    TMDb id in the daily index, or by name and year among Jellyfin's), and of the rest the first six with a
    poster are asked where they are in Spain (a request each). Only those one of Mis servicios has stay
    (rentals only with Mostrar alquiler y compra), after the library's in the Películas and Series rows,
    TMDb's poster with the service's logo where the V goes. OK opens the service's app on the title's
    search, as someone's page does. With no service of theirs, or under three letters, nothing is asked;
    a search is kept 10 minutes, where a title is 6 hours. The library's cards now carry the board's V and
    the watched tick, so the two kinds read apart. The suggestions take the services' titles too.
  - **Buscar con IA** (`ai/Ask.kt`, `ai/AskWish.kt`, `ai/AskPool.kt`, `ai/BuscarAsk.kt`, the board BuscarIA;
    Kodyfin's `kodyfin.aisearch` and `ai.ask`; tested in `AskTest`, Gemini a fake there; built, not yet seen
    on the TV). Words that read as a request ("una serie como … pero más adulta", "algo de miedo cortito")
    ask Gemini too, with Ponme al día's key. Without a key nothing of it shows, its note neither.
    - **When a query goes.** Two words or more with a request's cue (a word a request opens with, a genre
      or mood, an era, a plot's verb, or from three words a word that relates it to something), its last
      word not left hanging ("algo de", "una serie como"); and no title: not the start of a title or a name
      Jellyfin found for the same words (what follows a colon counts), nor of one TMDb knows well (the
      whole name with 20 votes, its start with 100, its original name too, from the `search/multi` the
      services' titles read: one request for both). With no answer from TMDb, only words that open as a
      request go. A query goes once no key at all came for a second (arrows and OK count: on the remote a
      word takes a press every third to half a second; Kodyfin waited 1.5 s), words said with Voz after
      0.2 s, and only while the focus is off the results, so nothing moves under it as the row comes. A
      newer query cancels the request under way, its HTTP call too; requests go 3 s apart at least; an
      answer is kept 30 minutes by its words (the newest 40), so typing back shows it at once; the day's
      quota spent or a key refused stop them.
    - **What goes to Google**: the request (200 characters at most), the household's 30 titles finished or
      rated most lately (none rated No me gusta, and no rating said), the 10 series under way, then up to 150
      of the library's films and series never played, begun nor rated (the AI rows' read: rated 6 or more), as
      numbers, each with its name, year, kind and three genres alone, and up to 12 of the household's
      services' with TMDb's premise too. No rating, length or id. The titles sent are chosen here by the
      request's words (`Wishes`, Kodyfin's `read_wish`): films or series, the genres it names (a series by
      what TMDb files it under, Terror as Misterio or Ciencia ficción, which the prompt tells Gemini), "como
      …" with that title's kind and genres, a decade, "clásica" or "reciente", children (their libraries
      come in only then, or when nothing else fits), a length ("de menos de una hora", "hora y media como
      mucho": Jellyfin's runtime of a film or an episode; "cortito": films of 100 minutes, episodes of 30;
      none of the services' then), the likeliest first. They come from `search-pool.json`, which the daily
      pass writes with the AI rows' reads, every day even when the rows are kept, never as Buscar opens; the
      services' titles are the day's rows' (Top 10, Porque viste, Termina la saga, the themes' candidates).
      The log tells counts, tokens and times, never a query or a title.
    - **The row** (Para lo que pides: the spark, the name and "N en Vesper", or "N en Vesper · M en tus
      servicios"): first in the results, over Películas and Series, which never wait for it; while Gemini
      answers, its five places as plain cards. Gemini picks the dozen that fit best by number, at
      temperature 0.4, each with a reason of four to eight words (a hook of its tone, theme or world, or a
      title watched that shares a genre). Each reason is checked against what was sent (`Reasons.Check`
      with the request: no person, place, length, rating, award or praise; a title the request names may
      be named too; one with no other hook must say more than genres or the request's own words; none may
      copy the prompt's examples), and one that fails is dropped, its card kept. Inicio's posters with
      the reason under them, lit with the focus: the library's with the V first, then the services' with
      their logo, a third of the row at most and never more than half as many as the library's (never a
      row of theirs alone). A title begun or rated since the pool was made goes. OK opens its page, or a
      service's app on the title's search. At the foot, while the row shows: «Solo el título, el año, los
      géneros y el tipo de tus títulos van a Gemini; lo que escribes como título no sale de la tele.» A
      request outgrowing the field takes two smaller lines, the field 28 taller and the keys gliding down
      as much; said with Voz, the mic before it. Its cards, as Películas', Series' and Personas', fade
      as they slide out at the results' left edge (`leavingFade`).
    - **Más ideas** (the row's last card, glass with the spark; «Otras doce, sin repetir», «Unas pocas más,
      sin repetir» when fewer are left): the same request again without the titles on show, twice at most.
      Its titles join the row, the library's after the library's and the services' after theirs, and the
      focus goes to the first of them. It goes when nothing more fits, or when an answer brings nothing.
    - **Errors.** No answer, a busy model, the quota, no pool yet: the row is not there, and nothing says
      why.
    - **Checked**: the routes (`check_routes.py`: `search/multi`'s `vote_count`, `original_title` and
      `original_name`, read live too, and `/Items` for the row's cards). Two live requests from the PC on
      invented titles and invented requests (8 December 2026), each answered at the first try: «una serie
      como Hielo fino pero más adulta» (11 titles of the library and 3 of the services sent, 7 of history,
      1 under way; 1405 + 259 tokens, 5.3 s) and «algo de miedo cortito» (6 titles, 4 films of Terror and
      2 series by their stand-ins; 1109 + 117 tokens, 6.5 s). Every reason passed the checks, but one of
      the second was the prompt's own example but for a word ("Un faro, una tormenta y un secreto
      familiar", for a house on a cliff), so a reason that copies one now goes too (`Ask.copied`). The row
      drawn on the PC with invented titles (`shots.py`, Oscuro and Claro). Not yet seen on the TV.
  - **The phone's typing** (10 December 2026): Vesper en el móvil's Escribir opens Buscar with the words typed (see
    Vesper en el móvil below).
- **Ajustes** (`ui/Ajustes.kt`, the boards Ajustes and Acentos). It opens from the rail.
  - **The sections** run down the left, and the focused one is told on the right. The first were
    Pantalla y aspecto, Ajustes de Android and Acerca de; the others follow below.
  - **The right side, one piece** (the user, 8 December 2026: «En Ajustes, Mis servicios se sigue cargando mal, como un
    trozo de pantalla hasta que está el resto; pasa muy parecido con los temas»). The heading came at once, each panel
    after its own 200 ms fade, Mis servicios after reading the TV's apps, and its logos one by one as they loaded. Now
    the focused section's heading, note and panel come in the same frame, and no panel fades in on its own. What the
    device must read is read as Ajustes opens, in the background: Mis servicios' apps and its logos as pictures (from
    Coil's caches, TMDb's the first time, all at once; TMDb's list asked again once a month, its pictures read before
    they show), Aplicaciones' banners (let go as Ajustes closes), Juegos' cores and its library. A section shows only once its own is read, whole; the rest show at once. Drawn on the PC frame by frame
    (`ajustesPaso`: each Down shows the next section whole in the key's first frame). A fade of the whole side at each
    move (160 ms) was drawn too: its first frame showed nothing and each step blinked, so the side changes at once.
  - **Pantalla y aspecto.** The three modes are each drawn small in their own colours, with the eight
    accents under them. OK applies one at once to every screen, and the device keeps it
    (SharedPreferences `look`). The panel under them shows what the focused accent marks: a switch, a
    new episode, progress.
  - **Mis servicios** (`services/`, `ui/MisServicios.kt`, the board Ajustes; Kodyfin's
    `providers`). It is Ajustes' first section, and OK or Right enters its rows. Each service Vesper
    knows has TMDb's logo, whether its app is on the TV ("nueva" for a week after it was installed)
    and its switch.
    - **Which are the household's.** A service is on by itself while its app is on the TV, and a
      switch wins over that. Mostrar alquiler y compra counts a service's rentals and purchases too.
      Both are kept on the device. JustWatch is credited under them.
    - **The services.** The board's twelve, then RTVE Play, Pluto TV, Plex, FlixOlé, WOW Presents
      Plus, Runtime and Mediaset Infinity, with TMDb's providers in Spain and their apps' packages (the TV's were read
      on 8 December). An app named as its service counts too, or with a tail such as TV, but Plexamp
      is not Plex. Mediaset Infinity has no provider in Spain on TMDb: its row draws its app's own icon and says
      "solo sus canales" (9 December 2026), with no "OK lo activa": its switch changes nothing until TMDb lists it.
    - **The order.** Those with their app on the TV come first. The order holds for the visit, so a
      switch never moves the rows. Six lines show at once, and the rest move up under the focus.
    - **The logos.** TMDb's list of providers in Spain (two requests) is kept for a month.
    - **The TV, 8 December 2026:** the apps of Netflix, atresplayer, RTVE Play, Pluto TV and Plex
      are there, so those five are on.
    - **Who reads it.** Someone's page, for their titles on the services, and Mi lista para todo. The
      services' titles in the rows and Buscar come next.
  - **Not built yet:** the other sections of the board (Cuentas, Reproducción, Inicio...), each with
    what it sets.
  - **Claro's logos.** A title's logo on Inicio and on a title's page now draws dark in Claro, as the
    boards do (`.claro .hlogo`). Most logos are white, so they would vanish on Claro's light ground.
- **Mi lista** (`ui/MiLista.kt`, the board MiLista). It opens from the rail.
  - **What it lists.** The household's favourites, from Jellyfin's `IsFavorite`, which every Jellyfin
    app shares: Películas, then Series. It asks for both at once (`/Items` with `isFavorite`), up to
    100 titles a row; on 8 December 2026 that was 14 films and 11 series.
  - **The hero.** It tells the focused title once the focus rests, as Inicio's does. Down to Series
    brings that row up to Películas' place, and Películas fades away.
  - **The order.** Jellyfin keeps no date for a favourite, so Vesper keeps one
    (`services/MyListDates.kt`: `mylist-dates.json`, in the format of Kodyfin's `mylist.json`). The
    last saved come first, then the rest in the server's order, newest first (a series by its last
    episode), as Kodyfin's `mylist.ordered` did. The dates are Kodyfin's, brought before Kodi goes
    ([launcher.md](launcher.md#before-kodi-goes-kodyfins-mi-lista)), and then the heart's
    (`MyListDates.saved` and `dropped`). A listing that saw every favourite keeps the dates of those
    still there and forgets the rest; one that came back empty forgets nothing. The row titles give
    only the count.
  - **Read only.** The heart that adds and removes titles writes to Jellyfin, so it waits for the
    user's OK. With it come the dates the board shows ("En tu lista desde el martes", "lo último que
    guardaste, primero"), kept by Vesper as Kodyfin's `mylist.json` did.
  - **Mi lista para todo** (`services/SavedTitles.kt`, `services/Elsewhere.kt`; Kodyfin's elsewhere). A
    title of no one's saved from its sheet (PersonaFicha) is kept on the device, never in Jellyfin.
    - **The daily look** (DailyKeeper, after Termina la saga): each saved title not looked at today, the
      library's by the index, the others by TMDb's details with `watch/providers` appended, one request
      a title after a pause, where it is among Mis servicios (a subscription's, free or with ads first;
      rentals and purchases only with Mostrar alquiler y compra).
    - **In Mi lista**, after every favourite, the last saved first: one the library has since as its own
      card; one a service of theirs has as that service's, TMDb's poster with the service's logo where
      the V goes; the others unseen until one has them. Its hero names the service ("En Netflix", its
      logo first), has TMDb's backdrop, facts and a line of plot, then "OK la abre en Netflix · Dónde
      verla, según JustWatch". OK opens the service's app, on a search where it has one.
    - **Inicio tells an arrival** once, 1.2 s after it shows: "«Título» ya está en Netflix", "ya está en
      Vesper", or "«Título» y 2 más de tu lista ya se pueden ver", for six seconds. An arrival is a title
      that was nowhere at the last look; it is news until Inicio tells it.
    - **Not built yet:** taking such a title out of Mi lista once it shows there (its sheet opens only
      from someone's page), and saving a service's title (someone's Para ver, Buscar).
- **The weather beside the clock** (`weather/`, the boards' `.clock .wx`). It follows Kodyfin's
  kodyfin.weather, with the names its `tools/check_server.py` checks against Open-Meteo's document.
  - **What it shows.** The sky's icon (a moon at night, by today's sunrise and sunset) and the
    temperature, before the time on every screen with a clock, on the clock's glass capsule (below). A forecast older
    than 90 minutes is not shown.
  - **Where.** The network's place (GeoJS), asked once a day at most, or within the hour while there
    is none. Without one, the capital of the device's time zone. The coordinates are kept to 0.01
    degrees in the app's own preferences. They never reach a log, and the log names only the service
    asked and how it went.
  - **When.** Open-Meteo, every half hour, only while Vesper is started: never while the TV sleeps or
    another app is in front. One request at a time, with a pause before each, and none in Inicio's
    first 8 seconds.
  - **Credit.** Open-Meteo's data is CC BY 4.0, credited in Ajustes' Acerca de.
  - **Not built yet:** a city typed in Ajustes, and the hours ahead (Kodyfin's control centre).
- **Nuevo episodio and Nueva temporada** (the boards MiLista, RejillaSeries, InicioTop10). The chips sit
  on series posters in Inicio's rows, the Series and Anime grids and Mi lista.
  - **The rule** is Kodyfin's (`following.label`), read from Jellyfin alone (`FreshRule`, tested). A
    series gets a chip when its next episode for the household came in the last 14 days, after the
    last episode they watched. NextUp gives the next episodes (`/Shows/NextUp`). For each that is
    recent, the last episode played (`/Items`, `isPlayed`, sorted by `DatePlayed`) gives the date.
    Nueva temporada is for a next episode in a later season than that one.
  - **When.** Inicio asks 1.5 s after it shows, so its own requests go first, and again after
    something plays. The grids and Mi lista use what was heard, kept 10 minutes. A chip shows once it
    is heard, and never holds a row back.
  - **The server, 8 December 2026:** NextUp listed 11 series. One had a next episode from the last two
    weeks, but it came before the episode watched last, so no chip shows today.
- **Porque viste «…»** (the board InicioTop10; Kodyfin's `discovery.because`). Inicio's row after
  Top 10, as the spec orders them (Elegidas para ti comes between them, below).
  - **The source.** The last 100 films and episodes played (`/Items`, `isPlayed`, sorted by
    `DatePlayed`) give the last 8 titles watched, an episode counting as its series. Each day another
    of them leads, by the date (`Because.sources`, tested).
  - **The row.** Jellyfin's titles like it (`/Items/{itemId}/Similar`, 40), in its order: films and
    series not begun, none rated under 5, never the source again, one card per title, 20 at most. A
    source with fewer than 4 gives way to the next, 3 tries at most. It loads with Inicio's other rows,
    in parallel; when it fails, Inicio shows without it.
  - **The server, 8 December 2026:** the last plays gave 8 sources (7 films, a series), and each
    filled the row with 20 titles.
  - **Not like Kodyfin yet:** it reads no ratings (No me gusta never led the row there), and the
    children's libraries are not left out.
- **Top 10 de la semana** (the board InicioTop10; Kodyfin's `discovery.top_ten`). Inicio's row after
  Seguir viendo: TMDb's trending films and series this week that the library has and the household has
  not finished, in TMDb's order.
  - **Made once a day, never as Inicio loads** (`daily/DailyKeeper.kt`, as Kodyfin's daily rows). It
    starts 45 s after Vesper does, while Vesper is in front. Each request waits until nobody has pressed
    a key for 10 s and nothing plays (`Quiet`), with a pause of 1.5 s before it. The weather now waits
    the same way.
  - **The library's index** (`ServerIndex`, Kodyfin's `serverindex`). Every film and series with its
    TMDb id (`/Items`, `ProviderIds`, pages of 1000, about 0.5 MB each), kept in the app's files. It is
    read whole at first and every 7 days. Each day in between, only what the server saved since the
    last sync, a day early (`minDateLastSaved`). It is read whole again when the server's count of
    films or series no longer matches the index's: an update cannot see what left.
  - **The ranking** (`Top10`, tested). TMDb's trending pages (`/3/trending/all/week`, Spanish, up to
    5), matched by kind and TMDb id. Jellyfin says which are finished (`/Items` by `ids`). It keeps the
    ten and 4 to stand in, written with the day. Inicio asks for those titles as they are now, leaves
    out what was finished since, and shows ten (none under 3). A list up to 3 days old still shows.
  - **The look.** Each card has its place in large hollow figures (Inter 820 at 300 px, a white
    fading from .42 to .04 inside a 2 px outline at .55; Claro's near black). The poster sits 124 px
    in, over the figures. The focused card settles with its figure at the gutter. The hero says
    "N.º 2 de la semana" in a glass pill over the logo. The row's name has its quiet note,
    "Películas y series". Ajustes' Acerca de credits TMDB as its terms ask.
  - **The key** is the household's (`.env`'s `TMDB_API_KEY`). `tvspike.py config` writes it to the
    app's private files with the token. It is never logged: TMDb's failures name the route and the
    error's kind alone.
  - **The server and TMDb, 8 December 2026** (read only, counts only): of the 40 titles on TMDb's
    first two pages, the server has 24 (13 films, 11 series), and 9 are finished, so two pages fill
    the ten. `check_routes.py` now checks TMDb's route against TMDb's document, then one live page.
  - **The household's services' titles** come after the library's, where its ranking runs out (below).
- **Titles of the household's services in Top 10, Porque viste and Termina la saga** (the board InicioTop10's last poster,
  Netflix's mark on it; Kodyfin's `outside`, the user's wish of 30 November 2026, "SIEMPRE PRIORIZANDO
  JELLYFIN"; `daily/Outside.kt`, tested in `OutsideRowsTest`).
  - **Jellyfin first.** A row shows the library's titles first. The services' fill the places after
    them, a third of the row and half as many as the library's at most (`Outside.share`: 14 and 6 of a
    full Porque viste, 10 and 5 of a row of the library's 10), so never its first places and never a row
    of theirs alone. Top 10, a ranking, takes them only where the library's run out, three at most,
    numbered after the library's; the hero's "N.º 2 de la semana" is for the library's alone. A title
    the library has (by TMDb id, or by name and year in the same row) is never a service's.
  - **Only the household's services** (Mis servicios: a subscription, free or with ads; rentals and
    purchases with Mostrar alquiler y compra), and only a good suggestion: a poster, never an adult
    title, rated 6 or more by 50 votes at least (Top 10 aside). A service switched off loses its titles
    at the next Inicio, and a rental its card once rentals no longer count.
  - **Made once a day** by `DailyKeeper`, after Mi lista's look, never as Inicio loads, a title in one row
    only, in Kodyfin's order. Termina la saga's are the next film of each saga begun when the library
    lacks it (`FinishSagas.gapPart`, noted with the day's picks; a film finished is never offered again).
    Porque viste's sources today (the 3 Inicio may try, one request to Jellyfin) each get TMDb's
    recommendations (`/3/movie/{id}/recommendations` or `/3/tv/{id}/recommendations`, a request each);
    Top 10's are this week's trending titles the library lacks, as Top 10 read them. A candidate
    counts once TMDb's details with where to watch appended say a service of theirs has it: a request a
    title, kept a week (`outside-looks.json`), 50 a day at most, 12 a source and 6 for Top 10, so the
    rows fill over a few days. Each row keeps 8 (Top 10 4), to stand in for those dropped. Kept in
    `outside-rows.json` with the services and rentals they were made for: a service switched on, or
    rentals, makes them again within the hour. With no service of theirs nothing is asked.
  - **The look.** TMDb's poster with the service's official logo top left, where the board puts it.
    Focused, the hero shows TMDb's backdrop, the service's logo and "EN NETFLIX" over the name, the
    facts as the library's, one line of plot, and "OK la abre en Netflix · Dónde verla, según JustWatch".
    OK opens the service's app, on the title's search where it has one, as Mi lista, Buscar and the
    person page do. The screensaver keeps the library's titles alone.
  - **Not like Kodyfin yet:** nothing is put aside (No me interesa, Ya la he visto): Vesper has no item
    menu for them, nor Trakt's history.
- **Inicio tries again.** As Android's home, Vesper may start before the network: a failure now
  retries after 2 s, doubling to 30 s, while Vesper is in front, and a reload that fails keeps the
  rows on show.
- **La saga «…»** (the boards Pelicula and PeliculaFilas; Kodyfin's `kodyfin.saga`). A film page's row
  between Reparto and Más como esta.
  - **What it holds.** The library's films of the film's TMDb collection, in release order. The
    collection's name is TMDb's, without its "Colección" (`Sagas.cleanName`, tested). Only films
    already out show, and the page's own film always does. It needs 2 films, and Más como esta leaves
    them out.
  - **Where the collection comes from** (`tmdb/Sagas.kt`). The server's `TmdbCollection` id counts
    only where it differs from the film's own TMDb id. Otherwise TMDb is asked (`/3/movie/{id}`),
    then the collection itself (`/3/collection/{id}`, Spanish). The answers are kept in the app's
    files: a film's collection 90 days, a collection 30. The films are found through the daily index,
    and their cards come in one request.
  - **The wait.** Más como esta, about 0.4 s, is what a film's page waits for anyway. The saga gets
    0.4 s more at most. A lookup that comes later is still kept, so the next opening shows it. The
    page never adds the row after it has shown.
  - **The look.** Landscape cards with their logos (352×198, 32 apart). Films watched carry the tick.
    The page's own film carries "Estás aquí" and its bar. Under each card goes its year and length,
    then **Vista** or, for the page's own film, its 4K and HDR. OK on the page's own film goes back to
    its buttons.
  - **The server, 8 December 2026** (read only, counts only):
    - Of 14014 films, 10782 name a collection, but 9781 of those name the film's own id.
    - The 1001 left name 536 collections. 223 of them hold 2 or more of the server's films, 649 films
      in all, and 59 of the 444 films watched are among them.
    - TMDb gives the rest at the page's first opening. From the PC, TMDb answered in 0.1 to 0.3 s,
      and Similar in 0.4 s.
- **Termina la saga** (Kodyfin's `discovery.sagas`; no board draws it, so it is a poster row like
  Porque viste). It is Inicio's last row for now, after the new series, as in Kodyfin's order.
  - **Made once a day** (`FinishSagas`, tested; `DailyKeeper`, after Top 10, never as Inicio loads).
    It reads the films finished in one request (`/Items`, `isPlayed`, the latest first). It finds
    each one's collection as the film page does: the server's when trusted, else Sagas' cache, else
    TMDb. TMDb is asked about 100 films a day at most, the latest finished first, so the rest come
    over the next days. Each collection's films come from the cache or TMDb.
  - **The next film** is the first not finished after the last one finished, else one left out
    before it. A film missing from the library is never skipped to offer a later one, and a film
    not out yet is no next film. The sagas continued most lately come first. 20 show, and 6 more
    are kept to stand in.
  - **On Inicio.** The day's films are read as they are now, and those begun or finished since are
    left out. Porque viste offers no film of a saga begun: neither the next ones nor those after
    them, which would come out of order.
  - **The server and TMDb, 8 December 2026** (read only, counts only): of the 444 films finished, 87
    name their collection on the server. TMDb was asked about 100 more, as on the first day. That gave
    67 sagas begun: 22 have their next film in the library, 41 are finished, and in 4 the next film
    is missing. 28 later films wait their turn.
- **Próximamente** (the board InicioProximamente; Kodyfin's `kodyfin.upcoming`). A poster row after the
  new series: «Próximamente · De lo que sigues».
  - **Followed** means in Mi lista, or played or begun in the last 60 days (three requests at once).
  - **Made once a day** (`Upcoming`, tested; `DailyKeeper`, after Termina la saga, never as Inicio loads).
    Each followed series' TMDb id comes from the index. TMDb's `tv/{id}` says what comes next: its next
    episode, with its day or none yet; else, for a series that goes on, the first season TMDb lists
    after the last aired. A day passed says nothing, as in Kodyfin. At most 60 series a day, the latest
    followed first; a series in two copies is asked once.
  - **The row** goes by the soonest day, then those with none. 20 cards show, the days passed since
    the list was made left out. Each poster's chip says the season, or the episode, and the day:
    «T3 · 30 ENE», «T2 · E7 · HOY», «T4 · 2027» (further than 120 days, where TMDb's dates are often
    placeholders, only the year), «T3» with none.
  - **Its hero**, over the logo as the board draws it: «Nueva temporada · llega el 16 de enero»,
    «Nuevo episodio · llega el viernes 4», «Estreno · aún sin fecha».
  - **Under the row**: «Te avisamos en Inicio el día que llegue». On the day, Inicio says it once at the
    top, after Mi lista's arrivals: «Hoy: nuevo episodio de «X»», «Hoy: nueva temporada de «X»», «Hoy
    se estrena «X»», «Hoy: novedades de «X» y «Y»».
  - **Left for later**: Mi lista's titles from the household's services (Kodyfin added their next
    episodes and films' releases in Spain) and Trakt's calendar. Ajustes' switch for the row came with Ajustes ›
    Inicio's rows; the board's Recomendado en YouTube row, and the series page and the heroes saying when, on 11
    December 2026 (below).
- **Elegidas para ti, the carousel's reasons and the themed rows** (the board Main's line over the logo,
  BuscarIA's spark; Kodyfin's daily AI pass, `kodyfin.ai` and `kodyfin.themes`; `ai/Taste.kt`,
  `ai/DailyAi.kt`, `ai/Reasons.kt`, `ai/Themes.kt`, `daily/AiRows.kt`, tested in `TasteTest`,
  `ReasonsTest`, `ThemesTest`, `DailyAiTest` and `AiRowsTest`, Gemini a fake there).
  - **One request to Gemini a day**, with Ponme al día's key, in its turn among the recaps'
    (`Recaps.daily`), at temperature 0.4. `DailyKeeper` makes it after its TMDb part (which may now fail
    without stopping it), never as Inicio loads; each request to Jellyfin before it waits for `Quiet` and
    its pause. 3 tries a day at most, none more once Google refuses the key, the region, the model or the
    request, or the day's quota is spent. Kept in `ai-rows.json`: a set shows 3 days, so a day with no
    answer shows the last. Without a key, or before the first answer, none of it shows.
  - **What Gemini is sent**: a title's name, year, kind, three genres and TMDb rating, and for a title of
    the household's services its premise (TMDb's first sentences, 120 characters at most). The titles go
    as numbers, never an id. With them, the 50 titles finished or rated most lately (the 20 rated sure to
    go) with what the household said of them (Me encanta, Me gusta, No me gusta), and the names the themed
    rows had in the last days (9). The log counts titles, requests and tokens, and names none.
  - **The history** (`Taste.history`, Kodyfin's discovery): the films and episodes played (300 and 500,
    the latest first), what is begun (`/UserItems/Resume`), what was liked (`/Items` with the `Likes`
    filter) or saved in Mi lista, and Kodyfin's ratings that came over (`ratings.json`, No me gusta
    included, which Jellyfin cannot list; the server says what each is now). Each genre weighs by what was
    finished, watched in part, dropped early and rated, the recent more (half after 120 days).
  - **The candidates** (`Taste.scored`): the library's films and series rated 6 or more and never played
    (`/Items`, the best rated first, 2000 at most) that match the taste; never one begun, finished or rated
    (a rating says it was seen), a children's library's (named Infantil, Niños, Kids...), Top 10's, a
    saga's or a carousel pick. 60 go for Elegidas para ti (8 at most led by one genre, 30 % series),
    140 more for the themes, and 12 of the household's services': what Porque viste's sources left at
    TMDb (kept with the day's rows in `outside-rows.json`), in no other row, none Kodyfin put aside
    (`dismissed.json`), checked again on Inicio.
  - **Elegidas para ti** (row key `picks`), after Top 10 and before Porque viste, which then offers none
    of them: Gemini picks about 15 by number, each with a line on why. Each line is checked against what
    was sent (`Reasons`): a hook of the data (a title watched that shares a genre, or the rating as sent),
    in the singular, naming no person, place, length, episodes, award, praise, year or rating not sent,
    nor a title rated No me gusta; "te encantó" and "te gustó" only as the ratings say, else "viste"; no
    form in more than a third of the row, no title watched in more than two lines. A line that fails gives
    way to one made of the data ("Más suspense, como en «X»", "Suspense con un 7,8 en TMDb"), and a title
    with none left goes. On Inicio the titles begun or rated since go, and the row needs 4.
  - **The carousel's reasons**: a line for each of the day's picks, checked the same way, over the logo as
    Main draws it (the spark 22 px in the accent, 10 px, the line in `reason`). A focused card of Elegidas
    para ti says its own there, where no other line (Top 10's place, a service, Próximamente's) stands.
  - **The themed rows** (row keys `themed:0` to `themed:2`, by place whatever the day's names; one switch,
    `themed`): with 20 candidates or more, Gemini proposes 2 or 3, each a name and 12 to 15 numbers. A
    name goes when it is too short or long, praises, names someone, somewhere or a title watched, says
    only a genre or a kind, says how long or how many episodes (nothing sent tells), says its titles were
    seen or loved ("Dramas y misterios que viste", the TV's first day, 8 December 2026: they are titles the
    household has not seen; a set kept from before drops such a theme as it shows), or was said in the
    last days. What a name claims (series, films, anime, a genre, a decade, classic, recent) keeps only the
    titles the data says so of; a theme needs 10, none of Elegidas para ti's nor another theme's. On
    Inicio they come after Porque viste, after the new series and after Próximamente, the library's titles
    first and the services' a third at most (`Outside.mix`), and each needs 6 once the rows above took
    theirs: Top 10, Porque viste and the AI rows show a title once among them.
  - **The look**: the spark (28 px, the accent) 12 px before the row's name, and the note "con Gemini".
    Ajustes › Inicio has a switch for Elegidas para ti and one for the themed rows; switched off, they ask
    for nothing.
  - **Checked**: the routes against the server's document (`check_routes.py`: the `Likes` filter,
    `enableImages` on Resume, `RecursiveItemCount`). One live request from the PC on invented titles
    (8 December 2026; two tries before it got 503, a busy model): Flash-Lite answered in 4 s (2319 + 813
    tokens for 27 titles, 10 of history, 2 picks). Its 15 lines for Elegidas para ti and 2 for the
    carousel all passed the checks, one "te gustó" became "viste" (that title had no rating), and 4 gave
    way to lines made of the data so that no form fills more than a third of the row. Its one theme,
    "Series de …", went: Elegidas para ti had taken 15 of the 25 titles, and 8 of the 12 it named were
    films. The day's real pool holds 200. Not yet seen on the TV.
  - **Not like Kodyfin yet**: the lines show in the hero, not under each card; the switches show even
    without a key; what Kodyfin put aside leaves only the services' titles of the themed rows.

## Inicio's rows from Kodyfin, its libraries and the hour (phase 1, 8 December 2026: built, not yet seen on the TV)

The user, 8 December 2026: «Veo que ahora mismo en Inicio faltan muchas filas que sí estaban en Kodyfin; además no veo
ajustes para activar y desactivar bibliotecas de Jellyfin». Then the order they approved the same day.

- **What Inicio shows, in its own order** (the household's approved order; `InicioPrefs.ORDER`): the carousel, the apps,
  Seguir viendo, Top 10, Elegidas para ti, Porque viste, the first themed row, **Ahora en directo**, **Recomendado para
  ti**, Películas nuevas, Series con capítulos nuevos, **Seguir escuchando**, the second themed row, **Explorar por
  género**, **De tus géneros, sin ver**, Próximamente, **Seguir jugando**, the third themed row, Termina la saga,
  **Bibliotecas** and **a row per library**. Elegidas para ti and the themed rows keep their places; without a Gemini key
  or before the first daily AI pass they are not there (they were never drawn empty).
- **The household's order wins where they moved a row.** Mover in Ajustes › Inicio now remembers which rows it moved
  (`InicioPrefs.pinned`, the preference `moved`): those keep their place, and every other row follows Inicio's own order,
  so a new default reaches them. An order saved before this, with no such record, gives its moved rows by Inicio's order
  of then: the fewest rows that, taken out, leave the rest in that order (`RowOrder.moved`, a longest common subsequence).
- **Recomendado para ti** (Kodyfin's `discovery.recommended`, `daily/Discovery.kt`, tested in `DiscoveryTest`). Made once
  a day by the daily work, never as Inicio loads. Its seeds: of the films and series finished in the last year (none rated
  No me gusta), the 12 best by how recent (half after 120 days), how well rated and whether the household liked or saved
  them; 6 of them a day, another set the next. TMDb's recommendations for each (`/3/movie/{id}/recommendations`,
  `/3/tv/{id}/recommendations`, each seed's list kept a week in `discovery-recs.json`) make one list: a title scores its
  seed's weight for each seed that recommends it, less the further down TMDb lists it. Of those the library has (the index's
  TMDb ids; a request a hundred for how they are now): never one begun or rated, none rated under 5, none of Top 10's or a
  saga's (Termina la saga offers them in order), none of a children's library unless nothing else is left, 26 kept. On
  Inicio its titles are read as they are now, in the AI rows' request by ids, and it leaves out today's picks and what Top
  10, Porque viste and the new films and series show; it needs 4. The household's services fill the places after the
  library's, a third at most (`Outside.mix`): TMDb's recommendations the library lacks, the best first, checked against
  where to watch them in Spain as Porque viste's are.
- **De tus géneros, sin ver** (Kodyfin's `discovery.unwatched`). The library's films and series never played, rated 6 or
  more (the AI rows' read, the best rated 2000), scored by the taste (`Taste.scored`: genre weights from the last year's
  plays, the recent more, the dropped against; Me encanta 1.2, Me gusta 0.8, saved 0.4, No me gusta -1; the rating; how new;
  a title TMDb also recommends for the seeds 0.6 more; the day's turn), at most 5 led by one genre, none of Recomendado's,
  Top 10's or a saga's. The services' share: TMDb's discover of the household's three favourite genres on their services'
  plans in Spain (`/3/discover/movie` and `/3/discover/tv` with `with_genres`, `vote_count.gte=200`), films and series by
  turns, scored by the same taste.
- **Explorar por género** (Kodyfin's `genre_tiles`). The daily index now keeps each title's genres (by Vesper's names, so
  "Action & Adventure" is Acción), community rating and the day it came; the index of before them is read whole once (its
  file `vesper-index 3`; the old one serves meanwhile). A tile for each genre with 12 titles or more, films and series
  together, one per title, the household's genres first, then the largest, 20 at most; its backdrop a title rated 7 or
  more (another first each day, no two tiles the same), its three newest titles' names, both from one or two requests by
  ids in the daily pass. On Inicio each tile is counted again from the index, so a library switched off leaves at once.
  The tile (the apps' 320x180, Vesper's board look): the picture, its shade, the genre and "845 películas · 132 series".
  Its hero (Kodyfin's "A tile's hero"): the name in the display font, the count, «Lo último: A, B y C.» (as many as fit on
  one line) and «OK para verlas todas, con orden y filtros». OK opens the genre's grid: films and series of every library on
  (Todo, Películas and Series pills), the genre by every name the server gives it; its Género panel narrows to a second
  genre. The grids' Género panels now merge a genre's names too.
- **Bibliotecas and a row per library** (Kodyfin's mockup 27). A tile per library of films or series in the server's
  order, its name without the numeric prefix; Estrenos cine has both while switched on, and the server's first library of
  films (Novedades Películas) keeps its tile but no row, as Películas nuevas shows its newest. Each library's tile and row
  come from one request (`/Items` with `parentId`, the 24 newest with `enableTotalRecordCount`): its newest backdrop, its
  count (Jellyfin's count of the library's films or series: a title is once in a library) and its 20 newest, one card per
  title (a series by its newest episode). OK on a tile opens the library's grid, named as its tile, with its own order kept.
- **Ahora en directo** (`ui/Inicio.kt`, Directo's own cards and caption). The channels watched last first, the newest
  first, then the household's favourite channels (Directo's heart) not among them as Directo lists them, each card with
  what is on, the live chip and the channel's mark, «Ahora: …» and how long is left under it, the programme's bar; its
  hero as Directo's (the chip and channel, the programme, its times and plot, the bar). OK puts the channel on, or opens a
  broadcaster's app. After the favourites come Vesper's own channels made of the library (Tu biblioteca,
  `live/LibraryKeeper.kt`) not among either, each with its days in the guide (`liveRowChannels`). It reads what En
  directo keeps (`LiveKeeper`, the library's channels with it), nothing new: with nothing watched, no favourites and no
  library channel made yet the row is not there.
  - **The channels watched last** (the user's review on the TV: "Veo en Ahora en directo siempre los primeros de
    la lista, no los últimos reproducidos"; `live/Watched.kt`, tested in `ChannelsWatchedTest` and `AhoraEnDirectoTest`).
    The channel player notes a channel once its picture has run a minute (zapping past one does not count, nor the
    spike's runs from the computer), on the device only (`LiveWatched`, the app's preferences): the newest first, four
    weeks and three dozen channels at most, never sent anywhere. The history is a Compose state, so the row has moved
    under the player and Inicio shows it in its new order as it comes back. A channel no longer offered drops out; a
    library channel watched shows only while its guide has something on (nothing else of it can be put on). An app's
    channel opens its app and is never noted. The row keeps no length of its own (it never had one).
- **Seguir escuchando and Seguir jugando** (`ui/InicioShelves.kt`). Their places, switches and order are built; their items
  come from a provider (`InicioShelf`: the recent items with a picture, a title and a line, and what OK does, and whether
  something plays now), which YouTube Music's and Juegos' work register (`InicioShelves.listening`, `.games`). Until then
  the rows are empty and folded away; Seguir jugando shows only with games. Juegos, now in main, has what its provider
  reads: `RecentGames.recent` (each game's name, console, card and the picture of where it was left) and
  `continueGame`, whose `Launch` MainActivity's game layer opens (`gaming`), the hook the provider's OK needs.
  - **The one just played first, as Inicio shows again** (the same review: "Seguir jugando, Seguir escuchando, ¿no se
    ordenan con lo último?"). Both rows were already newest first (Vesper's own plays of music, then YouTube Music's
    Escuchar de nuevo; the games by the time each was left), but Inicio read them once, as it filled, so a game left or an
    album played moved only after the app started again. Each part now has a version its plays move
    (`InicioShelf.version`: `MusicRecent.version`, the games' `gamesRefresh`), and Inicio reads a row again when its
    version moved while Inicio was out of sight (a page, the player or a game over it, another app in front) or in the
    frame it comes back (a game's layer goes as its version moves), never while it shows, where a card would move under
    the focus: music put on from the row's own card waits until Inicio is next covered (`InicioShelves.stale`, tested in
    `RecentRowsTest`). A recent listen played from the row is noted too, so it comes first as well.
- **Rows Inicio fills itself.** Ahora en directo, Seguir escuchando and jugando and each library's tile and row hold their
  places empty, taking no room, and fill one at a time as the focus comes within two rows of them, or once nobody has
  pressed a key for 2.5 s (after Inicio's first 4 s); only below the focus, so nothing above it grows. Nothing new is asked
  as Inicio loads, but the server's libraries the very first time (one `/UserViews`, kept on the device after, and asked
  again once a day by the daily pass and as Ajustes › Inicio opens).
- **Bibliotecas de Jellyfin** (Ajustes › Inicio). Every library of films and series of the server, each with a switch, all
  on by default, kept on the device (`jellyfin/Libraries.kt`, `LibraryPrefs`). A library switched off is nowhere in
  Vesper: its titles are read by id once as it goes off (and again once a day, a title added since leaving too), and every
  listing leaves them out (`Server`'s `shown`: Inicio's rows, the carousel, the rail's grids, Buscar, Mi lista, a page's
  Más como esta and saga, someone's titles, the end panel, the AI rows' and Buscar con IA's candidates, the daily rows).
  An episode goes by its series; a film in two libraries keeps its copy in a library on (a daily list takes that copy,
  `Hidden.visible`). Its tile and row go, and it comes back when switched on. Mi lista keeps the dates of a favourite
  hidden so, for when it comes back. A library added to the server since the daily pass shows its new titles until the next.
  Tu biblioteca's channels (`live/LibraryKeeper.kt`) leave a library switched off out of the pool they make once a day:
  as a day of theirs once made stays as it is (today's and tomorrow's), its titles leave them within two days.
- **Inicio según la hora** (Ajustes › Inicio, on by default; `ui/HourOrder.kt`, tested in `HourOrderTest`). The same rows,
  never one hidden, reordered by the time and the week: from 19:00 Elegidas para ti, Recomendado and Top 10 rise after
  Seguir viendo; on Saturday and Sunday from 7 to 14 the rows of the anime and children's libraries; from midnight to 6
  Seguir viendo and the new episodes; while music plays (Seguir escuchando's provider says so) that row comes first. The
  rows rise to the first places not held by a row moved by hand, which stays where the household put it. The moment is
  read again only while the focus is at the top (the carousel, the apps), never while it is in the rows.
- **The daily work** now reads the household's taste once for the discovery rows and the AI's (`DailyKeeper.readTaste`),
  makes the discovery rows (`discovery-rows.json`) after Top 10, Termina la saga and Próximamente and before the services'
  titles, and the AI rows leave Recomendado's and De tus géneros' titles to them (Kodyfin's order). Its parts fail apart.
- **Checked**: the routes (`check_routes.py`: `/Items` with `parentId`, `genres` and `enableTotalRecordCount`, `/UserViews`,
  TMDb's discover by genres) against the server's document (API 12.4.0) and TMDb's, live where TMDb's leaves fields out.
  Tests: `DiscoveryTest`, `LibrariesTest`, `HourOrderTest`, `RowOrderTest` (434 in all). Drawn on the PC with invented
  titles in Oscuro and Claro (`inicio`, `inicio-tarde`, `ajustes-inicio`): the focus walks every row in the approved order,
  Ahora en directo filling as it nears, Seguir escuchando and jugando passed over while empty; a genre's and a library's
  tile with their heroes; the evening's order; the switches. Elegidas para ti and a themed row show there because the shots
  hand Inicio the day's AI rows; on the TV they show once the daily AI pass has run with a Gemini key.
- **Not like Kodyfin yet**: Ahora en directo is new (Kodyfin had no live TV in its last weeks); a genre tile counts films and
  series (Kodyfin's films alone); the library tiles count by Jellyfin's count of the library (Kodyfin's index counted one
  per title); the libraries switched off leave everything (Kodyfin's left only Inicio's tiles and rows, the grids having
  their own choices).

**To see on the TV, in order** (once the daily pass has run: its log says "daily: discovery, … genre tiles"):

1. The daily pass's first run after the update: the index read whole once (its log, "read whole"), then the discovery
   line with Recomendado's, De tus géneros' and the tiles' counts.
2. Inicio in its approved order: Ahora en directo after the first themed row (the channels marked in Directo, then Tu
   biblioteca's), the new rows in their places, Bibliotecas and the libraries' rows at the bottom filling as the focus
   nears them (no stall).
3. A genre tile's hero and OK: its grid of films and series, Películas and Series pills, Género narrowing it.
4. A library tile: its count and backdrop, OK on its grid named as the tile; Estrenos cine's tile while on, Novedades
   Películas with a tile but no row.
5. Ajustes › Inicio: switch a library off (a small one), then Inicio, Películas' grid and Buscar without its titles; on
   again, back. The rows' switches for the new rows; Mover still holding a row where it is put.
6. Inicio según la hora: in the evening Elegidas para ti, Recomendado and Top 10 after Seguir viendo; nothing moving while
   the focus is in the rows.
7. The fluidity walk with the new rows (`tvspike.py fluidity`), as the rows grow longer and tiles are new nodes.

## The player's controls (phase 1, 8 December 2026: built, not yet seen on the TV)

What the app plays now has its controls (`player/Osd.kt`, the boards Reproductor, ReproductorPausa and
ReproductorAudio), drawn in the boards' pixels over the video, dark in every mode. The bench's runs keep
their old overlays (`overlay` none or tint); the app's own plays ask for `osd`.

- **Keys, as Netflix's and Kodyfin's.** With nothing on screen, Left and Right step 10 s and bring the
  bar; the steps add up, a held key's too, and playback goes where the knob is 0.65 s after the last one.
  OK pauses or plays, Up and Down bring the controls, Back leaves. With the controls up, the focus
  starts on the bar, where Left, Right and OK do the same; Down goes to the first pill (until 8 December
  2026 to the nearest one below the bar's middle, ¿Qué me he perdido?, and an OK after it asked Gemini).
  Back hides them,
  and they go by themselves 5 s after the last key. The remote's media keys work too.
- **The controls.** The V and "Reproducción directa · 4K · Dolby Vision" (Vesper never converts) top
  left, and under it what plays: the logo, or the name, and an episode's line; when it ends and the clock top
  right; at the foot the bar, with the played part in the accent and the chapters' ticks from Jellyfin, where
  it is and what is left, and the pills Pausa and Audio y subtítulos. What plays sat at the foot, over the bar,
  until 8 December 2026; it went to the top, as Netflix and Disney+ keep it, so the foot holds only what must be
  there (an opening's skip, the bar and its times, the pills) and the subtitles keep their place over it.
- **The pause screen.** A pause left 5 s, as the controls go, dims the frame and says what plays: the
  logo, the facts, the plot in four lines, where it is and when it would end now. Any key only closes
  it, back to the paused player with its bar.
- **Audio y subtítulos.** A panel at the right lists the audio tracks ("Español · 5.1 · Dolby
  Digital+") and the subtitles ("Español (forzados)" over "Solo carteles y otros idiomas", "Español
  completos", Desactivados), with the file's own title under a track when it says more than the
  language ("Castellano", "Latino", "SDH"). It opens on the audio playing. A pick plays at once and the
  panel stays. It pauses the video while it is open and plays it again as it closes, only when it
  paused it (the board's "En pausa mientras eliges · sigue al cerrar").
- **The panels' groups** (the user, 8 December 2026: «el menú de audio y subtítulos y en general los menús de durante la
  reproducción son messy»; «no hay secciones bien definidas, con muchas opciones es difícil leer a qué pertenece cada
  cosa»). Audio y subtítulos lists its options in three groups, Audio, Subtítulos (the translation with them) and Más,
  each under its quiet heading (`PanelGroup`), the groups 30 px apart, over nothing; the translation's spark follows
  its name, so the group's names keep one column. Info's Reproducción rows are a group alike. The subtitles keep left
  of the next episode's card, which they crossed (an anime's ending sings its lines over the credits).
  - For an evening each group lay on a faint card of its own, the choice in use under a veil. On the TV: «una caja
    extraña que se acopla mal al efecto de selección»: the focused row grew past the card's edges and its light fill
    lay over the veil, two rounded shapes one inside the other. Now nothing is behind a row at rest: the choice in use
    is told by its tick and its name a little bolder (660 where the rest are 560), never a box.
  - Every row of a side panel (Audio y subtítulos, Info, the Temporizador's, Sincronización's and Versión's choices,
    Episodios, Reparto, ¿Quién es este?, Buscar una escena, and Juegos' pause menu) takes the focus as Ajustes' rows do
    (`panelFocus`, after `SettingsRow`): the light fill comes in over 220 ms and the row grows 3 %, no shadow.
  - The lists run the panel's whole height (`PanelColumn`: 56 px of room at the top, 48 at the foot, as `.side`'s
    padding) and scroll as little as they must to keep the focused row 24 px from the screen's edges (`KeepRoom`):
    brought only just into view, a grown row was cut where the list ended. Ajustes › Reproducción's rows keep 16.
  - Drawn on the PC with invented tracks (`osd`, `osd-pausa`, `osd-serie`, and `osdPaneles`' strips of a move in
    each panel); not yet seen on the TV.
- **Subtitles that set themselves** (Kodyfin's rule, `TrackRules`, tested): Spanish when the audio is in
  another language, a full track before a forced one; with Spanish audio only the forced ones. A track's
  language is its code, else its title's words, as many files have none. The user had seen no
  subtitles on the TV: Media3 picks only a track the file marks as default.
- **The player closes itself** when the film ends or cannot play, back to the page it came from.
- **The subtitles stay over the controls** (the user, 8 December 2026: «No me gusta que desaparezcan los subtítulos al
  pausar y navegar por las opciones de reproducción»). While the controls show, paused or playing, the lines of the
  picture's lower half keep 24 px over the controls' foot, whose top the controls measure as they lay out (the skip
  when it shows, else the parts' names over the bar, else the bar), rising and coming down with the controls' fade
  (180 ms, a move alone) and following the foot as the skip comes or goes (220 ms). Text rises from where its last
  line ends (the look's margin under it), PGS and VobSub pictures (in a view of their own) from where the lowest on
  show ends, as their own place and height say, and libass's lines, which nothing tells, from the picture's foot,
  where they may sit. The upper half stays where it is, so a sign at the top never leaves the screen: the layer draws each view's
  upper half in place and its lower half lifted (`SubtitleLayer.drawChild`), as libass draws a whole picture in one
  view. Until that day they faded out under the controls, and before that the whole layer rose 340 px to the
  picture's middle. Beside a side panel they stay at their height, left of it, so a choice made there can be judged;
  the pause screen, ¿Qué me he perdido? and the end panel hide them as before. Drawn on the PC frame by frame
  (`osd-letrero`, `osd-pgs`, `osd-ass`); not yet seen on the TV.
- **The picture's shape on Android 14** (the user, 8 December 2026: «los vídeos tienen una relación de aspecto extraña
  hasta que pauso y reanudo»). PlayerView fits its SurfaceView to the video's aspect once Media3 tells the video's size.
  Android 14, the Streamer's, moves a resized SurfaceView's picture only with the app's next frame, and inside Compose
  that frame never came while nothing else drew (b/334901521, androidx/media#1237): a 2.39:1 film stayed stretched over
  the whole screen until a pause brought the controls and their frames. Media3's opt-in workaround for a PlayerView in
  Compose (`setEnableComposeSurfaceSyncWorkaround`) syncs the resize with a frame PlayerView draws for it; it does
  nothing on other versions. Not seen on the TV yet: a 2.39:1 film and a 4:3 one must start in their shape.
- **Saltar intro** (the board Reproductor). The friend's server has no media segments (no
  intro-skipper plugin: none in 110 items), but the files' chapters name their parts: 49 of the 80
  newest episodes name their credits (ED, Ending, Credits) and 19 their opening (8 December 2026,
  counts only). `Segments` reads them (tested): a chapter named Intro, OP or Opening runs to the next
  one, neighbours of one kind join, and a part under 5 s or over half the file is none. While playback
  is in an opening or a recap, "Saltar intro" (or "Saltar resumen") comes by itself at the right with
  "Intro · termina en 1:08", focused: OK skips to its end, Back puts it away for this episode, Up or
  Down bring the controls with it, Left and Right still step. The bar marks the opening and the credits
  and names them over it.
- **Siguiente episodio** (the board ReproductorSiguiente). As an episode's credits begin (their chapter
  in the file's last 40 %, else a preview's in its last 20 %, else 30 s before the end), a card brings
  the next one: its still, "Siguiente episodio en 7 s", its name, number and length, Ver ahora and Ver
  créditos, and a line that grows a second at a time; a pause holds the count. At 10 s it plays, in the
  same player: the display keeps its mode unless the next one's rate differs, so no HDMI resync comes
  between episodes. Ver créditos (or Back) lets them run, and the next one plays at the end. A next
  episode begun before goes on where it was left. The pill Siguiente episodio plays it at once. The
  next one is the episode after this in the series' order (`Episodes` with `startItemId`), watched or
  not.
- **¿Sigues ahí?** (Kodyfin's). After two episodes that followed by themselves with no key, the third
  one's card asks instead, with no count: Seguir viendo or Salir; unanswered, the player stops at the
  end. Any key starts the count of episodes again.
- **Episodios** (the board ReproductorEpisodios), an episode's pill. The season's episodes beside the
  paused video, the one playing second from the top with the accent's bars and what is left of it,
  the next one focused; each with its still, its bar while begun, its tick once watched. The pill
  "Temporada 1" lists the seasons in the panel's place (Back goes back to the episodes). A pick plays
  in this same player, from where it was left; the one playing just goes on. Seasons and episodes are
  asked once a session.
- **Info** (the board ReproductorInfo) leaves the video playing: the logo, the facts, the plot; how it
  plays (Reproducción directa and the picture, the audio and "pasa a la barra" when Media3 sends it
  encoded, the subtitles, Termina a las), where Audio and Subtítulos open their panel; who directed
  it. The board's Versión row waits for the duplicates (the player does not know them yet).
- **Reparto** (the board ReproductorReparto) leaves the video playing: who is in it, with their photo
  and role, "OK abre su página" on the focused one. OK pauses the video and opens their page over it;
  Back goes back to the panel on the same row and the video plays again by itself (only when the page
  paused it). A title or a place of the rail picked on that page leaves the player for it, the person's
  page kept under the title's, so Back walks back through both.
- **¿Qué me he perdido?** (Kodyfin's, in the board PonmeAlDia's look), a pill after Reparto when the
  config holds a Gemini key and the title has a text track. It pauses the video and lays a dark screen
  over it: the spark and the question, the logo, "Los últimos 10 minutos", then what was said, in up to
  13 lines, and Seguir viendo, which plays again and hides the controls; Back goes back to them. It
  sends Gemini the subtitles of the last 10 minutes, with 10 minutes before them as context, and
  nothing after the point; a stretch with under 80 characters of dialogue is said quiet without asking.
  The subtitles are read ahead 45 s into a title, as Kodyfin did.
- **¿Quién es este?** (the board QuienEsEste, Kodyfin's). While the video waits paused, a pill under how
  it plays (Up from the bar) opens a panel of the characters the dialogue names in the last 5 minutes (10
  when 5 name fewer than two): the actor's photo, the character, the actor and when the dialogue last
  named them ("hace 1 min"), the most named and latest first, four at most. A character is found by the
  words of their name in Jellyfin's roles ("Dr. Elena Ruiz": Elena, Ruiz; a family name two share stands
  for neither; a name that is also a word counts at a sentence's start only when the text never writes it
  small), with an episode's series' regulars added. Nothing said after the moment counts, and nothing
  goes to Gemini: the board shows no text of the model's. OK opens the actor's page; the video stays
  paused, and Back comes back to the same row. It reads the dialogue the recaps read (ahead, with a key).
- **Buscar una escena** (Kodyfin's), the pill beside ¿Quién es este? (shown with a text track). As its
  panel opens, the TV's recogniser listens (`RecognizerIntent`, as Buscar's Voz): a line, or the scene in
  the viewer's words. A quote (between quotes, or after «dice», «dicen»…), else the whole request, is
  first looked for as a phrase in the dialogue, a line read with the next (a line split in two); found,
  nothing is asked. Only what no line holds goes to Gemini, with a key: the request and the whole
  dialogue numbered by line, and back come line numbers alone, kept to those sent. Up to five moments,
  each with its time and its own subtitle line in quotes («más adelante» past where the video waits),
  never a word of the model's. OK plays from 2 s before the line, the bar focused; Buscar otra listens
  again. A recogniser that covered the app whole has the paused frame drawn again as it goes.
- **Temporizador** (the board ReproductorAudio's Más, Kodyfin's sleeptimer). Its row in Audio y
  subtítulos says what it is set to and lists, in the panel's place, Desactivado, Al terminar este
  episodio (or la película), and 15, 30, 60 or 90 minutos. The minutes go on into an episode that follows
  by itself; the end goes with its title, and no next episode's card comes. Set, the controls show a moon
  and the minutes left (or «al terminar») under the end time, which ends «y se apaga» for the end. A
  minute before, a line at the top: «Se apagará en 1 minuto · OK para seguir viendo»; any key from then
  turns it off and does nothing else. As it goes off the picture fades to black over 1.5 s (on purpose
  slower than the UI's motion), playback stops and the companion (`com.kodyfin.home`'s LaunchActivity,
  target=sleep, now=1) puts the device to sleep, and the TV and the soundbar with it over HDMI-CEC; that
  needs the companion's accessibility service on, and without the companion playback only stops.
- **Español · traducidos con IA** (the board ReproductorAudio, Kodyfin's aisubs, approved 30 November
  2026; `ai/AiSubs.kt` pure and tested in `AiSubsTest`, `player/AiSubtitles.kt` on the device). Its row
  follows Desactivados, the spark in the accent, for a title with no full Spanish subtitles (none on the
  server, text or image; a lone Spanish text track that may hold only the signs is read first, only when
  that can change the outcome) and a text track in another language, with a Gemini key. Under it: «Del
  inglés, con Gemini», «Preparando la traducción…», «Se van traduciendo mientras ves», «Ya estaban en
  español» (a track of unknown language that reads in Spanish), or «Traducción en pausa: …» with why. It
  starts by itself where the subtitles that set themselves want Spanish (the audio known in another
  language). Kodyfin's translation as it was: English first, runs of 30 lines where playback is and 250
  ahead, never 30 minutes past it, the three lines before with their translation, the title's name and
  year and nothing else of it, Spain's Spanish at temperature 0.4, one request at a time 5 s apart, the
  waits after a busy Gemini or a quota, kept per item, track and file length (the newest 40). Where Kodi
  reloaded a growing SRT, Vesper draws the lines itself: a subtitle view of its own over the player's, in
  the picture's frame, the player's own subtitles off meanwhile, each line changed as a cue starts or
  ends. Another pick, or Desactivados, stops the requests. The player's subtitles and these take
  Kodyfin's look by default: white Inter with a thin outline, no band (Media3's default draws one), 44 px at 1080p;
  Ajustes' Aspecto de los subtítulos changes it (below).
  Ajustes' Traducir con IA si faltan turns that start off, and a series remembers it (below).
- **Ajustes › Reproducción** (the board AjustesDetalle, Kodyfin's Reproducción; `player/PlaySettings.kt`
  pure where it can be and tested in `PlaySettingsTest`, `ui/AjustesReproduccion.kt`). The first section of
  Ajustes, as on the board: its rows of glass on the right, Idiomas and Saltos, each value opening the
  centred choice dialog (the page dimmed, a pane of glass with what it decides, the value in use checked
  and focused, a line of help), each switch flipped with OK; the device keeps them. Kodyfin's defaults
  and wording:
  - *Audio:* Original (the file's own), Español, Inglés, Japonés: the first track in it that is no
    commentary or description, its title's words counting where it has no code; a title without it
    plays its own.
  - *Subtítulos:* Español si el audio es otro (the rule, as before), Solo forzados (the Spanish ones,
    else the audio language's), Español siempre (a full track, else the forced one) or Ninguno. Another
    audio picked in the panel brings the rule's subtitles for it (Spanish ones with Japanese audio)
    while none were picked by hand in that file.
  - *Recordar audio y subtítulos por serie* (on): the panel's picks in an episode are kept for its
    series (`series_tracks.json`, the newest 300) and come back as its next episodes start, before the
    settings: audio by language, then title, layout and format (by place where it has no language and
    the episode as many tracks); subtitles by language and kind, or off; the translation as Spanish, a
    full Spanish track first.
  - *Traducir con IA si faltan* (on, shown with a Gemini key): the translation's start by itself, where
    the rule or Español siempre wants Spanish.
  - *Intro:* Preguntar, y sola al ver seguidos (once Saltar intro is pressed in a series, its intros skip
    by themselves for six hours; a seek back into it within 30 s takes that back), Preguntar siempre,
    Saltar sola, No avisar. *Resumen:* Solo si acabas de ver el anterior (skipped by itself when the
    series' episode before ended, at its credits or 90 %, under 12 hours ago), Preguntar siempre, Saltar
    sola, No avisar. A part is skipped by itself only as playback reaches it (a seek into one offers its
    button), with what follows at once and would skip too (a recap, then the intro), and then «Intro
    saltada» and Ver la intro, focused, in the skip's place for 5 s of playback: OK goes back to its
    start with no button for it, and the series' intros ask again; Back lets it go. The binge and the
    episodes ended are kept a day (`skips`).
  - *Siguiente episodio:* En 5, 10 or 15 s, or Sin cuenta atrás: the card says «Siguiente episodio»
    with no line and waits for a choice, and at the episode's end playback stops. *Al acabar una
    película:* Mostrar (the end panel, below) or No mostrar, for films and a series' last episode alike.
    *¿Sigues ahí?* (on): off, episodes go on following by themselves.

  *Saltar episodios de relleno* (off), after Siguiente episodio: see Filler and recap episodes below.
  *Aspecto de los subtítulos* (Idiomas, after Subtítulos; the user, 8 December 2026: «no hay configuración de
  subtítulos, tipo como lucen»; `ui/AjustesSubtitulos.kt`, `SubtitleLook` tested in `PlaySettingsTest`): its row says the
  look («Normal · Blanco · Contorno y sombra») and OK opens its page, over Ajustes as Pantalla y aspecto: two lines of
  dialogue over a still frame (a bright sky over a dark sea), drawn by the player's own subtitles' layer at their true
  size on a 1080p screen, and four rows of pills, Tamaño (Pequeño 36 px, Normal 44, Grande 52, Muy grande 60), Color
  (Blanco, Amarillo), Estilo (Contorno y sombra, Kodyfin's; Sombra, darker and alone; Fondo, a translucent band;
  Contorno grueso, Media3's outline two and a half times as wide, drawn by a view whose context counts more pixels to
  a dp) and Posición (Normal, Media3's 8 % over the picture's foot; Más alta, 16 %). The focus along a row shows its
  choice in the sample at once; OK keeps it, ticked; Up and Down go to the next row's kept choice; Back closes it, on
  its row. The player reads it as each title starts: its text lines and the translation's take all of it; pictures
  (PGS, VobSub) only the height, those in the picture's lower half moved up as far as the text; libass's lines keep
  their own fonts, colours and places (an anime's signs) and take the size alone, as libass's font scale (ass-media's
  renderer, scaled as each file's comes), which the page's note says. Reproducción's rows now scroll under the focus
  where they outgrow the screen (with a Gemini key they are twelve).
- **Ajustes › Inicio** (Kodyfin's Inicio section: its row switches and the carousel's; no board draws it,
  so it takes Reproducción's rows of glass; `ui/AjustesInicio.kt`). After Reproducción, as on the board's
  list. *Filas:* every row in the household's order, a switch for Top 10 de la semana, Elegidas para ti,
  Porque viste «…», Filas temáticas, Películas nuevas, Series con capítulos nuevos, Próximamente and
  Termina la saga (since 8 December 2026 every row of Inicio's own order, and Inicio según la hora and
  Bibliotecas de Jellyfin: see Inicio's rows from Kodyfin); Seguir viendo says
  Siempre. A row switched off asks for nothing (no request to Jellyfin, nor its daily list read), and
  Próximamente's notice goes with its row. *Mover* (Vesper's own, the user's wish of 8 December 2026:
  Kodyfin had no order), a round button at each row's right (Right from the row): OK lifts the row, ringed
  in the accent, Up and Down carry it, OK leaves it there and Back puts it back as it was. The order is
  kept by the rows' keys (`RowOrder`, tested in `RowOrderTest`): a row new since (a row of a day) takes its
  first place after the row it follows. Inicio lists its rows again when a switch or the order changes,
  those on show staying until the new ones come. *Carrusel:* Avanza solo cada 15 s (on), the one thing
  that moves by itself; off, the picks change only with Left and Right. The device keeps all three
  (SharedPreferences `inicio`).
- **Ajustes › Aplicaciones** (Kodyfin's apps row, `kodyfin.apps`; `apps/AppRow.kt`, tested in
  `AppRowTest`, and `ui/AjustesApps.kt`). Inicio's apps keep the household's own order: until 8 December
  2026 the last opened came first, and the row moved under the household's habits. The first look puts
  Netflix, YouTube, Prime Video, Disney+, Max and Apple TV first, the rest by name and the Play Store last;
  a new install joins at the end, before the Play Store (Apps nuevas a la fila, on), and an app uninstalled
  leaves. The section shows the row as a grid of small banners (six a row): OK on one offers Mover (the
  arrows carry it, OK leaves it, Back puts it back) and Quitar de Inicio (it stays off while installed;
  the Play Store never leaves); Añadir app lists the TV's apps that are not on the row. Kodyfin's
  `approw.json`, once Kodyfin's `tools/vesper_import.py` put it in Vesper's files, is taken over whole the first
  time it is newer than the last taken. The device keeps the row in `app-row.json`.
- **Ajustes › Ajustes de Android** (`ui/AjustesAndroid.kt`; Google TV's settings panel, which only
  launcherx answers: docs/launcher.md). A row for each of Android's pages the household reaches for: Red e
  Internet, Pantalla y sonido, Emparejar un mando o accesorio, Energía, Aplicaciones de Android, Fecha y
  hora, Información del dispositivo and Todos los ajustes de Android. Each opens the first of its actions
  this TV answers (`SystemPages`), and a page it answers none of is left out: the Streamer has no standard
  page for Bluetooth, the display alone or the screensaver, so the pairing and Energía are Google TV's own.
  OK opens the page over Vesper, in Vesper's own task, and Back there comes back to the row: in a task of
  its own, Back from Red e Internet went to Android's settings as last left (Todas las aplicaciones). Seen
  on the TV on 8 December 2026: the eight answer (6 ms to look), Red e Internet and Todos los ajustes open
  and Back comes back, the row still focused. Until then the section's OK opened Android's whole settings.
- **The check at start** (`apps/HomeCheck.kt`, tested in `HomeCheckTest`). Once Vesper is Android's home,
  Inicio's first showing after a start looks whether an update turned Google TV's launcher or setupwraith
  on again, and says so in its notice with the computer's command: «Google TV ha vuelto a activarse…»
  (`tvspike.py home check`), or, for setupwraith without the launcher, which crash-loops the system,
  «Ojo: parte de Google TV ha vuelto…» (`home restore --yes`). Before the switch it says nothing.
- **Sincronización** (the board ReproductorAudio's Más, Kodyfin's mockup 56; `Delays` tested in
  `PlaySettingsTest`). Its row says both delays ("0 s · 0 s") and opens, in the panel's place, Retraso
  del audio and Retraso de los subtítulos: Left and Right move each in Kodi's steps (25 ms and 100 ms,
  within ±10 s), said as "+0,2 s" or "−0,075 s", with "OK vuelve a 0" or "Sin retraso" under the name, and
  OK puts it back to 0. Meanwhile the video plays (it waits again back in the list), and the dim and what
  plays top left lift in 200 ms, so the lips can be judged. Media3 has no delays of its own: the sound's
  is the player's clock told that much further on (a `ForwardingAudioSink` round the sink, so the picture,
  which follows the clock, goes ahead of the sound: passthrough to the soundbar too), and the subtitles'
  a `ForwardingRenderer` round each text renderer, working out its lines at an earlier moment; the
  translation's lines follow it too. ASS, which libass draws with each frame, cannot be moved: its row
  says so. Each title starts at 0, or with what its series was watched with: the delays left as the page
  closes are kept with its tracks. Not yet tried on the TV.
- **Playback reports to Jellyfin** (`player/PlayReports.kt`, `jellyfin/PlayState.kt`, `player/StreamIndexes.kt`;
  `PlayReportsTest`; approved by the household on 8 December 2026). What the app plays from a page or a
  card is reported as Jellyfin's own apps report it, so Seguir viendo, the resume points and the watched
  marks follow what is watched in Vesper. `POST /Sessions/Playing` as the title first plays: a file that
  never plays counts no play. `/Sessions/Playing/Progress` every 10 s while it plays, every 60 s while it
  waits paused (Jellyfin ends by itself a play it has not heard from in five minutes), and at once on a
  pause, a resume, a seek or another audio or subtitle track. `/Sessions/Playing/Stopped` once as the
  play ends: at its end, on Back, as the next episode takes over (the old one's Stopped before the new
  one's Start), at the Temporizador, on an error (with `Failed`, so Jellyfin leaves its user data alone)
  and as the activity stops (the TV asleep, another app in front): the video then waits paused, and
  playing it again is a new play. Each report says the item, its media source, a PlaySessionId of the
  play's own (Vesper asks for no PlaybackInfo), the position in ticks, the pause, `DirectPlay`, and
  Jellyfin's indexes of the audio and the subtitles: −1 for none (the translation's lines included), left
  out where Media3's track cannot be matched to the file's stream, so Jellyfin keeps no wrong choice.
  Past a credits chapter in the file's last 40 %, Stopped says the title's end, and Jellyfin marks it
  watched (Kodyfin's rule). The reports go one at a time, in order, off the main thread, through a client
  of their own (5 s, no redirect). Piled-up progress folds into the latest, a failed Stopped is tried
  once more after 2 s, and none goes twice. The log says kinds, counts and times only ("report: start in
  140 ms"). Never reported: the spike's runs from the computer and live TV (`PlayerArgs.reports`). Not yet
  tried on the TV.
- **Marks to Jellyfin** (`jellyfin/Marks.kt`, `Server.favourite`, `played`, `likes`; `MarksTest`; approved by
  the household on 8 December 2026): a favourite on or off (POST or DELETE `/UserFavoriteItems/{itemId}`), a
  watched mark (`/UserPlayedItems/{itemId}`, dated by the server) and a like or a dislike
  (`/UserItems/{itemId}/Rating?likes=`, DELETE to take it back), through the SDK's `UserDataApi` and the
  reports' client. No user is named: the server takes the token's. Not yet tried on the TV.
- **The page's marks** (`ui/PageMarks.kt`, `services/Ratings.kt`; `RatingsTest`; docs/redesign: Pelicula,
  Serie, the three of ReproductorFinal). Round glass buttons after the page's own, once Jellyfin has said
  them: Mi lista (the heart, solid while saved), Valorar (the rating on show in the accent) and Marcar como
  vista (the check in the accent while watched). A press shows its outcome at once, the server is told
  meanwhile, one write at a time in the order pressed and app-wide, so leaving the page does not cancel
  it; should Jellyfin say no, the look goes back and a quiet line at the top says so. Kodyfin's rules
  (`kodyfin.ratings`, `kodyfin.mylist`): No me gusta and Me gusta set the likes; Me encanta likes the
  title and saves it in Mi lista unless it is there already; pressing the rating on show takes it back;
  leaving Me encanta takes the favourite out only when Me encanta put it in. Vesper's record of what it
  rated (`ratings.json` in the app's files, Kodyfin's format) tells Me gusta from Me encanta on a title
  saved anyway and remembers who saved it; until Vesper writes one it reads Kodyfin's as it came from the
  TV (`KodyfinImport`'s copy), and its first write starts from it. The heart and Me encanta's favourite
  note their dates in `MyListDates`, so Mi lista puts them first. Valorar opens its three in a tray over
  itself (Left and Right light one, OK picks it as it is let go, Back, Up or Down close it), the rating's
  name under it. A film's Marcar como vista switches in place, the page as it is (Jellyfin resets the
  resume point either way); a series' asks what to mark, the whole series or the season on show
  (Kodyfin's `seen_menu`), and the page reads itself again once Jellyfin has it. The page acts on the
  copy it opened: another copy of the same film keeps its own marks. Not yet tried on the TV. While a
  tray shows, the row's other buttons fade away (`underTray`): the series' tray, two choices in words,
  covered half the play button and left "▶ Seg" showing (the PC's shots).
- **A dark logo** (`player/PlayerLogo.kt`, `PlayerLogoTest`): a title's clear logo in black all but vanished
  on the player's dark layers (the TV, 8 December 2026). The controls, the Info panel, the pause screen,
  Ponme al día and the end panel draw it through `PlayerLogo`, which reads its pixels off the main thread
  as the title starts (the screensaver's rule, `LogoTone.dark`) and draws the title's name instead of a
  dark one; nothing shows while it is read, so a dark logo never flashes first, and the verdicts of the
  newest 64 pictures are kept for the app's life. Not yet tried on the TV.
- **The end panel** (`player/EndPanel.kt`, `player/EndCredits.kt`, `EndCreditsTest`; the board
  ReproductorFinal; Kodyfin's, spec: When a film ends). As a film's credits start, a panel rises over them
  (a fade and 16 px, 220 ms), the credits rolling on above its scrim. On the left HAS TERMINADO, the logo
  (the name for a dark one), ¿Qué te ha parecido? and No me gusta, Me gusta and Me encanta, round buttons
  with their names under them, the rating on show in the open pill's veil and ring with its icon in the
  accent; under them «Se guarda en Jellyfin; Me encanta la añade a tus favoritas», «Es tu valoración · OK
  la quita» on the rating on show, or for 3 s a refusal. On the right Más como esta, landscape cards with
  their line («2016 · 1 h 56 min · Vista»), and «Atrás oculta el panel y deja correr los créditos». The
  ratings go through `PageMarks.rate`, as the page's Valorar: Jellyfin hears them only on a press. The
  focus starts on the rating given, else Me encanta; Left and Right go along the ratings and the cards
  (Right from Me encanta to the card last left, Left from the first card back to it), the focused card
  settling where the first starts, as on Inicio and in Kodyfin's. OK on a card stops playback (Jellyfin
  hears where) and opens its page over where the film was started from, so Back returns there. Back
  hides the panel and the credits run on; a seek back before them brings it again. Up and Down bring the
  controls, which it makes way for and comes back after, where its focus was. The subtitles keep away
  while it shows.
  - *Where the credits start* (Kodyfin's `kodyfin.endcredits`, ported with its tests' cases): the file's
    own credits chapter in its last 12 %; else 5 s after the last line of dialogue, read 45 s into
    playback from the best full text track with ¿Qué me he perdido?'s own fetch (kept on the device, one
    request for both, as the server's first reading of a file is slow), leaving out sounds, lyrics, signs
    in capitals («FlN» too), the title card and the subtitles' and the dub's own credits; else 7 % of the
    film's length before its end, at least 3 minutes (early rather than late). Lines after a silence of
    2 minutes that end in the file's last minute are a scene after the credits, which the panel steps
    aside for (from 10 s before it to 5 s after it), as for 20 s or more of picture after a credits
    chapter: at most two windows, until a second past the end. A chapter or a last line further than
    12 % from the end is not believed. Where the dialogue can be read the panel waits for it, so a title
    resumed near its end is not covered by the length's guess.
  - *Read ahead, never at the credits:* half way through (or at once when playback starts later), the
    title's marks (`GET /Items/{itemId}`, with the ratings' record) and Jellyfin's similar titles
    (`/Items/{itemId}/Similar`, as the page asks for them), without the film or its other copies, nor what
    Jellyfin or the record says is No me gusta: one card a title, those not watched first, eight at most.
    Watched ones keep their tick and «Vista», as the board draws them (Kodyfin left them out), and TMDb's
    recommendations are not merged in (Kodyfin's were). The logo's and the first four cards' pictures load
    a minute and a half before it opens. A read that fails is tried again a minute later, three times at
    most; without it the panel does not come. The log says kinds, counts and times only.
  - *A series' last episode* (the look-up for the episode after it found none: the series' last on the
    server) gets the rating alone, the series' (Kodyfin's mockup 39): «T3 · E6 · ÚLTIMO CAPÍTULO» and «Has
    terminado la serie. ¿Qué te ha parecido?» for a series Jellyfin says has ended, «ÚLTIMO DISPONIBLE»
    and «Estás al día. ¿Qué te está pareciendo?» for one still going, the hint under the ratings. Its
    credits by the same rules, the episode's last minute without a chapter or lines. Other episodes keep
    the next episode's card.
  - *Al acabar una película* (Ajustes › Reproducción): No mostrar turns it off, for films and series
    alike. Drawn on the PC (the shots `fin` and `fin-serie`, `EndShot`: the board's places, dark in Claro
    too, Left and Right along the ratings and the cards); not yet tried on the TV.
- **Still to come:** the soundbar's switches, the quick panel, Versión, the item menu's marks (no
  board draws Vesper's menu yet), and TMDb's recommendations in the end panel's Más como esta.

## Filler and recap episodes (phase 1, 8 December 2026: built, not yet seen on the TV)

Kodyfin's `kodyfin.filler` (Kodyfin's spec, Filler and recap episodes, the user's request of 30 November
2026), in `anime/`: MyAnimeList's own per-episode flags, filler and recap, which its community keeps,
read through Jikan and matched to the server's episodes. A wrong "Relleno" is worse than none, so every
mark rests on an exact match.

- **What shows.** RELLENO or RESUMEN at the right of an episode's meta line in the player's Episodios,
  in the age badge's quiet look (ink on the focused row). Not yet on a series' page (its episodes wait for
  the item menu's work there) nor in Seguir viendo.
- **Saltar episodios de relleno** (Ajustes › Reproducción › Saltos, after Siguiente episodio; off: it
  changes what plays, so the chips inform and the switch acts; one switch for filler and recaps). On, after
  an episode that is not marked, the next one is the first after the run of filler and recaps that follows
  it, and the next-episode card grows by a quiet line, "» Relleno saltado: E45–E47" ("Resumen saltado: E47"
  for recaps alone, "T3 E64–T4 E2" across seasons), 240 px tall with its foot where it was. The countdown,
  the OSD's Siguiente episodio and the recap rule's episode before (Solo si acabas de ver el anterior: the
  one before the run) go there too. The player asks the server for the episodes between (one request) and
  skips only when they are the run's as the daily work saw them. Never an episode picked by hand: inside a
  run (a filler episode chosen, watched or playing) the next one is simply the next one, so a filler arc
  can be watched on purpose; with no episode after the run on the server yet, nothing is skipped.
- **Which series** (the daily work, after its own part, once a day; `FillerKeeper`): those with a next
  episode played within the year (/Shows/NextUp with nextUpDateCutoff) and those in Mi lista, with their
  TVDb and TMDb ids and display order (/Items), that Fribb's map knows as anime; each one's episodes in
  one request (/Shows/{id}/Episodes: ids, numbers, air dates).
- **Fribb's map** (anime-list-mini.json on GitHub, about 1.2 MB compressed, fetched again after a week and
  read as it comes, `AnimeMap`): the series entries with a MyAnimeList id and a TVDb or TMDb id (6,256 of
  39,845 on 8 December 2026), kept as a small file for look-ups only.
- **The match, exact or nothing** (`Filler.match`): Fribb's numbering confirmed by the air date (the
  server's episode and MyAnimeList's within two days of each other), else the one episode of the series'
  entries that aired within two days of it. No date on either side, two of MyAnimeList's episodes in the
  window, or one claimed by two of the server's: no mark. Specials never.
- **Jikan** (api.jikan.moe/v4, read-only): `/anime/{id}/episodes?page=N`, 100 episodes a page. A page
  every 1.5 s at most, while nobody presses a key and nothing plays (`Quiet`), 150 a run at most; each
  entry's list kept a month (`jikan.json`; still airing, three days; none, a week; a failure, an hour, the
  list found before staying). A 429 or a failure ends the run's requests and the marks are made again
  within the hour; a list cut short is never kept; past 2,000 episodes nothing is marked. The log says
  counts only. `tools/check_routes.py` checks the route, its fields and the address against Jikan's
  document, probes it live, and reads Fribb's fields. From the computer on 8 December 2026 Jikan did not
  answer (a connection timeout); its document and Fribb's list did. Credit in Acerca de: "Relleno y
  resúmenes: MyAnimeList, a través de Jikan".
- **Terms.** As in Kodyfin: Jikan asks for responsible use; MyAnimeList's terms keep its content to
  personal, non-commercial use. Vesper reads a few lists a month for one household and never
  redistributes them (the tests use invented answers).
- Tested in `FillerTest` (Kodyfin's cases, invented series and dates).

## Salvapantallas: Inicio en reposo (13 December 2026: built; its preview from Ajustes seen on the TV that morning; the dim, Vesper Home's Ambient, built that afternoon, not yet seen on the TV)

With Inicio redone as Vesper Home's (the title's artwork full screen, the dock, the clock, the carousel), the household
chose it as the screensaver on 13 December 2026: «el screensaver puede ser la propia pantalla de inicio». Of the scenes
before it (Cielo Vesper, Tu biblioteca, Chimenea, Naturaleza tranquila, Apple's aerial views, Tus fotos, Mosaico, Cuadros
de museos, Reloj y agenda, Sonando ahora) they said «las demás las puedes eliminar por completo, ya no los quiero». They
are gone with Ajustes › Salvapantallas, their downloads, their assets, their tools (check_aerials.py, dream_clips.py,
dream_places.py) and the exception to the free and legal sources rule that Apple's aerials had. The last commit with
them is ee1167b1.

- **Android's own screensaver.** `VesperDream` is a `DreamService` drawing `Reposo` (`dream/Reposo.kt`, Compose in the
  dream's window, with a lifecycle of its own). Android starts it after the TV's idle time (Ajustes › Reposo's Atenuar
  tras: 10 minutes on the TV), never while a video plays (the player keeps the screen on, paused too), and ends it on the
  first key, which goes nowhere else. Nothing in it keeps the screen on: the TV turns off by Apagar la tele tras (30
  minutes). It shows while the TV's settings pick it (`screensaver_components com.vesper.tv/.dream.VesperDream`, set
  since 10 December).
- **The dim, as Vesper Home's Ambient** (the household, 13 December 2026: «sí me gustaría un dim cuando la pantalla lleva
  tiempo sin tocarse»; its HomeActivity's enterAmbient, buildAmbientOverlay, ambientShiftTick and ambientArtTick written
  again for Compose, with its MIT notice in the file). Inicio's pick full screen (its backdrop, else its artwork) in
  Inicio's evening tone, with nothing to act on. As it opens, over 900 ms:
  - Inicio's shade lifts to a third (Vesper Home's .32);
  - the theme's ground comes over the whole picture at 32 %;
  - the quiet words come in.

  The words:
  - at the foot's left, the pick's name and year in capitals (21 px, at 72 %);
  - at the foot's right, at 80 %: the time (76 px, light), the weather (the sky's glyph, the degrees, what the sky is
    like) while a recent forecast is kept, the date (`domingo, 13 de diciembre`), and the song that plays, where one is
    queued.

  No spotlight, logo, dots, dock, rows or round buttons. Every minute, as the time changes, the clock moves to the next of
  six places (28 px left, none or right; level or 24 px up), the move taking 1.8 s, so nothing stays lit in one place on
  the panel.
- **The Art-Frame**: every minute the next of Inicio's picks fades in over 2.5 s (Vesper Home's pace; until 13 December
  it was the carousel's 12 s, 20 s in the evening).
- **The atmosphere**: `Reposo.kt` leaves its place over the dim and under the words, should Inicio's (Vesper Home's
  AtmosphereView) come there too. Vesper Home pauses its own in Ambient.
- **Inicio's picks, kept** (`DreamStore`, tested in `DreamStoreTest`). Each time Inicio lists, it keeps its carousel's
  picks (Para esta noche first, the library's titles alone, 30 at most), Para esta noche's id and the Top 10 (Buscar's
  rows with nothing typed) in `dream_inicio.json`. The screensaver reads that file and asks for nothing but pictures, so
  it works over any app. It opens on the pick Inicio showed last (`DreamStore.lastPick`), so from Inicio the change looks
  like the dock and the rows fading away.
- **A fresh install**: before Inicio first listed, Inicio's sky and the clock, never a blank screen.
- **Ajustes › Reposo › Salvapantallas** (in Ajustes › Inicio until 13 December): Inicio en reposo, with Ver ahora showing
  it over Ajustes as the TV will (any key closes it and goes nowhere else; the focus goes back to the row).
- **The old scenes' files** (`DreamStore.forgetOldScenes`, once, as Vesper starts): their clips, paintings, Apple's list
  and settings leave Vesper's own files ("dream: the old scenes' files gone (N files, M MB)"). The household's photos in
  Almacenamiento interno › Fotos stay where they are.
- **Shots**: `python native/tools/shots.py reposo reposo-musica reposo-vacio` (a pick dimmed, then the next a minute on
  with the clock moved; with a song; a fresh install).

### TV checks, in order (each with the household's OK: the TV is shared)

1. Install the release APK. Ajustes › Reposo (after Pantalla y aspecto) starts with Salvapantallas: Ver ahora shows the
   dim over Ajustes, a key closes it. Ajustes › Inicio has no Salvapantallas any more.
2. Leave Inicio idle for 10 minutes: the screensaver opens on the pick Inicio showed, and within a second the picture
   dims, the dock and the rows gone; the name and year at the foot's left; the time, the weather and the date at the
   foot's right, readable from the sofa. A key closes it and goes nowhere else.
3. A minute later: the next pick fades in slowly (2.5 s), and the clock has moved a little. Look at it in the evening
   too: the evening's tone, still dim.
4. Idle over another place (Ajustes, Música): the same picks, from what Inicio kept.
5. With music playing: the song under the date.
6. The TV still turns off by Apagar la tele tras (Ajustes › Reposo, below).

## Ajustes › Reposo: when the TV dims and turns off (13 December 2026: built, not yet seen on the TV)

The household, 13 December 2026: «me gustaría poder gestionar cuándo se apaga la tele después de inactividad». A section
of Ajustes, Reposo (the moon), after Pantalla y aspecto (`ui/AjustesReposo.kt`, `dream/Rest.kt`; tested in
`RestTimesTest` and `MusicAwakeTest`):
- Salvapantallas (Inicio en reposo's Ver ahora, above);
- Atenuar tras, and Apagar la tele tras, each a line of chips under its heading;
- a card, Sin tocar el mando, saying what else decides it.

Android's PowerManagerService (14) reads three settings:
- **Atenuar tras**: 5, 10, 15 or 30 min, or Nunca. It is Settings.System's `screen_off_timeout` (10 minutes on the TV,
  600000). As it ends Android starts the screensaver, Inicio en reposo.
  - Nunca writes 2147483647, the longest int: Android floors the value at a few seconds, so -1 would dim at once.
  - With Nunca the screensaver never starts, and the TV turns off at Apagar la tele tras's time without dimming first.
- **Apagar la tele tras**: 15 or 30 min, 1, 2 or 4 h, or Nunca. It is Settings.Secure's `sleep_timeout` (30 minutes,
  1800000; Nunca -1), counted from the last key: the screensaver ends and the TV sleeps.
  - Not longer than Atenuar tras, the TV turns off without dimming; the card says so.
- **attentive_timeout** (4 hours on the TV, 14400000) is read, never written. Past it without a key Android asks «¿Sigues
  ahí?» and turns the TV off without an answer, even with a video playing; neither time outlasts it.
  - The card says when it comes, and Apagar la tele tras's Nunca says Android still asks.

How the section behaves:
- **The TV's values show.** Each heading shows the TV's value, and its chip is lit. A value no chip has (set in Google
  TV's settings) shows in the heading, with no chip lit. They are read as the pane opens and again after each choice.
- **OK on a chip writes it**, and the bar at the pane's foot says what the TV will do («La tele se apagará tras 1 h sin
  tocar el mando»). OK on the value it has only says it again.
- **The screensaver must be on, and Vesper's.** Android dims only with `screensaver_enabled` and
  `screensaver_activate_on_sleep` on; off, the TV sleeps at the screen's time instead, and Atenuar tras shows Nunca.
  - A choice there turns them on, with Vesper's in `screensaver_components`.
  - Atenuar tras with a time also makes Inicio en reposo the screensaver where another was chosen. Nunca leaves another
    alone.
  - The TV has had Vesper's since 10 December: nothing changes there.
- **The music's hold** (`music/MusicAwake.kt`, below). While music plays, `sleep_timeout` is -1 and the household's value
  is kept in `music-awake`.
  - A choice then becomes the value kept: the setting stays -1, and once the music is quiet the hold puts the new choice
    back.
  - Chosen while music plays with no hold yet (the TV had Nunca), a time starts the hold.
  - The heading shows the household's value, never the hold's -1.
- **Writing** takes WRITE_SECURE_SETTINGS, which the computer granted the TV with the home pairing (tvspike.py), and
  nothing more. Android's SettingsProvider lets its holders write System's public settings, `screen_off_timeout` among
  them, without WRITE_SETTINGS' app-op (AOSP 14's `SettingsProvider.mutateSystemSetting`). Without it (the PC's
  emulator) the card says Vesper may not change them, and OK on a chip says why.
- **Logs**, the choices alone: `rest: Atenuar tras 15 min` (or `never`); `rest: Apagar la tele tras 60 min`; `rest:
  Inicio en reposo made the TV's screensaver`; `rest: the TV's settings refused the change`; `awake: the TV's sleep chosen
  while music holds it off, kept for after`; `awake: the TV's sleep chosen while music plays, held off until it is
  quiet`.
- **Shots**: `python native/tools/shots.py ajustes-reposo ajustes-reposo-sin-permiso ajustes` (the section over the
  TV's invented times; 15 minutes chosen; Nunca chosen; 15 minutes, as long as the dim; the PC's emulator).

### TV checks, in order (each with the household's OK: the TV is shared)

1. Before, the household's values, to put back at the end: `adb shell settings get system screen_off_timeout` (600000),
   `settings get secure sleep_timeout` (1800000), `settings get secure attentive_timeout` (14400000) and `settings get
   secure screensaver_components` (`com.vesper.tv/.dream.VesperDream`).
2. Ajustes › Reposo: Atenuar tras on 10 min, Apagar la tele tras on 30 min, and the card says Android asks at 4 h.
3. Atenuar tras 5 min: the bar says so, and `screen_off_timeout` says 300000. Five minutes without a key on Inicio: the
   dim comes.
4. Apagar la tele tras 15 min: `sleep_timeout` says 900000. The TV turns off 15 minutes after the last key, dimmed after 5.
5. A song playing (`sleep_timeout` -1): Apagar la tele tras 1 h. The log says `kept for after` and `sleep_timeout` stays
   -1; Pausa, and a minute later it says 3600000.
6. Atenuar tras Nunca: `screen_off_timeout` says 2147483647; no dim, and the TV turns off at its time.
7. Apagar la tele tras Nunca: `sleep_timeout` says -1, and the bar says Android still asks. (Its question at 4 hours needs
   a long afternoon: optional.)
8. Back to the household's 10 and 30 minutes; the four values as in step 1.

## Ponme al día (phase 1, 8 December 2026: built, not yet seen on the TV)

Kodyfin's two Gemini recaps, ported (`ai/`, the board PonmeAlDia, tested in `RecapTest`):

- **Ponme al día** is a button on a title's page: after Desde el principio on a film begun, beside
  Seguir con on a series with a watched episode or one begun. A film's line under the buttons adds
  "Ponme al día te cuenta hasta el minuto 94, sin destripes". OK fades the page under a dark screen
  over its backdrop: the spark and PONME AL DÍA, the logo, "Hasta T1 · E4, minuto 12 · lo dejaste
  ayer", the recap (up to 13 lines, never past the screen), Seguir viendo (plays from where it was
  left) and Cerrar; Back closes it, back on its button. Nothing plays while it shows, so no display
  mode switches. The note at the bottom says what it was made from.
- **What goes to Google.** Only text from before the point, as in Kodyfin: the point's subtitles up to
  it, with a time mark every 5 minutes, and the summaries of the episodes before it, never the overview
  of the film or of an episode not finished. An episode left without subtitles ends the recap at the
  end of the one before. The prompts are Kodyfin's, which forbid adding, guessing and deducing.
- **What comes back is checked** (Kodyfin's rules): no paragraph that talks about the recap itself, no
  capitalised name the text sent never had (near spellings pass), the viewer in the singular (tú),
  480 characters a paragraph, and the recap cut to whole sentences to fit the screen.
- **Gemini.** `gemini-3.5-flash-lite` over REST with the `x-goog-api-key` header, JSON out by schema,
  temperature 0.4, `store` false. A busy server is tried again after 1, 3 and 8 s within the recap's
  budget (25 s; 12 s for ¿Qué me he perdido?), a minute's quota once after its wait; the day's quota, a
  wrong key, a region or a missing model end at once, each with its own words on screen. One question
  at a time, 4 s apart. The key is `.env`'s `GEMINI_API_KEY`, which `tvspike.py config` writes with the
  token; it is never logged. Kodyfin's `tools/check_gemini.py` checked the model and the request's shape
  (no quota spent).
- **Subtitles from Jellyfin** (`GET /Videos/{id}/{source}/Subtitles/{index}/Stream.srt`, or `.ass`).
  The server's first request for a file's embedded track reads the whole file (16 s for an episode,
  two minutes for a film), so it is asked once, in the background, with a 5-minute timeout, while the
  screen says "Leyendo los subtítulos por primera vez". The track: Spanish, then English, never a forced
  one, and one with too few lines (under 1.5 a minute) counts as signs only. The files are kept (60, for
  60 days), and each recap per title and point (60), so asking again costs nothing.

## Tu resumen (phase 1, 8 December 2026: built, not yet seen on the TV)

Kodyfin Wrapped's month and year, ported (`resumen/`, the board TuResumen, tested in `ResumenTest` and
`PlayLogTest`):

- **The play log.** Each play that reports to Jellyfin (the bench's runs never do) becomes a line of the
  app's `playlog.jsonl`: the item, its start and stop, and the minutes it played unpaused, read from the
  reports as they go out (a hook in `ReportQueue`, so the player is untouched; a gap between two reports
  adds 15 s at most). A play under a minute is not kept. The file keeps 400 days, 6,000 plays at most. A
  copy switched mid-film ends one play and starts another of the same film, and both count as one
  viewing. Kodyfin's own log of December (service.kodyfin's `playlog.jsonl`) comes over with
  Kodyfin's `tools/vesper_import.py`: its plays from 1 December on, each once.
- **The summary.** Kodyfin's rules (`kodyfin.wrapped`): a month's summary from the 1st of the next
  month, the year's (January to November) in December. The log's plays come first, then what Jellyfin's
  dates add: a film or an episode last played in the period, and a title begun, at its position. One
  viewing told by several sources is one play, and a copy of a film in another library is the same
  film. Titles marked watched together (Jellyfin's dates within 90 s of each other) are marks, not
  plays. A summary needs an hour and one whole play. It tells the hours, films and episodes, the series
  and the film of the month, the top five, the genres (four and the others), the weekday, the longest
  streak, and anime against the rest (the libraries named Anime: the household's libraries say what is anime, not
  Japanese animation, their choice of 9 December 2026), then a closing card. No Trakt.
- **Once a day, in the background.** `DailyKeeper`'s pass reads what the summaries need: the period's
  played films and episodes (`minDateLastSavedForUser`), the titles begun, and the log's titles and
  their series by id. All reads. It keeps each summary in `resumen.json`, and Inicio's load asks
  nothing. Gemini then writes a line for some cards (`ai/ResumenAi.kt`, temperature 0.4). It gets only
  the titles' names, years, types and genres and the summary's numbers. Each line is checked against
  what was sent: numbers, titles in «», weekdays, months, genres, anime only on its card, 90
  characters, tú. A line that fails is dropped, and the card keeps its own words. A failed try waits
  20 h, three tries at most.
- **The screen.** Ajustes › Inicio lists the summaries ready (TU RESUMEN), and Inicio's notice says so
  once ("Ya está tu resumen de noviembre · Ajustes › Inicio"). The cards: Tu tiempo (the hours, the days,
  films, episodes and the streak on glass over the art, blurred once), Tu top 5, Tus favoritos, Tus
  géneros, Tus días, Anime when there is some, and Y hasta aquí. "TU RESUMEN DE NOVIEMBRE · 3 DE 7" and
  the segments run along the top. Right and Left move between cards (the words leave in 160 ms and come
  in from the side in 240), Up and Down along a card's titles, OK opens the title's page, Back leaves.
  Dark in every mode.

One live request, on the tests' invented titles (8 December 2026): `gemini-3.5-flash-lite` wrote six
lines in Spanish, tú, 62 to 78 characters. The checks kept five and dropped the genres line, which put
a science-fiction film under "El drama manda" (`ResumenTest` keeps that answer).

**Ajusta (the household, 9 December 2026).** On the household's own summary Flash-Lite wrote «El peso
gordo ha sido para Ciencia ficción con el 25 %». The prompt now asks for words of every day (no set
phrases, metaphors or flourishes), genres in lower case as the data now name them, and shows two lines
of another summary for the tone. The checks drop set phrases outside the titles (`IDIOMS`: el peso
gordo, la palma, indiscutible, el rey or la reina de…), put a genre named in mid sentence in lower case
(`lowerGenres`; a title's and a sentence's first word as they are), and want each number said with its
unit to be that unit's (`unitsAgree`: a streak, days running, hours, episodes, films, series, times, a
share). One live request on the invented titles: six plain lines («Tu serie del mes fue «Orilla Norte»
con 5 episodios»); the checks kept four, dropping a genre said of a title not of it and «Menuda racha de
9 días», the 9 days with something watched, the streak being 6 (`ResumenTest` keeps that answer too).

Not yet seen on the TV: the screen itself (sizes, the glass tiles, the blur's cost), a real month's
numbers against Kodyfin's Wrapped of November, the import of Kodyfin's log, and Gemini's lines on the
household's own titles.

**As a story (9 December 2026, QA finding 19).** The user: "me parece extraño con todo a la izquierda,
y me gustaría un auto scroll". Tu resumen is now a full-screen story, as Spotify Wrapped and Netflix's
year in review tell theirs (`ui/TuResumen.kt`, its pace in `resumen/Story.kt`, tested in `StoryTest`):

- **One card at a time, composed in the middle.** Its big number or its posters centred, its line under
  them, the card's name over it in the accent; the top five side by side with their places in discs (Top
  10's), the series and the film of the month side by side, the genres' bars and the week's as centred
  blocks, the foot titles centred under them. Same words and numbers as before, the board's sizes.
- **It moves on by itself**: 6.5 s a card, a second more with Gemini's line and for Tu top 5 and Tus
  favoritos (about 53 s for seven cards). The bars along the top fill, those passed whole (they tell the
  place the header's "3 de 8" told, which is gone; the header keeps Vesper and the month). It stops on Y
  hasta aquí with every bar full, no loop. The user's own exception to nothing moving by itself, for this
  screen alone, as Inicio's carousel is; it rests while Vesper is not in front or a layer covers it.
- **Keys.** Any key pauses (Up, Down, Menu, the remote's pause): "En pausa" shows quietly under the bars'
  end. OK pauses and plays on (play/pause too). Right and Left step a card and play on from its start, as
  a tap does in Spotify's and Instagram's stories: a key that moves means "go on". Right on the last card
  ends it; after the end OK tells it again from the first card, Left goes back one. Back leaves. One step
  a press: a held key does not repeat. The hint at the foot says the keys of the moment. OK no longer
  opens a title's page, nor do Up and Down walk a card's titles: OK is the story's pause now.
- **The change between cards**, by position and opacity alone: the card leaving fades over 120 ms as it
  slides 24 px back, the next comes in from 48 px on the side it was stepped to, fading from 60 to 300 ms,
  eased out (a cubic). The first card fades in where it stands, the bars and the header with it. The
  change and its time are set in one step, with no suspension between, and each card's layer works out
  its part from them alone: with an `Animatable` and a "leaving" state cleared after it, the PC's strip
  drew the last card whole again in the frame the change ended, before the composition dropped it.
- **In the household's mode**, no longer dark in all three: each card lit by its title's backdrop (a card's
  own title first, then the month's that no card has), read at 320x180, blurred once on the CPU (no live
  blur) and drawn under a flat veil of the page's ground, the art's share 19 % (Claro's 12 %), saturated
  a little as Persona's light is; the next fades in over 300 ms. The tiles take the mode's glass, the data
  the accent (the genres' and anime's bars, the weekday's), the streak's flame stays amber (Claro's darker,
  `Look.flame`). No literal colour is left in the screen.

Not yet seen on the TV: the pace against a real month's reading, the light's cost while two pictures
cross, and Claro's light on the household's own backdrops.


## A card's menu (phase 1, 8 December 2026: built, not yet seen on the TV)

Kodyfin's item menu (spec: Item menu; `ui/CardMenu.kt`, tested in `CardMenuTest` and `PutAsideTest`),
opened by OK held on a card:

- **OK held, OK pressed.** A card takes OK held past Android's long-press time (400 ms) as its menu, and
  OK pressed as before (`LiftCard`'s `onLongClick`, Compose's `combinedClickable`): a press clicks as the
  key is let go, a hold clicks nothing. The rest of the hold (Android's repeats, the release) reaches the
  menu, which takes OK only from a press that starts while it shows (`GlassDialog`), so the hold never
  picks its first line. The cards keep their look: the same lift and ring, no press shade.
- **The look** is Ajustes' dialog, now `GlassDialog` for both (Ajustes' choices unchanged): the page dimmed,
  the pane of glass, a line in capitals but for a length over the heading ("PELÍCULA · 2023 · 2 h 12 min";
  an episode's "BRUMA · T2 · E4 · 52 min" over the episode's own name; "SERIE · EN FILMIN"), the first line
  focused, a quiet word at a line's right where it says more ("vuelve si la sigues", "◀ ▶ en la fila",
  "sigue instalada"). It fades and grows in 240 ms and fades out in 160; Back closes it, and the focus goes
  back to its card. It is drawn once for the app, over every screen and the player (MainActivity's last
  layer).
- **What each card offers.** A film of Jellyfin's: Reproducir, or Reanudar and Desde el principio; Ver
  ficha; Añadir a, or Quitar de, Mi lista; Marcar como vista, or no vista. A series: Ver ficha, Mi lista,
  Marcar la serie como vista. An episode: its playing, Ir a la serie (not on its series' own page) and
  Marcar como visto. In Seguir viendo, Quitar de Seguir viendo as well. A title of the household's
  services: Ver en «servicio» (as OK), Mi lista and No me interesa (not in Mi lista, which is no
  suggestion); a service's card in Seguir viendo: Seguir en «servicio» and Ocultar de Seguir viendo. An app
  of Inicio's row: Abrir, Mover (the arrows carry it, OK leaves it, Back puts it back, as in Ajustes),
  Quitar de Inicio (it stays installed; the Play Store never leaves) and Ordenar en Todas las apps (since
  13 December 2026 Todas las apps, Vesper Home's All apps, whose «Tus apps en Inicio» orders them; it was
  Ajustes › Aplicaciones).
- **Where.** Inicio's rows and apps; a page's episodes, La saga (not the page's own film, whose buttons
  are above it) and Más como esta; Mi lista; someone's Para ver; the rail's grids. Not Buscar yet: its
  cards would pass `onLongClick` to their `LiftCard` and call `LocalCardMenus.current.title(...)` as the
  others do, and its services' results would leave out `PutAside.refs` and change with `PutAside.version`.
- **What it writes to Jellyfin**: only Mi lista (the favourite) and the watched marks, as a page's buttons
  write them, through `jellyfin/Marks.kt` (the Guard's allowlist), one at a time in the pages' turn
  (`MarkWrites`); a film in several libraries by its page's copy rules (`Copies.favouriteTargets` and
  `playedTargets`, read as the mark goes). A mark shows at once wherever the title is drawn (`Marked`: a
  card's bar and tick, a page opened since, Mi lista's rows), and an open page reads itself again once
  Jellyfin has it; a refusal puts the look back and says so at the top, as a page's buttons do. Playing a
  title forgets its mark here, as Jellyfin's own then counts (watched to the end, begun again). A service's title
  goes in or out of Mi lista on the device only, as a person's sheet keeps one (SavedTitles, Elsewhere).
- **What stays on the device.** No me interesa: `dismissed.json` in Kodyfin's format (`{"titles":
  {"Movie:603": {"why": "no", "at": …}}}`, the newest 5000), never sent anywhere, Kodyfin's copy counting
  too (its Ya la he visto with it). A title put aside leaves the rows of suggestions and a person's Para
  ver at once, and the daily pass leaves it out. Quitar and Ocultar de Seguir viendo: `continue-hidden.json`
  (the newest 200), by the title (an episode by its series) and where the household was in it, so the card
  comes back as soon as there is something new: more watched, the next episode, a service's card moved on.
- **The rows change in place.** Inicio's rows are what its listing gave less what the menus took since
  (`shownRows`): a card taken off, a title marked watched in Seguir viendo or in a row of suggestions (an
  episode's series too), a title put aside. A row left empty goes, and the focus lands on the card that
  took the place of the one gone. The apps' row moves an app, or loses one, in place. No screen loads
  again for a pick.
- **Ver tráiler** (a film or a series, Jellyfin's or a service's): see Trailers, below.
- **Not built.** A menu on También en su carrera's posters (OK opens their sheet). Ya la he visto came with Trakt (see
  Trakt, below), Elegir versión on 9 December (see Elegir versión, below).

## Loading feedback (phase 1, 8 December 2026: built, not yet seen on the TV)

The user: «No hay spinner ni animación de carga cuando la pantalla carga vídeos o cuando es necesario, como sí hay en
todas las apps e incluso en Kodyfin». Nothing showed while a video opened or stalled (PlayerView's own buffering view
is off), nor while a screen waited for its data.

- **The mark** (`ui/look/Loading.kt`) is a ring: a short arc (96 degrees, round caps) in the household's accent,
  turning steadily once a second over a faint track of the text's colour. Until 9 December 2026 it was tvOS's activity
  indicator, eight spokes with the light ticking round them (the user: «El spinner es bastante feo y poco
  tematizado»).
  - It is centred in the room it is given, so a screen places it where its content will come. The track and the glow
    are drawn once; only the arc's own layer turns (`rotationZ`, read in the layer: no recomposition, nothing drawn
    again), the one thing in Vesper that turns. Its turn runs only while it shows (`MarkTiming.angle`).
  - It shows only once a wait has lasted 400 ms, so a quick load never flashes it; it comes in over 200 ms and goes
    over 160 (`MarkTiming`, tested in `LoadingMarkTest` with the turn and the ring's stroke).
  - Three sizes: 32 inline, 56 for a page's area, 88 for the player; the stroke 9 % of the size, kept inside its square.
    On a page the arc takes the page's accent (Claro's darker one); a light colour (Look.Dark.text) says it lies on
    video or artwork, where the arc takes the accent's bright shade and the track is a little stronger, with a soft dark
    glow under the ring baked once (`Glows`), so it reads on a bright picture too.
- **The player** draws it from one place (`player/PlayerWait.kt`, called once in PlayerScreen over the video and under
  the controls, so the end panel and the side panels lie over it):
  - from the opening until the first frame, and again while the next episode loads, on a cover: the title's backdrop
    at 40 % over black (the page's own picture, mostly in memory already), its logo and the episode's line, once the
    server has said what plays (black before);
  - mid-play, the mark alone while Media3 buffers with playWhenReady (`Playback.buffering`: a seek, a track switch, a
    slow network, and En directo's channel being put on, under its list and strip);
  - never while paused: a paused player is not loading.
- **The pages** show it where their content will come, under it as it comes, never over what already shows:
  - a film's page, under its head (Reparto and the rows), until Jellyfin's first answer;
  - a series' page, in its episodes' place, while the page or the season's episodes come;
  - someone's page, in Para ver's place until Jellyfin answers (and while TMDb's part comes when the library has
    none of theirs), then in the career row's place until TMDb answers;
  - a sheet of their career: small, where Ver tráiler comes, while TMDb's details come;
  - Mi lista and the grids, only before their first answer (a list or shelf heard before shows at once);
  - Buscar: the results' place until Jellyfin's first results; over Para lo que pides' places while Gemini answers,
    gone with them as the picks take them;
  - Tu resumen until its summary is read, light on its dark ground;
  - Inicio's first load, in the screen's middle (a reload keeps its rows on show).
- The flags that say a screen is asking (`asking`, `askingCareer`, `askingEpisodes`, `searching`) are set around the
  requests as they were: nothing loads otherwise or at another time. A cancelled ask leaves the flag to the one that
  took over.
- **On the PC**: `marca` (the mark alone; OK starts a wait and ends it, its frames at 390, 450, 500 and 600 ms),
  `espera` and `espera-carga` (the player), `ficha-carga`, `serie-carga`, `persona-carga`, `milista-carga`,
  `rejilla-carga` and `buscar-ia`.

**To see on the TV:**

- A film from its page: the cover (its backdrop dimmed, its logo) and the mark from about 0.4 s until the picture,
  through the 24p switch; the cover fades as the picture comes.
- Left or Right a few times in a row while it plays: the mark in the middle if the stream stalls over 0.4 s, gone as it
  plays. Paused and seeking: no mark.
- Ver ahora on the next episode's card: the cover with the series' backdrop and logo and the next episode's line.
- Pages opened from Inicio, a season tab changed on a series' page, someone's page the first time (TMDb's career), a
  request in Buscar with the Gemini key, Mi lista and Películas the first time after the app starts, Inicio as the TV
  wakes: the mark only where something waits more than 0.4 s.
- The ring upscaled to 4K (its round caps, the glow over a bright picture) in each accent, and no drop in fps while
  it turns.

## En directo (phase 1, 8 December 2026: built, not yet seen on the TV)

The rail's En directo, from the boards Directo, Guía and DirectoReproductor (docs/redesign). The user brought
live TV back on 7 December 2026; the risk check, the sources and their limits are in [live-tv.md](live-tv.md).

- **What plays in Vesper.** The broadcasters' own open streams, as TDTChannels' list gives them each day, and
  only on the hosts the catalog names (`live/Channels.kt`, `LiveCatalog.BROADCASTERS`; a channel renamed or
  moved there quietly leaves Directo until the table follows): La 1, La 2, 24h, Clan and Teledeporte (RTVE),
  TRECE, 3CatInfo, TV3, 33, 3Cat Anime, SX3 and Esport3 (3Cat), À Punt, Canal Sur Andalucía, ETB 1 and 2,
  TVG and TVG 2. Pluto TV's channels from its anonymous session (`player/Pluto.kt`, as Kodyfin's livetv.py),
  by a rule over its categories; Samsung TV Plus's free channels picked by hand (`LiveCatalog.SAMSUNG`), from
  the community mirror on GitHub, none with DRM. Where the household's DNS does not resolve Samsung's redirect
  host (jmp2.uk), Samsung's channels are simply not offered; a channel that shows no picture in 20 s is told as
  "Este canal no se puede ver ahora". Since 9 December 2026 also RTVE Play's own channels and Rakuten TV's, and
  Runtime's through Samsung (below, "The household's free services").
- **What opens an app.** Atresmedia's channels (Antena 3, laSexta, Neox, Nova, Atreseries, Mega) in
  atresplayer, Mediaset's (Telecinco, Cuatro, FDF, Boing, Divinity, Energy, Be Mad) in Mediaset Infinity,
  Telemadrid and Aragón TV in theirs, with the app's own icon as its mark (`ui/LiveParts.kt`'s `LiveApps`). A
  channel's deep link goes in its `LiveCatalog.APPS` entry (`link`): atresplayer's `/directos/` and Mediaset
  Infinity's `/directo/` pages; Telemadrid and Aragón TV open their app's TV entry until the TV's APKs tell theirs
  (`tvspike.py apks`, live-tv.md). A channel whose app is not on the TV still shows: its line says "Instala … para
  verlo" and OK opens the app's Play Store page. An app that does not open says so at the top ("atresplayer no se ha
  abierto"). Since 9 December 2026 also Mediaset Infinity's own channels, and Plex's live TV as one door (below, "The
  household's free services").
- **La Séptima, from YouTube live in Vesper** (8 December 2026, the household's "se abre en YouTube y no en En
  directo"): it airs only as a YouTube live, so it is a channel of its own kind (`Origin.YOUTUBE`,
  `LiveCatalog.ON_YOUTUBE`, key `yt:laseptima`), offered always among the general channels right after laSexta, no
  app needed, and played in the channel player like any other, its strip, its list and its guide (TDTChannels'
  `LaSeptima.TV`) as theirs. As it is put on, Vesper
  reads its channel's live page (`/channel/<id>/live`, about 1.4 MB, with NewPipe's consent cookie) for the video it
  plays now (the page's canonical address), then NewPipe Extractor's HLS for that video (YouTube's Apple app's,
  picture and sound apart; `youtube/YouTube.kt`'s `live`), kept 20 minutes; an error playing it finds it once more
  (an address expired), as Pluto's session is. Where no live can be had (the channel off the air, YouTube changed
  something) or no picture comes, YouTube's app opens on the live page, the old way, and the list says the channel
  could not be put on here. Its source line says YouTube.
- **Directo** (`ui/Directo.kt`): the channel the focus rests on (350 ms, Inicio's rule) as the hero, over
  what is on where the guide gives a picture (Pluto's, Samsung's), else the channel's tone; Ahora with its
  bar, "quedan N min · después, …"; Ver ahora, Guía and the heart (Canal favorito); the groups' pills, then a
  row per group, Favoritos first while any is marked ("Los que marcaste, primero"). Up and Down go between
  buttons, pills and rows by hand; Left at an edge opens the rail. Only the rows near the focus are composed.
- **Guía** (`ui/Guia.kt`): two and a half hours in view, each programme a block as long as it lasts on a
  time ruler, the now line with its time, the day's name ("Hoy · martes 8"); the focused block told above with
  its picture or its channel's mark, Ver ahora and Canal favorito. Left and Right walk the blocks (the grid
  slides with the focus), Up and Down the channels at the same time; OK plays the channel. The favourites
  come first, in the order the guide opened with, so a heart marked there moves nothing under the focus.
- **The channel player** (`player/LiveOverlay.kt`, the player's live mode in `Playback`): the strip at the
  bottom right ("Ahora · title · quedan N min", the bar, "Después · 22:30 · title"), gone 8 s after the last
  key. Up and Down open the channel list on the channel playing and walk it without changing anything; OK puts
  the focused channel on (an app's opens its app), Back closes the list; Right reaches a row's heart; the list's
  pill picks Todos, Favoritos or a group. With the list closed, Right opens Audio y subtítulos (below). The remote's
  channel keys go to the next and previous channel. A
  channel plays at its live edge: no seeking, no pause, never reported to Jellyfin. The display goes to the
  channel's own rate first (the broadcasters 50 Hz, for their 25 and 50 fps); Pluto's session is asked again
  once when its stream fails; leaving Vesper stops the channel, and coming back starts it at the edge again.
- **The guide's daily run** (`live/LiveKeeper.kt`, started by MainActivity): two minutes after the start, then
  every hour it looks whether anything is due, one request at a time, each after a pause and only while nobody
  presses a key and nothing plays, never at Inicio's load. The lineup and TDTChannels' XMLTV once a day,
  dobleM's (for Atresmedia, only while atresplayer is on the TV; read until its channels have passed, about a
  third of its 95 MB), Samsung's and Pluto's own again as what is kept of them runs short. Every guide is read
  as a stream (`live/Xmltv.kt`), keeping only the offered channels' programmes from an hour ago to a day and a
  half ahead, in the app's files (`live-guide.json`, `live-lineup.json`). The first lineup is made as Directo
  first opens ("Preparando los canales…"). Logs carry counts and times only; Pluto's session token and boot's
  answer are never kept nor logged.
  - **A channel new to its guide** (9 December 2026; `live/GuideFile.kt`'s `GuideDue`, tested in `GuideDueTest`): La
    Séptima's guide showed only "En directo" on the TV. Its key became `yt:laseptima` that day, and the guide kept only
    the lineup's and the apps' channels, so its programmes were dropped at every read. Now the guide keeps every channel
    offered (`LiveChannels.guided`: the broadcasters' on YouTube live too), and the file remembers which channels each
    source was read for. A source is read again within the hour, at most once an hour, when a channel offered from it was
    not among those and has nothing kept for the next three hours: a channel newly offered (Rakuten TV's, a new pick, an
    app installed) or one whose key changed. A channel the source was read for and gave nothing waits for the next day's
    read, so a guide that lacks a channel is never read every hour for it.
- **Audio y subtítulos over a channel** (the user's review on the TV: the channel player had no way to put
  subtitles on or off; `player/LiveTracks.kt`, `player/LiveOverlay.kt`, tested in `LiveTracksTest`). With the list
  closed, Right opens the video player's panel (ReproductorAudio) over the channel, which plays on: live TV never pauses.
  The channel and what is on at its top left, the sounds, the subtitles and Desactivados; no Más (Sincronización and the
  Temporizador are a title's) and no translation. Right was the one key the channel left free: Up and Down are the list's,
  OK the strip's, the channel keys zap and Back leaves, while Left and Right only showed the strip; and the panel comes in
  from the right edge, where Right points, as the video player's side panels do, the list keeping the left. Back closes
  it, a channel key closes it as the next channel goes on, and the strip makes way while it shows.
  - **What it lists**: the stream's own tracks. A library channel's file as the video player lists it; a broadcaster's
    HLS stream as Media3 finds it: its sounds, its subtitles and its closed captions, "Español (CC)" where the stream
    declares them, "Subtítulos (CC)" where it declares none, with "Si el canal los emite" under it: in a stream of MPEG-TS
    pieces that names no captions Media3 supposes CEA-608 ones (DefaultHlsExtractorFactory), which show only if the
    channel sends them. With one sound and nothing else there is nothing to choose: no panel, and Right shows the strip as
    before; where there is, the strip shows the subtitles' mark and a chevron at its top right. A channel with one sound
    opens the panel on its subtitles, else on the sound playing.
  - **Kept for the channel**: a pick plays at once and is kept on the device by the channel's key
    (`channel_tracks.json`, only while Ajustes keeps a series' picks: Recordar audio y subtítulos por serie, the
    user's choice, 9 December 2026), and taken again each time the channel is put on: its sound found by language and
    name, its subtitles by language and kind. A broadcaster's subtitles stay off unless the
    channel was watched with some its stream has; a library channel takes its programme's series' memory where the
    channel has none of that kind. Tuning to another channel drops the last one's picks. The channel's lines show left of
    the panel, over its dim, as the video player's do.
- **Favourites** (`live/Favourites.kt`): on the device only (the app's preferences), never sent anywhere.
- **Tu biblioteca: Vesper's own channels** (the user's wish, 8 December 2026; `live/Library.kt`,
  `live/LibraryKeeper.kt`): channels made of the household's library, to have on in the background, a group of their
  own right after Favoritos ("Tu biblioteca · Hechos con lo que ya has visto"), in Directo, the guide and the player's
  list. Five can be made: Vesper
  Comedia, Vesper Animación, Vesper Anime, Vesper Documentales and Vesper Cine; a channel is made only where the library
  fills a day and a little more with few repeats (30 h from three titles, ten films for Cine).
  - **What each airs, never a spoiler.** A series goes to the first kind its genres fit (anime by its library or genre,
    documentaries, animation, comedy). A channel airs the episodes the household played, which never lie past where they
    are in a series (all of a series they finished); the films they finished and never rated No me gusta (Cine: those
    they liked or keep in Mi lista, then their best rated others up to 40 h); and of a series they never started, its
    first episode alone, an estreno to discover it by (the 120 best rated a channel, from 6.5, none of the family's or
    the children's). Never more of a series not started: a day is made ahead, and a series started meanwhile would have
    aired past where they got to. An episode begun and left never airs: as a programme comes on, the player reads its
    item (one GET) and passes over one with a resume point that is not played, for the next one from its start.
  - **The day.** A broadcast day starts at 6:00, when nobody watches; its last programme runs past it and the next day
    starts where it ends, so nothing is cut and there is no gap. A day is made from the channel's titles, the day and
    where it starts alone (`LibrarySchedule.day`, a seeded shuffle): a title never follows itself, each title's items
    come in an order of the day, those aired the day before last, each once before any comes again; a first episode
    takes a programme now and then (a quarter, more where what was seen cannot fill the day: Vesper Anime is all first
    episodes in this household). Today's and tomorrow's are made where missing and kept as made
    (`live-library-days.json`), so the guide, the player and a reminder agree after a restart; a pool made since changes
    only the days made after it.
  - **Tuning in** joins the programme on at the minute it has reached (the file from that point), Ahora and Después in
    the strip as for any channel; at a programme's end the next one follows from its start, or from where the clock is
    if the file ran late. Leaving Vesper stops it; coming back joins the timeline again. Subtitles by Ajustes' rules (an
    anime's Spanish lines), never the translation with Gemini; the series' remembered audio and delays.
  - **Never reported.** Played as live TV (`PlayerArgs.live`): no playback report, no resume point, no watched mark, no
    play log; Seguir viendo and the marks are untouched. Jellyfin's token goes only on the requests to Jellyfin's own
    host, added to each as it is made (`player/LibraryStreams.kt`), never in headers another channel's stream would carry.
  - **Made in the background**, in the live keeper's hourly turn, once a local day: the series with their genres,
    backdrops and ratings, the episodes and the films played, the series' first episodes present and not played, an
    Anime library's titles, a request at a time after a pause, while nobody presses a key and nothing plays, never at
    Inicio's load (about 25 requests for this library). Kept in `live-library.json`; the log counts, never a title.
  - **The marks**: the channel's word in Instrument Serif (Vesper's V's type) on its tone, the guide's and the list's;
    Vesper's V on its tone in a card's corner; a card shows what is on (its series' backdrop), else the tone with the
    word large in the same type.
  - **This household** (the library read on 8 December 2026, counts only): 5361 series, 2305 episodes and 444 films
    played. The rules make all five: Comedia (four series seen, 444 episodes, and 120 first episodes), Animación
    (16 animated films seen and 77 first episodes), Anime (120 first episodes: no anime played on this user), Documentales
    (six series seen and 120 first episodes) and Cine (43 films liked, 81 h).
- **Avísame cuando empiece** (the user's wish, 8 December 2026; `live/Reminders.kt`, `live/ReminderAlarms.kt`,
  `ui/Reminder.kt`): OK on a programme still to come in the guide (any channel) asks to be told as it starts, OK again
  takes it back (the line at the top says so: "Te avisamos a las 22:30", "Aviso quitado"); its block shows a bell, the top
  says "Te avisamos", the hint says what OK does, and an Avísame button stands among the top's. In Próximamente, a card's
  menu (OK held) has Avísame, or Quitar aviso, after Ver ficha, and the hero's line gets the bell ("· te avisamos").
  - **When.** A programme at its start. An episode once its day has come and Jellyfin has it: asked from its day's 8:00
    every three hours (one GET of its season, the missing placeholders left out), for two weeks; with no day known, each
    morning at 10:00, for half a year.
  - **How it is told.** With Vesper in front, its own notice over whatever shows, the player too, in a window of its own
    that takes the keys while it shows, so the screen under it keeps its focus: a card where the player's next episode's
    card stands, rising 16 px as it fades in, "EMPIEZA AHORA · LA 2" or "YA ESTÁ EN VESPER", the name and when, Ver ahora
    (the channel on, its app opened, or the series' next episode for the household) and Ahora no; Back or half a minute
    without a key let it go; over the player, the player's dark card, elsewhere a card of the household's mode. A
    programme of the channel already playing is not told. With another app in front, Android's notification (its icon
    the brand's V and star, `drawable/ic_reminder.xml`; Ver ahora opens Vesper on it), and Vesper says it again as it
    comes back while the programme is on.
  - **The alarm.** An exact alarm (AlarmManager.setExactAndAllowWhileIdle): Android TV lets an app hold them
    (USE_EXACT_ALARM, granted as Vesper installs from Android 13; SCHEDULE_EXACT_ALARM below), it fires at its minute
    even while the device dozes, and it needs no new library (WorkManager is not in the app, and its periodic work is
    neither exact nor under 15 minutes). One alarm at a time, for the earliest due, set again after each, at boot, after
    an update and when the clock or the zone changes (`ReminderReceiver`). Android 13 and later ask the household before
    an app's notifications show: asked once, as the first reminder is set; refused, Vesper still tells it in front.
  - **Kept on the device** (`reminders.json`), never sent anywhere; a reminder that passed goes (a programme at its end,
    an episode once told).
- **Hosts added**: www.tdtchannels.com (the list and the XMLTV), raw.githubusercontent.com (dobleM's guide,
  Samsung's mirror and its guide), jmp2.uk and Samsung's partners behind it, Samsung's logos, boot.pluto.tv,
  service-channels.clusters.pluto.tv, the stitcher Pluto's boot names, images.pluto.tv, and the broadcasters'
  stream hosts (rtvelivestream.rtve.es, ztnr.rtve.es, play.cdn.enetres.net, fastly.live.brightcove.com,
  directes-tv-es, directes-tv-int and directes-tv-int-dev.3catdirectes.cat, live-24-canalsur.interactvty.pro,
  cdn1.etbon.eus, crtvg-europa.flumotion.cloud, crtvg-tvg2.flumotion.cloud). Tu biblioteca and the reminders reach
  Jellyfin alone, by documented reads (check_routes.py: /Items with the first episodes' filters, /Shows/{seriesId}/Episodes
  with a season and no missing ones; all present on API 12.4.0, 8 December 2026).
- **To see on the TV, in order.** A broadcaster's channel (La 1) with the 50 Hz switch: picture, no black
  screen after the switch, sound in step; each broadcaster's stream from the home network (3Cat's -es streams
  answer only in Spain); Samsung's channels behind the household's DNS (offered or quietly absent); a Pluto
  channel and its ad breaks; each app channel's app opening, and the TV's APKs for their deep links; the heart
  on Directo, the guide and the list, and Favoritos first; the guide's first daily run (the log's counts and
  times) and its memory while dobleM's file streams.
- **To see on the TV: La Séptima from YouTube live, in order.** From Directo: its card's letters and "YouTube" under
  it; OK after the focus rested on it (found ahead) and OK at once from the guide (found then: the time to its first
  picture, about 5 s on the PC); its picture (1080p at 60 frames, the display at 60 Hz first), the sound on the
  soundbar, its strip with what TDTChannels' guide says is on; from another channel, Up or Down to it in the list and
  back; half an hour on (an address expired is found again); with YouTube changed or the channel off the air,
  YouTube's app opening at its live page and the list saying so; the log's `youtube: live in … ms` (no channel nor
  video named).
- **To see on the TV: Tu biblioteca and Avísame, in order.**
  1. The library's first daily run (the log: "live: the library's channels made, comedy … (… first episodes) …", its
     requests and time) and Directo's Tu biblioteca after Favoritos, with the channels this library makes.
  2. A library channel from Directo: it joins the programme on at the guide's minute (the strip's Ahora and its time
     left against the episode's own clock), the display at the episode's rate; at the programme's end the next one
     follows; Back and coming back join the timeline again.
  3. Nothing reaches Jellyfin: after a while on a channel, Seguir viendo, the episode's resume point and its watched
     mark as they were (tvspike.py history or the server's own page); no session shows it playing.
  4. An anime's first episode on Vesper Anime: its Spanish lines by Ajustes' rules, no translation started.
  5. From a library channel to La 1 and back in the list: both play (the token rides only on Jellyfin's requests).
  6. A programme starting in two minutes, Avísame in the guide (OK): the first time Android asks to allow notifications;
     the notice at its start over Inicio, over a page and over the player (the dark card), the screen's focus where it
     was after Ahora no or Back; Ver ahora puts the channel on (an app's channel opens its app).
  7. The same with YouTube in front: Android's notification (whether Google TV shows it at once or only in its panel),
     Ver ahora from it, and Vesper's notice again on coming back while the programme is on.
  8. The alarm with the TV asleep and after a reboot (adb shell dumpsys alarm | grep vesper: one alarm, exact).
  9. Avísame on a Próximamente card (OK held), the hero's line with its bell, and on the day, once Jellyfin has the
     episode, the notice with Ver ahora playing the household's next episode of it.
- **To see on the TV: Audio y subtítulos and Ahora en directo's order, in order.**
  1. La 1 from Directo, then Right: whether the panel opens (its sounds; "Subtítulos (CC)" with "Si el canal los emite"
     where RTVE's stream declares no captions), the picture and sound going on under it, Up at its top staying in it,
     Back closing it with the focus back where Up and Down open the list.
  2. A channel whose stream carries captions (a Pluto or Samsung channel may): Right, the captions' row, OK: the captions
     at the foot left of the panel; Back, and they stay; another channel and back with the channel keys: on again by
     themselves. Desactivados, and the same: off again.
  3. Vesper Anime (a library channel): Right lists the episode's own sounds and subtitles; a pick holds into the next
     programme and after leaving and coming back.
  4. A channel with one sound and no subtitles, if one is found: Right shows the strip only, with no
     subtitles' mark in it.
  5. Ahora en directo: a channel watched a minute and more comes first in Inicio's row as Back leaves the player; one
     zapped past in less does not; a favourite watched shows once; a library channel watched comes first.
  6. Seguir jugando: a game played from Juegos and left comes first as Inicio shows again (the focus stays at its place
     in the row, which may now hold another card); Seguir escuchando: an album played from Música first as Inicio comes
     back, and one played from the row's own card moving only after a page or the player covered Inicio.
- **Not built.** The list's pill as a dropdown (OK cycles it now); the deep links into each app's channel;
  a channel number to type; a library channel running a series in order (whole seasons from its first episode);
  pictures for the broadcasters' programmes (TDTChannels' guide has none Vesper draws).

## En directo and its guide as Vesper Home's (13 December 2026: built; Directo seen on the TV that morning, the guide not yet)

Part of the look's redo (The look: Vesper Home's, below; native/docs/look.md). Directo (`ui/Directo.kt`) and the
guide (`ui/Guia.kt`, `ui/LiveParts.kt`) lose the tvOS pieces (the pills and cards that turned white, the rail, the
notices at the top) and keep every function of En directo, above.
- **Directo is Inicio's page with its shelves open.** What is on the channel the focus rests on (350 ms) fills the
  screen under Inicio's shade, and the glass takes its frost from it; the clock's capsule at the top left, the round
  Buscar, Mi lista and Ajustes at the top right (no rail: Left at a row's start nudges). Inicio's compact spotlight
  tells the channel: the live dot, the channel and where it comes from in the eyebrow, what is on (else the channel's
  name), its times and kind, its bar with «quedan 7 min · después, …», or where an app's channel opens. Under it Ver
  ahora, Guía and Canal favorito, the ficha's pills; then the groups as Vesper Home's filter chips, the one on show
  marked, OK on one taking the focus to its row. The rows are Inicio's shelves of Ahora en directo's cards (what is
  on, the channel's mark, its bar, the name under it), headed in Inicio's capitals with their note (Favoritos: «Los
  que marcaste, primero»; Tu biblioteca: «Hechos con lo que ya has visto») and «2 de 9» while focused; each heading
  lands on one line in one glide (with Menos animaciones at once), the rows above going under the chips. Up from the
  first row reaches the chips, then the pills, then the round buttons. An app that did not open says so in the pill
  at the foot.
- **Directo with nothing to show:** while the first lineup is made, «Preparando los canales…» on glass over what lay
  under the page, dimmed, and the loading mark where the rows come; with no channel to offer, the sentence alone.
- **The guide, Vesper Home's GuideActivity in Inicio's look.** At the top, over what the focus rests on (else its
  channel's tone), what the focus is on: the live dot, the channel and where it comes from, the name at 44, «Ahora ·
  quedan 7 min · 3:30 – 4:25 · Tertulia» after its bar, or «Hoy · 4:25 – 5:00» («Mañana · …») for a programme to
  come, the bell and «Te avisamos», the plot in one line; under it Ver ahora, Canal favorito and, on a programme to
  come, Avísame or Quitar aviso, last. Below, one frosted sheet: the day in capitals by the ruler's half hours, five
  channels at a time (the favourites first, a heart before their names, the focused row's cell lit), each programme
  a block as long as it lasts, the one on now lighter, and lighter still where it has gone; a block too narrow for a
  title stays empty (Vesper Home's CHANGELOG 1.3.1). The focused block takes Vesper Home's focus glass and ring,
  grown 4 px round it, its words unchanged. Vesper Home's line of now: a translucent red behind the blocks and their
  words, its dot on the ruler's line. The hint at the sheet's foot says what OK does, and makes way while the pill at
  the foot says «Te avisamos a las 4:25» or «Aviso quitado»: that pill takes the hint's place, centred, clear of the
  fifth row (its usual place, 56 px up, lay 10 px over it; CardMenus.noteBottom). Left and Right walk the programmes,
  the ruler gliding (250 ms; with Menos animaciones at once); Up and Down the channels, those coming and going fading;
  Up from the first channel reaches the pills, then the round buttons.
- Every word at 20 or more: the cells' names at 22 and their sources at 20, the blocks' titles at 24 and their times
  at 20, the ruler's times at 22.

What to see on the TV, in order:
1. Directo from the dock's TV: the spotlight on Favoritos' first channel over what is on; Right along the row: the
   spotlight follows once the focus rests; the cards as Inicio's Ahora en directo.
2. Down the rows: each heading lands on the same line, the rows above going under the chips; Up from the first row:
   the chips, then the pills; OK on Canal favorito: Favoritos shows the channel at once.
3. Up from the pills: Buscar's round button (while a song is queued, the capsule's music first); OK opens Buscar in
   Directo's place, as the dock would, and Back goes to Inicio.
4. Down to the chips, Right, OK on one: its row comes with the focus on it.
5. An app's channel whose app does not open: the pill at the foot says so.
6. Guía from Directo's pill: on the spotlight's channel; Right to a programme to come: «Hoy · …», Avísame among the
   pills; OK: the bell on its block and in the words, the pill at the foot in the hint's place; OK again: «Aviso
   quitado».
7. The line of now behind the blocks, its dot on the ruler; a programme too narrow for its title, empty.
8. Down past the fifth channel: the rows glide, those coming and going fading; Up to the pills and the round buttons.
9. Ember and Glacier: Directo and the guide follow the theme.
10. A fresh install (or with the lineup's file gone): «Preparando los canales…» with the loading mark, then the rows.

## The household's free services: their channels and their free titles (phase 1, 9 December 2026: built, not yet seen on the TV)

The user, 8 December 2026: "Ya he instalado y me he registrado en Atresplayer, Plex, RTVE, Mediaset, Rakuten y Runtime; […]
La tele en directo, siempre que se pueda redirigir a Vesper, debería ir a En directo, y el contenido gratuito meterse en mi
contenido de biblioteca (siempre dando prioridad a lo que ya esté en Jellyfin)." What each service answered, and why each went
its way: [live-tv.md §6](live-tv.md#6-rakuten-tv-plex-and-runtime-live-and-the-free-titles-in-the-grids-9-december-2026).

- **En directo, in Vesper.**
  - **Rakuten TV's channels** (`live/Rakuten.kt`, `Origin.RAKUTEN`): its public listing gives the line-up, each channel
    in Directo's group by Rakuten's tags (anime before series, crime among the series), in Spanish or with no words, 8 a
    group at most in Rakuten's numbering (about 55 of its 129), its white logo; its own channels' names lose their "-
    Rakuten TV". Its guide comes from the same listing, half a day ahead, read again as it runs short (3 pages of about
    700 KB), with pictures where it has them (its smaller webp copies). A channel's stream is asked for as it plays, as
    Rakuten's web player asks with no account (`web:HLS-NONE:NONE`): HLS, Rakuten's own channels under AES-128 with the
    key their playlist names, its partners' in the clear; asked for once more when it fails (as Pluto's session). The
    device serial is made for each run and never kept; a stream's address is never logged.
  - **RTVE Play's own channels**: Cuéntame, La Promesa, Somos Cine, RTVE Cocina, La Revuelta and Conciertos Radio 3,
    RTVE's open streams as TDTChannels lists them (`LiveCatalog.Broadcast.listed`: "Cuéntame (RTVE)" there), with its guide.
  - **Runtime's channels** come through Samsung TV Plus (its own app needs its account): Runtime Romance and Runtime
    Clásicos join Runtime, Runtime Acción and Runtime Comedia.
  - **One channel per name** (`LiveChannels.sameChannel`): the broadcaster's own stream, else Rakuten's, else Samsung's,
    else Pluto's.
- **En directo, in their apps.** Mediaset Infinity's own channels (Infinity Comedia, Infinity En la calle, Infinity Top
  Series, Infinity Viajes, mtmad) on each one's live page, with TDTChannels' guide; **Plex** as one door in Entretenimiento
  that opens Plex on its live TV (its channels answer only a token its anonymous sign-in gives Plex's own apps alone).
- **Mis servicios**: Mediaset Infinity joins (above).
- **Gratis en tus servicios** (`services/FreeTitles.kt`, `daily/FreeKeeper.kt`, `ui/Rejilla.kt`; tested in `FreeTitlesTest`).
  Películas, Series, Anime and Documentales, after Jellyfin's titles, show under their own heading the titles the household's
  services have free or with ads in Spain: "Gratis en tus servicios · 1.230 títulos · según JustWatch · OK la abre en su app".
  - **Which services.** Those of Mis servicios with a free catalogue (`Service.free`): RTVE Play, Pluto TV, Plex, Runtime,
    Rakuten TV's free section and atresplayer's free tier. Never a subscription's catalogue (Netflix's and Prime Video's
    "with ads" plans are subscriptions), never a rental or a purchase, whatever Mostrar alquiler y compra says: the block
    is what costs nothing.
  - **Made in the background** (DailyKeeper's turn, its pause before each request, so only while nobody presses a key and
    nothing plays; never as a grid opens): each service's films and series from TMDb's discover (`free|ads`, `watch_region`
    ES), the most popular first, 25 pages of films and 15 of series at most (500 and 300), read again every 7 days, a
    service switched on within the hour; 60 requests a turn at most, a part read whole in one turn. Where discover cannot
    tell (Rakuten's films are mostly to rent there, atresplayer's in its paid plan: `Service.looked`), each title's offers
    are looked at first, 100 a day, the most popular first, each look kept a month. Kept in `free-titles.json` (a few
    hundred kilobytes); the log counts, never a title. For this household, about 164 requests over three turns, then the
    looks over five days.
  - **Jellyfin first.** A title the daily index has (by TMDb id, wherever it is in the library) or the grid shows (by name
    and year) is Jellyfin's alone; a title on two free services is the first's in Vesper's order; one put aside (No me
    interesa) is not offered.
  - **Which grid.** Películas the films, Series the series, Anime the animation in Japanese, Documentales TMDb's
    documentaries; a library's or a genre's grid (Inicio's tiles) none. Series of news, talk shows and the children's are
    left out (the household's wish: no children's titles mixed in).
  - **The grid.** The block sorts and filters as Jellyfin's does: Recién añadidas by the day a title came to the
    catalogue (the most popular first within it), Título, Año, Valoración (TMDb's, with 10 votes), Sin ver (all of them),
    4K (none), Género (counting both blocks). A pill, **Solo en Vesper**, hides the block; Quitar filtros brings it back. The
    count says it: "5.214 películas · 1.230 gratis en tus servicios · recién añadidas primero". Each card is TMDb's poster
    with its service's official logo where the library's tick goes.
  - **OK** opens the title in its service's app, on its search where the app has one (none of these free services' is
    known yet: their app's home), as Inicio's, Buscar's and Mi lista's service titles; OK held gives the card's menu (Ver en
    …, Mi lista on the device, No me interesa). RTVE Play's titles are not played in Vesper: RTVE's API gives each video's
    files to fill with `_PROVIDER_` and `_TOKEN_`, its own scheme, and has no search to find a TMDb title's programme.
- **Hosts added**: gizmo.rakuten.tv (the listing, the streams), *.fast.rakuten.tv, prod-fast-pmd-tedge.cdn.rakuten.tv and
  prod-kami.wuaki.tv (Rakuten's own channels' playlists, segments and keys), its partners' (*.amagi.tv, daiconnect.com,
  *.tcscdn.net), images-*.rakuten.tv (logos and pictures). TMDb's discover is the one the rows already use.
- **What the lead must read from the TV** (`python native/tools/tvspike.py apks`, read only, now including Plex, Rakuten TV,
  Runtime and Pluto TV; or by hand, `aapt2 dump xmltree --file AndroidManifest.xml <apk>` on each pulled APK):
  1. Plex (`com.plexapp.android`): whether a VIEW filter takes `https://watch.plex.tv/live-tv` (the door's link), and its
     search or title links (`watch.plex.tv/movie/…`, `plex://`), for `Services.searchUri`.
  2. Rakuten TV (`tv.wuaki.apptv`, or the package the household installed: the Play Store refused `tv.wuaki` on 7
     December): its filters for `www.rakuten.tv/es/…` titles and search.
  3. Runtime (`com.ammo.runtime.tv`), RTVE Play (`rtve.tablet.android`: `/v/`, `/d/`, `/pr/` seen before; a search?),
     Pluto TV (`tv.pluto.android`) and atresplayer (`com.antena3.atresplayer.tv`): their search or title links.
  4. Mediaset Infinity (`tv.accedo.mitele_xdk`): that its filter takes `mediasetinfinity.es/directo/mitele-comedia/` and the
     other channels' live pages.
- **To see on the TV, in order.**
  0. Within the hour of the update (the keeper looks two minutes after the start), the log's "live: tdt guide, …" and La
     Séptima's programmes in Directo and the guide, no longer "En directo" alone; the same for each new channel below.
  1. The live keeper's lineup (the log: "live: lineup of … channels (… Rakuten) in … ms") and Directo's rows with
     Rakuten's channels among the others, their logos; one Rakuten channel of its own (Pelis Top) and one partner's
     (AnimeVisión): picture, sound, the display at 25 Hz or 50 Hz as the stream says, its ad breaks; the guide's Rakuten
     programmes after the keeper's next quiet moment ("live: rakuten guide, … programmes").
  2. RTVE Play's own channels (Cuéntame, Somos Cine): picture and guide; Samsung's copies gone from Directo.
  3. Runtime Romance and Clásicos where Samsung's channels show at home.
  4. Mediaset Infinity's own channels and Plex's door: each app opening on the channel's live page or Plex's live TV.
  5. Mis servicios: Mediaset Infinity with its app's icon and "App en la tele · solo sus canales"; Rakuten TV and Runtime on.
  6. The free titles' first runs (the log: "daily: the free titles, … parts read, … titles of … services, … looked at;
     … requests"), then Películas, Series, Anime and Documentales: the block after Jellyfin's, its heading and count, the
     services' logos, Solo en Vesper, the orders and Género; OK on a title of each service opening its app (and which open
     on the title).
  7. The grids' speed with the block: opening Películas and changing its order (the log's "rejilla: MOVIES, … free titles
     in … ms").
- **Seen on the PC** (`python native/tools/shots.py rejilla-gratis directo-gratis --modes oscuro,claro`, invented titles and
  channels): Películas with its count ("21 películas · 12 gratis en tus servicios · recién añadidas primero"), down to the
  block's heading and its posters with their services' marks, and Solo en Vesper on (the block gone, Quitar filtros
  offered); Directo's Cine (Somos Cine, then Rakuten TV's, Samsung's and Pluto's) and Entretenimiento (Mediaset Infinity's
  own channels with its mark, RTVE Cocina and La Revuelta, Plex's door with no guide, "Se abre en Plex"). Mis servicios
  lists Mediaset Infinity below the first six lines.
- **Not built.** Plex's channels one by one (they need Plex's token); RTVE Play's and Pluto TV's titles played in Vesper;
  the free services' search links (the TV's manifests first); Mediaset Infinity's titles (TMDb has none).

## Juegos (phase 1, 8 December 2026: built, not yet seen on the TV)

The rail's Juegos, from the board Juegos (docs/redesign) and Kodyfin's Juegos (Kodyfin's retro study). Games play
**inside Vesper**, as [retroarch.md](retroarch.md) recommended and the user confirmed (8 December 2026): libretro's
own cores loaded by LibretroDroid (Lemuroid's front end), not RetroArch by intent, so no RetroArch menu, config or
second app exists. Kodyfin's rules came over (systems, names, versions, fingerprints, pictures); its Kodi parts
(RetroPlayer, its saves' folders, the intake that moved files) did not.

- **The library** (`games/Systems.kt`, `Names.kt`, `Library.kt`; tested in `GamesTest`). Almacenamiento interno ›
  Juegos, a folder per console named as people say them (Game Boy Advance, GBA, Super Nintendo, SNES, Mega Drive,
  Genesis...: Kodyfin's table and aliases), each read three folders deep; a game dropped at Juegos' top level is
  listed where it is when its extension, or a zip's one game, names its console (Vesper never moves a file). A
  game's regional versions are one entry, Spain's or Europe's standing for it, then the USA's, then Japan's; a
  `.cue` stands for its tracks and an `.m3u` for its discs; BIOS files, dot-folders (Kodyfin's `.kodyfin`, Vesper's
  `.vesper`) and `.part` files still arriving are left out. Kodyfin's `titles.json` of the free games gives their
  titles, authors and licences (the hero's "juego libre", "De … · Licencia …"); an arcade set is named by Kodyfin's
  table of FinalBurn Neo's sets (`assets/games/arcade.tsv.gz`, `native/tools/arcade_dat.py`'s), a BIOS set never listed.
- **Which consoles.** Listed and played: NES, Super Nintendo, Game Boy, Game Boy Color, Game Boy Advance, Virtual
  Boy, Pokémon Mini, Mega Drive, Master System, Game Gear, SG-1000, 32X, PlayStation, PC Engine, Neo Geo Pocket,
  WonderSwan, Arcade (FinalBurn Neo), Atari 2600 and 7800, Vectrex. Counted, never listed: Nintendo 64 (its
  recompiler took the TV's whole process down in Kodi: left for a try of its own), the computers and engines (DOS,
  ScummVM, Doom, ZX Spectrum, C64...: they want a keyboard), the BIOS consoles (Mega CD, PC Engine CD, Lynx, FDS,
  MSX, Amiga, Neo Geo sets) and what the Streamer cannot run (Saturn, Dreamcast, DS, 3DS, PSP, GameCube, Wii, PS2).
- **Read in the background** (`games/GamesKeeper.kt`, started by MainActivity like the other keepers): the folder
  20 s after Vesper starts, as Juegos opens or Vesper comes back to the front (from Android's permission page, say),
  and every ten minutes; the result kept in the app's files (`games/games.json`), so Juegos draws at once and never
  reads the folder on its main thread. A scan asked for while the steps below wait for quiet ends them, so the folder
  is read at once. Never at Inicio's load.
  Then, a step at a time while nobody presses a key and nothing plays ([Quiet], a game counting as playing):
  - **Names by fingerprint** (`games/Fingerprints.kt`, Kodyfin's `gamedats`): a zip's CRC from its directory, any
    other file read once (a NES header and a SNES copier's bytes give a second CRC, a PlayStation game's is its
    first track's), kept by path, size and time (`games/crcs.json`); libretro-database's No-Intro (Redump for the
    PlayStation) dat of each console Juegos holds, fetched whole from GitHub's raw files once and asked again a week
    later only while a game is still unknown, with its ETag (`games/dats/`). The household's GBA zip, named in their
    own words, so gets its dump's name, its versions' tags and its pictures. No-Intro writes names without accents:
    `Names.accented` gives a brand's back always (Pokémon) and a few Spanish words' (Edición, Misión, Acción,
    Colección, Película anywhere; Versión, Rubí, Fútbol only in a title its tags say is Spanish: its languages
    Spanish and not English, or, none told, Spain's or Latin America's), so "Pokemon - Edicion Verde Hoja (Spain)"
    reads "Pokémon: Edición Verde Hoja" and an English "Emerald Version" stays. Keys fold accents away, so saves,
    pictures and Seguir jugando keep theirs.
  - **Pictures** (`games/Covers.kt`, Kodyfin's `gamecovers`): libretro-thumbnails' repositories on GitHub (raw,
    `HEAD` as the ref; a picture that is a link followed one step), their listings from GitHub's API (no key, four
    requests a console a month), matched carefully (the dump's own name, else its title's version nearest the
    game's regions; no picture rather than another game's). Kept in the app's files (`games/covers/`): the card is
    the title screen (else a shot, else the box), the hero a shot (else the title screen), pixel art grown by whole
    pixels so the screen's scaling keeps it crisp. A game with none is looked for again after two weeks.
  - **What leaves the TV:** the consoles' names (their dats' and repositories' addresses) and the names of the
    household's games' pictures. Never a file, a CRC nor a save.
- **Juegos, a console's library in Inicio's look** (`ui/Juegos.kt`; MainActivity's `Layer.Games`; since 13 December,
  docs/look.md): the page is Inicio's. The game the focus rests on (350 ms, Inicio's rule) fills the screen (a moment
  of play, else its title screen) under Inicio's shade, softened to the glass's own frost: its colours without its
  pixels, since a game's picture grown to the screen made its score as tall as the top bar; a game with no picture
  keeps the last one's. Inicio's compact spotlight tells it: its console (and "juego libre") in the eyebrow, its name, who made it or its versions, and the quieter line
  "Partida guardada ayer a las 21:14 · el botón PS abre la pausa" (or "Sin empezar"; while its console's emulator
  comes, "Preparando el emulador de Game Boy Advance · 45 %"; why it could not start). Under it the game's buttons,
  a title's page's: the pills **Continuar** (Jugar for a game never played) and **Partidas**, the round **Desde el
  principio** and **Eliminar** (each naming itself under it with the focus); Partidas and Desde el principio only
  when there is something to go back to. Then **Seguir jugando** (the games left last, newest first, twelve at
  most, each card showing where it was left) and a row per console, Inicio's headings ("NINTENDO · GAME BOY
  ADVANCE  2 juegos", «3 de 7» while the row has the focus). The cards are the games' screens, 4:3 at 352x264, the
  picture whole on a screen's dark (never cut), in Vesper Home's card frame (the ring, the 6 % zoom), the name
  under each, whiter with the focus; a game with no picture shows the pad's mark and its console. The rows glide as
  Inicio's (the focused row's heading to the first row's line in 250 ms, a held key taking it on; along a row the
  focused card to the margin), the rows above fading as they pass under the buttons. Top left the clock's capsule
  with the pad before the time ("DualSense · 80 %", Android's battery, read every 5 s while Juegos shows; its name
  alone where Android does not know the battery); top right the round buttons (Buscar, Mi lista, Ajustes). Only
  real pads show: a gamepad with a joystick (its sticks or its D-pad's hat) and a controller's number, never a
  virtual one: the phone's remote (Google TV's app, "virtual-remote") has a gamepad's buttons and showed as
  "virtual-remote · 0 %" (the TV, 9 December 2026). Up and Down go by hand between the top bar, the buttons and the
  rows (Up from the rows, and the focus after the buttons' Eliminar, land on the game's first button, never on
  Eliminar);
  Left and Right at a row's ends keep the focus with the look's nudge (no rail); Back leaves. **Partidas** is
  a sheet over the dimmed page (a title's page's card): the game's saved moments, each its picture whole with its
  name and when; OK starts from one, Back closes.
- **Without All files access** Juegos says so on glass ("Vesper necesita permiso para ver tus juegos") with **Dar
  permiso** under it, which opens Android's page for it where the TV has one, else Vesper's app page. With no games
  it says where they go, on the same glass; while the folder is first read, Vesper's loading mark where the rows
  come. Each over what lay under, dimmed.
- **Playing** (`games/Play.kt`, `games/Cores.kt`, `ui/Jugar.kt`): OK on a game (or Continuar) prepares it and
  opens it over everything, at the device's size:
  - **The core**: libretro's own 32-bit ARM build of the console's core (`<core>_libretro_android.so`: nestopia,
    snes9x, gambatte, mgba, genesis_plus_gx, picodrive, pcsx_rearmed, mednafen_pce_fast, race, mednafen_wswan,
    mednafen_vb, pokemini, fbneo, stella, prosystem, vecx), fetched from libretro's buildbot the first time a console
    is played (all checked there on 8 December 2026, 33 KB to 16 MB zipped; FinalBurn Neo the big one), kept in the
    app's files (`cores/`), read only once written (Android 14's rule for loaded code). The spotlight says how far it is
    ("Preparando el emulador de Game Boy Advance · 45 %", with Vesper's loading mark past its first 400 ms) and why it
    failed; the game's name shows over a dark ground, the mark under it, until its first frame. No core is in the repository or the
    APK. LibretroDroid itself (`com.github.Swordfish90:LibretroDroid:0.14.0`, JitPack, GPL-3.0 as the cores) is the
    one new library.
  - **The game's file**: a zip's one game unpacked into the cache first (one at a time), as the cartridge cores read
    no zips; an arcade set stays its zip, as FinalBurn Neo reads it.
  - **The screen**: LibretroDroid's GLRetroView full screen, Sharp's shader (pixel art crisp at the TV's scale), its
    sound through Oboe at low latency, frames paced to the display by LibretroDroid's own sync. Its lifecycle is
    Vesper's own (a LifecycleRegistry), so the pause stops the emulation and its sound without the activity pausing.
  - **Keys** (`games/Pads.kt`'s `PadInput`, MainActivity's `dispatchKeyEvent` and `dispatchGenericMotionEvent`): a
    pad's buttons go to the game by where they sit, as RetroPad has them (Cross B, Circle A, Square Y, Triangle X;
    L1, R1, L2, R2, L3, R3, Create as Select, Options as Start), each pad its own port; its D-pad (a hat) and its left
    stick past halfway walk the D-pad, both sticks reach analog cores. The remote can play too: its arrows are the
    D-pad, OK is A. The PS button and Back open the pause; the volume and Home stay Android's.
  - **Players** (`PadInput.player`, `GameRun.player` in `ui/Jugar.kt`): a pad's port is its place among the real pads
    connected (`Pads.isPad`), in the order of Android's controller numbers, not that number itself. On 12 December
    2026 the phone's virtual remotes (Google TV's app: `virtual-remote` and `virtual-search`) held numbers 1 and 2,
    the DualSense was 3, its buttons went to the third player, and a PS1 game waited at «Press Start» whatever was
    pressed. The remote, a keyboard and the virtual remotes are the first player.
  - **The pause** (the player's side panel, dark in every mode, over the frozen frame copied from the game's surface,
    a tint and no blur): Continuar, Guardar partida, Cargar partida (the moments with their pictures, newest first),
    Reiniciar (where it was kept first, as an automatic save) and Salir. Back or the PS button goes on playing.
  - **Saves** (`games/Saves.kt`), beside the games so a new build or an uninstall of Vesper never takes them:
    `Juegos/.vesper/saves/<console>/<file's name>/`. The cartridge's own memory (`sram.srm`: a Pokémon's save) is
    read back at every start, Desde el principio too, and written every minute while playing, at the pause and as
    the game is left. Leaving writes the automatic state and its picture (`auto.state`, `auto.png`), the two before
    it kept (`auto-1`, `auto-2`), so a Desde el principio by mistake loses nothing; Continuar loads the newest once
    the first frame is drawn. Guardar partida keeps the newest nine of its own (`manual-<time>`). Home, the TV going
    to sleep or another app in front writes them too (the activity's stop), and the pause waits for the return.
- **Ajustes › Juegos** (`ui/AjustesJuegos.kt`): whether Vesper may read the games (OK opens Android's page for it),
  the folder and how many games it lists (OK reads it again), and each emulator on the TV, named by its consoles,
  with its size.
- **For Inicio's Seguir jugando** (`games/Recent.kt`, for the row the lead wires after the merge): `RecentGames.recent`
  gives the games left last, newest first (id, name, console, the card's picture, the picture of where it was left,
  when), from what Vesper keeps alone; `RecentGames.continueGame(context, id)` prepares Continuar on one (its core
  fetched first if needed) and returns the `Launch` MainActivity's game layer opens (`gaming = launch`).
- **Deleting a game** (`games/Delete.kt`, Kodyfin's `gamedelete`; Kodyfin's retro study, Deleting a game): OK held on a
  game's card opens its menu (Continuar or Jugar, Desde el principio, Partidas, Eliminar de la tele), and the game's
  buttons end with Eliminar. Both ask first in the glass dialog, Cancelar focused: the console over the game's name, what
  it frees ("Se borrará de la tele y liberarás 48 MB."), and Eliminar también las partidas where it has saves, which
  otherwise stay (`.vesper/saves`), so a game added again goes on where it was left. Every file of the game goes and
  nothing else: its versions; a cue sheet's tracks and an image of its name; an .m3u's discs; a ScummVM or Doom
  game's folder when no other game lives in it; a version's folder left empty (never a system's); a game Vesper lists
  at Juegos' top level, its file alone. Only paths inside the systems' folders (links followed), never `.vesper` or
  `.kodyfin`, never another listed game's file nor the game being started or played. Copies of its files waiting at
  Juegos' top level or in Download (same name and size) go too, for Kodyfin's intake. Its pictures and its entry go
  (`games.json`, `covers.json`); the deletion runs in GamesKeeper's own scope, so leaving Juegos meanwhile still
  finishes it. Juegos: the game's cards and any row it empties fade (200 ms), Juegos lists again in place, the
  cards and rows after them move into their places (250 ms) and the focus goes to the game now in its place (the
  row after, else the one before); "«Faro» eliminado · 48 MB liberados" shows at the top. Inicio's Seguir jugando
  drops its card at once (`GamesKeeper.deleted`).
- **Built here, not yet tried on the TV:** everything above. The PC cannot run a core (no device, no emulator image
  fits: pc-shots.md), so the shots draw Juegos, its empty states and the pause with invented games and painted
  pictures (`shots/GamesShots.kt`: `juegos`, `juegosEliminar`, `juegos-sonando`, `juegos-permiso`, `juegos-vacio`,
  `juegos-carga`, `juegos-pausa`; Ajustes' `juegos` section). The pictures are painted as GamesKeeper keeps them:
  pixel art at each console's own size (Game Boy 160x144, GBA 240x160, NES 256x240, Mega Drive 320x224) grown by
  whole pixels, a title screen for the cards and a moment of play for the page and Partidas.
- **Not built (phase 2):** Enviar juegos (Kodyfin's page on port 8090 with its pairing code: a small HTTP server, its
  pairing, the drop page; too much for this pass, and Juegos reads a game copied in by any means); favourites;
  Ajustes › Juegos › Espacio ocupado (Kodyfin's games biggest first, each deleted the same way); the intake that
  sorted Juegos' top level into consoles' folders (a game dropped there is listed where it is); per-console core
  options; Nintendo 64; the touchpad, rumble and two pads' ports checked on the TV.
- **The TV session, in order** (ask the household first; nothing here touches Jellyfin):
  1. Install the new build: `python native/tools/tvspike.py install --yes` (it now holds LibretroDroid's library).
  2. All files access for Vesper, once: `adb shell appops set --uid com.vesper.tv MANAGE_EXTERNAL_STORAGE allow`
     (`appops get com.vesper.tv MANAGE_EXTERNAL_STORAGE` reads it back). Without it Juegos says so.
  3. The household's own save, if they played their GBA game in Kodyfin: Kodi kept the cartridge's memory as
     `savedata.srm` in the game's folder under `/sdcard/Android/data/org.xbmc.kodi/files/.kodi/userdata/games/`
     (`<file name>_<crc>/`). Start the game once in Vesper and Salir (that makes its folder,
     `/sdcard/Juegos/.vesper/saves/gba/<its file's name, plain: lower case, no accents, words joined by ->/`; `adb shell
     ls /sdcard/Juegos/.vesper/saves/gba/` shows it), then `adb pull` Kodi's `savedata.srm`, `adb push` it over that
     folder's `sram.srm`, and delete the folder's `auto*` files (`adb shell rm` them): a state of that first start
     carries its own empty memory, and Continuar would load it over the pushed one. Its buttons then offer Jugar, which
     boots the game with the household's save. It is the same libretro memory (mGBA's, in Kodi and here).
  4. Pair the DualSense (with it off, hold Create and then PS until the light bar blinks; Google TV's Ajustes ›
     Mandos y accesorios › Vincular accesorio). Juegos shows it on the clock's capsule with its battery; the phone's
     remote (Google TV's app) never shows there.
  5. Open Juegos from Inicio's dock: the household's GBA game listed (its name by fingerprint and its pictures within a
     minute or two of quiet: the log's `games:` lines count them).
  6. The first core: OK on a free game of each console the household has (Kodyfin's free games are in Juegos
     already: Nova the Squirrel on NES, µCity on Game Boy Color, Libbet on Game Boy, 240p Test Suite on GBA and
     NES). The spotlight's progress, then the game: picture, sound, speed.
  7. The DualSense in a game: Cross and Circle where the game expects them, the D-pad, the left stick; the PS button
     (Vesper's pause, or Android's Home? if Home, Back still pauses: report it); Options as Start, Create as Select.
  8. The pause: Guardar partida, Cargar partida (its pictures), Reiniciar, Salir; then Continuar from its buttons goes
     on where it was left, Desde el principio starts clean with the cartridge's save still there.
  9. Frame pacing and sound: a minute of a GBA and a NES game at the TV's 60 Hz (`tvprobe.py` or `dumpsys
     SurfaceFlinger --latency` on SurfaceView's layer; no stutter, no drift), the sound in step through the Beam
     (the Frame's Game mode on).
  10. Home during a game (it saves and leaves), the TV asleep during a game (the pause on return), and the
      household's GBA game's own save surviving a Salir and a new start.
  11. Deleting, on a free game only, never the household's own: `adb pull` its file to the PC's temp folder first.
      OK held on its card, Eliminar de la tele, the dialog (Cancelar focused, its size, Eliminar también las partidas
      if it was played); Back keeps it. Eliminar: its cards fade, the rows move into place, the focus on its
      neighbour, the line at the top; `adb shell ls` its console's folder (gone, and nothing else) and
      `/sdcard/Juegos/.vesper/saves/` (kept). Seguir jugando on Inicio without it; `adb push` the file back, and Juegos
      lists it again with its pictures and where it was left.

## Brand and icons (8 December 2026: built, not yet seen on the TV)

The redesign's Marca, Iconos and Tipografia boards, in the app (the user: «Lo que no veo que hayas integrado aún del
rediseño es la marca, los iconos y demás»).

- **The pictures** (`native/tools/brand.py`, from Marca.dc.html's own CSS and the app's font file). `python -I
  native/tools/brand.py` writes them, `--check` says whether the committed ones are what it draws, and `--preview` puts
  the board's banner and icon, rounded as the board rounds them, in `native/captures/brand/`. It needs Pillow, numpy and
  fontTools. Gradients are drawn as a browser does (premultiplied sRGB), and each blur as a Gaussian of half the CSS
  length. "Vesper" is set with GPOS's kerning (V-e) and the board's letter-spacing, on CSS's line-box baseline. Edges
  are drawn 8 times finer, and colours get an ordered dither of half a level.
  - Against Edge's rendering of the same CSS with the same fonts: within a level on average at 4x (0.4 for the banner,
    0.7 for the icon), the difference only along glyph edges and in the glows' tails.
  - **The banner** (`drawable-xhdpi/banner.png`, 320 x 180, the Streamer's density; xxhdpi and xxxhdpi too) is the
    board's own: Noche to Horizonte, the horizon's glow, "Vesper" at 84 px, the star and its glow, the sheen. Its
    corners are square: Google TV rounds, lifts, scales and brightens a banner itself on focus (the board's second
    banner), and Inicio's apps row rounds it as its tiles.
  - **The icon** is adaptive (`mipmap-anydpi/ic_launcher.xml`; `mipmap-<mdpi..xxxhdpi>/ic_launcher_background.png`
    and `_foreground.png`). The board's 300 px square sits on the layers' 72 dp viewport, its V and star inside the
    66 dp safe circle. The sky, the glow and the sheen are behind; the V (white to .72, its shadow) and the star (its
    glow) in front. The board's inner top line follows its own rounded square, which a device's mask may not: left out.
  - A monochrome layer (`drawable/ic_launcher_monochrome.xml`, the V outlined from the font and the star) serves
    Android 13's themed icons. Google TV themes no icon: there the banner is the home screen's, and the adaptive icon
    shows in Settings and in the splash.
  - The placeholders (`drawable/banner.xml`, `drawable/ic_vesper.xml`) are gone.
- **The brand's colours** are `Look.Brand`: Noche, Índigo, Malva and Horizonte, the evening star, its glow, the
  horizon's light, and the star on Claro (Marca's light sample: the darker amber, no glow). They are not accents.
  `colors.xml`'s `brand_night` is the splash's Noche.
- **Start-up** (`Startup.kt`, `themes.xml`).
  - Before: Android 12's default splash, the placeholder icon on Oscuro's ground (the theme's window background), cut
    to Inicio's first frame. In Claro that was a dark splash, then a light empty page, then the rows.
  - Now the splash is the V and its star on Noche (`windowSplashScreenBackground`, and
    `windowSplashScreenAnimatedIcon` = `drawable/splash_mark.xml`). It is a vector: the V outlined from the font with
    its gradient, and the star's glow as a radial gradient through the blurred disc's own profile. The icon's 450 px
    layer on 288 dp, so the splash's visible circle (192 dp) is the icon's square. The V's shadow is left out: on
    Noche it is lost to the eye.
  - The splash stays until Inicio has drawn its rows, 2 s at most from the start: Vesper's first frame is held by an
    `OnPreDrawListener`, while Compose composes, lays out and loads underneath. Then it fades into Inicio in 300 ms
    (`setOnExitAnimationListener`). So there is no frame of another ground between the two, in any mode.
  - A bench's start (an intent naming a screen) removes the splash at once, so its frames hold no fade.
- **The name** (`ui/look/Wordmark.kt`). "Vesper" is set in Instrument Serif, the face of the name and of nothing
  else, in a CSS line box. The star follows it as the boards place it: glowing on dark grounds, the darker amber on
  Claro.
  - **The screensaver's corner**: 46 px at .86. The name had sat a few pixels high against its star: Compose's
    default line height style splits a line's leading by the font's ascent and descent, where CSS halves it.
  - **Tu resumen's head**: 34 px. The star had sat 3 px from the name where the board has 8, and 2 px higher.
  - **Ajustes › Acerca de**: 64 px, Tipografia's size for the mark, over the version and the credits. Lucide is
    credited there, with Inter and Instrument Serif, and its licence is in `assets/licenses/Lucide-ISC.txt` beside the
    fonts'.
  - No board draws the name on the rail or Inicio. Asistente's wizard does, and it is not built.
- **La V en lo tuyo** (`Baked.libraryMark`, the board's `.vm`). Added to what the mark drew:
  - the sheen along CSS's 160 degrees, through the middle (it ran from the corner at about 150);
  - the lit top edge (.32);
  - the shadow outside the square (0 3px 10px, .4);
  - the star's glow (0 0 7px);
  - a white V (it was the text's #F4F5F7).

  It is still one picture a card, now 16 px past its square on each side; `drawLibraryMark` places it. The player's
  30 px mark (`VMark`) is the same picture. Not drawn: the board's blur of the art behind the glass.
- **The icons** (`ui/look/Icons.kt`). All sixty of Iconos are there, each from the board's own path.
  - **New:** Bluetooth, close, filter, flame, grid, input, keyboard, lock, phone, pin, plus, power, share, shield,
    sort, soundbar, volume, who and wifi. Juegos brought save the same day.
  - The ratings' three moved there from `PageMarks`' `RatingIcons`, which now names them.
  - **Reproducir** takes the board's triangle, smaller than the one drawn before.
  - **Visto** (`seen`): the check at 18 px with a 3 stroke.
  - **Where a meaning had a stand-in:**
    - Ajustes' Aplicaciones: the TV became the grid.
    - Ajustes › Aplicaciones' Añadir app: a plus of two bars became Añadir's plus.
    - The player's ¿Quién es este? pills: IA's spark became the board's who. Nothing of it goes to Gemini, and the
      spark says AI.
    - Tu resumen's streak: a drawn drop became Racha's flame, 34 and 30 px in #FFC15C.
    - Tu resumen's AI lines: no icon before; now the spark in the accent, as the board opens them.
    - The watched tick on every card (`seenMark`: Inicio, Buscar, Persona, a series' episodes, the player's
      episodes, and the grids): a hand-drawn tick of 3 px became the board's check, 2.25 px. Its disc's colours are
      named (`Look.Mark.seen`, `seenRim`).
  - Ajustes' sections draw their icons at 28 (.srow's), not 24, and Ajustes de Android ends in its chevron (22 px at
    .6) as the board's row does.
  - **Iconos' meanings with no screen yet:** Red, Bluetooth, Entrada, Volumen, Imagen and Barra de sonido (the quick
    panel and Ajustes' Sonido), Móvil (Buscar's phone typing), Teclado, Partidas (Juegos), Apagar, Privado,
    Privacidad, Lugar and Compartir.
  - Rejilla's Ordenar and filter pills and Ponme al día's Cerrar carry no icon on their boards, nor here.
- **Typography** (Tipografia). Two departures fixed:
  - Ajustes' section heading was the page title's style made smaller (weight 720, -0.025 em). It is now `.h-m`'s
    Sección, 680 at 40/48 and -0.015 em (`Styles.section`).
  - Buscar's field set what is typed in the title's 720; the board's `.qfield` is 620 (32 px, and BuscarIA's two lines at
    28/34).
  - Left as they are: the grid's Ordenar and Género panel titles take the title's style at 38/46 (weight 720, -0.025
    em) where the board's `.side h2` says 700 and -0.015 em, a step too small to see.
  - The boards themselves set some text under the 17 px they ask for, and the app keeps them: chips at 15 (the
    grids' 4K at 13, Persona's Próximamente at 12), badges at 16, Top 10's figure and the channels' small lines at 14,
    a side panel's heads and the Guía's notes at 16.
  - Times and counts on show are tabular wherever a board asks (`.meta`, `.cap`, the clock, the player's times).
- **The PC shots** (`native/tools/shots.py`):
  - The screensaver joins them (`reposo` since 13 December). It makes its own board from the device's density, as Android's
    dream hosts it: inside the shots' board it was laid out at half scale.
  - Ajustes' shots reach Acerca de.
  - The paused film names its characters, so its pills show ¿Quién es este? (Right reaches Buscar una escena).
- **To see on the TV:**
  - The banner in Google TV's apps: its size, the launcher's own corners, its focus.
  - The icon in Ajustes de Android › Apps.
  - The splash at a cold start (`am force-stop`, then Vesper from the apps) and at boot as HOME: the V on Noche, then
    Inicio fading in with its rows, no black or grey frame between them, and no splash left behind a bench's run.
## Cast's keeper (phase 1, 8 December 2026: built, seen on the TV on 9 and 11 December)

The user: «Chromecast, esto es muy importante, no puedo perderlo, lo uso especialmente para conectarme a YouTube.»
Without setupwraith, Cast's receiver loses its device credentials at every reboot and every restart of its
process, and until now only the computer's `home cast` put them back. Google TV stays off only if Vesper does it
alone. The design, its safety rules and costs, the first night's steps and the way back are in
[launcher.md](launcher.md#cast-without-google-tv-vespers-keeper). In short:

- **Its own adb** (`apps/SelfAdb.kt`): Vesper connects to the TV's adbd at 127.0.0.1:5555 with dadb 2.0.0 and a key
  pair of its own, made once in `noBackupFilesDir`, never logged or exported. The TV asks once for the key
  (`tvspike.py home selfadb --yes`, or Arreglar ahora). The background's runs connect only after a connection of the
  household's got through, so the TV never asks out of the blue but once after a week away (Android forgets a key
  unused for 7 days).
- **The ritual** (`apps/CastRitual.kt`, tested in `CastRitualTest` over a fake TV): launcherx on, setupwraith on
  once launcherx surely is, the signer waited for at most 45 s, setupwraith off, launcherx off once setupwraith
  surely is (Vesper back in front first if Home was pressed), `set-home-activity`. Never setupwraith on while
  launcherx is off: a step not confirmed leaves Google TV the home. RescueParty's count (1 is a normal boot) or a
  system crash rising meanwhile puts both back at once. Each change is written before it is made, so a ritual cut
  short is put back at the next chance.
- **When** (`apps/CastKeeper.kt`, `CastWatch.kt` tested in `CastWatchTest`): a minute after every boot
  (BOOT_COMPLETED, or Vesper's first start after one); a look every four minutes while Vesper is in front and
  nobody presses a key, never while Vesper plays (another app in front stops the watch); Arreglar ahora; the
  computer's `home cast --yes`. A look reads the receiver's process and its lines since the last look; the ritual runs
  on a failure, a retry or a new process. Automatic rituals keep 5 minutes apart, back off after failures, and stop
  after three in a boot.
- **Ajustes › Ajustes de Android › Chromecast**, first while Vesper is the home: Listo, Arreglándose…, Necesita tu
  permiso en la tele, No se puede: …, with Arreglar ahora beside it and a line that says what to do.
- **The computer**: `home selfadb` reads the keeper's state, counts and last run; `--yes` makes the first
  connection, its undo (forget Vesper's key) journaled first, and `home restore --yes` runs it with the rest.
  `home cast --yes` asks Vesper's keeper once it has adb. `home apply` checks RescueParty from its first reading:
  the TV reads 1 on a normal day, which the old check (0 only) would have refused.
- **The log**: `cast: boot: fixed in 9 s (1 retries seen)`, `cast: adb asking on the TV`, `cast: watch: receiver
  restarted, the ritual`: states and counts, never a key or an address.

**Seen on the TV**:
- The key allowed and `apply`, when Vesper became the home.
- 9 December: after a reboot the keeper found the receiver's credentials ready and ran no ritual, and a phone cast
  YouTube.
- 11 December, after the TV had been powered off:
  - rituals from the boot, the watch, Arreglar ahora and the computer;
  - a ritual an install cut, put back at Vesper's next start;
  - a receiver that had its credentials, read as listo;
  - a phone casting that evening.

**Still to see on the TV**: a boot whose ritual sees the signer («Último: fixed (boot)», and how many seconds it takes);
a receiver restart and the watch's run; Ajustes' «Necesita tu permiso en la tele» while the TV asks, and a refusal read
as one.

### After a reboot: wireless debugging (9 December 2026: built, checked on the emulator, seen on the TV the same evening)

The night Vesper became the home, adbd listened on 5555 only because `service.adb.tcp.port` was set at runtime: gone at
the next reboot, and this build refuses `persist.adb.tcp.port`. After a power cut neither Vesper nor the computer could
reach adbd, and Cast would have stayed broken. The user: «Haz la B, necesito que esto funcione sí o sí.» The design,
the library and its costs are in [launcher.md](launcher.md#cast-without-google-tv-vespers-keeper). In short:

- **One key, two ways in** (`apps/AdbRoute.kt`, tested in `AdbRouteTest` over a fake TV): the legacy port while adbd
  listens there; else wireless debugging, turned on again if Android left it off (WRITE_SECURE_SETTINGS, granted once
  by `tvspike.py home pairing --yes`), found on the device by mDNS (or a sweep of the loopback that asks each open port
  adb's CONNECT), joined by TLS with the key the TV already trusts (`apps/AdbTls.kt`, libadb-android 3.1.1 with
  Conscrypt 2.10.0; the APK grows by 2.0 MB).
- **The boot's run**: the way in, the ritual (or one harmless read when Vesper is not the home alone), and last
  `tcpip:5555`, so the computer's port is back. Any later run that finds 5555 silent does the same (with USB debugging
  off, Android stops adbd whenever the Wi-Fi drops or changes access point). Three failed tries a boot at most.
- **The Wi-Fi**: Android trusts a network for wireless debugging by its access point, the ones allowed with «Permitir
  siempre en esta red»; on another it asks on the TV and keeps it off meanwhile. `home pairing` reads whether the
  access point the TV is on now is trusted (yes or no, nothing of the network printed).
- **The pairing**, only when the TV does not trust Vesper's key by TLS: the household cannot type the code into
  Vesper (Android's TV settings stop pairing when their screen is left, and hide other apps' windows over it), so
  Vesper's pairing reader, an accessibility service of its own, reads it there for at most three minutes
  (`apps/PairingReader.kt`); or the computer hands it over (`home pairing --yes --code`).
- **Ajustes › Ajustes de Android › Chromecast**: a second row, «Conexión con la tele» (Emparejado, Sin emparejar,
  Falta el permiso del ordenador, Depuración inalámbrica apagada, Sin red, Emparejando…), with Emparejar.
- **The key service** back after an update, at each start while Vesper is the home alone, and by `install --yes`.
- **The emulator** (Google TV's Android 14 image): after a reboot wireless debugging was off (Android turns it off as
  the boot ends when the Wi-Fi is not up yet); Vesper's boot run turned it on, got in by TLS with the key allowed at the
  legacy port (no pairing), ran its read and had 5555 back 8.6 s after it started. A key never allowed was refused and
  read as Sin emparejar; the reader paired half a second after the pairing screen showed its port.

**Seen on the TV** ([launcher.md's steps](launcher.md#on-the-tv-the-first-time)):
- `home pairing` read the Wi-Fi as «de confianza».
- 9 December: after a reboot, port 5555 came back by itself about 90 s after the boot, and a phone cast.
- 11 December: after the TV had been powered off, 5555 was back as well, and a phone cast that evening.

## Trailers (phase 1, 8 December 2026: built, not yet seen on the TV)

The household took trailers for granted ("lo de los tráilers realmente contaba con ello"): they play inside Vesper, in
Media3, never in YouTube's app (`trailer/`, `youtube/`; tested in `TrailersTest`).

- **Where.** Ver tráiler on a title's page, at the end of its row of buttons (after the marks, so nothing before it moves
  as it comes), once the page knows the title has one. Beside Ver ficha on Inicio's carousel: Right from Ver ficha reaches
  it, Right from it goes on to the next pick, Left back. In a card's menu after Ver ficha (a film or a series of Jellyfin's)
  or after Ver en «servicio» (a title of the household's services); never on an episode, nor on Seguir viendo's card of a
  service. On a person's sheet (PersonaFicha), where it opened YouTube's app until now. Back from the trailer goes back to
  where it was opened, the focus on its button (on the card, from a menu).
- **Which trailer** (`Trailers.order`): a local trailer the library has (`/Items/{itemId}/LocalTrailers`, played from
  Jellyfin as the file it is; the server had none in November 2026); then TMDb's trailers in Spanish, Spain's first (a
  Latin American dub after it), the studio's own, the sharpest, the newest; then Jellyfin's own YouTube links
  (`RemoteTrailers`, TMDb's in the library's language; one named in Spanish goes with the Spanish ones); then TMDb's
  trailers in English; then the teasers, Spanish first. One entry a video; only YouTube's (TMDb lists a few on Vimeo).
  Up to three are tried before the screen says none could be opened; one that fails in the player gives way to the next.
- **When it is asked, never on Inicio's load.** A page reads its title's trailers from the item it already has (its
  `LocalTrailerCount`, `RemoteTrailers` and `ProviderIds`) and, 0.6 s after it showed, TMDb's videos
  (`/3/movie/{id}/videos` or `/3/tv/{id}/videos`, Spanish, English and no language: one request), kept for the app's
  life (the newest 300 titles). The carousel and a card's menu ask only when Ver tráiler is pressed: Jellyfin's item
  (`GET /Items/{itemId}`), then TMDb's. A trailer's streams are resolved when it is asked for, or ahead once the focus
  has rested 0.45 s on its button, and kept 30 minutes.
- **YouTube's streams: NewPipe Extractor** (`youtube/YouTube.kt`), the library NewPipe itself is made of, chosen as the
  best maintained: v0.27.1 of 10 November 2026 (JitPack), GPL-3.0 (Vesper is sideloaded on one TV, never distributed;
  were it ever shared, its source would go with it), Java 17 like Vesper, Android-ready with the desugared library (its
  README asks for `desugar_jdk_libs_nio` below minSdk 33: added). It asks YouTube as its visionOS app does, which needs
  no poToken, and runs YouTube's own player code in Rhino for the `n` parameter. Its requests go through the app's OkHttp
  client, so the Guard sees each. Tried from the PC on 8 December 2026 on a public video: streams in 3.6 s (the first:
  YouTube's player code read once a process), 1080p H.264 and Opus chosen, and googlevideo answered the first bytes of
  both. yt-dlp (Python, plus a JavaScript runtime since 2025) and the Piped or Invidious servers (someone else's,
  often down) were the alternatives.
- **What plays** (`StreamPick`, tested): the picture up to 1080 lines and 60 frames a second, VP9 first where the device
  decodes it in hardware (the Streamer's MediaTek does; YouTube's VP9 has more detail than its H.264 at one size), else
  H.264, never AV1; the sound in Spanish where YouTube has a Spanish dub of the video, else the original, never the one
  that describes the picture, Opus before AAC. Picture and sound are separate streams merged in Media3
  (`MergingMediaSource`), their bytes asked as YouTube's apps ask googlevideo (`GoogleVideoSource`: a POST "x\0" with the
  request's number and the range as parameters, the visionOS app's agent, 4 MB a request).
- **The screen** (`TrailerScreen`, dark in every mode): while it loads, the title's backdrop dimmed, its logo,
  «Preparando el tráiler…» and the player's loading mark in the middle (large and light, its halo); then the video (the
  mark over it again after 400 ms of a wait, a seek or the network), and for 4 s after a key «TRÁILER · EN ESPAÑOL» (or EN INGLÉS, EN VESPER),
  the clock, the logo, the bar and its times, «OK pausa · ◀ ▶ 10 s · Atrás vuelve». OK pauses and plays, Left and Right
  step 10 s, Back goes back, and it closes by itself at its end. «No hay tráiler de «X»» or «No se ha podido abrir el
  tráiler» for 2.6 s where there is none or none could be had.
- **What it never does.** No display mode switched for a trailer (Media3's seamless-only: a 24p trailer plays at the
  screen's rate, with no HDMI resync before two minutes of picture); no report to Jellyfin or anyone (a trailer is no
  play of the title); no muted preview behind the carousel (not wanted now). Music that played stops for it (its audio
  focus). The background work waits while one plays (`Quiet.playing`).
- **The Guard.** YouTube's reads by POST go through, on YouTube's and YouTube Music's hosts alone: `/youtubei/v1/`
  `player`, `next`, `browse`, `search`, `visitor_id`, `guide` and `music/get_search_suggestions`; and googlevideo's
  `POST /videoplayback`. Nothing that writes to an account (a like, a playlist, a subscription, feedback, a setting), but
  for a song's Me gusta on YouTube Music's host since 9 December (below).
- **Checked:** `check_routes.py` (the local trailers' route, `BaseItemDto`'s `LocalTrailerCount`, `RemoteTrailers` and
  `ProviderIds`, TMDb's videos' fields), all present on the server's API 12.4.0 and in TMDb's document, and TMDb's live
  answer holding Spanish and English videos.
- **To see on the TV, in order.** A film whose page shows Ver tráiler at once (a Jellyfin link) and one where it comes a
  moment later (TMDb's); OK: how long to the first frame, the picture's sharpness (VP9 1080p), the sound through the
  soundbar, no HDMI resync; Left, Right, OK and Back; Back's focus on the button. The carousel's Ver tráiler, Right and
  Left around it. A card's menu's Ver tráiler, Back to the card. A title with no trailer anywhere: its line. A film whose
  only trailer is gone from YouTube: the next one plays. The log's lines (`youtube: streams in … ms`, `trailer: …`).
- **If YouTube changes things.** NewPipe Extractor's maintainers follow YouTube within days: a new version in
  `build.gradle.kts` is the fix. Until then the screen says the trailer could not be opened; nothing else in Vesper
  depends on it.
- **Shots** (`shots.py trailer ficha menu inicio`, docs/pc-shots.md): the cover as it loads with its mark, the controls
  over a painted frame; Ver tráiler at the end of a film's buttons, in a card's menu and beside Ver ficha on the
  carousel.

## YouTube Music: Música on the rail (phase 1, 8 December 2026: built, not yet seen on the TV)

The household has YouTube Music Premium and no music in Jellyfin, and chose to have it play inside Vesper (their option
"A"), knowing it goes through YouTube's internal API (InnerTube, as Metrolist and InnerTune do), not the official one,
that it may break whenever YouTube changes something, and that it goes against YouTube's terms (`music/`,
`ui/Musica.kt`, `ui/MusicaParts.kt`, `ui/Sonando.kt`; tested in `MusicTest`).

- **Música** opens from the rail, after En directo. No board draws it, so it is drawn as Vesper's other places: the
  focused cover's light behind (asked at 24 px and drawn large, which blurs it for nothing) under Mi lista's scrims,
  the hero telling the card that rests as Inicio's tells a title (before any card has the focus, the tab's first one: its
  cover whole, its kind, its name and its line, filling the band under the tabs), rows of square covers (240) with two
  lines under each, every mode. Only the rows round the focus are composed (the one above, fading, and two under it),
  each keeping its scroll, and every row's first ten covers come into Coil's memory one at a time once the rows are
  there: Para ti brings a dozen rows and more, and composing them all asked for every cover at once and drew them all on
  every move (the household found the walk along a row of mixes rough, 9 December 2026). A row's walk is Inicio's: the
  focused card at the gutter, the one it leaves fading out behind the rail. Its tabs change on OK: walking them keeps the
  page as it is and the focus never jumps into the content by itself (passing over them switched the whole page, three
  times along the bar). Its tabs:
  - **Para ti**: YouTube Music's own home (`browse FEmusic_home`, then two pages more), signed in the household's: its
    Selección rápida, Escuchar de nuevo, their mixes and suggestions. Signed out, YouTube Music's home for anyone in
    Spain.
  - **Biblioteca** (signed in): Tus listas (`FEmusic_liked_playlists`), Álbumes (`FEmusic_liked_albums`), Artistas
    (`FEmusic_library_corpus_track_artists`) and Canciones que te gustan (the `LM` list), asked at once.
  - **Buscar**: Buscar's keys (letters, digits and signs, space, delete, clear, and the TV's voice) and, half a second
    after the typing rests, four searches at once with YouTube Music's own filters: songs, albums, artists, lists; each
    kind a row at the right, kept by its words, as readable as Buscar's results: covers of 300 (a poster's area, artists
    round), the name at 20 px and its line at 19, the focused row coming to the column's top.
  - Iniciar sesión, or the round Cerrar sesión (asked first), beside them. What plays is on the clock's capsule, as on
    every screen (its Sonando ahora pill went).
  An album, a playlist or a mix opens its page: the cover, the name, who made it and its length, Reproducir, Aleatorio
  and the artist, its songs at the right (more as the list nears its end; OK plays the list from that song). An artist
  opens theirs: the banner as the page's light, Aleatorio and Mix, their rows (songs, albums, singles, videos...). Both
  keep the rail and the clock, as a title's page does (Left at their left edge opens the rail; Música there goes back to
  the tabs), and Down at a list's last song stays on it. A song on a card plays with its radio after it (`next` with
  `RDAMVM<id>`).
- **Sonando ahora** (dark in every mode, as the player): the cover (480) on the song's own light, its name, artist and
  album, the bar and its times, Anterior, Pausa, Siguiente and Detener; at the right the lyrics or what comes next (OK
  plays it). The play pill has one width for Pausa and Reproducir (both measured) and the row is never narrowed: with the
  song paused it grew and pressed Detener into a narrow capsule (the household's photo, 9 December 2026); nothing moves
  as it pauses. Synced lyrics follow the song, the line that plays lit and kept a third of the way down; plain ones go
  along with Up and Down; each line wraps at 1000, three lines at most, so the lit one (6 % larger, from its left) ends
  inside the panes (lines ran past the screen's right edge); whose they are at the foot. Back goes back where it was
  opened, and the music goes on. Every place's clock capsule carries "Sonando · <canción>" and its pause while something
  is queued (`ui/TopCapsule.kt`, below).
- **The account's own name.** YouTube Music writes it under rows and lists ("Vuelve a escucharlo" over it, "<lista> ·
  <nombre> · 29 canciones", "Creado para <nombre>"): on a family TV it only repeats itself. Música reads it once from
  the account menu (`account/account_menu`, a read the Guard lets through), keeps it sealed with the session, and its
  lines leave it out as they draw (`AccountWords`: a part that is the name goes, "Creado para ti"), Inicio's Seguir
  escuchando too. It is never written in the code, the tests or the docs: the tests use invented names.
- **Waits** (main's loading mark): where Para ti's and Biblioteca's rows come until they do, on an album's or an
  artist's page until it comes, in Buscar while it asks (a line instead where YouTube Music did not answer), and over
  Sonando ahora's cover while a song is fetched (large and light, as the player's).
- **Lyrics** (`MusicLyrics`): YouTube Music's own first, line by line in time where it has them (its Android app's
  answer, `ANDROID_MUSIC` 7.21.50, `timedLyricsModel`: LyricFind's, seen on 8 December 2026), else LRCLIB's synced lines
  by the song's name, artist, album and length (`lrclib.net/api/get`, then its search, nearest in length), else YouTube
  Music's plain text, else LRCLIB's. Kept for the app's life, 60 songs.
- **Playback** (`MusicService`, `MusicHub`, `SongStreams`): Media3's ExoPlayer in a MediaSessionService, so the music
  keeps playing while Vesper is browsed, Android keeps it alive and the remote's media keys reach it; the screens talk to
  it through a MediaController. Each song is resolved as it is opened (NewPipe Extractor's streams, the best sound:
  Opus about 160 kbit/s, or AAC; YouTube Music Premium's 256 kbit/s formats need a signed-in player and are not asked),
  its next one ahead, kept 4 hours; a radio grows as it nears its end. The sound goes out as the video player's does
  (HDMI to the soundbar). A video, a channel or a trailer stops it (each takes the audio focus, and MainActivity pauses
  it before their first frame); it does not come back by itself.
- **History.** A song that has played 5 s goes into the account's YouTube Music history, as its own apps send it: the
  song's player answer as the account's (YouTube's player code's signature timestamp from NewPipe), then its
  `videostatsPlaybackUrl` asked by GET with the play's own id (Metrolist's registerPlayback). Signed in only. Nothing else
  is ever written to the account but a song's Me gusta (Sonando ahora's thumb, below): no dislike, no playlist, no
  subscription (the Guard refuses them).
- **Read live from the PC** (8 December 2026, signed out, reads only, a throwaway test not kept): Para ti (3 rows, then
  2 more), the four searches (20 songs with their artists, album, length and explicit mark; 18 albums; 10 artists;
  lists), an album (its header and 15 songs), an artist (banner, Aleatorio and Mix, 8 rows), a radio's queue (50, then
  49 more), timed lyrics (41 lines, LyricFind's) and plain ones (45), LRCLIB's synced lines (65), a song's sound (Opus,
  142 kbit/s) and its history ping's address (with the signature timestamp), and a playlist of 800 songs going on 100 at
  a time: by its shelf's own token, as the page's own token brings its related lists (`MusicParse.listMore`).
- **For Inicio's Seguir escuchando** (the lead's row): `MusicRecent.kept(context)` (no request) or
  `MusicRecent.load(context)` (asks Para ti every half hour at most) give the household's recent albums, playlists and
  mixes, newest first: what Vesper played (kept on the device, 40) and then YouTube Music's own Escuchar de nuevo, one
  entry each, with what a card needs (`RecentMusic`: id, title, subtitle, artwork at 544, its playlist, its kind, when);
  `MusicRecent.play(context, item)` plays one from its start. "Is music playing now": `MusicHub.playing` and
  `MusicHub.current` (Compose state; the clock's capsule reads them). `MusicShelf` is all of it as main's `InicioShelf`
  (ui/InicioShelves.kt: the covers square and whole on the row's cards, `RowShape.COVER` at the posters' height with
  their name and line under them, as the household asked, "como son carátulas se verían mucho mejor"; cut to 16:9 only
  for the hero's light; OK plays, `active` while music plays), wired as the app starts: `InicioShelves.listening =
  MusicShelf`.

- **Shots** (`shots.py musica musica-album musica-artista sonando sonando-pausa inicio-escuchando capsula`): Para ti with
  its hero and tabs (walked: the page stays), a row walked, Mixes para ti along a long row frame by frame, Biblioteca
  signed out, Buscar's results for "mar", an album's songs, an artist's rows, Sonando ahora's synced lyrics (a long line
  playing), its queue and its paused pill, Inicio's Seguir escuchando, the clock's capsule over bright and dark pictures,
  in Oscuro and Claro (Sonando ahora dark in both). Invented songs, an invented account's name and painted covers;
  nothing reaches YouTube.

### Signing in (the household does it on the TV, never anyone else)

YouTube Music's library answers only a browser's session: its internal API has refused every OAuth token since
29 August 2025 (ytmusicapi's issue #813, its maintainer: "oauth doesn't even work anymore"), a TV's device code
("Ve a google.com/device") included, and a Google Cloud client of their own would not change that. So the sign-in is
Google's own page on the TV, as Metrolist does on phones (`MusicSignIn`):

1. Música › **Iniciar sesión** (the pill beside the tabs). Google's sign-in page opens over Música.
2. With the remote: OK on the address field opens the TV's keyboard; type the address (or say it), Siguiente; the same
   for the password. Google may ask to confirm on the phone ("¿Eres tú?"): confirm there.
3. Once the page reaches YouTube Music signed in, Vesper takes the session and closes the page by itself; Para ti and
   Biblioteca are then the household's. Back cancels at any step.

What it needs: nothing from them first (no Google Cloud client, no key); only Android System WebView on the TV, which
Google TV ships (without it the page says so). The session (Google's cookies, YouTube's visitor data and data sync id)
is kept only on the TV, encrypted with AES-GCM under a key Android's keystore keeps (it never leaves the device;
`allowBackup` is off), never logged, shown or sent anywhere but YouTube Music; the web view's own copy is wiped as the
sign-in ends. Cerrar sesión forgets the file and the key. Google's session lasts about two years unless the household
signs out elsewhere or changes the password; then Música says "YouTube Music ha cerrado la sesión: vuelve a iniciarla".

### What breaks when YouTube changes things

- **The streams** (songs and trailers alike): NewPipe Extractor's; a new release fixes them, usually within days
  (`build.gradle.kts`). Meanwhile a song that cannot be had is skipped, and a trailer says it could not be opened.
- **The pages** (`MusicParse`): read by the renderers' names wherever they sit, so a wrapper moved or added is no
  trouble; a renderer renamed leaves its rows out (Para ti, a search, an album) until `MusicParse` learns the new name
  from one answer. The search's filters are YouTube Music's own chips' (December 2026).
- **The client's version** (`InnerTube`'s WEB_REMIX 1.20260804.16.00, NewPipe's of November 2026): YouTube accepts old
  versions for a long time; a newer one is a line.
- **Timed lyrics** come from the Android app's client; if it stops answering, LRCLIB's synced ones stand in.
- **The sign-in**: if Google stops letting its page sign in inside a web view ("Este navegador o esta aplicación
  pueden no ser seguros"), the way left is a session copied from a browser (ytmusicapi's browser authentication), not
  built.

### To see on the TV, in order

1. Música from the rail, signed out: Para ti from YouTube Music, its hero filling the band under the tabs; Right and
   Left along the tabs change nothing until OK; a row of mixes walked along with the key held (smooth, its covers there
   as they come); a song's card plays (Sonando ahora opens), the sound on the soundbar, the time to the first sound; Back,
   and the music goes on while Inicio, a page and Ajustes are walked, the capsule's "Sonando · <canción>" on each.
2. The capsule: Up from Inicio's Ver ficha, from Música's tabs, from a film's buttons and from Juegos' reaches its mark
   (and from nowhere else: Up along Inicio's rows goes to the row above as before); OK opens Sonando ahora over the place
   and Back comes back to it; Right and OK pause without leaving, OK again plays; Down and Back go back to the page's top.
   Over the brightest carousel picks and backdrops, in Oscuro, Negro and Claro, the time and the weather read.
3. Sonando ahora paused: Reproducir in the pill Pausa had, Detener round; a song with long synced lyrics (they wrap,
   inside the screen), LRCLIB's credit under them.
4. A film from a page: the music stops before its first frame and does not come back by itself; the same for a
   trailer and a channel.
5. Iniciar sesión (the household, on the TV): the keyboard and the phone's check; the page closing by itself. Para ti
   becomes theirs (their mixes); Biblioteca's four rows; no line says the account's name (Vuelve a escucharlo, their
   lists, the year's recap "Creado para ti"), nor Inicio's Seguir escuchando, its covers square and whole.
6. An album and a playlist from Biblioteca: Reproducir, Aleatorio, a song from the middle; a long list's songs coming
   as it scrolls (Canciones que te gustan).
7. Buscar: typing and voice, the four rows at their new size; an artist's page, Aleatorio and Mix.
8. Sonando ahora: synced lyrics following the song (and LRCLIB's where YouTube Music has only plain text), plain ones
   with Up and Down, A continuación's OK; the remote's media keys; a radio going on past its first 50 songs.
9. The history: a song played 5 s shows in YouTube Music's history on the phone.
10. Cerrar sesión, and Música back to anyone's.
11. The log: `music:` lines say counts and kinds, never a song, a query, a cookie or the account's name.
12. Juegos with the phone's remote connected (Google TV's app): no pad on the capsule; the DualSense paired, its name
    and battery.

## The clock's glass capsule (9 December 2026: built, not yet seen on the TV)

The household: "el reloj y el tiempo a veces no se ven dependiendo del fondo; ¿qué te parece meterlo en un cristal?"
(approved). The time, the weather before it and what sits beside them on a screen (`ui/TopCapsule.kt`; `Clock` in
`ui/Inicio.kt` draws it, so every screen with a clock has it):

- **The glass.** One capsule of the look's glass (its tint, the lighter top, the light top edge and the rim), with a
  denser tint of its own (`Look.glassDense`): the board's Cristal says 56 to 80 % by how bright what lies under it is,
  and the capsule lies on any artwork, so it takes the top of it (Oscuro 78 %, Negro 80 %, Claro's white at 90 %).
  Nothing is blurred behind it: over video Android cannot, and over still artwork a blur would cost the Streamer each
  frame a backdrop fades. The shots' `capsula` shows it over a white sky, a busy picture and the dark in each mode.
- **What it holds.** While a song is queued (playing or paused), "Sonando · <canción>" with the bars (the accent while
  it plays, quiet while it waits) and a round pause beside it; Juegos' pad ("DualSense · 80 %"); the weather; the time.
  Sonando ahora's capsule holds the clock alone. The player and the trailer keep their own clocks over the video.
- **Its focus.** Up from a place's top reaches the mark, and only from the top: for the page's own focus search the
  capsule stands at the screen's top left corner (`FocusProperties.focusRect`), so anything of the page above the key
  is nearer and wins, and Left, Right and Down never enter it (`onEnter`); Juegos, En directo and the Guía, which move
  their focus by hand and take Up themselves, hand it over at their top (`CapsuleKeys.reach`). OK on the mark opens
  Sonando ahora over the place (`LocalNowPlaying`: MainActivity opens it as a layer of its own, Back coming back there;
  inside Música, Música's own). Right reaches the pause: OK pauses and plays again without leaving. Down and Back go
  back to the page's top, searched from its left edge at the gutter (Inicio's Ver ficha, Música's Para ti). While the
  capsule has the focus its keys come to it first (`Modifier.capsuleKeys()` at MainActivity's root and the shots'), so
  a page's own handlers (the rail on Left at its edge, Back leaving it) never take them.

## ¿Qué vemos?, Buscar's Top 10 and Plan de maratón (9 December 2026: built, not yet seen on the TV)

Two of the household's picks of 2 December, ported from Kodyfin (`agent/quevemos`), and Buscar with nothing typed.

- **¿Qué vemos?** (`ui/TopCapsule.kt`'s ask part, `ui/Inicio.kt`, `ui/Buscar.kt`). A pill with the spark sits first on
  Inicio's clock capsule while Gemini can answer (`BuscarAsk.available`: a key, and the day's titles to choose from).
  Up from Inicio's top reaches it, Right goes on to the capsule's music mark, Down and Back go back to Ver ficha. OK
  opens Buscar listening at once through Buscar's own mic (the TV's recogniser, `VoiceInput.aimed`, asked "¿Qué te
  apetece ver?" where it shows a prompt): what is heard is Buscar's request, and Para lo que pides answers it with
  Buscar's reasons, checked against what was sent before they show (`ai/Reasons.kt`, kept). Nothing heard takes
  Buscar away again, the focus back on the pill; with no recogniser Buscar stays, its keys there for the request
  typed. Shots `inicio-ia` (the pill focused, Right, Left and Down, music playing) and `inicio-ia-reloj` (Up and Down,
  the time alone).
- **Two lengths Buscar's requests read** (`ai/AskWish.kt`, `ai/AskPool.kt`, `ai/Reasons.kt`; `AskTest`): ¿Qué vemos?
  asks in Buscar's words, and "una peli larga" (a film of two hours or more, its runtime known) and a least ("de más de
  dos horas", "hora y media como mínimo", "una hora larga") chose nothing. Words of a length that ask for none stay out
  ("no muy larga", "a lo largo de", "un fin de semana largo"); the services' titles stay out wherever a length is set,
  as only the library's runtimes are known; a reason may call a title long only when it is a film sent for such a
  request.
- **Buscar with nothing typed** (Kodyfin's rule, spec: Borrar todo; `ui/Buscar.kt`'s `SearchTop`, `SearchTopTest`):
  Inicio's Top 10 de la semana fills the results instead of a void, Buscar just opened or after Borrar todo: Jellyfin's
  titles as Inicio last listed them, read from what Inicio keeps for the screensaver (`DreamStore` now keeps each
  title's poster too), with no request; only when Inicio kept none (its row hidden, or not listed yet) the day's
  ranking is asked once (`Server.topTitles`). Buscar's posters with the V and the watched tick, each one's place and
  year under it, the first backdrop (small, blurred by Jellyfin) the light behind them. The focus stays on the keys,
  Right reaches the row, OK opens a page, and a letter typed puts the results in its place. The shot `buscar`'s
  `top10`, in Oscuro and Claro.
- **Plan de maratón** (Kodyfin's `kodyfin.marathon`, spec: Plan de maratón; `marathon/Marathon.kt`, pure, with
  `MarathonTest`; `marathon/Marathons.kt`; `ui/Maraton.kt`). A series' page shows a round calendar between Ponme al día
  and the heart (the board's Serie, icon only like the marks beside it) while there is an episode to go on with and two
  unwatched, or while its plan runs (the calendar in the accent). Its focus reads the episodes from the one to go on
  with (`Server.planEpisodes`: `GET /Shows/{id}/Episodes` with `startItemId`, the user's data, no pictures, none only
  listed as missing) and what comes next (Próximamente's list for a followed series, else TMDb's `tv/{id}`, 5 s at
  most), so OK opens the goals at once in the glass dialog, each with its pace ("2 al día · unos 90 min"): the eve of
  the next season's premiere when TMDb dates one ("Estreno de la T3, el viernes 11"), spans from today (3, 7, 14, 21,
  30, 60 and 90 days, today included, up to the first an episode a day fills, none with a pace already offered nor over
  six hours a day) and Otra fecha; the line under the title says what is left ("Te quedan 14 episodios, unas 10,5 h"). A
  goal picked starts the plan, said at the page's top ("2 episodios al día, unos 90 min, hasta el jueves 10"). With the
  series' plan running, OK opens Tu maratón: where it stands ("Hoy llevas 1 de 2 · 12 por ver hasta el jueves 10"),
  Cambiar la fecha (the goals again, from the episode it began at) and Cancelar el plan. One plan at a time: a new one
  replaces another series' (the goals' note says so). Back closes, the focus back on the calendar; a Jellyfin that does
  not answer is said at the page's top.
- **Where it stands** is worked out each time from Jellyfin's episodes from the one it began at, the specials aside:
  those not watched are left, those watched today by when they were last played (in the device's zone) are done, and
  today's share is what was left this morning over the days left, today's included, rounded up. So it follows what is
  watched anywhere, and falling behind or going ahead changes the next days' share by itself.
- **While it runs**, Inicio's listing asks two things beside its rows, read only and only while a plan runs: the
  series' episodes from the plan's start and the card OK on the series plays (`Server.episodeToPlay`). The series comes
  first in Seguir viendo, its card added where the row lacks it (the row made when there was none), and a card taken
  off from its menu stays off (`ContinueHidden`); Inicio's notice says the day's share once a day ("Hoy te tocan 2 de
  «Orilla Norte»", "Hoy te toca uno de …"), not on the day the plan was made nor once the share is watched, after any
  other notice on show. **Its end:** every episode watched by its last day, Inicio says "Has terminado «Orilla Norte» a
  tiempo" and the plan goes; one past its last day, or whose first episode Jellyfin no longer has, goes silently. A plan
  made, moved or cancelled lists Inicio's rows again (`Marathons.version`).
- **Kept on the device only**: `marathon.json` in the app's files (the series, its name, the episode it began at, its
  last day, the premiere's season, the day made and the day the notice last spoke). Nothing of a plan goes to Jellyfin,
  Trakt or Gemini, and TMDb is asked only what Próximamente asks.
- **What differs from Kodyfin.** Otra fecha is a day in the glass dialog that Left and Right move (read before the
  dialog's own keys, `GlassDialog` untouched), from a week ahead, where Kodyfin's date dialog started, to a year ahead,
  its pace beside it: Vesper has no date input, and a remote types a date badly. The plan made is said by the page's
  notice, not a toast. The titles in the notices take Vesper's « ».
- **Checked on the PC**: `MarathonTest` (Kodyfin's `test_marathon.py` ported: the goals and their paces, the premiere's
  eve, the durations, the share as episodes are watched, the device's zone, the end, the file, Seguir viendo's lead);
  the shots `serie-maraton` (the calendar, the goals, Otra fecha moved, the plan made, Tu maratón after it),
  `serie-tu-maraton` (Tu maratón of a plan with an episode watched today, Cambiar la fecha, Back) and `inicio-maraton`
  (the day's line, the series first in Seguir viendo), in Oscuro and Claro, with invented episodes and an invented
  premiere (`ShotPlanReads`). That last shot found the line never showing (noting it as told emptied what Inicio's
  effect was keyed on before it showed it); fixed. No Gemini call was spent.
- **For the TV**: the pill on Inicio's capsule (Up from Ver ficha, Right to the music mark, Down back) and OK on it with
  the remote's mic, a request with a length ("una peli larga"); Buscar opened with nothing typed (the Top 10, its
  posters, the light behind); a series' calendar and its dialogs over real artwork, Otra fecha held down, a plan made
  and Seguir viendo with its series first after Back; the next morning's line, which needs a plan left overnight, and
  how long TMDb's premiere takes to come when the series is not followed.

## Claro's hero, the hero's title, libraries per place, faces, one size of card (9 December 2026: built, not yet seen on the TV)

What the household and the lead's QA found on the TV the night of 8 to 9 December, put right on the PC (`agent/claro`).

- **Claro's hero** (the user's photo: «el hero en el tema claro, fatal»). Inicio baked its hero's scrims once, as it
  loaded (`Baked.heroScrims` in `InicioScreen`'s load, keyed on the rows, the apps and the libraries, not the look), so Claro
  chosen in Ajustes later kept Oscuro's: a dark box on the light page, its hard edge at 804 across the next row's title,
  the logo tinted Claro's near black over it, "Serie" and the cards' captions dark grey on dark. Inicio now bakes the
  scrims of the look on show (`InicioContent`, a `produceState` keyed on the look, the load's serving until they come), as
  Directo, Juegos, Mi lista and Música already did. As InicioClaro draws it: the backdrop fades into Claro's ground under
  the light scrims, the text on it is Claro's own (`--text`, the logo black at .9), and what lies on art with its dark shade
  (a card's logo, bar, chips, the V) stays dark in every mode. The shots hand Inicio Oscuro's scrims in every mode, as the
  TV had them, and Claro draws its own. The other heroes (a title's page, Directo, Juegos, Mi lista, Música) were already
  baked for the look on show: looked at in Claro beside FichaClaro.
- **The hero tells the focused title, never the last one.** A title with no backdrop of its own kept the previous title's
  picture (`HeroBackdrop` returned on a null address; the TV's No salgas under a Christmas film). It now shows the title's
  own card picture washed (`Baked.wash`: 64 px, three box blurs, its colours a quarter of the way to grey, kept for 24
  titles, drawn at half over the ground: a white poster is a light grey in Oscuro, nearly the ground in Claro), or fades the
  last picture away; the same where the picture cannot be had. Each picture's alpha is read by what it is at that moment
  (the next, the last, or one on its way out): the shots caught a frame of neither picture as the next came, the layer of
  the node still holding the last picture drawn at the next one's alpha before the page was composed again. Back on Inicio
  from a page or a place, the hero tells the card the focus comes back to at once, never the one it last rested on (the TV
  showed NCIS Origins' logo, facts and plot over The Last Anniversary after coming back; no path that keeps a stale title
  once the focus rests was found in the code, and the PC's walk follows every card). The rest (350 ms) and the crossfade
  stay. Shots: `inicioHeroe` walks Elegidas para ti frame by frame (a backdrop, the wash of a title without one, the next,
  back), each settling on its own logo, facts and plot; the test data gained a bright midday sky (the first pick's
  backdrop) and a nearly white poster (`Pictures`' bright seeds, a hundred of their own from 90 000).
- **Estrenos cine** gets its tile and its row while its switch is on (Kodyfin's spec gave it neither; the switch decides now).
- **Libraries per place** (Kodyfin's Bibliotecas en Películas, en Series, en Anime, en Documentales; Kodyfin's spec, Rail):
  Ajustes › Inicio lists, under Bibliotecas de Jellyfin, each place's libraries with a switch, every one on until taken out:
  Películas the libraries of films, Series those of series, Anime and Documentales every one (they gather films and series
  by a library's name and by genre). A library switched off above is in none of them. Taken out of a place, its titles leave
  that grid at once (`LibraryPrefs.placesVersion`, which the grids read and Inicio does not): the grid asks each library it
  still draws on (`Libraries.forPlace`; Anime's and Documentales' genre in each too), so a film another library has shows
  from that copy. It still opens from its tile in Bibliotecas. Tested in `LibrariesTest`; drawn in `ajustes-inicio`. The
  shots of Ajustes had all been blank since Mediaset Infinity joined Mis servicios with no TMDb provider: the harness's
  `Device` took each service's first provider, threw, and Ajustes was never composed (no test failed).
- **The Guía's pill of now** covered the ruler's first time but for "0:" (the board drew it half over 22:00). A ruler's
  time now fades as the pill comes within 12 px of it, gone before it is touched, and comes back as the pill moves on.
  Drawn at two and a half minutes past a half hour (`guia-media`).
- **Faces** (the user: «las caras se siguen recortando»). A third of the way down each portrait suited few of TMDb's. Each
  photo's face is now found with Android's own `android.media.FaceDetector` (no new library) as Coil decodes the picture
  (`FaceSquare`, a transformation, off the main thread), the answer kept by the picture's address (`FaceFinder`, 512
  of them): the circle is centred on the face and sized to the whole head, 2.2 eye distances over the eyes to 2.6 under
  them, at least half the picture's width, as far as the picture reaches (`FaceFrame`). Of several faces, the largest.
  With none (or a detector that cannot run) the picture's upper part as before. Everywhere `PersonPhoto` is: Reparto,
  Buscar, someone's page, the player's panels. The photos are asked larger (320, someone's page 400) for the cut. The
  geometry is tested with invented portraits (`FacesTest`: faces high, low, small, large, near an edge, two, none). The
  shots now run a request's transformations as Coil does (they painted every picture straight into the view, so no photo
  was ever cut there, only cropped about its middle), and stand in, for Robolectric's missing detector, where each painted
  portrait has its face (`FaceFinder.standIn`, `Pictures.face`). Whether the detector finds TMDb's faces is the TV's to say.
- **An episode always has a picture** (the lead on the TV: Le Rouge et le Noir's first two episodes, which have no still,
  drew empty plates beside the next ones' stills). An episode's card takes its own still, else a backdrop of its own or its
  series', else its series' thumb, else its series' poster (`episodePicture`, `EpisodePictureTest`): the series' page, the
  player's Episodios, the next episode's card and the filler skip read episodes through it, and their requests now ask for
  the series' backdrop and thumb too (Jellyfin sends ParentBackdrop and ParentThumb only for the image types asked; the
  series' poster comes with every episode). Seguir viendo's episodes keep the series' backdrop first, as their logo goes
  over it, and take the series' poster last.
- **One size of card** (the user: «los tamaños de los pósters y demás deberían ir estandarizados en toda la app», «las
  fichas son pequeñas para la tele», Mi lista's «pequeñas de ver»). `ui/look/Cards.kt` holds the one table: each shape's
  size, corners, gap and how far a row's title stands over its cards so a focused card at full lift (8 % and 8 px up)
  clears it (`CardsTest`); under any card a name at 20 px and lines at 19 (`Styles.cardName`, `cardLine`; Reparto's part
  was 18, the episodes' names 21, Seguir escuchando's names 19).

  | Shape | Size | Gap | Title to cards | Where |
  |---|---|---|---|---|
  | `POSTER` | 240 x 360 | 24 | 62 | Inicio's poster rows and Top 10, the grids and their free block, Buscar, Mi lista (was 200 x 300), a person's Para ver (200 x 300) and También en su carrera (128 x 192), Más como esta |
  | `LAND` | 352 x 198 | 32 | 58 | Seguir viendo and Inicio's landscape rows, a series' episodes, La saga (its cards 50 under its title, now 58), Directo's channels (50, now 58), the end panel, Juegos' saved moments |
  | `TILE` | 320 x 180 | 28 | 58 | Inicio's apps, Bibliotecas, Explorar por género |
  | `SQUARE` | 240 x 240 | 24 | 60 | covers: Juegos' games (was 220) |
  | `COVER` | 360 x 360 | 24 | 62 | Inicio's Seguir escuchando (YouTube Music's covers, square and whole at the posters' height) |
  | `PERSON` | 180 round | 40 | 58 | Reparto (was 150), Buscar's people |
  | `APP_SMALL` | 176 x 99 | 20 | 58 | Ajustes › Aplicaciones' grid of every app |

  Música's own shapes (`MUSIC`, `MUSIC_ARTIST`, `MUSIC_SEARCH`, `MUSIC_SEARCH_ARTIST`) stay in the table as they were
  (another agent's screens); `MUSIC` is `SQUARE`'s size, for Música to take. The card's menu has no picture of its own (a
  glass list), and Directo shows no posters: nothing to change there. A grid keeps six posters across, beside the letters
  too (Rejilla). Someone's page now moves as Mi lista's does: with the focus in También en su carrera its line comes up to
  Para ver's place, Para ver fading away (Up goes back to it).
- **Rows' lines clear of a lifted card** (the user: «las fichas se solapan con las filas de información»). On someone's
  page Para ver's line (its name, the count and the pill of the focused title) sat 56 px over the posters, and a focused
  poster at full lift rose 22 into it; the pill, in the same line, now takes only what the name and the count leave, cut short
  there, and the posters stand 75 under the line: the line's 44, a poster's lift and 8 px clear. La saga's and Directo's
  cards went from 50 to 58 under their titles, Reparto's photos from 52 to 58.

**To see on the TV, in order:**

1. Ajustes › Pantalla y aspecto › Claro, then Inicio: the hero as InicioClaro, its backdrop fading into the light ground,
   no box and no edge across the rows; the logo dark, the facts and captions readable; Oscuro and Negro as before.
2. A title's page, Directo, Juegos and Música in Claro beside their boards.
3. A walk along a row with a title without a backdrop (No salgas): its card's picture washed in, never the last one, and
   no flash of the bare ground between; back on Inicio from a page, the hero on the card the focus comes back to.
4. Estrenos cine's tile and row on Inicio with its switch on, gone with it off.
5. Ajustes › Inicio › Bibliotecas en Películas: one library off, then Películas' grid without its titles (a film another
   library has stays); on again, back. Its tile in Bibliotecas still opens it.
6. The Guía just after a half hour: the ruler's first time gives way to the pill.
7. Reparto on Le Rouge et le Noir's page and someone's page: the faces whole in their circles (the log keeps no count of
   faces found: look at them).
8. Le Rouge et le Noir's episodes: its first two (no stills) with the series' picture, in the page's row, the player's
   Episodios and the next episode's card.
9. Someone's page, Mi lista, Juegos and a title's rows at the new sizes: four to six cards in view, nothing over a row's
   line, Down to También en su carrera and Up back to Para ver.
10. The fluidity walk (`tvspike.py fluidity`) on Inicio and someone's page: bigger posters are more pixels to draw.

## The watched mark on every card (9 December 2026: built, not yet seen on the TV)

The lead's QA, finding 28 (the user: «Faltan los símbolos de visto en muchas partes… en Mi lista hay contenido que he visto
que no sale como visto»). Put right on the PC (`agent/vistos`).

What was wrong, place by place:

- **No mark at all.** Mi lista's posters drew the V (or a service's logo) and a begun film's bar, never the tick; Inicio's
  poster rows (Películas nuevas, each library's row, Próximamente, Top 10) and a title's Más como esta (Inicio's
  `MediaRow`) drew none either. That was most of what the household missed.
- **Jellyfin's mark alone.** Buscar's results and the end panel's cards and line read the listing's mark only: a mark set
  from a card's menu or a page's button (`Marked`) did not show there until the next listing.
- **A film in several libraries.** Jellyfin says watched only of the copy played. Vesper marks the others after its own
  plays (`Server.watchedEverywhere`) and, since 9 December, daily for everything as Kodyfin did (`DailyKeeper.markCopies`),
  but a play on the phone's Jellyfin app marks one copy until the day's sweep. A list holds one copy, the first it met (`OneEach`; Mi lista the copy saved, a saga's and someone's titles
  the daily index's first), so a film watched in its other copy showed unwatched there while its page said Vista
  (`Copies.marks`, any copy). The grids had it only when both copies were in the same listing (`Shelves.merge`).
- **A mark set here on one copy.** `Marked` went by the id pressed: another copy's card in another list kept the old
  look until its listing came again.
- **A series in two libraries.** The grids' merge called it watched when its other copy was, while its page, which counts
  its own episodes, said not.
- **User data was never missing**: every list's request has it (`enableUserData`, or Jellyfin's default, true), so no
  request changed.

What changed:

- **One rule** (`ui/Seen.kt`, `Seen.of`): a mark set on this device first, else Jellyfin's; a film's when any of its
  copies is watched; a series' by its own item (every episode played), as its page. Every card reads it: Inicio's posters
  and Top 10, Más como esta, La saga, Mi lista, the grids (Sin ver too), Buscar, someone's page, the end panel's cards and
  their line, and a card's menu (Marcar como vista or como no vista).
- **The films watched in any copy** are heard in the background: which copies of the films in several libraries (the
  daily index's groups, `ServerIndex.filmGroups`) Jellyfin counts watched (`GET /Items` by `ids`, a hundred a request,
  `isPlayed`: only those come back, with their user data and no picture or field), spread to every copy of each
  (`Copies.watchedCopies`), kept 10 minutes as `Freshness` keeps the new episodes and asked again after playback;
  Inicio, Mi lista, the grids and Buscar ask for it. A mark set on another device (Jellyfin's phone app) shows within
  those 10 minutes: the household's choice of 9 December 2026, no sooner. Nothing is asked before the first index, nor when no film is in
  two libraries: a listing's own mark is then its page's.
- **A mark set here goes on every copy** at once, comes back together when Jellyfin refuses it, and is forgotten for all
  of them as one plays (`Marked` through `Seen.copiesOf`), as the server's write already went to every copy.
- **The tick** is Ficha's `seenMark` everywhere (32 px, the .66 disc and its rim, on art in every mode): top left on a
  poster with no V (Inicio's rows and Más como esta, as PeliculaFilas' board; the grids), top right beside the V (Mi lista,
  Buscar, someone's page, as Buscar's and Persona's boards), top left on a landscape card where its V goes (La saga, the
  end panel). A film watched shows its tick, not a bar (Mi lista now as the grids).
- **The grids' merge**: a film watched in either version is watched; a series keeps its own copy's mark.
- **The player's Episodios** take a mark set on the series' page, as the page's own episodes do.
- Seguir viendo still shows no mark (spec), and the suggestion rows still leave out what was marked watched here, now
  in every copy; the daily pass already leaves out a film watched in any copy (it keys what was watched by name and
  year).

**To see on the TV, in order:**

1. Mi lista: a film watched (its tick top right, by the V) and a series watched to its last episode.
2. A film in two libraries (a 4K copy beside the HD one, or Novedades beside Películas) watched in one copy only, saved in
   Mi lista as the other: the tick in Mi lista, Películas' grid, Buscar, someone's page, its saga and Más como esta, and its
   page says Vista. Sin ver leaves it out.
3. Marcar como vista from a card's menu on such a film: the tick at once in the other places; Marcar como no vista takes it
   off everywhere (the dry run first, as for every write).
4. Películas nuevas and a library's row with watched titles: the tick top left. Próximamente's series the household is
   up to date on now carry it too (Jellyfin's every episode played): say whether that row should go without.
5. The log after Inicio loads: `seen: N copies of films watched, M copies in several libraries, in X ms`.

## Trakt (9 December 2026: built, not yet seen on the TV)

Kodyfin's Trakt, ported to Vesper (`trakt/`, from Kodyfin's `trakt.py`, `traktsync.py`, `traktimport.py`, `traktlogin.py`
and `traktservice.py`), approved by the household on 9 December 2026. Nothing has reached Trakt from the PC: the tests
answer with made-up replies, the shots stand in an invented account and code, and `check_routes.py` reads Trakt's API
document alone.

**The account** (`TraktApi.kt`, `TraktSession.kt`, `TraktStore.kt`, `Trakt.kt`).

- Ajustes › Trakt › Conectar Trakt asks Trakt for a device code and shows it, with Trakt's address, in Vesper's own
  dialog; the household types it on the phone or the computer (Vesper never asks for a password). Vesper polls at
  Trakt's interval, a second slower after each 429, for the code's ten minutes at most; Cancelar or Back stop it.
- The household's Trakt app takes its Client ID alone, no secret: `.env`'s `TRAKT_CLIENT_ID`, which `tvspike.py config`
  writes as `"trakt"` with the rest of the config (never printed or logged). Without it Ajustes says Sin Client ID.
- The token lasts 7 days and is renewed 2 days before its end with its single-use refresh token, written back at once;
  a token Trakt turns down is renewed once and the request asked again; a renewal Trakt refuses (invalid_grant) loses
  the account: Ajustes says Conectar de nuevo, and nothing more goes until then.
- One request at a time; writes a second apart; after a failure Trakt is left alone (Retry-After's seconds, else 30 s
  doubling to 30 minutes, with jitter). The log keeps a failure's status, X-Ratelimit and Retry-After, never a token,
  a name or a title.
- Desconectar asks first (Cancelar focused), revokes the token and deletes everything Vesper kept of the account
  (`files/trakt/`: the token, the ledger, Trakt's lists, what waited in the outbox, the switch). What is on Trakt stays.

**What goes to Trakt while an account is connected** (the switch below aside):

- **Scrobbles** (`TraktLive.kt`, `Scrobble`). Only what plays from Jellyfin through a title's page: the playback
  reports' queue hands each report over as it goes, so live TV, music, games, trailers and the bench's local files never
  scrobble. Start once the title is known and plays, pause, start again after a pause or a seek, stop with the progress
  (Trakt counts a play past 80 %; nothing is sent under 1 %). The title is Jellyfin's (its ids; an episode by its own
  ids, else by its show's ids and numbers in a series numbered as it aired); one Trakt could not know surely is not
  scrobbled. A stop past 80 % that cannot reach Trakt waits and goes to the history later; one Trakt counted goes in
  the ledger, so the catch-up never sends it again.
- **Ratings**: once Jellyfin has Valorar's or the end panel's thumb, No me gusta, Me gusta and Me encanta go as 3, 7 and
  10 out of 10. Taken back, Trakt's rating goes only when Vesper gave it and Trakt still holds that one.
- **Ya la he visto** on a card of the household's services (its menu, Mi lista's too): never suggested again (put
  aside at once, as No me interesa) and, with an account, to Trakt's history: a film, or a whole series by its show. A
  line says Marcada como vista en Trakt.
- Ratings and Ya la he visto wait in an outbox (`files/trakt/outbox/`) while something plays or Trakt cannot be
  reached; Desconectar or a lost account empties it.

**The look** (`TraktKeeper.kt`): 75 s after Vesper comes to the front, then every 3 hours (at once after a sign-in or the
switch turned on), each request after a pause and only while nobody presses a key and nothing plays. Trakt's
last_activities first; its watched lists (films, shows, and episodes by their own ids, in pages) and its ratings only
when they moved. The films and series Trakt has watched, by TMDb id (`files/trakt/titles.json`), join PutAside's skip
set: every row of suggestions, a person's Para ver and Próximamente leave them out, as they leave out No me interesa
(Seguir viendo is untouched).

**Sincronizar lo visto con Trakt**, both ways, off until the household turns it on:

- **Trakt to Jellyfin** (`TraktImport.kt`). The first import reads Trakt's whole history of episodes; later ones what
  moved since its snapshot, a hundred look-ups at most each time. Films by their TMDb id through the daily index: every
  copy not yet watched is marked at Trakt's date (POST `/UserPlayedItems/{itemId}?datePlayed=`, the one query the Guard
  allows there), a copy whose ids contradict Trakt's left alone. Episodes by their own ids, in every series that shares
  the show's ids; by season and number only in a series in its aired order where every episode matched by ids sits at
  the same numbers (specials never, absolute anime by ids alone); a double episode only with both halves watched.
  Nothing is ever unmarked. What the server lacks waits (the latest 1000 plays), looked at again when its series' newest
  arrival moves. Each mark goes in the ledger: it never goes back to Trakt. Pages and Inicio show the marks when the
  import ends (`VesperApp.changed`).
- **Jellyfin to Trakt** (the catch-up). Jellyfin's played films and episodes since the last catch-up (everything the
  first time; another server or user starts again), one play per title at its newest date however many copies the
  server keeps, episodes by their own ids only (Kodyfin's first-sync plan of 29 November would otherwise have sent
  about 1,500 plays Trakt had), and only those neither the ledger nor Trakt's own lists have within 2 hours, 50 a
  request.

**The dry run** (`DryRun`): the Guard answers every write to the account (scrobbles, history, ratings, the revoke) with a
204, unsent and logged, as it answers Jellyfin's writes; the sign-in's own requests go, as they change nothing on the
account. Nothing of a dry run is kept: the import plans and logs what it would mark, the catch-up's batches stop at the
Guard and its counts go to the log, and no ledger, rating, waiting play or snapshot is written.

**For the computer**: `content call --uri content://com.vesper.tv.dev --method trakt` gives yes or no and counts (app,
connected, lost, sync, outbox, watched, titles, ratings, ledger, waiting, rated, caught_up, imported,
waiting_for_server), never a name, an id or a token; `--arg look` asks for the look at once. `status` says whether an
account is connected.

**Checked on the PC**: the unit tests (TraktApiTest, TraktSessionTest, TraktStoreTest, TraktSyncTest, TraktImportTest,
TraktGuardTest, and MarksTest's play at its date: 34 new tests, every one against made-up answers); `check_routes.py`
(Trakt's routes, hosts and fields against developer.trakt.tv's `openapi.json`, nothing sent to Trakt; the new Jellyfin
reads and `datePlayed` against the server's document); the shots `ajustesTrakt`, `ajustesTraktConectar` and `ajustes` in
Oscuro and Claro.

**To see on the TV, in order** (the household's OK first; the dry run on until step 7):

1. `tvspike.py config` with `.env`'s `TRAKT_CLIENT_ID`, then the install. `--method trakt`: app true, connected false.
2. The dry run on (`--method dryrun --arg on`). Ajustes › Trakt: Conectar Trakt. The household signs in: the code and
   trakt.tv/activate in the dialog, typed on their phone; the dialog says Trakt conectado and goes; Ajustes shows the
   account's name and Sincronizar off.
3. A Jellyfin film from its page for a few minutes: pause, play, a seek, Back. Logcat: `trakt: start of a film at N %:
   dry run, not sent`, then pause and stop; an episode the same. Live TV, music and a trailer: no `trakt:` line.
4. Valorar Me gusta and taken back, and Ya la he visto on a service's card: `trakt: a rating of a film: 7 (dry run, not
   sent)`, `trakt: Ya la he visto of a film: in the history (dry run, not sent)`; the card leaves the rows.
5. `--method trakt --arg look`: `trakt: watched lists read, …` and `trakt: ratings read, …`; the counts' titles above 0.
   Inicio's suggestion rows leave out what Trakt watched.
6. Sincronizar lo visto con Trakt on, still in the dry run: `trakt: import (dry run, nothing marked), …` and
   `trakt: catch-up, … (dry run, not sent)`. These counts are the first sync's plan both ways: show them to the user.
7. With the user's OK, the dry run off: the first real sync (`imported` and `caught_up` true), then a film played to its
   end scrobbles for real (`ledger` grows).
8. Desconectar, only if the user wants it: the counts go back to nothing, and Trakt's connected apps no longer list Vesper.

**Decided by the household (9 December 2026), all as built**:

- Ya la he visto on a series marks every episode of it watched on Trakt (a show without seasons, as Trakt documents
  it), as Kodyfin did.
- Marcar como vista (Vesper's, or another Jellyfin app's) counts for the catch-up as a play at that moment, as in Kodyfin:
  Trakt then shows a play of that day.
- Scrobbles, ratings and Ya la he visto go whenever an account is connected; only the import and the catch-up wait for
  the switch (as in Kodyfin).

## Plots in Spanish (9 December 2026: built, not yet seen on the TV)

354 of the library's 19,384 titles read their plot in English: Jellyfin read them before TMDb had one in Spanish, most of
them new, so Inicio's (`PlotLanguage.looksEnglish`). Vesper draws a Spanish plot over them wherever a title shows
(`jellyfin/SpanishPlots.kt`), found in this order:

- **TMDb, Spain's Spanish, then Latin America's** (`Tmdb.LATIN`), which TMDb has for many a title Spain's lacks
  (Lobezno y los X-Men's episodes). Films and series by their TMDb id; an episode from its season's page (one request a
  season a day), taken only where TMDb's episode of that number aired within a day of Jellyfin's, as numberings differ
  (anime). A row's titles go in a queue, a request a quarter of a second apart, and read in Spanish the next time they
  are made (Inicio's hero at once); a page asks at once and waits a moment.
- **Gemini's translation of the English plot** where TMDb has neither or cannot be asked (no TMDb id, an episode whose
  numbers it does not share): the household's choice of 9 December 2026 (`ai/PlotTranslation.kt`), with a Gemini key.
  - **What goes to Google**: the English plots alone, numbered p1, p2…: no title, no id, nothing else.
  - **How often**: 20 plots a request, gathered for 20 s as rows are made; 10 requests a day at most, each once nobody
    presses a key and nothing plays, in its turn among the recaps' (one Gemini request at a time). A refused key or the
    day's quota spent stops them for the day; a failed request pauses them 10 minutes.
  - **The model**: Flash (`gemini-3.8-flash`, thinking LOW) at 0.4, not Vesper's Flash-Lite: on four invented plots,
    Flash-Lite twice dropped the verb where an idiom stood («dos invitados inesperados patas arriba la velada»), with
    the prompt made stricter too; Flash wrote «pondrán la velada patas arriba». Its rules: the whole text, sentence by
    sentence; natural Spain's Spanish, every sentence with its verb; idioms by their sense; names and titles as they
    are; numbers written as digits stay digits and in words stay words, centuries in Roman numerals (before that rule
    Flash wrote «4 ingenieros» and «2 invitados», which the check drops); reread before answering.
  - **The check** before a translation shows (`PlotTranslation.check`): Spanish, 0.7 to 1.9 times the plot's length (a
    summary or an addition falls outside), no number the plot lacks (a decade's two digits allowed: «los años 50»), and no
    note, label or another plot's key of the model's. One that fails leaves the plot in English, asked again a week later.
  - **Kept** on the device with TMDb's (`spanish-plots.json`): which plots Gemini translated, and the day's count of
    requests, so a restart asks nothing again.
- A plot TMDb had none for is asked of TMDb again after a week, and goes to Gemini meanwhile.

The tries: four live requests on 9 December 2026, invented plots only (the scratchpad's `gemini_try.py`): two of
Flash-Lite, two of Flash. `PlotTranslationTest` holds Flash's last answer, the check's cases and the request's shape;
`SpanishPlotsTest` the file. The log says `plots: N in Spanish kept (M translated by Gemini)` as Vesper starts and
`plots: Gemini translated k of n (request i today)` after each request.

**To see on the TV, in order:**

1. Inicio with the key: the log's `plots: Gemini translated` lines, at most ten a day, none while a video plays.
2. Titles new this month whose plot was English (Inicio's rows, a page): read their Spanish on the hero and the page,
   and say what sounds off.
3. A translated plot says nothing of being one: say whether it should (a small «Traducida» by the plot, say).

## The Sonos soundbar: Modo noche and Mejora de diálogos (9 December 2026: built, not yet seen on the TV)

Kodyfin's soundbar (`kodyfin.sonos` and service.kodyfin's `sonosservice.py`; Kodyfin's spec: Player additions), ported to
Vesper (`sonos/`): Modo noche (Sonos's NightMode) and Mejora de diálogos (DialogLevel, Sonos's speech enhancement: the
household's "voz clara") on the household's Sonos soundbar, switched by hand and by the night's hours. Nothing has reached a speaker from the
PC: the tests answer as invented players, shaped on the answers Sonos documents, the shots stand a soundbar in, and the
emulator was never started.

**The speaker** (`Sonos.kt`, `Ssdp.kt`, `SonosLink.kt`):

- 20 s after Vesper comes to the front, the speaker kept (`files/soundbar.json`) is read again; with none, or one that
  does not answer, a search: an SSDP M-SEARCH for Sonos's ZonePlayer, sent twice to 239.255.255.250:1900 on the
  network Android uses and its answers read for 2 s, then each player's description (GET `/xml/device_description.xml`)
  and a GetEQ NightMode. The first that reads it is the soundbar, the one kept first (a Sonos player that is no soundbar
  answers UPnP error 402). While none answers, another search every 15 minutes once nobody presses a key and nothing
  plays; at once when the speaker stops answering. Ajustes › Sonido's first row searches on OK.
- Only an address of a private network (10/8, 172.16/12, 192.168/16) on port 1400 is ever asked, and only one a search's
  answer came from.
- Kept: the speaker (its address, its UDN, its model for the screen), each switch's last value, the automatic switches
  and their memory, the night's start. The log says "a speaker", states and counts alone: never its address, name,
  room, model or id.

**The switches**:

- Ajustes › Sonido, a new section between Salvapantallas and Juegos: Barra de sonido (its model, and En tu red, No
  responde, Ninguna en tu red or Buscando en tu red…; OK searches again), Modo noche, Mejora de diálogos; then Por la
  noche: Modo noche automático and Mejora de diálogos automática (both off) and Horario de noche (from 22:00, 23:00,
  0:00 or 1:00 until 7:00; 23:00 by default).
- The player's Audio y subtítulos: Barra de sonido · its model under the audio tracks, with Modo noche and Mejora de
  diálogos, while a soundbar is known and answered as the panel opened (decided as it opens, so rows never come or go
  under the focus); live TV's panel too.
- A flip shows at once and the speaker follows, one request at a time; one the speaker does not take shows its own value
  again, and its row says La barra no respondió: sigue como estaba (Es una prueba: no se ha enviado under the dry run).
  Ajustes and the panel read both values as they open.
- For the quick panel's row (not built here): `VesperApp.of(context).soundbar`'s `state`, a StateFlow of SoundbarState
  (presence UNKNOWN, NONE or FOUND; answers; model; night and speech, null while never read; nightAuto, speechAuto,
  from, nightNow; turnedOn, pending, refused; `known`, `value(eq)`, `scheduled(eq)`), `suspend set(eq, on)` (true once
  the speaker took it), `flip(eq)`, `suspend refresh()` as the panel opens, `lookNow()`; `Eq.NIGHT` and `Eq.SPEECH`;
  the strings `sound_night`, `sound_speech` and `player_soundbar`.

**The night's hours** (`Nights.kt`, Kodyfin's `sonos.Nights`, now one for each switch): a play of a Jellyfin title (the
playback reports' Start: a film or an episode from its page; never live TV, a trailer, YouTube, music or a game)
starting in the night's hours reads each switch whose automatic switch is on, and turns it on when it is off. A minute
after the play ends Vesper turns it off again (a play starting meanwhile keeps it on), at once as Vesper leaves the front
(the TV sleeps, another app comes in front, the screensaver starts: `Soundbar.left`), or as the next play starts by day,
or a minute after Vesper starts again should it have ended with one on. What the household sets stays theirs, as in
Kodyfin:

- a switch already on as the play starts is never put back;
- one the night turned on and the household turned off in Sonos's app, found off as the next play starts or by the put
  back, stays off until 7:00;
- one flipped in Vesper is theirs from then on (turned off at night, it stays off until 7:00);
- a put back the speaker does not take is tried again ten minutes later.

**The Guard** (`jellyfin/Guard.kt`): the soundbar's client asks a speaker by a name of its own, `a-b-c-d.soundbar.invalid`
(RFC 6761's `.invalid`, which no DNS answers), that it turns into the private address itself (`SpeakerDns`), with no
proxy, timeouts of 1.5 s a request and 4 s a call, no redirects and no retries. For those names the Guard allows port
1400 with no query alone, and only the GET of the description or a POST to RenderingControl's control path
(`/MediaRenderer/RenderingControl/Control`) whose SOAPACTION and envelope agree: GetEQ or SetEQ, InstanceID 0,
NightMode or DialogLevel, DesiredValue 0 or 1 (none for GetEQ). A private address on port 1400 by any other name is
refused. The network security config allows cleartext to `soundbar.invalid`'s names alone (Sonos's local API is plain
HTTP); everything else keeps Android's defaults. The search is UDP and goes past OkHttp and the Guard: the M-SEARCH's
few lines to the multicast group on port 1900, nothing else.

**The dry run** (`DryRun`): the Guard answers a speaker's SetEQ with a 204, unsent and logged (`dry run: not sent a
speaker's SetEQ NightMode 1`), while GetEQ and the description go; the switch shows the speaker's value again and its
row says it was a test. The night's memory goes on as if it had been set, so a check walks the whole schedule (as
Kodyfin's did); a switch it "turned on" and found off is the night's own, held for no one.

**For the computer**: `content call --uri content://com.vesper.tv.dev --method sonos` gives states and counts (speaker
unknown, none or found; looking, answers, night, speech, night_auto, speech_auto, from, night_now, turned_on, held,
clock_moved, dryrun), never the speaker's address, name, model or id. `--arg look` searches now, `--arg read` reads both
values, `--arg hour=23` moves the schedule's clock to that hour (in memory, for a check), and `--arg hour=off` gives it
the device's again and lets go of what a switch turned off at night held.

**Checked on the PC**: the unit tests (SonosTest, SoundbarNightsTest, SoundbarTest, SoundbarGuardTest: 35 new, every
speaker invented); the shots `ajustesSonido`, `ajustesSonidoNinguna`, `ajustesSonidoBuscando`, `ajustesSonidoRechazo`,
`osdBarra` and `ajustes` in Oscuro, Negro and Claro.

**To see on the TV, in order** (logcat's tag Vesper; a SetEQ changes the household's sound: the user's OK before step 5):

1. The speaker found: the install, Vesper in front, the soundbar on. 20 s later: `soundbar: looking for a speaker on the
   network`, then `soundbar: a speaker reads NightMode (N Sonos players answered)` and `soundbar: read: night off,
   speech off` (as Sonos's app has them). `--method sonos`: speaker found, answers true. `soundbar: no Sonos player
   answered the search` means no answer reached Vesper (Android's multicast filter: a MulticastLock is the next try);
   `soundbar: none of N Sonos players reads NightMode (M described)`, that the description or GetEQ did not pass.
2. Its EQ read: Ajustes › Sonido shows Barra de sonido with the model and En tu red, and Modo noche and Mejora de diálogos
   as Sonos's app shows them; opening the section logs `soundbar: read: night …, speech …` again. The player's Audio y
   subtítulos shows Barra de sonido under the audio tracks.
3. A SetEQ logged by the dry run: `--method dryrun --arg on`, then Modo noche flipped in Ajustes: `dry run: not sent a
   speaker's SetEQ NightMode 1` and `soundbar: SetEQ NightMode 1 kept by the dry run (the household's switch)`; the
   switch goes back off, its row says Es una prueba: no se ha enviado, and the sound does not change.
4. The schedule in the dry run: Modo noche automático on, `--method sonos --arg hour=23` (`soundbar: the schedule's clock
   moved to 23:MM (a check)`; night_now true), a Jellyfin episode from its page: `soundbar: SetEQ NightMode 1 kept by
   the dry run (a play starts in the night's hours)`; Back, and a minute later `soundbar: NightMode found off already:
   nothing to put back`. Then `--arg hour=off`.
5. The first real SetEQ, with the user's OK: `--method dryrun --arg off`, Modo noche flipped in Ajustes: `soundbar:
   NightMode on (the household's switch)`, and Sonos's app shows it on; flipped back: `soundbar: NightMode off (the
   household's switch)`.
6. The schedule's switch at its hour, with the user's OK: Modo noche automático on, `--arg hour=23`, a Jellyfin episode:
   `soundbar: NightMode on: a play starts in the night's hours`; Back, and a minute later `soundbar: NightMode off
   again, as before the night turned it on`. Then the same with Modo noche turned off in Sonos's app while it plays:
   the next episode started within the minute after Back, or the put back a minute on, says `soundbar: NightMode found
   off after the night turned it on (Sonos's app): off until 7:00`. `--arg hour=off` at the end (it lets go of that
   hold too). Mejora de diálogos automática the same way (DialogLevel).
7. Leaving Vesper with the night's Modo noche on, with the user's OK (`--arg hour=23`, an episode, then Inicio and an
   app from the apps row): `soundbar: NightMode off again, as before the night turned it on` at once, not a minute on;
   Sonos's app shows it off. `--arg hour=off` at the end.

**Worth knowing**:

- Mejora de diálogos automática is new (Kodyfin had Modo noche automático alone): off, as Modo noche automático, until
  the household turns them on.
- As in Kodyfin, the night acts as a play starts (a film started at 22:50 with the night from 23:00 plays without it),
  and only for Jellyfin's films and episodes: not live TV, YouTube, trailers or music.

**Decided by the household (9 December 2026)**:

- What the night turned on goes at once as Vesper leaves the front (MainActivity's onStop: the TV sleeps, another app
  comes in front, the screensaver starts), and a minute after a play ends while Vesper stays in front: Sonos no longer
  keeps it for the TV's other apps until Vesper opens again. A put back the speaker does not take (the TV asleep, the
  speaker away) is tried again ten minutes later while Vesper runs.
- A switch the night turned on and the household turned off in Sonos's app stays off until 7:00, whether the next play
  or the put back finds it off (Kodyfin held it only in the first case).

## The first-run wizard (9 December 2026, its Trakt and phone steps and OpenSubtitles 10 December: built, not yet seen on the TV)

Vesper sets itself up on the TV (`setup/`, after `docs/redesign/Asistente.dc.html` and Kodyfin's setup wizard): a first
start with no config opens the wizard over Inicio instead of an Inicio with nothing to show, and Ajustes › Configuración
› Volver a configurar opens it again, after a question with Cancelar focused. It saves the very config the computer
writes (`dev-config.json`: Jellyfin's address, a token and the identity it was made with, the keys, OpenSubtitles'
account), so
`tvspike.py config` keeps working and either can replace the other. Nothing of it has reached a Jellyfin from the PC:
the tests answer with a fake Jellyfin, and the shots stand in invented states.

**Its six steps**, down the left as in the design (Kodyfin's wizard had the same: Trakt and the phone were its own
steps there too):

1. **Bienvenida**: what the wizard does and the mode (Oscuro, Negro, Claro), which every screen follows at once and
   Ajustes keeps.
2. **Tu Jellyfin**. Found on the home network by Jellyfin's own discovery (UDP 7359, "Who is JellyfinServer?", two and a
   half seconds, eight answers at most), or typed on the TV, or sent from the phone. An address without a scheme is
   tried as Jellyfin's apps try it: https, then http on 8096, then plain http; the one kept is where
   `/System/Info/Public` answered as Jellyfin (Emby is turned away), after its redirects, under its path. Then **Quick
   Connect**: the code in six tiles, how long it lives, and a status line; the household approves it on the phone
   (Jellyfin › Ajustes › Quick Connect); Vesper asks every 5 s, a new code comes by itself every 10 minutes, for an hour
   at most. Where Quick Connect is off (Initiate answers 401), the **user name and password**, typed on the TV or sent
   from the phone: two wrong ones at most per run, the phone's counted with the TV's, because Jellyfin locks a user
   after three in a row and only an administrator unlocks it. Signed in, the config is saved at once with the keys
   already there.
3. **Claves**: TMDb's key, Gemini's, the Trakt app's Client ID and OpenSubtitles' API key with its account, all
   optional, from the phone (a QR code and the code on the TV). Each key is checked by its form only (TMDb's 32 hex
   digits or a v4 token, Google's form for Gemini, Trakt's 64, OpenSubtitles' 32 letters and digits), never sent
   anywhere to try it, and saved the moment it comes. OpenSubtitles' account is the user name and the password, both or
   neither, never an email (OpenSubtitles signs in by user name alone), and only with a key, sent with it or already
   saved; a later sending without an account keeps the one saved. What needs a missing key hides, as before.
4. **Trakt** (with the Client ID only; without it the step says so and Seguir goes on): Conectar opens Ajustes' own
   sign-in over the wizard (the code, trakt.tv/activate, the household approves it on the phone), Ahora no leaves it
   for Ajustes. Connected, it names the account and asks once whether to sync what the household watched both ways
   (Sí, sincronizar turns on Ajustes' Sincronizar lo visto, which runs the first sync; Ahora no leaves it off).
5. **El móvil**: Vesper en el móvil's QR code, its address and code, what the phone does (the remote, typing, sending
   photos and games) and a line that waits for the phone and says Móvil vinculado once one pairs. Vesper en el móvil
   switched off in Ajustes, locked after wrong codes or with no home network, the step says so. Ahora no or Seguir.
6. **Listo**: where Vesper signs in, as whom, with which keys; Ir a Inicio loads Inicio with the new config.

**The identity.** Vesper signs in as itself: client `Vesper`, the TV's own name (the device name in Google TV's settings) else
its model, and a device id made from Android's id for the app (SHA-256 of it: the same after a reinstall, so Jellyfin
replaces this device's old token instead of listing a second Vesper). Never the computer's id: signing in with that one
would end the dev tools' token. The version is the app's at the sign-in.

**The phone's page** (`PhonePage.kt`, `PhoneWords.kt`): what is long to type with a remote. A small web server that opens
only while its step waits and closes when that step is left, when its values are taken, after 5 wrong codes (someone
guessing: the TV offers a new page with a new code), after 12 sendings or 200 requests. Bound to the TV's own address on
the home network, it answers only a phone on that network and only requests made to that address (the Host header), at
"/" alone; one connection at a time, 10 s to send a request, 8 KB of head and of body. A sending needs the six-digit code
(SecureRandom) the TV shows, which the QR code fills in; it carries the fields of its step alone, and a secret one
(password, keys) never comes back in a page. Its page has no script and loads nothing (Vesper's dusk sky and glass,
written out whole; `no-store`, `no-referrer`, a CSP that allows only its own form). Plain http, as Kodyfin's page and
Kodi's web server: the values cross the home network only. Ports 8095, 8097, 8099, else any (8096 is Jellyfin's).

**What the Guard lets through** (`jellyfin/Guard.kt`, `SIGN_IN`, with `SignInGuardTest`): `POST /QuickConnect/Initiate`,
`POST /Users/AuthenticateWithQuickConnect` and `POST /Users/AuthenticateByName`, with no query, to the Jellyfin being
signed into alone (`SignInTarget`, set while the wizard waits on that one, null when it closes), under its path. They
sign in and change none of the household's data. `/QuickConnect/Authorize` (approving a code) is never Vesper's. The
reads (`/System/Info/Public`, `/QuickConnect/Connect`) go as reads do. The dry run lets the sign-in through, as Trakt's.

**Jellyfin by https alone** (decided on 9 December 2026: the household's server is https). Android's policy
(`res/xml/network_security_config.xml`, the soundbar's) lets plain http reach the soundbar's names alone, so an http
address, typed or discovered (a Jellyfin at home answers at `http://<address>:8096`), ends in «Esa dirección no es
segura». The agent's build let cleartext through app-wide for a Jellyfin at home over http; that file is gone, and
`Guard.HomeNetworkOnly` stays as a second fence on the app's client (the player's and Coil's requests included):
plain http only where the connection's own address is private (RFC 1918, IPv6 unique local), link-local or the device
itself, reached directly, redirects too. A Jellyfin at home over http would need the policy's cleartext again.

**Logs**: states and counts alone (`setup: finding`, `setup: 2 Jellyfin found at home`, `setup: config saved (keys 1 of
4)`, `setup: phone page (keys) open`, `... closed: done`); never an address, a name, a code, a token, a key or an
account. The
startup ready line is `VESPER_READY setup` while the wizard shows.

**Checked on the PC**: the unit tests (AddressesTest, ServerFinderTest, QuickConnectTest, PhonePageTest with a round trip
over the loopback, QrTest against Kodyfin's `qr.py` module for module, KeysTest, ConfigSaveTest, IdentityTest,
SignInClientTest against a fake Jellyfin on the loopback behind the Guard and its home-network check, SignInGuardTest,
SetupModelTest, OpenSubtitles' account both or neither included); `check_routes.py` (the two reads and the three sign-in
writes, their bodies' schemas and fields, against the server's document); the shots `asistente*` and
`ajustesConfiguracion` in Oscuro, Negro and Claro (the Trakt and phone steps with an invented code, account and
address: `asistente-trakt`, `asistente-trakt-conectado`, `asistente-mando`); the phone page at a phone's width.

**To see on the TV, in order** (the household's OK first: the TV is shared; and the household signs in, never anyone
else):

1. The install (`tvspike.py install --yes`): the config stays, Inicio as before; `content call --uri content://com.vesper.tv.dev
   --method status` says configured true.
2. Ajustes › Configuración: tu Jellyfin's host, each key Guardada or Sin clave; Volver a configurar, its question with
   Cancelar focused; Cancelar goes back to its row.
3. The first start without touching anything: `content call --uri content://com.vesper.tv.dev --method clear`, then
   `am force-stop com.vesper.tv` and start it (or press Home). The wizard's Bienvenida comes instead of Inicio, the
   splash fading into it; `VESPER_READY setup`. Nothing else of Vesper's is lost (Mi lista, Trakt, Música, Juegos'
   saves, the looks): only the config went.
4. Tu Jellyfin: the household's Jellyfin is not on the home network, so Buscar finds nothing (or another Jellyfin of the
   house): Escribir la dirección with the remote, or Desde el móvil: the QR code opens the page on the phone, the
   address goes, and the TV moves on to the code.
5. Quick Connect's code: the household approves it on the phone (Jellyfin › Ajustes › Quick Connect). The TV says Hola,
   and logcat `setup: config saved (keys 0 of 4)`. Jellyfin's Panel › Dispositivos lists Vesper on the TV's name; the
   dev tools' token still works (`native/tools/jellyfin_login.py` is not needed).
6. Claves from the phone: the QR code, the code, TMDb's, Gemini's, Trakt's and OpenSubtitles' key, user name and
   password from `.env` pasted on the phone (or Ahora no). Each line ticks as it comes, OpenSubtitles' saying Con
   cuenta with its account.
7. Trakt: Conectar shows the code over the wizard; whether to connect, and whether to sync, is the household's (a test
   never presses Sí, sincronizar: it writes to their Trakt). Back closes the code and leaves the focus on Conectar.
8. El móvil: the phone scans the QR code and the line says Móvil vinculado. Listo, Ir a Inicio: Inicio loads, Top 10
   and the Gemini rows come with the daily pass a moment later.
9. Back to the computer's config if the household wants it: `tvspike.py config --yes` writes the dev identity back.
10. A real reinstall, only if the household accepts losing everything Vesper keeps on the TV (uninstall deletes the
   app's files: Trakt's token, Música's sign-in, Juegos' saves, the looks): `adb uninstall com.vesper.tv`, the
   install, the wizard from Bienvenida. Android's id for the app is the same after a reinstall signed with the same
   key, so Jellyfin sees the same device. To keep the setup across a reinstall instead, install over it
   (`pm install -r`, as `tvspike.py install` does): the files stay and the wizard never shows.

**Limits**:

- A sign-in to another Jellyfin or as another user leaves the daily rows' caches as they were until their next pass
  (an hour at most); Inicio shows the new server's rows at once.
- The version in the config is the app's at the sign-in; an update does not change it until the next sign-in (as the
  computer's config).
- The phone's page is plain http on the home network (the password, where Quick Connect is off, and the keys cross it
  so). Quick Connect needs no password at all.

**Decided on 9 December 2026**: Jellyfin by https alone (above), and two wrong passwords per run before Vesper stops
(Jellyfin locks the user at three).

**Left for the household**: on a first start Vesper, as the TV's home, shows the wizard until it is done: should
Bienvenida offer Ahora no (Inicio without Jellyfin: the apps alone) for a day the household's Jellyfin cannot be
reached? The household's answer (9 December 2026): yes, Ahora no to Inicio with the apps alone, built after the TV
session.

## Panel rápido (9 December 2026: built, not yet seen on the TV)

Google TV's settings panel made Vesper's (docs/redesign: PanelRapido), so the household reaches the volume, the network,
the Bluetooth devices, the picture and the Temporizador without leaving Vesper or what plays (`quick/`). Only what a normal
app may do: everything else opens Android's own screens, or is left out.

- **Opening.** Home held, from anywhere (`keys/KeyService.kt`, `quick/QuickHold.kt`). The key filter only watches Home and
  lets every Home through: Android's long press of Home goes to the notification-handler panel, which only Google TV's
  launcher answered, so with launcherx off nothing opens and Android keeps that Home (it never reaches the home). The
  filter never sees Android's repeats, so the press is timed from its own start: still held 60 ms past Android's
  long-press timeout, the panel opens; let go past the long press before that look, it opens on the release. Held again
  while it shows, it closes. On Inicio the time and the weather are now a part of the capsule, as ¿Qué vemos? is (where
  Google TV kept its settings, at its home's top right): Up from Ver ficha reaches them where they are alone on the
  capsule, else Right from the pill, the music's mark or its pause; OK opens the panel, Left goes back, Down and Back go
  back to Ver ficha (`ui/TopCapsule.kt`'s `QuickClock`).
- **Its window.** `QuickActivity`: see-through (`Theme.Vesper.Panel`), in a task of its own, never in Recientes, with no
  move of Android's own (the panel comes in from the right as the dim fades in, 260 ms, and leaves in 160). Over Vesper's
  player the activity under it is only paused, and the player stops at its onStop alone, so the video plays on. Back
  closes it (the Bluetooth list first); Home, or anything that takes the screen, closes it too. An Android screen opened
  from it comes back to it on Back; being opaque, it stops Vesper under it, and a film there waits paused, as with any
  app in front.
- **Its look.** As the board, dark in every mode like the player's side panels: the baked dim and side (one-pixel
  gradients, stretched), the tiles on the player's tint, a focused one light and 3 % larger over its lift. The time and
  the day with the weather at the top; the foot ends as what plays behind does (la película, el episodio, el canal sigue).
- **The tiles.** Sonido across the panel, first and focused: Left and Right change the volume, OK mutes it. Where Android
  knows the level, its bar and number; over HDMI-CEC the TV or the soundbar keeps it and Android's own reads its top
  (`AudioManager.adjustStreamVolume`: AudioService sends CEC's volume keys), so the tile says which keys change it and
  the TV shows its own bar. Then Red and Bluetooth, and Imagen with the Temporizador while a Vesper video plays, else
  with Vesper's Ajustes: two full rows either way (Ajustes over a video would leave it).
  - **Red**: the Wi-Fi's name and its signal in words, Cable · conectado, sin internet where Android found none, Sin
    conexión. OK opens Android's Red e Internet.
  - **Bluetooth**: the first connected device with its battery and "y N más", "N emparejados · ninguno conectado", Nada
    emparejado; Desactivado · OK lo activa (Android's own question); without the permission, OK asks Android's. OK lists
    them: Conectados and Emparejados by kind (a pad first, the TV's remote last), then Emparejar un mando o accesorio.
    OK on one opens its own page of Android's settings (TvSettings' `BluetoothAccessoryActivity`: Conectar,
    Desconectar, Cambiar nombre, Olvidar), as no app but Android's may connect one; where it is missing, the pairing.
  - **Imagen**: the mode's height (4K) and the best HDR the display takes, and under them "Se ajusta al vídeo" with
    Android's frame-rate matching on. OK opens Pantalla y sonido.
  - **Temporizador**: the player's own (`Playback.setSleepTimer`): OK goes Al acabar (not on a channel), 15, 30, 60, 90
    minutes and off, as the player's panel.
- **Left out.** Entrada: no app but Android's may read or switch the TV's input (HdmiControlManager is a system API,
  Google TV's input picker lived in launcherx, and TvSettings' inputs screen sets them up, it switches nothing). La barra
  de sonido waits for `agent/sonos`: `QuickHooks.soundbar` (`Soundbar`, marked TODO(sonos)) names it on the tile, gives
  it Left, Right and OK, its volume and what it plays, and its Modo noche and Mejora de diálogos go where the tile's hint
  is.
- **Permissions.** BLUETOOTH_CONNECT (the paired devices, which are connected, their battery) and ACCESS_FINE_LOCATION
  with ACCESS_COARSE_LOCATION (the Wi-Fi's name: Android tells it only to an app with the location permission, and only
  while the TV's location is on). `tvspike.py install --yes` grants them once (`pm grant`, each journaled first;
  `restore --yes` revokes them). Without them the panel still works: Bluetooth asks Android's question, and the Wi-Fi
  shows without its name.
- **Privacy.** Names and addresses only on the screen (a device's address only to open its page): the log says states
  and counts, `quick: opened by home held net=wifi bt=on paired=2 connected=1 sound=tv`.
- Shots (all invented): `panel` (a Wi-Fi, two devices, one connected, the level known; down the tiles, the list, back),
  `panel-pelicula` (over a film: a cable, a pad's battery, the TV's volume, the Temporizador moved on, the list),
  `panel-sin-red`, `panel-sin-emparejar`, `panel-permiso`; `inicioPanel` and `inicioIaPanel` (Inicio's capsule).

### To see on the TV, in order

1. `tvspike.py install --yes`: "Permisos del Panel rápido: 3 de 3 concedidos."
2. On Inicio, Home held for a second: the panel comes in from the right, the focus on Sonido (log
   `quick: opened by home held net=... bt=on paired=N connected=N sound=...`). A short Home still goes to Inicio and
   opens nothing.
3. Sonido: Left and Right, the TV's own volume bar (or the tile's level where Android knows it); OK mutes
   (`quick: mute toggled (...)`), OK again unmutes.
4. Red's line (the Wi-Fi's name, or Cable); OK opens Android's Red e Internet (`quick: Android's network page`), Back
   comes back to the panel.
5. Bluetooth's line (the remote connected); OK lists the devices; OK on one opens its page of Android's settings
   (`quick: Android's page of a remote (connected)`), Back comes back to the list's panel.
6. A film playing, Home held: the film goes on under the panel, the Temporizador's tile in Ajustes' place; OK moves it
   on; Back closes the panel and the film goes on, never paused.
7. Home held again while the panel shows closes it (`quick: closed by home held`).
8. Inicio: Up from Ver ficha to the time and the weather (light pill, dark ink); OK opens the panel
   (`quick: opened by inicio`). With ¿Qué vemos? or music on the capsule, Right along it reaches them.
9. Imagen opens Pantalla y sonido; Ajustes opens Vesper's Ajustes (`quick: Vesper's Ajustes`).

**Decisions for the household**: Sonido first and focused as the panel opens (the board showed the Temporizador
focused); over a video the Temporizador takes Ajustes' place; Inicio's time and weather open the panel too.

## Elegir versión (9 December 2026: built, not yet seen on the TV)

A film in several libraries (a 4K copy beside the HD one: Kodyfin's Duplicates, `jellyfin/Copies.kt`) plays its best
copy. Elegir versión picks another before it plays, as Kodyfin's item menu did, from the film's page and from its card's
menu (`ui/CardMenu.kt`'s `versions`; `CopiesTest`, `CardMenuTest`).

- **Where.** On a film's page, the pill «Elegir versión» (the layers of the player's Versión) after Ponme al día and before
  the marks, only for a film with two copies or more. It comes with the marks (the page reads the copies with them:
  `Ficha.copies`) and fades in, so neither moves the other. In a card's menu, after the playing lines (Reproducir, or
  Reanudar and Desde el principio), on a film of Jellyfin's that the daily index knows in several copies (`Seen`'s groups,
  in memory: no request to offer it). Its copies are read as the menu opens (`Server.filmCopies`, one GET), so the pick
  finds them.
- **The versions.** In the cards' menus' glass (`GlassDialog`), over whatever shows: the film's name, «Elegir versión», and
  the copies in Versión's order (the highest resolution, then the highest bitrate) with Copies' names («4K HDR»,
  «1080p · 12 Mb/s»). Where the copies' lengths disagree (a 4K cut short, or another film under the same TMDb id), each
  name says its length («4K · 1 h 41 min» beside «1080p · 2 h 47 min»), in the player's Versión too. Each step follows the
  one before once it has faded out (`CardMenus.follow`), as Plan de maratón's dialogs do.
- **From where.** A film never begun, or marked in a card's menu since, plays from the start at once. One left unfinished
  asks first, as the page's buttons: «Reanudar en 1:34:10» or «Desde el principio», under the copy's name; Back goes back
  to the versions, on that copy. The resume point is the page's (the latest unfinished play of any copy), offered in a copy
  of that one's length alone (`Copies.resumeIn`): a copy of another cut says «desde el principio» at its right and starts
  there, as its place would be another moment.
- **The pick plays that copy as it is** (`PlayerArgs.exact`): the player skips Copies' choice of the best copy, as Info's
  Versión switches (`jellyfinSource(exact = true)`), and still reads the copies, so Info names the one playing and offers
  the others. Each screen plays a title its own way (MainActivity's `play`; a person's page over the player leaves it
  first), so the pick is noted beside that way (`PickedCopy`) and taken by `PlayerArgs.play` of that very copy at once;
  any other play, or one 10 s later, finds none. Afterwards the page goes on from the copy played, as from any copy.
- **What Jellyfin hears.** Nothing new: the play's own reports (Start, Progress, Stopped) for the copy picked.
- Back closes the versions, the focus back on the button or the card. A card's copies still on their way as its menu
  goes give the focus back to the card meanwhile (no key lost) and show as they come; none in 5 s, or none read, and the
  line at the top says so («No se han podido leer sus versiones»). The log says counts only: `menu: Elegir versión,
  2 copies` and `player: the copy picked plays, of 2`.
- On the PC: `-Pshots.only=fichaVersion` (the page's pill, the versions, the second step, Back twice).

### To see on the TV, in order

1. A film in two libraries, never begun (a 4K beside an HD): its page shows «Elegir versión» after Reproducir as the marks
   come in, and nothing before it moves. A film in one library shows none, on its page and in its card's menu.
2. OK on it: the film's name, «Elegir versión», the 4K first, focused. Back closes it, the focus back on the button.
3. OK on the HD copy: it plays from the start, the HD (Info › Versión: «1080p · hay otra en 4K»). Stopped ten minutes in
   (Jellyfin keeps no resume point before a twentieth), the page shows «Reanudar», which goes on in the 4K from there.
4. That film's «Elegir versión» again: OK on a copy asks «Reanudar en …» or «Desde el principio» under its name; Back goes
   back to the versions on that copy; «Reanudar en …» plays it from there.
5. On Inicio, OK held on that film's card: «Elegir versión» after «Reanudar» and «Desde el principio». OK on it: the menu
   fades out and the versions fade in, with no moment of nothing between them (their copies were read as the menu opened).
   The same from Seguir viendo, Mi lista and a grid.
6. The log: `menu: Elegir versión, 2 copies, left unfinished`, `player: the copy picked plays, of 2`; then a plain
   Reproducir on the page plays the best copy again (`player: a better copy of the film plays` when the card was the HD).

## Ahora no and the weather's city (9 December 2026: built, not yet seen on the TV)

**Ahora no** (`setup/AppsOnly.kt`). A first start's Bienvenida has Ahora no beside Empezar, and a line under the modes
that says what it does. Pressed, the wizard goes and Inicio shows with the apps alone, for a day the household's Jellyfin
cannot be reached. The device keeps it (the app's own preferences), so Vesper starts on that Inicio from then on, not
the wizard, until a config is saved: Ajustes › Configuración › Volver a configurar runs the wizard (its Bienvenida there
has no Ahora no, and Back leaves it, the apps alone still), and its sign-in ends it; a config written by the computer
(`tvspike.py config`) ends it at the next start, or as Inicio loads again.

- **Inicio with the apps alone** (`ui/InicioAlone.kt`, `ui/Inicio.kt`'s `appsOnly`). The wizard's sky in the hero's
  place, under the hero's scrims, with Vesper's name, «Tus aplicaciones, por ahora sin Jellyfin» and where to connect
  it; no Ver ficha, no carousel, no ¿Qué vemos? (it needs Jellyfin's titles). The focus starts on the first app. Up
  reaches the clock's capsule (time and weather; OK opens Panel rápido). Down goes to Inicio's own rows that need no
  Jellyfin: Ahora en directo, Seguir escuchando and Seguir jugando, each only once it has something (they take no room
  until then, as on any Inicio), in the household's order, unless hidden in Ajustes › Inicio. Back from a row, and the
  rail's Inicio, go back to the apps. Of Inicio's notices only Google TV's return shows: the others tell Jellyfin's
  titles.
- **The rail** lists only Inicio, En directo, Música, Juegos and Ajustes, on every screen (`Rail.kt` reads
  `AppsOnly.on`), Inicio in its usual place; Buscar, Mi lista, Películas, Series, Anime and Documentales come back with
  a config, at once.
- **Nothing asks a server**: there is no config, so `VesperApp.server()` is null and every request to Jellyfin stays
  unmade; the daily pass and the library channels wait for a config, as before.
- **Logs**: `setup: ahora no, the apps alone`, `inicio: the apps alone, N apps`, `setup: Jellyfin again, ahora no
  ended`. `content call --uri content://com.vesper.tv.dev --method status` says `apps_only`; `clear` forgets Ahora no
  too, so the next start is a first start again.

**The weather's city** (`weather/Weather.kt`, `weather/WeatherKeeper.kt`, `ui/AjustesTiempo.kt`). Ajustes › Inicio opens
on EL TIEMPO (after Tu resumen's summaries when there are any) and its row, Ciudad del tiempo: Automático (por la red),
or the city kept with its region and country. OK opens a dialog in the glass dialogs' look, high on the screen so the
TV's keyboard leaves its field and first places in sight. The field takes the focus; OK on it brings up the keyboard,
and the keyboard's search key asks Open-Meteo's geocoding for that name, in Spanish: six places at most, the likeliest
first, each with its region and country to tell namesakes apart, and the first takes the focus as the keyboard goes. A
name followed by a comma and its region or country («Santiago, España») narrows it, as the document allows. OK on a
place keeps it on the device (the app's own preferences); Automático first, the one in use ticked, goes back to the
network's place. Back closes the keyboard first, then the dialog, the focus back on its row. The route and its names are
those of Open-Meteo's own document (`open-meteo/geocoding-api`, `openapi/geocoding.yml`: `name`, `count`, `language`,
`format`; `results` with `name`, `latitude`, `longitude`, `admin1`, `country`, left out when nothing matches; one
character finds nothing, so it is never asked), checked by reading it on 9 December 2026, with no live request.

- **Where the weather is for**: the city typed, else the network's (GeoJS, not asked at all while a city is kept),
  else the time zone's capital. The clock, Panel rápido and the screensaver follow it at once: the old place's sky
  stops showing, and the new place's forecast is asked by the background rules (no key for 10 s, nothing playing, a
  pause before it), so it shows some seconds after Ajustes is left alone.
- **The search** is the household's own request and goes at once, one at a time. Too short: «Escribe al menos dos
  letras»; nothing found: «Ninguna ciudad se llama así…»; no answer: «La búsqueda no ha respondido…».
- **Privacy**: only the name typed goes to Open-Meteo's geocoding, and the coordinates (to 0.01 degrees) to its
  forecast, as before. The log says `weather: Open-Meteo's geocoding offered N places`, `weather: a city chosen in
  Ajustes`, `weather: the network's place again`, and a failure by the service's name and the error's kind; never the
  name typed, the city or the coordinates (`City` prints as `City(not shown)`). The row and the dialog show the city: on
  the TV and the emulator, capture them only with a public city (Madrid), never the household's.
- **Tests** (`WeatherCityTest`, `AppsOnlyTest`): invented places and answers only.

### To see on the TV, in order

1. Ahora no, on a first start: with the household's OK, `content call --uri content://com.vesper.tv.dev --method
   clear` (this forgets the config; `tvspike.py config --yes` writes it back at the end), `am force-stop com.vesper.tv`,
   then Home. Bienvenida shows Ahora no beside Empezar, and its line under the modes.
2. Ahora no: the wizard goes; Inicio shows the sky with Vesper's name and the two lines, the apps under them, the focus
   on the first app (`setup: ahora no, the apps alone`, `inicio: the apps alone, N apps`). No error, no empty row.
3. Up from the apps: the clock's capsule (time and weather); OK opens Panel rápido. Down comes back to the apps.
4. Left from the first app: the rail with Inicio, En directo, Música, Juegos and Ajustes alone. Each opens and works,
   and their own rails list the same five.
5. Down from the apps: Ahora en directo (and Seguir escuchando, Seguir jugando where they have something); Back goes
   back to the apps.
6. `am force-stop com.vesper.tv`, then Home: Inicio with the apps alone again, not the wizard; `status` says
   `apps_only=true`.
7. Ajustes › Configuración › Volver a configurar: the wizard, with no Ahora no; Back leaves it, the apps alone still.
   Again, and sign in (Quick Connect, the household's OK): Listo, Ir a Inicio, Jellyfin's Inicio and the whole rail
   (`setup: Jellyfin again, ahora no ended`). Or `tvspike.py config --yes` and a restart.
8. The weather's city: Ajustes › Inicio, its first row, Ciudad del tiempo, says Automático (por la red). OK: the dialog,
   the field focused; OK brings up the keyboard; type «Madrid», then the keyboard's search key: Madrid with its region
   and country first, its namesakes after (`weather: Open-Meteo's geocoding offered N places`). OK on it: the row says
   Madrid with its region and country (`weather: a city chosen in Ajustes`).
9. Leave Ajustes and press nothing for 15 s: the clock's weather comes back, Madrid's (`weather: forecast heard`).
10. «x» and search: «Escribe al menos dos letras»; a made-up name: «Ninguna ciudad se llama así…». Back closes the
    keyboard, then the dialog, the focus back on its row.
11. Automático: the row says Automático (por la red) again (`weather: the network's place again`), and the network's
    place's weather comes back (GeoJS asked only if its place is a day old).

## Radio en directo (9 December 2026: built, not yet seen on the TV)

The household's pick of 8 December 2026: live radio inside Vesper, in Música (`music/Radio.kt`, `music/RadioStations.kt`,
`ui/MusicaRadio.kt`, with a few lines in `music/MusicHub.kt`, `music/MusicService.kt`, `ui/Musica.kt`,
`ui/MusicaParts.kt` and `ui/Sonando.kt`; tested in `RadioTest`; on the PC, the shots `musica-radio` and
`sonando-radio`: `python native/tools/shots.py musica-radio sonando-radio`).

- **Where the stations come from.** TDTChannels' radio list (`www.tdtchannels.com/lists/radio.json`, the project whose
  TV list En directo reads), Spain's stations alone: about 950 on 9 December 2026, in 23 ambits (Populares, Musicales,
  Deportivas, Infantiles, then the autonomous communities). A station shows only with an HTTPS stream (Vesper sends no
  plain http: 24 have none), its streams kept in the list's order (MP3, AAC, plain Icecast streams, HLS), a playlist
  Media3 cannot open (.pls, .asx...) left out. Its logo is the list's (mostly Facebook's page pictures and X's profile
  pictures, asked at the size they are drawn); one over http, or missing, shows the radio icon.
- **Asked once a day at most**, as Música opens (never at the app's start, never by a timer), and kept on the device
  (`radio-stations.json`): the row draws from the kept list at once, and the first opening a day later asks again; a try
  that fails waits a day (an hour while nothing is kept). Nothing else is polled: a station's song comes inside its own
  stream.
- **The row.** Para ti's «Radio en directo», second, under YouTube Music's first row (first where YouTube Music has
  none): the logos whole on Música's square cards (never cut), the names, and under each its kind (Nacional,
  Generalista, Musical, Deportes, Infantil) or its autonomous community. The national ones first, in the household's
  order: Radio Nacional, Radio 3, Cadena SER, COPE, Onda Cero, LOS40, Cadena 100, Europa FM, Rock FM, Kiss FM, then
  Cadena Dial, Radio 5, Radio Clásica, esRadio, Radio Marca, MegaStar FM, LOS40 Classic, Urban and Dance, Hit FM,
  Melodía FM, Radiolé and Radio María (`RadioList.NATIONAL`, by name: one the list renames falls among the rest); then
  the rest in the list's order. The row comes in once Para ti has its first rows, and only while the focus is above its
  place, so it never moves the rows under the focus. The hero tells a station as it tells a card ("EMISORA", the
  name, the line, "OK la pone, en directo").
- **How it plays.** OK plays the station through Música's own player (`MusicHub.playStation`): the service asks a
  station's stream by plain OkHttp (the songs keep YouTube's way), an HLS one by its MIME type. The queue holds the
  station alone, as a song named after it with its logo, so the clock's capsule says "Sonando · Cadena SER" and pauses
  it on every screen, and Música's light is the logo's. A stream that fails gives way to the station's next one, each
  once in a row; with none left, Sonando ahora says "Esta emisora no se puede escuchar ahora" and Reproducir tries
  again from the first. A pause longer than 15 s comes back to what airs now (the station tuned again), not to what the
  buffer kept. A video, a trailer or a channel pauses it, as it pauses the songs. No seeking, no Anterior or Siguiente,
  no history, no lyrics: nothing is written anywhere.
- **Sonando ahora for a station** (dark, as for a song): the logo large on its own light, the station's name, what its
  stream says plays now (its ICY StreamTitle as the stream writes it, "Artista - Canción", StreamTheWorld's `text="…"`
  form read too, or an HLS stream's ID3 title and artist; nothing where it says only the station's name, a web address
  or a placeholder), else the station's kind or region; the live chip ("En directo"); Pausa (one width with
  Reproducir) and Detener. At the right, Emisoras: every station, the one that plays in the accent with its bars, OK
  puts one on; Right from Detener lands on the one that plays. The remote's channel keys and media keys go to the next
  and the previous station.
- **Logs** (`radio:`): counts, kinds and error codes, never a station.
- **Hosts added**: www.tdtchannels.com's radio list; the logos' graph.facebook.com (and the fbcdn.net it sends to) and
  pbs.twimg.com; the stations' own stream hosts (StreamTheWorld, Flumotion, RTVE's, Atresmedia's and many more), each
  by HTTPS.
- **Checked from the PC** (9 December 2026, a few requests, read only): the list's shape (`RadioTest`'s list is
  invented, its addresses too); a Facebook logo answers with no sign-in (a redirect to the picture); StreamTheWorld's
  redirect (Cadena SER, LOS40, Cadena Dial and others) stays on HTTPS and its streams send ICY titles (`icy-metaint`).
  Europa FM's address (Atresmedia's, which Onda Cero's and Melodía FM's share) sends Vesper's agent and a browser's
  alike on to StreamTheWorld, whose stream answered 403 to the PC's network.

### To see on the TV, in order

1. Música › Para ti: «Radio en directo» under YouTube Music's first row, the logos whole and sharp, names and lines
   under them; Radio Nacional first, then Radio 3, Cadena SER, COPE, Onda Cero, LOS40, Cadena 100, Europa FM, Rock FM,
   Kiss FM. The first opening asks for the list (the log: `radio: N stations (… national, … by HLS) in … ms`); the next
   draws it at once.
2. OK on Radio Nacional (HLS) and on Cadena SER (a plain AAC stream): Sonando ahora with the logo, the time to the first
   sound, the sound on the soundbar. On LOS40 or Cadena 100, the song under the name, changing with the song.
3. Back: the station goes on; the capsule's "Sonando · …" on Inicio, a title's page and Ajustes; its pause pauses and
   plays again; after a minute's pause, what airs now.
4. Europa FM, Onda Cero and Melodía FM (Atresmedia's streams; 403 from the PC): whether they play from the home
   network. One that cannot be heard: its next stream tried, then Sonando ahora's line and Reproducir in the pill.
5. Sonando ahora's Emisoras: Right from Detener to the one that plays, Up and Down along them, OK puts one on; the
   channel keys zap.
6. Detener: the sound stops and the capsule's part goes. A song from Para ti afterwards plays as before (its lyrics,
   its queue, Anterior and Siguiente).
7. A film from a title's page while a station plays: the radio pauses before the film's first frame and does not come
   back by itself; the capsule's pause then plays what airs now.
8. The log's `radio:` lines: counts and error codes only, no station.

## OpenSubtitles (9 December 2026: built, not yet seen on the TV)

Subtitles from OpenSubtitles.com for what Jellyfin plays, from the player itself (`subs/`, `player/SubsPanel.kt`).
Nothing has been downloaded from the PC: the tests answer with made-up replies, and `check_opensubtitles.py` reads
OpenSubtitles' API document and, with `--live`, makes three searches of public titles.

**The search.** The player's Audio y subtítulos panel shows Buscar subtítulos (En OpenSubtitles.com) under the
subtitles when the config holds an OpenSubtitles API key and a Jellyfin film or episode plays (never live TV, music,
trailers, games or the bench's files). OK opens the search in the same panel; Back comes back to the row.

- OpenSubtitles is asked by the title's IMDb id, else its TMDb id (Jellyfin's ProviderIds); an episode by its series'
  ids with its season and number, else by its own ids. Spanish, then English: one GET of `/api/v1/subtitles` each, with
  the key (`Api-Key`) and `Vesper v0.0.1` as User-Agent, the parameters sorted, in lower case and without defaults (no
  redirect, as OpenSubtitles asks), machine translations included so they can be marked.
- The list is grouped by language, the most downloaded first (20 a language at most, from the first page of 50). A row
  is the release's name; its note says the downloads, Para sordos, Solo las partes en otro idioma, Traducción automática or
  Traducidos con IA. The log keeps counts only: `subs: search: N in Spanish, N in English, N on the device, in N ms`.

**The download.** OK on a row: a login once for the household's account (`POST /api/v1/login`; its token is kept in
`files/opensubtitles/session.json` until 10 minutes before it ends), the file's link (`POST /api/v1/download`, SRT), then
the file (4 MB at most, checked as SubRip). It goes on the video at once as an external track, OpenSubtitles · the
release, and is picked: Media3 sets the video again with the file added, at the same place (a short rebuffer), and the
audio picked before stays. The row then says En pantalla; the log `subs: downloaded a file (N left today)`.

- A login OpenSubtitles turns down (401) is not tried again with the same account; a token turned down at the download
  is renewed once. No logout is sent (the Guard lets no DELETE through): the token runs out by itself.
- Failures say why in the page's note: no connection, the key or the account refused, the quota spent (until the hour
  OpenSubtitles gives), busy, a file that is no subtitle, a title without ids. In the dry run the Guard answers the
  download with 204 unsent: Simulacro: no se ha descargado nada (the search and the login go; neither counts).

**Kept on the device.** Each file downloaded stays in `files/opensubtitles/` (120 files at most, the least used go
first) with the titles it was put on. When that title plays again, its files come with its own tracks
(`player: +N ms kept subtitles N`), and the search lists them first as En la tele, sin descargar: OK puts one on with no
download. A Spanish file kept for the title stops the AI subtitles' automatic Spanish there.

**The credentials**: `.env`'s `OPENSUBTITLES_API_KEY`, `OPENSUBTITLES_USERNAME` and `OPENSUBTITLES_PASSWORD`, which
`tvspike.py config` writes as `"opensubtitles"`, `"opensubtitlesUser"` and `"opensubtitlesPassword"` with the rest of the
config (never printed or logged). The first-run wizard's sign-in keeps them (`ConfigStore.save` keeps what the device
had when the new config names none). Without a key the row never shows; `--method status` says `opensubtitles`.

**The Guard** lets two writes through to OpenSubtitles: `POST /api/v1/login` on api.opensubtitles.com and
`POST /api/v1/download` there or on vip-api.opensubtitles.com (the login's base_url), HTTPS only; searches are GETs.
`python -I native/tools/check_opensubtitles.py <.env> [--live]` checks the routes, hosts, fields sent and read against
OpenSubtitles' API document (all ok on 9 December 2026; the three live searches answered with no redirect).

**To see on the TV, in order** (the household's OK before step 5: a download counts against its daily quota):

1. `tvspike.py config` with `.env`'s `OPENSUBTITLES_API_KEY`, `OPENSUBTITLES_USERNAME` and `OPENSUBTITLES_PASSWORD`,
   then the install. `--method status`: `opensubtitles` true.
2. A Jellyfin film from its page; Audio y subtítulos: Buscar subtítulos under the subtitles. Live TV, music and a
   trailer: no such row.
3. OK: Buscando en OpenSubtitles…, then Español and Inglés, the most downloaded first, with their notes; the log
   `subs: search: …`. Back: the panel again, the focus on Buscar subtítulos.
4. The dry run on (`--method dryrun --arg on`): OK on a row says Simulacro: no se ha descargado nada (`subs: logged in`
   once, then `subs: not downloaded: not_sent`).
5. The dry run off, one Spanish row (the video waits paused under the panel, as for any of its pages): Descargando…,
   then En pantalla and the row ticked; `subs: downloaded a file (N left today)`. Back twice: the film goes on from the
   same place with the subtitles on, OpenSubtitles · the release picked in the panel, the audio as it was.
6. The search again: that row says En pantalla. Stop and play the film again: the file is among its subtitles from the
   start (`kept subtitles 1`), and the search lists it first as En la tele, sin descargar.
7. An episode: its search finds the episode's own subtitles (by its series, season and number).

## Me gusta on YouTube Music's songs (9 December 2026: built, not yet seen on the TV)

The household's wish of 9 December 2026 ("me falta un botón de me gusta en las canciones para añadirlas a mi lista de me
gusta"): Sonando ahora's thumb puts the song that plays in the account's «Canciones que te gustan» (YouTube Music's LM
list, Biblioteca's row) and takes it out again (`music/MusicLikes.kt`, with a few lines in `music/InnerTube.kt`,
`music/MusicParse.kt`, `music/MusicHub.kt`, `music/MusicRecent.kt`, `jellyfin/Guard.kt` and `ui/Sonando.kt`; tested in
`MusicLikesTest`; on the PC, the shots `sonando-me-gusta` and `sonando-te-gusta`:
`python native/tools/shots.py sonando-me-gusta sonando-te-gusta`).

- **The button.** Round, as Anterior, Siguiente and Detener, and last in the row, so nothing before it moves: the thumb's
  outline, filled while the song is liked. Signed in alone (signed out the row ends at Detener, as before; the account is
  read as Sonando ahora opens, and the thumb fades in where that comes after the row); a station's screen has none. The
  lyrics and the queue start at 756 now (700 before), clear of the thumb, which ends at 720 in Spanish.
- **What it shows.** A song's like comes from YouTube Music's `next` answers Vesper asks anyway: a radio's queue (each
  song's menu), the lyrics' page (the player's own like button), Recientes. For a song none of them told (lyrics kept
  from before), one `next` for it alone, once a run. Unknown, the thumb starts empty and follows the presses.
- **A press** fills or empties the thumb at once and sends `POST music.youtube.com/youtubei/v1/like/like` (or
  `like/removelike`) with `{"target":{"videoId":…}}`, the context and SAPISIDHASH of the signed-in calls. Pressed again
  while the first is on its way, the song ends as the last press left it, one call at a time. A refusal or no answer
  puts the thumb back and says «No se ha podido guardar en YouTube Music» at the top for 3 s. A like that went makes
  Biblioteca ask for its rows again as it next shows (its old ones on show meanwhile).
- **The dry run** keeps the call unsent (the Guard answers 204): the thumb stays as pressed, nothing is said on screen,
  and the log says `music: like kept by the dry run`.
- **The Guard** lets these two through and nothing more: POST, on YouTube Music's host alone (not www.youtube.com nor
  youtubei.googleapis.com), with no query but `prettyPrint=false`. No dislike, playlist edit or subscription.
- **Logs**: `music: liked`, `music: like taken back`, `music: like refused <code>`, `music: like not sent (signed out)`
  or `(no answer)`: never a song, a title or the account.
- **From the PC nothing was sent**: the tests answer with made-up replies and invented ids. Where `next` says a like
  comes from known clients' reading of it (ytmusicapi's `likeStatus` in a queue song's menu, the player overlay's like
  button), not from a live answer: should the TV's answers carry none, every thumb starts empty and still follows the
  presses.

### To see on the TV, in order (the household's OK before step 3: it writes to their YouTube Music account)

1. Signed out of YouTube Music: Sonando ahora's row ends at Detener, as before. A station from «Radio en directo»: no
   thumb either.
2. Signed in, a song from Para ti: the thumb last in the row, Right from Detener reaches it, Right again the lyrics or
   the queue; the lyrics clear of it. A song from Biblioteca's «Canciones que te gustan»: its thumb filled.
3. OK on the thumb of a song not liked: it fills at once, the log says `music: liked`, and the song is in «Canciones que
   te gustan» on the phone's YouTube Music, and in Biblioteca's row back in Música.
4. OK again: it empties, `music: like taken back`, and the song leaves the list on the phone.
5. Two quick presses: the thumb ends as the second left it, and the phone agrees.
6. Siguiente along a radio: each song's thumb as the account holds it.
7. The dry run on (`--method dryrun --arg on`): a press fills the thumb with no note, the log says
   `music: like kept by the dry run`, and nothing changes on the phone.
8. The log's `music: like` lines: states and codes only, no song.

## Vesper's start: its cover, and Inicio's wait for Jellyfin (9 December 2026: built, not yet seen on the TV)

The household's report after the reboot test of 9 December 2026 ("un mensaje de error de jellyfin en pantalla negra antes
de cargar vesper, sin pantalla de entrada a vesper tematizada"): as the TV's home Vesper starts before the network, and
Android gives a home started at boot no splash, so Inicio's first listing failed with «Jellyfin no ha respondido:
UnknownHostException» on the dark ground until a later try answered (`ui/EntryCover.kt`, `ui/InicioWait.kt`,
`ui/NetworkWake.kt`, `Startup.kt`, a few lines in `ui/Inicio.kt` and `ui/InicioAlone.kt`; tested in `InicioWaitTest`).

- **The cover.** Inicio's first listing of each start shows Vesper's V and evening star on Noche, where and as large as
  Android's splash draws them (its icon's 450 px layer at 288 of the device's dp, centred), so the splash fades into it
  unseen from Vesper's first frame; the first frame no longer waits up to 2 s. The window's ground is Noche until that
  frame (a start at boot shows that colour, then the V), the page's ground after it. The loading mark comes under the V
  after 0.4 s (white, the accent's arc for art), and after 6 s a line of what it waits for: «Esperando a la red…» with no
  network, «Conectando con tu Jellyfin…» with one. It fades into Inicio in 300 ms as the rows come.
- **The wait.** A failed try asks again after 2 s, 4, 8, 16, then every 30, and at once when Android says a network came
  or the one there passed its own check (then from 2 s again). The cover holds 30 s from the start once a try has
  failed, and up to 60 s while a slow first try goes on with none failed (on the PC's busy emulator a first listing after
  an install took over 40 s: no absent Jellyfin, and no reason to say so); past it, Inicio shows the apps alone (the rows that need no Jellyfin: En directo, Seguir escuchando, Seguir jugando) with Vesper's
  name and why: «Jellyfin no responde ahora» or, with no network, «Sin conexión a la red», crossfading as that changes.
  It keeps asking meanwhile, and Jellyfin's Inicio takes its place the moment it answers. A later listing (after the
  player, a change in Ajustes) keeps the rows on show while it asks, as before; no error is ever shown on Inicio.
- **Logs**: `inicio: Jellyfin failed` for each failed try (its exception's class), `inicio: the apps alone, N apps,
  Jellyfin away` once the grace is over.

### To see on the TV, in order

1. Vesper closed (`am force-stop`) and opened again: Android's splash, then Inicio, with no jump of the V between the
   two and no dark frame.
2. Wi-Fi off, Vesper opened: the cover, the loading mark under the V, «Esperando a la red…» after about 6 s; at 30 s
   the apps alone with «Sin conexión a la red». Wi-Fi on again: Inicio's rows within a few seconds, with no key.
   (On the PC's emulator, whose network is Ethernet, airplane mode leaves it up: `cmd connectivity
   set-package-networking-enabled false com.vesper.tv` stands in for an absent Jellyfin instead.)
3. A reboot with the TV on: the cover from Vesper's first frame (Noche, then the V), never Jellyfin's error; Inicio as
   the network comes.
4. A bench's start (`--es screen ...`) shows no cover and no splash's fade.

## Capítulos (9 December 2026: built, not yet seen on the TV)

The household, the same day: «Los "capítulos" mientras se reproduce una peli no aparecen, aunque sí están marcados en la
barra de reproducción». The bar drew the file's chapters as ticks, and nothing reached them. Capítulos lists them in a
side panel, as Kodyfin's did (`player/Chapters.kt`, `Panels.kt`'s `ChaptersPanel`; `ChaptersTest`).

- **The pill.** «Capítulos» (Iconos' list beside a play mark, Lucide's list-video: Episodios keeps its own list) for a
  Jellyfin film or episode with two chapters or more, never a channel, a song, a trailer or a game. It sits beside
  Episodios for an episode and beside Audio y subtítulos for a film, the two ways about what plays, before Información.
  An episode's whole row (Audio y subtítulos, Episodios, Capítulos, Información, Reparto, ¿Qué me he perdido? and the
  next episode) measures about 1,660 px from 120, inside the right-hand margin (the shot without ¿Qué me he perdido?
  ends at 1,470).
- **The panel**, Episodios' frame and motion (the dim, the panel in from the right in 260 ms, Left and Right going
  nowhere, Up at the first row and Down at the last neither): «Capítulos», then a row a chapter by start, the one playing
  ticked in the accent with its name a little bolder, focused as it opens, second from the top where the list is
  longer than the panel (sixteen rows without pictures fit whole, eight with them; before the first chapter's start
  nothing is ticked and the first row takes the focus). A chapter's name is
  the file's own, else «Capítulo 4» by its place: a name that only numbers it («Chapter 04», «Capítulo 04», «Scene 4»,
  «Part 2», «04») or tells a time («00:21:00.000») counts as none, and one read in the wrong encoding is mended first
  («CapÃ­tulo 04»). Its start is written as the bar writes times (21:00, 1:17:00). Marks a second apart are one chapter,
  one at the file's end none; fewer than two, no pill.
  - Without pictures the rows are Audio y subtítulos', 56 px, the starts in a column at the right (each row keeps the
    tick's room). The friend's server makes none: no chapter of its 120 newest films and 120 newest episodes has one
    (counts only); 40 of those films have chapters, and 324 of their 372 names only number them.
  - With Jellyfin's pictures (its libraries' chapter images, never asked for: the server stays as it is) the rows are
    Episodios', 110 px, each picture on the still's plate at 172x96 (`/Items/{id}/Images/Chapter/{index}`, by its place
    in Jellyfin's list, with its tag, `fillWidth` and `fillHeight`; `check_routes.py`: ok), asked only as its row comes
    into the list; a chapter without one keeps the plate. Nothing is asked for a file without them.
- **Pausing**, as Audio y subtítulos: it pauses as it opens and plays again as it closes only what it paused.
- **OK on a row** goes to the chapter's start and closes the panel; the controls show with the bar focused, as after a
  Left or Right, and go 5 s later. What the panel paused plays again; a video paused before waits at the chapter's start.
  An opening or a recap that starts there was chosen: it offers Saltar intro or Saltar resumen and is never skipped by
  itself (`Controls.toChapter`), nor where a doubled mark puts the part a moment after the row's start. The log says
  `player: a chapter picked, 4 of 16`.
- **Back** closes it, the focus back on «Capítulos».
- **The bar.** While the seek bar has the focus, the chapter under the knob says its own name beside the time («30:34 ·
  El mapa robado»), following the knob as Left and Right add up, and fades as the focus leaves the bar (220 ms); a
  chapter that only numbers itself says nothing.
- Nothing of it is written to Jellyfin; it reads the item's chapters, already read to play, and their pictures where
  there are any.
- On the PC: `-Pshots.only=osdCapitulos,osdCapitulosNumerados,osdSerieCapitulos,osdPaneles` (a film with named chapters
  and pictures, the same film with sixteen numbered ones and none, an episode's longest row of pills and its chapters).

### To see on the TV, in order

1. A film with chapters (most of the friend's, numbered): Down twice, then Right twice: «Capítulos», after Audio y
   subtítulos. An episode with chapters: after Episodios, the whole row inside the screen with ¿Qué me he perdido? and
   the next episode. A film without chapters, a channel, a song and a trailer: no pill.
2. OK: the panel comes in over the paused video (the top left says it waits), «Capítulo 1…» with their starts in a
   column, the one playing ticked and focused (second from the top in a list longer than the panel); the subtitles
   left of the panel at their height. Its starts agree with the bar's ticks.
3. Down to the last row and Up to the first: the list scrolls under the focus, which never leaves the panel.
4. Back: the panel goes, the video plays again, the focus on «Capítulos». Paused before opening: it stays paused.
5. OK on a chapter further on: the picture goes to its first frame and the bar shows its start, focused; the controls
   go 5 s later. Paused before: the picture waits there. The log: `player: a chapter picked, …`.
6. A film whose file names its chapters: the panel says their names; with the bar focused the name shows beside the
   time, and Left and Right change it as the knob crosses a chapter; a pill focused, it fades.
7. An episode whose file names its opening («Opening»), with Ajustes' intros skipped by themselves: pick that chapter,
   and the opening plays with Saltar intro offered.

The rows with pictures are seen on the PC only (`osdCapitulos`): the friend's server makes no chapter pictures.

## The skips' online databases: TheIntroDB, IntroDB and AniSkip (10 December 2026: built, not yet seen on the TV)

The household's word of 10 December 2026: «los saltos de sectores no siempre aparecen, intuyo que usamos solo los de
Jellyfin, pero en Kodyfin usábamos algo extra que de una base de datos online capturaba más de ellos». Right: Vesper's
skips came from the files' chapter names alone (19 of the 80 newest episodes name their opening), where Kodyfin also
asked three public databases. Vesper now asks them as Kodyfin did (its kodyfin.segmentsources, segments, segmentcache and
skips.find), with the server's own media segments, and makes one plan of every mark (`player/SegmentSources.kt`,
`SegmentCache.kt`, `SegmentLookup.kt`, `SkipPlans.kt`; a few lines in `Playback.kt`, `Osd.kt`, `EndPanel.kt`,
`EndCredits.kt`, `PlaySettings.kt`, `PlayReports.kt`, `anime/FillerKeeper.kt` and `jellyfin/Guard.kt`; tested in
`SkipPlansTest`, `SegmentSourcesTest`, `SegmentCacheTest` and `SegmentLookupTest` with made-up answers and invented ids;
nothing was asked from the PC but `check_routes.py`'s three examples).

**What is asked, and when.** A Jellyfin film or episode starts with its chapters' marks at once, as before; then what
the device keeps for that file, and in the background whatever it does not keep, all at once, each within 3 s. Playback
never waits: the skip, the bar's marks, the card and the end panel follow the plan as it comes.

- The server's media segments (`GET /MediaSegments/{itemId}`: none on the friend's server, which has no intro-skipper
  plugin, but read should one come).
- TheIntroDB (`GET api.theintrodb.org/v4/media`): by the series' TVDb id, else TMDb, else IMDb, with the season, the
  episode, the episode's own TVDb id and the file's length (which picks the release); a film by its own ids.
- IntroDB (`GET api.introdb.app/segments`): by IMDb id with the season and episode, or `is_movie` for a film.
- AniSkip (`GET api.aniskip.com/v2/skip-times/{malId}/{episode}`), for anime alone: the MyAnimeList entry and episode from
  Fribb's map that the filler work keeps (`anime-map.tsv`), so not before the daily work has fetched it once.
- An episode is asked by its series' ids, which one request for the series brings (kept for the playback, 5 s at
  most): without them nothing is asked, rather than a «none» kept for days.
- Past an episode's middle, the next one is looked up the same way (`ahead`), so its marks are there as it starts.
- A file that plays more than 3 s longer or shorter than the server said is looked up again by its own length.
- Kept on the device (`files/segments.json`): found 30 days, nothing found 3 days, a failure an hour, per item and file
  length (a file within 3 s of a kept one is that one), the newest 3000 items. The databases' terms: client-side, for the
  household's own library, cached, never in bulk; the User-Agent is `vesper (Android TV)`.

**How the marks combine** (Kodyfin's rules, `SkipPlans`):

- A mark is **sure** from the server's media segments; from the chapters of a file with three chapters or more; from
  TheIntroDB when its release is the file's (within 3 s) and two or more people sent it; from AniSkip when its episode's
  length is within 3 s of the file's; or when two sources agree (start and end within 2 s; credits by their start,
  keeping the longest end). Anything else is **probable**.
- A mark that cannot be right is dropped: an intro under 10 s or over 3 minutes, a recap under 5 s or over 4, either past
  60 % of the file, credits under 10 s, a preview under 5 s, anything past the end (2 s past it is cut there; credits and
  previews, which run to their release's end, up to 90 s past it). AniSkip's
  openings and endings sung over the story (mixed-op, mixed-ed) are never skipped.
- Per kind the surest wins: sure first, then the server, the chapters, TheIntroDB, IntroDB, AniSkip, then the earliest.
  So the file's chapters keep their word where they have one, and the databases fill in what they do not mark.
- A preview right after the credits joins them. More than 20 s of picture after sure credits is a scene, never covered
  (a film's from IntroDB's post-credits scene too); a source's second piece of credits after it is where the card waits.
- A probable mark's end may be another release's: up to 90 s of picture after it is that release's slack, never a
  scene. Probable credits leaving more, with nothing naming a scene there, are not this file's: the next source's are
  taken, or none.
- An episode with no credits mark at all: where two or more of the series' episodes kept on the device agree within 5 s
  on how far from the end their credits start, that distance, as a probable mark.

**What a mark does.**

- A sure one, as chapters did: Ajustes' Intro and Resumen say whether it skips by itself or asks.
- A probable one always asks (Saltar intro, Saltar resumen), and its skip lands a second before the mark's end. With Intro
  on Preguntar, y sola al ver seguidos, Saltar intro pressed on a probable mark makes that source's intros of the series
  skip by themselves too while the binge lasts.
- A chapter picked in Capítulos where an opening or a recap starts, whichever source marks it, is reached as by a seek:
  its button, never a skip by itself.
- The card comes at the credits, as before, but never over a scene after them: it waits for the credits after the scene,
  or does not come (the next episode then plays at the end). It counts down at credits at most 5 minutes before the end:
  sure ones, and since 16 December probable ones of the file or a database that leave 20 s of picture after them at
  most (no room for a scene). At other probable ones (an anime's ending, its epilogue after it) and at the series'
  guess it says Siguiente episodio with no count, and the next episode plays at the end, as with Ver créditos. With no
  credits mark it is as before (30 s before the end, counting).
- Sure credits count the title watched from their start (the report says its end), now from the databases too.
- The end panel: sure credits say where they start; a probable mark from a database counts only near the dialogue's last
  line (from a second before it to 2 minutes after), or anywhere in the last 12 % when the dialogue cannot be read.
- One change from before: chapters in a file with fewer than three chapters are probable now (Kodyfin's rule), so its
  opening asks instead of skipping by itself, and its credits neither count down nor count the title watched.

**13 December 2026: the card that never came** (built, not yet seen on the TV). The household, at an episode's end:
«el salto de créditos no sale al final».
- What happened:
  - The file was 26 s shorter than TheIntroDB's release. TheIntroDB's credits end at that release's end, so they ran about 30 s past the file's end, and were dropped.
  - IntroDB's credits, ten minutes before the end, were taken instead. The ten minutes after them counted as a scene, so no card came.
- What changed:
  - Credits and previews may now run up to 90 s past the end, and are cut there.
  - A probable mark's end never makes a scene. Up to 90 s of picture after it is slack. With more, and nothing naming a scene, the mark is dropped.

**16 December 2026: the card's countdown** (built, not yet seen on the TV). The household: «El skip credits sale, pero
no tiene cuenta atrás, aunque esté configurado».
- What happened: the same episodes as on 13 December. Their credits are TheIntroDB's from a release 26 s longer, cut at
  the file's end: a probable mark, and the card counted down only at sure ones, so it said Siguiente episodio alone.
- What changed (`SkipPlans.counts`): probable credits of the file or a database count down too when they leave 20 s of
  picture after them at most, as little as sure credits leave before a scene: nothing can follow them but the end.
  - With more after them it may be another release's slack or an epilogue (an anime's scene after its ending), which
    a countdown would skip: there the card still only says what comes, and the next episode plays at the end.
  - The series' guess (its other episodes' credits) says nothing of what follows it: no count either.
  - What is left: a probable mark whose start comes early (a file longer than the database's release, the difference
    at its start) brings the card, and now its count, a few seconds before the credits; Ver créditos stops it.
- What to see on the TV: one of those episodes, at the credits: the card says Siguiente episodio en 10 s (Ajustes'
  value), its line grows, a pause holds it, and the next episode plays when it ends; Ver créditos puts it away.

**The Guard** lets each database's one read through and nothing else to their hosts: GET, HTTPS, the one route, with
the query names Vesper sends. `python -I native/tools/check_routes.py --segments` checks each route, its parameters and
the fields read against the databases' own API documents (TheIntroDB 4.0.0, IntroDB 1.0.0, AniSkip 2.5.1: all ok on
10 December 2026; TheIntroDB's is YAML, read with PyYAML) and asks each once with its document's public example (each
answered 200); the full run checks them with the rest. Ajustes › Acerca de names the three databases.

**Logs** (states and counts, never a title or an id):

- `segments: plays: jellyfin none, theintrodb found 2, introdb none, aniskip failed in 0.8 s; marks: intro theintrodb,
  credits chapters?` (a ? is a probable mark; `marks: none` without any; `, a scene after the credits` when one is
  kept clear), or `segments: plays: all kept; marks: …` when everything came from the device.
- `segments: ahead: …` for the next episode.
- `segments: the series' ids did not come: nothing asked`, `segments: the file plays N s, not N s: looked up again`,
  `segments: the look-up: …` and `segments: the look-up ahead: …` (a failure's types and frames).

### To see on the TV, in order

1. Install; an episode whose chapters name its opening: Saltar intro as before, and within a few seconds one
   `segments: plays: …` line, states and counts only.
2. An episode with no chapters (most of the server's): if a database knows it, Saltar intro comes as the opening plays,
   and the bar marks it; the log's `marks:` says from where, and a ? where probable.
3. A probable opening: the button, never a skip by itself; OK lands a second before its end. With Intro on Preguntar, y
   sola al ver seguidos, after one press the next episode's opening from the same source skips by itself.
4. An anime episode, once the daily work has run since the install: `aniskip found N` or `aniskip none` in the line.
5. Past the middle, `segments: ahead: …` once; the next episode then starts with `segments: plays: all kept`.
6. The card: at sure credits it counts down as before, and at probable ones that run to the end (16 December); at
   probable ones with more than 20 s after them it says Siguiente episodio with no count, and the next episode plays
   at the end. An episode with a scene after its credits: no card over the scene.
7. A film IntroDB knows a scene after the credits of: the end panel steps aside for it.
8. The same episode again: `all kept`, no requests (for 30 days; 3 days where nothing was found, an hour after a
   failure).
9. Ajustes › Acerca de: the line names TheIntroDB, IntroDB and AniSkip.
10. Capítulos on an episode whose opening a database marks and no chapter names: the chapter where it starts plays with
    Saltar intro offered, never skipped by itself.
11. With the household's OK (the TV writes for real): an episode they are watching anyway, stopped in its sure credits,
    shows as watched in Jellyfin.
12. An episode whose database knows another release (the log's `credits theintrodb?`), its credits running to the end:
    at the credits, the card counts down (16 December, below).

## Pódcasts (10 December 2026: built, not yet seen on the TV)

The household's wish of 9 December 2026 ("los podcasts no están"): podcasts inside Música, from the open web
(`music/Podcast.kt`, `music/PodcastFeeds.kt`, `music/PodcastStore.kt`, `music/Podcasts.kt`, `ui/MusicaPodcast.kt`, with
a few lines in `music/MusicHub.kt`, `music/MusicService.kt`, `ui/Musica.kt`, `ui/MusicaParts.kt`, `ui/Sonando.kt`,
`dream/NowPlaying.kt` and `jellyfin/Guard.kt`; tested in `PodcastTest` and `OutsideReadsTest`; on the PC, the shots
`musica-podcasts`, `musica-podcast` and `sonando-podcast`: `python native/tools/shots.py musica-podcasts musica-podcast
sonando-podcast`).

- **Where they come from.** Apple's podcast directory, the one open to anyone with no key or account: Spain's top 25
  (the RSS feed generator's chart, `rss.marketingtools.apple.com/api/v2/es/podcasts/top/25/podcasts.json`), each then
  looked up for its feed, all 25 in one request (the iTunes Search API's `itunes.apple.com/lookup`), and Música's Buscar
  (its `itunes.apple.com/search`, podcasts in Spain, 20 at most). Then each podcast's own RSS feed for its episodes, read
  as its page opens (kept 30 minutes in memory, the 12 last read): 300 episodes at most, the newest first, 16 MB at most,
  read with no external entity or DTD. Only a podcast whose feed is HTTPS shows, and only an episode whose sound is.
- **Asked once a day at most**, as Música opens (the radio's rule: never at the app's start, never by a timer), and kept
  on the device (`podcasts-top.json`): the row draws from the kept chart at once. A feed is asked only as its page opens.
- **The row.** Para ti's «Pódcasts», right under Radio en directo, comes in by the radio's rule (only while the focus is
  above its place, so the rows never move under it). The podcasts followed (those in Mi lista) first, as they were when
  Música opened (one followed meanwhile comes first at the next opening, so the row never changes under a card Back
  comes back to), then the chart. The hero tells one ("PÓDCAST", its name, who makes it and its genre, "OK lo abre"). Música's Buscar has a
  row of Pódcasts after the lists.
- **A podcast's page** (an album's page's places): its artwork, name, who makes it and its feed's own summary (three
  lines); Reproducir (the episode left halfway, else the newest not heard) and Mi lista's heart, its follow (Radio, music
  and pódcasts in Mi lista, below); at the right its episodes, where an album's songs are, newest first, each with its day (Hoy, Ayer, «3 dic», the year where it is not this one), its
  length, how far it was heard (a bar and «Quedan 12 min») or Escuchado, and the start of its notes. OK plays one from
  where it was left and opens Sonando ahora. A feed that does not come says so where the episodes go.
- **Sonando ahora for an episode** (dark, as for a song): the episode's picture (else the podcast's) on the podcast's
  own light, the episode's name, the podcast and its day, the bar and its times, 15 s back, Pausa (one width with
  Reproducir), 30 s on and Detener; at the right its notes, as the feed gives them. The media keys pause and play, and
  rewind and fast-forward (or previous and next) go 15 s back and 30 s on. The capsule says "Sonando · <episode>".
- **Where it was left**, on the device alone (`podcasts.json`): every 15 s while it plays and as it pauses, ends or
  gives way; it goes on 2 s before that place, from the start under 15 s in, and once heard to its last minute it is
  Escuchado and starts again from the start; the newest 400 episodes kept, 200 podcasts followed. Nothing is sent
  anywhere: not to Apple, the feeds or an account. A change made before the file was read (a pick in the first instant
  after the app's start) reads it first, so nothing kept is lost.
- **The Guard** (`jellyfin/Guard.kt`'s `OutsideReads`, a client of its own, `VesperApp.outside`): everything the pódcasts
  ask goes by GET alone (no HEAD, no other method), by HTTPS alone, with no name or password in the address, no
  Authorization, Cookie or Jellyfin header and no cookie jar, follows no redirect to plain http, and reaches public
  addresses alone, directly: a feed that names the home network, this device, the VPN's 100.64/10 or a reserved range
  fails, checked before the request and again on each connection (each hop of a redirect, a name that resolves home).
  Apple's own hosts take their documented routes alone: `/search` and `/lookup` on itunes.apple.com, the top podcasts'
  route on rss.marketingtools.apple.com. The artwork (Apple's mzstatic.com, or the feed's own) goes through that client
  wherever it is drawn: Música's cards, the page, Sonando ahora's light, and now the
  music session's own picture too (the notification, Google TV's media card), which Media3 fetched with Android's own
  HTTP, past the Guard: it loads through the outside client now, the songs' and stations' covers as well.
- **Logs** (`podcasts:`): counts, times and error classes, never a podcast or an episode; a refused read says only why
  (`guard refused an outside read: …`).
- **Hosts added**: rss.marketingtools.apple.com (the chart), itunes.apple.com (lookup and search), Apple's artwork on
  is1-ssl.mzstatic.com to is5-ssl.mzstatic.com; then each podcast's feed host, the hosts of its episodes' sound (and the
  counting redirects some feeds put before them) and of its pictures, each by HTTPS.
- **Checked from the PC** (9 December 2026, a handful of requests, read only, none since): the chart's shape and a
  lookup of three (their feeds on a broadcaster's own hosts), a search, two feeds (1.8 MB and 0.7 MB, a broadcaster's
  and an independent one). `PodcastTest`'s chart, answers and feeds are invented, their addresses too.

### To see on the TV, in order

1. Música › Para ti: «Pódcasts» under Radio en directo, the artwork sharp, names and lines under them. The first
   opening of the day asks for the chart (the log: `podcasts: N in the chart, in … ms`); the next draws it at once.
2. OK on a podcast: its page, the episodes coming (the log: `podcasts: a feed of N episodes read in … ms`), their
   days and lengths; the summary's three lines; Right from the heart lands on the first episode in view.
3. Reproducir: Sonando ahora with the episode's picture, the time to the first sound, the sound on the soundbar; 15 s
   back and 30 s on, by the buttons and by the remote's media keys.
4. Back to the page: the episode's bar and «Quedan …»; Back to Para ti, the capsule's "Sonando · …" on Inicio and a
   title's page, its pause.
5. The heart on a podcast's page (it goes in Mi lista); Música left and opened again: that podcast first in the row. The
   heart again: gone from the front at the next opening.
6. Detener halfway through an episode; Reproducir on its page later (after Vesper is closed too): it goes on 2 s before
   where it stopped. One heard to its last minute: Escuchado, and Reproducir picks the next not heard.
7. Ten minutes with no key while an episode plays: the screensaver, the episode named under its clock. Google TV's own
   media card (the Home button's panel) with the podcast's artwork.
8. Música › Buscar: a podcast's name (one in Spanish, say «historia»): the Pódcasts row after the lists, OK opens it.
9. A film from a title's page while an episode plays: the episode pauses before the film's first frame, its place kept.
10. The log: `podcasts:` lines with counts and times only, and no `guard refused an outside read` in normal use.

## Radio, music and pódcasts in Mi lista (10 December 2026: built, not yet seen on the TV)

The household's wish of 10 December 2026 ("no puedo poner radios y música en mi lista, ni podcast, sería una función
guay"): live stations, albums, playlists, artists and pódcasts in Mi lista, kept on the device alone
(`music/MusicSaved.kt`, with a few lines in `ui/MiLista.kt`, `ui/CardMenu.kt`, `ui/Musica.kt`, `ui/MusicaParts.kt`,
`ui/MusicaPodcast.kt`, `music/Radio.kt`, `music/PodcastStore.kt` and `MainActivity.kt`; tested in `MusicSavedTest`; on
the PC, the shots `milista-musica`, `musica-album`, `musica-artista`, `musica-podcast` and the menu on `musica`, Suite's
`musicaMenu`).

- **What goes in.** A live station, an album (a single too), a playlist (a mix and YouTube Music's own lists too), an
  artist, a podcast. Never a song: a song's Me gusta (YouTube Music's own, in Sonando ahora) is its list.
- **Kept on the device alone** (`mylist-music.json` in the app's files: each item as its card draws it, with the time it
  went in; the newest 300; a station in the radio list's own shape, `StationJson`): nothing is written to YouTube Music's
  account, to Apple or to Jellyfin, and an album or an artist put in Mi lista is not saved, liked or followed anywhere
  else. A podcast's place in Mi lista is its follow (`podcasts.json`, the pódcasts' own file), so the two are one: Música's
  Pódcasts row puts the ones in Mi lista first, as it put the followed ones.
- **How it goes in and out.** OK held on a card of Música (Para ti's rows, the library's, an artist's rows, Buscar's
  results, Radio en directo, Pódcasts) opens its menu, as a title's does: its kind over its name, then what OK does
  (Abrir, or Escuchar for a station) and Añadir a Mi lista or Quitar de Mi lista; Abrir and Escuchar act once the menu
  has gone. OK held on a song is OK, as before. An album's, a playlist's, an artist's and a podcast's page have the
  pages' round heart last in their row of buttons (nothing before it moved), filled while it is in Mi lista; OK adds it or
  takes it out at once. A podcast's page had Seguir and Dejar de seguir: the heart is them now, and its episodes moved
  to where an album's songs are.
- **Mi lista** keeps Jellyfin's rows first (Películas, Series), then one row for each kind of music, the last put in
  first: Emisoras, Álbumes, Listas, Artistas, Pódcasts, each with how many, on Música's square cards (a station's logo
  whole, an artist round, a person where an artist has no photo). They come once Jellyfin has answered (or could not, or
  is not set up), so Jellyfin's rows never come in over them, and they show without Jellyfin too (its word only where
  nothing shows). Rows of music are Música's height, so the rows move to each one's own top. The hero tells a card of
  music as Música's does (its cover, its kind, its name, its line, what OK does) over its cover's light. OK on a station
  puts it on and opens Sonando ahora; on the rest, its page of Música opens over Mi lista (the rail marks Mi lista; Back
  comes back to the card); held, the same menu, with Quitar de Mi lista, which takes it out of its row at once (the
  focus to the card now in its place, or to the row now in its place when it was a row's last).
- **Logs**: `mylist: music saved, N kept` and `taken out`; `menu: a music card's, 2 choices`. Never a name.

### To see on the TV, in order

1. Música › Para ti: OK held on an album, then on Radio Nacional, then on an artist: each menu's kind and name,
   Abrir or Escuchar, Añadir a Mi lista. Añadir on each; the menu goes and the focus is back on the card. OK held on a
   song of Selección rápida: it plays, as OK.
2. A podcast's page: the heart last after Reproducir, empty; OK fills it, nothing moves. An album's page (after Artista)
   and an artist's (after Mix): the same.
3. Mi lista: Películas and Series as before, then Emisoras, Álbumes, Artistas and Pódcasts, the last added first,
   with their counts; down through them (the rows settle at each one's top, the one above fading), the hero telling
   each card over its cover's light.
4. OK on the station: it plays, Sonando ahora opens; Back to Mi lista on its card. OK on the album: its page over Mi
   lista, the rail's mark on Mi lista, Reproducir plays it; Back twice to the card. The same with the artist and the
   podcast.
5. OK held on a card in Mi lista: Quitar de Mi lista; it leaves its row at once, the focus on the next card; the last
   of a row: the row goes, the focus on the row now in its place.
6. Música's Pódcasts row: the podcast put in Mi lista first, at Música's next opening.
7. Vesper closed and opened again (or the TV restarted): Mi lista's music as it was.

## More in Sonando ahora: the artist, the album, Mi lista (10 December 2026: built, not yet seen on the TV)

The household's wish of 10 December 2026 ("en la música me faltan controles, como poder entrar al artista durante la
reproducción"): the names under what plays open their pages, and a station's and an episode's Sonando ahora have Mi
lista's heart (`ui/MusicLinks.kt`, with a few lines in `ui/Sonando.kt`, `ui/MusicaRadio.kt`, `ui/MusicaPodcast.kt` and
`ui/Musica.kt`; tested in `SonandoLinksTest`; on the PC, the shots `sonando`, `sonando-radio`, `sonando-podcast` and
Suite's `sonandoEnlaces`).

- **The names under the song are links.** Its artists and its album, as the line under its name wrote them, with the
  redesign's dots between (MetaLine's): each with a page of its own on YouTube Music (an artist's channel, an album) is a
  link, lit as a pill is when focused (the page's fill a little past the words, its ink), the words keeping their place.
  Up from the bar over the controls reaches the first link (the first artist, where they have a page); Left and Right go
  along the names; Up again reaches Letra and A continuación; Down goes back to the bar (since 10 December 2026: the bar
  takes the focus between the names and the controls, see Sonando ahora's bar under the remote).
  OK opens the artist's page or the album's over Sonando ahora; the music goes on (the capsule's bars), and Back comes
  back to Sonando ahora, Pausa focused. From a page opened so, Sonando ahora again (the capsule's mark) and the same name
  go back to that page rather than opening a second one. A name with no page (a song with no album, an uploader YouTube
  Music links nowhere) stays plain words, and a line with no link at all is the plain line it was. Two lines at most, as
  the line was: the name that reaches past the second is cut short, those after it left out.
- **An episode's podcast** is a link the same way: Up from its bar, OK opens the podcast's page (its other episodes),
  the episode going on.
- **Mi lista's heart** comes last in the row of a station's Sonando ahora (after Detener; Right from it goes on to the
  station in Emisoras) and of an episode's (the podcast's follow, as on its page), filled while it is in Mi lista; OK adds
  it or takes it out at once. Nothing before it moved. A song has none: Mi lista keeps albums, artists and playlists,
  which its names open, with their hearts.
- **Left out**, on purpose: Aleatorio, Repetir and Iniciar radio. Me gusta, last in a song's row, fades in once the
  account is read, so a button after it would move; a second row has no room under the controls (the screen's safe
  area); a song played from a card already plays with its radio after it (`MusicHub.radio`), and an album's, a
  playlist's and an artist's pages have Aleatorio.
- **Logs**: `sonando: the artist's page from what plays` (the album's, the podcast's), with `, the one under it` when it
  goes back to the page under Sonando ahora. Never a name.

### To see on the TV, in order

1. Música: a song of Selección rápida with two artists if one is there (it plays, Sonando ahora opens, Pausa focused).
   The line under its name: the artists and the album with dots between, nothing else moved. Up twice (the bar, then the
   names): the first artist's name lit; Right along the names to the album's; Down: the bar; Up twice: Letra, as before.
2. OK on the artist's name: their page over Sonando ahora, the music going on (the capsule's bars, the sound). Back:
   Sonando ahora, Pausa focused.
3. Up twice, Right to the album's name, OK: its page, the music going on; Back.
4. On the artist's page opened from Sonando ahora, Up to the capsule and its mark: Sonando ahora. Up and OK on the same
   artist (Up twice): back to their page (Back from it leads to Sonando ahora, then to where it was opened from).
5. A song with a long title or many artists (a collaboration): two lines at most, the last name cut short.
6. A station on air: Right from Detener to the heart, OK: filled, nothing moved; Mi lista's Emisoras has it. Right from
   the heart: the station in Emisoras.
7. An episode: Right from Detener to the heart (filled where it is followed). Up twice: the podcast's name; OK: its page,
   the episode going on; Back.

## Music keeps the TV awake (10 December 2026: built, not yet seen on the TV)

The household (10 December 2026): the music stops when the TV goes to sleep after a while without a key. Google TV's
own sleep (its energy setting for turning the screen off: Settings.Secure's `sleep_timeout`, 30 minutes on the TV,
1800000) ends the screensaver and puts the TV to sleep that long after the last key, music or not, and the music with it
(`music/MusicAwake.kt`, with a line in `music/MusicService.kt` and in `VesperApp.kt`; tested in `MusicAwakeTest`).

- **While music plays** (a song, a station, an episode: whatever Música's player plays), Vesper sets `sleep_timeout` to
  never (-1), keeping the household's value in its own prefs first (`music-awake`, written before the setting, so a run
  that ends mid-song leaves it to put back).
- **It puts their value back** once the music has stopped, ended or stayed paused for a minute; at once when Música's
  player service ends; and as Vesper starts, where a run that ended mid-song left a value kept (no music plays then).
- **The household's own change wins**: the value goes back only where the setting still holds Vesper's -1; one they set
  meanwhile stays, and Vesper forgets the one it kept; music later keeps their new one. A TV that never sleeps by it (-1
  already, or no value written) is left alone.
- **Left as they are**: the screensaver's time (`screen_off_timeout`, 10 minutes: Vesper's own screensaver, the song
  under its clock, still comes) and Android's check after hours without a key (`attentive_timeout`, 4 hours on the TV:
  past it the TV asks whether anyone is there, and sleeps without an answer).
- **Ajustes › Reposo's Apagar la tele tras** (13 December 2026) is the household's value too (`MusicAwake.choose`,
  `AwakeSteps.whenChosen`):
  - chosen while the hold is on (music playing, or paused within its minute), it becomes the value kept, the setting
    staying -1, and the hold puts the new choice back once the music is quiet;
  - chosen while music plays with no hold (the TV had never), a time starts the hold;
  - else it is written.
- Writing takes WRITE_SECURE_SETTINGS (`apps/SecureSettings.kt`), which the computer granted the TV; without it (the
  PC's emulator) Vesper only says so in the log, once.
- **Logs**, states only, never a value: `awake: music plays, the TV's sleep held off`; `awake: the music is quiet, the
  TV's own sleep back`; `awake: the TV's own sleep back, left held by Vesper's last run`; `awake: the TV's sleep was
  changed meanwhile, left as it is`; `awake: Vesper may not write the TV's settings, so it sleeps as it is set`;
  `awake: the TV's sleep could not be read (...)`, `could not be held off`, `could not be put back yet`.

### To see on the TV, in order

1. Before: `adb shell settings get secure sleep_timeout` says 1800000.
2. A song plays (Música, Selección rápida): the log says `held off`, and `sleep_timeout` says -1.
3. No key: at 10 minutes the screensaver (the song under its clock); past 30 minutes the music still plays and the TV is
   on.
4. A key, then Pausa: a minute later the log says `the TV's own sleep back`, and `sleep_timeout` says 1800000 again.
   Left without a key, the TV sleeps 30 minutes after the last key, as before.
5. Music again, then Detener: a minute later the same.
6. Music playing, then Vesper force-stopped (`adb shell am force-stop com.vesper.tv`): `sleep_timeout` stays -1; Vesper
   opened again: the log says `left held by Vesper's last run`, and `sleep_timeout` says 1800000.
7. A station and an episode: the same `held off` while they play.
8. The household's own change: music playing, the energy setting set to an hour in Google TV's settings, then Pausa: a
   minute later the log says `changed meanwhile` and `sleep_timeout` says 3600000; put it back to 30 minutes after.

## Sonando ahora's bar under the remote, and the apps' banners sharp (10 December 2026: built, not yet seen on the TV)

The household's notes after trying the music on the TV, 10 December 2026: «la barra de progreso de reproducción de música
no es navegable y que ahora no cubre todos los botones de abajo quedando el like fuera y se siente raro», and «los logos de
apps se ven un poco blurry» (`ui/MusicBar.kt`, with a few lines in `ui/Sonando.kt`, `ui/MusicaPodcast.kt`,
`ui/MusicaRadio.kt`, `music/MusicHub.kt`, `apps/AppCatalog.kt`, `ui/AjustesApps.kt` and `ui/look/Cards.kt`; tested in
`MusicTimeTest` and `CardsTest`; on the PC, the shots `sonando`, `sonando-pausa`, `sonando-me-gusta`, `sonando-podcast`
and `sonando-radio`).

- **The bar takes the focus** (a song's and an episode's), as the video player's does: Up from the controls reaches it
  and its knob comes (14 px, in 220 ms; none at rest, as before). Left and Right take it 10 s back or on, the presses
  adding up and a held key too, the time under it following the knob; the music goes there 650 ms after the last key, at
  once as the focus leaves the bar, or on OK, which pauses and plays as on the video player's bar. Left and Right never
  leave it. Up from it reaches the names over it (Sonando ahora's links), Down reaches Pausa. A station is live: no bar.
- **Five round buttons spread under the bar, from end to end**: Anterior, Pausa, Siguiente, Detener and Me gusta (an
  episode's: 15 s back, Pausa, 30 s on, Detener and Mi lista's heart), 40 px apart. Pausa is one round button for Pausa
  and Reproducir, as the video player's: the pill with its word (224 px, sized for Reproducir) put Me gusta past the
  bar's end, at 720. Me gusta's place is kept while the account is read, so nothing moves as it fades in; signed out, the
  four others spread over its place. A station's three (Pausa, Detener, the heart) keep the same 40 px.
- **The apps' banners** are made at the size their card draws them focused: the card's 8 % and its picture's own 5 %
  within it (`CardShape.focusedW`: 363x204 for Inicio's tiles, 200x112 for Ajustes › Aplicaciones' grid). They were made
  at 346x194, the card's 8 % alone, and the picture's zoom stretched them 5 % on the tile looked at; Ajustes' grid drew
  Inicio's at 55 %. A banner shipped larger (an xxxhdpi banner is 1280 px wide) is halved while it is twice the size or
  more, each step averaging four pixels into one, then filtered once to its size: one bilinear step from 1280 to 346 read
  one pixel in four and left the logos' edges ragged. A vector or an adaptive icon is drawn at four times its size, then
  halved the same way. The TV draws its interface at 1920x1080 (`wm size`: an override of the 4K panel's 3840x2160), so a
  board pixel is a screen pixel.

### To see on the TV, in order

1. A song: the five round buttons under the bar, its ends theirs (Anterior under its start, Me gusta under its end);
   Pausa round and focused.
2. Up: the bar's knob comes. Right three times: the knob and the time 30 s ahead, then the song there a moment after;
   Left: back 10 s. A held Right runs on.
3. OK on the bar: the song pauses (the play icon in Pausa's button); OK again: it plays.
4. Up from the bar: the first artist's name; Down: the bar; Down: Pausa.
5. An episode: its five under its bar (15, Pausa, 30, Detener, the heart); Up to the bar, Left: 10 s back.
6. A station: Pausa round, Detener and the heart, 40 px apart.
7. Inicio's apps: the focused tile's logo crisp (Netflix's and YouTube's wordmarks), the tiles at rest as well; Ajustes ›
   Aplicaciones' grid too.

## YouTube's pódcasts (10 December 2026: built, not yet seen on the TV)

The household's wish of 10 December 2026: «yo suelo escucharlos y verlos en YouTube de temas que me interesan sin embargo
los que me has puesto apenas me interesan, cómo puedo buscar y que me sugieran los que sí?», then «sí, prepáralo» to
YouTube's pódcasts through Música's own YouTube Music account, read only (`music/TubePodcasts.kt`, `ui/EpisodeVideo.kt`,
with lines in `music/Podcast.kt`, `music/Podcasts.kt`, `music/PodcastStore.kt`, `music/MusicParse.kt`, `music/Music.kt`,
`music/MusicHub.kt`, `ui/Musica.kt`, `ui/MusicaParts.kt`, `ui/MusicaPodcast.kt`, `ui/MusicaRadio.kt`, `ui/CardMenu.kt`,
`ui/look/Cards.kt` and `MainActivity.kt`; tested in `TubePodcastsTest`; on the PC, the shots `musica-podcasts-youtube`
and `sonando-podcast-video`: `python native/tools/shots.py musica-podcasts-youtube sonando-podcast-video`, and
`musica-podcasts-youtube --keys "down down"` for an episode in the hero).

- **Where they come from.** YouTube Music's own pages, through Música's InnerTube (the client its songs take), so where
  Música is signed in they are the household's: YouTube's suggestions from what they watch, the shows their library
  keeps, how far they got along each episode. The Pódcasts page (`FEmusic_non_music_audio`), the library's shows
  (`FEmusic_library_non_music_audio_list`) and the new episodes of the shows followed (`VLRDPN`) for the tab; a show's
  page (`MPSP<its playlist>`, its next episodes by the page's own token) for its episodes; the search with YouTube
  Music's chips for shows and for episodes. A show is a playlist (its id in Vesper "yt:<playlist>", apart from Apple's
  digits), an episode a video of it (`MUSIC_VIDEO_TYPE_PODCAST_EPISODE`). Nothing is written to the account: no
  subscription, no history, no watched mark.
- **Música's Pódcasts tab** (after Biblioteca): Tus pódcasts (those in Vesper's Mi lista, then the library's shows on
  YouTube), Episodios nuevos (the new episodes of the shows the account follows, newest first), then YouTube's own rows
  of shows and episodes as its page lists them, each kept 20 minutes as Para ti's rows are. Episodes are wide cards (427x240,
  the video's picture), with a bar where Vesper or YouTube says how far it went (from 2 %), whole once heard; the hero
  draws the wide picture, its kind (Episodio), its show, day and length, and «OK lo escucha». Signed out, YouTube's
  page still comes (its general suggestions), without Tus pódcasts' library or Episodios nuevos.
- **Para ti's Pódcasts row** takes YouTube's suggested shows now (the Pódcasts page's first row of four or more), Apple's
  chart for Spain where they do not come; asked once a day at most as Música opens, as before, and kept on the device
  (`podcasts-suggested.json`; the chart's old file goes, so the first opening after the update asks again).
- **Buscar** (Música's): Pódcasts brings YouTube's shows first, then Apple's (one name once), and a row of Episodios,
  wide, after it.
- **A show's page** (a podcast's page's places): its square artwork, name, who makes it; Escuchar (the episode left
  halfway, else the newest not heard) and Ver (the same episode's video), then Mi lista's heart; its episodes, the
  page's first ones, more as the focus nears the end (8 before it). A show opened from an episode's card (which knows only
  its name and playlist) takes its maker and artwork from its page.
- **Listening**: an episode's sound is its video's, through the songs' streams (`ytm://<video>`, NewPipe), in the music
  session: Sonando ahora, the capsule, the media keys, the screensaver and Google TV's card as for Apple's episodes.
  Sonando ahora draws the video's wide picture (480x270) and adds a sixth round button, Ver vídeo, after 30 s on.
- **Watching** (`ui/EpisodeVideo.kt`): the trailers' way, full screen over everything, music paused: the video at its
  best stream the TV plays (`YouTube.streams`, as a trailer's), the picture and «Preparando el vídeo…» until its first
  frame, then the trailer's controls (OK pauses and plays, Left and Right 10 s, Back leaves). OK held on an episode of a
  show's page watches it too. Opened from Sonando ahora it starts where the sound was and, on Back, the sound (if it was
  playing) goes on from where the video was left; at the video's end, nothing plays again. A video that does not come says «No se ha podido
  abrir el vídeo» for 2.6 s and goes back.
- **Where it was left**: one place per episode for the sound and the video, Vesper's (`podcasts.json`, as Apple's
  episodes: every 15 s, as it pauses and as it leaves), else YouTube's own (the account's bar, read from YouTube's
  answer, 95 % or more counting as seen), never written to YouTube. Escuchar, Ver and an episode's OK start 2 s before it.
- **Logs** (`podcasts:`): counts and times, never a show or an episode («youtube's, N rows (N yours, N new)»; «N youtube
  suggestions»; «an episode's video on», or «not found» and the error's class).
- **A probe for the PC** (`dev/MusicProbe.kt`, the dev provider's `music probe|clean`): YouTube Music's pages as the
  account sees them (Pódcasts, the library's shows and channels, Episodios nuevos, the episodes saved for later, Para ti), kept whole
  in Vesper's own folder on the TV for adb to pull, read only; the provider answers sizes and codes alone. The pulled
  pages hold the household's data: studied in the scratchpad and deleted, `clean` on the TV after.
- **The probe on the TV (10 December 2026, read only, deleted after):** the library's shows (5, each with its page,
  cover and author) and Episodios nuevos (5, each dated, timed, pictured, with its video and show) read whole by
  Vesper's own parsers; the saved-for-later list empty. Pódcasts' page answered the household's account with a 404 and
  anyone in Spain with its rows (Programas populares, Episodios populares and 20 topics: Psicología, Misterio, Historia
  Antigua, Economía, Inteligencia artificial...), all read by the same parsers: Vesper asks anyone's when the account
  gets a 404 (`TubePodcasts.pageOf`, `InnerTube.browseAsAnyone`, without the cookies), once a process.

### To see on the TV, in order

1. Música › Pódcasts: Tus pódcasts and Episodios nuevos where the account follows shows, then YouTube's rows; the log's
   `podcasts: youtube's, N rows`. The episodes' wide pictures sharp, their bars where the phone left them.
2. Para ti's Pódcasts row: YouTube's suggestions (the log: `N youtube suggestions`), not Apple's chart.
3. OK on a show: its page, its episodes with days and lengths; down to the end of a long one: more come, the focus kept.
4. Escuchar: Sonando ahora with the wide picture, the sound on the soundbar, Ver vídeo after 30 s on.
5. Ver vídeo: the video from where the sound was, its sound on the soundbar, Left and Right 10 s, OK pauses; Back:
   Sonando ahora, the sound going on from where the video was left.
6. On a show's page: Ver, and OK held on an episode: the video; Back: the page as it was.
7. An episode half watched on the phone: its bar on its card; Escuchar starts 2 s before it.
8. Música › Buscar: a topic («historia», «ciencia»): YouTube's shows first in Pódcasts, a row of Episodios after it.
9. The log: `podcasts:` lines with counts alone.

## Vesper en el móvil (10 December 2026: built; tried by the household on 12 December, games sent again built, not yet seen on the TV)

The household's wish of 10 December 2026: «Tampoco veo la parte del móvil y de enviar juegos fotos y cosas a la tele, ni
el mando no estamos viendo como hacíamos con kodyfin», the second step of what was left to finish (after the pódcasts,
before the review with the household). Kodyfin's companion page, rebuilt in Vesper: a page the phone's browser opens from
a QR code, with nothing to install (`phone/PhoneServer.kt`, `phone/PhonePages.kt`, `phone/PhoneLinks.kt`,
`phone/PhoneHostAndroid.kt`, `phone/PhoneService.kt`, `phone/PhoneBridge.kt`, `phone/PhoneShowLayer.kt`,
`ui/AjustesMovil.kt`, the page's `assets/phone/` (`app.js`, `app.css`, `icon.png`), with lines in `MainActivity.kt`,
`ui/Ajustes.kt`, `ui/Buscar.kt`, `trailer/`, `keys/KeyService.kt`, `dream/VesperDream.kt` and `VesperApp.kt`; tested
in `PhoneServerTest` and `PhoneLinksTest`; on the PC, the shot `ajustes-movil`: `python native/tools/shots.py
ajustes-movil`).

- **The server.** Opened as Vesper starts and whenever the network changes, on the TV's own private IPv4 address at
  home (8093, else 8091 or 8089: the wizard's 8095, 8097 and 8099 and Jellyfin's 8096 left alone), closed with no home
  network or with Ajustes' switch off. It answers only a phone on the TV's own network and only requests made to its own
  address (the Host header: a page elsewhere cannot reach it through a name of its own), four at a time, plain HTTP as
  Kodi's web server and Kodyfin's page. Its pages load nothing from elsewhere and run only the page's own script (a
  strict Content-Security-Policy, no framing, no referrer). Nothing sent is logged: the log (`phone:`) says routes,
  kinds and sizes.
- **Pairing.** Ajustes › Vesper en el móvil shows a QR code with the page's address and a six-digit code, open only
  while the section shows (ten minutes at most, a new one as it runs out); the camera opens it and the phone is paired,
  or the browser's address and the code typed. One phone a code: a new one shows at once after each. Five wrong codes
  close it until the section opens again. A paired phone holds a token of 32 random bytes in an HttpOnly cookie (Lax,
  not Strict: a page opened from the camera, another app, would get no Strict cookie along the pairing's redirect); the
  TV keeps its SHA-256 alone, eight phones at most, and Olvidar los móviles forgets them all. Every action is a POST that
  must carry the page's own header and, where the browser names them, the page's own origin and a same-origin fetch:
  another site's form or script cannot act.
- **Mando**: the D-pad, OK, Atrás, Inicio, and play or pause, 10 s back and ahead; held, an arrow repeats. With Vesper
  in front each key goes through its window as the remote's (the player's media keys too); with another app in front,
  Android's own moves of the accessibility service (the D-pad from Android 13, Atrás and Inicio) and the media keys to
  what plays. The screensaver ends on the first key, as on the remote's; with the screen off nothing wakes the TV (the
  page says it is off).
- **Escribir**: words to look for open Buscar with them typed (over Inicio, Vesper brought in front); a pasted text is
  read first: a YouTube link (watch, youtu.be, Shorts, live, embed) shows its video's name, from YouTube's oEmbed with
  the link alone sent (Kodyfin's rule), with Verlo en la tele (it plays as a trailer does, «DESDE EL MÓVIL») and Buscar
  its name; any other text, a post's from Instagram or TikTok, gives its words, its links, mentions and emoji left out
  and its hashtags read as words. Nothing of it while a video, a trailer or a game is on the screen: the page says so.
- **En la tele**: what plays in Vesper, every 2 s while the tab shows: a film or an episode (its season and number), a
  channel, a song, a pódcast's episode or a station; its bar and times, play or pause, and 10 s back and ahead (songs:
  previous and next; a station: neither).
- **Enviar**: photos, made smaller on the phone (2560 px at most, JPEG), shown on the TV full screen over everything on
  black, a new one crossfading over the last; any key takes it away. A video playing waits paused under it and plays
  again as it goes; music plays on. A photo is decoded in memory, turned as its EXIF says, and never written anywhere.
  Juegos: one file or several at once (a .cue with its .bin), into Juegos' folder (Almacenamiento interno › Juegos),
  under a free name, never over another; half sent, nothing stays. It needs All files access (Ajustes › Juegos) and
  room beyond 1.5 GB kept free.
  - The page asks the TV first, file by file, whether it takes it (`/api/game/check`): a file is never sent only to be
    turned down. A file one console alone takes by its extension goes to the top, as before.
  - Any other (a disc's .cue, .chd or .bin, a .zip, a .7z) asks «¿De qué consola es?»: the consoles Juegos plays that
    read it (for an archive, every one), with Cancelar. The choice is kept for the next files of the batch that console
    reads. It goes into that console's folder: the household's own (PSX, PS1...) when they have one, else one named
    after it.
  - An archive its console reads as it is (an arcade set, a cartridge's zip) stays one. Any other is opened on the TV
    once sent («Descomprimiendo en la tele…»; `games/Unpack.kt`, with Apache Commons Compress and XZ for Java; tested
    in `UnpackTest`):
    - what it holds goes into a folder named after it, its own top folder not repeated; one file alone goes beside the
      others;
    - it is written in a dot-folder Juegos never reads, and named at the end;
    - names that would leave the folder, hidden files and macOS' __MACOSX are left out; a Windows zip's old DOS names
      are read too;
    - room for three times its size is asked first; a 7z's dictionary may take a third of Vesper's memory, 256 MB at
      most (7-Zip's Ultra takes 64);
    - what it held must hold a game of that console, or nothing stays.
  - A file turned down is read to its end before the answer (16 MB at most), so the page shows the file's name and why.
    On 12 December every game the household sent said «no hay conexión»: the TV turned down a file it did not know by
    its name (a .cue, a .bin, their PS1 .7z) and closed the connection mid-send, which the phone's browser takes for a
    TV gone.
  - The page opened before an update loads itself again (`X-Vesper-Build`, the install's time, on every answer and in
    the page's words; checked on each request and whenever the page comes back in front), then says «Vesper se ha
    actualizado en la tele». On 12 December, after the games' fix was installed, the phone still had the old page open
    and its .7z went the old way: turned down, and «no se encuentra la tele» again. The TV's log names every game it
    turns down (`phone: a game not taken (…)`, `phone: a game turned down as it came (…)`).
  - An archive is answered as soon as it came whole (202, an id), then opened on a thread of its own, one at a time and
    below the screen's work (`PhoneServer`'s unpacker); the page asks `/api/game/opening` every 2 s («Descomprimiendo
    en la tele…») until it says the game's name or why not, waiting out three minutes without the TV. The same day,
    with the new page, a PS1 game's 7z of 238 MB came in 17 s and was opened in 131 s, and it played; but the answer
    waited for the opening, the phone's browser dropped the connection after about a minute, and the page said «no
    se encuentra la tele» while the game came.
- **Ajustes › Vesper en el móvil** (after Juegos): the QR code, the address and the code; Usar Vesper desde el móvil
  (on by default), Móviles vinculados and Olvidar los móviles. The column of sections now has thirteen rows, 2 px
  apart.

### To see on the TV, in order

1. Ajustes › Vesper en el móvil: the QR code and the address; the log's `phone: the page open on the home network`.
2. The phone's camera on the QR code: the page opens paired (Mando), and Ajustes shows a new code at once.
3. Mando: the arrows and OK move through Inicio as the remote's; Atrás and Inicio; play or pause in the player. Then
   with another app in front (YouTube): the arrows, OK, Atrás and Inicio there too.
4. Escribir: «faro» opens Buscar with it typed; a YouTube link shows its name, Verlo en la tele plays it, Back closes it.
5. En la tele with a film playing: its name, the bar moving, 10 s back and ahead, pause; with a song: previous and next.
6. Enviar › Fotos: two photos from the phone's gallery, upright, the second crossfading in; any key of the remote takes
   it away. During a film: paused under it, playing again after.
7. Enviar › Juegos:
   - a .sfc from the phone: in Juegos at once, under its name;
   - one of the household's PS1 .7z: «¿De qué consola es?», PlayStation, «Descomprimiendo en la tele…», then the game
     in Juegos' PlayStation row;
   - a .cue with its .bin picked together: the console asked once, both in its folder;
   - a file Juegos does not read (a .txt): its name and why, never «no hay conexión».
8. The TV asleep: the page says the TV is off; nothing wakes it.
9. A second phone with a wrong code five times: «Ese código ya no vale»; Olvidar los móviles: the first phone asked to
   pair again.

## Inicio from its top after hours away (10 December 2026: built, not yet seen on the TV)

Kodyfin's Fresh after hours asleep, as Netflix does: back after four hours or more out of sight (the TV asleep, another
app in front), Inicio starts again from its top as a press of Home leaves it (the focus on the first app, every row on
its first card) and its rows load again, Seguir viendo first (`MainActivity.freshAfterHours`, on Android's clock that
counts sleep, `elapsedRealtime`). Never over what plays or waits paused, a game, a trailer or a pódcast's video, nor
over a first start's wizard. The log says `inicio: fresh after N h away`. Kodyfin's second way, four hours with no key
in front, cannot happen on the TV: it sleeps after 30 minutes.

## Menos animaciones (10 December 2026: built, not yet seen on the TV)

Kodyfin's switch, last in Ajustes › Inicio (ANIMACIONES): the moves that only decorate become plain fades
(`ui/look/Motion.kt`). Every focus zoom goes through `Motion.zoom` (cards, buttons, keys, Ajustes' rows, faces, the
capsule), and the rises that go with it (a card's 8 px, its picture's parallax, a mode's card) through `Motion.moves`;
a card, which told its focus by its zoom, draws a ring in the text's colour instead. Dialogs and Leer más lose their
scale, and the player's Saltar intro, next episode card and end panel fade in where they stay. Rows and pages still
scroll, and the player's side panels still slide with its work. Shot: `inicio-menos-animaciones`.

## Detalles técnicos (11 December 2026: built, not yet seen on the TV)

Kodyfin's codec info, as a row at the foot of the player's Información: OK opens it in the panel's place, Back goes back
to its row, and nothing pauses (`player/TechDetails.kt`, `Playback.details`). Imagen: the size and frame rate playing,
the codec (HEVC's Main or Main 10) and whether the device's own decoder or Android's software one draws it, the range
(Dolby Vision with its profile from the codecs' string, HDR10, HLG or SDR) and the screen's mode now (so a refresh-rate
match shows); Sonido: the track's codec, channels and rate (E-AC-3 Atmos, TrueHD, DTS-HD...) and whether it leaves
undecoded for the soundbar; Reproducción: the seconds loaded ahead and the frames dropped since the start, read again
every second. All from Media3 on the TV, nothing asked of Jellyfin. Shot: `osd` with the keys `down down right right
right ok down*12 shot:info-pie ok shot:detalles back` (the stand-in reports a 4K Dolby Vision copy and Atmos passed on).

## Ponme al día's offer at playback (11 December 2026: built, not yet seen on the TV)

Kodyfin's offer, as its spec draws it (Recaps with Gemini): when what starts was last played a week ago or more and the
playback goes on where it was left (the same film or episode resumed within a minute of the point, or the episode after
one seen whole, from its start: `Recap.offers`), its recap is made as playback starts (`Recaps.offer`, catchUp's making
shared, kept by the same point so the title's page reads it after) and the offer shows bottom left, Saltar intro's look
mirrored: Ponme al día and «Lo dejaste hace 12 días», focused as it comes, for 10 s of playback once nothing else is on
screen (no controls, skip, card, end panel or pause screen), within two minutes of being ready or not at all. The video
plays under it; OK pauses it and opens the recap the offer made, never asked again, and Seguir viendo or Back play it again
with nothing on screen; Back on the offer puts it away, Left and Right seek, Up and Down open the controls. Where the
title was left is read from what Jellyfin said before this playback began (`NowPlaying.before`): Jellyfin counts a
playback as the last play from its start, and its position moves with it. One request to Gemini for each such playback,
none when the recap for that point is kept; the text it reads is the file's, kept on the device or read once. The log
says `recaps: ponme al día offered at playback` and `player: ponme al día from its offer`. Shot: `osd-ponme`.

## Tus servicios en Seguir viendo and Recomendado en YouTube (11 December 2026: built, not yet seen on the TV)

Kodyfin's rule 10 and its board L20 («También veo que falta la fila de recomendados de YouTube en el inicio»), from what
the TV's apps publish for Google TV's home: Android's TvProvider, read with READ_TV_LISTINGS, a permission Android asks
the household for (`apps/TvListings.kt`, `ui/TvRows.kt`, `jellyfin/ContinueOrder.kt`; tested in `TvRowsTest`).

- **Seguir viendo by the last activity** (Kodyfin's rules 2 and 3): a title begun by its last play; a series' next
  episode by the series' last play among the 100 episodes watched last, or by the episode's arrival in Jellyfin where it
  came after that play, as Netflix brings a show back with its new episode. 20 cards at most.
- **The services' cards** (Ajustes › Inicio's Tus servicios en Seguir viendo, on unless switched off): what Watch Next
  holds from the apps of the services on in Mis servicios (in progress or next, under 95 % watched, dated in the last 120
  days, with a way back to it), one card a title (its latest), 12 at most, among Jellyfin's by the same clock (Jellyfin's
  first on a tie, an undated card after every dated one). A title Jellyfin's row shows stays Jellyfin's alone (names
  compared without case, accents, signs or a trailing year). Never Jellyfin's apps', YouTube's, Plex's or Vesper's own.
  The card is the app's picture (the title in it, as Google TV draws them; without one, Vesper's cover with its name),
  the service's logo where the library's mark goes and the bar of how far along; its hero «SEGUIR VIENDO EN NETFLIX», the
  title, the episode and what is left, «OK la abre en Netflix, donde la dejaste.» OK opens the app on it, by the app's own
  intent, checked as the companion checked it (that app only, no grants); a card whose app went says «Esa app ya no está
  en la tele». Held OK: Seguir viendo en Netflix and Ocultar (hidden until the app dates the card anew).
- **Recomendado en YouTube**, under Seguir viendo (Kodyfin's place; Inicio según la hora lifts the evening's film rows
  over it): YouTube's recommended channel on the TV (its name in either language, else its first channel with videos),
  in YouTube's order, 12 at most: YouTube's own picture of each video (hqdefault, the frame between the bars), its title,
  channel and length; OK opens it in YouTube. A switch of its own among Ajustes › Inicio's rows, which asks Android's
  permission as it is turned on without it.
- **Read again** each time Inicio comes to the front (back from an app that moved its card on) and as the switches
  change, off the main thread; the rows change in place, only where something did. The log says `tv rows: N cards of the
  services for Seguir viendo, M videos of YouTube's`: counts, never a title.
- **The permission**: `tvspike.py install` grants it with the Panel rápido's (journaled, undone with its restore);
  refused in Android's question, Ajustes says where Android keeps it.

Shots: `inicio-servicios` (Netflix's next episode second, Filmin's series among Jellyfin's, Prime Video's film last, a
card's menu, the YouTube row), and `inicio`'s Seguir viendo with Filmin's card fifth.

### To see on the TV, in order

1. After the install, the log's `tv rows:` line: how many cards and videos the TV's apps publish.
2. Seguir viendo: a title left on a service of Mis servicios among Jellyfin's by date, its logo top left; whether the
   apps' pictures carry their titles (a capture only with the household's OK).
3. Recomendado en YouTube under it, with YouTube's home's videos. OK on a service's card or a video opens the app and
   may play in the household's account (its history): only with their OK.
4. Ajustes › Inicio: Tus servicios en Seguir viendo off (the cards go) and on; the YouTube row hidden and shown.

## Próximamente's line on the series page, Mi lista and Inicio's heroes (11 December 2026: built, not yet seen on the TV)

Kodyfin's rule: the series page, and the hero of a series card on Inicio and Mi lista, say when the next episode of a
series the household follows comes, from Próximamente's day list (`DailyKeeper.upcoming`, by the series' ids). On the
series page and Mi lista's hero it takes the plot's first line, the calendar before it (the bell where Avísame was
asked for) and the episode's numbers quieter after it: «Nuevo episodio · llega el lunes 14 · T2 · E9», «Nueva temporada ·
llega el 12 de febrero de 2027 · T3»; the plot keeps one line, its Leer más the whole. On Inicio the hero of a series card
in any row says it over the logo as Próximamente's own cards do (`InicioData.coming`), where neither Top 10's place nor
a service speaks first; read with the row switched off too. A day passed says nothing. Shots: `serie-proximamente`,
`milista` (Distrito Bruma's hero) and `inicio`'s series row.

## Para esta noche (11 December 2026: built, not yet seen on the TV)

Kodyfin's idea from the 8 December list: «una propuesta diaria a la hora de cenar, según lo que lleváis viendo… A la hora
de cenar será lo primero del carrusel, y encaja con Inicio según la hora». The daily AI pass (`DailyAi`) asks for it in
the same request: «Para esta noche», one of Elegidas para ti's candidates (the library's titles never begun), the one that
best follows what the household watched lately, with a reason of 25 to 60 characters checked alone as every reason is
(`Reasons.settle`); a reason that says «noche» again gives way to one made of the data, as the line says it already. It
is kept in ai-rows.json (`AiMade.tonight`; a file from before has none) and loaded as it is now: neither begun nor rated
since, with a backdrop, its copy in a library on (`InicioData.tonight`). From seven in the evening, with Inicio según la
hora on, it leads the carousel, the moon and «Para esta noche · <reason>» in the accent where a pick's reason goes, and
Elegidas para ti leaves it out meanwhile; the themed rows and Porque viste never offer it, and the rest of the day it
shows in Elegidas para ti only where Gemini chose it there too. Shots: `inicio-tarde` (`noche`, and `elegidas` without
it).

## Próximamente: the household's services and Trakt's calendar (11 December 2026: built, not yet seen on the TV)

What Kodyfin's Próximamente had and Vesper's lacked (`daily/Upcoming.kt`, `DailyKeeper.makeUpcoming`). With a Trakt
account, its calendar (`GET /calendars/my/shows/{start_date}/{days}`, read only) is read once a day from yesterday for 31
days, its days being UTC's, and kept in Trakt's folder (calendar.json, gone with Desconectar); a read of the last two
days serves while Trakt fails. Its moment says the day in the TV's own time, so it wins over TMDb's air date (the
network's) for the same episode: an episode aired at 02:00 UTC is today's in Madrid, where TMDb still says yesterday and
the card would have gone. The account's watched shows (titles.json) in the calendar join the row: the library's as its
cards, a title once. Then, Jellyfin first, the cards of the household's services, by day, within 90 days, the row's 20
places shared: the calendar's shows the library lacks, by their look (TMDb's details with where they are, kept a week
with the rows', 20 asked a day), none put aside with No me interesa (Ya la he visto, or watched on Trakt, still
follows); Mi lista's series from elsewhere by TMDb's next episode (40 a day); and Mi lista's films of this year or the
last by their Spanish release dates (`GET /3/movie/{movie_id}/release_dates`, 40 a day): the first release from today
whose note names a service of theirs ("Amazon Prime Video", "Max"...), else, on the service of theirs that has it
already, its first digital or TV release. A film named by its note alone credits TMDb («OK la abre en Prime Video · Su
estreno, según TMDb») rather than JustWatch. Mi lista's titles use what Mi lista's daily look keeps (it now runs
before Próximamente), with no request but the date's; what Mi lista holds stays put aside or not, and leaves the row
once taken out. As Inicio loads, the cards follow the services as they are (one switched off, a rental without
Mostrar alquiler y compra, a title put aside). A service's card in the hero: its logo before «Nuevo episodio · llega el
martes 15» or «Estreno · llega el 15 de enero»; the poster's chip a film's day alone; the clock's notice «Hoy se
estrena «X»»; the screensaver's agenda leaves films out. Shots: `inicio-proximamente` (`fila`, `servicio`, `estreno`).

**17 December 2026: the day on each card again** (built, not yet seen on the TV). The household: «en Próximos no me
salen fechas». The days were there, but only in the spotlight's words over the focused card: Inicio's redo on 13
December (dff7a740) took the posters' chips away with the tvOS cards, Próximamente's day with them. Each card of the
row carries it again, one chip low on its left (look.md: words on a picture are one chip): «T2 · E7 · 18 DIC», «T3 ·
MAÑANA», «HOY», a film's day alone, a season with no day yet its number alone (`ComingChip`, ui/InicioShelf.kt). On
the TV: Inicio's Próximamente, each card with its day, the focused one's said whole over it as before.

## Titles without a picture (10 December 2026: built, not yet seen on the TV)

The household's report: some titles had no cover and showed as a dark card with nothing to say what they were. Where
Jellyfin keeps no picture of a title, or its picture fails its last try, a poster draws Vesper's own cover
(`ui/look/MadeCover.kt`): one of the channels' tones, picked by the title's id (the same tone wherever it shows, a row
of them not one colour), and at its foot the evening star, its kind and year (PELÍCULA · 2023, SERIE · 2021; an
episode's T1 · E3) and its name in Inter, five lines at most, on a shade that keeps them legible on every tone, in
every mode. The corners stay the marks' (the library's V, the watched tick). A landscape card and a square cover take
the tone alone, as they write the name themselves (the logo or the name over a landscape picture, the caption under a
cover). TMDb's titles (Buscar's services, someone's career) get it too, toned by their TMDb id. Episodes keep their
plate (their number and name are under them), and library tiles, channels and games draw their own as before.
Shots: `inicio-sin-caratula` and `milista-sin-caratula` (every other title without its picture).

## Leer más (10 December 2026: built, not yet seen on the TV)

The household's wish of 10 December 2026: «faltan … el leer más de las sinopsis». Kodyfin's rule, kept: nothing scrolls
by itself, so a plot that does not fit ends in an ellipsis and the page offers Leer más (`ui/PlotPanel.kt`, with lines
in `ui/Ficha.kt` and `player/RecapScreen.kt`; on the PC, the shots `ficha-larga` and `serie-larga`: `python
native/tools/shots.py ficha-larga serie-larga`).

- **The cut.** A film's plot keeps its three lines and a series' its two, as before; one longer now ends at a word with
  «… Leer más», the two words in the text's colour and SemiBold, the punctuation before the cut dropped. A plot that fits
  is plain text, as before, and never takes the focus.
- **The focus.** Up from the page's buttons reaches the cut plot (Down goes back to them): it lifts a little under the
  buttons' glass, its text where it was. OK opens it.
- **The text.** Over the page, as Ponme al día opens: the page fades out, the rail stays, and the panel is dark in every
  mode (the player's dim and type): SINOPSIS, the title's logo (else its name), the whole text in a column of 980 and
  Cerrar. A text taller than its room (14 lines) moves four lines a step with Up and Down, its last line at the room's
  foot, and the foot says «Arriba y abajo para leerla entera». Cerrar or Back close it, the focus back on the plot.
- **Ponme al día over a page** now starts its column at the page's gutter (168), beside the rail; from 120 its text ran
  under the rail. Over the video, where no rail shows, it stays at 120.

### To see on the TV, in order

1. A film whose plot is longer than three lines: «… Leer más» at the third line's end; Up from Reproducir lifts it.
2. OK: the whole text over the page, Cerrar focused; Back: the page again, the focus on the plot; Down: Reproducir.
3. A series with a long plot: Up and Down move a text taller than the screen's room, and stop at its last line.
4. A title whose plot fits: no Leer más; Up from the buttons goes nowhere new.
5. Ponme al día from a begun series: its text and buttons beside the rail, none under it.

## Música and Sonando ahora as Vesper Home's (13 December 2026: built; Música's Para ti seen on the TV that morning, Sonando ahora not yet)

Part of the look's redo (The look: Vesper Home's, below; native/docs/look.md), Fase 4's Música and Sonando ahora. Every
behaviour the household liked on 10 December stays; the look changes. In ui/Musica.kt, ui/MusicaParts.kt,
ui/MusicaRadio.kt, ui/MusicaPodcast.kt, ui/MusicLinks.kt, ui/MusicBar.kt, ui/Sonando.kt and ui/EpisodeVideo.kt; on the
PC, the shots `musica`, `musica-album`, `musica-artista`, `sonando`, `sonando-pausa`, `sonando-me-gusta`,
`sonando-te-gusta`, `musica-radio`, `sonando-radio`, `musica-podcasts`, `musica-podcast`, `musica-podcasts-youtube`,
`sonando-podcast` and `sonando-podcast-video`, and Suite's `musicaCapsula`, `musicaMenu` and `sonandoEnlaces`:
- **Música is Inicio's page.** The focused card's cover full screen under Vesper Home's shade (what plays while nothing
  is focused), the clock's capsule at the top left with what plays, and at the top right, where Inicio has its round
  buttons, the tabs as capsules of the bar's glass 16 px apart: Para ti, Biblioteca, Pódcasts and Buscar, then the
  account (Iniciar sesión, or Cerrar sesión's round button, whose question keeps Cancelar first and the sign-out in
  red). The tab on show is lighter glass with its words whole, the focused one Vesper Home's focus glass in its ring.
  Walking the tabs keeps the page on show; OK shows one. Left from Para ti reaches the clock's capsule, and Right from
  its pause comes back to the tabs.
- **The rows.** Under the bar the compact spotlight tells the card that rests (its kind, its name, its line, and in
  the rows what OK does). The rows below it are one to a line, their covers 240 and their names at 22 to 25; the
  focused row's heading lands where the first row's was in one decelerating glide of about 250 ms, and a row going up
  fades away under the spotlight. Back from the rows, or Up from the first, goes to the tab on show, the rows gliding
  back to their first; Back from the tabs leaves Música. OK held on a card: its menu (Mi lista).
- **Every state on glass.** Loading: the loading mark where the rows come. Biblioteca signed out: a sentence and
  Iniciar sesión's pill. Nothing found or YouTube Music silent: a sentence under the rows that came.
- **Buscar** is Buscar's: the field and the keys at the left, the results' rows right of them (covers 300), landing as
  the rows do; a sentence before anything is typed and one when nothing is found. Back from the keys or the results
  now goes to the tabs first (it left Música).
- **An album, a playlist, a pódcast.** The cover 400 at the left, its kind in the accent's capitals, its name at 40 and
  its line; under them the buttons at 68 (Reproducir or Escuchar with words, Aleatorio, the artist and Mi lista's heart
  round, Ver for a YouTube pódcast); at the right a panel of glass with its heading (Canciones 12, Episodios 8) and its
  list, which scrolls inside it and fades into its edge where more lies past. Songs and episodes are Ajustes' rows:
  names at 24, lines at 20, the focused one in the light glass and ring, 2.5 % larger; what plays in the accent with
  its bars; an episode heard carries Escuchado with its tick, one begun its progress and what is left.
- **An artist.** Their banner full screen (else their picture, frosted), the compact spotlight, Aleatorio, Mix and Mi
  lista's heart, their rows below landing as Música's.
- **Sonando ahora.** The cover 440 at the left, the title at 40, its artists and album as links (each a glass pill
  focused), the bar and its times at 20, and the round buttons at 68: Anterior, Pausa, Siguiente, Detener and Me
  gusta, whose word shows in a capsule of the bar's glass at the top. At the right a panel with two chips, Letra and A
  continuación (the one on show lighter): synced lyrics follow the song (the household's way to sing along), the line
  that plays whole and 6 % larger; plain ones go with Up and Down; the queue's songs as an album's.
- **Radio.** The station's logo, EN DIRECTO with its red dot, its name and the stream's line, Pausa, Detener and Mi
  lista's heart; the stations in the panel at the right. The remote's channel keys zap, the list following unless it
  has the focus.
- **A pódcast's episode.** Its picture (16:9 for a video), its title, its show, the bar, 15 s back, Pausa, 30 s on, Ver
  vídeo for a YouTube episode, Detener and Mi lista's heart; the episode's notes in a panel at the right as tall as
  its words, ending in an ellipsis (nothing scrolls by itself). Its video (EpisodeVideo) keeps the player's margins,
  clock, eyebrow and keys.
- Nothing is under 20 px; nothing has a white fill with dark ink; the lyrics are in Manrope.

What to see on the TV, in order:
1. Música from the dock: the tabs at the top right, Para ti on show in lighter glass; Down to the first row, Right
   along it, the spotlight telling the card; Down and Down: the rows glide up; Back: the tabs, the rows at their first.
2. Left from Para ti: the clock's capsule with what plays; Right from its pause: back on the tabs.
3. Biblioteca, Pódcasts; Buscar: a few letters, the results right of the keys; Back to the tabs, Back again leaves.
4. An album: the panel's songs fading into its foot; Down along them; Reproducir.
5. An artist's page with their banner; a pódcast's page with its episodes (Escuchado, what is left).
6. Sonando ahora: the round buttons (focus Me gusta only: OK writes to the household's YouTube Music); Up to the
   artist's link; Letra and A continuación.
7. Radio en directo: a station; the channel keys; the stations' panel.
8. A pódcast's episode; Ver vídeo on a YouTube one.
9. The same in Ember and Glacier, and in every theme: the tabs' focus against the one on show.

## The player, its panels and Panel rápido as Vesper Home's (13 December 2026: built, not yet seen on the TV)

Part of the look's redo (The look: Vesper Home's, below; native/docs/look.md §2, §5 to §7, §9), after the user's word
of 13 December: «el panel de ajustes rápido y los paneles en reproductor tampoco están tematizados como vesper home».
In player/VideoGlass.kt and the player's files, quick/QuickPanel.kt, ui/Jugar.kt's pause and trailer/:
- every panel over the video (Audio y subtítulos with its Temporizador, Sincronización and Buscar subtítulos;
  Episodios and its seasons; Capítulos; Información with Versión and Detalles técnicos; Reparto; ¿Quién es este?;
  Buscar una escena; En directo's Audio y subtítulos) lies on a floating card of glass at the screen's right, 72 from
  its edges and in its middle, 820 wide and as tall as its list up to 936. Over the video the glass is the theme's
  tint at 64 %, translucent (no blur reaches the video), the picture dimmed evenly around it. The card grows in from
  94 % as it fades in (240 ms, decelerating) and fades out a little smaller; with Menos animaciones it only fades. A
  page inside it (Temporizador, Versión) eases the card to its height. A list longer than the card scrolls inside it
  and fades into the card's edge where more of it lies past (Vesper Home's fading edges), the focused row kept clear
  of the fade;
- the rows are Vesper Home's settings rows: 66 high (88 with a line), names at 24, lines at 20, values at 21, headings
  in the accent's tracked capitals at 21; the focused row takes the light glass in the bright ring, 2.5 % larger, its
  words staying light; the choice in use carries the accent's tick. The soundbar's switches are Vesper Home's;
- the controls: 128 margins, the clock in a capsule of the top bar's glass, every pill 68 high: play and pause round,
  Audio y subtítulos, Episodios, Capítulos and Información with words, Reparto and ¿Qué me he perdido? round with
  their name under them while focused, Siguiente episodio with words; the bar's part names at 20; Saltar intro, Ver
  la intro and Ponme al día's offer as glass pills;
- the next episode's card: 800 by 224 on the same translucent glass, at a reminder's place, its buttons 68 high; the
  pause screen's eyebrow in the accent and its keys in a capsule; the end panel's ratings round at 68; Ponme al día's
  buttons 68 high; the trailer's eyebrow, clock and keys as the player's;
- En directo's list: a tall card of the same glass at the left, its filter pill, a 56 px heart on each row, the help
  at its foot; its strip on glass;
- Juegos' pause: the same card over the frozen frame, frosted (a still picture), its keys in Vesper Home's hint;
- Panel rápido: the same card over everything, the screen dimmed evenly; its tiles a faint fill in a hairline at rest
  and the light glass in the ring focused (2.5 %, the words staying light); the volume's bar in the accent; the keys
  at its foot in Vesper Home's hint; Bluetooth's list crossfades in the tiles' place as the card takes its height.
  Sonido's last line and Imagen's two lines are whole;
- nothing over the video is under 20 px; the subtitles stay in Inter Medium.

What to see on the TV, in order:
1. A film, the controls: every pill 68 high between the margins, the clock in its capsule; Right to Reparto and ¿Qué
   me he perdido?: each name shows under its round pill.
2. Audio y subtítulos: the card at the right, the video through it and around it; Down along the rows (the light
   glass and ring, the words light); Más › Temporizador: the card eases to its height; Back; Sincronización with the
   video playing beside it.
3. Episodios (a season's pill), Capítulos, Información (Versión, Detalles técnicos), Reparto: the same card, long
   lists scrolling inside it and fading into its edge where more lies past, nothing cut at the screen's foot.
4. The pause screen; the next episode's card as the credits begin (Ver ahora, Ver créditos); the end panel's ratings.
5. En directo: Up opens the list's card at the left, Right reaches a heart; Right with the list closed opens Audio y
   subtítulos.
6. Juegos: Back during a game, the pause's card over the frozen frame, frosted; Cargar partida.
7. Panel rápido: the card at the right in every theme; Left and Right on Sonido; Bluetooth's list and Back to its tile.
8. Ajustes › Inicio › Menos animaciones on: a panel and Panel rápido only fade in, nothing grows with the focus.

## The places in one look: Rejilla, Juegos, Tu resumen and the waiting states (13 December 2026: built; Películas' grid and Juegos seen on the TV that morning, Tu resumen and the waiting states not yet)

Part of the look's redo (The look: Vesper Home's, below; native/docs/look.md), Fase 4's places after the household's
word of 13 December («algo bastante churro, mezclando filosofías antiguas y nuevas y algo inacabado»):
- **Rejilla** (ui/Rejilla.kt; the grids' «In one look», above): Inicio's page. The title the focus last rested on
  fills the screen under Inicio's shade; the clock's capsule top left, the round buttons top right; the place's name,
  its count and what the filters leave, then the pills the big streaming apps offer (Todo, Películas and Series where
  the place mixes them, Ordenar, Sin ver, 4K, Género, Solo en Vesper, Quitar filtros), Ordenar's and Género's choices
  in the glass dialog. Five whole posters (2:3) a row between the 128 margins at 288x432 (six of 240x360 until One
  poster size, below), the watched tick top left;
  the focused row lands on the grid's first line in one 250 ms glide, the rows above fading; the letters on glass
  down the right with Título. Empty, Jellyfin silent or loading: a sentence on glass or the loading mark, over the
  last artwork dimmed.
- **Juegos** (ui/Juegos.kt; Juegos' section, above): a console's library in Inicio's look. The game in focus told in
  Inicio's compact spotlight over its picture, softened to the glass's own frost (a game's pixels grown to the
  screen made its score as tall as the top bar); its buttons a title's page's (Continuar or Jugar and Partidas as
  pills, Desde el principio and Eliminar round); Seguir jugando and a row per console under Inicio's headings; the
  cards the games' screens, 4:3 at 352x264, the picture whole on a screen's dark, Vesper Home's ring and 6 % zoom;
  Partidas a sheet over the dimmed page; the pad on the clock's capsule; no rail (Left and Right at a row's ends
  nudge). Up from the rows, and the focus after the buttons' Eliminar, land on the game's first button. The
  permission, an empty Juegos and the first reading: a sentence on glass, or the loading mark.
- **Tu resumen** (ui/TuResumen.kt): every word at 20 or more (the header, the pause's sign, the keys' hint, the
  foot's and the favourites' labels, the top's notes); Tu top 5's places in discs of dark glass with a bright rim,
  never a white fill with dark ink; the header's wordmark whole (held to its 34 px line it lost its p's foot). The
  story itself is unchanged: full screen, its own bars along the top.
- **The waiting states** (look.md, rule 11): the loading mark where content will come, a sentence on glass where
  nothing is, never a blank; a place with nothing to tell yet says its own name (Juegos in the spotlight's place,
  Rejilla over its pills, and now Mi lista over its loading mark and its sentence, where it showed the mark alone). A
  silent Jellyfin is said in the household's words, «Tu Jellyfin no ha respondido» with what comes next under it,
  in a grid and in Mi lista; it said «Jellyfin no ha respondido: SocketTimeoutException», and the log keeps the
  reason. The splash is the brand's V and evening star (Marca). Drawn on the PC as `marca`, `espera`,
  `espera-carga`, `ficha-carga`, `serie-carga`, `persona-carga`, `milista-carga`, `rejilla-carga`, `juegos-carga`,
  `juegos-vacio`, `juegos-permiso`, `rejilla-vacia`, `rejilla-sin-jellyfin`, `milista-sin-jellyfin`; `juegos-pausa`
  now over a frozen game's frame, its moments with their pictures.
- **Gone from these screens:** the rail's call, Juegos' tvOS hero and its board's scrims (`Baked.gamesScrims`), the
  white fills with dark ink, the rising cards.

What to see on the TV, in order:
1. Películas from the dock: five whole posters a row between the margins, the capsule top left, the round buttons
   top right; Down held: each row lands on the first line, the rows above fading; Right to a row's end: the nudge.
2. Ordenar: the glass dialog, the order in use ticked; Título: the letters down the right; Down along them, then
   Left into the grid at a letter.
3. Sin ver, 4K, Género (each genre with how many titles it leaves), Quitar filtros: the count beside the title follows.
4. Anime: Todo, Películas and Series; a followed series' «Nuevo episodio».
5. Up from the pills to Buscar; with a song playing, Right from the music's pause on to Buscar.
6. Juegos from the dock: Seguir jugando's first game in the spotlight over its soft picture, its buttons; Right
   along them (Desde el principio and Eliminar name themselves under them); Up to Buscar, Down back.
7. Down into the rows: each heading lands on the same line, the rows above fading under the buttons; along a
   console's row the focused card comes to the margin; a game with no picture shows its console's plate.
8. Partidas: the sheet over the dimmed page, each moment whole; Back closes it.
9. Tu resumen (Ajustes › Inicio): every word readable from the sofa; Tu top 5's discs on dark glass.

## The first-run wizard and Ajustes' last pieces as Vesper Home's (13 December 2026: built, not yet seen on the TV)

Part of the look's redo (The look: Vesper Home's, below; native/docs/look.md §1, §2, §5, §6, §8, §9, §11): the wizard
is a fresh install's first impression. Vesper Home's own first run is its Ajustes opened on its setup checklist
(SettingsActivity's "Get started"), so the wizard (setup/SetupScreen.kt, setup/SetupParts.kt) is now that sheet, every
state and button of it kept (the wizard's section above):
- one glass sheet of Ajustes' measurements (136 from the screen's left, 42 from its top, 1648 by 996, 33 round), coming
  in as Vesper Home's cards do: from 95 % and nothing, 260 ms, decelerating (only the fade with Menos animaciones). On a
  first start it lies on Vesper's evening, the brand's sky, of which the sheet shows the frost (a real blur over a still
  picture); opened again from Ajustes, on the artwork Ajustes lay on;
- its rail: CONFIGURACIÓN and Vesper's version at its head, PARA EMPEZAR in the accent, then the six steps, each with its
  icon and a line of how it went (Aspecto: Mono, Conectado, 2 de 4 claves, En Ajustes, cuando quieras…): the steps
  done with the accent's tick, the one on show in the rail's quiet fill and rim (passing to the next over the focus's
  160 ms), the ones to come quieter. At its foot, where Vesper stands: Sin Jellyfin todavía, or the Jellyfin signed in
  to by its name, its dot in the accent. The rail takes no focus;
- the page: PASO 2 DE 6 · JELLYFIN in the accent's capitals over the state's title at 38, the header's line under them,
  what to do at 24, then the state's content and its buttons: Vesper Home's action pills, 68 high, the step's own the
  lighter one. Each state comes in from 12 px lower and nothing in 220 ms (no rise with Menos animaciones);
- the bar of help at its foot, Ajustes' own: what the focused piece is for (Ahora no's Inicio with the apps alone, a
  theme's colour), else that all of it can change later in Ajustes › Configuración; at its right the keys (OK Elegir,
  OK Escribir on a field, OK Aplicar on a theme, then Atrás Volver, or Atrás Cerrar on Bienvenida from Ajustes; none
  where Back does nothing). A theme chosen says «Mono, en todo Vesper» a moment in its place;
- Bienvenida's themes are Ajustes' grid of eight under TEMA and the theme's name; the Jellyfins found are Ajustes' rows
  (the name, the address, a chevron), the loading mark where they will come; the address, the user and the password
  are the kit's new field (ui/look/Field.kt, `GlassField`: a faint fill in a hairline at rest, the focus glass and its
  ring, 2.5 % larger; the caret after the words, so the keyboard's delete works on an address brought back to be
  fixed), its name over it in capitals; the phone's QR codes lie on Ajustes' cards with their address and code, as
  Vesper en el móvil's; the keys, and what the phone does, are lines on a card beside the QR code's, the two one
  height, each key's state at its right with its tick (Recibida in the accent); with no page to open, a card says why
  in the QR code's place; Quick Connect's six tiles are quiet glass, fading in over the loading mark as the code comes,
  its life a bar in the accent; the other waits are the loading mark;
- nothing under 20 px, no white fill and no old glass or pills: the wizard's own colours (SetupColors) and the row it
  borrowed from Ajustes (ValueRow) are gone.

Ajustes' last pieces:
- Ciudad del tiempo's dialog is GlassMenu, as every dialog: GlassDialog's scrim, card, rows (70 high, 14 apart) and
  timing, which it shares now (`menuCard`, `MenuDim`, `MenuEasing` in ui/GlassDialog.kt); its field the kit's at a row's
  height; its card high on the screen so the TV's keyboard leaves the field and the first places in sight; Automático
  and four places in view, the rest scrolling;
- Ajustes › Configuración lists OpenSubtitles' key too (Guardada, Con cuenta with its account, or Sin clave);
- Mis servicios' JustWatch credit is 20 px;
- the styles only the wizard and the city's dialog used (`sheetNote`, `settingsValue`) are gone from ui/look/Styles.kt.

Checked on the PC: the shots `asistente*` (six more: `asistente-conectando`, `-pidiendo`, `-caducado`, `-bloqueado`,
`-claves-sin-red`, `-trakt-sin-app`), `ajustes-configuracion` and `ajustes-ciudad`, in Mono, Ember and Glacier.

What to see on the TV, in order:
1. Ajustes › Configuración: six rows, OpenSubtitles' among them; Volver a configurar, its question with Cancelar
   focused; Volver a configurar: the wizard's sheet grows in over the artwork, Ya estás conectado; Back to Bienvenida,
   Back again closes it.
2. Ajustes › Inicio › Ciudad del tiempo: the dialog high on the screen, the field focused; OK brings the keyboard up; a
   city's places; Down from the field to Automático and the places (the PC's shots cannot press it: their keys come
   from no remote); Back.
3. A first start (the wizard's section above, step 3): the evening under the sheet's glass, PARA EMPEZAR and its six
   steps; Up from Empezar to the themes, the bar telling a theme's colour, OK changing the whole sheet at once.
4. Each step as the wizard's section above says, watching the rail: the tick on each step done, the light moving to
   the next; Quick Connect's tiles and the bar in the accent; the QR codes on their cards.

## Ambiente: Vesper Home's atmospheres on Inicio (13 December 2026: built, not yet seen on the TV)

The household, 13 December: «No veo los ambientes». Vesper Home's atmosphere (AtmosphereView, HomeActivity's
updateAtmosphere and dockSnow, MIT) is on Inicio, on by default and following the weather (ui/look/Atmosphere.kt, the
choice and what it draws; ui/look/AtmosphereLayer.kt, the particles; look.md §9):
- Where: over the artwork and its fades (the theme's shade, the shelves' scrim), under the spotlight's words, the dock
  and the shelves. Inicio alone for now: Inicio en reposo can take it with one line (below).
- Ajustes › Pantalla y aspecto › Ambiente, last, under the themes: Vesper Home's eight, a grid of chips four to a line:
  Desactivado, Según el tiempo (the default), Días especiales, Navidad, Tormenta, Chimenea, Noche de cine, Otoño. OK
  chooses one, Inicio follows at once and the bar says «Ambiente: Navidad». The bar's line for the focused chip says
  what it draws; Según el tiempo's and Días especiales' also what they draw now («Ahora: lluvia»). Kept on the device.
- Según el tiempo: the sky the clock shows (a forecast at most 90 minutes old), by Open-Meteo's WMO code and the sun,
  as Vesper Home's resolveEffect: a thunderstorm (95 and up) a storm; snow (71 to 77, 85, 86) snow; drizzle and rain
  (51 to 67, 80 to 82) rain; fog (45, 48) and any night the cinema's specks; a clear or cloudy day nothing, and nothing
  without a forecast. Read again each minute, so the night comes in on time.
- Días especiales, Vesper Home's calendar with Spain's Christmas: New Year's sparks from 31 December to 2 January, snow
  the rest of December and on to Reyes (6 January; Vesper Home's stops at the year's end), leaves from October to 15
  November, cherry blossom from 20 March to 10 May; nothing the rest of the year.
- The effects keep Vesper Home's numbers, colours and speeds (its sizes are a 1280-wide screen's, 1.5 times here):
  rain 56 slanting streaks; snow 48 swaying flakes; a storm 78 faster streaks and a soft distant flash every 4.5 to
  11 s; the fireside 32 embers rising, each with a halo; the cinema 28 faint warm specks drifting; autumn 24 turning
  leaves; New Year 36 golden sparks rising and twinkling; cherry blossom 28 petals. Under snow the dock's top frosts
  over (36 px fading down).
- Its cost: at most 84 of Canvas's plain shapes a frame (lines, circles, ovals), no blur, no picture, no layer of
  pixels; its own layer, so a frame of particles draws nothing else of Inicio again; nothing made per frame.
- Its pace, Vesper Home's Pace set lower for the Streamer's GPU: about 30 frames a second, the particles moved by the
  time that really passed (three ticks of 1/30 s at most after a stall, so nothing jumps); about 15 a second for 450 ms
  after each key (the shelves' glide, the dock, a row) and for 900 ms after the spotlight changes title or Inicio shows
  again; when a quarter of the frames in 2 s come late (those while the screen moves and long stalls not counted), one
  level lighter: about 20 a second with half the particles, and the log says «atmosphere: frames came late, about 20 a
  second from now».
- Out of sight: under a card's menu, or with Panel rápido or anything of Android's over Vesper, it fades out in 280 ms
  and its loop stops; it fades in again in 700 ms. Under a page, the player, a game or a video, or with Vesper in the
  background, it stops at once. A new effect comes in after the last has faded out. Nothing freezes mid-air.
- Menos animaciones turns it off (its note in Ajustes › Inicio says so), and so does Android with its animations off
  (the animator duration scale at 0, Vesper Home's checkAnimScale); Ambiente's heading then says why («Apagado con Menos
  animaciones»).
- The log says what it draws and the mode chosen («atmosphere: rain (weather)»), never the place or the sky's numbers.
  `tvspike.py fluidity --off atmosphere` measures Inicio without it (Tuning's switch).
- Left out: Vesper Home's greeting on special days over its clock. Vesper's capsule is every screen's and already holds
  the weather, ¿Qué vemos?, the music and Panel rápido's way in.
- Inicio en reposo (dream/Reposo.kt, another agent's work that day) can have it with
  `AtmosphereLayer(stir = title?.id)` right after its shade in RestingInicio: not done here.

Checked on the PC: the unit tests (AtmosphereTest: the weather's codes by day and night, the calendar, the default,
the other modes, the pace, the particles staying on the screen), and the shots `inicio-ambiente` (each effect a still
frame of its particles from a fixed seed, Menu to the next; the shelves open; a card's menu) and `ajustes-ambiente`, in
Mono, Ember, Glacier and Bloom.

What to see on the TV, in order:
1. Ajustes › Pantalla y aspecto, down past the themes: Ambiente, Según el tiempo in the accent; each chip's line in the
   bar, Según el tiempo's «Ahora: …» agreeing with the clock's sky (at night, the specks of light).
2. Inicio: the particles over the artwork, under the logo, the words, the dock and the shelves. Walk the dock and the
   shelves: they glide as smoothly as before.
3. Ambiente › Tormenta: the streaks and, every few seconds, a soft flash. `tvspike.py fluidity` with and without
   `--off atmosphere`; the log's «atmosphere:» lines (a step down only when the Streamer could not keep up).
4. Ambiente › Navidad: snow, and the dock's frosted top.
5. A card's menu, then Panel rápido: the particles fade out and come back. A page, the player: nothing left mid-air on
   the way back, the particles fading in.
6. Menos animaciones on: Ambiente says «Apagado con Menos animaciones», Inicio has none; off again.
7. Back to Según el tiempo, the household's.

## The household's second look at the redo (13 December 2026: built, not yet seen on the TV)

What the household found on the TV on 13 December, after the night's redo, and what changed (besides the agents'
sections: Inicio's plot, one poster size and the ficha's rows, Ambiente, the dim and Ajustes › Reposo):
- **Panel rápido read badly** («tan transparente que cuesta leerlo»): it draws over other apps, so no blur reaches it.
  Its card is now 90 % of the glass's tint over a 55 % dim (quick/QuickPanel.kt), the player's panels keep their 64 %.
- **The letters jumped about as a piece grew** («las letras saltan y bailan de manera errática»): every focus zoom is a
  graphics layer's scale, and text drawn for standing still snapped each glyph to a whole pixel at each step. All of
  Vesper's text is now drawn for motion (`TextMotion.Animated` in `manrope`, the Wordmark and a live channel's word).
- **A list came back up without its heading** (the photo of the audio panel: «AUDIO» half under the panel's top): a
  list kept a little room over the focused row and no more. `KeepRoom` now rests a list at its start, or its end, when
  the focused row shows whole there (KeepRoomTest), for the player's panels, Panel rápido, a live channel's list,
  Ajustes' rail and panes, Directo's groups and the ficha's rows (Reparto, its seasons, Más como esta).
- **The glass took the new colour late** («tardan un poco en coger el color de atrás… parece un redibujado»): the
  canvas and the glass's frost faded apart. A live channel's frost was even made after its picture began to fade,
  and a fade cut short by the next press left the glass half-way, then jumped. Now the frost is made first and rides
  the canvas's own fade, frame for frame (`Frost.follow`): Inicio's `HeroBackdrop`, `LiveBackdrop` and Música's
  `MusicLight`, whose cover light and frost now come in one fade too (it used to appear as it loaded).
- **Inicio's shelves felt slow, with odd jumps.** Measured on the TV (8 Downs, a press every 0.6 s, switches off one at
  a time): 15 late frames of 322, the GPU 12 ms a frame (p99 22), the UI thread's worst 25 to 30 ms. Without the
  shade and the shelves' scrim the GPU was a steady 10 ms (p99 11). Two changes:
  - the open shelves' shade and scrim are one baked picture at rest (`homeShadeOpen`): a full-screen layer less;
  - the focus's state is read in derived states and effects, never in Inicio's body: a press composes again only the
    cards, and the focus resting composes the canvas, the atmosphere and the words alone (`InicioCanvas`,
    `InicioAtmosphere`, `InicioWords`). Before, each press and each rest composed the whole page, every row again.
- **The mark of what plays moves** («podría moverse como si fuera un gráfico de sonido real»): `PlayingBars`, three
  bars swaying as a sound's levels about 15 steps a second while it plays, on Sonando's capsule, the cards, the lists
  and Inicio en reposo; still when paused or with Menos animaciones. Its waves are worked out in doubles: the TV stays
  on for weeks, and a float of its uptime in seconds would have stepped a quarter of a second at a time.

What to see on the TV, in order:
1. Inicio, shelves open, a walk of Downs and Ups: the rows glide without a stop; `tvspike.py`'s measure (or the lead's
   abtest) against the numbers above.
2. A card's backdrop changing: the clock's capsule, the round buttons and ¿Qué vemos? change colour with it, not after.
   The same on a channel of Ahora en directo, and in Música moving along a row.
3. Any button or card taking the focus: its words grow in one piece.
4. The player's audio and subtitles panel: down to Buscar subtítulos and back up, «AUDIO» whole at the top.
5. Panel rápido over an app: its words read clearly.
6. A song playing: Sonando's bars move; paused, they settle.

## Vesper listening itself (13 December 2026: built, not yet seen on the TV)

The household, on Google's window over Música's Buscar: «luce muy fuera de lugar con un mensaje siempre abajo». The
window and its notice are Google's and cannot take Vesper's look, so Vesper now listens without them
(ui/VoiceInput.kt, `rememberEar`):
- Google's speech service without its window: the TV's own for apps (Secure voice_recognition_service is
  com.google.android.tts's GoogleTTSRecognitionService; the Google app's Katniss has one too). Vesper names Google's
  where the TV has it, as the window's intent did.
- The field listens: the voice's bars (`VoiceBars`) where the magnifier was, Te escucho… (or ¿Qué te apetece ver? from
  ¿Qué vemos?) until the words come, then the words as they are said (partial results). Voz says Parar while it
  listens: OK takes what was said so far. Back ends the listening (¿Qué vemos?'s leaves Buscar, as cancelling the
  window did); a key typed ends it quietly, the typing wins.
- Buscar, ¿Qué vemos?, Música's Buscar and Buscar una escena (the player's panel: the bars and the words in its line,
  Parar in its button).
- It needs the microphone (RECORD_AUDIO), which the household allowed on 13 December. Android asks for it once;
  tvspike.py's install grants it (journaled: restore revokes it). Without it, or with no service, or on any error but
  silence, Google's window opens as before, so the voice never stops working.
- Vesper out of sight (another app, the TV asleep) closes the microphone. The log says when it listens, its errors and
  how many letters it heard, never the words.
- Whether Google's notice («Los servicios de voz de Google transcriben el audio…») still shows without the window is
  only known on the TV.

What to see on the TV, in order:
1. Buscar, Voz: no window; the bars move with the voice, the words come as they are said, then the results.
2. ¿Qué vemos? from Inicio: Buscar listening at once, ¿Qué te apetece ver? in the field; Back leaves Buscar.
3. Música's Buscar, Voz, while a song plays.
4. Buscar una escena in the player: the bars and the words in the panel.
5. Whether Google's notice shows at the foot.

## Pages the whole screen: the ficha, Persona and Buscar (13 December 2026: built, not yet seen on the TV)

The household, 13 December 2026: «las fichas (excepto la de ajustes) en una tarjeta pequeña me parece totalmente
innecesario y se come espacio útil realmente… Podríamos hacerlo a pantalla completa y quitar esa tarjeta y aprovechar
realmente el espacio de la tele». No card and no sheet now; only Ajustes stays a sheet (native/docs/look.md, rule 4):
- **A title's page** (ui/Ficha.kt; `DetailsPage` and `DetailsPageFrame` in ui/look/SheetParts.kt): the title's artwork
  full screen, no dim and no card, under a page's shade (`pageShade` in ui/look/HomeParts.kt, one baked layer):
  Inicio's open shade with its left deeper and wider, nearly whole to 48 % of the width and gone by 98 %, so the words
  read over a bright sky too and the artwork's right stays lit. Its words at the gutter (128), 104 under the screen's
  top: the eyebrow, the logo up to 800x150 (680x100 in the card), the name at 64 (52 past 28 letters) where there is no
  logo, the facts, the plot in lines of 1120 (Inicio's spotlight's, ending at 1248: `DetailsPage.WORDS_END`), the
  pills. Reparto, the seasons and episodes, the saga and Más como esta run from the gutter to the screen's edge. As the
  page moves down to what lies under its first view, the theme's ground deepens over the artwork (62 % at most, 540 px
  down), so the rows read over any picture, and what went up fades out at the screen's top (`pageTop`, the ground over
  the top margin) rather than being cut there.
- **Someone's page** (ui/Persona.kt): the same; their photo 180 round (172 in the card), the bio beside it ending where
  a title's plot does.
- **Faces of 180** (the household that evening, on these pages: the faces of 240 «enormes», «ni súper pequeñas ni
  gigantes»): someone in a row is 180 round again (`CardShape.PERSON`: its gap 40, its heading's room 58), the ficha's
  Reparto and Buscar's people; Jellyfin's photos are still asked at 430, so a face cut from a portrait stays sharp.
- **A career title's sheet** (ui/PersonaFicha.kt, a service's title opened from Persona): the whole screen as a title's
  page, on its own artwork from TMDb under a page's shade (the theme's ground until it comes; the glass's frost stays
  the person's page's); its poster at the gutter, its name at 56, its plot in six lines at most, its words ending where
  a title's page's do.
- **Leer más** (ui/PlotPanel.kt, `FullText`): the whole text over the title's artwork frosted (`FrostUnder` over the
  theme's ground: nothing of the page shows through), at the page's gutter and margins, its lines 1200 wide at most,
  its box as tall as its text, up to the page's foot (the household: the box down to the foot «queda raro y vacío»).
- **Buscar** (ui/Buscar.kt): no sheet. Over what lay under it, the glass's frost and tint the whole screen, two plain
  layers (`FrostUnder` in ui/look/Frost.kt). The keys where they were; the results' rows run to the screen's edge (a
  row's last card stops at the gutter), three posters whole and most of the fourth. It comes in as a fade, nothing
  growing.
- **Left as they were:** Ajustes (a sheet), Panel rápido, the player's panels and Juegos' Partidas (a card:
  `DetailsCard` and `DetailsCardFrame` stay for it).
- Drawn on the PC as `ficha`, `ficha-larga`, `ficha-desborde`, `serie`, `serie-larga`, `persona`, `buscar` and
  `buscar-todo`.

What to see on the TV, in order:
1. A film's ficha: the artwork full screen, no card; the logo, the facts, the plot and the pills at the left; Reparto
   under the pills, from the left margin to the screen's edge.
2. Down to Reparto, the saga and Más como esta: the page moves up and the artwork darkens under the rows; Up to the
   pills: the artwork as before.
3. A series: its seasons and episodes across the screen.
4. Reparto's faces of 180, neither small nor giant. Leer más on a long plot: the whole text over the frosted artwork,
   its box as tall as the text; Back: the plot.
5. Someone from Reparto: their page the whole screen, the photo of 180; Down: También en su carrera; a service's
   title from it: its sheet the whole screen; Back.
6. Buscar: no frame; the keys at the left and the rows to the screen's edge over the frosted picture; ¿Qué vemos? too.
7. All of it in Bloom and in another theme or two.

## The glass across a change of artwork, without a step (13 December 2026: built, not yet seen on the TV)

The household, that evening: the buttons and the glass «siguen actualizándose al fondo de manera rara y escalonada y
crea un efecto errático respecto al fondo». The frost already rode the canvas's fade (`Frost.follow`), but the glass
drew the frost before a change whole under the new one: at the fade's end a share of the old picture was still there
(alpha × (1 − alpha) of it: 17 % on the top bar's round buttons and the clock's capsule, whose frost shows at 78 %, 11 %
on the dock, 7 % on a sheet) and went at once as the fade settled, a step after the canvas had stopped. Now the frost
before is drawn at the alpha that makes the two its mix at the glass's strength (`Frost.underAlpha`, FrostMixTest), so
it is gone with the fade's last frame: the top bar, the dock, the sheets' glass and Buscar's frost (`FrostUnder`).

What to see on the TV, in order:
1. Inicio at rest while the carousel changes title: the round buttons, the clock's capsule and the dock change with the
   picture behind them, in one move, nothing after it has settled.
2. The same from a live channel in Ahora en directo, and in Música (Sonando's light).

## The household's afternoon on the TV: darker rows, a series' episodes first, a page in one move, Borrar todo, Top 10's figures (13 December 2026: built, not yet seen on the TV)

The household looked at the evening's install (25a2e286) that afternoon: «está mejorando mucho pero aún veo muchos
pequeños fallos». What they named, and what changed:
- **The artwork under the rows** («el arte detrás de los estantes y detrás de la sinopsis dificulta la lectura»; Directo
  «muy difícil de leer», with a photo): the shelves' scrim (`shelvesScrim`, ui/look/HomeParts.kt) now dims the whole
  picture, .48 at the top to .82 at the foot (Vesper Home's was clear over the top half and .58 at the foot), wherever
  rows lie over the artwork: Inicio's open shelves, Directo, Mi lista, the grids, Música, Juegos and the guide. A title's
  page and a person's keep Vesper Home's under their own deeper left (`pageScrim`).
- **A series' page** («primero temporadas y episodios antes que el reparto, es lo lógico»): Episodios (the season chips
  and the season's episodes) right under the pills, Reparto under the page's first view, Más como esta last; «↓ Reparto»
  at the foot while the focus is above it. A film's page as it was: Reparto under the pills, then the saga.
- **A page coming in** («los efectos de aparición de las cosas son raros y erráticos y poco fluidos»): the screen went
  to the bare ground (Inicio stops drawing under a page), the words faded in alone, then the artwork came back over
  300 ms, then each part popped in as Jellyfin answered. Now the page's artwork fades in over the picture that was on the
  screen (`HeroBackdrop`'s `start`, from the page's frost: from Inicio's own picture, nothing changes), its shade comes in
  at once (240 ms), and its words come once Jellyfin has answered, 450 ms at most (`OPEN_WAIT_MS`), in one move: a fade
  of 320 ms as they rise 24 px into place (`DetailsPageFrame`; Menos animaciones: the fade alone). The coherence pass
  (below) made it one fade of the whole page, nothing rising. The row under the
  pills, the director's pill and Próximamente's line fade in where they stand if they come later. Until the page shows,
  OK picks nothing on it (a second OK from the card would have played the title unseen).
- **Borrar todo** («en las búsquedas ha desaparecido el borrar todo»): since Buscar became Vesper Home's it was the
  field's ×, showing only with words and never noticed. It is a key again, at the end of the keys' last row: Voz,
  Espacio, Borrar (its sign alone) and Borrar todo. The field's × is gone; Música's Buscar the same.
- **Top 10** («desapareció la forma bonita de enseñar el top 10… algo accesible, bonito y destacado como en netflix»):
  its places in large figures before each poster again, as Netflix shows them and as the tvOS look had them, in
  Vesper Home's glass: Manrope at 800 and 440 px, a sheen fading down inside a bright rim drawn outside their edge, the
  poster over their right side; with the focus the poster grows and rings as any and the figures brighten
  (`RankedShelfCard` in ui/InicioShelf.kt). The whole card takes the focus, so the row settles with the figures at the
  shelves' edge; a 10 takes the room it needs. Inicio según la hora puts the row right after Seguir viendo by day and in
  the evening (`HourOrder`; Recomendado en YouTube after it by day); a row placed by hand stays where the household put
  it.
- **A page's rating**, seen on the PC: since the pages are the whole screen, the NOTA box stands over the bare artwork,
  often its brightest part, and its clear tint left it faint. It wears the top bar's glass now, the clock's.
- Drawn on the PC as `inicio-sin-caratula` (Top 10), `inicio-filas`, `inicio-tarde`, `directo`, `serie`,
  `serie-desborde`, `ficha`, `buscar` and `buscar-faro`.

What to see on the TV, in order:
1. Inicio, Down into the shelves: the artwork dims behind the spotlight's plot and the rows; every word reads.
2. The second shelf, Top 10: its large glass figures before the posters; Right along it: the row settles with the
   figure at the edge, the focused figure brighter; the 10 whole.
3. A film's card, OK: the screen dims at once, the page comes in one fade (the coherence pass), nothing popping in after;
   NOTA, at the top right, reads over a bright sky.
4. A series' page: Episodios under the pills; Down past the episodes: Reparto, then Más como esta.
5. Directo: the title, the chips and the rows readable over a bright programme's picture.
6. Buscar: type a few letters, then Borrar todo at the keys' last row: the words go and the focus stays on the key.
   Música › Buscar: the same.

## The look: Vesper Home's (chosen 12 December 2026; every screen redone on 13 December and installed that morning: Inicio, Ajustes, the screensaver, Mi lista, Películas, Directo, Música and Juegos seen on the TV, the rest not yet)

The household tired of the tvOS look: dated and too «manual», Ajustes above all. On 12 December they chose
Vesper Home's look (github.com/KC900/vesper-home, MIT) for a hybrid: its whole look and visual language,
Vesper's own functions, nothing of Nuvio and no new dependency. CLAUDE.md's Look and motion has the rules.

The user's two decisions:
1. **Themes:** Vesper Home's eight (Ember, Veil, Aurora, Haze, Glacier, Bloom, Mono, Gilded) replace Oscuro,
   Negro, Claro and the accents. Claro goes. Mono is the default.
2. **Navigation:** no rail. Top left, the clock and weather capsule; top right, round glass buttons for Buscar,
   Mi lista and Ajustes; under Inicio's spotlight, the dock: Vesper's places, a thin rule, the household's apps
   and Apps.

The phases. Each is seen on the PC first (shots.py), then on the TV with the household's OK, then committed with
its own section here. After Fase 0 the others may run at once, one agent and worktree each.
- **Fase 0, the foundations (ui/look):** Manrope; the glass (a 192x108 copy of the backdrop blurred on the CPU,
  each panel painting its part with a tint, a sheen and a rim); the eight themes; the pieces (capsule, round
  buttons, pills, sheets, dock); the artwork as the canvas; the boards in docs/redesign redone.
- **Fase 1, Ajustes:** a two-panel glass sheet over the artwork: grouped categories on the left, options as a
  grid of chips on the right, a hint at its foot. First because it tired the household most, and it brings in
  the pieces without touching the navigation.
- **Fase 2, Inicio and the navigation:** the rail goes; the top bar; the spotlight with the title's logo; the
  dock; the rows below it, Seguir viendo wide with its progress.
- **Fase 3, Ficha, Persona, Buscar and Mi lista:** sheets over the artwork, the title's official logo, the cast
  in circles.
- **Fase 4, the places:** Rejilla, Música and Sonando, TV en directo and the guide, Juegos and its pause, Tu
  resumen.
- **Fase 5, the rest:** the player's controls and panels, the dialogs, the first-run wizard, the screensaver's
  settings, the phone's page.
- **Fase 6, polish on the TV:** smoothness on the Streamer (ms a frame), Menos animaciones, the empty and
  loading states, every screen seen on the TV.
- **Added by the user the same day:** the screensaver to the new visuals, and the brand, «same mark, new style»:
  the V and its evening star in Manrope on Vesper's dark glass with its bright rim, the name in Manrope.

**Fidelity, the user's correction (12 December, late evening).** After Fases 0 to 3 the user saw «muchas cosas de
Vesper Home que no se han tenido en cuenta» and «mucho de Vesper original que no pega»: glass over the old
layouts is not Vesper Home's look. And «no tienes que mirar solo las capturas, también el código y el readme».
So each screen is redone from Vesper Home's own screenshot, code (launcher/src: HomeActivity, DetailsSheet,
SearchSheet, SettingsActivity, GuideActivity, AllAppsActivity, ServiceActivity, GlassMenu) and its README and
CHANGELOG, which describe its behaviours. Old pieces that clash go rather than being restyled. A screen is done
when its PC shot stands beside Vesper Home's and reads as the same app. The way:
1. **The kit first** (ui/look/Cinema.kt, built): Vesper Home's pieces with its own measurements.
2. **Then a screen per agent**, two at a time (the PC's disk and memory): Inicio; Ficha and Persona; Ajustes;
   Buscar and Mi lista; Directo and its guide; then Apps, the services' pages, Música, Juegos, Rejilla, the
   player, the dialogs, the wizard.

The user's decisions that evening:
- **Buscar:** Vesper's own grid keyboard stays, redrawn with Vesper Home's pieces (not the system keyboard).
- **The ficha:** Vesper Home's compact card on top (eyebrow and director pill, logo, facts, a short plot, the
  pill buttons, Reparto and Más como esta side by side, the rating top right), and below it, in the same sheet,
  the rest: a series' seasons and episodes, then the saga, the extras.
- **Ambiente** (Vesper Home's atmosphere: snow, rain, leaves, embers): an option in Pantalla y aspecto, off by
  default, last of all and only if the Streamer stays smooth. On 13 December the household missed it («No veo los
  ambientes»): built, on by default and following the weather (Ambiente: Vesper Home's atmospheres on Inicio, above).
- **Four of Vesper Home's functions** (all four chosen): **Novedades** (after an update, a glass card on Inicio
  once with what changed; Ajustes opens it again); **Copia en el móvil** (Ajustes, the dock, the services and the
  theme saved to a file on the phone through the QR page, and restored; secrets only if ticked, then under a
  passphrase); **Almacenamiento** (free space, the caches cleared without signing anyone out, the biggest apps,
  through Vesper's own adb); **Ajustes de la tele** (faster system animations; a way back to Google TV's home).
- **Taken in as look, without asking:** Vesper Home's Evening mode (from half an hour after sunset to sunrise the
  artwork 15 % dimmer and warmer, over 4 s; the weather has the sun's times), the moon chip by the clock while
  Panel rápido's Temporizador runs, the TV tile's live preview, the household's apps among Buscar's results, and
  the behaviours of its CHANGELOG (one 6 % focus zoom, a nudge at a row's ends, pictures fading in, «termina a
  las 22:40»).
- Still left out: its profiles, Stremio's add-ons, M3U lists, NextDNS, its updater, icon packs, content region.

**One system, 13 December.** The literal port felt cramped and unfinished, old and new mixed (the user, the night
of 12 to 13 December). native/docs/look.md now holds the rules every screen follows, and that night every screen was
redone to them, an agent each: Inicio (its rows all back, the shelves' motion); the ficha and Persona; Ajustes;
Buscar and Mi lista; the player, its panels and Panel rápido; En directo and its guide; Música and Sonando ahora;
Rejilla, Juegos and Tu resumen; the first-run wizard. Each has its section above, with what to see on the TV. The
screensaver is Inicio en reposo, its own section. The tvOS pieces left the code: the rail, the cards that rose with a
shadow, the white focus fills, and every word under 20 px on the household's screens.

### Built so far (built, not yet seen on the TV)

- **The eight themes** (ui/look/Look.kt: `Theme`, `Look(theme)`). Each is a ground and an accent, Vesper Home's;
  the surfaces, the lines and the glass's tint come from the ground, the text is the same light grey in all. The
  household's choice is kept as `theme` in the `look` preferences, Mono when none (the old `mode` and `accent`
  are dropped). Everything that drew Claro or Negro now draws the theme: the player's layers, Sonando, the
  wizard's sky (its evening, the same in every theme).
- **Ajustes › Pantalla y aspecto:** the eight as Vesper Home's chips, four to a row: a dot of the theme's colour
  on its ground and its name on glass, ringed in its colour when chosen. OK chooses, and the whole of Vesper
  turns at once; under them, what the focused theme's colour marks. The wizard's Bienvenida offers the same
  eight, as this grid since 13 December.
- **Manrope** (res/font/manrope_variable.ttf, SIL Open Font License, credited in Acerca de) in place of Inter
  everywhere but the subtitles: `manrope(size, weight, ...)` and `Fonts.family(weight)` in ui/look/Styles.kt,
  weights clamped to its 200 to 800. Instrument Serif stays for Vesper's name alone. The subtitles keep Inter
  Medium (res/font/inter_variable.ttf, its licence back in assets/licenses): the user, 12 December, found them
  less legible in Manrope, and perfect as they were. To see on the TV: a film with subtitles, the lines in Inter;
  Ajustes › Reproducción › Aspecto de los subtítulos, its sample in Inter too.
- **The glass's frost** (ui/look/Frost.kt). Inicio's backdrop makes, for each picture, a 192x108 copy from
  Coil's cache, box-blurred on the CPU (three passes), and `Modifier.glass` paints each panel's own part of it
  under the tint, the sheen and the rim, fading with the picture (300 ms). A wash (a title with no backdrop)
  gives its own soft pixels. With no artwork the glass is its tint alone, as over the player. The clock's
  capsule is the first glass on it.
- **Ajustes as a sheet (Fase 1):** one sheet of glass (96,48, 1728x984, corners of 36) over the last artwork,
  dimmed; the sections on its left in three groups (Para ver, Esta tele, Vesper), each eyebrow in the theme's
  colour; a section focused is ringed on a light fill. No rail: Left from the sections goes nowhere, Back
  closes Ajustes. The options on the right keep their rows, now with Vesper Home's focus: the glass, a light fill
  and a bright ring, the words staying light (`focusGlass` in ui/look/Parts.kt; no white fill and dark words),
  the switches in the theme's colour; the panels 1136 wide, inside the sheet.
- **Inicio (Fase 2), first pass:** the artwork full screen under everything; top left the clock's capsule (its
  ¿Qué vemos? and Panel rápido as before), top right round glass buttons for Buscar, Mi lista and Ajustes. The
  spotlight at the foot of the artwork on the left: the reason, the logo (else the name), the facts, no plot;
  Ver ficha, Ver tráiler and the carousel's dots under it. Under them the dock (ui/Dock.kt): Vesper's places
  (Películas, Series, Anime, Documentales, TV, Música, Juegos), a thin rule, the household's apps (their banners,
  Mover and the menu as on the old row) and Apps (Ajustes › Aplicaciones); the line under it names the focused
  place, else the first rows waiting below. The focus starts on the first app; Down goes to the rows, where the
  hero tells the focused card at the top as before.
- **No rail anywhere:** `Rail` draws nothing and closes at once when a screen opens it, so Left at a screen's
  edge goes nowhere; Back goes to Inicio, whose dock reaches every place.
- **Ficha, Persona, Buscar and Mi lista as sheets (Fase 3;** Mi lista is Inicio's page since 13 December, below):
  each page lies on one sheet of glass, Ajustes' own
  (ui/look/Sheet.kt), over its artwork dimmed: the title's for the ficha, the focused title's for Mi lista, the
  title it came from for Persona, what lay under it for Buscar (and for Persona opened from Buscar). Inside, the
  pages are as they were; what moves (a row along, the rows rising) goes under the sheet's edges. No clock on
  them. Each page's glass has a frost of its own (`Frost.over`, given in MainActivity), the one under it until its
  own artwork comes, so Back finds Inicio's dock and a ficha's glass as they were left. The buttons (Reproducir,
  Ver ficha, Ver tráiler) take Vesper Home's focus: the glass, a light fill and a bright ring, the words light.
- **The brand, «same mark, new style»** (the user's choice): the V and its evening star in Manrope 800 on
  Vesper's dark glass over the evening's gradient, the glass's sheen and bright rim; the name in Manrope 700, the
  star before it. tools/brand.py draws the banner, the icon's two layers, the monochrome icon and the splash from
  the board, docs/redesign/Marca.dc.html (`brand.py --check` passes). `Wordmark` (Acerca de, Inicio without
  Jellyfin, Tu resumen, the screensaver) sets the star and the name as the banner does; the cards' V (La
  V en lo tuyo) and Vesper's own channels' words are Manrope too. Instrument Serif leaves the app: only the PC's
  shots keep it (src/debug), for the invented titles' logos. Acerca de credits Manrope alone.
- **The screensaver to the new look:** since 13 December it is Inicio en reposo, Inicio's own look with nothing to
  act on (Salvapantallas: Inicio en reposo); the old scenes are gone at the household's word.
- **Vesper Home's kit** (ui/look/Cinema.kt, from its V.java, HomeActivity, DetailsSheet and SettingsActivity, at
  twice its dp): its colours (`Cinema`), the 160 ms decelerating focus, the focused glass (light top into dark
  glass, a bright ring), the settings' focused fill, the cards' ring; `Caps` (bold capitals tracked .14), the
  shelves' and sections' headings; the spotlight's More info button and dots; the sheets' pill buttons, the
  credit pill, filter chips, the score box, the hairline, the key hint; poster tiles, the shelves' landscape
  cards (seven between 128 margins) and Continue watching's glass cards (four); the dock's tiles (a glass cap and
  rim, rising with the focus), its rule, its Live TV and All apps tiles and its caption; settings rows, switches
  (on: a clear colour, Mono's own light grey for Mono since 14 December, Ember's orange before), option chips and theme swatches; `nudge` at a row's ends. Each
  piece's face draws from its focus alone, so `shots.py kit` shows them all at rest and focused side by side.
  Vesper Home's MIT notice is in assets/licenses/VesperHome-MIT.txt and Acerca de credits it.
- **The shared pieces as Vesper Home's** (the user, 12 December: "sigo viendo mucho cristal y botón copiado de
  tvOS 26"), so every screen not yet redone loses the tvOS look too:
  - the glass is Glass.Panel's (ui/look/Parts.kt `panel`, `Pane`; Frost.kt): the blur behind it toned (saturation
    1.12, then .78/.78/.80), shown as much as the pane shows it (a sheet's 235/255, the top bar's 14, the dock's
    34), the tint (a sheet's dark blue-black with 8 % of the accent at 72 %; the top bar's 0x9E0E131D), a five-stop
    sheen, a 1.4 px rim lit from the top left along the diagonal, and the top bar's dark hairline. Without a blur
    (over video, before the frost's first picture) the tint is denser, as Vesper Home's. The tvOS crescent of
    light along the top is gone everywhere (the player's tints and the wizard's code tiles take the new finish);
  - every focus moves as Vesper Home's: 160 ms, decelerating (`focusLift`);
  - cards (`LiftCard`): 6 % larger with the bright ring 6 px round them; no rise, shadow, sheen or moving picture;
    no V on Jellyfin's cards (Buscar, Mi lista);
  - pill buttons (`PillButton`): the sheets' pills (a faint fill in a light hairline, focused glass and ring, 4 %);
    round ones are the top bar's glass buttons; `GlassPill` is Vesper Home's V.pill;
  - dialogs and card menus (GlassDialog.kt): Vesper Home's GlassMenu, centred, its dark card (680 wide, 820 when
    it says more), title 29 px, rows of a faint fill whose focus is the glass and ring, 2.5 % larger, darkened
    behind; a refused mark's note is its say pill;
  - the margins: 128 on both sides of every page (`GUTTER`, was 168 beside the old rail): rows, Rejilla's grid
    (six posters filling the width, or the letters ending at the right margin), the clocks at the top right.
- **Inicio, Vesper Home's home** (ui/Inicio.kt, InicioSpot.kt, InicioShelf.kt, Dock.kt, TopCapsule.kt,
  ui/look/HomeParts.kt, Evening.kt): the clock and weather's capsule and the round Buscar, Mi lista and Ajustes on
  the top bar's glass; the spotlight (an eyebrow in the accent, the logo or the name, the facts, one «Más info»,
  Vesper Home's dots, the next pick every 12 s whether keys are pressed or not, 20 s in the evening, never while the
  shelves are open); the dock (the places, each its glyph alone, TV's too: the user found Vesper Home's red Live TV
  tile «horrible», 13 December; a rule, the household's apps, Apps) and its caption
  from the focused tile; Down opens the shelves, which rise as the spotlight shrinks and follows the focused card
  («Quedan 31 min · termina a las 0:32»); Up from the first shelf or Back returns to the dock. The evening (sunset
  plus 30 minutes to sunrise) dims and warms the backdrop. While a sleep timer runs, a moon chip («Hasta las 0:50»)
  offers +15, +30 minutos and Cancelar. The user's word on the dots (12 December): Vesper Home's, no pill.
  The shelves at a size the sofa reads (the household, 13 December: Vesper Home's seven cards a row were «super
  pequeñas»): the films' and series' rows as posters (288x432, the app's one poster, whole, never cropped into a
  landscape frame), five landscape cards a row (313x176) with their name always under them, three Seguir viendo cards
  a row; headings at 24, names at 25 to 29.
  Redone after the household's word of 13 December (rows missing, the top bar «un poco raras», the shelves «torpes»;
  built, not yet seen on the TV): every row Inicio had is back, its own rows (Ahora en directo, Seguir escuchando and
  jugando, each library's) filling the nearest ahead of the focus first, a row passed never holding back those after
  it (InicioFillTest), and Down walks every shelf even pressed quickly (the column keeps its beyond-bounds layout); the
  log says «inicio: N rows on show (…), M left empty». The top bar as Vesper Home's: each part its own capsule of
  clear frosted glass, 16 px apart (¿Qué vemos?, the music, the time with the weather), no ring inside another; the
  focused one takes the focus glass and grows 6 %; white words and glyphs with Vesper Home's shadow; the same capsule
  on every screen. The carousel: a dot per pick (past nine, a window sliding with the pick), the active one a bar
  filling over the pick's time, again from empty as the pick changes, full and still while the carousel waits. The
  motion: Down opens the shelves in one decelerating move (340 ms; Up or Back closes them in 300), the focused row
  always to the same line in a 260 ms glide that a held key takes on from where it is, a row's cards sliding to its
  first place critically damped (about 250 ms), the spotlight's words and backdrop changing once the focus rests
  280 ms; with Menos animaciones the shelves go to their place at once. Text at 20 px at least (the dock's captions,
  Mis servicios' tiles, Todas las apps' headings).
  The plot back, and the posters of 288x432 (13 December, after the household saw the redo on the TV: «En el inicio
  con película o serie enfocada he perdido las sinopsis, ahora necesito un paso más de entrar a la ficha para poder ver
  de qué van las cosas»; built, not yet seen on the TV). The spotlight tells the title's plot again, under its line of
  facts: the carousel's pick at rest in three lines, the focused card over the open shelves in two, each ending in an
  ellipsis, never scrolling; Manrope at 24, a little quieter than the facts, at most 1000 px wide. It is the ficha's
  own: TMDb's Spanish where Jellyfin's reads as English, from the moment it is found (SpanishPlots); an episode's own
  on Seguir viendo's and the new episodes' cards (Plan de maratón's card asks Jellyfin for it now too: Fields=Overview
  on /Shows/NextUp and /Shows/{seriesId}/Episodes, both already in check_routes.py); TMDb's premise for a title of the
  household's services, over where OK goes. A title with none says what it said before. Tiles, channels, Seguir
  escuchando and jugando, a service's card in Seguir viendo and YouTube's videos keep their own words. Over the shelves
  the words never reach the top bar: a title that would need more room gives up lines of its plot first. The
  screensaver (Inicio en reposo) keeps the pick without its plot. The shelves' posters are the app's one poster,
  288x432 (look.md 3): a poster row, Top 10's included, runs from the shelves' top (480) to 1002, five whole posters
  and the start of a sixth, its focused card's zoom and ring clear of its heading, and the next row's heading and the
  top of its cards show under it.
- **Todas las apps** (ui/TodasLasApps.kt, apps/AppGroups.kt), Vesper Home's All apps, which the dock's Apps opens:
  «Tus apps en Inicio» as chips (OK picks one up, Left and Right move it, OK leaves it), then the apps by group
  (Ver, Jugar, Escuchar, Herramientas, Todo lo demás); OK held offers Poner en or Quitar de Inicio, Mover a…,
  Ocultar (to a quiet Ocultas group) and Información de la app. Ajustes › Aplicaciones stays.
- **The ficha and Persona, Vesper Home's details sheet** (ui/Ficha.kt, Persona.kt, ui/look/SheetParts.kt): the
  artwork dimmed under a compact card: the eyebrow, the director's pill (opens Persona), the logo or the name, the
  facts, the plot in three lines with Leer más, the score top right; the pills Reproducir or Reanudar, Ponme al
  día, Mi lista, then round pills in view (no Más: the household, 13 December, «no entiendo ese botón de más cuando
  hay espacio de sobra»): Desde el principio, Marcar como vista (a series' opens its menu: the series or the
  season), Valorar, Elegir versión, Plan de maratón, Avísame, each named under it while focused, and Ver tráiler
  last. One row to a line (the household: two columns were «muy incómodo», Más como esta only after the whole of
  Reparto): Reparto alone, across the whole card, right under the pills since One poster size (below; it sat at the
  card's foot); Down, a series' seasons and episodes or a film's saga, then Más como esta (in Reparto's place when
  there is no Reparto); Down to Más como esta shows the part before it whole from the card's top where they fit.
  Faces of 240 and posters of 288x432 (One poster size: they were 96 and 132x198), every word at 20 or more, the
  faces' names in two lines rather than cut. Persona: the photo, the name, the bio with Leer más, «‹ Volver a …», filter
  chips with counts and the posters, Jellyfin's first. A title the household watched stays on someone's page with
  its tick (Ya la he visto included); only No me interesa takes it away (the household, 13 December). Long labels
  never overflow (the shots ficha-desborde, serie-desborde, persona-desborde).
- **Buscar, Mi lista, the cards' menus and the reminders, one look** (ui/Buscar.kt, MiLista.kt, Landing.kt,
  GlassDialog.kt, CardMenu.kt, Reminder.kt). The household, 13 December: «algo bastante churro, mezclando filosofías
  antiguas y nuevas y algo inacabado». Each follows docs/look.md now:
  - **Buscar**, Vesper Home's search sheet made for the sofa. The field is its input capsule: the magnifier, the words
    on one line (a long request shows its end, so the keys never move), the caret in the accent, and the × that clears
    them (Borrar todo). The keys are its glass chips, 68x64, 12 apart. A focused key grows only as far as its gap
    allows, so it never covers its neighbour (the user: «Los botones se ven apretados y se solapan»: Espacio, white and
    10 % larger, covered the mic and Borrar todo). Voz, Espacio and Borrar come under the letters; Sugerencias are
    chips.
  - Buscar's results: Inicio's headings (capitals at 24, their note after them), whole posters at Inicio's size
    (the household's «muy pequeños» of 9 December; 288x432 since One poster size, below), lines at 21, names at
    22, the seen tick and a service's mark at the top left as Inicio's. A row runs to the sheet's edge and is cut
    there; at its end its last card stops 48 inside it (the user: «El final de las filas sale cortado»). Nothing typed
    and no Top 10 yet (a fresh install), or nothing found: a sentence on glass. Para lo que pides, while Gemini
    answers: glass where its cards will come. The sheet opens as Vesper Home's: a fade, growing from .95 in 240 ms,
    what lay under it dimming.
  - **Mi lista**, Inicio's page, no longer a sheet: the focused title's artwork under Inicio's shade, its compact
    spotlight (the eyebrow, the logo or the name, the facts; a followed series' next episode in the eyebrow), the rows
    where Inicio's open shelves start, under Inicio's headings with their count («3 de 7» while one has the focus),
    the seen tick at the top left as Inicio's, the music's names at 22 and lines at 20. Empty, not set up or failed: a
    sentence on glass over the last artwork, dimmed; loading: the loading mark where the rows will come.
  - **The motion of both** (the household: «Y repasa los efectos y el movimiento»): the focused row's heading lands on
    one line every time, in one 250 ms decelerating glide (Landing.kt). The column is laid out from where the focused
    row lies, so a row that comes or goes above it (Para lo que pides' places, a services' row, results arriving
    while typing) never moves it. A key held down retargets the glide. Along a row the focused card comes to the first
    place, until the row's end. The rows above fade as they go up (Buscar), or go under the spotlight's foot (Mi
    lista). Menos animaciones: no glide and no zoom, the rows come up in a 140 ms fade.
  - **Menus**: GlassMenu's red for what deletes or signs out (Eliminar and Eliminar también las partidas in Juegos,
    Cerrar sesión in Música, Desconectar in Trakt), with the choice that keeps things first and focused (Cancelar,
    Seguir con la sesión); eyebrows at 20, notes at 21; a card menu's confirmation is a pill at the foot.
  - **Reminders**: one glass card at the foot right, 128 from the edge, on the pages and over the player alike, with no
    shadow. Over the pages its tint hides what lies under it as a frosted sheet does (.975), so no word under it shows
    through its own; over the video it is a translucent tint (.9). The bell and the eyebrow in the accent, Ver ahora
    and Ahora no as the sheets' pills.
- **The places, Fase 4: Rejilla, Juegos and Tu resumen, and the waiting states** (13 December): in their own
  section above, «The places in one look».

What to see on the TV, in order:
1. Ajustes › Pantalla y aspecto: the eight themes; choose Ember, then Mono again: every screen follows at once.
2. Inicio: the clock's capsule shows the backdrop blurred through it, and the blur changes with the hero.
3. Ajustes from Inicio: the sheet over the hero's picture, the three groups, Back back to Inicio.
4. Any text: Manrope throughout, nothing cut that fitted before (Manrope runs a little wider than Inter).
5. Inicio: the first screen is the artwork, the spotlight and the dock; Left along the dock names each place; OK
   on Películas opens it and Back comes back; Up from Ver ficha reaches the capsule and the round buttons.
6. Every place: no rail on the left, Left at the edge does nothing, Back goes to Inicio.
7. A ficha from Inicio: the sheet over the title's artwork; Down to the rows, which rise under the sheet's top
   edge; Back: the dock's glass shows Inicio's artwork again, never the ficha's.
8. Música, Juegos, Directo, Mi lista and a grid (Películas › Todas): the same margin left and right; the grid's five
   posters fill the width between them; the clock at the top right lines up with the rows' right edge.
9. A card: OK held opens its menu in the middle of the screen, Vesper Home's; Up and Down move along its rows, Back
   closes it. Any focused card grows with a ring round it, without rising.
10. Inicio, left alone for a minute: the spotlight moves on every 12 s; press keys along the dock: it still moves on.
11. Inicio: Down opens the shelves, the spotlight shrinks; Up from the first shelf brings back the dock.
12. The dock's Apps: Todas las apps; OK on a chip of «Tus apps en Inicio», Right, OK: Inicio's dock follows.
13. A ficha: the card over the artwork, nothing cut; Right along the pills: each round one says its name under it;
    Valorar's OK offers its three, Back goes back to it; the director's pill opens Persona.
14. Someone from the ficha's Reparto: the sheet over the film's artwork; a title from there, then Back twice: each
    page's glass matches its own artwork.
15. Buscar from the round button: its sheet; each row's last card ends inside the sheet; along its keys the focused
    one grows with Vesper Home's ring and glass, never white, and never covers its neighbours (Mi lista: 30).
16. A cold start: the splash's new V; the TV's settings › Apps: Vesper's new icon.
17. Ajustes › Acerca de: the evening star before «Vesper», in Manrope; the credits name Manrope, and Inter for the
    subtitles.
18. The screensaver after 10 minutes on Inicio: Inicio's pick, dimmed, in the theme; its name and year at the foot's
    left, the clock, the weather and the date at its right; no dock or rows (Salvapantallas: Inicio en reposo, the dim
    since the afternoon of 13 December).
19. Inicio's shelves from the sofa: the films' rows as whole posters, every name readable; the dock's TV like its
    neighbours, a white glyph.
20. A film's ficha: Down from the pills to Reparto, which runs the card's whole width; Down again to the saga, then
    Más como esta, each under the last; Up back to Reparto. A series: Reparto, the seasons, the episodes, Más como
    esta, one under another.
21. Someone's page from a ficha: a title of a service marked Ya la he visto (OK held) keeps its place with the tick;
    No me interesa takes it away.
22. Inicio a while after a fresh start: Down held from the dock walks every shelf down to the last library's; the log's
    «inicio: N rows on show (…)» lists youtube, live, listening, games and each library's; if youtube is missing, the
    line «tv rows: … videos of YouTube's» says what Android's TV provider gave.
23. The top bar: ¿Qué vemos?, the music and the time each a capsule of their own, the artwork blurred through them,
    no ring inside any; Up from Más info: the focused capsule grows with its ring; the round buttons as clear.
24. The carousel: each pick its own dot; the active one fills in 12 s (20 s in the evening) and starts again on Left
    or Right; with the shelves open it waits, full.
25. The shelves: Down opens them in one move; Down held: each row comes to the same line, none skipped; Right held
    along a row: the cards slide under the focus without lagging; Up from the first shelf: back to the dock in one move.
26. Ajustes › Inicio › Menos animaciones: the shelves change rows at once, the ring stays.
27. Buscar from the round button: the sheet comes in with a fade, growing; Down along the keys to Voz, Espacio and
    Borrar: each grows with the ring on its glass, never white, never over its neighbour.
28. Buscar, type «a»: the results' rows; Right into them, then Down and Up: each row's name lands on the same line in
    one glide, the rows above fading as they go up; Right to a row's end: its last card whole inside the sheet; Up to
    the field and its ×: the words cleared.
29. Buscar before the daily pass has run (or on a fresh install): a sentence where the Top 10 will come; a word with
    nothing found: «Nada con…» on glass.
30. Mi lista from the round button: Inicio's look (the artwork, the spotlight, the rows where Inicio's open shelves
    start); Down and Up: each row's name lands on the same line, the rows above going under the spotlight; «3 de 7»
    beside the focused row's name; the music's names readable from the sofa.
31. Ajustes › Inicio › Menos animaciones on, then Buscar's results and Mi lista: no glide and no zoom, the rows come
    up in a short fade. Off again.
32. Juegos, OK held on a game, Eliminar: Cancelar first and focused, Eliminar in red; Back, never OK.
33. A reminder (Avísame on a programme of the guide): the glass card at the foot right, its words clear over the rows
    under it; over a film, the same card, the film seen through its tint.
34. Inicio as it opens: the pick's plot under its facts, three lines at most and an ellipsis; Up to Más info and Right:
    each pick's own; a title Jellyfin tells in English reads in Spanish, as on its ficha.
35. Inicio's shelves: Down to Seguir viendo: each episode's own plot over its progress, two lines at most; an episode
    Jellyfin has no plot for, its line and progress alone; a service's card as before. Down to Top 10: two lines of the
    film's plot, its logo well under the top bar; Recomendado para ti's title of a service: its premise over where OK
    goes.
36. Inicio's poster rows: the posters as large as Buscar's and the ficha's, their names readable; the focused one's
    ring clear of its row's name; the next row's name under it.

## One poster size, bigger faces, and the ficha's rows under its pills (13 December 2026: built, not yet seen on the TV)

The household, 13 December 2026, after the look's redo: Buscar's posters and the ficha's «bastante pequeños», and «En
las fichas veo algo extraño, como mucho espacio muerto hasta que sale el reparto»; then the ficha's Reparto still
small. Inicio's shelves took the same poster in their own commit; this is every other screen (native/docs/look.md §3
and §4):
- **Someone in a row, 240 round** (CardShape.PERSON, 180 until now; its gap 53 and its heading's room 77, scaled with
  it): the ficha's Reparto takes it (`CastFace`: Vesper Home's faces of 96 are gone), as Buscar's people do; the name
  at 22 in two lines rather than cut, in the accent with the focus, the part at 21. Jellyfin's photos are asked at
  430 (Server.PHOTO, 320 before), so a face cut from a portrait is never a small picture grown; the player's cast
  panel asks the same, and finds it in memory.
- **One poster, 288x432** (CardShape.POSTER, 2:3) wherever a poster shows:
  - Buscar's results: three whole a row and the fourth cut at the sheet's edge (four of 240x360 fitted); Para lo que
    pides waits with four places, three whole.
  - Mi lista's rows.
  - The grids (Rejilla): five a row between the 128 margins, 56 apart; beside the letters, 30 apart.
  - Persona's Para ver and También en su carrera, the fifth cut at the card's edge.
  - The ficha's Más como esta, which were 132x198.
  - The sheet of a service's title opened from Persona (PersonaFicha).
  - A made cover (a title without a picture) writes its name at 36 at most.
- **The words under a poster** (ui/look/Cinema.kt, `PosterCard`): under Persona's and the ficha's posters as under
  Buscar's and Inicio's, the name at 22, then its line at 21 (the year and the rating, «2023 · ★ 8,1»; in También en
  su carrera the year, or the day of one still to come), one line each at the poster's left, 20 under it, brighter
  with the focus. The small posters with their name centred under them (PosterTile, SmallPoster) are gone.
- **The ficha** (ui/Ficha.kt, `CardPage` in ui/look/SheetParts.kt): Reparto follows the pills at once, whatever the
  plot's length (52 under them, clear of a round pill's name), where it was pushed down to the card's foot; with no
  Reparto, Más como esta takes its place. Under the card's first view a series' seasons and episodes or a film's
  saga, then Más como esta, each at the section's gap after the one before. What lies under the first view shows its
  top at the card's foot when 120 px of it fit there (its heading and the top of its pictures); a thinner sliver stays
  hidden until the focus goes down to it, and «↓ Episodios», «↓ La saga «…»» or «↓ Más como esta» says it at the foot
  where there is room (Reparto's faces of 240 mostly fill the first view to its foot, so the rest waits for Down).
  Down moves the page only as far as the part needs to show whole: by the card's top margin where that is enough;
  else with the part before it whole above it where both fit; else with its own top at the card's top (the saga
  under Reparto's faces of 240, Más como esta of 288x432 under the saga: each comes alone, as a row lands on Inicio).
  Leer más, Back, the pills' names and each row's focus as before.
- **Persona** (ui/Persona.kt), the same: a shorter head (the eyebrow's line as high as its words, «‹ Volver a …» over
  it, the name, the bio in two lines or one under a name in two, Leer más for the rest), then Para ver right under
  its divider; the rest of their career after it at the gap, hidden while only a sliver of it would show. Until
  Jellyfin answers: glass in the posters' places with the loading mark over them, right under Para ver (Buscar's Para
  lo que pides), where the mark sat alone under an empty band.
- **Buscar's rows, Up and Down** (ui/Buscar.kt): the results' column is a focus group, so Up and Down go from row to
  row and never to the Sugerencias at their left (with posters of 288x432 a chip lay nearer to a card's foot than the
  next row's heading, and Down from Para lo que pides went to it); Down on the last row stays.
- **Left as they were:** Juegos, Música and Directo's cards, Tu resumen's story. The kit's shot draws the poster card
  at half its size, so the dock still fits under it.
- Drawn on the PC as `ficha`, `ficha-larga`, `ficha-desborde`, `serie`, `persona`, `persona-desborde`,
  `persona-carga`, `buscar`, `buscar-faro`, `buscar-todo`, `milista`, `rejilla` and `kit`.

What to see on the TV, in order:
1. A film's ficha with a short plot: Reparto right under the pills, no empty band, its faces of 240 round with their
   names and parts down to the card's foot, the sixth cut at the card's edge.
2. A film with a long plot: three lines and Leer más, Reparto still right under the pills; Leer más, then Back:
   back on the plot.
3. Down from the pills: Reparto, the page up by its top margin at most, so the names and parts show whole; Down: the
   saga at the card's top, Más como esta's heading and the top of its posters under it; Down: Más como esta at the
   card's top, the posters as Buscar's with their names and «year · ★ rating» under them; Right along it; Up and Up:
   the saga, then Reparto, the page as before; Back closes the ficha.
4. A series: Reparto under the pills; Down: Reparto; Down: the seasons and the episodes at the card's top; Down: Más
   como esta.
5. Someone from Reparto: the photo, the name and two lines of bio, Para ver right under them, the posters with their
   names and lines, the fifth cut at the card's edge; Down: También en su carrera at the card's top, quieter; Up,
   then Back.
6. Someone not opened before: glass in the posters' places with the loading mark, then the posters.
7. Buscar, a word typed: three whole posters a row, the fourth cut at the sheet's edge; Right to a row's end: its
   last poster whole inside the sheet; Down from Para lo que pides: Películas, Series, then Personas, their faces of
   240 round, never a chip of Sugerencias; Down on the last row: nothing moves.
8. Mi lista: its posters as Buscar's.
9. Películas › Todas: five posters a row between the margins; Ordenar › Título: five beside the letters.
10. A title without a picture in a grid or in Buscar: its made cover's name whole on it.

## The coherence pass: one system on every screen (13 December 2026: built, not yet seen on the TV)

After the afternoon's list the household asked for the rest at once: «usa todo lo recomendado, componentiza y
estandariza y haz que la app sea perfecta y coherente». An audit of every screen in code and in the PC shots found the
same thing done many ways (each screen its own fades, headings, chips, empty states, key lines and words) and the
household's rule for rows (29 November) lost on several screens. One system now, written in look.md (its pieces, Type's
roles, rule 9's motions), and every screen on it:
- **One set of motions** (`Motion`, ui/look/Motion.kt; look.md, rule 9): the focus 160 ms; a fade 240 ms; a move of the
  screen (row to row, a page to its next part, a row back to its start) 260 ms, fast then settling; the artwork's
  crossfade 300 ms; zooms .06 for cards and round buttons, .04 for text pills and chips, .025 for rows. Every screen's
  own durations, easings and springs are gone (Inicio, the pages, Landing's lists, the grids, Mi lista, Juegos, Todas
  las apps, Ajustes, the dialogs, the wizard, the capsule, Directo's picture).
- **Pages fade, never rise** (`PageHost`, MainActivity): a page comes in as a fade of 320 ms over the page under it,
  which goes on drawing until the new one is whole; Back fades it out in 240 ms over the page under, which draws again at
  once and takes the focus back where it was. A page that takes another's place comes in over it whole. A title's page
  and someone's have their shade in the first frame (baked once per theme) and come in that one fade; what comes later
  (a row, the director's pill, a pill once the marks are known) fades in where it stands. Ajustes' sheet and the
  wizard's grow in from 94 % as they fade. The grids, Mi lista, Juegos, Directo and the Guía have their shade in their
  first frame too (no frame of bright artwork).
- **Rows start at their first title** (the household's rule of 29 November, `RowFocus`): a key into a row lands on its
  first card; leaving it with a key, the row goes back to its start; only Back from a title's page puts the focus back
  on the card it came from. A row whose start is elsewhere starts there: a series' episodes at the one to watch,
  Episodios' chips at the season on show, Persona's filters at the one chosen. Inicio goes back to its start as it opens,
  with Up at its top and with Back.
- **Back, the same everywhere** (`backOnRows`): on a screen of rows, Back first takes the focus to the first title of the
  first row; Back there leaves. Películas and Series (the grid's top), Mi lista, Juegos (the first game's Jugar), Todas
  las apps, Música, Directo and the Guía.
- **The kit's pieces** (ui/look/Kit.kt and look.md's list), each screen's own copies deleted:
  - `Type`'s roles: a title's name where its logo would be (84 down to 64 by its length, on the spotlight and on its
    page), a place's title, a sheet's, facts, plot, reading, a card's words, notes, choices and keys;
  - `RowHeading`: tracked capitals, a note, «N de M» (Inicio, the pages, Mi lista, Juegos, Música, Buscar, Todas las
    apps);
  - `CardWords` under every card, lit with the focus; every poster on the theme's surface at radius 18; one bar on a
    card (`CardBar`, inset) and one under a begun title (`BegunBar`);
  - `SelectChip` for every choice: Directo's groups, Episodios' seasons, Persona's filters, the grids' pills, Música's
    bars and panes; the chosen one lighter, never a second ring;
  - `KeyHint` for every line of keys (the player, Panel rápido, Juegos, Directo, the Guía, Ajustes);
  - `EmptyState` for every empty, failed or waiting place, in the household's words: without Jellyfin, Inicio, the
    grids and Mi lista say so and where to connect it (Ajustes › Configuración › Volver a configurar), never a command
    for the computer; a title's page or someone's that Jellyfin could not give says Vesper will ask again;
  - `fadingEdges` for every list its panel cuts (the player's panels, Música's, Ajustes' rail, Episodios' chips): a row
    or a group's name the edge cuts fades out as more to come;
  - `SearchPad` for Buscar and Música's Buscar; one dialog frame and head (`DialogShow`, `DialogHead`; Ciudad del tiempo
    on it); `ArtChip` for the words on a picture («Estás aquí», Próximamente, 4K); `PlaceTitle` for a place's
    name while it loads or is empty (Mi lista and Juegos as the grids).
- **Lists that change in place**: Buscar's results arrive where they stand; a card removed by a menu (Mi lista, Inicio)
  fades as the rest glide into its place, the focus on the card that takes it; the grid's letters glide; Inicio's late
  rows fade in where they stand.
- **Menus everywhere a card is**: Buscar's cards (Reproducir, Mi lista…), and Desde el principio on Seguir escuchando
  and Seguir jugando.
- **The words** (values-es): every line of keys says the key, then what it does («OK Abrir · Atrás Volver»), the
  arrows as ← → ↑ ↓; titles, labels and keys without a stop, sentences with one; no command for the computer anywhere
  the household reads; Aplicaciones is Apps, Continuar a game is Reanudar, Apagado an option is Desactivado, the
  televisor is the tele; episodes are episodios (capítulos are a film's chapters); Más info is «Ver ficha»;
  Acerca de credits only what Vesper still uses.
- Drawn on the PC in Bloom (every screen) and in Mono, Ember and Glacier (Inicio, the pages, Ajustes, Mi lista, the
  grid, Música, the player).

What to see on the TV, in order:
1. Inicio: Down into the shelves, Right a few cards, Down, then Up: the row is back at its first card. Right to a card,
   OK, then Back: the page fades out over Inicio and that card has the focus.
2. OK on a film: the page fades in over Inicio, its shade at once, nothing rising, nothing popping in after.
3. A title without a logo (a home video, a small film): its name large on the spotlight and on its page.
4. A series' page: Down to Episodios, the chips centred on its line; Right along the episodes, Down, Up: the episodes
   at the one to watch. Reparto's faces: long names cut whole, their tails (g, p, y) kept.
5. Someone from Reparto: their page opens on the title's artwork, Volver focused (Para ver, if they have it).
6. Buscar: type: the results arrive in place; OK held on a card: its menu, as on Inicio.
7. Películas: Right along the grid's first row, Down a few rows, Back: the grid's first poster; Back again: Inicio.
   Mi lista and Juegos the same.
8. Música: Right along a row, Back: the row at its start; Back again: out.
9. Ajustes: the sheet grows in; Down the rail to Sonido: «PARA VER» fades at the rail's top instead of being cut.
10. Directo and the Guía: the keys' line in the new words; Back from a row: the start, then out.
11. The player: OK pauses: at the foot, the pill «En pausa · cualquier tecla te devuelve…», a tint over the video;
    the episodes panel fades at its edges.
12. Ajustes › Inicio › Menos animaciones on: no zooms and no glides, the fades stay. Then off again.

## One kind of button, icons in menus, the bump at every edge (14 December 2026: built, not yet seen on the TV)

After the coherence pass the household found it uneven: «el botón de valorar no ofrece iconos solo texto», «el efecto de
rebote en los bordes de las cosas que hay en Inicio no está en el resto de la aplicación», a flash in Ajustes going back
to the rail, and «veo botones con solo iconos y otros con icono y texto». One rule each, app-wide (look.md, rules 5
and 9):

- **Buttons: an icon and a word.** The ficha's round actions (Desde el principio, Vista, Valorar, Elegir versión, Plan de
  maratón, Avísame), Juegos' (Desde el principio, Eliminar) and Música's (Aleatorio, Artista, Mi lista) are action pills
  now, a given mark lighter (`ActionPill`'s `on`). The player's pills all have their word: Pausa, Audio y subtítulos,
  Episodios, Información, Reparto, ¿Qué me he perdido?; their row scrolls with the focus and fades at its edges when it
  does not fit. A reminder's Ahora no has its icon. Round with no word stay only the top bar's three buttons and the
  music's controls; the end panel's ratings keep their word under them.
- **Menus: every choice with its icon** (`DialogChoice.icon`): Valorar's three with their thumbs and heart, the watched
  marks with a tick or an eye, every card's menu (`Choice.icon()`: Reproducir, Mi lista, Ocultar, Mover…), the sleep
  timer's, Todas las apps'.
- **The bump at every edge** (ui/look/Bump.kt): an arrow that finds nothing that way bumps the focused piece 6 dp toward
  it and back, on every screen and in every direction: pills, cards, chips, Ajustes' rows (Left on the rail too), the
  player's pills and panels, menus, Buscar's keys, the clock's capsule. The app's root asks the focus to move and, where
  it cannot, the focused piece bumps; the key then goes on as before. Menos animaciones keeps the stop alone.
- **Ajustes' flash**: going back from the options to the rail, the section's row lost its mark for a frame before its
  focus came (the mark was drawn only while the focus was in the panel). The mark now stays and the focus grows over it.
- **The ficha's seasons** (seen on the TV the same day, the household: «en las fichas de series, en los botones de
  temporada, el efecto muelle rebote corta los extremos por recorte de la fila»): the row's faded layer ended 6 dp past
  its first and last chip, so their bump (6 dp) and zoom (4 %) were cut. Its window now reaches 10 dp past every side
  (`reachPast`, the pills' rows' own layout, shared), with as much more padding, keep-room and fade inside: the chips
  and the fade stay where they were (PC shots: both ends bump whole).
- **Tus apps en Inicio** (Todas las apps; the household, the same day: «la fila de apps en el menú de apps, el primer
  elemento seleccionado tiene un recorte y también en el efecto rebote»): the chips' row left its first chip 4 dp, and
  focused it grows about 7 dp each side and bumps 6 more. The row now reaches 14 dp past its ends into its card's margin
  (`reachPast`), with as much more padding and keep-room: the chips stay where they were (PC shots: the first one
  focused and bumping, whole).
- **Mono's switches** (the household, the same day: «el switch del tema mono se queda en ember en vez de mono»): a
  switch on was Ember's orange wherever the theme had no colour, as Vesper Home's; in Mono it is Mono's light grey now,
  its dark knob telling it from off (`Cinema.switchOn`).

What to see on the TV, in order:
1. A film's page: the pills in one line, each with its icon and word; Valorar: its menu with 👎 👍 ❤ before the words.
2. Left on the page's first pill: it bumps left and comes back. Right on the last: it bumps right.
3. OK held on a card in Inicio: every choice of its menu with its icon; Up on the first choice: it bumps up.
4. Ajustes: Left on the rail: the row bumps; Right into the options, then Back to the rail: no flash, the row keeps its
   mark as the focus comes.
5. The player: the pills all with words (Pausa, Audio y subtítulos, Episodios, Información, Reparto, ¿Qué me he
   perdido?); Left on Pausa: it bumps; Right to the last pill, then Right again: it bumps.
6. Ajustes › Inicio › Menos animaciones on: Left on the rail stops without the bump. Then off again.
7. A series' page: Down to the seasons; Left on the first and Right on the last: each bumps whole, its ring uncut.
8. Inicio's Apps (Todas las apps): Up to Tus apps en Inicio; the first chip focused, whole, and Left: it bumps whole.
9. In Mono: Ajustes › Pantalla y aspecto's card and Ajustes › Inicio's rows: the switches on in Mono's light grey.


## Lighter frames: what the GPU drew for nothing (14 December 2026: on the TV, measured)

The household felt every screen's appearance and effect as heavy («no se sienten smooth sino pesados»). Measured on the
TV with HWUI's frame stats (60 Hz, 16.7 ms a frame) on the build of 14 December (de808d2c):
- Inicio at rest drew the screen again every 100 ms for the carousel's dot, about 10 to 15 ms of GPU each time.
- HWUI's overdraw view showed every pixel of Inicio and of a title's page drawn five times or more.
- A title's page opening: 20 to 40 ms of GPU a frame, so 25 to 30 frames a second, and once about 400 ms after OK a
  frame of 80 to 120 ms on the main thread as the page's content came (a hitch).
- Ajustes opening: 55 to 83 ms a frame, 12 to 18 frames a second; closing, 38 to 70.

What changed (look.md, rule 13), each with a bench switch (`Tuning`) that brings the old way back, to measure:
- **The window's own ground** (`bare`): the theme's colour under Compose's, which covers every pixel, went once Compose
  has drawn.
- **Inicio's ground** (`groundless`): drawn only where no picture covers the screen (`ArtCover`, told by
  `HeroBackdrop`), and under a page or the player.
- **The glass's sheen** (`sheen`): baked into a column of pixels (`Baked.glassSheen`) and stretched (`StretchBrush`),
  in place of a five-stop gradient over every pixel of glass each frame: Ajustes' sheet, the dock and its tiles, the
  top bar, every pill.
- **Fades** (`pagefade`): a page's (`PageHost`), its words' (`DetailsPageFrame`) and a dialog's dim fade on their own
  draws (`ModulateAlpha`) rather than through a full-screen buffer; a full-screen picture's fade (`ScreenLayer`: the
  shelves' scrim) too.
- **A sheet's dim** (`dimfilter`): the artwork under Ajustes, Mi lista, a grid, Juegos, En directo darkened by its own
  colour filter, one layer where it was two (Buscar's and a person's, with no dim, drew a clear layer for nothing).
- **The carousel's dot** fills a pixel a step (about 375 ms, 625 in the evening) rather than ten times a second.
- **Ajustes' glass** (`stillglass`): drawn once, in a layer of its own, as the sheet opens, then only laid down (its frost
  where the sheet stands whole, `glass(whole = true)`), so neither the sheet's growth nor what moves on it draws it
  again. Off, it is drawn live in every frame, as before.
- **Inicio's dots** (`dotlayer`): in a layer of their own, so the dot's step draws the dots alone.
- More switches, to tell what Ajustes costs: `artunder`, `sheetglass`, `railfade` and `pane` off leave that part out.
  They change live, with no restart: `adb shell content call --uri content://com.vesper.tv.dev --method tuning --arg
  stillglass,pane` (or `none`), taken by the next screen composed.

Measured on the TV (c43722b3, 14 December 2026, HWUI's raw frame stats, the render thread's work told from the GPU's):
- The 12:14 install (the first five above): Inicio's overdraw went from five draws a pixel to two, but the GPU's time a
  frame barely moved: the PowerVR skips what an opaque draw covers, so those draws had cost little.
- The still glass halves Ajustes' moves: a step along the rail 47 ms a frame before, 26 now (the GPU's part after the
  frame is handed over, 21.5 ms before, 8.7 now). The dots' layer: Inicio at rest 18 ms a frame before, 15 now.
- What is left in Ajustes: the artwork under the sheet about 5 ms of GPU a frame, the pane's draws about 11 ms of the
  render thread's; and, the real stop, composing each pane: 100 to 200 ms of the main thread at the opening and at each
  section (Ajustes composed ahead, below).

What to see on the TV, in order:
1. Inicio, nothing pressed: the dot fills smoothly; nothing else changes.
2. Ver ficha, then Back; the gear (Ajustes), then Back: each comes and goes as before, lighter.
3. The bench: Inicio started with each switch off in turn (`am start -n com.vesper.tv/.MainActivity --es screen
   inicio --es off sheen`), then the moves above measured with `dumpsys gfxinfo com.vesper.tv framestats`: frames a
   second and GPU per frame for each switch, against all the old ways together (`--es off
   bare,groundless,sheen,pagefade,dimfilter`).

## Ajustes composed ahead (14 December 2026: on the TV, measured)

Measured on the TV (c43722b3; HWUI's frame stats, atrace): each move along Ajustes' rail, and its opening, stopped the
main thread for 100 to 200 ms while the section's pane was composed (Reposo about 170 ms: 168 ms of a 205 ms frame in
Compose's recompose, the CPU at its 2 GHz all along). A full compile of the app (`cmd package compile -m speed`) changed
nothing: it is what composing costs on the Streamer. On the PC (`shots.py ajustes --cost`, below) the same moves cost a
33rd of that: a third of it the whole rail and sheet composed again at each key, the rest the pane, Inicio's the
heaviest (about 450 ms on the TV).

What changed (look.md, rule 13):
- **The rail** composes again only the two rows a move changes (`RailSection` reads the focused section itself); the
  sheet around it, nothing.
- **The pane composed ahead** (`AheadHost`, ui/look/Ahead.kt): the section the focus rests on is composed in what each
  frame leaves free once it is drawn, measured in a frame of its own, then shown with its name in one frame, as one
  piece, as before. A section the focus leaves before it is whole is dropped; Right or OK on it finishes it at once and
  goes in.
- **Pieces it can pause between**: Inicio's rows are a composable each (`HomeRowSetting`, so Mover composes again only
  the rows it moves); Android's pages this TV answers are read as Ajustes opens, off the main thread
  (`prefetchAndroidPages`), as Mis servicios', Aplicaciones' and Juegos' already were; Reposo's confirmations are put
  together only on OK.
- **The bench**: `python native/tools/shots.py ajustes --cost --keys "down*12 up*12"` (pc-shots.md).

On the PC, after each key along the rail: its own frame composed 3 to 14 ms before, 0.3 to 0.5 now; the worst frame
0.5 to 2.8 ms, as the panes come a piece at a time.

Measured on the TV (08f311c7, installed 14 December 2026 at 16:08; HWUI's raw frame stats and atrace, as before; Ajustes
opened from the gear on Pantalla y aspecto, two rows up and back, six rows down at once and back, as a held arrow):
- **A key at a time along the rail:** the main thread's longest frame 8 to 13 ms (137 to 190 before); the longest wait
  between two frames 33 to 50 ms (100 to 150 before); the main thread quiet again, the pane whole, about 0.2 s after
  the key (0.25 to 0.4 s before, most of it one stop).
- **Held (six keys at once):** the longest frame 10 to 17 ms, waits of 33 to 67 ms at most; the pane whole 0.25 s after
  the last key, on the right section (captures).
- **The render thread and the GPU** as before: about 16 ms of issuing and 9 ms of GPU after the swap a frame, pipelined,
  so the ring moves at 60 frames a second most of the time.
- **The opening is what is left:** one 97 ms frame of the main thread as the sheet comes, its pane composed with it
  (before, 61 ms, then a 201 ms stop in the middle of the sheet's rise); the rise itself runs at 20 to 30 frames a
  second, the render thread issuing 30 to 60 ms a frame as the glass is drawn the first time.
- Android's pages read as Ajustes opened: 8 of 8 in 11 ms. No crash.

What to see on the TV, in order:
1. Ajustes, then Down and Up along the rail, a key at a time and held: the ring moves without stops, and each section's
   pane comes whole, with its name, a moment after the focus rests on it. Seen in the bench's captures.
2. Right on a section just reached: in, to its first row, as before.
3. Inicio's section: its rows with their switches, and Mover (Up and Down carry the row, OK leaves it, Back puts it
   back), as before.
4. Ajustes de Android: its pages, as before.
5. The bench (`tvahead.py` in the session's scratch, or by hand): `dumpsys gfxinfo com.vesper.tv framestats` over
   the moves, no frame of the main thread over about 30 ms. Done: 17 ms at most.

## Ajustes' opening, composed and drawn ahead (17 December 2026: built, not yet seen on the TV)

What was left of Ajustes (above): its opening. The TV's trace of 14 December, frame by frame on the render thread:
- **The rise drew its words anew in every frame.** The sheet grows from .94 as it opens, and drawn live at a size that
  changed each frame, every word on it was drawn at each frame's size: the glyph cache overflowed ("Atlas full") and 4
  to 16 pieces of it went to the GPU again in every frame, which ran at 25 to 58 ms.
- **Inicio was drawn whole under the page's fade,** its words included, and each of the dock's thirteen tiles went
  through a buffer of its own in every frame Inicio drew, at rest too ("alpha caused saveLayer 76x76", 13 a frame).
- **The opening composed the sheet with its first pane in one frame,** 97 ms of the main thread.

What changed (look.md, rule 13):
- **The sheet is a layer of its own** (`sheetlayer`): drawn once at its size, grown as a whole, and what changes on it
  drawn again alone. A dialog's card is one too while it grows or goes.
- **Inicio is a layer while a page comes in or goes over it** (`iniciolayer`): drawn once, laid down under the fade.
- **The dock's tiles take their alpha as a layer kept from frame to frame** (`docklayer`), never a buffer each frame.
- **Ajustes composed ahead** (`aheadpage`, `PageOpening`, ui/look/Ahead.kt): while the focus rests on Ajustes' button,
  MainActivity lays Ajustes on the stack, nothing of it showing and the focus kept out, and composes it a piece at a time
  in what each frame leaves free (its rail and foot, then its first pane, `AheadHost` both); OK opens it at once and it
  comes in whole. It goes as the focus leaves the button. Opened another way (Panel rápido, an app's Ordenar en Ajustes),
  or by an OK quicker than it, what is left is composed at once and it comes in whole a moment after, as before at most.
  Where its first pane waits for what it shows (Aplicaciones' banners), the sheet comes without it, the pane once read,
  as before.

What to see on the TV, in order:
1. Up to the top bar, Right to Ajustes' button, a moment's rest, OK: the sheet comes at once, growing evenly, its words
   steady as it grows; the focus on the section it was left on.
2. OK on the button straight after reaching it: the same, a moment later at most.
3. Back: Inicio as it was, the focus on the button again.
4. Left and Right along the top bar past Ajustes' button: nothing stops, nothing shows.
5. A card's menu (OK held): its card grows evenly.
6. The bench: `dumpsys gfxinfo com.vesper.tv framestats` and atrace over Ajustes' opening, each part's switch off and on
   (`content call --method tuning`): the rise near 60 frames a second, no frame of the main thread over about 30 ms.

## Limits worth knowing

- **A row's cards past the gutter.** A row starts at the screen's edge, so that the focused card's
  zoom and shadow can spill left of the gutter (168). The card before it rests at the gutter less the
  gap (136 to 148), and showed its last 16 to 28 px between the rail (120) and the focused card. It
  now fades as it slides out (`leavingFade` in `ui/Inicio.kt`, every row, Buscar's too), going by the
  row's own layout, so the cards before a row's end, where the focus walks on with no scroll, stay
  whole (cut by the rail, as Kodyfin's lists cut them at their edge).

- **The autopilot.** It injects keys inside the app, skipping Android's input dispatcher.
  `fluidity remote` covers the whole path.
- **Baseline profiles.** Only the libraries' profiles ship. Vesper's own code has none until a
  Macrobenchmark can run on a device.
- **Blur over video.** Live blur over a SurfaceView video is impossible: its pixels never reach the
  app's window. Glass over video is a translucent tint, which `glass` measures.
- **The identity on the server.** The dev token (`tvspike.py config`) is used with the dev tools' identity
  (`kodyfin-dev`, as `native/tools/devenv.py`), so the server renames no device. The first-run wizard signs in with
  Quick Connect as Vesper itself, with a device id of its own (The first-run wizard, above).
