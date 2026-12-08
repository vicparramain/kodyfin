"""native/tools/tvspike.py's home steps for Cast's keeper against a fake adb: never the TV. The fake TV answers what
the steps read, and holds a Vesper whose keeper answers the dev provider's cast calls (status, connect, fix, forget)
as apps/CastKeeper.kt does; RescueParty reads 1, as the TV does on a normal day."""

import json
import sys
from pathlib import Path

import pytest

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO / "native" / "tools"))
import tvspike  # noqa: E402
import tvnight  # noqa: E402

CAST = "content call --uri content://com.vesper.tv.dev --method cast --arg "
LAUNCHERX = tvspike.LAUNCHERX


def bundle(**values):
    return "Result: Bundle[{" + ", ".join("{}={}".format(key, value) for key, value in values.items()) + "}]\n"


class FakeTV(object):
    """adb as the TV answers it; anything else fails the test."""

    def __init__(self, installed=True, keeper=True, allowed=False, answer="allowed", rescue="1", crashes="0",
                 disabled=(), stubborn=()):
        self.installed, self.keeper, self.allowed, self.answer = installed, keeper, allowed, answer
        self.rescue, self.crashes = rescue, crashes
        # The packages' states, and those pm cannot turn off
        self.disabled, self.stubborn = set(disabled), set(stubborn)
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
                return self.status(fix="fixed")
            if arg == "forget":
                self.allowed = False
                return self.status(forgotten="true")
            assert arg == "status", arg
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
        answers = {
            "getprop sys.rescue_boot_count": self.rescue + "\n",
            "dumpsys dropbox | grep -c -E 'system_app_crash|system_server_crash'": self.crashes + "\n",
            "dumpsys connectivity | grep -m4 -o -E 'Transports: [A-Z|]+'": "Transports: ETHERNET\n",
            "dumpsys wifi | grep -o -E 'cname=[^ ]+' | sort -u": "cname=android.uid.system:1000\n",
            "dumpsys media_session": "PlaybackState {state=2, position=0}\n",
            "cmd package resolve-activity --brief " + tvspike.HOME_QUERY: "priority=2\n{}/.home.HomeActivity\n".format(LAUNCHERX),
            "settings get secure enabled_accessibility_services": "null\n",
            "settings get secure accessibility_enabled": "null\n",
            tvnight.LOGCAT_MARK: "12-08 21:00:00.000\n",
        }
        if command in answers:
            return answers[command]
        raise AssertionError("unexpected command: " + command)


@pytest.fixture
def root(tmp_path, monkeypatch):
    monkeypatch.setenv(tvnight.ROOT_ENV, str(tmp_path / "backups"))
    monkeypatch.delenv(tvnight.SESSION_ENV, raising=False)
    monkeypatch.delenv("TVNIGHT_TV", raising=False)
    monkeypatch.setattr(tvnight, "read_env", lambda: {})
    monkeypatch.setattr(tvspike.time, "sleep", lambda seconds: None)
    return tmp_path / "backups"


def run(argv, tv):
    lines = []

    def factory(session, writes):
        return tvnight.Device(session, "fake-adb", "fake:5555", writes, runner=tv)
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
    assert "fake:5555" not in (folder / "tvnight.log").read_text(encoding="utf-8")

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
