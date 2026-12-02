"""kodyfin.wrapped: Tu mes en Kodyfin. Every title, id and play here is invented."""

import datetime

import pytest

from kodyfin import ai, wrapped

MINUTE = 600000000  # ticks
NOVEMBER = wrapped.Period("month", datetime.date(2026, 11, 1), datetime.date(2026, 12, 1))


def utc_day(when):
    return datetime.datetime.fromtimestamp(when, datetime.timezone.utc).date()


def at(text):
    return wrapped._epoch(text)


def film(item_id, name, year, tmdb, genres, minutes, last, **user):
    return {"Id": item_id, "Type": "Movie", "Name": name, "ProductionYear": year, "ProviderIds": {"Tmdb": tmdb},
            "Genres": genres, "RunTimeTicks": minutes * MINUTE, "CommunityRating": 7.1,
            "UserData": dict({"Played": True, "LastPlayedDate": last}, **user)}


def episode(item_id, series_id, number, minutes, last, played=True, position=0):
    return {"Id": item_id, "Type": "Episode", "Name": "Episodio {}".format(number), "SeriesId": series_id,
            "SeriesName": SERIES[series_id]["Name"], "ParentIndexNumber": 1, "IndexNumber": number,
            "RunTimeTicks": minutes * MINUTE, "ProviderIds": {},
            "UserData": {"Played": played, "LastPlayedDate": last, "PlaybackPositionTicks": position * MINUTE}}


SERIES = {"s-0001": {"Id": "s-0001", "Name": "Orilla Norte", "ProductionYear": 2024, "Genres": ["Drama"],
                     "ProviderIds": {"Tmdb": "7001"}, "DisplayOrder": ""},
          "s-0002": {"Id": "s-0002", "Name": "Kaze no Michi", "ProductionYear": 2025, "Genres": ["Animation"],
                     "ProviderIds": {"Tmdb": "7002"}, "DisplayOrder": ""}}


@pytest.fixture
def plays():
    faro = film("f-0001", "Faro del Norte", 2021, "9001", ["Drama", "Mystery"], 120, "2026-11-06T21:00:00.0000000Z",
                IsFavorite=True)
    cobalto = film("f-0002", "Cobalto", 2019, "9002", ["Science Fiction"], 100, "2026-11-13T22:00:00.0000000Z")
    marea = film("f-0003", "Marea", 2020, "9003", ["Comedy"], 90, "2026-12-01T10:00:00.0000000Z")  # after it
    played = [faro, cobalto, marea,
              episode("e-0001", "s-0001", 1, 45, "2026-11-14T20:00:00.0000000Z"),
              episode("e-0002", "s-0001", 2, 45, "2026-11-14T21:00:00.0000000Z"),
              episode("e-0003", "s-0001", 3, 45, "2026-11-15T20:00:00.0000000Z"),
              episode("e-0004", "s-0001", 4, 45, "2026-11-16T20:00:00.0000000Z"),
              episode("e-0005", "s-0001", 5, 45, "2026-11-21T19:00:00.0000000Z"),
              episode("k-0001", "s-0002", 1, 24, "2026-11-17T20:00:00.0000000Z"),
              episode("k-0002", "s-0002", 2, 24, "2026-11-18T20:00:00.0000000Z"),
              episode("k-0003", "s-0002", 3, 24, "2026-11-18T20:30:00.0000000Z")]
    started = episode("e-0006", "s-0001", 6, 45, "2026-11-21T20:20:00.0000000Z", played=False, position=20)
    logged = [({"id": "e-0006", "start": at("2026-11-21T20:00:00Z"), "stop": at("2026-11-21T20:20:00Z"),
                "minutes": 20.0}, started)]
    history = [{"watched_at": "2026-11-01T21:00:00.000Z", "movie": {"title": "Faro del Norte", "ids": {"tmdb": 9001}}},
               {"watched_at": "2026-11-06T22:55:00.000Z", "movie": {"title": "Faro del Norte", "ids": {"tmdb": 9001}}},
               {"watched_at": "2026-10-30T21:00:00.000Z", "movie": {"title": "Cobalto", "ids": {"tmdb": 9002}}},
               # Ya la he visto on an outside card: not on the server, never counted
               {"watched_at": "2026-11-10T12:00:00.000Z", "movie": {"title": "Fuera", "ids": {"tmdb": 5555}}}]
    return wrapped.plays_of(at("2026-11-01T00:00:00Z"), at("2026-12-01T00:00:00Z"), played, [started], SERIES,
                            logged, history, anime={"s-0002"})


