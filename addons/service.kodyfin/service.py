"""service.kodyfin: runs inside Kodi for as long as Kodi runs.

Milestones 3 and 4:
- Back during full-screen playback stops it and goes back, instead of Kodi's
  default of leaving the video playing behind the menus. A keymap does it, so
  only the remote's Back does it; nothing else that leaves the player.
- Seguir viendo refreshes after playback stops. The skin's row path carries
  Window(Home).Property(kodyfin.refresh), so a new value reloads it. JellyCon
  reports the stop to Jellyfin by itself; we wait a moment so the server has
  the new position before the row asks again.
- The server index (kodyfin.serverindex), which the plugin reads to merge
  duplicates, syncs in a thread of its own a minute after Kodi starts and then
  once a day, so it never holds Kodi up. It lives in the plugin's profile
  folder and uses the plugin's login.

Milestone 5: what plays, for the player's OSD (resources/lib/nowplaying.py): the
title, the Info panel's texts, the segment marks, the next episode and the tracks
in use, as Window(Home) properties kodyfin.np.*.
"""

import os
import sqlite3
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import jellyfin, serverindex
from resources.lib.nowplaying import NowPlaying

HOME_WINDOW = 10000
REFRESH_DELAY = 3.0

PLUGIN = "plugin.video.kodyfin"
INDEX_PATH = "special://profile/addon_data/{}/{}".format(PLUGIN, serverindex.FILENAME)
INDEX_START = 60  # seconds after start: Kodi's own start-up work comes first
INDEX_EVERY = 24 * 3600
INDEX_RETRY = 3600  # after a sync that could not finish: no login yet, server unreachable
INDEX_GAP = 0.2  # seconds between two requests, so a sync never hogs the device

# Android's Back key reaches Kodi as backspace; escape and browser_back cover keyboards.
# The remote has no menu key: a long press of OK (return or enter) opens our item menu
# instead of Kodi's context menu, on Inicio and on the item pages (Kodi's video window).
MENU = "RunPlugin(plugin://plugin.video.kodyfin/?action=menu)"
ITEM_MENU_KEYS = """    <keyboard>
      <return mod="longpress">{0}</return>
      <enter mod="longpress">{0}</enter>
      <c>{0}</c>
      <menu>{0}</menu>
    </keyboard>
    <remote>
      <menu>{0}</menu>
    </remote>""".format(MENU)
# Up and Down during playback open the OSD, as OK does, instead of jumping 10 minutes; their
# long presses do nothing (Kodi's cycle audio and subtitles), and a noop long press also spares
# Kodi waiting to tell a long press from a short one.
KEYMAP = """<?xml version="1.0" encoding="UTF-8"?>
<!-- Written by service.kodyfin: Back during playback stops it, Up and Down open the OSD; a long press of OK opens our item menu. -->
<keymap>
  <FullscreenVideo>
    <keyboard>
      <backspace>Stop</backspace>
      <escape>Stop</escape>
      <browser_back>Stop</browser_back>
      <up>OSD</up>
      <down>OSD</down>
      <up mod="longpress">noop</up>
      <down mod="longpress">noop</down>
    </keyboard>
    <remote>
      <back>Stop</back>
      <up>OSD</up>
      <down>OSD</down>
    </remote>
  </FullscreenVideo>
  <Home>
{menu}
  </Home>
  <Videos>
{menu}
  </Videos>
</keymap>
""".format(menu=ITEM_MENU_KEYS)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: " + message, level)


def ensure_keymap():
    folder = xbmcvfs.translatePath("special://profile/keymaps/")
    path = os.path.join(folder, "kodyfin.xml")
    try:
        with open(path, encoding="utf-8") as current:
            if current.read() == KEYMAP:
                return
    except OSError:
        pass
    os.makedirs(folder, exist_ok=True)
    with open(path, "w", encoding="utf-8") as keymap:
        keymap.write(KEYMAP)
    xbmc.executebuiltin("Action(reloadkeymaps)")
    log("keymap installed: Back stops playback, Up and Down open the OSD, a long press of OK opens the item menu")


