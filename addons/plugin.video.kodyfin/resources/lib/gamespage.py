"""Juegos (docs/retro.md, path A; boards 136 to 138 and 146): a page of the video window, as Mi lista is: a
hero for the game in focus (its shot or title screen, its box, its system and when it was last played or
its licence, where it was left), then rows: Seguir jugando (the games started last, each with the picture
of where it was left), Favoritos, and one row per system, each card in the shape of that system's box
(kodyfin.gamecovers.SHAPES), and the games that are a core of their own. OK plays a game with Kodi's
RetroPlayer and its system's core, from its newest save when it has one; the item menu offers Empezar de
nuevo, the favourite mark and its other versions.

The page's own listing is one item (none while Juegos has no game: the skin then offers Enviar juegos);
its texts are container properties (kodyfin.*), and each row lists from ?page=games&row=continue,
favourites or system&n=<slot>, with the page's version (v) in its path, so a row lists again only when
what it shows changed. A row's items carry what the hero shows of them.

The pictures are those service.kodyfin keeps (kodyfin.gamecovers, covers.json): no file is looked at but
the saves of the games a row lists. A game without a box shows its system's mark and its title, in the
skin's own look (no tone).

What it lists is the index service.kodyfin keeps (games.json in the service's profile: kodyfin.games'
make_index, made again as games arrive); before the service has made one, Juegos is read here. Opening
the page asks the service for a pass (NotifyAll(service.kodyfin,games.scan)): what arrived since is
sorted and the page refreshes. A game shows only when its core is in Kodi; the service installs a missing
one while Juegos is on show.

Each row's order is the household's pick (kodyfin.games.SORTS): the games started last first by default,
then by title or the newest files; Favoritos (the pill) shows only the favourites, marked from a game's
menu. OK on a game with a savestate resumes from the newest: started with no core named, Kodi asks which
save (DialogSelect.xml as window 10830), and the skin answers with the newest while Home's
kodyfin.games.resume is set; the menu's Empezar de nuevo starts it afresh. When each game was last
started and the favourites live in the plugin's profile, by the game's key (its versions share them).

Before a game starts, Kodyfin sets the options it wants on its core (kodyfin.games.core_options: Nintendo
64's CPU core, as Mupen64Plus-Next's recompiler can take Kodi down), and notes a start on that recompiler
for the service, which plays a game that took Kodi down on the interpreter from then on.

Without the router: ?page=games and ?action=playgame come here from default.py, and so does the Mando
dialog's RunScript(plugin.video.kodyfin,games,bluetooth); the item menu's ?action=menu on a game comes from
the router (menu()). No GUI lock while listing: items made offscreen, no window, no condition
(tests/test_guilock.py); what is installed is read from Kodi's add-on folder."""

import json
import os
import time
import urllib.parse
import zlib

import xbmc
import xbmcaddon
import xbmcgui
import xbmcplugin
import xbmcvfs

from kodyfin import gamecovers, games, kodiimage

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
SLOTS = 10  # the system rows the skin has (MyVideoNav.xml's 7510 to 7519); the last takes any systems beyond
CONTINUE_MAX = 12  # Seguir jugando's games at most
# The marks of a game with no box (media/games/marks/*.png, tools/skin_assets.py games): its system's kind
MARKS = {"nes": "cartridge", "fds": "disc", "snes": "cartridge", "n64": "cartridge", "md": "cartridge",
         "sms": "cartridge", "sg1000": "cartridge", "32x": "cartridge", "pce": "cartridge", "a2600": "cartridge",
         "a7800": "cartridge", "vectrex": "cartridge", "gb": "handheld", "gbc": "handheld", "gba": "handheld",
         "gg": "handheld", "ngp": "handheld", "wswan": "handheld", "lynx": "handheld", "vb": "handheld",
         "pokemini": "handheld", "gw": "handheld", "ps1": "disc", "megacd": "disc", "pcecd": "disc",
         "arcade": "arcade", "standalone": "pad"}
# Strings (resources/language)
GAMES, GAMES_COUNT, ONE_GAME, NO_GAMES, INCLUDED, ON_THE_TV = 30945, 30946, 30947, 30948, 30949, 30955
SORT_NAMES = {"recent": 30956, "title": 30957, "added": 30959}
SORT_DETAILS = {"recent": 30960, "title": 30961, "added": 30963}
(FAVOURITES_PILL, FAVOURITE, TODAY, YESTERDAY, DAYS_AGO, ON_DATE, CONTINUE, START_OVER, ADD_FAVOURITE,
 REMOVE_FAVOURITE, NO_FAVOURITES, VERSION) = range(30964, 30976)
