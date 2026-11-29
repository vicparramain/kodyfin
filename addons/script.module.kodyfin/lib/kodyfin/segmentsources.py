"""The segment databases behind the skips (spec: Skips and the next episode), and the map from a
series' TVDb or TMDb season to its MyAnimeList id. Pure: urllib only, no Kodi.

- TheIntroDB (/v4/media): by the series' TVDb id (else TMDb, else IMDb), season and episode, the
  episode's own TVDb id, which pins it whatever the numbering, and the file's length, which picks
  the release. Its terms allow this use: client-side, non-commercial, cached for the household's
  own library, never collected in bulk.
- IntroDB (/segments): by IMDb id, season and episode, or is_movie for a film.
- AniSkip (/v2/skip-times/{malId}/{episode}): anime only, asked with the file's length (it
  answers releases within 20 s of it, the best voted first; segments.from_aniskip checks 3 s).
- Fribb's anime-lists (anime-list-mini.json): MyAnimeList ids with each entry's TVDb and TMDb
  season and episode offset, kept on the device for look-ups only (AnimeMap).

Every request has a short timeout and playback never waits for one. An answer is found, none
(the database has nothing for it) or failed (an outage, a limit), which the cache keeps for 30
days, 3 days and an hour.
"""

import json
import urllib.error
import urllib.parse
import urllib.request
from collections import namedtuple

THEINTRODB = "https://api.theintrodb.org/v4/media"
INTRODB = "https://api.introdb.app/segments"
ANISKIP = "https://api.aniskip.com/v2/skip-times/{mal}/{episode}"
FRIBB = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-mini.json"
TIMEOUT = 3.0
AGENT = "kodyfin (Kodi)"

FOUND, NONE, FAILED = "found", "none", "failed"
Answer = namedtuple("Answer", "state data")

# What to ask about: an episode (its series' ids, its own TVDb id, season and number) or a film
# (its own ids); the length of the file that plays, in seconds
Target = namedtuple("Target", "kind series_tvdb series_tmdb series_imdb episode_tvdb season episode "
                              "movie_tvdb movie_tmdb movie_imdb length")


def _id(value):
    """A provider id as a positive int, or None."""
    try:
        number = int(str(value).strip())
    except (TypeError, ValueError):
        return None
    return number if number > 0 else None


def _imdb(value):
    value = str(value or "").strip()
    return value if value.startswith("tt") and value[2:].isdigit() and 7 <= len(value) - 2 <= 8 else None


def target(item, series=None, length=None):
    """The Target for a Jellyfin film or episode (its ProviderIds, ParentIndexNumber, IndexNumber)
    and an episode's series (its ProviderIds); length: the file's seconds (else the item's)."""
    ids = item.get("ProviderIds") or {}
    if length is None:
        length = (item.get("RunTimeTicks") or 0) / 10000000.0
    if item.get("Type") == "Episode":
        series_ids = (series or {}).get("ProviderIds") or {}
        return Target("episode", _id(series_ids.get("Tvdb")), _id(series_ids.get("Tmdb")),
                      _imdb(series_ids.get("Imdb")), _id(ids.get("Tvdb")), item.get("ParentIndexNumber"),
                      item.get("IndexNumber"), None, None, None, float(length or 0))
    return Target("movie", None, None, None, None, None, None, _id(ids.get("Tvdb")), _id(ids.get("Tmdb")),
                  _imdb(ids.get("Imdb")), float(length or 0))


