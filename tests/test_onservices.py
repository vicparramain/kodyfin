"""Buscar's titles of the user's services, the plugin's onservices.py on the computer with stand-ins for Kodi's
modules, TMDb and the server index: only what the user's services offer, never what the server has, what
was watched or put aside; where to watch asked once the library's rows show, and kept. Invented ids only."""

import datetime
import importlib
import json
import sys
import threading
import time
import types
from pathlib import Path

import pytest

from kodyfin import ai, providers, serverindex
from test_providers import answer

PLUGIN = Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin"
RELEASED = "2024-06-01"


def card(tmdb_id, title, kind="Movie", votes=300, rating=7.2, genres=(35,), overview="Una historia inventada."):
    return {"id": str(tmdb_id), "kind": kind, "title": title, "original": title, "year": 2024, "votes": votes,
            "date": RELEASED, "rating": rating, "poster": "/p{}.jpg".format(tmdb_id), "genres": list(genres),
            "adult": False, "popularity": 5.0, "overview": overview}


class FakeTmdb(object):
    """TMDb's answers by request, every call noted (by every thread)."""

    def __init__(self, searches=None, where=None, discover=None, english=None):
        self.searches, self.where, self.discover = searches or {}, where or {}, discover or {}
        self.english = english or {}
        self.calls = []
        self._lock = threading.Lock()

    def note(self, *call):
        with self._lock:
            self.calls.append(call)

    def search_cards(self, term):
        self.note("search", term)
        return self.searches.get(term, [])

    def watch_providers(self, kind, tmdb_id):
        self.note("where", kind, tmdb_id)
        return self.where.get((kind, tmdb_id)) or {"results": {}}

    def discover_cards(self, kind, provider_ids, kinds, genre_ids=(), years=None, countries=(), region="ES",
                       min_votes=50, min_rating=None, page=1):
        self.note("discover", kind, tuple(provider_ids), tuple(kinds), tuple(genre_ids), years, tuple(countries), page)
        return self.discover.get((kind, page), []), 2

    def overview(self, kind, tmdb_id, language="en-US"):
        self.note("overview", kind, tmdb_id)
        return self.english.get((kind, tmdb_id), "")

    def asked(self, what):
        return [call[1:] for call in self.calls if call[0] == what]


class Pool(object):
    """kodyfin.search.Pool's use(), lending the one fake client."""

    def __init__(self, client):
        self.client = client

    def use(self):
        client = self.client

        class Lent(object):
            def __enter__(self):
                return client

            def __exit__(self, *exc):
                return False
        return Lent()


class FakeIndex(object):
    def __init__(self, has):
        self.has = set(has)

    def tmdb_titles(self, pairs, hidden_libraries=()):
        return {pair: serverindex.Found("id", False) for pair in pairs if pair in self.has}

    def close(self):
        pass


@pytest.fixture
def kodi(tmp_path, monkeypatch):
    profile, trakt = tmp_path / "profile", tmp_path / "trakt"
    profile.mkdir()
    trakt.mkdir()
    settings = {"services": "netflix:1,prime:1,disney:1", "rent_buy": False}

    def module(name, **attributes):
        made = types.ModuleType(name)
        made.__dict__.update(attributes)
        monkeypatch.setitem(sys.modules, name, made)

    def translate(path):
        if path.startswith("special://profile/addon_data/service.kodyfin/trakt/"):
            return str(trakt) + "/" + path[len("special://profile/addon_data/service.kodyfin/trakt/"):]
        return str(profile) + "/" + path[len("special://profile/addon_data/plugin.video.kodyfin/"):]
    module("xbmc", LOGDEBUG=0, LOGINFO=1, LOGWARNING=2, log=lambda message, level=0: None)
    module("xbmcvfs", translatePath=translate)
    module("xbmcaddon", Addon=lambda addon_id=None: types.SimpleNamespace(
        getSetting=lambda key: settings.get(key, ""), getSettingBool=lambda key: bool(settings.get(key))))
    monkeypatch.syspath_prepend(str(PLUGIN))
    for name in ("resources.lib.onservices", "resources.lib", "resources"):
        monkeypatch.delitem(sys.modules, name, raising=False)
    onservices = importlib.import_module("resources.lib.onservices")
    index = FakeIndex(set())
    monkeypatch.setattr(onservices.serverindex, "open_ready", lambda path, client=None: index)
    monkeypatch.setattr(onservices, "SETTLE", 0.0)  # the test of the settling sets its own
    return types.SimpleNamespace(module=onservices, profile=profile, trakt=trakt, settings=settings, index=index)


