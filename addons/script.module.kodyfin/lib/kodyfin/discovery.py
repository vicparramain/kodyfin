"""Discovery: the rows of Inicio worked out once a day (spec: Discovery).

  top10        Top 10 en tu servidor: TMDb's trending titles this week the server has, ranked
  because      Porque viste «título»: Jellyfin's suggestions for a title finished lately,
               another one each day
  recommended  Recomendado para ti: TMDb's recommendations for titles finished lately
  genres       Explorar por género: the server's genres as tiles, near-duplicates merged
  unwatched    De tus géneros, sin ver: the server's titles scored by the user's taste
  saga         Termina la saga: the next film of each collection the user started
  pick         ¿No sabes qué ver?: the titles that fit the user's taste best, one on show at a time

Every row holds only titles on the server, in a library kodyfin shows, and not watched; one
card per title however many libraries hold it, and a title in one row only. The children's
and anime libraries stay out of the recommendation rows unless that empties one
(rows.DISCOVERY_SKIP). The daily rotation comes from the date, so Inicio changes each day but
not on each visit.

The user's ratings (kodyfin.ratings) weigh on the taste profile: Me encanta and Me gusta for
their genres, a favourite (Mi lista) a little, No me gusta against them; a title rated No me gusta
never shows in a recommendation row (Top 10, a ranking, still shows it), nor leads Porque viste
or Recomendado para ti.

Pure: no Kodi, no network. kodyfin.dailyrows gathers the inputs in the service and writes
the rows with write(); the plugin reads them back with read().
"""

import datetime
import json
import os
import zlib
from collections import namedtuple

from . import duplicates, genres

VERSION = 1
FILENAME = "discovery.json"  # in the plugin's profile folder, next to the server index

LIMIT = 20  # cards a row shows
TOP = 10
# Titles kept beyond a row's cards: they stand in for cards watched later the same day.
SPARE = 6
TOP_SPARE = 4

YEAR = datetime.timedelta(days=365)  # the taste profile looks back this far
EPOCH = datetime.datetime(1970, 1, 1)  # Trakt's dates come as epoch seconds (kodyfin.traktsync)
HALF_LIFE = 120.0  # days: a play this old counts half
OLDEST = 0.15  # the least a play counts, however old
DROPPED_BEFORE = 20  # percent: a title left before this counts against its genres...
DROPPED_AFTER = datetime.timedelta(days=14)  # ...once it has been left this long
MIN_RATING = 6.0  # De tus géneros: well rated only
MIN_MATCH = 0.15  # and a real match with the user's genres
WEAK = 5.0  # suggestions rated below this are left out of every row but Top 10
# TMDb's best films stay under 9 and its best series near it: a higher community rating comes
# from a handful of votes, so it says nothing (the server does not tell how many votes).
CREDIBLE = 9.2
PER_GENRE = 5  # at most this many titles of a row led by the same genre
PICKS = 12  # ¿No sabes qué ver?: today's picks, Otra going through them in turn...
PICK_PER_GENRE = 2  # ...from as many genres as there are
SEED_POOL = 12  # Recomendado: the best recent titles...
SEEDS = 6  # ...of which these many feed today's row
SOURCES = 8  # Porque viste turns through the last titles finished
TILE_MINIMUM = 12  # a genre tile needs this many titles
TILE_RATING = 7.0  # its backdrop comes from a title rated this well
TILE_CHOICES = 4  # backdrops tried per tile, as some titles have none

# Weights of a title in the taste profile, by how far the user went
FINISHED, WATCHED_PART, STARTED, DROPPED = 1.0, 0.6, 0.3, -0.7
# and by what the user said of it (kodyfin.ratings), on top of the plays, whenever it was said:
# Me encanta, Me gusta, a favourite without a rating (saved in Mi lista), No me gusta
LOVED, LIKED, SAVED, DISLIKED = 1.2, 0.8, 0.4, -1.0
RATING_WEIGHTS = {"love": LOVED, "up": LIKED, "down": DISLIKED}

# Genre names: one per genre, in Spanish (kodyfin.genres)
GENRE_ALIASES = genres.ALIASES
# Genres that make no tile: not something to browse by
TILE_SKIP = ("Película de TV",)

_SEEN_GENRES = {}


