"""Enviar juegos (kodyfin.sendgames): the rules one by one, then a real bridge on a temporary Juegos in a thread,
asked over HTTP as a browser would."""

import http.client
import json
import os
import re
import socket
import time
import urllib.parse
from pathlib import Path

import pytest

from kodyfin import games, palette, sendgames

ROOT = Path(__file__).resolve().parent.parent
PAGE = ROOT / "addons" / "service.kodyfin" / "resources" / "sendgames" / "page.html"
FONTS = ROOT / "addons" / "skin.kodyfin.tv" / "fonts"


# ----- names ----------------------------------------------------------------------------------------

@pytest.mark.parametrize("raw, clean", [
    ("Chrono Trigger (USA).sfc", "Chrono Trigger (USA).sfc"),
    ("C:\\Users\\x\\Roms\\Zelda.nes", "Zelda.nes"),  # a path: its last part
    ("roms/snes/Zelda.sfc", "Zelda.sfc"),
    ("../../etc/game.gba", "game.gba"),
    (".hidden.nes", "hidden.nes"),  # a dotfile would be ignored by the intake
    ("...Mario.nes", "Mario.nes"),
    ("  Mario.nes  ", "Mario.nes"),
    ("Mario.nes. . ", "Mario.nes"),  # Windows drops trailing dots and spaces
    ("Mario\x00\x07\n.nes", "Mario.nes"),  # control characters
    ("Mario\u202egnp.nes", "Mariognp.nes"),  # a right-to-left override hides what follows
    ("What? Mario: \"Deluxe\" <1|2>*.nes", "What_ Mario_ _Deluxe_ _1_2__.nes"),
    ("Pok\u0065\u0301mon.gb", "Pok\u00e9mon.gb"),  # NFC
])
def test_names_are_made_safe(raw, clean):
    assert sendgames.clean_name(raw) == clean


@pytest.mark.parametrize("raw", ["", "   ", ".", "..", "/", "a/..", "...", "\x00", "Mario.nes.part", "x.part",
                                 None, 42])
def test_names_that_cannot_be_used(raw):
    assert sendgames.clean_name(raw) is None


def test_a_long_name_is_cut_and_keeps_its_extension():
    name = sendgames.clean_name("Á" * 300 + ".sfc")
    assert name.endswith(".sfc") and len(name.encode("utf-8")) <= sendgames.NAME_BYTES
    assert name.encode("utf-8").decode("utf-8") == name  # never half a character


@pytest.mark.parametrize("name, game", [
    ("Zelda.nes", True), ("ZELDA.NES", True), ("Doom.WAD", True), ("Final Fantasy VII (Disc 1).chd", True),
    ("Final Fantasy VII.m3u", True), ("Track 01.bin", True), ("game.cue", True), ("arcade.zip", True),
    ("celeste.p8.png", True), ("cart.p8", True), ("set.7z", True),
    ("DOOM.EXE", True), ("game.dosz", True),  # the intake's DOS games, sorted inside their folder
    ("readme.txt", False), ("game.nfo", False), ("cover.jpg", False), ("box.png", False), ("notes.pdf", False),
    (".DS_Store", False), (".hidden.nes", False), ("Zelda.nes.part", False), ("Makefile", False),
])
def test_only_games_are_taken(name, game):
    assert sendgames.accepted(name) is game


def test_what_is_sent_is_what_the_intake_sorts():
    # The bridge and the intake agree by construction: Juegos and what a game is are kodyfin.games' own
    assert sendgames.accepted is games.accepted and sendgames.games_root is games.library_root
    assert {".txt", ".nfo", ".jpg", ".png", ".pdf", ".part"}.isdisjoint(games.ACCEPTED)
    assert set(games.NOT_GAMES).isdisjoint(games.ACCEPTED)


def test_games_root(monkeypatch, tmp_path):
    monkeypatch.setattr(games, "ANDROID_STORAGE", str(tmp_path))  # a device's shared storage
    assert sendgames.games_root(lambda path: "/x/" + path) == str(tmp_path) + "/Juegos"
    monkeypatch.setattr(games, "ANDROID_STORAGE", str(tmp_path / "none"))
    assert sendgames.games_root(lambda path: "C:\\Kodi\\Juegos\\") == "C:\\Kodi\\Juegos"


# ----- what is there --------------------------------------------------------------------------------

