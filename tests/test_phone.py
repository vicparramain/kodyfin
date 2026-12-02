"""Kodyfin en el móvil: the keys as Kodi takes them (kodyfin.phone), a shared text read for its title
(kodyfin.share), the bridge's phone routes (kodyfin.sendgames), and the service's side (phoneservice.py) on a
stand-in for Kodi. Every title, id and address here is invented."""

import importlib.util
import json
import sys
import threading
import time

import pytest

import kodicalls
from kodyfin import phone, sendgames, serverindex, share, tmdb
from test_sendgames import Host, ask, bridge, pair  # noqa: F401 (bridge is a fixture)
from test_sendgames_service import kodi  # noqa: F401 (a fixture)
from test_sendgames_service import ROOT

JPEG = b"\xff\xd8\xff\xe0" + b"\x00" * 64


# ----- the keys -------------------------------------------------------------------------------------

def test_the_keys_go_through_the_keymaps_as_the_remote_s():
    # Kodi on Android reads the remote as a keyboard: its Back is backspace, which stops a video in full screen
    assert phone.request("back")["params"] == {"button": "backspace", "keymap": "KB"}
    assert phone.request("ok")["params"] == {"button": "return", "keymap": "KB"}
    assert phone.request("menu")["params"] == {"button": "return", "keymap": "KB", "holdtime": 1000}
    assert phone.request("playpause")["params"]["button"] == "play_pause"
    assert phone.request("forward") == {"jsonrpc": "2.0", "id": 1, "method": "Input.ExecuteAction",
                                        "params": {"action": "stepforward"}}
    assert phone.request("home")["method"] == "Input.Home"
    assert phone.request("volumeup") is None
    assert all(phone.request(name)["method"].startswith("Input.") for name in phone.KEYS)


def test_a_typed_text_is_one_plain_line():
    assert phone.clean_text("Dune\nparte\x00dos") == "Dune parte dos"
    assert len(phone.clean_text("x" * 500)) == phone.TEXT_MAX
    assert phone.text_request("dune", True)["params"] == {"text": "dune", "done": True}


def test_what_plays_as_the_page_reads_it():
    assert phone.playing(False, False, {}) == {"playing": False}
    state = phone.playing(True, True, {"title": "Orilla Norte", "line": "T2 · E6 · La niebla", "eyebrow": "SERIE",
                                       "kodi": "x.mkv", "time": "754", "duration": ""}, "http://server/a.jpg")
    assert state == {"playing": True, "paused": True, "title": "Orilla Norte", "line": "T2 · E6 · La niebla",
                     "eyebrow": "SERIE", "time": 754, "duration": 0, "art": phone.art_key("http://server/a.jpg")}
    assert "server" not in json.dumps(state)  # the server's address never reaches the phone
    other = phone.playing(True, False, {"title": "", "line": "kept out", "kodi": "Clip de prueba"})
    assert other["title"] == "Clip de prueba" and other["line"] == "" and other["art"] == ""


def test_picture_types():
    assert phone.image_type(JPEG) == "image/jpeg"
    assert phone.image_type(b"\x89PNG\r\n\x1a\n....") == "image/png"
    assert phone.image_type(b"RIFF\x00\x00\x00\x00WEBPVP8 ") == "image/webp"
    assert phone.image_type(b"<html>") == ""


# ----- reading a shared text ------------------------------------------------------------------------------

def clues(text):
    return [(clue.how, clue.value, clue.kind, clue.year, clue.strong) for clue in share.read(text).clues]


