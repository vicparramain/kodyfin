"""Mi lista's rows as the page opens (MyListIncludes.xml): they load again only when what they show changed,
the page shows once they hold its version, and view 57 gives the first row the focus at once when it can.

Each opening loading the rows again (t in their paths, until 1 December 2026) showed the last opening's
titles with the focus on the first poster, then replaced them: Kodi builds the items' layouts anew, so the
poster under the focus lost its ring and zoom for about 200 ms and played them in again."""

import re
import xml.etree.ElementTree as ET
from pathlib import Path

from skinconditions import holds

ROOT = Path(__file__).resolve().parent.parent
SKIN = ROOT / "addons" / "skin.kodyfin.tv" / "1080i"
TREE = ET.parse(SKIN / "MyListIncludes.xml").getroot()
EXPRESSIONS = {e.get("name"): e.text for name in ("Includes.xml", "MyListIncludes.xml")
               for e in ET.parse(SKIN / name).getroot().iter("expression")}
DIALOGS = ("System.HasActiveModalDialog", "Window.IsVisible(busydialog)", "Window.IsVisible(busydialognocancel)")


def page(movies=3, shows=2, version="v2", opening="18:00:00", rows=None, **window):
    """The labels of Mi lista on show: its counts and version, the rows' titles (rows: {list id: (count,
    the version they were listed for)}) and the window's properties (listfor, listrow, listleaving)."""
    labels = {"Container.Property(kodyfin.page)": "mylist", "Container.Property(kodyfin.cmovies)": str(movies),
              "Container.Property(kodyfin.cshows)": str(shows), "Container.Property(kodyfin.empty)":
              "" if movies or shows else "true", "Container.Property(kodyfin.v)": version,
              "Container.Property(kodyfin.t)": opening}
    for list_id, (count, made) in (rows or {}).items():
        labels["Container({}).NumItems".format(list_id)] = str(count)
        labels["Container({}).CurrentItem".format(list_id)] = "1" if count else "0"
        labels["Container({}).ListItem.Property(version)".format(list_id)] = made
    for name, value in window.items():
        labels["Window(videos).Property(kodyfin.{})".format(name)] = value
    return labels


def ready(labels):
    return holds("$EXP[ListRowsReady]", EXPRESSIONS, labels)


def path_of(name, labels):
    """The path a row's variable gives on these labels (the first value whose condition holds), its
    $INFO[...] filled in."""
    variable = next(v for v in TREE.iter("variable") if v.get("name") == name)
    for value in variable.findall("value"):
        if not value.get("condition") or holds(value.get("condition"), EXPRESSIONS, labels):
            return re.sub(r"\$INFO\[([^\]]+)\]", lambda found: labels.get(found.group(1), ""), value.text)
    return ""


def test_the_rows_load_again_only_for_a_new_version_never_for_an_opening():
    for name, stamp in (("ListMoviesPath", "v"), ("ListShowsPath", "v"), ("ListTopPath", "w")):
        variable = next(v for v in TREE.iter("variable") if v.get("name") == name)
        for value in variable.findall("value"):
            names = [part.split("=")[0] for part in value.text.split("?", 1)[1].split("&")]
            assert stamp in names and "t" not in names, name
    # Two openings of the same version: the same paths, so Kodi loads nothing again
    first = page(rows={7100: (3, "v2"), 7200: (2, "v2")}, opening="18:00:00")
    second = page(rows={7100: (3, "v2"), 7200: (2, "v2")}, opening="18:05:00")
    for name in ("ListMoviesPath", "ListShowsPath"):
        assert path_of(name, first) == path_of(name, second) != ""
        assert path_of(name, page(version="v3")) != path_of(name, first)


def test_while_another_page_shows_the_rows_keep_the_path_of_the_last_mi_lista():
    """Kodi works out every list's path as the video window opens, hidden ones too, with the last listing's
    properties: a film's page there must not empty Mi lista's rows' paths, or they load again as it comes."""
    shown = page(rows={7100: (3, "v2"), 7200: (2, "v2")})
    film = {"Container.Property(kodyfin.page)": "movie", "Window(videos).Property(kodyfin.listv)": "v2"}
    for name in ("ListMoviesPath", "ListShowsPath"):
        assert path_of(name, film) == path_of(name, shown)
    assert path_of("ListMoviesPath", {"Container.Property(kodyfin.page)": "movie"}) == ""  # never on show yet


