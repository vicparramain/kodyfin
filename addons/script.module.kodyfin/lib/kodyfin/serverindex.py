"""The server index: every film and series of the user's libraries, in a SQLite file.

One row per copy: Jellyfin id, library (view id), type, title, year, TMDb, IMDb and TVDb
ids, date added, a 4K flag, genres, community rating and the copy's duplicate group
(duplicates.group_key). The plugin reads it to show the copies in several libraries as one
card, with a 4K badge when any copy is 4K, to make the library and genre grids (kodyfin.grid),
and to tell which of a person's titles the server has (by type and TMDb id, with an index on
both); the service reads it whole for the daily rows of Inicio (kodyfin.discovery).
A series' date added is its newest episode's (the server's DateLastMediaAdded), as the grids
and the server's own sort by date added take it: a series with a new season comes first.

The service keeps it current, never the plugin, and never on Home load:
- a library seen for the first time is read whole, in pages of 500, oldest first;
- then each day only what the server saved since the last sync (minDateLastSaved);
- a library is read whole again when its copy is older than 7 days, or when the server's
  count for it no longer matches ours: the daily update cannot see deletions.
The 4K flag comes from the server's is4K filter, never from reading media sources.

No Kodi imports: the caller passes the file's path and a jellyfin.Client.
"""

import datetime
import os
import sqlite3
from collections import namedtuple

from . import duplicates, rows
# The time stamps and the fingerprint live in kodyfin.stamps, so rows that never open the index
# check a file's fingerprint without loading sqlite3; their names stay here for every caller.
from .stamps import fingerprint, parse, stamp, utcnow  # noqa: F401

FILENAME = "index.sqlite"
PAGE = 500
REBUILD_AFTER = datetime.timedelta(days=7)
# The daily update asks for what the server saved since the last one, a day early, so a
# clock or time zone that disagrees with the server's loses nothing; repeats are harmless.
OVERLAP = datetime.timedelta(days=1)
# 2: genres and community rating, for the genre grids and the daily rows
SCHEMA = 2
# Series libraries read whole once more since series are dated by their newest episode. A mark
# in meta rather than a new SCHEMA: readers keep the index meanwhile, and an index without the
# mark only orders series by their first episode until it is read again.
SERIES_DATES = "series_dates"
TYPES = {"movies": "Movie", "shows": "Series"}

# built and updated: names of the libraries read whole or updated; items: items received;
# complete: False when the sync stopped before the end (pause asked it to).
Summary = namedtuple("Summary", "built updated items requests complete")

# A title the server has, found by TMDb id (tmdb_titles): the copy to show and the 4K badge
Found = namedtuple("Found", "id is4k")

_TABLES = """
CREATE TABLE items (
    id TEXT NOT NULL,
    library TEXT NOT NULL,
    type TEXT NOT NULL,
    title TEXT NOT NULL,
    year INTEGER,
    tmdb TEXT,
    imdb TEXT,
    tvdb TEXT,
    added TEXT,
    is4k INTEGER NOT NULL DEFAULT 0,
    grp TEXT NOT NULL,
    genres TEXT NOT NULL DEFAULT '',
    rating REAL,
    PRIMARY KEY (id, library)
);
CREATE INDEX items_grp ON items (grp);
CREATE INDEX items_library ON items (library);
CREATE INDEX items_tmdb ON items (type, tmdb);
CREATE TABLE libraries (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    type TEXT NOT NULL,
    built TEXT NOT NULL,
    synced TEXT NOT NULL
);
CREATE TABLE meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
"""

# A copy seen again keeps its 4K flag: the is4K pages set it once the library is read.
_UPSERT = """
INSERT INTO items (id, library, type, title, year, tmdb, imdb, tvdb, added, grp, genres, rating)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
ON CONFLICT (id, library) DO UPDATE SET
    type = excluded.type, title = excluded.title, year = excluded.year, tmdb = excluded.tmdb,
    imdb = excluded.imdb, tvdb = excluded.tvdb, added = excluded.added, grp = excluded.grp,
    genres = excluded.genres, rating = excluded.rating
"""

