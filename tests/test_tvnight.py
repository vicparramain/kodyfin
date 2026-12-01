"""tools/tvnight.py and tools/tvprobe.py against made-up TV output: never a real adb, never the TV.

A FakeTV answers the adb commands the steps send (packages, settings, CEC, the display) from its
own state, and fails on anything else; every Device here runs "fake-adb" against "fake:5555"."""

import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import time
import types
import zipfile
from pathlib import Path

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "tools"))
import tvnight  # noqa: E402
import tvprobe  # noqa: E402

PM_F = """package:/system/app/Feedback/Feedback.apk=com.google.android.feedback
package:/data/app/~~Zk3x0a==/com.netflix.ninja-Hq1Yw9==/base.apk=com.netflix.ninja
package:/product/priv-app/LauncherX/LauncherX.apk=com.google.android.apps.tv.launcherx
package:/system/app/AdServices/AdServices.apk=com.google.android.adservices.api
package:/data/app/~~abc=/org.xbmc.kodi-1==/base.apk=org.xbmc.kodi
"""

# ----- parsers ---------------------------------------------------------------------------------------


def test_pm_lists_keep_the_name_after_the_last_equals():
    found = tvnight.parse_pm_list(PM_F)
    assert found["com.netflix.ninja"] == "/data/app/~~Zk3x0a==/com.netflix.ninja-Hq1Yw9==/base.apk"
    assert found["org.xbmc.kodi"] == "/data/app/~~abc=/org.xbmc.kodi-1==/base.apk"
    plain = tvnight.parse_pm_list("package:com.foo.bar\r\npackage:com.baz.qux uid:10123\nnoise\n")
    assert plain == {"com.foo.bar": None, "com.baz.qux": None}


def test_settings_list_reads_values_with_equals_and_empty_ones():
    found = tvnight.parse_settings_list("a_key=1\nwith_eq=x=y\nempty=\n  continuation of a value\nnull_one=null\n")
    assert found == {"a_key": "1", "with_eq": "x=y", "empty": "", "null_one": "null"}


def test_cec_display_role_and_component_parsers():
    assert tvnight.parse_cec("power_control_mode = to_tv\n", "power_control_mode") == "to_tv"
    assert tvnight.parse_cec("java.lang.IllegalArgumentException: Setting not allowed\n", "power_control_mode") is None
    assert tvnight.parse_preferred_mode("User preferred display mode: null\n") == "null"
    assert tvnight.parse_preferred_mode("User preferred display mode: 3840 2160 60.0\n") == "3840 2160 60.0"
    assert tvnight.parse_match_pref("Match content frame rate type: 1\n") == "1"
    assert tvnight.parse_role_holders("com.google.android.apps.tv.launcherx\n") == ["com.google.android.apps.tv.launcherx"]
    brief = ("2 activities found:\n  Activity #0:\n    priority=0 preferredOrder=0 match=0x108000 specificIndex=-1"
             " isDefault=true\n    com.google.android.apps.tv.launcherx/.home.HomeActivity\n  Activity #1:\n"
             "    priority=-1000 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false\n"
             "    com.google.android.tungsten.setupwraith/com.google.android.libraries.tv.RecoveryActivity\n")
    assert tvnight.parse_components(brief) == [
        "com.google.android.apps.tv.launcherx/.home.HomeActivity",
        "com.google.android.tungsten.setupwraith/com.google.android.libraries.tv.RecoveryActivity"]


def test_accessibility_keeps_other_services_and_adds_ours_once():
    assert tvnight.merge_accessibility("null") == tvnight.COMPANION_REDIRECT
    other = "com.other.app/.Helper"
    assert tvnight.merge_accessibility(other) == other + ":" + tvnight.COMPANION_REDIRECT
    ours = "com.kodyfin.home/.home.RedirectService"
    assert tvnight.merge_accessibility(other + ":" + ours) == other + ":" + ours


def test_redirect_state_reads_the_key_filter_capability():
    dump = ("Bound services:{Service[label=Kodyfin Home: Google TV's home opens Kodyfin, feedbackType[FEEDBACK_GENERIC],"
            " capabilities=0, eventTypes=TYPES_WINDOW_STATE_CHANGED]}\n"
            "Enabled services:{{com.kodyfin.home/com.kodyfin.home.home.RedirectService}}\n")
    assert tvnight.redirect_state(dump) == (True, False)
    assert tvnight.redirect_state(dump.replace("capabilities=0", "capabilities=8")) == (True, True)
    assert tvnight.redirect_state("Enabled services:{}\n") == (False, None)


def test_companion_log_prints_counts_and_timings_never_titles():
    log = ("11-30 21:00:01.000 I/KodyfinHome( 999): listings granted: com.netflix.ninja: watchnext=2 channels=0 programs=0\n"
           "11-30 21:00:02.000 W/KodyfinHome( 999): Seguir viendo: Unable to resolve host example.invalid\n"
           "11-30 21:00:03.000 I/KodyfinHome( 999): Kodi answered after 412 ms\n"
           "11-30 21:00:03.100 I/KodyfinHome( 999): sent [Home] after 450 ms\n"
           "11-30 21:05:00.000 I/KodyfinHome( 999): background sync: synced (Watch Next) in 80 ms: Kodyfin told\n")
    keep, others = tvnight.companion_counts(log)
    assert keep == ["listings granted: com.netflix.ninja: watchnext=2 channels=0 programs=0",
                    "Kodi answered after 412 ms", "sent [Home] after 450 ms",
                    "background sync: synced (Watch Next) in 80 ms: Kodyfin told"]
    assert others == 1
    counts = tvnight.apps_json_counts(json.dumps({"apps": [{}, {}], "continue": [{"source": "netflix"}, {"source": "netflix"},
                                                 {"source": "watchlist"}], "youtube": {"items": [1, 2, 3]}, "listings": True}))
    assert counts == {"apps": 2, "continue": {"netflix": 2, "watchlist": 1}, "youtube": 3, "listings": True}


def test_the_companions_status_says_whether_it_syncs_by_itself():
    now = 1764600000.0

    def status(**fields):
        data = {"version": 1, "app": "0.7.0", "code": 8, "background": True, "since": int(now * 1000) - 3600000,
                "alive": int(now * 1000) - 300000, "synced": int(now * 1000) - 720000}
        data.update(fields)
        return json.dumps(data)
    assert tvnight.companion_status(status(), now) == (
        "Sincroniza sola: sí (0.7.0; última señal hace 5 min, último sync propio hace 12 min); "
        "Kodyfin no le pide SyncActivity.")
    assert tvnight.companion_status(status(synced=0), now).startswith(
        "Sincroniza sola: sí (0.7.0; última señal hace 5 min, último sync propio nunca)")
    assert tvnight.companion_status(status(background=False), now) == (
        "Sincroniza sola: no (0.7.0; su accesibilidad está apagada); Kodyfin le pide SyncActivity.")
    assert tvnight.companion_status(status(alive=int(now * 1000) - 5 * 3600000), now) == (
        "Sincroniza sola: no (0.7.0; sin señal desde hace 5 h); Kodyfin le pide SyncActivity.")
    for text in ("", "{half", json.dumps({"version": 9})):
        assert tvnight.companion_status(text, now) == (
            "Sincroniza sola: no (sin status.json: un companion anterior a 0.7.0); Kodyfin le pide SyncActivity.")


def test_apps_rows_put_installed_apps_first_with_their_names():
    components = tvnight.parse_components(
        "    com.netflix.ninja/.MainActivity\n    org.xbmc.kodi/.Splash\n"
        "    com.google.android.apps.tv.launcherx/.Apps\n    com.netflix.ninja/.Other\n")
    rows = tvnight.apps_rows(components, tvnight.parse_pm_list(PM_F), {"org.xbmc.kodi": "Kodi 22"})
    assert [(row["label"], row["package"], row["system"]) for row in rows] == [
        ("Kodi 22", "org.xbmc.kodi", False), ("Netflix", "com.netflix.ninja", False),
        ("", "com.google.android.apps.tv.launcherx", True)]


def edid_bytes():
    edid = bytearray(256)
    edid[0:8] = b"\x00\xff\xff\xff\xff\xff\xff\x00"
    maker = ((ord("S") - 64) << 10) | ((ord("A") - 64) << 5) | (ord("M") - 64)
    edid[8], edid[9] = maker >> 8, maker & 0xFF
    edid[10], edid[11], edid[16], edid[17] = 0x34, 0x12, 10, 32
    edid[54:72] = bytes([0, 0, 0, 0xFC, 0]) + b"QE65LS03B\n   "
    edid[126] = 1
    block = bytearray(128)
    block[0], block[1] = 0x02, 0x03
    data = bytearray()
    data += bytes([(1 << 5) | 6, (1 << 3) | 1, 0x07, 0x07, (10 << 3) | 5, 0x06, 0x01])  # LPCM 2ch; E-AC3 6ch JOC
    data += bytes([(3 << 5) | 7, 0x03, 0x0C, 0x00, 0x10, 0x00, 0x00, 60])  # HDMI VSDB 1.0.0.0, 300 MHz
    data += bytes([(7 << 5) | 3, 6, 0x0D, 0x01])  # HDR static metadata: SDR, ST2084, HLG
    block[2] = 4 + len(data)
    block[4:4 + len(data)] = data
    edid[128:256] = block
    return bytes(edid)


def test_edid_summary_reads_maker_audio_and_hdmi_blocks():
    lines = tvnight.edid_summary(edid_bytes())
    assert lines[0].startswith("maker SAM  product 0x1234")
    assert "name QE65LS03B" in lines
    assert "audio LPCM 2ch 32,44.1,48 kHz" in lines
    assert "audio E-AC3 6ch 44.1,48 kHz +JOC (Atmos)" in lines
    assert "HDMI VSDB physical address 1.0.0.0  max TMDS 300 MHz" in lines
    assert "HDR static metadata, EOTFs: SDR, ST2084/HDR10, HLG" in lines
    assert tvnight.edid_summary(b"") == ["no EDID (0 bytes)"]


# ----- the plans: debloat and settings ---------------------------------------------------------------


def test_debloat_targets_are_batch_a_and_b_only_by_name():
    assert tvnight.debloat_targets() == list(tvnight.DEBLOAT_A)
    assert tvnight.debloat_targets(["videos"])[-1] == "com.google.android.videos"
    with pytest.raises(SystemExit):
        tvnight.debloat_targets(["com.google.android.apps.tv.launcherx"])
    assert not tvnight.find_never(tvnight.DEBLOAT_A + tuple(tvnight.DEBLOAT_B.values()))
    for never in ("com.google.android.apps.tv.launcherx", "com.google.android.tungsten.setupwraith",
                  "com.google.android.katniss", "com.google.android.tv.remote.service",
                  "com.google.android.apps.mediashell", "com.android.vending", "com.google.android.gms",
                  "com.google.android.gsf", "com.android.tv.settings", "com.google.android.tv.dfuservice",
                  "com.google.android.tv.overlay.dfuservice", "com.android.providers.tv", "org.xbmc.kodi",
                  "com.kodyfin.home", "android", "com.android.systemui", "com.google.android.tv.axel",
                  "com.google.android.tts", "rm -rf /"):
        assert tvnight.find_never([never]) == [never], never


def test_debloat_states_from_the_lists():
    states = tvnight.debloat_states(["a.b", "c.d", "e.f"], {"a.b": None, "c.d": None}, {"c.d": None})
    assert states == {"a.b": "enabled", "c.d": "disabled", "e.f": "missing"}


def write_backup(folder, settings=None, cec=None, prefs=None, packages=PM_F, disabled=""):
    folder.mkdir(parents=True, exist_ok=True)
    settings = settings or {}
    for namespace in ("global", "secure", "system"):
        (folder / "settings-{}.txt".format(namespace)).write_text(
            "".join("{}={}\n".format(k, v) for k, v in settings.get(namespace, {"some_key": "1"}).items()), encoding="utf-8")
    (folder / "cec-settings.txt").write_text(cec if cec is not None else (
        "hdmi_cec_enabled = 1\npower_control_mode = broadcast\npower_state_change_on_active_source_lost = standby_now\n"
        "volume_control_enabled = 1\n"), encoding="utf-8")
    (folder / "display-prefs.txt").write_text(prefs if prefs is not None else (
        "Match content frame rate type: 1\nUser preferred display mode: null\nUser disabled HDR types: []\n"),
        encoding="utf-8")
    (folder / "packages-f.txt").write_text(packages, encoding="utf-8")
    (folder / "packages-d.txt").write_text(disabled, encoding="utf-8")
    (folder / "index.json").write_text("[]", encoding="utf-8")


