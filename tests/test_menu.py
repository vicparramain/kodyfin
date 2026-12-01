import copy
import json

import pytest

from conftest import fake_image_url
from kodyfin import menu, pages, present, rows

TICKS = 10000000


@pytest.fixture
def texts(spanish):
    localised = menu.Texts()
    for name, value in vars(spanish).items():
        setattr(localised, name, value)
    localised.watch_trailer = "Ver tráiler"
    localised.choose_version = "Elegir versión"
    localised.mark_seen_episode = "Marcar como visto"
    localised.mark_unseen_episode = "Marcar como no visto"
    localised.go_to_series = "Ir a la serie"
    localised.remove_from_continue = "Quitar de Seguir viendo"
    localised.season_seen = "Marcar la temporada {number} como vista"
    localised.season_unseen = "Marcar la temporada {number} como no vista"
    localised.specials_seen = "Marcar los especiales como vistos"
    localised.specials_unseen = "Marcar los especiales como no vistos"
    localised.list_add = "Añadir a Mi lista"
    localised.list_remove = "Quitar de Mi lista"
    localised.recap = "Ponme al día"
    return localised


def lines(data, texts, **extra):
    return [(o.kind, o.label, o.icon, o.value) for o in menu.options(data, texts, **extra)]


def round_trip(item, texts, **extra):
    """What the menu reads back from the list item."""
    text = menu.describe(item, texts, **extra)
    data = menu.read(text)
    assert data == menu.facts(item, texts, **extra)
    return data


@pytest.fixture
def hielo_fino(fixture):
    """Mockup 15: a film in progress with a trailer and two versions, as a row lists it."""
    item = copy.deepcopy(fixture("latest_movies")[0])
    item.update(Name="Hielo fino (2024)", ProductionYear=2024, RunTimeTicks=7110 * TICKS, MediaSourceCount=2,
                RemoteTrailers=[{"Url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ"}],
                MediaStreams=[{"Type": "Video", "Width": 3840, "Height": 1606, "VideoRangeType": "HDR10"}],
                UserData={"PlaybackPositionTicks": 3912 * TICKS, "PlayedPercentage": 55.0, "Played": False})
    return item


def test_the_mockup_menu_without_the_server(hielo_fino, texts):
    data = round_trip(hielo_fino, texts)
    assert data == {"t": "Movie", "id": hielo_fino["Id"], "n": "Hielo fino", "e": "PELÍCULA · 2024 · 1 h 58 min",
                    "p": 3912 * TICKS, "r": 7110 * TICKS, "y": "dQw4w9WgXcQ", "v": 2, "q": "4K HDR"}
    assert lines(data, texts) == [
        ("resume", "Reanudar desde 1:05:12", "play", "quedan 53 min"),
        ("restart", "Desde el principio", "restart", ""),
        ("recap", "Ponme al día", "recap", ""),  # a film in progress (mockup 115)
        ("trailer", "Ver tráiler", "trailer", ""),
        ("version", "Elegir versión", "versions", "4K HDR"),
        ("list", "Añadir a Mi lista", "heart", ""),
        ("seen", "Marcar como vista", "seen", ""),
        ("remove", "Quitar de Seguir viendo", "remove", ""),  # anything in progress
    ]


def test_the_description_is_compact_json(hielo_fino, texts):
    text = menu.describe(hielo_fino, texts)
    assert '", "' not in text and '": ' not in text  # no spaces after separators
    assert "PELÍCULA" in text  # UTF-8, not \u escapes
    assert len(text.encode("utf-8")) < 200


def test_every_recorded_row_item_opens_a_menu(fixture, texts):
    for name in ("resume", "next_up", "latest_movies", "similar", "episodes"):
        for item in fixture(name):
            data = round_trip(item, texts, in_continue=name in ("resume", "next_up"))
            assert menu.complete(data)
            options = menu.options(data, texts)
            assert options[0].kind in ("resume", "play")
            assert options[-1].kind in ("seen", "unseen", "remove")
            assert [o.kind for o in options].count("list") == 1  # every film, series and episode
            assert len(menu.describe(item, texts).encode("utf-8")) < 300


