"""Inicio's Aplicaciones in the skin (Rows.xml, written by tools/skin_assets.py rows): the first row,
under a carousel that stays on show while it has the focus, OK opening the app with no Python between,
and the hero's text waiting for steady focus with one comparison a frame."""

import re
import xml.etree.ElementTree as ET
from pathlib import Path

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i"
ROWS = ET.parse(SKIN / "Rows.xml").getroot()
EXPRESSIONS = {e.get("name"): e.text for e in ROWS.iter("expression")}
INCLUDES = {i.get("name"): i for i in ROWS.iter("include") if i.get("name")}
LISTS = [c for c in INCLUDES["InicioRows"].iter("control") if c.get("type") == "fixedlist"]
APPS = 5020


def test_the_apps_are_the_first_row_and_open_from_the_skin_itself():
    first = LISTS[0]
    assert int(first.get("id")) == APPS and int(LISTS[1].get("id")) == 5000
    assert first.findtext("content") == "plugin://plugin.video.kodyfin/?row=apps&v=$INFO[Window(Home).Property(kodyfin.apps)]"
    clicks = [(c.get("condition"), c.text) for c in first.findall("onclick")]
    assert clicks[0] == (None, "NotifyAll(service.kodyfin,app.$INFO[ListItem.Property(package)])")
    assert clicks[1] == ("System.Platform.Android", "StartAndroidActivity($INFO[ListItem.Property(launch)])")
    # Five tiles in view: the focus walks a row of five, never onto the tile the edge cuts
    assert first.findtext("movement") == "4" and first.findtext("focusposition") == "0"
    # Tiles of 320x180, Android TV's banner size, 24 px apart, 4 px all round for the ring; the list
    # reaches past the banner's control of 640x360 drawn at half (HalfSize), as a list clips what it
    # draws to its rect before its items' animations
    layouts = next(i for i in ET.parse(SKIN / "AppsIncludes.xml").getroot().iter("include")
                   if i.get("name") == "AppLayouts")
    item = layouts.find("definition/itemlayout")
    assert (item.get("width"), item.get("height"), first.findtext("height")) == ("344", "188", "368")
    assert first.findtext("onup") == "5052"


def test_inicio_opens_on_the_first_app_under_a_carousel_that_stays_on_show():
    assert "String.IsEqual(Window.Property(lastrow),{})".format(APPS) in EXPRESSIONS["CarouselOn"]
    # Kodi's start (no place yet): the apps' first tile, loaded or loading; Ver ficha only without apps
    apps_there = "[Integer.IsGreater(Container({0}).NumItems,0) | Container({0}).IsUpdating]".format(APPS)
    assert "[String.IsEmpty(Window.Property(lastrow)) + !{}]".format(apps_there) in EXPRESSIONS["CarouselTakes"]
    focus = [(c.get("condition"), c.text) for c in INCLUDES["InicioFocus"].findall("onfocus")]
    assert any(text == "SetFocus({},0,absolute)".format(APPS) and apps_there in condition for condition, text in focus)
    # Inicio from its start (Home's 5091: the remote's Home, the bar's Inicio, the reset after hours)
    reset = [(c.get("condition") or "", c.text) for c in INCLUDES["InicioReset"].findall("onfocus")]
    assert ("$EXP[CarouselShown] + !" + apps_there, "SetProperty(lastrow,5050)") in reset
    # The carousel moves on while the apps have the focus too
    timers = (SKIN / "Timers.xml").read_text(encoding="utf-8")
    assert "[Control.HasFocus(5052) | Control.HasFocus({})]".format(APPS) in timers


def test_the_hero_waits_with_one_comparison_for_the_row_in_focus():
    stale = EXPRESSIONS["HeroStale"]
    rows = [int(c.get("id")) for c in LISTS]
    for row in rows:
        assert "Container({}).ListItem.FileNameAndPath".format(row) in stale
    assert stale.count("Window(Home).Property(kodyfin.hero.key)") == len(rows)
    timers = (SKIN / "Timers.xml").read_text(encoding="utf-8")
    herosync = re.search(r"<name>herosync</name>.*?</timer>", timers, re.S).group(0)
    assert 'SetProperty(kodyfin.hero.key,"$VAR[HeroKey]",home)' in herosync
    home = (SKIN / "Home.xml").read_text(encoding="utf-8")
    assert 'condition="$EXP[HeroStale]">Conditional' in home


def test_movers_row_rises_inside_taller_boxes():
    move = ET.parse(SKIN / "script-kodyfin-appmove.xml").getroot()
    row = next(c for c in move.iter("control") if c.get("id") == "100")
    assert row.find("itemlayout").get("height") == "196" and row.find("focusedlayout").get("height") == "196"
    resting = row.find("itemlayout").find("control")
    lifted = row.find("focusedlayout").find("control").findall("control")[0]
    assert int(resting.findtext("top")) - int(lifted.findtext("top")) == 8


