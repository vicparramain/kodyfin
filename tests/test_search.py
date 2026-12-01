"""Buscar: the keyboard's query, when a search goes out, and what its rows show."""

import threading
import time
from pathlib import Path

import pytest

from kodyfin import duplicates, jellyfin, search


# ----- the keyboard ----------------------------------------------------------------------

def test_the_letters_fill_a_7_by_4_grid_with_n_tilde_and_the_page_key_last():
    assert len(search.LETTERS) == len(search.DIGITS) == search.COLUMNS * search.ROWS == 28
    assert search.LETTERS[14] == "ñ" and search.LETTERS[15] == "o"  # ñ opens the third row
    assert search.LETTERS[-1] == "123" and search.DIGITS[-1] == "abc"
    assert search.DIGITS[:10] == tuple("1234567890")
    assert len(set(search.LETTERS)) == len(set(search.DIGITS)) == 28


def test_the_skins_keys_are_the_modules():
    """The window's keys (script-kodyfin-search.xml) are 28 readonly edits, 4100 on in
    kodyfin.search's order: letter the letters, digit the 123 page, digits wrapped in $NUMBER[]
    (Kodi would read them as string ids). The window reads a key's position from its id."""
    import re
    import xml.etree.ElementTree as ET
    from pathlib import Path

    window = Path(__file__).resolve().parent.parent / "addons/skin.kodyfin.tv/1080i/script-kodyfin-search.xml"
    keys = [include for include in ET.parse(window).iter("include") if include.get("content") == "SearchKeyEdit"]

    def param(include, name):
        value = next(p.get("value") for p in include.iter("param") if p.get("name") == name)
        return re.sub(r"^\$NUMBER\[(\d+)\]$", r"\1", value)

    assert [int(param(key, "id")) for key in keys] == list(range(4100, 4128))
    assert tuple(param(key, "letter") for key in keys) == search.LETTERS
    assert tuple(param(key, "digit") for key in keys) == search.DIGITS


def test_keys_type_by_their_position():
    query = search.Query()
    for position in (12, 0, 18):  # m, a, r
        assert query.press(position)
    assert query.text == "mar"
    assert query.press(14) and query.text == "marñ"


def test_the_123_key_turns_the_page_and_abc_turns_it_back():
    query = search.Query("star wars ")
    assert not query.press(27)  # 123: no character
    assert query.digits and query.keys() == search.DIGITS
    assert query.press(0) and query.text == "star wars 1"
    assert query.press(3) and query.text == "star wars 14"
    assert not query.press(27)  # abc
    assert not query.digits and query.press(0) and query.text == "star wars 14a"
    assert not query.press(28) and not query.press(-1)


def test_space_never_starts_the_query_nor_doubles():
    query = search.Query()
    assert not query.space() and query.text == ""
    query.press(0)
    assert query.space() and query.text == "a "
    assert not query.space() and query.text == "a "


def test_delete_takes_the_last_character_and_stops_at_nothing():
    query = search.Query("ma")
    assert query.delete() and query.text == "m"
    assert query.delete() and query.text == ""
    assert not query.delete()


def test_borrar_todo_empties_the_query_and_keeps_the_page():
    query = search.Query("quiero una serie donde la magia sea el tema central")
    query.digits = True
    assert query.erase() and query.text == "" and query.term() == ""
    assert query.digits  # the 123 page stays on show
    assert not query.erase()  # nothing to erase: no search goes out again


def window_tree():
    import xml.etree.ElementTree as ET
    return ET.parse(Path(__file__).resolve().parent.parent / "addons/skin.kodyfin.tv/1080i/script-kodyfin-search.xml")


def params(include):
    return {param.get("name"): param.get("value") for param in include.iter("param")}


