"""Passthrough per track, the rule (kodyfin.passthrough): a multichannel track at 48 kHz passes, the
rest is decoded; the settings it sets and puts back, and how a track opens again."""

from kodyfin import passthrough as rule

AC3, EAC3, DTS, DTSHD = ("audiooutput.ac3passthrough", "audiooutput.eac3passthrough", "audiooutput.dtspassthrough",
                         "audiooutput.dtshdpassthrough")


def test_each_codec_kodi_names_has_the_settings_kodi_checks():
    assert rule.settings_for("ac3") == (AC3,)
    assert rule.settings_for("eac3") == rule.settings_for("eac3_ddp_atmos") == (EAC3,)
    assert rule.settings_for("truehd") == rule.settings_for("truehd_atmos") == ("audiooutput.truehdpassthrough",)
    for name in ("dts", "dca", "dts_es", "dts_96_24", "DTS"):  # dca: Kodi 21's name
        assert rule.settings_for(name) == (DTS,)
    for name in ("dtshd_ma", "dtshd_ma_x", "dtshd_ma_x_imax", "dtshd_hra"):  # as DTS-HD, else its core
        assert rule.settings_for(name) == (DTSHD, DTS)
    for name in ("aac", "aac_lc", "pcm_s16le", "flac", "mlp", "opus", "", None):
        assert rule.settings_for(name) == ()


def test_only_multichannel_at_48_khz_passes():
    assert rule.decide("eac3", 6, 48000).passes
    assert rule.decide("eac3_ddp_atmos", 8, 48000).passes
    assert rule.decide("dts", 6, 48000).passes
    assert not rule.decide("ac3", 2, 44100).passes  # tonight's film: short silences when passed
    assert not rule.decide("ac3", 2, 48000).passes  # stereo gains nothing
    assert not rule.decide("ac3", 1, 48000).passes
    assert not rule.decide("ac3", 6, 44100).passes
    assert not rule.decide("dts", 6, 44100).passes
    assert not rule.decide("truehd", 8, 96000).passes


def test_a_rate_not_known_yet_counts_as_48_khz_but_stereo_is_decoded_at_once():
    assert rule.decide("ac3", 6).passes
    assert not rule.decide("ac3", 2).passes
    assert rule.decide("ac3", 2).settings == (AC3,)


def test_nothing_to_decide_for_a_codec_kodi_never_passes_or_unknown_channels():
    assert rule.decide("aac", 6, 48000) is None
    assert rule.decide("pcm_s16le", 6, 8000) is None  # the PC's test video
    assert rule.decide("ac3", 0, 48000) is None
    assert rule.decide("ac3", None) is None


def test_a_track_that_may_not_pass_sets_off_its_settings_that_are_on():
    decision = rule.decide("ac3", 2, 44100)
    assert rule.plan(decision, {AC3: True}, set()) == ([AC3], [])
    assert rule.plan(decision, {AC3: False}, {AC3}) == ([], [])  # already off: kept off
    assert rule.plan(decision, {AC3: None}, set()) == ([], [])  # hidden here: nothing to set


def test_what_the_service_set_off_goes_back_when_no_track_needs_it():
    passes = rule.decide("ac3", 6, 48000)
    assert rule.plan(passes, {AC3: False}, {AC3}) == ([], [AC3])
    other = rule.decide("eac3", 2, 48000)  # off for E-AC3; AC3, off for the last track, back on
    assert rule.plan(other, {EAC3: True, AC3: False}, {AC3}) == ([EAC3], [AC3])
    assert rule.plan(None, {AC3: False, DTS: False}, {AC3, DTS}) == ([], [AC3, DTS])  # nothing plays
    assert rule.plan(None, {}, set()) == ([], [])


def test_only_what_the_service_set_off_is_ever_turned_on():
    decision = rule.decide("eac3", 6, 48000)
    assert rule.plan(decision, {EAC3: False}, set()) == ([], [])  # off by hand: left so


def test_a_dts_hd_track_is_decoded_only_with_its_core_off_too():
    decision = rule.decide("dtshd_ma", 2, 48000)
    assert rule.plan(decision, {DTSHD: False, DTS: True}, set()) == ([DTS], [])
    assert not rule.ready(decision, {DTSHD: False, DTS: True})
    assert rule.ready(decision, {DTSHD: False, DTS: False})
    assert rule.ready(rule.decide("eac3", 6, 48000), {EAC3: True})


