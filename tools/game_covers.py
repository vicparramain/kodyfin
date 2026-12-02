"""Which games find their pictures in libretro's thumbnails, as the service fetches them (kodyfin.gamecovers),
and their names in libretro's database by their CRC (kodyfin.gamedats), from the computer and read only:
nothing is written to Juegos or the TV.

    python tools/game_covers.py free              the free games tools/tvnight.py installs, and the games
                                                   that are a core of their own
    python tools/game_covers.py folder <Juegos>   the games of a Juegos folder (the household's own, say):
                                                   named by their CRC first, as the TV names them
    python tools/game_covers.py crc <file or folder>...   each game file's CRC and the database's name for
                                                   it (its system by its folder's name, else its own)

The listings, pictures, dats and CRCs go to the system's temp folder (kodyfin-covers), outside the
repository; each game's line says the picture's name libretro has and what Kodyfin keeps of it (box,
shot, hero) with their sizes. A few requests a game, one at a time; GitHub's API allows 60 an hour
without a key (two per system a month, as the TV asks them). The dats come whole from GitHub's raw
files (one per system, kept a week); nothing of the files is sent anywhere.
"""

import os
import sys
import tempfile
import time
import urllib.error
import urllib.request

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(REPO, "addons", "script.module.kodyfin", "lib"))
sys.path.insert(0, os.path.join(REPO, "tools"))

from kodyfin import gamecovers, gamedats, games, pngscale  # noqa: E402

GAP = 0.5  # s between two requests
TEMP = os.path.join(tempfile.gettempdir(), "kodyfin-covers")


def get(url, headers=None):
    headers = dict(headers or {"Accept-Encoding": "identity"}, **{"User-Agent": gamecovers.AGENT})
    request = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.status, {key.lower(): value for key, value in response.headers.items()}, response.read()
    except urllib.error.HTTPError as error:
        return error.code, {key.lower(): value for key, value in error.headers.items()}, error.read()


def pause():
    time.sleep(GAP)
    return False


def identifier(root):
    """kodyfin.gamedats' fingerprints of the files under root, kept in the temp folder, never in Juegos."""
    return gamedats.Identifier(os.path.join(TEMP, games.META), root, get, pause=pause, log=print)


def free_games():
    """[Wanted] of tvnight's free games and archives, and the games that are a core."""
    import tvnight
    found = []
    for game in tvnight.FREE_GAMES:
        stem = games.stem_of(game["file"])
        if game["system"] == "arcade":
            arcade = games.arcade_sets().get(stem.lower())
            stem = arcade.description if arcade else stem
        found.append(gamecovers.Wanted(games.group_key(game["system"], game["title"]), game["system"], stem,
                                       game["title"], None))
    for archive in tvnight.FREE_ARCHIVES:
        system = games.folder_system(archive["folder"].split("/")[0])
        titles = archive.get("titles") or {}
        for name, title in titles.items():
            found.append(gamecovers.Wanted(games.group_key(system.key, title), system.key, games.stem_of(name),
                                           title, None))
    for entry in games.STANDALONE:
        if entry.core in gamecovers.STANDALONE_REPOS:
            found.append(gamecovers.Wanted("standalone:" + entry.core, "standalone", entry.title, entry.title, None))
    return found


def folder_games(root):
    """[Wanted] of a Juegos folder's games, each named by its CRC where the database has it."""
    names = identifier(root)
    names.run(gamedats.listed(games.make_index(root, names={})))
    return gamecovers.wanted(games.make_index(root, names=names.names()), {}, now=time.time())


def system_of(path):
    """A loose file's system: its folder's name (Juegos' own folders), else its extension, header or zip's game."""
    entry = games.folder_system(os.path.basename(os.path.dirname(path)))
    if entry:
        return entry.key
    found = games.identify(path)
    return found.key if found else None


def crc(paths):
    files = []
    for given in paths:
        if os.path.isdir(given):
            for folder, _, names in os.walk(given):
                files.extend(os.path.join(folder, name) for name in sorted(names) if games.accepted(name))
        else:
            files.append(given)
    listed = [(os.path.abspath(path), system_of(path)) for path in files]
    try:
        root = os.path.commonpath([os.path.dirname(path) for path, _ in listed])
    except ValueError:
        print("Give files of one drive.")
        return 2
    names = identifier(root)
    names.run([(path, system) for path, system in listed if system in gamedats.DATS])
    for path, system in listed:
        facts = names.facts(path) if system in gamedats.DATS else {}
        found = facts.get("name") or ("no dat has it" if facts.get("crc") else "no CRC applies" if system else
                                      "no system")
        title = "  ->  " + games.clean_title(found) if facts.get("name") else ""
        print("{:<44} {:<8} {:<17} {}{}".format(os.path.basename(path)[:44], system or "-",
                                                 " ".join(filter(None, (facts.get("crc"), facts.get("alt")))) or "-",
                                                 found, title))
    return 0


def main():
    command = sys.argv[1] if len(sys.argv) > 1 else ""
    if command not in ("free", "folder", "crc") or (command != "free" and len(sys.argv) < 3):
        print(__doc__)
        return 2
    if command == "crc":
        return crc(sys.argv[2:])
    wanted = free_games() if command == "free" else folder_games(sys.argv[2])
    root = TEMP
    fetcher = gamecovers.Fetcher(root, get, pause=pause, log=lambda message: None)
    found = 0
    for game in wanted:
        started = time.monotonic()
        entry = fetcher.game(*game)
        paths = gamecovers.files_of(root, game.key)
        kept = []
        for kind in ("box", "shot", "hero"):
            if entry.get(kind):
                with open(paths[kind], "rb") as handle:
                    size = pngscale.size(handle.read(32))
                kept.append("{} {}x{}".format(kind, *size))
        found += bool(kept)
        print("{:<44} {:<46} {}  ({:.1f} s{})".format(game.title[:44], (entry.get("name") or "-")[:46],
                                                      ", ".join(kept) or "no picture", time.monotonic() - started,
                                                      ", by its CRC" if game.repo else ""))
    print("\n{} of {} games have pictures; kept in {}".format(found, len(wanted), gamecovers.folder(root)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
