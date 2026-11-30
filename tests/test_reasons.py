"""What Gemini is told of each title and what its reasons may say (kodyfin.reasons): the cards made of
the server's metadata, the links to what was watched, the honesty checks, the safe reasons and the
variety of a row. Every title, person and premise here is invented."""

import pytest

from kodyfin import reasons

TICKS = 600000000  # a minute in RunTimeTicks

HISTORY = [
    {"title": "Hielo fino", "year": 2024, "kind": "Movie", "genres": ["Suspense", "Drama"], "rating": "up",
     "directors": ["Inés Galván"], "cast": ["Marta Rives", "Pol Arnau"]},
    {"title": "Orilla Norte", "year": 2023, "kind": "Series", "genres": ["Drama", "Misterio"], "rating": "love",
     "creators": ["Teo Lindqvist"], "cast": ["Ana Torres", "Bruno Sal"]},
    {"title": "El faro de las ánimas", "year": 2021, "kind": "Movie", "genres": ["Terror"],
     "directors": ["Ciro Valls"], "cast": ["Lena Ortiz"]},
    {"title": "Ruta 66 al norte", "year": 2020, "kind": "Movie", "genres": ["Aventura", "Comedia"], "trakt": 8},
]

FILM = {"id": "c1", "key": "Movie:tmdb:c1", "title": "La casa del acantilado", "year": 2024, "kind": "Movie",
        "genres": ["Terror", "Misterio"], "minutes": 92, "score": 7.4, "directors": ["Inés Galván"],
        "cast": ["Lena Ortiz", "Iker Mora", "Sara Blum"], "countries": ["España"],
        "premise": "Una familia hereda una casa en un acantilado gallego donde las mareas traen voces.",
        "links": [["Inés Galván", "director", "Hielo fino"], ["Lena Ortiz", "actor", "El faro de las ánimas"]]}
SERIES = {"id": "c2", "key": "Series:tmdb:c2", "title": "Doce lunas", "year": 2022, "kind": "Series",
          "genres": ["Animación", "Misterio", "Drama"], "seasons": 1, "episodes": 12, "minutes": 24, "score": 8.6,
          "anime": True, "countries": ["Japón"], "cast": ["Aiko Mori"],
          "premise": "Una niña cuenta las lunas que faltan para que vuelva su hermano, perdido en el bosque."}
SHORT = {"id": "c3", "key": "Movie:tmdb:c3", "title": "Noche de lobos", "year": 2020, "kind": "Movie",
         "genres": ["Terror", "Suspense"], "minutes": 84, "score": 6.9, "countries": ["Argentina"],
         "premise": "Cuatro amigos quedan atrapados en una gasolinera mientras algo aúlla en la pampa."}


# ----- the cards ------------------------------------------------------------------------------

def test_a_card_is_made_of_the_servers_metadata():
    film = {"Id": "f1", "Type": "Movie", "RunTimeTicks": 98 * TICKS, "ProductionLocations": ["Spain", "France"],
            "Overview": "Un guardia forestal encuentra un mapa en un árbol hueco. Lo que sigue lo cambia todo.",
            "People": [{"Name": "Inés Galván", "Type": "Director"}, {"Name": "Lena Ortiz", "Type": "Actor"},
                       {"Name": "박지후", "Type": "Actor"}, {"Name": "Iker Mora", "Type": "Actor"},
                       {"Name": "Sara Blum", "Type": "Producer"}]}
    card = reasons.facts_of(film, ["Aventura"])
    assert card == {"minutes": 98, "directors": ["Inés Galván"], "cast": ["Lena Ortiz", "Iker Mora"],
                    "premise": "Un guardia forestal encuentra un mapa en un árbol hueco.",
                    "countries": ["España", "Francia"]}  # a name in another script says nothing to Gemini
    series = {"Id": "s1", "Type": "Series", "ChildCount": 2, "RecursiveItemCount": 16, "OriginalTitle": "열두 개의 달",
              "People": [{"Name": "Teo Lindqvist", "Type": "Creator"}, {"Name": "Ciro Valls", "Type": "Director"}]}
    assert reasons.facts_of(series, ["Drama"]) == {"seasons": 2, "episodes": 16, "creators": ["Teo Lindqvist"],
                                                   "countries": ["Corea del Sur"]}  # its creators, not its directors
    anime = {"Id": "a1", "Type": "Series", "OriginalTitle": "とんがり帽子", "RecursiveItemCount": 12}
    assert reasons.facts_of(anime, ["Animación", "Drama"])["anime"]
    assert "anime" not in reasons.facts_of(anime, ["Drama"])  # animation first
    assert reasons.facts_of({"Id": "x", "Type": "Movie"}, [], anime=True) == {}


