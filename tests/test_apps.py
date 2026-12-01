"""Inicio's Aplicaciones (kodyfin.apps): the row's order is the household's, never reshuffled; new
installs join at the end of their apps, before the Play Store, marked new until opened; the Play
Store never leaves; Android's settings are no tile."""

import json

from kodyfin import apps

NETFLIX, YOUTUBE, PRIME, DISNEY = ("com.netflix.ninja", "com.google.android.youtube.tv",
                                   "com.amazon.amazonvideo.livingroom", "com.disney.disneyplus")
ATRES, SENDFILES, RTVE = "com.atresmedia.atresplayertv", "com.yablio.sendfilestotv", "com.rtve.androidtv"
STORE = apps.PLAY_STORE


def listing(*packages, last_app=None, written=0, source="companion"):
    labels = {NETFLIX: "Netflix", YOUTUBE: "YouTube", PRIME: "Prime Video", DISNEY: "Disney+",
              ATRES: "atresplayer", SENDFILES: "Send Files to TV", RTVE: "RTVE Play", STORE: "Google Play Store",
              "com.android.tv.settings": "Ajustes", "org.xbmc.kodi": "Kodi", apps.COMPANION: "Kodyfin Home"}
    found = [apps.App(package, labels.get(package, package), "/banners/{}.png".format(package), apps.BANNER)
             for package in packages]
    return apps.Listing(found, source, last_app, written, {}, [])


def seeded(*packages):
    state, _ = apps.reconcile(apps.empty(), listing(*packages), 1000)
    return state


def order(state):
    return [tile.package for tile in apps.tiles(state)]


def test_the_first_row_puts_the_big_apps_first_the_rest_by_name_and_the_play_store_last():
    state = seeded(SENDFILES, STORE, ATRES, YOUTUBE, DISNEY, NETFLIX, PRIME)
    assert order(state) == [NETFLIX, YOUTUBE, PRIME, DISNEY, ATRES, SENDFILES, STORE]


def test_kodi_the_companion_and_android_settings_are_never_tiles():
    state = seeded(NETFLIX, "org.xbmc.kodi", apps.COMPANION, "com.android.tv.settings", STORE)
    assert order(state) == [NETFLIX, STORE]
    assert [app.package for app in apps.addable(state)] == []


def test_the_play_store_is_always_there_even_unlisted_with_its_own_tile():
    state = seeded(NETFLIX)
    tiles = apps.tiles(state)
    assert [tile.package for tile in tiles] == [NETFLIX, STORE]
    assert tiles[-1].kind == apps.STORE and tiles[-1].image == "" and tiles[-1].label == "Play Store"


def test_a_new_install_joins_before_the_play_store_marked_new_and_nothing_moves():
    state = apps.move(seeded(NETFLIX, YOUTUBE, PRIME, STORE), PRIME, 0)
    assert order(state) == [PRIME, NETFLIX, YOUTUBE, STORE]
    state, changed = apps.reconcile(state, listing(NETFLIX, YOUTUBE, PRIME, STORE, RTVE), 2000)
    assert changed and order(state) == [PRIME, NETFLIX, YOUTUBE, RTVE, STORE]
    assert [tile.package for tile in apps.tiles(state) if tile.new] == [RTVE]


def test_a_new_install_goes_last_when_the_play_store_was_moved_away_from_the_end():
    state = apps.move(seeded(NETFLIX, YOUTUBE, STORE), STORE, 0)
    state, _ = apps.reconcile(state, listing(NETFLIX, YOUTUBE, STORE, RTVE), 2000)
    assert order(state) == [STORE, NETFLIX, YOUTUBE, RTVE]


def test_with_the_switch_off_a_new_install_stays_out_and_does_not_come_later():
    state = seeded(NETFLIX, STORE)
    state, changed = apps.reconcile(state, listing(NETFLIX, STORE, RTVE), 2000, join=False)
    assert not changed and order(state) == [NETFLIX, STORE]
    assert [app.package for app in apps.addable(state)] == [RTVE]
    state, changed = apps.reconcile(state, listing(NETFLIX, STORE, RTVE), 3000, join=True)
    assert not changed and order(state) == [NETFLIX, STORE]


