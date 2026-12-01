import copy
import datetime

import pytest

from conftest import fake_image_url
from kodyfin import pages

TICKS = 10000000


def source(width, height, bitrate, video_range="SDR"):
    return {"Id": "{}x{}".format(width, height), "Bitrate": bitrate,
            "MediaStreams": [{"Type": "Video", "Width": width, "Height": height, "VideoRangeType": video_range},
                             {"Type": "Audio", "Channels": 6}]}


@pytest.fixture
def movie(fixture):
    item = copy.deepcopy(fixture("movie"))
    item.update(Name="Hielo fino (2024)", ProductionYear=2024, RunTimeTicks=7110 * TICKS,
                Genres=["Drama", "Aventura", "Suspense"], RemoteTrailers=[],
                UserData={"PlaybackPositionTicks": 0, "Played": False})
    return item


def test_clock_and_dates(spanish):
    assert pages.clock(3912) == "1:05:12"
    assert pages.clock(2120) == "35:20"
    assert pages.date_text("2025-03-12T00:00:00.0000000Z", spanish) == "12 mar 2025"
    assert pages.date_text(None, spanish) == ""
    assert pages.date_text("2025-13-01", spanish) == ""


@pytest.mark.parametrize("width, height, video_range, label", [
    (3840, 1606, "DOVIWithHDR10Plus", "4K HDR"),  # letterboxed 4K
    (3840, 2160, "SDR", "4K"),
    (1920, 800, "SDR", "1080p"),
    (1280, 720, "HDR10", "720p HDR"),
    (720, 576, "SDR", "SD"),
])
def test_version_labels(width, height, video_range, label):
    assert pages.version_label(source(width, height, 1, video_range))[0] == label


def test_versions_best_first():
    item = {"MediaSources": [source(1920, 1080, 20000000), source(3840, 2160, 15000000),
                             source(1920, 1080, 8000000)]}
    assert [(v.label, v.id) for v in pages.versions(item)] == [
        ("4K", "3840x2160"), ("1080p", "1920x1080"), ("1080p", "1920x1080")]
    assert [v.height for v in pages.versions(item)] == [2160, 1080, 1080]


