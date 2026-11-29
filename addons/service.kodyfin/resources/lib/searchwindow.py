"""Buscar (mockup 05): our keyboard, live rows of films, series and people, and the window's end.

The window is an xbmcgui.WindowXML whose XML is the skin's script-kodyfin-search.xml, so our
includes, fonts and colours apply, and Python fills its lists. The rail's Buscar sends
NotifyAll(service.kodyfin,search); this service, always running, opens the window in a thread of
its own (Session), so no Python starts on the TV. The thread shows the window and then sleeps
TICK ms at a time: Kodi hands a window's callbacks (keys, clicks) to the thread that made it,
in those sleeps, and between them the thread sends the searches that are due and shows the rows
that came in. Every change to the window happens in that thread.

Not doModal: its close() always makes Kodi go back a window, whichever is on show, so a window
left behind could not be closed safely. Once Home is active (the history then holds Home alone)
the thread stops and drops the window, which Kodi deletes without touching what is on screen.
The rail's Buscar brings back a window still open (under an item page opened from it) instead
of making a second one, and it starts empty as any new one.

What the keys and rows do is kodyfin.search's; this module is the window around it.
"""

import json
import sqlite3
import threading
import time
import traceback
import urllib.parse

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import menu, pages, people, present, rows, search, serverindex, tmdb

PLUGIN = "plugin.video.kodyfin"
XML = "script-kodyfin-search.xml"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
INDEX_PATH = PROFILE + serverindex.FILENAME
PAGES = PROFILE + "pages/"  # the plugin's page cache (router.remember)
TICK = 20  # ms the window's thread sleeps between two looks at its keys, searches and place
NEVER_SHOWN = 10  # s: a window Kodi has not shown by then (it refuses one under a modal dialog) goes
QUIET = 15  # s: the voice dialog closes when it heard nothing and no key came for this long

# script-kodyfin-search.xml
KEYS, MIC = 400, 401
SPACE, DELETE = (402, 412), (403, 413)
MOVIES, SHOWS, PEOPLE, TOP = 810, 820, 830, 840
TITLE_ROWS = (MOVIES, SHOWS, TOP)
KEYBOARD = (KEYS, MIC) + SPACE + DELETE
RAIL_BUSCAR = 9001
HOME_ID = 10000
KEYBOARD_DIALOG = 10103  # Kodi's keyboard dialog (DialogKeyboard.xml)
# Home.xml: Inicio from its start, the focus on its first row. Back on the rail goes there.
INICIO_FROM_START = "5091"

# Kodi's action ids
SELECT, MOUSE_CLICK, PREVIOUS_MENU, NAV_BACK, CONTEXT_MENU = 7, 100, 10, 92, 117

# The plugin's strings: present.Texts for the cards, kodyfin.people.Texts for the roles
CARD_TEXT_IDS = {"movie": 30001, "show": 30002, "next_up": 30003, "season_episode": 30004, "episode_ref": 30005,
                 "episode_title": 30006, "minutes": 30007, "hours_minutes": 30008, "remaining": 30009,
                 "decimal": 30010}
PEOPLE_TEXT_IDS = {"actress": 30080, "actor": 30081, "performer": 30082, "director_female": 30083,
                   "director_male": 30084, "directing": 30085, "writing": 30086, "production": 30087,
                   "creator": 30088, "sound": 30089, "camera": 30090, "editing": 30091}
# The count line: the plugin's words for films and series, the service's for people
COUNT_TEXT_IDS = {"movies_count": 30061, "one_movie": 30062, "shows_count": 30063, "one_show": 30064}
SERVICE_TEXT_IDS = {"people_count": 32140, "one_person": 32141}
NO_RESULTS = 32142

HOME = xbmcgui.Window(HOME_ID)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-search: " + message, level)


def localised(texts, ids, addon):
    for name, string_id in ids.items():
        value = addon.getLocalizedString(string_id)
        if value:
            setattr(texts, name, value)
    return texts


