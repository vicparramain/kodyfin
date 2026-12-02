"""Buscar with the user's services (kodyfin.searchservices, boards L39 and L39b): the library's titles first,
then what the user's services have, with their logos, never a title nobody can watch, nor one watched or
put aside. Invented titles and ids only."""

import datetime
import json
import urllib.parse

from kodyfin import ai, providers, searchservices, tmdb
from test_providers import answer

TODAY = "2026-12-01"


class Spanish(searchservices.Texts):
    here = "{count} aquí"
    services = "{count} en tus servicios"


def result(tmdb_id, title, kind="Movie", date="2024-06-01", votes=300, rating=7.1, poster="/p.jpg", adult=False,
           genres=(35,), overview=""):
    """A film or series of TMDb's search or discover, as tmdb.card gives it."""
    return {"id": str(tmdb_id), "kind": kind, "title": title, "original": title, "year": int(date[:4]) if date else None,
            "votes": votes, "date": date, "rating": rating, "poster": poster, "genres": list(genres), "adult": adult,
            "popularity": 10.0, "overview": overview}


NETFLIX = providers.offers(answer(ES={"flatrate": [(8, "Netflix", 0)]}))
PRIME_RENT = providers.offers(answer(ES={"rent": [(10, "Amazon Video", 3)]}))
DISNEY = providers.offers(answer(ES={"flatrate": [(337, "Disney Plus", 1)]}))


# ----- Películas and Series ---------------------------------------------------------------------

def test_tmdb_search_from_three_letters_as_personas():
    assert not searchservices.wants("") and not searchservices.wants("ve") and not searchservices.wants(" v e ")
    assert searchservices.wants("ver") and searchservices.wants("el último verano")


def test_only_what_the_server_lacks_out_released_with_a_poster_and_known_is_checked():
    results = [result(900001, "Verano en la ciudad"), result(900002, "Verano adulto", adult=True),
               result(900003, "Verano sin cartel", poster=""), result(900004, "Verano que viene", date="2027-03-01"),
               result(900005, "Verano sin fecha", date=""), result(900006, "Verano desconocido", votes=0),
               result(900007, "Verano del servidor"), result(900008, "Verano apartado"),
               result(900009, "Verano visto", kind="Series"), result(900010, "Verano infinito", kind="Series"),
               result(900001, "Verano en la ciudad")]
    found = searchservices.candidates(results, TODAY, server_has={("Movie", "900007")},
                                      put_aside={"Movie:900008", "Series:900009"})
    assert [item["id"] for item in found] == ["900001", "900010"]  # each once, in TMDb's order
    # A film the server has as a series is another title: the type counts
    assert [item["id"] for item in searchservices.candidates([result(900007, "Otro", kind="Series")], TODAY,
                                                             server_has={("Movie", "900007")})] == ["900007"]


def test_a_search_checks_eight_titles_at_most():
    results = [result(900100 + number, "Verano {}".format(number)) for number in range(20)]
    assert len(searchservices.candidates(results, TODAY)) == searchservices.LOOKUPS == 8


def test_only_the_users_services_show_each_with_its_first_offer_and_logo():
    found = [result(900001, "Verano en la ciudad"), result(900002, "Verano en alquiler"),
             result(900003, "Verano infinito", kind="Series", genres=(10765, 18, 10762)),
             result(900004, "Verano sin sitio"), result(900005, "Verano por saber")]
    offers = {("Movie", "900001"): NETFLIX, ("Movie", "900002"): PRIME_RENT, ("Series", "900003"): DISNEY,
              ("Movie", "900004"): []}
    logos = {8: "/netflix.png", 337: "/disney.png"}
    shown = searchservices.checked(found, offers, {"netflix", "prime", "disney"}, rent_buy=False, logos=logos)
    assert [(entry["tmdb"], entry["service"], entry["offer"], entry["logo"]) for entry in shown] == [
        ("900001", "netflix", "flatrate", "/netflix.png"), ("900003", "disney", "flatrate", "/disney.png")]
    series = shown[1]
    assert series["kind"] == "Series" and series["title"] == "Verano infinito" and series["year"] == 2024
    assert series["genres"] == ["Ciencia ficción", "Drama", "Familia"] and series["poster"] == "/p.jpg"
    # Rentals only with Mostrar alquiler y compra; a service not of the user's never shows
    rented = searchservices.checked(found, offers, {"prime"}, rent_buy=True, logos=logos)
    assert [(entry["tmdb"], entry["offer"]) for entry in rented] == [("900002", "rent")]
    assert searchservices.checked(found, offers, {"max"}) == []