def test_place_skips_what_is_there_and_numbers_what_differs():
    there = {sendgames.fold("Mario.nes"): {100}, sendgames.fold("Mario (2).nes"): {200}}
    assert sendgames.place(there, "Zelda.nes", 50) == ("new", "Zelda.nes")
    assert sendgames.place(there, "Mario.nes", 100) == ("exists", "Mario.nes")
    assert sendgames.place(there, "MARIO.NES", 100) == ("exists", "MARIO.NES")  # names compare as storage does
    assert sendgames.place(there, "Mario.nes", 200) == ("exists", "Mario (2).nes")  # sent before, numbered
    assert sendgames.place(there, "Mario.nes", 300) == ("new", "Mario (3).nes")
    assert sendgames.place(there, "celeste.p8.png", 1) == ("new", "celeste.p8.png")
    assert sendgames.numbered("celeste.p8.png", 2) == "celeste (2).p8.png"


def test_place_gives_up_past_its_numbers():
    there = {sendgames.fold(sendgames.numbered("a.nes", n)): {n} for n in range(1, sendgames.MAX_NUMBER + 1)}
    assert sendgames.place(there, "a.nes", 0) == ("full", None)


def test_inventory_sees_the_sorted_games_and_skips_dot_folders_and_parts(tmp_path):
    (tmp_path / "NES").mkdir()
    (tmp_path / "NES" / "Mario.nes").write_bytes(b"x" * 10)
    (tmp_path / "PlayStation" / "Final Fantasy VII").mkdir(parents=True)
    (tmp_path / "PlayStation" / "Final Fantasy VII" / "disc1.chd").write_bytes(b"x" * 20)
    (tmp_path / "a" / "b" / "c").mkdir(parents=True)
    (tmp_path / "a" / "b" / "c" / "deep.nes").write_bytes(b"x")  # past the depth
    (tmp_path / ".kodyfin").mkdir()
    (tmp_path / ".kodyfin" / "titles.json").write_bytes(b"{}")
    (tmp_path / "Zelda.nes.part").write_bytes(b"x" * 5)
    (tmp_path / "Zelda.nes").write_bytes(b"x" * 30)
    found = sendgames.inventory(str(tmp_path))
    assert found == {"mario.nes": {10}, "disc1.chd": {20}, "zelda.nes": {30}}


def test_stale_parts_are_only_ours(tmp_path):
    for name in ("Zelda.nes.part", "notes.txt.part", "Zelda.nes", "other.part"):
        (tmp_path / name).write_bytes(b"x")
    assert [os.path.basename(path) for path in sendgames.stale_parts(str(tmp_path))] == ["Zelda.nes.part"]


