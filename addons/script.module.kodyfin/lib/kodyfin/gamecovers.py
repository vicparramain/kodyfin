"""Juegos' pictures (docs/retro.md, Pictures): each game's box, a shot of it playing and its title screen
from libretro's thumbnails, the pictures RetroArch shows: one repository per system
(github.com/libretro-thumbnails), each picture named after the game as the No-Intro, Redump and TOSEC
lists name it (Named_Boxarts, Named_Snaps, Named_Titles), with libretro's character substitutions.
thumbnails.libretro.com, RetroArch's server, answered 404 to every picture on 2 December 2026, so Kodyfin
reads the same files from the repositories (raw.githubusercontent.com) and their listings from GitHub's
API, which needs no key.

What leaves the TV: a system's name (its repository's listing, once a month) and the names of the
household's games' pictures; never a file, nor anything else of the household's.

Matching, careful: a picture named as the game's own dump, the database's name its fingerprint found
(kodyfin.gamedats: in that dat's repository first), else its file's (the No-Intro name most sets carry),
else one whose title is the game's (its file's or titles.json's, cleaned as Juegos shows titles: tags, articles
and subtitles aside), the version closest to the game's own tags (its regions, no beta or demo unless
it is one), then Spain's or Europe's, the USA's, Japan's. Nothing that is not that title: no cover
rather than a wrong game's.

Kept next to the library (Juegos/.kodyfin/covers), each at most the size Juegos draws it (1080p, with
the focus's 1.06 zoom): the box to fit in BOX; the shot for the landscape cards and the hero's picture
to cover CARD and HERO, small pixel art grown by whole pixels so Kodi's scaling keeps it crisp
(kodyfin.pngscale). covers.json says what each game has. No Kodi imports."""

import json
import os
import re
import time
from collections import namedtuple

from kodyfin import games

KINDS = {"box": "Named_Boxarts", "snap": "Named_Snaps", "title": "Named_Titles"}
# Each system's libretro names, in the order they are looked in (a Game Boy Color folder may hold Game
# Boy games; arcade sets are FinalBurn Neo's or MAME's)
REPOS = {
    "nes": ("Nintendo - Nintendo Entertainment System",),
    "fds": ("Nintendo - Family Computer Disk System",),
    "snes": ("Nintendo - Super Nintendo Entertainment System", "Nintendo - Satellaview", "Nintendo - Sufami Turbo"),
    "n64": ("Nintendo - Nintendo 64",),
    "gb": ("Nintendo - Game Boy", "Nintendo - Game Boy Color"),
    "gbc": ("Nintendo - Game Boy Color", "Nintendo - Game Boy"),
    "gba": ("Nintendo - Game Boy Advance",),
    "vb": ("Nintendo - Virtual Boy",),
    "pokemini": ("Nintendo - Pokemon Mini",),
    "gw": ("Handheld Electronic Game",),
    "md": ("Sega - Mega Drive - Genesis",),
    "sms": ("Sega - Master System - Mark III",),
    "gg": ("Sega - Game Gear",),
    "sg1000": ("Sega - SG-1000",),
    "32x": ("Sega - 32X",),
    "megacd": ("Sega - Mega-CD - Sega CD",),
    "ps1": ("Sony - PlayStation",),
    "pce": ("NEC - PC Engine - TurboGrafx 16", "NEC - PC Engine SuperGrafx"),
    "pcecd": ("NEC - PC Engine CD - TurboGrafx-CD",),
    "ngp": ("SNK - Neo Geo Pocket Color", "SNK - Neo Geo Pocket"),
    "wswan": ("Bandai - WonderSwan Color", "Bandai - WonderSwan"),
    "arcade": ("FBNeo - Arcade Games", "MAME"),
    "a2600": ("Atari - 2600",),
    "a7800": ("Atari - 7800",),
    "lynx": ("Atari - Lynx",),
    "vectrex": ("GCE - Vectrex",),
    "zx": ("Sinclair - ZX Spectrum",),
    "cpc": ("Amstrad - CPC",),
    "msx": ("Microsoft - MSX", "Microsoft - MSX2"),
    "c64": ("Commodore - 64",),
    "amiga": ("Commodore - Amiga",),
    "dos": ("DOS",),
    "scummvm": ("ScummVM",),
    "doom": ("DOOM",),
    "quake": ("Quake",),
    "wolf3d": ("Wolfenstein 3D",),
}
# The games that are a core of their own (kodyfin.games.STANDALONE), by core
STANDALONE_REPOS = {"game.libretro.mrboom": "MrBoom", "game.libretro.dinothawr": "Dinothawr",
                    "game.libretro.nx": "Cave Story"}

