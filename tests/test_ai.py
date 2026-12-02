"""The AI picks (kodyfin.ai): the Gemini client, what is sent, the answers read back, Dime qué te
apetece's local pre-filter and the daily pass's bookkeeping. Titles are invented; the recorded
answer (fixtures/gemini_daily.json) is Gemini's own to tools/check_gemini.py --live, whose input
holds invented titles only."""

import datetime
import json

import pytest

from kodyfin import ai, serverindex
from kodyfin.discovery import Catalog, History

from conftest import FIXTURES

NOW = datetime.datetime(2026, 11, 29, 10, 0, 0)
TODAY = datetime.date(2026, 11, 29)
KEY = "AQ.made-up-key-for-the-tests-only-not-a-real-one-xx"  # made up, in the newer keys' shape

# The input of tools/check_gemini.py --live, which the recorded answer replies to
LIVE_INPUT = {
    "history": [
        {"title": "Orilla Norte", "year": 2023, "kind": "Series", "genres": ["Drama", "Misterio"], "rating": "love"},
        {"title": "Hielo fino", "year": 2024, "kind": "Movie", "genres": ["Suspense", "Drama"], "rating": "up"},
        {"title": "El faro de las ánimas", "year": 2021, "kind": "Movie", "genres": ["Terror"]},
        {"title": "Cuatro vientos", "year": 2022, "kind": "Series", "genres": ["Comedia"], "rating": "down"},
        {"title": "Ruta 66 al norte", "year": 2020, "kind": "Movie", "genres": ["Aventura", "Comedia"], "trakt": 8}],
    "candidates": [
        {"id": "c1", "title": "Kilómetro 9", "year": 2025, "kind": "Movie", "genres": ["Acción", "Drama"]},
        {"id": "c2", "title": "Doce lunas", "year": 2022, "kind": "Series", "genres": ["Misterio", "Drama"]},
        {"id": "c3", "title": "La risa del faro", "year": 2019, "kind": "Movie", "genres": ["Comedia"]},
        {"id": "c4", "title": "Marea negra", "year": 2024, "kind": "Series", "genres": ["Suspense", "Crimen"]},
        {"id": "c5", "title": "Los años de ceniza", "year": 2018, "kind": "Movie", "genres": ["Drama", "Historia"]},
        {"id": "c6", "title": "Casa Vela", "year": 2026, "kind": "Series", "genres": ["Terror", "Misterio"]},
        {"id": "c7", "title": "Órbita baja", "year": 2023, "kind": "Movie", "genres": ["Ciencia ficción"]},
        {"id": "c8", "title": "El último invierno", "year": 2021, "kind": "Movie", "genres": ["Drama", "Romance"]},
        {"id": "c9", "title": "Sal y cobre", "year": 2025, "kind": "Series", "genres": ["Drama", "Crimen"]},
        {"id": "c10", "title": "Noche de lobos", "year": 2020, "kind": "Movie", "genres": ["Terror", "Suspense"]}],
    "picks": [
        {"id": "p1", "title": "La casa del acantilado", "year": 2024, "kind": "Movie", "genres": ["Misterio", "Drama"]},
        {"id": "p2", "title": "Siete puertas", "year": 2023, "kind": "Series", "genres": ["Fantasía", "Aventura"]}],
}


def series_card(number, title, year, kind, genres, seasons, episodes, minutes, country, premise):
    entry = {"id": "v{}".format(number), "key": "v{}".format(number), "title": title, "year": year,
             "kind": "Series" if kind == "s" else "Movie", "genres": list(genres), "minutes": minutes,
             "countries": [country], "premise": premise}
    if kind == "s":
        entry.update({"seasons": seasons, "episodes": episodes})
    return entry


# The input of tools/check_gemini.py --live --find "serie de terror" --series (its SERIES), which
# fixtures/gemini_series.json replies to: horror series filed as TMDb files them (v1 to v5), others
# filed so that are no horror, and two horror films
SERIES = [series_card(number, *row) for number, row in enumerate([
    ("La casa de los Arrieta", 2024, "s", ("Drama", "Misterio"), 1, 8, 52, "España",
     "Una familia hereda un caserón en Navarra donde los muertos no se han ido."),
    ("Ceniza y hueso", 2023, "s", ("Ciencia ficción", "Drama"), 2, 16, 45, "España",
     "Un brote convierte a los vecinos de un pueblo de Teruel en muertos que caminan."),
    ("Lumbre", 2022, "s", ("Misterio", "Drama"), 1, 6, 50, "España",
     "Un cura joven se enfrenta a una posesión demoníaca en una aldea gallega."),
    ("Marea de sal", 2025, "s", ("Ciencia ficción", "Misterio"), 1, 8, 47, "Corea del Sur",
     "Algo que sale del mar de noche se lleva a los pescadores de una isla."),
    ("Las voces del pozo", 2021, "s", ("Drama", "Misterio"), 1, 10, 42, "Argentina",
     "Una psicóloga oye en las sesiones de un niño la voz de una mujer muerta hace un siglo."),
    ("Distrito Sur", 2024, "s", ("Crimen", "Drama", "Misterio"), 2, 16, 50, "España",
     "Dos inspectoras investigan una red de blanqueo en el puerto de Algeciras."),
    ("Órbita Cero", 2023, "s", ("Ciencia ficción", "Drama"), 1, 10, 55, "Estados Unidos",
     "La tripulación de una nave colonial despierta antes de tiempo y lejos de su destino."),
    ("El reino de las brumas", 2022, "s", ("Ciencia ficción", "Acción"), 3, 24, 48, "Reino Unido",
     "Una princesa y un herrero buscan la espada que devolverá la magia a su reino."),
    ("Cartas a Oporto", 2025, "s", ("Drama",), 1, 8, 44, "Portugal",
     "Dos desconocidos se escriben durante un verano y acaban enamorándose."),
    ("Academia Nocturna", 2024, "s", ("Ciencia ficción", "Comedia", "Drama"), 2, 20, 28, "Estados Unidos",
     "En un internado para jóvenes vampiros, los exámenes son lo que más miedo da."),
    ("La cripta de Soria", 2019, "m", ("Terror",), 0, 0, 94, "España",
     "Tres amigos pasan la noche en una cripta para grabar un vídeo y no todos salen."),
    ("Sangre en el páramo", 2021, "m", ("Terror", "Suspense"), 0, 0, 101, "España",
     "Una pareja que se pierde en un páramo de noche descubre que algo la sigue."),
], 1)]


def recorded():
    return json.loads((FIXTURES / "gemini_daily.json").read_text(encoding="utf-8"))


def answer_of(data, usage=None):
    """A generateContent answer in Google's shape, the model's text being data as JSON."""
    return {"candidates": [{"content": {"parts": [{"text": json.dumps(data, ensure_ascii=False)}], "role": "model"},
                            "finishReason": "STOP", "index": 0}],
            "usageMetadata": usage or {"promptTokenCount": 900, "candidatesTokenCount": 250, "totalTokenCount": 1150},
            "modelVersion": "gemini-3.5-flash-lite"}


def quota_error(delay="21s", per_day=False):
    quota = "GenerateRequestsPerDayPerProjectPerModel-FreeTier" if per_day else \
        "GenerateRequestsPerMinutePerProjectPerModel-FreeTier"
    return {"error": {"code": 429, "message": "You exceeded your current quota.", "status": "RESOURCE_EXHAUSTED",
                      "details": [{"@type": "type.googleapis.com/google.rpc.QuotaFailure",
                                   "violations": [{"quotaMetric": "generativelanguage.googleapis.com/generate_requests",
                                                   "quotaId": quota}]},
                                  {"@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": delay}]}}


