"""The carousel's next pick on the GPU before its fade (CarouselPreload, CLAUDE.md: Kodi uploads a texture
the first time it draws it). Kodi 22 decodes a background picture for the control that asks, one decode
per path, width, height and aspect ratio (CGUILargeTextureManager::GetImage), so the preload shares the
layers' texture only when it asks exactly as they do; a control under 8 px asks for the screen's size."""

import xml.etree.ElementTree as ET
from pathlib import Path

CAROUSEL = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i" / "CarouselIncludes.xml"


def include(name):
    found = [node for node in ET.parse(CAROUSEL).getroot().iter("include") if node.get("name") == name]
    assert len(found) == 1, name
    return found[0]


def request(control):
    """What a picture asks Kodi's large texture manager for: (width, height, aspect ratio)."""
    ratio = (control.findtext("aspectratio") or "stretch").strip()
    return int(control.findtext("width")), int(control.findtext("height")), ratio


def picture(node, art):
    return next(control for control in node.iter("control") if control.get("type") == "image"
                and art in (control.findtext("texture") or ""))


def test_the_preload_asks_for_each_picture_as_its_layer_does():
    preload = include("CarouselPreload")
    backdrop, logo = picture(preload, "Art(fanart)"), picture(preload, "Art(clearlogo)")
    assert request(backdrop) == request(picture(include("CarouselArt"), "Art(fanart)")) == (1920, 900, "scale")
    assert request(logo) == request(picture(include("CarouselText"), "Art(clearlogo)")) == (900, 96, "keep")
    for control in (backdrop, logo):
        texture = control.find("texture")
        assert texture.get("background") == "true"
        assert "ListItem(1)" in texture.text  # the next pick's
        assert max(request(control)[:2]) >= 8  # under 8 px Kodi decodes for the screen, apart


def test_the_preload_draws_at_a_hundredth_about_the_covered_corner():
    group = include("CarouselPreload").find("control")
    zooms = [(anim.get("effect"), anim.get("start"), anim.get("end"), anim.get("center"), anim.get("condition"),
              (anim.text or "").strip()) for anim in group.findall("animation")]
    assert zooms == [("zoom", "1", "1", "0,0", "true", "Conditional")]
    carousel = include("Carousel").find("control")
    order = [child.text or child.get("content") for child in carousel if child.tag == "include"]
    assert order and order[0] == "CarouselPreload"  # first: under the pick on show and the scrims
