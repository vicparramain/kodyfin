"""native/tools/tvspike.py's home steps for Cast's keeper against a fake adb: never the TV. The fake TV answers what
the steps read, and holds a Vesper whose keeper answers the dev provider's cast calls (status, connect, fix, forget)
as apps/CastKeeper.kt does; RescueParty reads 1, as the TV does on a normal day."""

import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import tvspike  # noqa: E402
import tvsession  # noqa: E402

CAST = "content call --uri content://com.vesper.tv.dev --method cast --arg "
LAUNCHERX = tvspike.LAUNCHERX


def bundle(**values):
    return "Result: Bundle[{" + ", ".join("{}={}".format(key, value) for key, value in values.items()) + "}]\n"


class FakeTV(object):
    """adb as the TV answers it; anything else fails the test."""

    def __init__(self, installed=True, keeper=True, allowed=False, answer="allowed", rescue="1", crashes="0",
                 disabled=(), stubborn=(), granted=False, wireless="1", tls="tls", pairing=(), pair="paired",
                 logged_code=None, services="null", drop_keys_on_install=False, wifi="trusted", panel=(), fix="fixed"):
        self.installed, self.keeper, self.allowed, self.answer = installed, keeper, allowed, answer
        self.rescue, self.crashes = rescue, crashes
        # Vesper's wireless way in: the computer's grant, wireless debugging's switch, what `cast tls` answers (each
        # answer in turn, the last one kept), the pairing's states as the keeper's status shows them in turn, what
        # `cast pair:...` answers, and the code Android's settings log as their pairing screen opens
        self.granted, self.wireless = granted, wireless
        self.tls_answers, self.pairing_states, self.pair_answer = list(tls) if isinstance(tls, list) else [tls], list(pairing), pair
        self.logged_code = logged_code
        # The accessibility services, and whether an update drops Vesper's from them (the TV, 9 December 2026)
        self.services, self.drop_keys_on_install = services, drop_keys_on_install
        # The Wi-Fi the TV is on, as Android trusts it for wireless debugging: trusted, untrusted (another access point
        # allowed always), binary (trusted, its keystore in Android's binary XML), hidden (the BSSID withheld), no_wifi
        self.wifi = wifi
        # The packages' states, and those pm cannot turn off
        self.disabled, self.stubborn = set(disabled), set(stubborn)
        # Panel rápido's runtime permissions Vesper holds
        self.panel = set(panel)
        # What `cast fix` answers: fixed, or had_them (the receiver had its credentials all along)
        self.fix = fix
        self.calls = []
        self.casts = []

    def status(self, **extra):
        state = dict(cast_state="ready" if self.allowed else "needs_permission", cast_reason="",
                     allowed=str(self.allowed).lower(), key=str(self.allowed).lower(), known="ready", pending=0,
                     runs_boot=1, runs_watch=0, runs_now=0, runs_pc=0, fixed=1, failed=0, skipped=0, recovered=0,
                     looks=12, last_why="boot", last_result="fixed", last_seconds=9, last_retries=1, last_ago_s=600)
        state.update(extra)
        return bundle(**state)

    def __call__(self, argv, timeout):
        assert argv[:3] == ["fake-adb", "-s", "fake:5555"], argv
        args = argv[3:]
        self.calls.append(args)
        if args[0] == "push":
            return 0, b"1 file pushed\n", b""
        assert args[0] == "shell", args
        return 0, self.shell(args[1]).encode("utf-8"), b""

    def shell(self, command):
        if command == "pm list packages com.vesper.tv":
            return "package:com.vesper.tv\n" if self.installed else ""
        if command.startswith(CAST):
            arg = command[len(CAST):]
            self.casts.append(arg)
            if not self.keeper:
                return bundle(error="unknown method cast")
            if arg == "connect":
                self.allowed = self.answer == "allowed"
                return self.status(connect=self.answer)
            if arg == "fix":
                return self.status(fix=self.fix)
            if arg == "forget":
                self.allowed = False
                return self.status(forgotten="true")
            if arg == "tls":
                answer = self.tls_answers.pop(0) if len(self.tls_answers) > 1 else self.tls_answers[0]
                return self.status(tls=answer)
            if arg.startswith("pair:"):
                return self.status(pair=self.pair_answer)
            assert arg == "status", arg
            if self.pairing_states:
                return self.status(pairing=self.pairing_states.pop(0))
            return self.status()
        package = command.rsplit(" ", 1)[-1]
        if command == "pm list packages -d":
            return "".join("package:{}\n".format(name) for name in sorted(self.disabled))
        if command.startswith("pm enable --user 0 "):
            self.disabled.discard(package)
            return "Package {} new state: enabled\n".format(package)
        if command.startswith("pm disable-user --user 0 "):
            if package not in self.stubborn:
                self.disabled.add(package)
            return "Package {} new state: disabled-user\n".format(package)
        if command.startswith("logcat -d -v time -T "):
            return "12-08 21:00:07.120 I/cast_shell( 2210): Created singleton instance of ClientAuthSigner\n"
        if command == "cmd package set-home-activity --user 0 " + tvspike.HOME_ALIAS:
            return "Success\n"
        if command == "dumpsys package com.vesper.tv | grep 'android.permission.WRITE_SECURE_SETTINGS: granted='":
            # As the TV lists it: the grant for user 0, then its second profile's
            own = "      android.permission.WRITE_SECURE_SETTINGS: granted={}\n".format("true" if self.granted else "false")
            return own + "      android.permission.WRITE_SECURE_SETTINGS: granted=false, userId=10\n"
        if command == "pm grant com.vesper.tv android.permission.WRITE_SECURE_SETTINGS":
            self.granted = True
            return ""
        if command == "pm revoke com.vesper.tv android.permission.WRITE_SECURE_SETTINGS":
            self.granted = False
            return ""
        if command == "settings get global adb_wifi_enabled":
            return self.wireless + "\n"
        if command.startswith("settings put global adb_wifi_enabled "):
            self.wireless = package
            return ""
        if command.startswith("logcat -d -v brief -T ") and command.endswith("-s WirelessDebuggingFrag:V"):
            if not self.logged_code:
                return ""
            return ("D/WirelessDebuggingFrag( 3110): Received 6 digit pairing code: {}\n"
                    "I/WirelessDebuggingFrag( 3110): Got pairing code port=41879\n").format(self.logged_code)
        if command == "settings get secure enabled_accessibility_services":
            return self.services + "\n"
        if command.startswith("settings put secure enabled_accessibility_services "):
            self.services = command.split(" ", 4)[4].strip("'")
            return ""
        if command == "settings put secure accessibility_enabled 1":
            return ""
        if command.startswith("pm install -r "):
            if self.drop_keys_on_install:
                self.services = "null"
            return "Success\n"
        if command.startswith(("rm -f ", "am start ", "am force-stop ", "cmd package compile ")):
            return "Success\n"
        for permission in tvspike.GRANTED:
            if command == "dumpsys package com.vesper.tv | grep -m1 '{}: granted='".format(permission):
                return "      {}: granted={}, flags=[ USER_SENSITIVE_WHEN_GRANTED ]\n".format(
                    permission, str(permission in self.panel).lower())
            if command == "pm grant com.vesper.tv " + permission:
                self.panel.add(permission)
                return ""
            if command == "pm revoke com.vesper.tv " + permission:
                self.panel.discard(permission)
                return ""
        if command.startswith("dumpsys package com.vesper.tv | grep"):
            return "    versionName=0.0.1-spike\n"
        if command.startswith("logcat -d -b crash "):
            return ""
        if command == "cmd wifi status":
            return self.wifi_status()
        if command == "dumpsys wifi | grep -m1 -o -E 'BSSID: [0-9a-fA-F:]{17}'":
            return ""
        if command == "dumpsys adb":
            return self.adb_dump()
        answers = {
            "getprop sys.rescue_boot_count": self.rescue + "\n",
            "dumpsys dropbox | grep -c -E 'system_app_crash|system_server_crash'": self.crashes + "\n",
            "dumpsys connectivity | grep -m4 -o -E 'Transports: [A-Z|]+'": "Transports: ETHERNET\n",
            "dumpsys wifi | grep -o -E 'cname=[^ ]+' | sort -u": "cname=android.uid.system:1000\n",
            "dumpsys media_session": "PlaybackState {state=2, position=0}\n",
            "cmd package resolve-activity --brief " + tvspike.HOME_QUERY: "priority=2\n{}/.home.HomeActivity\n".format(LAUNCHERX),
            "settings get secure enabled_accessibility_services": "null\n",
            "settings get secure accessibility_enabled": "null\n",
            tvsession.LOGCAT_MARK: "12-08 21:00:00.000\n",
            # What is in front after an install brings the home back (install's "Delante ahora")
            "dumpsys activity activities | grep -E 'topResumedActivity'":
                "  topResumedActivity=ActivityRecord{1a2b3c u0 com.vesper.tv/.MainActivity t41}\n",
        }
        if command in answers:
            return answers[command]
        raise AssertionError("unexpected command: " + command)


    def wifi_status(self):
        if self.wifi == "no_wifi":
            return "Wifi is enabled\nWifi is not connected\n"
        bssid = HIDDEN if self.wifi == "hidden" else HERE
        return ('Wifi is enabled\nWifi is connected to "Casa"\nWifiInfo: SSID: "Casa", BSSID: {}, MAC: 02:00:00:00:00:00,'
                ' IP: /10.1.2.3, Security type: 2, Supplicant state: COMPLETED, Wi-Fi standard: 11ac\n').format(bssid)

    def adb_dump(self):
        key = '<adbKey key="QAAAAJx0 vesper@tv" lastConnection="1765230000000" />'
        if self.wifi == "binary":
            # As the TV writes it: the next token's byte after the address is "3", a digit
            keystore = "ABX\x00\x10\x11keyStore\x2f\x00\x11wifiAP\x2f\x01\x11bssid\x00\x11" + HERE + "3\x00\x05"
        else:
            trusted = ELSEWHERE if self.wifi == "untrusted" else HERE
            keystore = ("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<keyStore version=\"1\">{}"
                        '<wifiAP bssid="{}" /></keyStore>').format(key, trusted)
        return ("ADB MANAGER STATE (dumpsys adb):\n{\n  debugging_manager={\n    connected_to_adb=true\n"
                "    last_key_received=4F:0A:1B:2C:3D:4E:5F:60:71:82:93:A4:B5:C6:D7:E8\n"
                "    user_keys=QAAAAJx0 vesper@tv\n    keystore=" + keystore + "\n  }\n}\n")


