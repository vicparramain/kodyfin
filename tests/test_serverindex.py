import datetime

import pytest

from kodyfin import duplicates, grid, serverindex
from kodyfin.serverindex import ServerIndex, open_ready, stamp

DAY = datetime.timedelta(days=1)
START = datetime.datetime(2026, 11, 1, 10, 0, 0)


class FakeServer(object):
    """A Jellyfin server in memory, answering the calls the index makes as /Items would:
    oldest first, minDateLastSaved, is4K, startIndex and limit. Logs every call."""

    base = "fake-server"
    user_id = "user-1"

    def __init__(self):
        self.libraries = []  # view dicts, in server order
        self.items = {}  # view id -> {item id: item with private _saved and _4k}
        self.calls = []

    def library(self, view_id, name, collection="movies"):
        self.libraries.append({"Id": view_id, "Name": name, "CollectionType": collection})
        self.items[view_id] = {}

    def add(self, view_id, item_id, saved=START - 30 * DAY, is4k=False, **fields):
        kind = "Movie" if self._collection(view_id) == "movies" else "Series"
        item = {"Id": item_id, "Type": kind, "Name": "Title " + item_id, "ProductionYear": 2020,
                "DateCreated": "2025-01-01T00:00:{:02d}.0000000Z".format(len(self.items[view_id]) % 60),
                "ProviderIds": {"Tmdb": "tmdb-" + item_id}}
        item.update(fields)
        item.update(_saved=stamp(saved), _4k=is4k)
        self.items[view_id][item_id] = item
        return item

    def change(self, view_id, item_id, saved, **fields):
        self.items[view_id][item_id].update(fields, _saved=stamp(saved))

    def remove(self, view_id, item_id):
        del self.items[view_id][item_id]

    def _collection(self, view_id):
        return next(view["CollectionType"] for view in self.libraries if view["Id"] == view_id)

    def _select(self, view_id, item_type, since=None, only_4k=False):
        found = [item for item in self.items[view_id].values() if item["Type"] == item_type]
        if since:
            found = [item for item in found if item["_saved"] >= since]
        if only_4k:
            found = [item for item in found if item["_4k"]]
        return sorted(found, key=lambda item: (item["DateCreated"], item["Name"]))

    # The client's interface
    def views(self):
        self.calls.append(("views",))
        return list(self.libraries)

    def library_page(self, parent_id, item_type, start=0, limit=500, since=None, only_4k=False):
        self.calls.append(("4k" if only_4k else "page", parent_id, start, since))
        page = self._select(parent_id, item_type, since, only_4k)[start:start + limit]
        public = ("Id", "Type", "Name") if only_4k else ("Id", "Type", "Name", "ProductionYear", "DateCreated",
                                                          "ProviderIds", "Genres", "CommunityRating",
                                                          "DateLastMediaAdded")
        return [{key: item[key] for key in public if key in item} for item in page]

    def library_count(self, parent_id, item_type):
        self.calls.append(("count", parent_id))
        return len(self._select(parent_id, item_type))

    def take_calls(self):
        calls, self.calls = self.calls, []
        return calls


@pytest.fixture
def server():
    fake = FakeServer()
    fake.library("pelis", "01.- Películas")
    fake.library("series", "04.- Series", "tvshows")
    return fake


@pytest.fixture
def path(tmp_path):
    return str(tmp_path / serverindex.FILENAME)


def sync(path, server, now, pause=None):
    with ServerIndex(path) as index:
        return index.sync(server, now=now, pause=pause)


def is_ready(path, client=None):
    index = open_ready(path, client)
    if index is None:
        return False
    index.close()
    return True


def stored(path):
    with ServerIndex(path) as index:
        return {row[0]: row[1:] for row in index.db.execute("SELECT id, library, tmdb, is4k FROM items")}


