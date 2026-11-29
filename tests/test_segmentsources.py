import urllib.parse

import pytest

from kodyfin import segmentsources as sources

EPISODE = {"Type": "Episode", "ParentIndexNumber": 1, "IndexNumber": 2, "RunTimeTicks": 14770590000,
           "ProviderIds": {"Tvdb": "1000002", "Imdb": "tt0000003", "Tmdb": "500002"}}
SERIES = {"ProviderIds": {"Tvdb": "100001", "Tmdb": "200001", "Imdb": "tt0000001"}}
MOVIE = {"Type": "Movie", "RunTimeTicks": 73800000000, "ProviderIds": {"Tmdb": "300002", "Imdb": "tt0000002"}}


def query(text):
    return dict(urllib.parse.parse_qsl(text))


def test_targets_from_jellyfin_items():
    episode = sources.target(EPISODE, SERIES)
    assert episode == sources.Target("episode", 100001, 200001, "tt0000001", 1000002, 1, 2, None, None, None, 1477.059)
    assert sources.target(EPISODE, SERIES, length=1480.5).length == 1480.5
    movie = sources.target(MOVIE)
    assert (movie.kind, movie.movie_tmdb, movie.movie_imdb, movie.length) == ("movie", 300002, "tt0000002", 7380.0)
    # Ids that are not ids
    odd = sources.target({"Type": "Episode", "ProviderIds": {"Tvdb": "abc", "Imdb": "nm123"}},
                         {"ProviderIds": {"Imdb": "tt12"}})
    assert (odd.episode_tvdb, odd.series_imdb) == (None, None)


def test_theintrodb_asks_by_tvdb_and_the_files_length():
    asked = query(sources.theintrodb_query(sources.target(EPISODE, SERIES)))
    assert asked == {"tvdb_id": "100001", "season": "1", "episode": "2", "tvdb_episode_id": "1000002",
                     "duration_ms": "1477059", "details": "true"}
    # Without TVDb, TMDb; then IMDb
    no_tvdb = sources.target(EPISODE, {"ProviderIds": {"Tmdb": "200001", "Imdb": "tt0000001"}})
    assert query(sources.theintrodb_query(no_tvdb))["tmdb_id"] == "200001"
    film = query(sources.theintrodb_query(sources.target(MOVIE)))
    assert film == {"tmdb_id": "300002", "duration_ms": "7380000", "details": "true"}
    assert sources.theintrodb_query(sources.target({"Type": "Episode"}, {})) is None


def test_introdb_asks_by_imdb():
    assert query(sources.introdb_query(sources.target(EPISODE, SERIES))) == {
        "imdb_id": "tt0000001", "season": "1", "episode": "2"}
    assert query(sources.introdb_query(sources.target(MOVIE))) == {"imdb_id": "tt0000002", "is_movie": "true"}
    special = dict(EPISODE, ParentIndexNumber=0)
    assert sources.introdb_query(sources.target(special, SERIES)) is None


def test_aniskip_asks_with_the_files_length():
    url = sources.aniskip_url(900001, 2, 1477.059)
    path, _, rest = url.partition("?")
    assert path == "https://api.aniskip.com/v2/skip-times/900001/2"
    pairs = urllib.parse.parse_qsl(rest)
    assert [value for key, value in pairs if key == "types"] == ["op", "ed", "mixed-op", "mixed-ed", "recap"]
    assert ("episodeLength", "1477.059") in pairs


@pytest.mark.parametrize("status,data,state", [
    (200, {"intro": [{"start_ms": 1, "end_ms": 20000}]}, "found"),
    (200, {"tvdb_id": 1, "type": "tv", "episodes": []}, "none"),  # the episode-list fallback
    (404, {"error": "no submissions for this media", "code": "no_submissions"}, "none"),
    (400, {"error": "season and episode must be provided together"}, "none"),
    (429, {"error": "Too Many Requests"}, "failed"),
    (500, {"error": "Failed to check usage limits. Please try again later."}, "failed"),
])
def test_answers_are_found_none_or_failed(monkeypatch, status, data, state):
    monkeypatch.setattr(sources, "_get", lambda url, timeout: (status, data))
    assert sources.theintrodb(sources.target(EPISODE, SERIES)).state == state