def test_a_title_the_librarys_answer_has_is_left_out_by_tmdb_id_or_name_and_year():
    entries = [{"kind": "Movie", "tmdb": "900001", "title": "El último verano", "year": 2024},
               {"kind": "Movie", "tmdb": "900002", "title": "Verano en rojo", "year": 2022},
               {"kind": "Series", "tmdb": "900003", "title": "Verano infinito", "year": 2024},
               {"kind": "Movie", "tmdb": "900004", "title": "Verano infinito", "year": 2010},
               {"kind": "Movie", "tmdb": "900005", "title": "Los veranos de Olga", "year": 2019},
               {"kind": "Movie", "tmdb": "900006", "title": "Apartada", "year": 2020}]
    items = [{"Type": "Movie", "Name": "Otra cosa", "ProductionYear": 2024, "ProviderIds": {"Tmdb": "900001"}},
             {"Type": "Series", "Name": "Verano Infinito", "ProductionYear": 2025, "ProviderIds": {}},
             {"Type": "Movie", "Name": "Los veranos de Olga", "ProductionYear": 2019}]
    kept = searchservices.rest(entries, items, put_aside={"Movie:900006"})
    # 900001 by its id, 900003 by its name a year apart, 900005 by its name and year, 900006 put aside; the
    # film named as the library's series stays: another type
    assert [entry["tmdb"] for entry in kept] == ["900002", "900004"]


def test_films_and_series_go_to_their_rows():
    films, series = searchservices.by_kind([{"kind": "Movie", "tmdb": "1"}, {"kind": "Series", "tmdb": "2"},
                                            {"kind": "Movie", "tmdb": "3"}])
    assert [entry["tmdb"] for entry in films] == ["1", "3"] and [entry["tmdb"] for entry in series] == ["2"]


def test_the_row_note_counts_here_and_on_the_users_services_in_the_singular():
    texts = Spanish()
    assert searchservices.note(3, 2, texts) == "3 aquí · 2 en tus servicios"
    assert searchservices.note(20, 1, texts) == "20+ aquí · 1 en tus servicios"
    assert searchservices.note(0, 2, texts) == "2 en tus servicios"
    assert searchservices.note(5, 0, texts) == ""  # the library's alone: the count line says it
    assert "vuestr" not in texts.services


def test_the_caption_says_the_year_and_where():
    texts = Spanish()
    assert searchservices.caption(2021, texts) == "2021"
    assert searchservices.caption(2024, texts, "netflix") == "2024 · Netflix"
    assert searchservices.caption(2022, texts, "prime") == "2022 · Prime Video"
    assert searchservices.caption(None, texts, "disney") == "Disney+"
    assert searchservices.caption(None, texts) == ""


def test_genre_ids_are_named_as_kodyfin_names_them():
    assert searchservices.genre_names("Movie", [35, 10749, 999999, 35]) == ["Comedia", "Romance"]
    assert searchservices.genre_names("Series", [10759, 10765, 10762, 18]) == ["Acción", "Ciencia ficción", "Familia"]
    assert searchservices.genre_names("Series", ["Drama"]) == []


# ----- the AI row --------------------------------------------------------------------------------

class Liked(object):
    def __init__(self, kind, genres):
        self.kind, self.genres = kind, genres


def wish(text):
    return ai.read_wish(text, today=datetime.date(2026, 12, 1))


