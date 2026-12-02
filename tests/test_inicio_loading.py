"""Inicio's rows load near the focus, or one at a time while nobody presses a key (Rows.xml and
Timers.xml's generated part, written by tools/skin_assets.py rows). A row's path carries copies of
what reloads it (kodyfin.held.<list id>.<name> for kodyfin.watched, its own kodyfin.w.<list id>,
kodyfin.ai): a new value reloads it only once Timers.xml copies it over, at once near the focus
(inicionear), else a step of the idle preload (iniciopreload). So a reload never asks for every row
at once, and nothing of it is read every frame.

The tests run the skin's own conditions, variables, timers and actions on a small model of Kodi:
frames 50 ms apart in which every list works out its path (one that changes to something starts
loading), the timers read every half second in name order, as CSkinTimerManager does, a timer's or a
control's actions checking all their conditions before the first one runs, and a condition's value
kept for the rest of the frame, as Kodi's InfoBools are."""

import functools
import re
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

SKIN = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i"
ROOT = ET.parse(SKIN / "Rows.xml").getroot()
EXPRESSIONS = {e.get("name"): e.text for e in ROOT.iter("expression")}
VARIABLES = {v.get("name"): [(value.get("condition"), value.text or "") for value in v.findall("value")]
             for v in ROOT.iter("variable")}
INCLUDES = {i.get("name"): i for i in ROOT.iter("include") if i.get("name")}
LISTS = [c for c in INCLUDES["InicioRows"].iter("control") if c.get("type") == "fixedlist"]
ORDER = [int(c.get("id")) for c in LISTS]  # Inicio's rows, top to bottom
CONTROLS = {int(c.get("id")): c for c in LISTS}
TIMERS_XML = (SKIN / "Timers.xml").read_text(encoding="utf-8")
TIMERS = {t.findtext("name"): t for t in ET.fromstring(TIMERS_XML).iter("timer")}
SIMULATED = ("inicionear", "iniciopreload", "inicioskin")
# Aplicaciones (the apps row, first under the carousel) asks no server and is never held
CAROUSEL, APPS, CONTINUE, LIBRARIES = 5050, 5020, 5000, 5900
# YouTube's row, under Seguir viendo: a file, but never asked on Inicio's load (INICIO_WAITS)
YOUTUBE = 5010
# En directo's, under YouTube's: a file too, waiting as it does, a step after it (skin_assets.py's first_reach)
LIVE = 5030
PATHS = {CAROUSEL: "$VAR[CarouselPath]", **{i: CONTROLS[i].findtext("content") for i in ORDER}}
FRAME, SLOW, LOAD = 50, 500, 800  # ms: a frame, Kodi's reads of the timers, a row's plugin call


def row(k):
    return ORDER[k]


class Timer:
    def __init__(self, element):
        self.start = element.findtext("start")
        self.reset = element.find("start").get("reset") == "true"
        self.stop = element.findtext("stop")
        self.onstart = [(a.get("condition"), a.text) for a in element.findall("onstart")]
        self.onstop = [(a.get("condition"), a.text) for a in element.findall("onstop")]
        self.began = None  # when it started (ms), while it runs
        self.elapsed = 0  # ms it counted when it stopped


