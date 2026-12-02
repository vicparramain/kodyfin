"""The Sonos soundbar's Modo noche and Mejora de diálogos (kodyfin.sonos, service.kodyfin's sonosservice.py),
on fake SOAP answers: the search's replies, the device description and SCPD (an invented Beam,
tests/fixtures/sonos), GetEQ and SetEQ as sent and read, a speaker that is no soundbar, Modo noche
automático's nights, and the service's switches, reads and night with stand-ins for Kodi."""

import importlib.util
import re
import sys
import time
import types
from pathlib import Path

import kodicalls
import pytest

from kodyfin import sonos

ROOT = Path(__file__).resolve().parent.parent
FIXTURES = ROOT / "tests" / "fixtures" / "sonos"
DESCRIPTION = (FIXTURES / "device_description.xml").read_text(encoding="utf-8")
SCPD = (FIXTURES / "RenderingControl1.xml").read_text(encoding="utf-8")
BEAM = "http://192.0.2.10:1400/xml/device_description.xml"
ONE = "http://192.0.2.11:1400/xml/device_description.xml"


def reply(location, st=sonos.ZONE_PLAYER, status="200 OK"):
    return ("HTTP/1.1 {}\r\nCACHE-CONTROL: max-age = 1800\r\nEXT:\r\nLOCATION: {}\r\nSERVER: Linux UPnP/1.0 "
            "Sonos/83.1-61240 (ZPS31)\r\nST: {}\r\nUSN: uuid:RINCON_000000000AB101400::{}\r\n"
            "X-RINCON-HOUSEHOLD: Sonos_invented\r\n\r\n".format(status, location, st, st)).encode("ascii")


def at(hour, minute=0, day=3):
    """A local wall-clock moment of December 2026."""
    return time.mktime((2026, 12, day, hour, minute, 0, 0, 0, -1))


class FakeSpeakers(object):
    """Sonos players on the home network as sonos._http meets them: the Beam (a soundbar) and a One,
    which answers its EQ calls with a fault."""

    def __init__(self, night=0, speech=0):
        self.values = {sonos.NIGHT: night, sonos.SPEECH: speech}
        self.calls = []
        self.down = False

    def send(self, method, url, body=None, headers=None, timeout=None):
        if self.down:
            raise sonos.SonosError("no answer (timeout)")
        if method == "GET":
            self.calls.append(("GET", url))
            text = DESCRIPTION if url == BEAM else DESCRIPTION.replace("<roomName>Cine", "<roomName>Cocina")
            return 200, text.encode("utf-8")
        action = headers["SOAPACTION"].strip('"').rpartition("#")[2]
        text = body.decode("utf-8")
        kind = re.search(r"<EQType>([^<]*)</EQType>", text).group(1)
        self.calls.append((action, url, kind, text))
        if "192.0.2.11" in url:
            return 500, ('<s:Envelope xmlns:s="{}"><s:Body><s:Fault><faultcode>s:Client</faultcode><detail>'
                         '<UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>402</errorCode></UPnPError>'
                         '</detail></s:Fault></s:Body></s:Envelope>'.format(sonos.SOAP)).encode("utf-8")
        if action == "SetEQ":
            self.values[kind] = int(re.search(r"<DesiredValue>(\d+)</DesiredValue>", text).group(1))
            out = ""
        else:
            out = "<CurrentValue>{}</CurrentValue>".format(self.values[kind])
        return 200, ('<s:Envelope xmlns:s="{0}" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">'
                     '<s:Body><u:{1}Response xmlns:u="{2}">{3}</u:{1}Response></s:Body></s:Envelope>'
                     .format(sonos.SOAP, action, sonos.RENDERING, out)).encode("utf-8")

    def sets(self):
        return [(kind, re.search(r"<DesiredValue>(\d+)", text).group(1))
                for action, _, kind, text in (call for call in self.calls if call[0] == "SetEQ")]


BEAM_SPEAKER = sonos.describe(DESCRIPTION, BEAM)


# ----- finding it ----------------------------------------------------------------------------------

def test_a_zone_players_reply_gives_its_description_and_anything_else_nothing():
    assert sonos.location_of(reply(BEAM)) == BEAM
    assert sonos.location_of(reply(BEAM, st="upnp:rootdevice")) is None  # another search's
    assert sonos.location_of(reply(BEAM, status="404 Not Found")) is None
    assert sonos.location_of(reply("ftp://192.0.2.10/x")) is None
    assert b"ST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n" in sonos.search_message()


