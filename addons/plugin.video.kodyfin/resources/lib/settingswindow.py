"""Ajustes (mockups 50 and 51): our settings screen, a window of the plugin's script.

RunScript(plugin.video.kodyfin,settings) ($VAR[AjustesAction], the rail's Ajustes) runs default.py's
settings branch. run() shows the window, as Buscar's does, and
sleeps TICK ms at a time while Kodi hands it the window's callbacks; searchwindow.py says why not
doModal, and why a script rather than the service. The window lives until Home is active again (the
rail's Inicio), or it leaves for a new look. A new look (Modo, Color de acento: one Kodi colour theme) reloads the skin, controls
and all: Ajustes raises a cover in the page's colour (the skin's Custom_1150_Cover.xml), leaves under
it, run() sets the theme, waits for the reloaded skin to open the cover again and opens Ajustes on the
same choice, and the cover fades onto the new look (mockup 132).

Mis servicios (kodyfin.providers): the user's streaming services, each with its official logo (TMDb's) and
a switch, on by default where its app is on the TV (Kodi's androidapp:// listing, read as the window opens
and noted for the pages), and Mostrar alquiler y compra; only these count wherever a title from elsewhere
shows (the person page, Mi lista).

What each row offers and how a value reads is kodyfin.preferences. This module reads and writes
the values: the plugin's settings, the service's switches (service.kodyfin's settings, which the
player reads), Kodi's (Settings.GetSettingValue and SetSettingValue over JSON-RPC) and the skin's
(Skin.SetBool), and opens Kodi's dialogs in our look: select, multiple select, keyboard, progress
(Quick Connect) and yes/no. Trakt's rows (Cuentas) connect and disconnect through traktlogin.py.
"""

import gc
import json
import os
import threading
import time
import uuid

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import (ai, apps, jellyfin, lockfree, palette, preferences, providers, rows, suggest, tmdb, tracks, trakt,
                     weather, wizard)
from resources.lib import appsrow, traktlogin, wrappedview
from resources.lib import nolock  # what the window's loops ask of Kodi, with no GUI lock

PLUGIN = "plugin.video.kodyfin"
SERVICE = "service.kodyfin"  # its switches, and its strings name the languages (tracks.LANGUAGES)
XML = "script-kodyfin-settings.xml"
HOME_ID = 10000
HOME = xbmcgui.Window(HOME_ID)
TICK = 30  # ms between two looks at the window's place
NEVER_SHOWN = 10  # s: a window Kodi has not shown by then goes
SHOW_AGAIN = 1.0  # s between two asks to show a window Kodi has not shown yet
RELOAD_CHECK = 0.5  # s between two looks for a skin reloaded under the window
SKIN_BACK = 10  # s: how long a new look's skin reload may take before Ajustes opens again
# The cover over a change of look (Custom_1150_Cover.xml): it fades in for COVER_IN s before Ajustes
# leaves, and out once Ajustes is back and its own opening has played (COVER_OUT s after the focus
# is on the choice). Its colour is the page's as it was, its dots the text's.
COVER, COVER_COLOUR, COVER_DOTS = "kodyfin.cover", "kodyfin.cover.colour", "kodyfin.cover.dots"
COVER_BACK, COVER_LOADED = "kodyfin.cover.back", "kodyfin.cover.loaded"
COVER_IN, COVER_OUT = 0.22, 0.3

# script-kodyfin-settings.xml
SECTIONS = 100
OPENING = 99  # the hidden button that takes the window's first focus, before onInit fills the sections
RAIL_AJUSTES = 9005  # the rail's Ajustes (Rail in the skin's Includes.xml), the place on show
RAIL = (9001, 9002, 9003, 9005)  # the rail's icons
PANES = {"accounts": 210, "home": 220, "playback": 230, "display": 240, "services": 250, "apps": 2601, "games": 270}
# Juegos (board 145): Enviar juegos desde el ordenador opens the dialog with the TV's address and code
# (the skin's Custom_1135_SendGames.xml; service.kodyfin's sendgamesservice.py); Conectar un mando the pad's
# dialog (Custom_1136_Pad.xml) and Configurar botones Kodi's own (DialogGameControllers.xml); Guardar al salir
# and Rebobinar are Kodi's game settings (21 and 22); Nintendo 64 explains its two modes; Espacio ocupado
# is Juegos' folder and Kodi's saves, measured in a thread
SEND_GAMES, SEND_GAMES_DIALOG = 2701, 1135
# Cuentas › Kodyfin en el móvil: the same dialog with the phone's lines and QR code, the remote's
# (Window(Home)'s kodyfin.sendgames.for, set before it opens; its onunload clears it)
PHONE_ROW, PHONE_FLAVOR = 2122, "phone"
PAD_ROW, BUTTONS_ROW, AUTOSAVE, REWIND, N64_ROW, GAMES_SPACE = 2702, 2703, 2704, 2705, 2706, 2707
PAD_DIALOG = 1136
REWIND_SECONDS = 20  # Kodi keeps every frame of these in memory (its buffer has no other limit: Kodi #29383)
NO_PAD, N64_HEADING, N64_TEXT, NOT_MEASURED = 30998, 31000, 31001, 31003
GAME_SAVES = "special://profile/games"
# Aplicaciones (board L23): Inicio's apps row as it stands (Añadir app last), Mover and Quitar de
# Inicio for the tile in focus, the caption under it, the switch for new apps, and the hidden button
# that keeps the focus while a tile moves, so Left and Right reach onAction and move no control
APPS_ROW, APP_MOVE, APP_REMOVE, APPS_JOIN, APP_CAPTION, APP_HOLDER = 2601, 2602, 2603, 2604, 2608, 2609
# Otros servicios en Seguir viendo (board L23's Netflix en Seguir viendo, for every service of Mis servicios):
# the plugin's continue_services (resources/lib/servicecards.py)
CONTINUE_SERVICES = 2605
# The row's geometry in the window: tiles of 176 196 apart from 700 (their layouts from 696), the
# caption 300 wide centred under the tile in focus; the tiles' own surface, drawn at their size
APP_LEFT, APP_STEP, APP_TILE, CAPTION_WIDTH, CAPTION_TOP = 700, 196, 176, 300, 463
SMALL_SURFACE = "apps/surface-small.png"
APPS_COUNT, APP_CAPTION_TEXT = 30913, 30914
ADD_APP = "add"
USER, SIGN_OUT, TMDB_KEY = 2111, 2112, 2114
# The setup wizard's row: its steps as a menu (script.kodyfin.setup, RunScript(...,menu))
WIZARD = 2119
SETUP = "script.kodyfin.setup"
WIZARD_DONE, WIZARD_UNFINISHED = 30520, 30521
# Trakt (mockups 80 to 82, resources/lib/traktlogin.py): the account (Conectar Trakt before), the
# sync's switch, both ways (the service's trakt_sync) and Desconectar while connected, the app's
# Client ID before
TRAKT_ACCOUNT, TRAKT_HISTORY, TRAKT_DISCONNECT, TRAKT_APP = 2115, 2116, 2117, 2118
# The carousel (¿No sabes qué ver? before it) came late, so its switch has the next free id, first in
# the pane as on Inicio; Filas temáticas, after Elegidas para ti's, came later still (2215), and
# Próximamente, after Novedades en series', last (2221)
ROW_SWITCHES = dict(zip((2213, 2220, 2201, 2214, 2215) + tuple(range(2202, 2210)) + (2221,), preferences.ROWS))
# Gemini (mockups 100 to 104; kodyfin.ai): the key, as TMDb's, and the AI's switch (ai_on), shown with a key
GEMINI_KEY, AI_SWITCH = 2120, 2121
GEMINI_HEADING, GEMINI_SAVED, GEMINI_REFUSED, GEMINI_UNCHECKED = 30571, 30575, 30576, 30577
LIBRARIES, LESS_MOTION = 2210, 2212
# Borrar búsquedas recientes: Buscar's recent searches (kodyfin.suggest), kept on this TV only; its value
# counts them (Ninguna, 1 guardada, 3 guardadas)
RECENT_SEARCHES = 2222
NO_SEARCHES, SEARCHES_COUNT, ONE_SEARCH = 31262, 31263, 31264
# Bibliotecas en Películas, en Series, en Anime and en Documentales: the libraries the rail's grids merge
# (the plugin's grid_left_out for the first two, anime_left_out and docs_left_out: router.GRID_LEFT_OUT)
GRID_LIBRARIES = {2216: "movies", 2217: "shows", 2218: "anime", 2219: "docs"}
GRID_LIBRARIES_HEADING = {"movies": 31977, "shows": 31978, "anime": 31983, "docs": 31984}
GRID_LEFT_OUT = {"movies": "grid_left_out", "shows": "grid_left_out", "anime": "anime_left_out",
                 "docs": "docs_left_out"}
AUDIO, SUBTITLES, REMEMBER, STILL_THERE = 2301, 2302, 2303, 2307
AI_SUBTITLES = 2310  # Traducir con IA si faltan (the service's aisubs.py), shown with a Gemini key
# Modo noche automático (the service's sonosservice.py, kodyfin.sonos), shown while a Sonos soundbar answers
SONOS_NIGHT = 2312
# Saltos (mockups 66 and 67): Intro, Resumen, Siguiente episodio and Al acabar una película, each
# row the plugin's setting it shows (kodyfin.skipping reads them), and its value's property
SKIP_ROWS = {2305: "intro_skip", 2308: "recap_skip", 2306: "next_countdown", 2309: "film_end"}
SKIP_PROPERTIES = {"intro_skip": "skip", "recap_skip": "recap", "next_countdown": "next", "film_end": "filmend"}
# The service's switches behind rows (service.kodyfin's resources/settings.xml)
SERVICE_SWITCHES = {REMEMBER: "remember_series", STILL_THERE: "still_there", AI_SUBTITLES: "ai_subtitles",
                    SONOS_NIGHT: "sonos_night"}
