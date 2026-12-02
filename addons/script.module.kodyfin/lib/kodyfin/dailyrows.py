"""The daily rows of Inicio, gathered in the service once a day (kodyfin.discovery works them out).

make() reads the server index, asks Jellyfin what the user watched and TMDb what is trending
and what goes with it, then writes the rows where the plugin reads them. Every request waits
for pause() first: the service's gap between requests, and where a closing Kodi stops the
work (no rows are written then). Without a TMDb key, or when TMDb fails, the rows that need it
stay empty and the others are made all the same. Last, the clear logos of the new cards, and
of the newest in each library row, are measured into the plugin's logo cache, so Inicio never
measures them on the TV.

Then the series the user watches (kodyfin.following, with following_path): when each was watched,
the newest episode of the few that got one since (one request each), the favourites (read for the
ratings already), and for the followed ones TMDb's next episode. The plugin labels their cards with it (Nuevo
episodio, Nueva temporada) and says when the next one comes (Próximamente). With it, Inicio's Próximamente
row (kodyfin.upcoming, with upcoming_path): those next episodes, the Trakt account's watched shows from its
calendar, and Mi lista's titles from elsewhere (a series' next episode, a film's release in Spain), the
server's series as Kodyfin's and any other title only on one of the user's services.

TMDb's answers are kept in a small file: the collection of a film for 90 days, recommendations
and a collection's films for 7, a series' next episode for 1 (the spec's cache of TMDb data).

The user's ratings (kodyfin.ratings) come from the server: what it lists as liked, the
favourites, what the user played, and the titles kodyfin's record says were rated, asked for
again, as the server cannot list dislikes; the server's answer wins.

The Summary also carries what the AI's daily pass will ask Gemini about (kodyfin.ai.daily_input:
the history sample, the candidates the rows left, today's picks), worked out from what the rows
read already, and the cards of the titles that get a reason with the history's people (a request
per 50, about 2 s in all: kodyfin.reasons): the service asks Gemini afterwards, and again within the
day should that fail.

With the user's services (outside: Mis servicios), the recommendation rows get their titles too, after
the server's (kodyfin.outside): candidates from what the rows asked TMDb already, and a request or two
more, each checked against where to watch it in Spain (TMDb's details with it appended, kept a week in the
plugin's kodyfin.providers cache, a few dozen a day at most). Never one on the server, in the Trakt
account's history or put aside from an outside card's menu (kodyfin.dismissed).

Last, with search_path, Buscar's AI row gets its pool for the day (kodyfin.searchpool: the titles it
may offer, worked out from the same catalog and AI input, with their cards), so a request in Buscar
only loads a file.

No Kodi imports: the service passes the clients, the paths and the pause.
"""

import calendar
import datetime
import json
import os
import time
from collections import namedtuple

from . import ai, discovery, following, jellyfin, present, ratings, rows, serverindex
from . import tmdb as tmdb_api

PAGE = 500  # played items per request
FACT_CHUNK = 50  # ids per request for the AI's cards: with People, the heaviest answers
CHUNK = 100  # ids per /Items?ids= request
TRENDING_PAGES = 5  # at most; two usually give the ten
SIMILAR = 40  # Porque viste asks for this many suggestions...
BECAUSE_MINIMUM = 8  # ...and tries another source when fewer are left...
BECAUSE_TRIES = 3  # ...this many times
FILMS_A_DAY = 100  # films looked up at TMDb for their collection per day, the newest plays first
FAVOURITES = 400  # favourites read for the taste profile, as Mi lista reads them (kodyfin.mylist.FETCH)
KEEP_COLLECTION = datetime.timedelta(days=90)
KEEP = datetime.timedelta(days=7)
POSTER_ROWS = ("top10", "pick", "because", "recommended", "unwatched", "saga")
# The server index's copies read between two pauses (the catalog, some 17,700 of them on the
# server, took 0.16 s of CPU on the PC in one go, the TV some ten times longer)
CATALOG_STEP = 2000

# rows: {row: cards kept}; requests: Jellyfin's and TMDb's; tmdb: "ok", "no key" or what failed;
# complete: False when Kodi closed first or the index was not ready (nothing written); ai: the AI's
# daily input (kodyfin.ai.daily_input), None when the rows were not made; search: Buscar's pool
# (prepare_search: its cards and titles), None when it was not made; outside: {row: titles of the
# user's services kept} and how many TMDb was asked about, None without services.
Summary = namedtuple("Summary", "rows genres requests tmdb_requests seconds complete tmdb ai search outside",
                     defaults=(None, None, None))


class Stopped(Exception):
    """Kodi is closing: the work stops before the next request."""


class _Calls(object):
    def __init__(self, pause):
        self.pause = pause or (lambda: False)
        self.requests = 0

    def __call__(self, call, *args):
        if self.pause():
            raise Stopped()
        self.requests += 1
        return call(*args)

    def between(self):
        """The pause between two steps that ask nothing of the server (the catalog, the scoring of
        each row), so a user coming back waits one short step for the work to give way, not the
        scoring of every row (the service's pause holds the work while Kodi is in use)."""
        if self.pause():
            raise Stopped()


