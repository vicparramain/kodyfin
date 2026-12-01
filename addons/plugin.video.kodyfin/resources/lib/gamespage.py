"""Juegos (docs/retro.md, path A): a page of the video window listing the games in Juegos, one card per
game (the name on its tone, as a title with no poster), by system, then the games that are a core of
their own; OK plays one with Kodi's RetroPlayer and its system's core, and the item menu offers its other
versions (another region, a revision).

What it lists is the index service.kodyfin keeps (games.json in the service's profile: kodyfin.games'
make_index, made again as games arrive); before the service has made one, Juegos is read here. Opening
the page asks the service for a pass (NotifyAll(service.kodyfin,games.scan)): what arrived since is
sorted and the page refreshes. A game shows only when its core is in Kodi; the service installs a missing
one while Juegos is on show.

Its order is the household's pick (kodyfin.games.SORTS): the games started last first by default, then by
title, by system or the newest files; Favoritos shows only the favourites, marked from a game's menu. OK
on a game with a savestate resumes from the newest: started with no core named, Kodi asks which save
(DialogSelect.xml as window 10830), and the skin answers with the newest while Home's kodyfin.games.resume
is set; the menu's Empezar de nuevo starts it afresh. When each game was last started and the favourites
live in the plugin's profile, by the game's key (its versions share them).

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
PROFILE = "special://profile/addon_data/" + PLUGIN + "/"
PLAYED = "games-played.json"  # {game key: when last started}
FAVOURITES = "games-favourites.json"  # {game key: when marked}
SAVES = "special://profile/games"  # Kodi's savestates, a folder per game (kodyfin.games.newest_save)
RESUME = "kodyfin.games.resume"  # Home's: the skin answers Kodi's save question with the newest
INDEX = SERVICE + "games.json"
TEMP = "special://temp/kodyfin-games"  # a zipped game unpacked for a core that reads neither zips nor Kodi's files
SCAN = "NotifyAll(service.kodyfin,games.scan)"
TONES = 12
# Strings (resources/language)
GAMES, GAMES_COUNT, ONE_GAME, NO_GAMES, INCLUDED, ON_THE_TV = 30945, 30946, 30947, 30948, 30949, 30955
SORT_NAMES = {"recent": 30956, "title": 30957, "system": 30958, "added": 30959}
SORT_DETAILS = {"recent": 30960, "title": 30961, "system": 30962, "added": 30963}
(FAVOURITES_PILL, FAVOURITE, TODAY, YESTERDAY, DAYS_AGO, ON_DATE, CONTINUE, START_OVER, ADD_FAVOURITE,
 REMOVE_FAVOURITE, NO_FAVOURITES, VERSION) = range(30964, 30976)
MONTHS = 30976  # 30976 to 30987: enero to diciembre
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


def profile_file(name):
    return xbmcvfs.translatePath(PROFILE + name)


def read_marks(name):
    """{game key: time} of the plugin's profile (PLAYED, FAVOURITES); {} when there is none."""
    try:
        with open(profile_file(name), encoding="utf-8") as handle:
            found = json.load(handle)
    except (OSError, ValueError):
        return {}
    return found if isinstance(found, dict) else {}


def write_marks(name, marks):
    target = profile_file(name)
    try:
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target + ".tmp", "w", encoding="utf-8") as handle:
            json.dump(marks, handle, ensure_ascii=False)
        os.replace(target + ".tmp", target)
    except OSError as error:
        log("{} not kept: {}".format(name, error), xbmc.LOGWARNING)


def when(started, string, now=None):
    """When a game was last started, in the household's words: hoy, ayer, hace 3 días, el 4 de mayo."""
    import datetime
    day = datetime.date.fromtimestamp(started)
    days = (datetime.date.fromtimestamp(time.time() if now is None else now) - day).days
    if days <= 0:
        return string(TODAY)
    if days == 1:
        return string(YESTERDAY)
    if days < 7:
        return string(DAYS_AGO).format(days=days)
    return string(ON_DATE).format(day=day.day, month=string(MONTHS + day.month - 1))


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


