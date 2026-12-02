"""Juegos' plugin side (resources/lib/gamespage.py) with stand-ins for Kodi: a Nintendo 64 game starts with the
CPU core Kodyfin chose set on its core first (kodyfin.games.core_options), a start on the recompiler is noted
for the service, and the other systems' games start as they did. Every ROM here is invented."""

import importlib.util
import json
import os
import re
import struct
import time
import sys
import types
import urllib.parse
from pathlib import Path

import pytest

from kodyfin import games

PLUGIN = Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin"
MODULE = PLUGIN / "resources" / "lib" / "gamespage.py"
N64 = "game.libretro.mupen64plus-nx"


def n64_rom(ipl3_sum=0xD057C85244, region=b"P"):
    """An invented .z64: its first word, a region letter and an IPL3 whose words add up to ipl3_sum."""
    words = [0xFFFFFFFF] * (ipl3_sum // 0xFFFFFFFF) + [ipl3_sum % 0xFFFFFFFF]
    data = bytearray(0x2000)
    data[0:4] = b"\x80\x37\x12\x40"
    data[0x3B:0x3F] = b"NZZ" + region
    data[0x40:0x1000] = struct.pack(">1008I", *(words + [0] * (1008 - len(words))))
    return bytes(data)


def spanish():
    text = (PLUGIN / "resources" / "language" / "resource.language.es_es" / "strings.po").read_text(encoding="utf-8")
    return {int(number): (msgstr or msgid) for number, msgid, msgstr in
            re.findall(r'msgctxt "#(\d+)"\nmsgid "(.*)"\nmsgstr "(.*)"', text.replace("\r\n", "\n"))}


class Kodi(object):
    def __init__(self, tmp_path):
        self.tmp = tmp_path
        self.played, self.builtins, self.written = [], [], []
        self.clients, self.properties, self.listed, self.labels, self.asked = [], {}, [], {}, []
        self.answer = None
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
        def setGameClient(self, core):
            fake.clients.append(core)

        def __getattr__(self, name):
            return lambda *args: None

    class ListItem(object):
        def __init__(self, label="", label2="", offscreen=False):
            assert offscreen, "the plugin never takes the GUI lock"
            self.title, self.art, self.props = label, {}, {}

        def setPath(self, path):
            self.path = path

        def setProperties(self, values):
            self.props = dict(values)

        def setArt(self, art):
            self.art = dict(art)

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
            return strings.get(number, "")

    strings = spanish()
    module("xbmc", LOGDEBUG=0, LOGINFO=1, LOGWARNING=2, log=lambda message, level=1: None, Player=Player,
           sleep=lambda ms: None, getLanguage=lambda form=0, region=False: "es", ISO_639_1=1,
           executebuiltin=lambda command, wait=False: fake.builtins.append(command),
           getInfoLabel=lambda label: fake.labels.get(label, ""))
    class Dialog(object):
        def yesno(self, heading, message, nolabel="", yeslabel=""):
            fake.asked.append((heading, message))
            return fake.answer == 1

        def yesnocustom(self, heading, message, customlabel, nolabel="", yeslabel=""):
            fake.asked.append((heading, message, customlabel))
            return fake.answer

    module("xbmcgui", ListItem=ListItem, Dialog=Dialog)
    fake.game_on = False
    lib = types.ModuleType("resources.lib")
    nolock = types.ModuleType("resources.lib.nolock")
    nolock.each = lambda *conditions: [fake.game_on for _ in conditions]
    lib.nolock = nolock
    monkeypatch.setitem(sys.modules, "resources", types.ModuleType("resources"))
    monkeypatch.setitem(sys.modules, "resources.lib", lib)
    monkeypatch.setitem(sys.modules, "resources.lib.nolock", nolock)
    # The kept listings (kodyfin.pagecache) through the plugin's own fastpage, on the stand-ins
    fast_spec = importlib.util.spec_from_file_location("resources.lib.fastpage", MODULE.parent / "fastpage.py")
    lib.fastpage = importlib.util.module_from_spec(fast_spec)
    monkeypatch.setitem(sys.modules, "resources.lib.fastpage", lib.fastpage)
    module("xbmcaddon", Addon=Addon)
    module("xbmcplugin", SORT_METHOD_NONE=0, setPluginCategory=lambda handle, title: None,
           addSortMethod=lambda handle, method: None, endOfDirectory=lambda handle, **kwargs: None,
           setProperty=lambda handle, key, value: fake.properties.__setitem__(key, value),
           addDirectoryItems=lambda handle, items: fake.listed.extend(items))
    module("xbmcvfs", translatePath=fake.path)
    fast_spec.loader.exec_module(lib.fastpage)
    spec = importlib.util.spec_from_file_location("gamespage_under_test", MODULE)
    fake.module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(fake.module)
    monkeypatch.setattr(fake.module, "installed", lambda core, known=None: core in fake.settings)
    monkeypatch.setattr(games, "android", lambda: False)
    fake.ask = lambda title, options, eyebrow="": (fake.asked.append((title, [option[0] for option in options])),
                                                   fake.answer)[1]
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



# ----- Seguir jugando, favourites and Juegos' order -------------------------------------------------------------

def library(kodi):
    """Three invented NES games in Juegos and the service's index of them."""
    root = kodi.tmp / "home" / "Juegos"
    listed = []
    for number, title in enumerate(("Alfa", "Beta", "Gamma")):
        rom = root / "NES" / "{} (Europe).nes".format(title)
        rom.parent.mkdir(parents=True, exist_ok=True)
        rom.write_bytes(b"NES\x1a" + bytes(32))
        listed.append({"key": "nes:" + title.lower(), "system": "nes", "title": title, "path": str(rom),
                       "core": "game.libretro.nestopia", "alternatives": [], "variants": [], "added": 100 + number,
                       "licence": ""})
    index = kodi.profile("games.json")
    index.parent.mkdir(parents=True, exist_ok=True)
    index.write_text(json.dumps({"version": games.INDEX_VERSION, "root": str(root), "games": listed}), encoding="utf-8")
    return listed


def marks(kodi, name, value=None):
    target = kodi.tmp / "profile" / "addon_data" / "plugin.video.kodyfin" / name
    if value is not None:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(value), encoding="utf-8")
    return json.loads(target.read_text(encoding="utf-8")) if target.exists() else {}


