"""The Trakt client, the device login, the account file and the request bodies, with a fake
transport and answers shaped as Trakt's API document shows them, ids made up."""

import json
import os

import pytest

from kodyfin import trakt

CLIENT_ID = "c" * 64  # made up: a client id's shape
TOKEN = "a" * 64


class FakeTransport(object):
    """Answers by (method, path): a dict or list is a 200 (201 for a POST), an int a bare status,
    a tuple (status, body[, headers]). Each request is logged as (method, host, path, query,
    headers, body)."""

    def __init__(self, answers):
        self.answers = answers
        self.calls = []

    def __call__(self, method, host, target, headers, body):
        path, _, query = target.partition("?")
        self.calls.append((method, host, path, query, headers, json.loads(body) if body else None))
        answer = self.answers.get((method, path))
        if callable(answer):
            answer = answer(len([call for call in self.calls if call[2] == path]))
        if isinstance(answer, int):
            return answer, {}, b""
        if isinstance(answer, tuple):
            status, data = answer[0], answer[1]
            headers_out = answer[2] if len(answer) > 2 else {}
            return status, headers_out, json.dumps(data).encode("utf-8") if data is not None else b""
        return (201 if method == "POST" else 200), {}, json.dumps(answer if answer is not None else {}).encode("utf-8")


class Clock(object):
    def __init__(self):
        self.now = 1000.0
        self.slept = []

    def __call__(self):
        return self.now

    def sleep(self, seconds):
        self.slept.append(round(seconds, 3))
        self.now += seconds


def client(answers, token=TOKEN):
    transport, clock = FakeTransport(answers), Clock()
    api = trakt.Client(CLIENT_ID, token, version="0.1.0", transport=transport, clock=clock, sleep=clock.sleep)
    return api, transport, clock


# ----- requests -------------------------------------------------------------------------------------

def test_every_request_names_the_app_and_the_version_and_the_account_only_where_it_belongs():
    api, transport, _ = client({("GET", "/users/settings"): {"user": {"username": "someone"}},
                                ("POST", "/oauth/device/code"): {"device_code": "d", "user_code": "U"}})
    api.settings()
    api.device_code()
    method, host, path, _, headers, _ = transport.calls[0]
    assert (method, host, path) == ("GET", "api.trakt.tv", "/users/settings")
    assert headers["trakt-api-key"] == CLIENT_ID and headers["trakt-api-version"] == "2"
    assert headers["User-Agent"] == "kodyfin/0.1.0" and headers["Content-Type"] == "application/json"
    assert headers["Authorization"] == "Bearer " + TOKEN
    method, host, path, _, headers, body = transport.calls[1]
    assert (method, host, path) == ("POST", "auth.trakt.tv", "/oauth/device/code")
    assert "Authorization" not in headers
    assert body == {"client_id": CLIENT_ID}


def test_writes_go_a_second_apart_and_reads_wait_for_nothing():
    api, _, clock = client({("POST", "/sync/ratings"): {"added": {}}, ("GET", "/sync/last_activities"): {}})
    api.add_ratings({"movies": []})
    api.last_activities()
    clock.now += 0.3
    api.add_ratings({"movies": []})
    assert clock.slept == [0.7]


def test_errors_say_whether_to_try_again_and_never_carry_the_token_or_the_client_id():
    limit = '{"name":"AUTHED_API_POST_LIMIT","period":1,"limit":1,"remaining":0}'
    api, _, _ = client({("POST", "/sync/history"): (429, None, {"Retry-After": "30", "X-Ratelimit": limit}),
                        ("GET", "/users/settings"): 401, ("POST", "/sync/ratings"): 502,
                        ("POST", "/sync/ratings/remove"): 404})
    with pytest.raises(trakt.TraktError) as busy:
        api.add_history({})
    assert busy.value.status == 429 and busy.value.retry_after == 30 and busy.value.temporary
    assert busy.value.limit == limit  # for the log, as Trakt asks
    with pytest.raises(trakt.TraktError) as gone:
        api.settings()
    assert gone.value.signed_out and not gone.value.temporary
    with pytest.raises(trakt.TraktError) as down:
        api.add_ratings({})
    assert down.value.temporary and down.value.retry_after is None
    with pytest.raises(trakt.TraktError) as missing:
        api.remove_ratings({})
    assert not missing.value.temporary
    for error in (busy.value, gone.value, down.value, missing.value):
        assert TOKEN not in str(error) and CLIENT_ID not in str(error)