API = "https://api.github.com/repos/libretro-thumbnails/{repo}/git/trees/{tree}"
RAW = "https://raw.githubusercontent.com/libretro-thumbnails/{repo}/HEAD/{folder}/{name}.png"
AGENT = "kodyfin (Kodi)"

FOLDER = "covers"  # in Juegos' own folder (kodyfin.games.META)
LISTINGS = "listings"  # covers/listings/<repo> <kind>.txt: "fold<TAB>name" a line
STATE = "covers.json"  # covers/covers.json: {game key: entry}
LISTING_DAYS = 30  # a repository's listing is asked again after this
RETRY_DAYS = 14  # a game with no picture is looked for again after this

# Drawn sizes at 1080p with the focus's 1.06 zoom: the widest box card (414 x 300); a landscape card
# (352 x 198); the hero's picture (1400 x 820, unzoomed)
BOX = (440, 318)
CARD = (373, 210)
HERO = (1400, 820)
SCREEN_BOX = (424, 318)  # an arcade card (400 x 300), its screen covering it

# The box shapes of Juegos' rows (board 138: the rows 300 tall, the width each system's box): md 210
# (Mega Drive, Master System), nes 216, gb 276, square 300 (Game Boy Advance, PlayStation), wide 414
# (Super Nintendo, Nintendo 64), screen 400 (arcade: its 4:3 screen, the title or a shot, never the flyer)
SHAPES = {"md": 210, "nes": 216, "gb": 276, "square": 300, "wide": 414, "screen": 400}
SHAPE_OF = {"nes": "nes", "fds": "nes", "snes": "wide", "n64": "wide", "gb": "gb", "gbc": "gb", "gba": "square",
            "vb": "nes", "pokemini": "gb", "gw": "square", "md": "md", "sms": "md", "gg": "md", "sg1000": "md",
            "32x": "md", "megacd": "md", "ps1": "square", "pce": "gb", "pcecd": "square", "ngp": "gb", "wswan": "gb",
            "arcade": "screen", "a2600": "nes", "a7800": "nes", "lynx": "nes", "vectrex": "nes", "standalone": "square"}

# libretro's substitutions in a picture's name (RetroArch's thumbnails: &*/:`<>?\| become _)
UNSAFE = re.compile(r"[&*/:`<>?\\|]")
# Region names and No-Intro's, GoodTools' letters: what a picture's tags say of where it was sold
REGIONS = {"spain": "spain", "es": "spain", "s": "spain", "europe": "europe", "e": "europe", "eu": "europe",
           "usa": "usa", "us": "usa", "u": "usa", "japan": "japan", "j": "japan", "jp": "japan",
           "world": "world", "w": "world", "germany": "germany", "g": "germany", "france": "france",
           "f": "france", "italy": "italy", "i": "italy", "korea": "korea", "k": "korea", "brazil": "brazil",
           "b": "brazil", "china": "china", "c": "china", "australia": "australia", "a": "australia",
           "asia": "asia", "canada": "canada", "netherlands": "netherlands", "nl": "netherlands",
           "sweden": "sweden", "sw": "sweden", "taiwan": "taiwan", "russia": "russia", "hong kong": "hong kong",
           "scandinavia": "scandinavia", "portugal": "portugal",
           "ue": ("usa", "europe"), "ju": ("japan", "usa"), "jue": ("japan", "usa", "europe")}
FLAWS = {"beta", "proto", "prototype", "demo", "sample", "pirate", "hack", "bootleg", "kiosk", "program", "test"}
LANGUAGES = {"es": 0, "en": 1}


def shape_of(system_key):
    return SHAPE_OF.get(system_key, "nes")


def repo_name(system_name):
    """GitHub's name of a libretro system's repository ("Sega - Mega Drive - Genesis" is
    Sega_-_Mega_Drive_-_Genesis)."""
    return system_name.replace(" ", "_")


def picture_name(text):
    """A name as libretro writes it in a picture's file name."""
    return UNSAFE.sub("_", text)


def fold(name):
    """A name's title, compared loosely: tags, articles moved and punctuation aside (µ as u)."""
    return games._fold(games.clean_title(name.replace("µ", "u").replace("μ", "u")))


