"""The rail's rest (kodyfin.rail): resting on an icon opens its place; passing it opens nothing."""
import re
import xml.etree.ElementTree as ET
from pathlib import Path

from kodyfin import rail
from skinconditions import holds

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


def test_the_video_window_marks_one_place_and_mi_lista_only_while_it_is_the_page():
    """RailSearch, RailHome and RailMylist (the video window's Rail). The window opens again with its last
    listing's properties until the next page's come: a page opened from Inicio or Buscar right after Mi
    lista showed there marked Mi lista for that moment (the TV, 1 December 2026)."""
    expressions = {e.get("name"): e.text for e in ET.parse(SKIN / "Includes.xml").getroot().iter("expression")}
    mylist = "plugin://plugin.video.kodyfin/?page=mylist&t=17:00:00"
    series = "plugin://plugin.video.kodyfin/?page=item&id=s1&kind=series&t=17:01:00"

    def marked(page, path, folder, place):
        labels = {"Container.Property(kodyfin.page)": page, "Container.Property(kodyfin.path)": path,
                  "Container.FolderPath": folder, "Window(Home).Property(kodyfin.rail.place)": place}
        return [name for name, expression in (("search", "RailSearch"), ("home", "RailHome"), ("mylist", "RailMylist"))
                if holds("$EXP[{}]".format(expression), expressions, labels)]

    # A series' page from Inicio or Buscar, the window still holding Mi lista's listing, then its own
    assert marked("mylist", mylist, series, "home") == ["home"]
    assert marked("mylist", mylist, series, "search") == ["search"]
    assert marked("series", series, series, "home") == ["home"]
    assert marked("series", series, series, "search") == ["search"]
    # Mi lista on show, whatever the place before it (Back from Buscar to it); a page opened from it, and
    # Mi lista opened from the rail, which names it at once, before its listing comes
    assert marked("mylist", mylist, mylist, "search") == ["mylist"]
    assert marked("mylist", mylist, mylist, "home") == ["mylist"]
    assert marked("series", series, series, "mylist") == ["mylist"]
    assert marked("series", series, mylist, "mylist") == ["mylist"]


# ----- the place takes the focus (the user, 1 December 2026: "al cambiar de botón en el dock, la página no
# toma el foco … siempre al primer elemento") -------------------------------------------------------------

def rail_actions(control_id, here, go, flags=()):
    """The actions the Rail's control runs on its focus in a window whose place on show is here, with
    kodyfin.rail.go naming go: every condition read before the first action runs, as Kodi does."""
    root = ET.parse(SKIN / "Includes.xml").getroot()
    rail_include = next(i for i in root.iter("include") if i.get("name") == "Rail")
    control = next(c for c in rail_include.iter("control") if c.get("id") == str(control_id))
    params = {name: "true" if name == here + "_here" else "false"
              for name in ("search_here", "home_here", "mylist_here", "games_here", "settings_here")}
    labels = {"Window(Home).Property(kodyfin.rail.go)": go}
    shown = {"true": True, "false": False}
    shown.update({flag: True for flag in flags})
    actions = []
    for action in control.findall("onfocus"):
        condition = re.sub(r"\$PARAM\[(\w+)\]", lambda found: params[found.group(1)], action.get("condition") or "")
        if not condition or holds(condition, {}, labels, shown):
            actions.append(action.text)
    return actions


def test_the_relay_hands_each_place_its_first_item():
    # Inicio from Mi lista's window: from its start (5091: the first row's first title), nothing putting the
    # focus back on the icon afterwards, which would run in Home
    actions = rail_actions(rail.GO, "mylist", "home", flags=("Window.IsActive(videos)",))
    assert actions == ["SetProperty(kodyfin.rail.stay,home,home)", "SetProperty(kodyfin.homefocus,5091,home)",
                       "ActivateWindow(home)", "ClearProperty(kodyfin.rail.go,home)"]
    # Mi lista from another page of the video window: its view takes the focus and passes it on to
    # nothing, so Kodi gives it to Mi lista's view as the listing comes; never back to the icon
    actions = rail_actions(rail.GO, "home", "mylist", flags=("Window.IsActive(videos)",))
    assert actions[actions.index("SetFocus(50)") - 2:actions.index("SetFocus(50)") + 2] == [
        "SetProperty(kodyfin.back,1,videos)", "SetProperty(kodyfin.leaving,1,videos)", "SetFocus(50)",
        "Container.Update(plugin://plugin.video.kodyfin/?page=mylist&t=$INFO[System.Time(hh:mm:ss)])"]
    assert actions[-3:] == ["ClearProperty(kodyfin.back,videos)", "ClearProperty(kodyfin.leaving,videos)",
                            "ClearProperty(kodyfin.rail.go,home)"]
    assert "SetFocus(9002)" not in actions
    # Mi lista from Inicio: a window opens; the icon keeps the focus until its listing comes (9900)
    actions = rail_actions(rail.GO, "home", "mylist")
    assert "SetProperty(kodyfin.rail.stay,mylist,home)" in actions and actions[-2] == "SetFocus(9002)"
    # Buscar and Ajustes: the icon keeps it while their scripts start; their windows move it in
    assert rail_actions(rail.GO, "home", "search")[-2:] == ["SetFocus(9001)", "ClearProperty(kodyfin.rail.go,home)"]
    assert rail_actions(rail.GO, "home", "settings")[-2:] == ["SetFocus(9005)", "ClearProperty(kodyfin.rail.go,home)"]
    # The place on show: nothing opens, the icon keeps the focus
    assert rail_actions(rail.GO, "home", "home") == ["SetFocus(9003)", "ClearProperty(kodyfin.rail.going,home)",
                                                     "ClearProperty(kodyfin.rail.go,home)"]
    # Juegos as Mi lista: from another page of the video window its view takes the focus, never the icon;
    # from Inicio a window opens, the icon keeping the focus until its listing comes (9900)
    actions = rail_actions(rail.GO, "mylist", "games", flags=("Window.IsActive(videos)",))
    assert actions[actions.index("SetFocus(50)") - 2:actions.index("SetFocus(50)") + 2] == [
        "SetProperty(kodyfin.back,1,videos)", "SetProperty(kodyfin.leaving,1,videos)", "SetFocus(50)",
        "Container.Update(plugin://plugin.video.kodyfin/?page=games&t=$INFO[System.Time(hh:mm:ss)])"]
    assert "SetFocus(9004)" not in actions and "SetProperty(kodyfin.rail.place,games,home)" in actions
    actions = rail_actions(rail.GO, "home", "games")
    assert "SetProperty(kodyfin.rail.stay,games,home)" in actions and actions[-2] == "SetFocus(9004)"


