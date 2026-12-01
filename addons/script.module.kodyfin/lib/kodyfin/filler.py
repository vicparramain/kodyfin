"""Filler and recap episodes of the anime the household follows (spec: Filler episodes): MyAnimeList's
own per-episode flags, a public list kept by its community, read through Jikan, matched to the
server's episodes; and the next episode past them, for Saltar episodios de relleno. Pure: urllib
only, no Kodi, and imported only where Jikan is asked (the service), as the plugin, which reads the
marks, loads no HTTP module of its own (spec: Performance).

- Jikan (api.jikan.moe/v4, unofficial, read-only): /anime/{id}/episodes, 100 episodes a page, each
  with its number, air date and MyAnimeList's filler and recap flags. Its limits are 3 requests a
  second and 60 a minute, and it keeps every answer 24 h itself; kodyfin asks a page every
  JIKAN_GAP seconds at most, in the service's idle daily work, only for the series the household
  follows, and keeps each entry's list a month (a show still airing, three days).
- Which MyAnimeList entries: those of Fribb's map for the series' TVDb and TMDb ids
  (kodyfin.segmentsources.AnimeMap), as the skips have them, its specials' left out.
- The match is exact or nothing, as a wrong "Relleno" is worse than none. An episode takes the
  flags of the MyAnimeList episode Fribb's numbering names (an entry for its season, TVDb's
  absolute order only when the series is shown so) when both aired within DAYS of each other;
  failing that, of the one episode of the series' entries that aired within DAYS of it (Fribb maps
  One Piece and Naruto in TVDb's absolute order only, which a server showing seasons cannot use).
  Without a date on either side, with two episodes that fit, or with one claimed twice: no mark.
- Runs: the stretches of marked episodes in the series' order, each with the episode before it and
  the first after it that is not marked. Saltar episodios de relleno skips a run only when the
  viewer comes to it from the episode before it, never one entered by hand.
"""

import datetime
import json
import os
import re
import time
from collections import Counter, namedtuple

JIKAN = "https://api.jikan.moe/v4/anime/{mal}/episodes?page={page}"
AGENT = "kodyfin (Kodi)"
TIMEOUT = 10.0
JIKAN_GAP = 1.5  # s between two requests: Jikan allows 3 a second and 60 a minute
MOST_PAGES = 20  # 2,000 episodes: a longer list stops there, and nothing past it is marked
MOST_REQUESTS = 150  # Jikan pages a daily run asks at most; the rest wait for the next run

VERSION = 1
FILENAME = "filler.json"  # the marks, in the plugin's profile: the plugin and the service read them
CACHE = "jikan.json"  # Jikan's answers, beside it: only the service reads and writes them
DAYS = 2  # two episodes that aired this close are the same one (time zones, late-night slots)

KEEP_FOUND = 30 * 86400
KEEP_AIRING = 3 * 86400
KEEP_NONE = 7 * 86400
KEEP_FAILED = 3600
AIRING_DAYS = 45  # an entry whose last episode aired this recently is still airing

FOUND, NONE, FAILED, LIMITED = "found", "none", "failed", "limited"
FILLER, RECAP = "filler", "recap"

_DAY = re.compile(r"(\d{4})-(\d{2})-(\d{2})")


def day_of(stamp):
    """'2021-03-03T00:00:00+00:00' (Jikan) or '2021-03-02T15:00:00.0000000Z' (the server) as a date,
    else None."""
    match = _DAY.match(stamp or "")
    if not match:
        return None
    try:
        return datetime.date(*(int(part) for part in match.groups()))
    except ValueError:
        return None


# ----- Jikan ------------------------------------------------------------------------------------

def jikan_url(mal, page=1):
    return JIKAN.format(mal=int(mal), page=int(page))


def _get(url, timeout):
    """(HTTP status, parsed JSON or None). Raises OSError (urllib's errors among them) when Jikan
    cannot be reached."""
    import urllib.error
    import urllib.request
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


def read_page(data):
    """One page of /anime/{id}/episodes: ([(number, air date or None, filler, recap)], whether another
    page follows). What is not an episode is left out."""
    episodes = []
    for episode in (data or {}).get("data") or []:
        if not isinstance(episode, dict):
            continue
        number = episode.get("mal_id")
        if not isinstance(number, int) or number < 1:
            continue
        aired = day_of(episode.get("aired"))
        episodes.append((number, aired.isoformat() if aired else None, episode.get("filler") is True,
                         episode.get("recap") is True))
    more = bool(((data or {}).get("pagination") or {}).get("has_next_page"))
    return episodes, more


