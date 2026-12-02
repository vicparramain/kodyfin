"""Check the Jellyfin server and TMDb against what kodyfin relies on.

Usage: python tools/check_server.py [--openapi local_copy.json] [--tmdb-openapi local_copy.json]
                                    [--trakt-openapi local_copy.json] [--trakt-live] [--games]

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
   id AniSkip asks by: the fields kodyfin.segmentsources.anime_rows reads. Jikan
   too, MyAnimeList's unofficial API, for the filler and recap episodes
   (kodyfin.filler): its route, its fields and the address its document names.
6. Trakt (TRAKT_ENDPOINTS): every route kodyfin.trakt uses, its host (the OAuth ones on
   auth.trakt.tv), the request fields it sends and the answer's fields it reads, against Trakt's
   API document. With --trakt-live and TRAKT_CLIENT_ID in .env, one device code is asked for (it
   expires unused): Trakt takes the app with its Client ID alone.
7. The weather beside the clock (kodyfin.weather): Open-Meteo's forecast and geocoding against their
   API documents (YAML, in their repositories: needs PyYAML, else skipped), their hosts, the query
   parameters and variables kodyfin asks for and the answer's fields it reads, then one live call
   each for a public place (Madrid); and GeoJS, which publishes no document, by one live call whose
   fields are checked and never printed: its answer is this computer's place.
8. Juegos' names (kodyfin.gamedats): every dat of libretro-database a listed system's games are looked
   up in, on GitHub's raw files, answers; one is read whole as the TV reads it (gzip, its CRCs and names
   parsed) and asked again with its ETag, which must answer 304. --games runs this part alone (no
   Jellyfin server, nor .env, needed).

Read-only: it only sends GET requests, but for --trakt-live's device code, which changes nothing.
Secrets are never printed, nor request URLs, nor the place GeoJS gives.
"""

import argparse
import json
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

from devenv import REPO, Jellyfin, read_env

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import gamedats, tmdb, weather  # noqa: E402