class Inicio:
    """Home as the skin reads it: its properties, the skin's settings, the lists, the timers."""

    def __init__(self, libraries=4, hidden=(), props=None):
        self.props = dict(props or {})
        self.settings = {"kodyfin.hiderow." + name for name in hidden}
        self.items, self.jobs, self.paths = {}, {}, {}
        self.counts = {}  # items a list gets when it loads (5 when not named)
        self.loads = []  # list ids in the order they asked for items
        self.log = []  # (time, list id, path, lists loading as it asked)
        self.tiles = ["plugin://lib/{}".format(j) for j in range(libraries)]
        self.timers = {name: Timer(TIMERS[name]) for name in SIMULATED}
        self.carousel = None  # the seconds Timers.xml's carousel has counted, None while it stands
        self.now, self.last_key, self.last_slow = 0, 0, None  # ms
        self.bools = {}  # conditions read in this frame
        self.visible = {}  # the lists worked out so far this frame (Control.IsVisible): awake_rows

    # ----- Kodi's conditions and labels -----

    def label(self, info):
        info = info.strip()
        found = re.fullmatch(r"Window(?:\(Home\))?\.Property\((.+)\)", info)
        if found:
            return self.props.get(found.group(1).lower(), "")
        found = re.fullmatch(r"Container\((\d+)\)\.NumItems", info)
        if found:
            return str(self.items.get(int(found.group(1)), 0))
        found = re.fullmatch(r"Container\(5900\)\.ListItemAbsolute\((\d+)\)\.Property\(rowpath\)", info)
        if found:
            j = int(found.group(1))
            return self.tiles[j] if self.items.get(LIBRARIES) and j < len(self.tiles) else ""
        found = re.fullmatch(r"Skin\.TimerElapsedSecs\((\w+)\)", info)
        if found:
            name = found.group(1)
            if name == "carousel":
                return str(self.carousel or 0)
            timer = self.timers[name]
            return str((self.now - timer.began if timer.began is not None else timer.elapsed) / 1000)
        raise ValueError("unknown info " + info)

    def number(self, text):
        """An integer, or an infolabel read as Kodi does: its leading digits (a timer's 7.4 is 7)."""
        text = text.strip()
        if re.fullmatch(r"-?\d+", text):
            return int(text)
        digits = re.match(r"-?\d*", self.label(text)).group(0)
        return int(digits) if digits not in ("", "-") else 0

    def text(self, value):
        """String.IsEqual's second side: an infolabel, else the text itself."""
        try:
            return self.label(value)
        except ValueError:
            return value.strip()

    def atom(self, text):
        if text not in self.bools:
            self.bools[text] = self.evaluate_atom(text)
        return self.bools[text]

    def evaluate_atom(self, text):
        found = re.fullmatch(r"Container\((\d+)\)\.IsUpdating", text)
        if found:
            return int(found.group(1)) in self.jobs
        simple = {"System.HasActiveModalDialog": False, "System.ScreenSaverActive": False, "true": True, "false": False}
        if text in simple:
            return simple[text]
        name, inside = re.fullmatch(r"([\w.]+)\((.*)\)", text, re.S).groups()
        args = split_args(inside)
        if name == "Window.IsActive":
            return args == ["home"]
        if name == "Control.IsVisible":
            return self.visible.get(int(args[0]), False)
        if name == "Skin.HasSetting":
            return args[0] in self.settings
        if name == "Skin.TimerIsRunning":
            if args == ["carousel"]:
                return self.carousel is not None
            return self.timers[args[0]].began is not None
        if name == "System.IdleTime":
            return self.now - self.last_key >= int(args[0]) * 1000
        if name == "String.IsEmpty":
            return self.label(args[0]) == ""
        if name == "String.IsEqual":
            return self.label(args[0]).lower() == self.text(args[1]).lower()
        if name == "Integer.IsGreaterOrEqual":
            return self.number(args[0]) >= self.number(args[1])
        if name == "Integer.IsGreater":
            return self.number(args[0]) > self.number(args[1])
        if name == "Integer.IsEqual":
            return self.number(args[0]) == self.number(args[1])
        raise ValueError("unknown condition " + text)

    def holds(self, condition):
        if condition not in self.bools:
            self.bools[condition] = self.evaluate(parse(condition))
        return self.bools[condition]

    def evaluate(self, node):
        kind, value = node
        if kind == "atom":
            return self.atom(value)
        if kind == "not":
            return not self.evaluate(value)
        if kind == "and":
            return all(self.evaluate(child) for child in value)
        return any(self.evaluate(child) for child in value)

    def resolve(self, text):
        """A label with $VAR[...] and $INFO[...] in it, as Kodi gives it."""
        text = re.sub(r"\$VAR\[(\w+)\]", lambda m: self.variable(m.group(1)), text)
        return re.sub(r"\$INFO\[([^\]]+)\]", lambda m: self.label(m.group(1)), text)

    def variable(self, name):
        for condition, value in VARIABLES[name]:
            if condition is None or self.holds(condition):
                return self.resolve(value)
        return ""

    # ----- actions -----

    def run(self, actions):
        """A control's or a timer's actions: Kodi checks every condition first, then runs them."""
        chosen = [action for condition, action in actions if condition is None or self.holds(condition)]
        for action in chosen:
            self.execute(self.resolve(action))

    def execute(self, action):
        found = re.fullmatch(r"(SetProperty|ClearProperty)\((.*)\)", action, re.S)
        if not found:
            return  # navigation (SetFocus, a control's id) is the model's own business
        args = found.group(2).split(",")
        if found.group(1) == "SetProperty":
            assert len(args) in (2, 3) and args[2:] in ([], ["home"]), action
            self.props[args[0].lower()] = args[1]
        else:
            self.props.pop(args[0].lower(), None)

    # ----- Kodi's frames -----

    def tick(self):
        """A frame: loads that are done deliver their items, the timers run every half second, then
        every list works out its path, and one that changed to something asks for its items (Kodi
        keeps a list's items, and asks for nothing, while its path is empty)."""
        self.bools = {}
        for list_id, done in list(self.jobs.items()):
            if done <= self.now:
                self.items[list_id] = self.counts.get(list_id, len(self.tiles) if list_id == LIBRARIES else 5)
                del self.jobs[list_id]
        if self.last_slow is None or self.now - self.last_slow >= SLOW:
            self.last_slow = self.now
            for name in sorted(self.timers):  # CSkinTimerManager: a std::map, by name
                timer = self.timers[name]
                if timer.began is None and self.holds(timer.start):
                    timer.began = self.now - (0 if timer.reset else timer.elapsed)
                    self.run(timer.onstart)
                elif timer.began is not None and self.holds(timer.stop):
                    timer.elapsed, timer.began = self.now - timer.began, None
                    self.run(timer.onstop)
        for list_id, content in PATHS.items():
            path = self.resolve(content)
            if path != self.paths.get(list_id, "") and path:
                self.log.append((self.now / 1000, list_id, path, sorted(self.jobs)))
                self.jobs[list_id] = self.now + LOAD
                self.loads.append(list_id)
            self.paths[list_id] = path
        self.now += FRAME

    def wait(self, seconds, keys=False):
        """Frames for a while; with keys, someone presses keys that move nothing all along."""
        end = self.now + round(seconds * 1000)
        while self.now < end:
            if keys:
                self.last_key = self.now
            self.tick()

    def finish(self):
        """Every row loading gets its items at once."""
        for list_id in self.jobs:
            self.jobs[list_id] = self.now
        self.tick()

    def key(self, actions):
        self.last_key = self.now
        self.bools = {}
        self.run(actions)
        self.tick()

    def focus(self, k):
        """The focus comes to row k (by its place): its onfocus actions."""
        self.key([(a.get("condition"), a.text) for a in CONTROLS[row(k)].findall("onfocus")])

    def down_over(self, places):
        """Down from the first of these rows passes over the others, which hold nothing: Kodi runs each
        one's actions on the way (their SetFocus and the ids they name are navigation)."""
        self.key([(a.get("condition"), a.text) for k in places for a in CONTROLS[row(k)].findall("ondown")])

    def preload_steps(self, since=0.0):
        """The rows that asked after `since`, and the lists loading as each asked."""
        return [(list_id, others) for time, list_id, _, others in self.log if time >= since]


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