def entry_of(state, episodes=(), now=None):
    """What the cache keeps of one MyAnimeList entry: its state, when it was asked (at, epoch seconds),
    and when found the air date of each episode by number (aired[n - 1], None where unknown), the
    numbers flagged filler and recap, and whether it still airs (its last episode in AIRING_DAYS)."""
    now = time.time() if now is None else now
    entry = {"state": state, "at": int(now)}
    if state != FOUND:
        return entry
    last = max((number for number, _, _, _ in episodes), default=0)
    aired = [None] * last
    for number, day, _, _ in episodes:
        aired[number - 1] = day
    dates = [day for day in aired if day]
    newest = max(dates) if dates else None
    today = datetime.datetime.fromtimestamp(now, datetime.timezone.utc).date()
    entry.update(aired=aired, filler=sorted(number for number, _, filler, _ in episodes if filler),
                 recap=sorted(number for number, _, _, recap in episodes if recap),
                 airing=bool(newest) and (today - datetime.date.fromisoformat(newest)).days <= AIRING_DAYS)
    return entry


def fetch(mal, get=None, pace=None, budget=MOST_PAGES, now=None):
    """One MyAnimeList entry's episodes from Jikan, page after page: (its cache entry, requests made).
    pace(): called before each request, Jikan's pace and the daily work's pause; True stops. The entry
    is None when pace stopped it or the budget of requests ran out before the list's end: a list cut
    short is never kept. A 404 or an empty list is none; a 429 limited (the run stops asking);
    anything else that fails, failed. A list longer than MOST_PAGES pages keeps its first ones."""
    get = get or _get
    episodes, requests, page = [], 0, 1
    while True:
        if pace and pace():
            return None, requests
        try:
            status, data = get(jikan_url(mal, page), TIMEOUT)
        except (OSError, ValueError):
            return entry_of(FAILED, now=now), requests + 1
        requests += 1
        if status == 404:
            return entry_of(NONE, now=now), requests
        if status == 429:
            return entry_of(LIMITED, now=now), requests
        if status != 200 or not isinstance(data, dict):
            return entry_of(FAILED, now=now), requests
        found, more = read_page(data)
        episodes.extend(found)
        if not more or page >= MOST_PAGES:
            break
        if requests >= budget:
            return None, requests
        page += 1
    if not episodes:
        return entry_of(NONE, now=now), requests
    return entry_of(FOUND, episodes, now=now), requests


class Cache(object):
    """Jikan's answers by MyAnimeList id (CACHE): found for a month (an airing show three days),
    none a week, a failure an hour. A failure keeps the list found before, so the marks stay."""

    def __init__(self, path):
        self.path = path
        self.entries = {}
        try:
            with open(path, encoding="utf-8") as stored:
                data = json.load(stored)
        except (OSError, ValueError):
            data = None
        if isinstance(data, dict) and data.get("version") == VERSION and isinstance(data.get("mal"), dict):
            self.entries = data["mal"]
        self.changed = False

    def get(self, mal):
        """The entry for a MyAnimeList id, found or not, else None."""
        entry = self.entries.get(str(mal))
        return entry if isinstance(entry, dict) else None

    def episodes(self, mal):
        """The entry's list when found (aired, filler, recap), else None."""
        entry = self.get(mal)
        return entry if entry and entry.get("aired") is not None else None

    def due(self, mal, now=None):
        """Whether Jikan should be asked about it now."""
        now = time.time() if now is None else now
        entry = self.get(mal)
        if not entry:
            return True
        checked = entry.get("checked") or entry.get("at") or 0
        state = entry.get("state")
        if state == FOUND:
            keep = KEEP_AIRING if entry.get("airing") else KEEP_FOUND
            if entry.get("checked"):  # found before, failed since: tried again an hour on
                keep = KEEP_FAILED
        elif state == NONE:
            keep = KEEP_NONE
        else:
            keep = KEEP_FAILED
        return now - checked >= keep

    def put(self, mal, entry):
        if not entry:
            return
        old = self.get(mal)
        if entry["state"] in (FAILED, LIMITED) and old and old.get("aired") is not None:
            old = dict(old, checked=entry["at"])  # the list found before stays
            self.entries[str(mal)] = old
        else:
            self.entries[str(mal)] = entry
        self.changed = True

    def keep_only(self, wanted):
        """Forget the entries no followed series needs any more."""
        wanted = {str(mal) for mal in wanted}
        for mal in list(self.entries):
            if mal not in wanted:
                del self.entries[mal]
                self.changed = True

    def save(self):
        if self.changed:
            write(self.path, {"version": VERSION, "mal": self.entries})
            self.changed = False