@pytest.mark.parametrize("overview, premise", [
    ("Basada en la novela de G.R. Ruiz. La serie sigue a dos hermanos de un pueblo de la costa.",
     "Basada en la novela de G.R. Ruiz. La serie sigue a dos hermanos de un pueblo de la costa."),  # a short first one
    ("Basada en la novela homónima de G.R. Ruiz, premiada en Vigo. La serie sigue a dos hermanos.",
     "Basada en la novela homónima de G.R. Ruiz, premiada en Vigo."),
    ("Isla de Arousa, 1890. Una niña busca a su padre entre los barcos del puerto.",
     "Isla de Arousa, 1890. Una niña busca a su padre entre los barcos del puerto."),
    ("El Dr. Ruiz llega a EE. UU. para trabajar en un hospital. Allí todo cambia.",
     "El Dr. Ruiz llega a EE. UU. para trabajar en un hospital."),
    ("Una mujer " + "muy " * 40 + "cansada.", None),
    ("", ""),
])
def test_the_premise_is_the_overviews_first_sentence(overview, premise):
    found = reasons.premise_of(overview)
    if premise is None:
        assert len(found) <= reasons.PREMISE_LIMIT and found.endswith("…")
    else:
        assert found == premise


def test_links_are_the_same_director_or_actor_in_the_same_role():
    history = [dict(seen) for seen in HISTORY]
    entry = {"id": "c9", "title": "Marea negra", "kind": "Movie"}
    cards = {"c9": {"directors": ["Inés Galván"], "cast": ["Iker Mora", "Sara Blum", "Raúl Pi", "Eva Cruz", "Bruno Sal"]}}
    reasons.link([entry], history, cards)
    # The fifth actor links too; a director who acts in the other (none here) would not
    assert entry["links"] == [["Inés Galván", "director", "Hielo fino"], ["Bruno Sal", "actor", "Orilla Norte"]]
    assert reasons.linked_people([entry]) == {"Hielo fino": [("Inés Galván", "director")],
                                              "Orilla Norte": [("Bruno Sal", "actor")]}


def test_the_card_as_the_prompt_says_it():
    assert reasons.describe(FILM) == (
        "92 min · TMDb 7,4 · dirige Inés Galván · con Lena Ortiz, Iker Mora, Sara Blum · país: España · vínculo: de Inés "
        "Galván, que dirigió «Hielo fino» · vínculo: con Lena Ortiz, que sale en «El faro de las ánimas» · de qué va: "
        "Una familia hereda una casa en un acantilado gallego donde las mareas traen voces.")
    assert reasons.describe(SERIES).startswith("1 temporada, 12 episodios de 24 min · TMDb 8,6 · anime · con Aiko Mori")
    assert reasons.describe(dict(SHORT, countries=["Estados Unidos"])).count("Estados Unidos") == 0  # said of most
    assert reasons.describe({"title": "x", "kind": "Movie"}) == ""


def test_the_best_rated_of_each_year():
    class Title(object):
        def __init__(self, kind, year, rating, visible=True):
            self.kind, self.year, self.rating, self.visible = kind, year, rating, visible
    titles = {"a": Title("Movie", 2020, 7.5), "b": Title("Movie", 2020, 8.1), "c": Title("Movie", 2020, 9.9),
              "d": Title("Series", 2020, 7.2), "e": Title("Movie", 2021, 6.5), "f": Title("Movie", 2020, 8.5, False)}
    best = reasons.best_of_year(titles, lambda rating: rating if rating <= 9.2 else None)
    assert best == {("Movie", 2020): "b", ("Series", 2020): "d"}  # 9.9 is not credible, 6.5 too low, f hidden


