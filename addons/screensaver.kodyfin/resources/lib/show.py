"""screensaver.kodyfin: kodyfin's screensaver (mockups 40 and 41).

Kodi runs this script when its screensaver starts: screensaver.mode names this add-on, and
screensaver.time minutes passed without a key. Over a paused video Kodi keeps its own dim
(screensaver.usedimonpause), and while a video plays no screensaver starts.

The script shows the skin's screensaver-kodyfin.xml as a dialog over the window on show, and
drives it through window properties at the times kodyfin.screensaver.steps gives, sleeping TICK
at a time in between: Kodi runs a window's and a monitor's callbacks in the thread that made them,
while it waits. Each backdrop stays still for 20 s and crossfades into the next.

Kodi ends the screensaver on the first key and swallows that key, so nothing under it moves; it
tells the monitor (onScreensaverDeactivated), and the dialog closes, fading out in 300 ms (its
WindowClose animation: Kodi runs it for a Python dialog's close()). The script also ends when it
sees the screensaver is no longer active, should that call be missed, and Kodi kills a
screensaver script still running 15 s after the key.

The titles come from what the plugin keeps for Inicio (kodyfin.screensaver), so the screensaver
asks the server only for images, each backdrop some 17 s before it shows. Images are asked for as
Kodi keeps list items' art (image://...), so a logo Inicio's hero has shown comes from Kodi's
cache, and Kodi's texture database tells how tall a logo is drawn before its text fades in.
"""

import datetime
import json
import random
import time
import traceback

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import discovery, jellyfin, screensaver, serverindex

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
PAGES = PROFILE + "pages/"  # the plugin's page cache (router.remember)
LOGOS = PROFILE + "logos.json"  # the plugin's measured clear logos (router.dark_logos)
XML = "screensaver-kodyfin.xml"
TICK = 0.05  # s between two looks at the clock of the show
CLOSING = 0.4  # s the script waits for the dialog's fade out (300 ms) before it lets go of it
ACTIVE = "System.ScreenSaverActive"

# kodyfin.screensaver.Texts attribute -> string id in resources/language
TEXT_IDS = {"on_list": 33001, "continue_watching": 33002, "episode": 33003, "left": 33004, "minutes": 33005,
            "hours_minutes": 33006, "hours": 33007, "rank": 33008, "new_this_week": 33009,
            "new_episodes": 33010, "new_movies": 33011, "new_shows": 33012, "weekdays": 33013,
            "months": 33014, "date": 33015}


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-screensaver: " + message, level)


def read_json(path):
    try:
        with open(xbmcvfs.translatePath(path), encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


def localised(addon):
    texts = screensaver.Texts()
    for name, string_id in TEXT_IDS.items():
        value = addon.getLocalizedString(string_id)
        if value:
            setattr(texts, name, value)
    return texts


def titles(texts):
    """The slides, from the plugin's caches; none before it has a login or has listed a row."""
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
    except RuntimeError:  # the plugin is not installed
        return []
    server, user = plugin.getSetting("server_url"), plugin.getSetting("user_id")
    if not server:
        return []
    client = jellyfin.Client(server, "", user, "kodyfin")  # only builds image addresses

    def image_url(*args, **size):
        return screensaver.kodi_image(client.image_url(*args, **size))
    rows = {source: screensaver.cached_items(read_json(PAGES + source + ".json")) for source in screensaver.SOURCES}
    # Top 10 as the service ranks it today, for this server and user
    made = discovery.read(xbmcvfs.translatePath(PROFILE + discovery.FILENAME), serverindex.fingerprint(client))
    from kodyfin import logo
    measured = read_json(LOGOS)
    dark = {tag for tag, value in measured.items() if value is not None and value < logo.DARK} \
        if isinstance(measured, dict) else set()
    shown = screensaver.slides(rows, texts, image_url, serverindex.utcnow(), dark_logos=dark,
                               top10_ids=((made or {}).get("rows") or {}).get("top10"))
    log("{} titles ({})".format(len(shown), ", ".join(
        "{} {}".format(source, sum(1 for s in shown if s.source == source)) for source in screensaver.SOURCES)))
    return screensaver.rotate(shown, random.randrange(len(shown))) if shown else []


def logo_size(url):
    """(width, height) of a picture Kodi has cached, from its texture database, else (0, 0)."""
    request = {"jsonrpc": "2.0", "id": 1, "method": "Textures.GetTextures",
               "params": {"filter": {"field": "url", "operator": "is", "value": url}, "properties": ["sizes"]}}
    try:
        textures = json.loads(xbmc.executeJSONRPC(json.dumps(request))).get("result", {}).get("textures") or []
        sizes = [size for texture in textures for size in texture.get("sizes") or []]
        best = max(sizes, key=lambda size: size.get("width", 0))
        return best.get("width", 0), best.get("height", 0)
    except (ValueError, AttributeError):  # nothing cached yet
        return 0, 0


def logo_heights(dialog, props):
    """Before a place's text fades in: how tall its logo is drawn, now Kodi has loaded it (in the
    17 s its text was out of sight), so the line over it or the plot under it follows."""
    for key, value in props.items():
        if key.endswith(".on") and value:
            where = key[:-3]
            url = dialog.getProperty(where + ".logo")
            if url:
                dialog.setProperty(where + ".logoh", screensaver.logo_height(*logo_size(url)))


def timeline(begin, shown):
    """(when, properties) for every step of the show, in order, for as long as it runs."""
    def slide(index):
        return shown[index % len(shown)] if shown else None
    index = 0
    while True:
        start = begin + index * screensaver.PERIOD
        for offset, props in screensaver.steps(index, slide(index + 1)):
            yield start + offset, props
        index += 1


class Monitor(xbmc.Monitor):
    def __init__(self):
        super().__init__()
        self.woken = False

    def onScreensaverDeactivated(self):
        self.woken = True


class Dialog(xbmcgui.WindowXMLDialog):
    def set(self, props):
        for key, value in props.items():
            self.setProperty(key, value)


def run():
    monitor = Monitor()
    if not xbmc.getCondVisibility(ACTIVE):
        return  # a key came before the script did
    addon = xbmcaddon.Addon()
    texts = localised(addon)
    try:
        shown = titles(texts)
    except Exception:  # a cache from another version: the clock alone is still a screensaver
        log(traceback.format_exc(), xbmc.LOGERROR)
        shown = []
    try:
        dialog = Dialog(XML, addon.getAddonInfo("path"), "default", "1080i")
    except Exception:  # Kodi's "XML file for window is missing": a skin without it is active
        log("no {} in the active skin".format(XML), xbmc.LOGWARNING)
        return
    try:
        today = screensaver.date_text(datetime.datetime.now(), texts)
        first = dict(screensaver.load(0, shown[0] if shown else None), date=today)
        dialog.set(first)  # the first backdrop starts loading with the window...
        dialog.show()
        dialog.set(first)  # ...and nothing the window does as it opens can lose it
        steps = timeline(time.monotonic() + screensaver.OPEN, shown)
        when, props = next(steps)
        while not monitor.woken and not monitor.abortRequested() and xbmc.getCondVisibility(ACTIVE):
            now = time.monotonic()
            while when <= now:
                logo_heights(dialog, props)
                dialog.set(props)
                when, props = next(steps)
            date = screensaver.date_text(datetime.datetime.now(), texts)
            if date != today:
                today = date
                dialog.set({"date": today})
            monitor.waitForAbort(TICK)  # the monitor's call comes in here
    except Exception:
        log(traceback.format_exc(), xbmc.LOGERROR)
    finally:
        dialog.close()
        monitor.waitForAbort(CLOSING)
        del dialog
