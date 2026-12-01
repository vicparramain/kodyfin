"""The setup wizard (mockups 88 to 92; spec: Repo, build and setup), a Python window whose XML is
the skin's script-kodyfin-setup.xml (a plain copy in this add-on stands in under another skin).

RunScript(script.kodyfin.setup) goes through the steps; its service opens it so on a new device,
and again at each start until it is finished once the user began it (wizard.should_start), from
the first step left to do. RunScript(script.kodyfin.setup,menu), Ajustes' row, shows the steps as
a menu: OK runs one again. RunScript(script.kodyfin.setup,preview,<screen>) shows a screen with
made-up values and changes nothing, to compare with its mockup (PREVIEWS names them, the error
screens too).

As Ajustes and Buscar, the window is shown and the script sleeps TICK ms at a time, as Kodi runs a
window's callbacks in the thread that made it while it waits there (searchwindow.py says why not
doModal). Network work runs in threads that post what they find; only this thread touches the
window. The language and the look come first, with no window on show: Kodi reloads the skin for
both, which would leave a window on show with new, empty controls.

Each screen drops what was pressed for the one before (a Back pressed while Kodi's settings were
set went back a step once they were), and work in a thread with nothing to press takes no keys
(Ui.busy). A step whose work is done is marked done at once, whatever is pressed next; reached
again (Back, or the setup resumed), it shows what it did and goes on with Seguir.
"""

import os
import threading
import time
import traceback
import uuid

import xbmc
import xbmcaddon
import xbmcgui

from kodyfin import jellyfin, kodisettings, phoneform, preferences, qr, tmdb, wizard

from . import jellycon, kodi, kodisetup, nolock

ADDON_ID = "script.kodyfin.setup"
PLUGIN = "plugin.video.kodyfin"
SERVICE = "service.kodyfin"
SKIN = "skin.kodyfin.tv"
TRAKT_RESULT = "kodyfin.trakt.login"  # the plugin's Trakt login: running, connected, cancelled, noapp, failed:...
XML = "script-kodyfin-setup.xml"
HOME = xbmcgui.Window(10000)
TICK = 30  # ms
LANGUAGE = "resource.language.es_es"
REGION = "España (24 horas)"  # the Spanish pack's default is Canarias (12 horas)
CODE_LIFE = 600.0  # s: a Quick Connect code lasts ten minutes
QUICK_CONNECT_POLL = 2  # s
QR_SIZE = 296  # px: the QR code's image control, drawn 1:1 (whole pixels a module)
# The code's line (script-kodyfin-setup.xml's 500): its fill shows once it is as wide as it is
# tall, so both its rounded ends are whole
PROGRESS_WIDTH, PROGRESS_HEIGHT = 480, 6

# script-kodyfin-setup.xml
STEPS, CHECKS, PROGRESS = 100, 400, 500
BUTTONS = (9001, 9002, 9003)
PREVIOUS_MENU, NAV_BACK = 10, 92
# Kodi's dialogs the OpenSubtitles add-on opens as it tests an account
OK_DIALOG, ADDON_SETTINGS = "okdialog", "addonsettings"

# The steps' names and what each one's line says while still to do (its strings)
NAMES = {"look": 32020, "jellyfin": 32021, "tmdb": 32022, "trakt": 32023, "opensubtitles": 32024, "kodi": 32025,
         "phone": 32026}
TO_DO = {"jellyfin": 32005, "tmdb": 32004, "trakt": 32004, "opensubtitles": 32004, "kodi": 32006, "phone": 32006,
         "look": 32006}
# What to have at hand (wizard.needs): its name, its line, its icon (setup/need-<icon>.png)
NEEDS = {"jellyfin": (32034, 32035, "phone"), "tmdb": (32036, 32037, "key"),
         "trakt+opensubtitles": (32038, 32039, "user"), "trakt": (32044, 32037, "user"),
         "opensubtitles": (32040, 32037, "user")}
# Ajustes de Kodi's lines: (name, value), the value worked out for the cache
CHECK_TEXTS = {"subtitles": (32122, 32123), "seek": (32124, 32125), "sounds": (32126, 32127), "lists": (32128, 32129),
               "cache": (32130, None), "display": (32132, 32133), "passthrough": (32134, 32135),
               "screensaver": (32138, 32139), "addons": (32140, None)}
# A checklist line's state as the add-on's plain copy draws it, under another skin
CHECK_SYMBOLS = {"done": "✓", "working": "…", "skipped": "–", "pending": ""}

# What went wrong, said so that anyone knows what to do: (title, text) or the status line
ADDRESS_PROBLEMS = {"nonetwork": 32079, "notfound": 32088, "noanswer": 32060}
SIGN_IN_PROBLEMS = {"off": (32076, 32077), "unreachable": (32063, 32078)}
JELLYCON_PROBLEMS = {jellycon.NO_SESSION: (32143, 32144), jellycon.REFUSED: (32145, 32146),
                     jellycon.UNAVAILABLE: (32147, 32148), jellycon.FAILED: (32147, 32148)}
JELLYCON_DONE = {jellycon.KEPT: 32069, jellycon.SIGNED: 32068, jellycon.INSTALLED: 32070}
TRAKT_PROBLEMS = {"noapp": 32196, "failed:refused": 32101, "failed:expired": 32107, "failed:denied": 32108,
                  "failed:unreachable": 32109}
OPENSUBTITLES_PROBLEMS = {"refused": 32115, "email": 32119}

PROPERTIES = ("kind", "eyebrow", "title", "big", "body", "hint", "needs", "need1", "need2", "need3", "needicon1",
              "needicon2", "needicon3", "code", "left", "waiting", "note", "address", "qr", "phoneeyebrow",
              "phonetext", "url", "status", "working", "remoteeyebrow", "remotetext", "addresslabel", "userlabel",
              "passwordlabel", "ip", "user", "password", "remotenote", "b1", "b2", "b3", "i1", "i2", "i3", "fill")

ADDON = xbmcaddon.Addon(ADDON_ID)


def string(string_id):
    return ADDON.getLocalizedString(string_id)


def trakt_module():
    """kodyfin.trakt, where the installed Kodyfin connects Trakt (the plugin's RunScript(...,trakt)),
    else None: the step does not show."""
    try:
        from kodyfin import trakt
    except ImportError:
        return None
    return trakt if all(hasattr(trakt, name) for name in ("read_account", "name_of", "FOLDER")) else None


def available():
    return {"trakt": trakt_module() is not None, "opensubtitles": kodi.installed(kodisettings.OPENSUBTITLES)}


class Task(object):
    """Work in a thread: its result or its error once done."""

    def __init__(self, work):
        self.result = self.error = None
        self.done = False

        def run():
            try:
                self.result = work()
            except Exception as error:  # reported to the screen as a failure
                kodi.log(traceback.format_exc(), xbmc.LOGWARNING)
                self.error = error
            self.done = True

        threading.Thread(target=run, name="kodyfin-setup-task", daemon=True).start()


class SetupWindow(xbmcgui.WindowXML):

    def start(self, ui):
        self.ui = ui

    def onInit(self):
        self.ui.initialised()

    def onClick(self, control_id):
        self.ui.post(("click", control_id))

    def onAction(self, action):
        if action.getId() in (PREVIOUS_MENU, NAV_BACK):
            self.ui.post(("back", None))


