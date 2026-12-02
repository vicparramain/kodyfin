"""Kodyfin Wrapped: Tu mes en Kodyfin, and Tu año in December (the user's wish, 2 December 2026).

From the first day of a month the summary of the month before is offered, and in December the year's too
(January to November, the months that are over, as Spotify's comes before the year ends): the hours watched,
the films and episodes, the series and the film of the month, the genres, the day of the week watched most
and the longest streak, anime against the rest, and a closing card. The service works each out once in its
daily work, never on Inicio's load, and keeps it in the plugin's profile (FILENAME); Ajustes' Inicio opens
it as a sequence of cards (the skin's Custom_1137_Wrapped.xml), and a notice on Inicio says when one is new.

Where the plays come from, all read only (nothing is written to Jellyfin or Trakt):
- the service's own log (kodyfin.playlog): each play's start and minutes, exact, from December 2026;
- Jellyfin's played films and episodes, each once at its last play (UserData.LastPlayedDate) for its whole
  runtime, and those in progress at their position;
- Trakt's history (/sync/history) while an account is connected, each play at its watched_at: the plays a
  title's one date on Jellyfin hides (a title watched again since). Only titles on the server count, found by
  their ids (kodyfin.trakt.keys_of), as the summary is of what was watched here: a title marked Ya la he visto
  on an outside card never counts.
One viewing told by several sources is one play: plays of a title less than SAME_VIEWING apart are one, the
log's kept first (its minutes are exact), then Trakt's (its date is), then Jellyfin's. Titles marked watched
together (a whole series at once) are marks, not plays, and count for nothing.

The cards' short lines come from Gemini (kodyfin.ai), asked once per summary at the service's turn: only
titles, years, genres, types (film or series) and the summary's numbers go to Google (the user's choice,
2 December 2026), at temperature 0.4. Each line is checked against those data before it shows (check): the
numbers, «titles», weekdays, months and genres it names must be the summary's, it speaks in the singular and
it fits its card; one that fails is left out, and the card keeps its own words (the plugin's strings).

No Kodi imports: the service passes the items, the plays and the clients; the plugin reads the file.
"""

import calendar
import datetime
import json
import os
import re
from collections import namedtuple

from . import genres as genre_names

FILENAME = "wrapped.json"  # in the plugin's profile, written by the service
VERSION = 2  # 2: the scenes, rows and new cards (summaries of 1 are worked out again)
SAME_VIEWING = 4 * 3600  # seconds: plays of one title closer than this are one viewing
# Seconds within which titles marked watched together (a whole series at once, Marcar como vista) are marks,
# not plays: two titles watched one after the other end at least a runtime apart
MARKED_TOGETHER = 90
COMPLETE = 0.7  # of a runtime the log saw watched: the title counts as watched
LEAST_MINUTES = 60  # a period with less watched has no summary
GENRES = 4  # genres on their card
OTHERS = 8  # titles beyond the series and the film of the month sent with the request, the most watched
CARDS = ("hours", "top", "favourites", "mosaic", "genres", "days", "anime", "unfinished", "suggest", "coming",
         "versus", "saved", "closing")
TITLES = 30  # titles kept, the most watched first
MOSAIC, MOSAIC_LEAST = 24, 8  # posters of the mosaic, at most and at least
TEXT_LIMIT = 90  # characters of a card's line
# The card's line as the skin draws it (Custom_1137_Wrapped.xml's wrappedline): Inter 34 in 1100 px, two lines
TEXT_BOX = ("inter-regular", 34, 1100, 2)
TEMPERATURE = 0.4  # at Gemini 3's default 1.0 Flash-Lite misspelt Spanish now and then (kodyfin.recap)
OUTPUT = 1024  # tokens the answer may take: seven short lines
AI_TRIES = 3  # requests per summary at most, one a day: then the cards keep their own words
AI_RETRY = 20 * 3600  # seconds before another try

# The AI's state of a summary's lines
PENDING, OK, FAILED, OFF = "pending", "ok", "failed", "off"

# kind: "month" or "year"; start and end: dates, end excluded
Period = namedtuple("Period", "kind start end")
# key: the title watched (a film or an episode, the same for its copies); title: what it belongs to (title_of);
# when: epoch seconds; minutes: watched; complete: the title was watched whole; source: "log", "trakt", "jellyfin"
Play = namedtuple("Play", "key title when minutes complete source")

