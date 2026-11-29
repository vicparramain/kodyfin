"""Trakt to Jellyfin: what the user watched elsewhere, marked played in Jellyfin with Trakt's date
(spec: Playback service, Trakt). Pure: no Kodi, no network; the service gathers the inputs and
carries out the marks.

- What is new. The first import reads Trakt's whole history: every play with its episode's own
  ids and its show's. Later ones compare Trakt's watched lists (films, and episodes by their own
  ids) with the snapshot the last one kept: a film or episode watched later than the snapshot says,
  a play added with a past date too. Those kodyfin itself sent or brought (the ledger) are not
  new; for each new episode Trakt's history gives its show.
- Films match by their TMDb or IMDb id through the server index, which finds every copy that
  shares one; each copy not yet played gets the mark, the same date on all. A copy whose ids
  contradict Trakt's is another title and is left alone.
- Episodes match by their own ids first (Trakt's against Jellyfin's ProviderIds), in every series
  of the server that shares the show's ids; then by season and number only where the numbering
  surely agrees: the series is in its aired order and every episode matched by ids sits at the same
  numbers on both sides (specials apart). Absolute numbering (anime) and anything else in doubt is
  skipped: a wrong mark is worse than a missing one.
- Only what Jellyfin does not have as played: nothing is ever unmarked, and nothing removed from
  Trakt. Finished plays only (Trakt's history and watched lists), never a resume point.
- What the server lacks waits for it: a film no copy has, an episode no copy of its series has (an
  anime episode watched the day it aired, before the server got it). Each look finds the films in
  the index, with no request; a show's episodes are looked at again once its series' newest
  arrival moved, or when the show has a new play.
"""

from collections import namedtuple

from . import duplicates, trakt
from .traktsync import Ledger, epoch

# A Jellyfin item to mark played: its id, when it was watched (epoch seconds, Trakt's), every key
# its title goes by (Jellyfin's own data, for the ledger: it never goes back), how it was matched
Mark = namedtuple("Mark", "item_id when keys how")

IDS = ("tvdb", "tmdb", "imdb")
LOOKUPS = 100  # episodes whose show one import asks Trakt's history for; the rest at the next
WAITING_MOST = 1000  # plays of films, and of episodes, that wait for the server: the latest kept


def _id(name, value):
    """An id as the matching compares them: tvdb and tmdb as digits, imdb as tt digits; None for
    nothing (0, empty, another provider's form)."""
    value = str(value if value is not None else "").strip().lower()
    if name == "imdb":
        return value if value.startswith("tt") and value[2:].isdigit() else None
    return value if value.isdigit() and value.strip("0") else None


def trakt_ids(ids):
    """{"tvdb": "123", ...} of Trakt's ids, those that count."""
    found = {}
    for name in IDS:
        value = _id(name, (ids or {}).get(name))
        if value:
            found[name] = value
    return found


def jellyfin_ids(item):
    """The same of a Jellyfin item's ProviderIds, whatever their case."""
    found = {}
    for name in IDS:
        value = _id(name, duplicates.provider_id(item, name.capitalize()))
        if value:
            found[name] = value
    return found


def contradicts(one, other):
    """Two id sets that name different things: an id of the same provider with another value."""
    return any(one[name] != other[name] for name in IDS if name in one and name in other)


def _trakt_id(thing):
    """Trakt's own id of a film, show or episode, as text ("" without one)."""
    return str(((thing or {}).get("ids") or {}).get("trakt") or "")


def _kept_ids(ids):
    """The ids a play that waits keeps: Trakt's own and those the matching reads (no slug)."""
    return {name: value for name, value in (ids or {}).items() if name in ("trakt",) + IDS and value}


# ----- what is new on Trakt ---------------------------------------------------------------------

