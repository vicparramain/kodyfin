"""The daily rows of Inicio: taste profile, scoring, selection, variety and rotation (kodyfin.discovery)."""

import datetime

import pytest

from kodyfin import discovery, serverindex
from kodyfin.discovery import Catalog, History

NOW = datetime.datetime(2026, 11, 29, 10, 0, 0)
TODAY = datetime.date(2026, 11, 29)
DAY = datetime.timedelta(days=1)
HIDDEN = {"estrenos"}
SKIPPED = {"infantil"}


def copy(item_id, library="pelis", kind="Movie", tmdb=None, genres=("Drama",), rating=7.0, year=2020,
         added="2025-01-01T00:00:00.0000000Z", is4k=False, key=None, name=None):
    """A row of ServerIndex.catalog(): one copy of a title."""
    tmdb = tmdb or item_id
    return (item_id, library, kind, name or "Title " + item_id, year, tmdb, added, int(is4k),
            key or "{}:tmdb:{}".format(kind, tmdb), serverindex.genre_text(genres), rating)


def catalog(*rows):
    return Catalog(rows, HIDDEN, SKIPPED)


def played(item_id, when=NOW, kind="Movie", **user):
    data = {"Played": True, "LastPlayedDate": serverindex.stamp(when)}
    data.update(user)
    return {"Id": item_id, "Type": kind, "UserData": data}


def episode(item_id, series, when=NOW, played_it=True):
    return {"Id": item_id, "Type": "Episode", "SeriesId": series,
            "UserData": {"Played": played_it, "LastPlayedDate": serverindex.stamp(when)}}


def finished(*keys, when=NOW):
    found = History()
    for key in keys:
        found.finished[key] = when
        found.started.add(key)
    return found


# ----- genres ---------------------------------------------------------------------------

@pytest.mark.parametrize("raw, name", [
    ("Acción", "Acción"), ("Action & Adventure", "Acción"), ("Acción y aventura", "Acción"),
    ("accion", "Acción"), ("Sci-Fi & Fantasy", "Ciencia ficción"), ("War & Politics", "Bélica"),
    ("Thriller", "Suspense"), ("Kids", "Familia"), ("Telerrealidad", "Reality"), ("Soap", "Telenovela"),
    ("Western", "Western"),
])
def test_near_duplicate_genres_merge(raw, name):
    assert discovery.genre(raw) == name


def test_a_title_lists_each_merged_genre_once():
    found = catalog(copy("a", genres=("Acción", "Action & Adventure", "Drama")))
    assert found.titles["Movie:tmdb:a"].genres == ["Acción", "Drama"]


# ----- the catalog ------------------------------------------------------------------------

def test_copies_in_several_libraries_are_one_title():
    found = catalog(copy("hd", tmdb="1", genres=("Action",), rating=6.8),
                    copy("uhd", library="k4", tmdb="1", genres=("Acción", "Aventura"), rating=7.1, is4k=True,
                         added="2025-06-01T00:00:00.0000000Z"),
                    copy("kid", library="infantil", tmdb="2"),
                    copy("cam", library="estrenos", tmdb="3"))
    film = found.titles["Movie:tmdb:1"]
    assert film.genres == ["Acción", "Aventura"] and film.rating == 7.1
    assert film.added == "2025-06-01T00:00:00.0000000Z" and film.visible and film.eligible
    assert found.group_of["hd"] == found.group_of["uhd"] == film.key
    assert found.by_tmdb[("Movie", "1")] == film.key
    assert found.raw_genres[("Movie", "Acción")] == {"Action", "Acción"}
    kid, cam = found.titles["Movie:tmdb:2"], found.titles["Movie:tmdb:3"]
    assert kid.visible and not kid.eligible
    assert not cam.visible and not cam.eligible


