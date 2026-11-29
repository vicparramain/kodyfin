"""The library and genre grids (kodyfin.grid): one card per title, the filters and their counts,
the sorts, the jump by letter and the remembered sort."""

import pytest

from kodyfin import grid, serverindex


def copy(item_id, library="pelis", is4k=False, added="2025-01-01T00:00:00Z", name=None, year=2020, rating=7.0,
         group=None, genres=("Drama",)):
    """A row of ServerIndex.grid_copies: one copy of a title."""
    return (item_id, library, int(is4k), added, name or "Title " + item_id, year, rating,
            group or "Movie:tmdb:" + item_id, serverindex.genre_text(genres))


def ids(found):
    return [title.id for title in found]


# ----- names and letters ------------------------------------------------------------------------

@pytest.mark.parametrize("name, key, letter", [
    ("¡Vámonos, Peña!", "vamonos, pena!", "V"),
    ("Ñandú", "nandu", "N"),
    ("Érase una vez", "erase una vez", "E"),
    ("El Padrino", "padrino", "P"),
    ("The Batman", "batman", "B"),
    ("Los Otros", "otros", "O"),
    ("Las chicas del cable", "chicas del cable", "C"),
    ("La La Land", "la land", "L"),  # one article only
    ("Lo imposible", "imposible", "I"),
    ("Un lugar tranquilo", "lugar tranquilo", "L"),
    ("Una pastelería en Tokio", "pasteleria en tokio", "P"),
    ("Unos días para recordar", "dias para recordar", "D"),
    ("Unas vacaciones de muerte", "vacaciones de muerte", "V"),
    ("A todo gas", "todo gas", "T"),
    ("An American Pickle", "american pickle", "A"),
    ("EL ÚLTIMO DUELO", "ultimo duelo", "U"),  # whatever the case and accents
    ("El ¡Ay, Carmela!", "ay, carmela!", "A"),
    ("Elio", "elio", "E"),  # a word that only starts like an article
    ("A.I. Inteligencia artificial", "a.i. inteligencia artificial", "A"),
    ("The", "the", "T"),  # an article alone stays
    ("El 47", "47", "#"),
    ("2001: Una odisea del espacio", "2001: una odisea del espacio", "#"),
    ("...y de repente", "y de repente", "Y"),
    ("Экипаж", "экипаж", "#"),
    ("", "", "#"),
    (None, "", "#"),
])
def test_where_a_title_is_filed(name, key, letter):
    assert grid.order_key(name) == key
    assert grid.letter_of(key) == letter


def test_articles_are_passed_over_in_the_order_and_the_letters_but_the_name_stays():
    rows = [copy("p", name="El Padrino"), copy("b", name="The Batman"), copy("o", name="Ocho apellidos"),
            copy("r", name="Rocky"), copy("e", name="Eloísa está debajo de un almendro")]
    found = grid.ordered(grid.titles(rows), "title")
    assert ids(found) == ["b", "e", "o", "p", "r"]
    assert grid.first_positions(found) == {"B": 0, "E": 1, "O": 2, "P": 3, "R": 4}
    assert found[3].name == "El Padrino" and found[3].letter == "P"


def test_the_letters_run_from_hash_to_z():
    assert grid.LETTERS == "#ABCDEFGHIJKLMNOPQRSTUVWXYZ" and len(grid.LETTERS) == 27


# ----- one card per title -------------------------------------------------------------------------

def test_copies_of_one_title_are_one_card_with_the_best_copy():
    rows = [copy("hd", group="Movie:tmdb:1", added="2025-01-01T00:00:00Z", rating=7.0, genres=("Action & Adventure",)),
            copy("uhd", group="Movie:tmdb:1", is4k=True, added="2025-06-01T00:00:00Z", rating=7.4,
                 genres=("Acción", "Aventura")),
            copy("solo")]
    found = {title.key: title for title in grid.titles(rows)}
    assert len(found) == 2
    film = found["Movie:tmdb:1"]
    assert film.id == "uhd" and film.is4k and film.added == "2025-06-01T00:00:00Z" and film.rating == 7.4
    assert film.genres == {"Acción", "Aventura"}  # the server's English name merged into the Spanish one
    assert not found["Movie:tmdb:solo"].is4k


