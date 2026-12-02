"""Trakt in the service (spec: Playback service, Trakt): what plays goes to Trakt, and with the
user's OK what is watched elsewhere comes back to Jellyfin as played marks.

- Session: the account Ajustes connected (account.json in the trakt folder) and a client for it,
  shared by two threads, one request at a time. It refreshes the 7-day token two days before it
  ends, marks the account lost when Trakt no longer takes the single-use refresh token (Ajustes
  then asks to connect again), and leaves Trakt alone for a while after a failure: Retry-After
  when Trakt says it, else from 30 s doubling to 30 minutes, with jitter.
- Live, a thread of its own: what plays, as it plays (Scrobbler hands it the scrobbles of what
  JellyCon plays from the server, never another file), and the ratings the three buttons leave
  in the outbox. A stop past 80 % that cannot reach Trakt waits as a play for the history.
- The look, in service.py's index thread while Kodi is idle (on start, after a wake, then every
  few hours): Trakt's activities, then its watched lists and ratings when they moved (the sync and
  the daily rows read them), and once a day its calendar of the account's shows (Próximamente, read
  only: kodyfin.upcoming). With the service's trakt_sync switch on (Ajustes: Sincronizar lo visto
  con Trakt), both ways, Trakt's first:
  - Trakt to Jellyfin (pull): what Trakt has watched since the last import, matched exactly
    (kodyfin.traktimport) and marked played in Jellyfin at Trakt's date, every copy; never an
    unmark, never a resume point. The first import reads Trakt's whole history.
  - Jellyfin to Trakt (catch-up): Jellyfin's plays since the last one that Trakt has not got, in
    batches of 50. What Trakt already lists is never sent again, whichever device or app sent it
    (an episode found by its own ids), and a play the import brought is in the ledger at Trakt's
    date: it never goes back.
- What it keeps (state.json): the ledger, plays waiting for the history, the ratings kodyfin
  sent, where the next catch-up starts, what the last import saw and its notes, for one Trakt
  account; Desconectar deletes it all.
"""

import datetime
import json
import os
import queue
import random
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import jellyfin, outside, serverindex, trakt, traktimport, traktsync, upcoming

PLUGIN = "plugin.video.kodyfin"
INDEX = "special://profile/addon_data/{}/{}".format(PLUGIN, serverindex.FILENAME)
STATE = "state.json"
WATCHED = "watched.json"  # Trakt's watched lists, by key (traktsync.Watched)
RATINGS = "ratings.json"  # Trakt's ratings, small (traktsync.rated), for the daily rows
WATCHED_AT = 80.0  # percent: a stop past it is a play on Trakt
WAIT_FIRST, WAIT_MOST = 30.0, 1800.0  # s: the backoff after a failure, doubling between them
OUTBOX_EVERY = 5.0  # s between two looks at the outbox
CONNECTED_EVERY = 5.0  # s the scrobbler trusts what it read of the account
WAITING_DAYS = 30  # a play that waited this long for Trakt goes
PAGE = 500  # Jellyfin's played items per request
CHUNK = 100  # series per request
RATED = (("movies", "rated_at"), ("shows", "rated_at"))


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: trakt: " + message, level)


def folder():
    return xbmcvfs.translatePath(trakt.FOLDER)


def client_id():
    """The app's client id, the plugin's setting (entered on the device, never in the repo)."""
    try:
        return xbmcaddon.Addon(PLUGIN).getSetting("trakt_client_id").strip()
    except RuntimeError:
        return ""


def sync_on():
    """The service's trakt_sync switch: what is watched goes both ways, Trakt to Jellyfin and
    Jellyfin to Trakt (off until the user turns it on in Ajustes: the first sync of each way moves
    a whole history, so it waits for their OK)."""
    try:
        return xbmcaddon.Addon().getSettingBool("trakt_sync")
    except (RuntimeError, TypeError):
        return False


def server_url():
    try:
        return xbmcaddon.Addon(PLUGIN).getSetting("server_url")
    except RuntimeError:
        return ""


def read_json(path):
    try:
        with open(path, encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


def write_json(path, data):
    """A file of the trakt folder, written whole, and only while an account is connected there."""
    if not still_connected(os.path.dirname(path)):
        return
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path + ".tmp", "w", encoding="utf-8") as stored:
        json.dump(data, stored, separators=(",", ":"))
    os.replace(path + ".tmp", path)