class Transport(object):
    """Answers in turn ((status, body) or a callable raising), logging every request."""

    def __init__(self, *answers):
        self.answers, self.calls = list(answers), []

    def __call__(self, method, target, headers, body):
        self.calls.append((method, target, headers, json.loads(body.decode("utf-8")) if body else None))
        status, answer = self.answers.pop(0)
        return status, {}, json.dumps(answer).encode("utf-8")


class Clock(object):
    def __init__(self):
        self.now, self.slept = 0.0, []

    def __call__(self):
        return self.now

    def sleep(self, seconds):
        self.slept.append(seconds)
        self.now += seconds


def client(*answers, model=None):
    transport, clock = Transport(*answers), Clock()
    return ai.Client(KEY, model, transport=transport, sleep=clock.sleep, clock=clock), transport, clock


# ----- the client ---------------------------------------------------------------------------

def test_the_key_goes_in_its_header_never_in_the_url():
    gemini, transport, _ = client((200, answer_of({"elegidas": [], "motivos": []})))
    ai.daily(gemini, LIVE_INPUT)
    method, target, headers, body = transport.calls[0]
    assert method == "POST" and target == "/v1beta/models/gemini-3.5-flash-lite:generateContent"
    assert headers["x-goog-api-key"] == KEY and KEY not in target
    assert body["generationConfig"]["responseFormat"]["text"]["mimeType"] == "APPLICATION_JSON"
    assert body["generationConfig"]["responseFormat"]["text"]["schema"]["required"] == ["elegidas", "motivos"]
    assert body["store"] is False and "thinkingConfig" not in body["generationConfig"]
    assert body["systemInstruction"]["parts"][0]["text"] == ai.SYSTEM


def test_a_larger_model_is_asked_to_think_little():
    gemini, transport, _ = client((200, answer_of({"titulos": []})), model="gemini-3.8-flash")
    ai.ask(gemini, "algo de miedo", [], LIVE_INPUT["candidates"])
    assert transport.calls[0][3]["generationConfig"]["thinkingConfig"] == {"thinkingLevel": "LOW"}
    assert transport.calls[0][1].endswith("/models/gemini-3.8-flash:generateContent")


def test_the_recorded_answer_reads_back_to_the_ids_sent():
    gemini, _, _ = client((200, recorded()))
    result, answer = ai.daily(gemini, LIVE_INPUT)
    assert answer.usage["prompt"] > 0 and answer.tries == 1
    ids = [pick["id"] for pick in result["chosen"]]
    assert ids and set(ids) <= {entry["id"] for entry in LIVE_INPUT["candidates"]}
    assert len(ids) == len(set(ids))
    assert all(pick["reason"] and len(pick["reason"]) <= ai.REASON_LIMIT for pick in result["chosen"])
    assert result["reasons"] == {"p1": "Más misterio, como en «Orilla Norte»", "p2": "Si te gustó «Ruta 66 al norte»"}
    # The model said "Porque os encantó Orilla Norte" four times and "Para pasar miedo juntos" twice:
    # each reason shows once at most, a watched title goes in «», and these titles have no card, so a
    # reason that says no more than a genre ("Para ver ciencia ficción") goes. Recorded when kodyfin
    # spoke in the plural, it reads in the singular
    reasons = [pick["reason"] for pick in result["chosen"]]
    assert reasons == ["Porque te encantó «Orilla Norte»", "Si te gustó «Hielo fino»", "Si te gustó «Ruta 66 al norte»"]


def test_a_per_minute_quota_waits_as_google_says_once():
    gemini, transport, clock = client((429, quota_error("3s")), (200, answer_of({"titulos": [{"n": 1, "motivo": "x y z"}]})))
    reply = ai.ask(gemini, "algo", [], LIVE_INPUT["candidates"])
    assert clock.slept == [3.5] and reply.answer.tries == 2 and len(transport.calls) == 2
    assert reply.picks[0]["id"] == "c1"


def test_the_days_quota_or_a_long_wait_is_not_waited_for():
    gemini, _, clock = client((429, quota_error("40000s", per_day=True)))
    with pytest.raises(ai.AiError) as caught:
        ai.ask(gemini, "algo", [], LIVE_INPUT["candidates"])
    assert caught.value.kind == ai.QUOTA and caught.value.daily and caught.value.retry_after == 40000
    assert clock.slept == []
    gemini, _, clock = client((429, quota_error("30s")))
    with pytest.raises(ai.AiError):
        ai.ask(gemini, "algo", [], LIVE_INPUT["candidates"], budget=ai.ASK_BUDGET)
    assert clock.slept == []  # 30 s is past Buscar's budget


def test_a_busy_gemini_is_tried_again_while_the_budget_lasts():
    busy = (503, {"error": {"code": 503, "status": "UNAVAILABLE", "message": "The model is overloaded."}})
    gemini, _, clock = client(busy, busy, (200, answer_of({"elegidas": [{"n": 1, "motivo": "Si te gustó Hielo fino"}]})))
    result, answer = ai.daily(gemini, dict(LIVE_INPUT, picks=[]))
    assert answer.tries == 3 and len(clock.slept) == 2 and result["chosen"][0]["id"] == "c1"
    gemini, _, clock = client(busy, busy, busy, busy)
    with pytest.raises(ai.AiError) as caught:
        ai.daily(gemini, LIVE_INPUT, budget=5.0)
    assert caught.value.kind == ai.BUSY and sum(clock.slept) <= 5.0


@pytest.mark.parametrize("status, error, kind", [
    (400, {"status": "INVALID_ARGUMENT", "message": "API key not valid. Please pass a valid API key.",
           "details": [{"@type": "type.googleapis.com/google.rpc.ErrorInfo", "reason": "API_KEY_INVALID"}]}, ai.KEY),
    (403, {"status": "PERMISSION_DENIED", "message": "Your API key was reported as leaked."}, ai.KEY),
    (400, {"status": "FAILED_PRECONDITION", "message": "Gemini API free tier is not available in your country."},
     ai.REGION),
    (404, {"status": "NOT_FOUND", "message": "models/gemini-9 is not found"}, ai.MODEL),
    (400, {"status": "INVALID_ARGUMENT", "message": "Invalid JSON payload received."}, ai.REQUEST),
])
def test_googles_errors_say_why(status, error, kind):
    gemini, _, clock = client((status, {"error": dict(error, code=status)}))
    with pytest.raises(ai.AiError) as caught:
        ai.ask(gemini, "algo", [], LIVE_INPUT["candidates"])
    assert caught.value.kind == kind and clock.slept == []
    assert KEY not in str(caught.value)


def test_a_blocked_or_broken_answer_is_no_answer():
    blocked = {"promptFeedback": {"blockReason": "SAFETY"}}
    gemini, _, _ = client((200, blocked))
    with pytest.raises(ai.AiError) as caught:
        ai.ask(gemini, "algo", [], LIVE_INPUT["candidates"])
    assert caught.value.kind == ai.BLOCKED
    cut = {"candidates": [{"content": {"parts": [{"text": '{"titulos": [{"n": 1, "moti'}]}, "finishReason": "MAX_TOKENS"}]}
    gemini, _, _ = client((200, cut))
    with pytest.raises(ai.AiError) as caught:
        ai.ask(gemini, "algo", [], LIVE_INPUT["candidates"])
    assert caught.value.kind == ai.ANSWER


