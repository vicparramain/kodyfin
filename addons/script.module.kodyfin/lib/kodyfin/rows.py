"""Which items make up the rows of Inicio. Pure functions: no Kodi, no network."""

import re
from collections import namedtuple

# "01.- Novedades Películas", "1. Cine", "03 - Estrenos": digits followed by punctuation,
# or by a spaced dash. "4K Películas" or "2001 Odisea" keep their digits.
_PREFIX = re.compile(r"^\s*\d+\s*(?:[.)\]:_]+\s*[-–—]?|[-–—])\s*")

Library = namedtuple("Library", "id name kind")
# A card of Seguir viendo: the item, whether it is its series' next episode, and when: the activity it
# is ordered by (moment(): its last play, or a next episode's arrival), which the merge with the other
# services' cards compares (by_activity)
Entry = namedtuple("Entry", "item next_up when", defaults=("",))

_KINDS = {"movies": "movies", "tvshows": "shows"}


def strip_prefix(name):
    """Library name for display, without the numeric prefix used to order libraries."""
    stripped = _PREFIX.sub("", name or "", count=1)
    return stripped or (name or "")


def libraries(views):
    """Movie and show libraries in server order, with display names. Other kinds are ignored."""
    return [Library(view["Id"], strip_prefix(view.get("Name")), _KINDS[view["CollectionType"]])
            for view in views if view.get("CollectionType") in _KINDS]


# Libraries kodyfin never shows (the user's choice): Estrenos cine holds poor, low-quality copies
# nobody watches. The server index still reads them, so their films count as copies of the same
# film elsewhere, but such a copy is never the one played or offered.
HIDDEN_LIBRARIES = ("Estrenos cine",)


def hidden_ids(views):
    """The ids of the libraries kodyfin never shows."""
    return {library.id for library in libraries(views) if library.name in HIDDEN_LIBRARIES}


# Libraries kept out of Inicio's recommendation rows (Porque viste, Recomendado para ti, De tus
# géneros, Termina la saga) unless that leaves a row empty: Jellyfin's suggestions mix libraries,
# so children's titles would turn up among the rest (spec: Library filter). Anime came back in on
# 29 November 2026: the household watches it.
DISCOVERY_SKIP = ("Películas Infantil", "Series infantiles")


def discovery_skip_ids(views):
    """The ids of the libraries the recommendation rows leave out."""
    return {library.id for library in libraries(views) if library.name in DISCOVERY_SKIP}


def named_ids(views, word):
    """The ids of the libraries whose name holds a word ("anime": Películas Anime, Series Anime;
    "miniseries"), whatever its case: what the AI may say of their titles (kodyfin.reasons)."""
    return {library.id for library in libraries(views) if word in (library.name or "").casefold().split()}


def shown_libraries(views, left_out=()):
    """Inicio's Bibliotecas: every movie and series library in server order, but the hidden ones
    and those the user left out of Inicio in Ajustes (left_out: their ids)."""
    left_out = set(left_out)
    return [library for library in libraries(views)
            if library.name not in HIDDEN_LIBRARIES and library.id not in left_out]


def rail_library(views, kind, left_out=(), counts=None):
    """The library whose grid the rail's Películas (kind movies) or Series (shows) opens while the server
    index is not whole (with one, they show every library of their kind in one grid): of those Inicio's
    Bibliotecas shows, the one of that kind with the most titles (counts: {library id: titles}, the count
    its tile shows), the first in server order on a tie or with no counts (no server index yet); of every
    library of that kind but the hidden ones when Ajustes left them all out of Inicio. None without one.
    The friend's server keeps its new films in a library of their own, ordered first (01.- Novedades
    Películas): the first would open only those."""
    candidates = ([library for library in shown_libraries(views, left_out) if library.kind == kind]
                  or [library for library in shown_libraries(views) if library.kind == kind])
    if not candidates:
        return None
    counts = counts or {}
    return max(candidates, key=lambda library: counts.get(library.id, 0))  # the first of the largest