def titles(kodi):
    return [item.title for _, item, _ in kodi.listed]


def listing(kodi, query):
    kodi.listed.clear()
    kodi.module.page(["plugin://plugin.video.kodyfin/", "1", query])
    return titles(kodi)


def test_juegos_lists_its_rows_seguir_jugando_favoritos_and_each_system(kodi):
    library(kodi)
    now = time.time()
    marks(kodi, "games-played.json", {"nes:gamma": now - 3600, "nes:alfa": now - 86400 * 3})
    marks(kodi, "games-favourites.json", {"nes:beta": now})
    assert listing(kodi, "?page=games") == ["Juegos"]  # the page's own item: its rows list the games
    properties = kodi.properties
    assert properties["kodyfin.firstrow"] == "7500" and properties["kodyfin.ncontinue"] == "2"
    assert properties["kodyfin.nfavourites"] == "1" and properties["kodyfin.rows"] == "1"
    assert properties["kodyfin.r0.title"] == "NES" and properties["kodyfin.r0.shape"] == "nes"
    assert properties["kodyfin.r0.count"] == "3" and properties["kodyfin.r1.title"] == ""
    assert properties["kodyfin.sort"] == "recent" and properties["kodyfin.sortindex"] == "0"
    assert properties["kodyfin.sortname"] == "Jugados hace poco"
    assert properties["kodyfin.gamesurl.sort"] == "plugin://plugin.video.kodyfin/?page=games&sort="
    assert properties["kodyfin.gamesurl.fav"] == "plugin://plugin.video.kodyfin/?page=games&sort=recent&fav=1"
    assert properties["kodyfin.sort2.label"] == "Añadidos hace poco"
    version = properties["kodyfin.v"]
    base = properties["kodyfin.rowbase"]
    assert base == "plugin://plugin.video.kodyfin/?page=games&sort=recent&v=" + version
    assert listing(kodi, base + "&row=continue") == ["Gamma", "Alfa"]
    metas = {item.title: item.props for _, item, _ in kodi.listed}
    assert metas["Gamma"]["meta"] in ("NES · hoy", "NES · ayer")  # an hour ago: today, or past midnight
    assert metas["Alfa"]["meta"] == "NES · hace 3 días" and metas["Alfa"]["herometa"] == "NES · Jugado hace 3 días"
    assert metas["Alfa"]["saved"] == "Sin empezar" and metas["Alfa"]["hint"].startswith("OK para jugar")
    assert metas["Alfa"]["boxless"] == "true" and metas["Alfa"]["mark"] == "games/marks/cartridge.png"
    assert listing(kodi, base + "&row=favourites") == ["Beta"]
    assert listing(kodi, base + "&row=system&n=0") == ["Gamma", "Alfa", "Beta"]
    assert listing(kodi, base + "&row=system&n=1") == []
    assert listing(kodi, "?page=games&sort=title&fav=1") == ["Juegos"]
    assert kodi.properties["kodyfin.fav"] == "1" and kodi.properties["kodyfin.firstrow"] == "7510"
    assert kodi.properties["kodyfin.gamesurl.fav"] == "plugin://plugin.video.kodyfin/?page=games&sort=title"
    assert kodi.properties["kodyfin.nfavourites"] == ""  # Favoritos alone: its row would say it twice
    assert listing(kodi, kodi.properties["kodyfin.rowbase"] + "&row=system&n=0") == ["Beta"]
    marks(kodi, "games-favourites.json", {})
    assert listing(kodi, "?page=games&fav=1") == [] and kodi.properties["kodyfin.count"].startswith("Aún no hay favoritos")