# ----- the checks -----------------------------------------------------------------------------

@pytest.mark.parametrize("entry, reason, kept", [
    # Watched titles: in «», without the year, rated as the household rated them
    (FILM, "Del director de «Hielo fino»", "Del director de «Hielo fino»"),
    (FILM, "Del director de Hielo fino (2024)", "Del director de «Hielo fino»"),
    (FILM, "Del director de «Orilla Norte»", ""),  # no such link
    (FILM, "Porque te encantó «Hielo fino»", "Porque viste «Hielo fino»"),  # Me gusta is no Me encanta
    (FILM, "Si te gustó «Hielo fino», esta también", "Si te gustó «Hielo fino», esta también"),
    (FILM, "Porque viste «Mar de fondo»", ""),  # not watched
    (FILM, "Porque viste «Ruta 66 al norte»", ""),  # nothing like it: no genre in common, no link
    (FILM, "Si ya has visto «Mar de fondo»", ""),
    (FILM, "Te enganchó «Hielo fino»", ""),  # how the viewer lived it is not for kodyfin to say
    (FILM, "Disfrutaste «Hielo fino»", ""),
    # The plural kodyfin spoke in before 30 November 2026: checked all the same, and in the singular
    (FILM, "Porque os encantó «Hielo fino»", "Porque viste «Hielo fino»"),
    (FILM, "Si os gustó «Hielo fino», esta también", "Si te gustó «Hielo fino», esta también"),
    (FILM, "Porque visteis «Mar de fondo»", ""),
    (FILM, "Os enganchó «Hielo fino»", ""),
    # "Viste" of dressing claims nothing watched
    (FILM, "Una familia que se viste de luto en el acantilado", "Una familia que se viste de luto en el acantilado"),
    # People: of the card, in their role
    (FILM, "Con Lena Ortiz, como en «El faro de las ánimas»", "Con Lena Ortiz, como en «El faro de las ánimas»"),
    (FILM, "Con Lena Ortiz, como en «Hielo fino»", ""),  # she links another title
    (FILM, "Dirigida por Lena Ortiz", ""),  # an actress, not its director
    (FILM, "Con Pedro Lago y Lena Ortiz", ""),  # a name the card does not hold
    (FILM, "Del guionista de «Hielo fino»", ""),  # no role the card gives
    # Numbers: as the card has them
    (FILM, "Hora y media de terror gallego", "Hora y media de terror gallego"),
    (FILM, "Dos horas de terror", ""),
    (FILM, "92 minutos de mareas que hablan", "92 minutos de mareas que hablan"),
    (FILM, "Un 7,4 en TMDb y una casa con voces", "Un 7,4 en TMDb y una casa con voces"),
    (FILM, "Un 8,1 en TMDb", ""),
    (FILM, "Terror de 2019 en un acantilado", ""),  # its year is 2024
    (FILM, "Terror de los ochenta en Galicia", ""),
    (FILM, "Tres hermanos y una casa en el acantilado", ""),  # no three in its premise
    (SERIES, "Anime corto: 12 episodios", "Anime corto: 12 episodios"),
    (SERIES, "Anime corto: 10 episodios", ""),
    (SERIES, "Una temporada de doce episodios", "Una temporada de doce episodios"),
    (SERIES, "Dos temporadas de lunas y misterio", ""),
    (SERIES, "Episodios de media hora con una niña y las lunas", "Episodios de media hora con una niña y las lunas"),
    (SERIES, "Miniserie de doce lunas", ""),  # not a miniseries, and its own title
    # Countries and anime
    (SERIES, "Anime japonés sobre un hermano perdido", "Anime japonés sobre un hermano perdido"),
    (SERIES, "Una serie coreana de misterio", ""),
    (FILM, "Anime de terror en un acantilado", ""),
    (SHORT, "Terror argentino en una gasolinera", "Terror argentino en una gasolinera"),
    (SHORT, "Terror mexicano en una gasolinera", ""),
    # Praise, awards, superlatives
    (FILM, "Una joya del terror", ""),
    (FILM, "Ganadora de premios en Sitges", ""),
    (FILM, "La mejor valorada de 2024 que tienes", ""),  # not the best of its year
    (dict(FILM, best=True), "La mejor valorada de 2024 que tienes", "La mejor valorada de 2024 que tienes"),
    (dict(FILM, best=True), "La mejor valorada de 2024 que tenéis", "La mejor valorada de 2024 que tienes"),
    (FILM, "La más terrorífica del año", ""),
    # A hook: genres, kinds and promises alone go
    (FILM, "Misterio y terror", ""),
    (FILM, "Te va a encantar", ""),
    (FILM, "Os va a encantar", ""),
    (FILM, "Perfecta para una noche de manta", ""),
    (FILM, "Mareas que traen voces del más allá", "Mareas que traen voces del más allá"),
    # Its own title, banned words, a reason cut
    (FILM, "La casa del acantilado, en tu lista", ""),
    (FILM, "Una " + "historia muy larga " * 6, ""),
])
def test_a_reason_says_only_what_was_sent(entry, reason, kept):
    check = reasons.Check(reason, entry, HISTORY)
    assert check.ok() == kept, check.why