def test_settings_plan_from_a_backup(tmp_path):
    write_backup(tmp_path, settings={
        "global": {"encoded_surround_output": "1", "hdr_conversion_mode": "2", "window_animation_scale": "0.5"},
        "secure": {"minimal_post_processing_allowed": "0", "sleep_timeout": "-1"},
        "system": {"screen_off_timeout": "900000"}})
    current = tvnight.current_from_backup(tmp_path)
    rows = {item.key: (value, action) for item, value, action in tvnight.settings_rows(tvnight.select_items(), current)}
    assert rows["secure/match_content_frame_rate"] == ("null", "change")
    assert rows["secure/minimal_post_processing_allowed"] == ("0", "same")
    assert rows["global/encoded_surround_output"] == ("1", "change")
    assert rows["cec/hdmi_cec_enabled"] == ("1", "same")
    assert rows["cec/power_control_mode"] == ("broadcast", "change")
    assert rows["cec/power_state_change_on_active_source_lost"] == ("standby_now", "change")
    assert rows["system/screen_off_timeout"] == ("900000", "same")
    assert rows["secure/sleep_timeout"] == ("-1", "change")
    assert rows["secure/attentive_timeout"] == ("null", "change")
    assert "global/window_animation_scale" not in rows  # optional
    checks = {key: ok for key, value, ok, note in tvnight.check_rows(current)}
    assert checks == {"global/hdr_conversion_mode": False, "global/are_user_disabled_hdr_formats_allowed": True,
                      "global/user_disabled_hdr_formats": True, "global/low_power_standby_enabled": False}
    assert current["match_pref"] == "1"


def test_optional_groups_replace_and_select(tmp_path):
    keys = {item.key: item.target for item in tvnight.select_items(["surround-manual", "animations"])}
    assert keys["global/encoded_surround_output"] == "3"
    assert keys["global/encoded_surround_output_enabled_formats"] == "5,6,18"
    assert keys["global/window_animation_scale"] == "0.5"
    only = tvnight.select_items(only=["power_control_mode", "secure/sleep_timeout"])
    assert [item.key for item in only] == ["cec/power_control_mode", "secure/sleep_timeout"]
    skipped = tvnight.select_items(skip=["attentive_timeout"])
    assert "secure/attentive_timeout" not in [item.key for item in skipped]
    with pytest.raises(SystemExit):
        tvnight.select_items(["everything"])


def test_undo_of_each_kind():
    items = {item.key: item for item in tvnight.SETTINGS if item.group in ("default", "resolution")}
    match = items["secure/match_content_frame_rate"]
    assert match.undo("null", "1") == [{"shell": "settings delete secure match_content_frame_rate"},
                                       {"shell": "cmd display set-match-content-frame-rate-pref 1"}]
    assert match.undo("0") == [{"shell": "settings put secure match_content_frame_rate 0"}]
    assert items["cec/power_control_mode"].undo("broadcast") == [
        {"shell": "cmd hdmi_control cec_setting set power_control_mode broadcast"}]
    mode = items["display/user_preferred_mode"]
    assert mode.undo("null") == [{"shell": "cmd display clear-user-preferred-display-mode"}]
    assert mode.undo("1920 1080 60.0") == [{"shell": "cmd display set-user-preferred-display-mode 1920 1080 60.0"}]
    assert tvnight.values_equal("3840 2160 60.0", "3840 2160 60") and not tvnight.values_equal("1", "2")


def test_backup_diff(tmp_path):
    write_backup(tmp_path / "a", settings={"secure": {"sleep_timeout": "-1"}}, disabled="")
    write_backup(tmp_path / "b", settings={"secure": {"sleep_timeout": "1800000", "new_key": "x"}},
                 disabled="package:com.google.android.feedback\n")
    lines = tvnight.backup_diff(tmp_path / "a", tmp_path / "b")
    assert "+ desactivados com.google.android.feedback" in lines
    assert "~ secure/sleep_timeout: -1 -> 1800000" in lines
    assert "~ secure/new_key: (no) -> x" in lines


# ----- the session, the journal and the steps against a fake TV --------------------------------------


class FakeTV(object):
    """Answers what the steps send, from its own state; anything else fails the test."""

    def __init__(self, packages=PM_F, disabled=(), settings=None, cec=None):
        self.calls = []
        self.packages = tvnight.parse_pm_list(packages)
        self.disabled = set(disabled)
        self.settings = settings or {"global": {}, "secure": {}, "system": {}}
        self.cec = cec or {"hdmi_cec_enabled": "1", "power_control_mode": "broadcast",
                           "power_state_change_on_active_source_lost": "standby_now", "volume_control_enabled": "1"}
        self.match_pref = "1"
        self.preferred = None
        self.before_write = None

    canned = {}

    def __call__(self, argv, timeout):
        assert argv[:3] == ["fake-adb", "-s", "fake:5555"] or argv[:2] == ["fake-adb", "connect"], argv
        args = argv[3:]
        self.calls.append(args)
        if args[0] == "exec-out" and args[1].startswith("dumpsys SurfaceFlinger --edid"):
            return 0, edid_bytes(), b""
        if args[0] == "push":
            return 0, b"1 file pushed", b""
        if args[0] != "shell":
            raise AssertionError("unexpected adb call: {}".format(args))
        if args[1] in self.canned:
            answer = self.canned[args[1]]
            answer = answer(self) if callable(answer) else answer
            return (answer[0], answer[1].encode("utf-8"), b"") if isinstance(answer, tuple) else (0, answer.encode("utf-8"), b"")
        return 0, self.shell(args[1]).encode("utf-8"), b""

    def writes(self):
        return [call[1] for call in self.calls if re.match(r"(pm (disable|enable)|settings (put|delete)|"
                                                           r"cmd hdmi_control cec_setting set|cmd display set|sync)", call[1])]

    def shell(self, command):
        words = shlex.split(command)
        if re.match(r"(pm (disable|enable)|settings (put|delete)|cmd hdmi_control cec_setting set|cmd display set)",
                    command) and self.before_write:
            self.before_write(command)
        if words[:3] == ["pm", "list", "packages"]:
            flags = [w for w in words[3:] if w.startswith("-")]
            names = [w for w in words[3:] if not w.startswith("-")]
            chosen = [p for p in self.packages if (not names or names[0] in p)
                      and ("-d" not in flags or p in self.disabled) and ("-e" not in flags or p not in self.disabled)]
            return "".join("package:{}\n".format(p) for p in chosen)
        if words[:3] == ["pm", "disable-user", "--user"]:
            self.disabled.add(words[4])
            return "Package {} new state: disabled-user\n".format(words[4])
        if words[:3] == ["pm", "enable", "--user"]:
            self.disabled.discard(words[4])
            return "Package {} new state: enabled\n".format(words[4])
        if words == ["sync"]:
            return ""
        if words[:2] == ["settings", "get"]:
            return self.settings[words[2]].get(words[3], "null") + "\n"
        if words[:2] == ["settings", "put"]:
            self.settings[words[2]][words[3]] = words[4]
            return ""
        if words[:2] == ["settings", "delete"]:
            self.settings[words[2]].pop(words[3], None)
            return "Deleted 1 rows\n"
        if words[:4] == ["cmd", "hdmi_control", "cec_setting", "get"]:
            return "{} = {}\n".format(words[4], self.cec[words[4]])
        if words[:4] == ["cmd", "hdmi_control", "cec_setting", "set"]:
            self.cec[words[4]] = words[5]
            return "{} = {}\n".format(words[4], words[5])
        if command == "cmd display get-match-content-frame-rate-pref":
            return "Match content frame rate type: {}\n".format(self.match_pref)
        if words[:3] == ["cmd", "display", "set-match-content-frame-rate-pref"]:
            self.match_pref = words[3]
            return ""
        if command == "cmd display get-user-preferred-display-mode":
            return "User preferred display mode: {}\n".format(self.preferred or "null")
        if command.startswith("p=$(pidof -s org.xbmc.kodi);"):  # measure cpu's loop
            return "100.00 500 100\n101.00 520 105\n102.00 560 110\n"
        raise AssertionError("unexpected command: " + command)


@pytest.fixture
def root(tmp_path, monkeypatch):
    monkeypatch.setenv(tvnight.ROOT_ENV, str(tmp_path / "backups"))
    monkeypatch.delenv(tvnight.SESSION_ENV, raising=False)
    return tmp_path / "backups"


def run(argv, tv=None, kodi=None):
    lines = []

    def factory(session, writes):
        if tv is None:
            raise AssertionError("this step must not reach the TV")
        return tvnight.Device(session, "fake-adb", "fake:5555", writes, runner=tv)
    code = tvnight.main(argv, device_factory=factory, kodi_factory=kodi, out=lines.append)
    return code, "\n".join(lines)


def only_session(root):
    folders = [folder for folder in root.iterdir() if folder.is_dir()]
    assert len(folders) == 1
    return folders[0]


def test_sessions_are_reused_for_18_hours(tmp_path):
    import datetime
    now = datetime.datetime(2026, 11, 30, 21, 5)
    first = tvnight.choose_session(tmp_path, now=now)
    assert first.name == "2026-11-30_2105"
    first.mkdir()
    assert tvnight.choose_session(tmp_path, now=now + datetime.timedelta(hours=4)) == first  # past midnight too
    later = tvnight.choose_session(tmp_path, now=now + datetime.timedelta(hours=20))
    assert later != first and later.name == "2026-12-01_1705"
    assert tvnight.choose_session(tmp_path, "mine", now) == tmp_path / "mine"
    with pytest.raises(SystemExit):
        tvnight.Session(root=tvnight.REPO / "build" / "x")  # never inside the repo


def test_secrets_never_reach_the_screen_or_the_log(root, monkeypatch):
    monkeypatch.delenv("TVNIGHT_TV", raising=False)
    monkeypatch.setattr(tvnight, "read_env", lambda: {"TV_ADB_ADDRESS": "192.0.2.7:5555", "KODI_HTTP_PORT": "8080",
                                                      "KODI_TV_HTTP_PASSWORD": "s3cretpass", "KODI_HTTP_USER": "kodi"})
    lines = []
    session = tvnight.Session(out=lines.append)
    session.say("adb: device '192.0.2.7:5555' not found; http://192.0.2.7:8080 as kodi with s3cretpass")
    assert lines == ["adb: device '$TV' not found; http://$TV_HOST:8080 as kodi with <KODI_TV_HTTP_PASSWORD>"]
    assert "192.0.2.7" not in (session.path / "tvnight.log").read_text(encoding="utf-8")


def test_plans_read_only_the_backup(root):
    code, out = run(["debloat", "plan"])
    assert code == 1 and "No hay copia" in out
    session = tvnight.choose_session(root)
    write_backup(session / "backup-before", disabled="package:com.google.android.adservices.api\n")
    code, out = run(["debloat", "plan", "--with", "videos"])
    assert code == 0
    assert re.search(r"com\.google\.android\.feedback\s+activo -> se desactiva", out)
    assert re.search(r"com\.google\.android\.adservices\.api\s+ya desactivado", out)
    assert re.search(r"com\.google\.android\.apps\.tv\.netoscope\s+no está", out)
    assert "com.google.android.videos" in out
    code, out = run(["settings", "plan"])
    assert code == 0 and "secure/match_content_frame_rate" in out and "!! global/hdr_conversion_mode" in out


def test_debloat_without_yes_changes_nothing(root):
    tv = FakeTV()
    code, out = run(["debloat", "apply"], tv)
    assert code == 0
    assert not [w for w in tv.writes()]
    assert "(prueba) adb -s $TV shell 'pm disable-user --user 0 com.google.android.feedback'" in out
    assert not (only_session(root) / "journal.jsonl").exists()
    tv2 = FakeTV()
    run(["debloat", "apply", "--yes", "--dry-run"], tv2)
    assert not tv2.writes()


