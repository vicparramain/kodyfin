"""What a series plays with: the tracks picked in one of its episodes and both delays, so the
next episodes start the same way (spec: Playback service).

Kodi keeps such choices per file, and JellyCon's stream URLs change on every play, so Kodi
forgets them; the service keeps them per series here, in a JSON file of its profile, and applies
them when an episode starts. Pure: streams are the dicts Kodi's JSON-RPC Player.GetProperties
gives (tracks.py).

A series' entry: audio and subtitles (what was picked, described so that the same track is
found in the next episode, where its index may differ), audio_delay and subtitle_delay in
seconds, remember (the panel's Recordar para esta serie, on unless turned off) and at (when it
last changed, to keep the newest series only).
"""

import json
import os
import time

from .tracks import is_forced, language_key

KEEP = 300  # series; the oldest beyond go


def audio_choice(stream, streams=()):
    """An audio track as it is remembered: its language and what tells it from its siblings, and
    its place among the episode's tracks (streams), for a track without a language."""
    stream = stream or {}
    indexes = [other.get("index") for other in streams or []]
    return {"language": _language(stream), "name": stream.get("name") or "",
            "channels": stream.get("channels") or 0, "codec": stream.get("codec") or "",
            "impaired": bool(stream.get("isimpaired")), "original": bool(stream.get("isoriginal")),
            "position": indexes.index(stream.get("index")) if stream.get("index") in indexes else None,
            "count": len(indexes)}


def subtitle_choice(stream, enabled):
    """Subtitles as they are remembered: off, or a track by language and kind."""
    if not stream or not enabled:
        return {"off": True}
    return {"language": _language(stream), "name": stream.get("name") or "", "forced": is_forced(stream),
            "impaired": bool(stream.get("isimpaired"))}


def _language(stream):
    """A known language as its key ('spanish'), else Kodi's code as it came ('und' stays '')."""
    code = (stream.get("language") or "").strip().lower()
    return language_key(code) or ("" if code in ("und", "unk", "") else code)


def match_audio(choice, streams):
    """Kodi's index of the track that matches a remembered one, or None. The language must
    match; then the same kind (audio description, original), layout, codec and title win. A
    track with no language is found by its place when the episode has as many tracks."""
    if not choice or not streams:
        return None
    if not choice.get("language"):
        position = choice.get("position")
        if position is not None and choice.get("count") == len(streams) and 0 <= position < len(streams):
            return streams[position].get("index")
        return None
    same = [stream for stream in streams if _language(stream) == choice["language"]]
    if not same:
        return None

    def score(stream):
        return (8 * (bool(stream.get("isimpaired")) == choice.get("impaired", False))
                + 4 * (bool(stream.get("isoriginal")) == choice.get("original", False))
                + 2 * ((stream.get("channels") or 0) == choice.get("channels"))
                + ((stream.get("codec") or "") == choice.get("codec"))
                + ((stream.get("name") or "") == choice.get("name")))

    return max(same, key=score).get("index")


def match_subtitles(choice, streams):
    """(enable, index) for a remembered subtitle choice: (False, None) for off, a track of the
    same language and kind (forced or full), or None when this episode has none such."""
    if not choice:
        return None
    if choice.get("off"):
        return False, None
    same = [stream for stream in streams or [] if _language(stream) == choice.get("language")
            and is_forced(stream) == choice.get("forced", False)]
    if not same:
        return None

    def score(stream):
        return (2 * (bool(stream.get("isimpaired")) == choice.get("impaired", False))
                + ((stream.get("name") or "") == choice.get("name")))

    return True, max(same, key=score).get("index")


class Memory(object):
    """The JSON file of every series' choices. Reads once, writes on each change (rare: a pick)."""

    def __init__(self, path, keep=KEEP):
        self.path = path
        self.keep = keep
        self.series = None

    def _load(self):
        if self.series is None:
            try:
                with open(self.path, encoding="utf-8") as stored:
                    self.series = json.load(stored).get("series") or {}
            except (OSError, ValueError, AttributeError):
                self.series = {}
        return self.series

    def get(self, series_id):
        """The series' entry ({} when nothing is kept)."""
        return dict(self._load().get(series_id) or {}) if series_id else {}

    def remembers(self, series_id):
        return self.get(series_id).get("remember", True)

    def update(self, series_id, **fields):
        """Change some of a series' fields (None removes one) and save."""
        if not series_id:
            return
        series = self._load()
        entry = dict(series.pop(series_id, None) or {})
        for key, value in fields.items():
            if value is None:
                entry.pop(key, None)
            else:
                entry[key] = value
        entry["at"] = int(time.time())
        series[series_id] = entry
        if len(series) > self.keep:
            for old in sorted(series, key=lambda key: series[key].get("at", 0))[:len(series) - self.keep]:
                del series[old]
        self._save()

    def forget(self, series_id):
        """Recordar para esta serie turned off: the choices go, the switch stays off."""
        if series_id:
            self._load()[series_id] = {"remember": False, "at": int(time.time())}
            self._save()

    def _save(self):
        folder = os.path.dirname(self.path)
        if folder:
            os.makedirs(folder, exist_ok=True)
        temporary = self.path + ".tmp"
        with open(temporary, "w", encoding="utf-8") as stored:
            json.dump({"series": self.series}, stored)
        os.replace(temporary, self.path)
