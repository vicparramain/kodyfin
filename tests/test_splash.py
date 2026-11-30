"""Kodi's start-up picture (kodyfin.splash, the skin's media/splash, StartupIncludes.xml): one per
look, the K. on the page's ground with the dot in the accent, which the service copies to Kodi's
folder without ever touching a picture of the user's; and the cover over Inicio's first frame,
which must draw exactly the picture it takes over from."""

import xml.etree.ElementTree as ET
from pathlib import Path

import pytest
from PIL import Image, ImageChops

from kodyfin import palette, splash

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv"
PICTURES = SKIN / "media" / splash.FOLDER


def rgb(value):
    return tuple(int(value[i:i + 2], 16) for i in (2, 4, 6))


def cover_boxes():
    """{texture: (left, top, width, height)} of StartupCover's images."""
    root = ET.parse(SKIN / "1080i" / "StartupIncludes.xml").getroot()
    include = next(i for i in root.iter("include") if i.get("name") == "StartupCover")
    boxes = {}
    for control in include.iter("control"):
        texture = control.find("texture")
        if control.get("type") == "image" and texture is not None:
            boxes[texture.text] = tuple(int(control.find(tag).text) for tag in ("left", "top", "width", "height"))
    return boxes


@pytest.mark.parametrize("theme, name", [
    (palette.DEFAULT_THEME, "dark-mint.png"),
    ("Blue on white", "light-blue.png"),
    ("Amber on black.xml", "black-amber.png"),
    ("Lavender", "dark-lavender.png"),
    ("", "dark-mint.png"),
    ("Something else", "dark-mint.png"),
])
def test_picture_of_a_theme(theme, name):
    assert splash.picture_for(theme) == name


def test_a_picture_for_every_look():
    wanted = {splash.picture_for(theme) for _, _, theme in palette.themes()}
    assert len(wanted) == len(palette.MODES) * len(palette.ACCENTS)
    assert {path.name for path in PICTURES.glob("*.png")} == wanted | {"k.png", "dot.png"}
    k_left, k_top, k_width, k_height = cover_boxes()["splash/k.png"]
    d_left, d_top, d_size, _ = cover_boxes()["splash/dot.png"]
    for mode, accent, theme in palette.themes():
        path = PICTURES / splash.picture_for(theme)
        assert splash.is_ours(path), path.name
        assert path.stat().st_size < 16 * 1024, path.name  # Kodi reads it as it starts
        image = Image.open(path).convert("RGB")
        assert image.size == (1920, 1080)
        named = palette.colours(mode, accent)
        assert image.getpixel((0, 0)) == image.getpixel((1919, 1079)) == rgb(named["ground"])
        assert image.getpixel((k_left + 12, k_top + 60)) == rgb(named["text"])  # the K's stem
        assert image.getpixel((d_left + d_size // 2, d_top + d_size // 2)) == rgb(named["accent"])


@pytest.mark.parametrize("mode, accent", [("dark", "mint"), ("black", "coral"), ("light", "blue")])
def test_the_cover_draws_the_picture(mode, accent):
    """Inicio's first frame (the ground, the K and the dot tinted at StartupCover's boxes) is the
    picture Kodi showed while it loaded, to the rounding of a blend."""
    named = palette.colours(mode, accent)
    frame = Image.new("RGB", (1920, 1080), rgb(named["ground"]))
    for texture, colour in (("splash/k.png", "text"), ("splash/dot.png", "accent")):
        left, top, width, height = cover_boxes()[texture]
        layer = Image.open(SKIN / "media" / texture)
        assert layer.size == (width, height), texture  # drawn 1:1
        frame.paste(rgb(named[colour]), (left, top), layer.getchannel("A"))
    picture = Image.open(PICTURES / splash.picture_name(mode, accent)).convert("RGB")
    assert max(high for _, high in ImageChops.difference(frame, picture).getextrema()) <= 1


def test_update_writes_keeps_and_spares_the_users(tmp_path):
    ours = tmp_path / "skin" / "dark-blue.png"
    ours.parent.mkdir()
    ours.write_bytes((PICTURES / "dark-blue.png").read_bytes())
    target = tmp_path / "home" / "media" / splash.TARGET
    assert splash.update(str(tmp_path / "skin" / "none.png"), str(target)) == "missing"
    assert not target.exists()
    assert splash.update(str(ours), str(target)) == "written"  # the folder is made
    assert target.read_bytes() == ours.read_bytes()
    assert not Path(str(target) + ".part").exists()
    assert splash.update(str(ours), str(target)) == "kept"
    other = tmp_path / "skin" / "light-blue.png"
    other.write_bytes((PICTURES / "light-blue.png").read_bytes())
    assert splash.update(str(other), str(target)) == "written"  # another look of ours
    assert target.read_bytes() == other.read_bytes()
    theirs = b"\x89PNG\r\n\x1a\n" + b"\0" * 300
    target.write_bytes(theirs)
    assert splash.update(str(ours), str(target)) == "theirs"
    assert target.read_bytes() == theirs


def test_remove_takes_only_ours(tmp_path):
    target = tmp_path / splash.TARGET
    assert splash.remove(str(target)) is False
    target.write_bytes(b"\x89PNG\r\n\x1a\n" + b"\0" * 300)
    assert splash.remove(str(target)) is False and target.exists()
    target.write_bytes((PICTURES / "dark-mint.png").read_bytes())
    assert splash.remove(str(target)) is True and not target.exists()


def test_install_leaves_a_jpg_of_the_users_first(tmp_path):
    """Kodi takes splash.jpg before splash.png: with one of the user's there, ours would never show
    (and the skin's cover must not draw a picture Kodi did not)."""
    source = PICTURES / "dark-mint.png"
    assert splash.install(str(source), str(tmp_path / "media")) == "written"
    assert (tmp_path / "media" / splash.TARGET).read_bytes() == source.read_bytes()
    (tmp_path / "media" / splash.FIRST).write_bytes(b"\xff\xd8\xff\xe0" + b"\0" * 100)
    assert splash.install(str(PICTURES / "light-blue.png"), str(tmp_path / "media")) == "theirs"
    assert (tmp_path / "media" / splash.TARGET).read_bytes() == source.read_bytes()