def test_a_library_card_is_4k_when_a_copy_elsewhere_is():
    found = grid.titles([copy("hd"), copy("other")], groups_4k={"Movie:tmdb:hd"})
    assert {title.id: title.is4k for title in found} == {"hd": True, "other": False}


def test_hidden_libraries_give_no_card_and_no_copy():
    rows = [copy("cam", library="estrenos"), copy("both-hidden", library="estrenos", group="Movie:tmdb:2"),
            copy("both", group="Movie:tmdb:2")]
    assert ids(grid.titles(rows, hidden={"estrenos"})) == ["both"]


def test_a_genre_grid_keeps_the_titles_of_its_genre():
    rows = [copy("a", genres=("Comedy",)), copy("b", genres=("Drama",)), copy("c", genres=("Comedia", "Drama"))]
    assert sorted(ids(grid.titles(rows, genre="Comedia"))) == ["a", "c"]


def test_the_shown_copy_names_the_card():
    rows = [copy("hd", group="g", name="Dune", year=2021), copy("uhd", group="g", is4k=True, name="Dune (2021)",
                                                               year=None)]
    title = grid.titles(rows)[0]
    assert (title.id, title.name, title.year, title.letter) == ("uhd", "Dune (2021)", 2021, "D")


# ----- filters and counts -------------------------------------------------------------------------

@pytest.fixture
def library():
    """Five films: two watched, two 4K, comedies and dramas."""
    rows = [copy("a", name="Alfa", genres=("Comedia",), is4k=True, added="2025-05-01T00:00:00Z", year=2001, rating=6.1),
            copy("b", name="Bravo", genres=("Comedia", "Romance"), added="2025-04-01T00:00:00Z", year=2019, rating=None),
            copy("c", name="charlie", genres=("Drama",), is4k=True, added="2025-03-01T00:00:00Z", year=2019, rating=8.2),
            copy("d", name="Delta", genres=("Drama", "Comedy"), added="2025-06-01T00:00:00Z", year=None, rating=7.0),
            copy("e", name="Eco", genres=("Romántica",), added="2025-02-01T00:00:00Z", year=1999, rating=7.0)]
    return grid.titles(rows)


def test_each_filter_and_all_of_them(library):
    played = {"a", "d"}
    assert sorted(ids(grid.matching(library, unwatched=True, played=played))) == ["b", "c", "e"]
    assert sorted(ids(grid.matching(library, uhd=True))) == ["a", "c"]
    assert sorted(ids(grid.matching(library, genre="Comedia"))) == ["a", "b", "d"]
    assert ids(grid.matching(library, unwatched=True, uhd=True, genre="Drama", played=played)) == ["c"]
    assert len(grid.matching(library)) == 5


def test_genre_counts_follow_the_other_filters(library):
    total, counts = grid.genre_counts(library)
    assert total == 5 and counts == [("Comedia", 3), ("Drama", 2), ("Romance", 2)]
    total, counts = grid.genre_counts(library, unwatched=True, played={"a", "d"})
    assert total == 3 and counts == [("Comedia", 1), ("Drama", 1), ("Romance", 2)]
    # With 4K on, the genres no 4K title has are left out
    assert grid.genre_counts(library, uhd=True) == (2, [("Comedia", 1), ("Drama", 1)])
    # A genre grid leaves its own genre out
    assert grid.genre_counts(library, skip="Comedia")[1] == [("Drama", 2), ("Romance", 2)]


def test_genres_go_in_alphabetical_order_whatever_their_accents():
    rows = [copy(str(n), genres=(name,)) for n, name in enumerate(["Western", "Bélica", "Acción", "Animación"])]
    assert [name for name, _ in grid.genre_counts(grid.titles(rows))[1]] == ["Acción", "Animación", "Bélica",
                                                                              "Western"]


