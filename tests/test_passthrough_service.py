"""Passthrough per track, service.kodyfin's side (resources/lib/passthrough.py), run with stand-ins for
Kodi: tonight's AC3 2.0 at 44.1 kHz, a 5.1 film, an episode switch, one track, a pick mid-film, the
PC, and what is put back when nothing plays or the service starts."""

import importlib.util
import json
import sys
import types
from pathlib import Path

import kodicalls
import pytest

from kodyfin import passthrough as rule

ROOT = Path(__file__).resolve().parent.parent
SERVICE = ROOT / "addons" / "service.kodyfin" / "resources" / "lib" / "passthrough.py"
AC3, EAC3, DTS, DTSHD = ("audiooutput.ac3passthrough", "audiooutput.eac3passthrough", "audiooutput.dtspassthrough",
                         "audiooutput.dtshdpassthrough")


class FakeKodi(object):
    """Kodi as the service sees it: its settings, what the player says, and every request."""

    def __init__(self, major=22):
        self.settings = {rule.MASTER: True, AC3: True, EAC3: True, DTS: True, DTSHD: False,
                         "audiooutput.truehdpassthrough": False}
        self.labels = {"System.BuildVersion": "{}.0 ({}.0.0) Git:x".format(major, major),
                       "Player.Process(audiodecoder)": "unknown", "Player.Process(audiosamplerate)": "0"}
        self.passing = False
        self.batches = []
        self.sets = []

    def rpc(self, method, params=None):
        if method == "Settings.GetSettingValue":
            value = self.settings.get(params["setting"])
            return None if value is None else {"value": value}
        if method == "Settings.SetSettingValue":
            if self.settings.get(params["setting"]) is None:
                return None  # Kodi refuses a setting it hides
            self.settings[params["setting"]] = params["value"]
            self.sets.append((params["setting"], params["value"]))
            return True
        raise AssertionError(method)

    def sound(self, decoder, rate, passing):
        """The track's sound starts: what Kodi then tells."""
        self.labels["Player.Process(audiodecoder)"] = decoder
        self.labels["Player.Process(audiosamplerate)"] = rate
        self.passing = passing

    def execute(self, text):
        requests = json.loads(text)
        self.batches.append([(request["method"], request["params"]) for request in requests])
        self.sound("unknown", "0", self.passing)  # the track opens again: Kodi forgets its decoder
        return json.dumps([{"id": request["id"], "jsonrpc": "2.0", "result": "OK"} for request in requests])


class FakePlayer(object):
    def __init__(self):
        self.position = 10.0

    def getTime(self):
        return self.position


