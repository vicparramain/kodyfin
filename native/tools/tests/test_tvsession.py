"""native/tools/tvsession.py against made-up TV output: never a real adb, never the TV. Every address here is a
documentation one (192.0.2.0/24), every package and value invented or Android's own."""

import datetime
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import tvsession  # noqa: E402

PM_F = """package:/system/app/Feedback/Feedback.apk=com.google.android.feedback
package:/data/app/~~Zk3x0a==/com.netflix.ninja-Hq1Yw9==/base.apk=com.netflix.ninja
package:/product/priv-app/LauncherX/LauncherX.apk=com.google.android.apps.tv.launcherx
"""


@pytest.fixture
def root(tmp_path, monkeypatch):
    monkeypatch.setenv(tvsession.ROOT_ENV, str(tmp_path / "backups"))
    monkeypatch.delenv(tvsession.SESSION_ENV, raising=False)
    monkeypatch.delenv(tvsession.TV_ENV, raising=False)
    monkeypatch.setattr(tvsession, "read_env", lambda: {})
    return tmp_path / "backups"


def test_pm_lists_keep_the_name_after_the_last_equals():
    found = tvsession.parse_pm_list(PM_F)
    assert found["com.netflix.ninja"] == "/data/app/~~Zk3x0a==/com.netflix.ninja-Hq1Yw9==/base.apk"
    assert found["com.google.android.apps.tv.launcherx"] == "/product/priv-app/LauncherX/LauncherX.apk"
    plain = tvsession.parse_pm_list("package:com.foo.bar\r\npackage:com.baz.qux uid:10123\nnoise\n")
    assert plain == {"com.foo.bar": None, "com.baz.qux": None}


def test_components_roles_and_accessibility():
    text = "priority=0 preferredOrder=0\n  com.vesper.tv/.HomeAlias\ncom.google.android.apps.tv.launcherx/.home.HomeActivity\n"
    assert tvsession.parse_components(text) == ["com.vesper.tv/.HomeAlias",
                                                "com.google.android.apps.tv.launcherx/.home.HomeActivity"]
    assert tvsession.parse_role_holders("com.vesper.tv;not a package\n") == ["com.vesper.tv"]
    assert tvsession.parse_accessibility("com.vesper.tv/.keys.KeyService:null\r\n") == ["com.vesper.tv/.keys.KeyService"]
    assert tvsession.parse_accessibility("") == []


def test_playback_from_media_sessions():
    assert tvsession.media_playing("state=PlaybackState {state=3, position=10}")
    assert tvsession.media_playing("state=PlaybackState {state=PLAYING(3), position=10}")
    assert not tvsession.media_playing("state=PlaybackState {state=PAUSED(2), position=10}")
    assert not tvsession.media_playing(None)


def test_sessions_are_reused_for_18_hours(tmp_path):
    now = datetime.datetime(2026, 12, 11, 21, 5)
    first = tvsession.choose_session(tmp_path, now=now)
    assert first.name == "2026-12-11_2105"
    first.mkdir()
    assert tvsession.choose_session(tmp_path, now=now + datetime.timedelta(hours=4)) == first  # past midnight too
    later = tvsession.choose_session(tmp_path, now=now + datetime.timedelta(hours=20))
    assert later != first and later.name == "2026-12-12_1705"
    assert tvsession.choose_session(tmp_path, "mine", now) == tmp_path / "mine"
    with pytest.raises(SystemExit):
        tvsession.Session(root=tvsession.REPO / "build" / "x")  # never inside the repo


def test_secrets_never_reach_the_screen_or_the_log(root, monkeypatch):
    monkeypatch.setattr(tvsession, "read_env", lambda: {"TV_ADB_ADDRESS": "192.0.2.7:5555",
                                                        "JELLYFIN_TOKEN": "t0k3nvalue", "JELLYFIN_URL": "https://jf.example"})
    lines = []
    session = tvsession.Session(out=lines.append)
    session.say("adb: device '192.0.2.7:5555' not found; ping 192.0.2.7; t0k3nvalue at https://jf.example")
    assert lines == ["adb: device '$TV' not found; ping $TV_HOST; <JELLYFIN_TOKEN> at <JELLYFIN_URL>"]
    log = (session.path / tvsession.LOG_NAME).read_text(encoding="utf-8")
    assert "192.0.2.7" not in log and "t0k3nvalue" not in log


def test_journal_undoes_only_what_started_newest_first(tmp_path):
    journal = tvsession.Journal(tmp_path / "journal.jsonl")
    first = journal.plan("r1", "home", "role", "a", ["x"], [{"shell": "undo a"}], "1")
    second = journal.plan("r1", "home", "role", "b", ["y"], [{"shell": "undo b"}], "2")
    journal.plan("r1", "home", "role", "c", ["z"], [{"shell": "undo c"}], "3")  # never started
    journal.mark(first, "applying")
    journal.mark(first, "done")
    journal.mark(second, "applying")
    journal.mark(second, "done", ok=False)
    assert [entry["name"] for entry in journal.to_undo("home")] == ["b", "a"]
    journal.mark(second, "undone", ok=True)
    assert [entry["name"] for entry in journal.to_undo("home")] == ["a"]
    assert journal.to_undo("spike") == []


def test_restore_script_and_its_lines(root):
    session = tvsession.Session()
    ident = session.journal.plan(session.run, "home", "packages", "com.google.android.apps.tv.launcherx",
                                 ["pm disable-user"], [{"shell": "pm enable --user 0 com.google.android.apps.tv.launcherx"},
                                                       {"adb": ["reconnect", "offline"]}, {"other": 1}], "enabled")
    session.journal.mark(ident, "applying")
    script = tvsession.restore_script(session, "home").read_text(encoding="utf-8")
    assert "python native/tools/tvspike.py home restore --yes" in script
    assert "\"$ADB\" -s \"$TV\" shell 'pm enable --user 0 com.google.android.apps.tv.launcherx'" in script
    assert "\"$ADB\" -s \"$TV\" reconnect offline" in script
    assert "# not an adb action, left out" in script
    assert "tvspike.py restore --yes" in tvsession.restore_script(session, "spike").read_text(encoding="utf-8")


class FakeTV(object):
    def __init__(self):
        self.commands = []

    def __call__(self, argv, timeout):
        self.commands.append(argv[3:])
        return 0, b"", b""


def test_run_restore_undoes_through_adb_and_marks_the_journal(root):
    session = tvsession.Session(out=lambda text: None)
    ident = session.journal.plan(session.run, "home", "packages", "launcherx", ["pm disable-user"],
                                 [{"shell": "pm enable --user 0 com.google.android.apps.tv.launcherx"}], "enabled")
    session.journal.mark(ident, "applying")
    tv = FakeTV()
    dry = tvsession.Context(SimpleNamespace(yes=False), session,
                            lambda s, writes: tvsession.Device(s, "fake-adb", "192.0.2.7:5555", writes, runner=tv))
    assert tvsession.run_restore(dry, "home") == 0
    assert tv.commands == []  # without --yes nothing runs
    ctx = tvsession.Context(SimpleNamespace(yes=True), session,
                            lambda s, writes: tvsession.Device(s, "fake-adb", "192.0.2.7:5555", writes, runner=tv))
    assert tvsession.run_restore(ctx, "home") == 0
    assert tv.commands == [["shell", "pm enable --user 0 com.google.android.apps.tv.launcherx"]]
    assert session.journal.to_undo("home") == []
    assert tvsession.run_restore(ctx, "home") == 0  # nothing left: "Nada que deshacer"
    assert len(tv.commands) == 1
