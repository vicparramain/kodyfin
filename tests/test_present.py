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


def test_next_up_chip_and_no_progress(spanish):
    item = series_episode(ParentIndexNumber=1, IndexNumber=3, UserData={})
    card = present.card(item, spanish, fake_image_url, next_up=True)
    assert card.chip == "Siguiente · T1 E3"
    assert card.percent == 0 and card.remaining == "" and card.resume_ticks == 0


def test_movie_texts(spanish):
    item = {"Id": "m", "Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024, "RunTimeTicks": 118 * MINUTE,
            "MediaStreams": video(3840, 1600, "SDR"), "UserData": {}, "ImageTags": {"Primary": "p"}}
    card = present.card(item, spanish, fake_image_url)
    assert card.chip == "Película"
    assert card.meta == "Película · 2024 · 1 h 58 min · 4K"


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
    assert "clearlogo" not in card.art
    assert card.title_mode == "text"


def test_genres_in_the_meta_line(spanish):
    movie = {"Id": "m", "Type": "Movie", "Name": "Hielo Fino", "ProductionYear": 2024, "RunTimeTicks": 118 * MINUTE,
             "Genres": ["Drama", "Aventura", "Suspense"], "MediaStreams": video(1920, 800), "UserData": {}}
    assert present.card(movie, spanish, fake_image_url).meta == "Película · 2024 · 1 h 58 min · Drama · Aventura · HD"
    episode = series_episode(Genres=["Misterio", "Drama"])
    assert present.card(episode, spanish, fake_image_url).meta == \
        "Serie · 2025 · T2 E5 «El faro» · 52 min · Misterio · 4K HDR"


# ----- Pelis and Series ------------------------------------------------------------------

def test_counts_group_thousands(spanish):
    assert present.count_text(6690, spanish) == "6.690"
    assert present.count_text(802, spanish) == "802"
    assert present.count_text(6690, present.Texts()) == "6,690"


def test_library_meta(spanish):
    assert present.library_meta("movies", 6690, spanish) == "6.690 películas"
    assert present.library_meta("movies", 1, spanish) == "1 película"
    assert present.library_meta("shows", 655, spanish) == "655 series"
    assert present.library_meta("shows", 1, spanish) == "1 serie"


def test_series_card(fixture, spanish):
    item = dict(fixture("library_shows")[0], Name="Orilla Norte (2018)", ProductionYear=2018, Status="Ended",
                EndDate="2021-05-02T00:00:00.0000000Z", Genres=["Drama", "Crimen", "Misterio"])
    card = present.card(item, spanish, fake_image_url)
    assert card.kind == "series"
    assert card.chip == "Serie"
    assert card.title == "Orilla Norte"
    # Its years and up to two genres: not the length of an episode
    assert card.meta == "Serie · 2018 – 2021 · Drama · Crimen"
    assert card.percent == 0 and card.remaining == "" and not card.is4k


def test_recorded_library_rows_make_cards(fixture, spanish):
    for name, kind in (("library_movies", "movie"), ("library_shows", "series")):
        cards = [present.card(item, spanish, fake_image_url) for item in fixture(name)]
        assert len(cards) == 20
        assert {card.kind for card in cards} == {kind}
        assert all(card.art.get("poster") for card in cards)
        assert all(card.meta.startswith("Película" if kind == "movie" else "Serie") for card in cards)


def test_quality_without_streams_reads_the_item_size():
    # Grids ask for Width and Height instead of every stream
    assert present.quality({"Width": 3840, "Height": 1600}) == "4K"
    assert present.quality({"Width": 1920, "Height": 800}) == "HD"
    assert present.quality({}) == ""
    assert present.quality({"Width": 1920, "Height": 1080, "MediaStreams": video(3840, 2160, "HDR10")}) == "4K HDR"