def test_one_viewing_told_by_several_sources_is_one_play_and_only_the_period_counts(plays):
    faro = [play for play in plays if play.title["name"] == "Faro del Norte"]
    assert [(utc_day(play.when).day, play.source) for play in faro] == [(1, "trakt"), (6, "trakt")]
    started = [play for play in plays if play.key.endswith(":1:6")]
    assert [(play.source, play.minutes, play.complete) for play in started] == [("log", 20.0, False)]
    names = {play.title["name"] for play in plays}
    assert names == {"Faro del Norte", "Cobalto", "Orilla Norte", "Kaze no Michi"}  # not Marea nor Fuera
    assert sum(play.minutes for play in plays) == pytest.approx(657)


def test_the_summary_of_a_month(plays):
    summary = wrapped.summarize(plays, NOVEMBER, day_of=utc_day)
    assert (summary["hours"], summary["films"], summary["episodes"], summary["series"]) == (11, 2, 8, 2)
    assert summary["top_series"]["name"] == "Orilla Norte"
    assert (summary["top_series"]["episodes"], summary["top_series"]["hours"]) == (5, 4)
    assert (summary["top_film"]["name"], summary["top_film"]["plays"], summary["top_film"]["why"]) == \
        ("Faro del Norte", 2, "again")
    assert summary["genres"] == [{"name": "Drama", "share": 56}, {"name": "Misterio", "share": 18},
                                 {"name": "Ciencia ficción", "share": 15}, {"name": "Animación", "share": 11}]
    assert (summary["weekday"], summary["weekday_share"]) == (4, 33)  # Friday
    assert (summary["streak"], summary["streak_from"], summary["streak_to"]) == (6, "2026-11-13", "2026-11-18")
    assert (summary["active_days"], summary["anime_share"]) == (9, 11)
    assert wrapped.cards(summary) == ["hours", "top", "favourites", "genres", "days", "anime", "closing"]
    assert [title["name"] for title in summary["titles"]] == ["Orilla Norte", "Faro del Norte", "Cobalto",
                                                              "Kaze no Michi"]
    assert (summary["genre_title"], summary["anime_title"]) == ("s-0001", "s-0002")
    assert summary["dates"][:2] == ["2026-11-01", "2026-11-06"] and summary["months"] == {"11": 657}
    assert summary["ai"] == {"state": wrapped.PENDING, "tries": 0}


def test_too_little_watched_makes_no_summary(plays):
    assert wrapped.summarize(plays[:1][:0], NOVEMBER) is None
    short = [play._replace(minutes=10) for play in plays[:3]]
    assert wrapped.summarize(short, NOVEMBER) is None


def test_the_months_offered_and_the_year_in_december():
    assert [wrapped.key_of(period) for period in wrapped.offered(datetime.date(2026, 12, 2))] == ["2026", "2026-11"]
    assert [wrapped.key_of(period) for period in wrapped.offered(datetime.date(2027, 1, 1))] == ["2026-12"]
    year = wrapped.offered(datetime.date(2026, 12, 31))[0]
    assert (year.start, year.end) == (datetime.date(2026, 1, 1), datetime.date(2026, 12, 1))
    data = {"version": wrapped.VERSION, "summaries": {"2026-10": {"empty": True}, "2026-11": {"key": "2026-11"}},
            "noticed": ["2026-10"]}
    wrapped.keep_offered(data, datetime.date(2026, 12, 2))
    assert data == {"version": wrapped.VERSION, "summaries": {"2026-11": {"key": "2026-11"}}, "noticed": []}
    assert [wrapped.key_of(period) for period in wrapped.missing(data, datetime.date(2026, 12, 2))] == ["2026"]
    assert wrapped.ready(data, datetime.date(2026, 12, 2)) == [{"key": "2026-11"}]


