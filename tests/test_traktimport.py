"""Trakt to Jellyfin (kodyfin.traktimport): what is new on Trakt, films and episodes matched
exactly, the marks with Trakt's date, and no play coming back to Trakt. Trakt's and Jellyfin's
answers in their shapes (its history, its watched films and episodes), ids made up."""

import time

from kodyfin import trakt, traktimport, traktsync

T0 = 1795000000  # 2026-11-18 11:06:40 UTC
DAY = 86400


def stamp(when):
    return trakt.stamp(when)


def jellyfin_date(when):
    return time.strftime("%Y-%m-%dT%H:%M:%S.0000000Z", time.gmtime(when))


# ----- Trakt's answers ---------------------------------------------------------------------------------

MOVIES = [{"plays": 1, "last_watched_at": stamp(T0), "movie": {"title": "Hielo Fino", "year": 2024,
                                                               "ids": {"trakt": 101, "tmdb": 900001, "imdb": "tt9000001"}}},
          {"plays": 2, "last_watched_at": stamp(T0 + DAY), "movie": {"title": "Doce Lunas", "year": 2023,
                                                                     "ids": {"trakt": 102, "imdb": "tt9000002"}}}]
SHOW = {"title": "Orilla Norte", "year": 2019, "ids": {"trakt": 202, "tvdb": 800001, "tmdb": 700001}}


def trakt_episode(season, number, tvdb):
    return {"season": season, "number": number, "title": "E", "ids": {"trakt": 40000 + tvdb, "tvdb": tvdb,
                                                                     "imdb": None, "tmdb": None}}


def play(season, number, tvdb, when, show=SHOW):
    """One entry of Trakt's history of episodes."""
    return {"id": 1, "watched_at": stamp(when), "action": "watch", "type": "episode",
            "episode": trakt_episode(season, number, tvdb), "show": show}


def watched_episode(season, number, tvdb, when):
    """One entry of Trakt's watched episodes: no show."""
    return {"plays": 1, "last_watched_at": stamp(when), "episode": trakt_episode(season, number, tvdb)}


def test_films_are_new_when_trakt_watched_them_later_than_the_last_import_saw():
    assert [movie["ids"]["trakt"] for movie, _ in traktimport.fresh_films(MOVIES, {})] == [101, 102]
    seen = traktimport.films_snapshot(MOVIES)
    assert traktimport.fresh_films(MOVIES, seen) == []
    again = [dict(MOVIES[0], last_watched_at=stamp(T0 + 5 * DAY))] + MOVIES[1:]
    assert [(movie["ids"]["trakt"], when) for movie, when in traktimport.fresh_films(again, seen)] == [(101, T0 + 5 * DAY)]
    # One kodyfin sent at that date is not new
    ledger = traktsync.Ledger()
    ledger.add(["movie:tmdb:900001"], T0 + 5 * DAY)
    assert traktimport.fresh_films(again, seen, ledger) == []


def test_episodes_are_new_by_their_own_ids_a_past_date_too_but_not_those_kodyfin_sent():
    episodes = [watched_episode(1, 1, 5001, T0), watched_episode(1, 2, 5002, T0 + DAY)]
    seen = traktimport.episodes_snapshot(episodes)
    assert seen == {"45001": T0, "45002": T0 + DAY}
    later = episodes + [watched_episode(3, 1, 5301, T0 - 30 * DAY),  # added on Trakt with a past date
                        watched_episode(2, 1, 5101, T0 + 2 * DAY)]
    ledger = traktsync.Ledger()
    ledger.add(["ep:tvdb:5101"], T0 + 2 * DAY)  # the catch-up sent it
    assert [(trakt_id, when) for trakt_id, _, when in traktimport.fresh_episodes(later, seen, ledger)] == [
        ("45301", T0 - 30 * DAY)]


