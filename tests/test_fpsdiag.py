"""tools/fpsdiag.py's pure parts, never the TV: the variants (each differs from main only where
intended), /proc's threads and their CPU, naming threads from Kodi's log, the frame maths, and
kodyfin.diag, the service's switches."""

import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "tools"))
import fpsdiag  # noqa: E402
import tvprobe  # noqa: E402

from kodyfin import diag  # noqa: E402

SKIN_DIR = Path(fpsdiag.REPO) / "addons" / fpsdiag.SKIN


# ----- the variants -----------------------------------------------------------------------------------

def changed_lines(before, after):
    """The lines only one side has, as sets (order and line endings aside)."""
    old, new = set(before.splitlines()), set(after.splitlines())
    return old - new, new - old


@pytest.mark.parametrize("letter", list(fpsdiag.CANONICAL))
def test_each_variant_changes_only_its_own_files_and_stays_xml(letter):
    variant = fpsdiag.VARIANTS[letter]
    texts = fpsdiag.variant_texts(variant, SKIN_DIR)
    assert sorted(texts) == variant.files()
    for path, text in texts.items():
        ET.fromstring(text.encode("utf-8"))
        assert text != fpsdiag.read_text(SKIN_DIR / path)
        assert "\x08" not in text and "\x00" not in text


def test_a_and_e_change_no_skin_file_e_holds_the_service():
    assert fpsdiag.variant_texts(fpsdiag.VARIANTS["A"], SKIN_DIR) == {}
    assert fpsdiag.variant_texts(fpsdiag.VARIANTS["E"], SKIN_DIR) == {}
    assert diag.parse(fpsdiag.VARIANTS["E"].quiet) == frozenset(diag.PARTS)
    assert diag.parse(fpsdiag.VARIANTS["A"].quiet) == frozenset()
    assert diag.parse(fpsdiag.VARIANTS["D"].quiet) == frozenset({"weather"})


def timer_block(text, name):
    return re.search(r"<timer>\s*<name>{}</name>.*?</timer>".format(name), text, re.S).group(0)


def test_b_turns_off_the_preload_timers_only():
    before = fpsdiag.read_text(SKIN_DIR / "1080i/Timers.xml")
    after = fpsdiag.variant_texts(fpsdiag.VARIANTS["B"], SKIN_DIR)["1080i/Timers.xml"]
    for name in ("iniciopreload", "inicionear"):
        assert re.search(r"<start\b[^>]*>false</start>", timer_block(after, name))
        assert not re.search(r"<start\b[^>]*>false</start>", timer_block(before, name))
    for name in ("carousel", "carouselswap", "herosync", "inicioskin", "notice", "osdhide"):
        assert timer_block(after, name) == timer_block(before, name)
    gone, added = changed_lines(before, after)
    assert len(gone) == len(added) == 2 and all("<start" in line for line in added)


def test_f_turns_off_the_carousel_timer_alone():
    before = fpsdiag.read_text(SKIN_DIR / "1080i/Timers.xml")
    after = fpsdiag.variant_texts(fpsdiag.VARIANTS["F"], SKIN_DIR)["1080i/Timers.xml"]
    assert re.search(r"<start\b[^>]*>false</start>", timer_block(after, "carousel"))
    assert timer_block(after, "carouselswap") == timer_block(before, "carouselswap")
    gone, added = changed_lines(before, after)
    assert len(gone) == len(added) == 1


def test_c_takes_the_apps_rows_content_away_and_nothing_else():
    before = fpsdiag.read_text(SKIN_DIR / "1080i/Rows.xml")
    after = fpsdiag.variant_texts(fpsdiag.VARIANTS["C"], SKIN_DIR)["1080i/Rows.xml"]
    assert "?row=apps" in before and "?row=apps" not in after
    gone, added = changed_lines(before, after)
    assert len(gone) == len(added) == 1
    assert '<control type="fixedlist" id="5020">' in after


