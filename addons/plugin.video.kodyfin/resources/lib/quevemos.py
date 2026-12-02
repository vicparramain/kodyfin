"""¿Qué vemos? (spec: ¿Qué vemos?): three picks for the couple from what they feel like, typed or said.

Inicio's ¿Qué vemos? (Home.xml's 5056) runs RunScript(plugin.video.kodyfin,quevemos) (default.py), and run() keeps
the skin's script-kodyfin-quevemos.xml as Buscar's window is kept (searchwindow.run: its callbacks run in the
script's sleeps, and once Home is active it is dropped). As it opens, Kodi's keyboard dialog asks what they feel
like: in voice mode on Android (Buscar's listening, Kodi's speech to text, the only way to it), else typing, the
phone's keyboard opening with it (Kore, Yatse). Cancelled before any request, the window goes back to Inicio.

The request goes to Gemini with Buscar's AI (Picker: askai.Asker's pool, threads and answers, kodyfin.aisearch's
reading of the request and the candidates' cards, the user's services' titles after the server's) as ¿Qué vemos?'s
task (kodyfin.ai.couple): a dozen picks in order for the two of them, from the whole history sample and the series
under way (Seguir viendo's kept cards), never one watched or begun (the pool, the Trakt account's titles, the
server's state as the cards come), disliked or put aside. They show three at a time (kodyfin.quevemos.sets: Jellyfin
first, one of the user's services' last in a three at most); Otras tres shows the next three and, once they are
spent, asks again without the titles shown. What goes to Google is what Buscar's AI row sends: the request, the
candidates' title, year, genres, type, rating and card, the history's titles, and the user's services' titles with
their TMDb premise. The log says counts and times, never a request or a title.
"""

import threading
import time
import urllib.parse

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import ai, aisearch, discovery, fit, jobs, menu, present, providers, quevemos, searchservices, tmdb
from resources.lib import askai, nolock, searchwindow

PLUGIN = searchwindow.PLUGIN
XML = "script-kodyfin-quevemos.xml"
CONTINUE = searchwindow.PAGES + "continue.json"  # Seguir viendo's cards, as the row last listed them
WINDOW = "kodyfin.quevemos.window"  # Window(Home): the window still open, under a page opened from it
CARDS, MORE, AGAIN, CONTENT = 700, 710, 711, 9900
RAIL = range(9000, 9100)  # the rail's icons and relays (Rail in Includes.xml)
# Kodi's action ids
PREVIOUS_MENU, NAV_BACK, CONTEXT_MENU, SHOW_INFO = 10, 92, 117, 11
ROUND = "\n#"  # a request asked again for more: its text as the answers are kept, never sent
# The plugin's strings: the keyboard's heading, Eligiendo…, Eligiendo otras tres…, nothing fits, no key; why Gemini
# gave no answer, as Buscar says it
ASKING, THINKING, THINKING_MORE, NOTHING, NO_KEY = 31140, 31141, 31142, 31143, 31144
WHY = {ai.QUOTA: searchwindow.AI_QUOTA, ai.KEY: searchwindow.AI_KEY, ai.REGION: searchwindow.AI_REGION}
REQUEST_LINE = ("inter-semibold", 48, 1560, 1)  # the request over the cards (script-kodyfin-quevemos.xml)
REQUEST_LINES = ("inter-semibold", 34, 1560, 2)
HOME = searchwindow.HOME
KEYBOARD = ("kodyfin.keyboard.voice", "kodyfin.keyboard.ai", "kodyfin.keyboard.heard", "kodyfin.keyboard.again")


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-quevemos: " + message, level)


