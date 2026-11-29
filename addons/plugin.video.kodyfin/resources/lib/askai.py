"""Dime qué te apetece (mockups 102 to 104): Buscar's AI mode, the work outside the window.

The mode is offered with a Gemini key and Ajustes' switch on (available()). As it opens, Asker builds
the pool in a thread (kodyfin.ai.Pool: the server index's titles kodyfin shows, less what the daily
pass says was begun or disliked), so it is ready by the time the request is typed or said. Each
question is one request in a thread of its own, which the window polls between its callbacks
(searchwindow.py's tick): the wish read locally, the candidates, for a short one the runtimes of the
likeliest from the server, Gemini, then the posters of what it chose in one request to the server.
A newer question makes an older answer go unseen (its generation).

Nothing but the request and the titles' title, year, genres and type goes to Google (kodyfin.ai).
The log says counts and times, never the request or a title.
"""

import threading
import time

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import ai, discovery, rows, serverindex

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
AI_PATH = PROFILE + ai.FILENAME  # the service's daily pass: the history sample, what was begun
INDEX_PATH = PROFILE + serverindex.FILENAME

# What came of a question: found (posters to show), none (Gemini chose nothing), or why there is no
# answer, as kodyfin.ai.AiError says it (key, quota, busy, network...)
FOUND, NONE = "found", "none"


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-ai: " + message, level)


def available(addon=None):
    """(key, model) when the mode is offered (a key, the switch on), else None. A fresh Addon: Ajustes
    or the setup wizard may have changed them since the window opened."""
    addon = addon or xbmcaddon.Addon(PLUGIN)
    key = addon.getSetting("gemini_key").strip()
    try:
        on = addon.getSettingBool("ai_on")
    except (RuntimeError, TypeError):
        on = True
    return (key, addon.getSetting("gemini_model").strip()) if key and on else None


class Asker(object):
    """The mode's work for one Buscar window: prepare() as the mode opens, ask(request) on Preguntar,
    answer() between callbacks. Holds no reference to the window."""

    def __init__(self, api, hidden_of):
        self.api = api
        self.hidden_of = hidden_of  # () -> the ids of the libraries kodyfin never shows
        self.pool, self.history = None, []
        self._pool_ready = threading.Event()
        self._lock = threading.Lock()
        self._generation = 0
        self._answer = None  # (generation, state, items, reasons, seconds)
        self._preparing = False

    def prepare(self):
        """Build the pool in a thread, once."""
        with self._lock:
            if self._preparing:
                return
            self._preparing = True
        threading.Thread(target=self._build, name="kodyfin-ai-pool", daemon=True).start()

    def _build(self):
        started = time.monotonic()
        try:
            data = ai.read(xbmcvfs.translatePath(AI_PATH)) or {}
            given = data.get("input") or {}
            index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH), self.api)
            if not index:
                log("no server index yet: the mode waits for the service's", xbmc.LOGWARNING)
                return
            try:
                views = self.api.views()
                hidden, skipped = set(self.hidden_of()), rows.discovery_skip_ids(views)
                catalog = discovery.Catalog(index.catalog(), hidden, skipped)
            finally:
                index.close()
            self.pool = ai.Pool(catalog, given.get("started") or (), given.get("disliked") or (),
                                given.get("profile") or {}, hidden, skipped)
            self.history = given.get("history") or []
            log("pool: {} titles in {:.2f} s".format(len(self.pool.keys), time.monotonic() - started))
        except Exception as error:  # the mode then says it could not answer
            log("pool: {}".format(error), xbmc.LOGWARNING)
        finally:
            self._pool_ready.set()

    def ask(self, request, key, model):
        """One question, in a thread. Returns its generation."""
        with self._lock:
            self._generation += 1
            generation = self._generation
            self._answer = None
        threading.Thread(target=self._ask, args=(generation, request, key, model), name="kodyfin-ai-ask",
                         daemon=True).start()
        return generation

    def answer(self):
        """(generation, state, items, reasons) of the newest question once it is answered, else None.
        items: the server's items in Gemini's order; reasons: {item id: reason}."""
        with self._lock:
            answer = self._answer
            if answer and answer[0] == self._generation:
                return answer
        return None

    def _settle(self, generation, state, items=(), reasons=None):
        with self._lock:
            if generation == self._generation:
                self._answer = (generation, state, list(items), reasons or {})

    def _ask(self, generation, request, key, model):
        started = time.monotonic()
        self.prepare()
        self._pool_ready.wait(30)
        if not self.pool:
            self._settle(generation, ai.ANSWER)
            return
        pool = self.pool
        wish = pool.wish(request)
        keys = pool.candidates(wish, ai.SHORT_POOL if wish.short else ai.ASK_CANDIDATES)
        try:
            if wish.short:
                keys = pool.short(keys, self.api)
        except Exception as error:  # the runtimes are a refinement: without them, the likeliest
            log("runtimes: {}".format(error), xbmc.LOGWARNING)
            keys = keys[:ai.ASK_CANDIDATES]
        candidates = pool.entries(keys, wish)
        picked = time.monotonic()
        client = ai.Client(key, model, timeout=ai.ASK_TIMEOUT)
        try:
            found, answer = ai.ask(client, request, self.history, candidates)
        except ai.AiError as error:
            log("no answer ({}): {}".format(error.kind, error), xbmc.LOGWARNING)
            self._settle(generation, error.kind)
            return
        finally:
            client.close()
        if not found:
            log("nothing chosen of {} candidates in {:.1f} s".format(len(candidates), time.monotonic() - started))
            self._settle(generation, NONE)
            return
        ids = [pick["id"] for pick in found]
        try:
            items = discovery.in_order(self.api.items(ids), ids)
        except Exception as error:
            log("posters: {}".format(error), xbmc.LOGWARNING)
            self._settle(generation, ai.NETWORK)
            return
        log("{} chosen of {} candidates; {:.1f} s ({:.1f} s locally, Gemini {:.1f} s, {} tokens in, {} out)".format(
            len(items), len(candidates), time.monotonic() - started, picked - started,
            answer.seconds if answer else 0, answer.usage.get("prompt") if answer else 0,
            answer.usage.get("output") if answer else 0))
        self._settle(generation, FOUND, items, {pick["id"]: pick["reason"] for pick in found})