def test_first_sync_reads_every_library_whole_in_pages_of_500(server, path):
    for number in range(1200):
        server.add("pelis", "m{:04d}".format(number), is4k=number % 100 == 0)
    server.add("series", "s1")
    summary = sync(path, server, START)

    assert summary.complete and summary.built == ["Películas", "Series"] and summary.updated == []
    pages = [call for call in server.take_calls() if call[0] == "page"]
    assert pages == [("page", "pelis", 0, None), ("page", "pelis", 500, None), ("page", "pelis", 1000, None),
                     ("page", "series", 0, None)]
    items = stored(path)
    assert len(items) == 1201 and items["s1"] == ("series", "tmdb-s1", 0)
    assert sorted(item_id for item_id, row in items.items() if row[2]) == ["m{:04d}".format(n) for n in
                                                                        range(0, 1200, 100)]
    assert summary.items == 1201 and summary.requests == 1 + 4 + 1  # views, pages, one is4K page


def test_series_libraries_skip_the_4k_query(server, path):
    server.add("series", "s1")
    sync(path, server, START)
    assert not [call for call in server.take_calls() if call[0] == "4k" and call[1] == "series"]


def test_the_next_day_asks_only_for_what_changed(server, path):
    server.add("pelis", "old")
    server.add("pelis", "fixed")
    server.add("series", "s1")
    sync(path, server, START)
    server.take_calls()

    server.change("pelis", "fixed", START + datetime.timedelta(hours=3), ProviderIds={"Tmdb": "new-id"})
    server.add("pelis", "added", saved=START + DAY - datetime.timedelta(hours=1), is4k=True)
    summary = sync(path, server, START + DAY)

    since = stamp(START - DAY)  # the last sync, a day early
    calls = server.take_calls()
    assert ("page", "pelis", 0, since) in calls and ("page", "series", 0, since) in calls
    assert not [call for call in calls if call[0] == "page" and call[3] is None]  # nothing read whole
    assert ("4k", "pelis", 0, since) in calls
    assert summary.updated == ["Películas", "Series"] and summary.built == []
    items = stored(path)
    assert items["fixed"][1] == "new-id" and items["added"] == ("pelis", "tmdb-added", 1)
    assert items["old"] == ("pelis", "tmdb-old", 0)


def test_a_quiet_day_costs_one_small_page_and_one_count_per_library(server, path):
    server.add("pelis", "m1")
    server.add("series", "s1")
    sync(path, server, START)
    server.take_calls()
    summary = sync(path, server, START + DAY)
    calls = server.take_calls()
    assert [call[0] for call in calls] == ["views", "page", "count", "page", "count"]
    assert summary.requests == 5 and summary.items == 0


def test_a_library_is_read_whole_again_after_seven_days(server, path):
    server.add("pelis", "m1")
    server.add("series", "s1")
    sync(path, server, START)
    for day in range(1, 8):
        assert sync(path, server, START + day * DAY).built == [], day
    server.take_calls()
    assert sync(path, server, START + 7 * DAY + datetime.timedelta(minutes=1)).built == ["Películas", "Series"]
    assert ("page", "pelis", 0, None) in server.take_calls()
    # and the clock starts again from that rebuild
    assert sync(path, server, START + 8 * DAY).built == []


def test_a_deletion_shows_in_the_count_and_rebuilds_that_library_only(server, path):
    server.add("pelis", "kept")
    server.add("pelis", "deleted")
    server.add("series", "s1")
    sync(path, server, START)
    server.remove("pelis", "deleted")
    summary = sync(path, server, START + DAY)
    assert summary.built == ["Películas"] and summary.updated == ["Series"]
    assert set(stored(path)) == {"kept", "s1"}


def test_a_new_4k_file_and_a_lost_4k_file_change_the_flag(server, path):
    server.add("pelis", "upgraded")
    server.add("pelis", "downgraded", is4k=True)
    sync(path, server, START)
    assert stored(path)["downgraded"][2] == 1
    later = START + DAY
    server.change("pelis", "upgraded", later - datetime.timedelta(hours=1), _4k=True)
    server.change("pelis", "downgraded", later - datetime.timedelta(hours=1), _4k=False)
    sync(path, server, later)
    items = stored(path)
    assert items["upgraded"][2] == 1 and items["downgraded"][2] == 0


def test_libraries_that_appear_or_go(server, path):
    server.add("pelis", "m1")
    server.add("series", "s1")
    sync(path, server, START)
    server.library("anime", "10.- Películas Anime")
    server.add("anime", "a1")
    server.libraries = [view for view in server.libraries if view["Id"] != "series"]
    summary = sync(path, server, START + DAY)
    assert summary.built == ["Películas Anime"] and summary.updated == ["Películas"]
    assert set(stored(path)) == {"m1", "a1"}


