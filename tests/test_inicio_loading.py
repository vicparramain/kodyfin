"""Inicio's rows load near the focus, or one at a time while nobody presses a key (Rows.xml, written by
tools/skin_assets.py rows; Timers.xml's iniciopreload and inicionear). A value that reloads a row
(kodyfin.watched, its own kodyfin.w.<list id>, kodyfin.ai) holds the row back, its path empty, until
Inicio copies the value into kodyfin.held.<list id>.<name>: at once near the focus, else a step of
the idle preload. So a reload never asks for every row at once.

The tests run Rows.xml's own expressions and variables with a small reader of Kodi's conditions:
a frame works out every row's path, as Kodi does, and a row whose path changes to something loads."""

import re
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i"
ROOT = ET.parse(SKIN / "Rows.xml").getroot()
EXPRESSIONS = {e.get("name"): e.text for e in ROOT.iter("expression")}
VARIABLES = {v.get("name"): [(value.get("condition"), value.text or "") for value in v.findall("value")]
             for v in ROOT.iter("variable")}
ROWS = [int(v[len("InicioRow"):]) for v in VARIABLES if v.startswith("InicioRow")]
CAROUSEL, CONTINUE, LIBRARIES = 5050, 5000, 5900


class Inicio:
    """Home's state as the conditions read it: window properties, skin bools, the lists."""

    def __init__(self, libraries=4, hidden=()):
        self.props = {}
        self.settings = {"kodyfin.hiderow." + name for name in hidden}
        self.items = {}
        self.loading = set()
        self.paths = {}
        self.loads = []  # list ids in the order they asked for items
        self.tiles = ["plugin://lib/{}".format(j) for j in range(libraries)]
        self.carousel = None  # the seconds Timers.xml's carousel has counted, None while it stands
        self.skin = 60.0  # Timers.xml's inicioskin

    # ----- Kodi's conditions -----

    def label(self, info):
        info = info.strip()
        found = re.fullmatch(r"Window\(Home\)\.Property\((.+)\)", info)
        if found:
            return self.props.get(found.group(1).lower(), "")
        found = re.fullmatch(r"Container\((\d+)\)\.NumItems", info)
        if found:
            return str(self.items.get(int(found.group(1)), 0))
        found = re.fullmatch(r"Container\(5900\)\.ListItemAbsolute\((\d+)\)\.Property\(rowpath\)", info)
        if found:
            j = int(found.group(1))
            return self.tiles[j] if self.items.get(LIBRARIES) and j < len(self.tiles) else ""
        if info == "Skin.TimerElapsedSecs(carousel)":
            return str(self.carousel or 0)
        if info == "Skin.TimerElapsedSecs(inicioskin)":  # seconds since Home first showed after the skin loaded
            return str(self.skin)
        raise ValueError("unknown info " + info)

    def number(self, text):
        """An integer, or an infolabel read as Kodi does: its leading digits (a timer's 7.4 is 7)."""
        text = text.strip()
        if re.fullmatch(r"-?\d+", text):
            return int(text)
        digits = re.match(r"-?\d*", self.label(text)).group(0)
        return int(digits) if digits not in ("", "-") else 0

    def atom(self, text):
        text = text.strip()
        found = re.fullmatch(r"Container\((\d+)\)\.IsUpdating", text)
        if found:
            return int(found.group(1)) in self.loading
        name, inside = re.fullmatch(r"([\w.]+)\((.*)\)", text, re.S).groups()
        args = split_args(inside)
        if name == "Skin.HasSetting":
            return args[0] in self.settings
        if name == "Skin.TimerIsRunning" and args == ["carousel"]:
            return self.carousel is not None
        if name == "System.IdleTime":  # nobody presses a key here
            return True
        if name == "String.IsEmpty":
            return self.label(args[0]) == ""
        if name == "String.IsEqual":
            return self.label(args[0]).lower() == self.label(args[1]).lower()
        if name == "Integer.IsGreaterOrEqual":
            return self.number(args[0]) >= self.number(args[1])
        if name == "Integer.IsGreater":
            return self.number(args[0]) > self.number(args[1])
        if name == "Integer.IsEqual":
            return self.number(args[0]) == self.number(args[1])
        raise ValueError("unknown condition " + text)

    def holds(self, condition):
        return Condition(expand(condition), self).value()

    def resolve(self, text):
        """A label with $INFO[...] in it, as Kodi gives it."""
        return re.sub(r"\$INFO\[([^\]]+)\]", lambda m: self.label(m.group(1)), text.replace("&amp;", "&"))

    def variable(self, name):
        for condition, value in VARIABLES[name]:
            if condition is None or self.holds(condition):
                return self.resolve(value)
        return ""

    # ----- Kodi's frame and the timers -----

    def frame(self):
        """Every row works out its path; one that changed to something starts loading (Kodi keeps a
        row's items, and asks for nothing, while its path is empty)."""
        for list_id in ROWS:
            path = self.variable("InicioRow{}".format(list_id))
            if path != self.paths.get(list_id, "") and path:
                self.loading.add(list_id)
                self.loads.append(list_id)
            self.paths[list_id] = path

    def finish(self, counts=None):
        """The rows loading get their items (5 each, or as counts says)."""
        for list_id in sorted(self.loading):
            self.items[list_id] = (counts or {}).get(list_id, 5)
        self.loading.clear()

    def set_property(self, args):
        key, value = args.split(",", 1)
        self.props[key.lower()] = value

    def near_copies(self):
        """inicionear: a value a step while a row near the focus waits for one."""
        steps = 0
        while self.holds(EXPRESSIONS["InicioNearHeld"]):
            self.set_property(self.variable("InicioNearCopy"))
            self.frame()
            steps += 1
            assert steps < 200
        return steps

    def preload(self):
        """iniciopreload with nobody pressing a key: a step whenever nothing loads, each row loading
        alone. The rows each step started."""
        started = []
        for _ in range(400):
            self.near_copies()
            if self.loading:
                started.append(sorted(self.loading))
                self.finish()
                continue
            if not self.holds(EXPRESSIONS["InicioPreloadDue"]):
                return started
            self.set_property(self.variable("InicioPreloadStep"))
            self.frame()
        raise AssertionError("the preload never ended")

    def focus(self, k):
        """The focus on row k (by index), as the rows' onfocus sets it."""
        self.props["kodyfin.home.row"] = str(k)
        if int(self.props.get("kodyfin.home.reach") or 0) < k:
            self.props["kodyfin.home.reach"] = str(k)
        self.frame()
        self.near_copies()