def genre(raw):
    """The name a genre goes by: 'Action & Adventure' -> 'Acción'."""
    name = _SEEN_GENRES.get(raw)
    if name is None:
        name = _SEEN_GENRES[raw] = genres.name(raw)
    return name


def _clamp(value, low=0.0, high=1.0):
    return max(low, min(high, value))


def _jitter(day, key):
    """0 to 1, the same all day for a title, another tomorrow: the daily rotation."""
    return zlib.crc32("{}|{}".format(day.isoformat(), key).encode("utf-8")) / 4294967295.0


def credible(rating):
    """The community rating, or None when there is none or it is too high to trust (CREDIBLE)."""
    return rating if rating is not None and rating <= CREDIBLE else None


def quality(rating):
    """A community rating as 0 to 1: 6 and below 0, 8.5 and above 1; untrusted ones 0."""
    return _clamp(((credible(rating) or 0) - MIN_RATING) / 2.5)


def weak(title):
    """Rated, and rated poorly: such a suggestion is not worth a card."""
    return title.rating is not None and title.rating < WEAK


def recency(when, now):
    """What a play counts by its age: 1 today, half after HALF_LIFE days, never under OLDEST."""
    if not when:
        return OLDEST
    days = max(0.0, (now - when).total_seconds() / 86400.0)
    return max(OLDEST, 0.5 ** (days / HALF_LIFE))


def when_played(item):
    """The item's last play (naive UTC datetime) from its user data, or None."""
    from .stamps import parse
    return parse((item.get("UserData") or {}).get("LastPlayedDate"))


# ----- the server's titles -------------------------------------------------------------

class Title(object):
    """One title of the server: every copy of a film or series (a duplicate group)."""
    __slots__ = ("key", "kind", "name", "year", "tmdb", "genres", "rating", "added", "copies", "visible",
                 "eligible")

    def __init__(self, key, kind, name, year, tmdb):
        self.key, self.kind, self.name, self.year, self.tmdb = key, kind, name, year, tmdb
        self.genres, self.rating, self.added, self.copies = [], None, "", []
        self.visible = self.eligible = False

    def __repr__(self):
        return "Title({})".format(self.key)


class Catalog(object):
    """The server index by title. rows: ServerIndex.catalog(); hidden: ids of the libraries
    kodyfin never shows (rows.hidden_ids); skipped: those the recommendation rows leave out
    (rows.discovery_skip_ids)."""

    def __init__(self, rows, hidden=(), skipped=()):
        from .serverindex import genre_list
        hidden, skipped = set(hidden), set(skipped)
        self.titles = {}
        self.group_of = {}  # copy id -> title key
        self.by_tmdb = {}  # (kind, TMDb id) -> title key
        self.raw_genres = {}  # (kind, genre) -> the server's names merged into it
        for item_id, library, kind, name, year, tmdb, added, is4k, key, genres, rating in rows:
            title = self.titles.get(key)
            if title is None:
                title = self.titles[key] = Title(key, kind, name, year, tmdb)
            title.copies.append(duplicates.Member(item_id, library, bool(is4k), added))
            for raw in genre_list(genres):
                canonical = genre(raw)
                self.raw_genres.setdefault((kind, canonical), set()).add(raw)
                if canonical not in title.genres:
                    title.genres.append(canonical)
            if rating is not None and (title.rating is None or rating > title.rating):
                title.rating = rating
            title.added = max(title.added, added or "")
            title.year = title.year or year
            if library not in hidden:
                title.visible = True
                if library not in skipped:
                    title.eligible = True
            self.group_of[item_id] = key
            if tmdb:
                self.by_tmdb.setdefault((kind, tmdb), key)

    def shown_copy(self, key, eligible_only=True, hidden=(), skipped=()):
        """The copy a card shows: the one to play by default among those in libraries the row
        takes (duplicates.best_first)."""
        copies = [copy for copy in self.titles[key].copies
                  if copy.library not in hidden and not (eligible_only and copy.library in skipped)]
        return duplicates.best_first(copies or self.titles[key].copies)[0].id

    def is4k(self, key, hidden=()):
        return any(copy.is4k for copy in self.titles[key].copies if copy.library not in hidden)


def eligible(title):
    return title.eligible


def visible(title):
    return title.visible


# ----- what the user watched --------------------------------------------------------------