@functools.lru_cache(maxsize=None)
def expand(condition):
    while "$EXP[" in condition:
        condition = re.sub(r"\$EXP\[(\w+)\]", lambda m: "[" + EXPRESSIONS[m.group(1)] + "]", condition)
    return condition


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


@functools.lru_cache(maxsize=None)
def parse(condition):
    """Kodi's boolean syntax as a tree: ! before + before |, square brackets to group."""
    items, at = tokens(expand(condition)), [0]

    def peek():
        return items[at[0]] if at[0] < len(items) else None

    def either():
        children = [both()]
        while peek() == "|":
            at[0] += 1
            children.append(both())
        return children[0] if len(children) == 1 else ("or", tuple(children))

    def both():
        children = [single()]
        while peek() == "+":
            at[0] += 1
            children.append(single())
        return children[0] if len(children) == 1 else ("and", tuple(children))

    def single():
        token = items[at[0]]
        at[0] += 1
        if token == "!":
            return ("not", single())
        if token == "[":
            inner = either()
            assert items[at[0]] == "]"
            at[0] += 1
            return inner
        return ("atom", token)

    tree = either()
    assert at[0] == len(items), items[at[0]:]
    return tree


def rows_only(loads):
    return [list_id for list_id in loads if list_id not in (CAROUSEL, APPS, CONTINUE)]


def opened(**kwargs):
    """Kodi has just shown Inicio, and the first rows have loaded."""
    inicio = Inicio(**kwargs)
    inicio.tick()
    inicio.finish()
    return inicio


