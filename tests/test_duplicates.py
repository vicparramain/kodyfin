from kodyfin import duplicates
from kodyfin.duplicates import Member, drop_duplicates, group_key


def movie(item_id, name="Hielo Fino", year=2024, width=1920, **ids):
    return {"Id": item_id, "Type": "Movie", "Name": name, "ProductionYear": year, "ProviderIds": ids,
            "MediaStreams": [{"Type": "Video", "Width": width, "Height": width * 9 // 16}]}


def test_tmdb_groups_copies_across_libraries_whatever_the_key_case():
    hd = movie("hd", Tmdb="1001", Imdb="tt9000001")
    uhd = movie("uhd", tmdb="1001", width=3840)
    assert group_key(hd) == group_key(uhd) == "Movie:tmdb:1001"


def test_tmdb_wins_over_imdb():
    # Two TMDb ids are two films, even if their IMDb ids agree by mistake.
    assert group_key(movie("a", Tmdb="1", Imdb="tt1")) != group_key(movie("b", Tmdb="2", Imdb="tt1"))


def test_imdb_when_there_is_no_tmdb():
    first = movie("a", Imdb="tt9000001")
    second = movie("b", Imdb="TT9000001", Tmdb="")
    assert group_key(first) == group_key(second) == "Movie:imdb:tt9000001"
    assert group_key(movie("c", Imdb="tt7")) != group_key(first)


def test_title_and_year_when_there_are_no_ids():
    first = movie("a", name="¡Vámonos, Peña! (2020)", year=2020)
    second = movie("b", name="Vamonos Pena", year=2020, Tmdb="0")
    assert group_key(first) == group_key(second) == "Movie:title:vamonos pena:2020"
    assert group_key(movie("c", name="Vamonos Pena", year=2021)) != group_key(first)


def test_a_year_in_the_name_stands_in_for_a_missing_year():
    assert group_key(movie("a", name="Hielo Fino (2024)", year=None)) == group_key(movie("b", year=2024))


def test_no_ids_and_no_year_stay_alone():
    assert group_key(movie("a", year=None)) == "id:a"
    assert group_key(movie("b", year=None)) == "id:b"


def test_types_never_mix():
    # TMDb numbers films and series apart: film 2002 and series 2002 are unrelated.
    series = {"Id": "s", "Type": "Series", "Name": "Hielo Fino", "ProductionYear": 2024,
              "ProviderIds": {"Tmdb": "2002"}}
    assert group_key(series) == "Series:tmdb:2002"
    assert group_key(movie("m", Tmdb="2002")) == "Movie:tmdb:2002"
    episode = {"Id": "e", "Type": "Episode", "ProviderIds": {"Tmdb": "2002"}}
    assert group_key(episode) == "id:e"


def test_one_card_per_group_at_the_first_position():
    row = [movie("a1", Tmdb="1"), movie("b1", Tmdb="2"), movie("a2", Tmdb="1"), movie("c1", Tmdb="3"),
           movie("b2", Tmdb="2")]
    kept = drop_duplicates(row)
    assert [item["Id"] for item, _ in kept] == ["a1", "b1", "c1"]
    assert [flag for _, flag in kept] == [False, False, False]


def test_a_4k_copy_later_in_the_row_marks_the_card():
    row = [movie("hd", Tmdb="1"), movie("other", Tmdb="2"), movie("uhd", Tmdb="1", width=3840)]
    kept = drop_duplicates(row)
    assert [(item["Id"], flag) for item, flag in kept] == [("hd", True), ("other", False)]


def test_a_4k_copy_elsewhere_on_the_server_marks_the_card():
    row = [movie("hd", Tmdb="1"), movie("other", Tmdb="2")]
    kept = drop_duplicates(row, groups_4k={"Movie:tmdb:1"})
    assert [(item["Id"], flag) for item, flag in kept] == [("hd", True), ("other", False)]


def test_stored_keys_and_skipped_groups():
    row = [movie("page-copy", Tmdb="1"), movie("x", Tmdb="2"), movie("y", Tmdb="3")]
    stored = {"x": "Movie:tmdb:3"}  # the index knows x as y's twin

    def key(item):
        return stored.get(item["Id"]) or group_key(item)
    kept = drop_duplicates(row, key=key, skip={"Movie:tmdb:1"})
    assert [item["Id"] for item, _ in kept] == ["x"]


def test_recorded_similar_row_leaves_out_the_page_film(fixture):
    # The newest 4K film's Más como esta starts with its own copy from another library.
    page, similar = fixture("movie"), fixture("similar")
    assert group_key(similar[0]) == group_key(page) and similar[0]["Id"] != page["Id"]
    kept = drop_duplicates(similar, skip={group_key(page)})
    assert [item["Id"] for item, _ in kept] == [item["Id"] for item in similar[1:]]


def test_recorded_rows_keep_every_film_once(fixture):
    for name in ("latest_movies", "similar"):
        items = fixture(name)
        kept = drop_duplicates(items)
        assert len({group_key(item) for item, _ in kept}) == len(kept) == len({group_key(i) for i in items})


def test_the_4k_copy_plays_by_default():
    copies = [Member("hd", "pelis", False, "2025-01-01"), Member("uhd", "4k", True, "2024-01-01")]
    assert duplicates.default_version(copies, preferred="hd") == "uhd"
    assert [m.id for m in duplicates.best_first(copies, preferred="hd")] == ["uhd", "hd"]


def test_between_equals_the_opened_copy_then_the_newest():
    copies = [Member("old", "a", False, "2020-01-01"), Member("new", "b", False, "2025-01-01"),
              Member("opened", "c", False, "2010-01-01")]
    assert duplicates.default_version(copies, preferred="opened") == "opened"
    assert duplicates.default_version(copies) == "new"
    assert duplicates.default_version([], preferred="unknown") == "unknown"
