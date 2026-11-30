"""The themed rows of Inicio (kodyfin.themes, in kodyfin.ai's daily pass): what Gemini is asked,
its answer read back with no repeats and honest names, the last good set carried while a day's
request fails, and the rows folded with no key or the switch off. Titles are invented; the recorded
answer (fixtures/gemini_themes.json) is Gemini's own to tools/check_gemini.py --live, whose input
(THEMES_INPUT, below as there) holds invented titles only."""

import datetime
import json

import pytest

from kodyfin import ai, serverindex, themes
from kodyfin.discovery import Catalog, History

from conftest import FIXTURES

NOW = datetime.datetime(2026, 11, 30, 10, 0, 0)
TODAY = datetime.date(2026, 11, 30)
KEY = "AQ.made-up-key-for-the-tests-only-not-a-real-one-xx"  # made up, in the newer keys' shape


def invented(prefix, rows):
    return [{"id": "{}{}".format(prefix, n), "key": "{}{}".format(prefix, n), "title": title, "year": year,
             "kind": "Series" if kind == "s" else "Movie", "genres": list(genres)}
            for n, (title, year, kind, genres) in enumerate(rows, 1)]


# tools/check_gemini.py's LIVE_INPUT and THEMES_INPUT, which the recorded answer replies to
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
MORE = invented("t", [
    ("Andén 4", 2024, "m", ("Suspense", "Crimen")), ("Ciudad dormida", 2023, "s", ("Suspense", "Drama")),
    ("Línea roja en Bilbao", 2022, "m", ("Suspense", "Acción")), ("Niebla en Lugo", 2025, "s", ("Misterio", "Suspense")),
    ("Cuarenta horas", 2021, "m", ("Suspense", "Crimen")), ("El testigo del faro", 2020, "m", ("Misterio", "Suspense")),
    ("Marea baja", 2024, "s", ("Crimen", "Suspense")), ("Frontera de sal", 2019, "m", ("Suspense", "Acción")),
    ("El último tren a Soria", 2023, "m", ("Suspense",)), ("Sombras en Triana", 2022, "s", ("Crimen", "Misterio")),
    ("Código Ámbar", 2025, "m", ("Suspense", "Acción")), ("La décima llamada", 2021, "m", ("Suspense", "Terror")),
    ("Puerto Escondido 7", 2026, "s", ("Crimen", "Suspense")), ("Ojos de cristal", 2018, "m", ("Suspense", "Misterio")),
]) + invented("h", [
    ("Mi suegra y otros desastres", 2022, "m", ("Comedia",)), ("Vecinos de rellano", 2021, "s", ("Comedia",)),
    ("La boda de Paqui", 2023, "m", ("Comedia", "Romance")), ("El gran atasco", 2019, "m", ("Comedia",)),
    ("Pisos compartidos", 2024, "s", ("Comedia",)), ("Domingo de paella", 2020, "m", ("Comedia", "Familia")),
    ("Casi famosos en Cuenca", 2023, "m", ("Comedia",)), ("La oficina de Lucas", 2022, "s", ("Comedia",)),
    ("Un verano en Peñíscola", 2018, "m", ("Comedia", "Romance")), ("Turno de noche", 2025, "s", ("Comedia",)),
    ("Abuelos al poder", 2021, "m", ("Comedia",)), ("El karaoke de los martes", 2024, "m", ("Comedia", "Música")),
    ("Tres bodas y un perro", 2020, "m", ("Comedia", "Romance")), ("Club de lectura", 2026, "s", ("Comedia", "Drama")),
    ("Pueblo pequeño, lío grande", 2023, "s", ("Comedia",)),
]) + invented("a", [
    ("Hoshikaze", 2023, "s", ("Animación", "Aventura", "Fantasía")), ("Kitsune no Michi", 2021, "s", ("Animación", "Fantasía")),
    ("Ryūsei Brigade", 2024, "s", ("Animación", "Acción", "Ciencia ficción")),
    ("Tsuki to Ame", 2022, "s", ("Animación", "Drama", "Romance")), ("Kōtetsu Hearts", 2025, "s", ("Animación", "Acción")),
    ("Shiroi Neko Café", 2020, "s", ("Animación", "Comedia")), ("Yume no Kakera", 2019, "m", ("Animación", "Fantasía", "Drama")),
    ("Hibana Academy", 2023, "s", ("Animación", "Acción", "Comedia")), ("Sora no Tsubasa", 2026, "s", ("Animación", "Aventura")),
    ("Kagerō Station", 2021, "m", ("Animación", "Ciencia ficción")), ("Mangetsu Hunters", 2024, "s", ("Animación", "Acción", "Terror")),
    ("Umi no Uta", 2022, "m", ("Animación", "Drama", "Música")),
])
THEMES_INPUT = dict(LIVE_INPUT, history=LIVE_INPUT["history"] + [
    {"title": "Kaze no Tabibito", "year": 2023, "kind": "Series", "genres": ["Animación", "Aventura"], "rating": "love"}],
    more=MORE, avoid=["Para una noche de lluvia"], day="2026-11-30")

