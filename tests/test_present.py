from conftest import fake_image_url
from kodyfin import present

MINUTE = 60 * present.TICKS_PER_SECOND


def video(width, height, video_range="SDR"):
    return [{"Type": "Video", "Width": width, "Height": height, "VideoRangeType": video_range}]


def series_episode(**extra):
    item = {
        "Id": "ep", "Type": "Episode", "Name": "El faro", "SeriesName": "Orilla Norte", "SeriesId": "series",
        "ParentIndexNumber": 2, "IndexNumber": 5, "ProductionYear": 2025, "CommunityRating": 8.1,
        "RunTimeTicks": 52 * MINUTE, "Overview": "Inés vuelve al pueblo.",
        "UserData": {"PlaybackPositionTicks": 35 * MINUTE, "PlayedPercentage": 67.6},
        "MediaStreams": video(3840, 2160, "HDR10"),
        "ImageTags": {"Primary": "still"}, "SeriesPrimaryImageTag": "poster",
        "ParentThumbItemId": "series", "ParentThumbImageTag": "thumb",
        "ParentBackdropItemId": "series", "ParentBackdropImageTags": ["backdrop"],
        "ParentLogoItemId": "series", "ParentLogoImageTag": "logo",
    }
    item.update(extra)
    return item


def test_episode_in_progress_matches_the_mockup(spanish):
    card = present.card(series_episode(), spanish, fake_image_url)
    assert card.title == "Orilla Norte"
    assert card.chip == "T2 · E5"
    assert card.meta == "Serie · 2025 · T2 E5 «El faro» · 52 min · 4K HDR"
    assert card.rating == "8,1"
    assert card.remaining == "quedan 17 min"
    assert card.percent == 68
    assert card.resume_seconds == 35 * 60
    assert card.is4k


def test_watched_again_shows_the_mark_and_the_bar(spanish):
    # Mockup 29: a rewatch keeps the server's Played and has a resume point again
    item = series_episode(UserData={"PlaybackPositionTicks": 35 * MINUTE, "PlayedPercentage": 67.6, "Played": True})
    card = present.card(item, spanish, fake_image_url)
    assert card.watched
    assert (card.percent, card.remaining, card.resume_seconds) == (68, "quedan 17 min", 35 * 60)


def test_seguir_viendo_cards_carry_no_watched_mark(spanish):
    # Netflix's row is about where you are: a rewatch there shows its progress alone
    item = series_episode(UserData={"PlaybackPositionTicks": 35 * MINUTE, "PlayedPercentage": 67.6, "Played": True})
    card = present.card(item, spanish, fake_image_url, in_continue=True)
    assert not card.watched
    assert (card.percent, card.remaining, card.resume_seconds) == (68, "quedan 17 min", 35 * 60)
    next_one = series_episode(UserData={"Played": True})
    assert not present.card(next_one, spanish, fake_image_url, next_up=True, in_continue=True).watched


def test_next_up_chip_and_no_progress(spanish):
    item = series_episode(ParentIndexNumber=1, IndexNumber=3, UserData={})
    card = present.card(item, spanish, fake_image_url, next_up=True)
    assert card.chip == "Siguiente · T1 E3"
    assert card.percent == 0 and card.remaining == "" and card.resume_ticks == 0


def test_an_episode_the_server_never_numbered_never_says_none(spanish):
    # The server leaves an extra it could not number (a file named "... - x - ...") in
    # Temporada desconocida with neither number: Seguir viendo said 'Siguiente · TNone ENone'
    extra = series_episode(Id="extra-1", Name="El desván", ParentIndexNumber=None, IndexNumber=None, UserData={})
    card = present.card(extra, spanish, fake_image_url, next_up=True)
    assert card.chip == "Siguiente"
    assert card.meta == "Serie · 2025 · «El desván» · 52 min · 4K HDR"
    # In progress: what it is before its time left ('Serie · quedan 17 min'), never ' · quedan…'
    unnumbered = series_episode(Id="extra-2", ParentIndexNumber=None, IndexNumber=None)
    begun = present.card(unnumbered, spanish, fake_image_url)
    assert (begun.chip, begun.remaining) == ("Serie", "quedan 17 min")
    assert "None" not in begun.meta
    # What the server has: the episode alone, or the season alone
    only_number = series_episode(Id="extra-3", ParentIndexNumber=None, IndexNumber=4, UserData={})
    assert present.card(only_number, spanish, fake_image_url, next_up=True).chip == "Siguiente · E4"
    assert present.card(only_number, spanish, fake_image_url).meta.startswith("Serie · 2025 · E4 «El faro»")
    only_season = series_episode(Id="extra-4", ParentIndexNumber=13, IndexNumber=None, UserData={})
    assert present.card(only_season, spanish, fake_image_url, next_up=True).chip == "Siguiente · Temporada 13"
    assert present.episode_reference({"ParentIndexNumber": 0}, spanish.episode_ref, spanish) == "Especiales"
    assert present.episode_reference({"ParentIndexNumber": 2, "IndexNumber": 5}, spanish.season_episode) == "T2 · E5"
    assert present.episode_reference({}, spanish.episode_ref, spanish) == ""


