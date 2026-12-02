"""service.kodyfin's Trakt side, run on the computer with stand-ins for Kodi's modules, a fake
Trakt, a fake Jellyfin and a fake server index: the session's token and backoff, the scrobbles'
stop, the ratings' outbox, the import from Trakt (marks at Trakt's date) and the catch-up, which
never sends what Trakt already has, nor what the import brought."""

import importlib.util
import json
import sys
import time
import types
from pathlib import Path

import pytest

from kodyfin import trakt

ROOT = Path(__file__).resolve().parent.parent
SERVICE = ROOT / "addons" / "service.kodyfin" / "resources" / "lib" / "traktservice.py"
SETTINGS = {"trakt_client_id": "c" * 43, "server_url": "https://media.example.org", "trakt_sync": True}


@pytest.fixture
def service(monkeypatch):
    """The module with Kodi's modules stood in for, the plugin's and service's settings in SETTINGS."""
    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
    xbmc.logged = []
    xbmc.log = lambda message, level=1: xbmc.logged.append(message)

    class Monitor(object):
        def abortRequested(self):
            return False
    xbmc.Monitor = Monitor
    xbmcaddon = types.ModuleType("xbmcaddon")

    class Addon(object):
        def __init__(self, addon_id=None):
            pass

        def getSetting(self, key):
            return str(SETTINGS.get(key, ""))

        def getSettingBool(self, key):
            return bool(SETTINGS.get(key))
    xbmcaddon.Addon = Addon
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: path
    for name, module in (("xbmc", xbmc), ("xbmcaddon", xbmcaddon), ("xbmcvfs", xbmcvfs)):
        monkeypatch.setitem(sys.modules, name, module)
    spec = importlib.util.spec_from_file_location("traktservice_under_test", SERVICE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.xbmc_log = xbmc.logged
    return module


class FakeTrakt(object):
    """Trakt as the session's client sees it: what it holds, and every request made."""

    def __init__(self):
        self.calls = []
        self.movies, self.shows = [], []  # its watched lists
        self.activities = {"movies": {"watched_at": "a", "rated_at": "r"}, "episodes": {"watched_at": "a"},
                           "shows": {"rated_at": "r"}}
        self.fail = {}  # method -> TraktError to raise
        self.ratings_held = {"movies": [], "shows": []}
        self.episodes = []  # its watched episodes, by their own ids
        self.plays = []  # its history of episodes
        self.coming = []  # its calendar of the account's shows (Próximamente)

    def __call__(self, client_id, access_token="", version="", timeout=15):
        self.token = access_token
        return self

    def close(self):
        pass

    def _call(self, name, *args):
        self.calls.append((name,) + args)
        if name in self.fail:
            raise self.fail.pop(name)

    def last_activities(self):
        self._call("last_activities")
        return self.activities

    def watched(self, kind):
        self._call("watched", kind)
        return self.movies if kind == "movies" else self.shows

    def ratings(self, kind):
        self._call("ratings", kind)
        return self.ratings_held[kind]

    def watched_episodes(self):
        self._call("watched_episodes")
        return self.episodes

    def calendar(self, start_date, days):
        self._call("calendar", start_date, days)
        return self.coming

    def history(self, kind="episodes", item_id=None, start_at=None):
        self._call("history", item_id)
        if item_id is None:
            return self.plays
        return [entry for entry in self.plays if str(entry["episode"]["ids"].get("trakt")) == str(item_id)][:1]

    def add_history(self, body):
        self._call("add_history", body)
        # What Trakt then lists as watched, as its lists show it
        for movie in body.get("movies", []):
            self.movies.append({"last_watched_at": movie["watched_at"], "movie": movie})
        # Episodes sent by show and numbers: Trakt lists them by their own ids, which these lack, so
        # under made-up ones Jellyfin does not know; by their own ids: those
        for show in body.get("shows", []):
            for season in show.get("seasons") or ():  # a whole show (Ya la he visto) has none
                for episode in season["episodes"]:
                    self.episodes.append({"plays": 1, "last_watched_at": episode["watched_at"], "episode": {
                        "season": season["number"], "number": episode["number"],
                        "ids": {"trakt": 90000 + 100 * season["number"] + episode["number"]}}})
        for episode in body.get("episodes", []):
            self.episodes.append({"plays": 1, "last_watched_at": episode["watched_at"],
                                  "episode": {"ids": dict(episode["ids"], trakt=80000 + len(self.episodes))}})
        self.activities = dict(self.activities, episodes={"watched_at": "changed {}".format(len(self.episodes))})
        return {"added": {}, "not_found": {"movies": [], "shows": [], "episodes": []}}

    def scrobble(self, action, body):
        self._call("scrobble", action, body)
        return {"action": "scrobble" if action == "stop" and body["progress"] >= 80 else action}

    def add_ratings(self, body):
        self._call("add_ratings", body)
        return {}

    def remove_ratings(self, body):
        self._call("remove_ratings", body)
        return {}

    def refresh(self, refresh_token):
        self._call("refresh", refresh_token)
        return {"access_token": "new-" + refresh_token, "refresh_token": "next", "expires_in": 604800,
                "created_at": int(time.time()), "scope": "public"}


GRANTED = {"access_token": "a" * 40, "token_type": "bearer", "expires_in": 604800, "refresh_token": "r" * 40,
           "scope": "public"}
USER = {"user": {"username": "someone", "name": "Some One"}}


class FakeIndex(object):
    """The server index's look-up by ids: {(type, provider, id): [Jellyfin ids]}."""

    def __init__(self, rows=None):
        self.rows = rows or {}
        self.arrivals = {}  # {item id: when it last got something}

    def newest(self, item_ids):
        return max([self.arrivals.get(item_id, "") for item_id in item_ids] + [""])

    def by_ids(self, item_type, ids):
        found = []
        for name, value in ids.items():
            for item_id in self.rows.get((item_type, name, str(value)), ()):
                if item_id not in found:
                    found.append(item_id)
        return found

    def close(self):
        pass


@pytest.fixture
def connected(tmp_path, service, monkeypatch):
    folder = str(tmp_path / "trakt")
    trakt.write_account(folder, trakt.new_account(dict(GRANTED, created_at=int(time.time())), USER))
    fake = FakeTrakt()
    monkeypatch.setattr(service.trakt, "Client", fake)
    service.index = FakeIndex()
    monkeypatch.setattr(service.serverindex, "open_ready", lambda path, client=None: service.index)
    session = service.Session(folder)
    state = service.State(folder)
    return service, session, state, fake, folder


SERIES = {"Id": "s1", "Type": "Series", "Name": "Orilla Norte", "ProductionYear": 2019,
          "ProviderIds": {"Tvdb": "800001", "Tmdb": "700001"}}


def played(item_id, kind, when, **extra):
    item = {"Id": item_id, "Type": kind, "UserData": {"Played": True, "LastPlayedDate": when}}
    item.update(extra)
    return item


class FakeJellyfin(object):
    """Jellyfin's items in a store; set_played records each mark and plays it in the store."""
    base, user_id = "https://media.example.org", "u1"

    def __init__(self, items=None):
        if items is None:
            items = [played("m1", "Movie", "2026-11-01T20:00:00.0000000Z",
                            ProviderIds={"Tmdb": "900001"}, Name="Hielo Fino", ProductionYear=2024),
                     played("m2", "Movie", "2026-11-02T20:00:00.0000000Z",  # its copy in another library
                            ProviderIds={"Tmdb": "900001"}, Name="Hielo Fino", ProductionYear=2024)]
            items += [played("e{}".format(n), "Episode", "2026-11-1{}T21:00:00.0000000Z".format(n), SeriesId="s1",
                             ParentIndexNumber=1, IndexNumber=n, ProviderIds={"Tvdb": str(5000 + n)})
                      for n in range(1, 4)]
        self.store = {item["Id"]: item for item in [SERIES] + list(items)}
        self.asked, self.marked = [], []

    def played(self, kind, start, limit, since, fields):
        self.asked.append((kind, since, fields))
        found = [item for item in self.store.values()
                 if item.get("Type") == kind and (item.get("UserData") or {}).get("Played")]
        return found[start:start + limit]

    def items(self, ids, fields, image_types):
        return [self.store[item_id] for item_id in ids if item_id in self.store]

    def series_episodes(self, series_id):
        return [item for item in self.store.values() if item.get("Type") == "Episode" and item.get("SeriesId") == series_id]

    def set_played(self, item_id, played_it, date=None):
        self.marked.append((item_id, date))
        item = self.store[item_id]
        item["UserData"] = dict(item.get("UserData") or {}, Played=True, LastPlayedDate=date)


def test_the_catch_up_sends_jellyfins_plays_once_and_a_second_kodi_sends_nothing(connected, tmp_path):
    service, session, state, fake, folder = connected
    jellyfin = FakeJellyfin()
    assert service.daily(session, state, lambda: jellyfin, lambda: False)[0]
    sent = [call for call in fake.calls if call[0] == "add_history"]
    assert len(sent) == 1
    body = sent[0][1]
    assert [movie["ids"] for movie in body["movies"]] == [{"tmdb": 900001}]  # two copies, one play
    assert body["movies"][0]["watched_at"] == "2026-11-02T20:00:00.000Z"  # the newest
    assert [episode["ids"] for episode in body["episodes"]] == [{"tvdb": 5001}, {"tvdb": 5002}, {"tvdb": 5003}]
    assert jellyfin.asked[0] == ("Movie", None, "ProviderIds")  # the first one reads everything
    # The next day, on this device: from a day before the last one began, and nothing again
    assert service.daily(session, state, lambda: jellyfin, lambda: False)[0]
    assert len([call for call in fake.calls if call[0] == "add_history"]) == 1
    assert jellyfin.asked[-1][1] is not None
    # Another Kodi (the computer), connected to the same account with nothing of its own: it reads
    # Trakt's lists, which hold what the first one sent, and sends nothing either
    pc = str(tmp_path / "pc")
    trakt.write_account(pc, trakt.new_account(dict(GRANTED, created_at=int(time.time())), USER))
    fake.calls = []
    assert service.daily(service.Session(pc), service.State(pc), lambda: FakeJellyfin(), lambda: False)[0]
    assert "add_history" not in [call[0] for call in fake.calls]


def test_without_the_users_ok_the_daily_work_only_reads(connected, monkeypatch):
    service, session, state, fake, _ = connected
    monkeypatch.setitem(SETTINGS, "trakt_sync", False)
    jellyfin = FakeJellyfin()
    assert service.daily(session, state, lambda: jellyfin, lambda: False)[0]
    assert {call[0] for call in fake.calls} == {"last_activities", "watched", "watched_episodes", "ratings", "calendar"}
    assert jellyfin.marked == [] and jellyfin.asked == []
    # Read again only once Trakt's activities moved; the calendar once a day
    fake.calls = []
    assert service.daily(session, state, lambda: jellyfin, lambda: False)[0]
    assert [call[0] for call in fake.calls] == ["last_activities"]


def test_the_calendar_is_read_once_a_day_for_the_daily_rows(connected, monkeypatch):
    """Próximamente: the account's shows airing this month, from yesterday, read only; the daily rows get
    them as plain data (kodyfin.upcoming)."""
    service, session, state, fake, _ = connected
    monkeypatch.setitem(SETTINGS, "trakt_sync", False)
    fake.coming = [{"first_aired": "2026-12-08T20:00:00.000Z", "episode": {"season": 2, "number": 7},
                    "show": {"title": "Orilla Norte", "year": 2024, "ids": {"trakt": 1, "tmdb": 900301}}}]
    assert service.daily(session, state, lambda: FakeJellyfin(), lambda: False)[0]
    asked = [call for call in fake.calls if call[0] == "calendar"]
    yesterday = service.datetime.date.today() - service.datetime.timedelta(days=1)
    assert asked == [("calendar", yesterday.isoformat(), service.upcoming.CALENDAR_DAYS)]
    shows = service.rows_data(session.path)["calendar"]
    assert [(shown["tmdb"], shown["season"], shown["episode"]) for shown in shows] == [("900301", 2, 7)]
    # Not again today, whatever else is read
    fake.calls = []
    fake.activities = dict(fake.activities, movies={"watched_at": "moved", "rated_at": "r"})
    assert service.daily(session, state, lambda: FakeJellyfin(), lambda: False)[0]
    assert "calendar" not in [call[0] for call in fake.calls]


def test_the_daily_work_stops_where_kodi_asks_it_to(connected):
    service, session, state, fake, _ = connected
    asked = []
    assert not service.daily(session, state, lambda: FakeJellyfin(), lambda: asked.append(1) or len(asked) > 2)[0]
    assert [call[0] for call in fake.calls] == ["last_activities", "watched"]


def test_a_token_near_its_end_is_renewed_and_one_trakt_no_longer_takes_loses_the_account(connected):
    service, session, state, fake, folder = connected
    account = trakt.read_account(folder)
    trakt.write_account(folder, dict(account, expires_at=int(time.time()) + 3600))
    session.call("last_activities")
    assert fake.calls[0] == ("refresh", "r" * 40) and trakt.read_account(folder)["access_token"] == "new-" + "r" * 40
    assert trakt.read_account(folder)["session"] == account["session"]
    # Refused: Ajustes will ask to connect again, and nothing more goes to Trakt meanwhile
    trakt.write_account(folder, dict(trakt.read_account(folder), expires_at=int(time.time()) + 3600))
    fake.fail["refresh"] = trakt.TraktError("POST /oauth/token: HTTP 400", 400)
    with pytest.raises(trakt.TraktError):
        session.call("last_activities")
    assert trakt.read_account(folder)["lost"] and not session.connected()
    with pytest.raises(service.Unavailable):
        session.call("last_activities")


def test_after_a_failure_trakt_is_left_alone_for_as_long_as_it_asks(connected):
    service, session, state, fake, _ = connected
    fake.fail["last_activities"] = trakt.TraktError("GET /sync/last_activities: HTTP 429", 429, retry_after=30)
    with pytest.raises(trakt.TraktError):
        session.call("last_activities")
    assert 29 < session.retry_at - time.monotonic() <= 30
    with pytest.raises(service.Unavailable):
        session.call("last_activities")
    assert any("Retry-After 30 s" in line for line in service.xbmc_log)


def test_a_stop_past_80_percent_that_cannot_reach_trakt_waits_as_a_play(connected):
    service, session, state, fake, _ = connected
    live = service.Live(session, state)
    ref = trakt.media({"Type": "Movie", "Name": "Hielo Fino", "ProviderIds": {"Tmdb": "900001"}})
    fake.fail["scrobble"] = trakt.TraktError("POST /scrobble/stop: timed out")
    stop = service.traktsync.Event("stop", ref, 97.0, 1795000000, 1795006000)
    live.send(stop)
    assert state.waiting == [{"ref": ref, "at": 1795006000, "from": 1795000000}]
    session.retry_at = 0  # Trakt answers again
    assert live.catch_up_waiting()
    assert fake.calls[-1][0] == "add_history" and state.waiting == []
    assert state.ledger.covers(["movie:tmdb:900001"], 1795003000)
    # A stop that reaches Trakt goes in the ledger from its start to its end
    live.send(service.traktsync.Event("stop", ref, 99.0, 1796000000, 1796006000))
    assert state.ledger.covers(["movie:tmdb:900001"], 1796001000)


def test_ratings_go_from_the_outbox_and_a_rating_taken_back_only_if_kodyfin_gave_it(connected):
    service, session, state, fake, folder = connected
    live = service.Live(session, state)
    film = {"Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024, "ProviderIds": {"Tmdb": "900001"}}
    other = {"Type": "Movie", "Name": "Doce Lunas", "ProductionYear": 2023, "ProviderIds": {"Tmdb": "900002"}}
    trakt.queue_rating(folder, film, "love")
    trakt.queue_rating(folder, film, None)
    trakt.queue_rating(folder, other, None)  # rated on Trakt by the user, never by kodyfin
    while live.rate():
        pass
    names = [call[0] for call in fake.calls]
    assert names == ["add_ratings", "remove_ratings"]
    assert fake.calls[0][1]["movies"][0]["rating"] == 10
    assert trakt.pending_ratings(folder) == [] and state.rated == {}


def test_nothing_is_kept_for_another_account_or_once_disconnected(connected, tmp_path):
    service, session, state, fake, folder = connected
    assert state.bind(session.account())
    state.ledger.add("movie:tmdb:1", 100)
    state.save()
    assert json.loads((tmp_path / "trakt" / "state.json").read_text())["owner"] == "someone"
    trakt.write_account(folder, trakt.new_account(dict(GRANTED, created_at=int(time.time())),
                                                  {"user": {"username": "another"}}))
    assert state.bind(trakt.read_account(folder)) and state.ledger.data() == {}
    assert not state.bind(None)


def test_once_disconnected_nothing_is_written_again(connected, tmp_path):
    service, session, state, fake, folder = connected
    assert state.bind(session.account())
    trakt.forget_account(folder)  # Desconectar, while work that began before goes on
    state.ledger.add("movie:tmdb:1", 100)
    state.save()
    service.write_json(str(tmp_path / "trakt" / "watched.json"), {"movie:tmdb:1": 1})
    assert not (tmp_path / "trakt" / "state.json").exists()
    assert not (tmp_path / "trakt" / "watched.json").exists()
    assert service.daily(session, state, lambda: FakeJellyfin(), lambda: False) == (True, 0) and fake.calls == []


# ----- Trakt to Jellyfin -------------------------------------------------------------------------------

T0 = 1795000000


def trakt_date(when):
    return trakt.stamp(when)


def jellyfin_date(when):
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(when))


def unplayed(item_id, kind, **extra):
    item = {"Id": item_id, "Type": kind, "UserData": {"Played": False}}
    item.update(extra)
    return item


@pytest.fixture
def elsewhere(connected):
    """Trakt watched a film and two episodes elsewhere; Jellyfin has the film in two copies, one
    played before, and the episodes, one played before."""
    service, session, state, fake, folder = connected
    fake.movies = [{"plays": 1, "last_watched_at": trakt_date(T0),
                    "movie": {"title": "Hielo Fino", "year": 2024, "ids": {"trakt": 101, "tmdb": 900001}}}]
    show = {"title": "Orilla Norte", "year": 2019, "ids": {"trakt": 202, "tvdb": 800001, "tmdb": 700001}}
    fake.shows = [{"plays": 2, "last_watched_at": trakt_date(T0 + 60), "show": show}]
    for number, tvdb, when in ((1, 5001, T0), (2, 5002, T0 + 60)):
        episode = {"season": 1, "number": number, "ids": {"trakt": 40000 + tvdb, "tvdb": tvdb}}
        fake.episodes.append({"plays": 1, "last_watched_at": trakt_date(when), "episode": episode})
        fake.plays.append({"watched_at": trakt_date(when), "action": "watch", "type": "episode",
                           "episode": episode, "show": show})
    film = {"ProviderIds": {"Tmdb": "900001"}, "Name": "Hielo Fino", "ProductionYear": 2024}
    jellyfin = FakeJellyfin([
        unplayed("m1", "Movie", **film),
        played("m2", "Movie", jellyfin_date(T0 - 10 * 86400), **film),
        unplayed("e11", "Episode", SeriesId="s1", ParentIndexNumber=1, IndexNumber=1, ProviderIds={"Tvdb": "5001"}),
        played("e12", "Episode", jellyfin_date(T0 - 5 * 86400), SeriesId="s1", ParentIndexNumber=1, IndexNumber=2,
               ProviderIds={"Tvdb": "5002"})])
    service.index.rows = {("Movie", "tmdb", "900001"): ["m1", "m2"], ("Series", "tvdb", "800001"): ["s1"],
                          ("Series", "tmdb", "700001"): ["s1"]}
    return service, session, state, fake, jellyfin


def test_what_trakt_watched_elsewhere_is_marked_in_jellyfin_at_trakts_date_and_never_sent_back(elsewhere):
    service, session, state, fake, jellyfin = elsewhere
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 2)
    assert jellyfin.marked == [("m1", jellyfin_date(T0)), ("e11", jellyfin_date(T0))]
    assert ("history", None) in fake.calls  # the first import reads the whole history
    # The catch-up of the same look found them played, at Trakt's own dates: nothing went back
    assert [call for call in fake.calls if call[0] == "add_history"] == []
    assert state.ledger.covers(["movie:tmdb:900001"], T0)
    # Nothing more while Trakt's activities stay
    fake.calls, jellyfin.marked = [], []
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 0)
    assert jellyfin.marked == [] and "history" not in [call[0] for call in fake.calls]