# Genres as the server names them, kept as "|Drama|Comedia|" so that each is found whole
GENRE_MARK = "|"

def open_ready(path, client=None):
    """The index for reading, or None until there is a whole one: no file yet, a layout of
    another version, a first build still running, or (with client) another server or user."""
    if not os.path.exists(path):
        return None
    index = None
    try:
        index = ServerIndex(path, create=False)
        if index.ready(client):
            return index
    except sqlite3.Error:
        pass
    if index:
        index.close()
    return None


class _Stopped(Exception):
    """Kodi is closing: the sync stops between two requests."""


class _Calls(object):
    """The requests a sync makes, counted, with a chance to stop before each one."""

    def __init__(self, client, pause):
        self.client = client
        self.pause = pause or (lambda: False)
        self.requests = 0
        self.items = 0

    def _before(self):
        if self.pause():
            raise _Stopped()
        self.requests += 1

    def views(self):
        self._before()
        return self.client.views()

    def page(self, library_id, kind, start, since=None, only_4k=False):
        self._before()
        items = self.client.library_page(library_id, kind, start, PAGE, since=since, only_4k=only_4k)
        if not only_4k:
            self.items += len(items)
        return items

    def count(self, library_id, kind):
        self._before()
        return self.client.library_count(library_id, kind)


def genre_text(genres):
    """The server's genres as the index keeps them: '|Drama|Comedia|', or '' for none."""
    names = [name for name in genres or () if name and GENRE_MARK not in name]
    return GENRE_MARK + GENRE_MARK.join(names) + GENRE_MARK if names else ""


def genre_list(text):
    """genre_text's value back as a list."""
    return [name for name in (text or "").split(GENRE_MARK) if name]


def date_added(item):
    """When a film arrived, or a series' newest episode did (its DateLastMediaAdded): a series
    the server saves again when an episode comes, so the daily update keeps this current."""
    if item.get("Type") == "Series" and item.get("DateLastMediaAdded"):
        return item["DateLastMediaAdded"]
    return item.get("DateCreated")


def _row(library_id, item):
    return (item["Id"], library_id, item.get("Type") or "", item.get("Name") or "", item.get("ProductionYear"),
            duplicates.provider_id(item, "Tmdb"), duplicates.provider_id(item, "Imdb"),
            duplicates.provider_id(item, "Tvdb"), date_added(item), duplicates.group_key(item),
            genre_text(item.get("Genres")), item.get("CommunityRating"))


def _chunks(values, size=500):
    values = list(values)
    for start in range(0, len(values), size):
        yield values[start:start + size]


