"""Juegos' systems, detection, titles and intake (kodyfin.games). Every file name here is invented, and
every header is built byte by byte: no real game's data."""

import os
import struct
import sys
import time
import zipfile
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "addons" / "script.module.kodyfin" / "lib"))

from kodyfin import games  # noqa: E402

# The 38 cores on the TV (1 December 2026)
TV_CORES = {"game.libretro." + core for core in (
    "nestopia snes9x genplus gambatte mgba mupen64plus-nx pcsx-rearmed fbneo mame2003_plus mame2003_midway race "
    "beetle-wswan beetle-vb pokemini gw handy picodrive stella prosystem vecx beetle-pce-fast fuse cap32 fmsx "
    "vice_x64 uae4arm dosbox-pure scummvm prboom nx tyrquake ecwolf retro8 mrboom dinothawr 2048 snes9x2010 "
    "vba-next").split()}


def write(path, data=b"", age=600):
    """A file with data, last written age seconds ago."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    when = time.time() - age
    os.utime(path, (when, when))
    return path


# ----- byte-built images ----------------------------------------------------------------------------------------

def iso_image(system_id=b"PLAYSTATION", cnf=b"BOOT = cdrom:\\SLUS_000.01;1\r\n", head=b""):
    """A 2048-byte-sector ISO 9660 image: its system area's first sector, a primary volume descriptor naming
    the system, and a root folder holding SYSTEM.CNF."""
    data = bytearray(2048 * 24)
    data[:len(head)] = head
    pvd = 16 * 2048
    data[pvd] = 1
    data[pvd + 1:pvd + 6] = b"CD001"
    data[pvd + 8:pvd + 40] = system_id.ljust(32)
    root = bytearray(34)
    root[0] = 34
    struct.pack_into("<I", root, 2, 18)
    struct.pack_into("<I", root, 10, 2048)
    data[pvd + 156:pvd + 190] = root

    def record(name, extent, size):
        length = 33 + len(name) + (1 if len(name) % 2 == 0 else 0)
        entry = bytearray(length)
        entry[0] = length
        struct.pack_into("<I", entry, 2, extent)
        struct.pack_into("<I", entry, 10, size)
        entry[32] = len(name)
        entry[33:33 + len(name)] = name
        return bytes(entry)

    entries = record(b"\x00", 18, 2048) + record(b"\x01", 18, 2048) + record(b"SYSTEM.CNF;1", 20, len(cnf))
    data[18 * 2048:18 * 2048 + len(entries)] = entries
    data[20 * 2048:20 * 2048 + len(cnf)] = cnf
    return bytes(data)


def raw(image, mode=2):
    """An image as a raw 2352-byte-sector track (what a .cue's .bin holds)."""
    out = bytearray()
    for index in range(len(image) // 2048):
        sector = bytearray(2352)
        sector[:12] = games.SYNC
        sector[15] = mode
        offset = 16 if mode == 1 else 24
        sector[offset:offset + 2048] = image[index * 2048:(index + 1) * 2048]
        out += sector
    return bytes(out)


def pbp(category):
    keys = b"CATEGORY\x00TITLE\x00\x00\x00"
    values = category.ljust(4, b"\x00") + b"Invented\x00\x00\x00\x00"
    entries = struct.pack("<HHIII", 0, 0x0204, len(category) + 1, 4, 0) + \
        struct.pack("<HHIII", 9, 0x0204, 9, 12, 4)
    key_start = 20 + len(entries)
    sfo = b"\x00PSF" + struct.pack("<IIII", 0x0101, key_start, key_start + len(keys), 2) + entries + keys + values
    return b"\x00PBP" + struct.pack("<I", 0x10000) + struct.pack("<8I", 40, *([40 + len(sfo)] * 7)) + sfo


def cartridge(at, text, size=0x8000):
    data = bytearray(size)
    data[at:at + len(text)] = text
    return bytes(data)


# ----- the table ----------------------------------------------------------------------------------------------------

def test_every_core_on_the_tv_is_known_and_no_other():
    assert set(games.CORES) == TV_CORES
    for entry in games.SYSTEMS:
        assert (entry.core is None) == (entry.status == games.CANNOT), entry.key
        assert entry.core is None or entry.core in TV_CORES


def test_folder_names_and_aliases_name_one_system_each():
    seen = {}
    for entry in games.SYSTEMS:
        for name in (entry.name, entry.key) + entry.aliases:
            folded = games._fold(name)
            assert seen.setdefault(folded, entry.key) == entry.key, (name, seen[folded], entry.key)
    assert games.folder_system("Super Nintendo").key == "snes"
    assert games.folder_system("SNES").key == "snes"
    assert games.folder_system("super-nintendo").key == "snes"
    assert games.folder_system("PSX").key == "ps1"
    assert games.folder_system("Pokemon Mini").key == "pokemini"
    assert games.folder_system("Recreativas").key == "arcade"
    assert games.folder_system("Game Boy Color").key == "gbc"
    assert games.folder_system("Mis cosas") is None


def test_the_folders_are_named_as_people_say_them():
    names = {entry.key: entry.name for entry in games.SYSTEMS}
    assert [names[key] for key in ("nes", "snes", "n64", "gb", "gbc", "gba", "md", "sms", "gg", "ps1", "pce",
                                   "arcade")] == [
        "NES", "Super Nintendo", "Nintendo 64", "Game Boy", "Game Boy Color", "Game Boy Advance", "Mega Drive",
        "Master System", "Game Gear", "PlayStation", "PC Engine", "Arcade"]


def test_accepted_takes_game_files_only():
    assert games.accepted("Plumber Quest (Europe).sfc")
    assert games.accepted("Space Game (USA) (Track 1).bin")
    assert games.accepted("cart.p8.png")
    assert games.accepted("set.zip")
    assert not games.accepted("Plumber Quest (Europe).sfc.part")
    assert not games.accepted(".hidden.sfc")
    assert not games.accepted("notes.txt")
    assert not games.accepted("photo.jpg")


def test_the_root_is_the_shared_storage_on_android_and_kodi_s_home_elsewhere(monkeypatch):
    monkeypatch.setattr(games, "android", lambda: True)
    assert games.library_root(lambda path: "unused") == "/storage/emulated/0/Juegos"
    assert [box[0] for box in games.inboxes("/storage/emulated/0/Juegos")] == [
        "/storage/emulated/0/Juegos", "/storage/emulated/0/Download"]
    monkeypatch.setattr(games, "android", lambda: False)
    assert games.library_root(lambda path: path.replace("special://home/", "C:/Kodi/")) == "C:/Kodi/Juegos"
    assert len(games.inboxes("C:/Kodi/Juegos")) == 1


# ----- titles and versions ------------------------------------------------------------------------------------------

@pytest.mark.parametrize("name, title", [
    ("Legend of Zelda, The - A Link to the Past (Europe)", "The Legend of Zelda: A Link to the Past"),
    ("Plumber_Quest_(USA)_(Rev 1)_[!]", "Plumber Quest"),
    ("Aventure, L' (France)", "L'Aventure"),
    ("Ciudad Perdida, La - Parte 2 (Spain)", "La Ciudad Perdida: Parte 2"),
    ("Street Fighter II: The World Warrior (World 910522)", "Street Fighter II: The World Warrior"),
    ("Metal Slug - Super Vehicle-001", "Metal Slug: Super Vehicle-001"),
    ("The King of Fighters '98 - The Slugfest / King of Fighters '98 - Dream Match (NGM-2420)",
     "The King of Fighters '98: The Slugfest"),
    ("tiny tank", "Tiny tank"),
])
def test_clean_titles(name, title):
    assert games.clean_title(name) == title


def test_data_folders_name_their_game():
    assert games.title_of("Quake/id1/pak0.pak") == "Quake"
    assert games.title_of("ScummVM/Lure of the Temptress/lure.scummvm") == "Lure of the Temptress"
    assert games.title_of("Doom/Freedoom/freedoom2.wad") == "Freedoom2"
    assert games.title_of("PICO-8/celeste_clone.p8.png") == "Celeste clone"


def best(*names):
    return sorted(names, key=games.preference)[0]


def test_spain_or_europe_stand_for_a_game_then_the_usa_then_japan():
    assert best("Hero (Japan).sfc", "Hero (USA).sfc", "Hero (Europe).sfc", "Hero (Spain).sfc") == "Hero (Spain).sfc"
    assert best("Hero (Japan).sfc", "Hero (USA).sfc", "Hero (Europe).sfc") == "Hero (Europe).sfc"
    assert best("Hero (Japan).sfc", "Hero (USA).sfc") == "Hero (USA).sfc"
    assert best("Hero (Japan, USA).sfc", "Hero (Japan).sfc") == "Hero (Japan, USA).sfc"
    assert best("Hero (Germany).sfc", "Hero (Japan).sfc") == "Hero (Japan).sfc"
    assert best("Hero (Europe) (Beta).sfc", "Hero (USA).sfc") == "Hero (USA).sfc"
    assert best("Hero (USA).sfc", "Hero (USA) (Rev 1).sfc") == "Hero (USA) (Rev 1).sfc"
    assert best("Hero (Europe) (En,Fr,De).sfc", "Hero (Europe) (En,Fr,De,Es,It).sfc") == \
        "Hero (Europe) (En,Fr,De,Es,It).sfc"
    assert best("Hero (U) [b1].smc", "Hero (U) [!].smc") == "Hero (U) [!].smc"
    assert best("Hero (World 910522).zip", "Hero (Japan 911210).zip") == "Hero (World 910522).zip"
    assert games.variant_label("Hero (Japan) (Rev 1).sfc") == "Japan, Rev 1"


# ----- what bytes say ---------------------------------------------------------------------------------------------------

def sniff(tmp_path, name, data):
    path = write(tmp_path / name, data)
    with open(path, "rb") as handle:
        return games.bytes_system(name, handle)


def test_headers_tell_the_shared_extensions_apart(tmp_path):
    assert sniff(tmp_path, "a.bin", cartridge(0x100, b"SEGA MEGA DRIVE")) == "md"
    assert sniff(tmp_path, "b.bin", cartridge(0x100, b"SEGA 32X")) == "32x"
    assert sniff(tmp_path, "c.bin", cartridge(0, b"g GCE 1982")) == "vectrex"
    assert sniff(tmp_path, "d.bin", cartridge(0, b"\x00" * 16)) is None  # an Atari 2600 game says nothing
    assert sniff(tmp_path, "e.iso", iso_image()) == "ps1"
    assert sniff(tmp_path, "f.iso", iso_image(cnf=b"BOOT2 = cdrom0:\\SLES_500.01;1\r\n")) == "ps2"
    assert sniff(tmp_path, "g.iso", iso_image(system_id=b"PSP GAME")) == "psp"
    assert sniff(tmp_path, "h.iso", iso_image(system_id=b"LINUX")) is None
    assert sniff(tmp_path, "i.bin", raw(iso_image())) == "ps1"
    assert sniff(tmp_path, "j.bin", raw(iso_image(system_id=b"", head=b"SEGA SEGASATURN "), mode=1)) == "saturn"
    assert sniff(tmp_path, "k.iso", iso_image(system_id=b"", head=b"SEGADISCSYSTEM  ")) == "megacd"
    assert sniff(tmp_path, "l.iso", cartridge(0x1C, struct.pack(">I", games.GAMECUBE_MAGIC))) == "gamecube"
    assert sniff(tmp_path, "m.iso", cartridge(0x18, struct.pack(">I", games.WII_MAGIC))) == "wii"
    assert sniff(tmp_path, "n.gcz", struct.pack("<II", 0xB10BC001, 1) + bytes(64)) == "wii"
    assert sniff(tmp_path, "o.rvz", b"RVZ\x01" + bytes(0x44) + struct.pack(">I", 1) + bytes(16)) == "gamecube"
    assert sniff(tmp_path, "p.pbp", pbp(b"ME")) == "ps1"
    assert sniff(tmp_path, "q.pbp", pbp(b"EG")) == "psp"
    assert sniff(tmp_path, "r.wad", b"IWAD" + bytes(60)) == "doom"
    assert sniff(tmp_path, "s.wad", struct.pack(">I", 0x20) + b"Is\x00\x00" + bytes(56)) == "wii"
    assert sniff(tmp_path, "t.3ds", cartridge(0x100, b"NCSD")) == "n3ds"
    assert sniff(tmp_path, "u.3ds", b"MM\x00\x00 a 3D Studio model") is None


def cue(folder, stem, tracks=1, data=None, extra=""):
    lines = [extra] if extra else []
    for number in range(1, tracks + 1):
        name = "{} (Track {}).bin".format(stem, number) if tracks > 1 else stem + ".bin"
        lines += ['FILE "{}" BINARY'.format(name), "  TRACK {:02d} {}".format(
            number, "MODE2/2352" if number == 1 else "AUDIO"), "    INDEX 01 00:00:00"]
        write(Path(folder) / name, data if number == 1 and data is not None else bytes(2352 * 4))
    return write(Path(folder) / (stem + ".cue"), "\n".join(lines).encode())


def test_a_cue_sheet_says_its_system_by_its_data_track(tmp_path):
    sheet = cue(tmp_path, "Space Game (USA)", tracks=2, data=raw(iso_image()))
    assert games.identify(str(sheet)).key == "ps1"
    assert games.sheet_files(str(sheet)) == ["Space Game (USA) (Track 1).bin", "Space Game (USA) (Track 2).bin"]
    dreamcast = cue(tmp_path / "dc", "Sky Racer (Europe)", extra="REM HIGH-DENSITY AREA")
    assert games.identify(str(dreamcast)).key == "dreamcast"


def zipped(path, members):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as packed:
        for name, data in members.items():
            packed.writestr(name, data)
    when = time.time() - 600
    os.utime(path, (when, when))
    return path


def test_a_zip_of_one_game_is_that_game_s_and_an_arcade_set_is_known_by_its_name(tmp_path):
    one = zipped(tmp_path / "Tiny Tank (World).zip", {"Tiny Tank (World).nes": b"NES\x1a" + bytes(32),
                                                      "readme.txt": b"hi"})
    assert games.identify(str(one)) == games.Found("nes", "Tiny Tank (World).nes", None)
    sega = zipped(tmp_path / "Rally (Europe).zip", {"Rally (Europe).bin": cartridge(0x100, b"SEGA GENESIS")})
    assert games.identify(str(sega)).key == "md"
    two = zipped(tmp_path / "pair.zip", {"one.nes": b"1", "two.nes": b"2"})
    assert games.identify(str(two)) is None
    # Its makers' files beside the game (the user's GBA zip, 2 December 2026) count for nothing
    leaf = zipped(tmp_path / "Leaf (Europe).zip", {"rs-leaf.gba": bytes(64), "eAt.RiZe": b"art",
                                                    "rs-leaf.nfo": b"x", "file_id.diz": b"x"})
    assert games.identify(str(leaf)) == games.Found("gba", "rs-leaf.gba", None)
    arcade = zipped(tmp_path / "gridlee.zip", {"chip1.bin": bytes(16), "chip2.bin": bytes(16)})
    found = games.identify(str(arcade))
    assert found.key == "arcade" and found.arcade.title == "Gridlee"
    assert games.is_bios("neogeo.zip") and games.is_bios("SCPH1001.BIN")
    assert not games.is_bios("gridlee.zip")
    assert games.identify(str(zipped(tmp_path / "holiday.zip", {"photo.jpg": b"x"}))) is None
    # A zip named as a set but holding somebody's files is no arcade game
    assert games.identify(str(zipped(tmp_path / "other" / "gridlee.zip", {"notes/letter.docx": b"x"}))) is None
    assert games.identify(str(write(tmp_path / "README.md", b"# Notes"))) is None
    assert games.identify(str(write(tmp_path / "Rally (Europe).md", cartridge(0x100, b"SEGA MEGA DRIVE")))).key == "md"


def test_what_comes_with_a_game_goes_and_an_arcade_set_or_a_save_stays(tmp_path):
    import zipfile
    rom = bytes(range(256)) * 64
    leaf = zipped(tmp_path / "Leaf (Europe).zip", {"rs-leaf.gba": rom, "eAt.RiZe": b"art", "rs-leaf.nfo": b"x",
                                                    "file_id.diz": b"x", "readme.txt": b"x"})
    assert sorted(games.zip_extras(str(leaf))) == ["eAt.RiZe", "file_id.diz", "readme.txt", "rs-leaf.nfo"]
    assert games.strip_zip(str(leaf)) == 4
    with zipfile.ZipFile(leaf) as packed:
        assert packed.namelist() == ["rs-leaf.gba"] and packed.read("rs-leaf.gba") == rom
    assert games.strip_zip(str(leaf)) == 0 and games.identify(str(leaf)).key == "gba"
    # An arcade set's files are its chips, and a zip that carries a save keeps it whole
    arcade = zipped(tmp_path / "gridlee.zip", {"chip1.bin": bytes(16), "chip2.bin": bytes(16), "x.nfo": b"x"})
    assert games.zip_extras(str(arcade)) == [] and games.strip_zip(str(arcade)) == 0
    saved = zipped(tmp_path / "Tiny Tank (World).zip", {"Tiny Tank (World).nes": b"NES" + bytes(32),
                                                         "Tiny Tank (World).sav": b"s", "x.nfo": b"x"})
    assert games.zip_extras(str(saved)) == []
    assert games.is_makers_file("file_id.DIZ") and games.is_makers_file("rs-leaf.nfo")
    assert not games.is_makers_file("Leaf.sav") and not games.is_makers_file("game.gba")


# ----- the library ------------------------------------------------------------------------------------------------------------

def test_the_library_lists_one_entry_per_game_and_hides_what_cannot_play(tmp_path):
    root = tmp_path / "Juegos"
    for region in ("Europe", "USA", "Japan"):
        write(root / "NES" / "Tiny Tank ({}).nes".format(region), b"x")
    write(root / "SNES" / "Legend of Plumbers, The - Lost Isle (USA).sfc", b"x")  # an alias' folder
    for disc in (1, 2):
        cue(root / "PlayStation", "Dragon Saga (Europe) (Disc {})".format(disc), data=raw(iso_image()))
    write(root / "PlayStation" / "Dragon Saga (Europe).m3u",
          b"Dragon Saga (Europe) (Disc 1).cue\nDragon Saga (Europe) (Disc 2).cue\n")
    write(root / "PSP" / "Handheld Hero (Europe).cso", b"x")
    zipped(root / "Arcade" / "gridlee.zip", {"a.bin": b"x"})
    zipped(root / "Arcade" / "mslug.zip", {"a.bin": b"x"})  # needs neogeo: not listed
    zipped(root / "Arcade" / "neogeo.zip", {"a.bin": b"x"})  # a BIOS: no game, not counted
    write(root / "ScummVM" / "Lure of the Temptress" / "lure.scummvm", b"lure")
    write(root / "ScummVM" / "Lure of the Temptress" / "readme.txt", b"x")
    write(root / "Quake" / "id1" / "pak0.pak", b"x")
    write(root / "Doom" / "Freedoom" / "freedoom2.wad", b"IWAD")
    write(root / "Mis cosas" / "Tiny Tank (Europe).nes", b"x")  # no system's folder: the inbox's
    write(root / "NES" / "half.nes.part", b"x")
    listed, hidden = games.library(str(root), titles={"freedoom2.wad": {"title": "Freedoom: Phase 2"}})
    titles = [(game.system, game.title) for game in listed]
    assert titles == [("nes", "Tiny Tank"), ("snes", "The Legend of Plumbers: Lost Isle"), ("ps1", "Dragon Saga"),
                      ("arcade", "Gridlee"), ("scummvm", "Lure of the Temptress"), ("doom", "Freedoom: Phase 2"),
                      ("quake", "Quake")]
    tank = listed[0]
    assert tank.path.endswith("Tiny Tank (Europe).nes")
    assert [label for _, label in tank.variants] == ["Europe", "USA", "Japan"]
    assert listed[2].path.endswith("Dragon Saga (Europe).m3u")
    assert listed[3].core == "game.libretro.fbneo" and listed[3].alternatives == ("game.libretro.mame2003_plus",)
    assert hidden == {"psp": 1, "arcade": 1}


# ----- the intake ---------------------------------------------------------------------------------------------------------------

def test_the_intake_sorts_what_held_still_and_leaves_the_rest(tmp_path):
    root = tmp_path / "Juegos"
    download = tmp_path / "Download"
    boxes = [(str(root), 2, True), (str(download), 2, False)]
    write(root / "Plumber Quest (Europe).sfc", b"x")
    cue(root, "Space Game (USA)", tracks=2, data=raw(iso_image()))
    write(root / "notes.txt", b"x")
    write(root / "scph1001.bin", b"x")
    write(root / "Arriving (Europe).gba", b"x", age=2)  # still being written
    write(root / "Mis cosas" / "Rally (Europe).md", cartridge(0x100, b"SEGA MEGA DRIVE"))
    write(root / "Game Boy Advance" / "Kept (Europe).gba", b"x")  # the library: never the inbox's
    write(download / "Holiday.jpg", b"x")
    for name in ("README.md", "Installer.dmg", "server.crt", "chair.3ds", "module.vb", "paper.lyx"):
        write(download / name, b"# not a game")  # other files that share a system's extension
    write(download / "Tiny Tank (World).gb", b"x")
    write(download / "Pocket" / "Handheld Hero (Europe).cso", b"x")
    zipped(download / "documents.zip", {"letter.txt": b"x"})
    seen = {}
    now = time.time()
    moves, report = games.plan(str(root), seen, now=now, boxes=boxes)
    assert moves == []  # the first look only notes sizes and times
    with open(root / "Arriving (Europe).gba", "ab") as arriving:  # more of it came meanwhile
        arriving.write(b"more")
    moves, report = games.plan(str(root), seen, now=now + games.STABLE + 1, boxes=boxes)
    targets = sorted(os.path.relpath(move.target, root).replace(os.sep, "/") for move in moves)
    assert targets == ["Game Boy/Tiny Tank (World).gb", "Mega Drive/Rally (Europe).md",
                       "PSP/Handheld Hero (Europe).cso", "PlayStation/Space Game (USA) (Track 1).bin",
                       "PlayStation/Space Game (USA) (Track 2).bin", "PlayStation/Space Game (USA).cue",
                       "Super Nintendo/Plumber Quest (Europe).sfc"]
    assert [os.path.basename(path) for path in report.unknown] == ["notes.txt"]
    assert [os.path.basename(path) for path in report.bios] == ["scph1001.bin"]
    assert [os.path.basename(path) for path in report.waiting] == ["Arriving (Europe).gba"]
    moved, failed = games.apply(moves, str(root))
    assert len(moved) == 7 and not failed
    assert (root / "PlayStation" / "Space Game (USA) (Track 2).bin").is_file()
    assert not (root / "Plumber Quest (Europe).sfc").exists()
    assert (download / "Holiday.jpg").is_file() and (download / "documents.zip").is_file()
    assert (download / "README.md").is_file() and (download / "chair.3ds").is_file()
    assert (root / "notes.txt").is_file() and (root / "scph1001.bin").is_file()


def test_a_file_the_tv_s_page_finished_needs_no_wait_and_nothing_is_overwritten(tmp_path):
    root = tmp_path / "Juegos"
    fresh = write(root / "Tiny Tank (World).gb", b"new", age=1)
    write(root / "Game Boy" / "Tiny Tank (World).gb", b"old")
    write(root / "Hero (Europe).gba", b"x", age=1)
    seen = {}
    moves, report = games.plan(str(root), seen, boxes=[(str(root), 2, True)],
                               ready=[str(fresh), str(root / "Hero (Europe).gba")])
    assert [os.path.basename(move.target) for move in moves] == ["Hero (Europe).gba"]
    assert [os.path.basename(path) for path in report.conflicts] == ["Tiny Tank (World).gb"]


def test_disc_sets_get_a_playlist_once(tmp_path):
    root = tmp_path / "Juegos"
    for disc in (2, 1):
        cue(root / "PlayStation", "Dragon Saga (Europe) (Disc {})".format(disc), data=raw(iso_image()))
    cue(root / "PlayStation", "Single (Europe)", data=raw(iso_image()))
    assert games.playlists(str(root)) == [(str(root / "PlayStation" / "Dragon Saga (Europe).m3u"),
                                           "Dragon Saga (Europe) (Disc 1).cue\nDragon Saga (Europe) (Disc 2).cue\n")]
    assert games.write_playlists(str(root)) == [str(root / "PlayStation" / "Dragon Saga (Europe).m3u")]
    assert games.playlists(str(root)) == []


def test_a_zipped_game_reaches_its_core_as_the_core_can_read_it(tmp_path):
    nes = zipped(tmp_path / "Tiny Tank (World).zip", {"Tiny Tank (World).nes": b"NES\x1a"})
    assert games.launch_path(str(nes), "game.libretro.nestopia", str(tmp_path / "temp")).startswith("zip://")
    rom = cartridge(0x100, b"SEGA MEGA DRIVE", size=0x400)
    sega = zipped(tmp_path / "Rally (Europe).zip", {"Rally (Europe).md": rom})
    unpacked = games.launch_path(str(sega), "game.libretro.genplus", str(tmp_path / "temp"))
    assert unpacked == str(tmp_path / "temp" / "Rally (Europe).md") and Path(unpacked).read_bytes() == rom
    arcade = zipped(tmp_path / "gridlee.zip", {"a.bin": b"x"})
    assert games.launch_path(str(arcade), "game.libretro.fbneo", str(tmp_path / "temp")) == str(arcade)
    assert games.launch_path(str(tmp_path / "plain.nes"), "game.libretro.nestopia", "unused") == \
        str(tmp_path / "plain.nes")


# ----- Nintendo 64's CPU core -------------------------------------------------------------------------------------

def n64_rom(ipl3_sum=0xD057C85244, region=b"P", size=0x2000):
    """An invented ROM in .z64 order: the first word, a region letter, an IPL3 whose words add up to
    ipl3_sum (Nintendo's CIC 6102 by default), nothing else."""
    words = [0xFFFFFFFF] * (ipl3_sum // 0xFFFFFFFF) + [ipl3_sum % 0xFFFFFFFF]
    words += [0] * (1008 - len(words))
    data = bytearray(size)
    data[0:4] = b"\x80\x37\x12\x40"
    data[0x20:0x2C] = b"INVENTED 64 "
    data[0x3B:0x3F] = b"NZZ" + region
    data[0x40:0x1000] = struct.pack(">1008I", *words)
    return bytes(data)


def swapped(data, order):
    if order == "v64":
        out = bytearray(data)
        out[0::2], out[1::2] = data[1::2], data[0::2]
        return bytes(out)
    return b"".join(data[at:at + 4][::-1] for at in range(0, len(data), 4))


def test_a_licensed_n64_cartridge_keeps_the_recompiler_and_homebrew_gets_the_interpreter(tmp_path):
    core = "game.libretro.mupen64plus-nx"
    licensed = write(tmp_path / "Nintendo 64" / "Invented Kart (Europe).z64", n64_rom())
    assert games.licensed_n64(str(licensed))
    assert games.core_options(core, str(licensed)) == {"mupen64plus-cpucore": "dynamic_recompiler"}
    assert games.recompiles(core, games.core_options(core, str(licensed)))
    for order in ("v64", "n64"):  # the same cartridge in the other byte orders
        other = write(tmp_path / "Nintendo 64" / ("Invented Kart (Europe)." + order), swapped(n64_rom(), order))
        assert games.licensed_n64(str(other)), order
    packed = zipped(tmp_path / "Nintendo 64" / "Invented Kart (Europe).zip", {"Invented Kart (Europe).z64": n64_rom()})
    assert games.licensed_n64(str(packed))
    # Homebrew: its own boot code (libdragon's IPL3 since 2023), or Nintendo's with no region
    homebrew = write(tmp_path / "Nintendo 64" / "Jam (World).z64", n64_rom(ipl3_sum=0x861B1D6BA5, region=b"\x00"))
    assert games.core_options(core, str(homebrew)) == {"mupen64plus-cpucore": "cached_interpreter"}
    assert not games.recompiles(core, games.core_options(core, str(homebrew)))
    copied_boot = write(tmp_path / "Nintendo 64" / "Old Demo.z64", n64_rom(region=b"\x00"))
    assert not games.licensed_n64(str(copied_boot))
    # A game that once took Kodi down, and what is no ROM at all
    assert games.core_options(core, str(licensed), unsafe={str(licensed): "Invented Kart"}) == {
        "mupen64plus-cpucore": "cached_interpreter"}
    assert not games.licensed_n64(str(write(tmp_path / "notes.z64", b"# not a rom")))
    assert games.core_options("game.libretro.parallel_n64", str(licensed)) == {
        "parallel-n64-cpucore": "dynamic_recompiler_ari64"}
    assert games.core_options("game.libretro.nestopia", str(licensed)) == {}


# ----- Seguir jugando and Juegos' order -----------------------------------------------------------------------------

def test_kodi_keys_a_game_s_saves_on_its_path_s_last_three_parts(tmp_path):
    # The CRCs of two folders Kodi 22 RC2 made on the PC, 1 December 2026, for free games
    assert games.kodi_crc("Juegos/Arcade/gridlee.zip") == 0x1B6F6023
    assert games.kodi_crc("games/nes/nova.nes") == 0x4C1701A4
    assert games.save_key("C:\\Users\\Someone\\AppData\\Roaming\\Kodi\\Juegos\\Arcade\\gridlee.zip") == \
        "Juegos/Arcade/gridlee.zip"
    assert games.save_key("/storage/emulated/0/Juegos/NES/nova.nes") == "Juegos/NES/nova.nes"
    inside = games.zip_member_url("/storage/emulated/0/Juegos/NES/Nova (World).zip", "Nova (World).nes")
    assert games.save_key(inside) == "NES/Nova (World).zip/Nova (World).nes"
    root = tmp_path / "games"
    rom = "/storage/emulated/0/Juegos/NES/Nova (Europe).nes"
    folder = root / "Nova (Europe).nes_{:08x}".format(games.kodi_crc("Juegos/NES/Nova (Europe).nes"))
    assert games.newest_save(str(root), rom) is None
    folder.mkdir(parents=True)
    (folder / "savedata.srm").write_bytes(b"x")
    assert games.newest_save(str(root), rom) is None  # the core's own memory is no savestate
    for name in ("20261201_150158.sav", "20261201_153153.sav", "20261201_153153.jpg", "20261130_235959.sav"):
        (folder / name).write_bytes(b"x")
    assert games.newest_save(str(root), rom) == str(folder / "20261201_153153.sav")
    other = root / "Nova (Europe).nes_{:08x}".format(games.kodi_crc("Juegos/Game Boy/Nova (Europe).nes"))
    other.mkdir()
    (other / "20261202_000000.sav").write_bytes(b"x")  # another file of that name, elsewhere: not this game's
    assert games.newest_save(str(root), rom) == str(folder / "20261201_153153.sav")


def test_juegos_orders_by_last_started_title_system_or_newest_file():
    listed = [{"key": "nes:b", "title": "Beta", "added": 30}, {"key": "nes:a", "title": "Álamo", "added": 10},
              {"key": "gb:c", "title": "Cometa", "added": 20}]
    played = {"gb:c": 200, "nes:a": 100}
    assert [game["key"] for game in games.sort_games(listed, "recent", played)] == ["gb:c", "nes:a", "nes:b"]
    assert [game["key"] for game in games.sort_games(listed, "recent")] == ["nes:b", "nes:a", "gb:c"]
    assert [game["title"] for game in games.sort_games(listed, "title")] == ["Álamo", "Beta", "Cometa"]
    assert [game["key"] for game in games.sort_games(listed, "added")] == ["nes:b", "gb:c", "nes:a"]
    assert games.sort_games(listed, "system") == listed
