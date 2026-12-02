"""TMDb client: the user's own key, Spanish first. Endpoints in tools/check_server.py.

The daily rows need ids only: this week's trending titles, a title's recommendations, the
collection a film belongs to and that collection's films, and the next episode of the series the
user follows and the release dates of Mi lista's films (Próximamente). A film page's saga row names its collection. Buscar finds people by name,
and for its AI row titles by name (a query that is a known title stays away from Gemini; the title
Gemini recognised is looked up, with its IMDb id when the server index lacks its TMDb id), and the
titles of the user's services it shows after the server's: those of the typed term, and a request's
from discover (search_cards, discover_cards: kodyfin.searchservices); the
person page reads a person with their credits (kodyfin.people makes it plain data), and a
title the server lacks offers its trailer and where to watch it (kodyfin.providers: Mi lista keeps
such titles too, with their details). The key is passed in: a v3 API key (sent as
api_key) or a v4 read access token (sent as a bearer token), whichever the user has.
The language is Spanish; a bio or a trailer missing in Spanish is taken in English.

No Kodi imports. One kept-alive connection, so a client is not for several threads at once:
the service makes its calls one after another, and code that searches in threads gives each
thread its own client.
"""

import json
import urllib.parse

HOST = "api.themoviedb.org"
LANGUAGE = "es-ES"
FALLBACK_LANGUAGE = "en-US"
# TMDb's media types -> Jellyfin's
KINDS = {"movie": "Movie", "tv": "Series"}
IMAGES = "https://image.tmdb.org/t/p/"
# What the person page asks for with a person, in the same request
PERSON_PARTS = "movie_credits,tv_credits,translations"
# Videos that count as a trailer, the better kind first
TRAILER_TYPES = ("Trailer", "Teaser")


class TmdbError(Exception):
    """TMDb could not be reached, refused the key or answered with an error."""


def is_token(key):
    """A v4 read access token (a JWT: three dotted parts) rather than a v3 API key."""
    return key.count(".") == 2 and len(key) > 60


