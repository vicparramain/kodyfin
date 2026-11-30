import random
from pathlib import Path

from kodyfin import kodisettings

SKIN_FONTS = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "fonts"


def test_the_subtitle_font_ships_with_the_skin():
    font = SKIN_FONTS / kodisettings.SUBTITLE_FONT
    assert font.exists()
    # Its family, as Kodi lists user fonts and libass finds them: the TrueType name table's
    # family name (id 1), in UTF-16 for Windows
    assert "Inter".encode("utf-16-be") in font.read_bytes()
    assert dict(kodisettings.SUBTITLES)["subtitles.fontname"] == "Inter"


def test_a_setting_comes_after_the_one_it_depends_on():
    keys = [key for key, _ in kodisettings.SUBTITLES]
    assert len(keys) == len(set(keys))
    # The shadow's opacity and size show only once Kodi draws a shadow
    shadow = keys.index("subtitles.backgroundtype")
    assert shadow < keys.index("subtitles.shadowopacity") and shadow < keys.index("subtitles.shadowsize")
    values = dict(kodisettings.SUBTITLES)
    assert values["locale.subtitlelanguage"] == "forced_only"
    assert values["subtitles.backgroundtype"] == 1 and "subtitles.bgopacity" not in values
    # Passthrough on before its formats; DTS-HD off before DTS, whose being off hides it
    keys = [key for key, _ in kodisettings.PASSTHROUGH]
    assert keys[0] == "audiooutput.passthrough"
    assert keys.index("audiooutput.dtshdpassthrough") < keys.index("audiooutput.dtspassthrough")
    # The web server's password before the server: Kodi refuses to start it without one
    keys = [key for key, _ in kodisettings.web("k7vq-m3xd-9ptr-w2hf")]
    assert keys.index("services.webserverpassword") < keys.index("services.webserver")


def test_the_soundbar_gets_what_the_streamer_passes():
    values = dict(kodisettings.PASSTHROUGH)
    assert values["audiooutput.passthrough"] and values["audiooutput.ac3passthrough"]
    assert values["audiooutput.eac3passthrough"]
    # Kodi 22 turns these on by default; the Streamer decodes TrueHD and DTS-HD to PCM whatever the
    # app, and Samsung TVs pass no DTS over (e)ARC, so Kodi decodes them all
    assert values["audiooutput.truehdpassthrough"] is False and values["audiooutput.dtshdpassthrough"] is False
    assert values["audiooutput.dtspassthrough"] is False and "audiooutput.dtshdcorefallback" not in values
    # What Kodi decodes leaves as 5.1 (AE_CH_LAYOUT_5_1), not Kodi's default stereo downmix
    assert values["audiooutput.channels"] == 8
    assert ("videoplayer.usedisplayasclock", False) in kodisettings.DISPLAY
    assert kodisettings.ANDROID_ONLY == ("passthrough",)


def test_the_passthrough_device_is_kodis_iec_packer_when_listed():
    iec, raw = "AUDIOTRACK:AudioTrack (IEC)", "AUDIOTRACK:AudioTrack (RAW)"
    assert kodisettings.passthrough_device([raw, iec], "AUDIOTRACK:Default") == iec
    assert kodisettings.passthrough_device([raw], "AUDIOTRACK:Default") == raw
    assert kodisettings.passthrough_device([iec, raw], iec) is None  # already
    assert kodisettings.passthrough_device(["WASAPI:default"], "WASAPI:default") is None
    assert kodisettings.passthrough_device([], "") is None


def test_the_cache_follows_the_memory():
    assert kodisettings.cache_size(3802) == 192  # the Streamer: 4 GB
    assert kodisettings.cache_size(1850) == 192  # a 2 GB device reports about 1.8 GB
    assert kodisettings.cache_size(1400) == 128
    assert kodisettings.cache_size(900) == 64
    assert kodisettings.cache_size(None) == 192
    values = dict(kodisettings.cache(3802))
    # Sizes Kodi 21 and 22 both list (ServicesSettings.cpp); 0 would cache whole files to disk
    assert values["filecache.memorysize"] in (16, 20, 24, 32, 48, 64, 96, 128, 192, 256, 384, 512, 768, 1024)
    assert 150 <= values["filecache.memorysize"] <= 200
    assert values["filecache.readfactor"] == 0 and values["filecache.buffermode"] == 4


