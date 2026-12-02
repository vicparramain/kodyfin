"""Buscar's AI row prepared once a day: the pool of titles Gemini may offer and each one's card, in
one file the plugin loads in milliseconds (spec: Buscar).

Building the pool in Buscar took 5.9 s on the Streamer (0.4 s of CPU on the PC: the server index's
18,000 titles read, their names made plain twice, a Title object each), and the candidates' cards a
request to the server per question. The service has the catalog in hand for the daily rows anyway
(kodyfin.dailyrows), so it writes the pool ahead, in the plugin's profile (FILENAME):

- the first line, JSON: what every request reads of the titles, as columns rather than records (the
  plain names one text split in C, the flags one character each), so loading makes no object per
  title. Each title's score for its rating, the household's taste and freshness
  (kodyfin.ai.base_score) and the genre that leads it are worked out ahead, and the history sample
  and the taste profile come along (kodyfin.ai.daily_input);
- then a line for each column only the candidates need (REST: their names, copies, ids, years and
  ratings, tab-separated), and a line per title, in the same order: its card (card_of:
  kodyfin.reasons.facts_of without people), or nothing. The plugin keeps those lines as bytes,
  splits a column when a question first needs it and reads only the cards it sends.

SearchPool answers as kodyfin.ai.Pool does, from the columns; a Title is made only for the titles a
question touches (LeanCatalog). As the cards tell each title's countries, it also puts first the
titles of those a request names ("terror japonés": kodyfin.ai.Wish.countries), and as they tell a
series' premise, which genres series never carry it reads as (themes: kodyfin.ai.premise_genres), so
"serie de terror" sends those before the others filed under the genre's stand-ins. A card serves CARD_DAYS, a series' only until an episode comes; the
titles Buscar may offer get theirs, the likeliest first, CARDS_A_DAY a day at most. One missing is
asked of the server at the question, as before.

Without the file, or with one of another server or user, another layout, older than MAX_AGE days,
or made with other hidden libraries, Buscar builds the pool as before (plugin.video.kodyfin's
askai.py).

Pure: no Kodi imports.
"""

import datetime
import json
import os
import re

from . import ai, discovery, present, reasons

FILENAME = "aisearch.json"
VERSION = 1
MAX_AGE = 7  # days a file serves: the daily rows make it again every day the TV is on
CARD_DAYS = 30  # days a card serves (a series' only until an episode comes)
CARDS_A_DAY = 6000  # cards asked of the server in one daily pass at most, the likeliest first
CARD_CHUNK = 100  # ids a request: without people, 0.3 s for 150 on the friend's server
STEP = 500  # titles worked between two pauses of the service
CODE = 0x30  # a genre or a title's flags as one character: chr(CODE + its number)
NATION_CODE = 0x100  # a country of the cards as one character (Latin Extended letters, never a separator)
NO_LEAD = "~"  # the lead of a title with no genre
VISIBLE, ELIGIBLE, POOLED = 1, 2, 4  # flags: shown, in a recommendation row's library, offered
SEP = "\n"
TEXTS = ("keys", "plain", "codes")  # one-line texts in the head, joined by SEP: every request reads them
REST = ("names", "copies", "tmdb", "imdb", "years", "ratings")  # a line each after it, read when needed
TAB = "\t"
SCALE = 1e6  # the base score kept as whole millionths: kodyfin.ai.base_score rounds it so, exactly


def _line(text):
    """A text as a column holds it: one line."""
    return " ".join(str(text or "").split())


def _ordinal(stamp):
    """The day of the server's ISO stamp as a number (date.toordinal), 0 without one."""
    try:
        return datetime.date(int(stamp[:4]), int(stamp[5:7]), int(stamp[8:10])).toordinal()
    except (TypeError, ValueError):
        return 0


def _flags(text, place):
    return ord(text[place]) - CODE


def _nothing():
    return False


# ----- the cards --------------------------------------------------------------------------------

def card_of(item, day, added):
    """A card as the file keeps it, from the server's item (jellyfin.Client.facts without people):
    [the day it was asked, the title's last arrival then (ordinals), the runtime in ticks, seasons,
    episodes, 1 when it is anime if animated, countries, premise]."""
    facts = reasons.facts_of(item, ("Animación",))  # anime then says whether it is, if animated
    return [day, added, int(item.get("RunTimeTicks") or 0), facts.get("seasons") or 0, facts.get("episodes") or 0,
            1 if facts.get("anime") else 0, facts.get("countries") or [], facts.get("premise") or ""]


