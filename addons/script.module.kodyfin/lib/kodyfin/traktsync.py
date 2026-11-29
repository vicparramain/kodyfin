"""What kodyfin tells Trakt, and when, worked out without Kodi (spec: Playback service, Trakt).

- Scrobble: one playback's events, from the service's ticks: start once the item is known and
  plays, pause, start again after a pause or a seek, and stop with the progress when it ends
  (Trakt adds a play past 80 %). Only what JellyCon plays from the server comes this far.
- Ledger: what kodyfin itself told Trakt was watched, or brought from Trakt, by title, under
  every key the title goes by: a scrobble from its start to its stop, a play the catch-up sent or
  the import marked at its date. A play is never sent twice, and an imported one never goes back.
- Watched: what Trakt already has, from its own watched lists (films, shows, and episodes by their
  own ids, whatever their numbering), refreshed when its last_activities say they changed. The
  catch-up checks it as well as the ledger, so a second Kodi (the computer), another app's
  scrobbles or the user's own entries are never sent again.
- The catch-up: Jellyfin's played films and episodes (minDateLastSavedForUser, since the last
  one) as plays, one per title however many copies the server keeps (Trakt knows a title by its
  ids, which copies share), each at its date (UserData.LastPlayedDate); those Trakt lacks go in
  small batches.
- Ratings for the taste profile: Trakt's ratings, kept small for the daily rows.

Only Jellyfin to Trakt: nothing here writes to Jellyfin.
"""

import calendar
import time
import urllib.parse
from collections import namedtuple

from . import trakt
from .serverindex import parse

SEEK = 30.0  # s off where playback should be: a seek, which Trakt hears as a new start
RESTART = 10.0  # s at least between two starts for seeks
STOP_FLOOR = 1.0  # percent: Trakt refuses a stop under it (422)
SLACK = 2 * 3600  # s: a play this close to one Trakt or the ledger has is the same play
KEEP = 4  # spans the ledger keeps per title, the newest
BATCH = 50  # plays per request of the catch-up
OVERLAP = 86400  # s: each catch-up looks a day further back than the last one began

# One of a playback's events: action "start", "pause" or "stop"; began and ended (epoch seconds) on a
# stop, for the ledger
Event = namedtuple("Event", "action ref progress began ended")

# A play the catch-up may send: the title's key and every key it goes by, what Trakt knows it by
# (trakt.media), and when it was watched (epoch seconds)
Play = namedtuple("Play", "key keys ref when")


def epoch(value):
    """A date of Jellyfin's or Trakt's ("2026-11-29T18:21:00.0000000Z") as epoch seconds, or None."""
    moment = parse(value)
    return calendar.timegm(moment.timetuple()) if moment else None


def same_server(playing_file, server_url):
    """The file Kodi plays streams from the Jellyfin server (JellyCon's play URL: same scheme's
    host and port as the plugin's server_url), rather than a local file or another host."""
    if not server_url or not playing_file:
        return False
    ports = {"http": 80, "https": 443}
    try:
        playing, home = urllib.parse.urlsplit(playing_file), urllib.parse.urlsplit(server_url)
        if playing.scheme not in ports or not playing.hostname:
            return False
        return (playing.hostname, playing.port or ports[playing.scheme]) == (
            home.hostname, home.port or ports.get(home.scheme, 0))
    except ValueError:
        return False


# ----- scrobbles --------------------------------------------------------------------------------