def test_a_card_shows_the_best_copy_of_the_libraries_its_row_takes():
    found = catalog(copy("kid4k", library="infantil", tmdb="1", is4k=True), copy("hd", tmdb="1"),
                    copy("cam", library="estrenos", tmdb="1", is4k=True))
    key = "Movie:tmdb:1"
    assert found.shown_copy(key, True, HIDDEN, SKIPPED) == "hd"
    assert found.shown_copy(key, False, HIDDEN, SKIPPED) == "kid4k"
    assert found.is4k(key, HIDDEN)
    assert not catalog(copy("hd", tmdb="1"), copy("cam", library="estrenos", tmdb="1", is4k=True)).is4k(key, HIDDEN)


# ----- what the user watched --------------------------------------------------------------

def test_history_by_title():
    found = catalog(copy("film"), copy("film2", library="k4", tmdb="film"), copy("left", tmdb="left"),
                    copy("going", tmdb="going"),
                    copy("done", kind="Series", tmdb="done"), copy("half", kind="Series", tmdb="half"),
                    copy("tried", kind="Series", tmdb="tried"), copy("fresh", kind="Series", tmdb="fresh"),
                    copy("empty", kind="Series", tmdb="empty"))
    week, month = NOW - 7 * DAY, NOW - 30 * DAY
    movies = [played("film", NOW - DAY), played("film2", NOW - 3 * DAY)]
    episodes = ([episode("d{}".format(n), "done", week) for n in range(10)]
                + [episode("h{}".format(n), "half", week) for n in range(3)]
                + [episode("t1", "tried", month), episode("f1", "fresh", NOW - DAY)])
    series = [{"Id": "done", "UserData": {"Played": True, "PlayedPercentage": 100}},
              {"Id": "half", "UserData": {"PlayedPercentage": 30}},
              {"Id": "tried", "UserData": {"PlayedPercentage": 10}},
              {"Id": "fresh", "UserData": {"PlayedPercentage": 10}},
              {"Id": "empty", "UserData": {"Played": True}}]  # a series with no episodes counts as played
    in_progress = [{"Id": "left", "Type": "Movie", "UserData": {"PlayedPercentage": 8, "LastPlayedDate":
                                                                serverindex.stamp(month)}},
                   {"Id": "going", "Type": "Movie", "UserData": {"PlayedPercentage": 8, "LastPlayedDate":
                                                                 serverindex.stamp(NOW - DAY)}}]
    seen = discovery.history(found, movies, episodes, series, in_progress, NOW)
    key = found.group_of.get
    assert seen.finished == {key("film"): NOW - DAY, key("done"): week}  # two copies, one title, its latest play
    assert seen.started == {key(name) for name in ("film", "left", "going", "done", "half", "tried", "fresh",
                                                   "empty")}
    weights = dict(seen.signals)
    assert weights[key("film")] == pytest.approx(discovery.recency(NOW - DAY, NOW))
    assert weights[key("done")] == pytest.approx(discovery.recency(week, NOW))
    assert weights[key("half")] == pytest.approx(discovery.WATCHED_PART * discovery.recency(week, NOW))
    assert weights[key("tried")] < 0 and weights[key("left")] < 0  # dropped before 20 %, a while ago
    assert weights[key("fresh")] > 0 and weights[key("going")] > 0  # just begun: a light plus
    assert key("empty") not in weights


def test_favourites_and_good_ratings_are_liked():
    found = catalog(copy("a", tmdb="a"), copy("b", tmdb="b"), copy("c", tmdb="c"))
    seen = discovery.history(found, [played("a", IsFavorite=True), played("b", Rating=8), played("c", Rating=5)],
                             [], [], [], NOW)
    assert seen.liked == {"Movie:tmdb:a", "Movie:tmdb:b"}


