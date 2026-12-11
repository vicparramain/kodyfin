"""Check every Jellyfin route Vesper's spike uses against the server's own OpenAPI document.

Usage: python -I native/tools/check_routes.py <path to kodyfin's .env>
       python -I native/tools/check_routes.py --segments   (the segment databases alone, no .env)

Reads JELLYFIN_URL from that file and downloads /api-docs/openapi.json (one GET, no token). Prints only
route names and verdicts, never the address. Keep ROUTES in step with the app's jellyfin/Server.kt,
player/Playback.kt and ui/Glass.kt (through the SDK 1.9.4) and with native/tools/tvspike.py (items,
history). ROUTES are reads. WRITES are the writes jellyfin/Guard.kt lets through to the configured server
alone (the playback reports, the favourites, the watched marks and the rating), and SIGN_IN the first-run
wizard's sign-in, which it lets through to the Jellyfin being signed into alone (setup/SignIn.kt), each
checked in the document only, its body's schema and fields too: nothing is ever sent to them from here.

Then TMDb's routes (tmdb/Tmdb.kt) against TMDb's public API document, and with TMDB_API_KEY one live page
of each: counts only, never the key (it goes in the address).

Then the filler marks' sources (anime/Filler.kt, anime/FillerKeeper.kt): Jikan's route, its query and the answer's
fields against Jikan's API document and the address it names, one live page of a public entry; and Fribb's
anime list, the fields AnimeMap.row reads: counts only.

Then Trakt's routes (trakt/TraktApi.kt), their host, the fields sent and those read, against Trakt's current API
document (developer.trakt.tv's openapi.json; its Apiary blueprint is deprecated). Nothing is sent to Trakt: no
Client ID, no token, no device code.

Then the skips' segment databases (player/SegmentSources.kt; Kodyfin's tools/check_server.py SEGMENT_APIS): TheIntroDB,
IntroDB and AniSkip, each route, the query names sent and the answer's fields read against the database's own API
document (TheIntroDB's is YAML: needs PyYAML, else skipped) and the address it names, then one live GET each with the
documents' own public examples, to tell an outage from a change: HTTP codes only.
"""

import json
import sys
import urllib.error
import urllib.parse
import urllib.request

# (method, path, query parameters sent, who sends it)
ROUTES = [
    ("get", "/Users/Me", [], "app, tvspike"),
    ("get", "/UserItems/Resume", ["userId", "limit", "mediaTypes", "fields", "enableImageTypes", "imageTypeLimit",
                                  "enableUserData", "enableImages"],
     "app: Seguir viendo; the series followed (Próximamente); what is begun (the AI rows' daily pass, Tu resumen's)"),
    ("get", "/Shows/NextUp", ["userId", "limit", "fields", "enableImageTypes", "imageTypeLimit", "enableUserData",
                              "seriesId", "enableImages", "enableTotalRecordCount", "enableResumable", "nextUpDateCutoff"],
     "app: Seguir viendo, what a series' Reproducir plays, the series with something new, the series followed "
     "within the year (the filler marks, anime/FillerKeeper.kt)"),
    ("get", "/Shows/{seriesId}/Episodes", ["userId", "limit", "enableUserData", "seasonId", "fields", "enableImageTypes",
                                          "imageTypeLimit", "startItemId", "enableImages", "season", "isMissing"],
     "app: a series' first episode, a season's episodes, the episode after the one playing; Ponme al día's whole series; "
     "a series' episodes with their ids and marks, for what Trakt has watched (trakt/TraktJellyfin.kt); "
     "an anime's episodes for the filler marks, and those past a run of filler (anime/Filler.kt); whether the episode "
     "a reminder waits for has come, by its season, the missing ones left out (live/ReminderAlarms.kt)"),
    ("get", "/MediaSegments/{itemId}", ["includeSegmentTypes"], "app: the player's skips and the next episode's card"),
    ("get", "/Shows/{seriesId}/Seasons", ["userId", "fields", "enableImages", "enableUserData"],
     "app: a series' page, its season tabs; the player's Episodios"),
    ("get", "/Items/{itemId}/Similar", ["userId", "limit", "fields"],
     "app: a page's Más como esta, Inicio's Porque viste, the end panel's Más como esta"),
    ("get", "/Items/Latest", ["userId", "includeItemTypes", "limit", "fields", "enableImageTypes", "imageTypeLimit"],
     "app: Películas añadidas, the glass backdrop"),
    ("get", "/Items", ["userId", "includeItemTypes", "recursive", "sortBy", "sortOrder", "limit", "fields",
                       "enableImageTypes", "imageTypeLimit", "enableTotalRecordCount", "parentId", "is4K",
                       "startIndex", "enableImages", "enableUserData", "isPlayed", "minCommunityRating", "ids",
                       "personIds", "genres", "searchTerm", "isFavorite", "minDateLastSaved", "filters",
                       "minDateLastSavedForUser", "parentIndexNumber", "indexNumber", "isMissing"],
     "app: Trakt's side (trakt/TraktJellyfin.kt): the films and episodes played since the last catch-up, newest first "
     "(isPlayed, sortBy DatePlayed, minDateLastSavedForUser), a title's copies and a series' ids and DisplayOrder by ids; "
     "Series, the carousel's candidates and their streams, the daily index by TMDb id and what of Top 10 "
     "is finished, someone's titles, the rail's grids and what is "
     "4K in them, Buscar's titles, Mi lista's favourites, the episode a series was last watched at, "
     "what was watched lately (Porque viste), the films finished and the next of their sagas (Termina la saga), "
     "the series followed and Próximamente's cards; the AI rows' daily pass (what was played, liked and saved, "
     "the titles never played, a children's library's ids); Buscar con IA's cards by their ids, and whether "
     "they were begun or rated since the daily pass (ai/BuscarAsk.kt); a film's copies in other libraries, "
     "their media sources and marks (jellyfin/Copies.kt: its page, the copy the player plays, the others marked "
     "watched after a play), and which copies of the films in several libraries are watched, for every copy's "
     "watched mark (ui/Seen.kt: ids, isPlayed); the series followed in Mi lista and their TVDb and TMDb ids (the "
     "filler marks); "
     "Tu resumen's daily pass (the films and episodes played since the period began, the play log's titles and "
     "their series by ids: resumen/ResumenKeeper.kt); the daily index's genres, ratings and days (Explorar por "
     "género), Recomendado para ti's titles as they are by ids, the genre tiles' names and backdrops (daily/Discovery.kt); "
     "a library's newest titles and its count (Bibliotecas' tile and row: parentId, enableTotalRecordCount); a library's "
     "or a genre's grid (parentId, genres); the ids of a library switched off (jellyfin/Libraries.kt); "
     "the library's channels (live/LibraryKeeper.kt: the series with their genres, backdrops and ratings, the episodes "
     "and the films the household played, the series' first episodes present and not played, an Anime library's "
     "titles); "
     "tvspike: items"),
    ("get", "/Persons", ["searchTerm", "limit", "userId", "enableImages", "enableImageTypes", "imageTypeLimit"],
     "app: Buscar's people"),
    ("get", "/Items/{itemId}", ["userId"],
     "app: the player (a library channel's programme too), a title's page, a person's, the end panel's rating, a title's "
     "trailers for a card's menu and the carousel (its LocalTrailerCount, RemoteTrailers and ProviderIds), a local "
     "trailer's file; tvspike: items, history"),
    ("get", "/Items/{itemId}/LocalTrailers", ["userId"], "app: a title's local trailer (trailer/TrailerKeeper.kt), first of its trailers"),
    ("get", "/UserViews", ["userId"],
     "app: the libraries of Anime and Documentales, the children's ones the AI rows leave out, Tu resumen's anime, "
     "the library channels' anime; Bibliotecas' tiles and rows, Ajustes > Inicio's Bibliotecas de Jellyfin "
     "(jellyfin/Libraries.kt); tvspike: items"),
    ("get", "/Videos/{itemId}/stream", ["container", "static", "mediaSourceId"],
     "app: the file as it is (a library channel's programme too, never reported)"),
    ("get", "/Videos/{routeItemId}/{routeMediaSourceId}/Subtitles/{routeIndex}/Stream.{routeFormat}", [],
     "app: an external ASS file; the recaps' dialogue (Ponme al día, ¿Qué me he perdido?, where the end panel's "
     "credits start)"),
    ("get", "/Items/{itemId}/Images/{imageType}", ["tag", "fillWidth", "fillHeight", "quality", "blur", "maxWidth",
                                                   "maxHeight"], "app: cards, backdrops, logos, the server's blur"),
    ("get", "/Items/{itemId}/Images/{imageType}/{imageIndex}", ["tag", "fillWidth", "fillHeight", "quality"],
     "app: the player's Capítulos, a chapter's picture (Chapter, by its place in the item's chapters)"),
    ("get", "/System/Info/Public", [],
     "app: the first-run wizard, whether an address is a Jellyfin and where its routes start (setup/SignIn.kt; no token)"),
    ("get", "/QuickConnect/Connect", ["secret"],
     "app: the first-run wizard, whether Quick Connect's code was approved on the phone (every 5 s; no token)"),
]
FIELDS = ["Overview", "MediaSources", "MediaStreams", "Genres", "ChildCount", "People", "DateCreated",
          "DateLastMediaAdded", "ProviderIds", "RecursiveItemCount"]
