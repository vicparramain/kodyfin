"""Frames, keys and counters on the TV, read only: the idle-lag probe and the timed measurements.

tools/tvnight.py drives this (probe start|stop|report, measure ...); it also runs alone:
  python tools/tvprobe.py record <log> [--hours H] [--stop-file <path>]   what probe start runs
  python tools/tvprobe.py report <log> [--idle MIN]                       the probe's pass marks
  python tools/tvprobe.py measure-report <log> <home|netflix|jank>        a measurement again

Pass marks, agreed for tonight (the companion's report):
  - after 30 minutes or more without a key, no frame gap over 50 ms in the first 10 s;
  - key to frame, p95 under 100 ms;
  - Home to Inicio under 1 s (1.5 s when Google TV's home flashes first); back from Netflix under
    1 s while Kodi was frozen, 8 s when Android had killed it.

Clocks. getevent stamps each key with CLOCK_MONOTONIC (toolbox getevent sets EVIOCSCLOCKID and
leaves its stdout unbuffered) and SurfaceFlinger's --latency gives each frame's present time on the
same clock, so a key's response needs no clock sync. The counters, Kodi's log and logcat carry this
computer's time of arrival, as each key line does too: what happened around a key is read on that
clock, and a key's own arrival time bridges the two (its delivery takes a few ms).

Frames. Kodi draws only while something moves, so a gap between frames matters inside the burst a
key starts: each key's window runs from 50 ms before it to the next key, 1.5 s at most, as the
jank walks of 30 November counted them. A key's response is its first frame; it counts only when
the screen was still for 100 ms before the key (else the frame may belong to what already moved).

The recording, one line per event, "<kind> <this computer's time> <text>":
  C  the TV's counter loop: S (Kodi's pid, CPU ticks, faults, RSS, threads), T (a thread's stat
     while Kodi is busy), V (swap-ins, refaults), M (memory), F (CPU clocks), G (GPU clocks)
  K  a key event from getevent -lt, with its own CLOCK_MONOTONIC stamp
  R  frames Kodi presented since the last poll (CLOCK_MONOTONIC ns)
  Y  the name of Kodi's layer, when it changes
  W  frames lost between two polls (more than SurfaceFlinger keeps)
  L  a line of Kodi's log
  A  a logcat line (the companion's KodyfinHome, the activities resumed)
  P  Kodi's pid, before and after a measurement
  S  a clock sample, for keys sent from this computer: TV boottime offset, boottime - monotonic
  N  a note: the prompt shown, a key sent
  X  the end of a stream or of the recording
"""

import argparse
import bisect
import math
import re
import statistics
import subprocess
import sys
import threading
import time
from pathlib import Path

KODI = "org.xbmc.kodi"
DEV_DIR = "/sdcard/kodyfin-dev"
STOP_FILE = DEV_DIR + "/tvprobe.stop"
KODI_LOG = "/sdcard/Android/data/org.xbmc.kodi/files/.kodi/temp/kodi.log"
KODI_LAYER = "SurfaceView[org.xbmc.kodi/org.xbmc.kodi.Main](BLAST)"
RING = 127  # frames SurfaceFlinger keeps per layer

GAP_MS = 50  # a frame gap over this is a stall
LATENCY_MS = 100  # key to frame, p95 under this
IDLE_MINUTES = 30
AFTER_IDLE_S = 10.0
LEAD_S = 0.05  # a key's window starts this long before it
CAP_S = 1.5  # and ends at the next key, this long after it at most
QUIET_S = 0.1  # still screen needed before a key for its first frame to count
WAIT_S = 2.0  # no frame within this long: no response
SETTLE_S = 0.5  # the screen still this long: the change is over
HOME_KEYS = ("KEY_HOMEPAGE", "KEY_HOME")
BACK_KEYS = ("KEY_BACK",)

# ----- what runs on the TV (read only; one line each, for adb shell) ------------------------------

def counters_script(seconds, stop=STOP_FILE):
    """Once a second: Kodi's CPU ticks and page faults (major = read back from storage or swap), RSS
    and threads; the system's swap-ins and refaults; memory; CPU and GPU clocks; while Kodi is busy
    (over 15 ticks in a second), each of its threads. Ends after `seconds` or when `stop` appears."""
    return " ".join([
        "stop={stop};".format(stop=stop),
        "up=$(cut -d' ' -f1 /proc/uptime);",
        "end=$(( ${{up%.*}} + {seconds} ));".format(seconds=int(seconds)),
        "prev=0;",
        "while [ ! -f $stop ]; do",
        "up=$(cut -d' ' -f1 /proc/uptime);",
        "[ ${up%.*} -gt $end ] && break;",
        "p=$(pidof -s " + KODI + ");",
        "s='';",
        "[ -n \"$p\" ] && s=$(cat /proc/$p/stat 2>/dev/null);",
        "if [ -n \"$s\" ]; then",
        "set -- $s;",
        "cpu=$(( ${14:-0} + ${15:-0} ));",
        "echo \"S $up $p ${14} ${15} ${12} ${10} ${24} ${20}\";",
        "if [ $(( cpu - prev )) -gt 15 ]; then",
        "for t in /proc/$p/task/*; do read -r l < $t/stat && echo \"T $l\"; done;",
        "fi;",
        "prev=$cpu;",
        "else echo \"S $up none\"; fi;",
        "echo \"V $(grep -E '^(pswpin|pswpout|pgmajfault|workingset_refault_file|workingset_refault_anon) '"
        " /proc/vmstat | tr '\\n' ' ')\";",
        "echo \"M $(grep -E '^(MemAvailable|Cached|SwapFree):' /proc/meminfo | tr -s ' ' | tr '\\n' ' ')\";",
        "echo \"F $(cat /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq 2>/dev/null | tr '\\n' ' ')\";",
        "echo \"G $(cat /sys/class/devfreq/*/cur_freq 2>/dev/null | tr '\\n' ' ')\";",
        "sleep 1;",
        "done;",
        "echo \"END $up\"",
    ])


