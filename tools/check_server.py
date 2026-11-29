"""Check the Jellyfin server and TMDb against what kodyfin relies on.

Usage: python tools/check_server.py [--openapi local_copy.json] [--tmdb-openapi local_copy.json]

1. Every endpoint, query parameter, enum value and response field we use,
   checked against the server's own OpenAPI document. Add an endpoint to
   ENDPOINTS before using it in an add-on.
2. The legacy routes JellyCon still calls. They are hidden from the OpenAPI
   document, so they are probed: without a token an existing route answers
   401 (or 405 for another method) and a missing one answers 404.
3. With JELLYFIN_TOKEN set: the user's libraries, with type and item count.
4. Every TMDb endpoint we use (TMDB_ENDPOINTS), against TMDb's public API
   document, and with TMDB_API_KEY set one live call: the key, and this week's
   trending titles (counts only).
5. The segment databases behind Saltar intro and the next episode (SEGMENT_APIS):
   TheIntroDB, IntroDB and AniSkip, each against its own published API document
   (TheIntroDB's is YAML: needs PyYAML, else skipped), then one live call each
   with the documents' own public examples, to tell an outage from a change; and
   Fribb's anime list, which maps a series' TVDb or TMDb season to the MyAnimeList
   id AniSkip asks by: the fields kodyfin.segmentsources.anime_rows reads.

Read-only: it only sends GET requests. Secrets are never printed, nor request URLs.
"""

import argparse
import json
import sys
import urllib.error
import urllib.request
from pathlib import Path

from devenv import REPO, Jellyfin, read_env

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import tmdb  # noqa: E402