def test_the_room_kept_free():
    gib = 1 << 30
    assert sendgames.room_for(3 * gib, gib)
    assert not sendgames.room_for(3 * gib, gib + 1, reserved=gib)
    assert not sendgames.room_for(gib, 1)
    assert sendgames.usable(3 * gib, reserved=gib) == gib
    assert sendgames.usable(gib // 2) == 0


# ----- requests -------------------------------------------------------------------------------------

def query(**values):
    return {key: [str(value)] for key, value in values.items()}


def test_a_file_request():
    request = sendgames.file_request(query(name="Zelda.nes", size=40976, index=3, total=15))
    assert (request.name, request.size, request.index, request.total) == ("Zelda.nes", 40976, 3, 15)


@pytest.mark.parametrize("values, status, reason", [
    (dict(size=10), 400, "name"),
    (dict(name="..", size=10), 400, "name"),
    (dict(name="readme.txt", size=10), 415, "type"),
    (dict(name="Zelda.nes"), 400, "size"),
    (dict(name="Zelda.nes", size="-1"), 400, "size"),
    (dict(name="Zelda.nes", size="1e9"), 400, "size"),
    (dict(name="Zelda.nes", size="１０"), 400, "size"),  # digits, but not ASCII's
    (dict(name="Zelda.nes", size=0), 400, "empty"),
    (dict(name="Disc.iso", size=sendgames.MAX_FILE + 1), 413, "big"),
])
def test_file_requests_refused(values, status, reason):
    with pytest.raises(sendgames.Refused) as refused:
        sendgames.file_request(query(**values))
    assert (refused.value.status, refused.value.reason) == (status, reason)


def test_an_upload_needs_a_body_of_its_size():
    request = sendgames.upload_request(query(name="Zelda.nes", size=10), {"Content-Length": "10"})
    assert request.size == 10
    for headers, status in (({}, 411), ({"Content-Length": "9"}, 400), ({"Content-Length": "x"}, 400),
                            ({"Content-Length": "10", "Transfer-Encoding": "chunked"}, 411)):
        with pytest.raises(sendgames.Refused) as refused:
            sendgames.upload_request(query(name="Zelda.nes", size=10), headers)
        assert refused.value.status == status


# ----- who may ask ------------------------------------------------------------------------------------

@pytest.mark.parametrize("address, home", [
    ("192.168.1.20", True), ("10.0.0.5", True), ("172.20.1.1", True), ("169.254.3.4", True), ("127.0.0.1", True),
    ("::1", True), ("fe80::1%eth0", True), ("fd12:3456::1", True), ("::ffff:192.168.1.20", True),
    ("8.8.8.8", False), ("172.32.0.1", False), ("100.64.0.1", False), ("2001:4860::8888", False),
    ("::ffff:8.8.8.8", False), ("", False), ("not an address", False),
])
def test_only_the_home_network(address, home):
    assert sendgames.home_client(address) is home


@pytest.mark.parametrize("host, ok", [
    ("192.168.1.50:8090", True), ("192.168.1.50", True), ("127.0.0.1:8090", True), ("localhost:8090", True),
    ("[fe80::1]:8090", True), ("[::1]", True), ("tv.example.com:8090", False), ("192.168.1.50.nip.io:8090", False),
    ("192.168.1.50:80x", False), ("[::1]x", False), ("", False), (None, False),
])
def test_the_host_must_be_an_address(host, ok):
    assert sendgames.host_is_address(host) is ok


@pytest.mark.parametrize("address, shown", [
    ("192.168.1.50", True), ("10.0.0.5", True), ("172.20.1.1", True), (" 192.168.1.50 ", True),
    ("127.0.0.1", False), ("169.254.3.4", False), ("100.64.1.2", False), ("8.8.8.8", False),
    ("fd12::1", False), ("fe80::1", False), ("Ocupado", False), ("Busy", False), ("", False), (None, False),
])
def test_the_page_s_address(address, shown):
    assert sendgames.shown_address(address) is shown


def test_the_first_address_that_will_do():
    asked = []

    def own():
        asked.append("own")
        return ["127.0.0.1", "192.168.1.77"]
    assert sendgames.page_address(["Ocupado", lambda: "100.64.1.2", own]) == "192.168.1.77"
    assert sendgames.page_address(["192.168.1.50", own]) == "192.168.1.50" and asked == ["own"]  # no more asked
    assert sendgames.page_address(["", lambda: "", lambda: []]) == ""


def test_the_system_s_addresses_are_plain():
    assert isinstance(sendgames.route_address(), str)
    assert all(isinstance(address, str) for address in sendgames.own_addresses())


def test_origins():
    assert sendgames.same_origin(None, "192.168.1.50:8090")
    assert sendgames.same_origin("http://192.168.1.50:8090", "192.168.1.50:8090")
    assert not sendgames.same_origin("http://evil.example", "192.168.1.50:8090")
    assert not sendgames.same_origin("https://192.168.1.50:8090", "192.168.1.50:8090")
    assert not sendgames.same_origin("null", "192.168.1.50:8090")


def test_the_cookie():
    assert sendgames.cookie_token("a=1; kodyfin_send=abc-_9; b=2") == "abc-_9"
    assert sendgames.cookie_token("kodyfin_sendx=1") == ""
    assert sendgames.cookie_token(None) == ""


# ----- pairing -----------------------------------------------------------------------------------------

class Clock(object):
    def __init__(self, now=1000.0):
        self.now = now

    def __call__(self):
        return self.now


def test_wrong_codes_make_a_client_wait():
    clock = Clock()
    limits = sendgames.Limits(clock=clock)
    for _ in range(sendgames.WRONG_PER_CLIENT):
        assert limits.wait("a") == 0
        limits.wrong("a")
        clock.now += 1
    assert 0 < limits.wait("a") <= 60
    assert limits.wait("b") == 0  # another client still may
    clock.now += 60
    assert limits.wait("a") == 0


def test_wrong_codes_from_everyone_make_everyone_wait():
    clock = Clock()
    limits = sendgames.Limits(clock=clock)
    for n in range(sendgames.WRONG_IN_ALL):
        limits.wrong("client{}".format(n))
    assert limits.wait("someone else") > 0


def test_a_right_code_forgives():
    limits = sendgames.Limits(clock=Clock())
    for _ in range(sendgames.WRONG_PER_CLIENT - 1):
        limits.wrong("a")
    limits.forgive("a")
    limits.wrong("a")
    assert limits.wait("a") == 0


def test_many_addresses_never_grow_the_memory():
    limits = sendgames.Limits(clock=Clock())
    for n in range(sendgames.MAX_CLIENTS + 50):
        limits.wrong("10.0.{}.{}".format(n // 256, n % 256))
    assert len(limits.tries) <= sendgames.MAX_CLIENTS


def make_pairing(tmp_path, codes=(4821,)):
    codes = list(codes)
    tokens = iter("token{:040d}".format(n) for n in range(100))
    return sendgames.Pairing(str(tmp_path / "profile" / sendgames.DEVICES), clock=lambda: 1764600000,
                             monotonic=Clock(), randbelow=lambda top: codes.pop(0) % top,
                             token=lambda size: next(tokens))


def test_the_code_lives_only_while_the_dialog_shows(tmp_path):
    pairing = make_pairing(tmp_path, codes=(7, 4821))
    assert pairing.pair("a", "0007") == ("closed", None)
    assert pairing.open() == "0007"
    assert pairing.open() == "4821"  # each opening its own
    assert pairing.pair("a", "0007") == ("wrong", None)
    pairing.close()
    assert pairing.pair("a", "4821") == ("closed", None)


def test_a_right_code_pairs_and_only_the_hash_is_kept(tmp_path):
    pairing = make_pairing(tmp_path)
    pairing.open()
    outcome, token = pairing.pair("a", "4821")
    assert outcome == "paired" and len(token) >= 43
    stored = (tmp_path / "profile" / sendgames.DEVICES).read_text(encoding="utf-8")
    assert token not in stored and sendgames.digest(token) in stored
    assert pairing.valid(token) and not pairing.valid(token + "x") and not pairing.valid("")
    again = sendgames.Pairing(pairing.path)  # what the next run reads
    assert again.valid(token) and again.count() == 1
    again.forget()
    assert not again.valid(token) and sendgames.Pairing(pairing.path).count() == 0


@pytest.mark.parametrize("typed", ["482", "48210", "48 1", "４８２１", None, 4821])
def test_codes_that_are_not_four_digits_are_wrong(tmp_path, typed):
    pairing = make_pairing(tmp_path)
    pairing.open()
    assert pairing.pair("a", typed) == ("wrong", None)


def test_the_fifth_wrong_code_says_wait(tmp_path):
    pairing = make_pairing(tmp_path)
    pairing.open()
    answers = [pairing.pair("a", "0000")[0] for _ in range(sendgames.WRONG_PER_CLIENT)]
    assert answers == ["wrong"] * (sendgames.WRONG_PER_CLIENT - 1) + ["wait"]
    assert pairing.pair("a", "4821")[0] == "wait"  # even the right one waits


def test_paired_browsers_are_capped(tmp_path):
    pairing = make_pairing(tmp_path, codes=[4821] * (sendgames.MAX_DEVICES + 3))
    tokens = []
    for _ in range(sendgames.MAX_DEVICES + 2):
        pairing.open()
        tokens.append(pairing.pair("a", "4821")[1])
    assert pairing.count() == sendgames.MAX_DEVICES
    assert not pairing.valid(tokens[0]) and pairing.valid(tokens[-1])


def test_a_damaged_file_pairs_nobody(tmp_path):
    path = tmp_path / sendgames.DEVICES
    for text in ("not json", '{"devices": "x"}', '{"devices": [{"hash": 1}, {"hash": "short"}]}', "[]"):
        path.write_text(text, encoding="utf-8")
        assert sendgames.Pairing(str(path)).count() == 0


# ----- pace and page -----------------------------------------------------------------------------------

def test_the_pace_while_something_plays():
    clock = Clock(0.0)
    pace = sendgames.Pace(rate=2 << 20, clock=clock)
    assert pace.wait(1 << 20) == pytest.approx(0.5)
    assert pace.wait(1 << 20) == pytest.approx(1.0)  # the two together: a second's worth
    clock.now = 5.0
    assert pace.wait(1 << 20) == pytest.approx(0.5)  # unused meanwhile: afresh
    pace.reset()
    assert pace.wait(2 << 20) == pytest.approx(1.0)


def test_css_colours_come_from_the_palette():
    css = sendgames.css_colours(palette.colours("dark", "mint"), ("ground", "accent", "herotrack"))
    assert css == "--accent:#5EE6B8;--ground:#0A0B0E;--herotrack:rgba(244,245,247,0.200)"


def test_the_page_uses_no_colour_outside_the_palette():
    # CLAUDE.md: never a literal colour; the page's come from kodyfin.palette as the server serves it
    text = PAGE.read_text(encoding="utf-8")
    assert not re.findall(r"#[0-9a-fA-F]{3,8}\b", text)
    assert not re.findall(r"rgba?\(|hsla?\(", text)
    names = set(re.findall(r"var\(--([a-z]+)\)", text))
    assert names and names <= set(palette.colours())


def test_render_page_fills_its_places():
    template = "<html lang=\"KODYFIN_LANG\"><style nonce=\"KODYFIN_NONCE\">:root{/*KODYFIN_PALETTE*/}</style>" \
               "<script type=\"application/json\">KODYFIN_TEXTS</script>"
    page = sendgames.render_page(template, "n0nce", "--ground:#000", {"title": "</script><b>x"}, "es")
    assert 'lang="es"' in page and 'nonce="n0nce"' in page and ":root{--ground:#000}" in page
    assert "</script><b>" not in page.split("application/json\">", 1)[1].rsplit("</script>", 1)[0]


def test_the_real_page_has_every_place():
    text = PAGE.read_text(encoding="utf-8")
    for place in ("KODYFIN_LANG", "KODYFIN_NONCE", "/*KODYFIN_PALETTE*/", "KODYFIN_TEXTS"):
        assert place in text
    assert "style=" not in text  # the CSP allows no style attribute: only the nonce's style and the CSSOM
    assert text.count("<script") == 2 and 'nonce="KODYFIN_NONCE"' in text


# ----- a real bridge ------------------------------------------------------------------------------------

class Host(sendgames.Hooks):
    def __init__(self):
        self.statuses, self.scans, self.logs, self.is_playing = [], 0, [], False
        self.scanned = []  # the names each scan gave

    def texts(self):
        return {"title": "Enviar juegos · Kodyfin", "eyebrow": "Enviar juegos a la tele"}

    def palette(self):
        return sendgames.css_colours(palette.colours("dark", "mint"))

    def playing(self):
        return self.is_playing

    def status(self, status):
        self.statuses.append(status)

    def scan(self, names=()):
        self.scans += 1
        self.scanned.append(list(names))

    def log(self, message):
        self.logs.append(message)


@pytest.fixture
def bridge(tmp_path, monkeypatch):
    root = tmp_path / "Juegos"
    host = Host()
    pairing = make_pairing(tmp_path, codes=[4821] * 50)
    server = sendgames.Bridge(str(root), pairing, PAGE.read_text(encoding="utf-8"), str(FONTS), host,
                              ports=(0,), host="127.0.0.1")
    server.start()
    server.root_path, server.host_hooks = root, host
    yield server
    server.stop()


def ask(bridge, method, path, body=None, headers=None, timeout=10):
    connection = http.client.HTTPConnection("127.0.0.1", bridge.port, timeout=timeout)
    try:
        connection.request(method, path, body=body, headers=headers or {})
        response = connection.getresponse()
        data = response.read()
        return response.status, dict(response.getheaders()), data
    finally:
        connection.close()


def pair(bridge):
    bridge.pairing.open()
    status, headers, data = ask(bridge, "POST", "/api/pair", json.dumps({"code": "4821"}),
                                {"Content-Type": "application/json"})
    assert status == 200, data
    cookie = headers["Set-Cookie"]
    assert "HttpOnly" in cookie and "SameSite=Strict" in cookie and "Path=/" in cookie
    return {"Cookie": cookie.split(";", 1)[0]}


def upload(bridge, cookie, name, data, **extra):
    path = "/api/upload?name={}&size={}".format(urllib.parse.quote(name), extra.pop("size", len(data)))
    headers = dict(cookie)
    headers.update(extra.pop("headers", {}))
    status, _, body = ask(bridge, "PUT", path, data, headers)
    return status, json.loads(body or b"{}")


def test_the_page_is_served_with_its_policy(bridge):
    status, headers, data = ask(bridge, "GET", "/")
    page = data.decode("utf-8")
    assert status == 200 and headers["Content-Type"].startswith("text/html")
    nonce = headers["Content-Security-Policy"].split("'nonce-", 1)[1].split("'", 1)[0]
    assert 'nonce="{}"'.format(nonce) in page and "KODYFIN_" not in page
    assert "--ground:#0A0B0E" in page and "Enviar juegos a la tele" in page
    assert headers["X-Frame-Options"] == "DENY" and headers["Cache-Control"] == "no-store"
    assert ask(bridge, "GET", "/")[1]["Content-Security-Policy"] != headers["Content-Security-Policy"]


def test_fonts_by_name_only(bridge):
    status, headers, data = ask(bridge, "GET", "/fonts/Inter-Regular.ttf")
    assert status == 200 and headers["Content-Type"] == "font/ttf" and len(data) > 10000
    for path in ("/fonts/OFL-Inter.txt", "/fonts/../addon.xml", "/fonts/%2e%2e/addon.xml", "/fonts/"):
        assert ask(bridge, "GET", path)[0] == 404


def test_without_a_token_nothing_but_the_page_and_the_code(bridge):
    status, _, data = ask(bridge, "GET", "/api/state")
    state = json.loads(data)
    assert status == 200 and state["paired"] is False and ".nes" in state["extensions"] and not state["open"]
    assert state["free"] == 0  # the room left is a paired browser's to know
    assert ask(bridge, "GET", "/api/check?name=a.nes&size=3")[0] == 401
    status, answer = upload(bridge, {}, "a.nes", b"abc")
    assert status == 401 and answer["error"] == "pair"
    status, answer = upload(bridge, {"Cookie": "kodyfin_send=forged"}, "a.nes", b"abc")
    assert status == 401
    assert ask(bridge, "POST", "/api/done", b"{}")[0] == 401
    assert not bridge.root_path.exists() or not any(bridge.root_path.iterdir())


def test_another_host_or_origin_is_refused(bridge):
    assert ask(bridge, "GET", "/", headers={"Host": "attacker.example:8090"})[0] == 403
    bridge.pairing.open()
    status, _, data = ask(bridge, "POST", "/api/pair", json.dumps({"code": "4821"}),
                          {"Origin": "http://attacker.example"})
    assert status == 403 and json.loads(data)["error"] == "origin"


def test_pairing_over_http(bridge):
    body = json.dumps({"code": "4821"})
    assert json.loads(ask(bridge, "POST", "/api/pair", body)[2])["error"] == "closed"  # no dialog
    bridge.pairing.open()
    status, _, data = ask(bridge, "POST", "/api/pair", json.dumps({"code": "1111"}))
    assert status == 403 and json.loads(data)["error"] == "wrong"
    for _ in range(sendgames.WRONG_PER_CLIENT - 2):
        ask(bridge, "POST", "/api/pair", json.dumps({"code": "1111"}))
    status, headers, data = ask(bridge, "POST", "/api/pair", json.dumps({"code": "1111"}))
    assert status == 429 and json.loads(data)["wait"] > 0 and int(headers["Retry-After"]) > 0
    assert ask(bridge, "POST", "/api/pair", body)[0] == 429  # the right code waits too
    assert ask(bridge, "POST", "/api/pair", "not json")[0] == 429
    bridge.pairing.limits.tries.clear()
    bridge.pairing.limits.everyone.clear()
    cookie = pair(bridge)
    assert json.loads(ask(bridge, "GET", "/api/state", headers=cookie)[2])["paired"] is True
    assert ask(bridge, "POST", "/api/pair", "x" * 300)[0] == 400


def test_an_upload_lands_whole_and_the_same_again_is_skipped(bridge):
    cookie = pair(bridge)
    data = os.urandom(3 * sendgames.CHUNK + 12345)
    status, answer = upload(bridge, cookie, "Chrono Trigger (USA).sfc", data)
    assert status == 201 and answer == {"status": "sent", "name": "Chrono Trigger (USA).sfc"}
    assert (bridge.root_path / "Chrono Trigger (USA).sfc").read_bytes() == data
    assert not list(bridge.root_path.glob("*.part"))
    check = json.loads(ask(bridge, "GET", "/api/check?name=Chrono%20Trigger%20(USA).sfc&size={}".format(len(data)),
                           headers=cookie)[2])
    assert check["status"] == "exists"
    status, answer = upload(bridge, cookie, "Chrono Trigger (USA).sfc", data)
    assert status == 200 and answer["status"] == "exists"
    status, answer = upload(bridge, cookie, "chrono trigger (usa).sfc", b"another file")
    assert status == 201 and answer["name"] == "chrono trigger (usa) (2).sfc"


def test_a_game_already_sorted_into_its_folder_is_there_too(bridge):
    cookie = pair(bridge)
    (bridge.root_path / "Super Nintendo").mkdir(parents=True)
    (bridge.root_path / "Super Nintendo" / "Zelda.sfc").write_bytes(b"z" * 64)
    check = json.loads(ask(bridge, "GET", "/api/check?name=Zelda.sfc&size=64", headers=cookie)[2])
    assert check["status"] == "exists"


@pytest.mark.parametrize("name, size, length, status, reason", [
    ("readme.txt", 3, "3", 415, "type"),
    ("..", 3, "3", 400, "name"),
    ("a.nes", 3, "2", 400, "length"),
    ("a.iso", sendgames.MAX_FILE + 1, "3", 413, "big"),
])
def test_uploads_refused_write_nothing(bridge, name, size, length, status, reason):
    cookie = pair(bridge)
    got, answer = upload(bridge, cookie, name, b"abc", size=size, headers={"Content-Length": length})
    assert (got, answer.get("error")) == (status, reason)
    assert not any(bridge.root_path.iterdir())


def test_no_room_left_says_so(bridge, monkeypatch):
    cookie = pair(bridge)
    real = sendgames.shutil.disk_usage

    def tight(path):
        usage = real(path)
        return usage._replace(free=sendgames.KEEP_FREE + 100)

    monkeypatch.setattr(sendgames.shutil, "disk_usage", tight)
    check = json.loads(ask(bridge, "GET", "/api/check?name=a.iso&size=1000", headers=cookie)[2])
    assert check["status"] == "refused" and check["reason"] == "space" and check["free"] == 100
    status, answer = upload(bridge, cookie, "a.iso", b"x" * 1000)
    assert status == 507 and answer["error"] == "space"
    assert upload(bridge, cookie, "b.nes", b"x" * 50)[0] == 201  # a small one still fits


def raw_upload(bridge, cookie, name, size, send):
    """An upload whose body stops after send bytes: the connection closes there."""
    sock = socket.create_connection(("127.0.0.1", bridge.port), timeout=5)
    head = ("PUT /api/upload?name={}&size={} HTTP/1.1\r\nHost: 127.0.0.1:{}\r\nContent-Length: {}\r\n{}: {}\r\n\r\n"
            .format(name, size, bridge.port, size, "Cookie", cookie["Cookie"]))
    sock.sendall(head.encode("ascii") + b"x" * send)
    return sock


def wait_until(condition, seconds=5.0):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if condition():
            return True
        time.sleep(0.02)
    return condition()


def test_a_cut_upload_leaves_nothing(bridge):
    cookie = pair(bridge)
    sock = raw_upload(bridge, cookie, "Cut.nes", 5 * sendgames.CHUNK, sendgames.CHUNK + 100)
    assert wait_until(lambda: list(bridge.root_path.glob("*.part")))  # it was being written
    sock.close()
    assert wait_until(lambda: not list(bridge.root_path.glob("*")))
    # The handler deletes the .part, then forgets the upload and logs it: wait for each, as a slow
    # CI runner caught the moment in between
    assert wait_until(lambda: not bridge.flight)
    assert wait_until(lambda: any("cut short" in line for line in bridge.host_hooks.logs))


def test_stopping_cuts_an_upload_at_once(bridge):
    cookie = pair(bridge)
    sock = raw_upload(bridge, cookie, "Slow.nes", 5 * sendgames.CHUNK, 1000)
    assert wait_until(lambda: list(bridge.root_path.glob("*.part")))
    started = time.monotonic()
    bridge.stop()
    assert time.monotonic() - started < 1.0  # Kodi's GUI waits for a service it stops
    assert not list(bridge.root_path.glob("*"))
    sock.close()
    with pytest.raises(OSError):
        socket.create_connection(("127.0.0.1", bridge.port), timeout=1).close()


def test_a_batch_ends_with_one_scan_and_the_count(bridge):
    cookie = pair(bridge)
    for n in range(3):
        assert upload(bridge, cookie, "game{}.gb".format(n), b"g" * (n + 1))[0] == 201
    receiving = [status for status in bridge.host_hooks.statuses if status["state"] == "receiving"]
    assert receiving and receiving[-1]["name"] == "game2.gb"
    assert bridge.host_hooks.scans == 0  # not after each file
    assert ask(bridge, "POST", "/api/done", b"{}", cookie)[0] == 200
    bridge.tick()
    assert bridge.host_hooks.scans == 1
    assert bridge.host_hooks.scanned[-1] == ["game0.gb", "game1.gb", "game2.gb"]  # the intake moves them at once
    assert bridge.host_hooks.statuses[-1] == {"state": "done", "count": 3}
    bridge.tick()
    assert bridge.host_hooks.scans == 1  # once


def test_a_batch_the_page_never_ends_is_scanned_after_a_quiet_while(bridge, monkeypatch):
    cookie = pair(bridge)
    assert upload(bridge, cookie, "a.gb", b"a")[0] == 201
    bridge.tick()
    assert bridge.host_hooks.scans == 0
    bridge.last_activity -= sendgames.SCAN_QUIET + 1
    bridge.tick()
    assert bridge.host_hooks.scans == 1


def test_a_batch_of_files_already_there_asks_no_scan(bridge):
    cookie = pair(bridge)
    (bridge.root_path).mkdir(exist_ok=True)
    (bridge.root_path / "a.gb").write_bytes(b"a")
    assert upload(bridge, cookie, "a.gb", b"a")[1]["status"] == "exists"
    ask(bridge, "POST", "/api/done", b"{}", cookie)
    bridge.tick()
    assert bridge.host_hooks.scans == 0


def test_what_the_bridge_finishes_the_intake_moves_at_once(bridge):
    # The contract with the intake: whole files in Juegos' top level, named in the scan, so its plan moves them
    # with no wait for them to hold still (gamesservice.py joins a name to Juegos, as here)
    cookie = pair(bridge)
    cart = b"NES\x1a" + bytes(12) + bytes(16384)  # an invented cart: a header and nothing in it
    assert upload(bridge, cookie, "Invented Quest (Europe).nes", cart)[0] == 201
    assert upload(bridge, cookie, "Invented Racer (Europe).gba", bytes(4096))[0] == 201
    ask(bridge, "POST", "/api/done", b"{}", cookie)
    bridge.tick()
    root = str(bridge.root_path)
    inbox = [(root, 2, True)]
    waiting, report = games.plan(root, {}, boxes=inbox)
    assert not waiting and len(report.waiting) == 2  # unnamed, just written: they would wait their turn
    ready = [os.path.join(root, name) for name in bridge.host_hooks.scanned[-1]]
    moves, _ = games.plan(root, {}, ready=ready, boxes=inbox)
    assert sorted(os.path.relpath(move.target, root) for move in moves) == [
        os.path.join("Game Boy Advance", "Invented Racer (Europe).gba"), os.path.join("NES", "Invented Quest (Europe).nes")]


def test_a_batch_that_sent_nothing_leaves_no_end_for_the_next(bridge):
    cookie = pair(bridge)
    bridge.root_path.mkdir(exist_ok=True)
    (bridge.root_path / "a.gb").write_bytes(b"a")
    assert upload(bridge, cookie, "a.gb", b"a")[1]["status"] == "exists"
    ask(bridge, "POST", "/api/done", b"{}", cookie)  # its end: nothing came
    assert upload(bridge, cookie, "b.gb", b"b")[0] == 201  # the next batch's first file
    bridge.tick()  # between its files: not its end
    assert bridge.host_hooks.scans == 0
    assert upload(bridge, cookie, "c.gb", b"c")[0] == 201
    ask(bridge, "POST", "/api/done", b"{}", cookie)
    bridge.tick()
    assert bridge.host_hooks.scans == 1 and bridge.host_hooks.statuses[-1] == {"state": "done", "count": 2}


def test_writes_keep_a_pace_while_something_plays(bridge):
    cookie = pair(bridge)
    clock, slept = Clock(time.monotonic()), []

    def sleep(seconds):
        slept.append(seconds)
        clock.now += seconds

    bridge.clock, bridge.pace.clock, bridge.sleep = clock, clock, sleep
    bridge.host_hooks.is_playing = True
    bridge.playing_seen = (False, clock.now - 10)
    assert upload(bridge, cookie, "Paced.iso", b"p" * (3 * sendgames.CHUNK))[0] == 201
    # three chunks at 2 MiB a second: a second and a half in all, a tenth at a time (a stop is heard at once)
    assert sum(slept) == pytest.approx(1.5, abs=0.01) and max(slept) <= 0.1 + 1e-9
    slept.clear()
    bridge.host_hooks.is_playing = False
    clock.now += 2  # the next look at the player
    assert upload(bridge, cookie, "Free.iso", b"f" * (2 * sendgames.CHUNK))[0] == 201
    assert not slept  # nothing plays: full speed


def test_two_uploads_at_a_time_a_third_waits(bridge, monkeypatch):
    cookie = pair(bridge)
    monkeypatch.setattr(sendgames, "SLOT_WAIT", 0.3)
    first = raw_upload(bridge, cookie, "one.nes", 4 * sendgames.CHUNK, 10)
    second = raw_upload(bridge, cookie, "two.nes", 4 * sendgames.CHUNK, 10)
    assert wait_until(lambda: len(list(bridge.root_path.glob("*.part"))) == 2)
    status, answer = upload(bridge, cookie, "three.nes", b"3")
    assert status == 429 and answer["error"] == "busy"
    first.close()
    second.close()
    assert wait_until(lambda: not list(bridge.root_path.glob("*.part")))
    assert upload(bridge, cookie, "three.nes", b"3")[0] == 201


def test_only_the_home_network_is_answered(bridge):
    assert not bridge.admit(("8.8.8.8", 5555))
    assert bridge.admit(("192.168.1.20", 5555))
    bridge.leave()


def test_a_stale_part_goes_at_start(tmp_path):
    root = tmp_path / "Juegos"
    root.mkdir()
    (root / "Old.nes.part").write_bytes(b"x")
    (root / "keep.txt.part").write_bytes(b"x")
    server = sendgames.Bridge(str(root), make_pairing(tmp_path), "", None, Host(), ports=(0,), host="127.0.0.1")
    server.start()
    try:
        assert sorted(path.name for path in root.iterdir()) == ["keep.txt.part"]
    finally:
        server.stop()


def test_a_busy_port_moves_to_the_next(tmp_path):
    taken = socket.socket()
    taken.bind(("127.0.0.1", 0))
    taken.listen(1)
    port = taken.getsockname()[1]
    server = sendgames.Bridge(str(tmp_path / "J"), make_pairing(tmp_path), "", None, Host(),
                              ports=(port, 0), host="127.0.0.1")
    try:
        assert server.start() != port
    finally:
        server.stop()
        taken.close()