def test_the_keys_check_reads_the_models_description():
    gemini, transport, _ = client((200, {"name": "models/gemini-3.5-flash-lite"}))
    assert gemini.check_key() is True
    assert transport.calls[0][:2] == ("GET", "/v1beta/models/gemini-3.5-flash-lite")
    gemini, _, _ = client((400, {"error": {"code": 400, "status": "INVALID_ARGUMENT", "message": "API key not valid.",
                                           "details": [{"reason": "API_KEY_INVALID"}]}}))
    assert gemini.check_key() is False
    gemini, _, _ = client((503, {"error": {"code": 503, "status": "UNAVAILABLE"}}))
    with pytest.raises(ai.AiError):
        gemini.check_key()


# ----- what Gemini is told -------------------------------------------------------------------

def copy(item_id, library="pelis", kind="Movie", tmdb=None, genres=("Drama",), rating=7.5, year=2020, name=None):
    tmdb = tmdb or item_id
    return (item_id, library, kind, name or "Title " + item_id, year, tmdb, "2025-01-01T00:00:00.0000000Z", 0,
            "{}:tmdb:{}".format(kind, tmdb), serverindex.genre_text(genres), rating)


def history(finished=(), started=(), disliked=(), when=NOW):
    found = History()
    for key in finished:
        found.finished[key] = when
        found.started.add(key)
    found.started.update(started)
    found.disliked.update(disliked)
    return found


def test_the_history_sample_holds_the_rated_and_the_latest():
    rows = [copy("m{}".format(n), name="Seen {}".format(n)) for n in range(70)] + [
        copy("r1", name="Loved"), copy("r2", name="Disliked"), copy("t1", kind="Series", name="On Trakt")]
    catalog = Catalog(rows)
    found = History()
    for n in range(70):
        found.finished["Movie:tmdb:m{}".format(n)] = NOW - datetime.timedelta(days=n)
    found.finished["Movie:tmdb:r1"] = NOW - datetime.timedelta(days=300)
    sample = ai.history_sample(catalog, found, rated={"r1": "love", "r2": "down"},
                               trakt=[{"kind": "Series", "tmdb": "t1", "rating": 8, "at": 1764000000}])
    names = [entry["title"] for entry in sample]
    assert len(sample) == ai.HISTORY
    assert {"Loved", "Disliked", "On Trakt"} <= set(names)  # the rated go, however old
    assert "Seen 0" in names and "Seen 69" not in names
    loved = next(entry for entry in sample if entry["title"] == "Loved")
    assert ai.rating_word(loved) == "Me encanta"
    assert ai.rating_word(next(entry for entry in sample if entry["title"] == "On Trakt")) == "Trakt 8/10"
    # Only what the user approved is kept to be sent: no ids, no keys
    assert all(set(entry) <= {"title", "year", "kind", "genres", "rating", "trakt"} for entry in sample)


def test_the_candidates_are_the_best_left_never_begun_nor_disliked():
    rows = [copy("f{}".format(n), genres=("Terror",), rating=8.0 - n * 0.01) for n in range(40)]
    rows += [copy("s{}".format(n), kind="Series", genres=("Terror",), rating=7.0) for n in range(30)]
    rows += [copy("seen", genres=("Terror",)), copy("bad", genres=("Terror",), rating=9.0),
             copy("kid", library="infantil", genres=("Terror",), rating=9.0)]
    catalog = Catalog(rows, (), {"infantil"})
    found = history(finished=["Movie:tmdb:seen"], disliked=["Movie:tmdb:bad"])
    data = ai.daily_input(catalog, found, {"Terror": 1.0}, TODAY, NOW, taken={"Movie:tmdb:f0"},
                          picks=[("Movie:tmdb:f1", "f1")], uhd=lambda key: key == "Movie:tmdb:f2")
    ids = [entry["id"] for entry in data["candidates"]]
    assert len(ids) == ai.CANDIDATES
    assert not {"f0", "seen", "bad", "kid"} & set(ids)
    assert sum(1 for entry in data["candidates"] if entry["kind"] == "Series") >= int(ai.CANDIDATES * ai.SERIES_SHARE)
    assert data["picks"][0]["id"] == "f1" and data["4k"] == ["f2"]
    assert "Movie:tmdb:seen" in data["started"] and data["disliked"] == ["Movie:tmdb:bad"]


def test_the_prompt_numbers_titles_and_holds_no_id():
    system, prompt, schema = ai.daily_prompt(LIVE_INPUT)
    assert "1. Kilómetro 9 (2025) · película · Acción, Drama" in prompt
    assert "11. La casa del acantilado (2024) · película · Misterio, Drama" in prompt
    assert "- Orilla Norte (2023) · serie · Drama, Misterio · Me encanta" in prompt
    assert "- Ruta 66 al norte (2020) · película · Aventura, Comedia · Trakt 8/10" in prompt
    for entry in LIVE_INPUT["candidates"] + LIVE_INPUT["picks"]:
        assert '"{}"'.format(entry["id"]) not in prompt and " {} ".format(entry["id"]) not in prompt
    chosen = schema["properties"]["elegidas"]["items"]["properties"]["n"]
    reasons = schema["properties"]["motivos"]["items"]["properties"]["n"]
    assert (chosen["minimum"], chosen["maximum"]) == (1, 10) and (reasons["minimum"], reasons["maximum"]) == (11, 12)
    assert "servidor" in system  # only to forbid it


def test_numbers_outside_the_list_and_repeats_are_dropped():
    answer = {"elegidas": [{"n": 3, "motivo": "Para reír juntos."}, {"n": 99, "motivo": "Inventada"},
                           {"n": 3, "motivo": "Otra vez"}, {"n": 0, "motivo": "Cero"}, {"n": "2", "motivo": "Texto"},
                           {"n": 2.0, "motivo": "«Más misterio, como en Orilla Norte»"},
                           {"n": 4, "motivo": "Lo mejor de tu servidor"},
                           {"n": 5, "motivo": "Como viste Los años de ceniza, te gustará"},
                           {"n": 6, "motivo": "Porque viste Mar de fondo"},
                           {"n": 9, "motivo": "Porque te gustó Hielo fino"}],
              "motivos": [{"n": 1, "motivo": "No es un pick"}, {"n": 12, "motivo": "Fantasía para el finde"}]}
    result = ai.daily_result(answer, LIVE_INPUT)
    assert result["chosen"] == [{"id": "c3", "reason": "Para reír juntos"},
                                {"id": "c2", "reason": "Más misterio, como en «Orilla Norte»"},
                                {"id": "c9", "reason": "Porque te gustó «Hielo fino»"}]
    assert result["reasons"] == {}  # "Fantasía para el finde" says no more than a genre, and the picks have no card


@pytest.mark.parametrize("reason, kept", [
    ("Terror para no dormir", "Terror para no dormir"),
    ("  un plan de sofá y manta.  ", "Un plan de sofá y manta"),
    ("Imprescindible en el catálogo", ""),
    ("El número uno de la lista", ""),
    ("Una " + "historia muy larga " * 6, None),
    ("Del director de «Hielo fino».", "Del director de «Hielo fino»"),  # a title at the end keeps its quotes
    ("«Terror en el faro»", "Terror en el faro"),
])
def test_reasons_are_cleaned(reason, kept):
    cleaned = ai.clean_reason(reason)
    if kept is None:
        assert len(cleaned) <= ai.REASON_LIMIT and cleaned.endswith("…")
    else:
        assert cleaned == kept