def test_a_season_the_server_never_numbered_goes_by_its_own_name(spanish):
    assert present.season_name(2, spanish) == "Temporada 2" and present.season_name(0, spanish) == "Especiales"
    assert present.season_name(None, spanish, "Temporada desconocida") == "Temporada desconocida"
    assert present.season_name(None, spanish) == ""


def test_movie_texts(spanish):
    item = {"Id": "m", "Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024, "RunTimeTicks": 118 * MINUTE,
            "MediaStreams": video(3840, 1600, "SDR"), "UserData": {}, "ImageTags": {"Primary": "p"}}
    card = present.card(item, spanish, fake_image_url)
    assert card.chip == "Película"
    assert card.meta == "Película · 2024 · 1 h 58 min · 4K"


def test_a_card_4k_through_another_copy_says_so_in_its_meta_line(spanish):
    item = {"Id": "m", "Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024, "RunTimeTicks": 118 * MINUTE,
            "MediaStreams": video(1920, 800, "HDR10"), "UserData": {}, "ImageTags": {"Primary": "p"}}
    assert present.card(item, spanish, fake_image_url).meta.endswith("· HD HDR")
    card = present.card(item, spanish, fake_image_url, is4k=True)
    assert card.is4k and card.meta == "Película · 2024 · 1 h 58 min · 4K"
    # A copy that is 4K itself keeps its own label, HDR included
    item["MediaStreams"] = video(3840, 2160, "HDR10")
    assert present.card(item, spanish, fake_image_url, is4k=True).meta.endswith("· 4K HDR")
    # Without streams or size (some rows skip them) the other copy still tells
    del item["MediaStreams"]
    assert present.card(item, spanish, fake_image_url, is4k=True).meta.endswith("· 4K")


def test_episode_uses_series_art_and_thumb_hides_the_title(spanish):
    card = present.card(series_episode(), spanish, fake_image_url)
    assert card.art["poster"] == "img://series/Primary"
    assert card.art["landscape"] == "img://series/Thumb"
    assert card.art["fanart"] == "img://series/Backdrop/0"
    assert card.art["clearlogo"] == "img://series/Logo"
    assert card.title_mode == "none"


def test_backdrop_with_logo_shows_the_logo(spanish):
    item = series_episode(ParentThumbItemId=None, ParentThumbImageTag=None)
    card = present.card(item, spanish, fake_image_url)
    assert card.art["landscape"] == "img://series/Backdrop/0"
    assert card.title_mode == "logo"


def test_no_art_falls_back_to_the_title(spanish):
    item = {"Id": "m", "Type": "Movie", "Name": "Sin arte", "UserData": {}}
    card = present.card(item, spanish, fake_image_url)
    assert card.title_mode == "text" and card.poster_title


def test_no_backdrop_uses_the_blurred_poster_and_a_stable_tone(spanish):
    item = series_episode(ParentBackdropItemId=None, ParentBackdropImageTags=None)
    card = present.card(item, spanish, fake_image_url)
    assert card.art["fanart"] == "img://series/Primary"
    other_episode = present.card(series_episode(Id="another"), spanish, fake_image_url)
    assert card.tone == other_episode.tone, "a series keeps one tone"
    assert len(card.tone) == 2 and 0 <= int(card.tone) < present.TONES


def test_quality_labels():
    assert present.quality({"MediaStreams": video(1920, 1080)}) == "HD"
    assert present.quality({"MediaStreams": video(1920, 800, "HDR10Plus")}) == "HD HDR"
    assert present.quality({"MediaStreams": video(720, 576)}) == ""
    assert present.quality({}) == ""


def test_every_recorded_item_makes_a_card(fixture, spanish):
    for name in ("resume", "next_up", "latest_movies"):
        for item in fixture(name):
            card = present.card(item, spanish, fake_image_url, next_up=(name == "next_up"))
            assert card.title and card.chip and card.meta
            assert card.title_mode in ("none", "logo", "text")


def test_trailing_year_in_the_name_is_dropped(spanish):
    item = {"Id": "m", "Type": "Movie", "Name": "Vicentina pide disculpas (2026)", "ProductionYear": 2026,
            "UserData": {}}
    card = present.card(item, spanish, fake_image_url)
    assert card.title == "Vicentina pide disculpas"
    assert card.meta.startswith("Película · 2026")
    assert present.clean_title("Sin año (1999)", None) == ("Sin año", 1999)
    assert present.clean_title("Otra (1999)", 2004) == ("Otra (1999)", 2004)
    assert present.clean_title("2001 (1968)", 1968) == ("2001", 1968)


def test_a_dark_logo_gives_way_to_the_title(spanish):
    item = series_episode(ParentThumbItemId=None, ParentThumbImageTag=None)
    assert present.logo_ref(item) == ("series", "logo")
    card = present.card(item, spanish, fake_image_url, dark_logos={"logo"})
    assert "clearlogo" not in card.art and "cardlogo" not in card.art
    assert card.title_mode == "text"


