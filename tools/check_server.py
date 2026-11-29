"""Check the Jellyfin server against what kodyfin relies on.

Usage: python tools/check_server.py [--openapi local_copy.json]

1. Every endpoint, query parameter, enum value and response field we use,
   checked against the server's own OpenAPI document. Add an endpoint to
   ENDPOINTS before using it in an add-on.
2. The legacy routes JellyCon still calls. They are hidden from the OpenAPI
   document, so they are probed: without a token an existing route answers
   401 (or 405 for another method) and a missing one answers 404.
3. With JELLYFIN_TOKEN set: the user's libraries, with type and item count.

Read-only: it only sends GET requests. Secrets are never printed.
"""

import argparse
import json
import sys
import urllib.error
import urllib.request
from pathlib import Path

from devenv import Jellyfin

# (purpose, method, path, query parameters we send)
ENDPOINTS = [
    ("Server version", "get", "/System/Info/Public", []),
    ("User id from token", "get", "/Users/Me", []),
    ("Libraries (Pelis / Series rows)", "get", "/UserViews", ["userId"]),
    ("Seguir viendo: in progress", "get", "/UserItems/Resume",
     ["userId", "limit", "mediaTypes", "fields", "enableImageTypes", "imageTypeLimit", "enableUserData"]),
    ("Seguir viendo: next up", "get", "/Shows/NextUp",
     ["userId", "limit", "fields", "seriesId", "enableResumable", "enableRewatching", "nextUpDateCutoff"]),
    ("Novedades: latest per library", "get", "/Items/Latest",
     ["userId", "parentId", "limit", "includeItemTypes", "groupItems", "fields", "enableImageTypes"]),
    # The server index pages each library (DateCreated,SortName ascending), asks again with
    # is4K for the 4K flag, with minDateLastSaved for the daily update, and counts with limit=0.
    ("Grids, search, index, Trakt catch-up", "get", "/Items",
     ["userId", "parentId", "recursive", "includeItemTypes", "startIndex", "limit", "sortBy", "sortOrder",
      "fields", "searchTerm", "nameStartsWith", "isPlayed", "is4K", "genres", "genreIds", "personIds",
      "minDateLastSaved", "minDateLastSavedForUser", "hasTmdbId", "filters", "ids",
      "enableTotalRecordCount", "enableUserData", "enableImages", "enableImageTypes", "imageTypeLimit"]),
    ("Item detail", "get", "/Items/{itemId}", ["userId"]),
    ("Porque viste: similar", "get", "/Items/{itemId}/Similar", ["userId", "limit", "fields"]),
    ("Seasons", "get", "/Shows/{seriesId}/Seasons", ["userId", "fields", "enableUserData"]),
    # The player's Siguiente episodio: from the episode on (startItemId), seasons included
    ("Episodes, up next", "get", "/Shows/{seriesId}/Episodes",
     ["userId", "seasonId", "fields", "startItemId", "limit", "enableUserData", "enableImageTypes"]),
    ("Genre tiles", "get", "/Genres", ["userId", "parentId", "includeItemTypes"]),
    ("People on the server", "get", "/Persons", ["searchTerm", "userId", "limit"]),
    ("Segment marks and skips", "get", "/MediaSegments/{itemId}", ["includeSegmentTypes"]),
    ("Images resized by the server", "get", "/Items/{itemId}/Images/{imageType}",
     ["fillWidth", "fillHeight", "maxWidth", "quality", "tag", "format"]),
    ("Versions (Elegir version)", "post", "/Items/{itemId}/PlaybackInfo", ["userId", "maxStreamingBitrate"]),
    ("Marcar como vista", "post", "/UserPlayedItems/{itemId}", ["userId", "datePlayed"]),
    ("Marcar como no vista", "delete", "/UserPlayedItems/{itemId}", ["userId"]),
    ("Movie recommendations", "get", "/Movies/Recommendations",
     ["userId", "parentId", "categoryLimit", "itemLimit", "fields"]),
    ("Quick Connect: enabled?", "get", "/QuickConnect/Enabled", []),
    ("Quick Connect: start", "post", "/QuickConnect/Initiate", []),
    ("Quick Connect: poll", "get", "/QuickConnect/Connect", ["secret"]),
    ("Quick Connect: log in", "post", "/Users/AuthenticateWithQuickConnect", []),
    ("Password log in (fallback)", "post", "/Users/AuthenticateByName", []),
]