# ----- Dime qué te apetece -------------------------------------------------------------------

@pytest.mark.parametrize("request_, kinds, genres, years, short, kids", [
    ("algo de miedo cortito", ("Movie", "Series"), ("Terror",), None, True, False),
    ("una serie para reír", ("Series",), ("Comedia",), None, False, False),
    ("una peli de los 80", ("Movie",), (), (1980, 1989), False, False),
    ("algo ochentero de aventuras", ("Movie", "Series"), ("Aventura",), (1980, 1989), False, False),
    ("una película para ver con los niños", ("Movie",), ("Familia",), None, False, True),
    ("algo clásico de vaqueros", ("Movie", "Series"), ("Western",), (1900, 1996), False, False),
    ("una peli para ver con mi madre", ("Movie",), (), None, False, False),
])
def test_a_request_is_read_locally(request_, kinds, genres, years, short, kids):
    wish = ai.read_wish(request_, today=TODAY)
    assert (wish.kinds, wish.genres, wish.years, wish.short, wish.kids) == (kinds, genres, years, short, kids)


def pool_catalog():
    rows = [copy("arcane", kind="Series", genres=("Animación", "Ciencia ficción", "Acción"), name="Arcane", year=2021),
            copy("a2", kind="Series", genres=("Animación", "Acción"), name="Fuego azul"),
            copy("a3", kind="Movie", genres=("Animación", "Acción"), name="Fuego azul: la película"),
            copy("h1", genres=("Terror",), name="Noche de lobos", rating=7.9),
            copy("h2", genres=("Drama", "Misterio", "Suspense", "Terror"), name="La casa vacía", rating=7.0),
            copy("h3", kind="Series", genres=("Terror",), name="Casa Vela", rating=7.2),
            copy("kid", library="infantil", genres=("Familia", "Animación"), name="Pelusa y Rayo"),
            copy("fam", genres=("Familia", "Comedia"), name="La tía de Cádiz"),
            copy("seen", genres=("Terror",), name="Ya vista"), copy("old", genres=("Western",), year=1962)]
    return Catalog(rows, (), {"infantil"})


def test_the_pool_offers_what_the_wish_names():
    pool = ai.Pool(pool_catalog(), started={"Movie:tmdb:seen"})
    scary = pool.candidates(pool.wish("algo de miedo", TODAY))
    assert scary[0] == "Movie:tmdb:h1" and "Movie:tmdb:seen" not in scary
    # The titles of the genre itself first; then a series filed under a stand-in of Terror (Ciencia
    # ficción: TMDb gives series no Terror), for Gemini to judge by its card
    assert set(scary[:3]) == {"Movie:tmdb:h1", "Movie:tmdb:h2", "Series:tmdb:h3"} and scary[3:] == ["Series:tmdb:arcane"]
    # The genre named goes first in what is sent, so Gemini sees why it is there
    entry = next(entry for entry in pool.entries(scary, pool.wish("algo de miedo", TODAY)) if entry["id"] == "h2")
    assert entry["genres"] == ["Terror", "Drama", "Misterio"] and set(entry) == {"title", "year", "kind", "genres",
                                                                                  "key", "id", "score"}
    like = pool.wish("una serie como Arcane", TODAY)
    assert like.like == "Series:tmdb:arcane"
    assert pool.candidates(like)[0] == "Series:tmdb:a2" and "Series:tmdb:arcane" not in pool.candidates(like)
    assert pool.candidates(pool.wish("algo del oeste antiguo", TODAY)) == ["Movie:tmdb:old"]


def stand_in_catalog():
    """Series as TMDb files them (no Romance, Terror or Suspense but on a stray few), and films."""
    rows = [copy("kd", kind="Series", genres=("Drama",), name="Luna de Seúl", rating=8.4),
            copy("kc", kind="Series", genres=("Comedia", "Drama"), name="Café de medianoche", rating=7.6),
            copy("tn", kind="Series", genres=("Telenovela",), name="Corazón de sal", rating=6.4),
            copy("sr", kind="Series", genres=("Drama", "Romance"), name="Cartas a Lisboa", rating=6.0),
            copy("sc", kind="Series", genres=("Comedia",), name="La oficina del quinto", rating=8.0),
            copy("cr", kind="Series", genres=("Crimen",), name="Distrito norte", rating=8.8),
            copy("my", kind="Series", genres=("Misterio", "Ciencia ficción"), name="La casa del lago", rating=7.9),
            copy("fr", genres=("Romance", "Drama"), name="Verano en Oporto", rating=7.0),
            copy("fd", genres=("Drama",), name="La fábrica", rating=8.6),
            copy("fh", genres=("Terror",), name="La cripta", rating=6.8)]
    return Catalog(rows)


def test_a_series_meets_a_film_genre_by_what_tmdb_files_series_under():
    pool = ai.Pool(stand_in_catalog())
    # Only one series carries Romance: it goes first, then those filed as dramas or soaps, the best
    # rated first; a crime series and the films stay out
    assert pool.candidates(pool.wish("series de amor", TODAY)) == [
        "Series:tmdb:sr", "Series:tmdb:kd", "Series:tmdb:kc", "Series:tmdb:tn"]
    # A romantic comedy: comedy and drama together first (as TMDb files one), then those of one of
    # the genres named, the best rated first, and the dramas and soaps alone after them
    assert pool.candidates(pool.wish("una serie de comedia romántica", TODAY)) == [
        "Series:tmdb:kc", "Series:tmdb:sc", "Series:tmdb:sr", "Series:tmdb:kd", "Series:tmdb:tn"]
    assert pool.candidates(pool.wish("una serie de terror", TODAY)) == ["Series:tmdb:my"]
    assert pool.candidates(pool.wish("una serie de suspense", TODAY)) == ["Series:tmdb:cr", "Series:tmdb:my"]
    # Films carry their genres: unchanged; a mixed request keeps the genre's own titles first
    assert pool.candidates(pool.wish("una peli romántica", TODAY)) == ["Movie:tmdb:fr"]
    mixed = pool.candidates(pool.wish("algo romántico", TODAY))
    assert mixed[:2] == ["Movie:tmdb:fr", "Series:tmdb:sr"] and set(mixed[2:]) == {
        "Series:tmdb:kd", "Series:tmdb:kc", "Series:tmdb:tn"}


@pytest.mark.parametrize("premise, genres", [
    ("Un pueblo costero donde los fantasmas de los ahogados vuelven cada invierno.", ["Terror"]),
    ("A widow is haunted by her late husband.", ["Terror"]),
    ("Dos desconocidos se enamoran en Seúl.", ["Romance"]),
    ("An unlikely couple falls in love.", ["Romance"]),
    ("Un comando persigue a un terrorista por Europa.", []),  # a terrorist is no horror
    ("Una espía del Reino Unido.", ["Suspense"]),  # nor a kingdom a fantasy
    ("Poseidón y los dioses del Olimpo.", []),
    ("Realmente quiere volver a una escuela concertada.", []),  # Spanish words under English stems
    ("A doctor demonstrates a cure on the spectrum.", []),
    ("Una joven bruja aprende magia en una escuela.", ["Fantasía"]),
    ("Una intriga palaciega del siglo XVIII.", ["Historia"]),
    ("Una start-up del siglo XXI, basada en hechos reales.", []),  # the present day, true events: no period
    ("Un hacker ha pirateado su cerebro.", []),
    ("Una banda de rock busca su primer éxito.", ["Música"]),
    ("", []),
])
def test_a_premise_reads_as_the_genres_series_never_carry(premise, genres):
    assert ai.premise_genres(premise) == genres


