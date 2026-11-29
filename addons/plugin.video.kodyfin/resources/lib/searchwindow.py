"""Buscar (mockup 05): our keyboard, live rows of films, series and people, and the window's end.

The window is an xbmcgui.WindowXML whose XML is the skin's script-kodyfin-search.xml, so our
includes, fonts and colours apply, and Python fills its lists. The top bar's Buscar runs
RunScript(plugin.video.kodyfin,search) (default.py), and run() keeps the window for as long as
it lives: it shows it and then sleeps TICK ms at a time. Kodi hands a window's callbacks (keys,
clicks) to the thread that made it, in those sleeps, and between them run() sends the searches
that are due and shows the rows that came in. Every change to the window happens in that thread.

Why a script and not service.kodyfin, which would open it some 240 ms sooner (measured on the
PC): while Kodi stops a script it blocks its GUI thread, and a window on show can only be closed
by that thread. A service stops when it updates; with Buscar on screen Kodi froze (5 s to
minutes in two tries). A script stops only when Kodi quits.

Not doModal: its close() always makes Kodi go back a window, whichever is on show, so a window
left behind could not be closed safely. Once Home is active (the history then holds Home alone)
run() ends and drops the window, which Kodi deletes without touching what is on screen. A window
still open (under an item page opened from it) is brought back by the top bar instead of a second
one (kodyfin.search.window), and it starts empty as any new one.

What the keys and rows do is kodyfin.search's; this module is the window around it.

Dime qué te apetece (mockups 102 to 104), the AI mode: the sparkle key beside the mic switches it on
and off (and Back on the keyboard off), keeping plain search's query and rows as they were. The keys
then write the request (its own Query, longer), nothing is searched as it is typed, and Preguntar, the
voice keyboard's Hecho or the bridge sends one request to Gemini through resources/lib/askai.py, whose
thread this window polls in tick. The answer is one row of posters with their reasons (850). When plain
search finds nothing for what was typed and the AI is there, one entry asks it the same text (860).

The phone as keyboard: Kore and Yatse send text with JSON-RPC's Input.SendText, which Kodi hands
to its keyboard dialog when one is open and otherwise to the focused control (GUI_MSG_SET_TEXT),
which only an edit control takes. So every key of ours is an edit, made readonly here (OK opens
nothing and sends no click, and reaches onAction); a text from the phone lands in the key with
the focus, whose click (onClick) hands it over: it is the whole query as the phone holds it.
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

from kodyfin import ai, fit, genres, jellyfin, menu, pages, people, present, rows, search, serverindex, tmdb
from resources.lib import askai

PLUGIN = "plugin.video.kodyfin"
XML = "script-kodyfin-search.xml"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
INDEX_PATH = PROFILE + serverindex.FILENAME
PAGES = PROFILE + "pages/"  # the plugin's page cache (router.remember)
TICK = 20  # ms run() sleeps between two looks at the window's keys, searches and place
NEVER_SHOWN = 10  # s: a window Kodi has not shown by then (it refuses one under a modal dialog) goes
QUIET = 15  # s: the voice dialog closes when it heard nothing and no key came for this long

# script-kodyfin-search.xml: the 7x4 keys (kodyfin.search.LETTERS' order) and the keys above them
FIRST_KEY = 4100
KEYS = tuple(range(FIRST_KEY, FIRST_KEY + search.COLUMNS * search.ROWS))
MIC = 401
SPACE, DELETE = (402, 412), (403, 413)
MOVIES, SHOWS, PEOPLE, TOP = 810, 820, 830, 840
# Dime qué te apetece: the sparkle key (with and without the mic), Preguntar, the answer's row, and the
# bridge from a plain search that found nothing
SPARK, ASK, AI_ROW, BRIDGE = (404, 414), 405, 850, 860
TITLE_ROWS = (MOVIES, SHOWS, TOP, AI_ROW)
KEYBOARD = KEYS + (MIC,) + SPACE + DELETE + SPARK + (ASK,)
READONLY = -1  # Kodi's CGUIEditControl::INPUT_TYPE_READONLY, which xbmcgui does not name
BAR_BUSCAR = 9001  # the top bar's Buscar (TopBar in the skin's Includes.xml), the place on show
HOME_ID = 10000
KEYBOARD_DIALOG = 10103  # Kodi's keyboard dialog (DialogKeyboard.xml)
# Home.xml: Inicio from its start, the focus on its first row. Back on the top bar goes there.
INICIO_FROM_START = "5091"

# Kodi's action ids
SELECT, MOUSE_CLICK, PREVIOUS_MENU, NAV_BACK, CONTEXT_MENU, SHOW_INFO = 7, 100, 10, 92, 117, 11

# The plugin's strings: present.Texts for the cards, kodyfin.people.Texts for the roles
CARD_TEXT_IDS = {"movie": 30001, "show": 30002, "next_up": 30003, "season_episode": 30004, "episode_ref": 30005,
                 "episode_title": 30006, "minutes": 30007, "hours_minutes": 30008, "remaining": 30009,
                 "decimal": 30010}
PEOPLE_TEXT_IDS = {"actress": 30080, "actor": 30081, "performer": 30082, "director_female": 30083,
                   "director_male": 30084, "directing": 30085, "writing": 30086, "production": 30087,
                   "creator": 30088, "sound": 30089, "camera": 30090, "editing": 30091}
# The count line, and what an empty search says
COUNT_TEXT_IDS = {"movies_count": 30061, "one_movie": 30062, "shows_count": 30063, "one_show": 30064,
                  "people_count": 30150, "one_person": 30151}
NO_RESULTS = 30152
# The AI mode's texts: why there is no answer, the row's title, the count line, the bridge
AI_NONE, AI_QUOTA, AI_KEY, AI_FAILED, AI_TITLE, AI_COUNT, AI_ONE, AI_BRIDGE, AI_REGION = range(30578, 30587)
AI_REASON = ("inter-regular", 19, 240, 2)  # a reason under a poster (AiIncludes.xml)
AI_BRIDGE_FROM = 3  # characters typed before a search that finds nothing offers the AI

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


class Request(search.Query):
    """The AI mode's request: typed as the query is, and longer (kodyfin.ai.REQUEST_LIMIT)."""

    def add(self, characters):
        if not characters or len(self.text) + len(characters) > ai.REQUEST_LIMIT:
            return False
        self.text += characters
        return True

    def replace(self, text):
        text = " ".join((text or "").split())[:ai.REQUEST_LIMIT].rstrip()
        changed = text != self.text
        self.text = text
        self.digits = False
        return changed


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
        self.fresh = True  # onInit starts empty: the first time, and when the top bar brings it back
        self.opened = self.created = time.monotonic()
        self.listening = False  # the keyboard dialog is open for the mic
        self.heard = None  # what it handed over, for tick to search
        # Dime qué te apetece: on or off, its request, the work outside the window, the question
        # awaiting its answer (its generation), and the texts
        self.ai = False
        self.request = Request()
        self.asker = askai.Asker(finder.api, finder.hidden)
        self.asked = None
        self.ai_texts = {}

    # ----- Kodi's callbacks -----------------------------------------------------------------

    def onInit(self):
        self.window_id = xbmcgui.getCurrentWindowId()
        self.readonly()
        HOME.setProperty("kodyfin.search.window", str(self.window_id))
        if HOME.getProperty("kodyfin.search.again"):  # brought back by the top bar: empty again
            HOME.clearProperty("kodyfin.search.again")
            self.fresh = True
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
        elif action_id in (SELECT, MOUSE_CLICK) and focus in KEYBOARD:
            # A readonly edit sends no click of its own: OK on a key arrives here
            if focus in KEYS:
                self.key(focus - FIRST_KEY)
            elif focus in SPACE:
                self.typed(self.field().space())
            elif focus in DELETE:
                self.typed(self.field().delete())
            elif focus == MIC:
                self.listen()
            elif focus in SPARK:
                self.leave_ai() if self.ai else self.enter_ai()
            elif focus == ASK:
                self.ask()
        elif action_id in (CONTEXT_MENU, SHOW_INFO):  # a long press of OK; Info from a phone remote
            if focus in TITLE_ROWS:
                xbmc.executebuiltin("RunPlugin(plugin://{}/?action=menu)".format(PLUGIN))
            elif action_id == CONTEXT_MENU and focus in KEYBOARD and xbmc.getCondVisibility("System.Platform.Android"):
                self.listen()

    def onFocus(self, control_id):
        """The key the keyboard left, which the rows' Left and the top bar's Down go back to (the
        skin's kodyfin.search.key): Kodi runs no <onfocus> of an edit control."""
        if control_id in KEYBOARD and control_id != ASK:  # Up from Preguntar goes back to the key it came from
            self.set("key", str(control_id))

    def onClick(self, control_id):
        if control_id in KEYBOARD:  # only a text from the phone makes a key click
            self.phone(control_id)
        elif control_id in TITLE_ROWS:
            self.open_title(control_id)
        elif control_id == PEOPLE:
            self.open_person()
        elif control_id == BRIDGE:
            self.bridge()

    # ----- the keyboard -----------------------------------------------------------------------

    def readonly(self):
        """Every key a readonly edit: OK on it opens none of Kodi's keyboards and sends no click,
        and a text from the phone still lands in it (Kodi's GUI_MSG_SET_TEXT ignores the type)."""
        for control_id in KEYBOARD:
            try:
                self.getControl(control_id).setType(READONLY, "")
            except (RuntimeError, TypeError):  # a key of the other platform's row is still there, hidden
                pass

    def phone(self, control_id):
        """A text from the phone landed in the key with the focus: the whole query as the phone
        holds it (Kore sends it once, Yatse as it is typed). The key is emptied for the next one."""
        try:
            control = self.getControl(control_id)
            text = control.getText()
            control.setText("")
        except (RuntimeError, TypeError):
            return
        if self.ai:  # it fills the request; Preguntar sends it
            if self.request.replace(text):
                self.show_request()
            log("text from a phone for the AI: {} characters".format(len(self.request.text)))
            return
        if self.query.replace(text):
            self.set("query", search.shown(self.query.text))
            self.set("digits", "")
            term = self.query.term()
            self.pacer.typed(term, time.monotonic())
            if not term:
                self.suggest()
            log("text from a phone: {} characters".format(len(self.query.text)))

    def last_key(self):
        """The key the keyboard left (the skin's kodyfin.search.key), else "a"."""
        stored = self.getProperty("kodyfin.search.key")
        return int(stored) if stored.isdigit() and int(stored) in KEYBOARD else FIRST_KEY

    def field(self):
        """What the keys write: the AI's request in its mode, else the query."""
        return self.request if self.ai else self.query

    def key(self, position):
        field = self.field()
        was_digits = field.digits
        changed = field.press(position)
        if field.digits != was_digits:
            self.set("digits", "true" if field.digits else "")
        self.typed(changed)

    def typed(self, changed):
        if not changed:
            return
        if self.ai:  # nothing is asked as it is typed
            self.show_request()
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
        threading.Thread(target=self._voice, args=(self.field().text,), name="kodyfin-voice").start()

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
        if heard is not None and self.ai:  # the request, asked at once (the voice keyboard's Hecho)
            self.request.replace(heard)
            self.show_request()
            self.ask()
        elif heard is not None:  # the voice dialog's text, or what was typed there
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
        if self.asked is not None:
            answer = self.asker.answer()
            if answer:
                self.show_answer(*answer)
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
        self.set("bridge", "")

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
                if len(run.search.term) >= AI_BRIDGE_FROM and askai.available():
                    # An em and an en space leave the sparkle its room in the pill (the skin draws it there)
                    self.set("bridge", "\u2003\u2002" + self.ai_text(AI_BRIDGE).format(text=run.search.term))
            self.set("busy", "")
            log("search: {} films, {} series, {} people in {:.0f} ms".format(
                movies, shows, found, (time.monotonic() - self.sent_at) * 1000))
            self.keep_focus()

    def keep_focus(self):
        """A row that lost its titles cannot keep the focus: the keyboard takes it."""
        focus = self.focus()
        if focus in (MOVIES, SHOWS, PEOPLE, TOP, AI_ROW) and not self.getControl(focus).size():
            self.setFocusId(self.last_key())
        elif focus == BRIDGE and not self.getProperty("kodyfin.search.bridge"):
            self.setFocusId(self.last_key())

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
        """Empty, as Buscar opens from the top bar: the keyboard on "a", this week's Top 10."""
        self.query.clear()
        self.pacer.reset()
        self.run = None
        self.leave_ai(quietly=True)
        self.request.clear()
        for key in ("query", "count", "busy", "none", "digits", "barfrom", "key", "column", "bridge"):
            self.set(key, "")
        for list_id in (MOVIES, SHOWS, PEOPLE):
            self.fill(list_id, [])
        self.suggest()
        self.setFocusId(FIRST_KEY)

    def suggest(self):
        """Nothing typed: the results go and this week's Top 10 shows, with no request (what
        Inicio's Top 10 row last listed, kept by the plugin)."""
        self.run = None
        for key in ("count", "busy", "none", "bridge"):
            self.set(key, "")
        for list_id in (MOVIES, SHOWS, PEOPLE):
            self.fill(list_id, [])
        cached = read_json(PAGES + "top10.json") or {}
        badged = set(cached.get("4k") or ())
        self.fill(TOP, [self.poster(item, item.get("Id") in badged) for item in cached.get("items") or []])
        self.keep_focus()

    def poster(self, item, is4k, reason=None):
        card = present.card(item, self.texts, self.image_url)
        entry = xbmcgui.ListItem(card.title, offscreen=True)
        if card.art.get("poster"):
            entry.setArt({"poster": card.art["poster"]})
        entry.setProperties({
            "id": card.item_id, "kind": card.kind, "tone": card.tone,
            "postertitle": "true" if card.poster_title else "",
            "is4k": "true" if card.is4k or is4k else "",
            # A white check on the poster (PosterBody's WatchedMark); a series once all is watched
            "watched": "true" if card.watched else "",
            # The item menu opens on this without the server (menu.describe)
            "menu": menu.describe(item, self.texts),
        })
        if reason is not None:  # the AI's row: Gemini's reason, else the title's kind and genres
            reason = reason or self.texts.separator.join(
                part for part in [card.chip] + genres.distinct(item.get("Genres"), 2) if part)
            entry.setProperty("reason", fit.clamp(reason, *AI_REASON)[0])
        return entry

    # ----- Dime qué te apetece --------------------------------------------------------------

    def ai_text(self, string_id):
        if string_id not in self.ai_texts:
            self.ai_texts[string_id] = xbmcaddon.Addon(PLUGIN).getLocalizedString(string_id)
        return self.ai_texts[string_id]

    def enter_ai(self, text=None):
        """The AI mode on: the keys write the request (text: one to start with), the right side says
        what the mode does, and the pool is built meanwhile. Plain search's rows stay as they are,
        faded out."""
        available = askai.available()
        self.ai = True
        if text is not None:
            self.request.replace(text)
        self.set("ai", "true")
        self.set("aiok", "true" if available else "")
        self.set("digits", "true" if self.request.digits else "")
        self.show_request()
        self.clear_answer()
        self.set("aiintro", "true")
        if available:
            self.asker.prepare()

    def leave_ai(self, quietly=False):
        """Back to plain search as it was: its query, its rows, its page of keys."""
        if not self.ai and quietly:
            return
        self.ai = False
        self.asked = None
        for key in ("ai", "aiintro", "request"):
            self.set(key, "")
        self.clear_answer()
        self.set("digits", "true" if self.query.digits else "")
        if not quietly and self.focus() in (ASK, AI_ROW):
            self.setFocusId(self.last_key())

    def clear_answer(self):
        for key in ("aititle", "aicount", "ainone", "aibusy"):
            self.set(key, "")
        self.fill(AI_ROW, [])

    def show_request(self):
        self.set("request", ai.request_shown(self.request.text) if self.request.text else "")

    def bridge(self):
        """Pregúntale a la IA (mockup 104): the AI mode with what plain search found nothing for, asked."""
        text = self.query.term()
        if not text:
            return
        self.enter_ai(text)
        self.setFocusId(ASK)
        self.ask()

    def ask(self):
        """Preguntar: one request for what the request says, the posters meanwhile placeholders."""
        available = askai.available()
        text = self.request.term()
        if not available or not text:
            if not available:
                self.set("aiok", "")
                self.set("aiintro", "true")
            return
        key, model = available
        self.clear_answer()
        self.set("aiintro", "")
        self.set("aititle", self.ai_text(AI_TITLE).format(request=text))
        self.set("aibusy", "true")
        self.asked = self.asker.ask(text, key, model)

    def show_answer(self, generation, state, items, reasons):
        if generation != self.asked:
            return
        self.asked = None
        self.set("aibusy", "")
        if state == askai.FOUND:
            self.fill(AI_ROW, [self.poster(item, False, reasons.get(item.get("Id"), "")) for item in items])
            self.set("aicount", self.ai_text(AI_ONE) if len(items) == 1 else
                     self.ai_text(AI_COUNT).format(count=len(items)))
            if self.focus() == ASK:  # the answer takes the focus, as mockup 103 shows
                self.setFocusId(AI_ROW)
            return
        message = {askai.NONE: AI_NONE, ai.QUOTA: AI_QUOTA, ai.KEY: AI_KEY, ai.REGION: AI_REGION}.get(state, AI_FAILED)
        self.set("ainone", self.ai_text(message))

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
        keyboard to the top bar on Buscar (Down there comes back to the same key, the skin's 9900
        reading kodyfin.search.barfrom), and the bar to Inicio from its start, closing Buscar: its
        one way out by Back."""
        if focus in (MOVIES, SHOWS, PEOPLE, TOP, AI_ROW):
            self.getControl(focus).selectItem(0)
            self.setFocusId(self.last_key())
        elif focus == BRIDGE:
            self.setFocusId(self.last_key())
        elif focus in KEYBOARD and self.ai:
            self.leave_ai()
        elif focus in KEYBOARD:
            self.set("barfrom", str(focus))
            self.setFocusId(BAR_BUSCAR)
        else:
            HOME.setProperty("kodyfin.homefocus", INICIO_FROM_START)
            xbmc.executebuiltin("ActivateWindow(home)")


def client(addon):
    """A Jellyfin client with the plugin's login (as router.client builds it), or None."""
    settings = {key: addon.getSetting(key) for key in ("server_url", "token", "user_id", "device_id")}
    if not (settings["server_url"] and settings["token"] and settings["user_id"]):
        return None
    return jellyfin.Client(settings["server_url"], settings["token"], settings["user_id"],
                           settings["device_id"] or "kodyfin", device="Kodi", version=addon.getAddonInfo("version"))