class History(object):
    """What the user watched, by title.

    finished: {key: when last played} for films played and series watched to the end or
    most of the way. started: everything begun, finished or not, which the recommendation rows
    never offer. liked: favourites and titles the user rated 7 or more, Me gusta or Me encanta.
    disliked: titles rated No me gusta, which no recommendation row offers. signals:
    [(key, weight)] for the taste profile, from the last year: recent plays weigh more, drops
    count against; ratings and favourites whenever they were given.
    """

    def __init__(self):
        self.finished, self.started, self.liked, self.signals = {}, set(), set(), []
        self.disliked = set()


def history(catalog, movies, episodes, series, in_progress, now, rated=None, favourites=()):
    """movies: films played (Client.played("Movie")); episodes: episodes played in the last
    year; series: by id, the series of those episodes and of the ones in progress, and every
    series played (Client.items, Client.played("Series")); in_progress: Client.in_progress.
    rated: {item id: rating} (kodyfin.ratings.states_of: down, up or love); favourites: the ids
    of the user's favourites (Mi lista). now: naive UTC. Items the index does not know are left
    out."""
    found = History()
    since = now - YEAR

    def note(key, item):
        user = item.get("UserData") or {}
        if user.get("IsFavorite") or (user.get("Rating") or 0) >= 7:
            found.liked.add(key)

    for item in movies:
        key = catalog.group_of.get(item.get("Id"))
        if not key:
            continue
        when = when_played(item)
        found.started.add(key)
        note(key, item)
        if key not in found.finished or (when and (not found.finished[key] or when > found.finished[key])):
            found.finished[key] = when
    for key, when in found.finished.items():
        if not when or when >= since:
            found.signals.append((key, FINISHED * recency(when, now)))

    # Episodes by title: how many played in the year, and when the last one was
    shows = {}
    for item in list(episodes) + [item for item in in_progress if item.get("Type") == "Episode"]:
        key = catalog.group_of.get(item.get("SeriesId"))
        if not key:
            continue
        count, latest = shows.get(key, (0, None))
        when = when_played(item)
        played = (item.get("UserData") or {}).get("Played")
        shows[key] = (count + (1 if played else 0), max(latest, when) if latest and when else latest or when)
    progress = {}  # key -> (played, percent)
    for item in series:
        key = catalog.group_of.get(item.get("Id"))
        if not key:
            continue
        user = item.get("UserData") or {}
        played, percent = progress.get(key, (False, 0))
        progress[key] = (played or bool(user.get("Played")), max(percent, user.get("PlayedPercentage") or 0))
        note(key, item)
        if user.get("Played") or user.get("PlayedPercentage"):
            found.started.add(key)  # an empty series counts as played too: never offered
    for key, (count, latest) in shows.items():
        found.started.add(key)
        played, percent = progress.get(key, (False, 0))
        if played or percent >= 50:
            weight = FINISHED
            found.finished[key] = latest
        elif percent >= DROPPED_BEFORE or count >= 3:
            weight = WATCHED_PART
        elif latest and now - latest > DROPPED_AFTER:
            weight = DROPPED
        else:
            weight = STARTED
        if not latest or latest >= since:
            found.signals.append((key, weight * recency(latest, now)))

    for item in in_progress:
        key = catalog.group_of.get(item.get("Id"))
        if item.get("Type") != "Movie" or not key or key in found.finished:
            continue
        found.started.add(key)
        when = when_played(item)
        percent = (item.get("UserData") or {}).get("PlayedPercentage") or 0
        left = percent < DROPPED_BEFORE and when and now - when > DROPPED_AFTER
        found.signals.append((key, (DROPPED if left else STARTED) * recency(when, now)))

    # What the user said: one rating a title, whichever copy carries it
    said = {}
    for item_id, rating in (rated or {}).items():
        key = catalog.group_of.get(item_id)
        if key and rating in RATING_WEIGHTS:
            said.setdefault(key, rating)
    for item_id in favourites or ():
        key = catalog.group_of.get(item_id)
        if key:
            found.liked.add(key)
            said.setdefault(key, "saved")
    for key, rating in said.items():
        found.signals.append((key, RATING_WEIGHTS.get(rating, SAVED)))
        if rating == "down":
            found.disliked.add(key)
            found.liked.discard(key)
        else:
            found.liked.add(key)
    return found


