import hashlib
import json
import xml.etree.ElementTree as ET

from kodyfin import wizard


def test_steps_and_their_order():
    assert wizard.STEPS[0] == "look" and wizard.STEPS[1] == "jellyfin" and wizard.STEPS[-1] == "phone"
    assert set(wizard.OPTIONAL) <= set(wizard.STEPS)
    # Trakt shows only where the installed kodyfin has its device login
    assert "trakt" not in wizard.steps_on({"trakt": False})
    assert wizard.steps_on({}) == list(wizard.STEPS)


def test_state_round_trip(tmp_path):
    folder = str(tmp_path / "profile")
    state = wizard.read_state(folder)
    assert state == {"steps": {}}
    state = wizard.mark(state, "jellyfin", wizard.DONE, "Hola, Marta", now=100)
    state = wizard.mark(state, "tmdb", wizard.SKIPPED, now=101)
    wizard.write_state(folder, state)
    again = wizard.read_state(folder)
    assert wizard.outcome(again, "jellyfin") == wizard.DONE and wizard.note(again, "jellyfin") == "Hola, Marta"
    assert wizard.outcome(again, "tmdb") == wizard.SKIPPED
    assert wizard.outcome(again, "kodi") == wizard.PENDING
    assert wizard.first_open(list(wizard.STEPS), again) == "look"
    assert not wizard.finished(again) and wizard.finished(wizard.finish(again, now=5))
    (tmp_path / "profile" / wizard.STATE_FILE).write_text("[broken", encoding="utf-8")
    assert wizard.read_state(folder) == {"steps": {}}


def test_it_opens_by_itself_only_on_a_new_device():
    assert wizard.should_start({"steps": {}}, signed_in=False)
    assert not wizard.should_start({"steps": {}}, signed_in=True)  # the TV and the PC, set up by hand
    assert not wizard.should_start(wizard.finish({"steps": {}}), signed_in=False)


def test_a_setup_left_halfway_comes_back_until_finished():
    # Signed in by the wizard, then left at TMDb: it opens again at the next start, signed in
    state = wizard.mark(wizard.begin({"steps": {}}, now=10), "jellyfin", wizard.DONE, "Hola, Marta", now=20)
    assert wizard.started(state) and wizard.should_start(state, signed_in=True)
    assert wizard.begin(state, now=99)["started"] == 10  # the first time counts
    assert not wizard.should_start(wizard.finish(state), signed_in=True)
    steps = list(wizard.STEPS)
    assert wizard.resumes(steps, state)
    assert wizard.first_open([s for s in steps if s != "look"], state) == "tmdb"
    # The language and the look alone, or a welcome left with Back, is no setup begun
    looks = wizard.mark({"steps": {}}, "look", wizard.DONE, now=5)
    assert not wizard.resumes(steps, looks) and not wizard.resumes(steps, wizard.begin(looks))


def test_the_welcome_asks_for_what_the_steps_left_need():
    steps = list(wizard.STEPS)
    assert wizard.needs(steps, {"steps": {}}) == ["jellyfin", "tmdb", "trakt+opensubtitles"]
    state = wizard.mark({"steps": {}}, "jellyfin", wizard.DONE)
    state = wizard.mark(state, "trakt", wizard.SKIPPED)
    assert wizard.needs(steps, state) == ["tmdb", "opensubtitles"]
    assert wizard.needs([s for s in steps if s != "trakt"], {"steps": {}}) == ["jellyfin", "tmdb", "opensubtitles"]
    for step in steps:
        state = wizard.mark(state, step, wizard.DONE)
    assert wizard.needs(steps, state) == []


def test_why_an_address_did_not_answer():
    import socket
    assert wizard.address_problem([socket.gaierror(11001, "getaddrinfo failed")] * 2, has_network=False) == "nonetwork"
    assert wizard.address_problem([socket.gaierror(-2, "Name or service not known")] * 2, True) == "notfound"
    assert wizard.address_problem([ConnectionRefusedError(), socket.timeout()], True) == "noanswer"
    assert wizard.address_problem([socket.gaierror(-2, "x"), None], True) == "noanswer"  # one answered, not Jellyfin
    assert wizard.address_problem([], True) == "noanswer"


def test_the_opensubtitles_add_ons_verdicts():
    assert wizard.opensubtitles_verdict("OK (Free User)") == "ok"
    assert wizard.opensubtitles_verdict("Error 401 (Invalid credentials)") == "refused"
    assert wizard.opensubtitles_verdict("Error 400 (Bad username)") == "email"
    assert wizard.opensubtitles_verdict("Error 429 (Rate limit exceeded)") == "busy"
    assert wizard.opensubtitles_verdict("Error (Server/Network issue)") == "unreachable"
    assert wizard.opensubtitles_verdict("Error (Connection failed)") == "unreachable"
    assert wizard.opensubtitles_verdict("") == "unknown"