def test_the_timer_notes_the_version_of_mi_lista_on_show():
    timer = next(t for t in ET.parse(SKIN / "Timers.xml").getroot().iter("timer") if t.findtext("name") == "listversion")
    assert timer.findtext("onstart") == "SetProperty(kodyfin.listv,$INFO[Container.Property(kodyfin.v)],videos)"
    flags = {"Window.IsActive(videos)": True}
    for state in ({}, {"Window(videos).Property(kodyfin.listv)": "v2"}, {"Window(videos).Property(kodyfin.listv)": "v1"}):
        for labels in (dict(page(), **state), dict({"Container.Property(kodyfin.page)": "movie"}, **state)):
            starts = holds(timer.findtext("start"), {}, labels, flags)
            assert starts != holds(timer.findtext("stop"), {}, labels, flags)  # a stop that ends each start
            assert starts == (labels["Container.Property(kodyfin.page)"] == "mylist"
                              and labels.get("Window(videos).Property(kodyfin.listv)") != "v2")


def test_the_page_shows_once_its_rows_hold_this_version():
    both = {7100: (3, "v2"), 7200: (2, "v2")}
    assert ready(page(rows=both))
    # The last opening's titles while the rows load again: the page waits, its ring never seen twice
    assert not ready(page(rows={7100: (3, "v1"), 7200: (2, "v2")}))
    assert not ready(page(rows={7100: (3, "v2"), 7200: (2, "v1")}))
    assert not ready(page(rows={7100: (0, ""), 7200: (2, "v2")}))  # a first opening, still loading
    # A row the page does not list is not waited for; one listed by a plugin that marks none counts
    assert ready(page(shows=0, rows={7100: (3, "v2")}))
    assert ready(page(rows={7100: (3, ""), 7200: (2, "")}))
    # Nothing saved: this week's Top 10, as soon as it holds titles
    assert ready(page(movies=0, shows=0, rows={7300: (10, "")}))
    assert not ready(page(movies=0, shows=0, rows={7300: (0, "")}))


def view_57_actions(labels, dialog=False):
    """What view 57's onfocus does on these labels: Kodi checks every condition before the first action."""
    view = next(control for control in TREE.iter("control") if control.get("id") == "57")
    flags = {name: dialog for name in DIALOGS}
    return [action.text for action in view.findall("onfocus")
            if not action.get("condition") or holds(action.get("condition"), EXPRESSIONS, labels, flags)]


def focus_of(actions):
    """The row view 57 focuses itself, and the row it names for the timer (the last it sets)."""
    focused = [re.fullmatch(r"SetFocus\((\d+)\)", action).group(1) for action in actions
               if re.fullmatch(r"SetFocus\((\d+)\)", action)]
    named = [re.fullmatch(r"SetProperty\(kodyfin\.listfocus,(\d+),videos\)", action).group(1) for action in actions
             if re.fullmatch(r"SetProperty\(kodyfin\.listfocus,(\d+),videos\)", action)]
    assert len(focused) <= 1
    return (focused[0] if focused else None), (named[-1] if named else None)


def test_view_57_focuses_the_row_it_names_at_once_when_it_holds_this_versions_titles():
    rows = {7100: (3, "v2"), 7200: (2, "v2")}
    # A new opening (the rows kept from the last one, this version), and Back to the opening it was on
    assert focus_of(view_57_actions(page(rows=rows, listfor="17:00:00"))) == ("7100", "7100")
    assert focus_of(view_57_actions(page(rows=rows, listfor="18:00:00", listrow="7100"))) == ("7100", "7100")
    assert focus_of(view_57_actions(page(rows=rows, listfor="18:00:00", listrow="7200"))) == ("7200", "7200")
    assert focus_of(view_57_actions(page(movies=0, rows={7200: (2, "v2")}, listfor="17:00:00"))) == ("7200", "7200")
    assert focus_of(view_57_actions(page(movies=0, shows=0, rows={7300: (10, "")}, listfor="17:00:00"))) == \
        ("7300", "7300")
    # The timer's: a row still loading, or holding another version's titles, or any while a dialog is up
    assert focus_of(view_57_actions(page(rows={7100: (0, ""), 7200: (0, "")}))) == (None, "7100")
    assert focus_of(view_57_actions(page(rows={7100: (3, "v1"), 7200: (2, "v1")}))) == (None, "7100")
    assert focus_of(view_57_actions(page(rows=rows), dialog=True)) == (None, "7100")
    # OK on a poster passes the focus through view 57 on its way to the title's page: nothing then
    assert focus_of(view_57_actions(page(rows=rows, listleaving="1"))) == (None, None)


def test_a_new_opening_puts_the_rows_back_at_their_first_titles_before_focusing_one():
    labels = page(rows={7100: (3, "v2"), 7200: (2, "v2")}, listfor="17:00:00")
    labels["Container(7100).CurrentItem"] = "3"
    actions = view_57_actions(labels)
    moves = [index for index, action in enumerate(actions) if action.startswith("Control.Move(7100")]
    assert moves and moves[-1] < actions.index("SetFocus(7100)")
