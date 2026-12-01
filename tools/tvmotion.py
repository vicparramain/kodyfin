"""Motion on the TV, frame by frame: tools/motion_probe.py's scenarios and detectors over the Streamer's
own screen recording (adb shell screenrecord), where the PC's Kodi hides what the TV's slower drawing and
later decoding show.

Usage: python tools/tvmotion.py list
       python tools/tvmotion.py run <scenario>... [--yes] [--movie ID] [--series ID] [--library ID]
                                    [--size 1920x1080] [--bitrate 24000000] [--keep-video]
       python tools/tvmotion.py cost [--yes] [--rounds 2]
       python tools/tvmotion.py audit [<session folder>]
       python tools/tvmotion.py selftest <a motion_probe run kept with --keep>   (the PC, no TV)

run: for each scenario, its setup over JSON-RPC (motion_probe's steps, the keys sent the same way:
Input.ButtonEvent with the KB keymap), then screenrecord starts on the TV, the steps run (a "still"
step waits its time and half a second more: the TV's screen cannot be watched live), the recording
stops (SIGINT, so the MP4 is closed), is pulled and deleted from the TV, and ffmpeg turns it into 30
frames a second at a quarter of 1920x1080, the timeline of motion_probe's detectors: cuts, shifts,
flashes, the focus lost (System.CurrentControlId, four times a second: fewer calls into the TV's Kodi
than the PC's ten) and the strips. The video's own frame times (screenrecord writes a frame only when
the screen changes) give each key's frame intervals. The video starts a moment after screenrecord
does: its clock is set by the first large change after the first key (a key's frame comes about 50
ms after it on the TV), else half a second after the launch. Scenarios that write to the server
(ratings, marks, hearts) are refused, and the player's only with tools/test_video.py's file in the
TV's profile (special://profile/kodyfin-test.mkv): never the server's files.
cost: the same walk as tools/fpsdiag.py (six Down, six Up, 1.3 s apart, from the carousel), its
frames read from SurfaceFlinger on Kodi's layer, with and without screenrecord running, in turns:
whether recording slows Kodi.
audit: every finding of a session's scenarios, ranked by how visible it is (the "premium audit"):
a flash first (something that leaves and comes back), then cuts, shifts, a lost focus and jerky
frames, each weighed by the share of the screen it covers.
Nothing changes on the TV without --yes. Recordings, frames and reports go to
%LOCALAPPDATA%\\kodyfin-diag\\tvmotion-<date>_<time>, never the repo: they show the household's titles.
ffmpeg: on the PATH, or imageio-ffmpeg's in %LOCALAPPDATA%\\kodyfin-diag\\pylib
(python -m pip install --target "%LOCALAPPDATA%\\kodyfin-diag\\pylib" imageio-ffmpeg).
"""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import dev  # noqa: E402
import motion_probe  # noqa: E402

