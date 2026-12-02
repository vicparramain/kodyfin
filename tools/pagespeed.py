"""How long a page takes to open and to leave, step by step (spec: Performance, Page speed).

Usage: python tools/pagespeed.py list
       python tools/pagespeed.py [--pc|--tv] run <transition>... [--runs N] [--label NAME] [--cold] [--yes]
                                                 [--kind movie|series] [--no-log] [--no-frames]
       python tools/pagespeed.py table <session folder>... [--runs]

Each transition starts with one key, sent as the remote's keys arrive (Input.ButtonEvent through the KB
keymap), and every time is counted from it:
  log      Kodi's debug log (debug.showloginfo on for the session, then as it was; its overlay's corner
           is left out of the frames): the key as Kodi read it (HandleKey), the window asked for
           (Activating window, PreviousWindow), the old window gone once its close animation has played
           in full (its Window Deinit: CGUIWindowManager::CloseWindowSync), the new one in (Window Init),
           the listing asked for (CGUIMediaWindow::GetDirectory), the busy dialog (DialogBusy.xml's Init
           and Deinit), and each plugin call: CScriptRunner's start, the invoker's start processing, its
           interpreter made (the source file to load), its script running (instantiating addon), the
           listing handed to Kodi (fastpage's "listed at once", kept; the router's "listed", made anew)
           and the script's end; the page's own call first, then every row's.
  focus    System.CurrentControlId (ten times a second on the PC, eight on the TV): when the control the
           transition leads to has it.
  frames   the PC Kodi's window 30 times a second (motion_probe's Grabber), the TV's screen through
           screenrecord at a quarter size (tvmotion): when the old page has gone to the ground, when the
           new one's first frame shows, and when it stands complete (its rows and pictures in), from the
           area right of the rail and under the clock.

Nothing is written to Jellyfin or Trakt and nothing plays: OK goes only to a card of Top 10 or Novedades
(never Seguir viendo, whose OK plays) whose kind is a film or a series, and to Más como esta; the
places open from the rail's icons. --cold (the PC only) deletes the kept listings of the page and its
rows (kodyfin.pagecache) before each run, so the plugin makes them anew from the server, read only.
Without --yes, run says what it would do. The TV: nothing changes there but Kodi's debug log, on for
the session and put back as it was (--no-log leaves it alone: frames and focus only).

Sessions (each run's steps as JSON, and a table) go to %LOCALAPPDATA%\\kodyfin-diag\\pagespeed-<date>_<time>,
never the repo: Kodi's log names the household's titles. table puts sessions side by side (main's skin
and a branch's), each step's median over the runs, its fastest and slowest.
"""
import argparse
import json
import os
import re
import statistics
import sys
import threading
import time
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import dev  # noqa: E402

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))

PLUGIN_BASE = "plugin://plugin.video.kodyfin/"
# The plugin call of the page a transition opens (its query's start)
OWN_CALL = {"page": "?page=item", "mylist": "?page=mylist", "movies": "?page=library&kind=movies",
            "shows": "?page=library&kind=shows", "games": "?page=games"}
GROUND_TOLERANCE = 8.0  # mean luma from the ground under which the content area is the ground
APPEAR = 0.15  # share of the way from the ground (or the old page) to the final frame: the page shows
COMPLETE = 0.97  # share of the way: the page stands complete (its pictures and rows in)
STILL_MS = 900
AFTER_S = 8.0  # longest a transition is followed after its key
FOCUS_PERIOD = {"pc": 0.1, "tv": 0.125}
# The frames' area: right of the rail (x 160) and under the clock and the debug overlay (y 120), TV px
AREA = (160, 120, 1920, 1080)

# Inicio's rows whose OK opens an item page (never Seguir viendo, 5000, whose OK plays from the server)
PAGE_ROWS = {"movie": (5300, 5100, 5350, 5400, 5500), "series": (5200, 5300, 5350, 5400, 5500)}
HOME = "builtin:ActivateWindow(Home); until:Window.IsActive(home); still:900"
LISTED_CURRENT = "String.IsEqual(Container.Property(kodyfin.path),Container.FolderPath)"
# Buscar's and Ajustes' scripts end once Inicio is back (searchwindow.run): Back, then Inicio
LEAVE = "action:back; wait:900; " + HOME


# ----- Kodi's log ----------------------------------------------------------------------------------

LINE = re.compile(r"^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}) T:(\d+)\s+(\w+) <(\w+)>: (.*)$")
PATTERNS = {
    "key": re.compile(r"(\S+) pressed, window (\d+), action is (\S+)"),
    "activate": re.compile(r"Activating window ID: (\d+)"),
    "previous": re.compile(r"CGUIWindowManager::PreviousWindow: (Deactivate|Activate new)"),
    "init": re.compile(r"------ Window Init \((.+?)\) ------"),
    "deinit": re.compile(r"------ Window Deinit \((.+?)\) ------"),
    "load": re.compile(r"Loading skin file: (\S+?),"),
    "getdir": re.compile(r"CGUIMediaWindow::GetDirectory \((.+)\)$"),
    "runner": re.compile(r"CScriptRunner: running add-on script .*?\('(.*?)', '(-?\d+)', '(.*?)'\)"),
    "reuse": re.compile(r"Reusing LanguageInvokerThread (\d+)"),
    "invoker": re.compile(r"CPythonInvoker\((\d+), [^)]*\): (start processing|the source file to load is|"
                          r"instantiating addon|script successfully run|script aborted)"),
    "arg": re.compile(r"CPythonInvoker\((\d+)\):  (.*)$"),
    "kept": re.compile(r"kodyfin: (page|row)=(\S*) listed (\d+) at once in (\d+) ms \((\w+)\)"),
    "made": re.compile(r"kodyfin: (page|row)=(\S*) listed (\d+) in (\d+) ms \(imports (\d+), made (\d+), "
                       r"handed to Kodi (\d+)\)"),
}
INVOKER_STEP = {"start processing": "start", "the source file to load is": "interpreter",
                "instantiating addon": "running", "script successfully run": "ended", "script aborted": "ended"}