class Player(xbmc.Player):
    def __init__(self):
        super().__init__()
        self.refresh_at = None

    def schedule_refresh(self):
        self.refresh_at = time.monotonic() + REFRESH_DELAY

    def onPlayBackStopped(self):
        self.schedule_refresh()

    def onPlayBackEnded(self):
        self.schedule_refresh()


def plugin_client():
    """A Jellyfin client with the plugin's login, built as the plugin's router builds it, or None."""
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
    except RuntimeError:  # not installed
        return None
    settings = {key: plugin.getSetting(key) for key in ("server_url", "token", "user_id", "device_id")}
    if not (settings["server_url"] and settings["token"] and settings["user_id"]):
        return None
    return jellyfin.Client(settings["server_url"], settings["token"], settings["user_id"],
                           settings["device_id"] or "kodyfin", device="Kodi",
                           version=plugin.getAddonInfo("version"))


def sync_index(monitor):
    """One sync of the server index. True when it got to the end."""
    api = plugin_client()
    if not api:
        log("server index: no login yet")
        return False
    path = xbmcvfs.translatePath(INDEX_PATH)
    started = time.monotonic()
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with serverindex.ServerIndex(path) as index:
            # The pause between requests is also where a closing Kodi stops the sync.
            summary = index.sync(api, pause=lambda: monitor.waitForAbort(INDEX_GAP))
    except (jellyfin.JellyfinError, sqlite3.Error, OSError) as error:
        log("server index: " + str(error), xbmc.LOGWARNING)
        return False
    except Exception:  # a bug must not end the daily syncs
        log("server index: " + traceback.format_exc(), xbmc.LOGERROR)
        return False
    log("server index: {} libraries read whole, {} updated, {} items in {} requests, {:.0f} s{}".format(
        len(summary.built), len(summary.updated), summary.items, summary.requests, time.monotonic() - started,
        "" if summary.complete else ", stopped as Kodi closes"))
    return summary.complete


def first_wait():
    """Seconds until the first sync: a day after the last complete one, and never sooner than
    INDEX_START. Android restarts Kodi often (after a while in the background, after updates),
    and a sync on every start would weigh on the box when it is just waking up."""
    path = xbmcvfs.translatePath(INDEX_PATH)
    if not os.path.exists(path):
        return INDEX_START
    try:
        with serverindex.ServerIndex(path, create=False) as index:
            last = index.last_sync()
    except (sqlite3.Error, OSError):
        return INDEX_START
    if not last:
        return INDEX_START
    age = (serverindex.utcnow() - last).total_seconds()
    return max(INDEX_START, INDEX_EVERY - age)


def index_loop():
    """A day after the last complete sync (soon after start the first time), then once a day;
    within the hour again when a sync could not finish."""
    monitor = xbmc.Monitor()  # one per thread
    wait = first_wait()
    while not monitor.waitForAbort(wait):
        wait = INDEX_EVERY if sync_index(monitor) else INDEX_RETRY


def main():
    monitor = xbmc.Monitor()
    ensure_keymap()
    player = Player()
    now = NowPlaying(plugin_client)
    indexer = threading.Thread(target=index_loop, name="kodyfin-index")
    indexer.start()
    log("started")
    while not monitor.abortRequested():
        try:
            now.tick(player)
        except Exception:  # a bug here must not stop the row refresh or the index
            log("now playing: " + traceback.format_exc(), xbmc.LOGERROR)
        if player.refresh_at and time.monotonic() >= player.refresh_at:
            player.refresh_at = None
            xbmcgui.Window(HOME_WINDOW).setProperty("kodyfin.refresh", str(int(time.time())))
            log("rows refreshed after playback")
        if monitor.waitForAbort(0.5):
            break
    indexer.join(10)  # it stops at its next pause; a request under way can take a few seconds


if __name__ == "__main__":
    main()
