"""Juegos' fingerprints (docs/retro.md, Pictures and data): a game is known by the CRC32 of its dump, as
libretro's database lists each one, so a file named in the household's own words still finds its
official name, its versions' tags and its pictures (kodyfin.gamecovers: the thumbnails are named after the
database's names).

The CRC: a zip's game has it in the zip's own directory, read for free; any other file is hashed once in
the background, a band at a time (a stop resumes where it left), and kept by its path, size and time.
A NES file without its iNES header and a Super Nintendo file without a copier's 512 bytes give a second
CRC, as the database lists NES dumps headerless too and Super Nintendo ones only so. A PlayStation game's
is its first track's, as Redump lists it (a .cue's first file, an .m3u's first disc); a .chd, .pbp, .iso
or .7z has none that applies.

The database: libretro-database's dats of the systems Juegos lists (No-Intro's; Redump's for the
PlayStation), each fetched whole from GitHub once and kept as a table of CRC and name, asked again (with
its ETag: unchanged, it costs nothing) a week later at the soonest and only while a game of its system is
still unknown; a system's second dat (Game Boy Color's for a Game Boy folder...) only when its first
lacks a game. A name is the dump's own (its rom's file name; Redump's game), which libretro-thumbnails'
pictures are named after.

Kept in Juegos' own folder (Juegos/.kodyfin): crcs.json, {path under Juegos: size, time, crc, alt, name,
dat, looked}, which kodyfin.games.make_index reads (read_names); dats/<dat>.tsv, "CRC<TAB>name" a line;
and dats/dats.json, when each was checked and changed, and its ETag.

What leaves the TV: the names of the systems Juegos holds (their dats' addresses). Never a file, a CRC,
a file's name nor anything else of the household's. No Kodi imports."""

import gzip
import json
import os
import re
import time
import zipfile
import zlib

from kodyfin import gamecovers, games

DATABASE = "https://raw.githubusercontent.com/libretro/libretro-database/master/metadat/{folder}/{name}.dat"
NO_INTRO, REDUMP = "no-intro", "redump"
# Each system's dats, in the order they are looked in (libretro's names, as its thumbnails' repositories)
DATS = {
    "nes": ((NO_INTRO, "Nintendo - Nintendo Entertainment System"),),
    "snes": ((NO_INTRO, "Nintendo - Super Nintendo Entertainment System"), (NO_INTRO, "Nintendo - Satellaview"),
             (NO_INTRO, "Nintendo - Sufami Turbo")),
    "n64": ((NO_INTRO, "Nintendo - Nintendo 64"),),
    "gb": ((NO_INTRO, "Nintendo - Game Boy"), (NO_INTRO, "Nintendo - Game Boy Color")),
    "gbc": ((NO_INTRO, "Nintendo - Game Boy Color"), (NO_INTRO, "Nintendo - Game Boy")),
    "gba": ((NO_INTRO, "Nintendo - Game Boy Advance"),),
    "vb": ((NO_INTRO, "Nintendo - Virtual Boy"),),
    "pokemini": ((NO_INTRO, "Nintendo - Pokemon Mini"),),
    "md": ((NO_INTRO, "Sega - Mega Drive - Genesis"),),
    "sms": ((NO_INTRO, "Sega - Master System - Mark III"),),
    "gg": ((NO_INTRO, "Sega - Game Gear"),),
    "sg1000": ((NO_INTRO, "Sega - SG-1000"),),
    "32x": ((NO_INTRO, "Sega - 32X"),),
    "pce": ((NO_INTRO, "NEC - PC Engine - TurboGrafx 16"), (NO_INTRO, "NEC - PC Engine SuperGrafx")),
    "ngp": ((NO_INTRO, "SNK - Neo Geo Pocket Color"), (NO_INTRO, "SNK - Neo Geo Pocket")),
    "wswan": ((NO_INTRO, "Bandai - WonderSwan Color"), (NO_INTRO, "Bandai - WonderSwan")),
    "a2600": ((NO_INTRO, "Atari - 2600"),),
    "a7800": ((NO_INTRO, "Atari - 7800"),),
    "lynx": ((NO_INTRO, "Atari - Lynx"),),
    "vectrex": ((NO_INTRO, "GCE - Vectrex"),),
    "ps1": ((REDUMP, "Sony - PlayStation"),),
}
FOLDER = "dats"  # in Juegos' own folder (kodyfin.games.META)
STATE = "dats.json"
WEEK = 7 * 86400  # a dat is asked again after this at the soonest, and only for a game it lacks
CHUNK = 2 << 20  # bytes hashed between two pauses
LINES = 4000  # a dat's lines read between two pauses
ZIPS = 20  # zips' directories read in one step, a pause before each
NO_CRC = (".7z", ".chd", ".pbp", ".iso", ".img", ".mdf", ".toc", ".ccd", ".cso")
ROM = re.compile(r'^rom \( name "(.*)" size \d+ crc ([0-9A-Fa-f]{8})\b')
NAME = re.compile(r'^name "(.*)"$')