def _tokens(name):
    out = []
    for tag in games.tags_of(name):
        for token in tag.lower().split(","):
            token = token.strip()
            if token:
                out.append(token)
    return out


def regions_of(name):
    found = set()
    for token in _tokens(name):
        known = REGIONS.get(token)
        if known:
            found.update((known,) if isinstance(known, str) else known)
    return found


def flaws_of(name):
    return {token.split()[0] for token in _tokens(name) if token.split()[0] in FLAWS}


def language_rank(name):
    ranks = [LANGUAGES.get(part.strip(), 2) for token in _tokens(name) for part in token.split("+")
             if re.match(r"^[a-z]{2}$", part.strip())]
    return min(ranks) if ranks else 1


# ----- a repository's listing ------------------------------------------------------------------------

class Listing(object):
    """The pictures of one kind a repository has: their names, and by each name's folded title."""

    def __init__(self, names):
        self.names = set(names)
        self.by_title = {}
        for name in self.names:
            self.by_title.setdefault(fold(name), []).append(name)

    @classmethod
    def from_lines(cls, lines):
        listing = cls(())
        for line in lines:
            key, _, name = line.rstrip("\n").partition("\t")
            if name:
                listing.names.add(name)
                listing.by_title.setdefault(key, []).append(name)
        return listing

    def lines(self):
        return "".join("{}\t{}\n".format(key, name) for key in sorted(self.by_title) for name in self.by_title[key])


def tree_names(data):
    """The picture names (without .png) of one folder's tree, as GitHub's API gives it."""
    return [entry["path"][:-4] for entry in (data or {}).get("tree") or []
            if isinstance(entry, dict) and isinstance(entry.get("path"), str) and entry.get("type") == "blob"
            and entry["path"].lower().endswith(".png") and "/" not in entry["path"]]


def folder_tree(data, folder):
    """The tree id of one folder (Named_Boxarts...) in a repository's top tree, or None."""
    for entry in (data or {}).get("tree") or []:
        if isinstance(entry, dict) and entry.get("path") == folder and entry.get("type") == "tree":
            return entry.get("sha")
    return None


# ----- matching ---------------------------------------------------------------------------------------------

def best(listing, stem, title=""):
    """The picture of a game among a listing's: its file's own name (stem), else the version of its title
    (stem's or title's) closest to its tags; None when the listing has no picture of that title."""
    exact = picture_name(stem)
    if exact in listing.names:
        return exact
    keys = {key for key in (fold(stem), fold(title) if title else "") if key}
    found = sorted({name for key in keys for name in listing.by_title.get(key, ())}, reverse=True)
    if not found:
        return None
    ours, flaws = regions_of(stem), flaws_of(stem)

    def rank(name):
        theirs = regions_of(name)
        elsewhere = 1 if ours and theirs and "world" not in theirs and not (ours & theirs) else 0
        preference = games.preference(name)
        return elsewhere, len(flaws_of(name) - flaws), preference[1], language_rank(name), preference

    return min(found, key=rank)  # sorted backwards first: among equals, the latest build or date


# ----- where the pictures live ------------------------------------------------------------------------------

def folder(root):
    return os.path.join(root, games.META, FOLDER)


def slug(key):
    """A game's key as a file name: its system, then its title or set, plain."""
    system, _, rest = key.partition(":")
    return system, re.sub(r"[^a-z0-9.]+", "-", rest.lower()).strip("-") or "game"


def files_of(root, key):
    """{kind: path} where a game's pictures are kept: box, shot (the cards) and hero."""
    system, name = slug(key)
    base = os.path.join(folder(root), system, name)
    return {"box": base + ".box.png", "shot": base + ".shot.png", "hero": base + ".hero.png"}


def read_state(root):
    """covers.json: {game key: {"name", "repo", "box", "shot", "hero", "at", "v"}}, or {}."""
    try:
        with open(os.path.join(folder(root), STATE), encoding="utf-8") as handle:
            found = json.load(handle)
    except (OSError, ValueError):
        return {}
    return found if isinstance(found, dict) else {}


def write_state(root, state):
    target = os.path.join(folder(root), STATE)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    with open(target + ".tmp", "w", encoding="utf-8") as handle:
        json.dump(state, handle, ensure_ascii=False, sort_keys=True)
    os.replace(target + ".tmp", target)


