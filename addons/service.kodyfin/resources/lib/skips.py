"""The skips and the next episode while something plays (spec: Skips and the next episode).

kodyfin.skipping's Session decides what the skip button, its undo and the next-episode card do;
this module feeds it Kodi's positions and events and carries out what it returns. The skin opens
and closes its dialogs itself, comparing Player.Time(secs) with what is published here once per
plan, so nothing on screen waits for this loop.

- The plan: the segment sources looked up for what plays, all at once with 3 s timeouts and
  never waited for by playback (the server's media segments and the file's chapters, TheIntroDB,
  IntroDB, AniSkip through Fribb's map), kept in the plugin's profile (kodyfin.segmentcache).
  Once an episode passes its middle the next one is looked up too, so its plan is there the
  moment it starts, and its recap can skip by itself from its first second.
- What Python does: the seeks (Kodi's seekTime, frame-accurate), no busy dots for 1.5 s after
  them, the binge and recent-episode memory (skips.json in the service's profile), the switch to
  the next episode through the plugin's play action, the video covered by the ground and busy
  dots until it plays, and the watched mark once a sure credits mark was reached.
- The credits without a mark (kodyfin.endcredits): DIALOGUE_AFTER seconds into a film or a
  series' last episode whose credits no mark decides (a sure one, the file's chapters), or an
  episode without any mark (the card's), with a text subtitle track, its dialogue is read in a
  thread with the long timeout, kept or fetched (recap.subtitles_for, which the recaps share, one
  fetch at a time per item): the end panel and the card come just after its last line.
- Everything is keyed to the item JellyCon plays: an answer about another item is dropped, and
  the next episode is asked for once per playback.
"""

import json
import os
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import endcredits, jellyfin, jobs, pages, recap, segmentcache, segments, segmentsources, skipping
from resources.lib.nolock import HOME, holds  # Window(Home) and conditions without the GUI lock
from resources.lib.recaps import reading_order
from resources.lib.recaps import store as dialogue_store

PLUGIN = "plugin.video.kodyfin"
PLUGIN_PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
CACHE_PATH = PLUGIN_PROFILE + segmentcache.FILENAME
ANIME_PATH = PLUGIN_PROFILE + "anime.json"  # Fribb's map, fetched weekly by the service's daily work
MEMORY_PATH = "special://profile/addon_data/service.kodyfin/skips.json"
PREFIX = "kodyfin."
NP = "kodyfin.np."
SWITCHING = "kodyfin.switching"  # the skin covers the video while the next episode starts
JUMPED = "kodyfin.jumped"  # the skin shows no busy dots for a moment after our own jump
HOLD = "kodyfin.skip.hold"  # the button keeps open through a seek it made (Left, Right)
JUMP_QUIET = 1.5  # s without busy dots after a jump: a spinner after a skip reads as a fault
OWN_SEEK = 5.0  # s within which Kodi's report of our own seek is ours
HOLD_FOR = 3.0  # s the button's hold lasts at most
SWITCH_WAIT = 20.0  # s the cover waits at most for the next episode (the old one stays paused under it)
RESUME_NEAR = 30  # s: JellyCon lands 15 s before a resume point
WATCHED_AFTER = 3.0  # s: JellyCon reports the stop first, then the episode is marked watched
ENDED = 0.9  # an episode played this far, or to its credits, ended (the recap rule)
DIALOGUE_AFTER = 45.0  # s of playback before the dialogue is read for the end panel (the recaps' moment)
LABEL_KEYS = ("mark", "markstart", "markend") + tuple("markx{}".format(k) for k in range(segments.BITS))
# Kodi's actions for the card's own keys need a play action of the plugin
PLAY = "RunPlugin(plugin://{}/?action=play&id={}&ticks={})"


def note_saving(kind, seconds, episodes=0):
    """What a skip saved, for Kodyfin Wrapped (resources/lib/wrappedservice.py), imported as it is first needed."""
    try:
        from resources.lib import wrappedservice
    except ImportError:  # the tests' stand-in package holds only the modules they load
        return
    wrappedservice.note_saving(kind, seconds, episodes)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: skips: " + message, level)