LEGACY = "/Users/{userId}/"
# What the app reads of an item for its trailers (jellyfin/Server.kt's trailerInfo): BaseItemDto's own properties;
# for Trakt (trakt/TraktJellyfin.kt) a series' DisplayOrder (its numbers stand for Trakt's only in the aired order)
# and a double episode's IndexNumberEnd (both halves go to Trakt's history)
ITEM_PROPERTIES = ["LocalTrailerCount", "RemoteTrailers", "ProviderIds", "DisplayOrder", "IndexNumberEnd"]

# The writes Vesper sends, which jellyfin/Guard.kt's WRITES lets through to the configured server alone: (method, path,
# query parameters sent, body schema, body fields sent, who). The bodies' fields as jellyfin/PlayState.kt fills them
# (the SDK leaves the nulls out; PlayReportsTest checks the names it writes against these lists).
REPORT_FIELDS = ["CanSeek", "ItemId", "MediaSourceId", "AudioStreamIndex", "SubtitleStreamIndex", "IsPaused", "IsMuted",
                 "PositionTicks", "PlayMethod", "PlaySessionId", "RepeatMode", "PlaybackOrder"]
STOP_FIELDS = ["ItemId", "MediaSourceId", "PositionTicks", "PlaySessionId", "Failed"]
WRITES = [
    ("post", "/Sessions/Playing", [], "PlaybackStartInfo", REPORT_FIELDS,
     "app: a play starts (player/PlayReports.kt)"),
    ("post", "/Sessions/Playing/Progress", [], "PlaybackProgressInfo", REPORT_FIELDS,
     "app: every 10 s while it plays, a pause, a resume, a seek, another track"),
    ("post", "/Sessions/Playing/Stopped", [], "PlaybackStopInfo", STOP_FIELDS,
     "app: a play ends (its end, Back, the next episode, the sleep timer, an error, the activity stopping)"),
    ("post", "/UserFavoriteItems/{itemId}", [], None, [],
     "app: Mi lista's heart, Me encanta's favourite, the page's and the end panel's (jellyfin/Marks.kt)"),
    ("delete", "/UserFavoriteItems/{itemId}", [], None, [], "app: out of Mi lista"),
    ("post", "/UserPlayedItems/{itemId}", [], None, [], "app: Marcar como vista"),
    ("post", "/UserPlayedItems/{itemId}", ["datePlayed"], None, [],
     "app: a play Trakt has and Jellyfin lacks, marked at Trakt's date (trakt/TraktKeeper.kt, with the household's "
     "Sincronizar lo visto con Trakt on)"),
    ("delete", "/UserPlayedItems/{itemId}", [], None, [], "app: a watched mark taken back"),
    ("post", "/UserItems/{itemId}/Rating", ["likes"], None, [],
     "app: No me gusta and Me gusta (likes), the page's Valorar and the end panel's"),
    ("delete", "/UserItems/{itemId}/Rating", [], None, [], "app: a rating taken back"),
]
# The first-run wizard's sign-in (setup/SignIn.kt; 9 December 2026), which jellyfin/Guard.kt's SIGN_IN lets through, by
# POST with no query, to the Jellyfin being signed into alone: they sign in and change none of the household's data.
# Approving a code (/QuickConnect/Authorize) is a signed-in user's, on the phone: never Vesper's.
SIGN_IN = [
    ("post", "/QuickConnect/Initiate", [], None, [], "app: Quick Connect's code for the TV (401 where it is off)"),
    ("post", "/Users/AuthenticateWithQuickConnect", [], "QuickConnectDto", ["Secret"],
     "app: the token, once the household approved the code on the phone"),
    ("post", "/Users/AuthenticateByName", [], "AuthenticateUserByName", ["Username", "Pw"],
     "app: the user name and password, where Quick Connect is off (two wrong ones at most)"),
]
# The values the reports' enums take: Vesper plays the file as it is, repeats nothing and plays in order
ENUM_VALUES = {"PlayMethod": "DirectPlay", "RepeatMode": "RepeatNone", "PlaybackOrder": "Default"}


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
    if sys.argv[1:] == ["--segments"]:
        sys.exit(1 if check_segments() else 0)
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
    item = spec.get("components", {}).get("schemas", {}).get("BaseItemDto", {}).get("properties", {})
    absent = [p for p in ITEM_PROPERTIES if p not in item]
    url = spec.get("components", {}).get("schemas", {}).get("MediaUrl", {}).get("properties", {})
    absent += ["MediaUrl." + p for p in ("Url", "Name") if p not in url]
    print("item's trailers ok" if not absent else "item's trailers MISSING: " + ", ".join(absent))
    failures += bool(absent)
    failures += check_writes(spec, WRITES, "writes, in the document only:")
    failures += check_writes(spec, SIGN_IN, "the first-run wizard's sign-in, in the document only:")
    failures += check_tmdb(read_env(sys.argv[1]).get("TMDB_API_KEY", "").strip().strip('"'))
    failures += check_filler()
    failures += check_trakt()
    failures += check_segments()
    sys.exit(1 if failures else 0)


