"""Próximamente (kodyfin.upcoming): Trakt's calendar read plainly, a film's release on the user's services,
what the plugin lists and how it says the day, and the notice on the day. Ids and titles are invented."""

import datetime

from kodyfin import following, upcoming

TODAY = datetime.date(2026, 12, 2)  # a Wednesday


def spain(seconds):
    """The day in Spain's winter time (UTC+1), whatever this computer's."""
    return (datetime.datetime.fromtimestamp(seconds, datetime.timezone.utc) + datetime.timedelta(hours=1)).date()


def aired(tmdb_id, stamp, season=1, episode=1, title="Orilla Norte"):
    return {"first_aired": stamp + ":00.000Z", "episode": {"season": season, "number": episode, "title": "x"},
            "show": {"title": title, "year": 2024, "ids": {"trakt": 1, "tmdb": int(tmdb_id) if tmdb_id else None}}}


def test_trakts_calendar_gives_each_shows_next_episode_on_the_tvs_own_day():
    shows = upcoming.calendar_shows([
        aired("900101", "2026-12-01T20:00", 2, 6),  # yesterday's: aired
        aired("900101", "2026-12-08T20:00", 2, 7),
        aired("900101", "2026-12-15T20:00", 2, 8),
        # 23:30 in UTC is half past midnight in Spain: the next day there
        aired("900102", "2026-12-02T23:30", 3, 1, title="Cobalto"),
        aired(None, "2026-12-03T20:00"),  # no TMDb id: left out
        {"first_aired": "2026-12-03T20:00:00.000Z", "show": {"ids": {"tmdb": 900103}}, "episode": {}},
    ])
    assert [(shown["tmdb"], shown["episode"]) for shown in shows] == [("900101", 6), ("900102", 1), ("900101", 7),
                                                                       ("900101", 8)]
    found = upcoming.next_aired(shows, TODAY, spain)
    assert found["900101"]["date"] == "2026-12-08" and found["900101"]["episode"] == 7
    assert found["900102"]["date"] == "2026-12-03" and found["900102"]["title"] == "Cobalto"
    # Read again only on another day; a read kept two days should Trakt fail meanwhile
    assert not upcoming.calendar_due({"day": "2026-12-02", "shows": shows}, TODAY)
    assert upcoming.calendar_due({"day": "2026-12-01", "shows": shows}, TODAY)
    assert upcoming.calendar_kept({"day": "2026-11-30", "shows": shows}, TODAY) == shows
    assert upcoming.calendar_kept({"day": "2026-11-29", "shows": shows}, TODAY) == []


def test_a_film_comes_on_one_of_the_users_services_or_not_at_all():
    answer = {"results": [
        {"iso_3166_1": "US", "release_dates": [{"release_date": "2026-12-05T00:00:00.000Z", "type": 4, "note": "Netflix"}]},
        {"iso_3166_1": "ES", "release_dates": [
            {"release_date": "2026-12-04T00:00:00.000Z", "type": 3, "note": ""},
            {"release_date": "2026-12-19T00:00:00.000Z", "type": 4, "note": "Amazon Prime Video"},
            {"release_date": "2026-11-20T00:00:00.000Z", "type": 1, "note": "Festival de Sitges"}]}]}
    dates = upcoming.releases(answer)
    assert dates == [("2026-11-20", 1, "Festival de Sitges"), ("2026-12-04", 3, ""),
                     ("2026-12-19", 4, "Amazon Prime Video")]
    # Its release's note names a service of theirs: that day, on that service
    assert upcoming.film_release(dates, TODAY, {"prime", "netflix"}) == ("2026-12-19", "prime")
    # Not one of theirs, and nothing of theirs offers it: in cinemas only, so none
    assert upcoming.film_release(dates, TODAY, {"netflix"}) is None
    # One of theirs lists it already: its first digital release from today
    assert upcoming.film_release(dates, TODAY, {"netflix"}, "netflix") == ("2026-12-19", "netflix")
    assert upcoming.named_service("Max", {"max"}) == "max"
    assert upcoming.named_service("Disney Plus", {"disney"}) == "disney"
    assert upcoming.named_service("Cines", {"netflix", "max"}) == ""