Stopped, Unreachable = gamecovers.Stopped, gamecovers.Unreachable


def url_of(folder, dat):
    from urllib.parse import quote
    return DATABASE.format(folder=folder, name=quote(dat))


def headerless(system, head, size):
    """How many bytes at a file's start the database leaves out of a second CRC: a NES file's iNES
    header (16), a Super Nintendo copier's (512, a size 512 over a whole KB); 0 when none."""
    if system == "nes" and head[:4] == b"NES\x1a":
        return 16
    if system == "snes" and size % 1024 == 512:
        return 512
    return 0


def source_of(path, system):
    """What a listed file's CRC is of: ("zip", the zip) for its game, ("file", the file) for a cartridge's
    file or a PlayStation sheet's first track; None when no CRC of it is in the database."""
    if system not in DATS:
        return None
    ext = games.extension(path)
    if ext == ".zip":
        return "zip", path
    if ext in (".cue", ".m3u"):
        listed = games.sheet_files(path)
        if not listed:
            return None
        inner = os.path.join(os.path.dirname(path), *listed[0].split("/"))
        return source_of(inner, system) if ext == ".m3u" else ("file", inner)
    if ext in NO_CRC or (system == "ps1" and ext != ".bin"):
        return None
    return "file", path


def _stat(path):
    try:
        found = os.stat(path)
    except OSError:
        return None
    return found.st_size, int(found.st_mtime)


class Hashing(object):
    """A CRC worked out a band at a time: crc of every byte, alt of those after skip (0: none)."""

    def __init__(self, skip=0):
        self.skip, self.offset, self.crc, self.alt = skip, 0, 0, 0

    def feed(self, data):
        self.crc = zlib.crc32(data, self.crc)
        if self.skip:
            start = max(0, self.skip - self.offset)
            if start < len(data):
                self.alt = zlib.crc32(memoryview(data)[start:], self.alt)
        self.offset += len(data)

    def result(self):
        return "{:08X}".format(self.crc), ("{:08X}".format(self.alt) if self.skip else "")


def hash_stream(handle, hashing, between=lambda: False):
    """Feed what is left of a file to its hashing, a band at a time, between() before each (True stops:
    Stopped, the hashing kept where it is)."""
    while True:
        if between():
            raise Stopped()
        data = handle.read(CHUNK)
        if not data:
            return hashing.result()
        hashing.feed(data)


def zip_crcs(path, system, between=lambda: False):
    """(crc, alt) of a zip's game: its CRC from the zip's directory; alt read through only when its
    header asks for one. None when the zip holds no one game."""
    found = games.zip_game(path)
    if not found:
        return None
    try:
        with zipfile.ZipFile(path) as packed:
            info = packed.getinfo(found[0])
            crc = "{:08X}".format(info.CRC)
            with packed.open(info) as member:
                skip = headerless(system, member.read(16), info.file_size)
            if not skip:
                return crc, ""
            with packed.open(info) as member:
                return crc, hash_stream(member, Hashing(skip), between)[1]
    except (OSError, zipfile.BadZipFile, ValueError, RuntimeError, EOFError, KeyError):
        return None