class Ui(object):
    """The window as the steps use it: screens, buttons and the steps' list, and waiting for the
    user or for work in a thread."""

    def __init__(self, monitor, steps, state, mode):
        self.monitor, self.steps, self.state, self.mode = monitor, steps, state, mode
        self.events = []
        self.lock = threading.Lock()
        self.window = None
        self.window_id = None
        self.ready = False
        self.focus_due = None
        self.buttons = {}
        self.current = None
        self.step_items = []
        self.check_items = {}
        self.code_started = None
        self.shown = {}  # the window's properties as last set
        # The web server's password made in this run: shown again while the wizard is open (Back
        # and on again), never kept anywhere
        self.password = ""
        self.keeps = True  # False for a preview: what is marked is never saved

    # ----- the window --------------------------------------------------------------------------

    def open(self):
        self.window = SetupWindow(XML, ADDON.getAddonInfo("path"), "default", "1080i")
        self.window.start(self)
        self.window.setProperty("kodyfin.setup.mode", self.mode)
        # Each new screen flips it (a, b), and the right side fades in on each flip, the first
        # one too: it comes a moment after the window, which opens with the steps on the left
        self.window.setProperty("kodyfin.setup.turn", "a")
        self.shown["turn"] = "a"
        self.window.show()
        deadline = time.monotonic() + 10
        while not self.ready and time.monotonic() < deadline and not self.monitor.abortRequested():
            xbmc.sleep(TICK)

    def initialised(self):
        self.window_id = xbmcgui.getCurrentWindowId()
        HOME.setProperty("kodyfin.setup.window", str(self.window_id))
        self.fill_steps()
        self.ready = True

    def close(self):
        """Kodi goes back a window (Ajustes, or where the wizard was opened from)."""
        if self.window is not None:
            self.window.close()
        self.window = None
        HOME.clearProperty("kodyfin.setup.window")

    def leave_to_home(self):
        """Inicio from its start, then the window dropped: Kodi deletes a window no longer on show
        without touching the screen (close() would go back a window)."""
        xbmc.executebuiltin("ActivateWindow(home)")
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline and not self.monitor.abortRequested() and self.on_show():
            xbmc.sleep(TICK)
        self.window = None
        HOME.clearProperty("kodyfin.setup.window")

    def post(self, event):
        with self.lock:
            self.events.append(event)

    def prop(self, key, value):
        """A window property, set only when it changes (the code's time left is asked every tick)."""
        value = value or ""
        if self.window is not None and self.shown.get(key) != value:
            self.window.setProperty("kodyfin.setup." + key, value)
            self.shown[key] = value

    def focus(self, control_id, delay=0.06):
        """Focus a control a moment later: Kodi takes the focus only for a control it shows, and a
        property just set shows it from the next frame."""
        self.focus_due = (control_id, time.monotonic() + delay)

    # ----- the steps on the left ---------------------------------------------------------------

    def step_line(self, step):
        """(look, line) of a step on the left: current for the one on show, else done, skipped or
        pending; the line what a done step did, or what the step is."""
        outcome = wizard.outcome(self.state, step)
        if outcome == wizard.DONE:
            line = wizard.note(self.state, step) or string(32183)
        elif outcome == wizard.SKIPPED:
            line = string(32007)
        else:
            line = string(TO_DO[step])
        if step == self.current:
            return "current", line
        return {wizard.DONE: "done", wizard.SKIPPED: "skipped"}.get(outcome, "pending"), line

    def fill_steps(self):
        control = self.window.getControl(STEPS)
        control.reset()
        self.step_items = []
        for number, step in enumerate(self.steps, 1):
            item = xbmcgui.ListItem(string(NAMES[step]), offscreen=True)
            self.step_items.append(item)
            self.update_step(step, item, number)
        control.addItems(self.step_items)
        if self.current in self.steps:
            control.selectItem(self.steps.index(self.current))

    def update_step(self, step, item=None, number=None):
        number = number or self.steps.index(step) + 1
        item = item or self.step_items[number - 1]
        look, line = self.step_line(step)
        item.setLabel2(line)
        item.setProperty("state", look)
        item.setProperty("mark", "–" if look == "skipped" else str(number))

    def refresh_steps(self):
        if not self.step_items:
            return
        for step in self.steps:
            self.update_step(step)

    def show_step(self, step):
        self.current = step
        self.refresh_steps()
        if step in self.steps and self.window is not None:
            self.window.getControl(STEPS).selectItem(self.steps.index(step))

    def mark(self, step, outcome, note=""):
        self.state = wizard.mark(self.state, step, outcome, note)
        self.save()
        self.refresh_steps()

    def begin(self):
        self.state = wizard.begin(self.state)
        self.save()

    def finish(self):
        self.state = wizard.finish(self.state)
        self.save()

    def save(self):
        if self.keeps:
            save_state(self.state)

    # ----- a screen ----------------------------------------------------------------------------

    def screen(self, kind, eyebrow="", title="", body="", big=False, buttons=(), hint="", focus=True, **values):
        """A step's screen: its kind's layout, texts, and up to three buttons as (key, label, icon);
        the first one in focus. What was pressed or sent for the screen before is dropped."""
        with self.lock:
            del self.events[:]
        settings = {"kind": kind, "eyebrow": eyebrow, "title": title, "big": "true" if big else "", "body": body,
                    "hint": hint}
        self.buttons = {}
        for number, (key, label, icon) in enumerate(buttons, 1):
            settings["b{}".format(number)] = label
            settings["i{}".format(number)] = icon
            self.buttons[BUTTONS[number - 1]] = key
        settings.update(values)
        self.prop("turn", "b" if self.shown.get("turn") == "a" else "a")
        for key in PROPERTIES:
            self.prop(key, settings.get(key, ""))
        if buttons and focus:
            self.focus(BUTTONS[0])

    def eyebrow(self, step, optional=False):
        if self.mode == "menu":
            text = string(NAMES[step])
        else:
            current, total = wizard.position(self.steps, step)
            text = "{} · {}".format(string(32001).format(current=current, total=total), string(NAMES[step]))
        return text + (" · " + string(32004) if optional else "")

    def checks(self, rows):
        """Ajustes de Kodi's lines: [(key, name, value, state)]."""
        control = self.window.getControl(CHECKS)
        control.reset()
        self.check_items = {}
        items = []
        for key, name, value, state in rows:
            item = xbmcgui.ListItem(name, value, offscreen=True)
            self.check_items[key] = item
            self.check(key, state)
            items.append(item)
        control.addItems(items)

    def check(self, key, state, value=None):
        item = self.check_items.get(key)
        if item is not None:
            item.setProperty("state", state)
            item.setProperty("symbol", CHECK_SYMBOLS.get(state, ""))
            if value is not None:
                item.setLabel2(value)

    def progress(self, percent):
        percent = max(0.0, min(100.0, percent))
        try:
            self.window.getControl(PROGRESS).setPercent(percent)
        except (RuntimeError, TypeError, AttributeError):
            pass
        self.prop("fill", "true" if percent * PROGRESS_WIDTH / 100 >= PROGRESS_HEIGHT else "")

    # ----- waiting -----------------------------------------------------------------------------

    def due_focus(self):
        if self.focus_due and time.monotonic() >= self.focus_due[1]:
            try:
                self.window.setFocusId(self.focus_due[0])
            except (RuntimeError, AttributeError):
                pass
            self.focus_due = None

    def wait(self, until=None, timeout=None, tick=None):
        """The next thing to act on: ("button", key), ("back", None), ("step", index) for OK on a
        step of the menu, ("phone", values), ("done", None) once until() holds, ("timeout", None),
        or ("quit", None) when Kodi quits or the window went away. tick() runs between looks."""
        started = time.monotonic()
        away_since = None
        while True:
            if self.monitor.abortRequested():
                return "quit", None
            # Inicio over the window for a while (a Home key, another add-on's ActivateWindow): the
            # wizard ends there, as Ajustes and Buscar do
            if self.window_id and nolock.holds("Window.IsActive(home)"):
                away_since = away_since or time.monotonic()
                if time.monotonic() - away_since > 2:
                    self.window = None
                    HOME.clearProperty("kodyfin.setup.window")
                    return "quit", None
            else:
                away_since = None
            self.due_focus()
            with self.lock:
                event = self.events.pop(0) if self.events else None
            if event:
                kind, value = event
                if kind == "click" and value in self.buttons:
                    return "button", self.buttons[value]
                if kind == "click" and value == STEPS and self.mode == "menu":
                    return "step", self.window.getControl(STEPS).getSelectedPosition()
                if kind in ("back", "phone", "code", "status"):
                    return kind, value
                continue
            if until is not None and until():
                return "done", None
            if timeout is not None and time.monotonic() - started > timeout:
                return "timeout", None
            if tick:
                tick()
            xbmc.sleep(TICK)

    def busy(self, until):
        """Work in a thread with nothing to press on screen: "done" once until() holds, or "quit"
        when Kodi quits. Keys pressed meanwhile are dropped; what the phone sends waits."""
        while True:
            if self.monitor.abortRequested():
                return "quit"
            if until():
                return "done"
            self.due_focus()
            with self.lock:
                self.events = [event for event in self.events if event[0] in ("phone", "status", "code")]
            xbmc.sleep(TICK)

    def on_show(self):
        return nolock.window_active(self.window_id)

    def pause(self, seconds):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline and not self.monitor.abortRequested():
            xbmc.sleep(TICK)


