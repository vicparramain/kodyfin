"""Kodyfin Wrapped's cards (kodyfin.wrapped): what Ajustes' Inicio offers, and a summary on screen.

The service keeps the summaries in the profile's wrapped.json. Ajustes lists the ones offered today (the year's
first in December, then the month's) under Tu resumen, and OK on one publishes what its cards show as
Window(Home)'s kodyfin.wrapped.* through SetProperty builtins (no GUI lock: kodyfin.lockfree), every name each
time so nothing of another summary stays, and then opens the skin's Custom_1137_Wrapped.xml: Kodi runs the
builtins in the order posted, so the dialog opens on this summary's values. Left and Right step through the
cards in the skin itself (kodyfin.wrapped.card); a card the summary has not (no anime watched) is passed over.
"""

import datetime
import os

import xbmc
import xbmcvfs

from kodyfin import lockfree, present, wrapped

DIALOG = 1137
PREFIX = "kodyfin.wrapped."
# The plugin's strings
(MONTH_TITLE, YEAR_TITLE, HOURS, HOUR, DAYS, FILMS, FILM, EPISODES, EPISODE, FROM_SERIES, FROM_ONE_SERIES,
 SERIES_NOTE, WATCHED_TIMES, LOVED, LIKED, SHARE, IN_A_ROW, STREAK, ANIME, REST, THAT_WAS, SEE_YOU, TOTALS, TV_DAY,
 SERIES_OF_MONTH, FILM_OF_MONTH, SERIES_OF_YEAR, FILM_OF_YEAR, SERIES_NOTE_ONE) = range(31200, 31229)
MONTHS, WEEKDAYS, SHORT_DAYS = 21, 11, 41  # Kodi's strings: January, Monday and Mon, each followed by the rest
GENRES = 4
SPANISH = None  # whether Kodi speaks Spanish, asked once


def path():
    return os.path.join(xbmcvfs.translatePath("special://profile/addon_data/plugin.video.kodyfin/"), wrapped.FILENAME)


def offered(today=None):
    """The summaries Ajustes offers today, the year's first."""
    return wrapped.ready(wrapped.read(path()), today or datetime.date.today())


def _spanish():
    global SPANISH
    if SPANISH is None:
        SPANISH = xbmc.getLanguage(xbmc.ISO_639_1) == "es"
    return SPANISH


def month_name(number, capital=False):
    """Kodi's name of a month in the user's language: in a Spanish sentence in lower case."""
    name = xbmc.getLocalizedString(MONTHS + number - 1)
    if _spanish():
        name = name.lower()
    return name[:1].upper() + name[1:] if capital else name


def row_texts(summary, string):
    """(label, value, help) of the summary's row in Ajustes."""
    start = datetime.date.fromisoformat(summary["start"])
    if summary["kind"] == "year":
        label, value = string(YEAR_TITLE), str(start.year)
    else:
        label, value = string(MONTH_TITLE), month_name(start.month, capital=True)
    return label, value, string(TOTALS).format(summary["hours"], summary["films"], summary["episodes"])


def _range(part, whole):
    """A ranges control's span, 0 to a percentage, or nothing for none (Kodi would draw a dot); a little is
    drawn at 2 %, as long as its rounded ends."""
    if not whole or part <= 0:
        return ""
    return "0,{}".format(max(2, int(round(100.0 * part / whole))))


