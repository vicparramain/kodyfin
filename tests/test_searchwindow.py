"""Buscar's window with the user's services (searchwindow.py, boards L39 and L39b) on the computer, with
stand-ins for Kodi's modules: the library's titles show first and the services' after them, with their
captions and the row's note; a row the user is moving along keeps its place as they come; one put aside
leaves at once; the AI row mixes the same way; OK on one opens its dialog. Invented titles and ids."""

import importlib
import sys
import threading
import types
from pathlib import Path

import pytest

from kodyfin import providers, search

PLUGIN = Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin"


class Item(object):
    """xbmcgui.ListItem's stand-in."""

    def __init__(self, label="", label2="", path="", offscreen=False):
        self.label, self.props, self.art = label, {}, {}

    def setArt(self, art):
        self.art.update(art)

    def setProperties(self, values):
        self.props.update(values)

    def setProperty(self, key, value):
        self.props[key] = value

    def getProperty(self, key):
        return self.props.get(key, "")

    def getLabel(self):
        return self.label


class Control(object):
    """A list as Kodi keeps a Python list's items: adding or removing one binds them all again and selects
    the first (ControlList's GUI_MSG_LABEL_BIND)."""

    def __init__(self):
        self.items, self.selected, self.binds = [], 0, 0

    def reset(self):
        self.items, self.selected = [], 0

    def addItems(self, items):
        self.items += list(items)
        self.selected, self.binds = 0, self.binds + 1

    def removeItem(self, position):
        del self.items[position]
        self.selected, self.binds = 0, self.binds + 1

    def size(self):
        return len(self.items)

    def getSelectedPosition(self):
        return self.selected if self.items else -1

    def getSelectedItem(self):
        return self.items[self.selected] if self.items else None

    def selectItem(self, position):
        self.selected = position

    def getListItem(self, position):
        return self.items[position]

    def setType(self, *args):
        pass


@pytest.fixture
def window(monkeypatch, tmp_path):
    home, builtins = {}, []

    class WindowXML(object):
        def __init__(self, *args):
            self.controls, self.props, self.focused = {}, {}, 4100

        def getControl(self, control_id):
            return self.controls.setdefault(control_id, Control())

        def setProperty(self, key, value):
            self.props[key] = value

        def clearProperty(self, key):
            self.props.pop(key, None)

        def getProperty(self, key):
            return self.props.get(key, "")

        def getFocusId(self):
            return self.focused

        def setFocusId(self, control_id):
            self.focused = control_id

    class Window(object):
        def __init__(self, window_id=0):
            pass

        def setProperty(self, key, value):
            home[key] = value

        def getProperty(self, key):
            return home.get(key, "")

        def clearProperty(self, key):
            home.pop(key, None)

    def module(name, **attributes):
        made = types.ModuleType(name)
        made.__dict__.update(attributes)
        monkeypatch.setitem(sys.modules, name, made)
    module("xbmc", LOGDEBUG=0, LOGINFO=1, LOGWARNING=2, LOGERROR=3, log=lambda message, level=1: None,
           executebuiltin=lambda command, wait=False: builtins.append(command), getCondVisibility=lambda c: False,
           getInfoLabel=lambda label: home.get(label[len("Window(Home).Property("):-1], "")
           if label.lower().startswith("window(home).property(") else "", sleep=lambda ms: None, Monitor=object,
           Keyboard=object)
    module("xbmcgui", WindowXML=WindowXML, Window=Window, ListItem=Item, getCurrentWindowId=lambda: 13000)
    module("xbmcaddon", Addon=lambda addon_id=None: types.SimpleNamespace(
        getSetting=lambda key: "", getSettingBool=lambda key: False, getLocalizedString=lambda number: "",
        getAddonInfo=lambda key: ""))
    module("xbmcvfs", translatePath=lambda path: str(tmp_path) + "/")
    monkeypatch.syspath_prepend(str(PLUGIN))
    for name in ("resources.lib.searchwindow", "resources.lib.askai", "resources.lib.onservices",
                 "resources.lib.nolock", "resources.lib", "resources"):
        monkeypatch.delitem(sys.modules, name, raising=False)
    searchwindow = importlib.import_module("resources.lib.searchwindow")
    return types.SimpleNamespace(module=searchwindow, home=home, builtins=builtins)