def profile_path(*parts):
    return os.path.join(kodi.path(ADDON.getAddonInfo("profile")), *parts)


def save_state(state):
    wizard.write_state(profile_path(), state)


def plugin():
    return xbmcaddon.Addon(PLUGIN)


def message(ui, step, title, body="", status="", buttons=(), hint=None, optional=False):
    """A step's message screen: a title, its text, a line of status and its buttons."""
    ui.screen("message", ui.eyebrow(step, optional), title, body, status=status, buttons=buttons,
              hint=string(32003) if hint is None else hint)


# ----- the language and the look (no window on show) ---------------------------------------------

def wait_until(test, seconds, monitor):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline and not monitor.abortRequested():
        if test():
            return True
        monitor.waitForAbort(0.2)
    return test()


def settled():
    where, dialog = nolock.each("Window.IsActive(home) | Window.IsActive(addonbrowser) | Window.IsActive(settings)"
                                " | Window.IsActive(addoninformation) | Window.IsActive(programs)",
                                "System.HasActiveModalDialog")
    return where and not dialog


def set_region():
    """España (24 horas), else the 24-hour clock alone: no skin reload."""
    if kodi.setting("locale.country") != REGION and not kodi.set_setting("locale.country", REGION):
        kodi.set_setting("locale.use24hourclock", "24hours")


def look_in_place():
    """Spanish and Kodyfin's look already on: nothing that reloads the skin to do."""
    return kodi.setting("locale.language") == LANGUAGE and kodi.setting("lookandfeel.skin") == SKIN


def look_step(monitor):
    """Spanish with España (24 horas), then Kodyfin's skin, whose change Kodi asks to keep: the
    user's Yes (in our look) keeps it, and if nobody answers in 10 s or the skin fails to load
    Kodi goes back to Estuary by itself. (language set, skin kept)."""
    language = kodi.setting("locale.language") == LANGUAGE
    changed = False
    if not language:
        changed = True
        xbmcgui.Dialog().notification("Kodyfin", string(32049), ADDON.getAddonInfo("icon"), 4000, False)
        if not kodi.installed(LANGUAGE):
            kodi.install(LANGUAGE, monitor)
        if kodi.set_setting("locale.language", LANGUAGE):
            # Kodi loads the language's strings and reloads the skin
            language = wait_until(lambda: xbmc.getLanguage(xbmc.ENGLISH_NAME) == "Spanish", 30, monitor)
            monitor.waitForAbort(2)
    if language:
        set_region()
    skin = kodi.setting("lookandfeel.skin") == SKIN
    if not skin and kodi.installed(SKIN):
        changed = True
        xbmcgui.Dialog().notification("Kodyfin", string(32048), ADDON.getAddonInfo("icon"), 6000, False)
        monitor.waitForAbort(1.5)
        kodi.set_setting("lookandfeel.skin", SKIN)
        # Kodi asks to keep it (10 s); its answer, or its going back, is final once the question is gone
        asked = wait_until(lambda: nolock.holds("Window.IsVisible(yesnodialog)"), 20, monitor)
        if asked:
            wait_until(lambda: not nolock.holds("Window.IsVisible(yesnodialog)"), 30, monitor)
        monitor.waitForAbort(1.5)
        skin = kodi.setting("lookandfeel.skin") == SKIN
    if changed:
        wait_until(settled, 20, monitor)
        monitor.waitForAbort(0.5)
    return language, skin


# ----- typing: with the remote or on the phone -------------------------------------------------

class Entry(object):
    """A step's values typed with our keyboard or sent from the phone's page (mockup 90). check
    (values) -> (taken, message) runs in a thread or the page's server; taken ends the entry."""

    def __init__(self, ui, fields, check, page_texts):
        self.ui, self.fields, self.check = ui, fields, check
        self.form = None
        self.image = ""
        self.shown_url = ""
        address = kodi.ip_address()
        if address:
            try:
                self.form = phoneform.PhoneForm(fields, page_texts, self.received)
            except OSError as error:
                kodi.log("the phone's page: {}".format(error), xbmc.LOGWARNING)
        if self.form:
            url = self.form.url(address)
            self.image = qr_image(url, "qr-{}.png".format(self.form.token))
            self.shown_url = url.split("://", 1)[-1]

    def received(self, values):
        """A submission from the phone, in the page's server: checked there, so the phone hears
        at once; the TV says it too."""
        self.ui.post(("status", string(32087)))
        taken, message = self.check(values)
        self.ui.post(("phone", values) if taken else ("status", message))
        return taken, message

    def close(self):
        if self.form:
            self.form.close()
            self.form = None
        if self.image:
            try:
                os.remove(self.image)
            except OSError:
                pass
            self.image = ""

    def props(self):
        if not self.form:
            return {}
        return {"qr": self.image, "url": self.shown_url, "phoneeyebrow": string(32080), "phonetext": string(32081)}


def qr_image(url, name):
    """The QR code of a URL as a PNG in the profile, as large as fits QR_SIZE in whole pixels a
    module and centred on it, so Kodi draws it 1:1: its path."""
    modules = qr.matrix(url)
    path = profile_path(name)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as stored:
        stored.write(qr.png(modules, scale=qr.fitting_scale(modules, QR_SIZE), canvas=QR_SIZE))
    return path


def page_texts(step, title, intro):
    return {"eyebrow": "Kodyfin · " + string(NAMES[step]), "title": title, "intro": intro,
            "submit": string(32082), "done": string(32083), "empty": string(32084), "already": string(32085),
            "failed": string(32086)}


def keyboard(heading, default="", hidden=False):
    option = xbmcgui.ALPHANUM_HIDE_INPUT if hidden else 0
    typed = xbmcgui.Dialog().input(heading, defaultt=default, type=xbmcgui.INPUT_ALPHANUM, option=option)
    return (typed or "").strip()