def log_time(stamp):
    """Kodi's local time of a log line as seconds since the epoch."""
    moment = datetime.strptime(stamp, "%Y-%m-%d %H:%M:%S.%f")
    return time.mktime(moment.timetuple()) + moment.microsecond / 1e6


def parse_log(lines):
    """[(seconds, thread, kind, match)] of the lines that time a transition."""
    found = []
    for line in lines:
        head = LINE.match(line.rstrip("\r\n"))
        if not head:
            continue
        stamp, thread, _, _, message = head.groups()
        for kind, pattern in PATTERNS.items():
            match = pattern.search(message)
            if match:
                found.append((log_time(stamp), thread, kind, match))
                break
    return found


def calls_of(events):
    """The plugin's and scripts' calls in the log: {invoker id: {query, thread, steps {name: seconds},
    path (kept, stale, fresh or made), detail}}. A call's query comes from its arguments (adding args)."""
    calls, by_thread, pending_runner = {}, {}, []
    for seconds, thread, kind, match in events:
        if kind == "runner":
            pending_runner.append((seconds, match.group(3), match.group(2)))
        elif kind == "invoker":
            number, step = match.group(1), INVOKER_STEP[match.group(2)]
            call = calls.setdefault(number, {"query": None, "thread": thread, "steps": {}, "path": None,
                                             "detail": None})
            call["steps"].setdefault(step, seconds)
            by_thread[thread] = number
        elif kind == "arg":
            call = calls.get(match.group(1))
            text = match.group(2).strip()
            if call is not None and call["query"] is None and (text.startswith("?") or text in (
                    "search", "settings", "trakt")):
                call["query"] = text
                for index, (when, query, _) in enumerate(pending_runner):
                    if query == text:
                        call["steps"]["runner"] = when
                        del pending_runner[index]
                        break
        elif kind in ("kept", "made"):
            number = by_thread.get(thread)
            if number in calls:
                call = calls[number]
                call["steps"].setdefault("listed", seconds)
                if kind == "kept":
                    call["path"], call["detail"] = match.group(5), {"python_ms": int(match.group(4))}
                else:
                    call["path"] = "made"
                    call["detail"] = {"python_ms": int(match.group(4)), "imports_ms": int(match.group(5)),
                                      "made_ms": int(match.group(6)), "handed_ms": int(match.group(7))}
        elif kind == "reuse":
            pass
    return calls


# ----- the transitions -----------------------------------------------------------------------------

class Transition:
    def __init__(self, about, setup, press, done, focus=(), window=None, opens=None, after=HOME):
        self.about, self.setup, self.press, self.done = about, setup, press, done
        self.focus, self.window, self.opens, self.after = focus, window, opens, after