def test_the_keys_above_the_grid_lead_down_to_the_columns_under_them_and_back_up():
    """Mic, Espacio, Borrar todo and Borrar (with the mic, on Android) and Espacio, Borrar todo and Borrar
    (without): each key above the grid spans the letter keys from its first to its last (the columns Down
    returns to), lies over them, and the top letter row's Up reaches the key over each column."""
    tree = window_tree()
    above = {params(include)["id"]: params(include) for include in tree.iter("include")
             if include.get("content") == "SearchKey"}
    letters = {params(include)["id"]: params(include) for include in tree.iter("include")
               if include.get("content") == "SearchKeyEdit"}
    for android, keys in ((True, ("401", "402", "404", "403")), (False, ("412", "414", "413"))):
        covered = []
        for key in keys:
            found = above[key]
            assert found["visible"] == ("System.Platform.Android" if android else "!System.Platform.Android")
            first, last = int(found["first"]), int(found["last"])
            columns = list(range(first, last + 1))
            covered += columns
            left, width = int(found["left"]), int(found["width"])
            for column in columns:  # the key spans the letters under it
                letter_left = int(letters[str(column)]["left"])
                assert left <= letter_left and letter_left + 64 <= left + width, (key, column)
                assert letters[str(column)]["up_android" if android else "up"] == key, (key, column)
        assert covered == list(range(4100, 4107)), android
    assert above["404"]["label"] == above["414"]["label"] == "$LOCALIZE[31162]"  # Borrar todo, the keyboard's
    assert above["403"]["label"] == above["413"]["label"] == ""  # Borrar: its icon, drawn by the window


def test_borrar_todo_is_one_of_the_windows_keys():
    import re
    source = (Path(__file__).resolve().parent.parent / "addons/plugin.video.kodyfin/resources/lib/searchwindow.py"
              ).read_text(encoding="utf-8")
    assert re.search(r"^CLEAR = \(404, 414\)", source, re.M)
    assert "KEYBOARD = KEYS + (MIC,) + SPACE + DELETE + CLEAR" in source


def test_a_two_line_query_shows_whole_above_the_underline():
    """Kodi sets a textbox line's baseline at its top plus the font's ascent and the next one its line height
    lower (Inter: 1.21 em times the font's linespacing), and cuts what passes the textbox: the second line's
    deepest glyphs (g, p, q, y, ¿) must end inside it and above the field's underline (the TV cut the g of
    "magia" with the textbox from 146, 1 December 2026). The one-line query is a label of 56 px in a 76 px
    grouplist (lint_skin.py checks grouplists)."""
    import xml.etree.ElementTree as ET
    import sys
    tools = Path(__file__).resolve().parent.parent / "tools"
    sys.path.insert(0, str(tools))
    try:
        import lint_skin
    finally:
        sys.path.remove(str(tools))
    tree = window_tree()
    box = next(control for control in tree.iter("control") if control.get("type") == "textbox"
               and "kodyfin.search.longquery" in (control.findtext("label") or ""))
    top, height = float(box.findtext("top")), float(box.findtext("height"))
    fonts = ET.parse(Path(__file__).resolve().parent.parent / "addons/skin.kodyfin.tv/1080i/Font.xml")
    font = next(node for node in fonts.iter("font") if node.findtext("name") == box.findtext("font"))
    size, spacing = float(font.findtext("size")), float(font.findtext("linespacing") or 1)
    assert font.findtext("filename").startswith("Inter")
    ascent, _, deepest = lint_skin.FONT_DEPTHS["Inter"]
    second_line_bottom = top + 1.21 * size * spacing + (ascent + deepest) * size
    underline = next(control for control in tree.iter("control") if control.get("type") == "image"
                     and control.findtext("height") == "2" and control.findtext("width") == "496")
    assert second_line_bottom <= top + height
    assert second_line_bottom <= float(underline.findtext("top")) - 1
    assert top >= 120  # under the top bar and the window's top: the first line's accents whole


def test_a_query_holds_a_spoken_request():
    query = search.Query("a" * (search.LONGEST - 1))
    assert query.press(1) and len(query.text) == search.LONGEST
    assert not query.press(2) and not query.space()


def test_the_term_drops_spaces_at_the_ends():
    assert search.Query("la mar ").term() == "la mar"
    assert search.Query(" ").term() == ""


def test_what_the_voice_dialog_heard_replaces_the_query():
    query = search.Query("ab")
    query.digits = True
    assert query.replace("  Penélope   Cruz ")
    assert query.text == "Penélope Cruz" and not query.digits
    assert not query.replace("Penélope Cruz")
    assert query.replace("x" * (search.LONGEST + 20)) and len(query.text) == search.LONGEST