def test_an_unreachable_database_failed(monkeypatch):
    def down(url, timeout):
        raise OSError("timed out")
    monkeypatch.setattr(sources, "_get", down)
    assert sources.introdb(sources.target(EPISODE, SERIES)) == sources.Answer("failed", None)
    assert sources.aniskip(900001, 2, 1477.0) == sources.Answer("failed", None)


def test_answers_are_trimmed_for_the_cache(monkeypatch, fixture):
    monkeypatch.setattr(sources, "_get", lambda url, timeout: (200, fixture("segments/theintrodb_episode")))
    data = sources.theintrodb(sources.target(EPISODE, SERIES)).data
    assert data["group_duration_ms"] == 1477100
    assert data["intro"] == [{"start_ms": 121400, "end_ms": 208600, "submission_count": 3}]
    assert data["preview"] == []
    monkeypatch.setattr(sources, "_get", lambda url, timeout: (200, fixture("segments/introdb_episode")))
    data = sources.introdb(sources.target(EPISODE, SERIES)).data
    assert data == {"intro": {"start_ms": 120996, "end_ms": 211002}, "outro": {"start_ms": 1332998, "end_ms": 1423005}}
    monkeypatch.setattr(sources, "_get", lambda url, timeout: (200, fixture("segments/aniskip_episode")))
    data = sources.aniskip(900001, 2, 1477.059).data
    assert data["results"][0] == {"interval": {"startTime": 121.5, "endTime": 208.5}, "skipType": "op",
                                  "episodeLength": 1477.163}
    monkeypatch.setattr(sources, "_get", lambda url, timeout: (404, {"found": False, "results": []}))
    assert sources.aniskip(900001, 2, 1477.059).state == "none"


def test_fribbs_rows(fixture):
    rows = sources.anime_rows(fixture("segments/fribb_sample"))
    # Films, and entries without a MyAnimeList id, are left out
    assert [row[0] for row in rows] == [900001, 900002, 900003, 900004, 900005, 900006, 900007, 900009, 900010]
    assert rows[3] == [900004, 100003, 1, 12, 200003, 1, 12]
    assert rows[5] == [900006, 100006, None, 0, 200006, None, 0]


def test_anime_by_tvdb_or_tmdb_season(fixture):
    anime = sources.AnimeMap(sources.anime_rows(fixture("segments/fribb_sample")))
    assert anime.is_anime(tvdb=100001) and anime.is_anime(tmdb=200007) and not anime.is_anime(tvdb=5)
    assert anime.find(tvdb=100001, season=1, episode=2) == (900001, 2)
    assert anime.find(tvdb=100001, season=2, episode=5) == (900002, 5)
    # A season split in two cours: from the offset on, the second entry, counted from 1
    assert anime.find(tvdb=100003, season=1, episode=12) == (900003, 12)
    assert anime.find(tvdb=100003, season=1, episode=13) == (900004, 1)
    # By TMDb when TVDb does not know it
    assert anime.find(tvdb=999, tmdb=200007, season=3, episode=4) == (900007, 4)


def test_only_exact_mappings(fixture):
    anime = sources.AnimeMap(sources.anime_rows(fixture("segments/fribb_sample")))
    assert anime.find(tvdb=100001, season=3, episode=1) is None  # no entry for the season
    assert anime.find(tvdb=100003, season=0, episode=3) is None  # specials never
    assert anime.find(tvdb=100006, season=1, episode=1) is None  # an entry without its season...
    assert anime.find(tvdb=100006, episode=40, absolute=True) == (900006, 40)  # ...only in absolute order
    assert anime.find(tvdb=100009, season=1, episode=1) is None  # two entries could hold it
    assert anime.find(tvdb=100001, season=1, episode=0) is None
