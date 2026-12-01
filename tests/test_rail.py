"""The rail's rest (kodyfin.rail): resting on an icon opens its place; passing it opens nothing."""
import re
from pathlib import Path

from kodyfin import rail

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i"


def test_a_notification_names_its_place_and_nothing_else_does():
    assert rail.place_of("service.kodyfin", "Other.rail.mylist") == "mylist"
    assert rail.place_of("service.kodyfin", "Other.rail.home") == "home"
    assert rail.place_of("service.kodyfin", "Other.rail.player") is None
    assert rail.place_of("kodyfin.home", "Other.rail.home") is None
    assert rail.place_of("service.kodyfin", "Other.app.com.netflix") is None


def test_a_rest_opens_the_place_once_it_has_run_its_time():
    rest = rail.Rest()
    turn = rest.focused("search", "Home.xml", now=10.0)
    assert rest.due(turn, now=10.2) is None
    assert rest.due(turn, now=10.0 + rail.REST) == "search"
    assert rest.due(turn, now=11.0) is None  # once


def test_passing_an_icon_opens_nothing():
    rest = rail.Rest()
    first = rest.focused("search", "Home.xml", now=10.0)
    second = rest.focused("mylist", "Home.xml", now=10.1)
    assert rest.due(first, now=10.5) is None
    assert rest.due(second, now=10.5) == "mylist"


def test_opening_names_the_place_and_focuses_the_relay():
    assert rail.opening("mylist") == ["SetProperty(kodyfin.rail.go,mylist,home)", "SetFocus(9010)"]


def test_a_rest_fades_the_page_first_and_lets_it_back_when_the_focus_moves_on():
    assert rail.fading("search") == "SetProperty(kodyfin.rail.going,search,home)"
    assert rail.unfading() == "ClearProperty(kodyfin.rail.going,home)"
    assert 0.15 <= rail.FADE <= 0.3


def test_the_page_fades_out_on_a_rest_and_leaves_with_no_close_animation():
    text = (SKIN / "Includes.xml").read_text(encoding="utf-8")
    start = text.index('<include name="PageClose">')
    block = text[start:text.index("</include>", start)]
    going = "Window(Home).Property(kodyfin.rail.going)"
    assert 'type="WindowClose" reversible="false" condition="String.IsEmpty({})"'.format(going) in block
    assert 'end="0" time="180"' in block and 'condition="!String.IsEmpty({})">Conditional'.format(going) in block
    assert 'start="0" end="100"' in block and 'condition="String.IsEmpty({})">Conditional'.format(going) in block


def test_the_skins_rail_has_the_icons_and_the_relay_the_service_names():
    text = (SKIN / "Includes.xml").read_text(encoding="utf-8")
    start = text.index('<include name="Rail">')
    block = text[start:text.index('<include name="RailLook">', start)]
    for place, number in rail.ICONS.items():
        assert '<control type="button" id="{}">'.format(number) in block
        assert "NotifyAll(service.kodyfin,rail.{})".format(place) in block
        # the relay opens it, and puts the focus back on its icon
        assert re.search(r"kodyfin\.rail\.go\),{}\)[^\n]*\">SetFocus\({}\)".format(place, number), block)
    assert '<control type="button" id="{}">'.format(rail.GO) in block


def test_buscar_starts_at_once_and_every_other_place_waits_for_the_fade():
    assert not rail.waits("search")
    # Ajustes' script, started during the fade, made it step: it waits as Kodi's windows do
    assert rail.waits("settings") and rail.waits("home") and rail.waits("mylist")