# (purpose, method, path, query parameters we send)
ENDPOINTS = [
    ("Server version", "get", "/System/Info/Public", []),
    ("User id from token", "get", "/Users/Me", []),
    ("Libraries (Bibliotecas and the library rows)", "get", "/UserViews", ["userId"]),
    # The daily rows ask for it too, with ids and user data only (enableImages=false)
    ("Seguir viendo: in progress", "get", "/UserItems/Resume",
     ["userId", "limit", "mediaTypes", "fields", "enableImageTypes", "imageTypeLimit", "enableUserData",
      "enableImages", "enableTotalRecordCount"]),
    ("Seguir viendo: next up", "get", "/Shows/NextUp",
     ["userId", "limit", "fields", "seriesId", "enableResumable", "enableRewatching", "nextUpDateCutoff"]),
    ("Novedades: latest per library", "get", "/Items/Latest",
     ["userId", "parentId", "limit", "includeItemTypes", "groupItems", "fields", "enableImageTypes"]),
    # The server index pages each library (DateCreated,SortName ascending), asks again with
    # is4K for the 4K flag, with minDateLastSaved for the daily update, and counts with limit=0.
    # The daily rows list what the user played (isPlayed, sortBy DatePlayed, the last year's
    # episodes by minDateLastSavedForUser) and fetch their cards by ids, as the grids do. The grids
    # (kodyfin.grid) take their titles from the index and ask for the ids the user has watched
    # (isPlayed, for Sin ver); without an index they page a library with sortBy and filter it on
    # the server: isPlayed, is4K and genres.
    # Bibliotecas asks each library for its newest few with their backdrops and its total.
    # A Reparto row asks for its people by ids with ProviderIds (their TMDb ids); a person page
    # without a whole server index finds the person's titles with personIds.
    # Mi lista lists the favourite films and series of every library with isFavorite.
    ("Grids, search, index, daily rows, library rows, Mi lista", "get", "/Items",
     ["userId", "parentId", "recursive", "includeItemTypes", "startIndex", "limit", "sortBy", "sortOrder",
      "fields", "searchTerm", "nameStartsWith", "isPlayed", "is4K", "genres", "genreIds", "personIds",
      "minDateLastSaved", "minDateLastSavedForUser", "hasTmdbId", "filters", "ids", "isFavorite",
      "enableTotalRecordCount", "enableUserData", "enableImages", "enableImageTypes", "imageTypeLimit"]),
    ("Item detail", "get", "/Items/{itemId}", ["userId"]),
    ("Porque viste: similar", "get", "/Items/{itemId}/Similar", ["userId", "limit", "fields"]),
    ("Seasons", "get", "/Shows/{seriesId}/Seasons", ["userId", "fields", "enableUserData"]),
    # The player's Siguiente episodio: from the episode on (startItemId), seasons included, with the
    # ids and chapters the skips need and the episode's own image for the next-episode card
    ("Episodes, up next", "get", "/Shows/{seriesId}/Episodes",
     ["userId", "seasonId", "fields", "startItemId", "limit", "enableUserData", "enableImageTypes",
      "imageTypeLimit"]),
    ("Genre tiles", "get", "/Genres", ["userId", "parentId", "includeItemTypes"]),
    ("People on the server", "get", "/Persons", ["searchTerm", "userId", "limit"]),
    # Buscar's Personas: each person TMDb finds is kept only when the server knows them by name
    ("Person by name (Personas, person page)", "get", "/Persons/{name}", ["userId"]),
    ("Segment marks and skips", "get", "/MediaSegments/{itemId}", ["includeSegmentTypes"]),
    ("Images resized by the server", "get", "/Items/{itemId}/Images/{imageType}",
     ["fillWidth", "fillHeight", "maxWidth", "quality", "tag", "format"]),
    ("Versions (Elegir version)", "post", "/Items/{itemId}/PlaybackInfo", ["userId", "maxStreamingBitrate"]),
    ("Marcar como vista", "post", "/UserPlayedItems/{itemId}", ["userId", "datePlayed"]),
    ("Marcar como no vista", "delete", "/UserPlayedItems/{itemId}", ["userId"]),
    # Post-play rating, as Netflix's: No me gusta / Me gusta (likes), Me encanta (a favourite too)
    ("Me gusta / No me gusta", "post", "/UserItems/{itemId}/Rating", ["userId", "likes"]),
    ("Rating taken back", "delete", "/UserItems/{itemId}/Rating", ["userId"]),
    # Mi lista is the favourites: its heart and the item menu add and remove, as Me encanta will
    ("Mi lista, Me encanta: a favourite", "post", "/UserFavoriteItems/{itemId}", ["userId"]),
    ("Quitar de Mi lista", "delete", "/UserFavoriteItems/{itemId}", ["userId"]),
    ("Movie recommendations", "get", "/Movies/Recommendations",
     ["userId", "parentId", "categoryLimit", "itemLimit", "fields"]),
    ("Quick Connect: enabled?", "get", "/QuickConnect/Enabled", []),
    ("Quick Connect: start", "post", "/QuickConnect/Initiate", []),
    ("Quick Connect: poll", "get", "/QuickConnect/Connect", ["secret"]),
    ("Quick Connect: log in", "post", "/Users/AuthenticateWithQuickConnect", []),
    ("Password log in (fallback)", "post", "/Users/AuthenticateByName", []),
    # Ajustes, Cuentas: Cerrar sesión ends kodyfin's session on the server
    ("Cerrar sesion", "post", "/Sessions/Logout", []),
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
                    "MediaSourceCount",
                    # A series' newest episode: the index's date added for series (the grids' sort)
                    "DateLastMediaAdded",
                    # The skips: an anime series numbered in absolute order maps to AniSkip so
                    "DisplayOrder"],
    # The skips: chapter names in the file (Intro, Credits...) are segment marks
    "ChapterInfo": ["StartPositionTicks", "Name"],
    "BaseItemDtoQueryResult": ["Items", "TotalRecordCount"],
    # IsFavorite and Rating: the user's favourites and ratings weigh on Recomendado para ti
    "UserItemDataDto": ["PlaybackPositionTicks", "PlayedPercentage", "Played", "LastPlayedDate",
                        "UnplayedItemCount", "IsFavorite", "Rating", "Likes"],
    "BaseItemPerson": ["Id", "Name", "Role", "Type", "PrimaryImageTag"],
    "MediaUrl": ["Url", "Name"],
    "MediaSourceInfo": ["Id", "Name", "MediaStreams", "Size", "Bitrate"],
    "MediaStream": ["Type", "Width", "Height", "VideoRange", "VideoRangeType", "Codec", "DisplayTitle"],
    "MediaSegmentDto": ["Type", "StartTicks", "EndTicks"],
    "MediaSegmentDtoQueryResult": ["Items"],
    "QuickConnectResult": ["Secret", "Code", "Authenticated"],
    "AuthenticationResult": ["AccessToken", "User"],
}