def made(kodi, client):
    found = kodi.module.Services(object(), Pool(client))
    assert found.load()
    return found


NETFLIX = answer(ES={"flatrate": [(8, "Netflix", 0)]})
FOR_RENT = answer(ES={"rent": [(10, "Amazon Video", 3)]})
NOWHERE = answer(ES={"flatrate": [(990002, "Invented Stream", 1)]})


def test_mis_servicios_as_the_plugin_keeps_them(kodi):
    found = kodi.module.Services(object(), Pool(FakeTmdb()))
    assert found.load() and found.services == {"netflix", "prime", "disney"} and found.rent_buy is False
    kodi.settings["services"] = "netflix:0,prime:0,disney:0"
    assert not found.load()  # no service: Buscar searches the library alone
    assert not kodi.module.Services(object(), None).load()  # no TMDb key


def test_a_term_finds_what_the_users_services_offer_and_nothing_else(kodi):
    client = FakeTmdb(
        searches={"verano": [card(900001, "El último verano"), card(900002, "Verano del servidor"),
                             card(900003, "Verano en alquiler"), card(900004, "Verano visto"),
                             card(900005, "Verano apartado"), card(900006, "Verano infinito", kind="Series"),
                             card(900007, "Verano de nadie")]},
        where={("Movie", "900001"): NETFLIX, ("Movie", "900003"): FOR_RENT, ("Series", "900006"): NETFLIX,
               ("Movie", "900007"): NOWHERE})
    kodi.index.has = {("Movie", "900002")}
    (kodi.trakt / "titles.json").write_text(json.dumps({"titles": [["Movie", "900004"]]}), encoding="utf-8")
    (kodi.profile / "dismissed.json").write_text(json.dumps({"titles": {"Movie:900005": {"why": "no", "at": 1}}}),
                                                 encoding="utf-8")
    shown = threading.Event()
    shown.set()
    found = made(kodi, client).find("verano", shown=shown)
    assert [(entry["kind"], entry["tmdb"], entry["service"]) for entry in found] == [
        ("Movie", "900001", "netflix"), ("Series", "900006", "netflix")]
    # Only what the server lacks, nobody watched nor put aside, was asked where to watch
    assert sorted(client.asked("where")) == [("Movie", "900001"), ("Movie", "900003"), ("Movie", "900007"),
                                             ("Series", "900006")]
    # ...and is kept a week: the same term again asks TMDb nothing
    client.calls = []
    again = made(kodi, client).find("verano", shown=shown)
    assert again == found and client.asked("where") == [] and len(client.asked("search")) == 1


def test_where_to_watch_waits_for_the_librarys_rows(kodi):
    client = FakeTmdb(searches={"verano": [card(900001, "El último verano")]},
                      where={("Movie", "900001"): NETFLIX})
    services, shown = made(kodi, client), threading.Event()
    result = []
    worker = threading.Thread(target=lambda: result.append(services.find("verano", shown=shown)))
    worker.start()
    time.sleep(0.2)
    assert client.asked("search") == [("verano",)] and client.asked("where") == []
    shown.set()
    worker.join(5)
    assert client.asked("where") == [("Movie", "900001")] and result[0][0]["tmdb"] == "900001"


def test_where_to_watch_waits_for_the_term_to_settle_and_a_term_typed_past_asks_nothing(kodi, monkeypatch):
    monkeypatch.setattr(kodi.module, "SETTLE", 0.3)
    client = FakeTmdb(searches={"ver": [card(900001, "Ver")], "verano": [card(900002, "Verano")]},
                      where={("Movie", "900001"): NETFLIX, ("Movie", "900002"): NETFLIX})
    services, shown = made(kodi, client), threading.Event()
    shown.set()  # the library's rows are on show at once
    started = time.monotonic()
    assert services.find("verano", shown=shown)[0]["tmdb"] == "900002"
    assert time.monotonic() - started >= 0.3
    typed_past = {"on": True}
    worker = threading.Thread(target=lambda: services.find("ver", current=lambda: typed_past["on"], shown=shown))
    worker.start()
    time.sleep(0.1)
    typed_past["on"] = False  # the next letter's search went out
    worker.join(5)
    assert client.asked("where") == [("Movie", "900002")]


