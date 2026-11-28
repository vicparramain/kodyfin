from kodyfin import fit

LONG = ("Tras el ataque a Pearl Harbor, cuatro estrellas del fútbol americano renuncian a la fama para "
        "alistarse en el cuerpo de Marines. Durante la preparación de la brutal invasión de Okinawa, "
        "juegan un mítico partido en plena guerra que, para muchos, fue el más importante de su vida.")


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
