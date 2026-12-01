"""Buscar (mockup 05): our keyboard, when a search goes out, and what its rows show.

Pure: no Kodi. The Buscar window (service.kodyfin) passes the clients, the server index,
the texts and the times, and fills its lists with what comes back.

- Query: what was typed on the 7x4 keyboard (letters with ñ, or the 123 page), Espacio, Borrar and
  Borrar todo.
- Pacer: one search 300 ms after the last key that changed the term; each search gets a
  generation number, and the answers of an older one are dropped.
- Run: a search under way, its rows (Películas, Series, Personas) worked out at once.
- Titles: /Items?searchTerm for films and for series, a card per title however many libraries
  hold it (the server index's duplicate groups, 4K badge, Estrenos cine left out), 20 per row.
- People: TMDb's person search from three letters on; each candidate is kept when the server
  has a person of that name with the same TMDb id.
- count_line: "5 películas · 2 series · 2 personas", 20+ for a full row.
"""

import threading
from collections import namedtuple

from . import duplicates, fit, jellyfin, jobs, metrics, tmdb

# ----- the keyboard ----------------------------------------------------------------------

COLUMNS, ROWS = 7, 4
TO_DIGITS, TO_LETTERS = "123", "abc"  # the last key turns the page
# The keys in the panel's order, row by row; the skin's static content holds the same
# (script-kodyfin-search.xml: label for LETTERS, label2 for DIGITS).
LETTERS = tuple("abcdefghijklmnñopqrstuvwxyz") + (TO_DIGITS,)
DIGITS = tuple("1234567890.,-':&!?¡¿()/+#%@") + (TO_LETTERS,)
LONGEST = 200  # characters a query holds: a request said or sent from a phone too (kodyfin.ai.REQUEST_LIMIT)


class Query(object):
    """What the user has typed: the text, and which page of keys is on show."""

    def __init__(self, text=""):
        self.text = text
        self.digits = False

    def keys(self):
        return DIGITS if self.digits else LETTERS

    def press(self, position):
        """A key of the grid by its position (0 to 27). True when the text changed; the
        last key turns the page instead."""
        keys = self.keys()
        if not 0 <= position < len(keys):
            return False
        key = keys[position]
        if key in (TO_DIGITS, TO_LETTERS):
            self.digits = key == TO_DIGITS
            return False
        return self.add(key)

    def add(self, characters):
        if not characters or len(self.text) + len(characters) > LONGEST:
            return False
        self.text += characters
        return True

    def space(self):
        """Espacio: never at the start, nor two in a row."""
        if not self.text or self.text.endswith(" "):
            return False
        return self.add(" ")

    def delete(self):
        """Borrar: the last character."""
        if not self.text:
            return False
        self.text = self.text[:-1]
        return True

    def erase(self):
        """Borrar todo (and a long press of OK on Borrar): the whole query, the page of keys staying. True
        when there was something to erase."""
        if not self.text:
            return False
        self.text = ""
        return True

    def replace(self, text):
        """What the voice dialog heard, spaces tidied and cut to LONGEST. True when it changed."""
        text = " ".join((text or "").split())[:LONGEST].rstrip()
        changed = text != self.text
        self.text = text
        self.digits = False
        return changed

    def clear(self):
        self.text = ""
        self.digits = False

    def term(self):
        """What the server is asked for: the text without spaces at its ends, "" for nothing."""
        return self.text.strip()


# The query field (script-kodyfin-search.xml): 496 px less the caret and its gap, Inter SemiBold 56
FIELD = ("inter-semibold", 56, 496 - 9)


def shown(text, field=FIELD):
    """The query as its field shows it: a long one loses its start to an ellipsis, so the
    letters being typed stay in sight."""
    font, size, width = field

    def wide(value):
        return metrics.text_width(value, font, size) * fit.KODI_WIDER > width
    if not wide(text):
        return text
    while text and wide(fit.ELLIPSIS + text):
        text = text[1:]
    return fit.ELLIPSIS + text


# ----- when a search goes out ------------------------------------------------------------

