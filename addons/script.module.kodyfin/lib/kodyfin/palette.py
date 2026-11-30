"""Kodyfin's looks: three modes and eight accents, one table (spec: Visual system, Modes and accents).

Each Kodi colour theme of the skin (colors/*.xml, Kodi's lookandfeel.skincolors) is a mode with an
accent. tools/skin_assets.py writes them all from here, with colors/defaults.xml (Oscuro with Menta,
Kodi's "Skin default") and the boards' palette (docs/mockups/source/TemaPaleta.js); Ajustes names
the theme of a pick (kodyfin.preferences) and tests/test_palette.py checks the contrast of what the
skin draws on what.

Modes: dark (Oscuro, the look the skin was drawn in), black (Negro: the ground true black for OLED
screens, surfaces a step lighter so cards and panels still read) and light (Claro). The page follows
the mode: grounds, surfaces, text, lines, the focus, dialogs and menus. The player, its panels and
cards, the pause screen and the screensaver stay dark in every mode, as streaming apps keep them,
and so does text over artwork with its dark scrim: they draw the dark twins of the page's colours
(dark.text...) and the colours FIXED lists.

Pure: no Kodi.
"""

MODES = ("dark", "black", "light")
ACCENTS = ("mint", "blue", "lavender", "amber", "coral", "pink", "lime", "neutral")
DEFAULT_MODE, DEFAULT_ACCENT = "dark", "mint"

# Each accent in each mode (RRGGBB). Dark and black share the mockups' bright accents; on the light
# page each is the same hue darkened in OKLCH until it holds 3:1 against the ground (graphics:
# progress, switches, checks), and the neutral one turns from silver to graphite.
ACCENT_COLOURS = {
    "mint": ("5EE6B8", "5EE6B8", "0B9772"),
    "blue": ("6CB6FF", "6CB6FF", "3F89CF"),
    "lavender": ("B49CFF", "B49CFF", "8E75D4"),
    "amber": ("FFC15C", "FFC15C", "B17A04"),
    "coral": ("FF8A70", "FF8A70", "D4634B"),
    "pink": ("FF8AC8", "FF8AC8", "CE5E9B"),
    "lime": ("B6E35A", "B6E35A", "6D9100"),
    "neutral": ("D8DCE3", "D8DCE3", "3B4049"),
}

