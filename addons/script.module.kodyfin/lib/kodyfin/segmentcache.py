"""The segment sources' answers, kept beside the server index (segments.json in the plugin's
profile) by item and file length: found 30 days, nothing found 3 days, a failure an hour, so a
database that is down only means fewer marks for a while, and nothing is asked twice. Each file
of an item (its versions, which share its id) keeps its own, under "<item id>@<seconds>".

Every source is kept the same way, the server's own (its media segments and the file's
chapters, which come with the item) too: the next episode's marks are found while the one before
it plays, and the series' other episodes say where their credits start. Pure: plain files, no Kodi.
"""

import json
import os
import threading
import time

from . import segments

FILENAME = "segments.json"
VERSION = 2
KEEP = {"found": 30 * 86400, "none": 3 * 86400, "failed": 3600}
SAME_FILE = 3.0  # s: answers for a file this close in length are the same file's
MOST = 3000  # items kept, the newest


class Cache(object):
    """Thread-safe: the look-ups of what plays and of the next episode may run together."""

    def __init__(self, path, clock=time.time):
        self.path = path
        self.clock = clock
        self.lock = threading.Lock()
        self.items = None
        self.stamp = None  # the file's time when last read or written

    def _stamp(self):
        try:
            return os.path.getmtime(self.path)
        except OSError:
            return None

    def _load(self):
        """The kept answers, read again when the file changed under us (the dev tools plant some)."""
        if self.items is not None and self._stamp() == self.stamp:
            return
        try:
            with open(self.path, encoding="utf-8") as stored:
                data = json.load(stored)
        except (OSError, ValueError):
            data = None
        ok = isinstance(data, dict) and data.get("version") == VERSION and isinstance(data.get("items"), dict)
        self.items = data["items"] if ok else (self.items or {})
        self.stamp = self._stamp()

    def _fresh(self, answer):
        return (isinstance(answer, dict) and answer.get("state") in KEEP
                and self.clock() - (answer.get("at") or 0) < KEEP[answer["state"]])

    def _key(self, item_id, length):
        """The key this item's file of `length` seconds is kept under: one within 3 s of it, else
        a new one."""
        whole = int(round(length))
        near = [key for key in ("{}@{}".format(item_id, whole + step) for step in range(-3, 4))
                if key in self.items and abs((self.items[key].get("length") or 0) - length) <= SAME_FILE]
        return min(near, key=lambda key: abs(self.items[key]["length"] - length)) if near else "{}@{}".format(
            item_id, whole)

    def answers(self, item_id, length):
        """{source: (state, data)} still fresh for this item's file of `length` seconds."""
        with self.lock:
            self._load()
            entry = self.items.get(self._key(item_id, length))
            if not entry:
                return {}
            return {source: (answer["state"], answer.get("data"))
                    for source, answer in (entry.get("answers") or {}).items() if self._fresh(answer)}

    def put(self, item_id, length, source, state, data=None, series=None):
        """One source's answer for an item's file."""
        with self.lock:
            self._load()
            key = self._key(item_id, length)
            entry = self.items.get(key)
            if not entry:
                entry = self.items[key] = {"length": round(length, 3), "answers": {}}
            if series:
                entry["series"] = series
            entry["at"] = self.clock()
            entry["answers"][source] = {"state": state, "at": self.clock(),
                                        **({"data": data} if data is not None else {})}

    def series_distances(self, series_id, exclude=None):
        """How far from the end the credits start in the series' other episodes kept here
        (seconds), from their own sources: the series rule's input (segments.from_series)."""
        with self.lock:
            self._load()
            others = [(entry.get("length") or 0, dict(entry.get("answers") or {}))
                      for key, entry in self.items.items()
                      if entry.get("series") == series_id and key.partition("@")[0] != exclude]
        found = []
        for length, answers in others:
            fresh = {source: (answer.get("state"), answer.get("data")) for source, answer in answers.items()
                     if self._fresh(answer)}
            distance = segments.credits_distance(plan_from(fresh, length))
            if distance:
                found.append(distance)
        return found

    def save(self):
        """Write what is kept, the expired answers and the oldest items left out."""
        with self.lock:
            self._load()
            for key in list(self.items):
                entry = self.items[key]
                entry["answers"] = {source: answer for source, answer in (entry.get("answers") or {}).items()
                                    if self._fresh(answer)}
                if not entry["answers"]:
                    del self.items[key]
            if len(self.items) > MOST:
                newest = sorted(self.items, key=lambda key: self.items[key].get("at") or 0)[-MOST:]
                self.items = {key: self.items[key] for key in newest}
            text = json.dumps({"version": VERSION, "items": self.items}, separators=(",", ":"))
            try:  # within the lock, so no look meanwhile takes the new file for someone else's
                os.makedirs(os.path.dirname(self.path) or ".", exist_ok=True)
                with open(self.path + ".tmp", "w", encoding="utf-8") as stored:
                    stored.write(text)
                os.replace(self.path + ".tmp", self.path)
                self.stamp = self._stamp()
            except OSError:
                pass


def credits_start(cache, item):
    """Where a Jellyfin item's credits start (seconds) by the marks kept here, a series' other
    episodes included, or None: Seguir viendo tells a title stopped in its credits from a rewatch so.
    Its file is taken as long as the server says (RunTimeTicks)."""
    length = (item.get("RunTimeTicks") or 0) / float(segments.TICKS_PER_SECOND)
    if not length or not item.get("Id"):
        return None
    series = item.get("SeriesId") if item.get("Type") == "Episode" else None
    distances = cache.series_distances(series, exclude=item["Id"]) if series else None
    credits = plan_from(cache.answers(item["Id"], length), length, distances).marks.get("credits")
    return credits.start if credits else None


def plan_from(answers, length, series_distances=None):
    """The plan from the answers kept for a file ({source: (state, data)}), with the series'
    credits as a last source when given."""
    candidates, scene = [], None
    for source, (state, data) in (answers or {}).items():
        if state != "found":
            continue
        if source == "jellyfin":
            candidates += segments.from_jellyfin(data)
        elif source == "chapters":
            candidates += segments.from_chapters(data, length)
        elif source == "theintrodb":
            candidates += segments.from_theintrodb(data, length)
        elif source == "introdb":
            candidates += segments.from_introdb(data)
            scene = segments.introdb_scene(data)
        elif source == "aniskip":
            candidates += segments.from_aniskip(data, length)
    guessed = segments.from_series(series_distances, length) if series_distances else None
    if guessed:
        candidates.append(guessed)
    return segments.plan(candidates, length, scene=scene)
