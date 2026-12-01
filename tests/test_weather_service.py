"""The weather, service.kodyfin's side (resources/lib/weatherservice.py), run with stand-ins for Kodi
and for the services: what it publishes and when it asks (never while the device sleeps, not in its
first minute, with a forecast on show only while Kodi is idle, at once when Ajustes asks), and that
the city and the coordinates never reach the log. The places are public ones."""

import importlib.util
import re
import sys
import types
from pathlib import Path

import kodicalls
import pytest

from kodyfin import weather

from test_weather import Net, at

ROOT = Path(__file__).resolve().parent.parent
SERVICE = ROOT / "addons" / "service.kodyfin"
MODULE = SERVICE / "resources" / "lib" / "weatherservice.py"


def po(language):
    """{string id: msgstr} of the service's strings.po in a language."""
    text = (SERVICE / "resources" / "language" / language / "strings.po").read_text(encoding="utf-8")
    return {int(number): (msgstr or msgid) for number, msgid, msgstr in
            re.findall(r'msgctxt "#(\d+)"\nmsgid "(.*)"\nmsgstr "(.*)"', text.replace("\r\n", "\n"))}


class Clock(object):
    def __init__(self, wall):
        self.wall, self.mono = wall, 1000.0
        self.tzname = ("CET", "CEST")

    def time(self):
        return self.wall

    def monotonic(self):
        return self.mono

    def pass_(self, seconds):
        self.wall += seconds
        self.mono += seconds


class Kodi(object):
    def __init__(self):
        self.home, self.sets, self.logged = {}, [], []
        self.idle, self.playing = 0, False
        self.plugin = {"weather_city": "", "weather_place": ""}