def facts_from(card, genres):
    """What kodyfin.reasons.facts_of gave for the card's item, with the title's genres now."""
    _, _, ticks, seasons, episodes, anime, countries, premise = card
    facts = {}
    minutes = int(round(ticks / 600000000.0))
    if minutes > 0:
        facts["minutes"] = minutes
    if seasons:
        facts["seasons"] = seasons
    if episodes:
        facts["episodes"] = episodes
    if premise:
        facts["premise"] = premise
    if countries:
        facts["countries"] = list(countries)
    if anime and "Animación" in genres:
        facts["anime"] = True
    return facts


# ----- made by the service ----------------------------------------------------------------------

class Draft(object):
    """The file being made from the daily rows' catalog (discovery.Catalog, and the hidden and skipped
    libraries it was read with), their AI input (kodyfin.ai.daily_input: the history sample, what was
    begun or disliked, the taste profile) and imdb_keys (ServerIndex.imdb_keys). previous: the last
    file's cards (cards_of), kept while they serve. between(): the service's pause, every STEP titles.
    wanted() names the copies whose card to ask for, add() takes the server's answers, text() is the
    file."""

    def __init__(self, catalog, hidden, skipped, ai_input, imdb_keys, day, source, previous=None, between=None):
        from . import aisearch
        between = between or _nothing
        given = ai_input or {}
        left_out = set(given.get("started") or ()) | set(given.get("disliked") or ())
        self.day, self.source = day, source
        self.hidden, self.skipped = sorted(hidden), sorted(skipped)
        self.profile, self.history = given.get("profile") or {}, given.get("history") or []
        self.genres = sorted({name for title in catalog.titles.values() for name in title.genres})
        if len(self.genres) >= ord(NO_LEAD) - CODE:
            raise ValueError("too many genres for a character each")
        code = self.code = {name: chr(CODE + number) for number, name in enumerate(self.genres)}
        between()
        imdb_of = {}
        for (_, imdb_id), key in sorted((imdb_keys or {}).items()):
            imdb_of.setdefault(key, []).append(imdb_id)
        between()
        best = set(reasons.best_of_year(catalog.titles, discovery.credible).values())
        between()
        columns = self.columns = {name: [] for name in TEXTS + REST + ("kinds", "flags", "base", "lead")}
        self.best, self.added, lookup = [], [], set()
        for place, (key, title) in enumerate(catalog.titles.items()):
            flags = (VISIBLE if title.visible else 0) | (ELIGIBLE if title.eligible else 0)
            if title.visible and key not in left_out:
                flags |= POOLED
            lead = discovery.lead_genre(self.profile, title.genres)
            columns["keys"].append(key)
            columns["kinds"].append("S" if title.kind == "Series" else "M")
            columns["names"].append(_line(title.name))
            columns["plain"].append(ai.plain(present.clean_title(title.name, title.year)[0]))
            columns["years"].append(str(title.year or ""))
            columns["codes"].append("".join(code[name] for name in title.genres))
            columns["ratings"].append("" if title.rating is None else repr(title.rating))
            columns["flags"].append(chr(CODE + flags))
            columns["base"].append(int(round(ai.base_score(title, self.profile, day.year) * SCALE)))
            columns["lead"].append(code[lead] if lead else NO_LEAD)
            columns["copies"].append(catalog.shown_copy(key, False, hidden, skipped))
            columns["tmdb"].append(_line(title.tmdb))
            columns["imdb"].append("|".join(imdb_of.get(key) or ()))
            self.added.append(_ordinal(title.added))
            if key in best:
                self.best.append(place)
            if title.visible:
                lookup.update(aisearch.title_parts(title.name))
            if (place + 1) % STEP == 0:
                between()
        between()
        self.lookup = sorted(lookup)
        # The last file's cards that still serve: of the same copy, younger than CARD_DAYS and asked
        # after the title's last arrival (a series' new episodes)
        today = day.toordinal()
        self.cards = []
        for place, copy in enumerate(columns["copies"]):
            card = (previous or {}).get(copy)
            fresh = card and today - card[0] < CARD_DAYS and card[1] >= self.added[place]
            self.cards.append(card if fresh else None)
        self._places = {copy: place for place, copy in enumerate(columns["copies"])}

    def wanted(self, count=CARDS_A_DAY):
        """The copies of the titles Buscar may offer whose card is missing, the likeliest first (by
        their score for rating, taste and freshness), count at most."""
        flags, base = self.columns["flags"], self.columns["base"]
        order = sorted((place for place, card in enumerate(self.cards) if card is None
                        and _flags(flags, place) & POOLED), key=lambda place: (-base[place], place))
        return [self.columns["copies"][place] for place in order[:count]]

    def add(self, items):
        """The server's items of wanted copies (jellyfin.Client.facts, people=False): their cards."""
        today = self.day.toordinal()
        for item in items or ():
            place = self._places.get(item.get("Id"))
            if place is not None:
                self.cards[place] = card_of(item, today, self.added[place])

    def counts(self):
        """(cards, titles Buscar may offer)."""
        flags = self.columns["flags"]
        pooled = [place for place in range(len(self.cards)) if _flags(flags, place) & POOLED]
        return sum(1 for place in pooled if self.cards[place]), len(pooled)

    def themes(self, between=_nothing):
        """For each title, the genres series never carry that its card's premise reads as
        (kodyfin.ai.premise_genres), as genre characters: a series' only."""
        kinds, found = self.columns["kinds"], []
        for place, card in enumerate(self.cards):
            found.append("".join(self.code[name] for name in ai.premise_genres(card[7]) if name in self.code)
                         if card and kinds[place] == "S" else "")
            if (place + 1) % (STEP * 4) == 0:
                between()
        return found

    def lines(self, between=None):
        """The file's lines: the pool's JSON, then the REST columns, a line each, and each title's card
        on a line of its own (empty without one)."""
        between = between or _nothing
        columns = self.columns
        head = {"version": VERSION, "source": self.source, "day": self.day.isoformat(), "hidden": self.hidden,
                "skipped": self.skipped, "genres": self.genres, "history": self.history, "profile": self.profile,
                "best": self.best, "lookup": SEP.join(self.lookup), "base": columns["base"],
                "kinds": "".join(columns["kinds"]), "flags": "".join(columns["flags"]), "lead": "".join(columns["lead"])}
        for name in TEXTS:
            head[name] = SEP.join(columns[name])
        # The countries of the cards: a table, and each title's as characters (NATION_CODE + its place)
        head["countries"] = sorted({name for card in self.cards if card for name in card[6]})
        head["themes"] = SEP.join(self.themes(between))
        place_of = {name: chr(NATION_CODE + number) for number, name in enumerate(head["countries"])}
        head["nations"] = SEP.join("".join(place_of[name] for name in card[6]) if card else "" for card in self.cards)
        parts = []
        for name, value in head.items():  # a field at a time, so the service may pause between them
            parts.append(json.dumps(name) + ":" + json.dumps(value, ensure_ascii=False, separators=(",", ":")))
            if len(parts) % 6 == 0:
                between()
        yield "{" + ",".join(parts) + "}"
        del parts, head
        for name in REST:
            yield TAB.join(columns[name])
        between()
        for place, card in enumerate(self.cards):
            yield json.dumps(card, ensure_ascii=False, separators=(",", ":")) if card else ""
            if (place + 1) % (STEP * 4) == 0:
                between()

    def write(self, path, between=None):
        """Write the file whole or not at all, a line at a time: the plugin may read it at any moment."""
        folder = os.path.dirname(path)
        if folder:
            os.makedirs(folder, exist_ok=True)
        temporary = path + ".tmp"
        with open(temporary, "w", encoding="utf-8", newline="\n") as stored:
            for line in self.lines(between):
                stored.write(line)
                stored.write(SEP)
        os.replace(temporary, path)


