"""Kodyfin Wrapped in the service (kodyfin.wrapped, kodyfin.playlog).

- The play log: what JellyCon plays from the server ticks a kodyfin.playlog.Tracker at each look of the loop
  (nowplaying.py), and each play that ends is a line of this add-on's playlog.jsonl.
- The summaries: with the daily work (hourly, while Kodi is idle), the summaries offered that day that are
  missing are worked out from Jellyfin's played items since the period began, Trakt's history while an
  account is connected and the log, all read only; then their cards' lines are asked of Gemini at the
  service's turn while the AI is on and has a key, again a day later when that failed. wrapped.json in the
  plugin's profile, which Ajustes reads.
- The notice: a new summary is told once on Inicio ("Ya está tu resumen de noviembre"), as someone is there:
  while one waits, the loop looks every few seconds and sets Inicio's notice (kodyfin.notice, the skin's
  Timers.xml puts it away) once Inicio is on show with no dialog over it, a key was pressed lately and no
  other notice is up.
Nothing personal is logged: counts, tokens and times.
"""

import datetime
import os
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import jellyfin, playlog, rows, serverindex, wrapped
from resources.lib.nolock import HOME, holds

PLUGIN = "plugin.video.kodyfin"
PATH = "special://profile/addon_data/{}/{}".format(PLUGIN, wrapped.FILENAME)
INDEX = "special://profile/addon_data/{}/{}".format(PLUGIN, serverindex.FILENAME)
LOG = "special://profile/addon_data/service.kodyfin/" + playlog.FILENAME
SAVINGS = "special://profile/addon_data/service.kodyfin/" + playlog.SAVINGS
DISCOVERY = "special://profile/addon_data/{}/discovery.json".format(PLUGIN)  # kodyfin.discovery.FILENAME
FOLLOWING = "special://profile/addon_data/{}/following.json".format(PLUGIN)  # kodyfin.following.FILENAME
SUGGESTED = 3  # Si te gustó's titles
PAGE = 500  # played items per request
CHUNK = 100  # ids per /Items?ids= request
NOTICE_EVERY = 3.0  # seconds between two looks while a notice waits
NOTICE_IDLE = 20  # a key pressed less than this many seconds ago: someone is there
# Inicio on show with nothing over it, and no notice of its own up (none yet, or the last one put away)
NOTICE_FREE = ("Window.IsActive(home) + !System.HasActiveModalDialog + !System.ScreenSaverActive + "
               "[String.IsEmpty(Window(Home).Property(kodyfin.notice)) | "
               "!String.IsEmpty(Window(Home).Property(kodyfin.noticeoff))]")
READY, YEAR_READY = 32800, 32801  # this add-on's strings: the notice
MONTHS = 21  # Kodi's January; its months follow
LOCK = threading.Lock()  # the file, between the daily thread and the loop's notice


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: wrapped: " + message, level)


def path():
    return xbmcvfs.translatePath(PATH)


# ----- the play log -------------------------------------------------------------------------------

class PlayLog(object):
    """The log's side of what plays: tick() at each look while a video plays, stop() when it stops."""

    def __init__(self):
        self.tracker = playlog.Tracker()
        self.file = xbmcvfs.translatePath(LOG)

    def tick(self, item_id, playing):
        self.write(self.tracker.tick(item_id or None, playing, time.time(), time.monotonic()))

    def stop(self):
        self.write(self.tracker.stop())

    def write(self, entry):
        if not entry:
            return
        try:
            playlog.append(self.file, entry)
        except OSError as error:
            log("the play log: {}".format(error), xbmc.LOGWARNING)


def note_saving(kind, seconds, episodes=0):
    """What a skip saved (skips.py): kind "skip" (signed: a jump back takes its time off), "credits" or
    "filler", as a line of savings.jsonl."""
    if not seconds:
        return
    try:
        playlog.append(xbmcvfs.translatePath(SAVINGS), {"at": int(time.time()), "kind": kind,
                                                       "seconds": int(round(seconds)), "episodes": int(episodes)})
    except OSError as error:
        log("the savings: {}".format(error), xbmc.LOGWARNING)


# ----- the summaries ------------------------------------------------------------------------------

def ai_settings():
    """(key, model, on): the plugin's gemini_key, gemini_model and ai_on, as the AI's daily pass reads them."""
    from resources.lib import aipass
    return aipass.settings()


def wanted(today=None, now=None):
    """Whether the daily work has something to do here: a summary offered today and not worked out yet, or
    lines of Gemini's due."""
    today = today or datetime.date.today()
    data = wrapped.read(path())
    if wrapped.missing(data, today):
        return True
    key, _, on = ai_settings()
    now = now or time.time()
    return bool(key and on) and any(wrapped.ai_due(summary, now) for summary in wrapped.ready(data, today))


