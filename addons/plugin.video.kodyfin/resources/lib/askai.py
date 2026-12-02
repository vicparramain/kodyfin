"""Buscar's AI row (mockups 113 and 114): the work outside the window.

There is one search. When the query on show reads as a request (kodyfin.aisearch.wants_ai) and has
settled, the window hands it to the Asker, which works in a thread of its own and is polled from the
window's tick (searchwindow.py):
- the pool, read once per window in a thread when a query first has two words: the server index's
  titles kodyfin shows, less what the daily pass says was begun or disliked, with their cards and the
  index's titles by name and by IMDb id. The service's daily pass prepares it (kodyfin.searchpool: a
  file read in some 15 ms on the PC); without a file that serves (none yet, another server or user,
  other hidden libraries, a week old) it is built here as before (kodyfin.ai.Pool: 6 s on the TV);
- a title of the index, or one TMDb knows well, stays local (aisearch.known_title, famous_title):
  nothing goes to Google. TMDb is asked while the candidates are worked out;
- then one request to Gemini (kodyfin.ai.ask): the request's words, the history sample and the
  candidates read locally from the request (as Dime qué te apetece did);
- for a title it recognised, TMDb and the server index say whether it is available
  (aisearch.resolve), while the posters of what it chose come from the server in one request.
- with the user's services (Mis servicios, onservices.py: boards L39 and L39b), TMDb's search for the
  request's own words ("verano") and its discover on their plans by what the request was read as give up
  to twenty titles the server lacks, asked while the candidates are worked out and sent after the
  library's with their premise (kodyfin.searchservices.ai_candidates, as kodyfin.ai.outside_entry sends
  them), for Gemini to choose apart («servicios», kodyfin.ai.ASK_THEIRS at most: among 150 of the server's
  it chose none of theirs); those it picks are checked against where to watch them, as Buscar's rows check
  theirs, and follow the server's picks in the row, each with its reason.
- the household's history goes with the series it is in the middle of (Seguir viendo's kept cards, read as
  Gemini is asked), and a request leaves out what the household watched or put aside as far as Kodyfin knows
  now (the Trakt account's titles and the dismissed ones, the series under way; the posters' request drops
  what was begun since the pool was made);
- Más ideas, the row's last card (searchwindow.py), asks once more for the same request without the titles
  the row shows (more()): one request, its answer added to the row.
One request is in flight at most: a newer one waits for it, and the older answer is kept for when
the same query comes back (answers are cached by plain query) but not shown.

Nothing but the request, the titles' title, year, genres and type and their cards (the runtime,
seasons and episodes, the rating, the country and the premise: aisearch.cards; of the user's services'
titles their TMDb rating and premise, the user's choice of 1 December 2026) goes to Google; TMDb gets the
query (as for Personas), the request's own words, the title Gemini named and what discover is asked
(genres, years, countries and the user's services). The log says counts and times, never a query or a
title.
"""

import json
import threading
import time
from collections import namedtuple

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import ai, aisearch, discovery, jobs, rows, searchpool, searchservices, serverindex, tmdb

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
AI_PATH = PROFILE + ai.FILENAME  # the service's daily pass: the history sample, what was begun
INDEX_PATH = PROFILE + serverindex.FILENAME
SEARCH_PATH = PROFILE + searchpool.FILENAME  # the pool, prepared by the service's daily pass
CONTINUE_PATH = PROFILE + "pages/continue.json"  # Seguir viendo's cards, as the row last listed them
ROUND = "\n#"  # a request asked again for more ideas: its text as the answers are kept, never sent

# What came of a query: found (something to show), none (Gemini chose nothing and recognised nothing),
# local (a title, kept from Gemini), or why there is no answer, as kodyfin.ai.AiError says it (key,
# quota, busy, network...)
FOUND, NONE, LOCAL = "found", "none", "local"
# Where a query is: its titles checked first, then Gemini asked (the row's placeholders show only then)
CHECKING, ASKING = "checking", "asking"
# Errors kept for the window's life: asking again would only meet them again
LASTING = (ai.KEY, ai.QUOTA, ai.REGION, ai.MODEL)
TMDB_TIMEOUT = 4