def test_the_childrens_libraries_come_in_only_when_asked_for():
    pool = ai.Pool(pool_catalog())
    family = pool.candidates(pool.wish("una peli familiar", TODAY))
    assert "Movie:tmdb:fam" in family and "Movie:tmdb:kid" not in family
    assert "Movie:tmdb:kid" in pool.candidates(pool.wish("algo para los niños", TODAY))


def test_a_short_wish_keeps_the_short_ones():
    pool = ai.Pool(pool_catalog())
    keys = ["Movie:tmdb:h1", "Movie:tmdb:h2", "Series:tmdb:h3", "Movie:tmdb:fam"]
    minutes = {"h1": 95, "h2": 128, "h3": 42, "fam": None}
    runtimes = {item_id: value * 600000000 for item_id, value in minutes.items() if value}
    assert pool.short_only(keys, runtimes) == ["Movie:tmdb:h1"]  # a 42-minute episode is no short series


def test_an_ask_reads_back_its_titles():
    pool = ai.Pool(pool_catalog())
    pool.cards = {"h1": {"Id": "h1", "Type": "Movie", "RunTimeTicks": 92 * 600000000, "ProductionLocations": ["Spain"],
                         "Overview": "Una familia se encierra en su casa de campo mientras algo acecha en el bosque."},
                  "h3": {"Id": "h3", "Type": "Series", "ChildCount": 1, "RecursiveItemCount": 8,
                         "Overview": "Un faro abandonado guarda las voces de quienes lo habitaron."}}
    candidates = pool.entries(["Movie:tmdb:h1", "Series:tmdb:h3"])
    gemini, transport, _ = client((200, answer_of({"titulos": [{"n": 2, "motivo": "Si te gustó Arcane"},
                                                               {"n": 1, "motivo": "Terror cortito para esta noche"},
                                                               {"n": 7, "motivo": "Fuera"}]})))
    history_ = [{"title": "Arcane", "year": 2021, "kind": "Series", "genres": ["Animación"], "rating": "up"}]
    reply = ai.ask(gemini, "algo de «miedo» cortito", history_, candidates)
    # Arcane is nothing like a horror series, and the second only says the request again: each gives way
    # to a reason made of its card
    assert [(pick["id"], pick["reason"]) for pick in reply.picks] == [("h3", "Una temporada, 8 episodios"),
                                                                      ("h1", "Hora y media de terror")]
    line = next(text for text in transport.calls[0][3]["contents"][0]["parts"][0]["text"].splitlines()
                if text.startswith("1. "))
    assert line == ("1. Noche de lobos (2020) · película · Terror · 92 min · TMDb 7,9 · la mejor nota de 2020 "
                    "entre tus películas · país: España · de qué va: Una familia se encierra en su casa de campo "
                    "mientras algo acecha en el bosque.")
    assert reply.guesses == [] and not reply.sure  # a mood: no «pide», nothing recognised
    prompt = transport.calls[0][3]["contents"][0]["parts"][0]["text"]
    assert 'Lo que pide: «algo de "miedo" cortito»' in prompt and "- Arcane (2021) · serie · Animación · Me gusta" in prompt
    schema = transport.calls[0][3]["generationConfig"]["responseFormat"]["text"]["schema"]
    assert list(schema["properties"]) == ["pide", "busca", "seguro", "titulos"]  # the order it answers in
    assert schema["properties"]["titulos"]["maxItems"] == ai.ASK_LIMIT
    assert transport.calls[0][3]["systemInstruction"]["parts"][0]["text"] == ai.ASK_SYSTEM


def test_the_ask_system_differs_from_the_daily_one_only_in_its_first_rule():
    daily, ask = ai.SYSTEM.splitlines(), ai.ASK_SYSTEM.splitlines()
    assert [n for n, (one, other) in enumerate(zip(daily, ask)) if one != other] == [2]
    assert "busca" in ask[2] and len(daily) == len(ask)


def recognised(busca, pide="titulo", sure=True, titulos=()):
    return answer_of({"pide": pide, "busca": busca, "seguro": sure, "titulos": list(titulos)})


def test_a_request_that_describes_a_title_brings_gemini_s_guesses():
    candidates = ai.Pool(pool_catalog()).entries(["Movie:tmdb:h1", "Series:tmdb:h3"])
    gemini, _, _ = client((200, recognised(
        [{"titulo": "Groundhog Day", "titulo_es": "Atrapado en el tiempo", "año": 1993, "tipo": "película",
          "pista": "un día que se repite"},
         {"titulo": "Groundhog Day", "titulo_es": "Atrapado en el tiempo", "año": 1993, "tipo": "película"}],
        titulos=[{"n": 1, "motivo": "Otro día que no se acaba"}])))
    reply = ai.ask(gemini, "la peli en la que un tío revive el mismo día", [], candidates)
    assert reply.sure and reply.guesses == [ai.Guess("Atrapado en el tiempo", "Groundhog Day", 1993, "Movie",
                                                     "Un día que se repite")]  # the same title once
    assert [pick["id"] for pick in reply.picks] == ["h1"]


@pytest.mark.parametrize("entry, guess", [
    ({"titulo": "Supernatural", "titulo_es": "Sobrenatural", "año": 2005, "tipo": "serie"},
     ai.Guess("Sobrenatural", "Supernatural", 2005, "Series", "")),
    ({"titulo": "Old Boy", "titulo_es": "", "año": 2003.0, "tipo": "Película"},
     ai.Guess("Old Boy", "Old Boy", 2003, "Movie", "")),
    ({"titulo": "Future", "titulo_es": "Futuro", "año": 2999, "tipo": "película", "pista": "Futuro y pasado"},
     ai.Guess("Futuro", "Future", None, "Movie", "")),  # no such year; the clue gives the title away
    ({"titulo": "", "titulo_es": "", "año": 2001, "tipo": "película"}, None),
])
def test_a_guess_is_read_with_care(entry, guess):
    found = ai.guesses_of({"pide": "titulo", "busca": [entry]}, this_year=2026)
    assert found == ([guess] if guess else [])


def test_a_mood_names_no_title_whatever_it_says():
    data = {"pide": "ganas", "busca": [{"titulo": "Arcane", "titulo_es": "Arcane", "año": 2021, "tipo": "serie"}]}
    assert ai.guesses_of(data) == [] and ai.guesses_of({"busca": data["busca"]}) == []


# ----- the cache and the daily pass -----------------------------------------------------------

def test_the_cache_is_whole_and_of_its_server(tmp_path):
    path = str(tmp_path / ai.FILENAME)
    record = ai.fresh_record("server-a", {"day": "2026-11-29", "made": "2026-11-29T10:00:00Z"}, NOW)
    ai.write(path, record)
    assert ai.read(path, "server-a")["state"] == ai.PENDING
    assert ai.read(path, "server-b") is None
    assert ai.chosen(record) == [] and ai.reason_for(record, "p1") == ""
    ai.settle(record, KEY, None, NOW, {"chosen": [{"id": "c1", "reason": "Uno"}], "reasons": {"p1": "Dos"}})
    assert ai.chosen(record) == [("c1", "Uno")] and ai.reason_for(record, "p1") == "Dos"
    assert ai.without_disliked(record, ["c1", "c1-copy"]) and ai.chosen(record) == []
    assert not ai.without_disliked(record, ["zz"])