def typed_entry(ui, step, title, body, fields, check, typed, optional, status="", keyboard_label=32011,
                skip_label=32008):
    """The entry screen until a value is taken: ("taken", values), ("skip", None), ("back", None)
    or ("quit", None). typed() asks with the remote: values, or None when cancelled. skip_label:
    Ahora no, or Seguir where the step already has a value."""
    entry = Entry(ui, fields, check, page_texts(step, title, body))
    buttons = [("keyboard", string(keyboard_label), "keyboard")]
    if optional:
        buttons.append(("skip", string(skip_label), "next"))
    try:
        ui.screen("entry", ui.eyebrow(step, optional), title, body, buttons=buttons, hint=string(32003), status=status,
                  **entry.props())
        while True:
            event, value = ui.wait()
            if event in ("back", "quit"):
                return event, None
            if event == "button" and value == "skip":
                return "skip", None
            if event == "phone":
                return "taken", value
            if event == "status":
                ui.prop("status", value)
                continue
            if event == "button" and value == "keyboard":
                values = typed()
                if not values:
                    continue
                ui.prop("status", string(32059))
                task = Task(lambda: check(values))
                if ui.busy(lambda: task.done) == "quit":
                    return "quit", None
                taken, said = task.result if task.result else (False, string(32086))
                if taken:
                    return "taken", values
                ui.prop("status", said)
    finally:
        entry.close()


# ----- the steps -----------------------------------------------------------------------------

def welcome(ui, resume=False):
    """Mockup 88, with what to have at hand for the steps still to do; resume: the setup was left
    halfway, and it carries on where it was."""
    ui.show_step(None)
    needs = wizard.needs(ui.steps, ui.state)
    values = {"needs": string(32033) if needs else ""}
    for number, need in enumerate(needs[:3], 1):
        name, why, icon = NEEDS[need]
        values["need{}".format(number)] = "{}  [COLOR quiet]{}[/COLOR]".format(string(name), string(why))
        values["needicon{}".format(number)] = icon
    if resume:
        eyebrow, title, body, button, hint = 32000, 32027, 32028, 32009, 32029
    else:
        eyebrow, title, body, button, hint = 32030, 32031, 32032, 32041, 32042
    ui.screen("welcome" if needs else "message", string(eyebrow), string(title), string(body), big=True,
              buttons=[("start", string(button), "play")], hint=string(hint), **values)
    event, _ = ui.wait()
    return "next" if event == "button" else ("quit" if event == "quit" else "back")


def check_address(text):
    """A typed Jellyfin address that answers: ((address, name), None), or (None, why) for the
    screen (wizard.address_problem). Without a scheme, https first, then http (a server at home
    often has no certificate)."""
    text = (text or "").strip().rstrip("/")
    if not text:
        return None, "noanswer"
    candidates = [preferences.normal_address(text)]
    if "://" not in text:
        candidates.append("http://" + text)
    causes = []
    for address in candidates:
        try:
            info = jellyfin.Client(address, "", "", "kodyfin-setup", version=ADDON.getAddonInfo("version"),
                                   timeout=8).public_info() or {}
        except jellyfin.JellyfinError as error:
            causes.append(error.__cause__ if isinstance(error.__cause__, OSError) else None)
            continue
        if isinstance(info, dict) and (info.get("Id") or info.get("ServerName")):
            return (address, info.get("ServerName") or ""), None
        causes.append(None)
    return None, wizard.address_problem(causes, bool(kodi.ip_address()))


def ask_address(ui, current=""):
    """Jellyfin's address, typed or sent from the phone, once one answers: (address, "taken"), or
    (None, "back" or "quit")."""
    found = {}

    def check(values):
        result, problem = check_address(values.get("address"))
        if result:
            found["address"] = result[0]
            return True, string(32083)
        return False, string(ADDRESS_PROBLEMS[problem])

    def typed():
        text = keyboard(string(32056), current)
        return {"address": text} if text else None

    fields = [phoneform.Field("address", string(32058), value=current, hint="jellyfin.ejemplo.org")]
    event, _ = typed_entry(ui, "jellyfin", string(32056), string(32057), fields, check, typed, optional=False)
    if event == "taken" and found.get("address"):
        return found["address"], "taken"
    return None, "quit" if event == "quit" else "back"


def code_screen(ui, host, renewed=False, code="", left=""):
    """Mockup 89: the code large, its ten minutes as a line, waiting for the approval. renewed: the
    one before expired, and the user may have been typing it."""
    ui.screen("code", ui.eyebrow("jellyfin"), string(32050), string(32051), buttons=[("address", string(32055), "edit")],
              hint=string(32002), waiting=string(32066 if renewed else 32052), note=string(32053),
              address="JELLYFIN · " + host, code=code, left=left)


