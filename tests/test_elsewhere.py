"""Mi lista's titles from elsewhere (kodyfin.elsewhere) and their place among the favourites
(kodyfin.mylist.mixed). Made-up titles and ids."""

from kodyfin import elsewhere, mylist


def test_the_list_on_disk(tmp_path):
    path = str(tmp_path / "elsewhere.json")
    assert elsewhere.load(path) == []
    summer = elsewhere.made("Movie", 900201, "El último verano", 2024, "/p.jpg", now=100)
    coast = elsewhere.made("Series", "900202", "Costa Fría", None, "", now=200)
    titles = elsewhere.added(elsewhere.added([], summer), coast)
    elsewhere.save(path, titles)
    assert elsewhere.load(path) == [
        {"kind": "Series", "tmdb": "900202", "title": "Costa Fría", "added": 200},
        {"kind": "Movie", "tmdb": "900201", "title": "El último verano", "added": 100, "year": 2024, "poster": "/p.jpg"}]
    assert elsewhere.has(titles, "Movie:900201") and not elsewhere.has(titles, "Series:900201")
    # Added again, it moves first and stays once
    again = elsewhere.added(titles, dict(summer, added=300))
    assert [entry["tmdb"] for entry in again] == ["900201", "900202"]
    assert elsewhere.removed(again, ["Movie:900201"]) == [coast]
    assert elsewhere.find(again, "Series:900202") == coast and elsewhere.find(again, "Movie:1") is None
    assert elsewhere.group_key(summer) == "Movie:tmdb:900201"
    # Anything malformed is left out; an unreadable file is an empty list
    (tmp_path / "odd.json").write_text('{"titles": [{"kind": "Episode", "tmdb": "1", "title": "x"},'
                                       ' {"kind": "Movie", "tmdb": "../x", "title": "y"}, 3]}', encoding="utf-8")
    assert elsewhere.load(str(tmp_path / "odd.json")) == []
    (tmp_path / "bad.json").write_text("{", encoding="utf-8")
    assert elsewhere.load(str(tmp_path / "bad.json")) == []


def test_what_the_hero_says(spanish):
    summer = elsewhere.made("Movie", 900201, "El último verano", 2024)
    details = {"title": "El último verano", "year": 2024, "runtime": 112, "genres": ["Drama", "Romantic", "Crime"],
               "rating": 7.24, "votes": 210}
    assert elsewhere.meta(summer, details, spanish) == "Película · 2024 · 1 h 52 min · Drama · Romance"
    assert elsewhere.rating(details, spanish) == "7,2"
    assert elsewhere.rating(dict(details, votes=3), spanish) == ""  # a handful of votes says little
    coast = elsewhere.made("Series", 900202, "Costa Fría", 2019)
    assert elsewhere.meta(coast, {"year": 2019, "end": 2023, "genres": ["Sci-Fi & Fantasy"]}, spanish) == (
        "Serie · 2019 – 2023 · Ciencia ficción")
    # Before the service has looked: what was kept when it was added
    assert elsewhere.meta(coast, None, spanish) == "Serie · 2019"
    assert elsewhere.title_of(coast, None) == "Costa Fría"
    assert elsewhere.title_of(coast, {"title": "Costa fría (nueva)"}) == "Costa fría (nueva)"
    assert elsewhere.eyebrow(summer, spanish) == "PELÍCULA · 2024"
    assert elsewhere.eyebrow(coast, spanish) == "SERIE · 2019"


def test_a_card_from_what_the_cache_says(spanish):
    from test_providers import Spanish
    words = Spanish()
    summer = elsewhere.made("Movie", 900201, "El último verano", 2024, "/kept.jpg", now=100)
    cached = {"at": 100, "offers": [["flatrate", 8, "Netflix", "/own-n.png"], ["rent", 10, "Prime Video", "/own-pv.png"],
                                    ["flatrate", 2241, "Movistar Plus+", "/own-m.png"]],
              "about": {"title": "El último verano", "year": 2024, "runtime": 112, "genres": ["Drama"], "rating": 7.2,
                        "votes": 300, "overview": "Dos hermanas vuelven.", "poster": "/new.jpg", "backdrop": "/b.jpg"}}
    card = elsewhere.described(summer, cached, None, spanish, words, {"netflix", "prime"}, rent_buy=True,
                               logos={8: "/n.png"})
    assert card == {
        "key": "Movie:900201", "kind": "Movie", "tmdb": "900201", "title": "El último verano", "year": 2024,
        "poster": "/new.jpg", "backdrop": "/b.jpg", "meta": "Película · 2024 · 1 h 52 min · Drama", "rating": "7,2",
        "plot": "Dos hermanas vuelven.", "size": "m", "logo": "/n.png", "where": "En Netflix",
        "hint": "También en alquiler en Prime Video · OK la abre en Netflix · Fuente: JustWatch"}
    # Without Mostrar alquiler y compra, the rental is not said; Movistar Plus+ is not theirs
    assert elsewhere.described(summer, cached, None, spanish, words, {"netflix", "prime"})["hint"] == (
        "OK la abre en Netflix · Fuente: JustWatch")
    # None of the user's services has it, or it was never asked about: not shown (it stays in the list)
    assert elsewhere.described(summer, cached, None, spanish, words, {"disney"}) is None
    assert elsewhere.described(summer, {"at": 100, "offers": []}, None, spanish, words, {"netflix"}) is None
    assert elsewhere.described(summer, None, None, spanish, words, {"netflix"}) is None
    # A long name takes the hero's smallest size; before the service has looked, what was kept as it was added
    long_one = elsewhere.made("Series", 900202, "Una serie con un nombre larguísimo de verdad", 2020, "/kept.jpg")
    card = elsewhere.described(long_one, {"at": 1, "offers": [["flatrate", 337, "Disney+", "/d.png"]]}, None, spanish,
                               words, {"disney"})
    assert (card["size"], card["logo"], card["poster"], card["meta"]) == ("s", "/d.png", "/kept.jpg", "Serie · 2020")


def film(item_id):
    return {"Id": item_id, "Type": "Movie", "Name": item_id}


def test_jellyfins_titles_first_then_those_from_elsewhere():
    # The server's order: newest on the server first; kodyfin's dates; titles from elsewhere with theirs,
    # after every title of the server's, however recent (the user's rule: Jellyfin first)
    items = [film("new"), film("dated-old"), film("elsewhere-added"), film("dated-new")]
    records = {"dated-old": 100.0, "dated-new": 400.0}
    others = [elsewhere.made("Movie", 900301, "Uno", now=500), elsewhere.made("Series", 900302, "Dos", now=200)]
    order = [(source, entry.get("Id") or entry.get("title")) for source, entry in mylist.mixed(items, records, others)]
    assert order == [("server", "dated-new"), ("server", "dated-old"), ("server", "new"), ("server", "elsewhere-added"),
                     ("elsewhere", "Uno"), ("elsewhere", "Dos")]
    assert mylist.kind_of_other(others[1]) == "shows" and mylist.kind_of_other({"kind": "Episode"}) is None
    # Nothing from elsewhere: as ordered() has it
    assert [entry["Id"] for _, entry in mylist.mixed(items, records, [])] == [
        item["Id"] for item in mylist.ordered(items, records)]


def test_the_rows_version_follows_where_a_title_from_elsewhere_is():
    def rows(mark):
        return {"movies": {"items": [film("a"), {"elsewhere": {"key": "Movie:900301", "mark": mark}}], "4k": []}}
    assert mylist.version(rows("netflix")) == mylist.version(rows("netflix"))
    assert mylist.version(rows("netflix")) != mylist.version(rows("prime"))