def _refs(node):
    """The names of the schemas a schema refers to ($ref), however deep."""
    if isinstance(node, dict):
        for key, value in node.items():
            if key == "$ref" and isinstance(value, str):
                yield value.rsplit("/", 1)[-1]
            else:
                yield from _refs(value)
    elif isinstance(node, list):
        for value in node:
            yield from _refs(value)


def check_writes(spec, writes, heading):
    """
    The writes against the document alone (none is sent): the route, not legacy nor deprecated, its query parameters,
    its body's schema, each field the app fills and the enums' values it gives.
    """
    print(heading)
    schemas = spec.get("components", {}).get("schemas", {})
    failures = 0
    for method, path, params, body, fields, who in writes:
        if path.startswith(LEGACY):
            print("LEGACY ", method.upper(), path)
            failures += 1
            continue
        operation = spec.get("paths", {}).get(path, {}).get(method)
        if operation is None:
            print("MISSING", method.upper(), path)
            failures += 1
            continue
        notes = ["deprecated"] if operation.get("deprecated") else []
        query = [p for p in operation.get("parameters", []) if p.get("in") == "query"]
        notes += ["no query " + p for p in params if p not in {q.get("name") for q in query}]
        # What the app leaves out (the user, as the token says it) must be optional
        notes += ["needs " + q.get("name") for q in query if q.get("required") and q.get("name") not in params]
        if body:
            content = operation.get("requestBody", {}).get("content", {}).get("application/json", {})
            if body not in set(_refs(content.get("schema", {}))):
                notes.append("its body is no " + body)
            properties = schemas.get(body, {}).get("properties", {})
            notes += ["no field " + f for f in fields if f not in properties]
            notes += ["no {} {}".format(name, value) for name, value in ENUM_VALUES.items()
                      if name in fields and value not in schemas.get(name, {}).get("enum", [])]
        elif operation.get("requestBody"):
            notes.append("it takes a body")
        print("ok     " if not notes else "CHECK  ", method.upper(), path, ("(" + ", ".join(notes) + ")") if notes else "",
              "·", who)
        failures += bool(notes)
    return failures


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
    ("/3/tv/{series_id}/season/{season_number}", ["language"],
     ["episodes.episode_number", "episodes.air_date", "episodes.overview"],
     "app: an episode's plot in Spanish where Jellyfin's reads as English (jellyfin/SpanishPlots.kt)"),
    ("/3/watch/providers/movie", ["language", "watch_region"], ["results.provider_id", "results.logo_path"],
     "app: Mis servicios' logos (services/ProviderLogos.kt)"),
    ("/3/watch/providers/tv", ["language", "watch_region"], ["results.provider_id", "results.logo_path"],
     "app: Mis servicios' logos (services/ProviderLogos.kt)"),
    ("/3/person/{person_id}/combined_credits", ["language"],
     ["cast.id", "cast.media_type", "cast.title", "cast.name", "cast.release_date", "cast.first_air_date", "cast.poster_path",
      "cast.character", "cast.popularity", "cast.genre_ids", "cast.adult", "cast.overview", "cast.episode_count",
      "crew.job", "crew.episode_count"],
     "app: someone's page, their career (services/CareerKeeper.kt)"),
    ("/3/discover/movie", ["language", "with_people", "with_watch_providers", "watch_region", "with_watch_monetization_types",
                           "sort_by", "include_adult", "page"], ["total_pages", "results.id"],
     "app: someone's page, their films on each service"),
    ("/3/discover/movie", ["language", "with_genres", "with_watch_providers", "watch_region", "with_watch_monetization_types",
                           "sort_by", "include_adult", "vote_count.gte", "page"], ["total_pages", "results.id"],
     "app: De tus géneros' films of the household's services, their favourite genres (DailyKeeper, daily/Discovery.kt)"),
    ("/3/discover/tv", ["language", "with_genres", "with_watch_providers", "watch_region", "with_watch_monetization_types",
                        "sort_by", "include_adult", "vote_count.gte", "page"], ["total_pages", "results.id"],
     "app: De tus géneros' series of the household's services"),
    ("/3/discover/movie", ["language", "with_watch_providers", "watch_region", "with_watch_monetization_types", "sort_by",
                           "include_adult", "page"],
     ["total_pages", "results.id", "results.title", "results.release_date", "results.poster_path", "results.genre_ids",
      "results.original_language", "results.vote_average", "results.vote_count", "results.popularity", "results.adult"],
     "app: the grids' free films of the household's services (daily/FreeKeeper.kt, services/FreeTitles.kt)"),
    ("/3/discover/tv", ["language", "with_watch_providers", "watch_region", "with_watch_monetization_types", "sort_by",
                        "include_adult", "page"],
     ["total_pages", "results.id", "results.name", "results.first_air_date", "results.poster_path", "results.genre_ids",
      "results.original_language", "results.vote_average", "results.vote_count", "results.popularity"],
     "app: the grids' free series of the household's services"),
    ("/3/tv/{series_id}/watch/providers", ["language"],
     ["results.ES.flatrate.provider_id", "results.ES.free.provider_id", "results.ES.ads.provider_id",
      "results.ES.rent.provider_id", "results.ES.buy.provider_id"],
     "app: someone's page, where their series are"),
    ("/3/movie/{movie_id}/watch/providers", ["language"],
     ["results.ES.flatrate.provider_id", "results.ES.free.provider_id", "results.ES.ads.provider_id",
      "results.ES.rent.provider_id", "results.ES.buy.provider_id"],
     "app: a title of someone's career, where it is; the grids' free titles discover cannot tell (FreeKeeper's looks)"),
    ("/3/movie/{movie_id}", ["language", "append_to_response"],
     ["genres.name", "runtime", "overview", "backdrop_path", "vote_average", "vote_count", "title", "release_date",
      "poster_path", "adult"],
     "app: a title of someone's career (videos appended); Mi lista's daily look and Inicio's rows' titles of the "
     "household's services (watch/providers appended, daily/Outside.kt)"),
    ("/3/tv/{series_id}", ["language", "append_to_response"],
     ["genres.name", "episode_run_time", "overview", "backdrop_path", "vote_average", "vote_count", "name", "first_air_date",
      "poster_path", "adult", "number_of_seasons"],
     "app: a series of someone's career (videos appended); Mi lista's daily look and Inicio's rows' titles of the "
     "household's services (watch/providers appended)"),
    ("/3/tv/{series_id}", ["language"],
     ["status", "next_episode_to_air.air_date", "next_episode_to_air.season_number", "next_episode_to_air.episode_number",
      "last_episode_to_air.season_number", "seasons.season_number", "seasons.air_date"],
     "app: Próximamente, a followed series' next episode or season (DailyKeeper)"),
    ("/3/movie/{movie_id}/release_dates", [],
     ["results.iso_3166_1", "results.release_dates.release_date", "results.release_dates.type", "results.release_dates.note"],
     "app: Próximamente, a film of Mi lista coming to a service of theirs in Spain (DailyKeeper)"),
    ("/3/search/multi", ["language", "query", "include_adult", "page"],
     ["results.id", "results.media_type", "results.adult", "results.title", "results.name", "results.release_date",
      "results.first_air_date", "results.poster_path", "results.popularity", "results.vote_count",
      "results.original_title", "results.original_name"],
     "app: Buscar's titles of the household's services (services/OutsideSearch.kt), and whether the words "
     "typed are a title TMDb knows well, its votes and original name, before Buscar con IA asks (ai/Ask.kt)"),
    ("/3/movie/{movie_id}/recommendations", ["language", "page"],
     ["results.id", "results.title", "results.release_date", "results.poster_path", "results.adult", "results.popularity"],
     "app: Porque viste's titles of the household's services (DailyKeeper, daily/Outside.kt); Recomendado para ti, "
     "a seed's recommendations (daily/Discovery.kt)"),
    ("/3/tv/{series_id}/recommendations", ["language", "page"],
     ["results.id", "results.name", "results.first_air_date", "results.poster_path", "results.adult", "results.popularity"],
     "app: Porque viste's titles of the household's services, for a series"),
    ("/3/movie/{movie_id}/videos", ["language", "include_video_language"],
     ["results.key", "results.site", "results.type", "results.iso_639_1", "results.iso_3166_1", "results.official",
      "results.size", "results.published_at", "results.name"],
     "app: a film's trailers in Vesper (trailer/Trailers.kt, Spanish first), and appended to a person's sheet's details"),
    ("/3/tv/{series_id}/videos", ["language", "include_video_language"],
     ["results.key", "results.site", "results.type", "results.iso_639_1", "results.iso_3166_1", "results.official",
      "results.size", "results.published_at", "results.name"],
     "app: a series' trailers in Vesper, and appended to a person's sheet's details"),
]
TMDB_UNDOCUMENTED = {("/3/trending/all/{time_window}", "page")}
# What TMDb's document leaves out of these routes, its answers holding it: a series' credit (combined_credits
# describes a film's), the kinds of offer of either, the videos' languages; check_tmdb confirms each live
TMDB_LIVE = {
    ("/3/person/{person_id}/combined_credits", "cast.name"), ("/3/person/{person_id}/combined_credits", "cast.first_air_date"),
    ("/3/person/{person_id}/combined_credits", "cast.episode_count"), ("/3/person/{person_id}/combined_credits", "crew.episode_count"),
    ("/3/tv/{series_id}/watch/providers", "language"), ("/3/movie/{movie_id}/watch/providers", "language"),
    ("/3/tv/{series_id}/watch/providers", "results.ES.free.provider_id"), ("/3/tv/{series_id}/watch/providers", "results.ES.ads.provider_id"),
    ("/3/tv/{series_id}/watch/providers", "results.ES.rent.provider_id"), ("/3/tv/{series_id}/watch/providers", "results.ES.buy.provider_id"),
    ("/3/movie/{movie_id}/watch/providers", "results.ES.free.provider_id"),
    ("/3/movie/{movie_id}/videos", "include_video_language"),
    # next_episode_to_air is declared without its fields (TMDb's example has none): a series on the air holds them
    ("/3/tv/{series_id}", "next_episode_to_air.air_date"), ("/3/tv/{series_id}", "next_episode_to_air.season_number"),
    ("/3/tv/{series_id}", "next_episode_to_air.episode_number"),
    # search/multi is described with a film's fields: its series hold their first_air_date
    ("/3/search/multi", "results.first_air_date"),
    # a film's recommendations are declared with no answer at all: TMDb's own example film holds them
    ("/3/movie/{movie_id}/recommendations", "results.id"), ("/3/movie/{movie_id}/recommendations", "results.title"),
    ("/3/movie/{movie_id}/recommendations", "results.release_date"), ("/3/movie/{movie_id}/recommendations", "results.poster_path"),
    ("/3/movie/{movie_id}/recommendations", "results.adult"), ("/3/movie/{movie_id}/recommendations", "results.popularity"),
}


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
        notes = ["no " + p for p in params if p not in declared and (path, p) not in TMDB_UNDOCUMENTED | TMDB_LIVE]
        try:
            schema = operation["responses"]["200"]["content"]["application/json"]["schema"]
        except KeyError:
            schema = {}
        notes += ["no field " + f for f in read if not _schema_has(schema, f) and (path, f) not in TMDB_LIVE]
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
    return failures + (0 if differ else 1) + check_tmdb_career(key, token)