def test_d_hides_the_weather_beside_the_clock():
    texts = fpsdiag.variant_texts(fpsdiag.VARIANTS["D"], SKIN_DIR)
    for path in ("1080i/WeatherIncludes.xml",):
        gone, added = changed_lines(fpsdiag.read_text(SKIN_DIR / path), texts[path])
        assert len(gone) == len(added) == 1 and "<visible>false</visible>" in added.pop()


def include(text, name):
    return re.search(r'(?ms)^  <include name="{}">.*?^  </include>'.format(name), text).group(0)


def test_g_drops_the_extras_added_since_midday_inside_their_includes():
    texts = fpsdiag.variant_texts(fpsdiag.VARIANTS["G"], SKIN_DIR)
    before = fpsdiag.read_text(SKIN_DIR / "1080i/Includes.xml")
    after = texts["1080i/Includes.xml"]
    assert "<include>SourceMark</include>" in include(before, "PosterBody")
    assert "<include>SourceMark</include>" not in include(after, "PosterBody")
    assert after.count("<include>SourceMark</include>") == before.count("<include>SourceMark</include>") - 1
    assert "rankfill" in include(before, "Top10Layouts") and "rankfill" not in include(after, "Top10Layouts")
    card = include(after, "CardBody")
    assert card.count('include content="CardPicture"') == 1 and "CardBar" not in card
    assert card.count('<param name="scrimmed" value="true"/>') == 1 and card.count('type="progress"') == 1
    for name in ("PosterLayouts", "GenreBody", "WatchedMark", "SourceMark", "CardBar", "EpisodeBody"):
        assert include(after, name) == include(before, name)
    assert "dot-right.png" not in include(texts["1080i/CarouselIncludes.xml"], "CarouselDots")
    assert "CarouselDot" in include(texts["1080i/CarouselIncludes.xml"], "CarouselDots")
    assert 'include content="WhereLine"' not in texts["1080i/Home.xml"]
    assert 'include content="UpcomingLine"' in texts["1080i/Home.xml"]


def test_a_patch_that_no_longer_finds_its_anchor_refuses():
    with pytest.raises(fpsdiag.PatchError):
        fpsdiag.timers_off("nosuchtimer")("<timers></timers>")
    with pytest.raises(fpsdiag.PatchError):
        fpsdiag.apps_row_off("<window/>")


def test_patches_keep_crlf_and_lf_files_as_they_are():
    lf = "<timers>\n  <timer>\n    <name>carousel</name>\n    <start reset=\"true\">a + b</start>\n  </timer>\n</timers>\n"
    crlf = lf.replace("\n", "\r\n")
    assert fpsdiag.timers_off("carousel")(lf) == lf.replace("a + b", "false")
    assert fpsdiag.timers_off("carousel")(crlf) == crlf.replace("a + b", "false")


def test_rounds_alternate_and_a_and_e_share_a_skin():
    orders = fpsdiag.round_orders(fpsdiag.chosen_letters(None), 2)
    assert orders == [list("AEBCFG"), list("GFCBEA")]
    assert fpsdiag.chosen_letters("bf") == "ABF"
    assert fpsdiag.chosen_letters("D") == "AD"
    assert fpsdiag.skin_of("A") == fpsdiag.skin_of("E")
    assert fpsdiag.skin_of("B") == fpsdiag.skin_of("F")  # both Timers.xml: a reload all the same, other text
    assert fpsdiag.estimate(orders) < 30 * 60


def test_skin_state_sends_only_what_differs_and_puts_the_base_back(tmp_path):
    base, variant_dir = tmp_path / "base", tmp_path / "B"
    for folder, text in ((base, "base"), (variant_dir, "variant")):
        (folder / fpsdiag.SKIN / "1080i").mkdir(parents=True)
        (folder / fpsdiag.SKIN / "1080i" / "Timers.xml").write_text(text, encoding="utf-8")
    state = fpsdiag.SkinState(base)
    b = fpsdiag.VARIANTS["B"]
    files = state.files_for(variant_dir, b)
    assert list(files) == ["1080i/Timers.xml"]
    state.sent("1080i/Timers.xml", files["1080i/Timers.xml"])
    assert state.files_for(variant_dir, b) == {}
    back = state.files_for(tmp_path / "A", fpsdiag.VARIANTS["A"])
    assert back == {"1080i/Timers.xml": base / fpsdiag.SKIN / "1080i" / "Timers.xml"}
    state.sent("1080i/Timers.xml", back["1080i/Timers.xml"])
    assert state.current == {}


