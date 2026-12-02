"""The service's own record of what plays (Kodyfin Wrapped, kodyfin.wrapped).

Jellyfin keeps one date per title, its last play, and Trakt what was scrobbled to it; from December 2026
the service notes each play of a server title itself, so the summaries of the months after are exact: its
start, its stop and the minutes it was watched, pauses left out (a seek counts as the time it took). One JSON
object a line in service.kodyfin's profile (FILENAME): {"id": Jellyfin's item id, "start", "stop": epoch
seconds, "minutes"}. A line is added as each play ends; lines older than KEEP_DAYS go as the daily work
reads the file. Nothing in it leaves the device.

No Kodi imports: the service ticks a Tracker with what plays and appends what it returns.
"""

import json
import os

FILENAME = "playlog.jsonl"
# What the skips saved, beside it: {"at": epoch seconds, "kind": "skip" (an intro or a recap jumped, a jump
# back taking its time off), "credits" (the next episode started over them) or "filler" (episodes passed
# over), "seconds", "episodes"}
SAVINGS = "savings.jsonl"
KEEP_DAYS = 400  # a year's summary and the month before it
LEAST = 60.0  # seconds watched below which a play is not noted (a file opened by mistake, a peek)
STEP_MOST = 5.0  # seconds one look may add: a device asleep or a frozen Kodi between two looks adds no more


class Tracker(object):
    """What plays now. tick() at each look of the service's loop; stop() when playback ends."""

    def __init__(self):
        self.item = None
        self.start = self.stop_at = self.last = None
        self.seconds = 0.0

    def tick(self, item_id, playing, wall, clock):
        """item_id: the server's item JellyCon plays (None: nothing of the server's); playing: it plays,
        not paused; wall: epoch seconds; clock: monotonic seconds. Returns the entry of the play another
        title ended, or None."""
        done = None
        if item_id != self.item:
            done = self.stop()
            if item_id:
                self.item, self.start = item_id, wall
        if self.item:
            if playing and self.last is not None:
                self.seconds += max(0.0, min(STEP_MOST, clock - self.last))
            self.last = clock
            self.stop_at = wall
        return done

    def stop(self):
        """The play ends: its entry, or None (nothing played, or too little)."""
        entry = None
        if self.item and self.seconds >= LEAST:
            entry = {"id": self.item, "start": int(self.start), "stop": int(self.stop_at or self.start),
                     "minutes": round(self.seconds / 60.0, 1)}
        self.item = None
        self.start = self.stop_at = self.last = None
        self.seconds = 0.0
        return entry


def append(path, entry):
    """Adds an entry as a line of its own."""
    if not entry:
        return
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "a", encoding="utf-8") as log:
        log.write(json.dumps(entry, separators=(",", ":")) + "\n")


def valid(entry):
    return (isinstance(entry, dict) and isinstance(entry.get("id"), str) and entry["id"]
            and all(isinstance(entry.get(name), (int, float)) and not isinstance(entry.get(name), bool)
                    for name in ("start", "stop", "minutes")))


def saving(entry):
    return (isinstance(entry, dict) and entry.get("kind") in ("skip", "credits", "filler")
            and all(isinstance(entry.get(name), (int, float)) and not isinstance(entry.get(name), bool)
                    for name in ("at", "seconds")))


def read_savings(path, since=None, until=None):
    """The savings noted from since to before until (epoch seconds), oldest first."""
    return read(path, since, until, key="at", check=saving)


def read(path, since=None, until=None, key="start", check=valid):
    """The entries whose play started from since to before until (epoch seconds), oldest first; a line
    that cannot be read is passed over."""
    found = []
    try:
        with open(path, encoding="utf-8") as log:
            lines = log.readlines()
    except OSError:
        return found
    for line in lines:
        try:
            entry = json.loads(line)
        except ValueError:
            continue
        if not check(entry):
            continue
        if (since is not None and entry[key] < since) or (until is not None and entry[key] >= until):
            continue
        found.append(entry)
    return sorted(found, key=lambda entry: entry[key])


def prune(path, now, keep_days=KEEP_DAYS, key="start", check=valid):
    """Drops the entries older than keep_days, rewriting the file only when one goes. Returns how many went."""
    kept = read(path, since=now - keep_days * 86400, key=key, check=check)
    try:
        with open(path, encoding="utf-8") as log:
            before = sum(1 for line in log if line.strip())
    except OSError:
        return 0
    if before == len(kept):
        return 0
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as log:
        for entry in kept:
            log.write(json.dumps(entry, separators=(",", ":")) + "\n")
    os.replace(temporary, path)
    return before - len(kept)