def test_reasons_kept_in_the_plural_read_in_the_singular():
    # Written before 30 November 2026, when kodyfin spoke in the plural, they stay until the next day's
    # answer: Inicio shows them in the singular meanwhile
    record = ai.fresh_record("s", {"day": "2026-11-30", "made": "2026-11-30T03:00:00Z"}, NOW)
    ai.settle(record, KEY, None, NOW, {"chosen": [{"id": "c1", "reason": "Porque visteis «Orilla Norte»"}],
                                       "reasons": {"p1": "La mejor nota de 2019 que tenéis"}})
    assert ai.chosen(record) == [("c1", "Porque viste «Orilla Norte»")]
    assert ai.reason_for(record, "p1") == "La mejor nota de 2019 que tienes"


def test_the_prompts_speak_to_the_viewer_in_the_singular():
    for system in (ai.SYSTEM, ai.ASK_SYSTEM):
        assert "habla de tú, en singular" in system and "«Porque viste …», «Si te gustó …»" in system
        assert not any(word in system for word in ("pareja", "visteis", "os gustó", "os encantó", "tenéis"))
    assert "le vayan a encantar" in ai.CHOSEN_TASK and "Lo que pide:" in ai.ASK_TASK


def test_the_daily_pass_asks_once_and_again_only_when_it_failed_or_the_key_changed():
    record = ai.fresh_record("s", {"day": "2026-11-29", "made": "2026-11-29T10:00:00Z"}, NOW)
    assert ai.due(record, KEY, None, True, NOW)
    assert not ai.due(record, "", None, True, NOW) and not ai.due(record, KEY, None, False, NOW)
    ai.settle(record, KEY, None, NOW, error=ai.AiError(ai.BUSY, "503"))
    assert record["state"] == ai.BUSY and record["retry"] == "2026-11-29T11:00:00Z"
    assert not ai.due(record, KEY, None, True, NOW + datetime.timedelta(minutes=30))
    assert ai.due(record, KEY, None, True, NOW + datetime.timedelta(hours=1))
    assert ai.due(record, "another-key", None, True, NOW)
    ai.settle(record, KEY, None, NOW, error=ai.AiError(ai.QUOTA, "429", retry_after=4 * 3600, daily=True))
    assert record["retry"] == "2026-11-29T14:00:00Z" and record["tries"] == 2
    for _ in range(ai.TRIES_A_DAY):
        ai.settle(record, KEY, None, NOW, error=ai.AiError(ai.BUSY, "503"))
    assert not ai.due(record, KEY, None, True, NOW + datetime.timedelta(days=1))
    ai.settle(record, KEY, None, NOW, {"chosen": [], "reasons": {}})
    assert record["state"] == ai.OK and not ai.due(record, KEY, None, True, NOW)
    assert ai.due(record, KEY, "gemini-3.8-flash", True, NOW)
    ai.settle(record, KEY, None, NOW, on=False)
    assert record["state"] == ai.OFF and ai.due(record, KEY, None, True, NOW)


@pytest.mark.parametrize("reason, honest", [
    ("Porque te encantó Hereditario de 2018", "Porque viste «Hereditario»"),  # watched, never rated
    ("Si te gustó Ruta 66 al norte (2020)", "Si te gustó «Ruta 66 al norte»"),  # Trakt 8: a like
    ("Porque te encantó Hielo fino", "Porque viste «Hielo fino»"),  # Me gusta is no Me encanta
    ("Te encantó «Hielo fino»: aquí hay más", "Viste «Hielo fino»: aquí hay más"),
    ("Porque te encantó Orilla Norte", "Porque te encantó «Orilla Norte»"),
    ("Si te ha gustado «Hereditario»", "Si viste «Hereditario»"),  # the perfect too
    ("Terror de 2018 para no dormir", "Terror de 2018 para no dormir"),
    ("Si te encantó el terror", ""),  # a liking of nothing watched
    # The plural kodyfin spoke in before 30 November 2026: checked all the same, and in the singular
    ("Porque os encantó Hielo fino", "Porque viste «Hielo fino»"),
    ("Si os gustó Ruta 66 al norte (2020)", "Si te gustó «Ruta 66 al norte»"),
    ("Si os encantó el terror", ""),
])
def test_a_reason_claims_no_more_than_the_ratings_say(reason, honest):
    from kodyfin import reasons
    history_ = LIVE_INPUT["history"] + [{"title": "Hereditario", "year": 2018, "kind": "Movie", "genres": ["Terror"]}]
    entry = {"title": "Casa Vela", "year": 2018, "kind": "Series", "genres": ["Terror", "Drama", "Aventura"]}
    assert reasons.check(reason, entry, history_) == honest


def test_a_long_request_keeps_its_end_in_two_lines():
    from kodyfin import fit
    short = ai.request_shown("algo de miedo cortito")
    assert short == "algo de miedo cortito|"
    long = ai.request_shown("una peli para ver con mi madre que no dure mucho y que sea de risa, de las de antes")
    assert long.startswith(fit.ELLIPSIS) and long.endswith("de las de antes|")
    assert fit.fits(long, "inter-semibold", 34, 496, 2)


def test_a_requests_own_words_find_titles_by_name():
    rows = [copy("x{}".format(n), genres=("Drama",), rating=8.5, name="Gran drama {}".format(n)) for n in range(200)]
    rows += [copy("xmas", genres=("Comedia",), rating=6.2, name="Una Navidad en casa"),
             copy("noel", kind="Series", genres=("Familia",), rating=6.0, name="Navidades con Noel")]
    pool = ai.Pool(Catalog(rows))
    wish = pool.wish("algo navideño para ver juntos", TODAY)
    assert wish.words == ("navid",)
    found = pool.candidates(wish)
    assert found[:2] == ["Movie:tmdb:xmas", "Series:tmdb:noel"]
    assert ai.read_wish("una serie como Arcane", {"arcane": "k"}, TODAY).words == ()
    assert ai.read_wish("algo de miedo para esta noche", today=TODAY).words == ()


def test_a_request_for_a_genre_series_never_carry_tells_gemini_how_they_are_filed():
    note = ai.series_note(ai.read_wish("serie de terror", today=TODAY), SERIES)
    assert note == ("Las series no llevan nunca el género «Terror» en sus datos: TMDb no se lo da a ninguna, y las "
                    "archiva como «Misterio» o «Ciencia ficción». Decide si una serie es de «Terror» por lo que sabes "
                    "de ella y por de qué va, no por los géneros que lleva, y elige todas las que lo sean y solo esas.")
    two = ai.series_note(ai.read_wish("una serie de comedia romántica de terror", today=TODAY), SERIES)
    assert "los géneros «Terror» ni «Romance»" in two and "es de «Terror» o de «Romance»" in two
    assert "las de «Romance» como «Drama» o «Telenovela»" in two
    assert ai.series_note(ai.read_wish("algo de miedo", today=TODAY), SERIES)  # mixed: its series too
    # Not for films alone, a genre series carry, no series among the candidates, or no wish
    assert ai.series_note(ai.read_wish("una peli de terror", today=TODAY), SERIES) == ""
    assert ai.series_note(ai.read_wish("una serie de crímenes", today=TODAY), SERIES) == ""
    assert ai.series_note(ai.read_wish("algo de miedo", today=TODAY), SERIES[10:]) == ""
    assert ai.series_note(None, SERIES) == ""


