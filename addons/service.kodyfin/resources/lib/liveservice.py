"""En directo, the service's side (spec: En directo; the asking and the reading are kodyfin.livetv's).

A thread of its own looks every LOOK seconds. It keeps the guide (live.json in the service's profile):
each service's channels once a day, the timelines every two hours or once they run short, one request at a
time, by the background work's rules: never while the device sleeps, never in the first START seconds after
the service starts or the device wakes (Kodi's own start and Inicio's load first), and only once nobody has
pressed a key for quiet_for seconds, nothing but a channel playing, giving way to a key or another video
before each request. With no guide at all it goes ahead once START has passed. The page's opening and Ajustes
ask at once (NotifyAll(service.kodyfin,live)).

It tells Inicio's row when what it shows changes (Window(Home)'s kodyfin.live.v: a programme on one of its
channels ends, the guide is new), and watches what plays: the plugin names the channel it starts in Home's
kodyfin.live.* (livepage.py), and once something else plays, or nothing, they are cleared, so the player's
live look never stays on a film.

Pluto's session is never logged nor kept here beyond the thread's memory: only its client id, so Pluto sees
one device (live-client.json).
"""

import json
import os
import threading
import time
import traceback
import uuid

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import livetv
from resources.lib.nolock import HOME

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/service.kodyfin/"
PLUGIN_PROFILE = "special://profile/addon_data/" + PLUGIN + "/"
CLIENT = "live-client.json"
LOOK = 60  # s between two looks
START = 90  # s after the service starts or the device wakes before the first request
STOOD_STILL = 3 * LOOK  # a look this late means Android froze Kodi meanwhile: as after a wake
NOTIFY = "Other.live"
STAMP = "kodyfin.live.v"
# The plugin's names for what plays (livepage.py)
KEY, FILE = "kodyfin.live.key", "kodyfin.live.file"
PLAYING = (KEY, "kodyfin.live.from", FILE, "kodyfin.live.at", "kodyfin.live.name")
SETTLE = 2.0  # s after a stop before what plays is looked at (a channel switch stops the one before)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: live: " + message, level)