@pytest.mark.parametrize("text, first", [
    ("Check out this title on IMDb: Kilómetro Nueve (2024) https://www.imdb.com/title/tt7654321/?ref_=ext_shr",
     ("imdb", "tt7654321", None, None, True)),
    ("m.imdb.com/title/tt0001234/", ("imdb", "tt0001234", None, None, True)),
    ("https://www.themoviedb.org/movie/424242-kilometro-nueve?language=es-ES", ("tmdb", "424242", "Movie", None, True)),
    ("https://www.themoviedb.org/tv/7777-orilla-norte", ("tmdb", "7777", "Series", None, True)),
    ("https://letterboxd.com/film/hielo-fino-2021/", ("phrase", "hielo fino", "Movie", 2021, True)),
    ("https://letterboxd.com/someone/film/doce-lunas-2049/", ("phrase", "doce lunas 2049", "Movie", None, True)),
    ("https://www.justwatch.com/es/pelicula/hielo-fino", ("phrase", "hielo fino", "Movie", None, True)),
    ("https://www.justwatch.com/es/serie/orilla-norte", ("phrase", "orilla norte", "Series", None, True)),
    ("Mira “Orilla Norte” en Netflix https://www.netflix.com/title/81234567?s=a&trkid=1",
     ("netflix", "81234567", None, None, True)),
    ("https://www.netflix.com/browse?jbv=80012345", ("netflix", "80012345", None, None, True)),
    ("https://youtu.be/AbCdEfGhIjK?si=zz", ("youtube", "AbCdEfGhIjK", None, None, True)),
    ("https://www.youtube.com/watch?v=AbCdEfGhIjK&t=3", ("youtube", "AbCdEfGhIjK", None, None, True)),
    ("https://www.youtube.com/shorts/AbCdEfGhIjK", ("youtube", "AbCdEfGhIjK", None, None, True)),
    ("Dune on Letterboxd https://boxd.it/aB12", ("short", "https://boxd.it/aB12", None, None, True)),
])
def test_what_a_link_names(text, first):
    assert clues(text)[0] == first


def test_an_instagram_or_tiktok_link_alone_names_nothing():
    # Their pages need a login or a script, and TikTok's oEmbed gives no caption any more: the post's text does
    assert clues("https://www.instagram.com/reel/C1aBcD/?igsh=xyz") == []
    assert clues("https://vm.tiktok.com/ZMabc123/ https://www.tiktok.com/@alguien/video/7300000000000000001") == []


def test_the_words_of_a_post():
    found = clues("Esta peli me voló la cabeza 🤯 #HieloFino #fyp #cine @alguien\nDoce Lunas")
    assert ("phrase", "hielo fino", "Movie", None, False) in found  # "peli": a film
    assert all(value not in ("fyp", "cine", "alguien") for _, value, _, _, _ in found)
    assert ("phrase", "doce lunas", "Movie", None, False) in found  # a short line
    quoted = clues('Mira "Orilla Norte" en Netflix')
    assert quoted[0] == ("phrase", "orilla norte", None, None, True)
    assert share.read("Una serie de 2019, temporada 2").year == 2019


def test_words_compare_without_accents_or_apostrophes():
    assert share.norm("Kilómetro: Nueve!") == "kilometro nueve"
    assert share.norm("Schindler's List") == share.norm("schindlers-list".replace("-", " "))
    assert share.hashtag_words("LaCasaDeLasFlores") == "la casa de las flores"
    assert share.hashtag_words("NASA") == "nasa" and share.hashtag_words("doce_lunas_2") == "doce lunas 2"


def test_page_titles_and_trailer_names():
    page = '<head><title>x</title><meta content="Ver Orilla Norte | Netflix" property="og:title"></head>'
    assert share.page_title(page) == "Orilla Norte"
    assert share.page_title("<title>Orilla Norte | Netflix Official Site</title>") == "Orilla Norte"
    assert share.page_title("<title>Netflix</title>") == ""
    assert share.trailer_title("HIELO FINO: PARTE DOS | Official Trailer 3") == ("HIELO FINO: PARTE DOS", None)
    assert share.trailer_title("Tráiler oficial | Hielo Fino (2024)") == ("Hielo Fino", 2024)


# ----- the server's titles named in a text ---------------------------------------------------------------

ROWS = [  # (id, library, type, title, year, tmdb, added, is4k, group)
    ("hd-1", "movies", "Movie", "La Ciudad de los Faros", 2023, "101", "2024-01-01", 0, "g1"),
    ("uhd-1", "movies4k", "Movie", "La Ciudad de los Faros", 2023, "101", "2024-02-01", 1, "g1"),
    ("m-2", "movies", "Movie", "Kilómetro Nueve", 2014, "102", "2020-01-01", 0, "g2"),
    ("m-3", "movies", "Movie", "Un lugar tranquilo", 2018, "103", "2020-01-01", 0, "g3"),
    ("m-4", "movies", "Movie", "Faro", 1984, "104", "2020-01-01", 0, "g4"),
    ("m-5", "movies", "Movie", "Faro", 2021, "105", "2021-01-01", 0, "g5"),
    ("k-6", "kids", "Movie", "El Gran Viaje Azul", 2010, "106", "2020-01-01", 0, "g6"),
]