def parse_dat(text, folder=NO_INTRO, between=lambda: False):
    """{CRC: name} of a clrmamepro dat as libretro-database keeps them: No-Intro's each rom's own name
    (its file name, which the thumbnails follow), Redump's each game's name by its first track. A CRC two
    entries share keeps the one that stands for its game best (kodyfin.games.preference)."""
    table, game, first = {}, None, False
    for number, line in enumerate(text.splitlines()):
        if number % LINES == LINES - 1 and between():
            raise Stopped()
        line = line.strip()
        if line.startswith("game ("):
            game, first = "", True
        elif line == ")":
            game = None
        elif game is None:
            continue
        elif line.startswith("name "):
            found = NAME.match(line)
            game = found.group(1) if found else game
        elif line.startswith("rom ("):
            found = ROM.match(line)
            if not found or (folder == REDUMP and not first):
                continue
            first = False
            stem, _, ext = found.group(1).rpartition(".")
            name = (stem if stem and re.match(r"^[A-Za-z0-9]{1,4}$", ext) else found.group(1)) \
                if folder != REDUMP else game
            if not name:
                continue
            crc = found.group(2).upper()
            if crc == "00000000":  # an empty file's: never a game
                continue
            if crc not in table or games.preference(name) < games.preference(table[crc]):
                table[crc] = name
    return table


def listed(index):
    """[(path, system)] of every file Juegos lists, each game's versions too, whose system has dats."""
    found = []
    for game in (index or {}).get("games", []):
        system = game.get("system")
        if system not in DATS:
            continue
        paths = [variant[0] for variant in game.get("variants") or []] or [game.get("path")]
        found.extend((path, system) for path in paths if path)
    return found