def add_trakt(found, catalog, ratings=(), watched=(), now=None):
    """What Trakt adds once an account is connected (the service's traktservice.rows_data): each
    rating of the last year weighs on its title's genres as the three buttons read it (Me encanta
    as a film finished, Me gusta as one watched in part, No me gusta as one dropped, 5 nothing),
    fading with its age as plays do; a title rated 6 or more is liked (Recomendado's seeds favour
    it); and every title rated or watched on Trakt is begun, so no row offers it. ratings:
    [{"kind", "tmdb", "rating", "at"}]; watched: [(kind, TMDb id)]. Titles the server lacks are
    left out."""
    from .stamps import utcnow
    from .trakt import choice_of
    now = now or utcnow()
    weights = {"love": FINISHED, "like": WATCHED_PART, "dislike": DROPPED}
    for row in ratings or ():
        key = catalog.by_tmdb.get((row.get("kind"), str(row.get("tmdb") or "")))
        rating = row.get("rating")
        if not key or not isinstance(rating, int):
            continue
        found.started.add(key)
        if rating >= 6:
            found.liked.add(key)
        when = EPOCH + datetime.timedelta(seconds=row["at"]) if row.get("at") else None
        weight = weights.get(choice_of(rating))
        if weight and (not when or now - when <= YEAR):
            found.signals.append((key, weight * recency(when, now)))
    for kind, tmdb_id in watched or ():
        key = catalog.by_tmdb.get((kind, str(tmdb_id)))
        if key:
            found.started.add(key)
    return found


def taste(catalog, signals):
    """{genre: weight} from the signals, the strongest genre 1; dropped titles push theirs down."""
    totals = {}
    for key, weight in signals:
        for name in catalog.titles[key].genres:
            totals[name] = totals.get(name, 0.0) + weight
    top = max([value for value in totals.values() if value > 0] or [0.0])
    if not top:
        return {}
    return {name: max(-1.0, value / top) for name, value in totals.items()}


def match(profile, genres):
    """How well a title's genres suit the profile: half its best genre, half their mean."""
    values = [profile.get(name, 0.0) for name in genres]
    if not values:
        return 0.0
    return 0.5 * max(values) + 0.5 * sum(values) / len(values)


def lead_genre(profile, genres):
    """The genre a title would be shown for: the one the user likes best."""
    return max(genres, key=lambda name: profile.get(name, 0.0)) if genres else ""


# ----- the rows --------------------------------------------------------------------------

class Picker(object):
    """Rows take their titles in turn, so a title appears in one row only.

    take(name, find, filtered) calls find(allow) with allow = eligible, the library filter;
    when that finds nothing, with allow = visible. filtered=False skips the filter and lets the
    banned titles in (Top 10, a ranking): banned are those rated No me gusta (History.disliked),
    which no recommendation row offers.
    """

    def __init__(self, catalog, hidden=(), skipped=(), banned=()):
        self.catalog, self.hidden, self.skipped = catalog, set(hidden), set(skipped)
        self.banned = set(banned)
        self.taken, self.rows, self.strict = set(), {}, {}

    def take(self, name, find, filtered=True):
        def allowed(found):
            return [key for key in found if not filtered or key not in self.banned]
        keys, strict = (allowed(find(eligible)), True) if filtered else ([], False)
        if not keys:
            keys, strict = allowed(find(visible)), False
        keys = [key for key in keys if key not in self.taken]
        self.rows[name], self.strict[name] = keys, strict
        self.taken.update(keys)
        return keys

    def ids(self, name):
        """The copies a row's cards show."""
        return [self.catalog.shown_copy(key, self.strict[name], self.hidden, self.skipped) for key in self.rows[name]]

    def ids_4k(self):
        """The cards, of every row, whose title has a 4K copy in a library kodyfin shows."""
        return sorted(self.catalog.shown_copy(key, self.strict[name], self.hidden, self.skipped)
                      for name, keys in self.rows.items() for key in keys if self.catalog.is4k(key, self.hidden))


def newest_in(catalog, library_id, count=LIMIT + SPARE):
    """The titles a library got last, newest first: what Novedades en pelis shows, which the
    recommendation rows leave to it."""
    newest = sorted(((copy.added or "", title.key) for title in catalog.titles.values()
                     for copy in title.copies if copy.library == library_id), reverse=True)
    keys = []
    for _, key in newest:
        if key not in keys:
            keys.append(key)
        if len(keys) >= count:
            break
    return keys


