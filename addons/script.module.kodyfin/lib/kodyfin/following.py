"""The series the user watches (spec: Experience additions): Nuevo episodio and Nueva temporada on
their cards (mockup 83), when their next episode airs (Próximamente, mockups 84 and 85), and the
notice on Inicio when one arrives.

The service keeps a ledger in the plugin's profile (FILENAME), every copy of a series under its own
id with the same entry:

  {"version": 1, "source": <serverindex.fingerprint>, "made": <stamp>,
   "series": {<series id>: {"watched": <stamp: the last episode played>,
                            "season": <the highest season played>,
                            "newest": [<stamp>, <season>],      the newest episode, when it came after
                            "next": [<date>, <season>, <episode>],  TMDb's next to air, when followed
                            "follow": true}}}                  in Mi lista, or played lately

The daily work makes it whole (dailyrows.make: what the user played in the last year, the newest
episode of the few series that got one since, the favourites, TMDb's next episodes, kept a day),
and the service writes one series at once after an episode of it plays (watched), so its label
goes as soon as the episode is seen.

The plugin decides at row time from what the row already has, with no request: a series card's
DateLastMediaAdded and unplayed count, a Seguir viendo card's episode (label); the page or the hero
says when the next one comes (upcoming). Pure: the caller passes paths, dates and texts.
"""

import datetime
import json
import os
import re

VERSION = 1
FILENAME = "following.json"  # in the plugin's profile, beside discovery.json
NOTIFIED = "notified.json"  # in the plugin's page cache: the episodes the notice has named

# A label shows while what arrived is this recent: the season tabs' accent dot keeps the same
# window (kodyfin.pages.FRESH_DAYS), so a card's label and its page's dot agree
FRESH_DAYS = 14
FOLLOW_DAYS = 60  # Próximamente: a series played this lately is followed, as one in Mi lista
NEWEST_A_DAY = 40  # series asked for their newest episode by the daily work, the latest watched first
NEXT_A_DAY = 60  # followed series asked to TMDb for their next episode
KEEP_NEXT = datetime.timedelta(days=1)
LABELS = ("episode", "season")
NOTIFIED_KEEP = 200

_STAMP = re.compile(r"(\d{4})-(\d{2})-(\d{2})(?:T(\d{2}):(\d{2}):(\d{2}))?")


def parse(value):
    """A server date ("2026-11-20T21:00:00.0000000Z" or "2026-12-05") as a naive UTC datetime, or None."""
    match = _STAMP.match(value or "")
    if not match:
        return None
    return datetime.datetime(*(int(part or 0) for part in match.groups()))


def stamp(moment):
    return moment.strftime("%Y-%m-%dT%H:%M:%SZ")


def _season(item):
    number = item.get("ParentIndexNumber")
    return number if isinstance(number, int) and number > 0 else 0


# ----- the ledger (the service) ---------------------------------------------------------------

def watched_series(group_of, episodes):
    """{title key: (last played, highest season)} from episodes the user played or began (with their
    user data's LastPlayedDate); group_of maps a series copy id to its title key."""
    found = {}
    for item in episodes:
        key = group_of.get(item.get("SeriesId"))
        when = parse((item.get("UserData") or {}).get("LastPlayedDate"))
        if not key or not when:
            continue
        last, season = found.get(key, (None, 0))
        found[key] = (max(last, when) if last else when, max(season, _season(item)))
    return found


def build(titles, group_of, episodes, favourites, now):
    """The ledger's entries by title key, before newest and next: {key: {"watched", "season",
    "follow"}}. titles: {key: catalog title} (its copies); favourites: ids of the favourite series
    (any copy). A series favourite but never played is followed too (Próximamente), with no
    watched date (so no label)."""
    seen = watched_series(group_of, episodes)
    liked = {group_of.get(item_id) for item_id in favourites} - {None}
    liked = {key for key in liked if key in titles and titles[key].kind == "Series"}  # films are favourites too
    lately = now - datetime.timedelta(days=FOLLOW_DAYS)
    entries = {}
    for key in set(seen) | liked:
        if key not in titles:
            continue
        entry = {}
        if key in seen:
            entry["watched"], entry["season"] = stamp(seen[key][0]), seen[key][1]
        if key in liked or (key in seen and seen[key][0] >= lately):
            entry["follow"] = True
        entries[key] = entry
    return entries


def wants_newest(entry, added):
    """Whether the daily work asks for a series' newest episode: something came after it was
    watched, lately enough to be labelled (added: the series' newest content, from the index)."""
    watched, newest = parse(entry.get("watched")), parse(added)
    return bool(watched and newest and newest > watched)


def by_copy(entries, titles):
    """The ledger's series: every copy of each title under its own id."""
    return {copy.id: entry for key, entry in entries.items() for copy in titles[key].copies}


def write(path, data):
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(data, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)


def load(path, source=None):
    """{series id: entry}, or {} when there is none yet, unreadable, of another layout or (with
    source) of another server or user."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return {}
    if not isinstance(data, dict) or data.get("version") != VERSION:
        return {}
    if source is not None and data.get("source") != source:
        return {}
    series = data.get("series")
    return series if isinstance(series, dict) else {}


def watched(path, series_ids, season, when):
    """After an episode of a series played: its copies (series_ids) were watched at when (naive UTC),
    up to season. Writes the ledger at once; False when there is no ledger yet (the daily work
    makes it)."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return False
    if not isinstance(data, dict) or data.get("version") != VERSION or not isinstance(data.get("series"), dict):
        return False
    template = next((data["series"][item_id] for item_id in series_ids if item_id in data["series"]), {})
    entry = dict(template)
    last = parse(entry.get("watched"))
    entry["watched"] = stamp(max(last, when) if last else when)
    entry["season"] = max(entry.get("season") or 0, season or 0)
    entry["follow"] = True
    entry.pop("newest", None)  # what came before is seen; the next daily work looks again
    for item_id in series_ids:
        data["series"][item_id] = entry
    write(path, data)
    return True


