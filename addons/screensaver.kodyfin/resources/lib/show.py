"""screensaver.kodyfin: kodyfin's screensaver (mockups 40 and 41).

Kodi runs this script when its screensaver starts: screensaver.mode names this add-on, and
screensaver.time minutes passed without a key. Over a paused video Kodi keeps its own dim
(screensaver.usedimonpause), and while a video plays no screensaver starts.

The script shows the skin's screensaver-kodyfin.xml as a dialog over the window on show, and
drives it through window properties at the times kodyfin.screensaver.steps gives, sleeping TICK
at a time in between: Kodi runs a window's and a monitor's callbacks in the thread that made them,
while it waits. Each backdrop stays still for 20 s and crossfades into the next; the text stays bottom
left and the clock top right.

Kodi ends the screensaver on the first key and swallows that key, so nothing under it moves; it
tells the monitor (onScreensaverDeactivated), and the dialog closes, fading out in 300 ms (its
WindowClose animation: Kodi runs it for a Python dialog's close()). The script also ends when it
sees the screensaver is no longer active, should that call be missed, and Kodi kills a
screensaver script still running 15 s after the key.

After give_way minutes (its setting, an hour by default) it sets Kodi's screensaver.mode aside,
the only thing that makes Kodi stop keeping the screen on, so the TV's own sleep takes over; the
show goes on, and the mode comes back with the next key (kodyfin.screensaver: giving way).

The titles come from what the plugin keeps for Inicio (kodyfin.screensaver), so the screensaver
asks the server only for images, each backdrop some 17 s before it shows, and once a day at most
for Mi lista, when its page has not listed it lately. Images are asked for as Kodi keeps list
items' art (image://...), so a logo Inicio's hero has shown comes from Kodi's cache, and Kodi's
texture database tells how tall a logo is drawn before its text fades in.
"""

import datetime
import json
import os
import random
import time
import traceback

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import discovery, jellyfin, lockfree, mylist, screensaver, serverindex

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
PAGES = PROFILE + "pages/"  # the plugin's page cache (router.remember)
LOGOS = PROFILE + "logos.json"  # the plugin's measured clear logos (router.dark_logos)
RECORD = PROFILE + mylist.FILENAME  # when kodyfin added each title to Mi lista
OWN = "special://profile/addon_data/screensaver.kodyfin/"
AWAY_PATH = OWN + screensaver.AWAY  # Kodi's screensaver.mode while set aside (service.kodyfin knows it)
OWN_MYLIST = OWN + "mylist.json"  # Mi lista as the screensaver last listed it itself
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


def write_json(path, data):
    path = xbmcvfs.translatePath(path)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path + ".tmp", "w", encoding="utf-8") as stored:
        json.dump(data, stored)
    os.replace(path + ".tmp", path)


def age(path):
    """Seconds since the file was written, or None without one."""
    try:
        return time.time() - os.path.getmtime(xbmcvfs.translatePath(path))
    except OSError:
        return None


def rpc(method, **params):
    request = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params}
    return json.loads(xbmc.executeJSONRPC(json.dumps(request)))


def active():
    """Whether Kodi's screensaver is still on, asked every TICK for as long as it shows: through
    XBMC.GetInfoBooleans, which takes no GUI lock (kodyfin.lockfree). getCondVisibility made Kodi's main
    loop sleep in every frame it waited, more as the calls kept coming, while the backdrops crossfaded."""
    return lockfree.booleans_answer((ACTIVE,), xbmc.executeJSONRPC(lockfree.booleans_request((ACTIVE,))))[0]


def localised(addon):
    texts = screensaver.Texts()
    for name, string_id in TEXT_IDS.items():
        value = addon.getLocalizedString(string_id)
        if value:
            setattr(texts, name, value)
    return texts


