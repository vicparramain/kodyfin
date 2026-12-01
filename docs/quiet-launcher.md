# Quiet launcher: Google TV's home kept, turned down

Kodyfin is the home the household sees. Google TV's own launcher, `com.google.android.apps.tv.launcherx`
(launcherx), stays enabled underneath it. This page covers the Google TV Streamer (`kirkwood`, Android 14,
Google TV, build UTTK.260317.003). It says what can be turned down without losing what launcherx still does
for us, what each change saves and risks, and how `python tools/tvnight.py quiet` applies, checks, measures and
undoes it. The steps the user does by hand are in Spanish in [checklist-quiet-es.md](checklist-quiet-es.md).

Short answer to "can Google's launcher be completely empty?": not empty, because it still has to be there for
the remote's buttons, the quick-settings dashboard and Accounts. It can show only apps (Apps only mode, by
hand), stop its screensaver (adb), have its background work limited (adb, optional) and lose a few packages
around it (adb). RAM is not what we gain: the Streamer had 1.2 GB free. We gain less to show, fewer network
fetches and wake-ups, and a lighter home at each Home press.

## What launcherx still does, and why it stays

- **It is Home.** Kodyfin takes the home through the companion's accessibility redirect
  (kodyfin-launcher, `home/RedirectService.kt` and `home/Rules.kt`). Every Home press still starts launcherx's
  `HomeActivity`. The companion sees its window, raises Kodi under a cover and sends Inicio. So whatever
  launcherx loads for its home comes up, hidden, at every press: a lighter home makes the hand-over lighter.
- **Google TV takes no other Home while launcherx is enabled.** On this build `cmd package set-home-activity`
  answers Success and changes nothing, and the HOME role holder is ignored. With launcherx disabled,
  setupwraith's `RecoveryActivity` takes HOME, and on a Streamer it crash-looped `system_server` [C1].
- **The remote's app buttons.** The Streamer remote's key layout maps YouTube to BUTTON_3 (190), Netflix to
  BUTTON_4 (191) and the star to MACRO_1 (313) [C1]. Android sends a global key as a broadcast to the component
  that the device's `global_keys.xml` names [A7]. On this build that component is in launcherx: the backup lists
  its `GLOBAL_BUTTON` and `com.google.global_button.ACTION_LAUNCH_APP` receivers. All three buttons go silent
  without launcherx [C1].
- **The dashboard.** Holding Home opens the panel behind `android.app.action.TOGGLE_NOTIFICATION_HANDLER_PANEL`,
  and only launcherx's `DashboardHandler` answers it [C2] (the backup's `dashboard-activities.txt`).
- **Accounts and profiles.** Settings' Accounts & Profiles pages, Apps only mode included, are launcherx's
  slices [C3]. The backup shows `LauncherXSliceProvider` and `AccountModeContentProvider`.
- **Voice results.** The Assistant shows search results in launcherx's home (a VIEW of tv.google.com), which
  the companion lets through (`Rules.kt`).

What else must keep working, and the packages that do it. None of them is ever disabled: `tvnight.py`'s
`NEVER` list refuses them.

| Need | Packages |
|---|---|
| Cast, its device credentials, system updates | `com.google.android.apps.mediashell`; `com.google.android.tungsten.setupwraith`, which hosts `CastInfoProvider` and `SystemUpdateService` [C1] |
| The Assistant | `com.google.android.katniss` (`voice_interaction_service`) |
| Android's speech recogniser, which Buscar's microphone uses | `com.google.android.tts`: Google's speech services, `GoogleTTSRecognitionService` (`voice_recognition_service`) |
| Play Store, Google's services | `com.android.vending`, `com.google.android.gms`, `com.google.android.gsf` |
| The remote: phone remote, firmware, infrared codes for the TV | `com.google.android.tv.remote.service`, `com.google.android.tv.dfuservice`, `com.google.android.tv.axel` (Android TV Infrared Service [P1]) |
| Watch Next and channels, which the companion reads with READ_TV_LISTINGS [C4] | `com.android.providers.tv`, and each app's own publisher; YouTube's `com.google.android.youtube.tv.recommendations` process feeds the YouTube row |
| Android's Settings | `com.android.tv.settings` |

## What the Streamer runs now

From the backup of 30 November 2026 (`tvnight.py backup`, kept outside the repo):

