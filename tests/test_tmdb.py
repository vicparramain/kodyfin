"""The TMDb client, with a fake transport and made-up answers in TMDb's shape."""

import json
import urllib.parse

import pytest

from kodyfin import tmdb

KEY = "aaaabbbbccccddddeeeeffff00001111"  # made up: a v3 key's shape
TOKEN = "eyJhbGciOiJIUzI1NiJ9." + "a" * 80 + ".signature"  # made up: a v4 token's shape


class FakeTransport(object):
    """Answers by path; logs (path, query, headers) of every request."""

    def __init__(self, answers):
        self.answers = answers
        self.calls = []

    def __call__(self, target, headers):
        path, _, query = target.partition("?")
        self.calls.append((path, dict(urllib.parse.parse_qsl(query)), headers))
        answer = self.answers.get(path)
        if isinstance(answer, int):
            return answer, b'{"status_message": "no"}'
        return 200, json.dumps(answer or {}).encode("utf-8")


def client(answers, key=KEY):
    transport = FakeTransport(answers)
    return tmdb.Client(key, transport=transport), transport


def test_a_v3_key_goes_in_the_query_and_spanish_comes_first():
    api, transport = client({"/3/trending/all/week": {"results": []}})
    api.trending()
    path, query, headers = transport.calls[0]
    assert path == "/3/trending/all/week"
    assert query == {"api_key": KEY, "language": "es-ES"}  # page 1 needs no page
    assert "Authorization" not in headers


def test_a_v4_token_goes_in_the_header():
    api, transport = client({"/3/trending/all/week": {"results": []}}, key=TOKEN)
    api.trending(page=2)
    _, query, headers = transport.calls[0]
    assert headers["Authorization"] == "Bearer " + TOKEN
    assert "api_key" not in query and query["page"] == "2"
    assert tmdb.is_token(TOKEN) and not tmdb.is_token(KEY)


def test_trending_keeps_films_and_series_in_tmdb_order():
    api, _ = client({"/3/trending/all/week": {"total_pages": 500, "results": [
        {"id": 11, "media_type": "movie"}, {"id": 22, "media_type": "person"}, {"id": 33, "media_type": "tv"},
        {"id": 44}]}})
    assert api.trending() == ([("Movie", "11"), ("Series", "33")], 500)


def test_a_film_with_its_collection_and_recommendations_in_one_request():
    api, transport = client({"/3/movie/603": {
        "id": 603, "belongs_to_collection": {"id": 2344, "name": "Collection"},
        "recommendations": {"results": [{"id": 604, "media_type": "movie"}, {"id": 605}]}}})
    assert api.movie("603", recommendations=True) == ("2344", [("Movie", "604"), ("Movie", "605")])
    assert transport.calls[0][1]["append_to_response"] == "recommendations"
    api, transport = client({"/3/movie/7": {"id": 7, "belongs_to_collection": None}})
    assert api.movie("7") == (None, [])
    assert "append_to_response" not in transport.calls[0][1]


def test_series_recommendations():
    api, transport = client({"/3/tv/1399/recommendations": {"results": [{"id": 1, "media_type": "tv"}, {"id": 2}]}})
    assert api.recommendations("Series", "1399") == [("Series", "1"), ("Series", "2")]
    assert transport.calls[0][0] == "/3/tv/1399/recommendations"


def test_a_collection_in_release_order_unreleased_last():
    api, _ = client({"/3/collection/10": {"parts": [
        {"id": 3, "release_date": "2005-05-19"}, {"id": 9, "release_date": ""}, {"id": 1, "release_date": "1977-05-25"},
        {"id": 2, "release_date": "1980-05-20"}]}})
    assert api.collection("10") == [("1", "1977-05-25"), ("2", "1980-05-20"), ("3", "2005-05-19"), ("9", "")]


def test_a_collection_with_its_name():
    api, transport = client({"/3/collection/10": {"name": "La guerra de las galaxias - Colección", "parts": [
        {"id": 2, "release_date": "1980-05-20"}, {"id": 1, "release_date": "1977-05-25"}]}})
    assert api.collection_info("10") == ("La guerra de las galaxias - Colección",
                                         [("1", "1977-05-25"), ("2", "1980-05-20")])
    assert len(transport.calls) == 1


def test_a_series_next_episode_or_none():
    api, _ = client({"/3/tv/5": {"next_episode_to_air": {"air_date": "2026-12-04", "season_number": 2,
                                                          "episode_number": 7, "name": "Episodio 7"}},
                     "/3/tv/6": {"status": "Ended", "next_episode_to_air": None},
                     "/3/tv/7": {"next_episode_to_air": {"air_date": None, "season_number": 3}}})
    assert api.next_episode("5") == ("2026-12-04", 2, 7)
    assert api.next_episode("6") is None
    assert api.next_episode("7") is None  # announced without a date: nothing to say yet


def test_errors_never_show_the_key():
    api, _ = client({"/3/trending/all/week": 401})
    with pytest.raises(tmdb.TmdbError) as error:
        api.trending()
    assert "401" in str(error.value) and KEY not in str(error.value)
    assert api.requests == 1