THRILLERS = ["t{}".format(n) for n in range(1, 15)]
COMEDIES = ["h{}".format(n) for n in range(1, 16)]


def recorded():
    return json.loads((FIXTURES / "gemini_themes.json").read_text(encoding="utf-8"))


def answer_of(data):
    return {"candidates": [{"content": {"parts": [{"text": json.dumps(data, ensure_ascii=False)}], "role": "model"},
                            "finishReason": "STOP", "index": 0}],
            "usageMetadata": {"promptTokenCount": 2000, "candidatesTokenCount": 500, "totalTokenCount": 2500},
            "modelVersion": "gemini-3.5-flash-lite"}


class Transport(object):
    def __init__(self, *answers):
        self.answers, self.calls = list(answers), []

    def __call__(self, method, target, headers, body):
        self.calls.append(json.loads(body.decode("utf-8")) if body else None)
        status, answer = self.answers.pop(0)
        return status, {}, json.dumps(answer).encode("utf-8")


def gemini(*answers):
    transport = Transport(*answers)
    return ai.Client(KEY, transport=transport, sleep=lambda seconds: None), transport


def number(item_id, data=THEMES_INPUT):
    """The number the prompt gives a title."""
    return [entry["id"] for entry in themes.offered(data)].index(item_id) + 1


def theme(name, ids, data=THEMES_INPUT):
    return {"nombre": name, "titulos": [number(item_id, data) for item_id in ids]}


# ----- what Gemini is asked ------------------------------------------------------------------

def test_the_themes_choose_among_every_candidate_and_the_picks_come_last():
    system, prompt, schema = ai.daily_prompt(THEMES_INPUT)
    assert "1. Kilómetro 9 (2025) · película · Acción, Drama" in prompt
    assert "11. Andén 4 (2024) · película · Suspense, Crimen" in prompt
    assert "52. La casa del acantilado (2024) · película · Misterio, Drama" in prompt
    assert "«Filas temáticas»" in prompt and "del 1 al 51" in prompt and "del 52 al 53" in prompt
    assert "«Para una noche de lluvia»" in prompt  # a name of the last days, not to say again
    properties = schema["properties"]
    assert schema["required"] == ["elegidas", "motivos", "temas"]
    assert properties["elegidas"]["items"]["properties"]["n"]["maximum"] == 10  # Elegidas para ti's own
    assert (properties["motivos"]["items"]["properties"]["n"]["minimum"],
            properties["motivos"]["items"]["properties"]["n"]["maximum"]) == (52, 53)
    rows = properties["temas"]
    assert rows["maxItems"] == themes.COUNT and rows["items"]["properties"]["titulos"]["maxItems"] == themes.MOST
    assert rows["items"]["properties"]["titulos"]["items"]["maximum"] == 51
    # Nothing but the titles' data and numbers: no ids, no keys
    for entry in themes.offered(THEMES_INPUT) + THEMES_INPUT["picks"]:
        assert '"{}"'.format(entry["id"]) not in prompt and " {} ".format(entry["id"]) not in prompt


def test_without_enough_titles_nothing_is_asked_of_themes():
    system, prompt, schema = ai.daily_prompt(LIVE_INPUT)
    assert "temas" not in schema["properties"] and "Filas temáticas" not in prompt
    assert ai.daily_result({"elegidas": []}, LIVE_INPUT)["themes"] == []


# ----- the answer read back ------------------------------------------------------------------

def test_the_recorded_answer_keeps_its_honest_theme_and_drops_the_other():
    client, transport = gemini((200, recorded()))
    result, answer = ai.daily(client, THEMES_INPUT)
    assert transport.calls[0]["generationConfig"]["maxOutputTokens"] == ai.DAILY_OUTPUT
    assert answer.usage["prompt"] > 0
    names = [row["name"] for row in result["themes"]]
    # "Animación fantástica y de aventuras" held comedies and dramas: half its titles are neither
    assert names == ["Misterios y suspense para el fin de semana"]
    kept = result["themes"][0]
    assert kept["ids"] == THRILLERS and kept["keys"] == THRILLERS and "short" not in kept
    chosen = {pick["id"] for pick in result["chosen"]}
    assert chosen and not chosen & set(kept["ids"]) and not {"p1", "p2"} & set(kept["ids"])