def test_the_import_waits_for_a_whole_server_index(elsewhere, monkeypatch):
    service, session, state, fake, jellyfin = elsewhere
    monkeypatch.setattr(service.serverindex, "open_ready", lambda path, client=None: None)
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 0)
    assert jellyfin.marked == [] and state.pulled_at is None
    monkeypatch.setattr(service.serverindex, "open_ready", lambda path, client=None: service.index)
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 2)


def test_an_import_stopped_halfway_goes_on_at_the_next_look(elsewhere):
    service, session, state, fake, jellyfin = elsewhere
    asked = []
    # Kodi gets busy right after the first mark (the pause before the second one says stop)
    marks_before = lambda: len(jellyfin.marked) >= 1 and asked.append(1) is None
    assert service.daily(session, state, lambda: jellyfin, marks_before) == (False, 0)
    assert jellyfin.marked == [("m1", jellyfin_date(T0))] and state.pulled_at is None
    assert state.ledger.covers(["movie:tmdb:900001"], T0)  # kept at once
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 1)
    assert jellyfin.marked[-1] == ("e11", jellyfin_date(T0))


def test_what_trakt_watched_since_comes_with_its_show_from_one_episodes_history(elsewhere):
    service, session, state, fake, jellyfin = elsewhere
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 2)
    # Watched elsewhere since: 1x03, and Trakt's activities move
    episode = {"season": 1, "number": 3, "ids": {"trakt": 45003, "tvdb": 5003}}
    fake.episodes.append({"plays": 1, "last_watched_at": trakt_date(T0 + 86400), "episode": episode})
    fake.plays.append({"watched_at": trakt_date(T0 + 86400), "action": "watch", "type": "episode",
                       "episode": episode, "show": fake.plays[0]["show"]})
    fake.activities = dict(fake.activities, episodes={"watched_at": "later"})
    jellyfin.store["e13"] = unplayed("e13", "Episode", SeriesId="s1", ParentIndexNumber=1, IndexNumber=3,
                                     ProviderIds={"Tvdb": "5003"})
    fake.calls, jellyfin.marked = [], []
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 1)
    assert jellyfin.marked == [("e13", jellyfin_date(T0 + 86400))]
    assert [call for call in fake.calls if call[0] == "history"] == [("history", "45003")]
    assert [call for call in fake.calls if call[0] == "add_history"] == []