# ----- sorts ----------------------------------------------------------------------------------------

def test_the_four_sorts(library):
    assert ids(grid.ordered(library, "added")) == ["d", "a", "b", "c", "e"]
    assert ids(grid.ordered(library, "title")) == ["a", "b", "c", "d", "e"]  # case left aside
    assert ids(grid.ordered(library, "year")) == ["b", "c", "a", "e", "d"]  # ties by title, no year last
    assert ids(grid.ordered(library, "rating")) == ["c", "d", "e", "a", "b"]  # ties by title, unrated last
    assert ids(grid.ordered(library, "nonsense")) == ids(grid.ordered(library, "added"))


def test_where_each_letter_starts(library):
    rows = [copy("z", name="Zeta"), copy("n", name="2046"), copy("m", name="Matrix")]
    found = grid.ordered(grid.titles(rows) + library, "title")
    assert ids(found) == ["n", "a", "b", "c", "d", "e", "m", "z"]
    assert grid.first_positions(found) == {"#": 0, "A": 1, "B": 2, "C": 3, "D": 4, "E": 5, "M": 6, "Z": 7}


# ----- the state in a grid's URL ----------------------------------------------------------------------

def test_a_url_without_a_sort_takes_the_remembered_one():
    assert grid.parse({}).sort == "added"
    assert grid.parse({}, remembered="title").sort == "title"
    assert grid.parse({"sort": "year"}, remembered="title").sort == "year"
    assert grid.parse({"sort": "bogus"}, remembered="bogus").sort == "added"


def test_filters_and_the_letter_from_a_url():
    state = grid.parse({"unwatched": "1", "uhd": "0", "genre": "Comedia", "at": "m"})
    assert state == grid.State("added", True, False, "Comedia", "M") and state.filtered
    assert grid.parse({"at": "#"}).at == "#"
    assert grid.parse({"at": "ab"}).at == "" and grid.parse({"at": "?"}).at == ""
    assert not grid.parse({"sort": "title"}).filtered


def test_urls_for_each_change_and_one_url_per_state():
    state = grid.State("title", True, False, "Comedia", "M")
    assert grid.query(state) == [("sort", "title"), ("unwatched", "1"), ("genre", "Comedia"), ("at", "M")]
    assert grid.query(state, unwatched=False, at="") == [("sort", "title"), ("genre", "Comedia")]
    assert grid.query(state, uhd=True, at="") == [("sort", "title"), ("unwatched", "1"), ("uhd", "1"),
                                                  ("genre", "Comedia")]
    assert grid.query(state, sort="", at="") == [("unwatched", "1"), ("genre", "Comedia")]
    assert grid.parse(dict(grid.query(state))) == state
    assert grid.key(state) != grid.key(state._replace(at=""))


# ----- the remembered sorts ----------------------------------------------------------------------------

def test_each_library_remembers_its_sort(tmp_path):
    path = str(tmp_path / "profile" / "grid_sorts.json")
    assert grid.remembered_sorts(path) == {}
    grid.remember_sort(path, "lib-1", "title")
    grid.remember_sort(path, "genre:Comedia|movies", "rating")
    grid.remember_sort(path, "lib-1", "bogus")  # ignored
    assert grid.remembered_sorts(path) == {"lib-1": "title", "genre:Comedia|movies": "rating"}
    grid.remember_sort(path, "lib-1", "year")
    assert grid.remembered_sorts(path)["lib-1"] == "year"


def test_a_broken_file_forgets_nothing_else(tmp_path):
    path = tmp_path / "grid_sorts.json"
    path.write_text("{not json", encoding="utf-8")
    assert grid.remembered_sorts(str(path)) == {}
    path.write_text('{"lib-1": "bogus", "lib-2": "rating"}', encoding="utf-8")
    assert grid.remembered_sorts(str(path)) == {"lib-2": "rating"}