def test_an_uninstalled_app_leaves_and_comes_back_new_when_installed_again():
    state = seeded(NETFLIX, YOUTUBE, STORE)
    state, changed = apps.reconcile(state, listing(NETFLIX, STORE), 2000)
    assert changed and order(state) == [NETFLIX, STORE]
    state, _ = apps.reconcile(state, listing(NETFLIX, STORE, YOUTUBE), 3000)
    assert order(state) == [NETFLIX, YOUTUBE, STORE] and apps.tiles(state)[1].new


def test_opening_a_new_app_takes_its_mark_and_makes_it_the_last():
    state, _ = apps.reconcile(seeded(NETFLIX, STORE), listing(NETFLIX, STORE, RTVE), 2000)
    state = apps.opened(state, RTVE, 2500)
    tile = apps.tiles(state)[1]
    assert tile.package == RTVE and not tile.new and tile.last
    assert not apps.tiles(state)[0].last


def test_the_companion_names_the_last_app_only_when_it_looked_after_kodyfin_opened_one():
    state = apps.opened(seeded(NETFLIX, YOUTUBE, STORE), NETFLIX, 2000)
    stale, _ = apps.reconcile(state, listing(NETFLIX, YOUTUBE, STORE, last_app=YOUTUBE, written=1500 * 1000), 2100)
    assert stale["last"] == NETFLIX
    fresh, changed = apps.reconcile(state, listing(NETFLIX, YOUTUBE, STORE, last_app=YOUTUBE, written=2050 * 1000), 2100)
    assert changed and fresh["last"] == YOUTUBE


def test_an_app_opened_elsewhere_loses_its_new_mark_by_the_companions_last_app():
    state, _ = apps.reconcile(seeded(NETFLIX, STORE), listing(NETFLIX, STORE, RTVE), 2000)
    state, _ = apps.reconcile(state, listing(NETFLIX, STORE, RTVE, last_app=RTVE, written=2500 * 1000), 2600)
    assert not any(tile.new for tile in apps.tiles(state)) and state["last"] == RTVE


def test_removing_keeps_it_off_while_installed_and_the_play_store_never_leaves():
    state = apps.remove(seeded(NETFLIX, YOUTUBE, STORE), YOUTUBE)
    assert order(state) == [NETFLIX, STORE]
    assert apps.remove(state, STORE) == state
    state, changed = apps.reconcile(state, listing(NETFLIX, YOUTUBE, STORE), 2000)
    assert not changed and order(state) == [NETFLIX, STORE]
    assert [app.package for app in apps.addable(state)] == [YOUTUBE]
    state = apps.add(state, YOUTUBE)
    assert order(state) == [NETFLIX, YOUTUBE, STORE] and state["removed"] == []


def test_moving_clamps_and_keeps_the_others_in_order():
    state = seeded(NETFLIX, YOUTUBE, PRIME, STORE)
    assert order(apps.move(state, NETFLIX, 2)) == [YOUTUBE, PRIME, NETFLIX, STORE]
    assert order(apps.move(state, STORE, -4)) == [STORE, NETFLIX, YOUTUBE, PRIME]
    assert order(apps.move(state, NETFLIX, 99)) == [YOUTUBE, PRIME, STORE, NETFLIX]
    assert apps.move(state, RTVE, 0) == state


def test_the_play_store_opens_through_the_companion_when_there_is_one():
    alone = seeded(NETFLIX, STORE)
    assert alone["companion"] is True  # the listing came from the companion
    assert apps.tiles(alone)[-1].launch == ("com.kodyfin.home,,,kodyfin-home://launch?target=playstore,,,,,"
                                            "com.kodyfin.home.LaunchActivity")
    assert apps.tiles(alone)[0].launch == NETFLIX
    kodi, _ = apps.reconcile(apps.empty(), listing(NETFLIX, STORE, source="kodi"), 1000)
    assert kodi["companion"] is False and apps.tiles(kodi)[-1].launch == STORE
    installed, _ = apps.reconcile(apps.empty(), listing(NETFLIX, apps.COMPANION, source="kodi"), 1000)
    assert installed["companion"] is True


