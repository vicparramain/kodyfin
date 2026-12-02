"""What plays, for the player's OSD: Window(Home) properties kodyfin.np.* (PlayerIncludes.xml).

- What JellyCon plays: it sets Window(Home).Property(plugin.video.jellycon-currently_playing_id)
  once it has told the server that playback started, and clears it on stop. For each new id,
  one look-up in a thread of its own: the item with its people; for an episode its series and
  the episodes from it on (Siguiente episodio, seasons included). The loop then publishes the
  result (kodyfin.playing), with the pause screen's plot and logo and how many other versions
  there are.
- The skips and the next episode (skips.py): the segment sources are looked up for the item as
  soon as it is known; the skip button, its undo and the next-episode card follow from them.
- The audio and subtitle tracks in use, for any video: Kodi's labels are read on each tick,
  which is cheap, and when they change JSON-RPC gives the streams with their flags (Python's
  player API only has their names). As each file starts, what its series was watched with comes
  back, or subtitles set themselves (choices.py); the panel's picks, delays and switches.
- Around the episode (kodyfin.watching): ¿Sigues ahí? for the next-episode card and Apagar al
  terminar este episodio, both stopping playback at the end.
- Chapters: the seek bar's ticks and the OSD's Capítulos panel, each chapter's start and name
  (Kodi 22's Player.GetChapters; Kodi 21 gives the starts alone); OK there jumps to one.
- The OSD's Episodios panel: the season of the episode playing, a request ahead with the rest of
  the look-up; Left and Right on its season row show another season, one request each, kept while
  the episode plays; OK on an episode puts it on under the skips' cover (Skips.switch_to). Its rows
  say RELLENO or RESUMEN where MyAnimeList flags an anime's episode (kodyfin.filler's marks).
- Saltar episodios de relleno (the plugin's filler_skip): after an episode that is not filler, the
  next one is the first past the filler and recaps that follow it, the card saying so.
- How JellyCon plays it, for the Info panel: directly or converted by the server.
- The end of a film and of a series' last episode (endpanel.py): the rating and Más como esta,
  worked out half way through, for the end panel over the credits.
- Passthrough per track (passthrough.py): Kodi passes a multichannel track at 48 kHz to the
  soundbar and decodes the rest, by the format's passthrough setting, set off while such a track
  plays and back on after.
- Trakt (traktservice.Scrobbler): each tick tells it what plays, only when the file streams from
  the plugin's server and JellyCon names the item; the look-up gives what Trakt knows it by.
- Spanish subtitles translated by Gemini when the title has none (aisubs.py): the panel's row
  Español · traducidos con IA, the translation ahead of playback, and the growing file Kodi shows.
- For Kodi's subtitle search (Buscar subtítulos, OpenSubtitles.com's add-on): the item's ids,
  year and original title in the playing item's video tag (Player.updateInfoTag, Kodi 20 on), as
  JellyCon gives Kodi the title and episode only and the add-on finds by them.
- Everything clears when playback stops.
"""

import json
import os
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import (aisubs, chapters, filler, jellyfin, jobs, logo, pages, playing, present, rows, serverindex,
                     sleeptimer, trackmemory, tracks, trakt, watching)
from kodyfin import apps as companion
from resources.lib.aisubs import AiSubtitles
from resources.lib.choices import MEMORY, Choices, setting
from resources.lib.endpanel import EndPanel
from resources.lib.nolock import HOME, holds  # Window(Home) and conditions without the GUI lock
from resources.lib.passthrough import Passthrough
from resources.lib.skips import Skips
from resources.lib.wrappedservice import PlayLog
from resources.lib.traktservice import from_server

JELLYCON_ID = "plugin.video.jellycon-currently_playing_id"
# JellyCon's JSON about what it plays, written before playback starts: item_id, playback_type...
JELLYCON_NOW = "plugin.video.jellycon-now_playing"
PLUGIN = "plugin.video.kodyfin"
PLUGIN_PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
INDEX_PATH = PLUGIN_PROFILE + serverindex.FILENAME
VIEWS_PATH = PLUGIN_PROFILE + "pages/views.json"  # the plugin's copy of the user's libraries
LOGOS_PATH = PLUGIN_PROFILE + "logos.json"  # clear logos measured once (the plugin's dark_logos)
FILLER_PATH = PLUGIN_PROFILE + filler.FILENAME  # the anime's filler and recap marks (the daily work's)
# The person pages' copies of TMDb's answer per person, kept a week (the plugin's router.cached_person)
PEOPLE_PATH = PLUGIN_PROFILE + "people/"
PERSON_TTL = 7 * 24 * 3600
PREFIX = "kodyfin.np."
# The Temporizador (kodyfin.sleeptimer): its toast and the moon's "at the end" (this add-on's strings)
SLEEP_WARNING, SLEEP_AT_END = 32668, 32669
# The companion's versionCode from which LaunchActivity's target=sleep now=1 puts the device to sleep at once
# (above 0.7.0's rollback build, versionCode 10)
COMPANION_SLEEPS_FROM = 11
SLEEP_CHECK = 15.0  # s: still awake after asking the companion: Kodyfin's screensaver instead
KEEP_ACROSS = 10.0  # s from a stop to the next start that keeps a timer of minutes (an episode that follows)
DESCRIBED = (("id", "kind", "series", "title", "line", "eyebrow", "heading", "heading2", "rating", "meta", "age", "agew",
              "facts", "plot", "plotlines", "pauseplot", "logo", "versions", "cast", "next", "nextticks", "nextline",
              "pcount")
             + tuple("p{}{}".format(place, part) for place in range(1, playing.CAST_ROWS + 1)
                     for part in ("", ".name2", ".role", ".photo", ".initials", ".tone", ".path")))
# The Episodios panel (mockup 125): the season row and its episodes (kodyfin.playing.episode_rows)
EPISODES = (("season", "seasonsub", "sprev", "snext", "ecount", "eat")
            + tuple("e{}{}".format(place, part) for place in range(1, playing.EPISODE_ROWS + 1)
                    for part in ("", ".meta", ".thumb", ".percent", ".seen", ".playing", ".id", ".ticks", ".tag",
                                 ".tagw")))
# The seek bar's chapter ticks (its segment marks are skips.py's), the Capítulos panel (mockup 126)
# and chat, the place of the chapter playing in it (0 first), which the panel opens on
MARKS = (("chapters", "ccount", "chat")
         + tuple("c{}{}".format(place, part) for place in range(1, chapters.ROWS + 1) for part in ("", ".time", ".start")))
