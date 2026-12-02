"""The art at the top right as screens change (CLAUDE.md's skin notes: Kodi fades a group control by
control, so scrims fading with the art under them let its straight edges through; a placeholder under
a picture shows until the picture is ready)."""

import re
import xml.etree.ElementTree as ET
from pathlib import Path

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i"
GOING = "Window(Home).Property(kodyfin.rail.going)"
# The remote's Home under the companion's cover (service.kodyfin's homeapps.py): Inicio's ground stays until it rises
ENTRY = "Window(Home).Property(kodyfin.entry)"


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
    # In on a rest, and under the companion's cover while the remote's Home sends Inicio back to its start
    assert {(anim.get("start"), anim.get("end"), anim.get("condition")) for anim in conditional} == {
        ("100", "0", "String.IsEmpty({}) + !String.IsEqual({},cover)".format(GOING, ENTRY)),
        ("0", "100", "!String.IsEmpty({}) | String.IsEqual({},cover)".format(GOING, ENTRY))}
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



def hero_group():
    """Inicio's hero: the group shown while the carousel is not (Home.xml)."""
    home = ET.parse(SKIN / "Home.xml").getroot()
    return next(group for group in home.iter("control") if group.get("type") == "group"
                and (group.findtext("visible") or "") == "!$EXP[CarouselOn]")


def test_inicio_hero_has_no_tone_and_its_backdrop_fades_into_the_page_itself():
    # The user on the TV, 1 December 2026: the hero's tone (a Netflix card of Seguir viendo) was a box of
    # colour the next backdrop crossed as a rectangle, and the scrims faded with the art as the hero and
    # the carousel took turns, its edges showing: a frame across Inicio
    pictures = images(hero_group())
    assert not [control for control in pictures if "Tone" in texture(control) or "tone-" in texture(control)]
    assert not [control for control in pictures if texture(control).startswith("scrims/")]
    art = next(control for control in pictures if texture(control) == "$VAR[HeroArt]")
    found = art.find("texture")
    assert found.get("diffuse") == "masks/hero.png" and found.get("scalediffuse") == "false"
    assert found.get("background") == "true" and art.findtext("aspectratio") == "scale"


def carousel_layers():
    """The carousel's three layers (CarouselIncludes.xml): its pictures, its scrims and its text."""
    carousel = include("Carousel", "CarouselIncludes.xml")
    return [control for control in carousel if control.tag == "control"]


def test_the_carousel_leaves_as_one_picture_its_scrims_whole_while_its_pictures_fade():
    # The user on the TV, 1 December 2026: "sigo viendo el recuadro raro del carrusel desaparecer de forma
    # abrupta": the scrims faded with the pictures under them, which showed through their dark parts
    pictures, scrims, text = carousel_layers()
    for layer in (pictures, scrims, text):
        assert layer.findtext("visible") == "$EXP[CarouselOn]"
    for layer in (pictures, text):
        kinds = dict(animations(layer))
        assert (kinds["Visible"].get("start"), kinds["Visible"].get("end"), kinds["Visible"].get("time")) == ("0", "100", "240")
        assert (kinds["Hidden"].get("start"), kinds["Hidden"].get("end"), kinds["Hidden"].get("time")) == ("100", "0", "240")
    held = [(kind, anim.get("start"), anim.get("end"), anim.get("time")) for kind, anim in animations(scrims)]
    assert held == [("Hidden", "100", "100", "240")]  # on at once, off once the pictures have gone
    assert [texture(control) for control in images(scrims)] == [
        "scrims/carousel-left.png", "scrims/carousel-top.png", "scrims/carousel-bottom.png"]
    assert not [control for control in images(pictures) if texture(control).startswith("scrims/")]
    for control in images(include("CarouselArt", "CarouselIncludes.xml")) + images(pictures):
        assert control.find("texture").get("diffuse") is None, texture(control)  # whole, under the scrims
    # the picks' crossfade: the one on show stays whole under the next one fading in
    shown = next(group for group in pictures.findall("control")
                 if any(inc.get("content") == "CarouselArt"
                        and [param.get("value") for param in inc.findall("param")] == ["Container(5050).ListItem"]
                        for inc in group.findall("include")))
    assert animations(shown) == []


def test_the_hero_is_drawn_over_the_carousel():
    home = ET.parse(SKIN / "Home.xml").getroot()
    order = [(node.text or "").strip() if node.tag == "include" else (node.findtext("visible") or "")
             for node in home.iter() if node.tag in ("include", "control")]
    assert order.index("Carousel") < order.index("!$EXP[CarouselOn]")


