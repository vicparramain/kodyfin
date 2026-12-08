"""tools/vesper_import.py against Kodyfin's records made up here and a fake adb: never the TV, never a real
title. The fake TV holds Kodyfin's profile and a Vesper that takes the files as services/KodyfinImport.kt does
(the same file twice is "unchanged")."""

import datetime
import os
import re
import shutil
import sys

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "tools"))
import tvnight  # noqa: E402
import vesper_import  # noqa: E402
from kodyfin import apps, dismissed, elsewhere, mylist, playlog, ratings  # noqa: E402

# Invented Jellyfin ids, titles and apps
A, B, C = ("{:032x}".format(0x1a00 + n) for n in (1, 2, 3))
TITLES = ("El último verano", "Costa Fría")
CINE, MUSICA, NOTICIAS = "com.example.cine", "com.example.musica", "com.example.noticias"


def play_at(day, hour):
    """Epoch seconds of a day of 2026 at an hour, in the computer's time (the TV's)."""
    return int(datetime.datetime(2026, day[0], day[1], hour).timestamp())


def kodyfin_profile(folder, without=()):
    """Kodyfin's six records, each written by Kodyfin's own code (the play log is the service's, in the TV's other
    profile: the fake TV keeps them all in one folder)."""
    folder.mkdir(parents=True, exist_ok=True)
    mylist.save(str(folder / mylist.FILENAME), {A: 1764600000.5, B: 0.0, C: 1764600100.0})
    titles = elsewhere.added([], elsewhere.made("Movie", 900201, TITLES[0], 2024, "/p.jpg", now=1764600100))
    elsewhere.save(str(folder / elsewhere.FILENAME), elsewhere.added(titles, elsewhere.made("Series", 900202, TITLES[1],
                                                                                            now=1764600200)))
    ratings.save(str(folder / ratings.FILENAME), {A: {"r": "down", "t": 1, "f": 0}, B: {"r": "love", "t": 2, "f": 1},
                                                  C: {"r": "up", "t": 3, "f": 0}})
    dismissed.add(str(folder / dismissed.FILENAME), "Movie:900301", dismissed.NOT_FOR_ME, now=1)
    dismissed.add(str(folder / dismissed.FILENAME), "Series:900302", dismissed.SEEN, now=2)
    row = apps.empty()
    row.update(order=[CINE, MUSICA, apps.PLAY_STORE], removed=[NOTICIAS], known=[CINE, MUSICA], last=CINE)
    apps.save(str(folder / apps.FILENAME), row)
    # A play of November, before Vesper takes Kodyfin's, and two of December
    for item, day, hour, minutes in ((A, (11, 28), 21, 95.0), (B, (12, 3), 22, 44.5), (C, (12, 5), 18, 80.0)):
        playlog.append(str(folder / playlog.FILENAME), {"id": item, "start": play_at(day, hour),
                                                        "stop": play_at(day, hour) + int(minutes * 60) + 300,
                                                        "minutes": minutes})
    for name in without:
        (folder / name).unlink()
    return folder


# ----- pure --------------------------------------------------------------------------------------------


def test_the_runs_folder_is_its_own_never_a_tvnight_session(tmp_path):
    now = datetime.datetime(2026, 12, 8, 15, 30)
    assert vesper_import.folder_name(now) == "2026-12-08_1530_mylist"
    assert vesper_import.free_folder(tmp_path, now) == "2026-12-08_1530_mylist"
    (tmp_path / "2026-12-08_1530_mylist").mkdir()
    assert vesper_import.free_folder(tmp_path, now) == "2026-12-08_1530_mylist-2"
    # tvnight's sessions never reuse it
    assert tvnight.choose_session(tmp_path, now=now).name == "2026-12-08_1530"


