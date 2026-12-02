"""Motion on the PC's Kodi, frame by frame: what cuts, shifts, flashes or loses the focus.

Usage: python tools/motion_probe.py list
       python tools/motion_probe.py run <scenario>... [--movie ID] [--series ID] [--keep] [--verbose] [--zoom x,y,w,h]
                                    [--watch <infolabel>]...
       python tools/motion_probe.py steps "<steps>" [--setup "<steps>"] [--name NAME] [--keep] [--verbose] [--zoom ...]
       python tools/motion_probe.py analyse <run folder> [--verbose]   (again, from a run kept with --keep)
       python tools/motion_probe.py cpu [--setup "<steps>"] [--walk "<steps>"] [--idle S] [--rounds N]
                                        [--skins <folder>,<folder>]

dev.py's shots come a second after a key, so they never show a 240 ms animation midway. This grabs
the desktop Kodi's window about 30 times a second (PrintWindow of its client area, which draws it even
under other windows) while it sends the steps over JSON-RPC, polls System.CurrentControlId
alongside, and reports, frame by frame:
  cut      a large area that changes in one frame, still before and after: no fade (Motion's fades
           take 160 to 300 ms, five frames or more here)
  shift    a cut that is the old content moved: a row that reflows, a control that jumps
  flash    an area that changes and comes back within a second: a list or a page loaded again, a
           control hidden and shown again, the ground showing through
  focus    System.CurrentControlId empty, back and forth, or not where an expect step says
  stall    a frame that came 60 ms or more later than the run's usual: PrintWindow waits for Kodi's
           window, so its drawing thread was held up (a page's listing: Kodi waits for it up to
           100 ms before the busy dialog) and whatever moved then jumped
Each finding keeps a strip of the frames around it, the area outlined in red, and every run a
timeline, in captures/motion/<time>-<name>/ (git ignores captures/). What is too small for the
findings (a line through a pill, the rail's marked place) shows in zoom.png: an area kept at the
window's own size frame by frame, the scenario's (TABS, RAIL) or --zoom's, in TV px. What Kodi says
meanwhile (a row's items, whether it loads, a property) the report tells as it changes: the scenario's
watch and --watch's infolabels, polled with the focus (a ? before a condition). Areas are % of the screen,
places in the TV's 1920x1080 pixels, times in ms from the step marked as the action, or from the
press after it: down#2 is the second key sent after mark:down.

And for each press, its glide: how far the screen moved in each frame (the shift that explains a
frame's change, by phase correlation), so a move's curve shows. Easing out (Motion's slides) moves
most in its first frames and lands softly; easing in moves most in its last and stops dead, which is
how Kodi plays a reversible ease-out slide back (CAnimation runs the same tween on the time
reversed). Marks named down and up (or right and left) are compared press by press, the last down
with the first up: a move back should mirror the move there (glides.png draws them all).

Steps, separated by ";":
  key:<button>        a key through Kodi's keymaps (Input.ButtonEvent, keymap KB): up, down, left,
                      right, return (OK), backspace (Back), c (the item menu)...
  action:<name>       an action past the keymaps (Input.ExecuteAction): back, select, contextmenu...
  ok@<id>[|<id>]      OK (Input.Select) only while System.CurrentControlId is one of these: else the run
                      stops. Never OK without it: on Seguir viendo or a page's first button it plays
                      from the server, which writes the household's history.
  pagebutton:<icon>   focus the item page's button with this icon (play, restart, trailer, versions,
                      seen, series, more, heart, rate, recap), labelled or round, wherever it is
  okbutton:<icon>     OK on it, once the focus is there (refused for the ones that play or ask Gemini)
  builtin:<command>   a built-in through the dev bridge, not waited for ({t} becomes the time, for
                      paths that must differ at each opening)
  focus:<id>          SetFocus(<id>)
  wait:<ms>           a pause
  until:<condition>[@<ms>]   until a boolean holds (XBMC.GetInfoBooleans), 10 s at most by default
  still[:<ms>]        until the window has not changed for <ms> (600 by default), 15 s at most
  expect:<id>[|<id>]  the focus should be here now (a finding if not)
  setting:<id>=<value>  a Kodi setting (a text one: the screensaver's mode)
  property:<key>=<value>  a Home property of kodyfin's, through the dev bridge ({now}: the Unix time)
  uncache:<infolabel> the picture whose address the infolabel holds now (Container.Property(kodyfin.fanart))
                      out of Kodi's picture cache (Textures.RemoveTexture): its next showing downloads it,
                      as a page opened for the first time does
  text:<letters>      letters typed as a phone sends them (Input.SendText): Buscar's keys take them
  rpc:<method>[:<json>]  any JSON-RPC call: Input.ShowOSD (it toggles), Player.PlayPause:{"playerid":1}
  mark:<name>         the action under test starts here: the recording starts just before it
Without a mark the recording starts with the steps.

The item pages' ids come from --movie and --series, or from the pages the PC's plugin kept
(pages/item-*.json in its profile, read here only). Before a scenario that rates, saves to Mi lista
or marks as watched: python tools/dev.py --pc dryrun on (the server is a friend's).

cpu: Kodi's CPU (% of one core, psutil) and System.FPS, idle and during a walk of keys (twelve by
default: Right six times, Left six times), in rounds; --setup takes steps or a scenario's name (its
setup: movie-buttons puts the focus on a film page's buttons); with --skins, each round installs
each skin folder in turn (an add-on folder, such as git archive's export of an older commit), so
the machine's load weighs on both alike.
"""

import argparse
import ctypes
import json
import os
import re
import sys
import threading
import time
from ctypes import wintypes
from datetime import datetime
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import dev  # noqa: E402  (tools/dev.py: JSON-RPC and the dev bridge)

REPO = Path(__file__).resolve().parent.parent
OUT = REPO / "captures" / "motion"
SCALE = 4  # frames are kept at a quarter of the window's size (400x225 for the PC's 1600x900)
FPS = 30

# Analysis. Luma 0-255; a cell is CELL x CELL kept pixels (32 of the window's, 38 of the TV's)
CELL = 8
STILL = 2.0        # a cell's mean change under which it is still
CUT = 14.0         # a change in one frame at least this large, still before and after, is a cut
SHIFT_GAIN = 0.5   # a cut is a shift when the old frame moved explains this share of it
FLASH = 24.0       # an excursion this large...
BACK = 4.0         # ...that comes back to within this...
FLASH_FRAMES = 30  # ...within this many frames (a second) is a flash
MIN_AREA = 1.5     # % of the screen a finding covers to count; smaller ones are minor
STALL = 0.06       # s a frame comes later than usual to count as Kodi's drawing thread held up
GLIDE_AREA = 3.0   # % of the screen that changes in a frame for a press's glide to count it
GLIDE_FIT = 0.35   # a frame moved when one shift explains this share of its changed cells...
GLIDE_CELLS = 20   # ...and at least this many of them (1.4 % of the screen)
TEXTURE = 6.0      # a cell's luma spread from which it shows where it moved (text, pictures; not a scrim)
GLIDE_SPAN = 1.2   # s after a press that its glide is looked for (less when the next press comes first)
INPUT_STEPS = ("key", "action", "ok", "okbutton", "text", "rpc")  # steps that press something: a glide each
PLAY_ICONS = ("play", "restart", "recap")  # never pressed by okbutton: they play or ask Gemini

PAGE_ROWS = {"movie": 8000, "series": 8100}
# PageButtonPlace's slots (Includes.xml): a place's buttons are its id and the slot; round ones 9 and it
SLOTS = {"play": "1", "restart": "2", "trailer": "3", "versions": "4", "seen": "5", "series": "6", "more": "7",
         "heart": "8", "rate": "0", "recap": "89", "plan": "88"}
ROUND_SLOTS = {"plan": "988"}  # PlanIncludes.xml: 98 is the heart's


# ----- the window ---------------------------------------------------------------------------------

class BITMAPINFOHEADER(ctypes.Structure):
    _fields_ = [("biSize", wintypes.DWORD), ("biWidth", wintypes.LONG), ("biHeight", wintypes.LONG),
                ("biPlanes", wintypes.WORD), ("biBitCount", wintypes.WORD), ("biCompression", wintypes.DWORD),
                ("biSizeImage", wintypes.DWORD), ("biXPelsPerMeter", wintypes.LONG),
                ("biYPelsPerMeter", wintypes.LONG), ("biClrUsed", wintypes.DWORD), ("biClrImportant", wintypes.DWORD)]


class BITMAPINFO(ctypes.Structure):
    _fields_ = [("bmiHeader", BITMAPINFOHEADER), ("bmiColors", wintypes.DWORD * 3)]


class Grabber:
    """The Kodi window's client area from the screen, as GDI copies it (DWM composes it there)."""

    def __init__(self):
        user32, gdi32 = ctypes.windll.user32, ctypes.windll.gdi32
        try:
            ctypes.windll.shcore.SetProcessDpiAwareness(2)  # physical pixels
        except OSError:
            pass
        user32.GetDC.restype = wintypes.HDC
        user32.GetDC.argtypes = [wintypes.HWND]
        gdi32.CreateCompatibleDC.restype = wintypes.HDC
        gdi32.CreateCompatibleDC.argtypes = [wintypes.HDC]
        gdi32.CreateDIBSection.restype = wintypes.HBITMAP
        gdi32.CreateDIBSection.argtypes = [wintypes.HDC, ctypes.POINTER(BITMAPINFO), wintypes.UINT,
                                           ctypes.POINTER(ctypes.c_void_p), wintypes.HANDLE, wintypes.DWORD]
        gdi32.SelectObject.argtypes = [wintypes.HDC, wintypes.HGDIOBJ]
        gdi32.SelectObject.restype = wintypes.HGDIOBJ
        user32.PrintWindow.argtypes = [wintypes.HWND, wintypes.HDC, wintypes.UINT]
        user32.PrintWindow.restype = wintypes.BOOL
        self.user32, self.gdi32 = user32, gdi32
        self.hwnd = user32.FindWindowW("Kodi", None)
        if not self.hwnd:
            sys.exit("no Kodi window on this computer")
        if user32.IsIconic(self.hwnd):
            sys.exit("the Kodi window is minimised: restore it")
        # PrintWindow with PW_RENDERFULLCONTENT draws the window itself, frame included, even under other
        # windows (a file manager opened over it filled a run with its own picture): the client area is
        # cut out of it
        outer, client = wintypes.RECT(), wintypes.RECT()
        user32.GetWindowRect(self.hwnd, ctypes.byref(outer))
        user32.GetClientRect(self.hwnd, ctypes.byref(client))
        corner = wintypes.POINT(0, 0)
        user32.ClientToScreen(self.hwnd, ctypes.byref(corner))
        self.width = client.right - client.right % SCALE
        self.height = client.bottom - client.bottom % SCALE
        self.left, self.top = corner.x - outer.left, corner.y - outer.top
        self.window_width, self.window_height = outer.right - outer.left, outer.bottom - outer.top
        self.screen = user32.GetDC(None)
        self.memory = gdi32.CreateCompatibleDC(self.screen)
        info = BITMAPINFO()
        info.bmiHeader.biSize = ctypes.sizeof(BITMAPINFOHEADER)
        info.bmiHeader.biWidth, info.bmiHeader.biHeight = self.window_width, -self.window_height
        info.bmiHeader.biPlanes, info.bmiHeader.biBitCount = 1, 32
        bits = ctypes.c_void_p()
        self.bitmap = gdi32.CreateDIBSection(self.memory, ctypes.byref(info), 0, ctypes.byref(bits), None, 0)
        gdi32.SelectObject(self.memory, self.bitmap)
        self.buffer = (ctypes.c_ubyte * (self.window_width * self.window_height * 4)).from_address(bits.value)
        self.lock = threading.Lock()
        self.recorder = None  # while one records, still steps read its frames
        self.zoom = None  # an area (x, y, w, h in TV px) the recorder also keeps at full size (zoom.png)

    def full(self):
        """The client area at its own size, RGB."""
        with self.lock:
            self.user32.PrintWindow(self.hwnd, self.memory, 2)  # PW_RENDERFULLCONTENT
            window = np.frombuffer(self.buffer, dtype=np.uint8).reshape(self.window_height, self.window_width, 4)
            return window[self.top:self.top + self.height, self.left:self.left + self.width, 2::-1].copy()

    def grab(self):
        """A frame at a quarter of the window's size, RGB, each pixel the mean of four of its 4x4 (every
        other row and column: a 3 px line is never missed; a full mean took 29 ms, half the budget)."""
        return self.frame()[0]

    def frame(self):
        """grab's frame, and the zoom area at the window's own size from the same picture (or None)."""
        zoomed = None
        with self.lock:
            self.user32.PrintWindow(self.hwnd, self.memory, 2)  # PW_RENDERFULLCONTENT
            window = np.frombuffer(self.buffer, dtype=np.uint8).reshape(self.window_height, self.window_width, 4)
            rgb = window[self.top:self.top + self.height, self.left:self.left + self.width, 2::-1]
            small = (rgb[0::SCALE, 0::SCALE].astype(np.uint16) + rgb[0::SCALE, 2::SCALE] + rgb[2::SCALE, 0::SCALE]
                     + rgb[2::SCALE, 2::SCALE]) >> 2
            if self.zoom:
                k = self.width / 1920.0
                x, y, w, h = self.zoom
                zoomed = rgb[int(y * k):int((y + h) * k), int(x * k):int((x + w) * k)].copy()
        return small.astype(np.uint8), zoomed

    def latest(self):
        """The newest frame: the recorder's while it records, else a new one."""
        if self.recorder is not None and self.recorder.frames:
            return self.recorder.frames[-1]
        return self.grab()