def test_debloat_writes_its_undo_before_each_disable_and_restores(root):
    tv = FakeTV(disabled={"com.google.android.adservices.api"})
    seen = []

    def check(command):
        session = only_session(root)
        journal = (session / "journal.jsonl").read_text(encoding="utf-8")
        package = command.split()[-1]
        if command.startswith("pm disable-user"):
            assert '"name": "{}"'.format(package) in journal
            assert "pm enable --user 0 " + package in (session / "restore-debloat.sh").read_text(encoding="utf-8")
            seen.append(package)
    tv.before_write = check
    code, out = run(["debloat", "apply", "--yes"], tv)
    assert code == 0, out
    assert seen == ["com.google.android.feedback"]  # the only one installed and enabled
    assert tv.disabled == {"com.google.android.adservices.api", "com.google.android.feedback"}
    assert "Coinciden con lo previsto" in out
    disables = [c for c in tv.writes() if c.startswith("pm disable-user")]
    assert disables == ["pm disable-user --user 0 com.google.android.feedback"]
    assert tv.writes()[-1] == "sync"
    code, out = run(["debloat", "restore", "--yes"], tv)
    assert code == 0, out
    assert tv.disabled == {"com.google.android.adservices.api"}  # what was disabled before stays so
    code, out = run(["debloat", "restore", "--yes"], tv)
    assert "Nada que deshacer" in out


def test_settings_apply_and_restore_round_trip(root):
    tv = FakeTV(settings={"global": {"encoded_surround_output": "1"}, "secure": {"sleep_timeout": "-1"},
                          "system": {"screen_off_timeout": "900000"}})
    original = json.loads(json.dumps(tv.settings)), dict(tv.cec)
    code, out = run(["settings", "apply"], tv)
    assert code == 0 and not tv.writes()
    order = []
    tv.before_write = lambda command: order.append(
        (command, (only_session(root) / "journal.jsonl").read_text(encoding="utf-8").count('"event": "planned"')))
    code, out = run(["settings", "apply", "--yes"], tv)
    assert code == 0, out
    assert len(order) == 7 and all(planned == 7 for _, planned in order)  # every undo written before any change
    assert tv.settings["secure"]["match_content_frame_rate"] == "2"
    assert tv.settings["global"]["encoded_surround_output"] == "0"
    assert tv.settings["secure"]["attentive_timeout"] == "14400000"
    assert tv.cec["power_control_mode"] == "to_tv" and tv.cec["power_state_change_on_active_source_lost"] == "none"
    script = (only_session(root) / "restore-settings.sh").read_text(encoding="utf-8")
    assert "settings delete secure match_content_frame_rate" in script
    tv.match_pref = "2"
    tv.before_write = None
    code, out = run(["settings", "restore", "--yes"], tv)
    assert code == 0, out
    assert (tv.settings, tv.cec) == original
    assert tv.match_pref == "1"  # the live value back too, as the key was unset


def test_journal_undoes_only_what_started_newest_first(tmp_path):
    journal = tvnight.Journal(tmp_path / "journal.jsonl")
    first = journal.plan("r1", "settings", "settings", "a", ["x"], [{"shell": "undo a"}], "1")
    second = journal.plan("r1", "settings", "settings", "b", ["y"], [{"shell": "undo b"}], "2")
    journal.plan("r1", "settings", "settings", "c", ["z"], [{"shell": "undo c"}], "3")  # never started
    journal.mark(first, "applying")
    journal.mark(first, "done")
    journal.mark(second, "applying")
    journal.mark(second, "done", ok=False)
    assert [entry["name"] for entry in journal.to_undo("settings")] == ["b", "a"]
    journal.mark(second, "undone", ok=True)
    assert [entry["name"] for entry in journal.to_undo("settings")] == ["a"]
    assert journal.to_undo("debloat") == []


class FakeKodi(object):
    def __init__(self, session):
        self.events = FakeKodi.events
        self.session = session
        self.settings = {"audiooutput.dtspassthrough": True, "audiooutput.channels": 1, "videoplayer.seeksteps": [-10, 10]}

    def snapshot(self):
        self.events.append("snapshot")
        wanted = [("passthrough", "audiooutput.dtspassthrough", False), ("passthrough", "audiooutput.channels", 8),
                  ("seek", "videoplayer.seeksteps", [-10, 10])]
        return {"wanted": wanted, "current": {key: self.settings[key] for _, key, _ in wanted},
                "extra": [("plugin.video.jellycon", "promptPlayNextEpisodePercentage", "100", "95")],
                "versioncheck": True, "versioncheck_id": "service.xbmc.versioncheck",
                "passthrough_device": "audiooutput.passthroughdevice", "device_now": "AUDIOTRACK:AudioTrack (IEC)"}

    def versions(self):
        return {"plugin.video.kodyfin": "0.1.0"}

    def apply(self):
        journal = (self.session.path / "journal.jsonl").read_text(encoding="utf-8")
        assert '"value": true' in journal and '"key": "audiooutput.channels", "value": 1' in journal
        self.events.append("apply")
        self.settings.update({"audiooutput.dtspassthrough": False, "audiooutput.channels": 8})
        return True, None, ""

    def push(self, ids):
        self.events.append("push")
        return True, None, "".join("{}: done in 1.0 s\n".format(addon) for addon in ids)

    def clean_restart(self):
        self.events.append("restart")
        return True

    def setting(self, key):
        return self.settings[key]

    def status(self):
        return "target: tv | Kodi 22.0"

    def undo(self, action):
        self.events.append(("undo", action.get("key") or action.get("addon")))
        return True, ""


def test_kodi_step_journals_then_applies_pushes_and_restarts(root, monkeypatch):
    monkeypatch.setattr(tvnight, "git", lambda *args: {"--abbrev-ref": "main", "--short": "a85dbbd"}.get(
        args[1] if len(args) > 1 else "", ""))
    FakeKodi.events = []
    code, out = run(["kodi"], kodi=FakeKodi)
    assert code == 0 and FakeKodi.events == ["snapshot"]
    assert "audiooutput.dtspassthrough" in out and "(prueba) python tools/dev.py push" in out
    code, out = run(["kodi", "--yes"], kodi=FakeKodi)
    assert code == 0, out
    assert FakeKodi.events == ["snapshot", "snapshot", "apply", "push", "restart"]
    assert "Add-ons instalados: 7 de 7" in out and "siguen puestos" in out
    FakeKodi.events = []
    code, out = run(["kodi", "restore", "--yes"], kodi=FakeKodi)
    assert code == 0, out
    assert ("undo", "audiooutput.channels") in FakeKodi.events and FakeKodi.events[-1] == "restart"


def backup_answers(disabled="package:com.google.android.adservices.api\n"):
    answers = {command: "" for _, command in tvnight.BACKUP}
    answers.update({
        "pm list packages -f": PM_F,
        "pm list packages -d": disabled,
        "settings list global": "encoded_surround_output=1\nhdr_conversion_mode=2\n",
        "settings list secure": "sleep_timeout=-1\nandroid_id=0000\n",
        "settings list system": "screen_off_timeout=900000\n",
        "cmd package resolve-activity --brief " + tvnight.HOME_QUERY:
            "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n"
            "com.google.android.apps.tv.launcherx/.home.HomeActivity\n",
        "cmd role get-role-holders --user 0 android.app.role.HOME": "com.google.android.apps.tv.launcherx\n",
        "settings get secure enabled_accessibility_services; settings get secure accessibility_enabled": "null\nnull\n",
        "dumpsys SurfaceFlinger --display-id": 'Display 4619827259835644672 (HWC display 0): port=0 pnpId=SAM\n',
        "pidof org.xbmc.kodi || true": "4242\n",
        "appops get org.xbmc.kodi MANAGE_EXTERNAL_STORAGE": "MANAGE_EXTERNAL_STORAGE: allow; time=+1d\n",
        "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'":
            "  topResumedActivity=ActivityRecord{b3c u0 org.xbmc.kodi/.Main t12}\n",
    })
    answers[[c for _, c in tvnight.BACKUP if "JSONRPC.Ping" in c][0]] = '{"id":1,"jsonrpc":"2.0","result":"pong"}'
    answers[[c for _, c in tvnight.BACKUP if c.startswith("dumpsys meminfo")][0]] = (1, "")  # a failure is kept going
    return answers


def test_backup_takes_everything_read_only_and_diffs(root):
    tv = FakeTV()
    tv.canned = backup_answers()
    code, out = run(["backup"], tv)
    assert code == 0, out
    assert not tv.writes()
    folder = only_session(root) / "backup-before"
    for name, _ in tvnight.BACKUP:
        assert (folder / name).exists(), name
    assert (folder / "edid-4619827259835644672.bin").read_bytes() == edid_bytes()
    assert "maker SAM" in (folder / "edid-4619827259835644672.txt").read_text(encoding="utf-8")
    assert "Paquetes: 5 instalados, 1 desactivados." in out
    assert "rol HOME: com.google.android.apps.tv.launcherx" in out
    assert "JSON-RPC local (TCP 9090): responde" in out and "acceso a todos los archivos: allow" in out
    assert "En pantalla: org.xbmc.kodi/.Main" in out and "Sin respuesta útil: meminfo.txt" in out
    tv.canned = backup_answers("package:com.google.android.adservices.api\npackage:com.google.android.feedback\n")
    code, out = run(["backup", "--label", "after"], tv)
    assert code == 0 and (only_session(root) / "backup-after").is_dir()
    code, out = run(["backup", "diff"])
    assert "+ desactivados com.google.android.feedback" in out


class CompanionTV(FakeTV):
    """The Streamer as the companion's report describes it: set-home-activity says Success and
    changes nothing while launcherx is enabled."""

    def __init__(self):
        FakeTV.__init__(self)
        self.companion = False
        self.granted = False
        self.home = "com.google.android.apps.tv.launcherx/.home.HomeActivity"
        self.role = "com.google.android.apps.tv.launcherx"
        logcat = ("11-30 21:00:01.000 I/KodyfinHome( 999): listings granted: com.netflix.ninja: watchnext=2 channels=0 programs=0\n"
                  "11-30 21:00:01.100 W/KodyfinHome( 999): Seguir viendo: A Secret Title failed\n")
        apps = json.dumps({"apps": [{"package": "com.netflix.ninja", "label": "Netflix"}], "listings": True,
                           "continue": [{"source": "netflix", "title": "A Secret Title"}], "youtube": {"items": []}})

        def install(tv):
            tv.companion = True
            return "Success\n"

        def uninstall(tv):
            tv.companion = False
            return "Success\n"

        def grant(tv):
            tv.granted = True
            return ""

        def revoke(tv):
            tv.granted = False
            return ""

        def accessibility(tv):
            enabled = tv.settings["secure"].get("enabled_accessibility_services", "")
            if "com.kodyfin.home" not in enabled:
                return "Enabled services:{}\n"
            return ("Bound services:{Service[label=Kodyfin Home: Google TV's home opens Kodyfin, capabilities=0, "
                    "eventTypes=TYPES_WINDOW_STATE_CHANGED]}\nEnabled services:{{" + enabled + "}}\n")

        def role_add(tv):
            tv.role = "com.google.android.apps.tv.launcherx"
            return ""
        self.canned = {
            "pm list packages com.kodyfin.home": lambda tv: "package:com.kodyfin.home\n" if tv.companion else "",
            "pm install -r /data/local/tmp/kh.apk": install,
            "pm uninstall com.kodyfin.home": uninstall,
            "rm -f /data/local/tmp/kh.apk": "",
            "dumpsys package com.kodyfin.home | grep -m1 versionName": "    versionName=0.1.0\n",
            "dumpsys package com.kodyfin.home | grep android.permission.READ_TV_LISTINGS":
                lambda tv: "      android.permission.READ_TV_LISTINGS: granted={}\n".format(str(tv.granted).lower()),
            "pm grant com.kodyfin.home android.permission.READ_TV_LISTINGS": grant,
            "pm revoke com.kodyfin.home android.permission.READ_TV_LISTINGS": revoke,
            "date +'%m-%d %H:%M:%S.000'": "11-30 21:00:00.000\n",
            "am start -n com.kodyfin.home/.SyncActivity": "Starting: Intent { cmp=com.kodyfin.home/.SyncActivity }\n",
            "logcat -d -v time -T '11-30 21:00:00.000' -s KodyfinHome:V": logcat,
            "cat /sdcard/Android/media/com.kodyfin.home/kodyfin/apps.json": apps,
            "cat /sdcard/Android/media/com.kodyfin.home/kodyfin/status.json 2>/dev/null": lambda tv: json.dumps(
                {"version": 1, "app": "0.7.0", "code": 8, "background": True, "since": int(time.time() * 1000) - 60000,
                 "alive": int(time.time() * 1000), "synced": 0}) if tv.companion else "",
            "cmd package resolve-activity --brief " + tvnight.HOME_QUERY: lambda tv: "priority=0\n" + tv.home + "\n",
            "cmd role get-role-holders --user 0 android.app.role.HOME": lambda tv: tv.role + "\n",
            "cmd package set-home-activity --user 0 com.kodyfin.home/.HomeActivity": "Success\n",
            "cmd package set-home-activity --user 0 com.google.android.apps.tv.launcherx/.home.HomeActivity": "Success\n",
            "cmd role add-role-holder --user 0 android.app.role.HOME com.google.android.apps.tv.launcherx": role_add,
            "dumpsys accessibility": accessibility,
        }