class Scrobble(object):
    """One playback after another, as Trakt hears them. tick() twice a second, stop() when
    nothing plays; both return the Events to send, in order."""

    def __init__(self):
        self._reset(None, None)

    def _reset(self, key, wall):
        self.key = key
        self.ref = None
        self.sent = None  # the last told: "start" or "pause"; None before the first start
        self.position = 0.0
        self.total = 0.0
        self.checked = None  # the monotonic clock at the last position read
        self.began = wall  # epoch seconds this item started playing
        self.last_start = None
        self.restart = False  # a seek too soon after a start: the start goes once RESTART passed

    def progress(self):
        return 100.0 * min(self.position, self.total) / self.total if self.total > 0 else 0.0

    def tick(self, key, ref, paused, position, total, now, wall):
        """key: the item JellyCon plays from the server (its id), None for anything else; ref:
        what Trakt knows it by (trakt.media), None until the look-up found it; paused; position
        and total in seconds; now: a monotonic clock; wall: epoch seconds."""
        events = []
        if key != self.key:
            events += self.stop(wall)
            self._reset(key, wall)
        if key is None:
            return events
        if ref and self.ref is None:
            self.ref = ref
        playing = self.sent == "start" and self.checked is not None
        jumped = playing and abs(position - (self.position + now - self.checked)) > SEEK
        self.position, self.checked = position, now
        if total:
            self.total = total
        if not self.ref or not self.total:
            return events
        if paused:
            if self.sent == "start":
                self.sent = "pause"
                events.append(Event("pause", self.ref, self.progress(), None, None))
            return events
        self.restart = self.restart or jumped
        if self.sent != "start" or (self.restart and now - self.last_start >= RESTART):
            self.sent, self.last_start, self.restart = "start", now, False
            events.append(Event("start", self.ref, self.progress(), None, None))
        return events

    def stop(self, wall):
        """The item stopped, or another took its place: a stop with the last progress, which Trakt
        counts as watched past 80 % and as a pause below. None under 1 %, which Trakt refuses."""
        ref, progress = self.ref, self.progress()
        self.key = self.ref = None
        if not ref or progress < STOP_FLOOR:
            return []
        return [Event("stop", ref, progress, self.began, wall)]


# ----- what kodyfin sent: the ledger ---------------------------------------------------------------

class Ledger(object):
    """The plays kodyfin told Trakt about, by title: {key: [[from, to], ...]} in epoch seconds."""

    def __init__(self, data=None):
        self.plays = {}
        for key, spans in (data or {}).items():
            kept = [[int(span[0]), int(span[1])] for span in spans or () if isinstance(span, list) and len(span) == 2]
            if kept:
                self.plays[str(key)] = kept

    def covers(self, keys, when, slack=SLACK):
        """A play of the title (under any of its keys) close enough to when."""
        for key in keys:
            for start, end in self.plays.get(key, ()):
                if start - slack <= when <= end + slack:
                    return True
        return False

    def add(self, keys, start, end=None):
        """A play under each of the title's keys (one key or a list)."""
        for key in [keys] if isinstance(keys, str) else keys:
            spans = self.plays.setdefault(key, [])
            spans.append([int(start), int(start if end is None else end)])
            spans.sort()
            del spans[:-KEEP]

    def data(self):
        return self.plays


# ----- what Trakt has: its watched lists -------------------------------------------------------------

class Watched(object):
    """When Trakt last saw each title watched, under every key the title goes by: {key: epoch}."""

    def __init__(self, data=None):
        self.last = {str(key): int(value) for key, value in (data or {}).items() if value}

    @classmethod
    def from_trakt(cls, movies, shows=(), episodes=()):
        """From GET /sync/watched/movies, /shows and /episodes: films by their ids, shows by theirs
        (the daily rows' titles), episodes by their own ids (Trakt's watched shows no longer carry
        their seasons; a list that still does files them by show, season and number too)."""
        last = {}

        def note(keys, when):
            if when:
                for key in keys:
                    last[key] = max(last.get(key, 0), when)

        for entry in movies or ():
            note(trakt.keys_of({"movie": entry.get("movie") or {}}), epoch(entry.get("last_watched_at")))
        for entry in shows or ():
            show = entry.get("show") or {}
            note(trakt.keys_of({"show": show}), epoch(entry.get("last_watched_at")))
            for season in entry.get("seasons") or ():
                for episode in season.get("episodes") or ():
                    note(trakt.keys_of({"show": show, "episode": {"season": season.get("number"),
                                                                  "number": episode.get("number")}}),
                         epoch(episode.get("last_watched_at")))
        for entry in episodes or ():
            note(trakt.episode_keys((entry.get("episode") or {}).get("ids")), epoch(entry.get("last_watched_at")))
        return cls(last)

    def latest(self, keys):
        found = [self.last[key] for key in keys if key in self.last]
        return max(found) if found else None

    def titles(self):
        """The films and series Trakt has watched by TMDb id, for the daily rows: {("Movie", "603"),
        ("Series", "1396")}."""
        found = set()
        for key in self.last:
            parts = key.split(":")
            if len(parts) >= 3 and parts[1] == "tmdb" and parts[0] in ("movie", "show", "episode"):
                found.add(("Movie" if parts[0] == "movie" else "Series", parts[2]))
        return found

    def data(self):
        return self.last


