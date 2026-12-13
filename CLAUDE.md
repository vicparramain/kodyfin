# CLAUDE.md

Vesper (com.vesper.tv) is the household's own Android TV app on their Google TV Streamer. It is:
- the TV's launcher (its HOME);
- the client and player of a friend's Jellyfin server;
- the way into their streaming services, live TV, music, pódcasts, radio, games and Gemini's features.

The project:
- The code is a Gradle project in native/: Kotlin, Compose for TV and Media3.
- The look is Vesper Home's (github.com/KC900/vesper-home, MIT) since 12 December 2026: its whole look and visual language over Vesper's own functions. Apple's tvOS 26 is no longer the model (Look and motion, below).
- The working spec and log is native/docs/spike.md. It has one section per feature: what is built, and what to see on the TV, in order.

## Where things are
- native/app/src/main/java/com/vesper/tv/: the app, one package per part:
  - jellyfin/ (Server, Guard, Marks), player/, ui/ (ui/look: the look's parts), daily/ (the daily pass and Inicio's rows);
  - ai/ (Gemini), trakt/, services/ (the household's services, TMDb's where to watch), apps/ (the apps row, Cast's keeper, Vesper's own adb);
  - keys/ (the remote's buttons), setup/ (the first-run wizard), phone/ (Vesper en el móvil);
  - live/, music/, games/, dream/ (the screensaver: Inicio en reposo), sonos/, weather/, youtube/, subs/, dev/ (the computer's way in).
- native/app/src/main/res: English strings in values/, Spanish in values-es/.
- native/app/src/test: JVM tests, and the PC shots (shots/).
- native/docs:
  - spike.md: the spec, as above;
  - launcher.md: HOME without Google TV's launcher, the remote's keys, Cast's keeper;
  - live-tv.md;
  - pc-shots.md: Vesper's screens on the PC, and the Android emulator;
  - look.md: the look's rules, which every screen follows;
  - retroarch.md.
- native/tools: the computer's tools (Workflow, below), with their tests in native/tools/tests.
- docs/redesign: the boards (*.dc.html, vesper.css) of the tvOS look. Every screen left them on 13 December 2026 for Vesper Home's look (Look and motion, below); code comments still cite them.
- .env: local dev values, git-ignored. See .env.example.

## Kodyfin, retired (11 December 2026)

What it was:
- Vesper replaced Kodyfin, a Kodi front end. Kodyfin was a skin and add-ons, a setup wizard, a Kodi repository on GitHub Pages and a companion launcher app (com.kodyfin.home).
- Kodi and the companion were uninstalled from the TV. On 11 December 2026 their parts left the repo: addons/, tools/, tests/, pinned/, companion/, the CI and Kodyfin's docs.
- The same day the Kodi repository left GitHub Pages: the site is unpublished.

Where it is kept:
- The last commit with Kodyfin is a16577f5.
- The whole history: %LOCALAPPDATA%\kodyfin-backups\kodyfin-before-kodi-removal-20261211.bundle.
- The removed files: kodyfin-kodi-parts-20261211.zip, beside the bundle.
- Comments that cite Kodyfin's spec, tools or modules (kodyfin.outside, service.kodyfin...) mean that archive.

What Vesper still takes from Kodyfin:
- Its logic, ported to Kotlin.
- The household's Mi lista, imported from Kodi's profile on 8 December (services/KodyfinImport.kt).
- Juegos' titles in /sdcard/Juegos/.kodyfin/titles.json (games/Library.kt). Keep that file.

## Hard rules

### Jellyfin
- Normal user token only. Never change the server's settings, library or users.
- Vesper writes only the household's own user data, approved on 8 December 2026:
  - the playback reports (start, progress, stop);
  - favourites (Mi lista);
  - watched marks;
  - Me gusta and No me gusta ratings.
- jellyfin/Guard.kt is the allowlist. Its writes go to the configured server alone, and every other write fails there.
- The spike's bench runs (tvspike.py player) never report playback.
- Check every Jellyfin route against the server's OpenAPI document before using it: add it to native/tools/check_routes.py (ROUTES, WRITES) and run it. Documented routes only, never the legacy /Users/{userId}/... ones.
- Fetch the server's embedded subtitle tracks sparingly, in the background, with a long timeout. The first request for one makes the server read the whole file to extract every text track.

### Jellyfin first (the user's rule: "es el fin de todo lo que estamos haciendo")
- A title Jellyfin has shows, opens and plays as Jellyfin's, even when a service has it too.
- Every list that mixes sources puts Jellyfin's titles first. A title in both is one entry, Jellyfin's.
- The one exception: Seguir viendo shows what is in progress on a service (Android's Watch Next) as that service's card, logo included, and OK opens its app.
- Duplicates are one entry. Play the highest resolution unless the user picks another version (Elegir versión).
- Outside titles come only from the household's services. Those are the apps on the TV in Mis servicios; rentals and purchases count only with Mostrar alquiler y compra. Such a title carries its service's logo, with JustWatch credited.
- A title nobody can watch is not shown. The one exception, the user's choice: the person page's last row, quieter, which never says "No disponible".
- Never suggest what the household watched, as far as Vesper can know: Trakt's history, No me interesa, Ya la he visto.
  - Someone's page (Persona) is their work, not a suggestion: what the household watched stays there with its tick, and only No me interesa leaves it (the user, 13 December).
- Recommendation rows (daily/Outside.kt):
  - Jellyfin's titles come first. The services fill the places after them: a third of the row at most, and never more than half as many as Jellyfin's.
  - Never a row of the services' titles alone.
  - The rows are made once a day by the daily pass, never as Inicio loads.
- Free and legal sources only: never DRM, tokens or a stream taken from an app. A channel or title that cannot play inside Vesper opens in its official app.

### What the household reads
- The name is Vesper, with a capital V, wherever a person reads it. Ids, packages and log tags stay lowercase.
- The UI speaks Spanish to one viewer: tú (Porque viste, tu lista), never vosotros.
- It never says "servidor" (Jellyfin is "tu Jellyfin" in the wizard) nor "No disponible".
- English for code, comments, identifiers and values/; Spanish in values-es/.
- Nothing scrolls by itself. A plot that does not fit ends in an ellipsis, and the page offers Leer más.

### Look and motion
Vesper Home is the model, chosen by the user on 12 December 2026 in place of Apple's tvOS 26:
- What it is: github.com/KC900/vesper-home, another Google TV launcher named Vesper, MIT. Vesper takes its whole look and visual language and keeps every function of its own: nothing of Nuvio or Stremio, no new dependency. Code borrowed from it keeps its copyright and MIT notice (assets/licenses/VesperHome-MIT.txt).
- Fidelity (the user, 12 December): redo each screen from Vesper Home's screenshot, its code and its README and CHANGELOG (its behaviours), with ui/look/Cinema.kt's pieces; drop the old pieces that clash. A screen is done when its PC shot stands beside Vesper Home's as the same app.
- Four of its functions came too (the user's choice, 12 December): Novedades, Copia en el móvil, Almacenamiento, Ajustes de la tele.
- Adapted for the sofa (the user, 13 December, after the literal port felt cramped and unfinished): native/docs/look.md holds the rules every screen follows (sizes, whole pictures, one row to a line, actions in view, the glass, panels over video). A screen is done when it follows them and nothing of tvOS is left.
- The canvas is the title's artwork, full screen, under everything.
- Glass: panels, sheets, pills and the dock are glass, a tint with a sheen from the top and a bright rim.
  - Its blur is Vesper Home's: a 192x108 copy of the backdrop, blurred on the CPU a few times a second, of which each panel paints its part. Never a full-screen blur every frame.
  - Over playing video it is a tint (the Streamer's limits, below).
- Themes: Vesper Home's eight (Ember, Veil, Aurora, Haze, Glacier, Bloom, Mono, Gilded), all dark, their tint optionally following the artwork.
  - They replace Oscuro, Negro, Claro and the accents: Claro is gone.
  - Mono is the default (the user's choice). Check every screen in all eight.
- Type: Manrope, with eyebrows in tracked capitals. The subtitles keep Inter Medium (the user, 12 December: they must be very legible, and were perfect in it).
- No rail:
  - top left, a capsule with the clock and the weather;
  - top right, round glass buttons: Buscar, Mi lista, Ajustes;
  - Inicio: the spotlight (the artwork, the title's logo, its facts) and under it the dock: Vesper's places (Películas, Series, Anime, TV, Música, Juegos), a thin rule, the household's apps and Apps. The rows come below the dock.
- Sheets over the artwork: Ajustes alone, in two panels: grouped categories on the left, options as a grid of chips on the right, a hint at its foot.
- Pages the whole screen (the user, 13 December 2026: the card in the middle «se come espacio útil»): the ficha, Persona and Buscar, their words at the gutter over the artwork and a page's shade (Inicio's, deeper at the left), their rows from edge to edge (look.md, rule 4).
- A title shows its official logo, Jellyfin's Logo image, else its name.
- Left out of Vesper Home: its profiles, Stremio's add-ons, M3U lists, NextDNS, its updater.
- Every screen was redone in it on 13 December 2026 (spike.md: The look: Vesper Home's, and a section per screen); ui/look holds its pieces.
- No stock Material look anywhere.
- Light but never abrupt: animate position, scale and opacity. Menos animaciones (Ajustes › Inicio) turns the zooms and rises off.
- The Streamer cannot blur playing video: a SurfaceView's pixels never reach the app's window. Glass over video is a translucent tint. Real blur only over still pictures.
- A full-screen gradient drawn live cost about 30 ms a frame on the Streamer's GPU: bake large gradients into pictures (ui/look/Baked.kt, native/tools/brand.py).
- Every empty and loading state must look intentional, a fresh install's too. Data a screen needs is fetched as it opens, not only in the background.

### Privacy and outside services
- No secrets or personal data in the repo: the server's address, users, tokens, API keys, Trakt's credentials, the TV's address. They live in .env and reach the TV through adb's stdin (tvspike.py config), never a command line.
- The tools never print secrets or the TV's address.
- Test data is invented, never a real title, id, name or picture of the server's.
- Captures and logs stay out of the repo: captures/ is ignored.
- Gemini (ai/). What may go to Google:
  - a title's name, year, genres, type and rating, and for a service's title its TMDb premise;
  - the names the last days' themed rows had;
  - Buscar's request;
  - Tu resumen's numbers.
- Gemini, how:
  - What it writes is checked against the data sent before it shows.
  - Text the household reads is asked at temperature 0.4. At Gemini 3's default 1.0, Flash-Lite misspelt Spanish now and then.
  - Live calls spend the user's free daily quota, shared with their own use: a handful, never a loop.
- Ponme al día and ¿Qué me he perdido? never tell anything after where the household is:
  - only text from before the point goes to Gemini: the subtitles up to it, and summaries of earlier episodes;
  - the prompt forbids adding, guessing and deducing.
- Trakt:
  - The household signs in with a device code.
  - Never write to their account to test (scrobbles, history, ratings).
  - The first sync, both ways, runs on the TV with their OK.
  - Follow developer.trakt.tv's API document.
- YouTube and YouTube Music: never write to the household's account to test (Me gusta, subscriptions).
- OpenSubtitles: every download counts against the account's daily quota, so download only with the user's OK. native/tools/check_opensubtitles.py checks the routes without downloading.
- The Sonos soundbar (sonos/): a SetEQ changes the household's sound. Only the TV writes to it, and a test needs the user's OK.
- The weather beside the clock (weather/):
  - The place is the network's (GeoJS, once a day at most) or the city typed in Ajustes, never one from anywhere else.
  - Its city and coordinates never reach a log, an error, a capture, a report or the repo.
- Filler and recap episodes come from MyAnimeList's flags through Jikan:
  - a page every 1.5 s at most, only for the anime the household follows, never in bulk;
  - a mark needs an exact match.

## The TV (shared: the household watches it)

The device:
- Google TV Streamer (kirkwood), Android 14 with a 32-bit userland: the APK is armeabi-v7a only.
- Vesper is HOME, with Google TV's launcher (launcherx) disabled (native/docs/launcher.md).
- keys/KeyService.kt takes the remote's YouTube, Netflix and star buttons.
- Cast's keeper (apps/) restores Cast's credentials after every reboot, through Vesper's own adb connection.

Before acting:
- Ask before taking over or capturing the TV, and before a reboot.
- Never act while someone uses another input (the PS5): waking the Streamer can switch The Frame's input over HDMI-CEC.
- Install only when nothing plays. Chain the check with && before the install, so a failed check stops it.

Real writes:
- The TV's dry run is off since 9 December 2026: marks, hearts, ratings, plays, Trakt and the Sonos really send.
- Never press OK on any of those to test. Try writes on the emulator with the dry run on (`adb shell content call --uri content://com.vesper.tv.dev --method dryrun --arg on`, dev/DevProvider.kt): every write to Jellyfin stays on the device.
- Never send two OKs without a capture between them.

adb:
- adb goes over Wi-Fi to TV_ADB_ADDRESS (.env), port 5555, which comes back about 90 s after a boot.
- The address changes when the TV is powered off. Find it with `adb mdns services`, check `getprop ro.product.device` says kirkwood, and update .env, never printing it.

Traps:
- After an install Vesper cold-starts. Wait for the log's VESPER_READY inicio (about 8 s) before sending keys.
- `adb shell uiautomator dump` switches every accessibility service off, KeyService included. Put enabled_accessibility_services and accessibility_enabled back afterwards. An update drops KeyService for a moment; tvspike.py's install checks it again at its end.
- On Inicio's hero, Left steps the carousel back, and Up reaches ¿Qué vemos?, whose OK starts Vesper listening, through Google's speech service (it listens to the room). Reach the rail from the apps row: Down, then Left.
- The TV has a second Android user (userId 10). dumpsys package lists a grant per user: check user 0's.
- While music plays, Vesper holds Secure sleep_timeout at -1 (music/), and puts the household's value back afterwards.
- Ajustes › Reposo writes System screen_off_timeout (Atenuar tras), Secure sleep_timeout (Apagar la tele tras) and the screensaver's settings (screensaver_enabled, screensaver_activate_on_sleep, screensaver_components). They are the household's: read them before a test and put them back after.
- The daily pass (AI rows, Próximamente, covers, the guide) runs while the TV is idle. A fresh install shows those parts only later, so judge them after it ran. On Inicio, report rows by counts, never titles.

## Workflow
- Analyse feasibility and agree the plan before writing code for a new part.
- Build the unit tests and the release APK (R8, what the TV runs):
  `powershell -ExecutionPolicy Bypass -File native\tools\gradle.ps1 testDebugUnitTest assembleRelease`
  - It uses the portable JDK and SDK in %LOCALAPPDATA%\kodyfin-launcher-tools (no admin rights on this PC).
- No CI runs since Kodi left. Run the build above and `python -m pytest native/tools/tests` before every push.
- Look at a visual change on the PC first: `python native/tools/shots.py [screen ...] [--keys "..."]` draws the app's screens at 1920x1080 in the three modes (the eight themes once Fase 0 is built), with an invented household (native/docs/pc-shots.md). Then the TV.
- The TV, step by step: `python native/tools/tvspike.py <step>` (check, install, config, home ..., restore; its docstring lists them all).
  - Without --yes, a step only prints what it would do.
  - Every change writes its undo first, in tvsession.py's journal, in %LOCALAPPDATA%\kodyfin-tv-backups, never the repo.
  - TVSESSION_TV=emulator-5584 aims it at the emulator.
- Dev token: `python native/tools/jellyfin_login.py` logs in with Quick Connect and fills JELLYFIN_TOKEN in .env. No passwords anywhere.
- Checks:
  - check_routes.py: Jellyfin's routes;
  - check_opensubtitles.py;
  - brand.py --check: the brand pictures against their board;
  - arcade_dat.py --check: Juegos' arcade names;
- When a feature is built, write or update its section in native/docs/spike.md: what it does, and what to see on the TV, in order. Write "built, not yet seen on the TV" until the TV has shown it.
- Small commits, subject "Vesper: ...". Before each:
  - scan the diff for private data;
  - scan it for control characters;
  - never commit .vscode/ or .env.
- The Bash tool's heredocs can halve backslashes. A script holding regexes goes through the Write tool, or a `\b` may become a backspace in the file.
- Agents at once work in worktrees of their own. They share one scratchpad folder, so keep your scratch files in a folder of your own there.
