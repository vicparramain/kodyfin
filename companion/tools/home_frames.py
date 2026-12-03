"""Frame by frame, what the TV showed around one Home press: Kodyfin's cover, Google TV's home, Kodi.

  python -I tools/home_frames.py record --env <kodyfin's .env> [--seconds 8] [--out <folder>]
      records the TV's screen (adb shell screenrecord, 1920x1080) while you press Home once, pulls
      the video, deletes it from the TV, copies the companion's log lines of those seconds next to
      it, and analyses it. Nothing else on the TV changes. Ask first: the household uses the TV.
  python -I tools/home_frames.py analyse <video> [--sheet <png>]
      the same report for a video you already have (an .mp4 from screenrecord or any camera clip
      cropped to the screen).

The report lists the video's runs of alike frames, each one of:
  start  the screen as it was before the press (press Home from a still screen: Inicio, a page)
  cover  Kodyfin's start-up picture: one ground colour with the K and the dot in the middle
  fade   a mix of the cover and the end, as the cover goes
  end    the screen at the end of the video (Inicio)
  OTHER  anything else: Google TV's home, a black frame, the cover coming back
A good press: start, then the cover at the first change (no OTHER before it), one cover run, one
fade, then the end, and no OTHER at all. screenrecord writes a frame only when the screen changes,
so a run lasts until the next run's first frame, however few frames it holds.

The TV's address comes from the .env (TV_ADB_ADDRESS) and is never printed. Videos, sheets and log
copies go to %LOCALAPPDATA%\\kodyfin-tv-backups\\home-frames (never the repo). Needs OpenCV (cv2)
and Pillow.
"""

import argparse
import os
import re
import subprocess
import sys
import time
from pathlib import Path

GROUNDS = {  # kodyfin.palette's page grounds (KodyfinLook): the cover's colour in each mode
    "dark": (0x0A, 0x0B, 0x0E),
    "black": (0x00, 0x00, 0x00),
    "light": (0xED, 0xEF, 0xF3),
}
SIZE = (96, 54)  # every frame is compared at this size
# The K and the dot, centred at their pixel size on a 1920x1080 screen (tools/brand_assets.py's
# SPLASH_BOX), with a margin, as fractions of the screen
MARK = (840 / 1920, 460 / 1080, 1080 / 1920, 620 / 1080)
GROUND_TOLERANCE = 14  # per channel, video compression included
COVER_SHARE = 0.985  # of the pixels outside the mark that must be the ground
ALIKE = 7.0  # mean absolute difference (0-255) under which two frames are the same screen
REMOTE_DIR = "/sdcard/kodyfin-dev"
ADB_DEFAULT = Path(os.environ.get("LOCALAPPDATA", "")) / "Android" / "platform-tools" / "adb.exe"
OUT_DEFAULT = Path(os.environ.get("LOCALAPPDATA", ".")) / "kodyfin-tv-backups" / "home-frames"


def need_cv2():
    try:
        import cv2  # noqa: F401
        import numpy  # noqa: F401
    except ImportError:
        raise SystemExit("Needs OpenCV: python -m pip install opencv-python")


# ----- reading and classifying frames ------------------------------------------------------------------

def read_frames(path):
    """(time in s, small RGB float frame, full-size BGR frame kept only for sheets) for each frame."""
    import cv2
    import numpy as np
    capture = cv2.VideoCapture(str(path))
    if not capture.isOpened():
        raise SystemExit("Cannot open the video: {}".format(path))
    frames = []
    size = None
    while True:
        ok, frame = capture.read()
        if not ok:
            break
        at = capture.get(cv2.CAP_PROP_POS_MSEC) / 1000.0
        size = (frame.shape[1], frame.shape[0])
        small = cv2.resize(frame, SIZE, interpolation=cv2.INTER_AREA)[:, :, ::-1].astype(np.float32)
        frames.append((at, small, frame))
    capture.release()
    # Some containers report the time after the frame: keep times increasing from the first
    if frames:
        first = frames[0][0]
        frames = [(at - first, small, full) for at, small, full in frames]
    return frames, size


