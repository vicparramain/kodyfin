import pytest

from kodyfin import apps, rows


@pytest.mark.parametrize("name, shown", [
    ("01.- Novedades Películas", "Novedades Películas"),
    ("13.- Documental Series", "Documental Series"),
    ("1. Cine", "Cine"),
    ("03 - Estrenos", "Estrenos"),
    ("2) Anime", "Anime"),
    ("Películas", "Películas"),
    ("4K Películas", "4K Películas"),
    ("2001 Odisea", "2001 Odisea"),
    ("", ""),
    (None, ""),
])
def test_strip_prefix(name, shown):
    assert rows.strip_prefix(name) == shown


def test_libraries_keep_server_order_and_split_by_kind(fixture):
    libraries = rows.libraries(fixture("views"))
    assert [lib.kind for lib in libraries].count("movies") == 8
    assert [lib.kind for lib in libraries].count("shows") == 5
    assert libraries[0].name == "Novedades Películas"
    assert all(not lib.name[0].isdigit() or lib.name.startswith("4K") for lib in libraries)


def episode(item_id, series, played=0.0, ticks=0):
    return {"Id": item_id, "Type": "Episode", "SeriesId": series,
            "UserData": {"PlayedPercentage": played, "PlaybackPositionTicks": ticks}}


def test_one_card_per_series_the_episode_in_progress_before_its_next_one():
    resume = [episode("e1", "A", 40), {"Id": "m1", "Type": "Movie"}, episode("e2", "A", 10)]
    next_up = [episode("n1", "A"), episode("n2", "B")]
    entries = rows.continue_watching(resume, next_up)
    assert [(e.item["Id"], e.next_up) for e in entries] == [("e1", False), ("m1", False), ("n2", True)]


def test_continue_watching_limit():
    next_up = [episode("n{}".format(i), "S{}".format(i)) for i in range(30)]
    assert len(rows.continue_watching([], next_up, limit=20)) == 20


# ----- Seguir viendo as Netflix's Continue Watching: the most recent activity first ----------

MINUTE = 60 * 10 ** 7  # ticks


def at(hour, minute=0, day=29):
    return "2026-11-{:02d}T{:02d}:{:02d}:00.0000000Z".format(day, hour, minute)


def film(item_id, when, minutes=10, played=False, length=95):
    return {"Id": item_id, "Type": "Movie", "RunTimeTicks": length * MINUTE,
            "UserData": {"Played": played, "PlaybackPositionTicks": minutes * MINUTE, "LastPlayedDate": when}}


def show(item_id, series, number, when=None, minutes=0, played=False, season=1, length=45):
    user = {"Played": played, "PlaybackPositionTicks": minutes * MINUTE}
    if when:
        user["LastPlayedDate"] = when
    return {"Id": item_id, "Type": "Episode", "SeriesId": series, "ParentIndexNumber": season, "IndexNumber": number,
            "RunTimeTicks": length * MINUTE, "UserData": user}


def ids(entries):
    return [(e.item["Id"], e.next_up) for e in entries]


def test_a_series_whose_episode_just_ended_comes_first():
    # Tonight: S1E4 ended at 21:53, after a film and an episode left earlier; S1E5 never began
    resume = [film("talk", at(13, 47)), show("re5", "re", 5, at(21, 23), minutes=27)]
    next_up = [show("inst5", "inst", 5), show("bru3", "bru", 3)]
    played = [show("inst4", "inst", 4, at(21, 53), played=True), show("bru2", "bru", 2, at(9), played=True)]
    entries = rows.continue_watching(resume, next_up, played=played)
    assert ids(entries) == [("inst5", True), ("re5", False), ("talk", False), ("bru3", True)]


def test_an_episode_begun_for_a_few_seconds_counts_as_activity():
    # The next-episode card started S1E5 by itself and it was stopped at once: the server dates it
    resume = [film("smile", at(14, 12))]
    next_up = [show("inst5", "inst", 5, at(21, 53))]
    assert ids(rows.continue_watching(resume, next_up)) == [("inst5", True), ("smile", False)]


