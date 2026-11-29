"""What kodyfin tells Trakt: a playback's scrobbles, the ledger, Trakt's own watched lists and the
history catch-up, with Jellyfin items and Trakt answers made up in their shapes."""

from kodyfin import trakt, traktsync

SERIES = {"Id": "s1", "Type": "Series", "Name": "Orilla Norte", "ProductionYear": 2019,
          "ProviderIds": {"Tvdb": "800001", "Tmdb": "700001"}}
FILM = {"Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024,
        "ProviderIds": {"Tmdb": "900001", "Imdb": "tt9000001"}}
DAY = 86400
T0 = 1795000000  # 2026-11-18 11:06:40 UTC


def played(item_id, when, base=FILM, **extra):
    """A played item as Jellyfin's /Items?isPlayed=true gives it, LastPlayedDate in its format."""
    import time
    stamp = time.strftime("%Y-%m-%dT%H:%M:%S.0000000Z", time.gmtime(when))
    return dict(base, Id=item_id, UserData={"Played": True, "LastPlayedDate": stamp}, **extra)


def episode(item_id, season, number, when, **extra):
    """A played episode, with its own TVDb id as Jellyfin gives one (made up from its numbers)."""
    extra.setdefault("ProviderIds", {"Tvdb": str(5000 + 100 * season + number)})
    return played(item_id, when, base={"Type": "Episode", "SeriesId": "s1", "ParentIndexNumber": season,
                                       "IndexNumber": number, "Name": "Episode"}, **extra)


# ----- a playback's scrobbles -------------------------------------------------------------------------

REF = trakt.media(FILM)


def test_a_playback_starts_once_known_pauses_starts_again_and_stops_with_its_progress():
    scrobble = traktsync.Scrobble()
    # JellyCon's item plays; its ids come with the look-up a moment later
    assert scrobble.tick("m1", None, False, 1.0, 6000.0, 100.0, T0) == []
    [start] = scrobble.tick("m1", REF, False, 1.5, 6000.0, 100.5, T0 + 1)
    assert (start.action, start.ref) == ("start", REF) and round(start.progress, 3) == 0.025
    assert scrobble.tick("m1", REF, False, 2.0, 6000.0, 101.0, T0 + 1) == []  # playing on: nothing more
    [pause] = scrobble.tick("m1", REF, True, 2.0, 6000.0, 101.5, T0 + 2)
    assert pause.action == "pause"
    assert scrobble.tick("m1", REF, True, 2.0, 6000.0, 140.0, T0 + 40) == []
    [again] = scrobble.tick("m1", REF, False, 2.5, 6000.0, 140.5, T0 + 41)
    assert again.action == "start"
    [jump] = scrobble.tick("m1", REF, False, 5700.0, 6000.0, 151.0, T0 + 52)  # a seek to the credits
    assert jump.action == "start" and jump.progress == 95.0
    # Another file takes over (the next episode): this one stops where it was
    events = scrobble.tick("m2", None, False, 0.5, 2700.0, 151.5, T0 + 53)
    assert [(event.action, event.progress, event.began, event.ended) for event in events] == [
        ("stop", 95.0, T0, T0 + 53)]
    # A playback that ends a few seconds in tells Trakt nothing more: it refuses a stop under 1 %
    assert scrobble.tick(None, None, False, 0.0, 0.0, 152.0, T0 + 54) == []


def test_a_seek_is_a_new_start_but_never_twice_within_ten_seconds():
    scrobble = traktsync.Scrobble()
    scrobble.tick("m1", REF, False, 100.0, 6000.0, 0.0, T0)
    assert scrobble.tick("m1", REF, False, 110.0, 6000.0, 10.0, T0 + 10) == []  # playing at its pace
    [jump] = scrobble.tick("m1", REF, False, 3000.0, 6000.0, 10.5, T0 + 11)  # 10 s after the start
    assert jump.action == "start" and jump.progress == 50.0
    assert scrobble.tick("m1", REF, False, 4000.0, 6000.0, 11.0, T0 + 11) == []  # too soon after it
    assert scrobble.tick("m1", REF, False, 4009.0, 6000.0, 20.0, T0 + 20) == []
    [late] = scrobble.tick("m1", REF, False, 4010.0, 6000.0, 21.0, T0 + 21)
    assert late.action == "start" and round(late.progress, 2) == 66.83


def test_a_stop_goes_once_with_where_playback_was_and_never_under_one_percent():
    scrobble = traktsync.Scrobble()
    scrobble.tick("m1", REF, False, 5900.0, 6000.0, 0.0, T0)
    [stop] = scrobble.stop(T0 + 100)
    assert stop.action == "stop" and round(stop.progress, 2) == 98.33
    assert scrobble.stop(T0 + 101) == []  # already told
    scrobble.tick("m2", REF, False, 30.0, 6000.0, 0.0, T0)
    assert scrobble.stop(T0 + 30) == []  # 0.5 %: Trakt would refuse it