# Invented access points: the one the TV is on, another of the same mesh, and Android's withheld one
HERE, ELSEWHERE, HIDDEN = "0a:1b:2c:3d:4e:5f", "0a:1b:2c:3d:4e:60", "02:00:00:00:00:00"


@pytest.fixture
def root(tmp_path, monkeypatch):
    monkeypatch.setenv(tvsession.ROOT_ENV, str(tmp_path / "backups"))
    monkeypatch.delenv(tvsession.SESSION_ENV, raising=False)
    monkeypatch.delenv(tvsession.TV_ENV, raising=False)
    monkeypatch.setattr(tvsession, "read_env", lambda: {})
    monkeypatch.setattr(tvspike.time, "sleep", lambda seconds: None)
    return tmp_path / "backups"


def run(argv, tv):
    lines = []

    def factory(session, writes):
        return tvsession.Device(session, "fake-adb", "fake:5555", writes, runner=tv)
    code = tvspike.main(argv, device_factory=factory, out=lines.append)
    return code, "\n".join(lines)


def session_folder(root):
    folders = [folder for folder in root.iterdir() if folder.is_dir()]
    assert len(folders) == 1
    return folders[0]


# ----- pure ----------------------------------------------------------------------------------------------------


def test_a_normal_boot_reads_one_and_only_a_rise_is_rescue_party_moving():
    # The TV reads 1 on a normal day: the old rule (anything but "" or "0") stopped home apply there
    assert not tvspike.rescue_alarm("1")
    assert not tvspike.rescue_alarm("0") and not tvspike.rescue_alarm("")
    assert tvspike.rescue_alarm("2") and tvspike.rescue_alarm("3\n")
    assert not tvspike.rescue_alarm("garbage")
    assert not tvspike.rescue_moved(("1", "0"), "1", "0")
    assert tvspike.rescue_moved(("1", "0"), "2", "0")
    assert tvspike.rescue_moved(("1", "0"), "1", "1")