def test_inicio_lists_reads_the_rows_and_the_carousel():
    lists = fpsdiag.inicio_lists(fpsdiag.read_text(SKIN_DIR / "1080i" / "Rows.xml"))
    assert {5050, 5020, 5000, 5300, 6015} <= set(lists)


# ----- /proc --------------------------------------------------------------------------------------------

def stat(tid, comm, utime, stime, start=100):
    fields = ["S"] + ["0"] * 10 + [str(utime), str(stime)] + ["0"] * 6 + [str(start)] + ["0"] * 16 + ["2"]
    return "{} ({}) {}".format(tid, comm, " ".join(fields))


def snapshot(uptime, threads, pid=900, process=None):
    lines = ["U {:.2f}".format(uptime)]
    total = process if process is not None else sum(u + s for _, _, u, s, _ in threads)
    lines.append("P {} {}".format(pid, stat(pid, "org.xbmc.kodi", total, 0)))
    lines += ["T " + stat(tid, comm, u, s, start) for tid, comm, u, s, start in threads]
    return "\n".join(lines) + "\n"


def test_stat_lines_keep_names_with_spaces_and_parentheses():
    parsed = fpsdiag.parse_stat(stat(1234, "Thread-3 (run)", 50, 7))
    assert parsed["tid"] == 1234 and parsed["comm"] == "Thread-3 (run)" and parsed["ticks"] == 57
    assert parsed["cpu"] == 2
    assert fpsdiag.parse_stat("garbage") is None
    assert fpsdiag.parse_snapshot("NOPID\n") is None


def test_cpu_per_thread_new_threads_and_what_ended_meanwhile():
    before = fpsdiag.parse_snapshot(snapshot(100.0, [(900, "org.xbmc.kodi", 10, 0, 1), (931, "Thread-3", 1000, 0, 5),
                                                     (950, "kodyfin-index", 5, 0, 9), (960, "Thread-9", 40, 0, 20)]))
    after = fpsdiag.parse_snapshot(snapshot(110.0, [(900, "org.xbmc.kodi", 20, 0, 1), (931, "Thread-3", 1450, 50, 5),
                                                    (950, "kodyfin-index", 5, 0, 9), (970, "LanguageInvoker", 30, 0, 300)],
                                            process=1555 + 200))
    cpu = fpsdiag.cpu_between(before, after)
    assert cpu["seconds"] == 10.0
    first = cpu["threads"][0]
    assert first["tid"] == 931 and first["pct"] == 50.0 and not first["new"]
    new = next(entry for entry in cpu["threads"] if entry["tid"] == 970)
    assert new["new"] and new["pct"] == 3.0
    # The process took 1755 - 1055 = 700 ticks; the threads alive at the end 10 + 500 + 0 + 30 = 540
    assert cpu["process"] == 70.0 and cpu["transient"] == 16.0 and cpu["gone"] == 1
    assert fpsdiag.thread_pct(cpu, 931) == 50.0 and fpsdiag.thread_pct(cpu, 1) == 0.0
    restarted = fpsdiag.parse_snapshot(snapshot(120.0, [(990, "x", 1, 0, 1)], pid=901))
    assert fpsdiag.cpu_between(after, restarted) is None


# ----- naming threads -------------------------------------------------------------------------------

def line(tid, message, level="info"):
    return "2026-12-01 21:30:00.123 T:{:<5} {:>7} <general>: {}".format(tid, level, message)


