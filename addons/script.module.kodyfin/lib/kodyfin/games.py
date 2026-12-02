"""Games (docs/retro.md): the systems Juegos knows, each with the folder of Juegos it lives in, the Kodi
core that plays it (one of the 38 on the TV) and the cores a game's page may offer instead; how a file
says which system it is (its folder, its extension, its header, a zip's one game, an arcade set's name);
titles and one entry per game; and the intake that sorts what arrives into its system's folder.
No Kodi imports: the plugin, the service, tools/tvnight.py and the tests share it.

Juegos is one folder ("Almacenamiento interno › Juegos" on the TV): a folder per system, named as people
say them (NES, Super Nintendo, Mega Drive...), and its top level, where anything dropped is sorted.
Download (Send Files to TV's folder) is read too, and only the games found there are ever touched."""

import gzip
import io
import os
import re
import shutil
import struct
import time
import unicodedata
import zipfile
from collections import namedtuple

# ----- the systems ---------------------------------------------------------------------------------

PLAYS, BIOS, CANNOT = "plays", "bios", "cannot"

# key: the code's name for it. name: its folder in Juegos and what the UI says. extensions: those only
# this system takes, which say it wherever a file is; folder_only: those it shares (.bin, .cue, .zip...)
# or other files use too (a README.md, a Mac's .dmg, a certificate's .crt), which say it only inside its
# folder or once a header told; names: when set, only files of these names
# are games (Quake's pak0.pak). aliases: other folder names taken as it (the user's own sorting wins).
# status: PLAYS, BIOS (the core needs a BIOS file, which Kodyfin does not handle yet: sorted, never
# listed) or CANNOT (no core on this device runs it: sorted, never listed). discs: the core reads an
# .m3u of a game's discs, which the intake writes for a "(Disc N)" set
System = namedtuple("System", "key name core alternatives extensions folder_only names aliases status discs")


def system(key, name, core=None, extensions=(), folder_only=(), alternatives=(), names=(), aliases=(),
           status=PLAYS, discs=False):
    return System(key, name, "game.libretro." + core if core else None,
                  tuple("game.libretro." + alt for alt in alternatives), tuple(extensions), tuple(folder_only),
                  tuple(names), tuple(aliases), status, discs)


DISC_IMAGES = (".cue", ".chd", ".iso", ".m3u")
SYSTEMS = (
    system("nes", "NES", "nestopia", (".nes", ".unf", ".unif"), (".zip",),
           aliases=("Nintendo", "Famicom", "Nintendo Entertainment System")),
    system("fds", "Famicom Disk System", "nestopia", (".fds",), (".zip",), aliases=("FDS",), status=BIOS),
    system("snes", "Super Nintendo", "snes9x", (".sfc", ".smc", ".swc", ".fig", ".bs"), (".zip",),
           alternatives=("snes9x2010",), aliases=("SNES", "Super Famicom", "Super NES")),
    system("n64", "Nintendo 64", "mupen64plus-nx", (".n64", ".z64", ".v64"), (".zip",), aliases=("N64",)),
    system("gb", "Game Boy", "gambatte", (".gb",), (".dmg", ".gbc", ".zip"), alternatives=("mgba",),
           aliases=("GB", "Gameboy")),
    system("gbc", "Game Boy Color", "gambatte", (".gbc",), (".gb", ".zip"), alternatives=("mgba",),
           aliases=("GBC", "Gameboy Color")),
    system("gba", "Game Boy Advance", "mgba", (".gba",), (".zip",), alternatives=("vba-next",),
           aliases=("GBA", "Gameboy Advance")),
    system("vb", "Virtual Boy", "beetle-vb", (".vboy",), (".vb", ".bin", ".zip")),
    system("pokemini", "Pokémon Mini", "pokemini", (".min",), (".zip",), aliases=("Pokemon Mini",)),
    system("gw", "Game & Watch", "gw", (".mgw",), (".zip",), aliases=("Game and Watch", "Game Watch")),
    system("md", "Mega Drive", "genplus", (".gen", ".smd"), (".md", ".bin", ".zip"),
           alternatives=("picodrive",), aliases=("Megadrive", "Genesis", "Sega Genesis", "Sega Mega Drive")),
    system("sms", "Master System", "genplus", (".sms",), (".zip",), alternatives=("picodrive",),
           aliases=("Sega Master System", "SMS")),
    system("gg", "Game Gear", "genplus", (".gg",), (".zip",), alternatives=("picodrive",),
           aliases=("Sega Game Gear", "GG")),
    system("sg1000", "SG-1000", "genplus", (".sg",), (".zip",), aliases=("Sega SG-1000",)),
    system("32x", "32X", "picodrive", (".32x",), (".zip",), aliases=("Sega 32X", "Mega Drive 32X")),
    system("megacd", "Mega CD", "genplus", (), DISC_IMAGES, aliases=("Sega CD", "Mega-CD"), status=BIOS,
           discs=True),
    system("ps1", "PlayStation", "pcsx-rearmed", (), DISC_IMAGES + (".pbp", ".img", ".bin", ".mdf", ".toc"),
           aliases=("PS1", "PSX", "PSOne", "PS One", "PlayStation 1", "Sony PlayStation"), discs=True),
    system("pce", "PC Engine", "beetle-pce-fast", (".pce",), (".zip",),
           aliases=("TurboGrafx-16", "TurboGrafx 16", "PCE", "TG16")),
    system("pcecd", "PC Engine CD", "beetle-pce-fast", (), (".cue", ".chd", ".ccd", ".m3u"),
           aliases=("TurboGrafx-CD", "PCE CD"), status=BIOS, discs=True),
    system("ngp", "Neo Geo Pocket", "race", (".ngp", ".ngc", ".ngpc", ".npc"), (".zip",),
           aliases=("Neo Geo Pocket Color", "NGP", "NGPC")),
    system("wswan", "WonderSwan", "beetle-wswan", (".ws", ".wsc", ".pc2"), (".zip",),
           aliases=("WonderSwan Color",)),
    # Arcade games are zip sets named as their emulator knows them (sf2.zip): FinalBurn Neo, else MAME
    # 2003-Plus, as arcade.tsv.gz says per set (tools/arcade_dat.py)
    system("arcade", "Arcade", "fbneo", (), (".zip", ".7z"), alternatives=("mame2003_plus", "mame2003_midway"),
           aliases=("Arcades", "Recreativas", "MAME", "FBNeo", "FinalBurn Neo", "FBA", "Neo Geo")),
    system("a2600", "Atari 2600", "stella", (".a26",), (".bin", ".zip"), aliases=("2600", "Atari VCS")),
    system("a7800", "Atari 7800", "prosystem", (".a78",), (".bin", ".zip"), aliases=("7800",)),
    system("lynx", "Atari Lynx", "handy", (".lnx",), (".lyx", ".o", ".zip"), aliases=("Lynx",), status=BIOS),
    system("jaguar", "Atari Jaguar", None, (".j64", ".jag"), (".zip",), aliases=("Jaguar",), status=CANNOT),
    system("vectrex", "Vectrex", "vecx", (".vec",), (".bin", ".zip")),
    system("zx", "ZX Spectrum", "fuse", (".tzx", ".z80", ".szx", ".rzx", ".scl", ".trd"), (".tap", ".sna", ".dsk", ".zip"),
           aliases=("Spectrum", "Sinclair ZX Spectrum", "ZX")),
    system("cpc", "Amstrad CPC", "cap32", (".cdt", ".cpr"), (".dsk", ".sna", ".tap", ".zip"), aliases=("Amstrad", "CPC")),
    system("msx", "MSX", "fmsx", (".mx1", ".mx2"), (".rom", ".dsk", ".cas", ".zip"), aliases=("MSX2",), status=BIOS),
    system("c64", "Commodore 64", "vice_x64", (".d64", ".t64", ".prg", ".g64", ".x64", ".p00", ".d71", ".d81"),
           (".crt", ".tap", ".zip"), aliases=("C64", "Commodore")),
    system("amiga", "Amiga", "uae4arm", (".adf", ".adz", ".dms", ".ipf"), (".hdf", ".lha", ".zip"),
           aliases=("Commodore Amiga",), status=BIOS),
    system("dos", "DOS", "dosbox-pure", (".dosz",), (".zip", ".exe", ".com", ".bat", ".iso", ".img", ".conf"),
           aliases=("MS-DOS", "MSDOS", "PC")),
    # A ScummVM game is its data folder with a .scummvm file naming the game (ScummVM/<game>/<id>.scummvm)
    system("scummvm", "ScummVM", "scummvm", (".scummvm",)),
    system("doom", "Doom", "prboom", (), (".wad", ".iwad", ".pwad")),
    system("quake", "Quake", "tyrquake", (), (".pak",), names=("pak0.pak",)),
    system("wolf3d", "Wolfenstein 3D", "ecwolf", (".wl6", ".wl1", ".sod", ".sdm", ".n3d"),
           aliases=("Wolfenstein", "Wolf3D")),
    system("pico8", "PICO-8", "retro8", (".p8", ".p8.png"), aliases=("PICO8", "Pico 8")),
    # Systems no core on the Streamer runs: their games are sorted into their folder, never listed
    system("psp", "PSP", None, (".cso",), (".iso", ".pbp", ".chd"), aliases=("PlayStation Portable",), status=CANNOT),
    system("nds", "Nintendo DS", None, (".nds",), (".zip",), aliases=("DS", "NDS"), status=CANNOT),
    system("n3ds", "Nintendo 3DS", None, (".3dsx",), (".3ds", ".cia", ".cci", ".cxi"), aliases=("3DS",),
           status=CANNOT),
    system("saturn", "Saturn", None, (), DISC_IMAGES + (".ccd", ".mds", ".bin"), aliases=("Sega Saturn",),
           status=CANNOT),
    system("dreamcast", "Dreamcast", None, (".cdi", ".gdi"), (".chd", ".cue", ".m3u"), aliases=("Sega Dreamcast",),
           status=CANNOT),
    system("gamecube", "GameCube", None, (".gcm",), (".iso", ".gcz", ".rvz", ".wia", ".ciso"),
           aliases=("Nintendo GameCube", "NGC"), status=CANNOT),
    system("wii", "Wii", None, (".wbfs",), (".iso", ".gcz", ".rvz", ".wia", ".ciso", ".wad"), aliases=("Nintendo Wii",),
           status=CANNOT),
    system("ps2", "PlayStation 2", None, (), (".iso", ".chd", ".bin", ".cue"), aliases=("PS2",), status=CANNOT),
)
BY_KEY = {entry.key: entry for entry in SYSTEMS}