def read(path):
    """(the pool's head, the lines after it as bytes: the REST columns and the cards), or None: no file,
    unreadable or of another layout."""
    try:
        with open(path, "rb") as stored:
            head = stored.readline()
            rest = stored.read()
        data = json.loads(head)
    except (OSError, ValueError):
        return None
    if not isinstance(data, dict) or data.get("version") != VERSION:
        return None
    return data, rest


def cards_of(stored, source, between=None):
    """{copy: card} of a file read(), when it is of this server and user."""
    if not stored or stored[0].get("source") != source:
        return {}
    between = between or _nothing
    data, rest = stored
    lines = rest.split(b"\n")
    copies = lines[REST.index("copies")].decode("utf-8").split(TAB) if len(lines) > len(REST) else []
    kept = {}
    for place, (copy, line) in enumerate(zip(copies, lines[len(REST):])):
        if line:
            try:
                card = json.loads(line)
            except ValueError:
                card = None
            if isinstance(card, list) and len(card) == 8:
                kept[copy] = card
        if (place + 1) % (STEP * 4) == 0:
            between()
    return kept


def problem(data, source, hidden, today=None):
    """Why the pool's columns (read()) do not serve this server and user (source:
    serverindex.fingerprint) with these hidden libraries, or "" when they do: no older than MAX_AGE
    days, for the log."""
    if not data:
        return "none"
    if data.get("source") != source:
        return "another server or user"
    if sorted(hidden) != data.get("hidden"):
        return "other hidden libraries"
    try:
        age = ((today or datetime.date.today()) - datetime.date(*(int(part) for part in data["day"].split("-")))).days
    except (KeyError, TypeError, ValueError):
        return "no day"
    return "" if 0 <= age <= MAX_AGE else "{} days old".format(age)