# TMDb, with the user's own key: (purpose, path in TMDb's API document, query parameters we send).
# The key goes as api_key, or a v4 token as a bearer header (the document shows the latter).
TMDB_OPENAPI = "https://developer.themoviedb.org/openapi/tmdb-api.json"
TMDB_ENDPOINTS = [
    ("Key check (Ajustes, as the key is typed, and this tool)", "/3/authentication", []),
    # page is answered, as on TMDb's other lists, though the document leaves it out here
    ("Top 10: trending this week", "/3/trending/all/{time_window}", ["language", "page"]),
    ("Termina la saga: a film's collection; Recomendado: with its recommendations appended",
     "/3/movie/{movie_id}", ["language", "append_to_response"]),
    ("Recomendado: a series' recommendations", "/3/tv/{series_id}/recommendations", ["language"]),
    # The film page's saga row too, which takes the collection's name from the same answer
    ("Termina la saga, a film's saga: a collection's name and films", "/3/collection/{collection_id}", ["language"]),
    # Próximamente: when the next episode of a series the user follows airs (the daily work)
    ("Proximamente: a series' next episode", "/3/tv/{series_id}", ["language"]),
    ("Buscar: Personas", "/3/search/person", ["query", "language", "include_adult", "page"]),
    # The person page asks once, with its credits and bio translations appended
    ("Person page", "/3/person/{person_id}", ["language", "append_to_response"]),
    ("Person page: films (appended)", "/3/person/{person_id}/movie_credits", ["language"]),
    ("Person page: series (appended)", "/3/person/{person_id}/tv_credits", ["language"]),
    ("Person page: bio in other languages (appended)", "/3/person/{person_id}/translations", []),
    # Spanish first, then English: a second request, as include_video_language is documented
    # for series only
    ("Ver trailer of a film not on the server", "/3/movie/{movie_id}/videos", ["language"]),
    ("Ver trailer of a series not on the server", "/3/tv/{series_id}/videos", ["language"]),
]
TMDB_UNDOCUMENTED = {("/3/trending/all/{time_window}", "page")}
# Response fields we read: path -> properties of the answer (dotted: inside a list or object)
TMDB_FIELDS = {
    "/3/trending/all/{time_window}": ["total_pages", "results.id", "results.media_type"],
    "/3/movie/{movie_id}": ["belongs_to_collection.id"],
    "/3/tv/{series_id}/recommendations": ["results.id", "results.media_type"],
    "/3/collection/{collection_id}": ["name", "parts.id", "parts.release_date"],
    # The document declares next_episode_to_air with no shape (its example is null): it has
    # last_episode_to_air's, whose fields are checked (and answered so, checked live 29 Nov 2026)
    "/3/tv/{series_id}": ["next_episode_to_air", "last_episode_to_air.air_date", "last_episode_to_air.season_number",
                          "last_episode_to_air.episode_number"],
    "/3/search/person": ["results.id", "results.name", "results.known_for_department", "results.gender",
                         "results.profile_path", "results.popularity"],
    "/3/person/{person_id}": ["id", "name", "biography", "birthday", "place_of_birth", "known_for_department",
                              "gender", "profile_path"],
    # adult: such titles are left out; genre_ids: talk, news and reality shows too, in crew as in cast
    "/3/person/{person_id}/movie_credits": [
        "cast.id", "cast.title", "cast.original_title", "cast.character", "cast.release_date", "cast.poster_path",
        "cast.popularity", "cast.genre_ids", "cast.adult", "crew.id", "crew.title", "crew.original_title",
        "crew.job", "crew.department", "crew.release_date", "crew.poster_path", "crew.popularity",
        "crew.genre_ids", "crew.adult"],
    "/3/person/{person_id}/tv_credits": [
        "cast.id", "cast.name", "cast.original_name", "cast.character", "cast.first_air_date", "cast.poster_path",
        "cast.popularity", "cast.genre_ids", "cast.episode_count", "cast.adult", "crew.id", "crew.name",
        "crew.original_name", "crew.job", "crew.department", "crew.first_air_date", "crew.poster_path",
        "crew.popularity", "crew.genre_ids", "crew.adult"],
    # Spanish of Spain before other Spanish, then English
    "/3/person/{person_id}/translations": ["translations.iso_639_1", "translations.iso_3166_1",
                                           "translations.data.biography"],
    "/3/movie/{movie_id}/videos": ["results.key", "results.site", "results.type", "results.iso_639_1",
                                   "results.official"],
    "/3/tv/{series_id}/videos": ["results.key", "results.site", "results.type", "results.iso_639_1",
                                 "results.official"],
}

