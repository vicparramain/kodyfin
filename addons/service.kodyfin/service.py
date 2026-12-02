"""service.kodyfin: runs inside Kodi for as long as Kodi runs.

Milestones 3 and 4:
- Back during full-screen playback stops it and goes back, instead of Kodi's
  default of leaving the video playing behind the menus. A keymap does it, so
  only the remote's Back does it; nothing else that leaves the player.
- Seguir viendo refreshes after playback stops. The skin's row path carries
  Window(Home).Property(kodyfin.refresh), so a new value reloads it. JellyCon
  reports the stop to Jellyfin by itself; we wait a moment so the server has
  the new position, mark what reached its credits, and only then the row asks
  again, so it shows the new order at once; the focus then goes back to its
  first card, where what was just watched now is (rows_after_playback).
- The server index (kodyfin.serverindex), which the plugin reads to merge
  duplicates, syncs in a thread of its own a minute after Kodi starts and then
  once a day, so it never holds Kodi up. It lives in the plugin's profile
  folder and uses the plugin's login.
- The daily rows of Inicio (kodyfin.dailyrows: Top 10, Porque viste, Recomendado
  para ti, Explorar por género, De tus géneros, Termina la saga) are made in the
  same thread after each complete sync, and soon after start when there are none,
  they are a day old or were made with another TMDb key (the plugin's tmdb_key
  setting). They go to the plugin's profile folder, never made on Home load.
- Once there is an index and rows, that daily work waits until nobody has pressed
  a key for two minutes and nothing plays, and pauses when someone does: it must
  never weigh on Kodi while it is in use.
- Kodi's ".." item stays off (filelists.showparentdiritems): it would sit first in
  every grid and page, an empty card.
- Watched marks: once what just played is watched on the server, its other
  copies are marked too (JellyCon reports only the copy it played) and the rows
  of Inicio that show it reload, each by its own Window(Home).Property(kodyfin.w.<list
  id>), as each row notes what it lists (kodyfin.shown); the others stay as they are.
  After each daily sync, films watched elsewhere (another client, another copy) get
  their copies marked the same way, with the date they were watched, and every row
  reloads (kodyfin.watched).

Milestone 5: what plays, for the player's OSD (resources/lib/nowplaying.py): the
title, the Info panel's texts, the segment marks, the next episode and the tracks
in use, as Window(Home) properties kodyfin.np.*.

The player's additions (resources/lib/nowplaying.py and choices.py): what a series
was watched with (tracks and delays) comes back in its next episode, subtitles set
themselves, the panel's delays and switches, ¿Sigues ahí? and Apagar al terminar
este episodio, chapter ticks and the Capítulos panel, the Episodios panel, how
JellyCon plays it, and the pause screen's plot and logo. Its switches are the add-on's settings (resources/settings.xml).

Milestone 8, the skips and the next episode (resources/lib/skips.py, kodyfin.skipping): Saltar
intro and Saltar resumen, the next-episode card with its countdown, the seek bar's marks, the
switch to the next episode, the watched mark at the credits. The loop looks sooner than its half
second when a skip or the next episode is due, and Kodi's seeks reach the skips at once. Fribb's
anime map, which AniSkip needs, is fetched weekly with the daily work (fetch_anime).

Passthrough per track (resources/lib/passthrough.py, kodyfin.passthrough): only a multichannel track
at 48 kHz goes to the soundbar undecoded; for any other the service sets its format's passthrough
setting off while it plays (Kodi decides as a track opens), and back on when nothing plays, at its
start too should Kodi have ended meanwhile.

screensaver.kodyfin sets Kodi's screensaver.mode aside after an hour, so the TV's own sleep takes
over, and puts it back with the next key. Should Kodi end meanwhile, the service puts it back at
its start (restore_screensaver).

After the device wakes from sleep, Inicio has no control in focus (seen on the
Streamer), so the first key would only bring the focus back: on System.OnWake the
service puts it back on the row left, through Home's 9900 (focus_after_wake).

Trakt (resources/lib/traktservice.py), once Ajustes connected an account: what JellyCon plays
from the server is scrobbled as it plays (a thread of its own, which also sends the ratings the
three buttons leave in the outbox). Trakt's look, on start, after a wake and every few hours while
Kodi is idle, reads its activities, then its watched lists and ratings when they moved (the daily
rows weigh them); with the trakt_sync switch on (Sincronizar lo visto con Trakt), what Trakt has
watched elsewhere is marked played in Jellyfin at Trakt's date, and the rows reload, then Jellyfin's
plays that Trakt lacks go to Trakt.

After hours asleep, or with no key, Inicio starts again from its top, Seguir viendo reloaded and
the focus on its first card, as Netflix does (kodyfin.freshstart, fresh_inicio).

The series the user watches (kodyfin.following): the daily work keeps their ledger, and after an
episode plays its series is noted at once (note_watched), so its Nuevo episodio label goes. Inicio's
Próximamente (kodyfin.upcoming) comes with it, from the ledger, Trakt's calendar (read once a day with
Trakt's look) and Mi lista's titles from elsewhere; its row loads again when it is made anew or the day
turns (UpcomingWatch).

Filler and recap episodes (kodyfin.filler): once a day, while Kodi is idle, the anime among the
series the ledger holds get MyAnimeList's per-episode flags through Jikan (a page every 1.5 s at
most, each entry's list kept a month), matched to the server's episodes (fetch_filler).

Mis servicios and Mi lista para todo (kodyfin.providers, kodyfin.elsewhere): once a day, while Kodi is
idle, the TV's apps are noted (their services count by default), TMDb's logos of the providers asked
again after a month, and Mi lista's titles from elsewhere get their details and where to watch them in
Spain again (TMDb, JustWatch's data: one request a title, a pause between them), so the pages ask for
nothing of it as they load (fetch_where).

The AI's daily pass (resources/lib/aipass.py, kodyfin.ai): once the daily rows are made, Gemini
chooses Elegidas para ti, writes the reasons of the carousel's picks and names the themed rows
(kodyfin.themes), in one request while Kodi is idle, again within the day when that failed, and at
the next minute's look when Ajustes gets a new key or the switch goes on. ai.json, never on Home
load.

Inicio's Aplicaciones (resources/lib/homeapps.py, kodyfin.apps): the row's file kept in step with what is
installed (the companion APK's apps.json, else Kodi's own listing of Android apps) at start, when Kodi comes
back to the front and when the companion says it looked again; a companion from 0.7.0 syncs by itself (its
status.json) and is asked nothing, an older one is asked to look (its SyncActivity); the companion's
handshake and messages (Home, a card to play, its files new); the focus waiting on an app's tile as Kodi
comes back from it.

Ponme al día and ¿Qué me he perdido? (resources/lib/recaps.py, kodyfin.recap): what plays gets its
dialogue fetched in the background and the OSD's pill; the pill and the recap dialog ask through
NotifyAll; the offer at playback after a week; and hourly, while Kodi is idle, the recaps of Seguir
viendo's first titles, made ahead.

The weather beside the clock (resources/lib/weatherservice.py, kodyfin.weather): a thread of its own
publishes Window(Home)'s kodyfin.weather.* from what it keeps, at once at start, and asks Open-Meteo
every half hour while Kodi is in use and idle (the place from the network once a day at most, or the
city typed in Ajustes), never while the device sleeps nor on Inicio's load.

The soundbar's Modo noche and Mejora de diálogos (resources/lib/sonosservice.py, kodyfin.sonos): the
Sonos found on the home network (SSDP) and kept, its two values read as the Audio y subtítulos panel
opens and set from its switches, and Modo noche automático as a film or an episode starts at night, put
back after it; a thread of its own, one request at a time.

Enviar juegos (resources/lib/sendgamesservice.py, kodyfin.sendgames): a page on the home network where a
computer or a phone sends game files to Juegos, paired once with a code the dialog Enviar juegos shows
(ActivateWindow(1135)); the server runs a minute after the start once a browser is paired, or from the
dialog's opening, and asks the intake to look (games.scan) as each batch ends. The same page is Kodyfin en el
móvil (resources/lib/phoneservice.py, kodyfin.phone and kodyfin.share): the phone's remote, its keyboard for
Buscar, a title shared from another app opened on the TV, and what plays.

Kodyfin Wrapped (resources/lib/wrappedservice.py, kodyfin.wrapped): the service's own log of each play of a
server title (its start, stop and minutes, kodyfin.playlog); with the daily work, the month's summary from
its first day and the year's in December, from that log, Jellyfin's played items and Trakt's history, read
only, with the cards' lines from Gemini; and a notice on Inicio, once, when one is new.

The frame-rate diagnosis (tools/fpsdiag.py, kodyfin.diag): the hidden setting diag_quiet holds the
background work it names (the daily work, Trakt, where to watch, the apps' looks, the start-up
picture's watch, the weather) while the tool measures Inicio, and NotifyAll(service.kodyfin,
diag.threads) logs the service's threads with their native ids. Empty, as by default, it holds
nothing (DIAG).
"""