def test_ratings_weigh_on_the_taste_and_a_dislike_is_never_offered():
    found = catalog(copy("a", genres=("Terror",)), copy("a4k", tmdb="a", library="k4", genres=("Terror",)),
                    copy("b", tmdb="b", genres=("Comedia",)), copy("c", tmdb="c", genres=("Drama",)),
                    copy("d", tmdb="d", genres=("Western",)))
    # Me encanta on a copy, No me gusta, a favourite without a rating; none of them played
    seen = discovery.history(found, [], [], [], [], NOW, rated={"a4k": "love", "b": "down", "x": "up"},
                             favourites=["c", "b"])
    assert seen.liked == {"Movie:tmdb:a", "Movie:tmdb:c"}
    assert seen.disliked == {"Movie:tmdb:b"}  # its rating counts, not its favourite
    assert sorted(seen.signals) == [("Movie:tmdb:a", discovery.LOVED), ("Movie:tmdb:b", discovery.DISLIKED),
                                    ("Movie:tmdb:c", discovery.SAVED)]
    profile = discovery.taste(found, seen.signals)
    assert profile["Terror"] == 1.0 and profile["Comedia"] < 0 < profile["Drama"]
    picker = discovery.Picker(found, HIDDEN, SKIPPED, seen.disliked)
    everything = lambda allow: [key for key, title in found.titles.items() if allow(title)]
    assert "Movie:tmdb:b" not in picker.take("recommended", everything)
    assert picker.take("top10", lambda allow: ["Movie:tmdb:b"], filtered=False) == ["Movie:tmdb:b"]


def test_a_disliked_title_leads_no_row():
    found = catalog(copy("a", tmdb="a"), copy("b", tmdb="b"))
    seen = finished("Movie:tmdb:a", "Movie:tmdb:b")
    seen.disliked.add("Movie:tmdb:b")
    assert discovery.because_sources(found, seen, TODAY) == ["Movie:tmdb:a"]
    assert [key for key, _ in discovery.seeds(found, seen, TODAY, NOW)] == ["Movie:tmdb:a"]


def test_recent_plays_count_more_and_old_ones_still_a_little():
    assert discovery.recency(NOW, NOW) == 1.0
    assert discovery.recency(NOW - 120 * DAY, NOW) == pytest.approx(0.5)
    assert discovery.recency(NOW - 3 * 365 * DAY, NOW) == discovery.OLDEST
    assert discovery.recency(None, NOW) == discovery.OLDEST


def test_plays_over_a_year_old_leave_the_profile_alone():
    found = catalog(copy("old", genres=("Terror",)), copy("new", tmdb="new", genres=("Comedia",)))
    seen = discovery.history(found, [played("old", NOW - 400 * DAY), played("new", NOW - DAY)], [], [], [], NOW)
    assert "Movie:tmdb:old" in seen.finished and [key for key, _ in seen.signals] == ["Movie:tmdb:new"]


def test_the_taste_profile_weighs_genres_and_dropped_titles_push_theirs_down():
    found = catalog(copy("a", genres=("Terror", "Misterio")), copy("b", tmdb="b", genres=("Terror",)),
                    copy("c", tmdb="c", genres=("Comedia",)), copy("d", tmdb="d", genres=("Comedia", "Drama")))
    profile = discovery.taste(found, [("Movie:tmdb:a", 1.0), ("Movie:tmdb:b", 0.5), ("Movie:tmdb:c", 0.6),
                                      ("Movie:tmdb:d", -0.7)])
    assert profile["Terror"] == 1.0
    assert profile["Misterio"] == pytest.approx(1.0 / 1.5)
    assert profile["Comedia"] == pytest.approx(-0.1 / 1.5)
    assert profile["Drama"] < 0
    assert discovery.taste(found, []) == {}
    assert discovery.match(profile, ["Terror", "Comedia"]) == pytest.approx(0.5 + 0.5 * (1.0 - 0.1 / 1.5) / 2)
    assert discovery.match(profile, []) == 0.0


