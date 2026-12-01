"""The services' marks, service.kodyfin's side (resources/lib/marksservice.py), run with stand-ins for Kodi and
TMDb: a mark is made once a logo is in the plugin's catalogue, only while Kodi is idle and awake, never in the
first minutes, giving way to a key, and a logo it cannot read is left to w45. The logos are invented."""

import importlib.util
import io
import sys
import types
from pathlib import Path

import pytest
from PIL import Image

from kodyfin import marks, providers

ROOT = Path(__file__).resolve().parent.parent
MODULE = ROOT / "addons" / "service.kodyfin" / "resources" / "lib" / "marksservice.py"


def logo_png(colour=(229, 9, 20, 255)):
    out = io.BytesIO()
    Image.new("RGBA", (92, 92), colour).save(out, "PNG")
    return out.getvalue()


class Clock(object):
    def __init__(self):
        self.wall, self.mono = 1_800_000_000.0, 1000.0

    def time(self):
        return self.wall

    def monotonic(self):
        return self.mono

    def pass_(self, seconds):
        self.wall += seconds
        self.mono += seconds


class Kodi(object):
    def __init__(self):
        self.idle, self.playing, self.logged, self.fetched = 0, False, [], []


@pytest.fixture
def kodi(monkeypatch, tmp_path):
    fake = Kodi()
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
    xbmc.Player, xbmc.Monitor = Player, Monitor
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / path.replace("special://", "").replace(":", ""))
    for name, module in (("xbmc", xbmc), ("xbmcvfs", xbmcvfs)):
        monkeypatch.setitem(sys.modules, name, module)
    spec = importlib.util.spec_from_file_location("marksservice_under_test", MODULE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    fake.clock = Clock()
    module.time = fake.clock
    fake.pictures = {}

    def fetch(path, timeout=None):
        fake.fetched.append(path)
        return fake.pictures[path]
    monkeypatch.setattr(marks, "fetch", fetch)
    fake.profile = tmp_path / "profile" / "addon_data" / "plugin.video.kodyfin"
    fake.monitor = Monitor()
    fake.service = module.Marks(quiet_for=120, busy=10, gap=0)
    fake.module = module
    return fake


def catalogue(kodi, logos):
    """The plugin's watch.json with TMDb's logos of the providers ({provider id: path})."""
    providers.merge(str(kodi.profile / providers.FILENAME), logos=logos)


def netflix_and_disney():
    netflix = providers.service("netflix").providers[0]
    disney = providers.service("disney").providers[0]
    return netflix, disney


def test_marks_are_made_once_while_kodi_is_idle_after_its_start(kodi):
    netflix, disney = netflix_and_disney()
    catalogue(kodi, {netflix: "/netflixlogo.png", disney: "/disneylogo.png"})
    kodi.pictures = {"/netflixlogo.png": logo_png(), "/disneylogo.png": logo_png((12, 30, 90, 255))}
    kodi.idle = 600
    # Not in its first minutes: Kodi's own start and Inicio's load come first
    assert kodi.service.look(kodi.monitor) is True and kodi.fetched == []
    kodi.clock.pass_(kodi.module.START)
    # Not while a key was pressed a moment ago, nor while something plays
    kodi.idle = 5
    kodi.service.look(kodi.monitor)
    kodi.idle, kodi.playing = 600, True
    kodi.service.look(kodi.monitor)
    assert kodi.fetched == []
    kodi.playing = False
    assert kodi.service.look(kodi.monitor) is False
    assert sorted(kodi.fetched) == ["/disneylogo.png", "/netflixlogo.png"]
    folder = kodi.profile / marks.FOLDER
    assert Image.open(folder / "netflixlogo.png").size == (64, 64)
    # Made once: the next look asks for nothing
    kodi.service.look(kodi.monitor)
    assert len(kodi.fetched) == 2
    assert providers.mark_url("/netflixlogo.png", str(folder)) == str(folder / "netflixlogo.png")


def test_a_key_during_the_making_gives_way_and_the_next_look_goes_on(kodi):
    netflix, _ = netflix_and_disney()
    catalogue(kodi, {netflix: "/netflixlogo.png"})
    kodi.pictures = {"/netflixlogo.png": logo_png()}
    kodi.clock.pass_(kodi.module.START)
    kodi.idle = 600
    steps = []

    def busy_on_second_step():
        steps.append(1)
        return 600 if len(steps) < 2 else 1
    sys.modules["xbmc"].getGlobalIdleTime = busy_on_second_step
    assert kodi.service.look(kodi.monitor) is True  # gave way: marks are left
    assert not (kodi.profile / marks.FOLDER / "netflixlogo.png").exists()
    sys.modules["xbmc"].getGlobalIdleTime = lambda: 600
    assert kodi.service.look(kodi.monitor) is False
    assert (kodi.profile / marks.FOLDER / "netflixlogo.png").exists()


def test_asleep_it_asks_nothing_and_a_logo_it_cannot_read_stays_w45(kodi):
    netflix, disney = netflix_and_disney()
    catalogue(kodi, {netflix: "/netflixlogo.png", disney: "/disneylogo.png"})
    kodi.pictures = {"/netflixlogo.png": b"\xff\xd8\xff a JPEG under a .png", "/disneylogo.png": logo_png()}
    kodi.clock.pass_(kodi.module.START)
    kodi.idle = 600
    kodi.service.on_notification("xbmc", "System.OnSleep", "")
    kodi.service.look(kodi.monitor)
    assert kodi.fetched == []
    kodi.service.on_notification("xbmc", "System.OnWake", "")
    kodi.service.look(kodi.monitor)
    assert kodi.fetched == []  # START again after a wake
    kodi.clock.pass_(kodi.module.START)
    assert kodi.service.look(kodi.monitor) is False
    assert sorted(kodi.fetched) == ["/disneylogo.png", "/netflixlogo.png"]
    assert not (kodi.profile / marks.FOLDER / "netflixlogo.png").exists()
    assert any("cannot read" in line for line in kodi.logged)
    # Not fetched again this run
    kodi.service.look(kodi.monitor)
    assert sorted(kodi.fetched) == ["/disneylogo.png", "/netflixlogo.png"]


def test_without_the_catalogue_it_waits_for_the_plugin(kodi):
    kodi.clock.pass_(kodi.module.START)
    kodi.idle = 600
    assert kodi.service.wanted() is None
    assert kodi.service.look(kodi.monitor) is False and kodi.fetched == []