import datetime
import gc
import json
import os
import sqlite3
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import diag, filler, freshstart, jellyfin, segmentsources, serverindex, splash
from resources.lib import (aipass, gamesservice, homeapps, marksservice, prefetcher, railwatch, recaps, traktservice,
                           weatherservice, xrayscenes)
from resources.lib import phoneservice, sendgamesservice, sonosservice, wrappedservice
from resources.lib.nolock import HOME, each, holds
from resources.lib.nowplaying import NowPlaying

# Window(Home) and Kodi's conditions take no GUI lock here (resources/lib/nolock.py, kodyfin.lockfree): the
# service looks twice a second for as long as Kodi runs, and each getCondVisibility made Kodi's main loop
# sleep a frame's moment, each xbmcgui.Window call wait for the frame being drawn
REFRESH_DELAY = 3.0
# What of kodyfin's paused the video, so that coming back to it plays it again (the skin's
# Window(Home).Property: cast, Reparto's person page; missed, ¿Qué me he perdido?; recap, Ponme al
# día from the offer at playback; PlayerIncludes.xml's side panels). Whatever plays the video again
# meanwhile (a key, a phone), stops it or starts another file ends that, so a pause made by hand
# after it holds.
PAUSED_BY = "kodyfin.pausedby"
# Ajustes' cover over a change of look (the plugin's settingswindow.py, the skin's
# Custom_1150_Cover.xml): should the script that raised it stop before it lifts it, the screen would
# stay covered, so a cover still up after COVER_LIMIT s goes. Looked at every COVER_EVERY s.
COVER, COVER_LIMIT, COVER_EVERY = "kodyfin.cover", 20.0, 5.0
# Kodi's start-up picture (kodyfin.splash): the skin's of the look in use, in Kodi's own folder,
# looked at every SPLASH_EVERY s (two labels; the files only when the look or the skin changed)
SPLASH_EVERY = 5.0
SKIN = "skin.kodyfin.tv"

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
INDEX_PATH = PROFILE + serverindex.FILENAME
ROWS_PATH = PROFILE + "discovery.json"  # kodyfin.discovery.FILENAME
PAGES_PATH = PROFILE + "pages/"  # the plugin's page cache, where Inicio's rows note what they list
FOLLOWING_PATH = PROFILE + "following.json"  # kodyfin.following.FILENAME: the series the user watches
TMDB_CACHE_PATH = PROFILE + "tmdb.json"  # TMDb's answers the daily rows keep
LOGOS_PATH = PROFILE + "logos.json"  # the plugin's measured clear logos (router.dark_logos)
RATINGS_PATH = PROFILE + "ratings.json"  # what kodyfin rated (kodyfin.ratings.FILENAME): the taste
SEARCH_PATH = PROFILE + "aisearch.json"  # kodyfin.searchpool.FILENAME: Buscar's AI row's pool, ready
SEARCH_TRIED = []  # a pass of the daily rows ran since Kodi started (search_wanted)
ANIME_PATH = PROFILE + "anime.json"  # Fribb's anime map for AniSkip (resources/lib/skips.py)
ANIME_EVERY = 7 * 86400  # Fribb updates the list every few days; a week is plenty
FILLER_PATH = PROFILE + filler.FILENAME  # the anime's filler and recap marks, which the plugin reads
JIKAN_PATH = PROFILE + filler.CACHE  # Jikan's answers behind them, a month each
FILLER_EVERY = 24 * 3600
ELSEWHERE_PATH = PROFILE + "elsewhere.json"  # kodyfin.elsewhere.FILENAME: Mi lista's titles from elsewhere
WATCH_PATH = PROFILE + "watch.json"  # kodyfin.providers.FILENAME: where each can be watched, the TV's apps
DISMISSED_PATH = PROFILE + "dismissed.json"  # kodyfin.dismissed.FILENAME: outside titles put aside
UPCOMING_PATH = PROFILE + "upcoming.json"  # kodyfin.upcoming.FILENAME: Inicio's Próximamente
# Próximamente's list on Home (tools/skin_assets.py's INICIO): its kodyfin.w.<list id> loads it again when
# the daily work made it anew or the day turned, as its cards say the day (HOY, MAÑANA)
UPCOMING_LIST = 5250
# What screensaver.kodyfin set aside of Kodi's screensaver.mode to let the screen sleep
# (kodyfin.screensaver.AWAY)
SCREENSAVER_AWAY = "special://profile/addon_data/screensaver.kodyfin/away.json"
INDEX_START = 60  # seconds after start: Kodi's own start-up work comes first
INDEX_EVERY = 24 * 3600
INDEX_RETRY = 3600  # after a sync that could not finish: no login yet, server unreachable
INDEX_GAP = 0.2  # seconds between two requests, so a sync never hogs the device
ROWS_EVERY = 24 * 3600  # the daily rows are made again after a day at the latest...
ROWS_CHECK = 3600  # ...which, with a new TMDb key or rows that could not be made, is checked hourly
QUIET_FOR = 120  # seconds without a key, with nothing playing, before the daily work starts
QUIET_CHECK = 30  # how often a waiting daily work looks again
BUSY = 10  # a key pressed this many seconds ago pauses the daily work under way
TRAKT_EVERY = 3 * 3600  # Trakt's look: on start, after a wake, then every few hours (its activities
TRAKT_RETRY = 3600  # are one small request); within the hour when Trakt or Jellyfin failed
LOOK_EVERY = 60  # the daily thread looks this often whether an account, the switch or a wake changed
TRAKT_SOON = threading.Event()  # set on System.OnWake: Trakt's look comes at the next quiet moment
RECAPS_START = 600  # seconds after start before Seguir viendo's recaps are made ahead, then hourly
RECAPS_EVERY = 3600
# After System.OnWake: from when, and until when (seconds), Inicio's focus is put back. Kodi took
# 3.7 s to answer JSON-RPC after the wake key on the Streamer, so this counts from the notification.
WAKE_FOCUS = (1.0, 8.0)
# Inicio fresh after hours asleep (kodyfin.freshstart): a second after it is due, as for the focus
# above, and then Seguir viendo has this long to load again before the focus goes on its first card
FRESH_AFTER, FRESH_RELOAD = 1.0, 10.0
# Home's 5091: Inicio from its start, every row at its first title, the focus on the apps' first tile (the
# carousel where there are no apps, else the first row with titles)
INICIO_FROM_START = 5091
# Nothing in the way of a fresh Inicio: no screensaver, no dialog over the window, no busy dots
NOTHING_OVER = ("!System.ScreenSaverActive + !System.HasActiveModalDialog + !Window.IsVisible(busydialog)"
                " + !Window.IsVisible(busydialognocancel)")
