"""Kodyfin Wrapped's cards (kodyfin.wrapped): what Ajustes' Inicio offers, and a summary on screen.

The service keeps the summaries in the profile's wrapped.json. Ajustes lists the ones offered today (the year's
first in December, then the month's) under Tu resumen, and OK on one publishes what its cards show as
Window(Home)'s kodyfin.wrapped.* through SetProperty builtins (no GUI lock: kodyfin.lockfree), only the values that
changed since the last summary on show (each read back through its infolabel, which takes no lock either), and
then opens the skin's Custom_1137_Wrapped.xml: Kodi runs the builtins in the order posted, so the dialog opens on
this summary's values.

Each card is a scene: a title's backdrop under the page's scrims, its own words on the left (small, head, meta,
meta2 and Gemini's line), and what it shows (a row of posters, bars, the month's calendar, the year's months, a
mosaic of every poster). Left and Right step through the cards in the skin itself (kodyfin.wrapped.card); a row's
ends step too. OK opens: the poster in focus, or the card's own title (go.<n>), as a page of the video window.
"""

import datetime
import os
import time

import xbmc
import xbmcvfs

from kodyfin import lockfree, present, wrapped

DIALOG = 1137
PREFIX = "kodyfin.wrapped."
# The skin's ids of the rows of posters a card shows, and of the button that takes the keys elsewhere
ROWS = {"top": 300, "favourites": 310, "unfinished": 320, "suggest": 330, "coming": 340}
KEYS = 9
ITEMS = 5  # posters a row shows at most
GENRES = 4
CELLS = 42  # the calendar's six weeks, Monday first
# The calendar as the skin draws it (Custom_1137_Wrapped.xml): a week row's days DAY_PITCH px apart, each in a
# DAY_BOX px box (its 44 px circle), the row's ranges controls WEEK_WIDTH px wide; a dot 8 px wide in its box's middle
DAY_PITCH, DAY_BOX, WEEK_WIDTH, DOT_INSET = 64, 48, 448, 20
# The plugin's strings
(MONTH_TITLE, YEAR_TITLE, HOURS, ONE_HOUR, HOURS_META, TITLES, TITLES_META, SERIES_NOTE, WATCHED_TIMES, LOVED,
 LIKED, SHARE, STREAK, ANIME, REST, THAT_WAS, SEE_YOU, TOTALS, TV_DAY, SERIES_OF_MONTH, FILM_OF_MONTH,
 SERIES_OF_YEAR, FILM_OF_YEAR, MORE_THAN, LESS_THAN, NEW_GENRE, SKIPS, SERIES_NOTE_ONE, CREDITS,
 FILLER) = range(31200, 31230)
MOVIE, SHOW, EPISODE_REF, MINUTES, HOURS_MINUTES = 30001, 30002, 30005, 30007, 30008  # the plugin's own, as pages use
# The skin's strings (xbmc.getLocalizedString reads a skin's from 31000 to 31999)
(TOP_SMALL, TOP_HEAD) = (31252, 31253)
GENRES_SMALL, DAYS_SMALL, ANIME_SMALL, CLOSING_SMALL, HOURS_SMALL = 31254, 31255, 31256, 31257, 31251
(MOSAIC_SMALL, UNFINISHED_SMALL, UNFINISHED_HEAD, SUGGEST_SMALL, SUGGEST_META, COMING_SMALL, COMING_HEAD,
 VERSUS_SMALL, SAVED_SMALL, SAVED_META) = range(31258, 31268)
# Kodi's strings: January, Monday, Mon and Jan, each followed by the rest
MONTHS, WEEKDAYS, SHORT_DAYS, SHORT_MONTHS = 21, 11, 41, 51
PAGE = "plugin://plugin.video.kodyfin/?page=item&id={}&kind={}&t={}"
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


def kodi(string_id):
    return xbmc.getLocalizedString(string_id)


def month_name(number, capital=False):
    """Kodi's name of a month in the user's language: in a Spanish sentence in lower case."""
    name = kodi(MONTHS + number - 1)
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


def duration(minutes, string):
    """'1 h 12 min', '48 min', as the pages say a runtime."""
    hours, rest = divmod(int(round(minutes)), 60)
    if not hours:
        return string(MINUTES).format(minutes=rest)
    return string(HOURS_MINUTES).format(hours=hours, minutes=rest)


class Scenes(object):
    """Which title's backdrop each card lies on: its own title when it has one with a backdrop, else the most
    watched titles in turn, each once while there are enough."""

    def __init__(self, summary, image):
        self.art, self.image, self.used = summary.get("art") or {}, image, set()
        self.order = [title["id"] for title in summary.get("titles") or ()]

    def take(self, preferred=None):
        for item_id in ([preferred] if preferred else []) + self.order + self.order:
            if item_id and (self.art.get(item_id) or {}).get("backdrop") and (
                    item_id not in self.used or item_id == preferred or len(self.used) >= len(self.order)):
                self.used.add(item_id)
                return self.image(item_id, "Backdrop", self.art[item_id]["backdrop"]) if self.image else ""
        return ""