# The page's colours, as AARRGGBB in each mode: (name, dark, black, light, what it is). "accent"
# stands for the accent's own colour in that mode. Each also has a dark twin, dark.<name>, the dark
# mode's value in every mode, for the player, the screensaver and text over artwork.
PAGE = (
    # Grounds and surfaces
    ("ground", "FF0A0B0E", "FF000000", "FFEDEFF3", "The page: backgrounds, and the fades of artwork into it"),
    ("surface", "FF15171C", "FF131418", "FFFFFFFF", "Keys, tiles, Kodi's settings rows"),
    ("panel", "FF0F1115", "FF0A0B0D", "FFF7F8FA", "Side panels"),
    ("dialog", "FF121419", "FF101115", "FFFFFFFF", "Dialogs, menus, notifications"),
    ("avatar", "FF1C1F26", "FF191B21", "FFDFE2E8", "Where a picture is still to come: a photo's, a still's circle"),
    # Lines
    ("line", "FF2E323B", "FF2B2F37", "FFC8CDD5", "Borders, a field's underline, outlined buttons"),
    ("dialogline", "FF23262D", "FF202329", "FFDCDFE5", "A dialog's edge and its rows' outlines"),
    ("separator", "FF3A3F49", "FF373B44", "FFBDC2CB", "The thin rule between values on a line"),
    ("keyline", "FF20232A", "FF1D1F25", "FFD3D7DD", "Buscar's keys: their 1 px edge"),
    ("panelline", "FF1F2228", "FF1B1D22", "FFD7DBE1", "A panel's edge, Ajustes' divider"),
    # Text
    ("text", "FFF4F5F7", "FFF4F5F7", "FF111318", "Titles, labels; the focus's fill"),
    ("body", "FFC9CCD3", "FFC9CCD3", "FF353B45", "Plots, values"),
    ("meta", "FFA3A7B0", "FFA3A7B0", "FF4C525E", "Meta lines, help"),
    ("quiet", "FF8A8F99", "FF8A8F99", "FF58606C", "Hints, captions, counts"),
    ("clock", "FFE6E8EC", "FFE6E8EC", "FF22262D", "The clock"),
    ("ink", "FF0A0B0E", "FF000000", "FFFFFFFF", "Text on the focus's fill"),
    ("inksub", "FF4A4F59", "FF4A4F59", "FFAAAFB9", "Quieter text on the focus's fill"),
    # The accent: progress, availability, "new" only
    ("accent", "accent", "accent", "accent", "Progress, availability, \"new\", a switch that is on"),
    # Translucent layers
    ("selected", "1AF4F5F7", "1AF4F5F7", "14111318", "The place on show while the focus is elsewhere"),
    ("herotrack", "33F4F5F7", "33F4F5F7", "B3FFFFFF", "A progress line's track on the page (in Claro lighter than "
     "the page, so the accent holds 3:1 against it)"),
    ("dialogtrack", "33F4F5F7", "33F4F5F7", "14111318", "A progress line's track on a dialog or a toast"),
    ("lettercurrent", "1FF4F5F7", "1FF4F5F7", "1A111318", "The grid's letter of the poster in focus"),
    ("panelrow", "0AF4F5F7", "0DF4F5F7", "CCFFFFFF", "Rows at rest in Ajustes and the panels"),
    ("ageline", "FF5A5F69", "FF5A5F69", "FF8F96A0", "The age badge's outline"),
    ("emptyheart", "FF5A606B", "FF5A606B", "FFA4AAB4", "Mi lista with nothing saved: its large heart"),
    ("dim", "8C050608", "8C000000", "59101318", "Under a side panel on the page"),
    ("dialogdim", "A8050608", "B3000000", "73101318", "Under a dialog"),
    ("card", "F5121419", "F5101115", "F5FFFFFF", "A toast: volume, background tasks"),
    ("carouseldot", "52F4F5F7", "52F4F5F7", "47111318", "Inicio's carousel: its dots"),
    ("carouseltrack", "4DF4F5F7", "4DF4F5F7", "3D111318", "The current dot's track under its fill"),
    ("rankline", "B3F4F5F7", "B3F4F5F7", "B3111318", "The hero's rank badge, its line (N.º 1 de la semana)"),
    ("rankfill", "FF1D2027", "FF1D2027", "FFDCDFE5", "Top 10's large numbers: their fill"),
    ("rankedge", "FF5A606B", "FF5A606B", "FFA5ABB5", "Top 10's large numbers: their outline"),
    ("selectedstrong", "33F4F5F7", "33F4F5F7", "1F111318", "Kodi's settings: the category on show while its settings have the focus"),
    ("tracksoft", "1FF4F5F7", "1FF4F5F7", "1A111318", "A thin progress line's track in a toast"),
)

# The same in every mode: the player's, the screensaver's and what lies on artwork
FIXED = (
    ("white", "FFFFFFFF", "White"),
    ("clear", "00FFFFFF", "A clear layer where Kodi needs a texture it should not draw"),
    ("chip", "990A0B0E", "A chip's dark fill on artwork (SERIE, NO DISPONIBLE, Nuevo episodio)"),
    ("badge", "730A0B0E", "The 4K badge's fill on a poster"),
    ("badgeline", "D9F4F5F7", "The 4K badge's line"),
    ("cardtrack", "38F4F5F7", "A card's progress track, on its art"),
    ("missingart", "5CC4C9D4", "The person page: a title not available, its art dimmed and cooled"),
    ("missingtitle", "FFB7BBC3", "Its name on the tone when it has no poster"),
    ("recapdim", "D9050608", "Ponme al día over the page or the paused frame, at 85 %"),
    ("segment", "99F4F5F7", "The player: segment marks on the seek bar"),
    ("osdbutton", "1AF4F5F7", "Transport buttons at rest"),
    ("osdbuttonstrong", "29F4F5F7", "Pausa at rest, a little stronger"),
    ("paneldim", "80050608", "The dim over the picture under the player's side panels"),
    ("tick", "8CF4F5F7", "The seek bar's chapter ticks"),
    ("switchoff", "2EF4F5F7", "A switch's track when off, at rest (the player's panels)"),
    ("switchoffink", "2E0A0B0E", "A switch's track when off, focused"),
    ("onart", "FFDADDE3", "The screensaver: its line, plot and date over the backdrop"),
    ("bigclock", "F0F4F5F7", "The screensaver's time"),
    ("artdim", "29050608", "The screensaver's dim over the backdrop"),
    ("yellow", "FF8A8F99", "Kodi's named yellow (an add-on's [COLOR yellow]) is our quiet grey"),
)