def test_a_scrobble_tells_a_play_added_a_duplicate_and_a_progress_too_small():
    answers = {("POST", "/scrobble/stop"): {"id": 3373536620, "action": "scrobble", "progress": 99.9},
               ("POST", "/scrobble/start"): (409, {"watched_at": "2026-11-29T18:21:00.000Z",
                                                   "expires_at": "2026-11-29T19:21:00.000Z"}),
               ("POST", "/scrobble/pause"): 422}
    api, transport, _ = client(answers)
    assert api.scrobble("stop", {"progress": 99.9})["action"] == "scrobble"
    assert api.scrobble("start", {"progress": 5})["action"] == "duplicate"
    assert api.scrobble("pause", {"progress": 0.5}) is None
    assert [call[2] for call in transport.calls] == ["/scrobble/stop", "/scrobble/start", "/scrobble/pause"]


def test_the_history_and_the_watched_episodes_come_in_pages_and_one_episodes_history_alone():
    entry = {"id": 1, "watched_at": "2026-11-18T11:06:40.000Z", "action": "watch", "type": "episode",
             "episode": {"season": 1, "number": 1, "ids": {"trakt": 16, "tvdb": 349232}},
             "show": {"title": "Show", "ids": {"trakt": 1, "tvdb": 81189}}}

    def pages(count):
        return 200, [entry] * (trakt.PAGE if count < 2 else 3), {"X-Pagination-Page-Count": "2"}

    api, transport, _ = client({("GET", "/sync/history/episodes"): pages, ("GET", "/sync/history/episodes/16"): [entry],
                                ("GET", "/sync/watched/episodes"): [{"last_watched_at": "x", "episode": {}}]})
    assert len(api.history()) == trakt.PAGE + 3
    assert api.history(item_id=16) == [entry]
    assert len(api.watched_episodes()) == 1
    queries = [call[3] for call in transport.calls]
    assert queries[:2] == ["page=1&limit=250", "page=2&limit=250"] and queries[2] == "page=1&limit=1"
    api, transport, _ = client({("GET", "/sync/history/episodes"): [entry]})
    api.history(start_at="2026-11-17T11:06:40.000Z")
    assert transport.calls[0][3].startswith("start_at=2026-11-17T11")


def test_ratings_come_in_pages_until_the_last():
    page = [{"rating": 8, "rated_at": "2026-01-02T10:00:00.000Z", "type": "movie",
             "movie": {"title": "Film", "year": 2020, "ids": {"trakt": 1, "tmdb": 9001}}}]

    def pages(count):
        return 200, page * (trakt.PAGE if count < 3 else 1), {"X-Pagination-Page-Count": "3"}

    api, transport, _ = client({("GET", "/sync/ratings/movies"): pages})
    assert len(api.ratings("movies")) == 2 * trakt.PAGE + 1
    assert [call[3] for call in transport.calls] == ["page={}&limit={}".format(n, trakt.PAGE) for n in (1, 2, 3)]
    # Without the pages header, a short page is the last
    api, transport, _ = client({("GET", "/sync/ratings/shows"): page})
    assert len(api.ratings("shows")) == 1 and len(transport.calls) == 1


# ----- the device login ------------------------------------------------------------------------------

CODE = {"device_code": "d" * 40, "user_code": "5E8D2C41", "verification_url": "https://auth.trakt.tv/activate",
        "expires_in": 600, "interval": 5}