- **Memory:** 3.96 GB in all, 1.24 GB free (0.65 GB of it cached processes).
- **launcherx:** 151 MB PSS in its main process (OOM group Home) and 40 MB in `:coreservices` (group Visible).
  It is the sixth-largest process, after Kodi, YouTube, Netflix, Play services and the system. Android keeps
  the home process on purpose: "a process holding the home application -- we want to try avoiding killing
  it" (`HOME_APP_ADJ`) [A11]. That stays true whatever we do short of replacing launcherx as Home.
- **dreamx (Ambient mode):** 0.2 MB, an empty cached process, while no screensaver shows. On a Chromecast
  with Google TV, cleanyourtv measured its two processes, `dreamx` and `dreamx:smarthome`, at 63 and 75 MB
  while it runs [C2].
- **The Assistant:** 64 + 36 MB (`katniss:interactor`, `:search`). Google's speech services 59 MB (group
  Visible: bound as the speech recogniser).
- **Screensaver:** `screensaver_enabled=1`, `screensaver_components=com.google.android.apps.tv.dreamx/.service.Backdrop`.
- **Already disabled:**
  - batch A: feedback, feedback consent, remote usage logging, both ad services, federated compute,
    on-device personalisation;
  - batch B: Play Games, Google TV (films), TalkBack;
  - at the factory: `tvrecommendations` and `cast2class`, which the shell cannot change [C1].
- **launcherx's code** is compiled `speed-profile` by the background dexopt (the backup's `launcherx.txt`).

## 1. Apps only mode

**Where.** Settings > Accounts & Profiles > your profile > Apps only mode > Turn on [G2]. Older menus say
Accounts & Sign In [G1]. In Spanish: Ajustes > Cuentas e inicio de sesión > tu perfil > Modo Solo aplicaciones >
Activar [G1, hl=es]. From Kodyfin it is under Ajustes > Ajustes de Android.

It is set per profile: a TV with several Google TV profiles needs it in each.

**What it turns off** [G1]:
- personalised recommendations on the home, which becomes a list of the installed apps (the For you rows go);
- Search and the Google Assistant;
- liking and disliking, adding to the Watchlist and marking as watched. The Library leaves the home; purchases
  stay in the YouTube app.

**What it keeps** [G1]:
- "sponsored content and teasers for popular movies and shows" on that home;
- if Web & App Activity is on, Google keeps improving recommendations, and apps (YouTube and others) keep their
  own;
- privacy settings such as location, which do not change;
- casting, which still works [C3].

Google's page says nothing about the remote's buttons, the dashboard, Ambient mode or Watch Next. Those are
other parts of launcherx and Android: `quiet verify --launch` checks them afterwards.

**By adb: no.**
- No settings key holds it: the backup's global, secure and system lists have none.
- No command is documented.
- The switch lives in launcherx's own account-mode storage [C3], which the shell cannot write.

So it is a checklist step for the user, and `tvnight.py quiet plan` and `quiet apply --with apps-only` print it.

**The cost: the remote's microphone.** With no Search and no Assistant, the remote's microphone button stops
searching across apps. Whether the household uses it decides this step.

**Buscar's microphone should keep working, but test it.** Buscar uses Android's speech recogniser. On this
Streamer that is Google's speech services (`voice_recognition_service` is
`com.google.android.tts/…GoogleTTSRecognitionService` in the backup), not the Assistant. Google says nothing of
that recogniser in Apps only mode. Test Buscar's microphone right after turning the mode on, and turn the mode
off again if it fails. `quiet verify` reads both services.