def video_window_first_focus(stay, current, page, games=0):
    """The video window's 9900 on its focus: its SetFocus actions, as Kodi reads its conditions (games: the
    count of Juegos' panel 58)."""
    root = ET.parse(SKIN / "MyVideoNav.xml").getroot()
    expressions = {e.get("name"): e.text for e in ET.parse(SKIN / "Includes.xml").getroot().iter("expression")}
    control = next(c for c in root.iter("control") if c.get("id") == "9900")
    path = "plugin://plugin.video.kodyfin/?page={}&t=1".format(page)
    labels = {"Window(Home).Property(kodyfin.rail.stay)": stay, "Container.Property(kodyfin.page)": page,
              "Container.FolderPath": path, "Container.Property(kodyfin.path)": path if current else "old",
              "Container(58).NumItems": str(games)}
    return [action.text for action in control.findall("onfocus") if action.text.startswith("SetFocus")
            and holds(action.get("condition") or "", expressions, labels)]


def test_mi_lista_from_the_rail_takes_the_focus_once_its_listing_is_the_page():
    # As the window opens, the last listing still on show: the icon keeps it, the old page must not
    assert video_window_first_focus("mylist", False, "movie") == ["SetFocus(9002)"]
    # Its listing came: view 57, which puts the rows back at their first titles and focuses one
    assert video_window_first_focus("mylist", True, "mylist") == ["SetFocus(57)"]
    # Opened otherwise, as before
    assert video_window_first_focus("", True, "mylist") == ["SetFocus(57)"]
    assert video_window_first_focus("", True, "movie") == ["SetFocus(8000)"]


def test_juegos_from_the_rail_takes_the_focus_on_its_first_game_or_enviar_juegos():
    # The icon keeps it while the last listing shows; then the first game, or Enviar juegos with none
    assert video_window_first_focus("games", False, "movie") == ["SetFocus(9004)"]
    assert video_window_first_focus("games", True, "games", games=8) == ["SetFocus(58)"]
    assert video_window_first_focus("games", True, "games", games=0) == ["SetFocus(8353)"]
    # Opened otherwise, the same
    assert video_window_first_focus("", True, "games", games=3) == ["SetFocus(58)"]
    assert video_window_first_focus("", True, "games", games=0) == ["SetFocus(8353)"]


def test_mi_listas_view_ends_a_rests_switch_within_the_video_window():
    text = (SKIN / "MyListIncludes.xml").read_text(encoding="utf-8")
    view = text[text.index('<control type="list" id="57">'):]
    view = view[:view.index("</control>")]
    assert ('<onfocus condition="String.IsEqual(Window(Home).Property(kodyfin.rail.going),mylist)">'
            "ClearProperty(kodyfin.rail.going,home)</onfocus>") in view


def test_ajustes_from_the_rail_opens_on_its_first_section():
    import ast
    source = (SKIN.parent.parent / "plugin.video.kodyfin" / "resources" / "lib" / "settingswindow.py").read_text(
        encoding="utf-8")
    on_init = next(node for node in ast.walk(ast.parse(source))
                   if isinstance(node, ast.FunctionDef) and node.name == "onInit")
    # The branch that sets the focus as the window opens from the rail (the other clears the stay)
    branch = next(node for node in ast.walk(on_init)
                  if isinstance(node, ast.If) and isinstance(node.test, ast.Name) and node.test.id == "on_rail"
                  and "setFocusId" in ast.unparse(node))
    calls = [ast.unparse(statement) for statement in branch.body]
    assert calls == ["sections.selectItem(0)", "self.setFocusId(SECTIONS)"]
