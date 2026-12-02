"""Juegos' intake, the service's side (kodyfin.games decides what a file is and where it goes).

What arrives in Juegos' top level, in its folders that are no system's, or among Download's files (Send
Files to TV's folder) is sorted into its system's folder with a rename, never a copy; a .cue moves with
its tracks, a "(Disc N)" set gets its .m3u; what is not recognised stays where it is (said once for
Juegos, never for Download), and so does a BIOS (noted in the log). Then the index the plugin lists
(games.json in the service's profile) is made again, Juegos refreshes if it is on show, and a toast
says what came, in the skin's look.

A pass: one at a time in a thread of its own, a pause before each step (gap), never while a game or a
video plays nor while the device sleeps. At start (after START), then every EVERY seconds once nobody has
pressed a key for quiet_for seconds; at once when asked: NotifyAll(service.kodyfin,games.scan), which
Juegos sends as it opens and the TV's page (Enviar juegos) after each file it receives. A file moves
only once it has held still STABLE seconds (Send Files to TV writes a big .bin slowly), so a pass that
leaves one waiting looks again AGAIN seconds later; a file the TV's page finished (it writes <name>.part
and renames it whole: seen here as a .part, or named in the notification's data) needs no wait.

A system with games and no core (a new device: the TV has all 38) gets it from Kodi's repository while
Juegos is on show and nothing plays, a toast first so Kodi's question is no surprise, answered Yes.

A Nintendo 64 game started on the recompiler (kodyfin.games.core_options) is noted by the plugin until it
ends (START_MARK); a note left as the service starts means Kodi went down with that game, which then plays
on the interpreter (UNSAFE), and the household is told once.

Names (kodyfin.gamedats): each listed game's CRC (a zip's from its directory, any other file hashed a band
at a time and kept by its path, size and time) looked up in libretro's database, whose dats of the systems
Juegos holds come from GitHub once (a week later at the soonest, while a game is still unknown), so a file
the household renamed still shows its official name and finds its pictures. Under the same rules as the
pictures, and before them: a pause before each request and between CPU steps, stopped by a key, a game,
a video or a file arriving; the index is made again once every name is in.

Pictures (kodyfin.gamecovers): each listed game's box, shot and title screen from libretro's thumbnails,
under the background rules: only once nobody has pressed a key for quiet_for seconds and nothing plays,
one game at a time, a pause before every request and between every band of a picture's rows, stopped by
a key, a game or a video; GitHub out of reach or refusing waits COVERS_BACKOFF (or until its limit
lifts). Only the games in Juegos, never in bulk; a game with no picture is looked for again after
kodyfin.gamecovers.RETRY_DAYS. Once a batch is in, Juegos refreshes if it is on show and idle.

A game ending refreshes Juegos when it is the page on show, so Seguir jugando has it first, with the
picture of where it was left. And the pads connected (kodyfin.pads, Linux's list of input devices,
lock-free; Kodi tells nothing of them) go to Home's kodyfin.pad (the first one's name) and
kodyfin.pad.known (the list could be read), every PAD_EVERY seconds while Juegos, Ajustes or the pad's
dialog shows, never during a game. Meanwhile a PlayStation pad's button map, which Kodi makes itself as the pad
first connects, gets each console's controller by position (kodyfin.padmaps), and Home's kodyfin.pad.ready
names the pad whose map is ready, for Mando's legend."""

import json
import os
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import gamecovers, gamedats, games, lockfree, padmaps, pads
from resources.lib.nolock import HOME, each

