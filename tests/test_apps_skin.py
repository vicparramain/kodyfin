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
    # Tiles of 320x180, Android TV's banner size, 24 px apart, 4 px all round for the ring
    layouts = next(i for i in ET.parse(SKIN / "AppsIncludes.xml").getroot().iter("include")
                   if i.get("name") == "AppLayouts")
    item = layouts.find("definition/itemlayout")
    assert (item.get("width"), item.get("height"), first.findtext("height")) == ("344", "188", "188")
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