# ----- read by the plugin -------------------------------------------------------------------------

class Lazy(object):
    """A mapping made when first read: most questions never need it."""

    def __init__(self, make):
        self._make, self._made = make, None

    def mapping(self):
        if self._made is None:
            self._made = self._make()
        return self._made

    def get(self, key, default=None):
        return self.mapping().get(key, default)

    def __getitem__(self, key):
        return self.mapping()[key]

    def __contains__(self, key):
        return key in self.mapping()

    def __len__(self):
        return len(self.mapping())

    def __bool__(self):
        return True


class Titles(object):
    """{key: discovery.Title} of the file, each made when first asked for."""

    def __init__(self, pool):
        self._pool, self._made = pool, {}

    def __getitem__(self, key):
        title = self._made.get(key)
        if title is None:
            title = self._made[key] = self._pool.title(self._pool.place[key])
        return title

    def get(self, key, default=None):
        return self[key] if key in self._pool.place else default

    def __contains__(self, key):
        return key in self._pool.place

    def __len__(self):
        return len(self._pool.all_keys)

    def __iter__(self):
        return iter(self._pool.all_keys)

    def keys(self):
        return list(self._pool.all_keys)

    def items(self):
        return [(key, self[key]) for key in self._pool.all_keys]

    def values(self):
        return [self[key] for key in self._pool.all_keys]


class LeanCatalog(object):
    """What Buscar asks of kodyfin.discovery.Catalog, from the file's columns: titles, by_tmdb,
    group_of (of the copies shown), shown_copy, and find_by_name for kodyfin.aisearch.by_name."""

    def __init__(self, pool):
        self._pool = pool
        self.titles = Titles(pool)
        self.by_tmdb = Lazy(self._by_tmdb)
        self.group_of = Lazy(lambda: dict(zip(pool.column("copies"), pool.all_keys)))

    def _by_tmdb(self):
        pool, found = self._pool, {}
        for place, tmdb_id in enumerate(pool.column("tmdb")):
            if tmdb_id:
                found.setdefault((pool.kind(place), tmdb_id), pool.all_keys[place])
        return found

    def shown_copy(self, key, eligible_only=True, hidden=(), skipped=()):
        """The copy a card shows, as the file has it: of the libraries shown, the one played by
        default (Catalog.shown_copy with eligible_only False, as Buscar asks)."""
        return self._pool.column("copies")[self._pool.place[key]]

    def find_by_name(self, names, kind, year):
        """The key of the first visible title of kind whose plain name is one of names, its year a
        year apart at most (any without a year to go by); None when there is none."""
        pool = self._pool
        letter = "S" if kind == "Series" else "M"
        for place, name in enumerate(pool.column("plain")):
            if name in names and pool.kinds[place] == letter and _flags(pool.flags, place) & VISIBLE:
                found = pool.year(place)
                if year is None or not found or abs(found - year) <= 1:
                    return pool.all_keys[place]
        return None


