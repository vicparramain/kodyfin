"""Trakt: the device login, the account and its token, and the requests kodyfin makes (spec:
Playback service, Trakt).

kodyfin connects as an API app the user creates at developer.trakt.tv (docs/trakt.md), a
Development app, which Trakt issues a client id and no secret. The client id is entered on the
device (the plugin's trakt_client_id setting) and never committed, though it is not a secret.
Every OAuth route lives on auth.trakt.tv and takes the client id alone, as Trakt's API document
has them (developer.trakt.tv/openapi.json, checked by tools/check_server.py).

- Login, Trakt's device flow, the one Trakt names for TVs and media centres (login()): a code of
  about 8 characters, which the user types at the address Trakt gives (auth.trakt.tv/activate) on
  a phone or a computer; kodyfin polls at Trakt's interval until the code is approved, denied or
  expires.
- The access token lasts 7 days and its refresh token is single-use: the service refreshes it
  two days before it ends (refresh_due) and keeps both in the account file, with the account's
  name, which Ajustes shows (account.json in FOLDER).
- What goes to Trakt: scrobbles (start, pause and stop, with the progress), plays added to the
  history with when they were watched, ratings and their removal. Films go by their TMDb, IMDb
  and TVDb ids; episodes by their show's ids, season and number, as Jellyfin's ProviderIds give
  them (media()).
- Ratings (the end of a film, Valorar): No me gusta, Me gusta and Me encanta are 3, 7 and 10 out
  of 10, as Nuvio Arc sends them (RATINGS). queue_rating() leaves one for the service in an
  outbox, which it sends while connected.
- Requests go one at a time: writes at least a second apart (Trakt's AUTHED_API_POST_LIMIT), and
  an answer 429 says in Retry-After how long to wait (TraktError.retry_after); without it, the
  service backs off on its own.

No Kodi imports: the plugin and the service pass the folder, the clock and their dialogs. One
kept-alive connection per host, so a client is not for two threads at once.
"""

import json
import os
import time
import urllib.parse
import uuid
from collections import namedtuple

from . import duplicates

API_HOST = "api.trakt.tv"
AUTH_HOST = "auth.trakt.tv"  # the OAuth routes, as Trakt's API document serves them
API_VERSION = "2"
REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob"  # the app's redirect URI for a device (docs/trakt.md)
ACTIVATE = "https://auth.trakt.tv/activate"  # where Trakt sends users today; its answer says it
# Where the service keeps the account, the outbox and what it sent (Kodi's path: the plugin and the
# service translate it)
FOLDER = "special://profile/addon_data/service.kodyfin/trakt/"
ACCOUNT = "account.json"
OUTBOX = "outbox"
WRITE_GAP = 1.0  # s between two writes: Trakt's AUTHED_API_POST_LIMIT is one a second
REFRESH_BEFORE = 2 * 86400  # s: a 7-day token is refreshed when less than this is left
PAGE = 250  # Trakt's usual most per page
MAX_PAGES = 200  # 50,000 plays of a kind: enough, and never a loop without end
# Jellyfin's DisplayOrder of a series numbered as it aired, as Trakt numbers it ("" is the default)
AIRED_ORDERS = ("", "aired")
# No me gusta, Me gusta, Me encanta, as Nuvio Arc sends its three thumbs (ScoutRatingSyncLogic)
RATINGS = {"dislike": 3, "like": 7, "love": 10}

DeviceCode = namedtuple("DeviceCode", "device_code user_code verification_url expires_in interval")


class TraktError(Exception):
    """Trakt could not be reached (status None) or answered with an error status. retry_after:
    the seconds a 429 asks to wait; limit: Trakt's X-Ratelimit header, for the log."""

    def __init__(self, message, status=None, retry_after=None, limit=None):
        super().__init__(message)
        self.status = status
        self.retry_after = retry_after
        self.limit = limit

    @property
    def temporary(self):
        """Worth sending again later: no answer, too many requests, or Trakt's own trouble."""
        return self.status is None or self.status == 429 or self.status >= 500

    @property
    def signed_out(self):
        """The token no longer works (revoked, or expired with no refresh)."""
        return self.status == 401