def still_open():
    """The id of a Buscar window still open (under a page opened from it), or None."""
    window_id = HOME.getProperty("kodyfin.search.window")
    if not window_id.isdigit():
        return None
    try:
        xbmcgui.Window(int(window_id))  # raises when Kodi has no window of that id
    except Exception:  # Kodi's "Window id does not exist"
        HOME.clearProperty("kodyfin.search.window")  # left by a script that ended abruptly
        return None
    return int(window_id)


def run():
    """Buscar from the top bar: the window still open comes back empty, else a new one opens and
    lives here until Home is active."""
    started = time.monotonic()
    existing = still_open()
    if existing:
        HOME.setProperty("kodyfin.search.again", "true")  # its onInit starts it empty
        xbmc.executebuiltin("ActivateWindow({})".format(existing))
        return
    addon = xbmcaddon.Addon(PLUGIN)
    api = client(addon)
    if api is None:
        log("no server login yet", xbmc.LOGWARNING)
        return
    finder = Finder(api, addon.getSetting("tmdb_key").strip())
    window = None
    try:
        window = SearchWindow(XML, addon.getAddonInfo("path"), "default", "1080i")
        window.start(finder, localised(present.Texts(), CARD_TEXT_IDS, addon),
                     localised(people.Texts(), PEOPLE_TEXT_IDS, addon),
                     localised(search.Texts(), COUNT_TEXT_IDS, addon),
                     addon.getLocalizedString(NO_RESULTS) or "No results for “{term}”")
        window.opened = started
        window.show()
        monitor = xbmc.Monitor()
        while not monitor.abortRequested():
            xbmc.sleep(TICK)  # the window's callbacks run in here
            if not window.tick():
                break
    except Exception:
        log(traceback.format_exc(), xbmc.LOGERROR)
    finally:
        finder.close()
        del window  # Kodi deletes a window that is not on show without touching the screen
        HOME.clearProperty("kodyfin.search.window")
        HOME.clearProperty("kodyfin.search.again")
        log("closed")