def test_in_claro_a_light_logo_leaves_the_page_but_stays_on_the_card(spanish):
    # Claro's page is light: a white logo would vanish in the hero, but a card's backdrop keeps its
    # dark scrim, where it reads as in every mode
    item = series_episode(ParentThumbItemId=None, ParentThumbImageTag=None)
    card = present.card(item, spanish, fake_image_url, dark_logos=present.Logos((), {"logo"}))
    assert "clearlogo" not in card.art
    assert card.art["cardlogo"] == "img://series/Logo"
    assert card.title_mode == "logo"
    # and a dark one, gone from the card, reads on the light page
    card = present.card(item, spanish, fake_image_url, dark_logos=present.Logos({"logo"}, ()))
    assert card.art["clearlogo"] == "img://series/Logo"
    assert "cardlogo" not in card.art and card.title_mode == "text"
    # In the dark modes one set rules both
    logos = present.Logos({"logo"})
    assert logos.page == logos


def test_genres_in_the_meta_line(spanish):
    movie = {"Id": "m", "Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024, "RunTimeTicks": 118 * MINUTE,
             "Genres": ["Drama", "Aventura", "Suspense"], "MediaStreams": video(1920, 800), "UserData": {}}
    assert present.card(movie, spanish, fake_image_url).meta == "Película · 2024 · 1 h 58 min · Drama · Aventura · HD"
    episode = series_episode(Genres=["Misterio", "Drama"])
    assert present.card(episode, spanish, fake_image_url).meta == \
        "Serie · 2025 · T2 E5 «El faro» · 52 min · Misterio · 4K HDR"


def test_quality_from_the_items_own_size_when_rows_skip_the_streams():
    assert present.quality({"Width": 3840, "Height": 1600}) == "4K"
    assert present.quality({"Width": 1920, "Height": 800}) == "HD"
    assert present.quality({}) == ""


def test_the_meta_line_names_genres_in_spanish_once_each():
    texts = present.Texts()
    series = {"Id": "s", "Type": "Series", "Name": "Una serie", "ProductionYear": 2026,
              "Genres": ["Sci-Fi & Fantasy", "Ciencia ficción", "Action & Adventure", "Drama"]}
    card = present.card(series, texts, lambda *args, **kwargs: "")
    assert "Ciencia ficción · Acción" in card.meta
    assert "Sci-Fi" not in card.meta


def test_whole_hours_read_without_minutes(spanish):
    spanish.hours = "{hours} h"
    assert present.duration_text(3600, spanish) == "1 h"
    assert present.duration_text(2 * 3600 + 25, spanish) == "2 h"  # to the nearest minute
    assert present.duration_text(5340, spanish) == "1 h 29 min"
    assert present.duration_text(1500, spanish) == "25 min"


# ----- another service's card in Seguir viendo (boards L17 and L18) ---------------------------------

def service(title, episode="", label="", kind="continue", progress=None):
    from kodyfin import apps
    return apps.Card("netflix", "com.netflix.ninja", 1, kind, title, episode, label, progress, "", 1)


def test_a_services_episode_in_progress_reads_as_kodyfins(spanish):
    card = present.service_card(service("Sombras de Triana", "T1 E3 · La saeta", "Quedan 38 min", progress=0.24),
                                spanish, "Netflix", plot="OK la abre en Netflix, donde la dejaste.")
    assert (card.chip, card.remaining, card.percent) == ("T1 · E3", "quedan 38 min", 24)
    assert card.meta == "Serie · T1 E3 «La saeta»"
    assert card.plot == "OK la abre en Netflix, donde la dejaste."
    assert card.title_size == "m"  # its service's line goes over the title (L18): never the largest
    assert present.service_card(service("Cierzo"), spanish, "Netflix").title_size == "m"
    assert present.title_size("Cierzo") == "l"


def test_a_services_next_episode_and_a_title_without_one(spanish):
    following = present.service_card(service("Código Atlas", "T2 E8 · Frecuencia", "Siguiente", kind="next"),
                                     spanish, "atresplayer")
    assert (following.chip, following.remaining, following.percent) == ("Siguiente · T2 E8", "", 0)
    film = present.service_card(service("El último verano", "", "Quedan 1 h 5 min", progress=0.41), spanish, "Netflix")
    assert (film.chip, film.remaining, film.meta, film.percent) == ("Netflix", "quedan 1 h 5 min", "", 41)
    assert present.service_card(service("Corto", "", "38 min left"), spanish, "Netflix").remaining == "quedan 38 min"


def test_what_cannot_be_read_shows_as_the_companion_wrote_it(spanish):
    odd = present.service_card(service("Especial", "Especial de Navidad", "Casi al final"), spanish, "Netflix")
    assert (odd.chip, odd.remaining, odd.meta) == ("Netflix", "casi al final", "Especial de Navidad")
    bare = present.service_card(service("Algo", kind="next"), spanish, "Prime Video")
    assert (bare.chip, bare.remaining, bare.meta) == ("Siguiente", "", "")
    assert present.service_card(service("E", "E5", "Quedan 3 min"), spanish, "Netflix").chip == "E5"