def test_another_server_or_user_starts_from_nothing(server, path):
    server.add("pelis", "m1")
    sync(path, server, START)
    other = FakeServer()
    other.user_id = "user-2"
    other.library("pelis", "01.- Películas")
    other.add("pelis", "z1")
    assert sync(path, other, START + DAY).built == ["Películas"]
    assert set(stored(path)) == {"z1"}


def test_closing_kodi_stops_the_sync_and_the_next_one_goes_on(server, path):
    server.add("pelis", "m1")
    server.add("series", "s1")
    def pause():  # Kodi closes once the first library is in
        return len([call for call in server.calls if call[0] == "4k"]) > 0
    summary = sync(path, server, START, pause)
    assert not summary.complete and summary.built == ["Películas"]
    assert not is_ready(path)  # the first build is not whole yet
    server.take_calls()
    summary = sync(path, server, START + datetime.timedelta(minutes=5))
    assert summary.complete and summary.built == ["Series"] and summary.updated == ["Películas"]
    assert is_ready(path)


def test_readers_wait_for_a_whole_index_of_their_own_server(server, path, tmp_path):
    assert not is_ready(path)  # no file
    assert not (tmp_path / serverindex.FILENAME).exists()  # and the reader made none
    server.add("pelis", "m1")
    sync(path, server, START)
    assert is_ready(path, server)
    other = FakeServer()
    other.user_id = "user-2"
    assert not is_ready(path, other)
    with open(path, "wb") as broken:
        broken.write(b"not a database")
    assert not is_ready(path)
    # It is only a cache: the service starts it again.
    assert sync(path, server, START + DAY).built == ["Películas", "Series"]
    assert is_ready(path)


def test_lookups_after_a_sync(server, path):
    server.library("k4", "08.- Películas 4K")
    server.add("pelis", "hd", ProviderIds={"Tmdb": "1001"})
    server.add("k4", "uhd", is4k=True, ProviderIds={"Tmdb": "1001"})
    server.add("pelis", "solo", ProviderIds={"Tmdb": "1002"})
    sync(path, server, START)
    with open_ready(path, server) as index:
        assert index.keys(["hd", "uhd", "unknown"]) == {"hd": "Movie:tmdb:1001", "uhd": "Movie:tmdb:1001"}
        assert index.groups_4k(["Movie:tmdb:1001", "Movie:tmdb:1002"]) == {"Movie:tmdb:1001"}
        assert index.group_ids("hd") == ["uhd", "hd"]
        assert index.default_version("hd") == "uhd"
        assert index.default_version("solo") == "solo"
        assert index.group_ids("unknown") == ["unknown"] and index.default_version("unknown") == "unknown"
        # Watched in 4K: the HD copy follows; a film alone or unknown brings nothing
        assert index.unwatched_copies(["uhd", "solo", "unknown"]) == [("hd", "uhd")]
        assert index.unwatched_copies(["uhd", "hd"]) == []


def test_recorded_rows_after_a_sync(fixture, path):
    """Novedades holds the 1080p copy of the newest 4K film: its card gets the 4K badge."""
    views = fixture("views")
    novedades = next(view for view in views if view["CollectionType"] == "movies")
    k4 = next(view for view in views if "4K" in view["Name"])
    pelis = [view for view in views if view["CollectionType"] == "movies"][1]
    server = FakeServer()
    for view in (novedades, pelis, k4):
        server.library(view["Id"], view["Name"])
    film = fixture("movie")
    for view, items in ((novedades, fixture("latest_movies")), (pelis, fixture("similar")), (k4, [film])):
        for item in items:
            if item["Id"] not in server.items[view["Id"]]:
                server.add(view["Id"], item["Id"], is4k=duplicates.is_4k(item), Name=item["Name"],
                           ProductionYear=item.get("ProductionYear"), ProviderIds=item.get("ProviderIds") or {})
    sync(path, server, START)

    latest = fixture("latest_movies")
    with open_ready(path, server) as index:
        keys = index.keys(item["Id"] for item in latest)
        kept = duplicates.drop_duplicates(latest, key=lambda item: keys[item["Id"]],
                                          groups_4k=index.groups_4k(keys.values()))
        assert [item["Id"] for item, _ in kept] == [item["Id"] for item in latest]
        assert [position for position, (_, flag) in enumerate(kept) if flag] == [1]
        assert index.default_version(latest[1]["Id"]) == film["Id"]