def test_companion_steps_and_their_undo(root, tmp_path, monkeypatch):
    import zipfile
    monkeypatch.setattr(tvnight.time, "sleep", lambda seconds: None)
    apk = tmp_path / "app-release.apk"
    with zipfile.ZipFile(apk, "w") as archive:
        archive.writestr("AndroidManifest.xml", b"\x03\x00")
        archive.writestr("classes.dex", b"dex\n")
    tv = CompanionTV()
    code, out = run(["companion", "install", "--apk", str(apk)], tv)
    assert code == 0 and not tv.companion and "(prueba) adb -s $TV push" in out
    assert not [call for call in tv.calls if call[0] == "push"]
    code, out = run(["companion", "install", "--apk", str(apk), "--yes"], tv)
    assert code == 0 and tv.companion and "instalado, versión 0.1.0" in out, out
    script = only_session(root) / "restore-companion.sh"
    assert "pm uninstall com.kodyfin.home" in script.read_text(encoding="utf-8")
    code, out = run(["companion", "sync", "--yes"], tv)
    assert code == 0 and tv.granted, out
    assert "listings granted: com.netflix.ninja: watchnext=2" in out and "Secret" not in out
    assert "apps.json: 1 apps, Seguir viendo netflix 1, YouTube 0 vídeos" in out
    assert "Sincroniza sola: sí (0.7.0; última señal hace 0 min, último sync propio nunca)" in out
    code, out = run(["companion", "home1", "--yes"], tv)
    assert code == 0 and "no lo ha tomado" in out, out
    code, out = run(["companion", "home2", "--yes"], tv)
    assert code == 1 and "intento 1 sigue puesto" in out
    code, out = run(["companion", "undo", "home1", "--yes"], tv)
    assert code == 0, out
    assert ["shell", "cmd package set-home-activity --user 0 com.google.android.apps.tv.launcherx/.home.HomeActivity"] in tv.calls
    code, out = run(["companion", "home2", "--yes"], tv)
    assert code == 0, out
    assert tv.settings["secure"]["enabled_accessibility_services"] == tvnight.COMPANION_REDIRECT
    assert tv.settings["secure"]["accessibility_enabled"] == "1"
    assert "Redirección: activa; filtra teclas: no." in out
    code, out = run(["companion", "undo", "all", "--yes"], tv)
    assert code == 0, out
    assert "enabled_accessibility_services" not in tv.settings["secure"]
    assert "accessibility_enabled" not in tv.settings["secure"]
    assert not tv.granted and not tv.companion
    assert "pm uninstall" not in script.read_text(encoding="utf-8")  # nothing left to undo


def test_apps_and_idle_cpu(root):
    tv = FakeTV()
    tv.canned = {
        "cmd package query-activities --brief " + tvnight.LEANBACK_QUERY:
            "2 activities found:\n  Activity #0:\n    priority=0\n    com.netflix.ninja/.MainActivity\n"
            "  Activity #1:\n    priority=0\n    org.xbmc.kodi/.Splash\n",
        "pm list packages -f": PM_F,
        "cat /sdcard/Android/media/com.kodyfin.home/kodyfin/apps.json 2>/dev/null": "",
    }
    code, out = run(["apps"], tv)
    assert code == 0 and re.search(r"Netflix\s+com\.netflix\.ninja", out) and re.search(r"Kodi\s+org\.xbmc\.kodi", out)
    code, out = run(["measure", "cpu"], tv)
    assert code == 0 and "media 35 %, mín. 25, máx. 45" in out, out


def test_kodi_step_wants_main(root, monkeypatch):
    monkeypatch.setattr(tvnight, "git", lambda *args: "agent/x" if "--abbrev-ref" in args else "")
    FakeKodi.events = []
    code, out = run(["kodi", "--yes"], kodi=FakeKodi)
    assert code == 1 and "main" in out and FakeKodi.events == []


# ----- tvprobe: the scripts, the recording and the maths ---------------------------------------------


@pytest.mark.skipif(not shutil.which("sh"), reason="no POSIX sh here")
@pytest.mark.parametrize("script", [tvprobe.counters_script(3600), tvprobe.frames_script(0.5, 40),
                                    tvprobe.frames_script(1, 100, tvprobe.STOP_FILE), tvprobe.LOGCAT_COMMAND])
def test_device_scripts_parse_as_posix_sh(script):
    done = subprocess.run(["sh", "-n", "-c", script], capture_output=True, text=True)
    assert done.returncode == 0, done.stderr


def test_key_lines_count_only_presses():
    assert tvprobe.parse_key("[   51234.000123] /dev/input/event3: EV_KEY       KEY_DOWN             DOWN    ") == (
        51234.000123, "KEY_DOWN", "DOWN")
    up = tvprobe.parse_key("[   51234.100000] /dev/input/event3: EV_KEY       KEY_DOWN             UP")
    assert up[2] == "UP" and not tvprobe.is_down(up[2])  # the scratch counted this release as a press
    assert tvprobe.is_down("00000001") and not tvprobe.is_down("00000002")
    assert tvprobe.parse_key("[   1.0] EV_SYN SYN_REPORT 00000000") is None


def test_present_times_skip_empty_and_pending_entries():
    lines = ["16666666", "100 200 300", "0 0 0", "100 9223372036854775807 300", "150 250 350", "150 250 350"]
    assert tvprobe.present_times(lines) == [200, 250]


def burst(start, count=18, step=1 / 60.0, stall_after=None, stall=0.0):
    frames, at = [], start
    for index in range(count):
        frames.append(round(at, 6))
        at += step + (stall if stall_after == index else 0.0)
    return frames


def keys_at(times, start_host=10000.0, name="KEY_DOWN"):
    return [tvprobe.Key(start_host + (t - times[0]), t, name) for t in times]


def test_windows_latency_and_gaps():
    keys = keys_at([100.0, 101.0, 102.0])
    # the second key's burst stalls once and is still moving when the third key comes
    frames = burst(100.040) + burst(101.030, count=58, stall_after=5, stall=0.104) + burst(102.050)
    rows = tvprobe.key_windows(keys, sorted(frames))
    assert [row["first_ms"] for row in rows][:2] == [40.0, 30.0]
    assert [row["busy"] for row in rows] == [False, False, True]
    assert rows[0]["longest"] == pytest.approx(16.7, abs=0.2)
    assert rows[1]["longest"] == pytest.approx(120.7, abs=0.2)
    summary = tvprobe.latency_summary(rows)
    assert summary["n"] == 2 and summary["busy"] == 1 and summary["p95"] == 40.0 and summary["pass"] is True


def test_percentile_is_nearest_rank():
    values = list(range(10, 101, 10))
    assert tvprobe.percentile(values, 95) == 100 and tvprobe.percentile(values, 50) == 50
    assert tvprobe.percentile([30], 95) == 30 and tvprobe.percentile([], 95) is None


def test_idle_returns_and_the_ten_seconds_after():
    start_host = 1000.0
    times = [5000.0, 5000.8, 5001.6]
    keys = [tvprobe.Key(start_host + 35 * 60 + (t - 5000.0), t, "KEY_DOWN") for t in times]
    keys.append(tvprobe.Key(keys[-1].host + 31 * 60, 9000.0, "KEY_UP"))
    returns = tvprobe.idle_returns(keys, 30, start=start_host)
    assert [(index, round(idle)) for index, idle in returns] == [(0, 2100), (3, 1860)]
    smooth = sorted(burst(5000.04) + burst(5000.84) + burst(5001.64))
    assert tvprobe.after_idle(keys, smooth, 0)["pass"] is True
    stalled = sorted(burst(5000.04, stall_after=3, stall=0.2) + burst(5000.84) + burst(5001.64))
    result = tvprobe.after_idle(keys, stalled, 0)
    assert result["pass"] is False and result["over"][0] == pytest.approx(216.7, abs=0.2)
    assert result["keys"] == 3 and result["first_ms"] == 40.0
    assert tvprobe.idle_returns(keys[:3], 30) == []  # no start: the first key has nothing before it


def recording_text():
    k = "[ {:>12.6f}] /dev/input/event3: EV_KEY       {}             {}"
    lines = ["N 1000.000 probe for 8 h", "Y 1000.500 SurfaceView[org.xbmc.kodi/org.xbmc.kodi.Main](BLAST)#42",
             "C 1001.000 S 500.10 4242 100 50 7 900 51200 60",
             "C 1001.010 V pswpin 10 pswpout 2 pgmajfault 30 workingset_refault_file 5 workingset_refault_anon 1",
             "C 1001.020 M MemAvailable: 1048576 kB Cached: 2048 kB SwapFree: 4096 kB",
             "C 1001.030 F 1800000 1000000", "C 1001.040 G 650000000",
             "C 1002.000 S 501.10 4242 160 60 37 950 51200 61",
             "C 1002.010 V pswpin 25 pswpout 2 pgmajfault 60 workingset_refault_file 9 workingset_refault_anon 1"]
    lines.append("K 2900.010 " + k.format(7000.0, "KEY_DOWN", "DOWN"))
    lines.append("K 2900.090 " + k.format(7000.08, "KEY_DOWN", "UP"))
    frames = burst(7000.045)
    lines.append("R 2900.600 " + " ".join(str(int(t * 1e9)) for t in frames))
    lines.append("L 2900.200 2026-11-30 21:00:00.000 T:1 info <general>: GET https://example.invalid/Items?api_key=abc")
    lines.append("P 2899.000 4242 before")
    lines.append("X 2910.000 stopped")
    return "\n".join(lines) + "\n"


def test_read_recording_and_the_report(tmp_path):
    path = tmp_path / "probe.log"
    path.write_text(recording_text(), encoding="utf-8")
    rec = tvprobe.read_recording(path)
    assert len(rec.keys) == 1 and rec.keys[0].name == "KEY_DOWN" and rec.keys[0].mono == 7000.0
    assert len(rec.frames) == 18 and rec.layers and rec.pids[0][1] == "4242"
    second = tvprobe.per_second(rec.counters)[1002]
    assert second["cpu"] == pytest.approx(70.0) and second["majflt"] == pytest.approx(30.0)
    assert second["swapin"] == pytest.approx(15.0) and second["rss"] == 200
    lines = []
    summary = tvprobe.probe_report(path, 30, out=lines.append)
    text = "\n".join(lines)
    assert summary["returns"] and "-> CUMPLE (máx. 50 ms)" in text  # 31 min after the recording started
    assert "api_key" not in text and "example.invalid" not in text  # the log line printed is scrubbed