PRIORITY = {"log": 0, "trakt": 1, "jellyfin": 2}
TICKS_PER_MINUTE = 600000000


# ----- the periods --------------------------------------------------------------------------------

def key_of(period):
    """'2026-11' for a month, '2026' for a year."""
    if period.kind == "year":
        return "{:04d}".format(period.start.year)
    return "{:04d}-{:02d}".format(period.start.year, period.start.month)


def offered(today):
    """The summaries offered on a day: the month before; in December the year first, January to November."""
    first = today.replace(day=1)
    before = (first - datetime.timedelta(days=1)).replace(day=1)
    periods = [Period("month", before, first)]
    if today.month == 12:
        periods.insert(0, Period("year", datetime.date(today.year, 1, 1), first))
    return periods


def epoch_of(day):
    """Local midnight of a date, as epoch seconds (the household's days are the device's)."""
    import time
    return int(time.mktime(day.timetuple()))


def local_day(when):
    return datetime.date.fromtimestamp(when)


def _epoch(value):
    """A date of Jellyfin's or Trakt's ("2026-11-29T18:21:00.0000000Z") as epoch seconds, or None."""
    match = re.match(r"(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})", value or "")
    if not match:
        return None
    return calendar.timegm(tuple(int(part) for part in match.groups()) + (0, 0, 0))


# ----- the plays ----------------------------------------------------------------------------------

def title_of(item, series=None, anime=()):
    """What a film or an episode belongs to: {"key", "kind" (Movie or Series), "id", "name", "year",
    "genres", "anime", "loved", "liked", "rating"}. An episode's is its series (series: {id: the series})."""
    from . import trakt
    raw = item.get("Genres") or []
    user = item.get("UserData") or {}
    if item.get("Type") == "Episode":
        show = (series or {}).get(item.get("SeriesId")) or {}
        raw = show.get("Genres") or raw
        ids = trakt.ids_of(show)
        key = next(("show:{}:{}".format(kind, ids[kind]) for kind in ("tmdb", "tvdb", "imdb") if ids.get(kind)),
                   "jf:" + str(item.get("SeriesId")))
        user = show.get("UserData") or {}
        title = {"key": key, "kind": "Series", "id": item.get("SeriesId") or "",
                 "name": item.get("SeriesName") or show.get("Name") or "", "year": show.get("ProductionYear"),
                 "rating": show.get("CommunityRating") or 0}
        own = item.get("SeriesId")
    else:
        ids = trakt.ids_of(item)
        key = next(("movie:{}:{}".format(kind, ids[kind]) for kind in ("tmdb", "imdb", "tvdb") if ids.get(kind)),
                   "jf:" + str(item.get("Id")))
        title = {"key": key, "kind": "Movie", "id": item.get("Id") or "", "name": item.get("Name") or "",
                 "year": item.get("ProductionYear"), "rating": item.get("CommunityRating") or 0}
        own = item.get("Id")
    title["genres"] = genre_names.distinct(raw, 3)
    title["anime"] = own in anime or "Anime" in raw
    title["loved"] = bool(user.get("IsFavorite"))
    title["liked"] = user.get("Likes") if isinstance(user.get("Likes"), bool) else None
    return title


def _play_key(item, series):
    """The names a film or an episode goes by: what Trakt knows it by (the same for its copies), and its
    Jellyfin id last, which the server's lists without ids (Seguir viendo's) still share."""
    from . import trakt
    show = series.get(item.get("SeriesId")) if item.get("Type") == "Episode" else None
    ref = trakt.media(item, show)
    return (trakt.keys_of(ref) if ref else []) + ["jf:" + str(item.get("Id"))]


def _runtime(item):
    return (item.get("RunTimeTicks") or 0) / TICKS_PER_MINUTE


