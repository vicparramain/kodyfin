"""Check every Jellyfin route Vesper's spike uses against the server's own OpenAPI document.

Usage: python -I native/tools/check_routes.py <path to kodyfin's .env>

Reads JELLYFIN_URL from that file and downloads /api-docs/openapi.json (one GET, no token). Prints only
route names and verdicts, never the address. Keep ROUTES in step with the app's jellyfin/Server.kt,
player/Playback.kt and ui/Glass.kt (through the SDK 1.9.4) and with native/tools/tvspike.py (items,
history). Every route here is a read: the spike writes nothing to Jellyfin (jellyfin/Guard.kt).
"""

import json
import sys
import urllib.request

# (method, path, query parameters sent, who sends it)
ROUTES = [
    ("get", "/Users/Me", [], "app, tvspike"),
    ("get", "/UserItems/Resume", ["userId", "limit", "mediaTypes", "fields", "enableImageTypes", "imageTypeLimit",
                                  "enableUserData"], "app: Seguir viendo"),
    ("get", "/Shows/NextUp", ["userId", "limit", "fields", "enableImageTypes", "imageTypeLimit", "enableUserData",
                              "seriesId", "enableImages", "enableTotalRecordCount", "enableResumable"],
     "app: Seguir viendo, what a series' Reproducir plays, the series with something new"),
    ("get", "/Shows/{seriesId}/Episodes", ["userId", "limit", "enableUserData", "seasonId", "fields", "enableImageTypes",
                                          "imageTypeLimit"], "app: a series' first episode, a season's episodes"),
    ("get", "/Shows/{seriesId}/Seasons", ["userId", "fields", "enableImages", "enableUserData"],
     "app: a series' page, its season tabs"),
    ("get", "/Items/{itemId}/Similar", ["userId", "limit", "fields"], "app: a page's Más como esta, Inicio's Porque viste"),
    ("get", "/Items/Latest", ["userId", "includeItemTypes", "limit", "fields", "enableImageTypes", "imageTypeLimit"],
     "app: Películas añadidas, the glass backdrop"),
    ("get", "/Items", ["userId", "includeItemTypes", "recursive", "sortBy", "sortOrder", "limit", "fields",
                       "enableImageTypes", "imageTypeLimit", "enableTotalRecordCount", "parentId", "is4K",
                       "startIndex", "enableImages", "enableUserData", "isPlayed", "minCommunityRating", "ids",
                       "personIds", "genres", "searchTerm", "isFavorite"],
     "app: Series, the carousel's candidates and their streams, someone's titles, the rail's grids and what is "
     "4K in them, Buscar's titles, Mi lista's favourites, the episode a series was last watched at, "
     "what was watched lately (Porque viste); tvspike: items"),
    ("get", "/Persons", ["searchTerm", "limit", "userId", "enableImages", "enableImageTypes", "imageTypeLimit"],
     "app: Buscar's people"),
    ("get", "/Items/{itemId}", ["userId"], "app: the player, a title's page, a person's; tvspike: items, history"),
    ("get", "/UserViews", ["userId"], "app: the libraries of Anime and Documentales; tvspike: items"),
    ("get", "/Videos/{itemId}/stream", ["container", "static", "mediaSourceId"], "app: the file as it is"),
    ("get", "/Videos/{routeItemId}/{routeMediaSourceId}/Subtitles/{routeIndex}/Stream.{routeFormat}", [],
     "app: an external ASS file"),
    ("get", "/Items/{itemId}/Images/{imageType}", ["tag", "fillWidth", "fillHeight", "quality", "blur", "maxWidth",
                                                   "maxHeight"], "app: cards, backdrops, logos, the server's blur"),
]
FIELDS = ["Overview", "MediaSources", "MediaStreams", "Genres", "ChildCount", "People", "DateCreated",
          "DateLastMediaAdded"]
LEGACY = "/Users/{userId}/"


def read_env(path):
    values = {}
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip()
    return values


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    base = read_env(sys.argv[1]).get("JELLYFIN_URL", "").rstrip("/")
    if not base:
        raise SystemExit("JELLYFIN_URL is empty")
    request = urllib.request.Request(base + "/api-docs/openapi.json", headers={"User-Agent": "vesper-spike-check"})
    with urllib.request.urlopen(request, timeout=60) as response:
        spec = json.loads(response.read())
    print("server API version:", spec.get("info", {}).get("version", "?"))
    failures = 0
    for method, path, params, who in ROUTES:
        if path.startswith(LEGACY):
            print("LEGACY ", method.upper(), path)
            failures += 1
            continue
        operation = spec.get("paths", {}).get(path, {}).get(method)
        if operation is None:
            print("MISSING", method.upper(), path)
            failures += 1
            continue
        known = {p.get("name") for p in operation.get("parameters", [])}
        unknown = [p for p in params if p not in known]
        deprecated = " (deprecated)" if operation.get("deprecated") else ""
        print("ok     " if not unknown and not deprecated else "CHECK  ", method.upper(), path, deprecated,
              ("unknown: " + ", ".join(unknown)) if unknown else "", "·", who)
        failures += bool(unknown) or bool(deprecated)
    fields = spec.get("components", {}).get("schemas", {}).get("ItemFields", {}).get("enum", [])
    missing = [f for f in FIELDS if f not in fields]
    print("fields  ok" if not missing else "fields MISSING: " + ", ".join(missing))
    failures += bool(missing)
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