GRANTED = {"access_token": TOKEN, "token_type": "bearer", "expires_in": 604800, "refresh_token": "r" * 64,
           "scope": "public", "created_at": 1795000000}


def run_login(token_answers, code=CODE, cancel_after=None):
    answers = {("POST", "/oauth/device/code"): code,
               ("POST", "/oauth/device/token"): lambda count: token_answers[min(count, len(token_answers)) - 1]}
    api, transport, clock = client(answers, token="")
    shown, waits = [], []

    def wait(seconds):
        waits.append(seconds)
        clock.now += seconds
        return False

    def cancelled():
        return cancel_after is not None and len(waits) > cancel_after

    answer = trakt.login(api, shown.append, wait, cancelled, clock=clock)
    return answer, shown, waits, transport


def test_the_login_shows_the_code_and_polls_at_trakts_pace_until_approved():
    answer, shown, waits, transport = run_login([400, 400, (429, None), 400, (200, GRANTED)])
    assert answer == GRANTED
    assert shown[0].user_code == "5E8D2C41" and shown[0].verification_url == "https://auth.trakt.tv/activate"
    assert waits == [5, 5, 5, 6, 6]  # slower after Trakt's "slow down"
    polls = [call for call in transport.calls if call[2] == "/oauth/device/token"]
    assert polls[0][1] == "auth.trakt.tv" and polls[0][5] == {"code": "d" * 40, "client_id": CLIENT_ID}


def test_every_oauth_route_takes_the_client_id_alone_on_trakts_auth_host():
    _, _, _, transport = run_login([(200, GRANTED)])
    api, more, _ = client({("POST", "/oauth/token"): GRANTED, ("POST", "/oauth/revoke"): {}})
    api.refresh("r" * 64)
    api.revoke()
    calls = transport.calls + more.calls
    assert {call[1] for call in calls} == {"auth.trakt.tv"}
    bodies = {call[2]: call[5] for call in calls}
    assert bodies["/oauth/device/code"] == {"client_id": CLIENT_ID}
    assert bodies["/oauth/device/token"] == {"code": "d" * 40, "client_id": CLIENT_ID}
    assert bodies["/oauth/token"] == {"client_id": CLIENT_ID, "refresh_token": "r" * 64,
                                      "redirect_uri": "urn:ietf:wg:oauth:2.0:oob", "grant_type": "refresh_token"}
    assert bodies["/oauth/revoke"] == {"client_id": CLIENT_ID, "token": TOKEN}
    assert all("Authorization" not in call[4] for call in calls)


@pytest.mark.parametrize("status,reason", [(410, "expired"), (418, "denied"), (409, "used"), (404, "invalid"),
                                           (403, "refused")])
def test_a_code_trakt_turns_down_ends_the_login_with_its_reason(status, reason):
    with pytest.raises(trakt.LoginError) as stopped:
        run_login([400, status])
    assert stopped.value.reason == reason


def test_a_login_ends_cleanly_when_cancelled_when_the_code_runs_out_or_trakt_refuses_the_app():
    answer, _, waits, _ = run_login([400], cancel_after=2)
    assert answer is None and len(waits) == 3
    with pytest.raises(trakt.LoginError) as late:
        run_login([400], code=dict(CODE, expires_in=12))
    assert late.value.reason == "expired"
    with pytest.raises(trakt.LoginError) as refused:
        run_login([400], code=403)  # Trakt does not know the client id
    assert refused.value.reason == "refused"


def test_trakt_out_of_reach_while_polling_is_waited_out_but_not_before_the_code():
    answer, _, _, _ = run_login([400, 503, (200, GRANTED)])
    assert answer == GRANTED

    def offline(method, host, target, headers, body):
        raise trakt.TraktError("POST /oauth/device/code: timed out")

    api = trakt.Client(CLIENT_ID, transport=offline)
    with pytest.raises(trakt.LoginError) as stopped:
        trakt.login(api, lambda code: None, lambda seconds: False, lambda: False)
    assert stopped.value.reason == "unreachable"


