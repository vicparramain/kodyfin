"""The library grid and the genre grids (mockups 30 to 32): which titles they hold, in which
order, the filters Sin ver, 4K and Género with their counts, and the jump by letter.

A grid shows one card per title (a duplicate group, kodyfin.duplicates) however many copies its
scope holds: a library's copies, or a genre's copies across the libraries kodyfin shows. A title
is 4K when any copy on the server is, for the badge as for the 4K filter, and the counts count
cards, not copies. The server index gives the copies (serverindex.grid_copies) and the server
the ids the user has watched, so every sort, filter, count and letter is worked out here at once.

What a grid shows lives in its URL (State): Kodi's video window keeps those URLs in its history,
so Back from an item page returns to the same sort and filters. The sort is remembered per
library (or genre) in the plugin's profile; the filters last as long as the grid stays open.

Pure: no Kodi, no network; the remembered sorts are a small JSON file the caller names.
"""

import json
import os
import unicodedata
from collections import namedtuple

from . import duplicates, genres

# Recién añadidas (the default), Título, Año, Valoración
SORTS = ("added", "title", "year", "rating")
DEFAULT_SORT = "added"
# The jump by letter, as the letters run down the right: titles that start with anything but a
# letter (a digit, a non-Latin script) go under "#"; accents and Ñ under their letter.
LETTERS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ"
OTHER = "#"

# The rail's Anime and Documentales (the user, 2 December 2026): films and series of every library in one
# grid, a title once. A title belongs when one of its copies is in a library named so or carries one of the
# genres: (words of a library's name, the server's genre names). Anime goes by the household's own libraries
# (Películas Anime, Series Anime) and the genre Anime, not Animación from Japan: the server gives films their
# countries but not series, and 48 of the 89 Japanese animated films outside those libraries were filed
# under Películas Infantil (the server, 2 December 2026).
CATEGORIES = {"anime": (("anime",), ("Anime",)),
              "docs": (("documental", "documentales", "documentary", "documentaries"), ("Documental", "Documentary"))}


def category_groups(copies, category, libraries):
    """The duplicate groups of copies (rows as ServerIndex.grid_copies gives) that are of a category: a
    copy in one of libraries (the ids of the libraries named for it) or with one of its genres."""
    marks = ["|{}|".format(name) for name in CATEGORIES[category][1]]
    return {row[7] for row in copies if row[1] in libraries or any(mark in (row[8] or "") for mark in marks)}

# A card of a grid. key: its duplicate group; id: the copy it shows and opens; is4k: any copy on
# the server is 4K; added: the newest date added among its copies in the scope (a series': its
# newest episode's); genres: the names it goes by (kodyfin.genres), a frozenset; order: what the
# title sort compares; letter: where the jump by letter files it.
Title = namedtuple("Title", "key id is4k added name year rating genres order letter")


# ----- titles ------------------------------------------------------------------------------

# Leading articles the title sort passes over (the user's choice): "El Padrino" goes under P and
# "The Batman" under B. The title itself still shows whole.
ARTICLES = frozenset(("el", "la", "los", "las", "lo", "un", "una", "unos", "unas", "the", "a", "an"))


def _from_first_alnum(text):
    for start, ch in enumerate(text):
        if ch.isalnum():
            return text[start:]
    return ""


def order_key(name):
    """'¡Vámonos, Peña!' -> 'vamonos, pena!': how the title sort compares names, and where the
    jump by letter files them. No case or accents, nothing before the first letter or digit, and
    no leading article (ARTICLES) when something follows it: 'El Padrino' -> 'padrino'."""
    decomposed = unicodedata.normalize("NFKD", name or "")
    key = _from_first_alnum("".join(ch for ch in decomposed if not unicodedata.combining(ch)).casefold())
    word, space, rest = key.partition(" ")
    if space and word in ARTICLES:
        return _from_first_alnum(rest) or key
    return key


def letter_of(key):
    """The letter an order_key files under: A to Z, else '#'."""
    first = key[:1]
    return first.upper() if "a" <= first <= "z" else OTHER


_NAMES = {}


def _genre_names(text):
    """The names a copy's genres go by, from the index's '|Drama|Comedia|' text. Each raw name
    is looked up once: a library holds thousands of copies and a handful of genres."""
    found = set()
    for raw in (text or "").split("|"):
        if raw:
            name = _NAMES.get(raw)
            if name is None:
                name = _NAMES[raw] = genres.name(raw)
            found.add(name)
    return found