def fresh_films(movies, seen, ledger=None):
    """Trakt's films (GET /sync/watched/movies) watched later than the snapshot says (seen: {key:
    epoch}; empty the first time: all), but those kodyfin sent or brought at that date (ledger):
    [(movie, when)]."""
    ledger = ledger or Ledger()
    found = []
    for entry in movies or ():
        movie = entry.get("movie") or {}
        when = epoch(entry.get("last_watched_at"))
        keys = trakt.keys_of({"movie": movie})
        if (when and keys and when > max(seen.get(key, 0) for key in keys)
                and not ledger.covers(keys, when)):
            found.append((movie, when))
    return found


def fresh_episodes(episodes, seen, ledger=None):
    """Trakt's watched episodes (GET /sync/watched/episodes: by their own ids, without their show)
    watched later than the snapshot says (seen: {Trakt id: epoch}), but those kodyfin sent or
    brought at that date (ledger): [(Trakt id, episode, when)], the latest first."""
    ledger = ledger or Ledger()
    found = []
    for entry in episodes or ():
        episode = entry.get("episode") or {}
        trakt_id = str((episode.get("ids") or {}).get("trakt") or "")
        when = epoch(entry.get("last_watched_at"))
        if not trakt_id or not when or when <= seen.get(trakt_id, 0):
            continue
        if ledger.covers(trakt.episode_keys(episode.get("ids")), when):
            continue
        found.append((trakt_id, episode, when))
    return sorted(found, key=lambda one: -one[2])


def episodes_snapshot(episodes):
    """{Trakt id: when it was last watched} of Trakt's watched episodes, for the next import."""
    seen = {}
    for entry in episodes or ():
        trakt_id = str(((entry.get("episode") or {}).get("ids") or {}).get("trakt") or "")
        when = epoch(entry.get("last_watched_at"))
        if trakt_id and when:
            seen[trakt_id] = max(seen.get(trakt_id, 0), when)
    return seen


def films_snapshot(movies):
    """{key: when it was last watched} of Trakt's watched films, for the next import."""
    seen = {}
    for entry in movies or ():
        when = epoch(entry.get("last_watched_at"))
        for key in trakt.keys_of({"movie": entry.get("movie") or {}}):
            if when:
                seen[key] = max(seen.get(key, 0), when)
    return seen


def by_show(plays):
    """Trakt's plays of episodes (its history: {"watched_at", "episode", "show"}) by show: {show's
    Trakt id, as text: (show, {(season, number): (episode, when)})}, each episode at its latest play."""
    shows = {}
    for entry in plays or ():
        show, episode = entry.get("show") or {}, entry.get("episode") or {}
        show_id = _trakt_id(show)
        place = (episode.get("season"), episode.get("number"))
        when = epoch(entry.get("watched_at"))
        if not show_id or None in place or not when:
            continue
        _, episodes = shows.setdefault(show_id, (show, {}))
        if place not in episodes or when > episodes[place][1]:
            episodes[place] = (episode, when)
    return shows


# ----- films ----------------------------------------------------------------------------------------

def film_marks(movie, when, copies):
    """The marks for a Trakt film: each copy Jellyfin does not have as played (copies: the server's
    items that share one of its ids, with UserData and ProviderIds), at Trakt's date. A copy whose
    ids contradict Trakt's (the same provider, another value) is another title, left alone."""
    wanted = trakt_ids(movie.get("ids"))
    marks = []
    for item in copies:
        if (item.get("UserData") or {}).get("Played") or contradicts(wanted, jellyfin_ids(item)):
            continue
        ref = trakt.media(item)
        marks.append(Mark(item["Id"], when, trakt.keys_of(ref) if ref else [], "ids"))
    return marks


# ----- episodes ---------------------------------------------------------------------------------------