def test_the_recorded_history_makes_sense(fixture):
    """Real shapes, sanitised: the films and episodes the user played, the series and what is in progress."""
    movies, episodes = fixture("played_movies"), fixture("played_episodes")
    series_items, in_progress = fixture("played_series"), fixture("in_progress")
    rows = ([copy(item["Id"]) for item in movies + [i for i in in_progress if i["Type"] == "Movie"]]
            + [copy(series_id, kind="Series") for series_id in {item["SeriesId"] for item in episodes + in_progress
                                                                 if item.get("SeriesId")}]
            + [copy(item["Id"], kind="Series") for item in series_items])
    found = catalog(*rows)
    newest = max(discovery.when_played(item) for item in movies + episodes)
    seen = discovery.history(found, movies, episodes, series_items, in_progress, newest + DAY)
    assert {found.group_of[item["Id"]] for item in movies} <= set(seen.finished)
    assert {found.group_of[item["SeriesId"]] for item in episodes} <= seen.started
    assert all(found.group_of[item["Id"]] not in seen.finished for item in in_progress
               if item["Type"] == "Movie" and not item["UserData"].get("Played"))
    assert seen.signals and all(-1 <= weight <= 1 for _, weight in seen.signals)


# ----- the rows ----------------------------------------------------------------------------

def test_top_ten_keeps_tmdb_order_and_only_what_the_server_shows():
    found = catalog(copy("a", tmdb="1"), copy("b", kind="Series", tmdb="1"), copy("cam", library="estrenos", tmdb="2"),
                    copy("seen", tmdb="3"), copy("going", tmdb="4"), copy("kid", library="infantil", tmdb="5"))
    seen = finished("Movie:tmdb:3")
    seen.started.add("Movie:tmdb:4")  # in progress: still in the Top 10
    trending = [("Series", "1"), ("Movie", "9"), ("Movie", "2"), ("Movie", "1"), ("Movie", "3"), ("Movie", "4"),
                ("Movie", "5"), ("Series", "1")]
    assert discovery.top_ten(found, trending, seen) == ["Series:tmdb:1", "Movie:tmdb:1", "Movie:tmdb:4",
                                                        "Movie:tmdb:5"]
    many = catalog(*[copy("m{}".format(n), tmdb=str(n)) for n in range(30)])
    ranked = discovery.top_ten(many, [("Movie", str(n)) for n in range(30)], History())
    assert len(ranked) == discovery.TOP + discovery.TOP_SPARE and ranked[0] == "Movie:tmdb:0"


@pytest.mark.parametrize("parts, done, expected", [
    (["1", "2", "3"], {"1"}, "2"),
    (["1", "2", "3"], {"1", "2"}, "3"),
    (["1", "2", "3"], {"1", "2", "3"}, None),  # done
    (["1", "2", "3"], {"3"}, "1"),  # began at the end: the first one
    (["1", "2", "3"], {"1", "3"}, "2"),  # one left out
    (["1", None, "3"], {"1"}, None),  # the next one is not on the server: never skip it
    (["1", "2"], set(), None),  # not started
])
def test_the_next_film_of_a_saga(parts, done, expected):
    assert discovery.next_part(parts, done) == expected


def test_sagas_the_most_recently_continued_first():
    found = catalog(*[copy(name) for name in ("a1", "a2", "a3", "b1", "b2", "c1", "c2", "kid1", "kid2")],
                    copy("kidpart", library="infantil", tmdb="kid2"))
    rows = discovery.Catalog([row for row in found_rows(found) if row[0] != "kid2"], HIDDEN, SKIPPED)
    seen = History()
    for key, when in (("a1", NOW - 5 * DAY), ("b1", NOW - DAY), ("c1", NOW - 2 * DAY), ("c2", NOW - 2 * DAY),
                      ("kid1", NOW)):
        seen.finished["Movie:tmdb:" + key] = when
        seen.started.add("Movie:tmdb:" + key)
    collections = {"a1": "A", "b1": "B", "c1": "C", "c2": "C", "kid1": "K"}
    parts = {"A": [("a1", "2001-01-01"), ("a2", "2002-01-01"), ("a3", "2003-01-01"), ("a4", "2099-01-01")],
             "B": [("b1", "2001-01-01"), ("b2", "")],  # the second one not out yet
             "C": [("c1", "2001-01-01"), ("c2", "2002-01-01")],  # done
             "K": [("kid1", "2001-01-01"), ("kid2", "2002-01-01")]}
    keys, rest = discovery.sagas(rows, seen, collections, parts, TODAY)
    assert keys == ["Movie:tmdb:a2"]  # K's next film is a children's one, B has none out, C is done
    assert rest == {"Movie:tmdb:a3"}  # A's later film waits; a4 is not out
    keys, _ = discovery.sagas(rows, seen, collections, parts, TODAY, allow=discovery.visible)
    assert keys == ["Movie:tmdb:kid2", "Movie:tmdb:a2"]