def read_json(path):
    try:
        with open(xbmcvfs.translatePath(path), encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


def unique():
    """A new value each time, for paths that must look new to Kodi's ActivateWindow(..., return)."""
    return str(int(time.time() * 1000))


def confirm_heard(initial):
    """While the keyboard dialog is in voice mode, confirm it as soon as its text changes: Kodi
    writes what Android heard into the text and leaves the dialog open. Usar el teclado ends
    the voice mode, and then the user confirms. Heard nothing and no key for QUIET seconds: the
    dialog closes, as the remote's Back only deletes characters there (Kodi's keymap)."""
    monitor = xbmc.Monitor()
    active = "Window.IsActive({})".format(KEYBOARD_DIALOG)
    for _ in range(40):
        if xbmc.getCondVisibility(active) or monitor.waitForAbort(0.05):
            break
    while xbmc.getCondVisibility(active) and HOME.getProperty("kodyfin.keyboard.voice"):
        text = xbmc.getInfoLabel("Control.GetLabel(312).index(1)")
        if text.strip() and text != initial:
            xbmc.executebuiltin("SendClick({},300)".format(KEYBOARD_DIALOG))  # Hecho
            return
        if xbmc.getCondVisibility("System.IdleTime({})".format(QUIET)):
            xbmc.executebuiltin("SendClick({},301)".format(KEYBOARD_DIALOG))  # Cancelar
            return
        if monitor.waitForAbort(0.1):
            return


class Finder(object):
    """The searches' work, done in the threads of a run. It holds no reference to the window,
    so a search still under way when the window goes does not keep it."""

    def __init__(self, api, tmdb_key):
        self.api = api
        self.clients = search.Pool(lambda: tmdb.Client(tmdb_key)) if tmdb_key else None
        self._hidden = None
        self._lock = threading.Lock()

    def tasks(self, term):
        """The rows of a search: films and series, and people from three letters on."""
        tasks = {"movies": lambda: self.titles(term, "movies"), "shows": lambda: self.titles(term, "shows")}
        if self.clients and search.wants_people(term):
            tasks["people"] = lambda: search.find_people(self.clients, self.api, term)
        return tasks

    def hidden(self):
        """The libraries kodyfin never shows: from the plugin's copy of the user's libraries."""
        with self._lock:
            if self._hidden is None:
                self._hidden = rows.hidden_ids(read_json(PAGES + "views.json") or self.api.views())
            return self._hidden

    def titles(self, term, kind):
        """A title row. The server index takes a connection per thread."""
        hidden = self.hidden()
        index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH), self.api)
        try:
            return search.find_titles(self.api, term, kind, index, hidden)
        except sqlite3.Error as error:  # a broken index must not leave the row empty
            log("server index: {}".format(error), xbmc.LOGWARNING)
            return search.find_titles(self.api, term, kind)
        finally:
            if index:
                index.close()

    def close(self):
        if self.clients:
            self.clients.close()