class Recorder(threading.Thread):
    """Frames, FPS times a second, until stopped."""

    def __init__(self, grabber):
        super().__init__(daemon=True)
        self.grabber, self.frames, self.times, self.zooms = grabber, [], [], []
        self.stopping = threading.Event()

    def run(self):
        period = 1.0 / FPS
        following = time.perf_counter()
        while not self.stopping.is_set():
            now = time.perf_counter()
            frame, zoomed = self.grabber.frame()
            self.frames.append(frame)
            self.times.append(now)
            if zoomed is not None:
                self.zooms.append(zoomed)
            following = max(following + period, time.perf_counter())
            time.sleep(max(0.0, following - time.perf_counter()))

    def stop(self):
        self.stopping.set()
        self.join()


class FocusPoller(threading.Thread):
    """System.CurrentControlId, the window and the busy dialog, ten times a second, and in the same two
    calls what the run watches (watch: infolabels, a condition with a ? before it)."""

    LABELS = ["System.CurrentWindow", "System.CurrentControlId", "System.CurrentControl"]
    BOOLEANS = ["Window.IsVisible(busydialog)", "Window.IsVisible(busydialognocancel)"]

    def __init__(self, watch=()):
        super().__init__(daemon=True)
        self.log, self.watched = [], []
        self.watch_labels = [name for name in watch if not name.startswith("?")]
        self.watch_booleans = [name[1:] for name in watch if name.startswith("?")]
        self.stopping = threading.Event()

    def run(self):
        while not self.stopping.is_set():
            started = time.perf_counter()
            try:
                labels = dev.rpc("XBMC.GetInfoLabels", {"labels": self.LABELS + self.watch_labels}, timeout=5)
                flags = dev.rpc("XBMC.GetInfoBooleans", {"booleans": self.BOOLEANS + self.watch_booleans},
                                timeout=5)
                self.log.append((started, labels["System.CurrentWindow"], labels["System.CurrentControlId"],
                                 labels["System.CurrentControl"], any(flags[name] for name in self.BOOLEANS)))
                if self.watch_labels or self.watch_booleans:
                    values = {name: labels.get(name, "") for name in self.watch_labels}
                    values.update({"?" + name: bool(flags.get(name)) for name in self.watch_booleans})
                    self.watched.append((started, values))
            except Exception as error:  # Kodi busy: note it and go on
                self.log.append((started, "?", "?", str(error)[:40], False))
            self.stopping.wait(max(0.0, 0.1 - (time.perf_counter() - started)))

    def stop(self):
        self.stopping.set()
        self.join()


# ----- steps ---------------------------------------------------------------------------------------

class Stop(Exception):
    pass


def focused():
    return dev.rpc("XBMC.GetInfoLabels", {"labels": ["System.CurrentControlId"]})["System.CurrentControlId"]


def holds(condition):
    return dev.rpc("XBMC.GetInfoBooleans", {"booleans": [condition]})[condition]


def page_button(icon):
    """The item page's button with this icon: its control id, labelled or round."""
    labels = ["Container.Property(kodyfin.page)", "Container.Property(kodyfin.round)"] + [
        "Container.Property(kodyfin.b{}icon)".format(n) for n in range(1, 9)]
    found = dev.rpc("XBMC.GetInfoLabels", {"labels": labels})
    kind = found["Container.Property(kodyfin.page)"]
    if kind not in PAGE_ROWS:
        raise Stop("no item page on show")
    for n in range(1, 9):
        if found["Container.Property(kodyfin.b{}icon)".format(n)] == icon:
            place = PAGE_ROWS[kind] + 10 * n
            slot = SLOTS[icon]
            if found["Container.Property(kodyfin.round)"] == "true" and n > 1:
                slot = ROUND_SLOTS.get(icon, "9" + slot[-1])
            return "{}{}".format(place, slot)
    raise Stop("the page has no {} button".format(icon))


def wait_still(grabber, quiet_ms=600, limit=15.0):
    """Until the window has not changed for quiet_ms (a cheap check of its own frames)."""
    deadline, last = time.perf_counter() + limit, grabber.latest().astype(np.int16)
    quiet_since = time.perf_counter()
    while time.perf_counter() < deadline:
        time.sleep(0.05)
        frame = grabber.latest().astype(np.int16)
        if np.abs(frame - last).mean() > 0.15:
            quiet_since = time.perf_counter()
        last = frame
        if (time.perf_counter() - quiet_since) * 1000 >= quiet_ms:
            return True
    return False


def parse(text):
    return [step.strip() for step in (text or "").split(";") if step.strip()]


def run_step(step, grabber, context):
    kind, _, value = step.partition(":")
    if "@" in kind and kind.startswith("ok"):  # ok@<ids>
        kind, value = "ok", step.split("@", 1)[1]
    value = value.replace("{t}", datetime.now().strftime("%H:%M:%S")).replace("{now}", "{:.3f}".format(time.time()))
    for key, item in context.get("values", {}).items():
        value = value.replace("{" + key + "}", item)
    if kind == "key":
        dev.rpc("Input.ButtonEvent", {"button": value, "keymap": "KB"})
    elif kind == "action":
        dev.rpc("Input.ExecuteAction", {"action": value})
    elif kind == "ok":
        wanted = value.split("|")
        now = focused()
        if now not in wanted:
            raise Stop("OK refused: the focus is on {!r}, not {}".format(now, " or ".join(wanted)))
        dev.rpc("Input.Select")
    elif kind == "pagebutton":
        context["buttons"][value] = page_button(value)
        dev.bridge("builtin", "SetFocus({})".format(context["buttons"][value]))
    elif kind == "okbutton":
        if value in PLAY_ICONS:
            raise Stop("okbutton refuses {}: it plays from the server or asks Gemini".format(value))
        wanted = context["buttons"].get(value) or page_button(value)
        now = focused()
        if now != wanted:
            raise Stop("OK refused: the focus is on {!r}, not the {} button ({})".format(now, value, wanted))
        dev.rpc("Input.Select")
    elif kind == "builtin":
        dev.bridge("async", value)
    elif kind == "focus":
        dev.bridge("builtin", "SetFocus({})".format(value))
    elif kind == "wait":
        time.sleep(int(value) / 1000.0)
    elif kind == "until":
        condition, _, limit = value.rpartition("@") if re.search(r"@\d+$", value) else (value, "", "")
        deadline = time.time() + (int(limit) / 1000.0 if limit else 10.0)
        while not holds(condition):
            if time.time() > deadline:
                raise Stop("never held: " + condition)
            time.sleep(0.1)
    elif kind == "still":
        if not wait_still(grabber, int(value) if value else 600):
            print("  (the window never stood still)")
    elif kind == "expect":
        wanted = value.split("|")
        now = focused()
        if now not in wanted:
            context["expectations"].append((time.perf_counter(), now, wanted))
    elif kind == "rpc":  # rpc:<method>[:<json params>], any JSON-RPC call (Input.ShowOSD, Player.PlayPause...)
        method, _, params = value.partition(":")
        dev.rpc(method, json.loads(params) if params else {})
    elif kind == "text":  # text:<letters>, typed as a phone types (Input.SendText): Buscar's keys take it
        dev.rpc("Input.SendText", {"text": value, "done": False})
    elif kind == "property":  # property:<key>=<value>, a Home property of kodyfin's (the dev bridge)
        key, _, setting = value.partition("=")
        dev.bridge("property", key, setting) if setting else dev.bridge("property", key)
    elif kind == "uncache":  # uncache:<infolabel>, the picture it names out of Kodi's cache
        address = dev.rpc("XBMC.GetInfoLabels", {"labels": [value]})[value]
        if address:
            found = dev.rpc("Textures.GetTextures", {"properties": ["url"], "filter": {
                "field": "url", "operator": "is", "value": address}}).get("textures") or []
            for texture in found:
                dev.rpc("Textures.RemoveTexture", {"textureid": texture["textureid"]})
            print("  uncache {}: {} cached cop{} removed".format(value, len(found), "y" if len(found) == 1 else "ies"))
    elif kind == "setting":  # setting:<id>=<value>, a Kodi setting (Settings.SetSettingValue)
        key, _, setting = value.partition("=")
        dev.rpc("Settings.SetSettingValue", {"setting": key, "value": setting})
    elif kind == "mark":
        pass
    else:
        raise Stop("unknown step " + step)


# ----- the scenarios -------------------------------------------------------------------------------

HOME = "builtin:ActivateWindow(Home); until:Window.IsActive(home); still:800"
# tools/test_video.py's file in the PC Kodi's profile, playing for 3 s
PLAY = (HOME + "; builtin:PlayMedia(special://profile/kodyfin-test.mkv); until:Player.HasVideo@20000; "
        "until:Window.IsActive(fullscreenvideo)@10000; wait:3000")
MOVIE = ("builtin:ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=item&id={movie}&t={t},return); "
         "until:String.IsEqual(Container.Property(kodyfin.page),movie)@20000; still:1500")
SERIES = ("builtin:ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=item&id={series}&kind=series&t={t},"
          "return); until:String.IsEqual(Container.Property(kodyfin.page),series)@20000; still:1500")


GRID = ("builtin:ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=library&id={library}&t={t},return); "
        "until:String.IsEqual(Container.Property(kodyfin.page),library)@20000; still:1500")
MYLIST = ("builtin:ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=mylist&t={t},return); "
          "until:String.IsEqual(Container.Property(kodyfin.page),mylist)@20000; still:1500")
GAMES = ("builtin:ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=games&t={t},return); "
         "until:String.IsEqual(Container.Property(kodyfin.page),games)@20000; still:1500")
SEARCH = ("builtin:RunScript(plugin.video.kodyfin,search); until:Window.IsActive(script-kodyfin-search.xml)@20000; "
          "still:1500")
SETTINGS = ("builtin:RunScript(plugin.video.kodyfin,settings); "
            "until:Window.IsActive(script-kodyfin-settings.xml)@20000; still:1500")


# Kodyfin Wrapped (Custom_1137_Wrapped.xml): Ajustes on Inicio, the focus on Tu resumen's first row (the summaries
# the PC's service worked out), and the cards open from it
WRAPPED_ROW = ("builtin:RunScript(plugin.video.kodyfin,settings,home); "
               "until:Window.IsActive(script-kodyfin-settings.xml)@15000; still:1500; key:right; still:800")
WRAPPED = WRAPPED_ROW + "; ok@2230; until:Window.IsVisible(1137)@8000; still:1500"
WRAPPED_WATCH = ("Window(Home).Property(kodyfin.wrapped.card)",)


def wrapped_steps(count, still=900):
    """Right through count cards and Left back, each press marked."""
    there = "; ".join("mark:right{0}; key:right; still:{1}".format(step, still) for step in range(1, count + 1))
    back = "; ".join("mark:left{0}; key:left; still:{1}".format(step, still) for step in range(1, count + 1))
    return there + "; " + back


def updown(count, still=700):
    """Down count times and back up as many, each key once the window stood still: the glides of the
    last down and the first up compared, and so on."""
    there = "; ".join("key:down; still:{}".format(still) for _ in range(count))
    back = "; ".join("key:up; still:{}".format(still) for _ in range(count))
    return "mark:down; {}; mark:up; {}; still:300".format(there, back)


class Scenario:
    def __init__(self, about, steps, setup="", after="", needs=(), zoom=None, watch=()):
        self.about, self.steps, self.setup, self.after, self.needs = about, steps, setup, after, needs
        self.zoom = zoom  # an area kept at full size frame by frame (zoom.png), unless --zoom names another
        self.watch = watch  # infolabels (a ? before a condition) polled with the focus, their changes reported


# Areas for zoom.png (x, y, w, h in TV px): a series page's season tabs (from Temporada 1 to the fifth),
# the rail's Inicio to Mi lista with their names (RAIL_ALL: from Buscar), and Mi lista's first poster
# (Películas', its focus ring and zoom included, with the second's edge and the row's title)
TABS = (150, 455, 1100, 75)
RAIL = (0, 380, 420, 320)
RAIL_ALL = (10, 30, 410, 670)  # Buscar too
CAROUSEL_DOTS = (396, 428, 240, 32)  # the carousel's dots, with room for a wrap's 34 px glide
MYLIST_FIRST = (140, 440, 330, 470)
# What Mi lista's first row and its focus do meanwhile: its titles and whether it loads, its place, the
# listing on show (PageCurrent) and the row the page names for its timer (Timers.xml's listfocus)
MYLIST_WATCH = ("Container.Property(kodyfin.page)", "Container.Property(kodyfin.t)", "Container.Property(kodyfin.v)",
                "?String.IsEqual(Container.Property(kodyfin.path),Container.FolderPath)",
                "Container(7100).NumItems", "?Container(7100).IsUpdating", "?Container(7200).IsUpdating",
                "Container(7100).CurrentItem", "Container(7100).ListItem.Property(version)",
                "Window(videos).Property(kodyfin.listv)", "Window(videos).Property(kodyfin.listfocus)",
                "?Control.HasFocus(7100)")