def found_rows(found):
    """The catalog rows of a Catalog built by catalog(), back again."""
    for title in found.titles.values():
        for member in title.copies:
            yield (member.id, member.library, title.kind, title.name, title.year, title.tmdb, member.added,
                   int(member.is4k), title.key, serverindex.genre_text(title.genres), title.rating)


def test_porque_viste_turns_through_the_last_titles_finished_day_by_day():
    found = catalog(*[copy("t{}".format(n)) for n in range(4)], copy("kid", library="infantil"))
    seen = History()
    for n in range(4):
        seen.finished["Movie:tmdb:t{}".format(n)] = NOW - n * DAY
    seen.finished["Movie:tmdb:kid"] = NOW
    first = discovery.because_sources(found, seen, TODAY)
    second = discovery.because_sources(found, seen, TODAY + DAY)
    assert sorted(first) == sorted(second) == ["Movie:tmdb:t{}".format(n) for n in range(4)]
    assert first[0] != second[0] and first == discovery.because_sources(found, seen, TODAY)
    assert second[0] == first[1]  # the next one each day
    assert "Movie:tmdb:kid" in discovery.because_sources(found, seen, TODAY, allow=discovery.visible)


def test_porque_viste_offers_what_the_user_has_not_begun():
    found = catalog(copy("a"), copy("a4k", library="k4", tmdb="a"), copy("b", tmdb="b"), copy("c", tmdb="c"),
                    copy("d", tmdb="d", rating=3.2), copy("kid", library="infantil", tmdb="kid"),
                    copy("cam", library="estrenos", tmdb="cam"), copy("e", tmdb="e"), copy("f", tmdb="f"))
    seen = finished("Movie:tmdb:b")
    seen.started.add("Movie:tmdb:c")
    similar = [{"Id": "a4k"}, {"Id": "a"}, {"Id": "b"}, {"Id": "c"}, {"Id": "d"}, {"Id": "kid"}, {"Id": "cam"},
               {"Id": "unknown"}, {"Id": "e", "UserData": {"Played": True}}, {"Id": "f"}]
    assert discovery.because(found, similar, seen, skip={"Movie:tmdb:f"}) == ["Movie:tmdb:a"]
    assert discovery.because(found, similar, seen, taken={"Movie:tmdb:a"}, allow=discovery.visible) == [
        "Movie:tmdb:kid", "Movie:tmdb:f"]


def test_recommendations_come_from_a_handful_of_the_best_recent_titles_each_day():
    found = catalog(*[copy("s{:02d}".format(n), rating=6 + n * 0.1) for n in range(20)])
    seen = History()
    for n in range(20):
        seen.finished["Movie:tmdb:s{:02d}".format(n)] = NOW - n * 10 * DAY
    today = discovery.seeds(found, seen, TODAY, NOW)
    assert len(today) == discovery.SEEDS and today == discovery.seeds(found, seen, TODAY, NOW)

    def weight(key):
        return discovery.recency(seen.finished[key], NOW) + 0.5 * discovery.quality(found.titles[key].rating)
    pool = sorted(seen.finished, key=weight, reverse=True)[:discovery.SEED_POOL]
    assert {key for key, _ in today} <= set(pool)
    assert [w for _, w in today] == sorted((w for _, w in today), reverse=True)  # the best seed first
    other_days = {tuple(key for key, _ in discovery.seeds(found, seen, TODAY + n * DAY, NOW)) for n in range(5)}
    assert len(other_days) > 1
    seen.finished["Movie:tmdb:s00"] = NOW - 400 * DAY  # over a year: no longer a seed
    assert "Movie:tmdb:s00" not in [key for key, _ in discovery.seeds(found, seen, TODAY + DAY, NOW)]