def plays_of(start, end, played=(), in_progress=(), series=None, logged=(), history=(), anime=()):
    """The plays from start to before end (epoch seconds), one per viewing, oldest first.

    played: Jellyfin's played films and episodes (UserData, ProviderIds, Genres, RunTimeTicks); in_progress:
    started and not finished; series: {id: the series of those episodes, with ProviderIds, Genres and
    DisplayOrder}; logged: [(entry, item)] of kodyfin.playlog, each with the item it names (None: the server no
    longer has it); history: Trakt's plays ({"watched_at", "movie"} or {"watched_at", "episode", "show"});
    anime: the ids of the films and series that are anime."""
    from . import trakt
    series = series or {}
    found, by_key = [], {}

    def add(item, when, minutes, complete, source):
        if not item or when is None or item.get("Type") not in ("Movie", "Episode"):
            return
        keys = _play_key(item, series)
        known = next((by_key[key] for key in keys if key in by_key), None)
        key = known[0] if known else keys[0]  # a copy with fewer ids meets the others through one they share
        for name in keys:
            by_key.setdefault(name, (key, item))
        found.append(Play(key, title_of(item, series, anime), when, max(0.0, minutes), complete, source))

    for entry, item in logged:
        if item:
            runtime = _runtime(item)
            add(item, entry["start"], entry["minutes"], bool(runtime) and entry["minutes"] >= COMPLETE * runtime,
                "log")
    for item in played:
        user = item.get("UserData") or {}
        add(item, _epoch(user.get("LastPlayedDate")), _runtime(item), True, "jellyfin")
    for item in in_progress:
        user = item.get("UserData") or {}
        if not user.get("Played"):
            add(item, _epoch(user.get("LastPlayedDate")), (user.get("PlaybackPositionTicks") or 0) / TICKS_PER_MINUTE,
                False, "jellyfin")
    for entry in history:
        if not isinstance(entry, dict):
            continue
        ref = {"movie": entry["movie"]} if isinstance(entry.get("movie"), dict) else (
            {"show": entry.get("show") or {}, "episode": entry["episode"]} if isinstance(entry.get("episode"), dict)
            else None)
        keys = trakt.keys_of(ref) if ref else []
        match = next((by_key[key] for key in keys if key in by_key), None)
        if match:
            key, item = match
            found.append(Play(key, title_of(item, series, anime), _epoch(entry.get("watched_at")), _runtime(item),
                              True, "trakt"))
    plays = [play for play in _merged(_unmarked(found)) if start <= play.when < end]
    return sorted(plays, key=lambda play: play.when)


def _unmarked(plays):
    """The plays less the titles marked watched together: Jellyfin's and Trakt's dates of two or more titles
    within MARKED_TOGETHER of each other (Trakt has Jellyfin's marks once the sync sent them). The log's
    plays are always plays."""
    told = sorted((play for play in plays if play.source != "log" and play.when is not None),
                  key=lambda play: play.when)
    marks, run = set(), []
    for play in told + [None]:
        if run and (play is None or play.when - run[-1].when > MARKED_TOGETHER):
            if len({other.key for other in run}) > 1:
                marks.update(id(other) for other in run)
            run = []
        if play is not None:
            run.append(play)
    return [play for play in plays if play.when is not None and id(play) not in marks]


def _merged(plays):
    """One play per viewing: plays of a title less than SAME_VIEWING apart are one, the one of the source
    first in PRIORITY kept, and whole when any of them was."""
    kept = {}
    for play in sorted((play for play in plays if play.when is not None),
                       key=lambda play: (PRIORITY[play.source], play.when)):
        viewings = kept.setdefault(play.key, [])
        twin = next((place for place, other in enumerate(viewings) if abs(other.when - play.when) < SAME_VIEWING), None)
        if twin is None:
            viewings.append(play)
        elif play.complete and not viewings[twin].complete:
            viewings[twin] = viewings[twin]._replace(complete=True)
    return [play for viewings in kept.values() for play in viewings]


# ----- the summary --------------------------------------------------------------------------------

def _share(part, whole):
    return int(round(100.0 * part / whole)) if whole else 0


def _streak(days):
    """(length, first, last) of the longest run of days in a row, the latest of equal ones."""
    best, run = (0, None, None), None
    for day in sorted(days):
        run = (run[0] + 1, run[1], day) if run and day - run[2] == datetime.timedelta(days=1) else (1, day, day)
        if run[0] >= best[0]:
            best = run
    return best


def _brief(title):
    return {"id": title["id"], "name": title["name"], "year": title["year"], "kind": title["kind"],
            "genres": title["genres"], "anime": title["anime"]}


