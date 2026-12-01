"""The weather beside the clock, the service's side (spec: Weather; the asking and the reading are
kodyfin.weather's).

A thread of its own looks every LOOK seconds and publishes Window(Home)'s kodyfin.weather.* from what
it keeps (weather.json in the service's profile), setting only what changed: the hours' list moves on
at the half hours, the moon comes out at sunset, a forecast SHOW_FOR old goes. So the badge shows at
Kodi's start with no request, and nothing is read or evaluated every frame.

What it asks, one request at a time (the network's place once a day at most, the forecast every
REFRESH): never while the device sleeps (System.OnSleep to OnWake, or the loop standing still while
Android froze Kodi), never in the first START seconds after the service starts or the device wakes,
so Kodi's own start and Inicio's load come first, and, with a forecast on show, only once nobody has
pressed a key for quiet_for seconds and nothing plays, giving way to a key or a video before each
request (the daily work's rules). With nothing on show it goes ahead, as the daily work's first
build does. Ajustes' city (the plugin's weather_city and weather_place) is read at each look; its
NotifyAll(service.kodyfin,weather), sent as the user picks a city, asks at once.

The city and the coordinates never reach the log: it says where the place came from, how many
requests went and what failed.
"""

import os
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import weather
from resources.lib.nolock import HOME as HOME_WINDOW  # Window(Home) without the GUI lock

HOME = 10000
PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/service.kodyfin/"
LOOK = 60  # s between two looks
START = 60  # s after the service starts or the device wakes before the first request
STOOD_STILL = 3 * LOOK  # a look this late means Android froze Kodi meanwhile: as after a wake
NOTIFY = "Other.weather"  # NotifyAll(service.kodyfin,weather): Ajustes picked a city
# Our strings (resources/language) for kodyfin.weather.CONDITIONS
CONDITION_IDS = {
    "clear": 32460, "mainly_clear": 32461, "partly_cloudy": 32462, "overcast": 32463, "fog": 32464,
    "rime_fog": 32465, "light_drizzle": 32466, "drizzle": 32467, "dense_drizzle": 32468, "freezing_drizzle": 32469,
    "light_rain": 32470, "rain": 32471, "heavy_rain": 32472, "freezing_rain": 32473, "heavy_freezing_rain": 32474,
    "light_snow": 32475, "snow": 32476, "heavy_snow": 32477, "snow_grains": 32478, "light_showers": 32479,
    "showers": 32480, "heavy_showers": 32481, "snow_showers": 32482, "heavy_snow_showers": 32483,
    "thunderstorm": 32484, "hail": 32485, "heavy_hail": 32486,
}
SOURCES = {weather.NETWORK: "the network's", weather.MANUAL: "the one typed in Ajustes",
           weather.ZONE: "the time zone's capital", None: "none"}


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: weather: " + message, level)


def device_zone():
    """The device's time zone: its name where a TZ variable gives it, and its abbreviations (Android
    gives Python only those: CET and CEST in Madrid)."""
    zone = os.environ.get("TZ", "")
    return (zone if "/" in zone else None), tuple(time.tzname)