def test_recommended_ranks_what_more_seeds_recommend_earlier():
    found = catalog(copy("a", tmdb="1"), copy("b", tmdb="2"), copy("c", kind="Series", tmdb="3"),
                    copy("d", tmdb="4"), copy("weak", tmdb="5", rating=4.0), copy("kid", library="infantil", tmdb="6"))
    seen = finished("Movie:tmdb:4")
    asked = [(1.0, [("Movie", "2"), ("Movie", "1"), ("Movie", "4"), ("Movie", "5"), ("Movie", "6")]),
             (0.5, [("Series", "3"), ("Movie", "1"), ("Movie", "99")])]
    keys, every = discovery.recommended(found, asked, seen)
    assert keys == ["Movie:tmdb:1", "Movie:tmdb:2", "Series:tmdb:3"]
    assert every == {"Movie:tmdb:1", "Movie:tmdb:2", "Series:tmdb:3", "Movie:tmdb:4", "Movie:tmdb:5", "Movie:tmdb:6"}
    assert discovery.recommended(found, asked, seen, skip={"Movie:tmdb:1"}, taken={"Movie:tmdb:2"})[0] == [
        "Series:tmdb:3"]


def test_unwatched_scores_taste_rating_and_freshness_and_varies_by_genre():
    profile = {"Terror": 1.0, "Comedia": 0.5, "Drama": -0.5}
    rows = ([copy("t{:02d}".format(n), genres=("Terror",), rating=7.5, year=2026) for n in range(10)]
            + [copy("c1", genres=("Comedia",), rating=8.0, year=2025), copy("d1", genres=("Drama",), rating=8.5),
               copy("low", genres=("Terror",), rating=5.5), copy("fluke", genres=("Terror",), rating=10.0),
               copy("none", genres=("Terror",), rating=None), copy("seen", genres=("Terror",)),
               copy("kid", library="infantil", genres=("Terror",), rating=9.0),
               copy("boosted", genres=("Comedia",), rating=7.0, year=2000)])
    found = catalog(*rows)
    seen = finished("Movie:tmdb:seen")
    keys = discovery.unwatched(found, profile, seen, TODAY, boosted={"Movie:tmdb:boosted"})
    assert len([key for key in keys if key.startswith("Movie:tmdb:t")]) == discovery.PER_GENRE
    assert {"Movie:tmdb:c1", "Movie:tmdb:boosted"} <= set(keys)
    for left_out in ("d1", "low", "fluke", "none", "seen", "kid"):
        assert "Movie:tmdb:" + left_out not in keys
    assert keys == discovery.unwatched(found, profile, seen, TODAY, boosted={"Movie:tmdb:boosted"})
    turns = {tuple(discovery.unwatched(found, profile, seen, TODAY + n * DAY)) for n in range(6)}
    assert len(turns) > 1  # the daily rotation
    assert discovery.unwatched(found, {}, seen, TODAY) == []  # no history, no taste


def test_picks_are_the_best_fits_of_films_and_series_from_varied_genres():
    profile = {"Terror": 1.0, "Comedia": 0.6, "Drama": 0.3}
    rows = ([copy("t{:02d}".format(n), genres=("Terror",), rating=8.0, year=2026) for n in range(6)]
            + [copy("c{}".format(n), genres=("Comedia",), rating=7.5, year=2025) for n in range(3)]
            + [copy("s1", kind="Series", genres=("Terror",), rating=8.2, year=2026),
               copy("d1", genres=("Drama",), rating=7.0), copy("begun", genres=("Terror",), rating=9.0),
               copy("low", genres=("Terror",), rating=5.0)])
    found = catalog(*rows)
    seen = History()
    seen.started.add("Movie:tmdb:begun")
    keys = discovery.picks(found, profile, seen, TODAY)
    # Two led by each genre at most, the best fits first: Terror's before Comedia's before Drama's
    assert len(keys) == 5
    assert [found.titles[key].genres[0] for key in keys] == ["Terror", "Terror", "Comedia", "Comedia", "Drama"]
    assert "Movie:tmdb:begun" not in keys and "Movie:tmdb:low" not in keys
    assert keys == discovery.picks(found, profile, seen, TODAY)  # the same all day
    taken = set(keys[:2])
    assert not taken & set(discovery.picks(found, profile, seen, TODAY, taken=taken))
    assert any(found.titles[key].kind == "Series" for key in discovery.picks(found, profile, seen, TODAY + DAY)
               + discovery.picks(found, profile, seen, TODAY + 2 * DAY) + keys)


