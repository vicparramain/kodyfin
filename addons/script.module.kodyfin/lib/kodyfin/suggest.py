"""Buscar's suggestions (Netflix's TV search): a column of up to five under the keyboard.

Nothing typed leaves the TV for them (CLAUDE.md: a title being typed never leaves): no request at all,
TMDb's and Gemini's least of all.

- While typing (Index.complete): completions from the local index, the day's search pool that the service
  prepares for Buscar (kodyfin.searchpool, the file the AI row reads): the server's titles kodyfin shows
  first, then people, then genres, each matched by the start of its name or of one of its words, with no
  case or accents ("bre": Breaking Bad). Titles go by the pool's score for each (its rating, the
  household's taste and its freshness: kodyfin.ai.base_score), a whole name before a name's start and a
  start before a word's; a name shows once, whatever titles share it. People are the household's own:
  who directs, created or stars in the titles of its history sample (kodyfin.ai.daily_input), the most
  seen first; genres are the server's, by the names they go by (kodyfin.genres, their other names too:
  "thri" finds Suspense). People and genres show from OTHERS_FROM letters on and take OTHERS places at
  most while titles match.
- With the field empty: the last KEEP searches (remember), kept in the plugin's profile (FILENAME) only and
  never sent anywhere; Ajustes clears them.

Pure: no Kodi imports. The window reads the pool and the file, and shows what comes back.
"""

import bisect
import itertools
import json
import os
from collections import namedtuple

from . import ai, genres, present

LIMIT = 5  # suggestions the column shows
OTHERS = 2  # places people and genres take at most while titles match
OTHERS_FROM = 3  # letters a query needs before people and genres show, as Personas (kodyfin.search)
KEEP = 5  # searches remembered
FILENAME = "searches.json"  # in the plugin's profile
SKIPPED_GENRES = ("Película de TV",)  # as Explorar por género (kodyfin.discovery.TILE_SKIP)

TITLE, PERSON, GENRE, RECENT = "title", "person", "genre", "recent"
# text: what the column shows and the field takes; kind: one of the four; grid: a genre's grid ("movies" or
# "shows", the kind it has more titles of), where OK on it opens
Suggestion = namedtuple("Suggestion", "text kind grid", defaults=("",))

_LINE = "\n"


class Index(object):
    """The completions of one Buscar window. titles: [(plain name, name, year, score)] of the titles kodyfin
    shows (the pool's columns); people: [name], the most seen first; genres: [name]; genre_grid(name): the
    grid its suggestion opens ("movies" when not given)."""

    def __init__(self, titles=(), people=(), genre_names=(), genre_grid=None):
        ordered = sorted(titles, key=lambda title: -title[3])  # the best first, else in the pool's order
        self._plains = [title[0] for title in ordered]
        self._names = [title[1] for title in ordered]
        self._years = [title[2] for title in ordered]
        # One text the C searches walk: every plain name on a line of its own, the best first, so the first
        # hits are the best titles and a search stops as soon as the column is full
        self._text = _LINE + _LINE.join(self._plains) + _LINE
        self._starts = list(itertools.accumulate((len(plain) + 1 for plain in self._plains), initial=1))[:-1]
        self._people = [(ai.plain(name), name) for name in people]
        self._genres = [(name, [ai.plain(other) for other in (name,) + genres.ALIASES.get(name, ())])
                        for name in genre_names if name not in SKIPPED_GENRES]
        self._grid = genre_grid or (lambda name: "movies")

    def __len__(self):
        return len(self._plains)

    def complete(self, text, limit=LIMIT):
        """The column for what is typed: [Suggestion], titles first, then people, then genres."""
        query = ai.plain(text)
        if not query:
            return []
        titles = self._titles(query, limit)
        others = []
        if len(query.replace(" ", "")) >= OTHERS_FROM:
            taken = {ai.plain(found.text) for found in titles}
            for name in _matching(self._people, query):
                if ai.plain(name) not in taken:
                    taken.add(ai.plain(name))
                    others.append(Suggestion(name, PERSON))
            for name in self._genre_names(query):
                if ai.plain(name) not in taken:
                    taken.add(ai.plain(name))
                    others.append(Suggestion(name, GENRE, self._grid(name)))
        kept = min(len(titles), limit - min(len(others), OTHERS))
        return titles[:kept] + others[:limit - kept]

    def _titles(self, query, limit):
        """The best titles named so: the whole name, then its start, then a word's start. Each hit's line is
        the title's place; str.find walks the text in C, so a short query stops at the first few hits."""
        found, taken = [], set()
        for needle, inside in ((_LINE + query + _LINE, 1), (_LINE + query, 1), (" " + query, 0)):
            at = self._text.find(needle)
            while at >= 0 and len(found) < limit:
                place = bisect.bisect_right(self._starts, at + inside) - 1
                plain = self._plains[place]
                if plain not in taken:
                    taken.add(plain)
                    year = self._years[place]
                    shown = present.clean_title(self._names[place], int(year) if str(year).isdigit() else None)[0]
                    found.append(Suggestion(" ".join(shown.split()), TITLE))
                at = self._text.find(needle, at + 1)
            if len(found) >= limit:
                break
        return found

    def _genre_names(self, query):
        starts, words = [], []
        for name, plains in self._genres:
            if any(plain.startswith(query) for plain in plains):
                starts.append(name)
            elif any((" " + query) in plain for plain in plains):
                words.append(name)
        return starts + words

    @classmethod
    def from_pool(cls, pool):
        """The index of a kodyfin.searchpool.SearchPool: its titles kodyfin shows, the people of its history
        sample and its genres."""
        from . import searchpool
        data = pool.data
        plains = (data.get("plain") or "").split(searchpool.SEP)
        names, years, flags, base = pool.column("names"), pool.column("years"), pool.flags, pool.base
        count = min(len(plains), len(names), len(years), len(flags), len(base))
        titles = [(plains[place], names[place], years[place], base[place]) for place in range(count)
                  if plains[place] and (ord(flags[place]) - searchpool.CODE) & searchpool.VISIBLE]
        return cls(titles, people_of(pool.history), pool.genre_names, grid_of(pool))