def _in_steps(rows, between, step=CATALOG_STEP):
    """The rows, with a pause (between) after every step of them."""
    for number, row in enumerate(rows, 1):
        yield row
        if number % step == 0:
            between()


def _chunks(values, size=CHUNK):
    values = list(values)
    return [values[start:start + size] for start in range(0, len(values), size)]


def _all_played(ask, api, item_type, since=None):
    found, start = [], 0
    while True:
        page = ask(api.played, item_type, start, PAGE, since)
        found.extend(page)
        if len(page) < PAGE:
            return found
        start += PAGE


class TmdbCache(object):
    """TMDb's answers by name ("film/603", "recs/Movie/603", "parts/2344"): [saved, value]."""

    def __init__(self, path, now):
        self.path, self.now, self.entries = path, now, {}
        try:
            with open(path, encoding="utf-8") as stored:
                self.entries = json.load(stored)
        except (OSError, ValueError, TypeError):
            pass
        if not isinstance(self.entries, dict):
            self.entries = {}

    def _saved(self, entry):
        return serverindex.parse(entry[0]) if isinstance(entry, list) and len(entry) == 2 else None

    def get(self, name, keep):
        """(True, value) while fresh, else (False, None)."""
        entry = self.entries.get(name)
        saved = self._saved(entry)
        if saved and self.now - saved <= keep:
            return True, entry[1]
        return False, None

    def put(self, name, value):
        self.entries[name] = [serverindex.stamp(self.now), value]

    def save(self):
        """Write what is still of use: nothing is kept longer than a film's collection."""
        if not self.path:
            return
        oldest = self.now - KEEP_COLLECTION
        discovery.write(self.path, {name: entry for name, entry in self.entries.items()
                                    if (self._saved(entry) or oldest) > oldest})


class _Tmdb(object):
    """TMDb as the rows use it: cached, counted, and switched off for the day at its first error."""

    def __init__(self, client, cache, ask, log):
        self.client, self.cache, self.ask, self.log = client, cache, ask, log
        self.state = "ok" if client else "no key"

    def live(self):
        return self.state == "ok"

    def _call(self, call, *args):
        if not self.live():
            return None
        try:
            return self.ask(call, *args)
        except tmdb_api.TmdbError as error:
            self.state = str(error)
            self.log("TMDb: {}; its rows wait for tomorrow".format(error))
            return None

    def trending(self, wanted):
        """[(kind, TMDb id)] in TMDb's order, pages until wanted(found) says enough."""
        found = []
        for page in range(1, TRENDING_PAGES + 1):
            answer = self._call(self.client.trending, page)
            if answer is None:
                break
            found.extend(answer[0])
            if page >= answer[1] or wanted(found):
                break
        return found

    def collection_of(self, film):
        """The TMDb collection a film belongs to: an id, "" for none, None when unknown today."""
        fresh, value = self.cache.get("film/" + film, KEEP_COLLECTION)
        if fresh:
            return value
        answer = self._call(self.client.movie, film)
        if answer is None:
            return None
        self.cache.put("film/" + film, answer[0] or "")
        return answer[0] or ""

    def parts(self, collection):
        fresh, value = self.cache.get("parts/" + collection, KEEP)
        if fresh:
            return [tuple(part) for part in value]
        answer = self._call(self.client.collection, collection)
        if answer is None:
            return []
        self.cache.put("parts/" + collection, [list(part) for part in answer])
        return answer

    def next_episode(self, tmdb_id):
        """[air date, season, episode] of a series' next episode, or None (none known, or TMDb
        failing today)."""
        fresh, value = self.cache.get("next/" + tmdb_id, following.KEEP_NEXT)
        if fresh:
            return value or None
        answer = self._call(self.client.next_episode, tmdb_id) if self.live() else None
        if answer is None and not self.live():
            return None
        self.cache.put("next/" + tmdb_id, list(answer) if answer else "")
        return list(answer) if answer else None

    def release_dates(self, film):
        """A film's release dates in Spain ([(day, type, note)], kodyfin.upcoming.releases), or None
        (TMDb failing today)."""
        from . import upcoming
        fresh, value = self.cache.get("dates/" + film, upcoming.KEEP_RELEASES)
        if fresh:
            return [tuple(release) for release in value]
        answer = self._call(self.client.release_dates, film)
        if answer is None:
            return None
        found = upcoming.releases(answer)
        self.cache.put("dates/" + film, [list(release) for release in found])
        return found

    def recommendations(self, kind, tmdb_id):
        name = "recs/{}/{}".format(kind, tmdb_id)
        fresh, value = self.cache.get(name, KEEP)
        if fresh:
            return [tuple(ref) for ref in value]
        if kind == "Movie":  # with the film's details, which give its collection too
            answer = self._call(self.client.movie, tmdb_id, True)
            if answer is None:
                return []
            self.cache.put("film/" + tmdb_id, answer[0] or "")
            found = answer[1]
        else:
            found = self._call(self.client.recommendations, kind, tmdb_id)
            if found is None:
                return []
        self.cache.put(name, [list(ref) for ref in found])
        return found


