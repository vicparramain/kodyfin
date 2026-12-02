"""Which games find their pictures in libretro's thumbnails, as the service fetches them (kodyfin.gamecovers),
from the computer and read only: nothing is written to Juegos or the TV.

    python tools/game_covers.py free              the free games tools/tvnight.py installs, and the games
                                                   that are a core of their own
    python tools/game_covers.py folder <Juegos>   the games of a Juegos folder (the household's own, say)

The listings and pictures go to the system's temp folder (kodyfin-covers), outside the repository; each
game's line says the picture's name libretro has and what Kodyfin keeps of it (box, shot, hero) with
their sizes. A few requests a game, one at a time; GitHub's API allows 60 an hour without a key (two
per system a month, as the TV asks them).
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

from kodyfin import gamecovers, games, pngscale  # noqa: E402

GAP = 0.5  # s between two requests


def get(url):
    request = urllib.request.Request(url, headers={"User-Agent": gamecovers.AGENT, "Accept-Encoding": "identity"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.status, {key.lower(): value for key, value in response.headers.items()}, response.read()
    except urllib.error.HTTPError as error:
        return error.code, {key.lower(): value for key, value in error.headers.items()}, error.read()


def pause():
    time.sleep(GAP)
    return False


def free_games():
    """[(key, system, stem, title)] of tvnight's free games and archives, and the games that are a core."""
    import tvnight
    found = []
    for game in tvnight.FREE_GAMES:
        stem = games.stem_of(game["file"])
        if game["system"] == "arcade":
            arcade = games.arcade_sets().get(stem.lower())
            stem = arcade.description if arcade else stem
        found.append((games.group_key(game["system"], game["title"]), game["system"], stem, game["title"]))
    for archive in tvnight.FREE_ARCHIVES:
        system = games.folder_system(archive["folder"].split("/")[0])
        titles = archive.get("titles") or {}
        for name, title in titles.items():
            found.append((games.group_key(system.key, title), system.key, games.stem_of(name), title))
    for entry in games.STANDALONE:
        if entry.core in gamecovers.STANDALONE_REPOS:
            found.append(("standalone:" + entry.core, "standalone", entry.title, entry.title))
    return found


def folder_games(root):
    index = games.make_index(root)
    return gamecovers.wanted(index, {}, now=time.time())


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in ("free", "folder") or (sys.argv[1] == "folder" and len(sys.argv) < 3):
        print(__doc__)
        return 2
    wanted = free_games() if sys.argv[1] == "free" else folder_games(sys.argv[2])
    root = os.path.join(tempfile.gettempdir(), "kodyfin-covers")
    fetcher = gamecovers.Fetcher(root, get, pause=pause, log=lambda message: None)
    found = 0
    for key, system, stem, title in wanted:
        started = time.monotonic()
        entry = fetcher.game(key, system, stem, title)
        paths = gamecovers.files_of(root, key)
        kept = []
        for kind in ("box", "shot", "hero"):
            if entry.get(kind):
                with open(paths[kind], "rb") as handle:
                    size = pngscale.size(handle.read(32))
                kept.append("{} {}x{}".format(kind, *size))
        found += bool(kept)
        print("{:<44} {:<46} {}  ({:.1f} s)".format(title[:44], (entry.get("name") or "-")[:46],
                                                    ", ".join(kept) or "no picture", time.monotonic() - started))
    print("\n{} of {} games have pictures; kept in {}".format(found, len(wanted), gamecovers.folder(root)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