# Games that are a core of their own: Kodi starts them with no file (RunAddon), their data in the core
# (Cave Story's freeware data comes with game.libretro.nx)
Standalone = namedtuple("Standalone", "core title")
STANDALONE = (Standalone("game.libretro.mrboom", "Mr.Boom"), Standalone("game.libretro.dinothawr", "Dinothawr"),
              Standalone("game.libretro.2048", "2048"), Standalone("game.libretro.nx", "Cave Story"))

# Every core Juegos names: the 38 on the TV (1 December 2026), for tools/tvnight.py and the intake
CORES = tuple(sorted({entry.core for entry in SYSTEMS if entry.core}
                     | {alt for entry in SYSTEMS for alt in entry.alternatives} | {game.core for game in STANDALONE}))
# How a core takes a game kept in a zip (Kodi 22's index, android-armv7): it opens zips itself, or it
# reads through Kodi's files (a zip:// path), or neither (the game is unpacked to Kodi's temp first)
READS_ZIP = frozenset("game.libretro." + core for core in (
    "fbneo", "mame2003_plus", "mame2003_midway", "fuse", "cap32", "vice_x64", "uae4arm", "dosbox-pure", "prboom"))
KODI_FILES = frozenset("game.libretro." + core for core in (
    "nestopia", "snes9x", "snes9x2010", "gambatte", "mgba", "vba-next", "mupen64plus-nx", "beetle-wswan", "beetle-vb",
    "pokemini", "gw", "handy", "stella", "prosystem", "vecx", "retro8"))


def _fold(text):
    """A name compared loosely: no accents, no case, letters and digits only."""
    text = unicodedata.normalize("NFKD", text)
    return "".join(char for char in text.casefold() if char.isalnum())


BY_FOLDER = {}
for _entry in SYSTEMS:
    for _name in (_entry.name, _entry.key) + _entry.aliases:
        BY_FOLDER.setdefault(_fold(_name), _entry)
# Extensions only one system takes say it wherever a file is
_OWNERS = {}
for _entry in SYSTEMS:
    for _ext in _entry.extensions:
        _OWNERS.setdefault(_ext, []).append(_entry)
UNIQUE = {ext: entries[0] for ext, entries in _OWNERS.items() if len(entries) == 1}
SHEETS = (".cue", ".gdi", ".ccd", ".m3u")
ARCHIVES = (".zip", ".7z")
# Every extension the intake may sort: what Enviar juegos (the TV's page) accepts too
ACCEPTED = frozenset(ext for entry in SYSTEMS for ext in entry.extensions + entry.folder_only) | \
    frozenset(SHEETS + ARCHIVES + (".bin", ".img", ".iso", ".chd", ".sub", ".raw"))


def accepted(name):
    """Whether a file name has an extension the intake may sort (Enviar juegos takes only these)."""
    return extension(name) in ACCEPTED and not name.startswith(".") and not name.lower().endswith(".part")


def folder_system(name):
    """The system a folder of Juegos stands for, by its name, an alias or the code's name, or None."""
    return BY_FOLDER.get(_fold(name))


# ----- where Juegos is -------------------------------------------------------------------------------

ANDROID_STORAGE = "/storage/emulated/0"
FOLDER = "Juegos"
HOME_FOLDER = "special://home/Juegos"
DOWNLOAD = "Download"  # Send Files to TV's folder (Descargas), read on Android only
META = ".kodyfin"  # Juegos' own data inside it (titles.json of the free games): a dot-folder, never sorted
TITLES = "titles.json"
FINGERPRINTS = "crcs.json"  # each listed file's CRC and the database's name for it (kodyfin.gamedats)


def android():
    return os.path.isdir(ANDROID_STORAGE)


def library_root(translate):
    """Juegos' folder: the shared storage's on Android (/storage/emulated/0/Juegos), else Kodi's home's
    (translate: xbmcvfs.translatePath, given special://home/Juegos)."""
    if android():
        return ANDROID_STORAGE + "/" + FOLDER
    return translate(HOME_FOLDER).rstrip("/\\")


def inboxes(root):
    """[(folder, depth, loud)] where the intake looks: Juegos' top level and what is in its folders that
    are no system's (loud: what it cannot sort is reported), and on Android Download (quiet: only the
    games found there are touched, nothing else is ever said of it)."""
    found = [(root, 2, True)]
    if android():
        found.append((ANDROID_STORAGE + "/" + DOWNLOAD, 2, False))
    return found


# ----- names and titles --------------------------------------------------------------------------------

TAG = re.compile(r"\s*[\(\[][^\)\]]*[\)\]]")
TAG_TEXT = re.compile(r"[\(\[]([^\)\]]*)[\)\]]")
DISC = re.compile(r"\s*\((?:Disc|Disk|CD)\s*(\d+)(?:\s*of\s*\d+)?\)", re.I)
ARTICLES = ("The", "A", "An", "El", "La", "Los", "Las", "Le", "Les", "L'", "Der", "Die", "Das", "Il", "Lo", "Gli",
            "Un", "Una", "Une", "Ein", "Eine", "Os", "As")
_ARTICLE = re.compile(r"^(.*?),\s*(" + "|".join(re.escape(article) for article in ARTICLES) + r")$", re.I)
GENERIC = {"pak0"}
GENERIC_FOLDERS = {"id1", "data", "game"}


def extension(name):
    """A file's extension, lower case: PICO-8's carts keep their double one (.p8.png)."""
    lower = name.lower()
    if lower.endswith(".p8.png"):
        return ".p8.png"
    return os.path.splitext(lower)[1]


def stem_of(name):
    ext = extension(name)
    return name[:-len(ext)] if ext else name