def check_tmdb_career(key, token):
    """
    What the document leaves out (TMDB_LIVE), live, on public titles and a public person, nothing of the
    household's: counts and field names only.
    """
    def get(route, **query):
        query = urllib.parse.urlencode({"language": "es-ES", **query, **({} if token else {"api_key": key})})
        headers = {"User-Agent": "vesper-spike-check", **({"Authorization": "Bearer " + key} if token else {})}
        with urllib.request.urlopen(urllib.request.Request("https://api.themoviedb.org/3/" + route + "?" + query,
                                                           headers=headers), timeout=30) as response:
            return json.loads(response.read())
    failures = 0
    try:
        # TMDb's own examples: person 287, film 550, series 1399
        credits = get("person/287/combined_credits")
        series = [c for c in credits.get("cast", []) if c.get("media_type") == "tv"]
        named = sum(1 for c in series if c.get("name") and "first_air_date" in c and "episode_count" in c)
        crew = sum(1 for c in credits.get("crew", []) if c.get("media_type") == "tv" and "episode_count" in c)
        ok = bool(series) and named == len(series)
        print("ok     " if ok else "CHECK  ", "TMDb combined_credits: {} series credits, {} with name, first_air_date and "
              "episode_count; {} crew credits of series with episode_count".format(len(series), named, crew))
        failures += not ok
        found = get("discover/movie", with_people=287, with_watch_providers="8|1796|175", watch_region="ES",
                    with_watch_monetization_types="flatrate|free|ads", sort_by="popularity.desc", include_adult="false")
        print("ok      TMDb discover/movie with a person on one service: {} films, {} pages".format(
            found.get("total_results"), found.get("total_pages")))
        for route in ("movie/550/watch/providers", "tv/1399/watch/providers"):
            spain = get(route).get("results", {}).get("ES", {})
            kinds = sorted(k for k in spain if isinstance(spain[k], list))
            print("ok      TMDb {}: Spain's offers by kind {}".format(route.replace("550", "{id}").replace("1399", "{id}"),
                                                                         ", ".join(kinds) or "none"))
        for route in ("movie/550", "tv/1399"):
            appended = get(route, append_to_response="watch/providers").get("watch/providers", {}).get("results", {})
            ok = "ES" in appended
            print("ok     " if ok else "CHECK  ", "TMDb {} with watch/providers appended: {} countries, Spain {}".format(
                route.split("/")[0] + "/{id}", len(appended), "in it" if ok else "missing"))
            failures += not ok
            details = get(route, append_to_response="videos", include_video_language="es,en")
            videos = details.get("videos", {}).get("results", [])
            languages = sorted({v.get("iso_639_1") for v in videos})
            ok = "genres" in details and set(languages) <= {"es", "en"}
            print("ok     " if ok else "CHECK  ", "TMDb {} with videos appended: {} videos, languages {}".format(
                route.split("/")[0] + "/{id}", len(videos), ", ".join(languages) or "none"))
            failures += not ok
        # Buscar: a public word's films and series, the series with their name and first_air_date; Buscar con IA:
        # the votes and original name of each, which tell a title TMDb knows well from a request's words
        found = get("search/multi", query="dune", include_adult="false", page=1).get("results", [])
        shows = [r for r in found if r.get("media_type") == "tv"]
        films = [r for r in found if r.get("media_type") == "movie"]
        dated = sum(1 for r in shows if r.get("name") and "first_air_date" in r)
        ok = bool(films) and bool(shows) and dated == len(shows) and all(r.get("title") and "release_date" in r for r in films)
        print("ok     " if ok else "CHECK  ", "TMDb search/multi of a public word: {} films with title and release_date, "
              "{} series ({} with name and first_air_date)".format(len(films), len(shows), dated))
        failures += not ok
        voted = sum(1 for r in films if isinstance(r.get("vote_count"), int) and r.get("original_title"))
        voted += sum(1 for r in shows if isinstance(r.get("vote_count"), int) and r.get("original_name"))
        ok = bool(found) and voted == len(films) + len(shows)
        print("ok     " if ok else "CHECK  ", "TMDb search/multi of a public word: {} of its {} films and series with "
              "vote_count and their original name".format(voted, len(films) + len(shows)))
        failures += not ok
        # Porque viste: TMDb's example film's recommendations hold what a card reads of them
        found = get("movie/550/recommendations", page=1).get("results", [])
        fields = ("id", "title", "release_date", "poster_path", "adult", "popularity")
        whole = sum(1 for r in found if all(k in r for k in fields))
        ok = bool(found) and whole == len(found)
        print("ok     " if ok else "CHECK  ", "TMDb movie/{{id}}/recommendations: {} films, {} with {}".format(
            len(found), whole, ", ".join(fields)))
        failures += not ok
        # Próximamente: a series TMDb lists as on the air this week (public) holds its next episode's fields
        tried = 0
        holding = None
        for show in get("tv/on_the_air").get("results", [])[:5]:
            tried += 1
            upcoming = get("tv/{}".format(show.get("id"))).get("next_episode_to_air") or {}
            if upcoming:
                holding = all(k in upcoming for k in ("air_date", "season_number", "episode_number"))
                break
        ok = holding is True
        print("ok     " if ok else "CHECK  ", "TMDb tv/{{id}} of a series on the air: next_episode_to_air {} ({} tried)".format(
            "with air_date, season_number and episode_number" if ok else "missing or incomplete", tried))
        failures += not ok
    except Exception as error:  # never the address: it holds the key
        print("TMDb live call failed:", type(error).__name__)
        return failures + 1
    return failures