def test_inicio_opens_with_the_first_rows_and_the_rest_wait():
    inicio = Inicio()
    inicio.tick()
    assert inicio.loads == [CAROUSEL, APPS, CONTINUE, 5300, 5350, 5400, 5360]
    assert all(not inicio.paths[list_id] for list_id in [YOUTUBE, LIVE] + ORDER[8:])


def test_while_idle_the_rows_load_one_at_a_time_top_to_bottom_each_once():
    inicio = opened()
    inicio.wait(60)
    steps = inicio.preload_steps(since=0.1)
    assert [list_id for list_id, _ in steps] == [YOUTUBE, LIVE, 5500, 5100, 5200, 5370, 5600, 5700, 5380, 5800,
                                                 5900, 6000, 6001, 6002, 6003]
    assert all(others == [] for _, others in steps)  # each row loads alone
    assert len(inicio.loads) == len(set(inicio.loads))
    # the libraries Bibliotecas lists, no more: the other library rows ask for nothing
    assert all(not inicio.paths[6000 + j] for j in range(4, 16))
    first, last = inicio.log[7][0], inicio.log[-1][0]
    assert first >= 2.0  # two seconds without a key before the first row
    assert last - first < 15 * (LOAD / 1000 + 1.6)  # then a row whenever the last has loaded and a second passed


def test_a_key_pauses_the_preload_and_it_goes_on_after():
    inicio = opened()
    inicio.loads.clear()
    inicio.wait(1.5)
    inicio.wait(10, keys=True)
    assert inicio.loads == []  # a key in the last second: nothing more asks
    inicio.wait(4)
    assert inicio.loads == [YOUTUBE]


def test_a_row_hidden_in_ajustes_is_passed_over_and_asks_for_nothing():
    inicio = opened(hidden=("recommended", "themes"))
    inicio.wait(60)
    loaded = rows_only(inicio.loads)
    assert 5500 not in loaded and 5370 not in loaded and 5380 not in loaded and 5360 not in loaded
    assert 5100 in loaded and 5800 in loaded


def test_youtube_waits_for_the_focus_or_the_preload_and_hidden_asks_for_nothing():
    inicio = opened()
    inicio.wait(1, keys=True)
    assert not inicio.paths[YOUTUBE]  # not on Inicio's load
    inicio.focus(0)  # the apps
    assert not inicio.paths[YOUTUBE]
    inicio.focus(1)  # Seguir viendo: the row under it opens, alone
    assert sorted(inicio.jobs) == [YOUTUBE]
    assert "?row=youtube&v=" in inicio.paths[YOUTUBE]
    hidden = opened(hidden=("youtube",))
    hidden.focus(1)
    hidden.wait(60)
    assert YOUTUBE not in hidden.loads and not hidden.paths[YOUTUBE]
    assert 5500 in hidden.loads


def test_live_waits_a_row_after_youtube_and_hidden_asks_for_nothing():
    inicio = opened()
    inicio.wait(1, keys=True)
    inicio.focus(1)  # Seguir viendo: YouTube's opens, not yet En directo's
    assert sorted(inicio.jobs) == [YOUTUBE] and not inicio.paths[LIVE]
    inicio.finish()
    inicio.focus(2)  # YouTube's: the row under it opens, alone
    assert sorted(inicio.jobs) == [LIVE]
    assert "?row=live&v=" in inicio.paths[LIVE]
    hidden = opened(hidden=("live",))
    hidden.focus(1)
    hidden.focus(2)
    hidden.wait(60)
    assert LIVE not in hidden.loads and not hidden.paths[LIVE]
    assert 5500 in hidden.loads


def test_the_focus_still_loads_the_rows_ahead_of_it_at_once():
    inicio = opened()
    inicio.wait(1, keys=True)  # Inicio's first second after the skin loaded (inicioskin): the first rows alone
    inicio.focus(1)  # Seguir viendo
    assert sorted(inicio.jobs) == [YOUTUBE]
    inicio.finish()
    inicio.focus(2)  # YouTube's: En directo's under it
    assert sorted(inicio.jobs) == [LIVE]
    inicio.finish()
    inicio.focus(3)
    inicio.focus(4)  # Top 10, under the apps, Seguir viendo, YouTube and En directo
    assert sorted(inicio.jobs) == [5500]  # four rows ahead, as before
    inicio.finish()
    inicio.focus(5)
    inicio.focus(6)
    assert sorted(inicio.jobs) == [5100, 5200]