def frames_script(interval, polls, stop=None):
    """Kodi's layer's last frames, every `interval` s, `polls` times (or until `stop` appears): a
    header "@ <n> <layer>", then SurfaceFlinger's --latency lines (the refresh period, then desired,
    actual present and ready times, ns). The layer is found again when it goes (Kodi in the
    background loses its surface, and coming back makes a new one)."""
    condition = "[ $n -lt {polls} ]".format(polls=int(polls))
    if stop:
        condition += " && [ ! -f {stop} ]".format(stop=stop)
    return " ".join([
        "prefix='{layer}';".format(layer=KODI_LAYER),
        "l=''; n=0;",
        "while " + condition + "; do",
        "if [ -z \"$l\" ]; then l=$(dumpsys SurfaceFlinger --list | grep -F \"$prefix\" | grep -m1 '^SurfaceView'); fi;",
        "echo \"@ $n $l\";",
        "if [ -n \"$l\" ]; then",
        "out=$(dumpsys SurfaceFlinger --latency \"$l\");",
        "echo \"$out\";",
        "if [ $(echo \"$out\" | wc -l) -lt 2 ]; then l=''; fi;",
        "fi;",
        "n=$((n + 1));",
        "sleep {interval};".format(interval=interval),
        "done;",
        "echo '@ end'",
    ])


KEYS_COMMAND = "getevent -lt"
KODI_LOG_COMMAND = "tail -n 0 -F " + KODI_LOG
LOGCAT_COMMAND = ("logcat -b main,events -v monotonic -T \"$(date +'%m-%d %H:%M:%S.000')\""
                  " -s KodyfinHome:V wm_set_resumed_activity:V")
PID_COMMAND = "pidof -s " + KODI + " || true"
UPTIME_COMMAND = "cat /proc/uptime"
GFX_UPTIME_COMMAND = "dumpsys gfxinfo " + KODI + " | grep -m1 Uptime"


def keep_key_line(line):
    return "EV_KEY" in line or "ermission" in line or "could not" in line


# ----- recording ----------------------------------------------------------------------------------

class Recorder:
    """Streams from `adb shell` commands into one log, each line with this computer's time. The
    frames stream is read in blocks and only frames not written before are kept."""

    def __init__(self, adb_argv, path):
        self.adb_argv = list(adb_argv)  # [adb, "-s", address]
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.file = open(self.path, "a", encoding="utf-8")
        self.lock = threading.Lock()
        self.procs = []
        self.threads = []
        self.done = threading.Event()
        self.ended = set()
        self.seen = 0
        self.layer = None

    def write(self, kind, text, at=None):
        with self.lock:
            if self.file.closed:
                return
            self.file.write("{} {:.3f} {}\n".format(kind, time.time() if at is None else at,
                                                    text.rstrip("\r\n")))
            self.file.flush()

    def popen(self, command):
        proc = subprocess.Popen(self.adb_argv + ["shell", command], stdout=subprocess.PIPE,
                                stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, text=True,
                                encoding="utf-8", errors="replace")
        self.procs.append(proc)
        return proc

    def stream(self, kind, command, keep=None):
        proc = self.popen(command)
        for line in proc.stdout:
            if keep is None or keep(line):
                self.write(kind, line)
        self.write("X", "{} stream ended ({})".format(kind, proc.wait()))
        self.ended.add(kind)

    def frames(self, command):
        proc = self.popen(command)
        block, last = None, None
        for line in proc.stdout:
            line = line.strip()
            if line.startswith("@"):
                if block is not None:
                    self.frame_block(block, last)
                parts = line.split(None, 2)
                layer = parts[2] if len(parts) > 2 else ""
                if parts[1:2] != ["end"] and layer != self.layer:
                    self.layer = layer
                    self.write("Y", layer or "(no layer: Kodi in the background)")
                block, last = [], time.time()
            elif block is not None and line:
                block.append(line)
                last = time.time()
        if block:
            self.frame_block(block, last)
        self.write("X", "R stream ended ({})".format(proc.wait()))
        self.ended.add("R")

    def frame_block(self, lines, at):
        present = present_times(lines)
        if not present:
            return
        fresh = [t for t in present if t > self.seen]
        if self.seen and len(present) >= RING - 2 and present[0] > self.seen:
            self.write("W", "frames lost between polls before {}".format(present[0]), at)
        if fresh:
            self.seen = fresh[-1]
            self.write("R", " ".join(str(t) for t in fresh), at)

    def start(self, streams, frames_command=None):
        for kind, command, keep in streams:
            thread = threading.Thread(target=self.stream, args=(kind, command, keep), daemon=True)
            self.threads.append(thread)
        if frames_command:
            self.threads.append(threading.Thread(target=self.frames, args=(frames_command,), daemon=True))
        for thread in self.threads:
            thread.start()

    def stop(self):
        self.done.set()
        for proc in self.procs:
            if proc.poll() is None:
                proc.kill()
        for thread in self.threads:
            thread.join(timeout=3)
        self.write("X", "stopped")
        with self.lock:
            self.file.close()