def named(text, hidden=()):
    reading = share.read(text)
    return share.named(reading.text, [c.value for c in reading.clues if c.how == "phrase"], ROWS, reading.year,
                       hidden)


def test_a_server_title_written_in_a_post_is_found_best_copy_first():
    assert named("Acabo de ver La Ciudad de los Faros y lloré muchísimo") == \
        share.Hit("uhd-1", "Movie", "La Ciudad de los Faros", 2023)  # the 4K copy, as the page would play
    assert named("Esta peli me voló la cabeza #KilometroNueve").id == "m-2"  # a hashtag equal to it


def test_everyday_words_open_no_title():
    assert named("busco un lugar tranquilo para leer y ver la tele") is None  # not capitalised: a phrase
    assert named("Mañana vamos al faro con los niños") is None  # short: only a phrase equal to it
    assert named("Hoy El Gran Viaje Azul en familia", hidden={"kids"}) is None  # a library Kodyfin hides


def test_two_titles_of_one_name_go_by_the_year():
    assert named("Faro").id == "m-5"  # the newest
    assert named("Faro\n1984").id == "m-4"


# ----- TMDb's answers -----------------------------------------------------------------------------------

def card(tmdb_id, title, year, kind="Movie", original=None, votes=500, poster="/p.jpg"):
    return {"id": tmdb_id, "kind": kind, "title": title, "original": original or title, "year": year,
            "votes": votes, "poster": poster}


def test_a_strong_phrase_takes_tmdb_s_first_answer_and_a_weak_one_only_its_title():
    results = [card("1", "Hielo fino", 2019, original="Thin Ice"), card("2", "Otra cosa", 2020)]
    strong = share.Clue("phrase", "thin ice", "Movie", None, True)
    weak = share.Clue("phrase", "thin ice", None, None, False)
    assert share.pick(results, strong)["id"] == "1" and share.pick(results, weak)["id"] == "1"
    assert share.pick(results, share.Clue("phrase", "frio", None, None, False)) is None
    assert share.pick(results, share.Clue("phrase", "frio", None, None, True))["id"] == "1"
    obscure = [card("9", "Frio", 2001, votes=3)]
    assert share.pick(obscure, share.Clue("phrase", "frio", None, None, False)) is None


def test_a_link_s_year_is_part_of_its_name():
    results = [card("1", "Faro", 1984), card("2", "Faro", 2021)]
    assert share.pick(results, share.Clue("phrase", "faro", "Movie", 2021, True))["id"] == "2"
    assert share.pick(results, share.Clue("phrase", "faro", "Movie", 1999, True)) is None
    assert share.pick(results, share.Clue("phrase", "faro", None, None, True), year=1984)["id"] == "1"


# ----- the whole -------------------------------------------------------------------------------------------

class Look(share.Lookups):
    """The index as ROWS, TMDb as a few invented answers, the user's services as given."""

    def __init__(self, services=None, pages=None):
        self.services_of = services or {}
        self.pages = pages or {}
        self.asked = []

    def server_tmdb(self, kind, tmdb_id):
        for row in sorted(ROWS, key=lambda row: -row[7]):  # the 4K copy first, as tmdb_titles gives it
            if row[2] == kind and row[5] == str(tmdb_id):
                return share.Hit(row[0], row[2], row[3], row[4])
        return None

    def server_imdb(self, imdb_id):
        return share.Hit("m-2", "Movie", "Kilómetro Nueve", 2014) if imdb_id == "tt0000102" else None

    def server_named(self, text, phrases, year):
        return share.named(text, phrases, ROWS, year)

    def tmdb_title(self, kind, tmdb_id):
        return card(tmdb_id, "Título {}".format(tmdb_id), 2020, kind)

    def tmdb_imdb(self, imdb_id):
        self.asked.append(("find", imdb_id))
        return card("900", "Las Mareas", 2022) if imdb_id == "tt0000900" else None

    def tmdb_search(self, phrase):
        self.asked.append(("search", phrase))
        return {"orilla norte": [card("700", "Orilla Norte", 2025, "Series")],
                "thin ice": [card("101", "La Ciudad de los Faros", 2023, original="Thin Ice")],
                "las mareas": [card("900", "Las Mareas", 2022)]}.get(phrase, [])

    def services(self, kind, tmdb_id):
        return self.services_of.get(tmdb_id, [])

    def page(self, url):
        self.asked.append(("page", url))
        return self.pages.get(url, "")

    def redirect(self, url):
        self.asked.append(("redirect", url))
        return self.pages.get(url, "")