def novedades_library(libraries):
    """The library Novedades en pelis shows: the first movie library ("Novedades Películas")."""
    return next((library for library in libraries if library.kind == "movies"), None)


def library_rows(libraries):
    """The libraries with a row of their own on Inicio, after Bibliotecas: all of them but the
    one Novedades en pelis already shows, whose row would repeat it."""
    novedades = novedades_library(libraries)
    return [library for library in libraries if library != novedades]


# ----- Inicio's library rows and the grids ------------------------------------------------

# What a library lists: its movies, or its series (not their seasons or episodes).
ITEM_TYPES = {"movies": "Movie", "shows": "Series"}

# A library's sort orders as the server's sortBy and sortOrder; the name breaks ties.
# Date added is when a film arrived, and for a series when its newest episode did
# (DateLastContentAdded), so a series with a new season comes first.
SORTS = {
    "added": {"movies": ("DateCreated,SortName", "Descending,Ascending"),
              "shows": ("DateLastContentAdded,SortName", "Descending,Ascending")},
    "title": ("SortName", "Ascending"),
    "year": ("ProductionYear,SortName", "Descending,Ascending"),
    "rating": ("CommunityRating,SortName", "Descending,Ascending"),
}


def sort_params(sort, kind):
    """(sortBy, sortOrder) for the items of a library of this kind. Unknown sorts: date added."""
    choice = SORTS.get(sort) or SORTS["added"]
    if isinstance(choice, dict):
        return choice.get(kind) or choice["movies"]
    return choice


def missing(have, shown, total=None):
    """(startIndex, limit) a grid still has to fetch to show `shown` items while it holds
    `have`, or None. Once the server has told the library's total, that caps it."""
    wanted = shown if total is None else min(shown, total)
    return (have, wanted - have) if wanted > have else None


# ----- Seguir viendo: Netflix's Continue Watching (spec: Seguir viendo) ---------------------

# A title nobody touched for this long leaves the row: Jellyfin's own web client lets a series go
# from its Next Up after a year (its nextUpDateCutoff), and Netflix lets old titles go too.
CUTOFF_DAYS = 365
# The user's latest played episodes, which date each next episode by its series' last play. One
# request beside the row's two; the server's cost (about half a second) hardly grows with it, and
# 100 reach back a week or two even past a season marked watched at once.
PLAYED_WINDOW = 100
# Without a credits mark, a title is in its credits past this share of its length: Jellyfin's own
# line (past it the server counts the title watched and keeps no position) and the service's
# (skips.ENDED).
ENDED = 0.9
TICKS_PER_SECOND = 10 ** 7

_MOMENT = re.compile(r"(\d{4}-\d{2}-\d{2})(?:T(\d{2}:\d{2}:\d{2})(?:\.(\d+))?)?")


def moment(value):
    """A server date as text that sorts as the date does, "" for none: Jellyfin writes seven
    decimals, fewer when they end in zeros ("…19.434186Z")."""
    match = _MOMENT.match(value or "")
    if not match:
        return ""
    day, clock, fraction = match.groups()
    return "{}T{}.{}".format(day, clock or "00:00:00", (fraction or "").ljust(7, "0")[:7])


def last_played(item):
    """When the item was last played or begun (its user data's LastPlayedDate), as moment()."""
    return moment((item.get("UserData") or {}).get("LastPlayedDate"))


def _place(item):
    """An episode's place in its series: (season, number)."""
    return item.get("ParentIndexNumber") or 0, item.get("IndexNumber") or 0


def finished(item, credits_at=None):
    """Watched to its credits: Played (the server's own state) with a position in its credits, which
    start credits_at seconds in (the segment marks), else at ENDED of its length. The service marks
    a title watched at its credits, yet a stop there leaves the position JellyCon reported, under
    the server's 90 %. Played with a position before the credits is a rewatch in progress."""
    user = item.get("UserData") or {}
    position = (user.get("PlaybackPositionTicks") or 0) / float(TICKS_PER_SECOND)
    if not user.get("Played") or position <= 0:
        return False
    if credits_at:
        return position >= credits_at
    runtime = (item.get("RunTimeTicks") or 0) / float(TICKS_PER_SECOND)
    return bool(runtime) and position >= ENDED * runtime