def forget(root, key):
    """A deleted game's pictures and its entry in covers.json (kodyfin.gamedelete); its listings stay."""
    for path in files_of(root, key).values():
        try:
            os.remove(path)
        except OSError:
            pass
    state = read_state(root)
    if key in state:
        del state[key]
        try:
            write_state(root, state)
        except OSError:
            pass


def art_of(root, key, state):
    """{kind: path} of the pictures a game has (kodyfin.kodiimage keys them by their version), from
    covers.json: no file is looked at."""
    entry = state.get(key) or {}
    paths = files_of(root, key)
    return {kind: paths[kind] for kind in ("box", "shot", "hero") if entry.get(kind)}, entry.get("v")


def listing_path(root, repo, kind):
    return os.path.join(folder(root), LISTINGS, "{} {}.txt".format(repo, kind))


def due(entry, now, name=""):
    """Whether a game's pictures are to be looked for: never looked, looked for in vain RETRY_DAYS ago, or
    in vain before the database named it (name: its dump's, kodyfin.gamedats)."""
    if not entry:
        return True
    if entry.get("box") or entry.get("shot"):
        return False
    if name and entry.get("by") != name:
        return True
    return now - entry.get("at", 0) > RETRY_DAYS * 86400


# A game whose pictures are due: stem, the name a picture of it would have (its dump's in the database, else
# its file's); repo, the repository its dat names, looked in first (None: its system's order)
Wanted = namedtuple("Wanted", "key system stem title repo")


def wanted(index, state, installed=lambda core: True, now=None):
    """[Wanted] whose pictures are due, in the order Juegos lists them: the index's games, then the games
    that are a core of their own (with their core in)."""
    now = time.time() if now is None else now
    found = []
    for game in (index or {}).get("games", []):
        key, system, name = game.get("key"), game.get("system"), game.get("name") or ""
        if not key or system not in REPOS or not due(state.get(key), now, name):
            continue
        stem = name or games.stem_of(os.path.basename(game.get("path") or ""))
        if system == "arcade":
            arcade = games.arcade_sets().get(stem.lower())
            stem = arcade.description if arcade else stem  # libretro names arcade pictures by their DAT's title
        found.append(Wanted(key, system, stem, game.get("title") or "", game.get("dat") or None))
    for core, repo in STANDALONE_REPOS.items():
        key = "standalone:" + core
        title = next((entry.title for entry in games.STANDALONE if entry.core == core), "")
        if installed(core) and due(state.get(key), now):
            found.append(Wanted(key, "standalone", title, title, None))
    return found


def repos_for(key, system_key, first=None):
    """The libretro repositories a game's pictures may be in, in order (first, the one its dat names,
    before the others)."""
    if system_key == "standalone":
        core = key.split(":", 1)[1]
        return (STANDALONE_REPOS[core],) if core in STANDALONE_REPOS else ()
    repos = REPOS.get(system_key, ())
    return (first,) + tuple(repo for repo in repos if repo != first) if first in repos else repos


# ----- fetching ---------------------------------------------------------------------------------------------

class Stopped(Exception):
    """pause() asked to stop: Kodi closing, a key in a pass nobody asked for, a game or a video starting."""


class Unreachable(Exception):
    """GitHub could not be reached, or refused (its rate limit: until, the time it lifts)."""

    def __init__(self, message, until=None):
        Exception.__init__(self, message)
        self.until = until


PNG = b"\x89PNG\r\n\x1a\n"