def test_a_request_asks_discover_by_its_kinds_genres_years_and_countries():
    plan = searchservices.discover_plan(wish("algo de verano para reír"))
    assert [(step.kind, step.genres) for step in plan] == [("Movie", (35,)), ("Series", (35,))]
    plan = searchservices.discover_plan(wish("una serie de terror japonesa de los 80"))
    assert plan == [searchservices.Discover("Series", (9648, 10765), (1980, 1989), ("JP",))]
    # A genre series never carry asks for what TMDb files them under; films keep their own
    plan = searchservices.discover_plan(wish("algo romántico coreano"))
    assert [(step.kind, step.genres, step.countries) for step in plan] == [
        ("Movie", (10749,), ("KR",)), ("Series", (18, 10766), ("KR",))]


def test_a_title_it_is_like_brings_its_kind_and_genres():
    request = wish("algo como arcane")
    plan = searchservices.discover_plan(request, Liked("Series", ["Animación", "Ciencia ficción", "Acción"]))
    assert plan == [searchservices.Discover("Series", (16, 10765, 10759), None, ())]


def test_a_short_request_takes_none_as_only_the_servers_runtimes_are_known():
    assert searchservices.discover_plan(wish("una comedia cortita")) == []


def test_the_ai_candidates_take_the_kinds_in_turns_well_rated_and_not_the_servers():
    films = [result(900001, "Comedia uno"), result(900002, "Comedia del servidor"),
             result(900003, "Comedia mal valorada", rating=5.2), result(900004, "Comedia poco vista", votes=12),
             result(900005, "Comedia apartada"), result(900006, "Comedia dos", genres=(35, 18))]
    series = [result(900101, "Serie uno", kind="Series", genres=(35, 10762)),
              result(900102, "Tertulia", kind="Series", genres=(10767,)), result(900103, "Serie dos", kind="Series"),
              result(900001, "Comedia uno")]
    found = searchservices.ai_candidates([films, series], TODAY, server_has={("Movie", "900002")},
                                         put_aside={"Movie:900005"})
    assert [(entry["kind"], entry["tmdb"]) for entry in found] == [
        ("Movie", "900001"), ("Series", "900101"), ("Movie", "900006"), ("Series", "900103")]
    first = found[0]
    assert first == {"kind": "Movie", "tmdb": "900001", "title": "Comedia uno", "year": 2024, "poster": "/p.jpg",
                     "backdrop": "", "genres": ["Comedia"], "rating": 7.1, "votes": 300, "premise": ""}
    assert found[1]["genres"] == ["Comedia", "Familia"]
    assert len(searchservices.ai_candidates([films, series], TODAY, count=2)) == 2


def test_gemini_gets_only_the_title_year_type_genres_rating_and_premise_of_them():
    """The user's choice of 1 December 2026: a title of the user's services goes with its premise too, from
    TMDb's overview, cut to a short line, so Gemini can tell what it is about as the library's cards tell it."""
    overview = ("Dos hermanas heredan un chiringuito en una playa de Almería y descubren que el negocio esconde "
                "una deuda con medio pueblo. Nada sale como esperaban.")
    found = searchservices.ai_candidates([[result(900001, "Comedia uno", overview=overview)]], TODAY)
    entry = ai.outside_entry(found[0])
    line = ai.line(entry, 151)
    assert line.startswith("151. Comedia uno (2024) · película · Comedia · TMDb 7,1 · de qué va: Dos hermanas heredan")
    assert line.endswith("…") and len(entry["premise"]) <= searchservices.PREMISE + 1
    assert "Nada sale" not in line and "/p.jpg" not in line and "900001" not in line
    # Without an overview nothing more goes, and the themed rows' titles of the user's services never carry one
    bare = ai.outside_entry(searchservices.ai_candidates([[result(900002, "Comedia dos")]], TODAY)[0])
    assert ai.line(bare, 152) == "152. Comedia dos (2024) · película · Comedia · TMDb 7,1"
    themed = ai.outside_entry({"kind": "Movie", "tmdb": "900003", "title": "Otra", "year": 2020, "genres": ["Drama"],
                               "rating": 7.0, "overview": "Una historia inventada que no se envía."})
    assert "premise" not in themed