def test_the_history_gives_each_episodes_show_and_its_latest_play():
    shows = traktimport.by_show([play(1, 1, 5001, T0), play(1, 1, 5001, T0 + DAY), play(1, 2, 5002, T0),
                                 {"watched_at": stamp(T0), "episode": trakt_episode(1, 3, 5003), "show": {}}])
    [(show, watched)] = shows.values()
    assert show is SHOW
    assert {place: when for place, (_, when) in watched.items()} == {(1, 1): T0 + DAY, (1, 2): T0}


# ----- films ----------------------------------------------------------------------------------------------

def copy(item_id, played=False, **ids):
    return {"Id": item_id, "Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024,
            "ProviderIds": {name.capitalize(): value for name, value in ids.items()},
            "UserData": {"Played": played}}


def test_every_copy_not_yet_played_gets_the_film_at_trakts_date():
    movie, when = MOVIES[0]["movie"], T0
    copies = [copy("m1", tmdb="900001", imdb="tt9000001"), copy("m2", tmdb="900001"),  # two libraries
              copy("m3", played=True, tmdb="900001"),  # already played
              copy("m4", tmdb="900009", imdb="tt9000001")]  # another film that shares the IMDb id: not this one
    marks = traktimport.film_marks(movie, when, copies)
    assert [(mark.item_id, mark.when) for mark in marks] == [("m1", T0), ("m2", T0)]
    assert marks[0].keys == ["movie:tmdb:900001", "movie:imdb:tt9000001"]


# ----- episodes --------------------------------------------------------------------------------------------

def episode(item_id, season, number, tvdb=None, played=False, end=None):
    item = {"Id": item_id, "Type": "Episode", "SeriesId": "s1", "ParentIndexNumber": season, "IndexNumber": number,
            "ProviderIds": {"Tvdb": str(tvdb)} if tvdb else {}, "UserData": {"Played": played}}
    if end:
        item["IndexNumberEnd"] = end
    return item


SERIES = {"Id": "s1", "Type": "Series", "Name": "Orilla Norte", "ProductionYear": 2019,
          "ProviderIds": {"Tvdb": "800001", "Tmdb": "700001"}}
ANIME = dict(SERIES, DisplayOrder="absolute")


def watched_of(*plays):
    return list(traktimport.by_show(plays).values())[0][1]


WATCHED = watched_of(play(1, 1, 5001, T0), play(1, 2, 5002, T0 + 60), play(1, 3, 5003, T0 + 120),
                     play(2, 1, 5101, T0 + 180), play(2, 2, 5102, T0 + 240), play(0, 1, 5900, T0 + 300))


def test_episodes_match_by_their_own_ids_then_by_numbers_where_the_numbering_surely_agrees():
    jellyfin = [episode("e11", 1, 1, 5001), episode("e12", 1, 2, 5002), episode("e13", 1, 3),  # no ids of its own
                episode("e21", 2, 1, 5101), episode("e01", 0, 1)]
    episodes = traktimport.EpisodeMap(WATCHED, jellyfin, SERIES)
    assert episodes.numbering and episodes.agree == 3 and episodes.disagree == 0
    assert episodes.find(1, 1) == (jellyfin[0], "ids")
    assert episodes.find(1, 3) == (jellyfin[2], "numbers")
    assert episodes.find(2, 2) == (None, "missing")  # the server lacks it
    assert episodes.find(0, 1) == (None, "ambiguous")  # specials: never by numbers


def test_an_episode_whose_ids_contradict_trakts_is_never_taken_by_its_numbers():
    jellyfin = [episode("e11", 1, 1, 5001), episode("e12", 1, 2, 5002), episode("e13", 1, 3, 6666)]
    assert traktimport.EpisodeMap(WATCHED, jellyfin, SERIES).find(1, 3) == (None, "ambiguous")


