"""Enviar juegos, service.kodyfin's side (resources/lib/sendgamesservice.py), run with a stand-in for Kodi: what
the dialog's notifications do to Window(Home) (a code while it shows, the address, the QR code, the browsers
paired), how what arrives reads on the TV, when the server starts by itself, the intake's notification, and
that neither the code nor the address reaches the log."""

import hashlib
import http.client
import importlib.util
import json
import re
import sys
import time
import types
from pathlib import Path

import kodicalls
import pytest

from kodyfin import games, lockfree, sendgames

ROOT = Path(__file__).resolve().parent.parent
SERVICE = ROOT / "addons" / "service.kodyfin"
MODULE = SERVICE / "resources" / "lib" / "sendgamesservice.py"
ADDRESS = "192.168.1.50"  # an invented address of the home network
PREFIX = "kodyfin.sendgames."


def po(language, addon=None):
    text = ((addon or SERVICE) / "resources" / "language" / language / "strings.po").read_text(encoding="utf-8")
    return {int(number): (msgstr or msgid) for number, msgid, msgstr in
            re.findall(r'msgctxt "#(\d+)"\nmsgid "(.*)"\nmsgstr "(.*)"', text.replace("\r\n", "\n"))}


class Kodi(object):
    def __init__(self):
        self.home, self.logged, self.builtins = {}, [], []
        self.idle, self.playing = 0, False
        self.labels = {"Network.IPAddress": ADDRESS, "Skin.CurrentColourTheme": "Blue"}
        self.conditions = {}