class ServerIndex(object):
    """The index file. create=True (the service) makes or upgrades its tables; readers
    (the plugin) open it with open_ready, which never writes."""

    def __init__(self, path, create=True):
        self.path = path
        self.db = sqlite3.connect(path, timeout=10)
        if not create:
            return
        try:
            self._prepare()
        except sqlite3.OperationalError:  # locked or unreadable for now: try another time
            self.db.close()
            raise
        except sqlite3.DatabaseError:  # no longer a database; it is only a cache, so start again
            self.db.close()
            for leftover in (path, path + "-journal"):
                if os.path.exists(leftover):
                    os.remove(leftover)
            self.db = sqlite3.connect(path, timeout=10)
            self._prepare()

    def close(self):
        self.db.close()

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()

    def _prepare(self):
        if self.db.execute("PRAGMA user_version").fetchone()[0] != SCHEMA:
            self.db.executescript("BEGIN; DROP TABLE IF EXISTS items; DROP TABLE IF EXISTS libraries; "
                                  "DROP TABLE IF EXISTS meta; {} PRAGMA user_version = {}; COMMIT;"
                                  .format(_TABLES, SCHEMA))
        # Added to the layout without a new SCHEMA, so a file built before it is kept: an index
        # changes no row, and readers find the same answers without it, only slower.
        with self.db:
            self.db.execute("CREATE INDEX IF NOT EXISTS items_tmdb ON items (type, tmdb)")

    def _meta(self, key):
        row = self.db.execute("SELECT value FROM meta WHERE key = ?", (key,)).fetchone()
        return row[0] if row else None

    def _set_meta(self, **values):
        with self.db:
            self.db.executemany("INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)", values.items())

    def ready(self, client=None):
        """True once every library was read whole, for this server and user (with client)."""
        try:
            if self.db.execute("PRAGMA user_version").fetchone()[0] != SCHEMA:
                return False
            if client is not None and self._meta("source") != fingerprint(client):
                return False
            return self._meta("complete") == "1"
        except sqlite3.Error:
            return False

    def last_sync(self):
        """When the last complete sync ended (naive UTC), or None. None too for a file of
        another layout: the next sync starts it again, so that sync is due at once."""
        try:
            if self.db.execute("PRAGMA user_version").fetchone()[0] != SCHEMA:
                return None
            return parse(self._meta("synced")) if self._meta("complete") == "1" else None
        except sqlite3.Error:
            return None

    # ----- sync (the service) ----------------------------------------------------------

    def sync(self, client, now=None, pause=None):
        """Bring the index up to date with the server. Returns a Summary.

        now: naive UTC datetime, for tests. pause: called before each request; when it
        returns True the sync stops there (Kodi is closing). What was written stays, and
        the next sync goes on from it.
        """
        now = now or utcnow()
        calls = _Calls(client, pause)
        built, updated = [], []
        try:
            libraries = rows.libraries(calls.views())
            self._same_source(client)
            self._forget(libraries)
            for library in libraries:
                kind = TYPES[library.kind]
                (built if self._sync_library(calls, library, kind, now) else updated).append(library.name)
            self._set_meta(complete="1", synced=stamp(now), **{SERIES_DATES: "1"})
        except _Stopped:
            return Summary(built, updated, calls.items, calls.requests, False)
        return Summary(built, updated, calls.items, calls.requests, True)

    def _same_source(self, client):
        """Another server or user: start again from nothing."""
        source = fingerprint(client)
        if self._meta("source") != source:
            with self.db:
                for table in ("items", "libraries", "meta"):
                    self.db.execute("DELETE FROM " + table)
            self._set_meta(source=source)

    def _forget(self, libraries):
        """Libraries the user no longer has, or that are no longer films or series."""
        current = {library.id for library in libraries}
        stored = {row[0] for row in self.db.execute("SELECT id FROM libraries")}
        stored |= {row[0] for row in self.db.execute("SELECT DISTINCT library FROM items")}
        gone = [(library,) for library in stored - current]
        if gone:
            with self.db:
                self.db.executemany("DELETE FROM items WHERE library = ?", gone)
                self.db.executemany("DELETE FROM libraries WHERE id = ?", gone)

    def _sync_library(self, calls, library, kind, now):
        """Read the library whole, or update it. True when it was read whole."""
        state = self.db.execute("SELECT type, built, synced FROM libraries WHERE id = ?", (library.id,)).fetchone()
        built, synced = (parse(state[1]), parse(state[2])) if state else (None, None)
        if not state or state[0] != kind or not built or not synced or now - built > REBUILD_AFTER or (
                kind == "Series" and self._meta(SERIES_DATES) != "1"):
            self._build(calls, library, kind, now)
            return True
        self._update(calls, library, kind, synced - OVERLAP)
        if calls.count(library.id, kind) != self._count(library.id):
            self._build(calls, library, kind, now)  # something left the server, or slipped past
            return True
        with self.db:
            self.db.execute("UPDATE libraries SET name = ?, synced = ? WHERE id = ?",
                            (library.name, stamp(now), library.id))
        return False

    def _pages(self, calls, library_id, kind, since=None, only_4k=False):
        start = 0
        while True:
            page = calls.page(library_id, kind, start, since=since, only_4k=only_4k)
            yield page
            if len(page) < PAGE:
                return
            start += PAGE

    def _write(self, library_id, items):
        with self.db:
            self.db.executemany(_UPSERT, [_row(library_id, item) for item in items if item.get("Id")])

    def _ids_4k(self, calls, library_id, kind, since=None):
        return {item["Id"] for page in self._pages(calls, library_id, kind, since, only_4k=True)
                for item in page if item.get("Id")}

    def _build(self, calls, library, kind, now):
        seen = set()
        for page in self._pages(calls, library.id, kind):
            self._write(library.id, page)
            seen.update(item.get("Id") for item in page)
        fourk = self._ids_4k(calls, library.id, kind) if kind == "Movie" else set()
        # The new state in one transaction: readers see the old flags or the new, never none.
        with self.db:
            gone = [(library.id, item_id) for (item_id,) in
                    self.db.execute("SELECT id FROM items WHERE library = ?", (library.id,)).fetchall()
                    if item_id not in seen]
            self.db.executemany("DELETE FROM items WHERE library = ? AND id = ?", gone)
            self.db.execute("UPDATE items SET is4k = 0 WHERE library = ? AND is4k = 1", (library.id,))
            self.db.executemany("UPDATE items SET is4k = 1 WHERE library = ? AND id = ?",
                                [(library.id, item_id) for item_id in fourk])
            self.db.execute("INSERT OR REPLACE INTO libraries (id, name, type, built, synced) VALUES (?, ?, ?, ?, ?)",
                            (library.id, library.name, kind, stamp(now), stamp(now)))

    def _update(self, calls, library, kind, since):
        changed = set()
        for page in self._pages(calls, library.id, kind, since=stamp(since)):
            self._write(library.id, page)
            changed.update(item.get("Id") for item in page)
        if changed and kind == "Movie":
            fourk = self._ids_4k(calls, library.id, kind, since=stamp(since))
            with self.db:
                self.db.executemany("UPDATE items SET is4k = ? WHERE library = ? AND id = ?",
                                    [(int(item_id in fourk), library.id, item_id) for item_id in changed | fourk])

    def _count(self, library_id):
        return self.db.execute("SELECT COUNT(*) FROM items WHERE library = ?", (library_id,)).fetchone()[0]

    # ----- lookups (the plugin) --------------------------------------------------------

    def group_of(self, item_id):
        """The stored group key of a Jellyfin id, or None when the index does not know it."""
        row = self.db.execute("SELECT grp FROM items WHERE id = ? LIMIT 1", (item_id,)).fetchone()
        return row[0] if row else None

    def keys(self, item_ids):
        """{id: group key} for the ids the index knows, in one query per 500."""
        found = {}
        for chunk in _chunks({item_id for item_id in item_ids if item_id}):
            found.update(self.db.execute("SELECT id, grp FROM items WHERE id IN ({})"
                                         .format(",".join("?" * len(chunk))), chunk))
        return found

    def groups_4k(self, keys):
        """The keys, of those given, whose group has a 4K copy anywhere on the server."""
        found = set()
        for chunk in _chunks(set(keys)):
            found.update(row[0] for row in self.db.execute(
                "SELECT DISTINCT grp FROM items WHERE is4k = 1 AND grp IN ({})".format(",".join("?" * len(chunk))),
                chunk))
        return found

    def members(self, item_id):
        """Every copy in the item's group, the one to play by default first. A copy listed
        in two libraries counts once. Empty when the index does not know the item."""
        key = self.group_of(item_id)
        if key is None:
            return []
        copies = {}
        for found, library, is4k, added in self.db.execute(
                "SELECT id, library, is4k, added FROM items WHERE grp = ? ORDER BY library", (key,)):
            if found not in copies or (is4k and not copies[found].is4k):
                copies[found] = duplicates.Member(found, library, bool(is4k), added)
        return duplicates.best_first(copies.values(), preferred=item_id)

    def visible_groups(self, keys, hidden_libraries):
        """The keys, of those given, with a copy in some library not hidden."""
        hidden = sorted(hidden_libraries)
        found = set()
        for chunk in _chunks(set(keys)):
            found.update(row[0] for row in self.db.execute(
                "SELECT DISTINCT grp FROM items WHERE grp IN ({}){}".format(
                    ",".join("?" * len(chunk)), " AND library NOT IN ({})".format(",".join("?" * len(hidden))) if hidden else ""),
                list(chunk) + hidden))
        return found

    def tmdb_titles(self, pairs, hidden_libraries=()):
        """The titles the server has among (type, TMDb id) pairs, such as a person's films and
        series: {(type, TMDb id): Found} for those with a copy outside the hidden libraries.
        Found names the copy to show (the one to play by default) and whether any shown copy
        is 4K. One query per 500 ids of a type, through the index on (type, tmdb)."""
        wanted = {}
        for kind, tmdb_id in pairs:
            if kind and tmdb_id:
                wanted.setdefault(kind, set()).add(str(tmdb_id).strip().lower())
        hidden = set(hidden_libraries)
        copies = {}
        for kind, ids in wanted.items():
            for chunk in _chunks(ids):
                for item_id, library, is4k, added, tmdb_id in self.db.execute(
                        "SELECT id, library, is4k, added, tmdb FROM items WHERE type = ? AND tmdb IN ({})"
                        .format(",".join("?" * len(chunk))), [kind] + chunk):
                    if library in hidden:
                        continue
                    members = copies.setdefault((kind, tmdb_id), {})
                    if item_id not in members or (is4k and not members[item_id].is4k):
                        members[item_id] = duplicates.Member(item_id, library, bool(is4k), added)
        return {key: Found(duplicates.best_first(members.values())[0].id,
                           any(member.is4k for member in members.values()))
                for key, members in copies.items()}

    def imdb_title(self, imdb_id, hidden_libraries=()):
        """(type, Found) of the title the server has by an IMDb id (a link shared from IMDb, kodyfin.share),
        the copy to show outside the hidden libraries, or None."""
        hidden, copies = set(hidden_libraries), {}
        for item_id, library, kind, is4k, added in self.db.execute(
                "SELECT id, library, type, is4k, added FROM items WHERE imdb = ?", (str(imdb_id).strip().lower(),)):
            if library in hidden or kind not in ("Movie", "Series"):
                continue
            members = copies.setdefault(kind, {})
            if item_id not in members or (is4k and not members[item_id].is4k):
                members[item_id] = duplicates.Member(item_id, library, bool(is4k), added)
        if not copies:
            return None
        kind, members = sorted(copies.items(), key=lambda pair: -len(pair[1]))[0]
        return kind, Found(duplicates.best_first(members.values())[0].id, any(m.is4k for m in members.values()))

    def title_of(self, item_id):
        """(type, title, year) of a copy, or None."""
        row = self.db.execute("SELECT type, title, year FROM items WHERE id = ? LIMIT 1", (item_id,)).fetchone()
        return tuple(row) if row else None

    def by_ids(self, item_type, ids):
        """The copies of films (item_type "Movie") or series that share one of the given ids
        ({"tmdb": "603", "imdb": "tt0133093", "tvdb": "81189"}, Trakt's): their Jellyfin ids, every
        copy once, for Trakt to Jellyfin."""
        clauses, values = [], [item_type]
        for column in ("tmdb", "imdb", "tvdb"):
            if ids.get(column):
                clauses.append("{} = ?".format(column))
                values.append(str(ids[column]).strip().lower())
        if not clauses:
            return []
        rows = self.db.execute("SELECT DISTINCT id FROM items WHERE type = ? AND ({})".format(" OR ".join(clauses)),
                               values)
        return [row[0] for row in rows]

    def ids_in(self, libraries):
        """The ids of the copies in some libraries (their ids): Kodyfin Wrapped's anime (kodyfin.wrapped)."""
        libraries = sorted(libraries)
        if not libraries:
            return set()
        rows = self.db.execute("SELECT id FROM items WHERE library IN ({})".format(", ".join("?" * len(libraries))),
                               libraries)
        return {row[0] for row in rows}

    def imdb_keys(self):
        """{(type, IMDb id): duplicate group} of every copy with an IMDb id: Buscar's AI row finds a title
        it recognised by IMDb id when its copies have no TMDb id (kodyfin.aisearch.resolve)."""
        return {(kind, imdb): group for kind, imdb, group in self.db.execute(
            "SELECT type, imdb, grp FROM items WHERE imdb IS NOT NULL AND imdb != ''")}

    def newest(self, item_ids):
        """The latest arrival among these items as the server dates it (a film's DateCreated, a
        series' newest episode's), "" without one: Trakt to Jellyfin looks again at a series that
        lacked an episode once this moves."""
        found = ""
        for chunk in _chunks(item_ids):
            row = self.db.execute("SELECT MAX(added) FROM items WHERE id IN ({})".format(",".join("?" * len(chunk))),
                                  chunk).fetchone()
            if row and row[0] and row[0] > found:
                found = row[0]
        return found

    def group_ids(self, item_id):
        """The ids of every copy of the item, itself included, the default one first."""
        return [member.id for member in self.members(item_id)] or [item_id]

    def unwatched_copies(self, watched_ids):
        """The other copies of what was watched, so a film watched in one library counts as
        watched in all of them (one card, one state): [(copy, the watched id it follows)] for
        every copy in their groups that is not among them, each once, in the order found."""
        watched = set(watched_ids)
        found = {}
        for item_id in watched_ids:
            for copy in self.group_ids(item_id):
                if copy not in watched and copy not in found:
                    found[copy] = item_id
        return list(found.items())

    def default_version(self, item_id):
        """The copy to play when the user picks none: the highest resolution, else this one."""
        return duplicates.default_version(self.members(item_id), preferred=item_id)

    def catalog(self):
        """Every copy, for the daily rows (kodyfin.discovery.Catalog): rows of (id, library,
        type, title, year, tmdb, added, is4k, group, genres, rating), genres as genre_text."""
        return self.db.execute("SELECT id, library, type, title, year, tmdb, added, is4k, grp, genres, rating "
                               "FROM items")

    def grid_copies(self, item_type, library=None, raw_genres=None, every=False):
        """The copies a grid is made of (kodyfin.grid.titles): rows of (id, library, is4k, added,
        title, year, rating, group, genres) for every film (item_type "Movie") or series of one
        library, or with raw_genres (the server's names of one genre) every copy, in any library,
        of the titles a copy of which has one of them; every: every copy of that type in every library
        (the rail's Películas and Series, one grid of all of them)."""
        columns = "SELECT id, library, is4k, added, title, year, rating, grp, genres FROM items "
        if every:  # nearly every row: a scan reads them faster than items_tmdb's lookups (21 ms to 28 on the PC)
            return self.db.execute(columns.replace("FROM items", "FROM items NOT INDEXED") + "WHERE type = ?",
                                   (item_type,)).fetchall()
        if library is not None:
            return self.db.execute(columns + "WHERE library = ? AND type = ?", (library, item_type)).fetchall()
        marks = [mark for mark in (genre_text([name]) for name in raw_genres or ()) if mark]
        if not marks:
            return []
        return self.db.execute(columns + "WHERE grp IN (SELECT grp FROM items WHERE type = ? AND ({}))".format(
            " OR ".join(["instr(genres, ?) > 0"] * len(marks))), [item_type] + marks).fetchall()

    def title_counts(self):
        """{library id: how many titles it holds}, a film or series in two copies counting once:
        what its grid counts (kodyfin.grid), for the Bibliotecas tiles."""
        return dict(self.db.execute("SELECT library, COUNT(DISTINCT grp) FROM items GROUP BY library"))

    def raw_genres(self, item_type):
        """Every genre name the server gives films (item_type "Movie") or series, as it writes them."""
        found = set()
        for (text,) in self.db.execute("SELECT DISTINCT genres FROM items WHERE type = ?", (item_type,)):
            found.update(genre_list(text))
        return found