def test_inicio_masks_are_the_scrims_they_replace():
    import sys
    sys.path.insert(0, str(SKIN.parent.parent.parent / "tools"))
    import pytest
    np = pytest.importorskip("numpy")  # skin_assets' masks need it; CI installs only pytest and pillow
    from PIL import Image
    import skin_assets
    media = SKIN.parent / "media"
    hero = np.asarray(Image.open(media / "masks" / "hero.png"))[..., 3]
    built = np.asarray(skin_assets.fade_mask((1400, 820), [skin_assets.INICIO_HERO_LEFT],
                                             [skin_assets.INICIO_HERO_BOTTOM]))[..., 3]
    assert hero.shape == (205, 350) and np.abs(hero.astype(int) - built).max() <= 1
    assert hero[:, 0].max() == 0 and hero[-1, :].max() == 0 and hero[0, -1] >= 245  # no edge at 520 or 820
    # (its far corner at least 96 % whole: the left fade runs past the picture, to x 2040)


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



def page_groups():
    """The video window's pages: each group that fades in as a listing shows it (Visible) and out with
    the window (PageClose), in MyVideoNav.xml and the pages' own includes."""
    found = []
    for file in ("MyVideoNav.xml", "PersonIncludes.xml", "MyListIncludes.xml"):
        root = ET.parse(SKIN / file).getroot()
        for group in root.iter("control"):
            if group.get("type") == "group" and any(kind == "Visible" for kind, _ in animations(group)) \
                    and any((inc.text or "") == "PageClose" for inc in group.findall("include")):
                found.append((file, (group.findtext("visible") or "").strip()))
    return found


def test_a_page_fades_in_as_the_video_window_opens_on_it():
    # For a plugin path the window lists its page after it opened and sets every control's visibility
    # there with no Visible animation (CGUIMediaWindow's PLUGIN_REFRESH_DELAY, SetInitialVisibility),
    # and Kodi refuses a WindowOpen animation on a control hidden as the window opened: a film's or a
    # series' page opened from Inicio came whole in one frame, its pictures alone fading in. The page
    # waits for the window to have done opening (kodyfin.opening), which 9900 clears once the listing
    # is the page's, in its onfocus (thread messages, run after that visibility): it fades in then.
    root = ET.parse(SKIN / "Includes.xml").getroot()
    expressions = {node.get("name"): node.text for node in root.iter("expression")}
    opening = "Window(videos).Property(kodyfin.opening)"
    assert expressions["PageCurrent"] == "$EXP[PageListed] + String.IsEmpty({})".format(opening)
    assert expressions["PageListed"] == "String.IsEqual(Container.Property(kodyfin.path),Container.FolderPath)"
    assert not [anim for kind, anim in animations(include("PageClose")) if kind == "WindowOpen"]
    window = ET.parse(SKIN / "MyVideoNav.xml").getroot()
    assert [node.text for node in window.findall("onunload")] == ["SetProperty(kodyfin.opening,1,videos)"]
    startup = ET.parse(SKIN / "Startup.xml").getroot()
    assert "SetProperty(kodyfin.opening,1,videos)" in [node.text for node in startup.findall("onload")]
    default = next(control for control in window.iter("control") if control.get("id") == "9900")
    clears = [node for node in default.findall("onfocus") if node.text == "ClearProperty(kodyfin.opening,videos)"]
    assert [node.get("condition") for node in clears] == ["$EXP[PageListed]"]  # PageCurrent would wait for itself
    assert all("PageCurrent" not in (node.get("condition") or "") for node in default.findall("onfocus"))
    timers = {timer.findtext("name"): timer for timer in ET.parse(SKIN / "Timers.xml").getroot().findall("timer")}
    assert "ClearProperty(kodyfin.opening,videos)" in [node.text for node in timers["pageopening"].findall("onstop")]
    pages = {visible for _, visible in page_groups()}
    for page in ("movie", "series", "library", "person", "mylist"):
        assert any("kodyfin.page),{})".format(page) in visible or "{}PageOn".format(page.capitalize()) in visible
                   for visible in pages), page


def test_the_person_pages_rows_wait_for_their_own_person():
    # A row keeps its last items while its new path loads: the next person of a film's Reparto showed
    # the last one's posters under their name until their own came
    root = ET.parse(SKIN / "PersonIncludes.xml").getroot()
    expressions = {node.get("name"): node.text for node in root.iter("expression")}
    for list_id, name in (("820", "PersonServerFresh"), ("830", "PersonServicesFresh")):
        assert expressions[name] == ("String.IsEqual(Container({}).ListItemAbsolute(0).Property(for),"
                                     "Container.Property(kodyfin.personkey))".format(list_id))
        row = next(control for control in root.iter("control") if control.get("id") == list_id)
        fresh = [inc for inc in row.findall("include") if inc.get("content") == "RowFresh"]
        assert [inc.find("param").get("value") for inc in fresh] == ["$EXP[{}]".format(name)], list_id
        # its heading (the row's name, its count and the focused title's line) comes with it
        parents = {child: parent for parent in root.iter() for child in parent}
        line = next(label for label in root.iter("control")
                    if (label.findtext("label") or "") == "$INFO[Container({}).ListItem.Property(line)]".format(list_id))
        heading = parents[line]
        assert any(inc.get("content") == "RowFresh" and inc.find("param").get("value") == "$EXP[{}]".format(name)
                   for inc in heading.findall("include")), list_id