def titles(copies, groups_4k=(), hidden=(), genre=None):
    """One Title per duplicate group of the copies.

    copies: rows of (id, library, is4k, added, name, year, rating, group, genres text), such as
    ServerIndex.grid_copies gives. groups_4k: groups with a 4K copy anywhere on the server, for
    copies of a library whose other copies are elsewhere. hidden: libraries kodyfin never shows,
    whose copies are left out. genre: a genre grid's own genre; titles without it are left out.
    The copy shown is the one to play by default (duplicates.best_first)."""
    hidden, groups_4k = set(hidden), set(groups_4k)
    grouped = {}
    for row in copies:
        if row[1] not in hidden:
            grouped.setdefault(row[7], []).append(row)
    found = []
    for key, rows in grouped.items():
        members = {}
        for item_id, library, is4k, added in (row[:4] for row in rows):
            if item_id not in members or (is4k and not members[item_id].is4k):
                members[item_id] = duplicates.Member(item_id, library, bool(is4k), added)
        shown = duplicates.best_first(members.values())[0]
        names = set()
        for row in rows:
            names |= _genre_names(row[8])
        if genre and genre not in names:
            continue
        own = next(row for row in rows if row[0] == shown.id)
        years = [own[5]] + [row[5] for row in rows]
        ratings = [row[6] for row in rows if row[6] is not None]
        order = order_key(own[4])
        found.append(Title(key, shown.id, any(m.is4k for m in members.values()) or key in groups_4k,
                           max(row[3] or "" for row in rows), own[4], next((y for y in years if y), None),
                           max(ratings) if ratings else None, frozenset(names), order, letter_of(order)))
    return found


# ----- filters and counts ---------------------------------------------------------------------

def matching(found, unwatched=False, uhd=False, genre="", played=frozenset()):
    """The titles the filters leave: Sin ver (the copy shown is not watched), 4K (any copy is)
    and one genre. played: ids of the copies the user has watched."""
    return [title for title in found
            if not (unwatched and title.id in played) and not (uhd and not title.is4k)
            and not (genre and genre not in title.genres)]


def genre_counts(found, unwatched=False, uhd=False, played=frozenset(), skip=None):
    """The Género panel: (titles the other filters leave, [(genre, how many of them have it)]),
    the genres in alphabetical order, those with none left out. skip: a genre grid's own genre,
    which every title has."""
    left = matching(found, unwatched, uhd, "", played)
    counts = {}
    for title in left:
        for name in title.genres:
            counts[name] = counts.get(name, 0) + 1
    counts.pop(skip, None)
    return len(left), sorted(counts.items(), key=lambda pair: (order_key(pair[0]), pair[0]))


# ----- order and letters ----------------------------------------------------------------------

def ordered(found, sort):
    """The titles in a grid's order: newest added first (the default), by title, newest year
    first, or best rated first (unrated last). Ties go by title, then year."""
    by_title = sorted(found, key=lambda title: (title.order, title.year or 0, title.id))
    if sort == "title":
        return by_title
    if sort == "year":
        return sorted(by_title, key=lambda title: title.year or 0, reverse=True)
    if sort == "rating":
        return sorted(by_title, key=lambda title: -1 if title.rating is None else title.rating, reverse=True)
    return sorted(by_title, key=lambda title: title.added or "", reverse=True)


def first_positions(by_title):
    """{letter: position of its first title} in a list sorted by title. Letters missing from it
    have nothing: the jump dims them."""
    first = {}
    for position, title in enumerate(by_title):
        first.setdefault(title.letter, position)
    return first


# ----- what a grid shows: its URL's parameters ---------------------------------------------------

class State(namedtuple("State", "sort unwatched uhd genre at")):
    """sort: one of SORTS; unwatched, uhd: Sin ver and 4K; genre: the Género filter ('' for
    Todos); at: the letter the grid starts from ('' for the start)."""

    @property
    def filtered(self):
        return bool(self.unwatched or self.uhd or self.genre)


def parse(params, remembered=None):
    """The State a grid's URL asks for. Without a sort of its own, the one remembered for its
    library, else Recién añadidas."""
    sort = params.get("sort")
    if sort not in SORTS:
        sort = remembered if remembered in SORTS else DEFAULT_SORT
    at = (params.get("at") or "").upper()
    return State(sort, params.get("unwatched") == "1", params.get("uhd") == "1", params.get("genre") or "",
                 at if len(at) == 1 and at in LETTERS else "")


def query(state, **changes):
    """The URL parameters for state with some values changed, such as query(state, uhd=True):
    false and empty values left out, in a fixed order so the same state makes the same URL."""
    state = state._replace(**changes)
    params = [("sort", state.sort), ("unwatched", "1" if state.unwatched else ""), ("uhd", "1" if state.uhd else ""),
              ("genre", state.genre), ("at", state.at)]
    return [(name, value) for name, value in params if value]


def key(state):
    """A short text that tells one state from another, for the grid's cache."""
    return "{}|{}|{}|{}|{}".format(state.sort, int(state.unwatched), int(state.uhd), state.genre, state.at)


# ----- the remembered sorts -----------------------------------------------------------------------

def remembered_sorts(path):
    """{library id or genre scope: sort} as saved, {} when there is nothing yet."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return {}
    return {scope: sort for scope, sort in data.items() if sort in SORTS} if isinstance(data, dict) else {}


def remember_sort(path, scope, sort):
    """Keep the sort a library (or genre grid) was last shown in, across visits and restarts.
    Written whole or not at all."""
    if sort not in SORTS:
        return
    sorts = remembered_sorts(path)
    if sorts.get(scope) == sort:
        return
    sorts[scope] = sort
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(sorts, stored, ensure_ascii=False)
    os.replace(temporary, path)