def test_threads_are_named_by_the_skin_load_the_service_list_and_the_log():
    evidence = fpsdiag.Evidence()
    for name in ("Home.xml", "DialogBusy.xml", "Pointer.xml"):
        evidence.add_line(line(4100, "Loading skin file: {}, load type: KEEP_IN_MEMORY".format(name)))
    evidence.add_line(line(4300, "kodyfin-service: " + diag.THREADS +
                           diag.thread_line([("MainThread", 4300), ("kodyfin-index", 4301), ("Thread-3 (run)", 4302)])))
    evidence.add_line(line(4400, "JellyCon|websocket|connected", level="debug"))
    evidence.add_line(line(4500, "CPythonInvoker(7, /data/x/addons/plugin.video.jellycon/service.py): script started"))
    evidence.add_line(line(4600, "ActiveAE::... sink opened"))
    evidence.add_line("not a log line")
    assert evidence.main_tid() == 4100
    assert evidence.label(4100, "Thread-3")[0] == fpsdiag.ROLE_LABELS["main"]
    assert evidence.label(4302, "Thread-3 (run)") == ("service.kodyfin: Thread-3 (run)", "lista del servicio")
    assert evidence.label(4400, "Thread-2")[0] == "JellyCon"
    assert evidence.label(4500, "Thread-5")[0] == "Python: plugin.video.jellycon"
    assert evidence.label(4600, "Thread-8")[0].startswith("audio")
    assert evidence.label(900, "org.xbmc.kodi", pid=900)[0].startswith("Android: hilo principal Java")
    assert evidence.label(5000, "HeapTaskDaemon")[0].startswith("Android: recolector")
    assert evidence.label(5001, "binder:900_2")[0].startswith("Android: binder")
    assert evidence.label(5002, "kodyfin-weather") == ("Kodyfin: kodyfin-weather", "nombre (Python 3.14)")
    assert "sin identificar" in evidence.label(5003, "Thread-4")[0]


def test_two_skin_lines_do_not_name_the_main_loop():
    evidence = fpsdiag.Evidence()
    evidence.add_line(line(1, "Loading skin file: a.xml, load type: LOAD_EVERY_TIME"))
    evidence.add_line(line(1, "Loading skin file: b.xml, load type: LOAD_EVERY_TIME"))
    assert evidence.main_tid() is None


def test_kodi_log_lines_parse():
    assert fpsdiag.parse_kodi_line(line(8220, "Loading skin file: Pointer.xml")) == (8220, "info",
                                                                                     "Loading skin file: Pointer.xml")
    assert fpsdiag.line_role("kodyfin-devbridge: [1] ok") == "bridge"
    assert fpsdiag.line_role("kodyfin: top10 listed 12 at once") == "kodyfin"
    assert fpsdiag.line_role("nothing we know") is None


# ----- frames -------------------------------------------------------------------------------------------

def test_idle_frames_count_bursts_and_the_longest_gap():
    frames = [10.0, 10.016, 10.033, 10.05, 14.0, 14.016]
    summary = fpsdiag.idle_summary(frames, 9.0, 29.0)
    assert summary["frames"] == 6 and summary["bursts"] == 2 and summary["per_s"] == 0.3
    assert summary["longest_ms"] == 3950.0
    assert fpsdiag.idle_summary([], 0.0, 20.0) == {"frames": 0, "per_s": 0.0, "bursts": 0, "longest_ms": None}


def test_walk_gaps_per_key_and_the_median_interval():
    rec = tvprobe.Recording()
    rec.keys = [tvprobe.Key(1000.0, 100.0, "Input.Down", sent=True), tvprobe.Key(1001.3, 101.3, "Input.Up", sent=True)]
    # The first key: frames every 110 ms (about 9 fps) with one stall of 300 ms; the second: 16 ms frames
    first = [100.05 + 0.11 * k for k in range(5)] + [100.05 + 0.44 + 0.3]
    second = [101.35 + 0.016 * k for k in range(10)]
    rec.frames = sorted(first + second)
    summary = fpsdiag.walk_summary(rec)
    assert summary["keys"] == 2
    assert summary["over50"] == 5 and summary["longest_ms"] == 300.0
    assert summary["median_ms"] == 16.0 and summary["fps"] == 62.5
    assert [row["key"] for row in summary["per_key"]] == ["Input.Down", "Input.Up"]