# Mi lista's rows emptied first: a skin reload gives every window its lists back empty, as Kodi's start does
FRESH = "builtin:ReloadSkin(); wait:4000; " + "builtin:ActivateWindow(Home); until:Window.IsActive(home)@20000; still:1500"
# A server title first in Películas (OK on one from elsewhere opens its service's app)
MYLIST_ON_FIRST = ("until:Control.HasFocus(7100)@5000; until:!String.IsEqual(Container(7100).ListItem.Property(kind),"
                   "elsewhere)@2000; still:800")


def scenarios():
    s = Scenario
    return {
        # The item pages (the user's report of 30 November 2026: Me gusta, Marcar como vista)
        "movie-open": s("a film's page opens from Inicio", "mark:open; " + MOVIE, setup=HOME, needs=("movie",)),
        "movie-after-series": s("a film's page opens from Inicio right after a series' page was left: what the "
                                "window shows while the film's loads", "mark:open; " + MOVIE,
                                setup=HOME + "; " + SERIES + "; " + HOME,
                                needs=("movie", "series"), zoom=TABS),
        "movie-back": s("Back from a film's page to Inicio", "mark:back; action:back; still:1200",
                        setup=HOME + "; " + MOVIE, needs=("movie",)),
        # The page's pictures as on a first opening: its backdrop and logo out of Kodi's cache, and out of
        # its memory too (the large texture manager keeps a released picture 2 s), so they download anew
        "movie-open-cold": s("a film's page opens from Inicio with its backdrop and logo not in Kodi's cache "
                             "(as the first time)", "mark:open; " + MOVIE,
                             setup=HOME + "; " + MOVIE + "; uncache:Container.Property(kodyfin.fanart); "
                             "uncache:Container.Property(kodyfin.clearlogo); " + HOME + "; wait:3000",
                             needs=("movie",)),
        "movie-seen": s("Marcar como vista, then no vista again (dry run)",
                        "mark:seen; okbutton:seen; still:1500; mark:unseen; okbutton:seen; still:1500",
                        setup=HOME + "; " + MOVIE + "; pagebutton:seen; still:600", needs=("movie",)),
        "movie-refresh": s("the film's page loaded again in place (Container.Refresh, as Marcar como vista did "
                           "before 30 November 2026)", "mark:refresh; builtin:Container.Refresh; still:2500",
                           setup=HOME + "; " + MOVIE + "; pagebutton:seen; still:600", needs=("movie",)),
        "movie-rate": s("Valorar: its three open, Me gusta, then taken back (dry run)",
                        "mark:open; okbutton:rate; still:800; mark:like; ok@8602; still:1200; "
                        "mark:reopen; okbutton:rate; still:800; mark:unlike; ok@8602; still:1200",
                        setup=HOME + "; " + MOVIE + "; pagebutton:rate; still:600", needs=("movie",)),
        "movie-love": s("Valorar: Me encanta (the heart too), then taken back (dry run)",
                        "mark:open; okbutton:rate; still:800; mark:love; ok@8603; still:1200; "
                        "mark:reopen; okbutton:rate; still:800; mark:unlove; ok@8603; still:1200",
                        setup=HOME + "; " + MOVIE + "; pagebutton:rate; still:600", needs=("movie",)),
        "movie-rate-back": s("Valorar's three open and close with Back",
                             "mark:open; okbutton:rate; still:800; mark:back; action:back; still:800",
                             setup=HOME + "; " + MOVIE + "; pagebutton:rate; still:600", needs=("movie",)),
        "movie-mylist": s("Mi lista's heart, on and off (dry run)",
                          "mark:on; okbutton:heart; still:1200; mark:off; okbutton:heart; still:1200",
                          setup=HOME + "; " + MOVIE + "; pagebutton:heart; still:600", needs=("movie",)),
        "movie-more": s("Leer más opens the whole plot, Back closes it",
                        "mark:open; okbutton:more; still:800; mark:close; action:back; still:800",
                        setup=HOME + "; " + MOVIE + "; pagebutton:more; still:600", needs=("movie",)),
        # Ponme al día's dialog, with a recap set by hand as ready for this title: the service sees it
        # ready and asks Gemini nothing (recaps.py's recap_asked)
        "movie-recap": s("Ponme al día's dialog opens over the page with its text, and Back",
                         "mark:open; builtin:ActivateWindow(1190); still:1000; mark:close; action:back; still:900",
                         setup=HOME + "; " + MOVIE + "; property:kodyfin.recap.want={movie}; property:kodyfin.recap.for="
                         "{movie}; property:kodyfin.recap.title=Prueba; property:kodyfin.recap.point=Hasta el minuto 35; "
                         "property:kodyfin.recap.text=Una línea de prueba para ver cómo entra el texto. Otra más.; "
                         "property:kodyfin.recap.lines=2; property:kodyfin.recap.state=ready",
                         after="property:kodyfin.recap.want=; property:kodyfin.recap.for=; property:kodyfin.recap.state=; "
                         "property:kodyfin.recap.text=; property:kodyfin.recap.lines=; property:kodyfin.recap.title=; "
                         "property:kodyfin.recap.point=", needs=("movie",)),
        "movie-buttons": s("Right along a film's buttons and back", "mark:walk; key:right; wait:350; key:right; "
                           "wait:350; key:right; wait:350; key:left; wait:350; key:left; wait:350; key:left; still:800",
                           setup=HOME + "; " + MOVIE, needs=("movie",)),
        "movie-down": s("Down to Reparto, the saga and Más como esta, and back up", updown(3),
                        setup=HOME + "; " + MOVIE, needs=("movie",)),
        "movie-person": s("A person's page from Reparto, and Back",
                          "mark:open; ok@800; until:String.IsEqual(Container.Property(kodyfin.page),person)@20000; "
                          "still:1500; mark:back; action:back; still:1500",
                          setup=HOME + "; " + MOVIE + "; key:down; still:800", needs=("movie",)),
        "movie-cast": s("two people of Reparto in turn: a person's page, Back, the next one's page, Back "
                        "(the second never shows the first one's photo)",
                        "mark:open; ok@800; until:String.IsEqual(Container.Property(kodyfin.page),person)@20000; "
                        "still:1500; mark:back; action:back; until:Control.HasFocus(800)@10000; still:1200; "
                        "key:right; still:700; mark:next; ok@800; "
                        "until:String.IsEqual(Container.Property(kodyfin.page),person)@20000; still:1500; "
                        "mark:backnext; action:back; still:1500",
                        setup=HOME + "; " + MOVIE + "; key:down; still:800", needs=("movie",)),
        "movie-similar": s("a film of Más como esta opens over the page, and Back",
                           "mark:open; ok@810; until:!String.IsEqual(Container.Property(kodyfin.id),{movie})@20000; "
                           "still:1500; mark:back; action:back; still:1500",
                           setup=HOME + "; " + MOVIE + "; focus:810; still:1200", needs=("movie",)),
        "series-open": s("a series' page opens from Inicio", "mark:open; " + SERIES, setup=HOME, needs=("series",),
                         zoom=TABS),
        "series-back": s("Back from a series' page to Inicio", "mark:back; action:back; still:1200",
                         setup=HOME + "; " + SERIES, needs=("series",), zoom=TABS),
        "series-person": s("A person's page from a series' Reparto, and Back to the series",
                           "mark:open; ok@801; until:String.IsEqual(Container.Property(kodyfin.page),person)@20000; "
                           "still:1500; mark:back; action:back; until:String.IsEqual(Container.Property(kodyfin.page),"
                           "series)@20000; still:1500",
                           setup=HOME + "; " + SERIES + "; focus:801; still:1200", needs=("series",), zoom=TABS),
        "series-similar": s("a title of a series' Más como esta opens over the page, and Back to the series",
                            "mark:open; ok@811; until:!String.IsEqual(Container.Property(kodyfin.id),{series})@20000; "
                            "still:1500; mark:back; action:back; until:String.IsEqual(Container.Property(kodyfin.id),"
                            "{series})@20000; still:1500",
                            setup=HOME + "; " + SERIES + "; focus:811; still:1200", needs=("series",), zoom=TABS),
        # The same, Back as soon as the other title's page has come (its rows still loading): the series'
        # rows and the focus must come back as they were
        "series-similar-quick": s("a title of a series' Más como esta opens, and Back as soon as its page has come",
                                  "mark:open; ok@811; until:!String.IsEmpty(Container.Property(kodyfin.page)) + "
                                  "!String.IsEqual(Container.Property(kodyfin.id),{series})@20000; mark:back; "
                                  "action:back; until:String.IsEqual(Container.Property(kodyfin.id),{series})@20000; "
                                  "still:3000",
                                  setup=HOME + "; " + SERIES + "; focus:811; still:1200", needs=("series",), zoom=TABS),
        # A season other than the series' current one on show (Right along the tabs, then Down), as the
        # user leaves it: the pills and the episodes must stay as they are while pages come and go
        "series-season-back": s("Back from a series' page to Inicio with its second season on show",
                                "mark:back; action:back; until:Window.IsActive(home)@10000; still:1200",
                                setup=HOME + "; " + SERIES + "; key:down; still:900; key:right; still:1500; key:down; "
                                "still:1500", needs=("series",), zoom=TABS),
        # The season pills as the page leaves with the focus on them (their ring too), on the second season:
        # they must fade out whole, as they came (a 9-slice drawn smaller than its borders left a line)
        "series-tabs-back": s("Back from a series' page to Inicio with the focus on its season tabs, on the second "
                              "season", "mark:back; action:back; until:Window.IsActive(home)@10000; still:1200",
                              setup=HOME + "; " + SERIES + "; key:down; still:900; key:right; still:1500",
                              needs=("series",), zoom=TABS),
        # A series' page inside the video window: opened from Mi lista (Container.Update, as Mi lista's rows
        # do) and Back to it through the relay 9902; the page fades in and out under the rail
        "series-from-mylist": s("a series' page opens from Mi lista (inside the video window), and Back to Mi lista",
                                "mark:open; builtin:Container.Update(plugin://plugin.video.kodyfin/?page=item&id="
                                "{series}&kind=series&from=mylist&t={t}); until:String.IsEqual(Container.Property("
                                "kodyfin.page),series)@20000; still:1500; mark:back; action:back; until:String.IsEqual("
                                "Container.Property(kodyfin.page),mylist)@20000; still:1500",
                                setup=HOME + "; " + MYLIST, needs=("series",), zoom=TABS),
        "series-season-person": s("A person's page from Reparto with the series' second season on show, and Back",
                                  "mark:open; ok@801; until:String.IsEqual(Container.Property(kodyfin.page),person)"
                                  "@20000; still:1500; mark:back; action:back; until:String.IsEqual(Container."
                                  "Property(kodyfin.page),series)@20000; still:1500; mark:up; key:up; still:1200",
                                  setup=HOME + "; " + SERIES + "; key:down; still:900; key:right; still:1500; key:down; "
                                  "still:1500; key:down; still:1200", needs=("series",), zoom=TABS),
        "series-rate": s("Valorar on a series: Me gusta, then taken back (dry run)",
                         "mark:open; okbutton:rate; still:800; mark:like; ok@8702; still:1200; "
                         "mark:reopen; okbutton:rate; still:800; mark:unlike; ok@8702; still:1200",
                         setup=HOME + "; " + SERIES + "; pagebutton:rate; still:600", needs=("series",)),
        "series-mylist": s("Mi lista's heart on a series, on and off (dry run)",
                           "mark:on; okbutton:heart; still:1200; mark:off; okbutton:heart; still:1200",
                           setup=HOME + "; " + SERIES + "; pagebutton:heart; still:600", needs=("series",)),
        "series-seen": s("Marcar como vista on a series: its menu, then Back",
                         "mark:open; okbutton:seen; still:1000; mark:close; action:back; still:1000",
                         setup=HOME + "; " + SERIES + "; pagebutton:seen; still:600", needs=("series",)),
        "series-tabs": s("Down to the season tabs, along them, to the episodes and back",
                         "mark:tabs; key:down; still:700; mark:right; key:right; still:1500; key:right; still:1500; "
                         "mark:left; key:left; still:1500; mark:episodes; key:down; still:900; key:right; still:600; "
                         "mark:up; key:up; still:900; key:up; still:900", setup=HOME + "; " + SERIES,
                         needs=("series",), zoom=TABS),
        "series-down": s("Down a series' page (the season tabs, the episodes, Reparto, Más como esta) and back up",
                         updown(4, still=900), setup=HOME + "; " + SERIES, needs=("series",)),
        "series-marks": s("a series page's rows loading again after a mark (kodyfin.marks), the focus on an "
                          "episode", "mark:marks; property:kodyfin.marks={now}; still:2500",
                          setup=HOME + "; " + SERIES + "; key:down; still:700; key:down; still:900; key:right; "
                          "still:700", needs=("series",)),
        "series-refresh": s("a series page loaded again in place (Container.Refresh, after a mark of its own)",
                            "mark:refresh; builtin:Container.Refresh; still:2500",
                            setup=HOME + "; " + SERIES + "; pagebutton:seen; still:600", needs=("series",)),
        "series-menu": s("the item menu on an episode, and Back",
                         "mark:open; key:c; still:1000; mark:close; action:back; still:1000",
                         setup=HOME + "; " + SERIES + "; key:down; still:700; key:down; still:900",
                         needs=("series",)),
        # Inicio: from the carousel, the apps one Down and Seguir viendo two (boards L27 and L28)
        "inicio-down": s("Down Inicio's rows from the carousel (the apps, Seguir viendo, three more) and back up",
                         updown(5), setup=HOME + "; focus:5091; still:1500"),
        "inicio-right": s("Right along Seguir viendo and back (the hero follows)",
                          "mark:right; key:right; wait:400; key:right; wait:400; key:right; still:900; mark:left; "
                          "key:left; wait:400; key:left; wait:400; key:left; still:900",
                          setup=HOME + "; focus:5091; still:1500; key:down; still:900; key:down; still:1200"),
        "inicio-apps": s("Down from the carousel to the apps, Right along them and back, Up to the carousel",
                         "mark:down; key:down; still:900; mark:right; key:right; wait:400; key:right; wait:400; "
                         "key:right; still:900; mark:left; key:left; wait:400; key:left; wait:400; key:left; "
                         "still:900; mark:up; key:up; still:900", setup=HOME + "; focus:5091; still:1500"),
        # The carousel moves on by itself 16 s after the last key (Timers.xml's carousel: 15 s on Ver ficha
        # and System.IdleTime(16)), its next pick in over 600 ms, the list moved 1 to 1.5 s after the fade
        # began (carouselswap), and 16.5 to 17.5 s later the next. A no-op action counts as a key
        # (Input.ExecuteAction resets the idle time, a built-in does not), so the setup ends with one and
        # each recording starts 1.5 to 2 s before its fade; the dots are kept at full size (zoom.png)
        "inicio-carousel": s("Inicio's carousel moving on by itself", "wait:14500; mark:fade; wait:3500; still:900",
                             setup=HOME + "; focus:5091; still:1500; action:noop", zoom=CAROUSEL_DOTS),
        "carousel-twice": s("Inicio's carousel moving on by itself twice: the second fade's pictures were loaded "
                            "while the first pick showed", "wait:14500; mark:first; wait:3500; still:900; "
                            "wait:11000; mark:second; wait:5000; still:900",
                            setup=HOME + "; focus:5091; still:1500; action:noop", zoom=CAROUSEL_DOTS),
        "carousel-wrap": s("Inicio's carousel moving on by itself from its last pick to its first (the dots' row)",
                           "wait:14500; mark:fade; wait:3500; still:900",
                           setup=HOME + "; focus:5091; still:800; builtin:Control.Move(5050,-1); still:1500; "
                           "action:noop", zoom=CAROUSEL_DOTS),
        # The library grid: open, its sort panel, Down its rows, a poster's page and Back, Back
        "grid": s("a library's grid opens from Inicio, Down two rows, a film's page and Back, and Back",
                  "mark:open; builtin:ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=library&id={library}"
                  "&t={t},return); until:String.IsEqual(Container.Property(kodyfin.page),library)@20000; "
                  "still:1500; mark:down; key:down; still:700; key:down; still:700; mark:page; ok@52; "
                  "until:String.IsEqual(Container.Property(kodyfin.page),movie)@20000; still:1500; mark:pageback; "
                  "action:back; still:1500; mark:back; action:back; still:1200", setup=HOME, needs=("library",)),
        "grid-down": s("Down a library's grid three rows and back up", updown(3),
                       setup=HOME + "; " + GRID, needs=("library",)),
        "grid-sort": s("the grid's sort panel opens, a sort, and the grid loads again",
                       "mark:panel; key:up; still:700; ok@8310; still:1000; mark:sort; key:down; still:400; "
                       "ok@9411; still:2500",
                       setup=HOME + "; builtin:ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=library&"
                       "id={library}&t={t},return); until:String.IsEqual(Container.Property(kodyfin.page),library)"
                       "@20000; still:1500", needs=("library",)),
        # Kodyfin Wrapped: its opening from Ajustes' row, a walk through its cards and back, and a card's row
        "wrapped-open": s("Kodyfin Wrapped opens from Ajustes' Tu resumen", "mark:open; ok@2230; "
                          "until:Window.IsVisible(1137)@8000; still:1500", setup=HOME + "; " + WRAPPED_ROW,
                          after="action:back; still:800; " + HOME, watch=WRAPPED_WATCH),
        "wrapped-steps": s("Right through six of Kodyfin Wrapped's cards and Left back", wrapped_steps(6),
                           setup=HOME + "; " + WRAPPED, after="action:back; still:800; " + HOME,
                           watch=WRAPPED_WATCH + ("System.CurrentControlId",)),
        "wrapped-row": s("Tu top 5's row: Down into it, Right along two posters, Up out of it, Right to the next card",
                         "mark:right; key:right; still:900; mark:down; key:down; still:900; mark:along; key:right; "
                         "still:700; key:right; still:700; mark:up; key:up; still:900; mark:next; key:right; still:900",
                         setup=HOME + "; " + WRAPPED, after="action:back; still:800; " + HOME,
                         watch=WRAPPED_WATCH + ("System.CurrentControlId",)),
        # Places
        "mylist": s("Mi lista from Inicio, and Back (to the rail)",
                    "mark:open; builtin:ActivateWindow(Videos,plugin://plugin.video.kodyfin/?page=mylist&t={t},return); "
                    "until:String.IsEqual(Container.Property(kodyfin.page),mylist)@20000; still:1500; "
                    "mark:back; action:back; still:1200", setup=HOME),
        "mylist-down": s("Down Mi lista from Películas to Series and back up", updown(1),
                         setup=HOME + "; " + MYLIST),
        # Juegos (docs/retro.md: the hero, Seguir jugando, Favoritos and a row per system, GamesIncludes.xml):
        # the rows rise under the hero and fall back, the hero following the game in focus
        "games": s("Juegos from Inicio, and Back", "mark:open; " + GAMES + "; mark:back; action:back; still:1200",
                   setup=HOME),
        "games-down": s("Down Juegos' rows (two) and back up", updown(2), setup=HOME + "; " + GAMES),
        "games-right": s("Right along Juegos' first row and back (the hero follows)",
                         "mark:right; key:right; still:700; key:right; still:700; mark:left; key:left; still:700; "
                         "key:left; still:700", setup=HOME + "; " + GAMES),
        # Mi lista's first poster as the page comes, its focus ring and zoom (zoom.png), by each way it opens.
        # The video window keeps its rows' titles from the last opening until a new one's come; FRESH empties
        # them first, as Kodi's start does
        "mylist-rest": s("Mi lista opened by resting on the rail's icon from Inicio (the user's way), its rows holding "
                         "the last opening's titles, then Right into its first row",
                         "mark:rest; key:down; until:String.IsEqual(Container.Property(kodyfin.page),mylist)@20000; "
                         "still:1500; mark:right; key:right; still:1200",
                         setup=HOME + "; " + MYLIST + "; " + HOME + "; key:left; still:800",
                         after="builtin:ActivateWindow(Home); still:1500", zoom=MYLIST_FIRST, watch=MYLIST_WATCH),
        "mylist-rest-right": s("Mi lista opened by resting on the rail's icon from Inicio, then Right into its first row "
                               "300 ms after its page comes (before its rows could load again)",
                               "mark:rest; key:down; until:String.IsEqual(Container.Property(kodyfin.page),mylist)"
                               "@20000; until:String.IsEqual(Container.Property(kodyfin.path),Container.FolderPath)"
                               "@5000; wait:300; mark:right; key:right; still:1500",
                               setup=HOME + "; " + MYLIST + "; " + HOME + "; key:left; still:800",
                               after="builtin:ActivateWindow(Home); still:1500", zoom=MYLIST_FIRST, watch=MYLIST_WATCH),
        # The video window's last listing a film's page (Inicio, a film, Back): Kodi works out every list's
        # path as the window opens with that listing's properties
        "mylist-rest-film": s("Mi lista opened by resting on the rail's icon from Inicio after a film's page, then "
                              "Right into its first row 300 ms after its page comes",
                              "mark:rest; key:down; until:String.IsEqual(Container.Property(kodyfin.page),mylist)"
                              "@20000; until:String.IsEqual(Container.Property(kodyfin.path),Container.FolderPath)"
                              "@5000; wait:300; mark:right; key:right; still:1500",
                              setup=HOME + "; " + MYLIST + "; " + HOME + "; " + MOVIE + "; " + HOME + "; key:left; "
                              "still:800", after="builtin:ActivateWindow(Home); still:1500", needs=("movie",),
                              zoom=MYLIST_FIRST, watch=MYLIST_WATCH),
        "mylist-open-film": s("Mi lista opened from Inicio by ActivateWindow after a film's page, its rows holding the "
                              "last opening's titles", "mark:open; " + MYLIST,
                              setup=HOME + "; " + MYLIST + "; " + HOME + "; " + MOVIE + "; " + HOME, needs=("movie",),
                              zoom=MYLIST_FIRST, watch=MYLIST_WATCH),
        "mylist-rest-first": s("Mi lista opened by resting on the rail's icon, its rows empty (after a skin reload), "
                               "then Right into its first row",
                               "mark:rest; key:down; until:String.IsEqual(Container.Property(kodyfin.page),mylist)"
                               "@20000; still:1500; mark:right; key:right; still:1200",
                               setup=FRESH + "; key:left; still:800", after="builtin:ActivateWindow(Home); still:1500",
                               zoom=MYLIST_FIRST, watch=MYLIST_WATCH),
        "mylist-open": s("Mi lista opened from Inicio by ActivateWindow (the focus to its first row), its rows holding "
                         "the last opening's titles", "mark:open; " + MYLIST, setup=HOME + "; " + MYLIST + "; " + HOME,
                         zoom=MYLIST_FIRST, watch=MYLIST_WATCH),
        "mylist-open-first": s("Mi lista opened from Inicio by ActivateWindow, its rows empty (after a skin reload)",
                               "mark:open; " + MYLIST, setup=FRESH, zoom=MYLIST_FIRST, watch=MYLIST_WATCH),
        "mylist-back": s("Mi lista's first title's page (OK on its poster), and Back to Mi lista",
                         "mark:open; ok@7100; until:[String.IsEqual(Container.Property(kodyfin.page),movie) | "
                         "String.IsEqual(Container.Property(kodyfin.page),series)]@20000; still:1500; mark:back; "
                         "action:back; until:String.IsEqual(Container.Property(kodyfin.page),mylist)@20000; still:1500",
                         setup=HOME + "; " + MYLIST + "; " + MYLIST_ON_FIRST, zoom=MYLIST_FIRST, watch=MYLIST_WATCH),
        "person-down": s("Down a person's page from the filters through its two rows and back up", updown(2),
                         setup=HOME + "; " + MOVIE + "; key:down; still:800; ok@800; "
                         "until:String.IsEqual(Container.Property(kodyfin.page),person)@20000; still:1500; "
                         "until:Control.HasFocus(820)@5000; key:up; still:900", needs=("movie",)),
        "search-down": s("Down Buscar's result rows (for \"ma\") and back up", updown(2),
                         setup=HOME + "; " + SEARCH + "; text:ma; still:3000; focus:810; still:900",
                         after="action:back; still:800; action:back; still:1200"),
        "settings-down": s("Down Ajustes' sections and back up", updown(4, still=600),
                           setup=HOME + "; " + SETTINGS, after="action:back; still:1200"),
        "settings-rows": s("Down the rows of Ajustes' first section and back up", updown(5, still=600),
                           setup=HOME + "; " + SETTINGS + "; key:right; still:800", after="action:back; still:800; "
                           "action:back; still:1200"),
        "search": s("Buscar opens, Back to the rail and Back into the keyboard again",
                    "mark:open; builtin:RunScript(plugin.video.kodyfin,search); "
                    "until:Window.IsActive(script-kodyfin-search.xml)@20000; still:1500; mark:rail; action:back; "
                    "still:800; mark:keys; action:back; still:1500", setup=HOME),
        "search-type": s("letters typed in Buscar: its rows come and change",
                         "mark:type; text:ma; still:2500; mark:more; text:r; still:2500",
                         setup=HOME + "; builtin:RunScript(plugin.video.kodyfin,search); "
                         "until:Window.IsActive(script-kodyfin-search.xml)@20000; still:1500",
                         after="action:back; still:800"),
        "settings": s("Ajustes opens, a section, and Back to the rail", "mark:open; builtin:RunScript(plugin.video.kodyfin,settings); "
                      "until:Window.IsActive(script-kodyfin-settings.xml)@20000; still:1500; mark:down; key:down; "
                      "still:800; key:down; still:800; mark:back; action:back; still:1200", setup=HOME),
        # OK on a section goes into its rows (settingswindow.py's click, then its refresh), Back out of them
        "settings-enter": s("OK into Ajustes' first three sections, each in turn, and Back to the sections",
                            "mark:ok1; ok@100; still:1200; mark:back1; action:back; still:900; key:down; still:900; "
                            "mark:ok2; ok@100; still:1200; mark:back2; action:back; still:900; key:down; still:900; "
                            "mark:ok3; ok@100; still:1200; mark:back3; action:back; still:900",
                            setup=HOME + "; " + SETTINGS, after="builtin:ActivateWindow(Home); still:1500"),
        # The rail (boards L41 to L43): Left from a row's first title and Back at the end of Inicio's way
        # back reach it; resting on an icon opens its place, which takes the focus on its first item (Mi
        # lista's first title 7100, Inicio's first app 5020, Buscar's "a" 4100, Ajustes' first section 100;
        # Left back to the icon), while passing icons with Up and Down opens nothing. The rail must not move
        # between windows.
        # The video window opens again on a page with its last listing's properties until the page's own
        # comes: after Mi lista there, the rail must keep its mark on the place the page was opened from
        "rail-mark": s("Inicio opens a series' page, and later a film's, each right after the video window showed "
                       "Mi lista: the rail's mark stays on Inicio",
                       "mark:series; " + SERIES + "; mark:seriesback; action:back; until:Window.IsActive(home)@10000; "
                       "still:1200; mark:mylist; " + MYLIST + "; mark:home; " + HOME + "; mark:movie; " + MOVIE +
                       "; mark:movieback; action:back; until:Window.IsActive(home)@10000; still:1200",
                       setup=HOME + "; " + MYLIST + "; " + HOME, needs=("movie", "series"), zoom=RAIL),
        "rail-mark-search": s("Buscar opens a film's page right after the video window showed Mi lista: the rail's "
                              "mark stays on Buscar",
                              "mark:open; ok@810; until:String.IsEqual(Container.Property(kodyfin.page),movie)@20000; "
                              "still:1500; mark:back; action:back; until:Window.IsActive(script-kodyfin-search.xml)"
                              "@10000; still:1200",
                              setup=HOME + "; " + MYLIST + "; " + HOME + "; " + SEARCH + "; text:ma; still:3000; "
                              "focus:810; still:900; until:String.IsEqual(Container(810).ListItem.Property(kind),movie)"
                              "@5000", after="builtin:ActivateWindow(Home); still:1500", zoom=RAIL_ALL),
        "rail-left": s("Left from the apps' first tile to the rail, and Right back",
                       "mark:left; key:left; still:900; mark:right; key:right; still:900", setup=HOME),
        "rail-back": s("Back along Inicio's way back (a title, the row's first, Ver ficha) to the rail, and Back into "
                       "Inicio again", "mark:title; action:back; still:900; mark:carousel; action:back; still:900; "
                       "mark:rail; action:back; still:900; mark:again; action:back; still:900",
                       setup=HOME + "; key:right; still:600; key:right; still:600"),
        "rail-pass": s("Up and Down along the rail's icons quickly: only the rail changes, no place opens",
                       "mark:pass; key:down; wait:150; key:down; wait:150; key:down; wait:150; key:up; wait:150; "
                       "key:up; wait:150; key:up; still:1500", setup=HOME + "; key:left; still:800"),
        # Mi lista from the rail and out to Ajustes, resting on each (Ajustes on Pantalla: its first section
        # shows the account); agent/tvmotion records the same on the TV
        "mylist-rail": s("Mi lista opened by resting on the rail, its first title taking the focus, then left for "
                         "Ajustes the same way",
                         "mark:arrive; key:up; still:3500; expect:7100|7200|7300; mark:back; key:left; still:900; "
                         "expect:9002; mark:leave; property:kodyfin.settings.section=display; focus:9005; still:3500",
                         setup=HOME + "; key:left; still:800", after="builtin:ActivateWindow(Home); still:1500"),
        # Inicio's hero (a row in focus, Seguir viendo: keys only, never OK, which plays there) as Inicio leaves
        # and comes back, and Mi lista's as it goes to Ajustes and back (the art's edges: the item pages' frame)
        "hero-page": s("Inicio's hero (Seguir viendo in focus): a film's page opens, and Back to the hero",
                       "mark:open; " + MOVIE + "; mark:back; action:back; still:1500",
                       setup=HOME + "; focus:5091; still:1500; key:down; still:900; key:down; still:1200",
                       needs=("movie",)),
        "rail-hero": s("Inicio's hero (Seguir viendo in focus) to Mi lista on the rail and back to Inicio, each "
                       "taking the focus on its first item",
                       "mark:mylist; key:up; still:2500; expect:7100|7200|7300; key:left; still:900; mark:home; "
                       "key:down; still:2500; expect:5020|5050; mark:left; key:left; still:900; expect:9003",
                       setup=HOME + "; focus:5091; still:1500; key:down; still:900; key:down; still:1200; key:left; "
                       "still:800", after="builtin:ActivateWindow(Home); still:1500"),
        "rail-settings": s("Mi lista to Ajustes on the rail and back to Mi lista (Ajustes on Pantalla: its first "
                           "section shows the account; opened on a section, Ajustes focuses it, so the focus goes back "
                           "to the rail first)",
                           "mark:settings; property:kodyfin.settings.section=display; focus:9005; still:2500; "
                           "focus:9005; still:600; mark:mylist; focus:9002; still:2500; expect:7100|7200|7300",
                           setup=HOME + "; key:left; still:800; key:up; still:2500; key:left; still:900",
                           after="builtin:ActivateWindow(Home); still:1500"),
        # Películas and Series (9006, 9007) open their grid on its first title (52), from Inicio's window and
        # from each other's page of the video window; the rail open (its names) while it has the focus
        "rail-rest": s("Resting on the rail's icons opens Películas, Series, Mi lista, Inicio and Buscar, each taking "
                       "the focus on its first item, and Left back to the icon; passing icons opens nothing",
                       "mark:movies; key:down; until:Control.HasFocus(52)@15000; still:1200; expect:52; key:left; "
                       "still:900; expect:9006; "
                       "mark:shows; key:down; until:Control.HasFocus(52)@15000; still:1200; expect:52; key:left; "
                       "still:900; expect:9007; "
                       "mark:anime; key:down; until:Control.HasFocus(52)@15000; still:1200; expect:52; key:left; "
                       "still:900; expect:9011; "
                       "mark:docs; key:down; until:Control.HasFocus(52)@15000; still:1200; expect:52; key:left; "
                       "still:900; expect:9012; "
                       "mark:home; key:up; wait:150; key:up; wait:150; key:up; wait:150; key:up; "
                       "still:2500; expect:5020|5050; "
                       "key:left; still:900; expect:9003; "
                       "mark:mylist; key:up; still:2500; expect:7100|7200|7300; key:left; still:900; expect:9002; "
                       "mark:search; key:up; still:2500; expect:4100; key:left; still:900; expect:9001; mark:pass; "
                       "key:down; wait:150; key:down; wait:150; key:up; wait:150; key:up; still:2000; expect:9001; "
                       "mark:in; key:right; still:900", setup=HOME + "; key:left; still:800",
                       after="builtin:ActivateWindow(Home); still:1500", zoom=RAIL_ALL),
        # Each place by OK on its icon from another window, as the user does: the place takes the focus on its
        # first item (Ajustes' first section shows the account, so it is left to a check of the focus alone)
        "rail-ok": s("OK on the rail's icons opens Películas, Series, Mi lista, Inicio and Buscar, each taking the "
                     "focus on its first item",
                     "mark:movies; key:down; wait:150; ok@9006; until:Control.HasFocus(52)@15000; still:1200; "
                     "expect:52; key:left; still:900; "
                     "mark:shows; key:down; wait:150; ok@9007; until:Control.HasFocus(52)@15000; still:1200; "
                     "expect:52; key:left; still:900; "
                     "mark:anime; key:down; wait:150; ok@9011; until:Control.HasFocus(52)@15000; still:1200; "
                     "expect:52; key:left; still:900; "
                     "mark:docs; key:down; wait:150; ok@9012; until:Control.HasFocus(52)@15000; still:1200; "
                     "expect:52; key:left; still:900; "
                     "mark:home; key:up; wait:150; key:up; wait:150; key:up; wait:150; key:up; "
                     "wait:150; ok@9003; still:2500; "
                     "expect:5020|5050; key:left; still:900; "
                     "mark:mylist; key:up; wait:150; ok@9002; still:2500; expect:7100|7200|7300; key:left; "
                     "still:900; "
                     "mark:search; key:up; wait:150; ok@9001; still:2500; expect:4100; key:left; still:900",
                     setup=HOME + "; key:left; still:800", after="builtin:ActivateWindow(Home); still:1500", zoom=RAIL),
        # The player, with tools/test_video.py's file only (python tools/test_video.py --pc first): never
        # the server's files, which would write the household's history. The OSD's Siguiente episodio
        # (9205) plays from the server: no OK there.
        "player-osd": s("the OSD opens, Audio y subtítulos' panel opens and closes, the OSD closes",
                        "mark:osd; rpc:Input.ShowOSD; still:900; key:down; wait:300; key:right; wait:300; key:right; "
                        "wait:400; mark:panel; ok@9201; still:1200; "
                        "mark:panelback; action:back; still:900; mark:close; rpc:Input.ShowOSD; still:900",
                        setup=PLAY, after="action:stop; still:1000"),
        "player-toast": s("a toast in the player as the OSD opens (it moves aside, down) and closes (back up)",
                          "rpc:GUI.ShowNotification:{\"title\":\"Kodyfin\",\"message\":\"Prueba de movimiento\","
                          "\"displaytime\":9000}; still:700; mark:down; rpc:Input.ShowOSD; still:900; mark:up; "
                          "rpc:Input.ShowOSD; still:900", setup=PLAY, after="action:stop; still:1000"),
        "player-pause": s("the video paused (the pause screen) and played again",
                          "mark:pause; rpc:Player.PlayPause:{\"playerid\":1}; wait:2500; still:900; mark:play; "
                          "key:space; still:1200", setup=PLAY, after="action:stop; still:1000"),
        "player-stop": s("the video stops and Kodi goes back to the window under it", "mark:stop; action:stop; still:1500",
                         setup=PLAY),
        # Kodi's yes/no dialog (DialogConfirm.xml) with its web server warning, asked by tools/motion_dialogs.py
        # copied into the PC Kodi's profile (it only logs the answer), and closed with Back
        "dialog-warning": s("Kodi's yes/no with its long web server warning opens and closes",
                            "mark:open; builtin:RunScript(special://profile/kodyfin-dialogtest.py,warning); "
                            "until:Window.IsVisible(yesnodialog)@10000; still:800; mark:close; action:back; still:800",
                            setup=HOME, needs=("dialogs",)),
        "dialog-short": s("a short yes/no opens, Right to No, and closes",
                          "mark:open; builtin:RunScript(special://profile/kodyfin-dialogtest.py,short); "
                          "until:Window.IsVisible(yesnodialog)@10000; still:800; mark:right; key:right; still:500; "
                          "mark:close; action:back; still:800", setup=HOME, needs=("dialogs",)),
        # Ours for the run (the PC has none, as dev.py --pc setup leaves it), Kodi's defaults after
        "screensaver": s("the screensaver starts, and a key ends it", "mark:in; builtin:ActivateScreensaver; "
                         "wait:4000; mark:out; key:left; still:1500",
                         setup=HOME + "; setting:screensaver.mode=screensaver.kodyfin",
                         after="setting:screensaver.mode="),
    }