# ----- matching -----------------------------------------------------------------------------------

def mal_ids(amap, tvdb=None, tmdb=None):
    """The MyAnimeList entries Fribb's map gives the series (both its TVDb and TMDb rows), in its
    order, specials (season 0) left out: the lists a match may use."""
    found = []
    for ident, rows in ((tvdb, amap.tvdb), (tmdb, amap.tmdb)):
        for season, _, mal in (rows.get(ident) or []) if ident else []:
            if season != 0 and mal not in found:
                found.append(mal)
    return found


def _by_day(entry):
    """{date: [episode numbers]} of a list (the cache's)."""
    days = {}
    for number, aired in enumerate(entry.get("aired") or [], 1):
        if aired:
            days.setdefault(aired, []).append(number)
    return days


def _near(day):
    return [(day + datetime.timedelta(days=shift)).isoformat() for shift in range(-DAYS, DAYS + 1)]


def match(episodes, amap, tvdb, tmdb, lists, absolute=False):
    """{server episode id: (MyAnimeList id, episode number)} for a series' episodes (the server's:
    Id, ParentIndexNumber, IndexNumber, PremiereDate) and the lists of its entries ({mal: the cache's
    entry}). Specials never match. absolute: the series is shown in its absolute order (Jellyfin's
    DisplayOrder), which lets Fribb's entries of TVDb's absolute order name its episodes by number."""
    days = {mal: _by_day(entry) for mal, entry in lists.items() if entry}
    candidates = [mal for mal in mal_ids(amap, tvdb, tmdb) if mal in days]
    found = {}
    for episode in episodes:
        season, number = episode.get("ParentIndexNumber"), episode.get("IndexNumber")
        day = day_of(episode.get("PremiereDate"))
        if not isinstance(season, int) or season < 1 or not isinstance(number, int) or number < 1 or not day:
            continue
        near = set(_near(day))
        pick = None
        named = amap.find(tvdb, tmdb, season, number, absolute=absolute)
        if named and named[0] in days:
            aired = lists[named[0]]["aired"]
            if named[1] <= len(aired) and aired[named[1] - 1] in near:
                pick = tuple(named)
        if pick is None:
            fitting = [(mal, n) for mal in candidates for aired in near for n in days[mal].get(aired, ())]
            if len(fitting) == 1:
                pick = fitting[0]
        if pick:
            found[episode["Id"]] = pick
    claimed = Counter(found.values())
    return {item_id: pick for item_id, pick in found.items() if claimed[pick] == 1}


def flags(matched, lists):
    """{server episode id: "filler" or "recap"} of the matched episodes MyAnimeList flags; one flagged
    both is a recap."""
    marked = {}
    for item_id, (mal, number) in matched.items():
        entry = lists.get(mal) or {}
        if number in (entry.get("recap") or ()):
            marked[item_id] = RECAP
        elif number in (entry.get("filler") or ()):
            marked[item_id] = FILLER
    return marked


def regular(episodes):
    """The series' episodes as the server lists them, specials (season 0) and unnumbered ones left out:
    the order the next episode follows."""
    return [episode for episode in episodes
            if isinstance(episode.get("ParentIndexNumber"), int) and episode["ParentIndexNumber"] >= 1
            and isinstance(episode.get("IndexNumber"), int) and episode.get("Id")]


def runs(order, marked):
    """The stretches of marked episodes in the series' order (order: regular()): [{"ids": their ids,
    "before": the episode before them ("" at the start), "after": the first after them not marked
    ("" at the end), "first" and "last": [season, number], "recap": all of them recaps}]."""
    found, current = [], None
    for index, episode in enumerate(order):
        item_id = episode["Id"]
        if item_id in marked:
            if current is None:
                current = {"ids": [], "before": order[index - 1]["Id"] if index else "", "after": "",
                           "first": [episode["ParentIndexNumber"], episode["IndexNumber"]], "recap": True}
                found.append(current)
            current["ids"].append(item_id)
            current["last"] = [episode["ParentIndexNumber"], episode["IndexNumber"]]
            current["recap"] = current["recap"] and marked[item_id] == RECAP
        elif current is not None:
            current["after"] = item_id
            current = None
    return found