def test_a_search_no_longer_on_show_asks_nothing_more(kodi):
    client = FakeTmdb(searches={"verano": [card(900001, "El último verano")]}, where={("Movie", "900001"): NETFLIX})
    assert made(kodi, client).find("verano", current=lambda: False) == []
    assert client.asked("where") == []


def test_without_a_whole_server_index_none_of_theirs_shows(kodi, monkeypatch):
    client = FakeTmdb(searches={"verano": [card(900001, "El último verano")]}, where={("Movie", "900001"): NETFLIX})
    monkeypatch.setattr(kodi.module.serverindex, "open_ready", lambda path, client=None: None)
    assert made(kodi, client).find("verano") == [] and client.asked("where") == []


def test_two_letters_ask_tmdb_nothing(kodi):
    client = FakeTmdb()
    assert made(kodi, client).find("ve") == [] and client.calls == []


def test_what_is_learnt_keeps_what_mi_lista_knew_of_the_title(kodi):
    old = {"at": 1, "offers": [], "about": {"title": "El último verano", "overview": "Inventada."}}
    (kodi.profile / "watch.json").write_text(json.dumps({"titles": {"Movie:900001": old}}), encoding="utf-8")
    client = FakeTmdb(searches={"verano": [card(900001, "El último verano")]}, where={("Movie", "900001"): NETFLIX})
    made(kodi, client).find("verano")
    kept = providers.load(str(kodi.profile / "watch.json"))["titles"]["Movie:900001"]
    assert kept["about"] == old["about"] and providers.unpacked(kept["offers"])[0].name == "Netflix"


def test_the_ai_row_gets_a_requests_titles_on_the_users_services(kodi):
    films = [card(900001, "Comedia uno"), card(900002, "Comedia del servidor"), card(900003, "Comedia floja", rating=5.0)]
    client = FakeTmdb(discover={("Movie", 1): films, ("Movie", 2): [card(900004, "Comedia dos")],
                                ("Series", 1): [card(900101, "Serie uno", kind="Series")]})
    kodi.index.has = {("Movie", "900002")}
    services = made(kodi, client)
    catalog = types.SimpleNamespace(titles={})
    wish = ai.read_wish("algo para reír", today=datetime.date(2026, 12, 1))
    found = services.ai_candidates(wish, catalog)
    assert [(entry["kind"], entry["tmdb"]) for entry in found] == [
        ("Movie", "900001"), ("Series", "900101"), ("Movie", "900004")]
    # Each kind's two pages at once, on the services' plans alone (Prime Video's store needs Mostrar alquiler y
    # compra), never rentals and purchases
    asked = client.asked("discover")
    assert sorted((call[0], call[-1]) for call in asked) == [("Movie", 1), ("Movie", 2), ("Series", 1), ("Series", 2)]
    providers_asked, kinds = asked[0][1], asked[0][2]
    assert 8 in providers_asked and 119 in providers_asked and 337 in providers_asked and 10 not in providers_asked
    assert kinds == ("flatrate", "free", "ads") and asked[0][3] == (35,)
    # A short request takes none
    client.calls = []
    assert services.ai_candidates(ai.read_wish("una comedia cortita"), catalog) == [] and client.calls == []


def test_the_ais_picks_are_checked_against_where_to_watch_them(kodi):
    client = FakeTmdb(where={("Movie", "900001"): NETFLIX, ("Movie", "900004"): FOR_RENT})
    picked = [{"kind": "Movie", "tmdb": "900001", "title": "Comedia uno", "year": 2024, "poster": "/a.jpg",
               "genres": ["Comedia"], "rating": 7.2, "votes": 300},
              {"kind": "Movie", "tmdb": "900004", "title": "Comedia dos", "year": 2024, "poster": "/b.jpg",
               "genres": ["Comedia"], "rating": 7.0, "votes": 90}]
    shown = made(kodi, client).checked(picked)
    assert [(entry["tmdb"], entry["service"], entry["genres"]) for entry in shown] == [("900001", "netflix", ["Comedia"])]