def test_anything_but_a_server_item_tells_trakt_nothing():
    scrobble = traktsync.Scrobble()
    assert scrobble.tick(None, None, False, 10.0, 600.0, 0.0, T0) == []
    assert scrobble.tick(None, None, False, 590.0, 600.0, 1.0, T0 + 1) == []
    assert scrobble.stop(T0 + 2) == []


# ----- the ledger and Trakt's own lists -------------------------------------------------------------

def test_the_ledger_knows_a_play_by_any_of_its_keys_within_two_hours_and_keeps_the_newest_four():
    ledger = traktsync.Ledger()
    ledger.add("movie:tmdb:900001", T0, T0 + 6000)  # a scrobble from its start to its stop
    assert ledger.covers(["movie:tmdb:900001"], T0 + 3000)
    assert ledger.covers(["movie:imdb:tt9000001", "movie:tmdb:900001"], T0 - 7000)
    assert not ledger.covers(["movie:tmdb:900001"], T0 + 6000 + 3 * 3600)
    for day in range(1, 6):
        ledger.add("movie:tmdb:900001", T0 + day * DAY)
    assert len(ledger.data()["movie:tmdb:900001"]) == traktsync.KEEP
    assert not ledger.covers(["movie:tmdb:900001"], T0)  # the oldest went
    assert traktsync.Ledger(ledger.data()).data() == ledger.data()


WATCHED_MOVIES = [{"plays": 2, "last_watched_at": "2026-11-18T11:06:40.000Z",
                   "last_updated_at": "2026-11-18T11:06:40.000Z",
                   "movie": {"title": "Hielo Fino", "year": 2024,
                             "ids": {"trakt": 101, "slug": "hielo-fino-2024", "imdb": "tt9000001", "tmdb": 900001}}}]
WATCHED_SHOWS = [{"plays": 2, "last_watched_at": "2026-11-20T21:00:00.000Z", "reset_at": None,
                  "show": {"title": "Orilla Norte", "year": 2019,
                           "ids": {"trakt": 202, "slug": "orilla-norte", "tvdb": 800001, "tmdb": 700001}},
                  "seasons": [{"number": 1, "episodes": [
                      {"number": 1, "plays": 1, "last_watched_at": "2026-11-19T21:00:00.000Z"},
                      {"number": 2, "plays": 1, "last_watched_at": "2026-11-20T21:00:00.000Z"}]}]}]


def test_trakts_watched_lists_say_when_each_title_was_last_watched_under_every_id():
    # Trakt's watched shows came with their seasons once; such a list still reads so
    watched = traktsync.Watched.from_trakt(WATCHED_MOVIES, WATCHED_SHOWS)
    assert watched.latest(["movie:imdb:tt9000001"]) == T0
    assert watched.latest(["episode:tvdb:800001:1:2"]) == traktsync.epoch("2026-11-20T21:00:00Z")
    assert watched.latest(["episode:tmdb:700001:1:3"]) is None
    assert watched.titles() == {("Movie", "900001"), ("Series", "700001")}
    assert traktsync.Watched(watched.data()).last == watched.last


def test_trakts_activities_say_when_the_watched_lists_must_be_read_again():
    seen = {"movies": {"watched_at": "2026-11-18T11:06:40.000Z", "rated_at": "x"},
            "episodes": {"watched_at": "2026-11-20T21:00:00.000Z"}}
    assert traktsync.activities_changed(None, seen)
    assert not traktsync.activities_changed(seen, dict(seen, movies=dict(seen["movies"], rated_at="y")))
    assert traktsync.activities_changed(seen, dict(seen, episodes={"watched_at": "2026-11-21T10:00:00.000Z"}))


# ----- the catch-up -------------------------------------------------------------------------------------

def test_jellyfins_plays_are_one_per_title_at_its_newest_date_whatever_the_copies():
    items = [played("m1", T0), played("m2", T0 + DAY),  # the same film in two libraries
             dict(played("m3", T0 + 2 * DAY), ProviderIds={"Imdb": "tt9000001"}),  # a copy with fewer ids
             episode("e1", 1, 1, T0), episode("e2", 1, 2, T0 + 3600),
             dict(played("m4", T0), ProviderIds={}),  # nothing Trakt knows it by
             dict(played("m5", T0), UserData={"Played": True}),  # no date
             dict(played("m6", T0), UserData={"Played": False, "LastPlayedDate": "2026-11-18T11:06:40Z"})]
    found, left = traktsync.plays(items, {"s1": SERIES})
    assert left == 2
    assert [(play.key, play.when) for play in found] == [
        ("episode:tmdb:700001:1:1", T0), ("episode:tmdb:700001:1:2", T0 + 3600), ("movie:tmdb:900001", T0 + 2 * DAY)]
    assert found[2].keys == ["movie:tmdb:900001", "movie:imdb:tt9000001"]
    assert found[0].keys[-1] == "ep:tvdb:5101"


def test_an_episode_without_its_series_ids_is_left_out():
    found, left = traktsync.plays([episode("e1", 1, 1, T0)], {})
    assert found == [] and left == 1