class Live(object):
    """quiet_for, busy and gap: service.py's QUIET_FOR, BUSY and INDEX_GAP; held: whether the frame-rate
    diagnosis holds the live guide (service.py's DIAG)."""

    def __init__(self, quiet_for=120, busy=10, gap=0.2, held=lambda: False):
        self.quiet_for, self.busy, self.gap, self.held = quiet_for, busy, gap, held
        self.path = xbmcvfs.translatePath(PROFILE + livetv.FILENAME)
        self.guide = livetv.load(self.path)
        self.session = None
        self.asleep = False
        self.held_until = time.monotonic() + START
        self.asked = threading.Event()
        self.last_look = time.time()
        self.stamp = None
        self.check_at = None  # when to look at what plays (after a stop or a start)

    # ----- Kodi's notifications and the player (service.py) --------------------------------------------

    def on_notification(self, sender, method, data):
        if sender == "xbmc" and method == "System.OnSleep":
            self.asleep = True
        elif sender == "xbmc" and method == "System.OnWake":
            self.asleep = False
            self.held_until = time.monotonic() + START
        elif sender == "service.kodyfin" and method == NOTIFY:
            self.asked.set()

    def player_changed(self):
        """A file started, stopped or ended: what plays is looked at a moment later (tick)."""
        self.check_at = time.monotonic() + SETTLE

    def tick(self, player):
        """The main loop's, every half second: Home's kodyfin.live.* cleared once a channel no longer plays."""
        if self.check_at is None or time.monotonic() < self.check_at:
            return
        self.check_at = None
        if not HOME.getProperty(KEY):
            return
        marker = HOME.getProperty(FILE)
        try:
            playing = player.getPlayingFile() if player.isPlayingVideo() else ""
        except RuntimeError:  # nothing plays any more
            playing = ""
        if not playing or not marker or not playing.startswith(marker):
            for name in PLAYING:
                HOME.clearProperty(name)

    @staticmethod
    def clear():
        """What a previous run left (after an update or a crash)."""
        for name in PLAYING:
            if HOME.getProperty(name):
                HOME.clearProperty(name)

    # ----- the thread -------------------------------------------------------------------------------

    def run(self):
        monitor = xbmc.Monitor()  # one per thread
        while not monitor.abortRequested():
            try:
                if not self.held():
                    self.look(monitor)
            except Exception:  # a bug here must not end the guide's updates
                log(traceback.format_exc(), xbmc.LOGERROR)
            if self.wait(monitor, LOOK):
                break

    def wait(self, monitor, seconds):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            if monitor.waitForAbort(1.0):
                return True
            if self.asked.is_set() and not self.asleep:
                break
        return False

    def choices(self):
        """(the services on, the categories left out, the channels watched last): the plugin's, read fresh."""
        try:
            plugin = xbmcaddon.Addon(PLUGIN)
        except RuntimeError:  # not installed
            return (), set(), []
        services = livetv.services_on(plugin.getSettingBool("live_pluto"), plugin.getSettingBool("live_samsung"))
        hidden = livetv.hidden_categories(plugin.getSetting("live_hidden"))
        try:
            with open(xbmcvfs.translatePath(PLUGIN_PROFILE + "live-recent.json"), encoding="utf-8") as handle:
                recent = [key for key in json.load(handle) if isinstance(key, str)]
        except (OSError, ValueError, TypeError):
            recent = []
        return services, hidden, recent

    def look(self, monitor):
        wall = time.time()
        if wall - self.last_look > STOOD_STILL:  # Android froze Kodi: the device slept
            self.held_until = max(self.held_until, time.monotonic() + START)
        self.last_look = wall
        if self.asleep:
            return
        services, hidden, recent = self.choices()
        asked = self.asked.is_set()
        self.asked.clear()
        if services and livetv.due_parts(self.guide, services, wall) and self.may_ask(asked):
            self.refresh(monitor, services, wall, asked)
        self.publish(services, hidden, recent, time.time())

    def may_ask(self, asked):
        if time.monotonic() < self.held_until and not asked:
            return False
        if asked or not any(self.guide["channels"].values()):
            return True
        return xbmc.getGlobalIdleTime() >= self.quiet_for and self.only_live_plays()

    @staticmethod
    def only_live_plays():
        return not xbmc.Player().isPlayingVideo() or bool(HOME.getProperty(KEY))

    def client_id(self):
        path = xbmcvfs.translatePath(PROFILE + CLIENT)
        try:
            with open(path, encoding="utf-8") as handle:
                found = json.load(handle).get("client")
            if found:
                return found
        except (OSError, ValueError, AttributeError):
            pass
        found = uuid.uuid4().hex
        try:
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w", encoding="utf-8") as handle:
                json.dump({"client": found}, handle)
        except OSError as error:
            log("client id not kept: {}".format(error), xbmc.LOGWARNING)
        return found

    def refresh(self, monitor, services, wall, asked):
        gentle = not asked and any(self.guide["channels"].values())

        def pause():
            """Before each request: Kodi closing stops; unless asked, so does a key or another video."""
            if monitor.waitForAbort(self.gap):
                return True
            return gentle and (xbmc.getGlobalIdleTime() < self.busy or not self.only_live_plays())

        started = time.monotonic()
        self.session, done, failed = livetv.refresh(self.guide, services, wall, livetv.http_get, self.client_id(),
                                                    self.session, pause)
        if done:
            try:
                livetv.save(self.path, self.guide)
            except OSError as error:
                log("not kept: {}".format(error), xbmc.LOGWARNING)
        if done or failed:
            log("{} in {:.1f} s; {} channels{}".format(
                ", ".join(done) or "nothing new", time.monotonic() - started,
                sum(len(listed) for listed in self.guide["channels"].values()),
                "; " + "; ".join(failed) if failed else ""), xbmc.LOGWARNING if failed else xbmc.LOGINFO)

    def publish(self, services, hidden, recent, now):
        """Window(Home)'s kodyfin.live.v, only when what Inicio's row shows changed."""
        value = livetv.stamp(self.guide, services, hidden, recent, now) if services else "off"
        if value != self.stamp:
            self.stamp = value
            HOME.setProperty(STAMP, value)