# Kodi settings the skin needs: Kodi's ".." item would sit first in every grid and page.
KODI_SETTINGS = {"filelists.showparentdiritems": False}
# The diagnosis' diag_quiet (kodyfin.diag): read again this often, and at once when the service's
# settings change (Monitor.onSettingsChanged: the dev bridge sets it)
DIAG_EVERY = 30.0
DIAG_HOLD_STEP = 1.0  # how often held work looks whether it may go on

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
# Kodi waiting to tell a long press from a short one. Left and Right keep Kodi's 10 s steps, and
# held they repeat, the steps adding up, as Netflix rewinds and fast-forwards: no long press of
# theirs does anything (one that did would make Kodi hold each press until its release and stop
# a held key repeating). Chapters are the OSD's Capítulos panel.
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
"""


def keymap_text():
    return KEYMAP.format(menu=ITEM_MENU_KEYS)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: " + message, level)


def json_rpc(method, **params):
    answer = json.loads(xbmc.executeJSONRPC(json.dumps({"jsonrpc": "2.0", "id": 1, "method": method,
                                                         "params": params})))
    return answer.get("result")


class Diag(object):
    """The background work tools/fpsdiag.py holds while it measures (the hidden setting diag_quiet,
    kodyfin.diag): read from a fresh Addon, as the dev bridge's change never reaches one already made.
    Threads read parts, which one assignment replaces whole."""

    def __init__(self):
        self.parts, self.next = frozenset(), 0.0

    def refresh(self, now=None, force=False):
        now = time.monotonic() if now is None else now
        if now < self.next and not force:
            return
        self.next = now + DIAG_EVERY
        try:
            parts = diag.parse(xbmcaddon.Addon().getSetting(diag.SETTING))
        except RuntimeError:  # Kodi closing
            return
        if parts != self.parts:
            self.parts = parts
            log("diagnosis: holding " + diag.describe(parts))

    def holds(self, part):
        return part in self.parts

    def hold(self, monitor, part):
        """Waits while part is held. False once Kodi closes meanwhile."""
        while self.holds(part):
            if monitor.waitForAbort(DIAG_HOLD_STEP):
                return False
        return True


DIAG = Diag()


def log_threads():
    """The diagnosis asked (diag.NOTIFY): each of the service's threads with its native id, which
    /proc/<pid>/task/<id> names on the TV."""
    log(diag.THREADS + diag.thread_line([(thread.name, getattr(thread, "native_id", None))
                                        for thread in threading.enumerate()]))


def ensure_settings():
    """Kodi's settings the skin needs, put back if they changed (the setup wizard sets them too)."""
    for setting, value in KODI_SETTINGS.items():
        current = (json_rpc("Settings.GetSettingValue", setting=setting) or {}).get("value")
        if current != value:
            json_rpc("Settings.SetSettingValue", setting=setting, value=value)
            log("Kodi setting {} set to {}".format(setting, value))


def restore_screensaver():
    """Kodi's screensaver.mode, put back if screensaver.kodyfin set it aside and Kodi ended before
    a key brought it back."""
    from kodyfin import screensaver
    path = xbmcvfs.translatePath(SCREENSAVER_AWAY)
    if not os.path.exists(path):
        return
    try:
        with open(path, encoding="utf-8") as stored:
            marker = json.load(stored)
    except (OSError, ValueError):
        marker = None
    current = (json_rpc("Settings.GetSettingValue", setting="screensaver.mode") or {}).get("value")
    mode = screensaver.mode_to_restore(marker, current)
    if mode:
        json_rpc("Settings.SetSettingValue", setting="screensaver.mode", value=mode)
        log("screensaver.mode put back to {}".format(mode))
    os.remove(path)


def quiet(monitor):
    """Wait until nobody has pressed a key for QUIET_FOR seconds and nothing plays, nor does the
    diagnosis hold the daily work (DIAG). False when Kodi closes meanwhile."""
    told = False
    while xbmc.getGlobalIdleTime() < QUIET_FOR or xbmc.Player().isPlaying() or DIAG.holds("daily"):
        if not told:
            log("daily work: waiting until Kodi is idle")
            told = True
        if monitor.waitForAbort(QUIET_CHECK):
            return False
    return True


def pause_for(monitor, gentle):
    """The pause between two requests of the daily work, which is also where it stops when Kodi
    closes (True). Gentle (an index or rows to refresh, not to build): a key pressed or playback
    started meanwhile holds the work until Kodi is idle again. The diagnosis (DIAG) holds any."""
    def pause():
        if monitor.waitForAbort(INDEX_GAP):
            return True
        if DIAG.holds("daily") and not DIAG.hold(monitor, "daily"):
            return True
        if gentle and (xbmc.getGlobalIdleTime() < BUSY or xbmc.Player().isPlaying()):
            return not quiet(monitor)
        return False
    return pause


def ensure_keymap():
    """Our keymap, written when it differs."""
    folder = xbmcvfs.translatePath("special://profile/keymaps/")
    path = os.path.join(folder, "kodyfin.xml")
    text = keymap_text()
    try:
        with open(path, encoding="utf-8") as current:
            if current.read() == text:
                return
    except OSError:
        pass
    os.makedirs(folder, exist_ok=True)
    with open(path, "w", encoding="utf-8") as keymap:
        keymap.write(text)
    xbmc.executebuiltin("Action(reloadkeymaps)")
    log("keymap installed: Back stops playback, Up and Down open the OSD, a long press of OK opens the item menu")


class Player(xbmc.Player):
    def __init__(self):
        super().__init__()
        self.refresh_at = None
        self.now = None  # NowPlaying, which hears about seeks at once

    def schedule_refresh(self):
        self.refresh_at = time.monotonic() + REFRESH_DELAY

    @staticmethod
    def forget_pause():
        """The video plays again, stopped or gave way to another file: whatever of ours paused it
        no longer does (PAUSED_BY), so the way back from it leaves the video as it is."""
        HOME.clearProperty(PAUSED_BY)

    def onPlayBackStopped(self):
        self.forget_pause()
        self.schedule_refresh()

    def onPlayBackEnded(self):
        self.forget_pause()
        self.schedule_refresh()

    def onPlayBackResumed(self):
        self.forget_pause()

    def onAVStarted(self):
        self.forget_pause()

    def onPlayBackSeek(self, target, offset):
        if self.now:
            try:
                self.now.on_seek(target / 1000.0)
            except Exception:  # a bug here must not end the service
                log("seek: " + traceback.format_exc(), xbmc.LOGERROR)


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
    # The first build goes ahead; a refresh waits for a quiet Kodi and gives way to its user.
    ready = serverindex.open_ready(path)
    gentle = ready is not None
    if ready:
        ready.close()
    if gentle and not quiet(monitor):
        return False
    started = time.monotonic()
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with serverindex.ServerIndex(path) as index:
            summary = index.sync(api, pause=pause_for(monitor, gentle))
    except (jellyfin.JellyfinError, sqlite3.Error, OSError) as error:
        log("server index: " + str(error), xbmc.LOGWARNING)
        return False
    except Exception:  # a bug must not end the daily syncs
        log("server index: " + traceback.format_exc(), xbmc.LOGERROR)
        return False
    log("server index: {} libraries read whole, {} updated, {} items in {} requests, {:.0f} s{}".format(
        len(summary.built), len(summary.updated), summary.items, summary.requests, time.monotonic() - started,
        "" if summary.complete else ", stopped as Kodi closes"))
    forget_kept()  # copies, 4K badges and what the server has may have changed under every kept page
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


def tmdb_key():
    """The user's TMDb key, from the plugin's settings (the setup wizard asks for it)."""
    try:
        return xbmcaddon.Addon(PLUGIN).getSetting("tmdb_key").strip()
    except RuntimeError:  # not installed
        return ""


def outside_setup():
    """The user's services for the recommendation rows' titles of theirs (dailyrows' outside): Mis
    servicios' switches, else the services whose app the TV has (as fetch_where noted the apps), whether
    rentals and purchases count, and the plugin's files the rows read and write."""
    from kodyfin import providers
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
        choices, rent_buy = providers.parse_choices(plugin.getSetting("services")), plugin.getSettingBool("rent_buy")
    except RuntimeError:  # not installed
        return None
    path = xbmcvfs.translatePath(WATCH_PATH)
    services = providers.chosen(choices, providers.installed_of(providers.load(path)))
    return {"services": sorted(services), "rent_buy": rent_buy, "watch": path,
            "dismissed": xbmcvfs.translatePath(DISMISSED_PATH), "elsewhere": xbmcvfs.translatePath(ELSEWHERE_PATH)}


def rows_wanted(api):
    """The daily rows are due (made_rows_wanted), or the AI's input has never been made, or comes from
    before the themed rows, or Buscar's AI row has no pool prepared: an update brings Elegidas para ti,
    the themed rows and Buscar's pool within the hour."""
    return made_rows_wanted(api) or aipass.wants_input() or search_wanted()


def search_wanted():
    """Buscar's AI row has no pool prepared (kodyfin.searchpool), and no pass of the rows tried to make
    it since Kodi started: one that could not waits for the next day's, never the next hour's."""
    return not SEARCH_TRIED and not os.path.exists(xbmcvfs.translatePath(SEARCH_PATH))


