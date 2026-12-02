"""Modo noche and Mejora de diálogos, the service's side (spec: Soundbar; the speaker's calls and the
night's rule are kodyfin.sonos's).

One thread of its own (kodyfin-sonos) makes every request, one at a time, in the order asked:
- The soundbar: START s after the service starts, the speaker kept (sonos.json in the service's profile)
  is read again; when there is none or it stops answering, a search (SSDP, then each player's
  description), again after SEARCH_AGAIN while none answers, and soon after a wake. While one answers,
  Window(Home)'s kodyfin.sonos is set, and the Audio y subtítulos panel shows its two switches.
- The panel's opening (its pill's NotifyAll(service.kodyfin,sonos.read)): both values read, and
  kodyfin.sonos.night and kodyfin.sonos.speech set ("1") or cleared; a speaker that does not answer takes
  its rows away and a search follows, as its address may have changed.
- A switch (sonos.night, sonos.speech): its property flips at once, from the notification, and the thread
  sets the speaker; should that fail, the speaker's own value comes back. A read meanwhile leaves a switch
  on its way alone.
- Modo noche automático (the service's sonos_night): kodyfin.sonos.Nights decides as a film or an episode
  starts (NowPlaying's publish) and as playback stops, the put back due PUT_BACK_AFTER later.
Writes reach a speaker on the home network only on Android with no dry run (Home's kodyfin.dryrun), so no
test on the PC changes the household's sound; a speaker on this machine (tools/sonos_probe.py fake) takes
them anywhere. Properties go through nolock's HOME: no GUI lock.
"""

import queue
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import sonos
from resources.lib.nolock import HOME, holds

PROFILE = "special://profile/addon_data/service.kodyfin/"
KNOWN = "kodyfin.sonos"  # a soundbar answers: the panel's rows show
PROPERTIES = {"night": "kodyfin.sonos.night", "speech": "kodyfin.sonos.speech"}
DRY_RUN = "kodyfin.dryrun"
NOTIFY = "Other.sonos."  # NotifyAll(service.kodyfin,sonos.read / sonos.night / sonos.speech)
SETTING = "sonos_night"  # Modo noche automático (resources/settings.xml)
START = 20  # s after the service starts before the first request
SEARCH_AGAIN = 15 * 60  # s between two searches while no soundbar answers
AFTER_WAKE = 10  # s after the device wakes before a search, while none answered
LOOK = 1.0  # s the thread waits for a job before it looks at what is due
GAP = 0.2  # s before each request of a search


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: sonos: " + message, level)