def test_a_saga_is_begun_with_its_first_film_not_begun():
    seen = finished("Movie:tmdb:1")
    assert discovery.saga_opening(["Movie:tmdb:1", None, "Movie:tmdb:3"], seen) == "Movie:tmdb:3"
    assert discovery.saga_opening([None, "Movie:tmdb:2"], History()) == "Movie:tmdb:2"
    assert discovery.saga_opening(["Movie:tmdb:1"], seen) is None


def test_genre_tiles_favourite_genres_first_with_a_backdrop_each():
    rows = ([copy("dr{:02d}".format(n), genres=("Drama",), rating=7.5) for n in range(30)]
            + [copy("te{:02d}".format(n), genres=("Horror",), rating=7.2) for n in range(13)]
            + [copy("tv{:02d}".format(n), genres=("TV Movie",)) for n in range(20)]
            + [copy("we{:02d}".format(n), genres=("Western",)) for n in range(5)]
            + [copy("se{:02d}".format(n), kind="Series", genres=("Comedia",)) for n in range(20)])
    found = catalog(*rows)
    tiles = discovery.genre_tiles(found, {"Terror": 1.0}, TODAY)
    assert [(tile.name, tile.genres, tile.count) for tile in tiles] == [("Terror", ["Horror"], 13), ("Drama", ["Drama"], 30)]
    assert tiles == discovery.genre_tiles(found, {"Terror": 1.0}, TODAY)
    assert len({tile.choices[0] for day in range(8)  # another backdrop first on other days
                for tile in discovery.genre_tiles(found, {}, TODAY + day * DAY) if tile.name == "Drama"}) > 1
    assert discovery.genre_tiles(found, {}, TODAY)[0].name == "Drama"  # no taste: the largest first
    # The hero's "Lo último": the genre's newest titles, newest first (a copy in a hidden library
    # alone does not count)
    fresh = found.titles["Movie:tmdb:dr07"]
    fresh.added = "2026-11-28T10:00:00.0000000Z"
    found.titles["Movie:tmdb:dr03"].added = "2026-11-20T10:00:00.0000000Z"
    hidden_only = catalog(*(rows + [copy("cam", library="estrenos", genres=("Drama",),
                                         added="2026-11-29T10:00:00.0000000Z")]))
    assert discovery.genre_tiles(found, {}, TODAY)[0].latest[:2] == ["Movie:tmdb:dr07", "Movie:tmdb:dr03"]
    assert "Movie:tmdb:cam" not in discovery.genre_tiles(hidden_only, {}, TODAY)[0].latest
    assert len(tiles[0].latest) == discovery.LATEST
    # The first title with a backdrop that no tile before took
    first, second = tiles[0]._replace(choices=["a", "b"]), tiles[1]._replace(choices=["b", "c"])
    art = discovery.tile_art([first, second], {"a": None, "b": "tag-b", "c": "tag-c"}, lambda key: key)
    assert art == {"Terror": ("b", "tag-b"), "Drama": ("c", "tag-c")}


def test_the_server_names_of_a_genre():
    assert discovery.server_names("Acción")[:2] == ["Acción", "Action"]
    assert discovery.server_names("Drama") == ["Drama"]