def test_a_focus_9900_kept_while_a_page_loaded_goes_where_9900_sends_it():
    # Back while a page was still fading in hid its focused button; Kodi gave the window's hidden default
    # (9900) the focus while the next listing loaded, and 9900 had no page then to send it to: the keys went
    # nowhere. Timers.xml's pagefocus sends it on once a page is on show, as 9900 does as a page opens.
    window = ET.parse(SKIN / "MyVideoNav.xml").getroot()
    default = next(control for control in window.iter("control") if control.get("id") == "9900")
    away = "!$EXP[RailStayPage] + "  # no place of the video window opened from the rail (Includes.xml)
    sends = {node.get("condition")[len(away):]: node.text for node in default.findall("onfocus")
             if (node.get("condition") or "").startswith(away) and "kodyfin.page)," in node.get("condition")}
    timer = next(timer for timer in ET.parse(SKIN / "Timers.xml").getroot().findall("timer")
                 if timer.findtext("name") == "pagefocus")
    timer_sends = {node.get("condition"): node.text for node in timer.findall("onstart")}
    pages = {re.search(r"kodyfin\.page\),(\w+)\)", condition).group(1) for condition in sends}
    assert timer_sends == sends and pages >= {"movie", "series", "library", "person", "mylist", "games"}
    start = timer.findtext("start")
    assert "Control.HasFocus(9900)" in start and "String.IsEmpty(Window(videos).Property(kodyfin.opening))" in start
    assert timer.findtext("stop") == "!Control.HasFocus(9900) | !Window.IsActive(videos)"


def test_inicios_art_fades_along_long_curves_at_least_as_dark_as_before_over_the_text():
    # The user on the TV, 2 December 2026: "sigo viendo el corte abrupto en el fanart del carrusel, me
    # gustaría más difuminado para no ver esa línea tan recta": smoothsteps, no kink, gentler than the
    # ramps they replace, and never lighter over the text and the rows' titles
    import sys
    sys.path.insert(0, str(SKIN.parent.parent.parent / "tools"))
    import pytest
    np = pytest.importorskip("numpy")  # skin_assets needs it; CI installs only pytest and pillow
    import skin_assets
    old_left = [(0.0, 0.94), (0.30, 0.8), (0.52, 0.5), (0.72, 0.1), (0.85, 0.0), (1.0, 0.0)]  # until 2 December
    x = (np.arange(1920) + 0.5) / 1920
    new = np.interp(x, *zip(*skin_assets.CAROUSEL_LEFT))
    old = np.interp(x, *zip(*old_left))
    assert np.all(new[:1100] >= old[:1100] - 0.004) and new[-1] <= 0.02
    assert np.max(-np.diff(new)) < 0.75 * np.max(-np.diff(old))
    assert np.max(np.abs(np.diff(new, 2))) < 1e-4  # no kink: its slope changes smoothly
    hero_old = np.interp((np.arange(1400) + 0.5) / 860, [0, 0.28, 1], [1.0, 0.8, 0])
    stops, start, span = skin_assets.INICIO_HERO_LEFT
    hero_new = np.interp((np.arange(1400) + 0.5 - start) / span, *zip(*stops))
    assert np.all(hero_new[:580] >= hero_old[:580] - 0.004)  # to x 1100 on the screen
    assert np.max(-np.diff(hero_new)) < 0.8 * np.max(-np.diff(hero_old))
    bottom_old = np.where(np.arange(820) < 400, 0, np.interp((np.arange(820) + 0.5 - 400) / 420, [0, 0.55, 1], [0, 0.85, 1]))
    stops, start, span = skin_assets.INICIO_HERO_BOTTOM
    bottom_new = np.interp((np.arange(820) + 0.5 - start) / span, *zip(*stops))
    assert np.all(bottom_new[440:] >= bottom_old[440:] - 0.004)  # under the hero's text, the rows' titles
    foot = (SKIN / "CarouselIncludes.xml").read_text(encoding="utf-8")
    assert "<top>{}</top>".format(skin_assets.CAROUSEL_BOTTOM_TOP) in foot and "<height>600</height>" in foot
