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
    # The box's colour and opacity show only once Kodi has a box
    box = keys.index("subtitles.backgroundtype")
    assert box < keys.index("subtitles.bgcolorpick") and box < keys.index("subtitles.bgopacity")
    values = dict(kodisettings.SUBTITLES)
    assert values["locale.subtitlelanguage"] == "forced_only"
    assert values["subtitles.backgroundtype"] == 3


def test_the_subtitle_search_starts_with_opensubtitles_and_spanish():
    search = dict(kodisettings.SUBTITLE_SEARCH)
    assert search["subtitles.movie"] == search["subtitles.tv"] == kodisettings.SUBTITLE_SERVICE
    assert kodisettings.SUBTITLE_SERVICE == "service.subtitles.opensubtitles-com"
    assert search["subtitles.languages"][0] == "Spanish"