# The filler marks (anime/Filler.kt): Jikan, MyAnimeList's unofficial read-only API, whose document lives in its
# repository (limits 3 a second and 60 a minute, a 24 h cache: in its description); and Fribb's anime list
JIKAN_DOCUMENT = "https://raw.githubusercontent.com/jikan-me/jikan-rest/master/storage/api-docs/api-docs.json"
JIKAN_SERVER = "https://api.jikan.moe/v4"
JIKAN_ROUTE = ("/anime/{id}/episodes", ["page"],
               ["data.mal_id", "data.aired", "data.filler", "data.recap", "pagination.has_next_page"])
JIKAN_LIVE = "https://api.jikan.moe/v4/anime/1/episodes?page=1"
FRIBB = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-mini.json"
FRIBB_FIELDS = ["type", "mal_id", "tvdb_id", "themoviedb_id", "season", "episode_offset"]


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
    """Whether a schema declares a dotted field, through $ref, oneOf, anyOf, allOf and lists."""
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


def check_filler():
    """Jikan's route against its document, one live page of a public entry, and Fribb's fields: counts only."""
    failures = 0
    request = urllib.request.Request(JIKAN_DOCUMENT, headers={"User-Agent": "vesper-spike-check"})
    with urllib.request.urlopen(request, timeout=60) as response:
        spec = json.loads(response.read())
    servers = [str(server.get("url", "")).rstrip("/") for server in spec.get("servers", [])]
    path, params, read = JIKAN_ROUTE
    operation = spec.get("paths", {}).get(path, {}).get("get")
    if operation is None:
        print("MISSING Jikan GET", path)
        return 1
    declared = {_resolve(p, spec).get("name") for p in operation.get("parameters", [])
                if _resolve(p, spec).get("in") == "query"}
    notes = ["no " + p for p in params if p not in declared]
    try:
        schema = operation["responses"]["200"]["content"]["application/json"]["schema"]
    except KeyError:
        schema = {}
    notes += ["no field " + f for f in read if not _field_in(schema, f.split("."), spec)]
    if JIKAN_SERVER not in servers:
        notes.append("the document names another address")
    print("ok     " if not notes else "CHECK  ", "Jikan", spec.get("info", {}).get("version", "?"), "GET", path,
          ("(" + ", ".join(notes) + ")") if notes else "", "· app: the filler marks (anime/Filler.kt)")
    failures += bool(notes)
    try:
        live = urllib.request.Request(JIKAN_LIVE, headers={"User-Agent": "vesper-spike-check", "Accept": "application/json"})
        with urllib.request.urlopen(live, timeout=30) as response:
            page = json.loads(response.read())
        data = page.get("data") or []
        fields = all(all(name in episode for name in ("mal_id", "aired", "filler", "recap")) for episode in data)
        print("ok     " if data and fields else "CHECK  ", "Jikan live: a page of {} episodes{}".format(
            len(data), "" if fields else ", fields missing"))
        failures += not (data and fields)
    except Exception as error:  # an outage is not a change: the daily work tries again within the hour
        print("WARN    Jikan does not answer now:", type(error).__name__)
    request = urllib.request.Request(FRIBB, headers={"User-Agent": "vesper-spike-check"})
    with urllib.request.urlopen(request, timeout=120) as response:
        entries = json.loads(response.read())
    series = [e for e in entries if isinstance(e, dict) and e.get("type") in ("TV", "ONA", "OVA")]
    kept = [e for e in series if e.get("mal_id") and (e.get("tvdb_id") or (
        e["themoviedb_id"].get("tv") if isinstance(e.get("themoviedb_id"), dict) else None))]
    seen = {name for e in entries[:2000] if isinstance(e, dict) for name in e}
    missing = [name for name in FRIBB_FIELDS if name not in seen]
    print("ok     " if kept and not missing else "CHECK  ", "Fribb's anime list: {} entries, {} series rows kept{}".format(
        len(entries), len(kept), (", no " + ", ".join(missing)) if missing else ""))
    failures += not kept or bool(missing)
    return failures