# (purpose, method, path, query parameters we send)
ENDPOINTS = [
    ("Server version", "get", "/System/Info/Public", []),
    ("User id from token", "get", "/Users/Me", []),
    ("Libraries (Bibliotecas and the library rows)", "get", "/UserViews", ["userId"]),
    # The daily rows ask for it too, with ids and user data only (enableImages=false)
    ("Seguir viendo: in progress", "get", "/UserItems/Resume",
     ["userId", "limit", "mediaTypes", "fields", "enableImageTypes", "imageTypeLimit", "enableUserData",
      "enableImages", "enableTotalRecordCount"]),
    # Seguir viendo lets a series go a year after its last episode watched (nextUpDateCutoff)
    ("Seguir viendo: next up", "get", "/Shows/NextUp",
     ["userId", "limit", "fields", "seriesId", "enableResumable", "enableRewatching", "nextUpDateCutoff",
      "enableUserData", "imageTypeLimit"]),
    ("Novedades: latest per library", "get", "/Items/Latest",
     ["userId", "parentId", "limit", "includeItemTypes", "groupItems", "fields", "enableImageTypes"]),
    # The server index pages each library (DateCreated,SortName ascending), asks again with
    # is4K for the 4K flag, with minDateLastSaved for the daily update, and counts with limit=0.
    # The daily rows list what the user played (isPlayed, sortBy DatePlayed, the last year's
    # episodes by minDateLastSavedForUser) and fetch their cards by ids, as the grids do. Seguir
    # viendo asks for the episodes watched last the same way, which date its next episodes. The grids
    # (kodyfin.grid) take their titles from the index and ask for the ids the user has watched
    # (isPlayed, for Sin ver); without an index they page a library with sortBy and filter it on
    # the server: isPlayed, is4K and genres.
    # Bibliotecas asks each library for its newest few with their backdrops and its total.
    # A Reparto row asks for its people by ids with ProviderIds (their TMDb ids); a person page
    # without a whole server index finds the person's titles with personIds.
    # Mi lista lists the favourite films and series of every library with isFavorite; the daily
    # rows read them too, and what the user liked (filters=Likes) for the taste profile.
    # Dime qué te apetece (kodyfin.ai) asks for the runtimes of a short request's likeliest titles
    # by ids, with no fields, images or user data. The AI's cards (Client.facts) ask by ids for the
    # overview, production countries, original title, seasons and episodes (RecursiveItemCount comes
    # only with enableUserData) and, for the daily pass, People.
    ("Grids, search, index, daily rows, library rows, Mi lista", "get", "/Items",
     ["userId", "parentId", "recursive", "includeItemTypes", "startIndex", "limit", "sortBy", "sortOrder",
      "fields", "searchTerm", "nameStartsWith", "isPlayed", "is4K", "genres", "genreIds", "personIds",
      "minDateLastSaved", "minDateLastSavedForUser", "hasTmdbId", "filters", "ids", "isFavorite",
      "enableTotalRecordCount", "enableUserData", "enableImages", "enableImageTypes", "imageTypeLimit"]),
    ("Item detail", "get", "/Items/{itemId}", ["userId"]),
    ("Porque viste: similar", "get", "/Items/{itemId}/Similar", ["userId", "limit", "fields"]),
    ("Seasons", "get", "/Shows/{seriesId}/Seasons", ["userId", "fields", "enableUserData"]),
    # The player's Siguiente episodio: from the episode on (startItemId), seasons included, with the
    # ids and chapters the skips need and the episode's own image for the next-episode card. Trakt to
    # Jellyfin reads a series' every episode the server has (isMissing false) with their own ids, and
    # Ponme al día with their summaries (Overview). The player's Episodios panel reads a season
    # (seasonId) with its images and the user's data only; Plan de maratón the episodes from where the
    # household began it (startItemId, isMissing false) with the user's data only
    ("Episodes, up next, Trakt to Jellyfin, Ponme al día", "get", "/Shows/{seriesId}/Episodes",
     ["userId", "seasonId", "fields", "startItemId", "limit", "enableUserData", "enableImageTypes",
      "imageTypeLimit", "isMissing", "enableImages"]),
    ("Genre tiles", "get", "/Genres", ["userId", "parentId", "includeItemTypes"]),
    ("People on the server", "get", "/Persons", ["searchTerm", "userId", "limit"]),
    # Buscar's Personas: each person TMDb finds is kept only when the server knows them by name
    ("Person by name (Personas, person page)", "get", "/Persons/{name}", ["userId"]),
    ("Segment marks and skips", "get", "/MediaSegments/{itemId}", ["includeSegmentTypes"]),
    # A subtitle track's text (kodyfin.subtitletext: the AI translation, the recaps): .srt converted
    # by the server, .ass as it is. The first request for an embedded track makes the server extract
    # the file's text tracks (a read: 16 s for an episode, two minutes for a film)
    ("Subtitle text (AI translation, recaps)", "get",
     "/Videos/{routeItemId}/{routeMediaSourceId}/Subtitles/{routeIndex}/Stream.{routeFormat}", []),
    # Each picture no larger than it is drawn (spec: Performance): fill* to cover a box, max* to fit
    # in one; blur for a poster standing in for a backdrop
    ("Images resized by the server", "get", "/Items/{itemId}/Images/{imageType}",
     ["fillWidth", "fillHeight", "maxWidth", "maxHeight", "quality", "tag", "format", "blur"]),
    ("Backdrops by their index, resized", "get", "/Items/{itemId}/Images/{imageType}/{imageIndex}",
     ["fillWidth", "fillHeight", "maxWidth", "maxHeight", "quality", "tag"]),
    ("Versions (Elegir version)", "post", "/Items/{itemId}/PlaybackInfo", ["userId", "maxStreamingBitrate"]),
    # Trakt to Jellyfin marks what was watched elsewhere with Trakt's date, as copies are marked
    ("Marcar como vista; Trakt to Jellyfin", "post", "/UserPlayedItems/{itemId}", ["userId", "datePlayed"]),
    ("Marcar como no vista", "delete", "/UserPlayedItems/{itemId}", ["userId"]),
    # The rating, as Netflix's (kodyfin.ratings: the end of a film and of a series, Valorar on the
    # item pages): No me gusta / Me gusta set the likes, Me encanta a like and a favourite too
    ("Me gusta / No me gusta", "post", "/UserItems/{itemId}/Rating", ["userId", "likes"]),
    ("Rating taken back", "delete", "/UserItems/{itemId}/Rating", ["userId"]),
    # Mi lista is the favourites: its heart and the item menu add and remove, as Me encanta does
    ("Mi lista, Me encanta: a favourite", "post", "/UserFavoriteItems/{itemId}", ["userId"]),
    ("Quitar de Mi lista", "delete", "/UserFavoriteItems/{itemId}", ["userId"]),
    ("Movie recommendations", "get", "/Movies/Recommendations",
     ["userId", "parentId", "categoryLimit", "itemLimit", "fields"]),
    ("Quick Connect: enabled?", "get", "/QuickConnect/Enabled", []),
    ("Quick Connect: start", "post", "/QuickConnect/Initiate", []),
    ("Quick Connect: poll", "get", "/QuickConnect/Connect", ["secret"]),
    ("Quick Connect: log in", "post", "/Users/AuthenticateWithQuickConnect", []),
    # The setup wizard signs JellyCon in with the user's one approval: JellyCon's own request,
    # approved with kodyfin's token as a Jellyfin app approves a code
    ("Quick Connect: approve JellyCon's request (setup wizard)", "post", "/QuickConnect/Authorize", ["code"]),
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
                   "RemoteTrailers", "MediaSourceCount",
                   # The AI's cards (kodyfin.reasons): countries, the original title, a series' episodes
                   "ProductionLocations", "OriginalTitle", "RecursiveItemCount"],
    "BaseItemKind": ["Movie", "Series", "Season", "Episode", "BoxSet", "Person"],
    "ImageType": ["Primary", "Backdrop", "Logo", "Thumb"],
    # Likes: the daily rows read what the user liked (kodyfin.ratings). Not Dislikes: on 12.4.0 it
    # returns every item not liked, unrated ones too, so kodyfin keeps its own record of dislikes
    "ItemFilter": ["IsPlayed", "IsUnplayed", "IsResumable", "Likes"],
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
                    "DisplayOrder",
                    # Trakt: a double episode (S01E01-E02) goes to its history as both
                    "IndexNumberEnd",
                    # The AI's cards (kodyfin.reasons): countries, the original title, a series' episodes
                    "ProductionLocations", "OriginalTitle", "RecursiveItemCount"],
    # The skips: chapter names in the file (Intro, Credits...) are segment marks
    "ChapterInfo": ["StartPositionTicks", "Name"],
    "BaseItemDtoQueryResult": ["Items", "TotalRecordCount"],
    # IsFavorite and Rating: the user's favourites and ratings weigh on Recomendado para ti
    "UserItemDataDto": ["PlaybackPositionTicks", "PlayedPercentage", "Played", "LastPlayedDate",
                        "UnplayedItemCount", "IsFavorite", "Rating", "Likes"],
    "BaseItemPerson": ["Id", "Name", "Role", "Type", "PrimaryImageTag"],
    "MediaUrl": ["Url", "Name"],
    "MediaSourceInfo": ["Id", "Name", "MediaStreams", "Size", "Bitrate"],
    "MediaStream": ["Type", "Width", "Height", "VideoRange", "VideoRangeType", "Codec", "DisplayTitle",
                    # A subtitle track to read (kodyfin.subtitletext): its place, language, title and kind
                    "Index", "Language", "Title", "IsTextSubtitleStream", "IsForced", "IsHearingImpaired",
                    "IsExternal", "IsDefault"],
    "MediaSegmentDto": ["Type", "StartTicks", "EndTicks"],
    "MediaSegmentDtoQueryResult": ["Items"],
    "QuickConnectResult": ["Secret", "Code", "Authenticated"],
    # The setup wizard checks a typed address and names the Jellyfin it found
    "PublicSystemInfo": ["ServerName", "Version", "Id"],
    "AuthenticationResult": ["AccessToken", "User"],
}