def test_android_settings_open_through_the_companion_or_android_itself():
    assert apps.settings_launch(True) == ("com.kodyfin.home,,,kodyfin-home://launch?target=settings,,,,,"
                                          "com.kodyfin.home.LaunchActivity")
    assert "page=wifi" in apps.settings_launch(True, "wifi")
    assert "page" not in apps.settings_launch(True, "nowhere")
    assert apps.settings_launch(False) == "com.android.tv.settings,android.settings.SETTINGS"
    assert apps.settings_launch(False, "wifi") == "com.android.tv.settings,android.settings.WIFI_SETTINGS"
    assert apps.settings_launch(False, "sound") == "com.android.tv.settings,android.settings.SOUND_SETTINGS"
    # Kodi splits a builtin's parameters on commas: a target never holds one
    assert "," not in apps.companion_target("sleep", minutes=30).split(",,,")[1].split(",,,,,")[0]


def test_the_companions_file_is_read_and_anything_odd_left_out(tmp_path):
    (tmp_path / "banners").mkdir()
    for package in (NETFLIX, RTVE):
        (tmp_path / "banners" / "{}.png".format(package)).write_bytes(b"png")
    (tmp_path / "apps.json").write_text(json.dumps({
        "version": 1, "written": 1764500000000, "listings": True, "last_app": NETFLIX,
        "apps": [{"package": NETFLIX, "label": "Netflix", "image": "banners/com.netflix.ninja.png", "kind": "banner"},
                 {"package": RTVE, "label": "RTVE Play", "image": "banners/com.rtve.androidtv.png", "kind": "icon"},
                 {"package": "bad package", "label": "x"}, {"package": PRIME, "label": "Prime", "image": None,
                                                           "kind": None},
                 {"package": DISNEY, "image": "../../etc/passwd", "kind": "banner"}],
        "continue": [{"source": "netflix", "package": NETFLIX, "row": 3, "title": "Una serie", "last": 1}],
        "youtube": None, "system": {"settings": "com.android.tv.settings/.MainSettings", "playstore": 7}}),
        encoding="utf-8")
    found = apps.read_companion(str(tmp_path))
    assert [app.package for app in found.apps] == [NETFLIX, RTVE, PRIME, DISNEY]
    assert found.apps[0].image == str(tmp_path / "banners" / "com.netflix.ninja.png")
    assert found.apps[0].kind == apps.BANNER and found.apps[1].kind == apps.ICON
    assert found.apps[2].image == "" and found.apps[2].kind == apps.TEXT
    assert found.apps[3].image == "" and found.apps[3].label == DISNEY and found.apps[3].kind == apps.TEXT
    assert found.last_app == NETFLIX and found.written == 1764500000000 and found.source == "companion"
    assert found.system == {"settings": "com.android.tv.settings/.MainSettings"}
    assert found.cards == [apps.Card("netflix", NETFLIX, 3, "continue", "Una serie", "", "", None, "", 1)]


def test_a_banner_listed_but_not_there_makes_a_tile_of_the_name_alone(tmp_path):
    (tmp_path / "apps.json").write_text(json.dumps({"version": 1, "apps": [
        {"package": NETFLIX, "label": "Netflix", "image": "banners/com.netflix.ninja.png", "kind": "banner"}]}),
        encoding="utf-8")
    found = apps.read_companion(str(tmp_path))
    assert found.apps[0].image == "" and found.apps[0].kind == apps.TEXT
    state, _ = apps.reconcile(apps.empty(), found, 1000)
    netflix = apps.tiles(state)[0]
    assert netflix.package == NETFLIX and netflix.kind == apps.TEXT and netflix.label == "Netflix"


def test_each_tile_and_each_app_to_add_says_how_it_draws():
    assert apps.look(apps.BANNER, "/b/x.png") == apps.BANNER and apps.look(apps.ICON, "x.png") == apps.ICON
    assert apps.look(apps.BANNER, "") == apps.TEXT and apps.look(apps.ICON, "") == apps.TEXT
    assert apps.look(apps.STORE, "") == apps.STORE and apps.look("odd", "x.png") == apps.ICON
    state = seeded(NETFLIX, STORE)
    state, _ = apps.reconcile(state, apps.Listing(
        [apps.App(NETFLIX, "Netflix", "/b/n.png", apps.BANNER), apps.App(ATRES, "atresplayer", "", apps.ICON),
         apps.App(STORE, "Google Play Store", "/b/s.png", apps.BANNER)], "companion", None, 0, {}, []), 2000,
        join=False)
    assert [(app.package, app.kind) for app in apps.addable(state)] == [(ATRES, apps.TEXT)]
    assert [(tile.package, tile.kind) for tile in apps.tiles(state)] == [(NETFLIX, apps.BANNER), (STORE, apps.BANNER)]


