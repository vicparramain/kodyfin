"""Jellyfin client. Documented routes only: add a route to tools/check_server.py first."""

import json
import urllib.error
import urllib.parse
import urllib.request

# Fields every row asks for. MediaStreams carries resolution and HDR.
FIELDS = "Overview,ProviderIds,MediaStreams,Genres,DateCreated"


class JellyfinError(Exception):
    """The server could not be reached or answered with an error."""


class Client:
    def __init__(self, base_url, token, user_id, device_id, device="Kodi", client="kodyfin", version="0.1.0",
                 timeout=20):
        self.base = base_url.rstrip("/")
        self.token = token
        self.user_id = user_id
        self.device_id = device_id
        self.device = device
        self.client = client
        self.version = version
        self.timeout = timeout

    def _authorization(self):
        return ('MediaBrowser Client="{}", Device="{}", DeviceId="{}", Version="{}", Token="{}"'
                .format(self.client, self.device, self.device_id, self.version, self.token))

    def get(self, path, **params):
        return self.send("GET", path, **params)

    def send(self, method, path, **params):
        params = {key: value for key, value in params.items() if value is not None}
        url = self.base + path + ("?" + urllib.parse.urlencode(params) if params else "")
        request = urllib.request.Request(url, method=method, headers={"Authorization": self._authorization(),
                                                                      "Accept": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                body = response.read().decode("utf-8")
                return json.loads(body) if body.strip() else None
        except (urllib.error.URLError, OSError, ValueError) as error:
            raise JellyfinError("{} {}: {}".format(method, path, error)) from error

    # ----- rows ------------------------------------------------------------------

    def views(self):
        """The user's libraries, in server order."""
        return self.get("/UserViews", userId=self.user_id).get("Items", [])

    def resume(self, limit=20):
        """Items in progress, most recently played first."""
        return self.get("/UserItems/Resume", userId=self.user_id, limit=limit, mediaTypes="Video",
                        fields=FIELDS, enableUserData="true", imageTypeLimit=1).get("Items", [])

    def next_up(self, limit=20):
        """The next unwatched episode of each series being watched."""
        return self.get("/Shows/NextUp", userId=self.user_id, limit=limit, fields=FIELDS,
                        enableResumable="false", enableRewatching="false", enableUserData="true",
                        imageTypeLimit=1).get("Items", [])

    def latest(self, parent_id, limit=20, item_type="Movie"):
        """The items most recently added to a library."""
        return self.get("/Items/Latest", userId=self.user_id, parentId=parent_id, limit=limit,
                        includeItemTypes=item_type, fields=FIELDS, enableUserData="true", imageTypeLimit=1)

    def library_items(self, parent_id, item_type, start=0, limit=20, sort_by="DateCreated,SortName",
                      sort_order="Descending,Ascending", fields=FIELDS, image_types=None, total=False):
        """One page of a library's movies or series: (items, the library's total when asked for)."""
        result = self.get("/Items", userId=self.user_id, parentId=parent_id, recursive="true",
                          includeItemTypes=item_type, sortBy=sort_by, sortOrder=sort_order, startIndex=start,
                          limit=limit, fields=fields, enableUserData="true", imageTypeLimit=1,
                          enableImageTypes=image_types, enableTotalRecordCount="true" if total else "false")
        return result.get("Items", []), result.get("TotalRecordCount")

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

    def similar(self, item_id, limit=12):
        return self.get("/Items/{}/Similar".format(item_id), userId=self.user_id, limit=limit,
                        fields=FIELDS).get("Items", [])

    def seasons(self, series_id):
        return self.get("/Shows/{}/Seasons".format(series_id), userId=self.user_id, enableUserData="true",
                        fields="ChildCount,DateLastMediaAdded").get("Items", [])

    def episodes(self, series_id, season_id):
        return self.get("/Shows/{}/Episodes".format(series_id), userId=self.user_id, seasonId=season_id,
                        fields="Overview,MediaStreams", enableUserData="true").get("Items", [])

    def next_episode(self, series_id):
        """The episode in progress, else the next one to watch, else None."""
        items = self.get("/Shows/NextUp", userId=self.user_id, seriesId=series_id, limit=1, fields=FIELDS,
                         enableResumable="true", enableUserData="true").get("Items", [])
        return items[0] if items else None

    def set_played(self, item_id, played=True):
        """Marcar como vista / no vista: the user's own data, as any client does."""
        self.send("POST" if played else "DELETE", "/UserPlayedItems/{}".format(item_id), userId=self.user_id)

    # ----- images ------------------------------------------------------------------

    def fetch(self, url):
        """Raw bytes of a public URL from this server, such as a small image."""
        request = urllib.request.Request(url, headers={"User-Agent": self.client})
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return response.read()
        except (urllib.error.URLError, OSError) as error:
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
