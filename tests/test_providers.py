"""Where to watch a title in Spain (kodyfin.providers): TMDb's answers in their shape, made up."""

import json
import urllib.parse

from kodyfin import providers, tmdb


def answer(**regions):
    """TMDb's watch providers answer: {region: {kind: [(id, name, priority)]}}."""
    return {"id": 900101, "results": {
        region: dict({"link": "https://www.themoviedb.org/movie/900101/watch?locale=" + region},
                     **{kind: [{"provider_id": pid, "provider_name": name, "display_priority": priority,
                                "logo_path": "/made-up.jpg"} for pid, name, priority in entries]
                        for kind, entries in kinds.items()})
        for region, kinds in regions.items()}}


SPAIN = answer(
    ES={"rent": [(10, "Amazon Video", 34), (2, "Apple TV Store", 6)],
        "flatrate": [(1796, "Netflix Standard with Ads", 52), (8, "Netflix", 0), (1825, "HBO Max Amazon Channel", 87),
                     (2241, "Movistar Plus+", 5)],
        "buy": [(2, "Apple TV Store", 6)],
        "ads": [(2285, "JustWatch TV Free", 4)]},
    US={"flatrate": [(15, "Hulu", 1)]})


class Spanish(providers.Texts):
    flatrate = "En {name}"
    free = "Gratis en {name}"
    ads = "Gratis con anuncios en {name}"
    rent = "En alquiler en {name}"
    buy = "A la venta en {name}"
    also = "también {offer}"
    chip = "En {name}"
    nowhere = "No disponible"
    nowhere_hint = "Por ahora ninguna app la tiene en España"
    opens = "OK la abre en {name}"
    source = "Fuente: JustWatch"


def test_spain_alone_subscriptions_first_kodyfins_apps_first_one_per_app():
    found = providers.offers(SPAIN)
    # Netflix and its plan with ads are one; the Amazon channel and JustWatch's own are no app of the TV;
    # Prime Video's rental comes before Apple TV's, though TMDb lists Apple TV first
    assert found == [providers.Offer("flatrate", 8, "Netflix"), providers.Offer("flatrate", 2241, "Movistar Plus+"),
                     providers.Offer("rent", 10, "Prime Video"), providers.Offer("rent", 2, "Apple TV"),
                     providers.Offer("buy", 2, "Apple TV")]
    assert providers.offers(SPAIN, region="FR") == []
    assert providers.offers({}) == [] and providers.offers(None) == []


def test_what_the_lines_say():
    found = providers.offers(SPAIN)
    texts = Spanish()
    assert providers.where(found, texts) == "En Netflix"
    assert providers.also(found, texts) == "También en Movistar Plus+"
    assert providers.both(found, texts) == "En Netflix · en Movistar Plus+"
    assert providers.chip(found, texts) == "EN NETFLIX"
    assert providers.mark(found) == "netflix"
    rented = providers.offers(answer(ES={"rent": [(10, "Amazon Video", 1)], "buy": [(2, "Apple TV Store", 6)]}))
    assert providers.where(rented, texts) == "En alquiler en Prime Video"
    assert providers.both(rented, texts) == "En alquiler en Prime Video · a la venta en Apple TV"
    assert providers.chip(rented, texts) == "EN PRIME VIDEO"
    assert providers.mark(rented) == "prime"
    # The same app twice says nothing more
    once = providers.offers(answer(ES={"flatrate": [(119, "Amazon Prime Video", 1)], "rent": [(10, "Amazon Video", 2)]}))
    assert providers.also(once, texts) == "" and providers.both(once, texts) == "En Prime Video"
    # Nowhere
    assert providers.where([], texts) == "No disponible" and providers.chip([], texts) == "NO DISPONIBLE"
    assert providers.mark([]) == ""
    assert providers.mark(providers.offers(answer(ES={"flatrate": [(1899, "HBO Max", 18)]}))) == providers.OTHER


def test_the_heros_hint_says_what_ok_does_and_credits_justwatch():
    texts = Spanish()
    found = providers.offers(answer(ES={"flatrate": [(8, "Netflix", 0)], "rent": [(10, "Amazon Video", 34)]}))
    assert providers.hint(found, None, texts) == ("También en alquiler en Prime Video · OK la abre en Netflix · "
                                                  "Fuente: JustWatch")
    # Netflix not on the TV: Prime Video opens it
    tv = {"com.amazon.amazonvideo.livingroom": "Prime Video"}
    assert providers.hint(found, tv, texts) == ("También en alquiler en Prime Video · OK la abre en Prime Video · "
                                                "Fuente: JustWatch")
    assert providers.hint([], None, texts) == "Por ahora ninguna app la tiene en España · Fuente: JustWatch"


def test_the_apps_and_what_opens_a_title_in_each():
    netflix, prime, disney = (providers.App(*app) for app in providers.APPS)
    assert providers.launch(netflix, "El último verano, 2") == (
        "StartAndroidActivity(com.netflix.ninja,android.intent.action.VIEW,,"
        "nflx://www.netflix.com/search?q=El%20%C3%BAltimo%20verano%2C%202)")
    assert providers.launch(prime, "Turno (de) noche").endswith(
        "https://app.primevideo.com/search?phrase=Turno%20%28de%29%20noche)")
    assert "https://www.disneyplus.com/search?q=Malva" in providers.launch(disney, "Malva")
    # No comma, bracket or quote of the title reaches Kodi's parser of builtins
    command = providers.launch(netflix, 'Uno, "dos" (tres)')
    inside = command[len("StartAndroidActivity("):-1]
    assert inside.count(",") == 3 and "(" not in inside and ")" not in inside and '"' not in inside
    # Another provider's app opens at its home, found among the TV's apps by its name
    other = providers.App("es.made.up", "Movistar Plus+", providers.OTHER, "es.made.up", "")
    assert providers.launch(other, "Malva") == "StartAndroidActivity(es.made.up)"