def test_plays_elsewhere_count_by_their_date():
    # Marked watched by the Trakt import, at the date it was watched elsewhere: older than the film
    resume = [film("smile", at(14, 12))]
    next_up = [show("x2", "x", 2)]
    played = [show("x1", "x", 1, at(20, day=20), played=True)]
    assert ids(rows.continue_watching(resume, next_up, played=played)) == [("smile", False), ("x2", True)]


def test_ties_keep_the_servers_orders_in_progress_first():
    same = at(20)
    resume = [film("m1", same), film("m2", same)]
    next_up = [show("a2", "a", 2, same), show("b2", "b", 2, same)]
    assert ids(rows.continue_watching(resume, next_up)) == [("m1", False), ("m2", False), ("a2", True),
                                                             ("b2", True)]


def test_a_next_episode_the_window_misses_stays_in_the_servers_order():
    # Next Up ranks series by their last play: one without a date sits just before the next dated one
    resume = [film("new", at(22)), film("mid", at(12)), film("old", at(8))]
    next_up = [show("a5", "a", 5, at(20)), show("b2", "b", 2), show("c7", "c", 7, at(10))]
    entries = rows.continue_watching(resume, next_up)
    assert ids(entries) == [("new", False), ("a5", True), ("mid", False), ("b2", True), ("c7", True),
                            ("old", False)]
    # None dated after it either: the end of the row
    assert ids(rows.continue_watching([film("old", at(8))], [show("b2", "b", 2)])) == [("old", False), ("b2", True)]


def test_a_film_watched_to_its_credits_leaves_the_row():
    # Marked watched at the credits, yet JellyCon's stop left its position, under the server's 90 %
    ended = film("ended", at(21), minutes=88, played=True, length=95)
    other = film("other", at(20))
    assert ids(rows.continue_watching([ended, other], [], credits={"ended": 87 * 60})) == [("other", False)]
    # No credits mark: past 90 % of its length
    late = film("late", at(21), minutes=86, played=True, length=95)
    assert ids(rows.continue_watching([late, other], [])) == [("other", False)]


def test_a_rewatch_in_progress_stays_with_its_progress():
    # Háblame: watched before, 81 of 95 minutes now, before its credits
    again = film("talk", at(13, 47), minutes=81, played=True, length=95)
    assert ids(rows.continue_watching([again], [], credits={"talk": 90 * 60})) == [("talk", False)]
    assert ids(rows.continue_watching([again], [])) == [("talk", False)]
    # Not watched before, it stays wherever it was left, the credits too: the server has it in progress
    left = film("left", at(13), minutes=92, played=False, length=95)
    assert ids(rows.continue_watching([left], [], credits={"left": 90 * 60})) == [("left", False)]


def test_an_episode_watched_to_its_credits_moves_its_series_on():
    ended = show("e4", "s", 4, at(21, 53), minutes=56, played=True, length=59)
    entries = rows.continue_watching([ended, film("m", at(20))], [show("e5", "s", 5)], credits={"e4": 55 * 60})
    # Its next episode, dated by the one that ended, at the front with no progress
    assert ids(entries) == [("e5", True), ("m", False)]
    assert entries[0].item["UserData"]["PlaybackPositionTicks"] == 0


def test_after_a_seasons_last_episode_its_next_season_and_after_the_last_none():
    played = [show("s1e10", "s", 10, at(21), played=True)]
    assert ids(rows.continue_watching([], [show("s2e1", "s", 1, season=2)], played=played)) == [("s2e1", True)]
    # The last episode on the server: Next Up has nothing for the series, and it leaves the row
    assert rows.continue_watching([], [], played=played) == []


def arrived(item, when):
    return dict(item, DateCreated=when)


