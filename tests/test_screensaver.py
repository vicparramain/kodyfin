"""The screensaver's titles, lines and show (kodyfin.screensaver, mockups 40 and 41)."""

import datetime

import pytest

from conftest import fake_image_url
from kodyfin import present, screensaver

MINUTE = 60 * present.TICKS_PER_SECOND
NOW = datetime.datetime(2026, 11, 29, 21, 43, 0)


@pytest.fixture
def texts():
    """The es_es strings of screensaver.kodyfin."""
    localised = screensaver.Texts()
    localised.on_list = "En tu lista"
    localised.continue_watching = "Seguir viendo"
    localised.episode = "T{season} E{episode}"
    localised.left = "quedan {time}"
    localised.rank = "N.º {rank} de la semana"
    localised.new_this_week = "Nueva esta semana"
    localised.new_episodes = "Nuevos episodios esta semana"
    localised.new_movies = "Novedades en pelis"
    localised.new_shows = "Novedades en series"
    localised.weekdays = "lunes martes miércoles jueves viernes sábado domingo"
    localised.months = "enero febrero marzo abril mayo junio julio agosto septiembre octubre noviembre diciembre"
    localised.date = "{weekday}, {day} de {month}"
    return localised


def stamp(days_ago):
    return (NOW - datetime.timedelta(days=days_ago)).strftime("%Y-%m-%dT%H:%M:%S.0000000Z")


def movie(item_id, name="Hielo Fino", tmdb=None, backdrop=True, **extra):
    item = {"Id": item_id, "Type": "Movie", "Name": name, "ProductionYear": 2024, "RunTimeTicks": 118 * MINUTE,
            "Overview": "Una guía de montaña y un periodista, atrapados por la peor nevada en cuarenta años.",
            "ProviderIds": {"Tmdb": tmdb or item_id}, "ImageTags": {"Primary": "p", "Logo": "logo-" + item_id},
            "BackdropImageTags": ["bd-" + item_id] if backdrop else [], "UserData": {},
            "MediaStreams": [{"Type": "Video", "Width": 3840, "Height": 2160}]}
    item.update(extra)
    return item


def episode(item_id="ep", series="orilla", position=35, **extra):
    item = {"Id": item_id, "Type": "Episode", "Name": "El faro", "SeriesName": "Orilla Norte", "SeriesId": series,
            "ParentIndexNumber": 2, "IndexNumber": 5, "RunTimeTicks": 52 * MINUTE,
            "Overview": "Inés descubre que el faro lleva meses encendiéndose solo.",
            "UserData": {"PlaybackPositionTicks": position * MINUTE},
            "ImageTags": {"Primary": "still"}, "ParentBackdropItemId": series, "ParentBackdropImageTags": ["bd-" + series],
            "ParentLogoItemId": series, "ParentLogoImageTag": "logo-" + series}
    item.update(extra)
    return item


def series(item_id, name="Orilla Norte", **extra):
    item = {"Id": item_id, "Type": "Series", "Name": name, "ProviderIds": {"Tmdb": "s" + item_id},
            "BackdropImageTags": ["bd-" + item_id], "ImageTags": {"Logo": "logo-" + item_id}, "UserData": {}}
    item.update(extra)
    return item


def lines(rows, texts, **extra):
    return [(s.title, s.line) for s in screensaver.slides(rows, texts, fake_image_url, NOW, **extra)]


# ----- the line that says why a title shows -------------------------------------------------

def test_lines_of_the_mockups(texts):
    assert screensaver.reason("mylist", movie("m"), texts, NOW) == "EN TU LISTA"
    assert screensaver.reason("continue", episode(), texts, NOW) == "SEGUIR VIENDO · T2 E5 · QUEDAN 17 MIN"
    assert screensaver.reason("top10", movie("m"), texts, NOW, rank=2) == "N.º 2 DE LA SEMANA"
    assert screensaver.reason("latest_movies", movie("m", DateCreated=stamp(3)), texts, NOW) == "NUEVA ESTA SEMANA"


