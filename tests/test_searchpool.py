"""Buscar's AI row prepared by the service (kodyfin.searchpool): the file answers as the pool built in
Buscar does (kodyfin.ai.Pool), keeps its cards while they serve, and serves only its server, hidden
libraries and week. The titles are invented."""

import datetime

import pytest

from kodyfin import ai, aisearch, reasons, searchpool, serverindex
from kodyfin.discovery import Catalog

TODAY = datetime.date.today()  # Pool._scored reads today's year: the file is made the same day
SOURCE = "server-a"
GENRES = ("Terror", "Drama", "Comedia", "Romance", "Acción", "Animación", "Familia", "Ciencia ficción",
          "Suspense", "Misterio", "Documental", "Western")
WORDS = ("Noche", "Lobos", "Casa", "Vela", "Fuego", "Azul", "Faro", "Ceniza", "Sombra", "Río")
PROFILE = {"Terror": 0.8, "Drama": 0.5, "Comedia": 0.3, "Animación": 0.2}


def copy(item_id, library="pelis", kind="Movie", genres=("Drama",), rating=7.5, year=2020, name=None,
         added="2025-01-01T00:00:00.0000000Z", group=None):
    return (item_id, library, kind, name or "Title " + item_id, year, item_id, added, 0,
            group or "{}:tmdb:{}".format(kind, item_id), serverindex.genre_text(genres), rating)


def catalog_rows():
    rows = []
    for n in range(140):
        kind = "Series" if n % 4 == 0 else "Movie"
        genres = tuple(dict.fromkeys(GENRES[(n * step) % len(GENRES)] for step in (1, 3, 7)[:1 + n % 3]))
        library = "infantil" if n % 11 == 0 else "series" if kind == "Series" else "pelis"
        rating = None if n % 13 == 0 else 9.9 if n == 17 else round(5.0 + (n * 37 % 40) / 10.0, 3)
        rows.append(copy("t{:03d}".format(n), library, kind, genres, rating, 1960 + n * 7 % 66,
                         "{} {} {}".format(WORDS[n % 10], WORDS[n * 3 % 10], n)))
    rows += [
        # A second copy in a hidden library: the card shows the other
        copy("t001-hidden", "oculta", genres=("Romance",), group="Movie:tmdb:t001"),
        copy("only-hidden", "oculta", genres=("Terror",), name="Ceniza oculta"),
        copy("colon", genres=("Misterio",), name="Faro azul: la noche (2019)", year=None),
        copy("bare", genres=(), name="Sin géneros", year=None, rating=None),
        copy("twin-a", "oculta", genres=("Comedia",), name="Gemelas"),
        copy("twin-b", genres=("Comedia",), name="Gemelas", year=2001),
        copy("sere", "series", "Series", ("Drama",), name="Río de ceniza", added="2026-11-01T00:00:00.0000000Z"),
    ]
    return rows


def ai_input():
    return {"started": ["Movie:tmdb:t005", "Series:tmdb:t008"], "disliked": ["Movie:tmdb:t010"],
            "profile": PROFILE, "history": [{"title": "Historia vista", "year": 2020, "kind": "Movie",
                                             "genres": ["Terror"], "rating": "up"}]}


IMDB = {("Movie", "tt001"): "Movie:tmdb:t001", ("Movie", "tt001b"): "Movie:tmdb:t001",
        ("Series", "tt004"): "Series:tmdb:t004"}


def item(copy_id, kind="Movie"):
    """The server's item of a copy, as Client.facts gives it without people."""
    number = sum(map(ord, copy_id))
    found = {"Id": copy_id, "Type": kind, "RunTimeTicks": (20 + number % 120) * 600000000,
             "Overview": "Una historia inventada número {} que ocurre en un faro durante una noche larga.".format(number),
             "ProductionLocations": ["Japan"] if number % 3 == 0 else ["Spain", "France"]}
    if kind == "Series":
        found.update({"ChildCount": 1 + number % 4, "RecursiveItemCount": 8 + number % 30})
    if number % 5 == 0:
        found["OriginalTitle"] = "かげ"
    return found


def made(tmp_path, catalog, previous=None, day=TODAY, cards=False, between=None):
    draft = searchpool.Draft(catalog, {"oculta"}, {"infantil"}, ai_input(), IMDB, day, SOURCE, previous, between)
    if cards:
        draft.add([item(copy_id, catalog.titles[catalog.group_of[copy_id]].kind) for copy_id in draft.wanted()])
    path = str(tmp_path / searchpool.FILENAME)
    draft.write(path)
    return draft, path


