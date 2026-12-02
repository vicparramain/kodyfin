"""Jellyfin client. Documented routes only: add a route to tools/check_server.py first."""

import json
import threading
import urllib.parse

# The transport (kodyfin.transport, with socket and ssl) loads only when a request goes out: some
# calls never use the network. It is not http.client, whose email package alone took as long to
# import as socket and ssl together, in every plugin call.

# Fields every row asks for. MediaStreams carries resolution and HDR. RemoteTrailers and
# MediaSourceCount (left out by the server when 1) let the item menu open without the server.
# DateLastMediaAdded: when a series got its newest episode, which Nuevo episodio goes by
# (kodyfin.following).
FIELDS = "Overview,ProviderIds,MediaStreams,Genres,DateCreated,RemoteTrailers,MediaSourceCount,DateLastMediaAdded"
# Rows without a hero skip the streams, the heaviest part (a third of the size): the item's
# own Width and Height still tell 4K (present.quality).
LIGHT_FIELDS = ("Overview,ProviderIds,Genres,DateCreated,Width,Height,RemoteTrailers,MediaSourceCount,"
                "DateLastMediaAdded")

# Kept-alive connections, shared by every client in this interpreter. A new HTTPS connection
# costs a TLS handshake, about as long as a request (measured: 150 ms a request on a new
# connection, 65 ms on a kept one).
_IDLE = {}
_LOCK = threading.Lock()


def _take(key, timeout, fresh=False):
    """(connection, reused): an idle connection to key (scheme, host, port), or a new one.

    fresh: a kept connection has just failed, so the others kept as long are likely closed by
    the server too: drop them all and open a new one.
    """
    with _LOCK:
        idle = _IDLE.get(key)
        if fresh:
            for stale in idle or []:
                stale.close()
            _IDLE.pop(key, None)
        elif idle:
            return idle.pop(), True
    from . import transport
    scheme, host, port = key
    return transport.Connection(scheme, host, port, timeout=timeout), False


def _give_back(key, connection):
    with _LOCK:
        _IDLE.setdefault(key, []).append(connection)


def _set_timeout(connection, timeout):
    """A connection's wait for the server, whether it is open yet or not."""
    connection.timeout = timeout
    if getattr(connection, "sock", None) is not None:
        connection.sock.settimeout(timeout)


# Buscar's rows show posters (Primary images only): Width and Height give the 4K badge,
# RemoteTrailers and MediaSourceCount let the item menu open without the server, ProviderIds
# group copies before the server index exists.
SEARCH_FIELDS = "ProviderIds,Width,Height,RemoteTrailers,MediaSourceCount"

# What the AI is told of the titles that get a reason (Client.facts; kodyfin.reasons): the premise, the
# countries, the original title's script, a series' seasons and episodes; People on top for the daily pass
FACT_FIELDS = "Overview,ProductionLocations,OriginalTitle,ChildCount,RecursiveItemCount"

# The server index needs little: Id, Name, Type, ProductionYear and CommunityRating come anyway.
# Genres feed the grids and the daily rows; DateLastMediaAdded tells when a series got its newest
# episode, which the grids sort series by.
INDEX_FIELDS = "ProviderIds,DateCreated,Genres,DateLastMediaAdded"


class JellyfinError(Exception):
    """The server could not be reached or answered with an error (status: its HTTP status)."""

    def __init__(self, message, status=None):
        super().__init__(message)
        self.status = status


