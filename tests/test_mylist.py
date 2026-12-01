"""Mi lista: the favourites in kodyfin's order, its record, and the item menu's and pages' heart."""

import copy

import pytest

from conftest import fake_image_url
from kodyfin import jellyfin, menu, mylist, pages


def film(item_id, **extra):
    item = {"Id": item_id, "Type": "Movie", "Name": item_id, "UserData": {"IsFavorite": True}}
    item.update(extra)
    return item


class FakeApi(object):
    """Answers set_favourite as the server would, and remembers what it was asked."""

    def __init__(self, refuse=()):
        self.calls = []
        self.refuse = set(refuse)

    def set_favourite(self, item_id, favourite=True):
        if item_id in self.refuse:
            raise jellyfin.JellyfinError("DELETE /UserFavoriteItems/{}: HTTP 500".format(item_id), 500)
        self.calls.append((item_id, favourite))


def test_the_last_added_first_then_the_others_in_the_servers_order():
    # The server lists the newest on the server first; kodyfin's dates come before that
    items = [film("new"), film("added-first"), film("elsewhere"), film("added-last"), film("old")]
    records = {"added-first": 100.0, "added-last": 300.0, "elsewhere": 0.0}
    assert [item["Id"] for item in mylist.ordered(items, records)] == [
        "added-last", "added-first", "new", "elsewhere", "old"]
    # Nothing recorded yet: the server's order stands
    assert [item["Id"] for item in mylist.ordered(items, {})] == ["new", "added-first", "elsewhere", "added-last",
                                                                  "old"]


def test_a_whole_listing_syncs_the_record():
    records = {"kept": 200.0, "gone": 100.0}
    assert mylist.synced(records, ["kept", "elsewhere"]) == {"kept": 200.0, "elsewhere": 0.0}
    assert mylist.listed({"elsewhere": 0.0}, "elsewhere")  # known, though without a date
    assert not mylist.listed({}, "elsewhere")


def test_add_and_remove_keep_the_record(tmp_path):
    path = str(tmp_path / "profile" / mylist.FILENAME)
    assert mylist.load(path) == {}
    api = FakeApi()
    mylist.add(api, path, "a", now=100)
    mylist.add(api, path, "b", now=200)
    assert mylist.load(path) == {"a": 100.0, "b": 200.0}
    mylist.remove(api, path, ["a", "a-copy"])  # every copy of the film
    assert api.calls == [("a", True), ("b", True), ("a", False), ("a-copy", False)]
    assert mylist.load(path) == {"b": 200.0}


def test_nothing_is_recorded_when_the_server_says_no(tmp_path):
    path = str(tmp_path / mylist.FILENAME)
    mylist.save(path, {"a": 100.0, "b": 200.0})
    with pytest.raises(jellyfin.JellyfinError):
        mylist.add(FakeApi(refuse=["c"]), path, "c", now=300)
    assert mylist.load(path) == {"a": 100.0, "b": 200.0}
    # Removing two copies when the second fails: the first is out, the record says so
    with pytest.raises(jellyfin.JellyfinError):
        mylist.remove(FakeApi(refuse=["b"]), path, ["a", "b"])
    assert mylist.load(path) == {"b": 200.0}


def test_an_unreadable_record_is_empty(tmp_path):
    path = tmp_path / mylist.FILENAME
    path.write_text("{", encoding="utf-8")
    assert mylist.load(str(path)) == {}
    path.write_text('["a"]', encoding="utf-8")
    assert mylist.load(str(path)) == {}
    path.write_text('{"a": 1, "b": "x"}', encoding="utf-8")
    assert mylist.load(str(path)) == {"a": 1.0}


def test_kinds_and_trimmed_items(fixture):
    assert [mylist.kind_of({"Type": kind}) for kind in ("Movie", "Series", "Episode")] == ["movies", "shows", None]
    item = copy.deepcopy(fixture("latest_movies")[0])
    item["MediaStreams"] = [{"Type": "Audio"}, {"Type": "Video", "Width": 3840, "Height": 1600}, {"Type": "Subtitle"}]
    trimmed = mylist.trim(item)
    assert trimmed["MediaStreams"] == [{"Type": "Video", "Width": 3840, "Height": 1600}]
    assert len(item["MediaStreams"]) == 3  # the listed item stays whole