def test_a_row_s_cards_carry_their_pictures_and_where_the_game_was_left(kodi):
    from kodyfin import gamecovers
    listed = library(kodi)
    root = kodi.tmp / "home" / "Juegos"
    gamecovers.write_state(str(root), {"nes:alfa": {"box": True, "shot": True, "hero": True, "v": 5, "at": 1}})
    alfa = listed[0]
    folder = kodi.tmp / "profile" / "games" / "Alfa (Europe).nes_{:08x}".format(
        games.kodi_crc(games.save_key(alfa["path"])))
    folder.mkdir(parents=True)
    (folder / "20261201_153153.sav").write_bytes(b"x")
    (folder / "20261201_153153.jpg").write_bytes(b"x")
    marks(kodi, "games-played.json", {"nes:alfa": time.time()})
    listing(kodi, "?page=games")
    base = kodi.properties["kodyfin.rowbase"]
    listing(kodi, base + "&row=system&n=0")
    cards = {item.title: item for _, item, _ in kodi.listed}
    alfa_card = cards["Alfa"]
    assert alfa_card.art["box"].startswith("image://") and "transform?v=5" in alfa_card.art["box"]
    assert "fanart" in alfa_card.art and alfa_card.props["boxless"] == ""
    assert alfa_card.props["saved"].startswith("Partida guardada hoy a las ") and alfa_card.props["savedicon"] == "save"
    assert alfa_card.props["hint"].startswith("OK para seguir donde lo dejaste")
    assert cards["Beta"].props["boxless"] == "true" and "box" not in cards["Beta"].art
    listing(kodi, base + "&row=continue")
    assert kodi.listed[0][1].art["landscape"].endswith("20261201_153153.jpg")  # the save's own picture


def test_a_game_with_a_save_resumes_from_it_and_empezar_de_nuevo_starts_afresh(kodi):
    listed = library(kodi)
    alfa = listed[0]
    folder = kodi.tmp / "profile" / "games" / "Alfa (Europe).nes_{:08x}".format(
        games.kodi_crc(games.save_key(alfa["path"])))
    folder.mkdir(parents=True)
    (folder / "20261201_153153.sav").write_bytes(b"x")
    address = kodi.module.play_address(alfa["path"], alfa["core"], "Alfa", "NES", alfa["key"])
    kodi.module.play("?" + address.split("?", 1)[1])
    assert kodi.clients == []  # no core named: Kodi asks which save, and the skin picks the newest
    assert "SetProperty(kodyfin.games.resume,1,home)" in kodi.builtins
    assert set(marks(kodi, "games-played.json")) == {"nes:alfa"}
    kodi.builtins.clear()
    kodi.module.play("?" + kodi.module.play_address(alfa["path"], alfa["core"], "Alfa", "NES", alfa["key"],
                                                    start="start").split("?", 1)[1])
    assert kodi.clients == ["game.libretro.nestopia"] and not kodi.builtins
    beta = listed[1]  # no save: its core named, as before
    kodi.module.play("?" + kodi.module.play_address(beta["path"], beta["core"], "Beta", "NES", beta["key"]).split("?", 1)[1])
    assert kodi.clients[-1] == "game.libretro.nestopia"