def test_the_keepers_lines_are_states_and_counts():
    lines = tvspike.keeper_lines(tvspike.parse_bundle(FakeTV(allowed=True).status(pending=2)))
    assert lines[0] == ("Chromecast (Vesper): listo; permiso de adb: sí; credenciales en este arranque: ready; 2 paquete(s)"
                        " que un ritual cortado dejó encendidos.")
    assert "1 al arrancar" in lines[1] and "12 vistazos" in lines[1]
    assert lines[2] == "  Último: fixed (boot), 9 s, 1 reintentos del receptor vistos, hace 10 min."
    assert tvspike.keeper_lines({})[0].startswith("Chromecast (Vesper): esta Vesper no tiene el guardián de Cast")


# ----- home selfadb --------------------------------------------------------------------------------------------


def test_selfadb_without_yes_reads_the_keeper_and_says_what_it_would_ask(root):
    tv = FakeTV()
    code, said = run(["home", "selfadb"], tv)
    assert code == 0
    assert tv.casts == ["status"]
    assert "Chromecast (Vesper): necesita tu permiso en la tele; permiso de adb: no" in said
    assert "Marca «Permitir siempre desde este ordenador» y pulsa «Permitir»" in said
    assert "(prueba) adb -s $TV shell 'content call --uri content://com.vesper.tv.dev --method cast --arg connect'" in said
    assert not (session_folder(root) / "journal.jsonl").exists()
    assert "fake:5555" not in said