def read_json(path):
    try:
        with open(xbmcvfs.translatePath(path), encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


def write_json(path, data):
    path = xbmcvfs.translatePath(path)
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path + ".tmp", "w", encoding="utf-8") as stored:
            json.dump(data, stored, separators=(",", ":"))
        os.replace(path + ".tmp", path)
    except OSError as error:
        log(str(error), xbmc.LOGWARNING)


def plugin_settings():
    """Ajustes › Reproducción › Saltos, from the plugin's settings (kodyfin.skipping.settings)."""
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
    except RuntimeError:
        return skipping.settings({})
    return skipping.settings({key: plugin.getSetting(key)
                              for key in ("intro_skip", "recap_skip", "next_countdown", "film_end")})


def length_of(item):
    return (item.get("RunTimeTicks") or 0) / float(segments.TICKS_PER_SECOND)


class Found(object):
    """A look-up's result, handed from its thread to the loop: the item (Jellyfin's), its plan, the
    card's next episode (skipping.Next) and that episode and the series as Jellyfin gave them.
    known: the look-up asked for the next episode (an episode prepared ahead has not yet), so none
    means the series' last."""

    def __init__(self, item, plan, upcoming, following, series, known=True):
        self.item, self.plan, self.upcoming, self.following, self.series = item, plan, upcoming, following, series
        self.item_id = item["Id"]
        self.known = known