def top_ten(catalog, trending, found, taken=()):
    """Top 10: TMDb's trending titles ([(kind, TMDb id)], its order) that the server has and the
    user has not finished, ranked as TMDb ranks them, and a few to stand in for them."""
    keys = []
    for ref in trending:
        key = catalog.by_tmdb.get(ref)
        if key and key not in keys and key not in taken and key not in found.finished and catalog.titles[key].visible:
            keys.append(key)
    return keys[:TOP + TOP_SPARE]


def next_part(keys, finished):
    """The film to watch next in a saga: keys of its films in release order (None for one the
    server lacks). The first not finished after the last finished one, else one the user left
    out before it; None when the saga is done or its next film is not on the server."""
    done = [position for position, key in enumerate(keys) if key in finished]
    if not done:
        return None
    for key in keys[done[-1] + 1:] + keys[:done[-1]]:
        if key is None:
            return None  # never skip a film to offer a later one
        if key not in finished:
            return key
    return None


def sagas(catalog, found, film_collections, collection_parts, today, taken=(), allow=eligible):
    """Termina la saga: the next film of each collection the user started, the most recently
    continued first. film_collections: {TMDb id: collection id or None} for the films the user
    finished; collection_parts: {collection id: [(TMDb id, release date)] in order}.

    Returns (keys, rest): rest holds the saga's other films the user has not seen, which the
    other rows leave out, so as not to offer a saga out of order."""
    latest = {}
    for key, when in found.finished.items():
        title = catalog.titles[key]
        collection = film_collections.get(title.tmdb) if title.kind == "Movie" and title.tmdb else None
        if collection:
            moment = when or datetime.datetime.min
            latest[collection] = max(latest.get(collection, moment), moment)
    keys, rest = [], set()
    for collection in sorted(latest, key=lambda name: (latest[name], name), reverse=True):
        released = [film for film, date in collection_parts.get(collection) or () if date and date <= today.isoformat()]
        films = [catalog.by_tmdb.get(("Movie", film)) for film in released]
        chosen = next_part(films, found.finished)
        rest.update(key for key in films if key and key != chosen and key not in found.finished)
        if (chosen and chosen not in taken and chosen not in keys and chosen not in found.started
                and catalog.titles[chosen].visible and allow(catalog.titles[chosen])):
            keys.append(chosen)
    return keys[:LIMIT + SPARE], rest


def because_sources(catalog, found, day, allow=eligible, count=SOURCES):
    """The titles Porque viste may follow, today's first: the last ones finished, in turn."""
    recent = sorted(found.finished.items(), key=lambda pair: (pair[1] or datetime.datetime.min, pair[0]),
                    reverse=True)
    keys = [key for key, _ in recent if allow(catalog.titles[key]) and key not in found.disliked][:count]
    if not keys:
        return []
    start = day.toordinal() % len(keys)
    return keys[start:] + keys[:start]


def because(catalog, similar, found, taken=(), allow=eligible, skip=()):
    """Porque viste: Jellyfin's suggestions for the source (its items, in its order) that the
    user has not begun. skip: titles no row offers today (sagas' rest)."""
    keys = []
    for item in similar:
        key = catalog.group_of.get(item.get("Id"))
        if (not key or key in keys or key in taken or key in skip or key in found.started
                or (item.get("UserData") or {}).get("Played")):
            continue
        title = catalog.titles[key]
        if title.visible and allow(title) and not weak(title):
            keys.append(key)
    return keys[:LIMIT + SPARE]


def seeds(catalog, found, day, now, allow=eligible):
    """The finished titles whose TMDb recommendations make Recomendado para ti: [(key, weight)],
    from the SEED_POOL best of the last year (recent, well rated, liked), SEEDS of them a day."""
    scored = []
    for key, when in found.finished.items():
        title = catalog.titles[key]
        if not title.tmdb or not allow(title) or (when and now - when > YEAR) or key in found.disliked:
            continue
        weight = recency(when, now) + 0.5 * quality(title.rating) + (1.0 if key in found.liked else 0.0)
        scored.append((weight, key))
    scored.sort(key=lambda pair: (-pair[0], pair[1]))
    pool = scored[:SEED_POOL]
    import random  # the service's scoring only: the plugin's rows read discovery.json without it
    chosen = set(random.Random("seeds|" + day.isoformat()).sample(range(len(pool)), min(SEEDS, len(pool))))
    return [(key, weight) for position, (weight, key) in enumerate(pool) if position in chosen]