def test_the_recorded_series_answer_keeps_the_horror_series_and_nothing_else():
    """Gemini's own answer (tools/check_gemini.py --live --find "serie de terror" --series, on the
    invented series, with the note): four of the five horror series filed under Drama, Misterio or
    Ciencia ficción, none of the series that are no horror, no film. Without the note it had kept
    three, leaving out both filed under Ciencia ficción."""
    answer = json.loads((FIXTURES / "gemini_series.json").read_text(encoding="utf-8"))
    gemini, transport, _ = client((200, answer))
    wish = ai.read_wish("serie de terror", today=TODAY)
    reply = ai.ask(gemini, "serie de terror", LIVE_INPUT["history"], SERIES, wish=wish)
    assert [pick["id"] for pick in reply.picks] == ["v1", "v2", "v3", "v5"]
    prompt = transport.calls[0][3]["contents"][0]["parts"][0]["text"]
    assert prompt.endswith("\n\n" + ai.series_note(wish, SERIES))
    # Without a wish (Buscar always passes one), the prompt is as before
    gemini, transport, _ = client((200, answer))
    ai.ask(gemini, "serie de terror", LIVE_INPUT["history"], SERIES)
    assert "Las series no llevan" not in transport.calls[0][3]["contents"][0]["parts"][0]["text"]


def test_the_recorded_find_answer_reads_back_to_a_guess_and_the_ids_sent():
    """Gemini's own answer (tools/check_gemini.py --live --find, on the invented titles) to a request
    that describes a film it knows."""
    answer = json.loads((FIXTURES / "gemini_find.json").read_text(encoding="utf-8"))
    gemini, _, _ = client((200, answer))
    reply = ai.ask(gemini, "la peli en la que un tío revive el mismo día una y otra vez", LIVE_INPUT["history"],
                   LIVE_INPUT["candidates"])
    assert reply.sure and [(guess.title, guess.original, guess.year, guess.kind) for guess in reply.guesses] == [
        ("Atrapado en el tiempo", "Groundhog Day", 1993, "Movie")]
    assert reply.guesses[0].clue == "Un meteorólogo repite la misma jornada"
    assert [pick["id"] for pick in reply.picks] == ["c7"]


# ----- the cards of the daily input ---------------------------------------------------------------

def test_the_daily_input_gives_its_titles_their_cards_and_links_to_what_was_watched():
    rows = [copy("f{}".format(n), genres=("Terror",), rating=8.0 - n * 0.01, year=2024, name="Faro {}".format(n))
            for n in range(30)]
    rows += [copy("seen", genres=("Terror",), name="El faro de las ánimas", year=2021),
             copy("anime", kind="Series", library="anime", genres=("Animación", "Drama"), rating=7.6, year=2022,
                  name="Doce lunas")]
    catalog = Catalog(rows)
    found = history(finished=["Movie:tmdb:seen"])
    people = {"f0": [{"Name": "Inés Galván", "Type": "Director"}, {"Name": "Lena Ortiz", "Type": "Actor"}],
              "seen": [{"Name": "Inés Galván", "Type": "Director"}, {"Name": "Bruno Sal", "Type": "Actor"}]}
    asked = []

    def facts(ids):
        asked.append(list(ids))
        return [{"Id": item_id, "Type": "Series" if item_id == "anime" else "Movie", "RunTimeTicks": 95 * 600000000,
                 "Overview": "Un faro guarda las voces de los náufragos. Nadie sale igual.",
                 "People": people.get(item_id, []), "ChildCount": 1, "RecursiveItemCount": 12} for item_id in ids]
    data = ai.daily_input(catalog, found, {"Terror": 1.0, "Animación": 0.5, "Drama": 0.5}, TODAY, NOW, facts=facts,
                          anime={"Series:tmdb:anime"})
    assert len(asked) == 1 and "seen" in asked[0]  # one request: the candidates and the history's copies
    first = next(entry for entry in data["candidates"] if entry["id"] == "f0")
    assert first["minutes"] == 95 and first["score"] == 8.0 and first["best"]  # the best of 2024
    assert first["premise"] == "Un faro guarda las voces de los náufragos."
    assert first["links"] == [["Inés Galván", "director", "El faro de las ánimas"]]
    series = next(entry for entry in data["candidates"] if entry["id"] == "anime")
    assert series["anime"] and series["episodes"] == 12 and "minutes" in series
    seen = data["history"][0]
    assert seen["directors"] == ["Inés Galván"] and seen["cast"] == ["Bruno Sal"]  # kept here, not all sent
    system, prompt, _ = ai.daily_prompt(data)
    # The history names a person only for a link; a candidate's line carries its card
    assert "- El faro de las ánimas (2021) · película · Terror · dirige Inés Galván" in prompt
    assert "Bruno Sal" not in prompt
    assert "vínculo: de Inés Galván, que dirigió «El faro de las ánimas»" in prompt
    for entry in data["candidates"]:
        assert " {} ".format(entry["id"]) not in prompt.replace("anime ·", "") and entry["key"] not in prompt


def test_without_cards_the_input_is_as_before():
    rows = [copy("f{}".format(n), genres=("Terror",), rating=8.0 - n * 0.01) for n in range(30)]
    data = ai.daily_input(Catalog(rows), history(), {"Terror": 1.0}, TODAY, NOW)
    assert all(set(entry) <= {"title", "year", "kind", "genres", "key", "id"} for entry in data["candidates"])


def test_the_cards_for_buscar_come_once_and_a_failure_leaves_them_out():
    from kodyfin import aisearch, jellyfin

    class Api(object):
        def __init__(self, fail=False):
            self.fail, self.asked = fail, []

        def facts(self, ids, people=True):
            self.asked.append((list(ids), people))
            if self.fail:
                raise jellyfin.JellyfinError("GET /Items: HTTP 500", 500)
            return [{"Id": item_id, "Type": "Movie", "RunTimeTicks": 88 * 600000000,
                     "Overview": "Una noche en el bosque."} for item_id in ids if item_id != "h2"]
    pool = ai.Pool(pool_catalog())
    api = Api()
    keys = ["Movie:tmdb:h1", "Movie:tmdb:h2", "Series:tmdb:h3"]
    entries = aisearch.cards(pool, keys, pool.wish("algo de miedo", TODAY), api)
    assert [entry.get("minutes") for entry in entries] == [88, None, 88]
    assert api.asked == [(["h1", "h2", "h3"], False)]  # without people: the heavy part
    aisearch.cards(pool, keys, None, api)
    assert len(api.asked) == 1  # kept for the window's other questions, the one left out too
    broken = ai.Pool(pool_catalog())
    assert [entry.get("minutes") for entry in aisearch.cards(broken, keys, None, Api(fail=True))] == [None] * 3


def test_a_short_wish_takes_its_runtimes_from_the_cards():
    class Api(object):
        def facts(self, ids, people=True):
            minutes = {"h1": 95, "h2": 128, "h3": 25}
            return [{"Id": item_id, "Type": "Movie", "RunTimeTicks": minutes[item_id] * 600000000}
                    for item_id in ids if item_id in minutes]
    pool = ai.Pool(pool_catalog())
    assert pool.short(["Movie:tmdb:h1", "Movie:tmdb:h2", "Series:tmdb:h3", "Movie:tmdb:fam"], Api()) == [
        "Movie:tmdb:h1", "Series:tmdb:h3"]
    assert pool.cards["fam"] == {}  # asked about, the server had nothing


