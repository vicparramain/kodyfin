import pytest

from kodyfin import rows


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


def test_in_progress_first_then_next_up_one_per_series():
    resume = [episode("e1", "A", 40), {"Id": "m1", "Type": "Movie"}, episode("e2", "A", 10)]
    next_up = [episode("n1", "A"), episode("n2", "B")]
    entries = rows.continue_watching(resume, next_up)
    assert [(e.item["Id"], e.next_up) for e in entries] == [("e1", False), ("m1", False), ("n2", True)]


def test_continue_watching_limit():
    next_up = [episode("n{}".format(i), "S{}".format(i)) for i in range(30)]
    assert len(rows.continue_watching([], next_up, limit=20)) == 20


def test_recorded_rows_have_one_card_per_series(fixture):
    entries = rows.continue_watching(fixture("resume"), fixture("next_up"))
    series = [e.item["SeriesId"] for e in entries if e.item.get("Type") == "Episode"]
    assert len(series) == len(set(series))
    flags = [e.next_up for e in entries]
    assert flags == sorted(flags), "in-progress items must come before next-up episodes"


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


def test_hiding_one_card_leaves_the_others():
    film, other = _movie("m1", 500), _movie("m2", 100)
    entries = rows.continue_watching([film, other], [], hidden=dict([rows.hide_key(film)]))
    assert [e.item["Id"] for e in entries] == ["m2"]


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


def test_a_library_left_out_in_ajustes_has_no_tile_and_no_row_on_inicio():
    views = [{"Id": "1", "Name": "01.- Novedades Películas", "CollectionType": "movies"},
             {"Id": "2", "Name": "02.- Películas", "CollectionType": "movies"},
             {"Id": "4", "Name": "04.- Series", "CollectionType": "tvshows"}]
    assert [library.id for library in rows.shown_libraries(views, ["2"])] == ["1", "4"]
    assert [library.id for library in rows.shown_libraries(views, [])] == ["1", "2", "4"]