PROFILE = "special://profile/addon_data/service.kodyfin/"
INDEX = "games.json"
NOTIFY = "Other.games.scan"  # NotifyAll(service.kodyfin,games.scan): Juegos opened, or a file came in
START = 45  # s after the service starts or the device wakes before the first pass
EVERY = 300  # s between two passes while Kodi is idle
AGAIN = games.STABLE + 2  # s: a pass that left files waiting looks again so soon
TOAST = 6000  # ms a toast shows
START_GRACE = 20  # s a recompiler start's note stays though no game plays yet (the core still loading)
YES_NO = 10100  # Kodi's yes/no dialog: Yes is its button 11
ASKING = "Window.IsActive(yesnodialog)"
INSTALLING = "Window.IsActive(progressdialog) | Window.IsActive(extendedprogressdialog)"
ON_SHOW = "Window.IsActive(videos)"
COVERS_PAUSE = 0.5  # s before each request for a picture, and between two bands of its rows
COVERS_BACKOFF = 1800  # s to wait once GitHub could not be reached
GAME_ON = "Player.HasGame"
REFRESH_AFTER_GAME = 1.5  # s after a game ends before Juegos lists again (Kodi back on the video window)
PAD_EVERY = 5  # s between two looks at the pads while one of PAD_SHOWS holds
PAD_IDLE_EVERY = 60  # s otherwise
PAD_SHOWS = ("[Window.IsActive(videos) + String.IsEqual(Container.Property(kodyfin.page),games)] | "
             "Window.IsVisible(1136) | Window.IsActive(script-kodyfin-settings.xml)")
PAD, PAD_KNOWN, PAD_READY = "kodyfin.pad", "kodyfin.pad.known", "kodyfin.pad.ready"
# peripheral.joystick's button maps for Android's pads, in the profile (Kodi makes the folder on Android only)
BUTTON_MAPS = "special://profile/addon_data/peripheral.joystick/resources/buttonmaps/xml/" + padmaps.PROVIDER
# Strings (resources/language)
(HEADING, ONE_NEW, SOME_NEW, CANNOT_PLAY, NEEDS_BIOS, ONE_UNKNOWN, SOME_UNKNOWN, INSTALLING_CORE,
 WENT_DOWN) = range(32500, 32509)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: games: " + message, level)


def string(string_id):
    return xbmcaddon.Addon().getLocalizedString(string_id)


def installed(core):
    return os.path.isdir(xbmcvfs.translatePath("special://home/addons/" + core))


def juegos_changed():
    """Juegos lists again where it is on show; else it is made again in the background and kept
    (gamespage.prefetch), so its next opening lists at once."""
    if juegos_on_show():
        xbmc.executebuiltin("Container.Refresh")
    else:
        from kodyfin import prefetch
        xbmc.executebuiltin("RunPlugin({})".format(prefetch.place_path("games", background=True)))


def juegos_on_show():
    """Whether Juegos is the page on show (its plugin path in the video window), read without the lock."""
    return "page=games" in xbmc.getInfoLabel("Container.FolderPath") and each(ON_SHOW)[0]