MONTHS = 30976  # 30976 to 30987: enero to diciembre
(SAVED, AT_TIME, NOT_STARTED, HINT_CONTINUE, HINT_PLAY, PLAYED_WHEN, BY_AUTHOR, LICENCE, INCLUDED_ROW,
 OTHER_SYSTEMS) = range(30988, 30998)
REGIONS = {"europe": 30950, "usa": 30951, "japan": 30952, "spain": 30953, "world": 30954}


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin games: " + message, level)


def installed(core, known={}):
    if core not in known:
        known[core] = os.path.isdir(xbmcvfs.translatePath(ADDONS + core))
    return known[core]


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


def saved_when(saved, string, now=None):
    """When a game was saved: hoy a las 21:40, ayer a las 23:05, hace 3 días, el 4 de mayo."""
    import datetime
    said = when(saved, string, now)
    days = (datetime.date.fromtimestamp(time.time() if now is None else now) - datetime.date.fromtimestamp(saved)).days
    if days <= 1:
        return string(AT_TIME).format(day=said, time=time.strftime("%H:%M", time.localtime(saved)))
    return said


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


def title_size(title):
    length = len(title or "")
    return "l" if length <= 16 else "m" if length <= 23 else "s"


class Saves(object):
    """The newest savestate of each game Kodi keeps saves of (special://profile/games), its folders read once."""

    def __init__(self):
        self.root = xbmcvfs.translatePath(SAVES)
        self.by_suffix = None

    def newest(self, kodi_path):
        if self.by_suffix is None:
            self.by_suffix = {}
            try:
                folders = os.listdir(self.root)
            except OSError:
                folders = []
            for folder in folders:
                suffix = folder[folder.rfind("_"):]
                try:
                    names = [name for name in os.listdir(os.path.join(self.root, folder)) if name.lower().endswith(".sav")]
                except OSError:
                    continue
                if names:
                    best = os.path.join(self.root, folder, max(names))
                    if suffix not in self.by_suffix or os.path.basename(best) > os.path.basename(self.by_suffix[suffix]):
                        self.by_suffix[suffix] = best
        return self.by_suffix.get("_{:08x}".format(games.kodi_crc(games.save_key(kodi_path))))


class Juegos(object):
    """What Juegos lists, read once a call: its games (installed cores, the favourites when only those show),
    each row's, and their pictures."""

    def __init__(self, how, only_favourites):
        self.how, self.only_favourites = how, only_favourites
        self.root = games.library_root(xbmcvfs.translatePath)
        self.played, self.favourites = read_marks(PLAYED), read_marks(FAVOURITES)
        self.index = index(self.root)
        self.titles = games.read_titles(self.root)
        self.covers = gamecovers.read_state(self.root)
        self.saves = Saves()
        found = []
        for game in self.index.get("games", []):
            entry = games.BY_KEY.get(game.get("system"))
            if not entry or not game.get("core") or not installed(game["core"]):
                continue
            if only_favourites and game["key"] not in self.favourites:
                continue
            found.append(game)
        for game in games.STANDALONE:
            key = "standalone:" + game.core
            if installed(game.core) and (key in self.favourites or not only_favourites):
                found.append({"key": key, "system": "standalone", "title": game.title, "path": "", "core": game.core,
                              "added": 0, "standalone": True})
        self.games = games.sort_games(found, how, self.played)
        self._continuing = None

    def version(self):
        """What the rows show is made of: a new one lists them again."""
        covers = sorted((key, entry.get("v")) for key, entry in self.covers.items() if entry.get("v"))
        made = [self.index.get("made"), self.how, self.only_favourites, sorted(self.played.items()),
                sorted(self.favourites), covers, [game["key"] for game in self.games]]
        return "{:08x}".format(zlib.crc32(json.dumps(made, sort_keys=True).encode("utf-8")))

    def last_played(self, game):
        """When a game was last played: Kodyfin's start, or its newest save when that is later (a game
        played before Kodyfin noted starts, or saved since)."""
        started = self.played.get(game["key"], 0)
        save = self.save_of(game)
        if save:
            try:
                started = max(started, os.path.getmtime(save))
            except OSError:
                pass
        return started

    def continuing(self):
        """Seguir jugando: the games started or saved last, newest first."""
        if self._continuing is None:
            started = [(self.last_played(game), game) for game in self.games]
            started = [entry for entry in started if entry[0]]
            started.sort(key=lambda entry: -entry[0])
            self._continuing = [game for _, game in started[:CONTINUE_MAX]]
        return self._continuing

    def favourite_games(self):
        return [] if self.only_favourites else [game for game in self.games if game["key"] in self.favourites]

    def systems(self):
        """[(system key, its name, its games)] in kodyfin.games.SYSTEMS' order, the games that are a core of
        their own last; past SLOTS rows, the rest share the last."""
        grouped = {}
        for game in self.games:
            grouped.setdefault(game["system"], []).append(game)
        order = [entry.key for entry in games.SYSTEMS if entry.key in grouped]
        if "standalone" in grouped:
            order.append("standalone")
        rows = [(key, games.BY_KEY[key].name if key in games.BY_KEY else "", grouped[key]) for key in order]
        if len(rows) > SLOTS:
            rest = [game for _, _, listed in rows[SLOTS - 1:] for game in listed]
            rows = rows[:SLOTS - 1] + [("other", "", rest)]
        return rows

    def art(self, game, wide):
        """The game's pictures as kodyfin.kodiimage keys them: box, the wide cards' landscape (where it was
        left, for Seguir jugando, else a shot) and the hero's fanart."""
        found, version = gamecovers.art_of(self.root, game["key"], self.covers)
        art = {}
        if "box" in found:
            art["box"] = art["thumb"] = kodiimage.wrap(found["box"], version)
        if "shot" in found:
            art["landscape"] = kodiimage.wrap(found["shot"], version)
        if "hero" in found:
            art["fanart"] = kodiimage.wrap(found["hero"], version)
        return art

    def save_of(self, game):
        if not game.get("path"):
            return None
        return self.saves.newest(games.kodi_path(game["path"], game.get("core", ""), xbmcvfs.translatePath(TEMP)))