class Unavailable(Exception):
    """No account works, or Trakt is left alone for a while after a failure."""


def still_connected(path, owner=None):
    """The account file is there (for that owner, its username): nothing is written to the trakt
    folder once Desconectar emptied it, even by work that began before."""
    account = trakt.read_account(path)
    return bool(account) and (owner is None or owner in (account.get("username"), account.get("session")))


# ----- the account and its client ---------------------------------------------------------------

class Session(object):
    """The connected account and one request at a time, from any thread."""

    def __init__(self, path=None, version=""):
        self.path = path or folder()
        self.version = version
        self.lock = threading.RLock()
        self.retry_at = 0.0
        self.failures = 0
        self.seen = (None, None)  # (the account file's bytes, the account)
        self.api = None
        self.checked = (0.0, False)  # (when, connected) for the scrobbler's ticks

    def account(self):
        """The account file as it is now: parsed again whenever its bytes changed. Not by its mtime:
        two writes within one tick of the file system's clock (the service's own renewal, then
        Ajustes connecting) share one, and the second went unseen. The file is a few hundred bytes."""
        try:
            with open(os.path.join(self.path, trakt.ACCOUNT), "rb") as handle:
                stamp = handle.read()
        except OSError:
            stamp = None
        with self.lock:
            if stamp != self.seen[0]:
                self.seen = (stamp, trakt.read_account(self.path) if stamp else None)
                if self.api:
                    self.api.close()
                self.api = None
            return self.seen[1]

    def connected(self):
        account = self.account()
        return bool(account and not account.get("lost") and client_id())

    def connected_lately(self):
        """connected(), read at most every CONNECTED_EVERY: the scrobbler asks twice a second."""
        now = time.monotonic()
        if now - self.checked[0] > CONNECTED_EVERY:
            self.checked = (now, self.connected())
        return self.checked[1]

    def call(self, name, *args):
        """One request (a method of trakt.Client) with a fresh token. Raises trakt.TraktError, or
        Unavailable when no account works or Trakt is left alone for now."""
        with self.lock:
            account = self.account()
            if not account or account.get("lost"):
                raise Unavailable("no account")
            if time.monotonic() < self.retry_at:
                raise Unavailable("waiting after a failure")
            if not self.api:
                self.api = trakt.Client(client_id(), account["access_token"], version=self.version, timeout=15)
            if trakt.refresh_due(account):
                account = self._refresh(account)
            try:
                result = getattr(self.api, name)(*args)
            except trakt.TraktError as error:
                if error.signed_out and account.get("refresh_token"):
                    account = self._refresh(account)  # the token went early: once more with a new one
                    try:
                        result = getattr(self.api, name)(*args)
                    except trakt.TraktError as again:
                        self._failed(again, name)
                        raise
                else:
                    self._failed(error, name)
                    raise
            self.failures = 0
            return result

    def _failed(self, error, name):
        """Trakt asks for the log the status, X-Ratelimit and Retry-After of a failure."""
        log("{}: {}{}{}".format(name, error, " (Retry-After {} s)".format(error.retry_after) if error.retry_after else "",
                                " (X-Ratelimit {})".format(error.limit) if error.limit else ""), xbmc.LOGWARNING)
        if error.temporary:
            wait = error.retry_after or min(WAIT_MOST, WAIT_FIRST * 2 ** self.failures) * random.uniform(1.0, 1.25)
            self.retry_at = time.monotonic() + wait
            self.failures += 1

    def _refresh(self, account):
        """A new token for the refresh token, written back unless Ajustes changed the account
        meanwhile. A refresh Trakt turns down (400 invalid_grant) loses the account."""
        try:
            answer = self.api.refresh(account["refresh_token"])
        except trakt.TraktError as error:
            if error.temporary:
                self._failed(error, "refresh")
                raise
            log("the token was not renewed ({}): connect again in Ajustes".format(error), xbmc.LOGWARNING)
            current = trakt.read_account(self.path)
            if current and current.get("session") == account.get("session"):
                trakt.write_account(self.path, dict(current, lost=True))
            self.seen = (None, None)
            raise
        current = trakt.read_account(self.path)
        if not current or current.get("session") != account.get("session"):
            raise Unavailable("the account changed meanwhile")
        renewed = trakt.refreshed(current, answer)
        trakt.write_account(self.path, renewed)
        self.seen = (None, None)
        self.account()
        self.api = trakt.Client(client_id(), renewed["access_token"], version=self.version, timeout=15)
        log("token renewed")
        return renewed


