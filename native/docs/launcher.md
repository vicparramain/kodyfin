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
| **Ambient mode** | It is `dreamx`, a separate package, so the screensaver keeps working. The star set to Google's Home panel does not | Nothing needed. Vesper's own screensaver since 10 December 2026 (a DreamService): Inicio en reposo, the dim, with when it comes and when the TV turns off in Ajustes › Reposo (spike.md) |
| **Cast** | Cast's receiver reads its device credentials from setupwraith's provider and keeps them in memory only. Without setupwraith, casting fails ("No private key, hence empty signature") after every reboot or receiver restart [C1] | Vesper's Cast keeper does it by itself ([below](#cast-without-google-tv-vespers-keeper)): through its own adb connection, allowed once on the TV (`home selfadb --yes`), it runs the ritual at every boot and whenever its watch sees the receiver restarted or failing. Android forgets the legacy port 5555 at every reboot: Vesper then goes in by wireless debugging (TLS on the device with the same key, turned on again by Vesper when Android left it off, with WRITE_SECURE_SETTINGS granted once by `home pairing --yes`), runs the ritual and sends `tcpip:5555` last, so the computer's port is back too: no computer after a reboot. The ritual: launcherx on first (so a Home press lands on Google TV, never on RecoveryActivity), setupwraith on until `ClientAuthSigner` appears in the log (7–30 s), then both off. Ajustes › Ajustes de Android › Chromecast shows it, with Arreglar ahora, and Vesper's connection with the TV, with Emparejar. `home cast --yes` goes through it; the computer's own ritual is the fallback |
| **audioproxy** | Persistent. Without setupwraith it cannot get the credentials and crash-loops in Settings › Display & Sound, and RescueParty then resets settings and finally offers a factory reset [C1] | Disabled before setupwraith. Cost: Nest speakers as TV sound; the household uses the Sonos on eARC |
| **Wi-Fi** | A saved network created during setup belongs to setupwraith. Disabling it can drop that network, and the TV goes off the network and off adb [C1] | `home apply` refuses while any saved network's creator (`cname`) is setupwraith. Re-join the network in Settings (it becomes `android.uid.system:1000`) or use Ethernet first |
| **System updates** | setupwraith hosts `SystemUpdateService` on this build [C1], so updates may not arrive. On a Chromecast, updates still installed but re-enabled packages [R1] | Update window: `home restore`, update, `home apply` again. Once a start, as Inicio first shows, Vesper checks that launcherx and setupwraith are still off and says so with the computer's command if not (`HomeCheck`, logged as `home: launcher_back` or `setup_back`) |
| **OTA re-enabling** | Updates can re-enable packages [R1]. If setupwraith comes back while launcherx stays off, RecoveryActivity wins Home and crash-loops the system every ~47 s, then RescueParty steps in [C1] | Never enable setupwraith without launcherx: `home restore` and `home cast` enable launcherx first. Vesper's boot check catches the half state. The panic command from the PC is `home restore --yes`, which retries between restarts |
| **Notifications** | Google TV shows notifications in launcherx's panel: none any more | Later: a NotificationListenerService in Vesper, granted from adb |
| **Watch Next and channels** | Apps write them to TvProvider (`com.android.providers.tv`, kept), so Vesper can read them with READ_TV_LISTINGS (the companion does). Plex's Watch Next posters did not load in Projectivy [R1] | Check the Netflix and YouTube rows after apply |
| **Play Store** | Works (its own app). Google TV's Apps tab goes | A Play Store tile |

## The script

`python native/tools/tvspike.py home <action>` follows Kodyfin's `tools/tvnight.py` pattern (its session, journal and adb now `native/tools/tvsession.py`). Each change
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

**After a reboot: wireless debugging** (`apps/AdbRoute.kt`, `AdbTls.kt`, `AdbFinder.kt`, `SecureSettings.kt`,
`PairingReader.kt`). adbd listens on 5555 only because `service.adb.tcp.port=5555` was set at runtime: Android forgets
it at every reboot, and this build refuses `setprop persist.adb.tcp.port` ("Failed to set property"). So after a power
cut or an update neither Vesper nor the computer could reach adbd, and Cast stayed broken. The TV read on 9 December
2026: `adb_enabled` 0 (USB debugging off), `adb_wifi_enabled` 1, `ro.adb.secure` 1.