def test_a_missing_unreadable_or_unknown_companion_file_is_none(tmp_path):
    assert apps.read_companion(str(tmp_path)) is None
    (tmp_path / "apps.json").write_text("{half", encoding="utf-8")
    assert apps.read_companion(str(tmp_path)) is None
    (tmp_path / "apps.json").write_text(json.dumps({"version": 3, "apps": []}), encoding="utf-8")
    assert apps.read_companion(str(tmp_path)) is None
    (tmp_path / "apps.json").write_text(json.dumps({"version": True, "apps": []}), encoding="utf-8")
    assert apps.read_companion(str(tmp_path)) is None


NOW = 1764600000.0  # epoch s; the companion writes epoch ms


def status_file(folder, **fields):
    """status.json as the companion 0.7.0 writes it (its Handoff.status), with fields changed."""
    data = {"version": 1, "app": "0.7.0", "code": 8, "background": True, "since": int(NOW * 1000) - 600000,
            "alive": int(NOW * 1000) - 60000, "synced": int(NOW * 1000) - 120000}
    data.update(fields)
    (folder / apps.COMPANION_STATUS).write_text(json.dumps(data, indent=2), encoding="utf-8")


def test_the_companions_status_says_its_version_and_that_it_syncs_by_itself(tmp_path):
    status_file(tmp_path)
    status = apps.read_status(str(tmp_path))
    assert status == apps.Status("0.7.0", 8, True, int(NOW * 1000) - 600000, int(NOW * 1000) - 60000,
                                 int(NOW * 1000) - 120000)
    assert apps.syncs_itself(status, NOW)


def test_an_older_companion_writes_no_status_and_is_asked_as_before(tmp_path):
    # 0.6.1 and before: apps.json alone
    (tmp_path / "apps.json").write_text(json.dumps({"version": 2, "apps": []}), encoding="utf-8")
    assert apps.read_status(str(tmp_path)) is None
    assert not apps.syncs_itself(None, NOW)


def test_a_companion_whose_own_sync_is_off_or_silent_is_asked_as_before(tmp_path):
    # Its accessibility service stopped (turned off in Android's settings): it said so
    status_file(tmp_path, background=False)
    assert not apps.syncs_itself(apps.read_status(str(tmp_path)), NOW)
    # Force-stopped, which also turns the service off, with no word: its last sign of life ages
    status_file(tmp_path, alive=int((NOW - apps.ALIVE_FOR - 60) * 1000))
    assert not apps.syncs_itself(apps.read_status(str(tmp_path)), NOW)
    # Two hourly signs missed are no reason yet
    status_file(tmp_path, alive=int((NOW - 2.5 * 3600) * 1000))
    assert apps.syncs_itself(apps.read_status(str(tmp_path)), NOW)
    # The clock set back since it wrote: a sign from the future still counts
    status_file(tmp_path, alive=int((NOW + 600) * 1000))
    assert apps.syncs_itself(apps.read_status(str(tmp_path)), NOW)
    status_file(tmp_path, alive=0)
    assert not apps.syncs_itself(apps.read_status(str(tmp_path)), NOW)


def test_a_status_that_cannot_be_read_or_of_an_unknown_version_counts_as_missing(tmp_path):
    (tmp_path / apps.COMPANION_STATUS).write_text("{half", encoding="utf-8")
    assert apps.read_status(str(tmp_path)) is None
    for version in (2, True, "1", None):
        status_file(tmp_path, version=version)
        assert apps.read_status(str(tmp_path)) is None, version
    # Odd values: only a real true syncs, and numbers that are not numbers are none
    status_file(tmp_path, background="yes", code="8", alive="soon", app=None)
    status = apps.read_status(str(tmp_path))
    assert status == apps.Status("", 0, False, int(NOW * 1000) - 600000, 0, int(NOW * 1000) - 120000)
    assert not apps.syncs_itself(status, NOW)
    assert apps.parse_status([]) is None