@pytest.mark.parametrize("url, video", [
    ("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "dQw4w9WgXcQ"),
    ("https://www.youtube.com/watch?feature=share&v=dQw4w9WgXcQ", "dQw4w9WgXcQ"),
    ("https://youtu.be/dQw4w9WgXcQ?t=3", "dQw4w9WgXcQ"),
    ("https://www.youtube.com/embed/dQw4w9WgXcQ", "dQw4w9WgXcQ"),
    ("https://vimeo.com/12345", None),
])
def test_trailer(url, video):
    assert pages.trailer({"RemoteTrailers": [{"Url": url}]}) == video


def test_initials():
    assert pages.initials("Marta Solís") == "MS"
    assert pages.initials("María José García") == "MG"
    assert pages.initials("Cher") == "C"
    assert pages.initials("") == ""


def test_movie_not_started(movie, spanish):
    page = pages.movie_page(movie, spanish, fake_image_url)
    assert page.kind == "movie"
    assert page.title == "Hielo fino"  # the year in the name goes
    assert page.meta == "Película · 2024 · 1 h 58 min · Drama · Aventura · 4K HDR"  # one version: its quality
    assert [(b.kind, b.label) for b in page.buttons] == [("play", "Reproducir"), ("mylist", "Mi lista"),
                                                         ("rate", "Valorar"), ("seen", "Marcar como vista")]
    assert page.in_list is False  # the heart is empty
    assert page.rated == ""  # Valorar: no rating yet
    assert page.percent == 0 and page.remaining == "" and page.resume_ticks == 0
    assert page.age == pages.age_text(movie["OfficialRating"])


def test_pages_name_genres_and_quality_as_inicio_does(movie, spanish):
    # Genres in Spanish, each once; quality as HD or 4K, as the hero says it: 1080p stays for
    # Elegir versión
    movie.update(Genres=["Sci-Fi & Fantasy", "Ciencia ficción", "Action & Adventure"],
                 MediaSources=[source(1920, 1080, 9000000)])
    assert pages.movie_page(movie, spanish, fake_image_url).meta == \
        "Película · 2024 · 1 h 58 min · Ciencia ficción · Acción · HD"
    movie["MediaSources"].append(source(1280, 720, 4000000, "HDR10"))
    page = pages.movie_page(movie, spanish, fake_image_url)
    assert page.meta == "Película · 2024 · 1 h 58 min · Ciencia ficción · Acción"
    assert [(b.kind, b.value) for b in page.buttons if b.kind == "version"] == [("version", "HD")]
    assert [v.label for v in page.versions] == ["1080p", "720p HDR"]
    movie["MediaSources"] = [source(720, 576, 2000000)]  # SD: nothing worth saying
    assert pages.movie_page(movie, spanish, fake_image_url).meta.endswith("Ciencia ficción · Acción")


def test_movie_in_progress_with_trailer_and_versions(movie, spanish):
    movie["UserData"] = {"PlaybackPositionTicks": 3912 * TICKS, "PlayedPercentage": 55.0, "Played": False}
    movie["RemoteTrailers"] = [{"Url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ"}]
    movie["MediaSources"] = [source(1920, 1080, 9000000), source(3840, 2160, 30000000, "HDR10")]
    page = pages.movie_page(movie, spanish, fake_image_url)
    assert [(b.kind, b.label, b.value) for b in page.buttons] == [
        ("resume", "Reanudar desde 1:05:12", ""),
        ("restart", "Desde el principio", ""),
        ("trailer", "Tráiler", ""),
        ("version", "Versión", "4K HDR"),
        ("mylist", "Mi lista", ""),
        ("rate", "Valorar", ""),
        ("seen", "Marcar como vista", ""),
    ]
    assert page.meta == "Película · 2024 · 1 h 58 min · Drama · Aventura"  # the version button says it
    assert page.remaining == "quedan 53 min"
    assert page.percent == 55
    assert page.resume_ticks == 3912 * TICKS
    assert page.trailer == "dQw4w9WgXcQ"


def test_movie_watched_offers_play_again(movie, spanish):
    movie["UserData"] = {"PlaybackPositionTicks": 0, "Played": True}
    assert [(b.kind, b.label) for b in pages.movie_page(movie, spanish, fake_image_url).buttons] == [
        ("play", "Reproducir"), ("mylist", "Mi lista"), ("rate", "Valorar"), ("unseen", "Marcar como no vista")]


def test_movie_watched_again_resumes(movie, spanish):
    # Watched, then started again: the server keeps Played and the new position
    movie["UserData"] = {"PlaybackPositionTicks": 3912 * TICKS, "PlayedPercentage": 55.0, "Played": True}
    page = pages.movie_page(movie, spanish, fake_image_url)
    assert [b.kind for b in page.buttons] == ["resume", "restart", "mylist", "rate", "unseen"]
    assert (page.percent, page.remaining, page.resume_ticks) == (55, "quedan 53 min", 3912 * TICKS)


def test_cast_and_credits(movie, spanish):
    movie["People"] = [
        {"Id": "p1", "Name": "Marta Solís", "Role": "Irene", "Type": "Actor", "PrimaryImageTag": "t1"},
        {"Id": "p2", "Name": "Iker Domínguez", "Type": "Actor"},
        {"Id": "p3", "Name": "Mario Ibarra", "Type": "Director"},
        {"Id": "p4", "Name": "Lía Ferrer", "Type": "Writer"},
        {"Id": "p3", "Name": "Mario Ibarra", "Type": "Writer"},
        {"Id": "p5", "Name": "Productora", "Type": "Producer"},
    ]
    page = pages.movie_page(movie, spanish, fake_image_url)
    assert [(p.name, p.role, p.photo, p.initials) for p in page.cast] == [
        ("Marta Solís", "como Irene", "img://p1/Primary", "MS"),
        ("Iker Domínguez", "", "", "ID"),
    ]
    assert page.credits == "Dirección Mario Ibarra · Guion Lía Ferrer, Mario Ibarra"


def test_credits_leave_out_a_name_the_fonts_cannot_draw(movie, spanish):
    # Kodi draws a letter its font lacks as an empty box: an anime film's staff, as the server names them
    # in kanji, made "Dirección ▯▯ · Guion …" on the PC (1 December 2026); invented names
    movie["People"] = [
        {"Id": "p3", "Name": "森野 灯", "Type": "Director"},
        {"Id": "p4", "Name": "Lía Ferrer", "Type": "Writer"},
        {"Id": "p5", "Name": "森野 灯", "Type": "Writer"},
    ]
    assert pages.movie_page(movie, spanish, fake_image_url).credits == "Guion Lía Ferrer"
    movie["People"] = [{"Id": "p3", "Name": "森野 灯", "Type": "Director"}]
    assert pages.movie_page(movie, spanish, fake_image_url).credits == ""


def test_cast_roles_in_spanish_or_not_at_all(movie, spanish):
    # TMDb's English words for a show's own people (kodyfin.roles)
    movie["People"] = [{"Id": "a", "Name": "Jordan Peele", "Role": "Self - Host", "Type": "Actor"},
                       {"Id": "b", "Name": "Ana", "Role": "Self", "Type": "Actor"},
                       {"Id": "c", "Name": "Tom", "Role": "Woody (voice)", "Type": "GuestStar"}]
    assert [p.role for p in pages.movie_page(movie, spanish, fake_image_url).cast] == [
        "Presentación", "", "como Woody (voz)"]


def test_cast_from_recorded_movie(fixture, spanish):
    page = pages.movie_page(fixture("movie"), spanish, fake_image_url)
    recorded = [p for p in fixture("movie")["People"] if p["Type"] == "Actor"]
    assert len(page.cast) == min(20, len(recorded))
    assert all(person.role.startswith("como ") for person in page.cast if person.role)


def test_series_page(fixture, spanish):
    series = copy.deepcopy(fixture("series"))
    series.update(Name="Orilla Norte", ProductionYear=2023, Status="Ended", EndDate="2025-06-01T00:00:00Z",
                  Genres=["Drama", "Misterio", "Thriller"], RemoteTrailers=[],
                  UserData={"PlayedPercentage": 50})
    next_episode = fixture("next_episode")
    page = pages.series_page(series, fixture("seasons"), next_episode, spanish, fake_image_url)
    assert page.kind == "series"
    assert page.meta == "Serie · 2023 – 2025 · 1 temporada · Drama · Misterio"
    # Genres in Spanish, as Inicio names them (r26: TMDb's "Sci-Fi & Fantasy")
    series["Genres"] = ["Sci-Fi & Fantasy", "Misterio"]
    assert pages.series_page(series, fixture("seasons"), next_episode, spanish, fake_image_url).meta == \
        "Serie · 2023 – 2025 · 1 temporada · Ciencia ficción · Misterio"
    assert [(b.kind, b.label) for b in page.buttons] == [("next", "Seguir con T1 E5"), ("mylist", "Mi lista"),
                                                         ("rate", "Valorar"), ("seenmenu", "Marcar como vista")]
    assert page.current_season == next_episode["SeasonId"]
    assert page.season_index == 0
    assert page.next_episode_id == next_episode["Id"]


def test_series_not_started_and_in_progress(fixture, spanish):
    series = dict(fixture("series"), UserData={}, RemoteTrailers=[])
    first = dict(fixture("next_episode"), ParentIndexNumber=1, IndexNumber=1,
                 UserData={"PlaybackPositionTicks": 0, "Played": False})
    assert pages.series_page(series, fixture("seasons"), first, spanish, fake_image_url).buttons[0].label == "Ver T1 E1"

    started = dict(first, RunTimeTicks=3120 * TICKS, UserData={"PlaybackPositionTicks": 2100 * TICKS})
    page = pages.series_page(series, fixture("seasons"), started, spanish, fake_image_url)
    assert (page.buttons[0].label, page.buttons[0].value) == ("Seguir con T1 E1", "quedan 17 min")
    assert page.next_ticks == 2100 * TICKS

    # Past filler (Saltar episodios de relleno, mockup 122): its quiet value says so; one begun says
    # what is left
    page = pages.series_page(series, fixture("seasons"), first, spanish, fake_image_url, skipped="relleno saltado")
    assert (page.buttons[0].label, page.buttons[0].value) == ("Ver T1 E1", "relleno saltado")
    page = pages.series_page(series, fixture("seasons"), started, spanish, fake_image_url, skipped="relleno saltado")
    assert page.buttons[0].value == "quedan 17 min"

    # An extra the server never numbered (Temporada desconocida): Reproducir, never 'Ver TNone ENone'
    extra = dict(first, Id="extra-5", ParentIndexNumber=None, IndexNumber=None)
    page = pages.series_page(series, fixture("seasons"), extra, spanish, fake_image_url)
    assert page.buttons[0].label == "Reproducir"
    season_only = dict(first, Id="extra-6", ParentIndexNumber=13, IndexNumber=None)
    assert (pages.series_page(series, fixture("seasons"), season_only, spanish, fake_image_url).buttons[0].label
            == "Ver Temporada 13")


def test_series_years():
    assert pages.series_years({"ProductionYear": 2023, "Status": "Continuing", "EndDate": "2025-01-01"}) == "2023"
    assert pages.series_years({"ProductionYear": 2023, "Status": "Ended", "EndDate": "2023-11-01"}) == "2023"
    assert pages.series_years({"PremiereDate": "2019-04-02T00:00:00Z"}) == "2019"
    assert pages.series_years({}) == ""


def test_season_list(spanish):
    now = datetime.datetime(2026, 11, 28)
    seasons = [
        {"Id": "s0", "IndexNumber": 0, "ChildCount": 2, "UserData": {"UnplayedItemCount": 2}},
        {"Id": "s2", "IndexNumber": 2, "ChildCount": 8, "UserData": {"UnplayedItemCount": 3}},
        {"Id": "s3", "IndexNumber": 3, "ChildCount": 6, "DateLastMediaAdded": "2026-11-20T10:00:00Z",
         "UserData": {"UnplayedItemCount": 6}},
        {"Id": "s1", "IndexNumber": 1, "ChildCount": 8, "DateLastMediaAdded": "2026-11-27T10:00:00Z",
         "UserData": {"UnplayedItemCount": 0, "Played": True}},
    ]
    tabs = pages.season_list(seasons, spanish, now)
    assert [(t.id, t.label, t.count, t.fresh, t.watched) for t in tabs] == [
        ("s1", "Temporada 1", 8, False, True),  # new, but all watched: the check, not the dot
        ("s2", "Temporada 2", 8, False, False),
        ("s3", "Temporada 3", 6, True, False),
        ("s0", "Especiales", 2, False, False),
    ]
    # The server's season for what it could not number: its own name, after the numbered ones
    unknown = {"Id": "s-unknown", "IndexNumber": None, "Name": "Temporada desconocida", "ChildCount": 2,
               "UserData": {"UnplayedItemCount": 2}}
    tabs = pages.season_list(seasons + [unknown], spanish, now)
    assert [(t.id, t.label, t.number) for t in tabs][-2:] == [("s-unknown", "Temporada desconocida", None),
                                                              ("s0", "Especiales", 0)]


def test_episodes(fixture, spanish):
    items = copy.deepcopy(fixture("episodes"))
    items[0].update(IndexNumber=3, Name="La subasta", RunTimeTicks=2940 * TICKS,
                    UserData={"Played": True, "PlaybackPositionTicks": 0})
    items[1].update(IndexNumber=5, Name="El faro", RunTimeTicks=3120 * TICKS,
                    UserData={"Played": False, "PlaybackPositionTicks": 2100 * TICKS, "PlayedPercentage": 67.3})
    items[2].update(IndexNumber=6, Name="La niebla", RunTimeTicks=3000 * TICKS, ImageTags={},
                    UserData={"Played": False, "PlaybackPositionTicks": 0})
    items[3].update(IndexNumber=7, Name="Mar de fondo", RunTimeTicks=3240 * TICKS,
                    UserData={"Played": True, "PlaybackPositionTicks": 1200 * TICKS, "PlayedPercentage": 37.0})
    cards = pages.episodes(items[:4], spanish, fake_image_url)
    assert [(c.title, c.meta, c.seen, c.percent) for c in cards] == [
        ("E3 · La subasta", "49 min", True, 0),
        ("E5 · El faro", "52 min · quedan 17 min", False, 67),
        ("E6 · La niebla", "50 min", False, 0),
        ("E7 · Mar de fondo", "54 min · quedan 34 min", True, 37),  # watched again: check and bar
    ]
    assert cards[3].resume_ticks == 1200 * TICKS
    assert cards[1].resume_ticks == 2100 * TICKS
    assert cards[0].aired == "Emitido el 12 mar 2025"
    assert cards[0].thumb == "img://{}/Primary".format(items[0]["Id"])  # the episode's own frame
    assert cards[2].thumb.startswith("img://{}/".format(items[2].get("ParentBackdropItemId")
                                                       or items[2].get("ParentThumbItemId")))


def test_button_text_leaves_room_for_the_icon():
    # The label starts at 60 px: 26 of text offset plus about 34 px of spaces (Inter 24).
    from kodyfin import metrics
    text = pages.button_text("Tráiler")
    padding = len(text) - len(text.lstrip(" "))
    assert text.lstrip(" ") == "Tráiler"
    assert abs(metrics.text_width(" " * padding, "inter-semibold", 24) - 34) < 4
    # The value follows after a small gap, in the quieter colour.
    with_value = pages.button_text("Seguir con T2 E5", "quedan 17 min").lstrip(" ")
    label, value = with_value.split("[COLOR quiet]")
    assert label.rstrip(" ") == "Seguir con T2 E5" and label != label.rstrip(" ")
    assert value == "quedan 17 min[/COLOR]"


def test_marcar_como_vista_keeps_one_width(movie, spanish):
    # A press turns Marcar como vista into Marcar como no vista on the same page (and back): both are
    # as wide as the wider as Kodi draws them, so the buttons after it never move
    from kodyfin import fit

    def drawn(button):
        text = pages.button_text(button.label, button.value, button.alike)
        return fit.kodi_width(text, pages.BUTTON_FONT, pages.BUTTON_SIZE)

    seen = pages.movie_page(movie, spanish, fake_image_url).buttons[-1]
    movie["UserData"] = {"Played": True}
    unseen = pages.movie_page(movie, spanish, fake_image_url).buttons[-1]
    assert (seen.kind, unseen.kind) == ("seen", "unseen")
    assert drawn(seen) == drawn(unseen) == fit.kodi_width(pages.button_text(unseen.label), "inter-semibold", 24)
    assert pages.button_text(seen.label, "", seen.alike).startswith(pages.button_text(seen.label))
    # The English labels too
    watched, unwatched = (pages.Button("seen", "Mark as watched", "", ("Mark as unwatched",)),
                          pages.Button("unseen", "Mark as unwatched", "", ("Mark as watched",)))
    assert drawn(watched) == drawn(unwatched)
    # The other buttons are left as they are
    assert pages.button_text("Mi lista") == pages.button_text("Mi lista", "", ())


def test_padding_comes_within_a_pixel_and_never_over():
    from kodyfin import fit
    for pixels in range(-3, 60):
        padding = pages._padding(pixels)
        drawn = fit.kodi_width(padding, pages.BUTTON_FONT, pages.BUTTON_SIZE)
        assert drawn == 0 if pixels <= 0 else pixels - 1 <= drawn <= pixels
        assert set(padding) <= set(pages.PAD_SPACES)


def test_tab_widths_follow_the_mockup():
    # Mockup 14 draws "Temporada 2 · 8" as a 183 px pill; the skin's text is larger (Inter 21),
    # so the pill is too. The fresh dot adds 20 px.
    assert pages.tab_width("Temporada 2", 8) == 200
    assert pages.tab_width("Temporada 3", 6, fresh=True) == 220
    # The watched mark (22 px and a 10 px gap, mockup 29)
    assert pages.tab_width("Temporada 1", 8, watched=True) == 230


@pytest.mark.parametrize("rating, shown, width", [
    ("ES-18", "18", 40), ("ES-TP", "TP", 40), ("PG-13", "PG-13", 72), ("TV-14", "TV-14", 72),
    ("R", "R", 40), ("NC-17", "NC-17", 72), ("ES-16", "16", 40), ("", "", 40),
])
def test_age_rating(rating, shown, width):
    assert pages.age_text(rating) == shown
    assert pages.age_width(shown) == width


def _copy(item_id, width, height, ticks=0, played=False, last=None, bitrate=10):
    return {"Id": item_id, "MediaSources": [{"Id": "src-" + item_id, "Bitrate": bitrate,
                                              "MediaStreams": [{"Type": "Video", "Width": width, "Height": height}]}],
            "UserData": {"PlaybackPositionTicks": ticks, "Played": played, "LastPlayedDate": last}}


def test_versions_of_copies_best_first_with_libraries_where_labels_repeat():
    copies = [_copy("a", 1920, 800), _copy("b", 3840, 1600), _copy("c", 1920, 1080)]
    found = pages.versions_of(copies, {"a": "Novedades", "b": "Películas 4K", "c": "Películas"})
    assert [(v.item_id, v.label) for v in found] == [("b", "4K"), ("a", "1080p · Novedades"), ("c", "1080p · Películas")]
    assert pages.versions_of([copies[0]])[0].item_id == "a"  # a version always names its copy


def test_progress_is_the_latest_unfinished_play_of_any_copy():
    copies = [_copy("a", 1920, 800, ticks=100, last="2026-11-20T10:00:00Z"),
              _copy("b", 3840, 1600, ticks=300, last="2026-11-25T10:00:00Z"),
              _copy("c", 1920, 1080, played=True, last="2026-11-28T10:00:00Z")]
    assert pages.progress(copies) == (300, copies[1])  # c was finished: no position
    assert pages.progress([_copy("a", 1920, 800)]) == (0, None)
    # Watched and started again: the server keeps both Played and the new position
    copies[2]["UserData"]["PlaybackPositionTicks"] = 500
    assert pages.progress(copies) == (500, copies[2])


def test_a_film_in_two_libraries_plays_its_4k_copy_from_where_the_other_was_left(spanish):
    item = dict(_copy("a", 1920, 800, ticks=36000000000, last="2026-11-20T10:00:00Z"), Name="Hielo Fino",
                Type="Movie", RunTimeTicks=72000000000)
    page = pages.movie_page(item, spanish, fake_image_url, copies=[item, _copy("b", 3840, 1600)],
                            library_of={"a": "Novedades", "b": "Películas 4K"})
    assert (page.play_id, page.play_source, page.resume_ticks) == ("b", "src-b", 36000000000)
    assert [button.kind for button in page.buttons][:3] == ["resume", "restart", "version"]


def test_a_full_row_of_buttons_goes_round(movie, spanish):
    # Mockup 37: a film in progress with a trailer, two versions and a long plot needs more room
    # than the row has (about 1930 px of 1700): the main action keeps its label, the rest go round
    movie["UserData"] = {"PlaybackPositionTicks": 3912 * TICKS, "PlayedPercentage": 55.0, "Played": False}
    movie["RemoteTrailers"] = [{"Url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ"}]
    movie["MediaSources"] = [source(1920, 1080, 9000000), source(3840, 2160, 30000000, "HDR10")]
    page = pages.movie_page(movie, spanish, fake_image_url)
    buttons = list(page.buttons) + [pages.Button("more", "Leer más", "")]
    assert len(buttons) == 8 and pages.round_buttons(buttons)
    # The same film not started: Reproducir, Tráiler, Versión, Mi lista, Valorar, Marcar como vista fit
    movie["UserData"] = {}
    assert not pages.round_buttons(pages.movie_page(movie, spanish, fake_image_url).buttons)
    assert not pages.round_buttons([pages.Button("play", "Reproducir", "")])
    # Widths as Kodi draws them: label, its icon's room and padding, Kodi's text a little wider
    narrow, wide = pages.button_width("Tráiler"), pages.button_width("Versión", "4K HDR")
    assert 150 < narrow < wide < 320


def test_valorar_shows_the_rating_given(movie, spanish):
    # Any copy's rating, the opened one's first; a favourite makes a like Me encanta
    movie["UserData"] = {"Likes": True}
    assert pages.movie_page(movie, spanish, fake_image_url).rated == "up"
    copy = dict(movie, Id="other", UserData={"IsFavorite": True})
    page = pages.movie_page(movie, spanish, fake_image_url, copies=[copy, movie])
    assert page.rated == "love"
    movie["UserData"] = {"Likes": False}
    assert pages.movie_page(movie, spanish, fake_image_url).rated == "down"


def test_valorar_on_a_series(fixture, spanish):
    series = dict(fixture("series"), UserData={"Likes": True, "IsFavorite": True}, RemoteTrailers=[])
    page = pages.series_page(series, fixture("seasons"), None, spanish, fake_image_url)
    assert page.rated == "love" and "rate" in [b.kind for b in page.buttons]