# TMDb, with the user's own key: (purpose, path in TMDb's API document, query parameters we send).
# The key goes as api_key, or a v4 token as a bearer header (the document shows the latter).
TMDB_OPENAPI = "https://developer.themoviedb.org/openapi/tmdb-api.json"
TMDB_ENDPOINTS = [
    ("Key check (Ajustes, as the key is typed, and this tool)", "/3/authentication", []),
    # page is answered, as on TMDb's other lists, though the document leaves it out here
    ("Top 10: trending this week", "/3/trending/all/{time_window}", ["language", "page"]),
    # Mi lista's titles from elsewhere ask for their details with watch/providers appended (as one is
    # added, then daily): an endpoint within the film's namespace, as append_to_response documents
    ("Termina la saga: a film's collection; Recomendado: with its recommendations appended; Mi lista: "
     "a film from elsewhere, with where to watch it; Buscar's AI row: an overview in English",
     "/3/movie/{movie_id}", ["language", "append_to_response"]),
    ("Recomendado: a series' recommendations", "/3/tv/{series_id}/recommendations", ["language"]),
    # The film page's saga row too, which takes the collection's name from the same answer
    ("Termina la saga, a film's saga: a collection's name and films", "/3/collection/{collection_id}", ["language"]),
    # Próximamente: when the next episode of a series the user follows airs (the daily work); Mi lista:
    # a series from elsewhere, with where to watch it appended
    ("Proximamente: a series' next episode; Mi lista: a series from elsewhere; Buscar's AI row: an overview "
     "in English", "/3/tv/{series_id}", ["language", "append_to_response"]),
    # Where a title the server lacks can be watched in Spain (kodyfin.providers): every country comes
    # at once and Spain's is kept. JustWatch's data, credited wherever it shows (TMDb's terms). The
    # person page's posters not on the server, and the same appended to Mi lista's details
    ("Person page and Mi lista: where to watch a film", "/3/movie/{movie_id}/watch/providers", []),
    # Próximamente (kodyfin.upcoming): a film of Mi lista's coming release in Spain, by the daily work, kept
    # three days; its note may name the service it comes to
    ("Próximamente: a film's release dates (Spain's kept)", "/3/movie/{movie_id}/release_dates", []),
    ("Person page and Mi lista: where to watch a series", "/3/tv/{series_id}/watch/providers", []),
    # Mis servicios: the providers' logos, a month (kodyfin.providers.catalog)
    ("Mis servicios: the providers of films in Spain, with their logos", "/3/watch/providers/movie",
     ["watch_region", "language"]),
    ("Mis servicios: the providers of series in Spain, with their logos", "/3/watch/providers/tv",
     ["watch_region", "language"]),
    # The person page's films on the user's services: a request per service, not one per film. language
    # is left out (the ids alone are read); discover/tv has no with_people, so series go one by one
    ("Person page: a person's films on one of the user's services", "/3/discover/movie",
     ["with_people", "watch_region", "with_watch_providers", "with_watch_monetization_types", "include_adult",
      "sort_by", "page"]),
    # Inicio's De tus géneros: the user's favourite genres on their services' plans in Spain (kodyfin.outside),
    # films and series, TMDb's well-known ones (vote_count.gte), the ids alone read
    ("De tus géneros: films of the user's genres on their services", "/3/discover/movie",
     ["with_genres", "watch_region", "with_watch_providers", "with_watch_monetization_types", "include_adult",
      "sort_by", "vote_count.gte", "page"]),
    ("De tus géneros: series of the user's genres on their services", "/3/discover/tv",
     ["with_genres", "watch_region", "with_watch_providers", "with_watch_monetization_types", "include_adult",
      "sort_by", "vote_count.gte", "page"]),
    # Buscar's AI row with the user's services (kodyfin.searchservices.discover_plan): a request's films and
    # series on their services' plans in Spain, by its genres, years and countries, well rated, in Spanish
    ("Buscar's AI row: a request's films on the user's services", "/3/discover/movie",
     ["with_genres", "watch_region", "with_watch_providers", "with_watch_monetization_types", "include_adult",
      "sort_by", "vote_count.gte", "vote_average.gte", "primary_release_date.gte", "primary_release_date.lte",
      "with_origin_country", "language", "page"]),
    ("Buscar's AI row: a request's series on the user's services", "/3/discover/tv",
     ["with_genres", "watch_region", "with_watch_providers", "with_watch_monetization_types", "include_adult",
      "sort_by", "vote_count.gte", "vote_average.gte", "first_air_date.gte", "first_air_date.lte",
      "with_origin_country", "language", "page"]),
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
    # Buscar's AI row: a query that is a title TMDb knows well stays away from Gemini, and the title
    # Gemini recognised is looked up by its name, then in the server index by TMDb id, else IMDb id.
    # Películas and Series with the user's services: the typed term's films and series (one answer for both)
    ("Buscar: the typed term's titles on TMDb (the user's services; is the query a known title?)",
     "/3/search/multi", ["query", "language", "include_adult"]),
    ("Buscar's AI row: the film Gemini recognised", "/3/search/movie", ["query", "language", "include_adult"]),
    ("Buscar's AI row: the series Gemini recognised", "/3/search/tv", ["query", "language", "include_adult"]),
    ("Buscar's AI row: a film's IMDb id", "/3/movie/{movie_id}/external_ids", []),
    ("Buscar's AI row: a series' IMDb id", "/3/tv/{series_id}/external_ids", []),
    # Kodyfin en el móvil's Compartir (kodyfin.share): a link shared from IMDb names its title by its IMDb id;
    # a TMDb link's title comes from /3/movie/{movie_id} and /3/tv/{series_id}, a phrase's from search/multi
    ("Compartir: the title an IMDb link names", "/3/find/{external_id}", ["external_source", "language"]),
]
TMDB_UNDOCUMENTED = {("/3/trending/all/{time_window}", "page")}
# Response fields we read: path -> properties of the answer (dotted: inside a list or object)
TMDB_FIELDS = {
    "/3/trending/all/{time_window}": ["total_pages", "results.id", "results.media_type"],
    "/3/movie/{movie_id}": ["belongs_to_collection.id", "title", "original_title", "release_date", "runtime",
                            "genres.name", "vote_average", "vote_count", "overview", "poster_path", "backdrop_path"],
    # Spain's offers by kind. The document's examples give Spain a film's flatrate, rent, buy and ads (free
    # too, answered live), and a series' flatrate only, though its rent and buy come as the film's (declared
    # for other countries: checked live 30 Nov 2026)
    "/3/movie/{movie_id}/watch/providers": [
        "results.ES.flatrate.provider_id", "results.ES.flatrate.provider_name", "results.ES.flatrate.display_priority",
        "results.ES.rent.provider_id", "results.ES.buy.provider_id", "results.ES.ads.provider_id"],
    "/3/tv/{series_id}/watch/providers": [
        "results.ES.flatrate.provider_id", "results.ES.flatrate.provider_name",
        "results.ES.flatrate.display_priority", "results.ES.flatrate.logo_path"],
    "/3/movie/{movie_id}/release_dates": ["results.iso_3166_1", "results.release_dates.release_date",
                                          "results.release_dates.type", "results.release_dates.note"],
    "/3/watch/providers/movie": ["results.provider_id", "results.provider_name", "results.logo_path"],
    "/3/watch/providers/tv": ["results.provider_id", "results.provider_name", "results.logo_path"],
    # Buscar's AI row reads their cards too (tmdb.card): the document declares no adult for series
    "/3/discover/movie": ["results.id", "total_pages", "results.title", "results.original_title",
                          "results.release_date", "results.vote_count", "results.vote_average", "results.poster_path",
                          "results.genre_ids", "results.adult", "results.popularity", "results.overview"],
    "/3/discover/tv": ["results.id", "total_pages", "results.name", "results.original_name", "results.first_air_date",
                       "results.vote_count", "results.vote_average", "results.poster_path", "results.genre_ids",
                       "results.popularity", "results.overview"],
    "/3/tv/{series_id}/recommendations": ["results.id", "results.media_type"],
    "/3/collection/{collection_id}": ["name", "parts.id", "parts.release_date"],
    # The document declares next_episode_to_air with no shape (its example is null): it has
    # last_episode_to_air's, whose fields are checked (and answered so, checked live 29 Nov 2026)
    "/3/tv/{series_id}": ["next_episode_to_air", "last_episode_to_air.air_date", "last_episode_to_air.season_number",
                          "last_episode_to_air.episode_number", "name", "original_name", "first_air_date",
                          "last_air_date", "status", "genres.name", "vote_average", "vote_count", "overview",
                          "poster_path", "backdrop_path"],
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
    # The names and votes, and for Buscar's titles of the user's services their cards (tmdb.card): the
    # document declares no first_air_date for its results, though series come with one (read all the same)
    "/3/search/multi": ["results.id", "results.media_type", "results.title", "results.original_title",
                        "results.name", "results.original_name", "results.vote_count", "results.release_date",
                        "results.vote_average", "results.poster_path", "results.genre_ids", "results.adult",
                        "results.popularity", "results.overview"],
    "/3/search/movie": ["results.id", "results.title", "results.original_title", "results.release_date",
                        "results.vote_count"],
    "/3/search/tv": ["results.id", "results.name", "results.original_name", "results.first_air_date",
                     "results.vote_count"],
    "/3/movie/{movie_id}/external_ids": ["imdb_id"],
    "/3/tv/{series_id}/external_ids": ["imdb_id"],
    # Compartir reads a found title as a card (tmdb.card). The document declares tv_results an array with no
    # shape: its series come as search/tv's (id, name, original_name, first_air_date, poster_path, vote_count;
    # checked live 2 December 2026)
    "/3/find/{external_id}": ["movie_results.id", "movie_results.title", "movie_results.original_title",
                              "movie_results.release_date", "movie_results.poster_path", "movie_results.vote_count"],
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
    # Not a segment database: MyAnimeList's per-episode filler and recap flags (kodyfin.filler), read
    # through Jikan, its unofficial read-only API, whose document lives in its repository. Its limits
    # (3 a second, 60 a minute) and its 24 h cache are in the document's description
    ("Jikan (MyAnimeList)", "https://raw.githubusercontent.com/jikan-me/jikan-rest/master/storage/api-docs/api-docs.json",
     "json", [
        ("Filler and recap episodes of an anime, 100 a page", "/anime/{id}/episodes", ["page"],
         ["data.mal_id", "data.aired", "data.filler", "data.recap", "pagination.has_next_page"]),
    ], "https://api.jikan.moe/v4/anime/1/episodes?page=1"),
]
# The address each document must name as its server, where kodyfin calls it
SEGMENT_SERVERS = {"Jikan (MyAnimeList)": "https://api.jikan.moe/v4"}