def mark_mask():
    import numpy as np
    w, h = SIZE
    mask = np.zeros((h, w), dtype=bool)
    x0, y0, x1, y1 = MARK
    mask[int(y0 * h):int(y1 * h) + 1, int(x0 * w):int(x1 * w) + 1] = True
    return mask


def cover_ground(small, mask):
    """The ground's mode when the frame is Kodyfin's cover (one ground colour all round, something
    drawn in the middle), else None."""
    import numpy as np
    outside = small[~mask]
    inside = small[mask]
    for mode, colour in GROUNDS.items():
        near = np.all(np.abs(outside - np.array(colour, dtype=np.float32)) <= GROUND_TOLERANCE, axis=1)
        if near.mean() >= COVER_SHARE:
            drawn = ~np.all(np.abs(inside - np.array(colour, dtype=np.float32)) <= GROUND_TOLERANCE, axis=1)
            if drawn.mean() >= 0.02:
                return mode
    return None


def difference(a, b):
    import numpy as np
    return float(np.abs(a - b).mean())


def blend(frame, cover, end):
    """How much of the cover a frame holds as a mix of the cover and the end, and how far it is from
    that mix: (cover share 0-1, mean absolute residual)."""
    import numpy as np
    span = (cover - end).ravel()
    norm = float(span @ span)
    if norm < 1.0:
        return 0.0, difference(frame, end)
    share = float(((frame - end).ravel() @ span) / norm)
    share = min(1.0, max(0.0, share))
    return share, difference(frame, share * cover + (1 - share) * end)


def classify(frames):
    """One label per frame: start, cover, fade, end or OTHER (and the fade's cover share)."""
    import numpy as np
    mask = mark_mask()
    start, end = frames[0][1], frames[-1][1]
    covers = [i for i, (_, small, _) in enumerate(frames) if cover_ground(small, mask)]
    cover = np.median(np.stack([frames[i][1] for i in covers]), axis=0) if covers else None
    covers = set(covers)
    labels = []
    for index, (_, small, _) in enumerate(frames):
        if index in covers:
            labels.append(("cover", None))
        elif difference(small, start) <= ALIKE:
            labels.append(("start", None))
        elif difference(small, end) <= ALIKE:
            labels.append(("end", None))
        else:
            share, residual = blend(small, cover, end) if cover is not None else (0.0, 999.0)
            if residual <= ALIKE and 0.02 < share < 0.98:
                labels.append(("fade", share))
            else:
                labels.append(("OTHER", None))
    return labels


def runs_of(frames, labels):
    """Consecutive frames with one label: (label, first index, last index, start s, end s, shares)."""
    runs = []
    for index, ((at, _, _), (label, share)) in enumerate(zip(frames, labels)):
        if runs and runs[-1]["label"] == label:
            runs[-1]["last"] = index
            if share is not None:
                runs[-1]["shares"].append(share)
            continue
        runs.append({"label": label, "first": index, "last": index, "start": at,
                     "shares": [share] if share is not None else []})
    total = frames[-1][0] if frames else 0.0
    for current, following in zip(runs, runs[1:] + [None]):
        current["end"] = following["start"] if following else total
    return runs


def verdict(runs):
    """The press's pass marks from the runs: what came before the cover, how many covers, the fade."""
    first_change = next((i for i, run in enumerate(runs) if run["label"] != "start"), None)
    covers = [i for i, run in enumerate(runs) if run["label"] == "cover"]
    out = {"covers": len(covers), "before": [], "after": [], "fade_s": None, "cover_s": None}
    if first_change is None:
        out["note"] = "the screen never changed: no press in the video?"
        return out
    if not covers:
        out["note"] = "no cover at all"
        out["before"] = [run for run in runs[first_change:] if run["label"] == "OTHER"]
        return out
    out["before"] = [run for run in runs[first_change:covers[0]] if run["label"] != "start"]
    # Anything but the cover and its fade once the cover first came: Google TV's home between two
    # covers, or after the last one
    out["after"] = [run for run in runs[covers[0] + 1:] if run["label"] == "OTHER"]
    out["cover_s"] = sum(run["end"] - run["start"] for run in runs[covers[0]:covers[-1] + 1]
                         if run["label"] == "cover")
    fades = [run for run in runs[covers[-1] + 1:] if run["label"] == "fade"]
    if fades:
        out["fade_s"] = fades[-1]["end"] - fades[0]["start"]
    return out