class LoginError(Exception):
    """Why a login stopped: "unreachable", "refused" (Trakt does not take the client id),
    "expired" (the code's ten minutes went by), "denied" (the user said no at trakt.tv),
    "used" or "invalid" (a code Trakt no longer knows)."""

    def __init__(self, reason, status=None):
        super().__init__(reason)
        self.reason = reason
        self.status = status


def _retry_after(headers):
    try:
        seconds = int(float(headers.get("retry-after") or 0))
    except (TypeError, ValueError):
        return None
    return seconds if seconds > 0 else None


class Client(object):
    """Trakt's API for one app (client_id) and, once connected, one account (access_token).

    transport(method, host, target, headers, body) -> (status, {header: value}, body bytes), for
    tests; HTTPS by default. clock and sleep pace the writes (tests pass their own)."""

    def __init__(self, client_id, access_token="", version="", timeout=15, transport=None, clock=None, sleep=None):
        self.client_id = (client_id or "").strip()
        self.access_token = access_token or ""
        self.agent = "kodyfin/{}".format(version or "0")
        self.timeout = timeout
        self.transport = transport or self._https
        self.clock = clock or time.monotonic
        self.sleep = sleep or time.sleep
        self._connections = {}
        self._last_write = None
        self.requests = 0

    def close(self):
        for connection in self._connections.values():
            connection.close()
        self._connections = {}

    def _https(self, method, host, target, headers, body):
        import http.client
        for attempt in (0, 1):
            connection = self._connections.get(host)
            reused = connection is not None
            if not reused:
                connection = self._connections[host] = http.client.HTTPSConnection(host, timeout=self.timeout)
            try:
                connection.request(method, target, body=body, headers=headers)
                response = connection.getresponse()
                data = response.read()
            except (http.client.HTTPException, OSError) as error:
                connection.close()
                self._connections.pop(host, None)
                if reused and attempt == 0:
                    continue  # the kept connection had closed meanwhile: once more on a new one
                raise TraktError("{} {}: {}".format(method, target.split("?")[0], error)) from error
            if response.will_close:
                connection.close()
                self._connections.pop(host, None)
            return response.status, dict(response.getheaders()), data

    def _pace(self, method):
        """Writes at least WRITE_GAP apart."""
        if method == "GET":
            return
        if self._last_write is not None:
            wait = WRITE_GAP - (self.clock() - self._last_write)
            if wait > 0:
                self.sleep(wait)
        self._last_write = self.clock()

    def send(self, method, path, body=None, params=None, host=API_HOST, auth=True, expect=()):
        """(status, headers, answer) of one request. A status of 400 or more raises TraktError
        unless it is one of expect. Neither the token nor the client id appear in an error."""
        target = path + ("?" + urllib.parse.urlencode(params) if params else "")
        headers = {"Content-Type": "application/json", "Accept": "application/json", "User-Agent": self.agent,
                   "trakt-api-key": self.client_id, "trakt-api-version": API_VERSION}
        if auth and self.access_token:
            headers["Authorization"] = "Bearer " + self.access_token
        payload = json.dumps(body).encode("utf-8") if body is not None else None
        self._pace(method)
        self.requests += 1
        status, answer_headers, data = self.transport(method, host, target, headers, payload)
        answer_headers = {str(name).lower(): value for name, value in (answer_headers or {}).items()}
        if status >= 400 and status not in expect:
            raise TraktError("{} {}: HTTP {}".format(method, path, status), status, _retry_after(answer_headers),
                             answer_headers.get("x-ratelimit"))
        try:
            text = (data or b"").decode("utf-8")
            answer = json.loads(text) if text.strip() else None
        except ValueError:
            if status < 400:
                raise TraktError("{} {}: not JSON".format(method, path), status)
            answer = None
        return status, answer_headers, answer

    def get(self, path, **params):
        return self.send("GET", path, params=params)[2]

    def post(self, path, body, host=API_HOST, auth=True):
        return self.send("POST", path, body, host=host, auth=auth)[2]

    def _app(self, **fields):
        """A body for the OAuth routes: they take the client id alone (no secret: Trakt issues none
        to an app that signs users in on their own devices)."""
        fields["client_id"] = self.client_id
        return fields

    # ----- the device login ----------------------------------------------------------------

    def device_code(self):
        """A new code for the user to type at Trakt's address. TraktError when Trakt refuses the
        client id (401, 403) or cannot be reached."""
        data = self.post("/oauth/device/code", self._app(), host=AUTH_HOST, auth=False) or {}
        try:
            return DeviceCode(data["device_code"], data["user_code"], data.get("verification_url") or ACTIVATE,
                              int(data.get("expires_in") or 600), max(1, int(data.get("interval") or 5)))
        except (KeyError, TypeError, ValueError) as error:
            raise TraktError("POST /oauth/device/code: {}".format(error)) from error

    def device_token(self, device_code):
        """The token's answer once the user approved the code, None while Trakt waits for them,
        "slow" when kodyfin asks too often. LoginError when the code is denied, expired, used or
        unknown; TraktError when Trakt cannot be reached."""
        status, _, data = self.send("POST", "/oauth/device/token", self._app(code=device_code), host=AUTH_HOST,
                                    auth=False, expect=(400, 404, 409, 410, 418, 429))
        if status == 200 and isinstance(data, dict) and data.get("access_token"):
            return data
        if status == 400:
            return None
        if status == 429:
            return "slow"
        reason = {404: "invalid", 409: "used", 410: "expired", 418: "denied"}.get(status, "refused")
        raise LoginError(reason, status)

    def refresh(self, refresh_token):
        """A new token for the refresh token, which can be used once. TraktError (400) when Trakt
        no longer takes it: the user has to connect again."""
        return self.post("/oauth/token", self._app(refresh_token=refresh_token, redirect_uri=REDIRECT_URI,
                                                   grant_type="refresh_token"), host=AUTH_HOST, auth=False)

    def revoke(self, access_token=None):
        """Desconectar: the token stops working and kodyfin leaves the account's connected apps."""
        self.post("/oauth/revoke", self._app(token=access_token or self.access_token), host=AUTH_HOST, auth=False)

    # ----- the account -----------------------------------------------------------------------

    def settings(self):
        """The account's settings: {"user": {"username", "name", "ids": {"slug"}, "vip"}, ...}."""
        return self.get("/users/settings")

    def last_activities(self):
        """When each kind of data last changed on Trakt: {"movies": {"watched_at", "rated_at"},
        "episodes": {...}, "shows": {"rated_at"}, ...}."""
        return self.get("/sync/last_activities") or {}

    # ----- what kodyfin sends ------------------------------------------------------------------

    def scrobble(self, action, body):
        """start, pause or stop (scrobble_body). Trakt's answer: its action ("start", "pause",
        "scrobble" when a stop past 80 % added a play); {"action": "duplicate"} when that play was
        just added (409); None for a progress under 1 % (422), which Trakt ignores."""
        status, _, data = self.send("POST", "/scrobble/" + action, body, expect=(409, 422))
        if status == 409:
            return dict(data if isinstance(data, dict) else {}, action="duplicate")
        if status == 422:
            return None
        return data or {}

    def add_history(self, body):
        """Plays with when they were watched (history_body): {"added": {"movies", "episodes"},
        "not_found": {...}}."""
        return self.post("/sync/history", body) or {}

    def add_ratings(self, body):
        return self.post("/sync/ratings", body) or {}

    def remove_ratings(self, body):
        return self.post("/sync/ratings/remove", body) or {}

    def watched(self, kind):
        """Everything the account has watched, kind "movies" or "shows" (with its seasons and
        episodes), the last watched first. Not paged."""
        return self.get("/sync/watched/" + kind) or []

    def calendar(self, start_date, days):
        """The episodes airing from start_date ("2026-12-01", a UTC day) for days, of the shows the account
        watched, collected or has on its watchlist: [{"first_aired", "episode": {"season", "number"},
        "show": {"title", "year", "ids"}}]. Read only (Próximamente: kodyfin.upcoming.calendar_shows)."""
        return self.get("/calendars/my/shows/{}/{}".format(start_date, int(days))) or []

    def pages(self, path, params=None, most=MAX_PAGES):
        """Every page of a paged list, PAGE at a time, following X-Pagination-Page-Count."""
        found = []
        for page in range(1, most + 1):
            _, headers, data = self.send("GET", path, params=dict(params or {}, page=page, limit=PAGE))
            data = data if isinstance(data, list) else []
            found.extend(data)
            try:
                pages = int(headers.get("x-pagination-page-count") or 0)
            except ValueError:
                pages = 0
            if not data or (page >= pages if pages else len(data) < PAGE):
                break
        return found

    def watched_episodes(self):
        """Every episode the account has watched, with its own ids, season and number (no show), and
        when it was last watched: [{"last_watched_at", "plays", "episode": {"season", "number",
        "ids"}}], in pages."""
        return self.pages("/sync/watched/episodes")

    def history(self, kind="episodes", item_id=None, start_at=None, most=MAX_PAGES):
        """The account's plays, the latest first: [{"watched_at", "action", "episode", "show"} or
        {"watched_at", "movie"}]. item_id: one item's (its Trakt id), its latest play only;
        start_at: plays watched since then (Trakt's date)."""
        path = "/sync/history/" + kind + ("/{}".format(item_id) if item_id else "")
        if item_id:
            return self.get(path, page=1, limit=1) or []
        return self.pages(path, {"start_at": start_at} if start_at else None, most)

    def ratings(self, kind):
        """Every rating of a kind ("movies", "shows"), in pages: [{"rating", "rated_at", "movie"
        or "show"}]. The rating filter of Trakt's route is left out, which gives them all."""
        return self.pages("/sync/ratings/" + kind)


