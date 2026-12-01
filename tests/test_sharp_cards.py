"""The focused card's picture decoded whole (Includes.xml's SharpAtRest): every list whose focused layout
holds a box of the download's size shows it only once the card rests, over the picture at rest, and
keeps the box inside its rect at every place the focus rests, as a list clips what it draws at its rect
before its items' animations (the apps' tiles cut in half on the TV, 1 December 2026)."""

import os
import sys
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "tools"))
import framecost  # noqa: E402

RES = framecost.REPO / "addons" / framecost.SKIN / "1080i"
SHARP = {(300, 450): (240, 360), (480, 270): (352, 198)}  # the download's box: the card it draws
LISTS = ("list", "fixedlist", "panel")
SCROLL_MS = 240


def windows():
    includes = framecost.includes_of(RES)
    for path in sorted(RES.glob("*.xml")):
        root = ET.parse(path).getroot()
        if root.tag != "window":
            continue
        holder = ET.Element("holder")
        for child in root:
            holder.append(child)
        yield path.name, framecost.expand(holder, includes, limit=400)


def size(control):
    try:
        return int(control.findtext("width")), int(control.findtext("height"))
    except (TypeError, ValueError):
        return None


def pictures(layout, x=0, y=0, shown=()):
    """(control, x, y, shown) of every image in a layout, in its coordinates; shown: the <visible> of each
    group it lies in (a list item's group works out its children only while it shows)."""
    for control in layout.findall("control"):
        left, top = int(control.findtext("left") or 0), int(control.findtext("top") or 0)
        if control.get("type") == "image":
            yield control, x + left, y + top, shown
        elif control.get("type") == "group":
            yield from pictures(control, x + left, y + top, shown + (control.findtext("visible"),))


def sharp_lists():
    found = []
    for name, elements in windows():
        for element in elements:
            for control in element.iter("control"):
                if control.get("type") not in LISTS:
                    continue
                focused = control.findall("focusedlayout")
                if any(size(image) in SHARP for layout in focused for image, _, _, _ in pictures(layout)):
                    found.append((name, control))
    return found


def animations(image, kind):
    return [a for a in image.findall("animation") if (a.get("type") or (a.text or "").strip()) == kind]


def test_every_sharp_box_waits_for_the_card_to_rest_over_its_picture_at_rest():
    found = sharp_lists()
    names = {(name, control.get("id")) for name, control in found}
    # Inicio's poster and card rows, Mi lista, the person page, the item pages, the grid, Buscar, the end panel
    assert {("Home.xml", "5000"), ("Home.xml", "5300"), ("Home.xml", "5350"), ("Home.xml", "5400"),
            ("MyVideoNav.xml", "52"), ("MyVideoNav.xml", "700"), ("MyVideoNav.xml", "7100"),
            ("MyVideoNav.xml", "805"), ("MyVideoNav.xml", "820"), ("script-kodyfin-search.xml", "840"),
            ("Custom_1183_End.xml", "40")} <= names
    for name, control in found:
        where = "{} {}".format(name, control.get("id"))
        scroll = control.find("scrolltime")
        assert scroll is None or int(scroll.text) <= SCROLL_MS, where
        for layout in control.findall("focusedlayout"):
            images = list(pictures(layout))
            for image, x, y, shown in images:
                box = size(image)
                if box not in SHARP:
                    continue
                texture = image.findtext("texture")
                # Held away from the first frame, back and fading in once the scroll is all but over
                held = [a for a in animations(image, "Conditional") if a.get("effect") == "slide"]
                assert [(a.get("start"), a.get("end"), a.get("condition")) for a in held] == [
                    ("-4000,0", "-4000,0", "true")], where
                (focus,) = animations(image, "Focus")
                effects = {e.get("type"): e for e in focus.findall("effect")}
                back, fade = effects["slide"], effects["fade"]
                assert (back.get("start"), back.get("end")) == ("0,0", "4000,0"), where
                assert int(back.get("delay")) >= 200 and int(back.get("time")) >= 1, where
                assert (fade.get("start"), fade.get("end"), fade.get("delay")) == ("0", "100", back.get("delay")), where
                opaque = int(fade.get("delay")) + int(fade.get("time"))
                # Drawn as the card: zoomed down about its own corner
                (zoom,) = [a for a in animations(image, "Conditional") if a.get("effect") == "zoom"]
                card = SHARP[box]
                assert abs(float(zoom.get("start")) / 100 * box[0] - card[0]) < 0.01, where
                assert zoom.get("center") in ("0,0", "{},{}".format(image.findtext("left"), image.findtext("top"))), where
                # Under it the picture at rest, the same texture at the card's size and place, which hides only
                # once the sharp one is whole (two layers of one mask add up at the corners meanwhile)
                rests = [i for i, ix, iy, ishown in images if size(i) == card and i.findtext("texture") == texture
                         and (ix, iy) == (x, y) and ishown == shown and i.findtext("visible") == image.findtext("visible")]
                assert len(rests) == 1, where
                (hide,) = animations(rests[0], "Focus")
                assert (hide.get("effect"), hide.get("start"), hide.get("end")) == ("fade", "100", "0"), where
                assert int(hide.get("delay")) >= opaque and int(hide.get("time")) >= 1, where
                assert images.index((rests[0], x, y, shown)) < images.index((image, x, y, shown)), where


def test_every_sharp_box_lies_inside_its_list_wherever_the_focus_rests():
    for name, control in sharp_lists():
        where = "{} {}".format(name, control.get("id"))
        width, height = int(control.findtext("width")), int(control.findtext("height"))
        item = control.find("itemlayout")
        item_w, item_h = int(item.get("width")), int(item.get("height"))
        for layout in control.findall("focusedlayout"):
            focus_w, focus_h = int(layout.get("width")), int(layout.get("height"))
            if control.get("type") == "panel":
                # Columns as many as fit; rows the focus rests on: those whole in the panel
                columns, rows = width // item_w, height // item_h
                places = [(c * item_w, r * item_h) for c in range(columns) for r in range(rows)]
            else:
                # Kodi's places a page: (size - focused layout) / layout + 1; a fixedlist's focus from its
                # focusposition up to movement on (GetCursorRange), a list's anywhere on the page
                per_page = max(int((width - focus_w) / item_w) + 1, 1)
                if control.get("type") == "fixedlist":
                    fixed, movement = int(control.findtext("focusposition") or 0), int(control.findtext("movement") or 0)
                    last = min(fixed + movement, per_page)
                else:
                    last = per_page - 1
                places = [(k * item_w, 0) for k in range(last + 1)]
            for image, x, y, _ in pictures(layout):
                if size(image) not in SHARP:
                    continue
                box_w, box_h = size(image)
                for px, py in places:
                    assert px + x + box_w <= width, (where, px)
                    assert py + y + box_h <= height, (where, py)