def split_args(text):
    args, depth, current = [], 0, ""
    for char in text:
        if char == "," and depth == 0:
            args.append(current)
            current = ""
            continue
        depth += {"(": 1, ")": -1}.get(char, 0)
        current += char
    return args + [current]


def expand(condition):
    while "$EXP[" in condition:
        condition = re.sub(r"\$EXP\[(\w+)\]", lambda m: "[" + EXPRESSIONS[m.group(1)] + "]", condition)
    return condition


class Condition:
    """Kodi's boolean syntax: ! before + before |, square brackets to group."""

    def __init__(self, text, inicio):
        self.tokens, self.inicio, self.at = tokens(text), inicio, 0

    def value(self):
        result = self.either()
        assert self.at == len(self.tokens), self.tokens[self.at:]
        return result

    def either(self):
        result = self.both()
        while self.peek() == "|":
            self.at += 1
            right = self.both()
            result = result or right
        return result

    def both(self):
        result = self.single()
        while self.peek() == "+":
            self.at += 1
            right = self.single()
            result = result and right
        return result

    def single(self):
        token = self.tokens[self.at]
        self.at += 1
        if token == "!":
            return not self.single()
        if token == "[":
            result = self.either()
            assert self.tokens[self.at] == "]"
            self.at += 1
            return result
        return self.inicio.atom(token)

    def peek(self):
        return self.tokens[self.at] if self.at < len(self.tokens) else None


def tokens(text):
    out, depth, current = [], 0, ""
    for char in text:
        if depth == 0 and char in "[]!+|":
            if current.strip():
                out.append(current.strip())
            current = ""
            out.append(char)
            continue
        depth += {"(": 1, ")": -1}.get(char, 0)
        current += char
    if current.strip():
        out.append(current.strip())
    return out


def order():
    """Inicio's rows top to bottom, as the preload opens them (InicioPreloadStep)."""
    opened = [int(value.split(",")[1]) for _, value in VARIABLES["InicioPreloadStep"]
              if value.startswith("kodyfin.home.preload,")]
    return opened