# state: FOUND, NONE, LOCAL or an error's kind; items: the server's items Gemini chose (the mood's,
# or those like the title recognised), in its order; reasons: {item id, or a title of the user's services'
# key: reason}; outcome: aisearch.Outcome; found: [(title key, the server's item)] of the titles recognised
# and available, in order; outside: the titles of the user's services it chose that one of them offers
# (kodyfin.searchservices.checked's entries), after the server's items
Answer = namedtuple("Answer", "state items reasons outcome found outside", defaults=((),))


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-ai: " + message, level)


def available(addon=None):
    """(key, model) when Gemini may be asked (a key, the switch on), else None. A fresh Addon: Ajustes
    or the setup wizard may have changed them since the window opened."""
    addon = addon or xbmcaddon.Addon(PLUGIN)
    key = addon.getSetting("gemini_key").strip()
    try:
        on = addon.getSettingBool("ai_on")
    except (RuntimeError, TypeError):
        on = True
    return (key, addon.getSetting("gemini_model").strip()) if key and on else None


def answer_of(state):
    return Answer(state, [], {}, aisearch.Outcome(aisearch.MOOD, [], [], []), [])


class Asker(object):
    """The AI row's work for one Buscar window: prepare() once a query has two words, ask(text, key,
    model) when it has settled, state(text) between callbacks. Holds no reference to the window."""

    def __init__(self, api, hidden_of, tmdb_key="", services=None, load_pool=None):
        self.api = api
        self.hidden_of = hidden_of  # () -> the ids of the libraries kodyfin never shows
        self.tmdb_key = (tmdb_key or "").strip()
        self.services = services  # onservices.Services of the window, or None
        # () -> (the day's pool, why not) as the window reads it once for its suggestions too; else read here
        self.load_pool = load_pool
        self.pool, self.history, self.names, self.imdb_keys = None, [], [], {}
        self.hidden, self.skipped = set(), set()
        self.cache = aisearch.Cache()
        self._passing = {}  # plain query: an answer said once and not kept (Gemini busy, no network)
        self._pool_ready = threading.Event()
        self._lock = threading.Lock()
        self._preparing = False
        self._running = None  # the plain query of the request in flight, and its stage
        self._stage = None
        self._pending = None  # (text, key, model) of the newest request waiting for it
        self._shown = {}  # plain text of a Más ideas round: (title keys, the user's services' keys) shown

    # ----- the pool -------------------------------------------------------------------------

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
            why = self._load()
            if not why:
                log("pool: {} titles, prepared; read in {:.2f} s".format(len(self.pool.pooled),
                                                                         time.monotonic() - started))
                return
            data = ai.read(xbmcvfs.translatePath(AI_PATH)) or {}
            given = data.get("input") or {}
            index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH), self.api)
            if not index:
                log("no server index yet: the AI row waits for the service's", xbmc.LOGWARNING)
                return
            try:
                views = self.api.views()
                self.hidden, self.skipped = set(self.hidden_of()), rows.discovery_skip_ids(views)
                catalog = discovery.Catalog(index.catalog(), self.hidden, self.skipped)
                self.imdb_keys = index.imdb_keys()
            finally:
                index.close()
            self.pool = ai.Pool(catalog, given.get("started") or (), given.get("disliked") or (),
                                given.get("profile") or {}, self.hidden, self.skipped)
            self.names = aisearch.title_names(title.name for title in catalog.titles.values() if title.visible)
            self.history = given.get("history") or []
            log("pool: {} titles, built in {:.2f} s (prepared: {})".format(len(self.pool.keys),
                                                                            time.monotonic() - started, why))
        except Exception as error:  # the row then says nothing; plain search goes on
            log("pool: {}".format(error), xbmc.LOGWARNING)
        finally:
            self._pool_ready.set()

    def _load(self):
        """The pool the service prepared today (kodyfin.searchpool): "" when it serves, else why not."""
        try:
            hidden = set(self.hidden_of())
            if self.load_pool is not None:
                pool, why = self.load_pool()
            else:
                pool, why = searchpool.load(xbmcvfs.translatePath(SEARCH_PATH), serverindex.fingerprint(self.api),
                                            hidden)
        except Exception as error:  # a file that does not read: the pool is built here
            return "unreadable: {!r}".format(error)
        if pool is not None:
            self.hidden, self.skipped = hidden, pool.skipped
            self.pool, self.history, self.names, self.imdb_keys = pool, pool.history, pool.lookup(), pool.imdb_keys()
        return why

    # ----- the requests -----------------------------------------------------------------------

    def ask(self, text, key, model):
        """Ask for text, in a thread: at once when none is in flight, else once it is done (the newest
        waiting request replaces an older one). Nothing when the answer is known already."""
        plain = ai.plain(text)
        with self._lock:
            if self.cache.get(text) is not None or self._running == plain:
                return
            if self._running is not None:
                self._pending = (text, key, model)
                return
            self._running, self._stage = plain, CHECKING
        self.prepare()
        threading.Thread(target=self._run, args=(text, key, model), name="kodyfin-ai-ask", daemon=True).start()

    def more(self, request, round_, shown, shown_outside, key, model):
        """Más ideas: request asked once more (round_: 1, 2...) without the titles the row shows (shown: their
        title keys; shown_outside: the user's services' "Movie:603"). The text state() answers for."""
        text = request + ROUND + str(round_)
        with self._lock:
            self._shown[ai.plain(text)] = (set(shown), set(shown_outside))
        self.ask(text, key, model)
        return text

    def keys_of(self, items):
        """The title keys of the server's items a row shows (the pool's catalog), for more()."""
        group_of = self.pool.catalog.group_of if self.pool else {}
        return {group_of.get(item.get("Id")) for item in items} - {None}

    def state(self, text):
        """(stage, answer) for text: CHECKING or ASKING while its request is in flight, else None; its
        Answer once it has one, else None. An answer not kept (lasting False) is given once: the same
        query asks again later."""
        plain = ai.plain(text)
        with self._lock:
            stage = self._stage if self._running == plain else None
            passing = self._passing.pop(plain, None)
        return stage, self.cache.get(text) or passing

    def _settle(self, text, answer, lasting=True):
        with self._lock:
            if lasting:
                self.cache.put(text, answer)
            else:
                self._passing[ai.plain(text)] = answer
            self._running, self._stage = None, None
            pending, self._pending = self._pending, None
        if pending and self.cache.get(pending[0]) is None:
            self.ask(*pending)

    def _run(self, text, key, model):
        try:
            self._work(text, key, model)
        except Exception as error:  # the row says the AI did not answer; plain search goes on
            log("ask: {}".format(error), xbmc.LOGWARNING)
            self._settle(text, answer_of(ai.ANSWER), lasting=False)

    def _tmdb(self):
        return tmdb.Client(self.tmdb_key, timeout=TMDB_TIMEOUT) if self.tmdb_key else None

    def _famous(self, text):
        """Whether text is a title TMDb knows well: then it stays local. Without an answer from TMDb,
        only a query that opens as a request goes on. The window's search for the user's services asked
        TMDb the same already, most often: its answer serves."""
        searched = self.services.searched(text) if self.services is not None else None
        if searched is not None:
            return aisearch.famous_title(searched, text)
        client = self._tmdb()
        if client is None:
            return False
        try:
            return aisearch.famous_title(client.search_multi(text), text)
        except tmdb.TmdbError as error:
            log("titles on TMDb: {}".format(error), xbmc.LOGWARNING)
            return not aisearch.cues(text).opener
        finally:
            client.close()

    def _alike(self, pool, match, skip, count):
        """The server's items of the titles TMDb recommends with the one recognised (when Gemini gave too
        few like it): available ones, in TMDb's order, without a reason of their own. [] when TMDb has
        none or does not answer."""
        client = self._tmdb()
        if client is None or not match.tmdb:
            return []
        try:
            if match.guess.kind == "Movie":  # appended to the film, as Recomendado asks (one request)
                recommended = client.movie(match.tmdb, recommendations=True)[1]
            else:
                recommended = client.recommendations("Series", match.tmdb)
            keys = aisearch.alike_keys(pool.catalog, recommended, skip, count)
            ids = [pool.catalog.shown_copy(title_key, False, self.hidden, self.skipped) for title_key in keys]
            return discovery.in_order(self.api.items(ids), ids) if ids else []
        except Exception as error:  # the row keeps what Gemini gave
            log("TMDb's recommendations: {}".format(error), xbmc.LOGWARNING)
            return []
        finally:
            client.close()

    def _outside(self, wish, pool, text):
        """The user's services' titles for the request, for Gemini's candidates after the library's
        (onservices.Services.ai_candidates: those of its own words, then discover's); [] without them or when
        TMDb cannot say."""
        try:
            return self.services.ai_candidates(wish, pool.catalog, text)
        except Exception as error:  # the library's candidates go alone
            log("my services' titles: {!r}".format(error), xbmc.LOGWARNING)
            return []

    def _checked(self, found):
        """The user's services' titles Gemini picked that one of them offers (onservices.Services.checked)."""
        try:
            return self.services.checked(found)
        except Exception as error:  # the server's picks show alone
            log("where to watch: {!r}".format(error), xbmc.LOGWARNING)
            return []

    def _under_way(self, pool):
        """The title keys of the series the household is in the middle of (and films begun), from Seguir
        viendo's kept cards; none when the row has not listed yet."""
        try:
            with open(xbmcvfs.translatePath(CONTINUE_PATH), encoding="utf-8") as stored:
                items = (json.load(stored) or {}).get("items")
        except (OSError, ValueError, AttributeError):
            return []
        return aisearch.under_way(items, pool.catalog.group_of)

    def _work(self, text, key, model):
        started = time.monotonic()
        request = text.split(ROUND)[0]  # a Más ideas round asks for the same request
        with self._lock:
            shown, shown_outside = self._shown.get(ai.plain(text), (set(), set()))
        self._pool_ready.wait(30)
        pool = self.pool
        if not pool:
            self._settle(text, answer_of(ai.ANSWER), lasting=False)
            return
        if aisearch.known_title(request, self.names):  # a title of the index stays local
            log("a title: kept local ({:.2f} s)".format(time.monotonic() - started))
            self._settle(text, answer_of(LOCAL))
            return
        famous = jobs.Job(self._famous, request)  # TMDb answers while the candidates are worked out
        wish = aisearch.wish(pool, request)
        # ...and so does its discover on the user's services, for the candidates after the library's
        outside_job = (jobs.Job(self._outside, wish, pool, request) if self.services is not None
                       and self.services.active() else None)
        # What the household watched or put aside as far as Kodyfin knows now (the pool is the day's), the
        # series it is in the middle of, and for Más ideas what the row shows
        aside = self.services.put_aside() if self.services is not None else frozenset()
        under_way = self._under_way(pool)
        skip = aisearch.left_out(pool.catalog, aside, under_way, shown)
        limited = bool(wish.short or wish.minutes)  # "cortito", or a length ("de menos de una hora")
        keys = [key_ for key_ in pool.candidates(wish, (ai.SHORT_POOL if limited else ai.ASK_CANDIDATES) + len(skip))
                if key_ not in skip][:ai.SHORT_POOL if limited else ai.ASK_CANDIDATES]
        try:
            if limited:
                keys = pool.short(keys, self.api, wish.minutes, wish.short)
        except Exception as error:  # the runtimes are a refinement: without them, the likeliest
            log("runtimes: {}".format(error), xbmc.LOGWARNING)
            keys = keys[:ai.ASK_CANDIDATES]
        candidates = aisearch.cards(pool, keys, wish, self.api)  # each with its card, for its reason
        if famous.result():
            log("a title: kept local ({:.2f} s)".format(time.monotonic() - started))
            self._settle(text, answer_of(LOCAL))
            return
        # The user's services' titles after the library's: their title, year, type, genres and rating only
        outside = [ai.outside_entry(found) for found in (outside_job.result() if outside_job else [])
                   if searchservices.key_of(found) not in shown_outside]
        watching = []  # the series under way go with the history: their title, year, type and genres
        for title_key in under_way[:ai.WATCHING]:
            title = pool.catalog.titles.get(title_key)
            if title is not None:
                entry = ai.title_entry(title)
                entry.pop("key", None)
                watching.append(entry)
        candidates = candidates + outside
        with self._lock:
            self._stage = ASKING
        picked = time.monotonic()
        client = ai.Client(key, model, timeout=ai.ASK_TIMEOUT)
        try:
            reply = ai.ask(client, request, self.history, candidates, wish=wish, theirs=len(outside),
                           watching=watching)
        except ai.AiError as error:
            log("no answer ({}): {}".format(error.kind, error), xbmc.LOGWARNING)
            self._settle(text, answer_of(error.kind), lasting=error.kind in LASTING)
            return
        finally:
            client.close()
        asked = time.monotonic()
        # The server's picks come from the server; those of the user's services are checked against where
        # to watch them meanwhile (a title of theirs carries its card, never sent: kodyfin.ai.outside_entry)
        server_picks = [pick for pick in reply.picks if "card" not in pick["entry"]]
        outside_picks = [pick["entry"]["card"] for pick in reply.picks if "card" in pick["entry"]]
        ids = [pick["id"] for pick in server_picks]
        posters = jobs.Job(self.api.items, ids) if ids else None
        checking = jobs.Job(self._checked, outside_picks) if outside_picks else None
        matches = aisearch.resolve(reply.guesses, pool.catalog, self.imdb_keys,
                                   self._tmdb if self.tmdb_key else None) if reply.guesses else []
        result = aisearch.outcome(matches, reply.sure)
        recognised = set(result.found)
        # Titles like the one recognised (the likeliest, when Gemini is unsure and none is available):
        # TMDb's recommendations for it, asked meanwhile, go first, as Gemini chose its own among
        # candidates picked before it knew the title (weak on the PC); its picks follow. When it is unsure
        # and some are available, those are the answer: titles like one of them would be noise.
        wants_alike = result.kind in (aisearch.FOUND, aisearch.MISSING) or (result.kind == aisearch.UNSURE
                                                                             and not result.found)
        alike_job = jobs.Job(self._alike, pool, result.matches[0], recognised, aisearch.ALIKE) if wants_alike else None
        found_ids = [pool.catalog.shown_copy(title_key, False, self.hidden, self.skipped) for title_key in result.found]
        try:
            shown = {item.get("Id"): item for item in self.api.items(found_ids)} if found_ids else {}
            found = [(title_key, shown[item_id]) for title_key, item_id in zip(result.found, found_ids)
                     if item_id in shown]
            # less what was begun or watched since the pool was made
            items = discovery.still_unwatched(discovery.in_order(posters.result(), ids)) if posters else []
        except Exception as error:
            log("posters: {}".format(error), xbmc.LOGWARNING)
            self._settle(text, answer_of(ai.NETWORK), lasting=False)
            return
        keep = {pick["id"] for pick in server_picks if pick["entry"].get("key") not in recognised}
        items = [item for item in items if item.get("Id") in keep]
        others = checking.result()[:searchservices.AI_SHOWN] if checking is not None else []  # never raises
        if result.kind == aisearch.UNSURE and result.found:
            items, others = [], []
        elif alike_job is not None:
            alike = alike_job.result()  # never raises: no recommendations is []
            taken = {item.get("Id") for item in alike} | {pool.catalog.shown_copy(title_key, False, self.hidden,
                                                                                  self.skipped)
                                                          for title_key in recognised}
            same = {pool.catalog.group_of.get(item.get("Id")) for item in alike}
            items = (alike + [item for item in items if item.get("Id") not in taken
                              and pool.catalog.group_of.get(item.get("Id")) not in same])[:aisearch.ALIKE]
        state = FOUND if items or found or others or result.kind in (aisearch.MISSING, aisearch.UNSURE) else NONE
        # The row's titles (Gemini's choice among the candidates, or TMDb's titles like the one recognised
        # first, then the user's services' it chose) and the titles recognised that are available, above it
        log("{}: {} in the row and {} of the user's services ({} chosen of {} candidates, {} of theirs), {} "
            "recognised and available; {:.1f} s ({:.1f} s before Gemini, Gemini {:.1f} s, then {:.1f} s; {} tokens "
            "in, {} out)".format(
                result.kind, len(items), len(others), len(reply.picks), len(candidates), len(outside), len(found),
                time.monotonic() - started, picked - started, reply.answer.seconds, time.monotonic() - asked,
                reply.answer.usage.get("prompt"), reply.answer.usage.get("output")))
        self._settle(text, Answer(state, items, {pick["id"]: pick["reason"] for pick in reply.picks}, result, found,
                                  others))