class SearchWindow(xbmcgui.WindowXML):
    """The window; Session gives it what it needs (start) and calls tick between callbacks."""

    def start(self, finder, texts, people_texts, count_texts, no_results):
        self.finder = finder
        self.image_url = finder.api.image_url
        self.texts = texts
        self.people_texts = people_texts
        self.count_texts = count_texts
        self.no_results = no_results
        self.query = search.Query()
        self.pacer = search.Pacer()
        self.run = None
        self.got = {}
        self.sent_at = 0.0
        self.window_id = None
        self.seen = False  # the window has been on show: from then on Home ends it
        self.fresh = True  # onInit starts empty: the first time, and when the rail brings it back
        self.opened = self.created = time.monotonic()
        self.listening = False  # the keyboard dialog is open for the mic
        self.heard = None  # what it handed over, for tick to search

    # ----- Kodi's callbacks -----------------------------------------------------------------

    def onInit(self):
        self.window_id = xbmcgui.getCurrentWindowId()
        HOME.setProperty("kodyfin.search.window", str(self.window_id))
        if self.fresh:
            first = self.opened is not None
            self.fresh = False
            self.reset()
            if first:
                log("open in {:.0f} ms".format((time.monotonic() - self.opened) * 1000))
                self.opened = None
        # Otherwise Back from a page: Kodi has put the focus and the rows back where they were

    def focus(self):
        """The control with the focus, or 0 when none has it (Kodi raises then)."""
        try:
            return self.getFocusId()
        except RuntimeError:
            return 0

    def onAction(self, action):
        action_id = action.getId()
        focus = self.focus()
        if action_id in (PREVIOUS_MENU, NAV_BACK):
            self.back(focus)
        elif action_id in (SELECT, MOUSE_CLICK) and focus == KEYS:
            # The keys are static items: Kodi sends no click to the window for them, and Python's
            # getSelectedPosition() knows only the items Python added (-1 here)
            self.key(int(xbmc.getInfoLabel("Container({}).CurrentItem".format(KEYS)) or 0) - 1)
        elif action_id == CONTEXT_MENU:  # a long press of OK
            if focus in TITLE_ROWS:
                xbmc.executebuiltin("RunPlugin(plugin://{}/?action=menu)".format(PLUGIN))
            elif focus in KEYBOARD and xbmc.getCondVisibility("System.Platform.Android"):
                self.listen()

    def onClick(self, control_id):
        if control_id in SPACE:
            self.typed(self.query.space())
        elif control_id in DELETE:
            self.typed(self.query.delete())
        elif control_id == MIC:
            self.listen()
        elif control_id in TITLE_ROWS:
            self.open_title(control_id)
        elif control_id == PEOPLE:
            self.open_person()

    # ----- the keyboard -----------------------------------------------------------------------

    def key(self, position):
        was_digits = self.query.digits
        changed = self.query.press(position)
        if self.query.digits != was_digits:
            self.set("digits", "true" if self.query.digits else "")
        self.typed(changed)

    def typed(self, changed):
        if not changed:
            return
        self.set("query", search.shown(self.query.text))
        term = self.query.term()
        self.pacer.typed(term, time.monotonic())
        if not term:
            self.suggest()

    def listen(self):
        """The mic (and a long press of OK on the keys): Kodi's keyboard dialog in our voice mode,
        the only way Kodi offers to Android's speech to text. What it hears is searched at once."""
        if self.listening:
            return
        self.listening = True
        HOME.setProperty("kodyfin.keyboard.voice", "true")
        threading.Thread(target=self._voice, args=(self.query.text,), name="kodyfin-voice").start()

    def _voice(self, text):
        """In a thread: the dialog is modal and the window's thread must go on."""
        try:
            keyboard = xbmc.Keyboard(text, xbmc.getInfoLabel("$LOCALIZE[31001]"))
            threading.Thread(target=confirm_heard, args=(text,), name="kodyfin-heard").start()
            keyboard.doModal()
            if keyboard.isConfirmed():
                self.heard = keyboard.getText()
        except Exception:
            log(traceback.format_exc(), xbmc.LOGERROR)
        finally:
            HOME.clearProperty("kodyfin.keyboard.voice")
            self.listening = False

    # ----- searches -------------------------------------------------------------------------

    def tick(self):
        """Between callbacks: send the search that is due, show the rows that came in.
        False once the window should go: Home is active after it has been on show."""
        heard, self.heard = self.heard, None
        if heard is not None:  # the voice dialog's text, or what was typed there
            if self.query.replace(heard):
                self.set("query", search.shown(self.query.text))
                self.set("digits", "")
            self.pacer.typed(self.query.term(), time.monotonic(), at_once=True)
            if not self.query.term():
                self.suggest()
        due = self.pacer.due(time.monotonic())
        if due:
            self.send(due)
        if self.run is not None:
            self.collect()
        current = xbmcgui.getCurrentWindowId()
        if current == self.window_id:
            self.seen = True
            return True
        if not self.seen:
            return time.monotonic() - self.created < NEVER_SHOWN
        return current != HOME_ID

    def send(self, sent):
        self.run = search.Run(sent, self.finder.tasks(sent.term))
        self.got = {}
        self.sent_at = time.monotonic()
        self.set("busy", "true")
        self.set("none", "")

    def collect(self):
        run = self.run
        if not self.pacer.current(run.search.generation):
            self.run = None  # its answers come in for nobody
            return
        for name, (value, error) in run.ready().items():
            if error is not None:
                log("{}: {}".format(name, error), xbmc.LOGWARNING)
            self.got[name] = value or []
            log("{} in {:.0f} ms".format(name, (time.monotonic() - self.sent_at) * 1000), xbmc.LOGDEBUG)
        if "movies" in self.got and "shows" in self.got and not self.got.get("_titles"):
            self.got["_titles"] = True
            self.fill(TOP, [])
            self.fill(MOVIES, [self.poster(item, flag) for item, flag in self.got["movies"]])
            self.fill(SHOWS, [self.poster(item, flag) for item, flag in self.got["shows"]])
            if "people" not in run.waiting() and "people" not in self.got:
                self.fill(PEOPLE, [])  # this search has no people: under three letters
            self.keep_focus()
        if "people" in self.got and not self.got.get("_people"):
            self.got["_people"] = True
            self.fill(PEOPLE, [self.person(found) for found in self.got["people"]])
        if run.done():
            self.run = None
            movies, shows, found = (len(self.got.get(name) or ()) for name in ("movies", "shows", "people"))
            self.set("count", search.count_line(min(movies, search.LIMIT), min(shows, search.LIMIT), found,
                                                self.count_texts))
            if not (movies or shows or found):
                self.set("none", self.no_results.format(term=run.search.term))
            self.set("busy", "")
            log("search: {} films, {} series, {} people in {:.0f} ms".format(
                movies, shows, found, (time.monotonic() - self.sent_at) * 1000))
            self.keep_focus()

    def keep_focus(self):
        """A row that lost its titles cannot keep the focus: the keyboard takes it."""
        focus = self.focus()
        if focus in (MOVIES, SHOWS, PEOPLE, TOP) and not self.getControl(focus).size():
            self.setFocusId(KEYS)

    # ----- what the window shows ------------------------------------------------------------

    def set(self, key, value):
        if value:
            self.setProperty("kodyfin.search." + key, value)
        else:
            self.clearProperty("kodyfin.search." + key)

    def fill(self, list_id, items):
        control = self.getControl(list_id)
        control.reset()
        if items:
            control.addItems(items)

    def reset(self):
        """Empty, as Buscar opens from the rail: the keyboard on "a", this week's Top 10."""
        self.query.clear()
        self.pacer.reset()
        self.run = None
        for key in ("query", "count", "busy", "none", "digits"):
            self.set(key, "")
        for list_id in (MOVIES, SHOWS, PEOPLE):
            self.fill(list_id, [])
        self.suggest()
        self.setFocusId(KEYS)
        self.getControl(KEYS).selectItem(0)

    def suggest(self):
        """Nothing typed: the results go and this week's Top 10 shows, with no request (what
        Inicio's Top 10 row last listed, kept by the plugin)."""
        self.run = None
        for key in ("count", "busy", "none"):
            self.set(key, "")
        for list_id in (MOVIES, SHOWS, PEOPLE):
            self.fill(list_id, [])
        cached = read_json(PAGES + "top10.json") or {}
        badged = set(cached.get("4k") or ())
        self.fill(TOP, [self.poster(item, item.get("Id") in badged) for item in cached.get("items") or []])
        self.keep_focus()

    def poster(self, item, is4k):
        card = present.card(item, self.texts, self.image_url)
        entry = xbmcgui.ListItem(card.title, offscreen=True)
        if card.art.get("poster"):
            entry.setArt({"poster": card.art["poster"]})
        entry.setProperties({
            "id": card.item_id, "kind": card.kind, "tone": card.tone,
            "postertitle": "true" if card.poster_title else "",
            "is4k": "true" if card.is4k or is4k else "",
            # A white check on the poster (the shared layouts draw it); a series once all is watched
            "watched": "true" if (item.get("UserData") or {}).get("Played") else "",
            # The item menu opens on this without the server (menu.describe)
            "menu": menu.describe(item, self.texts),
        })
        return entry

    def person(self, found):
        role = people.role(found.get("department"), found.get("gender"), self.people_texts)
        entry = xbmcgui.ListItem(found["name"], role, offscreen=True)
        photo = search.person_url(found.get("photo"))
        if photo:
            entry.setArt({"thumb": photo, "icon": photo})
        entry.setProperties({"kind": "person", "tmdb": found["id"], "initials": pages.initials(found["name"]),
                             "tone": present.tone({"Id": "person:" + found["id"]})})
        return entry

    # ----- leaving --------------------------------------------------------------------------

    def open_title(self, list_id):
        """A film or series: its page in the video window; Back comes here, to the same title."""
        item = self.getControl(list_id).getSelectedItem()
        if item is None or not item.getProperty("id"):
            return
        address = "plugin://{}/?{}".format(PLUGIN, urllib.parse.urlencode(
            {"page": "item", "id": item.getProperty("id"), "kind": item.getProperty("kind"), "t": unique()}))
        xbmc.executebuiltin("ActivateWindow(Videos,{},return)".format(address))

    def open_person(self):
        item = self.getControl(PEOPLE).getSelectedItem()
        if item is None or not item.getProperty("tmdb"):
            return
        # from: the line above the person's name (mockup 06), here the place it came from
        address = "plugin://{}/?{}".format(PLUGIN, urllib.parse.urlencode(
            {"page": "person", "tmdb": item.getProperty("tmdb"), "name": item.getLabel(),
             "from": xbmc.getInfoLabel("$LOCALIZE[31001]").upper(), "t": unique()}))
        xbmc.executebuiltin("ActivateWindow(Videos,{},return)".format(address))

    def back(self, focus):
        """Back, as on Netflix: a row goes to the keyboard (at its first title again), the
        keyboard to the rail, and the rail to Inicio from its start, closing Buscar."""
        if focus in (MOVIES, SHOWS, PEOPLE, TOP):
            self.getControl(focus).selectItem(0)
            self.setFocusId(KEYS)
        elif focus in KEYBOARD:
            self.setFocusId(RAIL_BUSCAR)
        else:
            HOME.setProperty("kodyfin.railfocus", INICIO_FROM_START)
            xbmc.executebuiltin("ActivateWindow(home)")


