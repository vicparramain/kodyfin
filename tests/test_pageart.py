"""The art at the top right as screens change (CLAUDE.md's skin notes: Kodi fades a group control by
control, so scrims fading with the art under them let its straight edges through; a placeholder under
a picture shows until the picture is ready)."""

import xml.etree.ElementTree as ET
from pathlib import Path

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i"
GOING = "Window(Home).Property(kodyfin.rail.going)"


def include(name, file="Includes.xml"):
    root = ET.parse(SKIN / file).getroot()
    found = [node for node in root.iter("include") if node.get("name") == name]
    assert len(found) == 1, name
    return found[0]


def images(node):
    return [control for control in node.iter("control") if control.get("type") == "image"]


def texture(control):
    found = control.find("texture")
    return (found.text or "") if found is not None else ""


def animations(control):
    return [(anim.get("type") or (anim.text or "").strip(), anim) for anim in control.findall("animation")]


def fades(anim):
    effects = anim.findall("effect")
    return anim.get("effect") == "fade" or any(effect.get("type") == "fade" for effect in effects)


def test_inicio_never_fades_its_page_its_ground_comes_and_goes_over_it():
    home = ET.parse(SKIN / "Home.xml").getroot()
    content = next(group for group in home.find("controls").findall("control")
                   if group.get("type") == "group" and group.find("include") is not None
                   and any((inc.text or "") == "InicioRows" for inc in group.iter("include")))
    assert all((inc.text or "") != "PageClose" for inc in content.findall("include"))
    for kind, anim in animations(content):
        assert kind != "WindowOpen" or not fades(anim), "the content only slides as Inicio opens"
    # over the page, under the clock and the rail, which stay
    names = [(child.text or "").strip() or child.get("content") or "" for child in home.find("controls")]
    cover = names.index("ScreenCover")
    assert names.index("Clock") > cover and names.index("Rail") > cover


def test_the_screen_cover_comes_in_on_a_rest_and_a_close_and_goes_as_a_screen_arrives():
    rest, window = images(include("ScreenCover"))
    for control in (rest, window):
        assert texture(control) == "white.png" and control.find("texture").get("colordiffuse") == "ground"
    conditional = [anim for kind, anim in animations(rest) if kind == "Conditional"]
    assert {(anim.get("start"), anim.get("end"), anim.get("condition")) for anim in conditional} == {
        ("100", "0", "String.IsEmpty({})".format(GOING)), ("0", "100", "!String.IsEmpty({})".format(GOING))}
    assert all(anim.get("reversible") == "false" for anim in conditional)
    kinds = dict(animations(window))
    opening, closing = kinds["WindowOpen"].find("effect"), kinds["WindowClose"].find("effect")
    assert (opening.get("start"), opening.get("end")) == ("100", "0") and kinds["WindowOpen"].get("condition") is None
    assert (closing.get("start"), closing.get("end")) == ("0", "100")
    assert kinds["WindowClose"].get("condition") == "String.IsEmpty({})".format(GOING)


def test_a_tone_shows_only_for_a_title_with_no_art():
    pictures = images(include("PagePictures"))
    tones = [control for control in pictures if "fallback/tone-" in texture(control)]
    assert len(tones) == 2
    for tone in tones:
        assert "String.IsEmpty(Container.Property(kodyfin.fanart))" in tone.find("visible").text
    mylist = images(include("MyListPictures", "MyListIncludes.xml"))
    tone = next(control for control in mylist if texture(control) == "$VAR[ListHeroTone]")
    assert "!$EXP[ListHeroHasArt]" in tone.find("visible").text
    home = ET.parse(SKIN / "Home.xml").getroot()
    hero_tone = next(control for control in images(home) if texture(control) == "$VAR[HeroTone]")
    hero_art = next(control for control in images(home) if texture(control) == "$VAR[HeroArt]")
    assert hero_tone.find("visible").text == "String.IsEmpty(Control.GetLabel({}))".format(hero_art.get("id"))


def test_scrims_never_fade_with_the_art_under_them():
    for name, file in (("PagePictures", "Includes.xml"), ("MyListPictures", "MyListIncludes.xml")):
        pictures = images(include(name, file))
        scrims = [control for control in pictures if texture(control).startswith("scrims/")]
        assert scrims, name
        for scrim in scrims:
            assert not scrim.findall("animation") and not scrim.findall("include"), (name, texture(scrim))
        art = [control for control in pictures if not texture(control).startswith("scrims/")]
        for control in art:  # the pictures fade out as the window closes or a rest begins, as the page does
            assert any((inc.text or "") == "PageClose" for inc in control.findall("include")), (name, texture(control))


def test_mylist_comes_in_only_on_a_rest_bound_for_it():
    timers = ET.parse(SKIN / "Timers.xml").getroot()
    timer = next(node for node in timers.iter("timer") if node.findtext("name") == "railarrived")
    start = timer.findtext("start")
    assert start.startswith("String.IsEqual({},mylist)".format(GOING))
    assert "!String.IsEmpty({})".format(GOING) not in start
