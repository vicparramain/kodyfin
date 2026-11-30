from kodyfin import fit

LONG = ("Tras el ataque a Pearl Harbor, cuatro estrellas del fútbol americano renuncian a la fama para "
        "alistarse en el cuerpo de Marines. Durante la preparación de la brutal invasión de Okinawa, "
        "juegan un mítico partido en plena guerra que, para muchos, fue el más importante de su vida.")


def test_kodi_width_adds_whole_pixel_advances():
    # Kodi rounds each glyph's advance to whole pixels and adds them up, no kerning: the top bar's
    # Buscar at 22 px is 15 + 13 + 12 + 13 + 13 + 9, where the advances' sum is 74.2
    assert fit.kodi_width("Buscar", "inter-semibold", 22) == 75
    assert [fit.kodi_width(space, "inter-semibold", 24) for space in (" ", "\u2009", "\u200a")] == [6, 4, 2]
    assert fit.kodi_width("", "inter-semibold", 24) == 0


def test_a_short_plot_stays_whole():
    assert fit.clamp("Una camionera y su hija.", *fit.HERO) == ("Una camionera y su hija.", False)
    assert fit.clamp("", *fit.HERO) == ("", False)


def test_a_long_plot_ends_in_an_ellipsis_within_its_lines():
    font, size, width, lines = fit.SERIES
    text, cut = fit.clamp(LONG, font, size, width, lines)
    assert cut and text.endswith(fit.ELLIPSIS)
    rows = fit.wrap(text, font, size, width)
    assert len(rows) == lines
    assert all(fit._width(row, font, size) <= width for row in rows)
    assert LONG.startswith(text[:-1].rstrip(" ,"))


def test_paragraphs_become_one_and_long_words_break():
    text, cut = fit.clamp("Uno.\n\nDos.", *fit.HERO)
    assert (text, cut) == ("Uno. Dos.", False)
    word = "a" * 200
    assert all(fit._width(row, "inter-regular", 26) <= 300 for row in fit.wrap(word, "inter-regular", 26, 300))


def _wrap_as_before(text, font, size, width):
    """wrap() as it was, measuring each line whole for every word: the new one must agree with it."""
    lines = []
    for paragraph in (text or "").splitlines() or [""]:
        line = ""
        for word in paragraph.split():
            candidate = line + " " + word if line else word
            if fit._width(candidate, font, size) <= width:
                line = candidate
                continue
            if line:
                lines.append(line)
            while fit._width(word, font, size) > width and len(word) > 1:
                cut = len(word) - 1
                while cut > 1 and fit._width(word[:cut], font, size) > width:
                    cut -= 1
                lines.append(word[:cut])
                word = word[cut:]
            line = word
        lines.append(line)
    return lines


def test_wrapping_word_by_word_breaks_lines_as_measuring_each_line_whole():
    import random
    chance = random.Random(7)
    words = LONG.split() + ["«Ñandú»", "—", "x" * 40, "ÁÉÍÓÚ", "日本語", "a", "Pearl-Harbor,"]
    for font in ("inter-regular", "inter-semibold", "archivo-expanded", "jetbrainsmono-medium"):
        for _ in range(150):
            text = " ".join(chance.choice(words) for _ in range(chance.randint(0, 60)))
            if chance.random() < 0.2:
                text = text.replace(" ", "\n", 2)
            size, width = chance.choice((17, 19, 21, 24, 26, 28)), chance.choice((120, 240, 312, 544, 860, 1100))
            assert fit.wrap(text, font, size, width) == _wrap_as_before(text, font, size, width)
            for limit in (1, 2, 3, 4):
                assert fit.wrap(text, font, size, width, limit=limit) == _wrap_as_before(text, font, size, width)[:limit]


def test_clamp_and_fits_stop_at_the_lines_they_need():
    rows = _wrap_as_before(" ".join([LONG] * 4), "inter-regular", 26, 860)
    assert len(rows) > 6
    text, cut = fit.clamp(" ".join([LONG] * 4), *fit.HERO)
    assert cut and fit.wrap(text, "inter-regular", 26, 860)[:2] == rows[:2]
    taken = len(_wrap_as_before(LONG, "inter-regular", 26, 860))
    assert fit.fits(LONG, "inter-regular", 26, 860, taken) and not fit.fits(LONG, "inter-regular", 26, 860, taken - 1)
