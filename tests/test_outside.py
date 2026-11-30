"""The titles of the user's services in Inicio's recommendation rows (kodyfin.outside): Jellyfin first, a
third of a row at most, only what the user's services offer and nobody watched. Invented titles only."""

import datetime

from kodyfin import discovery, dismissed, outside, providers
from test_providers import answer

NOW = 1796000000  # epoch seconds, a day of November 2026
DAY = datetime.date(2026, 11, 29)


def details(title, kind="Movie", votes=900, rating=7.4, poster="/p.jpg", adult=False, **spain):
    """TMDb's details of an invented title with where to watch it appended (spain: {kind: [(id, name, n)]})."""
    movie = kind == "Movie"
    out = {"title" if movie else "name": title, "overview": "Una historia inventada.", "vote_count": votes,
           "vote_average": rating, "poster_path": poster, "backdrop_path": "/b.jpg", "genres": [{"name": "Drama"}],
           "release_date" if movie else "first_air_date": "2024-03-01", "adult": adult,
           "watch/providers": answer(ES=spain) if spain else {"results": {}}}
    return out


ON_NETFLIX = {"flatrate": [(8, "Netflix", 0)]}
FOR_RENT = {"rent": [(10, "Amazon Video", 3)]}


class Lookups(object):
    """TMDb's details by (kind, id), each call counted."""

    def __init__(self, found):
        self.found, self.calls = found, []

    def __call__(self, kind, tmdb_id):
        self.calls.append((kind, tmdb_id))
        return self.found.get((kind, tmdb_id))


def gatherer(found, services=("netflix",), rent_buy=False, excluded=(), cache=None, budget=outside.LOOKUPS):
    lookups = Lookups(found)
    return outside.Gatherer(cache or {"titles": {}, "apps": {}, "logos": {}}, lookups, services, rent_buy, excluded,
                            {8: "/netflix.png"}, now=NOW, budget=budget), lookups


def test_jellyfin_first_and_a_third_of_a_row_at_most():
    assert outside.share(26, 8, 20) == (14, 6)  # a full row: the server's fourteen first, six of theirs after
    assert outside.share(10, 8, 20) == (10, 5)  # half as many as the server's at most: a third of the row
    assert outside.share(3, 8, 20) == (3, 1)
    assert outside.share(1, 8, 20) == (1, 0) and outside.share(0, 8, 20) == (0, 0)  # never the first places
    assert outside.share(20, 0, 20) == (20, 0)
    # Top 10, a ranking: only where the server's titles run out, three at most
    assert outside.share(10, 4, 10, ranked=True) == (10, 0)
    assert outside.share(8, 4, 10, ranked=True) == (8, 2)
    assert outside.share(6, 4, 10, ranked=True) == (6, 3)
    assert outside.share(2, 4, 10, ranked=True) == (2, 1)
    assert outside.share(0, 4, 10, ranked=True) == (0, 0)


def test_only_what_the_users_services_offer_and_nobody_put_aside():
    found = {("Movie", "900801"): details("Río de cristal", **ON_NETFLIX),
             ("Movie", "900802"): details("La otra orilla", **{"flatrate": [(2241, "Movistar Plus+", 1)]}),
             ("Movie", "900803"): details("Faro norte", **FOR_RENT),
             ("Movie", "900804"): details("Visto en Trakt", **ON_NETFLIX),
             ("Series", "900805"): details("Costa helada", kind="Series", **ON_NETFLIX)}
    gather, _ = gatherer(found, excluded={"Movie:900804"})
    taken = gather.take([("Movie", "900801"), ("Movie", "900802"), ("Movie", "900803"), ("Movie", "900804"),
                         ("Series", "900805")])
    assert [(entry["kind"], entry["tmdb"]) for entry in taken] == [("Movie", "900801"), ("Series", "900805")]
    first = taken[0]
    assert first["service"] == "netflix" and first["offer"] == "flatrate" and first["logo"] == "/netflix.png"
    assert first["title"] == "Río de cristal" and first["year"] == 2024 and first["genres"] == ["Drama"]
    # Rentals count with Mostrar alquiler y compra
    gather, _ = gatherer(found, services=("prime",), rent_buy=True)
    assert [entry["offer"] for entry in gather.take([("Movie", "900803")])] == ["rent"]
    # A title in one row only
    gather, _ = gatherer(found)
    assert gather.take([("Movie", "900801")]) and gather.take([("Movie", "900801")]) == []


def test_a_suggestion_is_a_good_one_a_ranking_aside():
    found = {("Movie", "900811"): details("Pocos votos", votes=12, **ON_NETFLIX),
             ("Movie", "900812"): details("Mal valorada", rating=4.9, **ON_NETFLIX),
             ("Movie", "900813"): details("Sin cartel", poster="", **ON_NETFLIX),
             ("Movie", "900814"): details("Para adultos", adult=True, **ON_NETFLIX)}
    refs = list(found)
    gather, _ = gatherer(found)
    assert gather.take(refs) == []
    gather, _ = gatherer(found)
    assert [entry["title"] for entry in gather.take(refs, ranked=True)] == ["Pocos votos", "Mal valorada"]


