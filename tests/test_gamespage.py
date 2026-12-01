"""Juegos' plugin side (resources/lib/gamespage.py) with stand-ins for Kodi: a Nintendo 64 game starts with the
CPU core Kodyfin chose set on its core first (kodyfin.games.core_options), a start on the recompiler is noted
for the service, and the other systems' games start as they did. Every ROM here is invented."""

import importlib.util
import json
import struct
import sys
import types
import urllib.parse
from pathlib import Path

import pytest

from kodyfin import games

MODULE = Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin" / "resources" / "lib" / "gamespage.py"
N64 = "game.libretro.mupen64plus-nx"


def n64_rom(ipl3_sum=0xD057C85244, region=b"P"):
    """An invented .z64: its first word, a region letter and an IPL3 whose words add up to ipl3_sum."""
    words = [0xFFFFFFFF] * (ipl3_sum // 0xFFFFFFFF) + [ipl3_sum % 0xFFFFFFFF]
    data = bytearray(0x2000)
    data[0:4] = b"\x80\x37\x12\x40"
    data[0x3B:0x3F] = b"NZZ" + region
    data[0x40:0x1000] = struct.pack(">1008I", *(words + [0] * (1008 - len(words))))
    return bytes(data)


class Kodi(object):
    def __init__(self, tmp_path):
        self.tmp = tmp_path
        self.played, self.builtins, self.written = [], [], []
        self.settings = {N64: {"mupen64plus-cpucore": "dynamic_recompiler"}, "game.libretro.nestopia": {}}

    def path(self, special):
        return str(self.tmp / special.replace("special://", "").replace(":", ""))

    def profile(self, name):
        return self.tmp / "profile" / "addon_data" / "service.kodyfin" / name

    def start(self, rom, core, title):
        query = "?" + urllib.parse.urlencode({"action": "playgame", "file": str(rom), "core": core, "title": title,
                                              "platform": "Nintendo 64"})
        self.module.play(query)


@pytest.fixture
def kodi(tmp_path, monkeypatch):
    fake = Kodi(tmp_path)

    def module(name, **attributes):
        made = types.ModuleType(name)
        made.__dict__.update(attributes)
        monkeypatch.setitem(sys.modules, name, made)

    class Player(object):
        def play(self, path, item):
            fake.played.append((path, item.title))

    class Tag(object):
        def __getattr__(self, name):
            return lambda *args: None

    class ListItem(object):
        def __init__(self, label="", offscreen=False):
            assert offscreen, "the plugin never takes the GUI lock"
            self.title = label

        def setPath(self, path):
            self.path = path

        def getGameInfoTag(self):
            return Tag()

    class Addon(object):
        def __init__(self, addon_id=None):
            if addon_id and addon_id not in fake.settings and addon_id != "plugin.video.kodyfin":
                raise RuntimeError("no add-on " + addon_id)
            self.id = addon_id

        def getSetting(self, key):
            return fake.settings[self.id].get(key, "")

        def setSetting(self, key, value):
            fake.written.append((self.id, key, value))
            fake.settings[self.id][key] = value

        def getLocalizedString(self, number):
            return ""

    module("xbmc", LOGINFO=1, LOGWARNING=2, log=lambda message, level=1: None, Player=Player,
           executebuiltin=lambda command, wait=False: fake.builtins.append(command), getInfoLabel=lambda label: "")
    module("xbmcgui", ListItem=ListItem)
    module("xbmcaddon", Addon=Addon)
    module("xbmcplugin")
    module("xbmcvfs", translatePath=fake.path)
    spec = importlib.util.spec_from_file_location("gamespage_under_test", MODULE)
    fake.module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(fake.module)
    monkeypatch.setattr(fake.module, "installed", lambda core, known=None: core in fake.settings)
    return fake


def rom(kodi, name, data):
    path = kodi.tmp / "Juegos" / "Nintendo 64" / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return path


def test_a_licensed_cartridge_starts_on_the_recompiler_and_the_start_is_noted(kodi):
    cartridge = rom(kodi, "Invented Kart (Europe).z64", n64_rom())
    kodi.start(cartridge, N64, "Invented Kart")
    assert kodi.played == [(str(cartridge), "Invented Kart")]
    assert kodi.written == []  # already so: nothing written
    note = json.loads(kodi.profile(games.START_MARK).read_text(encoding="utf-8"))
    assert note["path"] == str(cartridge) and note["title"] == "Invented Kart" and note["core"] == N64


def test_homebrew_starts_on_the_interpreter_with_nothing_noted(kodi):
    jam = rom(kodi, "Jam (World).z64", n64_rom(ipl3_sum=0x861B1D6BA5, region=b"\x00"))
    kodi.start(jam, N64, "Jam")
    assert kodi.written == [(N64, "mupen64plus-cpucore", "cached_interpreter")]
    assert kodi.played == [(str(jam), "Jam")]
    assert not kodi.profile(games.START_MARK).exists()


def test_a_game_that_took_kodi_down_starts_on_the_interpreter(kodi):
    cartridge = rom(kodi, "Invented Kart (Europe).z64", n64_rom())
    unsafe = kodi.profile(games.UNSAFE)
    unsafe.parent.mkdir(parents=True, exist_ok=True)
    unsafe.write_text(json.dumps({str(cartridge): "Invented Kart"}), encoding="utf-8")
    kodi.start(cartridge, N64, "Invented Kart")
    assert kodi.settings[N64]["mupen64plus-cpucore"] == "cached_interpreter"
    assert not kodi.profile(games.START_MARK).exists()


def test_other_systems_cores_are_left_as_they_are(kodi):
    nes = kodi.tmp / "Juegos" / "NES" / "Nova (Europe).nes"
    nes.parent.mkdir(parents=True)
    nes.write_bytes(b"NES\x1a" + bytes(32))
    kodi.start(nes, "game.libretro.nestopia", "Nova")
    assert kodi.written == [] and kodi.played == [(str(nes), "Nova")]
    assert not kodi.profile(games.START_MARK).exists()