class Games(object):
    """quiet_for, busy and gap: service.py's QUIET_FOR, BUSY and INDEX_GAP; held: whether the frame-rate
    diagnosis holds the intake (service.py's DIAG)."""

    def __init__(self, quiet_for=120, busy=10, gap=0.2, held=lambda: False):
        self.quiet_for, self.busy, self.gap, self.held = quiet_for, busy, gap, held
        self.profile = xbmcvfs.translatePath(PROFILE)
        self.index_path = os.path.join(self.profile, INDEX)
        self.asked = threading.Event()
        self.lock = threading.Lock()
        self.finished = set()  # paths the TV's page finished (no stability wait)
        self.parts = set()  # Juegos' top-level <name>.part files seen, as the paths they will have
        self.seen = {}  # kodyfin.games.plan's sizes and times between passes
        self.reported = set()  # unknown files and BIOS already said
        self.tidied = set()  # (zip, its time) already looked at for what came with its game
        self.asleep = False
        self.next_pass = time.monotonic() + START
        self.again_at = None
        self.index = None
        self.toasts = []  # messages still to show, each after the one before
        self.toast_at = 0.0
        self.refused = set()  # cores Kodi did not install this run: not asked again
        self.shown = None  # whether the rail shows Juegos (the skin setting kodyfin.games), once known
        self.covers_state = None  # covers.json, as last read or written
        self.covers_after = 0.0  # monotonic time before which no picture is asked for (GitHub's limit)
        self.covers_new = False  # pictures came since Juegos last listed
        self.cover_tops = {}  # each libretro repository's top tree, asked once a run
        self.identifier = None  # kodyfin.gamedats' fingerprints, kept across steps (a hash a stop left)
        self.names_after = 0.0  # monotonic time before which no dat is asked for (GitHub out of reach)
        self.names_new = False  # names came since the index was made
        self.names_settled = None  # the index whose every name is in, and until when (monotonic) it holds
        self.game_on = False
        self.game_ended = None  # monotonic time a game ended
        self.pad_at = 0.0
        self.pad_seen = None
        self.maps_seen = {}  # kodyfin.padmaps.tend's note of each map looked at
        self.pad_ready = None

    # ----- Kodi's notifications (service.py's Monitor) ---------------------------------------------------

    def on_notification(self, sender, method, data):
        if sender == "xbmc" and method == "System.OnSleep":
            self.asleep = True
        elif sender == "xbmc" and method == "System.OnWake":
            self.asleep = False
            self.next_pass = max(self.next_pass, time.monotonic() + START)
        elif sender == "service.kodyfin" and method == NOTIFY:
            self.note_finished(data)
            self.asked.set()

    def note_finished(self, data):
        """A file the TV's page names as finished, should its notification carry one."""
        try:
            given = json.loads(data) if data else None
        except ValueError:
            return
        names = []
        if isinstance(given, dict):
            for key in ("file", "path", "files", "paths"):
                value = given.get(key)
                names.extend(value if isinstance(value, list) else [value] if value else [])
        with self.lock:
            for name in names:
                if isinstance(name, str) and name:
                    self.finished.add(name)

    # ----- the thread ---------------------------------------------------------------------------------

    def run(self):
        monitor = xbmc.Monitor()  # one per thread
        try:
            self.after_crash()
            self.make_index(games.library_root(xbmcvfs.translatePath))  # the rail's place, as Kodi starts
        except Exception:  # a bug here must not end the intake
            log(traceback.format_exc(), xbmc.LOGERROR)
        while not monitor.abortRequested():
            try:
                self.show_toast()
                self.watch_start()
                game_on, pad_shows = each(GAME_ON, PAD_SHOWS)
                self.watch_game(game_on)
                if not game_on:
                    self.watch_pad(pad_shows)
                if not self.held() and self.due():
                    self.work(monitor)
                elif not game_on and not self.held() and self.names_due():
                    self.identify(monitor)
                elif not game_on and not self.held() and self.covers_due():
                    self.covers(monitor)
            except Exception:  # a bug here must not end the intake
                log(traceback.format_exc(), xbmc.LOGERROR)
            if monitor.waitForAbort(1.0):
                break
        remove(os.path.join(self.profile, games.START_MARK))  # Kodi closing as it should: no game took it down

    # ----- a start on Nintendo 64's recompiler -------------------------------------------------------------

    def after_crash(self):
        """A recompiler start whose note is still there as the service starts: Kodi went down with that
        game (new_dynarec's exit, kodyfin.games). It plays on the interpreter from now on, said once."""
        mark = os.path.join(self.profile, games.START_MARK)
        try:
            with open(mark, encoding="utf-8") as handle:
                start = json.load(handle)
        except (OSError, ValueError):
            return
        remove(mark)
        path = start.get("path") if isinstance(start, dict) else None
        if not path:
            return
        title = start.get("title") or games.title_for(path, "n64")
        unsafe_path = os.path.join(self.profile, games.UNSAFE)
        try:
            with open(unsafe_path, encoding="utf-8") as handle:
                unsafe = json.load(handle)
        except (OSError, ValueError):
            unsafe = {}
        unsafe = unsafe if isinstance(unsafe, dict) else {}
        unsafe[path] = title
        try:
            temporary = unsafe_path + ".tmp"
            with open(temporary, "w", encoding="utf-8") as handle:
                json.dump(unsafe, handle, ensure_ascii=False)
            os.replace(temporary, unsafe_path)
        except OSError as error:
            log("unsafe games not kept: {}".format(error), xbmc.LOGWARNING)
        log("Kodi went down with {} on the recompiler: the interpreter for it from now on".format(
            os.path.basename(path)), xbmc.LOGWARNING)
        self.toast(string(WENT_DOWN).format(title=title))

    def watch_start(self):
        """A recompiler start's note goes once its game has ended (or never began)."""
        try:
            age = time.time() - os.path.getmtime(os.path.join(self.profile, games.START_MARK))
        except OSError:
            return
        if age > START_GRACE and not xbmc.Player().isPlaying():
            remove(os.path.join(self.profile, games.START_MARK))

    def due(self):
        if self.asleep:
            return False
        now = time.monotonic()
        prompt = self.asked.is_set() or bool(self.again_at and now >= self.again_at)
        if not prompt and (now < self.next_pass or xbmc.getGlobalIdleTime() < self.quiet_for):
            return False
        return not xbmc.Player().isPlaying()

    def work(self, monitor):
        asked = self.asked.is_set() or bool(self.again_at and time.monotonic() >= self.again_at)
        self.asked.clear()
        self.again_at = None
        self.next_pass = time.monotonic() + EVERY

        def pause():
            """Before each step: Kodi closing stops the pass, and so does a game or a video starting;
            a key too, in a pass nobody asked for."""
            if monitor.waitForAbort(self.gap):
                return True
            return xbmc.Player().isPlaying() or (not asked and xbmc.getGlobalIdleTime() < self.busy)

        root = games.library_root(xbmcvfs.translatePath)
        if not os.path.isdir(root):
            try:
                os.makedirs(root, exist_ok=True)
                log("made Juegos' folder")
            except OSError as error:
                log("no Juegos folder ({}): nothing to do".format(error), xbmc.LOGWARNING)
                return
        moved, failed, report = self.sort(root, pause)
        if moved is None:
            return  # stopped by a key or a game: the next pass takes it up
        report = self.tidy(root, moved, report, pause)
        playlists = games.write_playlists(root)
        for path in playlists:
            log("wrote " + os.path.basename(path))
        if pause():
            self.again_at = time.monotonic() + AGAIN
            return
        changed = self.make_index(root, force=bool(moved or playlists))
        if report.waiting:
            self.again_at = time.monotonic() + AGAIN
        self.tell(moved, failed, report)
        if changed:
            juegos_changed()
        if asked and self.index and juegos_on_show():
            self.install_cores(monitor)

    def tidy(self, root, moved, report, pause):
        """What came with the games and serves nothing goes (the user's wish, 2 December 2026): the makers'
        files inside a zip of one console game as it is sorted, and once each zip already in a system's
        folder; and the makers' files that arrived loose in Juegos' inboxes (never in Download, never a save,
        never an arcade set). Returns the report without the files deleted."""
        zips = [move.target for unit in moved for move in unit if move.target.lower().endswith(".zip")]
        for entry in games.SYSTEMS:
            folder = os.path.join(root, entry.name)
            try:
                names = os.listdir(folder)
            except OSError:
                continue
            zips.extend(os.path.join(folder, name) for name in names if name.lower().endswith(".zip"))
        for path in zips:
            try:
                mark = (path, os.path.getmtime(path))
            except OSError:
                continue
            if mark in self.tidied:
                continue
            if pause():
                break
            removed = games.strip_zip(path)
            if removed:
                log("tidied {}: {} file(s) that came with it removed".format(os.path.basename(path), removed))
            try:
                self.tidied.add((path, os.path.getmtime(path)))
            except OSError:
                pass
        gone = []
        for path in report.unknown:
            if games.is_makers_file(os.path.basename(path)):
                try:
                    os.remove(path)
                    gone.append(path)
                except OSError:
                    continue
        if gone:
            log("deleted what came with the games: " + "; ".join(os.path.basename(path) for path in gone))
        return report._replace(unknown=[path for path in report.unknown if path not in gone])

    # ----- a game ending, the pads -----------------------------------------------------------------------

    def watch_game(self, game_on):
        """Juegos lists again a moment after a game ends, when it is the page on show: Seguir jugando takes
        the game first, with the picture of where it was left."""
        if self.game_on and not game_on:
            self.game_ended = time.monotonic()
        self.game_on = game_on
        if self.game_ended and time.monotonic() - self.game_ended >= REFRESH_AFTER_GAME:
            self.game_ended = None
            juegos_changed()

    def watch_pad(self, shows):
        """Home's kodyfin.pad: the first pad connected, read lock-free (kodyfin.pads)."""
        now = time.monotonic()
        if now < self.pad_at:
            return
        self.pad_at = now + (PAD_EVERY if shows else PAD_IDLE_EVERY)
        names, readable = pads.read()
        seen = (names[0] if names else "", readable)
        if seen != self.pad_seen:
            if self.pad_seen is None or seen[1] != self.pad_seen[1]:
                log("pads: {}".format(", ".join(names) or "none") if readable else "pads: the list cannot be read")
            self.pad_seen = seen
            HOME.setProperty(PAD, seen[0])
            HOME.setProperty(PAD_KNOWN, "1" if readable else "")
        self.tend_maps()

    def tend_maps(self):
        """A PlayStation pad's map completed with each console (kodyfin.padmaps), and Home's kodyfin.pad.ready."""
        tended = padmaps.tend(xbmcvfs.translatePath(BUTTON_MAPS), time.time(), self.maps_seen)
        for name in tended.written:
            log("pad map: " + name)
        if tended.ready != self.pad_ready:
            self.pad_ready = tended.ready
            HOME.setProperty(PAD_READY, tended.ready)

    # ----- names (kodyfin.gamedats) ----------------------------------------------------------------------

    def names_due(self):
        """Fingerprints are worked out under the pictures' rules, while a listed game still waits for its
        name (looked at again every EVERY seconds once all are in, for a week-old dat)."""
        if self.asleep or time.monotonic() < self.names_after or not self.index:
            return False
        settled = self.names_settled
        if settled and settled[0] is self.index and time.monotonic() < settled[1]:
            return False
        return xbmc.getGlobalIdleTime() >= self.quiet_for and not xbmc.Player().isPlaying()

    def identify(self, monitor):
        """One step of the fingerprints; once every name is in, the index is made again with them."""
        root = games.library_root(xbmcvfs.translatePath)

        def stop():
            return self.asleep or self.asked.is_set() or xbmc.Player().isPlaying() or \
                xbmc.getGlobalIdleTime() < self.busy

        def pause():
            return monitor.waitForAbort(COVERS_PAUSE) or stop()

        def between():
            return monitor.waitForAbort(self.gap) or stop()

        if self.identifier is None or self.identifier.root != root:
            self.identifier = gamedats.Identifier(os.path.join(root, games.META), root, web_get, log=log,
                                                  now=time.time)
        identifier = self.identifier
        identifier.pause, identifier.between = pause, between
        try:
            busy = identifier.step(gamedats.listed(self.index))
        except gamedats.Stopped:
            return  # a key, a game, a video or a file arriving: the next quiet moment takes it up again
        except gamedats.Unreachable as error:
            wait = (error.until - time.time()) if error.until else COVERS_BACKOFF
            self.names_after = time.monotonic() + max(60, min(wait, 6 * 3600))
            log("names: GitHub {}; again in {} min".format(error, int(max(60, wait) // 60)), xbmc.LOGWARNING)
            return
        finally:
            self.names_new = self.names_new or identifier.named
            identifier.named = False
        if busy:
            return
        self.names_settled = (self.index, time.monotonic() + EVERY)
        if self.names_new:
            self.names_new = False
            log("names in: the index is made again")
            if self.make_index(root, force=True):
                juegos_changed()
            self.names_settled = (self.index, time.monotonic() + EVERY)

    # ----- pictures (kodyfin.gamecovers) ---------------------------------------------------------------

    def cover_state(self, root):
        if self.covers_state is None:
            self.covers_state = gamecovers.read_state(root)
        return self.covers_state

    def covers_wanted(self, root):
        if not self.index:
            return []
        return gamecovers.wanted(self.index, self.cover_state(root), installed=installed)

    def covers_due(self):
        """Pictures are looked for only once nobody has pressed a key for quiet_for seconds, nothing plays,
        the device is awake and GitHub has not refused lately."""
        if self.asleep or time.monotonic() < self.covers_after or not self.index:
            return False
        if xbmc.getGlobalIdleTime() < self.quiet_for or xbmc.Player().isPlaying():
            return False
        root = games.library_root(xbmcvfs.translatePath)
        if self.covers_wanted(root):
            return True
        if self.covers_new:  # the batch is in: Juegos shows it, should it be on show
            self.covers_new = False
            log("pictures in: Juegos lists again")
            juegos_changed()
        return False

    def covers(self, monitor):
        """One game's pictures, then back to the loop (the next one comes a second later, by the same rules)."""
        root = games.library_root(xbmcvfs.translatePath)
        wanted = self.covers_wanted(root)
        if not wanted:
            return

        def pause():
            if monitor.waitForAbort(COVERS_PAUSE):
                return True
            return self.asleep or xbmc.Player().isPlaying() or xbmc.getGlobalIdleTime() < self.busy

        key = wanted[0].key
        fetcher = gamecovers.Fetcher(root, web_get, pause=pause, log=log, tops=self.cover_tops)
        try:
            entry = fetcher.game(*wanted[0])
        except gamecovers.Stopped:
            return  # a key, a game or a video: the next quiet moment takes it up again
        except gamecovers.Unreachable as error:
            wait = (error.until - time.time()) if error.until else COVERS_BACKOFF
            self.covers_after = time.monotonic() + max(60, min(wait, 6 * 3600))
            log("pictures: GitHub {}; again in {} min".format(error, int(max(60, wait) // 60)), xbmc.LOGWARNING)
            return
        state = self.cover_state(root)
        state[key] = entry
        try:
            gamecovers.write_state(root, state)
        except OSError as error:
            log("covers.json not kept: {}".format(error), xbmc.LOGWARNING)
        if entry.get("box") or entry.get("shot"):
            self.covers_new = True

    # ----- sorting ---------------------------------------------------------------------------------------

    def ready(self, root):
        """The files that need no wait: those the TV's page finished, named or seen as .part before."""
        try:
            names = os.listdir(root)
        except OSError:
            names = []
        with self.lock:
            done = {path for path in self.parts if os.path.isfile(path) and not os.path.exists(path + ".part")}
            self.parts = {os.path.join(root, name[:-5]) for name in names if name.lower().endswith(".part")}
            named = {name if os.path.isabs(name) else os.path.join(root, name) for name in self.finished}
            self.finished = set()
        return done | named

    def sort(self, root, pause):
        """(moved, failed, report) of one pass's moves, a game at a time; (None, ...) when it stopped."""
        moves, report = games.plan(root, self.seen, now=time.time(), ready=self.ready(root))
        moved, failed = [], []
        for unit in games.units_of(moves):
            if pause():
                if moved:
                    log("stopped after {} of {} games".format(len(moved), len(games.units_of(moves))))
                return (moved or None), failed, report
            done, errors = games.apply(unit, root)
            if done:
                moved.append(done)
            for move, error in errors:
                failed.append(move)
                log("not moved: {} ({})".format(os.path.basename(move.source), error), xbmc.LOGWARNING)
        for unit in moved:
            log("sorted {} into {}".format(os.path.basename(unit[0].unit), games.BY_KEY[unit[0].system].name))
        return moved, failed, report

    # ----- the index ---------------------------------------------------------------------------------

    def make_index(self, root, force=False):
        """Make the index again when something moved, a folder of Juegos changed or there is none yet;
        True when what Juegos lists changed."""
        if self.index is None:
            try:
                with open(self.index_path, encoding="utf-8") as handle:
                    self.index = json.load(handle)
            except (OSError, ValueError):
                self.index = {}
        if not force and self.index.get("root") == root and self.index.get("folders") == games.folder_marks(root):
            self.show_place()
            return False
        index = games.make_index(root)
        changed = not games.same_games(self.index, index)
        self.index = index
        try:
            os.makedirs(os.path.dirname(self.index_path), exist_ok=True)
            temporary = self.index_path + ".tmp"
            with open(temporary, "w", encoding="utf-8") as handle:
                json.dump(index, handle, ensure_ascii=False)
            os.replace(temporary, self.index_path)
        except OSError as error:
            log("index not kept: {}".format(error), xbmc.LOGWARNING)
        self.show_place()
        if changed:
            log("{} games listed{}".format(len(index["games"]), "; sorted but not listed: " + ", ".join(
                "{} {}".format(count, games.BY_KEY[key].name) for key, count in sorted(index["hidden"].items()))
                if index["hidden"] else ""))
        return changed

    def show_place(self):
        """Juegos on the rail while it has something to list: a game whose core is in, or a game that is a
        core of its own. A skin setting (kodyfin.games), so the rail is drawn the same from Kodi's start."""
        listed = any(installed(game.get("core", "")) for game in (self.index or {}).get("games", []) if game.get("core"))
        shown = listed or any(installed(game.core) for game in games.STANDALONE)
        if shown != self.shown:
            xbmc.executebuiltin("Skin.SetBool(kodyfin.games)" if shown else "Skin.Reset(kodyfin.games)")
            self.shown = shown

    # ----- what the user is told --------------------------------------------------------------------------

    def tell(self, moved, failed, report):
        """One toast for the new games, one for those no listing shows, one for what Juegos could not
        sort; each said once."""
        new, kept_aside = [], {}
        for unit in moved:
            entry = games.BY_KEY[unit[0].system]
            if entry.status == games.PLAYS:
                game = (games.title_for(unit[0].target if len(unit) == 1 else unit[0].unit, entry.key), entry.name)
                if game not in new:  # a game's versions are one game, as Juegos lists them
                    new.append(game)
            else:
                kept_aside.setdefault(entry.status, []).append(entry.name)
        if len(new) == 1:
            self.toast(string(ONE_NEW).format(title=new[0][0], system=new[0][1]))
        elif new:
            self.toast(string(SOME_NEW).format(count=len(new), systems=names_of(name for _, name in new)))
        if kept_aside.get(games.CANNOT):
            self.toast(string(CANNOT_PLAY).format(systems=names_of(kept_aside[games.CANNOT])))
        if kept_aside.get(games.BIOS):
            self.toast(string(NEEDS_BIOS).format(systems=names_of(kept_aside[games.BIOS])))
        unknown = [path for path in report.unknown + report.conflicts if path not in self.reported]
        if unknown:
            self.reported.update(unknown)
            log("left where they are: " + "; ".join(os.path.basename(path) for path in unknown))
            self.toast(string(ONE_UNKNOWN) if len(unknown) == 1 else string(SOME_UNKNOWN).format(count=len(unknown)))
        bios = [path for path in report.bios if path not in self.reported]
        if bios:
            self.reported.update(bios)
            log("BIOS files left where they are (not handled yet): " + "; ".join(os.path.basename(path) for path in bios))

    def toast(self, message):
        self.toasts.append(message)
        self.show_toast()

    def show_toast(self):
        """The next toast, once the one before has had its time (a second one would only change its text),
        never over a game or a video."""
        if not self.toasts or time.monotonic() < self.toast_at or xbmc.Player().isPlaying():
            return
        message = self.toasts.pop(0)
        xbmc.executebuiltin("Notification({},{},{})".format(lockfree.quote(string(HEADING)), lockfree.quote(message),
                                                             TOAST))
        self.toast_at = time.monotonic() + TOAST / 1000.0 + 0.5

    # ----- cores ---------------------------------------------------------------------------------------

    def install_cores(self, monitor):
        """The cores the listed games need and Kodi lacks, from Kodi's repository, one at a time."""
        wanted = []
        for game in self.index.get("games", []):
            core = game.get("core")
            if core and core not in wanted and core not in self.refused and not installed(core):
                wanted.append(core)
        for core in wanted:
            while self.toasts or time.monotonic() < self.toast_at:  # the news first, each its time
                self.show_toast()
                if monitor.waitForAbort(0.5) or xbmc.Player().isPlaying():
                    return
            if xbmc.Player().isPlaying() or not juegos_on_show():
                return
            system = next((games.BY_KEY[game["system"]].name for game in self.index["games"] if game.get("core") == core),
                          core)
            self.toast(string(INSTALLING_CORE).format(system=system))
            if monitor.waitForAbort(2.0):
                return
            outcome = install(core, monitor)
            log("{}: {}".format(core, outcome))
            if outcome != "installed":
                self.refused.add(core)
            elif juegos_on_show():
                xbmc.executebuiltin("Container.Refresh")


def remove(path):
    try:
        os.remove(path)
    except OSError:
        pass


def web_get(url, headers=None):
    """(status, headers, body) of a GET for kodyfin.gamecovers and kodyfin.gamedats: GitHub's API and raw
    files, one at a time; a gzip body comes as it is sent (gamedats unpacks it)."""
    import urllib.error
    import urllib.request
    request = urllib.request.Request(url, headers=dict(headers or {}, **{"User-Agent": gamecovers.AGENT}))
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.status, {key.lower(): value for key, value in response.headers.items()}, response.read()
    except urllib.error.HTTPError as error:
        return error.code, {key.lower(): value for key, value in (error.headers or {}).items()}, error.read()


def names_of(names):
    """Systems' names once each, in order, three at most."""
    seen = []
    for name in names:
        if name not in seen:
            seen.append(name)
    return ", ".join(seen[:3]) + ("…" if len(seen) > 3 else "")


def install(core, monitor, timeout=300):
    """Install a core as Kodi's InstallAddon does, Kodi's question answered Yes (as the setup wizard's
    kodi.install): "installed", "refused" (No), "unavailable" (no repository offers it) or "failed"."""
    xbmc.executebuiltin("InstallAddon({})".format(core))
    started = time.monotonic()
    asked = clicked = worked = False
    quiet_since = None
    for _ in range(int(timeout / 0.3)):  # a look every 0.3 s at most, timeout in all
        if monitor.abortRequested():
            break
        present, asking, busy = each("System.HasAddon({})".format(core), ASKING, INSTALLING)
        if present:
            return "installed"
        now = time.monotonic()
        if asking:
            asked, quiet_since = True, None
            if not clicked:
                monitor.waitForAbort(0.4)  # Kodi has the dialog's buttons ready
                xbmc.executebuiltin("SendClick({},11)".format(YES_NO))
                clicked = True
        elif busy:
            worked, quiet_since = True, None
        else:
            quiet_since = quiet_since or now
            if not asked and now - started > 12:
                return "unavailable"
            if worked and now - quiet_since > 3:
                return "failed"
            if asked and not worked and now - quiet_since > 20:
                return "refused"
        monitor.waitForAbort(0.3)
    return "installed" if installed(core) else "failed"
