"""Ajustes (kodyfin.preferences): its choices, their labels and the Quick Connect sign-in."""

import json

import pytest

from kodyfin import jellyfin, preferences

TEXTS = preferences.Texts(
    languages={"spanish": "Español", "english": "Inglés", "japanese": "Japonés"},
    original="Idioma original", media_default="Predeterminado en el contenido",
    interface="Idioma de la interfaz", forced="Solo forzados", none="Ninguno",
    foreign="{language} si el audio es otro", always="{language} siempre",
    skips={"intro_skip.binge": "Preguntar, y sola al ver seguidos", "intro_skip.binge.row": "Preguntar · sola al ver seguidos",
           "intro_skip.ask": "Preguntar siempre", "intro_skip.auto": "Saltar sola", "intro_skip.off": "No avisar",
           "recap_skip.recent": "Solo si acabas de ver el anterior", "recap_skip.ask": "Preguntar siempre",
           "next_countdown.10": "En 10 s", "next_countdown.off": "Sin cuenta atrás", "film_end.show": "Mostrar"},
    all_libraries="Todas", some_libraries="{shown} de {total}", minutes="{0:d} min")


def test_audio_goes_to_kodi_by_its_english_name_and_back():
    assert preferences.audio_value("spanish") == "Spanish"
    assert preferences.audio_value("original") == "original"
    assert preferences.audio_choice("Spanish") == "spanish"
    assert preferences.audio_choice("mediadefault") == "mediadefault"
    assert preferences.audio_choice("") == "mediadefault"  # Kodi's default
    # A language Ajustes does not list, set in Kodi's own window, keeps Kodi's name
    assert preferences.audio_choice("Abkhazian") == "Abkhazian"
    for choice in preferences.AUDIO:
        assert preferences.audio_choice(preferences.audio_value(choice)) == choice


def test_every_subtitle_choice_reads_back_from_kodis_settings_and_the_services_rule():
    for choice in preferences.SUBTITLES:
        language, hide_same, auto = preferences.subtitle_settings(choice)
        assert preferences.subtitle_choice(language, hide_same, auto) == choice


def test_the_services_rule_reads_as_the_interface_language_when_the_audio_differs():
    # The rule on decides whatever Kodi says; Kodi keeps the forced ones meanwhile
    assert preferences.subtitle_choice("none", False, True) == "foreign"
    assert preferences.subtitle_settings("foreign") == ("forced_only", False, True)
    assert preferences.subtitle_language("forced_only", "Spanish") == "spanish"
    assert preferences.subtitle_label("foreign", "spanish", TEXTS) == "Español si el audio es otro"


def test_subtitles_name_the_interface_language_unless_kodi_names_another():
    assert preferences.subtitle_language("default", "Spanish") == "spanish"
    assert preferences.subtitle_language("English", "Spanish") == "english"
    choice = preferences.subtitle_choice("default", True)
    assert preferences.subtitle_label(choice, "spanish", TEXTS) == "Español si el audio es otro"
    assert preferences.subtitle_label("always", "english", TEXTS) == "Inglés siempre"
    assert preferences.subtitle_label("forced", "spanish", TEXTS) == "Solo forzados"
    assert preferences.subtitle_label("none", "spanish", TEXTS) == "Ninguno"


def test_language_names_come_from_our_list_or_stay_kodis():
    assert preferences.language_name("japanese", TEXTS) == "Japonés"
    assert preferences.language_name("original", TEXTS) == "Idioma original"
    assert preferences.language_name("Abkhazian", TEXTS) == "Abkhazian"


def test_the_clock_reads_kodis_setting_the_region_and_the_skin():
    assert preferences.clock_choice("24hours", False, False) == "24"
    assert preferences.clock_choice("12hours", False, True) == "12"
    # "regional": the region decides (Canarias, the language pack's, is 12 hours)
    assert preferences.clock_choice("regional", False, False) == "12"
    assert preferences.clock_choice("regional", False, True) == "24"
    assert preferences.clock_choice("24hours", True, True) == "hidden"
    assert preferences.CLOCK_VALUES == {"24": "24hours", "12": "12hours"}