def test_to_mono_uses_the_recordings_clock_sample():
    rec = tvprobe.Recording()
    assert fpsdiag.to_mono(rec, 5.0) is None
    rec.clock = [(0.0, 1000.0, 2.5)]
    assert fpsdiag.to_mono(rec, 1100.0) == 97.5


# ----- results ------------------------------------------------------------------------------------------

def row(letter, round_, gaps, idle_cpu, remote=0):
    walk = {"over50": gaps, "longest_ms": 120.0, "median_ms": 100.0, "cpu": 90.0, "main": 80.0,
            "threads": [{"tid": 1, "comm": "Thread-3", "pct": 80.0, "label": "main", "why": "log"}]}
    return {"variant": letter, "round": round_, "settled": True, "remote_keys": remote,
            "idle": {"per_s": 0.5, "cpu": idle_cpu, "main": 10.0, "threads": []}, "walk": walk, "warm": dict(walk)}


def test_summary_means_rounds_and_leaves_rows_with_the_remote_out():
    table = fpsdiag.summarise([row("A", 1, 60, 30.0), row("A", 2, 40, 26.0), row("B", 1, 4, 12.0),
                               row("B", 2, 90, 50.0, remote=1)])
    assert table["A"]["gaps"] == 50.0 and table["A"]["idle_cpu"] == 28.0 and table["A"]["rounds"] == 2
    assert table["B"]["gaps"] == 4.0 and table["B"]["rounds"] == 1
    lines = fpsdiag.summary_lines(table)
    assert len(lines) == 3 and "-46,0 huecos" in lines[2]
    assert fpsdiag.thread_lines([row("A", 1, 60, 30.0)])[0].startswith("  tid      1 «Thread-3»")
    assert "sin asentar" not in fpsdiag.one_line(row("A", 1, 60, 30.0))


def test_the_run_folder_stays_out_of_the_repo(tmp_path, monkeypatch):
    monkeypatch.setenv(fpsdiag.ROOT_ENV, str(tmp_path / "diag"))
    assert fpsdiag.diag_root() == tmp_path / "diag"
    with pytest.raises(SystemExit):
        fpsdiag.Session(Path(fpsdiag.REPO) / "build" / "diag-test", out=lambda text: None)


# ----- kodyfin.diag -------------------------------------------------------------------------------------

def test_diag_quiet_parses_names_all_and_off():
    assert diag.parse("") == frozenset() and diag.parse("off") == frozenset() and diag.parse(None) == frozenset()
    assert diag.parse("all") == frozenset(diag.PARTS)
    assert diag.parse("weather") == {"weather"}
    assert diag.parse(" Weather, apps ;nonsense") == {"weather", "apps"}
    assert diag.describe(diag.parse("weather,daily")) == "daily, weather"
    assert diag.describe(frozenset()) == "nothing"


def test_thread_lines_go_and_come_back():
    text = diag.thread_line([("kodyfin-index", 4301), ("MainThread", 4300), ("Thread-3 (run)", 4302), ("dead", None)])
    assert text == "MainThread=4300 | kodyfin-index=4301 | Thread-3 (run)=4302"
    assert diag.read_thread_line(text) == {4300: "MainThread", 4301: "kodyfin-index", 4302: "Thread-3 (run)"}
    assert diag.read_thread_line("") == {}


# ----- compare ------------------------------------------------------------------------------------------

def test_interval_stats_tell_the_door_state_from_smooth_frames():
    smooth = fpsdiag.interval_stats([16.7] * 40 + [33.3] * 5 + [683.0])
    assert smooth["median_ms"] == 16.7 and not smooth["stuck"] and smooth["n"] == 45
    assert smooth["over25"] == round(5 / 45, 3) and smooth["door"] == 0
    stuck = fpsdiag.interval_stats([100.0] * 30 + [116.7] * 10 + [16.7] * 5)
    assert stuck["stuck"] and stuck["door"] == 40 and stuck["p95_ms"] == 116.7
    assert fpsdiag.interval_stats([])["median_ms"] is None


