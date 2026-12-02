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
    assert 0.12 <= rail.FADE <= 0.3


def test_the_page_fades_out_on_a_rest_and_leaves_with_no_close_animation():
    text = (SKIN / "Includes.xml").read_text(encoding="utf-8")
    start = text.index('<include name="PageClose">')
    block = text[start:text.index("</include>", start)]
    going = "Window(Home).Property(kodyfin.rail.going)"
    assert 'type="WindowClose" reversible="false" condition="String.IsEmpty({})"'.format(going) in block
    assert 'end="0" time="120"' in block and 'condition="!String.IsEmpty({})">Conditional'.format(going) in block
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
              for name in ("search_here", "home_here", "movies_here", "shows_here", "anime_here", "docs_here",
                           "mylist_here", "games_here", "live_here", "settings_here")}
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


def test_peliculas_and_series_open_their_grid_as_mi_lista_opens():
    for place, icon in (("movies", 9006), ("shows", 9007), ("anime", 9011), ("docs", 9012)):
        grid = "plugin://plugin.video.kodyfin/?page=library&kind={}&t=$INFO[System.Time(hh:mm:ss)]".format(place)
        # From another page of the video window (Mi lista, the other grid): its view takes the focus, never the icon
        for here in ("mylist", "shows" if place == "movies" else "movies"):
            actions = rail_actions(rail.GO, here, place, flags=("Window.IsActive(videos)",))
            assert actions[actions.index("SetFocus(50)") - 2:actions.index("SetFocus(50)") + 2] == [
                "SetProperty(kodyfin.back,1,videos)", "SetProperty(kodyfin.leaving,1,videos)", "SetFocus(50)",
                "Container.Update({})".format(grid)]
            assert "SetFocus({})".format(icon) not in actions
            assert "SetProperty(kodyfin.rail.place,{},home)".format(place) in actions
        # From Inicio a window opens, the icon keeping the focus until its listing comes (9900)
        actions = rail_actions(rail.GO, "home", place)
        assert actions[-4:] == ["SetProperty(kodyfin.rail.stay,{},home)".format(place),
                                "ActivateWindow(Videos,{},return)".format(grid), "SetFocus({})".format(icon),
                                "ClearProperty(kodyfin.rail.go,home)"]
        # On show: nothing opens
        assert rail_actions(rail.GO, place, place) == ["SetFocus({})".format(icon),
                                                       "ClearProperty(kodyfin.rail.going,home)",
                                                       "ClearProperty(kodyfin.rail.go,home)"]


def test_left_from_a_page_reaches_the_rail_at_its_place():
    """9009, which Left from a page's first item focuses: Juegos' and the grids' icons too (Juegos' went to
    Inicio's until 2 December 2026)."""
    for here, icon in (("search", 9001), ("home", 9003), ("movies", 9006), ("shows", 9007), ("anime", 9011),
                       ("docs", 9012), ("mylist", 9002), ("games", 9004), ("settings", 9005), ("none", 9003)):
        assert rail_actions(9009, here, "") == ["SetFocus({})".format(icon)]


def video_window_first_focus(stay, current, page, games=0, railplace="", grid=0):
    """The video window's 9900 on its focus: its SetFocus actions, as Kodi reads its conditions (games: the
    count of Juegos' panel 58; grid: the grid's 52)."""
    root = ET.parse(SKIN / "MyVideoNav.xml").getroot()
    expressions = {e.get("name"): e.text for e in ET.parse(SKIN / "Includes.xml").getroot().iter("expression")}
    control = next(c for c in root.iter("control") if c.get("id") == "9900")
    path = "plugin://plugin.video.kodyfin/?page={}&t=1".format(page)
    labels = {"Window(Home).Property(kodyfin.rail.stay)": stay, "Container.Property(kodyfin.page)": page,
              "Container.FolderPath": path, "Container.Property(kodyfin.path)": path if current else "old",
              "Container(58).NumItems": str(games), "Container.Property(kodyfin.railplace)": railplace,
              "Container(52).NumItems": str(grid)}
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