def test_home_measure_from_its_recording(tmp_path):
    k = "[ {:>12.6f}] /dev/input/event3: EV_KEY       KEY_HOMEPAGE         DOWN"
    frames = burst(2000.25, count=22)
    lines = ["P 8999.000 4242 before", "K 9000.020 " + k.format(2000.0),
             "A 9000.100 11-30 I wm_set_resumed_activity: [0,com.google.android.apps.tv.launcherx/.home.HomeActivity,x]",
             "A 9000.200 11-30 I wm_set_resumed_activity: [0,org.xbmc.kodi/.Main,resumeTopActivity]",
             "A 9000.300 11-30 I KodyfinHome: Kodi answered after 210 ms",
             "A 9000.350 11-30 I KodyfinHome: sent [Home] after 260 ms",
             "R 9001.000 " + " ".join(str(int(t * 1e9)) for t in frames), "P 9010.000 4242 after"]
    path = tmp_path / "home.log"
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    result = tvprobe.return_result(tvprobe.read_recording(path), "home")
    assert result["first_ms"] == 250 and result["settle_ms"] == pytest.approx(600, abs=2)
    assert result["flash"] is True and result["limit_ms"] == 1500 and result["pass"] is True
    assert result["companion_answered_ms"] == 210 and result["companion_sent_ms"] == 260
    assert result["cold"] is False
    assert [component for _, component in result["resumed"]][0].startswith("com.google.android.apps.tv.launcherx")
    lines = []
    tvprobe.describe_return(result, lines.append)
    assert "Inicio: Kodi en pantalla a los 250 ms" in lines[0]


def test_home_inside_kodyfin_and_the_cover_in_the_measure(tmp_path):
    k = "[ {:>12.6f}] /dev/input/event3: EV_KEY       KEY_HOMEPAGE         DOWN"
    frames = burst(2000.17, count=14)
    # Home inside Kodyfin (companion 0.8.0): no window changes, Kodyfin moves at once
    lines = ["P 8999.000 4242 before", "K 9000.020 " + k.format(2000.0),
             "A 9000.150 11-30 I KodyfinHome: redirect: HOME in Kodyfin (held 95 ms): Inicio to Kodyfin's handler "
             "38 ms after the release",
             "R 9001.000 " + " ".join(str(int(t * 1e9)) for t in frames), "P 9010.000 4242 after"]
    path = tmp_path / "home-inside.log"
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    result = tvprobe.return_result(tvprobe.read_recording(path), "home")
    assert result["inside_ms"] == 38 and result["flash"] is False and result["cover"] is None
    lines = []
    tvprobe.describe_return(result, lines.append)
    assert any("Dentro de Kodyfin: el companion tomó Inicio y avisó a Kodyfin a los 38 ms" in line for line in lines)
    # From another app: the cover's span and Kodyfin's own entry, from the PRESS line
    press = ("A 9000.900 11-30 I KodyfinHome: redirect: PRESS #3 [closeSystemDialogs] signs: closeSystemDialogs +0; "
             "cover drawn +14 ms; Google TV's home +180 ms (1); Kodi running, asked +480 ms (1), in front +610 ms; "
             "Inicio to Kodyfin's handler +590 ms; re-raises 0; cover down +1410 ms (Kodi stayed in front 800 ms), "
             "to Kodyfin's own entry; settle 300, stable 800 ms; keys off; trail: x")
    path.write_text("\n".join(lines_of_cover(k, press)) + "\n", encoding="utf-8")
    result = tvprobe.return_result(tvprobe.read_recording(path), "home")
    assert result["cover"] == {"up_ms": 14, "down_ms": 1410, "entry": True} and result["inside_ms"] is None
    out = []
    tvprobe.describe_return(result, out.append)
    assert any("de +14 ms a +1410 ms, y luego Inicio sube desde su propio fondo" in line for line in out)
    faded = press.replace("to Kodyfin's own entry", "fade 200 ms")
    path.write_text("\n".join(lines_of_cover(k, faded)) + "\n", encoding="utf-8")
    assert tvprobe.return_result(tvprobe.read_recording(path), "home")["cover"]["entry"] is False


def lines_of_cover(k, press):
    frames = burst(2000.6, count=14)
    return ["P 8999.000 4242 before", "K 9000.020 " + k.format(2000.0),
            "A 9000.100 11-30 I wm_set_resumed_activity: [0,com.google.android.apps.tv.launcherx/.home.HomeActivity,x]",
            "A 9000.500 11-30 I wm_set_resumed_activity: [0,org.xbmc.kodi/.Main,resumeTopActivity]", press,
            "R 9002.000 " + " ".join(str(int(t * 1e9)) for t in frames), "P 9010.000 4242 after"]


def test_jank_walk_counts_the_stalls():
    times = [300.0 + i for i in range(12)]
    keys = keys_at(times[:6]) + keys_at(times[6:], name="KEY_UP")
    frames = []
    for index, at in enumerate(times):
        frames += burst(at + 0.03, stall_after=4 if index == 7 else None, stall=0.06)
    rec = tvprobe.Recording()
    rec.keys, rec.frames = keys, sorted(frames)
    result = tvprobe.jank_result(rec)
    assert result["keys"] == 12 and result["pass"] is False
    assert result["over"] == [pytest.approx(76.7, abs=0.2)]
    assert result["latency"]["p95"] == 30.0


def test_cpu_from_samples_and_scrub():
    assert tvprobe.cpu_from_samples("100.00 500 100\n101.00 520 105\n102.00 530 110\nbad line\n") == [25.0, 15.0]
    assert tvprobe.scrub("open https://host.example/x?api_key=1 Token=abc") == "open <…> <…>"


# ----- quiet: Google TV's own launcher, as quiet as it can be ------------------------------------------

LAUNCHERX = tvnight.LAUNCHERX
CALENDAR = "com.google.android.syncadapters.calendar"
DSU = "com.android.dynsystem"
QUIET_PM = PM_F + ("package:/product/app/GoogleCalendarSyncAdapter/GoogleCalendarSyncAdapter.apk=" + CALENDAR + "\n"
                   "package:/system/priv-app/DynamicSystemInstallationService/DynamicSystemInstallationService.apk="
                   + DSU + "\npackage:/data/app/~~d==/com.google.android.apps.tv.dreamx-1==/base.apk="
                   + tvnight.DREAMX + "\n")
EXEMPT = "system-excidle,com.android.providers.downloads,10045\nsystem,com.google.android.gms,10146\n"


def probe_text(enabled="1", appops="No operations.", bucket="10", auto="null", exempt=EXEMPT,
               disabled="", installed=QUIET_PM):
    return ("## screensaver_enabled\n{}\n## screensaver_components\ncom.google.android.apps.tv.dreamx/.service.Backdrop\n"
            "## appops\n{}\n## bucket\n{}\n## autobucket\n{}\n## exempt\n{}## disabled\n{}## installed\n{}".format(
                enabled, appops, bucket, auto, exempt, disabled,
                "".join("package:{}\n".format(name) for name in tvnight.parse_pm_list(installed))))


def test_quiet_probe_parsers():
    state = tvnight.parse_quiet_probe(probe_text())
    assert state["screensaver_enabled"] == "1" and state["appops"] == "default" and state["bucket"] == "10"
    assert state["autobucket"] == "null" and state["exempt"]["com.google.android.gms"] == "system"
    assert state["disabled"] == set() and CALENDAR in state["installed"]
    assert tvnight.parse_appops_mode("RUN_ANY_IN_BACKGROUND: ignore; time=+2h3m ago\n") == "ignore"
    assert tvnight.parse_appops_mode("Uid mode: RUN_ANY_IN_BACKGROUND: deny\nRUN_ANY_IN_BACKGROUND: allow\n") == "allow"
    assert tvnight.parse_appops_mode("Uid mode: RUN_ANY_IN_BACKGROUND: ignore\n") == "ignore"
    assert tvnight.parse_appops_mode("Error: Unknown package: x\n") is None
    assert tvnight.setting_value(["null"]) == "null" and tvnight.setting_value([]) is None
    assert tvnight.setting_value(["java.lang.SecurityException: no"]) is None
    # nothing readable comes back as unknown, never as "off" or "no packages"
    empty = tvnight.parse_quiet_probe("## screensaver_enabled\n## exempt\n## installed\n# stderr:\nboom\n")
    assert empty["screensaver_enabled"] is None and empty["exempt"] is None and empty["installed"] is None
    assert tvnight.parse_quiet_probe(probe_text(exempt="user,{},10200\n".format(LAUNCHERX)))["exempt"] == {
        LAUNCHERX: "user"}
    assert tvnight.QUIET_PROBE.count("## ") == len(tvnight.QUIET_PROBE_PARTS)


def changes_of(groups, extras=(), **state):
    found = tvnight.parse_quiet_probe(probe_text(**state))
    return tvnight.quiet_changes(groups, list(extras), found)


def test_quiet_changes_by_group():
    changes, notes = changes_of(["screensaver", "background", "extra"])
    assert [(c.part, c.label, c.before, c.target) for c in changes] == [
        ("screensaver", "secure/screensaver_enabled", "1", "0"),
        ("background", LAUNCHERX + " RUN_ANY_IN_BACKGROUND", "default", "ignore"),
        ("extra", CALENDAR, "enabled", "disabled"), ("extra", DSU, "enabled", "disabled")]
    assert changes[0].undo() == [{"shell": "settings put secure screensaver_enabled 1"}]
    assert changes[1].write_command() == "cmd appops set {} RUN_ANY_IN_BACKGROUND ignore".format(LAUNCHERX)
    assert changes[1].undo() == [{"shell": "cmd appops set {} RUN_ANY_IN_BACKGROUND default".format(LAUNCHERX)}]
    assert changes[2].undo() == [{"shell": "pm enable --user 0 " + CALENDAR}]
    unset, _ = changes_of(["screensaver"], enabled="null")
    assert unset[0].undo() == [{"shell": "settings delete secure screensaver_enabled"}]
    # the background limit only where it can act: not exempt, not undone by each Home press
    for state, words in (({"exempt": EXEMPT + "system,{},10123\n".format(LAUNCHERX)}, "exento"),
                         ({"auto": "true"}, "cada Inicio"), ({"appops": "RUN_ANY_IN_BACKGROUND: ignore"}, "ya está"),
                         ({"appops": ""}, "sin dato")):
        changes, notes = changes_of(["background"], **state)
        assert not changes and words in notes[0], (state, notes)
    # dreamx only with the screensaver off, now or in the same run, and after it
    changes, notes = changes_of(["extra"], ["dreamx"])
    assert not changes and "salvapantallas" in notes[0]
    changes, _ = changes_of(["screensaver", "extra"], ["dreamx"])
    assert [c.name for c in changes] == ["screensaver_enabled", tvnight.DREAMX]
    changes, _ = changes_of(["extra"], ["dreamx"], enabled="0")
    assert [c.name for c in changes] == [tvnight.DREAMX]
    changes, notes = changes_of(["extra"], disabled="package:" + DSU + "\n", installed=PM_F + "package:" + DSU + "\n")
    assert not changes and notes == [CALENDAR + ": no está", DSU + ": ya desactivado"]
    args = tvnight.build_parser().parse_args(["quiet", "apply", "--extra", "dreamx,calendar"])
    assert tvnight.quiet_groups(args) == (["extra"], ["dreamx", "calendar"])
    with pytest.raises(SystemExit):
        tvnight.quiet_groups(tvnight.build_parser().parse_args(["quiet", "apply", "--extra", "launcherx"]))
    assert not tvnight.find_never([package for package, _, _, _ in tvnight.QUIET_EXTRA.values()])