def test_awake_window_changes_only_the_rows_own_visibility():
    rows = fpsdiag.read_text(SKIN_DIR / "1080i" / "Rows.xml")
    narrow = fpsdiag.awake_window(3)(rows)
    assert "Integer.IsGreaterOrEqual(Window(Home).Property(kodyfin.home.row),7)] | [Control.IsVisible" in narrow  # row 10
    assert "!Integer.IsGreater(Window(Home).Property(kodyfin.home.row),11) + Integer.IsGreaterOrEqual(" \
           "Window(Home).Property(kodyfin.home.row),5)] | String.IsEqual" in narrow  # its rest's moment kept
    gone, added = changed_lines(rows, narrow)
    assert gone and all("<visible" in line for line in gone | added)
    near = [line for line in rows.splitlines() if "<value condition=" in line and "kodyfin.home.row" in line]
    assert near and all(line in narrow.splitlines() for line in near)  # the timers' targets untouched
    assert fpsdiag.awake_window(2)(rows) == rows  # the generator's own window
    with pytest.raises(fpsdiag.PatchError):
        fpsdiag.awake_window(3)("<window/>")


def test_skin_plan_writes_files_in_place_or_the_whole_skin():
    installed = {"1080i/Rows.xml": "a", "1080i/Home.xml": "b", "media/x.png": "c"}
    assert fpsdiag.skin_plan(installed, dict(installed)) == ([], False)
    assert fpsdiag.skin_plan(installed, dict(installed, **{"1080i/Rows.xml": "z"})) == (["1080i/Rows.xml"], False)
    new_file = dict(installed, **{"media/new.png": "d"})
    assert fpsdiag.skin_plan(installed, new_file) == (["media/new.png"], True)
    gone = {path: md5 for path, md5 in installed.items() if path != "media/x.png"}
    assert fpsdiag.skin_plan(installed, gone)[1] is True
    many = {str(n): "x" for n in range(50)}
    assert fpsdiag.skin_plan({str(n): "y" for n in range(50)}, many)[1] is True


def walk_of(median, stuck=False, p95=None, over25=0.1):
    return {"median_ms": median, "p95_ms": p95 or median, "over25": over25, "stuck": stuck}


def test_compare_summary_counts_stuck_walks_per_skin():
    rows = [{"letter": "A", "name": "main", "walks": [{"walk": walk_of(100.0, True), "remote": 0},
                                                      {"walk": walk_of(33.3), "remote": 0}],
             "return": {"walk": walk_of(26.0, p95=57.0, over25=0.68), "remote": 0},
             "idle": {"cpu": 20.0, "main": 14.0, "per_s": 1.5}},
            {"letter": "B", "name": "rama", "walks": [{"walk": walk_of(16.7), "remote": 0},
                                                      {"walk": walk_of(100.0, True), "remote": 1}],
             "return": None, "idle": {"cpu": 9.0, "main": 5.0, "per_s": 1.5}}]
    lines = fpsdiag.compare_summary(rows)
    assert lines[0] == "A: main"
    assert "2 paseos, 1 atascados en 100 ms" in lines[1]
    assert "1 paseos, 0 atascados" in lines[5] and "ninguno" in lines[6]  # the walk with the remote left out
    assert "mediana 26,0 ms, p95 57 ms, 68 % de intervalos > 25 ms" in lines[2]


def test_compare_estimate_fits_an_evening_slot():
    assert fpsdiag.compare_estimate("ABBAAB", 3, 30.0) < 30 * 60


# ----- tools/framecost.py -------------------------------------------------------------------------------

def test_framecost_counts_fewer_rows_worked_with_rows_asleep():
    import framecost
    rows = framecost.skin_rows(SKIN_DIR)
    assert rows[0]["id"] == 5020 and len(rows) >= 30
    poster = next(row for row in rows if row["id"] == 5500)
    assert poster["item"] > 10 and poster["focused"] > poster["item"]
    near, worked = framecost.frame_cost(rows, 0)
    everything, all_rows = framecost.frame_cost([dict(row, visible=None) for row in rows], 0)
    assert worked <= 7 < all_rows and near < everything / 2
    assert framecost.awake("!Integer.IsGreater({0},3) + Integer.IsGreaterOrEqual({0},1)".format(framecost.ROW), 2)
    assert not framecost.awake("!Integer.IsGreater({0},3)".format(framecost.ROW), 4)
    assert framecost.awake(None, 9) and framecost.awake("$EXP[CarouselOn]", 0)


