"""Inicio's apps and the companion, service.kodyfin's side (resources/lib/homeapps.py), run with stand-ins
for Kodi: a companion that syncs by itself (0.7.0 on: its status.json, kodyfin.apps.syncs_itself) is never
asked to look, as its SyncActivity is an activity that pauses Kodi, and a playing video, for a moment: its
files are read at once as Kodi comes back, as it says Other.updated and while Inicio sits idle. An older
companion, or one whose own sync is off or has gone silent, is asked as before. The titles are invented.

The remote's Home (spec: Inicio, the remote's Home): caught inside Kodyfin by the companion's key filter, Inicio
moves the way Kodyfin moves (rows back by their own glide, then Home's 5092); under the companion's cover,
Inicio's ground goes up first and Inicio rises out of it as the cover goes."""

import importlib.util
import json
import sys
import threading
import types
from pathlib import Path

import kodicalls
import pytest

from kodyfin import apps

ROOT = Path(__file__).resolve().parent.parent
MODULE = ROOT / "addons" / "service.kodyfin" / "resources" / "lib" / "homeapps.py"
NETFLIX = "com.netflix.ninja"
ASKED = "StartAndroidActivity({})".format(apps.SYNC)
NOW = 1764600000.0
FIRST, NEXT = "El faro de las nueve lunas", "Cartas a medianoche"


class Clock(object):
    """time for the module: the wall clock, the monotonic one and perf_counter, moved together."""

    def __init__(self, wall):
        self.wall, self.mono = wall, 5000.0

    def time(self):
        return self.wall

    def monotonic(self):
        return self.mono

    def perf_counter(self):
        return self.mono

    def pass_(self, seconds):
        self.wall += seconds
        self.mono += seconds


class AtOnce(object):
    """A thread whose target runs as it starts: each look is done when the call that asked for it returns."""

    def __init__(self, target, args=(), name=None, daemon=None):
        self.target, self.args = target, args

    def start(self):
        self.target(*self.args)


class Kodi(object):
    def __init__(self):
        self.home, self.builtins, self.logged, self.rpcs = {}, [], [], []
        self.idle, self.playing, self.inicio = 0, False, True
        self.screensaver, self.dialog = False, False
        self.labels = {}  # other infolabels: each row's Container(id).CurrentItem

    def condition(self, name):
        if name == "System.Platform.Android":
            return True
        if name == "System.ScreenSaverActive":
            return self.screensaver
        if name == "System.HasActiveModalDialog":
            return self.dialog
        if name.startswith("Window.IsActive(home)"):  # Inicio on show with nothing over it, idle as asked
            return self.inicio and ("System.IdleTime" not in name or self.idle >= 60)
        return False