class Picker(askai.Asker):
    """Buscar's AI work (askai.Asker: the pool, read once in a thread, one request in flight, the answers kept by
    text) for ¿Qué vemos?'s question: pick() asks, state() answers as Buscar's. Holds no reference to the window."""

    def __init__(self, api, hidden_of, tmdb_key="", services=None):
        askai.Asker.__init__(self, api, hidden_of, tmdb_key, services)
        self.shown = {}  # plain text asked: (title keys, the user's services' keys) earlier threes showed

    def pick(self, request, key, model, shown=(), shown_outside=(), round_=0):
        """Ask for request in a thread (round_: asked again for more, without what was shown); the text that
        state() answers for."""
        text = request + (ROUND + str(round_) if round_ else "")
        with self._lock:
            self.shown[ai.plain(text)] = (set(shown), set(shown_outside))
        self.ask(text, key, model)
        return text

    def _work(self, text, key, model):
        started = time.monotonic()
        request = text.split(ROUND)[0]
        with self._lock:
            shown, shown_outside = self.shown.get(ai.plain(text), (set(), set()))
        self._pool_ready.wait(30)
        pool = self.pool
        if not pool:
            self._settle(text, askai.answer_of(ai.ANSWER), lasting=False)
            return
        wish = aisearch.wish(pool, request)
        services = self.services
        # The user's services' titles (TMDb's discover and search) come while the candidates are worked out
        outside_job = (jobs.Job(self._outside, wish, pool, request) if services is not None and services.active()
                       else None)
        aside = services.put_aside() if services is not None else frozenset()  # Trakt's titles, the dismissed
        under_way = quevemos.watching((searchwindow.read_json(CONTINUE) or {}).get("items"), pool.catalog.group_of)
        skip = quevemos.left_out(pool.catalog, aside, under_way, shown)
        limited = bool(wish.short or wish.minutes)
        keys = [key_ for key_ in pool.candidates(wish, (ai.SHORT_POOL if limited else ai.ASK_CANDIDATES) + len(skip))
                if key_ not in skip]
        if limited:
            try:
                keys = pool.short(keys, self.api, wish.minutes, wish.short)
            except Exception as error:  # the runtimes are a refinement: without them, the likeliest
                log("runtimes: {}".format(error), xbmc.LOGWARNING)
        candidates = aisearch.cards(pool, keys[:ai.ASK_CANDIDATES], wish, self.api)
        outside = [ai.outside_entry(found) for found in (outside_job.result() if outside_job else [])
                   if quevemos.outside_key(found) not in shown_outside]
        watching = []
        for title_key in under_way[:ai.WATCHING]:
            title = pool.catalog.titles.get(title_key)
            if title is not None:
                entry = ai.title_entry(title)
                entry.pop("key", None)
                watching.append(entry)
        with self._lock:
            self._stage = askai.ASKING
        asked = time.monotonic()
        client = ai.Client(key, model, timeout=ai.ASK_TIMEOUT)
        try:
            picks, answer = ai.couple(client, request, self.history, candidates + outside, wish=wish,
                                      theirs=len(outside), watching=watching)
        except ai.AiError as error:
            log("no answer ({}): {}".format(error.kind, error), xbmc.LOGWARNING)
            self._settle(text, askai.answer_of(error.kind), lasting=error.kind in askai.LASTING)
            return
        finally:
            client.close()
        server = [pick for pick in picks if "card" not in pick["entry"]]
        theirs = [pick["entry"]["card"] for pick in picks if "card" in pick["entry"]]
        ids = [pick["id"] for pick in server]
        checking = jobs.Job(self._checked, theirs) if theirs else None  # where to watch them, meanwhile
        try:  # less what was watched or begun since the pool was made
            items = discovery.still_unwatched(discovery.in_order(self.api.items(ids), ids)) if ids else []
        except Exception as error:
            log("cards: {}".format(error), xbmc.LOGWARNING)
            self._settle(text, askai.answer_of(ai.NETWORK), lasting=False)
            return
        others = checking.result() if checking is not None else []  # never raises
        title_of = {pick["id"]: pick["entry"].get("key") for pick in server}
        log("{} of the server's and {} of the user's services ({} picked of {} candidates, {} of theirs, {} series "
            "under way, {} left out); {:.1f} s ({:.1f} s before Gemini, Gemini {:.1f} s; {} tokens in, {} out)".format(
                len(items), len(others), len(picks), len(candidates) + len(outside), len(outside), len(watching),
                len(skip), time.monotonic() - started, asked - started, answer.seconds if answer else 0,
                answer.usage.get("prompt") if answer else 0, answer.usage.get("output") if answer else 0))
        # found: the title key of each item, in order (Otras tres leaves them out when it asks again)
        self._settle(text, askai.Answer(askai.FOUND if items else askai.NONE, items,
                                        {pick["id"]: pick["reason"] for pick in picks}, None,
                                        [title_of.get(item.get("Id")) for item in items], others))