class EpisodeMap(object):
    """One series of the server against its show's episodes on Trakt: which Jellyfin episode each
    is. watched: Trakt's episodes of the show ({(season, number): (episode, when)}, their own ids
    in each); episodes: the series' Jellyfin episodes (ProviderIds, numbers, UserData); series: the
    Jellyfin series (DisplayOrder, and the ids that file the marks for the ledger)."""

    def __init__(self, watched, episodes, series):
        self.series = series or {}
        self.trakt = {place: trakt_ids((episode or {}).get("ids")) for place, (episode, _) in (watched or {}).items()}
        self.episodes = [episode for episode in episodes or () if episode.get("Type", "Episode") == "Episode"]
        self.ids = {}
        self.places = {}
        for episode in self.episodes:
            for name, value in jellyfin_ids(episode).items():
                self.ids.setdefault((name, value), []).append(episode)
            place = (episode.get("ParentIndexNumber"), episode.get("IndexNumber"))
            if None not in place:
                self.places.setdefault(place, []).append(episode)
        agree = disagree = 0
        for place, wanted in self.trakt.items():
            found = self.by_ids(wanted)
            if len(found) != 1 or place[0] == 0 or found[0].get("ParentIndexNumber") == 0:
                continue
            if (found[0].get("ParentIndexNumber"), found[0].get("IndexNumber")) == place:
                agree += 1
            else:
                disagree += 1
        # The numbering surely agrees: the aired order, and the ids say so without an exception
        self.numbering = trakt.aired_order(self.series) and agree > 0 and disagree == 0
        self.agree, self.disagree = agree, disagree

    def by_ids(self, wanted):
        """The Jellyfin episodes that share an id with Trakt's (each once)."""
        found = {}
        for name, value in (wanted or {}).items():
            for episode in self.ids.get((name, value), ()):
                found[episode.get("Id")] = episode
        return list(found.values())

    def find(self, season, number):
        """(the Jellyfin episode, "ids" or "numbers") for Trakt's episode, or (None, why): "missing"
        (this series has no such episode) or "ambiguous" (it may, but not surely). A double episode
        (IndexNumberEnd) is taken by its numbers only when Trakt has both halves watched."""
        wanted = self.trakt.get((season, number), {})
        found = self.by_ids(wanted)
        if len(found) == 1:
            return (None, "ambiguous") if self.halves_missing(found[0], season, number) else (found[0], "ids")
        if len(found) > 1:
            return None, "ambiguous"
        candidates = self.places.get((season, number), [])
        if not self.numbering or season == 0:
            return None, "ambiguous" if candidates or not self.numbering else "missing"
        if not candidates:
            return None, "missing"
        if len(candidates) > 1:
            return None, "ambiguous"
        episode = candidates[0]
        if contradicts(wanted, jellyfin_ids(episode)) or self.halves_missing(episode, season, number):
            return None, "ambiguous"
        return episode, "numbers"

    def halves_missing(self, episode, season, number):
        """A double episode (IndexNumberEnd) whose other halves Trakt does not have watched, from
        Trakt's season and number on: by ids too, as Jellyfin gives a double its first half's."""
        start, end = episode.get("IndexNumber"), episode.get("IndexNumberEnd")
        if not isinstance(start, int) or not isinstance(end, int) or end <= start:
            return False
        return any((season, number + step) not in self.trakt for step in range(1, end - start + 1))

    def mark(self, episode, when, how):
        ref = trakt.media(episode, self.series)
        return Mark(episode["Id"], when, trakt.keys_of(ref) if ref else [], how)


def episode_marks(watched, maps):
    """The marks for one show's episodes (watched: {(season, number): (episode, when)}) in every
    series copy of the server (maps: an EpisodeMap each). Returns (marks, counts {"marked": episodes
    with a mark, "played": already played in every copy that has them, "ambiguous", "missing"}, the
    places no copy matched, which wait for the server). An episode is missing only when no copy has
    it, and ambiguous when a copy may have it, not surely."""
    marks, unmatched = [], []
    counts = {"marked": 0, "played": 0, "ambiguous": 0, "missing": 0}
    for (season, number), (_, when) in sorted(watched.items()):
        reasons, matched, added = set(), False, False
        for episode_map in maps:
            episode, how = episode_map.find(season, number)
            if episode is None:
                reasons.add(how)
                continue
            matched = True
            if not (episode.get("UserData") or {}).get("Played"):
                marks.append(episode_map.mark(episode, when, how))
                added = True
        if added:
            counts["marked"] += 1
        elif matched:
            counts["played"] += 1
        else:
            counts["ambiguous" if "ambiguous" in reasons else "missing"] += 1
            unmatched.append((season, number))
    return marks, counts, unmatched


