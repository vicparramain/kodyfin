"""Buscar (mockups 05, 113 and 114): our keyboard, live rows of films, series and people, the AI row,
and the window's end.

The window is an xbmcgui.WindowXML whose XML is the skin's script-kodyfin-search.xml, so our
includes, fonts and colours apply, and Python fills its lists. The rail's Buscar runs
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
still open (under an item page opened from it) is brought back by the rail instead of a second
one (kodyfin.search.window), and it starts empty as any new one.

What the keys and rows do is kodyfin.search's; this module is the window around it.

With the user's services (Mis servicios; boards L39 and L39b, kodyfin.searchservices, onservices.py): TMDb's
search for the same term goes out with the library's, and once the library's rows show, the titles one of
the user's services offers follow its titles in Películas and Series, each with its service's logo, its
year and service under the poster ("2024 · Netflix"), and the row's note counting both ("3 aquí · 2 en tus
servicios"). The AI row mixes the same way (askai.py). OK on one of them opens the dialog of a title from
elsewhere (the plugin's action=missing: Ver en Netflix, Añadir a Mi lista, Ya la he visto, No me interesa),
and one put aside there leaves Buscar's rows at once.

One search (mockups 113 and 114, which replaced Dime qué te apetece's mode): the library's rows follow
every key as they always have. When the query reads as a request (kodyfin.aisearch.wants_ai) and no
key has come for a moment (aisearch.AskPacer: 1.5 s typed, at once for the mic's or a phone's text),
resources/lib/askai.py asks Gemini in a thread this window polls in tick, unless the query is a title
(of the server index, or one TMDb knows well): the AI row then comes by itself, "Para «…»" with
placeholder cards while it asks and Gemini's titles with their reasons after, before the library's
rows or, when they match the query strongly, after them. A title Gemini recognised goes at the very
top: "Es esta: …" (870) or "¿Es alguna de estas?" (871); one the server lacks is never named, as no
title nobody can watch is (its row of titles like it says "Parecidas a «…»"). An answer never takes
the focus, and the keys never wait for one.

Inicio's ¿Qué vemos? (Home.xml's 5056) opens Buscar listening at once: RunScript(plugin.video.kodyfin,search,
listen) names it (kodyfin.search.listen), and onInit opens the keyboard dialog in voice mode on Android, as the
mic does (typing elsewhere), with ¿Qué vemos?'s example as its hint; what is said or typed lands in the query as
usual. Cancelled with the query empty, Buscar goes back to Inicio, on the pill. The AI row ends in a Más ideas
card while it shows titles: OK asks once more for the same request without the titles the row shows (askai's
more(), one request), and its titles join the row, the server's before the user's services'.

The phone as keyboard: Kore and Yatse send text with JSON-RPC's Input.SendText, which Kodi hands
to its keyboard dialog when one is open and otherwise to the focused control (GUI_MSG_SET_TEXT),
which only an edit control takes. So every key of ours is an edit, made readonly here (OK opens
nothing and sends no click, and reaches onAction); a text from the phone lands in the key with
the focus, whose click (onClick) hands it over: it is the whole query as the phone holds it.

Suggestions (Netflix's TV search, kodyfin.suggest): a column of up to five under the keys (890). While
something is typed, completions from the local index alone, worked out in the search's own run (a task
beside the rows', no request: the day's search pool, read once per window and shared with the AI row):
the server's titles, then people and genres. With the field empty, the last five searches, kept in the
plugin's profile only (a search counts once picked here or once the focus enters its results). OK on one
fills the field and searches it at once, the column staying as it was with the focus on it; on a genre it
opens the genre's grid. Down from the keys' last row reaches it, Up goes back to the key, Right to the
results (and Left or Back there come back to it), Left to the rail.
"""

import json
import sqlite3
import threading
import time
import urllib.parse

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import (ai, aisearch, fit, genres, jellyfin, menu, pages, people, present, providers, rows, search,
                     searchpool, searchservices, serverindex, suggest, tmdb)
from resources.lib import askai, nolock, onservices  # nolock: what its loops ask of Kodi, with no GUI lock
from resources.lib.voicekeys import confirm_heard  # the keyboard's voice mode, which Buscar una escena shares

PLUGIN = "plugin.video.kodyfin"
XML = "script-kodyfin-search.xml"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
INDEX_PATH = PROFILE + serverindex.FILENAME
POOL_PATH = PROFILE + searchpool.FILENAME  # the day's search pool, made by service.kodyfin
SEARCHES_PATH = PROFILE + suggest.FILENAME  # the recent searches, never sent anywhere
PAGES = PROFILE + "pages/"  # the plugin's page cache (router.remember)
MARKS = PROFILE + "marks"  # kodyfin.marks.FOLDER: the services' marks, made by service.kodyfin
TICK = 20  # ms run() sleeps between two looks at the window's keys, searches and place
NEVER_SHOWN = 10  # s: a window Kodi has not shown by then (it refuses one under a modal dialog) goes
CLIENTS = 5  # TMDb connections kept: Personas', and the user's services' search and lookups at once
# s a TMDb request may take: it answers in 0.1 to 0.3 s, and the AI row waits for the user's services' titles
TMDB_TIMEOUT = 6
ASIDE_LOOK = 0.25  # s between two looks at whether a title of the user's services was put aside