def test_the_look_is_a_colour_theme_and_oscuro_with_mint_the_default():
    assert preferences.look_of("SKINDEFAULT") == ("dark", "mint")
    assert preferences.look_of("Something else") == ("dark", "mint")
    assert preferences.look_of("") == ("dark", "mint")
    # The accents picked before the modes came keep their themes: Oscuro with them
    assert preferences.look_of("Blue") == ("dark", "blue")
    assert preferences.look_of("lavender.xml") == ("dark", "lavender")
    assert preferences.look_of("Amber") == ("dark", "amber")
    assert preferences.look_of("Coral on white") == ("light", "coral")
    assert preferences.look_of("Mint on black.xml") == ("black", "mint")
    names = {preferences.theme_for(mode, accent) for mode in preferences.MODES for accent in preferences.ACCENTS}
    assert len(names) == len(preferences.MODES) * len(preferences.ACCENTS)
    for mode in preferences.MODES:
        for accent in preferences.ACCENTS:
            assert preferences.look_of(preferences.theme_for(mode, accent)) == (mode, accent)


def test_a_pick_keeps_the_other_half_of_the_look():
    assert preferences.pick_theme("Blue", mode="light") == "Blue on white"
    assert preferences.pick_theme("Blue on white", accent="mint") == "Mint on white"
    assert preferences.pick_theme("Lime on black", mode="dark") == "Lime"
    assert preferences.pick_theme("Mint on white", mode="dark") == "SKINDEFAULT"
    assert preferences.pick_theme("SKINDEFAULT", accent="mint") is None  # nothing changes
    assert preferences.pick_theme("Coral", mode="dark") is None


def test_a_delay_kodi_holds_shows_as_the_nearest_listed():
    assert preferences.delay_choice(5) == 5
    assert preferences.delay_choice("7") == 5
    assert preferences.delay_choice(45) == 30
    assert preferences.delay_choice(None) == 5


def test_hidden_libraries_are_stored_as_ids_joined_by_commas():
    assert preferences.hidden_ids("") == []
    assert preferences.hidden_ids("b,a") == ["b", "a"]
    assert preferences.stored_ids(["b", "a", "b"]) == "a,b"
    assert preferences.libraries_label(12, 12, TEXTS) == "Todas"
    assert preferences.libraries_label(9, 12, TEXTS) == "9 de 12"


def test_addresses_get_a_scheme_and_show_their_host():
    assert preferences.normal_address(" jellyfin.example.org/ ") == "https://jellyfin.example.org"
    assert preferences.normal_address("http://192.168.1.5:8096") == "http://192.168.1.5:8096"
    assert preferences.host_of("https://jellyfin.example.org:8920/base") == "jellyfin.example.org"
    assert preferences.host_of("") == ""


class FakeServer:
    """Quick Connect as Jellyfin answers it: approved after a number of polls."""

    def __init__(self, enabled=True, approve_after=2, fail=None):
        self.enabled = enabled
        self.approve_after = approve_after
        self.fail = fail
        self.polls = 0
        self.logged_in = None

    def quick_connect_enabled(self):
        if self.fail == "enabled":
            raise jellyfin.JellyfinError("down")
        return self.enabled

    def quick_connect_start(self):
        return {"Secret": "s3cret", "Code": "123456"}

    def quick_connect_state(self, secret):
        assert secret == "s3cret"
        self.polls += 1
        if self.fail == "poll":
            raise jellyfin.JellyfinError("gone", status=404)
        return {"Authenticated": self.polls >= self.approve_after}

    def authenticate_quick_connect(self, secret):
        self.logged_in = secret
        return {"AccessToken": "token", "User": {"Id": "u1", "Name": "Ana"}}


def run(server, cancel_after=None, give_up=600.0):
    shown, waits = [], []
    clock = [0.0]

    def wait(seconds):
        waits.append(seconds)
        clock[0] += seconds
        return False

    def cancelled():
        return cancel_after is not None and len(waits) >= cancel_after

    result = preferences.sign_in(server, shown.append, wait, cancelled, give_up=give_up, clock=lambda: clock[0])
    return result, shown, waits


def test_sign_in_shows_the_code_and_logs_in_once_approved():
    server = FakeServer(approve_after=3)
    result, shown, waits = run(server)
    assert shown == ["123456"]
    assert server.polls == 3 and waits == [3.0, 3.0, 3.0]
    assert server.logged_in == "s3cret"
    assert result["User"]["Name"] == "Ana"


def test_sign_in_stops_when_the_dialog_closes():
    server = FakeServer(approve_after=99)
    result, _, _ = run(server, cancel_after=2)
    assert result is None and server.logged_in is None


def test_sign_in_says_why_it_could_not():
    with pytest.raises(preferences.SignInError) as off:
        run(FakeServer(enabled=False))
    assert off.value.reason == "off"
    with pytest.raises(preferences.SignInError) as down:
        run(FakeServer(fail="enabled"))
    assert down.value.reason == "unreachable"
    with pytest.raises(preferences.SignInError) as gone:
        run(FakeServer(fail="poll"))
    assert gone.value.reason == "expired"
    with pytest.raises(preferences.SignInError) as late:
        run(FakeServer(approve_after=999), give_up=10)
    assert late.value.reason == "expired"