def test_no_title_shows_twice():
    elegidas = [{"n": 1, "motivo": "Para pasar miedo"}, {"n": 2, "motivo": "Más misterio, como en Orilla Norte"}]
    answer = {"elegidas": elegidas, "motivos": [], "temas": [
        # Elegidas para ti's own (Doce lunas), a pick's number (52), one outside the list, a title twice
        {"nombre": "Thrillers que no te dejan respirar",
         "titulos": [2, 52, 99, 0, "3"] + [number(item_id) for item_id in THRILLERS[:12]] + [number("t1")]},
        # the same titles again: what an earlier theme took goes, and this one is left with too few
        theme("Suspense para una noche en vela", THRILLERS[:6] + ["c4", "c6"]),
        theme("Comedias para reír juntos", COMEDIES)]}
    result = ai.daily_result(answer, THEMES_INPUT)
    assert [row["name"] for row in result["themes"]] == ["Thrillers que no te dejan respirar",
                                                         "Comedias para reír juntos"]
    first, second = result["themes"]
    assert first["ids"] == THRILLERS[:12]
    assert second["ids"] == COMEDIES[:themes.MOST]  # 15 at most
    shown = [item_id for row in result["themes"] for item_id in row["ids"]] + [pick["id"] for pick in result["chosen"]]
    assert len(shown) == len(set(shown))


def test_a_theme_left_with_too_few_titles_goes():
    answer = {"temas": [theme("Comedias para reír juntos", COMEDIES[:themes.LEAST - 1]),
                        theme("Thrillers que no te dejan respirar", THRILLERS[:themes.LEAST])]}
    assert [row["name"] for row in ai.daily_result(answer, THEMES_INPUT)["themes"]] == [
        "Thrillers que no te dejan respirar"]


def test_three_themes_at_most():
    data = dict(THEMES_INPUT, more=MORE + invented("x", [("Extra {}".format(n), 2020, "m", ("Comedia",))
                                                         for n in range(20)]))
    extra = ["x{}".format(n) for n in range(1, 21)]
    answer = {"temas": [theme("Thrillers que no te dejan respirar", THRILLERS[:10], data),
                        theme("Comedias para reír juntos", COMEDIES[:10], data),
                        theme("Más comedias para el domingo", extra[:10], data),
                        theme("Y comedias para el lunes", extra[10:], data)]}
    assert len(ai.daily_result(answer, data)["themes"]) == themes.COUNT


@pytest.mark.parametrize("name, kept", [
    ("  «Thrillers que no te dejan respirar.»  ", "Thrillers que no te dejan respirar"),
    ("para una noche de tormenta", "Para una noche de tormenta"),
    ("[B]Para una noche de tormenta[/B]", "Para una noche de tormenta"),  # no Kodi formatting
    ("Lo mejor del suspense para vosotros", ""),  # praise
    ("Joyas escondidas del catálogo", ""),  # praise, and the catalogue
    ("Thrillers", ""),  # only a genre
    ("Terror", ""),  # too short
    ("Series de suspense", ""),  # a kind and a genre, nothing more
    ("Suspense de los 90", ""),  # a genre and a decade
    ("Si os gustó Orilla Norte", ""),  # a title the household watched
    ("Si te gustó Orilla Norte", ""),
    ("Un thriller que se alarga y se alarga sin parar nunca jamás", ""),  # too long
    # In the singular: kodyfin never speaks to the viewer in the plural
    ("Series de misterio para vuestras tardes", "Series de misterio para tus tardes"),
    ("Thrillers que os dejarán sin aliento", "Thrillers que te dejarán sin aliento"),
])
def test_names_are_cleaned(name, kept):
    assert themes.clean_name(name, themes.watched_names(THEMES_INPUT["history"])) == kept


def test_a_name_kept_in_the_plural_reads_in_the_singular():
    # Named before 30 November 2026, it may stay for a few days (carry): it shows in the singular
    record = {"state": ai.OK, "themes": [{"name": "Series de misterio para vuestras tardes", "ids": ["t1"], "4k": []}]}
    assert [row["name"] for row in themes.shown(record)] == ["Series de misterio para tus tardes"]
    assert record["themes"][0]["name"] == "Series de misterio para vuestras tardes"  # the record as it was