**What it saves.** Less to load at every Home press: no hero, rows or posters, only apps and teasers. Fewer
recommendation fetches. Measure it: `quiet measure` (launcherx's PSS) and `measure home` (Home to Inicio).

## 2. The launcher's own settings

- **Autoplay trailers.** Third-party guides put an "Autoplay trailers" switch on the profile page (Settings >
  Accounts & Sign In > your profile) [T1][T2]. Google's help does not document it, and the label moves between
  versions. Turn it off where it shows: launcherx's home then starts no trailer at a Home press.
- **Ambient mode.** Settings > System > Ambient mode > Settings > Source chooses Google Photos, Art gallery or
  Custom AI Art. On-screen info sets the time, the weather, the photo's attribution and the device's info [G3].
  In Spanish: Ajustes > Sistema > Modo Ambiente.
- **The screensaver itself, and turning it off.**
  - Google TV's Settings have no "Turn screen off" choice. AOSP TvSettings' Google TV layout
    (`daydream_x.xml`) keeps only "Start now" and the Ambient slice, not the list where AOSP's own "Turn screen
    off" sits [A1].
  - That choice only calls `setActiveDream(null)` and `setEnabled(false)` [A1]. That is `screensaver_enabled`
    at 0, which adb can write.
  - AOSP's own description: "Screen saver begins after this period of inactivity. If no screen saver is
    selected, the display turns off" [A1].
  - With screensavers off, `PowerManagerService` sends the box to sleep at the screensaver's timeout [A2]: it
    cannot dream (`canDreamLocked` is false), so at bed time it dozes and, with no doze dream to show, sleeps.
  - On this TV that timeout is 15 minutes (the `settings` step), and on sleep CEC sends the Frame to Art Mode.
  - Kodyfin's own screensaver is Kodi's. Kodi keeps the screen on while it is set, until it gives way after an
    hour. Then the Streamer sleeps 15 minutes later, where it used to show Ambient mode for 15 minutes and sleep
    at 30.
  - In other apps (Netflix's menus, say), 15 minutes without a key now means sleep instead of Ambient mode.
- **For you and Discover.** In Apps only mode the For you tab is gone. Without it:
  - the profile's Your services and Content preferences pages (third-party paths [T1]);
  - hiding a featured banner (hold Select > Hide), and reporting a title [G1].
  - Web & App Activity (g.co/myactivity) is account-wide: it changes the phone's Google too, so it is no part
    of this plan.
- **While in Settings** (by hand) [C3]:
  - Privacy > Ads: delete the advertising ID, or opt out of ads personalisation;
  - Privacy > Usage & diagnostics: off.

## 3. Background limits through adb, on a Home app

| Command | What it does on Android 14 | On launcherx | In `quiet` |
|---|---|---|---|
| `am set-standby-bucket <pkg> restricted` | Limits jobs and alarms by how recently the app was used | Lifted at the next Home press: launcherx's home comes to the front at every press | Not used |
| `cmd appops set <pkg> RUN_ANY_IN_BACKGROUND ignore` | No jobs or alarms while the app's UID is not active, unless the app is exempt from power saving | Acts, if launcherx is not exempt; the buttons are rechecked after | `--with background`, optional |
| `cmd appops set <pkg> RUN_IN_BACKGROUND ignore` | Background checks for apps made for Android 7.1 or older | No effect: launcherx targets a newer Android | Not used |
| `cmd netpolicy add restrict-background-blacklist <uid>` | Blocks background data on metered networks | No effect: home Wi-Fi and Ethernet are unmetered | Not used |
| `cmd package compile -m speed` or `--reset` | Compiles more, or resets to the state after install | launcherx is already `speed-profile`; `--reset` would make each Home press slower | Not used |

- **Standby buckets.**
  - A forced RESTRICTED bucket is lifted by "user usage", and an activity coming to the foreground is user
    usage (`AppStandbyController`: "If the current bucket is RESTRICTED, only user force or usage should bring
    it out") [A3].
  - Some apps never leave EXEMPTED: the power-save allowlist, the system-exemption app op, the
    device-provisioning package [A3].
  - `quiet` only reads the bucket (`am get-standby-bucket`).
- **RUN_ANY_IN_BACKGROUND** (Settings' "background restriction"):
  - While the app's UID is not active, its jobs and alarms do not run (`AppStateTrackerImpl.areJobsRestricted`
    and `areAlarmsRestricted`) [A4].
  - Apps on the power-save exemption list are not limited (`cmd deviceidle whitelist`) [A4].
  - This holds while the DeviceConfig flag `activity_manager/bg_auto_restricted_bucket_on_bg_restricted` is
    false, its default. When it is true, the restriction becomes the RESTRICTED bucket, which every Home press
    lifts [A4][A5].
  - The remote's buttons still reach launcherx: a global key is an explicit broadcast [A7], and what this limits
    is jobs and alarms [A4].
  - What it may save: launcherx's periodic work (recommendation and account syncs, configuration fetches) while
    Kodyfin is in front.
  - What it may break: anything launcherx does through a job or an alarm while hidden. Google does not document
    what launcherx schedules, so a button handled through a job, the dashboard's data or a profile sync could
    stop.
  - Hence `quiet plan` says first whether the limit would act at all (exemption, flag), `quiet verify --launch`
    presses the buttons afterwards, and `quiet restore --with background` undoes it at once.
- **RUN_IN_BACKGROUND** only governs apps that target Android 7.1 or older: "Apps that target O+ are always
  subject to background check" (`ActivityManagerService.appRestrictedInBackgroundLOSP`) [A6].
- **Background data:** `POLICY_REJECT_METERED_BACKGROUND` is "Reject network usage on metered networks when
  application in background" [A8]. Nothing on the TV's network is metered.
- **Compilation:**
  - `speed-profile` AOT-compiles the methods in the app's profile and optimises the classes it loads [A9].
  - `--reset` puts the app back "as if the package is newly installed" [A10]. Each Home press would then run
    interpreted and JIT code: slower, not quieter.
  - `speed` compiles every method: more storage and memory for little gain.

None of these frees launcherx's main process. It stays resident in the Home OOM group, as Android keeps the
Home app's process; only replacing launcherx as Home would free it, at the price of the buttons, the dashboard
and Accounts.

## 4. Further packages

Each is disabled with `pm disable-user --user 0`, never uninstalled, and comes back with `pm enable`.

| Package | What it is | Benefit | Risk | Check | In `quiet` |
|---|---|---|---|---|---|
| `com.google.android.syncadapters.calendar` | Google Calendar's sync adapter (`/product/app`). It syncs the account's calendar into the TV's CalendarProvider, which nothing on the TV shows | No calendar syncs; the provider's process (running in the backup) is not started for them | The Assistant cannot read the calendar | `pm list packages -d`; an Assistant question, if anyone asks it any | `extra`, default |
| `com.android.dynsystem` | Dynamic System Updates: trying a system image without touching the installed one, a developer feature [A12]. Its process was running | One process less | None in normal use | `pm list packages -d` | `extra`, default |
| `com.google.android.apps.tv.dreamx` | Ambient mode | With the screensaver off it shows nothing already; disabled, it does no background work either (photos, AI art, weather) | Settings > System > Ambient mode stops opening. The star button, if set to Google's Home panel: dreamx carries a `:smarthome` process [C2], and launcherx opens the Home panel with the star [C1] | The star button, Settings > System | `--extra dreamx`, only with the screensaver off |

Left alone, and why:

- `com.google.android.backdrop` (BackdropStub) and `com.google.android.tvlauncher` (TVLauncherStub) are stubs:
  disabling them saves nothing.
- `com.google.android.tvrecommendations` and `com.google.android.apps.education.cast2class` ship disabled, and
  the shell cannot change them [C1].
- Four more ran in the backup, small. What they do on Google TV is undocumented, so the risk is not worth a few
  MB:
  - `com.android.settings.intelligence` (Settings' search and suggestions);
  - `com.google.android.partnersetup` (partner configuration);
  - `com.android.managedprovisioning` (profiles);
  - `com.google.android.devicelockcontroller` (a Mainline module).
- `com.google.android.youtube.tvmusic` is the household's app, not the launcher's.
- The packages in the table of section "What launcherx still does", and the core of Android: never.

## 5. How to measure

`python tools/tvnight.py quiet measure --label before` reads, and changes nothing:

- launcherx's and dreamx's PSS (`dumpsys meminfo --package`);
- each process's CPU time (`/proc/<pid>/stat`: utime and stime, at 100 ticks a second);
- alarm wake-ups and alarms since boot (`dumpsys alarm`, Alarm Stats);
- jobs registered, and jobs started in the last hour (`dumpsys jobscheduler <package>`);
- the 24-hour average PSS and running share (`dumpsys procstats --hours 24 <package>`);
- `dumpsys batterystats <package>`, kept for reference only: on a box that never runs on battery its per-app
  totals may say little;
- the quiet state.

Each snapshot keeps its raw dumps and a `summary.json` under `quiet/measure-*` in the session folder (they can
hold account names, so they stay there).

Rates need two snapshots of the same side, an hour or more apart, in the same boot: before, before (an hour
later), the changes, after, after (an hour later). A session folder is reused for 18 hours: measures taken the
next day add `--session <that folder's name>` to stay beside the first ones. `quiet report` prints:
- every snapshot;
- the rates between consecutive snapshots: CPU as % of one core, per process that kept its pid; wake-ups and
  alarms per hour;
- before against after for launcherx: PSS, CPU, wake-ups.

Also:
- `python tools/tvnight.py measure home --label quiet-before` and `--label quiet-after`: Home to Inicio, with
  launcherx's moment in front;
- `python tools/tvnight.py backup --label quiet-after`, then
  `python tools/tvnight.py backup diff backup-quiet-before backup-quiet-after`: packages, settings and the app op;
- `python tools/tvnight.py companion sync --yes`: Watch Next and channels still arrive (counts only).

By hand, for a closer look:
```sh
adb -s $TV shell dumpsys meminfo --package com.google.android.apps.tv.launcherx
adb -s $TV shell dumpsys procstats --hours 24 com.google.android.apps.tv.launcherx
adb -s $TV shell dumpsys jobscheduler com.google.android.apps.tv.launcherx
adb -s $TV shell "dumpsys alarm | grep -A4 'launcherx +'"
adb -s $TV shell am get-standby-bucket com.google.android.apps.tv.launcherx
adb -s $TV shell "cmd deviceidle whitelist | grep launcherx"
```

## 6. The TV session

Ask first: the household uses the TV. Kodyfin should be in front with nothing playing. Every change writes its
undo first (`journal.jsonl`, `restore-quiet.sh`); nothing changes without `--yes`.

```sh
python tools/tvnight.py backup --label quiet-before        # read only, now with quiet.txt
python tools/tvnight.py quiet plan                         # from that backup: what each group would do
python tools/tvnight.py quiet measure --label before       # read only; again an hour later if there is time
python tools/tvnight.py measure home --label quiet-before  # the user presses Home once
python tools/tvnight.py quiet verify --launch --yes        # the baseline: each button, then Home
# The user, by hand (checklist-quiet-es.md): Apps only mode, autoplay trailers off, Ads, Usage & diagnostics;
# then Buscar's microphone and the remote's.
python tools/tvnight.py quiet apply --yes --with screensaver --with extra
python tools/tvnight.py quiet verify --launch --yes        # buttons, dashboard, Play Store, Settings, Home
python tools/tvnight.py companion sync --yes               # Watch Next and channels still come
python tools/tvnight.py measure home --label quiet-after
python tools/tvnight.py quiet measure --label after        # again an hour later (a day later: --session <folder>)
python tools/tvnight.py quiet report
python tools/tvnight.py backup --label quiet-after
python tools/tvnight.py backup diff backup-quiet-before backup-quiet-after
```

The background limit only if `quiet plan` says it would act and the user accepts the risk:

```sh
python tools/tvnight.py quiet apply --yes --with background
python tools/tvnight.py quiet verify --launch --yes
```

Ambient mode's package too, once the screensaver is off: `quiet apply --yes --with extra --extra dreamx`.

Undo:
- everything: `python tools/tvnight.py quiet restore --yes`;
- one group: `quiet restore --yes --with screensaver`, `--with background` or `--with extra`;
- without the tool: `TV=<TV_ADB_ADDRESS> sh restore-quiet.sh` in the session folder;
- Apps only mode: by hand, on the same page.

## Expected savings and risks

| Change | Saves | Costs or risks | Undo |
|---|---|---|---|
| Apps only mode | launcherx's recommendation rows, posters and fetches; a lighter home at each Home press | No Search or Assistant: the remote's microphone stops searching. Buscar's microphone uses another service: test it | By hand |
| Autoplay trailers off | No trailer started by launcherx's home | None | By hand |
| Screensaver off | Ambient mode never runs (its photos, AI art and weather fetches; on a Chromecast two processes of 63 and 75 MB while it shows [C2]), and 15 minutes of screen per idle spell | The Streamer sleeps at 15 minutes idle in other apps (the Frame to Art Mode), and 15 minutes after Kodyfin's screensaver gives way | `quiet restore --with screensaver` |
| Background limit | launcherx's jobs and alarms while hidden: measure first, it may be none | Undocumented launcherx work while hidden; buttons rechecked | `quiet restore --with background` |
| Calendar sync, DSU | A sync adapter and a running process | The Assistant's calendar answers | `quiet restore --with extra` |
| dreamx | Ambient mode's package itself | Its settings page; the star, if set to Google's Home panel | `quiet restore --with extra` |

## Sources

- [G1] Google TV Help, "Hide personalized recommendations on Google TV":
  https://support.google.com/googletv/answer/10070784 (and `?hl=es`).
- [G2] Google TV Help, "How Google TV & Android TV work", section "Hide personalized recommendations on Google TV":
  https://support.google.com/googletv/answer/10267283
- [G3] Google TV Help, "Change the screensaver on Google TV": https://support.google.com/googletv/answer/10070821
  (and `?hl=es`).
- [A1] AOSP TvSettings, android14-release: `Settings/src/com/android/tv/settings/device/display/daydream/DaydreamFragment.java`,
  `Settings/res/xml/daydream_x.xml`, `Settings/res/values/strings.xml` (`device_daydreams_none`,
  `device_daydreams_sleep_description`) and `values-es/strings.xml`:
  https://android.googlesource.com/platform/packages/apps/TvSettings/+/refs/heads/android14-release/Settings/
- [A2] AOSP `PowerManagerService.java` (`canDreamLocked`, `handleSandman`, `isItBedTimeYetLocked`), android14-release:
  https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/services/core/java/com/android/server/power/PowerManagerService.java
- [A3] AOSP `AppStandbyController.java` (`getAppMinBucket`, `isUserUsage`, the RESTRICTED bucket):
  https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/apex/jobscheduler/service/java/com/android/server/usage/AppStandbyController.java
- [A4] AOSP `AppStateTrackerImpl.java` (`OP_RUN_ANY_IN_BACKGROUND`, `areJobsRestricted`, `areAlarmsRestricted`):
  https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/apex/jobscheduler/service/java/com/android/server/AppStateTrackerImpl.java
- [A5] AOSP `AppRestrictionController.java` (`bg_auto_restricted_bucket_on_bg_restricted`, default false):
  https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/services/core/java/com/android/server/am/AppRestrictionController.java
- [A6] AOSP `ActivityManagerService.java` (`appRestrictedInBackgroundLOSP`):
  https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/services/core/java/com/android/server/am/ActivityManagerService.java
- [A7] AOSP `GlobalKeyManager.java` (`handleGlobalKey`):
  https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/services/core/java/com/android/server/policy/GlobalKeyManager.java
- [A8] AOSP `NetworkPolicyManager.java` (`POLICY_REJECT_METERED_BACKGROUND`) and `NetworkPolicyManagerShellCommand.java`:
  https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/core/java/android/net/NetworkPolicyManager.java
- [A9] Android source, "Configure ART" (compiler filters): https://source.android.com/docs/core/runtime/configure
- [A10] AOSP ART service `ArtShellCommand.java` (`pm compile --reset`):
  https://android.googlesource.com/platform/art/+/refs/heads/android14-release/libartservice/service/java/com/android/server/art/ArtShellCommand.java
- [A11] AOSP `ProcessList.java` (`HOME_APP_ADJ`):
  https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/services/core/java/com/android/server/am/ProcessList.java
- [A12] Android source, "Dynamic System Updates": https://source.android.com/docs/core/ota/dynamic-system-updates
- [C1] cleanyourtv, Google TV Streamer (kirkwood, UTTK.260317.003) notes and lists:
  https://github.com/Gathin23/cleanyourtv/tree/main/examples/google-tv-streamer-4k-kirkwood (`README.md`,
  `debloat.txt`, `debloat-keep-cast.txt`).
- [C2] cleanyourtv, Chromecast with Google TV 4K notes and lists:
  https://github.com/Gathin23/cleanyourtv/tree/main/examples/google-chromecast-gtv-4k
- [C3] cleanyourtv, FAQ ("Are there switches in the TV's own Settings worth flipping too?"):
  https://github.com/Gathin23/cleanyourtv/blob/main/docs/faq.md
- [C4] cleanyourtv, "Reading Continue watching": https://github.com/Gathin23/cleanyourtv/blob/main/docs/watch-next.md
- [P1] APKMirror, Android TV Infrared Service (`com.google.android.tv.axel`):
  https://www.apkmirror.com/apk/google-inc/android-tv-infrared-service-android-tv/
- [T1] Tom's Guide, "Here's the first thing every Chromecast with Google TV owner should do":
  https://www.tomsguide.com/opinion/heres-the-first-thing-every-chromecast-with-google-tv-owner-should-do
- [T2] Digital Trends, Google TV tips and tricks: https://www.digitaltrends.com/home-theater/google-tv-tips-and-tricks/
- The household TV's backup of 30 November 2026 (`tools/tvnight.py backup`), kept outside the repo: memory,
  packages, settings, the launcherx dump.
