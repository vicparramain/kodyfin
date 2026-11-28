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
        params = {key: value for key, value in params.items() if value is not None}
        url = self.base + path + ("?" + urllib.parse.urlencode(params) if params else "")
        request = urllib.request.Request(url, headers={"Authorization": self._authorization(),
                                                       "Accept": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return json.loads(response.read().decode("utf-8"))
        except (urllib.error.URLError, OSError, ValueError) as error:
            raise JellyfinError("GET {}: {}".format(path, error)) from error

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
