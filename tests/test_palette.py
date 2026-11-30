"""The looks (kodyfin.palette, the skin's colors/*.xml): every theme loads as Kodi loads it, over
colors/defaults.xml, and what the skin draws on what reads in every mode and accent. WCAG's ratios:
4.5:1 for text, 3:1 for large text (row titles, headings, the display font) and for graphics that
mean something (the focus against its surroundings, progress, a switch, a swatch).

(tests/test_themes.py is the AI's themed rows of Inicio, kodyfin.themes.)"""

import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

from kodyfin import palette, preferences

COLORS = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "colors"
TEXT, LARGE, GRAPHIC = 4.5, 3.0, 3.0


def load(theme):
    """{name: AARRGGBB} as Kodi has it with this colour theme: defaults.xml, then the theme's file."""
    named = {c.get("name"): c.text for c in ET.parse(COLORS / "defaults.xml").iter("color")}
    if theme != palette.DEFAULT_THEME:
        named.update({c.get("name"): c.text for c in ET.parse(COLORS / (theme + ".xml")).iter("color")})
    return named


def rgb(value):
    return [int(value[i:i + 2], 16) for i in (2, 4, 6)]


def over(top, bottom):
    """The colour Kodi draws: top (AARRGGBB, maybe translucent) over an opaque bottom (sRGB blend)."""
    alpha = int(top[:2], 16) / 255.0
    mixed = [round(t * alpha + b * (1 - alpha)) for t, b in zip(rgb(top), rgb(bottom))]
    return "FF" + "".join("%02X" % c for c in mixed)


def luminance(value):
    def linear(c):
        c /= 255.0
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
    r, g, b = (linear(c) for c in rgb(value))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    la, lb = sorted((luminance(a), luminance(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


THEMES = [(mode, accent, theme) for mode, accent, theme in palette.themes()]
IDS = [theme for _, _, theme in THEMES]


def test_every_theme_is_written_as_the_table_says_and_names_read_well():
    assert {path.stem for path in COLORS.glob("*.xml")} == {"defaults"} | {
        theme for _, _, theme in THEMES if theme != palette.DEFAULT_THEME}
    for mode, accent, theme in THEMES:
        assert load(theme) == palette.colours(mode, accent), theme
        # Kodi lists them by name: an accent's dark theme is its name, the others say their mode
        assert palette.parse_theme(theme) == (mode, accent)
        assert "." not in theme and theme == theme.strip()
    # The accents picked before the modes came keep their themes, in Oscuro
    for old in ("Blue", "Lavender", "Amber"):
        assert (COLORS / (old + ".xml")).exists() and preferences.look_of(old)[0] == "dark"


@pytest.mark.parametrize("mode,accent,theme", THEMES, ids=IDS)
def test_text_reads_on_every_surface_of_the_page(mode, accent, theme):
    c = load(theme)
    grounds = {"ground": c["ground"], "surface": c["surface"], "dialog": c["dialog"], "panel": c["panel"],
               # Ajustes' rows at rest and the place on show, over the page
               "row": over(c["panelrow"], c["ground"]), "selected": over(c["selected"], c["ground"]),
               "toast": over(c["card"], c["ground"])}
    for name in ("text", "body", "meta", "quiet"):
        for where, ground in grounds.items():
            assert contrast(c[name], ground) >= TEXT, (name, where, contrast(c[name], ground))
    assert contrast(c["clock"], c["ground"]) >= LARGE
    # Under a dialog the page dims; the dialog's text reads on the dialog
    assert contrast(c["text"], c["dialog"]) >= TEXT


@pytest.mark.parametrize("mode,accent,theme", THEMES, ids=IDS)
def test_the_focus_reads_at_a_glance(mode, accent, theme):
    c = load(theme)
    # A focused button or row: the text colour fills it, its label in the ink
    assert contrast(c["ink"], c["text"]) >= TEXT
    assert contrast(c["inksub"], c["text"]) >= TEXT
    # The fill and the ring (the text colour) against what surrounds them
    for around in (c["ground"], c["surface"], c["dialog"], over(c["panelrow"], c["ground"]),
                   over(c["selected"], c["ground"])):
        assert contrast(c["text"], around) >= GRAPHIC, around
    # A row at rest is told from the focused one at once, as the focus is from the rest
    assert contrast(c["text"], over(c["panelrow"], c["ground"])) >= 10


@pytest.mark.parametrize("mode,accent,theme", THEMES, ids=IDS)
def test_the_accent_and_the_swatches_show(mode, accent, theme):
    c = load(theme)
    for where in (c["ground"], c["surface"], c["dialog"], over(c["herotrack"], c["ground"])):
        assert contrast(c["accent"], where) >= GRAPHIC, where
    # On a dialog or a toast, on its own track
    for where in (c["dialog"], over(c["card"], c["ground"])):
        assert contrast(c["accent"], over(c["dialogtrack"], where)) >= GRAPHIC, where
    # A switch that is on, on a row at rest and on the focused row
    assert contrast(c["accent"], over(c["panelrow"], c["ground"])) >= GRAPHIC
    # Color de acento: each swatch on its row's plate (panelrow, focused or not), its check (the
    # ink) on it
    for other in palette.ACCENTS:
        swatch = c["swatch." + other]
        assert contrast(swatch, over(c["panelrow"], c["ground"])) >= GRAPHIC, other
        assert contrast(c["ink"], swatch) >= GRAPHIC, other


@pytest.mark.parametrize("mode,accent,theme", THEMES, ids=IDS)
def test_what_stays_dark_is_the_same_in_every_mode(mode, accent, theme):
    c, dark = load(theme), palette.colours("dark", accent)
    for name, value in c.items():
        if name.startswith("dark.") or name in {entry[0] for entry in palette.FIXED}:
            assert value == dark[name], name
    # The player's text on its panels, and on a card's dark scrim
    for name in ("dark.text", "dark.body", "dark.meta", "dark.quiet"):
        for ground in ("dark.ground", "dark.panel", "dark.dialog", "dark.surface"):
            assert contrast(c[name], c[ground]) >= TEXT, (name, ground)
    assert contrast(c["dark.accent"], c["dark.ground"]) >= GRAPHIC
    # The new tag: the accent on the chip's dark fill, at a card's foot, where the card's scrim
    # (scrims/card.png, black to .7) is at least .47, over the darkest and the brightest art
    for art in ("FF000000", "FFFFFFFF"):
        assert contrast(c["dark.accent"], over(c["chip"], over("78000000", art))) >= LARGE, art


@pytest.mark.parametrize("mode", palette.MODES)
def test_the_modes_preview_and_the_cover_read(mode):
    c = palette.colours(mode)
    # Modo's cards: each mode's own text on its own ground, and the card on Ajustes' row
    for look in palette.MODES:
        assert contrast(c["look.{}.text".format(look)], c["look.{}.ground".format(look)]) >= TEXT
    # The cover's dots (the old text) on the cover (the old ground)
    assert contrast(c["text"], c["ground"]) >= GRAPHIC