def test_kodyfins_files_are_counted_by_its_own_readers(tmp_path):
    found = vesper_import.counts(kodyfin_profile(tmp_path / "copy"))
    assert found == {
        "mylist.json": {"favourites": 3, "dated": 2},
        "elsewhere.json": {"titles": 2, "movies": 1, "series": 1},
        "ratings.json": {"ratings": 3, "down": 1, "up": 1, "love": 1},
        "dismissed.json": {"titles": 2, "no": 1, "seen": 1},
        "approw.json": {"apps": 3, "removed": 1},
        "playlog.jsonl": {"plays": 3, "taken": 2, "hours": 2},
    }
    lines = vesper_import.count_lines(found)
    assert lines[0] == "Mi lista (mylist.json): 3 favoritos anotados, 2 con la fecha en que se guardaron."
    assert lines[4] == "Aplicaciones de Inicio (approw.json): 3 apps en su orden, 1 quitadas de Inicio."
    assert lines[5] == ("Reproducciones (playlog.jsonl): 3 anotadas, 2 desde el 1 de diciembre (2 h), las que toma "
                        "Tu resumen.")
    assert not any(title in line for line in lines for title in TITLES)
    missing = vesper_import.count_lines({}, {"ratings.json": "Permission denied"})
    assert missing[0] == "mylist.json: no está en la tele (Kodyfin no llegó a escribirlo)."
    assert missing[2] == "ratings.json: adb no pudo leerlo (Permission denied)."


def test_only_kodyfins_shapes_are_sent():
    assert vesper_import.valid(mylist.FILENAME, b"{}")
    assert vesper_import.valid(elsewhere.FILENAME, b'{"titles": []}')
    assert not vesper_import.valid(elsewhere.FILENAME, b'{"titles": {}}')
    assert vesper_import.valid(dismissed.FILENAME, b'{"titles": {}}')
    assert not vesper_import.valid(dismissed.FILENAME, b'{"titles": []}')
    assert not vesper_import.valid(ratings.FILENAME, b"[]")
    assert not vesper_import.valid(mylist.FILENAME, b'{"' + A.encode() + b'": 17')
    # The apps row only in Kodyfin's version 1, as its apps.load reads it
    assert vesper_import.valid(apps.FILENAME, b'{"version": 1, "order": []}')
    for other in (b'{"version": 2, "order": []}', b'{"version": "1"}', b'{"version": true}', b'{"order": []}', b"[1]"):
        assert not vesper_import.valid(apps.FILENAME, other), other
    # The play log a line a play, as Kodyfin's reader takes them: a line cut short passes, a file of none does not
    play = '{"id": "%s", "start": 1764979200, "stop": 1764982000, "minutes": 44.5}' % A
    assert vesper_import.valid(playlog.FILENAME, (play + "\n" + play[:20] + "\n").encode())
    assert vesper_import.valid(playlog.FILENAME, b"")
    for other in (b"{}\n", b'{"titles": []}', b"[1]\n", b'{"id": "", "start": 1, "stop": 2, "minutes": 1}'):
        assert not vesper_import.valid(playlog.FILENAME, other), other


def test_vespers_answer_is_read_and_told_in_counts():
    before = vesper_import.parse_bundle("Result: Bundle[{dates=0, mylist_at=0, elsewhere_at=0}]")
    after = vesper_import.parse_bundle(
        "Result: Bundle[{pending=0, dates=2, dates_all=3, saved=2, saved_kodyfin=2, ratings=3, dismissed=2, "
        "mylist_result=taken, mylist_entries=3, mylist_added=2, mylist_at=1765200000, "
        "elsewhere_result=refused, elsewhere_entries=0, elsewhere_added=0, elsewhere_at=1765200001}]")
    assert after["mylist_result"] == "taken" and after["dates"] == "2"
    lines, ok = vesper_import.outcome_lines(["mylist.json", "elsewhere.json"], before, after)
    assert lines[0] == "  mylist.json: tomado, 3 favoritos, 2 fechas nuevas."
    assert "RECHAZADO" in lines[1]
    assert not ok
    # An outcome no newer than before never reached Vesper
    lines, ok = vesper_import.outcome_lines(["mylist.json"], after, after)
    assert "no llegó a Vesper" in lines[0] and not ok
    # The apps row is kept as it came, for Vesper's row to take over
    after.update(vesper_import.parse_bundle(
        "Result: Bundle[{approw_result=taken, approw_entries=3, approw_added=0, approw_at=1765200002, apps=3, "
        "apps_removed=1}]"))
    lines, ok = vesper_import.outcome_lines([apps.FILENAME], before, after)
    assert lines[0] == "  approw.json: guardado tal cual, 3 apps en su orden: la fila de Aplicaciones de Vesper lo adopta."
    assert ok and lines[1].endswith("Aplicaciones de Kodyfin: 3 apps en su orden, 1 quitadas.")
    # Kodyfin's plays join Tu resumen's
    after.update(vesper_import.parse_bundle(
        "Result: Bundle[{playlog_result=taken, playlog_entries=3, playlog_added=2, playlog_at=1765200003, plays=5}]"))
    lines, ok = vesper_import.outcome_lines([playlog.FILENAME], before, after)
    assert lines[0] == "  playlog.jsonl: tomado, 3 reproducciones, 2 nuevas en Tu resumen."
    assert ok and "; 5 reproducciones en Tu resumen; " in lines[1]