def hide_key(item):
    """What Quitar de Seguir viendo remembers: the card's series (or film) and where it stood.

    The card comes back by itself once that changes: more of the film watched, or another
    episode in progress or next. Returns (key, marker).
    """
    position = (item.get("UserData") or {}).get("PlaybackPositionTicks") or 0
    if item.get("Type") == "Episode" and item.get("SeriesId"):
        return item["SeriesId"], "{}:{}".format(item.get("Id"), position)
    return item.get("Id"), "{}:{}".format(item.get("Id"), position)


HIDDEN_KEPT = 200  # Quitar de Seguir viendo's records kept, the newest: plenty


def hidden_with(hidden, key, marker):
    """The cards taken out of Seguir viendo ({key: marker}: hide_key's, or kodyfin.apps.hide_key's for
    another service's card) with one more, the newest HIDDEN_KEPT."""
    out = {name: value for name, value in (hidden or {}).items() if name != key}
    out[key] = marker
    return dict(list(out.items())[-HIDDEN_KEPT:])


def continue_watching(resume, next_up, limit=20, hidden=None, played=(), credits=None, since="",
                      window=PLAYED_WINDOW):
    """Seguir viendo, as Netflix's Continue Watching: one card per title, the most recent activity
    first, in progress or next alike.

    resume: the items in progress (/UserItems/Resume); next_up: the next episode of each series being
    watched (/Shows/NextUp); both in the server's order, the most recent first. played: the user's
    latest played episodes (PLAYED_WINDOW of them, the most recent first).
    - Each card counts by its title's last activity (LastPlayedDate): a film by its own; a series by
      the latest play or start of any of its episodes, so an episode begun for a few seconds counts,
      and so do plays elsewhere, at the date the server has. A next episode whose series the window
      does not reach takes the date of the next one after it in the server's order, which ranks
      series so. Ties keep the server's orders, in progress first.
    - A series shows its episode in progress, or its next episode when that one is finished, or when
      a later episode was played or begun since it was left. Finished (Played with a position in its
      credits): a film leaves the row, an episode's series moves on. credits: {item id: second its
      credits start}, from the segment marks.
    - A new arrival counts as activity: a series caught up on (its next episode came after its last
      play: DateCreated, when the server first listed it) is back at the front, at that episode's
      arrival, as Netflix brings back a show with new episodes. A series the window does not reach
      was last played before the window's oldest play, when the window is full (window: how many
      were asked for), unless its next episode is its first: it was never caught up on.
    - since: a moment() before which a title is let go ("" keeps them all), by its last activity, so
      a series abandoned that long stays out whatever arrives. A series that has no next episode is
      not in next_up.
    hidden: {key: marker} from hide_key for cards the user took out of the row.
    """
    hidden = hidden or {}
    credits = credits or {}
    # What each series had played or begun: (place, moment) of its episodes
    episodes = {}
    for item in list(played) + list(resume) + list(next_up):
        when = last_played(item)
        if item.get("Type") == "Episode" and item.get("SeriesId") and when:
            episodes.setdefault(item["SeriesId"], []).append((_place(item), when))

    def latest(series, after=None):
        return max((when for place, when in episodes.get(series, ()) if after is None or place > after), default="")

    upcoming = {}
    for item in next_up:
        upcoming.setdefault(item.get("SeriesId"), item)
    # The next episodes' last activity; one without, the nearest after it in the server's order
    active, carry = [latest(item.get("SeriesId")) for item in next_up], ""
    for n in range(len(active) - 1, -1, -1):
        active[n] = carry = active[n] or carry
    # How far back the window reaches: every play before its oldest is missing from it
    reach = min((last_played(item) for item in played), default="") if len(played) >= window else ""

    def arrival(item):
        """The next episode's arrival when it came after its series' last play, else ""."""
        arrived = moment(item.get("DateCreated"))
        known = latest(item.get("SeriesId"))
        # Without a known play: before the window, if it is full, unless the series has none at all
        # (Next Up may offer a first episode never begun)
        caught_up = arrived > known if known else bool(reach) and arrived >= reach and _place(item) > (1, 1)
        return arrived if arrived and caught_up else ""

    cards, claimed = [], set()
    for item in resume:
        series = item.get("SeriesId") if item.get("Type") == "Episode" else None
        if series in claimed:
            continue
        if finished(item, credits.get(item.get("Id"))):
            continue  # a film leaves; a series moves on to its next episode
        if series and series in upcoming and latest(series, after=_place(item)) > last_played(item):
            continue  # moved on: a later episode was played or begun since this one was left
        if series:
            claimed.add(series)  # hidden or not: its next episode must not stand in for it
        key, marker = hide_key(item)
        if hidden.get(key) != marker:
            when = latest(series) if series else last_played(item)
            cards.append((when, when, Entry(item, False, when)))
    for item, when in zip(next_up, active):
        series = item.get("SeriesId")
        if series in claimed:
            continue
        claimed.add(series)
        key, marker = hide_key(item)
        if hidden.get(key) != marker:
            ordered = arrival(item) or when
            cards.append((ordered, when, Entry(item, True, ordered)))
    if since:  # by the last activity: an arrival brings back no series abandoned that long
        cards = [card for card in cards if not card[1] or card[1] >= since]
    cards.sort(key=lambda card: card[0], reverse=True)  # stable: ties keep the order above
    return [entry for _, _, entry in cards][:limit]