class Client(object):
    """transport(target, headers) -> (status, body bytes), for tests; HTTPS by default."""

    def __init__(self, key, language=LANGUAGE, timeout=20, transport=None):
        self.key = (key or "").strip()
        self.language = language
        self.timeout = timeout
        self.transport = transport or self._https
        self._connection = None
        self.requests = 0

    def close(self):
        if self._connection:
            self._connection.close()
            self._connection = None

    def _https(self, target, headers):
        from . import transport  # not http.client, a long import in every plugin call
        for attempt in (0, 1):
            reused = self._connection is not None
            if not reused:
                self._connection = transport.Connection("https", HOST, timeout=self.timeout)
            try:
                self._connection.request("GET", target, headers=headers)
                response = self._connection.getresponse()
                body = response.read()
            except OSError as error:  # the transport's errors are OSErrors, as the socket's and TLS's
                self.close()
                if reused and attempt == 0:
                    continue  # the kept connection had closed meanwhile: once more on a new one
                raise TmdbError("GET {}: {}".format(target.split("?")[0], error)) from error
            if response.will_close:
                self.close()
            return response.status, body

    def get(self, path, **params):
        """GET /3{path}, in the client's language unless language=None. The key never appears in
        an error."""
        params.setdefault("language", self.language)
        params = {name: value for name, value in params.items() if value is not None}
        headers = {"Accept": "application/json", "User-Agent": "kodyfin"}
        if is_token(self.key):
            headers["Authorization"] = "Bearer " + self.key
        else:
            params["api_key"] = self.key
        target = "/3" + path + "?" + urllib.parse.urlencode(sorted(params.items()))
        self.requests += 1
        status, body = self.transport(target, headers)
        if status >= 400:
            raise TmdbError("GET /3{}: HTTP {}".format(path, status))
        try:
            return json.loads(body.decode("utf-8"))
        except ValueError as error:
            raise TmdbError("GET /3{}: {}".format(path, error)) from error

    def check_key(self):
        """True when TMDb takes the key (Ajustes asks as the key is typed), False when it refuses
        it; TmdbError when TMDb cannot be reached."""
        try:
            return bool(self.get("/authentication", language=None).get("success"))
        except TmdbError as error:
            if "HTTP 401" in str(error):
                return False
            raise

    def trending(self, page=1):
        """This week's trending films and series in TMDb's order, which mixes both:
        ([(kind, id)], how many pages there are). page is not in TMDb's API document but is
        answered, as on its other lists."""
        data = self.get("/trending/all/week", page=page if page > 1 else None)
        return ([(KINDS[result["media_type"]], str(result["id"])) for result in data.get("results") or []
                 if result.get("media_type") in KINDS and result.get("id")], data.get("total_pages") or 1)

    def movie(self, movie_id, recommendations=False):
        """(collection id or None, [(kind, id)] of its recommendations when asked for):
        one request, the recommendations appended to the film's details."""
        data = self.get("/movie/{}".format(movie_id),
                        append_to_response="recommendations" if recommendations else None)
        collection = (data.get("belongs_to_collection") or {}).get("id")
        return (str(collection) if collection else None,
                _results(data.get("recommendations"), "movie") if recommendations else [])

    def recommendations(self, kind, tmdb_id):
        """TMDb's recommendations for a film or series (kind "Movie" or "Series"): [(kind, id)]."""
        media = "movie" if kind == "Movie" else "tv"
        return _results(self.get("/{}/{}/recommendations".format(media, tmdb_id)), media)

    def collection(self, collection_id):
        """A collection's films in release order: [(id, release date)], unreleased ones too
        (an empty or future date); the caller leaves those out."""
        return self.collection_info(collection_id)[1]

    def collection_info(self, collection_id):
        """(name, films): a collection's name as TMDb gives it in Spanish ("Harry Potter -
        Colección") and its films as collection() gives them, in one request."""
        data = self.get("/collection/{}".format(collection_id))
        parts = data.get("parts") or []
        found = [(str(part["id"]), part.get("release_date") or "") for part in parts if part.get("id")]
        return data.get("name") or "", sorted(found, key=lambda part: (not part[1], part[1]))

    def next_episode(self, series_id):
        """A series' next episode to air (Próximamente): (air date "2026-12-05", season, episode),
        or None when TMDb knows of none (ended, or nothing announced)."""
        coming = self.get("/tv/{}".format(series_id)).get("next_episode_to_air") or {}
        if not coming.get("air_date"):
            return None
        return coming["air_date"], coming.get("season_number"), coming.get("episode_number")

    def release_dates(self, movie_id):
        """A film's release dates in every country (Próximamente: Mi lista's films), TMDb's answer as it
        comes (kodyfin.upcoming.releases keeps Spain's). The route takes no language."""
        return self.get("/movie/{}/release_dates".format(movie_id), language=None)

    def search_people(self, query, page=1):
        """People whose name matches, in TMDb's order (the most popular first):
        [{"id", "name", "department", "gender", "photo", "popularity"}]. department is what they
        are known for ("Acting", "Directing"...), gender TMDb's code (0 unknown, 1 female,
        2 male, 3 non-binary), photo the profile image's path or ""."""
        data = self.get("/search/person", query=query, include_adult="false", page=page if page > 1 else None)
        return [{"id": str(result["id"]), "name": result["name"],
                 "department": result.get("known_for_department") or "",
                 "gender": result.get("gender") or 0,
                 "photo": result.get("profile_path") or "",
                 "popularity": result.get("popularity") or 0}
                for result in data.get("results") or [] if result.get("id") and result.get("name")]

    def search_titles(self, kind, query):
        """Films (kind "Movie") or series whose title matches, in TMDb's order (the likeliest first):
        [{"id", "kind", "title", "original", "year", "votes"}], title in the client's language (Spain's
        name), year None when TMDb has no date. Buscar's AI row looks up the title Gemini recognised."""
        media = "movie" if kind == "Movie" else "tv"
        data = self.get("/search/{}".format(media), query=query, include_adult="false")
        return [_title(result, media) for result in data.get("results") or [] if result.get("id")]

    def search_multi(self, query):
        """Films and series whose title matches, as search_titles() gives them, both kinds in TMDb's
        order (people left out): Buscar keeps a query that is a known title from Gemini."""
        data = self.get("/search/multi", query=query, include_adult="false")
        return [_title(result, result["media_type"]) for result in data.get("results") or []
                if result.get("id") and result.get("media_type") in KINDS]

    def search_cards(self, query):
        """Films and series whose title matches, in TMDb's order (people left out), each as card() gives
        it: Buscar's titles of the user's services (kodyfin.searchservices), from the same answer as
        search_multi's, which famous_title reads too."""
        data = self.get("/search/multi", query=query, include_adult="false")
        return [card(result, result["media_type"]) for result in data.get("results") or []
                if result.get("id") and result.get("media_type") in KINDS]

    def discover_cards(self, kind, provider_ids, kinds, genre_ids=(), years=None, countries=(), region="ES",
                       min_votes=50, min_rating=None, page=1):
        """Films (kind "Movie") or series that one of provider_ids offers in region as one of kinds (flatrate,
        free, ads, rent, buy), of any of genre_ids, out in years (from, to) and from any of countries (ISO
        codes) when given, known to min_votes voters and rated min_rating or more, the most popular first,
        each as card() gives it in Spanish: ([card], how many pages). Buscar's AI row: a request's titles
        on the user's services (kodyfin.searchservices.discover_plan)."""
        media = "movie" if kind == "Movie" else "tv"
        dates = "primary_release_date" if kind == "Movie" else "first_air_date"
        params = {"watch_region": region, "with_watch_providers": "|".join(str(provider) for provider in provider_ids),
                  "with_watch_monetization_types": "|".join(kinds), "include_adult": "false",
                  "sort_by": "popularity.desc", "page": page if page > 1 else None, "vote_count.gte": min_votes,
                  "vote_average.gte": min_rating,
                  "with_genres": "|".join(str(genre) for genre in genre_ids) if genre_ids else None,
                  "with_origin_country": "|".join(countries) if countries else None}
        if years:
            params[dates + ".gte"] = "{}-01-01".format(years[0])
            params[dates + ".lte"] = "{}-12-31".format(years[1])
        data = self.get("/discover/{}".format(media), **params)
        return ([card(result, media) for result in data.get("results") or [] if result.get("id")],
                data.get("total_pages") or 1)

    def find_imdb(self, imdb_id):
        """The film or series an IMDb id names ("tt0133093"), as card() gives it, or None: a link shared from
        IMDb on the phone's page (kodyfin.share)."""
        data = self.get("/find/{}".format(imdb_id), external_source="imdb_id")
        for media in ("movie", "tv"):
            for result in data.get(media + "_results") or []:
                if result.get("id"):
                    return card(result, media)
        return None

    def title(self, kind, tmdb_id):
        """A film or series (kind "Movie" or "Series") by its TMDb id, as card() gives it: a TMDb link shared on
        the phone's page (kodyfin.share)."""
        media = "movie" if kind == "Movie" else "tv"
        found = self.get("/{}/{}".format(media, tmdb_id))
        return card(found, media) if found.get("id") else None

    def imdb_id(self, kind, tmdb_id):
        """A film's or series' IMDb id ("tt0107048"), or None: the server index may know a copy by it alone."""
        media = "movie" if kind == "Movie" else "tv"
        found = str(self.get("/{}/{}/external_ids".format(media, tmdb_id), language=None).get("imdb_id") or "")
        return found.strip().lower() or None

    def person(self, person_id):
        """A person with their film and series credits and their bio in other languages, in one
        request: TMDb's answer as it comes (kodyfin.people reads it and trims it for keeping)."""
        return self.get("/person/{}".format(person_id), append_to_response=PERSON_PARTS)

    def watch_providers(self, kind, tmdb_id):
        """Where a film or series (kind "Movie" or "Series") can be watched, every country at once:
        TMDb's answer as it comes (kodyfin.providers.offers keeps Spain's). JustWatch's data, which
        TMDb's terms ask to credit wherever it shows. The route takes no language."""
        media = "movie" if kind == "Movie" else "tv"
        return self.get("/{}/{}/watch/providers".format(media, tmdb_id), language=None)

    def providers(self, media, region="ES"):
        """TMDb's providers of films (media "movie") or series ("tv") in a region, each with its logo:
        TMDb's answer as it comes (kodyfin.providers.catalog reads it)."""
        return self.get("/watch/providers/{}".format(media), watch_region=region)

    def discover_movies(self, person_id, provider_ids, kinds, region="ES", page=1):
        """A person's films (cast or crew) that one of provider_ids offers in region as one of kinds
        (flatrate, free, ads, rent, buy): ([TMDb id], how many pages). The person page's films on the
        user's services, a request per service, instead of a request per film."""
        data = self.get("/discover/movie", with_people=person_id, watch_region=region,
                        with_watch_providers="|".join(str(provider) for provider in provider_ids),
                        with_watch_monetization_types="|".join(kinds), include_adult="false",
                        sort_by="popularity.desc", page=page if page > 1 else None, language=None)
        return ([str(result["id"]) for result in data.get("results") or [] if result.get("id")],
                data.get("total_pages") or 1)

    def discover_titles(self, kind, genre_ids, provider_ids, kinds, region="ES", min_votes=200, page=1):
        """Films (kind "Movie") or series of any of genre_ids that one of provider_ids offers in region as
        one of kinds, TMDb knows well (min_votes), the most popular first: ([(kind, id)], how many pages).
        De tus géneros' titles of the user's services, with their plans' providers only: discover matches
        a provider and a kind each on its own (kodyfin.providers.discover_ids)."""
        media = "movie" if kind == "Movie" else "tv"
        data = self.get("/discover/{}".format(media), with_genres="|".join(str(genre) for genre in genre_ids),
                        watch_region=region, with_watch_providers="|".join(str(provider) for provider in provider_ids),
                        with_watch_monetization_types="|".join(kinds), include_adult="false",
                        sort_by="popularity.desc", page=page if page > 1 else None, language=None,
                        **{"vote_count.gte": min_votes})
        return _results(data, media), data.get("total_pages") or 1

    def overview(self, kind, tmdb_id, language=FALLBACK_LANGUAGE):
        """A film's or series' overview in another language (English by default), "" without one: Buscar's
        AI row tells Gemini what a title of the user's services is about when TMDb has no Spanish text."""
        media = "movie" if kind == "Movie" else "tv"
        return " ".join(str(self.get("/{}/{}".format(media, tmdb_id), language=language).get("overview") or "").split())

    def details(self, kind, tmdb_id):
        """A film's or series' details in Spanish with where to watch it appended, in one request:
        TMDb's answer as it comes (kodyfin.providers.about and offers read it). Mi lista's titles from
        elsewhere: as one is added, and once a day by the service."""
        media = "movie" if kind == "Movie" else "tv"
        return self.get("/{}/{}".format(media, tmdb_id), append_to_response="watch/providers")

    def trailer(self, kind, tmdb_id):
        """The YouTube id of a film's or series' trailer (kind "Movie" or "Series"), or None:
        in Spanish, else in English (a second request, only then); a trailer before a teaser."""
        media = "movie" if kind == "Movie" else "tv"
        languages = [self.language] + ([FALLBACK_LANGUAGE] if self.language != FALLBACK_LANGUAGE else [])
        for language in languages:
            found = pick_trailer(self.get("/{}/{}/videos".format(media, tmdb_id), language=language).get("results"))
            if found:
                return found
        return None