class State(object):
    """state.json, for the account connected: the ledger, plays waiting for the history, the
    ratings kodyfin sent ({key: rating}), where the next catch-up starts and Trakt's activities
    when its lists were read. Another account starts from nothing; none, nothing is written."""

    def __init__(self, path=None):
        self.path = os.path.join(path or folder(), STATE)
        self.lock = threading.RLock()
        self.owner = None
        self._load(read_json(self.path) or {})

    def _load(self, data):
        self.owner = data.get("owner")
        self.ledger = traktsync.Ledger(data.get("ledger"))
        self.waiting = [entry for entry in data.get("waiting") or [] if isinstance(entry, dict) and entry.get("ref")]
        self.rated = dict(data.get("rated") or {})
        self.since = data.get("since")
        self.source = data.get("source")
        self.activities = data.get("activities")
        # Trakt to Jellyfin: what the last complete import saw of Trakt ({"films", "episodes"}, None
        # before the first), and Trakt's activities then
        self.pulled = data.get("pulled")
        self.pulled_at = data.get("pulled_at")

    def bind(self, account):
        """Use the state of this account (its username): another one's goes."""
        owner = (account or {}).get("username") or (account or {}).get("session")
        with self.lock:
            if owner != self.owner:
                stored = read_json(self.path) or {}
                self._load(stored if stored.get("owner") == owner else {})
                self.owner = owner
            return owner is not None

    def save(self):
        with self.lock:
            if not self.owner or not still_connected(os.path.dirname(self.path), self.owner):
                return  # disconnected meanwhile: Desconectar took the folder's files away
            cutoff = time.time() - WAITING_DAYS * 86400
            self.waiting = [entry for entry in self.waiting if entry.get("at", 0) > cutoff]
            write_json(self.path, {"owner": self.owner, "ledger": self.ledger.data(), "waiting": self.waiting,
                                   "rated": self.rated, "since": self.since, "source": self.source,
                                   "activities": self.activities, "pulled": self.pulled,
                                   "pulled_at": self.pulled_at})


# ----- what plays: the scrobbles ------------------------------------------------------------------

def from_server(playing_file):
    """The file streams from the plugin's Jellyfin server (traktsync.same_server): a local file,
    such as the test video, never reaches Trakt, whatever JellyCon's properties say."""
    return traktsync.same_server(playing_file, server_url())


class Scrobbler(object):
    """NowPlaying's side of the scrobbles: the playback's ticks into traktsync.Scrobble, its events
    to the live thread while an account is connected."""

    def __init__(self, session, live):
        self.session, self.live = session, live
        self.machine = traktsync.Scrobble()

    def tick(self, key, ref, paused, position, total):
        events = self.machine.tick(key, ref, paused, position, total, time.monotonic(), time.time())
        if events and self.session.connected_lately():
            self.live.post(events)

    def stop(self):
        events = self.machine.stop(time.time())
        if events and self.session.connected_lately():
            self.live.post(events)