@pytest.fixture
def kodi(monkeypatch, tmp_path):
    fake = FakeKodi()
    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
    # Player.Passthrough through XBMC.GetInfoBooleans (resources/lib/nolock.py), the batches the service
    # sends to the stand-in
    kodicalls.install(xbmc, {}, lambda condition: fake.passing if condition == "Player.Passthrough" else False,
                      labels=fake.labels, rpc=fake.execute)
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / Path(path).name)
    resources, lib = types.ModuleType("resources"), types.ModuleType("resources.lib")
    for name, module in (("xbmc", xbmc), ("xbmcvfs", xbmcvfs), ("resources", resources), ("resources.lib", lib)):
        monkeypatch.setitem(sys.modules, name, module)
    kodicalls.load_nolock(monkeypatch, "service.kodyfin", lib)
    spec = importlib.util.spec_from_file_location("passthrough_under_test", SERVICE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    monkeypatch.setattr(rule, "SETTLE", 0.0)
    fake.module = module
    fake.logged = []
    fake.marker = tmp_path / rule.MARKER
    fake.player = FakePlayer()
    fake.make = lambda: module.Passthrough(fake.rpc, lambda message, level=1: fake.logged.append(message))
    return fake


def state(index, tracks, subtitle=None, shown=False):
    """Kodi's streams as NowPlaying reads them: tracks is [(codec, channels)], index the one in use."""
    streams = [{"index": n, "codec": codec, "channels": channels} for n, (codec, channels) in enumerate(tracks)]
    return {"currentaudiostream": streams[index], "audiostreams": streams, "currentsubtitle": subtitle,
            "subtitleenabled": shown}


def run(kodi, passthrough, now, seconds=2.0):
    """Ticks while playback runs on (half a second each)."""
    for _ in range(int(seconds * 2) + 1):
        passthrough.tick(now, 1, kodi.player)
        kodi.player.position += 0.5


def test_tonights_film_is_decoded_and_its_track_opens_again_on_kodi_22(kodi):
    passthrough = kodi.make()
    now = state(0, [("ac3", 2), ("ac3", 6)])
    passthrough.tick(now, 1, kodi.player)  # the file's first look: its sound has not started
    assert kodi.settings[AC3] is False  # stereo: decoded, before Kodi's display reset
    assert json.loads(kodi.marker.read_text()) == {"off": [AC3]}
    kodi.sound("pt-ac3", "44.100", passing=True)  # no display reset: Kodi kept passing it
    run(kodi, passthrough, now)
    assert kodi.batches == [[("Player.SetAudioStream", {"playerid": 1, "stream": 1}),
                             ("Player.SetAudioStream", {"playerid": 1, "stream": 0})]]
    kodi.sound("ff-ac3", "44.100", passing=False)
    run(kodi, passthrough, now)
    assert len(kodi.batches) == 1
    assert kodi.logged[-1] == "audio: ac3 2ch 44100 Hz decoded (passthrough only for multichannel at 48 kHz) · ff-ac3"
    passthrough.idle(switching=False)  # playback stops
    assert kodi.settings[AC3] is True
    assert not kodi.marker.exists()


def test_no_reopen_when_kodi_followed_the_setting_at_its_display_reset(kodi):
    passthrough = kodi.make()
    now = state(0, [("ac3", 2)])
    passthrough.tick(now, 1, kodi.player)
    kodi.sound("pt-ac3", "44100", passing=False)  # decoded since the reset; the name is the start's
    run(kodi, passthrough, now)
    assert kodi.batches == []
    assert kodi.logged[-1] == ("audio: ac3 2ch 44100 Hz decoded (passthrough only for multichannel at 48 kHz) · "
                               "pt-ac3 as it started")


def test_a_51_film_at_48_khz_passes_untouched(kodi):
    passthrough = kodi.make()
    now = state(0, [("eac3", 6)])
    passthrough.tick(now, 1, kodi.player)
    kodi.sound("pt-eac3", "48.000", passing=True)
    run(kodi, passthrough, now)
    assert kodi.sets == [] and kodi.batches == []
    assert kodi.logged == ["audio: eac3 6ch 48000 Hz passthrough · pt-eac3"]
    assert not kodi.marker.exists()


def test_a_multichannel_track_at_441_khz_is_decoded_once_kodi_tells_its_rate(kodi):
    passthrough = kodi.make()
    now = state(0, [("ac3", 6), ("aac", 2)])
    passthrough.tick(now, 1, kodi.player)
    assert kodi.sets == []  # taken as 48 kHz until Kodi says
    kodi.sound("pt-ac3", "44.100", passing=True)
    run(kodi, passthrough, now)
    assert kodi.settings[AC3] is False
    assert kodi.batches and kodi.batches[0][1] == ("Player.SetAudioStream", {"playerid": 1, "stream": 0})
    run(kodi, passthrough, now)  # the rate stays known while the track opens again: AC3 stays off
    assert kodi.settings[AC3] is False


def test_the_next_episode_keeps_the_setting_and_its_track_opens_as_it_should(kodi):
    passthrough = kodi.make()
    stereo = state(0, [("ac3", 2)])
    passthrough.tick(stereo, 1, kodi.player)
    kodi.sound("ff-ac3", "44100", passing=False)
    run(kodi, passthrough, stereo)
    passthrough.idle(switching=True)  # between the two files, the next one on its way
    assert kodi.settings[AC3] is False
    passthrough.forget()  # the next file begins, opened with AC3 off: decoded, as it should
    kodi.sound("unknown", "0", passing=False)
    passthrough.tick(stereo, 1, kodi.player)
    kodi.sound("ff-ac3", "44100", passing=False)
    run(kodi, passthrough, stereo)
    assert kodi.batches == [] and kodi.settings[AC3] is False


def test_a_51_episode_after_a_stereo_one_gets_its_setting_back_and_opens_again(kodi):
    passthrough = kodi.make()
    passthrough.tick(state(0, [("ac3", 2)]), 1, kodi.player)
    passthrough.forget()  # the next episode began while the last one played: AC3 was off as it opened
    surround = state(0, [("ac3", 6), ("ac3", 2)])
    passthrough.tick(surround, 1, kodi.player)
    assert kodi.settings[AC3] is True
    kodi.sound("ff-ac3", "48000", passing=False)
    run(kodi, passthrough, surround)
    assert kodi.batches == [[("Player.SetAudioStream", {"playerid": 1, "stream": 1}),
                             ("Player.SetAudioStream", {"playerid": 1, "stream": 0})]]
    assert not kodi.marker.exists()


def test_one_track_on_kodi_22_cannot_open_again_and_says_so(kodi):
    passthrough = kodi.make()
    now = state(0, [("ac3", 2)])
    passthrough.tick(now, 1, kodi.player)
    kodi.sound("pt-ac3", "44100", passing=True)
    run(kodi, passthrough, now)
    assert kodi.batches == []
    assert kodi.logged[-1] == ("audio: ac3 2ch 44100 Hz passed through (passthrough only for multichannel at 48 kHz), "
                               "and Kodi 22 cannot open its only track again · pt-ac3")


def test_kodi_21_opens_the_track_again_by_itself(kodi):
    kodi.labels["System.BuildVersion"] = "21.2 (21.2.0) Git:x"
    passthrough = kodi.make()
    now = state(0, [("ac3", 2)])
    passthrough.tick(now, 1, kodi.player)
    kodi.sound("pt-ac3", "44100", passing=True)
    run(kodi, passthrough, now)
    assert kodi.batches == [[("Player.SetAudioStream", {"playerid": 1, "stream": 0})]]


def test_a_resumes_seek_does_not_count_as_playing(kodi):
    passthrough = kodi.make()
    now = state(0, [("ac3", 2), ("ac3", 6)])
    passthrough.tick(now, 1, kodi.player)
    kodi.sound("pt-ac3", "44100", passing=True)
    passthrough.tick(now, 1, kodi.player)  # at 0, paused: the display lost, or JellyCon's resume
    passthrough.tick(now, 1, kodi.player)
    kodi.player.position += 1500  # the resume's seek
    passthrough.tick(now, 1, kodi.player)
    assert kodi.batches == []  # not yet: Kodi may still follow at its display reset
    kodi.passing = False  # it did
    run(kodi, passthrough, now)
    assert kodi.batches == []
    assert "decoded (" in kodi.logged[-1]


def test_a_track_opens_again_only_once(kodi):
    passthrough = kodi.make()
    now = state(0, [("ac3", 2), ("ac3", 6)])
    passthrough.tick(now, 1, kodi.player)
    kodi.sound("pt-ac3", "44100", passing=True)
    run(kodi, passthrough, now)
    kodi.sound("pt-ac3", "44100", passing=True)  # Kodi passed it again
    run(kodi, passthrough, now, seconds=4)
    assert len(kodi.batches) == 1
    assert "though opened again" in kodi.logged[-1]


def test_a_track_picked_mid_film_gets_its_settings_before_the_switch(kodi):
    passthrough = kodi.make()
    surround = state(0, [("eac3", 6), ("ac3", 2)])
    passthrough.tick(surround, 1, kodi.player)
    kodi.sound("pt-eac3", "48000", passing=True)
    run(kodi, passthrough, surround)
    assert passthrough.prepare(surround["audiostreams"][1])  # the panel's pick: Spanish AC3 2.0
    assert kodi.settings[AC3] is False
    picked = state(1, [("eac3", 6), ("ac3", 2)])
    kodi.sound("unknown", "0", passing=False)
    passthrough.tick(picked, 1, kodi.player)
    kodi.sound("ff-ac3", "44100", passing=False)
    run(kodi, passthrough, picked)
    assert kodi.batches == []
    assert passthrough.prepare(surround["audiostreams"][0])  # back to E-AC3: AC3, needed by none, back on
    assert kodi.settings[AC3] is True and not kodi.marker.exists()
    assert not passthrough.prepare(surround["audiostreams"][0])
    assert passthrough.prepare(None) is False


def test_the_pcs_test_video_is_left_to_kodi(kodi):
    passthrough = kodi.make()
    now = state(0, [("pcm_s16le", 6), ("pcm_s16le", 2)])
    kodi.rpc = None  # not a single request about settings
    passthrough.rpc = lambda *args: pytest.fail("no setting is asked about")
    passthrough.tick(now, 1, kodi.player)
    kodi.sound("pcm", "8.000", passing=False)
    run(kodi, passthrough, now)
    assert kodi.batches == []
    assert kodi.logged == ["audio: pcm_s16le 6ch 8000 Hz left to Kodi, not a format it passes · pcm"]
    passthrough.idle(switching=False)


def test_nothing_is_set_off_where_kodi_passes_nothing(kodi):
    kodi.settings[rule.MASTER] = False
    passthrough = kodi.make()
    now = state(0, [("ac3", 2)])
    passthrough.tick(now, 1, kodi.player)
    kodi.sound("ff-ac3", "44100", passing=False)
    run(kodi, passthrough, now)
    assert kodi.sets == [] and kodi.batches == []
    assert not kodi.marker.exists()


def test_the_services_start_puts_back_what_a_run_left_off(kodi):
    kodi.settings[AC3] = False
    kodi.marker.write_text(json.dumps({"off": [AC3]}))
    passthrough = kodi.make()  # Kodi ended while a stereo film played
    passthrough.idle(switching=False)  # nothing plays at the start
    assert kodi.settings[AC3] is True
    assert not kodi.marker.exists()
    assert kodi.logged == ["audio: ac3 passthrough back on (nothing plays)"]


def test_a_setting_kodi_hides_meanwhile_stays_in_the_marker(kodi):
    kodi.marker.write_text(json.dumps({"off": [AC3]}))
    kodi.settings[AC3] = None  # passthrough turned off by hand: its formats hide
    passthrough = kodi.make()
    passthrough.idle(switching=False)
    passthrough.idle(switching=False)  # tried once per stop
    assert json.loads(kodi.marker.read_text()) == {"off": [AC3]}
    assert kodi.sets == []


def test_the_service_taking_over_mid_film_keeps_what_is_off(kodi):
    kodi.settings[AC3] = False
    kodi.marker.write_text(json.dumps({"off": [AC3]}))
    passthrough = kodi.make()  # the service updated while the stereo film plays
    now = state(0, [("ac3", 2)])
    kodi.sound("ff-ac3", "44100", passing=False)
    run(kodi, passthrough, now)
    assert kodi.sets == [] and kodi.batches == []
    assert kodi.settings[AC3] is False


def test_the_marker_is_written_before_a_setting_goes_off(kodi):
    seen = []

    def rpc(method, params=None):
        if method == "Settings.SetSettingValue" and params["value"] is False:
            seen.append(json.loads(kodi.marker.read_text()) if kodi.marker.exists() else None)
        return kodi.rpc(method, params)
    passthrough = kodi.make()
    passthrough.rpc = rpc
    passthrough.tick(state(0, [("ac3", 2)]), 1, kodi.player)
    assert seen == [{"off": [AC3]}]  # Kodi ending at that moment still finds it put back