class Skips(object):
    """Owned by NowPlaying: begin() as a file starts, look_up() from its look-up thread, tick()
    from the loop, seeked() and pressed() on Kodi's events, stop() when playback stops."""

    def __init__(self, client, watched):
        self.client = client  # () -> a jellyfin.Client, or None
        self.watched = watched  # (item_id) -> marks it watched (service.py, after_playback)
        self.cache = segmentcache.Cache(xbmcvfs.translatePath(CACHE_PATH))
        self.memory = skipping.Memory(read_json(MEMORY_PATH))
        self.anime = None
        self.anime_stamp = None
        self.lock = threading.Lock()
        self.found = None
        self.prepared = None  # the next episode looked up ahead: {id, item, series}
        self.switch = None  # (when, the file that played, the resume target) while the next starts
        self.credits_item = None  # an item stopped past its sure credits mark: marked watched
        self.texts = None
        self.heard = None  # (item id, its dialogue's lines), handed from the reading thread to the loop
        self._clear_playback()

    def _clear_playback(self):
        self.item_id = None
        self.series = None
        self.kind = None
        self.session = None
        self.following = None  # the next episode as Jellyfin gave it, for the look-ahead
        self.skipped = ""  # the filler it comes past, for a look-up again (kodyfin.filler)
        self.filler_ahead = None  # (episodes, seconds) of the filler the next episode passes over
        self.series_item = None
        self.ahead_for = None
        self.own_seek = None
        self.jumped_at = None
        self.held_at = None
        self.resumed = False
        self.started_at = None
        self.item = None  # Jellyfin's item, for a look-up again with the length Kodi plays
        self.relooked = False
        self.source_id = None  # the media source JellyCon plays (its subtitles' timing)
        self.dialogue = None  # (item id, lines): the dialogue read for the end panel
        self.dialogue_from = None  # where the session first saw playback (DIALOGUE_AFTER counts from it)
        self.dialogue_asked = False
        self.known = False  # the look-up answered: whether a next episode follows is known

    # ----- looking up -------------------------------------------------------------------------------

    def anime_map(self):
        """Fribb's map, read again when the daily work has fetched a new one."""
        path = xbmcvfs.translatePath(ANIME_PATH)
        try:
            stamp = os.path.getmtime(path)
        except OSError:
            return None
        if stamp != self.anime_stamp:
            data = read_json(ANIME_PATH)
            self.anime = segmentsources.AnimeMap(data.get("rows") if isinstance(data, dict) else None)
            self.anime_stamp = stamp
        return self.anime

    @staticmethod
    def _jellyfin(api, item_id):
        try:
            found = api.segments(item_id)
        except jellyfin.JellyfinError:
            return segmentsources.Answer(segmentsources.FAILED, None)
        trimmed = [{key: segment.get(key) for key in ("Type", "StartTicks", "EndTicks")} for segment in found or []]
        return segmentsources.Answer(segmentsources.FOUND, trimmed) if trimmed else segmentsources.Answer(
            segmentsources.NONE, None)

    def find(self, api, item, series, length):
        """The plan for an item's file: the answers kept, the missing sources asked at once, each
        within 3 s. Chapters come with the item and are kept too, for the series' other episodes."""
        item_id = item["Id"]
        series_id = item.get("SeriesId") if item.get("Type") == "Episode" else None
        chapters = [{"StartPositionTicks": chapter.get("StartPositionTicks"), "Name": chapter.get("Name")}
                    for chapter in item.get("Chapters") or []]
        self.cache.put(item_id, length, "chapters", "found" if chapters else "none", chapters or None,
                       series=series_id)
        kept = self.cache.answers(item_id, length)
        target = segmentsources.target(item, series, length)
        asks = {}
        if "jellyfin" not in kept:
            asks["jellyfin"] = jobs.Job(self._jellyfin, api, item_id)
        if "theintrodb" not in kept:
            asks["theintrodb"] = jobs.Job(segmentsources.theintrodb, target)
        if "introdb" not in kept:
            asks["introdb"] = jobs.Job(segmentsources.introdb, target)
        anime = self.anime_map() if target.kind == "episode" and "aniskip" not in kept else None
        mapped = anime.find(target.series_tvdb, target.series_tmdb, target.season, target.episode,
                            absolute=((series or {}).get("DisplayOrder") or "").lower() == "absolute") if anime else None
        if mapped:
            asks["aniskip"] = jobs.Job(segmentsources.aniskip, mapped[0], mapped[1], length)
        started = time.monotonic()
        states = {}
        for source, job in asks.items():
            try:
                answer = job.result()
            except Exception:  # a bug in one source must not lose the others
                log(source + ": " + traceback.format_exc(), xbmc.LOGERROR)
                answer = segmentsources.Answer(segmentsources.FAILED, None)
            states[source] = answer.state
            self.cache.put(item_id, length, source, answer.state, answer.data, series=series_id)
        self.cache.save()
        distances = self.cache.series_distances(series_id, exclude=item_id) if series_id else None
        plan = segmentcache.plan_from(self.cache.answers(item_id, length), length, distances)
        log("{} {:.0f} s: {}{}".format(
            item_id[:8], length, ", ".join("{} {}{}".format(kind, mark.source, "" if mark.sure else "?")
                                           for kind, mark in plan.marks.items()) or "no marks",
            " (asked {} in {:.1f} s)".format(", ".join("{} {}".format(s, state) for s, state in states.items()),
                                              time.monotonic() - started) if states else ""))
        return plan

    def look_up(self, api, item, series, following, texts, length=None, skipped=""):
        """From NowPlaying's look-up thread: the plan for what plays and the card's next episode.
        length: the file Kodi plays (seconds), else the server's. skipped: the card's quiet line when
        the next episode comes past filler (Saltar episodios de relleno)."""
        try:
            self.texts = texts
            length = length or length_of(item)
            if not length:
                return
            plan = self.find(api, item, series, length)
            upcoming = skipping.next_of(following, item, texts, api.image_url, skipped) if following else None
            with self.lock:
                self.found = Found(item, plan, upcoming, following, series)
        except Exception:  # a bug here must not end the service
            log(traceback.format_exc(), xbmc.LOGERROR)

    def look_ahead(self, api, episode, series):
        """The next episode's plan, found while this one plays (its thread)."""
        try:
            length = length_of(episode)
            if length:
                self.find(api, episode, series, length)
                self.prepared = {"id": episode["Id"], "item": episode, "series": series, "length": length}
        except Exception:
            log("ahead: " + traceback.format_exc(), xbmc.LOGERROR)

    # ----- playback -------------------------------------------------------------------------------------

    def begin(self, item_id, player, source_id=None):
        """A file starts. If it is the episode looked up ahead, its plan applies at once.
        source_id: the media source JellyCon plays, when known."""
        if self.session:
            self.stop(switched=True)
        self._clear_playback()
        self.source_id = source_id
        self.resumed = bool(HOME.getProperty("kodyfin.resuming"))
        self.started_at = time.monotonic()
        prepared = self.prepared
        if not item_id or not prepared or prepared["id"] != item_id:
            return
        length = prepared["length"]
        answers = self.cache.answers(item_id, length)
        series_id = prepared["item"].get("SeriesId")
        distances = self.cache.series_distances(series_id, exclude=item_id) if series_id else None
        plan = segmentcache.plan_from(answers, length, distances)
        self.apply(Found(prepared["item"], plan, None, None, prepared["series"], known=False), player)

    def apply(self, found, player):
        """Start the Session for a plan (from the look-up, or prepared ahead)."""
        upcoming, item = found.upcoming, found.item
        # The series' last episode on the server: the end panel instead of the card
        last = item.get("Type") == "Episode" and found.known and found.following is None
        if self.session and self.item_id == found.item_id and self.session.plan == found.plan:
            # The look-up after a prepared start: the same plan, now with the card's episode
            self.session.facts = self.session.facts._replace(next=upcoming, last=last)
            self.following, self.series_item = found.following, found.series
            self.item, self.known = item, found.known  # with its media sources (the subtitles')
            self.skipped = upcoming.skipped if upcoming else ""
            return
        self.item_id = found.item_id
        self.item = item
        self.known = found.known
        self.kind = "episode" if item.get("Type") == "Episode" else "movie"
        self.series = item.get("SeriesId") if self.kind == "episode" else None
        self.following = found.following
        self.skipped = upcoming.skipped if upcoming else ""
        self.series_item = found.series
        now = time.time()
        facts = skipping.Facts(self.kind == "episode", upcoming,
                               self.memory.binge(self.series, now) if self.series else None,
                               self.memory.recent(self.series, found.item_id, now) if self.series else False,
                               self.resumed, last)
        self.session = skipping.Session(found.plan, plugin_settings(), facts)
        if self.dialogue and self.dialogue[0] == found.item_id:  # read before a look-up again
            self.session.lines = self.dialogue[1]
        try:
            position = player.getTime()
        except RuntimeError:
            position = 0.0
        if position > 5 and time.monotonic() - (self.started_at or 0) < 3:
            self.session.facts = facts._replace(resumed=True)
        self.carry_out(self.session.start(position, time.monotonic()), player)

    def tick(self, player, playing_id, still, sleep):
        """The loop's look. Returns the seconds until the Session has something to do, or None."""
        self.watch_switch(player)
        with self.lock:
            found, self.found = self.found, None
        if found and found.item_id == playing_id:
            self.apply(found, player)
        if not self.session:
            return None
        try:
            position = player.getTime()
        except RuntimeError:
            return None
        now = time.monotonic()
        self.match_length(player)
        self.hear(playing_id, position)
        self.carry_out(self.session.tick(position, now, still=still, sleep=sleep), player)
        if self.jumped_at and now - self.jumped_at > JUMP_QUIET:
            self.jumped_at = None
            HOME.clearProperty(JUMPED)
        if self.held_at and now - self.held_at > HOLD_FOR:
            self.held_at = None
            HOME.clearProperty(HOLD)
        if HOME.getProperty(HOLD) and not self.held_at:
            self.held_at = now
        self.ahead(position)
        if holds("Player.Paused"):
            return None  # nothing comes due while paused: the loop keeps its half second
        return self.session.next_in(position)

    def match_length(self, player):
        """The plan is for the file's length: the server's runtime stands in until Kodi knows the
        file's (or for the episode prepared ahead). Should Kodi's differ by more than 3 s (another
        version, a conversion), the item is looked up again with it, once: the sources' releases
        and the cache go by it."""
        if self.relooked or not self.item:
            return
        try:
            total = player.getTotalTime()
        except RuntimeError:
            return
        if not total or abs(total - self.session.length) <= segmentcache.SAME_FILE:
            return
        self.relooked = True
        api = self.client()
        if api:
            log("{}: the file plays {:.0f} s, the plan was for {:.0f} s".format(self.item_id[:8], total,
                                                                             self.session.length))
            threading.Thread(target=self.look_up, args=(api, self.item, self.series_item, self.following,
                                                        self.texts, total, self.skipped),
                             name="kodyfin-skips-length", daemon=True).start()

    def hear(self, playing_id, position):
        """The dialogue for the credits without a mark: asked for once DIALOGUE_AFTER seconds have
        played, for the end panel when no mark decides them (endcredits.decided: a sure one, the
        file's chapters), for the card when nothing marks them at all, and given to the Session
        once the thread has read it."""
        with self.lock:
            heard, self.heard = self.heard, None
        if heard and heard[0] == playing_id == self.item_id:
            self.dialogue = heard
            session = self.session
            session.lines = heard[1]
            card = session.facts.episode and session.facts.next
            start = session.card_from() if card else session.credits_start()[0]
            log("{}: {} lines of dialogue, the {} from {} s of {:.0f}".format(
                playing_id[:8], len(heard[1]), "card" if card else "credits",
                "-" if start is None else "{:.0f}".format(start), session.length))
        if self.dialogue_asked or not self.known or self.item_id != playing_id:
            return
        if self.dialogue_from is None or position < self.dialogue_from:
            self.dialogue_from = position
        if position - self.dialogue_from < DIALOGUE_AFTER or holds("Player.Paused"):
            return
        self.dialogue_asked = True
        session = self.session
        credits = session.plan.marks.get("credits")
        panel = session.settings.film_end and (not session.facts.episode or session.facts.last)
        card = session.facts.episode and session.facts.next
        wanted = (((panel and not endcredits.decided(session.length, credits)) or (card and not credits))
                  and recap.has_text(self.item, self.source_id))
        api = self.client() if wanted else None
        if api:
            threading.Thread(target=self.read_dialogue, args=(api, self.item, self.source_id),
                             name="kodyfin-skips-dialogue", daemon=True).start()

    def read_dialogue(self, api, item, source_id):
        """The thread: the dialogue's lines (kodyfin.endcredits.lines), kept on the device or fetched
        with the long timeout (the server's first extraction of a film's tracks takes minutes)."""
        started = time.monotonic()
        found, asked = None, False
        try:
            found, asked = recap.subtitles_for(api, dialogue_store(), item, source_id, reading_order())
        except Exception:  # a bug must not end the service
            log("dialogue: " + traceback.format_exc(), xbmc.LOGERROR)
        if found:
            log("{}: dialogue {} in {:.1f} s".format(item["Id"][:8], "fetched" if asked else "kept",
                                                     time.monotonic() - started))
        else:
            log("{}: no dialogue to read ({:.1f} s)".format(item["Id"][:8], time.monotonic() - started))
        titles = [item.get(key) for key in ("Name", "OriginalTitle", "SeriesName") if item.get(key)]
        with self.lock:
            self.heard = (item["Id"], endcredits.lines(found.cues, titles) if found else [])

    def ahead(self, position):
        """Past the middle of an episode, the next one is looked up (once)."""
        session = self.session
        if (self.ahead_for or not session.facts.next or not self.following or not session.length
                or position < session.length / 2):
            return
        self.ahead_for = self.following.get("Id")
        api = self.client()
        if api and self.ahead_for:
            threading.Thread(target=self.look_ahead, args=(api, self.following, self.series_item),
                             name="kodyfin-skips-ahead", daemon=True).start()

    def seeked(self, position, player):
        """Kodi's OnPlayBackSeek (seconds): ours are ours; the viewer's move the windows."""
        HOME.clearProperty(HOLD)
        self.held_at = None
        if not self.session:
            return
        now = time.monotonic()
        own = self.own_seek
        if own and abs(own[0] - position) < 2.0 and now - own[1] < OWN_SEEK:
            self.own_seek = None
            return
        self.carry_out(self.session.seeked(position, now), player)

    def pressed(self, name, player):
        """The skin's NotifyAll(service.kodyfin,...): skip.<kind>, skip.back.<kind>, skip.undo,
        skip.dismiss, next.now, next.hide, end.hide (Back on the end panel)."""
        if not self.session:
            return False
        parts = name.split(".")
        now = time.monotonic()
        if parts[0] == "skip" and len(parts) == 2 and parts[1] in segments.BUTTONS:
            actions = self.session.pressed("skip", parts[1], now)
        elif parts[:2] == ["skip", "back"] and len(parts) == 3:
            actions = self.session.pressed("back", parts[2], now)
        elif name == "skip.undo":
            actions = self.session.pressed("undo", now=now)
        elif name == "skip.dismiss":
            actions = self.session.pressed("dismiss", now=now)
        elif name == "next.now":
            actions = self.session.pressed("now", now=now)
        elif name == "next.hide":
            actions = self.session.pressed("hide", now=now)
        elif name == "end.hide":
            actions = self.session.pressed("endhide", now=now)
        else:
            return False
        self.carry_out(actions, player)
        return True

    def carry_out(self, actions, player):
        for action in actions:
            if action[0] == "seek":
                try:  # Kodyfin Wrapped's time saved: what the jump passed over (a jump back takes it off)
                    note_saving("skip", action[1] - player.getTime())
                except RuntimeError:
                    pass
                self.own_seek = (action[1], time.monotonic())
                self.jumped_at = time.monotonic()
                HOME.setProperty(JUMPED, "1")
                player.seekTime(action[1])
                log("jump to {:.1f}".format(action[1]))
            elif action[0] == "binge" and self.series:
                self.memory.arm(self.series, action[1], time.time())
                self.save_memory()
            elif action[0] == "unbinge" and self.series:
                self.memory.disarm(self.series)
                self.save_memory()
            elif action[0] == "next":
                self.start_next(player)

    def start_next(self, player):
        """The next episode, through the plugin's play action, which hands it to JellyCon. The ground
        and busy dots cover the video until it plays (kodyfin.switching), and the one ending pauses
        under them: its credits stop, and it cannot end before the next one opens, which would show
        Inicio between the two. Kodi starts the next file playing whatever the last one was (Kodi 22,
        checked on the PC), and stays in full screen from one to the other."""
        upcoming = self.session.facts.next if self.session else None
        if not upcoming:
            return
        if self.series:
            self.memory.ended(self.series, upcoming.id, time.time())
            self.save_memory()
        if self.session.credits_reached:
            self.mark_watched(self.item_id)
        try:  # Kodyfin Wrapped's time saved: the credits left, and the filler episodes passed over
            note_saving("credits", max(0.0, player.getTotalTime() - player.getTime()))
        except RuntimeError:
            pass
        if self.filler_ahead:
            note_saving("filler", self.filler_ahead[1], self.filler_ahead[0])
            self.filler_ahead = None
        log("next episode {}".format(upcoming.id[:8]))
        self.switch_to(player, upcoming.id, upcoming.ticks)

    def switch_to(self, player, item_id, ticks):
        """Another episode in place of this one (the next, or one picked in the OSD's Episodios):
        under the cover, the one playing paused, through the plugin's play action from `ticks`."""
        try:
            playing_file = player.getPlayingFile()
        except RuntimeError:
            playing_file = None
        HOME.setProperty(SWITCHING, "1")
        if not holds("Player.Paused"):
            player.pause()  # a toggle
        self.switch = (time.monotonic(), playing_file, pages.seconds(ticks))
        xbmc.executebuiltin(PLAY.format(PLUGIN, item_id, ticks))

    def watch_switch(self, player):
        """The cover goes once the next episode plays where it should, or after a while."""
        if not self.switch:
            return
        started, old_file, target = self.switch
        done = time.monotonic() - started > SWITCH_WAIT
        if not done and player.isPlayingVideo() and not holds("Player.Paused"):
            try:
                playing_file, position = player.getPlayingFile(), player.getTime()
            except RuntimeError:
                playing_file, position = None, 0
            done = playing_file and playing_file != old_file and position >= max(0.5, target - RESUME_NEAR)
        if done:
            self.switch = None
            HOME.clearProperty(SWITCHING)

    def mark_watched(self, item_id):
        if item_id:
            threading.Timer(WATCHED_AFTER, self.watched, args=(item_id, True)).start()

    def stop(self, switched=False):
        """Playback stopped (or another file started): an episode that reached its credits, or 90 %,
        ended for the recap rule, and one past its sure credits mark is marked watched."""
        session = self.session
        if session and self.series and session.facts.next:
            credits = session.plan.marks.get("credits")
            if session.position >= (credits.start if credits else ENDED * session.length):
                self.memory.ended(self.series, session.facts.next.id, time.time())
                self.save_memory()
        if session and session.credits_reached and not session.next_asked:
            if switched:  # another file took over (the OSD's Siguiente episodio): no stop follows
                self.mark_watched(self.item_id)
            else:  # the service marks it as the rows refresh (service.py's after_playback)
                self.credits_item = self.item_id
        # Between the two files Kodi may report nothing playing: the cover stays while the next
        # episode is on its way (watch_switch takes it off)
        on_its_way = self.switch and time.monotonic() - self.switch[0] < SWITCH_WAIT
        if not switched and not on_its_way:
            self.switch = None
            HOME.clearProperty(SWITCHING)
        HOME.clearProperty(JUMPED)
        HOME.clearProperty(HOLD)
        self._clear_playback()

    def save_memory(self):
        self.memory.data = self.memory.trimmed(time.time())
        write_json(MEMORY_PATH, self.memory.data)

    # ----- what the skin reads ------------------------------------------------------------------------

    def properties(self, position):
        """{full property name: value} for this moment: the Session's (kodyfin.seg.*, skip.*,
        next.*), the card's episode (and the filler it comes past, next.skipped), and for the seek bar kodyfin.np.segments (its marks),
        credits, the label at its start (mark, markstart, markend, markx0 to markx10) and skip and
        skipleft, the segment playing and its time left (the button's note)."""
        values = {}
        session = self.session
        if session:
            values.update((PREFIX + key, value) for key, value in session.properties().items())
            upcoming = session.facts.next
            values[PREFIX + "next.title"] = upcoming.title if upcoming else ""
            values[PREFIX + "next.line"] = upcoming.line if upcoming else ""
            values[PREFIX + "next.image"] = upcoming.image if upcoming else ""
            values[PREFIX + "next.season"] = str(upcoming.season) if upcoming and upcoming.season is not None else ""
            # The card one quiet line taller past filler (mockup 124)
            values[PREFIX + "next.skipped"] = upcoming.skipped if upcoming else ""
            plan = session.plan
        else:
            plan = segments.EMPTY
        ranges = segments.ranges(plan)
        values[NP + "segments"] = ranges if segments.is_ranges(ranges) else ""
        values[NP + "credits"] = "1" if "credits" in plan.marks else ""
        label = segments.label(plan, position)
        values[NP + "mark"] = label.kind
        values[NP + "markstart"] = str(int(round(label.start))) if label.kind else ""
        values[NP + "markend"] = str(int(round(label.end))) if label.kind else ""
        for k, on in enumerate(segments.bits(label.offset)):
            values[NP + "markx{}".format(k)] = "1" if on and label.kind else ""
        kind, left = segments.current(plan, position)
        values[NP + "skip"] = kind or ""
        values[NP + "skipleft"] = pages.clock(left) if kind else ""
        return values

    def edges(self):
        """The segment marks' edges in percent of the file, which the chapter ticks leave out."""
        session = self.session
        if not session or not session.length:
            return ()
        found = []
        for mark in session.plan.marks.values():
            found += [100.0 * mark.start / session.length, 100.0 * mark.end / session.length]
        return tuple(round(edge, 2) for edge in found)

    def publish(self, position):
        """Write what changed. Compared with the property itself: the skin clears some of them at
        once (Back on the button), and a value the Session sets again must reach it."""
        for key, value in self.properties(position).items():
            if HOME.getProperty(key) == value:
                continue
            if value:
                HOME.setProperty(key, value)
            else:
                HOME.clearProperty(key)

    @classmethod
    def clear_properties(cls):
        HOME.clear(cls.keys())

    @staticmethod
    def keys():
        """Every property this module writes, to clear them when playback stops."""
        probe = skipping.Session(segments.EMPTY, skipping.settings({}), skipping.Facts(False, None, None, False, False))
        names = [PREFIX + key for key in probe.properties()]
        names += [PREFIX + "next." + key for key in ("title", "line", "image", "season", "skipped")]
        names += [NP + key for key in ("segments", "credits", "skip", "skipleft") + LABEL_KEYS]
        return names