def made_rows_wanted(api):
    """The daily rows are due: none yet, of another server or user, a day old, made with
    another TMDb key than the one set now or for other services than the user's (Mis servicios), with
    genre tiles from before they named their newest titles (the hero's "Lo último"), or from before ¿No
    sabes qué ver?, the ledger of the series the user watches (kodyfin.following) and Próximamente
    (kodyfin.upcoming), which come with them."""
    from kodyfin import discovery
    cache = discovery.read(xbmcvfs.translatePath(ROWS_PATH), serverindex.fingerprint(api))
    made = serverindex.parse(cache.get("made")) if cache else None
    if not made or (serverindex.utcnow() - made).total_seconds() >= ROWS_EVERY:
        return True
    if any("latest" not in tile for tile in cache.get("genres") or []):
        return True
    if "pick" not in (cache.get("rows") or {}) or not os.path.exists(xbmcvfs.translatePath(FOLLOWING_PATH)):
        return True
    if not os.path.exists(xbmcvfs.translatePath(UPCOMING_PATH)):
        return True
    # Mis servicios changed: the rows' titles of the user's services follow within the hour
    services = (outside_setup() or {}).get("services") or []
    if services and sorted(services) != (cache.get("outside_services") or []):
        return True
    return cache.get("tmdb", "") != discovery.key_mark(tmdb_key())


def make_rows(monitor, after_sync=False):
    """The daily rows, after a complete sync or when they are due. Rows that could not be made
    are still due at the next hourly check, as the ones before them age."""
    api = plugin_client()
    if not api or not (after_sync or rows_wanted(api)):
        return
    # Rows made before are refreshed only while Kodi is quiet; the first ones go ahead.
    gentle = os.path.exists(xbmcvfs.translatePath(ROWS_PATH))
    if gentle and not quiet(monitor):
        return
    index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH), api)
    if not index:  # the sync under way makes them when it ends
        return
    from kodyfin import dailyrows
    SEARCH_TRIED.append(True)
    try:
        summary = dailyrows.make(api, index, xbmcvfs.translatePath(ROWS_PATH), tmdb_key=tmdb_key(),
                                 tmdb_cache=xbmcvfs.translatePath(TMDB_CACHE_PATH),
                                 logos=xbmcvfs.translatePath(LOGOS_PATH),
                                 following_path=xbmcvfs.translatePath(FOLLOWING_PATH),
                                 upcoming_path=xbmcvfs.translatePath(UPCOMING_PATH),
                                 pause=pause_for(monitor, gentle),
                                 log=lambda message: log("daily rows: " + message, xbmc.LOGWARNING),
                                 ratings_path=xbmcvfs.translatePath(RATINGS_PATH),
                                 trakt=traktservice.rows_data(), search_path=xbmcvfs.translatePath(SEARCH_PATH),
                                 outside=outside_setup())
    except (jellyfin.JellyfinError, sqlite3.Error, OSError) as error:
        log("daily rows: " + str(error), xbmc.LOGWARNING)
        return
    except Exception:  # a bug must not end the daily work
        log("daily rows: " + traceback.format_exc(), xbmc.LOGERROR)
        return
    finally:
        index.close()
    if not summary.complete:
        log("daily rows: stopped as Kodi closes")
        return
    aipass.new_input(serverindex.fingerprint(api), summary.ai)
    forget_kept()  # the series followed and their next episodes (Próximamente) are new on the pages
    # Sizes count the spare titles too; TMDb: "ok", "no key" (its rows stay empty) or what failed; Buscar:
    # the titles its AI row may offer and how many have their card
    log("daily rows: {}, {} genre tiles; {} requests ({} to TMDb: {}), {:.0f} s; Buscar: {}; the user's services: {}".format(
        ", ".join("{} {}".format(name, count) for name, count in summary.rows.items()), summary.genres,
        summary.requests, summary.tmdb_requests, summary.tmdb, summary.seconds,
        "{1} titles, {0} cards".format(*summary.search) if summary.search else "not prepared",
        ", ".join("{} {}".format(name, count) for name, count in summary.outside.items()) if summary.outside else "none"))


def trakt_work(monitor, session, state):
    """Trakt's look, and both ways of the sync when the user turned it on, while Kodi is quiet. True
    when it got to the end (or there is nothing to do: no account). Marks from Trakt reload the
    rows that show watched marks, as the service's own marks do."""
    if not session.connected():
        return True
    if not quiet(monitor):
        return False
    try:
        done, marked = traktservice.daily(session, state, plugin_client, pause_for(monitor, gentle=True),
                                          xbmcvfs.translatePath(INDEX_PATH))
    except Exception:  # a bug must not end the daily work
        log("trakt: " + traceback.format_exc(), xbmc.LOGERROR)
        return False
    if marked:
        forget_kept()
        HOME.setProperty("kodyfin.watched", str(int(time.time())))
        HOME.setProperty("kodyfin.refresh", str(int(time.time())))  # Seguir viendo
        if holds("Window.IsActive(videos)"):
            xbmc.executebuiltin("Container.Refresh")  # never waited for: it runs the plugin
        log("trakt: {} items marked played, rows reloaded".format(marked))
    return done


def trakt_moment():
    """What starts Trakt's daily work at once when it changes: an account connected or gone, the
    catch-up's switch turned on."""
    try:
        stamp = os.path.getmtime(os.path.join(traktservice.folder(), traktservice.trakt.ACCOUNT))
    except OSError:
        stamp = None
    return stamp, traktservice.sync_on()


def make_wrapped(monitor, session, notice=None):
    """Kodyfin Wrapped's summaries due and their lines, while Kodi is idle (resources/lib/wrappedservice.py);
    a new one waits to be told on Inicio (notice)."""
    try:
        if not wrappedservice.wanted():
            return
        api = plugin_client()
        if not api or not quiet(monitor):
            return
        if wrappedservice.make(api, pause_for(monitor, gentle=True), session) and notice:
            notice.look_again()
    except Exception:  # a bug must not end the daily work
        log("wrapped: " + traceback.format_exc(), xbmc.LOGERROR)


def index_loop(session=None, state=None, recapper=None, notice=None):
    """The server index a day after its last complete sync (soon after start the first time), then
    once a day, within the hour again when a sync could not finish. The daily rows right after
    each complete sync, and otherwise whenever they are due (rows_wanted), checked soon after
    start and then hourly. Trakt's look (its lists, and the sync both ways when on) soon after
    start, then every three hours, and at once when an account is connected, the sync's switch is
    turned on or the device wakes; before the rows when both are due, so the rows see Trakt's
    ratings."""
    monitor = xbmc.Monitor()  # one per thread
    now = time.monotonic()
    next_sync, next_rows, next_trakt = now + first_wait(), now + INDEX_START, now + INDEX_START
    next_recaps = now + RECAPS_START
    moment = trakt_moment()
    ai_moment = aipass.moment()
    aipass.mark_askable()
    while not monitor.waitForAbort(max(1.0, min(next_sync, next_rows, next_trakt, time.monotonic() + LOOK_EVERY)
                                       - time.monotonic())):
        if session and (trakt_moment() != moment or TRAKT_SOON.is_set()):
            moment = trakt_moment()
            TRAKT_SOON.clear()
            next_trakt = min(next_trakt, time.monotonic())
        if session and time.monotonic() >= next_trakt and not DIAG.holds("trakt"):
            done = trakt_work(monitor, session, state)
            next_trakt = time.monotonic() + (TRAKT_EVERY if done else TRAKT_RETRY)
        if monitor.abortRequested():
            break
        if DIAG.holds("daily"):
            continue  # the diagnosis measures: what is due waits for the next look after it
        synced = worked = False
        if time.monotonic() >= next_sync:
            synced = worked = sync_index(monitor)
            next_sync = time.monotonic() + (INDEX_EVERY if synced else INDEX_RETRY)
        if monitor.abortRequested():
            break
        if synced or time.monotonic() >= next_rows:
            make_rows(monitor, after_sync=synced)
            next_rows = time.monotonic() + ROWS_CHECK
            worked = True
        # The AI's pass after the rows, hourly, and at once for a new key, model or the switch
        if worked or aipass.moment() != ai_moment:
            ai_moment = aipass.moment()
            aipass.mark_askable()
            try:
                aipass.run(lambda: quiet(monitor))
            except Exception:  # a bug must not end the daily work
                log("ai: " + traceback.format_exc(), xbmc.LOGERROR)
        if monitor.abortRequested():
            break
        if synced and not monitor.abortRequested():
            mark_copies(monitor)
        # Looked at with the rows (hourly), not on every minute's look for Trakt
        if worked and not monitor.abortRequested() and anime_wanted():
            fetch_anime(monitor)
        if worked and not monitor.abortRequested() and filler_wanted():
            fetch_filler(monitor)
        if worked and not monitor.abortRequested() and not DIAG.holds("where"):
            fetch_where(monitor)
        # Kodyfin Wrapped: the month's summary from its first day, the year's in December
        if worked and not monitor.abortRequested():
            make_wrapped(monitor, session, notice)
        if worked:
            gc.collect()  # what the big jobs left in cycles goes at once, not in a later full collection
        # Seguir viendo's recaps, made ahead while Kodi is idle (Ponme al día)
        if recapper and time.monotonic() >= next_recaps and not monitor.abortRequested():
            next_recaps = time.monotonic() + RECAPS_EVERY
            try:
                recapper.prepare(lambda: quiet(monitor), pause_for(monitor, gentle=True))
            except Exception:  # a bug must not end the daily work
                log("recaps: " + traceback.format_exc(), xbmc.LOGERROR)


