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


def continue_watching(resume, next_up, limit=20):
    """Seguir viendo: items in progress first, then the next episode of other series.

    One card per series: a series with an episode in progress does not get its
    next-up episode too. Both inputs keep the server's order (most recent first).
    """
    entries = []
    series_seen = set()
    for item in resume:
        series = item.get("SeriesId") if item.get("Type") == "Episode" else None
        if series:
            if series in series_seen:
                continue
            series_seen.add(series)
        entries.append(Entry(item, False))
    for item in next_up:
        series = item.get("SeriesId")
        if series in series_seen:
            continue
        series_seen.add(series)
        entries.append(Entry(item, True))
    return entries[:limit]