def summarize(plays, period, day_of=local_day):
    """The summary of a period's plays (plays_of), or None when too little was watched. Numbers only, and
    the titles' names, years, genres and Jellyfin ids (for their pictures)."""
    minutes = sum(play.minutes for play in plays)
    whole = [play for play in plays if play.complete]
    if minutes < LEAST_MINUTES or not whole:
        return None
    films = {play.key for play in whole if play.title["kind"] == "Movie"}
    episodes = {play.key for play in whole if play.title["kind"] == "Series"}
    shows = {play.title["key"] for play in whole if play.title["kind"] == "Series"}
    by_title = {}
    for play in plays:
        entry = by_title.setdefault(play.title["key"], {"title": play.title, "minutes": 0.0, "plays": 0,
                                                       "episodes": set(), "last": 0})
        entry["minutes"] += play.minutes
        entry["last"] = max(entry["last"], play.when)
        if play.complete:
            entry["plays"] += 1
            entry["episodes"].add(play.key)
    series = [entry for entry in by_title.values() if entry["title"]["kind"] == "Series" and entry["plays"]]
    top_series = max(series, key=lambda entry: (entry["minutes"], len(entry["episodes"]), entry["last"]), default=None)
    movies = [entry for entry in by_title.values() if entry["title"]["kind"] == "Movie" and entry["plays"]]
    top_film = max(movies, key=lambda entry: (entry["plays"], entry["title"]["loved"], entry["title"]["liked"] is True,
                                               entry["title"]["liked"] is not False, entry["title"]["rating"],
                                               entry["minutes"], entry["last"]), default=None)
    genre_minutes = {}
    for play in plays:
        names = play.title["genres"]
        for name in names:
            genre_minutes[name] = genre_minutes.get(name, 0.0) + play.minutes / len(names)
    top_genres = sorted(genre_minutes.items(), key=lambda pair: (-pair[1], pair[0]))[:GENRES]
    days = [0.0] * 7
    dates = set()
    for play in plays:
        day = day_of(play.when)
        days[day.weekday()] += play.minutes
        dates.add(day)
    weekday = max(range(7), key=lambda number: (days[number], -number))
    streak = _streak(dates)
    anime = sum(play.minutes for play in plays if play.title["anime"])
    ranked = sorted(by_title.values(), key=lambda entry: (-entry["minutes"], -entry["last"], entry["title"]["name"]))
    taken = {entry["title"]["key"] for entry in (top_series, top_film) if entry}
    others = [entry for entry in ranked if entry["title"]["key"] not in taken][:OTHERS]
    months = {}
    for play in plays:
        month = day_of(play.when).month
        months[month] = months.get(month, 0.0) + play.minutes
    top_genre = top_genres[0][0] if top_genres else None
    summary = {"kind": period.kind, "key": key_of(period), "start": period.start.isoformat(),
               "end": period.end.isoformat(), "minutes": int(round(minutes)),
               "hours": max(1, int(round(minutes / 60.0))), "films": len(films), "episodes": len(episodes),
               "series": len(shows), "days": [int(round(value)) for value in days], "weekday": weekday,
               "weekday_share": _share(days[weekday], minutes), "streak": streak[0],
               "streak_from": streak[1].isoformat() if streak[1] else "",
               "streak_to": streak[2].isoformat() if streak[2] else "", "active_days": len(dates),
               "dates": sorted(day.isoformat() for day in dates),
               "months": {str(month): int(round(value)) for month, value in sorted(months.items())},
               "anime_share": _share(anime, minutes),
               "genres": [{"name": name, "share": _share(value, minutes)} for name, value in top_genres],
               "others": [_brief(entry["title"]) for entry in others],
               # Every title watched, the most watched first: the top 5, the mosaic, the cards' pictures
               "titles": [dict(_brief(entry["title"]), minutes=int(round(entry["minutes"])), plays=entry["plays"],
                               episodes=len(entry["episodes"])) for entry in ranked[:TITLES]],
               "genre_title": next((entry["title"]["id"] for entry in ranked if top_genre in entry["title"]["genres"]),
                                   ""),
               "anime_title": next((entry["title"]["id"] for entry in ranked if entry["title"]["anime"]), ""),
               "texts": {}, "ai": {"state": PENDING, "tries": 0}}
    if top_series:
        summary["top_series"] = dict(_brief(top_series["title"]), episodes=len(top_series["episodes"]),
                                     hours=int(round(top_series["minutes"] / 60.0)))
    if top_film:
        title = top_film["title"]
        why = ("again" if top_film["plays"] > 1 else "loved" if title["loved"] else "liked" if title["liked"] is True
               else "")
        summary["top_film"] = dict(_brief(title), plays=top_film["plays"], why=why)
    return summary


