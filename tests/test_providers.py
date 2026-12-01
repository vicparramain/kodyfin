"""Where to watch a title in Spain on the user's services (kodyfin.providers): TMDb's answers in their
shape, made up."""

import json
import urllib.parse

from kodyfin import providers, tmdb


def answer(**regions):
    """TMDb's watch providers answer: {region: {kind: [(id, name, priority)]}}."""
    return {"id": 900101, "results": {
        region: dict({"link": "https://www.themoviedb.org/movie/900101/watch?locale=" + region},
                     **{kind: [{"provider_id": pid, "provider_name": name, "display_priority": priority,
                                "logo_path": "/logo-{}.png".format(pid)} for pid, name, priority in entries]
                        for kind, entries in kinds.items()})
        for region, kinds in regions.items()}}


SPAIN = answer(
    ES={"rent": [(10, "Amazon Video", 34), (2, "Apple TV Store", 6)],
        "flatrate": [(1796, "Netflix Standard with Ads", 52), (8, "Netflix", 0), (1825, "HBO Max Amazon Channel", 87),
                     (2241, "Movistar Plus+", 5), (990001, "Invented Stream", 1)],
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
    opens = "OK la abre en {name}"
    source = "Fuente: JustWatch"


def test_spain_alone_the_catalogues_services_first_one_per_name():
    found = providers.offers(SPAIN)
    # Netflix and its plan with ads are one; the Amazon channel and JustWatch's own are no service; Prime
    # Video's rental comes before Apple TV's (Mis servicios' order), and a provider of no service last
    assert [(offer.kind, offer.provider, offer.name) for offer in found] == [
        ("flatrate", 8, "Netflix"), ("flatrate", 2241, "Movistar Plus+"), ("flatrate", 990001, "Invented Stream"),
        ("rent", 10, "Prime Video"), ("rent", 2, "Apple TV"), ("buy", 2, "Apple TV")]
    assert found[0].logo == "/logo-8.png"
    assert providers.offers(SPAIN, region="FR") == [] and providers.offers(None) == []


def test_only_the_users_services_count_and_rentals_only_when_asked():
    found = providers.offers(SPAIN)
    netflix_only = providers.mine(found, {"netflix"})
    assert [offer.name for offer in netflix_only] == ["Netflix"]
    # Prime Video's rental counts only with Mostrar alquiler y compra
    assert providers.mine(found, {"prime"}) == []
    assert [(o.kind, o.name) for o in providers.mine(found, {"prime"}, rent_buy=True)] == [("rent", "Prime Video")]
    # A provider of no service never counts
    assert all(offer.provider != 990001 for offer in providers.mine(found, {s.key for s in providers.SERVICES}, True))
    assert providers.mine(found, set()) == []


def test_a_stores_providers_go_in_a_discover_only_with_rentals_and_purchases():
    # TMDb's discover matches a provider and a kind each on its own: a store's id with "subscription" finds
    # films for rent there and on another service's plan
    prime, netflix = providers.service("prime"), providers.service("netflix")
    assert providers.discover_ids(prime) == (119, 2100, 9)
    assert providers.discover_ids(prime, rent_buy=True) == (119, 2100, 9, 10)
    assert providers.discover_ids(netflix) == netflix.providers
    assert providers.discover_ids(providers.service("rakuten")) == ()  # it rents and sells: asked with them on
    assert providers.discover_ids(providers.service("appletv")) == (350,)


def test_the_users_services_follow_the_tv_unless_switched():
    tv = {"com.netflix.ninja": "Netflix", "com.made.up.hbo": "HBO Max", "com.made.up.other": "Otra"}
    # By default, the services whose app is on the TV, by package or by name
    assert providers.chosen({}, tv) == {"netflix", "max"}
    # A switch wins either way
    choices = providers.parse_choices("netflix:0,disney:1,nonsense:1,max:x")
    assert choices == {"netflix": False, "disney": True}
    assert providers.chosen(choices, tv) == {"disney", "max"}
    assert providers.parse_choices(providers.format_choices(choices)) == choices
    # Not known what the TV has (the computer): only what was switched on
    assert providers.chosen({}, None) == frozenset() and providers.chosen({"prime": True}, None) == {"prime"}
    # A label is matched whole, or with a short tail, never by a fragment
    entry = providers.service("max")
    assert providers.package_on_tv(entry, {"com.made.up": "HBO Max TV"}) == "com.made.up"
    assert providers.package_on_tv(entry, {"com.made.up": "HBO"}) is None


def test_what_the_lines_say():
    texts = Spanish()
    found = providers.mine(providers.offers(SPAIN), {"netflix", "movistar"})
    assert providers.where(found, texts) == "En Netflix"
    assert providers.also(found, texts) == "También en Movistar Plus+"
    assert providers.both(found, texts) == "En Netflix · en Movistar Plus+"
    rented = providers.mine(providers.offers(answer(ES={"rent": [(10, "Amazon Video", 1)],
                                                        "buy": [(2, "Apple TV Store", 6)]})), {"prime", "appletv"}, True)
    assert providers.where(rented, texts) == "En alquiler en Prime Video"
    assert providers.both(rented, texts) == "En alquiler en Prime Video · a la venta en Apple TV"
    # The same service twice says nothing more
    once = providers.offers(answer(ES={"flatrate": [(119, "Amazon Prime Video", 1)], "rent": [(10, "Amazon Video", 2)]}))
    assert providers.also(providers.mine(once, {"prime"}, True), texts) == ""
    # None of theirs: nothing is said (such a title is not shown)
    assert providers.where([], texts) == "" and providers.both([], texts) == "" and providers.hint([], None, texts) == ""


def test_the_heros_hint_says_what_ok_does_and_credits_justwatch():
    texts = Spanish()
    found = providers.mine(providers.offers(answer(ES={"flatrate": [(8, "Netflix", 0)], "rent": [(10, "Amazon Video", 34)]})),
                           {"netflix", "prime"}, True)
    assert providers.hint(found, None, texts) == ("También en alquiler en Prime Video · OK la abre en Netflix · "
                                                  "Fuente: JustWatch")
    # Netflix not on the TV: Prime Video opens it
    tv = {"com.amazon.amazonvideo.livingroom": "Prime Video"}
    assert providers.hint(found, tv, texts) == ("También en alquiler en Prime Video · OK la abre en Prime Video · "
                                                "Fuente: JustWatch")


def test_the_apps_and_what_opens_a_title_in_each():
    def app(key):
        return providers.app_for(providers.Offer("flatrate", providers.service(key).providers[0], "", ""))
    assert providers.launch(app("netflix"), "El último verano, 2") == (
        "StartAndroidActivity(com.netflix.ninja,android.intent.action.VIEW,,"
        "nflx://www.netflix.com/search?q=El%20%C3%BAltimo%20verano%2C%202)")
    assert providers.launch(app("prime"), "Turno (de) noche").endswith(
        "https://app.primevideo.com/search?phrase=Turno%20%28de%29%20noche)")
    assert "https://www.disneyplus.com/search?q=Malva" in providers.launch(app("disney"), "Malva")
    # No comma, bracket or quote of the title reaches Kodi's parser of builtins
    command = providers.launch(app("netflix"), 'Uno, "dos" (tres)')
    inside = command[len("StartAndroidActivity("):-1]
    assert inside.count(",") == 3 and "(" not in inside and ")" not in inside and '"' not in inside
    # A service without a search opens at its home, by its package, or by the app of its name on the TV
    assert providers.launch(app("max"), "Malva") == "StartAndroidActivity(com.wbd.stream)"
    movistar = providers.Offer("flatrate", 2241, "Movistar Plus+", "")
    found = providers.app_for(movistar, {"es.made.up.movistar": "Movistar Plus+"})
    assert (found.package, found.link) == ("es.made.up.movistar", "")
    assert providers.app_for(movistar, {"com.made.up.other": "Otra"}) is None
    assert providers.app_for(providers.Offer("flatrate", 990001, "Invented", ""), None) is None


def test_which_app_opens_an_offer():
    found = providers.mine(providers.offers(SPAIN), {"netflix", "movistar"})
    offer, app = providers.opener(found, None)
    assert (offer.name, app.package) == ("Netflix", "com.netflix.ninja")
    offer, app = providers.opener(found, {"es.made.up.movistar": "Movistar Plus+"})
    assert (offer.name, app.package) == ("Movistar Plus+", "es.made.up.movistar")
    assert providers.opener(found, {"com.made.up.other": "Otra"}) == (None, None)
    assert providers.opener([], None) == (None, None)


def test_logos_one_per_service_from_tmdbs_catalogue():
    lists = {"results": [{"provider_id": 8, "provider_name": "Netflix", "logo_path": "/n.png"},
                         {"provider_id": 1796, "provider_name": "Netflix with Ads", "logo_path": "/n-ads.png"},
                         {"provider_id": 119, "provider_name": "Amazon Prime Video", "logo_path": "/pv.png"}]}
    logos = providers.catalog(lists, {"results": [{"provider_id": 119, "logo_path": "/later.png"}]})
    assert logos == {8: "/n.png", 1796: "/n-ads.png", 119: "/pv.png"}
    # Netflix's plan with ads wears Netflix's own logo; without the catalogue, the offer's own
    ads = providers.Offer("flatrate", 1796, "Netflix", "/own.png")
    assert providers.logo_path(ads, logos) == "/n.png" and providers.logo_path(ads, None) == "/own.png"
    assert providers.service_logo(providers.service("prime"), logos) == "/pv.png"
    assert providers.service_logo(providers.service("mubi"), logos) == ""
    assert providers.logo_url("/n.png") == "https://image.tmdb.org/t/p/w45/n.png" and providers.logo_url("") == ""


def test_a_mark_is_the_services_64_px_copy_once_made(tmp_path):
    folder = str(tmp_path / "marks")
    assert providers.mark_url("/n.png", folder) == "https://image.tmdb.org/t/p/w45/n.png"
    assert providers.mark_url("/n.png") == "https://image.tmdb.org/t/p/w45/n.png"
    (tmp_path / "marks").mkdir()
    (tmp_path / "marks" / "n.png").write_bytes(b"png")
    assert providers.mark_url("/n.png", folder) == str(tmp_path / "marks" / "n.png")
    assert providers.mark_url("/n.jpg", folder) == "https://image.tmdb.org/t/p/w45/n.jpg"
    assert providers.mark_url("", folder) == ""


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
    assert "end" not in providers.about(dict(series, status="Returning Series"), "Series")


def test_the_cache_keeps_what_others_wrote_and_the_newest(tmp_path):
    path = str(tmp_path / "watch.json")
    found = providers.offers(SPAIN)
    providers.merge(path, {"Movie:900101": providers.entry(found, now=1000)})
    providers.merge(path, {"Series:900102": providers.entry([], now=2000)}, apps={"at": 5, "installed": {"a": "A"}},
                    logos={8: "/n.png"})
    cache = providers.load(path)
    assert set(cache["titles"]) == {"Movie:900101", "Series:900102"}
    assert providers.known(cache, "Movie:900101", now=1000 + 60) == found
    assert providers.known(cache, "Movie:900101", now=1000 + providers.WEEK + 1) is None
    assert providers.known(cache, "Series:900102", now=2001) == []
    assert providers.installed_of(cache) == {"a": "A"}
    assert providers.logos_of(cache) == {8: "/n.png"}
    assert providers.logos_of(cache, now=cache["logos"]["at"] + providers.MONTH + 1, fresh=providers.MONTH) is None
    # An older entry, without logos, still reads
    assert providers.unpacked([["flatrate", 8, "Netflix"]]) == [providers.Offer("flatrate", 8, "Netflix", "")]
    for n in range(5):
        providers.merge(path, {"Movie:9002{:02d}".format(n): providers.entry([], now=3000 + n)}, keep=3)
    assert set(providers.load(path)["titles"]) == {"Movie:900202", "Movie:900203", "Movie:900204"}
    (tmp_path / "bad.json").write_text("[1, 2", encoding="utf-8")
    assert providers.load(str(tmp_path / "bad.json")) == {"titles": {}, "apps": {}, "logos": {}}
    assert providers.installed_of({"titles": {}, "apps": {}}) is None and providers.logos_of({}) is None


def test_the_client_asks_tmdb_as_its_document_says():
    calls = []

    def transport(target, headers):
        path, _, query = target.partition("?")
        calls.append((path, dict(urllib.parse.parse_qsl(query))))
        if path == "/3/discover/movie":
            return 200, json.dumps({"results": [{"id": 900301}, {"id": 900302}], "total_pages": 2}).encode("utf-8")
        return 200, json.dumps(SPAIN).encode("utf-8")
    client = tmdb.Client("aaaabbbbccccddddeeeeffff00001111", transport=transport)
    client.watch_providers("Series", 900103)
    client.details("Movie", 900101)
    client.providers("tv")
    assert client.discover_movies("900400", (8, 1796), ("flatrate", "free", "ads")) == (["900301", "900302"], 2)
    assert calls[0][0] == "/3/tv/900103/watch/providers" and "language" not in calls[0][1]
    assert calls[1][0] == "/3/movie/900101"
    assert calls[1][1]["append_to_response"] == "watch/providers" and calls[1][1]["language"] == "es-ES"
    assert calls[2][0] == "/3/watch/providers/tv" and calls[2][1]["watch_region"] == "ES"
    path, query = calls[3]
    assert path == "/3/discover/movie" and query["with_people"] == "900400" and query["watch_region"] == "ES"
    assert query["with_watch_providers"] == "8|1796" and query["with_watch_monetization_types"] == "flatrate|free|ads"
    assert "page" not in query and "language" not in query