MOVISTAR = "es.plus.movistar.tv"


def test_version_two_reads_as_one_does_and_gives_each_service_its_cards(tmp_path):
    (tmp_path / "apps.json").write_text(json.dumps({"version": 2, "apps": [
        {"package": NETFLIX, "label": "Netflix", "image": "", "kind": "banner"}], "continue": [
        {"source": "netflix", "package": NETFLIX, "row": 2, "kind": "continue", "title": "Una serie",
         "episode": "T2 · E5", "label": "quedan 17 min", "progress": 0.4, "image": "cards/1.png", "last": 5},
        {"source": MOVISTAR, "package": MOVISTAR, "row": 0, "kind": "next", "title": "Otra",
         "progress": 40, "image": "https://example.org/a.jpg", "last": 9},
        {"source": "jellyfin", "package": "org.jellyfin.androidtv", "title": "De Jellyfin", "last": 7},
        {"source": "kodyfin", "package": apps.COMPANION, "title": "Propia", "last": 8},
        {"source": "netflix", "package": NETFLIX, "kind": "odd", "title": "", "last": 3},
        {"source": "netflix", "package": NETFLIX, "kind": "odd", "title": "Sin fila", "image": "../x.png",
         "last": True}]}), encoding="utf-8")
    found = apps.read_companion(str(tmp_path))
    assert [app.package for app in found.apps] == [NETFLIX]
    serie, other, plain = found.cards
    assert serie == apps.Card("netflix", NETFLIX, 2, "continue", "Una serie", "T2 · E5", "quedan 17 min", 0.4,
                              str(tmp_path / "cards" / "1.png"), 5)
    assert (other.kind, other.progress, other.image) == ("next", 0.4, "https://example.org/a.jpg")
    assert (plain.kind, plain.row, plain.image, plain.last) == ("continue", None, "", 0)
    assert apps.card_launch(serie) == ("com.kodyfin.home,,,kodyfin-home://launch?target=watchnext&package="
                                       "com.netflix.ninja&row=2,,,,,com.kodyfin.home.LaunchActivity")
    assert "row=" not in apps.card_launch(plain)


def test_the_household_sees_its_services_cards_less_what_jellyfin_shows_latest_first():
    cards = [apps.Card("netflix", NETFLIX, 0, "continue", "Hielo fino (2024)", "", "", None, "", 4),
             apps.Card("netflix", NETFLIX, 1, "continue", "La Casa de Papel", "", "", None, "", 9),
             apps.Card(MOVISTAR, MOVISTAR, 0, "next", "Rapa", "", "", None, "", 6),
             apps.Card("max", "com.wbd.stream", 0, "continue", "The Last of Us", "", "", None, "", 8)]
    kept = apps.service_cards(cards, {"netflix", MOVISTAR}, shown_titles=["Hielo Fino"])
    assert [card.title for card in kept] == ["La Casa de Papel", "Rapa"]
    assert apps.title_key("¡Él, el Último Verano! (2023)") == apps.title_key("el el ultimo verano")


# ----- Seguir viendo with the other services (spec: Seguir viendo, Other services) -----------------

WHOLPHIN = "com.github.damontecres.wholphin"


def card(title, last, source="netflix", package=NETFLIX, kind="continue", episode="", label="", progress=None):
    return apps.Card(source, package, 1, kind, title, episode, label, progress, "", last)


