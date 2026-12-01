"""Juegos, the first build for the TV's games hour (docs/retro.md, path A): a page of the video window
that lists the games of one folder, grouped by system, as poster cards (the name on its tone, as a
title with no poster), and OK plays one with Kodi's RetroPlayer and the system's core.

Without the router: ?page=games and ?action=playgame come here from default.py. No GUI lock: items
made offscreen, no window, no condition (tests/test_guilock.py).

The folder: /sdcard/kodyfin-dev/games on the TV (tools/tvnight.py games apply copies the free games
there), else the plugin's profile (special://profile/addon_data/plugin.video.kodyfin/games)."""

import os
import urllib.parse

import xbmc
import xbmcaddon
import xbmcgui
import xbmcplugin
import xbmcvfs

PLUGIN = "plugin.video.kodyfin"
BASE = "plugin://" + PLUGIN + "/"
TV_FOLDER = "/sdcard/kodyfin-dev/games"
PROFILE_FOLDER = "special://profile/addon_data/" + PLUGIN + "/games"

# Each system: its name on screen, Kodi's core for it (docs/retro.md: the one proposed per system), the
# extensions it takes, and its order in the list
SYSTEMS = (
    ("nes", "NES", "game.libretro.nestopia", (".nes", ".fds", ".unf", ".unif")),
    ("snes", "Super Nintendo", "game.libretro.snes9x", (".sfc", ".smc")),
    ("md", "Mega Drive", "game.libretro.genplus", (".md", ".gen", ".smd", ".sms", ".gg")),
    ("gb", "Game Boy", "game.libretro.gambatte", (".gb", ".gbc", ".dmg")),
    ("gba", "Game Boy Advance", "game.libretro.mgba", (".gba",)),
    ("n64", "Nintendo 64", "game.libretro.mupen64plus-nx", (".n64", ".z64", ".v64")),
)
BY_EXTENSION = {ext: system for system in SYSTEMS for ext in system[3]}
TONES = 12
# Strings (resources/language)
GAMES, GAMES_COUNT, ONE_GAME, NO_GAMES = 30945, 30946, 30947, 30948


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin games: " + message, level)


def folder():
    """The games' folder: the TV's staging folder when it exists, else the profile's."""
    if os.path.isdir(TV_FOLDER):
        return TV_FOLDER
    return xbmcvfs.translatePath(PROFILE_FOLDER)


def title_of(name):
    """A file's name as a title: no extension, no region or revision tags, no underscores."""
    stem = os.path.splitext(name)[0]
    for mark in ("(", "["):
        if mark in stem:
            stem = stem.split(mark, 1)[0]
    stem = stem.replace("_", " ").replace(".", " ").strip()
    return stem[:1].upper() + stem[1:] if stem else name


def tone_of(text):
    """One of the twelve fallback tones, always the same for a title (spec: missing art)."""
    total = 0
    for char in text:
        total = (total * 31 + ord(char)) % 1000003
    return "{:02d}".format(total % TONES)


def scan(root):
    """[(system, path, title)] of the games under root and its subfolders (one level), by system's order
    and then title."""
    found = []
    if not os.path.isdir(root):
        return found
    places = [root] + [os.path.join(root, name) for name in sorted(os.listdir(root))
                       if os.path.isdir(os.path.join(root, name))]
    for place in places:
        for name in sorted(os.listdir(place)):
            path = os.path.join(place, name)
            system = BY_EXTENSION.get(os.path.splitext(name)[1].lower())
            if system and os.path.isfile(path):
                found.append((system, path, title_of(name)))
    order = {system[0]: index for index, system in enumerate(SYSTEMS)}
    found.sort(key=lambda entry: (order[entry[0][0]], entry[2].lower()))
    return found


def titles(root):
    """{file name: {"title", "licence"}} from the folder's titles.json (tools/tvnight.py games apply
    writes it for the free games), else nothing: the file's name stands for its title."""
    import json
    try:
        with open(os.path.join(root, "titles.json"), encoding="utf-8") as handle:
            found = json.load(handle)
        return found if isinstance(found, dict) else {}
    except (OSError, ValueError):
        return {}


def page(argv):
    handle = int(argv[1])
    root = folder()
    games = scan(root)
    named = titles(root)
    listed = []
    for index, (system, path, title) in enumerate(games):
        known = named.get(os.path.basename(path)) or {}
        title = known.get("title") or title
        games[index] = (system, path, title)
        meta = " · ".join(part for part in (system[1], known.get("licence", "")) if part)
        item = xbmcgui.ListItem(title, offscreen=True)
        item.setProperties({"kind": "game", "tone": tone_of(title), "postertitle": "true",
                            "meta": meta, "system": system[0]})
        address = BASE + "?" + urllib.parse.urlencode({"action": "playgame", "file": path, "core": system[2],
                                                        "title": title, "platform": system[1]})
        listed.append((address, item, False))
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    count = string(GAMES_COUNT).format(count=len(games)) if len(games) != 1 else string(ONE_GAME)
    title = string(GAMES)
    for key, value in (("page", "games"), ("title", title), ("count", count if games else string(NO_GAMES)),
                       ("path", argv[0] + argv[2]), ("folder", root)):
        xbmcplugin.setProperty(handle, "kodyfin." + key, value)
    xbmcplugin.setPluginCategory(handle, title)
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    xbmcplugin.addDirectoryItems(handle, listed)
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)
    log("listed {} games from {}".format(len(games), root))


def play(query):
    """Play a game with Kodi's RetroPlayer: its core named, so Kodi asks nothing."""
    params = dict(urllib.parse.parse_qsl(query.lstrip("?")))
    path = params.get("file", "")
    if not path or not os.path.isfile(path):
        log("no such game: " + path, xbmc.LOGWARNING)
        return
    item = xbmcgui.ListItem(params.get("title", ""), offscreen=True)
    item.setPath(path)
    tag = item.getGameInfoTag()
    tag.setTitle(params.get("title", ""))
    tag.setPlatform(params.get("platform", ""))
    if params.get("core"):
        tag.setGameClient(params["core"])
    log("playing {} with {}".format(os.path.basename(path), params.get("core") or "Kodi's choice"))
    xbmc.Player().play(path, item)


def run(argv):
    query = argv[2] if len(argv) > 2 else ""
    if query.startswith("?action=playgame"):
        play(query)
    else:
        page(argv)
