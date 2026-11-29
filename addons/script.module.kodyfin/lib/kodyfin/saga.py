"""A film's saga (spec: The saga's page, mockup 87): every film of its TMDb collection that the
server has, in release order, the film on show in its place, as a row of its page.

Where a film's collection comes from. The server has no collections the user can see (no BoxSets),
but its films carry TMDb's collection id among their provider ids (TmdbCollection), and checked
against TMDb on 29 November 2026 it was right whenever it differed from the film's own TMDb id
(12 of 12). Where it is the film's own id, or missing, TMDb itself is asked (/movie/{id},
belongs_to_collection): 2 of 25 such films did belong to one. The collection's name and its films
come from TMDb (/collection/{id}), in one request. Both answers are kept in a small file of the
plugin's profile (Cache): a film's collection 90 days, a collection 30.

The plugin matches the films to the server index (ServerIndex.tmdb_titles) and asks the server for
the cards in one request; the film-end panel can do the same. Pure but for Cache's file: the caller
passes TMDb's client.
"""

import json
import os
import re
import time
from collections import namedtuple

FILENAME = "sagas.json"  # in the plugin's profile
KEEP_FILM = 90 * 86400  # seconds: a film's collection (or none)...
KEEP_COLLECTION = 30 * 86400  # ...and a collection's name and films
MINIMUM = 2  # films on the server for a row: one alone is no saga
TIMEOUT = 5  # seconds for TMDb, in the row's own call

# name: TMDb's, cleaned (clean_name); films: the TMDb ids of its films in release order, released
# ones only, the film asked about always among them
Saga = namedtuple("Saga", "collection name films")

# TMDb names a collection "Harry Potter - Colección" in Spanish, "Harry Potter Collection" in English
_SUFFIX = re.compile(r"\s*(?:[-–—:]\s*)?(?:colecci[oó]n|collection|saga)\s*$", re.IGNORECASE)
_PREFIX = re.compile(r"^\s*(?:colecci[oó]n|saga)\s+(?:de\s+)?", re.IGNORECASE)


def clean_name(name):
    """'Harry Potter - Colección' -> 'Harry Potter': the row says "La saga «…»" itself."""
    cleaned = _PREFIX.sub("", _SUFFIX.sub("", name or "")).strip()
    return cleaned or (name or "").strip()


def own_collection(item):
    """The TMDb collection the server names for a film, or None. The server's TmdbCollection is
    trusted only where it differs from the film's own TMDb id: equal to it, it says nothing."""
    ids = {str(key).lower(): str(value).strip() for key, value in (item.get("ProviderIds") or {}).items() if value}
    collection = ids.get("tmdbcollection")
    return collection if collection and collection != ids.get("tmdb") else None


def released(parts, today, keep=()):
    """The TMDb ids of a collection's films (parts: [(id, release date)] in order) that are out
    by today (a datetime.date), and those in keep whatever their date."""
    day = today.isoformat()
    return [film for film, date in parts if (date and date <= day) or film in keep]


class Cache(object):
    """TMDb's answers by name ("film/603", "collection/2344"): {name: [saved, value]}, saved in
    seconds since the epoch."""

    def __init__(self, path, now=None):
        self.path, self.now, self.entries, self.changed = path, now if now is not None else time.time(), {}, False
        try:
            with open(path, encoding="utf-8") as stored:
                self.entries = json.load(stored)
        except (OSError, ValueError, TypeError):
            pass
        if not isinstance(self.entries, dict):
            self.entries = {}

    def get(self, name, keep):
        """(True, value) while fresh, else (False, None)."""
        entry = self.entries.get(name)
        if isinstance(entry, list) and len(entry) == 2 and isinstance(entry[0], (int, float)):
            if self.now - entry[0] <= keep:
                return True, entry[1]
        return False, None

    def put(self, name, value):
        self.entries[name] = [self.now, value]
        self.changed = True

    def save(self):
        """Write what changed, dropping what is older than the longest keep."""
        if not self.changed or not self.path:
            return
        kept = {name: entry for name, entry in self.entries.items()
                if isinstance(entry, list) and len(entry) == 2 and isinstance(entry[0], (int, float))
                and self.now - entry[0] <= KEEP_FILM}
        folder = os.path.dirname(self.path)
        if folder:
            os.makedirs(folder, exist_ok=True)
        temporary = self.path + ".tmp"
        with open(temporary, "w", encoding="utf-8") as stored:
            json.dump(kept, stored, ensure_ascii=False, separators=(",", ":"))
        os.replace(temporary, self.path)
        self.changed = False


def lookup(item, cache, client, today):
    """The saga of a film (a server item with its ProviderIds), or None when it belongs to none
    (or TMDb has no id for it). cache: a Cache; client: a function that gives a tmdb.Client, or
    None without a key, called only when the cache cannot answer. Raises tmdb.TmdbError when TMDb
    fails; the caller shows no row then."""
    ids = {str(key).lower(): str(value).strip() for key, value in (item.get("ProviderIds") or {}).items() if value}
    film = ids.get("tmdb")
    if not film:
        return None
    opened = []

    def ask():
        if not opened:
            opened.append(client() if client else None)
        return opened[0]

    try:
        return _lookup(item, film, cache, ask, today)
    finally:
        if opened and opened[0]:
            opened[0].close()


def _lookup(item, film, cache, ask, today):
    collection = own_collection(item)
    if not collection:
        fresh, value = cache.get("film/" + film, KEEP_FILM)
        if not fresh:
            api = ask()
            if not api:
                return None
            value = api.movie(film)[0] or ""
            cache.put("film/" + film, value)
        collection = value
    if not collection:
        return None
    fresh, value = cache.get("collection/" + collection, KEEP_COLLECTION)
    if fresh and isinstance(value, list) and len(value) == 2:
        name, parts = value[0], [tuple(part) for part in value[1]]
    else:
        api = ask()
        if not api:
            return None
        name, parts = api.collection_info(collection)
        cache.put("collection/" + collection, [name, [list(part) for part in parts]])
    films = released(parts, today, keep=(film,))
    if film not in films:
        films.append(film)  # TMDb no longer lists it: the film on show still belongs to its row
    return Saga(collection, clean_name(name), films)