def off_screen(window):
    """Before the window goes: deleting a window on show runs its close(), which waits for Kodi's
    GUI thread, and when the service is stopping (an update, Kodi closing) that thread can be
    waiting for this very service: Kodi froze until it killed the script. Home first, then."""
    if not window.window_id or xbmcgui.getCurrentWindowId() != window.window_id:
        return
    xbmc.executebuiltin("ActivateWindow(home)")  # posted: nothing waits for it
    for _ in range(150):
        time.sleep(0.02)  # not xbmc.sleep: no callbacks of the window now
        if xbmcgui.getCurrentWindowId() != window.window_id:
            return
    log("still on show as it goes", xbmc.LOGWARNING)


class Session(object):
    """One Buscar window and the thread that runs it.

    client: makes the jellyfin.Client of the plugin's login (service.plugin_client), or None.
    """

    def __init__(self, client):
        self._client = client
        self._lock = threading.Lock()
        self._again = False  # the rail asked for Buscar while this window is still open
        self._ending = False
        self.started = time.monotonic()
        self.thread = threading.Thread(target=self._run, name="kodyfin-search")
        self.thread.daemon = True
        self.thread.start()

    def bring_back(self):
        """The rail's Buscar while this window is still open: True when it will show again
        (empty), False when the window is closing and a new one is needed."""
        with self._lock:
            if self._ending:
                return False
            self._again = True
            return True

    def _take_again(self):
        with self._lock:
            again, self._again = self._again, False
            return again

    def _end(self):
        """The window goes, unless the rail has just asked for it again."""
        with self._lock:
            if self._again:
                return False
            self._ending = True
            return True

    def _run(self):
        window = finder = None
        try:
            api = self._client()
            if api is None:
                log("no server login yet", xbmc.LOGWARNING)
                return
            plugin, service = xbmcaddon.Addon(PLUGIN), xbmcaddon.Addon()
            finder = Finder(api, plugin.getSetting("tmdb_key").strip())
            window = SearchWindow(XML, service.getAddonInfo("path"), "default", "1080i")
            window.start(finder, localised(present.Texts(), CARD_TEXT_IDS, plugin),
                         localised(people.Texts(), PEOPLE_TEXT_IDS, plugin),
                         localised(localised(search.Texts(), COUNT_TEXT_IDS, plugin), SERVICE_TEXT_IDS, service),
                         service.getLocalizedString(NO_RESULTS) or "No results for “{term}”")
            window.opened = self.started
            window.show()
            monitor = xbmc.Monitor()
            while not monitor.abortRequested():
                xbmc.sleep(TICK)  # the window's callbacks run in here
                if self._take_again():
                    window.fresh = True
                    window.show()
                    continue
                if not window.tick() and self._end():
                    break
        except Exception:  # a bug here must not stop the service
            log(traceback.format_exc(), xbmc.LOGERROR)
        finally:
            with self._lock:
                self._ending = True
            if finder is not None:
                finder.close()
            if window is not None:
                off_screen(window)
            del window  # Kodi deletes a window that is not on show without touching the screen
            HOME.clearProperty("kodyfin.search.window")
            log("closed")

    def alive(self):
        return self.thread.is_alive()