def test_a_client_without_a_token_sends_none_and_bodies_go_as_json():
    sent = []
    api = jellyfin.Client("https://jellyfin.example.org", "", "", "device", version="1.0")

    def request(method, target, headers, body=None):
        sent.append((method, target, headers, body))
        return b'{"AccessToken": "t", "User": {"Id": "u", "Name": "Ana"}}'

    api._request = request
    api.authenticate_quick_connect("s3cret")
    method, target, headers, body = sent[0]
    assert method == "POST" and target == "/Users/AuthenticateWithQuickConnect"
    assert "Token=" not in headers["Authorization"]
    assert headers["Content-Type"] == "application/json"
    assert json.loads(body.decode("utf-8")) == {"Secret": "s3cret"}
    api.token = "abc"
    api.logout()
    assert sent[1][0] == "POST" and sent[1][1] == "/Sessions/Logout" and sent[1][3] is None
    assert 'Token="abc"' in sent[1][2]["Authorization"]


def test_every_look_has_its_colour_theme_in_the_skin():
    import xml.etree.ElementTree as ET
    from pathlib import Path
    from kodyfin import palette
    colors = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "colors"
    defaults = {c.get("name"): c.text for c in ET.parse(colors / "defaults.xml").iter("color")}
    assert defaults == palette.colours("dark", "mint")
    for mode in preferences.MODES:
        for accent in preferences.ACCENTS:
            theme = preferences.theme_for(mode, accent)
            if theme == "SKINDEFAULT":
                continue
            # Kodi loads a theme over defaults.xml, as here
            loaded = dict(defaults)
            loaded.update({c.get("name"): c.text for c in ET.parse(colors / (theme + ".xml")).iter("color")})
            assert loaded == palette.colours(mode, accent), theme


def test_the_skips_rows_read_and_name_their_choices():
    # Unknown values fall back to the defaults
    assert preferences.skip_choice("intro_skip", "never") == "binge"
    assert preferences.skip_choice("intro_skip", "ask") == "ask"
    assert preferences.skip_choice("next_countdown", "") == "10"
    assert preferences.skip_choice("film_end", "hide") == "hide"
    # Mockup 67 names the choice in full, mockup 66 shortens it on its row
    assert preferences.skip_label("intro_skip", "binge", TEXTS) == "Preguntar, y sola al ver seguidos"
    assert preferences.skip_label("intro_skip", "binge", TEXTS, row=True) == "Preguntar · sola al ver seguidos"
    assert preferences.skip_label("intro_skip", "ask", TEXTS, row=True) == "Preguntar siempre"
    assert preferences.skip_label("recap_skip", "", TEXTS, row=True) == "Solo si acabas de ver el anterior"
    assert preferences.skip_label("next_countdown", "off", TEXTS) == "Sin cuenta atrás"
    # Every choice of every row is one of kodyfin.skipping's
    assert preferences.SKIPS["intro_skip"] == ("binge", "ask", "auto", "off")
    assert preferences.SKIPS["next_countdown"] == ("5", "10", "15", "off")


def test_a_sign_in_stores_the_address_device_token_and_user():
    answer = {"AccessToken": "tok", "User": {"Id": "u1", "Name": "Marta"}}
    assert dict(preferences.login_values("https://jf.example.org", "dev", answer)) == {
        "server_url": "https://jf.example.org", "device_id": "dev", "token": "tok", "user_id": "u1",
        "user_name": "Marta"}
    assert dict(preferences.login_values("a", "d", {}))["token"] == ""


def test_a_new_user_forgets_the_old_ones_lists(tmp_path):
    pages = tmp_path / "pages"
    pages.mkdir()
    (pages / "resume.json").write_text("{}", encoding="utf-8")
    (pages / "keep.txt").write_text("", encoding="utf-8")
    (tmp_path / "mylist.json").write_text("{}", encoding="utf-8")
    (tmp_path / "index.sqlite").write_text("", encoding="utf-8")
    preferences.forget_user_files(str(tmp_path))
    assert not (pages / "resume.json").exists() and not (tmp_path / "mylist.json").exists()
    assert (pages / "keep.txt").exists() and (tmp_path / "index.sqlite").exists()  # the server's index stays
    preferences.forget_user_files(str(tmp_path / "missing"))  # nothing there: nothing to do