def test_last_sync_is_when_the_last_complete_sync_ended(server, path):
    with ServerIndex(path) as index:
        assert index.last_sync() is None  # never synced
    server.add("pelis", "m1")
    sync(path, server, START)
    with ServerIndex(path) as index:
        assert index.last_sync() == START


def test_a_file_of_the_previous_layout_is_due_at_once(server, path):
    """An update that changes the tables must not wait a day for the sync that rebuilds them."""
    server.add("pelis", "m1")
    sync(path, server, START)
    with ServerIndex(path) as index:
        index.db.execute("PRAGMA user_version = {}".format(serverindex.SCHEMA - 1))
    reader = ServerIndex(path, create=False)
    assert reader.last_sync() is None and not reader.ready()
    reader.close()
    assert sync(path, server, START + DAY).built == ["Películas", "Series"]


def test_genres_and_ratings_are_kept(server, path):
    server.add("pelis", "m1", Genres=["Acción", "Drama"], CommunityRating=7.4)
    server.add("pelis", "m2")
    sync(path, server, START)
    with ServerIndex(path) as index:
        rows = {row[0]: row for row in index.catalog()}
    assert serverindex.genre_list(rows["m1"][9]) == ["Acción", "Drama"] and rows["m1"][10] == 7.4
    assert rows["m2"][9] == "" and rows["m2"][10] is None
    assert serverindex.genre_text(["Acción", "", "Drama"]) == "|Acción|Drama|"


def test_the_copies_of_a_library_or_of_a_genre_for_the_grids(server, path):
    server.library("k4", "08.- Películas 4K")
    server.library("estrenos", "03.- Estrenos cine")
    # One film in two libraries, the 4K copy newer; one only in a hidden library; one of another genre
    server.add("pelis", "hd", ProviderIds={"Tmdb": "1"}, Genres=["Acción"], CommunityRating=7.0,
               DateCreated="2025-01-01T00:00:00.0000000Z")
    server.add("k4", "uhd", is4k=True, ProviderIds={"Tmdb": "1"}, Genres=["Acción", "Aventura"],
               CommunityRating=7.2, DateCreated="2025-06-01T00:00:00.0000000Z")
    server.add("estrenos", "cam", ProviderIds={"Tmdb": "2"}, Genres=["Acción"])
    server.add("pelis", "solo", ProviderIds={"Tmdb": "3"}, Genres=["Action & Adventure"])
    server.add("pelis", "other", ProviderIds={"Tmdb": "4"}, Genres=["Comedia"])
    server.add("series", "show", Genres=["Acción"])
    sync(path, server, START)
    with ServerIndex(path) as index:
        assert sorted(row[0] for row in index.grid_copies("Movie", library="pelis")) == ["hd", "other", "solo"]
        assert index.grid_copies("Series", library="pelis") == []
        # Every copy, in any library, of the titles one copy of which has the genre
        action = index.grid_copies("Movie", raw_genres=["Acción", "Action & Adventure"])
        assert sorted(row[0] for row in action) == ["cam", "hd", "solo", "uhd"]
        assert sorted(row[0] for row in index.grid_copies("Movie", raw_genres=["Aventura"])) == ["hd", "uhd"]
        assert [row[0] for row in index.grid_copies("Series", raw_genres=["Acción"])] == ["show"]
        assert index.grid_copies("Movie", raw_genres=[]) == [] and index.grid_copies("Movie", raw_genres=["Western"]) == []
        # Every copy of every library (the rail's Películas): a film in two libraries once, a hidden
        # library's left out, its 4K copy shown
        every = index.grid_copies("Movie", every=True)
        assert sorted(row[0] for row in every) == ["cam", "hd", "other", "solo", "uhd"]
        assert [row[0] for row in index.grid_copies("Series", every=True)] == ["show"]
        assert sorted((title.id, title.is4k) for title in grid.titles(every, hidden={"estrenos"})) == [
            ("other", False), ("solo", False), ("uhd", True)]
        # Anime and Documentales: a title whose copy is in a library named so, or carries the genre
        rows_of = [("a1", "anime-lib", 0, "", "A", 2020, None, "g1", "|Animación|"),
                   ("a2", "pelis", 0, "", "A", 2020, None, "g1", "|Animación|"),  # g1's other copy
                   ("c1", "infantil", 0, "", "C", 2020, None, "g2", "|Animación|Familia|"),  # a cartoon
                   ("s1", "series", 0, "", "S", 2020, None, "g3", "|Anime|Acción|"),
                   ("d1", "pelis", 0, "", "D", 2020, None, "g4", "|Documental|"),
                   ("d2", "doc-lib", 0, "", "E", 2020, None, "g5", "|Historia|")]
        assert grid.category_groups(rows_of, "anime", {"anime-lib"}) == {"g1", "g3"}
        assert grid.category_groups(rows_of, "docs", {"doc-lib"}) == {"g4", "g5"}
        # Ajustes takes Películas 4K out of Películas (grid_left_out, joined to the hidden): its film still
        # shows, once, from the other library's copy; switched back on, from the 4K one again
        assert sorted((title.id, title.is4k) for title in grid.titles(every, hidden={"estrenos", "k4"})) == [
            ("hd", False), ("other", False), ("solo", False)]
        assert index.raw_genres("Movie") == {"Acción", "Aventura", "Action & Adventure", "Comedia"}
        assert index.raw_genres("Series") == {"Acción"}
        found = grid.titles(action, hidden={"estrenos"}, genre="Acción")
        assert sorted((title.id, title.is4k, title.added, title.rating) for title in found) == [
            ("solo", False, server.items["pelis"]["solo"]["DateCreated"], None),
            ("uhd", True, "2025-06-01T00:00:00.0000000Z", 7.2)]