def transitions():
    page_on = ("[String.IsEqual(Container.Property(kodyfin.page),movie) | String.IsEqual(Container.Property("
               "kodyfin.page),series)] + String.IsEqual(Container.Property(kodyfin.path),Container.FolderPath)")
    other = "!String.IsEqual(Container.Property(kodyfin.id),{first})"
    t = Transition
    return {
        "page": t("an item page from Inicio: OK on a card of Top 10 or Novedades (ActivateWindow)",
                  HOME + "; pick:card", "key:return", page_on, focus=("8000", "8100"), window="MyVideoNav.xml",
                  opens="page"),
        # The video window's own textures stay in Kodi's memory 5 s after it closes (CGUITextureManager's
        # unused textures): opened again within that, its pictures need no decoding
        "page-again": t("the same page again from Inicio half a second after Back from it",
                        HOME + "; pick:card; key:return; until:" + page_on + "@20000; still:900; key:backspace; "
                        "until:Window.IsActive(home)@10000; wait:500", "key:return", page_on,
                        focus=("8000", "8100"), window="MyVideoNav.xml", opens="page"),
        "page-back": t("Back from that page to Inicio (PreviousWindow)",
                       HOME + "; pick:card; key:return; until:" + page_on + "@20000; still:" + str(STILL_MS),
                       "key:backspace", "Window.IsActive(home)", focus=("{row}",), window="Home.xml"),
        "similar": t("a film of a film page's Más como esta (Container.Update in the video window)",
                     HOME + "; pick:card=movie; key:return; until:" + page_on + "@20000; still:900; pick:similar",
                     "key:return", page_on + " + " + other, focus=("8000", "8100"), window=None, opens="page"),
        "similar-back": t("Back from it to the first film's page (the video window's history)",
                          HOME + "; pick:card=movie; key:return; until:" + page_on + "@20000; still:900; "
                          "pick:similar; key:return; until:" + page_on + " + " + other + "@20000; still:900",
                          "key:backspace", "String.IsEqual(Container.Property(kodyfin.id),{first}) + " + page_on,
                          focus=("810",), window=None, opens="page"),
        # The rail's places keep the focus on their icon: what counts is when the place shows (in the video
        # window: on Inicio, Container.Property still reads its last listing, Mi lista's). Downs from
        # Inicio's icon pass the icons between PASS_MS apart, as a quick hand does, and the run is timed from
        # the last (rail:<icon>): the rail's order changes (Películas and Series came between Inicio and Mi
        # lista, so one Down opened Películas, timed as Mi lista: the TV, 2 December 2026)
        "mylist": t("Mi lista by resting on the rail's icon (Up onto it from Inicio's: it sits under Buscar)",
                    HOME + "; focus:9003; still:700", "rail:9002", "Window.IsActive(videos) + String.IsEqual("
                    "Container.Property(kodyfin.page),mylist) + String.IsEqual(Container.Property(kodyfin.path),"
                    "Container.FolderPath)",
                    window="MyVideoNav.xml", opens="mylist"),
        "movies": t("Películas by resting on the rail's icon (its grid of every film)", HOME + "; focus:9003; still:700",
                    "rail:9006", "Window.IsActive(videos) + String.IsEqual(Container.Property(kodyfin.page),library) + "
                    "String.Contains(Container.FolderPath,kind=movies) + " + LISTED_CURRENT,
                    window="MyVideoNav.xml", opens="movies"),
        "shows": t("Series by resting on the rail's icon (its grid of every series)", HOME + "; focus:9003; still:700",
                   "rail:9007", "Window.IsActive(videos) + String.IsEqual(Container.Property(kodyfin.page),library) + "
                   "String.Contains(Container.FolderPath,kind=shows) + " + LISTED_CURRENT,
                   window="MyVideoNav.xml", opens="shows"),
        "games": t("Juegos by resting on the rail's icon", HOME + "; focus:9003; still:700", "rail:9004",
                   "Window.IsActive(videos) + String.IsEqual(Container.Property(kodyfin.page),games) + " + LISTED_CURRENT,
                   window="MyVideoNav.xml", opens="games"),
        "mylist-ok": t("Mi lista by OK on the rail's icon, 150 ms after Up onto it",
                       HOME + "; focus:9003; still:700", "rail:9002,return",
                       "Window.IsActive(videos) + String.IsEqual(Container.Property(kodyfin.page),mylist) + "
                       "String.IsEqual(Container.Property(kodyfin.path),Container.FolderPath)",
                       window="MyVideoNav.xml", opens="mylist"),
        "search": t("Buscar by resting on the rail's icon (Up onto it from Inicio's, past Mi lista)",
                    HOME + "; focus:9003; still:700", "rail:9001", "Window.IsActive(script-kodyfin-search.xml)",
                    window="script-kodyfin-search.xml", opens="search", after=LEAVE),
        "settings": t("Ajustes by resting on the rail's icon (Down onto it from Inicio's, past the icons between)",
                      HOME + "; focus:9003; still:700", "rail:9005",
                      "Window.IsActive(script-kodyfin-settings.xml)", window="script-kodyfin-settings.xml",
                      opens="settings", after=LEAVE),
    }


# ----- steps of the setup --------------------------------------------------------------------------

def label(name):
    return dev.rpc("XBMC.GetInfoLabels", {"labels": [name]})[name]


def holds(condition):
    return dev.rpc("XBMC.GetInfoBooleans", {"booleans": [condition]})[condition]


def press(button):
    dev.rpc("Input.ButtonEvent", {"button": button, "keymap": "KB"})


# The rail's icons, top to bottom (Rail in Includes.xml): Buscar and Mi lista, then Inicio, Películas, Series,
# Anime, Documentales, Juegos (only once games are set up: RailHasGames), En directo (unless both its services
# are off: RailHasLive) and Ajustes. A place opens once the focus rests on its icon (kodyfin.rail.REST, 0.35 s),
# so keys PASS_MS apart pass icons and open nothing.
RAIL = ("9001", "9002", "9003", "9006", "9007", "9011", "9012", "9004", "9013", "9005")
PASS_MS = 150


def rail_walk(target, start="9003"):
    """(the key, how many): Downs, or Ups for an icon above start's (Mi lista, Buscar), from start's icon onto
    target's: one for each icon shown between them, and one onto it."""
    first, last = RAIL.index(start), RAIL.index(target)
    between = RAIL[first + 1:last + 1] if last >= first else RAIL[last:first]
    return "down" if last >= first else "up", sum(1 for icon in between if holds("Control.IsVisible({})".format(icon)))


def timed_keys(transition):
    """(keys sent first, the key the run is timed from) of a transition's press: key:<button>, or rail:<icon>
    (Down onto the rail's icon from Inicio's, past the icons between PASS_MS apart, timed from the last Down),
    or rail:<icon>,<button> (Down onto it, then <button> PASS_MS later, timed from that)."""
    kind, _, value = transition.press.partition(":")
    if kind != "rail":
        return [], value
    target, _, button = value.partition(",")
    key, count = rail_walk(target)
    keys = [key] * count
    return (keys, button) if button else (keys[:-1], keys[-1])


class Refused(Exception):
    pass