def _matching(entries, query):
    """The names of entries ([(plain, name)]) that start so, then those with a word that does."""
    starts = [name for plain, name in entries if plain.startswith(query)]
    words = [name for plain, name in entries if not plain.startswith(query) and (" " + query) in plain]
    return starts + words


def people_of(history):
    """The people of the household's history sample (its entries' directors, creators and cast), the most
    seen first, else in the order they come."""
    seen = {}
    for entry in history or ():
        for field in ("directors", "creators", "cast"):
            for name in entry.get(field) or ():
                name = " ".join(str(name or "").split())
                if name:
                    seen[name] = seen.get(name, 0) + 1
    order = {name: place for place, name in enumerate(seen)}
    return sorted(seen, key=lambda name: (-seen[name], order[name]))


def grid_of(pool):
    """genre_grid for a pool: "shows" for a genre more of whose titles kodyfin shows are series, else
    "movies". Worked out for a genre the first time it is suggested."""
    from . import searchpool
    code_of = {name: chr(searchpool.CODE + number) for number, name in enumerate(pool.genre_names)}
    made = {}

    def grid(name):
        if name not in made:
            code, films, series = code_of.get(name), 0, 0
            if code:
                kinds, flags = pool.kinds, pool.flags
                for place, codes in enumerate(pool.column("codes")):
                    if code in codes and (ord(flags[place]) - searchpool.CODE) & searchpool.VISIBLE:
                        if kinds[place] == "S":
                            series += 1
                        else:
                            films += 1
            made[name] = "shows" if series > films else "movies"
        return made[name]
    return grid


# ----- the recent searches ------------------------------------------------------------------------

def remember(searches, text, keep=KEEP):
    """searches with text first: the same search once, whatever its case or accents, KEEP at most."""
    text = " ".join((text or "").split())
    plain = ai.plain(text)
    if not plain:
        return list(searches or ())
    return ([text] + [old for old in searches or () if ai.plain(old) != plain])[:keep]


def recent(searches):
    """The column with the field empty: the recent searches."""
    return [Suggestion(text, RECENT) for text in searches or ()]


def read(path):
    """The recent searches kept at path, the newest first ([] without a file that reads)."""
    try:
        with open(path, encoding="utf-8") as stored:
            found = json.load(stored)
    except (OSError, ValueError):
        return []
    if not isinstance(found, list):
        return []
    return [text for text in found if isinstance(text, str) and text.strip()][:KEEP]


def write(path, searches):
    """Keep searches at path, whole or not at all; none removes the file."""
    if not searches:
        try:
            os.remove(path)
        except OSError:
            pass
        return
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(list(searches)[:KEEP], stored, ensure_ascii=False)
    os.replace(temporary, path)