def _all_played(ask, api, item_type, since):
    found, start = [], 0
    while True:
        page = ask(api.played, item_type, start, PAGE, since, "ProviderIds,Genres")
        found.extend(page)
        if len(page) < PAGE:
            return found
        start += PAGE


def _items(ask, api, ids, fields):
    ids = sorted(set(item_id for item_id in ids if item_id))
    return [item for begin in range(0, len(ids), CHUNK) for item in ask(api.items, ids[begin:begin + CHUNK], fields, "")]


def gather(period, api, ask, trakt_session=None, index_path=None):
    """(a period's summary, or None when too little was watched (kodyfin.wrapped.summarize); how many plays;
    how many of Trakt's). A month's plays are read from the month before too, for the comparison. ask(call,
    *args) makes each request after the daily work's pause."""
    start, end = wrapped.epoch_of(period.start), wrapped.epoch_of(period.end)
    first = start
    if period.kind == "month":
        first = wrapped.epoch_of((period.start - datetime.timedelta(days=1)).replace(day=1))
    since = serverindex.stamp(datetime.datetime.fromtimestamp(first, datetime.timezone.utc).replace(tzinfo=None))
    played = _all_played(ask, api, "Movie", since) + _all_played(ask, api, "Episode", since)
    in_progress = ask(api.in_progress)
    entries = playlog.read(xbmcvfs.translatePath(LOG), since=first, until=end)
    logged_items = {item["Id"]: item for item in _items(ask, api, [entry["id"] for entry in entries],
                                                        "ProviderIds,Genres")}
    episodes = played + in_progress + list(logged_items.values())
    series = {item["Id"]: item for item in _items(ask, api, [item.get("SeriesId") for item in episodes
                                                             if item.get("Type") == "Episode"], "ProviderIds,Genres")}
    anime = set()
    index = serverindex.open_ready(index_path or xbmcvfs.translatePath(INDEX), api)
    if index:
        try:
            anime = index.ids_in(rows.named_ids(ask(api.views), "anime"))
        finally:
            index.close()
    history = []
    if trakt_session is not None and trakt_session.connected():
        from kodyfin import trakt
        from resources.lib import traktservice
        try:
            for kind in ("movies", "episodes"):
                history += ask(trakt_session.call, "history", kind, None, trakt.stamp(first))
        except (trakt.TraktError, traktservice.Unavailable) as error:
            log("Trakt's history: {}; the summary goes without it".format(error), xbmc.LOGWARNING)
            history = []
    ask(lambda: None)  # the work of a year's plays gives way to a user coming back before it starts...
    plays = wrapped.plays_of(first, end, played, in_progress, series,
                             [(entry, logged_items.get(entry["id"])) for entry in entries], history, anime)
    ask(lambda: None)  # ...and between its steps
    current = [play for play in plays if play.when >= start]
    summary = wrapped.summarize(current, period)
    if summary:
        if period.kind == "month":
            summary["previous"] = wrapped.previous_of([play for play in plays if play.when < start])
        summary["saved"] = wrapped.savings_of(playlog.read_savings(xbmcvfs.translatePath(SAVINGS), start, end))
        summary["unfinished"] = wrapped.unfinished_of(current, series)
        summary["suggest"] = suggestions()
        summary["coming"] = coming(period)
        summary["art"] = pictures(wrapped.pictured(summary), api, ask)
    return summary, len(current), len(history)


def suggestions():
    """Si te gustó: today's Porque viste (the daily rows' discovery.json): its title, and its first titles, which
    nobody here has watched."""
    from kodyfin import discovery
    data = discovery.read(xbmcvfs.translatePath(DISCOVERY)) or {}
    because, ids = data.get("because") or {}, (data.get("rows") or {}).get("because") or []
    if not because.get("title") or not ids:
        return {}
    return {"title": because["title"], "ids": ids[:SUGGESTED]}


def coming(period):
    """What airs in the month after the period, of the series followed (kodyfin.following's ledger)."""
    from kodyfin import following
    after = period.end
    until = (after + datetime.timedelta(days=32)).replace(day=1)
    return wrapped.coming_of(following.load(xbmcvfs.translatePath(FOLLOWING)), after, until)


def pictures(ids, api, ask):
    """{id: {"name", "year", "kind", "poster", "backdrop"}} of the titles the cards show: the server's names and
    picture tags, a request a hundred at most."""
    found = {}
    for begin in range(0, len(ids), CHUNK):
        for item in ask(api.items, ids[begin:begin + CHUNK], "", "Primary,Backdrop"):
            backdrops = item.get("BackdropImageTags") or []
            found[item["Id"]] = {"name": item.get("Name") or "", "year": item.get("ProductionYear"),
                                 "kind": item.get("Type") or "", "poster": (item.get("ImageTags") or {}).get("Primary", ""),
                                 "backdrop": backdrops[0] if backdrops else ""}
    return found


