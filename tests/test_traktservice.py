"""service.kodyfin's Trakt side, run on the computer with stand-ins for Kodi's modules, a fake
Trakt and a fake Jellyfin: the session's token and backoff, the scrobbles' stop, the ratings'
outbox and the catch-up, which never sends what Trakt already has."""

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
SETTINGS = {"trakt_client_id": "c" * 43, "server_url": "https://media.example.org", "trakt_history": True}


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

    def add_history(self, body):
        self._call("add_history", body)
        # What Trakt then lists as watched, as its lists show it
        for movie in body.get("movies", []):
            self.movies.append({"last_watched_at": movie["watched_at"], "movie": movie})
        for show in body.get("shows", []):
            self.shows.append({"show": {key: show[key] for key in ("title", "year", "ids") if key in show},
                               "seasons": [{"number": season["number"], "episodes": [
                                   {"number": episode["number"], "plays": 1, "last_watched_at": episode["watched_at"]}
                                   for episode in season["episodes"]]} for season in show["seasons"]]})
        self.activities = dict(self.activities, episodes={"watched_at": "changed"})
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


@pytest.fixture
def connected(tmp_path, service, monkeypatch):
    folder = str(tmp_path / "trakt")
    trakt.write_account(folder, trakt.new_account(dict(GRANTED, created_at=int(time.time())), USER))
    fake = FakeTrakt()
    monkeypatch.setattr(service.trakt, "Client", fake)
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
    base, user_id = "https://media.example.org", "u1"

    def __init__(self):
        self.movies = [played("m1", "Movie", "2026-11-01T20:00:00.0000000Z",
                              ProviderIds={"Tmdb": "900001"}, Name="Hielo Fino", ProductionYear=2024),
                       played("m2", "Movie", "2026-11-02T20:00:00.0000000Z",  # its copy in another library
                              ProviderIds={"Tmdb": "900001"}, Name="Hielo Fino", ProductionYear=2024)]
        self.episodes = [played("e{}".format(n), "Episode", "2026-11-1{}T21:00:00.0000000Z".format(n), SeriesId="s1",
                                ParentIndexNumber=1, IndexNumber=n) for n in range(1, 4)]
        self.asked = []

    def played(self, kind, start, limit, since, fields):
        self.asked.append((kind, since, fields))
        return (self.movies if kind == "Movie" else self.episodes)[start:start + limit]

    def items(self, ids, fields, image_types):
        return [SERIES] if "s1" in ids else []


def test_the_catch_up_sends_jellyfins_plays_once_and_a_second_kodi_sends_nothing(connected, tmp_path):
    service, session, state, fake, folder = connected
    jellyfin = FakeJellyfin()
    assert service.daily(session, state, lambda: jellyfin, lambda: False)
    sent = [call for call in fake.calls if call[0] == "add_history"]
    assert len(sent) == 1
    body = sent[0][1]
    assert [movie["ids"] for movie in body["movies"]] == [{"tmdb": 900001}]  # two copies, one play
    assert body["movies"][0]["watched_at"] == "2026-11-02T20:00:00.000Z"  # the newest
    assert [episode["number"] for episode in body["shows"][0]["seasons"][0]["episodes"]] == [1, 2, 3]
    assert jellyfin.asked[0] == ("Movie", None, "ProviderIds")  # the first one reads everything
    # The next day, on this device: from a day before the last one began, and nothing again
    assert service.daily(session, state, lambda: jellyfin, lambda: False)
    assert len([call for call in fake.calls if call[0] == "add_history"]) == 1
    assert jellyfin.asked[-1][1] is not None
    # Another Kodi (the computer), connected to the same account with nothing of its own: it reads
    # Trakt's lists, which hold what the first one sent, and sends nothing either
    pc = str(tmp_path / "pc")
    trakt.write_account(pc, trakt.new_account(dict(GRANTED, created_at=int(time.time())), USER))
    fake.calls = []
    assert service.daily(service.Session(pc), service.State(pc), lambda: FakeJellyfin(), lambda: False)
    assert [call[0] for call in fake.calls] == ["last_activities", "watched", "watched", "ratings", "ratings"]


def test_without_the_users_ok_the_daily_work_only_reads(connected, monkeypatch):
    service, session, state, fake, _ = connected
    monkeypatch.setitem(SETTINGS, "trakt_history", False)
    assert service.daily(session, state, lambda: FakeJellyfin(), lambda: False)
    assert {call[0] for call in fake.calls} == {"last_activities", "watched", "ratings"}
    # Read again only once Trakt's activities moved
    fake.calls = []
    assert service.daily(session, state, lambda: FakeJellyfin(), lambda: False)
    assert [call[0] for call in fake.calls] == ["last_activities"]


def test_the_daily_work_stops_where_kodi_asks_it_to(connected):
    service, session, state, fake, _ = connected
    asked = []
    assert not service.daily(session, state, lambda: FakeJellyfin(), lambda: asked.append(1) or len(asked) > 2)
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
    assert service.daily(session, state, lambda: FakeJellyfin(), lambda: False) and fake.calls == []  # nothing to do
