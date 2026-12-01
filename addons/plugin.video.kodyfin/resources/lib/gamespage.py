"""Juegos (docs/retro.md, path A): a page of the video window listing the games in Juegos, one card per
game (the name on its tone, as a title with no poster), by system, then the games that are a core of
their own; OK plays one with Kodi's RetroPlayer and its system's core, and the item menu offers its other
versions (another region, a revision).

What it lists is the index service.kodyfin keeps (games.json in the service's profile: kodyfin.games'
make_index, made again as games arrive); before the service has made one, Juegos is read here. Opening
the page asks the service for a pass (NotifyAll(service.kodyfin,games.scan)): what arrived since is
sorted and the page refreshes. A game shows only when its core is in Kodi; the service installs a missing
one while Juegos is on show.

Before a game starts, Kodyfin sets the options it wants on its core (kodyfin.games.core_options: Nintendo
64's CPU core, as Mupen64Plus-Next's recompiler can take Kodi down), and notes a start on that recompiler
for the service, which plays a game that took Kodi down on the interpreter from then on.

Without the router: ?page=games and ?action=playgame come here from default.py; the item menu's
?action=menu on a game comes from the router (menu()). No GUI lock while listing: items made offscreen,
no window, no condition (tests/test_guilock.py); what is installed is read from Kodi's add-on folder."""

import json
import os
import time
import urllib.parse

import xbmc
import xbmcaddon
import xbmcgui
import xbmcplugin
import xbmcvfs

from kodyfin import games

PLUGIN = "plugin.video.kodyfin"
BASE = "plugin://" + PLUGIN + "/"
ADDONS = "special://home/addons/"
SERVICE = "special://profile/addon_data/service.kodyfin/"
INDEX = SERVICE + "games.json"
TEMP = "special://temp/kodyfin-games"  # a zipped game unpacked for a core that reads neither zips nor Kodi's files
SCAN = "NotifyAll(service.kodyfin,games.scan)"
TONES = 12
# Strings (resources/language)
GAMES, GAMES_COUNT, ONE_GAME, NO_GAMES, INCLUDED, ON_THE_TV = 30945, 30946, 30947, 30948, 30949, 30955
REGIONS = {"europe": 30950, "usa": 30951, "japan": 30952, "spain": 30953, "world": 30954}


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin games: " + message, level)


def installed(core, known={}):
    if core not in known:
        known[core] = os.path.isdir(xbmcvfs.translatePath(ADDONS + core))
    return known[core]


def tone_of(text):
    """One of the twelve fallback tones, always the same for a title (spec: missing art)."""
    total = 0
    for char in text:
        total = (total * 31 + ord(char)) % 1000003
    return "{:02d}".format(total % TONES)


def index(root):
    """The service's index of Juegos when it is of this folder, else one made here."""
    try:
        with open(xbmcvfs.translatePath(INDEX), encoding="utf-8") as handle:
            found = json.load(handle)
        if found.get("root") == root and found.get("version") == games.INDEX_VERSION:
            return found
    except (OSError, ValueError, AttributeError):
        pass
    return games.make_index(root)


def card(title, meta, address, system_key, game=None):
    item = xbmcgui.ListItem(title, offscreen=True)
    properties = {"kind": "game", "tone": tone_of(title), "postertitle": "true", "meta": meta, "system": system_key}
    if game and game.get("variants"):
        properties["versions"] = json.dumps({"title": title, "system": system_key, "core": game["core"],
                                             "variants": game["variants"]}, ensure_ascii=False)
    item.setProperties(properties)
    return address, item, False


def play_address(path, core, title, system_name):
    return BASE + "?" + urllib.parse.urlencode({"action": "playgame", "file": path, "core": core, "title": title,
                                                "platform": system_name})


def page(argv):
    handle = int(argv[1])
    root = games.library_root(xbmcvfs.translatePath)
    xbmc.executebuiltin(SCAN)  # what arrived since is sorted, and the page refreshes when it changes
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    listed = []
    for game in index(root).get("games", []):
        entry = games.BY_KEY.get(game.get("system"))
        if not entry or not game.get("core") or not installed(game["core"]):
            continue
        meta = " · ".join(part for part in (entry.name, game.get("licence", "")) if part)
        listed.append(card(game["title"], meta, play_address(game["path"], game["core"], game["title"], entry.name),
                           entry.key, game))
    # The games that are a core of their own, when their core is in
    for game in games.STANDALONE:
        if installed(game.core):
            address = BASE + "?" + urllib.parse.urlencode({"action": "playgame", "core": game.core,
                                                            "title": game.title})
            listed.append(card(game.title, string(INCLUDED), address, "standalone"))
    count = len(listed)
    text = string(GAMES_COUNT).format(count=count) if count != 1 else string(ONE_GAME)
    title = string(GAMES)
    folder = string(ON_THE_TV) if games.android() else root  # where to put games, as the TV's own apps say it
    for key, value in (("page", "games"), ("title", title), ("count", text if count else string(NO_GAMES)),
                       ("path", argv[0] + argv[2]), ("folder", folder)):
        xbmcplugin.setProperty(handle, "kodyfin." + key, value)
    xbmcplugin.setPluginCategory(handle, title)
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    xbmcplugin.addDirectoryItems(handle, listed)
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)
    log("listed {} games from {}".format(count, root))