# ----- the account file ----------------------------------------------------------------------------------

SETTINGS = {"user": {"username": "someone", "name": "Some One", "ids": {"slug": "someone"}, "vip": False}}


def test_an_account_keeps_the_token_until_when_it_lasts_and_the_name_ajustes_shows(tmp_path):
    folder = str(tmp_path / "trakt")
    account = trakt.new_account(GRANTED, SETTINGS, now=1795000100)
    assert account["expires_at"] == 1795000000 + 604800 and account["refresh_token"] == "r" * 64
    assert trakt.name_of(account) == "Some One" and account["connected_at"] == 1795000100
    assert not trakt.connected(folder)
    trakt.write_account(folder, account)
    assert trakt.read_account(folder) == account and trakt.connected(folder)
    assert not trakt.refresh_due(account, now=1795000000 + 4 * 86400)
    assert trakt.refresh_due(account, now=1795000000 + 6 * 86400)
    renewed = trakt.refreshed(account, dict(GRANTED, access_token="b" * 64, created_at=1795500000), now=1795500000)
    assert renewed["access_token"] == "b" * 64 and renewed["session"] == account["session"]
    trakt.write_account(folder, dict(account, lost=True))
    assert trakt.read_account(folder)["lost"] and not trakt.connected(folder)
    trakt.forget_account(folder)
    assert trakt.read_account(folder) is None


def test_an_account_without_a_name_goes_by_its_username():
    account = trakt.new_account(GRANTED, {"user": {"username": "someone", "name": ""}})
    assert trakt.name_of(account) == "someone"


# ----- what Trakt knows a title by ---------------------------------------------------------------------

MOVIE = {"Id": "m1", "Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024,
         "ProviderIds": {"Tmdb": "900001", "Imdb": "tt9000001"}}
SERIES = {"Id": "s1", "Type": "Series", "Name": "Orilla Norte", "ProductionYear": 2019,
          "ProviderIds": {"tvdb": "800001", "Tmdb": "700001", "Imdb": "tt8000001"}}
EPISODE = {"Id": "e1", "Type": "Episode", "SeriesId": "s1", "ParentIndexNumber": 2, "IndexNumber": 7,
           "ProviderIds": {"Tvdb": "9990001"}}


def test_ids_come_from_jellyfins_provider_ids_whatever_their_case():
    assert trakt.ids_of(MOVIE) == {"tmdb": 900001, "imdb": "tt9000001"}
    assert trakt.ids_of(SERIES) == {"tmdb": 700001, "imdb": "tt8000001", "tvdb": 800001}
    assert trakt.ids_of({"ProviderIds": {"Tmdb": "0", "Imdb": "nm123", "Tvdb": ""}}) == {}


ANIME = dict(SERIES, DisplayOrder="absolute")  # numbered 1 to N, not as Trakt numbers it
BARE = dict(EPISODE, ProviderIds={})  # an episode without ids of its own


def test_a_film_goes_by_its_ids_and_an_episode_by_its_own_ids_with_its_shows_and_numbers():
    assert trakt.media(MOVIE) == {"movie": {"title": "Hielo Fino", "year": 2024,
                                            "ids": {"tmdb": 900001, "imdb": "tt9000001"}}}
    episode = trakt.media(EPISODE, SERIES)
    assert episode == {"show": {"title": "Orilla Norte", "year": 2019,
                                "ids": {"tmdb": 700001, "imdb": "tt8000001", "tvdb": 800001}},
                       "episode": {"season": 2, "number": 7, "ids": {"tvdb": 9990001}, "aired": True}}
    assert trakt.kind_of(episode) == "episode" and trakt.kind_of(trakt.media(MOVIE)) == "movie"
    double = trakt.media(dict(EPISODE, IndexNumberEnd=8), SERIES)
    assert double["episode"]["number_end"] == 8
    assert trakt.media(EPISODE) is None  # no series known
    assert trakt.media(dict(EPISODE, IndexNumber=None), SERIES) is None
    assert trakt.media(dict(MOVIE, ProviderIds={})) is None
    assert trakt.media(SERIES) is None


