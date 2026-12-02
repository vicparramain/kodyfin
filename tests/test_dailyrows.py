"""The daily rows from end to end: a server and TMDb in memory, the cache file the plugin reads."""

import datetime
import json

import pytest

from kodyfin import dailyrows, discovery, following, rows, searchpool, serverindex, tmdb

NOW = datetime.datetime(2026, 11, 29, 10, 0, 0)
TODAY = datetime.date(2026, 11, 29)
DAY = datetime.timedelta(days=1)


class FakeIndex(object):
    def __init__(self):
        self.rows = []

    def add(self, item_id, library, kind="Movie", tmdb_id=None, genres=("Terror",), rating=7.2, year=2022,
            added="2025-01-01T00:00:00.0000000Z", is4k=False):
        tmdb_id = tmdb_id or item_id
        self.rows.append((item_id, library, kind, "Title " + item_id, year, tmdb_id, added, int(is4k),
                          "{}:tmdb:{}".format(kind, tmdb_id), serverindex.genre_text(genres), rating))

    def catalog(self):
        return iter(self.rows)

    def imdb_keys(self):
        return {("Movie", "tt-f01"): "Movie:tmdb:f01"}


class FakeApi(object):
    """The Jellyfin calls dailyrows makes, answered from memory, each one logged."""

    base = "fake-server"
    user_id = "user-1"

    def __init__(self, views):
        self._views = views
        self.played_items = {"Movie": [], "Series": [], "Episode": []}
        self.progress = []
        self.by_id = {}
        self.suggestions = {}
        self.newest = {}  # series id -> its newest episode
        self.liked_items = []
        self.favourite_items = []
        self.calls = []

    def newest_episode(self, series_id):
        self.calls.append("newest " + series_id)
        return self.newest.get(series_id)

    def views(self):
        self.calls.append("views")
        return self._views

    def liked(self, limit=1000):
        self.calls.append("liked")
        return self.liked_items

    def favourites(self, limit=400, fields=None):
        self.calls.append("favourites")
        return self.favourite_items

    def played(self, item_type, start=0, limit=500, since=None):
        self.calls.append("played " + item_type)
        return self.played_items[item_type][start:start + limit]

    def in_progress(self, limit=100):
        self.calls.append("in progress")
        return self.progress

    def items(self, item_ids, fields=None, image_types=None):
        self.calls.append("items " + str(image_types))
        return [self.by_id.get(item_id, {"Id": item_id}) for item_id in item_ids]

    def facts(self, item_ids, people=True):
        self.calls.append("facts")
        return [self.by_id.get(item_id, {"Id": item_id}) for item_id in item_ids]

    def similar(self, item_id, limit=12, fields=None):
        self.calls.append("similar")
        return self.suggestions.get(item_id, [])

    def library_items(self, parent_id, item_type, start=0, limit=20, sort_by=None, sort_order=None, fields=None,
                      image_types=None, total=False):
        self.calls.append("library " + item_type)
        return [], None

    def image_url(self, item_id, kind, tag, index=None, **size):
        return "img://{}/{}/{}".format(item_id, kind, tag)

    def fetch(self, address):
        self.calls.append("fetch")
        return b"not a png"


