# Vesper, step 0: the spike

Vesper is the native Android TV app that will replace both Kodyfin (Kodi) and Google TV's launcher on
the household's Google TV Streamer. This step proves the risky parts before the full build. Nothing
in it has run on the TV yet: the TV script below runs each measurement, with the user present.

## What is built

`native/` is a Gradle project of its own (applicationId `com.vesper.tv`), beside `companion/`, so it
lives alongside Kodi and the companion during the transition.

| Part | Where | What it proves |
|---|---|---|
| Inicio | `ui/Inicio.kt` | Compose for TV on the Streamer: a full-bleed hero (the focused card's backdrop, crossfaded after the focus rests), the apps row with the TV's banners, four Jellyfin rows (Seguir viendo, Siguientes episodios, Películas añadidas, Series) with focus lift and scale. Focused cards stay at the row's start, the focused row near the top third. |
| Glass | `ui/Glass.kt` | Six panels over a backdrop: plain tint, RenderEffect blur over a still backdrop, the same over a drifting backdrop, a CPU blur made once, Jellyfin's server-side blur. And a tinted panel over playing video (`player/PlayerScreen.kt`). |
| Player | `player/Playback.kt` | Media3 1.11.1 on Jellyfin's files as they are: platform decoders and passthrough first, Jellyfin's FFmpeg decoder (1.9.0+1) for DTS, libass through ass-media 0.5.1 (MKV fonts included), display-mode switching three ways, Pluto TV's stitched HLS. Every run writes one report. |
| Jellyfin | `jellyfin/Server.kt`, `Guard.kt` | The official SDK 1.9.4 (the first for the server's API 12.4.0). `Guard` refuses any request that is not a GET or HEAD, and the routes that report playback, mark titles or open a session socket. The spike cannot change the watch history. |
| Benches | `bench/` | Frame timings from FrameMetrics (UI thread, render thread, GPU, deadline) and an autopilot that presses the D-pad at a set pace, tapped or held. |
| The computer's way in | `dev/DevProvider.kt` | `content write` takes the config from adb's stdin, so the token is never in a command line or log. `content call` runs a bench or turns the HOME alias on or off. It answers the shell and root users only. |
| HOME | `AndroidManifest.xml` | A HOME activity-alias that stays disabled until `tvspike.py home apply` asks the app to enable it. |
| The remote's buttons | `keys/KeyService.kt` | A key-filtering accessibility service for YouTube, Netflix and the star, for when launcherx is off. Enabled only by `home keys`. |

The stack is Kotlin 2.5, AGP 9.5.3, compileSdk 37.2, minSdk 31, Compose BOM 2026.12.00, tv-material
1.1.0 and Coil 3.6.3. The APK is armeabi-v7a only, since the Streamer's userland is 32-bit. These are
the versions jellyfin-androidtv ships together.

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

The Python CI never sees `native/`: there is no `test_*.py` in it.

## The TV session

`python native/tools/tvspike.py <step>` reuses `tools/tvnight.py`'s session folder, journal and adb
layer:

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

## Limits worth knowing

- **The autopilot.** It injects keys inside the app, skipping Android's input dispatcher.
  `fluidity remote` covers the whole path.
- **Baseline profiles.** Only the libraries' profiles ship. Vesper's own code has none until a
  Macrobenchmark can run on a device.
- **Blur over video.** Live blur over a SurfaceView video is impossible: its pixels never reach the
  app's window. Glass over video is a translucent tint, which `glass` measures.
- **The identity on the server.** The dev token is used with the dev tools' identity (`kodyfin-dev`,
  as `tools/devenv.py`), so the server renames no device. The final app will log in with Quick
  Connect.