class Fetcher(object):
    """One game's pictures at a time: get(url) -> (status, headers, body) asks the web (the service's,
    on urllib; the tests' fake one), pause() runs before every request and between bands of a picture's
    rows (the service's pause before each step: True stops). Writes the pictures and their listings
    under Juegos' own folder; the caller keeps covers.json."""

    def __init__(self, root, get, pause=lambda: False, now=time.time, log=lambda message: None, tops=None):
        self.root, self.get, self.pause, self.now, self.log = root, get, pause, now, log
        self.listings = {}
        self.tops = {} if tops is None else tops  # each repository's top tree: asked once (the service keeps it)

    def _ask(self, url):
        if self.pause():
            raise Stopped()
        try:
            status, headers, body = self.get(url)
        except OSError as error:
            raise Unreachable(str(error))
        if status in (403, 429):
            reset = str((headers or {}).get("x-ratelimit-reset") or "")
            raise Unreachable("refused ({})".format(status), until=float(reset) if reset.isdigit() else None)
        if status >= 500:
            raise Unreachable("answered {}".format(status))
        return status, body

    def _json(self, url):
        status, body = self._ask(url)
        if status != 200:
            return None
        try:
            return json.loads(body.decode("utf-8"))
        except ValueError:
            raise Unreachable("an answer that is no JSON")

    def listing(self, repo, kind):
        """A repository's pictures of a kind (KINDS), kept LISTING_DAYS: two requests when they are due."""
        if (repo, kind) in self.listings:
            return self.listings[(repo, kind)]
        path = listing_path(self.root, repo_name(repo), kind)
        try:
            fresh = self.now() - os.path.getmtime(path) < LISTING_DAYS * 86400
        except OSError:
            fresh = False
        if fresh:
            with open(path, encoding="utf-8") as handle:
                found = Listing.from_lines(handle)
        else:
            if repo not in self.tops:
                self.tops[repo] = self._json(API.format(repo=repo_name(repo), tree="HEAD"))
            tree = folder_tree(self.tops[repo], KINDS[kind])
            found = Listing(tree_names(self._json(API.format(repo=repo_name(repo), tree=tree))) if tree else ())
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path + ".tmp", "w", encoding="utf-8") as handle:
                handle.write(found.lines())
            os.replace(path + ".tmp", path)
            self.log("listing of {} {}: {} pictures".format(repo, kind, len(found.names)))
        self.listings[(repo, kind)] = found
        return found

    def picture(self, repo, kind, name):
        """A picture's PNG bytes, or None when the repository has none of that name. A picture that is a
        link in the repository (a version standing for another) comes as the link's text: its target,
        one step away, is fetched instead."""
        from urllib.parse import quote
        for _ in range(2):
            status, body = self._ask(RAW.format(repo=repo_name(repo), folder=KINDS[kind], name=quote(name)))
            if status != 200 or not body:
                return None
            if body[:8] == PNG:
                return body
            target = body.decode("utf-8", "replace").strip()
            if len(body) > 1024 or not target.lower().endswith(".png"):
                return None
            name = os.path.basename(target)[:-4]
        return None

    def find(self, key, system, stem, title, repo=None):
        """(repo, name) of a game's pictures: its box's name, else a shot's or a title screen's (a game
        libretro has no box of); None when no repository of its system has a picture of it. repo: the
        one its dat names, looked in first."""
        for repo in repos_for(key, system, repo):
            for kind in ("box", "snap", "title"):
                name = best(self.listing(repo, kind), stem, title)
                if name:
                    return repo, name
        return None

    def game(self, key, system, stem, title, repo=None):
        """Look for a game's pictures and keep them: covers.json's entry for it (by: the name looked by)."""
        from kodyfin import pngscale
        entry = {"at": int(self.now()), "name": "", "box": False, "shot": False, "hero": False, "by": stem}
        found = self.find(key, system, stem, title, repo)
        if not found:
            self.log("{}: no pictures".format(key))
            return entry
        repo, name = found
        entry["name"], entry["repo"] = name, repo
        paths = files_of(self.root, key)
        os.makedirs(os.path.dirname(paths["box"]), exist_ok=True)

        def between(rows):
            return self.pause()

        def keep(kind, data):
            target = paths[kind]
            with open(target + ".tmp", "wb") as handle:
                handle.write(data)
            os.replace(target + ".tmp", target)
            entry[kind] = True

        screen = shape_of(system) == "screen"
        if screen:  # an arcade card shows its screen: the title screen, else a shot (never the flyer)
            moving = self.picture(repo, "title", name) or self.picture(repo, "snap", name)
            box = None
        else:
            moving = self.picture(repo, "snap", name) or self.picture(repo, "title", name)
            box = self.picture(repo, "box", name)
        try:
            if screen and moving:
                keep("box", pngscale.to_cover(moving, *SCREEN_BOX, between=between))
            elif box:
                keep("box", pngscale.to_fit(box, *BOX, between=between))
            if moving:
                keep("shot", pngscale.to_cover(moving, *CARD, between=between))
                keep("hero", pngscale.to_cover(moving, *HERO, between=between))
        except pngscale.Stopped:
            raise Stopped()
        except pngscale.PngError as error:
            self.log("{}: {} unread ({})".format(key, name, error))
        entry["v"] = int(self.now())
        self.log("{}: {} ({})".format(key, name, ", ".join(kind for kind in ("box", "shot", "hero") if entry[kind])
                                       or "nothing usable"))
        return entry