def test_only_what_trakt_lacks_is_sent_whoever_sent_the_rest():
    found, _ = traktsync.plays([played("m1", T0), episode("e1", 1, 1, T0), episode("e2", 1, 2, T0),
                                episode("e3", 1, 3, T0 + 5 * DAY)], {"s1": SERIES})
    watched = traktsync.Watched.from_trakt(WATCHED_MOVIES, [], [
        {"last_watched_at": "2026-11-19T21:00:00.000Z", "episode": {"ids": {"trakt": 1, "tvdb": 5101}}},
        {"last_watched_at": "2026-11-20T21:00:00.000Z", "episode": {"ids": {"trakt": 2, "tvdb": 5102}}}])
    ledger = traktsync.Ledger()
    ledger.add("episode:tmdb:700001:1:3", T0 + 5 * DAY - 3600, T0 + 5 * DAY + 600)  # this device scrobbled it
    # The film: Trakt saw it at this very time. 1x01: Trakt's play (a day later) is newer. 1x03: in the ledger.
    assert [play.key for play in traktsync.due(found, ledger, watched)] == []
    # A rewatch Jellyfin knows of and Trakt does not
    found, _ = traktsync.plays([played("m1", T0 + 10 * DAY)], {})
    assert [play.key for play in traktsync.due(found, traktsync.Ledger(), watched)] == ["movie:tmdb:900001"]


def test_a_second_kodi_sends_nothing_the_first_one_sent():
    found, _ = traktsync.plays([played("m1", T0), episode("e1", 1, 1, T0), episode("e2", 1, 2, T0 + 600)],
                               {"s1": SERIES})
    # The TV's catch-up: Trakt had nothing
    sent = traktsync.due(found, traktsync.Ledger(), traktsync.Watched())
    assert len(sent) == 3
    # What Trakt then lists as watched, read by the computer's Kodi, whose own ledger is empty: its
    # films, and its episodes by their own ids, which the TV sent
    body = trakt.history_body([(play.ref, play.when) for play in sent])
    movies = [{"last_watched_at": movie["watched_at"], "movie": movie} for movie in body["movies"]]
    episodes = [{"last_watched_at": episode["watched_at"], "episode": {"ids": dict(episode["ids"], trakt=n)}}
                for n, episode in enumerate(body["episodes"])]
    after = traktsync.Watched.from_trakt(movies, [], episodes)
    assert traktsync.due(found, traktsync.Ledger(), after) == []


def test_the_catch_up_goes_in_small_batches_from_a_day_before_the_last_one_began():
    found, _ = traktsync.plays([episode("e{}".format(n), 1, n, T0 + n) for n in range(1, 121)], {"s1": SERIES})
    assert [len(batch) for batch in traktsync.batches(found)] == [50, 50, 20]
    assert traktsync.since(T0) == "2026-11-17T11:06:40Z"
    body = trakt.history_body([(play.ref, play.when) for play in traktsync.batches(found)[0]])
    assert len(body["episodes"]) == 50 and "shows" not in body


def test_trakts_ratings_kept_small_for_the_taste_profile():
    movies = [{"rated_at": "2026-11-18T11:06:40.000Z", "rating": 9, "type": "movie",
               "movie": {"title": "Hielo Fino", "year": 2024, "ids": {"trakt": 101, "tmdb": 900001,
                                                                       "imdb": "tt9000001"}}},
              {"rated_at": "2026-11-18T11:06:40.000Z", "rating": 0, "type": "movie", "movie": {"ids": {"tmdb": 5}}}]
    shows = [{"rated_at": "2026-11-19T10:00:00.000Z", "rating": 3, "type": "show",
              "show": {"title": "Orilla Norte", "ids": {"trakt": 202, "tvdb": 800001, "tmdb": 700001}}}]
    assert traktsync.rated(movies, shows) == [
        {"kind": "Movie", "rating": 9, "at": T0, "tmdb": "900001", "imdb": "tt9000001"},
        {"kind": "Series", "rating": 3, "at": traktsync.epoch("2026-11-19T10:00:00Z"), "tmdb": "700001",
         "tvdb": "800001"}]


def test_only_a_stream_from_the_server_counts_as_a_server_item():
    server = "https://media.example.org"
    assert traktsync.same_server("https://media.example.org/Videos/abc/stream?static=true", server)
    assert traktsync.same_server("https://media.example.org:443/videos/abc/master.m3u8", server + "/")
    assert not traktsync.same_server("http://media.example.org/Videos/abc/stream", server)  # another port
    assert not traktsync.same_server(r"C:\Users\someone\kodyfin-test-abc.mkv", server)  # the test video
    assert not traktsync.same_server("smb://nas/films/abc.mkv", server)
    assert not traktsync.same_server("https://other.example.org/Videos/abc/stream", server)
    assert not traktsync.same_server("https://media.example.org/Videos/abc/stream", "")


def test_an_episode_without_ids_of_its_own_is_left_to_its_scrobble():
    bare = dict(episode("e9", 1, 9, T0), ProviderIds={})
    found, left = traktsync.plays([bare, episode("e1", 1, 1, T0, ProviderIds={"Tvdb": "5001"})], {"s1": SERIES})
    assert left == 1 and [play.ref["episode"]["ids"] for play in found] == [{"tvdb": 5001}]