def started_inicio(**kwargs):
    inicio = Inicio(**kwargs)
    inicio.frame()
    return inicio


def test_inicio_opens_with_the_first_rows_and_the_rest_wait():
    inicio = started_inicio()
    assert inicio.loads == [5300, 5350, 5400, 5360]  # Seguir viendo and the carousel have no conditions
    assert all(not inicio.paths[list_id] for list_id in ROWS if list_id not in inicio.loads)


def test_while_idle_the_rows_load_one_at_a_time_top_to_bottom_each_once():
    inicio = started_inicio()
    inicio.finish()
    steps = inicio.preload()
    assert all(len(step) == 1 for step in steps)
    loaded = [step[0] for step in steps]
    assert loaded == [5500, 5100, 5200, 5370, 5600, 5700, 5380, 5800, 5900, 6000, 6001, 6002, 6003]
    assert len(inicio.loads) == len(set(inicio.loads))
    # the libraries Bibliotecas lists, no more: the other library rows ask for nothing
    assert all(not inicio.paths[6000 + j] for j in range(4, 16))
    assert order() == sorted(order())


def test_a_row_hidden_in_ajustes_is_passed_over_and_asks_for_nothing():
    inicio = started_inicio(hidden=("recommended", "themes"))
    inicio.finish()
    loaded = [step[0] for step in inicio.preload()]
    assert 5500 not in loaded and 5370 not in loaded and 5380 not in loaded
    assert 5360 not in inicio.loads
    assert 5100 in loaded and 5800 in loaded


def test_the_focus_still_loads_the_rows_ahead_of_it_at_once():
    inicio = started_inicio()
    inicio.finish()
    inicio.focus(1)
    assert sorted(inicio.loading) == [5500]  # four rows ahead, as before
    inicio.finish()
    inicio.focus(3)
    assert sorted(inicio.loading) == [5100, 5200]


@pytest.fixture
def loaded_inicio():
    inicio = started_inicio()
    inicio.finish()
    inicio.preload()
    inicio.loads.clear()
    return inicio


def test_after_a_reload_of_every_row_only_those_near_the_focus_load_at_once(loaded_inicio):
    inicio = loaded_inicio
    inicio.focus(0)
    inicio.props["kodyfin.watched"] = "1733000000"
    inicio.frame()
    assert inicio.loads == []  # held back: their paths are empty, what they show stays
    inicio.near_copies()
    assert inicio.loads == [5300, 5350, 5400, 5360]  # the rows near the carousel, top to bottom
    assert inicio.items[5800] == 5 and not inicio.paths[5800]
    inicio.finish()
    steps = inicio.preload()
    assert all(len(step) == 1 for step in steps)
    assert [step[0] for step in steps] == [5500, 5100, 5200, 5370, 5700, 5380, 5800, 6000, 6001, 6002, 6003]
    assert len(inicio.loads) == len(set(inicio.loads))  # each once, Explorar por género and Bibliotecas not at all


def test_a_title_watched_reloads_a_far_row_only_when_idle_and_a_near_one_at_once(loaded_inicio):
    inicio = loaded_inicio
    inicio.focus(6)  # Novedades en series: rows 5 to 10 are near
    inicio.props["kodyfin.w.5100"] = "12:00:01"  # near: Novedades en pelis
    inicio.props["kodyfin.w.6002"] = "12:00:01"  # far: a library row
    inicio.frame()
    inicio.near_copies()
    assert inicio.loads == [5100]
    inicio.finish()
    assert [step[0] for step in inicio.preload()] == [6002]


def test_the_ai_answer_reloads_its_rows_the_same_way(loaded_inicio):
    inicio = loaded_inicio
    inicio.focus(0)
    inicio.props["kodyfin.ai"] = "1733000123"
    inicio.frame()
    inicio.near_copies()
    assert sorted(inicio.loads) == [5350, 5360]  # Elegidas para ti and the first themed row, near
    inicio.finish()
    assert [step[0] for step in inicio.preload()] == [5370, 5380]


def test_a_row_reached_after_a_reload_loads_once_with_the_new_values():
    inicio = started_inicio()
    inicio.finish()
    inicio.props["kodyfin.watched"] = "1733000000"  # before the preload or the focus got further
    inicio.frame()
    inicio.near_copies()
    inicio.finish()
    inicio.loads.clear()
    inicio.focus(1)  # opens Recomendado para ti (row 5) as the focus comes near
    assert inicio.loads == [5500]
    assert "w=1733000000&" in inicio.paths[5500]