@pytest.fixture
def loaded_inicio():
    inicio = opened()
    inicio.wait(60)
    assert all(inicio.paths[list_id] for list_id in ORDER[:21])
    inicio.loads.clear()
    inicio.log.clear()
    return inicio


def test_after_a_reload_of_every_row_only_those_near_the_focus_load_at_once(loaded_inicio):
    inicio = loaded_inicio
    inicio.focus(1)  # Seguir viendo
    inicio.props["kodyfin.watched"] = "1733000000"
    inicio.tick()
    assert inicio.loads == [CAROUSEL]  # the carousel's picks at once; the rows wait, showing what they had
    inicio.wait(2.5, keys=True)
    # near the focus: a row each half second (YouTube's and En directo's have nothing that reloads them)
    assert rows_only(inicio.loads) == [5300, 5350]
    assert inicio.items[5800] == 5 and "w=1733000000" not in inicio.paths[5800]
    before = inicio.now / 1000
    inicio.wait(60)
    steps = inicio.preload_steps(since=before)
    # Porque viste and the first themed row, past YouTube's and En directo's, are no longer near Seguir viendo:
    # the preload's first
    assert [list_id for list_id, _ in steps] == [5400, 5360, 5500, 5100, 5200, 5370, 5700, 5380, 5800, 6000, 6001,
                                                 6002, 6003]
    assert all(others == [] for _, others in steps)
    assert len(inicio.loads) == len(set(inicio.loads))  # each once, Explorar por género and Bibliotecas not at all
    assert all("w=1733000000" in inicio.paths[list_id] for list_id in ORDER[4:21] if list_id not in (5600, 5900))


def test_a_title_watched_reloads_a_far_row_only_when_idle_and_a_near_one_at_once(loaded_inicio):
    inicio = loaded_inicio
    for k in range(2, 8):
        inicio.focus(k)  # Novedades en series: rows 6 to 11 are near
    inicio.props["kodyfin.w.5100"] = "12:00:01"  # near: Novedades en pelis
    inicio.props["kodyfin.w.6002"] = "12:00:01"  # far: a library row
    inicio.wait(3, keys=True)
    assert inicio.loads == [5100]
    inicio.wait(6)
    assert inicio.loads == [5100, 6002]


def test_the_ai_answer_reloads_its_rows_the_same_way(loaded_inicio):
    inicio = loaded_inicio
    inicio.focus(1)  # Seguir viendo
    inicio.props["kodyfin.ai"] = "1733000123"
    inicio.wait(3, keys=True)
    assert rows_only(inicio.loads) == [5350]  # Elegidas para ti, near; the first themed row, past YouTube's, waits
    inicio.wait(10)
    assert rows_only(inicio.loads) == [5350, 5360, 5370, 5380]


def test_a_row_reached_after_a_reload_loads_once_with_the_new_values():
    inicio = opened()
    inicio.focus(1)  # Seguir viendo, under the apps
    inicio.props["kodyfin.watched"] = "1733000000"  # before the preload or the focus got further
    inicio.wait(3, keys=True)
    inicio.finish()
    inicio.loads.clear()
    inicio.focus(2)  # YouTube's: En directo's opens
    inicio.focus(3)  # En directo's
    inicio.focus(4)  # Top 10: opens Recomendado para ti (row 8) as the focus comes near
    inicio.wait(2, keys=True)
    # En directo's as it opened, then Porque viste and the first themed row, near from the rows above Top 10, and
    # Recomendado: once each
    assert inicio.loads == [LIVE, 5400, 5360, 5500]
    assert all("w=1733000000&" in inicio.paths[list_id] for list_id in (5400, 5360, 5500))


def test_down_over_rows_with_nothing_still_loads_the_rows_after_them_after_a_reload():
    """Rows 8 to 11 came back empty and fold; Down from row 7 passes over them, each passed row's own
    Down pushing kodyfin.home.reach further and taking the values of the row it opens: those rows
    load at once and once, though a reload came before any of them had loaded."""
    inicio = opened()
    inicio.focus(1)  # Seguir viendo, under the apps
    inicio.props["kodyfin.watched"] = "1733000000"
    inicio.wait(3, keys=True)
    inicio.counts.update({list_id: 0 for list_id in (5500, 5100, 5200, 5370)})
    for k in range(2, 8):
        inicio.focus(k)
        inicio.finish()
    inicio.finish()  # a row near from the last focus takes the new values in its turn
    inicio.loads.clear()
    inicio.down_over(range(7, 12))
    assert sorted(inicio.jobs) == [5380, 5600, 5700, 5800, 5900]  # rows 12 to 16
    inicio.wait(3, keys=True)
    assert sorted(inicio.loads) == [5380, 5600, 5700, 5800, 5900]  # once each: nothing left to copy
    assert "w=1733000000&" in inicio.paths[5800]


