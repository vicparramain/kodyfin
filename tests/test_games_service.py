"""Juegos' intake, service.kodyfin's side (resources/lib/gamesservice.py), run on fake folders with stand-ins
for Kodi: a pass sorts only what held still, at once when Juegos or the TV's page asks, never while a game or a
video plays, a background one only once Kodi is idle; the index is made and Juegos refreshes when on show; each
toast says its news once. Every file name is invented."""

import importlib.util
import json
import os
import re
import sys
import time as real_time
import types
from pathlib import Path

import kodicalls
import pytest

from kodyfin import games

ROOT = Path(__file__).resolve().parent.parent
SERVICE = ROOT / "addons" / "service.kodyfin"
MODULE = SERVICE / "resources" / "lib" / "gamesservice.py"


def po(language):
    text = (SERVICE / "resources" / "language" / language / "strings.po").read_text(encoding="utf-8")
    return {int(number): (msgstr or msgid) for number, msgid, msgstr in
            re.findall(r'msgctxt "#(\d+)"\nmsgid "(.*)"\nmsgstr "(.*)"', text.replace("\r\n", "\n"))}


class Clock(object):
    def __init__(self):
        self.wall, self.mono = real_time.time(), 1000.0

    def time(self):
        return self.wall

    def monotonic(self):
        return self.mono

    def pass_(self, seconds):
        self.wall += seconds
        self.mono += seconds


class Kodi(object):
    def __init__(self):
        self.home, self.builtins, self.logged = {}, [], []
        self.idle, self.playing, self.folder_path, self.videos = 0, False, "", False