DELAY = 0.3  # seconds after the last key (to be tuned on the TV)
Search = namedtuple("Search", "generation term")


class Pacer(object):
    """Decides when a search goes out and which answers still count.

    One search goes out DELAY seconds after the last key that changed the term, and each
    gets a generation number: only the answers of the latest one are shown. Times are in
    seconds of any steady clock (the window passes time.monotonic()).
    """

    def __init__(self, delay=DELAY):
        self.delay = delay
        self.generation = 0
        self.term = ""  # the term of the latest search sent, whose answers count
        self._pending = None  # (term, due time) of the search still to go out

    def typed(self, term, now, at_once=False):
        """The query changed: term is Query.term(). An empty term needs no search, and an
        answer on its way stops counting (the window shows its suggestions at once).
        at_once: no wait, as for what the voice dialog heard."""
        if not term:
            self._pending = None
            if self.term:
                self.generation += 1
                self.term = ""
            return
        if term == self.term:
            self._pending = None  # back to the term already asked for: its answer still counts
            return
        if self._pending and self._pending[0] == term and not at_once:
            return  # a key that left the term as it was (a space at its end) does not delay it
        self._pending = (term, now if at_once else now + self.delay)

    def wait(self, now):
        """Seconds until the pending search is due (0 when it is), or None when none is."""
        if self._pending is None:
            return None
        return max(0.0, self._pending[1] - now)

    def due(self, now):
        """The search to send now, or None. Once sent, it is the one whose answers count."""
        if self._pending is None or now < self._pending[1]:
            return None
        term, _ = self._pending
        self._pending = None
        self.generation += 1
        self.term = term
        return Search(self.generation, term)

    def current(self, generation):
        """Whether the answers of this search are still wanted."""
        return generation == self.generation and bool(self.term)

    def reset(self):
        """A fresh start (Buscar opened again): nothing pending, every answer dropped."""
        self._pending = None
        self.generation += 1
        self.term = ""


class Run(object):
    """A search under way: each row's task in a thread of its own, all started at once.

    tasks: {row name: function without arguments}. The window asks ready() as it waits and
    shows each row as it comes in, if the search is still the current one.
    """

    def __init__(self, search, tasks):
        self.search = search
        self._jobs = {name: jobs.Job(task) for name, task in tasks.items()}
        self._taken = set()

    def ready(self):
        """{row: (value, error)} of the rows done since the last call."""
        done = {}
        for name, job in self._jobs.items():
            if name in self._taken or job.is_alive():
                continue
            self._taken.add(name)
            try:
                done[name] = (job.result(), None)
            except Exception as error:  # the row stays empty; the window logs why
                done[name] = (None, error)
        return done

    def waiting(self):
        """The rows still to come."""
        return [name for name in self._jobs if name not in self._taken]

    def done(self):
        return not self.waiting()


# ----- titles ----------------------------------------------------------------------------

LIMIT = 20  # cards a row holds
SPARE = 10  # the server is asked for a few more: copies and hidden libraries leave room
# Buscar's rows ask for films and series by these types, in parallel
KINDS = {"movies": "Movie", "shows": "Series"}


def titles(items, index=None, hidden=(), limit=LIMIT):
    """One card per film or series however many libraries hold it, where its first copy
    stood in the server's answer, with the 4K badge when any copy is 4K.

    index: the server index (serverindex.ServerIndex: keys, visible_groups, groups_4k), or None
    until the service has built it; then copies group by their provider ids alone. hidden:
    the ids of the libraries kodyfin never shows (rows.hidden_ids): a title only there gets
    no card. Returns [(item, is4k)], at most limit.
    """
    stored = index.keys([item.get("Id") for item in items]) if index is not None else {}

    def key(item):
        return stored.get(item.get("Id")) or duplicates.group_key(item)

    groups_4k = ()
    if index is not None:
        if hidden:
            known = {key(item) for item in items if item.get("Id") in stored}
            hidden_only = known - index.visible_groups(known, hidden)
            items = [item for item in items if key(item) not in hidden_only]
        groups_4k = index.groups_4k({key(item) for item in items})
    return duplicates.drop_duplicates(items, key, groups_4k)[:limit]