# Enum values we depend on: schema name -> values
ENUMS = {
    # DateLastContentAdded: a series library by its newest episode (Series rows and grids)
    "ItemSortBy": ["DateCreated", "DateLastContentAdded", "SortName", "ProductionYear", "CommunityRating",
                   "DatePlayed", "Random"],
    "SortOrder": ["Ascending", "Descending"],
    "ItemFields": ["ProviderIds", "Overview", "People", "Genres", "DateCreated", "MediaSources",
                   "MediaStreams", "Chapters", "PrimaryImageAspectRatio", "ChildCount", "DateLastMediaAdded",
                   "Width", "Height",
                   # The item menu's facts on every card: trailer and number of versions
                   "RemoteTrailers", "MediaSourceCount"],
    "BaseItemKind": ["Movie", "Series", "Season", "Episode", "BoxSet", "Person"],
    "ImageType": ["Primary", "Backdrop", "Logo", "Thumb"],
    "ItemFilter": ["IsPlayed", "IsUnplayed", "IsResumable"],
    "MediaSegmentType": ["Intro", "Outro", "Recap", "Preview"],
    "CollectionType": ["movies", "tvshows"],
}

# Response fields we read: schema name -> properties
FIELDS = {
    "BaseItemDto": ["Id", "Name", "ProviderIds", "ImageTags", "BackdropImageTags", "CommunityRating",
                    "ProductionYear", "RunTimeTicks", "UserData", "SeriesId", "SeriesName",
                    "ParentIndexNumber", "IndexNumber", "Width", "Height", "MediaSources", "Chapters",
                    "People", "Genres", "Overview", "DateCreated", "CollectionType", "ChildCount",
                    "RemoteTrailers", "OfficialRating", "PremiereDate", "EndDate", "Status", "SeasonId",
                    "SeasonName", "ParentLogoItemId", "ParentLogoImageTag", "ParentBackdropItemId",
                    "ParentBackdropImageTags", "ParentThumbItemId", "ParentThumbImageTag", "Type",
                    "MediaSourceCount"],
    "BaseItemDtoQueryResult": ["Items", "TotalRecordCount"],
    "UserItemDataDto": ["PlaybackPositionTicks", "PlayedPercentage", "Played", "LastPlayedDate",
                        "UnplayedItemCount"],
    "BaseItemPerson": ["Id", "Name", "Role", "Type", "PrimaryImageTag"],
    "MediaUrl": ["Url", "Name"],
    "MediaSourceInfo": ["Id", "Name", "MediaStreams", "Size", "Bitrate"],
    "MediaStream": ["Type", "Width", "Height", "VideoRange", "VideoRangeType", "Codec", "DisplayTitle"],
    "MediaSegmentDto": ["Type", "StartTicks", "EndTicks"],
    "MediaSegmentDtoQueryResult": ["Items"],
    "QuickConnectResult": ["Secret", "Code", "Authenticated"],
    "AuthenticationResult": ["AccessToken", "User"],
}

# Routes JellyCon 1.1.0 calls that are no longer in the OpenAPI document
JELLYCON_LEGACY = [
    "/Users/{id}/Items",
    "/Users/{id}/Items/Resume",
    "/Users/{id}/Items/Latest",
    "/Users/{id}/Views",
    "/Users/{id}/Items/{id}",
    "/Users/{id}/Items/{id}/Intros",
    "/Users/{id}/PlayedItems/{id}",
    "/Users/{id}/FavoriteItems/{id}",
]


def find_path(paths, wanted):
    """Match ignoring case and parameter names, as Jellyfin's routing does."""
    def shape(p):
        return "/".join("{}" if s.startswith("{") else s.lower() for s in p.split("/"))
    for path in paths:
        if shape(path) == shape(wanted):
            return path
    return None