def test_the_searchs_answer_serves_the_ais_title_check(kodi):
    client = FakeTmdb(searches={"algo de verano": [card(900001, "Algo de verano")]})
    services = made(kodi, client)
    assert services.searched("algo de verano") is None
    services.search("algo de verano")
    assert services.searched("Algo de  Verano")[0]["id"] == "900001"  # by its plain words
    assert client.asked("search") == [("algo de verano",)]


def test_a_kind_the_server_has_most_of_asks_the_next_pages(kodi):
    full = {page: [card(900000 + page * 100 + n, "Comedia {}".format(n)) for n in range(20)] for page in (1, 2)}
    client = FakeTmdb(discover={("Movie", 1): full[1], ("Movie", 2): full[2],
                                ("Movie", 3): [card(900301, "Comedia nueva")], ("Movie", 4): []})
    kodi.index.has = {("Movie", item["id"]) for page in full.values() for item in page}
    found = made(kodi, client).ai_candidates(ai.read_wish("una peli para reír"), types.SimpleNamespace(titles={}))
    assert [entry["tmdb"] for entry in found] == ["900301"]
    assert sorted(call[-1] for call in client.asked("discover")) == [1, 2, 3, 4]
    # A kind with its share after the first pages asks no more
    client = FakeTmdb(discover={("Movie", 1): full[1], ("Movie", 2): full[2]})
    kodi.index.has = set()
    assert len(made(kodi, client).ai_candidates(ai.read_wish("una peli para reír"),
                                                 types.SimpleNamespace(titles={}))) == 20
    assert sorted(call[-1] for call in client.asked("discover")) == [1, 2]


def test_the_requests_own_words_bring_titles_named_for_it_first(kodi):
    """"verano" of "algo de verano para reír": TMDb's search for it, its titles the user's services offer and the
    server lacks, before discover's."""
    client = FakeTmdb(
        searches={"verano": [card(900201, "Verano en rojo"), card(900202, "Verano del servidor"),
                             card(900203, "Verano de nadie"), card(900204, "Verano flojo", rating=4.9),
                             card(900205, "Verano visto")]},
        where={("Movie", "900201"): NETFLIX, ("Movie", "900203"): NOWHERE},
        discover={("Movie", 1): [card(900001, "Comedia uno")], ("Series", 1): [card(900101, "Serie uno", kind="Series")]})
    kodi.index.has = {("Movie", "900202")}
    (kodi.trakt / "titles.json").write_text(json.dumps({"titles": [["Movie", "900205"]]}), encoding="utf-8")
    text = "algo de verano para reír"
    found = made(kodi, client).ai_candidates(ai.read_wish(text, today=datetime.date(2026, 12, 1)),
                                            types.SimpleNamespace(titles={}), text)
    assert [entry["tmdb"] for entry in found] == ["900201", "900001", "900101"]
    assert client.asked("search") == [("verano",)]
    # Only those worth sending were asked where to watch: not the server's, the badly rated or the watched one
    assert sorted(client.asked("where")) == [("Movie", "900201"), ("Movie", "900203")]
    assert found[0]["premise"] == "Una historia inventada."


def test_a_title_without_a_spanish_overview_takes_its_english_one(kodi):
    client = FakeTmdb(discover={("Movie", 1): [card(900001, "Comedia uno", overview=""), card(900002, "Comedia dos")]},
                      english={("Movie", "900001"): "Two sisters inherit a beach bar on the coast of Almería. "
                                                            "Nothing goes as planned."})
    found = made(kodi, client).ai_candidates(ai.read_wish("una peli para reír"), types.SimpleNamespace(titles={}))
    assert [(entry["tmdb"], entry["premise"]) for entry in found] == [
        ("900001", "Two sisters inherit a beach bar on the coast of Almería."), ("900002", "Una historia inventada.")]
    assert client.asked("overview") == [("Movie", "900001")]