def series_entry(episodes, amap, tvdb, tmdb, lists, absolute=False):
    """What the marks file keeps of one series: {"marks": {episode id: kind}, "runs": runs()}."""
    order = regular(episodes)
    marked = flags(match(order, amap, tvdb, tmdb, lists, absolute), lists)
    return {"marks": marked, "runs": runs(order, marked)}


# ----- the marks file (the plugin and the service) ---------------------------------------------------

def write(path, data):
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(data, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)


def load(path, source=None):
    """{series id: entry} from the marks file, {} when there is none, of another layout, or (with
    source) of another server or user."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return {}
    if not isinstance(data, dict) or data.get("version") != VERSION:
        return {}
    if source is not None and data.get("source") != source:
        return {}
    series = data.get("series")
    return series if isinstance(series, dict) else {}


def marks_of(entry):
    """{episode id: "filler" or "recap"} of a series' entry ({} for none)."""
    marks = (entry or {}).get("marks")
    return marks if isinstance(marks, dict) else {}


def run_from(entry, episode_id):
    """The run Seguir viendo's next episode or the series page's Seguir con skips: the one that starts
    at episode_id (the episode before it, which the viewer saw last, is not marked) and has an episode
    after it. None otherwise: an episode inside a run follows one marked, which the viewer chose."""
    for run in (entry or {}).get("runs") or []:
        if run.get("ids") and run["ids"][0] == episode_id and run.get("after"):
            return run
    return None


def run_after(entry, episode_id):
    """The run the next-episode card skips after the episode playing (episode_id): the one that starts
    right after it, which is then not marked itself, and has an episode after it; else None."""
    for run in (entry or {}).get("runs") or []:
        if run.get("before") == episode_id and run.get("ids") and run.get("after"):
            return run
    return None


class Texts(object):
    """Templates. English here; the plugin fills them from its strings.po."""
    filler = "FILLER"
    recap = "RECAP"
    skipped = "filler skipped"  # Seguir con's value, where "17 min left" goes
    filler_skipped = "Filler skipped: {episodes}"
    recap_skipped = "Recap skipped: {episodes}"
    filler_source = "filler, according to MyAnimeList"
    recap_source = "recap, according to MyAnimeList"
    episode = "E{episode}"
    episodes = "E{first}–E{last}"
    episode_ref = "S{season} E{episode}"


def label(kind, texts):
    """The chip's text for a mark: FILLER, RECAP or ''."""
    return texts.filler if kind == FILLER else texts.recap if kind == RECAP else ""


# The widths the skin draws a chip at (EpisodeTag, OsdEpisodeTag): Kodi sizes no image to its text
TAG_WIDTHS = (64, 80, 96, 112)


def tag_width(text):
    """The chip's width for its text (JetBrains Mono SemiBold 15: 9 px a character, 8 px a side), as
    the person page's chips are sized: the narrowest of TAG_WIDTHS it fits."""
    needed = 9 * len(text) + 16
    return next((width for width in TAG_WIDTHS if width >= needed), TAG_WIDTHS[-1])


def source_text(kind, texts):
    """What the episode's air date line adds: 'filler, according to MyAnimeList', or ''."""
    return texts.filler_source if kind == FILLER else texts.recap_source if kind == RECAP else ""


def skipped_text(run, texts):
    """'Filler skipped: E45–E47', 'Recap skipped: E47', or across seasons 'S3 E64–S4 E2'."""
    first, last = run.get("first") or [None, None], run.get("last") or [None, None]
    if not all(isinstance(number, int) for number in (first[0], first[1], last[0], last[1])):
        return ""  # never 'ENone': the runs are built from numbered episodes only
    if first == last:
        episodes = texts.episode.format(episode=first[1])
    elif first[0] == last[0]:
        episodes = texts.episodes.format(first=first[1], last=last[1])
    else:
        episodes = "{}–{}".format(texts.episode_ref.format(season=first[0], episode=first[1]),
                                  texts.episode_ref.format(season=last[0], episode=last[1]))
    return (texts.recap_skipped if run.get("recap") else texts.filler_skipped).format(episodes=episodes)