@pytest.fixture
def pools(tmp_path):
    catalog = Catalog(catalog_rows(), {"oculta"}, {"infantil"})
    classic = ai.Pool(catalog, ai_input()["started"], ai_input()["disliked"], PROFILE, {"oculta"}, {"infantil"})
    _, path = made(tmp_path, catalog)
    prepared, why = searchpool.load(path, SOURCE, {"oculta"})
    assert why == ""
    return catalog, classic, prepared


QUERIES = ("algo de miedo", "una comedia romántica de los 90", "algo para ver esta noche", "dibujos para los niños",
           "algo antiguo del oeste", "una serie de drama", "algo de sombras", "algo reciente de acción",
           "un documental", "una serie como Fuego Casa 4", "algo como Fuego Casa 4", "una peli como Faro Sombra 6",
           "algo de miedo cortito", "series de amor", "una serie de terror", "una serie de suspense",
           "una serie de aventuras", "una serie histórica", "algo romántico")


@pytest.mark.parametrize("query", QUERIES)
@pytest.mark.parametrize("count", (12, ai.ASK_CANDIDATES))
def test_the_prepared_pool_answers_as_the_pool_built_in_buscar(pools, query, count):
    catalog, classic, prepared = pools
    wish = aisearch.wish(classic, query)
    assert aisearch.wish(prepared, query) == wish
    keys = classic.candidates(wish, count)
    assert keys and prepared.candidates(wish, count) == keys
    assert prepared.entries(keys, wish) == classic.entries(keys, wish)


def test_the_titles_it_may_offer_and_how_they_are_found(pools):
    catalog, classic, prepared = pools
    assert prepared.keys == classic.keys and "Movie:tmdb:t005" not in prepared.keys  # begun
    assert "Movie:tmdb:only-hidden" not in prepared.keys
    # Buscar's local checks read the columns as they read the index
    names = aisearch.title_names(title.name for title in catalog.titles.values() if title.visible)
    assert prepared.lookup() == names and "la noche 2019" in names
    assert dict(prepared.imdb_keys().mapping()) == IMDB
    assert prepared.catalog.by_tmdb.get(("Series", "t004")) == "Series:tmdb:t004"
    assert prepared.catalog.group_of.get("t001") == "Movie:tmdb:t001"
    assert prepared.catalog.shown_copy("Movie:tmdb:t001", False) == "t001"  # not the hidden copy
    for guess in (ai.Guess("Gemelas", "", 2001, "Movie", ""), ai.Guess("Gemelas", "", 1990, "Movie", ""),
                  ai.Guess("Faro azul: la noche", "", None, "Movie", ""), ai.Guess("Ceniza oculta", "", None, "Movie", ""),
                  ai.Guess("Río de ceniza", "", 2003, "Series", "")):
        assert aisearch.by_name(prepared.catalog, guess) == aisearch.by_name(catalog, guess)
    title, original = prepared.catalog.titles["Movie:tmdb:t017"], catalog.titles["Movie:tmdb:t017"]
    assert (title.name, title.year, title.genres, title.rating, title.visible, title.eligible) == (
        original.name, original.year, original.genres, original.rating, original.visible, original.eligible)


def test_cards_made_ahead_go_as_the_server_s_would(tmp_path):
    catalog = Catalog(catalog_rows(), {"oculta"}, {"infantil"})
    draft, path = made(tmp_path, catalog, cards=True)
    assert draft.counts() == (len(draft.wanted(10 ** 6)) + draft.counts()[0], draft.counts()[1])
    prepared, _ = searchpool.load(path, SOURCE, {"oculta"})
    classic = ai.Pool(catalog, ai_input()["started"], ai_input()["disliked"], PROFILE, {"oculta"}, {"infantil"})

    class NoServer(object):
        def facts(self, ids, people=True):
            raise AssertionError("asked the server for {}".format(ids))

    for query in ("algo de miedo", "dibujos para los niños", "algo de miedo cortito"):
        wish = aisearch.wish(classic, query)
        keys = classic.candidates(wish, ai.SHORT_POOL)
        classic.cards = {copy_id: item(copy_id, catalog.titles[key].kind)
                         for key, copy_id in zip(keys, classic.shown(keys))}
        assert prepared.short(keys, NoServer()) == classic.short(keys, NoServer())
        assert aisearch.cards(prepared, keys, wish, NoServer()) == classic.entries(keys, wish)
    entry = next(entry for entry in prepared.entries(keys, wish) if entry.get("countries") == ["Japón"])
    assert entry["premise"].startswith("Una historia inventada") and entry["minutes"]