def epoch_ms(value):
    """A server date (or a moment()) as milliseconds since the epoch, 0 for none: what the other
    services' cards are dated in."""
    import datetime  # strptime would load _strptime and its locale: plain numbers instead
    match = _MOMENT.match(value or "")
    if not match:
        return 0
    day, clock, fraction = match.groups()
    try:
        stamp = datetime.datetime(*[int(part) for part in day.split("-") + (clock or "00:00:00").split(":")])
    except ValueError:
        return 0
    seconds = (stamp - datetime.datetime(1970, 1, 1)) // datetime.timedelta(seconds=1)
    return seconds * 1000 + int((fraction or "").ljust(3, "0")[:3])


def by_activity(entries, cards, limit=20):
    """Seguir viendo with the household's other services (spec: Seguir viendo, Other services): Kodyfin's
    entries (continue_watching's, each dated by its when) and the services' cards (kodyfin.apps.Card, each
    by its last, ms), one row by the most recent activity, as the companion's own merge does. Each keeps
    its own order, latest first: at each step the more recent of the two heads, Kodyfin's on a tie
    (Jellyfin first). So Kodyfin's rules hold among its own cards, and an undated one of either side
    comes after every dated one of the other."""
    merged, mine, theirs = [], 0, 0
    while len(merged) < limit and (mine < len(entries) or theirs < len(cards)):
        if theirs >= len(cards) or (mine < len(entries) and epoch_ms(entries[mine].when) >= cards[theirs].last):
            merged.append(entries[mine])
            mine += 1
        else:
            merged.append(cards[theirs])
            theirs += 1
    return merged


# Novedades en series takes every series library but this one (the user's choice, spec: Open
# decisions; Series Anime came back in on 29 November 2026: the household watches anime)
LATEST_SHOWS_SKIP = ("Series infantiles",)


def latest_shows_libraries(libraries):
    """The series libraries Novedades en series takes, in server order."""
    return [library for library in libraries if library.kind == "shows" and library.name not in LATEST_SHOWS_SKIP]


def newest_first(series):
    """Series from several libraries, the one with the newest episode first."""
    return sorted(series, key=lambda item: item.get("DateLastMediaAdded") or item.get("DateCreated") or "", reverse=True)