def test_selfadb_with_yes_connects_once_and_writes_the_forget_first(root):
    tv = FakeTV()
    code, said = run(["home", "selfadb", "--yes"], tv)
    assert code == 0, said
    assert tv.casts == ["status", "connect"]
    assert "Hecho: Vesper tiene su propia conexión adb." in said
    folder = session_folder(root)
    entries = [json.loads(line) for line in (folder / "journal.jsonl").read_text(encoding="utf-8").splitlines()]
    assert entries[0]["event"] == "planned" and entries[0]["part"] == "selfadb"
    assert entries[0]["undo"] == [{"shell": CAST + "forget"}]
    assert [entry["event"] for entry in entries] == ["planned", "applying", "done"]
    assert "--method cast --arg forget" in (folder / "restore-home.sh").read_text(encoding="utf-8")
    assert "fake:5555" not in (folder / "tvsession.log").read_text(encoding="utf-8")

    # The way back forgets Vesper's key with the rest of home's changes
    code, said = run(["home", "restore", "--yes"], tv)
    assert code == 0, said
    assert tv.casts[-1] == "forget" and not tv.allowed


@pytest.mark.parametrize("answer, words", [
    ("no_answer", "Nadie contestó en la tele en 90 s"),
    ("refused", "La tele lo rechazó"),
    ("debugging_off", "la depuración por USB está apagada"),
])
def test_selfadb_says_what_to_do_when_the_tv_does_not_let_vesper_in(root, answer, words):
    code, said = run(["home", "selfadb", "--yes"], FakeTV(answer=answer))
    assert code == 1
    assert words in said