def test_the_search_sends_its_m_search_and_keeps_each_player_once_in_the_order_they_answered():
    class FakeSocket(object):
        def __init__(self):
            self.sent, self.closed = [], False
            self.replies = [reply(ONE), b"junk", reply(BEAM), reply(ONE), reply(BEAM, st="upnp:rootdevice")]

        def setsockopt(self, *args):
            pass

        def sendto(self, data, address):
            self.sent.append((data, address))

        def settimeout(self, seconds):
            pass

        def recvfrom(self, size):
            if not self.replies:
                raise sonos.socket.timeout()
            return self.replies.pop(0), ("192.0.2.1", 1900)

        def close(self):
            self.closed = True

    fake = FakeSocket()
    assert sonos.search(timeout=5, interfaces=(), make_socket=lambda: fake) == [ONE, BEAM]
    assert fake.sent == [(sonos.search_message(), sonos.SSDP)] * sonos.SEARCH_SENDS and fake.closed


def test_the_description_names_the_rendering_control_and_the_room():
    assert BEAM_SPEAKER == {"host": "192.0.2.10", "port": 1400, "control": "/MediaRenderer/RenderingControl/Control",
                            "scpd": "/xml/RenderingControl1.xml", "name": "Cine", "model": "Sonos Beam",
                            "udn": "uuid:RINCON_000000000AB101400"}
    no_renderer = re.sub(r"<device>\s*<deviceType>urn:schemas-upnp-org:device:MediaRenderer:1.*?</device>", "",
                         DESCRIPTION, flags=re.S)
    assert sonos.describe(no_renderer, BEAM) is None  # a Boost or a Bridge
    assert sonos.describe("<html>", BEAM) is None


def test_the_scpd_offers_geteq_and_seteq_as_called():
    assert sonos.check_scpd(SCPD) == []
    without_set = re.sub(r"<action>\s*<name>SetEQ</name>.*?</action>", "", SCPD, flags=re.S)
    assert sonos.check_scpd(without_set) == ["no action SetEQ"]
    renamed = SCPD.replace("<name>CurrentValue</name>", "<name>Value</name>")
    assert sonos.check_scpd(renamed) == ["GetEQ: no out argument CurrentValue"]


def test_find_takes_the_player_that_reads_night_mode_the_one_kept_first():
    fake = FakeSpeakers()
    assert sonos.find(send=fake.send, searcher=lambda: [ONE, BEAM]) == BEAM_SPEAKER  # the One is no soundbar
    second = dict(BEAM_SPEAKER, udn="uuid:RINCON_000000000AB201400")
    other = DESCRIPTION.replace("AB101400", "AB201400")

    def send(method, url, *args):
        return (200, other.encode("utf-8")) if method == "GET" and url == ONE.replace(".11", ".12") else \
            fake.send(method, url, *args)
    two = [BEAM, ONE.replace(".11", ".12")]
    assert sonos.find(second, send=send, searcher=lambda: two)["udn"] == second["udn"]
    assert sonos.find(send=fake.send, searcher=lambda: [BEAM], pause=lambda: True) is None


# ----- its calls -------------------------------------------------------------------------------------

def test_geteq_and_seteq_go_to_the_rendering_control_as_soap():
    fake = FakeSpeakers(night=1)
    assert sonos.get_eq(BEAM_SPEAKER, sonos.NIGHT, send=fake.send) == 1
    sonos.set_eq(BEAM_SPEAKER, sonos.SPEECH, True, send=fake.send)
    (get, url, kind, text), (put, _, put_kind, put_text) = fake.calls
    assert (get, url, kind) == ("GetEQ", "http://192.0.2.10:1400/MediaRenderer/RenderingControl/Control", "NightMode")
    assert "<u:GetEQ xmlns:u=\"urn:schemas-upnp-org:service:RenderingControl:1\"><InstanceID>0</InstanceID>" in text
    assert (put, put_kind) == ("SetEQ", "DialogLevel") and "<DesiredValue>1</DesiredValue>" in put_text
    assert fake.values[sonos.SPEECH] == 1


def test_a_fault_or_no_answer_is_an_error_with_upnps_code():
    with pytest.raises(sonos.SonosError) as fault:
        sonos.get_eq(dict(BEAM_SPEAKER, host="192.0.2.11"), sonos.NIGHT, send=FakeSpeakers().send)
    assert fault.value.code == "402"
    with pytest.raises(sonos.SonosError):
        sonos.answer(200, b"<html>", "GetEQ")
    with pytest.raises(sonos.SonosError):
        sonos.answer(200, b"<a><b/></a>", "GetEQ")  # no GetEQResponse