def test_a_seguir_viendo_episode(fixture, texts):
    episode = fixture("resume")[2]
    data = round_trip(episode, texts, in_continue=True)
    assert data["n"] == "Episode 1"  # the episode's own title (r30): the line above names its series
    assert data["e"] == "SERIES 1 · T1 E9"
    assert data["s"] == episode["SeriesId"] and data["c"] == 1
    assert [o[0] for o in lines(data, texts)] == ["resume", "restart", "recap", "series", "list", "seen", "remove"]
    assert lines(data, texts)[5][1] == "Marcar como visto"  # el capítulo
    assert menu.recap_title(data) == episode["SeriesId"]  # Ponme al día tells its series
    # On its own series' page, Ir a la serie would go nowhere
    assert "series" not in [o[0] for o in lines(data, texts, series_on_show=episode["SeriesId"])]


def test_a_next_up_card(fixture, texts):
    data = round_trip(fixture("next_up")[0], texts, in_continue=True)
    assert "p" not in data
    assert lines(data, texts) == [("play", "Reproducir", "play", ""), ("recap", "Ponme al día", "recap", ""),
                                  ("series", "Ir a la serie", "series", ""),
                                  ("list", "Añadir a Mi lista", "heart", ""),
                                  ("seen", "Marcar como visto", "seen", ""),
                                  ("remove", "Quitar de Seguir viendo", "remove", "")]


def test_a_watched_film_outside_seguir_viendo(fixture, texts):
    film = dict(fixture("similar")[0], UserData={"PlaybackPositionTicks": 0, "Played": True})
    data = round_trip(film, texts)
    assert data["w"] == 1
    assert lines(data, texts) == [("play", "Reproducir", "play", ""), ("list", "Añadir a Mi lista", "heart", ""),
                                  ("unseen", "Marcar como no vista", "seen", "")]


def test_a_film_watched_again_resumes(fixture, texts):
    # The server keeps Played and the new position: the card shows the check and the bar
    film = dict(fixture("similar")[0], RunTimeTicks=7110 * TICKS,
                UserData={"PlaybackPositionTicks": 3912 * TICKS, "Played": True})
    data = round_trip(film, texts)
    assert [o[0] for o in lines(data, texts)] == ["resume", "restart", "list", "unseen", "remove"]


def test_an_episode_without_a_title_is_headed_by_its_series(fixture, texts):
    episode = {key: value for key, value in fixture("resume")[2].items() if key != "Name"}
    assert round_trip(episode, texts)["n"] == "Series 1"


def test_versions_on_a_page_come_from_its_media_sources(fixture, texts):
    film = copy.deepcopy(fixture("movie"))  # the whole item, as a page has it
    assert "v" not in round_trip(film, texts)  # one version: nothing to choose
    film["MediaSources"].append({"Id": "hd", "Bitrate": 8000000,
                                 "MediaStreams": [{"Type": "Video", "Width": 1920, "Height": 800}]})
    data = round_trip(film, texts)
    assert (data["v"], data["q"]) == (2, "4K HDR")


def test_versions_in_a_row_come_from_their_count(fixture, texts):
    film = dict(fixture("latest_movies")[1], MediaSourceCount=3)
    data = round_trip(film, texts)
    assert data["v"] == 3 and data["q"] == present.quality(film)  # as the page's Versión button says it
    # A row that skips the streams still has the item's size
    light = {key: value for key, value in film.items() if key != "MediaStreams"}
    light.update(Width=3840, Height=1600)
    assert round_trip(light, texts)["q"] == "4K"
    light.update(Width=1920, Height=800)
    assert round_trip(light, texts)["q"] == "HD"  # not 1080p: resolutions only in Elegir versión


def test_a_series_page_knows_its_next_episode(fixture, texts):
    series = fixture("series")
    page = pages.series_page(series, fixture("seasons"), fixture("next_episode"), texts, fake_image_url)
    data = round_trip(series, texts, page=page)
    assert data["e"] == "SERIE · 2022"
    assert data["x"] == {"id": fixture("next_episode")["Id"], "l": "Seguir con T1 E5", "a": 1}  # begun
    assert lines(data, texts) == [("next", "Seguir con T1 E5", "play", ""),
                                  ("recap", "Ponme al día", "recap", ""),
                                  ("trailer", "Ver tráiler", "trailer", ""),
                                  ("list", "Añadir a Mi lista", "heart", ""),
                                  ("seen", "Marcar como vista", "seen", "")]