def test_the_companions_cards_as_it_writes_them_on_the_tv(tmp_path):
    # Its Timeline.fromWatchNext: a whole percentage, the app's picture as Watch Next gives it (an https
    # address, or Android's own content:// that only its resolver opens), Jellyfin's apps' titles left out
    (tmp_path / "apps.json").write_text(json.dumps({"version": 2, "apps": [
        {"package": NETFLIX, "label": "Netflix"}, {"package": ATRES, "label": "atresplayer"}], "continue": [
        {"source": "netflix", "package": NETFLIX, "row": 41, "kind": "continue", "title": "Sombras de Triana",
         "episode": "T1 E3 · La saeta", "label": "Quedan 38 min", "progress": 24,
         "image": "https://occ.example/art.jpg", "last": 1764600000000},
        {"source": ATRES, "package": ATRES, "row": 7, "kind": "next", "title": "Código Atlas",
         "episode": "T2 E8", "label": "Siguiente", "progress": 1, "image": "content://com.a3/art/7", "last": 9},
        {"source": NETFLIX, "package": NETFLIX, "kind": "continue", "title": "Local", "progress": 0.5,
         "image": "file:///storage/emulated/0/x.png", "last": 8},
        {"source": WHOLPHIN, "package": WHOLPHIN, "kind": "continue", "title": "De Jellyfin", "last": 7},
        {"source": "dev.jdtech.jellyfin", "package": "dev.jdtech.jellyfin", "title": "Findroid", "last": 6},
        {"source": "netflix", "package": NETFLIX, "kind": "watchlist", "title": "Doce lunas", "last": 5}]}),
        encoding="utf-8")
    cards, labels = apps.read_cards(str(tmp_path))
    assert [found.title for found in cards] == ["Sombras de Triana", "Código Atlas", "Local", "Doce lunas"]
    triana, atlas, local, _ = cards
    assert (triana.progress, triana.image, triana.row) == (0.24, "https://occ.example/art.jpg", 41)
    assert (atlas.progress, atlas.image) == (0.01, "")  # 1 %, not all of it; no picture Kodi can open
    assert (local.progress, local.image) == (0.5, "/storage/emulated/0/x.png")
    assert labels == {NETFLIX: "Netflix", ATRES: "atresplayer"}
    assert apps.read_cards(str(tmp_path / "none")) == ([], {})


def test_each_card_goes_to_its_service_of_mis_servicios():
    assert apps.card_service(card("A", 1)).key == "netflix"
    # The companion's own keys for Prime Video and Disney+, and an app known by its package
    assert apps.card_service(card("A", 1, "primevideo", "com.amazon.other")).key == "prime"
    assert apps.card_service(card("A", 1, "disneyplus", "com.disney.other")).key == "disney"
    assert apps.card_service(card("A", 1, "x", "com.wbd.stream")).key == "max"
    # An app the companion names by its package: by its name on the TV, as Mis servicios finds it
    assert apps.card_service(card("A", 1, ATRES, ATRES), {ATRES: "atresplayer"}).key == "atresplayer"
    assert apps.card_service(card("A", 1, ATRES, ATRES)) is None
    assert apps.card_service(card("A", 1, "youtube", YOUTUBE), {YOUTUBE: "YouTube"}) is None


def test_seguir_viendo_takes_continue_and_next_of_mis_servicios_one_card_a_title():
    cards = [card("Sombras de Triana", 50), card("Doce lunas", 90, kind="watchlist"),
             card("Marea viva", 40, "primevideo", PRIME, kind="next"),
             card("Los años dorados", 80, "disneyplus", DISNEY),
             card("Código Atlas", 30, ATRES, ATRES),
             card("sombras de triana", 20, "primevideo", PRIME),
             card("Pan de masa madre", 70, "youtube", YOUTUBE)]
    kept = apps.service_cards(cards, {"netflix", "prime", "atresplayer"}, labels={ATRES: "atresplayer"})
    assert [(found.title, found.source) for found in kept] == [("Sombras de Triana", "netflix"),
                                                               ("Marea viva", "primevideo"),
                                                               ("Código Atlas", ATRES)]
    assert apps.service_cards(cards, frozenset()) == []


def test_jellyfin_wins_a_title_in_both_and_a_hidden_card_comes_back_with_new_activity():
    cards = [card("Sombras de Triana", 50), card("El Último Verano (2024)", 40)]
    kept = apps.service_cards(cards, {"netflix"}, shown_titles=["El último verano"])
    assert [found.title for found in kept] == ["Sombras de Triana"]
    key, marker = apps.hide_key(cards[0])
    assert apps.service_cards(cards, {"netflix"}, hidden={key: marker}) == [cards[1]]
    # Watched more in Netflix: its app dates it anew, and the card is back
    again = cards[0]._replace(last=60, progress=0.5)
    assert apps.hide_key(again)[0] == key
    assert apps.service_cards([again], {"netflix"}, hidden={key: marker}) == [again]