def test_a_name_said_lately_or_twice_goes():
    answer = {"temas": [theme("Para una noche de lluvia", THRILLERS[:10]),  # said the last days
                        theme("Comedias para reír juntos", COMEDIES[:10]),
                        theme("comedias para reír juntos", COMEDIES[10:] + THRILLERS[10:])]}
    assert [row["name"] for row in ai.daily_result(answer, THEMES_INPUT)["themes"]] == ["Comedias para reír juntos"]


@pytest.mark.parametrize("name, ids, kept", [
    # a kind: only series stay (5 of the thrillers)
    ("Series de suspense para engancharse", THRILLERS, ["t2", "t4", "t7", "t10", "t13"]),
    # a genre: comedies only
    ("Comedias para reír juntos", THRILLERS[:3] + COMEDIES[:12], COMEDIES[:12]),
    # anime, and genres listed with "y": each an anime, fantasy (or its neighbour) or adventure
    ("Anime fantástico y de aventuras", ["a{}".format(n) for n in range(1, 13)], ["a1", "a2", "a3", "a7", "a9", "a10"]),
    # genres stacked: each both
    ("Comedias románticas para dos", COMEDIES, ["h3", "h9", "h13"]),
    # recent ones: from three years back
    ("Suspense reciente para el sofá", THRILLERS, ["t1", "t2", "t4", "t7", "t9", "t11", "t13"]),
])
def test_a_name_keeps_only_the_titles_it_is_true_of(name, ids, kept):
    claim = themes.claims(name, TODAY)
    titles = {entry["id"]: entry for entry in themes.offered(THEMES_INPUT)}
    assert [item_id for item_id in ids if themes.fits(titles[item_id], claim)] == kept


def test_decades_and_classics_are_years():
    assert themes.claims("Terror ochentero para valientes", TODAY).years == (1980, 1989)
    assert themes.claims("Comedias de los 90 para reír", TODAY).years == (1990, 1999)
    assert themes.claims("Clásicos para una tarde de domingo", TODAY).years == (1900, 2001)
    assert themes.claims("Para una noche de lluvia", TODAY) == themes.Claim(("Movie", "Series"), [], None, False)


def test_how_many_episodes_cannot_be_said_and_short_is_checked_as_the_row_lists():
    assert themes.claims("Series de una sola temporada", TODAY) is None
    assert themes.claims("Anime corto para empezar", TODAY).short
    answer = {"temas": [theme("Comedias cortas para un rato", COMEDIES[:12])]}
    made = ai.daily_result(answer, THEMES_INPUT)["themes"][0]
    assert made["short"] is True
    minutes = {"h{}".format(n): (85 if n % 4 else 130) for n in range(1, 13)}  # h4, h8 and h12 run long

    def item(item_id, kind="Movie"):
        return {"Id": item_id, "Type": kind, "RunTimeTicks": minutes[item_id] * 600000000}
    items = [item(item_id, "Series" if item_id in ("h2", "h5", "h8", "h10") else "Movie") for item_id in made["ids"]]
    for entry in items:
        if entry["Type"] == "Series":
            entry["RunTimeTicks"] = 25 * 600000000  # a series runs short by its episodes
    listed = themes.listed(made, items)
    assert [entry["Id"] for entry in listed] == [i for i in made["ids"] if i not in ("h4", "h12")]
    assert themes.listed(made, items[:themes.LEAST - 1]) == []  # too few short ones: the row folds
    assert themes.listed({"ids": ["x"]}, items) == items  # a theme that says nothing of length


# ----- day after day ---------------------------------------------------------------------------

def ok(record, themes_=(), chosen=()):
    return ai.settle(record, KEY, None, NOW, {"chosen": list(chosen), "reasons": {}, "themes": list(themes_)})


def made(name, ids):
    return {"name": name, "ids": list(ids), "keys": list(ids), "4k": list(ids[:1])}


def today_input(day="2026-11-30", elsewhere=(), started=(), disliked=()):
    return dict(THEMES_INPUT, day=day, made=day + "T09:00:00Z", elsewhere=list(elsewhere), started=list(started),
                disliked=list(disliked), avoid=[])