def values(summary, string, image=None, now=None):
    """{name: value} of every kodyfin.wrapped.* the dialog reads, empty where the summary has nothing.
    image(item id, kind "Primary" or "Backdrop", tag): a picture's URL."""
    stamp = int(now or time.time())
    shown = wrapped.cards(summary)
    year = summary["kind"] == "year"
    start = datetime.date.fromisoformat(summary["start"])
    period = str(start.year) if year else "{} {}".format(month_name(start.month), start.year)
    art = summary.get("art") or {}
    scenes = Scenes(summary, image)
    found = {"card": "1", "dir": "next", "count": str(len(shown)), "key": summary["key"],
             "eyebrow": "{} · {}".format(string(YEAR_TITLE if year else MONTH_TITLE), period).upper()}
    texts = summary.get("texts") or {}

    def page(item_id, kind=None):
        kind = kind or (art.get(item_id) or {}).get("kind")
        return PAGE.format(item_id, "series" if kind == "Series" else "movie", stamp) if item_id else ""

    def poster(item_id):
        tag = (art.get(item_id) or {}).get("poster")
        return image(item_id, "Primary", tag) if image and tag else ""

    def card(kind, small="", head="", meta="", meta2="", scene=None, go=""):
        found.update({"small." + kind: small, "head." + kind: head, "meta." + kind: meta, "meta2." + kind: meta2,
                      "scene." + kind: scenes.take(scene) if kind in shown and scene is not False else "",
                      "go." + kind: go,
                      "line." + kind: texts.get(kind, "") if kind in shown else ""})

    def row(kind, entries):
        for place in range(1, ITEMS + 1):
            item_id, note = entries[place - 1] if place <= len(entries) else ("", "")
            found.update({"{}.{}.poster".format(kind, place): poster(item_id) if item_id else "",
                          "{}.{}.name".format(kind, place): (art.get(item_id) or {}).get("name", "") if item_id else "",
                          "{}.{}.note".format(kind, place): note, "{}.{}.path".format(kind, place): page(item_id)})

    titles = summary.get("titles") or []
    first = titles[0]["id"] if titles else None
    # Tu tiempo
    card("hours", kodi(HOURS_SMALL), (string(ONE_HOUR) if summary["hours"] == 1 else string(HOURS).format(
        summary["hours"])), string(HOURS_META).format(summary["active_days"], summary["films"], summary["episodes"]),
        scene=first, go=page(first))
    # Tu top 5
    card("top", kodi(TOP_SMALL), kodi(TOP_HEAD), scene=titles[1]["id"] if len(titles) > 1 else first)
    row("top", [(title["id"], duration(title["minutes"], string)) for title in titles[:ITEMS]])
    for place in range(1, ITEMS + 1):
        found["top.{}.rank".format(place)] = str(place) if place <= len(titles) else ""
    # La serie y la película del mes
    series, film = summary.get("top_series") or {}, summary.get("top_film") or {}
    why = film.get("why")
    film_note = (string(WATCHED_TIMES).format(film.get("plays")) if why == "again" else string(LOVED)
                 if why == "loved" else string(LIKED) if why == "liked" else "")
    series_note = (string(SERIES_NOTE_ONE if series.get("episodes") == 1 else SERIES_NOTE).format(
        series.get("episodes"), series.get("hours")) if series else "")
    lead, other = (series, film) if series else (film, {})
    card("favourites", string((SERIES_OF_YEAR if year else SERIES_OF_MONTH) if series else
                              (FILM_OF_YEAR if year else FILM_OF_MONTH)).upper(), lead.get("name", ""),
         series_note if series else film_note,
         " · ".join(part for part in ((string(FILM_OF_YEAR if year else FILM_OF_MONTH) + ": " + other["name"])
                                      if other else "", film_note if other else "") if part),
         scene=lead.get("id"))
    row("favourites", [(entry["id"], "") for entry in (series, film) if entry])
    # Todo lo que viste: every poster, the most watched first, round again to fill the screen
    card("mosaic", kodi(MOSAIC_SMALL), string(TITLES).format(summary["films"] + summary["series"]),
         string(TITLES_META).format(summary["films"], summary["series"]), scene=False)  # its posters are its scene
    with_poster = [title["id"] for title in titles if (art.get(title["id"]) or {}).get("poster")]
    for place in range(wrapped.MOSAIC):
        found["mosaic.{}".format(place + 1)] = poster(with_poster[place % len(with_poster)]) if (
            with_poster and "mosaic" in shown) else ""
    # Tus géneros: bars against the first
    genres = summary.get("genres") or []
    card("genres", kodi(GENRES_SMALL), genres[0]["name"] if genres else "",
         string(SHARE).format(genres[0]["share"]) if genres else "", scene=summary.get("genre_title"),
         go=page(summary.get("genre_title")))
    for place in range(1, GENRES + 1):
        entry = genres[place - 1] if place <= len(genres) else None
        found["genre.{}.name".format(place)] = entry["name"] if entry else ""
        found["genre.{}.share".format(place)] = "{} %".format(entry["share"]) if entry else ""
        found["genre.{}.range".format(place)] = _range(entry["share"], genres[0]["share"]) if entry else ""
    # Tus días: the weekday watched most, the streak, the month's calendar or the year's months
    name = kodi(WEEKDAYS + summary["weekday"])
    card("days", kodi(DAYS_SMALL), name, "{} · {}".format(string(TV_DAY), string(SHARE).format(
        summary["weekday_share"])), string(STREAK).format(summary["streak"]) if summary["streak"] > 1 else "")
    calendar(found, summary, year)
    # Anime
    share = summary.get("anime_share") or 0
    card("anime", kodi(ANIME_SMALL), "{} %".format(share) if share else "", string(ANIME),
         string(REST).format(100 - share), scene=summary.get("anime_title"), go=page(summary.get("anime_title")))
    found["anime.range"] = "0,{}".format(max(2, share)) if share else ""
    # A medias: films begun and left, series with episodes to go
    unfinished = summary.get("unfinished") or []
    card("unfinished", kodi(UNFINISHED_SMALL), kodi(UNFINISHED_HEAD), scene=unfinished[0][0] if unfinished else None)
    row("unfinished", [(item_id, string(MOVIE if kind == "Movie" else SHOW))
                       for item_id, kind in unfinished])
    # Si te gustó: today's Porque viste
    suggest = summary.get("suggest") or {}
    ids = [item_id for item_id in suggest.get("ids") or () if item_id in art]
    card("suggest", kodi(SUGGEST_SMALL), suggest.get("title", ""), kodi(SUGGEST_META), scene=ids[0] if ids else None)
    row("suggest", [(item_id, str(art[item_id].get("year") or "")) for item_id in ids])
    # El mes que viene: the next episodes of what is followed
    coming = [entry for entry in summary.get("coming") or () if entry["id"] in art]
    card("coming", kodi(COMING_SMALL), kodi(COMING_HEAD), scene=coming[0]["id"] if coming else None)
    row("coming", [(entry["id"], coming_note(entry, string)) for entry in coming])
    # Frente al mes pasado
    previous = summary.get("previous") or {}
    if previous and not year:
        before = (start - datetime.timedelta(days=1)).month
        hours = int(round((summary["minutes"] - previous["minutes"]) / 60.0))
        top = genres[0]["name"] if genres else ""
        card("versus", kodi(VERSUS_SMALL), "{}{} h".format("+" if hours >= 0 else "−", abs(hours)),
             string(MORE_THAN if hours >= 0 else LESS_THAN).format(month_name(before)),
             string(NEW_GENRE).format(top) if top and top not in previous.get("genres", ()) else "")
    else:
        card("versus")
    # Kodyfin te ahorró
    saved = summary.get("saved") or {}
    parts = [string(SKIPS).format(saved["skips"]) if saved.get("skips") else "",
             string(CREDITS).format(saved["credits"]) if saved.get("credits") else "",
             string(FILLER).format(saved["filler"]) if saved.get("filler") else ""]
    card("saved", kodi(SAVED_SMALL), duration(saved.get("seconds", 0) / 60.0, string), kodi(SAVED_META),
         " · ".join(part for part in parts if part))
    # Y hasta aquí
    following = str(start.year + 1) if year else month_name(start.month % 12 + 1)
    card("closing", kodi(CLOSING_SMALL), string(THAT_WAS).format(str(start.year) if year else month_name(start.month)),
         string(TOTALS).format(summary["hours"], summary["films"], summary["episodes"]),
         string(SEE_YOU).format(following), scene=first)
    steps(found, shown)
    return found