def pick_items(profile=None):
    """A film and a series the PC's plugin opened before (its page cache), read locally."""
    profile = profile or Path(dev.Pc().home) / "userdata" / "addon_data" / "plugin.video.kodyfin"
    found = {"movie": [], "series": []}
    for path in sorted((profile / "pages").glob("item-*.json"), key=lambda p: p.stat().st_mtime, reverse=True):
        try:
            item = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue
        kind = {"Movie": "movie", "Series": "series"}.get(item.get("Type"))
        if kind:
            # Leer más needs a plot the page cuts; a trailer gives the row its widest buttons; the season
            # scenarios move to a second season (the seasons the page kept, pages/seasons-<id>.json)
            score = (len(item.get("Overview") or "") > 330) + bool(item.get("RemoteTrailers"))
            if kind == "series":
                try:
                    seasons = json.loads((profile / "pages" / "seasons-{}.json".format(item["Id"])).read_text(
                        encoding="utf-8"))
                except (OSError, ValueError):
                    seasons = []
                score += 4 * (len(seasons) > 1 if isinstance(seasons, list) else 0)
            found[kind].append((score, item["Id"]))
    picked = {kind: max(entries)[1] for kind, entries in found.items() if entries}
    try:  # a films library, for the grid (Inicio's Bibliotecas opens the same)
        views = json.loads((profile / "pages" / "views.json").read_text(encoding="utf-8"))
        picked["library"] = next(view["Id"] for view in views if view.get("CollectionType") == "movies")
    except (OSError, ValueError, StopIteration, TypeError, KeyError):
        pass
    return picked