def card(title, meta, address, system_key, game=None, favourite=False):
    item = xbmcgui.ListItem(title, offscreen=True)
    properties = {"kind": "game", "tone": tone_of(title), "postertitle": "true", "meta": meta, "system": system_key,
                  "favourite": "true" if favourite else ""}
    if game:  # what its menu needs: the game's key and versions, as the page listed them
        properties["game"] = json.dumps({"key": game["key"], "title": title, "system": system_key,
                                         "core": game["core"], "path": game["path"],
                                         "variants": game.get("variants") or []}, ensure_ascii=False)
    item.setProperties(properties)
    return address, item, False


def play_address(path, core, title, system_name, key="", start=""):
    params = {"action": "playgame", "file": path, "core": core, "title": title, "platform": system_name, "key": key}
    if start:
        params["from"] = start  # "start": afresh, past its saves
    return BASE + "?" + urllib.parse.urlencode(params)


def page(argv):
    handle = int(argv[1])
    query = dict(urllib.parse.parse_qsl((argv[2] if len(argv) > 2 else "").lstrip("?")))
    how = query.get("sort") if query.get("sort") in games.SORTS else games.SORTS[0]
    only_favourites = query.get("fav") == "1"
    root = games.library_root(xbmcvfs.translatePath)
    xbmc.executebuiltin(SCAN)  # what arrived since is sorted, and the page refreshes when it changes
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    played, favourites = read_marks(PLAYED), read_marks(FAVOURITES)
    found = []
    for game in index(root).get("games", []):
        entry = games.BY_KEY.get(game.get("system"))
        if not entry or not game.get("core") or not installed(game["core"]):
            continue
        if only_favourites and game["key"] not in favourites:
            continue
        found.append(game)
    # The games that are a core of their own, when their core is in
    for game in games.STANDALONE:
        key = "standalone:" + game.core
        if installed(game.core) and (key in favourites or not only_favourites):
            found.append({"key": key, "system": "standalone", "title": game.title, "path": "", "core": game.core,
                          "added": 0, "standalone": True})
    listed = []
    for game in games.sort_games(found, how, played):
        favourite = game["key"] in favourites
        if game.get("standalone"):
            meta = " · ".join(part for part in (string(INCLUDED), string(FAVOURITE) if favourite else "",
                                                when(played[game["key"]], string) if game["key"] in played else "")
                              if part)
            address = BASE + "?" + urllib.parse.urlencode({"action": "playgame", "core": game["core"],
                                                            "title": game["title"], "key": game["key"]})
            listed.append(card(game["title"], meta, address, "standalone", game, favourite))
            continue
        entry = games.BY_KEY[game["system"]]
        last = when(played[game["key"]], string) if game["key"] in played else ""
        meta = " · ".join(part for part in (entry.name, string(FAVOURITE) if favourite else "",
                                            last or game.get("licence", "")) if part)
        listed.append(card(game["title"], meta, play_address(game["path"], game["core"], game["title"], entry.name,
                                                            game["key"]), entry.key, game, favourite))
    count = len(listed)
    text = string(GAMES_COUNT).format(count=count) if count != 1 else string(ONE_GAME)
    title = string(GAMES)
    folder = string(ON_THE_TV) if games.android() else root  # where to put games, as the TV's own apps say it
    empty = string(NO_FAVOURITES) if only_favourites and not count else string(NO_GAMES)
    url = BASE + "?page=games"
    properties = {"page": "games", "title": title, "count": text if count else empty, "path": argv[0] + argv[2],
                  "folder": folder if not only_favourites else "", "sort": how,
                  "sortindex": str(games.SORTS.index(how)), "sortname": string(SORT_NAMES[how]),
                  "fav": "1" if only_favourites else "", "favlabel": string(FAVOURITES_PILL),
                  "gamesurl.sort": url + ("&fav=1" if only_favourites else "") + "&sort=",
                  "gamesurl.fav": url + "&sort=" + how + ("" if only_favourites else "&fav=1"),
                  "hasfavourites": "1" if favourites else ""}
    for number, sort in enumerate(games.SORTS):
        properties["sort{}.label".format(number)] = string(SORT_NAMES[sort])
        properties["sort{}.detail".format(number)] = string(SORT_DETAILS[sort])
    for key, value in properties.items():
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