def test_people_search_keeps_named_people_with_what_they_are_known_for():
    api, transport = client({"/3/search/person": {"results": [
        {"id": 11, "name": "Marta Solís", "known_for_department": "Acting", "gender": 1,
         "profile_path": "/marta.jpg", "popularity": 12.5},
        {"id": 12, "name": "Mario Ibarra", "known_for_department": "Directing", "gender": 2,
         "profile_path": None, "popularity": 3.1},
        {"id": 13, "name": ""},  # nameless: left out
        {"name": "No id"},
    ]}})
    found = api.search_people("mar")
    path, query, _ = transport.calls[0]
    assert path == "/3/search/person"
    assert query == {"api_key": KEY, "language": "es-ES", "query": "mar", "include_adult": "false"}
    assert [person["id"] for person in found] == ["11", "12"]
    assert found[0] == {"id": "11", "name": "Marta Solís", "department": "Acting", "gender": 1,
                        "photo": "/marta.jpg", "popularity": 12.5}
    assert found[1]["photo"] == ""
    assert tmdb.image_url(found[0]["photo"]) == "https://image.tmdb.org/t/p/w185/marta.jpg"
    assert tmdb.image_url(found[1]["photo"]) == ""


def test_a_person_comes_with_credits_and_translations_in_one_request():
    answer = {"id": 11, "name": "Marta Solís", "movie_credits": {"cast": [], "crew": []},
              "tv_credits": {"cast": [], "crew": []}, "translations": {"translations": []}}
    api, transport = client({"/3/person/11": answer})
    assert api.person("11") == answer
    path, query, _ = transport.calls[0]
    assert path == "/3/person/11" and api.requests == 1
    assert query["append_to_response"] == "movie_credits,tv_credits,translations"
    assert query["language"] == "es-ES"


class VideosByLanguage(FakeTransport):
    """TMDb's videos answer only in the language asked for."""

    def __call__(self, target, headers):
        path, _, query = target.partition("?")
        params = dict(urllib.parse.parse_qsl(query))
        self.calls.append((path, params, headers))
        results = self.answers.get((path, params.get("language")), [])
        return 200, json.dumps({"id": 1, "results": results}).encode("utf-8")


def video(key, kind="Trailer", site="YouTube", official=True, language="es"):
    return {"key": key, "type": kind, "site": site, "official": official, "iso_639_1": language}


def test_a_spanish_trailer_needs_one_request():
    transport = VideosByLanguage({("/3/movie/603/videos", "es-ES"): [video("teaser-es", "Teaser"),
                                                                     video("trailer-es")]})
    api = tmdb.Client(KEY, transport=transport)
    assert api.trailer("Movie", "603") == "trailer-es"
    assert [call[0] for call in transport.calls] == ["/3/movie/603/videos"]


def test_without_a_spanish_trailer_the_english_one_comes_from_a_second_request():
    transport = VideosByLanguage({("/3/tv/1399/videos", "es-ES"): [video("clip", "Clip")],
                                  ("/3/tv/1399/videos", "en-US"): [video("teaser-en", "Teaser", language="en")]})
    api = tmdb.Client(KEY, transport=transport)
    assert api.trailer("Series", "1399") == "teaser-en"
    assert [(call[0], call[1]["language"]) for call in transport.calls] == [
        ("/3/tv/1399/videos", "es-ES"), ("/3/tv/1399/videos", "en-US")]
    assert tmdb.Client(KEY, transport=VideosByLanguage({})).trailer("Movie", "1") is None


def test_the_trailer_picked_is_on_youtube_a_trailer_before_a_teaser_and_official_first():
    assert tmdb.pick_trailer([video("vimeo", site="Vimeo"), video("unofficial", official=False),
                              video("teaser", "Teaser"), video("official")]) == "official"
    assert tmdb.pick_trailer([video("teaser", "Teaser"), video("featurette", "Featurette")]) == "teaser"
    assert tmdb.pick_trailer([video("", "Trailer"), video("clip", "Clip")]) is None
    assert tmdb.pick_trailer(None) is None


def test_ajustes_checks_a_typed_key_without_a_language():
    api, transport = client({"/3/authentication": {"success": True}})
    assert api.check_key() is True
    path, query, _ = transport.calls[0]
    assert path == "/3/authentication" and query == {"api_key": KEY}
    refused, _ = client({"/3/authentication": 401})
    assert refused.check_key() is False
    down, _ = client({"/3/authentication": 503})
    with pytest.raises(tmdb.TmdbError):
        down.check_key()


def test_buscar_finds_titles_by_name_in_spanish():
    api, transport = client({
        "/3/search/movie": {"results": [{"id": 137, "title": "Atrapado en el tiempo", "original_title": "Groundhog Day",
                                         "release_date": "1993-02-11", "vote_count": 7000},
                                        {"id": 5, "title": "Sin fecha", "release_date": ""}, {"title": "no id"}]},
        "/3/search/multi": {"results": [{"id": 1622, "media_type": "tv", "name": "Supernatural",
                                         "original_name": "Supernatural", "first_air_date": "2005-09-13",
                                         "vote_count": 9000},
                                        {"id": 31, "media_type": "person", "name": "Tom Hanks"}]},
        "/3/movie/137/external_ids": {"imdb_id": "tt0107048"},
        "/3/tv/9/external_ids": {"imdb_id": None},
    })
    assert api.search_titles("Movie", "Groundhog Day") == [
        {"id": "137", "kind": "Movie", "title": "Atrapado en el tiempo", "original": "Groundhog Day", "year": 1993,
         "votes": 7000},
        {"id": "5", "kind": "Movie", "title": "Sin fecha", "original": "", "year": None, "votes": 0}]
    assert transport.calls[0][1]["query"] == "Groundhog Day" and transport.calls[0][1]["include_adult"] == "false"
    assert api.search_multi("supernatural") == [
        {"id": "1622", "kind": "Series", "title": "Supernatural", "original": "Supernatural", "year": 2005,
         "votes": 9000}]  # people are left out
    assert api.imdb_id("Movie", "137") == "tt0107048" and api.imdb_id("Series", "9") is None
    assert "language" not in transport.calls[-1][1]