class Weather(object):
    """quiet_for, busy and gap: service.py's QUIET_FOR, BUSY and INDEX_GAP; held: whether the
    frame-rate diagnosis holds the weather (service.py's DIAG), when it neither asks nor publishes."""

    def __init__(self, quiet_for=120, busy=10, gap=0.2, held=lambda: False):
        self.quiet_for, self.busy, self.gap, self.held = quiet_for, busy, gap, held
        self.path = xbmcvfs.translatePath(PROFILE + weather.FILENAME)
        self.state = weather.load(self.path)
        self.published = None  # what Window(Home) holds of ours; None: set every name at the first look
        self.asleep = False
        self.held_until = time.monotonic() + START
        self.asked = threading.Event()
        self.last_look = time.time()
        self.words = None

    # ----- Kodi's notifications (service.py's Monitor) -------------------------------------------------

    def on_notification(self, sender, method, data):
        if sender == "xbmc" and method == "System.OnSleep":
            self.asleep = True
        elif sender == "xbmc" and method == "System.OnWake":
            self.asleep = False
            self.held_until = time.monotonic() + START
        elif sender == "service.kodyfin" and method == NOTIFY:
            self.asked.set()

    # ----- the thread -------------------------------------------------------------------------------

    def run(self):
        monitor = xbmc.Monitor()  # one per thread
        while not monitor.abortRequested():
            try:
                if not self.held():
                    self.look(monitor)
            except Exception:  # a bug here must not end the badge's updates
                log(traceback.format_exc(), xbmc.LOGERROR)
            if self.wait(monitor, LOOK):
                break

    def wait(self, monitor, seconds):
        """LOOK seconds, or until Ajustes asks (once the device is awake); True once Kodi closes."""
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            if monitor.waitForAbort(1.0):
                return True
            if self.asked.is_set() and not self.asleep:
                break
        return False

    def look(self, monitor):
        wall = time.time()
        if wall - self.last_look > STOOD_STILL:  # Android froze Kodi: the device slept
            self.held_until = max(self.held_until, time.monotonic() + START)
        self.last_look = wall
        if self.asleep:
            return
        asked = self.asked.is_set()
        manual = self.manual()
        zone, abbreviations = device_zone()
        if weather.due(self.state, wall, manual, zone, abbreviations, asked=asked):
            if self.may_ask(wall, asked):
                self.asked.clear()
                self.refresh(monitor, wall, manual, zone, abbreviations, asked)
        else:
            self.asked.clear()
        self.publish()

    def may_ask(self, wall, asked):
        """The user asked (Ajustes), or START has passed and either nothing shows or Kodi is idle."""
        if asked:
            return True
        if time.monotonic() < self.held_until:
            return False
        if weather.showable(self.state, wall) is None:
            return True
        return xbmc.getGlobalIdleTime() >= self.quiet_for and not xbmc.Player().isPlaying()

    def refresh(self, monitor, wall, manual, zone, abbreviations, asked):
        gentle = not asked and weather.showable(self.state, wall) is not None

        def pause():
            """Before each request: Kodi closing stops; with a forecast on show, so does a key or a
            video, and the next look tries again."""
            if monitor.waitForAbort(self.gap):
                return True
            return gentle and (xbmc.getGlobalIdleTime() < self.busy or xbmc.Player().isPlaying())

        started = time.monotonic()
        self.state, summary = weather.refresh(self.state, wall, manual, zone, abbreviations, pause=pause, asked=asked)
        try:
            weather.save(self.path, self.state)
        except OSError as error:
            log("not kept: {}".format(error), xbmc.LOGWARNING)
        if not summary.requests and not summary.failed:
            return
        log("{} request{}, {:.1f} s; the place: {}; {}{}".format(
            summary.requests, "" if summary.requests == 1 else "s", time.monotonic() - started, SOURCES[summary.source],
            "a new forecast" if summary.forecast else "no new forecast",
            "; " + "; ".join(summary.failed) if summary.failed else ""),
            xbmc.LOGWARNING if summary.failed else xbmc.LOGINFO)

    # ----- what Ajustes says and what Window(Home) shows -----------------------------------------------

    def manual(self):
        """The city typed in Ajustes, or None for the network's (a fresh Addon: Ajustes changes it)."""
        try:
            plugin = xbmcaddon.Addon(PLUGIN)
        except RuntimeError:  # not installed
            return None
        return weather.manual_place(plugin.getSetting("weather_city"), plugin.getSetting("weather_place"))

    def conditions(self):
        """The conditions in Kodi's language, read once: Kodi loads strings only as it starts."""
        if self.words is None:
            string = xbmcaddon.Addon().getLocalizedString
            self.words = {key: string(string_id) for key, string_id in CONDITION_IDS.items()}
        return self.words

    def publish(self):
        """Window(Home)'s kodyfin.weather.* as kodyfin.weather.present has them, only what changed."""
        meridiem = (xbmc.getRegion("meridiem") or "AM/PM").split("/")
        values = weather.present(self.state, time.time(), conditions=self.conditions(),
                                 clock24="%H" in xbmc.getRegion("time"),
                                 meridiem=meridiem if len(meridiem) == 2 else ("AM", "PM"))
        home = HOME_WINDOW
        for name, value in values.items():
            if self.published is None or self.published.get(name) != value:
                if value:
                    home.setProperty(name, value)
                else:
                    home.clearProperty(name)
        self.published = values