class SearchPool(ai.Pool):
    """kodyfin.ai.Pool from the file: the same answers (candidates, their cards and entries) from the
    columns, with nothing made per title as it loads. rest: the cards' lines (read())."""

    def __init__(self, data, rest=b""):  # not Pool.__init__, which reads every title
        self.data, self._rest, self._lines = data, rest, None
        self.profile = data.get("profile") or {}
        self.hidden, self.skipped = set(data.get("hidden") or ()), set(data.get("skipped") or ())
        self.history = data.get("history") or []
        self.genre_names = data.get("genres") or []
        self.all_keys = data["keys"].split(SEP) if data.get("keys") else []
        self.place = {key: place for place, key in enumerate(self.all_keys)}
        self.kinds, self.flags, self.base = data["kinds"], data["flags"], data["base"]
        self._years = None
        self.pooled = [place for place, flag in enumerate(self.flags) if (ord(flag) - CODE) & POOLED]
        self.cards = {}  # the server's items asked for at a question (Pool.fetch)
        self.catalog = LeanCatalog(self)
        self._columns = {}
        self.names = Lazy(self._names)
        self._best = Lazy(lambda: {(self.kind(place), self.year(place)): self.all_keys[place]
                                   for place in data.get("best") or ()})

    @property
    def keys(self):
        """The titles Buscar may offer (Pool.keys)."""
        return [self.all_keys[place] for place in self.pooled]

    def column(self, name):
        """A column of one-line texts, split once: the head's, or a REST line's."""
        if name not in self._columns:
            if name in REST:
                lines, at = self.lines(), REST.index(name)
                text, sep = lines[at].decode("utf-8") if at < len(lines) else "", TAB
            else:
                text, sep = self.data.get(name) or "", SEP
            self._columns[name] = text.split(sep) if text else [""] * len(self.all_keys)
        return self._columns[name]

    def lines(self):
        """The lines after the head (bytes): the REST columns, then the cards."""
        if self._lines is None:
            self._lines = self._rest.split(b"\n") if self._rest else []
        return self._lines

    def kind(self, place):
        return "Series" if self.kinds[place] == "S" else "Movie"

    def year(self, place):
        """A title's year, None without one."""
        year = self.column("years")[place]
        return int(year) if year else None

    @property
    def years(self):
        """Every title's year, 0 without one, read when first needed (a request for an era)."""
        if self._years is None:
            self._years = [int(year) if year else 0 for year in self.column("years")]
        return self._years

    def title(self, place):
        """The discovery.Title at place, without its copies."""
        title = discovery.Title(self.all_keys[place], self.kind(place), self.column("names")[place],
                                self.year(place), self.column("tmdb")[place] or None)
        title.genres = [self.genre_names[ord(code) - CODE] for code in self.column("codes")[place]]
        rating = self.column("ratings")[place]
        title.rating = float(rating) if rating else None
        flags = _flags(self.flags, place)
        title.visible, title.eligible = bool(flags & VISIBLE), bool(flags & ELIGIBLE)
        return title

    def _names(self):
        """{plain name: key}, a visible title's before another's (Pool.names: "como <título>")."""
        found = {}
        for place, name in enumerate(self.column("plain")):
            if name and (name not in found or _flags(self.flags, place) & VISIBLE):
                found[name] = self.all_keys[place]
        return found

    def lookup(self):
        """The sorted plain names kodyfin.aisearch.known_title reads (title_names)."""
        return self.data["lookup"].split(SEP) if self.data.get("lookup") else []

    def imdb_keys(self):
        """{(kind, IMDb id): key}, as ServerIndex.imdb_keys gives them, made when first read."""
        def make():
            found = {}
            for place, ids in enumerate(self.column("imdb")):
                for imdb_id in ids.split("|") if ids else ():
                    found[(self.kind(place), imdb_id)] = self.all_keys[place]
            return found
        return Lazy(make)

    def _scored(self, wish, wanted, kinds, kids):
        """As Pool._scored, from the columns: [(score, key)], the best first."""
        code = {name: chr(CODE + number) for number, name in enumerate(self.genre_names)}
        letters = {"S" if kind == "Series" else "M" for kind in kinds}
        must = {code[name] for name in wish.genres if name in code}  # a film's; a series' may be a stand-in
        series_must = {code[name] for name in ai.series_must(wish.genres) if name in code} if "S" in letters else set()
        if wish.genres and not must and not series_must:
            return []  # no title has a genre it names
        weights = {code[name]: weight for name, weight in wanted.items() if name in code}
        terms = ai.series_terms(wanted, code.get)
        named = re.compile("(?:^| )(?:{})".format("|".join(re.escape(stem) for stem in wish.words))).search \
            if wish.words else None
        codes, plain, kinds_of, flags = self.column("codes"), self.column("plain"), self.kinds, self.flags
        years, base, all_keys = self.years if wish.years else None, self.base, self.all_keys
        low, high = wish.years or (0, 0)
        like = self.place.get(wish.like) if wish.like else None
        places = self.pooled
        themes = self.column("themes")
        wanted_codes = {name for _, name, _ in terms if name is not None}
        if wanted:  # only the titles that share a genre it wants, a series' stand-in or premise: in C
            places = set()
            for one in set(weights) | {other for _, _, stand_ins in terms for other in stand_ins}:
                places.update(place for place, text in enumerate(codes) if one in text)
            for one in wanted_codes:
                places.update(place for place, text in enumerate(themes) if one in text)
        nation = self.of_countries(wish.countries)
        scored = []
        for place in places:
            if place == like or kinds_of[place] not in letters:
                continue
            if not ((ord(flags[place]) - CODE) & POOLED and (kids or (ord(flags[place]) - CODE) & ELIGIBLE)):
                continue
            if wish.years and not (years[place] and low <= years[place] <= high):
                continue
            title_codes = codes[place]
            tier = 0.0
            if kinds_of[place] == "S":
                read = themes[place]
                overlap, itself, by_premise = ai.series_overlap(terms, title_codes, read)
                tier = ai.series_tier(wanted, itself, by_premise)
                if wish.genres and not (series_must.intersection(title_codes) or must.intersection(read)):
                    continue
            else:
                overlap = sum(weights.get(one, 0.0) for one in title_codes) if weights else 0.0
                if wish.genres and not must.intersection(title_codes):
                    continue
            if wanted and not overlap:
                continue
            score = 1.5 * overlap + base[place] / SCALE + (2.5 if named and named(plain[place]) else 0.0)
            score = score - tier if tier else score
            scored.append((score + ai.NATION if place in nation else score, all_keys[place]))
        scored.sort(key=lambda pair: (-pair[0], pair[1]))
        return scored

    def of_countries(self, countries):
        """The places of the titles whose card names one of countries (none asked: an empty set)."""
        table = self.data.get("countries") or []
        wanted = {chr(NATION_CODE + number) for number, name in enumerate(table) if name in countries}
        if not wanted:
            return frozenset()
        return {place for place, text in enumerate(self.column("nations")) if text and not wanted.isdisjoint(text)}

    def varied(self, scored, count, per_genre, series_share):
        """As kodyfin.ai.varied, by the leads worked out ahead."""
        kinds, lead, place = self.kinds, self.data["lead"], self.place
        return ai.varied_by(scored, count, per_genre, series_share, lambda key: kinds[place[key]] == "S",
                            lambda key: lead[place[key]])

    def card(self, key):
        """The card made ahead for a title (card_of), or None."""
        lines, place = self.lines(), self.place.get(key)
        at = len(REST) + place if place is not None else len(lines)
        line = lines[at] if at < len(lines) else b""
        if not line:
            return None
        try:
            card = json.loads(line)
        except ValueError:
            return None
        return card if isinstance(card, list) and len(card) == 8 else None

    def fetch(self, copies, api):
        """As Pool.fetch, for the copies whose card was not made ahead."""
        group_of = self.catalog.group_of
        missing = [copy for copy in copies if copy and not (copy in group_of and self.card(group_of[copy]))]
        if missing:
            ai.Pool.fetch(self, missing, api)

    def short(self, keys, api, minutes=None, short=True):
        """As Pool.short: the runtimes of the cards made ahead, the rest asked of the server."""
        copies = self.shown(keys)
        self.fetch(copies, api)
        runtimes = {}
        for key, copy in zip(keys, copies):
            card = self.card(key)
            runtimes[copy] = card[2] if card else (self.cards.get(copy) or {}).get("RunTimeTicks") or 0
        return self.short_only(keys, runtimes, minutes=minutes, short=short)

    def facts(self, key, copy):
        """As Pool.facts: the card made ahead, else the server's item asked for at the question."""
        card = self.card(key)
        if card:
            return facts_from(card, self.catalog.titles[key].genres)
        return ai.Pool.facts(self, key, copy)


def load(path, source, hidden, today=None):
    """(the SearchPool of the file at path, "") when it serves, else (None, why not: problem())."""
    stored = read(path)
    why = problem(stored[0] if stored else None, source, hidden, today)
    return (None, why) if why else (SearchPool(*stored), "")