class Live(threading.Thread):
    """Scrobbles as they come, then the outbox's ratings and the plays waiting for the history. held:
    whether the frame-rate diagnosis holds Trakt (service.py's DIAG): what comes meanwhile waits."""

    def __init__(self, session, state, held=lambda: False):
        super().__init__(name="kodyfin-trakt", daemon=True)
        self.session, self.state, self.held = session, state, held
        self.events = queue.Queue()
        self.next_look = 0.0

    def post(self, events):
        for event in events:
            self.events.put(event)

    def run(self):
        monitor = xbmc.Monitor()
        while not monitor.abortRequested():
            if self.held():
                if monitor.waitForAbort(1.0):
                    break
                continue
            try:
                event = self.events.get(timeout=1.0)
            except queue.Empty:
                event = None
            try:
                if event:
                    self.send(event)
                elif time.monotonic() >= self.next_look:
                    self.next_look = time.monotonic() + OUTBOX_EVERY
                    if self.session.connected() and self.state.bind(self.session.account()):
                        self.rate() or self.seen() or self.catch_up_waiting()
                    else:
                        self.drop_outbox()
            except Exception:  # a bug here must not end the scrobbles
                log(traceback.format_exc(), xbmc.LOGERROR)

    def send(self, event):
        if not self.session.connected() or not self.state.bind(self.session.account()):
            return
        title = trakt.keys_of(event.ref)[0]
        try:
            answer = self.session.call("scrobble", event.action, trakt.scrobble_body(event.ref, event.progress))
        except (trakt.TraktError, Unavailable) as error:
            if event.action == "stop" and event.progress >= WATCHED_AT:
                with self.state.lock:
                    self.state.waiting.append({"ref": event.ref, "at": int(event.ended), "from": int(event.began)})
                    self.state.save()
                log("{} {}: kept for the history ({})".format(event.action, title, error))
            elif isinstance(error, Unavailable):
                log("{} {}: not sent ({})".format(event.action, title, error))
            return
        action = (answer or {}).get("action")
        if event.action == "stop" and action in ("scrobble", "duplicate"):
            with self.state.lock:
                self.state.ledger.add(trakt.keys_of(event.ref), event.began, event.ended)
                self.state.save()
        log("{} {} at {:.0f} %: {}".format(event.action, title, event.progress, action or "ignored"))

    def rate(self):
        """The oldest rating in the outbox. True when it did something (one request at most)."""
        jobs = trakt.pending_ratings(self.session.path)
        if not jobs:
            return False
        path, job = jobs[0]
        if job is None:
            remove(path)
            return True
        ref = {"movie": job["title"]} if job["kind"] == "movies" else {"show": job["title"]}
        keys = trakt.keys_of(ref)
        if not keys:
            remove(path)
            return True
        try:
            if job.get("rating") is not None:
                self.session.call("add_ratings", trakt.rating_body(job["kind"], job["title"], job["rating"], job.get("at")))
                with self.state.lock:
                    self.state.rated[keys[0]] = job["rating"]
            else:
                # Taken back: only a rating kodyfin gave, and only while Trakt still holds that one
                # (one the user gave on Trakt since stays, as Nuvio Arc does it)
                sent = self.state.rated.get(keys[0])
                held = trakt_rating(self.session.path, keys)
                if sent is not None and held in (None, sent):
                    self.session.call("remove_ratings", trakt.rating_body(job["kind"], job["title"]))
                with self.state.lock:
                    self.state.rated.pop(keys[0], None)
        except Unavailable:
            return True
        except trakt.TraktError as error:
            if error.temporary:
                return True
            log("rating {}: dropped ({})".format(keys[0], error), xbmc.LOGWARNING)
        else:
            log("rating {}: {}".format(keys[0], job.get("rating") or "taken back"))
        self.state.save()
        remove(path)
        return True

    def seen(self):
        """The oldest title marked Ya la he visto on an outside card, to the history: a film, or a whole
        series. True when it did something (one request at most)."""
        jobs = trakt.pending_seen(self.session.path)
        if not jobs:
            return False
        path, job = jobs[0]
        if job is None:
            remove(path)
            return True
        name = "{}:{}".format(job["media"], job["tmdb"])
        try:
            self.session.call("add_history", trakt.seen_body(job["media"], job["tmdb"], job.get("title"), job.get("year"),
                                                             job.get("at")))
        except Unavailable:
            return True
        except trakt.TraktError as error:
            if error.temporary:
                return True
            log("Ya la he visto {}: dropped ({})".format(name, error), xbmc.LOGWARNING)
        else:
            log("Ya la he visto {}: in the history".format(name))
        remove(path)
        return True

    def catch_up_waiting(self):
        """The plays past 80 % whose stop did not reach Trakt, as plays for its history."""
        with self.state.lock:
            waiting = list(self.state.waiting[:traktsync.BATCH])
        if not waiting:
            return False
        try:
            self.session.call("add_history", trakt.history_body([(entry["ref"], entry["at"]) for entry in waiting]))
        except (trakt.TraktError, Unavailable):
            return True
        with self.state.lock:
            for entry in waiting:
                self.state.ledger.add(trakt.keys_of(entry["ref"]), entry.get("from", entry["at"]), entry["at"])
            self.state.waiting = self.state.waiting[len(waiting):]
            self.state.save()
        log("{} plays that had waited sent to the history".format(len(waiting)))
        return True

    def drop_outbox(self):
        """Ratings and Ya la he visto left while connected go once nothing is: they are sent only while
        connected."""
        for path, _ in trakt.pending_ratings(self.session.path) + trakt.pending_seen(self.session.path):
            remove(path)