def test_a_long_query_loses_its_start_so_the_typing_stays_in_sight():
    assert search.shown("mar") == "mar"
    long = "la guerra de las galaxias el imperio contraataca"
    cut = search.shown(long)
    assert cut.startswith("…") and long.endswith(cut[1:]) and len(cut) < len(long)
    font, size, width = search.FIELD
    from kodyfin import fit, metrics
    assert metrics.text_width(cut, font, size) * fit.KODI_WIDER <= width


# ----- when a search goes out ------------------------------------------------------------

def test_one_search_goes_out_300_ms_after_the_last_key():
    pacer = search.Pacer()
    pacer.typed("m", 10.0)
    pacer.typed("ma", 10.2)
    pacer.typed("mar", 10.4)
    assert pacer.due(10.6) is None
    assert pacer.wait(10.6) == pytest.approx(0.1)
    sent = pacer.due(10.75)
    assert sent == search.Search(1, "mar")
    assert pacer.due(10.8) is None and pacer.wait(10.8) is None


def test_only_the_latest_search_counts():
    pacer = search.Pacer()
    pacer.typed("mar", 0.0)
    first = pacer.due(0.3)
    pacer.typed("mari", 0.5)
    assert pacer.current(first.generation)  # still the one on show until the next goes out
    second = pacer.due(0.8)
    assert not pacer.current(first.generation) and pacer.current(second.generation)


def test_back_to_the_term_already_asked_for_needs_no_new_search():
    pacer = search.Pacer()
    pacer.typed("mar", 0.0)
    sent = pacer.due(0.3)
    pacer.typed("marx", 0.4)
    pacer.typed("mar", 0.5)  # Borrar before the search for marx went out
    assert pacer.wait(0.5) is None and pacer.due(5.0) is None
    assert pacer.current(sent.generation)


def test_a_space_at_the_end_does_not_delay_the_search():
    pacer = search.Pacer()
    pacer.typed("mar", 0.0)
    pacer.typed("mar", 0.2)  # "mar ": the term is the same
    assert pacer.due(0.3) == search.Search(1, "mar")


def test_what_the_voice_dialog_heard_goes_out_at_once():
    pacer = search.Pacer()
    pacer.typed("ma", 0.0)
    pacer.typed("marta solis", 0.1, at_once=True)
    assert pacer.due(0.1) == search.Search(1, "marta solis")


def test_an_empty_query_drops_what_is_on_its_way():
    pacer = search.Pacer()
    pacer.typed("m", 0.0)
    sent = pacer.due(0.3)
    pacer.typed("", 0.4)
    assert not pacer.current(sent.generation)
    assert pacer.due(1.0) is None
    pacer.typed("m", 1.0)  # the same letter again is a new search
    assert pacer.due(1.3).term == "m"


def test_a_fresh_start_drops_everything():
    pacer = search.Pacer()
    pacer.typed("mar", 0.0)
    sent = pacer.due(0.3)
    pacer.typed("mari", 0.4)
    pacer.reset()
    assert not pacer.current(sent.generation) and pacer.wait(0.5) is None


def test_a_run_hands_over_each_row_as_it_comes_in():
    release = threading.Event()

    def slow():
        release.wait(5)
        return ["person"]

    def broken():
        raise jellyfin.JellyfinError("GET /Items: HTTP 500", 500)

    run = search.Run(search.Search(3, "mar"), {"movies": lambda: ["film"], "people": slow, "shows": broken})
    deadline = time.monotonic() + 5
    got = {}
    while len(got) < 2 and time.monotonic() < deadline:
        got.update(run.ready())
        time.sleep(0.01)
    assert got["movies"] == (["film"], None)
    assert got["shows"][0] is None and isinstance(got["shows"][1], jellyfin.JellyfinError)
    assert run.waiting() == ["people"] and not run.done()
    release.set()
    while not run.done() and time.monotonic() < deadline:
        got.update(run.ready())
        time.sleep(0.01)
    assert got["people"] == (["person"], None) and run.ready() == {}


# ----- titles ----------------------------------------------------------------------------

def film(item_id, tmdb=None, width=1920, name="Marea"):
    item = {"Id": item_id, "Type": "Movie", "Name": name, "ProductionYear": 2024, "Width": width, "Height": 1080}
    if tmdb:
        item["ProviderIds"] = {"Tmdb": tmdb}
    return item