def item(item_id, name, year, kind="Movie", tmdb_id=None):
    return {"Id": item_id, "Type": kind, "Name": name, "ProductionYear": year, "ImageTags": {"Primary": "t"},
            "UserData": {}, "ProviderIds": {"Tmdb": tmdb_id} if tmdb_id else {}}


def entry(tmdb_id, title, year, kind="Movie", service="netflix"):
    return {"kind": kind, "tmdb": str(tmdb_id), "title": title, "year": year, "poster": "/p{}.jpg".format(tmdb_id),
            "genres": ["Comedia"], "rating": 7.0, "votes": 100, "service": service, "offer": "flatrate",
            "logo": "/logo-{}.png".format(service)}


class Spanish(object):
    here = "{count} aquí"
    services = "{count} en tus servicios"
    full = "{count}+"
    separator = " · "


class Count(search.Texts):
    movies_count = "{count} películas"
    one_movie = "1 película"
    shows_count = "{count} series"
    one_show = "1 serie"


class Finder(object):
    """The searches' work: the library's titles at once, the services' when released (gate)."""

    def __init__(self, films, shows, services_found):
        self.api = types.SimpleNamespace(image_url=lambda item_id, kind, tag=None, **size: "http://s/" + item_id)
        self.tmdb_key = ""
        self.services = types.SimpleNamespace(active=lambda: True, load=lambda: True, searched=lambda text: None)
        self.films, self.shows, self.found = films, shows, services_found
        self.gate, self.shown = threading.Event(), None
        self.completions, self.completed = {}, []  # the suggestions' answers by term, and the terms asked

    def hidden(self):
        return set()

    def search_pool(self):
        return None, "none"

    def suggestions_index(self):
        return None

    def suggestions(self, term):
        self.completed.append(term)
        return self.completions.get(term, [])

    def tasks(self, term, current=None, shown=None):
        self.shown = shown

        def services():
            self.gate.wait(5)
            return self.found
        return {"movies": lambda: self.films, "shows": lambda: self.shows, "services": services}


def opened(window, finder):
    from kodyfin import aisearch, people, present
    texts = present.Texts()
    texts.movie, texts.show = "Película", "Serie"
    made = window.module.SearchWindow("x", "path", "default", "1080i")
    made.start(finder, texts, people.Texts(), Count(), "Sin resultados para «{term}»", aisearch.Texts(), Spanish())
    made.query.replace("verano")
    return made


def searched(made, term="verano"):
    """A search sent as the window sends one, through its pacer (generation and all)."""
    made.pacer.typed(term, 0.0, at_once=True)
    made.send(made.pacer.due(0.0))


def until(made, condition):
    for _ in range(500):
        made.collect()
        if condition():
            return
        threading.Event().wait(0.01)
    raise AssertionError("never came")


def test_the_librarys_titles_first_then_the_services_with_captions_and_the_note(window):
    finder = Finder([(item("a1", "Un verano en Cádiz", 2021), True), (item("a2", "Los veranos de Olga", 2019), False)],
                    [(item("s1", "Veranos de radio", 2020, "Series"), False)],
                    [entry(900001, "El último verano", 2024), entry(900002, "Verano infinito", 2024, "Series", "disney")])
    made = opened(window, finder)
    searched(made)
    until(made, lambda: made.got.get("_titles"))
    films = made.getControl(810)
    assert [one.label for one in films.items] == ["Un verano en Cádiz", "Los veranos de Olga"]
    assert [one.getProperty("caption") for one in films.items] == ["2021", "2019"]
    assert finder.shown.is_set()  # where to watch may be asked now
    assert "kodyfin.search.note810" not in made.props  # the library's alone: no note
    finder.gate.set()
    until(made, lambda: made.run is None)
    assert [one.label for one in films.items] == ["Un verano en Cádiz", "Los veranos de Olga", "El último verano"]
    theirs = films.items[-1]
    assert theirs.props["kind"] == "elsewhere" and theirs.props["source"] == "service"
    assert theirs.props["caption"] == "2024 · Netflix" and theirs.props["id"] == "Movie:900001"
    assert theirs.props["logo"] == providers.logo_url("/logo-netflix.png")
    assert theirs.art["poster"].endswith("/w342/p900001.jpg")
    assert made.getControl(820).items[-1].props["caption"] == "2024 · Disney+"
    assert made.props["kodyfin.search.note810"] == "2 aquí · 1 en tus servicios"
    assert made.props["kodyfin.search.note820"] == "1 aquí · 1 en tus servicios"
    assert made.props["kodyfin.search.count"] == "3 películas · 2 series"