def user_ratings(ask, api, records, played):
    """({item id: rating}, [favourite ids]) for the taste profile: what the server lists as liked,
    the favourites, and the titles of kodyfin's record (kodyfin.ratings) asked for again, with
    what the user played (played: items with their user data)."""
    liked = ask(api.liked)
    favourites = ask(api.favourites, FAVOURITES, "")
    checked = [item for chunk in _chunks(sorted(records)) for item in ask(api.items, chunk, "", "")]
    return (ratings.states_of(list(played) + liked + favourites + checked, records),
            [item["Id"] for item in favourites if item.get("Id")])


def make(api, index, path, tmdb_key="", tmdb_cache=None, logos=None, now=None, day=None, pause=None,
         tmdb_client=None, log=None, ratings_path=None, trakt=None, following_path=None, search_path=None,
         outside=None, upcoming_path=None):
    """Work the rows out and write them to path. Returns a Summary.

    api: jellyfin.Client; index: a ready serverindex.ServerIndex; tmdb_key: the user's (empty:
    no TMDb rows); tmdb_cache: the file of TMDb's answers; logos: the plugin's logos.json, where
    the clear logos of the new cards get measured ahead of Inicio; ratings_path: the plugin's
    record of what kodyfin rated (kodyfin.ratings.FILENAME). now: naive UTC; day: the local date
    that turns the rows. tmdb_client: for tests. trakt: {"ratings", "watched"} while a Trakt
    account is connected (discovery.add_trakt), read once a day by the service. following_path:
    where the ledger of the series the user watches goes (kodyfin.following), made after the rows.
    search_path: where Buscar's AI row finds its pool ready (kodyfin.searchpool), made last.
    outside: the user's services for the rows' titles of theirs (kodyfin.outside): {"services": their keys
    (kodyfin.providers.chosen), "rent_buy": Mostrar alquiler y compra, "watch": the plugin's cache of where
    to watch each title (kodyfin.providers), "dismissed": the plugin's titles put aside (kodyfin.dismissed),
    "elsewhere": Mi lista's titles from elsewhere (kodyfin.elsewhere), for Próximamente}; None or no services,
    none. upcoming_path: where Próximamente goes (kodyfin.upcoming, coming), made after the ledger, with
    trakt's "calendar" (its shows, kodyfin.upcoming.calendar_shows) too.
    """
    started = time.monotonic()
    now = now or serverindex.utcnow()
    day = day or datetime.date.today()
    log = log or (lambda message: None)
    ask = _Calls(pause)
    client = tmdb_client or (tmdb_api.Client(tmdb_key) if tmdb_key else None)
    cache = TmdbCache(tmdb_cache, now)
    tmdb = _Tmdb(client, cache, ask, log)

    outside_made = {}

    def summary(made, genres=0, complete=True, ai_input=None, search=None):
        return Summary(made, genres, ask.requests, client.requests if client else 0,
                       time.monotonic() - started, complete, tmdb.state, ai_input, search,
                       outside_made.get("counts"))

    try:
        views = ask(api.views)
        hidden, skipped = rows.hidden_ids(views), rows.discovery_skip_ids(views)
        # Read whole first, so no read of the index stays open while the work pauses
        catalog = discovery.Catalog(_in_steps(list(index.catalog()), ask.between), hidden, skipped)
        movies = _all_played(ask, api, "Movie")
        played_series = _all_played(ask, api, "Series")
        episodes = _all_played(ask, api, "Episode", serverindex.stamp(now - discovery.YEAR))
        in_progress = ask(api.in_progress)
        series_ids = sorted({item["SeriesId"] for item in episodes + in_progress
                             if item.get("Type") == "Episode" and item.get("SeriesId")})
        series = [item for chunk in _chunks(series_ids) for item in ask(api.items, chunk, "", "")]
        rated, favourites = user_ratings(ask, api, ratings.load(ratings_path) if ratings_path else {},
                                         movies + played_series)
        found = discovery.history(catalog, movies, episodes, series + played_series, in_progress, now, rated,
                                  favourites)
        if trakt:
            discovery.add_trakt(found, catalog, trakt.get("ratings"), trakt.get("watched"), now)
        profile = discovery.taste(catalog, found.signals)
        picker = discovery.Picker(catalog, hidden, skipped, found.disliked)
        ask.between()
        # What Novedades en pelis and en series show stays out of the recommendation rows
        libraries = rows.libraries(views)
        novedades = set()
        if rows.novedades_library(libraries):
            novedades.update(discovery.newest_in(catalog, rows.novedades_library(libraries).id))
        sort_by, sort_order = rows.sort_params("added", "shows")
        for library in rows.latest_shows_libraries(libraries):
            shows, _ = ask(api.library_items, library.id, rows.ITEM_TYPES["shows"], 0,
                           discovery.LIMIT + discovery.SPARE, sort_by, sort_order, "", "")
            novedades.update(catalog.group_of[item["Id"]] for item in shows if item.get("Id") in catalog.group_of)

        # Top 10 first: ranked, it keeps its titles whatever the other rows want
        trending = tmdb.trending(lambda refs: len(discovery.top_ten(catalog, refs, found)) >= discovery.TOP
                                 + discovery.TOP_SPARE) if tmdb.live() else []
        picker.take("top10", lambda allow: discovery.top_ten(catalog, trending, found), filtered=False)
        ask.between()

        # Termina la saga before the rows that would offer its films out of order
        collections, parts, rest = {}, {}, set()
        if tmdb.live():
            films = sorted((pair for pair in found.finished.items() if catalog.titles[pair[0]].kind == "Movie"
                            and catalog.titles[pair[0]].tmdb),
                           key=lambda pair: pair[1] or datetime.datetime.min, reverse=True)
            budget = FILMS_A_DAY
            for key, _ in films:
                film = catalog.titles[key].tmdb
                if not cache.get("film/" + film, KEEP_COLLECTION)[0]:
                    if budget <= 0:
                        continue
                    budget -= 1
                collections[film] = tmdb.collection_of(film)
                if not tmdb.live():
                    break
            for collection in sorted({value for value in collections.values() if value}):
                parts[collection] = tmdb.parts(collection)

        def find_saga(allow):
            keys, others = discovery.sagas(catalog, found, collections, parts, day, picker.taken, allow)
            rest.update(others)
            return keys
        picker.take("saga", find_saga)
        ask.between()

        similar, source = {}, {}

        def find_because(allow):
            best, best_source = [], None
            for key in discovery.because_sources(catalog, found, day, allow)[:BECAUSE_TRIES]:
                copy = catalog.shown_copy(key, False, hidden, skipped)
                if copy not in similar:
                    similar[copy] = ask(api.similar, copy, SIMILAR, "")
                keys = discovery.because(catalog, similar[copy], found, picker.taken, allow, rest | novedades)
                if len(keys) > len(best):
                    best, best_source = keys, key
                if len(keys) >= BECAUSE_MINIMUM:
                    break
            if best_source:
                source["key"] = best_source
            return best
        picker.take("because", find_because)
        ask.between()

        boosted, recommendations = set(), []

        def find_recommended(allow):
            asked = [(weight, tmdb.recommendations(catalog.titles[key].kind, catalog.titles[key].tmdb))
                     for key, weight in discovery.seeds(catalog, found, day, now, allow)] if tmdb.live() else []
            recommendations[:] = asked  # the titles the server lacks among them: the user's services'
            keys, every = discovery.recommended(catalog, asked, found, picker.taken, allow, rest | novedades)
            boosted.update(every)
            return keys
        picker.take("recommended", find_recommended)
        ask.between()

        # ¿No sabes qué ver? takes the best fits first, De tus géneros the next ones. A later film of
        # a saga the user has not begun is no pick: its first film stands in for it, when free.
        def find_pick(allow):
            keys = discovery.picks(catalog, profile, found, day, boosted, picker.taken, allow, rest | novedades)
            if not tmdb.live():
                return keys
            picks = []
            for key in keys:
                title = catalog.titles[key]
                collection = tmdb.collection_of(title.tmdb) if title.kind == "Movie" and title.tmdb else None
                if collection:
                    released = [film for film, date in tmdb.parts(collection) if date and date <= day.isoformat()]
                    opening = discovery.saga_opening([catalog.by_tmdb.get(("Movie", film)) for film in released],
                                                     found)
                    if opening and opening != key:
                        key = opening if (opening not in picker.taken and catalog.titles[opening].visible
                                          and allow(catalog.titles[opening])) else None
                if key and key not in picks:
                    picks.append(key)
            return picks
        picker.take("pick", find_pick)
        ask.between()
        picker.take("unwatched", lambda allow: discovery.unwatched(catalog, profile, found, day, boosted,
                                                                   picker.taken, allow, rest | novedades))
        ask.between()
        # Elegidas para ti: Gemini chooses among the best of the same scoring that the rows left, each
        # with its card from the server (kodyfin.reasons), and the history with its people for the links
        def facts(ids):
            try:
                return [item for chunk in _chunks(ids, FACT_CHUNK) for item in ask(api.facts, chunk)]
            except jellyfin.JellyfinError as error:
                log("AI cards: {}; the titles go without them".format(error))
                return []

        def held(ids):
            return {key for key, title in catalog.titles.items() if any(copy.library in ids for copy in title.copies)}
        ai_input = ai.daily_input(catalog, found, profile, day, now, boosted, picker.taken, rest | novedades, rated,
                                  (trakt or {}).get("ratings"),
                                  list(zip(picker.rows["pick"], picker.ids("pick"))) if "pick" in picker.rows else (),
                                  lambda key, strict: catalog.shown_copy(key, strict, hidden, skipped),
                                  uhd=lambda key: catalog.is4k(key, hidden), facts=facts,
                                  anime=held(rows.named_ids(views, "anime")),
                                  mini=held(rows.named_ids(views, "miniseries")))
        ask.between()

        # Explorar por género: one request for the backdrops every tile may show
        tiles = discovery.genre_tiles(catalog, profile, day)
        shown = {key: catalog.shown_copy(key, False, hidden, skipped)
                 for tile in tiles for key in tile.choices[:discovery.TILE_CHOICES]}
        backdrops = {}
        for chunk in _chunks(sorted(set(shown.values()))):
            for item in ask(api.items, chunk, "", "Backdrop"):
                tags = item.get("BackdropImageTags") or []
                if tags:
                    backdrops[item["Id"]] = tags[0]
        art = discovery.tile_art([tile._replace(choices=tile.choices[:discovery.TILE_CHOICES]) for tile in tiles],
                                 backdrops, shown.get)
        ask.between()

        # The titles of the user's services, after the server's in each row (kodyfin.outside)
        outside_rows = {}
        if outside and outside.get("services") and tmdb.live():
            outside_rows, for_themes, asked_outside = services_rows(
                ask, tmdb, catalog, found, profile, day, now, outside, trending, recommendations,
                source.get("key") if picker.rows.get("because") else None, collections, parts,
                (trakt or {}).get("watched"), log)
            outside_made["counts"] = dict({name: len(entries) for name, entries in outside_rows.items()},
                                          themes=len(for_themes), asked=asked_outside)
            # The themed rows' candidates, after the server's: their title, year, type, genres and rating
            # are all that goes to Gemini (kodyfin.ai.outside_entry)
            ai_input["more"] = list(ai_input.get("more") or []) + [ai.outside_entry(entry) for entry in for_themes]

        # tmdb: the key they were made with, so a new key (not a failing one) makes them again
        data = {
            "version": discovery.VERSION, "source": serverindex.fingerprint(api), "day": day.isoformat(),
            "made": serverindex.stamp(now), "tmdb": discovery.key_mark(tmdb_key if client else ""),
            "rows": {name: picker.ids(name) for name in POSTER_ROWS},
            "4k": picker.ids_4k(),
            "because": {},
            # latest: the tile's newest titles, which the hero names ("Lo último: …")
            "genres": [dict({"name": tile.name, "genres": tile.genres, "count": tile.count,
                             "tone": present.tone({"Id": "genre:" + tile.name}),
                             "latest": [present.clean_title(catalog.titles[key].name, catalog.titles[key].year)[0]
                                        for key in tile.latest]},
                            **({"id": art[tile.name][0], "backdrop": art[tile.name][1]} if tile.name in art else {}))
                       for tile in tiles],
        }
        if outside and outside.get("services"):
            # The services they were made for: one switched off since leaves its titles (kodyfin.outside.kept),
            # one switched on makes the rows again (the service's made_rows_wanted)
            data["outside_services"] = sorted(outside["services"])
            if outside_rows:
                data["outside"] = outside_rows
        if source.get("key") and picker.rows.get("because"):
            title = catalog.titles[source["key"]]
            data["because"] = {"title": present.clean_title(title.name, title.year)[0],
                               "id": catalog.shown_copy(source["key"], False, hidden, skipped)}
        discovery.write(path, data)
        if following_path:
            history = episodes + [item for item in in_progress if item.get("Type") == "Episode"]
            ledger = follow(ask, api, tmdb, catalog, history, favourites, following_path, now,
                            serverindex.fingerprint(api))
            if upcoming_path:
                coming(ask, tmdb, catalog, ledger, trakt, outside, hidden, upcoming_path, now, day,
                       serverindex.fingerprint(api), log)
    except Stopped:
        return summary({}, complete=False)
    finally:
        if client:
            client.close()
        cache.save()  # what TMDb answered stays, even when Kodi closed before the end
    if logos:
        try:
            ids = [item_id for name in POSTER_ROWS for item_id in data["rows"][name]]
            warm_logos(ask, api, ids + library_newest(ask, api, views, log), logos)
        except Stopped:
            pass  # the plugin measures what is left
    search = None
    if search_path:
        try:
            search = prepare_search(ask, api, index, catalog, hidden, skipped, ai_input, day, search_path, log)
        except Stopped:
            pass  # the file stays as it was; Buscar builds its pool itself until the next pass
        except Exception as error:  # neither may the rows' AI input be lost: Buscar builds its pool itself
            log("Buscar's pool: {!r}".format(error))
    return summary({name: len(keys) for name, keys in picker.rows.items()}, len(data["genres"]), ai_input=ai_input,
                   search=search)