class QuietTV(FakeTV):
    """The Streamer for the quiet step: the screensaver in settings, launcherx's appop, the probe, the
    remote's buttons and the logs they leave."""

    def __init__(self, appops="default", playing=False):
        FakeTV.__init__(self, packages=QUIET_PM, settings={
            "global": {}, "system": {},
            "secure": {"screensaver_enabled": "1", "enabled_accessibility_services": tvnight.COMPANION_REDIRECT,
                       "voice_interaction_service": "com.google.android.katniss/.search.serviceapi.VoiceService",
                       "voice_recognition_service": "com.google.android.tts/com.google.android.apps.speech.tts"
                                                    ".googletts.service.GoogleTTSRecognitionService"}})
        self.appops = appops
        self.playing = playing
        self.events = ""
        self.canned = {
            tvnight.QUIET_PROBE: lambda tv: tv.probe(),
            "cmd package resolve-activity --brief " + tvnight.HOME_QUERY: "priority=2\n" + LAUNCHERX + "/.home.HomeActivity\n",
            "cmd package query-receivers --brief -a android.intent.action.GLOBAL_BUTTON":
                "1 receivers found:\n  Receiver #0:\n    priority=0\n    " + LAUNCHERX + "/.globalbutton.GlobalKeyListener_Receiver\n",
            "cmd package query-activities --brief -a android.app.action.TOGGLE_NOTIFICATION_HANDLER_PANEL":
                "1 activities found:\n  Activity #0:\n    " + LAUNCHERX + "/.dashboard.DashboardHandler\n",
            "cmd package resolve-activity --brief " + tvnight.LEANBACK_QUERY + " com.android.vending":
                "priority=0\ncom.android.vending/com.google.android.finsky.tvmainactivity.TvMainActivity\n",
            "cmd package resolve-activity --brief -a android.settings.SETTINGS": "priority=1\ncom.android.tv.settings/.MainSettings\n",
            "dumpsys media_session": lambda tv: "    state=PlaybackState {{state={}, position=0}}\n".format(
                "PLAYING(3)" if tv.playing else "PAUSED(2)"),
            tvnight.LOGCAT_MARK: "12-01 21:00:00.000\n",
        }

    def probe(self):
        appops = "No operations." if self.appops == "default" else "RUN_ANY_IN_BACKGROUND: {}; time=+1s".format(self.appops)
        disabled = "".join("package:{}\n".format(p) for p in sorted(self.disabled))
        return probe_text(enabled=self.settings["secure"].get("screensaver_enabled", "null"), appops=appops,
                          disabled=disabled)

    def writes(self):
        return [call[1] for call in self.calls if re.match(r"(pm (disable|enable)|settings (put|delete)|cmd appops set|"
                                                           r"input keyevent|am start|sync)", call[1])]

    def shell(self, command):
        words = shlex.split(command)
        if words[:3] == ["cmd", "appops", "set"]:
            if self.before_write:
                self.before_write(command)
            self.appops = words[5]
            return ""
        if words[:3] == ["cmd", "appops", "get"]:
            return "No operations.\n" if self.appops == "default" else "RUN_ANY_IN_BACKGROUND: {}\n".format(self.appops)
        if words[:2] == ["input", "keyevent"] or words[:2] == ["am", "start"]:
            target = {"190": "com.google.android.youtube.tv/com.google.android.apps.youtube.tv.activity.ShellActivity",
                      "191": "com.netflix.ninja/.MainActivity", "313": "org.xbmc.kodi/.Main",
                      "--longpress": LAUNCHERX + "/.dashboard.DashboardActivity",
                      "KEYCODE_HOME": "org.xbmc.kodi/.Main"}.get(words[2], words[-1])
            if words[:2] == ["am", "start"] and words[2] == "-a":
                target = "com.android.tv.settings/.MainSettings"
            self.events = ("12-01 21:00:01.000   695   720 I wm_set_resumed_activity: [0,{},resumeTopActivity]\n"
                           .format(target))
            return ""
        if command.startswith("logcat -d -b events"):
            return self.events
        if command.startswith("logcat -d -b crash"):
            return ""
        return FakeTV.shell(self, command)


def test_quiet_plan_reads_only_the_backup(root):
    code, out = run(["quiet", "plan"])
    assert code == 1 and "No hay copia" in out
    session = tvnight.choose_session(root)
    write_backup(session / "backup-before", packages=QUIET_PM)  # an older backup: no quiet.txt
    code, out = run(["quiet", "plan"])
    assert code == 0 and "copia sin quiet.txt" in out and "sin dato del permiso" in out
    write_backup(session / "backup-quiet", packages=QUIET_PM)
    (session / "backup-quiet" / "quiet.txt").write_text(probe_text(), encoding="utf-8")
    code, out = run(["quiet", "plan"])
    assert code == 0, out
    assert "según backup-quiet" in out and "Modo Solo aplicaciones" in out
    assert "[screensaver] secure/screensaver_enabled: 1 -> 0" in out
    assert "[background] {} RUN_ANY_IN_BACKGROUND: default -> ignore".format(LAUNCHERX) in out
    assert "[extra] {}: activo -> desactivado".format(CALENDAR) in out and "set-standby-bucket" in out


def test_quiet_apply_without_yes_changes_nothing(root):
    tv = QuietTV()
    code, out = run(["quiet", "apply", "--with", "screensaver", "--with", "background"], tv)
    assert code == 0 and not tv.writes()
    assert "(prueba) adb -s $TV shell 'settings put secure screensaver_enabled 0'" in out
    assert not (only_session(root) / "journal.jsonl").exists()
    code, out = run(["quiet", "apply", "--yes"], tv)
    assert code == 1 and "Elige con --with" in out and not tv.writes()


def test_quiet_apply_writes_every_undo_first_and_restores(root):
    tv = QuietTV()
    seen = []

    def check(command):
        journal = (only_session(root) / "journal.jsonl").read_text(encoding="utf-8")
        script = (only_session(root) / "restore-quiet.sh").read_text(encoding="utf-8")
        seen.append((command, journal.count('"event": "planned"'), "pm enable --user 0 " + tvnight.DREAMX in script))
    tv.before_write = check
    code, out = run(["quiet", "apply", "--yes", "--with", "screensaver", "--with", "background", "--with", "extra",
                     "--extra", "calendar,dreamx"], tv)
    assert code == 0, out
    assert [command for command, _, _ in seen] == [
        "settings put secure screensaver_enabled 0", "cmd appops set {} RUN_ANY_IN_BACKGROUND ignore".format(LAUNCHERX),
        "pm disable-user --user 0 " + CALENDAR, "pm disable-user --user 0 " + tvnight.DREAMX]
    assert all(planned == 4 and undo_written for _, planned, undo_written in seen)  # every undo before any change
    assert tv.settings["secure"]["screensaver_enabled"] == "0" and tv.appops == "ignore"
    assert tv.disabled == {CALENDAR, tvnight.DREAMX} and tv.writes()[-1] == "sync"
    code, out = run(["quiet", "check"], tv)
    assert "Salvapantallas de Android: apagado" in out and "segundo plano ignore" in out
    code, out = run(["quiet", "restore", "--yes", "--with", "extra"], tv)
    assert code == 0 and tv.disabled == set() and tv.appops == "ignore", out
    code, out = run(["quiet", "restore", "--yes"], tv)
    assert code == 0, out
    assert tv.settings["secure"]["screensaver_enabled"] == "1" and tv.appops == "default"
    code, out = run(["quiet", "restore", "--yes"], tv)
    assert "Nada que deshacer" in out


def test_quiet_verify_reads_then_presses_each_button(root, monkeypatch):
    monkeypatch.setattr(tvnight.time, "sleep", lambda seconds: None)
    tv = QuietTV()
    code, out = run(["quiet", "verify"], tv)
    assert code == 0 and not tv.writes(), out
    assert "OK Botones del mando (GLOBAL_BUTTON): {}/.globalbutton".format(LAUNCHERX) in out
    assert "OK Redirección de Inicio a Kodyfin: activa" in out
    assert "OK Reconocimiento de voz (micrófono de Buscar): com.google.android.tts/" in out
    code, out = run(["quiet", "verify", "--launch"], tv)
    assert not tv.writes() and "(prueba) Botón de YouTube: input keyevent 190" in out
    code, out = run(["quiet", "verify", "--launch", "--yes"], tv)
    assert code == 0, out
    assert "OK Botón de YouTube: delante com.google.android.youtube.tv/" in out
    assert "OK Play Store: delante com.android.vending/" in out and "Kodyfin NO volvió" not in out
    assert "am start -n com.android.vending/com.google.android.finsky.tvmainactivity.TvMainActivity" in tv.writes()
    assert tv.writes().count("input keyevent KEYCODE_HOME") == len(tvnight.VERIFY_LAUNCH)
    assert "Cierres inesperados durante la prueba: ninguno." in out
    tv.disabled.add(LAUNCHERX)
    tv.playing = True
    code, out = run(["quiet", "verify", "--launch", "--yes"], tv)
    assert code == 1 and "!! Imprescindibles activos: desactivados: " + LAUNCHERX in out
    assert "Algo se está reproduciendo" in out


def test_resumed_crashes_and_playback_from_the_logs():
    events = ("12-01 21:00:01.000   695   720 I wm_set_resumed_activity: [0,com.netflix.ninja/.MainActivity,x]\n"
              "12-01 21:00:03.000   695   720 I wm_set_resumed_activity: [0,org.xbmc.kodi/.Main,resumeTopActivity]\n")
    assert tvnight.resumed_components(events) == ["com.netflix.ninja/.MainActivity", "org.xbmc.kodi/.Main"]
    crash = ("12-01 21:00:01.000 E/AndroidRuntime( 1234): FATAL EXCEPTION: main\n"
             "12-01 21:00:01.000 E/AndroidRuntime( 1234): Process: com.google.android.apps.tv.launcherx, PID: 1234\n"
             "12-01 21:00:02.000 E/AndroidRuntime( 1234): Process: com.google.android.apps.tv.launcherx, PID: 1234\n")
    assert tvnight.crashed_processes(crash) == [LAUNCHERX]
    assert tvnight.media_playing("state=PlaybackState {state=3, position=10}")
    assert tvnight.media_playing("state=PlaybackState {state=PLAYING(3), position=10}")
    assert not tvnight.media_playing("state=PlaybackState {state=PAUSED(2), position=10}")


# ----- quiet measure ---------------------------------------------------------------------------------


def stat_line(name, pid, utime, stime, start):
    fields = ["S", "483", "483", "0", "0", "-1", "1077952832", "100", "0", "0", "0", str(utime), str(stime), "0", "0",
              "20", "0", "80", "0", str(start), "2000000", "30000"]
    return "P {} {} (ps.tv.launcher x) {}".format(name, pid, " ".join(fields))


def measure_texts(wakeups=12, alarms=34, launcherx_pss=150957):
    meminfo = ("Applications Memory Usage (in Kilobytes):\n\n** MEMINFO in pid 1816 [{l}] **\n"
               "                   Pss  Private\n        TOTAL   {p}   120000   10000\n App Summary\n"
               "           TOTAL PSS:   {p}            TOTAL RSS:   221667\n\n"
               "** MEMINFO in pid 1841 [{l}:coreservices] **\n        TOTAL    39766    30000\n").format(
                   l=LAUNCHERX, p=launcherx_pss)
    alarm = ("  Alarm Stats:\n  u0a62:{l} +1s234ms running, {w} wakeups:\n"
             "    +1s0ms 10 wakes {a} alarms, last -5m2s3ms:\n      *walarm*:{l}/androidx.work\n"
             "    +234ms 2 wakes 4 alarms, last -1h:\n      *alarm*:{l}/x\n"
             "  1000:android +5m1s running, 300 wakeups:\n    +1m 100 wakes 100 alarms, last -1s:\n").format(
                 l=LAUNCHERX, w=wakeups, a=alarms - 4)
    jobs = ("Registered 2 jobs:\n  JOB #u0a62/101: 5c7d3e8 {l}/androidx.work.impl.background.systemjob.SystemJobService\n"
            "  JOB #u0a62/102: 1a2b3c4 {l}/com.google.Job\nJob history:\n"
            "     -12m3s4ms   START: #u0a62/101 *job*/{l}/androidx.work\n"
            "     -12m1s0ms  STOP-P: #u0a62/101 *job*/{l}/androidx.work successful\n"
            "     -2h3m0ms    START: #u0a62/102 *job*/{l}/com.google.Job\n").format(l=LAUNCHERX)
    procstats = ("AGGREGATED OVER LAST 24 HOURS:\n  * {l} / u0a62 / v1022477184:\n"
                 "           TOTAL: 100% (140MB-151MB-160MB/120MB-130MB-140MB/200MB-221MB-230MB over 96)\n"
                 "            Home: 99% (140MB-151MB-160MB/120MB-130MB-140MB/200MB-221MB-230MB over 95)\n"
                 "  * {l}:coreservices / u0a62 / v1022477184:\n"
                 "           TOTAL: 100% (38MB-40MB-42MB/30MB-31MB-32MB/100MB-110MB-120MB over 96)\n").format(l=LAUNCHERX)
    return {"meminfo-launcherx.txt": meminfo, "alarm.txt": alarm, "jobs-launcherx.txt": jobs,
            "procstats-launcherx.txt": procstats,
            "procstats-dreamx.txt": "  * {} / u0a70 / v1:\n           TOTAL: 0.52%\n".format(tvnight.DREAMX),
            "quiet.txt": probe_text()}