def system_name(game, string):
    entry = games.BY_KEY.get(game.get("system"))
    return entry.name if entry else string(INCLUDED_ROW)


def play_address(path, core, title, system_name, key="", start=""):
    params = {"action": "playgame", "file": path, "core": core, "title": title, "platform": system_name, "key": key}
    if start:
        params["from"] = start  # "start": afresh, past its saves
    return BASE + "?" + urllib.parse.urlencode(params)


def game_item(juegos, game, string, version, wide=False, continuing=False):
    """A game's card: its pictures, the hero's lines and what its menu needs."""
    title = game["title"]
    name = system_name(game, string)
    key = game["key"]
    favourite = key in juegos.favourites
    save = juegos.save_of(game)
    played = juegos.last_played(game) if continuing else juegos.played.get(key)
    known = juegos.titles.get(os.path.basename(game.get("path") or "")) or {}
    licence = game.get("licence") or known.get("licence", "")
    art = juegos.art(game, wide)
    if continuing and save and os.path.isfile(save[:-4] + ".jpg"):
        art["landscape"] = save[:-4] + ".jpg"  # where it was left, Kodi's own picture of the save
    shape = gamecovers.shape_of(game["system"])
    hero_meta = [name]
    if played:
        hero_meta.append(string(PLAYED_WHEN).format(when=when(played, string)))
    elif game.get("standalone"):
        hero_meta.append(string(INCLUDED))
    line = [string(BY_AUTHOR).format(author=known["author"])] if known.get("author") else []
    if licence:
        line.append(string(LICENCE).format(licence=licence))
    if save:
        try:
            saved = string(SAVED).format(when=saved_when(os.path.getmtime(save), string))
        except OSError:
            saved = ""
    else:
        saved = ""
    caption = [name] + ([when(played, string)] if continuing and played else []) + \
        ([string(FAVOURITE)] if favourite and not continuing else [])
    item = xbmcgui.ListItem(title, offscreen=True)
    item.setArt(art)
    properties = {
        "kind": "game", "shape": shape, "system": game["system"], "systemname": name, "titlesize": title_size(title),
        "herometa": " · ".join(hero_meta), "heroline": " · ".join(line), "saved": saved or string(NOT_STARTED),
        "savedicon": "save" if saved else "new", "hint": string(HINT_CONTINUE if saved else HINT_PLAY),
        "meta": " · ".join(caption), "mark": "games/marks/{}.png".format(MARKS.get(game["system"], "computer")),
        "boxless": "" if art.get("box") else "true", "pictureless": "" if art.get("landscape") else "true",
        "favourite": "true" if favourite else "", "version": version,
        "game": json.dumps({"key": key, "title": title, "system": game["system"], "core": game["core"],
                            "path": game.get("path", ""), "variants": game.get("variants") or []}, ensure_ascii=False)}
    item.setProperties(properties)
    if game.get("standalone"):
        address = BASE + "?" + urllib.parse.urlencode({"action": "playgame", "core": game["core"], "title": title,
                                                       "key": key})
    else:
        address = play_address(game["path"], game["core"], title, name, key)
    return address, item, False


def query_of(argv):
    return dict(urllib.parse.parse_qsl((argv[2] if len(argv) > 2 else "").lstrip("?")))