def clean_title(text):
    """A title as a person writes it from a file's or a set's name: no tags in brackets, no underscores,
    No-Intro's moved articles and subtitles put back ("Legend of Zelda, The - A Link to the Past (Europe)"
    is "The Legend of Zelda: A Link to the Past"), an arcade set's other names dropped."""
    text = TAG.sub("", text.replace("_", " ")).split(" / ")[0]
    parts = []
    for part in re.split(r"\s+-\s+", text):
        part = " ".join(part.split()).strip(" -")
        if not part:
            continue
        moved = _ARTICLE.match(part)
        if moved:
            article = moved.group(2)
            part = article + ("" if article.endswith("'") else " ") + moved.group(1)
        parts.append(part)
    title = ": ".join(parts)
    return title[:1].upper() + title[1:] if title else text.strip()


def title_of(relative):
    """A title from a file's path under its system's folder: a data folder's generic main file (pak0.pak,
    a .scummvm) takes its folder's name."""
    parts = [part for part in re.split(r"[\\/]", relative) if part]
    name = parts[-1] if parts else relative
    stem = stem_of(name)
    if (stem.lower() in GENERIC or extension(name) == ".scummvm") and len(parts) > 2:
        up = 2
        while up < len(parts) and parts[-up].lower() in GENERIC_FOLDERS:
            up += 1  # Quake's id1/: the game's folder is the one above (Quake's own, at worst)
        stem = parts[-up]
    return clean_title(stem) or name


# Regions by how the household is served best: Spain's or Europe's first, then the USA's, then Japan's
REGION_RANKS = {"spain": 0, "es": 0, "s": 0, "europe": 1, "world": 1, "e": 1, "w": 1, "ue": 1, "jue": 1, "eu": 1,
                "usa": 2, "us": 2, "u": 2, "ju": 2, "japan": 3, "j": 3, "jp": 3}
OTHER_REGIONS = {"germany", "france", "italy", "brazil", "korea", "china", "asia", "australia", "canada",
                 "netherlands", "sweden", "russia", "taiwan", "hong kong", "scandinavia", "portugal", "g", "f", "i",
                 "k", "b", "c", "a", "nl", "sw", "unk"}
FLAWS = {"beta", "proto", "prototype", "demo", "sample", "pirate", "hack", "unl", "aftermarket", "kiosk", "program",
         "alt", "bootleg", "test"}
BAD_FLAGS = re.compile(r"^(b|h|t|o|a|f|p)\d*\b", re.I)


def tags_of(name):
    return [tag.strip() for tag in TAG_TEXT.findall(name)]


def preference(name):
    """How good a version is to stand for its game, lower first: no beta, prototype, hack or bad dump;
    Spain's or Europe's, then the USA's, then Japan's; Spanish among its languages; the latest revision."""
    region, flaws, revision, spanish, good = 1.5, 0, 0.0, 0, 0
    regions_seen = []
    for tag in tags_of(name):
        lowered = tag.lower()
        if BAD_FLAGS.match(lowered) and len(lowered) < 6:
            flaws += 1
            continue
        if lowered == "!":
            good = 1
            continue
        for token in (part.strip() for part in lowered.split(",")):
            if not token:
                continue
            first = token.split()[0]
            if token in REGION_RANKS or first in REGION_RANKS:
                regions_seen.append(REGION_RANKS.get(token, REGION_RANKS.get(first)))
            elif token in OTHER_REGIONS or first in OTHER_REGIONS:
                regions_seen.append(4)
            if token in FLAWS or first in FLAWS:
                flaws += 1
            if first == "es":
                spanish = 1
            number = re.match(r"^(?:rev|v)\s*\.?\s*([0-9a-z.]+)$", token)
            if number:
                value = number.group(1)
                try:
                    revision = max(revision, float(value) if value[0].isdigit() else float(ord(value[0]) - 96))
                except ValueError:
                    pass
    if regions_seen:
        region = min(regions_seen)
    return (flaws, region - 0.5 * spanish, -good, -revision, len(name))


def title_for(path, system_key):
    """A game's title from its path alone: an arcade set's from its DAT, a ScummVM game's from its folder,
    else its file's name cleaned."""
    name = os.path.basename(path)
    if system_key == "arcade":
        found = arcade_sets().get(stem_of(name).lower())
        if found:
            return found.title
    if extension(name) == ".scummvm":
        return clean_title(os.path.basename(os.path.dirname(path))) or name
    return clean_title(DISC.sub("", stem_of(name))) or name


def variant_label(name):
    """What tells a version from the others in its game's menu: its tags, or its file's name."""
    tags = [tag for tag in tags_of(name) if not DISC.match("(" + tag + ")")]
    return ", ".join(tags) if tags else stem_of(name)


def group_key(system_key, title):
    return system_key + ":" + _fold(title)


# ----- arcade sets (arcade.tsv.gz, tools/arcade_dat.py) ---------------------------------------------------

ArcadeSet = namedtuple("ArcadeSet", "name parent bios cores title label description")
_ARCADE = None


def arcade_sets():
    """{set name: ArcadeSet}, read once from the file shipped beside this module."""
    global _ARCADE
    if _ARCADE is None:
        found = {}
        try:
            with gzip.open(os.path.join(os.path.dirname(__file__), "arcade.tsv.gz"), "rt", encoding="utf-8") as data:
                for line in data:
                    if line.startswith("#"):
                        continue
                    name, parent, bios, cores, description = line.rstrip("\n").split("\t", 4)
                    found[name] = ArcadeSet(name, parent, bios, cores, clean_title(description),
                                            ", ".join(tags_of(description)) or name, description)
        except (OSError, ValueError):
            found = {}
        _ARCADE = found
    return _ARCADE


def arcade_core(entry):
    """The core of an arcade set: FinalBurn Neo where it has it, else MAME 2003-Plus."""
    return "game.libretro.fbneo" if "f" in entry.cores else "game.libretro.mame2003_plus"


# ----- what a file's bytes say ---------------------------------------------------------------------------

SYNC = b"\x00" + b"\xff" * 10 + b"\x00"
# Extensions whose header says the system (bytes_system), for a file and for a zip's one game
SNIFFED = (".bin", ".iso", ".img", ".mdf", ".pbp", ".gcz", ".rvz", ".wia", ".ciso", ".wad", ".iwad", ".pwad", ".md",
           ".3ds", ".cci", ".cxi", ".cia")
GAMECUBE_MAGIC, WII_MAGIC = 0xC2339F3D, 0x5D1C9EA3


class Disc(object):
    """A disc image's 2048-byte sectors, whatever its own sector size (2048, or raw 2352 in mode 1 or 2)."""

    def __init__(self, handle, start=0):
        self.handle, self.start = handle, start
        handle.seek(start)
        head = handle.read(16)
        if head[:12] == SYNC:
            self.size, self.offset = 2352, 16 if head[15:16] == b"\x01" else 24
        else:
            self.size, self.offset = 2048, 0

    def sector(self, lba, count=1):
        out = b""
        for index in range(count):
            self.handle.seek(self.start + (lba + index) * self.size + self.offset)
            out += self.handle.read(2048)
        return out


