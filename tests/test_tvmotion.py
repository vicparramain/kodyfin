"""tools/tvmotion.py's pure parts: the steps for the TV, the refusals, the clock and the audit's order."""
import sys
from pathlib import Path

import pytest

np = pytest.importorskip("numpy")  # CI installs only pytest and pillow, as for motion_probe's tests
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "tools"))
motion_probe = pytest.importorskip("motion_probe")  # Windows only (PrintWindow)
import tvmotion  # noqa: E402


def test_a_still_step_waits_on_the_tv():
    steps = tvmotion.tv_steps("mark:down; key:down; still:900; key:up; still")
    assert steps == ["mark:down", "key:down", "wait:1400", "key:up", "wait:1100"]


def test_scenarios_that_write_or_play_are_refused():
    table = motion_probe.scenarios()
    assert tvmotion.refusal("movie-seen", table["movie-seen"], None)
    assert tvmotion.refusal("series-mylist", table["series-mylist"], None)
    assert "test_video" in tvmotion.refusal("player-osd", table["player-osd"], None)
    assert tvmotion.refusal("inicio-down", table["inicio-down"], None) is None


def test_key_intervals_count_the_tvs_own_frames_per_press():
    pts = [0.0, 0.0167, 0.0333, 0.0667, 0.0833, 1.0, 1.0167, 1.4167]  # one 33 ms gap after the first press
    rows = tvmotion.key_intervals(pts, 10.0, [(10.0, "down#1"), (11.0, "down#2")], 12.0)
    assert rows[0]["frames"] == 5 and rows[0]["over25"] == 1 and rows[0]["longest_ms"] == 33.4
    assert rows[1]["frames"] == 3 and rows[1]["longest_ms"] == 16.7  # 400 ms: the screen standing still


def test_the_clock_is_where_the_keys_are_answered():
    """Frames that change 50 ms after each key, the video started 0.4 s after the launch, and changes
    of their own before the first key (rows arriving): the clock lands within a frame."""
    count, launched, delay = 300, 100.0, 0.4
    times = [index / 30.0 for index in range(count)]
    frames = np.zeros((count, 64, 64, 3), dtype=np.uint8)
    presses = [(launched + delay + 2.0 + 1.3 * k, "down#{}".format(k + 1)) for k in range(5)]
    level = 0
    for index, moment in enumerate(times):
        if any(abs(moment - (pressed - launched - delay + 0.05)) < 0.017 for pressed, _ in presses) or \
                abs(moment - 1.5) < 0.017:
            level = (level + 120) % 240
        frames[index] = level
    offset, how = tvmotion.align(frames, times, launched, presses)
    assert abs(offset - (launched + delay)) <= 0.035, how


def test_the_audit_puts_a_blink_first(tmp_path):
    import json
    folder = tmp_path / "inicio-down"
    folder.mkdir()
    findings = [{"kind": "cut", "area": 4.0, "at": "down#1 +50 ms", "detail": ""},
                {"kind": "flash", "area": 3.0, "at": "down#2 +40 ms", "detail": "back after 150 ms"},
                {"kind": "shift", "area": 1.5, "at": "down#3 +40 ms", "detail": "moved +0,-100 px"}]
    (folder / "findings-tv.json").write_text(json.dumps(findings), encoding="utf-8")
    (folder / "intervals.json").write_text(json.dumps([{"press": "down#1", "longest_ms": 33.4, "over25": 2,
                                                        "frames": 30, "first_ms": 40, "moving": 29}]), encoding="utf-8")
    entries = tvmotion.audit(tmp_path, out=lambda line: None)
    assert [entry[3]["kind"] for entry in entries][:3] == ["flash", "cut", "shift"]
    assert (tmp_path / "audit.txt").exists()