def test_a_trakt_client_id_is_one_long_word():
    assert wizard.looks_like_client_id("c" * 64)
    assert wizard.looks_like_client_id("  " + "Ab3_-x" * 7 + "q  ")  # 43 characters, pasted with spaces round
    assert not wizard.looks_like_client_id("abc123")
    assert not wizard.looks_like_client_id("c" * 30 + " " + "c" * 30)
    assert not wizard.looks_like_client_id("https://trakt.tv/oauth/applications/123")


def test_position():
    steps = wizard.steps_on({"trakt": False})
    assert wizard.position(steps, "jellyfin") == (2, 6)


def test_jellycons_device_id_is_the_one_it_sends():
    client_id = "f0e1d2c3b4a5f0e1d2c3b4a5f0e1d2c3"
    device = wizard.jellycon_device_id(client_id, "Marta")
    assert device == client_id + "-" + hashlib.md5(b"Marta").hexdigest()
    assert wizard.jellycon_device_id(client_id, "Ñora").endswith(hashlib.md5("Ñora".encode("utf-8")).hexdigest())
    assert len(wizard.new_client_id()) == 32


def test_jellycons_settings_file_reads_as_kodis():
    values = list(wizard.jellycon_login_settings("https://jf.example.org", "Marta")) + [("odd", 'a<b>&"c')]
    text = wizard.settings_file(values)
    root = ET.fromstring(text)
    assert root.tag == "settings" and root.get("version") == "2"  # Kodi 21 reads up to 2, 22 up to 4
    read = {setting.get("id"): setting.text for setting in root}
    assert read["server_address"] == "https://jf.example.org" and read["username"] == "Marta"
    assert read["save_user_to_settings"] == "true"
    # JellyCon offers its speed test (in English) for an address not in this setting
    assert "https://jf.example.org" in read["server_speed_check_data"]
    assert read["odd"] == 'a<b>&"c'


def test_jellycons_auth_file_keeps_other_users():
    first = wizard.auth_file("", "Marta", "u1", "t1")
    assert json.loads(first) == {"Marta": {"user_id": "u1", "token": "t1"}}
    both = wizard.auth_file(json.dumps({"Otro": {"user_id": "u2", "token": "t2"}}), "Marta", "u1", "t3")
    assert json.loads(both) == {"Otro": {"user_id": "u2", "token": "t2"}, "Marta": {"user_id": "u1", "token": "t3"}}
    assert json.loads(wizard.auth_file("{broken", "Marta", "u1", "t1")) == {"Marta": {"user_id": "u1", "token": "t1"}}
    assert first.startswith("{\n    ")  # as JellyCon writes it


def test_a_jellycon_session_already_there_is_kept():
    settings = {"server_address": "https://jf.example.org/", "username": "Marta", "save_user_to_settings": "true"}
    auth = json.dumps({"Marta": {"user_id": "u1", "token": "tok"}})
    assert wizard.jellycon_session(settings, auth, "https://jf.example.org", "Marta") == "tok"
    assert wizard.jellycon_session(settings, auth, "https://other.example.org", "Marta") is None
    assert wizard.jellycon_session(settings, auth, "https://jf.example.org", "Otro") is None
    assert wizard.jellycon_session(dict(settings, save_user_to_settings="false"), auth,
                                   "https://jf.example.org", "Marta") is None
    assert wizard.jellycon_session(settings, "", "https://jf.example.org", "Marta") is None


def test_a_settings_file_merges_with_what_was_there():
    old_style = '<settings><setting id="server_address" value="http://old" /><setting id="log_debug" value="true" /></settings>'
    assert wizard.read_settings_file(old_style) == {"server_address": "http://old", "log_debug": "true"}
    new_style = '<settings version="4"><setting id="username" default="true" /><setting id="hide_watched">false</setting></settings>'
    assert wizard.read_settings_file(new_style) == {"username": "", "hide_watched": "false"}
    assert wizard.read_settings_file("") == {} and wizard.read_settings_file("<broken") == {}
    merged = wizard.merged_settings(old_style, [("server_address", "https://jf.example.org"), ("username", "Marta")])
    assert wizard.read_settings_file(merged) == {"server_address": "https://jf.example.org", "log_debug": "true",
                                                "username": "Marta"}