def test_jellyfin_first():
    look = Look(services={"900": ["Netflix"]})
    # An IMDb id the server has: its page, no TMDb at all
    assert share.resolve("https://www.imdb.com/title/tt0000102/", look) == {
        "status": "server", "id": "m-2", "kind": "Movie", "title": "Kilómetro Nueve", "year": 2014}
    assert look.asked == []
    # A slug TMDb knows in another language, which the server has by its TMDb id
    answer = share.resolve("https://letterboxd.com/film/thin-ice/", look)
    assert answer["status"] == "server" and answer["id"] == "uhd-1"
    # A title the server has, named in a post that also links one it lacks: the server's
    answer = share.resolve("https://www.imdb.com/title/tt0000900/ Faro", look)
    assert answer["status"] == "server" and answer["id"] == "m-5"


def test_elsewhere_only_from_the_user_s_services():
    answer = share.resolve("https://www.imdb.com/title/tt0000900/", Look(services={"900": ["Netflix", "Filmin"]}))
    assert answer == {"status": "elsewhere", "kind": "Movie", "tmdb": "900", "title": "Las Mareas", "year": 2022,
                      "poster": "/p.jpg", "service": "Netflix"}
    assert share.resolve("https://www.imdb.com/title/tt0000900/", Look()) == {
        "status": "none", "title": "Las Mareas", "year": 2022}
    assert share.resolve("Feliz cumpleaños a todos", Look()) == {"status": "unknown"}


def test_a_link_s_page_is_read_only_when_the_words_named_nothing():
    look = Look(pages={share.NETFLIX_TITLE + "81234567": "<title>Ver Las Mareas | Netflix</title>"},
                services={"900": ["Netflix"]})
    answer = share.resolve('Mira "Orilla Norte" en Netflix https://www.netflix.com/title/81234567', look)
    assert answer["title"] == "Orilla Norte" and not [a for a in look.asked if a[0] == "page"]
    answer = share.resolve("https://www.netflix.com/title/81234567", look)
    assert answer["status"] == "elsewhere" and answer["title"] == "Las Mareas"


def test_a_short_link_leads_to_its_page():
    look = Look(pages={"https://boxd.it/aB12": "https://letterboxd.com/film/thin-ice/"})
    answer = share.resolve("Mira esta https://boxd.it/aB12", look)
    assert answer["status"] == "server" and answer["id"] == "uhd-1"
    assert [kind for kind, _ in look.asked] == ["search", "redirect", "search"]  # its words first, then the link
    caption = share.resolve("No me esperaba este final 😱 #KilometroNueve #fyp https://vm.tiktok.com/ZMabc/", Look())
    assert caption["status"] == "server" and caption["id"] == "m-2"


def test_youtube_is_asked_for_its_own_link_alone():
    # Its title is YouTube's to say (oEmbed): the user let the link go to YouTube (2 December 2026); switched
    # off, nothing is asked
    assert share.ASK_YOUTUBE is True
    look = Look()
    assert share.resolve("https://youtu.be/AbCdEfGhIjK", look, ask_youtube=False) == {"status": "unknown"}
    assert look.asked == []
    look = Look(pages={share.YOUTUBE_OEMBED + "https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3DAbCdEfGhIjK":
                       json.dumps({"title": "LAS MAREAS | Tráiler oficial (2022)"})},
                services={"900": ["Filmin"]})
    assert share.resolve("https://youtu.be/AbCdEfGhIjK", look)["service"] == "Filmin"


def test_searches_are_few():
    look = Look()
    share.resolve("Uno\nDos\nTres\nCuatro\nCinco\n#Seis #Siete", look)
    assert len([a for a in look.asked if a[0] == "search"]) == share.SEARCHES


# ----- the index and TMDb ------------------------------------------------------------------------------