def anime_wanted():
    """Fribb's anime map is missing or a week old."""
    try:
        return time.time() - os.path.getmtime(xbmcvfs.translatePath(ANIME_PATH)) > ANIME_EVERY
    except OSError:
        return True


def fetch_anime(monitor):
    """Fribb's anime-lists, the TVDb and TMDb seasons of each MyAnimeList id, which AniSkip is asked
    by: about 1.2 MB once a week, while Kodi is quiet, kept as its 7,400 rows for look-ups only."""
    if os.path.exists(xbmcvfs.translatePath(ANIME_PATH)) and not quiet(monitor):
        return
    started = time.monotonic()
    try:
        rows = segmentsources.fetch_anime_rows()
    except (OSError, ValueError) as error:
        log("anime map: " + str(error), xbmc.LOGWARNING)
        return
    path = xbmcvfs.translatePath(ANIME_PATH)
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path + ".tmp", "w", encoding="utf-8") as stored:
            json.dump({"made": int(time.time()), "rows": rows}, stored, separators=(",", ":"))
        os.replace(path + ".tmp", path)
    except OSError as error:
        log("anime map: " + str(error), xbmc.LOGWARNING)
        return
    log("anime map: {} rows in {:.1f} s".format(len(rows), time.monotonic() - started))


def filler_wanted():
    """The filler marks are missing or a day old, or Jikan failed last time (within the hour)."""
    return filler.due(xbmcvfs.translatePath(FILLER_PATH), every=FILLER_EVERY)


def jikan_pace(monitor):
    """Before each request to Jikan: JIKAN_GAP since the last one (its limits are 3 a second and 60 a
    minute), and nothing while someone uses Kodi or something plays. True once Kodi closes."""
    last = [0.0]

    def pace():
        wait = filler.JIKAN_GAP - (time.monotonic() - last[0])
        if wait > 0 and monitor.waitForAbort(wait):
            return True
        if (xbmc.getGlobalIdleTime() < BUSY or xbmc.Player().isPlaying()) and not quiet(monitor):
            return True
        last[0] = time.monotonic()
        return False
    return pace


def fetch_filler(monitor):
    """The filler and recap marks of the anime the household follows (kodyfin.filler): the series of
    the ledger (played in the last year or in Mi lista: Seguir viendo's, Mi lista's and those played
    lately) that Fribb's map knows as anime, MyAnimeList's flags for them through Jikan, matched to the
    server's episodes. Once a day while Kodi is quiet, after the anime map; nothing without them."""
    from kodyfin import following
    api = plugin_client()
    anime = xbmcvfs.translatePath(ANIME_PATH)
    if not api or not os.path.exists(anime):
        return
    source = serverindex.fingerprint(api)
    ledger = following.load(xbmcvfs.translatePath(FOLLOWING_PATH), source)
    if not ledger or not quiet(monitor):
        return
    try:
        with open(anime, encoding="utf-8") as stored:
            data = json.load(stored)
        amap = segmentsources.AnimeMap(data.get("rows") if isinstance(data, dict) else None)
        started = time.monotonic()
        summary = filler.refresh(api, list(ledger), amap, xbmcvfs.translatePath(FILLER_PATH),
                                 xbmcvfs.translatePath(JIKAN_PATH), source, pace=jikan_pace(monitor),
                                 pause=pause_for(monitor, gentle=True))
    except (jellyfin.JellyfinError, OSError, ValueError) as error:
        log("filler: " + str(error), xbmc.LOGWARNING)
        return
    except Exception:  # a bug must not end the daily work
        log("filler: " + traceback.format_exc(), xbmc.LOGERROR)
        return
    log("filler: {} of {} followed series are anime, {} episodes marked; {} requests to the server, {} to Jikan, "
        "{:.0f} s ({})".format(summary.anime, summary.followed, summary.marked, summary.requests, summary.jikan,
                               time.monotonic() - started, summary.state))


def fetch_where(monitor):
    """Mis servicios and Mi lista para todo, once a day while Kodi is idle: on Android the TV's apps (Kodi's
    androidapp:// listing), whose services count by default; TMDb's logos of the providers, a month; and Mi
    lista's titles from elsewhere whose details and offers are a day old (or were never had), asked of TMDb
    again, one request each with where to watch appended, a pause before each and nothing while Kodi is in
    use (pause_for). Into kodyfin.providers' cache, which the plugin reads as its pages load: a page never
    asks for them."""
    from kodyfin import elsewhere, providers, tmdb
    others = elsewhere.load(xbmcvfs.translatePath(ELSEWHERE_PATH))
    path = xbmcvfs.translatePath(WATCH_PATH)
    cache, now = providers.load(path), time.time()
    due = [other for other in others
           if providers.known(cache, elsewhere.key_of(other), now=now, fresh=providers.DAY) is None
           or not (cache["titles"].get(elsewhere.key_of(other)) or {}).get("about")]
    apps_due = (holds("System.Platform.Android")
                and not 0 <= now - (cache["apps"].get("at") or 0) < providers.DAY)
    key = tmdb_key()
    logos_due = bool(key) and providers.logos_of(cache, now=now, fresh=providers.MONTH) is None
    if not (apps_due or logos_due or (due and key)) or not quiet(monitor):
        return
    started, learnt = time.monotonic(), {}
    try:
        if apps_due:
            listing = json_rpc("Files.GetDirectory", directory="androidapp://sources/apps/", media="files") or {}
            installed = providers.installed_apps(listing.get("files"))
            if installed:
                providers.merge(path, apps={"at": int(time.time()), "installed": installed})
        if logos_due:
            client = tmdb.Client(key)
            try:
                providers.merge(path, logos=providers.catalog(client.providers("movie"), client.providers("tv")))
            except (tmdb.TmdbError, ValueError) as error:
                log("logos: " + str(error), xbmc.LOGWARNING)
            finally:
                client.close()
        if due and key:
            client, pause = tmdb.Client(key), pause_for(monitor, gentle=True)
            try:
                for other in due:
                    if pause():
                        break
                    try:
                        details = client.details(other["kind"], other["tmdb"])
                    except (tmdb.TmdbError, ValueError) as error:
                        log("where to watch: " + str(error), xbmc.LOGWARNING)
                        continue
                    learnt[elsewhere.key_of(other)] = providers.entry(
                        providers.offers(details.get("watch/providers")), providers.about(details, other["kind"]))
            finally:
                client.close()
            if learnt:
                providers.merge(path, learnt)
    except OSError as error:
        log("where to watch: " + str(error), xbmc.LOGWARNING)
        return
    except Exception:  # a bug must not end the daily work
        log("where to watch: " + traceback.format_exc(), xbmc.LOGERROR)
        return
    log("where to watch: {} of {} titles from elsewhere asked again{}{}, {:.1f} s".format(
        len(learnt), len(others), ", the TV's apps noted" if apps_due else "",
        ", the providers' logos" if logos_due else "", time.monotonic() - started))