# ----- the device login, as Ajustes and the setup wizard run it --------------------------------

def login(client, show_code, wait, cancelled, clock=None):
    """Trakt's device flow: a code, shown until the user approves it at trakt.tv/activate, then
    the token's answer. None when cancelled or Kodi closes; LoginError otherwise.

    show_code(DeviceCode) puts the code and the address on screen; wait(seconds) sleeps and
    returns True when Kodi is closing; cancelled() is True once the user closed the dialog. A
    moment without Trakt while polling is waited out; the code's own end is not."""
    clock = clock or time.monotonic
    try:
        code = client.device_code()
    except TraktError as error:
        raise LoginError("refused" if error.status in (401, 403) else "unreachable", error.status) from error
    show_code(code)
    interval, deadline = code.interval, clock() + code.expires_in
    while True:
        if wait(interval) or cancelled():
            return None
        if clock() > deadline:
            raise LoginError("expired")
        try:
            answer = client.device_token(code.device_code)
        except TraktError as error:
            if error.temporary:
                continue
            raise LoginError("refused", error.status) from error
        if answer == "slow":
            interval += 1
        elif answer:
            return answer


# ----- the account file: Ajustes writes it, the service keeps its token fresh -------------------

def token_from(answer, now=None):
    """The token of Trakt's answer (device login or refresh), with when it ends (epoch seconds)."""
    created = int(answer.get("created_at") or now or time.time())
    return {"access_token": answer["access_token"], "refresh_token": answer.get("refresh_token") or "",
            "created_at": created, "expires_at": created + int(answer.get("expires_in") or 0),
            "scope": answer.get("scope") or ""}