# Saltar episodios de relleno (Saltos): an anime's next episode past the filler and recaps MyAnimeList
# flags (kodyfin.filler), the plugin's filler_skip, which the plugin and the service read
FILLER_SKIP = 2311
SCREENSAVER, DELAY, CLOCK = 2401, 2402, 2404
# El tiempo: the city of the weather beside the clock (the plugin's weather_city and weather_place, which
# service.kodyfin reads; kodyfin.weather), the network's while none is typed
WEATHER = 2405
WEATHER_NETWORK, WEATHER_TYPE, WEATHER_HEADING, WEATHER_SAVED, WEATHER_NONE, WEATHER_LATER, WEATHER_OTHER = \
    range(30790, 30797)
# Aspecto (mockup 130): Modo's cards and Color de acento's swatches, lists this window fills
MODE_PICKER, ACCENT_PICKER = 2407, 2408
SECTION_OF_ROW = {MODE_PICKER: "display", ACCENT_PICKER: "display", CLOCK: "display", SCREENSAVER: "display",
                  DELAY: "display", WEATHER: "display"}
# Mis servicios: a row per service, in kodyfin.providers.SERVICES' order (script-kodyfin-settings.xml's
# 2501 on), and Mostrar alquiler y compra
SERVICE_ROWS = dict(zip(range(2501, 2501 + len(providers.SERVICES)), (entry.key for entry in providers.SERVICES)))
RENT_BUY = 2520

# Inicio's Tu resumen (Kodyfin Wrapped, resources/lib/wrappedview.py): a row per summary offered, the year's
# first in December; OK opens its cards
WRAPPED_ROWS = (2230, 2231)
WRAPPED_REST = 0.5  # s the focus rests on one before its cards are made ahead

# The sections: (id, label string, icon in media/settings/section-*.png)
SECTION_ROWS = (("accounts", 31294, "account"), ("playback", 31295, "play"), ("home", 10000, "home"),
                ("services", 31953, "services"), ("apps", 31431, "apps"), ("games", 31870, "games"),
                ("display", 31296, "screen"), ("kodi", 31281, "kodi"), ("android", 31450, "android"),
                ("about", 31297, "about"))
# Sections that leave Kodyfin for other screens: their arrow (Ajustes de Kodi, Ajustes de Android)
EXTERNAL = ("kodi", "android")

# Kodi's action ids
LEFT_ACTION, RIGHT_ACTION, PREVIOUS_MENU, NAV_BACK = 1, 2, 10, 92

# The plugin's strings (resources/language)
# (30267 to 30269 named the first draft's skip choices, before the skips' own from 30340)
(SETTINGS, KEY_SET, NO_KEY, ALL_LIBRARIES, SOME_LIBRARIES, SUBTITLES_FOREIGN, SUBTITLES_ALWAYS, _, _, _,
 CLOCK_24, CLOCK_12, CLOCK_HIDDEN, MINT, BLUE, LAVENDER, AMBER, DIM, BLACK, COVERS,
 QC_HEADING, QC_TEXT, QC_OFF, QC_UNREACHABLE, QC_EXPIRED, HELLO, SIGN_OUT_QUESTION, SIGNED_OUT, KEY_SAVED,
 KEY_REFUSED, KEY_UNCHECKED, NOT_SIGNED_IN) = range(30260, 30292)
# The Saltos choices' names (kodyfin.preferences.skip_label's keys)
SKIP_STRINGS = {"intro_skip.binge": 30340, "intro_skip.binge.row": 30341, "intro_skip.ask": 30342,
                "intro_skip.auto": 30343, "intro_skip.off": 30344, "recap_skip.recent": 30345,
                "recap_skip.ask": 30342, "recap_skip.auto": 30343, "recap_skip.off": 30344,
                "next_countdown.5": 30346, "next_countdown.10": 30347, "next_countdown.15": 30348,
                "next_countdown.off": 30349, "film_end.show": 30350, "film_end.hide": 30351}
ADDRESS = 30101  # Dirección de Jellyfin
TMDB_HEADING = 30111
# The skin's strings
USER_LABEL, SIGN_IN_LABEL, USER_HELP, SIGN_IN_HELP = 31311, 31312, 31313, 31323
LIBRARIES_HEADING, AUDIO_LABEL, STARTS_AFTER, FORMAT_LABEL, ACCENT_LABEL = 31317, 31321, 31333, 31335, 31337
# The Saltos rows' names, the select dialog's heading
SKIP_HEADINGS = {"intro_skip": 31327, "recap_skip": 31410, "next_countdown": 31329, "film_end": 31412}
# Kodi's strings
FORCED_ONLY, MEDIA_DEFAULT, ORIGINAL, NONE, INTERFACE, SIGN_OUT_LABEL, CANCEL, MINUTES = (13207, 307, 308, 231,
                                                                                         309, 20126, 222, 14044)
SUBTITLES_LABEL, SCREENSAVER_LABEL = 287, 360
# The looks' names (kodyfin.palette's modes and accents)
DARK_MODE, BLACK_MODE, LIGHT_MODE, CORAL, PINK, LIME, NEUTRAL = range(30380, 30387)
MODE_NAMES = {"dark": DARK_MODE, "black": BLACK_MODE, "light": LIGHT_MODE}
ACCENT_NAMES = {"mint": MINT, "blue": BLUE, "lavender": LAVENDER, "amber": AMBER, "coral": CORAL, "pink": PINK,
                "lime": LIME, "neutral": NEUTRAL}
SCREENSAVER_NAMES = {"screensaver.kodyfin": COVERS, "screensaver.xbmc.builtin.dim": DIM,
                     "screensaver.xbmc.builtin.black": BLACK}
QUICK_CONNECT_POLL = 2  # s


def failure():
    """The traceback of the error being handled. traceback is imported only then: with _colorize it
    cost the window's opening 25 to 47 ms on the PC (several times that on the TV)."""
    import traceback

    return traceback.format_exc()


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-settings: " + message, level)


def rpc(method, **params):
    request = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params}
    reply = json.loads(xbmc.executeJSONRPC(json.dumps(request)))
    if "error" in reply:
        raise RuntimeError("{}: {}".format(method, reply["error"]))
    return reply.get("result")


def kodi_setting(name, default=None):
    try:
        return rpc("Settings.GetSettingValue", setting=name)["value"]
    except Exception as error:  # a setting this Kodi lacks
        log("{}: {}".format(name, error), xbmc.LOGWARNING)
        return default


def size_text(total):
    """A size as the household reads it: 350 MB, 1,2 GB (the locale's decimal mark)."""
    mark = xbmc.getRegion("decimal") or ","
    if total >= 1000 ** 3:
        return "{:.1f} GB".format(total / 1000.0 ** 3).replace(".", mark)
    return "{} MB".format(max(1, int(round(total / 1000.0 ** 2)))) if total else "0 MB"


def set_kodi_setting(name, value):
    try:
        rpc("Settings.SetSettingValue", setting=name, value=value)
        return True
    except Exception as error:
        log("{}: {}".format(name, error), xbmc.LOGWARNING)
        return False


def skin_bool(name, on):
    xbmc.executebuiltin("Skin.SetBool({})".format(name) if on else "Skin.Reset({})".format(name))


def has_setting(name):
    return "Skin.HasSetting({})".format(name)


NO_CLOCK = has_setting("kodyfin.noclock")
HAS_SETUP = "System.HasAddon({})".format(SETUP)


def kodi_string(string_id):
    return xbmc.getLocalizedString(string_id)


def service():
    """service.kodyfin, for its switches; None where it is not installed."""
    try:
        return xbmcaddon.Addon(SERVICE)
    except Exception:
        return None


def service_bool(key, default=True):
    """One of the service's switches, as the service reads them (default: where the service is
    missing or the switch unknown; most are on unless turned off)."""
    addon = service()
    try:
        return addon.getSettingBool(key) if addon else default
    except (RuntimeError, TypeError):
        return default


def set_service_bool(key, on):
    addon = service()
    if addon:
        addon.setSettingBool(key, on)


def language_names():
    """Our names of tracks.LANGUAGES, from the service's strings (Kodi 21 has none of its own)."""
    try:
        service = xbmcaddon.Addon(SERVICE)
    except Exception:  # the service is not installed: Kodi's English names show
        return {}
    names = {key: service.getLocalizedString(32100 + offset) for offset, key in enumerate(tracks.LANGUAGES)}
    return {key: name for key, name in names.items() if name}


def texts(addon):
    string = addon.getLocalizedString
    return preferences.Texts(
        languages=language_names(), original=kodi_string(ORIGINAL), media_default=kodi_string(MEDIA_DEFAULT),
        interface=kodi_string(INTERFACE), forced=kodi_string(FORCED_ONLY), none=kodi_string(NONE),
        foreign=string(SUBTITLES_FOREIGN), always=string(SUBTITLES_ALWAYS),
        skips={key: string(string_id) for key, string_id in SKIP_STRINGS.items()}, all_libraries=string(ALL_LIBRARIES),
        some_libraries=string(SOME_LIBRARIES), minutes=kodi_string(MINUTES))


def profile_path(addon, *parts):
    return os.path.join(xbmcvfs.translatePath(addon.getAddonInfo("profile")), *parts)