# ----- the service's turn --------------------------------------------------------------------------

def turn():
    clock = Clock()
    return ai.Turn(gap=4.0, wait=10.0, clock=clock, sleep=clock.sleep), clock


def test_the_turn_paces_the_service_s_requests():
    gate, clock = turn()
    with gate:
        assert gate.locked()
        clock.now += 1.0  # the request
    assert not gate.locked()
    clock.now += 1.0
    with gate:
        pass
    assert clock.slept == [3.0]  # four seconds after the last one ended
    clock.now += 60.0
    with gate:
        pass
    assert clock.slept == [3.0]  # long after: at once


def test_a_minute_s_429_holds_every_later_turn_back_and_is_said_at_once():
    gate, clock = turn()
    with pytest.raises(ai.AiError):
        with gate:
            raise ai.AiError(ai.QUOTA, "429", 429, retry_after=30.0)
    clock.now += 5.0
    with pytest.raises(ai.AiError) as caught:
        with gate:
            pytest.fail("no request may go")
    assert caught.value.kind == ai.QUOTA and 24.0 <= caught.value.retry_after <= 25.0
    assert not gate.locked() and clock.slept == []  # nobody sleeps that long
    clock.now += 20.0
    with gate:
        pass
    assert clock.slept == [5.0]  # within the turn's wait: it waits
    # The day's quota holds nobody back: another model may have its own
    gate, clock = turn()
    with pytest.raises(ai.AiError):
        with gate:
            raise ai.AiError(ai.QUOTA, "429", 429, retry_after=40000.0, daily=True)
    with gate:
        pass
    assert clock.slept == [4.0]


def test_the_turn_is_one_request_at_a_time():
    import threading
    gate = ai.Turn(gap=0.0)
    inside, release, order = threading.Event(), threading.Event(), []

    def first():
        with gate:
            order.append("first in")
            inside.set()
            release.wait(5)
            order.append("first out")

    def second():
        with gate:
            order.append("second in")
    one = threading.Thread(target=first)
    one.start()
    inside.wait(5)
    two = threading.Thread(target=second)
    two.start()
    two.join(0.2)
    assert order == ["first in"] and two.is_alive()  # it waits for its turn
    release.set()
    one.join(5)
    two.join(5)
    assert order == ["first in", "first out", "second in"]


def test_the_titles_of_the_users_services_are_chosen_apart_after_the_servers():
    """Buscar with the user's services: among 150 of the server's, Gemini filled its picks with them alone (two live
    requests of 1 December 2026), so the services' titles, numbered after them, are chosen apart («servicios»):
    the server's picks stay first and each list keeps to its own numbers."""
    pool = ai.Pool(pool_catalog())
    mine = pool.entries(["Movie:tmdb:h1", "Series:tmdb:h3"])
    theirs = [ai.outside_entry({"kind": "Movie", "tmdb": "900301", "title": "Verano en rojo", "year": 2022,
                                "genres": ["Comedia"], "rating": 7.1, "premise": "Dos hermanas heredan un chiringuito."}),
              ai.outside_entry({"kind": "Series", "tmdb": "900302", "title": "Verano infinito", "year": 2024,
                                "genres": ["Drama"], "rating": 7.4, "premise": "Un pueblo de costa y su verano."})]
    gemini, transport, _ = client((200, answer_of({
        "pide": "ganas", "busca": [], "seguro": False,
        "titulos": [{"n": 3, "motivo": "Fuera de los suyos"}, {"n": 2, "motivo": ""}, {"n": 1, "motivo": ""}],
        "servicios": [{"n": 4, "motivo": "Un pueblo de costa en verano"}, {"n": 1, "motivo": "De los suyos no"},
                      {"n": 3, "motivo": "Dos hermanas y un chiringuito"}]})))
    reply = ai.ask(gemini, "algo de verano", [], mine + theirs, theirs=2)
    assert [pick["id"] for pick in reply.picks] == ["h3", "h1", "Series:900302", "Movie:900301"]
    prompt = transport.calls[0][3]["contents"][0]["parts"][0]["text"]
    assert "Los títulos del 3 al 4 no están aquí" in prompt and "En «titulos» elige solo del 1 al 2" in prompt
    assert "hasta 2 del 3 al 4" in prompt
    assert "4. Verano infinito (2024) · serie · Drama · TMDb 7,4 · de qué va: Un pueblo de costa y su verano." in prompt
    schema = transport.calls[0][3]["generationConfig"]["responseFormat"]["text"]["schema"]
    assert schema["required"][-1] == "servicios" and schema["properties"]["servicios"]["maxItems"] == 2
    # Without titles of the user's services the request is as it was
    gemini, transport, _ = client((200, answer_of({"pide": "ganas", "busca": [], "seguro": False, "titulos": []})))
    ai.ask(gemini, "algo de verano", [], mine)
    schema = transport.calls[0][3]["generationConfig"]["responseFormat"]["text"]["schema"]
    assert "servicios" not in schema["properties"]
    assert "plataformas" not in transport.calls[0][3]["contents"][0]["parts"][0]["text"]


# ----- a request's length, "ligero", the series under way and the dozen (Buscar's AI row) ------------------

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
    from kodyfin import searchservices
    wish = ai.read_wish("algo de menos de una hora")
    assert searchservices.discover_plan(wish) == []  # only the server's runtimes are known


def test_an_ask_sends_the_series_under_way_and_asks_for_a_dozen():
    pool = ai.Pool(pool_catalog())
    server = pool.entries(["Movie:tmdb:h1", "Series:tmdb:h3", "Movie:tmdb:fam"])
    theirs = [ai.outside_entry({"kind": "Movie", "tmdb": "900001", "title": "Verano en Lisboa", "year": 2024,
                                "genres": ["Comedia"], "rating": 7.1, "premise": "Tres amigas en Lisboa."})]
    gemini, transport, _ = client((200, answer_of({
        "pide": "ganas", "busca": [], "seguro": False,
        "titulos": [{"n": 3, "motivo": "Comedia con una tía de Cádiz"}, {"n": 1, "motivo": "Uno"},
                    {"n": 4, "motivo": "No es del servidor"}, {"n": 9, "motivo": "Fuera"}],
        "servicios": [{"n": 4, "motivo": "Tres amigas en Lisboa"}, {"n": 1, "motivo": "Del servidor"}]})))
    history_ = [{"title": "Orilla Norte", "year": 2023, "kind": "Series", "genres": ["Drama", "Misterio"],
                 "rating": "love"}]
    watching = [{"title": "Cobalto", "year": 2025, "kind": "Series", "genres": ["Animación", "Acción"]}]
    reply = ai.ask(gemini, "algo «ligero»", history_, server + theirs, theirs=1, watching=watching)
    assert [pick["id"] for pick in reply.picks] == ["fam", "h1", "Movie:900001"]
    body = transport.calls[0][3]
    assert body["generationConfig"]["temperature"] == ai.ASK_TEMPERATURE == 0.4
    prompt = body["contents"][0]["parts"][0]["text"]
    assert ai.WATCHING_HEADING + "\n- Cobalto (2025) · serie · Animación, Acción" in prompt
    assert "los 3 que mejor encajen" in prompt and "fam" not in prompt  # a dozen at most; numbers, never ids
    schema = body["generationConfig"]["responseFormat"]["text"]["schema"]
    assert schema["properties"]["titulos"]["maxItems"] == ai.ASK_LIMIT == 12
