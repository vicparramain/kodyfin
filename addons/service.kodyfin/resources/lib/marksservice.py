"""The services' marks, the service's side (kodyfin.marks): each service's TMDb logo fetched once at w92 and
shrunk to a 64 px PNG in the plugin's profile, which the cards draw at 32 px (providers.mark_url).

A thread of its own looks every LOOK seconds at TMDb's logos the plugin keeps (watch.json's catalogue,
kodyfin.providers) and makes the marks of the services that have none yet, one at a time, by the background
work's rules: never while the device sleeps, never in the first START seconds after the service starts or
the device wakes (Kodi's own start and Inicio's load come first), only once nobody has pressed a key for
quiet_for seconds and nothing plays, a pause before each request, and the making itself in short steps that
give way to a key or a video (the GIL the plugin's calls share). A logo it cannot read (a JPEG) is noted and
left: the cards keep w45 for it.
"""

import threading
import time
import traceback

import xbmc
import xbmcvfs

from kodyfin import marks, providers

PLUGIN_PROFILE = "special://profile/addon_data/plugin.video.kodyfin/"
LOOK = 600  # s between two looks
START = 90  # s after the service starts or the device wakes before the first request
STOOD_STILL = 3 * LOOK  # a look this late means Android froze Kodi meanwhile: as after a wake
STEP_PAUSE = 0.02  # s between two steps of a mark's making
AGAIN = 60  # s to the next look while marks are left to make


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: marks: " + message, level)


class GiveWay(Exception):
    """A key or a video came while a mark was being made: it waits for the next look."""


class Marks(object):
    """quiet_for, busy and gap: service.py's QUIET_FOR, BUSY and INDEX_GAP; held: whether the frame-rate
    diagnosis holds the background work (service.py's DIAG)."""

    def __init__(self, quiet_for=120, busy=10, gap=0.2, held=lambda: False):
        self.quiet_for, self.busy, self.gap, self.held = quiet_for, busy, gap, held
        self.folder = xbmcvfs.translatePath(PLUGIN_PROFILE + marks.FOLDER)
        self.watch = xbmcvfs.translatePath(PLUGIN_PROFILE + providers.FILENAME)
        self.asleep = False
        self.held_until = time.monotonic() + START
        self.last_look = time.time()
        self.refused = set()  # logos it could not read this run: not fetched again

    # ----- Kodi's notifications (service.py's Monitor) -------------------------------------------------

    def on_notification(self, sender, method, data):
        if sender == "xbmc" and method == "System.OnSleep":
            self.asleep = True
        elif sender == "xbmc" and method == "System.OnWake":
            self.asleep = False
            self.held_until = time.monotonic() + START

    # ----- the thread -------------------------------------------------------------------------------

    def run(self):
        monitor = xbmc.Monitor()  # one per thread
        wait = START
        while not monitor.waitForAbort(wait):
            wait = LOOK
            try:
                if not self.held() and self.look(monitor):
                    wait = AGAIN  # it gave way with marks still to make
            except Exception:  # a bug here must not end the thread
                log(traceback.format_exc(), xbmc.LOGERROR)

    def wanted(self):
        """The services' logos that have no mark yet (TMDb paths), or None before the plugin has the catalogue."""
        logos = providers.logos_of(providers.load(self.watch))
        if not logos:
            return None
        paths = [providers.service_logo(entry, logos) for entry in providers.SERVICES]
        return [path for path in marks.wanted(paths, self.folder) if path not in self.refused]

    def quiet(self):
        """Nobody has pressed a key for quiet_for seconds and nothing plays."""
        return xbmc.getGlobalIdleTime() >= self.quiet_for and not xbmc.Player().isPlaying()

    def look(self, monitor):
        wall = time.time()
        if wall - self.last_look > STOOD_STILL:  # Android froze Kodi: the device slept
            self.held_until = max(self.held_until, time.monotonic() + START)
        self.last_look = wall
        if self.asleep or time.monotonic() < self.held_until:
            return True
        todo = self.wanted()
        if not todo:
            return False
        made = done = 0
        for path in todo:
            if monitor.waitForAbort(self.gap) or self.asleep or not self.quiet():
                break
            try:
                data = marks.fetch(path)
            except OSError as error:  # the network or TMDb: the next look tries again
                log("could not fetch a logo: {}".format(type(error).__name__ if not str(error) else error),
                    xbmc.LOGWARNING)
                break

            def between():
                if monitor.waitForAbort(STEP_PAUSE) or self.asleep:
                    raise GiveWay()
                if xbmc.getGlobalIdleTime() < self.busy or xbmc.Player().isPlaying():
                    raise GiveWay()

            try:
                mark = marks.make(data, between)
            except GiveWay:
                break
            except marks.MarkError as error:
                self.refused.add(path)
                done += 1
                log("a logo it cannot read ({}): w45 stays".format(error))
                continue
            marks.keep(self.folder, path, mark)
            made += 1
            done += 1
        if made:
            log("made {} of {}".format(made, len(todo)))
        return done < len(todo)


def start(quiet_for, busy, gap, held):
    """The thread, started; its Marks for the Monitor's notifications."""
    worker = Marks(quiet_for=quiet_for, busy=busy, gap=gap, held=held)
    threading.Thread(target=worker.run, name="kodyfin-marks").start()
    return worker
