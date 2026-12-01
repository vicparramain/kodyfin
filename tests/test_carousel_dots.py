"""The carousel's dots (CarouselIncludes.xml): the list's move after a fade changes nothing on screen, so the
pill's room keeps under its soft round ends the dots that the move puts there: dot 1 under the left end in
the first pick's room (a wrap's glide leaves it there), the next dot under the right end in every other."""

import xml.etree.ElementTree as ET
from pathlib import Path

CAROUSEL = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i" / "CarouselIncludes.xml"
FIRST = "Integer.IsEqual(Container(5050).CurrentItem,1)"


def include(name):
    found = [node for node in ET.parse(CAROUSEL).getroot().iter("include") if node.get("name") == name]
    assert len(found) == 1, name
    return found[0]


def test_the_pills_room_keeps_the_dots_its_ends_lie_on():
    room = next(group for group in include("CarouselDot").iter("control") if group.get("type") == "group")
    left, right = [control for control in room if control.tag == "control"]
    assert (left.findtext("left"), right.findtext("left")) == ("0", "34")  # under the pill's two ends
    assert right.findtext("visible") == "!" + FIRST  # the next dot, in every room but the first pick's
    assert [inc.text for inc in left.findall("include")] == ["CarouselDotComing"]


def test_the_dot_the_pill_leaves_comes_in_over_the_fades_second_half_but_the_first_picks_stays():
    hide, come = include("CarouselDotComing").findall("animation")
    assert (hide.get("start"), hide.get("end"), hide.get("time")) == ("100", "0", "0")
    assert hide.get("condition").startswith("!" + FIRST + " + ")  # dot 1 stays whole under the pill
    assert (come.get("start"), come.get("end"), come.get("delay"), come.get("time"), come.get("reversible")) == (
        "0", "100", "300", "300", "false")
    assert come.get("condition").endswith("!" + FIRST)
