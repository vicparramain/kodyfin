# Vesper as the real home: what works on the Streamer, what it costs

The Google TV Streamer (`kirkwood`, Android 14) is the household's TV box. The user wants a true
launcher replacement, not the companion's redirect. This page holds the research and the reversible
script that would do it. Nothing has run on the TV yet: `home apply` refuses without
`--replace-google-tv`.

## Why the HOME role alone cannot work here

The TV's own backup of 1 December (`home-activities.txt`) lists the HOME candidates with their
intent-filter priorities:

| Priority | Activity |
|---:|---|
| 2 | `com.google.android.apps.tv.launcherx/.home.HomeActivity` |
| 1 | `com.google.android.tungsten.setupwraith/.RecoveryActivity` |
| 0 | `com.kodyfin.home/.HomeActivity`, `.FallbackActivity` (any third-party home, Vesper's too) |
| -1000 | `com.android.tv.settings/.system.FallbackHome` |

Android resolves Home in `ResolveIntentHelper.chooseBestActivity`. When the top two candidates differ
in priority, the first wins outright. The role holder and the preferred activity are consulted only
for a tie at the top.

Only system apps may declare a HOME priority above 0. So while launcherx (2) or setupwraith (1) is
enabled, nothing else can be Home, whatever `cmd role add-role-holder` or `cmd package
set-home-activity` say.

That is exactly what the TV did on 30 November: `set-home-activity` answered `Success`, the HOME role
moved to the companion, and Home still opened launcherx (the session's `tvnight.log`).
cleanyourtv saw the same on a Streamer of the same build: with launcherx disabled, setupwraith's
RecoveryActivity claimed Home "even though `cmd package set-home-activity` reported success" [C1].

The shell cannot disable a single activity of another app, only whole packages: "Shell cannot change
component state" unless the app is test-only. `pm hide` fails without root [C1]. Device-owner and
profile-owner tricks need a device without accounts.

So the only way is to disable **both launcherx and setupwraith** (`pm disable-user --user 0`, whole
packages). Home then falls to the priority-0 candidates, where the role and the preferred activity
pick Vesper. `tvspike.py home check` prints the candidates and which one would win in each case.

## What it costs, item by item

| Area | Without launcherx and setupwraith | What Vesper does about it |
|---|---|---|
| **Home** | Native, no flash, no redirect. At boot Android starts Vesper | That is the point |
| **Settings panel** (hold Home, the quick-settings dashboard) | Gone: only launcherx's `DashboardHandler` answers `TOGGLE_NOTIFICATION_HANDLER_PANEL`. The system resolves it among system apps only, so a sideloaded app cannot take it | Vesper's own panel, Ajustes › Ajustes de Android: network, display and sound, a remote's or an accessory's pairing, Energía, Android's apps, date and time, the device's information and all of Android's settings (`com.android.tv.settings` stays), each by the first of its actions this TV answers (`SystemPages`). The Streamer answers no standard action for Bluetooth, the display alone or the screensaver: the pairing and Energía are Google TV's own pages, and display and sound are one page there |
| **Profiles and accounts** | Settings › Accounts & Profiles and Apps only mode are launcherx slices. With setupwraith off, "Apps & services" and "Apps only mode" show *Unavailable* [R1] | Adding or removing a Google account needs a `home restore` window. The household uses one profile |
| **The remote's buttons** | YouTube (190), Netflix (191) and the star (313) are global keys sent to launcherx's receivers (`GLOBAL_BUTTON`): silent without it [C1] | `KeyService`, a key-filtering accessibility service, catches the three and opens the app. **Risk:** key filtering stopped held volume from repeating after about six steps on cleanyourtv's unit [C1]. `home keys` measures it with launcherx still on |
| **Voice** | The mic still reaches the Assistant (Katniss). Its media searches show their results in launcherx, so they fail; app commands ("abre Netflix") still work | Buscar's own mic: `SpeechRecognizer` (`com.google.android.tts`, kept). KeyService could also take the mic key into Buscar |
| **Ambient mode** | It is `dreamx`, a separate package, so the screensaver keeps working. The star set to Google's Home panel does not | Nothing needed. Vesper's own screensaver later (a DreamService) |
| **Cast** | Cast's receiver reads its device credentials from setupwraith's provider and keeps them in memory only. Without setupwraith, casting fails ("No private key, hence empty signature") after every reboot or receiver restart [C1] | Vesper's Cast keeper does it by itself ([below](#cast-without-google-tv-vespers-keeper)): through its own adb connection, allowed once on the TV (`home selfadb --yes`), it runs the ritual at every boot and whenever its watch sees the receiver restarted or failing. The ritual: launcherx on first (so a Home press lands on Google TV, never on RecoveryActivity), setupwraith on until `ClientAuthSigner` appears in the log (7–30 s), then both off. Ajustes › Ajustes de Android › Chromecast shows it, with Arreglar ahora. `home cast --yes` goes through it; the computer's own ritual is the fallback |
| **audioproxy** | Persistent. Without setupwraith it cannot get the credentials and crash-loops in Settings › Display & Sound, and RescueParty then resets settings and finally offers a factory reset [C1] | Disabled before setupwraith. Cost: Nest speakers as TV sound; the household uses the Sonos on eARC |
| **Wi-Fi** | A saved network created during setup belongs to setupwraith. Disabling it can drop that network, and the TV goes off the network and off adb [C1] | `home apply` refuses while any saved network's creator (`cname`) is setupwraith. Re-join the network in Settings (it becomes `android.uid.system:1000`) or use Ethernet first |
| **System updates** | setupwraith hosts `SystemUpdateService` on this build [C1], so updates may not arrive. On a Chromecast, updates still installed but re-enabled packages [R1] | Update window: `home restore`, update, `home apply` again. Once a start, as Inicio first shows, Vesper checks that launcherx and setupwraith are still off and says so with the computer's command if not (`HomeCheck`, logged as `home: launcher_back` or `setup_back`) |
| **OTA re-enabling** | Updates can re-enable packages [R1]. If setupwraith comes back while launcherx stays off, RecoveryActivity wins Home and crash-loops the system every ~47 s, then RescueParty steps in [C1] | Never enable setupwraith without launcherx: `home restore` and `home cast` enable launcherx first. Vesper's boot check catches the half state. The panic command from the PC is `home restore --yes`, which retries between restarts |
| **Notifications** | Google TV shows notifications in launcherx's panel: none any more | Later: a NotificationListenerService in Vesper, granted from adb |
| **Watch Next and channels** | Apps write them to TvProvider (`com.android.providers.tv`, kept), so Vesper can read them with READ_TV_LISTINGS (the companion does). Plex's Watch Next posters did not load in Projectivy [R1] | Check the Netflix and YouTube rows after apply |
| **Play Store** | Works (its own app). Google TV's Apps tab goes | A Play Store tile |

## The script

`python native/tools/tvspike.py home <action>` follows `tools/tvnight.py`'s pattern. Each change
writes its undo to the session's `journal.jsonl` and `restore-home.sh` before it runs, and `home
restore --yes` undoes them newest first. Nothing changes without `--yes`.

- **`home check`** (read only): HOME and its candidates with priorities, the role, the three packages'
  states, the network transport, saved Wi-Fi creators, RescueParty's boot count and system crashes,
  who takes `GLOBAL_BUTTON` and the dashboard, the accessibility services, and Vesper's Cast keeper.
- **`home plan`**: the steps below and the check.
- **`home selfadb [--yes]`**: Vesper's own adb connection, made once with the household at the TV, before
  `apply`. Without `--yes` it reads the Cast keeper's state, its counts and its last run, and prints what it would
  ask. With it, Vesper connects (`content call ... --method cast --arg connect`, which waits 90 s for the answer), the
  TV asks «¿Permitir la depuración por USB?», and the household ticks «Permitir siempre desde este ordenador» and
  presses «Permitir». Its undo, written first, forgets Vesper's key (`--arg forget`).
- **`home keys --yes`**: Vesper's KeyService on, with launcherx still enabled. The user presses
  YouTube, Netflix and the star, and holds volume up for 5 s. The log shows each key taken. This is
  the button risk measured before anything irreversible-looking.
- **`home apply --yes --replace-google-tv`**:
  1. Prechecks: Vesper installed, nothing playing, no saved network owned by setupwraith, RescueParty's
     boot count under 2, launcherx and setupwraith currently enabled. The TV reads 1 on a normal day (30
     November, 1 and 7 December 2026): PackageWatchdog counts every start of the system in its window, so 2 is a
     restart of the system without a reboot. Until 8 December the check asked for 0, and `apply` would have
     stopped on the TV.
  2. Then, in order:
     1. Vesper's HOME alias on (the app enables its own component).
     2. The companion's redirect off, if it is on.
     3. `cmd package set-home-activity com.vesper.tv/.HomeAlias`.
     4. `pm disable-user` audioproxy.
     5. `pm disable-user` setupwraith.
     6. `pm disable-user` launcherx, with Vesper brought to the front first, so no home transition
        happens on screen.
  3. RescueParty is checked after each package; a rise of its boot count, or of the dropbox's system crashes,
     from the precheck's undoes everything at once.
  4. Then set-home-activity again, the resolved HOME, a Home intent, the front activity, and the
     network.
- **`home cast --yes`**: the Cast ritual above, now. Once `selfadb` is done, Vesper runs it through its own
  connection (`--arg fix`: a look first, the ritual when the credentials are gone), as it does after every
  reboot; without it, the computer runs it. The computer's too turns launcherx off only once the package list
  says setupwraith is off (until 8 December it did not look).
- **`home restore --yes`**: launcherx first (priority 2 wins Home again), then setupwraith, audioproxy,
  the old HOME activity, the accessibility setting, the alias, and Vesper's adb key forgotten. Without
  the tool: `TV=<address> sh restore-home.sh` in the session folder.

Every step's dry run was checked against a fake adb on the PC. The real order is the one printed by
`home plan`.

## Recommendation

It is feasible, with real costs:

- Cast after reboots: Vesper's keeper runs the ritual by itself, once the TV has allowed its adb key. It is built and
  tested on the computer; it must be proven on the TV across two reboots and a receiver restart before Google TV goes
  for good.
- Updates: by hand.
- The three app buttons: depend on key filtering.
- Accounts: need a restore window.

If the household accepts those, the order is:

0. Before Kodi stops being used, bring Kodyfin's Mi lista into Vesper ([below](#before-kodi-goes-kodyfins-mi-lista)).
1. `home keys` with launcherx on: if held volume and arrows still repeat normally, the button risk is
   gone.
2. Re-join the Wi-Fi in Settings, or plug in Ethernet.
3. `home selfadb --yes` with Google TV still the home: the TV asks once for Vesper's key.
4. `home apply`, then a reboot: Vesper puts Cast's credentials back by itself within about two minutes, and the
   phone casts. Then a receiver restart and a second reboot, the same. On an evening with the user at the TV
   ([the steps](#on-the-tv-the-first-time)).
5. Live with it for a few days. `home restore` stays one command away.

Vesper itself needed:

- a quick panel: Ajustes › Ajustes de Android (built);
- the check at every start for re-enabled packages: Inicio's notice (built);
- the button handling: `KeyService` (built; `home keys` measures its risk);
- Cast's keeper: its own adb, the ritual at every boot and on its watch, Ajustes' Chromecast row (built);
- Buscar's own voice: its mic key asks the system's recogniser (`RecognizerIntent`), to be checked without launcherx.

If updates matter more than the flash, or the keeper fails on the TV, the redirect is the alternative. It costs the
flash, and the user has turned it down.

## Cast without Google TV: Vesper's keeper

The user, 8 December 2026: «Chromecast, esto es muy importante, no puedo perderlo, lo uso especialmente para
conectarme a YouTube.»

Cast's receiver (`com.google.android.apps.mediashell`, Chromecast built-in) reads its device credentials from
setupwraith's `CastInfoProvider` and keeps them in its memory only [C1]. With setupwraith off they are gone after
every reboot and every restart of the receiver's process. A phone that tries to cast then gets "No private key, hence
empty signature", and turns the device down: Cast's device authentication checks a signature made with the device's
key [Y3]. Google TV can stay off only if Vesper puts the credentials back by itself (`apps/CastKeeper.kt`,
`CastRitual.kt`, `CastWatch.kt`, `SelfAdb.kt`).

**Its own adb.** The Streamer's adbd listens on TCP 5555 while USB debugging is on.

- Vesper connects to it at 127.0.0.1 as any adb client does, with a key pair of its own: RSA 2048, made once in the
  app's `noBackupFilesDir` (never backed up), never logged or exported.
- The first connection makes Android ask on the TV (`home selfadb --yes`, or Arreglar ahora). After «Permitir
  siempre», every connection gets in at once.
- The library is [dadb](https://github.com/mobile-dev-inc/dadb) 2.0.0 (mobile.dev, 22 June 2026, Apache-2.0) [D1]:
  - it speaks adb's protocol over a socket, with no adb binary and no adb server;
  - it is pure JVM: okio, the Kotlin stdlib and `java.security` (a PKCS#8 key, raw RSA through `Cipher`), all on
    Android since API 26, with nothing JDK-internal and no native code, so armeabi-v7a needs nothing more;
  - it is maintained by mobile.dev, Maestro's makers, and 2.0 types its failures, which tell the states apart:
    nothing listening, no answer from the TV, refused;
  - it prints nothing unless the environment says `DADB_LOGGING=true`, which an app's never does.

**The ritual**, the same as the computer's:

1. launcherx on: while it is on, Home lands on Google TV, never on RecoveryActivity.
2. setupwraith on, only once the package list says launcherx is on.
3. The receiver's next try loads the credentials: `Created singleton instance of ClientAuthSigner` (tag
   `cast_shell`), waited for at most 45 s.
4. setupwraith off. Then launcherx off, only once the list says setupwraith is off. If Google TV came in front
   meanwhile (Home pressed), Vesper's HOME comes back in front first. Then `set-home-activity` again.

**Its safety rules:**

- Never setupwraith on while launcherx is off. A step the package list does not confirm leaves launcherx on: Google TV
  is the home again, which is safe. Ajustes says so («Google TV sigue activo»), and the keeper tries to put it back
  at its next look.
- RescueParty's boot count is read first: 2 or more (a restart of the system in its window) stops it. It is read
  again, with the dropbox's system crashes, after the change and every 10 s. Any rise puts both packages back at once,
  and no more automatic rituals run in that boot.
- Each change goes into its record (`cast-keeper.json`) before it is made. A ritual cut short (Vesper stopped, the TV
  restarted, the connection lost) is put back at the next chance: setupwraith off first, and launcherx only once
  setupwraith is off, whoever turned it on.
- It acts only in HomeCheck's state of Vesper the home with both packages off. With Google TV back in part, it does
  nothing.

**When it runs:**

- **At every boot**: BOOT_COMPLETED, or Vesper's first start after one; a minute after the boot, once nothing plays
  in Vesper.
- **Its watch**, while Vesper is in front (its activity started): every four minutes, once nobody has pressed a key
  for 10 s and nothing plays in Vesper.
  - A look is one local connection and two commands: the receiver's process (`pidof -s`), and its lines since the
    last look, filtered by logcat itself (`logcat -d -v epoch -T <time> -e 'No private key|Retry loading factory
    credentials|ClientAuthSigner' | tail -n 40`).
  - The ritual runs when the last line is a failure or a retry, or when the receiver's process is a new one.
  - Another app in front stops Vesper's activity, and the watch with it, so it never runs while a video plays
    elsewhere. A receiver restarted meanwhile is put right within about five minutes of Vesper coming back (its first
    look comes 45 s after Vesper is in front, once nobody has pressed a key for 10 s).
  - The cost: some tens of milliseconds of CPU every four minutes, and adbd's own lines in the log.
- **Arreglar ahora**, and `home cast --yes` from the computer: a look first; the ritual only when the look says the
  credentials are gone.
- Automatic rituals stay 5 minutes apart, four an hour at most. After a failure they wait 10 minutes, then 30.
  After three failures in a boot only the household's press runs one.

**What the household sees.** Ajustes › Ajustes de Android starts with Chromecast while Vesper is the home:

- its state: Listo, Arreglándose…, Necesita tu permiso en la tele, or No se puede: … (la depuración está apagada, lo
  rechazaste en la tele, Cast no respondió, Android dio la alarma, Google TV sigue activo…);
- Arreglar ahora beside it;
- a line under them that says what to do.

The TV's question takes Vesper's window focus while it shows. The focus back with Vesper still not let in reads as a
refusal.

**The log** says states and counts (`cast: boot: fixed in 9 s (1 retries seen)`), never a key or an address.
`tvspike.py home selfadb` without `--yes` reads the keeper's state, counts and last run (`content call ... --method
cast --arg status`).

**What it costs:**

- The household at the TV once, for the first connection.
- Android forgets a key nobody used for 7 days (`adb_allowed_connection_time`). The watch uses it every four minutes
  while Vesper is in front, but after a week away the first boot asks again: its connection waits 15 s, then Ajustes
  says «Necesita tu permiso en la tele» until Arreglar ahora. `settings put global adb_allowed_connection_time 0`
  would keep keys for ever; not done.
- dadb sends the public key whenever the TV does not know it, so any connection may make the TV ask. The background
  connects only once a connection the household started got through, and stops after one question goes unanswered.
- The signer line comes once per receiver process: a ritual run while the credentials are loaded never sees it. So
  Arreglar ahora looks first, and says Listo when nothing says they are gone.
- USB debugging stays on, adb on the home network as today.
- During the ritual (7 to 45 s), Home opens Google TV and the remote's app buttons reach launcherx.
- Whether the receiver tries again soon enough after a boot for the 45 s wait is the TV's to say.

### On the TV, the first time

With the user at the remote and nothing playing. Ask before each step.

1. Build (`powershell -ExecutionPolicy Bypass -File native\tools\gradle.ps1 --no-watch-fs assembleRelease`), then
   `python native/tools/tvspike.py install --yes`.
2. `python native/tools/tvspike.py home selfadb`, which reads only: «Chromecast (Vesper): … permiso de adb: no».
3. `home selfadb --yes`. The TV shows «¿Permitir la depuración por USB?» (or «inalámbrica») with an RSA fingerprint:
   Vesper's. The user ticks «Permitir siempre desde este ordenador» and presses «Permitir». tvspike says «Hecho».
4. `home check`: RescueParty at 1, no Wi-Fi of setupwraith's, «permiso de adb: sí». Then `home apply --yes
   --replace-google-tv`.
5. Cast YouTube from the phone. It works: the receiver loaded its credentials before `apply`.
6. `adb reboot`. Two minutes later:
   - `home selfadb` reads «Último: fixed (boot), N s»;
   - Ajustes › Ajustes de Android › Chromecast says Listo;
   - the phone casts again. This proves Cast survives a reboot without Google TV.
7. A receiver restart: `adb shell am force-stop com.google.android.apps.mediashell`, Vesper in front, nobody touching
   the remote. Within about five minutes `home selfadb` reads «Último: fixed (watch)», and the phone casts. Arreglar
   ahora does it at once.
8. A second reboot, and the same as step 6. Only then does Google TV stay off for good.

If a step fails, `home selfadb` says why, and `home cast --yes` tries again (through Vesper, or from the computer if
Vesper has no adb).

**The way back**: `home restore --yes`. It turns on launcherx first, then setupwraith and audioproxy, and puts back
the HOME role, the accessibility setting and the alias. Vesper's adb key is forgotten: the keeper can no longer get
in, and Android drops the key after a week unused. Without the tool: `TV=<address> sh restore-home.sh` in the
session folder.

## YouTube's TV code when Cast fails (research, not tried)

YouTube can pair a phone with the TV's YouTube app by a code [Y1]:

- on the TV: YouTube › Configuración › Añadir un dispositivo (older apps: «Vincular con código de TV») shows a blue
  code of numbers;
- on the phone: YouTube › Enviar › Añadir un dispositivo, the code, Vincular.

Google says it works even when the phone and the TV are not on the same Wi-Fi [Y1]. The pairing and the commands go
through YouTube's servers: the "Lounge" API that Chrome and the phone app use to control YouTube on TV apps [Y2].
Nothing goes through the local Cast receiver. Cast's device authentication belongs to the Cast channel: the receiver
signs a challenge with the device's key, and the sender checks it against the device's certificate [Y3]. A TV code
never goes through it.

So the TV code should keep YouTube working while Cast's credentials are gone. It is a fallback for YouTube only:

- other apps' Cast buttons (Netflix, the browser, Google Photos) and mirroring the phone's screen still need Cast;
- it links the TV's YouTube app, not the receiver, so the app may have to be open on the TV first;
- Google documents only the help page; the Lounge API is unofficial and changes with the apps.

Worth trying once: link the phone by code while Google TV is still the home. Then try it with Google TV off, in the
first minute after a reboot, before the keeper runs (it waits a minute). Nothing to build: the YouTube app does it.

## Before Kodi goes: Kodyfin's Mi lista

Kodyfin keeps what Jellyfin cannot in its plugin's profile on the TV
(`Android/data/org.xbmc.kodi/files/.kodi/userdata/addon_data/plugin.video.kodyfin/`). Once Kodi is no
longer used, nothing reads it again, so it comes to Vesper first:

| File | What it holds | In Vesper |
|---|---|---|
| `mylist.json` | When each favourite was saved. Jellyfin keeps no date for one | `MyListDates` (`mylist-dates.json`, the same format): Mi lista puts the last saved first, then the rest in the server's order. A date Vesper already has stays |
| `elsewhere.json` | Mi lista's titles the library lacks. **They exist only here** | `SavedTitles` (Mi lista para todo), at the dates Kodyfin saved them, in its order. Kodyfin kept the year, not the full date |
| `ratings.json` | What Kodyfin rated, No me gusta included, which Jellyfin cannot list | Kept as it came in `files/kodyfin/`, for the ratings record that comes later |
| `dismissed.json` | The services' titles put aside (No me interesa, Ya la he visto) | Kept as it came in `files/kodyfin/`, for the store that comes later |
| `approw.json` | Inicio's Aplicaciones as the household arranged them: the order, the apps taken off, the new ones, the last opened | Kept as it came, at `files/kodyfin/approw.json`. The apps row (`apps/AppRow.kt`) takes it over when the file is newer than what it took last. The same file taken again keeps its time |
| `playlog.jsonl` | Each play of the library's titles from December 2026, with the minutes watched. The service's, in `addon_data/service.kodyfin/` | Its plays from 1 December 2026 on join Tu resumen's play log (`resumen/PlayLog.kt`), each once. The summaries they can change are worked out again |

`python tools/vesper_import.py` does it in two steps:

1. **Without `--yes`, read only.** adb copies the six files into
   `%LOCALAPPDATA%\kodyfin-tv-backups\<date>_<time>_mylist` and the tool prints what each holds,
   counted by Kodyfin's own readers. adb reading files does not show on the TV.
2. **With `--yes`, after `tvspike.py install --yes`.** It copies them again and writes each into
   Vesper through the dev provider, the file on adb's stdin
   (`content write --uri content://com.vesper.tv.dev/import/<name>`). Then it reads back Vesper's
   counts (`content call --method imports`) and says, for each file, taken, unchanged or refused.

The rules (`services/KodyfinImport.kt`, tested in `KodyfinImportTest` and `tests/test_vesper_import.py`):

- A file is taken only whole and in Kodyfin's shape. A write cut short changes nothing.
- The same file taken again changes nothing. A title taken out of Mi lista since does not come back.
- Logs and the tool's output count. They never name a title, and never print the TV's address.
- There is no undo. The copies stay in the backups folder, and Vesper's own files hold what it took.

The first look of the day (`DailyKeeper`) then finds where each title from elsewhere is now. A title is
no news on Inicio until it moves from nowhere to a service of theirs.

## Sources

- [C1] cleanyourtv, Google TV Streamer (`kirkwood`, UTTK.260317.003), `README.md` and `debloat.txt`
  (setupwraith's RecoveryActivity, the ~47 s crash, the Cast credentials ritual, audioproxy and
  RescueParty, the Wi-Fi `cname` check, the buttons 190/191/313 and the volume repeat):
  https://github.com/Gathin23/cleanyourtv/tree/main/examples/google-tv-streamer-4k-kirkwood
- [R1] rcland12/debloat-tv (Chromecast with Google TV 4K, Android 14: setupwraith's RecoveryActivity
  "takes Home and swallows the button", Apps & services unavailable, updates re-enabling packages,
  Plex's Watch Next): https://github.com/rcland12/debloat-tv
- [C1] also gives the Cast lines: the receiver's tag `cast_shell`, "Created singleton instance of
  ClientAuthSigner" once the credentials load (about 7 s there), "Retry loading factory credentials" after
  `am force-stop com.google.android.apps.mediashell`, and the provider
  `com.google.android.libraries.tv.setupwraith.libs.castinfo.CastInfoProvider`.
- [D1] dadb, mobile.dev's adb client library (Apache-2.0; 2.0.0 on Maven Central, 22 June 2026: typed failures,
  bounded writes; its only dependencies okio and the Kotlin stdlib): https://github.com/mobile-dev-inc/dadb
- [Y1] YouTube Help, «Añadir un dispositivo para enviar contenido a tu televisión mediante un código de TV» (the
  menus, and "aunque no tengas ambos dispositivos conectados a la misma red Wi-Fi"):
  https://support.google.com/youtube/answer/6035697?hl=es
- [Y2] ytcast's README (the Lounge API, "used by Chrome and the YouTube smartphone app to remotely control the
  YouTube on TV app"; paired by code, the two need not share a network; Chromecasts found by mDNS, not DIAL):
  https://github.com/MarcoLucidi01/ytcast
- [Y3] Open Screen's Cast sender authentication, `cast_auth_util.cc` (the receiver's AuthResponse: its signature and
  its device certificate, checked by the sender):
  https://chromium.googlesource.com/openscreen/+/refs/heads/main/cast/sender/channel/cast_auth_util.cc
- The household TV's sessions of 30 November, 1 and 7 December 2026 (the backups' getprop, `home check`):
  RescueParty's boot count reads 1 on a normal day.
- AOSP `ResolveIntentHelper.chooseBestActivity` (priority before preferred activity) and
  `PackageManagerService.setEnabledSetting` (the shell changes whole packages only).
- The household TV: the backup of 1 December 2026 (`home-activities.txt`, `role-home.txt`) and the
  30 November session log (`companion home1`), kept outside the repo.
- [docs/quiet-launcher.md](../../docs/quiet-launcher.md): what launcherx does on this build.