def test_what_the_service_keeps_comes_back(tmp_path):
    path = str(tmp_path / "service" / sonos.FILENAME)
    nights = sonos.Nights()
    nights.turned_on()
    sonos.save(path, BEAM_SPEAKER, nights)
    kept = sonos.load(path)
    assert kept["speaker"] == BEAM_SPEAKER and sonos.Nights(kept["nights"]).auto
    assert sonos.load(str(tmp_path / "none.json")) == {}
    assert sonos.nearby({"host": "127.0.0.1"}) and not sonos.nearby(BEAM_SPEAKER)


# ----- Modo noche automático -------------------------------------------------------------------------

def test_the_night_runs_from_23_to_7_local_time():
    assert [sonos.is_night(at(hour, minute)) for hour, minute in ((22, 59), (23, 0), (6, 59), (7, 0))] == \
        [False, True, True, False]
    assert sonos.next_morning(at(23, 30)) == at(7, 0, day=4)
    assert sonos.next_morning(at(2, 0)) == at(7, 0)


def test_a_film_at_night_turns_it_on_and_its_end_puts_it_back_but_the_next_episode_keeps_it():
    nights = sonos.Nights()
    assert nights.started("movie", at(23, 10), enabled=True) == "read"
    assert nights.found(False, at(23, 10)) == "set"
    nights.turned_on()
    nights.stopped(100.0)
    assert not nights.due(100.0 + sonos.PUT_BACK_AFTER - 1) and nights.due(100.0 + sonos.PUT_BACK_AFTER)
    assert nights.started("episode", at(0, 50), enabled=True) == "read"  # the next one, within the minute
    assert nights.found(True, at(0, 50)) is None and not nights.due(1000.0) and nights.auto
    nights.stopped(2000.0)
    assert nights.due(2000.0 + sonos.PUT_BACK_AFTER)
    nights.put_back()
    assert nights.kept() == {"auto": False, "held": 0.0}


def test_what_the_household_set_stays_theirs():
    on_already = sonos.Nights()
    assert on_already.started("movie", at(23, 30), enabled=True) == "read"
    assert on_already.found(True, at(23, 30)) is None
    on_already.stopped(0.0)
    assert not on_already.due(1e9)  # never put back: it was on before
    turned_off = sonos.Nights()
    turned_off.turned_on()
    turned_off.touched(False, at(23, 40))  # the panel's switch, at night
    assert turned_off.started("episode", at(0, 30, day=4), enabled=True) is None  # off until the morning
    assert turned_off.started("episode", at(23, 5, day=4), enabled=True) == "read"  # the next night
    elsewhere = sonos.Nights()
    elsewhere.turned_on()
    assert elsewhere.found(False, at(1, 0)) is None and not elsewhere.auto  # Sonos' app turned it off
    assert elsewhere.started("movie", at(2, 0), enabled=True) is None


def test_the_day_puts_back_what_the_night_left_and_nothing_else_starts_it():
    nights = sonos.Nights({"auto": True, "held": 0})  # Kodi ended at night with it on
    assert nights.started("movie", at(18, 0), enabled=True) == "back"
    assert sonos.Nights().started("movie", at(18, 0), enabled=True) is None
    assert sonos.Nights().started("movie", at(23, 30), enabled=False) is None
    assert sonos.Nights().started("musicvideo", at(23, 30), enabled=True) is None


# ----- the service, with stand-ins for Kodi ------------------------------------------------------------

@pytest.fixture
def service(monkeypatch, tmp_path):
    def load(android=True, speaker=BEAM_SPEAKER, night=0, speech=0, setting=False, home=None):
        fake = FakeSpeakers(night, speech)
        monkeypatch.setattr(sonos, "_http", fake.send)
        monkeypatch.setattr(sonos.find, "__defaults__", (None, fake.send, lambda: [ONE, BEAM], lambda: False))
        for function in (sonos.get_eq, sonos.set_eq):
            monkeypatch.setattr(function, "__defaults__", (fake.send, sonos.TIMEOUT))
        home = {} if home is None else home
        xbmc = types.ModuleType("xbmc")
        xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
        fake.logged = []
        xbmc.log = lambda message, level=1: fake.logged.append(message)
        kodicalls.install(xbmc, home, {"System.Platform.Android": android})
        xbmcvfs = types.ModuleType("xbmcvfs")
        xbmcvfs.translatePath = lambda path: str(tmp_path / Path(path).name)
        xbmcaddon = types.ModuleType("xbmcaddon")

        class Addon(object):
            def getSettingBool(self, key):
                assert key == "sonos_night"
                return setting
        xbmcaddon.Addon = Addon
        resources, lib = types.ModuleType("resources"), types.ModuleType("resources.lib")
        for name, module in (("xbmc", xbmc), ("xbmcvfs", xbmcvfs), ("xbmcaddon", xbmcaddon), ("resources", resources),
                             ("resources.lib", lib)):
            monkeypatch.setitem(sys.modules, name, module)
        kodicalls.load_nolock(monkeypatch, "service.kodyfin", lib)
        path = ROOT / "addons" / "service.kodyfin" / "resources" / "lib" / "sonosservice.py"
        spec = importlib.util.spec_from_file_location("sonosservice_under_test", path)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        if speaker:
            sonos.save(str(tmp_path / sonos.FILENAME), speaker, sonos.Nights())
        else:
            (tmp_path / sonos.FILENAME).unlink(missing_ok=True)
        bar = module.Soundbar()
        fake.home, fake.bar = home, bar
        return fake
    return load