def test_what_the_server_lacked_is_marked_once_it_comes_though_trakt_did_not_move(elsewhere, monkeypatch):
    service, session, state, fake, jellyfin = elsewhere
    # 1x03 watched elsewhere the day it aired, before the server had it
    episode = {"season": 1, "number": 3, "ids": {"trakt": 45003, "tvdb": 5003}}
    fake.episodes.append({"plays": 1, "last_watched_at": trakt_date(T0 + 120), "episode": episode})
    fake.plays.append({"watched_at": trakt_date(T0 + 120), "action": "watch", "type": "episode",
                       "episode": episode, "show": fake.plays[0]["show"]})
    service.index.arrivals = {"s1": "2026-11-18T00:00:00.0000000Z"}
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 2)
    assert service.traktimport.waits(state.pulled)
    # The server gets it; Trakt's activities stay as they were
    jellyfin.store["e13"] = unplayed("e13", "Episode", SeriesId="s1", ParentIndexNumber=1, IndexNumber=3,
                                     ProviderIds={"Tvdb": "5003"})
    service.index.arrivals["s1"] = "2026-11-20T00:00:00.0000000Z"
    fake.calls, jellyfin.marked = [], []
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 1)
    assert jellyfin.marked == [("e13", jellyfin_date(T0 + 120))]
    assert [call[0] for call in fake.calls] == ["last_activities"]  # nothing more asked of Trakt, nothing sent
    assert not service.traktimport.waits(state.pulled) and state.ledger.covers(["ep:tvdb:5003"], T0 + 120)
    # Nothing waits any more: a look opens no index
    opened = []
    monkeypatch.setattr(service.serverindex, "open_ready", lambda path, client=None: opened.append(path) or service.index)
    assert service.daily(session, state, lambda: jellyfin, lambda: False) == (True, 0)
    assert opened == []