def test_selfadb_with_the_key_allowed_changes_nothing(root):
    tv = FakeTV(allowed=True)
    code, said = run(["home", "selfadb", "--yes"], tv)
    assert code == 0
    assert tv.casts == ["status"]
    assert "Vesper ya tiene permiso de adb en la tele: nada que hacer." in said


@pytest.mark.parametrize("tv, words", [
    (FakeTV(installed=False), "Vesper no está instalada"),
    (FakeTV(keeper=False), "esta Vesper no tiene el guardián de Cast"),
])
def test_selfadb_needs_a_vesper_with_the_keeper(root, tv, words):
    code, said = run(["home", "selfadb", "--yes"], tv)
    assert code == 1 and words in said
    assert "connect" not in tv.casts


# ----- home cast and home apply ---------------------------------------------------------------------------------


def test_home_cast_goes_through_vespers_keeper_once_it_is_allowed(root):
    tv = FakeTV(allowed=True)
    code, said = run(["home", "cast"], tv)
    assert code == 0
    assert "(prueba) adb -s $TV shell 'content call --uri content://com.vesper.tv.dev --method cast --arg fix'" in said
    assert tv.casts == ["status"]
    code, said = run(["home", "cast", "--yes"], tv)
    assert code == 0 and "Vesper: fixed." in said
    assert tv.casts[1:] == ["status", "fix", "status"]
    # The computer turned no package on or off: Vesper did
    assert not any(call[1].startswith(("pm enable", "pm disable")) for call in tv.calls)


def test_home_cast_takes_a_receiver_that_had_its_credentials_for_done(root):
    # The TV, 11 December 2026: a ritual with no signer, no retry and no phone turned down
    tv = FakeTV(allowed=True, fix="had_them")
    code, said = run(["home", "cast", "--yes"], tv)
    assert code == 0 and "Vesper: had_them." in said
    lines = tvspike.keeper_lines(tvspike.parse_bundle(tv.status(had_them=1)))
    assert "1 con el receptor ya listo" in lines[1]


def test_home_cast_without_the_keeper_is_still_the_computers_ritual(root):
    tv = FakeTV(allowed=False)
    code, said = run(["home", "cast"], tv)
    assert code == 0
    assert "(prueba) adb -s $TV shell 'pm enable --user 0 {}'".format(LAUNCHERX) in said
    assert "fix" not in tv.casts


def test_the_computers_ritual_puts_both_back_in_the_safe_order(root):
    tv = FakeTV(allowed=False, disabled={LAUNCHERX, tvspike.SETUPWRAITH})
    code, said = run(["home", "cast", "--yes"], tv)
    assert code == 0, said
    writes = [call[1] for call in tv.calls if call[1].startswith(("pm enable", "pm disable"))]
    assert writes == ["pm enable --user 0 " + LAUNCHERX, "pm enable --user 0 " + tvspike.SETUPWRAITH,
                      "pm disable-user --user 0 " + tvspike.SETUPWRAITH, "pm disable-user --user 0 " + LAUNCHERX]
    assert tv.disabled == {LAUNCHERX, tvspike.SETUPWRAITH}


def test_the_computers_ritual_never_takes_the_launcher_from_a_setupwraith_still_on(root):
    tv = FakeTV(allowed=False, disabled={LAUNCHERX, tvspike.SETUPWRAITH}, stubborn={tvspike.SETUPWRAITH})
    code, said = run(["home", "cast", "--yes"], tv)
    assert code == 1
    assert "setupwraith sigue encendido: dejo launcherx encendido" in said
    assert "pm disable-user --user 0 " + LAUNCHERX not in [call[1] for call in tv.calls]
    assert LAUNCHERX not in tv.disabled