@pytest.fixture
def kodi(monkeypatch, tmp_path):
    fake = Kodi()
    fake.folder = tmp_path / "companion"
    fake.folder.mkdir()
    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
    xbmc.log = lambda message, level=1: fake.logged.append(message)
    xbmc.getGlobalIdleTime = lambda: fake.idle

    class Player(object):
        def isPlayingVideo(self):
            return fake.playing

        def isPlaying(self):
            return fake.playing
    xbmc.Player = Player

    def rpc(text):
        request = json.loads(text)
        fake.rpcs.append(request["method"])
        return json.dumps({"id": request.get("id"), "jsonrpc": "2.0", "result": "OK"})
    kodicalls.install(xbmc, fake.home, fake.condition, labels=fake.labels, builtin=fake.builtins.append, rpc=rpc)
    xbmcaddon = types.ModuleType("xbmcaddon")

    class Addon(object):
        def __init__(self, addon_id=None):
            assert addon_id == "plugin.video.kodyfin"

        def getSettingBool(self, key):
            return True  # Otros servicios en Seguir viendo, Apps nuevas a la fila
    xbmcaddon.Addon = Addon
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / "profile")
    resources, lib = types.ModuleType("resources"), types.ModuleType("resources.lib")
    for name, module in (("xbmc", xbmc), ("xbmcaddon", xbmcaddon), ("xbmcvfs", xbmcvfs),
                         ("resources", resources), ("resources.lib", lib)):
        monkeypatch.setitem(sys.modules, name, module)
    kodicalls.load_nolock(monkeypatch, "service.kodyfin", lib)
    monkeypatch.setattr(apps, "companion_folder", lambda android, profile: str(fake.folder))
    spec = importlib.util.spec_from_file_location("homeapps_under_test", MODULE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    fake.clock = Clock(NOW)
    module.time = fake.clock
    module.threading = types.SimpleNamespace(Thread=AtOnce, Lock=threading.Lock)
    fake.module = module
    return fake


def files(kodi, cards=(FIRST,), written_ago=60, status=None, youtube=None):
    """apps.json as the companion writes it (version 2): Netflix and its Continue watching, the latest
    first; and status.json as 0.7.0 writes it when status is given."""
    now_ms = int(kodi.clock.time() * 1000)
    data = {"version": 2, "written": now_ms - written_ago * 1000, "listings": True,
            "apps": [{"package": NETFLIX, "label": "Netflix", "image": None, "kind": None}],
            "continue": [{"source": "netflix", "package": NETFLIX, "row": 70 + n, "kind": "continue",
                          "title": title, "episode": "T1 E{}".format(n + 1), "label": "Quedan 20 min",
                          "progress": 40, "image": None, "last": now_ms - 60000 * (n + 1)}
                         for n, title in enumerate(cards)],
            "youtube": youtube, "system": {}, "last_app": None}
    (kodi.folder / apps.COMPANION_FILE).write_text(json.dumps(data), encoding="utf-8")
    if status is not None:
        (kodi.folder / apps.COMPANION_STATUS).write_text(json.dumps(status), encoding="utf-8")


def status(kodi, alive_ago=60, background=True):
    now_ms = int(kodi.clock.time() * 1000)
    return {"version": 1, "app": "0.7.0", "code": 8, "background": background, "since": now_ms - 3600000,
            "alive": now_ms - alive_ago * 1000, "synced": now_ms - 120000}


def started(kodi):
    service = kodi.module.HomeApps()
    service.start()
    return service


def ticks(kodi, service, seconds, step=5):
    """The service's loop turning for a while, as it does every half second (a step under AWAY)."""
    for _ in range(int(seconds / step)):
        kodi.clock.pass_(step)
        service.tick()


def back_from_an_app(kodi, service, away=600):
    """Android froze Kodi behind another app: its loop stood still, then turns again."""
    kodi.clock.pass_(away)
    service.tick()


def asked(kodi):
    return [command for command in kodi.builtins if command.startswith("StartAndroidActivity")]


def refreshed(kodi):
    return "kodyfin.refresh" in kodi.home  # Seguir viendo alone listed again


def test_an_older_companion_is_asked_to_look_as_kodi_comes_back(kodi):
    files(kodi)
    service = started(kodi)
    back_from_an_app(kodi, service)
    assert asked(kodi) == []  # its own word awaited first
    ticks(kodi, service, 5)
    assert asked(kodi) == [ASKED]


def test_a_companion_that_syncs_by_itself_is_read_at_once_as_kodi_comes_back_and_never_asked(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    assert not refreshed(kodi)
    # Behind Netflix the household watched another title: the companion's own sync rewrote its files
    files(kodi, cards=(NEXT, FIRST), status=status(kodi))
    back_from_an_app(kodi, service)
    assert refreshed(kodi)  # Seguir viendo shows it as Kodi is back, with no word from the companion
    ticks(kodi, service, 120)
    assert asked(kodi) == []
    assert sum("0.7.0 syncs by itself" in line for line in kodi.logged) == 1


def test_youtubes_row_is_listed_again_only_when_the_companions_videos_change(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    first = kodi.home.get("kodyfin.youtube")
    videos = {"channel": "Recomendado", "items": [{"row": 41, "title": "Un vídeo inventado", "image": None,
                                                    "duration": 61000, "author": "Canal Inventado"}]}
    kodi.clock.pass_(5)
    files(kodi, status=status(kodi), youtube=videos)
    service.on_notification("kodyfin.home", "Other.updated", "")
    second = kodi.home.get("kodyfin.youtube")
    assert second and second != first
    kodi.clock.pass_(5)
    files(kodi, cards=(NEXT, FIRST), status=status(kodi), youtube=videos)  # Seguir viendo's, not YouTube's
    service.on_notification("kodyfin.home", "Other.updated", "")
    assert refreshed(kodi) and kodi.home.get("kodyfin.youtube") == second


def test_its_word_from_a_kodi_in_front_is_read_at_once(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    files(kodi, cards=(NEXT, FIRST), status=status(kodi))
    service.on_notification("kodyfin.home", "Other.updated", "")
    assert refreshed(kodi)
    assert asked(kodi) == []


@pytest.mark.parametrize("own_sync", [True, False])
def test_while_inicio_sits_idle_the_files_are_read_or_an_older_companion_asked(kodi, own_sync):
    files(kodi, status=status(kodi) if own_sync else None)
    service = started(kodi)
    kodi.idle = 120
    files(kodi, cards=(NEXT, FIRST), status=status(kodi, alive_ago=0) if own_sync else None)
    ticks(kodi, service, 31 * 60)  # its hourly sign of life within the half hour: still fresh
    assert asked(kodi) == ([] if own_sync else [ASKED])
    assert refreshed(kodi) == own_sync  # an older companion's news come with its "updated"


@pytest.mark.parametrize("own_sync", [True, False])
def test_an_old_file_at_start_is_asked_about_only_without_the_companions_own_sync(kodi, own_sync):
    # Its own sync rewrites the file only when something changed: an hour old is not stale then
    files(kodi, written_ago=3600, status=status(kodi) if own_sync else None)
    service = started(kodi)
    ticks(kodi, service, 5)
    assert asked(kodi) == ([] if own_sync else [ASKED])


@pytest.mark.parametrize("alive_ago, background", [(4 * 3600, True), (60, False)])
def test_a_companion_whose_own_sync_is_silent_or_off_is_asked_as_before(kodi, alive_ago, background):
    # Force-stopped (its accessibility service off with no word), or turned off in Android's settings
    files(kodi, status=status(kodi, alive_ago=alive_ago, background=background))
    service = started(kodi)
    back_from_an_app(kodi, service)
    ticks(kodi, service, 5)
    assert asked(kodi) == [ASKED]
    assert any("own sync is {}".format("on" if background else "off") in line for line in kodi.logged)


def test_a_sign_of_life_just_after_a_wake_still_spares_kodi_the_activity(kodi):
    # A night in standby: the companion's hourly sign stood still with the device, and its sign at
    # wake may land a moment after Kodyfin hears the wake
    files(kodi, status=status(kodi, alive_ago=10 * 3600))
    service = started(kodi)
    service.on_notification("xbmc", "System.OnWake", "{}")
    files(kodi, cards=(NEXT, FIRST), status=status(kodi, alive_ago=0))
    ticks(kodi, service, 5)
    assert asked(kodi) == []
    assert refreshed(kodi)


def test_never_while_a_video_plays_for_an_older_companion_either(kodi):
    files(kodi)
    service = started(kodi)
    back_from_an_app(kodi, service)
    kodi.playing = True
    ticks(kodi, service, 5)
    assert asked(kodi) == []


# ----- the remote's Home -------------------------------------------------------------------------------------


def home(kodi, service, **data):
    kodi.builtins.clear()
    service.on_notification("kodyfin.home", "Other.home", json.dumps(data) if data else "")


def entry(kodi):
    return kodi.home.get("kodyfin.entry")


def test_the_handshake_says_inicio_plays_its_own_entry_and_no_cover_is_left_from_before(kodi):
    kodi.home["kodyfin.entry"] = "cover"  # a service that stopped under a cover
    files(kodi, status=status(kodi))
    service = started(kodi)
    assert kodi.home["kodyfin.homeapp"] == "1" and kodi.home["kodyfin.homeapp.entry"] == "1"
    assert entry(kodi) is None
    service.stop()
    assert "kodyfin.homeapp.entry" not in kodi.home and "kodyfin.homeapp" not in kodi.home


def test_home_inside_kodyfin_moves_inicio_as_kodyfin_moves(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    # The focus deep in Inicio: Seguir viendo at its fifth card, a library row at its twelfth, the apps at their first
    kodi.labels.update({"Container(5020).CurrentItem": "1", "Container(5000).CurrentItem": "5",
                        "Container(6003).CurrentItem": "12", "Container(5300).CurrentItem": ""})
    home(kodi, service, key=True)
    # Each row back by as many titles as it is from its first, never round its end, then Back-to-the-top's move
    assert kodi.builtins == ["Control.Move(5000,-4)", "Control.Move(6003,-11)", "SetFocus(5092)"]
    assert entry(kodi) is None and "kodyfin.homefocus" not in kodi.home
    assert any("Home in Kodyfin: Inicio from its start" in line for line in kodi.logged)


def test_home_inside_kodyfin_from_another_window_opens_inicio_from_its_start(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    kodi.inicio = False  # a page, Buscar, Ajustes
    home(kodi, service, key=True)
    assert kodi.builtins == ["ActivateWindow(home)"]
    assert kodi.home["kodyfin.homefocus"] == "5091"


def test_home_inside_kodyfin_is_never_the_last_apps_tile(kodi):
    # Back from Netflix's tile with no key since: the companion's Home from Netflix waits on its tile, but Home
    # pressed here asks for Inicio's first
    files(kodi, status=status(kodi))
    service = started(kodi)
    service.on_notification("service.kodyfin", "Other.app.com.netflix.ninja", "")
    back_from_an_app(kodi, service)
    home(kodi, service, key=True)
    assert kodi.builtins[-1] == "SetFocus(5092)"


def test_home_inside_kodyfin_stops_what_plays_ends_the_screensaver_and_closes_dialogs(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    kodi.playing, kodi.screensaver, kodi.dialog = True, True, True
    kodi.rpcs.clear()
    home(kodi, service, key=True)
    assert kodi.builtins[:2] == ["PlayerControl(Stop)", "Dialog.Close(all,true)"]
    assert kodi.rpcs == ["Input.ExecuteAction"]  # the key never reached Kodi: its screensaver ends as at one


def test_under_the_companions_cover_inicio_hides_first_and_rises_as_it_goes(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    home(kodi, service, cover=True)
    assert entry(kodi) == "cover"  # Inicio's own ground, unseen under the companion's
    assert kodi.builtins == ["SetFocus(5091)"]  # back to its start out of sight, as before
    ticks(kodi, service, 2)
    assert entry(kodi) == "cover"
    service.on_notification("kodyfin.home", "Other.entry", "")
    assert entry(kodi) == "rise"
    ticks(kodi, service, 0.5, step=0.5)
    assert entry(kodi) is None


def test_inicio_rises_by_itself_if_the_companion_never_says_its_cover_went(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    home(kodi, service, cover=True)
    ticks(kodi, service, 5)
    assert entry(kodi) == "cover"
    ticks(kodi, service, 1.5, step=0.5)
    assert entry(kodi) is None or entry(kodi) == "rise"
    ticks(kodi, service, 1, step=0.5)
    assert entry(kodi) is None
    assert any("the companion said nothing" in line for line in kodi.logged)


def test_an_entry_with_no_cover_changes_nothing(kodi):
    files(kodi, status=status(kodi))
    service = started(kodi)
    service.on_notification("kodyfin.home", "Other.entry", "")
    assert entry(kodi) is None


def test_an_older_companions_home_is_as_before(kodi):
    files(kodi)
    service = started(kodi)
    home(kodi, service)
    assert kodi.builtins == ["SetFocus(5091)"] and entry(kodi) is None
    for odd in ("{half", "[1]", json.dumps({"key": "yes", "cover": 1})):
        kodi.builtins.clear()
        service.on_notification("kodyfin.home", "Other.home", odd)
        assert kodi.builtins == ["SetFocus(5091)"] and entry(kodi) is None


def test_the_rows_home_sends_back_are_inicios_rows(kodi):
    sys.path.insert(0, str(ROOT / "tools"))
    pytest.importorskip("numpy")  # skin_assets needs it; CI installs only pytest and pillow
    import skin_assets
    # homeapps.py names them without the skin's tools: the same ids, top to bottom
    assert list(kodi.module.INICIO_ROWS) == [row.id for row in skin_assets.INICIO]