def new_account(answer, settings, now=None):
    """The account file's content after a login: the token, the account's name and username (its
    settings), when it was connected, and a session id that tells this connection from the next."""
    now = int(now or time.time())
    user = (settings or {}).get("user") or {}
    account = token_from(answer, now)
    account.update(user=(user.get("name") or "").strip() or user.get("username") or "",
                   username=user.get("username") or ((user.get("ids") or {}).get("slug") or ""),
                   connected_at=now, session=uuid.uuid4().hex, lost=False)
    return account


def refreshed(account, answer, now=None):
    """The account with the token of a refresh."""
    return dict(account, **token_from(answer, now))


def refresh_due(account, now=None):
    """A refresh is due: less than REFRESH_BEFORE is left of the token."""
    now = now or time.time()
    return bool(account.get("refresh_token")) and account.get("expires_at", 0) - now < REFRESH_BEFORE


def name_of(account):
    """What Ajustes shows of a connected account: its name, else its username."""
    return (account or {}).get("user") or (account or {}).get("username") or ""


def _write_json(path, data):
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = "{}.{}.tmp".format(path, uuid.uuid4().hex[:8])
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(data, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)


def _read_json(path):
    try:
        with open(path, encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


def read_account(folder):
    """The account connected, or None. A lost one (its refresh failed) comes back with lost true,
    so Ajustes can ask to connect again."""
    data = _read_json(os.path.join(folder, ACCOUNT))
    return data if isinstance(data, dict) and data.get("access_token") else None


def write_account(folder, account):
    _write_json(os.path.join(folder, ACCOUNT), account)


def forget_account(folder):
    try:
        os.remove(os.path.join(folder, ACCOUNT))
    except OSError:
        pass


def connected(folder):
    """An account is connected and still works (as far as kodyfin knows)."""
    account = read_account(folder)
    return bool(account and not account.get("lost"))


# ----- what Trakt knows a title by -------------------------------------------------------------

def _number(value):
    try:
        number = int(str(value).strip())
    except (TypeError, ValueError):
        return None
    return number if number > 0 else None


def ids_of(item):
    """Trakt's ids of a Jellyfin film or series, from its ProviderIds: {"tmdb": 603, "imdb":
    "tt0133093", "tvdb": 81189}, the ones it has."""
    ids = {}
    for name, provider in (("tmdb", "Tmdb"), ("imdb", "Imdb"), ("tvdb", "Tvdb")):
        value = duplicates.provider_id(item, provider)
        if name == "imdb":
            if value and value.startswith("tt") and value[2:].isdigit():
                ids[name] = value
        elif _number(value):
            ids[name] = _number(value)
    return ids


def _title(item, ids):
    found = {"title": item.get("Name") or "", "ids": ids}
    if item.get("ProductionYear"):
        found["year"] = item["ProductionYear"]
    return found


def aired_order(series):
    """The series is numbered in its aired order (Jellyfin's default DisplayOrder), as Trakt numbers
    it: its season and episode numbers can stand for an episode. Absolute order (anime), DVD and
    the like cannot."""
    return str((series or {}).get("DisplayOrder") or "").strip().lower() in AIRED_ORDERS


def media(item, series=None):
    """What Trakt knows a Jellyfin film or episode by: {"movie": {title, year, ids}}, or for an
    episode its show's ids and its numbers, {"show": {...}, "episode": {"season", "number"}}, with
    the episode's own ids ("ids") when Jellyfin has them, which Trakt is sent instead of the numbers:
    they are exact whatever the order. Numbers alone stand for an episode only in a series in its
    aired order ("aired"). An episode spanning two (IndexNumberEnd) keeps its last number as
    "number_end". None when Trakt could not know it surely: no ids, or no numbers it can trust."""
    kind = item.get("Type")
    if kind == "Movie":
        ids = ids_of(item)
        return {"movie": _title(item, ids)} if ids else None
    if kind != "Episode" or not series:
        return None
    ids = ids_of(series)
    season, number = item.get("ParentIndexNumber"), item.get("IndexNumber")
    if not ids or season is None or number is None:
        return None
    own, aired = ids_of(item), aired_order(series)
    if not own and not aired:
        return None
    episode = {"season": int(season), "number": int(number)}
    if own:
        episode["ids"] = own
    if aired:
        episode["aired"] = True
    end = item.get("IndexNumberEnd")
    if end and int(end) > episode["number"]:
        episode["number_end"] = int(end)
    return {"show": _title(series, ids), "episode": episode}


def kind_of(ref):
    return "movie" if "movie" in ref else "episode"


def _id_keys(prefix, ids, order, suffix=""):
    return ["{}:{}:{}{}".format(prefix, name, str(ids[name]).lower(), suffix) for name in order if ids.get(name)]


def keys_of(ref):
    """The names kodyfin files a title under, one per id it has: "movie:tmdb:603",
    "movie:imdb:tt0133093"; an episode by its show's ids, season and number,
    "episode:tmdb:1396:1:2", then by its own ids, "ep:tvdb:349232" (Trakt's watched episodes
    and history name them so, whatever the numbering); a show itself (a rating) "show:tmdb:1396".
    The first is the one it writes; any of them finds it."""
    if "movie" in ref:
        return _id_keys("movie", ref["movie"].get("ids") or {}, ("tmdb", "imdb", "tvdb"))
    ids = (ref.get("show") or {}).get("ids") or {}
    if "episode" not in ref:
        return _id_keys("show", ids, ("tmdb", "tvdb", "imdb"))
    episode = ref["episode"] or {}
    return (_id_keys("episode", ids, ("tmdb", "tvdb", "imdb"), ":{}:{}".format(episode.get("season"),
                                                                              episode.get("number")))
            + episode_keys(episode.get("ids")))


def episode_keys(ids):
    """An episode by its own ids: "ep:tvdb:349232", "ep:tmdb:62085", "ep:imdb:tt0959621"."""
    return _id_keys("ep", {name: value for name, value in (ids or {}).items() if value and str(value) != "0"},
                    ("tvdb", "tmdb", "imdb"))


# ----- the bodies of the requests ----------------------------------------------------------------

def scrobble_body(ref, progress):
    """A scrobble's body: the film, or the episode by its own ids (else its show and numbers, in a
    series in its aired order), and the progress in percent (0 to 100, two decimals)."""
    episode = ref.get("episode")
    if episode and episode.get("ids"):
        body = {"episode": {"ids": episode["ids"]}}
    elif episode:
        body = {"show": ref["show"], "episode": {"season": episode["season"], "number": episode["number"]}}
    else:
        body = dict(ref)
    body["progress"] = round(max(0.0, min(100.0, float(progress))), 2)
    return body


def stamp(epoch):
    """Epoch seconds as Trakt's dates: 2026-11-29T18:21:00.000Z."""
    return time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime(epoch))