# Trakt (kodyfin.trakt, service.kodyfin): (purpose, method, path in Trakt's API document, host,
# request body fields we send, answer fields we read; dotted: inside a list or object). Trakt's
# current document (developer.trakt.tv) is the one to follow: its legacy Apiary blueprint is
# deprecated. Every OAuth route takes the Client ID alone (the app has no secret).
TRAKT_OPENAPI = "https://developer.trakt.tv/openapi.json"
TRAKT_ENDPOINTS = [
    ("Device login: a code for Trakt's activation page", "post", "/oauth/device/code", "auth.trakt.tv",
     ["client_id"], ["device_code", "user_code", "verification_url", "expires_in", "interval"]),
    ("Device login: polled until approved", "post", "/oauth/device/token", "auth.trakt.tv",
     ["code", "client_id"], ["access_token", "refresh_token", "expires_in", "created_at", "scope"]),
    ("The token renewed (single-use refresh token)", "post", "/oauth/token", "auth.trakt.tv",
     ["client_id", "refresh_token", "redirect_uri", "grant_type"],
     ["access_token", "refresh_token", "expires_in", "created_at"]),
    ("Desconectar", "post", "/oauth/revoke", "auth.trakt.tv", ["token", "client_id"], []),
    ("The account's name (Ajustes)", "get", "/users/settings", "api.trakt.tv", [],
     ["user.username", "user.name", "user.ids.slug"]),
    ("What changed on Trakt (the daily work)", "get", "/sync/last_activities", "api.trakt.tv", [],
     ["movies.watched_at", "movies.rated_at", "episodes.watched_at", "shows.rated_at"]),
    ("Scrobble: start", "post", "/scrobble/start", "api.trakt.tv", ["progress", "movie.ids", "movie.title", "episode.ids"],
     ["action"]),
    ("Scrobble: pause", "post", "/scrobble/pause", "api.trakt.tv", ["progress", "movie.ids", "episode.ids"], ["action"]),
    ("Scrobble: stop (a play past 80 %)", "post", "/scrobble/stop", "api.trakt.tv", ["progress", "movie.ids", "episode.ids"],
     ["action", "progress"]),
    # Ya la he visto on an outside title (kodyfin.trakt.seen_body): a film, or a whole series by its show
    # with watched_at and no seasons, every episode
    ("Catch-up: plays with when they were watched; Ya la he visto", "post", "/sync/history", "api.trakt.tv",
     ["movies.ids", "movies.watched_at", "episodes.ids", "episodes.watched_at", "shows.ids", "shows.watched_at",
      "shows.seasons.number", "shows.seasons.episodes.number", "shows.seasons.episodes.watched_at"],
     ["added.movies", "added.episodes", "not_found"]),
    # movies and shows (the shows no longer carry their seasons), and episodes by their own ids, in
    # pages: what Trakt already has (the catch-up) and what is new on it (the import)
    ("Sync: what Trakt has watched", "get", "/sync/watched/{type}", "api.trakt.tv", [],
     ["plays", "last_watched_at"]),
    # Trakt to Jellyfin: the first import reads it all (each play with its episode's and its show's
    # ids); later ones one episode's latest play, for its show
    ("Trakt to Jellyfin: the history of plays", "get", "/sync/history/{type}/{id}", "api.trakt.tv", [],
     ["watched_at", "action", "type"]),
    ("Ratings: the three buttons", "post", "/sync/ratings", "api.trakt.tv",
     ["movies.ids", "movies.rating", "movies.rated_at", "shows.ids", "shows.rating", "shows.rated_at"],
     ["added.movies", "added.shows", "not_found"]),
    ("Ratings: taken back", "post", "/sync/ratings/remove", "api.trakt.tv", ["movies.ids", "shows.ids"],
     ["deleted.movies", "deleted.shows"]),
    # Called without the rating: optional in Trakt's routes (the legacy blueprint), every rating then
    ("Ratings for the taste profile, in pages", "get", "/sync/ratings/{type}/{rating}", "api.trakt.tv", [],
     ["rating", "rated_at"]),
    # Próximamente (kodyfin.upcoming): target "my", the account's shows, from yesterday for a month, once a
    # day; read only
    ("Próximamente: the account's shows airing this month", "get", "/calendars/{target}/shows/{start_date}/{days}",
     "api.trakt.tv", [], ["first_aired", "episode.season", "episode.number", "show.title", "show.year",
                          "show.ids.tmdb"]),
]
# What the current document leaves out of its schemas, though Trakt takes or gives it: an episode
# without ids of its own scrobbled by its show's ids, season and number (the legacy blueprint's "show
# info" example); the watched episodes' and the history's movie, episode and show objects (their
# schemas allow additional properties), and the page parameters and start_at of a whole list
TRAKT_UNDOCUMENTED = {("/scrobble/start", "show"), ("/scrobble/pause", "show"), ("/scrobble/stop", "show"),
                      ("/sync/watched/{type}", "episode"), ("/sync/history/{type}/{id}", "episode"),
                      ("/sync/history/{type}/{id}", "show")}