def cards(summary):
    """The cards a summary shows, in order; a card with nothing to show is left out (no anime watched, no
    title begun and left, no previous month to compare with, nothing skipped yet)."""
    wanted = {"top": len(summary.get("titles") or ()) >= 2,
              "favourites": summary.get("top_series") or summary.get("top_film"),
              "mosaic": len(summary.get("titles") or ()) >= MOSAIC_LEAST,
              "genres": summary.get("genres"), "anime": summary.get("anime_share"),
              "unfinished": summary.get("unfinished"), "suggest": (summary.get("suggest") or {}).get("ids"),
              "coming": summary.get("coming"),
              "versus": summary.get("kind") == "month" and (summary.get("previous") or {}).get("minutes"),
              "saved": (summary.get("saved") or {}).get("seconds", 0) >= 60}
    return [card for card in CARDS if wanted.get(card, True)]


def previous_of(plays):
    """What the comparison needs of the month before (its plays): {"minutes", "genres": its first three}, or
    None when nothing was watched then."""
    minutes = sum(play.minutes for play in plays)
    if minutes < LEAST_MINUTES:
        return None
    found = {}
    for play in plays:
        for name in play.title["genres"]:
            found[name] = found.get(name, 0.0) + play.minutes / len(play.title["genres"])
    return {"minutes": int(round(minutes)),
            "genres": [name for name, _ in sorted(found.items(), key=lambda pair: (-pair[1], pair[0]))[:3]]}


def savings_of(entries):
    """What the skips saved in a period (kodyfin.playlog's savings: {"at", "kind", "seconds", "episodes"}):
    {"seconds", "skips" (intros and recaps), "credits", "filler" (episodes)}. A jump back (undo) takes its
    time off."""
    saved = {"seconds": 0, "skips": 0, "credits": 0, "filler": 0}
    for entry in entries:
        seconds = entry.get("seconds") or 0
        saved["seconds"] += seconds
        kind = entry.get("kind")
        if kind == "skip" and seconds > 0:
            saved["skips"] += 1
        elif kind == "credits":
            saved["credits"] += 1
        elif kind == "filler":
            saved["filler"] += entry.get("episodes") or 0
    saved["seconds"] = max(0, int(saved["seconds"]))
    return saved


def unfinished_of(plays, series, most=5):
    """The titles begun in the period and left (Lo que dejaste a medias), the latest first: a film whose
    last viewing was not whole, a series watched with episodes still unplayed (series: {id: the series with
    its user data}). [(id, kind)]."""
    last, whole = {}, set()
    for play in plays:
        key = play.title["id"]
        last[key] = max(last.get(key, (0, ""))[0], play.when), play.title["kind"]
        if play.complete and play.title["kind"] == "Movie":
            whole.add(key)
    found = []
    for key, (when, kind) in sorted(last.items(), key=lambda pair: -pair[1][0]):
        if kind == "Movie" and key not in whole:
            found.append((key, kind))
        elif kind == "Series" and ((series.get(key) or {}).get("UserData") or {}).get("UnplayedItemCount"):
            found.append((key, kind))
    return found[:most]


def coming_of(ledger, start, end, most=5):
    """The series followed whose next episode airs from start to before end (dates; kodyfin.following's
    ledger): [{"id", "date", "season", "episode"}], the soonest first, one per date and series name."""
    found, seen = [], set()
    for series_id, entry in (ledger or {}).items():
        nxt = (entry or {}).get("next")
        if not (entry or {}).get("follow") or not isinstance(nxt, list) or len(nxt) != 3:
            continue
        day = str(nxt[0])[:10]
        if not (start.isoformat() <= day < end.isoformat()) or (day, nxt[1], nxt[2]) in seen:
            continue
        seen.add((day, nxt[1], nxt[2]))
        found.append({"id": series_id, "date": day, "season": nxt[1], "episode": nxt[2]})
    return sorted(found, key=lambda entry: (entry["date"], entry["id"]))[:most]