def history_body(plays):
    """POST /sync/history for [(ref, watched_at epoch)]: films with their watched_at; an episode by
    its own ids when it has them, else in its show by season and number (a series in its aired
    order); the second half of a double episode by its number, in the aired order only."""
    movies, episodes, shows, order = [], [], {}, []
    for ref, when in plays:
        if "movie" in ref:
            movies.append(dict(ref["movie"], watched_at=stamp(when)))
            continue
        episode = ref["episode"]
        numbers = []
        if episode.get("ids"):
            episodes.append({"ids": episode["ids"], "watched_at": stamp(when)})
            if episode.get("aired"):
                numbers = list(range(episode["number"] + 1, episode.get("number_end", episode["number"]) + 1))
        elif episode.get("aired", True):
            numbers = list(range(episode["number"], episode.get("number_end", episode["number"]) + 1))
        if not numbers:
            continue
        show = ref["show"]
        key = (keys_of({"show": show}) or [repr(show)])[0]
        if key not in shows:
            shows[key] = (dict(show, seasons=[]), {})
            order.append(key)
        entry, seasons = shows[key]
        if episode["season"] not in seasons:
            seasons[episode["season"]] = {"number": episode["season"], "episodes": []}
            entry["seasons"].append(seasons[episode["season"]])
        for number in numbers:
            seasons[episode["season"]]["episodes"].append({"number": number, "watched_at": stamp(when)})
    body = {}
    if movies:
        body["movies"] = movies
    if episodes:
        body["episodes"] = episodes
    if shows:
        body["shows"] = [shows[key][0] for key in order]
    return body


