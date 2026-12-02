"""¿Qué vemos? (kodyfin.quevemos, kodyfin.ai.couple): the request read locally (a length, "ligero"), the
threes, Jellyfin first, what is left out, and Gemini's request and answer. Titles and ids are invented."""

import pytest

from kodyfin import ai, quevemos, searchservices
from test_ai import answer_of, client, pool_catalog

HISTORY = [{"title": "Orilla Norte", "year": 2023, "kind": "Series", "genres": ["Drama", "Misterio"], "rating": "love"},
           {"title": "Cuatro vientos", "year": 2022, "kind": "Series", "genres": ["Comedia"]}]


@pytest.mark.parametrize("request_, minutes", [
    ("algo ligero de menos de una hora que no hayamos visto", 60),
    ("una peli de hora y media como mucho", 90),
    ("una serie con episodios de media hora", 33),
    ("algo de menos de 45 minutos", 45),
    ("unos 90 minutos de risa", 99),
    ("algo de mas de una hora", None),
    ("una de miedo para esta noche", None),
])
def test_a_request_may_set_how_long_a_title_runs(request_, minutes):
    assert ai.minutes_in(ai.plain(request_)) == minutes


def test_a_light_request_under_an_hour_is_read_locally():
    wish = ai.read_wish("algo ligero de menos de una hora que no hayamos visto")
    assert wish.genres == ("Comedia",) and wish.minutes == 60 and not wish.short
    assert wish.words == ()  # neither the length nor "hayamos visto" names a title


def test_a_length_keeps_films_and_episodes_that_fit_it():
    pool = ai.Pool(pool_catalog())
    keys = ["Movie:tmdb:h1", "Movie:tmdb:h2", "Series:tmdb:h3", "Movie:tmdb:fam"]
    runtimes = {item_id: value * 600000000 for item_id, value in {"h1": 95, "h2": 58, "h3": 42, "fam": 61}.items()}
    assert pool.short_only(keys, runtimes, minutes=60, short=False) == ["Movie:tmdb:h2", "Series:tmdb:h3"]
    runtimes["h2"] = 9 * 600000000  # a short subject is no evening's film
    assert pool.short_only(keys, runtimes, minutes=60, short=False) == ["Series:tmdb:h3"]
    # "cortita de menos de una hora": the shorter of both limits, an episode of 42 minutes is no short one
    runtimes["h2"] = 58 * 600000000
    assert pool.short_only(keys, runtimes, minutes=60, short=True) == ["Movie:tmdb:h2"]


def test_a_length_asks_the_user_services_nothing():
    wish = ai.read_wish("algo de menos de una hora")
    assert searchservices.discover_plan(wish) == []  # only the server's runtimes are known


def test_threes_open_with_the_servers_titles_and_take_one_of_the_services_at_most():
    server, outside = ["s1", "s2", "s3", "s4", "s5"], ["o1", "o2", "o3"]
    assert quevemos.sets(server, outside) == [["s1", "s2", "o1"], ["s3", "s4", "o2"], ["s5"]]
    assert quevemos.sets(["s1"], outside) == [["s1"]]  # never half theirs
    assert quevemos.sets([], outside) == []  # never a three of theirs alone
    assert quevemos.sets(["s1", "s2", "s3", "s4"]) == [["s1", "s2", "s3"], ["s4"]]


class Catalog(object):
    by_tmdb = {("Movie", "603"): "Movie:tmdb:603", ("Series", "1396"): "Series:tmdb:1396"}


def test_what_was_watched_put_aside_under_way_or_shown_is_left_out():
    left = quevemos.left_out(Catalog(), {"Movie:603", "Series:999"}, ["Series:tmdb:777"], {"Movie:tmdb:1"})
    assert left == {"Movie:tmdb:603", "Series:tmdb:777", "Movie:tmdb:1"}


def test_the_series_under_way_come_from_seguir_viendo_each_once():
    items = [{"Type": "Episode", "Id": "e1", "SeriesId": "s1"}, {"Type": "Movie", "Id": "m1"},
             {"Type": "Episode", "Id": "e2", "SeriesId": "s1"}, {"Type": "Episode", "Id": "e3", "SeriesId": "unknown"}]
    assert quevemos.watching(items, {"s1": "Series:tmdb:1", "m1": "Movie:tmdb:2"}) == ["Series:tmdb:1",
                                                                                     "Movie:tmdb:2"]


def candidates():
    pool = ai.Pool(pool_catalog())
    server = pool.entries(["Movie:tmdb:h1", "Series:tmdb:h3", "Movie:tmdb:fam"])
    theirs = [ai.outside_entry({"kind": "Movie", "tmdb": "900001", "title": "Verano en Lisboa", "year": 2024,
                                "genres": ["Comedia"], "rating": 7.1, "premise": "Tres amigas en Lisboa."})]
    return server, theirs


def test_the_couples_request_reads_back_the_servers_picks_then_the_services():
    server, theirs = candidates()
    gemini, transport, _ = client((200, answer_of({
        "titulos": [{"n": 3, "motivo": "Comedia con una tía de Cádiz"}, {"n": 1, "motivo": "Uno"},
                    {"n": 4, "motivo": "No es del servidor"}, {"n": 9, "motivo": "Fuera"}],
        "servicios": [{"n": 4, "motivo": "Tres amigas en Lisboa"}, {"n": 1, "motivo": "Del servidor"}]})))
    watching = [{"title": "Cobalto", "year": 2025, "kind": "Series", "genres": ["Animación", "Acción"]}]
    picks, answer = ai.couple(gemini, "algo «ligero»", HISTORY, server + theirs, theirs=1, watching=watching)
    assert [pick["id"] for pick in picks] == ["fam", "h1", "Movie:900001"]
    assert answer.usage["prompt"] == 900
    body = transport.calls[0][3]
    assert body["generationConfig"]["temperature"] == ai.COUPLE_TEMPERATURE == 0.4
    prompt = body["contents"][0]["parts"][0]["text"]
    assert 'Lo que les apetece ver esta vez: «algo "ligero"»' in prompt
    assert "- Orilla Norte (2023) · serie · Drama, Misterio · Me encanta" in prompt
    assert ai.WATCHING_HEADING + "\n- Cobalto (2025) · serie · Animación, Acción" in prompt
    assert "Los títulos del 4 al 4 no están aquí" in prompt and "fam" not in prompt  # numbers, never ids
    schema = body["generationConfig"]["responseFormat"]["text"]["schema"]
    assert schema["properties"]["titulos"]["maxItems"] == ai.COUPLE_PICKS
    assert schema["properties"]["servicios"]["maxItems"] == 1
    assert body["systemInstruction"]["parts"][0]["text"] == ai.SYSTEM


def test_without_the_servers_titles_nothing_is_asked():
    _, theirs = candidates()
    gemini, transport, _ = client()
    assert ai.couple(gemini, "algo ligero", HISTORY, theirs, theirs=1) == ([], None)
    assert transport.calls == []