def _get(url, timeout):
    """(HTTP status, parsed JSON or None). Raises OSError (urllib's errors among them) when the
    database cannot be reached."""
    request = urllib.request.Request(url, headers={"User-Agent": AGENT, "Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            status, body = response.status, response.read()
    except urllib.error.HTTPError as error:
        status, body = error.code, error.read()
    try:
        return status, json.loads(body.decode("utf-8")) if body else None
    except ValueError:
        return status, None


def _classify(status, data, found):
    """An Answer from a status: 200 with something found, 404 or a request the database turns down
    (400, 422) as none, anything else (429, 5xx) as failed."""
    if status == 200:
        return Answer(FOUND, data) if found(data) else Answer(NONE, None)
    if status in (400, 404, 422):
        return Answer(NONE, None)
    return Answer(FAILED, None)


def _ask(url, timeout, found):
    try:
        status, data = _get(url, timeout)
    except (OSError, ValueError):
        return Answer(FAILED, None)
    return _classify(status, data, found)


# ----- TheIntroDB ---------------------------------------------------------------------------------

THEINTRODB_KINDS = ("intro", "recap", "credits", "preview")


def theintrodb_query(target):
    """The query for /v4/media, or None when there is nothing to address the media by."""
    if target.kind == "episode":
        if target.season is None or target.episode is None:
            return None
        params = (("tvdb_id", target.series_tvdb) if target.series_tvdb else
                  ("tmdb_id", target.series_tmdb) if target.series_tmdb else
                  ("imdb_id", target.series_imdb) if target.series_imdb else None)
        if not params:
            return None
        query = [params, ("season", target.season), ("episode", target.episode)]
        if target.episode_tvdb:
            query.append(("tvdb_episode_id", target.episode_tvdb))
    else:
        params = (("tvdb_id", target.movie_tvdb) if target.movie_tvdb else
                  ("tmdb_id", target.movie_tmdb) if target.movie_tmdb else
                  ("imdb_id", target.movie_imdb) if target.movie_imdb else None)
        if not params:
            return None
        query = [params]
    if target.length:
        query.append(("duration_ms", int(round(target.length * 1000))))
    query.append(("details", "true"))
    return urllib.parse.urlencode(query)


def _theintrodb_found(data):
    return isinstance(data, dict) and any(data.get(kind) for kind in THEINTRODB_KINDS)


def theintrodb_trim(data):
    """What the cache keeps of an answer: the segments and the release group's length."""
    keep = {"group_duration_ms": data.get("group_duration_ms")}
    for kind in THEINTRODB_KINDS:
        keep[kind] = [{key: segment.get(key) for key in ("start_ms", "end_ms", "submission_count")}
                      for segment in data.get(kind) or [] if isinstance(segment, dict)]
    return keep


def theintrodb(target, timeout=TIMEOUT):
    query = theintrodb_query(target)
    if not query:
        return Answer(NONE, None)
    answer = _ask(THEINTRODB + "?" + query, timeout, _theintrodb_found)
    return answer._replace(data=theintrodb_trim(answer.data)) if answer.state == FOUND else answer


# ----- IntroDB --------------------------------------------------------------------------------------

INTRODB_KEYS = ("intro", "recap", "outro", "post_credits")


def introdb_query(target):
    if target.kind == "episode":
        if not target.series_imdb or not target.season or not target.episode:
            return None  # IntroDB counts seasons and episodes from 1: no specials
        return urllib.parse.urlencode((("imdb_id", target.series_imdb), ("season", target.season),
                                       ("episode", target.episode)))
    if not target.movie_imdb:
        return None
    return urllib.parse.urlencode((("imdb_id", target.movie_imdb), ("is_movie", "true")))


def _introdb_found(data):
    return isinstance(data, dict) and any(isinstance(data.get(key), dict) for key in INTRODB_KEYS)


def introdb(target, timeout=TIMEOUT):
    query = introdb_query(target)
    if not query:
        return Answer(NONE, None)
    answer = _ask(INTRODB + "?" + query, timeout, _introdb_found)
    if answer.state != FOUND:
        return answer
    return answer._replace(data={key: {part: answer.data[key].get(part) for part in ("start_ms", "end_ms")}
                                 for key in INTRODB_KEYS if isinstance(answer.data.get(key), dict)})


# ----- AniSkip ---------------------------------------------------------------------------------------

ANISKIP_TYPES = ("op", "ed", "mixed-op", "mixed-ed", "recap")


def aniskip_url(mal, episode, length):
    query = urllib.parse.urlencode([("types", kind) for kind in ANISKIP_TYPES]
                                   + [("episodeLength", "{:.3f}".format(length or 0))])
    return ANISKIP.format(mal=int(mal), episode=int(episode)) + "?" + query


def _aniskip_found(data):
    return isinstance(data, dict) and bool(data.get("found")) and bool(data.get("results"))


def aniskip(mal, episode, length, timeout=TIMEOUT):
    answer = _ask(aniskip_url(mal, episode, length), timeout, _aniskip_found)
    if answer.state != FOUND:
        return answer
    return answer._replace(data={"results": [
        {"interval": {key: (result.get("interval") or {}).get(key) for key in ("startTime", "endTime")},
         "skipType": result.get("skipType"), "episodeLength": result.get("episodeLength")}
        for result in answer.data.get("results") or [] if isinstance(result, dict)]})


# ----- Fribb's anime-lists ------------------------------------------------------------------------

# The kinds of entry a season of a series can be: films and music videos are left out
SERIES_TYPES = ("TV", "ONA", "OVA")


def anime_rows(entries):
    """The rows kept of Fribb's anime-list-mini.json: [mal, tvdb, tvdb season, tvdb offset, tmdb,
    tmdb season, tmdb offset] for each series entry with a MyAnimeList id and a TVDb or TMDb id
    (about 7,400 of 40,000). A season of None is TVDb's absolute order; offsets default to 0."""
    rows = []
    for entry in entries or []:
        if not isinstance(entry, dict) or entry.get("type") not in SERIES_TYPES:
            continue
        mal = _id(entry.get("mal_id"))
        tvdb = _id(entry.get("tvdb_id"))
        tmdb = _id((entry.get("themoviedb_id") or {}).get("tv")) if isinstance(entry.get("themoviedb_id"), dict) else None
        if not mal or not (tvdb or tmdb):
            continue
        season = entry.get("season") or {}
        offset = entry.get("episode_offset") or {}
        rows.append([mal, tvdb, season.get("tvdb"), offset.get("tvdb") or 0,
                     tmdb, season.get("tmdb"), offset.get("tmdb") or 0])
    return rows


class AnimeMap(object):
    """MyAnimeList ids by a series' TVDb or TMDb id, season and episode (anime_rows' rows)."""

    def __init__(self, rows):
        self.tvdb, self.tmdb = {}, {}
        for mal, tvdb, tvdb_season, tvdb_offset, tmdb, tmdb_season, tmdb_offset in rows or []:
            if tvdb:
                self.tvdb.setdefault(tvdb, []).append((tvdb_season, tvdb_offset or 0, mal))
            if tmdb:
                self.tmdb.setdefault(tmdb, []).append((tmdb_season, tmdb_offset or 0, mal))

    def is_anime(self, tvdb=None, tmdb=None):
        return bool((tvdb and tvdb in self.tvdb) or (tmdb and tmdb in self.tmdb))

    def find(self, tvdb=None, tmdb=None, season=None, episode=None, absolute=False):
        """(MyAnimeList id, its episode number) for an episode, or None. Exact mappings only: the
        entry must name the season (an entry of TVDb's absolute order only when the server numbers
        the series' episodes absolutely), specials are never mapped, and two entries that could
        both hold the episode make it ambiguous."""
        if not episode or episode < 1 or (not absolute and not season):
            return None
        for ident, entries in ((tvdb, self.tvdb), (tmdb, self.tmdb)):
            rows = entries.get(ident) if ident else None
            if not rows:
                continue
            wanted = None if absolute else season
            fitting = [(offset, mal) for entry_season, offset, mal in rows
                       if entry_season == wanted and offset < episode]
            if not fitting:
                continue
            best = max(offset for offset, _ in fitting)
            mals = {mal for offset, mal in fitting if offset == best}
            if len(mals) != 1:
                return None
            return mals.pop(), episode - best
        return None


def fetch_anime_rows(timeout=60.0):
    """Fribb's list from GitHub (1.2 MB compressed), as anime_rows. Raises OSError or ValueError."""
    import gzip
    request = urllib.request.Request(FRIBB, headers={"User-Agent": AGENT, "Accept-Encoding": "gzip"})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        body = response.read()
        if response.headers.get("Content-Encoding") == "gzip":
            body = gzip.decompress(body)
    return anime_rows(json.loads(body.decode("utf-8")))
