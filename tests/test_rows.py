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
