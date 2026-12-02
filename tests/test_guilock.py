"""No GUI lock where our Python looks often (CLAUDE.md, Performance: the GUI lock; kodyfin.lockfree).

Kodi's main loop lets Python's GUI calls in once a frame and sleeps a little longer in each frame one
waits, the longer the more of them keep coming: a thread that asks every 100 ms held the TV at ten frames
a second for minutes. The calls that take that lock (getCondVisibility, ListItem not made offscreen,
Control and WindowXML calls) or the drawing lock (xbmcgui.Window and its properties, getCurrentWindowId
and getCurrentWindowDialogId) are found here in every add-on's Python, and each must sit in a function of
ALLOWED: the user-driven windows and one-off moments named there, with why. Anything that runs repeatedly
(the service's loop and threads, Inicio's rows, a window's tick, a wait) goes through the add-on's
resources/lib/nolock.py instead: infolabels, SetProperty and ClearProperty builtins, XBMC.GetInfoBooleans.
POLLS names the functions that loop: they may never hold one, even inside an allowed window class."""

import ast
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
SCANNED = sorted(path for folder in (ROOT / "addons", ROOT / "tools" / "devbridge") for path in folder.rglob("*.py"))

WINDOW_BASES = {"Window", "WindowDialog", "WindowXML", "WindowXMLDialog"}
# xbmcgui.Window's and WindowXML's calls that take a lock (Kodi 22's interfaces/legacy Window.cpp and
# WindowXML.cpp); show, close and doModal only wait in Kodi
WINDOW_CALLS = {"getProperty", "setProperty", "clearProperty", "clearProperties", "getFocus", "getFocusId",
                "setFocus", "setFocusId", "getWidth", "getHeight", "addControl", "addControls", "removeControl",
                "removeControls", "getControl", "addItem", "addItems", "removeItem", "getCurrentListPosition",
                "setCurrentListPosition", "getListItem", "getListSize", "clearList", "setContainerProperty",
                "setContent", "getCurrentContainerId"}
# Wherever they are called: a Control (whose every call takes the lock), or an item of a window's list
CONTROL_CALLS = {"getControl", "getListItem", "getSelectedItem"}

PLUGIN = "addons/plugin.video.kodyfin/resources/lib/"
SETUP = "addons/script.kodyfin.setup/"
SCREENSAVER = "addons/screensaver.kodyfin/resources/lib/show.py"

# (file, function): why it may hold a lock call. "Class.*" allows every method of a window class but those
# in POLLS. Each is a user-driven moment: a window the user has opened, a key, a menu, a one-off at start.
ALLOWED = {
    # Mover (L22), opened from an app tile's menu: its row and caption change as Left, Right and OK come
    (PLUGIN + "appmove.py", "MoveWindow.*"): "Mover's own window, key by key",
    # Buscar: its keys, rows, notes and properties change as keys are pressed and searches come in; its
    # script makes Home's xbmcgui.Window as it loads and notes its window id as it opens and ends
    (PLUGIN + "searchwindow.py", "<module>"): "once per opening of Buscar",
    (PLUGIN + "searchwindow.py", "SearchWindow.*"): "Buscar's own window, key by key",
    (PLUGIN + "searchwindow.py", "run"): "Buscar's opening and end",
    (PLUGIN + "searchwindow.py", "still_open"): "once per opening of Buscar",
    # ¿Qué vemos?: its cards, buttons and lines change as keys are pressed and Gemini's picks come in; its script
    # notes its window id as it opens and ends
    (PLUGIN + "quevemos.py", "QueVemosWindow.*"): "¿Qué vemos?'s own window, key by key",
    (PLUGIN + "quevemos.py", "run"): "¿Qué vemos?'s opening and end",
    (PLUGIN + "quevemos.py", "still_open"): "once per opening of ¿Qué vemos?",
    # Ajustes: its sections, rows and pickers follow keys; a change of look raises and lifts the cover on
    # Home's properties, which the reloaded skin's cover reads at once (kept as xbmcgui.Window's writes)
    (PLUGIN + "settingswindow.py", "<module>"): "once per opening of Ajustes",
    (PLUGIN + "settingswindow.py", "SettingsWindow.*"): "Ajustes' own window, key by key",
    (PLUGIN + "settingswindow.py", "run"): "Ajustes' opening, a change of look and its end",
    (PLUGIN + "settingswindow.py", "still_open"): "once per opening of Ajustes",
    (PLUGIN + "settingswindow.py", "lift_cover"): "once per change of look",
    (PLUGIN + "settingswindow.py", "forget_user"): "a sign-out or another user",
    (PLUGIN + "settingswindow.py", "reload_rows"): "a row switched on or off",
    # The setup wizard, once per device: its screens follow keys and the phone; its waits are lock-free
    (SETUP + "resources/lib/setupwindow.py", "<module>"): "once per run of the wizard",
    (SETUP + "resources/lib/setupwindow.py", "Ui.*"): "the wizard's screens, key by key",
    (SETUP + "resources/lib/setupwindow.py", "run"): "the wizard's end",
    (SETUP + "resources/lib/setupwindow.py", "still_open"): "once per run of the wizard",
    (SETUP + "resources/lib/setupwindow.py", "jellyfin_step"): "a sign-in done",
    (SETUP + "resources/lib/setupwindow.py", "trakt_login"): "the Trakt step's start and result (its wait is lock-free)",
    # The screensaver's own dialog, a Python window: its properties can only be set through it, a few at
    # each step of the show (seconds apart); whether the screensaver is still on is asked lock-free
    (SCREENSAVER, "Dialog.set"): "the show's steps, seconds apart",
    # The dev bridge (never published): one property per tools/dev.py call
    ("tools/devbridge/script.kodyfin.devbridge/default.py", "home_property"): "one per dev.py call",
}