def test_the_titles_named_for_the_request_come_first_each_once():
    named = [result(900010, "Verano en rojo"), result(900001, "Comedia uno")]
    found = searchservices.ai_candidates([[result(900001, "Comedia uno"), result(900002, "Comedia dos")]], TODAY,
                                         named=named)
    assert [entry["tmdb"] for entry in found] == ["900010", "900001", "900002"]
    assert len(searchservices.ai_candidates([[result(900001, "Comedia uno")]], TODAY, named=named, count=2)) == 2


def test_lists_are_taken_in_turns_without_what_the_server_has_or_was_put_aside():
    first = [result(900001, "Uno"), result(900002, "Dos"), result(900003, "Tres")]
    second = [result(900101, "Cuatro"), result(900001, "Uno")]
    found = searchservices.picked([first, second], TODAY, server_has={("Movie", "900002")},
                                  put_aside={"Movie:900003"})
    assert [card["id"] for card in found] == ["900001", "900101"]


def test_the_requests_own_words_are_searched_as_written():
    def words(text):
        return searchservices.request_words(text, ai.read_wish(text, today=datetime.date(2026, 12, 1)))
    assert words("algo de verano para reír") == ["verano"]
    assert words("una peli navideña para ver juntos") == ["navideña"]
    assert words("terror japonés") == []  # a genre and a nationality: discover asks for them
    assert words("una comedia romántica") == []
    assert words("algo de piratas, tesoros y islas desiertas") == ["piratas", "tesoros"]  # two at most
    assert searchservices.STEM == ai.STEM
    # The description of one title keeps its words to itself (kodyfin.aisearch.wish drops them)
    plot = ai.read_wish("la peli de los perros y el accidente")._replace(words=())
    assert searchservices.request_words("la peli de los perros y el accidente", plot) == []


def test_a_premise_is_a_short_line_of_the_overview():
    assert searchservices.premise("") == ""
    found = searchservices.premise("Un buzo de la Guardia Civil encuentra un coche en la ría. Dentro hay algo.")
    assert found == "Un buzo de la Guardia Civil encuentra un coche en la ría."
    # A first sentence that only sets the scene takes the next one too, as the library's cards do
    found = searchservices.premise("Cádiz, 1999. Dos hermanas heredan un chiringuito.")
    assert found == "Cádiz, 1999. Dos hermanas heredan un chiringuito."
    long = "Una familia " + "muy " * 40 + "rara."
    assert len(searchservices.premise(long)) <= searchservices.PREMISE + 1 and searchservices.premise(long).endswith("…")


def test_a_pick_of_gemini_is_checked_against_where_to_watch_it_as_the_rows_are():
    picked = searchservices.ai_candidates([[result(900001, "Comedia uno"), result(900002, "Comedia dos")]], TODAY)
    offers = {("Movie", "900001"): NETFLIX, ("Movie", "900002"): PRIME_RENT}
    shown = searchservices.checked(picked, offers, {"netflix", "prime"})
    assert [(entry["tmdb"], entry["service"], entry["genres"]) for entry in shown] == [("900001", "netflix", ["Comedia"])]


# ----- TMDb -------------------------------------------------------------------------------------

class Transport(object):
    def __init__(self, answers):
        self.answers, self.calls = answers, []

    def __call__(self, target, headers):
        path, _, query = target.partition("?")
        self.calls.append((path, dict(urllib.parse.parse_qsl(query))))
        return 200, json.dumps(self.answers.get(path) or {}).encode("utf-8")


def test_search_cards_keep_what_buscar_shows_and_sends():
    transport = Transport({"/3/search/multi": {"results": [
        {"id": 900001, "media_type": "movie", "title": "El último verano", "original_title": "The Last Summer",
         "release_date": "2024-07-05", "vote_count": 210, "vote_average": 6.84, "poster_path": "/v.jpg",
         "backdrop_path": "/b.jpg", "genre_ids": [35, 18], "adult": False, "popularity": 31.5,
         "overview": "Dos hermanas  vuelven a la casa de la playa."},
        {"id": 900002, "media_type": "person", "name": "Una persona"},
        {"id": 900003, "media_type": "tv", "name": "Verano infinito", "first_air_date": "", "genre_ids": [True, 18]}]}})
    client = tmdb.Client("k" * 32, transport=transport)
    cards = client.search_cards("verano")
    assert cards[0] == {"id": "900001", "kind": "Movie", "title": "El último verano", "original": "The Last Summer",
                        "year": 2024, "votes": 210, "date": "2024-07-05", "rating": 6.84, "poster": "/v.jpg",
                        "backdrop": "/b.jpg", "genres": [35, 18], "adult": False, "popularity": 31.5,
                        "overview": "Dos hermanas vuelven a la casa de la playa."}
    assert [card["id"] for card in cards] == ["900001", "900003"] and cards[1]["genres"] == [18]
    assert transport.calls[0][1]["query"] == "verano" and transport.calls[0][1]["include_adult"] == "false"