def test_anime_in_absolute_order_matches_by_ids_only():
    # Jellyfin numbers season 2's first episode as 1x04: the ids say so, the numbers would not
    jellyfin = [episode("e1", 1, 1, 5001), episode("e2", 1, 2, 5002), episode("e3", 1, 3, 5003),
                episode("e4", 1, 4, 5101), episode("e5", 1, 5)]
    episodes = traktimport.EpisodeMap(WATCHED, jellyfin, ANIME)
    assert not episodes.numbering and episodes.disagree == 1
    assert episodes.find(2, 1) == (jellyfin[3], "ids")
    assert episodes.find(2, 2) == (None, "ambiguous")  # 1x05 may be it, or not: skipped
    # The aired order but ids that disagree on a number: no numbers either
    assert not traktimport.EpisodeMap(WATCHED, jellyfin, SERIES).numbering


def test_a_double_episode_needs_both_halves_watched_on_trakt():
    jellyfin = [episode("e1", 1, 1, 5001), episode("e23", 1, 2, end=3)]
    halves = watched_of(play(1, 1, 5001, T0), play(1, 2, 5002, T0))
    assert traktimport.EpisodeMap(halves, jellyfin, SERIES).find(1, 2) == (None, "ambiguous")
    both = watched_of(play(1, 1, 5001, T0), play(1, 2, 5002, T0), play(1, 3, 5003, T0))
    assert traktimport.EpisodeMap(both, jellyfin, SERIES).find(1, 2) == (jellyfin[1], "numbers")
    # By its ids too: Jellyfin gives a double its first half's
    double = [episode("e12", 1, 1, 5001, end=2)]
    assert traktimport.EpisodeMap(watched_of(play(1, 1, 5001, T0)), double, SERIES).find(1, 1) == (None, "ambiguous")
    assert traktimport.EpisodeMap(watched_of(play(1, 1, 5001, T0), play(1, 2, 5002, T0)), double,
                                  SERIES).find(1, 1) == (double[0], "ids")


def test_each_series_copy_gets_its_marks_and_what_jellyfin_has_played_is_left():
    one = [episode("a11", 1, 1, 5001), episode("a12", 1, 2, 5002, played=True), episode("a13", 1, 3)]
    two = [episode("b11", 1, 1, 5001), episode("b12", 1, 2, 5002)]  # the copy in another library lacks 1x03
    watched = watched_of(play(1, 1, 5001, T0), play(1, 2, 5002, T0 + 60), play(1, 3, 5003, T0 + 120),
                         play(2, 2, 5102, T0 + 180))
    maps = [traktimport.EpisodeMap(watched, one, SERIES), traktimport.EpisodeMap(watched, two, SERIES)]
    marks, counts, unmatched = traktimport.episode_marks(watched, maps)
    assert [(mark.item_id, mark.when, mark.how) for mark in marks] == [
        ("a11", T0, "ids"), ("b11", T0, "ids"), ("b12", T0 + 60, "ids"), ("a13", T0 + 120, "numbers")]
    assert counts == {"marked": 3, "played": 0, "ambiguous": 0, "missing": 1}  # 1x02 still had a copy to mark
    assert unmatched == [(2, 2)]  # it waits for the server
    assert marks[0].keys == ["episode:tmdb:700001:1:1", "episode:tvdb:800001:1:1", "ep:tvdb:5001"]


# ----- one import, and no play coming back -------------------------------------------------------------

class Index(object):
    def __init__(self, rows, arrivals=None):
        self.rows = rows
        self.arrivals = arrivals or {}  # {item id: when it last got something, as the index dates it}

    def newest(self, item_ids):
        return max([self.arrivals.get(item_id, "") for item_id in item_ids] + [""])

    def by_ids(self, item_type, ids):
        found = []
        for name, value in ids.items():
            for item_id in self.rows.get((item_type, name, str(value)), ()):
                if item_id not in found:
                    found.append(item_id)
        return found


class Jellyfin(object):
    def __init__(self, items):
        self.store = {item["Id"]: item for item in items}
        self.asked = []

    def items(self, ids, fields, image_types):
        self.asked.append(("items", tuple(ids)))
        return [self.store[item_id] for item_id in ids if item_id in self.store]

    def series_episodes(self, series_id):
        self.asked.append(("episodes", series_id))
        return [item for item in self.store.values() if item.get("SeriesId") == series_id]