def service_file(name):
    return xbmcvfs.translatePath(SERVICE + name)


def unsafe_games():
    """{path: title} of the games that took Kodi down on the recompiler (the service's games-unsafe.json)."""
    try:
        with open(service_file(games.UNSAFE), encoding="utf-8") as handle:
            found = json.load(handle)
    except (OSError, ValueError):
        return {}
    return found if isinstance(found, dict) else {}


def set_core_options(core, options):
    """kodyfin.games.core_options on the core, written only where they differ: Kodi hands a core its
    add-on settings as the game starts."""
    if not options:
        return
    try:
        addon = xbmcaddon.Addon(core)
    except RuntimeError:  # not installed
        return
    for key, value in options.items():
        if addon.getSetting(key) != value:
            addon.setSetting(key, value)
            log("{}: {} set to {}".format(core, key, value))


def mark_start(path, title, core):
    """A start on the recompiler, noted until the service sees the game end: should Kodi go down with it,
    the service finds the note as Kodi starts again (gamesservice's after_crash)."""
    target = service_file(games.START_MARK)
    try:
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target, "w", encoding="utf-8") as handle:
            json.dump({"path": path, "title": title, "core": core, "at": time.time()}, handle, ensure_ascii=False)
    except OSError as error:
        log("start not noted: {}".format(error), xbmc.LOGWARNING)


def play(query):
    """Play a game with Kodi's RetroPlayer: its core named, so Kodi asks nothing; a game that is a core
    of its own starts with no file (RunAddon); a zipped one as its core can read it (kodyfin.games.launch_path)."""
    params = dict(urllib.parse.parse_qsl(query.lstrip("?")))
    path, core = params.get("file", ""), params.get("core", "")
    if not path:
        if core.startswith("game.libretro.") and installed(core):
            log("starting {}".format(core))
            xbmc.executebuiltin("RunAddon({})".format(core))
        return
    if not os.path.isfile(path):
        log("no such game: " + path, xbmc.LOGWARNING)
        return
    launch = games.launch_path(path, core, xbmcvfs.translatePath(TEMP))
    options = games.core_options(core, path, unsafe_games())
    set_core_options(core, options)
    if games.recompiles(core, options):
        mark_start(path, params.get("title", ""), core)
    item = xbmcgui.ListItem(params.get("title", ""), offscreen=True)
    item.setPath(launch)
    tag = item.getGameInfoTag()
    tag.setTitle(params.get("title", ""))
    tag.setPlatform(params.get("platform", ""))
    if core:
        tag.setGameClient(core)
    log("playing {} with {}{}".format(os.path.basename(path), core or "Kodi's choice",
                                      "" if launch == path else " (from its zip)"))
    xbmc.Player().play(launch, item)


def version_label(label, string):
    """A version's tags in the UI's language where they name a region ("Europe, Rev 1" is "Europa, Rev 1")."""
    parts = []
    for part in label.split(", "):
        known = REGIONS.get(part.lower())
        parts.append(string(known) if known else part)
    return ", ".join(parts)


def menu(source, ask):
    """The item menu of a game with several versions: each one, the version Juegos stands for first; the
    one picked plays. source: the focused list's item (the router's focused_item); ask: the router's menus."""
    try:
        data = json.loads(xbmc.getInfoLabel(source + ".Property(versions)") or "{}")
    except ValueError:
        return
    variants = data.get("variants") or []
    if not variants:
        return
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    system = games.BY_KEY.get(data.get("system"))
    choice = ask(data.get("title", ""), [(version_label(label, string), "play", "") for _, label in variants],
                 eyebrow=system.name if system else "")
    if choice is None:
        return
    path = variants[choice][0]
    play("?" + urllib.parse.urlencode({"file": path, "core": data.get("core", ""), "title": data.get("title", ""),
                                       "platform": system.name if system else ""}))


def run(argv):
    query = argv[2] if len(argv) > 2 else ""
    if query.startswith("?action=playgame"):
        play(query)
    else:
        page(argv)