def pictured(summary):
    """The ids whose names and pictures the cards need (the service asks for them in one go)."""
    ids = [(summary.get(name) or {}).get("id") for name in ("top_series", "top_film")]
    ids += [title["id"] for title in summary.get("titles") or ()][:MOSAIC]
    ids += [item_id for item_id, _ in summary.get("unfinished") or ()]
    ids += (summary.get("suggest") or {}).get("ids") or []
    ids += [entry["id"] for entry in summary.get("coming") or ()]
    return list(dict.fromkeys(item_id for item_id in ids if item_id))


# ----- the file -----------------------------------------------------------------------------------

def read(path):
    """{"version", "summaries": {key: summary or {"empty": True}}, "noticed": [keys]}; a fresh record
    when there is none or it cannot be read."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        data = None
    if not isinstance(data, dict) or data.get("version") != VERSION or not isinstance(data.get("summaries"), dict):
        return {"version": VERSION, "summaries": {}, "noticed": []}
    data.setdefault("noticed", [])
    return data


def write(path, data):
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(data, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)


def ready(data, today):
    """The summaries to show that day, the year's first: [summary]."""
    found = []
    for period in offered(today):
        summary = data["summaries"].get(key_of(period))
        if summary and not summary.get("empty"):
            found.append(summary)
    return found


def missing(data, today):
    """The periods offered that day that have no summary worked out yet."""
    return [period for period in offered(today) if key_of(period) not in data["summaries"]]


def keep_offered(data, today):
    """Forgets the summaries no longer offered (their notices too)."""
    keys = {key_of(period) for period in offered(today)}
    data["summaries"] = {key: value for key, value in data["summaries"].items() if key in keys}
    data["noticed"] = [key for key in data.get("noticed") or [] if key in keys]


def ai_due(summary, now):
    """Whether a summary's lines should be asked for now (epoch seconds)."""
    state = summary.get("ai") or {}
    if summary.get("empty") or state.get("state") != PENDING or state.get("tries", 0) >= AI_TRIES:
        return False
    return now >= (state.get("retry") or 0)


# ----- the cards' lines, from Gemini -------------------------------------------------------------

