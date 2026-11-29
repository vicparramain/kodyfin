"""Plots cut to the lines their box shows.

Kodi's textbox drops what does not fit without a mark, and its autoscroll moves in steps,
so the plugin shortens a plot first and ends it with an ellipsis; the item pages then
offer Leer más. The boxes mirror the skin (Home.xml, MyVideoNav.xml, the player's panels).
"""

from . import metrics

ELLIPSIS = "\u2026"
KODI_WIDER = 1.02  # Kodi sets text about 1 % wider than the fonts' advance widths

# font, size and width in px, lines
HERO = ("inter-regular", 26, 860, 3)      # Inicio's hero
MOVIE = ("inter-regular", 26, 860, 3)     # the movie page
SERIES = ("inter-regular", 26, 860, 2)    # the series page
# Under Próximamente's line, which takes the plot's first line (mockups 84 and 85)
HERO_SHORT = ("inter-regular", 26, 860, 2)
SERIES_SHORT = ("inter-regular", 26, 860, 1)
EPISODE = ("inter-regular", 24, 1100, 2)  # the episode on show, on the series page
PERSON = ("inter-regular", 26, 1060, 2)   # the bio on the person page
INFO = ("inter-regular", 24, 544, 14)    # the player's Info panel (mockup 17)
PAUSE = ("inter-regular", 26, 860, 4)    # the pause screen (mockup 58)
# Inicio's hero for a library or genre tile: "Lo último: …", in its plot's box (two lines at most)
LATEST = ("inter-regular", 26, 860)
# A library tile's name (mockup 27): the display font in capitals, 312 px between its paddings
TILE_NAME = ("archivo-expanded", 28, 312)


def _width(text, font, size):
    return metrics.text_width(text, font, size) * KODI_WIDER


def wrap(text, font, size, width):
    """The lines Kodi's textbox makes of text: whole words, a word wider than a line broken."""
    lines = []
    for paragraph in (text or "").splitlines() or [""]:
        line = ""
        for word in paragraph.split():
            candidate = line + " " + word if line else word
            if _width(candidate, font, size) <= width:
                line = candidate
                continue
            if line:
                lines.append(line)
            while _width(word, font, size) > width and len(word) > 1:
                cut = len(word) - 1
                while cut > 1 and _width(word[:cut], font, size) > width:
                    cut -= 1
                lines.append(word[:cut])
                word = word[cut:]
            line = word
        lines.append(line)
    return lines


def fits(text, font, size, width, lines):
    """Whether text, as one paragraph, takes no more than `lines` lines of `width` px."""
    return len(wrap(" ".join((text or "").split()), font, size, width)) <= lines


def clamp(text, font, size, width, lines):
    """(text, cut): the text as one paragraph in at most `lines` lines of `width` px.

    When it does not fit, the last line keeps the words that fit with an ellipsis after them.
    """
    flat = " ".join((text or "").split())
    rows = wrap(flat, font, size, width)
    if len(rows) <= lines:
        return flat, False
    words = rows[lines - 1].split(" ")
    while words and _width(" ".join(words) + ELLIPSIS, font, size) > width:
        words.pop()
    last = " ".join(words).rstrip(" ,;:.\u2013\u2014-") + ELLIPSIS
    return " ".join(rows[:lines - 1] + [last]), True


def tile_name(name):
    """A library tile's name as the lines it takes, at most two, in capitals as the display font
    draws it (TILE_NAME). Kodi's labels do not wrap inside a list, so the skin draws each line."""
    font, size, width = TILE_NAME
    text, _ = clamp((name or "").upper(), font, size, width, 2)
    return wrap(text, font, size, width)[:2]