def test_the_rows_version_changes_with_what_they_show():
    rows = {"movies": {"items": [film("a"), film("b")], "4k": []}, "shows": {"items": [], "4k": []}}
    stamp = mylist.version(rows)
    assert stamp == mylist.version(copy.deepcopy(rows))
    reordered = {"movies": {"items": [film("b"), film("a")], "4k": []}, "shows": rows["shows"]}
    watched = copy.deepcopy(rows)
    watched["movies"]["items"][0]["UserData"]["Played"] = True
    badged = copy.deepcopy(rows)
    badged["movies"]["4k"] = ["b"]
    assert len({stamp, mylist.version(reordered), mylist.version(watched), mylist.version(badged)}) == 4


def test_the_version_covers_every_title_whole_and_what_the_page_adds():
    rows = {"movies": {"items": [film("a"), film("b")], "4k": []}, "shows": {"items": [], "4k": []}}
    extra = (["b"], [["a", ["", ["", ""]]]])
    stamp = mylist.version(rows, extra)
    assert stamp == mylist.version(copy.deepcopy(rows), copy.deepcopy(extra))
    # Anything a card shows: its picture, its plot, its progress; and the dark logos, a series' marks
    changed = []
    for field, value in (("ImageTags", {"Primary": "new"}), ("Overview", "Otra sinopsis"),
                         ("UserData", {"IsFavorite": True, "PlayedPercentage": 40})):
        other = copy.deepcopy(rows)
        other["movies"]["items"][0][field] = value
        changed.append(mylist.version(other, extra))
    changed.append(mylist.version(rows, ([], extra[1])))
    changed.append(mylist.version(rows, (extra[0], [["a", ["Nuevo episodio", ["", ""]]]])))
    assert len({stamp, *changed}) == len(changed) + 1


# ----- the item menu's line and the pages' heart (mockup 37) ---------------------------------

@pytest.fixture
def texts(spanish):
    localised = menu.Texts()
    for name, value in vars(spanish).items():
        setattr(localised, name, value)
    localised.list_add = "Añadir a Mi lista"
    localised.list_remove = "Quitar de Mi lista"
    return localised


def mylist_line(data, texts, **extra):
    return [(o.kind, o.label, o.icon) for o in menu.options(data, texts, **extra) if o.kind in ("list", "unlist")]


def test_a_favourite_offers_to_leave_the_list(fixture, texts):
    item = dict(fixture("similar")[0], UserData={"IsFavorite": True})
    data = menu.read(menu.describe(item, texts))
    assert data["f"] == 1 and menu.list_target(data) == item["Id"]
    assert mylist_line(data, texts) == [("unlist", "Quitar de Mi lista", "heartfull")]
    # The plugin knows better after a change since the row was listed
    assert mylist_line(data, texts, listed=False) == [("list", "Añadir a Mi lista", "heart")]
    # Right before Marcar como vista, as mockup 37 has it
    kinds = [o.kind for o in menu.options(data, texts)]
    assert kinds.index("unlist") == kinds.index("seen") - 1


def test_an_episode_saves_its_series(fixture, texts):
    episode = fixture("resume")[2]
    data = menu.read(menu.describe(dict(episode, UserData={"IsFavorite": True}), texts, in_continue=True))
    assert "f" not in data  # an episode's own favourite says nothing about its series
    assert menu.list_target(data) == episode["SeriesId"]
    assert mylist_line(data, texts) == [("list", "Añadir a Mi lista", "heart")]
    assert mylist_line(data, texts, listed=True) == [("unlist", "Quitar de Mi lista", "heartfull")]
    # Without its series there is nothing to save
    alone = {key: value for key, value in data.items() if key != "s"}
    assert menu.list_target(alone) is None and mylist_line(alone, texts) == []


def test_season_tabs_have_no_mi_lista_line(fixture, texts):
    data = menu.read(menu.describe(fixture("seasons")[0], texts))
    assert menu.list_target(data) is None and mylist_line(data, texts) == []


def test_a_film_is_in_the_list_when_any_copy_is(fixture, texts, spanish):
    item = copy.deepcopy(fixture("movie"))
    item["UserData"] = {"IsFavorite": False}
    other = dict(copy.deepcopy(item), Id="other-copy", UserData={"IsFavorite": True})
    page = pages.movie_page(item, spanish, fake_image_url, copies=[item, other])
    assert page.in_list
    assert menu.facts(item, texts, page=page)["f"] == 1
    assert not pages.movie_page(item, spanish, fake_image_url).in_list
    assert "f" not in menu.facts(item, texts, page=pages.movie_page(item, spanish, fake_image_url))


def test_a_series_page_knows_its_heart(fixture, spanish):
    series = dict(fixture("series"), UserData={"IsFavorite": True})
    assert pages.series_page(series, fixture("seasons"), None, spanish, fake_image_url).in_list
    series["UserData"] = {}
    assert not pages.series_page(series, fixture("seasons"), None, spanish, fake_image_url).in_list