def test_which_app_opens_an_offer():
    found = providers.offers(SPAIN)
    # Not known what the TV has (the computer): the first of Kodyfin's apps
    offer, app = providers.opener(found, None)
    assert (offer.name, app.package) == ("Netflix", "com.netflix.ninja")
    # Netflix missing, Movistar Plus+ there under its own label
    tv = {"es.made.up.movistar": "Movistar Plus+", "com.made.up.other": "Otra"}
    offer, app = providers.opener(found, tv)
    assert (offer.name, app.package, app.link) == ("Movistar Plus+", "es.made.up.movistar", "")
    # Nothing of it on the TV
    assert providers.opener(found, {"com.made.up.other": "Otra"}) == (None, None)
    assert providers.opener([], None) == (None, None)
    # A label is matched whole, or with a short tail ("HBO Max TV"), never by a fragment
    hbo = providers.Offer("flatrate", 1899, "HBO Max")
    assert providers.app_for(hbo, {"com.made.up.hbo": "HBO Max TV"}).package == "com.made.up.hbo"
    assert providers.app_for(hbo, {"com.made.up.hbo": "HBO"}) is None


def test_the_tvs_apps_from_kodis_listing():
    files = [{"file": "androidapp://sources/apps/com.netflix.ninja", "label": "Netflix"},
             {"file": "androidapp://sources/apps/es.made.up/", "label": " Made Up "},
             {"file": "special://elsewhere/x", "label": "no"}]
    assert providers.installed_apps(files) == {"com.netflix.ninja": "Netflix", "es.made.up": "Made Up"}


def test_details_for_the_hero():
    film = {"title": "El último verano", "original_title": "The Last Summer", "release_date": "2024-06-01",
            "runtime": 112, "genres": [{"id": 18, "name": "Drama"}, {"id": 10749, "name": "Romance"}],
            "vote_average": 7.2, "vote_count": 210, "overview": "Dos hermanas vuelven.", "poster_path": "/p.jpg",
            "backdrop_path": "/b.jpg", "status": "Released"}
    assert providers.about(film, "Movie") == {
        "title": "El último verano", "original": "The Last Summer", "year": 2024, "runtime": 112,
        "genres": ["Drama", "Romance"], "rating": 7.2, "votes": 210, "overview": "Dos hermanas vuelven.",
        "poster": "/p.jpg", "backdrop": "/b.jpg"}
    series = {"name": "Código Atlas", "first_air_date": "2019-01-04", "last_air_date": "2023-03-01", "status": "Ended",
              "genres": [{"name": "Sci-Fi & Fantasy"}], "vote_average": 0}
    assert providers.about(series, "Series") == {"title": "Código Atlas", "year": 2019, "end": 2023,
                                                 "genres": ["Sci-Fi & Fantasy"]}
    # A series still running has no end year
    assert "end" not in providers.about(dict(series, status="Returning Series"), "Series")


def test_the_cache_keeps_what_others_wrote_and_the_newest(tmp_path):
    path = str(tmp_path / "watch.json")
    found = providers.offers(SPAIN)
    providers.merge(path, {"Movie:900101": providers.entry(found, now=1000)})
    providers.merge(path, {"Series:900102": providers.entry([], now=2000)}, apps={"at": 5, "installed": {"a": "A"}})
    cache = providers.load(path)
    assert set(cache["titles"]) == {"Movie:900101", "Series:900102"}
    assert providers.known(cache, "Movie:900101", now=1000 + 60) == found
    assert providers.known(cache, "Movie:900101", now=1000 + providers.WEEK + 1) is None
    assert providers.known(cache, "Series:900102", now=2001) == []  # known: nothing offers it
    assert providers.known(cache, "Movie:900199") is None
    assert providers.installed_of(cache) == {"a": "A"}
    # The newest stay, and what was just written
    for n in range(5):
        providers.merge(path, {"Movie:9002{:02d}".format(n): providers.entry([], now=3000 + n)}, keep=3)
    titles = providers.load(path)["titles"]
    assert set(titles) == {"Movie:900202", "Movie:900203", "Movie:900204"}
    # Anything unreadable is an empty cache
    (tmp_path / "bad.json").write_text("[1, 2", encoding="utf-8")
    assert providers.load(str(tmp_path / "bad.json")) == {"titles": {}, "apps": {}}
    assert providers.installed_of({"titles": {}, "apps": {}}) is None


def test_the_client_asks_for_providers_without_a_language_and_details_with_them():
    calls = []

    def transport(target, headers):
        path, _, query = target.partition("?")
        calls.append((path, dict(urllib.parse.parse_qsl(query))))
        return 200, json.dumps(SPAIN).encode("utf-8")
    client = tmdb.Client("aaaabbbbccccddddeeeeffff00001111", transport=transport)
    client.watch_providers("Series", 900103)
    client.details("Movie", 900101)
    assert calls[0][0] == "/3/tv/900103/watch/providers" and "language" not in calls[0][1]
    assert calls[1][0] == "/3/movie/900101"
    assert calls[1][1]["append_to_response"] == "watch/providers" and calls[1][1]["language"] == "es-ES"