def rating_body(kind, title, rating=None, rated_at=None):
    """POST /sync/ratings (with a rating of 1 to 10 and when it was given) or /sync/ratings/remove
    (without) for one film (kind "movies") or show ("shows"): title is {title, year, ids}."""
    entry = {key: value for key, value in title.items() if key in ("title", "year", "ids")}
    if rating is not None:
        entry["rating"] = int(rating)
        if rated_at:
            entry["rated_at"] = stamp(rated_at)
    return {kind: [entry]}


# ----- ratings: from the three buttons to Trakt, and back for the taste profile ----------------

def rating_value(choice):
    """Trakt's 1 to 10 for a button: dislike, like or love; None for anything else."""
    return RATINGS.get(choice)


def choice_of(rating):
    """A Trakt rating as one of the three buttons, as Nuvio Arc reads them: 9 and 10 love, 6 to 8
    like, 1 to 4 dislike; a 5 says nothing (None)."""
    if rating is None:
        return None
    if rating >= 9:
        return "love"
    if rating >= 6:
        return "like"
    if 1 <= rating <= 4:
        return "dislike"
    return None


def rating_target(item):
    """("movies" or "shows", {title, year, ids}) of a Jellyfin film or series, or None."""
    ids = ids_of(item)
    if not ids or item.get("Type") not in ("Movie", "Series"):
        return None
    return ("movies" if item["Type"] == "Movie" else "shows"), _title(item, ids)


