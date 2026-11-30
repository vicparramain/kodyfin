"""Spanish subtitles translated by Gemini while a title plays (kodyfin.aisubs).

- Offered: once the item is described (its media sources) and Kodi lists its streams, when no
  full Spanish subtitles are there and the server has a text track in another language
  (kodyfin.aisubs.source_track). A track of only the signs on screen, not flagged forced, does not
  count as Spanish: a lone unflagged Spanish text track is read in the background to know (check),
  when that can change the outcome (a Gemini key, the audio in another language, something to
  translate). The Audio y subtítulos panel then shows "Español · traducidos con IA"
  (kodyfin.np.ai, its line kodyfin.np.ainote, checked with kodyfin.np.aion).
- Started by a pick of that row, or by itself as the file starts: the auto_subtitles rule wanted
  Spanish subtitles (the audio is in another language), and ai_subtitles is on (Ajustes ›
  Reproducción, "Traducir con IA si faltan").
- A worker thread per playback reads the source track (kodyfin.subtitletext.first_full: the first
  full one in kodyfin.aisubs.source_order, kept in the plugin's profile), loads what was translated
  before (service.kodyfin's profile, aisubs/), then asks Gemini run by run ahead of playback, paced
  for the free tier (kodyfin.aisubs.Pacer). It never touches the player.
- The service's loop gives Kodi the growing SRT with xbmc.Player().setSubtitles in a quiet moment,
  no cue on screen (kodyfin.aisubs.reload), by turns from two paths (kodyfin.aisubs.SLOTS): Kodi
  reads a subtitle file as it opens its track, and the path of the track on show opens nothing.
  Only while that track is the one shown: a load selects it, and the user's other choice must stand.
- Gemini slow, busy or out of quota: the subtitles stop where the translation reached and the
  panel's line says why. Nothing waits for Gemini but the worker.

Logged: counts, tokens and times; never a line of text or a title.
"""

import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import ai, aisubs, subtitletext, tracks

PLUGIN = "plugin.video.kodyfin"
# The source tracks' cues, shared with the plugin (kodyfin.subtitletext.FOLDER)
SUBTITLES = "special://profile/addon_data/{}/{}/".format(PLUGIN, subtitletext.FOLDER)
TRANSLATIONS = "special://profile/addon_data/service.kodyfin/{}/".format(aisubs.FOLDER)
SETTING = "ai_subtitles"  # service.kodyfin's switch: the translation starts by itself
OURS_GRACE = 6.0  # s after a load in which Kodi may still report the track it had (its streams are re-read
#                   every 5 s at most: nowplaying.RECHECK_TRACKS)
IDLE = 5.0  # s between two looks of a worker with nothing to ask

# The panel's line (resources/language): kodyfin.aisubs' states and why it paused
DETAIL, FROM_LANGUAGE, FROM_ANY, PREPARING, TRANSLATING, ORIGINAL, PAUSED = range(32360, 32367)
REASONS = {ai.BUSY: 32367, ai.NETWORK: 32368, ai.QUOTA: 32369, aisubs.DAILY: 32370, ai.KEY: 32371,
           ai.REGION: 32372, aisubs.NO_KEY: 32373, aisubs.SOURCE: 32374, subtitletext.THIN: 32378}
OTHER_REASON = 32375  # MODEL, REQUEST, BLOCKED, ANSWER: Gemini does not take it


def gemini():
    """(key, model): the plugin's gemini_key and gemini_model, read afresh (Ajustes may have changed
    them since: an Addon object keeps what it read)."""
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
    except RuntimeError:
        return "", ""
    return plugin.getSetting("gemini_key").strip(), plugin.getSetting("gemini_model").strip()


def switched_on():
    try:
        return xbmcaddon.Addon().getSettingBool(SETTING)
    except (RuntimeError, TypeError):
        return True