def pick_card(kind, context):
    """The focus on a card of an Inicio row whose OK opens a page of this kind (a film or a series), walking
    Down from the carousel; never Seguir viendo. Notes the row and the title. context's skip: how many such
    cards to pass along the row first (--spread: another title each run, opened for the first time)."""
    rows = PAGE_ROWS[kind or "movie"]
    dev.bridge("builtin", "SetFocus(5091)")
    time.sleep(0.9)
    skip = context.get("skip", 0)
    for _ in range(12):
        focused = label("System.CurrentControlId")
        if focused.isdigit() and int(focused) in rows:
            for _ in range(8 + 2 * skip):  # along the row to a card of the kind (not another service's title)
                found = label("Container({}).ListItem.Property(kind)".format(focused))
                if found == (kind or found) and found in ("movie", "series"):
                    if skip <= 0:
                        context.update(row=focused, kind=found,
                                       first=label("Container({}).ListItem.Property(id)".format(focused)))
                        return
                    skip -= 1
                press("right")
                time.sleep(0.6)
        press("down")
        time.sleep(0.9)
    raise Refused("no row of Inicio with a {} card found".format(kind or "film or series"))


def pick_similar(context):
    """The focus on Más como esta's first title that is a film or a series of the server's."""
    row = "810" if context.get("kind", "movie") == "movie" else "811"
    dev.bridge("builtin", "SetFocus({})".format(row))
    time.sleep(1.0)
    for _ in range(6):
        if label("System.CurrentControlId") == row and \
                label("Container({}).ListItem.Property(kind)".format(row)) in ("movie", "series"):
            context["similar"] = label("Container({}).ListItem.Property(id)".format(row))
            return
        press("right")
        time.sleep(0.6)
    raise Refused("Más como esta has no title of the server's to open")


def run_setup(steps, context, grabber=None):
    import motion_probe
    for step in motion_probe.parse(steps):
        kind, _, value = step.partition(":")
        value = value.format(**context) if "{" in value else value
        if kind == "pick":
            what, _, extra = value.partition("=")
            if what == "card":
                pick_card(extra or context.get("want"), context)
            elif what == "similar":
                pick_similar(context)
        elif kind == "key":
            if value == "return":
                check_ok(context)
            press(value)
        elif kind == "still" and grabber is None:
            time.sleep(int(value or 600) / 1000.0 + 0.4)
        else:
            motion_probe.run_step(kind + ":" + value, grabber, {"values": {}, "buttons": {}, "expectations": []})


def check_ok(context):
    """OK only on a card whose page opens: a row's film or series, Más como esta's, or the rail's icons
    (never Seguir viendo, nor a page's buttons, which play from the server)."""
    focused = label("System.CurrentControlId")
    if focused in ("9001", "9002", "9003", "9005"):
        return
    if not focused.isdigit() or int(focused) not in set(PAGE_ROWS["movie"] + PAGE_ROWS["series"] + (810, 811)):
        raise Refused("OK refused: the focus is on {!r}".format(focused))
    if label("Container({}).ListItem.Property(kind)".format(focused)) not in ("movie", "series"):
        raise Refused("OK refused: the focused card is not a film or a series of the server's")


# ----- the kept listings (--cold, the PC only) ------------------------------------------------------

def forget_page(item_id, kind):
    """The PC Kodi's kept listings of a page and its rows deleted: the next opening makes them anew."""
    from kodyfin import pagecache
    folder = dev.TARGET.home / "userdata" / "addon_data" / "plugin.video.kodyfin" / "pages" / pagecache.FOLDER
    queries = ["page=item&id={}".format(item_id), "row=cast&id={}".format(item_id),
               "row=similar&id={}".format(item_id), "row=saga&id={}".format(item_id),
               "row=seasons&id={}".format(item_id)]
    removed = 0
    for query in queries:
        name = pagecache.key(pagecache.parse(query))
        if name and (folder / name).exists():
            (folder / name).unlink()
            removed += 1
    if kind == "series":
        for path in folder.glob("row-episodes-*.bin"):  # by the series and the season: all of them
            path.unlink()
            removed += 1
    return removed


# ----- one run -------------------------------------------------------------------------------------

class FocusLog(threading.Thread):
    """The focus and whether the video window's listing is its page's own (PageCurrent): Kodi focuses the
    last listing's buttons as the window opens, hidden until the new listing comes."""

    def __init__(self, period):
        super().__init__(daemon=True)
        self.period, self.log, self.stopping = period, [], threading.Event()

    def run(self):
        # One call a look (the TV's Kodi answers each): PageCurrent's two sides as labels
        names = ["System.CurrentControlId", "System.CurrentWindow", "Container.Property(kodyfin.path)",
                 "Container.FolderPath"]
        while not self.stopping.is_set():
            started = time.time()
            try:
                found = dev.rpc("XBMC.GetInfoLabels", {"labels": names}, timeout=5)
                current = bool(found["Container.FolderPath"]) and                     found["Container.Property(kodyfin.path)"] == found["Container.FolderPath"]
                self.log.append((started, found["System.CurrentControlId"], found["System.CurrentWindow"], current))
            except Exception as error:  # Kodi busy: note it and go on
                self.log.append((started, "?", str(error)[:30], False))
            self.stopping.wait(max(0.0, self.period - (time.time() - started)))

    def stop(self):
        self.stopping.set()
        self.join()