def test_tmdb_is_asked_within_the_budget_and_the_cache_spares_it():
    found = {("Movie", str(900820 + n)): details("Título {}".format(n), **ON_NETFLIX) for n in range(30)}
    gather, lookups = gatherer(found, budget=5)
    assert len(gather.take(list(found), count=20)) == 5 and len(lookups.calls) == 5
    # A row asks TRIES titles at most, so one row never spends the day's
    gather, lookups = gatherer({}, budget=100)
    gather.take([("Movie", str(900900 + n)) for n in range(40)])
    assert len(lookups.calls) == outside.TRIES
    # What was asked comes from the cache for a week: no request
    cache = {"titles": {"Movie:900820": providers.entry(providers.offers(answer(ES=ON_NETFLIX)),
                                                         providers.about(details("Título 0"), "Movie"), now=NOW)},
             "apps": {}, "logos": {}}
    gather, lookups = gatherer({}, cache=cache)
    assert [entry["title"] for entry in gather.take([("Movie", "900820")])] == ["Título 0"] and lookups.calls == []
    assert gather.learnt == {}
    gather, lookups = gatherer(found)
    gather.take([("Movie", "900821")])
    assert "Movie:900821" in gather.learnt  # for the plugin's cache


def test_de_tus_generos_asks_for_the_favourite_genres_tmdb_has_for_each_kind():
    profile = {"Terror": 1.0, "Suspense": 0.8, "Drama": 0.5, "Comedia": -0.4, "Ciencia ficción": 0.3}
    assert outside.genre_ids(profile, "Movie") == [27, 53, 18]
    # Series have no Terror nor Suspense on TMDb
    assert outside.genre_ids(profile, "Series") == [18, 10765]
    assert outside.genre_ids({}, "Movie") == []


class FakeHistory(object):
    def __init__(self, finished):
        self.finished = finished


class FakeTitle(object):
    def __init__(self, kind, tmdb):
        self.kind, self.tmdb = kind, tmdb


class FakeCatalog(object):
    def __init__(self, films):
        self.titles = {"k" + film: FakeTitle("Movie", film) for film in films}
        self.by_tmdb = {("Movie", film): "k" + film for film in films}


def test_termina_la_saga_takes_the_next_film_the_server_lacks():
    catalog = FakeCatalog(["901", "902", "911"])  # the server lacks 903 and 912
    found = FakeHistory({"k901": datetime.datetime(2026, 11, 1), "k902": datetime.datetime(2026, 11, 20),
                         "k911": datetime.datetime(2026, 10, 1)})
    collections = {"901": "A", "902": "A", "911": "B"}
    parts = {"A": [("901", "2001-01-01"), ("902", "2003-01-01"), ("903", "2005-01-01"), ("904", "2030-01-01")],
             "B": [("911", "2010-01-01"), ("912", "2012-01-01")]}
    # Saga A continued last; 904 is not out yet
    assert outside.gaps(catalog, found, collections, parts, DAY) == ["903", "912"]
    # A next film the server has is the server's row's: nothing of the services for that saga
    catalog = FakeCatalog(["901", "902", "903", "911"])
    found.finished.pop("k902")
    assert outside.gaps(catalog, found, collections, parts, DAY) == ["912"]


def test_de_tus_generos_orders_them_by_taste():
    def made(tmdb_id, genres, rating):
        return {"kind": "Movie", "tmdb": tmdb_id, "genres": genres, "rating": rating}
    entries = [made("900831", ["Comedia"], 8.5), made("900832", ["Terror"], 7.0), made("900833", ["Terror"], 8.6)]
    ordered = outside.scored(entries, {"Terror": 1.0, "Comedia": 0.1}, DAY, discovery.match, discovery.quality)
    assert [entry["tmdb"] for entry in ordered] == ["900833", "900832", "900831"]


def test_the_plugin_keeps_what_still_counts_with_no_request(tmp_path):
    entries = [{"kind": "Movie", "tmdb": "900841", "service": "netflix", "offer": "flatrate"},
               {"kind": "Movie", "tmdb": "900842", "service": "prime", "offer": "rent"},
               {"kind": "Movie", "tmdb": "900843", "service": "disney", "offer": "flatrate"},
               {"kind": "Series", "tmdb": "900844", "service": "netflix", "offer": "flatrate"}]
    path = str(tmp_path / dismissed.FILENAME)
    dismissed.add(path, "Series:900844", dismissed.SEEN, now=NOW)
    kept = outside.kept(entries, providers.parse_choices("disney:0"), ["netflix", "prime", "disney"], False,
                        dismissed.keys(path))
    # Disney+ switched off since, Prime's rental with rentals off, the series marked Ya la he visto
    assert [entry["tmdb"] for entry in kept] == ["900841"]
    assert [entry["tmdb"] for entry in outside.kept(entries, {}, ["netflix", "prime", "disney"], True, set())] == [
        "900841", "900842", "900843", "900844"]


def test_trakts_watched_titles_as_the_service_noted_them(tmp_path):
    (tmp_path / outside.TRAKT_TITLES).write_text('{"titles": [["Movie", "900851"], ["Series", "900852"], ["x", "1"]]}',
                                                encoding="utf-8")
    assert outside.trakt_titles(str(tmp_path)) == {"Movie:900851", "Series:900852"}
    assert outside.trakt_titles(str(tmp_path / "none")) == set()


def test_put_aside_keeps_the_newest_and_the_reason(tmp_path):
    path = str(tmp_path / "profile" / dismissed.FILENAME)
    dismissed.add(path, "Movie:900861", dismissed.NOT_FOR_ME, now=NOW)
    dismissed.add(path, "Series:900862", dismissed.SEEN, now=NOW + 1)
    assert dismissed.load(path) == {"Movie:900861": {"why": "no", "at": NOW},
                                    "Series:900862": {"why": "seen", "at": NOW + 1}}
    assert dismissed.keys(str(tmp_path / "missing.json")) == set()
