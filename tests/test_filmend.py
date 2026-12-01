"""The end of a film: Más como esta's titles, the panel's cards and its own values."""

from collections import namedtuple

from conftest import fake_image_url
from kodyfin import duplicates, filmend


def film(item_id, tmdb=None, played=False, **extra):
    item = {"Id": item_id, "Type": "Movie", "Name": item_id.title(), "ProductionYear": 2022,
            "RunTimeTicks": 6060 * 10 ** 7, "ProviderIds": {"Tmdb": tmdb or "t-" + item_id},
            "UserData": {"Played": played}}
    item.update(extra)
    return item


def key_of(item):
    return duplicates.group_key(item)


def test_titles_both_name_come_first_then_in_turn():
    similar = [film("a"), film("both"), film("b")]
    recommended = [film("x"), film("y"), film("both-copy", tmdb="t-both")]
    order = [item["Id"] for item in filmend.merged(similar, recommended, key_of)]
    assert order == ["both-copy", "x", "a", "y", "b"]


def test_mas_como_esta_leaves_out_the_film_the_watched_and_the_disliked():
    similar = [film("same", tmdb="t-film"), film("seen", played=True), film("bad"), film("good")]
    kept = filmend.related(key_of(film("film")), similar, [], key_of, banned={key_of(film("bad"))})
    assert [item["Id"] for item in kept] == ["good"]


def test_childrens_titles_only_after_a_childrens_film():
    similar = [film("cartoon"), film("thriller"), film("drama")]
    grown_up = {key_of(film("thriller")), key_of(film("drama"))}
    kept = filmend.related("Movie:tmdb:t-film", similar, [], key_of, grown_up=grown_up)
    assert [item["Id"] for item in kept] == ["thriller", "drama"]
    # Nothing else left: the children's titles stay
    kept = filmend.related("Movie:tmdb:t-film", [film("cartoon")], [], key_of, grown_up=set())
    assert [item["Id"] for item in kept] == ["cartoon"]


def test_a_card_as_mockup_38_draws_it(spanish):
    item = film("distancia", Name="Distancia (2022)", ImageTags={"Thumb": "th"}, BackdropImageTags=["bd"])
    values = filmend.card_values(item, spanish, fake_image_url, is4k=True)
    assert values[""] == "Distancia"
    assert values[".meta"] == "Película · 2022 · 1 h 41 min"
    assert values[".art"] == "img://distancia/Thumb" and values[".mode"] == "none" and values[".logo"] == ""
    assert values[".is4k"] == "true" and values[".kind"] == "movie"
    # A backdrop carries no title: the clear logo goes over it, unless it is too dark
    item = film("niebla", ImageTags={"Logo": "lg"}, BackdropImageTags=["bd"])
    values = filmend.card_values(item, spanish, fake_image_url)
    assert values[".art"] == "img://niebla/Backdrop/0" and values[".mode"] == "logo"
    assert values[".logo"] == "img://niebla/Logo"
    assert filmend.card_values(item, spanish, fake_image_url, dark_logos={"lg"})[".mode"] == "text"
    series = {"Id": "s", "Type": "Series", "Name": "Orilla Norte", "ProductionYear": 2019, "Status": "Ended",
              "EndDate": "2023-05-01T00:00:00Z", "UserData": {}}
    values = filmend.card_values(series, spanish, fake_image_url)
    assert values[".meta"] == "Serie · 2019 – 2023" and values[".kind"] == "series"


def test_every_property_is_written_or_cleared(spanish):
    head = filmend.describe(film("ambar", Name="Ámbar"), spanish, "up")
    assert head == {"id": "ambar", "kind": "movie", "rated": "up", "title": "Ámbar", "line": "", "ended": "",
                    "fav": ""}
    values = filmend.properties(head, [filmend.card_values(film("a"), spanish, fake_image_url)])
    assert values["end.id"] == "ambar" and values["end.cards"] == "1"
    assert values["end.c1"] == "A" and values["end.c1.id"] == "a"
    assert values["end.c2"] == "" and values["end.c8.id"] == ""
    assert set(values) == set(filmend.keys())
    assert len(filmend.keys()) == 8 + filmend.CARDS * len(filmend.CARD_KEYS)


def test_the_end_of_a_series(spanish):
    series = {"Id": "s", "Type": "Series", "Name": "Orilla Norte", "Status": "Ended",
              "UserData": {"IsFavorite": True}}
    episode = {"Id": "e6", "Type": "Episode", "ParentIndexNumber": 3, "IndexNumber": 6}
    head = filmend.describe(episode, spanish, "", series=series, episode=episode)
    assert head == {"id": "s", "kind": "series", "rated": "", "title": "Orilla Norte", "line": "T3 E6",
                    "ended": "1", "fav": "1"}
    series["Status"] = "Continuing"
    assert filmend.describe(episode, spanish, "", series=series, episode=episode)["ended"] == ""
    extra = {"Id": "extra-13", "Type": "Episode", "ParentIndexNumber": None, "IndexNumber": None}
    assert filmend.describe(extra, spanish, "", series=series, episode=extra)["line"] == ""


Found = namedtuple("Found", "id is4k")


class FakeIndex(object):
    """The server index as gather() asks it: keys by id, titles by TMDb id, libraries by group."""

    def __init__(self, groups, libraries, by_tmdb, uhd=()):
        self.groups, self.libraries, self.by_tmdb, self.uhd = groups, libraries, by_tmdb, set(uhd)

    def keys(self, ids):
        return {item_id: self.groups[item_id] for item_id in ids if item_id in self.groups}

    def tmdb_titles(self, pairs, hidden=()):
        return {pair: Found(self.by_tmdb[pair], False) for pair in pairs if pair in self.by_tmdb}

    def visible_groups(self, keys, hidden):
        return {key for key in keys if set(self.libraries.get(key, ())) - set(hidden)}

    def groups_4k(self, keys):
        return set(keys) & self.uhd


class FakeApi(object):
    def __init__(self, similar, items):
        self.similar_items, self.by_id = similar, {item["Id"]: item for item in items}

    def similar(self, item_id, limit, fields):
        return self.similar_items

    def items(self, ids, fields=None, image_types=None):
        return [self.by_id[item_id] for item_id in ids if item_id in self.by_id]


def test_gather_merges_copies_and_follows_the_libraries():
    similar = [film("cartoon"), film("hidden-only"), film("bad"), film("thriller")]
    recommended = film("rec")
    groups = {"film": "G-film", "cartoon": "G-cartoon", "hidden-only": "G-hidden", "bad": "G-bad",
              "thriller": "G-thriller", "rec": "G-rec", "rec-4k": "G-rec"}
    libraries = {"G-film": ["movies"], "G-cartoon": ["kids"], "G-hidden": ["estrenos"], "G-bad": ["movies"],
                 "G-thriller": ["movies"], "G-rec": ["movies"]}
    index = FakeIndex(groups, libraries, {("Movie", "603"): "rec"}, uhd=["G-rec"])
    api = FakeApi(similar, [recommended])
    kept, badged = filmend.gather(api, film("film"), index, hidden={"estrenos"}, kids={"kids"}, disliked=["bad"],
                                  tmdb_refs=[("Movie", "603"), ("Movie", "404")])
    assert [item["Id"] for item in kept] == ["rec", "thriller"]
    assert badged == {"rec"}
    # Without the index: Jellyfin's suggestions alone, a dislike known by its id
    kept, _ = filmend.gather(api, film("film"), None, disliked=["bad"], tmdb_refs=[("Movie", "603")])
    assert [item["Id"] for item in kept] == ["cartoon", "hidden-only", "thriller"]