# Functions that run over and over, a window's loop or a wait: never a lock call, whatever ALLOWED says of
# their class (the service's and Inicio's rows' code is in no ALLOWED entry at all)
POLLS = {
    (PLUGIN + "searchwindow.py", "SearchWindow.tick"),  # fifty times a second while Buscar lives
    (PLUGIN + "searchwindow.py", "SearchWindow.ai_tick"),
    (PLUGIN + "searchwindow.py", "confirm_heard"),  # ten times a second while the voice keyboard is up
    (PLUGIN + "quevemos.py", "QueVemosWindow.tick"),  # fifty times a second while ¿Qué vemos? lives
    (PLUGIN + "settingswindow.py", "SettingsWindow.still_whole"),
    (PLUGIN + "settingswindow.py", "wait_for_skin"),
    (PLUGIN + "appsrow.py", "run"),  # Inicio's apps row, on every Inicio
    (SETUP + "resources/lib/setupwindow.py", "Ui.busy"),
    (SETUP + "resources/lib/setupwindow.py", "Ui.on_show"),
    (SETUP + "resources/lib/setupwindow.py", "Ui.pause"),
    (SETUP + "resources/lib/setupwindow.py", "wait_until"),
    (SETUP + "resources/lib/setupwindow.py", "settled"),
    (SETUP + "resources/lib/setupwindow.py", "trakt_login.ended"),
    (SETUP + "resources/lib/kodi.py", "install"),
    (SETUP + "service.py", "ready"),
    (SCREENSAVER, "run"),  # twenty looks a second for as long as the screensaver shows
    (SCREENSAVER, "active"),
}


class Scan(ast.NodeVisitor):
    """Every lock call of a module: (function's qualified name, line, what)."""

    def __init__(self, tree):
        self.found = []
        self.stack = []
        self.window_classes = {node.name for node in ast.walk(tree) if isinstance(node, ast.ClassDef)
                               and any(self.is_window_base(base) for base in node.bases)}
        # Module names bound to a real window (HOME = xbmcgui.Window(10000))
        self.module_windows = {target.id for node in tree.body if isinstance(node, ast.Assign)
                               and self.makes_window(node.value) for target in node.targets
                               if isinstance(target, ast.Name)}
        # self.<attribute> bound to a window made by our own class (self.window = SetupWindow(...))
        self.window_attributes = {target.attr for node in ast.walk(tree) if isinstance(node, ast.Assign)
                                  and self.makes_window(node.value) for target in node.targets
                                  if isinstance(target, ast.Attribute)}
        self.local_windows = [set()]
        self.visit(tree)

    @staticmethod
    def is_xbmcgui(node, names):
        return (isinstance(node, ast.Attribute) and node.attr in names and isinstance(node.value, ast.Name)
                and node.value.id == "xbmcgui")

    def is_window_base(self, node):
        return self.is_xbmcgui(node, WINDOW_BASES)

    def makes_window(self, node):
        if not isinstance(node, ast.Call):
            return False
        func = node.func
        return self.is_xbmcgui(func, {"Window", "WindowDialog"}) or (
            isinstance(func, ast.Name) and func.id in getattr(self, "window_classes", ()))

    def name(self):
        return ".".join(self.stack) or "<module>"

    def note(self, node, what):
        self.found.append((self.name(), node.lineno, what))

    def visit_ClassDef(self, node):
        self.stack.append(node.name)
        self.generic_visit(node)
        self.stack.pop()

    def visit_FunctionDef(self, node):
        self.stack.append(node.name)
        self.local_windows.append(set())
        for child in ast.walk(node):
            if isinstance(child, ast.Assign) and self.makes_window(child.value):
                self.local_windows[-1].update(target.id for target in child.targets if isinstance(target, ast.Name))
        self.generic_visit(node)
        self.local_windows.pop()
        self.stack.pop()

    visit_AsyncFunctionDef = visit_FunctionDef

    def in_window_class(self):
        return any(part in self.window_classes for part in self.stack[:-1])

    def is_window(self, node):
        if isinstance(node, ast.Name):
            if node.id == "self" and self.in_window_class():
                return True
            return node.id in self.module_windows or node.id in self.local_windows[-1]
        return isinstance(node, ast.Attribute) and node.attr in self.window_attributes

    def visit_Attribute(self, node):
        if isinstance(node.value, ast.Name) and node.value.id == "xbmc" and node.attr == "getCondVisibility":
            self.note(node, "xbmc.getCondVisibility")
        if self.is_xbmcgui(node, {"getCurrentWindowId", "getCurrentWindowDialogId"}):
            self.note(node, "xbmcgui." + node.attr)
        self.generic_visit(node)

    def visit_Call(self, node):
        func = node.func
        if self.is_xbmcgui(func, {"Window", "WindowDialog"}):
            self.note(node, "xbmcgui.{}()".format(func.attr))
        elif self.is_xbmcgui(func, {"ListItem"}):
            offscreen = any(keyword.arg == "offscreen" and isinstance(keyword.value, ast.Constant)
                            and keyword.value.value is True for keyword in node.keywords)
            if not offscreen:
                self.note(node, "xbmcgui.ListItem() not offscreen")
        elif isinstance(func, ast.Attribute):
            if func.attr in CONTROL_CALLS:
                self.note(node, "." + func.attr + "()")
            elif func.attr in WINDOW_CALLS and self.is_window(func.value):
                self.note(node, "window." + func.attr + "()")
        self.generic_visit(node)