# ----- the analysis --------------------------------------------------------------------------------

def luma(frames):
    return (frames[..., 0] * 0.299 + frames[..., 1] * 0.587 + frames[..., 2] * 0.114).astype(np.float32)


def cell_mean(array):
    """Mean over CELL x CELL cells of (..., H, W)."""
    h, w = array.shape[-2] // CELL, array.shape[-1] // CELL
    array = array[..., :h * CELL, :w * CELL]
    return array.reshape(array.shape[:-2] + (h, CELL, w, CELL)).mean(axis=(-3, -1))


def regions(mask):
    """Connected areas of True cells (8 neighbours): lists of (row, column)."""
    seen = np.zeros_like(mask, dtype=bool)
    found = []
    for start in zip(*np.nonzero(mask)):
        if seen[start]:
            continue
        stack, cells = [start], []
        seen[start] = True
        while stack:
            r, c = stack.pop()
            cells.append((r, c))
            for dr in (-1, 0, 1):
                for dc in (-1, 0, 1):
                    nr, nc = r + dr, c + dc
                    if 0 <= nr < mask.shape[0] and 0 <= nc < mask.shape[1] and mask[nr, nc] and not seen[nr, nc]:
                        seen[nr, nc] = True
                        stack.append((nr, nc))
        found.append(cells)
    return found