def test_a_game_s_menu_offers_its_save_its_favourite_and_its_versions(kodi):
    listed = library(kodi)
    alfa = dict(listed[0], variants=[[listed[0]["path"], "Europe"], [listed[0]["path"].replace("Europe", "USA"), "USA"]])
    folder = kodi.tmp / "profile" / "games" / "x_{:08x}".format(games.kodi_crc(games.save_key(alfa["path"])))
    folder.mkdir(parents=True)
    (folder / "20261201_153153.sav").write_bytes(b"x")
    source = "Container(58).ListItem"
    kodi.labels[source + ".Property(game)"] = json.dumps({"key": alfa["key"], "title": "Alfa", "system": "nes",
                                                          "core": alfa["core"], "path": alfa["path"],
                                                          "variants": alfa["variants"]})
    kodi.answer = 2  # Añadir a favoritos
    kodi.module.menu(source, kodi.ask)
    assert kodi.asked[-1] == ("Alfa", ["Seguir jugando", "Empezar de nuevo", "Añadir a favoritos",
                                       "Jugar la versión EE. UU.", "Eliminar de la tele"])
    assert set(marks(kodi, "games-favourites.json")) == {"nes:alfa"} and "Container.Refresh" in kodi.builtins
    kodi.answer = 2
    kodi.module.menu(source, kodi.ask)
    assert kodi.asked[-1][1][2] == "Quitar de favoritos" and marks(kodi, "games-favourites.json") == {}
    kodi.answer = 1  # Empezar de nuevo
    kodi.module.menu(source, kodi.ask)
    assert kodi.clients == ["game.libretro.nestopia"] and kodi.played[-1][0] == alfa["path"]


def test_when_says_the_day_as_people_do(kodi):
    string = spanish().get
    now = time.mktime((2026, 12, 1, 21, 0, 0, 0, 0, -1))
    day = 86400
    assert kodi.module.when(now - 3600, string, now) == "hoy"
    assert kodi.module.when(now - day, string, now) == "ayer"
    assert kodi.module.when(now - 4 * day, string, now) == "hace 4 días"
    assert kodi.module.when(time.mktime((2026, 5, 4, 12, 0, 0, 0, 0, -1)), string, now) == "el 4 de mayo"
    assert kodi.module.when(time.mktime((2025, 12, 31, 12, 0, 0, 0, 0, -1)),
                            string, time.mktime((2026, 1, 1, 9, 0, 0, 0, 0, -1))) == "ayer"


def test_the_tv_session_s_tries_keep_the_core_s_options_and_a_recompiler_start_is_still_noted(kodi):
    jam = rom(kodi, "Jam (World).z64", n64_rom(ipl3_sum=0x861B1D6BA5, region=b"\x00"))
    query = "?" + urllib.parse.urlencode({"action": "playgame", "file": str(jam), "core": N64, "title": "Jam",
                                          "platform": "Nintendo 64", "options": "keep", "from": "start"})
    kodi.module.play(query)
    assert kodi.written == [] and kodi.settings[N64]["mupen64plus-cpucore"] == "dynamic_recompiler"
    assert json.loads(kodi.profile(games.START_MARK).read_text(encoding="utf-8"))["path"] == str(jam)
    assert kodi.clients == [N64]


def test_seguir_jugando_takes_a_game_saved_before_kodyfin_noted_its_start(kodi):
    listed = library(kodi)
    beta = listed[1]
    folder = kodi.tmp / "profile" / "games" / "Beta (Europe).nes_{:08x}".format(
        games.kodi_crc(games.save_key(beta["path"])))
    folder.mkdir(parents=True)
    (folder / "20261130_101010.sav").write_bytes(b"x")
    marks(kodi, "games-played.json", {"nes:gamma": time.time() - 3 * 86400})
    listing(kodi, "?page=games")
    assert kodi.properties["kodyfin.ncontinue"] == "2"
    assert listing(kodi, kodi.properties["kodyfin.rowbase"] + "&row=continue") == ["Beta", "Gamma"]