- **Wireless debugging** (Android 11 and later) is adbd's TLS server on a port it picks at random and announces by
  mDNS (`_adb-tls-connect._tcp`) [W1]. Its switch is Settings.Global `adb_wifi_enabled`, and turning it on starts adbd
  with USB debugging off too. Android turns it off as it boots when no Wi-Fi is connected yet, at once on a network it
  was not told to trust always, and without Wi-Fi (Ethernet alone) [W1][A1]. adbd checks the key a TLS client's
  certificate carries against the keys it trusts, the ones allowed with «Permitir siempre» at the legacy port and the
  ones paired alike [W2], and reads nothing else in the certificate.
- **The way in** (`AdbRoute`, tested in `AdbRouteTest` over a fake TV): the legacy port first, while adbd listens
  there; else wireless debugging: a network within 3 minutes at boot; wireless debugging turned on if Android left it
  off (WRITE_SECURE_SETTINGS, granted once by the computer, `home pairing --yes`), then 4 s for Android's second
  thoughts; its port found on the device (NsdManager, as App Manager and Shizuku do, then, should mDNS find nothing, a
  sweep of the loopback's ephemeral ports that asks each open one adb's CONNECT and takes the one answering STLS, as
  adb-auto-enable does [A1]); TLS with Vesper's one key, wrapped in a self-signed certificate. A key the legacy port
  would have to ask about is never offered there in the background: TLS never asks.
- **The boot's run**, a minute after every boot, Vesper the home or not, once its key is trusted: the way in, the
  look and the ritual (Vesper the home alone; else one harmless read), and last `tcpip:5555`, which restarts adbd
  listening on 5555 again (wireless debugging comes back with it, on a new port) and drops the TLS connection that
  asked. The port listening again within 15 s is checked. Any later run that finds 5555 silent and goes in by TLS
  brings it back the same way: Android also turns wireless debugging off when the Wi-Fi drops or changes access point,
  and with USB debugging off adbd stops with it, 5555 included [W1]. Three failed tries a boot at most. The watch uses
  whichever way answers.