def bbox(cells):
    rows, cols = [int(r) for r, _ in cells], [int(c) for _, c in cells]
    return min(rows), min(cols), max(rows) + 1, max(cols) + 1


def shift_of(before, after, box):
    """(dy, dx) in kept pixels when after's box is before's content moved, else None."""
    r0, c0, r1, c1 = box
    margin = 12
    y0, x0 = max(0, r0 * CELL - margin), max(0, c0 * CELL - margin)
    y1, x1 = min(before.shape[0], r1 * CELL + margin), min(before.shape[1], c1 * CELL + margin)
    a, b = before[y0:y1, x0:x1], after[y0:y1, x0:x1]
    if a.shape[0] < 8 or a.shape[1] < 8:
        return None
    fa, fb = np.fft.fft2(a - a.mean()), np.fft.fft2(b - b.mean())
    cross = fb * np.conj(fa)
    peak = np.fft.ifft2(cross / (np.abs(cross) + 1e-6)).real
    dy, dx = np.unravel_index(np.argmax(peak), peak.shape)
    dy = dy - a.shape[0] if dy > a.shape[0] // 2 else dy
    dx = dx - a.shape[1] if dx > a.shape[1] // 2 else dx
    if (dy, dx) == (0, 0):
        return None
    inner = (slice(abs(dy), a.shape[0] - abs(dy) or None), slice(abs(dx), a.shape[1] - abs(dx) or None))
    raw = np.abs(b - a)[inner].mean()
    moved = np.abs(b - np.roll(a, (dy, dx), axis=(0, 1)))[inner].mean()
    return (int(dy), int(dx)) if raw > 0 and moved < (1 - SHIFT_GAIN) * raw else None