# ----- what waits for the server --------------------------------------------------------------------

def waits(snapshot):
    """Whether the last import left plays for the server to get: each look then looks again."""
    waiting = (snapshot or {}).get("waiting") or {}
    return bool(waiting.get("films") or waiting.get("shows"))


def _waiting_show(show, arrival, watched):
    """A show's plays that wait, as the snapshot keeps them (ids, numbers and dates, no titles), with
    the server's newest arrival of its series then ("" without a series)."""
    return {"show": {"ids": _kept_ids(show.get("ids"))}, "arrival": arrival or "",
            "episodes": [{"episode": {"season": season, "number": number, "ids": _kept_ids((episode or {}).get("ids"))},
                          "when": when} for (season, number), (episode, when) in sorted(watched.items())]}


def _latest(films, shows):
    """What waits, the latest WAITING_MOST plays of films and of episodes."""
    films = sorted(films, key=lambda one: -one["when"])[:WAITING_MOST]
    plays = sorted(((one, show_id) for show_id, entry in shows.items() for one in entry["episodes"]),
                   key=lambda pair: -pair[0]["when"])[:WAITING_MOST]
    kept = {}
    for one, show_id in plays:
        kept.setdefault(show_id, dict(shows[show_id], episodes=[]))["episodes"].append(one)
    return {"films": films, "shows": kept}


# ----- one import ---------------------------------------------------------------------------------------

class Tally(object):
    """What an import marks and leaves, films and episodes apart, for its log line and for
    tools/trakt_login.py --plan: marked (titles), marks (items: every copy), played (Jellyfin has
    them already), ambiguous (the server may have them, not surely), missing (the server's series
    lacks the episode) and absent (no film or series of the server shares their ids)."""

    REASONS = ("marked", "marks", "played", "ambiguous", "missing", "absent")

    def __init__(self):
        self.films = dict.fromkeys(self.REASONS, 0)
        self.episodes = dict.fromkeys(self.REASONS, 0)
        self.later = 0  # new episodes left for the next import (LOOKUPS)

    def line(self):
        def part(name, counts):
            return "{} {} to mark ({} marks), {} played already, {} ambiguous, {} not on the server".format(
                counts["marked"], name, counts["marks"], counts["played"], counts["ambiguous"],
                counts["missing"] + counts["absent"])
        return "{}; {}{}".format(part("films", self.films), part("episodes", self.episodes),
                                 "; {} episodes for the next import".format(self.later) if self.later else "")