def services_rows(ask, tmdb, catalog, found, profile, day, now, setup, trending, recommendations, because_key,
                  collections, parts, trakt_watched, log):
    """The recommendation rows' titles of the user's services (kodyfin.outside), in the order they take them
    (outside.ROWS): Termina la saga's next films, Porque viste's from TMDb's recommendations for its title,
    Recomendado's from those its seeds got (scored as the row scores the server's), De tus géneros' from TMDb's
    discover by the user's favourite genres on their services' plans (a few pages, the server having the
    most popular), ordered by taste, and last Top 10's from this week's trending titles. Each is checked
    against where to watch it (kodyfin.outside.Gatherer), within the day's budget, and what TMDb answered goes
    to the plugin's cache. Returns ({row: titles}, the themed rows' candidates of the user's services, how
    many titles TMDb was asked about): the themes' are what De tus géneros' discover, Recomendado's and Porque
    viste's recommendations left, checked as the rows' are, in no row (kodyfin.themes, ai.outside_entry)."""
    from . import dismissed, outside, providers
    services, rent_buy = set(setup["services"]), bool(setup.get("rent_buy"))
    cache = providers.load(setup["watch"]) if setup.get("watch") else {"titles": {}, "apps": {}, "logos": {}}
    excluded = {providers.key(pair[0], pair[1]) for pair in trakt_watched or () if len(pair) == 2}
    if setup.get("dismissed"):
        excluded |= dismissed.keys(setup["dismissed"])
    failed = []

    def lookup(kind, tmdb_id):
        try:
            return ask(tmdb.client.details, kind, tmdb_id)
        except tmdb_api.TmdbError as error:
            failed.append(error)
            if len(failed) >= 3:  # TMDb failing: what is left waits for tomorrow
                gather.budget = 0
                log("titles of the user's services: {}; the rest tomorrow".format(error))
            return None
    gather = outside.Gatherer(cache, lookup, services, rent_buy, excluded, providers.logos_of(cache),
                              now=calendar.timegm(now.timetuple()))

    def missing(refs):
        return [(kind, str(tmdb_id)) for kind, tmdb_id in refs if (kind, str(tmdb_id)) not in catalog.by_tmdb]

    made = {"saga": gather.take([("Movie", film) for film in outside.gaps(catalog, found, collections, parts, day)])}
    ask.between()
    because_refs = []
    if because_key and catalog.titles[because_key].tmdb:
        title = catalog.titles[because_key]
        because_refs = missing(tmdb.recommendations(title.kind, title.tmdb))
        made["because"] = gather.take(because_refs)
        ask.between()
    scores = {}
    for weight, refs in recommendations:
        for position, ref in enumerate(missing(refs)):
            scores[ref] = scores.get(ref, 0.0) + weight * max(0.1, 1.0 - position / 20.0)
    recommended_refs = sorted(scores, key=lambda ref: (-scores[ref], ref))
    made["recommended"] = gather.take(recommended_refs)
    ask.between()
    # De tus géneros: films and series of the user's favourite genres on their services' plans, by turns
    provider_ids = sorted({provider for key in services if providers.service(key)
                           for provider in providers.discover_ids(providers.service(key), rent_buy)})
    kinds = providers.KINDS if rent_buy else tuple(kind for kind in providers.KINDS if kind not in providers.STORE)
    found_kinds = []
    for kind in ("Movie", "Series"):
        genre_ids = outside.genre_ids(profile, kind)
        if not genre_ids or not provider_ids or not tmdb.live():
            continue
        # The most popular are the server's as a rule: pages until enough of those it lacks
        refs, page, pages = [], 1, 1
        try:
            while page <= min(pages, outside.DISCOVER_PAGES) and len(missing(refs)) < outside.PER_ROW + 4:
                answer, pages = ask(tmdb.client.discover_titles, kind, genre_ids, provider_ids, kinds, "ES", 200, page)
                refs += answer
                page += 1
        except tmdb_api.TmdbError as error:
            log("De tus géneros on the user's services: {}".format(error))
        found_kinds.append(missing(refs))
    interleaved = [ref for group in zip(*found_kinds) for ref in group] if len(found_kinds) > 1 else []
    for group in found_kinds:
        interleaved += [ref for ref in group if ref not in interleaved]
    taken = gather.take(interleaved, outside.PER_ROW + 4)
    made["unwatched"] = outside.scored(taken, profile, day, discovery.match, discovery.quality)[:outside.PER_ROW]
    ask.between()
    made["top10"] = gather.take(missing(trending), outside.TOP_PER_ROW, ranked=True, tries=outside.TOP_TRIES)
    ask.between()
    # The themed rows' candidates: what the rows' sources left, De tus géneros' first (on the user's
    # services by its request), in no row
    left = [ref for ref in interleaved + recommended_refs + because_refs if providers.key(*ref) not in gather.taken]
    for_themes = gather.take(left, outside.THEMES)
    if gather.learnt and setup.get("watch"):
        providers.merge(setup["watch"], gather.learnt)
    return {name: entries for name, entries in made.items() if entries}, for_themes, gather.asked