def test_a_card_missing_is_asked_for_at_the_question(tmp_path):
    catalog = Catalog(catalog_rows(), {"oculta"}, {"infantil"})
    _, path = made(tmp_path, catalog)
    prepared, _ = searchpool.load(path, SOURCE, {"oculta"})
    asked = []

    class Server(object):
        def facts(self, ids, people=True):
            asked.append((list(ids), people))
            return [item(copy_id) for copy_id in ids]

    wish = aisearch.wish(prepared, "algo de miedo")
    keys = prepared.candidates(wish, 5)
    entries = aisearch.cards(prepared, keys, wish, Server())
    assert asked == [(prepared.shown(keys), False)] and all(entry.get("premise") for entry in entries)


def test_cards_are_kept_while_they_serve(tmp_path):
    catalog = Catalog(catalog_rows(), {"oculta"}, {"infantil"})
    first, path = made(tmp_path, catalog, cards=True)
    cards, titles = first.counts()
    assert cards == titles == len(first.columns["copies"]) - 5  # all but 3 begun or disliked, 2 hidden
    kept = searchpool.cards_of(searchpool.read(path), SOURCE)
    assert len(kept) == cards and searchpool.cards_of(searchpool.read(path), "server-b") == {}
    # The next day, every card serves...
    draft = searchpool.Draft(catalog, {"oculta"}, {"infantil"}, ai_input(), IMDB, TODAY + datetime.timedelta(days=1),
                             SOURCE, kept)
    assert draft.wanted() == [] and draft.counts() == (cards, titles)
    # ...but a series with an episode since, and a month later none
    rows = catalog_rows()
    rows[-1] = rows[-1][:6] + ((TODAY + datetime.timedelta(days=1)).isoformat() + "T08:00:00.0000000Z",) + rows[-1][7:]
    later = Catalog(rows, {"oculta"}, {"infantil"})
    draft = searchpool.Draft(later, {"oculta"}, {"infantil"}, ai_input(), IMDB, TODAY + datetime.timedelta(days=2),
                             SOURCE, kept)
    assert draft.wanted() == ["sere"]
    draft = searchpool.Draft(catalog, {"oculta"}, {"infantil"}, ai_input(), IMDB,
                             TODAY + datetime.timedelta(days=searchpool.CARD_DAYS), SOURCE, kept)
    assert len(draft.wanted()) == titles


def test_the_likeliest_titles_get_their_cards_first(tmp_path):
    catalog = Catalog(catalog_rows(), {"oculta"}, {"infantil"})
    draft, _ = made(tmp_path, catalog)
    wanted = draft.wanted(10)
    best = sorted(draft.wanted(10 ** 6), key=lambda copy_id: -ai.base_score(
        catalog.titles[catalog.group_of[copy_id]], PROFILE, TODAY.year))
    assert len(wanted) == 10 and set(wanted) == set(best[:10])
    assert not {"t005", "t010", "only-hidden", "t001-hidden"} & set(draft.wanted(10 ** 6))


def test_a_file_serves_its_server_its_hidden_libraries_and_its_week(tmp_path):
    catalog = Catalog(catalog_rows(), {"oculta"}, {"infantil"})
    _, path = made(tmp_path, catalog)
    assert searchpool.load(path, "server-b", {"oculta"}) == (None, "another server or user")
    assert searchpool.load(path, SOURCE, {"oculta", "other"}) == (None, "other hidden libraries")
    week = TODAY + datetime.timedelta(days=searchpool.MAX_AGE)
    assert searchpool.load(path, SOURCE, {"oculta"}, week)[1] == ""
    assert searchpool.load(path, SOURCE, {"oculta"}, week + datetime.timedelta(days=1)) == (None, "8 days old")
    assert searchpool.load(str(tmp_path / "none.json"), SOURCE, {"oculta"}) == (None, "none")
    (tmp_path / "broken.json").write_text('{"version": 1, "source": "server-a"', encoding="utf-8")
    assert searchpool.load(str(tmp_path / "broken.json"), SOURCE, {"oculta"}) == (None, "none")
    (tmp_path / "old.json").write_text('{"version": 0}\n', encoding="utf-8")
    assert searchpool.read(str(tmp_path / "old.json")) is None


def test_the_service_pauses_between_steps(tmp_path, monkeypatch):
    monkeypatch.setattr(searchpool, "STEP", 10)
    catalog = Catalog(catalog_rows(), {"oculta"}, {"infantil"})
    pauses = []
    made(tmp_path, catalog, between=lambda: pauses.append(1))
    assert len(pauses) >= len(catalog.titles) // 10