def present_times(lines):
    """SurfaceFlinger --latency lines -> the actual present times (ns), sorted, without the unfilled
    entries (0) and the pending ones (INT64_MAX). The first line, the refresh period, has one field."""
    found = set()
    for line in lines:
        parts = line.split()
        if len(parts) == 3 and parts[1].isdigit() and parts[1] not in ("0", "9223372036854775807"):
            found.add(int(parts[1]))
    return sorted(found)


def adb_text(adb_argv, command, timeout=30):
    result = subprocess.run(adb_argv + ["shell", command], capture_output=True, text=True,
                            encoding="utf-8", errors="replace", timeout=timeout, stdin=subprocess.DEVNULL)
    return result.stdout


def record_probe(adb_argv, path, hours, host_stop=None, say=print):
    """The idle-lag probe: counters, keys, frames and Kodi's log until the hours pass, the host stop
    file appears or the TV's loop ends. The caller removed the TV's stop file before (a write)."""
    seconds = int(hours * 3600)
    recorder = Recorder(adb_argv, path)
    recorder.write("N", "probe for {} h".format(hours))
    recorder.start([("C", counters_script(seconds), None), ("K", KEYS_COMMAND, keep_key_line),
                    ("L", KODI_LOG_COMMAND, None)],
                   frames_script(1, seconds + 60, STOP_FILE))
    say("grabando en {}".format(path))
    deadline = time.time() + seconds + 30
    try:
        while time.time() < deadline and "C" not in recorder.ended:
            if host_stop and Path(host_stop).exists():
                break
            time.sleep(1)
    except KeyboardInterrupt:
        pass
    finally:
        try:
            subprocess.run(adb_argv + ["shell", "touch " + STOP_FILE], capture_output=True, timeout=20,
                           stdin=subprocess.DEVNULL)
        except (OSError, subprocess.SubprocessError):
            pass
        recorder.stop()
    return path


def record_measure(adb_argv, path, seconds, note, logcat=True, sender=None, interval=0.5, ready=None):
    """A short recording for a measurement: keys, frames (and logcat), Kodi's pid before and after.
    `ready` is called once the streams run (the prompt goes then); `sender`, when given, then sends
    keys itself (it writes N lines)."""
    recorder = Recorder(adb_argv, path)
    recorder.write("P", "{} before".format(adb_text(adb_argv, PID_COMMAND).strip() or "none"))
    streams = [("K", KEYS_COMMAND, keep_key_line)]
    if logcat:
        streams.append(("A", LOGCAT_COMMAND, None))
    recorder.start(streams, frames_script(interval, int((seconds + 1) / interval) + 4))
    time.sleep(1.0)  # the streams start
    recorder.write("N", note)
    if ready:
        ready()
    try:
        if sender:
            sender(recorder)
        end = time.time() + seconds
        while time.time() < end:
            time.sleep(0.2)
    finally:
        time.sleep(interval * 2)  # the last poll
        recorder.write("P", "{} after".format(adb_text(adb_argv, PID_COMMAND).strip() or "none"))
        recorder.stop()
    return path


def clock_sample(adb_argv, samples=5):
    """This computer's time minus the TV's boottime (the fastest of a few /proc/uptime round trips,
    taken at its midpoint), and the TV's boottime minus its monotonic clock (one gfxinfo header,
    which prints both at once). Only keys sent from here need it."""
    best = None
    for _ in range(samples):
        before = time.time()
        text = adb_text(adb_argv, UPTIME_COMMAND)
        after = time.time()
        try:
            boot = float(text.split()[0])
        except (IndexError, ValueError):
            continue
        rtt = after - before
        if best is None or rtt < best[1]:
            best = ((before + after) / 2 - boot, rtt)
    match = re.search(r"Uptime:\s*(\d+)\s+Realtime:\s*(\d+)", adb_text(adb_argv, GFX_UPTIME_COMMAND))
    boot_minus_mono = (int(match.group(2)) - int(match.group(1))) / 1000.0 if match else 0.0
    if best is None:
        return None
    return best[0], boot_minus_mono, best[1]


# ----- reading a recording ------------------------------------------------------------------------