def pick_trailer(videos):
    """The YouTube id of the best trailer among TMDb's videos: a trailer before a teaser, an
    official one first, else in TMDb's order. None when none is on YouTube."""
    best = None
    for order, video in enumerate(videos or []):
        if video.get("site") != "YouTube" or not video.get("key") or video.get("type") not in TRAILER_TYPES:
            continue
        rank = (TRAILER_TYPES.index(video["type"]), not video.get("official"), order)
        if best is None or rank < best[0]:
            best = (rank, video["key"])
    return best[1] if best else None


def image_url(path, size="w185"):
    """A TMDb image by its path ("/abc.jpg"), at one of TMDb's sizes (w185, w342, h632...)."""
    return IMAGES + size + path if path else ""


def _title(result, media):
    """A film or series of a search's results, plain: its id, kind, names, year and votes."""
    movie = media == "movie"
    date = (result.get("release_date") if movie else result.get("first_air_date")) or ""
    return {"id": str(result["id"]), "kind": KINDS[media],
            "title": (result.get("title") if movie else result.get("name")) or "",
            "original": (result.get("original_title") if movie else result.get("original_name")) or "",
            "year": int(date[:4]) if date[:4].isdigit() else None,
            "votes": result.get("vote_count") or 0}


def card(result, media):
    """A film or series of a search's or discover's results with what Buscar shows and sends of a title of
    the user's services: _title's, and its date ('YYYY-MM-DD', "" without one), TMDb's rating, its poster's
    and its backdrop's paths (¿Qué vemos?'s cards draw the backdrop), its genre ids, whether it is adult, its popularity and its overview in the client's language ("" when
    TMDb has none in it: overview() asks another)."""
    found = _title(result, media)
    date = (result.get("release_date") if media == "movie" else result.get("first_air_date")) or ""
    genres = result.get("genre_ids") or []
    found.update({"date": date[:10], "rating": float(result.get("vote_average") or 0),
                  "poster": result.get("poster_path") or "", "backdrop": result.get("backdrop_path") or "",
                  "genres": [genre for genre in genres if isinstance(genre, int) and not isinstance(genre, bool)],
                  "adult": bool(result.get("adult")), "popularity": float(result.get("popularity") or 0),
                  "overview": " ".join(str(result.get("overview") or "").split())})
    return found


def _results(page, media):
    """[(kind, id)] of a page of results; a page of films may say so only by its endpoint."""
    return [(KINDS.get(result.get("media_type") or media), str(result["id"]))
            for result in (page or {}).get("results") or []
            if result.get("id") and (result.get("media_type") or media) in KINDS]