def describe(path, frames, size, runs, result, out=print):
    count = len(frames)
    out("Video: {} ({:.2f} s, {} frames, {}x{})".format(Path(path).name, frames[-1][0] if frames else 0, count,
                                                       size[0] if size else 0, size[1] if size else 0))
    for run in runs:
        frames_in = run["last"] - run["first"] + 1
        extra = ""
        if run["label"] == "fade" and run["shares"]:
            extra = " (cover {:.0f} % -> {:.0f} %)".format(run["shares"][0] * 100, run["shares"][-1] * 100)
        if run["label"] == "OTHER":
            extra = "  <- not the cover, not the start or the end"
        out("  {:7.3f}-{:7.3f} s  {:6} {:4d} frame{}{}".format(run["start"], run["end"], run["label"], frames_in,
                                                             "" if frames_in == 1 else "s", extra))
    if result.get("note"):
        out("Verdict: " + result["note"])
        return
    before = sum(run["end"] - run["start"] for run in result["before"])
    after = sum(run["end"] - run["start"] for run in result["after"])
    good = not result["before"] and not result["after"] and result["covers"] == 1
    out("Verdict: {}. Before the cover: {}; covers: {}; cover on show {:.2f} s; fade {}; once it came: {}.".format(
        "GOOD" if good else "NOT YET",
        "nothing" if not result["before"] else "{:.0f} ms of {}".format(
            before * 1000, ", ".join(sorted({run["label"] for run in result["before"]}))),
        result["covers"], result["cover_s"] or 0.0,
        "{:.0f} ms".format(result["fade_s"] * 1000) if result["fade_s"] is not None else "none",
        "nothing else" if not result["after"] else "{:.0f} ms of OTHER".format(after * 1000)))