def test_the_companions_words_are_read_in_spanish_and_in_english():
    assert apps.episode_parts("T1 E3 · La saeta") == (1, 3, "La saeta")
    assert apps.episode_parts("S1 E3 · The arrow") == (1, 3, "The arrow")
    assert apps.episode_parts("T2 · E5") == (2, 5, "")
    assert apps.episode_parts("E5") == (None, 5, "")
    assert apps.episode_parts("") is None and apps.episode_parts("Especial de Navidad") is None
    assert apps.minutes_left("Quedan 38 min") == 38 and apps.minutes_left("38 min left") == 38
    assert apps.minutes_left("Quedan 1 h 5 min") == 65 and apps.minutes_left("1 h 0 min left") == 60
    assert apps.minutes_left("Siguiente") is None and apps.minutes_left("") is None


def test_kodis_own_listing_gives_each_app_its_icon():
    found = apps.from_kodi([
        {"file": "androidapp://sources/apps/com.netflix.ninja", "label": "Netflix", "filetype": "file"},
        {"file": "androidapp://sources/apps/com.android.vending/", "label": "Google Play Store"},
        {"file": "/storage/emulated/0/x.apk", "label": "Not an app"}, "junk"])
    assert [(app.package, app.image, app.kind) for app in found.apps] == [
        (NETFLIX, "androidapp://sources/apps/com.netflix.ninja.png", apps.ICON),
        (STORE, "androidapp://sources/apps/com.android.vending.png", apps.ICON)]
    state, _ = apps.reconcile(apps.empty(), found, 1000)
    store = apps.tiles(state)[-1]
    assert store.package == STORE and store.image.endswith("com.android.vending.png") and store.kind == apps.ICON


def test_the_state_survives_a_round_trip_and_a_broken_file_starts_empty(tmp_path):
    path = str(tmp_path / "profile" / apps.FILENAME)
    state, _ = apps.reconcile(apps.empty(), listing(NETFLIX, YOUTUBE, STORE), 1000)
    state = apps.opened(apps.remove(state, YOUTUBE), NETFLIX, 1200)
    apps.save(path, state)
    assert apps.load(path) == state
    (tmp_path / "profile" / apps.FILENAME).write_text('{"version": 1, "order": ["ok.app", "no good"], "apps": 3}',
                                                      encoding="utf-8")
    loaded = apps.load(path)
    assert loaded["order"] == ["ok.app"] and loaded["apps"] == {}
    assert apps.load(str(tmp_path / "missing.json")) == apps.empty()


def test_reconcile_says_nothing_changed_when_the_row_would_list_the_same():
    state = seeded(NETFLIX, YOUTUBE, STORE)
    _, changed = apps.reconcile(state, listing(YOUTUBE, NETFLIX, STORE), 2000)
    assert not changed


# ----- what is in progress on a service is that service's (the user's choice, 1 December 2026) -------------

def test_a_title_in_kodyfins_own_row_is_kodyfins_and_any_other_stays_the_services():
    # Kodyfin's row has Sombras de Triana in progress: one card a title, Kodyfin's. Cierzo, which the server
    # has too but Kodyfin's row does not, stays Netflix's card: nothing here looks for it on the server
    cards = [card("Sombras de Triana", 9, episode="T1 E3"), card("Cierzo", 8, episode="T9 E9")]
    kept = apps.service_cards(cards, {"netflix"}, shown_titles=["Sombras de Triana"])
    assert [found.title for found in kept] == ["Cierzo"]
    assert not hasattr(apps, "server_has")


def test_the_companions_small_banner_when_it_wrote_one(tmp_path):
    banners = tmp_path / "banners"
    banners.mkdir()
    big = banners / "com.netflix.ninja.png"
    big.write_bytes(b"png")
    # An older companion: no small copy, the banner itself
    assert apps.small_banner(str(big)) == str(big)
    small = banners / "com.netflix.ninja-small.png"
    small.write_bytes(b"png")
    assert apps.small_banner(str(big)) == str(small)
    # Already small, not the companion's PNG, nothing, Kodi's own listing: as they are
    assert apps.small_banner(str(small)) == str(small)
    assert apps.small_banner("") == ""
    assert apps.small_banner("androidapp://sources/apps/com.netflix.ninja.png") == "androidapp://sources/apps/com.netflix.ninja.png"
    assert apps.small_banner(str(banners / "a.jpg"), exists=lambda path: True) == str(banners / "a.jpg")