def test_numbers_alone_stand_for_an_episode_only_in_the_aired_order():
    assert trakt.aired_order(SERIES) and trakt.aired_order(dict(SERIES, DisplayOrder="Aired"))
    assert not trakt.aired_order(ANIME) and not trakt.aired_order(dict(SERIES, DisplayOrder="dvd"))
    assert trakt.media(BARE, SERIES)["episode"] == {"season": 2, "number": 7, "aired": True}
    assert trakt.media(BARE, ANIME) is None  # absolute numbers and no ids: Trakt could not know it
    assert trakt.media(EPISODE, ANIME)["episode"] == {"season": 2, "number": 7, "ids": {"tvdb": 9990001}}


def test_keys_file_a_title_under_each_of_its_ids():
    assert trakt.keys_of(trakt.media(MOVIE)) == ["movie:tmdb:900001", "movie:imdb:tt9000001"]
    assert trakt.keys_of(trakt.media(EPISODE, SERIES)) == [
        "episode:tmdb:700001:2:7", "episode:tvdb:800001:2:7", "episode:imdb:tt8000001:2:7", "ep:tvdb:9990001"]
    assert trakt.episode_keys({"trakt": 4, "tvdb": 349232, "imdb": "", "tmdb": 62085}) == [
        "ep:tvdb:349232", "ep:tmdb:62085"]


# ----- the bodies ---------------------------------------------------------------------------------------

def test_a_scrobble_carries_the_episodes_own_ids_else_its_show_and_numbers_and_the_progress():
    body = trakt.scrobble_body(trakt.media(dict(EPISODE, IndexNumberEnd=8), SERIES), 41.23456)
    assert body == {"episode": {"ids": {"tvdb": 9990001}}, "progress": 41.23}
    body = trakt.scrobble_body(trakt.media(BARE, SERIES), 50)
    assert body["episode"] == {"season": 2, "number": 7} and body["show"]["ids"]["tvdb"] == 800001
    assert trakt.scrobble_body(trakt.media(MOVIE), 100.4)["progress"] == 100.0


def test_the_history_sends_episodes_by_their_ids_and_by_show_and_number_only_in_the_aired_order():
    one = trakt.media(EPISODE, SERIES)
    two = trakt.media(dict(BARE, ParentIndexNumber=3, IndexNumber=1, IndexNumberEnd=2), SERIES)
    three = trakt.media(dict(EPISODE, IndexNumber=9, IndexNumberEnd=10), SERIES)  # a double with its own ids
    anime = trakt.media(dict(EPISODE, IndexNumberEnd=8), ANIME)
    body = trakt.history_body([(trakt.media(MOVIE), 1795000000), (one, 1795000600), (two, 1795001200),
                               (three, 1795001800), (anime, 1795002400)])
    assert body["movies"] == [{"title": "Hielo Fino", "year": 2024, "ids": {"tmdb": 900001, "imdb": "tt9000001"},
                               "watched_at": "2026-11-18T11:06:40.000Z"}]
    assert body["episodes"] == [{"ids": {"tvdb": 9990001}, "watched_at": "2026-11-18T11:16:40.000Z"},
                                {"ids": {"tvdb": 9990001}, "watched_at": "2026-11-18T11:36:40.000Z"},
                                {"ids": {"tvdb": 9990001}, "watched_at": "2026-11-18T11:46:40.000Z"}]
    [show] = body["shows"]  # the anime's second half is left out: its number is not Trakt's
    assert show["ids"]["tvdb"] == 800001
    assert show["seasons"] == [
        {"number": 3, "episodes": [{"number": 1, "watched_at": "2026-11-18T11:26:40.000Z"},
                                   {"number": 2, "watched_at": "2026-11-18T11:26:40.000Z"}]},
        {"number": 2, "episodes": [{"number": 10, "watched_at": "2026-11-18T11:36:40.000Z"}]}]