def test_continue_lines(texts):
    # The next episode, not begun: no time left to tell
    assert screensaver.reason("continue", episode(position=0, IndexNumber=6), texts, NOW) == "SEGUIR VIENDO · T2 E6"
    # What the server numbered, never 'TNONE'
    no_season = episode("extra-8", position=0, ParentIndexNumber=None, IndexNumber=6)
    assert screensaver.reason("continue", no_season, texts, NOW) == "SEGUIR VIENDO · E6"
    unnumbered = episode("extra-9", position=0, ParentIndexNumber=None, IndexNumber=None)
    assert screensaver.reason("continue", unnumbered, texts, NOW) == "SEGUIR VIENDO"
    started = movie("m", UserData={"PlaybackPositionTicks": 53 * MINUTE})
    assert screensaver.reason("continue", started, texts, NOW) == "SEGUIR VIENDO · QUEDAN 1 H 5 MIN"


def test_new_lines_tell_the_week_from_older_news(texts):
    assert screensaver.reason("latest_movies", movie("m", DateCreated=stamp(9)), texts, NOW) == "NOVEDADES EN PELIS"
    assert screensaver.reason("latest_movies", movie("m"), texts, NOW) == "NOVEDADES EN PELIS"  # no date
    fresh = series("s", DateCreated=stamp(2), DateLastMediaAdded=stamp(1))
    assert screensaver.reason("latest_shows", fresh, texts, NOW) == "NUEVA ESTA SEMANA"
    episodes = series("s", DateCreated=stamp(400), DateLastMediaAdded=stamp(1))
    assert screensaver.reason("latest_shows", episodes, texts, NOW) == "NUEVOS EPISODIOS ESTA SEMANA"
    older = series("s", DateCreated=stamp(400), DateLastMediaAdded=stamp(30))
    assert screensaver.reason("latest_shows", older, texts, NOW) == "NOVEDADES EN SERIES"


# ----- one title ----------------------------------------------------------------------------

def test_an_episode_shows_its_series_with_its_own_plot(texts):
    shown = screensaver.slide("continue", episode(), texts, fake_image_url, NOW)
    assert shown.title == "Orilla Norte"
    assert shown.logo == "img://orilla/Logo"
    assert shown.backdrop == "img://orilla/Backdrop/0"
    assert shown.plot == "Inés descubre que el faro lleva meses encendiéndose solo."
    assert shown.size == "84"


def test_backdrops_and_logos_are_sized_by_the_server(texts):
    asked = []

    def image_url(item_id, kind, tag, index=None, **size):
        asked.append((kind, tag, size))
        return kind

    screensaver.slide("mylist", movie("m"), texts, image_url, NOW)
    # Full screen backdrops; logos no larger than their 800x150 box (spec: Performance)
    assert ("Backdrop", "bd-m", {"fillWidth": 1920}) in asked
    assert ("Logo", "logo-m", {"maxWidth": 800, "maxHeight": 150}) in asked


def test_a_dark_logo_gives_way_to_the_name(texts):
    assert screensaver.slide("mylist", movie("m"), texts, fake_image_url, NOW, dark_logos={"logo-m"}).logo == ""


def test_the_plot_takes_one_line(texts):
    long_plot = "Una guía de montaña y un periodista quedan atrapados por la peor nevada en cuarenta años, " \
                "sin luz, sin radio y con un secreto que ninguno de los dos quiere contar."
    shown = screensaver.slide("mylist", movie("m", Overview=long_plot), texts, fake_image_url, NOW)
    assert shown.plot.endswith("…") and len(shown.plot) < len(long_plot)


def test_long_names_step_down(texts):
    # Archivo Expanded is wide: some 16 capitals fit the 1100 px line at 84 px
    assert screensaver.title_size("Hielo Fino") == "84"
    assert screensaver.title_size("Kilómetro 9 y medio") == "60"
    assert screensaver.title_size("Los inviernos de la costa") == "44"
    assert screensaver.title_size("La noche en que el faro se apagó") == "44x2"
    endless = movie("m", name="La noche en que el faro se apagó y nadie en el pueblo quiso contar por qué")
    shown = screensaver.slide("mylist", endless, texts, fake_image_url, NOW)
    assert shown.size == "44x2" and shown.title.startswith("LA NOCHE EN QUE") and shown.title.endswith("…")


def test_a_year_in_the_name_is_dropped(texts):
    assert screensaver.slide("mylist", movie("m", name="Hielo Fino (2024)"), texts, fake_image_url, NOW).title \
        == "Hielo Fino"