def test_a_track_opens_again_when_kodi_did_not_follow_the_rule():
    decode, passes = rule.decide("ac3", 2, 44100), rule.decide("ac3", 6, 48000)
    assert rule.needs_reopen(decode, passing=True, opened_off=set())  # tonight
    assert not rule.needs_reopen(decode, passing=False, opened_off={AC3})
    # Decoded because the service held AC3 off as it opened (the episode before was stereo)
    assert rule.needs_reopen(passes, passing=False, opened_off={AC3})
    # Decoded with nothing held off: the device or Kodi's settings, nothing to fix (the PC)
    assert not rule.needs_reopen(passes, passing=False, opened_off=set())
    assert not rule.needs_reopen(passes, passing=False, opened_off={EAC3})
    assert not rule.needs_reopen(passes, passing=True, opened_off=set())
    assert not rule.needs_reopen(None, passing=True, opened_off=set())


def test_kodi_21_opens_the_same_track_again():
    assert rule.reopen_calls(21, 1, 0, [0, 1]) == [("Player.SetAudioStream", {"playerid": 1, "stream": 0})]
    assert rule.reopen_calls(21, 1, 0, [0]) == [("Player.SetAudioStream", {"playerid": 1, "stream": 0})]


def test_kodi_22_goes_to_another_track_and_back_in_one_batch():
    assert rule.reopen_calls(22, 1, 1, [0, 1, 2]) == [
        ("Player.SetAudioStream", {"playerid": 1, "stream": 0}), ("Player.SetAudioStream", {"playerid": 1, "stream": 1})]
    assert rule.reopen_calls(22, 1, 0, [0, 1]) == [
        ("Player.SetAudioStream", {"playerid": 1, "stream": 1}), ("Player.SetAudioStream", {"playerid": 1, "stream": 0})]
    assert rule.reopen_calls(0, 1, 0, [0, 1])[0][1]["stream"] == 1  # version unread: as 22
    assert rule.reopen_calls(22, 1, 0, [0]) is None  # one track: Kodi 22 cannot
    assert rule.reopen_calls(22, 1, 0, []) is None


def test_a_forced_subtitle_is_put_back_after_the_two_switches():
    forced = {"index": 1, "isforced": True}
    shown = rule.reopen_calls(22, 1, 0, [0, 1], forced, subtitle_on=True)
    assert shown[-1] == ("Player.SetSubtitle", {"playerid": 1, "subtitle": 1, "enable": True})
    hidden = rule.reopen_calls(22, 1, 0, [0, 1], forced, subtitle_on=False)
    assert hidden[-1] == ("Player.SetSubtitle", {"playerid": 1, "subtitle": "off"})
    assert len(rule.reopen_calls(22, 1, 0, [0, 1], {"index": 0, "isforced": False}, True)) == 2


def test_kodis_labels_are_read_as_numbers():
    assert rule.sample_rate("44.100") == 44100  # Spanish grouping
    assert rule.sample_rate("48,000") == 48000
    assert rule.sample_rate("48000") == 48000
    assert rule.sample_rate("0") is None
    assert rule.sample_rate("") is None
    assert rule.sample_rate(None) is None
    assert rule.kodi_major("22.0-RC2 (22.0.0) Git:20251127-abcdef") == 22
    assert rule.kodi_major("21.2 (21.2.0) Git:20250105-ghijk") == 21
    assert rule.kodi_major("") == 0
    assert rule.started("pt-ac3") and rule.started("ff-ac3")
    assert not rule.started("unknown") and not rule.started("")
    assert rule.describe("ac3", 2, 44100) == "ac3 2ch 44100 Hz"
    assert rule.describe("ac3", 2) == "ac3 2ch"
    assert rule.short(AC3) == "ac3"


def test_the_marker_keeps_only_settings_the_service_may_set():
    assert rule.marked(rule.marker({AC3, DTS})) == {AC3, DTS}
    assert rule.marker({DTS, AC3}) == {"off": [AC3, DTS]}
    assert rule.marked({"off": [AC3, "audiooutput.passthrough", "screensaver.mode"]}) == {AC3}
    assert rule.marked(None) == set()
    assert rule.marked({"off": "nope"}) == set()