def test_seguir_viendo_opens_another_services_card_in_its_app_and_plays_kodyfins():
    # A card of Netflix's (the plugin's servicecards.py): OK opens its app on it through the companion,
    # with no Python in between, the service told first; Kodyfin's cards play at once, as before. Never
    # while something plays or waits paused behind Inicio: an app over Kodi would pause it, and Kodi coming
    # back would play it again. YouTube's row (5010) opens its videos the same way
    for row in (LISTS[1], next(c for c in LISTS if c.get("id") == "5010")):
        service = "String.IsEqual(ListItem.Property(kind),service) + !Player.HasMedia"
        clicks = [(c.get("condition"), c.text) for c in row.findall("onclick")]
        assert clicks == [(service, "NotifyAll(service.kodyfin,card.$INFO[ListItem.Property(package)])"),
                          (service + " + System.Platform.Android",
                           "StartAndroidActivity($INFO[ListItem.Property(launch)])"),
                          ("!String.IsEqual(ListItem.Property(kind),service)",
                           "RunPlugin($INFO[ListItem.FileNameAndPath])")]


def test_the_hero_says_where_a_services_card_continues_over_its_title():
    # Board L18: "Seguir viendo en Netflix" after the service's logo, over the title, for Seguir viendo's
    # cards of other services only
    home = ET.parse(SKIN / "Home.xml").getroot()
    line = next(c for c in home.iter("control") if c.get("type") == "grouplist"
                and "Property(kind),service" in (c.findtext("visible") or ""))
    assert line.findtext("visible") == ("String.IsEqual(Window.Property(lastrow),5000) + "
                                        "String.IsEqual(Container(5000).ListItem.Property(kind),service)")
    assert (line.findtext("left"), line.findtext("top")) == ("168", "96")  # beside the rail
    texts = [c.findtext("label") for c in line.iter("control") if c.get("type") == "label"]
    assert texts == ["$INFO[Container(5000).ListItem.Property(continuein)]"]


def test_seguir_viendos_cards_say_where_they_are_at_the_watched_marks_place():
    # Boards L17 and L25: Kodyfin's K. or the service's logo at the top left (the plugin's source and logo),
    # the card's title moving right of it, as it does of the watched mark (marked)
    includes = ET.parse(SKIN / "Includes.xml").getroot()
    body = next(i for i in includes.iter("include") if i.get("name") == "CardBody")
    assert "SourceMark" in [i.text for i in body.iter("include")]
    # Each title shows by its own condition and its group's (the card's title is one group a place)
    places = {}
    for group in body.iter("control"):
        for title in group.findall("control"):
            if title.findtext("label") == "$INFO[ListItem.Label]":
                places[title.findtext("left")] = (group.findtext("visible") or "") + " + " + title.findtext("visible")
    assert set(places) == {"18", "56"}
    assert "!String.IsEqual(ListItem.Property(marked),true)" in places["18"]
    assert "| String.IsEqual(ListItem.Property(marked),true)" in places["56"]
    assert "!String.IsEqual(ListItem.Property(marked),true)" not in places["56"]


