"""Every picture is asked of the server at most at the size it is drawn at 1080p, never whole:
Kodi decodes each to a texture of the size it gets, so a larger one costs memory and time on the
TV for nothing (spec: Performance)."""

import ast
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

import pytest

from kodyfin import pages, people, playing, present, screensaver, skipping

ROOT = Path(__file__).resolve().parent.parent
ADDONS = ROOT / "addons"
SIZES = ("fillWidth", "fillHeight", "maxWidth", "maxHeight")
# Each box at 1080p, with the focus's zoom (1.06), and what may fill it. Posters and cards keep
# about a third more for sharpness (present.py says why): at exactly their size they looked soft.
HEADROOM = 1.3
DRAWN = {
    "poster": (240 * 1.06 * HEADROOM, 360 * 1.06 * HEADROOM),      # PosterBody, every row and the grid
    "landscape": (352 * 1.06 * HEADROOM, 198 * 1.06 * HEADROOM),   # CardBody; the tiles are 352x176
    "fanart": (1400, 820),                   # the hero (Home.xml, the item pages)
    "clearlogo": (900, 108),                 # the hero's 900x96 and the movie page's 900x108
    "cardlogo": (900, 108),                  # the same picture, on a card's backdrop (200x56)
    "thumb": (352 * 1.06 * HEADROOM, 198 * 1.06 * HEADROOM),
}
TMDB_SIZES = {"w45", "w92", "w154", "w185", "w300", "w342", "w500", "h632"}  # never "original"


def image_calls():
    """(file, line, call) of every image_url(...) call in the add-ons."""
    for path in sorted(ADDONS.rglob("*.py")):
        tree = ast.parse(path.read_text(encoding="utf-8"), str(path))
        for node in ast.walk(tree):
            if isinstance(node, ast.Call):
                name = node.func.attr if isinstance(node.func, ast.Attribute) else getattr(node.func, "id", "")
                if name == "image_url":
                    yield path.relative_to(ROOT), node.lineno, node


def test_every_image_url_call_names_a_size():
    """A call either names its size (fillWidth, fillHeight, maxWidth, maxHeight, or a dict of them)
    or, for TMDb's own URLs, one of TMDb's sizes: no call asks for a picture whole."""
    missing = []
    for path, line, call in image_calls():
        keywords = {keyword.arg for keyword in call.keywords}
        spread = any(keyword.arg is None for keyword in call.keywords)  # **SIZE
        tmdb = (len(call.args) == 2 and isinstance(call.args[1], (ast.Constant, ast.Name, ast.Attribute)))
        if not (keywords & set(SIZES) or spread or tmdb):
            missing.append("{}:{}".format(path, line))
    assert not missing, "image_url without a size: " + ", ".join(missing)


def test_the_tmdb_sizes_named_are_tmdb_sizes_and_never_the_original():
    from kodyfin import search
    for size in (search.person_url("/a.jpg").split("/")[-2],):
        assert size in TMDB_SIZES
    for path, line, call in image_calls():
        if len(call.args) == 2 and isinstance(call.args[1], ast.Constant):
            assert call.args[1].value in TMDB_SIZES, "{}:{}".format(path, line)


def sizes_of(url):
    query = parse_qs(urlsplit(url).query)
    return {key: int(query[key][0]) for key in SIZES + ("blur",) if key in query}


def fits(asked, box):
    """The server's answer is no larger than the box needs: fill* covers the box, so each side at
    most the box's (rounded up); max* fits inside it."""
    width, height = box
    return (asked.get("fillWidth", 0) <= width + 3 and asked.get("fillHeight", 0) <= height + 3
            and asked.get("maxWidth", 0) <= width + 3 and asked.get("maxHeight", 0) <= height + 3)


def server_url(item_id, kind, tag, index=None, **size):
    """jellyfin.Client.image_url's shape, without a client."""
    from kodyfin import jellyfin
    return jellyfin.Client("https://jellyfin.example", "", "", "").image_url(item_id, kind, tag, index, **size)


@pytest.mark.parametrize("name", ["movie", "series", "next_up", "resume", "latest_movies", "episodes", "similar",
                                  "library_shows"])
def test_card_art_never_exceeds_the_box_it_is_drawn_in(fixture, name):
    data = fixture(name)
    items = data if isinstance(data, list) else data.get("Items") or [data]
    checked = 0
    for item in items:
        art, _ = present.artwork(item, server_url)
        for kind, url in art.items():
            asked = sizes_of(url)
            assert asked and set(asked) & set(SIZES), (kind, url)
            if "blur" in asked:  # a poster blurred for the hero: the blur hides the size
                assert asked.get("fillWidth", 0) <= 960 and not asked.get("fillHeight"), url
                continue
            assert fits(asked, DRAWN[kind]), (kind, asked)
            checked += 1
    assert checked


def test_each_size_fits_its_box():
    assert fits(present.POSTER, DRAWN["poster"])
    assert fits(present.LANDSCAPE, DRAWN["landscape"])
    assert fits(present.BACKDROP, DRAWN["fanart"])
    assert fits(present.LOGO, DRAWN["clearlogo"])
    assert fits(pages.PHOTO, (168 * 1.06, 168 * 1.06))  # Reparto's circle (Includes.xml CastBody)
    assert fits(people.PHOTO, (200, 300))  # the person page's photo (PersonIncludes.xml)
    assert fits(playing.LOGO, (600, 84))  # the pause screen's logo (Custom_1170_Pause.xml)
    assert fits(screensaver.LOGO, (800, 150)) and fits(screensaver.BACKDROP, (1920, 1080))
    assert fits(skipping.CARD_IMAGE, (288, 162))  # the next episode's card (Custom_1181_Next.xml)
    # Both sides named, so a picture of another shape is not sent larger than its box needs
    for size in (present.POSTER, present.LANDSCAPE, pages.PHOTO, people.PHOTO, skipping.CARD_IMAGE):
        assert {"fillWidth", "fillHeight"} <= set(size)
    for size in (present.LOGO, playing.LOGO, screensaver.LOGO):
        assert {"maxWidth", "maxHeight"} <= set(size)


def test_the_episode_and_cast_pictures_fit_their_cards(fixture):
    texts = present.Texts()
    data = fixture("episodes")
    for episode in pages.episodes(data if isinstance(data, list) else data.get("Items") or [], texts, server_url):
        if episode.thumb:
            assert fits(sizes_of(episode.thumb), DRAWN["landscape"])
    for person in pages.cast(fixture("movie"), texts, server_url):
        if person.photo:
            assert fits(sizes_of(person.photo), (168 * 1.06, 168 * 1.06))