# Segment databases (service.kodyfin's skips and next episode), each checked against the API
# document it publishes: (name, document URL, format, endpoints, live probe). An endpoint is
# (purpose, path in the document, query parameters we send, response fields we read; dotted:
# inside a list or object, through $ref and oneOf). The probe uses the document's own example.
SEGMENT_APIS = [
    ("TheIntroDB", "https://theintrodb.org/openapi.yaml", "yaml", [
        # TVDb is its identity: the series' TVDb id (else TMDb, else IMDb), season and episode, the
        # episode's own TVDb id to pin it, and the file's length to pick the release version
        ("Intro, recap, credits and preview of a film or episode", "/media",
         ["tvdb_id", "tmdb_id", "imdb_id", "season", "episode", "tvdb_episode_id", "duration_ms", "details"],
         ["tvdb_id", "season", "episode", "group_duration_ms", "intro.start_ms", "intro.end_ms",
          "intro.confidence", "intro.submission_count", "recap.start_ms", "recap.end_ms",
          "recap.submission_count", "credits.start_ms", "credits.end_ms", "credits.submission_count",
          "preview.start_ms", "preview.end_ms", "preview.submission_count"]),
    ], "https://api.theintrodb.org/v4/media?tvdb_id=71663&season=1&episode=1"),
    ("IntroDB", "https://api.introdb.app/openapi.json", "json", [
        ("Intro, recap and outro of an episode; a film's credits and post-credits scene", "/segments",
         ["imdb_id", "season", "episode", "is_movie"],
         ["intro.start_ms", "intro.end_ms", "intro.confidence", "intro.submission_count", "recap.start_ms",
          "recap.end_ms", "outro.start_ms", "outro.end_ms", "post_credits.start_ms", "post_credits.end_ms"]),
    ], "https://api.introdb.app/segments?imdb_id=tt0903747&season=1&episode=1"),
    ("AniSkip", "https://api.aniskip.com/openapi.json", "json", [
        # Anime only: the MyAnimeList id and episode, mapped from TVDb or TMDb (Fribb's anime-lists)
        ("Opening, ending and recap of an anime episode", "/v2/skip-times/{animeId}/{episodeNumber}",
         ["types", "episodeLength"],
         ["found", "results.interval.startTime", "results.interval.endTime", "results.skipType",
          "results.episodeLength"]),
    ], "https://api.aniskip.com/v2/skip-times/21/1?types=op&types=ed&episodeLength=0"),
]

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


def _schema_has(schema, dotted):
    """Whether a response schema declares a property, 'results.id' meaning id inside results."""
    for part in dotted.split("."):
        if schema.get("type") == "array":
            schema = schema.get("items") or {}
        schema = (schema.get("properties") or {}).get(part)
        if schema is None:
            return False
    return True