class Client:
    def __init__(self, base_url, token, user_id, device_id, device="Kodi", client="Kodyfin", version="0.1.0",
                 timeout=20):
        self.base = base_url.rstrip("/")
        parts = urllib.parse.urlsplit(self.base)
        self._key = (parts.scheme, parts.hostname, parts.port)
        self._prefix = parts.path
        self.token = token
        self.user_id = user_id
        self.device_id = device_id
        self.device = device
        self.client = client
        self.version = version
        self.timeout = timeout

    def _authorization(self):
        header = ('MediaBrowser Client="{}", Device="{}", DeviceId="{}", Version="{}"'
                  .format(self.client, self.device, self.device_id, self.version))
        # A client that has not signed in yet (Quick Connect) sends no token at all
        return header + (', Token="{}"'.format(self.token) if self.token else "")

    def get(self, path, **params):
        return self.send("GET", path, **params)

    def _request(self, method, target, headers, body=None, timeout=None):
        """Body bytes of one request over a kept-alive connection. A kept connection the server
        has closed meanwhile fails at once; the request then goes once more on a new one.
        timeout: seconds this request may wait for the server instead of the client's own (a
        subtitle track the server extracts first)."""
        for attempt in (0, 1):
            connection, reused = _take(self._key, timeout or self.timeout, fresh=attempt > 0)
            if timeout:
                _set_timeout(connection, timeout)
            try:
                connection.request(method, target, body=body, headers=headers)
                response = connection.getresponse()
                answer = response.read()
            except OSError as error:  # the transport's errors are OSErrors, as the socket's and TLS's
                connection.close()
                if reused and attempt == 0:
                    continue
                raise JellyfinError("{} {}: {}".format(method, target.split("?")[0], error)) from error
            if response.will_close:
                connection.close()
            else:
                if timeout:
                    _set_timeout(connection, self.timeout)  # kept for others: back to the usual wait
                _give_back(self._key, connection)
            if response.status >= 400:
                raise JellyfinError("{} {}: HTTP {}".format(method, target.split("?")[0], response.status),
                                    response.status)
            return answer

    def send(self, method, path, json_body=None, **params):
        """A request; json_body goes as the request's JSON body."""
        params = {key: value for key, value in params.items() if value is not None}
        target = self._prefix + path + ("?" + urllib.parse.urlencode(params) if params else "")
        headers = {"Authorization": self._authorization(), "Accept": "application/json"}
        payload = None
        if json_body is not None:
            payload = json.dumps(json_body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        body = self._request(method, target, headers, payload)
        try:
            text = body.decode("utf-8")
            return json.loads(text) if text.strip() else None
        except ValueError as error:
            raise JellyfinError("{} {}: {}".format(method, path, error)) from error

    # ----- the account (Ajustes, Cuentas) ----------------------------------------------

    def me(self):
        """The signed-in user: {Id, Name, ...}."""
        return self.get("/Users/Me")

    def quick_connect_enabled(self):
        return bool(self.get("/QuickConnect/Enabled"))

    def quick_connect_start(self):
        """A new Quick Connect request: {Secret, Code}; the code is typed in a Jellyfin app."""
        return self.send("POST", "/QuickConnect/Initiate")

    def quick_connect_state(self, secret):
        """{Authenticated: true} once someone signed in approved the request."""
        return self.get("/QuickConnect/Connect", secret=secret)

    def authenticate_quick_connect(self, secret):
        """Log in with an approved request: {AccessToken, User: {Id, Name}}."""
        return self.send("POST", "/Users/AuthenticateWithQuickConnect", json_body={"Secret": secret})

    def quick_connect_authorize(self, code):
        """Approve another app's request with this login, as a Jellyfin app approves a code: the
        setup wizard signs JellyCon in so (True when the server took it)."""
        return bool(self.send("POST", "/QuickConnect/Authorize", code=code))

    def public_info(self):
        """What a Jellyfin says to anyone: {ServerName, Version, Id}; the setup wizard checks a typed
        address with it."""
        return self.get("/System/Info/Public")

    def logout(self):
        """End this session on the server: its token stops working."""
        return self.send("POST", "/Sessions/Logout")

    # ----- rows ------------------------------------------------------------------

    def views(self):
        """The user's libraries, in server order."""
        return self.get("/UserViews", userId=self.user_id).get("Items", [])

    def resume(self, limit=20):
        """Items in progress, most recently played first."""
        return self.get("/UserItems/Resume", userId=self.user_id, limit=limit, mediaTypes="Video",
                        fields=FIELDS, enableUserData="true", imageTypeLimit=1).get("Items", [])

    def next_up(self, limit=20, since=None):
        """The next unwatched episode of each series being watched, the series watched last first.
        since (ISO, UTC): only series whose last episode watched was watched since then."""
        return self.get("/Shows/NextUp", userId=self.user_id, limit=limit, fields=FIELDS,
                        enableResumable="false", enableRewatching="false", enableUserData="true",
                        imageTypeLimit=1, nextUpDateCutoff=since).get("Items", [])

    def latest(self, parent_id, limit=20, item_type="Movie"):
        """The items most recently added to a library."""
        return self.get("/Items/Latest", userId=self.user_id, parentId=parent_id, limit=limit,
                        includeItemTypes=item_type, fields=FIELDS, enableUserData="true", imageTypeLimit=1)

    def library_items(self, parent_id, item_type, start=0, limit=20, sort_by="DateCreated,SortName",
                      sort_order="Descending,Ascending", fields=FIELDS, image_types=None, total=False,
                      unplayed=False, only_4k=False, genres=()):
        """One page of a library's movies or series: (items, the library's total when asked for).
        unplayed, only_4k and genres (any of these names) filter on the server: the grid's Sin ver,
        4K and Género while there is no server index (kodyfin.grid)."""
        result = self.get("/Items", userId=self.user_id, parentId=parent_id, recursive="true",
                          includeItemTypes=item_type, sortBy=sort_by, sortOrder=sort_order, startIndex=start,
                          limit=limit, fields=fields, enableUserData="true", imageTypeLimit=1,
                          enableImageTypes=image_types, enableTotalRecordCount="true" if total else "false",
                          isPlayed="false" if unplayed else None, is4K="true" if only_4k else None,
                          genres="|".join(genres) if genres else None)
        return result.get("Items", []), result.get("TotalRecordCount")

    def played_ids(self, item_type, parent_id=None):
        """The ids of the films (item_type "Movie") or series the user has watched, in one library
        or in all: the grid's Sin ver. A series counts once all its episodes are watched, as the
        server's isPlayed has it. Few fields and no images, in pages of 1000."""
        found, start = [], 0
        while True:
            page = self.get("/Items", userId=self.user_id, parentId=parent_id, recursive="true",
                            includeItemTypes=item_type, isPlayed="true", startIndex=start, limit=1000, fields="",
                            enableImages="false", enableUserData="false",
                            enableTotalRecordCount="false").get("Items", [])
            found.extend(item["Id"] for item in page if item.get("Id"))
            if len(page) < 1000:
                return found
            start += 1000

    def count(self, parent_id, item_type):
        """How many movies or series a library holds."""
        return self.get("/Items", userId=self.user_id, parentId=parent_id, recursive="true",
                        includeItemTypes=item_type, limit=0, enableTotalRecordCount="true",
                        enableImageTypes="", enableUserData="false").get("TotalRecordCount") or 0

    def genres_of(self, item_ids):
        """{id: [genres]} for several items in one call, such as the series of a row's episodes."""
        if not item_ids:
            return {}
        items = self.get("/Items", userId=self.user_id, ids=",".join(sorted(set(item_ids))),
                         fields="Genres", enableImageTypes="").get("Items", [])
        return {item["Id"]: item.get("Genres") or [] for item in items}

    # ----- item pages -----------------------------------------------------------------

    def item(self, item_id):
        """Everything about one item: people, trailers, versions (MediaSources), user data."""
        return self.get("/Items/{}".format(item_id), userId=self.user_id)

    def search(self, term, item_type, limit=30):
        """Buscar: the films ("Movie") or series ("Series") whose name or original title holds
        term, in the server's order (the best matches first). Accents and case do not matter.
        No total: with a search term the server's TotalRecordCount is not a real one (12.4.0)."""
        return self.get("/Items", userId=self.user_id, searchTerm=term, includeItemTypes=item_type,
                        recursive="true", limit=limit, fields=SEARCH_FIELDS, enableUserData="true",
                        imageTypeLimit=1, enableImageTypes="Primary",
                        enableTotalRecordCount="false").get("Items", [])

    def person(self, name):
        """The server's person of exactly that name, with ProviderIds (their TMDb id), or None
        when nobody on the server has it: how Buscar keeps only the people the server knows."""
        try:
            return self.get("/Persons/{}".format(urllib.parse.quote(name, safe="")), userId=self.user_id)
        except JellyfinError as error:
            if error.status == 404:
                return None
            raise

    def provider_ids(self, item_ids):
        """{id: ProviderIds} of several items in one request, people too (a Reparto row's TMDb
        ids), without images or user data."""
        if not item_ids:
            return {}
        items = self.get("/Items", userId=self.user_id, ids=",".join(item_ids), fields="ProviderIds",
                         enableImages="false", enableUserData="false", enableTotalRecordCount="false").get("Items", [])
        return {item["Id"]: item.get("ProviderIds") or {} for item in items if item.get("Id")}

    def person_titles(self, person_id, limit=200):
        """The films and series a person of the server worked on, from every library, with
        ProviderIds and size (4K). Slow on this server (about 1.4 s): the person page asks only
        while the server index is being built."""
        return self.get("/Items", userId=self.user_id, personIds=person_id, recursive="true",
                        includeItemTypes="Movie,Series", fields="ProviderIds,Width,Height", limit=limit,
                        enableImages="false", enableUserData="false", enableTotalRecordCount="false").get("Items", [])

    def copies(self, item_ids):
        """Several items with their versions and the user's data in one request: the copies
        of a film that several libraries hold."""
        return self.get("/Items", userId=self.user_id, ids=",".join(item_ids), fields="MediaSources",
                        enableUserData="true", enableImageTypes="").get("Items", [])

    def similar(self, item_id, limit=12, fields=LIGHT_FIELDS):
        """Jellyfin's suggestions for an item, from every library, with the user's data."""
        return self.get("/Items/{}/Similar".format(item_id), userId=self.user_id, limit=limit,
                        fields=fields).get("Items", [])

    def items(self, item_ids, fields=FIELDS, image_types=None):
        """Several items by id in one request, with the user's data, in no set order. Items
        the server no longer has are left out. image_types: only these images ("" for none)."""
        if not item_ids:
            return []
        return self.get("/Items", userId=self.user_id, ids=",".join(item_ids), fields=fields,
                        enableUserData="true", imageTypeLimit=1, enableImageTypes=image_types,
                        enableTotalRecordCount="false").get("Items", [])

    def runtimes(self, item_ids):
        """{id: RunTimeTicks} of several items in one request, nothing else asked for: Dime qué te
        apetece keeps the short ones of a request for something short (kodyfin.ai.Pool.short_only)."""
        if not item_ids:
            return {}
        found = self.get("/Items", userId=self.user_id, ids=",".join(item_ids), fields="", enableImages="false",
                         enableUserData="false", enableTotalRecordCount="false").get("Items", [])
        return {item["Id"]: item.get("RunTimeTicks") or 0 for item in found if item.get("Id")}

    def facts(self, item_ids, people=True):
        """Several items with what the AI is told of them (kodyfin.reasons.facts_of): the overview,
        the production countries, the original title, the runtime, a series' seasons and episodes
        (RecursiveItemCount comes only with the user's data) and, with people, its directors, creators
        and cast: the heavy part (2.3 s for 150 items on this server, 0.3 s without)."""
        if not item_ids:
            return []
        return self.get("/Items", userId=self.user_id, ids=",".join(item_ids),
                        fields=FACT_FIELDS + (",People" if people else ""), enableImages="false",
                        enableUserData="true", enableTotalRecordCount="false").get("Items", [])

    def seasons(self, series_id):
        return self.get("/Shows/{}/Seasons".format(series_id), userId=self.user_id, enableUserData="true",
                        fields="ChildCount,DateLastMediaAdded").get("Items", [])

    def episodes(self, series_id, season_id):
        return self.get("/Shows/{}/Episodes".format(series_id), userId=self.user_id, seasonId=season_id,
                        fields="Overview,MediaStreams,RemoteTrailers,MediaSourceCount",
                        enableUserData="true").get("Items", [])

    def season_episodes(self, series_id, season_id):
        """A season's episodes for the player's Episodios panel: numbers, names, runtimes, the
        user's data and their own image, nothing heavier (no streams, no plots)."""
        return self.get("/Shows/{}/Episodes".format(series_id), userId=self.user_id, seasonId=season_id,
                        enableUserData="true", imageTypeLimit=1, enableImageTypes="Primary").get("Items", [])

    def next_episode(self, series_id):
        """The episode in progress, else the next one to watch, else None."""
        items = self.get("/Shows/NextUp", userId=self.user_id, seriesId=series_id, limit=1, fields=FIELDS,
                         enableResumable="true", enableUserData="true").get("Items", [])
        return items[0] if items else None

    # ----- the player ------------------------------------------------------------------

    def segments(self, item_id):
        """The item's media segments (Type, StartTicks, EndTicks): intro, recap, credits..."""
        return self.get("/MediaSegments/{}".format(item_id)).get("Items", [])

    def subtitle(self, item_id, source_id, index, fmt="srt", timeout=None):
        """One subtitle track of a media source as the server converts it (fmt: "srt", "vtt" or
        "ass"), as bytes: kodyfin.subtitletext reads it. The first request for a track embedded in
        the file makes the server extract the file's text tracks, which reads the whole file (two
        minutes for a film): timeout is how long to wait for it."""
        path = "{}/Videos/{}/{}/Subtitles/{}/Stream.{}".format(self._prefix, item_id, source_id, int(index), fmt)
        return self._request("GET", path, {"Authorization": self._authorization(), "Accept": "text/*"},
                             timeout=timeout)

    def episodes_from(self, series_id, item_id, limit=2):
        """The series' episodes in its order from item_id on, seasons included: the episode
        and the ones after it, with the user's data (where each was left), their ids on TVDb and
        the other databases and their chapters (the next episode's skips are found ahead), and
        their own image (the next-episode card's)."""
        return self.get("/Shows/{}/Episodes".format(series_id), userId=self.user_id, startItemId=item_id,
                        limit=limit, fields="ProviderIds,Chapters", enableUserData="true", imageTypeLimit=1,
                        enableImageTypes="Primary,Thumb").get("Items", [])

    def series_episodes(self, series_id):
        """Every episode of a series the server has (no missing ones), with its own ids, its
        numbers and the user's data, without images: Trakt to Jellyfin matches them."""
        return self.get("/Shows/{}/Episodes".format(series_id), userId=self.user_id, fields="ProviderIds",
                        isMissing="false", enableUserData="true", enableImages="false").get("Items", [])

    def story(self, series_id):
        """Every episode of a series the server has, with its summary (Overview), its numbers and the
        user's data, without images: Ponme al día (kodyfin.recap) finds where the household is and
        tells the episodes before it by their summaries."""
        return self.get("/Shows/{}/Episodes".format(series_id), userId=self.user_id, fields="Overview",
                        isMissing="false", enableUserData="true", enableImages="false").get("Items", [])

    def plan_episodes(self, series_id, start_id):
        """A series' episodes from start_id on, seasons included, the server has: their numbers, runtimes
        and the user's data (where each was left, when it was last played), nothing else. Plan de
        maratón (kodyfin.marathon) counts what is left and what was watched today."""
        return self.get("/Shows/{}/Episodes".format(series_id), userId=self.user_id, startItemId=start_id,
                        isMissing="false", enableUserData="true", enableImages="false").get("Items", [])

    def brief(self, item_id):
        """One item without its heavy parts (people, streams): name, genres, rating and age, and
        its ids on TVDb and the other databases (a series': the segment databases ask by them)."""
        items = self.get("/Items", userId=self.user_id, ids=item_id, fields="Genres,ProviderIds",
                         enableImageTypes="", enableUserData="false").get("Items", [])
        return items[0] if items else {}

    def set_played(self, item_id, played=True, date=None):
        """Marcar como vista / no vista: the user's own data, as any client does. date: when it
        was watched (ISO, UTC), for a copy of something watched before; now by default."""
        if played:
            self.send("POST", "/UserPlayedItems/{}".format(item_id), userId=self.user_id, datePlayed=date)
        else:
            self.send("DELETE", "/UserPlayedItems/{}".format(item_id), userId=self.user_id)

    # ----- Mi lista ------------------------------------------------------------------

    def favourites(self, limit=400, fields=FIELDS):
        """The films and series the user has as favourites (Mi lista), from every library, with
        what a card needs and the user's data, the newest on the server first. Jellyfin keeps no
        date for a favourite (kodyfin.mylist orders them)."""
        return self.get("/Items", userId=self.user_id, recursive="true", isFavorite="true",
                        includeItemTypes="Movie,Series", sortBy="DateCreated,SortName",
                        sortOrder="Descending,Ascending", limit=limit, fields=fields, enableUserData="true",
                        imageTypeLimit=1, enableTotalRecordCount="false").get("Items", [])

    def set_favourite(self, item_id, favourite=True):
        """Añadir a Mi lista / Quitar de Mi lista: the user's own data, as any client does, so
        every Jellyfin app shows the same list."""
        self.send("POST" if favourite else "DELETE", "/UserFavoriteItems/{}".format(item_id), userId=self.user_id)

    # ----- the rating (kodyfin.ratings) ------------------------------------------------

    def set_rating(self, item_id, likes):
        """Me gusta (likes True) or No me gusta (False), the user's own data as any client sets
        it; None takes the rating back. The server keeps a like as a Rating of 10, a dislike as 1."""
        if likes is None:
            self.send("DELETE", "/UserItems/{}/Rating".format(item_id), userId=self.user_id)
        else:
            self.send("POST", "/UserItems/{}/Rating".format(item_id), userId=self.user_id,
                      likes="true" if likes else "false")

    def liked(self, limit=1000):
        """The films and series the user likes (a Rating of 6.5 or more, Me gusta and Me encanta),
        from every library, with their user data and nothing else: the daily rows' taste. The
        server cannot list dislikes: its Dislikes filter returns every item not liked (12.4.0)."""
        return self.get("/Items", userId=self.user_id, recursive="true", includeItemTypes="Movie,Series",
                        filters="Likes", limit=limit, fields="", enableImages="false", enableUserData="true",
                        enableTotalRecordCount="false").get("Items", [])

    # ----- server index ---------------------------------------------------------------

    def library_page(self, parent_id, item_type, start=0, limit=500, since=None, only_4k=False):
        """One page of a library's films or series for the server index: few fields, no
        images, no user data. Oldest first, so what the server adds meanwhile goes to the end
        and does not shift the pages still to come.

        since: only items saved on the server after it (ISO date, UTC).
        only_4k: only the 4K ones, which the index needs by id alone.
        """
        return self.get("/Items", userId=self.user_id, parentId=parent_id, recursive="true",
                        includeItemTypes=item_type, startIndex=start, limit=limit,
                        sortBy="DateCreated,SortName", sortOrder="Ascending",
                        fields=None if only_4k else INDEX_FIELDS, minDateLastSaved=since,
                        is4K="true" if only_4k else None, enableImages="false", enableUserData="false",
                        enableTotalRecordCount="false").get("Items", [])

    def library_count(self, parent_id, item_type):
        """How many films or series a library holds, without listing them."""
        return self.get("/Items", userId=self.user_id, parentId=parent_id, recursive="true",
                        includeItemTypes=item_type, limit=0, enableImages="false", enableUserData="false",
                        enableTotalRecordCount="true").get("TotalRecordCount", 0)

    # ----- the daily rows (kodyfin.dailyrows, in the service) ---------------------------

    def played(self, item_type, start=0, limit=500, since=None, fields=""):
        """One page of what the user has watched, the last played first: ids and user data
        only, from every library. since: only items whose user data changed after it (ISO
        date, UTC), such as the last year's episodes, or what Trakt's catch-up has not seen.
        fields: "ProviderIds" for Trakt (an episode's numbers and series come anyway). Seguir
        viendo dates its next episodes by the latest episodes: the isPlayed filter is the cost,
        about half a second on this server whatever the limit."""
        return self.get("/Items", userId=self.user_id, recursive="true", includeItemTypes=item_type,
                        isPlayed="true", sortBy="DatePlayed,SortName", sortOrder="Descending,Ascending",
                        startIndex=start, limit=limit, minDateLastSavedForUser=since, fields=fields,
                        enableImages="false", enableUserData="true", enableTotalRecordCount="false").get("Items", [])

    def newest_episode(self, series_id):
        """A series' episode added last (its DateCreated and season, ParentIndexNumber), or None:
        whether what came is a new season (kodyfin.following)."""
        items = self.get("/Items", userId=self.user_id, parentId=series_id, recursive="true",
                         includeItemTypes="Episode", sortBy="DateCreated,SortName", sortOrder="Descending,Ascending",
                         limit=1, fields="DateCreated", enableImages="false", enableUserData="false",
                         enableTotalRecordCount="false").get("Items", [])
        return items[0] if items else None

    def in_progress(self, limit=100):
        """Films and episodes started and not finished, the last played first: ids and user data."""
        return self.get("/UserItems/Resume", userId=self.user_id, limit=limit, mediaTypes="Video", fields="",
                        enableImages="false", enableUserData="true",
                        enableTotalRecordCount="false").get("Items", [])

    # ----- images ------------------------------------------------------------------

    def fetch(self, url):
        """Raw bytes of a public URL from this server, such as a small image."""
        parts = urllib.parse.urlsplit(url)
        if (parts.scheme, parts.hostname, parts.port) == self._key:
            return self._request("GET", parts.path + ("?" + parts.query if parts.query else ""),
                                 {"User-Agent": self.client})
        from urllib import error as url_error, request as url_request  # another host: rare
        request = url_request.Request(url, headers={"User-Agent": self.client})
        try:
            with url_request.urlopen(request, timeout=self.timeout) as response:
                return response.read()
        except (url_error.URLError, OSError) as error:
            raise JellyfinError("GET {}: {}".format(url.split("?")[0], error)) from error

    def image_url(self, item_id, kind, tag, index=None, **size):
        """Image resized by the server. Public route: the URL carries no token.

        size: fillWidth, fillHeight, maxWidth or maxHeight in pixels.
        """
        path = "/Items/{}/Images/{}".format(item_id, kind)
        if index is not None:
            path += "/{}".format(index)
        params = {"tag": tag, "quality": 90}
        params.update({key: value for key, value in size.items() if value})
        return self.base + path + "?" + urllib.parse.urlencode(params)