def test_framecost_works_out_a_groups_children_only_while_it_shows():
    import xml.etree.ElementTree as ET
    import framecost
    card = {"ListItem.Art(landscape)": "l.jpg", "ListItem.PercentPlayed": "40", "ListItem.Property(titlemode)": "text"}
    assert framecost.holds(None, card) and framecost.holds("String.IsEqual(ListItem.Property(titlemode),text)", card)
    assert framecost.holds("Integer.IsGreaterOrEqual(ListItem.PercentPlayed,4) + Integer.IsLess(ListItem.PercentPlayed,100)", card)
    assert not framecost.holds("String.IsEmpty(ListItem.Art(landscape)) | [!Integer.IsLess(ListItem.PercentPlayed,100)]", card)
    assert framecost.holds("!String.IsEqual(ListItem.Property(watched),true) + Skin.HasSetting(x) | true", card)
    assert framecost.holds("Control.HasFocus(5000)", card, True) and not framecost.holds("Control.HasFocus(5000)", card)
    layout = ET.fromstring(
        "<itemlayout><control type='group'><visible>Integer.IsLess(ListItem.PercentPlayed,4)</visible>"
        "<control type='image'/><control type='image'/></control>"
        "<control type='group'><visible>Integer.IsGreaterOrEqual(ListItem.PercentPlayed,4)</visible>"
        "<control type='image'><visible>String.IsEmpty(ListItem.Art(landscape))</visible></control>"
        "<control type='image'/></control><control type='label'/></itemlayout>")
    assert framecost.worked_and_drawn(list(layout), card) == (5, 2, 3)  # two groups, the shown one's two, the label
    rows = framecost.skin_rows(SKIN_DIR)
    cards = next(row for row in rows if row["id"] == 5000)
    assert cards["typical"][0] < cards["item"] and cards["typical"][1] < cards["typical"][0]
    worked, drawn, read = framecost.typical_cost(rows, 2)
    assert drawn < worked < framecost.frame_cost(rows, 2)[0] and read > 0
    assert framecost.terms("!String.IsEmpty(ListItem.Art(a)) + [String.IsEqual(x,1) | Skin.HasSetting(y)]") == 3


def test_framecost_counts_only_the_include_a_param_picks():
    import framecost
    assert framecost.condition_holds("true") and framecost.condition_holds("!false")
    assert not framecost.condition_holds("false") and not framecost.condition_holds("!true")
    includes = framecost.includes_of(SKIN_DIR / "1080i")
    for sharp, widths in (("true", ["240", "300"]), ("false", ["240"])):
        holder = ET.fromstring('<holder><include content="PosterBody"><param name="sharp" value="{}"/>'
                               '</include></holder>'.format(sharp))
        pictures = [control for control in framecost.expand(holder, includes)
                    if control.findtext("texture") == "$INFO[ListItem.Art(poster)]"]
        assert [picture.findtext("width") for picture in pictures] == widths


def test_the_screensaver_variant_hides_home_only_under_it():
    home = fpsdiag.read_text(SKIN_DIR / "1080i" / "Home.xml")
    hidden = fpsdiag.home_hidden_under_saver(home)
    ET.fromstring(hidden.encode("utf-8"))
    gone, added = changed_lines(home, hidden)
    assert len(gone) == len(added) == 1 and gone.pop().strip() == '<control type="group">'
    assert "fpsdiagsaver" in added.pop()
    timers = fpsdiag.saver_timer(fpsdiag.read_text(SKIN_DIR / "1080i" / "Timers.xml"))
    assert "<name>fpsdiagsaver</name>" in timers
    ET.fromstring(timers.encode("utf-8"))