# ----- labels (the plugin) ---------------------------------------------------------------------

def label(entry, added, now, season=None, unplayed=None, played=False):
    """Nuevo episodio ("episode"), Nueva temporada ("season") or "" for a card (mockup 83).

    entry: the ledger's for its series (none: never watched, no label); added: what arrived last (a
    series card's DateLastMediaAdded, a Seguir viendo card's DateCreated); now: naive UTC. It shows
    when that came after the last episode watched, within FRESH_DAYS, and is not seen yet (a series
    card: unplayed episodes left, not watched whole). season: a Seguir viendo card's own episode's
    season, which decides it; a series card goes by the newest episode the daily work saw, or says
    Nuevo episodio when that one came later."""
    if not entry or played or unplayed == 0:
        return ""
    last, arrived = parse(entry.get("watched")), parse(added)
    if not last or not arrived or arrived <= last or now - arrived > datetime.timedelta(days=FRESH_DAYS):
        return ""
    if season is None:
        newest = entry.get("newest")
        if isinstance(newest, list) and len(newest) == 2 and parse(newest[0]) \
                and parse(newest[0]) >= arrived - datetime.timedelta(days=1):
            season = newest[1]
    return "season" if season and season > (entry.get("season") or 0) else "episode"


# The widths the skin draws a label at (NewTag in Includes.xml): its texts in Spanish and English
LABEL_WIDTHS = (112, 120, 148, 160)


def label_width(text):
    """The label's width in its look (JetBrains Mono SemiBold 15: 9 px a character, 7 px padding
    and 1.5 px of line a side, Kodi's text 2 % wider): the narrowest of LABEL_WIDTHS it fits."""
    needed = len(text) * 9 * 1.02 + 2 * 8.5
    return next((width for width in LABEL_WIDTHS if width >= needed), LABEL_WIDTHS[-1])


# ----- Próximamente (the plugin) ------------------------------------------------------------

class Texts(object):
    """Templates. English here; the plugin fills them from its strings.po."""
    episode = "New episode {when}"
    season = "New season {when}"
    today = "today"
    tomorrow = "tomorrow"
    weekday = "on {weekday} {day}"
    date = "on {month} {day}"
    date_year = "on {month} {day}, {year}"
    weekdays = "Monday Tuesday Wednesday Thursday Friday Saturday Sunday"
    months = "January February March April May June July August September October November December"
    reference = "S{season} · E{episode}"
    # The notice on Inicio
    one = "New episode of {title}"
    one_season = "New season of {title}"
    two = "New episodes of {first} and {second}"
    more = "New episodes of {first} and {count} more shows"


def when_text(day, today, texts):
    """When a day comes, as Próximamente's line says it: "hoy", "mañana", "el viernes 5" within the
    week, else "el 12 de diciembre" (and the year when it differs); "" for a day passed."""
    days = (day - today).days
    if days < 0:
        return ""
    if days == 0:
        return texts.today
    if days == 1:
        return texts.tomorrow
    if days < 7:
        return texts.weekday.format(weekday=texts.weekdays.split()[day.weekday()], day=day.day)
    if day.year == today.year:
        return texts.date.format(month=texts.months.split()[day.month - 1], day=day.day)
    return texts.date_year.format(month=texts.months.split()[day.month - 1], day=day.day, year=day.year)


def upcoming(entry, today, texts):
    """(line, reference) for a followed series whose next episode TMDb knows ("Nuevo episodio el
    viernes 5", "T2 · E7"), or ("", ""). today: the local date; an air date already passed says
    nothing (the episode is due, and its label will say when it arrives). Nueva temporada for a
    season's first episode, but the first season's."""
    nxt = (entry or {}).get("next")
    if not (entry or {}).get("follow") or not isinstance(nxt, list) or len(nxt) != 3:
        return "", ""
    moment = parse(nxt[0])
    if not moment:
        return "", ""
    when = when_text(moment.date(), today, texts)
    if not when:
        return "", ""
    season, episode = nxt[1], nxt[2]
    premiere = episode == 1 and isinstance(season, int) and season > 1
    line = (texts.season if premiere else texts.episode).format(when=when)
    reference = texts.reference.format(season=season, episode=episode) if season and episode else ""
    return line, reference


# ----- the notice on Inicio (the plugin) ------------------------------------------------------

def arrivals(cards, notified):
    """The Seguir viendo cards whose episode arrived since its series was watched and that no
    notice named yet: [(episode id, series title, label)], in the row's order. cards: [(episode
    id, series title, label)] of the row's labelled cards; notified: the ids already named."""
    return [card for card in cards if card[2] and card[0] not in notified]


def notice(found, texts):
    """The notice's one line for arrivals ([(id, title, label)]), or ""."""
    titles = []
    for _, title, _ in found:
        if title and title not in titles:
            titles.append(title)
    if not titles:
        return ""
    if len(titles) == 1:
        seasons = all(kind == "season" for _, _, kind in found)
        return (texts.one_season if seasons else texts.one).format(title=titles[0])
    if len(titles) == 2:
        return texts.two.format(first=titles[0], second=titles[1])
    return texts.more.format(first=titles[0], count=len(titles) - 1)


def load_notified(path):
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return []
    return [item for item in data if isinstance(item, str)] if isinstance(data, list) else []


def save_notified(path, ids):
    write(path, list(ids)[-NOTIFIED_KEEP:])
