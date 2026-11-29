"""Pelis and Series: the libraries of a section, their rows and the library grid."""

import pytest

from conftest import fake_image_url
from kodyfin import present, rows


def test_sections_split_the_libraries_in_server_order(fixture):
    movies = rows.libraries_of(fixture("views"), "movies")
    shows = rows.libraries_of(fixture("views"), "shows")
    # Estrenos cine is hidden (rows.HIDDEN_LIBRARIES): the user never watches its copies
    assert [lib.name for lib in movies][:3] == ["Novedades Películas", "Películas", "Películas Infantil"]
    assert [lib.name for lib in shows] == ["Series", "Miniseries", "Series infantiles", "Series Anime",
                                           "Documental Series"]
    assert rows.libraries_of(fixture("views"), "music") == []


def test_sort_params():
    # Date added: when a film arrived, and when a series got its newest episode
    assert rows.sort_params("added", "movies") == ("DateCreated,SortName", "Descending,Ascending")
    assert rows.sort_params("added", "shows") == ("DateLastContentAdded,SortName", "Descending,Ascending")
    assert rows.sort_params("title", "shows") == ("SortName", "Ascending")
    assert rows.sort_params("rating", "movies") == ("CommunityRating,SortName", "Descending,Ascending")
    assert rows.sort_params("nonsense", "shows") == rows.sort_params("added", "shows")
    assert rows.sort_params(None, "movies") == rows.sort_params("added", "movies")


@pytest.mark.parametrize("have, shown, total, needed", [
    (0, 120, None, (0, 120)),      # a new grid: its first page, and the total comes with it
    (120, 240, 802, (120, 120)),   # one more page
    (240, 360, 300, (240, 60)),    # the last page is short
    (300, 420, 300, None),         # everything is there
    (120, 120, 802, None),
    (5, 120, 5, None),             # a library smaller than a page
])
def test_grid_pages(have, shown, total, needed):
    assert rows.missing(have, shown, total) == needed



def test_counts_group_thousands(spanish):
    assert present.count_text(6690, spanish) == "6.690"
    assert present.count_text(802, spanish) == "802"
    assert present.count_text(6690, present.Texts()) == "6,690"


def test_library_meta(spanish):
    assert present.library_meta("movies", 6690, spanish) == "6.690 películas"
    assert present.library_meta("movies", 1, spanish) == "1 película"
    assert present.library_meta("shows", 655, spanish) == "655 series"
    assert present.library_meta("shows", 1, spanish) == "1 serie"


def test_series_card(fixture, spanish):
    item = dict(fixture("library_shows")[0], Name="Orilla Norte (2018)", ProductionYear=2018, Status="Ended",
                EndDate="2021-05-02T00:00:00.0000000Z", Genres=["Drama", "Crimen", "Misterio"])
    card = present.card(item, spanish, fake_image_url)
    assert card.kind == "series"
    assert card.chip == "Serie"
    assert card.title == "Orilla Norte"
    # Its years and up to two genres: not the length of an episode
    assert card.meta == "Serie · 2018 – 2021 · Drama · Crimen"
    assert card.percent == 0 and card.remaining == "" and not card.is4k


def test_recorded_library_rows_make_cards(fixture, spanish):
    for name, kind in (("library_movies", "movie"), ("library_shows", "series")):
        cards = [present.card(item, spanish, fake_image_url) for item in fixture(name)]
        assert len(cards) == 20
        assert {card.kind for card in cards} == {kind}
        assert all(card.art.get("poster") for card in cards)
        assert all(card.meta.startswith("Película" if kind == "movie" else "Serie") for card in cards)


def test_grid_posters_get_the_4k_badge_without_streams(spanish):
    # The grid asks for Width and Height instead of every stream
    item = {"Id": "m", "Type": "Movie", "Name": "Lince", "Width": 3840, "Height": 1600, "ImageTags": {"Primary": "p"}}
    assert present.card(item, spanish, fake_image_url).is4k
    assert not present.card(dict(item, Width=1920, Height=800), spanish, fake_image_url).is4k
