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
| **Cast** | setupwraith holds Cast's device credentials, in memory only. Without it, casting fails ("No private key, hence empty signature") after every reboot or receiver restart [C1] | `home cast --yes`: launcherx back on first (so a Home press lands on Google TV, never on RecoveryActivity), setupwraith on until `ClientAuthSigner` appears in the log (7–30 s), then both off. Only adb can do it: the PC, or later a self-adb helper (Shizuku-style), the user's call |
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
  who takes `GLOBAL_BUTTON` and the dashboard, and the accessibility services.
- **`home plan`**: the steps below and the check.
- **`home keys --yes`**: Vesper's KeyService on, with launcherx still enabled. The user presses
  YouTube, Netflix and the star, and holds volume up for 5 s. The log shows each key taken. This is
  the button risk measured before anything irreversible-looking.
- **`home apply --yes --replace-google-tv`**:
  1. Prechecks: Vesper installed, nothing playing, no saved network owned by setupwraith, RescueParty
     at 0, launcherx and setupwraith currently enabled.
  2. Then, in order:
     1. Vesper's HOME alias on (the app enables its own component).
     2. The companion's redirect off, if it is on.
     3. `cmd package set-home-activity com.vesper.tv/.HomeAlias`.
     4. `pm disable-user` audioproxy.
     5. `pm disable-user` setupwraith.
     6. `pm disable-user` launcherx, with Vesper brought to the front first, so no home transition
        happens on screen.
  3. RescueParty is checked after each package; a move undoes everything at once.
  4. Then set-home-activity again, the resolved HOME, a Home intent, the front activity, and the
     network.
- **`home cast --yes`**: the Cast ritual above.
- **`home restore --yes`**: launcherx first (priority 2 wins Home again), then setupwraith, audioproxy,
  the old HOME activity, the accessibility setting and the alias. Without the tool: `TV=<address> sh
  restore-home.sh` in the session folder.

Every step's dry run was checked against a fake adb on the PC. The real order is the one printed by
`home plan`.

## Recommendation

It is feasible, with real costs:

- Cast after reboots: a ritual only adb can do.
- Updates: by hand.
- The three app buttons: depend on key filtering.
- Accounts: need a restore window.

If the household accepts those, the order is:

0. Before Kodi stops being used, bring Kodyfin's Mi lista into Vesper ([below](#before-kodi-goes-kodyfins-mi-lista)).
1. `home keys` with launcherx on: if held volume and arrows still repeat normally, the button risk is
   gone.
2. Re-join the Wi-Fi in Settings, or plug in Ethernet.
3. `home apply`, then a reboot, then `home cast`, on an evening with the user at the TV.
4. Live with it for a few days. `home restore` stays one command away.

Vesper itself needed:

- a quick panel: Ajustes › Ajustes de Android (built);
- the check at every start for re-enabled packages: Inicio's notice (built);
- the button handling: `KeyService` (built; `home keys` measures its risk);
- Buscar's own voice: its mic key asks the system's recogniser (`RecognizerIntent`), to be checked without launcherx.

If Cast or updates matter more than the flash, the redirect is the alternative. It costs the flash,
and the user has turned it down.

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
- AOSP `ResolveIntentHelper.chooseBestActivity` (priority before preferred activity) and
  `PackageManagerService.setEnabledSetting` (the shell changes whole packages only).
- The household TV: the backup of 1 December 2026 (`home-activities.txt`, `role-home.txt`) and the
  30 November session log (`companion home1`), kept outside the repo.
- [docs/quiet-launcher.md](../../docs/quiet-launcher.md): what launcherx does on this build.