def test_a_title_without_its_card_needs_more_than_genres():
    bare = {"title": "Casa Vela", "year": 2026, "kind": "Series", "genres": ["Terror", "Misterio"]}
    assert reasons.check("Terror y misterio para esta noche", bare, HISTORY) == ""
    assert reasons.check("Un faro que no deja de llamar", bare, HISTORY) == "Un faro que no deja de llamar"
    assert reasons.check("Porque viste El faro de las ánimas", bare, HISTORY) == \
        "Porque viste «El faro de las ánimas»"


def test_buscar_s_reasons_tie_the_title_to_the_request_never_repeat_it():
    request = "algo de miedo cortito"
    for reason in ("Miedo cortito para esta noche", "Una peli de miedo brevísima para hoy",
                   "Perfecta como peli de miedo breve esta noche", "Terror corto para ver ya"):
        check = reasons.Check(reason, SHORT, HISTORY, request)
        assert check.ok() == "", reason  # all true, and none says more than the request
    assert reasons.check("Hora y cuarto atrapados en una gasolinera", SHORT, HISTORY, request) == \
        "Hora y cuarto atrapados en una gasolinera"
    assert reasons.check("84 minutos de aullidos en la pampa", SHORT, HISTORY, request) == \
        "84 minutos de aullidos en la pampa"
    # "Corta" is checked all the same: two hours are not short
    assert reasons.check("Corta y con gasolinera", dict(SHORT, minutes=125), HISTORY) == ""
    assert reasons.check("Miedo en una gasolinera", SHORT, HISTORY, request) == "Miedo en una gasolinera"


# ----- the row ----------------------------------------------------------------------------------

def _row(count, kind="Movie"):
    return [{"id": "t{}".format(n), "title": "Título {}".format(n), "year": 2020 + n % 5, "kind": kind,
             "genres": ["Drama", "Suspense"], "minutes": 90 + n, "score": 7.0 + n / 10.0,
             "cast": ["Actor {}".format(chr(65 + n)), "Actriz {}".format(chr(75 + n))],
             "premise": "Una historia de faros número {} en la costa.".format(n)} for n in range(count)]


def test_no_form_takes_more_than_a_third_of_a_row():
    row = _row(9)
    written = ["Si te gustó «Hielo fino», esta también", "Porque viste «Orilla Norte»",
               "Porque te encantó «Orilla Norte»", "Porque viste «Hielo fino»", "Como viste «Hielo fino», más",
               "Porque viste «Hielo fino»", "Si te gustó «Hielo fino»", "Porque viste «El faro de las ánimas»",
               "Porque viste «Orilla Norte»"]
    found = reasons.settle(list(zip(row, written)), HISTORY)
    said = [reason for _, reason in found]
    assert said[:3] == written[:3]
    assert sum(1 for reason in said if reasons.pattern(reason) == "visto") == reasons.quota(9) == 3
    assert len(set(said)) == len(said) and all(said)  # the rest: safe reasons of their cards, each once