def test_newest_in_a_library():
    found = catalog(copy("old", added="2024-01-01T00:00:00Z"), copy("new", added="2026-01-01T00:00:00Z"),
                    copy("mid", added="2025-01-01T00:00:00Z"), copy("elsewhere", library="k4", added="2027-01-01Z"))
    assert discovery.newest_in(found, "pelis", 2) == ["Movie:tmdb:new", "Movie:tmdb:mid"]


def test_each_title_in_one_row_and_the_library_filter_only_when_it_leaves_something():
    found = catalog(copy("a"), copy("b", tmdb="b"), copy("kid", library="infantil", tmdb="kid"),
                    copy("kidhd", library="pelis", tmdb="kid2"), copy("kid4k", library="infantil", tmdb="kid2", is4k=True))
    picker = discovery.Picker(found, HIDDEN, SKIPPED)
    everything = lambda allow: [key for key, title in found.titles.items() if allow(title)]
    assert picker.take("first", everything) == ["Movie:tmdb:a", "Movie:tmdb:b", "Movie:tmdb:kid2"]
    assert picker.ids("first") == ["a", "b", "kidhd"]  # the filter applies to the copy too
    # Nothing left within the filter: the row takes the children's library then
    assert picker.take("second", lambda allow: [key for key in everything(allow) if key not in picker.taken]) == [
        "Movie:tmdb:kid"]
    # The card shows the HD copy, and its page plays the 4K one of the children's library: badged
    assert picker.ids_4k() == ["kidhd"]
    assert picker.take("third", lambda allow: [], filtered=False) == []
    picker.take("ranked", lambda allow: ["Movie:tmdb:kid2"], filtered=False)
    assert picker.rows["ranked"] == []  # taken already


# ----- the cache ----------------------------------------------------------------------------

def test_the_cache_is_read_back_only_for_its_own_server(tmp_path):
    path = str(tmp_path / "profile" / discovery.FILENAME)
    assert discovery.read(path) is None
    discovery.write(path, {"version": discovery.VERSION, "source": "mine", "rows": {"top10": ["a"]}})
    assert discovery.read(path, "mine")["rows"] == {"top10": ["a"]}
    assert discovery.read(path, "another") is None
    discovery.write(path, {"version": discovery.VERSION + 1, "source": "mine"})
    assert discovery.read(path, "mine") is None
    with open(path, "w") as broken:
        broken.write("{")
    assert discovery.read(path) is None
    assert not (tmp_path / "profile" / (discovery.FILENAME + ".tmp")).exists()


def test_cards_watched_since_the_rows_were_made_drop_out():
    items = [{"Id": "new"}, {"Id": "done", "UserData": {"Played": True}},
             {"Id": "begun", "UserData": {"PlaybackPositionTicks": 100}}, {"Id": "series", "UserData": {"PlayedPercentage": 5}}]
    assert [item["Id"] for item in discovery.still_unwatched(items)] == ["new"]
    assert [item["Id"] for item in discovery.still_unwatched(items, finished_only=True)] == ["new", "begun", "series"]
    assert [item["Id"] for item in discovery.in_order(items, ["series", "gone", "new"])] == ["series", "new"]


def test_a_new_tmdb_key_is_told_from_the_old_one():
    assert discovery.key_mark("") == ""
    assert discovery.key_mark("abc") != discovery.key_mark("abd") and len(discovery.key_mark("abc")) == 10


def test_a_title_disliked_today_leaves_todays_rows_but_top_10():
    data = {"rows": {"top10": ["a", "b"], "because": ["c", "a4k"], "unwatched": ["a", "d"], "saga": []},
            "because": {"title": "E", "id": "e"}}
    assert discovery.without_disliked(data, ["a", "a4k"])
    assert data["rows"] == {"top10": ["a", "b"], "because": ["c"], "unwatched": ["d"], "saga": []}
    assert not discovery.without_disliked(data, ["zz"])
    # Porque viste followed it: the row goes for the day
    assert discovery.without_disliked(data, ["e"]) and data["rows"]["because"] == []