class FakeIndex(object):
    """The server index's lookups (serverindex.ServerIndex): ids -> group, library, 4K."""

    def __init__(self, copies):
        self.copies = copies  # {id: (group, library, is4k)}

    def keys(self, ids):
        return {i: self.copies[i][0] for i in ids if i in self.copies}

    def visible_groups(self, keys, hidden):
        return {group for group, library, _ in self.copies.values() if group in keys and library not in hidden}

    def groups_4k(self, keys):
        return {group for group, _, is4k in self.copies.values() if group in keys and is4k}


def test_copies_in_several_libraries_make_one_card_with_the_4k_badge():
    index = FakeIndex({"a1": ("Movie:tmdb:1", "pelis", False), "a2": ("Movie:tmdb:1", "uhd", True),
                       "b1": ("Movie:tmdb:2", "pelis", False)})
    rows = search.titles([film("a1"), film("b1"), film("a2")], index)
    assert [(item["Id"], flag) for item, flag in rows] == [("a1", True), ("b1", False)]


def test_a_title_only_in_a_hidden_library_gets_no_card():
    index = FakeIndex({"e1": ("Movie:tmdb:7", "estrenos", False), "e2": ("Movie:tmdb:8", "estrenos", False),
                       "p2": ("Movie:tmdb:8", "pelis", False)})
    rows = search.titles([film("e1"), film("e2")], index, hidden={"estrenos"})
    assert [item["Id"] for item, _ in rows] == ["e2"]  # it has a copy elsewhere


def test_before_the_index_copies_group_by_their_provider_ids():
    rows = search.titles([film("a1", tmdb="5"), film("a2", tmdb="5", width=3840), film("b", tmdb="6")])
    assert [(item["Id"], flag) for item, flag in rows] == [("a1", True), ("b", False)]


def test_a_row_holds_twenty_cards():
    items = [film(str(n), tmdb=str(n)) for n in range(30)]
    assert len(search.titles(items)) == search.LIMIT == 20


class FakeApi(object):
    def __init__(self, items=(), people=None, fail=()):
        self.items = list(items)
        self.people = people or {}
        self.fail = set(fail)
        self.asked = []
        self.lock = threading.Lock()

    def search(self, term, item_type, limit):
        self.asked.append(("search", term, item_type, limit))
        return [item for item in self.items if item["Type"] == item_type]

    def person(self, name):
        with self.lock:
            self.asked.append(("person", name))
        if name in self.fail:
            raise jellyfin.JellyfinError("GET /Persons: timed out")
        return self.people.get(name)


def test_a_title_row_asks_for_a_few_more_than_it_shows():
    api = FakeApi([film("a1", tmdb="1"), {"Id": "s1", "Type": "Series", "Name": "Mar de fondo"}])
    assert [item["Id"] for item, _ in search.find_titles(api, "mar", "movies")] == ["a1"]
    assert [item["Id"] for item, _ in search.find_titles(api, "mar", "shows")] == ["s1"]
    assert api.asked == [("search", "mar", "Movie", 30), ("search", "mar", "Series", 30)]


# ----- people ----------------------------------------------------------------------------

def candidate(tmdb_id, name, department="Acting", gender=1):
    return {"id": str(tmdb_id), "name": name, "department": department, "gender": gender, "photo": "/p.jpg",
            "popularity": 1.0}


def test_people_need_three_letters():
    assert not search.wants_people("ma")
    assert not search.wants_people("m a")
    assert search.wants_people("mar")


def test_a_person_stays_when_the_server_has_the_same_tmdb_id():
    api = FakeApi(people={"Marta Solís": {"Name": "Marta Solís", "ProviderIds": {"Tmdb": "11"}},
                          "Mario Ibarra": {"Name": "Mario Ibarra", "ProviderIds": {"tmdb": "22"}},
                          "Mar Flores": {"Name": "Mar Flores", "ProviderIds": {"Tmdb": "999"}}})
    found = search.on_server([candidate(11, "Marta Solís"), candidate(33, "Mara Nadie"),
                              candidate(22, "Mario Ibarra", "Directing", 2), candidate(44, "Mar Flores")],
                             api.person)
    assert [person["id"] for person in found] == ["11", "22"]  # TMDb's order kept