def plan(lists, seen, api, index, history, ledger=None, jellyfin_ask=None):
    """One import, read only: (marks, the snapshot for the next one, a Tally).

    lists: Trakt's watched (movies, shows, episodes), None when Trakt did not move since the last
    import: then only what waits for the server is looked at again; seen: the last import's snapshot
    ({"films": {key: epoch}, "episodes": {Trakt id: epoch}, "waiting": Trakt's plays the server
    lacked}), None the first time; api: a Jellyfin client; index: the server index (by_ids,
    newest); history(item_id): Trakt's history of episodes, all of it with None, else that episode's
    latest play; ledger: what kodyfin sent or brought; jellyfin_ask(call, *args): how each Jellyfin
    request is made (the service's pause before it)."""
    ask = jellyfin_ask or (lambda call, *args: call(*args))
    ledger = ledger or Ledger()
    tally = Tally()
    first = seen is None
    seen = seen or {}
    waiting = seen.get("waiting") or {}
    movies, _, episodes = lists or (None, None, None)
    marks = []
    # Films: watched on Trakt since the last import, and those that waited for the server
    films = fresh_films(movies, seen.get("films") or {}, ledger) if lists else []
    taken = {_trakt_id(movie) for movie, _ in films}
    films += [(entry["movie"], entry["when"]) for entry in waiting.get("films") or ()
              if entry.get("when") and _trakt_id(entry.get("movie")) not in taken]
    left_films = []
    for movie, when in films:
        wanted = trakt_ids(movie.get("ids"))
        copies = index.by_ids("Movie", wanted)
        items = ask(api.items, copies, "ProviderIds", "") if copies else []
        if not items:  # not on the server (yet): it waits
            tally.films["absent"] += 1
            left_films.append({"movie": {"ids": _kept_ids(movie.get("ids"))}, "when": when})
            continue
        found = film_marks(movie, when, items)
        if found:
            tally.films["marked"] += 1
            tally.films["marks"] += len(found)
            marks += found
        elif all(contradicts(wanted, jellyfin_ids(item)) for item in items):
            tally.films["ambiguous"] += 1
        else:
            tally.films["played"] += 1
    # Episodes: by their shows, from Trakt's history
    before = dict(seen.get("episodes") or {})
    next_episodes = episodes_snapshot(episodes) if lists else before
    plays = []
    if lists and first:
        plays = history(None)
    elif lists:
        new = fresh_episodes(episodes, before, ledger)
        tally.later = max(0, len(new) - LOOKUPS)
        for trakt_id, _, _ in new[LOOKUPS:]:  # left for the next import: their snapshot stays as it was
            next_episodes[trakt_id] = before.get(trakt_id, 0)
        for trakt_id, _, _ in new[:LOOKUPS]:
            plays += history(trakt_id)[:1]
    shows = by_show(plays)
    left_shows = {}
    for show_id, entry in (waiting.get("shows") or {}).items():
        show = entry.get("show") or {}
        copies = index.by_ids("Series", trakt_ids(show.get("ids")))
        if show_id not in shows and (not copies or index.newest(copies) == entry.get("arrival", "")):
            left_shows[show_id] = entry  # nothing new of it on the server: it waits as it was
            continue
        _, watched = shows.setdefault(show_id, (show, {}))
        for one in entry.get("episodes") or ():
            episode, when = one.get("episode") or {}, one.get("when")
            place = (episode.get("season"), episode.get("number"))
            if None not in place and when and (place not in watched or when > watched[place][1]):
                watched[place] = (episode, when)
    for show_id, (show, watched) in shows.items():
        ids = trakt_ids(show.get("ids"))
        copies = index.by_ids("Series", ids)
        items = ask(api.items, copies, "ProviderIds", "") if copies else []
        series = [item for item in items if not contradicts(ids, jellyfin_ids(item))]
        if not series:
            tally.episodes["ambiguous" if items else "absent"] += len(watched)
            if not items:  # not on the server (yet): its plays wait
                left_shows[show_id] = _waiting_show(show, index.newest(copies) if copies else "", watched)
            continue
        maps = [EpisodeMap(watched, ask(api.series_episodes, item["Id"]), item) for item in series]
        found, counts, unmatched = episode_marks(watched, maps)
        for reason, count in counts.items():
            tally.episodes[reason] += count
        tally.episodes["marks"] += len(found)
        marks += found
        if unmatched:
            left_shows[show_id] = _waiting_show(show, index.newest(copies),
                                                {place: watched[place] for place in unmatched})
    snapshot = {"films": films_snapshot(movies) if lists else dict(seen.get("films") or {}),
                "episodes": next_episodes, "waiting": _latest(left_films, left_shows)}
    return marks, snapshot, tally
