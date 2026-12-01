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
# Inicio's carousel: two lines, so the apps and the whole of Seguir viendo fit under it (board L27)
CAROUSEL = ("inter-regular", 26, 860, 2)
MOVIE = ("inter-regular", 26, 860, 3)     # the movie page
SERIES = ("inter-regular", 26, 860, 2)    # the series page
# Under Próximamente's line, which takes the plot's first line (mockups 84 and 85)
HERO_SHORT = ("inter-regular", 26, 860, 2)
SERIES_SHORT = ("inter-regular", 26, 860, 1)
EPISODE = ("inter-regular", 24, 1100, 2)  # the episode on show, on the series page
PERSON = ("inter-regular", 26, 1060, 2)   # the bio on the person page
INFO = ("inter-regular", 26, 656, 11)    # the player's Info panel (mockup 17), in its type scale
PAUSE = ("inter-regular", 26, 860, 4)    # the pause screen (mockup 58)
# Inicio's hero for a library or genre tile: "Lo último: …", in its plot's box (two lines at most)
LATEST = ("inter-regular", 26, 860)
# A library tile's name (mockup 27): the display font in capitals, 312 px between its paddings
TILE_NAME = ("archivo-expanded", 28, 312)


MONOSPACE = ("jetbrainsmono-medium",)


def width(text, font, size):
    """How wide Kodi sets text in one of metrics.FONTS at size px. Kodi rounds each glyph's advance
    to whole pixels, which a monospace font adds up character after character: JetBrains Mono at
    21 px takes 13 px a character, not 12.6 (measured on the Info panel's row)."""
    if font in MONOSPACE:
        units, advance, _ = metrics.FONTS[font]
        advance = advance * size / float(units)
        return len(text or "") * max(round(advance), advance * KODI_WIDER)
    return metrics.text_width(text, font, size) * KODI_WIDER


_width = width


def kodi_width(text, font, size):
    """How wide Kodi sets a line of text in one of metrics.FONTS at size px, to the pixel: each
    glyph's advance as FreeType scales it (26.6 fixed point, light hinting) rounded to whole pixels,
    added up with no kerning, as HarfBuzz's advances go unused (CGUIFontTTF::GetTextWidthInternal).
    Kodi counts the last glyph's ink where it reaches past its advance, which advances do not tell."""
    units_per_em, missing, widths = metrics.FONTS[font]
    scale = (int(size * 64 + 0.5) * 65536 + units_per_em // 2) // units_per_em  # FT_DivFix
    return sum((((widths.get(ch, missing) * scale + 0x8000) >> 16) + 32) >> 6 for ch in text or "")


def first_fitting(candidates, font, size, room):
    """The first of the texts that fits in one line of `room` px; when none does, the last one
    with as many whole words as fit and an ellipsis. Candidates go from the fullest to the
    shortest, so a line drops its least telling parts first."""
    candidates = [text for text in candidates if text] or [""]
    for text in candidates:
        if width(text, font, size) <= room:
            return text
    return clamp(candidates[-1], font, size, room, 1)[0]


def _meter(font, size):
    """(units, pixels): units(text) is what width() adds up for text, in whole numbers that add up
    word by word; pixels(total) is the width of that total, the very sum width() makes."""
    if font in MONOSPACE:
        units_per_em, advance, _ = metrics.FONTS[font]
        advance = advance * size / float(units_per_em)
        step = max(round(advance), advance * KODI_WIDER)
        return len, lambda total: total * step
    units_per_em, missing, widths = metrics.FONTS[font]
    get = widths.get
    return (lambda text: sum(get(ch, missing) for ch in text),
            lambda total: total * size / float(units_per_em) * KODI_WIDER)


def wrap(text, font, size, width, limit=None):
    """The lines Kodi's textbox makes of text: whole words, a word wider than a line broken.

    Each word is measured once and a line's width grows with it (a plot is cut on every card of a
    row, and measuring each line again for every word took half a row's time). limit: stop once
    that many lines are made, the first ones as they would be."""
    units, pixels = _meter(font, size)
    space = units(" ")
    lines = []
    for paragraph in (text or "").splitlines() or [""]:
        line, line_units = "", 0
        for word in paragraph.split():
            word_units = units(word)
            candidate = line_units + space + word_units if line else word_units
            if pixels(candidate) <= width:
                line = line + " " + word if line else word
                line_units = candidate
                continue
            if line:
                lines.append(line)
                if limit and len(lines) >= limit:
                    return lines
            while pixels(word_units) > width and len(word) > 1:
                cut = len(word) - 1
                while cut > 1 and pixels(units(word[:cut])) > width:
                    cut -= 1
                lines.append(word[:cut])
                if limit and len(lines) >= limit:
                    return lines
                word = word[cut:]
                word_units = units(word)
            line, line_units = word, word_units
        lines.append(line)
        if limit and len(lines) >= limit:
            return lines
    return lines


def fits(text, font, size, width, lines):
    """Whether text, as one paragraph, takes no more than `lines` lines of `width` px."""
    return len(wrap(" ".join((text or "").split()), font, size, width, limit=lines + 1)) <= lines


def clamp(text, font, size, width, lines):
    """(text, cut): the text as one paragraph in at most `lines` lines of `width` px.

    When it does not fit, the last line keeps the words that fit with an ellipsis after them.
    """
    flat = " ".join((text or "").split())
    rows = wrap(flat, font, size, width, limit=lines + 1)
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
