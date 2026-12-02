"""Buscar's AI row (kodyfin.aisearch): which queries may go to Gemini, when, and what a title it
recognised comes to. The titles of the catalog are invented; the famous ones are TMDb's own."""

import pytest

from kodyfin import ai, aisearch, serverindex
from kodyfin.discovery import Catalog

# Requests the household would type or say: they read as requests by their own words
REQUESTS = [
    "algo de miedo cortito", "una serie como arcane", "la peli en la que un tío revive el mismo día",
    "comedia romántica de los 90", "terror japonés", "anime de deportes", "peli de tom hanks en una isla",
    "documental sobre el espacio", "algo para ver con niños", "tío que revive el mismo día",
    "la serie de los hermanos que cazan demonios con un impala", "una peli para ver con mi madre",
    "thriller psicológico", "series policiacas nórdicas", "algo navideño", "pelis de los 80 de aventuras",
    "un niño que ve muertos", "la de bill murray que se repite el día", "ciencia ficción con viajes en el tiempo",
    "algo ligerito para cenar",
]
# Titles with no request word: they never leave the computer, whatever the server holds
PLAIN_TITLES = [
    "matrix", "la casa de papel", "breaking bad", "el señor de los anillos", "aquí no hay quien viva",
    "padre de familia", "la guerra de las galaxias", "atrapado en el tiempo", "stranger things", "la casa de pap",
    "harry potter y la piedra",
]
# Titles whose words read as a request: the server index or TMDb keeps them local
TITLES_WITH_CUES = {
    "lo que el viento se llevó": "Lo que el viento se llevó",
    "cómo entrenar a tu dragón": "Cómo entrenar a tu dragón",
    "todo sobre mi madre": "Todo sobre mi madre",
    "algo pasa con mary": "Algo pasa con Mary",
    "la que se avecina": "La que se avecina",
    "cuéntame cómo pasó": "Cuéntame cómo pasó",
    "donde viven los monstruos": "Donde viven los monstruos",
    "el club de la lucha": "El club de la lucha",
    "miedo y asco en las vegas": "Miedo y asco en Las Vegas",
    "una serie de catastróficas desdichas": "Una serie de catastróficas desdichas",
    "los hombres que no amaban a las mujeres": "Millennium 1: Los hombres que no amaban a las mujeres",
}


@pytest.mark.parametrize("query", REQUESTS)
def test_a_request_reads_as_one(query):
    assert aisearch.wants_ai(query)


@pytest.mark.parametrize("query", PLAIN_TITLES + ["alien", "terror", "almodóvar", "tom hanks"])
def test_a_title_or_a_name_without_request_words_stays_local(query):
    assert not aisearch.wants_ai(query)


@pytest.mark.parametrize("query, title", sorted(TITLES_WITH_CUES.items()))
def test_a_title_that_reads_as_a_request_is_kept_local_by_the_index_or_tmdb(query, title):
    on_server = aisearch.title_names(["Noche de lobos", title, "Casa Vela"])
    assert aisearch.known_title(query, on_server)
    found_by_tmdb = [{"kind": "Series", "title": "Otra cosa", "original": "", "votes": 900},
                     {"kind": "Movie", "title": title, "original": "", "votes": 2500}]
    assert aisearch.famous_title(found_by_tmdb, query)


def test_requests_are_no_titles_of_the_index_nor_famous_ones():
    names = aisearch.title_names(["Noche de lobos", "Algo de miedo (2019)", "La casa de papel"])
    assert aisearch.known_title("la casa de pa", names) and aisearch.known_title("noche", names)
    assert not aisearch.known_title("algo de miedo cortito", names)
    # A title nobody votes for may be called like a request: it keeps nothing local
    obscure = [{"kind": "Movie", "title": "Terror japonés", "original": "", "votes": 3},
               {"kind": "Movie", "title": "Terror japonés en Tokio", "original": "", "votes": 40}]
    assert not aisearch.famous_title(obscure, "terror japonés")
    assert not aisearch.famous_title([{"kind": "Person", "title": "Terror japonés", "votes": 999}], "terror japonés")


def test_a_strong_match_is_a_name_that_is_the_query_or_starts_with_it():
    assert aisearch.strong_match("la casa de pap", ["El faro", "La casa de papel"])
    assert aisearch.strong_match("Penélope Cruz", ["penelope cruz"])
    assert not aisearch.strong_match("algo de miedo", ["Miedo azul", "Noche de algo"])


def test_a_description_brings_no_titles_by_their_names():
    assert aisearch.describes("la peli mexicana de los perros") and aisearch.describes("tío que revive el mismo día")
    assert not aisearch.describes("algo navideño") and not aisearch.describes("algo parecido a friends")


# ----- when ----------------------------------------------------------------------------------