def contact_sheet(frames, runs, path):
    """The first frame of each run, small, with its label and times."""
    from PIL import Image, ImageDraw
    thumb_w, thumb_h, label_h = 320, 180, 22
    columns = min(4, max(1, len(runs)))
    rows = (len(runs) + columns - 1) // columns
    sheet = Image.new("RGB", (columns * thumb_w, rows * (thumb_h + label_h)), (24, 24, 24))
    draw = ImageDraw.Draw(sheet)
    for index, run in enumerate(runs):
        full = frames[run["first"]][2][:, :, ::-1]
        image = Image.fromarray(full).resize((thumb_w, thumb_h))
        x, y = (index % columns) * thumb_w, (index // columns) * (thumb_h + label_h)
        sheet.paste(image, (x, y + label_h))
        draw.text((x + 6, y + 4), "{} {:.3f}-{:.3f} s".format(run["label"], run["start"], run["end"]),
                  fill=(255, 120, 120) if run["label"] == "OTHER" else (230, 230, 230))
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    sheet.save(path)
    return path


def analyse(path, sheet=None, out=print):
    need_cv2()
    frames, size = read_frames(path)
    if len(frames) < 2:
        raise SystemExit("Too few frames in {}".format(path))
    labels = classify(frames)
    runs = runs_of(frames, labels)
    result = verdict(runs)
    describe(path, frames, size, runs, result, out=out)
    sheet = Path(sheet) if sheet else Path(path).with_suffix(".sheet.png")
    out("Sheet: {}".format(contact_sheet(frames, runs, sheet)))
    return result


# ----- recording on the TV -------------------------------------------------------------------------------

def read_env(path):
    values = {}
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip().strip('"').strip("'")
    return values


class Adb(object):
    def __init__(self, adb, serial):
        self.adb, self.serial = str(adb), serial

    def run(self, args, timeout=60):
        result = subprocess.run([self.adb, "-s", self.serial] + list(args), capture_output=True, text=True,
                                encoding="utf-8", errors="replace", timeout=timeout)
        text = (result.stdout + result.stderr).replace(self.serial, "$TV").replace(self.serial.split(":")[0], "$TV")
        return result.returncode, text

    def shell(self, command, timeout=60):
        return self.run(["shell", command], timeout=timeout)


def record(args, out=print):
    need_cv2()
    serial = os.environ.get("TV_ADB_ADDRESS", "")
    if args.env:
        serial = read_env(args.env).get("TV_ADB_ADDRESS", serial)
    if not serial:
        raise SystemExit("No TV address: --env <kodyfin's .env> (TV_ADB_ADDRESS)")
    adb = Adb(args.adb, serial)
    code, text = adb.run(["connect", serial], timeout=20)
    if code != 0:
        raise SystemExit("adb could not reach the TV: " + text.strip()[:200])
    stamp = time.strftime("%Y%m%d-%H%M%S")
    folder = Path(args.out)
    folder.mkdir(parents=True, exist_ok=True)
    remote = "{}/home-{}.mp4".format(REMOTE_DIR, stamp)
    local = folder / "home-{}.mp4".format(stamp)
    adb.shell("mkdir -p " + REMOTE_DIR)
    since = adb.shell("date +'%m-%d %H:%M:%S.000'")[1].strip()
    out("Recording {:.0f} s: wait a second (the recording starts), then press Home once.".format(args.seconds))
    code, text = adb.shell("screenrecord --size 1920x1080 --bit-rate 20000000 --time-limit {} {}".format(
        int(args.seconds), remote), timeout=args.seconds + 30)
    if code != 0:
        out("screenrecord: " + text.strip()[:300])
    out("Recorded.")
    code, text = adb.run(["pull", remote, str(local)], timeout=120)
    adb.shell("rm -f " + remote)
    if code != 0 or not local.exists():
        raise SystemExit("Could not pull the video: " + text.strip()[:300])
    if re.match(r"^\d\d-\d\d \d\d:\d\d:\d\d\.000$", since):
        log = adb.shell("logcat -d -v monotonic -T '{}' -s KodyfinHome:V".format(since))[1]
        (local.with_suffix(".log")).write_text(log, encoding="utf-8")
        presses = [line for line in log.splitlines() if "PRESS" in line or "late re-raise" in line]
        out("The companion's log ({}):".format(local.with_suffix(".log").name))
        for line in presses or ["  (no PRESS line: is the redirect service on?)"]:
            out("  " + line.split("redirect: ", 1)[-1])
    return analyse(local, out=out)


def main(argv=None):
    parser = argparse.ArgumentParser(description="What the TV showed around a Home press, frame by frame.")
    sub = parser.add_subparsers(dest="command", required=True)
    rec = sub.add_parser("record", help="record the TV while Home is pressed, then analyse")
    rec.add_argument("--env", help="kodyfin's .env, for TV_ADB_ADDRESS")
    rec.add_argument("--seconds", type=float, default=8)
    rec.add_argument("--adb", default=str(ADB_DEFAULT))
    rec.add_argument("--out", default=str(OUT_DEFAULT))
    ana = sub.add_parser("analyse", help="analyse a video")
    ana.add_argument("video")
    ana.add_argument("--sheet")
    args = parser.parse_args(argv)
    if args.command == "record":
        result = record(args)
    else:
        result = analyse(args.video, args.sheet)
    good = result.get("covers") == 1 and not result.get("before") and not result.get("after") and not result.get("note")
    return 0 if good else 1


if __name__ == "__main__":
    sys.exit(main())
