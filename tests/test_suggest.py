"""Buscar's suggestions (kodyfin.suggest): completions from the local index alone (titles first by their
score, then people and genres), the recent searches kept on the TV, and the index made from the day's
search pool. Titles and people are invented."""

import datetime
import json

from kodyfin import ai, present, searchpool, serverindex, suggest
from kodyfin.discovery import Catalog


def title(name, score, year=None):
    """A title as the pool's columns hold it: its plain name without a year in it (searchpool.Draft)."""
    return (ai.plain(present.clean_title(name, year)[0]), name, str(year or ""), score)


def index(**extra):
    titles = [
        title("Brezo y Ceniza", 0.40), title("Brecha Azul", 0.90), title("El Faro Breve", 0.95),
        title("Bréxida", 0.30), title("Los Breñales", 0.80), title("Brecha Azul (2021)", 0.10, 2021),
        title("Faro", 0.20), title("Faro Norte", 0.70), title("Un faro en la niebla", 0.99),
    ]
    return suggest.Index(titles, **extra)


def texts(found):
    return [one.text for one in found]


def test_titles_complete_the_start_of_a_name_or_of_a_word_without_case_or_accents():
    found = index().complete("BRE")
    # Names that start so, the best scored first, then names with a word that does; "Brecha Azul" once,
    # whatever titles share the name
    assert texts(found) == ["Brecha Azul", "Brezo y Ceniza", "Bréxida", "El Faro Breve", "Los Breñales"]
    assert {one.kind for one in found} == {suggest.TITLE}
    assert texts(index().complete("brena")) == ["Los Breñales"]


def test_a_whole_name_comes_before_the_names_it_starts():
    assert texts(index().complete("faro"))[:3] == ["Faro", "Faro Norte", "Un faro en la niebla"]


def test_nothing_typed_or_nothing_matching_suggests_nothing():
    assert index().complete("") == [] and index().complete("¿?") == []
    assert index().complete("zzz") == []


def test_people_and_genres_follow_the_titles_from_three_letters_and_take_two_places_at_most():
    made = index(people=["Bruno Brezo", "Ana Brezal", "Carla Bremen"], genre_names=["Drama", "Bélica", "Suspense"])
    found = made.complete("bre")
    assert [one.kind for one in found] == [suggest.TITLE, suggest.TITLE, suggest.TITLE, suggest.PERSON,
                                           suggest.PERSON]
    assert texts(found)[3:] == ["Bruno Brezo", "Ana Brezal"]  # by a word's start: the surname
    # Fewer letters: titles only
    assert {one.kind for one in made.complete("br")} == {suggest.TITLE}
    # With few titles, people and genres take the rest
    alone = suggest.Index([title("Bellas", 0.5)], people=["Bela Ruiz"], genre_names=["Bélica"])
    assert [(one.text, one.kind) for one in alone.complete("bel")] == [
        ("Bellas", suggest.TITLE), ("Bela Ruiz", suggest.PERSON), ("Bélica", suggest.GENRE)]


def test_a_genre_is_found_by_the_names_it_goes_by_and_carries_its_grid():
    made = suggest.Index([], genre_names=["Suspense", "Terror", "Película de TV"],
                         genre_grid=lambda name: "shows" if name == "Terror" else "movies")
    assert [(one.text, one.grid) for one in made.complete("thri")] == [("Suspense", "movies")]
    assert [(one.text, one.grid) for one in made.complete("horr")] == [("Terror", "shows")]
    assert made.complete("pelicula de") == []  # left out, as Explorar por género leaves it


def test_a_name_shows_once_whatever_kind_holds_it():
    made = suggest.Index([title("Vera Lobo", 0.9)], people=["Vera Lobo"])
    assert [(one.text, one.kind) for one in made.complete("vera")] == [("Vera Lobo", suggest.TITLE)]


def test_recent_searches_go_first_once_each_five_at_most():
    kept = []
    for text in ("faro", "Brecha azul", "algo de miedo cortito", "FARO ", "vera", "lobos", "río"):
        kept = suggest.remember(kept, text)
    assert kept == ["río", "lobos", "vera", "FARO", "algo de miedo cortito"]
    assert suggest.remember(kept, "  ") == kept
    assert [one.kind for one in suggest.recent(kept)] == [suggest.RECENT] * 5


def test_recent_searches_are_kept_in_a_file_and_cleared(tmp_path):
    path = str(tmp_path / "profile" / suggest.FILENAME)
    assert suggest.read(path) == []
    suggest.write(path, ["faro", "vera"])
    assert suggest.read(path) == ["faro", "vera"]
    with open(path, encoding="utf-8") as stored:
        assert json.load(stored) == ["faro", "vera"]
    suggest.write(path, [])
    assert suggest.read(path) == [] and not (tmp_path / "profile" / suggest.FILENAME).exists()
    (tmp_path / "broken.json").write_text("{not json", encoding="utf-8")
    assert suggest.read(str(tmp_path / "broken.json")) == []


def test_the_people_of_the_history_most_seen_first():
    history = [{"title": "Uno", "directors": ["Dora Ruiz"], "cast": ["Leo Paz", "Mía Sol"]},
               {"title": "Dos", "creators": ["Iván Gil"], "cast": ["Mía Sol"]}]
    assert suggest.people_of(history) == ["Mía Sol", "Dora Ruiz", "Leo Paz", "Iván Gil"]


def copy(item_id, library, kind, name, year, genres, rating=7.0):
    return (item_id, library, kind, name, year, item_id, "2025-01-01T00:00:00.0000000Z", 0,
            "{}:tmdb:{}".format(kind, item_id), serverindex.genre_text(genres), rating)


def test_the_index_of_the_days_pool_holds_the_titles_kodyfin_shows(tmp_path):
    rows = [copy("a1", "pelis", "Movie", "Faro azul: la noche (2019)", None, ["Misterio"], 8.0),
            copy("a2", "oculta", "Movie", "Ceniza oculta", 2020, ["Terror"]),
            copy("a3", "series", "Series", "Faro del norte", 2021, ["Terror"]),
            copy("a4", "series", "Series", "Fargas", 2022, ["Terror"]),
            copy("a5", "pelis", "Movie", "Faroles", 2018, ["Comedia"], 5.0)]
    catalog = Catalog(rows, {"oculta"}, set())
    ai_input = {"profile": {}, "history": [{"title": "Vista", "cast": ["Fara Lupe"], "directors": ["Ceni Zas"]}]}
    draft = searchpool.Draft(catalog, {"oculta"}, set(), ai_input, {}, datetime.date.today(), "server-a")
    path = str(tmp_path / searchpool.FILENAME)
    draft.write(path)
    pool, why = searchpool.load(path, "server-a", {"oculta"})
    assert why == ""
    made = suggest.Index.from_pool(pool)
    assert len(made) == 4  # the hidden library's title is never suggested
    assert "Ceniza oculta" not in texts(made.complete("ceni"))
    assert texts(made.complete("ceni")) == ["Ceni Zas"]
    found = made.complete("far")
    assert set(texts(found)[:4]) == {"Faro azul: la noche", "Faro del norte", "Fargas", "Faroles"}
    assert texts(found)[4:] == ["Fara Lupe"]
    terror = made.complete("terr")
    assert [(one.text, one.kind, one.grid) for one in terror] == [("Terror", suggest.GENRE, "shows")]