@pytest.fixture
def kodi(monkeypatch, tmp_path):
    fake = Kodi()
    spanish = po("resource.language.es_es")
    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
    xbmc.log = lambda message, level=1: fake.logged.append(message)
    xbmc.getGlobalIdleTime = lambda: fake.idle

    class Player(object):
        def isPlaying(self):
            return fake.playing

    class Monitor(object):
        def waitForAbort(self, seconds=None):
            return False

        def abortRequested(self):
            return False
    xbmc.Player, xbmc.Monitor = Player, Monitor
    kodicalls.install(xbmc, fake.home, lambda condition: fake.videos if condition == "Window.IsActive(videos)" else False,
                      labels={}, builtin=fake.builtins.append)
    real_label = xbmc.getInfoLabel
    xbmc.getInfoLabel = lambda label: fake.folder_path if label == "Container.FolderPath" else real_label(label)
    xbmcaddon = types.ModuleType("xbmcaddon")

    class Addon(object):
        def __init__(self, addon_id=None):
            pass

        def getLocalizedString(self, string_id):
            return spanish.get(string_id, "")
    xbmcaddon.Addon = Addon
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / path.replace("special://", "").replace(":", ""))
    resources, lib = types.ModuleType("resources"), types.ModuleType("resources.lib")
    for name, module in (("xbmc", xbmc), ("xbmcaddon", xbmcaddon), ("xbmcvfs", xbmcvfs),
                         ("resources", resources), ("resources.lib", lib)):
        monkeypatch.setitem(sys.modules, name, module)
    kodicalls.load_nolock(monkeypatch, "service.kodyfin", lib)
    monkeypatch.setattr(games, "android", lambda: False)
    spec = importlib.util.spec_from_file_location("gamesservice_under_test", MODULE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    fake.clock = Clock()
    module.time = fake.clock
    fake.module = module
    fake.monitor = Monitor()
    fake.root = tmp_path / "home" / "Juegos"
    fake.index = tmp_path / "profile" / "addon_data" / "service.kodyfin" / "games.json"
    fake.service = module.Games(quiet_for=120, busy=10, gap=0)
    for core in games.CORES:  # every core in, but where a test takes one away
        (tmp_path / "home" / "addons" / core).mkdir(parents=True)
    fake.addons = tmp_path / "home" / "addons"
    return fake


def write(path, data=b"x", age=600):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    when = real_time.time() - age
    os.utime(path, (when, when))
    return path


def step(kodi, after=1):
    """One turn of the intake's thread, after seconds."""
    kodi.clock.pass_(after)
    kodi.service.show_toast()
    if kodi.service.due():
        kodi.service.work(kodi.monitor)


def toasts(kodi):
    return [command for command in kodi.builtins if command.startswith("Notification(")]


def test_juegos_asking_sorts_what_held_still_and_says_it_once(kodi):
    write(kodi.root / "Plumber Quest (Europe).sfc")
    write(kodi.root / "Tiny Tank (World).gb")
    write(kodi.root / "notes.txt")
    kodi.folder_path, kodi.videos = "plugin://plugin.video.kodyfin/?page=games", True
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    step(kodi)
    assert not (kodi.root / "Super Nintendo").exists()  # the first look only notes sizes and times
    step(kodi, games.STABLE + 3)  # the pass that left them waiting looks again
    assert (kodi.root / "Super Nintendo" / "Plumber Quest (Europe).sfc").is_file()
    assert (kodi.root / "Game Boy" / "Tiny Tank (World).gb").is_file()
    assert (kodi.root / "notes.txt").is_file()
    index = json.loads(kodi.index.read_text(encoding="utf-8"))
    assert [game["title"] for game in index["games"]] == ["Plumber Quest", "Tiny Tank"]
    assert "Container.Refresh" in kodi.builtins
    shown = toasts(kodi)
    assert shown == ['Notification("Juegos","2 juegos nuevos en Juegos · Super Nintendo, Game Boy",6000)']
    for _ in range(8):
        step(kodi, 1)
    assert toasts(kodi)[1:] == ['Notification("Juegos","1 archivo sin reconocer: sigue en Juegos",6000)']
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    for _ in range(10):
        step(kodi, 1)
    assert len(toasts(kodi)) == 2  # nothing new: nothing said again


def test_nothing_moves_while_a_game_or_a_video_plays(kodi):
    write(kodi.root / "Plumber Quest (Europe).sfc")
    kodi.playing = True
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    for _ in range(3):
        step(kodi, games.STABLE + 3)
    assert not (kodi.root / "Super Nintendo").exists() and not kodi.index.exists()
    kodi.playing = False
    step(kodi, 1)
    step(kodi, games.STABLE + 3)
    assert (kodi.root / "Super Nintendo" / "Plumber Quest (Europe).sfc").is_file()


def test_a_background_pass_waits_for_an_idle_kodi(kodi):
    write(kodi.root / "Plumber Quest (Europe).sfc")
    kodi.idle = 5
    step(kodi, kodi.module.START + 1)
    assert not kodi.index.exists()
    kodi.idle = 200
    step(kodi, 1)
    assert kodi.index.exists()  # the pass at start made the index
    step(kodi, games.STABLE + 3)
    assert (kodi.root / "Super Nintendo" / "Plumber Quest (Europe).sfc").is_file()
    assert "Container.Refresh" not in kodi.builtins  # Juegos is not on show


def test_a_file_the_tv_s_page_finished_moves_at_once(kodi):
    part = write(kodi.root / "Hero (Europe).gba.part", age=1)
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    step(kodi)
    assert not (kodi.root / "Game Boy Advance").exists()
    part.rename(kodi.root / "Hero (Europe).gba")  # complete: the page renames it
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    step(kodi)
    assert (kodi.root / "Game Boy Advance" / "Hero (Europe).gba").is_file()
    write(kodi.root / "Other (Europe).gba", age=1)
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", json.dumps({"file": "Other (Europe).gba"}))
    step(kodi)
    assert (kodi.root / "Game Boy Advance" / "Other (Europe).gba").is_file()


def test_games_this_tv_cannot_play_are_kept_in_their_folder_and_said_plainly(kodi):
    write(kodi.root / "Handheld Hero (Europe).cso")
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    step(kodi)
    step(kodi, games.STABLE + 3)
    assert (kodi.root / "PSP" / "Handheld Hero (Europe).cso").is_file()
    index = json.loads(kodi.index.read_text(encoding="utf-8"))
    assert index["games"] == [] and index["hidden"] == {"psp": 1}
    said = toasts(kodi)
    assert said == ['Notification("Juegos","Juegos de PSP guardados en su carpeta: esta tele no puede jugarlos",6000)']
    assert "No disponible" not in said[0]


def test_a_missing_core_is_installed_while_juegos_is_on_show_after_a_toast(kodi):
    (kodi.addons / "game.libretro.gambatte").rmdir()
    write(kodi.root / "Game Boy" / "Tiny Tank (World).gb")
    asked = []

    def booleans(condition):
        if condition == "Window.IsActive(videos)":
            return True
        if condition == "System.HasAddon(game.libretro.gambatte)":
            return any(command.startswith("SendClick(10100,11)") for command in kodi.builtins)
        if condition == "Window.IsActive(yesnodialog)":
            asked.append(condition)
            return "InstallAddon(game.libretro.gambatte)" in kodi.builtins
        return False
    kodicalls.install(sys.modules["xbmc"], kodi.home, booleans, builtin=kodi.builtins.append)
    real_label = sys.modules["xbmc"].getInfoLabel
    sys.modules["xbmc"].getInfoLabel = lambda label: ("plugin://plugin.video.kodyfin/?page=games"
                                                       if label == "Container.FolderPath" else real_label(label))
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    step(kodi)
    toast = 'Notification("Juegos","Instalando el emulador de Game Boy…",6000)'
    assert kodi.builtins.index(toast) < kodi.builtins.index("InstallAddon(game.libretro.gambatte)") <         kodi.builtins.index("SendClick(10100,11)")
    assert kodi.builtins[-1] == "Container.Refresh"  # Juegos shows the game once its core is in


def test_two_versions_of_one_game_are_one_new_game(kodi):
    write(kodi.root / "Test Suite, The (USA).nes")
    write(kodi.root / "Test Suite, The (Europe) (En,Fr,De,Es,It).nes")
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    step(kodi)
    step(kodi, games.STABLE + 3)
    assert (kodi.root / "NES" / "Test Suite, The (USA).nes").is_file()
    assert toasts(kodi) == ['Notification("Juegos","Nuevo juego: The Test Suite · NES",6000)']


def test_a_game_that_took_kodi_down_plays_on_the_interpreter_from_then_on(kodi):
    profile = kodi.index.parent
    profile.mkdir(parents=True, exist_ok=True)
    rom = str(kodi.root / "Nintendo 64" / "Invented Kart (Europe).z64")
    (profile / games.START_MARK).write_text(json.dumps({"path": rom, "title": "Invented Kart",
                                                        "core": "game.libretro.mupen64plus-nx", "at": 1}),
                                            encoding="utf-8")
    kodi.service.after_crash()  # as the service starts again after Kodi went down
    assert not (profile / games.START_MARK).exists()
    unsafe = json.loads((profile / games.UNSAFE).read_text(encoding="utf-8"))
    assert unsafe == {rom: "Invented Kart"}
    assert toasts(kodi) == ['Notification("Juegos","Invented Kart cerró Kodyfin: la próxima vez arrancará en modo '
                            'seguro",6000)']
    assert games.core_options("game.libretro.mupen64plus-nx", rom, unsafe) == {"mupen64plus-cpucore": "cached_interpreter"}
    kodi.service.after_crash()  # nothing more to say
    assert len(toasts(kodi)) == 1


def test_a_recompiler_start_s_note_goes_once_its_game_ends(kodi):
    profile = kodi.index.parent
    profile.mkdir(parents=True, exist_ok=True)
    mark = profile / games.START_MARK
    mark.write_text("{}", encoding="utf-8")
    old = real_time.time() - 60
    os.utime(mark, (old, old))
    kodi.playing = True
    kodi.service.watch_start()
    assert mark.exists()  # the game still plays: Kodi may yet go down with it
    kodi.playing = False
    kodi.service.watch_start()
    assert not mark.exists()


def test_the_rail_shows_juegos_while_it_has_something_to_list(kodi):
    import shutil
    for game in games.STANDALONE:  # no game that is a core of its own
        shutil.rmtree(kodi.addons / game.core, ignore_errors=True)
    kodi.service.make_index(str(kodi.root), force=True)
    assert "Skin.Reset(kodyfin.games)" in kodi.builtins and "Skin.SetBool(kodyfin.games)" not in kodi.builtins
    write(kodi.root / "NES" / "Nova (Europe).nes")
    kodi.service.make_index(str(kodi.root), force=True)
    assert kodi.builtins.count("Skin.SetBool(kodyfin.games)") == 1
    kodi.service.make_index(str(kodi.root), force=True)
    assert kodi.builtins.count("Skin.SetBool(kodyfin.games)") == 1  # said once


def covers_web(kodi, monkeypatch, refuse=False):
    """GitHub with one picture of one invented game, as the service's covers ask it."""
    from kodyfin import pngscale
    top = json.dumps({"tree": [{"path": "Named_Boxarts", "type": "tree", "sha": "b1"}]}).encode()
    listing = json.dumps({"tree": [{"path": "Plumber Quest (Europe).png", "type": "blob"}]}).encode()
    box = pngscale.write(600, 420, 3, [bytes(1800)] * 420)
    asked = []

    def get(url):
        asked.append(url)
        if refuse:
            return 403, {"x-ratelimit-reset": str(int(kodi.clock.time()) + 3600)}, b""
        if url.endswith("/git/trees/HEAD"):
            return 200, {}, top
        if url.endswith("/git/trees/b1"):
            return 200, {}, listing
        if "Named_Boxarts/Plumber%20Quest" in url:
            return 200, {}, box
        return 404, {}, b""
    monkeypatch.setattr(kodi.module, "web_get", get)
    return asked


def covers_step(kodi, after=1):
    kodi.clock.pass_(after)
    if kodi.service.covers_due():
        kodi.service.covers(kodi.monitor)


def test_pictures_only_when_idle_and_once(kodi, monkeypatch):
    from kodyfin import gamecovers
    for core in gamecovers.STANDALONE_REPOS:  # only the one game here
        (kodi.addons / core).rmdir()
    write(kodi.root / "Super Nintendo" / "Plumber Quest (Europe).sfc")
    kodi.service.make_index(str(kodi.root))
    asked = covers_web(kodi, monkeypatch)
    kodi.idle = 30
    covers_step(kodi)
    assert not asked  # someone pressed a key half a minute ago
    kodi.idle, kodi.playing = 200, True
    covers_step(kodi)
    assert not asked  # nothing while a video or a game plays
    kodi.playing = False
    covers_step(kodi)
    state = gamecovers.read_state(str(kodi.root))
    entry = state["snes:plumberquest"]
    assert entry["box"] and entry["name"] == "Plumber Quest (Europe)"
    assert os.path.isfile(gamecovers.files_of(str(kodi.root), "snes:plumberquest")["box"])
    count = len(asked)
    kodi.folder_path, kodi.videos = "plugin://plugin.video.kodyfin/?page=games", True
    covers_step(kodi)
    assert len(asked) == count  # nothing more to ask
    assert "Container.Refresh" in kodi.builtins  # the batch is in, Juegos on show and idle: it lists again


def test_github_refusing_waits(kodi, monkeypatch):
    write(kodi.root / "Super Nintendo" / "Plumber Quest (Europe).sfc")
    kodi.service.make_index(str(kodi.root))
    asked = covers_web(kodi, monkeypatch, refuse=True)
    kodi.idle = 200
    covers_step(kodi)
    assert len(asked) == 1
    covers_step(kodi, 600)
    assert len(asked) == 1  # until its limit lifts


def test_a_game_ending_lists_juegos_again(kodi):
    kodi.folder_path, kodi.videos = "plugin://plugin.video.kodyfin/?page=games", True
    kodi.service.watch_game(True)
    kodi.service.watch_game(False)
    assert "Container.Refresh" not in kodi.builtins
    kodi.clock.pass_(2)
    kodi.service.watch_game(False)
    assert "Container.Refresh" in kodi.builtins


def test_the_pad_goes_to_home(kodi, monkeypatch):
    from kodyfin import pads
    monkeypatch.setattr(pads, "read", lambda: (["DualSense Wireless Controller"], True))
    kodi.service.watch_pad(True)
    assert kodi.home.get("kodyfin.pad") == "DualSense Wireless Controller" and kodi.home.get("kodyfin.pad.known") == "1"
    monkeypatch.setattr(pads, "read", lambda: ([], False))
    kodi.service.watch_pad(True)
    assert kodi.home.get("kodyfin.pad") == "DualSense Wireless Controller"  # not yet: once every PAD_EVERY s
    kodi.clock.pass_(kodi.module.PAD_EVERY + 1)
    kodi.service.watch_pad(True)
    assert not kodi.home.get("kodyfin.pad") and not kodi.home.get("kodyfin.pad.known")


def test_a_playstation_pads_map_gets_its_consoles_and_mando_its_legend(kodi):
    from test_padmaps import KODI_MAP, REMOTE_MAP
    folder = kodi.module.xbmcvfs.translatePath(kodi.module.BUTTON_MAPS)
    pad = write(Path(folder) / "DualSense_Wireless_Controller_v054C_p0CE6_13b_8a.xml", KODI_MAP.encode("utf-8"), 60)
    remote = write(Path(folder) / "virtual-remote_v18D1_p0100_13b.xml", REMOTE_MAP.encode("utf-8"), 60)
    kodi.service.watch_pad(True)
    assert kodi.home.get("kodyfin.pad.ready") == "DualSense"
    assert "game.controller.snes" in pad.read_text(encoding="utf-8")
    assert remote.read_text(encoding="utf-8") == REMOTE_MAP
    assert any(line.endswith("pad map: " + pad.name) for line in kodi.logged)


def test_a_renamed_game_finds_its_name_and_then_its_pictures(kodi, monkeypatch):
    """The household's own name for a dump: its CRC finds the database's name while Kodi is idle and nothing
    plays, the index is made again with it, and its pictures are looked for by that name."""
    import gzip
    import zlib
    from kodyfin import gamecovers, gamedats, pngscale
    for core in gamecovers.STANDALONE_REPOS:  # only the one game here
        (kodi.addons / core).rmdir()
    dump = b"an invented dump of an invented game"
    write(kodi.root / "Game Boy Advance" / "Mi fontanero.gba", dump)
    kodi.service.make_index(str(kodi.root))
    text = ('game (\n\tname "Plumber Quest (Europe)"\n\trom ( name "Plumber Quest (Europe).gba" size 36 crc {:08X} '
            'md5 00 )\n)\n').format(zlib.crc32(dump))
    top = json.dumps({"tree": [{"path": "Named_Boxarts", "type": "tree", "sha": "b1"}]}).encode()
    listing = json.dumps({"tree": [{"path": "Plumber Quest (Europe).png", "type": "blob"}]}).encode()
    box = pngscale.write(600, 420, 3, [bytes(1800)] * 420)
    asked = []

    def get(url, headers=None):
        asked.append(url)
        if url == gamedats.url_of(gamedats.NO_INTRO, "Nintendo - Game Boy Advance"):
            return 200, {"content-encoding": "gzip"}, gzip.compress(text.encode())
        if url.endswith("/git/trees/HEAD"):
            return 200, {}, top
        if url.endswith("/git/trees/b1"):
            return 200, {}, listing
        if "Named_Boxarts/Plumber%20Quest%20%28Europe%29" in url or "Named_Boxarts/Plumber%20Quest%20(Europe)" in url:
            return 200, {}, box
        return 404, {}, b""
    monkeypatch.setattr(kodi.module, "web_get", get)

    def turn():
        kodi.clock.pass_(1)
        if kodi.service.names_due():
            kodi.service.identify(kodi.monitor)
        elif kodi.service.covers_due():
            kodi.service.covers(kodi.monitor)

    kodi.idle = 30
    turn()
    assert not asked and not kodi.service.names_due()  # a key half a minute ago
    kodi.idle, kodi.playing = 200, True
    turn()
    assert not asked  # nothing while a video or a game plays
    kodi.playing = False
    for _ in range(8):
        turn()
    game = kodi.service.index["games"][0]
    assert game["title"] == "Plumber Quest" and game["key"] == "gba:plumberquest" and game["aka"] == ["gba:mifontanero"]
    assert json.loads(kodi.index.read_text(encoding="utf-8"))["games"][0]["name"] == "Plumber Quest (Europe)"
    entry = gamecovers.read_state(str(kodi.root))["gba:plumberquest"]
    assert entry["box"] and entry["name"] == "Plumber Quest (Europe)"
    assert asked[0] == gamedats.url_of(gamedats.NO_INTRO, "Nintendo - Game Boy Advance")
    assert not any("fontanero" in url.lower() for url in asked)  # the household's file name never leaves
    count = len(asked)
    for _ in range(3):
        turn()
    assert len(asked) == count and not kodi.service.names_due()
