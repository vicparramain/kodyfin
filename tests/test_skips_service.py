"""The credits read from the dialogue, service.kodyfin's side (resources/lib/skips.py), run with
stand-ins for Kodi and the server, its threads run at once: what plays is asked for its subtitles
45 s in when nothing marks its credits for sure, and the end panel and the card follow its last
line. The invented film's dialogue ends at 5560 s of 6000."""

import importlib.util
import sys
import threading
import types
from pathlib import Path

import pytest

from kodyfin import segments, skipping
from kodyfin.segments import Mark

ROOT = Path(__file__).resolve().parent.parent
LIB = ROOT / "addons" / "service.kodyfin" / "resources" / "lib"
LENGTH = 6000.0


def srt():
    def clock(seconds):
        whole = int(seconds)
        return "{:02d}:{:02d}:{:02d},{:03d}".format(whole // 3600, whole // 60 % 60, whole % 60,
                                                    int(round((seconds - whole) * 1000)))
    lines = [(10 * n + 57.5, 10 * n + 60.0, "Línea {}.".format(n)) for n in range(1, 551)]  # until 5560 s
    lines += [(5800.0, 5803.0, "Subtítulos: Ana Ruiz")]
    return "\n".join("{}\n{} --> {}\n{}\n".format(n + 1, clock(start), clock(end), text)
                     for n, (start, end, text) in enumerate(lines)).encode("utf-8")


def item(item_id="film", kind="Movie", text=True):
    streams = [{"Type": "Subtitle", "Index": 3, "Language": "spa", "Codec": "subrip", "IsTextSubtitleStream": True}]
    return {"Id": item_id, "Type": kind, "Name": "La orilla", "RunTimeTicks": int(LENGTH * 10000000),
            "SeriesId": "series" if kind == "Episode" else None,
            "MediaSources": [{"Id": item_id, "MediaStreams": streams if text else []}]}


class Server(object):
    def __init__(self):
        self.asked = []

    def subtitle(self, item_id, source_id, index, fmt="srt", timeout=None):
        self.asked.append((item_id, source_id, index, timeout))
        return srt()


class Kodi(object):
    def __init__(self):
        self.home = {}
        self.conditions = {}
        self.logged = []
        self.position = 0.0


@pytest.fixture
def kodi(monkeypatch, tmp_path):
    fake = Kodi()
    fake.server = Server()
    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
    xbmc.ISO_639_1, xbmc.ISO_639_2 = 0, 1
    xbmc.log = lambda message, level=1: fake.logged.append(message)
    xbmc.getCondVisibility = lambda condition: fake.conditions.get(condition, False)
    xbmc.getLanguage = lambda form=0: "es" if form == 0 else "spa"
    xbmc.executebuiltin = lambda command: None
    xbmcgui = types.ModuleType("xbmcgui")

    class Window(object):
        def __init__(self, window_id):
            pass

        def getProperty(self, key):
            return fake.home.get(key, "")

        def setProperty(self, key, value):
            fake.home[key] = value

        def clearProperty(self, key):
            fake.home.pop(key, None)
    xbmcgui.Window = Window
    xbmcaddon = types.ModuleType("xbmcaddon")

    class Addon(object):
        def __init__(self, addon_id=None):
            pass

        def getSetting(self, key):
            return ""

        def getLocalizedString(self, string_id):
            return "#{}".format(string_id)
    xbmcaddon.Addon = Addon
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / path.replace("special://", "").rstrip("/"))
    resources = types.ModuleType("resources")
    lib = types.ModuleType("resources.lib")
    aipass = types.ModuleType("resources.lib.aipass")
    aipass.settings = lambda: ("", "", True)
    for name, module in (("xbmc", xbmc), ("xbmcgui", xbmcgui), ("xbmcaddon", xbmcaddon), ("xbmcvfs", xbmcvfs),
                         ("resources", resources), ("resources.lib", lib), ("resources.lib.aipass", aipass)):
        monkeypatch.setitem(sys.modules, name, module)
    for name in ("recaps", "skips"):
        spec = importlib.util.spec_from_file_location("resources.lib." + name, LIB / (name + ".py"))
        module = importlib.util.module_from_spec(spec)
        monkeypatch.setitem(sys.modules, "resources.lib." + name, module)
        spec.loader.exec_module(module)
        setattr(lib, name, module)
    module = sys.modules["resources.lib.skips"]

    class AtOnce(object):
        """A thread that runs as it starts."""

        def __init__(self, target=None, args=(), name=None, daemon=None):
            self.target, self.args = target, args

        def start(self):
            self.target(*self.args)
    module.threading = types.SimpleNamespace(Thread=AtOnce, Timer=threading.Timer, Lock=threading.Lock)

    class Player(object):
        def getTime(self):
            return fake.position

        def getTotalTime(self):
            return LENGTH

    fake.module = module
    fake.player = Player()
    fake.skips = module.Skips(lambda: fake.server, lambda item_id, credits: None)
    return fake