def test_no_row_starts_loading_as_the_carousel_fades():
    inicio = opened()
    inicio.wait(1.5)
    start = inicio.timers["iniciopreload"].start
    assert inicio.holds(start)
    inicio.bools, inicio.carousel, inicio.last_key = {}, 14.4, inicio.now - 16000  # a fade due within the second
    assert not inicio.holds(start)
    inicio.bools, inicio.carousel = {}, None
    inicio.props["kodyfin.car.fade"] = "1"  # the fade under way
    assert not inicio.holds(start)
    inicio.bools = {}
    inicio.props["kodyfin.car.fade"] = ""
    inicio.jobs[CAROUSEL] = inicio.now + LOAD  # the carousel's picks, or any row, loading
    assert not inicio.holds(start)
    carousel = TIMERS["carousel"].findtext("stop")
    # 15 s on a pick, 16 s since the last key; the fade waits for a row loading
    assert "Integer.IsGreaterOrEqual(Skin.TimerElapsedSecs(carousel),15) + System.IdleTime(16) + ![Container(5050).IsUpdating" in carousel


def test_after_a_skin_reload_only_the_first_rows_ask_then_the_rest_one_at_a_time(loaded_inicio):
    """A reload keeps Home's properties (every row opened, here) but empties its lists: the first
    rows ask at once, inicioskin clears kodyfin.home.reach meanwhile, then the preload goes on, each
    row once, with the values it had."""
    reloaded = Inicio(props=loaded_inicio.props)
    reloaded.last_key = -30000
    reloaded.tick()
    assert reloaded.loads == [CAROUSEL, APPS, CONTINUE, 5300, 5350, 5400, 5360]
    assert not reloaded.props.get("kodyfin.home.reach")
    reloaded.wait(60)
    steps = reloaded.preload_steps(since=0.1)
    assert [list_id for list_id, _ in steps] == [YOUTUBE, LIVE, 5500, 5100, 5200, 5370, 5600, 5700, 5380, 5800,
                                                 5900, 6000, 6001, 6002, 6003]
    assert all(others == [] for _, others in steps)


def test_nothing_of_the_loading_is_read_every_frame():
    """Kodi reads a control's visibility, an expression and a list's path every frame: none of them
    compares the copies (they made the Streamer draw Inicio at 9 frames a second). The comparisons
    live in the timers, read every half second, and in variables only the timers' actions expand."""
    home = (SKIN / "Home.xml").read_text(encoding="utf-8")
    assert "InicioLoad" not in home and "Control.IsVisible(509" not in TIMERS_XML
    for path in SKIN.glob("*.xml"):
        if path.name == "Timers.xml":
            continue
        tree = ET.parse(path).getroot()
        read = [e.text or "" for e in tree.iter() if e.tag in ("visible", "expression", "enable")]
        read += [e.get("condition") for e in tree.iter("animation") if e.get("condition")]
        # A row awake for the preload's step names itself against the step's target: one property
        # compared with a constant, not the copies
        read = [re.sub(r"String\.IsEqual\(Window\(Home\)\.Property\(kodyfin\.home\.next\),\d+\)", "", text)
                for text in read]
        assert not [text for text in read if "kodyfin.held." in text or "kodyfin.home.ne" in text], path.name
    for name, values in VARIABLES.items():
        if name.startswith("InicioRow"):
            assert all("String.IsEqual" not in (condition or "") for condition, _ in values), name
    timer_variables = [name for name in VARIABLES if re.fullmatch(r"Inicio(Near|Preload)(Target|Copy\w+|Open)", name)]
    assert len(timer_variables) == 9
    for name in timer_variables:
        assert "$VAR[{}]".format(name) in TIMERS_XML
        for path in SKIN.glob("*.xml"):
            if path.name not in ("Timers.xml", "Rows.xml"):
                assert name not in path.read_text(encoding="utf-8"), (name, path.name)
        assert "$VAR[{}]".format(name) not in (SKIN / "Rows.xml").read_text(encoding="utf-8")
        nothing = "none" if name.endswith("Target") else "kodyfin.home.none,"
        assert VARIABLES[name][-1] == (None, nothing)  # nothing to do: a harmless step
    assert "<name>inicioskin</name>" in TIMERS_XML and "ClearProperty(kodyfin.home.reach,home)" in TIMERS_XML