def test_the_index_finds_a_title_by_its_imdb_id(tmp_path):
    index = serverindex.ServerIndex(str(tmp_path / "index.sqlite"))
    item = {"Type": "Movie", "Name": "Las Mareas", "ProductionYear": 2022, "DateCreated": "2025-01-01T00:00:00Z"}
    index._write("movies", [dict(item, Id="a", ProviderIds={"Imdb": "tt0000900"})])
    index._write("movies4k", [dict(item, Id="b", ProviderIds={"Imdb": "TT0000900"}, Width=3840)])
    index._write("kids", [dict(item, Id="c", ProviderIds={"Imdb": "tt0000901"})])
    kind, found = index.imdb_title("TT0000900")
    assert kind == "Movie" and found.id in ("a", "b")
    assert index.imdb_title("tt0000901", hidden_libraries={"kids"}) is None
    assert index.title_of("a") == ("Movie", "Las Mareas", 2022) and index.title_of("zz") is None
    index.close()


def test_tmdb_finds_an_imdb_id_and_a_title():
    asked = []

    def transport(target, headers):
        asked.append(target)
        if target.startswith("/3/find/tt0000900"):
            return 200, json.dumps({"movie_results": [], "tv_results": [
                {"id": 700, "name": "Orilla Norte", "original_name": "North Shore", "first_air_date": "2025-03-01",
                 "vote_count": 80, "poster_path": "/o.jpg"}]}).encode()
        return 200, json.dumps({"id": 900, "title": "Las Mareas", "release_date": "2022-05-05",
                                "genres": [{"id": 18}]}).encode()
    client = tmdb.Client("k" * 32, transport=transport)
    found = client.find_imdb("tt0000900")
    assert (found["id"], found["kind"], found["title"], found["year"]) == ("700", "Series", "Orilla Norte", 2025)
    assert "external_source=imdb_id" in asked[0]
    assert client.title("Movie", "900")["title"] == "Las Mareas" and asked[1].startswith("/3/movie/900?")


# ----- the bridge's phone routes ---------------------------------------------------------------------------

class PhoneHost(Host):
    def __init__(self):
        Host.__init__(self)
        self.keys, self.texts_sent, self.shared = [], [], []
        self.answer, self.held = "ok", None

    def key(self, name):
        self.keys.append(name)
        return self.answer

    def text(self, text, done):
        self.texts_sent.append((text, done))
        return self.answer

    def share(self, text):
        if self.held:
            self.held.wait(5)
        self.shared.append(text)
        return {"status": "server", "title": "Faro", "year": 2021}

    def now(self):
        return phone.playing(True, False, {"title": "Faro", "time": "60", "duration": "6000"}, "http://s/faro.jpg")

    def art(self, key):
        return (JPEG, "image/jpeg") if key == phone.art_key("http://s/faro.jpg") else None


@pytest.fixture
def phone_bridge(bridge):  # noqa: F811
    bridge.hooks = PhoneHost()
    return bridge


def post(bridge, path, body, cookie):
    status, headers, data = ask(bridge, "POST", path, json.dumps(body), dict(cookie, **{"Content-Type": "application/json"}))
    return status, json.loads(data or b"{}")


def test_every_phone_route_needs_the_pairing(phone_bridge):
    for path, body in (("/api/key", {"key": "up"}), ("/api/text", {"text": "faro"}), ("/api/share", {"text": "x"})):
        assert post(phone_bridge, path, body, {})[0] == 401
        assert post(phone_bridge, path, body, {"Cookie": "kodyfin_send=forged"})[0] == 401
    assert ask(phone_bridge, "GET", "/api/playing")[0] == 401
    assert ask(phone_bridge, "GET", "/api/art?v=" + phone.art_key("http://s/faro.jpg"))[0] == 401
    assert phone_bridge.hooks.keys == [] and phone_bridge.hooks.shared == []
    status, _, _ = ask(phone_bridge, "POST", "/api/key", json.dumps({"key": "up"}),
                       {"Origin": "http://attacker.example"})
    assert status == 403