def queue_rating(folder, item, choice, now=None):
    """The rating's way to Trakt, for the three buttons' rate function to call (its Trakt hook): a
    film or series (Jellyfin's item, with its ProviderIds) rated "dislike", "like" or "love", or
    taken back (choice None). Left in the outbox for the service, which sends it while connected
    and tries again while Trakt cannot be reached. Nothing is left when no account is connected or
    Trakt cannot know the title (no ids). Returns whether it was queued."""
    target = rating_target(item)
    if not target or not connected(folder):
        return False
    if choice is not None and rating_value(choice) is None:
        return False
    now = now or time.time()
    job = {"kind": target[0], "title": target[1], "rating": rating_value(choice), "at": int(now)}
    # The outbox is read in name order, so a rating queued in the same millisecond as the one before
    # (a rating and its taking back) must still sort after it: the random part alone ordered them by
    # chance, and a taking back could go before the rating it takes back (CI, 1 December 2026)
    stamp = int(now * 1000)
    try:
        newest = max((int(name[:13]) for name in os.listdir(os.path.join(folder, OUTBOX)) if name[:13].isdigit()),
                     default=0)
    except OSError:
        newest = 0
    name = "{:013d}-{}.json".format(max(stamp, newest + 1), uuid.uuid4().hex[:8])
    _write_json(os.path.join(folder, OUTBOX, name), job)
    return True


def pending_ratings(folder):
    """The ratings waiting in the outbox, oldest first: [(path, job)]. A file that cannot be read
    comes with job None, for the service to drop."""
    box = os.path.join(folder, OUTBOX)
    try:
        names = sorted(name for name in os.listdir(box) if name.endswith(".json") and not name.startswith(SEEN))
    except OSError:
        return []
    found = []
    for name in names:
        job = _read_json(os.path.join(box, name))
        valid = isinstance(job, dict) and job.get("kind") in ("movies", "shows") and isinstance(job.get("title"), dict)
        found.append((os.path.join(box, name), job if valid else None))
    return found


# ----- Ya la he visto: an outside title the household watched elsewhere, to Trakt's history ----------

SEEN = "seen-"  # the outbox's files of Ya la he visto, beside the ratings'


def seen_body(kind, tmdb_id, title="", year=None, when=None):
    """POST /sync/history for a film (kind "Movie") or a whole series marked Ya la he visto on an outside
    card: by its TMDb id, with its title and year, watched at when; a show without seasons is every
    episode of it, as Trakt documents it."""
    entry = {"ids": {"tmdb": int(tmdb_id)}}
    if title:
        entry["title"] = title
    if year:
        entry["year"] = int(year)
    if when:
        entry["watched_at"] = stamp(when)
    return {"movies" if kind == "Movie" else "shows": [entry]}


def queue_seen(folder, kind, tmdb_id, title="", year=None, now=None):
    """Ya la he visto's way to Trakt's history: left in the outbox for the service, which sends it while
    connected and tries again while Trakt cannot be reached. Nothing is left when no account is connected.
    Returns whether it was queued."""
    if not connected(folder) or not str(tmdb_id).isdigit():
        return False
    now = now or time.time()
    job = {"kind": "seen", "media": "Movie" if kind == "Movie" else "Series", "tmdb": str(tmdb_id),
           "title": title or "", "year": int(year) if str(year or "").isdigit() else None, "at": int(now)}
    name = "{}{:013d}-{}.json".format(SEEN, int(now * 1000), uuid.uuid4().hex[:8])
    _write_json(os.path.join(folder, OUTBOX, name), job)
    return True


def pending_seen(folder):
    """The titles marked Ya la he visto waiting in the outbox, oldest first: [(path, job)]; job None for a
    file that cannot be read, for the service to drop."""
    box = os.path.join(folder, OUTBOX)
    try:
        names = sorted(name for name in os.listdir(box) if name.endswith(".json") and name.startswith(SEEN))
    except OSError:
        return []
    found = []
    for name in names:
        job = _read_json(os.path.join(box, name))
        valid = (isinstance(job, dict) and job.get("kind") == "seen" and job.get("media") in ("Movie", "Series")
                 and str(job.get("tmdb") or "").isdigit())
        found.append((os.path.join(box, name), job if valid else None))
    return found
