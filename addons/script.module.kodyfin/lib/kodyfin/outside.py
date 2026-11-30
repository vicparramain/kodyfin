"""Titles of the user's services in Inicio's recommendation rows (spec: Discovery, Outside titles).

The user's wish of 30 November 2026: "que en las filas de contenido (excepto las propias de Jellyfin de
novedades de pelis, series, etc.) también sugiriera contenido de mis servicios SIEMPRE PRIORIZANDO
JELLYFIN, así podría ampliar mi catálogo".

- Which rows: Top 10 de la semana, Termina la saga, Porque viste, Recomendado para ti and De tus géneros.
  Novedades, the library rows, Seguir viendo, the carousel and Elegidas para ti stay the server's alone.
- Jellyfin first, always: a row shows the server's titles first, and the user's services only fill the
  places after them, a third of the row at most and never more than half as many as the server's
  (share): never its first places, never a row of theirs alone. Top 10, a ranking, takes them only where
  the server's titles run out. A title the server has, in any library, is never one of theirs.
- Only the user's services (Mis servicios, kodyfin.providers.mine): a subscription, free or with ads,
  rentals and purchases only with Mostrar alquiler y compra. A title none of them offers never shows.
- Never one the household watched as far as Kodyfin can know: the Trakt account's history (what the
  service reads of it), and what an outside card's menu put aside (kodyfin.dismissed: Ya la he visto,
  which tells Trakt, and No me interesa). What was watched on Netflix and never reached Trakt cannot be
  known: such a title may be suggested until one of the two puts it aside.
- Made once a day by the service, with the daily rows (kodyfin.dailyrows), and kept in their file: each
  row's candidates come from what the row asked TMDb already (Top 10's trending titles, Recomendado's
  recommendations) or from a request more (Porque viste: TMDb's recommendations for its title; De tus
  géneros: TMDb's discover by the user's favourite genres on their services' plans; Termina la saga: the
  next film of a saga the user began, when the server lacks it). A candidate counts once TMDb's details
  with where to watch appended say one of the user's services has it: one request, kept a week in
  kodyfin.providers' cache, LOOKUPS a day at most, TRIES a row.

Pure: no Kodi imports, no network: the caller passes what TMDb answered and asks for the rest.
"""

import datetime
import json
import os
import zlib

from . import genres as genre_names
from . import providers

# The rows that may take titles of the user's services, in the order they take them: Top 10 last, as it shows
# theirs only where the server's trending titles run out
ROWS = ("saga", "because", "recommended", "unwatched", "top10")
SHARE = 3  # a row's services take a third of it at most...
PER_ROW = 8  # ...of those a row keeps: six to show of twenty, two to stand in for those put aside
TOP_PER_ROW = 4  # Top 10: three at most to show, one to stand in
LOOKUPS = 50  # titles asked of TMDb a day (their details, with where to watch them); a week in the cache
TRIES = 12  # titles asked for one row at most, so one row never spends the day's...
TOP_TRIES = 6  # ...and fewer for Top 10: this week's trending titles are often in cinemas, on none of theirs
DISCOVER_PAGES = 5  # De tus géneros: pages of TMDb's discover a kind at most, the server having the first
THEMES = 12  # the themed rows' candidates of the user's services, from what the rows left (kodyfin.themes)
# A suggestion of the user's services, a ranking aside: rated this well by this many votes on TMDb
MIN_RATING, MIN_VOTES = 6.0, 50
GENRES_ASKED = 3  # De tus géneros asks TMDb for the user's favourite three genres

# TMDb's genre ids, by the name kodyfin gives a genre (kodyfin.genres): films and series have their own
# lists, and TMDb's series have no Romance, Terror, Suspense, History nor Music
TMDB_GENRES = {
    "Movie": {"Acción": 28, "Aventura": 12, "Animación": 16, "Comedia": 35, "Crimen": 80, "Documental": 99,
              "Drama": 18, "Familia": 10751, "Fantasía": 14, "Historia": 36, "Terror": 27, "Música": 10402,
              "Misterio": 9648, "Romance": 10749, "Ciencia ficción": 878, "Suspense": 53, "Bélica": 10752,
              "Western": 37},
    "Series": {"Acción": 10759, "Aventura": 10759, "Animación": 16, "Comedia": 35, "Crimen": 80, "Documental": 99,
               "Drama": 18, "Familia": 10751, "Fantasía": 10765, "Ciencia ficción": 10765, "Misterio": 9648,
               "Bélica": 10768, "Western": 37, "Reality": 10764, "Telenovela": 10766},
}