def test_measure_parsers():
    assert tvnight.duration_seconds("+1h2m3s45ms") == pytest.approx(3723.045)
    assert tvnight.duration_seconds("-12m") == 720 and tvnight.duration_seconds("0") == 0
    uptime, processes = tvnight.parse_proc_snapshot("170000.50 600000.00\n" + stat_line(LAUNCHERX, 1816, 5000, 1200, 1500))
    assert uptime == 170000.5
    assert processes[LAUNCHERX] == {"pid": 1816, "cpu_s": 62.0, "start_s": 15.0, "age_s": 169985.5}
    texts = measure_texts()
    assert tvnight.parse_meminfo_pss(texts["meminfo-launcherx.txt"]) == {LAUNCHERX: 150957,
                                                                         LAUNCHERX + ":coreservices": 39766}
    assert tvnight.parse_alarm_stats(texts["alarm.txt"], {LAUNCHERX}) == {
        LAUNCHERX: {"wakeups": 12, "alarms": 34, "running_s": 1.234}}
    assert tvnight.parse_job_history(texts["jobs-launcherx.txt"], LAUNCHERX) == {"registered": 2, "started_last_hour": 1}
    stats = tvnight.parse_procstats(texts["procstats-launcherx.txt"] + texts["procstats-dreamx.txt"])
    assert stats[LAUNCHERX] == {"running_pct": 100.0, "pss_avg_mb": 151.0}
    assert stats[tvnight.DREAMX] == {"running_pct": 0.52, "pss_avg_mb": None}