def after_playback(item_id, credits=False):
    """What just played, once the server has it as watched: its other copies are marked too, as
    one film is one card with one state, and the rows of Inicio that show it (any copy, and an
    episode's series) reload, the others staying as they are (reload_rows_showing). credits:
    it stopped past a sure credits mark, so it is watched even short of the server's 90 % (a long
    ending), marked as Marcar como visto does. Nothing is marked in the dev computer's dry run
    (kodyfin.dryrun), where a test video stands in for a server item."""
    api = plugin_client()
    if not api:
        return
    if HOME.getProperty("kodyfin.dryrun") == "1":
        log("watched: dry run, {} not marked{}".format(item_id, " (stopped at its credits)" if credits else ""))
        return
    try:
        played = api.items([item_id], fields="ProviderIds", image_types="")
        # Its page, and its series' (Seguir con, the progress), list no more from what the plugin kept
        series_id = played[0].get("SeriesId") if played else None
        forget_kept([item_id] + ([series_id] if series_id else []))
        if played and played[0].get("Type") == "Episode" and played[0].get("SeriesId"):
            note_watched(api, played[0])
        user = (played[0].get("UserData") or {}) if played else {}
        if not user.get("Played") and credits and played:
            api.set_played(item_id, True)
            user = dict(user, Played=True)
            log("watched: marked at its credits")
        if not user.get("Played"):
            return
        others = []
        # What Inicio's rows may show of it: every copy, and an episode's series (its card's mark
        # and its Nuevo episodio label), every copy of that too
        series = played[0].get("SeriesId") if played[0].get("Type") == "Episode" else None
        shown_as = [item_id] + ([series] if series else [])
        index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH), api)
        if index:
            try:
                others = [copy for copy, _ in index.unwatched_copies([item_id])]
                shown_as = index.group_ids(item_id) + (index.group_ids(series) if series else [])
            finally:
                index.close()
        forget_kept(shown_as + others)
        for copy in others:
            api.set_played(copy, True, date=user.get("LastPlayedDate"))
    except (jellyfin.JellyfinError, sqlite3.Error) as error:
        log("watched: " + str(error), xbmc.LOGWARNING)
        return
    except Exception:  # a bug here must not end the service
        log("watched: " + traceback.format_exc(), xbmc.LOGERROR)
        return
    reloaded = reload_rows_showing(shown_as + others)
    if holds("Window.IsActive(videos)"):  # a grid or a page: its marks too
        xbmc.executebuiltin("Container.Refresh")  # never waited for: it runs the plugin
    log("watched: {} of Inicio's rows reloaded{}".format(
        reloaded, ", {} other copies marked".format(len(others)) if others else ""))


def forget_kept(item_ids=None):
    """The plugin's kept pages and rows (kodyfin.pagecache) list no more what changed: the pages of
    these titles and every list of cards, or everything (None)."""
    from kodyfin import pagecache
    folder = xbmcvfs.translatePath(PAGES_PATH + pagecache.FOLDER)
    try:
        if item_ids is None:
            pagecache.touch(folder)
        else:
            pagecache.forget(folder, item_ids)
    except OSError as error:
        log("kept pages: " + str(error), xbmc.LOGWARNING)


def reload_rows_showing(item_ids):
    """Inicio's rows that last listed one of item_ids (kodyfin.shown) load again, each by its own
    kodyfin.w.<list id>; the others stay as they are. Before, every row reached loaded again at
    once, some twenty plugin calls, as the user came back to Inicio. Returns how many."""
    from kodyfin import shown
    rows = shown.showing(xbmcvfs.translatePath(PAGES_PATH + shown.FOLDER), item_ids)
    stamp = str(int(time.time()))
    with HOME.batch():
        for list_id in rows:
            HOME.setProperty(shown.PROPERTY.format(list_id), stamp)
    return len(rows)


def rows_after_playback(item_id, credits, stopped):
    """Playback stopped (at the monotonic moment stopped): what played is marked first (after_playback),
    then Seguir viendo reloads, so it lists the new state at once: a series whose episode reached its
    credits shows its next one, a film watched to its credits is gone. Then the focus goes back to the
    row's first card, where what was just watched now is, as on Netflix: only on Inicio, with the focus
    still on the row and no key since the stop. Its own thread."""
    monitor = xbmc.Monitor()  # one per thread
    if item_id:
        forget_kept([item_id])  # its progress changed: its kept page lists no more
        try:
            after_playback(item_id, credits)
        except Exception:  # a bug there must not keep the row from reloading
            log("watched: " + traceback.format_exc(), xbmc.LOGERROR)
    started = time.monotonic()
    HOME.setProperty("kodyfin.refresh", str(int(time.time())))
    log("rows refreshed after playback")
    if not holds("Window.IsActive(home) + Control.HasFocus(5000)"):
        return
    if row_reloaded(monitor, started) is None:
        return
    untouched = xbmc.getGlobalIdleTime() + 1 >= time.monotonic() - stopped
    if untouched and not xbmc.Player().isPlaying():
        on_row, at_first = each("Window.IsActive(home) + Control.HasFocus(5000) + " + NOTHING_OVER,
                                "Integer.IsEqual(Container(5000).CurrentItem,1)")
        if on_row and not at_first:
            xbmc.executebuiltin("SetFocus(5000,0,absolute)")
            log("after playback: the focus on Seguir viendo's first card")


def row_reloaded(monitor, started):
    """Waits while Seguir viendo (Home's 5000) loads again, from the moment its path changed (started,
    monotonic), FRESH_RELOAD at most: whether it was seen loading (a quick load may never show), or None
    when Kodi is quitting."""
    seen, loading = False, True
    while loading and time.monotonic() - started < FRESH_RELOAD:
        if monitor.waitForAbort(0.2):
            return None
        updating = holds("Window.IsActive(home) + Container(5000).IsUpdating")
        seen = seen or updating
        loading = updating or (not seen and time.monotonic() - started < 3)
    return seen


def note_watched(api, episode):
    """An episode just played: its series (every copy) was watched now, in the ledger of the series
    the user watches (kodyfin.following), so its Nuevo episodio label goes. The daily work makes the
    ledger; until then there is nothing to note."""
    from kodyfin import following
    copies = [episode["SeriesId"]]
    index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH), api)
    if index:
        try:
            copies = index.group_ids(episode["SeriesId"])
        finally:
            index.close()
    when = following.parse((episode.get("UserData") or {}).get("LastPlayedDate")) or serverindex.utcnow()
    try:
        if following.watched(xbmcvfs.translatePath(FOLLOWING_PATH), copies, episode.get("ParentIndexNumber"), when):
            log("following: a series watched now")
    except OSError as error:
        log("following: " + str(error), xbmc.LOGWARNING)


def mark_copies(monitor):
    """After the daily sync: films watched in one library and not in another (watched before
    kodyfin, or in another client) get their other copies marked, with the date they were
    watched, so the taste profile and Porque viste see no new plays. Films only: a series is
    marked through every episode. On most days there is nothing to mark."""
    api = plugin_client()
    path = xbmcvfs.translatePath(INDEX_PATH)
    index = serverindex.open_ready(path, api) if api else None
    if not index:
        return
    pause = pause_for(monitor, gentle=True)
    try:
        dates, start = {}, 0
        while True:
            page = api.played("Movie", start=start, limit=500)
            dates.update((item["Id"], (item.get("UserData") or {}).get("LastPlayedDate")) for item in page)
            if len(page) < 500 or pause():
                break
            start += 500
        copies = index.unwatched_copies(list(dates))
    except (jellyfin.JellyfinError, sqlite3.Error) as error:
        log("watched copies: " + str(error), xbmc.LOGWARNING)
        return
    finally:
        index.close()
    marked = 0
    for copy, source in copies:
        if pause():
            break
        try:
            api.set_played(copy, True, date=dates.get(source))
        except jellyfin.JellyfinError as error:
            log("watched copies: " + str(error), xbmc.LOGWARNING)
            break
        marked += 1
    if marked:
        forget_kept()
        HOME.setProperty("kodyfin.watched", str(int(time.time())))
        log("watched copies: {} marked like the copy watched".format(marked))