class PcFrames:
    """motion_probe's Grabber and Recorder: the PC Kodi's window 30 times a second, at a quarter size."""

    def __init__(self):
        import motion_probe
        self.probe = motion_probe
        self.grabber = motion_probe.Grabber()
        self.recorder = None

    def start(self):
        self.recorder = self.probe.Recorder(self.grabber)
        self.recorder.start()
        self.grabber.recorder = self.recorder

    def stop(self):
        self.grabber.recorder = None
        self.recorder.stop()
        import numpy as np
        offset = time.time() - time.perf_counter()  # the recorder's times are perf_counter's
        return np.stack(self.recorder.frames), [moment + offset for moment in self.recorder.times]


class TvFrames:
    """screenrecord on the TV at a quarter size, its video decoded by tvmotion; times aligned to the key."""

    def __init__(self, seconds):
        import tvmotion
        self.tvmotion, self.seconds = tvmotion, seconds
        self.tv = tvmotion.Tv()
        self.process = None

    def start(self):
        self.launched = time.time()
        self.process = self.tv.record(self.seconds, "960x540", 6000000)
        time.sleep(self.tvmotion.START_S)

    def stop(self, folder, pressed):
        self.tv.stop(self.process)
        video = Path(folder) / "run.mp4"
        if not self.tv.pull(video):
            return None, None
        try:
            frames, video_times, _ = self.tvmotion.decode(video)
            # the clock: the first large change after the key, about KEY_TO_FRAME_S after it
            offset, _ = self.tvmotion.align(frames, video_times, self.launched - time.time() + time.perf_counter(),
                                            [(pressed - time.time() + time.perf_counter(), "key")])
            shift = time.time() - time.perf_counter()
            return frames, [moment + offset + shift for moment in video_times]
        finally:
            video.unlink(missing_ok=True)


def frame_marks(frames, times, pressed, ground):
    """(gone, appear, complete) in ms from the key: the content area at the ground, the new page's first
    frame (APPEAR of the way to its final frame) and the page complete (COMPLETE of the way)."""
    import numpy as np
    if frames is None or len(frames) < 3:
        return {}
    height, width = frames.shape[1:3]
    k = width / 1920.0
    x0, y0, x1, y1 = (int(value * k) for value in AREA)
    area = frames[:, y0:y1, x0:x1, :].astype(np.float32).mean(axis=3)
    final = area[-1]
    start = next((index for index, moment in enumerate(times) if moment >= pressed), 0)
    distance_final = np.abs(area - final).mean(axis=(1, 2))
    distance_ground = np.abs(area - ground).mean(axis=(1, 2))
    marks = {}
    gone = next((index for index in range(start, len(times)) if distance_ground[index] < GROUND_TOLERANCE
                 and distance_final[index] > GROUND_TOLERANCE), None)
    # No frame at the ground (the rail's panel or the busy dots stay up): the transition's darkest frame,
    # not the key's, or a page leaving towards the ground would count as the next one arriving (a dark
    # place such as Mi lista "appeared" as Inicio faded out)
    base = gone if gone is not None else min(range(start, len(times)), key=lambda index: distance_ground[index])
    span = distance_final[base]
    if span < 2.0:  # nothing changed on screen
        return marks
    if gone is not None:
        marks["ground"] = (times[gone] - pressed) * 1000
    appear = next((index for index in range(base, len(times))
                   if distance_final[index] <= (1.0 - APPEAR) * span), None)
    complete = next((index for index in range(base, len(times))
                     if all(distance_final[later] <= (1.0 - COMPLETE) * span for later in range(index, len(times)))),
                    None)
    if appear is not None:
        marks["appear"] = (times[appear] - pressed) * 1000
    if complete is not None:
        marks["complete"] = (times[complete] - pressed) * 1000
    return marks


