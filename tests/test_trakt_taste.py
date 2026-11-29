"""Trakt in the daily rows: its ratings in the taste profile and its watched titles kept out of
the rows (kodyfin.discovery.add_trakt), with titles made up."""

import calendar
import datetime

from kodyfin import discovery, serverindex
from kodyfin.discovery import Catalog, History

NOW = datetime.datetime(2026, 11, 29, 10, 0, 0)


def copy(item_id, kind="Movie", tmdb=None, genres=("Drama",)):
    tmdb = tmdb or item_id
    return (item_id, "pelis", kind, "Title " + item_id, 2020, tmdb, "2025-01-01T00:00:00Z", 0,
            "{}:tmdb:{}".format(kind, tmdb), serverindex.genre_text(genres), 7.0)


def at(moment):
    return calendar.timegm(moment.timetuple())


CATALOG = Catalog([copy("101", genres=("Terror",)), copy("102", genres=("Comedia",)), copy("103", genres=("Drama",)),
                   copy("201", kind="Series", genres=("Animación",)), copy("104", genres=("Western",))])


def test_trakt_ratings_weigh_on_their_genres_as_the_three_buttons_read_them():
    found = discovery.add_trakt(History(), CATALOG, [
        {"kind": "Movie", "tmdb": "101", "rating": 10, "at": at(NOW)},  # Me encanta, today
        {"kind": "Movie", "tmdb": "102", "rating": 3, "at": at(NOW)},  # No me gusta
        {"kind": "Series", "tmdb": "201", "rating": 7, "at": at(NOW - datetime.timedelta(days=120))},  # Me gusta, old
        {"kind": "Movie", "tmdb": "103", "rating": 5, "at": at(NOW)},  # says nothing
        {"kind": "Movie", "tmdb": "999", "rating": 9, "at": at(NOW)},  # not on the server
        {"kind": "Movie", "tmdb": "104", "rating": 9, "at": at(NOW - datetime.timedelta(days=400))},  # too old
    ], now=NOW)
    weights = dict(found.signals)
    assert weights["Movie:tmdb:101"] == discovery.FINISHED
    assert weights["Movie:tmdb:102"] == discovery.DROPPED
    assert round(weights["Series:tmdb:201"], 3) == round(discovery.WATCHED_PART * 0.5, 3)  # half after 120 days
    assert "Movie:tmdb:103" not in weights and "Movie:tmdb:104" not in weights
    profile = discovery.taste(CATALOG, found.signals)
    assert profile["Terror"] == 1.0 and profile["Comedia"] < 0
    # Liked: 6 or more; begun: every rated title the server has, so no row offers it
    assert found.liked == {"Movie:tmdb:101", "Series:tmdb:201", "Movie:tmdb:104"}
    assert found.started == {"Movie:tmdb:101", "Movie:tmdb:102", "Series:tmdb:201", "Movie:tmdb:103",
                             "Movie:tmdb:104"}


def test_titles_watched_on_trakt_are_never_offered():
    found = discovery.add_trakt(History(), CATALOG, watched=[("Movie", "103"), ("Series", "201"), ("Movie", "5")],
                                now=NOW)
    assert found.started == {"Movie:tmdb:103", "Series:tmdb:201"} and found.signals == []
    keys = discovery.unwatched(CATALOG, {"Drama": 1.0, "Animación": 1.0}, found, NOW.date())
    assert "Movie:tmdb:103" not in keys and "Series:tmdb:201" not in keys