def focus_after_wake(monitor):
    """From a second after System.OnWake, for a few seconds: once Home is active, without a dialog
    over it, and no control has focus, Home's 9900 (InicioFocus) puts the focus back on the row
    the user left. Nothing happens when a control already has it."""
    since = time.monotonic() - monitor.woke_at
    if since < WAKE_FOCUS[0]:
        return
    if since > WAKE_FOCUS[1] or xbmc.getInfoLabel("System.CurrentControlId") not in ("", "0", "-1"):
        monitor.woke_at = None
        return
    if holds("Window.IsActive(home) + !System.HasActiveModalDialog"):
        monitor.woke_at = None
        xbmc.executebuiltin("SetFocus(9900)")
        log("woke up: the focus is back on Inicio")


def fresh_inicio():
    """Inicio from its top after hours asleep (kodyfin.freshstart), as Netflix does: Seguir viendo
    reloads, every row goes back to its first title and the focus to the carousel's first pick, or
    without it to the first card of the first row with titles (Home's 5091). From another window (an item page, Buscar, Ajustes) Inicio opens so,
    as the top bar's Inicio does. Seguir viendo's list keeps the item it had when it reloads, so once
    it has, the focus is set again, unless someone pressed a key meanwhile. Its own thread."""
    monitor = xbmc.Monitor()  # one per thread
    started = time.monotonic()
    HOME.setProperty("kodyfin.refresh", str(int(time.time())))
    if holds("Window.IsActive(home)"):
        xbmc.executebuiltin("SetFocus({})".format(INICIO_FROM_START))
    else:
        xbmc.executebuiltin("SetProperty(kodyfin.homefocus,{},home)".format(INICIO_FROM_START))
        xbmc.executebuiltin("ActivateWindow(home)")
    seen = row_reloaded(monitor, started)
    if seen is None:
        return
    untouched = xbmc.getGlobalIdleTime() + 1 >= time.monotonic() - started
    if untouched and holds("Window.IsActive(home) + " + NOTHING_OVER) and not xbmc.Player().isPlaying():
        xbmc.executebuiltin("SetFocus({})".format(INICIO_FROM_START))
    log("fresh Inicio after hours asleep: Seguir viendo {}, the focus at Inicio's start{}".format(
        "reloaded" if seen else "asked again", "" if untouched else " (a key came first: left as it is)"))


def check_fresh(monitor):
    """A fresh Inicio is due (kodyfin.freshstart): never while a video plays or is paused (it is let
    go), never over the screensaver (it comes as it ends) or a dialog (it waits a minute at most)."""
    fresh = monitor.fresh
    wall = time.time()
    if holds("System.ScreenSaverActive"):
        fresh.hold(wall)
        return
    if wall - fresh.due_since < FRESH_AFTER:
        return
    if xbmc.Player().isPlaying():
        fresh.done()
        log("fresh Inicio: something plays, Inicio stays as it is")
        return
    if not holds(NOTHING_OVER):
        if fresh.expired(wall):
            fresh.done()
            log("fresh Inicio: a dialog stayed over it, Inicio stays as it is")
        return
    fresh.done()
    monitor.woke_at = None  # the fresh Inicio brings the focus back too
    threading.Thread(target=fresh_inicio, name="kodyfin-fresh", daemon=True).start()


class Monitor(xbmc.Monitor):
    """Hands the skin's NotifyAll(service.kodyfin,...) to what plays (the tracks panel's picks), and
    notes when the device sleeps and wakes (System.OnSleep and OnWake), for focus_after_wake and the
    fresh Inicio (fresh), and when the screensaver ends. The weather hears of both too (it asks for
    nothing while the device sleeps; Ajustes' NotifyAll(service.kodyfin,weather) asks at once). A rail
    icon that takes the focus says so (rail.<place>): resting on it opens its place (railwatch.py)."""

    def __init__(self, now, recapper=None, weather=None):
        super().__init__()
        self.now = now
        self.recaps = recapper
        self.apps = None  # Inicio's Aplicaciones and the companion APK (resources/lib/homeapps.py)
        self.rail = railwatch.RailWatch()  # resting on a rail icon opens its place (railwatch.py)
        self.weather = weather
        self.marks = None  # the services' marks (resources/lib/marksservice.py)
        self.games = None  # Juegos' intake (resources/lib/gamesservice.py)
        self.sendgames = None  # Enviar juegos: the dialog's open, close and forget (resources/lib/sendgamesservice.py)
        self.soundbar = None  # the Sonos' switches (resources/lib/sonosservice.py)
        self.woke_at = None
        self.fresh = freshstart.Watch(time.time())

    def onScreensaverDeactivated(self):
        self.fresh.screensaver_ended(time.time())

    def onSettingsChanged(self):
        DIAG.refresh(force=True)  # the diagnosis' diag_quiet, from the dev bridge

    def onNotification(self, sender, method, data):
        if sender == "service.kodyfin" and method == diag.NOTIFY:
            log_threads()
            return
        if sender == "xbmc" and method == "System.OnSleep":
            self.fresh.sleep(time.time())
        if sender == "xbmc" and method == "System.OnWake":
            self.woke_at = time.monotonic()
            TRAKT_SOON.set()  # what was watched elsewhere meanwhile, once Kodi is quiet
            self.fresh.wake(time.time())
        try:
            self.now.on_notification(sender, method, data)
            if self.recaps:
                self.recaps.on_notification(sender, method, data)
            if self.apps:
                self.apps.on_notification(sender, method, data)
            self.rail.on_notification(sender, method, data)
            if self.weather:
                self.weather.on_notification(sender, method, data)
            if self.marks:
                self.marks.on_notification(sender, method, data)
            if self.games:
                self.games.on_notification(sender, method, data)
            if self.sendgames:
                self.sendgames.on_notification(sender, method, data)
            if self.soundbar:
                self.soundbar.on_notification(sender, method, data)
        except Exception:  # a bug here must not end the service
            log("notification: " + traceback.format_exc(), xbmc.LOGERROR)


class UpcomingWatch:
    """Inicio's Próximamente loads again, by its own kodyfin.w.<list id> (Inicio's rows take it near the
    focus or one at a time while idle), when the daily work wrote it anew or the day turned: its cards
    say the day."""

    def __init__(self):
        self.next, self.seen = 0.0, None

    def tick(self, now):
        if now < self.next:
            return
        self.next = now + LOOK_EVERY
        try:
            written = os.path.getmtime(xbmcvfs.translatePath(UPCOMING_PATH))
        except OSError:
            written = None
        look = (datetime.date.today(), written)
        if self.seen is not None and look != self.seen:
            HOME.setProperty("kodyfin.w.{}".format(UPCOMING_LIST), str(int(time.time())))
        self.seen = look


class CoverWatch:
    """Lifts Ajustes' cover when nothing else will (COVER)."""

    def __init__(self):
        self.next, self.since = 0.0, None

    def tick(self, now):
        if now < self.next:
            return
        self.next = now + COVER_EVERY
        if not HOME.getProperty(COVER):
            self.since = None
        elif self.since is None:
            self.since = now
        elif now - self.since > COVER_LIMIT:
            for name in (COVER, COVER + ".back", COVER + ".loaded"):
                HOME.clearProperty(name)
            self.since = None
            log("Ajustes' cover was still up: lifted", xbmc.LOGWARNING)


class SplashWatch:
    """Kodi's start-up picture follows the look in use (kodyfin.splash): when the colour theme or the
    skin changes, and once as the service starts."""

    def __init__(self):
        self.next, self.seen = 0.0, None

    def tick(self, now, force=False):
        if (now < self.next or DIAG.holds("splash")) and not force:
            return
        self.next = now + SPLASH_EVERY
        look = (xbmc.getSkinDir(), xbmc.getInfoLabel("Skin.CurrentColourTheme"))
        if look == self.seen or not look[1]:
            return
        self.seen = look
        folder = xbmcvfs.translatePath("special://home/media/")
        if look[0] != SKIN:
            if splash.remove(os.path.join(folder, splash.TARGET)):
                log("start-up picture: Kodi's own again ({} in use)".format(look[0]))
            return
        name = splash.picture_for(look[1])
        source = xbmcvfs.translatePath("special://skin/media/{}/{}".format(splash.FOLDER, name))
        outcome = splash.install(source, folder)
        if outcome != "kept":
            log("start-up picture: {} ({})".format(outcome, name),
                xbmc.LOGWARNING if outcome == "missing" else xbmc.LOGINFO)
        # What Kodi will show at its next start, for the skin's cover over Inicio's first frame
        # (StartupCover): the theme's own picture, or none of ours
        shown = look[1] if outcome in ("written", "kept") else ""
        if xbmc.getInfoLabel("Skin.String({})".format(splash.SHOWN)) != shown:
            xbmc.executebuiltin('Skin.SetString({},"{}")'.format(splash.SHOWN, shown) if shown else
                                "Skin.Reset({})".format(splash.SHOWN))