def test_a_series_next_episode_in_progress(fixture, texts):
    series = dict(fixture("series"), RemoteTrailers=[])
    started = dict(fixture("next_episode"), RunTimeTicks=3120 * TICKS, UserData={"PlaybackPositionTicks": 2100 * TICKS})
    page = pages.series_page(series, fixture("seasons"), started, texts, fake_image_url)
    data = round_trip(series, texts, page=page)
    assert data["x"] == {"id": started["Id"], "l": "Seguir con T1 E5", "p": 2100 * TICKS, "v": "quedan 17 min",
                         "a": 1}
    assert lines(data, texts)[0] == ("next", "Seguir con T1 E5", "play", "quedan 17 min")


def test_a_series_never_begun_has_nothing_to_recap(fixture, texts):
    series = dict(fixture("series"), RemoteTrailers=[], UserData={"PlayedPercentage": 0})
    first = dict(fixture("next_episode"), UserData={"PlaybackPositionTicks": 0})
    page = pages.series_page(series, fixture("seasons"), first, texts, fake_image_url)
    data = round_trip(series, texts, page=page)
    assert "a" not in data["x"] and "recap" not in [o[0] for o in lines(data, texts)]
    assert not menu.recap_offered({"t": "Season", "id": "s"}) and not menu.recap_offered({"t": "Movie", "id": "m"})


def test_a_series_all_watched_or_unknown(fixture, texts):
    series = dict(fixture("series"), RemoteTrailers=[], UserData={"Played": True})
    page = pages.series_page(series, fixture("seasons"), None, texts, fake_image_url)
    data = round_trip(series, texts, page=page)
    assert data["x"] is None and menu.complete(data)
    assert lines(data, texts) == [("list", "Añadir a Mi lista", "heart", ""), ("unseen", "Marcar como no vista", "seen", "")]
    # Listed without its page, a series does not know its next episode: the menu asks the server
    assert not menu.complete(menu.facts(series, texts))


def test_season_tabs(fixture, texts):
    season = fixture("seasons")[0]
    data = round_trip(season, texts)
    assert data == {"t": "Season", "id": season["Id"], "n": "Series 6", "e": "TEMPORADA 1", "k": 1}
    assert lines(data, texts) == [("seen", "Marcar la temporada 1 como vista", "seen", "")]
    specials = dict(season, IndexNumber=0, Name="Specials", UserData={"Played": True})
    assert lines(round_trip(specials, texts), texts) == [
        ("unseen", "Marcar los especiales como no vistos", "seen", "")]
    unknown = dict(season, Id="s-unknown", IndexNumber=None, Name="Temporada desconocida", UserData={})
    data = round_trip(unknown, texts)
    assert data["e"] == "TEMPORADA DESCONOCIDA" and "k" not in data
    assert lines(data, texts) == [("seen", "Marcar como vista", "seen", "")]  # never 'la temporada None'


def test_quitar_de_seguir_viendo_remembers_the_same_card(fixture, texts):
    for item in fixture("resume") + fixture("next_up"):
        data = menu.read(menu.describe(item, texts, in_continue=True))
        assert rows.hide_key(menu.as_item(data)) == rows.hide_key(item)


@pytest.mark.parametrize("text", [None, "", "{", "[]", "3", json.dumps({"t": "Movie"}), json.dumps({"id": "x"})])
def test_unreadable_descriptions_are_none(text):
    assert menu.read(text) is None


def test_eyebrow(fixture, texts):
    # Capitals, but a duration reads as everywhere else (r23)
    assert menu.eyebrow(fixture("resume")[0], texts) == "PELÍCULA · 2004 · 1 h 34 min"
    assert menu.eyebrow(fixture("next_up")[0], texts) == "SERIES 6 · T1 E5"
    unnumbered = dict(fixture("next_up")[0], Id="extra-7", ParentIndexNumber=None, IndexNumber=None)
    assert menu.eyebrow(unnumbered, texts) == "SERIES 6"
    assert menu.eyebrow(fixture("series"), texts) == "SERIE · 2022"