def test_a_title_the_librarys_answer_has_never_comes_again_from_a_service(window):
    finder = Finder([(item("a1", "Otra cosa", 2024, tmdb_id="900001"), False)], [], [entry(900001, "El último verano", 2024)])
    finder.gate.set()
    made = opened(window, finder)
    searched(made)
    until(made, lambda: made.run is None)
    assert [one.label for one in made.getControl(810).items] == ["Otra cosa"]
    assert "kodyfin.search.note810" not in made.props


def test_a_row_the_user_is_moving_along_keeps_its_place_as_the_services_come(window):
    finder = Finder([(item("a{}".format(n), "Verano {}".format(n), 2020), False) for n in range(6)], [],
                    [entry(900001, "El último verano", 2024)])
    made = opened(window, finder)
    searched(made)
    until(made, lambda: made.got.get("_titles"))
    films = made.getControl(810)
    made.focused, films.selected = 810, 3
    finder.gate.set()
    until(made, lambda: made.run is None)
    assert films.size() == 7 and films.selected == 3


def test_one_put_aside_leaves_the_rows_at_once(window):
    finder = Finder([(item("a1", "Un verano en Cádiz", 2021), False)], [],
                    [entry(900001, "El último verano", 2024), entry(900002, "Verano en rojo", 2022, service="prime")])
    finder.gate.set()
    made = opened(window, finder)
    searched(made)
    until(made, lambda: made.run is None)
    made.look_aside()  # the window notes the marks as they are
    films = made.getControl(810)
    made.focused, films.selected = 810, 2
    window.home["kodyfin.putasidekey"] = "Movie:900002|1796000000.000"
    made.look_aside()
    assert [one.label for one in films.items] == ["Un verano en Cádiz", "El último verano"]
    assert films.selected == 1  # the title after it, or the last
    assert made.props["kodyfin.search.note810"] == "1 aquí · 1 en tus servicios"
    assert made.props["kodyfin.search.count"] == "2 películas"


def test_ok_on_a_title_of_the_users_services_opens_its_dialog(window):
    finder = Finder([], [], [entry(900001, "El último verano", 2024)])
    finder.gate.set()
    made = opened(window, finder)
    searched(made)
    until(made, lambda: made.run is None)
    films = made.getControl(810)
    assert films.size() == 1 and made.props["kodyfin.search.note810"] == "1 en tus servicios"
    made.onClick(810)
    assert window.builtins[-1].startswith("RunPlugin(plugin://plugin.video.kodyfin/?action=missing&kind=Movie&tmdb=900001")
    assert "title=El+%C3%BAltimo+verano" in window.builtins[-1] and "year=2024" in window.builtins[-1]


def test_the_ai_row_shows_the_services_picks_after_the_servers_with_their_reasons(window):
    from kodyfin import aisearch
    from resources.lib import askai
    finder = Finder([], [], [])
    made = opened(window, finder)
    found = entry(900003, "Verano en rojo", 2022, service="prime")
    answer = askai.Answer(askai.FOUND, [item("a1", "Un verano en Cádiz", 2021)],
                          {"a1": "Comedia de playa", "Movie:900003": "Un chiringuito y una herencia"},
                          aisearch.Outcome(aisearch.MOOD, [], [], []), [], [found])
    made.ai_shown = ("algo de verano para reír", answer)
    made.ai_row_title = "Para «algo de verano para reír»"
    made.place_ai()
    row = made.getControl(850)
    assert [one.label for one in row.items] == ["Un verano en Cádiz", "Verano en rojo"]
    assert row.items[1].props["reason"] == "Un chiringuito y una herencia" and row.items[1].props["source"] == "service"
    # One put aside meanwhile is not shown again with the answer kept
    made.put_aside.add("Movie:900003")
    made.place_ai()
    assert [one.label for one in row.items] == ["Un verano en Cádiz"]