# The skips' segment databases (app: player/SegmentSources.kt, jellyfin/Guard.kt's SEGMENT_READS), each against the API
# document it publishes: (name, document, format, the base Vesper calls, path in the document, query names sent, answer
# fields read (dotted: inside a list or object), a live GET with the document's own public example).
SEGMENT_APIS = [
    ("TheIntroDB", "https://theintrodb.org/openapi.yaml", "yaml", "https://api.theintrodb.org/v4", "/media",
     ["tvdb_id", "tmdb_id", "imdb_id", "season", "episode", "tvdb_episode_id", "duration_ms", "details"],
     ["group_duration_ms", "intro.start_ms", "intro.end_ms", "intro.submission_count", "recap.start_ms", "recap.end_ms",
      "recap.submission_count", "credits.start_ms", "credits.end_ms", "credits.submission_count", "preview.start_ms",
      "preview.end_ms", "preview.submission_count"],
     "https://api.theintrodb.org/v4/media?tvdb_id=71663&season=1&episode=1"),
    ("IntroDB", "https://api.introdb.app/openapi.json", "json", "https://api.introdb.app", "/segments",
     ["imdb_id", "season", "episode", "is_movie"],
     ["intro.start_ms", "intro.end_ms", "recap.start_ms", "recap.end_ms", "outro.start_ms", "outro.end_ms",
      "post_credits.start_ms", "post_credits.end_ms"],
     "https://api.introdb.app/segments?imdb_id=tt0903747&season=1&episode=1"),
    ("AniSkip", "https://api.aniskip.com/openapi.json", "json", "https://api.aniskip.com",
     "/v2/skip-times/{animeId}/{episodeNumber}", ["types", "episodeLength"],
     ["found", "results.interval.startTime", "results.interval.endTime", "results.skipType", "results.episodeLength"],
     "https://api.aniskip.com/v2/skip-times/21/1?types=op&types=ed&episodeLength=0"),
]