def _system_cnf(disc, pvd):
    """SYSTEM.CNF's text in the image's root folder (ISO 9660), or b''."""
    root = pvd[156:190]
    extent, size = struct.unpack_from("<I", root, 2)[0], struct.unpack_from("<I", root, 10)[0]
    data = disc.sector(extent, max(1, min(size // 2048, 8)))
    position = 0
    while position < len(data):
        length = data[position]
        if not length:
            position = (position // 2048 + 1) * 2048
            continue
        name = data[position + 33:position + 33 + data[position + 32]]
        if name.upper().startswith(b"SYSTEM.CNF"):
            where, much = struct.unpack_from("<I", data, position + 2)[0], struct.unpack_from("<I", data, position + 10)[0]
            return disc.sector(where)[:min(much, 2048)]
        position += length
    return b""


def disc_system(handle, start=0):
    """The system of a disc image from its first sectors: Saturn, Mega CD or Dreamcast by Sega's header,
    PlayStation, PlayStation 2 or PSP by ISO 9660's system name (and SYSTEM.CNF's BOOT2), PC Engine CD by
    its data track's signature; None when nothing says."""
    disc = Disc(handle, start)
    head = disc.sector(0)
    if head.startswith(b"SEGA SEGASATURN"):
        return "saturn"
    if head.startswith(b"SEGADISCSYSTEM") or head.startswith(b"SEGA MEGA CD"):
        return "megacd"
    if head.startswith(b"SEGA SEGAKATANA"):
        return "dreamcast"
    if b"PC Engine CD-ROM SYSTEM" in disc.sector(1):
        return "pcecd"
    pvd = disc.sector(16)
    if pvd[1:6] != b"CD001":
        return None
    system_name = pvd[8:40].strip()
    if system_name.startswith(b"PSP GAME"):
        return "psp"
    if system_name.startswith(b"PLAYSTATION"):
        try:
            return "ps2" if b"BOOT2" in _system_cnf(disc, pvd) else "ps1"
        except (struct.error, IndexError):
            return "ps1"
    return None


def _pbp_system(handle):
    """A PBP's PARAM.SFO: CATEGORY ME is a PlayStation game for the PSP (PCSX ReARMed plays it), any other
    a PSP game."""
    head = handle.read(40)
    if head[:4] != b"\x00PBP":
        return None
    offset = struct.unpack_from("<I", head, 8)[0]
    handle.seek(offset)
    sfo = handle.read(4096)
    if sfo[:4] != b"\x00PSF":
        return None
    keys, values, count = struct.unpack_from("<III", sfo, 8)
    for index in range(min(count, 64)):
        key_offset, _, length, _, value_offset = struct.unpack_from("<HHIII", sfo, 20 + 16 * index)
        key = sfo[keys + key_offset:sfo.index(b"\x00", keys + key_offset)]
        if key == b"CATEGORY":
            value = sfo[values + value_offset:values + value_offset + length].rstrip(b"\x00")
            return "ps1" if value == b"ME" else "psp"
    return None


def _nintendo_disc(head):
    if len(head) >= 0x20:
        if struct.unpack_from(">I", head, 0x1C)[0] == GAMECUBE_MAGIC:
            return "gamecube"
        if struct.unpack_from(">I", head, 0x18)[0] == WII_MAGIC:
            return "wii"
    return None


def bytes_system(name, handle):
    """The system a file's first bytes say, for the extensions several systems share; None when they say
    nothing sure."""
    ext = extension(name)
    head = handle.read(0x200)
    handle.seek(0)
    if ext == ".md":  # a Mega Drive game, or a text in Markdown
        return "md" if head[0x100:0x104] == b"SEGA" or head[0x101:0x105] == b"SEGA" else None
    if ext in (".3ds", ".cci", ".cxi"):  # a 3DS game, or a 3D Studio model
        return "n3ds" if head[0x100:0x104] in (b"NCSD", b"NCCH") else None
    if ext == ".cia":
        return "n3ds" if len(head) >= 4 and struct.unpack_from("<I", head, 0)[0] == 0x2020 else None
    if ext in (".iso", ".img", ".bin", ".mdf"):
        nintendo = _nintendo_disc(head)
        if nintendo:
            return nintendo
        if head[:12] == SYNC or ext != ".bin":
            try:
                return disc_system(handle)
            except (struct.error, IndexError, ValueError):
                return None
        if head[0x100:0x108] == b"SEGA 32X":
            return "32x"
        if head[0x100:0x104] == b"SEGA" or head[0x101:0x105] == b"SEGA":
            return "md"
        if head[:5] == b"g GCE":
            return "vectrex"
        return None
    if ext == ".pbp":
        return _pbp_system(handle)
    if ext == ".gcz" and len(head) >= 8 and struct.unpack_from("<I", head, 0)[0] == 0xB10BC001:
        return "wii" if struct.unpack_from("<I", head, 4)[0] == 1 else "gamecube"
    if ext in (".rvz", ".wia") and head[:4] in (b"RVZ\x01", b"WIA\x01") and len(head) >= 0x4C:
        return {1: "gamecube", 2: "wii"}.get(struct.unpack_from(">I", head, 0x48)[0])
    if ext == ".ciso" and head[:4] == b"CISO":
        handle.seek(0x8000)
        return _nintendo_disc(handle.read(0x20))
    if ext in (".wad", ".iwad", ".pwad"):
        if head[:4] in (b"IWAD", b"PWAD"):
            return "doom"
        if len(head) >= 8 and struct.unpack_from(">I", head, 0)[0] == 0x20 and head[4:6] in (b"Is", b"ib"):
            return "wii"
    return None


# ----- cue sheets, GD-ROM sheets and playlists --------------------------------------------------------

def _quoted_names(line):
    found = re.findall(r'"([^"]+)"', line)
    return found or line.split()[1:2]


def sheet_files(path):
    """The files a .cue, .gdi, .ccd or .m3u names, beside it (names as written, in order); [] when it
    cannot be read."""
    ext = extension(path)
    folder = os.path.dirname(path)
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            lines = handle.read(65536).splitlines()
    except OSError:
        return []
    names = []
    if ext == ".cue":
        for line in lines:
            if line.strip().upper().startswith("FILE "):
                names.extend(_quoted_names(line.strip())[:1])
    elif ext == ".gdi":
        for line in lines[1:]:
            parts = re.findall(r'"[^"]+"|\S+', line)
            if len(parts) >= 5:
                names.append(parts[4].strip('"'))
    elif ext == ".ccd":
        stem = stem_of(os.path.basename(path))
        names = [name for name in sorted(os.listdir(folder) if os.path.isdir(folder) else [])
                 if stem_of(name) == stem and extension(name) in (".img", ".sub")]
    elif ext == ".m3u":
        names = [line.strip() for line in lines if line.strip() and not line.strip().startswith("#")]
    return [name.replace("\\", "/") for name in names]


def cue_system(path):
    """A cue sheet's system: Redump's Dreamcast sheets say their high-density area; else its first data
    track's bytes."""
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            text = handle.read(65536)
    except OSError:
        return None
    if "HIGH-DENSITY AREA" in text.upper():
        return "dreamcast"
    current = None
    for line in text.splitlines():
        words = line.strip().split()
        if not words:
            continue
        if words[0].upper() == "FILE":
            current = os.path.join(os.path.dirname(path), _quoted_names(line.strip())[0])
        elif words[0].upper() == "TRACK" and len(words) > 2 and words[2].upper().startswith("MODE") and current:
            try:
                with open(current, "rb") as handle:
                    return disc_system(handle)
            except (OSError, struct.error, IndexError, ValueError):
                return None
    return None


# ----- what a file is ------------------------------------------------------------------------------------

BIOS_FILES = {"scph1001.bin", "scph5500.bin", "scph5501.bin", "scph5502.bin", "scph7001.bin", "scph101.bin",
              "lynxboot.img", "disksys.rom", "syscard1.pce", "syscard2.pce", "syscard3.pce", "gexpress.pce",
              "bios_cd_e.bin", "bios_cd_u.bin", "bios_cd_j.bin", "gba_bios.bin", "gb_bios.bin", "gbc_bios.bin",
              "bios7.bin", "bios9.bin", "firmware.bin", "dc_boot.bin", "dc_flash.bin", "sega_101.bin",
              "mpr-17933.bin", "msx.rom", "msx2.rom", "msx2ext.rom", "msx2p.rom", "msx2pext.rom", "disk.rom",
              "kick13.rom", "kick20.rom", "kick31.rom", "kick34005.a500", "kick40068.a1200", "7800 bios (u).rom",
              "neogeo.zip", "pgm.zip", "skns.zip", "decocass.zip", "stvbios.zip", "naomi.zip", "awbios.zip",
              "cpzn1.zip", "cpzn2.zip", "qsound.zip", "isgsm.zip", "nmk004.zip", "ym2608.zip", "neocdz.zip",
              "panafz10.bin", "bios.min", "syscard3.pce"}
NOT_GAMES = (".txt", ".nfo", ".diz", ".url", ".htm", ".html", ".pdf", ".jpg", ".jpeg", ".png", ".gif", ".sfv",
             ".md5", ".sha1", ".xml", ".dat", ".ini", ".cfg", ".srm", ".sav", ".state", ".log", ".doc", ".rtf")
# What no arcade set holds: a zip with any of these (or with folders) is somebody's files, not chips
NOT_CHIPS = NOT_GAMES + (".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".odt", ".mp3", ".mp4", ".mkv", ".avi", ".mov",
                         ".wav", ".flac", ".apk", ".exe", ".dll", ".py", ".js", ".json", ".csv", ".heic", ".webp")


def looks_like_chips(members):
    """Whether a zip's files look like an arcade set's: some, flat, none a document, picture or program."""
    return bool(members) and all("/" not in name and not name.lower().endswith(NOT_CHIPS) for name, _ in members)


def is_bios(name):
    """Whether a file is a BIOS (a console's, or an arcade BIOS set such as neogeo.zip): never a game, never
    moved (no BIOS is handled yet: the intake notes it in the log and leaves it where it is)."""
    lower = name.lower()
    if lower in BIOS_FILES:
        return True
    if extension(lower) in ARCHIVES:
        found = arcade_sets().get(stem_of(lower))
        return bool(found and found.cores.startswith("b"))
    return False


def _zip_members(path):
    """[(name, size)] of a zip's files, or None when it cannot be read (still arriving, or no zip)."""
    try:
        with zipfile.ZipFile(path) as packed:
            return [(info.filename, info.file_size) for info in packed.infolist()
                    if not info.is_dir() and not info.filename.startswith("__MACOSX/")]
    except (OSError, zipfile.BadZipFile, ValueError, EOFError):
        return None


def zip_game(path):
    """The one game a zip holds: (member's name, system key) when exactly one file in it is a game of a
    known system (readmes and pictures aside) and its extension, or its bytes, say which; else None."""
    members = _zip_members(path)
    if not members:
        return None
    games = [(name, size) for name, size in members
             if not name.lower().endswith(NOT_GAMES) or extension(name) == ".p8.png"]
    # Its makers' files beside the game (a group's art under an extension of its own, 'eAt.RiZe', next to the
    # .nfo and file_id.diz) count for nothing when one file alone has an extension a system takes
    known = [(name, size) for name, size in games
             if extension(name) in UNIQUE or extension(name) in SNIFFED or extension(name) == ".p8.png"]
    if len(known) == 1:
        games = known
    if len(games) != 1:
        return None
    name = games[0][0]
    entry = UNIQUE.get(extension(name))
    if entry:
        return name, entry.key
    if extension(name) in SNIFFED:
        try:
            with zipfile.ZipFile(path) as packed, packed.open(name) as member:
                data = io.BytesIO(member.read(40 * 2352))
            key = bytes_system(os.path.basename(name), data)
            return (name, key) if key else None
        except (OSError, zipfile.BadZipFile, ValueError, RuntimeError):
            return None
    return None


Found = namedtuple("Found", "key member arcade")


# ----- what comes with a game and serves nothing --------------------------------------------------------

# Its makers' files (a release's notes, a group's sign): deleted when they arrive loose in Juegos' inboxes
# with the games, never in a system's folder nor in Download
MAKERS = (".nfo", ".diz", ".url", ".sfv", ".md5", ".sha1", ".htm", ".html")
KEEP_IN_ZIP = (".srm", ".sav", ".state")  # a save a zip carries keeps the whole zip as it came


def is_makers_file(name):
    return name.lower().endswith(MAKERS)


def zip_extras(path):
    """What a zip of one console game carries besides it and serves nothing (an .nfo, a file_id.diz, a
    readme, a group's art under an extension of its own), or [] when there is nothing, when it is an arcade
    set (its files are its chips) or when it holds a save."""
    members = _zip_members(path)
    if not members:
        return []
    arcade = arcade_sets().get(stem_of(os.path.basename(path)).lower())
    if arcade and looks_like_chips(members):
        return []
    found = zip_game(path)
    if not found:
        return []
    extras = [name for name, _ in members if name != found[0]]
    if any(name.lower().endswith(KEEP_IN_ZIP) for name in extras):
        return []
    return extras


def strip_zip(path):
    """Write a zip of one console game again with the game alone (zip_extras gone), through a temporary
    file beside it: how many files went (0 when there was nothing to take or it could not be done)."""
    extras = zip_extras(path)
    if not extras:
        return 0
    member = zip_game(path)[0]
    temporary = path + ".tmp"
    try:
        with zipfile.ZipFile(path) as source, zipfile.ZipFile(temporary, "w") as target:
            info = source.getinfo(member)
            kept = zipfile.ZipInfo(info.filename, info.date_time)
            kept.compress_type = zipfile.ZIP_DEFLATED
            with source.open(info) as data, target.open(kept, "w", force_zip64=info.file_size > 0x7FFFFFFF) as out:
                shutil.copyfileobj(data, out, 1 << 20)
        os.replace(temporary, path)
        return len(extras)
    except (OSError, zipfile.BadZipFile, ValueError, RuntimeError, EOFError):
        try:
            os.remove(temporary)
        except OSError:
            pass
        return 0


def identify(path, name=None):
    """What a file in an inbox is: Found(system key, a zip's game inside it or None, the arcade set or
    None), or None when nothing says which system with certainty."""
    name = name or os.path.basename(path)
    ext = extension(name)
    if ext == ".zip":
        # An arcade set first, by its name and its chips: one of its chips is never taken for a console's game
        arcade = arcade_sets().get(stem_of(name).lower())
        if arcade and looks_like_chips(_zip_members(path)):
            return Found("arcade", None, arcade)
        inside = zip_game(path)
        if inside:
            return Found(inside[1], inside[0], None)
        return None
    if ext == ".7z":
        arcade = arcade_sets().get(stem_of(name).lower())
        return Found("arcade", None, arcade) if arcade else None
    if ext == ".cue":
        key = cue_system(path)
        return Found(key, None, None) if key else None
    if ext == ".m3u":
        listed = sheet_files(path)
        if listed:
            inner = os.path.join(os.path.dirname(path), listed[0])
            found = identify(inner) if os.path.isfile(inner) else None
            return Found(found.key, None, None) if found else None
        return None
    entry = UNIQUE.get(ext)
    if entry:
        return Found(entry.key, None, None)
    if ext in SNIFFED:
        try:
            with open(path, "rb") as handle:
                key = bytes_system(name, handle)
        except OSError:
            return None
        return Found(key, None, None) if key else None
    return None


# ----- the library: what Juegos lists -----------------------------------------------------------------

# name and dat: the database's name of its version on show and the dat it is in (kodyfin.gamedats), else "";
# aka: the keys its versions' own file names would give it (the marks kept under them come along)
Game = namedtuple("Game", "key system title path core alternatives variants added name dat aka")


def hidden_by_sheets(folder, names):
    """Of a folder's file names, those a cue sheet, GD-ROM sheet or playlist there stands for (its tracks,
    the discs an .m3u lists), and a .bin, .img or .iso with a sheet's stem."""
    hidden = set()
    lowered = {name.lower(): name for name in names}
    stems = set()
    for name in names:
        if extension(name) in SHEETS:
            stems.add(stem_of(name).lower())
            for listed in sheet_files(os.path.join(folder, name)):
                if "/" not in listed and listed.lower() in lowered:
                    hidden.add(lowered[listed.lower()])
    for name in names:
        if extension(name) in (".bin", ".img", ".iso", ".sub") and stem_of(name).lower() in stems:
            hidden.add(name)
    return hidden


def _entries(root, depth=3):
    """(system, folder, names) for each folder of Juegos that is a system's, and its folders up to depth."""
    try:
        tops = sorted(os.listdir(root))
    except OSError:
        return
    for top in tops:
        entry = folder_system(top)
        base = os.path.join(root, top)
        if not entry or top.startswith(".") or not os.path.isdir(base):
            continue
        for folder, folders, files in os.walk(base):
            relative = os.path.relpath(folder, base)
            level = 0 if relative == "." else relative.count(os.sep) + 1
            folders[:] = sorted(name for name in folders if not name.startswith(".")) if level < depth else []
            yield entry, folder, [name for name in files if not name.startswith(".")
                                  and not name.lower().endswith(".part")]


def takes(entry, name):
    """Whether a file in a system's folder is one of its games, by its extension (and name)."""
    if entry.names:
        return name.lower() in entry.names
    ext = extension(name)
    return ext in entry.extensions or ext in entry.folder_only


def library(root, titles=None, names=None):
    """(games, hidden): one Game per game in Juegos' systems' folders, its versions as variants (Spain's or
    Europe's standing for it), by system then title; and {system key: count} of the games sorted into a
    folder no listing shows (a system this device cannot run, or one needing a BIOS). names: read_names'
    {path: (the database's name of that very file, its dat)}, which gives it its title and its tags
    whatever its file is called (titles.json's title still first)."""
    titles = titles or {}
    named = {_path_key(path): found for path, found in (names or {}).items()}
    groups, hidden = {}, {}
    sets = None
    for entry, folder, names in _entries(root):
        skip = hidden_by_sheets(folder, names)
        for name in sorted(names):
            if name in skip or not takes(entry, name) or is_bios(name):
                continue
            path = os.path.join(folder, name)
            core, alternatives, parent = entry.core, entry.alternatives, None
            known = titles.get(name) or {}
            official, dat = (named.get(_path_key(path)) or ("", "")) if entry.key != "arcade" else ("", "")
            own = known.get("title") or title_of(os.path.relpath(path, root))
            title = known.get("title") or (clean_title(official) if official else "") or own
            tagged = official + extension(name) if official else name  # its tags as the database names them
            status = entry.status
            arcade = None
            if entry.key == "arcade":
                sets = sets if sets is not None else arcade_sets()
                arcade = sets.get(stem_of(name).lower())
                if arcade:
                    core = arcade_core(arcade)
                    alternatives = tuple(alt for alt in ("game.libretro.fbneo", "game.libretro.mame2003_plus")
                                         if alt != core and (("f" if "fbneo" in alt else "m") in arcade.cores))
                    parent = arcade.parent or arcade.name
                    title = known.get("title") or arcade.title
                    status = BIOS if arcade.bios else status
            if status != PLAYS:
                hidden[entry.key] = hidden.get(entry.key, 0) + 1
                continue
            try:
                added = os.path.getmtime(path)
            except OSError:
                added = 0
            key = entry.key + ":set:" + parent if parent else group_key(entry.key, title)
            label = arcade.label if entry.key == "arcade" and arcade else variant_label(tagged)
            order_name = "(" + arcade.label + ")" if entry.key == "arcade" and arcade else tagged
            former = key if parent else group_key(entry.key, own)
            groups.setdefault(key, []).append((preference(order_name), name, path, title, core, alternatives, added,
                                               label, official, dat, former))
    games = []
    order = {entry.key: index for index, entry in enumerate(SYSTEMS)}
    for key, versions in groups.items():
        versions.sort(key=lambda version: version[0])
        _, name, path, title, core, alternatives, _, _, official, dat, _ = versions[0]
        system_key = key.split(":", 1)[0]
        variants = [(version[2], version[7]) for version in versions] if len(versions) > 1 else []
        aka = tuple(sorted({version[10] for version in versions} - {key}))
        games.append(Game(key, system_key, title, path, core, alternatives, variants,
                          max(version[6] for version in versions), official, dat, aka))
    games.sort(key=lambda game: (order[game.system], _fold(game.title)))
    return games, hidden


# ----- the intake: what arrives, sorted into its system's folder -----------------------------------------

STABLE = 10.0  # s a file's size and time must hold before it moves: Send Files to TV writes a big .bin slowly

Unit = namedtuple("Unit", "path files found")  # a game as it moves: its file, or a sheet with its tracks
Move = namedtuple("Move", "source target system unit")  # unit: the game it is part of (its sheet, or itself)
Report = namedtuple("Report", "moved waiting unknown bios conflicts playlists failed")


def _stat(path):
    try:
        info = os.stat(path)
        return info.st_size, info.st_mtime
    except OSError:
        return None


def _candidates(root, folder, depth, top):
    """Files of an inbox, by folder: at Juegos' top level, its folders that are no system's (and none of
    ours); elsewhere, the folder and its folders up to depth."""
    for current, folders, files in os.walk(folder):
        relative = os.path.relpath(current, folder)
        level = 0 if relative == "." else relative.count(os.sep) + 1
        kept = []
        for name in sorted(folders):
            if name.startswith(".") or level + 1 > depth:
                continue
            if top and level == 0 and folder_system(name):
                continue  # a system's folder is the library, not the inbox
            kept.append(name)
        folders[:] = kept
        yield current, [name for name in sorted(files) if not name.startswith(".") and not name.lower().endswith(".part")]


def units(folder, names):
    """A folder's games as they move: each sheet with the files it names beside it (a .cue with its
    .bin files), every other file alone; the files a sheet names are not units of their own."""
    owned, found = set(), []
    lowered = {name.lower(): name for name in names}
    for name in names:
        if extension(name) in (".cue", ".gdi", ".ccd"):
            tracks = []
            for listed in sheet_files(os.path.join(folder, name)):
                real = lowered.get(listed.lower())
                tracks.append(real or listed)
                if real:
                    owned.add(real)
            found.append((name, tracks))
    for name in names:
        if name not in owned and extension(name) not in (".cue", ".gdi", ".ccd"):
            found.append((name, []))
    return found


def _steady(files, seen, now, ready, present):
    """Whether files have held still: each one's size and time the same as STABLE seconds ago or more, and
    last written STABLE seconds ago (or named ready); seen is brought up to date."""
    steady = True
    for file in files:
        present.add(file)
        stat = _stat(file)
        if stat is None:
            steady = False
            continue
        before = seen.get(file)
        if not before or before[:2] != stat:
            seen[file] = before = stat + (now,)
        if os.path.normcase(file) in ready:
            continue
        if now - before[2] < STABLE or now - stat[1] < STABLE:
            steady = False
    return steady


def plan(root, seen, now=None, ready=(), boxes=None):
    """What a pass of the intake would do: (moves, report). seen: {path: (size, mtime, first seen)} kept
    between passes (updated here); a file moves only once its size and time have held STABLE seconds
    across two passes and it was last written STABLE seconds ago, unless ready names it (a file the TV's
    page finished: renamed from .part, so complete); a file Juegos cannot sort is reported only once it
    held still too. Nothing here moves or writes a file."""
    now = time.time() if now is None else now
    ready = {os.path.normcase(path) for path in ready}
    moves, waiting, unknown, bios, conflicts = [], [], [], [], []
    present = set()
    for folder, depth, loud in (boxes or inboxes(root)):
        top = os.path.normcase(folder) == os.path.normcase(root)
        if not os.path.isdir(folder):
            continue
        for current, names in _candidates(root, folder, depth, top):
            for name, tracks in units(current, names):
                path = os.path.join(current, name)
                if is_bios(name):
                    if loud or extension(name) != ".zip":
                        bios.append(path)
                    continue
                if not accepted(name):
                    if loud:
                        (unknown if _steady([path], seen, now, ready, present) else waiting).append(path)
                    continue
                files = [path] + [os.path.join(current, track) for track in tracks]
                if any(not os.path.isfile(file) for file in files):
                    waiting.append(path)  # a sheet whose tracks have not all arrived
                    continue
                if not _steady(files, seen, now, ready, present):
                    waiting.append(path)
                    continue
                found = identify(path, name)
                if not found or not found.key:
                    if loud:
                        unknown.append(path)
                    continue
                entry = BY_KEY[found.key]
                target_folder = os.path.join(root, entry.name)
                for file in files:
                    target = os.path.join(target_folder, os.path.basename(file))
                    if os.path.exists(target):
                        conflicts.append(file)
                        break
                else:
                    for file in files:
                        moves.append(Move(file, os.path.join(target_folder, os.path.basename(file)), entry.key, path))
    for path in list(seen):
        if path not in present:
            del seen[path]
    return moves, Report([], waiting, unknown, bios, conflicts, [], [])


def disc_sets(names):
    """{set's name: [(disc number, file name)]} of a folder's discs ("(Disc N)" in their names), counting
    only each disc's sheet or image (a .cue, .chd, .pbp or .iso, never a track a sheet names)."""
    sets = {}
    for name in names:
        if extension(name) not in (".cue", ".chd", ".pbp", ".iso", ".ccd", ".gdi"):
            continue
        number = DISC.search(name)
        if not number:
            continue
        base = " ".join(DISC.sub("", stem_of(name)).split())
        sets.setdefault(base, []).append((int(number.group(1)), name))
    return {base: sorted(discs) for base, discs in sets.items() if len(discs) > 1}


def playlists(root):
    """[(path, text)] of the .m3u files a "(Disc N)" set lacks in the folders of systems whose core reads
    one (PCSX ReARMed's PlayStation, Mega CD, PC Engine CD): one line per disc, in order. Never one that
    is there already."""
    found = []
    for entry in SYSTEMS:
        if not entry.discs:
            continue
        folder = os.path.join(root, entry.name)
        try:
            names = os.listdir(folder)
        except OSError:
            continue
        hidden = hidden_by_sheets(folder, names)
        for base, discs in disc_sets([name for name in names if name not in hidden]).items():
            path = os.path.join(folder, base + ".m3u")
            if not os.path.exists(path):
                found.append((path, "".join(name + "\n" for _, name in discs)))
    return found


def apply(moves, root, mkdir=os.makedirs, rename=os.rename):
    """Make the moves: a rename within the same storage, never a copy (a rename that cannot be made is
    reported and its file left where it is). Returns (moved, failed)."""
    moved, failed = [], []
    for move in moves:
        try:
            mkdir(os.path.dirname(move.target), exist_ok=True)
            if os.path.exists(move.target):
                raise OSError("already there")
            rename(move.source, move.target)
            moved.append(move)
        except OSError as error:
            failed.append((move, str(error)))
    return moved, failed


def write_playlists(root):
    """Write the .m3u files playlists() finds; returns their paths."""
    written = []
    for path, text in playlists(root):
        try:
            with open(path, "x", encoding="utf-8") as handle:
                handle.write(text)
            written.append(path)
        except OSError:
            continue
    return written


def units_of(moves):
    """Moves by game, in order: a sheet's files move together, never half."""
    grouped = []
    for move in moves:
        if grouped and grouped[-1][0].unit == move.unit:
            grouped[-1].append(move)
        else:
            grouped.append([move])
    return grouped


# ----- the index the service keeps and the plugin lists -----------------------------------------------------

INDEX_VERSION = 1


def read_titles(root):
    """{file name: {"title", "licence"}} of the free games (Juegos/.kodyfin/titles.json, which
    tools/tvnight.py games apply writes), else {}."""
    import json
    try:
        with open(os.path.join(root, META, TITLES), encoding="utf-8") as handle:
            found = json.load(handle)
        return found if isinstance(found, dict) else {}
    except (OSError, ValueError):
        return {}


def _path_key(path):
    return os.path.normcase(os.path.normpath(path))


def read_names(root):
    """{path: (the database's name of that very file, the dat it is in)} of the files whose fingerprint
    found one (Juegos/.kodyfin/crcs.json, which kodyfin.gamedats keeps), else {}."""
    import json
    try:
        with open(os.path.join(root, META, FINGERPRINTS), encoding="utf-8") as handle:
            found = json.load(handle)
    except (OSError, ValueError):
        return {}
    files = found.get("files") if isinstance(found, dict) else None
    return {os.path.join(root, *relative.split("/")): (entry["name"], entry.get("dat") or "")
            for relative, entry in (files if isinstance(files, dict) else {}).items()
            if isinstance(entry, dict) and isinstance(entry.get("name"), str) and entry["name"]}


def carry_marks(index, marks):
    """Marks ({game key: time}: the plugin's played and favourites) kept under a game's former keys (the
    title its file's name gave it, before its fingerprint named it) move to its key; True when one moved."""
    moved = False
    for game in (index or {}).get("games", []):
        for former in game.get("aka") or ():
            if former in marks and former != game.get("key"):
                marks[game["key"]] = max(marks.pop(former), marks.get(game["key"], 0))
                moved = True
    return moved


def folder_marks(root):
    """{folder name: its time} of Juegos' systems' folders: a game added or taken away by hand changes
    its folder's time, so the index is made again; and so does a name the fingerprints found."""
    marks = {}
    try:
        names = os.listdir(root)
    except OSError:
        return marks
    for name in names:
        path = os.path.join(root, name)
        if not name.startswith(".") and folder_system(name) and os.path.isdir(path):
            try:
                marks[name] = os.path.getmtime(path)
            except OSError:
                continue
    try:
        marks[META] = os.path.getmtime(os.path.join(root, META, TITLES))
    except OSError:
        pass
    try:
        marks[META + "/" + FINGERPRINTS] = os.path.getmtime(os.path.join(root, META, FINGERPRINTS))
    except OSError:
        pass
    return marks


def make_index(root, now=None, names=None):
    """The index of Juegos as the plugin lists it: its games (one per game, each with its versions; the
    database's name of the one on show and its dat, and its former keys, when its fingerprint named it),
    the count of games sorted where no listing shows them, and its folders' times. names: read_names'
    (Juegos' own, by default)."""
    titles = read_titles(root)
    listed, hidden = library(root, titles, read_names(root) if names is None else names)
    found = []
    for game in listed:
        entry = {"key": game.key, "system": game.system, "title": game.title, "path": game.path,
                 "core": game.core, "alternatives": list(game.alternatives),
                 "variants": [list(variant) for variant in game.variants], "added": int(game.added),
                 "licence": (titles.get(os.path.basename(game.path)) or {}).get("licence", "")}
        if game.name:
            entry.update(name=game.name, dat=game.dat)
        if game.aka:
            entry["aka"] = list(game.aka)
        found.append(entry)
    return {"version": INDEX_VERSION, "root": root, "made": int(now if now is not None else time.time()),
            "games": found, "hidden": hidden, "folders": folder_marks(root)}


def same_games(old, new):
    """Whether two indexes list the same games the same way (their times aside)."""
    if not old or not new:
        return False
    return old.get("games") == new.get("games") and old.get("hidden") == new.get("hidden")


# ----- playing a game kept in a zip ---------------------------------------------------------------------------

def zip_member_url(path, member):
    """Kodi's path of a file inside a zip (URIUtils::CreateArchivePath): zip://<the zip's path, encoded>/<member>."""
    from urllib.parse import quote
    return "zip://" + quote(path, safe="-._!()") + "/" + member


def kodi_path(path, core, temp):
    """The path Kodi is given for a game (launch_path's, nothing unpacked): what its saves are keyed by."""
    if extension(path) != ".zip" or core in READS_ZIP:
        return path
    inside = zip_game(path)
    if not inside:
        return path
    if core in KODI_FILES:
        return zip_member_url(path, inside[0])
    return os.path.join(temp, os.path.basename(inside[0]))


def launch_path(path, core, temp):
    """The path to give a core for a game: a zip's one game through Kodi's files for a core that reads
    them, unpacked into temp for one that reads neither zips nor Kodi's files; any other file as it is."""
    if extension(path) != ".zip" or core in READS_ZIP:
        return path
    inside = zip_game(path)
    if not inside:
        return path
    member = inside[0]
    if core in KODI_FILES:
        return zip_member_url(path, member)
    target = os.path.join(temp, os.path.basename(member))
    try:
        with zipfile.ZipFile(path) as packed:
            info = packed.getinfo(member)
            if not (os.path.isfile(target) and os.path.getsize(target) == info.file_size):
                os.makedirs(temp, exist_ok=True)
                for old in os.listdir(temp):  # one unpacked game at a time
                    try:
                        os.remove(os.path.join(temp, old))
                    except OSError:
                        pass
                with packed.open(info) as source, open(target + ".part", "wb") as out:
                    while True:
                        block = source.read(1 << 20)
                        if not block:
                            break
                        out.write(block)
                os.replace(target + ".part", target)
    except (OSError, KeyError, zipfile.BadZipFile):
        return path
    return target


# ----- the cores' options: Nintendo 64's CPU core ----------------------------------------------------------
# Every N64 core Kodi offers 32-bit Android (mupen64plus-nx, mupen64plus, parallel_n64) recompiles the game's
# code with new_dynarec, which ends the whole process when a block runs to its length limit on a branch:
# "oops, branch at end of block with no delay slot" and exit(1) (new_dynarec.c), and Kodi with it. On the TV
# the N64brew Game Jam 2024 did so (1 December 2026; the joystick thread then aborted on a destroyed mutex).
# Such long blocks come from modern compilers' code (libdragon homebrew, the jam's); the cartridges Nintendo
# licensed run on the recompiler, and need its speed. The cached interpreter (portable C) has no such exit.
# So Kodyfin sets the CPU core before each start: the recompiler for a cartridge that boots with one of
# Nintendo's IPL3 (the sums mupen64plus' cic.c knows) and names a region, the interpreter for anything else
# and for a game that once took Kodi down (UNSAFE, kept by the service from START_MARK).
CPU_OPTION = {  # core: (its setting, the recompiler, the interpreter)
    "game.libretro.mupen64plus-nx": ("mupen64plus-cpucore", "dynamic_recompiler", "cached_interpreter"),
    "game.libretro.mupen64plus": ("mupen64plus-cpucore", "dynamic_recompiler", "cached_interpreter"),
    "game.libretro.parallel_n64": ("parallel-n64-cpucore", "dynamic_recompiler_ari64", "cached_interpreter"),
}
# The IPL3 (ROM bytes 0x40 to 0x1000) summed as 1008 big-endian words: mupen64plus-core's
# init_cic_using_ipl3 (device/pif/cic.c), Nintendo's CIC 6101 to 6106, 7101 to 7106, 5101, 5167, 8303, 8401, 8501
NINTENDO_IPL3 = frozenset((
    0xD057C85244, 0xD0027FDF31, 0xCFFB631223, 0xD6497E414B, 0x11A49F60E96, 0xD6D5BE5580, 0x1053BC19870,
    0xA5F80BF620, 0xD2E53EF008, 0xD2E53EF39F, 0xD2E53E5DDA))
N64_FIRST_WORD = {b"\x80\x37\x12\x40": "z64", b"\x37\x80\x40\x12": "v64", b"\x40\x12\x37\x80": "n64"}
START_MARK = "games-start.json"  # in service.kodyfin's profile: a start on the recompiler, until it ends
UNSAFE = "games-unsafe.json"  # {path: title} of the games that took Kodi down: the interpreter for them


def n64_head(path):
    """The ROM's first 4 KiB in .z64 order (big-endian), from the file or a zip's one game; None when it
    cannot be read or is no N64 ROM. .v64 swaps each pair of bytes, .n64 each word's four."""
    try:
        if extension(path) == ".zip":
            inside = zip_game(path)
            if not inside:
                return None
            with zipfile.ZipFile(path) as packed, packed.open(inside[0]) as member:
                head = member.read(0x1000)
        else:
            with open(path, "rb") as handle:
                head = handle.read(0x1000)
    except (OSError, KeyError, zipfile.BadZipFile, ValueError, RuntimeError):
        return None
    order = N64_FIRST_WORD.get(head[:4])
    if len(head) < 0x1000 or not order:
        return None
    if order == "v64":
        swapped = bytearray(head)
        swapped[0::2], swapped[1::2] = head[1::2], head[0::2]
        return bytes(swapped)
    if order == "n64":
        return b"".join(head[at:at + 4][::-1] for at in range(0, len(head), 4))
    return head


def licensed_n64(path):
    """Whether a ROM boots with one of Nintendo's IPL3 and names a region (a letter at 0x3E), as the
    cartridges Nintendo licensed do; homebrew boots with its own (libdragon's since 2023) or names none."""
    head = n64_head(path)
    if head is None:
        return False
    return sum(struct.unpack(">1008I", head[0x40:0x1000])) in NINTENDO_IPL3 and head[0x3E:0x3F].isalpha()


def core_options(core, path, unsafe=()):
    """{setting: value} to set on a core before it starts a game: Nintendo 64's CPU core (above); none for
    the other cores."""
    option = CPU_OPTION.get(core)
    if not option:
        return {}
    setting, recompiler, interpreter = option
    return {setting: recompiler if path not in unsafe and licensed_n64(path) else interpreter}


def recompiles(core, options):
    """Whether a start with these options runs the recompiler that can end Kodi's process."""
    option = CPU_OPTION.get(core)
    return bool(option) and options.get(option[0]) == option[1]


# ----- Seguir jugando, favourites and Juegos' order --------------------------------------------------------
# Kodi keeps a game's savestates (<UTC time>.sav and its .jpg) in a folder of special://profile/games named
# <file name>_<CRC of the path's last three parts> (CGameUtils::GetGameFolder, Kodi 22), and loads one only
# when the game starts with no core named: it then asks which (DialogSelect.xml as window 10830, the newest
# first), which the skin answers with the newest while Juegos resumes. Kodyfin notes when each game was last
# started (the plugin's games-played.json) and the household's favourites (games-favourites.json), by the
# game's key, so its versions share them.
SORTS = ("recent", "title", "added")  # the order in each of Juegos' rows: recent (Jugados hace poco) first
SAVES_DIALOG = 10830  # WINDOW_DIALOG_GAME_SAVES


def kodi_crc(text):
    """Kodi's Crc32 (utils/Crc32.cpp) of a text's UTF-8 bytes: polynomial 0x04C11DB7, not reflected, from
    0xFFFFFFFF, no final XOR."""
    crc = 0xFFFFFFFF
    for byte in text.encode("utf-8"):
        crc ^= byte << 24
        for _ in range(8):
            crc = ((crc << 1) ^ 0x04C11DB7) & 0xFFFFFFFF if crc & 0x80000000 else (crc << 1) & 0xFFFFFFFF
    return crc


def _path_parts(path):
    parts = [part for part in re.split(r"[\\/]", path) if part]
    if parts and re.match(r"^[A-Za-z]:$", parts[0]):  # a Windows drive is where the library is, not part of it
        parts = parts[1:]
    return parts


def save_key(kodi_path):
    """The last three parts of the path Kodi was given for a game, as it keys the game's saves: a game inside
    a zip (zip://<the zip's path, encoded>/<member>) continues the zip's own path."""
    from urllib.parse import unquote
    if kodi_path.startswith("zip://"):
        archive, _, member = kodi_path[len("zip://"):].partition("/")
        parts = _path_parts(unquote(archive)) + _path_parts(member)
    else:
        parts = _path_parts(kodi_path)
    return "/".join(parts[-3:])


def newest_save(saves_root, kodi_path):
    """The newest savestate Kodi keeps for the game it is given as kodi_path, or None (saves_root:
    special://profile/games)."""
    suffix = "_{:08x}".format(kodi_crc(save_key(kodi_path)))
    best = None
    try:
        folders = [name for name in os.listdir(saves_root) if name.endswith(suffix)]
    except OSError:
        return None
    for folder in folders:
        try:
            names = os.listdir(os.path.join(saves_root, folder))
        except OSError:
            continue
        for name in names:  # named by their UTC time: the greatest name is the newest
            if name.lower().endswith(".sav") and (best is None or name > os.path.basename(best)):
                best = os.path.join(saves_root, folder, name)
    return best


def sort_games(listed, how, played=None):
    """Juegos' games in an order of SORTS: recent, the games started last first and then the others as the
    index has them (by system, then title); title; system, the index's own order; added, the newest files
    first. listed: the index's games; played: {game key: when last started}."""
    played = played or {}
    if how == "title":
        return sorted(listed, key=lambda game: _fold(game["title"]))
    if how == "added":
        return sorted(listed, key=lambda game: -game.get("added", 0))
    if how == "recent":
        started = sorted((game for game in listed if game["key"] in played), key=lambda game: -played[game["key"]])
        return started + [game for game in listed if game["key"] not in played]
    return list(listed)