def test_a_note_is_set_only_when_it_changes(window):
    """A Python window's property takes Kodi's GUI lock: the notes go out only when they change."""
    finder = Finder([(item("a1", "Un verano en Cádiz", 2021), False)], [], [entry(900001, "El último verano", 2024)])
    finder.gate.set()
    made = opened(window, finder)
    searched(made)
    until(made, lambda: made.run is None)
    calls = []
    made.setProperty = lambda key, value: calls.append(key)
    made.clearProperty = lambda key: calls.append(key)
    made.show_notes()
    assert calls == []


class Action(object):
    def __init__(self, action_id):
        self.action_id = action_id

    def getId(self):
        return self.action_id


def test_borrar_todo_and_a_long_press_of_borrar_empty_the_query_as_deleting_it_does(window):
    finder = Finder([(item("a1", "Un verano en Cádiz", 2021), False)], [], [])
    finder.gate.set()
    made = opened(window, finder)
    made.typed(True)  # "verano" on show
    searched(made)
    until(made, lambda: made.run is None)
    assert made.getControl(810).size() == 1
    made.focused = 404  # Borrar todo, with the mic (Android)
    made.onAction(Action(window.module.SELECT))
    assert made.query.text == "" and made.getControl(810).size() == 0  # the rows go, Top 10 instead
    assert made.focused == 404  # the focus stays on the key
    made.query.replace("algo de verano para reír")
    made.focused = 413  # Borrar, without the mic: a long press of OK
    made.onAction(Action(window.module.CONTEXT_MENU))
    assert made.query.text == ""
    made.query.replace("verano")
    made.onAction(Action(window.module.SELECT))  # a short press takes one letter
    assert made.query.text == "veran"


def test_opened_from_the_rail_the_focus_comes_in_to_the_keyboard(window):
    # The user, 1 December 2026: "ir a buscar, el foco tiene que ir a la barra de búsqueda". The skin's
    # onload put it on the rail's icon from the first frame; onInit moves it to "a", as Buscar opens
    made = opened(window, Finder([], [], []))
    made.fresh = False  # not emptied first (a window brought back): the rail's opening alone moves the focus
    window.home["kodyfin.rail.stay"] = "search"
    made.focused = window.module.RAIL_BUSCAR
    made.onInit()
    assert made.focused == window.module.FIRST_KEY
    assert "ClearProperty(kodyfin.rail.stay,home)" in window.builtins
    # Back from a page (no stay): Kodi put the focus back where it was, and Buscar leaves it there
    window.home.pop("kodyfin.rail.stay")
    made.focused = 810
    made.onInit()
    assert made.focused == 810


# ----- Más ideas and Inicio's ¿Qué vemos? (spec: ¿Qué vemos?) ----------------------------------------------

class MoreAsker(object):
    """askai.Asker's stand-in for Más ideas: what more() was asked, and the answer state() then gives."""

    def __init__(self, answer):
        self.asked, self.answer = [], answer

    def keys_of(self, items):
        return {"Movie:k:" + item["Id"] for item in items}

    def more(self, request, round_, shown, shown_outside, key, model):
        self.asked.append((request, round_, set(shown), set(shown_outside)))
        return request + "\n#" + str(round_)

    def state(self, text):
        return None, self.answer