def test_home_apply_goes_on_with_rescue_party_at_one(root):
    code, said = run(["home", "apply", "--replace-google-tv"], FakeTV(rescue="1"))
    assert code == 0, said
    assert "No sigo" not in said
    assert "(prueba) adb -s $TV shell 'pm disable-user --user 0 {}'".format(LAUNCHERX) in said


def test_home_apply_stops_after_a_recent_restart_of_the_system(root):
    code, said = run(["home", "apply", "--replace-google-tv"], FakeTV(rescue="2"))
    assert code == 1
    assert "No sigo: RescueParty cuenta 2 arranques del sistema en su ventana (1 es lo normal)." in said


# ----- home pairing ----------------------------------------------------------------------------------------------------


def journal_entries(root):
    return [json.loads(line) for line in (session_folder(root) / "journal.jsonl").read_text(encoding="utf-8").splitlines()]


def test_pairing_without_yes_says_what_it_would_grant_and_prove(root):
    tv = FakeTV(allowed=True)
    code, said = run(["home", "pairing"], tv)
    assert code == 0, said
    assert "(prueba) adb -s $TV shell 'pm grant com.vesper.tv android.permission.WRITE_SECURE_SETTINGS'" in said
    assert "(prueba) adb -s $TV shell 'content call --uri content://com.vesper.tv.dev --method cast --arg tls'" in said
    assert not tv.granted and tv.casts == ["status"]
    assert not (session_folder(root) / "journal.jsonl").exists()


def test_pairing_grants_first_and_a_trusted_key_needs_no_pairing(root):
    tv = FakeTV(allowed=True)
    code, said = run(["home", "pairing", "--yes"], tv)
    assert code == 0, said
    assert tv.granted
    assert "Hecho: Vesper entra por la depuración inalámbrica con su clave." in said
    entries = journal_entries(root)
    assert entries[0]["event"] == "planned" and entries[0]["part"] == "pairing"
    assert entries[0]["undo"] == [{"shell": "pm revoke com.vesper.tv android.permission.WRITE_SECURE_SETTINGS"}]
    # The undo was written before the grant ran
    grant = [call[1] for call in tv.calls].index("pm grant com.vesper.tv android.permission.WRITE_SECURE_SETTINGS")
    assert grant > 0 and [event["event"] for event in entries[:3]] == ["planned", "applying", "done"]
    assert tv.casts == ["status", "tls"]

    # The way back revokes it with the rest of home's changes
    code, said = run(["home", "restore", "--yes"], tv)
    assert code == 0, said
    assert not tv.granted


def test_pairing_with_wireless_debugging_off_journals_it_back_off(root):
    tv = FakeTV(allowed=True, wireless="0", granted=True)
    code, said = run(["home", "pairing", "--yes"], tv)
    assert code == 0, said
    assert "Vesper ya tiene el permiso WRITE_SECURE_SETTINGS." in said
    entry = journal_entries(root)[0]
    assert entry["name"] == "wireless-debugging" and entry["undo"] == [{"shell": "settings put global adb_wifi_enabled 0"}]
    tv.wireless = "1"
    run(["home", "restore", "--yes"], tv)
    assert tv.wireless == "0"


def test_a_key_the_tls_refuses_is_paired_by_vespers_reader_on_screen(root):
    tv = FakeTV(allowed=True, tls=["not_paired", "tls"], pairing=["idle", "waiting", "pairing", "paired"])
    code, said = run(["home", "pairing", "--yes"], tv)
    assert code == 0, said
    assert "La depuración inalámbrica no reconoce la clave de Vesper: hay que emparejarla." in said
    assert "Ajustes › Ajustes de Android › Chromecast › Emparejar" in said
    assert "Hecho: Vesper está emparejada." in said
    assert "Entrada por la depuración inalámbrica: sí." in said
    assert tv.casts[-1] == "tls"