def check_tmdb_openapi(spec):
    problems = 0
    paths = spec.get("paths", {})
    print(f"TMDb API document {spec.get('info', {}).get('version')}, {len(paths)} paths")
    for purpose, path, params in TMDB_ENDPOINTS:
        operation = paths.get(path, {}).get("get")
        if not operation:
            problems += 1
            print(f"  MISSING GET  {path:40} {purpose}")
            continue
        declared = {p.get("name") for p in operation.get("parameters", []) if p.get("in") == "query"}
        notes = [f"no {p}" for p in params if p not in declared and (path, p) not in TMDB_UNDOCUMENTED]
        quiet = [f"{p} answered, not documented" for p in params if (path, p) in TMDB_UNDOCUMENTED]
        try:
            schema = operation["responses"]["200"]["content"]["application/json"]["schema"]
        except KeyError:
            schema = {}
        notes += [f"no field {f}" for f in TMDB_FIELDS.get(path, []) if not _schema_has(schema, f)]
        problems += bool(notes)
        print(f"  {'WARN' if notes else 'ok':7} GET  {path:40} {purpose}" + (f"  ({', '.join(notes + quiet)})"
                                                                             if notes or quiet else ""))
    return problems


def check_tmdb_live(key):
    """The key works and this week's trending titles come in pages. Counts only."""
    client = tmdb.Client(key)
    try:
        if not client.get("/authentication").get("success"):
            print("  WARN    the key was not accepted")
            return 1
        first, pages = client.trending()
        second, _ = client.trending(page=2)
    except tmdb.TmdbError as error:
        print(f"  WARN    {error}")
        return 1
    finally:
        client.close()
    paged = bool(second) and second != first
    print(f"  ok      key accepted; trending this week: {len(first)} films and series on page 1 of {pages}, "
          f"page 2 {'differs' if paged else 'is the same'}")
    return 0 if paged else 1


def _resolve(schema, spec):
    """The schema a local $ref points to (followed until there is none)."""
    for _ in range(20):
        if not isinstance(schema, dict) or "$ref" not in schema:
            break
        node = spec
        for part in schema["$ref"].lstrip("#/").split("/"):
            node = node.get(part) if isinstance(node, dict) else None
        schema = node
    return schema if isinstance(schema, dict) else {}


def _field_in(schema, parts, spec):
    """Whether a response schema declares a dotted field (parts), through $ref, oneOf, anyOf,
    allOf and lists: ['intro', 'start_ms'] is start_ms inside intro, a list of objects."""
    schema = _resolve(schema, spec)
    branches = [schema] + [_resolve(s, spec) for key in ("oneOf", "anyOf", "allOf") for s in schema.get(key) or []]
    for branch in branches:
        if branch.get("type") == "array":
            if _field_in(branch.get("items") or {}, parts, spec):
                return True
            continue
        if not parts:
            return True
        child = (branch.get("properties") or {}).get(parts[0])
        if child is not None and _field_in(child, parts[1:], spec):
            return True
    return False


def load_document(url, kind):
    request = urllib.request.Request(url, headers={"User-Agent": "kodyfin-dev"})
    with urllib.request.urlopen(request, timeout=60) as response:
        text = response.read().decode("utf-8")
    if kind == "yaml":
        import yaml  # PyYAML, for TheIntroDB's document only; the add-ons never need it
        return yaml.safe_load(text)
    return json.loads(text)