def drain(bar):
    while not bar.jobs.empty():
        bar.do(*bar.jobs.get())


def test_the_panels_switch_flips_at_once_and_the_speaker_follows(service):
    fake = service(speech=1)
    assert kodicalls.own(fake.home) == {"kodyfin.sonos": "1"}  # the rows show from the speaker kept
    fake.bar.on_notification("service.kodyfin", "Other.sonos.read", None)
    drain(fake.bar)
    assert kodicalls.own(fake.home) == {"kodyfin.sonos": "1", "kodyfin.sonos.speech": "1"}
    fake.bar.on_notification("service.kodyfin", "Other.sonos.night", None)
    assert fake.home["kodyfin.sonos.night"] == "1"  # before any request
    fake.bar.on_notification("service.kodyfin", "Other.sonos.read", None)  # a read meanwhile leaves it alone
    fake.bar.jobs.queue.rotate(1)
    drain(fake.bar)
    assert fake.sets() == [("NightMode", "1")] and fake.home["kodyfin.sonos.night"] == "1"
    fake.bar.on_notification("service.kodyfin", "Other.sonos.speech", None)
    drain(fake.bar)
    assert fake.sets()[-1] == ("DialogLevel", "0") and "kodyfin.sonos.speech" not in fake.home


def test_on_the_pc_a_speaker_on_the_network_is_only_read(service):
    fake = service(android=False)
    fake.bar.on_notification("service.kodyfin", "Other.sonos.night", None)
    assert fake.home["kodyfin.sonos.night"] == "1"  # flipped at once, as anywhere
    drain(fake.bar)
    assert fake.sets() == [] and "kodyfin.sonos.night" not in fake.home  # the speaker's own value again
    dry = service(home={"kodyfin.dryrun": "1"})
    dry.bar.on_notification("service.kodyfin", "Other.sonos.speech", None)
    drain(dry.bar)
    assert dry.sets() == []


def test_a_speaker_gone_takes_its_rows_and_a_search_finds_it(service):
    fake = service()
    fake.down = True
    fake.bar.do("read")
    assert "kodyfin.sonos" not in fake.home and fake.bar.look_at is not None
    fake.down = False
    fake.bar.look()
    assert fake.home["kodyfin.sonos"] == "1" and fake.bar.speaker == BEAM_SPEAKER
    nobody = service(speaker=None)
    assert "kodyfin.sonos" not in nobody.home
    nobody.down = True
    nobody.bar.look()
    assert nobody.bar.speaker is None and nobody.bar.look_at > time.monotonic() + 60
    nobody.down = False
    nobody.bar.look()  # the One answers too, but only the Beam reads Night mode
    assert nobody.bar.speaker == BEAM_SPEAKER and nobody.home["kodyfin.sonos"] == "1"
    assert sonos.load(nobody.bar.path)["speaker"] == BEAM_SPEAKER


def test_a_film_at_night_turns_night_mode_on_and_puts_it_back_after(service):
    fake = service(setting=True)
    fake.bar.do("start", "movie", at(23, 15))
    assert fake.sets() == [("NightMode", "1")] and fake.home["kodyfin.sonos.night"] == "1"
    assert sonos.load(fake.bar.path)["nights"]["auto"]
    fake.bar.do("stop", 50.0)
    assert fake.bar.nights.due(50.0 + sonos.PUT_BACK_AFTER)
    fake.bar.put_back()
    assert fake.sets()[-1] == ("NightMode", "0") and "kodyfin.sonos.night" not in fake.home
    assert not sonos.load(fake.bar.path)["nights"]["auto"]
    off = service(setting=False)
    off.bar.do("start", "movie", at(23, 15))
    assert off.sets() == []