def find_titles(api, term, kind, index=None, hidden=(), limit=LIMIT):
    """A row of Buscar: the server's films (kind "movies") or series ("shows") for term."""
    return titles(api.search(term, KINDS[kind], limit + SPARE), index, hidden, limit)


# ----- people ----------------------------------------------------------------------------

FROM_LETTERS = 3  # Personas from this many letters on
LOOKUPS = 10  # candidates looked up on the server, all at once


def wants_people(term):
    """Personas from three letters on: shorter terms match half of TMDb."""
    return len("".join(term.split())) >= FROM_LETTERS


def on_server(candidates, find, lookups=LOOKUPS):
    """The TMDb candidates the server knows, in TMDb's order (the most popular first).

    The first `lookups` candidates are looked up by name at once: find(name) gives the server's
    person (its ProviderIds) or None. A candidate stays when that person has the same TMDb id;
    a lookup that fails counts as not found.
    """
    asked = list(candidates[:lookups])

    def lookup(candidate):
        try:
            return find(candidate["name"])
        except jellyfin.JellyfinError:
            return None

    found = jobs.each(lookup, asked, at_once=lookups)
    return [candidate for candidate, person in zip(asked, found)
            if person and duplicates.provider_id(person, "Tmdb") == str(candidate["id"]).lower()]


def find_people(clients, api, term, lookups=LOOKUPS):
    """Personas for term: TMDb's person search, then the server's check (on_server).

    clients: a Pool of tmdb.Client, as a client serves one thread at a time.
    """
    with clients.use() as client:
        candidates = client.search_people(term)
    return on_server(candidates, api.person, lookups)


class Pool(object):
    """Clients for one thread at a time, such as tmdb.Client (one kept connection each): use()
    lends an idle one, or makes one, and takes it back after. Up to `keep` stay for later."""

    def __init__(self, make, keep=2):
        self._make = make
        self._keep = keep
        self._idle = []
        self._lock = threading.Lock()

    def use(self):
        return _Lent(self)

    def _take(self):
        with self._lock:
            if self._idle:
                return self._idle.pop()
        return self._make()

    def _give(self, client, broken=False):
        with self._lock:
            if not broken and len(self._idle) < self._keep:
                self._idle.append(client)
                return
        client.close()

    def close(self):
        with self._lock:
            idle, self._idle = self._idle, []
        for client in idle:
            client.close()


class _Lent(object):
    def __init__(self, pool):
        self._pool = pool
        self._client = None

    def __enter__(self):
        self._client = self._pool._take()
        return self._client

    def __exit__(self, kind, error, trace):
        # A client whose request failed may hold a broken connection: it is not kept
        self._pool._give(self._client, broken=kind is not None)
        return False


def person_url(path):
    """A person's photo from TMDb (its profile path), at the size the Personas row shows."""
    return tmdb.image_url(path, "w185")


# ----- the count line ----------------------------------------------------------------------

class Texts(object):
    """The count line's words. English here; the window fills them from strings.po."""
    movies_count = "{count} movies"
    one_movie = "1 movie"
    shows_count = "{count} shows"
    one_show = "1 show"
    people_count = "{count} people"
    one_person = "1 person"
    full = "{count}+"
    separator = " · "


def count_line(movies, shows, people, texts, full=LIMIT):
    """'5 películas · 2 series · 2 personas': what the rows show, a full row as 20+, and
    the rows without anything left out. The server's totals are no use here: with a search
    term, Jellyfin 12.4.0 reports three times the limit."""
    parts = []
    for count, many, one in ((movies, texts.movies_count, texts.one_movie),
                             (shows, texts.shows_count, texts.one_show),
                             (people, texts.people_count, texts.one_person)):
        if not count:
            continue
        if count == 1:
            parts.append(one)
        else:
            parts.append(many.format(count=texts.full.format(count=full) if count >= full else count))
    return texts.separator.join(parts)