def test_keys_texts_and_shares(phone_bridge):
    cookie = pair(phone_bridge)
    hooks = phone_bridge.hooks
    assert post(phone_bridge, "/api/key", {"key": "up"}, cookie) == (200, {"status": "ok"})
    assert post(phone_bridge, "/api/key", {"key": "volumeup"}, cookie)[0] == 400
    assert post(phone_bridge, "/api/text", {"text": "Faro\n", "done": True}, cookie)[0] == 200
    assert post(phone_bridge, "/api/text", {"text": "x" * (phone.TEXT_MAX + 1)}, cookie)[0] == 400
    assert hooks.keys == ["up"] and hooks.texts_sent == [("Faro ", True)]
    hooks.answer = "playing"
    assert post(phone_bridge, "/api/key", {"key": "home"}, cookie) == (409, {"status": "playing"})
    assert post(phone_bridge, "/api/share", {"text": "https://letterboxd.com/film/faro-2021/"}, cookie) == (
        200, {"status": "server", "title": "Faro", "year": 2021})
    assert post(phone_bridge, "/api/share", {"text": "x" * (sendgames.SHARE_MAX + 1)}, cookie)[0] == 400
    assert post(phone_bridge, "/api/share", {"text": "  "}, cookie)[0] == 400
    status, _, _ = ask(phone_bridge, "POST", "/api/key", "x" * (sendgames.PHONE_BODY + 1), cookie)
    assert status == 413


def test_one_share_at_a_time(phone_bridge):
    cookie = pair(phone_bridge)
    phone_bridge.hooks.held = threading.Event()
    first = threading.Thread(target=post, args=(phone_bridge, "/api/share", {"text": "uno"}, cookie))
    first.start()
    time.sleep(0.2)
    assert post(phone_bridge, "/api/share", {"text": "dos"}, cookie)[0] == 429
    phone_bridge.hooks.held.set()
    first.join(5)
    assert phone_bridge.hooks.shared == ["uno"]


def test_what_plays_and_its_picture(phone_bridge):
    cookie = pair(phone_bridge)
    status, _, data = ask(phone_bridge, "GET", "/api/playing", headers=cookie)
    state = json.loads(data)
    assert status == 200 and state["title"] == "Faro" and state["time"] == 60
    status, headers, body = ask(phone_bridge, "GET", "/api/art?v=" + state["art"], headers=cookie)
    assert status == 200 and body == JPEG and headers["Content-Type"] == "image/jpeg"
    assert headers["Cache-Control"].startswith("private")
    assert ask(phone_bridge, "GET", "/api/art?v=0123456789abcdef", headers=cookie)[0] == 404
    assert ask(phone_bridge, "GET", "/api/art?v=../x", headers=cookie)[0] == 404


def test_without_a_phone_the_routes_say_so(bridge):  # noqa: F811
    cookie = pair(bridge)
    assert post(bridge, "/api/key", {"key": "up"}, cookie)[0] == 503
    assert json.loads(ask(bridge, "GET", "/api/playing", headers=cookie)[2]) == {"playing": False}


# ----- the service's side -------------------------------------------------------------------------------

SEARCH = "Window.IsActive(script-kodyfin-search.xml)"