def test_a_library_counts_titles_as_its_grid_does(server, path):
    server.library("k4", "08.- Películas 4K")
    server.add("pelis", "hd", ProviderIds={"Tmdb": "1"})
    server.add("pelis", "hd-again", ProviderIds={"Tmdb": "1"})  # two copies in one library: one card
    server.add("pelis", "other", ProviderIds={"Tmdb": "2"})
    server.add("k4", "uhd", is4k=True, ProviderIds={"Tmdb": "1"})
    server.add("series", "show")
    sync(path, server, START)
    with ServerIndex(path) as index:
        counts = index.title_counts()
        assert counts == {"pelis": 2, "k4": 1, "series": 1}
        assert counts["pelis"] == len(grid.titles(index.grid_copies("Movie", library="pelis")))


def test_a_series_is_as_new_as_its_newest_episode(server, path):
    """The grids sort series by date added as the server does: by their newest episode."""
    server.add("series", "old", DateCreated="2020-01-01T00:00:00.0000000Z",
               DateLastMediaAdded="2026-10-30T00:00:00.0000000Z")
    server.add("series", "plain", DateCreated="2021-01-01T00:00:00.0000000Z")
    server.add("pelis", "film", DateCreated="2024-01-01T00:00:00.0000000Z",
               DateLastMediaAdded="2026-10-30T00:00:00.0000000Z")
    sync(path, server, START)
    with ServerIndex(path) as index:
        added = {row[0]: row[3] for row in index.grid_copies("Series", library="series")}
        assert added == {"old": "2026-10-30T00:00:00.0000000Z", "plain": "2021-01-01T00:00:00.0000000Z"}
        assert index.grid_copies("Movie", library="pelis")[0][3] == "2024-01-01T00:00:00.0000000Z"


def test_an_index_from_before_series_dates_reads_series_whole_once(server, path):
    server.add("pelis", "m1")
    server.add("series", "s1")
    sync(path, server, START)
    with ServerIndex(path) as index:  # as an index made before series had their newest episode's date
        index.db.execute("DELETE FROM meta WHERE key = ?", (serverindex.SERIES_DATES,))
        index.db.commit()
    assert is_ready(path)  # readers keep it meanwhile
    server.take_calls()
    summary = sync(path, server, START + DAY)
    assert summary.built == ["Series"] and summary.updated == ["Películas"]
    assert sync(path, server, START + 2 * DAY).built == []