def test_a_new_day_carries_the_last_good_set_until_its_answer_comes():
    yesterday = ai.fresh_record("s", today_input("2026-11-29"), NOW)
    ok(yesterday, [made("Thrillers que no te dejan respirar", THRILLERS), made("Comedias para reír juntos", COMEDIES)])
    assert yesterday["themes_day"] == "2026-11-29"
    assert yesterday["names"] == ["Thrillers que no te dejan respirar", "Comedias para reír juntos"]
    # Today another row shows t1, t2 was begun and h1 disliked: they leave; Comedias keeps 14
    data = today_input(elsewhere=["t1"], started=["t2", "t3", "t4", "t5"], disliked=["h1"])
    record = ai.fresh_record("s", data, NOW, previous=yesterday)
    assert data["avoid"] == ["Thrillers que no te dejan respirar", "Comedias para reír juntos"]
    assert [row["name"] for row in themes.shown(record)] == ["Comedias para reír juntos"]  # thrillers: 9 left
    assert record["themes"][0]["ids"] == COMEDIES[1:] and record["themes"][0]["4k"] == []
    assert record["themes_day"] == "2026-11-29" and record["state"] == ai.PENDING
    # Today's request fails: the carried set stays
    ai.settle(record, KEY, None, NOW, error=ai.AiError(ai.QUOTA, "429", daily=True))
    assert [row["name"] for row in themes.shown(record)] == ["Comedias para reír juntos"]
    # It succeeds later: today's replace them, and their names are remembered first
    ok(record, [made("Anime para empezar", ["a{}".format(n) for n in range(1, 11)])])
    assert [row["name"] for row in themes.shown(record)] == ["Anime para empezar"]
    assert record["themes_day"] == "2026-11-30"
    assert record["names"][:2] == ["Anime para empezar", "Thrillers que no te dejan respirar"]


def test_an_answer_without_themes_keeps_the_carried_set_less_elegidas_para_ti():
    yesterday = ai.fresh_record("s", today_input("2026-11-29"), NOW)
    ok(yesterday, [made("Comedias para reír juntos", COMEDIES)])
    record = ai.fresh_record("s", today_input(), NOW, previous=yesterday)
    ok(record, chosen=[{"id": "h3", "reason": "Para reír juntos"}])  # today's Elegidas took h3
    assert record["themes"][0]["ids"] == [item_id for item_id in COMEDIES if item_id != "h3"]
    ok(record, chosen=[{"id": item_id, "reason": "Para reír"} for item_id in COMEDIES[:6]])
    assert themes.shown(record) == [] and record["themes_day"] == ""  # 9 left: it goes


def test_an_old_set_is_not_carried():
    old = ai.fresh_record("s", today_input("2026-11-26"), NOW)
    ok(old, [made("Comedias para reír juntos", COMEDIES)])
    assert ai.fresh_record("s", today_input("2026-11-29"), NOW, previous=old)["themes"]  # 3 days
    assert ai.fresh_record("s", today_input("2026-11-30"), NOW, previous=old)["themes"] == []  # 4 days


def test_no_key_or_the_switch_off_folds_the_rows_away():
    record = ai.fresh_record("s", today_input(), NOW)
    ok(record, [made("Comedias para reír juntos", COMEDIES)])
    assert themes.shown(record)
    ai.settle(record, "", None, NOW)
    assert record["state"] == ai.NO_KEY and themes.shown(record) == [] and record["themes"] == []
    ok(record, [made("Comedias para reír juntos", COMEDIES)])
    ai.settle(record, KEY, None, NOW, on=False)
    assert record["state"] == ai.OFF and themes.shown(record) == []
    # Nothing carries to the next day either
    assert ai.fresh_record("s", today_input("2026-12-01"), NOW, previous=record)["themes"] == []
    assert themes.shown(None) == [] and themes.shown({"state": ai.OFF, "themes": [made("x y z w", COMEDIES)]}) == []


def test_no_me_gusta_takes_a_title_out_of_the_rows():
    record = ai.fresh_record("s", today_input(), NOW)
    ok(record, [made("Comedias para reír juntos", COMEDIES)])
    assert ai.without_disliked(record, ["h2", "h2-copy"])
    assert record["themes"][0]["ids"] == [item_id for item_id in COMEDIES if item_id != "h2"]
    assert not ai.without_disliked(record, ["zz"])


def test_names_remembered_are_few_and_said_once():
    names = themes.remembered(["Uno para hoy", "Dos para hoy"], ["dos para hoy", "Tres de ayer"] +
                              ["Viejo {}".format(n) for n in range(20)])
    assert names[:3] == ["Uno para hoy", "Dos para hoy", "Tres de ayer"] and len(names) == themes.MEMORY