def recommended(catalog, recommendations, found, taken=(), allow=eligible, skip=()):
    """Recomendado para ti from [(seed weight, [(kind, TMDb id)] in TMDb's order)]: the titles
    recommended most, and earliest, for the best seeds. Returns (keys, every title on the
    server TMDb recommends, which De tus géneros favours)."""
    scores = {}
    for weight, found_refs in recommendations:
        for position, ref in enumerate(found_refs):
            key = catalog.by_tmdb.get(ref)
            if key:
                scores[key] = scores.get(key, 0.0) + weight * max(0.1, 1.0 - position / 20.0)
    ranked = sorted(scores, key=lambda key: (-scores[key], -(catalog.titles[key].rating or 0), key))
    keys = [key for key in ranked
            if key not in taken and key not in skip and key not in found.started
            and catalog.titles[key].visible and allow(catalog.titles[key]) and not weak(catalog.titles[key])]
    return keys[:LIMIT + SPARE], set(scores)


def unwatched(catalog, profile, found, day, boosted=(), taken=(), allow=eligible, skip=()):
    """De tus géneros, sin ver: well-rated titles never begun, by taste match, rating,
    freshness and TMDb's favour, varied by genre and turned daily."""
    return _varied(catalog, profile, _by_taste(catalog, profile, found, day, boosted, taken, allow, skip),
                   PER_GENRE, LIMIT + SPARE)


def picks(catalog, profile, found, day, boosted=(), taken=(), allow=eligible, skip=()):
    """¿No sabes qué ver? (mockup 86): the films and series that fit the user's taste best, never
    begun and well rated, scored as De tus géneros scores them (and taken before it), PICKS of them
    from as many genres as there are, today's best first. Otra goes through them in turn."""
    return _varied(catalog, profile, _by_taste(catalog, profile, found, day, boosted, taken, allow, skip),
                   PICK_PER_GENRE, PICKS)


def saga_opening(keys, found):
    """The film a saga is best begun with (keys: its films in release order, None for one the
    server lacks): the first the user has not begun, or None when every one is."""
    return next((key for key in keys if key is not None and key not in found.started), None)


def _by_taste(catalog, profile, found, day, boosted, taken, allow, skip):
    """[(score, key)], the best first: well-rated titles never begun that match the user's genres,
    by taste match, rating, freshness and TMDb's favour, with the day's own turn."""
    year = day.year
    scored = []
    for key, title in catalog.titles.items():
        rating = credible(title.rating)
        if (key in taken or key in skip or key in found.started or not title.visible or not allow(title)
                or rating is None or rating < MIN_RATING or not title.genres):
            continue
        fit = match(profile, title.genres)
        if fit < MIN_MATCH:
            continue
        fresh = _clamp(1.0 - (year - (title.year or year - 30)) / 30.0)
        score = (2.0 * fit + quality(title.rating) + 0.5 * fresh + (0.6 if key in boosted else 0.0)
                 + 0.35 * _jitter(day, key))
        scored.append((score, key))
    scored.sort(key=lambda pair: (-pair[0], pair[1]))
    return scored


def _varied(catalog, profile, scored, per_genre, count):
    """count keys of scored in its order, at most per_genre of them led by the same genre."""
    keys, led = [], {}
    for _, key in scored:
        lead = lead_genre(profile, catalog.titles[key].genres)
        if led.get(lead, 0) >= per_genre:
            continue
        led[lead] = led.get(lead, 0) + 1
        keys.append(key)
        if len(keys) >= count:
            break
    return keys


Tile = namedtuple("Tile", "name genres count choices latest")
LATEST = 3  # a tile's newest titles, which the hero names when the tile has focus