def test_a_persons_titles_are_found_by_type_and_tmdb_id(server, path):
    server.library("k4", "08.- Películas 4K")
    server.library("estrenos", "03.- Estrenos cine")
    # One film in two libraries (the 4K copy newer), one only in a hidden library, one series
    # whose TMDb number is also a film's: TMDb numbers films and series apart
    server.add("pelis", "hd", ProviderIds={"Tmdb": "603"}, DateCreated="2025-01-01T00:00:00.0000000Z")
    server.add("k4", "uhd", is4k=True, ProviderIds={"Tmdb": "603"}, DateCreated="2025-06-01T00:00:00.0000000Z")
    server.add("estrenos", "cam", ProviderIds={"Tmdb": "604"})
    server.add("series", "show", ProviderIds={"Tmdb": "603"})
    server.add("pelis", "other", ProviderIds={"Tmdb": "1"})
    sync(path, server, START)
    pairs = [("Movie", "603"), ("Movie", "604"), ("Series", "603"), ("Series", "999"), ("Movie", None)]
    with ServerIndex(path) as index:
        assert index.tmdb_titles(pairs, hidden_libraries={"estrenos"}) == {
            ("Movie", "603"): serverindex.Found("uhd", True),
            ("Series", "603"): serverindex.Found("show", False),
        }
        # Without hidden libraries the cinema copy counts
        assert index.tmdb_titles(pairs)[("Movie", "604")] == serverindex.Found("cam", False)
        assert index.tmdb_titles([]) == {}
        # The lookup goes through the index on (type, tmdb), which the service creates
        plan = " ".join(row[-1] for row in index.db.execute(
            "EXPLAIN QUERY PLAN SELECT id FROM items WHERE type = 'Movie' AND tmdb IN ('603', '604')"))
        assert "items_tmdb" in plan


def test_trakt_finds_every_copy_by_any_of_its_ids_and_when_the_newest_arrived(server, path):
    """Trakt to Jellyfin: the copies of a film or series that share one of Trakt's ids, and the
    latest arrival among them, which moves when a series gets an episode."""
    server.library("k4", "08.- Películas 4K")
    server.add("pelis", "hd", ProviderIds={"Tmdb": "603", "Imdb": "tt0133093"},
               DateCreated="2025-01-01T00:00:00.0000000Z")
    server.add("k4", "uhd", ProviderIds={"Imdb": "tt0133093"}, DateCreated="2025-06-01T00:00:00.0000000Z")
    server.add("series", "show", ProviderIds={"Tvdb": "81189", "Tmdb": "603"},
               DateLastMediaAdded="2026-10-30T00:00:00.0000000Z")
    sync(path, server, START)
    with ServerIndex(path) as index:
        assert sorted(index.by_ids("Movie", {"tmdb": "603", "imdb": "TT0133093"})) == ["hd", "uhd"]
        assert index.by_ids("Series", {"tvdb": 81189}) == ["show"]
        assert index.by_ids("Movie", {"tvdb": "81189"}) == [] and index.by_ids("Movie", {}) == []
        assert index.newest(["hd", "uhd"]) == "2025-06-01T00:00:00.0000000Z"
        assert index.newest(["show"]) == "2026-10-30T00:00:00.0000000Z" and index.newest([]) == ""
    server.change("series", "show", START + DAY, DateLastMediaAdded="2026-11-01T12:00:00.0000000Z")
    sync(path, server, START + DAY)
    with ServerIndex(path) as index:
        assert index.newest(["show"]) == "2026-11-01T12:00:00.0000000Z"


def test_an_index_of_the_previous_release_gets_the_tmdb_index_and_keeps_its_rows(server, path):
    server.add("pelis", "m1", ProviderIds={"Tmdb": "7"})
    sync(path, server, START)
    with ServerIndex(path) as index:
        index.db.execute("DROP INDEX items_tmdb")
    assert open_ready(path, server) is not None  # readers find the titles without it, only slower
    reader = open_ready(path, server)
    assert reader.tmdb_titles([("Movie", "7")]) == {("Movie", "7"): serverindex.Found("m1", False)}
    reader.close()
    with ServerIndex(path) as index:  # the service opens it to write
        names = {row[1] for row in index.db.execute("PRAGMA index_list(items)")}
        assert "items_tmdb" in names and index.ready(server)