def test_peliculas_and_series_from_the_rail_take_the_focus_on_their_grids_first_title():
    for place, icon in (("movies", "9006"), ("shows", "9007"), ("anime", "9011"), ("docs", "9012")):
        # The icon keeps it while the last listing shows (Mi lista's, a film's); then the grid's first title
        assert video_window_first_focus(place, False, "mylist") == ["SetFocus({})".format(icon)]
        assert video_window_first_focus(place, False, "movie") == ["SetFocus({})".format(icon)]
        assert video_window_first_focus(place, True, "library", railplace=place, grid=126) == ["SetFocus(52)"]
        # A grid with nothing to show: the icon keeps it
        assert video_window_first_focus(place, True, "library", railplace=place) == ["SetFocus({})".format(icon)]
    # A grid opened otherwise (Bibliotecas), as before
    assert video_window_first_focus("", True, "library", railplace="movies", grid=126) == ["SetFocus(52)"]


def test_a_library_grid_marks_peliculas_or_series_and_a_page_opened_from_it_keeps_the_mark():
    expressions = {e.get("name"): e.text for e in ET.parse(SKIN / "Includes.xml").getroot().iter("expression")}
    grid = "plugin://plugin.video.kodyfin/?page=library&kind=movies&t=17:00:00"
    film = "plugin://plugin.video.kodyfin/?page=item&id=m1&t=17:01:00"
    names = ("Search", "Home", "Movies", "Shows", "Anime", "Docs", "Mylist", "Games")

    def marked(page, railplace, path, folder, place):
        labels = {"Container.Property(kodyfin.page)": page, "Container.Property(kodyfin.railplace)": railplace,
                  "Container.Property(kodyfin.path)": path, "Container.FolderPath": folder,
                  "Window(Home).Property(kodyfin.rail.place)": place}
        return [name.lower() for name in names if holds("$EXP[Rail{}]".format(name), expressions, labels)]

    # The films' grid on show, from the rail or from Inicio's Bibliotecas; the series' grid
    assert marked("library", "movies", grid, grid, "movies") == ["movies"]
    assert marked("library", "movies", grid, grid, "home") == ["movies"]
    assert marked("library", "shows", grid, grid, "mylist") == ["shows"]
    # A film's page opened from the rail's grid keeps Películas; the window opening on it with the grid's
    # listing still held marks the place it was opened from
    assert marked("movie", "", film, film, "movies") == ["movies"]
    assert marked("library", "movies", grid, film, "home") == ["home"]
    # A genre's grid is no library's: the place it was opened from
    assert marked("library", "", grid, grid, "home") == ["home"]
    # Anime's and Documentales' grids, and a page opened from one
    assert marked("library", "anime", grid, grid, "home") == ["anime"]
    assert marked("library", "docs", grid, grid, "movies") == ["docs"]
    assert marked("series", "", film, film, "anime") == ["anime"]
    # Mi lista and Juegos as before
    assert marked("mylist", "", grid, grid, "movies") == ["mylist"]
    assert marked("games", "", grid, grid, "movies") == ["games"]


def test_the_rail_opens_while_it_has_the_focus_or_a_place_from_it_is_on_its_way():
    expressions = {e.get("name"): e.text for e in ET.parse(SKIN / "Includes.xml").getroot().iter("expression")}
    stay = "Window(Home).Property(kodyfin.rail.stay)"
    assert holds("$EXP[RailOpen]", expressions, {}, {"ControlGroup(9000).HasFocus": True})
    assert holds("$EXP[RailOpen]", expressions, {stay: "movies"})
    assert not holds("$EXP[RailOpen]", expressions, {})
    # Its names and panel hide by <visible>, so Kodi works none of it out while the rail rests
    text = (SKIN / "Includes.xml").read_text(encoding="utf-8")
    block = text[text.index('<include name="Rail">'):text.index('<include name="RailLook">')]
    assert block.count("<visible>$EXP[RailOpen]</visible>") == 2
    for place in rail.ICONS:
        assert 'name="place" value="{}"'.format(place) in block[:block.index('<control type="button"')]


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