def test_a_card_reads_back_as_reasons_makes_it():
    for copy_id, kind, genres in (("t003", "Movie", ("Animación",)), ("t004", "Series", ("Drama",)),
                                  ("x", "Movie", ())):
        found = item(copy_id, kind)
        card = searchpool.card_of(found, 1, 1)
        assert searchpool.facts_from(card, genres) == reasons.facts_of(found, genres)


@pytest.mark.parametrize("query, countries", [
    ("terror japonés", ("Japón",)), ("una serie coreana", ("Corea del Sur",)),
    ("algo nórdico de crímenes", ("Dinamarca", "Finlandia", "Islandia", "Noruega", "Suecia")),
    ("una comedia española", ("España",)), ("una comedia en inglés", ()), ("algo de miedo", ()),
])
def test_a_request_names_its_countries_and_they_are_no_name_to_look_for(query, countries):
    wish = ai.read_wish(query, today=TODAY)
    assert wish.countries == countries and not any(stem in ("japon", "corea", "nordi", "espan", "ingle")
                                                   for stem in wish.words)
    assert set(ai.read_wish("algo en español", today=TODAY).countries) >= {"España", "México", "Argentina"}


def test_the_titles_of_the_countries_named_go_first(tmp_path):
    """The prepared pool knows each title's countries from its card: "terror japonés" sent 11 of the
    server's 35 Japanese horror titles among its 150 candidates when only genres, rating, taste and
    freshness ranked them (the TV, 30 November 2026)."""
    catalog = Catalog(catalog_rows(), {"oculta"}, {"infantil"})
    _, path = made(tmp_path, catalog, cards=True)
    prepared, _ = searchpool.load(path, SOURCE, {"oculta"})
    classic = ai.Pool(catalog, ai_input()["started"], ai_input()["disliked"], PROFILE, {"oculta"}, {"infantil"})
    wish = aisearch.wish(prepared, "terror japonés")
    keys = prepared.candidates(wish, ai.ASK_CANDIDATES)
    japanese = [key for key in keys if "Japón" in (prepared.facts(key, prepared.shown([key])[0]) or {}).get(
        "countries", ())]
    assert 0 < len(japanese) < len(keys) and keys[:len(japanese)] == japanese
    assert sorted(keys) == sorted(classic.candidates(wish, ai.ASK_CANDIDATES)) != keys  # the same titles, reordered
    assert prepared.candidates(wish._replace(countries=()), 12) == classic.candidates(wish, 12)


def test_a_series_whose_premise_reads_as_the_genre_goes_before_the_other_stand_ins(tmp_path):
    """TMDb gives series no Terror: those filed under its stand-ins, or not, whose card's premise reads
    as horror go after the series that carry Terror and before the stand-ins whose premise does not."""
    rows = [copy("own", "series", "Series", ("Terror", "Drama"), 6.0, name="La casa del páramo"),
            copy("read", "series", "Series", ("Misterio",), 6.5, name="El faro gris"),
            copy("plain", "series", "Series", ("Misterio",), 7.5, name="Distrito oeste"),
            copy("only", "series", "Series", ("Drama",), 7.0, name="Las cartas"),
            copy("scifi", "series", "Series", ("Ciencia ficción",), 8.9, name="Órbita"),
            copy("film", "pelis", "Movie", ("Terror",), 7.0, name="La cripta")]
    catalog = Catalog(rows)
    overviews = {"own": "Una familia se muda al páramo.",
                 "read": "Un pueblo costero donde los fantasmas de los ahogados vuelven cada invierno.",
                 "plain": "Dos inspectores investigan una red de corrupción en la ciudad.",
                 "only": "A widow is haunted by the ghost of her husband.",  # a drama alone: its premise lets it in
                 "scifi": "Una nave colonial viaja hacia un planeta lejano."}
    draft = searchpool.Draft(catalog, set(), set(), {}, {}, TODAY, SOURCE)
    draft.add([{"Id": copy_id, "Type": "Series", "Overview": text} for copy_id, text in overviews.items()])
    path = str(tmp_path / searchpool.FILENAME)
    draft.write(path)
    prepared, _ = searchpool.load(path, SOURCE, set())
    assert prepared.candidates(prepared.wish("una serie de terror", TODAY)) == [
        "Series:tmdb:own", "Series:tmdb:only", "Series:tmdb:read", "Series:tmdb:scifi", "Series:tmdb:plain"]
    # Without cards (the pool built in Buscar), the stand-ins by rating alone, and no drama
    classic = ai.Pool(catalog).candidates(ai.Pool(catalog).wish("una serie de terror", TODAY))
    assert classic == ["Series:tmdb:own", "Series:tmdb:scifi", "Series:tmdb:plain", "Series:tmdb:read"]