# Ajustes' pickers: each mode's page, surface, text and line as a little preview, and each accent
# as drawn in the current mode (swatch.<accent>)
PREVIEW = ("ground", "surface", "text", "line", "meta")


def _rgb(value):
    return value[-6:].upper()


def accent_colour(accent, mode):
    """An accent's RRGGBB in a mode."""
    return ACCENT_COLOURS[accent][MODES.index(mode)]


def colours(mode=DEFAULT_MODE, accent=DEFAULT_ACCENT):
    """Every named colour of a theme, in the order the files list them: {name: AARRGGBB}."""
    index = MODES.index(mode)
    named = {}
    for name, *values, _ in PAGE:
        value = values[index]
        named[name] = "FF" + accent_colour(accent, mode) if value == "accent" else value
    for name, value, _ in FIXED:
        named[name] = value
    for name, *values, _ in PAGE:
        named["dark." + name] = "FF" + accent_colour(accent, "dark") if values[0] == "accent" else values[0]
    for other in ACCENTS:
        named["swatch." + other] = "FF" + accent_colour(other, mode)
    for look in MODES:
        look_index = MODES.index(look)
        for name, *values, _ in PAGE:
            if name in PREVIEW:
                named["look.{}.{}".format(look, name)] = values[look_index]
        named["look.{}.accent".format(look)] = "FF" + accent_colour(accent, look)
    return named


def comment(name):
    """What a named colour is for (the files' comments)."""
    if name.startswith("dark."):
        return "Dark in every mode: " + comment(name[5:])[0].lower() + comment(name[5:])[1:]
    if name.startswith("swatch."):
        return "Ajustes' swatch of {}, as drawn in this mode".format(name[7:])
    if name.startswith("look."):
        return "Ajustes' preview of the {} mode".format(name.split(".")[1])
    for entry in PAGE:
        if entry[0] == name:
            return entry[-1]
    for entry in FIXED:
        if entry[0] == name:
            return entry[-1]
    return ""


# ----- the themes' names -------------------------------------------------------------------

# Kodi lists the themes by their file names, sorted, under its own "Skin default": an accent's dark
# theme is its name alone (so the accents picked before the modes came keep working: Amber, Blue,
# Lavender), and the other modes add theirs.
MODE_SUFFIX = {"dark": "", "black": " on black", "light": " on white"}
DEFAULT_THEME = "SKINDEFAULT"


def theme_name(mode, accent):
    """The colour theme of a mode and an accent, as Kodi's lookandfeel.skincolors holds it."""
    if (mode, accent) == (DEFAULT_MODE, DEFAULT_ACCENT):
        return DEFAULT_THEME
    return accent.capitalize() + MODE_SUFFIX[mode]


def parse_theme(theme):
    """(mode, accent) of Kodi's lookandfeel.skincolors value (with or without .xml, any case, or
    Skin.CurrentColourTheme's); the default for anything else."""
    name = (theme or "").strip()
    if name.lower().endswith(".xml"):
        name = name[:-4]
    lowered = name.lower()
    for mode in ("black", "light"):
        suffix = MODE_SUFFIX[mode]
        if lowered.endswith(suffix) and lowered[:-len(suffix)] in ACCENTS:
            return mode, lowered[:-len(suffix)]
    if lowered in ACCENTS:
        return DEFAULT_MODE, lowered
    return DEFAULT_MODE, DEFAULT_ACCENT


def themes():
    """Every (mode, accent, theme name)."""
    return [(mode, accent, theme_name(mode, accent)) for mode in MODES for accent in ACCENTS]