# Query parameters we send (the document's own names)
TRAKT_QUERY = {"/sync/watched/{type}": ["page", "limit"], "/sync/history/{type}/{id}": ["page", "limit", "start_at"],
               "/sync/ratings/{type}/{rating}": ["page", "limit"]}

# The weather beside the clock (kodyfin.weather): Open-Meteo's two API documents, each with the route
# kodyfin calls (its address: host and path), the query parameters it sends, the variables it asks for
# (query parameter: kodyfin's names, each in the parameter's enum) and the answer's fields it reads
OPEN_METEO_APIS = [
    ("Open-Meteo forecast", "https://raw.githubusercontent.com/open-meteo/open-meteo/main/openapi/forecast.yml",
     weather.FORECAST, ["latitude", "longitude", "current", "hourly", "daily", "timezone", "forecast_days",
                        "timeformat"],
     {"current": weather.CURRENT, "hourly": weather.HOURLY, "daily": weather.DAILY, "timeformat": ("unixtime",)},
     ["current.time"] + ["current." + name for name in weather.CURRENT] + ["hourly.time"]
     + ["hourly." + name for name in weather.HOURLY] + ["daily.time"] + ["daily." + name for name in weather.DAILY]),
    ("Open-Meteo geocoding (Ajustes' city)",
     "https://raw.githubusercontent.com/open-meteo/geocoding-api/main/openapi/geocoding.yml",
     weather.GEOCODING, ["name", "count", "language", "format"], {"format": ("json",)},
     ["results.name", "results.latitude", "results.longitude", "results.admin1", "results.country"]),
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
    return (0 if paged else 1) + check_tmdb_providers(key)


def check_tmdb_providers(key):
    """Spain's offers of a well-known film and series (Fight Club, Game of Thrones), as
    kodyfin.providers reads them: kinds and counts only."""
    from kodyfin import providers
    client = tmdb.Client(key)
    problems = 0
    try:
        for kind, tmdb_id in (("Movie", 550), ("Series", 1399)):
            answer = client.watch_providers(kind, tmdb_id)
            region = (answer.get("results") or {}).get(providers.REGION) or {}
            found = providers.offers(answer)
            kinds = sorted(name for name in region if name in providers.KINDS)
            problems += not found
            print(f"  {'ok' if found else 'WARN':7} {kind} {tmdb_id}: Spain has {', '.join(kinds) or 'nothing'}; "
                  f"{len(found)} offers kept, the first {found[0].kind if found else '-'}")
    except tmdb.TmdbError as error:
        print(f"  WARN    {error}")
        problems += 1
    finally:
        client.close()
    return problems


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
        server = SEGMENT_SERVERS.get(name)
        if server:
            named = [entry.get("url", "").rstrip("/") for entry in spec.get("servers") or []]
            moved = server not in named
            problems += moved
            print(f"  {'WARN' if moved else 'ok':7} server {server}" + (f"  (the document names {', '.join(named)})"
                                                                         if moved else ""))
        for purpose, path, params, fields in endpoints:
            operation = (paths.get(path) or {}).get("get")
            if not operation:
                problems += 1
                print(f"  MISSING GET  {path:44} {purpose}")
                continue
            # Parameters may be shared ones the document refers to ($ref)
            declared = {p.get("name") for p in (_resolve(p, spec) for p in operation.get("parameters", []))
                        if p.get("in") == "query"}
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


def check_trakt_openapi(spec):
    """Trakt's routes, their host, and the fields sent and read, against its API document."""
    problems = 0
    paths = spec.get("paths", {})
    print(f"  Trakt API document {spec.get('info', {}).get('version')}, {len(paths)} paths")
    for purpose, method, path, host, sent, read in TRAKT_ENDPOINTS:
        operation = (paths.get(path) or {}).get(method)
        if not operation:
            problems += 1
            print(f"  MISSING {method.upper():4} {path:36} {purpose}")
            continue
        servers = operation.get("servers") or spec.get("servers") or []
        hosts = {server.get("url", "").split("://", 1)[-1].rstrip("/") for server in servers}
        notes = [] if host in hosts else [f"not on {host}"]
        try:
            body = operation["requestBody"]["content"]["application/json"]["schema"]
        except KeyError:
            body = {}
        notes += [f"no {field} to send" for field in sent if not _field_in(body, field.split("."), spec)]
        responses = operation.get("responses") or {}
        answer = next((responses[code] for code in ("200", "201") if code in responses), {})
        schema = ((answer.get("content") or {}).get("application/json") or {}).get("schema") or {}
        notes += [f"no field {field}" for field in read if not _field_in(schema, field.split("."), spec)]
        declared = {p.get("name") for p in operation.get("parameters", []) if p.get("in") == "query"}
        notes += [f"no {name} query" for name in TRAKT_QUERY.get(path, []) if name not in declared
                  and not (path == "/sync/watched/{type}" and name in ("page", "limit"))]
        quiet = [f"{name}, beyond the document's schema" for known, name in sorted(TRAKT_UNDOCUMENTED)
                 if known == path]
        if path == "/sync/watched/{type}":
            quiet.append("pages for episodes, as Trakt answers them")
        problems += bool(notes)
        print(f"  {'WARN' if notes else 'ok':7} {method.upper():4} {path:36} {purpose}"
              + (f"  ({', '.join(notes + quiet)})" if notes or quiet else ""))
    return problems


def check_trakt_live(client_id):
    """One device code with the Client ID alone (it expires unused): Trakt takes the app."""
    from kodyfin import trakt
    api = trakt.Client(client_id, version="dev", timeout=20)
    try:
        code = api.device_code()
    except trakt.TraktError as error:
        print(f"  WARN    Trakt refused a device code: HTTP {error.status}")
        return 1
    finally:
        api.close()
    print(f"  ok      device code: {len(code.user_code)} characters for {code.verification_url.split('://', 1)[-1]}, "
          f"{code.expires_in} s, polled every {code.interval} s")
    return 0


def check_open_meteo_document(name, url, address, sent, variables, fields):
    """One of Open-Meteo's API documents: kodyfin's route on its host, what it sends, the variables it
    asks for among each parameter's enum, the answer's fields."""
    try:
        spec = load_document(url, "yaml")
    except ImportError:
        print(f"  skipped {name}: its API document is YAML (pip install pyyaml)")
        return 0
    except (urllib.error.URLError, OSError, ValueError) as error:
        print(f"  WARN    {name}: API document not read ({error})")
        return 1
    parts = urllib.parse.urlsplit(address)
    entry = (spec.get("paths") or {}).get(parts.path) or {}
    operation = entry.get("get")
    print(f"  {name} API document {spec.get('info', {}).get('version')}, {len(spec.get('paths') or {})} paths")
    if not operation:
        print(f"  MISSING GET  {parts.path}")
        return 1
    hosts = {server.get("url", "").rstrip("/") for server in entry.get("servers") or spec.get("servers") or []}
    notes = [] if f"{parts.scheme}://{parts.hostname}" in hosts else [f"not on {parts.hostname}"]
    parameters = {p.get("name"): p for p in (_resolve(p, spec) for p in operation.get("parameters") or [])
                  if p.get("in") == "query"}
    notes += [f"no {p}" for p in sent if p not in parameters]
    for parameter, wanted in variables.items():
        schema = _resolve((parameters.get(parameter) or {}).get("schema") or {}, spec)
        allowed = schema.get("enum") or _resolve(schema.get("items") or {}, spec).get("enum") or []
        notes += [f"no {value} in {parameter}" for value in wanted if value not in allowed]
    responses = operation.get("responses") or {}
    try:
        schema = (responses.get("200") or responses.get(200))["content"]["application/json"]["schema"]
    except (KeyError, TypeError):
        schema = {}
    notes += [f"no field {f}" for f in fields if not _field_in(schema, f.split("."), spec)]
    print(f"  {'WARN' if notes else 'ok':7} GET  {parts.hostname}{parts.path}" + (f"  ({', '.join(notes)})" if notes else ""))
    return 1 if notes else 0


def check_weather():
    """Open-Meteo's documents, then one live call each: the forecast and the geocoding for Madrid (a
    public place, never this computer's), and GeoJS, whose answer is this computer's place: only
    whether it holds what kodyfin reads is said, never what."""
    import time
    problems = sum(check_open_meteo_document(*api) for api in OPEN_METEO_APIS)
    madrid = weather.capital_of("Europe/Madrid")
    try:
        kept = weather.forecast(madrid, time.time())
        print(f"  ok      Open-Meteo: a forecast for Madrid with {len(kept['hourly'])} hours and {len(kept['daily'])} "
              f"days, now {'given' if kept['current'] else 'MISSING'}")
        problems += not kept["current"]
        unknown = sorted({row[2] for row in kept["hourly"]} - set(weather.CODES))
        if unknown:
            problems += 1
            print(f"  WARN    Open-Meteo: WMO codes kodyfin has no icon for: {unknown}")
    except weather.WeatherError as error:
        problems += 1
        print(f"  WARN    {error}")
    try:
        places = weather.search("Madrid")
        found = bool(places) and places[0]["city"] == "Madrid" and places[0].get("country") == "España"
        problems += not found
        print(f"  {'ok' if found else 'WARN':7} Open-Meteo's geocoding: {len(places)} places for Madrid, the first "
              f"{'Madrid, España' if found else 'another'}")
    except weather.WeatherError as error:
        problems += 1
        print(f"  WARN    {error}")
    try:
        data = weather._get(weather.GEOJS)
    except weather.WeatherError as error:
        print(f"  WARN    {error}")
        return problems + 1
    kinds = {"city": str, "latitude": str, "longitude": str}
    missing = [field for field, kind in kinds.items() if not isinstance((data or {}).get(field), kind)]
    placed = weather.place_from_geojs(data) is not None
    print(f"  {'ok' if placed and not missing else 'WARN':7} GeoJS answers with "
          + ("a city and its coordinates (not shown: this computer's place)" if placed and not missing
             else f"no usable place (missing or odd: {', '.join(missing) or 'coordinates'})"))
    return problems + (0 if placed and not missing else 1)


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


# The dat read whole: a cartridge system's, about 290 KB as GitHub sends it
GAME_DAT = (gamedats.NO_INTRO, "Nintendo - Game Boy Advance")


def check_game_dats():
    """Every dat kodyfin.gamedats may ask for answers (HEAD, nothing read); one is read whole and parsed as
    the TV does, then asked with its ETag."""
    import gzip
    problems = 0
    dats = sorted({entry for entries in gamedats.DATS.values() for entry in entries})
    for folder, name in dats:
        request = urllib.request.Request(gamedats.url_of(folder, name), method="HEAD",
                                         headers={"User-Agent": "kodyfin-dev"})
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                status = response.status
        except urllib.error.HTTPError as error:
            status = error.code
        except (urllib.error.URLError, OSError) as error:
            status = str(error)
        if status != 200:
            problems += 1
            print(f"  WARN    {folder}/{name}.dat answers {status}")
    print(f"  {'ok' if not problems else 'WARN':7} {len(dats) - problems} of {len(dats)} dats answer "
          f"({', '.join(sorted({folder for folder, _ in dats}))})")
    url = gamedats.url_of(*GAME_DAT)
    try:
        request = urllib.request.Request(url, headers={"User-Agent": "kodyfin-dev", "Accept-Encoding": "gzip"})
        with urllib.request.urlopen(request, timeout=60) as response:
            body, etag = response.read(), response.headers.get("ETag", "")
            if response.headers.get("Content-Encoding") == "gzip":
                body = gzip.decompress(body)
        table = gamedats.parse_dat(body.decode("utf-8", "replace"), GAME_DAT[0])
    except (urllib.error.URLError, OSError, ValueError) as error:
        print(f"  WARN    {GAME_DAT[1]}'s dat not read ({error})")
        return problems + 1
    named = sum(1 for name in table.values() if name and "(" in name)
    good = len(table) > 1000 and named > len(table) * 0.9
    print(f"  {'ok' if good else 'WARN':7} {GAME_DAT[1]}: {len(body) // 1024} KB, {len(table)} dumps by CRC, "
          f"{named} named with their tags")
    problems += 0 if good else 1
    if not etag:
        print("  WARN    no ETag: each week's ask would read the whole dat again")
        return problems + 1
    try:
        request = urllib.request.Request(url, headers={"User-Agent": "kodyfin-dev", "Accept-Encoding": "gzip",
                                                       "If-None-Match": etag})
        with urllib.request.urlopen(request, timeout=60) as response:
            status = response.status
    except urllib.error.HTTPError as error:
        status = error.code
    except (urllib.error.URLError, OSError) as error:
        status = str(error)
    print(f"  {'ok' if status == 304 else 'WARN':7} asked again with its ETag: {status}")
    return problems + (0 if status == 304 else 1)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--openapi", help="use a local copy of openapi.json instead of downloading it")
    parser.add_argument("--tmdb-openapi", help="use a local copy of TMDb's API document instead of downloading it")
    parser.add_argument("--trakt-openapi", help="use a local copy of Trakt's API document instead of downloading it")
    parser.add_argument("--trakt-live", action="store_true", help="ask Trakt for one device code (TRAKT_CLIENT_ID)")
    parser.add_argument("--games", action="store_true", help="only Juegos' dats (libretro-database)")
    args = parser.parse_args()

    if args.games:
        print("8. Juegos' names (libretro-database)")
        problems = check_game_dats()
        print(f"\nProblems: {problems}")
        sys.exit(1 if problems else 0)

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

    print("\n6. Trakt")
    try:
        trakt_spec = (json.loads(Path(args.trakt_openapi).read_text(encoding="utf-8")) if args.trakt_openapi
                      else load_document(TRAKT_OPENAPI, "json"))
        problems += check_trakt_openapi(trakt_spec)
    except (urllib.error.URLError, OSError, ValueError) as error:
        problems += 1
        print(f"  WARN    Trakt's API document not read ({error})")
    client_id = read_env().get("TRAKT_CLIENT_ID", "").strip()
    if args.trakt_live and client_id:
        problems += check_trakt_live(client_id)
    elif args.trakt_live:
        print("  Live call skipped: no TRAKT_CLIENT_ID in .env.")

    print("\n7. The weather (Open-Meteo, GeoJS)")
    problems += check_weather()

    print("\n8. Juegos' names (libretro-database)")
    problems += check_game_dats()

    print(f"\nProblems: {problems}")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