def test_down_over_rows_with_nothing_still_loads_the_rows_after_them_after_a_reload():
    """Rows 5 to 8 came back empty and fold; Down from row 4 passes over them, each passed row's own
    Down pushing kodyfin.home.reach further: the rows it opens load at once, as before, though a
    reload came before any of them had loaded, so the next Down lands on one."""
    inicio = started_inicio()
    inicio.finish()
    inicio.props["kodyfin.watched"] = "1733000000"
    inicio.frame()
    inicio.near_copies()
    inicio.finish()
    inicio.focus(4)
    inicio.finish({list_id: 0 for list_id in (5500, 5100, 5200, 5370)})
    inicio.loads.clear()
    inicio.props["kodyfin.home.reach"] = "9"  # Down passed over rows 5 to 8
    inicio.frame()
    inicio.near_copies()
    assert sorted(inicio.loads) == [5380, 5600, 5700, 5800, 5900]  # rows 9 to 13, nothing held


def test_no_row_starts_loading_as_the_carousel_fades():
    inicio = started_inicio()
    inicio.finish()
    assert inicio.holds(EXPRESSIONS["InicioPreloadDue"])
    inicio.carousel = 7.4  # a fade due within the second (8 s on the pick, 9 s with no key)
    assert not inicio.holds(EXPRESSIONS["InicioPreloadDue"])
    inicio.carousel = None
    inicio.props["kodyfin.car.fade"] = "1"  # the fade under way
    assert not inicio.holds(EXPRESSIONS["InicioPreloadDue"])
    inicio.props["kodyfin.car.fade"] = ""
    inicio.loading.add(5050)  # the carousel's picks, or any row, loading
    assert not inicio.holds(EXPRESSIONS["InicioPreloadDue"])
    timers = (SKIN / "Timers.xml").read_text(encoding="utf-8")
    assert "System.IdleTime(9) + !Control.IsVisible(5093)" in timers  # the fade waits for a row loading


def test_after_a_skin_reload_only_the_first_rows_ask_until_the_marks_are_cleared():
    """A reload keeps Home's properties (every row opened, here) but empties its lists: in the first
    second only the first rows ask, inicioskin clears the marks meanwhile, then the preload goes on."""
    inicio = started_inicio()
    inicio.finish()
    inicio.preload()
    reloaded = Inicio()
    reloaded.props = dict(inicio.props)
    reloaded.skin = 0.3
    reloaded.frame()
    assert reloaded.loads == [5300, 5350, 5400, 5360]
    assert int(reloaded.props["kodyfin.home.preload"]) > 10  # the marks are still there, yet nothing more asked
    reloaded.props["kodyfin.home.preload"] = reloaded.props["kodyfin.home.reach"] = ""  # inicioskin's start
    reloaded.skin = 1.2
    reloaded.frame()
    assert reloaded.loads == [5300, 5350, 5400, 5360]
    reloaded.finish()
    assert all(len(step) == 1 for step in reloaded.preload())


def test_the_timers_read_homes_controls_and_copy_with_the_variables():
    timers = (SKIN / "Timers.xml").read_text(encoding="utf-8")
    home = (SKIN / "Home.xml").read_text(encoding="utf-8")
    assert "<include>InicioLoad</include>" in home
    load = next(include for include in ROOT.iter("include") if include.get("name") == "InicioLoad")
    shown = {control.get("id"): control.findtext("visible") for control in load.iter("control")}
    assert shown == {"5093": "$EXP[InicioLoading]", "5094": "$EXP[InicioNearHeld]", "5095": "$EXP[InicioPreloadDue]"}
    for control_id in shown:
        assert "Control.IsVisible({})".format(control_id) in timers
    assert "SetProperty($VAR[InicioPreloadStep],home)" in timers
    assert "SetProperty($VAR[InicioNearCopy],home)" in timers
    assert "<name>inicioskin</name>" in timers and "ClearProperty(kodyfin.home.preload,home)" in timers
    for name in ("InicioNearCopy", "InicioPreloadStep"):
        assert VARIABLES[name][-1] == (None, "kodyfin.home.none,")  # nothing to do: a harmless copy