def check_segments():
    """Each segment database's route against its API document, and one live GET of the document's own example."""
    failures = 0
    for name, url, kind, base, path, params, read, probe in SEGMENT_APIS:
        request = urllib.request.Request(url, headers={"User-Agent": "vesper-spike-check"})
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                text = response.read().decode("utf-8")
            if kind == "yaml":
                import yaml  # PyYAML, for TheIntroDB's document alone; the app never needs it
                spec = yaml.safe_load(text)
            else:
                spec = json.loads(text)
        except ImportError:
            print("skipped", name, "(its API document is YAML: pip install pyyaml)")
            continue
        except Exception as error:
            print("CHECK  ", name, "API document not read:", type(error).__name__)
            failures += 1
            continue
        servers = [urllib.parse.urljoin(url, str(server.get("url", ""))).rstrip("/") for server in spec.get("servers") or []]
        operation = (spec.get("paths", {}).get(path) or {}).get("get")
        if operation is None:
            print("MISSING", name, "GET", path)
            failures += 1
            continue
        declared = {_resolve(p, spec).get("name") for p in operation.get("parameters", [])
                    if _resolve(p, spec).get("in") == "query"}
        notes = ["no " + p for p in params if p not in declared]
        responses = operation.get("responses") or {}
        try:
            schema = (responses.get("200") or responses.get(200))["content"]["application/json"]["schema"]
        except (KeyError, TypeError):
            schema = {}
        notes += ["no field " + f for f in read if not _field_in(schema, f.split("."), spec)]
        if base not in servers:
            notes.append("the document names another address")
        if operation.get("deprecated"):
            notes.append("deprecated")
        print("ok     " if not notes else "CHECK  ", name, spec.get("info", {}).get("version", "?"), "GET", path,
              ("(" + ", ".join(notes) + ")") if notes else "", "· app: the skips (player/SegmentSources.kt)")
        failures += bool(notes)
        live = urllib.request.Request(probe, headers={"User-Agent": "vesper-spike-check", "Accept": "application/json"})
        try:
            with urllib.request.urlopen(live, timeout=20) as response:
                code = response.status
        except urllib.error.HTTPError as error:
            code = error.code
        except Exception as error:  # an outage is not a change: playback never waits for them
            print("WARN    {} does not answer now: {}".format(name, type(error).__name__))
            continue
        # 200, or 404 where nothing was submitted for the example: it answers
        print("ok     " if code in (200, 404) else "WARN   ", "{} live: HTTP {}".format(name, code))

    return failures