def test_mas_ideas_asks_once_more_without_the_rows_titles_and_keeps_jellyfin_first(window, monkeypatch):
    from kodyfin import aisearch
    from resources.lib import askai
    made = opened(window, Finder([], [], []))
    made.ai_key = "key"
    made.strings.update({31141: "Más ideas", 31142: "Otras doce, sin repetir", 31143: "Buscando más…"})
    monkeypatch.setattr(askai, "available", lambda addon=None: ("key", ""))
    mood = aisearch.Outcome(aisearch.MOOD, [], [], [])
    first = askai.Answer(askai.FOUND, [item("a1", "Un verano en Cádiz", 2021)], {"a1": "Comedia de playa"}, mood, [],
                         [entry(900003, "Verano en rojo", 2022, service="prime")])
    made.ai_shown = ("algo de verano para reír", first)
    made.ai_row_title = "Para «algo de verano para reír»"
    made.place_ai()
    row = made.getControl(850)
    assert [one.label for one in row.items] == ["Un verano en Cádiz", "Verano en rojo", "Más ideas"]
    assert row.items[2].props["kind"] == "more" and row.items[2].props["reason"] == "Otras doce, sin repetir"
    more = askai.Answer(askai.FOUND, [item("a2", "La playa de los lunes", 2019), item("a1", "Un verano en Cádiz", 2021)],
                        {"a2": "Dos hermanas y un bar"}, mood, [], [entry(900004, "Agosto", 2023)])
    made.asker = MoreAsker(more)
    row.selected = 2
    made.onClick(850)  # OK on Más ideas asks, and opens nothing
    assert made.asker.asked == [("algo de verano para reír", 1, {"Movie:k:a1"}, {"Movie:900003"})]
    assert row.items[2].props["reason"] == "Buscando más…" and row.selected == 2
    made.ai_tick()
    assert [one.label for one in row.items] == ["Un verano en Cádiz", "La playa de los lunes", "Verano en rojo",
                                                "Agosto", "Más ideas"]
    assert row.selected == 1 and row.items[4].props["reason"] == "Otras doce, sin repetir"
    assert not [command for command in window.builtins if "ActivateWindow" in command]


class Keyboard(object):
    """xbmc.Keyboard's stand-in: its heading and the voice dialog's hint noted, then cancelled."""
    headings, hints, home = [], [], {}

    def __init__(self, text, heading):
        Keyboard.headings.append(heading)
        Keyboard.hints.append((Keyboard.home.get("kodyfin.keyboard.ai"), Keyboard.home.get("kodyfin.keyboard.voice")))

    def doModal(self):
        pass

    def isConfirmed(self):
        return False


def test_inicio_s_quevemos_opens_buscar_listening_and_a_cancel_goes_back(window, monkeypatch):
    import time
    made = opened(window, Finder([], [], []))
    made.query.replace("")
    made.strings[31140] = "¿Qué te apetece ver?"
    from resources.lib import askai
    monkeypatch.setattr(askai, "available", lambda addon=None: ("key", ""))  # reset() reads the key again
    closed = []
    monkeypatch.setattr(made, "close", lambda: closed.append(True), raising=False)
    monkeypatch.setattr(window.module.nolock, "holds", lambda condition: False)  # not Android: the keys
    monkeypatch.setattr(window.module.nolock, "each", lambda *conditions: [True, False])
    monkeypatch.setattr(window.module.xbmc, "Keyboard", Keyboard, raising=False)
    Keyboard.home = window.home
    window.module.HOME.setProperty("kodyfin.search.listen", "true")
    made.onInit()
    assert "kodyfin.search.listen" not in window.home
    deadline = time.monotonic() + 2
    while made.listening and time.monotonic() < deadline:
        time.sleep(0.01)
    # ¿Qué vemos?'s heading and example hint; off Android the dialog's keys, not its voice mode
    assert Keyboard.headings[-1] == "¿Qué te apetece ver?" and Keyboard.hints[-1] == ("quevemos", None)
    assert made.tick() and closed == [True]  # cancelled with nothing asked: back to Inicio, on the pill


# ----- the suggestions under the keys (kodyfin.suggest) ----------------------------------------------

def profile(monkeypatch, tmp_path):
    """The plugin's profile in tmp_path, as Kodi translates special://profile: the recent searches' file."""
    monkeypatch.setattr(sys.modules["xbmcvfs"], "translatePath",
                        lambda path: path.replace("special://profile/addon_data/plugin.video.kodyfin/", str(tmp_path) + "/"))
    return tmp_path / "searches.json"


