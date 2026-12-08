"""Check every Jellyfin route Vesper's spike uses against the server's own OpenAPI document.

Usage: python -I native/tools/check_routes.py <path to kodyfin's .env>

Reads JELLYFIN_URL from that file and downloads /api-docs/openapi.json (one GET, no token). Prints only
route names and verdicts, never the address. Keep ROUTES in step with the app's jellyfin/Server.kt,
player/Playback.kt and ui/Glass.kt (through the SDK 1.9.4) and with native/tools/tvspike.py (items,
history). Every route here is a read: the spike writes nothing to Jellyfin (jellyfin/Guard.kt).

Then TMDb's routes (tmdb/Tmdb.kt) against TMDb's public API document, and with TMDB_API_KEY one live page
of each: counts only, never the key (it goes in the address).
"""

import json
import sys
import urllib.parse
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
                       "personIds", "genres", "searchTerm", "isFavorite", "minDateLastSaved"],
     "app: Series, the carousel's candidates and their streams, the daily index by TMDb id and what of Top 10 "
     "is finished, someone's titles, the rail's grids and what is "
     "4K in them, Buscar's titles, Mi lista's favourites, the episode a series was last watched at, "
     "what was watched lately (Porque viste), the films finished and the next of their sagas (Termina la saga); "
     "tvspike: items"),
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
          "DateLastMediaAdded", "ProviderIds"]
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
    failures += check_tmdb(read_env(sys.argv[1]).get("TMDB_API_KEY", "").strip().strip('"'))
    sys.exit(1 if failures else 0)


# TMDb, with the household's key (app: tmdb/Tmdb.kt): (path in TMDb's API document, query parameters sent,
# answer fields read, who). page is answered on trending, as on TMDb's other lists, though the document
# leaves it out there (Kodyfin's tools/check_server.py notes it the same way).
TMDB_OPENAPI = "https://developer.themoviedb.org/openapi/tmdb-api.json"
TMDB_ROUTES = [
    ("/3/trending/all/{time_window}", ["language", "page"], ["total_pages", "results.id", "results.media_type"],
     "app: Top 10 de la semana (DailyKeeper)"),
    ("/3/movie/{movie_id}", ["language"], ["belongs_to_collection.id"], "app: a film's saga, where the server names none"),
    ("/3/collection/{collection_id}", ["language"], ["name", "parts.id", "parts.release_date"],
     "app: a film's saga, its name and films (tmdb/Sagas.kt)"),
    ("/3/watch/providers/movie", ["language", "watch_region"], ["results.provider_id", "results.logo_path"],
     "app: Mis servicios' logos (services/ProviderLogos.kt)"),
    ("/3/watch/providers/tv", ["language", "watch_region"], ["results.provider_id", "results.logo_path"],
     "app: Mis servicios' logos (services/ProviderLogos.kt)"),
]
TMDB_UNDOCUMENTED = {("/3/trending/all/{time_window}", "page")}


def _schema_has(schema, dotted):
    """Whether a response schema declares a property, 'results.id' meaning id inside results."""
    for part in dotted.split("."):
        if schema.get("type") == "array":
            schema = schema.get("items") or {}
        schema = (schema.get("properties") or {}).get(part)
        if schema is None:
            return False
    return True


def check_tmdb(key):
    """The routes against TMDb's document, then one live page of each with the key: counts only."""
    request = urllib.request.Request(TMDB_OPENAPI, headers={"User-Agent": "vesper-spike-check"})
    with urllib.request.urlopen(request, timeout=60) as response:
        spec = json.loads(response.read())
    print("TMDb API document", spec.get("info", {}).get("version", "?"))
    failures = 0
    for path, params, read, who in TMDB_ROUTES:
        operation = spec.get("paths", {}).get(path, {}).get("get")
        if operation is None:
            print("MISSING GET", path)
            failures += 1
            continue
        declared = {p.get("name") for p in operation.get("parameters", []) if p.get("in") == "query"}
        notes = ["no " + p for p in params if p not in declared and (path, p) not in TMDB_UNDOCUMENTED]
        try:
            schema = operation["responses"]["200"]["content"]["application/json"]["schema"]
        except KeyError:
            schema = {}
        notes += ["no field " + f for f in read if not _schema_has(schema, f)]
        print("ok     " if not notes else "CHECK  ", "GET", path, ("(" + ", ".join(notes) + ")") if notes else "", "·", who)
        failures += bool(notes)
    if not key:
        print("TMDb live call skipped: no TMDB_API_KEY in .env")
        return failures
    token = key.count(".") == 2 and len(key) > 60
    pages = []
    for page in (1, 2):
        query = urllib.parse.urlencode({"language": "es-ES", "page": page, **({} if token else {"api_key": key})})
        headers = {"User-Agent": "vesper-spike-check", **({"Authorization": "Bearer " + key} if token else {})}
        try:
            with urllib.request.urlopen(urllib.request.Request("https://api.themoviedb.org/3/trending/all/week?" + query,
                                                               headers=headers), timeout=30) as response:
                pages.append(json.loads(response.read()))
        except Exception as error:  # never the address: it holds the key
            print("TMDb live call failed:", type(error).__name__)
            return failures + 1
    kinds = [r.get("media_type") for r in pages[0].get("results", [])]
    differ = [r.get("id") for r in pages[0].get("results", [])] != [r.get("id") for r in pages[1].get("results", [])]
    print("ok      TMDb trending this week: page 1 of {} holds {} films and {} series, page 2 {}".format(
        pages[0].get("total_pages"), kinds.count("movie"), kinds.count("tv"), "differs" if differ else "is the same"))
    return failures + (0 if differ else 1)


if __name__ == "__main__":
    main()