def test_a_typed_request_waits_for_no_key_at_all():
    pacer = aisearch.AskPacer()
    pacer.typed("algo de miedo", 10.0)
    pacer.key(11.0)  # an arrow towards the next letter: still typing
    assert pacer.due(12.0) is None
    assert pacer.due(12.5) == "algo de miedo" and pacer.due(13.0) is None  # once
    pacer.typed("algo de miedo cortito", 20.0, aisearch.SPOKEN)  # the mic's text comes whole
    assert pacer.due(20.1) is None and pacer.due(20.2) == "algo de miedo cortito"
    pacer.typed("algo", 30.0)
    pacer.reset()
    assert pacer.due(99.0) is None


def test_answers_are_kept_by_plain_query():
    cache = aisearch.Cache(keep=2)
    cache.put("Algo de miedo", "a")
    cache.put("terror japonés", "b")
    assert cache.get("algo  de MIEDO") == "a"
    cache.put("anime", "c")
    assert cache.get("algo de miedo") is None and cache.get("Terror Japones") == "b"


# ----- the title recognised -------------------------------------------------------------------

def copy(item_id, kind="Movie", tmdb=None, name=None, year=1993, library="pelis"):
    return (item_id, library, kind, name or "Title " + item_id, year, tmdb, "2025-01-01T00:00:00.0000000Z", 0,
            "{}:{}".format(kind, item_id), serverindex.genre_text(("Comedia",)), 7.5)


def catalog():
    return Catalog([copy("atrapado", tmdb="137", name="Atrapado en el tiempo"),
                    copy("palm", tmdb="587792", name="Palm Springs", year=2020),
                    copy("sobre", kind="Series", tmdb=None, name="Sobrenatural", year=2005),
                    copy("hidden", tmdb="11686", name="El día de la bestia", year=1995, library="oculta")],
                   hidden={"oculta"})


class FakeTmdb(object):
    """TMDb's answers to the title searches, and IMDb ids; no network."""

    def __init__(self, results=None, imdb=None):
        self.results, self.imdb, self.asked = results or {}, imdb or {}, []

    def search_titles(self, kind, query):
        self.asked.append(query)
        return self.results.get(ai.plain(query), [])

    def imdb_id(self, kind, tmdb_id):
        return self.imdb.get(tmdb_id)

    def close(self):
        pass


def result(tmdb_id, title, year, original=""):
    return {"id": tmdb_id, "kind": "Movie", "title": title, "original": original or title, "year": year, "votes": 500}


def test_tmdb_picks_the_guess_by_name_and_year():
    guess = ai.Guess("Atrapado en el tiempo", "Groundhog Day", 1993, "Movie", "")
    found = [result("1", "Groundhog Day", 2013), result("137", "Atrapado en el tiempo", 1993, "Groundhog Day"),
             result("9", "Groundhog", 1993)]
    assert aisearch.pick_result(found, guess)["id"] == "137"
    assert aisearch.pick_result([result("9", "Otra", 1994)], guess)["id"] == "9"  # the year fits: the first
    assert aisearch.pick_result([result("9", "Otra", 2010)], guess) is None


def test_a_recognised_title_is_found_by_tmdb_id_then_imdb_id_then_name():
    films = catalog()
    tmdb = FakeTmdb({"groundhog day": [result("137", "Atrapado en el tiempo", 1993, "Groundhog Day")]})
    match = aisearch.resolve_one(ai.Guess("Atrapado en el tiempo", "Groundhog Day", 1993, "Movie", ""), films,
                                 client=tmdb)
    assert match.key == "Movie:atrapado" and match.known and tmdb.asked == ["Groundhog Day"]
    # The series' copies carry no TMDb id: its IMDb id finds them, the server's name being another
    shows = FakeTmdb({"supernatural": [{"id": "1622", "kind": "Series", "title": "Supernatural", "original":
                                        "Supernatural", "year": 2005, "votes": 9000}]}, {"1622": "tt0460681"})
    guess = ai.Guess("Supernatural", "Supernatural", 2005, "Series", "")
    match = aisearch.resolve_one(guess, films, {("Series", "tt0460681"): "Series:sobre"}, shows)
    assert match.key == "Series:sobre" and match.name == "Supernatural"
    # Without TMDb (no key): by name and year alone, Gemini's names being TMDb's
    assert aisearch.resolve_one(ai.Guess("Palm Springs", "Palm Springs", 2020, "Movie", ""), films).key == "Movie:palm"


def test_a_title_tmdb_does_not_know_is_left_out_and_a_hidden_copy_is_not_available():
    films = catalog()
    guesses = [ai.Guess("El día eterno", "The Endless Day", 1998, "Movie", ""),
               ai.Guess("El día de la bestia", "El día de la bestia", 1995, "Movie", "")]
    tmdb = FakeTmdb({"el dia de la bestia": [result("11686", "El día de la bestia", 1995)]})
    matches = aisearch.resolve(guesses, films, {}, lambda: tmdb)
    assert [(match.name, match.key) for match in matches] == [("El día de la bestia", None)]