class FakeTmdb(object):
    """TMDb's answers for the daily rows; fails at its first call with fail=True."""

    def __init__(self, fail=False):
        self.fail = fail
        self.trend = []
        self.collections = {}  # film -> collection
        self.parts = {}
        self.recs = {}  # (kind, id) -> [(kind, id)]
        self.next = {}  # series -> (air date, season, episode)
        self.titles = {}  # (kind, id) -> details with watch/providers appended, for the user's services
        self.discovered = {}  # kind -> [(kind, id)]: De tus géneros on the user's services
        self.dates = {}  # film -> its release dates' answer (Próximamente)
        self.requests = 0
        self.calls = []

    def _call(self, name):
        self.requests += 1
        self.calls.append(name)
        if self.fail:
            raise tmdb.TmdbError("GET /3/trending/all/week: HTTP 401")

    def trending(self, page=1):
        self._call("trending")
        return self.trend[(page - 1) * 20:page * 20], max(1, (len(self.trend) + 19) // 20)

    def movie(self, movie_id, recommendations=False):
        self._call("movie " + movie_id)
        return self.collections.get(movie_id), self.recs.get(("Movie", movie_id), []) if recommendations else []

    def recommendations(self, kind, tmdb_id):
        self._call("recommendations")
        return self.recs.get((kind, tmdb_id), [])

    def collection(self, collection_id):
        self._call("collection " + collection_id)
        return self.parts.get(collection_id, [])

    def next_episode(self, series_id):
        self._call("next " + series_id)
        return self.next.get(series_id)

    def details(self, kind, tmdb_id):
        self._call("details {}:{}".format(kind, tmdb_id))
        return self.titles.get((kind, tmdb_id))

    def release_dates(self, movie_id):
        self._call("dates " + movie_id)
        return self.dates.get(movie_id, {"results": []})

    def discover_titles(self, kind, genre_ids, provider_ids, kinds, region="ES", min_votes=200, page=1):
        self._call("discover {} {} {} {}".format(kind, ",".join(map(str, genre_ids)), ",".join(map(str, provider_ids)),
                                                 page))
        found = self.discovered.get(kind, [])
        return found[(page - 1) * 20:page * 20], max(1, (len(found) + 19) // 20)

    def close(self):
        pass


def played(item_id, days_ago=1, kind="Movie"):
    return {"Id": item_id, "Type": kind,
            "UserData": {"Played": True, "LastPlayedDate": serverindex.stamp(NOW - days_ago * DAY)}}


@pytest.fixture
def world(fixture):
    """A server of a few libraries: what the user watched and what is left, plus TMDb's view of it."""
    views = fixture("views")
    lib = {library.name: library.id for library in rows.libraries(views)}
    index, api, trend = FakeIndex(), FakeApi(views), FakeTmdb()
    pelis, series, kids = lib["Películas"], lib["Series"], lib["Películas Infantil"]
    for n in range(1, 30):
        index.add("f{:02d}".format(n), pelis, genres=("Terror",) if n % 2 else ("Ciencia ficción",))
    # The best rated of them, in HD and in 4K
    index.add("f00", pelis, genres=("Ciencia ficción",), rating=8.4)
    index.add("f00k4", lib["Películas 4K"], tmdb_id="f00", genres=("Ciencia ficción",), rating=8.4, is4k=True)
    for n in range(10):
        index.add("k{}".format(n), kids, genres=("Animación", "Familia"), rating=7.5)
    for n in range(5):
        index.add("sh{}".format(n), series, kind="Series", genres=("Sci-Fi & Fantasy",), rating=8.0)
    index.add("cam", lib["Estrenos cine"], tmdb_id="cam", genres=("Terror",))
    index.add("saga1", pelis, tmdb_id="501")
    index.add("saga2", pelis, tmdb_id="502")
    index.add("saga3", pelis, tmdb_id="503")
    # Watched: three films (one of a saga), part of a series
    api.played_items["Movie"] = [played("f01"), played("f03", 3), played("saga1", 2)]
    api.played_items["Episode"] = [{"Id": "e{}".format(n), "Type": "Episode", "SeriesId": "sh0",
                                    "UserData": {"Played": True, "LastPlayedDate": serverindex.stamp(NOW - DAY)}}
                                   for n in range(4)]
    api.by_id["sh0"] = {"Id": "sh0", "UserData": {"PlayedPercentage": 40}}
    api.suggestions["f01"] = [{"Id": "f05"}, {"Id": "f07"}, {"Id": "k1"}, {"Id": "cam"}, {"Id": "f03"},
                              {"Id": "f09"}, {"Id": "f11"}, {"Id": "f13"}, {"Id": "f15"}, {"Id": "f17"},
                              {"Id": "f19"}]
    api.by_id.update({"f{:02d}".format(n): {"Id": "f{:02d}".format(n), "BackdropImageTags": ["bd{}".format(n)],
                                            "ImageTags": {"Logo": "logo{}".format(n)}} for n in range(30)})
    trend.trend = [("Movie", "cam"), ("Movie", "f20"), ("Series", "sh1"), ("Movie", "f01"), ("Movie", "k2"),
                   ("Movie", "unknown")]
    trend.collections = {"501": "C1"}
    trend.parts = {"C1": [("501", "2001-01-01"), ("502", "2003-01-01"), ("503", "2005-01-01")]}
    trend.recs = {("Movie", "f01"): [("Movie", "f21"), ("Movie", "503"), ("Movie", "f23")],
                  ("Movie", "f03"): [("Movie", "f23"), ("Movie", "k3")],
                  ("Movie", "501"): [("Movie", "502"), ("Movie", "f25")],
                  ("Series", "sh0"): [("Series", "sh2")]}
    return index, api, trend, lib


def make(world, tmp_path, tmdb_client="world", **extra):
    index, api, trend, _ = world
    messages = []
    summary = dailyrows.make(api, index, str(tmp_path / discovery.FILENAME), tmdb_key="k" if tmdb_client else "",
                             tmdb_cache=str(tmp_path / "tmdb.json"), logos=str(tmp_path / "logos.json"), now=NOW,
                             day=TODAY, tmdb_client=trend if tmdb_client == "world" else tmdb_client,
                             log=messages.append, **extra)
    return summary, discovery.read(str(tmp_path / discovery.FILENAME)), messages


def test_the_rows_of_the_day(world, tmp_path):
    summary, cache, messages = make(world, tmp_path)
    assert summary.complete and messages == []
    assert cache["source"] == serverindex.fingerprint(world[1]) and cache["day"] == "2026-11-29"
    found = cache["rows"]
    # Top 10 in TMDb's order: what the server shows and the user has not finished, children's titles too
    assert found["top10"] == ["f20", "sh1", "k2"]
    assert found["saga"] == ["saga2"]  # the next film; the third waits for it
    assert found["because"][:3] == ["f05", "f07", "f09"]  # no children's, hidden or watched titles
    assert cache["because"] == {"title": "Title f01", "id": "f01"}
    # Two seeds recommend f23: first. 503 comes after 502, so it is not offered out of order.
    assert found["recommended"][:2] == ["f23", "f21"]
    assert "503" not in found["recommended"] and "saga3" not in found["recommended"]
    every = [item_id for row in found.values() for item_id in row]
    assert len(every) == len(set(every))  # each title in one row
    for row in ("pick", "because", "recommended", "unwatched", "saga"):
        assert not {item_id for item_id in found[row] if item_id.startswith("k")}  # the library filter
    assert not {"cam", "f01", "f03", "saga1", "sh0"} & set(every)  # hidden, watched, begun
    assert all(len(row) <= discovery.LIMIT + discovery.SPARE for row in found.values())
    # ¿No sabes qué ver? takes the best fits, De tus géneros the next ones: the user's genres; the 4K
    # copy shows for the title it has
    assert found["pick"] and found["unwatched"] and len(found["pick"]) <= discovery.PICKS
    assert "f00k4" in found["pick"] + found["unwatched"] and "f00k4" in cache["4k"]
    tiles = {tile["name"]: tile for tile in cache["genres"]}
    # The user's favourites first: three films of Terror, part of a series of science fiction
    assert list(tiles)[:2] == ["Terror", "Ciencia ficción"]
    # 15 films and the saga's 3; the copy of Estrenos cine does not count
    assert tiles["Terror"]["backdrop"].startswith("bd") and tiles["Terror"]["count"] == 18
    assert tiles["Ciencia ficción"]["genres"] == ["Ciencia ficción"]  # for films; series have their own names
    # Its newest three, named for the hero ("Lo último: …")
    assert len(tiles["Terror"]["latest"]) == 3 and all(name.startswith("Title ") for name in tiles["Terror"]["latest"])
    assert summary.rows["top10"] == 3 and summary.genres == len(cache["genres"])


def test_the_clear_logos_of_the_new_cards_are_measured_ahead(world, tmp_path):
    make(world, tmp_path)
    measured = json.loads((tmp_path / "logos.json").read_text(encoding="utf-8"))
    assert "logo5" in measured and measured["logo5"] is None  # unreadable here: not dark
    fetched = world[1].calls.count("fetch")
    make(world, tmp_path)
    assert world[1].calls.count("fetch") == fetched  # measured once


def test_the_clear_logos_of_the_library_rows_are_measured_too(world, tmp_path):
    index, api, trend, lib = world
    newest = {lib["Películas"]: "new1", lib["Series"]: "new2", lib["Novedades Películas"]: "nov"}
    api.library_items = lambda parent_id, *args, **kwargs: ([{"Id": newest[parent_id]}] if parent_id in newest
                                                             else [], None)
    api.by_id.update({item_id: {"Id": item_id, "ImageTags": {"Logo": "logo-" + item_id}} for item_id in newest.values()})
    make(world, tmp_path)
    measured = json.loads((tmp_path / "logos.json").read_text(encoding="utf-8"))
    assert "logo-new1" in measured and "logo-new2" in measured
    # Novedades Películas has no row of its own (Novedades en pelis shows it)
    assert "logo-nov" not in measured


def test_without_a_tmdb_key_the_other_rows_are_made_all_the_same(world, tmp_path):
    summary, cache, messages = make(world, tmp_path, tmdb_client=None)
    assert messages == [] and summary.tmdb == "no key" and summary.tmdb_requests == 0
    assert cache["rows"]["top10"] == cache["rows"]["recommended"] == cache["rows"]["saga"] == []
    assert cache["rows"]["because"] and cache["rows"]["unwatched"] and cache["genres"]
    assert cache["tmdb"] == ""
    assert not (tmp_path / "tmdb.json").read_text(encoding="utf-8").strip("{}")


def test_a_failing_tmdb_leaves_its_rows_empty_for_the_day(world, tmp_path):
    failing = FakeTmdb(fail=True)
    summary, cache, messages = make(world, tmp_path, tmdb_client=failing)
    assert len(messages) == 1 and "401" in messages[0] and failing.requests == 1
    assert cache["rows"]["top10"] == [] and cache["rows"]["because"]
    assert cache["tmdb"] == discovery.key_mark("k")  # the same key: not made again before tomorrow


def test_tmdb_answers_are_kept(world, tmp_path):
    trend = world[2]
    make(world, tmp_path)
    first = list(trend.calls)
    assert "movie 501" in first and "collection C1" in first
    trend.calls = []
    make(world, tmp_path)
    assert trend.calls == ["trending"]  # films' collections, collections and recommendations kept


def test_closing_kodi_stops_the_work_and_writes_nothing(world, tmp_path):
    asked = []

    def pause():
        asked.append(1)
        return len(asked) > 3
    summary, cache, _ = make(world, tmp_path, pause=pause)
    assert not summary.complete and cache is None


def test_the_work_gives_way_between_its_steps_not_only_before_its_requests(world, tmp_path):
    """The scoring of the rows asks the server for nothing: it pauses between rows all the same, so
    a user coming back waits one step, not the whole scoring (the service's pause then holds it)."""
    index, api, trend, _ = world
    seen = []

    def pause():
        seen.append(len(api.calls) + trend.requests)  # every request of the work so far
        return False
    summary, cache, _ = make(world, tmp_path, pause=pause)
    assert summary.complete and cache
    # Pauses with no request since the one before: the steps between the requests
    between = sum(1 for before, after in zip(seen, seen[1:]) if before == after)
    assert between >= 8


def test_closing_kodi_during_the_scoring_stops_it_there(world, tmp_path):
    """Once every request of the rows went out, the scoring's own pauses still stop the work."""
    index, api, trend, _ = world
    (tmp_path / "first").mkdir()
    made = make(world, tmp_path / "first")[0]
    asked = []

    def pause():
        asked.append(len(api.calls) + trend.requests)
        # The fourth pause without a request since the one before: in the scoring
        return sum(1 for before, after in zip(asked, asked[1:]) if before == after) >= 4
    (tmp_path / "second").mkdir()
    summary, cache, _ = make(world, tmp_path / "second", pause=pause)
    assert made.complete and not summary.complete and cache is None


def test_buscar_s_pool_is_made_last_with_its_cards(world, tmp_path):
    """The titles Buscar's AI row may offer, from the rows' own catalog, each with its card (a request
    per 100, no people); the next pass keeps the cards."""
    index, api, trend, _ = world
    asked, facts = [], api.facts
    api.facts = lambda ids, people=True: asked.append((len(ids), people)) or facts(ids, people)
    path = str(tmp_path / searchpool.FILENAME)
    summary, cache, messages = make(world, tmp_path, search_path=path)
    assert cache and messages == []
    pool, why = searchpool.load(path, serverindex.fingerprint(api), rows.hidden_ids(api.views()), TODAY)
    assert why == "" and summary.search == (len(pool.keys), len(pool.keys))
    cards = [count for count, people in asked if not people]
    assert sum(cards) == len(pool.keys) and max(cards) <= searchpool.CARD_CHUNK
    # Not the hidden library's, nor what the user began; the children's are there for "para niños"
    assert "Movie:tmdb:cam" not in pool.keys and "Movie:tmdb:f01" not in pool.keys and "Movie:tmdb:k1" in pool.keys
    assert pool.card("Movie:tmdb:f02") is not None and dict(pool.imdb_keys().mapping()) == index.imdb_keys()
    assert pool.history == summary.ai["history"] and pool.profile == summary.ai["profile"]
    del asked[:]
    again, _, _ = make(world, tmp_path, search_path=path)
    assert [one for one in asked if not one[1]] == [] and again.search == summary.search


def test_closing_kodi_while_buscar_s_pool_is_made_keeps_the_last_file(world, tmp_path):
    counted = []

    def counting():
        counted.append(1)
        return False
    (tmp_path / "rows").mkdir()
    make(world, tmp_path / "rows", pause=counting)
    path = tmp_path / "search" / searchpool.FILENAME
    path.parent.mkdir()
    path.write_text("the last one", encoding="utf-8")
    asked = []

    def stopping():  # Kodi closes at the first pause after the rows' own
        asked.append(1)
        return len(asked) > len(counted)
    summary, cache, _ = make(world, tmp_path / "search", search_path=str(path), pause=stopping)
    assert summary.complete and cache and summary.search is None and len(asked) == len(counted) + 1
    assert path.read_text(encoding="utf-8") == "the last one"


def test_the_catalog_is_read_in_steps(monkeypatch):
    rows_read, paused = [], []
    for row in dailyrows._in_steps(range(5000), lambda: paused.append(len(rows_read)), step=2000):
        rows_read.append(row)
    assert len(rows_read) == 5000 and paused == [2000, 4000]


def test_the_filter_gives_way_when_it_would_leave_a_row_empty(world, tmp_path):
    index, api, trend, lib = world
    api.suggestions["f01"] = [{"Id": "k1"}, {"Id": "k4"}]  # only children's films are like it
    _, cache, _ = make(world, tmp_path)
    assert cache["rows"]["because"] == ["k1", "k4"]


def test_the_ratings_weigh_on_the_rows(world, tmp_path):
    from kodyfin import ratings
    index, api, trend, _ = world
    # No me gusta on two Terror films seen, Me encanta and Me gusta on films of science fiction:
    # the record says what kodyfin rated, and the server, asked again, has it so
    record = str(tmp_path / ratings.FILENAME)
    ratings.save(record, {"f01": {"r": "down", "t": 1, "f": 0}, "f23": {"r": "down", "t": 1, "f": 0},
                          "f20": {"r": "down", "t": 1, "f": 0}})
    for item_id in ("f01", "f23", "f20"):
        api.by_id[item_id] = dict(api.by_id.get(item_id) or {"Id": item_id}, UserData={"Likes": False})
    api.played_items["Movie"][0]["UserData"]["Likes"] = False  # f01, as the server lists it played
    api.liked_items = [{"Id": "f02", "UserData": {"Likes": True}},
                       {"Id": "f00", "UserData": {"Likes": True, "IsFavorite": True}}]
    api.favourite_items = [{"Id": "f00", "UserData": {"Likes": True, "IsFavorite": True}}]
    _, cache, _ = make(world, tmp_path, ratings_path=record)
    found = cache["rows"]
    every = [item_id for name, row in found.items() if name != "top10" for item_id in row]
    assert "f23" not in every  # recommended by two seeds, but disliked
    assert "f20" in found["top10"]  # a ranking: it still shows there
    assert cache["because"].get("title") != "Title f01"  # a film disliked leads no row
    assert [tile["name"] for tile in cache["genres"]][:2] == ["Ciencia ficción", "Terror"]
    assert {"liked", "favourites"} <= set(world[1].calls)


def test_a_rating_changed_elsewhere_is_followed(world, tmp_path):
    from kodyfin import ratings
    index, api, trend, _ = world
    record = str(tmp_path / ratings.FILENAME)
    ratings.save(record, {"f23": {"r": "down", "t": 1, "f": 0}})
    api.by_id["f23"] = {"Id": "f23", "UserData": {}}  # taken back in another app
    _, cache, _ = make(world, tmp_path, ratings_path=record)
    assert "f23" in cache["rows"]["recommended"]


def test_the_ledger_of_the_series_the_user_watches(world, tmp_path):
    index, api, trend, _ = world
    # sh0: watched a day ago, up to its season 2, and its season 3 came since; sh2: in Mi lista, never played
    for item in api.played_items["Episode"]:
        item["ParentIndexNumber"] = 2
    arrived = serverindex.stamp(NOW - DAY / 2)
    index.rows = [row[:6] + (arrived,) + row[7:] if row[0] == "sh0" else row for row in index.rows]
    api.favourite_items = [{"Id": "sh2", "UserData": {"IsFavorite": True}}]
    api.newest = {"sh0": {"Id": "e9", "DateCreated": arrived, "ParentIndexNumber": 3}}
    trend.next = {"sh0": ("2026-12-04", 3, 2), "sh2": ("2026-12-10", 1, 5)}
    path = str(tmp_path / following.FILENAME)
    summary, _, _ = make(world, tmp_path, following_path=path)
    assert summary.complete
    ledger = following.load(path, serverindex.fingerprint(api))
    assert ledger["sh0"]["season"] == 2 and ledger["sh0"]["newest"] == [arrived, 3]
    assert ledger["sh0"]["next"] == ["2026-12-04", 3, 2] and ledger["sh0"]["follow"]
    assert following.label(ledger["sh0"], arrived, NOW) == "season"  # what the card will say
    assert ledger["sh2"] == {"follow": True, "next": ["2026-12-10", 1, 5]}
    assert api.calls.count("newest sh0") == 1 and not [call for call in api.calls if call == "newest sh2"]
    # A day later TMDb is not asked again for the next episodes
    asked = len(trend.calls)
    make(world, tmp_path, following_path=path)
    assert not [call for call in trend.calls[asked:] if call.startswith("next")]


def test_a_pick_from_a_saga_not_begun_is_its_first_film(world, tmp_path):
    index, api, trend, lib = world
    pelis = lib["Películas"]
    # A saga the user never began: its second film fits best, its first is rated lower
    index.add("u1", pelis, tmdb_id="601", rating=7.0, year=2024)
    index.add("u2", pelis, tmdb_id="602", rating=8.9, year=2026)
    trend.collections.update({"601": "C2", "602": "C2"})
    trend.parts["C2"] = [("601", "2024-01-01"), ("602", "2026-01-01")]
    _, cache, _ = make(world, tmp_path)
    picks = cache["rows"]["pick"]
    assert "u1" in picks and "u2" not in picks  # the saga is offered from its start


def on_service(title, provider=8, kind="Movie", votes=800, rating=7.5):
    """TMDb's details of an invented title the server lacks, with where to watch it in Spain."""
    movie = kind == "Movie"
    return {"title" if movie else "name": title, "vote_count": votes, "vote_average": rating, "poster_path": "/x.jpg",
            "overview": "Inventada.", "genres": [{"name": "Terror"}],
            "release_date" if movie else "first_air_date": "2023-05-05",
            "watch/providers": {"results": {"ES": {"flatrate": [{"provider_id": provider, "provider_name": "Netflix",
                                                                 "display_priority": 0, "logo_path": "/n.png"}]}}}}


def test_the_users_services_fill_the_rows_after_the_servers(world, tmp_path):
    from kodyfin import dismissed, providers
    index, api, trend, _ = world
    trend.trend = trend.trend + [("Movie", "900701"), ("Movie", "900702"), ("Series", "900703")]
    # Porque viste follows f01 today: its recommendations; Recomendado's seeds' are f01's and f03's
    trend.recs[("Movie", "f01")] = trend.recs[("Movie", "f01")] + [("Movie", "900711"), ("Movie", "900712")]
    trend.recs[("Movie", "f03")] = trend.recs[("Movie", "f03")] + [("Movie", "900711"), ("Movie", "900713")]
    trend.discovered = {"Movie": [("Movie", "900721"), ("Movie", "f05")], "Series": [("Series", "900722")]}
    # f03, finished, is the first of a saga whose second film the server lacks
    trend.collections["f03"] = "C2"
    trend.parts["C2"] = [("f03", "2000-01-01"), ("900731", "2007-01-01")]
    trend.titles = {("Movie", "900701"): on_service("Tendencia en Netflix"),
                    ("Movie", "900702"): on_service("Solo en cines", provider=2241),
                    ("Series", "900703"): on_service("Vista en Trakt", kind="Series"),
                    ("Movie", "900711"): on_service("Porque la viste"), ("Movie", "900712"): on_service("Apartada"),
                    ("Movie", "900713"): on_service("Recomendada"),
                    ("Movie", "900721"): on_service("De tu género"), ("Series", "900722"): on_service("Serie", kind="Series"),
                    ("Movie", "900731"): on_service("La saga sigue")}
    put_aside = str(tmp_path / dismissed.FILENAME)
    dismissed.add(put_aside, "Movie:900712", dismissed.NOT_FOR_ME)
    watch = str(tmp_path / providers.FILENAME)
    summary, cache, messages = make(world, tmp_path, trakt={"ratings": [], "watched": [["Series", "900703"]]},
                                    outside={"services": ["netflix"], "rent_buy": False, "watch": watch,
                                             "dismissed": put_aside})
    assert messages == []
    found = {row: [entry["tmdb"] for entry in entries] for row, entries in cache["outside"].items()}
    # Movistar's is not one of theirs, Trakt's history and No me interesa stay out, the server's own never
    assert found["top10"] == ["900701"] and found["saga"] == ["900731"]
    # 900711 goes with Porque viste, which takes titles first: a title in one row only
    assert found["because"] == ["900711"] and found["recommended"] == ["900713"]
    assert sorted(found["unwatched"]) == ["900721", "900722"]  # by taste, the day's turn between equals
    assert cache["outside_services"] == ["netflix"]
    first = cache["outside"]["top10"][0]
    assert first["service"] == "netflix" and first["title"] == "Tendencia en Netflix" and first["poster"] == "/x.jpg"
    # The server's rows are as they were: the services' titles live beside them
    assert cache["rows"]["top10"] == ["f20", "sh1", "k2"]
    # What TMDb answered is in the plugin's cache, for the dialogs and tomorrow
    kept = providers.load(watch)["titles"]
    assert "Movie:900701" in kept and kept["Movie:900701"]["about"]["title"] == "Tendencia en Netflix"
    assert summary.outside["asked"] == len([call for call in trend.calls if call.startswith("details")])
    # Tomorrow's pass asks TMDb only for what it did not keep
    trend.calls = []
    make(world, tmp_path, outside={"services": ["netflix"], "watch": watch, "dismissed": put_aside})
    assert not [call for call in trend.calls if call.startswith("details Movie:9007")]


def test_without_services_or_tmdb_the_rows_stay_the_servers(world, tmp_path):
    _, cache, _ = make(world, tmp_path, outside={"services": [], "watch": str(tmp_path / "watch.json")})
    assert "outside" not in cache
    _, cache, _ = make(world, tmp_path, tmdb_client=None, outside={"services": ["netflix"]})
    assert "outside" not in cache


def test_the_themed_rows_get_the_titles_the_rows_left(world, tmp_path):
    index, api, trend, _ = world
    more = [("Movie", str(900740 + n)) for n in range(10)]
    trend.recs[("Movie", "f03")] = trend.recs[("Movie", "f03")] + more
    trend.titles = {ref: on_service("Sobrante {}".format(ref[1])) for ref in more}
    summary, cache, _ = make(world, tmp_path, outside={"services": ["netflix"], "watch": str(tmp_path / "watch.json")})
    shown = [entry["tmdb"] for entry in cache["outside"]["recommended"]]
    assert len(shown) == 8  # a row keeps eight: six to show, two to stand in
    themed = [entry for entry in summary.ai["more"] if entry.get("card")]
    # The ones Recomendado left, after the server's candidates, in no row; only what may go to Gemini beside the card
    assert [entry["id"] for entry in themed] == ["Movie:900748", "Movie:900749"]
    assert summary.ai["more"][-2:] == themed and not set(entry["card"]["tmdb"] for entry in themed) & set(shown)
    assert set(themed[0]) == {"title", "year", "kind", "genres", "key", "id", "card", "score"}
    assert summary.outside["themes"] == 2


def test_proximamente_jellyfin_first_and_the_rest_only_on_the_users_services(world, tmp_path):
    """The ledger's series and the Trakt account's watched shows the server has are Kodyfin's; the shows it
    lacks, and Mi lista's titles from elsewhere, only on one of the user's services; a film by its release
    in Spain. Nothing for what nobody can watch."""
    from kodyfin import dismissed, elsewhere, providers, upcoming
    index, api, trend, lib = world
    index.add("sx1", lib["Series"], kind="Series", tmdb_id="900810")
    trend.next = {"sh0": ("2026-12-04", 3, 2), "900805": ("2026-11-27", 2, 1)}

    def noon(day, season=1, episode=1, tmdb_id="900810"):
        moment = datetime.datetime.strptime(day, "%Y-%m-%d") + datetime.timedelta(hours=12)
        return {"tmdb": tmdb_id, "title": "x", "year": 2025, "aired": int((moment - datetime.datetime(1970, 1, 1))
                                                                         .total_seconds()),
                "season": season, "episode": episode}
    calendar = [noon("2026-11-28", 1, 3),  # aired: the next one counts
                noon("2026-12-02", 1, 4),
                noon("2026-12-01", 1, 1, "900801"),  # on Netflix
                noon("2026-12-03", 1, 1, "900802"),  # on Movistar Plus+, not theirs
                noon("2026-12-05", 2, 1, "900806"),  # watchlisted, never watched: not followed
                noon("2026-12-06", 1, 9, "900807")]  # put aside with No me interesa
    trakt = {"ratings": [], "watched": [["Series", "900810"], ["Series", "900801"], ["Series", "900802"],
                                         ["Series", "900807"]], "calendar": calendar}
    trend.titles = {("Series", "900801"): on_service("Vista en Netflix", kind="Series"),
                    ("Series", "900802"): on_service("Vista en Movistar", provider=2241, kind="Series"),
                    ("Series", "900807"): on_service("Apartada", kind="Series"),
                    ("Movie", "900803"): on_service("Estreno de Netflix", provider=2241),
                    ("Series", "900805"): on_service("Guardada", kind="Series")}
    trend.dates = {"900803": {"results": [{"iso_3166_1": "ES", "release_dates": [
                       {"release_date": "2026-12-12T00:00:00.000Z", "type": 4, "note": "Netflix"}]}]},
                   "900804": {"results": [{"iso_3166_1": "ES", "release_dates": [
                       {"release_date": "2026-12-05T00:00:00.000Z", "type": 3, "note": ""}]}]}}
    saved = str(tmp_path / elsewhere.FILENAME)
    elsewhere.save(saved, [elsewhere.made("Movie", "900803", "Estreno de Netflix", 2026, "/e.jpg", 3),
                           elsewhere.made("Movie", "900804", "Solo en cines", 2026, now=2),
                           elsewhere.made("Movie", "900809", "De hace años", 2001, now=1),
                           elsewhere.made("Series", "900805", "Guardada", 2024)])
    put_aside = str(tmp_path / dismissed.FILENAME)
    dismissed.add(put_aside, "Series:900807", dismissed.NOT_FOR_ME)
    path = str(tmp_path / upcoming.FILENAME)
    make(world, tmp_path, following_path=str(tmp_path / following.FILENAME), upcoming_path=path, trakt=trakt,
         outside={"services": ["netflix"], "rent_buy": False, "watch": str(tmp_path / providers.FILENAME),
                  "dismissed": put_aside, "elsewhere": saved})
    made = upcoming.read(path, serverindex.fingerprint(api))
    assert made["services"] == ["netflix"]
    shown = [(found.get("id") or found["tmdb"], found["date"], found.get("season"), found.get("episode"))
             for found in made["titles"]]
    # Kodyfin's first by day (the calendar's next episode of sx1, the ledger's of sh0), then the services'
    assert shown == [("sx1", "2026-12-02", 1, 4), ("sh0", "2026-12-04", 3, 2), ("900801", "2026-12-01", 1, 1),
                     ("900803", "2026-12-12", None, None)]
    sx1, film = made["titles"][0], made["titles"][3]
    assert sx1["key"] == "Series:tmdb:900810" and sx1["title"] == "Title sx1" and "service" not in sx1
    # Movistar's film, named Netflix's by its Spanish release's note: on Netflix that day, no JustWatch credit
    assert film["service"] == "netflix" and film["noted"] and film["title"] == "Estreno de Netflix"
    assert made["titles"][2]["service"] == "netflix" and made["titles"][2]["title"] == "Vista en Netflix"
    # A film out long ago is not asked for its dates; the saved series' next episode passed (none)
    assert "dates 900809" not in trend.calls and "dates 900804" in trend.calls