WEEKDAYS = ("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
MONTHS = ("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre",
          "noviembre", "diciembre")
KIND_WORDS = {"Movie": "película", "Series": "serie"}

SYSTEM = """Escribes las frases de «Tu mes en Kodyfin» (o «Tu año», en diciembre), el resumen de lo que se vio en la tele de una casa de España con Kodyfin, al estilo de Spotify Wrapped: cálidas, con chispa y concretas.
Reglas:
1. Escribe en español de España y habla de tú, en singular, a quien ve la tele («has visto», «tu»), nunca en plural («habéis», «vuestro»).
2. Cada frase es corta, de 40 a 90 caracteres, natural y sin punto final.
3. Usa solo los datos que te doy. No inventes ni deduzcas nada: ni cifras nuevas, ni cuentas, ni equivalencias («casi dos días»), ni comparaciones con otros meses, ni gustos, ni nada de lo que pasa en los títulos.
4. Las cifras van con números y tal como vienen en los datos. Los títulos van entre «» y tal como vienen.
5. Nada de superlativos vacíos («obra maestra», «increíble»), ni emojis.
6. Cada frase habla de lo suyo y no repite lo que dice otra.
7. Cada tarjeta ya muestra en grande su cifra principal: la frase no la repite sin más, la cuenta desde otro ángulo con otro dato (un título, un género, el día)."""

TASKS = {"hours": "las horas vistas, con lo que más horas se llevó",
         "favourites": "la serie y la película del mes, con sus datos (episodios, horas, veces vista)",
         "genres": "cómo se reparten los géneros, con un título del primero",
         "days": "el día de la semana que más ve y su racha", "anime": "el anime frente al resto, con un título de anime",
         "closing": "una despedida cálida que recoja algo de los datos, sin repetir las horas, las películas ni los "
                    "episodios, y diga hasta {next}"}


def _line(title):
    parts = [str(title["year"])] if title.get("year") else []
    parts.append(KIND_WORDS.get(title.get("kind"), "título") + (" de anime" if title.get("anime") else ""))
    if title.get("genres"):
        parts.append(", ".join(title["genres"]))
    return "«{}» ({})".format(title["name"], "; ".join(parts))


def _period_name(summary):
    start = datetime.date.fromisoformat(summary["start"])
    if summary["kind"] == "year":
        return "{} (de enero a noviembre)".format(start.year)
    return "{} de {}".format(MONTHS[start.month - 1], start.year)


def _next_name(summary):
    start = datetime.date.fromisoformat(summary["start"])
    if summary["kind"] == "year":
        return str(start.year + 1)
    return MONTHS[start.month % 12]


def written_cards(summary):
    """The cards of a summary that take a line of Gemini's."""
    return [card for card in cards(summary) if card in TASKS]


def prompt(summary):
    """(system, prompt, schema) of the request for the lines of a summary's cards."""
    shown = cards(summary)
    lines = ["Resumen de {}:".format(_period_name(summary)),
             "- Horas vistas: {}".format(summary["hours"]),
             "- Películas: {}; episodios: {} de {} series".format(summary["films"], summary["episodes"], summary["series"])]
    if summary.get("top_series"):
        top = summary["top_series"]
        lines.append("- La serie del mes: {}: {} episodios, {} horas".format(_line(top), top["episodes"], top["hours"]))
    if summary.get("top_film"):
        top = summary["top_film"]
        note = {"again": ", vista {} veces".format(top["plays"]), "loved": ", le encanta", "liked": ", le gusta"}
        lines.append("- La película del mes: {}{}".format(_line(top), note.get(top.get("why"), "")))
    if summary.get("genres"):
        lines.append("- Géneros: " + ", ".join("{} {} %".format(entry["name"], entry["share"])
                                               for entry in summary["genres"]))
    lines.append("- El día que más ve: {} ({} % de las horas); su racha más larga: {} días seguidos; {} días con "
                 "algo visto".format(WEEKDAYS[summary["weekday"]], summary["weekday_share"], summary["streak"],
                                     summary["active_days"]))
    if "anime" in shown:
        lines.append("- Anime: {} % de las horas; el resto: {} %".format(summary["anime_share"],
                                                                        100 - summary["anime_share"]))
    if summary.get("others"):
        lines.append("- Más títulos que vio: " + "; ".join(_line(title) for title in summary["others"]))
    written = written_cards(summary)
    tasks = ["- {}: {}".format(card, TASKS[card].format(next=_next_name(summary))) for card in written]
    text = "\n".join(lines) + "\n\nEscribe una frase para cada tarjeta, sobre:\n" + "\n".join(tasks)
    schema = {"type": "object", "properties": {card: {"type": "string"} for card in written}, "required": written}
    return SYSTEM, text, schema


NUMBER = re.compile(r"\d+(?:[.,]\d+)?")
QUOTED = re.compile(r"«([^»]*)»")
PLURAL = re.compile(r"\b(os|vosotr\w*|vuestr\w*|ten[eé]is|hab[eé]is|visteis|veis|sois|est[aá]is)\b", re.I)
# The genres a line may not claim unless the summary has them, as plain words (singular, a plural s allowed);
# words used for other things too (historia, familia, música) are left out
GENRE_WORDS = ("accion", "animacion", "aventura", "belica", "ciencia ficcion", "comedia", "documental", "drama",
               "fantasia", "romance", "romantica", "suspense", "thriller", "terror", "western", "misterio", "crimen")


def allowed_numbers(summary):
    """Every number a line may give: the summary's, the years of the titles sent and of the period, as text."""
    numbers = {summary[name] for name in ("hours", "films", "episodes", "series", "weekday_share", "streak",
                                          "active_days")}
    if "anime" in cards(summary):
        numbers |= {summary["anime_share"], 100 - summary["anime_share"]}
    numbers |= {entry["share"] for entry in summary.get("genres") or ()}
    for name in ("top_series", "top_film"):
        numbers |= {value for field, value in (summary.get(name) or {}).items()
                    if field in ("episodes", "hours", "plays", "year") and isinstance(value, int)}
    numbers |= {title["year"] for title in summary.get("others") or () if title.get("year")}
    year = datetime.date.fromisoformat(summary["start"]).year
    numbers |= {year, year + 1} if summary["kind"] == "year" else {year}
    return {str(number) for number in numbers}


def sent_titles(summary):
    """{plain name: (its genres' plain names, whether it is anime)} of the titles sent."""
    from . import ai
    titles = [summary.get(name) for name in ("top_series", "top_film")] + list(summary.get("others") or ())
    return {ai.plain(title["name"]): ({ai.plain(name) for name in title.get("genres") or ()}, bool(title.get("anime")))
            for title in titles if title and title.get("name")}


def sent_genres(summary):
    from . import ai
    names = [entry["name"] for entry in summary.get("genres") or ()]
    for title in [summary.get("top_series"), summary.get("top_film")] + list(summary.get("others") or ()):
        names += (title or {}).get("genres") or []
    return {ai.plain(name) for name in names}


def check(text, summary):
    """A line of Gemini's as it may show, or "" when it says something the summary does not."""
    from . import ai, fit
    text = " ".join(str(text or "").split()).strip(" \"'“”")
    if text.endswith(".") and not text.endswith("..."):
        text = text[:-1].rstrip()
    if not text or len(text) > TEXT_LIMIT or ai.BANNED.search(text) or PLURAL.search(text):
        return ""
    allowed = allowed_numbers(summary)
    if any(number not in allowed for number in NUMBER.findall(text)):
        return ""
    titles = sent_titles(summary)
    if any(ai.plain(title) not in titles for title in QUOTED.findall(text)) or text.count("«") != text.count("»"):
        return ""
    plain = ai.plain(text)
    weekday = ai.plain(WEEKDAYS[summary["weekday"]])
    for day in WEEKDAYS:
        if ai.plain(day) != weekday and re.search(r"\b{}s?\b".format(ai.plain(day)), plain):
            return ""
    months = {_next_name(summary)} | ({MONTHS[datetime.date.fromisoformat(summary["start"]).month - 1]}
                                      if summary["kind"] == "month" else set())
    for month in MONTHS:
        if month not in months and re.search(r"\b{}\b".format(month), plain):
            return ""
    genres = sent_genres(summary)
    named = [word for word in GENRE_WORDS if re.search(r"\b{}s?\b".format(word), plain)]
    if any(not any(word in genre for genre in genres) for word in named):
        return ""
    anime = re.search(r"\banimes?\b", plain)
    if anime and "anime" not in cards(summary):
        return ""
    # A genre named beside titles is said of them: each must be of a genre named (Flash-Lite put a
    # science-fiction film under "El drama domina, con títulos como…"), or anime when anime is named
    quoted = [titles[ai.plain(title)] for title in QUOTED.findall(text)]
    if named and any(not any(word in genre for word in named for genre in own) for own, _ in quoted):
        return ""
    if anime and not named and any(not is_anime for _, is_anime in quoted):
        return ""
    if not fit.fits(text, *TEXT_BOX):
        return ""
    return text[:1].upper() + text[1:]


def settle(answer, summary):
    """{card: line} of the answer's lines that pass check()."""
    found = {}
    for card in written_cards(summary):
        line = check(answer.get(card) if isinstance(answer, dict) else "", summary)
        if line:
            found[card] = line
    return found


def ask(client, summary, budget=None):
    """Asks Gemini for a summary's lines: ({card: line} that passed, the Answer). AiError when none came."""
    from . import ai
    system, text, schema = prompt(summary)
    answer = client.generate(system, text, schema, max_output=OUTPUT, budget=budget or ai.DAILY_BUDGET,
                             temperature=TEMPERATURE)
    return settle(answer.data, summary), answer


def settle_ai(summary, now, texts=None, error=None, on=True):
    """Notes how a summary's request went (now: epoch seconds): its lines, or another try a day later, up to
    AI_TRIES; with the AI off or no key, the cards keep their own words."""
    state = summary.setdefault("ai", {"state": PENDING, "tries": 0})
    if not on:
        state.update(state=OFF)
        return summary
    if texts is not None:
        summary["texts"] = texts
        state.update(state=OK, tries=state.get("tries", 0) + 1)
        state.pop("retry", None)
        return summary
    state["tries"] = state.get("tries", 0) + 1
    if state["tries"] >= AI_TRIES:
        state.update(state=FAILED)
        state.pop("retry", None)
    else:
        state["retry"] = int(now + AI_RETRY)
    if error is not None:
        state["error"] = getattr(error, "kind", "error")
    return summary
