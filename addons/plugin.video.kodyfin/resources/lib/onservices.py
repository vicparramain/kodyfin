"""Buscar's titles of the user's services (boards L39 and L39b; kodyfin.searchservices): the work around
them that needs Kodi, for one Buscar window, shared by its searches and its AI row's work, in their threads.

- Mis servicios as the plugin keeps it (load, as the window opens: Ajustes may have changed it), with the
  TV's apps and TMDb's logos as the cache of where to watch has them (kodyfin.providers);
- what the server has, by TMDb id in any library (the server index: server_has), as a title the server
  has is never one of theirs;
- what was put aside (No me interesa, Ya la he visto: kodyfin.dismissed) or watched (the Trakt account's
  history as the service noted it: kodyfin.outside.trakt_titles), read again when their files change;
- where to watch each title (offers): kodyfin.providers' cache while a week old, else TMDb, AT_ONCE at once
  and a connection each, what was learnt written to the cache in one go;
- TMDb's search for a term (search), kept by plain term for the window's life: the AI row's check for a
  known title reads it too (searched), so the same query is not asked twice.

The log says counts and times, never a query or a title.
"""

import collections
import os
import threading
import time

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import jobs, providers, searchservices, serverindex, tmdb

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
WATCH = PROFILE + providers.FILENAME
DISMISSED = PROFILE + "dismissed.json"  # kodyfin.dismissed.FILENAME
INDEX = PROFILE + serverindex.FILENAME
SEARCHES = 30  # TMDb's answers kept, by term
# Pages of discover a kind for a request, asked at once, and again the next ones for a kind they leave short:
# a big server has most of what is popular (on the PC's, 68 of the 80 comedies on three services)
DISCOVER_PAGES, DISCOVER_ROUNDS = 2, 2
SHOWN_WAIT = 20  # s the requests of where to watch wait at most for the library's rows (a server that never
# answers): the search they were for is long gone by then
# s from a search going out before TMDb is asked where to watch its titles: a word typed on the remote, a key
# every half second or so, sends a search at every pause, and only the term the user stops at is worth some
# eight answers to read (some 100 KB each for a popular film) on the TV's CPU while keys come
SETTLE = 0.8


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-search: " + message, level)


def changed_at(path):
    try:
        return os.path.getmtime(path)
    except OSError:
        return None


def always():
    return True