def main():
    ensure_keymap()
    try:
        ensure_settings()
        restore_screensaver()
    except Exception:  # Kodi's settings must not stop the service
        log("settings: " + traceback.format_exc(), xbmc.LOGERROR)
    DIAG.refresh(force=True)  # a diagnosis under way holds its parts from the start
    player = Player()

    def watched(item_id, credits):
        after_playback(item_id, credits)

    # Trakt: one session for the account, its state, and the thread that sends what plays
    session = traktservice.Session(version=xbmcaddon.Addon().getAddonInfo("version"))
    state = traktservice.State()
    live = traktservice.Live(session, state, held=lambda: DIAG.holds("trakt"))
    live.start()
    now = NowPlaying(plugin_client, watched, traktservice.Scrobbler(session, live))
    player.now = now
    now.clear()  # what a previous run published, after an update or a crash
    recapper = recaps.Recaps(plugin_client)
    recapper.lookups = xrayscenes.XrayScenes(recapper)  # ¿Quién es este? and Buscar una escena, on a press only
    recapper.clear()
    # The weather beside the clock: what it keeps shows at once, and it asks by the daily work's rules
    weather = weatherservice.Weather(quiet_for=QUIET_FOR, busy=BUSY, gap=INDEX_GAP,
                                     held=lambda: DIAG.holds("weather"))
    monitor = Monitor(now, recapper, weather)
    # Inicio's Aplicaciones: the row kept in step with what is installed, the companion's handshake
    # and messages, the focus on the app's tile when Kodi comes back from it
    home_apps = homeapps.HomeApps(fresh_due=lambda: monitor.fresh.due, held=lambda: DIAG.holds("apps"))
    monitor.apps = home_apps
    home_apps.start()
    # Kodyfin Wrapped: a new summary told once on Inicio, as someone is there
    notice = wrappedservice.Notice()
    indexer = threading.Thread(target=index_loop, args=(session, state, recapper, notice), name="kodyfin-index")
    indexer.start()
    skies = threading.Thread(target=weather.run, name="kodyfin-weather")
    skies.start()
    # The services' marks: each logo made once at 64 px, by the daily work's rules
    monitor.marks = marksservice.start(QUIET_FOR, BUSY, INDEX_GAP, held=lambda: DIAG.holds("marks"))
    # Juegos' intake: what arrives sorted into its system's folder, and the index Juegos lists
    intake = gamesservice.Games(quiet_for=QUIET_FOR, busy=BUSY, gap=INDEX_GAP, held=lambda: DIAG.holds("games"))
    monitor.games = intake
    sorter = threading.Thread(target=intake.run, name="kodyfin-games")
    sorter.start()
    # Enviar juegos: the page for the household's games, once a browser is paired or the dialog opens
    # Kodyfin en el móvil: the same page as the phone's remote, keyboard and second screen
    phone = phoneservice.Phone(plugin_client, outside_setup, tmdb_key, lambda: now.phone_art)
    monitor.sendgames = sendgamesservice.SendGames(phone)
    monitor.sendgames.start()
    # The Sonos' Modo noche and Mejora de diálogos: the panel's switches and the night's own
    soundbar = sonosservice.Soundbar()
    monitor.soundbar = now.soundbar = soundbar
    soundbar.start()
    # The service lives as long as Kodi: what it loaded to start (some 25,000 objects) never goes,
    # so the collector need not walk it again at each full collection (holding the GIL the
    # plugin's calls share)
    gc.freeze()
    log("started")
    cover = CoverWatch()
    pictures = SplashWatch()
    coming = UpcomingWatch()
    # A page made before its OK: the focus resting on a card has the plugin make and keep its page
    fetcher = prefetcher.Prefetcher()
    monitor.rail.on_focus = fetcher.rail_focus  # Mi lista made ahead as the focus comes to its icon
    while not monitor.abortRequested():
        hint = None
        try:
            DIAG.refresh()
        except Exception:  # a bug here must not stop the rest
            log("diagnosis: " + traceback.format_exc(), xbmc.LOGERROR)
        try:
            hint = now.tick(player)
        except Exception:  # a bug here must not stop the row refresh or the index
            log("now playing: " + traceback.format_exc(), xbmc.LOGERROR)
        try:
            recapper.tick(player)
        except Exception:  # a bug here must not stop the rest
            log("recaps: " + traceback.format_exc(), xbmc.LOGERROR)
        if player.refresh_at and time.monotonic() >= player.refresh_at:
            stopped, player.refresh_at = player.refresh_at - REFRESH_DELAY, None
            played = now.last_item_id
            credits = bool(played) and now.skips.credits_item == played
            now.last_item_id = None
            now.skips.credits_item = None
            threading.Thread(target=rows_after_playback, args=(played, credits, stopped), name="kodyfin-watched",
                             daemon=True).start()
        try:
            monitor.fresh.tick(time.time(), xbmc.getGlobalIdleTime())
            if monitor.fresh.due:
                check_fresh(monitor)
        except Exception:  # a bug here must not stop the rest
            monitor.fresh.done()
            log("fresh Inicio: " + traceback.format_exc(), xbmc.LOGERROR)
        try:
            cover.tick(time.monotonic())
        except Exception:  # a bug here must not stop the rest
            log("cover: " + traceback.format_exc(), xbmc.LOGERROR)
        try:
            coming.tick(time.monotonic())
        except Exception:  # a bug here must not stop the rest
            log("Próximamente: " + traceback.format_exc(), xbmc.LOGERROR)
        try:
            pictures.tick(time.monotonic())
        except Exception:  # a bug here must not stop the rest
            log("start-up picture: " + traceback.format_exc(), xbmc.LOGERROR)
        if monitor.woke_at:
            try:
                focus_after_wake(monitor)
            except Exception:  # a bug here must not stop the rest
                monitor.woke_at = None
                log("wake: " + traceback.format_exc(), xbmc.LOGERROR)
        try:
            home_apps.tick()
        except Exception:  # a bug here must not stop the rest
            log("apps: " + traceback.format_exc(), xbmc.LOGERROR)
        try:
            fetcher.tick(time.monotonic(), player.isPlayingVideo() or DIAG.holds("prefetch"))
        except Exception:  # a bug here must not stop the rest
            log("prefetch: " + traceback.format_exc(), xbmc.LOGERROR)
        try:
            notice.tick(time.monotonic())
        except Exception:  # a bug here must not stop the rest
            log("wrapped: " + traceback.format_exc(), xbmc.LOGERROR)
        # Sooner when a skip or the next episode is due: Kodi's own time decides the moment
        if monitor.waitForAbort(min(0.5, max(0.02, hint)) if hint else 0.5):
            break
    try:  # a look changed just before Kodi quits still makes the next start
        pictures.tick(time.monotonic(), force=True)
    except Exception:  # Kodi may be closing
        log("start-up picture: " + traceback.format_exc(), xbmc.LOGERROR)
    now.playlog.stop()  # a play under way as Kodi quits is noted too
    if not xbmc.Player().isPlayingVideo():  # else the next run of the service takes over what is off
        try:
            now.passthrough.restore("the service stops")
        except Exception:  # Kodi may be closing
            log("audio: " + traceback.format_exc(), xbmc.LOGERROR)
    home_apps.stop()
    monitor.rail.stop()
    monitor.sendgames.join()  # its server stops within a second or two, an upload under way cut
    indexer.join(10)  # it stops at its next pause; a request under way can take a few seconds
    live.join(5)  # it looks every second; a stop being sent goes first
    skies.join(5)  # it looks every second for the end; a request under way takes 10 s at most
    sorter.join(5)  # it looks every second for the end; a move is a rename
    soundbar.stop()  # it looks every second for the end; a request under way takes 1.5 s at most


if __name__ == "__main__":
    main()