class AiSubtitles(object):
    """One playback's AI subtitles. client() gives a Jellyfin client or None; log(message, level);
    language: the household's (a key of kodyfin.tracks.LANGUAGES); abort() is True as Kodi closes."""

    def __init__(self, client, log, language, abort):
        self.client = client
        self.log = log
        self.language = language or aisubs.LANGUAGE
        self.abort = abort
        self.lock = threading.Lock()
        self.store = aisubs.Store(xbmcvfs.translatePath(TRANSLATIONS))
        self.generation = 0
        self.wake = threading.Event()
        self.reset()

    # ----- a playback ----------------------------------------------------------------------

    def reset(self, item_id=None, source_id=None):
        """A new file (or none): the threads of the last one stop at their next look."""
        self.generation += 1
        self.wake.set()
        self.wake = threading.Event()
        self.item_id, self.source_id = item_id, source_id
        self.sources = None  # the item's MediaSources, once described
        self.runtime = 0  # its RunTimeTicks: how many cues a full track has
        self.title = ""
        self.server = []  # the playing source's subtitle tracks (kodyfin.subtitletext.Track)
        self.audio_language = None
        self.fullness = {}  # server track index -> whether it is full, of the Spanish ones read
        self.checking = None  # the thread reading them
        self.track = None  # the first track to translate, None: nothing to offer
        self.seen = None  # what Kodi listed when the offer was worked out
        self.keyed = False  # a Gemini key is set
        self.auto_wanted = False  # the rule wanted it as the file started
        self.wanted = False  # to be shown: picked, or started by itself
        self.translation = None
        self.key = None  # the Store's key of the track
        self.slot = None  # the one of aisubs.SLOTS Kodi was given last
        self.state = None  # kodyfin.aisubs' PREPARING, TRANSLATING, DONE, ORIGINAL, PAUSED
        self.reason = None
        self.loaded = set()  # the cue indexes in the file Kodi has
        self.loaded_at = 0.0
        self.reloaded = False  # NowPlaying reads Kodi's streams again after a load
        self.position = 0.0
        self.length = 0.0
        self.worker = None

    def begin(self, item_id, source_id):
        """JellyCon names the item of the file playing: what the rule wanted as the file started
        stands (the rule may run before or after JellyCon names it)."""
        auto_wanted = self.auto_wanted
        self.reset(item_id, source_id)
        self.auto_wanted = auto_wanted

    def stop(self):
        self.reset()

    def described(self, item_id, sources, title, runtime=0):
        """The look-up's item: its media sources (with their streams), its length (RunTimeTicks) and
        how to name it to Gemini."""
        if item_id and item_id == self.item_id:
            self.sources = sources or []
            self.runtime = runtime or 0
            self.title = title or ""

    def item(self):
        """The item as kodyfin.subtitletext reads it."""
        return {"Id": self.item_id, "MediaSources": self.sources or [], "RunTimeTicks": self.runtime}

    def auto(self, audio):
        """The auto_subtitles rule wanted subtitles in the household's language as the file started
        (audio: Kodi's audio stream, in another language): the translation starts by itself, with
        ai_subtitles on, once it is offered (no full Spanish subtitles)."""
        if switched_on() and aisubs.starts_by_itself(tracks.language_of(audio), self.language):
            self.auto_wanted = True

    # ----- the panel ---------------------------------------------------------------------

    def plan(self, state):
        """Whether to offer it: worked out again when what Kodi lists changes (a download), or a
        Spanish track was read."""
        if self.sources is None or not state or self.translation is not None:
            return
        subtitles = state.get("subtitles") or []
        audio = state.get("currentaudiostream") or {}
        seen = (tuple((s.get("index"), s.get("language"), s.get("name")) for s in subtitles), audio.get("index"),
                len(self.fullness))
        if seen == self.seen:
            return
        self.seen = seen
        source = subtitletext.media_source(self.item(), self.source_id)
        self.source_id = source.get("Id") or self.source_id
        self.server = subtitletext.tracks(source)
        self.audio_language = tracks.language_of(audio)
        self.keyed = bool(gemini()[0])
        spanish = aisubs.has_language(subtitles, self.server, self.language, self.fullness)
        self.track = aisubs.source_track(subtitles, self.server, self.audio_language, self.language, self.fullness)
        if (spanish is None and self.keyed and self.checking is None
                and aisubs.starts_by_itself(self.audio_language, self.language)
                and aisubs.candidate(self.server, self.audio_language, self.language)):
            self.checking = threading.Thread(target=self.check, args=(self.generation,), name="kodyfin-aisubs-check",
                                             daemon=True)
            self.checking.start()

    def check(self, generation):
        """Read the Spanish tracks the offer waits for (aisubs.to_check): full or only signs. One that
        cannot be read counts as full: nothing is translated on a guess."""
        try:
            api = self.client()
            store = subtitletext.Store(xbmcvfs.translatePath(SUBTITLES))
            minutes = subtitletext.minutes_of(self.item())
            for track in subtitletext.ranked(aisubs.to_check(self.server, self.language, self.fullness),
                                             [self.language]):
                if generation != self.generation:
                    return
                try:
                    found = store.fetch(api, self.item_id, self.source_id, track) if api else None
                    full = bool(found is None or subtitletext.full(found.cues, minutes))
                except subtitletext.SubtitleError:
                    full = True
                if generation != self.generation:
                    return
                self.fullness[track.index] = full
                self.log("ai subtitles: Spanish track {} is {}".format(track.index, "full" if full else
                                                                       "signs only, {} cues".format(len(found.cues))))
                if full:
                    return
        except Exception:  # a bug must not end the service
            self.log("ai subtitles: " + traceback.format_exc(), xbmc.LOGERROR)

    def offered(self):
        return bool(self.translation is not None or (self.track and self.keyed))

    def selected(self, state):
        """The row is the one in use: Kodi shows our track, or it is wanted and on its way."""
        if not self.wanted:
            return False
        current = (state or {}).get("currentsubtitle") or {}
        return not self.loaded or (aisubs.is_ours(current) and bool((state or {}).get("subtitleenabled")))

    def note(self, words, addon):
        """The row's second line: what it is doing, or why it paused."""
        string = addon.getLocalizedString
        if self.state == aisubs.PAUSED:
            reason = string(REASONS.get(self.reason, OTHER_REASON))
            return string(PAUSED).format(reason=reason)
        if self.state == aisubs.PREPARING:
            return string(PREPARING)
        if self.state == aisubs.TRANSLATING:
            return string(TRANSLATING)
        if self.state == aisubs.ORIGINAL:
            return string(ORIGINAL)
        language = self.track.language if self.track else None
        with self.lock:
            if self.translation is not None and self.translation.language:
                language = self.translation.language
        name = words.names.get(language, "") if language else ""
        return string(FROM_LANGUAGE).format(language=name.lower()) if name else string(FROM_ANY)

    def properties(self, state, words, addon):
        """kodyfin.np.ai (the row shows), ainame and aidetail (its label), aion (checked), ainote."""
        if not self.offered():
            return {"ai": "", "ainame": "", "aidetail": "", "aion": "", "ainote": ""}
        return {"ai": "1", "ainame": words.names.get(self.language, "") or self.language,
                "aidetail": addon.getLocalizedString(DETAIL), "aion": "1" if self.selected(state) else "",
                "ainote": self.note(words, addon)}

    def pick(self, player):
        """The row picked: shown from now on, translated if it is not yet."""
        if not self.offered():
            return False
        self.want(player, at_once=True)
        return True

    def unwanted(self):
        """Another track picked, or none: nothing more goes to Kodi, nor to Gemini."""
        self.wanted = False
        self.auto_wanted = False

    def want(self, player=None, at_once=False):
        self.wanted = True
        self.loaded = set()
        if self.worker is None or not self.worker.is_alive():
            self.state = aisubs.PREPARING
            self.worker = threading.Thread(target=self.work, args=(self.generation, self.wake),
                                           name="kodyfin-aisubs", daemon=True)
            self.worker.start()
        if at_once and player is not None:
            with self.lock:
                done = set(self.translation.done) if self.translation else set()
            if done:
                self.load(player, done)

    # ----- the loop's look ----------------------------------------------------------------

    def tick(self, player, state, delay=0.0):
        """Every look of the service's loop while a video plays: the offer, the start by itself, and
        what is new for Kodi. Returns the seconds until a reload is worth a look, or None."""
        try:
            self.position = player.getTime()
            self.length = player.getTotalTime() or self.length
        except RuntimeError:
            return None
        self.plan(state)
        if self.auto_wanted and not self.wanted and self.offered():
            self.auto_wanted = False
            self.log("ai subtitles: start by themselves")
            self.want()
        if not self.wanted:
            return None
        current = (state or {}).get("currentsubtitle") or {}
        shown = aisubs.is_ours(current) and bool((state or {}).get("subtitleenabled"))
        if self.loaded and not shown and time.monotonic() - self.loaded_at > OURS_GRACE:
            self.log("ai subtitles: another track is shown, they stop")
            self.unwanted()
            return None
        with self.lock:
            translation = self.translation
            done = set(translation.done) if translation else set()
        if not done:
            return None
        now, wait = aisubs.reload(translation.cues, self.loaded, done - self.loaded, self.position - (delay or 0.0))
        if now:
            self.load(player, done)
            return None
        return wait

    def load(self, player, done):
        """Kodi gets the file with these cues, from the other path than the last time: Kodi opens that
        track, so it reads the file (the path on show would open nothing)."""
        with self.lock:
            text = self.translation.srt(done)
        slot = aisubs.SLOTS[1] if self.slot == aisubs.SLOTS[0] else aisubs.SLOTS[0]
        path = self.store.write_srt(self.key, text, slot)
        try:
            player.setSubtitles(path)
        except RuntimeError:
            return
        self.log("ai subtitles: Kodi has {} cues (was {}), at {:.2f} s".format(len(done), len(self.loaded),
                                                                             self.position))
        self.slot = slot
        self.loaded = set(done)
        self.loaded_at = time.monotonic()
        self.reloaded = True

    # ----- the worker ----------------------------------------------------------------------

    def current(self, generation):
        return generation == self.generation and not self.abort()

    def show(self, generation, state, reason=None):
        """The worker's state for the panel, unless another file plays meanwhile (a request under way
        when it started must not speak for the new one)."""
        if generation == self.generation:
            self.state, self.reason = state, reason

    def adopt(self, generation, translation, key):
        """The translation the worker reads from now on, for the playback it began with."""
        with self.lock:
            if generation != self.generation:
                return False
            self.translation, self.key = translation, key
        return True

    def work(self, generation, wake):
        try:
            self._work(generation, wake)
        except Exception:  # a bug must not end the service
            self.log("ai subtitles: " + traceback.format_exc(), xbmc.LOGERROR)

    def _work(self, generation, wake):
        api = self.client()
        item, source_id = self.item(), self.source_id
        if not api or not self.track:
            self.show(generation, aisubs.PAUSED, aisubs.SOURCE)
            return
        started = time.monotonic()
        store = subtitletext.Store(xbmcvfs.translatePath(SUBTITLES))
        order = aisubs.source_order(self.server, self.audio_language, self.language)
        try:
            found = subtitletext.first_full(api, store, item, source_id, order)
        except subtitletext.SubtitleError as error:
            self.log("ai subtitles: no source track ({}): {}".format(error.kind, error), xbmc.LOGWARNING)
            self.show(generation, aisubs.PAUSED, subtitletext.THIN if error.kind == subtitletext.THIN else aisubs.SOURCE)
            return
        if not self.current(generation):
            return
        self.log("ai subtitles: source track {} ({}), {} cues in {:.1f} s".format(
            found.index, found.language or "unknown language", len(found.cues), time.monotonic() - started))
        key = aisubs.Store.key(self.item_id, source_id, found.index)
        length = self.length
        if found.language == self.language:
            # An untagged track that reads in Spanish: shown as it is, nothing to translate
            if self.adopt(generation, aisubs.original(found.cues, length, found.language), key):
                self.show(generation, aisubs.ORIGINAL)
            return
        translation = self.store.load(key, found.cues, length, found.language)
        if not self.adopt(generation, translation, key):
            return
        if translation.complete():
            self.show(generation, aisubs.DONE)
            self.log("ai subtitles: translated before, {} cues".format(len(translation.cues)))
            return
        secret, model = gemini()
        if not secret:
            self.show(generation, aisubs.PAUSED, aisubs.NO_KEY)
            return
        self.show(generation, aisubs.TRANSLATING)
        client = ai.Client(secret, model, timeout=aisubs.TIMEOUT)
        pacer = aisubs.Pacer()
        totals = {"requests": 0, "prompt": 0, "output": 0, "seconds": 0.0}
        try:
            self.translate(generation, wake, client, pacer, translation, key, totals)
        finally:
            client.close()
            if totals["requests"]:
                self.log("ai subtitles: {} requests, {} tokens in, {} out, {:.1f} s; {} of {} cues".format(
                    totals["requests"], totals["prompt"], totals["output"], totals["seconds"], len(translation.done),
                    len(translation.cues)))

    def translate(self, generation, wake, client, pacer, translation, key, totals):
        while self.current(generation):
            if not self.wanted:
                wake.wait(IDLE)  # another track is shown: nothing is asked until this one is again
                continue
            with self.lock:
                run = translation.run(self.position)
            if run is None:
                if translation.complete():
                    self.show(generation, aisubs.DONE)
                    return
                wake.wait(IDLE)  # far enough ahead: playback catches up
                continue
            wait = pacer.wait()
            if wait is None:
                return  # stopped: the key refused, another region...
            if wait > 0:
                wake.wait(min(wait, IDLE))
                continue
            system, prompt, schema = translation.prompt(run, self.title)
            try:
                # The service's turn: ¿Qué me he perdido? and Ponme al día ask with the same key
                with ai.TURN:
                    answer = client.generate(system, prompt, schema, max_output=translation.max_output(run),
                                             budget=aisubs.BUDGET)
            except ai.AiError as error:
                pacer.failed(error)
                if error.kind in (ai.ANSWER, ai.BLOCKED):
                    with self.lock:
                        translation.broke(run)
                if pacer.paused:
                    self.show(generation, aisubs.PAUSED, pacer.paused)
                self.log("ai subtitles: cues {} to {}: no answer ({}): {}".format(
                    run.first + 1, run.first + run.count, error.kind, error), xbmc.LOGWARNING)
                continue
            with self.lock:
                missing = translation.take(answer.data, run)
            pacer.went()
            self.show(generation, aisubs.DONE if translation.complete() else aisubs.TRANSLATING)
            totals["requests"] += 1
            totals["prompt"] += answer.usage.get("prompt") or 0
            totals["output"] += answer.usage.get("output") or 0
            totals["seconds"] += answer.seconds
            self.log("ai subtitles: cues {} to {} in {:.1f} s, {} tokens in, {} out, {} left out ({})".format(
                run.first + 1, run.first + run.count, answer.seconds, answer.usage.get("prompt"),
                answer.usage.get("output"), len(missing), answer.model))
            self.store.save(key, translation, answer.model)