def test_at_most_ten_lookups_and_a_failed_one_counts_as_not_found():
    names = ["Persona {}".format(n) for n in range(1, 16)]
    api = FakeApi(people={name: {"ProviderIds": {"Tmdb": str(n)}} for n, name in enumerate(names, 1)},
                  fail={"Persona 2"})
    found = search.on_server([candidate(n, name) for n, name in enumerate(names, 1)], api.person)
    assert len([call for call in api.asked if call[0] == "person"]) == search.LOOKUPS
    assert [person["id"] for person in found] == [str(n) for n in range(1, 11) if n != 2]


class FakeTmdb(object):
    def __init__(self, results):
        self.results = results
        self.closed = False

    def search_people(self, query):
        return self.results

    def close(self):
        self.closed = True


def test_people_come_from_tmdb_and_are_checked_on_the_server():
    made = []

    def make():
        made.append(FakeTmdb([candidate(11, "Marta Solís"), candidate(33, "Mara Nadie")]))
        return made[-1]

    clients = search.Pool(make)
    api = FakeApi(people={"Marta Solís": {"ProviderIds": {"Tmdb": "11"}}})
    assert [p["name"] for p in search.find_people(clients, api, "mar")] == ["Marta Solís"]
    assert [p["name"] for p in search.find_people(clients, api, "mart")] == ["Marta Solís"]
    assert len(made) == 1  # the second search reused the client


def test_the_pool_lends_each_client_to_one_thread_at_a_time():
    made = []
    clients = search.Pool(lambda: made.append(FakeTmdb([])) or made[-1], keep=1)
    with clients.use() as first:
        with clients.use() as second:
            assert first is not second
    assert len(made) == 2 and made[0].closed != made[1].closed  # one kept, the other closed
    with pytest.raises(RuntimeError):
        with clients.use() as broken:
            raise RuntimeError("connection reset")
    assert broken.closed  # a client whose request failed is not kept
    clients.close()
    assert all(client.closed for client in made)


def test_a_photo_comes_from_tmdb_at_185_px():
    assert search.person_url("/abc.jpg") == "https://image.tmdb.org/t/p/w185/abc.jpg"
    assert search.person_url("") == ""


def test_parallel_searches_never_share_a_connection(monkeypatch):
    """Films, series and ten person lookups go out at once over jellyfin's kept connections:
    each connection serves one request at a time, and they are kept for the next ones."""
    from kodyfin import jobs, transport

    made = []

    class Connection(object):
        def __init__(self, scheme, host, port, timeout=None):
            self.busy, self.clash, self.requests = False, False, 0
            made.append(self)

        def request(self, method, target, body=None, headers=None):
            self.clash = self.clash or self.busy
            self.busy = True
            self.requests += 1
            time.sleep(0.002)

        def getresponse(self):
            connection = self

            class Response(object):
                status, will_close = 200, False

                def read(self):
                    connection.busy = False
                    return b'{"Items": []}'
            return Response()

        def close(self):
            pass

    monkeypatch.setattr(transport, "Connection", Connection)
    monkeypatch.setattr(jellyfin, "_IDLE", {})
    api = jellyfin.Client("https://jellyfin.example", "token", "user", "device")
    jobs.each(lambda n: api.search("mar", "Movie"), range(60), at_once=12)
    assert made and not any(connection.clash for connection in made)
    assert len(made) <= 12 and sum(connection.requests for connection in made) == 60


# ----- the count line ----------------------------------------------------------------------

class Spanish(search.Texts):
    movies_count, one_movie = "{count} películas", "1 película"
    shows_count, one_show = "{count} series", "1 serie"
    people_count, one_person = "{count} personas", "1 persona"


def test_the_count_line_says_what_the_rows_show():
    assert search.count_line(5, 2, 2, Spanish()) == "5 películas · 2 series · 2 personas"
    assert search.count_line(1, 0, 1, Spanish()) == "1 película · 1 persona"
    assert search.count_line(20, 1, 0, Spanish()) == "20+ películas · 1 serie"
    assert search.count_line(0, 0, 0, Spanish()) == ""


def test_the_group_key_of_a_search_result_is_the_rows_one():
    # Search results group as every other row does (duplicates.group_key)
    assert duplicates.group_key(film("x", tmdb="12")) == "Movie:tmdb:12"