def motion_of(before, after, box):
    """(dy, dx, fit): the shift, in kept pixels, that best turns before's box into after's, and the
    share of the box's changed cells it explains (0 when no shift explains any). Phase correlation
    (windowed, so the box's edges weigh little) proposes its highest peaks but (0, 0); each is tried
    on every changed cell. A layer that moves while others fade or stand (Inicio's rows under its
    hero) still counts: the static part's peak sits at (0, 0), and the cells the move explains are
    what is weighed."""
    r0, c0, r1, c1 = box
    a, b = before[r0 * CELL:r1 * CELL, c0 * CELL:c1 * CELL], after[r0 * CELL:r1 * CELL, c0 * CELL:c1 * CELL]
    if a.shape[0] < 16 or a.shape[1] < 16:
        return 0, 0, 0.0
    window = np.outer(np.hanning(a.shape[0]), np.hanning(a.shape[1]))
    fa, fb = np.fft.fft2((a - a.mean()) * window), np.fft.fft2((b - b.mean()) * window)
    cross = fb * np.conj(fa)
    peak = np.fft.ifft2(cross / (np.abs(cross) + 1e-6)).real
    # Only cells with some texture weigh: a fading scrim or ground (a smooth gradient) changes as if
    # it had moved, any shift along it explaining it as well as a fade
    textured = np.sqrt(np.maximum(cell_mean(a * a) - cell_mean(a) ** 2, 0)) >= TEXTURE
    changed = (cell_mean(np.abs(b - a)) >= STILL) & textured
    if changed.sum() < GLIDE_CELLS:
        return 0, 0, 0.0
    best = (0, 0, 0.0)
    for index in np.argsort(peak.ravel())[::-1][:12]:
        dy, dx = (int(value) for value in np.unravel_index(index, peak.shape))
        dy = dy - a.shape[0] if dy > a.shape[0] // 2 else dy
        dx = dx - a.shape[1] if dx > a.shape[1] // 2 else dx
        if (dy, dx) == (0, 0) or 2 * abs(dy) >= a.shape[0] - 4 or 2 * abs(dx) >= a.shape[1] - 4:
            continue
        moved = cell_mean(np.abs(b - np.roll(a, (dy, dx), axis=(0, 1))))
        raw = cell_mean(np.abs(b - a))
        # the cells the roll wrapped round are no evidence either way
        valid = np.ones_like(changed)
        cy, cx = -(-abs(dy) // CELL), -(-abs(dx) // CELL)
        if cy:
            valid[:cy] = valid[-cy:] = False
        if cx:
            valid[:, :cx] = valid[:, -cx:] = False
        counted = changed & valid
        explained = counted & (moved < 0.5 * raw)
        if explained.sum() < GLIDE_CELLS:
            continue
        share = float(explained.sum()) / counted.sum()
        if share > best[2]:
            best = (dy, dx, share)
    return best


def curve_of(times, steps):
    """A move's curve from the frames that made it: times[0] the frame before it, times[k] the frame
    that moved steps[k - 1]. Where in the move's time its travel happened, the centre of its speed
    (each frame's distance at the middle of its time), as a share of the time from the frame before
    the move to its last moving one: cubic ease-out puts it at a quarter, ease-in at three quarters,
    linear and in-and-out at half. A capture of 20 to 30 frames a second gets five to seven frames of
    a 240 ms move, each stamped within a Kodi frame or so of when it was drawn: too few, and too
    unsure, to read the curve off the fastest frame or fit a tween, but the centre stays put.
    Returns (name, centre)."""
    if len(steps) < 2:
        return "in one frame: a jump", 0.0
    total = sum(abs(step) for step in steps)
    span = times[-1] - times[0]
    if not total or span <= 0:
        return "still", 0.0
    centre = sum(abs(step) * ((times[k] + times[k + 1]) / 2 - times[0]) for k, step in enumerate(steps)) / total / span
    if centre < 0.375:
        return "eases out", centre
    if centre > 0.625:
        return "eases in: stops dead", centre
    return "even (in and out)", centre


class Run:
    """A recording and what it found."""

    def __init__(self, name, frames, times, focus, marks, expectations, size, presses=()):
        self.name, self.frames, self.times = name, frames, times
        self.focus, self.marks, self.expectations, self.size = focus, marks, expectations, size
        self.presses = list(presses)  # (time, "mark#n"): the n-th press after mark
        self.findings, self.glides = [], []

    def ms(self, frame_or_time, is_time=False):
        """Time from the last mark or press before it, as "label +123 ms"."""
        moment = frame_or_time if is_time else self.times[frame_or_time]
        before = sorted(mark for mark in self.marks + self.presses if mark[0] <= moment)
        if not before:
            return "{:+.0f} ms".format((moment - self.times[0]) * 1000)
        mark = before[-1]
        return "{} {:+.0f} ms".format(mark[1], (moment - mark[0]) * 1000)

    def screen_box(self, box):
        """A cell box in the TV's 1920x1080 pixels."""
        r0, c0, r1, c1 = box
        sx, sy = 1920.0 / self.frames.shape[2], 1080.0 / self.frames.shape[1]
        return (int(c0 * CELL * sx), int(r0 * CELL * sy), int(c1 * CELL * sx), int(r1 * CELL * sy))

    def area(self, cells, shape):
        return 100.0 * len(cells) / (shape[0] * shape[1])

    def analyse(self, verbose=False):
        light = luma(self.frames.astype(np.float32))
        n = len(light)
        step = np.zeros((n,) + cell_mean(light[0]).shape, dtype=np.float32)
        for i in range(1, n):
            step[i] = cell_mean(np.abs(light[i] - light[i - 1]))
        shape = step.shape[1:]
        minor = 0
        # Cuts and shifts: a change in one frame, the cell still before and after
        for i in range(1, n):
            still_before = np.all(step[max(1, i - 2):i] < STILL, axis=0) if i > 1 else np.ones(shape, bool)
            after = step[i + 1:i + 3]
            if len(after) < 2:
                continue
            mask = (step[i] >= CUT) & still_before & np.all(after < STILL, axis=0)
            for cells in regions(mask):
                area = self.area(cells, shape)
                box = bbox(cells)
                moved = shift_of(light[i - 1], light[i], box)
                kind = "shift" if moved else "cut"
                if area < MIN_AREA:
                    minor += 1
                    if not verbose:
                        continue
                    kind = "minor " + kind
                detail = "moved {:+d},{:+d} px".format(int(moved[1] * SCALE * 1920 / self.size[0]),
                                                       int(moved[0] * SCALE * 1080 / self.size[1])) if moved else ""
                self.findings.append({"kind": kind, "frame": i, "area": area, "box": box, "detail": detail})
        # Flashes: a cell leaves its look and comes back to it within FLASH_FRAMES
        signature = self._signatures(light)
        starts = np.zeros((n,) + shape, dtype=np.int16)
        peak = np.full((n,) + shape, -1.0, dtype=np.float32)
        for lag in range(1, FLASH_FRAMES + 1):
            if lag >= n:
                break
            distance = np.abs(signature[lag:] - signature[:-lag]).mean(axis=-1)  # (n - lag, h, w)
            back = np.zeros((n,) + shape, dtype=bool)
            stays = np.ones((n - lag,) + shape, dtype=bool)
            for extra in (1, 2):  # still once back
                later = np.zeros((n - lag,) + shape, dtype=np.float32)
                later[:n - lag - extra] = step[lag + extra:]
                stays &= later < STILL
            back[:n - lag] = (distance <= BACK) & (peak[:n - lag] >= FLASH) & stays
            fresh = back & (starts == 0)
            starts[fresh] = lag
            peak[:n - lag] = np.maximum(peak[:n - lag], distance)
        for s in range(1, n - 1):
            mask = (starts[s] > 0) & (step[s] < STILL) & (step[s + 1] >= STILL)
            for cells in regions(mask):
                area = self.area(cells, shape)
                if area < MIN_AREA:
                    minor += 1
                    if not verbose:
                        continue
                lags = sorted(int(starts[s][cell]) for cell in cells)
                lag = lags[len(lags) // 2]
                box = bbox(cells)
                r0, c0, r1, c1 = box
                region = (slice(r0 * CELL, r1 * CELL), slice(c0 * CELL, c1 * CELL))
                during = min(light[k][region].mean() for k in range(s + 1, min(n, s + lag)))
                dark = during < light[s][region].mean() - 20
                self.findings.append({
                    "kind": "flash" if area >= MIN_AREA else "minor flash", "frame": s + 1, "area": area,
                    "box": box, "back": s + lag,
                    "detail": "back after {:.0f} ms{}".format((self.times[min(n - 1, s + lag)] - self.times[s]) * 1000,
                                                             ", went dark" if dark else "")})
        self._focus_findings()
        self._stall_findings()
        self.findings.sort(key=lambda found: found["time"] if "time" in found else self.times[found["frame"]])
        self.glides = [self._glide(k, light, step) for k in range(len(self.presses))]
        return minor

    # ----- glides: how each press moved the screen -----

    def _glide(self, k, light, step):
        """Press k's frames, from the press to GLIDE_SPAN later or the next press: in each, the share
        of the screen that changed and the shift that explains it; then the move's travel along its
        axis (TV pixels), its time, its speed frame by frame and its curve."""
        when, label = self.presses[k]
        end = when + GLIDE_SPAN
        if k + 1 < len(self.presses):
            end = min(end, self.presses[k + 1][0])
        frames = []
        for i in range(1, len(self.times)):
            if self.times[i] <= when:
                continue
            if self.times[i] > end:
                break
            changed = step[i] >= STILL
            area = 100.0 * changed.mean()
            entry = {"frame": i, "dy": 0, "dx": 0, "fit": 0.0, "area": area}
            if area >= GLIDE_AREA:
                rows, cols = np.nonzero(changed.any(axis=1))[0], np.nonzero(changed.any(axis=0))[0]
                box = (int(rows[0]), int(cols[0]), int(rows[-1]) + 1, int(cols[-1]) + 1)
                entry["dy"], entry["dx"], entry["fit"] = motion_of(light[i - 1], light[i], box)
            frames.append(entry)
        # What jumped meanwhile (the findings above): a cut on the way back that the way there lacks
        # is an asymmetry as much as a curve is (a card's zoom snapping back as the focus leaves)
        jumps = sorted(found["kind"] for found in self.findings if found["kind"] in ("cut", "shift", "flash")
                       and when <= self.times[found["frame"]] <= end
                       and self.times[found.get("back", found["frame"])] <= end)  # a flash back within it
        glide = {"label": label, "time": when, "frames": frames, "jumps": jumps}
        changing = [entry for entry in frames if entry["area"] >= GLIDE_AREA]
        if not changing:
            glide["about"] = "nothing changed" + ("" if not jumps else " but " + ", ".join(jumps))
            return glide
        glide["latency"] = self.times[changing[0]["frame"]] - when
        moving = [entry for entry in changing if entry["fit"] >= GLIDE_FIT and (entry["dy"] or entry["dx"])]
        span = self.times[changing[-1]["frame"]] - self.times[changing[0]["frame"] - 1]
        glide["changing_ms"] = span * 1000
        if not moving:
            glide["about"] = "changed for {:.0f} ms without moving (fades, pictures){}".format(
                span * 1000, "" if not jumps else "; " + ", ".join(jumps))
            return glide
        vertical = sum(abs(entry["dy"]) for entry in moving) >= sum(abs(entry["dx"]) for entry in moving)
        axis, scale = ("dy", SCALE * 1080.0 / self.size[1]) if vertical else ("dx", SCALE * 1920.0 / self.size[0])
        across = "dx" if vertical else "dy"
        # A shift well off the move's axis is no part of it (a frame where a fade and a cut happened
        # to match some diagonal shift)
        moving = [entry for entry in moving if abs(entry[across]) * 4 <= abs(entry[axis])]
        if not moving:
            glide["about"] = "changed for {:.0f} ms without moving along one axis{}".format(
                span * 1000, "" if not jumps else "; " + ", ".join(jumps))
            return glide
        sign = 1 if sum(entry[axis] for entry in moving) > 0 else -1
        # The move: its frames from the first to the last that moved its way (a still or faded frame
        # inside it counts as speed 0, a jolt the other way as what it is)
        ways = [index for index, entry in enumerate(frames) if entry in moving and entry[axis] * sign > 0]
        # The press's first frame often mixes what changes at once (the hero's text cut, a row fading
        # in, the focus ring) with the move's start, and some shift half matches it: a first step that
        # explains little of its frame and is three times the next one's is that (a true one explains
        # most of it: a slide's first frame, however long, 0.9)
        if (len(ways) >= 2 and ways[1] == ways[0] + 1 and frames[ways[0]]["fit"] < 0.6
                and abs(frames[ways[0]][axis]) > 3 * abs(frames[ways[1]][axis])):
            moving = [entry for entry in moving if entry is not frames[ways[0]]]
            ways = ways[1:]
        first, last = ways[0], ways[-1]
        steps = [entry[axis] * scale if entry in moving else 0.0 for entry in frames[first:last + 1]]
        travel = sum(steps)
        moments = [self.times[frames[first]["frame"] - 1]] + [self.times[entry["frame"]] for entry in frames[first:last + 1]]
        glide["curve"], glide["centre"] = curve_of(moments, steps)
        glide.update({"axis": "vertical" if vertical else "horizontal", "travel": travel, "steps": steps,
                      "move_ms": (moments[-1] - moments[0]) * 1000, "start_ms": (moments[0] - when) * 1000})
        glide["about"] = "{} {:+.0f} px in {:.0f} ms, {} (centre {:.2f}): {}{}".format(
            glide["axis"], travel, glide["move_ms"], glide["curve"], glide["centre"],
            " ".join("{:+.0f}".format(distance) for distance in steps), "" if not jumps else "; " + ", ".join(jumps))
        return glide

    def mirrors(self):
        """Each press after mark:up against the press after mark:down it undoes (the last down with
        the first up), and the same for left against right."""
        lines = []
        for there, back in (("down", "up"), ("right", "left")):
            # A press that changed nothing (the last row reached) has nothing to mirror
            going = [glide for glide in self.glides if glide["label"].split("#")[0] == there
                     and glide["about"] != "nothing changed"]
            coming = [glide for glide in self.glides if glide["label"].split("#")[0] == back
                      and glide["about"] != "nothing changed"]
            for out, home in zip(reversed(going), coming):
                # The same curve the other way (their centres within the capture's unsureness, a
                # fifth: Kodi's playback of an ease-out puts it half the move later), as far, and
                # with the same cuts and shifts (flashes come and go with what a slide passes over)
                same = abs(out.get("centre", 0) - home.get("centre", 0)) <= 0.2 and abs(
                    out.get("travel", 0) + home.get("travel", 0)) <= 0.1 * max(1.0, abs(out.get("travel", 0))) and (
                    [kind for kind in out["jumps"] if kind != "flash"] == [kind for kind in home["jumps"] if kind != "flash"])
                lines.append("{:<8} {:<8} {}  |  {:<8} {}{}".format(
                    "mirrors" if same else "differs", out["label"], out.get("about", ""), home["label"],
                    home.get("about", ""), "" if same else "  <-"))
        return lines

    def _stall_findings(self):
        """Frames that came late: PrintWindow waits for Kodi's window, so a gap between two frames is
        Kodi's drawing thread waiting (a page's listing: CGUIDialogBusy::WaitOnEvent holds it up to
        100 ms before the busy dialog), whatever was moving then jumped. Gaps under STALL beyond the
        run's usual one are the machine's own noise."""
        if len(self.times) < 3:
            return
        gaps = sorted(later - earlier for earlier, later in zip(self.times, self.times[1:]))
        usual = gaps[len(gaps) // 2]
        start = self.marks[0][0] if self.marks else self.times[0]
        for earlier, later in zip(self.times, self.times[1:]):
            if earlier >= start - 0.05 and later - earlier - usual >= STALL:
                self.findings.append({"kind": "stall", "time": earlier, "gap": later - earlier,
                                      "detail": "no frame for {:.0f} ms (usually {:.0f}): Kodi drew nothing".format(
                                          (later - earlier) * 1000, usual * 1000)})

    def _signatures(self, light):
        """Each cell as the mean of its four quarters: enough to tell a look from another."""
        half = CELL // 2
        h, w = light.shape[1] // CELL, light.shape[2] // CELL
        cropped = light[:, :h * CELL, :w * CELL]
        quarters = cropped.reshape(len(light), h, 2, half, w, 2, half).mean(axis=(3, 6))
        return quarters.transpose(0, 1, 3, 2, 4).reshape(len(light), h, w, 4)

    def _focus_findings(self):
        start = self.marks[0][0] if self.marks else (self.times[0] if self.times else 0)
        log = [entry for entry in self.focus if entry[0] >= start - 0.05]
        empty_since = None
        for when, window, control, name, busy in log:
            if control == "" and empty_since is None:
                empty_since = (when, window, busy)
            elif control != "" and empty_since is not None:
                self.findings.append({"kind": "focus", "time": empty_since[0],
                                      "detail": "no control focused for {:.0f} ms in window {}{}".format(
                                          (when - empty_since[0]) * 1000, empty_since[1],
                                          " (busy dialog)" if empty_since[2] else "")})
                empty_since = None
        if empty_since is not None:
            self.findings.append({"kind": "focus", "time": empty_since[0],
                                  "detail": "no control focused from here to the end, window {}".format(empty_since[1])})
        # Back and forth: A, B, A within a second
        changes = []
        for entry in log:
            if entry[2] and (not changes or changes[-1][2] != entry[2]):
                changes.append(entry)
        for first, middle, last in zip(changes, changes[1:], changes[2:]):
            if first[2] == last[2] and last[0] - middle[0] < 1.0:
                self.findings.append({"kind": "focus", "time": middle[0],
                                      "detail": "focus went {} -> {} -> {} ({:.0f} ms away)".format(
                                          first[2], middle[2], last[2], (last[0] - middle[0]) * 1000)})
        for when, now, wanted in self.expectations:
            self.findings.append({"kind": "focus", "time": when,
                                  "detail": "focus on {!r}, expected {}".format(now, " or ".join(wanted))})

    # ----- evidence -----

    def save(self, folder, verbose=False):
        folder.mkdir(parents=True, exist_ok=True)
        lines = ["{}: {} frames in {:.1f} s ({:.0f} a second), window {}x{}".format(
            self.name, len(self.frames), self.times[-1] - self.times[0], len(self.frames) / max(
                0.001, self.times[-1] - self.times[0]), *self.size)]
        for number, found in enumerate(self.findings, 1):
            if "frame" in found:
                found["at"] = self.ms(found["frame"])
                found["where"] = self.screen_box(found["box"])
                name = "{:02d}-{}.png".format(number, found["kind"].replace(" ", "-"))
                self._strip(found, folder / name)
                found["evidence"] = str(folder / name)
                lines.append("{:<12} {:<28} {:5.1f} %  x{} y{} to x{} y{}  {}  [{}]".format(
                    found["kind"], found["at"], found["area"], *found["where"], found["detail"], name))
            else:
                found["at"] = self.ms(found["time"], is_time=True)
                lines.append("{:<12} {:<28} {}".format(found["kind"], found["at"], found["detail"]))
        if not self.findings:
            lines.append("nothing jumped")
        if self.glides:
            lines.append("")
            for glide in self.glides:
                lines.append("glide    {:<10} {}{}".format(glide["label"], glide["about"], "  (from +{:.0f} ms)".format(
                    glide["start_ms"]) if "start_ms" in glide else ""))
            lines.extend(self.mirrors())
            self._glide_chart(folder / "glides.png")
            (folder / "glides.json").write_text(json.dumps(self.glides, indent=1), encoding="utf-8")
        lines.append("")
        lines.append("focus: " + " | ".join(self._focus_story()))
        self._timeline(folder / "timeline.png")
        (folder / "report.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
        (folder / "findings.json").write_text(json.dumps(
            [{key: value for key, value in found.items() if key != "box"} for found in self.findings],
            indent=1, ensure_ascii=False), encoding="utf-8")
        return lines

    def _focus_story(self):
        story, last = [], None
        for when, window, control, name, busy in self.focus:
            state = (window, control, busy)
            if state != last:
                story.append("{} {}:{}{}".format(self.ms(when, is_time=True), window, control or "(none)",
                                                 " busy" if busy else ""))
                last = state
        return story

    def _thumb(self, index, box=None, size=(320, 180)):
        image = Image.fromarray(self.frames[index]).resize(size, Image.BILINEAR)
        draw = ImageDraw.Draw(image)
        if box:
            r0, c0, r1, c1 = box
            sx, sy = size[0] / self.frames.shape[2], size[1] / self.frames.shape[1]
            draw.rectangle([c0 * CELL * sx, r0 * CELL * sy, c1 * CELL * sx - 1, r1 * CELL * sy - 1], outline=(255, 40, 40),
                           width=2)
        return image

    def _strip(self, found, path):
        first, last = max(0, found["frame"] - 3), min(len(self.frames) - 1, found["frame"] + 4)
        if "back" in found:
            last = min(len(self.frames) - 1, max(last, found["back"] + 1))
            indices = sorted(set(list(range(first, found["frame"] + 3)) + [
                (found["frame"] + found["back"]) // 2, found["back"], last]))
        else:
            indices = list(range(first, last + 1))
        width, height = 320, 180
        sheet = Image.new("RGB", (width * len(indices), height + 22), (20, 20, 20))
        draw = ImageDraw.Draw(sheet)
        for column, index in enumerate(indices):
            sheet.paste(self._thumb(index, found["box"] if index >= found["frame"] else None), (column * width, 0))
            draw.text((column * width + 6, height + 4), "#{} {}".format(index, self.ms(index)), fill=(230, 230, 230))
        sheet.save(path)

    def _glide_chart(self, path, span_ms=700, height=70):
        """A row per press: each frame's speed along the move's axis as a bar at its time after the
        press (blue for content going up or left, orange for down or right), grey where the screen
        changed without moving; a down and the up that mirrors it should draw the same bars."""
        speeds = [abs(entry[glide.get("axis") == "horizontal" and "dx" or "dy"]) / max(
            0.001, self.times[entry["frame"]] - self.times[entry["frame"] - 1])
            for glide in self.glides for entry in glide["frames"] if entry["fit"] >= GLIDE_FIT]
        top = max(speeds) if speeds else 1.0
        left, width = 150, span_ms
        sheet = Image.new("RGB", (left + width + 10, height * len(self.glides) + 20), (20, 20, 20))
        draw = ImageDraw.Draw(sheet)
        for row, glide in enumerate(self.glides):
            base = row * height + height - 6
            draw.text((6, base - height + 14), glide["label"], fill=(230, 230, 230))
            draw.text((6, base - height + 30), glide.get("curve", ""), fill=(160, 160, 160))
            draw.line([(left, base), (left + width, base)], fill=(70, 70, 70))
            axis = "dx" if glide.get("axis") == "horizontal" else "dy"
            for entry in glide["frames"]:
                at = (self.times[entry["frame"] - 1] - glide["time"]) * 1000
                to = (self.times[entry["frame"]] - glide["time"]) * 1000
                if at >= span_ms:
                    break
                x0, x1 = left + int(at), left + max(int(at) + 1, int(min(to, span_ms)) - 1)
                if entry["fit"] >= GLIDE_FIT and entry[axis]:
                    speed = abs(entry[axis]) / max(0.001, self.times[entry["frame"]] - self.times[entry["frame"] - 1])
                    tall = int((height - 16) * speed / top)
                    colour = (90, 150, 255) if entry[axis] < 0 else (255, 160, 60)
                    draw.rectangle([x0, base - tall, x1, base], fill=colour)
                elif entry["area"] >= GLIDE_AREA:
                    draw.rectangle([x0, base - 6, x1, base], fill=(130, 130, 130))
        for tick in range(0, span_ms + 1, 100):
            draw.text((left + tick, height * len(self.glides) + 4), str(tick), fill=(160, 160, 160))
        sheet.save(path)

    def _timeline(self, path, columns=8, most=48):
        start = 0
        if self.marks:
            start = next((i for i, when in enumerate(self.times) if when >= self.marks[0][0] - 0.2), 0)
        indices = list(range(start, len(self.frames)))
        if len(indices) > most:
            stride = len(indices) / float(most)
            indices = [indices[int(k * stride)] for k in range(most)]
        width, height = 240, 135
        rows = (len(indices) + columns - 1) // columns
        sheet = Image.new("RGB", (width * columns, (height + 18) * rows), (20, 20, 20))
        draw = ImageDraw.Draw(sheet)
        for k, index in enumerate(indices):
            x, y = (k % columns) * width, (k // columns) * (height + 18)
            sheet.paste(self._thumb(index, size=(width, height)), (x, y))
            draw.text((x + 4, y + height + 3), "#{} {}".format(index, self.ms(index)), fill=(230, 230, 230))
        sheet.save(path)


def zoom_sheet(folder, zooms, times, marks):
    """The zoom area at the window's own size, frame by frame from 200 ms before the first mark, left to
    right and down in a sheet about as tall as wide, each frame labelled with the time since the last mark
    (zoom.png): what is too small for the findings (a line across a pill, the rail's marked place)."""
    start = marks[0][0] - 0.2 if marks else times[0]
    chosen = [index for index, moment in enumerate(times) if moment >= start]
    if not chosen:
        return None
    height, width = zooms[0].shape[:2]
    cell_width, cell_height = width + 8, height + 14
    columns = max(1, min(len(chosen), round((len(chosen) * cell_height / cell_width) ** 0.5)))
    rows = (len(chosen) + columns - 1) // columns
    sheet = Image.new("RGB", (columns * cell_width, rows * cell_height), (255, 0, 255))
    draw = ImageDraw.Draw(sheet)
    cells = []
    for place, index in enumerate(chosen):
        x, y = (place % columns) * cell_width, (place // columns) * cell_height
        sheet.paste(Image.fromarray(zooms[index]), (x, y + 14))
        moment, mark = next(((t, m) for t, m in reversed(marks) if t <= times[index]), marks[0] if marks else (start, ""))
        draw.text((x + 2, y + 1), "{} {:+.0f} ms".format(mark, (times[index] - moment) * 1000), fill=(255, 255, 0))
        cells.append({"mark": mark, "ms": round((times[index] - moment) * 1000), "box": [x, y + 14, width, height]})
    path = folder / "zoom.png"
    sheet.save(path)
    # Each frame's place in the sheet and its time, for measuring them
    (folder / "zoom.json").write_text(json.dumps(cells), encoding="utf-8")
    return path


def watch_story(run, watched):
    """What the watched infolabels said, as they changed: each sample that changed one, with its time from
    the last mark or press, the first one whole."""
    lines, last = [], {}
    for when, values in watched:
        changed = ["{}={}".format(name, value) for name, value in values.items() if last.get(name) != value]
        if changed:
            lines.append("watch {}: {}".format(run.ms(when, is_time=True), "  ".join(changed)))
        last = values
    return lines


def record(name, setup, steps, values, keep=False, verbose=False, after="", zoom=None, watch=()):
    """Run the setup, then the steps while recording, then after (not recorded: putting back what the
    setup changed); analyse; save the evidence. Returns the folder and the report's lines. zoom: an area
    (x, y, w, h in TV px) also kept at full size, frame by frame (zoom.png); watch: infolabels (a ? before
    a condition) polled with the focus, their changes in the report."""
    grabber = Grabber()
    grabber.zoom = zoom
    context = {"values": values, "buttons": {}, "expectations": []}
    for step in parse(setup):
        run_step(step, grabber, context)
    recorder, poller = Recorder(grabber), FocusPoller(watch)
    marks, presses, counts = [], [], {}
    poller.start()
    recorder.start()
    grabber.recorder = recorder
    time.sleep(0.3)  # what the screen was before
    try:
        for step in parse(steps):
            if step.startswith("mark:"):
                marks.append((time.perf_counter(), step[5:]))
            kind = step.split(":", 1)[0].split("@", 1)[0]
            if kind in INPUT_STEPS:
                mark = marks[-1][1] if marks else "start"
                counts[mark] = counts.get(mark, 0) + 1
                presses.append((time.perf_counter(), "{}#{}".format(mark, counts[mark])))
            run_step(step, grabber, context)
        time.sleep(0.3)
    finally:
        grabber.recorder = None
        recorder.stop()
        poller.stop()
        for step in parse(after):
            run_step(step, grabber, context)
    frames = np.stack(recorder.frames)
    run = Run(name, frames, recorder.times, poller.log, marks, context["expectations"],
              (grabber.width, grabber.height), presses)
    run.analyse(verbose)
    folder = OUT / "{}-{}".format(datetime.now().strftime("%Y%m%d-%H%M%S"), name)
    lines = run.save(folder, verbose)
    if poller.watched:
        story = watch_story(run, poller.watched)
        lines.extend(story)
        with open(folder / "report.txt", "a", encoding="utf-8") as report:
            report.write("\n".join(story) + "\n")
    if recorder.zooms:
        lines.append("zoom: {}".format(zoom_sheet(folder, recorder.zooms, recorder.times, marks)))
    if keep:
        extra = {"zooms": np.stack(recorder.zooms)} if recorder.zooms else {}
        np.savez_compressed(folder / "frames.npz", frames=frames, times=np.array(recorder.times), **extra)
        (folder / "run.json").write_text(json.dumps({"name": name, "focus": poller.log, "marks": marks,
                                                     "presses": presses, "expectations": context["expectations"],
                                                     "size": [grabber.width, grabber.height],
                                                     "watch": poller.watched}), encoding="utf-8")
    return folder, lines


def analyse_again(folder, verbose=False):
    folder = Path(folder)
    kept = np.load(folder / "frames.npz")
    meta = json.loads((folder / "run.json").read_text(encoding="utf-8"))
    run = Run(meta["name"], kept["frames"], list(kept["times"]), [tuple(entry) for entry in meta["focus"]],
              [tuple(mark) for mark in meta["marks"]], [tuple(entry) for entry in meta["expectations"]],
              tuple(meta["size"]), [tuple(press) for press in meta.get("presses", [])])
    run.analyse(verbose)
    return run.save(folder, verbose)


# ----- Kodi's CPU ----------------------------------------------------------------------------------

def kodi_process():
    import psutil
    for process in psutil.process_iter(["name"]):
        if (process.info["name"] or "").lower() == "kodi.exe":
            return process
    sys.exit("Kodi is not running")


class FpsSampler(threading.Thread):
    def __init__(self):
        super().__init__(daemon=True)
        self.values, self.stopping = [], threading.Event()

    def run(self):
        while not self.stopping.wait(0.5):
            try:
                value = dev.rpc("XBMC.GetInfoLabels", {"labels": ["System.FPS"]}, timeout=5)["System.FPS"]
                self.values.append(float(value.replace(",", ".")))
            except (Exception,):
                pass

    def stop(self):
        self.stopping.set()
        self.join()
        return sum(self.values) / len(self.values) if self.values else float("nan")


def cpu_during(process, action):
    """Kodi's CPU (% of one core) and mean FPS while action runs."""
    sampler = FpsSampler()
    sampler.start()
    times = process.cpu_times()
    started = time.perf_counter()
    action()
    used = sum(process.cpu_times()[:2]) - sum(times[:2])
    elapsed = time.perf_counter() - started
    return 100.0 * used / elapsed, sampler.stop()


def install_skin(folder):
    """A skin.kodyfin.tv folder into the PC's Kodi, and the skin reloaded."""
    folder = Path(folder)
    if not (folder / "addon.xml").exists():
        sys.exit("{} holds no addon.xml".format(folder))
    print(dev.TARGET.install("skin.kodyfin.tv", folder))
    print(dev.bridge("builtin", "ReloadSkin()"))


def cpu(args):
    process = kodi_process()
    grabber = Grabber()
    picked = pick_items() if "{" in args.setup + args.walk else {}
    values = {"movie": args.movie or picked.get("movie", ""), "series": args.series or picked.get("series", "")}
    context = {"values": values, "buttons": {}, "expectations": []}
    skins = [folder for folder in (args.skins or "").split(",") if folder] or [None]
    walk = parse(args.walk)
    results = []
    for round_number in range(1, args.rounds + 1):
        for skin in skins:
            if skin:
                install_skin(skin)
                time.sleep(4)
            for step in parse(args.setup):
                run_step(step, grabber, context)
            time.sleep(2)
            idle = cpu_during(process, lambda: time.sleep(args.idle))

            def walking():
                for step in walk:
                    run_step(step, grabber, context)
                time.sleep(1.0)
            walked = cpu_during(process, walking)
            label = skin or args.label or "now"
            results.append((label, round_number, idle, walked))
            print("{:<40} round {}  idle {:5.1f} % {:5.1f} fps   walk {:5.1f} % {:5.1f} fps".format(
                str(label)[-40:], round_number, idle[0], idle[1], walked[0], walked[1]))
    if len(skins) > 1 or args.rounds > 1:
        print()
        for label in dict.fromkeys(result[0] for result in results):
            mine = [result for result in results if result[0] == label]
            mean = lambda values: sum(values) / len(values)  # noqa: E731
            print("{:<40} mean    idle {:5.1f} % {:5.1f} fps   walk {:5.1f} % {:5.1f} fps".format(
                str(label)[-40:], mean([r[2][0] for r in mine]), mean([r[2][1] for r in mine]),
                mean([r[3][0] for r in mine]), mean([r[3][1] for r in mine])))


# ----- entry -----------------------------------------------------------------------------------------

def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("command", choices=("list", "run", "steps", "analyse", "cpu"))
    parser.add_argument("names", nargs="*")
    parser.add_argument("--movie")
    parser.add_argument("--series")
    parser.add_argument("--setup", default="")
    parser.add_argument("--name", default="steps")
    parser.add_argument("--keep", action="store_true")
    parser.add_argument("--verbose", action="store_true")
    parser.add_argument("--walk", default="key:right; wait:450; " * 6 + "key:left; wait:450; " * 6)
    parser.add_argument("--idle", type=float, default=15.0)
    parser.add_argument("--rounds", type=int, default=1)
    parser.add_argument("--skins", default="")
    parser.add_argument("--label", default="")
    parser.add_argument("--zoom", default="", help="x,y,w,h in TV px: an area kept at full size (zoom.png)")
    parser.add_argument("--watch", action="append", default=[],
                        help="an infolabel to poll with the focus (a ? before a condition), its changes reported; "
                             "again for more, after the scenario's own")
    args = parser.parse_args()
    zoom = tuple(int(value) for value in args.zoom.split(",")) if args.zoom else None
    dev.TARGET = dev.Pc()
    known = scenarios()
    if args.command == "list":
        for name, scenario in known.items():
            print("{:<16} {}".format(name, scenario.about))
        return
    if args.command == "analyse":
        for folder in args.names:
            print("\n".join(analyse_again(folder, args.verbose)))
        return
    if args.command == "cpu":
        if args.setup in known:  # a scenario's setup, by its name
            args.setup = known[args.setup].setup
        cpu(args)
        return
    values = {}
    if args.command == "run":
        unknown = [name for name in args.names if name not in known]
        if unknown or not args.names:
            sys.exit("scenarios: " + ", ".join(known))
        needs = {need for name in args.names for need in known[name].needs}
        if "dialogs" in needs:  # the dialogs' test script, into the PC Kodi's profile (special://profile)
            import shutil
            shutil.copyfile(os.path.join(os.path.dirname(os.path.abspath(__file__)), "motion_dialogs.py"),
                            os.path.join(dev.Pc().home, "userdata", "kodyfin-dialogtest.py"))
            needs.discard("dialogs")
        if needs:
            picked = pick_items()
            values = {"movie": args.movie or picked.get("movie", ""), "series": args.series or picked.get("series", ""),
                      "library": picked.get("library", "")}
            missing = [need for need in needs if not values.get(need)]
            if missing:
                sys.exit("no {} to open: pass --{}".format(missing[0], missing[0]))
        todo = [(name, known[name].setup, known[name].steps, known[name].after, zoom or known[name].zoom,
                 tuple(known[name].watch) + tuple(args.watch)) for name in args.names]
    else:
        todo = [(args.name, args.setup, " ; ".join(args.names), "", zoom, tuple(args.watch))]
    for name, setup, steps, after, area, watch in todo:
        print("== " + name)
        try:
            folder, lines = record(name, setup, steps, values, keep=args.keep, verbose=args.verbose, after=after,
                                   zoom=area, watch=watch)
        except Stop as stop:
            print("stopped:", stop)
            continue
        print("\n".join(lines))
        print(folder)


if __name__ == "__main__":
    main()