def test_with_code_the_computer_hands_the_logged_code_over_and_never_keeps_it(root):
    tv = FakeTV(allowed=True, tls=["not_paired", "tls"], logged_code="482913")
    code, said = run(["home", "pairing", "--yes", "--code"], tv)
    assert code == 0, said
    assert "pair:482913:41879" in tv.casts
    assert "482913" not in said
    assert "482913" not in (session_folder(root) / "tvsession.log").read_text(encoding="utf-8")


@pytest.mark.parametrize("answer, words", [
    ("wireless_off", "Android la volvió a apagar"),
    ("not_found", "su puerto no responde"),
    ("no_network", "La tele no tiene red"),
])
def test_pairing_says_why_vesper_cannot_get_in(root, answer, words):
    code, said = run(["home", "pairing", "--yes"], FakeTV(allowed=True, tls=answer))
    assert code == 1
    assert words in said


def test_a_pairing_turned_down_says_so(root):
    tv = FakeTV(allowed=True, tls="not_paired", logged_code="482913", pair="wrong_code")
    code, said = run(["home", "pairing", "--yes", "--code"], tv)
    assert code == 1
    assert "La tele rechazó el código" in said


def test_pairing_reads_that_the_access_point_is_trusted_always(root):
    code, said = run(["home", "pairing", "--yes"], FakeTV(allowed=True))
    assert code == 0, said
    assert "Red Wi-Fi de confianza para la depuración inalámbrica" in said
    assert "Falta una cosa" not in said


def test_pairing_on_an_access_point_android_does_not_trust_says_what_is_left(root):
    code, said = run(["home", "pairing", "--yes"], FakeTV(allowed=True, wifi="untrusted"))
    assert code == 1, said
    assert "Hecho: Vesper entra por la depuración inalámbrica con su clave." in said
    assert "Ojo: Android no tiene esta red Wi-Fi (su punto de acceso) como de confianza" in said
    assert "marca «Permitir siempre en esta red»" in said
    # Nothing of the network is printed or kept
    log = (session_folder(root) / "tvsession.log").read_text(encoding="utf-8")
    for text in (said, log):
        assert HERE not in text and ELSEWHERE not in text and "Casa" not in text


def test_pairing_reads_androids_binary_keystore_too(root):
    code, said = run(["home", "pairing", "--yes"], FakeTV(allowed=True, wifi="binary"))
    assert code == 0, said
    assert "Red Wi-Fi de confianza para la depuración inalámbrica" in said


@pytest.mark.parametrize("wifi, words, result", [
    ("no_wifi", "la tele no está en Wi-Fi", 1),
    ("hidden", "No pude leer si esta red Wi-Fi es de confianza", 0),
])
def test_pairing_says_when_the_wifi_cannot_bring_wireless_debugging_back(root, wifi, words, result):
    code, said = run(["home", "pairing", "--yes"], FakeTV(allowed=True, wifi=wifi))
    assert code == result, said
    assert words in said


def test_a_fingerprint_is_never_read_as_an_access_point():
    text = "keystore=4f:0a:1b:2c:3d:4e:5f:60:71:82:93:a4:b5:c6:d7:e8 <wifiap bssid=\"0a:1b:2c:3d:4e:60\" />"
    assert tvspike.MAC.findall(text) == ["0a:1b:2c:3d:4e:60"]


def test_the_keepers_lines_tell_the_wireless_way_in():
    state = tvspike.parse_bundle(FakeTV(allowed=True).status(link="paired", wireless="true", may_write="true", via="tls",
                                                             legacy_listening="true", keys="true", tls=4, legacy_back=2))
    lines = tvspike.keeper_lines(state)
    assert lines[3] == ("  Conexión con la tele: emparejado; depuración inalámbrica encendida; permiso del ordenador: sí;"
                        " última entrada: la depuración inalámbrica; puerto 5555: escucha; botones del mando: activos.")
    assert "Entradas por depuración inalámbrica 4" in lines[4] and "puerto 5555 devuelto 2" in lines[4]