# What a row keeps of a title, for its card and Inicio's hero (TMDb's details in Spanish, providers.about)
CARD_FIELDS = ("title", "year", "end", "runtime", "genres", "rating", "votes", "overview", "poster", "backdrop")
# In service.kodyfin's trakt folder: the films and series the Trakt account has watched, by TMDb id, as the
# service last read them (traktservice), small for the pages to read
TRAKT_TITLES = "titles.json"


def share(server, outside, limit, ranked=False):
    """How many of a row's titles show: (the server's, the user's services'). The server's first, always:
    the services' fill the places after them, a third of the row at most and half as many as the server's
    at most, so never its first places nor a row of theirs alone. A ranking (Top 10) takes them only where
    the server's run out."""
    if ranked:
        shown = min(server, limit)
        return shown, max(0, min(outside, limit - shown, limit // SHARE, shown // 2))
    most = max(0, min(outside, limit // SHARE, server // 2))
    return min(server, limit - most), most


def genre_ids(profile, kind, count=GENRES_ASKED):
    """TMDb's ids of the user's favourite genres (profile: kodyfin.discovery.taste), for films (kind
    "Movie") or series: the count best liked that TMDb has for the kind, each id once."""
    table = TMDB_GENRES["Movie" if kind == "Movie" else "Series"]
    found = []
    for name in sorted((name for name, weight in (profile or {}).items() if weight > 0),
                       key=lambda name: (-profile[name], name)):
        number = table.get(name)
        if number and number not in found:
            found.append(number)
        if len(found) >= count:
            break
    return found


def usable(about, ranked=False):
    """A title worth a card: its name and poster and, but in a ranking, rated MIN_RATING or more by
    MIN_VOTES votes at least, as a suggestion of something the server lacks should be a good one."""
    about = about or {}
    if not about.get("title") or not about.get("poster"):
        return False
    return ranked or ((about.get("votes") or 0) >= MIN_VOTES and (about.get("rating") or 0) >= MIN_RATING)


def entry(kind, tmdb_id, about, offer, logo=""):
    """A title of the user's services as a row keeps it: its type and TMDb id, the service that offers it
    and how (offer: kodyfin.providers.Offer), that service's logo (TMDb's path) and what its card and
    Inicio's hero show (CARD_FIELDS)."""
    service = providers.SERVICE_OF.get(offer.provider)
    out = {"kind": kind, "tmdb": str(tmdb_id), "service": service.key if service else "", "offer": offer.kind,
           "logo": logo or offer.logo or ""}
    out.update({name: about[name] for name in CARD_FIELDS if about.get(name)})
    return out


def key_of(found):
    """'Movie:603': a kept title's key, as the dismissed list and the cache name it."""
    return providers.key(found.get("kind"), found.get("tmdb"))


def jitter(day, key):
    """0 to 1, the same all day for a title, another tomorrow (as kodyfin.discovery turns its rows)."""
    return zlib.crc32("{}|{}".format(day.isoformat(), key).encode("utf-8")) / 4294967295.0


def gaps(catalog, found, film_collections, collection_parts, today):
    """Termina la saga's films the server lacks: for each collection the user began (as kodyfin.discovery's
    sagas reads it), its next film when the server does not have it, a TMDb id, the most recently
    continued saga first. The next film is the first not finished after the last one finished, as
    discovery.next_part takes it: a saga whose next film the server has is the server's row's."""
    latest = {}
    for key, when in found.finished.items():
        title = catalog.titles[key]
        collection = film_collections.get(title.tmdb) if title.kind == "Movie" and title.tmdb else None
        if collection:
            moment = when or datetime.datetime.min
            latest[collection] = max(latest.get(collection, moment), moment)
    out = []
    for collection in sorted(latest, key=lambda name: (latest[name], name), reverse=True):
        released = [film for film, date in collection_parts.get(collection) or () if date and date <= today.isoformat()]
        keys = [catalog.by_tmdb.get(("Movie", film)) for film in released]
        done = [position for position, key in enumerate(keys) if key in found.finished]
        if not done:
            continue
        for position in list(range(done[-1] + 1, len(keys))) + list(range(done[-1])):
            if keys[position] is None:
                if released[position] not in out:
                    out.append(released[position])
                break
            if keys[position] not in found.finished:
                break
    return out


class Gatherer(object):
    """The day's titles of the user's services, row after row: each title checked once and in one row at
    most, TMDb asked LOOKUPS times at most (what is left waits for tomorrow; what was asked stays a week).

    cache: kodyfin.providers' (load); lookup(kind, tmdb_id): TMDb's details in Spanish with where to watch
    appended, or None (TMDb failing); services and rent_buy: the user's (Mis servicios); excluded: the title
    keys never suggested (the Trakt account's history, those put aside); logos: TMDb's logos of the
    providers (providers.logos_of). learnt holds what was asked, for the cache."""

    def __init__(self, cache, lookup, services, rent_buy=False, excluded=(), logos=None, now=None, budget=LOOKUPS):
        self.cache, self.lookup, self.services, self.rent_buy = cache, lookup, set(services or ()), bool(rent_buy)
        self.excluded, self.logos, self.now, self.budget = set(excluded), logos or {}, now, budget
        self.taken, self.learnt, self.asked = set(), {}, 0

    def check(self, kind, tmdb_id):
        """(offer, what its card shows) of a title one of the user's services offers, or None: from the
        cache while a week old at most, else asked of TMDb, within the day's budget."""
        key = providers.key(kind, tmdb_id)
        cached = (self.cache.get("titles") or {}).get(key) or {}
        offers = providers.known(self.cache, key, now=self.now)
        about = cached.get("about") if offers is not None else None
        if offers is None or about is None:
            if self.asked >= self.budget:
                return None
            self.asked += 1
            details = self.lookup(kind, tmdb_id)
            if not details:
                return None
            offers = providers.offers(details.get("watch/providers"))
            # An adult title never shows: kept with nothing to show, so it is not asked again this week
            about = {} if details.get("adult") else providers.about(details, kind)
            self.learnt[key] = providers.entry(offers, about, now=self.now)
            self.cache.setdefault("titles", {})[key] = self.learnt[key]
        mine = providers.mine(offers, self.services, self.rent_buy)
        return (mine[0], about) if mine and about else None

    def take(self, refs, count=PER_ROW, ranked=False, tries=TRIES):
        """Up to count titles for a row from its candidates [(kind, TMDb id)], in their order: those of the
        user's services worth a card, not excluded nor taken by a row before. tries: titles asked of TMDb
        for this row at most."""
        out, asked_before = [], self.asked
        for kind, tmdb_id in refs:
            if len(out) >= count or self.asked - asked_before >= tries:
                break
            key = providers.key(kind, tmdb_id)
            if key in self.taken or key in self.excluded:
                continue
            found = self.check(kind, tmdb_id)
            if not found or not usable(found[1], ranked):
                continue
            self.taken.add(key)
            offer, about = found
            about = dict(about, genres=genre_names.distinct(about.get("genres")))
            out.append(entry(kind, tmdb_id, about, offer, providers.logo_path(offer, self.logos)))
        return out


def scored(entries, profile, day, match, quality):
    """De tus géneros' titles of the user's services, best first: by the user's taste as the server's are
    (match, quality: kodyfin.discovery's), with the day's own turn."""
    def score(found):
        return (2.0 * match(profile, found.get("genres") or []) + quality(found.get("rating"))
                + 0.35 * jitter(day, key_of(found)))
    return sorted(entries, key=lambda found: (-score(found), key_of(found)))


def kept(entries, choices, services_then, rent_buy, put_aside):
    """A row's titles of the user's services as the plugin lists them, with no request: those whose
    service is still one of theirs (choices: Mis servicios' switches, kodyfin.providers.parse_choices; a
    service the service counted that day stays unless switched off since), offered as they still count
    (rentals and purchases only with rent_buy), and not put aside since (put_aside: title keys)."""
    chosen = {key for key in services_then if choices.get(key, True)} | {key for key, on in choices.items() if on}
    return [found for found in entries
            if found.get("service") in chosen and (rent_buy or found.get("offer") not in providers.STORE)
            and key_of(found) not in put_aside]


def trakt_titles(folder):
    """The keys of the films and series the Trakt account has watched ('Movie:603', 'Series:1396'), as the
    service noted them last; none without an account, or before its first look."""
    try:
        with open(os.path.join(folder, TRAKT_TITLES), encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return set()
    found = data.get("titles") if isinstance(data, dict) else None
    return {providers.key(pair[0], pair[1]) for pair in found or ()
            if isinstance(pair, list) and len(pair) == 2 and pair[0] in ("Movie", "Series")}