@pytest.fixture
def kodi(monkeypatch, tmp_path):
    fake = Kodi()
    spanish = po("resource.language.es_es")
    plugin = po("resource.language.es_es", ROOT / "addons" / "plugin.video.kodyfin")
    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR, xbmc.ISO_639_1 = 1, 2, 3, 0
    xbmc.log = lambda message, level=1: fake.logged.append(message)
    xbmc.getGlobalIdleTime = lambda: fake.idle
    xbmc.getRegion = lambda what: {"decimal": ","}[what]
    xbmc.getLanguage = lambda form=None: "es"

    class Player(object):
        def isPlaying(self):
            return fake.playing

    class Monitor(object):
        def abortRequested(self):
            return False
    xbmc.Player, xbmc.Monitor = Player, Monitor
    kodicalls.install(xbmc, fake.home, fake.conditions, labels=fake.labels, builtin=fake.builtins.append)
    xbmcaddon = types.ModuleType("xbmcaddon")

    class Addon(object):
        def __init__(self, addon_id=None):
            self.addon_id = addon_id

        def getLocalizedString(self, string_id):
            return (plugin if self.addon_id == "plugin.video.kodyfin" else spanish).get(string_id, "")

        def getAddonInfo(self, key):
            assert key == "path"
            return str(SERVICE)
    xbmcaddon.Addon = Addon
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / path.replace("special://", "").replace(":", ""))
    resources, lib = types.ModuleType("resources"), types.ModuleType("resources.lib")
    for name, module in (("xbmc", xbmc), ("xbmcgui", types.ModuleType("xbmcgui")), ("xbmcaddon", xbmcaddon),
                         ("xbmcvfs", xbmcvfs), ("resources", resources), ("resources.lib", lib)):
        monkeypatch.setitem(sys.modules, name, module)
    kodicalls.load_nolock(monkeypatch, "service.kodyfin", lib)
    spec = importlib.util.spec_from_file_location("sendgamesservice_under_test", MODULE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.PORTS, module.LISTEN = (0,), "127.0.0.1"  # a free port, on loopback only
    monkeypatch.setattr(games, "ANDROID_STORAGE", str(tmp_path / "no-android"))
    # The computer running the tests has addresses of its own: none unless a test gives one
    monkeypatch.setattr(sendgames, "route_address", lambda target="": "")
    monkeypatch.setattr(sendgames, "own_addresses", lambda: [])
    fake.module = module
    fake.service = module.SendGames()
    fake.root = Path(games.library_root(xbmcvfs.translatePath))
    yield fake
    fake.service.stop()


def shown(kodi, name):
    return kodi.home.get(PREFIX + name, "")


def code_of(kodi):
    return "".join(shown(kodi, "code{}".format(n)) for n in range(1, 5))


def pair(kodi, code):
    port = int(shown(kodi, "address").rsplit(":", 1)[1])
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    connection.request("POST", "/api/pair", json.dumps({"code": code}))
    response = connection.getresponse()
    response.read()
    connection.close()
    return response.status


def test_the_dialog_opening_starts_the_server_and_shows_where_and_the_code(kodi):
    kodi.service.handle("open")
    assert kodi.service.bridge is not None
    assert re.fullmatch(r"\d{4}", code_of(kodi))
    assert shown(kodi, "address") == "{}:{}".format(ADDRESS, kodi.service.bridge.port)
    picture = Path(shown(kodi, "qr"))
    assert picture.read_bytes().startswith(b"\x89PNG") and picture.parent.name == "sendgames"
    assert shown(kodi, "devices") == "Ningún dispositivo emparejado"
    assert shown(kodi, "state") == "ready"
    assert kodi.root.is_dir()


def test_the_phone_hint_shows_until_a_browser_pairs_while_the_dialog_shows(kodi):
    # Chrome on Android 16 asks for the local network ("dispositivos cercanos") before it opens the page at all
    kodi.service.handle("open")
    assert shown(kodi, "hint") == "1"
    assert pair(kodi, code_of(kodi)) == 200
    assert not shown(kodi, "hint")  # whoever needed it is through
    kodi.service.handle("close")
    kodi.service.handle("open")
    assert shown(kodi, "hint") == "1"  # the next phone may need it
    kodi.service.handle("close")
    assert not shown(kodi, "hint")


def test_the_code_pairs_and_goes_as_the_dialog_closes(kodi):
    kodi.service.handle("open")
    code = code_of(kodi)
    assert pair(kodi, code) == 200
    assert shown(kodi, "devices") == "1 dispositivo emparejado"  # counted at once, the dialog still open
    kodi.service.handle("open")  # the next opening: a new code
    assert shown(kodi, "devices") == "1 dispositivo emparejado"
    port_address = shown(kodi, "address")
    kodi.service.handle("close")
    assert not code_of(kodi) and not kodi.service.pairing.is_open
    kodi.home[PREFIX + "address"] = port_address
    assert pair(kodi, code) == 409  # no dialog, no code
    kodi.service.handle("forget")
    assert shown(kodi, "devices") == "Ningún dispositivo emparejado"


def test_each_address_its_own_picture(kodi):
    kodi.service.handle("open")
    first = shown(kodi, "qr")
    kodi.labels["Network.IPAddress"] = "192.168.1.51"
    kodi.service.handle("open")
    second = shown(kodi, "qr")
    assert first != second and Path(second).exists() and not Path(first).exists()


def test_without_the_home_network_it_says_so(kodi, monkeypatch):
    kodi.module.ADDRESS_WAIT, kodi.module.ADDRESS_STEP = 0.05, 0.01
    monkeypatch.setattr(sendgames, "route_address", lambda target="": "8.8.8.8")  # no home network's address
    monkeypatch.setattr(sendgames, "own_addresses", lambda: ["127.0.0.1", "169.254.10.20"])
    kodi.labels["Network.IPAddress"] = ""
    kodi.service.handle("open")
    assert shown(kodi, "state") == "nonet" and not shown(kodi, "address")


def test_kodi_busy_working_out_its_address_is_waited_for(kodi, monkeypatch):
    # The first read after Kodi starts answers "Busy" (CInfoLoader's job has not run yet): the PC showed "nonet"
    kodi.module.ADDRESS_STEP = 0.01
    answers = iter(["Ocupado", "Ocupado", ADDRESS])
    plain = kodi.module.xbmc.getInfoLabel
    monkeypatch.setattr(kodi.module.xbmc, "getInfoLabel",
                        lambda label: next(answers) if label == "Network.IPAddress" else plain(label))
    kodi.service.handle("open")
    assert shown(kodi, "address").startswith(ADDRESS + ":") and shown(kodi, "state") == "ready"


def test_kodi_busy_for_good_asks_the_system(kodi, monkeypatch):
    # The PC's Kodi answered "Busy" for good, its routes went through a VPN (100.64/10): its own address did
    kodi.module.ADDRESS_WAIT, kodi.module.ADDRESS_STEP = 5.0, 0.01
    kodi.labels["Network.IPAddress"] = "Ocupado"
    monkeypatch.setattr(sendgames, "route_address", lambda target="": "100.64.1.2")
    monkeypatch.setattr(sendgames, "own_addresses", lambda: ["100.64.1.2", "192.168.1.77"])
    started = time.monotonic()
    kodi.service.handle("open")
    assert shown(kodi, "address").startswith("192.168.1.77:") and time.monotonic() - started < 2  # no wait
    monkeypatch.setattr(sendgames, "route_address", lambda target="": "192.168.1.78")
    kodi.service.handle("open")
    assert shown(kodi, "address").startswith("192.168.1.78:")  # the route's first


def test_what_arrives_as_the_tv_reads_it(kodi):
    kodi.service.handle("open")
    kodi.service.status({"state": "receiving", "index": 3, "total": 15, "name": "Final Fantasy VII (Disc 1).chd",
                         "done": 300 << 20, "size": 512 << 20})
    assert shown(kodi, "state") == "receiving"
    assert shown(kodi, "line") == "Recibiendo 3 de 15"
    assert shown(kodi, "file") == "Final Fantasy VII (Disc 1).chd"
    assert shown(kodi, "bytes") == "300 MB de 512 MB · 58 %"
    assert shown(kodi, "range") == "0,58"
    kodi.service.status({"state": "receiving", "index": 2, "total": 2, "name": "b.iso", "done": 5 << 29,
                         "size": int(4.4 * (1 << 30))})
    assert shown(kodi, "bytes") == "2,5 GB de 4,4 GB · 56 %"  # the language's decimal mark, the plugin's string
    kodi.service.status({"state": "receiving", "index": 1, "total": 2, "name": "a.iso", "done": 1, "size": 1 << 30})
    assert not shown(kodi, "range")  # under 1 %: no bar, as a fill narrower than its ends cannot be round
    kodi.service.status({"state": "done", "count": 15})
    assert shown(kodi, "state") == "done" and shown(kodi, "count") == "15 juegos recibidos"
    kodi.service.status({"state": "done", "count": 1})
    assert shown(kodi, "count") == "1 juego recibido"


def test_nothing_shows_while_the_dialog_is_closed(kodi):
    kodi.service.status({"state": "receiving", "index": 1, "total": 1, "name": "a.nes", "done": 5, "size": 10})
    assert not shown(kodi, "line")
    kodi.service.handle("open")
    assert shown(kodi, "line") == "Recibiendo 1 de 1"  # what goes on, as it opens


def test_a_batch_that_ended_with_the_dialog_closed_is_not_its_news(kodi):
    kodi.service.handle("open")
    kodi.service.handle("close")
    kodi.service.status({"state": "done", "count": 3})  # the intake's toast says it
    kodi.service.handle("open")
    assert shown(kodi, "state") == "ready"
    kodi.service.status({"state": "done", "count": 2})  # one that ends while it shows
    assert shown(kodi, "state") == "done" and shown(kodi, "count") == "2 juegos recibidos"


def test_the_server_starts_by_itself_a_minute_on_with_a_browser_paired(kodi):
    # The phone is a remote and a second screen while something plays too: no quiet moment to wait for
    kodi.service.started -= kodi.module.START_AFTER
    kodi.service.maybe_start()
    assert kodi.service.bridge is None  # nobody paired: only the dialog starts it
    kodi.service.pairing.devices = [{"hash": "0" * 64, "since": 0}]
    kodi.service.next_look, kodi.service.started = 0, time.monotonic()
    kodi.service.maybe_start()
    assert kodi.service.bridge is None  # Kodi's own start-up work comes first
    kodi.service.next_look = 0
    kodi.service.started -= kodi.module.START_AFTER
    kodi.idle, kodi.playing = 0, True
    kodi.service.maybe_start()
    assert kodi.service.bridge is not None


def test_each_entry_s_qr_code_opens_its_tab(kodi):
    kodi.service.handle("open")
    games = shown(kodi, "qr")
    kodi.home[PREFIX + "for"] = "phone"  # Ajustes › Cuentas › Kodyfin en el móvil
    kodi.service.handle("open")
    remote = shown(kodi, "qr")
    assert Path(remote).exists()
    base = "http://{}:{}/".format(ADDRESS, kodi.service.bridge.port)
    named = lambda url: "qr-{}.png".format(hashlib.sha1(url.encode("utf-8")).hexdigest()[:12])  # noqa: E731
    assert Path(games).name == named(base + "#juegos") and Path(remote).name == named(base)


def test_the_intake_hears_of_a_batch_and_its_files(kodi):
    names = ["Final Fantasy VII (Spain) (Disc 1).chd", 'Odd, "quoted" \\ name.nes', "Pokémon.gb"]
    kodi.service.host.scan(names)
    [command] = kodi.builtins
    function, params = lockfree.split_builtin(command)  # as Kodi splits it
    assert function == "notifyall" and params[:2] == ["service.kodyfin", "games.scan"]
    assert json.loads(params[2]) == {"files": names}  # what the intake's note_finished reads


def test_notifications_reach_the_thread(kodi):
    kodi.service.on_notification("service.kodyfin", "Other.sendgames.open", "")
    kodi.service.on_notification("xbmc", "Other.sendgames.open", "")  # not ours
    kodi.service.on_notification("service.kodyfin", "Other.games.scan", "")
    assert kodi.service.events.get_nowait() == "open" and kodi.service.events.empty()


def test_the_page_speaks_spanish_in_the_accent_in_use(kodi):
    texts = kodi.service.host.texts()
    assert texts["sendTitle"] == "Envía tus juegos" and texts["reason_big"].startswith("Es demasiado grande")
    assert all(texts.values())  # every key the page reads has its string
    assert "--accent:#6CB6FF" in kodi.service.host.palette()  # Blue, as Kodi's theme says, in the dark mode
    assert "--ground:#0A0B0E" in kodi.service.host.palette()


def test_neither_the_code_nor_the_address_reaches_the_log(kodi):
    kodi.service.handle("open")
    code = code_of(kodi)
    pair(kodi, code)
    kodi.service.handle("forget")
    kodi.service.stop()
    text = "\n".join(kodi.logged)
    assert "listening on port" in text and code not in text and ADDRESS not in text