@pytest.fixture
def tv(kodi, monkeypatch):  # noqa: F811
    """kodi (test_sendgames_service's stand-in) with JSON-RPC's Input calls noted, Buscar that opens on its
    RunScript, and the service's phoneservice.py loaded on it."""
    kodi.rpcs = []

    def rpc(text):
        kodi.rpcs.append(json.loads(text))
        return json.dumps({"id": 1, "jsonrpc": "2.0", "result": "OK"})

    def builtin(command):
        kodi.builtins.append(command)
        if command == "RunScript(plugin.video.kodyfin,search)":
            kodi.conditions[SEARCH] = True
    xbmc = sys.modules["xbmc"]
    kodicalls.install(xbmc, kodi.home, kodi.conditions, labels=kodi.labels, builtin=builtin, rpc=rpc)
    xbmc.Monitor.waitForAbort = lambda self, seconds=0: time.sleep(min(seconds, 0.01)) or False
    path = ROOT / "addons" / "service.kodyfin" / "resources" / "lib" / "phoneservice.py"
    spec = importlib.util.spec_from_file_location("phoneservice_under_test", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    kodi.phone_module = module
    kodi.art = ""
    kodi.fetched = []

    class Client(object):
        def fetch(self, url):
            kodi.fetched.append(url)
            return JPEG
    kodi.phone = module.Phone(lambda: Client(), lambda: None, lambda: "", lambda: kodi.art)
    return kodi


def methods(tv):
    return [(call["method"], call["params"]) for call in tv.rpcs]


def test_a_key_is_one_json_rpc_call(tv):
    assert tv.phone.key("back") == "ok"
    assert methods(tv) == [("Input.ButtonEvent", {"button": "backspace", "keymap": "KB"})]
    tv.conditions["Player.HasMedia"] = True
    assert tv.phone.key("home") == "playing" and len(tv.rpcs) == 1  # never Inicio over what plays
    assert tv.phone.key("playpause") == "ok"


def test_a_text_opens_buscar_when_needed(tv):
    assert tv.phone.text("faro", False) == "ok"
    assert tv.builtins == ["Dialog.Close(all,true)", "RunScript(plugin.video.kodyfin,search)"]
    assert methods(tv)[-1] == ("Input.SendText", {"text": "faro", "done": False})
    assert tv.phone.text("faros", True) == "ok"
    assert len(tv.builtins) == 2  # Buscar shows: straight in
    assert methods(tv)[-1] == ("Input.SendText", {"text": "faros", "done": True})


def test_a_text_goes_to_kodi_s_keyboard_and_never_opens_buscar_over_a_video(tv):
    tv.conditions["Player.HasMedia"] = True  # a video or a game
    assert tv.phone.text("faro", False) == "playing" and not tv.rpcs and not tv.builtins
    tv.conditions["Window.IsActive(virtualkeyboard)"] = True  # the subtitle search's, say
    assert tv.phone.text("faro", True) == "ok" and methods(tv) == [("Input.SendText", {"text": "faro", "done": True})]


def test_a_shared_title_opens_on_the_tv_unless_something_plays(tv, monkeypatch):
    answers = iter([{"status": "server", "id": "m-5", "kind": "Movie", "title": "Faro", "year": 2021},
                    {"status": "elsewhere", "kind": "Movie", "tmdb": "900", "title": "Las Mareas, 2", "year": 2022,
                     "poster": "/p.jpg", "service": "Netflix"},
                    {"status": "server", "id": "m-5", "kind": "Movie", "title": "Faro", "year": 2021}])
    monkeypatch.setattr(tv.phone_module.share, "resolve", lambda text, look: next(answers))
    assert tv.phone.share("x") == {"status": "server", "title": "Faro", "year": 2021, "service": ""}
    opened = tv.builtins[-1]
    assert opened.startswith("ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=item&id=m-5&kind=Movie&t=")
    assert opened.endswith(",return)") and tv.builtins[-2] == "Dialog.Close(all,true)"
    assert ("Input.ExecuteAction", {"action": "noop"}) in methods(tv)  # the screensaver woken as by a key
    assert tv.phone.share("y")["service"] == "Netflix"
    function, params = kodicalls.lockfree.split_builtin(tv.builtins[-1])
    assert function == "runplugin" and "action=missing" in params[0] and "title=Las+Mareas%2C+2" in params[0]
    assert len(params) == 1  # the title's comma never splits the builtin
    tv.conditions["Player.HasMedia"] = True
    count = len(tv.builtins)
    assert tv.phone.share("z")["status"] == "playing" and len(tv.builtins) == count
    assert "Faro" not in "\n".join(tv.logged)  # what was shared never reaches the log


def test_what_plays_for_the_second_screen(tv):
    assert tv.phone.now() == {"playing": False}
    tv.conditions.update({"Player.HasVideo": True, "Player.Paused": True})
    tv.home.update({"kodyfin.np.title": "Faro", "kodyfin.np.line": "2021 · 1 h 50 min", "kodyfin.np.eyebrow": "PELÍCULA"})
    tv.labels.update({"Player.Time(secs)": "65", "Player.Duration(secs)": "6600"})
    tv.art = "http://server.invalid/Items/m-5/Images/Backdrop/0?tag=t&fillWidth=1280"
    state = tv.phone.now()
    assert state["title"] == "Faro" and state["paused"] and state["time"] == 65 and state["duration"] == 6600
    assert tv.phone.art(state["art"]) == (JPEG, "image/jpeg")
    assert tv.phone.art(state["art"]) == (JPEG, "image/jpeg") and len(tv.fetched) == 1  # asked once
    assert tv.phone.art("0123456789abcdef") is None