class QueVemosWindow(xbmcgui.WindowXML):
    """The window; run() gives it what it needs (start) and calls tick between callbacks."""

    def start(self, picker, card_texts, service_texts, strings):
        self.picker = picker
        self.image_url = picker.api.image_url
        self.card_texts, self.service_texts, self.strings = card_texts, service_texts, strings
        self.request = ""  # what they asked for, on show
        self.round = 0  # Otras tres asked again this many times
        self.handle = None  # the text the picker answers for
        self.answer = None
        self.threes, self.at = [], 0
        self.shown, self.shown_outside = set(), set()
        self.listening = False
        self.heard, self.keyboard_done = None, False
        self.props = {}
        self.window_id = None
        self.seen = False
        self.fresh = True
        self.created = time.monotonic()

    # ----- Kodi's callbacks -----------------------------------------------------------------

    def onInit(self):
        self.window_id = xbmcgui.getCurrentWindowId()
        HOME.setProperty(WINDOW, str(self.window_id))
        if self.fresh:  # the first opening: what do they feel like? (Back from a page finds it as it was)
            self.fresh = False
            self.listen()

    def focus(self):
        try:
            return self.getFocusId()
        except RuntimeError:
            return 0

    def onAction(self, action):
        action_id = action.getId()
        focus = self.focus()
        if action_id in (PREVIOUS_MENU, NAV_BACK):
            if focus in RAIL:  # the rail's Back is this window's: back to the cards
                self.setFocusId(CONTENT)
            else:
                self.close()  # back a window: Inicio, on ¿Qué vemos?
        elif action_id in (CONTEXT_MENU, SHOW_INFO) and focus == CARDS:
            xbmc.executebuiltin("RunPlugin(plugin://{}/?action=menu)".format(PLUGIN))

    def onClick(self, control_id):
        if control_id == CARDS:
            self.open()
        elif control_id == MORE:
            self.more()
        elif control_id == AGAIN:
            self.listen()

    # ----- what they feel like ------------------------------------------------------------------

    def listen(self):
        """Kodi's keyboard dialog: in voice mode on Android (Buscar's), else typing. What it hands over is asked
        at once (tick)."""
        if self.listening:
            return
        self.listening = True
        voice = nolock.holds("System.Platform.Android")
        for name in KEYBOARD:
            HOME.clearProperty(name)
        if voice:
            HOME.setProperty("kodyfin.keyboard.ai", "quevemos")  # the hint's example (SearchIncludes.xml)
            HOME.setProperty("kodyfin.keyboard.voice", "true")
        threading.Thread(target=self._keyboard, args=(voice,), name="kodyfin-quevemos-keyboard").start()

    def _keyboard(self, voice):
        """In a thread: the dialog is modal and the window's thread must go on."""
        heard = None
        try:
            keyboard = xbmc.Keyboard("", self.strings[ASKING])
            if voice:
                threading.Thread(target=searchwindow.confirm_heard, args=("",), name="kodyfin-heard").start()
            keyboard.doModal()
            if keyboard.isConfirmed():
                heard = keyboard.getText()
        except Exception:
            log(searchwindow.failure(), xbmc.LOGERROR)
        finally:
            for name in KEYBOARD:
                HOME.clearProperty(name)
            self.heard, self.keyboard_done, self.listening = heard, True, False

    # ----- the picks ------------------------------------------------------------------------------

    def tick(self):
        """Between callbacks: ask what the keyboard handed over, show an answer that came. False once the window
        should go: Home is active after it has been on show."""
        if self.keyboard_done:
            self.keyboard_done = False
            text = " ".join((self.heard or "").split())[:ai.REQUEST_LIMIT]
            if text:
                self.ask(text)
            elif not self.request:  # cancelled before asking anything: back to Inicio
                self.close()
        if self.handle is not None:
            _, answer = self.picker.state(self.handle)
            if answer is not None and answer is not self.answer:
                self.answer = answer
                self.show_answer(answer)
        ours, home = nolock.each("Window.IsActive({})".format(self.window_id) if self.window_id else "false",
                                 "Window.IsActive(home)")
        if ours:
            self.seen = True
            return True
        if not self.seen:
            return time.monotonic() - self.created < searchwindow.NEVER_SHOWN
        return not home

    def set(self, key, value):
        value = value or ""
        if self.props.get(key) == value:
            return
        self.props[key] = value
        if value:
            self.setProperty("kodyfin.qv." + key, value)
        else:
            self.clearProperty("kodyfin.qv." + key)

    def ask(self, text, round_=0):
        """Ask for text (round_: Otras tres once the threes are spent): the cards give way to their plates."""
        if not round_:
            self.request, self.round = text, 0
            self.shown, self.shown_outside = set(), set()
            quoted = self.strings["quoted"].format(request=text)
            one_line = fit.fits(quoted, *REQUEST_LINE)
            self.set("request", quoted if one_line else "")
            self.set("longrequest", "" if one_line else fit.clamp(quoted, *REQUEST_LINES)[0])
        self.threes, self.at, self.answer = [], 0, None
        focus = self.focus()
        if focus == CARDS or (focus == MORE and not round_):
            self.setFocusId(AGAIN)  # the cards go meanwhile, and Otras tres but while it asks for more
        self.set("more", "true" if round_ else "")
        self.set("cards", "")
        self.set("elsewhere", "")
        settings = askai.available()
        if settings is None:
            self.handle = None
            self.set("busy", "")
            self.set("message", self.strings[NO_KEY])
            return
        self.set("busy", "true")
        self.set("message", self.strings[THINKING_MORE if round_ else THINKING])
        self.handle = self.picker.pick(self.request, settings[0], settings[1], self.shown, self.shown_outside, round_)

    def show_answer(self, answer):  # not show(): WindowXML's own shows the window
        self.set("busy", "")
        if answer.state == askai.FOUND:
            self.threes = quevemos.sets(list(zip(answer.found, answer.items)), answer.outside)
            if self.threes:
                self.at = 0
                self.show_three(first=not self.round)
                return
        if self.focus() == MORE:
            self.setFocusId(AGAIN)  # Otras tres goes with nothing to show
        self.set("more", "")
        if answer.state in (askai.FOUND, askai.NONE):
            self.set("message", self.strings[NOTHING].format(request=self.request))
        else:
            self.set("message", self.strings.get(WHY.get(answer.state, searchwindow.AI_FAILED)))

    def show_three(self, first=False):
        """The three at self.at: the list filled before the property that shows it, so one fade brings both in.
        A new request's first three takes the focus; Otras tres keeps it."""
        three = self.threes[self.at]
        control = self.getControl(CARDS)
        control.reset()
        control.addItems([self.card(pick) for pick in three])
        for pick in three:
            if isinstance(pick, dict):
                self.shown_outside.add(quevemos.outside_key(pick))
            elif pick[0]:
                self.shown.add(pick[0])
        self.set("message", "")
        self.set("elsewhere", "true" if any(isinstance(pick, dict) for pick in three) else "")
        self.set("cards", "true")
        self.set("more", "")
        if first and self.focus() not in RAIL:
            self.setFocusId(CARDS)  # the list takes it as it shows (allowhiddenfocus)

    def more(self):
        """Otras tres: the next three, else the request asked again without what was shown."""
        if self.at + 1 < len(self.threes):
            self.at += 1
            self.show_three()
        elif self.request:
            self.round += 1
            self.ask(self.request, self.round)

    def card(self, pick):
        """A card: (title key, the server's item) or a title of the user's services (searchservices' entry)."""
        reason = self.answer.reasons if self.answer else {}
        if isinstance(pick, dict):
            return self.outside_card(pick, reason.get(searchservices.key_of(pick)) or "")
        item = pick[1]
        card = present.card(item, self.card_texts, self.image_url)
        entry = xbmcgui.ListItem(card.title, offscreen=True)
        backdrops = item.get("BackdropImageTags") or []
        if backdrops:  # the backdrop, with the logo or the name over it
            art = {"picture": self.image_url(item["Id"], "Backdrop", backdrops[0], index=0, **quevemos.PICTURE)}
            mode = "logo" if card.art.get("cardlogo") else "text"
        else:  # the server's landscape art, which may carry its title
            art = {"picture": card.art.get("landscape") or ""}
            mode = "none" if card.title_mode == "none" else card.title_mode
        if card.art.get("cardlogo"):
            art["cardlogo"] = card.art["cardlogo"]
        entry.setArt(art)
        entry.setProperties({"id": card.item_id, "kind": card.kind, "titlemode": mode, "meta": card.meta,
                             "reason": fit.clamp(reason.get(card.item_id) or "", *ai.COUPLE_REASON)[0],
                             "menu": menu.describe(item, self.card_texts)})
        return entry

    def outside_card(self, found, reason):
        """A title of the user's services: TMDb's backdrop (its poster without one) with its service's official logo
        (SourceMark), its line naming the service; OK opens the dialog of a title from elsewhere."""
        key = searchservices.key_of(found)
        entry = xbmcgui.ListItem(found.get("title") or "", offscreen=True)
        picture = (tmdb.image_url(found.get("backdrop"), quevemos.TMDB_BACKDROP) if found.get("backdrop")
                   else tmdb.image_url(found.get("poster"), searchservices.POSTER))
        entry.setArt({"picture": picture})
        texts = self.card_texts
        kind = texts.show if found["kind"] == "Series" else texts.movie
        entry.setProperties({
            "id": key, "kind": "elsewhere", "type": found["kind"], "tmdb": found["tmdb"],
            "year": str(found.get("year") or ""), "posterpath": found.get("poster") or "", "titlemode": "text",
            "source": "service",
            "logo": providers.mark_url(found.get("logo") or "", xbmcvfs.translatePath(searchwindow.MARKS)),
            "meta": texts.separator.join([kind, searchservices.caption(found.get("year"), self.service_texts,
                                                                       found.get("service") or "")]),
            "reason": fit.clamp(reason, *ai.COUPLE_REASON)[0]})
        return entry

    def open(self):
        """A card's page in the video window (Back comes here, to the same three), or the dialog of a title of the
        user's services, over the window."""
        item = self.getControl(CARDS).getSelectedItem()
        if item is None or not item.getProperty("id"):
            return
        if item.getProperty("kind") == "elsewhere":
            searchwindow.SearchWindow.open_outside(item)
            return
        address = "plugin://{}/?{}".format(PLUGIN, urllib.parse.urlencode(
            {"page": "item", "id": item.getProperty("id"), "kind": item.getProperty("kind"), "t": searchwindow.unique()}))
        xbmc.executebuiltin("ActivateWindow(Videos,{},return)".format(address))