def read_json(path):
    try:
        with open(path, encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


def forget_user(addon):
    """What the plugin kept for the user who leaves: the rows' caches and the daily rows. Inicio
    then loads everything again for the new one (kodyfin.refresh, kodyfin.watched)."""
    preferences.forget_user_files(profile_path(addon))
    stamp = str(int(time.time()))
    for key in ("kodyfin.refresh", "kodyfin.watched", "kodyfin.libraries"):
        HOME.setProperty(key, stamp)


def reload_rows():
    """Inicio's rows load again (kodyfin.watched) after Mis servicios changed: the titles of a service
    switched off, or rentals once they no longer count, leave them at once (kodyfin.outside.kept); one
    switched on brings its titles with the service's next pass of the daily rows, within the hour. Seguir
    viendo too (kodyfin.refresh), whose other services' cards follow Mis servicios at once."""
    HOME.setProperty("kodyfin.watched", str(int(time.time())))
    reload_continue()


def reload_continue():
    """Seguir viendo loads again (kodyfin.refresh in its path): its other services' cards came or went
    (nolock: no GUI lock)."""
    nolock.HOME.setProperty("kodyfin.refresh", "{:.3f}".format(time.time()))


def tv_apps(addon):
    """The TV's apps ({package: label}) as Kodi lists them now (androidapp://), noted for the plugin's pages
    (kodyfin.providers' cache); None on the computer, or when Kodi cannot list them. Asked in a thread
    (SettingsWindow.ask_apps): no GUI lock."""
    if not nolock.holds("System.Platform.Android"):
        return None
    try:
        files = (rpc("Files.GetDirectory", directory="androidapp://sources/apps/", media="files") or {}).get("files")
    except RuntimeError as error:
        log("apps: {}".format(error), xbmc.LOGWARNING)
        return None
    installed = providers.installed_apps(files)
    if installed:
        try:
            providers.merge(profile_path(addon, providers.FILENAME), apps={"at": int(time.time()), "installed": installed})
        except OSError as error:
            log("apps: {}".format(error), xbmc.LOGWARNING)
    return installed or None


def client(addon, token=None):
    """A Jellyfin client with the plugin's login; token="" for one that signs in."""
    return jellyfin.Client(addon.getSetting("server_url"), addon.getSetting("token") if token is None else token,
                           addon.getSetting("user_id"), addon.getSetting("device_id") or "kodyfin", device="Kodi",
                           version=addon.getAddonInfo("version"), timeout=10)


class SettingsWindow(xbmcgui.WindowXML):

    def start(self, section=None, row=None, position=None, covered=False):
        """section and row: where to open; position: the choice to select in a picker row;
        covered: under the cover of a change of look, which goes once that row has the focus."""
        self.addon = xbmcaddon.Addon(PLUGIN)
        # Kodyfin Wrapped's cards made ahead (prepare_wrapped) and opened (show_wrapped) share their pages' stamp, so
        # OK finds them made; a new one after each opening, as each opening of a page asks a path of its own
        self.wrapped_stamp, self.wrapped_rest = int(time.time()), None
        self.words = texts(self.addon)
        self.section, self.row, self.position = section, row, position
        # When to lift the cover (covered): once the row has the focus, and in any case after a few
        # seconds, should it never get it
        self.uncover_at = time.monotonic() + 5 if covered else None
        self.uncover = covered
        self.leave_at = None  # when to leave for a new look, once the cover is up
        self.show_again = time.monotonic() + SHOW_AGAIN  # when to ask Kodi again to show it, unseen
        self.window_id = None
        self.seen = False
        self.covered = False  # another window is over it: its values may change meanwhile
        self.next_check = 0.0  # when to look again for a skin reloaded under the window
        self.shown_section = section
        self.created = time.monotonic()
        self.leaving = False
        self.reload_at = None  # (section, row, position) to open again on, once a new look is in
        self.theme = None  # that look's colour theme
        self.focus_at = None  # (row, time): focus a row once its section shows
        self.views = None
        self.asking_logos = False
        self.done = []  # results of threads, applied by tick in the window's thread
        self.lock = threading.Lock()
        # The TV's apps, for Mis servicios' defaults (None: the computer): as the service last noted them,
        # then as Kodi lists them now, asked in a thread (tick applies them). On Android that listing costs
        # a binder call per installed package once Kodi has dropped its list (at each return to the front),
        # and Ajustes waited for it before it showed
        self.apps = providers.installed_of(providers.load(profile_path(self.addon, providers.FILENAME)))
        threading.Thread(target=self.ask_apps, name="kodyfin-settings-apps").start()
        # What the window shows, so refresh (after every click) writes only what changed: each window
        # property waited for the frame Kodi was drawing, and each list call goes through Kodi's door,
        # which slows every frame while calls wait, as a section's rows rise into view
        self.values = {}  # kodyfin.set.<key>: value, as last set
        self.marked = None  # (mode, accent) the pickers mark
        self.apps_listed = None  # what the apps row lists

    # ----- Kodi's callbacks -----------------------------------------------------------------

    def onInit(self):
        self.next_check = time.monotonic() + 1
        self.window_id = xbmcgui.getCurrentWindowId()
        HOME.setProperty("kodyfin.settings.window", str(self.window_id))
        # Ajustes is the place on show. Opened from the rail, the focus comes in from its icon (the skin's
        # onload put it there) to the first section, where Ajustes opens (the user, 1 December 2026: "en
        # ajustes, a la primera de ajustes"); Left goes back to the icon (through resources/lib/nolock.py:
        # no GUI lock, as Kodi draws the window opening)
        nolock.HOME.setProperty("kodyfin.rail.place", "settings")
        on_rail = nolock.home_property("kodyfin.rail.stay") == "settings"
        if on_rail:
            nolock.HOME.clearProperty("kodyfin.rail.stay")
        if nolock.home_property("kodyfin.rail.going"):  # a rest's switch: the page fades in now
            nolock.HOME.clearProperty("kodyfin.rail.going")
        sections = self.getControl(SECTIONS)
        if sections.size() == 0:
            items = []
            for section, label, icon in self.sections():
                item = xbmcgui.ListItem(kodi_string(label), offscreen=True)
                item.setProperties({"id": section, "icon": icon, "external": "true" if section in EXTERNAL else ""})
                items.append(item)
            sections.addItems(items)
        self.fill_pickers()
        wanted, row = HOME.getProperty("kodyfin.settings.section") or self.section, self.row
        HOME.clearProperty("kodyfin.settings.section")
        if wanted:
            self.show_section(wanted, row, self.position)
            self.section = self.row = self.position = None
        elif on_rail:
            sections.selectItem(0)
            self.setFocusId(SECTIONS)
        elif self.focus() in (0, OPENING):
            # Kodi focused the opening's button (OPENING) before onInit filled the sections
            self.setFocusId(SECTIONS)
        self.refresh()

    def focus(self):
        try:
            return self.getFocusId()
        except RuntimeError:
            return 0

    @staticmethod
    def sections():
        """The sections in the boards' order. Ajustes de Android only where it opens something: on
        Android, or on the computer with the companion's files stood in for (tools/dev.py apps)."""
        android = xbmc.getCondVisibility("System.Platform.Android") or os.path.isdir(
            os.path.join(xbmcvfs.translatePath("special://profile/addon_data/{}/".format(PLUGIN)), apps.DEV_FOLDER))
        return [row for row in SECTION_ROWS if row[0] != "android" or android]

    def onAction(self, action):
        action_id = action.getId()
        if getattr(self, "moving", None):
            # A tile of Aplicaciones moves: Left and Right move it, Back puts it back
            if action_id == LEFT_ACTION:
                self.move_step(-1)
            elif action_id == RIGHT_ACTION:
                self.move_step(1)
            elif action_id in (PREVIOUS_MENU, NAV_BACK):
                self.drop_moving(keep=False)
            return
        if action_id in (PREVIOUS_MENU, NAV_BACK):
            # Back from the sections reaches the rail, on Ajustes, and Back on the rail returns to the
            # sections, as Right does; from a pane, to the sections. Ajustes is left from the rail.
            if self.focus() == SECTIONS:
                self.setFocusId(RAIL_AJUSTES)
            else:
                self.setFocusId(SECTIONS)
        elif action_id in (LEFT_ACTION, RIGHT_ACTION) and self.focus() == APPS_ROW:
            self.place_app_caption()

    def onClick(self, control_id):
        try:
            self.click(control_id)
        except Exception:
            log(failure(), xbmc.LOGERROR)

    def click(self, control_id):
        if control_id == SECTIONS:
            self.enter()
        elif control_id == USER:
            self.sign_in()
        elif control_id == SIGN_OUT:
            self.sign_out()
        elif control_id == TMDB_KEY:
            self.tmdb_key()
        elif control_id == GEMINI_KEY:
            self.gemini_key()
        elif control_id == AI_SWITCH:
            self.flip("ai_on")  # the service asks Gemini, or folds the row away, within a minute
        elif control_id == FILLER_SKIP:
            self.flip("filler_skip")  # the next episode that starts goes past the filler
        elif control_id == WIZARD:
            # Its window opens over Ajustes, which comes back as it closes
            xbmc.executebuiltin("RunScript({},menu)".format(SETUP))
        elif control_id == TRAKT_ACCOUNT:
            traktlogin.connect()  # connected: another account, or the same one again
        elif control_id == TRAKT_HISTORY:
            set_service_bool("trakt_sync", not service_bool("trakt_sync", default=False))
        elif control_id == TRAKT_DISCONNECT:
            if traktlogin.disconnect():
                self.setFocusId(TRAKT_ACCOUNT)  # its row hides
        elif control_id == TRAKT_APP:
            traktlogin.ask_client_id(self.addon)
        elif control_id in ROW_SWITCHES:
            self.flip("row_" + ROW_SWITCHES[control_id])  # the skin follows in refresh()
        elif control_id == LIBRARIES:
            self.pick_libraries()
        elif control_id in WRAPPED_ROWS:
            self.show_wrapped(WRAPPED_ROWS.index(control_id))
        elif control_id in GRID_LIBRARIES:
            self.pick_grid_libraries(GRID_LIBRARIES[control_id])
        elif control_id == LESS_MOTION:
            self.flip("less_motion")  # the skin follows in refresh()
        elif control_id == RECENT_SEARCHES:
            suggest.write(profile_path(self.addon, suggest.FILENAME), [])  # Buscar opens without them
            log("recent searches cleared")
        elif control_id in SERVICE_ROWS:
            self.flip_service(SERVICE_ROWS[control_id])
            reload_rows()
        elif control_id == RENT_BUY:
            self.flip("rent_buy")
            reload_rows()
        elif control_id == AUDIO:
            self.pick_audio()
        elif control_id == SUBTITLES:
            self.pick_subtitles()
        elif control_id in SERVICE_SWITCHES:
            key = SERVICE_SWITCHES[control_id]
            set_service_bool(key, not service_bool(key))
        elif control_id in SKIP_ROWS:
            self.pick_skip(SKIP_ROWS[control_id])
        elif control_id == SCREENSAVER:
            self.pick_screensaver()
        elif control_id == DELAY:
            self.pick_delay()
        elif control_id == CLOCK:
            self.pick_clock()
        elif control_id == WEATHER:
            self.pick_weather()
        elif control_id == MODE_PICKER:
            self.pick_look(control_id, mode=preferences.MODES[self.getControl(control_id).getSelectedPosition()])
        elif control_id == ACCENT_PICKER:
            self.pick_look(control_id, accent=preferences.ACCENTS[self.getControl(control_id).getSelectedPosition()])
        elif control_id == APPS_ROW:
            self.app_chosen()
        elif control_id == APP_MOVE:
            self.start_moving()
        elif control_id == APP_REMOVE:
            self.remove_app()
        elif control_id == APPS_JOIN:
            self.flip("apps_join")  # the service reads it at its next look at the apps
        elif control_id == CONTINUE_SERVICES:
            self.flip("continue_services")
            reload_continue()
        elif control_id == APP_HOLDER:
            self.drop_moving(keep=True)
        elif control_id == SEND_GAMES:
            xbmc.executebuiltin("ActivateWindow({})".format(SEND_GAMES_DIALOG))  # over Ajustes, back to it
        elif control_id == PHONE_ROW:
            nolock.HOME.setProperty("kodyfin.sendgames.for", PHONE_FLAVOR)  # a builtin, run before the dialog opens
            xbmc.executebuiltin("ActivateWindow({})".format(SEND_GAMES_DIALOG))
        elif control_id == PAD_ROW:
            xbmc.executebuiltin("ActivateWindow({})".format(PAD_DIALOG))
        elif control_id == BUTTONS_ROW:
            xbmc.executebuiltin("ActivateWindow(gamecontrollers)")
        elif control_id == AUTOSAVE:
            set_kodi_setting("gamesgeneral.enableautosave", not kodi_setting("gamesgeneral.enableautosave", True))
        elif control_id == REWIND:
            on = not kodi_setting("gamesgeneral.enablerewind", False)
            if on:
                set_kodi_setting("gamesgeneral.rewindtime", REWIND_SECONDS)
            set_kodi_setting("gamesgeneral.enablerewind", on)
        elif control_id == GAMES_SPACE:
            self.games_by_size()
        elif control_id == N64_ROW:
            string = self.addon.getLocalizedString
            xbmcgui.Dialog().textviewer(string(N64_HEADING), string(N64_TEXT))
        # Entering a section changes nothing it shows; a window opened from it (Kodi's settings, Acerca
        # de) brings a refresh as Ajustes is back on show (tick)
        if not self.leaving and control_id != SECTIONS:
            self.refresh()

    # ----- the window's place -------------------------------------------------------------

    def current_section(self):
        return xbmc.getInfoLabel("Container({}).ListItem.Property(id)".format(SECTIONS))

    def enter(self):
        """OK on a section: into its settings; Ajustes de Kodi opens Kodi's hub, Acerca de its dialog."""
        section = self.current_section()
        if section in PANES:
            self.setFocusId(PANES[section])
        elif section == "kodi":
            xbmc.executebuiltin("ActivateWindow(settings)")
        elif section == "android":
            appsrow.open_android_settings()
        elif section == "about":
            xbmc.executebuiltin("ActivateWindow(1130)")

    def show_section(self, section, row=None, position=None):
        ids = [entry[0] for entry in self.sections()]
        if section in ids:
            self.getControl(SECTIONS).selectItem(ids.index(section))
            self.setFocusId(SECTIONS)  # selecting an item as the window opens leaves no focus
            if row:
                if position is not None and row in (MODE_PICKER, ACCENT_PICKER):
                    self.getControl(row).selectItem(position)
                # The section's rows show a frame later: Kodi focuses no hidden control
                self.focus_at = (row, time.monotonic() + 0.15)

    def leave(self):
        """The window before Ajustes, for a new look (the reload happens under the cover)."""
        self.leaving = True
        self.close()

    def tick(self):
        """Between callbacks: apply what threads brought, focus a row due. False once the window
        should go: it left, Home is active again, or the skin was reloaded under it."""
        with self.lock:
            done, self.done = self.done, []
        for apply in done:
            apply()
        now = time.monotonic()
        if now >= getattr(self, "pad_at", 0.0) and getattr(self, "addon", None) is not None:
            self.pad_at = now + 2  # the pad as the service last read it (every 5 s while Ajustes shows)
            self.show_pad(self.addon)
        if getattr(self, "wrapped_rest", None):
            self.prepare_wrapped(now)
        if self.focus_at and now >= self.focus_at[1]:
            self.setFocusId(self.focus_at[0])
            self.focus_at = None
            if self.uncover:
                # Ajustes is back on the choice: the cover goes once its own opening has played
                self.uncover, self.uncover_at = False, min(self.uncover_at, now + COVER_OUT)
        if self.uncover_at and now >= self.uncover_at:
            self.uncover_at = None
            lift_cover()
        if self.leave_at and now >= self.leave_at:
            # The cover is up: the reload can happen behind it
            self.leave_at = None
            self.leave()
            return False
        # Which window is on show and whether a dialog is up, in one call that takes no GUI lock (where
        # xbmcgui.getCurrentWindowId waited for the frame being drawn, every TICK); before onInit there is no
        # id to ask for, and Window.IsActive(0) would read Home's
        ours, home, dialog = nolock.each("Window.IsActive({})".format(self.window_id) if self.window_id else "false",
                                         "Window.IsActive(home)", "System.HasActiveModalDialog")
        if ours:
            if not self.seen:
                # The preview's dim (Control.HasFocus(100)) starts only on a change Kodi sees
                # after the window opened: this property makes that change
                self.set("ready", "true")
            elif self.covered:
                # Back from a window opened over it (the setup wizard, Kodi's settings): what they
                # changed shows
                self.covered = False
                self.refresh()
            self.seen = True
            return self.still_whole()
        self.covered = self.seen
        if self.leaving:
            return False
        if not self.seen:
            # Kodi refuses to activate a window while a modal dialog is up (the busy dialog of a page
            # loading under the cover): ask again once it has gone
            if now >= self.show_again and not dialog:
                self.show_again = now + SHOW_AGAIN
                self.show()
            return time.monotonic() - self.created < NEVER_SHOWN
        return not home

    def still_whole(self):
        """False once the skin was reloaded under the window (a skin setting changed in Kodi's
        screens, a new skin version): Kodi gives it new, empty controls, so Ajustes leaves and
        run() opens it again on the same section."""
        now = time.monotonic()
        if now < self.next_check or self.leaving:
            return True
        self.next_check = now + RELOAD_CHECK
        if nolock.holds("System.HasVisibleModalDialog"):
            # Container(100) reads the dialog on top, a closing one too (Trakt's code, a select):
            # the sections are looked at once it has gone. A closing dialog counts here as it does for
            # xbmcgui.getCurrentWindowDialogId, which took the GUI lock
            return True
        section = self.current_section()
        if section:
            self.shown_section = section
            return True
        log("the skin was reloaded: opening again")
        self.reload_at = (self.shown_section, None)
        self.leave()
        return False

    def later(self, apply):
        with self.lock:
            self.done.append(apply)

    # ----- what the rows show -------------------------------------------------------------

    def set(self, key, value):
        """A row's value (the window's kodyfin.set.<key>), written only when it changed. Once the window
        has its id (onInit), through a SetProperty builtin naming it, which takes no GUI lock: Kodi runs
        the builtins queued in one go a frame later, where each xbmcgui property write waited for the
        frame being drawn, some seventy of them as the window opened."""
        value = value or ""
        if self.values.get(key) == value:
            return
        self.values[key] = value
        if self.window_id:
            xbmc.executebuiltin(lockfree.set_property("kodyfin.set." + key, value, self.window_id))
        else:
            self.setProperty("kodyfin.set." + key, value)

    def refresh(self):
        addon = self.addon = xbmcaddon.Addon(PLUGIN)  # a fresh copy: settings change elsewhere too
        string = addon.getLocalizedString
        words = self.words
        # The skin's settings kept in step with ours (kodyfin.hiderow.<row> while a row is off,
        # kodyfin.lessmotion), the clock's and whether the setup wizard is there: asked in one call that
        # takes no GUI lock, where getCondVisibility took it for each
        rows_shown = {row: addon.getSettingBool("row_" + row) for row in preferences.ROWS}
        less = addon.getSettingBool("less_motion")
        mirrored = {preferences.HIDE_ROW + row: not shown for row, shown in rows_shown.items()}
        mirrored["kodyfin.lessmotion"] = less
        asked = [has_setting(name) for name in mirrored] + [NO_CLOCK, HAS_SETUP]
        held = dict(zip(asked, nolock.each(*asked)))
        signed_in = bool(addon.getSetting("token") and addon.getSetting("user_id"))
        self.set("signedin", "true" if signed_in else "")
        self.set("userlabel", kodi_string(USER_LABEL if signed_in else SIGN_IN_LABEL))
        self.set("userhelp", kodi_string(USER_HELP if signed_in else SIGN_IN_HELP))
        name = addon.getSetting("user_name")
        self.set("user", name if signed_in else string(NOT_SIGNED_IN))
        if signed_in and not name:
            self.fetch_name()
        self.set("tmdb", string(KEY_SET) if addon.getSetting("tmdb_key").strip() else string(NO_KEY))
        gemini = bool(addon.getSetting("gemini_key").strip())
        self.set("gemini", string(KEY_SET) if gemini else string(NO_KEY))
        self.set("geminikey", "true" if gemini else "")
        self.set("aion", "true" if addon.getSettingBool("ai_on") else "")
        self.set("wizard", self.wizard_value(held[HAS_SETUP]))
        self.show_trakt(addon)
        # Inicio. The skin reads the rows and the motion as its own settings, kept in step here
        for row in preferences.ROWS:
            self.set("row." + row, "true" if rows_shown[row] else "")
        self.set("libraries", self.libraries_value())
        for kind in GRID_LIBRARIES.values():
            self.set("grid." + kind, self.grid_libraries_value(kind))
        self.set("lessmotion", "true" if less else "")
        kept = len(suggest.read(profile_path(addon, suggest.FILENAME)))
        self.set("searches", string(NO_SEARCHES) if not kept else string(ONE_SEARCH) if kept == 1
                 else string(SEARCHES_COUNT).format(count=kept))
        self.summaries = wrappedview.offered()
        for place, row in enumerate(WRAPPED_ROWS):
            label, value, help_text = (wrappedview.row_texts(self.summaries[place], string)
                                       if place < len(self.summaries) else ("", "", ""))
            self.set("wrapped{}".format(place), label)
            self.set("wrapped{}.value".format(place), value)
            self.set("wrapped{}.help".format(place), help_text)
        for name, on in mirrored.items():
            if held[has_setting(name)] != on:
                skin_bool(name, on)
        # Reproducción
        audio = preferences.audio_choice(kodi_setting("locale.audiolanguage", "mediadefault"))
        self.set("audio", preferences.language_name(audio, words))
        language = kodi_setting("locale.subtitlelanguage", "forced_only")
        choice = preferences.subtitle_choice(language, kodi_setting("subtitles.hidesameaudiolanguage", False),
                                             service() is not None and service_bool("auto_subtitles"))
        shown_in = preferences.subtitle_language(language, xbmc.getLanguage(xbmc.ENGLISH_NAME))
        self.set("subtitles", preferences.subtitle_label(choice, shown_in, words))
        self.set("remember", "true" if service_bool("remember_series") else "")
        self.set("aisubtitles", "true" if service_bool("ai_subtitles") else "")
        self.set("stillthere", "true" if service_bool("still_there") else "")
        self.set("sonosnight", "true" if service_bool("sonos_night", False) else "")
        self.set("fillerskip", "true" if addon.getSettingBool("filler_skip") else "")
        for setting, name in SKIP_PROPERTIES.items():
            self.set(name, preferences.skip_label(setting, addon.getSetting(setting), words, row=True))
        # Pantalla
        mode = kodi_setting("screensaver.mode", "") or ""
        self.set("screensaverid", mode)
        self.set("screensaver", self.screensaver_name(mode))
        minutes = kodi_setting("screensaver.time", 5)
        self.set("delay", words.minutes.format(int(minutes or 0)))
        clock = self.clock_choice(held[NO_CLOCK])
        self.set("clock", string({"24": CLOCK_24, "12": CLOCK_12, "hidden": CLOCK_HIDDEN}[clock]))
        self.set("weather", addon.getSetting("weather_city").strip() or string(WEATHER_NETWORK))
        self.mark_pickers()
        # Aplicaciones: the row as it stands (not while a tile moves; listed again only when it
        # changed), and its switches
        self.set("appsjoin", "true" if addon.getSettingBool("apps_join") else "")
        self.set("continueservices", "true" if addon.getSettingBool("continue_services") else "")
        if not getattr(self, "moving", None):
            self.fill_apps(only_changed=True)

        self.show_services(addon)
        self.show_games(addon)

    def show_wrapped(self, place):
        """A summary's cards over Ajustes (Custom_1137_Wrapped.xml), its posters from the server."""
        summaries = getattr(self, "summaries", None) or []
        if place >= len(summaries):
            return
        api = client(self.addon)
        wrappedview.show(summaries[place], self.addon.getLocalizedString, wrappedview.image_of(api),
                         now=self.wrapped_stamp)
        self.wrapped_stamp = int(time.time()) + 1

    def onFocus(self, control_id):
        """A Tu resumen row in focus: its cards are made ahead once the focus has rested a moment (tick)."""
        self.wrapped_rest = (control_id, time.monotonic()) if control_id in WRAPPED_ROWS else None

    def prepare_wrapped(self, now):
        """The cards of the row the focus rests on, published ahead of OK (wrappedview.prepare), once."""
        control_id, since = self.wrapped_rest
        if now - since < WRAPPED_REST:
            return
        self.wrapped_rest = None
        place, summaries = WRAPPED_ROWS.index(control_id), getattr(self, "summaries", None) or []
        if place < len(summaries) and getattr(self, "addon", None) is not None:
            wrappedview.prepare(summaries[place], self.addon.getLocalizedString, wrappedview.image_of(
                client(self.addon)), now=self.wrapped_stamp)

    def show_games(self, addon):
        """Juegos: the pad (service.kodyfin's kodyfin.pad, lock-free), Kodi's game settings, the space taken
        (measured once a window, in a thread)."""
        self.show_pad(addon)
        self.set("autosave", "true" if kodi_setting("gamesgeneral.enableautosave", True) else "")
        self.set("rewind", "true" if kodi_setting("gamesgeneral.enablerewind", False) else "")
        if not getattr(self, "measuring", False):
            self.measuring = True
            self.set("gamesspace", addon.getLocalizedString(NOT_MEASURED))

            def measure():
                from kodyfin import games
                total = 0
                for folder in (games.library_root(xbmcvfs.translatePath), xbmcvfs.translatePath(GAME_SAVES)):
                    for base, _, names in os.walk(folder):
                        for name in names:
                            try:
                                total += os.path.getsize(os.path.join(base, name))
                            except OSError:
                                continue
                self.later(lambda: self.set("gamesspace", size_text(total)))
            threading.Thread(target=measure, name="kodyfin-settings-games").start()

    def games_by_size(self):
        """Espacio ocupado: the games biggest first, each with its size, system and when it was last played;
        one chosen is deleted as from its item menu (gamespage.delete_game: our confirm dialog first), and the
        list comes back without it."""
        from resources.lib import gamespage
        string = self.addon.getLocalizedString
        while True:
            entries = gamespage.by_size(string)
            if not entries:
                break
            items = [xbmcgui.ListItem(title, detail, offscreen=True) for _, title, detail in entries]
            chosen = xbmcgui.Dialog().select(string(gamespage.BY_SIZE), items, useDetails=True)
            if chosen < 0:
                break
            if gamespage.delete_game(entries[chosen][0]):
                self.measuring = False  # measured again as Ajustes shows it
        self.measuring = False

    def show_pad(self, addon):
        name = xbmc.getInfoLabel("Window(Home).Property(kodyfin.pad)")
        known = xbmc.getInfoLabel("Window(Home).Property(kodyfin.pad.known)") == "1"
        self.set("pad", name or (addon.getLocalizedString(NO_PAD) if known else ""))

    def show_services(self, addon):
        """Mis servicios: each service's switch (kodyfin.providers.chosen) and logo (TMDb's, w92, asked
        once in a thread when the plugin has none), and Mostrar alquiler y compra."""
        chosen = providers.chosen(providers.parse_choices(addon.getSetting("services")), self.apps)
        for entry in providers.SERVICES:
            self.set("service." + entry.key, "true" if entry.key in chosen else "")
        self.set("rentbuy", "true" if addon.getSettingBool("rent_buy") else "")
        logos = providers.logos_of(providers.load(profile_path(addon, providers.FILENAME)))
        if logos:
            for entry in providers.SERVICES:
                self.set("logo." + entry.key, providers.logo_url(providers.service_logo(entry, logos),
                                                                 providers.LOGO_SIZE_LARGE))
        elif not self.asking_logos and addon.getSetting("tmdb_key").strip():
            self.asking_logos = True
            key, path = addon.getSetting("tmdb_key").strip(), profile_path(addon, providers.FILENAME)

            def ask():
                client = tmdb.Client(key, timeout=10)
                try:
                    providers.merge(path, logos=providers.catalog(client.providers("movie"), client.providers("tv")))
                except (tmdb.TmdbError, ValueError, OSError) as error:
                    log("logos: {}".format(error), xbmc.LOGWARNING)
                    return
                finally:
                    client.close()
                self.later(lambda: self.show_services(xbmcaddon.Addon(PLUGIN)))
            threading.Thread(target=ask, name="kodyfin-settings-logos").start()

    def ask_apps(self):
        """The TV's apps as Kodi lists them now (tv_apps, in this thread): Mis servicios follows them once
        they come, should they differ from the ones noted."""
        try:
            listed = tv_apps(self.addon)
        except Exception:  # a thread's error must not go unseen, nor end Ajustes
            log(failure(), xbmc.LOGWARNING)
            return
        if listed is not None and listed != self.apps:
            self.later(lambda: self.take_apps(listed))

    def take_apps(self, listed):
        self.apps = listed
        self.show_services(self.addon)

    def flip_service(self, key):
        """A service's switch: from then on it stays as the user set it, whatever apps the TV has."""
        choices = providers.parse_choices(self.addon.getSetting("services"))
        choices[key] = key not in providers.chosen(choices, self.apps)
        self.addon.setSetting("services", providers.format_choices(choices))

    # ----- Aplicaciones (boards L23 and L24) ------------------------------------------------

    def app_item(self, tile):
        item = xbmcgui.ListItem(tile.label, offscreen=True)
        art = appsrow.tile_art(tile, small=True)
        if art.get("surface") == appsrow.SURFACE:
            art["surface"] = SMALL_SURFACE
        item.setArt(art)
        item.setProperties(appsrow.tile_labels(tile))
        item.setProperties({"package": tile.package,
                            "new": "true" if tile.new else "", "last": "true" if tile.last else ""})
        return item

    def add_item(self):
        """Añadir app, the row's last tile: its dashed line, a plus and its name."""
        item = xbmcgui.ListItem(self.addon.getLocalizedString(appsrow.ADD_APP_LABEL), offscreen=True)
        item.setArt({"surface": "apps/add.png", "icon": "apps/plus.png"})
        item.setProperties({"package": ADD_APP, "name": item.getLabel()})
        return item

    def fill_apps(self, select=None, only_changed=False):
        """The row in the list, Añadir app last; select: the package to put the list on. only_changed:
        nothing is done when the row would list what it lists (refresh, after every click: the list
        given all its items again took a dozen calls through Kodi's door)."""
        state = appsrow.load()
        tiles = apps.tiles(state)
        listed = [(tile, sorted(appsrow.tile_art(tile, small=True).items())) for tile in tiles]
        if only_changed and listed == self.apps_listed:
            return
        self.app_tiles, self.apps_listed = tiles, listed
        row = self.getControl(APPS_ROW)
        current = select or xbmc.getInfoLabel("Container({}).ListItem.Property(package)".format(APPS_ROW))
        row.reset()
        row.addItems([self.app_item(tile) for tile in self.app_tiles] + [self.add_item()])
        packages = [tile.package for tile in self.app_tiles] + [ADD_APP]
        if current in packages:
            row.selectItem(packages.index(current))
        self.set("appscount", self.addon.getLocalizedString(APPS_COUNT).format(n=len(self.app_tiles)))
        self.place_app_caption()

    def selected_app(self):
        return xbmc.getInfoLabel("Container({}).ListItem.Property(package)".format(APPS_ROW))

    def place_app_caption(self):
        """The caption under the tile in focus: its name and place; how it moves while it moves."""
        try:
            position = int(xbmc.getInfoLabel("Container({}).Position".format(APPS_ROW)) or 0)
        except ValueError:
            position = 0
        self.getControl(APP_CAPTION).setPosition(APP_LEFT + position * APP_STEP + APP_TILE // 2 - CAPTION_WIDTH // 2,
                                                 CAPTION_TOP)
        package = self.selected_app()
        tiles = getattr(self, "app_tiles", [])
        names = [tile.package for tile in tiles]
        if package in names:
            tile = tiles[names.index(package)]
            caption = self.addon.getLocalizedString(APP_CAPTION_TEXT).format(name=tile.label, n=names.index(package) + 1,
                                                                             total=len(tiles))
            if not apps.removable(package):
                caption += " · " + kodi_string(31447)
        else:
            caption = ""
        self.set("appcaption", caption)

    def app_chosen(self):
        """OK on a tile: Mover or Quitar de Inicio (never the Play Store); on Añadir app, the TV's other apps."""
        package = self.selected_app()
        if package == ADD_APP:
            self.add_app()
            return
        if not package:
            return
        string = self.addon.getLocalizedString
        choices = [("move", string(appsrow.MOVE), "move", string(appsrow.MOVE_NOTE))]
        if apps.removable(package):
            choices.append(("remove", string(appsrow.REMOVE), "minus", string(appsrow.REMOVE_NOTE)))
        names = [tile.package for tile in self.app_tiles]
        label = self.app_tiles[names.index(package)].label if package in names else package
        picked = appsrow.ask(label, [choice[1:] for choice in choices])
        if picked is None:
            return
        # The menu's dialog is still fading out: Container(2601) would read it, so the tile is named
        if choices[picked][0] == "move":
            self.start_moving(package)
        else:
            self.remove_app(package)

    def remove_app(self, package=None):
        package = package or self.selected_app()
        if not package or package == ADD_APP or not apps.removable(package):
            return
        names = [tile.package for tile in self.app_tiles]
        index = names.index(package) if package in names else 0
        appsrow.remove(package)
        rest = [name for name in names if name != package]
        self.fill_apps(select=rest[min(index, len(rest) - 1)] if rest else ADD_APP)

    def add_app(self):
        """Añadir app (board L24): the TV's other apps, with their pictures; OK adds the one chosen at the
        end of the household's apps."""
        state = appsrow.load()
        choices = apps.addable(state)
        string = self.addon.getLocalizedString
        if not choices:
            xbmcgui.Dialog().notification("Kodyfin", string(appsrow.NOTHING_TO_ADD), xbmcgui.NOTIFICATION_INFO, 3000,
                                          False)
            return
        picked = appsrow.choose_app(choices, string(appsrow.ADD_EYEBROW).format(n=len(choices)).upper(),
                                    string(appsrow.ADD_HEADING))
        if picked is not None:
            appsrow.add(choices[picked].package)
            self.fill_apps(select=choices[picked].package)

    def start_moving(self, package=None):
        """Mover in Ajustes: the hidden 2609 takes the focus, so Left and Right move the tile."""
        package = package or self.selected_app()
        names = [tile.package for tile in getattr(self, "app_tiles", [])]
        if package not in names:
            return
        self.moving = {"package": package, "order": names, "from": names.index(package), "at": names.index(package)}
        self.set("moving", "true")
        self.set("appcaption", kodi_string(31441))
        self.setFocusId(APP_HOLDER)

    def move_step(self, offset):
        moving = self.moving
        target = moving["at"] + offset
        if not 0 <= target < len(moving["order"]):
            return
        order = moving["order"]
        order[moving["at"]], order[target] = order[target], order[moving["at"]]
        tiles = {tile.package: tile for tile in self.app_tiles}
        row = self.getControl(APPS_ROW)
        for place in (moving["at"], target):
            fresh = self.app_item(tiles[order[place]])
            item = row.getListItem(place)
            item.setLabel(fresh.getLabel())
            for key in ("thumb", "icon", "surface"):
                item.setArt({key: fresh.getArt(key)})
            for key in ("package", "name", "title", "new", "last"):
                item.setProperty(key, fresh.getProperty(key))
        moving["at"] = target
        row.selectItem(target)
        self.place_app_caption()
        self.set("appcaption", kodi_string(31441))

    def drop_moving(self, keep):
        """OK: the tile stays where it is (the row's file and Inicio's row); Back: as it was."""
        moving, self.moving = self.moving, None
        self.set("moving", "")
        if keep and moving["at"] != moving["from"]:
            appsrow.move(moving["package"], moving["at"])
        self.fill_apps(select=moving["package"])
        self.setFocusId(APPS_ROW)

    def wizard_value(self, installed):
        """"Terminado" once the setup wizard went through every step, else "Sin terminar"; installed:
        whether it is (HAS_SETUP)."""
        if not installed:
            return ""
        state = wizard.read_state(xbmcvfs.translatePath("special://profile/addon_data/{}/".format(SETUP)))
        return self.addon.getLocalizedString(WIZARD_DONE if wizard.finished(state) else WIZARD_UNFINISHED)
    def show_trakt(self, addon):
        """The Trakt rows (mockups 80 and 82): traktstate connected, lost (Trakt no longer took
        the token's renewal: OK connects again) or empty; the account's name or Sin conectar; the
        sync's switch; whether the app's Client ID is set."""
        string = addon.getLocalizedString
        account = trakt.read_account(traktlogin.folder())
        state = ("lost" if account.get("lost") else "connected") if account else ""
        self.set("traktstate", state)
        self.set("trakt", trakt.name_of(account) if account else string(traktlogin.NOT_CONNECTED))
        self.set("traktsync", "true" if service_bool("trakt_sync", default=False) else "")
        self.set("traktapp", string(traktlogin.ID_SET if addon.getSetting("trakt_client_id").strip()
                                    else traktlogin.ID_NOT_SET))

    def fetch_name(self):
        """The user's name, once, from the server (Quick Connect stores it; a dev login does not)."""
        if getattr(self, "fetching", False):
            return
        self.fetching = True

        def fetch():
            try:
                name = client(self.addon).me().get("Name") or ""
            except jellyfin.JellyfinError as error:
                log("user: {}".format(error), xbmc.LOGWARNING)
                return
            if name:
                self.addon.setSetting("user_name", name)
                self.later(lambda: self.set("user", name))

        threading.Thread(target=fetch, name="kodyfin-settings-user").start()

    def screensaver_name(self, mode):
        if not mode:
            return kodi_string(NONE)
        if mode in SCREENSAVER_NAMES:
            return self.addon.getLocalizedString(SCREENSAVER_NAMES[mode])
        return xbmc.getInfoLabel("System.AddonTitle({})".format(mode)) or mode

    def clock_choice(self, hidden=None):
        """hidden: whether the skin hides the clock (NO_CLOCK), when the caller has asked it already."""
        regional_24 = "%H" in xbmc.getRegion("time")
        if hidden is None:
            hidden = nolock.holds(NO_CLOCK)
        return preferences.clock_choice(kodi_setting("locale.use24hourclock", "regional"), hidden, regional_24)

    def libraries(self):
        """Inicio's libraries in server order: from the plugin's copy of the user's libraries, else
        the server."""
        if self.views is None:
            views = read_json(profile_path(self.addon, "pages", "views.json"))
            if views is None and self.addon.getSetting("token"):
                try:
                    views = client(self.addon).views()
                except jellyfin.JellyfinError as error:
                    log("libraries: {}".format(error), xbmc.LOGWARNING)
            self.views = views or []
        return rows.shown_libraries(self.views)

    def libraries_value(self):
        shown = self.libraries()
        hidden = set(preferences.hidden_ids(self.addon.getSetting("hidden_libraries")))
        visible = [library for library in shown if library.id not in hidden]
        return preferences.libraries_label(len(visible), len(shown), self.words) if shown else ""

    # ----- the rows' actions --------------------------------------------------------------

    def flip(self, setting):
        on = not self.addon.getSettingBool(setting)
        self.addon.setSettingBool(setting, on)
        return on

    def choose(self, heading, labels, current):
        """Our select dialog (mockup 55), the value in use checked. The index chosen, or None."""
        chosen = xbmcgui.Dialog().select(heading, labels, preselect=current if current is not None else -1)
        return None if chosen < 0 else chosen

    def pick_libraries(self):
        shown = self.libraries()
        if not shown:
            return
        hidden = set(preferences.hidden_ids(self.addon.getSetting("hidden_libraries")))
        chosen = xbmcgui.Dialog().multiselect(kodi_string(LIBRARIES_HEADING), [library.name for library in shown],
                                              preselect=[i for i, library in enumerate(shown) if library.id not in hidden])
        if chosen is None:
            return
        left_out = [library.id for i, library in enumerate(shown) if i not in chosen]
        self.addon.setSetting("hidden_libraries", preferences.stored_ids(left_out))
        HOME.setProperty("kodyfin.libraries", str(int(time.time())))  # Inicio's Bibliotecas loads again

    def grid_libraries(self, kind):
        """The libraries Películas (kind movies) or Series can merge: every one of that kind but those
        Kodyfin never shows, whatever Inicio shows; Anime and Documentales draw on every one."""
        return [library for library in self.libraries() if library.kind == kind or kind not in ("movies", "shows")]

    def grid_libraries_value(self, kind):
        shown = self.grid_libraries(kind)
        left_out = set(preferences.hidden_ids(self.addon.getSetting(GRID_LEFT_OUT[kind])))
        merged = [library for library in shown if library.id not in left_out]
        return preferences.libraries_label(len(merged), len(shown), self.words) if shown else ""

    def pick_grid_libraries(self, kind):
        """Bibliotecas en Películas or en Series: each library on or off in the rail's grid of its kind,
        any time and back (the user, 2 December 2026). One taken out still opens from Inicio's Bibliotecas,
        and a title it shares with another library still shows from that one's copy. The plugin's settings
        file changes, so no kept listing of the grid lists again (kodyfin.pagecache's stamp), and the grid's
        kept titles go by the choice (router.grid_page)."""
        shown = self.grid_libraries(kind)
        if not shown:
            return
        left_out = set(preferences.hidden_ids(self.addon.getSetting(GRID_LEFT_OUT[kind])))
        chosen = xbmcgui.Dialog().multiselect(kodi_string(GRID_LIBRARIES_HEADING[kind]),
                                              [library.name for library in shown],
                                              preselect=[i for i, library in enumerate(shown) if library.id not in left_out])
        if chosen is None:
            return
        # The other kind's choice stays as it was
        left_out = {library_id for library_id in left_out if library_id not in {library.id for library in shown}}
        left_out.update(library.id for i, library in enumerate(shown) if i not in chosen)
        self.addon.setSetting(GRID_LEFT_OUT[kind], preferences.stored_ids(left_out))

    def pick_audio(self):
        current = preferences.audio_choice(kodi_setting("locale.audiolanguage", "mediadefault"))
        choices = list(preferences.AUDIO)
        labels = [preferences.language_name(choice, self.words) for choice in choices]
        chosen = self.choose(kodi_string(AUDIO_LABEL), labels, choices.index(current) if current in choices else None)
        if chosen is not None:
            set_kodi_setting("locale.audiolanguage", preferences.audio_value(choices[chosen]))

    def pick_subtitles(self):
        language = kodi_setting("locale.subtitlelanguage", "forced_only")
        current = preferences.subtitle_choice(language, kodi_setting("subtitles.hidesameaudiolanguage", False),
                                              service() is not None and service_bool("auto_subtitles"))
        interface = preferences.subtitle_language("default", xbmc.getLanguage(xbmc.ENGLISH_NAME))
        labels = [preferences.subtitle_label(choice, interface, self.words) for choice in preferences.SUBTITLES]
        chosen = self.choose(kodi_string(SUBTITLES_LABEL), labels, preferences.SUBTITLES.index(current))
        if chosen is None:
            return
        language, hide_same, auto = preferences.subtitle_settings(preferences.SUBTITLES[chosen])
        set_kodi_setting("locale.subtitlelanguage", language)
        set_kodi_setting("subtitles.hidesameaudiolanguage", hide_same)
        set_service_bool("auto_subtitles", auto)

    def pick_skip(self, setting):
        """A Saltos row: its choices in our select dialog, the one in use checked. The service reads
        the setting as each playback starts."""
        choices = preferences.SKIPS[setting]
        current = preferences.skip_choice(setting, self.addon.getSetting(setting))
        labels = [preferences.skip_label(setting, choice, self.words) for choice in choices]
        chosen = self.choose(kodi_string(SKIP_HEADINGS[setting]), labels, choices.index(current))
        if chosen is not None:
            self.addon.setSetting(setting, choices[chosen])

    def pick_screensaver(self):
        installed = [mode for mode in preferences.SCREENSAVERS
                     if not mode or xbmc.getCondVisibility("System.HasAddon({})".format(mode))]
        current = kodi_setting("screensaver.mode", "") or ""
        if current not in installed:
            installed.append(current)
        labels = [self.screensaver_name(mode) for mode in installed]
        chosen = self.choose(kodi_string(SCREENSAVER_LABEL), labels, installed.index(current))
        if chosen is not None:
            set_kodi_setting("screensaver.mode", installed[chosen])

    def pick_delay(self):
        minutes = kodi_setting("screensaver.time", 5)
        labels = [self.words.minutes.format(delay) for delay in preferences.DELAYS]
        chosen = self.choose(kodi_string(STARTS_AFTER), labels,
                             preferences.DELAYS.index(preferences.delay_choice(minutes)))
        if chosen is not None:
            set_kodi_setting("screensaver.time", preferences.DELAYS[chosen])

    def pick_clock(self):
        string = self.addon.getLocalizedString
        labels = [string(CLOCK_24), string(CLOCK_12), string(CLOCK_HIDDEN)]
        chosen = self.choose(kodi_string(FORMAT_LABEL), labels, preferences.CLOCKS.index(self.clock_choice()))
        if chosen is None:
            return
        choice = preferences.CLOCKS[chosen]
        skin_bool("kodyfin.noclock", choice == "hidden")
        if choice != "hidden":
            set_kodi_setting("locale.use24hourclock", preferences.CLOCK_VALUES[choice])

    def pick_weather(self):
        """El tiempo's city: Según la red (the network's approximate place), or one typed in Kodi's
        keyboard (text sent from the phone reaches it too) and looked up with Open-Meteo's geocoding as
        it is saved, its namesakes offered in our select dialog. The service hears of it at once
        (NotifyAll) and shows that city's weather; a search that fails keeps the name, which the
        service looks up later. The city never reaches the log."""
        string = self.addon.getLocalizedString
        city = self.addon.getSetting("weather_city").strip()
        labels = [string(WEATHER_NETWORK)] + ([city, string(WEATHER_OTHER)] if city else [string(WEATHER_TYPE)])
        chosen = self.choose(string(WEATHER_HEADING), labels, 1 if city else 0)
        if chosen is None or (city and chosen == 1):
            return
        if chosen == 0:
            if city:
                self.save_weather("", "")
            return
        typed = (xbmcgui.Dialog().input(string(WEATHER_HEADING), defaultt=city, type=xbmcgui.INPUT_ALPHANUM)
                 or "").strip()
        if not typed:
            return
        try:
            places = weather.search(typed)
        except weather.WeatherError as error:
            log("weather: {}".format(error), xbmc.LOGWARNING)
            self.save_weather(typed, "")  # the service looks it up once it can
            xbmcgui.Dialog().notification(string(WEATHER_HEADING), string(WEATHER_LATER), xbmcgui.NOTIFICATION_INFO,
                                          4000, False)
            return
        if not places:
            xbmcgui.Dialog().notification(string(WEATHER_HEADING), string(WEATHER_NONE).format(name=typed),
                                          xbmcgui.NOTIFICATION_INFO, 4000, False)
            return
        picked = 0
        if len(places) > 1:
            picked = self.choose(string(WEATHER_HEADING), [weather.place_label(place) for place in places], None)
            if picked is None:
                return
        place = places[picked]
        self.save_weather(place["city"], weather.stored_place(place))
        xbmcgui.Dialog().notification(string(WEATHER_HEADING), string(WEATHER_SAVED).format(city=place["city"]),
                                      xbmcgui.NOTIFICATION_INFO, 3000, False)

    def save_weather(self, city, stored):
        self.addon.setSetting("weather_city", city)
        self.addon.setSetting("weather_place", stored)
        xbmc.executebuiltin("NotifyAll(service.kodyfin,weather)")  # the service asks at once
        log("weather: {}".format("a city typed" if city else "the network's place"))

    # ----- Aspecto: the look ------------------------------------------------------------

    def fill_pickers(self):
        """Modo's cards and Color de acento's swatches (mockup 130). Each colour is the name of one of
        the skin's (look.<mode>.*, swatch.<accent>), so a card shows its mode and a swatch its accent
        as the theme in use draws them."""
        string = self.addon.getLocalizedString
        modes = self.getControl(MODE_PICKER)
        if modes.size() == 0:
            items = []
            for mode in preferences.MODES:
                item = xbmcgui.ListItem(string(MODE_NAMES[mode]), offscreen=True)
                item.setProperties({name: "look.{}.{}".format(mode, name)
                                    for name in ("ground", "surface", "text", "meta", "line", "accent")})
                items.append(item)
            modes.addItems(items)
        accents = self.getControl(ACCENT_PICKER)
        if accents.size() == 0:
            items = []
            for accent in preferences.ACCENTS:
                item = xbmcgui.ListItem(string(ACCENT_NAMES[accent]), offscreen=True)
                item.setProperty("swatch", "swatch." + accent)
                items.append(item)
            accents.addItems(items)
            # Entering a picker lands on the choice in use (show_section may then pick another)
            mode, accent = preferences.look_of(kodi_setting("lookandfeel.skincolors", "SKINDEFAULT"))
            modes.selectItem(preferences.MODES.index(mode))
            accents.selectItem(preferences.ACCENTS.index(accent))

    def mark_pickers(self):
        """The mode and the accent in use: their check (again only when the look changed)."""
        mode, accent = preferences.look_of(kodi_setting("lookandfeel.skincolors", "SKINDEFAULT"))
        if (mode, accent) == self.marked:
            return
        self.marked = (mode, accent)
        for control_id, keys, current in ((MODE_PICKER, preferences.MODES, mode),
                                          (ACCENT_PICKER, preferences.ACCENTS, accent)):
            picker = self.getControl(control_id)
            for index, key in enumerate(keys):
                if index < picker.size():
                    picker.getListItem(index).setProperty("current", "true" if key == current else "")

    def pick_look(self, control_id, mode=None, accent=None):
        """OK on a mode's card or an accent's swatch: its colour theme, with the other half of the look
        kept. Kodi reloads the skin for a new colour theme, and with it the controls of a window on
        show, which Python would still hold: Ajustes raises the cover, leaves under it once it is up
        (tick), and run() sets the theme and opens Ajustes again on this choice."""
        theme = kodi_setting("lookandfeel.skincolors", "SKINDEFAULT")
        wanted = preferences.pick_theme(theme, mode=mode, accent=accent)
        if not wanted or self.leave_at:
            return
        now = palette.colours(*preferences.look_of(theme))
        HOME.clearProperty(COVER_BACK)
        HOME.setProperty(COVER_COLOUR, now["ground"])
        HOME.setProperty(COVER_DOTS, now["text"])
        HOME.setProperty(COVER, "true")
        log("look: {} -> {}".format(theme, wanted))
        self.reload_at = ("display", control_id, self.getControl(control_id).getSelectedPosition())
        self.theme = wanted
        self.leave_at = time.monotonic() + COVER_IN

    def tmdb_key(self):
        string = self.addon.getLocalizedString
        typed = xbmcgui.Dialog().input(string(TMDB_HEADING), type=xbmcgui.INPUT_ALPHANUM,
                                       option=xbmcgui.ALPHANUM_HIDE_INPUT)
        key = (typed or "").strip()
        if not key:
            return
        self.addon.setSetting("tmdb_key", key)
        try:
            accepted = tmdb.Client(key, timeout=10).check_key()
            message = KEY_SAVED if accepted else KEY_REFUSED
        except tmdb.TmdbError as error:
            log("TMDb: {}".format(error), xbmc.LOGWARNING)
            message = KEY_UNCHECKED
        xbmcgui.Dialog().notification("TMDb", string(message), xbmcgui.NOTIFICATION_INFO, 4000, False)

    def gemini_key(self):
        """Clave de Gemini: typed hidden in Kodi's keyboard (text sent from the phone reaches it too),
        checked with Google as it is saved (kodyfin.ai.check_key, which spends no quota)."""
        string = self.addon.getLocalizedString
        typed = xbmcgui.Dialog().input(string(GEMINI_HEADING), type=xbmcgui.INPUT_ALPHANUM,
                                       option=xbmcgui.ALPHANUM_HIDE_INPUT)
        key = (typed or "").strip()
        if not key:
            return
        self.addon.setSetting("gemini_key", key)
        verdict = ai.check_key(key, self.addon.getSetting("gemini_model"))
        message = {"ok": GEMINI_SAVED, "refused": GEMINI_REFUSED}.get(verdict, GEMINI_UNCHECKED)
        log("Gemini: the key is {}".format(verdict))
        xbmcgui.Dialog().notification("Gemini", string(message), xbmcgui.NOTIFICATION_INFO, 4000, False)

    def sign_out(self):
        string = self.addon.getLocalizedString
        # Cancelar has the focus, so OK pressed by habit keeps the session: the skin's
        # DialogConfirm.xml reads the property, as Kodi lets the skin's default button win
        HOME.setProperty("kodyfin.dialog.nofirst", "true")
        try:
            sure = xbmcgui.Dialog().yesno(kodi_string(SIGN_OUT_LABEL), string(SIGN_OUT_QUESTION),
                                          nolabel=kodi_string(CANCEL), yeslabel=kodi_string(SIGN_OUT_LABEL))
        finally:
            HOME.clearProperty("kodyfin.dialog.nofirst")
        if not sure:
            return
        try:
            client(self.addon).logout()
        except jellyfin.JellyfinError as error:  # the session ends here anyway
            log("sign out: {}".format(error), xbmc.LOGWARNING)
        for key in ("token", "user_id", "user_name"):
            self.addon.setSetting(key, "")
        forget_user(self.addon)
        self.views = None
        xbmcgui.Dialog().notification("Jellyfin", string(SIGNED_OUT), xbmcgui.NOTIFICATION_INFO, 3000, False)
        log("signed out")

    def sign_in(self):
        """Quick Connect: the code in our progress dialog until a Jellyfin app approves it."""
        string = self.addon.getLocalizedString
        address = self.addon.getSetting("server_url")
        if not address:
            address = preferences.normal_address(xbmcgui.Dialog().input(string(ADDRESS)))
            if not address:
                return
        device = self.addon.getSetting("device_id") or uuid.uuid4().hex
        api = jellyfin.Client(address, "", "", device, device="Kodi", version=self.addon.getAddonInfo("version"),
                              timeout=10)
        progress = xbmcgui.DialogProgress()
        progress.create(string(QC_HEADING), string(QC_TEXT))
        monitor = xbmc.Monitor()
        started = time.monotonic()
        give_up = 600.0

        def show_code(code):
            HOME.setProperty("kodyfin.dialog.code", code if len(code) != 6 else code[:3] + " " + code[3:])

        def wait(seconds):
            progress.update(min(100, int((time.monotonic() - started) * 100 / give_up)))
            return monitor.waitForAbort(seconds)

        failure = None
        try:
            answer = preferences.sign_in(api, show_code, wait, progress.iscanceled, every=QUICK_CONNECT_POLL,
                                         give_up=give_up)
        except preferences.SignInError as error:
            answer, failure = None, {"off": QC_OFF, "expired": QC_EXPIRED}.get(error.reason, QC_UNREACHABLE)
            log("Quick Connect: {}".format(error.reason), xbmc.LOGWARNING)
        finally:
            progress.close()
            HOME.clearProperty("kodyfin.dialog.code")
        if failure:
            xbmcgui.Dialog().ok(string(QC_HEADING), string(failure))
            return
        if not answer:
            return
        user = answer.get("User") or {}
        changed = user.get("Id") != self.addon.getSetting("user_id")
        for key, value in preferences.login_values(address, device, answer):
            self.addon.setSetting(key, value)
        if changed:
            forget_user(self.addon)
        self.views = None
        xbmcgui.Dialog().notification("Jellyfin", string(HELLO).format(name=user.get("Name") or ""),
                                      xbmcgui.NOTIFICATION_INFO, 3000, False)
        log("signed in")


def still_open():
    """The id of an Ajustes window still open (under Kodi's settings opened from it), or None."""
    window_id = HOME.getProperty("kodyfin.settings.window")
    if not window_id.isdigit():
        return None
    if not nolock.window_exists(window_id):
        HOME.clearProperty("kodyfin.settings.window")
        return None
    return int(window_id)


def lift_cover():
    """The cover over a change of look fades out (Custom_1150_Cover.xml)."""
    for name in (COVER, COVER_BACK, COVER_LOADED):
        HOME.clearProperty(name)


def wait_for_skin(monitor):
    """Until the reloaded skin has opened the cover again (its onload says so) and no modal dialog is
    up, at most SKIN_BACK s: the windows are Kodi's again, under the cover. The window under Ajustes
    loads again with the skin, and a page of the video window (Mi lista, an item page) shows Kodi's
    busy dialog meanwhile, which is modal: Kodi refuses to activate a window while one is up."""
    deadline = time.monotonic() + SKIN_BACK
    while time.monotonic() < deadline and not monitor.abortRequested():
        # An infolabel and GetInfoBooleans: no GUI lock while it looks twenty times a second
        if (nolock.home_property(COVER_LOADED)
                and not nolock.holds("System.HasActiveModalDialog")):
            monitor.waitForAbort(0.1)
            return True
        monitor.waitForAbort(0.05)
    return False


def run(section=None):
    """Ajustes from the rail: the window still open comes back, else a new one
    opens and lives here until it is left."""
    existing = still_open()
    if existing:
        if section:
            HOME.setProperty("kodyfin.settings.section", section)
        xbmc.executebuiltin("ActivateWindow({})".format(existing))
        return
    addon = xbmcaddon.Addon(PLUGIN)
    monitor = xbmc.Monitor()
    row = position = None
    covered = False
    while not monitor.abortRequested():
        window = None
        reload_at = window_id = None
        try:
            window = SettingsWindow(XML, addon.getAddonInfo("path"), "default", "1080i")
            window.start(section, row, position, covered)
            window.show()
            while not monitor.abortRequested():
                xbmc.sleep(TICK)  # the window's callbacks run in here
                if not window.tick():
                    break
            reload_at, theme, window_id = window.reload_at, window.theme, window.window_id
        except Exception:
            log(failure(), xbmc.LOGERROR)
        finally:
            del window  # Kodi deletes a window that is not on show without touching the screen
            HOME.clearProperty("kodyfin.settings.window")
        if not reload_at:
            break
        section, row, position = (tuple(reload_at) + (None,))[:3]
        # A window Kodi still holds as the skin reloads comes back as the one on show: wait until
        # it is gone
        gone_by = time.monotonic() + 3
        while window_id and time.monotonic() < gone_by and not monitor.abortRequested():
            gc.collect()
            if not nolock.window_exists(window_id):  # Kodi has no window of that id any more
                break
            monitor.waitForAbort(0.1)
        covered = bool(theme)
        if theme:
            # The reloaded skin opens the cover again whole (no fade in) and says so
            HOME.clearProperty(COVER_LOADED)
            HOME.setProperty(COVER_BACK, "true")
            if set_kodi_setting("lookandfeel.skincolors", theme):
                if not wait_for_skin(monitor):
                    log("the skin did not come back in {} s".format(SKIN_BACK), xbmc.LOGWARNING)
            else:
                covered = False
                lift_cover()
    if HOME.getProperty(COVER):  # nothing will lift it now
        lift_cover()
    log("closed")