def check_openapi(spec):
    problems = 0
    paths = spec.get("paths", {})
    schemas = spec.get("components", {}).get("schemas", {})
    print(f"OpenAPI {spec.get('openapi')}, server API {spec.get('info', {}).get('version')}, {len(paths)} paths")

    for purpose, method, wanted, params in ENDPOINTS:
        path = find_path(paths, wanted)
        operation = paths.get(path, {}).get(method) if path else None
        if not operation:
            problems += 1
            print(f"  MISSING {method.upper():4} {wanted:40} {purpose}")
            continue
        declared = {p.get("name", "").lower() for p in operation.get("parameters", []) if p.get("in") == "query"}
        notes = [f"no {p}" for p in params if p.lower() not in declared]
        if operation.get("deprecated"):
            notes.insert(0, "deprecated")
        problems += bool(notes)
        print(f"  {'WARN' if notes else 'ok':7} {method.upper():4} {path:40} {purpose}" + (f"  ({', '.join(notes)})" if notes else ""))

    for name, wanted in ENUMS.items():
        values = schemas.get(name, {}).get("enum")
        missing = wanted if values is None else [v for v in wanted if v not in values]
        problems += bool(missing)
        print(f"  {'WARN' if missing else 'ok':7} enum {name}" + (f"  (missing {missing})" if missing else ""))

    for name, wanted in FIELDS.items():
        props = schemas.get(name, {}).get("properties")
        missing = wanted if props is None else [f for f in wanted if f not in props]
        problems += bool(missing)
        print(f"  {'WARN' if missing else 'ok':7} schema {name}" + (f"  (missing {missing})" if missing else ""))
    return problems


def check_legacy_routes(base):
    """Probe routes without a token: 401 or 405 means the route exists, 404 means it is gone."""
    problems = 0
    zero = "0" * 32
    for route in JELLYCON_LEGACY:
        request = urllib.request.Request(base + route.replace("{id}", zero), headers={"User-Agent": "kodyfin-dev"})
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                code = response.status
        except urllib.error.HTTPError as error:
            code = error.code
        exists = code in (401, 405)
        problems += not exists
        print(f"  {'ok' if exists else 'GONE':7} {route:40} HTTP {code}")
    return problems


def show_libraries(server):
    me = server.get("/Users/Me")
    views = server.get("/UserViews", userId=me["Id"]).get("Items", [])
    print(f"  Token valid. {len(views)} libraries:")
    kinds = {"movies": "Movie", "tvshows": "Series"}
    for view in views:
        kind = kinds.get(view.get("CollectionType"))
        count = "-"
        if kind:
            result = server.get("/Items", userId=me["Id"], parentId=view["Id"], recursive="true",
                                includeItemTypes=kind, limit=0, enableTotalRecordCount="true")
            count = result.get("TotalRecordCount")
        print(f"    {view.get('CollectionType') or '?':9} {str(count):>5}  {view.get('Name')}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--openapi", help="use a local copy of openapi.json instead of downloading it")
    args = parser.parse_args()

    server = Jellyfin()
    info = server.get("/System/Info/Public")
    print(f"Server: {info.get('ProductName')} {info.get('Version')}, Quick Connect enabled: {server.get('/QuickConnect/Enabled')}")

    if args.openapi:
        spec = json.loads(Path(args.openapi).read_text(encoding="utf-8"))
    else:
        spec = server.get("/api-docs/openapi.json")

    print("\n1. Endpoints in the server's OpenAPI document")
    problems = check_openapi(spec)
    print("\n2. Legacy routes JellyCon needs (hidden from the OpenAPI document)")
    problems += check_legacy_routes(server.base)
    print("\n3. Live, read-only")
    if server.token:
        show_libraries(server)
    else:
        print("  Skipped: no JELLYFIN_TOKEN in .env (run tools/jellyfin_login.py).")

    print(f"\nProblems: {problems}")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