def prepare_search(ask, api, index, catalog, hidden, skipped, ai_input, day, path, log):
    """Buscar's AI row ahead (kodyfin.searchpool): the pool for the day, the cards of the last file that
    still serve and up to CARDS_A_DAY new ones (a request per 100, without people), written at the
    end. Returns (cards, titles Buscar may offer)."""
    from . import searchpool
    source = serverindex.fingerprint(api)
    previous = searchpool.cards_of(searchpool.read(path), source, ask.between)
    ask.between()
    draft = searchpool.Draft(catalog, hidden, skipped, ai_input, index.imdb_keys(), day, source, previous,
                             ask.between)
    try:
        for chunk in _chunks(draft.wanted(), searchpool.CARD_CHUNK):
            draft.add(ask(api.facts, chunk, False))
    except jellyfin.JellyfinError as error:
        log("Buscar's cards: {}; the rest at the next pass".format(error))
    draft.write(path, ask.between)
    return draft.counts()


def follow(ask, api, tmdb, catalog, history, favourites, path, now, source):
    """The ledger of the series the user watches (kodyfin.following): when each was last watched and
    its highest season, whether it is followed (Mi lista's favourites, read for the ratings already,
    or played lately), the newest episode of those that got one since (the most recently watched
    first, NEWEST_A_DAY at most), and TMDb's next episode of the followed ones (NEXT_A_DAY at most,
    kept a day). Returns how many series."""
    entries = following.build(catalog.titles, catalog.group_of, history, favourites, now)
    recent = sorted(entries, key=lambda key: entries[key].get("watched") or "", reverse=True)
    asked = 0
    for key in recent:
        title = catalog.titles[key]
        if asked >= following.NEWEST_A_DAY or not following.wants_newest(entries[key], title.added):
            continue
        asked += 1
        latest = max(title.copies, key=lambda copy: copy.added or "")
        item = ask(api.newest_episode, latest.id)
        if item and following.parse(item.get("DateCreated")):
            entries[key]["newest"] = [following.stamp(following.parse(item["DateCreated"])),
                                      item.get("ParentIndexNumber") or 0]
    if tmdb.live():
        followed = [key for key in recent if entries[key].get("follow") and catalog.titles[key].tmdb]
        for key in followed[:following.NEXT_A_DAY]:
            coming = tmdb.next_episode(catalog.titles[key].tmdb)
            if coming:
                entries[key]["next"] = coming
            if not tmdb.live():
                break
    following.write(path, {"version": following.VERSION, "source": source, "made": serverindex.stamp(now),
                           "series": following.by_copy(entries, catalog.titles)})
    return entries