def test_a_reason_that_fails_gives_way_to_a_safe_one_of_its_card():
    found = reasons.settle([(FILM, "Una obra maestra del terror"), (SERIES, "Misterio y drama"),
                            (SHORT, "Ganadora del Oscar")], HISTORY)
    assert found == [(FILM, "De Inés Galván, como «Hielo fino»"), (SERIES, "Anime corto: 12 episodios"),
                     (SHORT, "Película argentina de terror")]  # each of the form least used yet
    for entry, reason in found:
        assert reasons.check(reason, entry, HISTORY) == reason
    # For Buscar, the likeliest: a link, then the runtime or the episodes
    found = reasons.settle([(SHORT, "Terror cortito para esta noche")], HISTORY, request="algo de miedo cortito")
    assert found == [(SHORT, "84 minutos de terror")]


def test_a_reason_fits_its_place_or_another_does():
    long_one = "Con Lena Ortiz, a la que viste en «El faro de las ánimas»"
    assert reasons.check(long_one, FILM, HISTORY) == long_one
    found = reasons.settle([(FILM, long_one)], HISTORY, fits=lambda text: len(text) <= 45)
    assert found == [(FILM, "De Inés Galván, como «Hielo fino»")]


def test_a_true_reason_stays_when_no_safe_one_is_left():
    bare = [{"id": "b{}".format(n), "title": "Serie {}".format(n), "year": 2021, "kind": "Series",
             "genres": ["Drama"], "seasons": 1, "episodes": 6 + n,
             "premise": "Un pueblo de pescadores esconde el secreto número {}.".format(n)} for n in range(4)]
    written = ["{} episodios con un pueblo de pescadores".format(6 + n) for n in range(4)]
    found = reasons.settle(list(zip(bare, written)), HISTORY)
    assert all(reason for _, reason in found)  # over the quota, but nothing safer to say


@pytest.mark.parametrize("reason, form", [
    ("Porque viste «Hielo fino»", "visto"), ("Si te gustó «Hielo fino», esta también", "visto"),
    ("Si ya has visto «Hielo fino»", "visto"), ("Te encantó «Orilla Norte»", "visto"),
    ("Porque visteis «Hielo fino»", "visto"), ("Si os gustó «Hielo fino», esta también", "visto"),  # as before
    ("Con Lena Ortiz, que sale en «El faro de las ánimas»", "vinculo"), ("Con Lena Ortiz y Iker Mora", "con"),
    ("Del director de «Hielo fino»", "autor"), ("Dirigida por Inés Galván", "autor"),
    ("Hora y media de terror", "formato"), ("12 episodios de lunas", "formato"), ("Un 7,4 en TMDb", "nota"),
    ("Película argentina de terror", "pais"), ("Terror colombiano de 81 min", "pais"),
    ("Terror en un sótano: 75 minutos", "cola"), ("Mareas que traen voces", None),
])
def test_the_forms_of_a_reason(reason, form):
    assert reasons.pattern(reason) == form


@pytest.mark.parametrize("entry, reason, kept", [
    # Numbers in words are numbers too, years included
    (FILM, "Noventa y dos minutos de mareas", "92 minutos de mareas"),  # a count of 13 or more in digits
    (dict(FILM, minutes=100), "Cien minutos en un acantilado gallego", "100 minutos en un acantilado gallego"),
    (FILM, "Ciento veinte minutos de terror", ""),
    (FILM, "Terror gallego de dos mil veinticuatro", "Terror gallego de 2024"),
    (FILM, "Terror gallego desde europa", "Terror gallego desde Europa"),  # a continent of its country, in capitals
    (FILM, "Terror gallego desde asia", ""),
    (FILM, "Terror gallego en Europa", ""),
    (FILM, "Terror gallego de dos mil diecinueve", ""),
    # The best rated is of its year, said so
    (dict(FILM, best=True), "La mejor nota de tus películas", ""),
    (dict(FILM, best=True), "La mejor nota de su año en un acantilado", "La mejor nota de su año en un acantilado"),
    # A country by its name: the card's, or a place of the premise
    (FILM, "Terror desde España, junto al mar", "Terror desde España, junto al mar"),
    (FILM, "Terror en España, junto al mar", ""),  # made there, which says nothing of where it happens
    (FILM, "Terror desde México, junto al mar", ""),
    (dict(FILM, premise="Una familia hereda una casa en un acantilado de España."), "Terror en España, junto al mar",
     "Terror en España, junto al mar"),  # where the premise sets it
    (dict(FILM, countries=["Guatemala"]), "noventa minutos de terror desde guatemala",
     "90 minutos de terror desde Guatemala"),  # 92 minutes, five either way; a country the card names, in capitals
    (dict(FILM, countries=["Guatemala"]), "Setenta minutos de terror desde Guatemala", ""),
])
def test_numbers_years_and_countries_in_words(entry, reason, kept):
    check = reasons.Check(reason, entry, HISTORY)
    assert check.ok() == kept, check.why