def test_a_new_episode_of_a_series_caught_up_on_comes_back_at_the_front():
    # All of it watched on the 20th; S1E9 came today at 18:00, after the evening's films had begun
    played = [show("e8", "s", 8, at(22, day=20), played=True)]
    resume = [film("new", at(20)), film("old", at(15))]
    entries = rows.continue_watching(resume, [arrived(show("e9", "s", 9), at(18))], played=played)
    assert ids(entries) == [("new", False), ("e9", True), ("old", False)]
    # A next episode that was there before the last play is no news: the series keeps its last play
    entries = rows.continue_watching(resume, [arrived(show("e9", "s", 9), at(10, day=1))], played=played)
    assert ids(entries) == [("new", False), ("old", False), ("e9", True)]


def test_an_arrival_for_a_series_the_window_misses():
    # A full window reaching back to the 25th: the series' last play was before it, the episode after
    window = [show("w{}".format(n), "other", n, at(12, day=25 + n % 3), played=True) for n in range(3)]
    resume = [film("new", at(20)), film("old", at(15))]
    entries = rows.continue_watching(resume, [arrived(show("e9", "s", 9), at(18))], played=window, window=3)
    assert ids(entries) == [("new", False), ("e9", True), ("old", False)]
    # The window not full: every play is in it, and the series had none
    entries = rows.continue_watching(resume, [arrived(show("e9", "s", 9), at(18))], played=window, window=4)
    assert ids(entries) == [("new", False), ("old", False), ("e9", True)]
    # A first episode never begun is not a series caught up on, however new
    entries = rows.continue_watching(resume, [arrived(show("e1", "s", 1), at(18))], played=window, window=3)
    assert ids(entries) == [("new", False), ("old", False), ("e1", True)]


def test_an_arrival_brings_back_no_series_abandoned_past_the_cutoff():
    since = rows.moment("2025-11-29T00:00:00Z")
    played = [show("e8", "s", 8, "2025-01-10T21:00:00.0000000Z", played=True)]
    entries = rows.continue_watching([film("m", at(20))], [arrived(show("e9", "s", 9), at(18))], played=played,
                                     since=since)
    assert ids(entries) == [("m", False)]


def test_an_episode_left_behind_gives_way_to_its_series_next_one():
    # S1E3 left on the 20th; S1E4 watched whole on the 25th: the series goes on from S1E5
    left = show("e3", "s", 3, at(21, day=20), minutes=12)
    played = [show("e4", "s", 4, at(22, day=25), played=True)]
    entries = rows.continue_watching([left], [show("e5", "s", 5)], played=played)
    assert ids(entries) == [("e5", True)]
    # An earlier episode seen again since does not: S1E3 is still where the series is
    played = [show("e1", "s", 1, at(22, day=25), played=True)]
    assert ids(rows.continue_watching([left], [show("e5", "s", 5)], played=played)) == [("e3", False)]
    # A series with nothing after the later episode keeps the one in progress
    later = [show("e4", "s", 4, at(22, day=25), played=True)]
    assert ids(rows.continue_watching([left], [], played=later)) == [("e3", False)]


def test_titles_untouched_for_a_long_time_are_let_go():
    since = rows.moment("2025-11-29T00:00:00Z")
    old_film = film("old", "2025-06-01T10:00:00.0000000Z")
    old_series = show("o2", "o", 2, "2025-05-01T10:00:00.0000000Z")
    undated = show("u2", "u", 2)  # the server's own cutoff already let its series through
    entries = rows.continue_watching([old_film, film("new", at(20))], [old_series, undated], since=since)
    assert ids(entries) == [("new", False), ("u2", True)]


def test_moments_sort_as_the_dates_do():
    assert rows.moment("2026-11-16T21:31:19.434186Z") == "2026-11-16T21:31:19.4341860"
    assert rows.moment("2026-11-16T21:31:19.4341860Z") == rows.moment("2026-11-16T21:31:19.434186Z")
    assert rows.moment("2026-11-16T21:31:19Z") < rows.moment("2026-11-16T21:31:19.0000001Z")
    assert rows.moment("2026-11-16") == "2026-11-16T00:00:00.0000000"
    assert rows.moment(None) == rows.moment("") == ""