def column(made):
    return [(one.label, one.props["kind"]) for one in made.getControl(890).items]


def test_with_the_field_empty_the_column_shows_the_recent_searches(window, monkeypatch, tmp_path):
    import json
    profile(monkeypatch, tmp_path).write_text(json.dumps(["Faro azul", "algo de miedo cortito"]), encoding="utf-8")
    made = opened(window, Finder([], [], []))
    made.reset()
    assert column(made) == [("Faro azul", "recent"), ("algo de miedo cortito", "recent")]
    assert made.props["kodyfin.search.suggestkind"] == "recent"
    made.setFocusId(890)
    made.show_suggestions([])  # the column gone under the focus: the key takes it
    assert made.getFocusId() == 4100 and "kodyfin.search.suggestkind" not in made.props


def test_a_search_brings_its_completions_and_ok_on_one_searches_it_keeping_the_column(window, monkeypatch, tmp_path):
    import json
    import time
    from kodyfin import suggest
    kept = profile(monkeypatch, tmp_path)
    finder = Finder([], [], [])
    finder.gate.set()
    finder.completions = {"far": [suggest.Suggestion("Faro azul", "title"), suggest.Suggestion("Fara Lupe", "person")]}
    made = opened(window, finder)
    made.strings[31260] = "Persona"
    searched(made, "far")
    until(made, lambda: made.run is None)
    assert column(made) == [("Faro azul", "title"), ("Fara Lupe", "person")]
    assert [one.props["note"] for one in made.getControl(890).items] == ["", "Persona"]
    assert made.props["kodyfin.search.suggestkind"] == "typed"
    binds = made.getControl(890).binds
    # OK on the first: the field takes it and its search goes out at once, the column staying as it is
    made.setFocusId(890)
    made.onClick(890)
    assert made.query.text == "Faro azul" and made.props["kodyfin.search.query"] == "Faro azul"
    made.send(made.pacer.due(time.monotonic()))
    until(made, lambda: made.run is None)
    assert finder.completed == ["far"] and made.getControl(890).binds == binds and made.getFocusId() == 890
    assert json.loads(kept.read_text(encoding="utf-8")) == ["Faro azul"]
    # The next key: the column follows the text again
    made.key(0)
    made.send(made.pacer.due(time.monotonic() + 1))
    until(made, lambda: made.run is None)
    assert finder.completed == ["far", "Faro azula"]


def test_ok_on_a_genre_opens_its_grid(window):
    from kodyfin import suggest
    finder = Finder([], [], [])
    finder.gate.set()
    finder.completions = {"terr": [suggest.Suggestion("Terror", "genre", "shows")]}
    made = opened(window, finder)
    searched(made, "terr")
    until(made, lambda: made.run is None)
    made.setFocusId(890)
    made.onClick(890)
    assert window.builtins[-1].startswith(
        "ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=genre&name=Terror&kind=shows&t=")
    assert made.query.text == "verano"  # the field keeps what it had


def test_results_entered_count_as_a_search_once_and_back_goes_where_they_were_entered_from(window, monkeypatch,
                                                                                         tmp_path):
    import json
    from kodyfin import suggest
    kept = profile(monkeypatch, tmp_path)
    written = []
    real_write = suggest.write
    monkeypatch.setattr(window.module.suggest, "write", lambda path, found: (written.append(list(found)),
                                                                              real_write(path, found)))
    made = opened(window, Finder([], [], []))
    made.getControl(810).addItems([window.module.xbmcgui.ListItem("Un verano en Cádiz")])
    made.onFocus(4103)
    made.onFocus(810)
    made.onFocus(820)
    assert written == [["verano"]] and json.loads(kept.read_text(encoding="utf-8")) == ["verano"]
    made.back(810)
    assert made.getFocusId() == 4103  # entered from the keys: back to the key
    made.show_suggestions([suggest.Suggestion("Verano azul", "title")])
    made.onFocus(890)
    made.onFocus(810)
    made.back(810)
    assert made.getFocusId() == 890  # entered from the suggestions: back to them