FILM = {"ProviderIds": {"Tmdb": "900001"}, "Name": "Hielo Fino", "ProductionYear": 2024}
ROWS = {("Movie", "tmdb", "900001"): ["m1"], ("Series", "tvdb", "800001"): ["s1"], ("Series", "tmdb", "700001"): ["s1"]}


def test_the_first_import_reads_the_whole_history_and_the_next_only_whats_new():
    jellyfin = Jellyfin([SERIES, dict(FILM, Id="m1", Type="Movie", UserData={"Played": False}),
                         episode("e11", 1, 1, 5001), episode("e12", 1, 2, 5002, played=True)])
    history = [play(1, 1, 5001, T0), play(1, 2, 5002, T0 + 60),
               play(1, 1, 7001, T0, show={"title": "Lejos", "ids": {"trakt": 909, "tvdb": 990001}})]  # not on the server
    asked = []

    def ask_history(item_id):
        asked.append(item_id)
        return history if item_id is None else [entry for entry in history
                                                if str(entry["episode"]["ids"]["trakt"]) == item_id]

    episodes = [watched_episode(1, 1, 5001, T0), watched_episode(1, 2, 5002, T0 + 60), watched_episode(1, 1, 7001, T0)]
    lists = (MOVIES[:1], [], episodes)
    marks, seen, tally = traktimport.plan(lists, None, jellyfin, Index(ROWS), ask_history)
    assert asked == [None]
    assert [(mark.item_id, mark.when) for mark in marks] == [("m1", T0), ("e11", T0)]
    assert tally.films["marked"] == 1 and tally.episodes["marked"] == 1 and tally.episodes["played"] == 1
    assert tally.episodes["absent"] == 1
    # The next import: one episode watched elsewhere since; Trakt's history is asked for it alone
    episodes.append(watched_episode(2, 1, 5101, T0 + DAY))
    history.append(play(2, 1, 5101, T0 + DAY))
    jellyfin.store["e21"] = episode("e21", 2, 1, 5101)
    marks, _, tally = traktimport.plan(lists, seen, jellyfin, Index(ROWS), ask_history)
    assert asked[-1] == "45101" and [(mark.item_id, mark.when) for mark in marks] == [("e21", T0 + DAY)]


def test_what_the_server_lacked_waits_and_is_marked_once_it_comes():
    jellyfin = Jellyfin([SERIES, episode("e11", 1, 1, 5001, played=True), episode("e12", 1, 2, 5002, played=True)])
    index = Index(dict(ROWS), {"s1": "2026-11-17T00:00:00.0000000Z"})
    # A film the server lacks, and 1x03 watched elsewhere the day it aired, before the server had it
    history = [play(1, 1, 5001, T0), play(1, 2, 5002, T0 + 60), play(1, 3, 5003, T0 + 120)]
    lists = (MOVIES[1:], [], [watched_episode(1, 1, 5001, T0), watched_episode(1, 2, 5002, T0 + 60),
                              watched_episode(1, 3, 5003, T0 + 120)])
    marks, seen, tally = traktimport.plan(lists, None, jellyfin, index, lambda item_id: history)
    assert marks == [] and tally.films["absent"] == 1 and tally.episodes["missing"] == 1
    assert traktimport.waits(seen)
    assert seen["waiting"]["films"] == [{"movie": {"ids": {"trakt": 102, "imdb": "tt9000002"}}, "when": T0 + DAY}]
    assert seen["waiting"]["shows"]["202"]["arrival"] == "2026-11-17T00:00:00.0000000Z"
    assert [one["episode"]["number"] for one in seen["waiting"]["shows"]["202"]["episodes"]] == [3]
    # A look while nothing came: no request, to Trakt (no history asked) or to Jellyfin
    jellyfin.asked = []
    marks, again, _ = traktimport.plan(None, seen, jellyfin, index, None)
    assert marks == [] and jellyfin.asked == [] and again == seen
    # The server gets the film and 1x03: the next look marks them at Trakt's dates, and nothing waits
    jellyfin.store["m2"] = dict(FILM, Id="m2", Type="Movie", ProviderIds={"Imdb": "tt9000002"},
                                UserData={"Played": False})
    jellyfin.store["e13"] = episode("e13", 1, 3, 5003)
    index.rows[("Movie", "imdb", "tt9000002")] = ["m2"]
    index.arrivals["s1"] = "2026-11-20T00:00:00.0000000Z"
    marks, last, _ = traktimport.plan(None, again, jellyfin, index, None)
    assert [(mark.item_id, mark.when) for mark in marks] == [("m2", T0 + DAY), ("e13", T0 + 120)]
    assert not traktimport.waits(last)
    assert last["films"] == seen["films"] and last["episodes"] == seen["episodes"]