def test_finished_takes_the_credits_mark_else_ninety_percent():
    assert rows.finished(film("f", at(20), minutes=80, played=True, length=95), credits_at=80 * 60)
    assert not rows.finished(film("f", at(20), minutes=80, played=True, length=95))
    assert rows.finished(film("f", at(20), minutes=86, played=True, length=95))
    assert not rows.finished(film("f", at(20), minutes=0, played=True, length=95))  # watched, nothing begun
    assert not rows.finished(film("f", at(20), minutes=94, played=False, length=95))


def test_recorded_rows_have_one_card_per_series_the_latest_activity_first(fixture):
    recorded = fixture("seguir_viendo")
    resume, next_up, played = recorded["resume"], recorded["next_up"], recorded["played"]
    entries = rows.continue_watching(resume, next_up, played=played)
    series = [e.item["SeriesId"] for e in entries if e.item.get("Type") == "Episode"]
    assert len(series) == len(set(series))
    # Each card's activity, worked out on its own: a film's last play, a series' latest of any episode
    dates = {}
    for item in played + resume + next_up:
        key = item.get("SeriesId") if item.get("Type") == "Episode" else item["Id"]
        dates[key] = max(dates.get(key, ""), rows.last_played(item))
    shown = [dates[e.item.get("SeriesId") if e.item.get("Type") == "Episode" else e.item["Id"]] for e in entries]
    dated = [when for when in shown if when]
    assert dated == sorted(dated, reverse=True) and shown[:len(dated)] == dated
    # As recorded on 29 November 2026: the series whose episode had just ended came right after the
    # film begun last, before a series and the films left earlier that evening
    assert [e.next_up for e in entries[:3]] == [False, True, False]
    # Every film in progress is there, the rewatch too (Played, before its credits)
    assert {e.item["Id"] for e in entries} >= {item["Id"] for item in resume if item["Type"] == "Movie"}
    assert any(e.item["UserData"].get("Played") for e in entries)


def _movie(item_id, ticks):
    return {"Id": item_id, "Type": "Movie", "UserData": {"PlaybackPositionTicks": ticks}}


def _episode(item_id, series, ticks=0):
    return {"Id": item_id, "Type": "Episode", "SeriesId": series, "UserData": {"PlaybackPositionTicks": ticks}}


def test_hidden_cards_stay_out_until_something_changes():
    film = _movie("m1", 500)
    in_progress = _episode("e5", "s1", 900)
    next_one = _episode("e3", "s2")
    hidden = dict([rows.hide_key(film), rows.hide_key(in_progress), rows.hide_key(next_one)])

    entries = rows.continue_watching([film, in_progress], [_episode("e6", "s1"), next_one], hidden=hidden)
    # The hidden episode in progress takes its series with it: its next-up does not appear.
    assert entries == []

    # More of the film watched, or the series moved on: the cards come back.
    moved = rows.continue_watching([_movie("m1", 800)], [_episode("e4", "s2")], hidden=hidden)
    assert [(e.item["Id"], e.next_up) for e in moved] == [("m1", False), ("e4", True)]


def test_a_hidden_card_comes_back_with_new_activity_in_its_place():
    left = show("e3", "s", 3, at(21, day=20), minutes=12)
    other = film("m", at(20))
    hidden = dict([rows.hide_key(left)])
    assert ids(rows.continue_watching([left, other], [show("e5", "s", 5)], hidden=hidden)) == [("m", False)]
    # A later episode watched since: the series is back with its next one, at the front
    played = [show("e4", "s", 4, at(22), played=True)]
    entries = rows.continue_watching([left, other], [show("e5", "s", 5)], hidden=hidden, played=played)
    assert ids(entries) == [("e5", True), ("m", False)]