def play(kodi, found, at=10.0):
    """The file starts and the look-up has answered: what the Session publishes at `at`."""
    kodi.skips.begin(found.item_id, kodi.player, found.item_id)
    kodi.skips.found = found
    kodi.position = at
    kodi.skips.tick(kodi.player, found.item_id, False, False)
    return kodi.skips.session


def tick(kodi, at):
    kodi.position = at
    kodi.skips.tick(kodi.player, kodi.skips.item_id, False, False)
    return kodi.skips.session.properties()


def test_a_film_without_a_sure_mark_reads_its_dialogue_45_s_in(kodi):
    film = item()
    session = play(kodi, kodi.module.Found(film, segments.plan([], LENGTH), None, None, None))
    assert session.properties()["end.from"] == "5580"  # 7 % of the length before the end, until it is read
    tick(kodi, 40.0)
    assert kodi.server.asked == []
    values = tick(kodi, 56.0)
    assert kodi.server.asked == [("film", "film", 3, 300)]  # the playing source, with the long timeout
    values = tick(kodi, 56.5)
    assert values["end.from"] == "5565"  # 5 s after the last line; the subtitles' credit left out
    assert any("lines of dialogue, the credits from 5565 s" in line for line in kodi.logged)
    tick(kodi, 200.0)
    assert len(kodi.server.asked) == 1  # once a playback


def test_a_sure_mark_the_files_chapters_or_no_text_track_read_nothing(kodi):
    sure = segments.plan([Mark("credits", 5600, 6000, True, "chapters")], LENGTH)
    play(kodi, kodi.module.Found(item(), sure, None, None, None))
    tick(kodi, 100.0)
    assert kodi.server.asked == []
    named = segments.plan([Mark("credits", 5600, 6000, False, "chapters")], LENGTH)
    play(kodi, kodi.module.Found(item(), named, None, None, None))
    assert tick(kodi, 100.0)["end.from"] == "5600"
    assert kodi.server.asked == []
    play(kodi, kodi.module.Found(item(text=False), segments.plan([], LENGTH), None, None, None))
    tick(kodi, 100.0)
    assert kodi.server.asked == []


def test_paused_it_waits(kodi):
    play(kodi, kodi.module.Found(item(), segments.plan([], LENGTH), None, None, None))
    kodi.conditions["Player.Paused"] = True
    tick(kodi, 100.0)
    assert kodi.server.asked == []
    kodi.conditions["Player.Paused"] = False
    tick(kodi, 100.5)
    assert len(kodi.server.asked) == 1


def test_an_episode_without_any_mark_reads_it_for_the_card(kodi):
    episode = item("ep", "Episode")
    following = skipping.Next("ep2", 0, "El faro", "T1 · E2", "img://ep2", 1, False)
    found = kodi.module.Found(episode, segments.plan([], LENGTH), following, {"Id": "ep2"}, {"Id": "series"})
    session = play(kodi, found)
    assert session.properties()["next.from"] == "5980"  # the last 20 s, until it is read
    tick(kodi, 60.0)
    values = tick(kodi, 60.5)
    assert values["next.from"] == "5565" and values["end.from"] == ""
    # With a probable mark the card goes by it: nothing to read
    probable = segments.plan([Mark("credits", 5600, 6000, False, "theintrodb")], LENGTH)
    play(kodi, kodi.module.Found(item("ep3", "Episode"), probable, following, {"Id": "ep2"}, {"Id": "series"}))
    tick(kodi, 100.0)
    assert [asked[0] for asked in kodi.server.asked] == ["ep"]


def test_an_answer_for_another_item_is_dropped(kodi):
    play(kodi, kodi.module.Found(item(), segments.plan([], LENGTH), None, None, None))
    kodi.skips.heard = ("other", [(100.0, 102.0)])
    values = tick(kodi, 20.0)
    assert kodi.skips.session.lines is None and values["end.from"] == "5580"