REPO = Path(__file__).resolve().parent.parent
SIZE = (1920, 1080)
FPS = 30  # the detectors' timeline, as motion_probe's PC captures (about 30 a second)
SMALL = (SIZE[0] // motion_probe.SCALE, SIZE[1] // motion_probe.SCALE)
VIDEO = "/sdcard/kodyfin-dev/tvmotion.mp4"
BITRATE = 24000000
START_S = 1.2  # screenrecord's start before the first step
KEY_TO_FRAME_S = 0.05  # a key's first frame on the TV, about
ANSWER_S = 0.2
DELAYS = [step / 100.0 for step in range(0, 151)]  # launch to the video's first frame, 0 to 1.5 s
STILL_EXTRA_MS = 500
POLL_S = 0.25
# Scenarios that write to the server (on the PC they run in dev.py's dry run), or ask Gemini
WRITES = {"movie-seen", "movie-rate", "movie-love", "movie-rate-back", "movie-mylist", "movie-recap",
          "series-rate", "series-mylist", "series-seen", "series-marks"}
TEST_VIDEO = "userdata/kodyfin-test.mkv"
WEIGHTS = {"flash": 3.0, "cut": 2.0, "shift": 1.5, "focus": 2.5, "expect": 2.5, "stall": 1.0}


def diag_root():
    base = os.environ.get("LOCALAPPDATA")
    return (Path(base) if base else Path.home() / ".local" / "share") / "kodyfin-diag"


def ffmpeg_exe():
    found = shutil.which("ffmpeg")
    if found:
        return found
    sys.path.insert(0, str(diag_root() / "pylib"))
    try:
        import imageio_ffmpeg
        return imageio_ffmpeg.get_ffmpeg_exe()
    except ImportError:
        sys.exit('No ffmpeg: python -m pip install --target "{}" imageio-ffmpeg'.format(diag_root() / "pylib"))


# ----- the video ----------------------------------------------------------------------------------

def decode(path):
    """(frames at FPS and a quarter of 1920x1080, their times in the video, the video's own frame times):
    the frames for the detectors, each the last one the TV wrote at or before its time."""
    command = [ffmpeg_exe(), "-hide_banner", "-nostats", "-i", str(path), "-vf",
               "showinfo,fps={},scale={}:{}:flags=area".format(FPS, *SMALL), "-pix_fmt", "rgb24",
               "-f", "rawvideo", "pipe:1"]
    done = subprocess.run(command, capture_output=True)
    if done.returncode != 0:
        raise RuntimeError("ffmpeg: " + done.stderr.decode("utf-8", "replace")[-400:])
    pts = [float(value) for value in re.findall(rb"pts_time:\s*([-\d.]+)", done.stderr)]
    size = SMALL[0] * SMALL[1] * 3
    count = len(done.stdout) // size
    frames = np.frombuffer(done.stdout[:count * size], dtype=np.uint8).reshape(count, SMALL[1], SMALL[0], 3)
    start = pts[0] if pts else 0.0
    return frames, [start + index / float(FPS) for index in range(count)], pts


def onsets(frames, video_times):
    """The video times where a large part of the screen starts to change (2 % of its cells or more)."""
    light = motion_probe.luma(frames.astype(np.float32))
    changed = [0.0]
    for index in range(1, len(frames)):
        step = motion_probe.cell_mean(np.abs(light[index] - light[index - 1]))
        changed.append(float((step >= motion_probe.CUT / 2).mean()))
    return [video_times[i] for i in range(1, len(frames)) if changed[i] >= 0.02 and changed[i - 1] < 0.02]


def align(frames, video_times, launched, presses):
    """offset such that this computer's time = video time + offset, and how it was found: the video
    starts a moment after screenrecord's launch (DELAYS); of those moments, the one under which the most
    keys are answered on screen within ANSWER_S, the answers centred on KEY_TO_FRAME_S."""
    starts = onsets(frames, video_times)
    best = None
    for delay in DELAYS:
        offset = launched + delay
        latencies = []
        for pressed, _ in presses:
            answers = [start - (pressed - offset) for start in starts if 0.0 <= start - (pressed - offset) <= ANSWER_S]
            if answers:
                latencies.append(min(answers))
        if latencies:
            score = (len(latencies), -abs(float(np.mean(latencies)) - KEY_TO_FRAME_S))
            if best is None or score > best[0]:
                best = (score, offset, len(latencies))
    if best:
        return best[1], "{} of {} keys answered on screen within {:.0f} ms".format(best[2], len(presses), ANSWER_S * 1000)
    return launched + 0.5, "launch + 0.5 s (no key answered on screen)"


def key_intervals(pts, offset, presses, end):
    """Per press: the TV's own frame intervals (ms) until the next press, moving ones (<= 250 ms)."""
    rows = []
    times = [value + offset for value in pts]
    for index, (pressed, label) in enumerate(presses):
        until = presses[index + 1][0] if index + 1 < len(presses) else end
        inside = [t for t in times if pressed <= t < until]
        gaps = [round((b - a) * 1000, 1) for a, b in zip(inside, inside[1:])]
        moving = [gap for gap in gaps if gap <= 250]
        rows.append({"press": label, "frames": len(inside), "first_ms": round((inside[0] - pressed) * 1000)
                     if inside else None, "longest_ms": max(moving) if moving else None,
                     "over25": sum(1 for gap in moving if gap > 25), "moving": len(moving)})
    return rows


# ----- the TV ---------------------------------------------------------------------------------------

class Tv(object):
    def __init__(self):
        if not isinstance(dev.TARGET, dev.Tv):
            dev.TARGET = dev.Tv()  # TV_ADB_ADDRESS from .env, never printed
        self.adb = [dev.adb_path(), "-s", dev.TARGET.address]
        self.home = dev.TARGET.home

    def shell(self, command, timeout=60):
        done = subprocess.run(self.adb + ["shell", command], capture_output=True, text=True, encoding="utf-8",
                              errors="replace", timeout=timeout, stdin=subprocess.DEVNULL)
        return done.stdout

    def record(self, seconds, size, bitrate):
        self.shell("mkdir -p /sdcard/kodyfin-dev && rm -f " + VIDEO)
        command = "screenrecord --size {} --bit-rate {} --time-limit {} {}".format(size, bitrate, int(seconds), VIDEO)
        return subprocess.Popen(self.adb + ["shell", command], stdout=subprocess.DEVNULL,
                                stderr=subprocess.DEVNULL, stdin=subprocess.DEVNULL)

    def stop(self, process):
        self.shell("kill -2 $(pidof screenrecord) 2>/dev/null; true")
        try:
            process.wait(timeout=15)
        except subprocess.TimeoutExpired:
            process.kill()
        time.sleep(0.5)  # the MP4's index written

    def pull(self, local):
        subprocess.run(self.adb + ["pull", VIDEO, str(local)], capture_output=True, timeout=180)
        self.shell("rm -f " + VIDEO)
        return Path(local).exists() and Path(local).stat().st_size > 0

    def has(self, relative):
        return "yes" in self.shell("[ -f {}/{} ] && echo yes".format(self.home, relative))

    def pick_items(self, folder):
        """A film and a series the TV's plugin opened before (its page cache), copied here for the
        picking and deleted after."""
        local = Path(folder) / "tvpages"
        source = "{}/userdata/addon_data/plugin.video.kodyfin/pages".format(self.home)
        subprocess.run(self.adb + ["pull", source, str(local)], capture_output=True, timeout=120)
        try:
            pages = local / "pages" if (local / "pages").is_dir() else local
            profile = pages.parent / "profile"
            profile.mkdir(exist_ok=True)
            if not (profile / "pages").exists():
                pages.rename(profile / "pages")
            return motion_probe.pick_items(profile)
        except OSError:
            return {}
        finally:
            shutil.rmtree(local, ignore_errors=True)
            shutil.rmtree(Path(folder) / "profile", ignore_errors=True)


class Poller(motion_probe.FocusPoller):
    """System.CurrentControlId four times a second, labels only: fewer calls into the TV's Kodi."""

    def run(self):
        while not self.stopping.is_set():
            started = time.perf_counter()
            try:
                labels = dev.rpc("XBMC.GetInfoLabels", {"labels": self.LABELS}, timeout=5)
                self.log.append((started, labels["System.CurrentWindow"], labels["System.CurrentControlId"],
                                 labels["System.CurrentControl"], False))
            except Exception as error:  # Kodi busy: note it and go on
                self.log.append((started, "?", "?", str(error)[:40], False))
            self.stopping.wait(max(0.0, POLL_S - (time.perf_counter() - started)))


def tv_steps(text):
    """motion_probe's steps for the TV: a still waits its time and half a second more."""
    steps = []
    for step in motion_probe.parse(text):
        kind, _, value = step.partition(":")
        if kind == "still":
            steps.append("wait:{}".format((int(value) if value else 600) + STILL_EXTRA_MS))
        else:
            steps.append(step)
    return steps


def expected_seconds(steps):
    total = 0.0
    for step in steps:
        kind, _, value = step.partition(":")
        if kind == "wait":
            total += int(value) / 1000.0
        elif kind == "until":
            total += 3.0
        else:
            total += 0.4
    return total


def refusal(name, scenario, tv):
    if name in WRITES or "dry run" in scenario.about:
        return "it writes to the server (on the PC it runs in dev.py's dry run)"
    if "kodyfin-test.mkv" in scenario.setup + scenario.steps and (tv is None or not tv.has(TEST_VIDEO)):
        return "it plays tools/test_video.py's file, not in the TV's profile ({})".format(TEST_VIDEO)
    return None


def run_scenario(tv, name, scenario, values, folder, args):
    context = {"values": values, "buttons": {}, "expectations": []}
    for step in tv_steps(scenario.setup):
        motion_probe.run_step(step, None, context)
    steps = tv_steps(scenario.steps)
    seconds = min(175, expected_seconds(steps) + 12)
    poller = Poller()
    marks, presses, counts = [], [], {}
    launched = time.perf_counter()
    process = tv.record(seconds, args.size, args.bitrate)
    poller.start()
    time.sleep(START_S)
    try:
        for step in steps:
            if step.startswith("mark:"):
                marks.append((time.perf_counter(), step[5:]))
            kind = step.split(":", 1)[0].split("@", 1)[0]
            if kind in motion_probe.INPUT_STEPS:
                mark = marks[-1][1] if marks else "start"
                counts[mark] = counts.get(mark, 0) + 1
                presses.append((time.perf_counter(), "{}#{}".format(mark, counts[mark])))
            motion_probe.run_step(step, None, context)
        time.sleep(0.5)
    finally:
        ended = time.perf_counter()
        poller.stopping.set()
        tv.stop(process)
        for step in tv_steps(scenario.after):
            motion_probe.run_step(step, None, context)
    video = folder / "{}.mp4".format(name)
    if not tv.pull(video):
        return None, ["{}: no recording came back from the TV".format(name)]
    return analyse_video(name, video, launched, ended, marks, presses, poller.log, context["expectations"],
                         folder, keep_video=args.keep_video)


def analyse_video(name, video, launched, ended, marks, presses, focus, expectations, folder, keep_video=True):
    frames, video_times, pts = decode(video)
    offset, how = align(frames, video_times, launched, presses)
    times = [value + offset for value in video_times]
    run = motion_probe.Run(name, frames, times, focus, marks, expectations, SIZE, presses)
    run.analyse()
    lines = run.save(folder / name)
    intervals = key_intervals(pts, offset, presses, ended)
    lines.append("clock: {} · the TV wrote {} frames in {:.1f} s".format(how, len(pts), (pts[-1] - pts[0]) if pts else 0))
    for row in intervals:
        if row["moving"]:
            lines.append("frames   {:<12} {:3d} frames, first {} ms, longest {} ms, {} over 25 ms".format(
                row["press"], row["frames"], row["first_ms"], row["longest_ms"], row["over25"]))
    (folder / name / "intervals.json").write_text(json.dumps(intervals, indent=1), encoding="utf-8")
    (folder / name / "findings-tv.json").write_text(json.dumps(
        [{k: v for k, v in found.items() if k not in ("box",)} for found in run.findings], default=str, indent=1),
        encoding="utf-8")
    (folder / name / "report-tv.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    if not keep_video:
        video.unlink()
    return run, lines


# ----- the audit ------------------------------------------------------------------------------------

def visibility(found):
    kind = found.get("kind", "").split()[-1]
    area = float(found.get("area") or 0.0)
    if kind in ("focus", "expect"):
        area = max(area, 5.0)
    score = WEIGHTS.get(kind, 1.0) * area
    match = re.search(r"back after (\d+) ms", found.get("detail") or "")
    if kind == "flash" and match and int(match.group(1)) <= 300:
        score *= 1.5  # a blink
    return score


def audit(session, scenarios=None, out=print):
    session = Path(session)
    entries = []
    for folder in sorted(path for path in session.iterdir() if (path / "findings-tv.json").exists()):
        about = scenarios[folder.name].about if scenarios and folder.name in scenarios else ""
        for found in json.loads((folder / "findings-tv.json").read_text(encoding="utf-8")):
            entries.append((visibility(found), folder.name, about, found))
        for row in json.loads((folder / "intervals.json").read_text(encoding="utf-8")):
            if row["longest_ms"] and row["longest_ms"] > 25:
                jerk = {"kind": "frames", "at": row["press"], "area": None,
                        "detail": "{} intervals over 25 ms, longest {} ms".format(row["over25"], row["longest_ms"])}
                entries.append((min(row["longest_ms"], 250) / 25.0 * row["over25"] / 2.0, folder.name, about, jerk))
    entries.sort(key=lambda entry: -entry[0])
    lines = ["Premium audit, {} ({} findings, most visible first)".format(session.name, len(entries))]
    for score, name, about, found in entries:
        lines.append("{:6.1f}  {:<16} {:<7} {:<22} {}  {}".format(
            score, name, found.get("kind", ""), str(found.get("at") or "")[:22],
            "{:.1f} %".format(found["area"]) if found.get("area") else "",
            found.get("detail") or ""))
    by_screen = {}
    for score, name, about, found in entries:
        by_screen.setdefault(name, []).append(score)
    lines.append("")
    lines.append("Per scenario (sum of visibility):")
    for name, scores in sorted(by_screen.items(), key=lambda item: -sum(item[1])):
        lines.append("  {:<16} {:6.1f}  {} findings".format(name, sum(scores), len(scores)))
    (session / "audit.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    for line in lines[:40]:
        out(line)
    return entries


# ----- the commands ---------------------------------------------------------------------------------

def session_folder(kind):
    folder = diag_root() / "{}-{}".format(kind, datetime.now().strftime("%Y-%m-%d_%H%M"))
    if str(folder.resolve()).lower().startswith(str(REPO.resolve()).lower()):
        sys.exit("The session folder must stay outside the repo")
    folder.mkdir(parents=True, exist_ok=True)
    return folder


def command_run(args):
    table = motion_probe.scenarios()
    names = args.names or ["inicio-down"]
    unknown = [name for name in names if name not in table]
    if unknown:
        sys.exit("unknown scenarios: " + ", ".join(unknown))
    if not args.yes:
        for name in names:
            scenario = table[name]
            steps = tv_steps(scenario.steps)
            why = refusal(name, scenario, None)
            print("{}: {} · about {:.0f} s recorded at {}, {} bit/s{}".format(
                name, scenario.about, expected_seconds(steps) + START_S, args.size, args.bitrate,
                " · REFUSED: " + why if why else ""))
        print("Dry run (without --yes): nothing sent to the TV. Recordings would go to {}".format(diag_root()))
        return 0
    tv = Tv()
    folder = session_folder("tvmotion")
    values = {"movie": args.movie or "", "series": args.series or "", "library": args.library or ""}
    if any(need in values and not values[need] for name in names for need in table[name].needs):
        picked = tv.pick_items(folder)
        for key in values:
            values[key] = values[key] or picked.get(key, "")
    print("Session: {}".format(folder))
    for name in names:
        scenario = table[name]
        why = refusal(name, scenario, tv)
        missing = [need for need in scenario.needs if not values.get(need)]
        if why or missing:
            print("{}: skipped, {}".format(name, why or "no " + ", ".join(missing)))
            continue
        try:
            _, lines = run_scenario(tv, name, scenario, values, folder, args)
        except motion_probe.Stop as error:
            print("{}: stopped: {}".format(name, error))
            continue
        for line in lines:
            print(line)
    audit(folder, table)
    print("Audit: {}".format(folder / "audit.txt"))
    return 0


def command_cost(args):
    """The walk with and without screenrecord, in turns: SurfaceFlinger's frames on Kodi's layer."""
    import fpsdiag
    import tvprobe
    if not args.yes:
        print("cost: {} rounds of the walk (six Down, six Up, {} s apart, from the carousel), without and with "
              "screenrecord in turns, about {:.0f} min. Dry run: nothing sent to the TV.".format(
                  args.rounds, fpsdiag.GAP_S, args.rounds * 2 * (len(fpsdiag.WALK) * fpsdiag.GAP_S + 20) / 60))
        return 0
    folder = session_folder("tvmotion-cost")

    class Session(object):
        def log(self, text):
            with open(folder / "cost.log", "a", encoding="utf-8") as log:
                log.write("{} {}\n".format(datetime.now().strftime("%H:%M:%S"), text))

        def say(self, text=""):
            self.log("SAY " + text)

    session = Session()
    tv = fpsdiag.Tv(session)
    recorder_tv = Tv()
    sample = tvprobe.clock_sample(tv.adb)
    results = []
    for round_number in range(1, args.rounds + 1):
        order = (False, True) if round_number % 2 else (True, False)
        for recording in order:
            fpsdiag.to_carousel(tv, session)
            time.sleep(3.0)
            process = recorder_tv.record(len(fpsdiag.WALK) * fpsdiag.GAP_S + 20, args.size, args.bitrate) \
                if recording else None
            time.sleep(START_S if recording else 0)
            path = folder / "walk-{}-{}.log".format(round_number, "rec" if recording else "plain")
            try:
                measured = fpsdiag.measure_walk(tv, path, fpsdiag.GAP_S, sample)
            finally:
                if process:
                    recorder_tv.stop(process)
                    recorder_tv.shell("rm -f " + VIDEO)
            walk = measured["walk"]
            results.append((recording, walk))
            print("round {} {:<14} median {} ms, p95 {} ms, {:.0f} % over 25 ms, longest {} ms{}".format(
                round_number, "screenrecord" if recording else "without", walk["median_ms"], walk["p95_ms"],
                100 * (walk["over25"] or 0), walk["longest_ms"], " · STUCK in the door" if walk["stuck"] else ""))
    for recording in (False, True):
        walks = [walk for rec, walk in results if rec == recording]
        over = [walk["over25"] or 0 for walk in walks]
        print("{:<14} mean {:.0f} % over 25 ms, p95 {}".format(
            "screenrecord" if recording else "without", 100 * sum(over) / max(1, len(over)),
            ", ".join(str(walk["p95_ms"]) for walk in walks)))
    (folder / "cost.json").write_text(json.dumps([{"recording": rec, "walk": walk} for rec, walk in results],
                                                 indent=1, default=str), encoding="utf-8")
    print("Cost: {}".format(folder))
    return 0


def command_selftest(args):
    """The PC: a motion_probe run kept with --keep, written as a video at its frames' own times (the TV's
    is one too: a frame where the screen changed), decoded and analysed as a TV recording, and the clock
    found against the one the run knows."""
    source = Path(args.names[0])
    kept = np.load(source / "frames.npz")
    meta = json.loads((source / "run.json").read_text(encoding="utf-8"))
    frames, times = kept["frames"], list(kept["times"])
    folder = session_folder("tvmotion-selftest")
    video = folder / "{}.mp4".format(meta["name"])
    height, width = frames.shape[1:3]
    # constant 60 a second, each frame repeated until the next: what the TV's variable rate decodes to
    count = int((times[-1] - times[0]) * 60) + 1
    index = np.searchsorted(np.array(times) - times[0], np.arange(count) / 60.0, side="right") - 1
    command = [ffmpeg_exe(), "-hide_banner", "-loglevel", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24",
               "-s", "{}x{}".format(width, height), "-r", "60", "-i", "pipe:0", "-c:v", "mpeg4", "-q:v", "2",
               "-pix_fmt", "yuv420p", str(video)]
    process = subprocess.Popen(command, stdin=subprocess.PIPE)
    for i in index:
        process.stdin.write(frames[max(0, i)].tobytes())
    process.stdin.close()
    process.wait()
    presses = [tuple(press) for press in meta.get("presses", [])]
    launched = times[0] - 0.4  # as if screenrecord had started 0.4 s before its first frame
    run, lines = analyse_video(meta["name"] + "-tv", video, launched, times[-1],
                               [tuple(mark) for mark in meta["marks"]], presses,
                               [tuple(entry) for entry in meta["focus"]], [], folder)
    true_offset = times[0]
    for line in lines:
        print(line)
    print("clock error: {:+.0f} ms (the run's own first frame against the found one)".format(
        (run.times[0] - true_offset) * 1000))
    audit(folder)
    print("Selftest: {}".format(folder))
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("command", choices=["list", "run", "cost", "audit", "selftest"])
    parser.add_argument("names", nargs="*")
    parser.add_argument("--yes", action="store_true")
    parser.add_argument("--movie")
    parser.add_argument("--series")
    parser.add_argument("--library")
    parser.add_argument("--size", default="1920x1080")
    parser.add_argument("--bitrate", type=int, default=BITRATE)
    parser.add_argument("--rounds", type=int, default=2)
    parser.add_argument("--keep-video", action="store_true")
    args = parser.parse_args()
    if args.command == "list":
        for name, scenario in motion_probe.scenarios().items():
            why = refusal(name, scenario, None)
            print("{:<18} {}{}".format(name, scenario.about, "  (refused on the TV: {})".format(why) if why else ""))
        return 0
    if args.command == "audit":
        sessions = sorted(diag_root().glob("tvmotion-20*"))
        target = Path(args.names[0]) if args.names else (sessions[-1] if sessions else None)
        if not target:
            sys.exit("no session yet")
        audit(target, motion_probe.scenarios())
        return 0
    return {"run": command_run, "cost": command_cost, "selftest": command_selftest}[args.command](args)


if __name__ == "__main__":
    sys.exit(main())