# script-kodyfin-search.xml: the 7x4 keys (kodyfin.search.LETTERS' order) and the keys above them
FIRST_KEY = 4100
KEYS = tuple(range(FIRST_KEY, FIRST_KEY + search.COLUMNS * search.ROWS))
MIC = 401
SPACE, DELETE = (402, 412), (403, 413)
CLEAR = (404, 414)  # Borrar todo, beside Borrar: with the mic (Android) and without
MOVIES, SHOWS, PEOPLE, TOP = 810, 820, 830, 840
# The AI's rows: the title it recognised (one wide card, or the available ones of a few), and its row
# of titles before the library's rows or after them
FOUND_ROW, WHICH_ROW, AI_FIRST, AI_AFTER = 870, 871, 850, 851
AI_ROWS = (FOUND_ROW, WHICH_ROW, AI_FIRST, AI_AFTER)
TITLE_ROWS = (MOVIES, SHOWS, TOP) + AI_ROWS
RESULT_ROWS = TITLE_ROWS + (PEOPLE,)
KEYBOARD = KEYS + (MIC,) + SPACE + DELETE + CLEAR
SUGGESTIONS = 890  # the column under the keys
READONLY = -1  # Kodi's CGUIEditControl::INPUT_TYPE_READONLY, which xbmcgui does not name
RAIL_BUSCAR = 9001  # the rail's Buscar (Rail in the skin's Includes.xml), the place on show
CONTENT = 9900  # the skin's way back from the rail: the key it was reached from (kodyfin.search.barfrom)
HOME_ID = 10000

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
# A row's note, with the user's services (kodyfin.searchservices.Texts): "3 aquí · 2 en tus servicios"
SERVICE_TEXT_IDS = {"here": 30153, "services": 30154}
# The AI row's words (kodyfin.aisearch.Texts), and why Gemini gave no answer
AI_TEXT_IDS = {"for_request": 30582, "found": 30680, "alike": 30681, "which": 30685, "which_one": 30686}
AI_QUOTA, AI_KEY, AI_FAILED, AI_REGION = 30579, 30580, 30581, 30586
# ¿Qué vemos?'s listening (the keyboard's heading) and the AI row's Más ideas card: its name, its line, and the
# line while it asks
QUEVEMOS_HEADING, MORE_IDEAS, MORE_LINE, MORE_ASKING = 31140, 31141, 31142, 31143
LISTEN = "kodyfin.search.listen"  # Window(Home): Buscar opens listening (Inicio's ¿Qué vemos?)
# The note beside a person and a genre in the suggestions' column
SUGGESTION_NOTES = {suggest.PERSON: 31260, suggest.GENRE: 31261}
AI_REASON = ("inter-regular", 19, 240, 2)  # a reason under a poster (AiIncludes.xml)
FOUND_PLOT = ("inter-regular", 26, 860, 3)  # the plot beside the title recognised (FoundLayouts)
ROW_FONT = ("inter-semibold", 32)  # a row's title
TITLE_WIDTH = 1040  # an AI row's title, beside its sparkle and "con Gemini"

HOME = xbmcgui.Window(HOME_ID)


def failure():
    """The traceback of the error being handled. traceback is imported only then: with _colorize it
    cost the window's opening 25 to 47 ms on the PC (several times that on the TV)."""
    import traceback

    return traceback.format_exc()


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


class Finder(object):
    """The searches' work, done in the threads of a run. It holds no reference to the window,
    so a search still under way when the window goes does not keep it."""

    def __init__(self, api, tmdb_key):
        self.api = api
        self.tmdb_key = tmdb_key
        self.clients = (search.Pool(lambda: tmdb.Client(tmdb_key, timeout=TMDB_TIMEOUT), keep=CLIENTS) if tmdb_key
                        else None)
        # The user's services' titles (onservices.py), shared with the AI row's work
        self.services = onservices.Services(api, self.clients)
        self._hidden = None
        self._lock = threading.Lock()
        # The day's search pool, read once for the suggestions and the AI row alike, and the suggestions' index
        self._pool = self._index = None
        self._pool_lock, self._index_lock = threading.Lock(), threading.Lock()

    def tasks(self, term, current=onservices.always, shown=None):
        """The rows of a search: films and series, people from three letters on, and with the user's
        services, their titles of the term (from three letters on too). current(): whether the search is
        still the one on show; shown: an Event set once the library's rows show, which the user's
        services' requests of where to watch wait for."""
        tasks = {"movies": lambda: self.titles(term, "movies"), "shows": lambda: self.titles(term, "shows")}
        if self.clients and search.wants_people(term):
            tasks["people"] = lambda: search.find_people(self.clients, self.api, term)
        if self.services.active() and searchservices.wants(term):
            tasks["services"] = lambda: self.services.find(term, current, shown)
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

    def search_pool(self):
        """(the day's kodyfin.searchpool.SearchPool, "") when it serves this server, user and libraries,
        else (None, why not): read once per window, by whichever needs it first, the suggestions or the AI
        row (askai.Asker), the other waiting for it."""
        with self._pool_lock:
            if self._pool is None:
                try:
                    self._pool = searchpool.load(xbmcvfs.translatePath(POOL_PATH), serverindex.fingerprint(self.api),
                                                 set(self.hidden()))
                except Exception as error:  # a file that does not read: no pool
                    self._pool = (None, "unreadable: {!r}".format(error))
            return self._pool

    def suggestions_index(self):
        """The suggestions' kodyfin.suggest.Index, made once from the pool (an empty one without it)."""
        with self._index_lock:
            if self._index is None:
                started = time.monotonic()
                pool, why = self.search_pool()
                try:
                    self._index = suggest.Index.from_pool(pool) if pool is not None else suggest.Index()
                except Exception as error:  # a pool of another layout: no completions, the rows go on
                    log("suggestions: {!r}".format(error), xbmc.LOGWARNING)
                    self._index = suggest.Index()
                log("suggestions: {} titles ready in {:.0f} ms{}".format(
                    len(self._index), (time.monotonic() - started) * 1000, " (no pool: {})".format(why) if why else ""))
            return self._index

    def suggestions(self, term):
        """Buscar's suggestions for term, from the local index alone: nothing goes out (kodyfin.suggest)."""
        return self.suggestions_index().complete(term)

    def close(self):
        if self.clients:
            self.clients.close()