def make(api, pause, trakt_session=None, today=None):
    """Works out the summaries due and asks for their lines; True when a new one is ready to be told.
    pause(): the daily work's pause before each request, True when Kodi closes."""
    today = today or datetime.date.today()

    def ask(call, *args):
        if pause():
            raise Stopped()
        return call(*args)

    with LOCK:
        data = wrapped.read(path())
    new = False
    for period in wrapped.missing(data, today):
        started = time.monotonic()
        try:
            summary, plays, history = gather(period, api, ask, trakt_session)
        except Stopped:
            return new
        except jellyfin.JellyfinError as error:
            log("{}: {}".format(wrapped.key_of(period), error), xbmc.LOGWARNING)
            return new
        key = wrapped.key_of(period)
        with LOCK:
            data = wrapped.read(path())
            data["summaries"][key] = summary or {"empty": True}
            wrapped.keep_offered(data, today)
            wrapped.write(path(), data)
        new = new or bool(summary)
        log("{} worked out: {} plays ({} of Trakt's), {} cards, {:.1f} s".format(
            key, plays, history, len(wrapped.cards(summary)) if summary else "no", time.monotonic() - started))
    lines(today)
    return new


def lines(today, now=None):
    """Asks Gemini for the lines of the summaries due, at the service's turn; with the AI off or no key the
    cards keep their own words."""
    from kodyfin import ai
    key, model, on = ai_settings()
    with LOCK:
        data = wrapped.read(path())
    due = [summary for summary in wrapped.ready(data, today) if wrapped.ai_due(summary, now or time.time())]
    if not due:
        return
    if not (key and on):
        return
    client = ai.Client(key, model)
    try:
        for summary in due:
            try:
                with ai.TURN:
                    texts, answer = wrapped.ask(client, summary)
            except ai.AiError as error:
                wrapped.settle_ai(summary, time.time(), error=error)
                log("{}: no lines ({}): {}".format(summary["key"], error.kind, error), xbmc.LOGWARNING)
            else:
                wrapped.settle_ai(summary, time.time(), texts=texts)
                log("{}: {} lines of {} kept; {} tokens in, {} out; {:.1f} s".format(
                    summary["key"], len(texts), len(wrapped.written_cards(summary)), answer.usage.get("prompt"),
                    answer.usage.get("output"), answer.seconds))
            with LOCK:
                stored = wrapped.read(path())
                if summary["key"] in stored["summaries"]:
                    stored["summaries"][summary["key"]] = summary
                    wrapped.write(path(), stored)
    finally:
        client.close()


class Stopped(Exception):
    """Kodi is closing: the work stops before the next request."""


# ----- the notice ---------------------------------------------------------------------------------

def month_name(number):
    """Kodi's name of a month, in the user's language; lower case in Spanish, as in a sentence."""
    name = xbmc.getLocalizedString(MONTHS + number - 1)
    return name.lower() if xbmc.getLanguage(xbmc.ISO_639_1) == "es" else name


def notice_line(summary):
    addon = xbmcaddon.Addon()
    if summary["kind"] == "year":
        return addon.getLocalizedString(YEAR_READY)
    return addon.getLocalizedString(READY).format(month_name(int(summary["start"][5:7])))


class Notice(object):
    """The notice of a new summary, told once as someone is on Inicio (tick from the loop)."""

    def __init__(self):
        self.waiting = None  # the summary's key
        self.next_look = 0.0
        self.look_again()

    def look_again(self):
        """The newest summary not yet told, from the file: at start and after the daily work made one."""
        try:
            with LOCK:
                data = wrapped.read(path())
            told = set(data.get("noticed") or ())
            found = [summary for summary in wrapped.ready(data, datetime.date.today()) if summary["key"] not in told]
            self.waiting = found[0]["key"] if found else None
        except Exception:  # a bug here must not stop the service
            log(traceback.format_exc(), xbmc.LOGERROR)
            self.waiting = None

    def tick(self, now):
        if not self.waiting or now < self.next_look:
            return
        self.next_look = now + NOTICE_EVERY
        if xbmc.getGlobalIdleTime() > NOTICE_IDLE or not holds(NOTICE_FREE):
            return
        with LOCK:
            data = wrapped.read(path())
            summary = data["summaries"].get(self.waiting)
            if summary and not summary.get("empty"):
                # The year's notice names Kodyfin's year; with it, November's summary goes untold
                data["noticed"] = sorted(set(data["noticed"]) | {summary["key"]} | (
                    {key for key in data["summaries"]} if summary["kind"] == "year" else set()))
                wrapped.write(path(), data)
        self.waiting = None
        if summary and not summary.get("empty"):
            HOME.clearProperty("kodyfin.noticeoff")
            HOME.setProperty("kodyfin.notice", notice_line(summary))
            log("{}: told on Inicio".format(summary["key"]))
        self.look_again()
