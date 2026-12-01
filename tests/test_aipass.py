"""The AI's daily pass, service.kodyfin's side (resources/lib/aipass.py), run with stand-ins for Kodi:
a new day's record keeps the last good themed rows, a failed request keeps them, the switch off or no
key folds them away, and the log names counts, never a title or a theme's name."""

import datetime
import importlib.util
import json
import sys
import types
from pathlib import Path

import kodicalls
import pytest

from kodyfin import ai, themes

ROOT = Path(__file__).resolve().parent.parent
AIPASS = ROOT / "addons" / "service.kodyfin" / "resources" / "lib" / "aipass.py"
KEY = "AQ.made-up-key-for-the-tests-only-not-a-real-one-xx"
COMEDIES = ["h{}".format(n) for n in range(1, 13)]


class Kodi(object):
    """What the pass reads and writes of Kodi: the plugin's settings, Home's properties, the log."""

    def __init__(self, folder):
        self.folder = folder
        self.settings = {"gemini_key": KEY, "gemini_model": "", "ai_on": True}
        self.properties, self.logs = {}, []

    def modules(self):
        kodi = self
        xbmc = types.ModuleType("xbmc")
        xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 4
        xbmc.log = lambda message, level=1: kodi.logs.append(message)
        xbmcaddon = types.ModuleType("xbmcaddon")

        class Addon(object):
            def __init__(self, addon_id=None):
                pass

            def getSetting(self, name):
                return str(kodi.settings.get(name) or "")

            def getSettingBool(self, name):
                return bool(kodi.settings.get(name))
        xbmcaddon.Addon = Addon
        # Window(Home) as the service writes it, with no GUI lock (resources/lib/nolock.py)
        kodicalls.install(xbmc, kodi.properties, {})
        xbmcgui = types.ModuleType("xbmcgui")
        xbmcvfs = types.ModuleType("xbmcvfs")
        xbmcvfs.translatePath = lambda path: str(Path(kodi.folder) / Path(path).name)
        return {"xbmc": xbmc, "xbmcaddon": xbmcaddon, "xbmcgui": xbmcgui, "xbmcvfs": xbmcvfs,
                "resources": types.ModuleType("resources"), "resources.lib": types.ModuleType("resources.lib")}


@pytest.fixture
def service(tmp_path, monkeypatch):
    kodi = Kodi(tmp_path)
    for name, module in kodi.modules().items():
        monkeypatch.setitem(sys.modules, name, module)
    kodicalls.load_nolock(monkeypatch, "service.kodyfin", sys.modules["resources.lib"])
    spec = importlib.util.spec_from_file_location("aipass_under_test", AIPASS)
    aipass = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(aipass)
    return aipass, kodi


def entry(item_id, kind="Movie", genres=("Comedia",)):
    return {"id": item_id, "key": item_id, "title": "Title " + item_id, "year": 2022, "kind": kind,
            "genres": list(genres)}


def day_input(day, elsewhere=()):
    return {"day": day, "made": day + "T09:00:00Z", "history": [], "picks": [],
            "candidates": [entry("c{}".format(n), genres=("Drama",)) for n in range(1, 11)],
            "more": [entry(item_id) for item_id in COMEDIES], "4k": [], "elsewhere": list(elsewhere),
            "started": [], "disliked": [], "profile": {}}


ANSWER = {"elegidas": [{"n": 1, "motivo": "Un drama para esta noche"}], "motivos": [],
          "temas": [{"nombre": "Comedias para reír juntos", "titulos": list(range(11, 23))}]}


def answered(client, data):
    """ai.daily as Gemini would answer ANSWER on the record's input."""
    return ai.daily_result(ANSWER, data), ai.Answer(ANSWER, {"prompt": 5000, "output": 900}, 3.2, 1,
                                                     "gemini-3.5-flash-lite")


def test_a_new_day_keeps_the_last_good_rows_and_a_failure_keeps_them(service, monkeypatch):
    aipass, kodi = service
    aipass.new_input("server", day_input("2026-11-29"))
    monkeypatch.setattr(aipass.ai, "daily", answered)
    assert aipass.run(lambda: True) == ai.OK
    record = ai.read(aipass.path())
    assert [theme["name"] for theme in themes.shown(record)] == ["Comedias para reír juntos"]
    assert "kodyfin.ai" in kodi.properties
    # The log has counts, never a title or a theme's name
    assert any("1 themed rows of 1 proposed (12 titles" in line for line in kodi.logs)
    assert not any("Comedias" in line or "Title" in line for line in kodi.logs)

    # A new day: another row shows h1 today; the rest of the theme stays meanwhile
    kodi.properties.clear()
    aipass.new_input("server", day_input("2026-11-30", elsewhere=["h1"]))
    record = ai.read(aipass.path())
    assert record["state"] == ai.PENDING and record["input"]["avoid"] == ["Comedias para reír juntos"]
    assert themes.shown(record)[0]["ids"] == COMEDIES[1:] and "kodyfin.ai" in kodi.properties

    # Today's request fails: they stay, and the log says so with counts only
    def busy(client, data):
        raise ai.AiError(ai.BUSY, "/models/x:generateContent: HTTP 503 UNAVAILABLE", 503)
    monkeypatch.setattr(aipass.ai, "daily", busy)
    assert aipass.run(lambda: True) == ai.BUSY
    assert themes.shown(ai.read(aipass.path()))[0]["ids"] == COMEDIES[1:]
    assert "1 themed rows of 2026-11-29 kept meanwhile" in kodi.logs[-1]

    # Another server or user: nothing of this one's is carried
    aipass.new_input("another", day_input("2026-12-01"))
    assert themes.shown(ai.read(aipass.path())) == []


def test_the_daily_request_waits_for_the_service_s_turn(service, monkeypatch):
    aipass, _ = service
    aipass.new_input("server", day_input("2026-11-30"))
    held = []

    def asked(client, data):
        held.append(ai.TURN.locked())  # the translation of subtitles and the recaps wait meanwhile
        return answered(client, data)
    monkeypatch.setattr(aipass.ai, "daily", asked)
    assert aipass.run(lambda: True) == ai.OK and held == [True] and not ai.TURN.locked()


def test_the_switch_off_or_no_key_folds_the_rows_away(service, monkeypatch):
    aipass, kodi = service
    aipass.new_input("server", day_input("2026-11-30"))
    monkeypatch.setattr(aipass.ai, "daily", answered)
    aipass.run(lambda: True)
    kodi.properties.clear()
    kodi.settings["ai_on"] = False
    assert aipass.run(lambda: True) == ai.OFF
    assert themes.shown(ai.read(aipass.path())) == [] and "kodyfin.ai" in kodi.properties
    kodi.settings.update(ai_on=True, gemini_key="")
    assert aipass.run(lambda: True) == ai.OFF  # already folded: nothing to write
    assert ai.read(aipass.path())["themes"] == []


def test_an_input_from_before_the_themed_rows_asks_for_new_rows(service):
    aipass, _ = service
    assert aipass.wants_input()  # none yet
    old = day_input("2026-11-30")
    del old["more"]
    ai.write(aipass.path(), ai.fresh_record("server", old, datetime.datetime(2026, 11, 30, 9)))
    assert aipass.wants_input()
    aipass.new_input("server", day_input("2026-11-30"))
    assert not aipass.wants_input()
    assert json.loads(Path(aipass.path()).read_text(encoding="utf-8"))["input"]["more"]