# ----- against a fake TV ------------------------------------------------------------------------------


class FakeTV(object):
    """adb as the TV answers it: Kodyfin's profile to pull, and a Vesper that takes what is written to it."""

    def __init__(self, profile, installed=True, knows_imports=True):
        self.profile = profile
        self.installed = installed
        self.knows_imports = knows_imports
        self.calls = []
        self.written = []
        self.kept = {}
        self.notes = {}
        self.clock = 1765200000

    def __call__(self, argv, timeout):
        assert argv[:3] == ["fake-adb", "-s", "fake:5555"], argv
        args = argv[3:]
        self.calls.append(args)
        if args[0] == "pull":
            name = args[1].rsplit("/", 1)[1]
            source = self.profile / name
            # Each file from its own add-on's profile: the play log from the service's
            assert args[1] == "{}/{}".format(
                vesper_import.SERVICE_PROFILE if name == playlog.FILENAME else vesper_import.PROFILE, name)
            if not source.exists():
                return 1, b"", "adb: error: failed to stat remote object '{}': No such file or directory".format(
                    args[1]).encode()
            shutil.copyfile(str(source), args[2])
            return 0, "{}: 1 file pulled, 0 skipped.".format(args[1]).encode(), b""
        assert args[0] == "shell", args
        if args[1] == "pm list packages " + vesper_import.APP:
            return 0, b"package:com.vesper.tv\n" if self.installed else b"", b""
        if args[1] == "content call --uri content://com.vesper.tv.dev --method imports":
            if not self.knows_imports:
                return 0, b"Result: Bundle[{error=unknown method imports}]\n", b""
            parts = ["dates=0", "saved=0", "saved_kodyfin=0", "ratings=0", "dismissed=0"]
            for name, note in sorted(self.notes.items()):
                key = vesper_import.stem(name)
                parts += ["{}_result={}".format(key, note[0]), "{}_entries=1".format(key), "{}_added=0".format(key),
                          "{}_at={}".format(key, note[1])]
            return 0, "Result: Bundle[{{{}}}]\n".format(", ".join(parts)).encode(), b""
        raise AssertionError("unexpected adb call: {}".format(args))

    def write(self, argv, payload, timeout):
        """`adb shell content write`, the file on stdin."""
        assert argv[:8] == ["fake-adb", "-s", "fake:5555", "shell", "content", "write", "--uri",
                            argv[7]] and len(argv) == 8, argv
        name = re.match(r"^content://com\.vesper\.tv\.dev/import/(\w+\.jsonl?)$", argv[7]).group(1)
        self.written.append((name, payload))
        self.clock += 1
        self.notes[name] = ("unchanged" if self.kept.get(name) == payload else "taken", self.clock)
        self.kept[name] = payload
        return 0, b"", b""


@pytest.fixture
def root(tmp_path, monkeypatch):
    monkeypatch.setenv(tvnight.ROOT_ENV, str(tmp_path / "backups"))
    monkeypatch.delenv(tvnight.SESSION_ENV, raising=False)
    return tmp_path / "backups"