# ----- install: what an update drops ----------------------------------------------------------------------------------


def fake_apk(tmp_path):
    import zipfile
    apk = tmp_path / "vesper.apk"
    with zipfile.ZipFile(apk, "w") as archive:
        archive.writestr("AndroidManifest.xml", "x")
    return apk


def test_install_puts_the_key_service_back_when_the_update_dropped_it(root, tmp_path):
    other = "com.example.talk/.Talk"
    tv = FakeTV(services=other + ":" + tvspike.KEY_SERVICE, drop_keys_on_install=True, granted=True)
    code, said = run(["install", "--yes", "--apk", str(fake_apk(tmp_path))], tv)
    assert code == 0, said
    assert tvspike.has_component(tv.services, tvspike.KEY_SERVICE)
    assert "El servicio de botones del mando se apagó con la actualización: encendido otra vez" in said


def test_install_leaves_the_key_service_off_when_it_was_never_on(root, tmp_path):
    tv = FakeTV(services="null", drop_keys_on_install=True)
    code, said = run(["install", "--yes", "--apk", str(fake_apk(tmp_path))], tv)
    assert code == 0, said
    assert tv.services == "null"


# ----- install: Panel rápido's permissions ----------------------------------------------------------------------------


def test_install_grants_the_panels_permissions_each_undo_written_first(root, tmp_path):
    tv = FakeTV(granted=True)
    code, said = run(["install", "--yes", "--apk", str(fake_apk(tmp_path))], tv)
    assert code == 0, said
    assert tv.panel == set(tvspike.GRANTED)
    assert "Permisos de Vesper (Panel rápido, tus servicios, YouTube en Inicio y la voz): 5 de 5 concedidos." in said
    folder = session_folder(root)
    entries = [entry for entry in tvsession.Journal(folder / "journal.jsonl").entries() if entry["step"] == "spike"]
    assert [entry["undo"] for entry in entries] == [[{"shell": "pm revoke com.vesper.tv " + permission}]
                                                    for permission in tvspike.GRANTED]
    assert all([event["event"] for event in entry["events"]] == ["applying", "done"] for entry in entries)
    script = (folder / "restore-spike.sh").read_text(encoding="utf-8")
    assert all("pm revoke com.vesper.tv " + permission in script for permission in tvspike.GRANTED)


def test_install_grants_nothing_the_panel_holds_already(root, tmp_path):
    tv = FakeTV(granted=True, panel=tvspike.GRANTED)
    code, said = run(["install", "--yes", "--apk", str(fake_apk(tmp_path))], tv)
    assert code == 0, said
    assert not any(call[0] == "shell" and call[1].startswith("pm grant") for call in tv.calls)
    assert "Vesper ya tiene sus permisos" in said


def test_install_without_yes_only_says_the_panels_grants(root, tmp_path):
    tv = FakeTV()
    code, said = run(["install", "--apk", str(fake_apk(tmp_path))], tv)
    assert code == 0, said
    assert tv.panel == set()
    assert "pm grant com.vesper.tv android.permission.BLUETOOTH_CONNECT" in said


def test_the_home_journal_says_whether_the_key_service_was_on(root):
    folder = root / "2026-12-08_2300"
    journal = tvsession.Journal(folder / "journal.jsonl")
    ident = journal.plan("run1", "home", "keys", "accessibility", ["settings put"], [{"shell": "settings delete"}])
    journal.mark(ident, "applying")
    journal.mark(ident, "done")
    assert tvspike.keys_journaled_on(root)
    journal.mark(ident, "undone", True)
    assert not tvspike.keys_journaled_on(root)
    assert tvspike.same_component("com.vesper.tv/.keys.KeyService", tvspike.KEY_SERVICE)
