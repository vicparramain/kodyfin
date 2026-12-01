"""tools/motion_probe.py's analysis on frames drawn here: a cut, a fade, a shift and a flash.

The probe itself grabs the PC Kodi's window (Windows only); its analysis needs numpy, which CI
does not install, so this runs on the dev computer and is skipped elsewhere."""

import os
import sys

import pytest

np = pytest.importorskip("numpy")
sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "tools"))
probe = pytest.importorskip("motion_probe")

HEIGHT, WIDTH = 225, 400  # a quarter of the PC Kodi's 1600x900, as the probe keeps frames
FRAME = 1 / 30.0


def frames_with_motion():
    """Thirty frames a second: a block cut in, a block faded in over six frames (200 ms), a textured
    block moved 40 px in one frame, and the faded block gone for four frames and back."""
    ground = np.full((HEIGHT, WIDTH, 3), 12, np.uint8)
    ground[:, ::20] = 40  # some texture, as a page has
    frames = []

    def hold(frame, count):
        frames.extend([frame.copy()] * count)

    hold(ground, 10)
    cut = ground.copy()
    cut[20:80, 20:120] = 230
    hold(cut, 10)  # frame 10: the cut
    for step in range(1, 7):
        faded = cut.copy()
        faded[20:80, 200:300] = 12 + (230 - 12) * step / 6
        frames.append(faded)
    hold(faded, 10)
    texture = (np.random.RandomState(1).rand(60, 120, 3) * 200 + 30).astype(np.uint8)
    before = faded.copy()
    before[120:180, 20:140] = texture
    hold(before, 10)  # frame 36: the textured block appears
    moved = faded.copy()
    moved[120:180, 60:180] = texture
    hold(moved, 10)  # frame 46: moved 40 px right in one frame
    gone = moved.copy()
    gone[20:80, 200:300] = 12
    hold(gone, 4)  # frame 56: the faded block flashes out...
    hold(moved, 12)  # ...and is back at frame 60
    return np.stack(frames)


@pytest.fixture(scope="module")
def findings():
    frames = frames_with_motion()
    run = probe.Run("test", frames, [index * FRAME for index in range(len(frames))], [], [(0.0, "start")], [],
                    (1600, 900))
    run.analyse()
    return run.findings


def of_kind(findings, kind):
    return [found for found in findings if found["kind"] == kind]


def test_a_block_that_appears_in_one_frame_is_a_cut(findings):
    assert 10 in [found["frame"] for found in of_kind(findings, "cut")]


def test_a_fade_over_200_ms_is_no_finding(findings):
    assert not [found for found in findings if 20 <= found["frame"] <= 30]


def test_a_block_moved_in_one_frame_is_a_shift_with_its_distance(findings):
    shifts = of_kind(findings, "shift")
    assert [found["frame"] for found in shifts] == [46]
    assert "+192,+0" in shifts[0]["detail"]  # 40 kept pixels: 160 of the window's, 192 of the TV's


def test_a_block_gone_for_four_frames_is_a_flash(findings):
    flashes = [found for found in of_kind(findings, "flash") if found["frame"] == 56]
    assert flashes and "went dark" in flashes[0]["detail"]


def test_focus_lost_and_back_and_forth():
    frames = frames_with_motion()[:20]
    focus = [(0.0, "10025", "50", "a", False), (0.2, "10025", "", "", True), (0.4, "10025", "50", "a", False),
             (0.5, "10025", "8000", "b", False), (0.6, "10025", "50", "a", False)]
    run = probe.Run("test", frames, [index * FRAME for index in range(len(frames))], focus, [(0.0, "start")], [],
                    (1600, 900))
    run.analyse()
    details = [found["detail"] for found in of_kind(run.findings, "focus")]
    assert any("no control focused for 200 ms" in detail and "busy dialog" in detail for detail in details)
    assert any("50 -> 8000 -> 50" in detail for detail in details)


def test_a_frame_that_comes_late_is_kodi_drawing_nothing():
    # PrintWindow waits for Kodi's window: a gap between frames is its drawing thread held up (a page's
    # listing, CGUIDialogBusy::WaitOnEvent), the machine's own jitter is not
    frames = frames_with_motion()[:20]
    times = [index * FRAME for index in range(10)] + [9 * FRAME + 0.15 + index * FRAME for index in range(1, 11)]
    times[3] += 0.02  # jitter
    run = probe.Run("test", frames, times, [], [(0.0, "start")], [], (1600, 900))
    run.analyse()
    stalls = of_kind(run.findings, "stall")
    assert len(stalls) == 1 and "no frame for 183 ms" in stalls[0]["detail"]


def eased(travel, curve):
    """Offsets frame by frame (30 a second) of a 240 ms move of travel kept pixels: Kodi's cubic
    tweens, and Kodi's playback of an ease-out (the same tween on the time reversed)."""
    offsets = []
    for k in range(1, 10):
        t = min(1.0, k * FRAME / 0.24)
        done = {"out": 1 - (1 - t) ** 3, "played back": t ** 3,
                "inout": 4 * t ** 3 if t < 0.5 else 1 - 4 * (1 - t) ** 3}[curve]
        offsets.append(int(round(travel * done)))
    return offsets


def glide_run(moves, travel=90):
    """A textured page taller than the screen, scrolled by each move in turn (down: the content rises,
    up: it comes back), with still frames between, and a press just before each move."""
    texture = (np.random.RandomState(2).rand(HEIGHT + travel + 4, WIDTH) * 200 + 30).astype(np.uint8)
    offsets, presses = [0] * 10, []
    for label, direction, curve in moves:
        presses.append(((len(offsets) - 0.5) * FRAME, label))
        start = offsets[-1]
        offsets.extend(start + direction * step for step in eased(travel, curve))
        offsets.extend([offsets[-1]] * 12)
    frames = np.stack([np.repeat(texture[offset:offset + HEIGHT, :, None], 3, axis=2) for offset in offsets])
    run = probe.Run("glide", frames, [index * FRAME for index in range(len(frames))], [], [(0.0, "start")], [],
                    (1600, 900), presses)
    run.analyse()
    return run


def test_a_slide_that_eases_out_and_its_playback_that_stops_dead():
    # Kodi plays a reversible Conditional slide back with the same tween on the time reversed: an
    # ease-out down comes back up easing in, fastest in its last frames (the user's "salto abrupto")
    run = glide_run([("down#1", 1, "out"), ("up#1", -1, "played back")])
    down, up = run.glides
    assert down["curve"] == "eases out"
    assert up["curve"] == "eases in: stops dead"
    assert down["travel"] == pytest.approx(-432, abs=10) and up["travel"] == pytest.approx(432, abs=10)
    assert run.mirrors()[0].startswith("differs")


def test_a_slide_back_that_eases_out_too_mirrors_the_one_there():
    run = glide_run([("down#1", 1, "out"), ("up#1", -1, "out")])
    assert [glide["curve"] for glide in run.glides] == ["eases out", "eases out"]
    assert run.mirrors()[0].startswith("mirrors")


def test_an_inout_slide_is_its_own_mirror():
    run = glide_run([("down#1", 1, "inout"), ("up#1", -1, "inout")])
    assert [glide["curve"] for glide in run.glides] == ["even (in and out)", "even (in and out)"]