def lock_calls():
    """{(file, function): [(line, what)]} over every scanned file."""
    found = {}
    for path in SCANNED:
        tree = ast.parse(path.read_text(encoding="utf-8"), filename=str(path))
        for function, line, what in Scan(tree).found:
            found.setdefault((path.relative_to(ROOT).as_posix(), function), []).append((line, what))
    return found


def allowed(file, function):
    if (file, function) in POLLS:
        return False
    if (file, function) in ALLOWED:
        return True
    owner = function.split(".")[0]
    return (file, owner + ".*") in ALLOWED and function != owner


def test_no_lock_call_outside_the_user_driven_places():
    offending = ["{}: {} line {}: {}".format(file, function, line, what)
                 for (file, function), sites in sorted(lock_calls().items()) if not allowed(file, function)
                 for line, what in sites]
    assert not offending, "GUI lock calls where Kodyfin looks often (use resources/lib/nolock.py):\n" + "\n".join(
        offending)


def test_the_polling_functions_exist():
    # A name in POLLS that no longer exists guards nothing: rename it with the function
    functions = set()
    for path in SCANNED:
        if path.relative_to(ROOT).as_posix() not in {file for file, _ in POLLS}:
            continue
        tree = ast.parse(path.read_text(encoding="utf-8"))
        stack = []

        def walk(node):
            for child in ast.iter_child_nodes(node):
                if isinstance(child, (ast.FunctionDef, ast.AsyncFunctionDef, ast.ClassDef)):
                    stack.append(child.name)
                    functions.add((path.relative_to(ROOT).as_posix(), ".".join(stack)))
                    walk(child)
                    stack.pop()
                else:
                    walk(child)
        walk(tree)
    assert set(POLLS) <= functions, sorted(set(POLLS) - functions)


@pytest.mark.parametrize("source, expected", [
    ("import xbmc\ndef f():\n    return xbmc.getCondVisibility('Player.Paused')\n", ["f"]),
    ("import xbmcgui\nHOME = xbmcgui.Window(10000)\ndef f():\n    HOME.getProperty('x')\n", ["<module>", "f"]),
    ("import xbmcgui\ndef f():\n    home = xbmcgui.Window(10000)\n    home.setProperty('x', '1')\n", ["f", "f"]),
    ("import xbmcgui\nclass W(xbmcgui.WindowXML):\n    def tick(self):\n        self.setProperty('a', 'b')\n",
     ["W.tick"]),
    ("import xbmcgui\ndef f():\n    return xbmcgui.ListItem('x')\n", ["f"]),
    ("import xbmcgui\ndef f():\n    return xbmcgui.ListItem('x', offscreen=True)\n", []),
    ("from resources.lib.nolock import HOME\ndef f():\n    HOME.setProperty('x', '1')\n", []),
    ("import xbmcgui\ndef f():\n    return xbmcgui.getCurrentWindowId()\n", ["f"]),
])
def test_the_scan_finds_what_takes_a_lock(source, expected):
    assert [function for function, _, _ in Scan(ast.parse(source)).found] == expected