# ----- the daily work (the service) ---------------------------------------------------------------

Summary = namedtuple("Summary", "followed anime marked requests jikan state")


def refresh(api, series_ids, amap, path, cache_path, source, pace=None, pause=None, get=None, now=None,
            most_requests=MOST_REQUESTS):
    """The marks of the anime among series_ids (the series the household follows, every copy), made
    again: the series' ids and order in one request, each anime's episodes in one more, the lists of
    its MyAnimeList entries from Jikan when due (paced by pace(), which also stops the run: True), and
    the marks file written whole. pause(): before each request to the server, the daily work's (True
    stops the run too). The service runs it in its idle daily work. Returns a Summary; state
    is "ok", "limited" (Jikan said 429: the rest waits for the next run), "stopped" (pace said stop:
    nothing written), "failed" (a request failed: no more this run) or "partial" (MOST_REQUESTS
    reached). Any of those but stopped asks the next run within the hour (retry)."""
    now = time.time() if now is None else now
    cache = Cache(cache_path)
    wanted = [item_id for item_id in dict.fromkeys(series_ids) if item_id]
    items, requests = [], 0
    for start in range(0, len(wanted), 100):
        if pause and pause():
            return Summary(len(wanted), 0, 0, requests, 0, "stopped")
        items += api.items(wanted[start:start + 100], fields="ProviderIds", image_types="")
        requests += 1
    anime = []
    for item in items:
        ids = item.get("ProviderIds") or {}
        tvdb, tmdb = _id(ids.get("Tvdb")), _id(ids.get("Tmdb"))
        if item.get("Type") == "Series" and amap.is_anime(tvdb, tmdb):
            anime.append((item, tvdb, tmdb))
    paused = []

    def paced():
        if pace and pace():
            paused.append(True)
            return True
        return False

    jikan, state = 0, "ok"
    series, needed = {}, []
    for item, tvdb, tmdb in anime:
        if pause and pause():
            state = "stopped"
            break
        episodes = api.series_episodes(item["Id"])
        requests += 1
        mals = mal_ids(amap, tvdb, tmdb)
        needed += mals
        for mal in mals:
            if state != "ok" or not cache.due(mal, now):
                continue
            if jikan >= most_requests:
                state = "partial"
                continue
            entry, asked = fetch(mal, get=get, pace=paced, budget=most_requests - jikan, now=now)
            jikan += asked
            if entry is None:
                state = "stopped" if paused else "partial"
                break
            cache.put(mal, entry)
            if entry["state"] == LIMITED:
                state = "limited"
            elif entry["state"] == FAILED:
                state = "failed"  # Jikan down or failing: the rest is asked within the hour
        if state == "stopped":
            break
        lists = {mal: cache.episodes(mal) for mal in mals if cache.episodes(mal)}
        absolute = str(item.get("DisplayOrder") or "").strip().lower() == "absolute"
        series[item["Id"]] = dict(series_entry(episodes, amap, tvdb, tmdb, lists, absolute), mal=mals)
    if state == "stopped":
        cache.save()
        return Summary(len(wanted), len(anime), 0, requests, jikan, state)
    cache.keep_only(needed)
    cache.save()
    data = {"version": VERSION, "source": source, "made": int(now), "series": series}
    # A list Jikan failed to give, or that waits for the next run: the next look within the hour
    if any(cache.due(mal, now + KEEP_FAILED) for mal in set(needed)):
        data["retry"] = int(now + KEEP_FAILED)
    write(path, data)
    marked = sum(len(entry["marks"]) for entry in series.values())
    return Summary(len(wanted), len(anime), marked, requests, jikan, state)


def due(path, now=None, every=86400):
    """Whether the daily work should make the marks again: none yet, a day old, or a list Jikan did
    not give last time (its retry, within the hour)."""
    now = time.time() if now is None else now
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return True
    if not isinstance(data, dict) or data.get("version") != VERSION:
        return True
    if now - (data.get("made") or 0) >= every:
        return True
    return bool(data.get("retry")) and now >= data["retry"]


def made(path):
    """When the marks file was made (epoch seconds), or None."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return None
    return data.get("made") if isinstance(data, dict) and data.get("version") == VERSION else None


def _id(value):
    try:
        number = int(str(value).strip())
    except (TypeError, ValueError):
        return None
    return number if number > 0 else None
