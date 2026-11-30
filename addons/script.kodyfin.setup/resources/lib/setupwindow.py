"""The setup wizard (mockups 88 to 92; spec: Repo, build and setup), a Python window whose XML is
the skin's script-kodyfin-setup.xml (a plain copy in this add-on stands in under another skin).

RunScript(script.kodyfin.setup) goes through the steps from the first one left to do; its service
opens it so on a new device. RunScript(script.kodyfin.setup,menu), Ajustes' row, shows the steps
as a menu: OK runs one again. RunScript(script.kodyfin.setup,preview,<screen>) shows a screen with
made-up values and changes nothing, to compare with its mockup.

As Ajustes and Buscar, the window is shown and the script sleeps TICK ms at a time, as Kodi runs a
window's callbacks in the thread that made it while it waits there (searchwindow.py says why not
doModal). Network work runs in threads that post what they find; only this thread touches the
window. The language and the look come first, with no window on show: Kodi reloads the skin for
both, which would leave a window on show with new, empty controls.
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

from . import jellycon, kodi, kodisetup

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

# script-kodyfin-setup.xml
STEPS, CHECKS, PROGRESS = 100, 400, 500
BUTTONS = (9001, 9002, 9003)
PREVIOUS_MENU, NAV_BACK = 10, 92

# The steps' names and what each one's line says while still to do (its strings)
NAMES = {"look": 32020, "jellyfin": 32021, "tmdb": 32022, "trakt": 32023, "opensubtitles": 32024, "kodi": 32025,
         "phone": 32026}
TO_DO = {"jellyfin": 32005, "tmdb": 32004, "trakt": 32004, "opensubtitles": 32004, "kodi": 32006, "phone": 32006,
         "look": 32006}
# Ajustes de Kodi's lines: (name, value), the value worked out for the cache
CHECK_TEXTS = {"subtitles": (32122, 32123), "seek": (32124, 32125), "sounds": (32126, 32127), "lists": (32128, 32129),
               "cache": (32130, None), "display": (32132, 32133), "passthrough": (32134, 32135),
               "screensaver": (32138, 32139), "addons": (32140, None)}

PROPERTIES = ("kind", "eyebrow", "title", "big", "body", "hint", "needs", "need1", "need2", "need3", "code", "left",
              "waiting", "note", "address", "qr", "phoneeyebrow", "phonetext", "url", "status", "working",
              "remoteeyebrow", "remotetext", "addresslabel", "userlabel", "passwordlabel", "ip", "user", "password",
              "remotenote", "b1", "b2", "b3", "i1", "i2", "i3", "mode")

ADDON = xbmcaddon.Addon(ADDON_ID)


def string(string_id):
    return ADDON.getLocalizedString(string_id)


def trakt_module():
    """kodyfin.trakt, where the installed kodyfin connects Trakt (the plugin's RunScript(...,trakt)),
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
        self.check_items = []
        self.code_started = None
        self.shown = {}  # the window's properties as last set

    # ----- the window --------------------------------------------------------------------------

    def open(self):
        self.window = SetupWindow(XML, ADDON.getAddonInfo("path"), "default", "1080i")
        self.window.start(self)
        self.window.setProperty("kodyfin.setup.mode", self.mode)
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
        save_state(self.state)
        self.refresh_steps()

    # ----- a screen ----------------------------------------------------------------------------

    def screen(self, kind, eyebrow="", title="", body="", big=False, buttons=(), hint="", focus=True, **values):
        """A step's screen: its kind's layout, texts, and up to three buttons as (key, label, icon);
        the first one in focus."""
        settings = {"kind": kind, "eyebrow": eyebrow, "title": title, "big": "true" if big else "", "body": body,
                    "hint": hint}
        self.buttons = {}
        for number, (key, label, icon) in enumerate(buttons, 1):
            settings["b{}".format(number)] = label
            settings["i{}".format(number)] = icon
            self.buttons[BUTTONS[number - 1]] = key
        settings.update(values)
        for key in PROPERTIES:
            if key != "mode":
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
            item.setProperty("state", state)
            self.check_items[key] = item
            items.append(item)
        control.addItems(items)

    def check(self, key, state, value=None):
        item = self.check_items.get(key)
        if item is not None:
            item.setProperty("state", state)
            if value is not None:
                item.setLabel2(value)

    def progress(self, percent):
        try:
            self.window.getControl(PROGRESS).setPercent(max(0.0, min(100.0, percent)))
        except (RuntimeError, TypeError, AttributeError):
            pass

    # ----- waiting -----------------------------------------------------------------------------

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
            if self.window_id and xbmcgui.getCurrentWindowId() == 10000:
                away_since = away_since or time.monotonic()
                if time.monotonic() - away_since > 2:
                    self.window = None
                    HOME.clearProperty("kodyfin.setup.window")
                    return "quit", None
            else:
                away_since = None
            if self.focus_due and time.monotonic() >= self.focus_due[1]:
                try:
                    self.window.setFocusId(self.focus_due[0])
                except (RuntimeError, AttributeError):
                    pass
                self.focus_due = None
            with self.lock:
                event = self.events.pop(0) if self.events else None
            if event:
                kind, value = event
                if kind == "click" and value in self.buttons:
                    return "button", self.buttons[value]
                if kind == "click" and value == STEPS:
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

    def on_show(self):
        return xbmcgui.getCurrentWindowId() == self.window_id

    def pause(self, seconds):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline and not self.monitor.abortRequested():
            xbmc.sleep(TICK)


def profile_path(*parts):
    return os.path.join(kodi.path(ADDON.getAddonInfo("profile")), *parts)


def save_state(state):
    wizard.write_state(profile_path(), state)


# ----- the language and the look (no window on show) ---------------------------------------------

def wait_until(test, seconds, monitor):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline and not monitor.abortRequested():
        if test():
            return True
        monitor.waitForAbort(0.2)
    return test()


def settled():
    return (xbmc.getCondVisibility("Window.IsActive(home) | Window.IsActive(addonbrowser) | Window.IsActive(settings)"
                                   " | Window.IsActive(addoninformation) | Window.IsActive(programs)")
            and not xbmc.getCondVisibility("System.HasActiveModalDialog"))


def look_step(monitor):
    """Spanish with España (24 horas), then kodyfin's skin, whose change Kodi asks to keep: the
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
    if language and kodi.setting("locale.country") != REGION and not kodi.set_setting("locale.country", REGION):
        kodi.set_setting("locale.use24hourclock", "24hours")
    skin = kodi.setting("lookandfeel.skin") == SKIN
    if not skin and kodi.installed(SKIN):
        changed = True
        xbmcgui.Dialog().notification("Kodyfin", string(32048), ADDON.getAddonInfo("icon"), 6000, False)
        monitor.waitForAbort(1.5)
        kodi.set_setting("lookandfeel.skin", SKIN)
        # Kodi asks to keep it (10 s); its answer, or its going back, is final once the question is gone
        asked = wait_until(lambda: xbmc.getCondVisibility("Window.IsVisible(yesnodialog)"), 20, monitor)
        if asked:
            wait_until(lambda: not xbmc.getCondVisibility("Window.IsVisible(yesnodialog)"), 30, monitor)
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
        address = kodi.ip_address()
        if address:
            try:
                self.form = phoneform.PhoneForm(fields, page_texts, self.received)
            except OSError as error:
                kodi.log("the phone's page: {}".format(error), xbmc.LOGWARNING)
        if self.form:
            url = self.form.url(address)
            modules = qr.matrix(url)
            scale = max(1, 296 // (len(modules) + 8))
            self.image = profile_path("qr-{}.png".format(self.form.token))
            os.makedirs(os.path.dirname(self.image), exist_ok=True)
            with open(self.image, "wb") as stored:
                stored.write(qr.png(modules, scale=scale))
            self.shown_url = url.split("://", 1)[-1]
        else:
            self.shown_url = ""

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


def page_texts(step, title, intro):
    return {"eyebrow": "Kodyfin · " + string(NAMES[step]), "title": title, "intro": intro,
            "submit": string(32082), "done": string(32083), "empty": string(32084), "already": string(32085),
            "failed": string(32086)}


def keyboard(heading, default="", hidden=False):
    option = xbmcgui.ALPHANUM_HIDE_INPUT if hidden else 0
    typed = xbmcgui.Dialog().input(heading, defaultt=default, type=xbmcgui.INPUT_ALPHANUM, option=option)
    return (typed or "").strip()


def typed_entry(ui, step, title, body, fields, check, typed, optional, status=""):
    """The entry screen until a value is taken: ("taken", values), ("skip", None), ("back", None)
    or ("quit", None). typed() asks with the remote: values, or None when cancelled."""
    entry = Entry(ui, fields, check, page_texts(step, title, body))
    buttons = [("keyboard", string(32011), "keyboard")]
    if optional:
        buttons.append(("skip", string(32008), "next"))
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
                ui.wait(until=lambda: task.done)
                taken, message = task.result if task.result else (False, string(32086))
                if taken:
                    return "taken", values
                ui.prop("status", message)
    finally:
        entry.close()


# ----- the steps -----------------------------------------------------------------------------

def plugin():
    return xbmcaddon.Addon(PLUGIN)


def welcome(ui):
    needs = [(32034, 32035), (32036, 32037)]
    needs.append((32038, 32039) if "trakt" in ui.steps else (32040, 32037))
    lines = {"need{}".format(n): "{}  [COLOR FF8A8F99]{}[/COLOR]".format(string(a), string(b))
             for n, (a, b) in enumerate(needs, 1)}
    ui.show_step(None)
    ui.screen("welcome", string(32030), string(32031), string(32032), big=True, buttons=[("start", string(32041), "play")],
              hint=string(32042), needs=string(32033), **lines)
    event, _ = ui.wait()
    return "next" if event == "button" else ("quit" if event == "quit" else "back")


def check_address(text):
    """A typed Jellyfin address that answers: (address, name), or None. Without a scheme, https
    first, then http (a server at home often has no certificate)."""
    text = (text or "").strip().rstrip("/")
    if not text:
        return None
    candidates = [preferences.normal_address(text)]
    if "://" not in text:
        candidates.append("http://" + text)
    for address in candidates:
        try:
            info = jellyfin.Client(address, "", "", "kodyfin-setup", version=ADDON.getAddonInfo("version"),
                                   timeout=8).public_info() or {}
        except jellyfin.JellyfinError:
            continue
        if info.get("Id") or info.get("ServerName"):
            return address, info.get("ServerName") or ""
    return None


def ask_address(ui, current=""):
    found = {}

    def check(values):
        result = check_address(values.get("address"))
        if result:
            found["address"] = result[0]
            return True, string(32083)
        return False, string(32060)

    def typed():
        text = keyboard(string(32056), current)
        return {"address": text} if text else None

    fields = [phoneform.Field("address", string(32058), value=current, hint="jellyfin.ejemplo.org")]
    event, values = typed_entry(ui, "jellyfin", string(32056), string(32057), fields, check, typed, optional=False)
    if event != "taken":
        return None
    if "address" in found:
        return found["address"]
    result = check_address(values.get("address"))
    return result[0] if result else None


def quick_connect(ui, address, device):
    """The code until a Jellyfin app approves it (mockup 89): ("ok", answer), ("address", None) to
    type another address, ("back", None), ("quit", None), or ("failed", reason)."""
    api = jellyfin.Client(address, "", "", device, device="Kodi", version=plugin().getAddonInfo("version"), timeout=10)
    cancel = threading.Event()
    host = preferences.host_of(address)

    def show_code(code):
        ui.post(("code", code))

    def wait(seconds):
        cancel.wait(seconds)
        return ui.monitor.abortRequested()

    def work():
        return preferences.sign_in(api, show_code, wait, cancel.is_set, every=QUICK_CONNECT_POLL, give_up=CODE_LIFE)

    while True:
        task = Task(work)
        ui.code_started = None
        ui.screen("code", ui.eyebrow("jellyfin"), string(32050), string(32051), buttons=[("address", string(32055), "edit")],
                  hint=string(32002), waiting=string(32052), note=string(32053),
                  address="JELLYFIN · " + host, code="")
        ui.progress(0)

        def tick():
            if ui.code_started is not None:
                elapsed = time.monotonic() - ui.code_started
                left = max(0, int(CODE_LIFE - elapsed))
                ui.prop("left", string(32054).format(time="{}:{:02d}".format(left // 60, left % 60)))
                ui.progress(elapsed * 100 / CODE_LIFE)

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
                continue  # a new code: the user may be slow
            return "failed", task.error.reason
        if task.error or not task.result:
            return "failed", "unreachable"
        return "ok", task.result


def jellyfin_step(ui):
    settings = plugin()
    address = settings.getSetting("server_url")
    device = settings.getSetting("device_id") or uuid.uuid4().hex
    if not address:
        address = ask_address(ui)
        if not address:
            return "back", ""
    while True:
        outcome, value = quick_connect(ui, address, device)
        if outcome in ("back", "quit"):
            return outcome, ""
        if outcome == "address":
            typed = ask_address(ui, address)
            address = typed or address
            continue
        if outcome == "failed":
            reason = {"off": 32061, "expired": 32062}.get(value, 32063)
            ui.screen("message", ui.eyebrow("jellyfin"), string(32050), "", status=string(reason),
                      buttons=[("retry", string(32010), "retry"), ("address", string(32055), "edit")],
                      hint=string(32003))
            event, choice = ui.wait()
            if event in ("back", "quit"):
                return event, ""
            if choice == "address":
                address = ask_address(ui, address) or address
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
    hello = string(32064).format(name=name)
    # JellyCon, with the same approval
    ui.screen("checklist", ui.eyebrow("jellyfin"), hello, string(32065), working="true", hint=string(32012))
    ui.checks([("kodyfin", "Kodyfin", string(32068), "done"), ("jellycon", "JellyCon", "", "working")])
    api = jellyfin.Client(address, answer.get("AccessToken") or "", user.get("Id") or "", device, device="Kodi",
                          version=plugin().getAddonInfo("version"), timeout=15)
    if not kodi.installed(wizard.JELLYCON):
        ui.prop("body", string(32071))
    task = Task(lambda: jellycon.sign_in(address, api, name, user.get("Id") or "", ui.monitor))
    ui.wait(until=lambda: task.done)
    result = task.result or jellycon.FAILED
    words = {jellycon.KEPT: 32069, jellycon.SIGNED: 32068, jellycon.INSTALLED: 32070, jellycon.FAILED: 32142}
    ui.check("jellycon", "done" if result != jellycon.FAILED else "skipped", string(words[result]))
    ui.prop("working", "")
    if result == jellycon.FAILED:
        ui.prop("body", string(32067))
        ui.screen("checklist", ui.eyebrow("jellyfin"), hello, string(32067), buttons=[("next", string(32009), "next")],
                  hint=string(32003))
        event, _ = ui.wait()
        if event == "quit":
            return "quit", ""
    else:
        ui.pause(1.2)
    return "next", hello


def tmdb_step(ui):
    settings = plugin()
    had = bool(settings.getSetting("tmdb_key").strip())
    kept = {}

    def check(values):
        key = (values.get("key") or "").strip()
        try:
            accepted = tmdb.Client(key, timeout=10).check_key()
        except tmdb.TmdbError as error:
            kodi.log("TMDb: {}".format(error), xbmc.LOGWARNING)
            return False, string(32086)
        if accepted:
            kept["key"] = key
            return True, string(32093)
        return False, string(32094)

    def typed():
        key = keyboard(string(32092))
        return {"key": key} if key else None

    fields = [phoneform.Field("key", string(32092))]
    event, values = typed_entry(ui, "tmdb", string(32090), string(32091), fields, check, typed, optional=True,
                                status=string(32096) if had else "")
    if event != "taken":
        return event, ""
    settings.setSetting("tmdb_key", kept.get("key") or values.get("key", ""))
    return "next", string(32095)


def trakt_step(ui):
    """Trakt (spec: Playback service, Trakt): the plugin's own device login, RunScript(
    plugin.video.kodyfin,trakt), which asks for the Client ID of the user's Trakt app the first
    time and shows the code in our dialog; its result in Window(Home).Property(kodyfin.trakt.login):
    running, then connected, cancelled, noapp or failed:<reason>. Connected, the sync of what is
    watched, both ways (the service's trakt_sync, off until the user says yes)."""
    trakt = trakt_module()
    settings = plugin()
    if not settings.getSetting("trakt_client_id").strip():
        # The app's Client ID first, on our screen: 32 or more characters are best pasted from the
        # phone (the plugin's own keyboard would ask otherwise)
        def check(values):
            return bool(values.get("client_id")), string(32083)

        def typed():
            text = keyboard(string(32105))
            return {"client_id": text} if text else None

        fields = [phoneform.Field("client_id", string(32105))]
        event, values = typed_entry(ui, "trakt", string(32103), string(32104), fields, check, typed, optional=True)
        if event != "taken":
            return event, ""
        settings.setSetting("trakt_client_id", values["client_id"].strip())
    status = ""
    account = trakt.read_account(kodi.path(trakt.FOLDER))
    if account and not account.get("lost"):
        status = string(32106).format(name=trakt.name_of(account))
    while True:
        ui.screen("message", ui.eyebrow("trakt", True), string(32100), string(32191), status=status,
                  buttons=[("connect", string(32190), "phone"), ("skip", string(32008), "next")], hint=string(32003))
        event, choice = ui.wait()
        if event in ("back", "quit"):
            return event, ""
        if choice == "skip":
            return "skip", ""
        HOME.setProperty(TRAKT_RESULT, "running")
        xbmc.executebuiltin("RunScript({},trakt)".format(PLUGIN))
        # The plugin's dialogs (its keyboard, its code) come over the window; its result once it
        # leaves "running". No dialog for a while and still running: it did not start.
        seen = {"dialog": time.monotonic()}

        def ended():
            if xbmc.getCondVisibility("System.HasActiveModalDialog"):
                seen["dialog"] = time.monotonic()
            return (HOME.getProperty(TRAKT_RESULT) not in ("running", "")
                    or time.monotonic() - seen["dialog"] > 15)

        event, _ = ui.wait(until=ended, timeout=900)
        if event == "quit":
            return event, ""
        result = HOME.getProperty(TRAKT_RESULT) or "failed"
        HOME.clearProperty(TRAKT_RESULT)
        if result == "connected":
            break
        if result == "noapp":
            status = string(32196)
        elif result.startswith("failed") or result == "running":
            status = string(32197)
    account = trakt.read_account(kodi.path(trakt.FOLDER)) or {}
    note = string(32106).format(name=trakt.name_of(account)) if trakt.name_of(account) else string(32068)
    # Syncing what is watched, both ways, is the user's choice, asked once here (Ajustes' switch
    # changes it later): the first sync moves both histories
    ui.screen("message", ui.eyebrow("trakt", True), string(32192), string(32193), status=note,
              buttons=[("history", string(32194), "next"), ("nohistory", string(32195), "next")], hint=string(32003))
    event, choice = ui.wait()
    if event == "quit":
        return event, note
    service = kodi.addon(SERVICE)
    if service is not None and event == "button":
        service.setSettingBool("trakt_sync", choice == "history")
    return "next", note


def opensubtitles_step(ui):
    addon = kodi.addon(kodisettings.OPENSUBTITLES)
    if addon is None:
        return "skip", ""

    def check(values):
        return bool(values.get("user") and values.get("password")), string(32083)

    def typed():
        user = keyboard(string(32112), addon.getSetting(kodisettings.OPENSUBTITLES_USER))
        if not user:
            return None
        password = keyboard(string(32113), hidden=True)
        return {"user": user, "password": password} if password else None

    fields = [phoneform.Field("user", string(32112)), phoneform.Field("password", string(32113), secret=True)]
    status = ""
    while True:
        event, values = typed_entry(ui, "opensubtitles", string(32110), string(32111), fields, check, typed,
                                    optional=True, status=status)
        if event != "taken":
            return event, ""
        # Only OpenSubtitles' own settings keep the account
        addon.setSetting(kodisettings.OPENSUBTITLES_USER, values["user"])
        addon.setSetting(kodisettings.OPENSUBTITLES_PASSWORD, values["password"])
        values.clear()

        def verdict():
            """Its account's state as its own test leaves it: the status and when it was checked."""
            fresh = kodi.addon(kodisettings.OPENSUBTITLES)
            return tuple(fresh.getSetting(key) for key in (kodisettings.OPENSUBTITLES_STATUS, "account_checked_at",
                                                           "account_verified_at", "account_details"))

        before = verdict()
        ui.screen("message", ui.eyebrow("opensubtitles", True), string(32110), "", status=string(32116),
                  hint=string(32012))
        # Its own test of the account, which says how it went in its dialog and its settings
        xbmc.executebuiltin("RunScript({})".format(kodisettings.OPENSUBTITLES_TEST))
        changed = wait_until(lambda: verdict() != before, 30, ui.monitor)
        if not changed:
            return "next", string(32117)
        if verdict()[0].startswith("OK"):
            wait_until(lambda: not xbmc.getCondVisibility("System.HasActiveModalDialog"), 60, ui.monitor)
            return "next", string(32114)
        wait_until(lambda: not xbmc.getCondVisibility("System.HasActiveModalDialog"), 60, ui.monitor)
        status = string(32115)


def kodi_step(ui):
    groups = [group for group in kodisettings.GROUPS]
    rows = []
    for group in groups:
        name, value = CHECK_TEXTS[group]
        shown = string(value) if value else ""
        if group == "cache":
            shown = string(32131).format(mb=kodisettings.cache_size(kodisetup.memory_mb()))
        if group == "passthrough" and not kodi.is_android():
            shown = string(32136)
        rows.append((group, string(name), shown, "pending"))
    ui.screen("checklist", ui.eyebrow("kodi"), string(32120), string(32121), hint=string(32012), working="true")
    ui.checks(rows)
    total = 0
    for group in groups:
        ui.check(group, "working")
        ui.pause(0.25)  # each line seen ticking off
        try:
            state, count = kodisetup.apply_group(group)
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
    ui.screen("checklist", ui.eyebrow("kodi"), string(32120), string(32121), buttons=[("next", string(32009), "next")],
              hint=string(32003))
    event, _ = ui.wait()
    if event in ("back", "quit"):
        return event, string(32141).format(count=total)
    return "next", string(32141).format(count=total)


def phone_step(ui, last):
    """The phone as a remote: the web server on with a strong password, shown once; one already
    strong is kept (the dev tools read it from their .env). last: the end of the whole setup, as
    mockup 92 draws it."""
    on, strong = kodisetup.web_server()
    password = ""
    note = string(32162)
    if not (on and strong):
        password = kodisettings.new_password()
        ui.screen("message", ui.eyebrow("phone"), string(32150), string(32160), hint=string(32012))
        if not kodisetup.web_on(password):
            ui.screen("message", ui.eyebrow("phone"), string(32150), "", status=string(32159),
                      buttons=[("retry", string(32010), "retry"), ("next", string(32009), "next")], hint=string(32003))
            event, choice = ui.wait()
            if event in ("back", "quit"):
                return event, ""
            return ("again", "") if choice == "retry" else ("skip", "")
        note = string(32161)
    while True:
        details = {"remoteeyebrow": string(32163), "remotetext": string(32152), "addresslabel": string(32153),
                   "userlabel": string(32154), "passwordlabel": string(32155),
                   "ip": kodisetup.remote_address(), "user": kodisettings.WEB_USER, "password": password,
                   "remotenote": string(32156) if password else string(32157)}
        buttons = [("home", string(32173), "home")] if last else [("next", string(32009), "next")]
        if not password:
            buttons.append(("another", string(32158), "retry"))
        if last:
            ui.screen("remote", string(32170), string(32171), string(32172), big=True, buttons=buttons,
                      hint=string(32174), **details)
        else:
            ui.screen("remote", ui.eyebrow("phone"), string(32150), string(32151), buttons=buttons,
                      hint=string(32003), **details)
        event, choice = ui.wait()
        if event in ("back", "quit"):
            return event, note
        if choice == "another":
            password = kodisettings.new_password()
            if not kodisetup.web_on(password):
                password = ""
            else:
                note = string(32161)
            continue
        return ("home" if choice == "home" else "next"), note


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
    ui.screen("message", ui.eyebrow("look"), string(32045), string(32046),
              buttons=[("retry", string(32010), "retry"), ("next", string(32047), "next")], hint=string(32003))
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
    if welcome(ui) != "next":
        ui.close()
        return
    order = [step for step in steps if step != "look"]
    index = 0
    while 0 <= index < len(order):
        step = order[index]
        outcome, note = run_step(ui, step, last=step == order[-1])
        if outcome == "quit":
            ui.close()
            return
        if outcome == "back":
            if index == 0:
                if welcome(ui) != "next":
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
        index += 1
    ui.state = wizard.finish(ui.state)
    save_state(ui.state)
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
        if all(wizard.outcome(ui.state, s) == wizard.DONE or s in wizard.OPTIONAL for s in steps):
            ui.state = wizard.finish(ui.state)
            save_state(ui.state)


# ----- previews: each screen with made-up values, to compare with its mockup ------------------------

def preview(monitor, which):
    steps = wizard.steps_on({"trakt": True, "opensubtitles": True})
    state = {"steps": {}}
    plan = {"welcome": [("look", wizard.DONE, string(32043))],
            "jellyfin": [("look", wizard.DONE, string(32043))],
            "tmdb": [("look", wizard.DONE, string(32043)), ("jellyfin", wizard.DONE, string(32064).format(name="Marta"))],
            "kodi": [("look", wizard.DONE, string(32043)), ("jellyfin", wizard.DONE, string(32064).format(name="Marta")),
                     ("tmdb", wizard.DONE, string(32095)), ("trakt", wizard.SKIPPED, ""),
                     ("opensubtitles", wizard.DONE, string(32114))],
            "done": [("look", wizard.DONE, string(32043)), ("jellyfin", wizard.DONE, string(32064).format(name="Marta")),
                     ("tmdb", wizard.DONE, string(32095)), ("trakt", wizard.SKIPPED, ""),
                     ("opensubtitles", wizard.DONE, string(32114)), ("kodi", wizard.DONE, string(32141).format(count=9)),
                     ("phone", wizard.DONE, string(32161))]}
    for step, outcome, note in plan.get(which, []):
        state = wizard.mark(state, step, outcome, note)
    ui = Ui(monitor, steps, state, "flow")
    ui.open()
    if which == "welcome":
        welcome(ui)
    elif which == "jellyfin":
        ui.show_step("jellyfin")
        ui.screen("code", ui.eyebrow("jellyfin"), string(32050), string(32051), buttons=[("address", string(32055), "edit")],
                  hint=string(32002), waiting=string(32052), note=string(32053), address="JELLYFIN · jellyfin.ejemplo.org",
                  code="482 913", left=string(32054).format(time="7:52"))
        ui.progress(21)
        ui.wait()
    elif which == "tmdb":
        ui.show_step("tmdb")
        modules = qr.matrix("http://192.168.1.50:8095/k7vqm3")
        image = profile_path("qr-preview.png")
        os.makedirs(os.path.dirname(image), exist_ok=True)
        with open(image, "wb") as stored:
            stored.write(qr.png(modules, scale=8))
        ui.screen("entry", ui.eyebrow("tmdb", True), string(32090), string(32091),
                  buttons=[("keyboard", string(32011), "keyboard"), ("skip", string(32008), "next")], hint=string(32003),
                  qr=image, url="192.168.1.50:8095/k7vqm3", phoneeyebrow=string(32080), phonetext=string(32081))
        ui.wait()
    elif which == "kodi":
        ui.show_step("kodi")
        ui.screen("checklist", ui.eyebrow("kodi"), string(32120), string(32121), hint=string(32012), working="true")
        rows, states = [], ["done"] * 5 + ["working", "pending", "pending", "pending"]
        for group, look in zip(kodisettings.GROUPS, states):
            name, value = CHECK_TEXTS[group]
            shown = string(value) if value else ""
            if group == "cache":
                shown = string(32131).format(mb=192)
            rows.append((group, string(name), shown, look))
        ui.checks(rows)
        ui.wait()
    elif which == "done":
        ui.show_step("phone")
        ui.screen("remote", string(32170), string(32171), string(32172), big=True,
                  buttons=[("home", string(32173), "home")], hint=string(32174), remoteeyebrow=string(32163),
                  remotetext=string(32152), addresslabel=string(32153), userlabel=string(32154),
                  passwordlabel=string(32155), ip="192.168.1.50:8080", user="kodi", password="k7vq-m3xd-9ptr-w2hf",
                  remotenote=string(32156))
        ui.wait()
    elif which == "menu":
        ui.mode = "menu"
        ui.prop("mode", "menu")
        ui.show_step(None)
        ui.screen("message", string(32000), string(32180), string(32181), hint=string(32182))
        ui.focus(STEPS)
        ui.wait()
    ui.close()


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
            preview(monitor, parts[1] if len(parts) > 1 else "welcome")
        else:
            first_run(monitor)
    except Exception:
        kodi.log(traceback.format_exc(), xbmc.LOGERROR)
        HOME.clearProperty("kodyfin.setup.window")