def test_discover_cards_ask_for_a_requests_titles_on_the_users_services():
    transport = Transport({"/3/discover/tv": {"total_pages": 3, "results": [
        {"id": 900101, "name": "Serie uno", "first_air_date": "2023-01-01", "vote_count": 80, "vote_average": 7.0,
         "poster_path": "/s.jpg", "genre_ids": [35]}]}})
    client = tmdb.Client("k" * 32, transport=transport)
    cards, pages = client.discover_cards("Series", (8, 1796), ("flatrate", "free", "ads"), genre_ids=(35, 18),
                                         years=(1980, 1989), countries=("JP", "KR"), min_votes=50, min_rating=6.0)
    assert pages == 3 and cards[0]["kind"] == "Series" and cards[0]["title"] == "Serie uno"
    path, query = transport.calls[0]
    assert path == "/3/discover/tv"
    assert query["with_watch_providers"] == "8|1796" and query["watch_region"] == "ES"
    assert query["with_watch_monetization_types"] == "flatrate|free|ads" and query["with_genres"] == "35|18"
    assert query["first_air_date.gte"] == "1980-01-01" and query["first_air_date.lte"] == "1989-12-31"
    assert query["with_origin_country"] == "JP|KR" and query["vote_count.gte"] == "50"
    assert query["vote_average.gte"] == "6.0" and query["language"] == "es-ES" and "page" not in query
    client.discover_cards("Movie", (337,), ("flatrate",), years=(2024, 2027), page=2)
    path, query = transport.calls[1]
    assert path == "/3/discover/movie" and query["primary_release_date.gte"] == "2024-01-01"
    assert query["page"] == "2" and "with_genres" not in query and "with_origin_country" not in query
    assert "vote_average.gte" not in query


# ----- the window -----------------------------------------------------------------------------------

def test_the_windows_rows_draw_the_captions_and_notes_python_sets():
    """Películas (810) and Series (820) draw a caption under each poster (SearchPosterLayouts reads
    ListItem.Property(caption)) and their note beside the title (searchwindow.py sets kodyfin.search.note810
    and note820), and the strings the window localises the note with exist in both languages."""
    import re
    import xml.etree.ElementTree as ET
    from pathlib import Path

    root = Path(__file__).resolve().parent.parent / "addons"
    window = ET.parse(root / "skin.kodyfin.tv/1080i/script-kodyfin-search.xml")
    lists = {control.get("id"): control for control in window.iter("control") if control.get("type") == "fixedlist"}
    for list_id in ("810", "820"):
        layouts = [include.get("content") for include in lists[list_id].iter("include")]
        assert layouts == ["SearchPosterLayouts"], list_id
    notes = {param.get("value") for include in window.iter("include") if include.get("content") == "SearchRowTitle"
             for param in include.iter("param") if param.get("name") == "note"}
    assert notes == {"kodyfin.search.note810", "kodyfin.search.note820"}
    source = (root / "plugin.video.kodyfin/resources/lib/searchwindow.py").read_text(encoding="utf-8")
    assert '"note{}".format(list_id)' in source and '"caption"' in source
    ids = re.search(r"SERVICE_TEXT_IDS = \{([^}]*)\}", source).group(1)
    for language in ("en_gb", "es_es"):
        strings = (root / "plugin.video.kodyfin/resources/language/resource.language.{}/strings.po".format(language)
                   ).read_text(encoding="utf-8")
        for number in re.findall(r"\d{5}", ids):
            assert 'msgctxt "#{}"'.format(number) in strings, (language, number)