def test_ya_la_he_visto_goes_from_the_outbox_to_the_history(connected):
    service, session, state, fake, folder = connected
    live = service.Live(session, state)
    trakt.queue_seen(folder, "Series", "900902", "Costa inventada", 2019, now=1795000001)
    assert live.seen()
    assert fake.calls[-1] == ("add_history", {"shows": [{"ids": {"tmdb": 900902}, "title": "Costa inventada",
                                                         "year": 2019, "watched_at": "2026-11-18T11:06:41.000Z"}]})
    assert trakt.pending_seen(folder) == [] and not live.seen()
    # Trakt out of reach: it waits in the outbox for the next look
    trakt.queue_seen(folder, "Movie", "900901", now=1795000002)
    fake.fail["add_history"] = trakt.TraktError("POST /sync/history: timed out")  # no status: temporary
    assert live.seen() and len(trakt.pending_seen(folder)) == 1


def test_the_watched_titles_go_small_to_the_pages(connected, tmp_path):
    from kodyfin import outside
    service, session, state, fake, folder = connected
    fake.movies = [{"last_watched_at": "2026-11-02T20:00:00.000Z", "movie": {"ids": {"tmdb": 900951}}}]
    assert service.daily(session, state, lambda: FakeJellyfin(), lambda: False)[0]
    assert "Movie:900951" in outside.trakt_titles(folder)