def coming_note(entry, string):
    """'12 dic · T2 E3': the day, Kodi's short month, and the episode as the pages name it."""
    day = datetime.date.fromisoformat(entry["date"])
    month = kodi(SHORT_MONTHS + day.month - 1)
    reference = string(EPISODE_REF).format(season=entry["season"], episode=entry["episode"]) if (
        entry.get("season") and entry.get("episode")) else ""
    return " · ".join(part for part in ("{} {}".format(day.day, month.lower() if _spanish() else month), reference)
                      if part)


def _span(first, last, inset=0):
    """A week row's ranges control's span over its days first to last (columns), as percentages of the row; inset
    narrows it to a shape in the middle of one day's box (the dot)."""
    left, right = first * DAY_PITCH + inset, last * DAY_PITCH + DAY_BOX - inset
    return "{:.3f},{:.3f}".format(100.0 * left / WEEK_WIDTH, 100.0 * right / WEEK_WIDTH)


def calendar(found, summary, year):
    """The month's calendar, the familiar date range's look: cal.<i>, each day's number ([COLOR] on the streak's
    first and last day, drawn on a solid circle), .off for a day nothing was watched on; and per week row its ranges
    (calrow.<r>.band: the streak's run of that row, one pill; .ends: the first and last day's circles; .dots: the
    days watched outside the streak). Or the year's months (month.<i>: the name, .range, .top)."""
    start = datetime.date.fromisoformat(summary["start"])
    watched = set(summary.get("dates") or ())
    streaked = summary.get("streak", 0) > 1
    first, last = (summary.get("streak_from") or "", summary.get("streak_to") or "") if streaked else ("", "")
    offset = start.weekday()
    end = datetime.date.fromisoformat(summary["end"])
    rows = [{"band": [], "ends": [], "dots": []} for _ in range(CELLS // 7)]
    for cell in range(CELLS):
        day = start + datetime.timedelta(days=cell - offset)
        inside = not year and start <= day < end
        text, row, column = day.isoformat(), cell // 7, cell % 7
        streak = inside and first <= text <= last
        edge = streak and text in (first, last)
        found["cal.{}".format(cell)] = ("[COLOR dark.ink]{}[/COLOR]".format(day.day) if edge else str(day.day))             if inside else ""
        found["cal.{}.off".format(cell)] = "1" if inside and text not in watched and not streak else ""
        if streak:
            rows[row]["band"].append(column)
        if edge:
            rows[row]["ends"].append(_span(column, column))
        elif inside and text in watched and not streak:
            rows[row]["dots"].append(_span(column, column, DOT_INSET))
    for row, parts in enumerate(rows):
        band = parts["band"]
        found["calrow.{}.band".format(row)] = _span(min(band), max(band)) if band else ""
        found["calrow.{}.ends".format(row)] = ",".join(parts["ends"])
        found["calrow.{}.dots".format(row)] = ",".join(parts["dots"])
    for number in range(7):
        found["weekday.{}".format(number)] = kodi(SHORT_DAYS + number) if not year else ""
    months = summary.get("months") or {}
    most = max(months.values()) if months else 0
    for number in range(1, 13):
        minutes = months.get(str(number), 0)
        within = year and number < end.month + (12 if end.year > start.year else 0)
        found["month.{}".format(number)] = kodi(SHORT_MONTHS + number - 1) if within else ""
        found["month.{}.range".format(number)] = _range(minutes, most) if within else ""
        found["month.{}.top".format(number)] = "true" if within and minutes and minutes == most else ""


def steps(found, shown):
    """Where Left and Right lead from each card, and what takes the keys there: the card's row, else the button."""
    for place, card in enumerate(shown, 1):
        found["at." + card] = str(place)
        found["focusat.{}".format(place)] = str(ROWS.get(card, KEYS))
        found["goat.{}".format(place)] = found.get("go." + card, "")
    for place in range(len(shown) + 1, len(wrapped.CARDS) + 1):
        found["focusat.{}".format(place)] = ""
        found["goat.{}".format(place)] = ""
    for card in wrapped.CARDS:
        place = shown.index(card) + 1 if card in shown else 0
        if not place:
            found["at." + card] = ""
        before = shown[place - 2] if place > 1 else None
        after = shown[place] if place and place < len(shown) else None
        found["prev." + card] = str(place - 1) if before else ""
        found["next." + card] = str(place + 1) if after else ""
        found["prevfocus." + card] = str(ROWS.get(before, KEYS)) if before else ""
        found["nextfocus." + card] = str(ROWS.get(after, KEYS)) if after else ""


def show(summary, string, image=None):
    """Publishes a summary's cards, only what changed since the last one on show, and opens them over the window on
    show (Ajustes)."""
    for name, value in values(summary, string, image).items():
        if xbmc.getInfoLabel(lockfree.property_label(PREFIX + name)) != value:
            xbmc.executebuiltin(lockfree.set_property(PREFIX + name, value))
    xbmc.executebuiltin("ActivateWindow({})".format(DIALOG))


def image_of(api):
    """image(item id, kind, tag) for a client: the server's picture at its drawn size, a poster or a backdrop."""
    def image(item_id, kind, tag):
        if kind == "Backdrop":
            return api.image_url(item_id, "Backdrop", tag, **present.BACKDROP)
        return api.image_url(item_id, "Primary", tag, **present.POSTER)
    return image