def test_hiding_one_card_leaves_the_others():
    film, other = _movie("m1", 500), _movie("m2", 100)
    entries = rows.continue_watching([film, other], [], hidden=dict([rows.hide_key(film)]))
    assert [e.item["Id"] for e in entries] == ["m2"]


def test_the_records_of_hidden_cards_keep_the_newest():
    hidden = {"k{}".format(n): str(n) for n in range(rows.HIDDEN_KEPT)}
    out = rows.hidden_with(hidden, "k0", "again")
    assert len(out) == rows.HIDDEN_KEPT and list(out)[-1] == "k0" and out["k0"] == "again"
    out = rows.hidden_with(out, "app:com.netflix.ninja:sombras de triana", "1764600000000")
    assert len(out) == rows.HIDDEN_KEPT and "k1" not in out and "k0" in out


# ----- Seguir viendo with the other services: one row by the last activity --------------------------

def other(title, when, source="netflix"):
    """Another service's card (kodyfin.apps.Card): its last activity in ms since the epoch."""
    return apps.Card(source, "com.netflix.ninja", 1, "continue", title, "", "", None, "", rows.epoch_ms(when))


def test_each_card_carries_the_activity_it_is_ordered_by():
    resume = [film("talk", at(13, 47))]
    next_up = [show("inst5", "inst", 5), show("new2", "new", 2)]
    next_up[1]["DateCreated"] = at(23)  # arrived after its series' last play: a new arrival
    played = [show("inst4", "inst", 4, at(21, 53), played=True), show("new1", "new", 1, at(9), played=True)]
    entries = rows.continue_watching(resume, next_up, played=played)
    assert [(e.item["Id"], e.when) for e in entries] == [
        ("new2", rows.moment(at(23))), ("inst5", rows.moment(at(21, 53))), ("talk", rows.moment(at(13, 47)))]
    assert rows.Entry({"Id": "x"}, False).when == ""


def test_server_dates_become_the_services_milliseconds():
    assert rows.epoch_ms("1970-01-01T00:00:01.5000000Z") == 1500
    assert rows.epoch_ms(rows.moment("2026-11-29T21:53:00.1234567Z")) == 1795989180123
    assert rows.epoch_ms("2026-11-29") == 1795910400000
    assert rows.epoch_ms("") == 0 and rows.epoch_ms("soon") == 0


def test_the_services_cards_go_among_kodyfins_by_their_last_activity():
    entries = rows.continue_watching([film("talk", at(13, 47)), film("old", at(9, day=20))],
                                     [show("inst5", "inst", 5, at(21, 53))])
    cards = [other("Sombras de Triana", at(22, 10)), other("El último verano", at(18)),
             other("Marea viva", at(8, day=10))]
    merged = rows.by_activity(entries, cards)
    assert [getattr(entry, "title", None) or entry.item["Id"] for entry in merged] == [
        "Sombras de Triana", "inst5", "El último verano", "talk", "old", "Marea viva"]


def test_kodyfins_order_holds_and_a_tie_is_jellyfins():
    # Kodyfin's own rules order its cards (a new arrival first); a service's card never reorders them
    entries = [rows.Entry({"Id": "a"}, True, rows.moment(at(20))), rows.Entry({"Id": "b"}, False, rows.moment(at(20))),
               rows.Entry({"Id": "c"}, True, "")]
    cards = [other("X", at(20)), other("Y", at(5)), other("Z", "")]
    merged = rows.by_activity(entries, cards)
    assert [getattr(entry, "title", None) or entry.item["Id"] for entry in merged] == ["a", "b", "X", "Y", "c", "Z"]