# The tracks' values, then the panel's rows (mockup 71): a1 to a8 and s0 (off) to s23, each with
# .detail and .on; acount and aon, scount and son: how many rows and which plays; afocus and
# sfocus: the id of the row in use, which the Audio y subtítulos button focuses; ai, ainame,
# aidetail, aion and ainote: the row of the subtitles translated by Gemini (aisubs.py)
TRACKS = (("audio", "subtitles", "acount", "aon", "scount", "son", "afocus", "sfocus", "ai", "ainame", "aidetail",
           "aion", "ainote")
          + tuple("a{}{}".format(k, part) for k in range(1, tracks.AUDIO_ROWS + 1) for part in ("", ".detail", ".on"))
          + tuple("s{}{}".format(k, part) for k in range(tracks.SUBTITLE_ROWS) for part in ("", ".detail", ".on")))
# The panel's delays and switches, how it plays, and what stops at the end
SESSION = ("adelay", "adelayon", "sdelay", "sdelayon", "rememberable", "remember", "sleep", "sleepleft", "sleepfade",
           "stillthere",
           "method", "quality")
# The panel's rows are buttons: an audio row is AUDIO_ROW + its place (1 to 8), a subtitle row
# SUBTITLE_ROW + its place (0, off, to 23) (PlayerIncludes.xml)
AUDIO_ROW = 9350
SUBTITLE_ROW = 9360
AI_ROW = 9384  # Español · traducidos con IA, after Desactivados
RECHECK_TRACKS = 5.0  # seconds: JSON-RPC once in a while too, for a change the labels do not show
NO_STREAMS = 10.0  # seconds after which a file that lists no streams is set up as it is
# The plugin's play action sets this to where a resume goes (seconds); the skin covers the video
# meanwhile, as JellyCon starts at 0, pauses and seeks. It clears once playback runs near there
# (JellyCon lands 15 s before), or after a while whatever happens.
RESUMING = "kodyfin.resuming"
RESUME_NEAR = 30
RESUME_WAIT = 45.0

# plugin.video.kodyfin's strings these texts use (its router's TEXT_IDS): one translation for both
PLUGIN_TEXTS = {"movie": 30001, "show": 30002, "season_episode": 30004, "episode_ref": 30005, "minutes": 30007,
                "hours_minutes": 30008, "hours": 30231, "decimal": 30010, "aired": 30025, "date": 30026,
                "months": 30027, "directed": 30028, "written": 30029, "role": 30030, "cast_label": 30124,
                # The Reparto panel's roles (kodyfin.roles), as the item pages say them
                "as_himself": 30220, "as_herself": 30221, "host": 30222, "cohost": 30223, "narrator": 30224,
                "voice": 30225, "voiced": 30226, "additional_voices": 30227, "judge": 30228,
                "contestant": 30229, "various": 30230,
                # The Episodios and Capítulos panels, the episodes as the series page names them
                "season": 30019, "specials": 30020, "episode_label": 30023, "remaining": 30009,
                "watching_now": 30630, "episodes_count": 30631, "one_episode": 30632, "chapter_number": 30633}
# kodyfin.filler.Texts: the marks and what the next-episode card says past them (the plugin's strings)
FILLER_TEXT_IDS = {"filler": 30750, "recap": 30751, "skipped": 30752, "filler_skipped": 30753, "recap_skipped": 30754,
                   "filler_source": 30755, "recap_source": 30756, "episode": 30757, "episodes": 30758,
                   "episode_ref": 30005}
# Our strings (resources/language): tracks.Words, then the names of tracks.LANGUAGES in its order
WORD_IDS = {"off": 32000, "full": 32001, "forced_only": 32002, "forced": 32003, "deaf": 32004, "description": 32005,
            "original": 32006, "track": 32007, "mono": 32008}
LANGUAGES_FROM = 32100


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: " + message, level)


def plugin_texts():
    localised = present.Texts()
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
    except RuntimeError:
        return localised
    for name, string_id in PLUGIN_TEXTS.items():
        value = plugin.getLocalizedString(string_id)
        if value:
            setattr(localised, name, value)
    return localised


def filler_texts():
    localised = filler.Texts()
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
    except RuntimeError:
        return localised
    for name, string_id in FILLER_TEXT_IDS.items():
        value = plugin.getLocalizedString(string_id)
        if value:
            setattr(localised, name, value)
    return localised


def filler_skip_on():
    """Saltar episodios de relleno (Ajustes, the plugin's filler_skip), off by default."""
    try:
        return xbmcaddon.Addon(PLUGIN).getSettingBool("filler_skip")
    except (RuntimeError, TypeError):
        return False


def service_string(string_id):
    """One of this add-on's strings (its own language files: the Temporizador's)."""
    try:
        return xbmcaddon.Addon().getLocalizedString(string_id)
    except RuntimeError:
        return ""


def track_words():
    addon = xbmcaddon.Addon()
    words = tracks.Words({key: addon.getLocalizedString(LANGUAGES_FROM + offset)
                          for offset, key in enumerate(tracks.LANGUAGES)})
    for name, string_id in WORD_IDS.items():
        value = addon.getLocalizedString(string_id)
        if value:
            setattr(words, name, value)
    return words


def kodi_language():
    """Kodi's own language as a key of kodyfin.tracks.LANGUAGES: the household's ('spanish')."""
    return (tracks.language_key(xbmc.getLanguage(xbmc.ISO_639_1))
            or tracks.language_key(xbmc.getLanguage(xbmc.ISO_639_2)))


def video_player():
    """The id of Kodi's video player, None when no video plays."""
    return next((p["playerid"] for p in rpc("Player.GetActivePlayers") or [] if p.get("type") == "video"), None)


def rpc(method, params=None):
    reply = json.loads(xbmc.executeJSONRPC(json.dumps({"jsonrpc": "2.0", "id": 1, "method": method,
                                                         "params": params or {}})))
    return reply.get("result")


def jellycon_now(playing_file):
    """JellyCon's JSON about what it plays, when the file playing is that item's ({} otherwise:
    the property outlives JellyCon's playback)."""
    try:
        data = json.loads(HOME.getProperty(JELLYCON_NOW) or "{}")
    except ValueError:
        return {}
    item_id = data.get("item_id") if isinstance(data, dict) else None
    return data if item_id and item_id in (playing_file or "") else {}