def sheet(frames, times, pressed, marks, path, count=16, span=1.6):
    """count frames from the key to span seconds after it, tiled with their times and the marks (--keep):
    what the first frame and the page complete were."""
    from PIL import Image, ImageDraw
    height, width = frames.shape[1:3]
    columns = 4
    canvas = Image.new("RGB", (width * columns, (height + 14) * ((count + columns - 1) // columns)), "black")
    draw = ImageDraw.Draw(canvas)
    for slot in range(count):
        moment = pressed + span * slot / (count - 1)
        index = max(0, min(len(times) - 1, next((i for i, t in enumerate(times) if t >= moment), len(times) - 1)))
        x, y = (slot % columns) * width, (slot // columns) * (height + 14)
        canvas.paste(Image.fromarray(frames[index]), (x, y + 14))
        shown = (times[index] - pressed) * 1000
        near = [key for key, value in marks.items() if abs(value - shown) < 50]
        draw.text((x + 2, y), "{:.0f} ms {}".format(shown, " ".join(near)), fill="white")
    canvas.save(path)


def ground_luma():
    """The page's ground (colours/<theme>: ground), as the frames' luma would see it: the content area of
    a frame with nothing on it is not to be had, so the theme's colour itself."""
    theme = label("Skin.CurrentColourTheme")
    folder = REPO / "addons" / "skin.kodyfin.tv" / "colors"
    name = "defaults.xml" if theme in ("", "SKINDEFAULT") else theme + ".xml"
    try:
        text = (folder / name).read_text(encoding="utf-8")
    except OSError:
        text = (folder / "defaults.xml").read_text(encoding="utf-8")
    found = re.search(r'<color name="ground">([0-9A-Fa-f]{8})</color>', text)
    if not found:
        return 12.0
    value = found.group(1)
    red, green, blue = (int(value[i:i + 2], 16) for i in (2, 4, 6))
    return (red + green + blue) / 3.0


def read_log_from(offset):
    """The log's lines after offset (the PC's file, or the TV's over adb), and the new offset."""
    if isinstance(dev.TARGET, dev.Pc):
        path = dev.TARGET.home / "kodi.log"
        with open(path, "rb") as log:
            log.seek(offset)
            data = log.read()
        return data.decode("utf-8", "replace").splitlines(), offset + len(data)
    data = dev.TARGET.adb("exec-out", "tail -c +{} {}/temp/kodi.log".format(offset + 1, dev.TARGET.home), binary=True)
    return data.decode("utf-8", "replace").splitlines(), offset + len(data)


def log_size():
    if isinstance(dev.TARGET, dev.Pc):
        return (dev.TARGET.home / "kodi.log").stat().st_size
    out = dev.TARGET.shell("stat -c %s {}/temp/kodi.log".format(dev.TARGET.home)).strip()
    return int(out) if out.isdigit() else 0


def one_run(name, transition, args, folder, number, ground):
    import motion_probe
    context = {"want": args.kind, "skip": args.offset + (number - 1 if args.spread else 0)}
    try:
        run_setup(transition.setup, context)
    except motion_probe.Stop as error:
        raise Refused("setup: {}".format(error))
    opened = context.get("similar") if name == "similar" else context.get("first")
    if args.cold and opened and isinstance(dev.TARGET, dev.Pc) and transition.opens == "page":
        context["forgot"] = forget_page(opened, context.get("kind"))
    if args.rest:  # the focus rests on the card before OK, as a user reading the hero does
        time.sleep(args.rest / 1000.0)
    done = transition.done.format(**context)
    focus_ids = tuple(value.format(**context) for value in transition.focus)
    offset = log_size() if args.log else 0
    frames = None
    if args.frames:
        frames = PcFrames() if isinstance(dev.TARGET, dev.Pc) else TvFrames(AFTER_S + 4)
        frames.start()
    poller = FocusLog(FOCUS_PERIOD["pc" if isinstance(dev.TARGET, dev.Pc) else "tv"])
    poller.start()
    time.sleep(0.3)
    before, button = timed_keys(transition)
    for key in before:  # the rail's icons passed on the way (rail:<icon>), untimed
        press(key)
        time.sleep(PASS_MS / 1000.0)
    context["keys_before"] = len(before)
    if button == "return":
        check_ok(context)
    pressed = time.time()
    press(button)
    reached = None
    deadline = pressed + AFTER_S
    while time.time() < deadline:
        try:
            if holds(done):
                reached = time.time()
                break
        except Exception:
            pass
        time.sleep(0.1)
    time.sleep(STILL_MS / 1000.0 + (1.5 if transition.opens else 0.6))  # the rows and pictures come
    poller.stop()
    marks = {}
    if frames is not None:
        if isinstance(frames, PcFrames):
            captured, times = frames.stop()
        else:
            captured, times = frames.stop(folder, pressed)
        marks = frame_marks(captured, times, pressed, ground)
        if args.keep and captured is not None:
            sheet(captured, times, pressed, marks, Path(folder) / "{}-{}.png".format(name, number))
    lines = []
    if args.log:
        time.sleep(0.6)  # Kodi writes its log a moment later
        lines, _ = read_log_from(offset)
    record = summarise(name, transition, context, pressed, reached, poller.log, focus_ids, lines, marks)
    record["run"] = number
    (Path(folder) / "{}-{}.json".format(name, number)).write_text(json.dumps(record, indent=1), encoding="utf-8")
    run_setup(transition.after, {})
    return record


def first_after(events, kind, pressed, test=lambda match: True):
    for seconds, _, found, match in events:
        if found == kind and seconds >= pressed - 0.05 and test(match):
            return seconds
    return None


def summarise(name, transition, context, pressed, reached, focus_log, focus_ids, lines, marks):
    """The run's steps, in ms from the key (Kodi's own key line when the log has it)."""
    events = parse_log(lines)
    # The log was read from just before the keys: the key the run is timed from is the first key line after
    # those sent before it (the rail's icons passed), in Kodi's own clock (the TV's may stand apart from this
    # computer's). Log steps count from it, this computer's from the send.
    keys = [seconds for seconds, _, kind, _ in events if kind == "key"]
    skip = context.get("keys_before", 0)
    key_at = keys[skip] if len(keys) > skip else None
    origin = key_at if key_at is not None else pressed
    steps = {}

    def note(step, seconds):
        if seconds is not None and step not in steps:
            steps[step] = round((seconds - origin) * 1000)

    def note_here(step, seconds):
        if seconds is not None and step not in steps:
            steps[step] = round((seconds - pressed) * 1000)

    if key_at is not None and isinstance(dev.TARGET, dev.Pc):
        steps["key_lag_ms"] = round((key_at - pressed) * 1000)  # one clock on the PC
    note("activate", first_after(events, "activate", origin) or first_after(events, "previous", origin))
    old_gone = None
    if transition.window:
        old_gone = first_after(events, "deinit", origin, lambda m: m.group(1) not in ("DialogBusy.xml",))
        note("old_deinit", old_gone)
        note("new_init", first_after(events, "init", origin, lambda m: m.group(1) == transition.window))
        note("load_xml", first_after(events, "load", origin, lambda m: m.group(1) == transition.window))
    note("getdir", first_after(events, "getdir", origin, lambda m: PLUGIN_BASE in m.group(1)))
    note("busy_on", first_after(events, "init", origin, lambda m: m.group(1) == "DialogBusy.xml"))
    note("busy_off", first_after(events, "deinit", origin, lambda m: m.group(1) == "DialogBusy.xml"))
    calls = [call for call in calls_of(events).values() if call["steps"].get("start", 0) >= origin - 0.05]
    calls.sort(key=lambda call: call["steps"].get("start", 0))
    own = None
    for call in calls:
        query = call["query"] or ""
        # The page the transition opens, and no other (a rail switch that landed on another place listed a
        # library's grid, and was timed as Mi lista: the TV, 2 December 2026)
        prefix = OWN_CALL.get(transition.opens)
        if prefix and query.startswith(prefix):
            own = call
            break
        if transition.opens in ("search", "settings") and query == transition.opens:
            own = call
            break
    if own:
        for step in ("runner", "start", "interpreter", "running", "listed", "ended"):
            note("call_" + step, own["steps"].get(step))
        steps["call_path"] = own["path"]
        if own["detail"]:
            steps.update({"call_" + key: value for key, value in own["detail"].items()})
    rows = []
    for call in calls:
        if call is own or not (call["query"] or "").startswith("?row="):
            continue
        row = {"query": re.sub(r"[0-9a-f]{32}", "<id>", call["query"])[:60], "path": call["path"]}
        for step in ("start", "interpreter", "listed", "ended"):
            if call["steps"].get(step) is not None:
                row[step] = round((call["steps"][step] - origin) * 1000)
        rows.append(row)
    if rows:
        steps["rows"] = len(rows)
        listed = [row["listed"] for row in rows if "listed" in row]
        if listed:
            steps["rows_listed_last"] = max(listed)
            steps["rows_listed_first"] = min(listed)
        interpreters = [row["interpreter"] - row["start"] for row in rows if "interpreter" in row and "start" in row]
        if interpreters:
            steps["rows_interpreter_ms"] = round(statistics.median(interpreters))
    # The focus where the transition leads (focus_ids, a page's buttons or the row it came back to), on the
    # page's own listing for a page, or else where it settled: the first sample from which it stays on its
    # last control
    listed_after = own["steps"].get("listed") - origin if own and own["steps"].get("listed") else None
    after_key = [(moment, control) for moment, control, _, current in focus_log if moment >= pressed
                 and (transition.opens != "page" or (current and (listed_after is None
                                                                  or moment - pressed >= listed_after)))]
    focus_at = next((moment for moment, control in after_key if control in focus_ids), None) if focus_ids else None
    if focus_ids and focus_at is None and after_key and after_key[-1][1] not in ("", "?", "9900"):
        final = after_key[-1][1]
        for index, (moment, control) in enumerate(after_key):
            if all(later == final for _, later in after_key[index:]):
                focus_at = moment
                steps["focus_on"] = final
                break
    lost = [moment for moment, control in after_key if control == ""]
    note_here("focus", focus_at)
    if lost:
        steps["focus_none_ms"] = round(len(lost) * FOCUS_PERIOD["pc" if isinstance(dev.TARGET, dev.Pc) else "tv"]
                                       * 1000)
    note_here("done", reached)
    for key, value in marks.items():
        steps["frame_" + key] = round(value)
    return {"transition": name, "steps": steps, "rows": rows, "kind": context.get("kind"),
            "cold": bool(context.get("forgot") is not None), "forgot": context.get("forgot"),
            "target": dev.TARGET.label}


# ----- the commands --------------------------------------------------------------------------------

def session_folder(label_text):
    base = os.environ.get("LOCALAPPDATA")
    root = (Path(base) if base else Path.home() / ".local" / "share") / "kodyfin-diag"
    folder = root / "pagespeed-{}-{}{}".format(dev.TARGET.label, datetime.now().strftime("%Y-%m-%d_%H%M%S"),
                                               "-" + label_text if label_text else "")
    if str(folder.resolve()).lower().startswith(str(REPO.resolve()).lower()):
        sys.exit("The session folder must stay outside the repo")
    folder.mkdir(parents=True, exist_ok=True)
    return folder


def debug_log(on):
    """Kodi's debug log on, returning what it was; or back as it was."""
    before = dev.rpc("Settings.GetSettingValue", {"setting": "debug.showloginfo"})["value"]
    if before != on:
        dev.rpc("Settings.SetSettingValue", {"setting": "debug.showloginfo", "value": on})
    return before


def command_run(args):
    table = transitions()
    names = args.names or ["page"]
    unknown = [name for name in names if name not in table]
    if unknown:
        sys.exit("unknown transitions: " + ", ".join(unknown))
    if args.cold and not isinstance(dev.TARGET, dev.Pc):
        sys.exit("--cold deletes kept listings: the PC only (the TV's first opening of a title is cold by itself)")
    if not args.yes:
        for name in names:
            print("{:<14} {} · {} runs".format(name, table[name].about, args.runs))
        print("Dry run (without --yes): nothing sent to Kodi. {}".format(
            "Kodi's debug log would be on for the session, then as it was." if args.log else ""))
        return 0
    folder = session_folder(args.label)
    print("Session: {}".format(folder))
    before = debug_log(True) if args.log else None
    ground = ground_luma()
    records = []
    try:
        for name in names:
            for number in range(1, args.runs + 1):
                try:
                    record = one_run(name, table[name], args, folder, number, ground)
                except Refused as error:
                    print("{} #{}: refused: {}".format(name, number, error))
                    run_setup(LEAVE if table[name].after == LEAVE else HOME, {})
                    continue
                records.append(record)
                print(line_of(record))
    finally:
        if args.log and before is not None:
            debug_log(before)
    text = tabulate([records], [folder.name])
    (folder / "table.txt").write_text(text, encoding="utf-8")
    print(text)
    return 0


STEP_ORDER = ["key_lag_ms", "activate", "old_deinit", "load_xml", "new_init", "getdir", "call_runner", "call_start",
              "call_interpreter", "call_running", "call_listed", "call_ended", "call_python_ms", "call_imports_ms",
              "call_made_ms", "busy_on", "busy_off", "focus", "focus_none_ms", "frame_ground",
              "frame_appear", "frame_complete", "rows", "rows_interpreter_ms", "rows_listed_first",
              "rows_listed_last", "done"]


def reached(record):
    """Whether the run's place showed (its done step): one that never did timed something else, as when a
    rail switch landed on another place, and stays out of the table."""
    return "done" in record["steps"]


def line_of(record):
    steps = record["steps"]
    shown = ["{}={}".format(key, steps[key]) for key in STEP_ORDER if key in steps]
    return "{} #{} [{}{}] {}{}".format(record["transition"], record["run"], steps.get("call_path") or "-",
                                       ", cold" if record.get("cold") else "", " ".join(shown),
                                       "" if reached(record) else "  NEVER REACHED ITS PLACE: left out of the table")


def tabulate(sessions, names):
    """Each transition's steps, per session: the median over its runs (fastest-slowest)."""
    out = []
    transitions_seen = []
    for records in sessions:
        for record in records:
            if record["transition"] not in transitions_seen:
                transitions_seen.append(record["transition"])
    for transition in transitions_seen:
        out.append("")
        out.append("{} ({})".format(transition, ", ".join(
            "{}: {} runs".format(name, sum(1 for r in records if r["transition"] == transition))
            for name, records in zip(names, sessions))))
        header = "  {:<22}".format("step (ms from the key)") + "".join("{:>24}".format(name[-22:]) for name in names)
        out.append(header)
        for step in STEP_ORDER:
            cells, any_value = [], False
            for records in sessions:
                values = [r["steps"][step] for r in records if r["transition"] == transition and reached(r)
                          and isinstance(r["steps"].get(step), (int, float))]
                if values:
                    any_value = True
                    cells.append("{:>7.0f} ({:.0f}-{:.0f})".format(statistics.median(values), min(values), max(values)))
                else:
                    cells.append("-")
            if any_value:
                out.append("  {:<22}".format(step) + "".join("{:>24}".format(cell) for cell in cells))
        paths, missed = [], []
        for name, records in zip(names, sessions):
            found = [(r["steps"].get("call_path") or "-") if reached(r) else "never-reached"
                     for r in records if r["transition"] == transition]
            if found:
                paths.append("{}: {}".format(name[-22:], " ".join(found)))
            if "never-reached" in found:
                missed.append("{}: {}".format(name[-22:], found.count("never-reached")))
        if paths:
            out.append("  listing: " + " | ".join(paths))
        if missed:
            out.append("  runs that never reached their place, left out: " + " | ".join(missed))
    return "\n".join(out)


def command_table(args):
    sessions, names = [], []
    for given in args.names:
        folder = Path(given)
        records = [json.loads(path.read_text(encoding="utf-8")) for path in sorted(folder.glob("*-[0-9]*.json"))]
        sessions.append(records)
        names.append(folder.name)
        if args.runs:
            for record in records:
                print(line_of(record))
    print(tabulate(sessions, names))
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--pc", action="store_true")
    parser.add_argument("--tv", action="store_true")
    parser.add_argument("command", choices=["list", "run", "table"])
    parser.add_argument("names", nargs="*")
    parser.add_argument("--runs", type=int, default=0)
    parser.add_argument("--label", default="")
    parser.add_argument("--kind", choices=["movie", "series"])
    parser.add_argument("--cold", action="store_true")
    parser.add_argument("--rest", type=int, default=0, help="ms the focus rests on the card before the key")
    parser.add_argument("--spread", action="store_true", help="another card each run: titles opened for the first time")
    parser.add_argument("--offset", type=int, default=0, help="cards to pass first (another session's titles)")
    parser.add_argument("--yes", action="store_true")
    parser.add_argument("--no-log", dest="log", action="store_false")
    parser.add_argument("--no-frames", dest="frames", action="store_false")
    parser.add_argument("--keep", action="store_true", help="a sheet of each run's frames in the session folder")
    args = parser.parse_args()
    if args.command == "list":
        for name, transition in transitions().items():
            print("{:<14} {}".format(name, transition.about))
        return 0
    if args.command == "table":
        args.runs = bool(args.runs)
        return command_table(args)
    dev.TARGET = dev.Tv() if args.tv else dev.Pc()
    args.runs = args.runs or (5 if isinstance(dev.TARGET, dev.Pc) else 3)
    return command_run(args)


if __name__ == "__main__":
    sys.exit(main())