def test_measure_rates_and_report():
    def snapshot(label, uptime, cpu_ticks, wakeups, pss, pid=1816):
        proc = "{} 0\n{}\n".format(uptime, stat_line(LAUNCHERX, pid, cpu_ticks, 0, 1500))
        return tvnight.measure_summary(proc, measure_texts(wakeups=wakeups, alarms=wakeups * 3, launcherx_pss=pss),
                                       label, "2026-12-01 {:02d}:00:00".format(int(uptime // 3600) % 24))
    summaries = [snapshot("before", 72000, 10000, 100, 150000), snapshot("before", 75600, 13600, 112, 152000),
                 snapshot("after", 79200, 10400, 112, 110000, pid=2001), snapshot("after", 82800, 10760, 114, 112000,
                                                                                   pid=2001)]
    rates = tvnight.measure_rates(summaries)
    assert [(rate["from"], rate["to"], rate["hours"]) for rate in rates] == [
        ("before", "before", 1.0), ("before", "after", 1.0), ("after", "after", 1.0)]
    assert rates[0]["cpu"] == {LAUNCHERX: 1.0} and rates[1]["cpu"] == {}  # a new pid: no interval
    assert rates[0]["wakeups"][LAUNCHERX] == 12.0 and rates[2]["wakeups"][LAUNCHERX] == 2.0
    lines = tvnight.measure_report_lines(summaries)
    assert "Antes -> después (launcherx): PSS 186 -> 147 MB; CPU 1,00 -> 0,10 %; despertares 12,0 -> 2,0 por hora." in lines
    # a reboot between two snapshots gives no interval
    assert tvnight.measure_rates([summaries[1], snapshot("after", 600, 10, 1, 100000)]) == []


def test_quiet_measure_writes_a_snapshot_and_report_reads_it(root):
    tv = QuietTV()
    texts = measure_texts()
    tv.canned = dict(tv.canned)
    tv.canned[tvnight.measure_proc_command()] = "170000.50 600000.00\n" + stat_line(LAUNCHERX, 1816, 5000, 1200, 1500)
    for name, command in tvnight.MEASURE_DUMPS:
        tv.canned.setdefault(command, texts.get(name, ""))
    code, out = run(["quiet", "measure", "--label", "before"], tv)
    assert code == 0 and not tv.writes(), out
    folder = next((only_session(root) / "quiet").glob("measure-*-before"))
    summary = json.loads((folder / "summary.json").read_text(encoding="utf-8"))
    assert summary["pss_kb"][LAUNCHERX] == 150957 and summary["appops"] == "default"
    assert "launcherx 186 MB" in out
    code, out = run(["quiet", "report"], tv)
    assert code == 0 and "before" in out


def test_backup_diff_shows_the_background_limit(tmp_path):
    write_backup(tmp_path / "a")
    write_backup(tmp_path / "b")
    (tmp_path / "a" / "quiet.txt").write_text(probe_text(), encoding="utf-8")
    (tmp_path / "b" / "quiet.txt").write_text(probe_text(appops="RUN_ANY_IN_BACKGROUND: ignore"), encoding="utf-8")
    assert "~ {} RUN_ANY_IN_BACKGROUND: default -> ignore".format(LAUNCHERX) in tvnight.backup_diff(
        tmp_path / "a", tmp_path / "b")


# ----- games (docs/retro.md: Juegos on the TV) ------------------------------------------------------------

def test_free_games_are_pinned_and_licensed():
    """Every free game copied to the TV says its licence and author and is pinned by size and SHA-256,
    from its author's or rights holder's own page: never a commercial game, never a ROM site."""
    from kodyfin import games as juegos
    for entry in tvnight.FREE_GAMES + tvnight.FREE_ARCHIVES:
        assert entry["licence"] and entry["author"] and entry["title"]
        assert re.fullmatch(r"[0-9a-f]{64}", entry["sha256"]) and entry["size"] > 0
        assert re.match(r"https://(github\.com/[^/]+/[^/]+/releases/download/|www\.mamedev\.org/roms/|"
                        r"downloads\.scummvm\.org/frs/extras/)", entry["url"]), entry["url"]
        assert entry["group"] is None or entry["group"] in tvnight.CORE_GROUPS
    for game in tvnight.FREE_GAMES:
        assert juegos.BY_KEY[game["system"]].status == juegos.PLAYS
    for archive in tvnight.FREE_ARCHIVES:
        assert juegos.folder_system(archive["folder"].split("/")[0]).status == juegos.PLAYS
    assert tvnight.GAME_VERDICT in {tvnight.game_path(game)[len(tvnight.GAMES_FOLDER) + 1:] for game in tvnight.FREE_GAMES}
    assert set(tvnight.ALL_CORES) == set(juegos.CORES) and len(tvnight.ALL_CORES) == 38
    for _, core, path, _ in tvnight.GAME_CHECKS:
        assert core in tvnight.ALL_CORES
        assert path is None or juegos.folder_system(path.split("/")[0])


def test_game_lines_tell_a_loaded_game_from_a_failed_one():
    loaded = ("2026-12-01 17:05:01.123 T:123 debug <general>: GameClient: Loading /sdcard/Juegos/NES/nova.nes\n"
              "2026-12-01 17:05:01.200 T:123 info <general>: some other line\n")
    lines, ok, failures = tvnight.game_lines(loaded)
    assert ok and not failures and len(lines) == 1
    failed = "2026-12-01 17:05:01 T:1 error <general>: ADDON: Could not locate game.libretro.nestopia.so\n"
    lines, ok, failures = tvnight.game_lines(failed)
    assert not ok and failures


def test_an_archive_unpacks_into_its_folder_with_its_readmes(tmp_path):
    archive = {"folder": "ScummVM/Drascula", "strip": "drascula-int-1.1/", "members": ("PACKET.004", "readme.txt"),
               "rename": {"readme.txt": "readme-int.txt"}, "scummvm": "drascula"}
    local = tmp_path / "pack.zip"
    with zipfile.ZipFile(local, "w") as packed:
        for name in ("drascula-int-1.1/PACKET.002", "drascula-int-1.1/PACKET.004", "drascula-int-1.1/readme.txt",
                     "__MACOSX/drascula-int-1.1/._PACKET.004"):
            packed.writestr(name, b"x")
    staged = tvnight.unpack(archive, local, tmp_path / "staging")
    assert staged == tmp_path / "staging" / "ScummVM" / "Drascula"
    assert sorted(path.name for path in staged.iterdir()) == ["PACKET.004", "drascula.scummvm", "readme-int.txt"]
    assert (staged / "drascula.scummvm").read_text(encoding="utf-8") == "drascula"


class FakeGamesKodi(object):
    """Kodi for the games step: one core already in, the others installed by install_addon."""
    installed = None
    notified = []

    def __init__(self, session):
        self.session = session
        self.settings = {"gamesgeneral.enableautosave": True, "gamesgeneral.enablerewind": True,
                         "input.enablejoystick": True}
        FakeGamesKodi.installed = FakeGamesKodi.installed or {"game.libretro.nestopia": "2.0.0.70"}
        self.undone = []

    def versions(self):
        return dict(FakeGamesKodi.installed)

    def setting(self, key):
        return self.settings[key]

    def set_setting(self, key, value):
        journal = (self.session.path / "journal.jsonl").read_text(encoding="utf-8")
        assert '"key": "{}"'.format(key) in journal  # its undo written first
        self.settings[key] = value
        return True

    def install_addon(self, addon_id):
        journal = (self.session.path / "journal.jsonl").read_text(encoding="utf-8")
        assert '"addon": "{}", "value": false'.format(addon_id) in journal
        FakeGamesKodi.installed[addon_id] = "1.0"
        return True

    def notify(self, message):
        FakeGamesKodi.notified.append(message)
        return True

    def undo(self, action):
        self.undone.append(action)
        return True, "ok"

    def clean_restart(self):
        return True


class GamesTV(FakeTV):
    """The TV for the games step: the files of Juegos and of the old staging folder; mkdir, mv, rm and find
    taken and noted (the journal must hold each one's undo first)."""

    def __init__(self, files, session_root):
        super().__init__()
        self.files, self.session_root = files, session_root
        self.canned = {"appops get org.xbmc.kodi MANAGE_EXTERNAL_STORAGE": "MANAGE_EXTERNAL_STORAGE: allow\n",
                       "find {} {} -maxdepth 4 -type f 2>/dev/null || true".format(
                           tvnight.GAMES_FOLDER, tvnight.OLD_GAMES_FOLDER): lambda tv: "".join(
                               path + "\n" for path in sorted(tv.files))}
        self.writes_seen = []

    def shell(self, command):
        if re.match(r"(mkdir -p |rm -(rf|f) |find /sdcard/Juegos -type f )", command):
            if "&& mv " in command:
                old, new = shlex.split(command.split("&& mv ", 1)[1])
                journal = "".join(path.read_text(encoding="utf-8") for path in self.session_root.rglob("journal.jsonl"))
                assert json.dumps(old)[1:-1] in journal  # its way back written first
                self.files.discard(old)
                self.files.add(new)
            self.writes_seen.append(command)
            return ""
        return super().shell(command)


OLD_TV_FILES = {"/sdcard/kodyfin-dev/games/nes/nova.nes", "/sdcard/kodyfin-dev/games/nes/240pee.nes",
                "/sdcard/kodyfin-dev/games/gb/ucity.gbc", "/sdcard/kodyfin-dev/games/gb/libbet.gb",
                "/sdcard/kodyfin-dev/games/gba/240pee_mb.gba", "/sdcard/kodyfin-dev/games/titles.json"}


def test_games_plan_apply_and_restore(root, monkeypatch, tmp_path):
    """The free games of the old staging folder move into Juegos' systems' folders, the arcade group's are
    copied there, the missing cores installed; restore takes it all back, newest first."""
    tv = GamesTV(set(OLD_TV_FILES), root)
    local = tmp_path / "game.bin"
    local.write_bytes(b"free")

    def fetched(ctx, groups=()):
        cache = ctx.session.folder("games-cache")
        (cache / "titles.json").write_text("{}", encoding="utf-8")
        return [(game, local) for game in tvnight.FREE_GAMES if not game["group"] or game["group"] in groups], []
    monkeypatch.setattr(tvnight, "fetch_free_games", fetched)
    FakeGamesKodi.installed, FakeGamesKodi.notified = None, []
    code, text = run(["games", "plan"], tv=tv, kodi=FakeGamesKodi)
    assert code == 0 and "faltan" in text and "allow" in text and "de 38" in text
    assert not [call for call in tv.calls if call[0] == "push"] and not tv.writes_seen
    code, text = run(["games", "apply", "--with", "arcade"], tv=tv, kodi=FakeGamesKodi)
    assert code == 0 and "(prueba) mv /sdcard/kodyfin-dev/games/gb/ucity.gbc /sdcard/Juegos/Game Boy Color/ucity.gbc" \
        in text and "(prueba) adb push gridlee.zip /sdcard/Juegos/Arcade/gridlee.zip" in text
    assert not [call for call in tv.calls if call[0] == "push"] and not tv.writes_seen
    code, text = run(["games", "apply", "--yes", "--with", "arcade"], tv=tv, kodi=FakeGamesKodi)
    assert code == 0, text
    assert {"/sdcard/Juegos/NES/nova.nes", "/sdcard/Juegos/Game Boy Color/ucity.gbc", "/sdcard/Juegos/Game Boy/libbet.gb",
            "/sdcard/Juegos/Game Boy Advance/240pee_mb.gba"} <= tv.files
    pushes = sorted(call[2] for call in tv.calls if call[0] == "push")
    assert pushes == ["/sdcard/Juegos/.kodyfin/titles.json", "/sdcard/Juegos/Arcade/gridlee.zip",
                      "/sdcard/Juegos/Arcade/robby.zip"]
    assert set(FakeGamesKodi.installed) == set(tvnight.GAME_CORES + tvnight.CORE_GROUPS["arcade"])
    assert FakeGamesKodi.notified == ["games.scan"]
    session = only_session(root)
    assert (session / "restore-games.sh").exists()
    code, text = run(["games", "restore", "--yes"], tv=tv, kodi=FakeGamesKodi)
    assert code == 0, text
    undone = [call[1] for call in tv.calls if call[0] == "shell"]
    assert "rm -rf /sdcard/Juegos/Arcade/gridlee.zip /sdcard/Juegos/Arcade/robby.zip" in undone
    assert "rm -f /sdcard/Juegos/.kodyfin/titles.json" in undone
    assert "mkdir -p /sdcard/kodyfin-dev/games/gb && mv '/sdcard/Juegos/Game Boy Color/ucity.gbc' " \
        "/sdcard/kodyfin-dev/games/gb/ucity.gbc" in undone


def test_games_add_sends_the_households_games_to_juegos(root, tmp_path):
    """games add: what Juegos may sort goes to its top level (or to the system's folder its folder here
    names), the rest stays on the computer; restore finds the copies by name and size wherever they went."""
    folder = tmp_path / "mis juegos"
    for relative in ("Plumber Quest (Europe).sfc", "PS1/Space Game (USA).cue", "PS1/Space Game (USA).bin",
                     "readme.txt", "boxart/cover.jpg"):
        path = folder / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(b"data")
    tv = GamesTV(set(), root)
    FakeGamesKodi.installed, FakeGamesKodi.notified = None, []
    code, text = run(["games", "add", str(folder)], tv=tv, kodi=FakeGamesKodi)
    assert code == 0 and "3 juegos" in text and "2 archivos se quedan" in text
    assert "(prueba) adb push" in text and not [call for call in tv.calls if call[0] == "push"]
    code, text = run(["games", "add", str(folder), "--yes"], tv=tv, kodi=FakeGamesKodi)
    assert code == 0, text
    assert sorted(call[2] for call in tv.calls if call[0] == "push") == [
        "/sdcard/Juegos/PlayStation/Space Game (USA).bin", "/sdcard/Juegos/PlayStation/Space Game (USA).cue",
        "/sdcard/Juegos/Plumber Quest (Europe).sfc"]
    assert FakeGamesKodi.notified == ["games.scan"]
    code, text = run(["games", "restore", "--yes"], tv=tv, kodi=FakeGamesKodi)
    assert code == 0, text
    finds = [call[1] for call in tv.calls if call[0] == "shell" and call[1].startswith("find /sdcard/Juegos -type f")]
    assert len(finds) == 1 and "-name 'Plumber Quest (Europe).sfc' -size 4c" in finds[0] and finds[0].endswith("-delete")


class FakeClock(object):
    """time for tvnight: sleep only moves the clock on."""

    def __init__(self):
        self.now = 1796140000.0

    def time(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds

    def __getattr__(self, name):
        return getattr(time, name)


class N64Kodi(object):
    """Kodi for games n64: Mupen64Plus-Next's options through the bridge; Juegos' start (RunPlugin) plays the
    ROM on the CPU core Kodyfin's rule picks (the interpreter for these homebrew ROMs), or on the core's own
    with options=keep; the TV's Kodi goes down on a ROM N64TV.crash_on names, on the recompiler."""
    tv = None
    options = None
    log = []

    def __init__(self, session):
        self.session = session
        kodi = self

        class Dev(object):
            TARGET = types.SimpleNamespace(start=lambda: None)

            @staticmethod
            def bridge(command, *args):
                N64Kodi.log.append((command,) + args)
                if command == "getsetting":
                    return "value " + json.dumps(N64Kodi.options[args[1]])
                if command == "setting":
                    journal = (kodi.session.path / "journal.jsonl").read_text(encoding="utf-8")
                    assert '"addon": "game.libretro.mupen64plus-nx"' in journal  # the way back written first
                    N64Kodi.options[args[1]] = args[2]
                    return "set"
                if command == "async":
                    assert "PlayMedia(" not in args[0]  # it names no core: Kodi may ask which emulator
                    if "RunPlugin(" in args[0]:
                        assert "from=start" in args[0]  # afresh, past the saves the last case left
                        mode = N64Kodi.options["mupen64plus-cpucore"] if "options=keep" in args[0] else "cached_interpreter"
                        N64Kodi.tv.start_game(mode, args[0])
                return "ok"

            @staticmethod
            def bridge_value(result):
                return json.loads(result.split("value ", 1)[1])

            @staticmethod
            def rpc(method, params=None):
                if method == "Player.Stop":
                    N64Kodi.tv.playing = False
                return [{"playerid": 1, "type": "game"}] if method == "Player.GetActivePlayers" else "OK"

            @staticmethod
            def wait_for_rpc(seconds=60):
                return None
        self.dev = Dev

    def quietly(self, function, *args):
        return True, function(*args), ""

    def versions(self):
        return {"game.libretro.mupen64plus-nx": "3.0.0.70", "game.libretro.nestopia": "2.0.0.70"}

    def setting(self, key):
        return {"gamesgeneral.enableautosave": True, "gamesgeneral.enablerewind": False,
                "input.enablejoystick": True}[key]

    def booleans(self, names):
        return [N64Kodi.tv.playing if name == "Player.HasGame" else False for name in names]

    def push(self, addon_ids):
        return True, None, ""

    def undo(self, action):
        N64Kodi.options[action["key"]] = action["value"]
        return True, "ok"

    def clean_restart(self):
        return True


class N64TV(GamesTV):
    """The TV for games n64: Kodi's pid, its log, a capture; a start on the recompiler of a ROM whose path holds
    crash_on takes Kodi down (a new pid), as new_dynarec's exit did, and the service, starting again, keeps
    that ROM in games-unsafe.json."""

    def __init__(self, files, session_root, crash_on):
        super().__init__(files, session_root)
        self.pid, self.playing, self.crash_on, self.log_lines, self.unsafe = 4242, False, crash_on, [], {}

    def start_game(self, mode, command):
        if mode == "dynamic_recompiler" and self.crash_on in command:
            self.pid, self.playing = 5353, False  # Android started Kodi again
            self.unsafe["/sdcard/Juegos/Nintendo 64/" + self.crash_on] = self.crash_on
            return
        self.playing = True
        self.log_lines.append("2026-12-01 20:50:01.100 T:1 info <general>: kodyfin games: playing x with core")
        self.log_lines.append("2026-12-01 20:50:01.500 T:1 info <general>: mupen64plus: Starting R4300 emulator: {}".format(
            "Cached Interpreter" if mode == "cached_interpreter" else "Dynamic Recompiler"))
        self.log_lines.append("2026-12-01 20:50:04.300 T:2 info <game.libretro.mupen64plus-nx>: First hardware frame "
                              "from the core: 640x480")

    def __call__(self, argv, timeout):
        if argv[3:6] == ["exec-out", "screencap", "-p"]:
            return 0, b"\x89PNG fake", b""
        return super().__call__(argv, timeout)

    def shell(self, command):
        if command == "pidof org.xbmc.kodi || true":
            return "{}\n".format(self.pid)
        if command.startswith("wc -l < "):
            return "{}\n".format(len(self.log_lines))
        if command.startswith("tail -n +"):
            start = int(command.split()[2][1:]) - 1
            return "\n".join(self.log_lines[start:]) + "\n"
        if command.startswith("tail -n 60 ") and command.endswith("kodi.old.log"):
            return "info <general>: mupen64plus: Unknown CIC type (000000861B1D6BA5)! using CIC 6102\n" \
                   "error <general>: mupen64plus: oops, branch at end of block with no delay slot\n"
        if command.startswith("logcat -b crash"):
            return "F libc: FORTIFY: pthread_mutex_lock called on a destroyed mutex\n"
        if command.startswith("cat ") and "games-unsafe.json" in command:
            return json.dumps(self.unsafe)
        return super().shell(command)


def test_games_n64_starts_every_case_through_juegos_and_survives_kodi_going_down(root, monkeypatch):
    """games n64: shown without --yes; with it, each case started through Juegos (the core named, afresh), the
    tried options set first and kept, the seconds to the first frame told; with --crash the jam on the
    recompiler, which takes Kodi down, and the service's memory of it read back; the options put back."""
    files = {"/sdcard/Juegos/Nintendo 64/gamejam2024.z64", "/sdcard/Juegos/Nintendo 64/n64_controller_test.z64"}
    tv = N64TV(files, root, crash_on="gamejam2024.z64")
    N64Kodi.tv, N64Kodi.log = tv, []
    N64Kodi.options = {"mupen64plus-cpucore": "dynamic_recompiler", "mupen64plus-rsp-plugin": "hle",
                       "mupen64plus-rdp-plugin": "gliden64"}
    monkeypatch.setattr(tvnight, "time", FakeClock())
    code, text = run(["games", "n64"], tv=tv, kodi=N64Kodi)
    assert code == 0 and "(prueba) jam con intérprete y RSP cxd4 (LLE): desde Juegos, 60 s; antes " \
        "mupen64plus-cpucore=cached_interpreter, mupen64plus-rsp-plugin=cxd4" in text
    assert "(prueba) jam con el recompilador a la fuerza" not in text  # only with --crash
    assert not N64Kodi.log
    code, text = run(["games", "n64", "--yes"], tv=tv, kodi=N64Kodi)
    assert code == 0, text
    assert "1. jam con la regla de Kodyfin (intérprete, RSP HLE)" in text
    assert "CPU: Cached Interpreter; primera imagen a los 3.2 s" in text and "CERRÓ" not in text
    code, text = run(["games", "n64", "--yes", "--crash"], tv=tv, kodi=N64Kodi)
    assert code == 1, text  # the jam on the recompiler took Kodi down
    assert "CERRÓ KODI (Kodi ha vuelto a arrancar; Kodyfin lo recuerda: la próxima vez, intérprete)" in text
    assert N64Kodi.options == {"mupen64plus-cpucore": "dynamic_recompiler", "mupen64plus-rsp-plugin": "hle",
                               "mupen64plus-rdp-plugin": "gliden64"}  # as they were
    session = only_session(root)
    saved = (session / "games-n64.log").read_text(encoding="utf-8")
    assert "oops, branch at end of block" in saved and "destroyed mutex" in saved and "games-unsafe.json" in saved
    assert (session / "games-n64-1.png").exists()
    N64Kodi.options["mupen64plus-cpucore"] = "pure_interpreter"
    code, text = run(["games", "restore", "--yes"], tv=tv, kodi=N64Kodi)
    assert code == 0 and N64Kodi.options["mupen64plus-cpucore"] == "dynamic_recompiler"