def favourites(plugin, server, user):
    """Mi lista's titles: its page's cache when it listed them within a day, else the screensaver's
    own listing of the favourites, made again once a day at most (one light request, 5 s at most),
    else whatever is older. Less those the heart has taken out since."""
    records = mylist.load(xbmcvfs.translatePath(RECORD))
    cached = sorted((when, path) for when, path in ((age(path), path) for path in (PAGES + "mylist.json", OWN_MYLIST))
                    if when is not None)
    data = None
    if cached and cached[0][0] < screensaver.MYLIST_FRESH:
        data = read_json(cached[0][1])
    elif plugin.getSetting("token"):
        api = jellyfin.Client(server, plugin.getSetting("token"), user, plugin.getSetting("device_id") or "kodyfin",
                              device="Kodi", timeout=5)
        try:
            data = screensaver.mylist_rows(api.favourites(screensaver.MYLIST_FETCH, screensaver.MYLIST_FIELDS),
                                           records)
            write_json(OWN_MYLIST, data)
            log("Mi lista listed again")
        except (jellyfin.JellyfinError, OSError) as error:
            log("Mi lista: {}".format(error), xbmc.LOGWARNING)
    if data is None and cached:
        data = read_json(cached[0][1])
    return screensaver.still_listed(screensaver.cached_items(data), records)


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
    rows["mylist"] = favourites(plugin, server, user)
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


def give_way():
    """Let the screen go: Kodi keeps it on while a screensaver is set (on Android through
    FLAG_KEEP_SCREEN_ON) and lets it go once screensaver.mode is empty. What it was waits in
    AWAY_PATH. Kodi's screensaver stays on until a key, and the show goes on."""
    mode = rpc("Settings.GetSettingValue", setting="screensaver.mode").get("result", {}).get("value")
    if not mode:
        return False
    write_json(AWAY_PATH, {"mode": mode})
    rpc("Settings.SetSettingValue", setting="screensaver.mode", value="")
    log("gave way: the screen may sleep")
    return True


def come_back():
    """Put Kodi's screensaver.mode back after giving way (service.kodyfin does it at its start,
    should Kodi have ended first)."""
    current = rpc("Settings.GetSettingValue", setting="screensaver.mode").get("result", {}).get("value")
    mode = screensaver.mode_to_restore(read_json(AWAY_PATH), current)
    if mode and rpc("Settings.SetSettingValue", setting="screensaver.mode", value=mode).get("result") is not True:
        return  # the service tries again at the next start
    try:
        os.remove(xbmcvfs.translatePath(AWAY_PATH))
    except OSError:
        pass
    log("came back: screensaver.mode {}".format(mode or current))


def logo_size(url):
    """(width, height) of a picture Kodi has cached, from its texture database, else (0, 0)."""
    try:
        textures = rpc("Textures.GetTextures", filter={"field": "url", "operator": "is", "value": url},
                       properties=["sizes"]).get("result", {}).get("textures") or []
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
    if not active():
        return  # a key came before the script did
    started, away = time.monotonic(), False
    addon = xbmcaddon.Addon()
    texts = localised(addon)
    try:
        minutes = int(addon.getSetting("give_way") or screensaver.GIVE_WAY)
    except ValueError:
        minutes = screensaver.GIVE_WAY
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
        first = dict(screensaver.load(0, shown[0] if shown else None), date=today, **screensaver.clock_opening())
        dialog.set(first)  # the first backdrop starts loading with the window...
        dialog.show()
        dialog.set(first)  # ...and nothing the window does as it opens can lose it
        steps = timeline(time.monotonic() + screensaver.OPEN, shown)
        when, props = next(steps)
        while not monitor.woken and not monitor.abortRequested() and active():
            now = time.monotonic()
            while when <= now:
                logo_heights(dialog, props)
                dialog.set(props)
                when, props = next(steps)
            date = screensaver.date_text(datetime.datetime.now(), texts)
            if date != today:
                today = date
                dialog.set({"date": today})
            if minutes and not away and now - started >= minutes * 60:
                away = give_way()
            monitor.waitForAbort(TICK)  # the monitor's call comes in here
    except Exception:
        log(traceback.format_exc(), xbmc.LOGERROR)
    finally:
        dialog.close()
        if away:
            try:
                come_back()
            except Exception:  # the service puts the mode back at its next start
                log(traceback.format_exc(), xbmc.LOGERROR)
        monitor.waitForAbort(CLOSING)
        del dialog