def coming(ask, tmdb, catalog, ledger, trakt, setup, hidden, path, now, day, source, log, day_of=None):
    """Próximamente (kodyfin.upcoming), written to path: the next episodes of the series the household
    follows and the coming releases of Mi lista's films, each with its day and where it will be. ledger:
    the ledger's entries by title key (follow); trakt: what the service read of the Trakt account (its
    watched titles, and its calendar's shows); setup: the user's services as for the rows' titles of
    theirs (make's outside), with Mi lista's titles from elsewhere (its "elsewhere" path). A series the
    server shows is Kodyfin's; any other title needs one of the user's services. Returns how many titles."""
    from . import dismissed, elsewhere, outside, providers, upcoming
    today, until = day.isoformat(), (day + datetime.timedelta(days=upcoming.HORIZON)).isoformat()
    shows = upcoming.next_aired((trakt or {}).get("calendar"), day, day_of or upcoming.local_day)
    watched = {str(tmdb_id) for kind, tmdb_id in (trakt or {}).get("watched") or () if kind == "Series"}
    found, elsewhere_shows = {}, []

    def soon(date):
        return bool(date) and today <= date <= until

    def server_card(key, date, season, episode):
        title = catalog.titles[key]
        found[key] = upcoming.server_entry(key, catalog.shown_copy(key, False, hidden), title.name, date, season,
                                           episode)

    # The server's series followed (the ledger: TMDb's next episode; the calendar's day for the same one)
    for key, entry in ledger.items():
        nxt, title = entry.get("next"), catalog.titles.get(key)
        if not entry.get("follow") or not isinstance(nxt, list) or len(nxt) != 3 or not title or not title.visible:
            continue
        date = nxt[0]
        shown = shows.get(title.tmdb) if title.tmdb else None
        if shown and [shown["season"], shown["episode"]] == list(nxt[1:]):
            date = shown["date"]
        if soon(date):
            server_card(key, date, nxt[1], nxt[2])
    # The Trakt account's watched shows: the server's are Kodyfin's (one card a title), the others the services'
    for tmdb_id, shown in shows.items():
        if tmdb_id not in watched or not soon(shown["date"]):
            continue
        key = catalog.by_tmdb.get(("Series", tmdb_id))
        if key is None:
            elsewhere_shows.append(shown)
        elif key not in found and catalog.titles[key].visible:
            server_card(key, shown["date"], shown["season"], shown["episode"])
    services = set((setup or {}).get("services") or ())
    if services and tmdb.live():
        rent_buy = bool(setup.get("rent_buy"))
        cache = providers.load(setup["watch"]) if setup.get("watch") else {"titles": {}, "apps": {}, "logos": {}}
        put_aside = upcoming.not_for_me(dismissed.load(setup["dismissed"])) if setup.get("dismissed") else set()
        moment = calendar.timegm(now.timetuple())

        def lookup(kind, tmdb_id):
            try:
                return ask(tmdb.client.details, kind, tmdb_id)
            except tmdb_api.TmdbError as error:
                log("Próximamente: {}; the rest tomorrow".format(error))
                gather.budget = 0
                return None
        gather = outside.Gatherer(cache, lookup, services, rent_buy, logos=providers.logos_of(cache), now=moment,
                                  budget=upcoming.LOOKUPS)

        def service_card(kind, tmdb_id, date, season=None, episode=None):
            checked = gather.check(kind, tmdb_id)
            if checked:
                offer, about = checked
                found[providers.key(kind, tmdb_id)] = upcoming.service_entry(
                    outside.entry(kind, tmdb_id, about, offer, providers.logo_path(offer, gather.logos)), date, season,
                    episode)
        for shown in elsewhere_shows:
            if providers.key("Series", shown["tmdb"]) not in put_aside:
                service_card("Series", shown["tmdb"], shown["date"], shown["season"], shown["episode"])
        # Mi lista's own titles from elsewhere: what the user saved stays, put aside or not
        others = elsewhere.load(setup["elsewhere"]) if setup.get("elsewhere") else []
        asked = {"Series": 0, "Movie": 0}
        for other in others:
            kind, tmdb_id, key = other["kind"], str(other["tmdb"]), elsewhere.key_of(other)
            if key in found or (kind, tmdb_id) in catalog.by_tmdb or not tmdb.live():
                continue
            if kind == "Series":
                if asked["Series"] >= upcoming.NEXT_A_DAY:
                    continue
                asked["Series"] += 1
                nxt = tmdb.next_episode(tmdb_id)
                if nxt and soon(nxt[0]):
                    service_card(kind, tmdb_id, nxt[0], nxt[1], nxt[2])
                continue
            if other.get("year") and other["year"] < day.year - 1 or asked["Movie"] >= upcoming.RELEASES_A_DAY:
                continue  # out long ago: only a film of this year or the last may still be coming
            asked["Movie"] += 1
            dates = tmdb.release_dates(tmdb_id)
            if not dates:
                continue
            offers = providers.mine(providers.known(cache, key, now=moment) or [], services, rent_buy)
            first = providers.SERVICE_OF.get(offers[0].provider) if offers else None
            release = upcoming.film_release(dates, day, services, first.key if first else "")
            if not release or not soon(release[0]):
                continue
            offer = next((offer for offer in offers if providers.SERVICE_OF[offer.provider].key == release[1]), None)
            noted = offer is None
            if noted:  # named by its release's note alone
                service = providers.service(release[1])
                offer = providers.Offer("flatrate", service.providers[0], service.name, "")
            about = dict(other)
            about.update(((cache.get("titles") or {}).get(key) or {}).get("about") or {})
            found[key] = upcoming.service_entry(
                outside.entry(kind, tmdb_id, about, offer, providers.logo_path(offer, gather.logos)), release[0],
                noted=noted)
        if gather.learnt and setup.get("watch"):
            providers.merge(setup["watch"], gather.learnt)
    titles = upcoming.ordered(found.values())
    upcoming.write(path, {"version": upcoming.VERSION, "source": source, "made": serverindex.stamp(now),
                          "services": sorted(services), "titles": titles})
    return len(titles)