def activities_changed(before, after, parts=(("movies", "watched_at"), ("episodes", "watched_at"))):
    """Whether Trakt's last_activities moved for any of parts since before (None: never seen)."""
    if not before:
        return True
    return any(((before.get(kind) or {}).get(name) != (after.get(kind) or {}).get(name)) for kind, name in parts)


# ----- the catch-up ---------------------------------------------------------------------------------

def plays(items, series):
    """Jellyfin's played films and episodes as plays, one per title, at its newest date. series:
    {series id: the series with its ProviderIds}. Copies of a title share its ids, so they count
    once; a copy with fewer ids still meets the others through the one they share. Returns (plays,
    how many were left out: no ids or numbers for Trakt, or no date)."""
    found, by_key, left = [], {}, 0
    for item in items:
        user = item.get("UserData") or {}
        if not user.get("Played"):
            continue
        when = epoch(user.get("LastPlayedDate"))
        ref = trakt.media(item, series.get(item.get("SeriesId")) if item.get("Type") == "Episode" else None)
        if ref and "episode" in ref and not ref["episode"].get("ids"):
            # An episode without ids of its own: Trakt lists what it has watched by them, so it could
            # not tell this one from a play it already has (a scrobble still names it by numbers)
            ref = None
        keys = trakt.keys_of(ref) if ref else []
        if not keys or not when:
            left += 1
            continue
        matches = sorted({by_key[key] for key in keys if key in by_key})
        if not matches:
            by_key.update((key, len(found)) for key in keys)
            found.append(Play(keys[0], keys, ref, when))
            continue
        place = matches[0]
        kept = found[place]
        merged = list(kept.keys) + [key for key in keys if key not in kept.keys]
        newer = when > kept.when
        found[place] = Play(merged[0], merged, ref if newer else kept.ref, max(when, kept.when))
        by_key.update((key, place) for key in merged)
    return sorted(found, key=lambda play: (play.when, play.key)), left


def due(found, ledger, watched, slack=SLACK):
    """The plays Trakt lacks: none the device sent or brought from Trakt (the ledger), and newer
    than Trakt's own last watch of the title (its watched lists, which another device's sends reach
    too; an episode is found by its own ids whatever its numbering)."""
    wanted = []
    for play in found:
        if ledger.covers(play.keys, play.when, slack):
            continue
        latest = watched.latest(play.keys)
        if latest is not None and latest >= play.when - slack:
            continue
        wanted.append(play)
    return wanted


def batches(found, size=BATCH):
    return [found[start:start + size] for start in range(0, len(found), size)]


def since(started):
    """The catch-up's next starting point (Jellyfin's minDateLastSavedForUser), from when this one
    began (epoch seconds): a day earlier, as the device's and the server's clocks may disagree;
    what comes again is in the ledger."""
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(started - OVERLAP))


# ----- Trakt's ratings, for the taste profile ---------------------------------------------------------

def rated(movies, shows):
    """GET /sync/ratings/movies and /shows, kept small for the daily rows: [{"kind": "Movie" or
    "Series", "tmdb": "603", "imdb", "tvdb" (those it has), "rating": 8, "at": epoch}]."""
    found = []
    for kind, field, entries in (("Movie", "movie", movies), ("Series", "show", shows)):
        for entry in entries or ():
            ids = (entry.get(field) or {}).get("ids") or {}
            rating = entry.get("rating")
            if not isinstance(rating, int) or not 1 <= rating <= 10:
                continue
            row = {"kind": kind, "rating": rating, "at": epoch(entry.get("rated_at")) or 0}
            for name in ("tmdb", "imdb", "tvdb"):
                if ids.get(name):
                    row[name] = str(ids[name]).lower()
            if len(row) > 3:
                found.append(row)
    return found