def core_settings(core):
    """The options kodyfin.games.core_options may set, as the core has them now."""
    option = games.CPU_OPTION.get(core)
    if not option:
        return {}
    try:
        return {option[0]: xbmcaddon.Addon(core).getSetting(option[0])}
    except RuntimeError:  # not installed
        return {}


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
    if params.get("key"):
        played = read_marks(PLAYED)
        played[params["key"]] = int(time.time())
        write_marks(PLAYED, played)
    if not path:
        if core.startswith("game.libretro.") and installed(core):
            log("starting {}".format(core))
            xbmc.executebuiltin("RunAddon({})".format(core))
        return
    if not os.path.isfile(path):
        log("no such game: " + path, xbmc.LOGWARNING)
        return
    launch = games.launch_path(path, core, xbmcvfs.translatePath(TEMP))
    if params.get("options") == "keep":  # the TV session's tries (tools/tvnight.py games n64): the core as it is
        options = core_settings(core)
    else:
        options = games.core_options(core, path, unsafe_games())
        set_core_options(core, options)
    if games.recompiles(core, options):
        mark_start(path, params.get("title", ""), core)
    item = xbmcgui.ListItem(params.get("title", ""), offscreen=True)
    item.setPath(launch)
    tag = item.getGameInfoTag()
    tag.setTitle(params.get("title", ""))
    tag.setPlatform(params.get("platform", ""))
    save = games.newest_save(xbmcvfs.translatePath(SAVES), launch) if params.get("from") != "start" else None
    if save:
        # No core named: Kodi asks which save (window 10830), and the skin picks the newest while RESUME is
        # set (DialogSelect.xml, which clears it three seconds on); the save names its own core
        xbmc.executebuiltin("SetProperty({},1,home)".format(RESUME))
    elif core:
        tag.setGameClient(core)
    log("playing {} with {}{}{}".format(os.path.basename(path), core or "Kodi's choice",
                                        "" if launch == path else " (from its zip)",
                                        " from its save " + os.path.basename(save) if save else ""))
    xbmc.Player().play(launch, item)


def version_label(label, string):
    """A version's tags in the UI's language where they name a region ("Europe, Rev 1" is "Europa, Rev 1")."""
    parts = []
    for part in label.split(", "):
        known = REGIONS.get(part.lower())
        parts.append(string(known) if known else part)
    return ", ".join(parts)


def menu(source, ask):
    """A game's item menu: Seguir jugando and Empezar de nuevo when it has a save, its favourite mark, and
    its other versions (the one Juegos stands for first). source: the focused list's item (the router's
    focused_item); ask: the router's menus."""
    try:
        data = json.loads(xbmc.getInfoLabel(source + ".Property(game)") or "{}")
    except ValueError:
        return
    if not data.get("key"):
        return
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    system = games.BY_KEY.get(data.get("system"))
    platform = system.name if system else ""
    options, actions = [], []
    path = data.get("path", "")
    launch = games.launch_path(path, data.get("core", ""), xbmcvfs.translatePath(TEMP)) if path else ""
    if launch and games.newest_save(xbmcvfs.translatePath(SAVES), launch):
        options += [(string(CONTINUE), "play", ""), (string(START_OVER), "restart", "")]
        actions += [("play", path), ("start", path)]
    favourites = read_marks(FAVOURITES)
    favourite = data["key"] in favourites
    options.append((string(REMOVE_FAVOURITE) if favourite else string(ADD_FAVOURITE),
                    "heartfull" if favourite else "heart", ""))
    actions.append(("favourite", ""))
    variants = data.get("variants") or []
    for variant_path, label in variants[1:] if len(variants) > 1 else []:
        options.append((string(VERSION).format(version=version_label(label, string)), "versions", ""))
        actions.append(("play", variant_path))
    choice = ask(data.get("title", ""), options, eyebrow=platform)
    if choice is None:
        return
    action, chosen = actions[choice]
    if action == "favourite":
        if favourite:
            favourites.pop(data["key"], None)
        else:
            favourites[data["key"]] = int(time.time())
        write_marks(FAVOURITES, favourites)
        xbmc.executebuiltin("Container.Refresh")
        return
    if not chosen:  # a game that is a core of its own
        play("?" + urllib.parse.urlencode({"core": data.get("core", ""), "title": data.get("title", ""),
                                           "key": data["key"]}))
        return
    play("?" + urllib.parse.urlencode({"file": chosen, "core": data.get("core", ""), "title": data.get("title", ""),
                                       "platform": platform, "key": data["key"],
                                       "from": "start" if action == "start" else ""}))


def run(argv):
    query = argv[2] if len(argv) > 2 else ""
    if query.startswith("?action=playgame"):
        play(query)
    else:
        page(argv)