def library_newest(ask, api, views, log):
    """The newest titles of Inicio's library rows (rows.library_rows), whose clear logos the
    hero shows: measured here too, so a library row never measures twenty at once on the TV."""
    ids = []
    for library in rows.library_rows(rows.shown_libraries(views)):
        sort_by, sort_order = rows.sort_params("added", library.kind)
        try:
            items, _ = ask(api.library_items, library.id, rows.ITEM_TYPES[library.kind], 0, discovery.LIMIT,
                           sort_by, sort_order, "", "")
        except jellyfin.JellyfinError as error:
            log("{}: {}".format(library.name, error))
            continue
        ids += [item["Id"] for item in items if item.get("Id")]
    return ids


def warm_logos(ask, api, ids, path):
    """Measure the clear logos of the rows' cards into the plugin's logos.json (router.dark_logos
    keeps it: logo tag -> mean luma), so Inicio never measures them itself. Returns how many."""
    try:
        with open(path, encoding="utf-8") as stored:
            measured = json.load(stored)
    except FileNotFoundError:
        measured = {}
    except (OSError, ValueError):
        return 0  # the plugin is writing it: it measures what it still lacks itself
    todo = {}
    for chunk in _chunks(sorted(set(ids))):
        for item in ask(api.items, chunk, "", "Logo"):
            tag = (item.get("ImageTags") or {}).get("Logo")
            if tag and tag not in measured:
                todo[tag] = item["Id"]
    if not todo:
        return 0
    from . import logo
    new = {}
    for tag, item_id in todo.items():
        try:
            new[tag] = logo.luminance(ask(api.fetch, api.image_url(item_id, "Logo", tag, maxWidth=80, format="Png")))
        except jellyfin.JellyfinError:
            continue  # the plugin tries again
    try:
        with open(path, encoding="utf-8") as stored:
            measured = json.load(stored)  # what the plugin added meanwhile stays
    except (OSError, ValueError):
        measured = {}
    measured.update(new)
    discovery.write(path, measured)
    return len(new)