def remove(path):
    try:
        os.remove(path)
    except OSError:
        pass


def trakt_rating(path, keys):
    """What Trakt held for a title when its ratings were last read (ratings.json), or None."""
    for row in read_json(os.path.join(path, RATINGS)) or []:
        kind = "movie" if row.get("kind") == "Movie" else "show"
        row_keys = {"{}:{}:{}".format(kind, name, row[name]) for name in ("tmdb", "imdb", "tvdb") if row.get(name)}
        if row_keys & set(keys):
            return row.get("rating")
    return None


# ----- the daily work: Trakt's lists, and the catch-up --------------------------------------------

class Stopped(Exception):
    """Kodi is closing, or someone uses it: the work goes on another time."""


def daily(session, state, plugin_client, pause, index_path=None):
    """Trakt's lists when they moved, then with the user's OK both ways, Trakt to Jellyfin first
    (what is new on Trakt when it moved; what waits for the server on every look).
    pause() before each request: True stops the work (Kodi closes, or someone uses it). Returns
    (got to the end, how many items were marked played in Jellyfin)."""
    if not session.connected() or not state.bind(session.account()):
        return True, 0

    def ask(name, *args):
        """A request to Trakt, after the pause; none once the account is gone."""
        if pause():
            raise Stopped()
        if not still_connected(session.path):
            raise Unavailable("disconnected meanwhile")
        return session.call(name, *args)

    def ask_jellyfin(call, *args):
        """A request to Jellyfin, after the same pause."""
        if pause():
            raise Stopped()
        return call(*args)

    marked = 0
    try:
        activities = ask("last_activities")
        watched_path = os.path.join(session.path, WATCHED)
        stored = read_json(watched_path)
        lists = None
        pulling = sync_on() and traktsync.activities_changed(state.pulled_at, activities)
        if traktsync.activities_changed(state.activities, activities) or not isinstance(stored, dict) or pulling:
            lists = (ask("watched", "movies"), ask("watched", "shows"), ask("watched_episodes"))
            watched = traktsync.Watched.from_trakt(*lists)
            write_json(watched_path, watched.data())
            log("watched lists read: {} keys".format(len(watched.data())))
        else:
            watched = traktsync.Watched(stored)
        # The films and series watched, small, for the pages that suggest titles of the user's services
        titles_path = os.path.join(session.path, outside.TRAKT_TITLES)
        if lists is not None or not os.path.exists(titles_path):
            write_json(titles_path, {"titles": [list(pair) for pair in sorted(watched.titles())]})
        # Próximamente: the account's shows airing this month, read once a day (kodyfin.upcoming)
        calendar_path = os.path.join(session.path, upcoming.CALENDAR)
        today = datetime.date.today()
        if upcoming.calendar_due(read_json(calendar_path), today):
            shows = upcoming.calendar_shows(ask("calendar", (today - datetime.timedelta(days=1)).isoformat(),
                                                upcoming.CALENDAR_DAYS))
            write_json(calendar_path, {"day": today.isoformat(), "shows": shows})
            log("calendar read: {} episodes".format(len(shows)))
        ratings_path = os.path.join(session.path, RATINGS)
        if traktsync.activities_changed(state.activities, activities, RATED) or not os.path.exists(ratings_path):
            rated = traktsync.rated(ask("ratings", "movies"), ask("ratings", "shows"))
            write_json(ratings_path, rated)
            log("ratings read: {}".format(len(rated)))
        with state.lock:
            state.activities = activities
            state.save()
        if sync_on():
            # Trakt moved: what is new on it; else what waits for the server, if anything does
            if pulling or traktimport.waits(state.pulled):
                done = pull(state, lists if pulling else None, plugin_client, ask, ask_jellyfin, index_path)
                if done is not None:  # without a server index yet, the import waits for the next look
                    marked = done
                    if pulling:
                        with state.lock:
                            state.pulled_at = activities
                            state.save()
            catch_up(state, watched, plugin_client, ask, ask_jellyfin)
    except Stopped:
        return False, marked
    except Unavailable as error:
        log("look: {}".format(error))
        return False, marked
    except (trakt.TraktError, jellyfin.JellyfinError, OSError) as error:
        log("look: {}".format(error), xbmc.LOGWARNING)
        return False, marked
    return True, marked