def quick_connect(ui, address, device):
    """The code until a Jellyfin app approves it (mockup 89): ("ok", answer), ("address", None) to
    type another address, ("back", None), ("quit", None), or ("failed", reason). A code that
    expires is followed by a new one, said so."""
    api = jellyfin.Client(address, "", "", device, device="Kodi", version=plugin().getAddonInfo("version"), timeout=10)
    host = preferences.host_of(address)
    renewed = False

    def tick():
        if ui.code_started is not None:
            elapsed = time.monotonic() - ui.code_started
            left = max(0, int(CODE_LIFE - elapsed))
            ui.prop("left", string(32054).format(time="{}:{:02d}".format(left // 60, left % 60)))
            ui.progress(elapsed * 100 / CODE_LIFE)

    while True:
        cancel = threading.Event()
        ui.code_started = None
        code_screen(ui, host, renewed)
        ui.progress(0)

        def work(cancel=cancel):
            def wait(seconds):
                cancel.wait(seconds)
                return ui.monitor.abortRequested()

            return preferences.sign_in(api, lambda code: ui.post(("code", code)), wait, cancel.is_set,
                                       every=QUICK_CONNECT_POLL, give_up=CODE_LIFE)

        task = Task(work)
        while True:
            event, value = ui.wait(until=lambda: task.done, tick=tick)
            if event == "code":
                ui.code_started = time.monotonic()
                ui.prop("code", value if len(value) != 6 else value[:3] + " " + value[3:])
                continue
            if event in ("back", "quit") or (event == "button" and value == "address"):
                cancel.set()
                return ("address" if event == "button" else event), None
            if event == "done":
                break
        if isinstance(task.error, preferences.SignInError):
            if task.error.reason == "expired":
                renewed = True
                continue  # a new code: the user may be slow
            return "failed", task.error.reason
        if task.error or not task.result:
            return "failed", "unreachable"
        return "ok", task.result


def sign_in_failed(ui, reason, host):
    """Why the sign-in stopped and what to do: Quick Connect off in this Jellyfin, or no answer."""
    title, body = SIGN_IN_PROBLEMS.get(reason, SIGN_IN_PROBLEMS["unreachable"])
    message(ui, "jellyfin", string(title), string(body), status="JELLYFIN · " + host,
            buttons=[("retry", string(32010), "retry"), ("address", string(32055), "edit")])


def jellycon_failed(ui, result):
    title, body = JELLYCON_PROBLEMS.get(result, JELLYCON_PROBLEMS[jellycon.FAILED])
    message(ui, "jellyfin", string(title), string(body),
            buttons=[("retry", string(32010), "retry"), ("next", string(32009), "next")])


def jellycon_rows(held):
    """The JellyCon part's lines: Kodyfin in, Jellyfin's repository when the wizard turned it off
    (held), and JellyCon at work."""
    rows = [("kodyfin", "Kodyfin", string(32068), "done")]
    if held:
        rows.append(("repository", string(32199), string(32200), "done"))
    return rows + [("jellycon", "JellyCon", "", "working")]


def jellycon_part(ui, address, token, user_id, name, device, hello):
    """JellyCon with the same approval (spec: JellyCon integration): a session of its own, its
    settings, and installed when missing, the release Kodyfin pins: Jellyfin's own repository,
    where the device has it on, is turned off first when JellyCon is to install or came from it,
    and its line says so. "next" once it is ready or the user goes on without it, "back", or
    "quit". Probar otra vez tries again where it stopped, with no new code."""
    api = jellyfin.Client(address, token, user_id, device, device="Kodi", version=plugin().getAddonInfo("version"),
                          timeout=15)
    held = False
    while True:
        installing = not kodi.installed(wizard.JELLYCON)
        held = jellycon.hold_jellyfin_repository() or held
        # The lines first: the screen's fade brings them in with it
        ui.checks(jellycon_rows(held))
        ui.screen("checklist", ui.eyebrow("jellyfin"), hello, string(32071 if installing else 32065), working="true",
                  hint=string(32012))
        task = Task(lambda: jellycon.sign_in(address, api, name, user_id, ui.monitor))
        if ui.busy(lambda: task.done) == "quit":
            return "quit"
        result = task.result or jellycon.FAILED
        ui.prop("working", "")
        if result in jellycon.READY:
            ui.check("jellycon", "done", string(JELLYCON_DONE[result]))
            ui.pause(1.2)
            return "next"
        ui.check("jellycon", "skipped", string(32142))
        jellycon_failed(ui, result)
        event, choice = ui.wait()
        if event in ("back", "quit"):
            return event
        if choice == "next":
            return "next"


def hello_of(name):
    """What the Jellyfin step says once in: "Hola, Marta" (or "Dentro" without a name)."""
    return string(32064).format(name=name) if name else string(32068)


def signed_in(ui, settings, address, device):
    """The step again once Kodyfin is in (Back, the setup resumed, Ajustes' menu): who is in,
    JellyCon got ready when it is not, or another account. "next", "back", "quit" or "again"."""
    name = settings.getSetting("user_name")
    hello = hello_of(name)
    while True:
        ready = jellycon.ready(address, name)
        buttons = [("next", string(32009), "next"), ("again", string(32073), "user")]
        if not ready:
            buttons.insert(0, ("jellycon", string(32075), "retry"))
        message(ui, "jellyfin", hello, string(32072 if ready else 32074), status="JELLYFIN · " + preferences.host_of(address),
                buttons=buttons)
        event, choice = ui.wait()
        if event in ("back", "quit"):
            return event
        if choice != "jellycon":
            return choice
        outcome = jellycon_part(ui, address, settings.getSetting("token"), settings.getSetting("user_id"), name, device,
                                hello)
        if outcome in ("next", "quit"):
            return outcome


def jellyfin_step(ui):
    settings = plugin()
    address = settings.getSetting("server_url")
    device = settings.getSetting("device_id") or uuid.uuid4().hex
    if address and settings.getSetting("token") and settings.getSetting("user_id"):
        choice = signed_in(ui, settings, address, device)
        if choice != "again":
            return choice, hello_of(settings.getSetting("user_name"))
    elif not address:
        address, event = ask_address(ui)
        if not address:
            return event, ""
    while True:
        outcome, value = quick_connect(ui, address, device)
        if outcome in ("back", "quit"):
            return outcome, ""
        if outcome == "address":
            typed, event = ask_address(ui, address)
            if event == "quit":
                return "quit", ""
            address = typed or address
            continue
        if outcome == "failed":
            sign_in_failed(ui, value, preferences.host_of(address))
            event, choice = ui.wait()
            if event in ("back", "quit"):
                return event, ""
            if choice == "address":
                typed, event = ask_address(ui, address)
                if event == "quit":
                    return "quit", ""
                address = typed or address
            continue
        break
    answer = value
    user = answer.get("User") or {}
    name = user.get("Name") or ""
    changed = user.get("Id") != settings.getSetting("user_id")
    for key, setting in preferences.login_values(address, device, answer):
        settings.setSetting(key, setting)
    if changed:
        preferences.forget_user_files(kodi.path("special://profile/addon_data/{}/".format(PLUGIN)))
    stamp = str(int(time.time()))
    for key in ("kodyfin.refresh", "kodyfin.watched", "kodyfin.libraries"):
        HOME.setProperty(key, stamp)  # Inicio loads its rows for this user
    hello = hello_of(name)
    ui.mark("jellyfin", wizard.DONE, hello)
    outcome = jellycon_part(ui, address, answer.get("AccessToken") or "", user.get("Id") or "", name, device, hello)
    return outcome, hello


def tmdb_step(ui):
    settings = plugin()
    had = bool(settings.getSetting("tmdb_key").strip())
    kept = {}

    def check(values):
        key = (values.get("key") or "").strip()
        if not key:
            return False, string(32084)
        try:
            accepted = tmdb.Client(key, timeout=10).check_key()
        except tmdb.TmdbError as error:
            kodi.log("TMDb: {}".format(error), xbmc.LOGWARNING)
            return False, string(32097)
        if accepted:
            kept["key"] = key
            return True, string(32093)
        return False, string(32094)

    def typed():
        key = keyboard(string(32092))
        return {"key": key} if key else None

    fields = [phoneform.Field("key", string(32092))]
    event, values = typed_entry(ui, "tmdb", string(32090), string(32091), fields, check, typed, optional=True,
                                status=string(32096) if had else "", skip_label=32009 if had else 32008)
    if event == "skip" and had:
        return "next", wizard.note(ui.state, "tmdb") or string(32095)
    if event != "taken":
        return event, ""
    settings.setSetting("tmdb_key", kept.get("key") or values.get("key", ""))
    return "next", string(32095)


def trakt_knows(trakt, client_id):
    """Whether Trakt knows an app's Client ID: True, False, or None when Trakt cannot be asked. It
    asks for a device code, which expires unused (the plugin's login asks for its own): no account
    is touched."""
    api = trakt.Client(client_id, version=ADDON.getAddonInfo("version"), timeout=10)
    try:
        api.device_code()
        return True
    except trakt.TraktError as error:
        return False if error.status in (401, 403) else None
    finally:
        api.close()


def trakt_app(ui, trakt, settings, status=""):
    """The Client ID of the user's Trakt app on our entry screen (long: best pasted from the
    phone), checked with Trakt before it is kept. "taken", "skip", "back" or "quit"."""

    def check(values):
        client_id = (values.get("client_id") or "").strip()
        if not wizard.looks_like_client_id(client_id):
            return False, string(32102)
        if trakt_knows(trakt, client_id) is False:
            return False, string(32101)
        return True, string(32083)

    def typed():
        text = keyboard(string(32105), settings.getSetting("trakt_client_id"))
        return {"client_id": text} if text else None

    fields = [phoneform.Field("client_id", string(32105))]
    event, values = typed_entry(ui, "trakt", string(32103), string(32104), fields, check, typed, optional=True,
                                status=status, keyboard_label=32013)
    if event == "taken":
        settings.setSetting("trakt_client_id", values["client_id"].strip())
    return event


def trakt_login(ui):
    """The plugin's own device login, RunScript(plugin.video.kodyfin,trakt): its code in our dialog
    over the window; its result once Window(Home).Property(kodyfin.trakt.login) leaves running.
    No dialog for a while and still running: it did not start."""
    HOME.setProperty(TRAKT_RESULT, "running")
    xbmc.executebuiltin("RunScript({},trakt)".format(PLUGIN))
    started = time.monotonic()
    seen = {"dialog": started}

    def ended():
        """Asked every TICK while the login runs: an infolabel and GetInfoBooleans, no GUI lock."""
        now = time.monotonic()
        if nolock.holds("System.HasActiveModalDialog"):
            seen["dialog"] = now
        return (nolock.home_property(TRAKT_RESULT) not in ("running", "") or now - seen["dialog"] > 15
                or now - started > 900)

    if ui.busy(ended) == "quit":
        return "quit"
    result = HOME.getProperty(TRAKT_RESULT) or "failed"
    HOME.clearProperty(TRAKT_RESULT)
    return result


def trakt_step(ui):
    """Trakt (spec: Playback service, Trakt): the app's Client ID when the plugin has none (or Trakt
    did not know it), then Conectar runs the plugin's own device login. Connected, the sync of what
    is watched, both ways (the service's trakt_sync, off until the user says yes)."""
    trakt = trakt_module()
    settings = plugin()
    status = ""
    ask = not settings.getSetting("trakt_client_id").strip()
    while True:
        if ask:
            event = trakt_app(ui, trakt, settings, status)
            if event != "taken":
                return event, ""
            ask, status = False, ""
        account = trakt.read_account(kodi.path(trakt.FOLDER))
        connected = bool(account and not account.get("lost"))
        note = string(32106).format(name=trakt.name_of(account)) if connected and trakt.name_of(account) else ""
        message(ui, "trakt", string(32100), string(32191), status=status or note, optional=True,
                buttons=[("connect", string(32190), "phone"), ("skip", string(32009 if connected else 32008), "next")])
        event, choice = ui.wait()
        if event in ("back", "quit"):
            return event, ""
        if choice == "skip":
            return ("next", note or string(32198)) if connected else ("skip", "")
        result = trakt_login(ui)
        if result == "quit":
            return "quit", ""
        if result == "cancelled":
            status = ""
            continue
        if result != "connected":
            ask = result in ("noapp", "failed:refused")
            status = string(TRAKT_PROBLEMS.get(result, 32197))
            continue
        account = trakt.read_account(kodi.path(trakt.FOLDER)) or {}
        note = string(32106).format(name=trakt.name_of(account)) if trakt.name_of(account) else string(32198)
        # Syncing what is watched, both ways, is the user's choice, asked once here (Ajustes' switch
        # changes it later): the first sync moves both histories. Back: the step's screen again
        message(ui, "trakt", string(32192), string(32193), status=note, optional=True,
                buttons=[("history", string(32194), "next"), ("nohistory", string(32195), "next")])
        event, choice = ui.wait()
        if event == "quit":
            return "quit", note
        if event == "back":
            status = ""
            continue
        service = kodi.addon(SERVICE)
        if service is not None:
            service.setSettingBool("trakt_sync", choice == "history")
        return "next", note


def opensubtitles_test(ui):
    """The OpenSubtitles add-on's own test of the account it holds (test_connection.py): its
    verdict (wizard.opensubtitles_verdict), or None when it said nothing within 30 s. It tells in
    English, in an OK dialog, and then opens its settings as it ends: both are closed as they
    come, and the wizard says how it went in Spanish."""
    addon = kodi.addon(kodisettings.OPENSUBTITLES)

    def verdict():
        fresh = kodi.addon(kodisettings.OPENSUBTITLES)
        return fresh.getSetting(kodisettings.OPENSUBTITLES_STATUS) if fresh else ""

    # Emptied first: the same answer twice in a minute would read as no answer
    addon.setSetting(kodisettings.OPENSUBTITLES_STATUS, "")
    xbmc.executebuiltin("RunScript({})".format(kodisettings.OPENSUBTITLES_TEST))
    if not wait_until(lambda: verdict() != "", 30, ui.monitor):
        return None
    status = verdict()
    for window in (OK_DIALOG, ADDON_SETTINGS):
        if wait_until(lambda: nolock.holds("Window.IsActive({})".format(window)), 4, ui.monitor):
            xbmc.executebuiltin("Dialog.Close({},true)".format(window))
    wait_until(lambda: not nolock.holds("System.HasActiveModalDialog"), 3, ui.monitor)
    return wizard.opensubtitles_verdict(status)


def opensubtitles_step(ui):
    addon = kodi.addon(kodisettings.OPENSUBTITLES)
    if addon is None:
        return "skip", ""
    user = addon.getSetting(kodisettings.OPENSUBTITLES_USER)
    had = bool(user and addon.getSetting(kodisettings.OPENSUBTITLES_PASSWORD))
    status = string(32118).format(user=user) if had else ""

    def check(values):
        if not (values.get("user") and values.get("password")):
            return False, string(32084)
        if "@" in values["user"]:
            return False, string(32119)
        return True, string(32083)

    def typed():
        name = keyboard(string(32112), addon.getSetting(kodisettings.OPENSUBTITLES_USER))
        if not name:
            return None
        password = keyboard(string(32113), hidden=True)
        return {"user": name, "password": password} if password else None

    fields = [phoneform.Field("user", string(32112)), phoneform.Field("password", string(32113), secret=True)]
    while True:
        event, values = typed_entry(ui, "opensubtitles", string(32110), string(32111), fields, check, typed,
                                    optional=True, status=status, skip_label=32009 if had else 32008)
        if event == "skip" and had:
            return "next", wizard.note(ui.state, "opensubtitles") or string(32117)
        if event != "taken":
            return event, ""
        # Only OpenSubtitles' own settings keep the account; what it had comes back if it is refused
        before = (addon.getSetting(kodisettings.OPENSUBTITLES_USER), addon.getSetting(kodisettings.OPENSUBTITLES_PASSWORD))
        addon.setSetting(kodisettings.OPENSUBTITLES_USER, values["user"])
        addon.setSetting(kodisettings.OPENSUBTITLES_PASSWORD, values["password"])
        values.clear()
        message(ui, "opensubtitles", string(32110), status=string(32116), hint=string(32012), optional=True)
        verdict = opensubtitles_test(ui)
        if verdict == "ok":
            return "next", string(32114)
        if verdict not in OPENSUBTITLES_PROBLEMS:
            # No answer, or OpenSubtitles busy or out of reach: the account stays, unchecked
            return "next", string(32117)
        addon.setSetting(kodisettings.OPENSUBTITLES_USER, before[0])
        addon.setSetting(kodisettings.OPENSUBTITLES_PASSWORD, before[1])
        status = string(OPENSUBTITLES_PROBLEMS[verdict])


def kodi_rows(memory_mb=None, android=None):
    rows = []
    for group in kodisettings.GROUPS:
        name, value = CHECK_TEXTS[group]
        shown = string(value) if value else ""
        if group == "cache":
            shown = string(32131).format(mb=kodisettings.cache_size(memory_mb))
        if group == "passthrough" and not android:
            shown = string(32136)
        rows.append((group, string(name), shown))
    return rows


def kodi_step(ui, apply_group=None):
    """Kodi's settings group by group (mockup 91). apply_group(group) -> (state, settings set):
    kodisetup's, or a preview's stand-in that sets nothing."""
    apply_group = apply_group or kodisetup.apply_group
    # The lines first: the screen's fade brings them in with it
    ui.checks([(group, name, shown, "pending")
               for group, name, shown in kodi_rows(kodisetup.memory_mb(), kodi.is_android())])
    ui.screen("checklist", ui.eyebrow("kodi"), string(32120), string(32121), hint=string(32012), working="true")
    total = 0
    for group in kodisettings.GROUPS:
        ui.check(group, "working")
        ui.pause(0.25)  # each line seen ticking off
        try:
            state, count = apply_group(group)
        except Exception:
            kodi.log(traceback.format_exc(), xbmc.LOGWARNING)
            state, count = kodisetup.FAILED, 0
        total += count
        if state == kodisetup.SKIPPED:
            ui.check(group, "skipped", string(32136) if not kodi.is_android() else string(32137))
        elif state == kodisetup.FAILED:
            ui.check(group, "skipped", string(32142))
        else:
            ui.check(group, "done")
    ui.prop("working", "")
    note = string(32141).format(count=total)
    ui.mark("kodi", wizard.DONE, note)
    ui.screen("checklist", ui.eyebrow("kodi"), string(32120), string(32121), buttons=[("next", string(32009), "next")],
              hint=string(32003))
    event, _ = ui.wait()
    return ("next" if event == "button" else event), note


def remote_values(password):
    return {"remoteeyebrow": string(32163), "remotetext": string(32152), "addresslabel": string(32153),
            "userlabel": string(32154), "passwordlabel": string(32155), "ip": kodisetup.remote_address(),
            "user": kodisettings.WEB_USER, "password": password, "remotenote": string(32156 if password else 32157)}


def phone_step(ui, last):
    """The phone as a remote: the web server on with a strong password, shown while the wizard is
    open (made in this run); one already strong is kept (the dev tools read it from their .env).
    last: the end of the whole setup, as mockup 92 draws it, where Back goes to Inicio too."""
    on, strong = kodisetup.web_server()
    password = ui.password if ui.password and kodi.setting("services.webserverpassword") == ui.password else ""
    if not (on and strong) and not password:
        message(ui, "phone", string(32150), string(32160), hint=string(32012))
        made = kodisettings.new_password()
        if not kodisetup.web_on(made):
            message(ui, "phone", string(32159), string(32166),
                    buttons=[("retry", string(32010), "retry"), ("next", string(32009), "next")])
            event, choice = ui.wait()
            if event in ("back", "quit"):
                return event, ""
            return ("again", "") if choice == "retry" else ("skip", "")
        ui.password = password = made
    note = string(32161 if password else 32162)
    ui.mark("phone", wizard.DONE, note)
    if last:
        ui.show_step(None)
        if wizard.outcome(ui.state, "look") == wizard.DONE:
            ui.finish()
    while True:
        buttons = [("home", string(32173), "home")] if last else [("next", string(32009), "next")]
        if not password:
            buttons.append(("another", string(32158), "retry"))
        if last:
            ui.screen("remote", string(32170), string(32171), string(32172), big=True, buttons=buttons,
                      hint=string(32174), **remote_values(password))
        else:
            ui.screen("remote", ui.eyebrow("phone"), string(32150), string(32151), buttons=buttons,
                      hint=string(32003), **remote_values(password))
        event, choice = ui.wait()
        if event == "quit":
            return event, note
        if event == "back":
            return ("home" if last else "back"), note
        if choice == "another":
            made = kodisettings.new_password()
            if kodisetup.web_on(made):
                ui.password = password = made
                note = string(32161)
                ui.mark("phone", wizard.DONE, note)
            continue
        return ("home" if choice == "home" else "next"), note


def done_screen(ui):
    """The end when the phone step did not draw it (Kodi's remote control refused or left for
    later): "home" or "quit"."""
    ui.show_step(None)
    ui.screen("message", string(32170), string(32171), string(32164), big=True,
              buttons=[("home", string(32173), "home")], hint=string(32174))
    event, _ = ui.wait()
    return "quit" if event == "quit" else "home"


STEP_FUNCTIONS = {"jellyfin": jellyfin_step, "tmdb": tmdb_step, "trakt": trakt_step,
                  "opensubtitles": opensubtitles_step, "kodi": kodi_step}


def run_step(ui, step, last=False):
    """One step on its screens: (outcome, note), outcome next, skip, back, quit, home or again."""
    ui.show_step(step)
    if step == "phone":
        return phone_step(ui, last)
    return STEP_FUNCTIONS[step](ui)


# ----- the flows -------------------------------------------------------------------------------

def look_failed(ui):
    message(ui, "look", string(32045), string(32046),
            buttons=[("retry", string(32010), "retry"), ("next", string(32047), "next")])
    event, choice = ui.wait()
    return "quit" if event == "quit" else (choice or "next")


def first_run(monitor):
    steps = wizard.steps_on(available())
    state = wizard.read_state(profile_path())
    while True:
        language, skin = look_step(monitor)
        if language and skin:
            state = wizard.mark(state, "look", wizard.DONE, string(32043))
            save_state(state)
        ui = Ui(monitor, steps, state, "flow")
        ui.open()
        if not skin:
            choice = look_failed(ui)
            if choice == "retry":
                ui.leave_to_home()
                continue
            if choice == "quit":
                ui.close()
                return
        break
    order = [step for step in steps if step != "look"]
    resume = wizard.resumes(steps, ui.state)
    if welcome(ui, resume) != "next":
        ui.close()
        return
    ui.begin()
    first = wizard.first_open(order, ui.state) if resume else order[0]
    index = order.index(first) if first else len(order)
    end_shown = False
    while 0 <= index < len(order):
        step = order[index]
        outcome, note = run_step(ui, step, last=step == order[-1])
        if outcome == "quit":
            ui.close()
            return
        if outcome == "back":
            if index == 0:
                if welcome(ui, resume) != "next":
                    ui.close()
                    return
                continue
            index -= 1
            continue
        if outcome == "again":
            continue
        if outcome == "skip":
            if wizard.outcome(ui.state, step) != wizard.DONE:
                ui.mark(step, wizard.SKIPPED)
        else:
            ui.mark(step, wizard.DONE, note)
        end_shown = end_shown or outcome == "home"
        index += 1
    # Finished only with Kodyfin's look on: else the wizard comes back to try it at the next start
    if wizard.outcome(ui.state, "look") == wizard.DONE and not wizard.finished(ui.state):
        ui.finish()
    if not end_shown and done_screen(ui) == "quit":
        ui.close()
        return
    kodi.log("setup finished")
    ui.leave_to_home()


def menu(monitor):
    steps = wizard.steps_on(available())
    state = wizard.read_state(profile_path())
    ui = Ui(monitor, steps, state, "menu")
    ui.open()
    while True:
        ui.show_step(None)
        ui.screen("message", string(32000), string(32180), string(32181), hint=string(32182))
        ui.focus(STEPS)
        event, value = ui.wait()
        if event in ("back", "quit"):
            ui.close()
            return
        if event != "step" or value is None or not 0 <= value < len(steps):
            continue
        step = steps[value]
        if step == "look":
            if look_in_place():
                # Nothing that reloads the skin: said here, with the clock put right
                set_region()
                ui.show_step("look")
                ui.mark("look", wizard.DONE, string(32043))
                message(ui, "look", string(32186), string(32187), buttons=[("next", string(32009), "next")])
                if ui.wait()[0] == "quit":
                    ui.close()
                    return
                continue
            # Kodi reloads the skin for the language and the look: the window goes first
            ui.close()
            language, skin = look_step(monitor)
            if language and skin:
                state = wizard.mark(ui.state, "look", wizard.DONE, string(32043))
                save_state(state)
            ui = Ui(monitor, steps, wizard.read_state(profile_path()), "menu")
            ui.open()
            continue
        while True:
            outcome, note = run_step(ui, step)
            if outcome != "again":
                break
        if outcome == "quit":
            ui.close()
            return
        if outcome in ("next", "home"):
            ui.mark(step, wizard.DONE, note)
        elif outcome == "skip" and wizard.outcome(ui.state, step) == wizard.PENDING:
            ui.mark(step, wizard.SKIPPED)
        if (all(wizard.outcome(ui.state, s) == wizard.DONE or s in wizard.OPTIONAL for s in steps)
                and not wizard.finished(ui.state)):
            ui.finish()


# ----- previews: each screen with made-up values, to compare with its mockup ------------------------

PREVIEW_HOST = "jellyfin.ejemplo.org"
PREVIEW_URL = "http://192.168.1.50:8095/k7vqm3"


def preview_plan(which):
    """The steps' states a preview shows on the left."""
    look = [("look", wizard.DONE, string(32043))]
    signed = look + [("jellyfin", wizard.DONE, string(32064).format(name="Marta"))]
    keyed = signed + [("tmdb", wizard.DONE, string(32095))]
    accounts = keyed + [("trakt", wizard.SKIPPED, ""), ("opensubtitles", wizard.DONE, string(32114))]
    tuned = accounts + [("kodi", wizard.DONE, string(32141).format(count=37))]
    plans = {"resume": signed, "signedin": signed, "jellycon": look, "jellycon-held": look, "jellycon-refused": signed,
             "tmdb": signed,
             "tmdb-refused": signed, "trakt": keyed, "trakt-app": keyed, "trakt-sync": keyed,
             "opensubtitles": keyed + [("trakt", wizard.SKIPPED, "")], "kodi": accounts, "phone-refused": tuned,
             "done": tuned + [("phone", wizard.DONE, string(32161))], "done-nophone": tuned + [("phone", wizard.SKIPPED, "")]}
    return plans.get(which, look)


def preview(monitor, which):
    steps = wizard.steps_on({"trakt": True, "opensubtitles": True})
    state = {"steps": {}}
    for step, outcome, note in preview_plan(which):
        state = wizard.mark(state, step, outcome, note)
    ui = Ui(monitor, steps, state, "menu" if which in ("menu", "look") else "flow")
    ui.keeps = False
    ui.open()
    qr_path = ""

    def entry(step, title, body, status="", optional=True, keyboard_label=32011, skip_label=32008):
        ui.show_step(step)
        buttons = [("keyboard", string(keyboard_label), "keyboard")]
        if optional:
            buttons.append(("skip", string(skip_label), "next"))
        ui.screen("entry", ui.eyebrow(step, optional), title, body, buttons=buttons, hint=string(32003), status=status,
                  qr=qr_path, url=PREVIEW_URL.split("://", 1)[-1], phoneeyebrow=string(32080),
                  phonetext=string(32081))

    if which in ("tmdb", "tmdb-refused", "trakt-app", "opensubtitles", "address"):
        qr_path = qr_image(PREVIEW_URL, "qr-preview.png")
    if which == "welcome":
        welcome(ui)
    elif which == "resume":
        welcome(ui, resume=True)
    elif which in ("jellyfin", "jellyfin-new"):
        ui.show_step("jellyfin")
        fresh = which == "jellyfin-new"
        code_screen(ui, PREVIEW_HOST, code="482 913", left=string(32054).format(time="10:00" if fresh else "7:52"))
        ui.progress(0 if fresh else 21)
        ui.wait()
    elif which == "address":
        entry("jellyfin", string(32056), string(32057), status=string(32088), optional=False)
        ui.wait()
    elif which in ("jellyfin-off", "jellyfin-unreachable"):
        ui.show_step("jellyfin")
        sign_in_failed(ui, which.split("-", 1)[1], PREVIEW_HOST)
        ui.wait()
    elif which == "signedin":
        ui.show_step("jellyfin")
        message(ui, "jellyfin", string(32064).format(name="Marta"), string(32074), status="JELLYFIN · " + PREVIEW_HOST,
                buttons=[("jellycon", string(32075), "retry"), ("next", string(32009), "next"),
                         ("again", string(32073), "user")])
        ui.wait()
    elif which in ("jellycon", "jellycon-held"):
        ui.show_step("jellyfin")
        ui.checks(jellycon_rows(which == "jellycon-held"))
        ui.screen("checklist", ui.eyebrow("jellyfin"), string(32064).format(name="Marta"), string(32071),
                  working="true", hint=string(32012))
        ui.wait()
    elif which == "jellycon-refused":
        ui.show_step("jellyfin")
        jellycon_failed(ui, jellycon.REFUSED)
        ui.wait()
    elif which == "tmdb":
        entry("tmdb", string(32090), string(32091))
        ui.wait()
    elif which == "tmdb-refused":
        entry("tmdb", string(32090), string(32091), status=string(32094))
        ui.wait()
    elif which == "trakt":
        ui.show_step("trakt")
        message(ui, "trakt", string(32100), string(32191), status=string(32109), optional=True,
                buttons=[("connect", string(32190), "phone"), ("skip", string(32008), "next")])
        ui.wait()
    elif which == "trakt-app":
        entry("trakt", string(32103), string(32104), status=string(32101), keyboard_label=32013)
        ui.wait()
    elif which == "trakt-sync":
        ui.show_step("trakt")
        message(ui, "trakt", string(32192), string(32193), status=string(32106).format(name="marta"), optional=True,
                buttons=[("history", string(32194), "next"), ("nohistory", string(32195), "next")])
        ui.wait()
    elif which == "opensubtitles":
        entry("opensubtitles", string(32110), string(32111), status=string(32115))
        ui.wait()
    elif which == "kodi":
        ui.show_step("kodi")
        looks = ["done"] * 5 + ["working", "pending", "pending", "pending"]
        ui.checks([(group, name, shown, look) for (group, name, shown), look in zip(kodi_rows(None, True), looks)])
        ui.screen("checklist", ui.eyebrow("kodi"), string(32120), string(32121), hint=string(32012), working="true")
        ui.wait()
    elif which == "kodi-run":
        # The step as it runs, with a stand-in that sets nothing: OK starts it, each line ticks off
        ui.show_step("kodi")
        message(ui, "kodi", string(32120), string(32121), buttons=[("next", string(32009), "next")])
        if ui.wait()[0] == "button":

            def pretend(group):
                ui.pause(0.3)
                return (kodisetup.SKIPPED, 0) if group in kodisettings.ANDROID_ONLY else (kodisetup.DONE, 3)

            kodi_step(ui, pretend)
    elif which == "phone-refused":
        ui.show_step("phone")
        message(ui, "phone", string(32159), string(32166),
                buttons=[("retry", string(32010), "retry"), ("next", string(32009), "next")])
        ui.wait()
    elif which == "done":
        ui.show_step(None)
        values = remote_values("k7vq-m3xd-9ptr-w2hf")
        values["ip"] = "192.168.1.50:8080"
        ui.screen("remote", string(32170), string(32171), string(32172), big=True,
                  buttons=[("home", string(32173), "home")], hint=string(32174), **values)
        ui.wait()
    elif which == "done-nophone":
        done_screen(ui)
    elif which == "look-failed":
        look_failed(ui)
    elif which == "look":
        ui.show_step("look")
        message(ui, "look", string(32186), string(32187), buttons=[("next", string(32009), "next")])
        ui.wait()
    elif which == "menu":
        ui.show_step(None)
        ui.screen("message", string(32000), string(32180), string(32181), hint=string(32182))
        ui.focus(STEPS)
        ui.wait()
    ui.close()
    if qr_path:
        try:
            os.remove(qr_path)
        except OSError:
            pass


PREVIEWS = ("welcome", "resume", "jellyfin", "jellyfin-new", "address", "jellyfin-off", "jellyfin-unreachable", "signedin",
            "jellycon", "jellycon-held", "jellycon-refused", "tmdb", "tmdb-refused", "trakt", "trakt-app", "trakt-sync",
            "opensubtitles", "kodi", "kodi-run", "phone-refused", "done", "done-nophone", "look-failed", "look", "menu")


def still_open():
    """The wizard's window still open (under another window), or None."""
    window_id = HOME.getProperty("kodyfin.setup.window")
    if not window_id.isdigit():
        return None
    try:
        xbmcgui.Window(int(window_id))
    except Exception:
        HOME.clearProperty("kodyfin.setup.window")
        return None
    return int(window_id)


def run(argument=""):
    existing = still_open()
    if existing:
        xbmc.executebuiltin("ActivateWindow({})".format(existing))
        return
    monitor = xbmc.Monitor()
    parts = (argument or "").split(",")
    try:
        if parts[0] == "menu":
            menu(monitor)
        elif parts[0] == "preview":
            preview(monitor, parts[1] if len(parts) > 1 and parts[1] in PREVIEWS else "welcome")
        else:
            first_run(monitor)
    except Exception:
        kodi.log(traceback.format_exc(), xbmc.LOGERROR)
        HOME.clearProperty("kodyfin.setup.window")