KEY_LINE = re.compile(r"\[\s*(\d+)\.(\d+)\]\s+(?:\S+:\s+)?EV_KEY\s+(\S+)\s+(\S+)")


class Key(object):
    __slots__ = ("host", "mono", "name", "sent")

    def __init__(self, host, mono, name, sent=False):
        self.host, self.mono, self.name, self.sent = host, mono, name, sent

    def __repr__(self):
        return "Key({!r}, {:.3f}, {:.6f})".format(self.name, self.host, self.mono)


def parse_key(text):
    """A getevent -lt line -> (monotonic seconds, key name, value), or None. The value is DOWN, UP or
    REPEAT with labels (hex 00000001 for down without them)."""
    match = KEY_LINE.search(text)
    if not match:
        return None
    return int(match.group(1)) + int(match.group(2)) / 1e6, match.group(3), match.group(4)


def is_down(value):
    return value == "DOWN" or value.lstrip("0") == "1"


class Recording(object):
    def __init__(self):
        self.keys, self.frames, self.polls, self.counters = [], [], [], []
        self.logs, self.logcat, self.notes, self.pids, self.clock = [], [], [], [], []
        self.layers, self.errors = [], []
        self.lost = 0
        self.start = self.end = None


def read_recording(path):
    """Parse a recording (see the module's docstring)."""
    rec = Recording()
    current = {}
    frames = set()
    for raw in Path(path).read_text(encoding="utf-8", errors="replace").splitlines():
        kind, _, rest = raw.partition(" ")
        stamp, _, text = rest.partition(" ")
        try:
            at = float(stamp)
        except ValueError:
            continue
        rec.start = at if rec.start is None else min(rec.start, at)
        rec.end = at if rec.end is None else max(rec.end, at)
        if kind == "C":
            current = counter_line(rec, current, at, text)
        elif kind == "K":
            parsed = parse_key(text)
            if parsed and is_down(parsed[2]):
                rec.keys.append(Key(at, parsed[0], parsed[1]))
            elif not parsed and ("ermission" in text or "could not" in text):
                rec.errors.append(text)
        elif kind == "R":
            stamps = [int(v) / 1e9 for v in text.split() if v.isdigit()]
            if stamps:
                frames.update(stamps)
                rec.polls.append((at, max(stamps)))
        elif kind == "Y":
            rec.layers.append((at, text))
        elif kind == "W":
            rec.lost += 1
        elif kind == "L":
            rec.logs.append((at, text))
        elif kind == "A":
            rec.logcat.append((at, text))
        elif kind == "N":
            rec.notes.append((at, text))
        elif kind == "P":
            value, _, label = text.partition(" ")
            rec.pids.append((at, None if value == "none" else value, label))
        elif kind == "S":
            parts = text.split()
            if len(parts) >= 2:
                rec.clock.append((at, float(parts[0]), float(parts[1])))
    if current:
        rec.counters.append(current)
    rec.frames = sorted(frames)
    rec.keys.sort(key=lambda key: key.host)
    if rec.clock:
        _, boot_offset, boot_minus_mono = rec.clock[-1]
        for at, note in rec.notes:
            if note.startswith("sent "):
                rec.keys.append(Key(at, at - boot_offset - boot_minus_mono, note.split()[1], sent=True))
        rec.keys.sort(key=lambda key: key.host)
    return rec