@pytest.fixture
def kodi(monkeypatch, tmp_path):
    fake = Kodi()
    spanish = po("resource.language.es_es")
    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
    xbmc.log = lambda message, level=1: fake.logged.append(message)
    xbmc.getGlobalIdleTime = lambda: fake.idle
    xbmc.getRegion = lambda what: {"time": "%H:%M:%S", "meridiem": "AM/PM"}[what]

    class Player(object):
        def isPlaying(self):
            return fake.playing

    class Monitor(object):
        def waitForAbort(self, seconds=None):
            return False

        def abortRequested(self):
            return False
    xbmc.Player, xbmc.Monitor = Player, Monitor
    # Window(Home) as the service writes it, with no GUI lock (resources/lib/nolock.py)
    kodicalls.install(xbmc, fake.home, {}, written=fake.sets.append)
    xbmcgui = types.ModuleType("xbmcgui")
    xbmcaddon = types.ModuleType("xbmcaddon")

    class Addon(object):
        def __init__(self, addon_id=None):
            self.addon_id = addon_id

        def getSetting(self, key):
            assert self.addon_id == "plugin.video.kodyfin"
            return fake.plugin.get(key, "")

        def getLocalizedString(self, string_id):
            return spanish.get(string_id, "")
    xbmcaddon.Addon = Addon
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / path.replace("special://", "").replace(":", ""))
    resources, lib = types.ModuleType("resources"), types.ModuleType("resources.lib")
    for name, module in (("xbmc", xbmc), ("xbmcgui", xbmcgui), ("xbmcaddon", xbmcaddon), ("xbmcvfs", xbmcvfs),
                         ("resources", resources), ("resources.lib", lib)):
        monkeypatch.setitem(sys.modules, name, module)
    kodicalls.load_nolock(monkeypatch, "service.kodyfin", lib)
    spec = importlib.util.spec_from_file_location("weatherservice_under_test", MODULE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    fake.clock = Clock(at(21, 58))
    module.time = fake.clock
    monkeypatch.setattr(module.os, "environ", {})
    fake.net = Net()
    monkeypatch.setattr(weather, "_get", fake.net)
    fake.module = module
    fake.monitor = Monitor()
    fake.service = module.Weather(quiet_for=120, busy=10, gap=0)
    return fake


def look(kodi, after=0):
    kodi.clock.pass_(after)
    kodi.service.look(kodi.monitor)


def minutes(kodi, count):
    """count looks a minute apart, as the thread makes them."""
    for _ in range(count):
        look(kodi, 60)


def shows(kodi):
    return bool(kodi.home.get(weather.PREFIX + "temp"))


def test_nothing_is_asked_in_the_first_minute_then_it_goes_ahead_while_nothing_shows(kodi):
    look(kodi)
    assert not kodi.net.calls and not shows(kodi)
    look(kodi, 59)
    assert not kodi.net.calls
    look(kodi, 2)  # keys pressed meanwhile: with nothing on show it goes ahead
    assert kodi.net.asked() == [weather.GEOJS, weather.FORECAST]
    assert kodi.home[weather.PREFIX + "condition"] == "Intervalos nubosos"
    assert kodi.home[weather.PREFIX + "icon"] == "weather/bar/partly-cloudy-night.png"
    assert kodi.home[weather.PREFIX + "city"] == "Madrid"


def test_what_is_kept_shows_at_once_after_a_restart(kodi):
    look(kodi, 61)
    restarted = kodi.module.Weather(quiet_for=120, busy=10, gap=0)
    kodi.home.clear()
    restarted.look(kodi.monitor)
    assert len(kodi.net.calls) == 2 and shows(kodi)


def test_with_a_forecast_on_show_it_asks_again_only_while_kodi_is_idle(kodi):
    look(kodi, 61)
    calls = len(kodi.net.calls)
    minutes(kodi, 29)
    assert len(kodi.net.calls) == calls  # not due yet
    minutes(kodi, 5)
    assert len(kodi.net.calls) == calls  # due, but someone presses keys
    kodi.idle, kodi.playing = 300, True
    minutes(kodi, 1)
    assert len(kodi.net.calls) == calls  # a video plays
    kodi.playing = False
    minutes(kodi, 1)
    assert kodi.net.asked()[calls:] == [weather.FORECAST]


def test_a_key_pressed_before_a_request_holds_it(kodi):
    look(kodi, 61)
    calls = len(kodi.net.calls)
    minutes(kodi, 30)
    kodi.module.xbmc.getGlobalIdleTime = iter([300, 3]).__next__  # idle at the look, a key by the request
    minutes(kodi, 1)
    assert len(kodi.net.calls) == calls


def test_nothing_is_asked_while_the_device_sleeps_nor_in_the_minute_after(kodi):
    kodi.service.on_notification("xbmc", "System.OnSleep", "{}")
    look(kodi, 61)
    assert not kodi.net.calls
    kodi.service.on_notification("xbmc", "System.OnWake", "{}")
    look(kodi, 5)
    assert not kodi.net.calls
    look(kodi, 60)
    assert len(kodi.net.calls) == 2


def test_after_android_froze_kodi_the_first_minute_waits_again(kodi):
    look(kodi, 61)
    kodi.idle = 300
    look(kodi, 8 * 3600)  # the loop stood still all night
    assert len(kodi.net.calls) == 2 and shows(kodi)  # the night's forecast for now meanwhile
    look(kodi, 61)
    assert kodi.net.asked()[2:] == [weather.FORECAST]  # the place, 8 h old, is kept for a day


def test_ajustes_asks_at_once(kodi):
    look(kodi, 61)
    kodi.plugin.update(weather_city="Sevilla", weather_place=weather.stored_place(
        {"city": "Sevilla", "latitude": 37.39, "longitude": -5.99}))
    kodi.service.on_notification("service.kodyfin", "Other.weather", "")
    look(kodi, 1)  # keys pressed meanwhile, the forecast fresh: it asks all the same
    assert kodi.net.asked()[2:] == [weather.FORECAST]
    assert kodi.home[weather.PREFIX + "city"] == "Sevilla"
    assert not kodi.service.asked.is_set()


def test_only_what_changed_is_set_again(kodi):
    look(kodi, 61)
    first = len(kodi.sets)
    assert first == len(weather.NAMES)  # every name once, set or cleared
    look(kodi, 60)
    assert len(kodi.sets) == first


def test_the_city_and_the_coordinates_never_reach_the_log(kodi):
    look(kodi, 61)
    kodi.net.answers[weather.FORECAST] = weather.WeatherError("Open-Meteo: HTTP 502")
    kodi.idle = 300
    minutes(kodi, 31)
    assert any("2 requests" in line and "the network's" in line for line in kodi.logged)
    assert any("Open-Meteo: HTTP 502" in line for line in kodi.logged)
    text = "\n".join(kodi.logged)
    for secret in ("Madrid", "40.4", "-3.7", "203.0.113.7"):
        assert secret not in text


def test_every_condition_has_its_words_in_both_languages():
    assert set(weather.CONDITIONS) == set(_condition_ids())
    english, spanish = po("resource.language.en_gb"), po("resource.language.es_es")
    for key, string_id in _condition_ids().items():
        assert english[string_id] == weather.CONDITIONS[key]
        assert spanish[string_id] and spanish[string_id] != weather.CONDITIONS[key]


def _condition_ids():
    text = MODULE.read_text(encoding="utf-8")
    block = text[text.index("CONDITION_IDS = {"):text.index("}", text.index("CONDITION_IDS = {"))]
    return {key: int(number) for key, number in re.findall(r'"(\w+)": (\d+)', block)}