# ----- which titles, in which order -------------------------------------------------------

def test_one_title_from_each_source_in_turn(texts):
    rows = {"continue": [episode("e1", series="s1"), episode("e2", series="s2", SeriesName="Doce Lunas")],
            "mylist": [movie("m1", name="Kilómetro 9")],
            "top10": [movie("t1", name="Ámbar"), movie("t2", name="Vértigo")],
            "latest_movies": [movie("n1", name="Bruma", DateCreated=stamp(1))],
            "latest_shows": [series("n2", name="Faro")]}
    assert lines(rows, texts) == [
        ("Orilla Norte", "SEGUIR VIENDO · T2 E5 · QUEDAN 17 MIN"), ("Kilómetro 9", "EN TU LISTA"),
        ("Ámbar", "N.º 1 DE LA SEMANA"), ("Bruma", "NUEVA ESTA SEMANA"),
        ("Doce Lunas", "SEGUIR VIENDO · T2 E5 · QUEDAN 17 MIN"), ("Vértigo", "N.º 2 DE LA SEMANA"),
        ("Faro", "NOVEDADES EN SERIES")]


def test_a_title_in_several_rows_shows_once_with_its_first_line(texts):
    # The same film in Top 10 and in Novedades (another library's copy), a series being watched
    # and on the list
    rows = {"continue": [episode("e1", series="s1")],
            "mylist": [series("s1"), movie("m1", name="Ámbar", tmdb="77")],
            "top10": [movie("t1", name="Ámbar", tmdb="77")],
            "latest_movies": [movie("n1", name="Ámbar", tmdb="77", DateCreated=stamp(1))]}
    assert lines(rows, texts) == [("Orilla Norte", "SEGUIR VIENDO · T2 E5 · QUEDAN 17 MIN"),
                                  ("Ámbar", "EN TU LISTA")]


def test_titles_without_a_backdrop_stay_out(texts):
    rows = {"mylist": [movie("m1", name="Sin fondo", backdrop=False), movie("m2", name="Bruma")],
            # One copy without a backdrop does not keep out the copy that has one
            "top10": [movie("t1", name="Ámbar", tmdb="77", backdrop=False)],
            "latest_movies": [movie("n1", name="Ámbar", tmdb="77")]}
    assert lines(rows, texts) == [("Bruma", "EN TU LISTA"), ("Ámbar", "NOVEDADES EN PELIS")]


def test_top10_is_ranked_as_today(texts):
    cached = [movie("a", name="Ámbar"), movie("b", name="Bruma"), movie("c", name="Cierzo"),
              movie("d", name="Duna", UserData={"Played": True})]
    # The service's rows of today: c went up, b left, d is watched now
    assert [i["Id"] for i in screensaver.top10_order(cached, ["c", "d", "a", "x"])] == ["c", "a"]
    assert lines({"top10": cached}, texts, top10_ids=["c", "d", "a"]) == [
        ("Cierzo", "N.º 1 DE LA SEMANA"), ("Ámbar", "N.º 2 DE LA SEMANA")]
    # Without the service's rows, the row as Inicio last listed it
    assert [i["Id"] for i in screensaver.top10_order(cached)] == ["a", "b", "c", "d"]


def test_nothing_cached_nothing_to_show(texts):
    assert screensaver.slides({}, texts, fake_image_url, NOW) == []


def test_each_start_begins_elsewhere():
    assert screensaver.rotate([1, 2, 3, 4], 2) == [3, 4, 1, 2]
    assert screensaver.rotate([1, 2, 3], 7) == [2, 3, 1]
    assert screensaver.rotate([], 3) == []


def test_cached_rows_flat_or_in_rows():
    flat = {"items": [movie("a"), movie("b")]}
    assert [i["Id"] for i in screensaver.cached_items(flat)] == ["a", "b"]
    # Mi lista keeps its two rows: they take turns
    page = {"rows": {"movies": {"items": [movie("m1"), movie("m2"), movie("m3")]},
                     "shows": {"items": [series("s1")]}}}
    assert [i["Id"] for i in screensaver.cached_items(page)] == ["m1", "s1", "m2", "m3"]
    assert screensaver.cached_items(None) == [] and screensaver.cached_items({"items": "x"}) == []
    # Mi lista's titles from elsewhere (Mi lista para todo) are not the server's: they stay out
    page["rows"]["movies"]["items"].insert(1, {"elsewhere": {"key": "Movie:900401", "title": "Invented"}})
    assert [i["Id"] for i in screensaver.cached_items(page)] == ["m1", "s1", "m2", "m3"]