def test_eliminar_de_la_tele_deletes_the_game_and_changes_juegos_in_place(kodi):
    from kodyfin import gamecovers
    listed = library(kodi)
    root = kodi.tmp / "home" / "Juegos"
    gamecovers.write_state(str(root), {"nes:alfa": {"box": True, "v": 1}})
    box = gamecovers.files_of(str(root), "nes:alfa")["box"]
    os.makedirs(os.path.dirname(box), exist_ok=True)
    open(box, "wb").write(b"png")
    listing(kodi, "?page=games")  # the page notes its rows (games-rows.json)
    version = kodi.properties["kodyfin.v"]
    kodi.game_on = True  # a game plays, and Kodi does not say which: nothing is deleted meanwhile
    assert not kodi.module.delete_game("nes:alfa") and os.path.exists(listed[0]["path"])
    kodi.game_on = False
    kodi.answer = 0  # Cancelar
    assert not kodi.module.delete_game("nes:alfa") and os.path.exists(listed[0]["path"])
    kodi.answer = 1  # Eliminar
    assert kodi.module.delete_game("nes:alfa")
    assert "Se borrará de la tele." in kodi.asked[-1][1] and "«Alfa»" in kodi.asked[-1][1]
    assert not os.path.exists(listed[0]["path"]) and os.path.exists(listed[1]["path"])
    assert not os.path.exists(box) and "nes:alfa" not in gamecovers.read_state(str(root))
    index = json.loads(kodi.profile("games.json").read_text(encoding="utf-8"))
    assert [game["key"] for game in index["games"]] == ["nes:beta", "nes:gamma"]
    built = " ".join(kodi.builtins)
    assert "SetProperty(kodyfin.games.d.s0," in built and "kodyfin.games.fold.s0" not in built  # NES keeps two
    assert any("kodyfin.games.dv" in command and version in command for command in kodi.builtins)
    assert any(command.startswith("Notification(") and "eliminado" in command for command in kodi.builtins)
    # The last two: NES folds away on this version of the page
    for key in ("nes:beta", "nes:gamma"):
        kodi.module.delete_game(key)
    assert any("kodyfin.games.fold.s0" in command and version in command for command in kodi.builtins)


# ----- kept: Juegos and its rows list again from fastpage while what they are made of stands ------------------

def test_kept_juegos_and_its_rows_list_from_fastpage_until_a_game_goes(kodi):
    listed = library(kodi)
    fast = sys.modules["resources.lib.fastpage"]
    base = "plugin://plugin.video.kodyfin/"
    first = listing(kodi, "?page=games&t=1")
    version = kodi.properties["kodyfin.v"]
    row = "?page=games&sort={}&v={}&row=system&n=0&d=".format(games.SORTS[0], version)
    made_row = listing(kodi, row)
    assert sorted(made_row) == ["Alfa", "Beta", "Gamma"]
    marks(kodi, "games-rows.json", {})  # what another page's listing noted since
    kodi.listed.clear()
    kodi.builtins.clear()
    assert fast.serve([base, "1", "?page=games&t=2"])  # without gamespage
    assert titles(kodi) == first
    assert kodi.properties["kodyfin.path"] == base + "?page=games&t=2"
    assert marks(kodi, "games-rows.json")["v"] == version  # the rows on show, for deleting in place
    assert gamespage_scan(kodi)
    kodi.listed.clear()
    assert fast.serve([base, "1", row + "1"]) and titles(kodi) == made_row
    # A game deleted (the index rewritten): the row is made anew
    index = kodi.profile("games.json")
    data = json.loads(index.read_text(encoding="utf-8"))
    data["games"] = [game for game in data["games"] if game["key"] != listed[0]["key"]]
    index.write_text(json.dumps(data), encoding="utf-8")
    kodi.listed.clear()
    assert not fast.serve([base, "1", row + "2"])
    assert "Alfa" not in listing(kodi, row + "2")


def gamespage_scan(kodi):
    return kodi.module.SCAN in kodi.builtins