def page(argv):
    handle = int(argv[1])
    query = query_of(argv)
    how = query.get("sort") if query.get("sort") in games.SORTS else games.SORTS[0]
    only_favourites = query.get("fav") == "1"
    if query.get("row"):
        return row(handle, query, how, only_favourites)
    xbmc.executebuiltin(SCAN)  # what arrived since is sorted, and the page refreshes when it changes
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    juegos = Juegos(how, only_favourites)
    version = juegos.version()
    count = len(juegos.games)
    text = string(GAMES_COUNT).format(count=count) if count != 1 else string(ONE_GAME)
    title = string(GAMES)
    folder = string(ON_THE_TV) if games.android() else juegos.root  # where to put games, as the TV's apps say it
    empty = string(NO_FAVOURITES) if only_favourites and not count else string(NO_GAMES)
    url = BASE + "?page=games"
    continuing, favourites = juegos.continuing(), juegos.favourite_games()
    systems = juegos.systems()
    properties = {"page": "games", "title": title, "count": text if count else empty, "path": argv[0] + argv[2],
                  "folder": folder if not only_favourites else "", "sort": how,
                  "sortindex": str(games.SORTS.index(how)), "sortname": string(SORT_NAMES[how]),
                  "fav": "1" if only_favourites else "", "favlabel": string(FAVOURITES_PILL),
                  "gamesurl.sort": url + ("&fav=1" if only_favourites else "") + "&sort=",
                  "gamesurl.fav": url + "&sort=" + how + ("" if only_favourites else "&fav=1"),
                  "hasfavourites": "1" if juegos.favourites else "", "v": version,
                  "rowbase": url + "&sort=" + how + ("&fav=1" if only_favourites else "") + "&v=" + version,
                  "continue": string(CONTINUE), "ncontinue": str(len(continuing)) if continuing else "",
                  "favourites": string(FAVOURITES_PILL), "nfavourites": str(len(favourites)) if favourites else "",
                  "rows": str(len(systems)),
                  "firstrow": "7500" if continuing else "7501" if favourites else "7510" if systems else ""}
    for number, sort in enumerate(games.SORTS):
        properties["sort{}.label".format(number)] = string(SORT_NAMES[sort])
        properties["sort{}.detail".format(number)] = string(SORT_DETAILS[sort])
    for slot in range(SLOTS):
        if slot < len(systems):
            key, name, listed = systems[slot]
            properties["r{}.title".format(slot)] = name or string(INCLUDED_ROW if key == "standalone" else OTHER_SYSTEMS)
            properties["r{}.count".format(slot)] = str(len(listed))
            properties["r{}.shape".format(slot)] = gamecovers.shape_of(key) if key != "other" else "square"
        else:
            for part in ("title", "count", "shape"):
                properties["r{}.{}".format(slot, part)] = ""
    for key, value in properties.items():
        xbmcplugin.setProperty(handle, "kodyfin." + key, value)
    xbmcplugin.setPluginCategory(handle, title)
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    if count:  # the page's own item (view 58 takes the focus and gives it to the first row)
        item = xbmcgui.ListItem(title, offscreen=True)
        item.setProperties({"kind": "page"})
        xbmcplugin.addDirectoryItems(handle, [(url + "&self=1", item, False)])
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)
    log("listed {} games from {} ({} rows)".format(count, juegos.root, len(systems)))


def row(handle, query, how, only_favourites):
    """One of the page's rows: continue (Seguir jugando), favourites, or system with n, its slot."""
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    juegos = Juegos(how, only_favourites)
    version = query.get("v", "")
    which = query.get("row")
    listed = []
    if which == "continue":
        listed = [game_item(juegos, game, string, version, wide=True, continuing=True) for game in juegos.continuing()]
    elif which == "favourites":
        listed = [game_item(juegos, game, string, version, wide=True) for game in juegos.favourite_games()]
    elif which == "system":
        systems = juegos.systems()
        try:
            slot = int(query.get("n", ""))
        except ValueError:
            slot = -1
        if 0 <= slot < len(systems):
            listed = [game_item(juegos, game, string, version) for game in systems[slot][2]]
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    xbmcplugin.addDirectoryItems(handle, listed)
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)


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
    launch = games.kodi_path(path, data.get("core", ""), xbmcvfs.translatePath(TEMP)) if path else ""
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


def script(args):
    """RunScript(plugin.video.kodyfin,games,<what>): bluetooth, the Mando dialog's Abrir ajustes de Bluetooth
    (Android's pairing of a pad: Google TV's Mandos y accesorios, through the companion when there is one)."""
    if args[:1] == ["bluetooth"]:
        from resources.lib import appsrow
        appsrow.open_android_settings("bluetooth")


def run(argv):
    query = argv[2] if len(argv) > 2 else ""
    if query.startswith("?action=playgame"):
        play(query)
    else:
        page(argv)