def values(summary, string, poster=None):
    """{name: value} of every kodyfin.wrapped.* the dialog reads, empty where the summary has nothing.
    poster(item id, tag): a poster's URL."""
    shown = wrapped.cards(summary)
    year = summary["kind"] == "year"
    start = datetime.date.fromisoformat(summary["start"])
    period = str(start.year) if year else "{} {}".format(month_name(start.month), start.year)
    found = {"card": "1", "dir": "next", "count": str(len(shown)),
             "eyebrow": "{} · {}".format(string(YEAR_TITLE if year else MONTH_TITLE), period).upper()}
    texts = summary.get("texts") or {}
    for card in wrapped.CARDS:
        found["at." + card] = str(shown.index(card) + 1) if card in shown else ""
        found["line." + card] = texts.get(card, "") if card in shown else ""
    # Tu tiempo
    found["hours"] = str(summary["hours"])
    found["hours.unit"] = string(HOUR if summary["hours"] == 1 else HOURS)
    found["hours.note"] = string(DAYS).format(summary["active_days"]) if summary["active_days"] > 1 else ""
    # Lo que viste
    found["films"], found["episodes"] = str(summary["films"]), str(summary["episodes"])
    found["films.unit"] = string(FILM if summary["films"] == 1 else FILMS)
    found["episodes.unit"] = string(EPISODE if summary["episodes"] == 1 else EPISODES)
    found["counts.note"] = ("" if not summary["series"] else string(FROM_ONE_SERIES) if summary["series"] == 1
                            else string(FROM_SERIES).format(summary["series"]))
    # Tus favoritas
    series, film = summary.get("top_series") or {}, summary.get("top_film") or {}
    found["series.eyebrow"] = string(SERIES_OF_YEAR if year else SERIES_OF_MONTH).upper() if series else ""
    found["series.name"] = series.get("name", "")
    found["series.note"] = (string(SERIES_NOTE_ONE if series.get("episodes") == 1 else SERIES_NOTE)
                            .format(series["episodes"], series["hours"]) if series else "")
    found["film.eyebrow"] = string(FILM_OF_YEAR if year else FILM_OF_MONTH).upper() if film else ""
    found["film.name"] = film.get("name", "")
    why = film.get("why")
    found["film.note"] = (string(WATCHED_TIMES).format(film["plays"]) if why == "again" else string(LOVED)
                          if why == "loved" else string(LIKED) if why == "liked" else str(film.get("year") or ""))
    for name, top in (("series", series), ("film", film)):
        found[name + ".poster"] = poster(top["id"], top["poster"]) if poster and top.get("poster") else ""
    # Tus géneros: bars against the first
    genres = summary.get("genres") or []
    found["genre.top"] = genres[0]["name"] if genres else ""
    for place in range(1, GENRES + 1):
        entry = genres[place - 1] if place <= len(genres) else None
        found["genre.{}.name".format(place)] = entry["name"] if entry else ""
        found["genre.{}.share".format(place)] = "{} %".format(entry["share"]) if entry else ""
        found["genre.{}.range".format(place)] = _range(entry["share"], genres[0]["share"]) if entry else ""
    # Tus días: the week's bars against the day watched most, and the streak
    days = summary.get("days") or [0] * 7
    top = summary["weekday"]
    name = xbmc.getLocalizedString(WEEKDAYS + top)
    found["weekday"] = name[:1].upper() + name[1:]
    found["weekday.note"] = string(TV_DAY)
    found["weekday.share"] = string(SHARE).format(summary["weekday_share"])
    for day in range(7):
        found["day.{}.label".format(day)] = xbmc.getLocalizedString(SHORT_DAYS + day)
        found["day.{}.range".format(day)] = _range(days[day], days[top])
        found["day.{}.top".format(day)] = "true" if day == top else ""
    found["streak"] = str(summary["streak"]) if summary["streak"] > 1 else ""
    found["streak.unit"] = string(IN_A_ROW) if summary["streak"] > 1 else ""
    found["streak.note"] = string(STREAK) if summary["streak"] > 1 else ""
    # Anime
    share = summary.get("anime_share") or 0
    found["anime"] = "{} %".format(share) if share else ""
    found["anime.range"] = "0,{}".format(share) if share else ""
    found["anime.note"] = string(ANIME)
    found["rest.note"] = string(REST).format(100 - share)
    # Y hasta aquí
    following = str(start.year + 1) if year else month_name(start.month % 12 + 1)
    found["closing.head"] = string(THAT_WAS).format(str(start.year) if year else month_name(start.month))
    found["closing.stats"] = string(TOTALS).format(summary["hours"], summary["films"], summary["episodes"])
    found["closing.next"] = string(SEE_YOU).format(following)
    return found


def show(summary, string, poster=None):
    """Publishes a summary's cards and opens them over the window on show (Ajustes)."""
    for name, value in values(summary, string, poster).items():
        xbmc.executebuiltin(lockfree.set_property(PREFIX + name, value))
    xbmc.executebuiltin("ActivateWindow({})".format(DIALOG))


def poster_of(api):
    """poster(item id, tag) for a client: the server's picture at its drawn size."""
    return lambda item_id, tag: api.image_url(item_id, "Primary", tag, **present.POSTER)