# ----- the singular -------------------------------------------------------------------------------

@pytest.mark.parametrize("plural, singular", [
    ("Porque visteis «Orilla Norte»", "Porque viste «Orilla Norte»"),
    ("Si os gustó «Hielo fino», esta también", "Si te gustó «Hielo fino», esta también"),
    ("Os encantó «Hielo fino»: aquí hay más", "Te encantó «Hielo fino»: aquí hay más"),
    ("La mejor nota de 2019 que tenéis", "La mejor nota de 2019 que tienes"),
    ("Lo dejasteis cuando la voz dijo el nombre de Tomás.", "Lo dejaste cuando la voz dijo el nombre de Tomás."),
    ("Habíais visto cómo Inés subía. Estabais en el faro.", "Habías visto cómo Inés subía. Estabas en el faro."),
    ("Si ya habéis visto «X», veréis que no es lo que parece", "Si ya has visto «X», verás que no es lo que parece"),
    ("Series de misterio para vuestras tardes", "Series de misterio para tus tardes"),
    ("Mejor que la vuestra", "Mejor que la tuya"), ("Esta es vuestra.", "Esta es tuya."),
    ("Lo mejor del suspense para vosotros", "Lo mejor del suspense para ti"), ("Con vosotros, siempre", "Contigo, siempre"),
    ("Para engancharos un finde", "Para engancharte un finde"), ("Si os quedáis con ganas", "Si te quedas con ganas"),
    # As written: a character's words, a name, an acronym, nothing in the plural, the singular
    ("Tomás dice: «Os estaba esperando». Lo dejasteis ahí.", "Tomás dice: «Os estaba esperando». Lo dejaste ahí."),
    ("Un disco de Os Mutantes", "Un disco de Os Mutantes"), ("El ANDROID OS", "El ANDROID OS"),
    ("Siete samuráis en París", "Siete samuráis en París"), ("Seis episodios de faros", "Seis episodios de faros"),
    ("Porque viste «Orilla Norte»", "Porque viste «Orilla Norte»"), ("", ""),
    # A verb of the plural not known here: whole, rather than half turned ("Si te acercáis")
    ("Si os acercáis al faro", "Si os acercáis al faro"), ("No os perdáis el final", "No os perdáis el final"),
])
def test_the_plural_turns_to_the_singular(plural, singular):
    assert reasons.singular(plural) == singular


def test_a_reason_that_says_more_than_its_form_stays_over_the_form_s_share():
    row = _row(6)
    written = ["{} minutos de faros en la costa".format(90 + n) for n in range(6)]  # count and premise each
    found = reasons.settle(list(zip(row, written)), HISTORY)
    # A third as written, a third with the count last, the rest as written: they say more than the form
    assert [reason for _, reason in found] == written[:2] + ["Faros en la costa: 92 minutos",
                                                             "Faros en la costa: 93 minutos"] + written[4:]
    assert reasons.turned("73 minutos en una cárcel abandonada") == "En una cárcel abandonada: 73 minutos"
    assert reasons.turned("Anime corto: 12 episodios") is None
    bare = ["{} minutos de drama".format(90 + n) for n in range(6)]  # a count, and genres alone
    found = reasons.settle(list(zip(row, bare)), HISTORY)
    assert sum(1 for _, reason in found if reason in bare) == reasons.quota(6)