def test_kodis_memory_label_reads_in_mb():
    assert kodisettings.total_memory_mb("3802MB") == 3802
    assert kodisettings.total_memory_mb("1,8GB") == 1843
    assert kodisettings.total_memory_mb(" 2 GB ") == 2048
    assert kodisettings.total_memory_mb("") is None
    assert kodisettings.total_memory_mb("busy") is None


def test_a_refresh_change_waits_a_second_and_a_half():
    values = dict(kodisettings.DISPLAY)
    assert values["videoplayer.adjustrefreshrate"] == 2  # on start and stop
    assert values["videoscreen.delayrefreshchange"] == 15  # tenths of a second, 1 to 2 s approved


def test_seek_sounds_lists_and_screensaver():
    assert dict(kodisettings.SEEK)["videoplayer.seeksteps"] == [-10, 10]
    assert dict(kodisettings.SOUNDS) == {"audiooutput.guisoundmode": 0, "audiooutput.streamnoise": False}
    assert dict(kodisettings.LISTS) == {"filelists.showparentdiritems": False}
    assert dict(kodisettings.SCREENSAVER)["screensaver.mode"] == "screensaver.kodyfin"
    assert dict(kodisettings.SCREENSAVER)["screensaver.time"] == 5
    for group in kodisettings.GROUPS:
        assert group in kodisettings.FIXED or group in ("cache", "passthrough", "addons")


def test_other_addons_settings():
    jellycon = dict(kodisettings.JELLYCON_SETTINGS)
    for skipper in ("intro", "credit", "recap", "commercial", "preview"):
        assert jellycon[skipper + "_skipper_action"] == "2"
    assert jellycon["promptPlayNextEpisodePercentage"] == "100"
    assert jellycon["websocket_enabled"] == "false" and jellycon["cacheImagesOnScreenSaver"] == "false"
    youtube = dict(kodisettings.YOUTUBE_SETTINGS)
    assert youtube["kodion.setup_wizard"] == "false"
    # Above any release date YouTube compares it with (7.4.4: 1767970800)
    assert int(youtube["kodion.setup_wizard.forced_runs"]) == 2 ** 31 - 1 > 1767970800
    assert kodisettings.OPENSUBTITLES_USER == "OSuser" and kodisettings.OPENSUBTITLES_PASSWORD == "OSpass"


def test_passwords():
    for weak in ("", "kodi", "0000", "abcdef", "aaaaaaaaaaaaaaaaaaaa", "kodikodi1234", "Password12"):
        assert not kodisettings.strong(weak), weak
    for good in ("k7vq-m3xd-9ptr-w2hf", "Tr0ub4dor&3xy", "correct horse battery staple"):
        assert kodisettings.strong(good), good
    rng = random.Random(7)
    for _ in range(200):
        password = kodisettings.new_password(rng.choice)
        assert kodisettings.strong(password)
        groups = password.split("-")
        assert len(groups) == 4 and all(len(group) == 4 for group in groups)
        assert not set(password) - set(kodisettings.PASSWORD_LETTERS + "-")
    # A choice that only gives one letter cannot make a strong password: it tries again
    letters = iter("a" * 16 + "abcdefghjkmnpqrs")
    assert kodisettings.new_password(lambda _: next(letters)) == "abcd-efgh-jkmn-pqrs"


def test_the_subtitle_search_starts_with_opensubtitles_and_spanish():
    search = dict(kodisettings.SUBTITLE_SEARCH)
    assert search["subtitles.movie"] == search["subtitles.tv"] == kodisettings.SUBTITLE_SERVICE
    assert kodisettings.SUBTITLE_SERVICE == "service.subtitles.opensubtitles-com"
    assert search["subtitles.languages"][0] == "Spanish"
    # applied with the subtitles group, the account's add-on the same
    assert all(setting in kodisettings.FIXED["subtitles"] for setting in kodisettings.SUBTITLE_SEARCH)
    assert kodisettings.OPENSUBTITLES == kodisettings.SUBTITLE_SERVICE