class Identifier(object):
    """Juegos' fingerprints, a step at a time: get(url, headers) -> (status, headers, body) asks the web
    (the service's, on urllib; the tests' fake one); pause() runs before every request and between() between
    CPU steps (True stops: Stopped). folder: where crcs.json and the dats are kept (Juegos/.kodyfin; the
    PC tool's a temporary one)."""

    def __init__(self, folder, root, get, pause=lambda: False, between=lambda: False, now=time.time,
                 log=lambda message: None):
        self.folder, self.root, self.get = folder, root, get
        self.pause, self.between, self.now, self.log = pause, between, now, log
        self.files = None  # crcs.json's, read once
        self.dats = None  # dats.json's
        self.tables = {}  # dat: {CRC: name}, read when first needed
        self.partial = {}  # a file hashed in part: path: (size, time, Hashing)
        self.named = False  # a game's name came or changed since the caller last looked
        self.dirty = False  # what is kept changed in this step

    # ----- what is kept ------------------------------------------------------------------------------

    def path_of(self, *parts):
        return os.path.join(self.folder, *parts)

    def load(self):
        if self.files is None:
            self.files = _read(self.path_of(games.FINGERPRINTS)).get("files") or {}
            self.dats = _read(self.path_of(FOLDER, STATE)).get("dats") or {}

    def save(self):
        _write(self.path_of(games.FINGERPRINTS), {"version": 1, "files": self.files})
        _write(self.path_of(FOLDER, STATE), {"version": 1, "dats": self.dats})

    def table(self, dat):
        if dat not in self.tables:
            table = {}
            try:
                with open(self.path_of(FOLDER, dat + ".tsv"), encoding="utf-8") as handle:
                    for line in handle:
                        crc, _, name = line.rstrip("\n").partition("\t")
                        if name:
                            table[crc] = name
            except OSError:
                pass
            self.tables[dat] = table
        return self.tables[dat]

    def rel(self, path):
        return os.path.relpath(path, self.root).replace(os.sep, "/")

    # ----- the steps ------------------------------------------------------------------------------------

    def step(self, files):
        """One step nearer every listed file's name (files: [(path, system)], as listed() gives them): the
        fingerprints that are missing or stale (a few zips, or one file hashed), else a dat a game waits for,
        else a week-old dat a game is still unknown to. True when something was done (call again), False
        when nothing is left."""
        self.load()
        self.dirty = False
        stale, settled, rels = [], [], set()
        for path, system in files:
            source = source_of(path, system)
            stat = _stat(source[1]) if source else None
            if not stat:
                continue
            rel = self.rel(path)
            rels.add(rel)
            entry = self.files.get(rel)
            if not entry or (entry.get("size"), entry.get("time")) != stat:
                stale.append((rel, system, source, stat))
            elif entry.get("crc"):
                settled.append((rel, system))
        try:
            if stale:
                self.fingerprint(stale)
                return True
            for rel, system in settled:
                wanted = self.look(self.files[rel], system)
                if wanted:
                    self.fetch(*wanted)
                    return True
            for system in sorted({system for rel, system in settled if not self.files[rel].get("name")}):
                for folder, dat in DATS[system]:
                    if self.now() - self.dats.get(dat, {}).get("checked", 0) > WEEK:
                        self.fetch(folder, dat)
                        return True
            if set(self.files) - rels:  # files Juegos no longer lists
                self.files = {rel: entry for rel, entry in self.files.items() if rel in rels}
                self.dirty = True
            self.tables = {}  # every name in: the tables leave memory until a game needs one again
            return False
        finally:
            if self.dirty:
                self.save()

    def fingerprint(self, stale):
        """The CRCs of the stale files: up to ZIPS zips (their directories), else one file hashed."""
        zips = [item for item in stale if item[2][0] == "zip"][:ZIPS]
        for rel, system, source, stat in zips or stale[:1]:
            if self.between():
                raise Stopped()
            if source[0] == "zip":
                crcs = zip_crcs(source[1], system, self.between)
            else:
                crcs = self.hash_file(source[1], system, stat)
            entry = {"size": stat[0], "time": stat[1]}
            if crcs:
                entry["crc"] = crcs[0]
                if crcs[1]:
                    entry["alt"] = crcs[1]
            old = self.files.get(rel) or {}
            if old.get("name") and old.get("crc") == entry.get("crc") and old.get("alt") == entry.get("alt"):
                entry.update(name=old["name"], dat=old.get("dat", ""), looked=old.get("looked", 0))
            elif old.get("name"):
                self.named = True  # another dump under its name: its old name goes
            self.files[rel] = entry
            self.dirty = True
            self.log("{}: {}".format(os.path.basename(source[1]), entry.get("crc") or "unread"))

    def hash_file(self, path, system, stat):
        """(crc, alt) of a file, resuming a hash a stop left; None when it cannot be read."""
        known = self.partial.get(path)
        hashing = known[2] if known and known[:2] == stat else None
        try:
            with open(path, "rb") as handle:
                if hashing is None:
                    hashing = Hashing(headerless(system, handle.read(16), stat[0]))
                    handle.seek(0)
                else:
                    handle.seek(hashing.offset)
                self.partial = {path: (stat[0], stat[1], hashing)}
                found = hash_stream(handle, hashing, self.between)
        except OSError:
            found = None
        self.partial = {}
        return found

    def look(self, entry, system):
        """Look a fingerprint up when it never was or a dat of its system changed since: its name and dat,
        or "" when every dat of its system was read and none has it. (folder, dat) when a dat still to
        fetch may have it, else None."""
        changed = max([self.dats[dat].get("changed", 0) for _, dat in DATS[system] if dat in self.dats] or [0])
        if "name" in entry and entry.get("looked", 0) >= changed:
            return None
        for folder, dat in DATS[system]:
            if dat not in self.dats:
                return folder, dat
            table = self.table(dat)
            for crc in (entry.get("crc"), entry.get("alt")):
                if crc and crc in table:
                    self._found(entry, table[crc], dat)
                    return None
        self._found(entry, "", "")
        return None

    def _found(self, entry, name, dat):
        if entry.get("name", "") != name or entry.get("dat", "") != dat:
            self.named = self.named or bool(name or entry.get("name"))
        entry.update(name=name, dat=dat, looked=int(self.now()))
        self.dirty = True

    def fetch(self, folder, dat):
        """A dat, whole, kept as its table: asked with its ETag when one is kept (unchanged: 304, nothing
        read). A dat GitHub no longer has is an empty table, asked again a week later."""
        if self.pause():
            raise Stopped()
        known = self.dats.get(dat) or {}
        table_path = self.path_of(FOLDER, dat + ".tsv")
        headers = {"Accept-Encoding": "gzip"}
        if known.get("etag") and os.path.isfile(table_path):
            headers["If-None-Match"] = known["etag"]
        try:
            status, answer, body = self.get(url_of(folder, dat), headers)
        except OSError as error:
            raise Unreachable(str(error))
        answer = {key.lower(): value for key, value in (answer or {}).items()}
        now = int(self.now())
        if status == 304:
            known["checked"] = now
            self.dats[dat] = known
            self.dirty = True
            self.log("dat of {}: unchanged".format(dat))
            return
        if status in (403, 429):
            wait = str(answer.get("retry-after") or "")
            raise Unreachable("refused ({})".format(status), until=time.time() + int(wait) if wait.isdigit() else None)
        if status >= 500:
            raise Unreachable("answered {}".format(status))
        table = {}
        if status == 200:
            if answer.get("content-encoding") == "gzip" or (body or b"")[:2] == b"\x1f\x8b":
                try:
                    body = gzip.decompress(body)
                except (OSError, EOFError, zlib.error):
                    raise Unreachable("an answer that is no dat")
            table = parse_dat(body.decode("utf-8", "replace"), folder, self.between)
        os.makedirs(os.path.dirname(table_path), exist_ok=True)
        with open(table_path + ".tmp", "w", encoding="utf-8") as handle:
            handle.write("".join("{}\t{}\n".format(crc, table[crc]) for crc in sorted(table)))
        os.replace(table_path + ".tmp", table_path)
        self.tables[dat] = table
        self.dirty = True
        self.dats[dat] = {"checked": now, "changed": now, "etag": answer.get("etag", "") if status == 200 else "",
                          "count": len(table)}
        self.log("dat of {}: {} dumps".format(dat, len(table)) if status == 200 else
                 "dat of {}: none ({})".format(dat, status))

    def run(self, files, steps=10000):
        """Every step at once, as the PC's tool asks: True when nothing is left."""
        for _ in range(steps):
            if not self.step(files):
                return True
        return False

    def names(self):
        """{path: (name, dat)} of the files named, as kodyfin.games.read_names gives Juegos' own."""
        self.load()
        return {os.path.join(self.root, *rel.split("/")): (entry["name"], entry.get("dat") or "")
                for rel, entry in self.files.items() if entry.get("name")}

    def facts(self, path):
        """What is kept of a file: its size, time, crc, alt, name, dat; {} when nothing."""
        self.load()
        return dict(self.files.get(self.rel(path)) or {})


def _read(path):
    try:
        with open(path, encoding="utf-8") as handle:
            found = json.load(handle)
    except (OSError, ValueError):
        return {}
    return found if isinstance(found, dict) else {}


def _write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path + ".tmp", "w", encoding="utf-8") as handle:
        json.dump(data, handle, ensure_ascii=False, sort_keys=True)
    os.replace(path + ".tmp", path)