class SearchWindow(xbmcgui.WindowXML):
    """The window; Session gives it what it needs (start) and calls tick between callbacks."""

    def start(self, finder, texts, people_texts, count_texts, no_results, ai_texts, service_texts):
        self.finder = finder
        self.service_texts = service_texts
        self.image_url = finder.api.image_url
        self.texts = texts
        self.people_texts = people_texts
        self.count_texts = count_texts
        self.no_results = no_results
        self.query = search.Query()
        self.pacer = search.Pacer()
        self.run = None
        self.got = {}
        # The user's services' titles each row shows after the library's ({"movies": [entry], "shows": ...}),
        # the Event their search waits on for the library's rows, the titles put aside while the window is
        # open, and the Home properties that tell one was (the plugin's put_aside)
        self.extra = {}
        self.props = {}  # what set() last wrote: read back with no GUI lock (aibusy, every tick while Gemini is asked)
        self.notes = {}  # the notes on show, by row: a window property set takes Kodi's GUI lock, so only a change
        self.titles_shown = None
        self.put_aside = set()
        self.aside_mark = None
        self.aside_looked = 0.0
        self.sent_at = 0.0
        self.window_id = None
        self.seen = False  # the window has been on show: from then on Home ends it
        self.fresh = True  # onInit starts empty: the first time, and when the rail brings it back
        self.opened = self.created = time.monotonic()
        self.listening = False  # the keyboard dialog is open for the mic
        self.heard = None  # what it handed over, for tick to search
        self.pill = False  # opened from Inicio's ¿Qué vemos?, listening: cancelled empty, back to Inicio
        self.leave = False
        # Más ideas: the answers it brought for the request on show, the one it waits for and how many it asked
        self.ai_more, self.ai_more_waiting, self.ai_more_round = [], None, 0
        # The library's answer for the query on show: nothing found (None while it comes), a title or a
        # person matching it strongly (the AI row then goes after the library's rows)
        self.empty = None
        self.strong = False
        # The AI row: the key (None without one), the work outside the window, when to ask, the plain
        # query the row is for, the request awaiting its answer, the answer on show, why there is none
        self.ai_key = None
        self.ai_texts = ai_texts
        self.asker = askai.Asker(finder.api, finder.hidden, finder.tmdb_key, finder.services, finder.search_pool)
        self.ask_pacer = aisearch.AskPacer()
        self.ai_term = ""
        self.ai_waiting = None
        self.ai_shown = None
        self.ai_error = None
        self.ai_on_show = False
        self.ai_pending = False  # a request awaits its answer: "Sin resultados" waits too
        self.ai_row_title = ""
        self.strings = {}
        # The suggestions: the recent searches (newest first), what the column shows ((kind, [(text, kind,
        # grid)]), None before the first), the plain text last remembered, whether the column stays as it is
        # for the search under way (a suggestion picked), and whether the index is on its way
        self.recent = []
        self.suggested = None
        self.remembered = ""
        self.keep_column = False
        self.index_asked = False

    # ----- Kodi's callbacks -----------------------------------------------------------------

    def onInit(self):
        self.window_id = xbmcgui.getCurrentWindowId()
        self.readonly()
        HOME.setProperty("kodyfin.search.window", str(self.window_id))
        # Buscar is the place on show: the rail marks it on the pages opened from here. Opened from the
        # rail, the focus comes in from its icon (the skin's onload put it there) to the keyboard's "a",
        # where Buscar opens (the user, 1 December 2026: "ir a buscar, el foco tiene que ir a la barra
        # de búsqueda"); Left goes back to the icon (through resources/lib/nolock.py: no GUI lock, as
        # Kodi draws the window opening)
        nolock.HOME.setProperty("kodyfin.rail.place", "search")
        on_rail = nolock.home_property("kodyfin.rail.stay") == "search"
        if on_rail:
            nolock.HOME.clearProperty("kodyfin.rail.stay")
        if nolock.home_property("kodyfin.rail.going"):  # a rest's switch: the page fades in now
            nolock.HOME.clearProperty("kodyfin.rail.going")
        if HOME.getProperty("kodyfin.search.again"):  # brought back by the rail: empty again
            HOME.clearProperty("kodyfin.search.again")
            self.fresh = True
        if self.fresh:
            first = self.opened is not None
            self.fresh = False
            self.reset()
            if first:
                log("open in {:.0f} ms".format((time.monotonic() - self.opened) * 1000))
                self.opened = None
        if on_rail:
            self.setFocusId(FIRST_KEY)
        # Otherwise Back from a page: Kodi has put the focus and the rows back where they were
        if HOME.getProperty(LISTEN):  # Inicio's ¿Qué vemos?: what they feel like, said (Android) or typed
            HOME.clearProperty(LISTEN)
            self.pill = True
            self.listen(voice=nolock.holds("System.Platform.Android"))

    def focus(self):
        """The control with the focus, or 0 when none has it (Kodi raises then)."""
        try:
            return self.getFocusId()
        except RuntimeError:
            return 0

    def onAction(self, action):
        self.ask_pacer.key(time.monotonic())  # any key, arrows too: the query has not settled
        action_id = action.getId()
        focus = self.focus()
        if action_id in (PREVIOUS_MENU, NAV_BACK):
            self.back(focus)
        elif action_id in (SELECT, MOUSE_CLICK) and focus in KEYBOARD:
            # A readonly edit sends no click of its own: OK on a key arrives here
            if focus in KEYS:
                self.key(focus - FIRST_KEY)
            elif focus in SPACE:
                self.typed(self.query.space())
            elif focus in DELETE:
                self.typed(self.query.delete())
            elif focus in CLEAR:
                self.typed(self.query.erase())
            elif focus == MIC:
                self.listen()
        elif action_id in (CONTEXT_MENU, SHOW_INFO):  # a long press of OK; Info from a phone remote
            if action_id == CONTEXT_MENU and focus in DELETE:  # a long press of Borrar: Borrar todo
                self.typed(self.query.erase())
            elif focus in TITLE_ROWS and not self.on_more(focus):
                xbmc.executebuiltin("RunPlugin(plugin://{}/?action=menu)".format(PLUGIN))
            elif action_id == CONTEXT_MENU and focus in KEYBOARD and nolock.holds("System.Platform.Android"):
                self.listen()

    def onFocus(self, control_id):
        """The key the keyboard left, which the rows' Left and the rail's Right go back to (the
        skin's kodyfin.search.key): Kodi runs no <onfocus> of an edit control. And where the results
        were entered from, the keys or the suggestions (kodyfin.search.from, which the rows' Left reads),
        and a search whose results the focus enters counts as one made (the recent searches)."""
        if control_id in KEYBOARD:
            self.set("key", str(control_id))
            self.change("from", "")
        elif control_id == SUGGESTIONS:
            self.change("from", str(SUGGESTIONS))
        elif control_id in RESULT_ROWS:
            self.remember(self.query.term())

    def onClick(self, control_id):
        if control_id in KEYBOARD:  # only a text from the phone makes a key click
            self.phone(control_id)
        elif control_id == SUGGESTIONS:
            self.pick()
        elif control_id in TITLE_ROWS:
            self.open_title(control_id)
        elif control_id == PEOPLE:
            self.open_person()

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
        if self.query.replace(text):
            self.show_query()
            self.set("digits", "")
            term = self.query.term()
            self.text_changed()
            self.pacer.typed(term, time.monotonic())
            if not term:
                self.suggest()
            self.ai_changed(aisearch.PHONE)
            log("text from a phone: {} characters".format(len(self.query.text)))

    def last_key(self):
        """The key the keyboard left (the skin's kodyfin.search.key), else "a"."""
        stored = self.getProperty("kodyfin.search.key")
        return int(stored) if stored.isdigit() and int(stored) in KEYBOARD else FIRST_KEY

    def key(self, position):
        was_digits = self.query.digits
        changed = self.query.press(position)
        if self.query.digits != was_digits:
            self.set("digits", "true" if self.query.digits else "")
        self.typed(changed)

    def typed(self, changed):
        if not changed:
            return
        self.show_query()
        term = self.query.term()
        self.text_changed()
        self.pacer.typed(term, time.monotonic())
        if not term:
            self.suggest()
        self.ai_changed(aisearch.SETTLE)

    def text_changed(self):
        """Typed, said or sent from a phone: the column follows the text again, and its index starts being
        read in a thread with the first letter, so the search the pacer sends finds it ready."""
        self.keep_column = False
        if not self.index_asked:
            self.index_asked = True
            threading.Thread(target=self.finder.suggestions_index, name="kodyfin-suggest", daemon=True).start()

    def show_query(self):
        """The query in its field: one line of Inter SemiBold 56 while it fits, else two smaller lines
        (a request, said or sent from a phone), as mockups 113 and 114 draw it."""
        text = self.query.text
        shown = search.shown(text)
        if shown == text:
            self.set("query", shown)
            self.set("longquery", "")
        else:
            self.set("query", "")
            self.set("longquery", ai.request_shown(text))

    def listen(self, voice=True):
        """The mic (and a long press of OK on the keys): Kodi's keyboard dialog in our voice mode,
        the only way Kodi offers to Android's speech to text. What it hears is searched at once. Opened
        from Inicio's ¿Qué vemos? off Android (voice False): the dialog's keys, to type it."""
        if self.listening:
            return
        self.listening = True
        for name in ("kodyfin.keyboard.heard", "kodyfin.keyboard.again"):
            HOME.clearProperty(name)
        if self.ai_key:  # the hint says a request may be said too; ¿Qué vemos?'s gives its example
            HOME.setProperty("kodyfin.keyboard.ai", "quevemos" if self.pill else "true")
        if voice:
            HOME.setProperty("kodyfin.keyboard.voice", "true")
        threading.Thread(target=self._voice, args=(self.query.text, voice), name="kodyfin-voice").start()

    def _voice(self, text, voice=True):
        """In a thread: the dialog is modal and the window's thread must go on."""
        try:
            heading = self.string(QUEVEMOS_HEADING) if self.pill else xbmc.getInfoLabel("$LOCALIZE[31001]")
            keyboard = xbmc.Keyboard(text, heading)
            if voice:
                threading.Thread(target=confirm_heard, args=(text,), name="kodyfin-heard").start()
            keyboard.doModal()
            if keyboard.isConfirmed():
                self.heard = keyboard.getText()
            elif self.pill and not self.query.text:
                self.leave = True  # ¿Qué vemos? cancelled before anything was asked: back to Inicio
        except Exception:
            log(failure(), xbmc.LOGERROR)
        finally:
            self.pill = False
            for name in ("kodyfin.keyboard.voice", "kodyfin.keyboard.ai", "kodyfin.keyboard.heard",
                         "kodyfin.keyboard.again"):
                HOME.clearProperty(name)
            self.listening = False

    # ----- searches -------------------------------------------------------------------------

    def tick(self):
        """Between callbacks: send the search that is due, show the rows that came in, ask the AI
        for a request that has settled and show its answer. False once the window should go: Home
        is active after it has been on show."""
        if self.leave:  # ¿Qué vemos? cancelled: back a window, to Inicio on its pill
            self.leave = False
            self.close()
        heard, self.heard = self.heard, None
        if heard is not None:  # the voice dialog's text, or what was typed there: searched at once
            if self.query.replace(heard):
                self.show_query()
                self.set("digits", "")
                self.text_changed()
            self.pacer.typed(self.query.term(), time.monotonic(), at_once=True)
            if not self.query.term():
                self.suggest()
            self.ai_changed(aisearch.SPOKEN)
        due = self.pacer.due(time.monotonic())
        if due:
            self.send(due)
        if self.run is not None:
            self.collect()
        self.ai_tick()
        now = time.monotonic()
        if now - self.aside_looked >= ASIDE_LOOK:
            self.aside_looked = now
            self.look_aside()
        # Which window is on show, in one call that takes no GUI lock (xbmcgui.getCurrentWindowId waited for
        # the frame being drawn, every TICK); before onInit there is no id to ask for, and Window.IsActive(0)
        # would read Home's
        ours, home = nolock.each("Window.IsActive({})".format(self.window_id) if self.window_id else "false",
                                 "Window.IsActive(home)")
        if ours:
            self.seen = True
            return True
        if not self.seen:
            return time.monotonic() - self.created < NEVER_SHOWN
        return not home

    def send(self, sent):
        # What the search's threads may read of the window: the pacer, never the window itself
        pacer, generation, finder, term = self.pacer, sent.generation, self.finder, sent.term
        self.titles_shown = threading.Event()
        tasks = finder.tasks(term, lambda: pacer.current(generation), self.titles_shown)
        if not self.keep_column:  # the suggestions, beside the rows: the local index alone
            tasks["suggest"] = lambda: finder.suggestions(term)
        self.run = search.Run(sent, tasks)
        self.got = {}
        self.extra = {}
        self.sent_at = time.monotonic()
        self.empty = None
        self.set("busy", "true")
        self.show_none()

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
        if "suggest" in self.got and not self.got.get("_suggest"):
            self.got["_suggest"] = True
            self.show_suggestions(self.got["suggest"])
        if "movies" in self.got and "shows" in self.got and not self.got.get("_titles"):
            self.got["_titles"] = True
            self.fill(TOP, [])
            self.fill(MOVIES, [self.poster(item, flag) for item, flag in self.got["movies"]])
            self.fill(SHOWS, [self.poster(item, flag) for item, flag in self.got["shows"]])
            self.show_notes()
            if "people" not in run.waiting() and "people" not in self.got:
                self.fill(PEOPLE, [])  # this search has no people: under three letters
            self.keep_focus()
            self.titles_shown.set()  # the user's services' requests may go now
        if self.got.get("_titles") and "services" in self.got and not self.got.get("_services"):
            self.got["_services"] = True
            self.add_services(self.got["services"])
        if "people" in self.got and not self.got.get("_people"):
            self.got["_people"] = True
            self.fill(PEOPLE, [self.person(found) for found in self.got["people"]])
        if run.done():
            self.run = None
            movies, shows, found = self.show_count()
            self.empty = not (movies or shows or found)
            names = [item.get("Name") or "" for item, _ in (self.got.get("movies") or []) + (self.got.get("shows") or [])]
            names += [entry.get("title") or "" for name in ("movies", "shows") for entry in self.extra.get(name) or ()]
            names += [person.get("name") or "" for person in self.got.get("people") or []]
            strong = aisearch.strong_match(run.search.term, names)
            if strong != self.strong:
                self.strong = strong
                self.place_ai()
            self.set("busy", "")
            self.show_none()
            log("search: {} films, {} series, {} people, {} of the user's services in {:.0f} ms".format(
                movies, shows, found, sum(len(self.extra.get(name) or ()) for name in ("movies", "shows")),
                (time.monotonic() - self.sent_at) * 1000))
            self.keep_focus()

    def show_count(self):
        """The count line: what the rows show, the user's services' titles counted with the library's.
        (films, series, people)."""
        movies, shows = (min(len(self.got.get(name) or ()), search.LIMIT) + len(self.extra.get(name) or ())
                         for name in ("movies", "shows"))
        found = len(self.got.get("people") or ())
        self.set("count", search.count_line(movies, shows, found, self.count_texts))
        return movies, shows, found

    def show_notes(self):
        """Each row's note: "3 aquí · 2 en tus servicios" while it shows titles of the user's services."""
        for list_id, name in ((MOVIES, "movies"), (SHOWS, "shows")):
            note = searchservices.note(min(len(self.got.get(name) or ()), search.LIMIT), len(self.extra.get(name) or ()),
                                       self.service_texts)
            if self.notes.get(list_id, "") != note:
                self.notes[list_id] = note
                self.set("note{}".format(list_id), note)

    def add_services(self, entries):
        """The user's services' titles after the library's in their rows: without one the library's answer
        has (by TMDb id, or by name and year) nor one put aside meanwhile."""
        library = [item for name in ("movies", "shows") for item, _ in self.got.get(name) or ()]
        films, series = searchservices.by_kind(searchservices.rest(entries, library, self.put_aside))
        for list_id, name, found in ((MOVIES, "movies", films), (SHOWS, "shows", series)):
            if found:
                self.extra[name] = found
                self.append(list_id, [self.outside_poster(entry) for entry in found])
        self.show_notes()

    def append(self, list_id, items):
        """items after a row's own. Kodi binds a Python list's items anew and selects its first whenever one
        is added (ControlList.addItems, CGUIBaseContainer's GUI_MSG_LABEL_BIND): a row the user is moving
        along goes back to the title it had."""
        control = self.getControl(list_id)
        position = control.getSelectedPosition() if self.focus() == list_id else 0
        control.addItems(items)
        if position > 0:
            control.selectItem(position)

    def keep_focus(self):
        """A row, or the suggestions, that lost what they showed cannot keep the focus: the keyboard takes it."""
        focus = self.focus()
        if (focus in RESULT_ROWS or focus == SUGGESTIONS) and not self.getControl(focus).size():
            self.setFocusId(self.last_key())

    def way_back(self):
        """Where Back on a row goes: the suggestion the results were entered from, else the key."""
        if self.props.get("from") == str(SUGGESTIONS) and self.getControl(SUGGESTIONS).size():
            return SUGGESTIONS
        return self.last_key()

    def show_none(self):
        """'Sin resultados para «…»' once the library found nothing and no AI row shows or may come (a
        request waits for its answer: it does not say so first and then give way to the placeholders);
        why Gemini could not answer instead, when that is why."""
        text = ""
        if self.empty and self.query.term() and not self.ai_on_show and not self.ai_pending:
            text = self.string(self.ai_error) if self.ai_error else self.no_results.format(term=self.query.term())
        self.set("none", text)

    # ----- what the window shows ------------------------------------------------------------

    def set(self, key, value):
        self.props[key] = value or ""
        if value:
            self.setProperty("kodyfin.search." + key, value)
        else:
            self.clearProperty("kodyfin.search." + key)

    def change(self, key, value):
        """set(), only when the value is another: each property set takes Kodi's GUI lock."""
        if self.props.get(key, "") != (value or ""):
            self.set(key, value)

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
        self.ai_key = askai.available()  # Ajustes or the setup wizard may have changed it meanwhile
        # Mis servicios, as Ajustes may have changed it meanwhile: read in a thread, as the window opens
        # without waiting for its cache's file; a search goes out 300 ms after a key at the soonest
        threading.Thread(target=self.finder.services.load, name="kodyfin-services", daemon=True).start()
        self.extra, self.notes = {}, {}
        for key in ("query", "longquery", "count", "busy", "none", "digits", "barfrom", "key", "column", "note810",
                    "note820", "from"):
            self.set(key, "")
        self.set("aiok", "true" if self.ai_key else "")
        for list_id in (MOVIES, SHOWS, PEOPLE):
            self.fill(list_id, [])
        self.ai_term = ""
        self.ask_pacer.reset()
        self.ai_waiting = None
        self.ai_pending = False
        self.clear_ai()
        # The recent searches as Ajustes may have left them (Borrar búsquedas recientes)
        self.recent = suggest.read(xbmcvfs.translatePath(SEARCHES_PATH))
        self.remembered, self.keep_column = "", False
        self.suggest()
        self.getControl(SUGGESTIONS).selectItem(0)
        self.setFocusId(FIRST_KEY)

    def suggest(self):
        """Nothing typed: the results go and this week's Top 10 shows, with no request (what
        Inicio's Top 10 row last listed, kept by the plugin), and the recent searches under the keys."""
        self.run = None
        self.empty = None
        self.strong = False
        self.extra, self.notes = {}, {}
        for key in ("count", "busy", "none", "note810", "note820"):
            self.set(key, "")
        for list_id in (MOVIES, SHOWS, PEOPLE):
            self.fill(list_id, [])
        cached = read_json(PAGES + "top10.json") or {}
        badged = set(cached.get("4k") or ())
        self.fill(TOP, [self.poster(item, item.get("Id") in badged) for item in cached.get("items") or []])
        self.show_suggestions(suggest.recent(self.recent))
        self.keep_focus()

    def show_suggestions(self, found):
        """The column under the keys ([kodyfin.suggest.Suggestion]): filled only when it changes, as a list
        filled again draws its focused line anew. kodyfin.search.suggestkind says what it holds (recent: the
        recent searches, under their heading), set after the items, so they come in together."""
        kind = suggest.RECENT if found and all(one.kind == suggest.RECENT for one in found) else "typed" if found else ""
        shown = (kind, [tuple(one) for one in found])
        if shown == self.suggested:
            return
        self.suggested = shown
        items = []
        for one in found:
            entry = xbmcgui.ListItem(one.text, offscreen=True)
            entry.setProperties({"kind": one.kind, "grid": one.grid, "note": self.suggestion_note(one.kind)})
            items.append(entry)
        self.fill(SUGGESTIONS, items)
        self.change("suggestkind", kind)
        self.keep_focus()

    def suggestion_note(self, kind):
        """The note beside a person or a genre ("Persona", "Género"), "" beside the rest."""
        return self.string(SUGGESTION_NOTES[kind]) if kind in SUGGESTION_NOTES else ""

    def pick(self):
        """OK on a suggestion: its text in the field, searched at once, the column staying as it is with the
        focus on it (another may be tried at once); a genre opens its grid instead. Counts as a search made."""
        item = self.getControl(SUGGESTIONS).getSelectedItem()
        if item is None or not item.getLabel():
            return
        kind = item.getProperty("kind")
        log("suggestion picked: {}".format(kind))  # never its text
        if kind == suggest.GENRE:
            self.open_genre(item.getLabel(), item.getProperty("grid"))
            return
        text = item.getLabel()
        self.remember(text)
        if self.query.replace(text):
            self.show_query()
            self.set("digits", "")
        self.keep_column = True  # until the next key: the search goes out without its own suggestions
        self.pacer.typed(self.query.term(), time.monotonic(), at_once=True)
        self.ai_changed(aisearch.SPOKEN)

    def remember(self, text):
        """A search made (a suggestion picked, or its results entered) goes first among the recent ones: in
        the plugin's profile only, never sent anywhere. Written once per search, not at every move."""
        plain = ai.plain(text)
        if not plain or plain == self.remembered:
            return
        self.remembered = plain
        self.recent = suggest.remember(self.recent, text)
        try:
            suggest.write(xbmcvfs.translatePath(SEARCHES_PATH), self.recent)
        except OSError as error:
            log("recent searches not kept: {}".format(type(error).__name__), xbmc.LOGWARNING)

    def poster(self, item, is4k, reason=None, found=False):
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
            # Under the poster in Películas and Series (SearchPosterLayouts): its year
            "caption": searchservices.caption(item.get("ProductionYear"), self.service_texts),
        })
        if reason is not None:  # an AI row: Gemini's reason, else the title's kind and genres
            reason = reason or self.texts.separator.join(
                part for part in [card.chip] + genres.distinct(item.get("Genres"), 2) if part)
            entry.setProperty("reason", fit.clamp(reason, *AI_REASON)[0])
        if found:  # "Es esta": its line and plot beside it, as the hero's (FoundLayouts)
            entry.setProperty("meta", card.meta)
            entry.setProperty("plot", fit.clamp(card.plot, *FOUND_PLOT)[0])
        return entry

    def outside_poster(self, found, reason=None):
        """A title of the user's services (kodyfin.searchservices' entry): TMDb's poster with its service's
        official logo where the watched mark goes (SourceMark, as on Inicio's rows), its year and service
        under it ("2024 · Netflix"), and in an AI row its reason, else its kind and genres. Its id is its key
        ("Movie:603"); OK and the item menu open the dialog of a title from elsewhere (open_outside)."""
        key, title = searchservices.key_of(found), found.get("title") or ""
        entry = xbmcgui.ListItem(title, offscreen=True)
        poster = tmdb.image_url(found.get("poster"), searchservices.POSTER)
        if poster:
            entry.setArt({"poster": poster})
        entry.setProperties({
            "id": key, "kind": "elsewhere", "type": found["kind"], "tmdb": found["tmdb"],
            "year": str(found.get("year") or ""), "posterpath": found.get("poster") or "",
            "postertitle": "" if poster else "true", "tone": present.tone({"Id": key}),
            "source": "service", "logo": providers.mark_url(found.get("logo") or "", xbmcvfs.translatePath(MARKS)),
            "caption": searchservices.caption(found.get("year"), self.service_texts, found.get("service") or ""),
        })
        if reason is not None:
            reason = reason or self.texts.separator.join(
                [self.texts.show if found["kind"] == "Series" else self.texts.movie] + list(found.get("genres") or [])[:2])
            entry.setProperty("reason", fit.clamp(reason, *AI_REASON)[0])
        return entry

    def look_aside(self):
        """A title of the user's services put aside from its dialog (No me interesa, Ya la he visto: the
        plugin's put_aside names it in Home's kodyfin.putasidekey, "Movie:603|<when>") leaves the rows at
        once. One property read four times a second, as an infolabel: xbmc.getInfoLabel takes no GUI lock,
        where xbmcgui.Window.getProperty waits for the frame being drawn."""
        mark = xbmc.getInfoLabel("Window(Home).Property(kodyfin.putasidekey)")
        if mark == self.aside_mark:
            return
        first, self.aside_mark = self.aside_mark is None, mark
        key = mark.split("|")[0]
        if first or not key:
            return
        self.put_aside.add(key)
        for list_id in (MOVIES, SHOWS, AI_FIRST, AI_AFTER):
            control = self.getControl(list_id)
            for position in range(control.size()):
                if control.getListItem(position).getProperty("id") != key:
                    continue
                focused = self.focus() == list_id
                selected = control.getSelectedPosition()
                selected -= 1 if position < selected else 0  # the same title, or the one after it
                control.removeItem(position)  # Kodi selects the row's first title again (append)
                if focused and control.size() and selected > 0:
                    control.selectItem(min(selected, control.size() - 1))
                break
        for name in ("movies", "shows"):
            if self.extra.get(name):
                self.extra[name] = [entry for entry in self.extra[name] if searchservices.key_of(entry) != key]
        self.show_notes()
        if self.run is None and self.query.term():
            self.show_count()
        self.keep_focus()

    # ----- the AI row -------------------------------------------------------------------------

    def string(self, string_id):
        if string_id not in self.strings:
            self.strings[string_id] = xbmcaddon.Addon(PLUGIN).getLocalizedString(string_id)
        return self.strings[string_id]

    def ai_changed(self, wait):
        """The query changed: the AI row of another query goes, and one that reads as a request is
        asked once it settles (wait: the seconds with no key it needs), or shown at once when its
        answer is known."""
        term = self.query.term()
        plain = ai.plain(term)
        if plain == self.ai_term:
            return
        self.ai_term = plain
        self.ai_waiting = None
        was_pending, self.ai_pending = self.ai_pending, False
        self.clear_ai()
        if not self.ai_key or not aisearch.wants_ai(term):
            self.ask_pacer.reset()
            if was_pending:
                self.show_none()
            return
        self.asker.prepare()
        known = self.asker.cache.get(term)
        if known is not None:
            self.ask_pacer.reset()
            self.show_ai(term, known)
            return
        self.ai_pending = True
        self.ask_pacer.typed(term, time.monotonic(), wait)

    def ai_tick(self):
        """Between callbacks: ask for the request that has settled, show the placeholders while
        Gemini is asked and the answer once it is in."""
        text = self.ask_pacer.due(time.monotonic())
        if text:
            available = askai.available()
            if available:
                self.asker.ask(text, *available)
                self.ai_waiting = text
            else:  # the key went meanwhile: plain search says what it found
                self.ai_pending = False
                self.show_none()
        if self.ai_more_waiting:
            _, more = self.asker.state(self.ai_more_waiting)
            if more is not None:
                self.more_came(more)
        if not self.ai_waiting:
            return
        stage, answer = self.asker.state(self.ai_waiting)
        if answer is not None:
            waiting, self.ai_waiting = self.ai_waiting, None
            self.show_ai(waiting, answer)  # the placeholders and their title go first
        elif stage == askai.ASKING and not self.props.get("aibusy"):
            self.set("aititle", self.fit_text("row", self.ai_texts.for_request, request=self.ai_waiting))
            self.set("ainote", "row")
            self.set("aibusy", "after" if self.strong else "first")
            self.show_none()

    @staticmethod
    def fit_text(place, template, **values):
        """A row's title ("top", "row"), in one line of its place."""
        return aisearch.fit_to(TITLE_WIDTH, ROW_FONT[0], ROW_FONT[1], template, **values)

    def clear_ai(self):
        """No AI row: its lists, titles and placeholders go. Nothing happens while there was none, as
        when a title is typed."""
        had_error, self.ai_error = self.ai_error, None
        self.ai_shown = None
        self.ai_more, self.ai_more_waiting, self.ai_more_round = [], None, 0
        if self.ai_on_show or self.props.get("aibusy"):
            for list_id in AI_ROWS:
                self.fill(list_id, [])
            for key in ("aitop", "aititle", "ainote", "aibusy"):
                self.set(key, "")
            self.ai_on_show = False
            self.keep_focus()
            self.show_none()
        elif had_error:
            self.show_none()

    def show_ai(self, text, answer):
        """An answer for the query on show: its rows, or why there is none."""
        self.ai_pending = False
        self.clear_ai()
        if answer.state == askai.FOUND:
            self.ai_shown = (text, answer)
            self.fill_ai()
        elif answer.state not in (askai.LOCAL, askai.NONE):
            self.ai_error = {ai.QUOTA: AI_QUOTA, ai.KEY: AI_KEY, ai.REGION: AI_REGION}.get(answer.state, AI_FAILED)
        self.show_none()

    def fill_ai(self):
        """The answer on show in its rows: what Gemini recognised at the top, when available, and its row
        of titles before the library's rows or, when they match the query strongly, after them."""
        text, answer = self.ai_shown
        result = answer.outcome
        names = {}
        for title_key, item in answer.found:
            names[title_key] = present.clean_title(item.get("Name"), item.get("ProductionYear"))
        heads = aisearch.headlines(result, text, self.ai_texts, names, self.fit_text)
        self.ai_row_title = heads.row
        top = []
        if result.kind == aisearch.FOUND and answer.found:
            top = [self.poster(answer.found[0][1], False, found=True)]
            self.fill(FOUND_ROW, top)
            self.fill(WHICH_ROW, [])
        elif result.kind == aisearch.UNSURE and answer.found:
            clues = {match.key: match.guess.clue for match in result.matches if match.key}
            top = [self.poster(item, False, clues.get(title_key, "")) for title_key, item in answer.found]
            self.fill(WHICH_ROW, top)
            self.fill(FOUND_ROW, [])
        self.set("aitop", heads.top if top else "")
        self.set("ainote", "top" if top else "row")
        self.ai_on_show = True
        self.place_ai()

    def place_ai(self, select=None):
        """The AI row in its place: after the library's rows when they match the query strongly, else
        before them. The placeholders move with it. The server's picks, then the user's services', of the
        answer and of each Más ideas after it, and the Más ideas card last. select: the place to select,
        else the row keeps its own."""
        if self.props.get("aibusy"):
            self.set("aibusy", "after" if self.strong else "first")
        if not self.ai_shown:
            return
        shown, other = (AI_AFTER, AI_FIRST) if self.strong else (AI_FIRST, AI_AFTER)
        self.fill(other, [])
        server, outside, reasons = self.ai_titles()
        # The server's picks, then the user's services' (onservices.py), as Películas and Series mix them
        items = [self.poster(item, False, reasons.get(item.get("Id"), "")) for item in server]
        items += [self.outside_poster(found, reasons.get(searchservices.key_of(found), "")) for found in outside]
        if items and self.ai_key:
            items.append(self.more_card())
        control = self.getControl(shown)
        at = control.getSelectedPosition() if select is None else select
        self.fill(shown, items)
        if items and at > 0:
            control.selectItem(min(at, len(items) - 1))
        self.set("aititle", self.ai_row_title if items else "")
        self.keep_focus()

    def ai_titles(self):
        """(the server's items, the user's services' entries, {id: reason}) of the answer on show and the Más
        ideas after it, each title once, those put aside left out."""
        answers = [self.ai_shown[1]] + self.ai_more
        server, outside, reasons, seen = [], [], {}, set()
        for answer in answers:
            reasons.update(answer.reasons)
            for item in answer.items:
                if item.get("Id") not in seen:
                    seen.add(item.get("Id"))
                    server.append(item)
        for answer in answers:
            for found in answer.outside:
                key = searchservices.key_of(found)
                if key not in seen and key not in self.put_aside:
                    seen.add(key)
                    outside.append(found)
        return server, outside, reasons

    def more_card(self):
        """Más ideas, the AI row's last card: the sparkle and its name on a tone, its line under it."""
        entry = xbmcgui.ListItem(self.string(MORE_IDEAS), offscreen=True)
        entry.setProperties({"kind": "more", "postertitle": "true", "tone": present.tone({"Id": "kodyfin:more"}),
                             "reason": self.string(MORE_ASKING if self.ai_more_waiting else MORE_LINE)})
        return entry

    def on_more(self, list_id):
        """Whether the row's selected card is Más ideas."""
        item = self.getControl(list_id).getSelectedItem()
        return item is not None and item.getProperty("kind") == "more"

    def more_ideas(self):
        """Más ideas: the same request once more without the titles the row shows (one request), its line
        saying so meanwhile."""
        available = askai.available()
        if self.ai_more_waiting or not self.ai_shown or not available:
            return
        text, answer = self.ai_shown
        server, outside, _ = self.ai_titles()
        shown = self.asker.keys_of(server) | {title_key for title_key, _ in answer.found}
        self.ai_more_round += 1
        self.ai_more_waiting = self.asker.more(text, self.ai_more_round, shown,
                                               {searchservices.key_of(found) for found in outside}, *available)
        self.place_ai()

    def more_came(self, answer):
        """Más ideas' answer: its titles join the row, the first of them selected; without any, the card is as
        it was."""
        self.ai_more_waiting = None
        old_server, old_outside, _ = self.ai_titles()
        if answer.state == askai.FOUND and (answer.items or answer.outside):
            self.ai_more.append(answer)
        server, outside, _ = self.ai_titles()
        # The first new title, where Jellyfin first puts it: after the server's titles shown, else after the
        # services' shown; with none, the card again
        if len(server) > len(old_server):
            select = len(old_server)
        else:
            select = len(server) + min(len(old_outside), len(outside))
        log("more ideas: {} titles more".format(len(server) + len(outside) - len(old_server) - len(old_outside)))
        self.place_ai(select=select)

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
        """A film or series: its page in the video window; Back comes here, to the same title. A title of
        the user's services: its dialog."""
        item = self.getControl(list_id).getSelectedItem()
        if item is not None and item.getProperty("kind") == "more":
            self.more_ideas()
            return
        if item is not None and item.getProperty("kind") == "elsewhere":
            self.open_outside(item)
            return
        if item is None or not item.getProperty("id"):
            return
        address = "plugin://{}/?{}".format(PLUGIN, urllib.parse.urlencode(
            {"page": "item", "id": item.getProperty("id"), "kind": item.getProperty("kind"), "t": unique()}))
        xbmc.executebuiltin("ActivateWindow(Videos,{},return)".format(address))

    @staticmethod
    def open_outside(item):
        """OK on a title of the user's services: the dialog of a title from elsewhere, as on Inicio's rows
        and the person page (the plugin's action=missing, mockup L32): where to watch it, Ver en Netflix,
        Añadir a Mi lista, its trailer, Ya la he visto and No me interesa. It opens over the window."""
        address = "plugin://{}/?{}".format(PLUGIN, urllib.parse.urlencode(
            {"action": "missing", "kind": item.getProperty("type"), "tmdb": item.getProperty("tmdb"),
             "title": item.getLabel(), "year": item.getProperty("year"), "poster": item.getProperty("posterpath")}))
        xbmc.executebuiltin("RunPlugin({})".format(address))

    @staticmethod
    def open_genre(name, grid):
        """A genre's suggestion: its grid in the video window (the plugin's ?page=genre, as Explorar por
        género's tiles open it), of the kind it has more titles of; Back comes here."""
        address = "plugin://{}/?{}".format(PLUGIN, urllib.parse.urlencode(
            {"page": "genre", "name": name, "kind": grid if grid in ("movies", "shows") else "movies", "t": unique()}))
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
        """Back, as on Netflix: a row goes to the keyboard (at its first title again), or to the
        suggestion it was entered from, the suggestions to the keyboard (at their first again), the
        keyboard to the rail on Buscar (Right or Back there come back to the same key, the skin's
        9900 reading kodyfin.search.barfrom), and the rail back to that key: Buscar is left from the
        rail, for another place."""
        if focus in RESULT_ROWS:
            self.getControl(focus).selectItem(0)
            self.setFocusId(self.way_back())
        elif focus == SUGGESTIONS:
            self.getControl(SUGGESTIONS).selectItem(0)
            self.setFocusId(self.last_key())
        elif focus in KEYBOARD:
            self.set("barfrom", str(focus))
            self.setFocusId(RAIL_BUSCAR)
        else:
            self.setFocusId(CONTENT)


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
    if not nolock.window_exists(window_id):  # Kodi has no window of that id
        HOME.clearProperty("kodyfin.search.window")  # left by a script that ended abruptly
        return None
    return int(window_id)


def run(listen=False):
    """Buscar from the rail: the window still open comes back empty, else a new one opens and
    lives here until Home is active. listen: from Inicio's ¿Qué vemos?, listening at once."""
    started = time.monotonic()
    if listen:
        HOME.setProperty(LISTEN, "true")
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
                     addon.getLocalizedString(NO_RESULTS) or "No results for “{term}”",
                     localised(aisearch.Texts(), AI_TEXT_IDS, addon),
                     localised(searchservices.Texts(), SERVICE_TEXT_IDS, addon))
        window.opened = started
        window.show()
        monitor = xbmc.Monitor()
        while not monitor.abortRequested():
            xbmc.sleep(TICK)  # the window's callbacks run in here
            if not window.tick():
                break
    except Exception:
        log(failure(), xbmc.LOGERROR)
    finally:
        finder.close()
        del window  # Kodi deletes a window that is not on show without touching the screen
        HOME.clearProperty("kodyfin.search.window")
        HOME.clearProperty("kodyfin.search.again")
        log("closed")