def match(name, key=None, year=1993):
    return aisearch.Match(ai.Guess(name, name, year, "Movie", ""), key, name, year, True)


class Spanish(aisearch.Texts):
    for_request = "Para «{request}»"
    found = "Es esta: {title}"
    alike = "Parecidas a «{title}»"
    which = "¿Es alguna de estas?"
    which_one = "¿Es esta?"


# What is not available is never named (the user's rule: no title nobody can watch, no "No disponible"):
# a recognised title the server lacks leaves only its row of titles like it
@pytest.mark.parametrize("matches, sure, kind, top, row", [
    ([], False, aisearch.MOOD, "", "Para «algo de miedo»"),
    ([match("Atrapado en el tiempo", "k1")], True, aisearch.FOUND, "Es esta: Atrapado en el tiempo (1993)",
     "Parecidas a «Atrapado en el tiempo»"),
    ([match("Atrapado en el tiempo")], True, aisearch.MISSING, "", "Parecidas a «Atrapado en el tiempo»"),
    ([match("Palm Springs", "k2", 2020), match("Atrapado en el tiempo")], False, aisearch.UNSURE, "¿Es esta?",
     "Para «algo de miedo»"),
    ([match("A"), match("B", year=2004), match("C", year=None)], False, aisearch.UNSURE, "", "Parecidas a «A»"),
])
def test_what_an_answer_says(matches, sure, kind, top, row):
    result = aisearch.outcome(matches, sure)
    assert result.kind == kind
    heads = aisearch.headlines(result, "algo de miedo", Spanish())
    assert heads == (top, row)
    assert "disponible" not in heads.top + heads.row


def test_es_esta_names_the_title_as_the_server_does():
    result = aisearch.outcome([match("Supernatural", "k1", 2005)], True)
    heads = aisearch.headlines(result, "x", Spanish(), {"k1": ("Sobrenatural", 2005)})
    assert heads.top == "Es esta: Sobrenatural (2005)" and heads.row == "Parecidas a «Sobrenatural»"


def test_a_long_title_loses_its_end_inside_its_quotes():
    long = "la peli en la que un tío revive el mismo día una y otra vez sin poder salir de un pueblo"
    text = aisearch.fit_to(800, "inter-semibold", 32, "Para «{request}»", request=long)
    assert text.startswith("Para «la peli en la que") and text.endswith("…»")
    assert aisearch.fit_to(800, "inter-semibold", 32, "Para «{request}»", request="algo") == "Para «algo»"
    top = aisearch.fit_to(500, "inter-semibold", 32, "Es esta: «{title}»{year}, la de Gemini",
                          title="Un título muy largo de verdad", year=" (1993)")
    assert top.endswith("…» (1993), la de Gemini")  # what follows the title stays


def test_tmdbs_recommendations_fill_the_row_with_what_is_available():
    films = catalog()
    recommended = [("Movie", "587792"), ("Movie", "999"), ("Movie", "137"), ("Movie", "11686"), ("Movie", "587792")]
    assert aisearch.alike_keys(films, recommended, skip={"Movie:atrapado"}) == ["Movie:palm"]
    assert aisearch.alike_keys(films, recommended) == ["Movie:palm", "Movie:atrapado"]  # hidden and unknown out
    assert aisearch.alike_keys(films, recommended, count=1) == ["Movie:palm"]


# ----- what a request leaves out, and the series under way ---------------------------------------------

class TmdbCatalog(object):
    by_tmdb = {("Movie", "603"): "Movie:tmdb:603", ("Series", "1396"): "Series:tmdb:1396"}


def test_what_was_watched_put_aside_under_way_or_shown_is_left_out():
    left = aisearch.left_out(TmdbCatalog(), {"Movie:603", "Series:999"}, ["Series:tmdb:777"], {"Movie:tmdb:1"})
    assert left == {"Movie:tmdb:603", "Series:tmdb:777", "Movie:tmdb:1"}


def test_the_series_under_way_come_from_seguir_viendo_each_once():
    items = [{"Type": "Episode", "Id": "e1", "SeriesId": "s1"}, {"Type": "Movie", "Id": "m1"},
             {"Type": "Episode", "Id": "e2", "SeriesId": "s1"}, {"Type": "Episode", "Id": "e3", "SeriesId": "unknown"}]
    assert aisearch.under_way(items, {"s1": "Series:tmdb:1", "m1": "Movie:tmdb:2"}) == ["Series:tmdb:1",
                                                                                       "Movie:tmdb:2"]