class Soundbar(object):
    def __init__(self):
        self.path = xbmcvfs.translatePath(PROFILE + sonos.FILENAME)
        state = sonos.load(self.path)
        self.speaker = state.get("speaker") if isinstance(state.get("speaker"), dict) else None
        self.nights = sonos.Nights(state.get("nights"))
        self.jobs = queue.Queue()
        self.stopping = threading.Event()
        self.lock = threading.Lock()
        self.pending = dict.fromkeys(sonos.SWITCHES, 0)  # flips on their way to the speaker
        self.item = None  # the film or episode playing, as told (started)
        self.android = holds("System.Platform.Android")
        self.look_at = time.monotonic() + START
        self.thread = None
        self.put(KNOWN, "1" if self.speaker else "")  # its rows show from the start; the first look checks
        if self.nights.auto:  # Kodi ended while the night had it on: back once nothing plays
            self.nights.stopped(time.monotonic())

    def start(self):
        self.thread = threading.Thread(target=self.run, name="kodyfin-sonos")
        self.thread.start()

    def stop(self):
        self.stopping.set()
        if self.thread:
            self.thread.join(5)  # a request under way takes sonos.TIMEOUT at most

    # ----- what Kodi and the skin say (service.py's Monitor, NowPlaying) ----------------------------------

    def on_notification(self, sender, method, data):
        if sender == "xbmc" and method == "System.OnWake":
            self.jobs.put(("wake",))
            return
        if sender != "service.kodyfin" or not method.startswith(NOTIFY):
            return
        name = method[len(NOTIFY):]
        if name == "read":
            self.jobs.put(("read",))
        elif name in sonos.SWITCHES and self.speaker:
            on = not HOME.getProperty(PROPERTIES[name])  # reads back a flip Kodi has not run yet
            with self.lock:
                self.pending[name] += 1
            self.show(name, on)  # the switch flips at once; the speaker follows
            self.jobs.put(("set", name, on, time.time()))

    def started(self, kind, item_id):
        """A film or an episode described (NowPlaying's publish), once per item."""
        if item_id != self.item:
            self.item = item_id
            self.jobs.put(("start", kind, time.time()))

    def stopped(self):
        self.item = None
        self.jobs.put(("stop", time.monotonic()))

    # ----- the thread --------------------------------------------------------------------------------

    def run(self):
        while not self.stopping.is_set():
            try:
                job = self.jobs.get(timeout=LOOK)
            except queue.Empty:
                job = None
            try:
                if job:
                    self.do(*job)
                now = time.monotonic()
                if self.look_at is not None and now >= self.look_at:
                    self.look()
                if self.speaker and self.nights.due(now):
                    self.put_back()
            except Exception:  # a bug here must not end the thread
                log(traceback.format_exc(), xbmc.LOGERROR)

    def do(self, what, *args):
        if what == "read":
            if self.speaker:
                self.read()
        elif what == "set":
            self.switch(*args)
        elif what == "start":
            self.film(*args)
        elif what == "stop":
            self.nights.stopped(args[0])
        elif what == "wake" and not HOME.getProperty(KNOWN):
            self.look_at = time.monotonic() + AFTER_WAKE

    def look(self):
        """The speaker kept read again, else a search; while none answers, another after SEARCH_AGAIN."""
        self.look_at = None
        if self.speaker and self.read(search=False):
            return
        found = sonos.find(self.speaker, pause=lambda: self.stopping.wait(GAP))
        if not found:
            log("no soundbar answered")
            self.look_at = time.monotonic() + SEARCH_AGAIN
            return
        if found != self.speaker:
            self.speaker = found
            self.save()
            log("the soundbar: {} ({} on its RenderingControl)".format(found["model"] or "a Sonos player",
                                                                      "writes" if self.writable() else "no writes"))
        self.read(search=False)

    def read(self, search=True):
        """Both values, published; False when the speaker does not answer: its rows go, and with search a
        search follows at once."""
        try:
            values = {name: sonos.get_eq(self.speaker, kind) for name, kind in sonos.SWITCHES.items()}
        except sonos.SonosError as error:
            log("the soundbar did not answer: {}".format(error), xbmc.LOGWARNING)
            self.put(KNOWN, "")
            if search:
                self.look_at = time.monotonic()
            return False
        with self.lock:
            busy = {name for name, count in self.pending.items() if count}
        for name, value in values.items():
            if name not in busy:
                self.show(name, value > 0)
        self.put(KNOWN, "1")
        return True

    def switch(self, name, on, wall):
        """The panel's flip, already shown: the speaker set, else its own value shown again."""
        if name == "night":
            self.nights.touched(on, wall)  # the household's from now on
            self.save()
        sent = False
        try:
            if self.writable():
                sonos.set_eq(self.speaker, sonos.SWITCHES[name], 1 if on else 0)
                sent = True
                log("{} {}".format(sonos.SWITCHES[name], "on" if on else "off"))
            else:
                log("{} {}: not sent (a dry run, or the PC)".format(sonos.SWITCHES[name], "on" if on else "off"))
        except sonos.SonosError as error:
            log("{} not set: {}".format(sonos.SWITCHES[name], error), xbmc.LOGWARNING)
        finally:
            with self.lock:
                self.pending[name] -= 1
        if not sent:
            self.read()

    def film(self, kind, wall):
        """Modo noche automático as a film or an episode starts."""
        action = self.nights.started(kind, wall, self.enabled())
        if not action or not self.speaker:
            return
        if action == "back":
            self.put_back()
            return
        try:
            on = sonos.get_eq(self.speaker, sonos.NIGHT) > 0
            self.show("night", on)
            if self.nights.found(on, wall) == "set":
                if self.writable():
                    sonos.set_eq(self.speaker, sonos.NIGHT, 1)
                    self.show("night", True)
                    log("Night mode on: a film or an episode starts at night")
                else:
                    log("Night mode on: not sent (a dry run, or the PC)")
                self.nights.turned_on()
        except sonos.SonosError as error:
            log("Night mode not turned on: {}".format(error), xbmc.LOGWARNING)
        self.save()

    def put_back(self):
        """What the night turned on, off again; tried again later should the speaker not answer."""
        try:
            if sonos.get_eq(self.speaker, sonos.NIGHT) > 0:
                if self.writable():
                    sonos.set_eq(self.speaker, sonos.NIGHT, 0)
                    self.show("night", False)
                    log("Night mode off again, as before the night turned it on")
                else:
                    log("Night mode off again: not sent (a dry run, or the PC)")
        except sonos.SonosError as error:
            log("Night mode not put back: {}".format(error), xbmc.LOGWARNING)
            self.nights.retry(time.monotonic())
            return
        self.nights.put_back()
        self.save()

    # ----- helpers ----------------------------------------------------------------------------------

    def writable(self):
        return sonos.nearby(self.speaker) or (self.android and HOME.getProperty(DRY_RUN) != "1")

    @staticmethod
    def enabled():
        try:
            return xbmcaddon.Addon().getSettingBool(SETTING)  # a fresh copy: Ajustes changes it
        except (RuntimeError, TypeError):
            return False

    def show(self, name, on):
        self.put(PROPERTIES[name], "1" if on else "")

    @staticmethod
    def put(name, value):
        if HOME.getProperty(name) != value:
            HOME.setProperty(name, value)

    def save(self):
        try:
            sonos.save(self.path, self.speaker, self.nights)
        except OSError as error:
            log("not kept: {}".format(error), xbmc.LOGWARNING)