def test_the_merged_row_holds_twenty_at_most():
    entries = [rows.Entry({"Id": str(n)}, False, rows.moment(at(12, n))) for n in range(15)][::-1]
    cards = [other("S{}".format(n), at(13, n)) for n in range(15)][::-1]
    merged = rows.by_activity(entries, cards, limit=20)
    assert len(merged) == 20 and [getattr(entry, "title", "") for entry in merged[:15]] == [
        "S{}".format(n) for n in range(14, -1, -1)]
    assert rows.by_activity(entries, [], limit=20) == entries and rows.by_activity([], cards[:2]) == cards[:2]


def test_novedades_en_series_leaves_out_only_the_childrens_library():
    views = [{"Id": "1", "Name": "04.- Series", "CollectionType": "tvshows"},
             {"Id": "2", "Name": "07.- Series infantiles", "CollectionType": "tvshows"},
             {"Id": "3", "Name": "11.- Series Anime", "CollectionType": "tvshows"},
             {"Id": "4", "Name": "13.- Documental Series", "CollectionType": "tvshows"},
             {"Id": "5", "Name": "02.- Películas", "CollectionType": "movies"}]
    # Anime came back in (the household watches it); children's series stay out
    assert [library.name for library in rows.latest_shows_libraries(rows.libraries(views))] == [
        "Series", "Series Anime", "Documental Series"]


def test_series_from_several_libraries_newest_episode_first():
    series = [{"Id": "a", "DateLastMediaAdded": "2026-11-20T10:00:00Z"}, {"Id": "b", "DateLastMediaAdded": "2026-11-28T10:00:00Z"},
              {"Id": "c", "DateCreated": "2026-11-25T10:00:00Z"}]
    assert [item["Id"] for item in rows.newest_first(series)] == ["b", "c", "a"]


def test_estrenos_cine_never_shows_on_inicio():
    views = [{"Id": "1", "Name": "01.- Novedades Películas", "CollectionType": "movies"},
             {"Id": "3", "Name": "03.- Estrenos cine", "CollectionType": "movies"},
             {"Id": "2", "Name": "02.- Películas", "CollectionType": "movies"}]
    assert [library.name for library in rows.shown_libraries(views)] == ["Novedades Películas", "Películas"]
    assert rows.hidden_ids(views) == {"3"}
    assert len(rows.libraries(views)) == 3  # the server index still reads it


def test_the_rails_peliculas_and_series_open_the_largest_library_bibliotecas_shows():
    views = [{"Id": "1", "Name": "01.- Novedades Películas", "CollectionType": "movies"},
             {"Id": "2", "Name": "02.- Películas", "CollectionType": "movies"},
             {"Id": "3", "Name": "03.- Estrenos cine", "CollectionType": "movies"},
             {"Id": "4", "Name": "04.- Series", "CollectionType": "tvshows"},
             {"Id": "5", "Name": "05.- Miniseries", "CollectionType": "tvshows"}]
    counts = {"1": 40, "2": 900, "3": 5000, "4": 300, "5": 300}
    assert rows.rail_library(views, "movies", (), counts).id == "2"  # Estrenos cine never, however large
    assert rows.rail_library(views, "shows", (), counts).id == "4"  # a tie: the first in server order
    # No server index yet: the first in server order
    assert rows.rail_library(views, "movies").id == "1"
    # Left out of Inicio in Ajustes: the others; all of them left out, still one of that kind
    assert rows.rail_library(views, "movies", ["2"], counts).id == "1"
    assert rows.rail_library(views, "movies", ["1", "2"], counts).id == "2"
    assert rows.rail_library(views[:3], "shows", (), counts) is None


def test_a_library_left_out_in_ajustes_has_no_tile_and_no_row_on_inicio():
    views = [{"Id": "1", "Name": "01.- Novedades Películas", "CollectionType": "movies"},
             {"Id": "2", "Name": "02.- Películas", "CollectionType": "movies"},
             {"Id": "4", "Name": "04.- Series", "CollectionType": "tvshows"}]
    assert [library.id for library in rows.shown_libraries(views, ["2"])] == ["1", "4"]
    assert [library.id for library in rows.shown_libraries(views, [])] == ["1", "2", "4"]