def test_trim_keeps_what_a_slide_needs(texts):
    item = episode(MediaStreams=[{"Type": "Video", "Width": 1920}], Genres=["Drama"],
                   ParentBackdropImageTags=["bd-orilla", "second"])
    kept = screensaver.trim(item)
    assert "MediaStreams" not in kept and "Genres" not in kept
    assert kept["ParentBackdropImageTags"] == ["bd-orilla"]
    assert kept["UserData"] == {"PlaybackPositionTicks": 35 * MINUTE}
    assert screensaver.slide("continue", kept, texts, fake_image_url, NOW) == \
        screensaver.slide("continue", item, texts, fake_image_url, NOW)
    film = movie("m", DateCreated=stamp(1))
    assert screensaver.slide("latest_movies", screensaver.trim(film), texts, fake_image_url, NOW) == \
        screensaver.slide("latest_movies", film, texts, fake_image_url, NOW)


def test_the_date_in_spanish(texts):
    assert screensaver.date_text(datetime.date(2026, 11, 29), texts) == "domingo, 29 de noviembre"
    assert screensaver.date_text(datetime.date(2026, 12, 1), texts) == "martes, 1 de diciembre"


# ----- the show -------------------------------------------------------------------------------

def test_slides_take_turns_on_the_layers_and_places():
    assert [screensaver.layer(n) for n in range(4)] == ["b", "a", "b", "a"]
    # Two text places, both bottom left (mockups 40 and 41), so a logo loads while the other shows
    assert [screensaver.place(n) for n in range(4)] == ["even", "odd", "even", "odd"]


def test_a_start_brings_up_its_layer_and_sends_the_last_text_away():
    # The first slide fades in over the ground, on B
    assert screensaver.start(0) == {"front": "b"}
    # A comes on beneath B at once, then B fades out to show it
    assert screensaver.start(1) == {"front": "a", "a.on": "1", "even.on": ""}
    assert screensaver.start(2) == {"front": "b", "odd.on": ""}
    assert screensaver.text(1) == {"odd.on": "1"}


def test_a_layer_is_made_ready_out_of_sight():
    # After slide 0 started, A (hidden under B) lets go and loads slide 1
    assert screensaver.clear(1) == {"a.on": "", "a.image": ""}
    # After slide 1 started, B (faded out) loads slide 2
    assert screensaver.clear(2) == {"b.image": ""}
    shown = screensaver.Slide("k", "mylist", "EN TU LISTA", "Hielo Fino", "84", "", "Una guía…", "img://bd")
    assert screensaver.load(2, shown) == {
        "b.image": "img://bd", "even.line": "EN TU LISTA", "even.title": "Hielo Fino", "even.size": "84",
        "even.logo": "", "even.logoh": "", "even.plot": "Una guía…"}
    # A logo counts as filling its box until its size is known
    assert screensaver.load(2, shown._replace(logo="img://logo"))["even.logoh"] == "150"
    # Nothing to show: the clock alone stays
    assert screensaver.load(1, None) == {"a.image": "", "odd.line": "", "odd.title": "", "odd.size": "",
                                         "odd.logo": "", "odd.logoh": "", "odd.plot": ""}


def test_one_turn_in_order():
    times = [when for when, _ in screensaver.steps(3, None)]
    assert times == sorted(times) and times[-1] < screensaver.PERIOD
    # The next layer is touched only once this slide's crossfade is over
    assert screensaver.CLEAR > screensaver.FADE and screensaver.LOAD > screensaver.CLEAR
    # The old text is gone before the new one comes, and both are done with the crossfade
    assert screensaver.TEXT_FADE <= screensaver.TEXT_IN
    assert screensaver.TEXT_IN + screensaver.TEXT_FADE == screensaver.FADE