def pull(state, lists, plugin_client, ask, ask_jellyfin, index_path=None):
    """Trakt to Jellyfin: what Trakt has watched since the last import marked played in Jellyfin,
    at Trakt's date, each mark in the ledger at once under every key of its title (it never goes
    back to Trakt). lists None: Trakt did not move, and only what waits for the server is looked at
    again. Returns how many items were marked, None without a Jellyfin login or a whole server
    index (it waits for the next look)."""
    api = plugin_client()
    index = serverindex.open_ready(index_path or xbmcvfs.translatePath(INDEX), api) if api else None
    if not index:
        log("import: no server index yet")
        return None
    try:
        marks, snapshot, tally = traktimport.plan(lists, state.pulled, api, index,
                                                  lambda item_id: ask("history", "episodes", item_id),
                                                  state.ledger, ask_jellyfin)
    finally:
        index.close()
    marked = 0
    try:
        for mark in marks:
            ask_jellyfin(api.set_played, mark.item_id, True,
                         time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(mark.when)))
            with state.lock:
                if mark.keys:
                    state.ledger.add(mark.keys, mark.when)
                marked += 1
                if marked % 20 == 0:
                    state.save()
    finally:
        if marked % 20:  # stopped halfway (Kodi closes, the service updates): the marks made stay known
            with state.lock:
                state.save()
    with state.lock:
        state.pulled = snapshot
        state.save()
    if lists is not None or marked:
        log("import: " + tally.line() + ("; {} items marked".format(marked) if marked else ""))
    return marked


def catch_up(state, watched, plugin_client, ask, jellyfin_ask):
    """Jellyfin's plays since the last catch-up that Trakt has not got, in batches of 50, each
    with its date. The first one reads everything Jellyfin has as played. ask(name, *args) and
    jellyfin_ask(call, *args) make one request each, after the daily work's pause."""
    api = plugin_client()
    if not api:
        return
    source = serverindex.fingerprint(api)
    with state.lock:
        if state.source != source:  # another server or user: from the start
            state.source, state.since = source, None
    started = time.time()
    items = []
    for kind in ("Movie", "Episode"):
        start = 0
        while True:
            page = jellyfin_ask(api.played, kind, start, PAGE, state.since, "ProviderIds")
            items += page
            if len(page) < PAGE:
                break
            start += PAGE
    series_ids = sorted({item["SeriesId"] for item in items if item.get("Type") == "Episode" and item.get("SeriesId")})
    series = {}
    for begin in range(0, len(series_ids), CHUNK):
        for item in jellyfin_ask(api.items, series_ids[begin:begin + CHUNK], "ProviderIds", ""):
            series[item["Id"]] = item
    found, left = traktsync.plays(items, series)
    wanted = traktsync.due(found, state.ledger, watched)
    sent, missing = 0, 0
    for batch in traktsync.batches(wanted):
        answer = ask("add_history", trakt.history_body([(play.ref, play.when) for play in batch]))
        missing += sum(len(found_list) for found_list in ((answer or {}).get("not_found") or {}).values()
                       if isinstance(found_list, list))
        with state.lock:
            for play in batch:
                state.ledger.add(play.keys, play.when)
            state.save()
        sent += len(batch)
    with state.lock:
        state.since = traktsync.since(started)
        state.save()
    log("catch-up: {} played on Jellyfin as {} titles, {} already on Trakt, {} sent{}{}".format(
        len(items), len(found), len(found) - len(wanted), sent,
        ", {} unknown to Trakt".format(missing) if missing else "",
        ", {} without ids or a date".format(left) if left else ""))


def rows_data(path=None):
    """What the daily rows take from Trakt (dailyrows' trakt): its ratings, kept small, and the
    films and series it has as watched by TMDb id; None while no account is connected."""
    path = path or folder()
    account = trakt.read_account(path)
    if not account or account.get("lost"):
        return None
    ratings = read_json(os.path.join(path, RATINGS))
    watched = read_json(os.path.join(path, WATCHED))
    return {"ratings": ratings if isinstance(ratings, list) else [],
            "watched": sorted(traktsync.Watched(watched if isinstance(watched, dict) else {}).titles()),
            # Próximamente's shows, as the calendar was last read (kodyfin.upcoming)
            "calendar": upcoming.calendar_kept(read_json(os.path.join(path, upcoming.CALENDAR)),
                                               datetime.date.today())}