def run(argv, tv, minute=0):
    lines = []

    def factory(session, writes):
        return tvnight.Device(session, "fake-adb", "fake:5555", writes, runner=tv)
    code = vesper_import.main(argv, device_factory=factory, stdin_runner=tv.write, out=lines.append,
                              now=datetime.datetime(2026, 12, 8, 15, 30 + minute))
    return code, "\n".join(lines)


def test_without_yes_it_only_reads_kodyfins_files(root, tmp_path):
    tv = FakeTV(kodyfin_profile(tmp_path / "tv"))
    code, said = run([], tv)
    assert code == 0
    # Only pulls: nothing asked of Vesper, nothing written
    assert {call[0] for call in tv.calls} == {"pull"} and not tv.written
    folder = root / "2026-12-08_1530_mylist"
    for name in vesper_import.FILES:
        assert (folder / name).read_bytes() == (tmp_path / "tv" / name).read_bytes()
    assert "Títulos que Jellyfin no tiene (elsewhere.json): 2 (1 películas, 1 series)." in said
    assert "(prueba) adb -s $TV shell content write --uri content://com.vesper.tv.dev/import/elsewhere.json" in said
    assert not any(title in said for title in TITLES)
    assert "fake:5555" not in said and "fake:5555" not in (folder / "tvnight.log").read_text(encoding="utf-8")


def test_with_yes_every_file_goes_into_vesper_and_again_changes_nothing(root, tmp_path):
    tv = FakeTV(kodyfin_profile(tmp_path / "tv"))
    code, said = run(["--yes"], tv)
    assert code == 0, said
    assert [name for name, _ in tv.written] == list(vesper_import.FILES)
    for name, payload in tv.written:
        assert payload == (tmp_path / "tv" / name).read_bytes()
    assert "  elsewhere.json: tomado" in said and "En Vesper ahora:" in said
    code, said = run(["--yes"], tv, minute=1)
    assert code == 0
    assert "  mylist.json: sin cambios, ya se había importado" in said
    assert sorted(path.name for path in root.iterdir()) == ["2026-12-08_1530_mylist", "2026-12-08_1531_mylist"]


def test_a_file_kodyfin_never_wrote_is_not_sent(root, tmp_path):
    tv = FakeTV(kodyfin_profile(tmp_path / "tv", without=[dismissed.FILENAME]))
    code, said = run(["--yes"], tv)
    assert code == 0
    assert [name for name, _ in tv.written] == [mylist.FILENAME, elsewhere.FILENAME, ratings.FILENAME, apps.FILENAME,
                                                playlog.FILENAME]
    assert "dismissed.json: no está en la tele" in said


def test_an_apps_row_kodyfin_would_not_read_is_not_sent(root, tmp_path):
    profile = kodyfin_profile(tmp_path / "tv")
    (profile / apps.FILENAME).write_text('{"version": 2, "order": ["com.example.cine"]}', encoding="utf-8")
    tv = FakeTV(profile)
    code, said = run(["--yes"], tv)
    assert code == 0
    assert apps.FILENAME not in [name for name, _ in tv.written]
    assert "approw.json: no tiene la forma de Kodyfin; no se envía." in said


@pytest.mark.parametrize("installed, knows, words", [
    (False, True, "Vesper no está instalada"),
    (True, False, "Esta Vesper no sabe importar todavía"),
])
def test_nothing_is_written_to_a_vesper_that_cannot_take_it(root, tmp_path, installed, knows, words):
    tv = FakeTV(kodyfin_profile(tmp_path / "tv"), installed=installed, knows_imports=knows)
    code, said = run(["--yes"], tv)
    assert code == 1 and words in said
    assert not tv.written


def test_a_tv_out_of_reach_is_said_so(root, tmp_path):
    def away(argv, timeout):
        return 1, b"", b"adb: device 'fake:5555' not found"
    lines = []
    code = vesper_import.main([], device_factory=lambda session, writes: tvnight.Device(
        session, "fake-adb", "fake:5555", writes, runner=away), out=lines.append)
    assert code == 2
    assert "No llego a la tele por adb" in "\n".join(lines)
    assert "fake:5555" not in "\n".join(lines)