- **The pairing**, needed only when the TV does not trust Vesper's key by TLS (never allowed, forgotten after a week
  unused, or authorisations revoked): ADB's pairing, SPAKE2 over TLS 1.3 with the RFC 5705 exporter, Vesper's key sent
  encrypted [W3]. The household cannot type the code into Vesper: Android's TV settings start pairing as their pairing
  screen shows and stop it as it is left (TvSettings' `PairingCodeFragment`, `onResume` and `onPause`), and hide every
  other app's window over them (`SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS`) [T1]. So Vesper reads the code there
  itself: Emparejar turns on Vesper's pairing reader, an accessibility service of its own apart from the key service
  (which reads no screen), on only while a pairing waits for its code, three minutes at most, hearing Android's
  settings alone; the household opens Depuración inalámbrica › Vincular dispositivo con código de vinculación and stays
  there; Vesper reads the code and the port beside it, pairs, comes back in front and turns its reader off. The
  computer's fallback: `home pairing --yes --code` reads the code Android's settings log as that screen opens (or asks
  for it) and hands it to Vesper, which pairs itself.
- **The library** is [libadb-android](https://github.com/MuntashirAkon/libadb-android) 3.1.1 [L1], App Manager's adb
  library, which pairs and connects to the device it runs on (adb-auto-enable uses it for the same boot on a Chromecast
  with Google TV [A1]): GPL-3.0-or-later OR Apache-2.0 (the app already ships GPL-3.0 code: NewPipe Extractor,
  LibretroDroid); its SPAKE2, spake2-android 2.2.1, LGPL-3.0, BoringSSL's in a 29 KB native library; its HKDF and
  AES-GCM from BouncyCastle 1.81 (MIT). On JitPack alone (its groups named in `settings.gradle.kts`). Chosen over Kadb
  2.1.5 (Apache-2.0, October 2026: younger, used by its author's app, which reaches the platform's hidden Conscrypt
  class through HiddenApiBypass) for its years on phones doing exactly this. Its pairing needs TLS's exporter, which
  only Conscrypt's own class offers: Google's [Conscrypt](https://github.com/google/conscrypt) 2.10.0 [L2]
  (Apache-2.0) ships as a provider of its own for those connections alone, never installed as the app's (the
  platform's Conscrypt would need its hidden class). Its armeabi-v7a library is 1.8 MB; with its classes,
  BouncyCastle's certificate builder (bcpkix 1.81) and libadb-android, the release APK grew by 2.0 MB (20.45 MB
  against 18.46 MB built from main the same evening). Vesper reads libadb-android's streams up to the exit code it
  asks the shell to print (`AdbWire`): its reads can wait for ever when adbd closes a stream first, and a watchdog
  closes a connection that hangs. Its keys are written whole or not at all (a crash of the emulator left one cut
  short, and Vesper makes a new pair when its key cannot be read).
- **The key service**: an update of Vesper drops it from Android's accessibility services (the TV, 9 December 2026).
  At each start while Vesper is the home alone, Vesper puts it back, the others kept, with the permission `home
  pairing` grants (WRITE_SECURE_SETTINGS); `install --yes` puts it back after installing too.
- **On the emulator** (Google TV's Android 14 image, 9 December 2026). Its adbd listens on 5555 whatever happens, so
  the keeper was told to go by wireless debugging alone (`cast route:tls`, a switch for the emulator):
  - after `adb reboot`, wireless debugging was off: Android turned it off as the boot finished, the Wi-Fi not yet up
    («Not connected to any wireless network. Not enabling adbwifi»);
  - Vesper's boot run turned it on, found its port, got in by TLS with the key allowed at the legacy port with
    «Permitir siempre» (no pairing), ran its read and sent `tcpip:5555`: adbd restarted listening on 5555, wireless
    debugging on a new port, 8.6 s from the run's start to «the legacy port back»;
  - on Ethernet alone (the image's default) Android took wireless debugging back within Vesper's 4 s, and Ajustes
    said so (Depuración inalámbrica apagada);
  - a key the device had never allowed was refused by TLS and read as Sin emparejar; the pairing reader paired half a
    second after the pairing screen showed its port, and Vesper got in by TLS with it from then on;
  - WRITE_SECURE_SETTINGS stayed through `pm install -r`;
  - not seen there: the ritual over TLS (no setupwraith or launcherx; it is the same shell as the legacy port's), and
    the key service after an update (no remote). The emulator itself crashed twice as Vesper's screen opened (`-gpu
    swiftshader_indirect`; `-gpu guest` mostly held).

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
- A ritual with no signer, while the receiver neither retried nor turned a phone down, means the receiver had its
  credentials all along (`CastRitual.Outcome.hadThem`). It is no failure, and nothing more runs until the
  receiver's lines say otherwise.
  - On 11 December 2026 every ritual of the day ended so, on a receiver a phone had just cast to (its
    `CastV2.Authenticate` challenge answered, no "No private key" anywhere).
  - Before then each such end counted as a failure: Ajustes said Cast had failed, and the ritual came back at
    every start of Vesper.
  - Seen on the TV the same evening: a ritual from the computer (`home cast --yes`) ended so in 47 s, and the keeper
    said listo with no failure counted.
  - Its word is `had_them`: in the keeper's last run (its status), its counts, and what `home cast --yes` reports.
    Until then they said no_signer, and `home cast` took it for a failure.
- A ritual cut short is put back as Vesper's process starts (`CastKeeper.putBack`, from `VesperApp`), whatever
  starts it, not only once its screen opens.
  - On 11 December 2026 an install's compile stopped Vesper mid-ritual, and its key service started it again with
    the TV asleep.
  - launcherx and setupwraith stayed on, Google TV's launcher the home, until someone opened Vesper.
  - Seen on the TV the same evening, the TV asleep throughout. `tvspike.py install` opens Vesper for 8 s, then stops
    it to compile:
    - Vesper's first start put back the ritual the earlier install had cut (`cast: a ritual cut short: recovered`);
    - the boot's run started another, which the stop cut just as before;
    - Vesper's next start, once compiled, put that one back too;
    - Home went to Vesper again.

**What the household sees.** Ajustes › Ajustes de Android starts with Chromecast while Vesper is the home:

- its state: Listo, Arreglándose…, Necesita tu permiso en la tele, or No se puede: … (la depuración está apagada, lo
  rechazaste en la tele, Cast no respondió, Android dio la alarma, Google TV sigue activo…);
- Arreglar ahora beside it;
- a line under them that says what to do.

The TV's question takes Vesper's window focus while it shows. The focus back with Vesper still not let in reads as a
refusal.

**The log** says states and counts (`cast: boot: fixed in 9 s (1 retries seen)`, `adb: boot: in by tls (wireless
debugging turned on), the legacy port back`), never a key, a code or an address.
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
- Debugging stays on (on the TV wireless debugging, USB debugging off), adb on the home network as today: the TLS
  port and 5555, both for trusted keys alone (5555 asks on the TV about a new one); the pairing port is open only
  while its screen shows a code.
- Wireless debugging needs Wi-Fi: on Ethernet alone Android refuses it, and after a reboot only the computer could
  bring 5555 back (connected by USB, or Wi-Fi again).
- Android trusts a Wi-Fi network for wireless debugging by its access point (BSSID), the ones allowed with «Permitir
  siempre en esta red» [W1]. If the TV comes back on another one (a mesh's other node or band), turning wireless
  debugging on makes the TV ask «¿Permitir la depuración inalámbrica en esta red?», and Android keeps it off until
  someone answers: Vesper stays outside meanwhile (Ajustes: Depuración inalámbrica apagada) and goes in at its next
  look once allowed, or at Arreglar ahora. `home pairing` reads whether the access point the TV is on now is trusted.
- WRITE_SECURE_SETTINGS: Vesper could change any secure setting. It writes `adb_wifi_enabled` and the accessibility
  list, nothing else; `home restore` takes the permission back.
- `tcpip:5555` restarts adbd once a boot (and after a Wi-Fi drop that stopped it): a computer connected by wireless
  debugging at that moment is dropped.
- About 2.0 MB more in the APK, Conscrypt's native library most of it.
- During the ritual (7 to 45 s), Home opens Google TV and the remote's app buttons reach launcherx.
- Whether the receiver tries again soon enough after a boot for the 45 s wait is the TV's to say.

### On the TV, the first time

Done on 9 December 2026, about 00:30: `selfadb` (Vesper's key allowed with «Permitir siempre») and `apply` (Vesper
the home; launcherx, setupwraith and audioproxy off). Cast works because the receiver loaded its credentials before
setupwraith went off, and adbd listens on 5555 only until the next reboot. What is left, with the user at the remote
and nothing playing. Ask before each step.

1. Build (`powershell -ExecutionPolicy Bypass -File native\tools\gradle.ps1 --no-watch-fs assembleRelease`), then
   `python native/tools/tvspike.py install --yes`. If the update drops the key service, install puts it back («El
   servicio de botones del mando se apagó con la actualización: encendido otra vez»).
2. `python native/tools/tvspike.py home pairing`, which reads only: «Conexión con la tele: …; permiso del ordenador:
   no».
3. `home pairing --yes`. It grants WRITE_SECURE_SETTINGS (its undo, `pm revoke`, written first), then Vesper proves
   its way in by wireless debugging alone, the legacy port left as it is. Expected: «Hecho: Vesper entra por la
   depuración inalámbrica con su clave» (the key allowed on 9 December is trusted by TLS too, as on the emulator).
   If it says the TV does not trust the key instead, the user, with the remote: in Vesper, Ajustes › Ajustes de
   Android › Chromecast › Emparejar. The developer options open: Depuración inalámbrica (if off: on, and if Android
   asks, «Permitir siempre en esta red») › «Vincular dispositivo con código de vinculación», and stay on that screen.
   Vesper reads the code, pairs and comes back by itself; tvspike says «Hecho: Vesper está emparejada». Fallback:
   `home pairing --yes --code`, the same screen, the computer reading the code.
   The step also reads the Wi-Fi: «Red Wi-Fi de confianza para la depuración inalámbrica» is what step 5 needs. If it
   says «Ojo: Android no tiene esta red Wi-Fi … como de confianza» instead (it ends with exit 1), the user, before any
   reboot: Opciones para desarrolladores › Depuración inalámbrica, off, on again, and in the question that comes, tick
   «Permitir siempre en esta red» and accept. The computer's adb drops for that moment (`adb connect <TV>:5555`
   again), and `home pairing` again must say «de confianza». «No pude leer…» only means the reading failed: go on.
4. In Vesper, Ajustes › Ajustes de Android: «Conexión con la tele: Emparejado».
5. `adb reboot`. The computer loses adb (nothing listens on 5555). About two minutes later:
   - `adb connect <TV>:5555` gets in again: Vesper brought the port back;
   - `home selfadb` reads «Último: fixed (boot), N s» and, in its counts, «puerto 5555 devuelto 1» («encendida por
     Vesper 1» too if Android had turned wireless debugging off at boot);
   - Ajustes › Ajustes de Android › Chromecast says Listo;
   - the phone casts again. This proves Cast survives a reboot without Google TV or the computer.
6. A receiver restart: `adb shell am force-stop com.google.android.apps.mediashell`, Vesper in front, nobody touching
   the remote. Within about five minutes `home selfadb` reads «Último: fixed (watch)», and the phone casts. Arreglar
   ahora does it at once.
7. A second reboot, and the same as step 5. Only then does Google TV stay off for good.

If 5555 is not back five minutes after a reboot: Ajustes › Ajustes de Android › Chromecast says why (the connection's
line, and Arreglar ahora tries again). With the remote, Opciones para desarrolladores › Depuración inalámbrica shows
its address and port: the computer connects there (`adb connect <address>:<port>`; its key, allowed at 5555, is
trusted there too, else `adb pair` with the code of «Vincular dispositivo con código de vinculación»), then `adb
tcpip 5555` and `home cast --yes`.

**The way back**: `home restore --yes`. It turns on launcherx first, then setupwraith and audioproxy, and puts back
the HOME role, the accessibility setting and the alias; it takes WRITE_SECURE_SETTINGS back, and turns wireless
debugging off again only if `home pairing` found it off (on the TV it was on). Vesper's adb key is forgotten: the
keeper can no longer get in by either way. Android drops the key after a week unused; if Vesper paired by wireless
debugging, the TV lists it as «vesper@tv» under Depuración inalámbrica › Dispositivos vinculados, where «Olvidar»
removes it at once. Without the tool: `TV=<address> sh restore-home.sh` in the session folder.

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

Kodyfin's `tools/vesper_import.py` did it, on 8 December 2026, in two steps (the tool left the repo with Kodi):

1. **Without `--yes`, read only.** adb copies the six files into
   `%LOCALAPPDATA%\kodyfin-tv-backups\<date>_<time>_mylist` and the tool prints what each holds,
   counted by Kodyfin's own readers. adb reading files does not show on the TV.
2. **With `--yes`, after `tvspike.py install --yes`.** It copies them again and writes each into
   Vesper through the dev provider, the file on adb's stdin
   (`content write --uri content://com.vesper.tv.dev/import/<name>`). Then it reads back Vesper's
   counts (`content call --method imports`) and says, for each file, taken, unchanged or refused.

The rules (`services/KodyfinImport.kt`, tested in `KodyfinImportTest`):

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
- [W1] AOSP `AdbService` and `AdbDebuggingManager` (Android 11 to 14): wireless debugging's switch
  (`adb_wifi_enabled`, kept in `persist.adb.tls_server.enable`; either switch starts adbd, and adbd stops when both
  are off), turned off when there is no Wi-Fi, when the Wi-Fi drops or changes access point, and on an access point
  not trusted (a BSSID «Permitir siempre en esta red» put in adbd's keystore, which `dumpsys adb` prints), the connect
  port announced as `_adb-tls-connect._tcp`, the pairing port as `_adb-tls-pairing._tcp`.
- [W2] AOSP adbd, `daemon/auth.cpp` (`adbd_tls_verify_cert`): a TLS client is let in when its certificate's key is one
  of the keys in `adb_keys`, where «Permitir siempre» and a pairing both put a key.
- [W3] AOSP `pairing_connection.cpp`: the pairing, SPAKE2 with the code and 64 bytes of TLS's exporter
  ("adb-label\0"), then each side's key sent encrypted with AES-128-GCM under HKDF.
- [T1] AOSP TvSettings, `system/development/WirelessDebuggingFragment.java` (`PairingCodeFragment`: pairing enabled in
  `onResume`, disabled in `onPause`) and `TvSettingsActivity.java` (`SYSTEM_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS`):
  https://android.googlesource.com/platform/packages/apps/TvSettings/
- [L1] libadb-android, Muntashir Al-Islam (App Manager): 3.1.1 on JitPack, GPL-3.0-or-later OR Apache-2.0, its
  dependencies spake2-android 2.2.1 (LGPL-3.0) and bcprov-jdk15to18 1.81:
  https://github.com/MuntashirAkon/libadb-android
- [L2] Conscrypt, Google's TLS provider (Apache-2.0), 2.10.0, the latest on Maven Central (its index updated 23
  November 2026): https://github.com/google/conscrypt
- [A1] adb-auto-enable (libadb-android at boot on a Chromecast with Google TV on Android 14: `adb_wifi_enabled` with
  WRITE_SECURE_SETTINGS, mDNS or a port sweep, then `tcpip`; «Permitir siempre en esta red» needed, Wi-Fi needed):
  https://github.com/mouldybread/adb-auto-enable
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
- Kodyfin's docs/quiet-launcher.md (git history and the archive, `kodyfin-kodi-parts-20261211.zip`): what launcherx does on this build.