def genre_tiles(catalog, profile, day, kind="Movie"):
    """Explorar por género: a tile per genre with TILE_MINIMUM titles or more, the user's
    favourite genres first, then the largest. Each tile names the server's genres it merges,
    the titles (keys) whose backdrop it may show (well rated, a different first one each day)
    and its LATEST newest titles, newest first, for the hero's "Lo último"."""
    counts, rated, added = {}, {}, {}
    for key, title in catalog.titles.items():
        if title.kind != kind or not title.visible:
            continue
        rating = credible(title.rating) or 0
        for name in title.genres:
            counts[name] = counts.get(name, 0) + 1
            added.setdefault(name, []).append((title.added, key))
            if rating >= TILE_RATING:
                rated.setdefault(name, []).append((rating, key))
    names = [name for name, count in counts.items() if count >= TILE_MINIMUM and name not in TILE_SKIP]
    names.sort(key=lambda name: (-profile.get(name, 0.0), -counts[name], name))
    tiles = []
    import random  # the service's scoring only
    for name in names[:LIMIT]:
        best = [key for _, key in sorted(rated.get(name, []), key=lambda pair: (-pair[0], pair[1]))[:LIMIT]]
        random.Random("tile|{}|{}".format(day.isoformat(), name)).shuffle(best)
        newest = [key for _, key in sorted(added[name], key=lambda pair: (pair[0] or "", pair[1]), reverse=True)]
        tiles.append(Tile(name, sorted(catalog.raw_genres.get((kind, name), {name})), counts[name], best,
                          newest[:LATEST]))
    return tiles


def server_names(name):
    """The server's genre names a genre may go by (GENRE_ALIASES), for a tile the rows lack."""
    return [name] + [alias for canonical, aliases in GENRE_ALIASES.items() if canonical == name for alias in aliases]


def tile_art(tiles, backdrops, shown):
    """{tile name: (copy id, backdrop tag)}: each tile's first title with a backdrop that no
    tile before it took. backdrops: {copy id: tag}; shown(key): the copy a title shows."""
    art, used = {}, set()
    for tile in tiles:
        for key in tile.choices:
            copy = shown(key)
            if backdrops.get(copy) and copy not in used:
                art[tile.name] = (copy, backdrops[copy])
                used.add(copy)
                break
    return art


# ----- the cache: written by the service, read by the plugin -----------------------------

def key_mark(key):
    """A short mark of the TMDb key the rows were made with, so a new key makes them again."""
    import hashlib
    return hashlib.sha1(key.encode("utf-8")).hexdigest()[:10] if key else ""


def write(path, data):
    """Write the rows whole or not at all: the plugin may read them at any moment."""
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as cache:
        json.dump(data, cache, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)


def read(path, source=None):
    """The rows the service made, or None: none yet, unreadable, of another layout or (with
    source, serverindex.fingerprint) of another server or user."""
    try:
        with open(path, encoding="utf-8") as cache:
            data = json.load(cache)
    except (OSError, ValueError):
        return None
    if not isinstance(data, dict) or data.get("version") != VERSION:
        return None
    if source is not None and data.get("source") != source:
        return None
    return data


def in_order(items, ids):
    """The server's items in the order of ids, those it no longer has left out."""
    by_id = {item.get("Id"): item for item in items}
    return [by_id[item_id] for item_id in ids if item_id in by_id]


def still_unwatched(items, finished_only=False):
    """The cards to show of a row read back later the same day: those the user has not
    finished since (finished_only: Top 10) or, for the other rows, not even begun."""
    kept = []
    for item in items:
        user = item.get("UserData") or {}
        if user.get("Played"):
            continue
        if not finished_only and (user.get("PlaybackPositionTicks") or user.get("PlayedPercentage")):
            continue
        kept.append(item)
    return kept


def without_disliked(data, copies):
    """Today's rows (read()) once a title is rated No me gusta (copies: the ids of all its copies):
    its cards leave every row but Top 10, a ranking, and Porque viste goes for the day when it
    follows that title. Returns whether anything changed, so the caller writes the rows again."""
    copies = set(copies)
    changed = False
    for name, ids in (data.get("rows") or {}).items():
        if name == "top10":
            continue
        kept = [item_id for item_id in ids if item_id not in copies]
        if len(kept) != len(ids):
            data["rows"][name] = kept
            changed = True
    if (data.get("because") or {}).get("id") in copies and (data.get("rows") or {}).get("because"):
        data["rows"]["because"] = []
        changed = True
    return changed