def test_the_request_sends_only_titles_years_genres_types_and_numbers(plays):
    summary = wrapped.summarize(plays, NOVEMBER, day_of=utc_day)
    system, text, schema = wrapped.prompt(summary)
    assert "«Orilla Norte» (2024; serie; Drama): 5 episodios, 4 horas" in text
    assert "«Faro del Norte» (2021; película; Drama, Misterio), vista 2 veces" in text
    assert "viernes (33 % de las horas)" in text and "hasta diciembre" in text
    for private in ("f-0001", "s-0001", "e-0006", "9001", "7001"):
        assert private not in text
    assert schema["required"] == ["hours", "favourites", "genres", "days", "anime", "closing"]


def test_a_line_must_say_only_what_the_summary_says(plays):
    summary = wrapped.summarize(plays, NOVEMBER, day_of=utc_day)
    check = lambda text: wrapped.check(text, summary)  # noqa: E731
    assert check("11 horas en Kodyfin, y «Orilla Norte» se llevó 4 de ellas.") == \
        "11 horas en Kodyfin, y «Orilla Norte» se llevó 4 de ellas"
    assert check("Los viernes son lo tuyo: 33 % de tus horas") == "Los viernes son lo tuyo: 33 % de tus horas"
    assert check("Casi 3 días enteros de tele") == ""  # a number it worked out
    assert check("«Cobalto Rojo» te atrapó") == ""  # a title it was not given
    assert check("Los sábados son lo tuyo") == ""  # another weekday
    assert check("Mejor que en octubre") == ""  # another month
    assert check("Mucho terror este mes") == ""  # a genre the summary does not have
    assert check("Habéis visto mucho drama") == ""  # the plural
    assert check("Hasta diciembre, con más «Orilla Norte»") == "Hasta diciembre, con más «Orilla Norte»"
    assert check("Un poco de anime entre tanto drama") == "Un poco de anime entre tanto drama"
    assert check("El drama domina, con títulos como «Cobalto»") == ""  # a genre said of a title not of it
    assert check("Drama a tope con «Orilla Norte»") == "Drama a tope con «Orilla Norte»"
    assert check("El anime llegó con «Orilla Norte»") == ""  # not anime
    assert check("El anime llegó con «Kaze no Michi»") == "El anime llegó con «Kaze no Michi»"
    assert check("x" * 95) == ""


def test_the_answer_keeps_what_passes_and_a_failed_request_tries_again_a_day_later(plays):
    summary = wrapped.summarize(plays, NOVEMBER, day_of=utc_day)
    answer = {"hours": "11 horas de buena compañía", "counts": "99 películas", "closing": "Hasta diciembre"}
    assert wrapped.settle(answer, summary) == {"hours": "11 horas de buena compañía", "closing": "Hasta diciembre"}
    assert wrapped.ai_due(summary, 0)
    wrapped.settle_ai(summary, 1000, error=ai.AiError(ai.QUOTA, "quota"))
    assert summary["ai"] == {"state": wrapped.PENDING, "tries": 1, "retry": 1000 + wrapped.AI_RETRY, "error": "quota"}
    assert not wrapped.ai_due(summary, 2000) and wrapped.ai_due(summary, 1000 + wrapped.AI_RETRY)
    wrapped.settle_ai(summary, 3000, texts={"hours": "11 horas"})
    assert summary["ai"]["state"] == wrapped.OK and summary["texts"] == {"hours": "11 horas"}
    assert not wrapped.ai_due(summary, 10 ** 9)


def test_ask_sends_the_prompt_at_temperature_0_4(plays):
    summary = wrapped.summarize(plays, NOVEMBER, day_of=utc_day)
    asked = {}

    class Client(object):
        def generate(self, system, text, schema, max_output=None, budget=None, temperature=None):
            asked.update(temperature=temperature, schema=schema)
            return ai.Answer({"anime": "Un 11 % de anime, con «Kaze no Michi»"}, {}, 0.1, 1, "model")

    texts, _ = wrapped.ask(Client(), summary)
    assert asked["temperature"] == 0.4 and texts == {"anime": "Un 11 % de anime, con «Kaze no Michi»"}


def test_the_file_round_trips_and_a_bad_one_starts_fresh(tmp_path, plays):
    path = str(tmp_path / wrapped.FILENAME)
    assert wrapped.read(path) == {"version": wrapped.VERSION, "summaries": {}, "noticed": []}
    data = wrapped.read(path)
    data["summaries"]["2026-11"] = wrapped.summarize(plays, NOVEMBER, day_of=utc_day)
    wrapped.write(path, data)
    assert wrapped.read(path)["summaries"]["2026-11"]["top_series"]["name"] == "Orilla Norte"
    (tmp_path / wrapped.FILENAME).write_text("{", encoding="utf-8")
    assert wrapped.read(path)["summaries"] == {}