def still_open():
    """The id of a ¿Qué vemos? window still open (under a page opened from it), or None."""
    window_id = HOME.getProperty(WINDOW)
    if not window_id.isdigit():
        return None
    if not nolock.window_exists(window_id):
        HOME.clearProperty(WINDOW)  # left by a script that ended abruptly
        return None
    return int(window_id)


def strings_of(addon):
    found = {string_id: addon.getLocalizedString(string_id)
             for string_id in (ASKING, THINKING, THINKING_MORE, NOTHING, NO_KEY, searchwindow.AI_FAILED)
             + tuple(WHY.values())}
    found["quoted"] = addon.getLocalizedString(31145) or "“{request}”"
    return found


def run():
    """¿Qué vemos? from Inicio: a window still open comes back as it was, else a new one opens and lives here until
    Home is active."""
    existing = still_open()
    if existing:
        xbmc.executebuiltin("ActivateWindow({})".format(existing))
        return
    addon = xbmcaddon.Addon(PLUGIN)
    api = searchwindow.client(addon)
    if api is None:
        log("no server login yet", xbmc.LOGWARNING)
        return
    finder = searchwindow.Finder(api, addon.getSetting("tmdb_key").strip())  # hidden libraries, TMDb, the services
    threading.Thread(target=finder.services.load, name="kodyfin-services", daemon=True).start()
    picker = Picker(api, finder.hidden, finder.tmdb_key, finder.services)
    picker.prepare()  # the pool, read while they say what they feel like
    window = None
    try:
        window = QueVemosWindow(XML, addon.getAddonInfo("path"), "default", "1080i")
        window.start(picker, searchwindow.localised(present.Texts(), searchwindow.CARD_TEXT_IDS, addon),
                     searchwindow.localised(searchservices.Texts(), searchwindow.SERVICE_TEXT_IDS, addon),
                     strings_of(addon))
        window.show()
        monitor = xbmc.Monitor()
        while not monitor.abortRequested():
            xbmc.sleep(searchwindow.TICK)  # the window's callbacks run in here
            if not window.tick():
                break
    except Exception:
        log(searchwindow.failure(), xbmc.LOGERROR)
    finally:
        finder.close()
        del window  # Kodi deletes a window that is not on show without touching the screen
        HOME.clearProperty(WINDOW)
        log("closed")