class Services(object):
    """api: the Jellyfin client (the server index's owner); clients: a kodyfin.search.Pool of tmdb.Client,
    one per thread at a time. Holds no reference to the window."""

    def __init__(self, api, clients):
        self.api, self.clients = api, clients
        self.services, self.rent_buy, self.logos = frozenset(), False, None
        self._lock = threading.Lock()
        self._cache, self._cache_at = None, None
        self._aside, self._aside_at = frozenset(), None
        self._searches = collections.OrderedDict()

    # ----- Mis servicios ----------------------------------------------------------------------

    def load(self):
        """Mis servicios as the plugin has it now: True when there is any to search."""
        try:
            addon = xbmcaddon.Addon(PLUGIN)
            cache = self.cache()
            self.services = providers.chosen(providers.parse_choices(addon.getSetting("services")),
                                             providers.installed_of(cache))
            try:
                self.rent_buy = addon.getSettingBool("rent_buy")
            except (RuntimeError, TypeError):
                self.rent_buy = False
            self.logos = providers.logos_of(cache)
        except Exception as error:  # Buscar goes on with the library alone
            log("my services: {!r}".format(error), xbmc.LOGWARNING)
            self.services = frozenset()
        return self.active()

    def active(self):
        return bool(self.services) and self.clients is not None

    def cache(self):
        """kodyfin.providers' cache, read again when its file changed."""
        path = xbmcvfs.translatePath(WATCH)
        stamp = changed_at(path)
        with self._lock:
            if self._cache is None or stamp != self._cache_at:
                self._cache, self._cache_at = providers.load(path), stamp
            return self._cache

    def put_aside(self):
        """The title keys never shown: put aside from an outside card's menu, or watched (Trakt). Their
        modules load here, in a search's thread: Buscar opens without them."""
        from kodyfin import dismissed, outside, trakt
        folder = xbmcvfs.translatePath(trakt.FOLDER)
        paths = (xbmcvfs.translatePath(DISMISSED), os.path.join(folder, outside.TRAKT_TITLES))
        stamps = tuple(changed_at(path) for path in paths)
        with self._lock:
            if stamps != self._aside_at:
                self._aside = frozenset(dismissed.keys(paths[0]) | outside.trakt_titles(folder))
                self._aside_at = stamps
            return self._aside

    def server_has(self, pairs):
        """The (kind, TMDb id) of pairs the server has, in any library; None without a whole index, as what
        the server has is then not known."""
        index = serverindex.open_ready(xbmcvfs.translatePath(INDEX), self.api)
        if index is None:
            return None
        try:
            return set(index.tmdb_titles(pairs))
        except Exception as error:  # sqlite3's: a broken index shows none of the user's services
            log("server index: {!r}".format(error), xbmc.LOGWARNING)
            return None
        finally:
            index.close()

    # ----- TMDb -------------------------------------------------------------------------------

    def search(self, term):
        """TMDb's search for term (tmdb.Client.search_cards), asked once a window."""
        plain = searchservices.plain(term)
        found = self.searched(term)
        if found is not None:
            return found
        with self.clients.use() as client:
            found = client.search_cards(term)
        with self._lock:
            self._searches[plain] = found
            while len(self._searches) > SEARCHES:
                self._searches.popitem(last=False)
        return found

    def searched(self, term):
        """TMDb's answer for term when this window asked it already, else None."""
        with self._lock:
            return self._searches.get(searchservices.plain(term))

    def offers(self, refs, current=always):
        """{(kind, TMDb id): [Offer]} of refs: the cache's while a week old, the rest asked of TMDb (once
        current() still holds), AT_ONCE at once; one TMDb does not answer is left out."""
        cache = self.cache()
        known, asking = {}, []
        for ref in refs:
            found = providers.known(cache, providers.key(*ref))
            if found is None:
                asking.append(ref)
            else:
                known[ref] = found
        if not asking or not current():
            return known

        def ask(ref):
            try:
                with self.clients.use() as client:
                    return providers.offers(client.watch_providers(*ref))
            except (tmdb.TmdbError, ValueError) as error:
                log("where to watch: {}".format(error), xbmc.LOGWARNING)
                return None
        learnt = {}
        for ref, found in zip(asking, jobs.each(ask, asking, at_once=searchservices.AT_ONCE)):
            if found is None:
                continue
            known[ref] = found
            title_key = providers.key(*ref)
            # What Mi lista's hero shows of it, should the cache have it, stays
            learnt[title_key] = providers.entry(found, ((cache.get("titles") or {}).get(title_key) or {}).get("about"))
        if learnt:
            path = xbmcvfs.translatePath(WATCH)
            try:
                data = providers.merge(path, learnt)
                with self._lock:
                    self._cache, self._cache_at = data, changed_at(path)
            except OSError as error:
                log("where to watch: {}".format(error), xbmc.LOGWARNING)
        return known

    # ----- Películas and Series ---------------------------------------------------------------

    def find(self, term, current=always, shown=None):
        """The titles of the user's services for a typed term, as entries in TMDb's order (Películas' and
        Series' after the library's: kodyfin.searchservices). current(): whether the search is still the
        one on show, else nothing more is asked; shown: an Event set once the library's rows show, which
        what TMDb is asked of where to watch waits for, so it never slows them, and SETTLE seconds from
        the search going out, so a term typed on the way to another asks nothing (the cache's answers
        come at once)."""
        if not self.active() or not searchservices.wants(term):
            return []
        started = time.monotonic()
        results = self.search(term)
        if not current():
            return []
        server = self.server_has([(result["kind"], result["id"]) for result in results])
        if server is None:
            return []
        found = searchservices.candidates(results, time.strftime("%Y-%m-%d"), server, self.put_aside())
        if not found:
            return []
        refs = [(result["kind"], result["id"]) for result in found]
        cache = self.cache()
        unknown = sum(1 for ref in refs if providers.known(cache, providers.key(*ref)) is None)
        if shown is not None and unknown:
            until, settled = time.monotonic() + SHOWN_WAIT, started + SETTLE
            while not (shown.is_set() and time.monotonic() >= settled):
                if not current() or time.monotonic() > until:
                    return []
                time.sleep(0.05)
            if not current():
                return []
        offers = self.offers(refs, current)
        entries = searchservices.checked(found, offers, self.services, self.rent_buy, self.logos)
        log("my services: {} of {} titles, {} asked, in {:.0f} ms".format(
            len(entries), len(found), unknown, (time.monotonic() - started) * 1000), xbmc.LOGDEBUG)
        return entries

    # ----- the AI row -------------------------------------------------------------------------

    def ai_candidates(self, wish, catalog, text=""):
        """The user's services' titles a request may get, for Gemini's candidates after the library's
        (kodyfin.searchservices.ai_candidates): first the titles of TMDb's search for the request's own words
        (searchservices.request_words: "verano" of "algo de verano para reír") that one of the user's services
        offers, AI_WORD_TITLES checked at most; then discover's by what the request was read as (wish), for
        the kinds it admits, DISCOVER_PAGES pages each, all at once with the words' searches, and the next
        pages of a kind the server has too many of to leave its share, DISCOVER_ROUNDS times at most. Each
        with its premise: TMDb's overview in Spanish, else in English (english). [] without services, for a
        short request or when TMDb or the server index cannot say."""
        if not self.active():
            return []
        like = catalog.titles.get(wish.like) if wish.like else None
        plan = searchservices.discover_plan(wish, like)
        if not plan:
            return []
        kinds = providers.KINDS if self.rent_buy else tuple(kind for kind in providers.KINDS if kind not in providers.STORE)
        ids = []
        for entry in providers.SERVICES:
            if entry.key in self.services:
                ids += [provider for provider in providers.discover_ids(entry, self.rent_buy) if provider not in ids]
        if not ids:
            return []
        words = searchservices.request_words(text, wish)
        searching = jobs.Job(self.word_titles, words) if words else None

        def one(task):
            step, page = task
            try:
                with self.clients.use() as client:
                    return client.discover_cards(step.kind, ids, kinds, step.genres, step.years, step.countries,
                                                 min_votes=searchservices.AI_MIN_VOTES,
                                                 min_rating=searchservices.AI_MIN_RATING, page=page)[0]
            except (tmdb.TmdbError, ValueError) as error:
                log("my services' titles: {}".format(error), xbmc.LOGWARNING)
                return []
        today, put_aside = time.strftime("%Y-%m-%d"), self.put_aside()
        share = searchservices.AI_CANDIDATES // len(plan)
        answers, server, short = [[] for _ in plan], set(), list(range(len(plan)))
        for round_ in range(DISCOVER_ROUNDS):
            first = round_ * DISCOVER_PAGES + 1
            tasks = [(place, page) for place in short for page in range(first, first + DISCOVER_PAGES)]
            pages = jobs.each(lambda task: one((plan[task[0]], task[1])), tasks, at_once=len(tasks))
            for (place, _), page in zip(tasks, pages):
                answers[place] += page
            found = self.server_has([(card["kind"], card["id"]) for answer in answers for card in answer])
            if found is None:
                return []
            server |= found
            # A kind short of its share asks its next pages, unless TMDb has no more (a page came short)
            short = [place for place in short if all(len(page) >= 20 for (at, _), page in zip(tasks, pages)
                                                     if at == place)
                     and len(searchservices.picked([answers[place]], today, server, put_aside)) < share]
            if not short:
                break
        named = []
        if searching is not None:
            cards = searching.result()  # never raises: a word TMDb does not answer for has none
            found = self.server_has([(card["kind"], card["id"]) for answer in cards for card in answer])
            if found is not None:
                server |= found
                titles = searchservices.picked(cards, today, server, put_aside, searchservices.AI_WORD_TITLES)
                offers = self.offers([(card["kind"], card["id"]) for card in titles])
                named = [card for card in titles if providers.mine(offers.get((card["kind"], card["id"])) or [],
                                                                   self.services, self.rent_buy)]
        entries = searchservices.ai_candidates(answers, today, server, put_aside, named=named)
        self.english(entries)
        log("my services' titles for a request: {} named for its words (of {} words), {} in all".format(
            len(named), len(words), len(entries)), xbmc.LOGDEBUG)
        return entries

    def word_titles(self, words):
        """TMDb's search for each of a request's words ([[card]], kept for the window's life as a typed term's):
        none for a word TMDb does not answer for."""
        out = []
        for word in words:
            try:
                out.append(self.search(word))
            except (tmdb.TmdbError, ValueError) as error:
                log("my services' titles: {}".format(error), xbmc.LOGWARNING)
                out.append([])
        return out

    def english(self, entries):
        """The premise of the entries TMDb has no Spanish overview of, from its English one (tmdb.Client.overview),
        AT_ONCE at once; one with neither goes without."""
        missing = [entry for entry in entries if not entry.get("premise")]
        if not missing:
            return

        def ask(entry):
            try:
                with self.clients.use() as client:
                    return client.overview(entry["kind"], entry["tmdb"])
            except (tmdb.TmdbError, ValueError) as error:
                log("my services' titles: {}".format(error), xbmc.LOGWARNING)
                return ""
        for entry, overview in zip(missing, jobs.each(ask, missing, at_once=searchservices.AT_ONCE)):
            entry["premise"] = searchservices.premise(overview)

    def checked(self, found):
        """found (the AI's picks of the user's services' titles) as entries, those one of the user's
        services offers, where to watch each asked as for the rows."""
        if not found:
            return []
        offers = self.offers([(entry["kind"], entry["tmdb"]) for entry in found])
        return searchservices.checked(found, offers, self.services, self.rent_buy, self.logos)