def test_a_film_begun_meets_its_log_entry_by_its_jellyfin_id_though_listed_without_ids():
    begun = film("f-0004", "Bruma", 2022, "9004", ["Drama"], 100, "2026-11-25T21:40:00.0000000Z")
    listed = dict(begun, ProviderIds={}, Genres=[], UserData={"Played": False, "PlaybackPositionTicks": 40 * MINUTE,
                                                              "LastPlayedDate": "2026-11-25T21:40:00.0000000Z"})
    entry = {"id": "f-0004", "start": at("2026-11-25T21:00:00Z"), "stop": at("2026-11-25T21:40:00Z"), "minutes": 40.0}
    plays = wrapped.plays_of(at("2026-11-01T00:00:00Z"), at("2026-12-01T00:00:00Z"), in_progress=[listed],
                             logged=[(entry, begun)])
    assert [(play.key, play.source, play.minutes, play.complete) for play in plays] == \
        [("movie:tmdb:9004", "log", 40.0, False)]


def test_a_series_marked_watched_at_once_is_no_play_but_copies_of_one_film_are_one():
    marked = [episode("e-01{:02d}".format(number), "s-0001", number, 45, "2026-11-20T10:00:{:02d}.0000000Z".format(number))
              for number in range(1, 9)]
    copies = [film(item_id, "Bruma", 2022, "9004", ["Drama"], 100, "2026-11-25T21:40:00.0000000Z")
              for item_id in ("f-0004", "f-0005")]
    plays = wrapped.plays_of(at("2026-11-01T00:00:00Z"), at("2026-12-01T00:00:00Z"), marked + copies, series=SERIES)
    assert [(play.title["name"], play.minutes) for play in plays] == [("Bruma", 100)]


def test_the_month_before_what_the_skips_saved_what_was_left_and_what_comes(plays):
    assert wrapped.previous_of(plays) == {"minutes": 657, "genres": ["Drama", "Misterio", "Ciencia ficción"]}
    assert wrapped.previous_of([plays[0]._replace(minutes=30)]) is None
    saved = wrapped.savings_of([{"at": 1, "kind": "skip", "seconds": 85, "episodes": 0},
                                {"at": 2, "kind": "skip", "seconds": -85, "episodes": 0},  # undone
                                {"at": 3, "kind": "skip", "seconds": 90, "episodes": 0},
                                {"at": 4, "kind": "credits", "seconds": 120, "episodes": 0},
                                {"at": 5, "kind": "filler", "seconds": 2880, "episodes": 2}])
    assert saved == {"seconds": 3090, "skips": 2, "credits": 1, "filler": 2}
    series = {"s-0001": {"UserData": {"UnplayedItemCount": 4}}, "s-0002": {"UserData": {"UnplayedItemCount": 0}}}
    assert wrapped.unfinished_of(plays, series) == [("s-0001", "Series")]  # Faro and Cobalto were watched whole
    ledger = {"s-0001": {"follow": True, "next": ["2026-12-12", 2, 1]},
              "s-0003": {"follow": True, "next": ["2027-01-05", 1, 4]},
              "s-0004": {"follow": False, "next": ["2026-12-03", 1, 2]}}
    assert wrapped.coming_of(ledger, datetime.date(2026, 12, 1), datetime.date(2027, 1, 1)) ==         [{"id": "s-0001", "date": "2026-12-12", "season": 2, "episode": 1}]
    summary = wrapped.summarize(plays, NOVEMBER, day_of=utc_day)
    summary.update(unfinished=[("f-0009", "Movie")], suggest={"title": "Bruma", "ids": ["x-1"]}, previous={"minutes": 60},
                   coming=[{"id": "s-0003"}], saved=saved)
    assert wrapped.pictured(summary)[:3] == ["s-0001", "f-0001", "f-0002"]
    assert {"f-0009", "x-1", "s-0003"} <= set(wrapped.pictured(summary))
    assert wrapped.cards(summary) == ["hours", "top", "favourites", "genres", "days", "anime", "unfinished", "suggest",
                                      "coming", "versus", "saved", "closing"]