def probe_segment_api(name, url):
    """One live call with the document's own example: 200 or 404 (nothing submitted) means it
    answers; anything else is an outage, which playback must never wait for."""
    request = urllib.request.Request(url, headers={"User-Agent": "kodyfin-dev", "Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            code = response.status
    except urllib.error.HTTPError as error:
        code = error.code
    except (urllib.error.URLError, OSError) as error:
        print(f"  WARN    {name} does not answer ({error})")
        return 1
    answers = code in (200, 404)
    print(f"  {'ok' if answers else 'WARN':7} {name} answers: HTTP {code}" + ("" if answers else ", an outage"))
    return 0 if answers else 1


def check_segment_apis():
    problems = 0
    for name, url, kind, endpoints, probe in SEGMENT_APIS:
        try:
            spec = load_document(url, kind)
        except ImportError:
            print(f"  skipped {name}: its API document is YAML (pip install pyyaml)")
            continue
        except (urllib.error.URLError, OSError, ValueError) as error:
            problems += 1
            print(f"  WARN    {name}: API document not read ({error})")
            continue
        paths = spec.get("paths", {})
        print(f"  {name} API document {spec.get('info', {}).get('version')}, {len(paths)} paths")
        for purpose, path, params, fields in endpoints:
            operation = (paths.get(path) or {}).get("get")
            if not operation:
                problems += 1
                print(f"  MISSING GET  {path:44} {purpose}")
                continue
            declared = {p.get("name") for p in operation.get("parameters", []) if p.get("in") == "query"}
            notes = [f"no {p}" for p in params if p not in declared]
            responses = operation.get("responses") or {}
            try:
                schema = (responses.get("200") or responses.get(200))["content"]["application/json"]["schema"]
            except (KeyError, TypeError):
                schema = {}
            notes += [f"no field {f}" for f in fields if not _field_in(schema, f.split("."), spec)]
            problems += bool(notes)
            print(f"  {'WARN' if notes else 'ok':7} GET  {path:44} {purpose}" + (f"  ({', '.join(notes)})" if notes else ""))
        problems += probe_segment_api(name, probe)
    return problems


FRIBB = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-mini.json"
# What kodyfin.segmentsources.anime_rows reads of each entry
FRIBB_FIELDS = ("type", "mal_id", "tvdb_id", "themoviedb_id", "season", "episode_offset")


def check_anime_list():
    """Fribb's anime-list-mini.json (1.2 MB compressed, as the service fetches it weekly): the fields
    the map reads, and how many rows it keeps."""
    import gzip
    from kodyfin import segmentsources
    try:
        request = urllib.request.Request(FRIBB, headers={"User-Agent": "kodyfin-dev", "Accept-Encoding": "gzip"})
        with urllib.request.urlopen(request, timeout=60) as response:
            body = response.read()
            if response.headers.get("Content-Encoding") == "gzip":
                body = gzip.decompress(body)
        entries = json.loads(body.decode("utf-8"))
    except (urllib.error.URLError, OSError, ValueError) as error:
        print(f"  WARN    Fribb's anime list not read ({error})")
        return 1
    rows = segmentsources.anime_rows(entries)
    seen = {field for entry in entries for field in entry if field in FRIBB_FIELDS}
    missing = [field for field in FRIBB_FIELDS if field not in seen]
    print(f"  {'WARN' if missing or not rows else 'ok':7} Fribb's anime list: {len(entries)} entries, {len(rows)} kept"
          + (f"  (no {', '.join(missing)})" if missing else ""))
    return 1 if missing or not rows else 0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--openapi", help="use a local copy of openapi.json instead of downloading it")
    parser.add_argument("--tmdb-openapi", help="use a local copy of TMDb's API document instead of downloading it")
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

    print("\n4. TMDb")
    if args.tmdb_openapi:
        tmdb_spec = json.loads(Path(args.tmdb_openapi).read_text(encoding="utf-8"))
    else:
        request = urllib.request.Request(TMDB_OPENAPI, headers={"User-Agent": "kodyfin-dev"})
        with urllib.request.urlopen(request, timeout=60) as response:
            tmdb_spec = json.loads(response.read())
    problems += check_tmdb_openapi(tmdb_spec)
    key = read_env().get("TMDB_API_KEY", "")
    if key:
        problems += check_tmdb_live(key)
    else:
        print("  Live call skipped: no TMDB_API_KEY in .env.")

    print("\n5. Segment databases")
    problems += check_segment_apis()
    problems += check_anime_list()

    print(f"\nProblems: {problems}")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
