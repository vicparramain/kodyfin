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