def test_what_waits_keeps_the_latest_plays(monkeypatch):
    monkeypatch.setattr(traktimport, "WAITING_MOST", 2)
    films = [{"movie": {"ids": {"trakt": n}}, "when": T0 + n} for n in range(3)]
    shows = {"1": {"show": {"ids": {"trakt": 1}}, "arrival": "",
                   "episodes": [{"episode": {"season": 1, "number": n, "ids": {}}, "when": T0 + n} for n in (1, 2, 3)]},
             "2": {"show": {"ids": {"trakt": 2}}, "arrival": "",
                   "episodes": [{"episode": {"season": 1, "number": 1, "ids": {}}, "when": T0}]}}
    kept = traktimport._latest(films, shows)
    assert [entry["when"] for entry in kept["films"]] == [T0 + 2, T0 + 1]
    assert list(kept["shows"]) == ["1"] and [one["when"] for one in kept["shows"]["1"]["episodes"]] == [T0 + 3, T0 + 2]


def test_a_play_brought_from_trakt_never_goes_back_whatever_the_numbering():
    jellyfin = [episode("e1", 1, 1, 5001), episode("e2", 1, 2, 5002), episode("e3", 1, 3, 5003),
                episode("e4", 1, 4, 5101, played=True)]
    watched = watched_of(play(1, 1, 5001, T0), play(2, 1, 5101, T0 + DAY))
    marks, _, _ = traktimport.episode_marks(watched, [traktimport.EpisodeMap(watched, jellyfin, ANIME)])
    assert [mark.item_id for mark in marks] == ["e1"]
    # The service marks e1 and keeps it in the ledger under every key, at Trakt's date
    ledger = traktsync.Ledger()
    for mark in marks:
        ledger.add(mark.keys, mark.when)
    # The catch-up then reads Jellyfin: e1 at Trakt's date (numbered as Jellyfin numbers it), and e4,
    # played here before Trakt's watch of it, which Trakt knows by its own ids
    played = [dict(jellyfin[0], UserData={"Played": True, "LastPlayedDate": jellyfin_date(T0)}),
              dict(jellyfin[3], UserData={"Played": True, "LastPlayedDate": jellyfin_date(T0 + DAY - 3600)})]
    found, _ = traktsync.plays(played, {"s1": ANIME})
    trakts_lists = traktsync.Watched.from_trakt([], [], [watched_episode(1, 1, 5001, T0),
                                                         watched_episode(2, 1, 5101, T0 + DAY)])
    assert len(traktsync.due(found, traktsync.Ledger(), traktsync.Watched())) == 2  # without either, they would go
    assert traktsync.due(found, ledger, trakts_lists) == []


def test_films_brought_from_trakt_stay_with_trakt():
    marks = traktimport.film_marks(MOVIES[0]["movie"], T0, [copy("m1", tmdb="900001")])
    ledger = traktsync.Ledger()
    for mark in marks:
        ledger.add(mark.keys, mark.when)
    found, _ = traktsync.plays([dict(copy("m1", tmdb="900001"),
                                     UserData={"Played": True, "LastPlayedDate": jellyfin_date(T0)})], {})
    assert traktsync.due(found, ledger, traktsync.Watched()) == []