def test_a_rating_and_its_removal():
    kind, title = trakt.rating_target(MOVIE)
    assert kind == "movies"
    assert trakt.rating_body(kind, title, 10, 1795000000) == {"movies": [
        {"title": "Hielo Fino", "year": 2024, "ids": {"tmdb": 900001, "imdb": "tt9000001"}, "rating": 10,
         "rated_at": "2026-11-18T11:06:40.000Z"}]}
    assert trakt.rating_body("shows", trakt.rating_target(SERIES)[1]) == {"shows": [
        {"title": "Orilla Norte", "year": 2019, "ids": {"tmdb": 700001, "imdb": "tt8000001", "tvdb": 800001}}]}
    assert trakt.rating_target(EPISODE) is None


def test_the_three_buttons_are_3_7_and_10_and_trakts_scale_reads_back_as_nuvio_arc_reads_it():
    assert [trakt.rating_value(choice) for choice in ("dislike", "like", "love", "meh")] == [3, 7, 10, None]
    assert [trakt.choice_of(rating) for rating in (1, 4, 5, 6, 8, 9, 10, None)] == [
        "dislike", "dislike", None, "like", "like", "love", "love", None]


def test_a_rating_waits_in_the_outbox_only_while_an_account_is_connected(tmp_path):
    folder = str(tmp_path / "trakt")
    assert not trakt.queue_rating(folder, MOVIE, "love")
    assert trakt.pending_ratings(folder) == []
    trakt.write_account(folder, trakt.new_account(GRANTED, SETTINGS))
    assert trakt.queue_rating(folder, MOVIE, "love", now=1795000000.5)
    assert trakt.queue_rating(folder, SERIES, None, now=1795000001)  # taken back
    assert not trakt.queue_rating(folder, EPISODE, "like")  # a film or a series only
    assert not trakt.queue_rating(folder, MOVIE, "meh")
    jobs = trakt.pending_ratings(folder)
    assert [job["rating"] for _, job in jobs] == [10, None]
    assert jobs[0][1]["kind"] == "movies" and jobs[0][1]["title"]["ids"]["tmdb"] == 900001
    assert jobs[1][1]["kind"] == "shows" and jobs[0][1]["at"] == 1795000000
    with open(os.path.join(folder, trakt.OUTBOX, "9999999999999-broken.json"), "w") as broken:
        broken.write("{not json")
    assert trakt.pending_ratings(folder)[-1][1] is None


def test_ya_la_he_visto_waits_in_the_outbox_beside_the_ratings(tmp_path):
    folder = str(tmp_path / "trakt")
    assert not trakt.queue_seen(folder, "Movie", "900901")  # no account: nothing to send it to
    trakt.write_account(folder, trakt.new_account(GRANTED, SETTINGS))
    assert trakt.queue_seen(folder, "Movie", "900901", "Río inventado", 2024, now=1795000000)
    assert trakt.queue_seen(folder, "Series", "900902", "Costa inventada", "2019", now=1795000001)
    assert not trakt.queue_seen(folder, "Movie", "not-an-id")
    assert trakt.queue_rating(folder, MOVIE, "love", now=1795000002)
    assert [(job["media"], job["tmdb"], job["year"]) for _, job in trakt.pending_seen(folder)] == [
        ("Movie", "900901", 2024), ("Series", "900902", 2019)]
    assert [job["rating"] for _, job in trakt.pending_ratings(folder)] == [10]  # each its own
    # A whole series: its show with when it was watched and no seasons, every episode (Trakt's document)
    assert trakt.seen_body("Series", "900902", "Costa inventada", 2019, 1795000001) == {"shows": [
        {"ids": {"tmdb": 900902}, "title": "Costa inventada", "year": 2019, "watched_at": "2026-11-18T11:06:41.000Z"}]}
    assert trakt.seen_body("Movie", "900901") == {"movies": [{"ids": {"tmdb": 900901}}]}