def counter_line(rec, current, at, text):
    tag, _, body = text.partition(" ")
    if tag == "S":
        if current:
            rec.counters.append(current)
        fields = body.split()
        current = {"at": at}
        if len(fields) >= 8 and fields[1] != "none":
            try:
                current.update(pid=fields[1], cpu=int(fields[2]) + int(fields[3]), majflt=int(fields[4]),
                               minflt=int(fields[5]), rss=int(fields[6]) * 4 // 1024, threads=int(fields[7]))
            except ValueError:
                pass
    elif tag == "V":
        for name, value in re.findall(r"(\w+) (\d+)", body):
            current[name] = int(value)
    elif tag == "M":
        for name, value in re.findall(r"(\w+): (\d+)", body):
            current[name] = int(value)
    elif tag == "F":
        current["freqs"] = [int(v) for v in body.split() if v.isdigit()]
    elif tag == "G":
        current["gpu"] = [int(v) for v in body.split() if v.isdigit()]
    return current


# ----- the maths ----------------------------------------------------------------------------------

def between(frames, start, end):
    """The frames (sorted) in [start, end)."""
    return frames[bisect.bisect_left(frames, start):bisect.bisect_left(frames, end)]


def gaps_ms(frames):
    return [round((b - a) * 1000, 1) for a, b in zip(frames, frames[1:])]


def percentile(values, pct):
    """Nearest rank: the smallest value with at least pct % of them at or below it."""
    if not values:
        return None
    ordered = sorted(values)
    return ordered[max(0, int(math.ceil(pct / 100.0 * len(ordered))) - 1)]


def key_windows(keys, frames, until=None):
    """Each key's response: its first frame (ms; None when nothing came within WAIT_S), whether the
    screen was already moving (a frame in the QUIET_S before it), and the frame gaps inside its
    window (LEAD_S before it to the next key, CAP_S at most, `until` at most)."""
    rows = []
    for index, key in enumerate(keys):
        end = key.mono + CAP_S
        if index + 1 < len(keys):
            end = min(end, keys[index + 1].mono)
        if until is not None:
            end = min(end, until)
        window = between(frames, key.mono - LEAD_S, end)
        after = bisect.bisect_right(frames, key.mono)
        first = None
        if after < len(frames) and frames[after] - key.mono <= WAIT_S:
            first = round((frames[after] - key.mono) * 1000, 1)
        busy = bool(between(frames, key.mono - QUIET_S, key.mono))
        gaps = gaps_ms(window)
        rows.append({"key": key, "first_ms": first, "busy": busy, "frames": len(window), "gaps": gaps,
                     "longest": max(gaps) if gaps else None})
    return rows


def latency_summary(rows):
    counted = [row["first_ms"] for row in rows if not row["busy"] and row["first_ms"] is not None]
    return {
        "n": len(counted),
        "p50": percentile(counted, 50),
        "p95": percentile(counted, 95),
        "max": max(counted) if counted else None,
        "busy": sum(1 for row in rows if row["busy"]),
        "silent": sum(1 for row in rows if not row["busy"] and row["first_ms"] is None),
        "pass": None if not counted else percentile(counted, 95) < LATENCY_MS,
    }


def idle_returns(keys, minutes=IDLE_MINUTES, start=None):
    """[(index, idle seconds)] for each key that came after `minutes` without one (this computer's
    clock, which keeps counting while the TV sleeps). The first key counts too when the recording
    (from `start`) ran that long before it: the probe is started, the TV left still, then a key."""
    found = []
    for index, key in enumerate(keys):
        previous = keys[index - 1].host if index else start
        if previous is not None and key.host - previous >= minutes * 60:
            found.append((index, key.host - previous))
    return found


def after_idle(keys, frames, index, span=AFTER_IDLE_S):
    """The first `span` s after keys[index]: every key in it, their windows cut at its end, and the
    pass mark (no frame gap over GAP_MS)."""
    start = keys[index].mono
    inside = [key for key in keys[index:] if key.mono < start + span]
    rows = key_windows(inside, frames, until=start + span)
    gaps = [gap for row in rows for gap in row["gaps"]]
    over = sorted((gap for gap in gaps if gap > GAP_MS), reverse=True)
    return {"keys": len(inside), "frames": len(between(frames, start, start + span)), "gaps": len(gaps),
            "longest": max(gaps) if gaps else None, "over": over, "first_ms": rows[0]["first_ms"] if rows else None,
            "pass": not over, "rows": rows}


def per_second(counters):
    """This computer's second -> counter deltas over the second before it."""
    rows = {}
    for a, b in zip(counters, counters[1:]):
        if "cpu" not in a or "cpu" not in b or a.get("pid") != b.get("pid"):
            continue
        span = max(0.2, b["at"] - a["at"])
        rows[int(b["at"])] = {
            "cpu": (b["cpu"] - a["cpu"]) / span,  # ticks of 10 ms a second = % of one core
            "majflt": (b["majflt"] - a["majflt"]) / span,
            "swapin": (b.get("pswpin", 0) - a.get("pswpin", 0)) / span,
            "refault": ((b.get("workingset_refault_file", 0) - a.get("workingset_refault_file", 0))
                        + (b.get("workingset_refault_anon", 0) - a.get("workingset_refault_anon", 0))) / span,
            "freq": max(b.get("freqs") or [0]) // 1000,
            "freqmin": min(b.get("freqs") or [0]) // 1000,
            "gpu": max(b.get("gpu") or [0]) // 1000000,
            "avail": b.get("MemAvailable", 0) // 1024,
            "rss": b.get("rss", 0),
        }
    return rows


def cpu_from_samples(text):
    """'<boottime> <utime> <stime>' lines, a second apart -> Kodi's CPU (% of one core) per second."""
    samples = []
    for line in text.splitlines():
        parts = line.split()
        if len(parts) == 3:
            try:
                samples.append((float(parts[0]), int(parts[1]) + int(parts[2])))
            except ValueError:
                continue
    return [round((b[1] - a[1]) / max(0.2, b[0] - a[0]), 1) for a, b in zip(samples, samples[1:])]


SECRETS = re.compile(r"(https?://\S+|(?:api_key|token|X-Emby-Token|X-MediaBrowser-Token|Token)=\S+)", re.I)


def scrub(text):
    """A log line safe to print: no addresses, no tokens."""
    return SECRETS.sub("<…>", text)


def hhmmss(at):
    return time.strftime("%H:%M:%S", time.localtime(at))


# ----- the probe's report --------------------------------------------------------------------------

def probe_summary(rec, idle_minutes=IDLE_MINUTES):
    rows = key_windows(rec.keys, rec.frames)
    returns = [(index, idle, after_idle(rec.keys, rec.frames, index)) for index, idle in
               idle_returns(rec.keys, idle_minutes, rec.start)]
    return {"latency": latency_summary(rows), "returns": returns, "rows": rows}


def probe_report(path, idle_minutes=IDLE_MINUTES, out=print):
    rec = read_recording(path)
    summary = probe_summary(rec, idle_minutes)
    span = (rec.end - rec.start) if rec.start is not None else 0
    out("Grabación {}: {} min, {} muestras, {} teclas, {} fotogramas, {} líneas del log de Kodi.".format(
        Path(path).name, int(span // 60), len(rec.counters), len(rec.keys), len(rec.frames), len(rec.logs)))
    if rec.errors:
        out("  getevent no pudo leer alguna entrada: " + scrub(rec.errors[0])[:120])
    if not rec.keys:
        out("  Ninguna tecla: sin teclas no hay vueltas ni respuestas que medir.")
    if rec.lost:
        out("  Aviso: {} sondeos perdieron fotogramas (SurfaceFlinger guarda {}).".format(rec.lost, RING))
    out("")
    if not summary["returns"]:
        out("Vueltas tras {} min o más sin tocar: ninguna. Deja la tele quieta ese tiempo y pulsa unas teclas.".format(
            idle_minutes))
    for index, idle, result in summary["returns"]:
        key = rec.keys[index]
        verdict = "CUMPLE" if result["pass"] else "NO CUMPLE"
        longest = "{:.0f} ms".format(result["longest"]) if result["longest"] is not None else "sin huecos"
        out("Vuelta a las {} tras {:.0f} min ({}): hueco máximo {} en los primeros {:.0f} s -> {} (máx. {} ms)".format(
            hhmmss(key.host), idle / 60, key.name, longest, AFTER_IDLE_S, verdict, GAP_MS))
        if result["over"]:
            out("  {} huecos de más de {} ms: {}".format(len(result["over"]), GAP_MS,
                                                        ", ".join("{:.0f}".format(g) for g in result["over"][:12])))
        first = result["first_ms"]
        out("  {} teclas en esos {:.0f} s; primera respuesta {}".format(
            result["keys"], AFTER_IDLE_S, "a los {:.0f} ms".format(first) if first is not None else "sin fotograma en 2 s"))
    latency = summary["latency"]
    out("")
    if latency["n"]:
        out("Tecla a fotograma ({} teclas con la pantalla quieta antes): mediana {:.0f} ms, p95 {:.0f} ms -> {} (p95 < {} ms)".format(
            latency["n"], latency["p50"], latency["p95"], "CUMPLE" if latency["pass"] else "NO CUMPLE", LATENCY_MS))
    else:
        out("Tecla a fotograma: ninguna tecla con la pantalla quieta antes y respuesta en 2 s.")
    if latency["busy"] or latency["silent"]:
        out("  No cuentan: {} con la pantalla ya en movimiento, {} sin ningún fotograma en 2 s.".format(
            latency["busy"], latency["silent"]))
    probe_details(rec, summary, out)
    return summary


def probe_details(rec, summary, out):
    """The seconds around each return, in English, as the scratch probe printed them."""
    seconds = per_second(rec.counters)
    for index, idle, result in summary["returns"]:
        key = rec.keys[index]
        out("\n=== {} {} after {:.0f} min idle ===".format(hhmmss(key.host), key.name, idle / 60))
        out("  s   keys frames gap>50 longest  cpu%  majflt/s swapin/s refault/s  MHz(max/min) gpu  availMB rssMB")
        for s in range(-3, 16):
            keys = sum(1 for k in rec.keys if key.mono + s <= k.mono < key.mono + s + 1)
            frames = between(rec.frames, key.mono + s, key.mono + s + 1)
            gaps = [g for g in gaps_ms(between(rec.frames, key.mono + s - 1, key.mono + s + 1))[-len(frames):]
                    if g < 1000] if frames else []
            row = seconds.get(int(key.host + s) + 1, {})
            out("  {:+3d}  {:3d}  {:4d}   {:3d}   {:>5}  {:5.0f} {:8.0f} {:8.0f} {:9.0f}  {:>5}/{:<5} {:>4} {:>7} {:>5}".format(
                s, keys, len(frames), sum(1 for g in gaps if g > GAP_MS), "{:.0f}".format(max(gaps)) if gaps else "-",
                row.get("cpu", float("nan")), row.get("majflt", float("nan")), row.get("swapin", float("nan")),
                row.get("refault", float("nan")), row.get("freq", "-"), row.get("freqmin", "-"), row.get("gpu", "-"),
                row.get("avail", "-"), row.get("rss", "-")))
        near = [(at, line) for at, line in rec.logs if key.host - 5 <= at < key.host + 15]
        for at, line in near[:25]:
            out("    log {:+5.1f}s {}".format(at - key.host, scrub(line)[:150]))
    busy = [b for a, b in zip(rec.keys, rec.keys[1:]) if b.host - a.host < 5]
    if busy and seconds:
        majflt = [seconds[int(k.host) + 1]["majflt"] for k in busy if int(k.host) + 1 in seconds]
        cpu = [seconds[int(k.host) + 1]["cpu"] for k in busy if int(k.host) + 1 in seconds]
        if majflt:
            out("\nwarm baseline ({} keys under 5 s apart): majflt/s median {:.0f}, cpu% median {:.0f}".format(
                len(busy), statistics.median(majflt), statistics.median(cpu)))


# ----- the measurements' results -------------------------------------------------------------------

def settle_after(frames, anchor, quiet=SETTLE_S, limit=12.0):
    """The last frame before the screen keeps still `quiet` s, from `anchor` on."""
    after = between(frames, anchor, anchor + limit)
    if not after:
        return None
    for a, b in zip(after, after[1:]):
        if b - a >= quiet:
            return a
    return after[-1]


COMPANION_ANSWERED = re.compile(r"Kodi answered after (\d+) ms")
COMPANION_SENT = re.compile(r"sent \[([^\]]*)\] after (\d+) ms")
RESUMED = re.compile(r"wm_set_resumed_activity: \[\d+,([^,\]]+)")
# The companion 0.8.0: Home taken inside Kodyfin (no cover, no Google TV), and a press's cover
INSIDE_HOME = re.compile(r"HOME in Kodyfin \(held (\d+) ms\): (.+?) (\d+) ms after the release")
INSIDE_HOME_FAILED = re.compile(r"HOME in Kodyfin \(held \d+ ms\): Kodi did not answer")
PRESS_COVER = re.compile(r"cover drawn \+(\d+) ms.*?cover down \+(\d+) ms \(([^)]*)\), (to Kodyfin's own entry|fade (\d+) ms)")


def pick_trigger(keys, kind):
    """The key the measurement times: the first Home press, or Back for the way out of Netflix,
    else the first key (home) or the last (netflix)."""
    wanted = HOME_KEYS + (BACK_KEYS if kind == "netflix" else ())
    named = [key for key in keys if key.name in wanted]
    if named:
        return named[0], len(named)
    if not keys:
        return None, 0
    return (keys[0] if kind == "home" else keys[-1]), 0


def return_result(rec, kind):
    """Home -> Inicio, or back from Netflix: the key, Kodi's first frame after it, the moment the
    screen settles (after the companion told Kodyfin to go to Inicio, when its log says so), the
    companion's own timings, and whether Kodi had to start again (a new pid)."""
    trigger, presses = pick_trigger(rec.keys, kind)
    pids = [pid for _, pid, _ in rec.pids]
    before = pids[0] if pids else None
    after = pids[-1] if len(pids) > 1 else None
    result = {"kind": kind, "key": trigger.name if trigger else None, "presses": presses,
              "pid_before": before, "pid_after": after, "cold": bool(after) and before != after}
    answered = [int(m.group(1)) for _, line in rec.logcat for m in [COMPANION_ANSWERED.search(line)] if m]
    sent = [(at, m.group(1), int(m.group(2))) for at, line in rec.logcat for m in [COMPANION_SENT.search(line)] if m]
    result["companion_answered_ms"] = answered[-1] if answered else None
    result["companion_sent_ms"] = sent[-1][2] if sent else None
    inside = [m for _, line in rec.logcat for m in [INSIDE_HOME.search(line)] if m]
    result["inside_ms"] = int(inside[-1].group(3)) if inside else None
    result["inside_failed"] = any(INSIDE_HOME_FAILED.search(line) for _, line in rec.logcat)
    covers = [m for _, line in rec.logcat for m in [PRESS_COVER.search(line)] if m]
    result["cover"] = ({"up_ms": int(covers[-1].group(1)), "down_ms": int(covers[-1].group(2)),
                        "entry": covers[-1].group(4).startswith("to Kodyfin")} if covers else None)
    if trigger is None:
        result["error"] = "no key"
        return result
    offset = trigger.host - trigger.mono  # this computer's clock minus the TV's, give or take the delivery
    result["resumed"] = [(round((at - offset - trigger.mono) * 1000), m.group(1)) for at, line in rec.logcat
                         for m in [RESUMED.search(line)] if m and at - offset >= trigger.mono - 0.5]
    after_key = bisect.bisect_right(rec.frames, trigger.mono)
    first = rec.frames[after_key] if after_key < len(rec.frames) else None
    if first is None or first - trigger.mono > 15:
        result["error"] = "no frame"
        return result
    anchor = first
    if sent:
        anchor = max(first, sent[-1][0] - offset)
    settle = settle_after(rec.frames, anchor)
    result["first_ms"] = round((first - trigger.mono) * 1000)
    result["settle_ms"] = round((settle - trigger.mono) * 1000) if settle else None
    flash = any("launcherx" in component for _, component in result["resumed"])
    result["flash"] = flash
    if kind == "netflix":
        limit = 8000 if result["cold"] else 1000
    else:
        limit = 1500 if flash else 1000
    result["limit_ms"] = limit
    result["pass"] = result["settle_ms"] is not None and result["settle_ms"] < limit
    return result


def jank_result(rec):
    rows = key_windows(rec.keys, rec.frames)
    gaps = [gap for row in rows for gap in row["gaps"]]
    over = sorted((gap for gap in gaps if gap > GAP_MS), reverse=True)
    return {"keys": len(rows), "sent": any(key.sent for key in rec.keys), "frames": sum(row["frames"] for row in rows),
            "gaps": len(gaps), "over": over, "longest": max(gaps) if gaps else None,
            "latency": latency_summary(rows), "rows": rows, "pass": not over}


def measure_report(path, kind, out=print):
    rec = read_recording(path)
    if kind in ("home", "netflix"):
        result = return_result(rec, kind)
        describe_return(result, out)
    else:
        result = jank_result(rec)
        describe_jank(result, out)
    return result


def describe_return(result, out):
    name = "Inicio" if result["kind"] == "home" else "Vuelta de Netflix"
    if result.get("error") == "no key":
        out("{}: no vi ninguna tecla del mando (getevent). Repite y pulsa la tecla durante la grabación.".format(name))
        return
    if result.get("error") == "no frame":
        out("{}: tras {} Kodi no dibujó nada en 15 s.".format(name, result["key"]))
        return
    verdict = "CUMPLE" if result["pass"] else "NO CUMPLE"
    out("{}: Kodi en pantalla a los {} ms, quieto a los {} ms -> {} (< {} ms{})".format(
        name, result["first_ms"], result["settle_ms"], verdict, result["limit_ms"],
        ", Kodi arrancó de cero" if result["cold"] else (", con el destello de Google TV" if result["flash"] else "")))
    if result["presses"] > 1:
        out("  Pulsaste {} {} veces: cuento desde la primera.".format(result["key"], result["presses"]))
    if result["companion_answered_ms"] is not None:
        out("  El companion: Kodi respondió a los {} ms; orden enviada a los {} ms (su propio log).".format(
            result["companion_answered_ms"], result["companion_sent_ms"]))
    if result.get("inside_ms") is not None:
        out("  Dentro de Kodyfin: el companion tomó Inicio y avisó a Kodyfin a los {} ms de soltarla; sin cortina "
            "ni Google TV.".format(result["inside_ms"]))
    if result.get("inside_failed"):
        out("  Dentro de Kodyfin: Kodi no respondió a tiempo y el companion dejó pasar el Inicio de Google TV.")
    if result.get("cover"):
        cover = result["cover"]
        out("  Cortina del companion (fondo de la página): de +{} ms a +{} ms, {}.".format(
            cover["up_ms"], cover["down_ms"], "y luego Inicio sube desde su propio fondo" if cover["entry"]
            else "con fundido"))
    if result.get("resumed"):
        out("  Ventanas: " + ", ".join("{} ({:+d} ms)".format(component.split("/")[0], at)
                                       for at, component in result["resumed"][:6]))


def describe_jank(result, out):
    latency = result["latency"]
    out("Paseo de {} teclas{}: {} huecos de más de {} ms{} -> {}".format(
        result["keys"], " enviadas desde aquí" if result["sent"] else "", len(result["over"]), GAP_MS,
        " ({})".format(", ".join("{:.0f}".format(g) for g in result["over"][:12])) if result["over"] else "",
        "CUMPLE" if result["pass"] else "NO CUMPLE"))
    if latency["n"]:
        out("  Tecla a fotograma: mediana {:.0f} ms, p95 {:.0f} ms{} -> {}".format(
            latency["p50"], latency["p95"], " (aprox.: teclas enviadas)" if result["sent"] else "",
            "CUMPLE" if latency["pass"] else "NO CUMPLE"))
    for row in result["rows"]:
        out("  {:16} primera {:>6} ms  {:3d} fotogramas  hueco máx. {:>5} ms{}".format(
            row["key"].name, "{:.0f}".format(row["first_ms"]) if row["first_ms"] is not None else "-", row["frames"],
            "{:.0f}".format(row["longest"]) if row["longest"] is not None else "-", "  (ya en movimiento)" if row["busy"] else ""))


# ----- command line --------------------------------------------------------------------------------

def main(argv=None):
    parser = argparse.ArgumentParser(description="The TV's frames, keys and counters (read only).")
    sub = parser.add_subparsers(dest="command", required=True)
    record = sub.add_parser("record")
    record.add_argument("log")
    record.add_argument("--hours", type=float, default=8)
    record.add_argument("--stop-file")
    report = sub.add_parser("report")
    report.add_argument("log")
    report.add_argument("--idle", type=float, default=IDLE_MINUTES)
    again = sub.add_parser("measure-report")
    again.add_argument("log")
    again.add_argument("kind", choices=("home", "netflix", "jank"))
    args = parser.parse_args(argv)
    if args.command == "record":
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        import tvnight  # noqa: E402  the TV's address and adb, never printed
        record_probe(tvnight.adb_argv(), args.log, args.hours, args.stop_file)
    elif args.command == "report":
        probe_report(args.log, args.idle)
    else:
        measure_report(args.log, args.kind)


if __name__ == "__main__":
    for _stream in (sys.stdout, sys.stderr):
        if hasattr(_stream, "reconfigure"):
            _stream.reconfigure(encoding="utf-8", errors="replace")
    main()