# ----- the input -------------------------------------------------------------------------------

def copy(item_id, library="pelis", kind="Movie", genres=("Drama",), rating=7.5, year=2020):
    return (item_id, library, kind, "Title " + item_id, year, item_id, "2025-01-01T00:00:00.0000000Z", 0,
            "{}:tmdb:{}".format(kind, item_id), serverindex.genre_text(genres), rating)


def test_the_input_holds_the_themes_candidates_after_elegidas_para_tis():
    rows = [copy("f{}".format(n), genres=("Terror",), rating=8.0 - n * 0.001) for n in range(150)]
    rows += [copy("s{}".format(n), kind="Series", genres=("Comedia",), rating=7.5) for n in range(80)]
    rows += [copy("kid{}".format(n), library="infantil", genres=("Terror",), rating=9.0) for n in range(5)]
    catalog = Catalog(rows, (), {"infantil"})
    found = History()
    found.started.add("Movie:tmdb:f3")
    found.disliked.add("Movie:tmdb:f4")
    data = ai.daily_input(catalog, found, {"Terror": 1.0, "Comedia": 0.6}, TODAY, NOW, taken={"Movie:tmdb:f0"},
                          skip={"Movie:tmdb:f1"}, picks=[("Movie:tmdb:f0", "f0")],
                          uhd=lambda key: key == "Movie:tmdb:f9")
    candidates = {entry["key"] for entry in data["candidates"]}
    more = [entry["key"] for entry in data["more"]]
    assert len(data["candidates"]) == ai.CANDIDATES and len(more) == themes.POOL
    assert not candidates & set(more) and len(more) == len(set(more))
    left_out = {"Movie:tmdb:f0", "Movie:tmdb:f1", "Movie:tmdb:f3", "Movie:tmdb:f4"}
    assert not left_out & (candidates | set(more))
    assert not any(key.startswith("Movie:tmdb:kid") for key in candidates | set(more))  # children's libraries
    assert sum(1 for entry in data["more"] if entry["kind"] == "Series") >= int(themes.POOL * ai.SERIES_SHARE)
    assert data["elsewhere"] == ["Movie:tmdb:f0", "Movie:tmdb:f1"]
    assert "f9" in data["4k"]


def outside_title(tmdb_id, title, kind="Movie", genres=("Suspense", "Crimen"), rating=7.6):
    """A title of the user's services as the daily rows keep it (kodyfin.outside), invented."""
    return {"kind": kind, "tmdb": tmdb_id, "title": title, "year": 2024, "genres": list(genres), "rating": rating,
            "votes": 900, "overview": "Inventada: nunca va a Google.", "poster": "/o.jpg", "service": "netflix",
            "offer": "flatrate", "logo": "/n.png"}


def test_a_theme_may_take_titles_of_the_users_services_sent_as_any_title():
    others = [ai.outside_entry(outside_title("900991", "Muelle 12")),
              ai.outside_entry(outside_title("900992", "Costa de plomo", kind="Series"))]
    data = dict(THEMES_INPUT, more=MORE + others)
    # In the prompt, only the title, year, type, genres and TMDb rating: never its plot nor its service
    system, prompt, schema = ai.daily_prompt(data)
    sent = [text for text in prompt.splitlines() if "Muelle 12" in text][0]
    assert sent.endswith("Muelle 12 (2024) · película · Suspense, Crimen · TMDb 7,6")
    assert "Inventada" not in prompt and "netflix" not in sent.lower() and "/o.jpg" not in prompt
    first = len(LIVE_INPUT["candidates"]) + len(MORE) + 1
    answer = {"temas": [{"nombre": "Thrillers que no te dejan respirar",
                         "titulos": [11, 12, 13, 14, 15, 16, 17, 18, 19, first, first + 1]}]}
    theme = themes.read(answer["temas"], data)[0]
    assert theme["ids"][-2:] == ["Movie:900991", "Series:900992"]
    assert theme["cards"]["Movie:900991"]["service"] == "netflix"  # for the plugin, after the server's
    # A theme that says its titles are short takes none of theirs: the plugin checks only the server's runtimes
    short = {"temas": [{"nombre": "Thrillers cortos para hoy", "titulos": [11, 12, 13, 14, 15, 16, 17, 18, 19, 20,
                                                                          first]}]}
    read = themes.read(short["temas"], data)
    assert read and "Movie:900991" not in read[0]["ids"] and "cards" not in read[0]