def test_the_clock_stays_but_for_its_guard():
    # As the window opens: the first copy on its first spot, where mockup 40 has it
    assert screensaver.clock_opening() == {"clock0.on": "1", "clock0.spot": "0", "clock1.on": "",
                                           "clock1.spot": "1"}
    # Most slides leave it alone
    assert [n for n in range(1, 19) if screensaver.clock(n)] == [6, 12, 18]
    # Every sixth slide (two minutes) it takes the next spot under the crossfade: the new copy fades in whole
    # before the old one fades out, and the old one, out of sight, takes the spot after
    assert screensaver.clock(6) == [(0.0, {"clock1.on": "1"}), (screensaver.CLOCK_FADE, {"clock0.on": ""}),
                                    (screensaver.CLEAR, {"clock0.spot": "2"})]
    assert screensaver.clock(12) == [(0.0, {"clock0.on": "1"}), (screensaver.CLOCK_FADE, {"clock1.on": ""}),
                                    (screensaver.CLEAR, {"clock1.spot": "3"})]
    assert screensaver.CLOCK_FADE * 2 <= screensaver.FADE < screensaver.CLEAR
    # The spots go round: the ninth move brings back the first spot, and the copy out of sight
    # takes the second
    assert screensaver.clock(6 * 8)[-1][1] == {"clock1.spot": "0"}
    assert screensaver.clock(6 * screensaver.CLOCK_SPOTS)[-1][1] == {"clock0.spot": "1"}
    # ...within a slide's steps, in order
    times = [when for when, _ in screensaver.steps(6, None)]
    assert times == sorted(times) and len(times) == 7


def test_a_wide_logo_is_drawn_less_tall():
    # The 800x150 box: a logo of 900x203 (4.4:1) is drawn 800x180, so as tall as the box allows
    assert screensaver.logo_height(900, 203) == "150"
    assert screensaver.logo_height(900, 113) == "110"  # 8:1, drawn 800x100: the nearest step
    assert screensaver.logo_height(900, 73) == "70"  # 12:1, drawn 65 px high
    assert screensaver.logo_height(187, 300) == "150"  # a tall one fills the height
    assert screensaver.logo_height(0, 0) == "150"  # not known yet


def test_images_as_kodi_keeps_list_art():
    url = "https://example.org/Items/abc/Images/Logo?tag=t1&quality=90&maxWidth=900"
    assert screensaver.kodi_image(url) == ("image://https%3a%2f%2fexample.org%2fItems%2fabc%2fImages%2fLogo"
                                          "%3ftag%3dt1%26quality%3d90%26maxWidth%3d900/")
    assert screensaver.kodi_image("") == ""


# ----- giving way, and Mi lista without its page -------------------------------------------

def test_the_mode_set_aside_comes_back():
    assert screensaver.mode_to_restore({"mode": "screensaver.kodyfin"}, "") == "screensaver.kodyfin"
    # Someone chose another screensaver meanwhile, or nothing was set aside
    assert screensaver.mode_to_restore({"mode": "screensaver.kodyfin"}, "screensaver.xbmc.builtin.dim") is None
    assert screensaver.mode_to_restore(None, "") is None
    assert screensaver.mode_to_restore({"mode": ""}, "") is None


def test_a_listing_of_favourites_makes_mi_listas_rows():
    listing = [movie("m1", name="Ámbar"), series("s1", name="Faro"), movie("m2", name="Bruma"),
               episode("e1"), movie("m3", name="Cierzo")]
    # kodyfin added m3 last, m2 before it; m1 and s1 came from another app (0), in the server's order
    records = {"m1": 0, "s1": 0, "m2": 100.0, "m3": 200.0}
    page = screensaver.mylist_rows(listing, records)
    assert [i["Id"] for i in page["rows"]["movies"]["items"]] == ["m3", "m2", "m1"]
    assert [i["Id"] for i in page["rows"]["shows"]["items"]] == ["s1"]
    assert "MediaStreams" not in page["rows"]["movies"]["items"][0]  # trimmed
    # The rows take turns, as Mi lista's own page cache
    assert [i["Id"] for i in screensaver.cached_items(page)] == ["m3", "s1", "m2", "m1"]


def test_a_title_taken_out_of_mi_lista_leaves_the_screensaver():
    cached = [movie("m1"), movie("m2"), series("s1")]
    assert [i["Id"] for i in screensaver.still_listed(cached, {"m1": 0, "s1": 5.0})] == ["m1", "s1"]
    assert [i["Id"] for i in screensaver.still_listed(cached, {})] == ["m1", "m2", "s1"]