# Trakt (app: trakt/TraktApi.kt; Kodyfin's tools/check_server.py TRAKT_ENDPOINTS): (purpose, method, path in
# Trakt's API document, host, request body fields sent, answer fields read; dotted: inside a list or object).
# Every OAuth route takes the Client ID alone: the household's app has no secret.
TRAKT_OPENAPI = "https://developer.trakt.tv/openapi.json"
TRAKT_ROUTES = [
    ("Conectar Trakt: a code for Trakt's activation page", "post", "/oauth/device/code", "auth.trakt.tv",
     ["client_id"], ["device_code", "user_code", "verification_url", "expires_in", "interval"]),
    ("Conectar Trakt: polled until approved", "post", "/oauth/device/token", "auth.trakt.tv",
     ["code", "client_id"], ["access_token", "refresh_token", "expires_in", "created_at", "scope"]),
    ("The token renewed two days before it ends (single-use refresh token)", "post", "/oauth/token", "auth.trakt.tv",
     ["client_id", "refresh_token", "redirect_uri", "grant_type"],
     ["access_token", "refresh_token", "expires_in", "created_at"]),
    ("Desconectar", "post", "/oauth/revoke", "auth.trakt.tv", ["token", "client_id"], []),
    ("The account's name (Ajustes)", "get", "/users/settings", "api.trakt.tv", [],
     ["user.username", "user.name", "user.ids.slug"]),
    ("What changed on Trakt (the look every few hours)", "get", "/sync/last_activities", "api.trakt.tv", [],
     ["movies.watched_at", "movies.rated_at", "episodes.watched_at", "shows.rated_at"]),
    ("Scrobble: start", "post", "/scrobble/start", "api.trakt.tv",
     ["progress", "movie.ids", "movie.title", "movie.year", "episode.ids"], ["action"]),
    ("Scrobble: pause", "post", "/scrobble/pause", "api.trakt.tv", ["progress", "movie.ids", "episode.ids"], ["action"]),
    ("Scrobble: stop (a play past 80 %)", "post", "/scrobble/stop", "api.trakt.tv", ["progress", "movie.ids", "episode.ids"],
     ["action", "progress"]),
    # Ya la he visto on a title of the household's services (TraktRefs.seenBody): a film, or a whole series by its
    # show with watched_at and no seasons, every episode
    ("Jellyfin to Trakt: plays with when they were watched; Ya la he visto", "post", "/sync/history", "api.trakt.tv",
     ["movies.ids", "movies.watched_at", "episodes.ids", "episodes.watched_at", "shows.ids", "shows.watched_at",
      "shows.seasons.number", "shows.seasons.episodes.number", "shows.seasons.episodes.watched_at"],
     ["added.movies", "added.episodes", "not_found"]),
    # Films and shows (the shows no longer carry their seasons), and episodes by their own ids, in pages: what
    # Trakt already has (Jellyfin to Trakt), what is new on it (Trakt to Jellyfin), the rows' titles to leave out
    ("What Trakt has watched", "get", "/sync/watched/{type}", "api.trakt.tv", [], ["plays", "last_watched_at"]),
    # Trakt to Jellyfin: the first look reads it all (each play with its episode's and its show's ids); later
    # ones one episode's latest play, for its show
    ("Trakt to Jellyfin: the history of plays", "get", "/sync/history/{type}/{id}", "api.trakt.tv", [],
     ["watched_at", "action", "type"]),
    ("Ratings: Valorar's and the end panel's three thumbs", "post", "/sync/ratings", "api.trakt.tv",
     ["movies.ids", "movies.rating", "movies.rated_at", "shows.ids", "shows.rating", "shows.rated_at"],
     ["added.movies", "added.shows", "not_found"]),
    ("Ratings: taken back, only one Vesper gave", "post", "/sync/ratings/remove", "api.trakt.tv",
     ["movies.ids", "shows.ids"], ["deleted.movies", "deleted.shows"]),
    # Called without the rating: optional in Trakt's routes, every rating then
    ("Ratings as Trakt holds them (what may be taken back)", "get", "/sync/ratings/{type}/{rating}", "api.trakt.tv", [],
     ["rating", "rated_at"]),
    # Read only, once a day from yesterday (its days are UTC's), target "my" (what the account watched, collected or
    # watchlisted: Vesper keeps the watched); the moment gives the day in the TV's own time
    ("Próximamente: the account's shows airing in the next month", "get", "/calendars/{target}/shows/{start_date}/{days}",
     "api.trakt.tv", [], ["first_aired", "episode.season", "episode.number", "show.ids.tmdb"]),
]
# What the current document leaves out of its schemas, though Trakt takes or gives it: an episode without ids of its
# own scrobbled by its show's ids, season and number; the watched episodes' and the history's movie, episode and
# show objects (their schemas allow more properties)
TRAKT_UNDOCUMENTED = {("/scrobble/start", "show"), ("/scrobble/pause", "show"), ("/scrobble/stop", "show"),
                      ("/sync/watched/{type}", "episode"), ("/sync/history/{type}/{id}", "episode"),
                      ("/sync/history/{type}/{id}", "show")}
# Query parameters sent (the document's own names); the watched episodes come in pages though the document gives
# /sync/watched/{type} none
TRAKT_QUERY = {"/sync/watched/{type}": ["page", "limit"], "/sync/history/{type}/{id}": ["page", "limit"],
               "/sync/ratings/{type}/{rating}": ["page", "limit"]}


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
    """Whether a schema declares a dotted field (parts), through $ref, oneOf, anyOf, allOf and lists."""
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


def check_trakt():
    """Trakt's routes, their host, and the fields sent and read, against its API document: nothing sent to Trakt."""
    request = urllib.request.Request(TRAKT_OPENAPI, headers={"User-Agent": "vesper-spike-check"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            spec = json.loads(response.read())
    except Exception as error:
        print("Trakt's API document not read:", type(error).__name__)
        return 1
    paths = spec.get("paths", {})
    print("Trakt API document", spec.get("info", {}).get("version", "?"), "·", len(paths), "paths")
    failures = 0
    for purpose, method, path, host, sent, read in TRAKT_ROUTES:
        operation = (paths.get(path) or {}).get(method)
        if not operation:
            print("MISSING", method.upper(), path, "·", purpose)
            failures += 1
            continue
        servers = operation.get("servers") or spec.get("servers") or []
        hosts = {server.get("url", "").split("://", 1)[-1].rstrip("/") for server in servers}
        notes = [] if host in hosts else ["not on " + host]
        try:
            body = operation["requestBody"]["content"]["application/json"]["schema"]
        except KeyError:
            body = {}
        notes += ["no " + field + " to send" for field in sent
                  if not _field_in(body, field.split("."), spec) and (path, field.split(".")[0]) not in TRAKT_UNDOCUMENTED]
        responses = operation.get("responses") or {}
        answer = next((responses[code] for code in ("200", "201") if code in responses), {})
        schema = ((answer.get("content") or {}).get("application/json") or {}).get("schema") or {}
        notes += ["no field " + field for field in read if not _field_in(schema, field.split("."), spec)]
        declared = {p.get("name") for p in operation.get("parameters", []) if p.get("in") == "query"}
        notes += ["no {} query".format(name) for name in TRAKT_QUERY.get(path, [])
                  if name not in declared and path != "/sync/watched/{type}"]
        if operation.get("deprecated"):
            notes.append("deprecated")
        print("ok     " if not notes else "CHECK  ", method.upper(), path, ("(" + ", ".join(notes) + ")") if notes else "",
              "·", purpose)
        failures += bool(notes)
    return failures

if __name__ == "__main__":
    main()