def made():
    return {"services": ["netflix", "prime"], "titles": [
        upcoming.server_entry("Series:tmdb:900201", "s1", "Orilla Norte", "2026-12-04", 3, 1),
        upcoming.server_entry("Series:tmdb:900202", "s2", "Ayer", "2026-12-01", 1, 2),  # aired: gone
        {"kind": "Series", "tmdb": "900203", "service": "netflix", "offer": "flatrate", "title": "Cobalto",
         "date": "2026-12-02", "season": 1, "episode": 4},
        {"kind": "Movie", "tmdb": "900204", "service": "prime", "offer": "flatrate", "title": "Faro",
         "date": "2026-12-19"},
        {"kind": "Movie", "tmdb": "900205", "service": "prime", "offer": "rent", "title": "Alquiler",
         "date": "2026-12-10"},
        {"kind": "Series", "tmdb": "900206", "service": "netflix", "offer": "flatrate", "title": "Apartada",
         "date": "2026-12-09", "season": 2, "episode": 1}]}


def test_the_plugin_lists_from_today_only_what_is_still_the_users():
    put_aside = upcoming.not_for_me({"Series:900206": {"why": "no", "at": 1}, "Movie:900204": {"why": "seen", "at": 1}})
    listed = upcoming.kept(made(), TODAY, {}, False, put_aside)
    assert [found["title"] for found in listed] == ["Orilla Norte", "Cobalto", "Faro"]
    # Prime switched off since: its film goes; rentals only with Mostrar alquiler y compra
    assert [found["title"] for found in upcoming.kept(made(), TODAY, {"prime": False}, True)] == [
        "Orilla Norte", "Cobalto", "Apartada"]
    assert "Alquiler" in [found["title"] for found in upcoming.kept(made(), TODAY, {}, True)]


def test_jellyfin_first_then_the_services_each_by_day():
    entries = [{"kind": "Movie", "tmdb": "1", "title": "B", "date": "2026-12-03"},
               upcoming.server_entry("k", "s9", "Z", "2026-12-20", 1, 3),
               {"kind": "Series", "tmdb": "2", "title": "A", "date": "2026-12-03"},
               upcoming.server_entry("j", "s8", "Y", "2026-12-05", 1, 2)]
    assert [found["title"] for found in upcoming.ordered(entries)] == ["Y", "Z", "A", "B"]


def test_each_card_says_its_day():
    words = upcoming.Texts()
    words.today, words.tomorrow, words.weekdays = "HOY", "MAÑANA", "LUNES MARTES MIÉRCOLES JUEVES VIERNES SÁBADO DOMINGO"
    words.months, words.date = "ENE FEB MAR ABR MAY JUN JUL AGO SEP OCT NOV DIC", "{day} {month}"
    assert [upcoming.chip(day, TODAY, words) for day in ("2026-12-02", "2026-12-03", "2026-12-04", "2026-12-08",
                                                         "2026-12-09", "2026-12-12", "2026-12-01")] == [
        "HOY", "MAÑANA", "VIERNES", "MARTES", "9 DIC", "12 DIC", ""]
    said = following.Texts()
    series = upcoming.server_entry("k", "s1", "Orilla Norte", "2026-12-04", 3, 1)
    assert upcoming.line(series, TODAY, words, said) == ("New season on Friday 4", "S3 · E1")
    film = {"kind": "Movie", "tmdb": "1", "title": "Faro", "date": "2026-12-03"}
    assert upcoming.line(film, TODAY, words, said) == ("Premieres tomorrow", "")


def test_the_notice_names_what_comes_today_once():
    listed = upcoming.kept(made(), TODAY, {}, False)
    found = upcoming.due(listed, TODAY)
    assert found == [("soon:Series:900203:2026-12-02", "Cobalto", "episode")]
    words = upcoming.Texts()
    assert upcoming.notice(found, words) == "Today: new episode of Cobalto"
    assert upcoming.due(listed, TODAY, {found[0][0]}) == []
    assert upcoming.notice([("a", "Faro", "film")], words) == "Today: Faro premieres"
    assert upcoming.notice([("a", "Orilla Norte", "season")], words) == "Today: new season of Orilla Norte"
    assert upcoming.notice([("a", "Faro", "film"), ("b", "Cobalto", "episode")], words) == "New today: Faro and Cobalto"
    assert upcoming.notice([("a", "A", "film"), ("b", "B", "episode"), ("c", "C", "episode")], words) == \
        "New today: A and 2 more"


def test_what_the_service_wrote_is_read_back_for_its_server_only(tmp_path):
    path = str(tmp_path / upcoming.FILENAME)
    upcoming.write(path, dict(made(), version=upcoming.VERSION, source="server-a"))
    assert upcoming.read(path, "server-a")["titles"][0]["title"] == "Orilla Norte"
    assert upcoming.read(path, "server-b") == {}
    assert upcoming.read(str(tmp_path / "none.json")) == {}