def read_json(path):
    try:
        with open(xbmcvfs.translatePath(path), encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


def cast_names(item, tmdb_ids):
    """{server id: name} for the people of Reparto whose server name the skin's fonts cannot draw (kanji),
    another of theirs from the plugin's kept copy of TMDb's answer for them (people.display_name), when
    their person page was opened in the last week: no request."""
    from kodyfin import people
    folder = xbmcvfs.translatePath(PEOPLE_PATH)
    out = {}
    for person in item.get("People") or []:
        name, person_id = person.get("Name") or "", person.get("Id")
        tmdb_id = (tmdb_ids or {}).get(person_id)
        if not person_id or not tmdb_id or people.drawn(name):
            continue
        try:
            path = os.path.join(folder, "{}.json".format(int(tmdb_id)))  # an id, never a path
            if not 0 <= time.time() - os.path.getmtime(path) < PERSON_TTL:
                continue
            with open(path, encoding="utf-8") as kept:
                data = json.load(kept)
        except (OSError, ValueError):
            continue
        shown = people.display_name(data, name) if isinstance(data, dict) else name
        if shown != name:
            out[person_id] = shown
    return out


class NowPlaying(object):
    """Call tick() from the service's loop; client() gives a Jellyfin client or None, and
    watched(item_id, credits) marks an item watched once it is over (service.py's after_playback).
    scrobbler: Trakt's side of what plays (traktservice.Scrobbler), or None."""

    def __init__(self, client, watched, scrobbler=None):
        self.client = client
        self.scrobbler = scrobbler
        self.server_file = False  # the file streams from the plugin's server (Trakt hears of it)
        self.trakt_ref = None  # what Trakt knows the item by (trakt.media), from the look-up
        self.item_id = None  # JellyCon's id we describe, or look up
        self.last_item_id = None  # what played last, for the service once playback stops
        self.found = None  # (item id, properties) from the look-up thread
        self.phone_art = ""  # the backdrop of what plays, for the phone's second screen (phoneservice.py)
        self.lock = threading.Lock()
        self.skips = Skips(client, watched)
        self.playlog = PlayLog()  # Kodyfin Wrapped's own record of each play (kodyfin.playlog)
        self.end = EndPanel(client, self.plugin_texts)
        self.player = None
        self.tracks_seen = None
        self.tracks_checked = 0
        self.recheck_at = 0  # a second read after a pick
        self.audio_indexes = []  # Kodi's index of each audio row, a1 first
        self.subtitle_indexes = []  # of each subtitle row, s0 (off, None) first
        self.state = {}  # Kodi's streams as JSON-RPC last gave them
        self.texts = None
        self.words = None
        self.resume_seen = None  # when the plugin's resume flag was first seen
        self.file = None  # the file playing, whose start sets up the playback
        self.kind = None  # what the item described is: "episode" or "movie"
        self.soundbar = None  # the Sonos (sonosservice.py): Modo noche automático hears of films and stops
        self.next_id = None  # the episode after it
        self.series = None
        self.streak = watching.Streak()  # outlives each playback: episodes in a row
        self.choices = Choices(rpc, trackmemory.Memory(xbmcvfs.translatePath(MEMORY)), kodi_language(), log)
        self.passthrough = Passthrough(rpc, log)
        self.choices.before_audio = self.passthrough.prepare  # the series' track opens as the rule says
        self.video_id = None  # Kodi's video player, as show_tracks last found it
        self.monitor = xbmc.Monitor()
        self.ai = AiSubtitles(client, log, self.choices.language, self.monitor.abortRequested)
        self.strings = None  # this add-on, for its strings
        self.timer = sleeptimer.Timer()  # the Temporizador: it acts only while a video plays
        self.stopped_at = -KEEP_ACROSS  # monotonic: playback stopped last
        self.sleep_check_at = 0.0  # monotonic: the device should be asleep by then
        self.last_look = time.monotonic()
        self.stopping = False
        self.still_there_on = True
        self.method = ""
        self.quality = ""
        self.chapter_label = None
        # The Episodios panel: the series' seasons (pages.Season), which one shows and which holds
        # the episode playing, and each season's episodes as fetched while this episode plays
        self.seasons = []
        self.season_shown = self.season_playing = -1
        self.season_items = {}
        self.filler_marks = {}  # the series' filler and recap episodes (kodyfin.filler), for its rows
        self.filler_words = None

    def tick(self, player):
        """The loop's look. Returns the seconds until the skips have something to do (the loop
        then looks sooner than its half second), or None."""
        self.check_asleep()
        self.player = player
        self.watch_resume(player)
        if not player.isPlayingVideo():
            if self.file or self.item_id or self.tracks_seen:
                self.clear()
            self.skips.watch_switch(player)  # a next episode that never came: its cover goes in time
            self.passthrough.idle(switching=bool(self.skips.switch))
            return None
        try:
            playing_file = player.getPlayingFile()
        except RuntimeError:
            return None
        if playing_file != self.file:
            self.begin(playing_file, player)
        playing_id = HOME.getProperty(JELLYCON_ID)
        if playing_id and playing_id != self.item_id:
            self.start(playing_id, player)
        with self.lock:
            found, self.found = self.found, None
        if found and found[0] == self.item_id:
            self.publish(found[1])
            self.tell_kodi(found[2], player)
        hint = None
        try:
            hint = self.skips.tick(player, self.item_id, self.asking(), self.timer.mode == "end")
            position = player.getTime()
            self.skips.publish(position)
            self.end.tick(self.item_id, position, player.getTotalTime())
        except RuntimeError:  # playback ended meanwhile
            pass
        self.show_tracks()
        try:
            self.passthrough.tick(self.state, self.video_id, player)
        except Exception:  # a bug here must not stop the rest of the look
            log("audio: " + traceback.format_exc(), xbmc.LOGERROR)
        hint = self.show_ai(player, hint)
        self.show_chapters(player)
        self.show_quality()
        self.watch_end(player)
        self.watch_timer(player)
        self.show_session()
        paused = holds("Player.Paused")
        self.scrobble(player, paused)
        self.playlog.tick(self.item_id, not paused)
        return hint

    def scrobble(self, player, paused):
        """Trakt hears of what JellyCon plays from the server, nothing else (the scrobbler drops
        it all while no account is connected)."""
        if not self.scrobbler:
            return
        key = self.item_id if self.server_file and self.item_id else None
        try:
            position, total = player.getTime(), player.getTotalTime()
        except RuntimeError:
            return
        self.scrobbler.tick(key, self.trakt_ref if key else None, paused, position, total)

    def watch_resume(self, player):
        """Clear the plugin's resume flag once playback runs near its target, or after a while."""
        target = HOME.getProperty(RESUMING)
        if not target or self.skips.switch:  # while the next episode starts, the old one still plays
            self.resume_seen = None
            return
        now = time.monotonic()
        if self.resume_seen is None:
            self.resume_seen = now
        done = now - self.resume_seen > RESUME_WAIT
        if not done and player.isPlayingVideo() and not holds("Player.Paused"):
            try:
                done = player.getTime() >= float(target) - RESUME_NEAR
            except (RuntimeError, ValueError):
                done = True
        if done:
            HOME.clearProperty(RESUMING)
            self.resume_seen = None

    # ----- a file ----------------------------------------------------------------------

    def begin(self, playing_file, player):
        """A new file plays (JellyCon's item, the next episode, or any other video)."""
        self.file = playing_file
        self.server_file = bool(self.scrobbler) and from_server(playing_file)
        if self.texts is None:
            self.texts = plugin_texts()
        self.choices.decimal = self.texts.decimal
        now = jellycon_now(playing_file)
        self.skips.begin(now.get("item_id") if now else None, player, now.get("source_id") if now else None)
        self.choices.reset(jellycon=bool(now))
        self.passthrough.forget()
        self.ai.reset()
        # The episode the last one said came next: its series is known before any look-up
        if now and self.next_id and now.get("item_id") == self.next_id and self.series:
            self.choices.item("episode", self.series)
        self.method = playing.method(now.get("playback_type")) if now else ""
        self.quality = ""
        if self.timer.mode == "end" or time.monotonic() - self.stopped_at > KEEP_ACROSS:
            self.timer.cancel()
        self.stopping = False
        self.still_there_on = setting("still_there")
        self.state = {}
        self.tracks_seen = None
        self.chapter_label = None

    # ----- the item --------------------------------------------------------------------

    def plugin_texts(self):
        if self.texts is None:
            self.texts = plugin_texts()
        return self.texts

    def start(self, item_id, player):
        self.forget_item()
        self.item_id = item_id
        self.ai.begin(item_id, jellycon_now(self.file).get("source_id"))
        self.last_item_id = item_id
        self.streak.started(item_id, time.monotonic(), xbmc.getGlobalIdleTime())
        try:
            total = player.getTotalTime()
        except RuntimeError:
            total = 0
        threading.Thread(target=self.look_up, args=(item_id, total), name="kodyfin-nowplaying", daemon=True).start()

    def look_up(self, item_id, total=0):
        """The item's description, and its skips in a thread of their own once the item, its series
        and its next episode are known (total: the file's length as Kodi plays it)."""
        started = time.monotonic()
        api = self.client()
        if not api:
            return
        try:
            if self.texts is None:
                self.texts = plugin_texts()
            item = api.item(item_id)
            series_id = item.get("SeriesId") if item.get("Type") == "Episode" else None
            # The Episodios panel's season, asked for with the rest
            season_id = item.get("SeasonId") if series_id else None
            seasons = jobs.Job(api.seasons, series_id) if season_id else None
            season_items = jobs.Job(api.season_episodes, series_id, season_id) if season_id else None
            marks = None
            if series_id:
                series = jobs.Job(api.brief, series_id)
                following = jobs.Job(api.episodes_from, series_id, item_id)
                next_episode = playing.following(following.result(), item_id)
                entry = filler.load(xbmcvfs.translatePath(FILLER_PATH), serverindex.fingerprint(api)).get(series_id)
                marks = filler.marks_of(entry)
                next_episode, skipped = self.past_filler(api, entry, series_id, item_id, next_episode)
                threading.Thread(target=self.skips.look_up, args=(api, item, series.result(), next_episode, self.texts,
                                                                  total, skipped), name="kodyfin-skips", daemon=True).start()
                values = playing.describe(item, self.texts, series.result())
                next_id, ticks = playing.resume_point(next_episode)
                next_line = playing.episode_line(next_episode, self.texts)
                self.end.prepare(item, series.result(), last=next_episode is None)
            else:
                threading.Thread(target=self.skips.look_up, args=(api, item, None, None, self.texts, total),
                                 name="kodyfin-skips", daemon=True).start()
                values, next_id, ticks, next_line = playing.describe(item, self.texts), None, 0, ""
                self.end.prepare(item)
            values.update(next=next_id or "", nextticks=str(ticks) if next_id else "", nextline=next_line)
            search = playing.search_ids(item, series.result() if series_id else None)
            cast_tmdb = self.cast_tmdb(api, item)
            values.update(playing.cast_rows(item, self.texts, api.image_url, series.result() if series_id else None,
                                            cast_tmdb, cast_names(item, cast_tmdb)))
            values["logo"] = self.pause_logo(api, item)
            values["_trakt"] = trakt.media(item, series.result() if series_id else None)  # not a property
            values["_sources"] = item.get("MediaSources") or []  # the AI subtitles' source tracks
            values["_aititle"] = aisubs.title_of(item, series.result() if series_id else None)
            values["_runtime"] = item.get("RunTimeTicks") or 0
            values["_art"] = present.artwork(item, api.image_url)[0].get("fanart") or ""  # the phone's second screen
            others = playing.other_versions(item, 0 if series_id else self.other_copies(item_id))
            values["versions"] = str(others) if others else ""
            values["_filler"] = marks or {}
            if season_id:
                values["_episodes"] = self.episodes_panel(api, item, seasons, season_items, marks)
        except jellyfin.JellyfinError as error:
            log("now playing: " + str(error), xbmc.LOGWARNING)
            return
        except Exception:  # a bug must not end the service
            log("now playing: " + traceback.format_exc(), xbmc.LOGERROR)
            return
        with self.lock:
            self.found = (item_id, values, search)
        log("now playing: described in {:.2f} s".format(time.monotonic() - started))

    def past_filler(self, api, entry, series_id, item_id, next_episode):
        """With Saltar episodios de relleno on: (the next episode, the card's quiet line) past the filler
        and recaps that follow the episode playing, when it is not one itself (kodyfin.filler's runs);
        else (next_episode, ""). The server is asked for the episodes between, which must be the run's
        as the daily work saw them: should they differ, nothing is skipped."""
        self.skips.filler_ahead = None
        run = filler.run_after(entry, item_id) if next_episode else None
        if not run or run["ids"][0] != next_episode.get("Id") or not filler_skip_on():
            return next_episode, ""
        try:
            listed = api.episodes_from(series_id, item_id, limit=len(run["ids"]) + 2)
        except jellyfin.JellyfinError as error:
            log("filler: " + str(error), xbmc.LOGWARNING)
            return next_episode, ""
        ids = [episode.get("Id") for episode in listed]
        if ids[1:] != run["ids"] + [run["after"]]:
            log("filler: the series' episodes changed since the marks were made: nothing skipped")
            return next_episode, ""
        log("filler: {} episodes skipped, next {}".format(len(run["ids"]), run["after"][:8]))
        self.skips.filler_ahead = (len(run["ids"]), sum((episode.get("RunTimeTicks") or 0) / 1e7
                                                        for episode in listed[1:-1]))
        return listed[-1], filler.skipped_text(run, filler_texts())

    def tell_kodi(self, search, player):
        """The item's ids, year and original title in the video tag of what plays, for Kodi's
        subtitle search (kodyfin.playing.search_ids): OpenSubtitles' add-on finds a film by its IMDb
        or TMDb id and an episode by its own (Kodi's uniqueids imdbepisode and tmdbepisode), else by
        title, and JellyCon gives Kodi the title, the series' name and the episode only. Kodi's
        updateInfoTag (Kodi 20 on) replaces the whole tag of the item playing, when the path
        matches, so the new one starts from what Kodi has; a tag Kodi has bare (a file JellyCon did
        not describe) takes the server's title, series and episode too."""
        if not search or not (search["ids"] or search["year"] or search["original"]):
            return
        if not hasattr(player, "updateInfoTag"):
            return
        try:
            playing_file = player.getPlayingFile()
            current = player.getVideoInfoTag()
            entry = xbmcgui.ListItem(path=playing_file, offscreen=True)
            tag = entry.getVideoInfoTag()
            bare = not current.getTVShowTitle() and search["show"]
            tag.setTitle(search["title"] if bare else current.getTitle())
            tag.setMediaType("episode" if bare else current.getMediaType())
            tag.setPlot(current.getPlot())
            tag.setPlotOutline(current.getPlotOutline())  # JellyCon's "jellyfin_id:..."
            tag.setTvShowTitle(search["show"] if bare else current.getTVShowTitle())
            tag.setFilenameAndPath(current.getFilenameAndPath())
            season = search["season"] if bare else current.getSeason()
            number = search["episode"] if bare else current.getEpisode()
            if season is not None and season > -1:
                tag.setSeason(season)
            if number is not None and number > -1:
                tag.setEpisode(number)
            if search["original"]:
                tag.setOriginalTitle(search["original"])
            if search["year"]:
                tag.setYear(search["year"])
            ids = search["ids"]
            if ids:
                tag.setUniqueIDs(ids, "imdb" if "imdb" in ids else next(iter(ids)))
                if "imdb" in ids:
                    tag.setIMDBNumber(ids["imdb"])
            player.updateInfoTag(entry)
        except (RuntimeError, TypeError, AttributeError) as error:
            log("subtitle search ids: " + str(error), xbmc.LOGWARNING)

    def cast_tmdb(self, api, item):
        """{server id: TMDb id} of the people in Reparto, in one request, so their person pages open
        as the item pages' Reparto opens them (router.cast_row); {} when the server does not say."""
        from kodyfin import duplicates
        people = [person["Id"] for person in item.get("People") or []
                  if person.get("Type") in ("Actor", "GuestStar") and person.get("Name") and person.get("Id")]
        people = people[:playing.CAST_ROWS]
        try:
            ids = api.provider_ids(people)
        except jellyfin.JellyfinError as error:
            log("now playing: the cast's TMDb ids: " + str(error), xbmc.LOGWARNING)
            return {}
        return {person: duplicates.provider_id({"ProviderIds": providers}, "Tmdb") for person, providers in ids.items()}

    def pause_logo(self, api, item):
        """The pause screen's clear logo, unless it is too dark for our ground: measured once from a
        small PNG and kept with the plugin's measures (logos.json)."""
        owner, tag = present.logo_ref(item)
        if not owner or not tag:
            return ""
        measured = read_json(LOGOS_PATH)
        measured = measured if isinstance(measured, dict) else {}
        if tag not in measured:
            try:
                png = api.fetch(api.image_url(owner, "Logo", tag, maxWidth=80, format="Png"))
            except jellyfin.JellyfinError:
                return ""
            measured[tag] = logo.luminance(png)
            path = xbmcvfs.translatePath(LOGOS_PATH)
            try:
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path + ".tmp", "w", encoding="utf-8") as stored:
                    json.dump(measured, stored)
                os.replace(path + ".tmp", path)
            except OSError:
                pass
        value = measured.get(tag)
        dark = {tag} if value is not None and value < logo.DARK else set()
        return playing.logo_url(item, api.image_url, dark)

    def other_copies(self, item_id):
        """The film's copies in the other libraries kodyfin shows (the server index's group)."""
        index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH))
        if not index:
            return 0
        try:
            members = index.members(item_id)
        except Exception:  # sqlite3.Error: a broken index must not stop the description
            return 0
        finally:
            index.close()
        views = read_json(VIEWS_PATH)
        hidden = rows.hidden_ids(views) if isinstance(views, list) else set()
        return len([member for member in members if member.id != item_id and member.library not in hidden])

    def episodes_panel(self, api, item, seasons, items, marks=None):
        """The Episodios panel's first values: the season of the episode playing (the look-up's
        thread, from its two requests), with RELLENO and RESUMEN where marks say (kodyfin.filler). The
        seasons and episodes are kept for Left and Right on its season row. None when the server did
        not answer: the rest of the description stands."""
        try:
            seasons, items = seasons.result(), items.result()
        except jellyfin.JellyfinError as error:
            log("episodes panel: " + str(error), xbmc.LOGWARNING)
            return None
        listed = pages.season_list(seasons, self.texts)
        ids = [season.id for season in listed]
        at = ids.index(item.get("SeasonId")) if item.get("SeasonId") in ids else -1
        values = playing.season_row(listed, at, self.texts)
        if marks and self.filler_words is None:
            self.filler_words = filler_texts()
        values.update(playing.episode_rows(items, self.texts, api.image_url, item.get("Id"), marks, self.filler_words))
        return listed, at, items, values

    def publish(self, values):
        for key in DESCRIBED:
            self.set(key, values.get(key, ""))
        self.filler_marks = values.get("_filler") or {}
        panel = values.get("_episodes")
        if panel:
            self.seasons, self.season_playing, items, rows = panel
            self.season_shown = self.season_playing
            self.season_items = {self.seasons[self.season_playing].id: items} if self.season_playing >= 0 else {}
            for key in EPISODES:
                self.set(key, rows.get(key, ""))
        self.kind = values.get("kind") or None
        self.next_id = values.get("next") or None
        self.series = values.get("series") or None
        self.trakt_ref = values.get("_trakt")
        self.phone_art = values.get("_art") or ""
        self.ai.described(values.get("id"), values.get("_sources"), values.get("_aititle"), values.get("_runtime"))
        self.choices.item(self.kind, self.series)
        self.streak.next_known(self.next_id)
        if self.soundbar and self.kind and values.get("id"):
            self.soundbar.started(self.kind, values.get("id"))

    # ----- chapters ----------------------------------------------------------------------

    def show_chapters(self, player):
        """The file's chapters as the seek bar's ticks and the Capítulos panel's rows (when Kodi's
        own label for them changes), and which one plays (on each look)."""
        label = xbmc.getInfoLabel("Player.Chapters")
        edges = self.skips.edges()  # chapters of segments (Intro, Credits) are drawn as their bands
        if (label, edges) != self.chapter_label:
            self.chapter_label = (label, edges)
            self.set("chapters", chapters.marks(label, segments=edges))
            try:
                total = player.getTotalTime()
            except RuntimeError:
                total = 0
            # Kodi 22 names them; Kodi 21 answers that it has no such method
            answer = rpc("Player.GetChapters", {"playerid": 1}) if label else None
            if self.texts is None:
                self.texts = plugin_texts()
            for key, value in chapters.panel(chapters.listed(answer, label, total), self.texts.chapter_number).items():
                self.set(key, value)
        try:
            now = int(xbmc.getInfoLabel("Player.Chapter") or 0)
        except ValueError:
            now = 0
        self.set("chat", str(now - 1) if now > 0 and HOME.getProperty(PREFIX + "ccount") else "")

    def jump_chapter(self, place):
        """OK on a row of the Capítulos panel (its NotifyAll, 1 first): playback goes to that
        chapter's start, half a second in, as Kodi 22 gives the starts in whole seconds, and plays
        from there, as a pick plays what it picks (a video paused before plays on)."""
        start = HOME.getProperty("{}c{}.start".format(PREFIX, place))
        player = self.player or xbmc.Player()
        try:
            player.seekTime(float(start) + 0.5)
        except (ValueError, RuntimeError):
            return
        if holds("Player.Paused"):
            player.pause()  # a toggle

    # ----- the Episodios panel -------------------------------------------------------------------

    def show_season(self, step):
        """Left (-1) or Right (+1) on the panel's season row, or back to the season playing (0):
        its episodes, fetched once while this episode plays, in a thread so the loop goes on."""
        target = self.season_playing if step == 0 else self.season_shown + step
        if not 0 <= target < len(self.seasons) or target == self.season_shown:
            return
        before, self.season_shown = self.season_shown, target
        threading.Thread(target=self.publish_season, args=(self.seasons, target, before, self.item_id),
                         name="kodyfin-season", daemon=True).start()

    def publish_season(self, seasons, target, before, item_id):
        """The season at `target` of `seasons` on the panel; should the server not answer, the
        season row stays where it was (`before`)."""
        season_id = seasons[target].id
        items = self.season_items.get(season_id)
        api = self.client()
        if items is None and api:
            try:
                items = api.season_episodes(self.series, season_id)
                self.season_items[season_id] = items
            except jellyfin.JellyfinError as error:
                log("episodes panel: " + str(error), xbmc.LOGWARNING)
        if target != self.season_shown or item_id != self.item_id:
            return  # another press, or another episode, came meanwhile
        if items is None or not api:
            self.season_shown = before
            return
        rows = playing.season_row(seasons, target, self.texts)
        if self.filler_marks and self.filler_words is None:
            self.filler_words = filler_texts()
        rows.update(playing.episode_rows(items, self.texts, api.image_url, item_id, self.filler_marks,
                                         self.filler_words))
        for key in EPISODES:
            self.set(key, rows.get(key, ""))

    def play_episode(self, place):
        """OK on a row of the Episodios panel (1 first): another episode puts itself on, from where
        it was left, under the cover the next episode starts with; the one playing does nothing."""
        episode_id = HOME.getProperty("{}e{}.id".format(PREFIX, place))
        if not episode_id or episode_id == self.item_id:
            return
        ticks = HOME.getProperty("{}e{}.ticks".format(PREFIX, place))
        log("episodes panel: {}".format(episode_id[:8]))
        self.skips.switch_to(self.player or xbmc.Player(), episode_id, int(ticks) if ticks.isdigit() else 0)

    # ----- how it plays, and the end --------------------------------------------------------

    def show_quality(self):
        """The picture Kodi gets, for the Info panel's line: '4K HDR', '1080p'... once it knows."""
        if not self.quality:
            self.quality = playing.quality_text(xbmc.getInfoLabel("VideoPlayer.VideoResolution"),
                                                xbmc.getInfoLabel("VideoPlayer.HdrType"))

    def asking(self):
        """¿Sigues ahí?: the episode on show is the third in a row with no key, and one follows."""
        return bool(self.still_there_on and self.kind == "episode" and self.next_id
                    and self.streak.asking(time.monotonic(), xbmc.getGlobalIdleTime()))

    def watch_end(self, player):
        """¿Sigues ahí? unanswered: playback stops at the episode's end, so nothing plays next and Kodi
        stays idle (the TV then sleeps by itself). The Temporizador's end is watch_timer's."""
        if self.stopping or self.kind != "episode" or not self.asking():
            return
        try:
            position, total = player.getTime(), player.getTotalTime()
        except RuntimeError:
            return
        if watching.at_end(position, total):
            self.stopping = True
            log("playback stops at the end of the episode (¿Sigues ahí?)")
            player.stop()

    def watch_timer(self, player):
        """The Temporizador while a video plays: the moon's minutes, the toast a minute before (any key
        since cancels it), the picture faded to black, then playback stopped and the device asleep."""
        if not self.timer.armed or self.stopping or not player.isPlayingVideo():
            return
        try:
            position, total = player.getTime(), player.getTotalTime()
        except RuntimeError:
            return
        now = time.monotonic()
        if self.timer.keyed(now, xbmc.getGlobalIdleTime()):
            xbmc.executebuiltin("Dialog.Close(notification,true)")
            self.set("sleep", "")
            self.set("sleepleft", "")
            log("Temporizador: a key after its warning, off")
            return
        if self.timer.warn(now, position, total):
            # One line: Kodi's toast with the line as its heading (no commas in it: the builtin splits on them)
            xbmc.executebuiltin("Notification({},,8000)".format(service_string(SLEEP_WARNING).replace(",", " ")))
        self.set("sleepleft", self.moon(now, position, total))
        if self.timer.fading(now, position, total):
            self.set("sleepfade", "1")
        if self.timer.due(now, position, total):
            self.stopping = True
            log("Temporizador: playback stops and the device sleeps")
            player.stop()
            self.timer.cancel()
            self.go_to_sleep()

    def moon(self, now, position, total):
        """The OSD's moon: the minutes left ("23 min"), or "at the end" before its length is near."""
        minutes = self.timer.minutes_left(now, position, total)
        if self.timer.mode == "end" and (minutes is None or minutes > 60):
            return service_string(SLEEP_AT_END)
        return "{} min".format(minutes) if minutes is not None else ""

    def go_to_sleep(self):
        """The device to sleep through the companion (its LaunchActivity, nothing playing now: the moment
        it takes over Kodi is unseen), which its accessibility service does without a key; else, or if
        the device is still awake SLEEP_CHECK later, Kodyfin's screensaver, never Inicio left on."""
        status = companion.read_status(companion.COMPANION_FOLDER)
        if (status is not None and status.code >= COMPANION_SLEEPS_FROM
                and companion.syncs_itself(status, time.time())):
            xbmc.executebuiltin("StartAndroidActivity({})".format(companion.companion_target("sleep", now=1)))
            self.sleep_check_at = time.monotonic() + SLEEP_CHECK
            log("Temporizador: the companion puts the device to sleep")
        else:
            xbmc.executebuiltin("ActivateScreensaver")
            log("Temporizador: no companion that sleeps the device: the screensaver")

    def check_asleep(self):
        """Still awake SLEEP_CHECK after asking the companion (the loop never stood still meanwhile, as it
        does while the device sleeps): Kodyfin's screensaver."""
        now = time.monotonic()
        stood_still = now - self.last_look > 5.0
        self.last_look = now
        if not self.sleep_check_at:
            return
        if stood_still:
            self.sleep_check_at = 0.0  # the device slept
        elif now >= self.sleep_check_at:
            self.sleep_check_at = 0.0
            xbmc.executebuiltin("ActivateScreensaver")
            log("Temporizador: the device is still awake: the screensaver")

    def set_timer(self, choice):
        """The OSD's Temporizador (the plugin's sleepmenu): a choice of sleeptimer.CHOICES."""
        if not xbmc.Player().isPlayingVideo():
            return
        self.timer.arm(choice, time.monotonic())
        self.set("sleep", "1" if self.timer.mode == "end" else "")
        self.set("sleepleft", "" if not self.timer.armed else self.moon(time.monotonic(), None, None))
        self.set("sleepfade", "")
        log("Temporizador: {}".format(choice))

    def show_session(self):
        values = self.choices.properties()
        values.update(sleep="1" if self.timer.mode == "end" else "", stillthere="1" if self.asking() else "",
                      method=self.method, quality=self.quality)
        for key, value in values.items():
            self.set(key, value)

    # ----- tracks ----------------------------------------------------------------------

    def show_tracks(self):
        seen = (xbmc.getInfoLabel("VideoPlayer.AudioLanguage"), xbmc.getInfoLabel("VideoPlayer.AudioChannels"),
                xbmc.getInfoLabel("VideoPlayer.AudioCodec"), xbmc.getInfoLabel("VideoPlayer.SubtitlesLanguage"),
                holds("VideoPlayer.SubtitlesEnabled"))
        now = time.monotonic()
        due = self.recheck_at and now >= self.recheck_at
        if (seen == self.tracks_seen and now - self.tracks_checked < RECHECK_TRACKS and not due
                and not self.choices.due()):
            return
        if due:
            self.recheck_at = 0
        self.tracks_seen, self.tracks_checked = seen, now
        if self.words is None:
            self.words = track_words()
        try:
            video = video_player()
            self.video_id = video
            if video is None:
                return
            state = rpc("Player.GetProperties", {"playerid": video, "properties": [
                "currentaudiostream", "audiostreams", "currentsubtitle", "subtitles", "subtitleenabled"]}) or {}
            # How the file starts, once Kodi lists its streams (and a JellyCon item is known); a
            # video that never lists any is left as it is
            if self.choices.due():
                if state.get("audiostreams") or state.get("subtitles"):
                    if self.choices.apply(state, video):
                        self.tracks_seen = None
                        self.recheck_at = now + 1.0
                    if self.choices.rule_wanted:
                        self.ai.auto(state.get("currentaudiostream"))
                elif now - self.choices.since > NO_STREAMS:
                    self.choices.applied = True
        except (ValueError, TypeError, KeyError, StopIteration) as error:
            log("tracks: " + str(error), xbmc.LOGWARNING)
            return
        self.state = state
        audio = state.get("currentaudiostream") or None
        subtitle = state.get("currentsubtitle") or None
        subtitle = subtitle if subtitle and subtitle.get("language") is not None else None
        enabled = bool(state.get("subtitleenabled"))
        self.set("audio", tracks.audio_value(audio, self.words))
        self.set("subtitles", tracks.subtitle_value(subtitle, enabled, self.words))
        self.show_rows("a", tracks.audio_rows(state.get("audiostreams"), audio, self.words), 1, tracks.AUDIO_ROWS)
        first = (self.choices.language, tracks.language_key((audio or {}).get("language")))
        # The translated track has its own row (show_ai): Kodi's entry for its file is left out, and
        # while it is the one in use no other row is
        listed = [stream for stream in state.get("subtitles") or [] if not aisubs.is_ours(stream)]
        found = tracks.subtitle_rows(listed, subtitle, enabled, self.words, first)
        # (With subtitles off, ours may stay Kodi's track: Desactivados is the row in use then)
        if self.ai.selected(state) or (aisubs.is_ours(subtitle) and enabled):
            found = [row._replace(on=False) for row in found]
        self.show_rows("s", found, 0, tracks.SUBTITLE_ROWS)

    def show_rows(self, kind, rows_found, first, places):
        """The panel's rows of one kind (a or s) from place `first` on, with their count and the
        position of the one in use, emptied values first (tracks.panel_properties); the picks map
        positions back to Kodi's indexes. The row in use is where the panel opens (afocus)."""
        values = tracks.panel_properties(kind, rows_found, first, places)
        for key, value in values:
            self.set(key, value)
        position = dict(values).get(kind + "on", "")
        base = AUDIO_ROW if kind == "a" else SUBTITLE_ROW
        self.set(kind + "focus", str(base + first + int(position)) if position else "")
        if kind == "a":
            self.audio_indexes = [row.index for row in rows_found]
        else:
            self.subtitle_indexes = [row.index for row in rows_found]

    def pick(self, kind, position):
        """A row picked in the tracks panel (NotifyAll from the skin): audio rows count from 1,
        subtitle rows from 0, which turns subtitles off. Kept for the series (choices.py)."""
        try:
            video = video_player()
            if video is None:
                return
            if kind == "audio" and 1 <= position <= len(self.audio_indexes):
                index = self.audio_indexes[position - 1]
                stream = next((s for s in self.state.get("audiostreams") or [] if s.get("index") == index), None)
                self.passthrough.prepare(stream)  # it opens passed through or decoded, as the rule says
                rpc("Player.SetAudioStream", {"playerid": video, "stream": index})
                if stream:
                    self.choices.picked_audio(stream, self.state, video)
            elif kind == "subtitles" and position == 0:
                self.ai.unwanted()
                rpc("Player.SetSubtitle", {"playerid": video, "subtitle": "off"})
                self.choices.picked_subtitles_track(None, False)
            elif kind == "subtitles" and 0 < position < len(self.subtitle_indexes):
                self.ai.unwanted()
                index = self.subtitle_indexes[position]
                rpc("Player.SetSubtitle", {"playerid": video, "subtitle": index, "enable": True})
                stream = next((s for s in self.state.get("subtitles") or [] if s.get("index") == index), None)
                self.choices.picked_subtitles_track(stream, True)
            else:
                return
        except (ValueError, TypeError, KeyError) as error:
            log("tracks: " + str(error), xbmc.LOGWARNING)
        # Read them again on the next tick, and once more a second later: Kodi applies the switch
        # on its player's thread, so JSON-RPC can still give the old tracks at first
        self.tracks_seen = None
        self.recheck_at = time.monotonic() + 1.0

    def show_ai(self, player, hint):
        """The row of the subtitles translated by Gemini (aisubs.py), and what is new of them for
        Kodi. Returns the sooner of hint and the translation's own (seconds), or None."""
        wait = None
        try:
            wait = self.ai.tick(player, self.state, self.choices.subtitle_delay)
        except Exception:  # a bug must not stop the rest of the look
            log("ai subtitles: " + traceback.format_exc(), xbmc.LOGERROR)
        if self.ai.reloaded:  # Kodi lists the file as ours now: its streams are read again
            self.ai.reloaded = False
            self.tracks_seen = None
            self.recheck_at = time.monotonic() + 1.0
        if self.words is None:
            self.words = track_words()
        if self.strings is None:
            self.strings = xbmcaddon.Addon()
        for key, value in self.ai.properties(self.state, self.words, self.strings).items():
            self.set(key, value)
        if self.ai.selected(self.state):
            self.set("sfocus", str(AI_ROW))
        elif HOME.getProperty(PREFIX + "sfocus") == str(AI_ROW):
            self.tracks_seen = None  # the row in use is another one again: show_tracks says which
        if wait is None:
            return hint
        return wait if hint is None else min(hint, wait)

    def pick_ai(self):
        """Español · traducidos con IA picked in the panel: shown from now on, kept for the series as
        Spanish subtitles. Until its first lines are translated, Kodi's other subtitles go."""
        player = self.player or xbmc.Player()
        if not self.ai.pick(player):
            return
        self.choices.picked_subtitles_track({"language": "spa", "name": aisubs.KODI_NAME}, True)
        current = self.state.get("currentsubtitle") or {}
        if not self.ai.loaded and self.state.get("subtitleenabled") and not aisubs.is_ours(current):
            video = video_player()
            if video is not None:
                rpc("Player.SetSubtitle", {"playerid": video, "subtitle": "off"})
        self.tracks_seen = None
        self.recheck_at = time.monotonic() + 1.0

    def on_seek(self, position):
        """Kodi's OnPlayBackSeek, in seconds."""
        if self.player:
            self.skips.seeked(position, self.player)
            try:
                self.skips.publish(self.player.getTime())
            except RuntimeError:
                pass

    def on_notification(self, sender, method, data):
        """The skin's NotifyAll(service.kodyfin,...): audio.N and subtitles.N (a row picked),
        subtitles.ai (Español · traducidos con IA), delay.audio.up/down/zero and
        delay.subtitles.up/down/zero, remember and sleep (the switches); chapter.N (Capítulos),
        season.previous, season.next and episode.N (Episodios), osd.closed (the OSD's Episodios goes
        back to the season playing); the skips' skip.<kind>,
        skip.back.<kind>, skip.undo, next.now and next.hide; end.hide (Back on the end panel)."""
        if sender != "service.kodyfin":
            return
        name = method.replace("Other.", "", 1)
        kind, _, rest = name.partition(".")
        if kind in ("skip", "next", "end"):
            player = self.player or xbmc.Player()
            if self.skips.pressed(name, player):
                try:
                    self.skips.publish(player.getTime())
                except RuntimeError:
                    pass
            return
        if kind in ("audio", "subtitles") and rest.isdigit():
            self.pick(kind, int(rest))
        elif name == "subtitles.ai":
            self.pick_ai()
        elif kind == "delay":
            which, _, how = rest.partition(".")
            video = video_player() if which in ("audio", "subtitles") and how in ("up", "down", "zero") else None
            if video is not None:
                self.choices.step(which, how, video)
        elif name == "remember":
            self.choices.toggle_remember(self.state)
        elif kind == "sleep" and rest in sleeptimer.CHOICES:
            self.set_timer(rest)
        elif kind == "chapter" and rest.isdigit():
            self.jump_chapter(int(rest))
            return
        elif kind == "season" and rest in ("previous", "next"):
            self.show_season(-1 if rest == "previous" else 1)
            return
        elif kind == "episode" and rest.isdigit():
            self.play_episode(int(rest))
            return
        elif name == "osd.closed":
            self.show_season(0)
            return
        else:
            return
        self.show_session()

    # ----- properties ------------------------------------------------------------------

    def set(self, key, value):
        """A property, written only when it changes: the loop sets some of them twice a second.
        It compares with the property itself, so whatever else wrote there is put right (HOME reads
        back what was written until Kodi has run it)."""
        if HOME.getProperty(PREFIX + key) == value:
            return
        if value:
            HOME.setProperty(PREFIX + key, value)
        else:
            HOME.clearProperty(PREFIX + key)

    def forget_item(self):
        """What was said of the last item (its description, chapters and end panel), as another one
        starts."""
        HOME.clear(PREFIX + key for key in DESCRIBED + MARKS + EPISODES)
        self.seasons, self.season_items = [], {}
        self.season_shown = self.season_playing = -1
        self.filler_marks = {}
        self.end.clear()
        self.item_id = None
        self.trakt_ref = None
        self.phone_art = ""
        self.chapter_label = None
        with self.lock:
            self.found = None

    def clear(self):
        """Playback stopped: everything goes, but the episodes in a row and the last item's next."""
        if self.scrobbler:
            self.scrobbler.stop()
        self.playlog.stop()
        if self.soundbar:
            self.soundbar.stopped()
        self.server_file = False
        self.skips.stop()
        self.ai.stop()
        Skips.clear_properties()
        self.forget_item()
        HOME.clear(PREFIX + key for key in TRACKS + SESSION)
        self.tracks_seen = None
        self.state = {}
        self.file = None
        self.kind = None
        self.stopped_at = time.monotonic()  # a timer of minutes goes on only into what starts right after
        self.stopping = False
        self.method = ""
        self.quality = ""