def awake_rows(inicio):
    """The rows Kodi works out this frame: each list's own <visible> (allowhiddenfocus, Rows.xml), top
    to bottom, as Kodi works out Home's controls in order (Control.IsVisible reads the rows above)."""
    inicio.bools, inicio.visible = {}, {}
    awake = []
    for list_id in ORDER:
        inicio.visible[list_id] = inicio.holds(CONTROLS[list_id].find("visible").text)
        if inicio.visible[list_id]:
            awake.append(list_id)
    return awake


def test_rows_away_from_the_focus_sleep_and_those_on_screen_never_do():
    """A row is worked out from the one above the focus to two under it, and under an awake folded row:
    the focused row, the one fading out above it and the first with items under it (the one that peeks
    in at the bottom) always, however many are folded between, and the second (the one the next Down
    brings in) when none is folded before the first; a walk works out at most four rows with items of
    the 31."""
    for list_id in ORDER:
        visible = CONTROLS[list_id].find("visible")
        assert visible is not None and visible.get("allowhiddenfocus") == "true", list_id
    inicio = Inicio()
    for empties in ((), (3,), (3, 4, 5), (9, 10, 11, 12), (2, 4, 6, 8), (5, 6, 8, 9, 10)):
        for place in range(len(ORDER)):
            if place in empties:
                continue  # the focus never rests on a row with nothing
            inicio.props["kodyfin.home.row"] = str(place)
            inicio.items = {row(k): 0 if k in empties else 5 for k in range(len(ORDER))}
            awake = awake_rows(inicio)
            assert row(place) in awake
            if place:
                assert row(place - 1) in awake
            below = [k for k in range(place + 1, len(ORDER)) if k not in empties]
            if below:
                assert row(below[0]) in awake, (place, empties)  # the one that peeks in at the bottom
            if len(below) > 1 and below[0] == place + 1:
                assert row(below[1]) in awake, (place, empties)  # the one the next Down brings in
            assert len([r for r in awake if inicio.items[r]]) <= 4, (place, empties)
            assert len(awake) <= 4 + len([k for k in empties if k > place]), (place, empties)
    inicio.items = {row(k): 5 for k in range(len(ORDER))}
    inicio.props["kodyfin.home.row"] = "0"
    assert awake_rows(inicio) == ORDER[:3]
    inicio.props["kodyfin.home.row"] = "6"
    assert awake_rows(inicio) == ORDER[5:9]


def test_rows_further_under_the_focus_wake_a_moment_while_the_keys_rest():
    """While the keys rest (Timers.xml's inicioahead: kodyfin.home.ahead 1 for three seconds after a
    second without one), the rows to five under the focus are worked out too, so their pictures are
    made before a walk reaches them; then they sleep again."""
    inicio = Inicio(props={"kodyfin.home.row": "6"})
    inicio.items = {row(k): 5 for k in range(len(ORDER))}
    assert awake_rows(inicio) == ORDER[5:9]
    inicio.props["kodyfin.home.ahead"] = "1"
    assert awake_rows(inicio) == ORDER[5:12]
    inicio.props["kodyfin.home.ahead"] = "2"
    assert awake_rows(inicio) == ORDER[5:9]
    timers = TIMERS_XML
    assert "<name>inicioahead</name>" in timers and "<name>inicioaheadagain</name>" in timers
    assert "SetProperty(kodyfin.home.ahead,1,home)" in timers and "ClearProperty(kodyfin.home.ahead,home)" in timers


def test_the_preloads_row_is_awake_while_it_is_its_step():
    inicio = Inicio(props={"kodyfin.home.row": "0", "kodyfin.home.next": str(row(20))})
    inicio.items = {row(k): 5 for k in range(len(ORDER))}
    assert row(20) in awake_rows(inicio)
    inicio.props["kodyfin.home.next"] = "none"
    assert row(20) not in awake_rows(inicio)