def test_the_focused_tiles_pictures_are_decoded_at_the_focus_size_and_never_cut():
    # Kodi 22 decodes a background picture at its control's size, and the focus's 1.06 zoom stretched it
    # (the TV, 1 December 2026): the focused layout's banner and icon are boxes of the size the focus draws
    # them, shrunk back to the tile's place per axis by AppFocusDecode, so the zoom draws them 1:1; the
    # tiles at rest keep boxes of their own size. Boxes of twice the size (HalfSize) overflowed the row's
    # list on the right, and the fifth tile came out cut in half: a list clips what it draws to its rect
    # before its items' animations.
    root = ET.parse(SKIN / "AppsIncludes.xml").getroot()
    includes = {i.get("name"): i for i in root.iter("include") if i.get("name")}
    decode = includes["AppFocusDecode"].find("definition/animation")
    assert (decode.get("start"), decode.get("end"), decode.get("center")) == ("$PARAM[zoom]", "$PARAM[zoom]", "0,0")
    for name, rest in (("AppTile", (320, 180)), ("AjustesAppTile", (176, 99))):
        params = {p.get("name"): p.get("default") for p in includes[name].findall("param")}
        assert (int(params["banner_w"]), int(params["banner_h"])) == rest, name
        assert params["focused"] == "false"
        images = [c for c in includes[name].iter("control") if c.get("type") == "image"
                  and "background" in ET.tostring(c, encoding="unicode")]
        assert len(images) == 2, name
        for image in images:
            (only,) = image.findall("include")
            assert (only.get("content"), only.get("condition")) == ("AppFocusDecode", "$PARAM[focused]"), name
    # The focused copies: each box the tile's place grown by the bleed and the focus's zoom, rounded, and
    # shrunk back to the place exactly per axis; nothing uses HalfSize any more in the tiles
    focused = [i for i in root.iter("include") if i.get("content") in ("AppTile", "AjustesAppTile")]
    move = ET.parse(SKIN / "script-kodyfin-appmove.xml").getroot()
    focused += [i for i in move.iter("include") if i.get("content") == "AppTile"]
    assert len(focused) == 3
    bleeds = {"AppTile": 101.667, "AjustesAppTile": 103.030}
    places = {"AppTile": ((320, 180), (160, 76)), "AjustesAppTile": ((176, 99), (88, 44))}
    for use in focused:
        values = {p.get("name"): p.get("value") for p in use.findall("param")}
        assert values["focused"] == "true"
        (banner, icon), bleed = places[use.get("content")], bleeds[use.get("content")] / 100
        for (w, h), grow, kind in ((banner, bleed, "banner"), (icon, 1.0, "icon")):
            box = int(values[kind + "_w"]), int(values[kind + "_h"])
            assert box == (round(w * grow * 1.06), round(h * grow * 1.06)), (use.get("content"), kind)
            zoom = [float(part) for part in values[kind + "_zoom"].split(",")]
            assert abs(box[0] * zoom[0] / 100 - w) < 0.01 and abs(box[1] * zoom[1] / 100 - h) < 0.01, kind
    assert ">HalfSize<" not in (SKIN / "AppsIncludes.xml").read_text(encoding="utf-8")
    # The furthest place the focus reaches (the fifth tile: movement 4 from 0) keeps its box inside the
    # row's list, whose right edge is the screen's
    row = next(c for c in ET.parse(SKIN / "Rows.xml").getroot().iter("control") if c.get("id") == "5020")
    left, width = int(row.findtext("left")), int(row.findtext("width"))
    assert left + 4 * 344 + 4 + 345 <= left + width


def ring_gaps(tile, ring_line, bleed, zoom=1.06, scale=1.0):
    """The sides where a focused tile leaves a dark pixel between itself and its ring, over every sub-pixel
    place of the item: Kodi rounds each picture's corners to whole pixels (CGUITexture's ROUND_TO_PIXEL),
    the ring's line ends inside its texture, its slices' rounding moving it up to half a pixel. tile: its
    size in the layout, the ring ring_line px round it, both zoomed by zoom about the ring's centre, the tile
    grown by bleed about its own; scale: the screen's pixels a skin pixel (the TV 1, the PC's window 0.833)."""
    gaps = set()
    for axis, size in enumerate(tile):
        half_ring = (size + 2 * ring_line) / 2
        inner = (half_ring - ring_line) * zoom * scale  # the line's inner edge from the centre
        edge = size / 2 * bleed * zoom * scale  # the tile's grown edge from the centre
        for step in range(40):
            centre = 500 + step / 40
            for drift in (-0.5, 0.0, 0.5):
                low_line, high_line = centre - inner + drift, centre + inner + drift
                low_tile, high_tile = round(centre - edge), round(centre + edge)
                # the pixel holding each line edge must be the tile's: its rounded side reaches past it
                if low_tile > int(low_line // 1):
                    gaps.add(("left", "top")[axis])
                if high_tile <= int(high_line // 1):
                    gaps.add(("right", "bottom")[axis])
    return gaps


def test_the_focused_tile_meets_its_ring_on_every_side_on_the_tv_and_the_pc():
    # The user, 2 December 2026: the ring "un poco desplazado". On the TV's capture the tile stopped a pixel
    # short of the ring at the right and the top. Without the bleed, rounding opens gaps; with it, none
    for scale in (1.0, 1600 / 1920):
        assert ring_gaps((320, 180), 4, bleed=1.0, scale=scale)  # the tile as it was
        assert not ring_gaps((320, 180), 4, bleed=1.01667, scale=scale), scale  # Inicio and Mover
        assert not ring_gaps((176, 99), 4, bleed=1.0303, scale=scale), scale  # Ajustes
    # The grown tile stays under the ring's 4 px line, its corner too (radius 16 inside a ring of 16 to 20)
    for size, radius, bleed in (((320, 180), 16, 1.01667), ((176, 99), 9, 1.0303)):
        grow = [s / 2 * (bleed - 1) for s in size]
        assert max(grow) < 4
        corner = [4 - g + radius for g in grow]  # the tile's corner centre, in the ring's coordinates
        point = [c - radius * bleed * 0.7071 for c in corner]
        reach = ((4 + radius - point[0]) ** 2 + (4 + radius - point[1]) ** 2) ** 0.5
        assert radius < reach < radius + 4
