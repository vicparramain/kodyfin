"""Which items make up the rows of Inicio. Pure functions: no Kodi, no network."""

import re
from collections import namedtuple

# "01.- Novedades Películas", "1. Cine", "03 - Estrenos": digits followed by punctuation,
# or by a spaced dash. "4K Películas" or "2001 Odisea" keep their digits.
_PREFIX = re.compile(r"^\s*\d+\s*(?:[.)\]:_]+\s*[-–—]?|[-–—])\s*")

Library = namedtuple("Library", "id name kind")
Entry = namedtuple("Entry", "item next_up")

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


def shown_libraries(views, left_out=()):
    """Inicio's Bibliotecas: every movie and series library in server order, but the hidden ones
    and those the user left out of Inicio in Ajustes (left_out: their ids)."""
    left_out = set(left_out)
    return [library for library in libraries(views)
            if library.name not in HIDDEN_LIBRARIES and library.id not in left_out]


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


def hide_key(item):
    """What Quitar de Seguir viendo remembers: the card's series (or film) and where it stood.

    The card comes back by itself once that changes: more of the film watched, or another
    episode in progress or next. Returns (key, marker).
    """
    position = (item.get("UserData") or {}).get("PlaybackPositionTicks") or 0
    if item.get("Type") == "Episode" and item.get("SeriesId"):
        return item["SeriesId"], "{}:{}".format(item.get("Id"), position)
    return item.get("Id"), "{}:{}".format(item.get("Id"), position)


def continue_watching(resume, next_up, limit=20, hidden=None):
    """Seguir viendo: items in progress first, then the next episode of other series.

    One card per series: a series with an episode in progress does not get its
    next-up episode too. Both inputs keep the server's order (most recent first).
    hidden: {key: marker} from hide_key for cards the user took out of the row.
    """
    hidden = hidden or {}
    entries = []
    series_seen = set()
    for item in resume:
        series = item.get("SeriesId") if item.get("Type") == "Episode" else None
        if series:
            if series in series_seen:
                continue
            series_seen.add(series)  # hidden or not: its next-up must not stand in for it
        key, marker = hide_key(item)
        if hidden.get(key) == marker:
            continue
        entries.append(Entry(item, False))
    for item in next_up:
        series = item.get("SeriesId")
        if series in series_seen:
            continue
        series_seen.add(series)
        key, marker = hide_key(item)
        if hidden.get(key) == marker:
            continue
        entries.append(Entry(item, True))
    return entries[:limit]


# Novedades en series takes every series library but this one (the user's choice, spec: Open
# decisions; Series Anime came back in on 29 November 2026: the household watches anime)
LATEST_SHOWS_SKIP = ("Series infantiles",)


def latest_shows_libraries(libraries):
    """The series libraries Novedades en series takes, in server order."""
    return [library for library in libraries if library.kind == "shows" and library.name not in LATEST_SHOWS_SKIP]


def newest_first(series):
    """Series from several libraries, the one with the newest episode first."""
    return sorted(series, key=lambda item: item.get("DateLastMediaAdded") or item.get("DateCreated") or "", reverse=True)
