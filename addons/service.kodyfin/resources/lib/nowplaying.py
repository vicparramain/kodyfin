"""What plays, for the player's OSD: Window(Home) properties kodyfin.np.* (PlayerIncludes.xml).

- What JellyCon plays: it sets Window(Home).Property(plugin.video.jellycon-currently_playing_id)
  once it has told the server that playback started, and clears it on stop. For each new id,
  one look-up in a thread of its own: the item with its people; for an episode its series and
  the episodes from it on (Siguiente episodio, seasons included); and the item's media
  segments. The loop then publishes the result (kodyfin.playing, kodyfin.segments).
- The audio and subtitle tracks in use, for any video: Kodi's labels are read on each tick,
  which is cheap, and when they change JSON-RPC gives the streams with their flags (Python's
  player API only has their names).
- Everything clears when playback stops.
"""

import json
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcgui

from kodyfin import jellyfin, jobs, pages, playing, present, segments, tracks

HOME = xbmcgui.Window(10000)
JELLYCON_ID = "plugin.video.jellycon-currently_playing_id"
PLUGIN = "plugin.video.kodyfin"
PREFIX = "kodyfin.np."
DESCRIBED = (("id", "kind", "series", "title", "line", "eyebrow", "heading", "rating", "meta", "age", "agew", "facts",
              "plot", "plotlines", "cast", "next", "nextticks", "nextline", "pcount")
             + tuple("p{}{}".format(place, part) for place in range(1, playing.CAST_ROWS + 1)
                     for part in ("", ".role", ".photo", ".initials", ".tone")))
# The seek bar's marks, and the segment playing for JellyCon's skip button (SkipDialog.xml)
MARKS = ("segments", "mark", "credits", "skip", "skipleft") + tuple("markx{}".format(k) for k in range(segments.BITS))
# The pills' values, then the tracks panel's rows (mockup 09): a1 to a8 and s0 (off) to s15, each
# with .detail and .on; acount and aon, scount and son: how many rows and which plays
TRACKS = (("audio", "subtitles", "acount", "aon", "scount", "son")
          + tuple("a{}{}".format(k, part) for k in range(1, tracks.AUDIO_ROWS + 1) for part in ("", ".detail", ".on"))
          + tuple("s{}{}".format(k, part) for k in range(tracks.SUBTITLE_ROWS) for part in ("", ".detail", ".on")))
RECHECK_TRACKS = 5.0  # seconds: JSON-RPC once in a while too, for a change the labels do not show
# The plugin's play action sets this to where a resume goes (seconds); the skin covers the video
# meanwhile, as JellyCon starts at 0, pauses and seeks. It clears once playback runs near there
# (JellyCon lands 15 s before), or after a while whatever happens.
RESUMING = "kodyfin.resuming"
RESUME_NEAR = 30
RESUME_WAIT = 45.0

# plugin.video.kodyfin's strings these texts use (its router's TEXT_IDS): one translation for both
PLUGIN_TEXTS = {"movie": 30001, "show": 30002, "season_episode": 30004, "episode_ref": 30005, "minutes": 30007,
                "hours_minutes": 30008, "hours": 30231, "decimal": 30010, "aired": 30025, "date": 30026, "months": 30027,
                "directed": 30028, "written": 30029, "role": 30030,
                # The Reparto panel's roles (kodyfin.roles), as the item pages say them
                "as_himself": 30220, "as_herself": 30221, "host": 30222, "cohost": 30223, "narrator": 30224,
                "voice": 30225, "voiced": 30226, "additional_voices": 30227, "judge": 30228,
                "contestant": 30229, "various": 30230}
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


def track_words():
    addon = xbmcaddon.Addon()
    words = tracks.Words({key: addon.getLocalizedString(LANGUAGES_FROM + offset)
                          for offset, key in enumerate(tracks.LANGUAGES)})
    for name, string_id in WORD_IDS.items():
        value = addon.getLocalizedString(string_id)
        if value:
            setattr(words, name, value)
    return words


def video_player():
    """The id of Kodi's video player, None when no video plays."""
    return next((p["playerid"] for p in rpc("Player.GetActivePlayers") or [] if p.get("type") == "video"), None)


def rpc(method, params=None):
    reply = json.loads(xbmc.executeJSONRPC(json.dumps({"jsonrpc": "2.0", "id": 1, "method": method,
                                                         "params": params or {}})))
    return reply.get("result")


class NowPlaying(object):
    """Call tick() from the service's loop; client() gives a Jellyfin client or None."""

    def __init__(self, client):
        self.client = client
        self.item_id = None  # JellyCon's id we describe, or look up
        self.last_item_id = None  # what played last, for the service once playback stops
        self.found = None  # (item id, properties, segments) from the look-up thread
        self.lock = threading.Lock()
        self.segments = []
        self.marked_for = 0  # the length the marks were worked out for
        self.tracks_seen = None
        self.tracks_checked = 0
        self.recheck_at = 0  # a second read after a pick
        self.audio_indexes = []  # Kodi's index of each audio row, a1 first
        self.subtitle_indexes = []  # of each subtitle row, s0 (off, None) first
        self.texts = None
        self.words = None
        self.resume_seen = None  # when the plugin's resume flag was first seen

    def tick(self, player):
        self.watch_resume(player)
        if not player.isPlayingVideo():
            if self.item_id or self.tracks_seen:
                self.clear()
            return
        playing_id = HOME.getProperty(JELLYCON_ID)
        if playing_id and playing_id != self.item_id:
            self.start(playing_id)
        with self.lock:
            found, self.found = self.found, None
        if found and found[0] == self.item_id:
            self.publish(found[1])
            self.segments = found[2]
            self.marked_for = 0
        self.mark(player)
        self.show_segment(player)
        self.show_tracks()

    def watch_resume(self, player):
        """Clear the plugin's resume flag once playback runs near its target, or after a while."""
        target = HOME.getProperty(RESUMING)
        if not target:
            self.resume_seen = None
            return
        now = time.monotonic()
        if self.resume_seen is None:
            self.resume_seen = now
        done = now - self.resume_seen > RESUME_WAIT
        if not done and player.isPlayingVideo() and not xbmc.getCondVisibility("Player.Paused"):
            try:
                done = player.getTime() >= float(target) - RESUME_NEAR
            except (RuntimeError, ValueError):
                done = True
        if done:
            HOME.clearProperty(RESUMING)
            self.resume_seen = None

    # ----- the item --------------------------------------------------------------------

    def start(self, item_id):
        self.clear()
        self.item_id = item_id
        self.last_item_id = item_id
        threading.Thread(target=self.look_up, args=(item_id,), name="kodyfin-nowplaying", daemon=True).start()

    def look_up(self, item_id):
        started = time.monotonic()
        api = self.client()
        if not api:
            return
        try:
            if self.texts is None:
                self.texts = plugin_texts()
            item = api.item(item_id)
            found_segments = jobs.Job(api.segments, item_id)
            series_id = item.get("SeriesId") if item.get("Type") == "Episode" else None
            if series_id:
                series = jobs.Job(api.brief, series_id)
                following = jobs.Job(api.episodes_from, series_id, item_id)
                values = playing.describe(item, self.texts, series.result())
                next_id, ticks = playing.next_episode(following.result(), item_id)
                next_line = playing.episode_line(playing.following(following.result(), item_id), self.texts)
            else:
                values, next_id, ticks, next_line = playing.describe(item, self.texts), None, 0, ""
            values.update(next=next_id or "", nextticks=str(ticks) if next_id else "", nextline=next_line)
            values.update(playing.cast_rows(item, self.texts, api.image_url))
            marks = found_segments.result()
        except jellyfin.JellyfinError as error:
            log("now playing: " + str(error), xbmc.LOGWARNING)
            return
        except Exception:  # a bug must not end the service
            log("now playing: " + traceback.format_exc(), xbmc.LOGERROR)
            return
        with self.lock:
            self.found = (item_id, values, marks)
        log("now playing: described in {:.2f} s, {} segments".format(time.monotonic() - started, len(marks)))

    def publish(self, values):
        for key in DESCRIBED:
            self.set(key, values.get(key, ""))

    def mark(self, player):
        """The segment marks for the length Kodi plays, worked out again if that changes."""
        if not self.segments:
            return
        try:
            total = player.getTotalTime()
        except RuntimeError:
            return
        if not total or abs(total - self.marked_for) < 1:
            return
        self.marked_for = total
        found = segments.marks(self.segments, total)
        self.set("segments", found.ranges if segments.is_ranges(found.ranges) else "")
        self.set("mark", found.label)
        for k, on in enumerate(segments.bits(found.offset)):
            self.set("markx{}".format(k), "1" if on and found.label else "")
        self.set("credits", "1" if found.credits else "")

    def show_segment(self, player):
        """The segment playing and how long it has left, for JellyCon's skip button."""
        kind, left = None, 0
        if self.segments:
            try:
                kind, left = segments.current(self.segments, player.getTime())
            except RuntimeError:
                pass
        self.set("skip", kind or "")
        self.set("skipleft", pages.clock(left) if kind else "")

    # ----- tracks ----------------------------------------------------------------------

    def show_tracks(self):
        seen = (xbmc.getInfoLabel("VideoPlayer.AudioLanguage"), xbmc.getInfoLabel("VideoPlayer.AudioChannels"),
                xbmc.getInfoLabel("VideoPlayer.AudioCodec"), xbmc.getInfoLabel("VideoPlayer.SubtitlesLanguage"),
                xbmc.getCondVisibility("VideoPlayer.SubtitlesEnabled"))
        now = time.monotonic()
        due = self.recheck_at and now >= self.recheck_at
        if seen == self.tracks_seen and now - self.tracks_checked < RECHECK_TRACKS and not due:
            return
        if due:
            self.recheck_at = 0
        self.tracks_seen, self.tracks_checked = seen, now
        if self.words is None:
            self.words = track_words()
        try:
            video = video_player()
            if video is None:
                return
            state = rpc("Player.GetProperties", {"playerid": video, "properties": [
                "currentaudiostream", "audiostreams", "currentsubtitle", "subtitles", "subtitleenabled"]}) or {}
        except (ValueError, TypeError, KeyError) as error:
            log("tracks: " + str(error), xbmc.LOGWARNING)
            return
        audio = state.get("currentaudiostream") or None
        subtitle = state.get("currentsubtitle") or None
        subtitle = subtitle if subtitle and subtitle.get("language") is not None else None
        enabled = bool(state.get("subtitleenabled"))
        self.set("audio", tracks.audio_value(audio, self.words))
        self.set("subtitles", tracks.subtitle_value(subtitle, enabled, self.words))
        self.show_rows("a", tracks.audio_rows(state.get("audiostreams"), audio, self.words), 1, tracks.AUDIO_ROWS)
        self.show_rows("s", tracks.subtitle_rows(state.get("subtitles"), subtitle, enabled, self.words), 0,
                       tracks.SUBTITLE_ROWS)

    def show_rows(self, kind, rows, first, places):
        """The panel's rows of one kind (a or s) from place `first` on, with their count and the
        position of the one in use, emptied values first (tracks.panel_properties); the picks map
        positions back to Kodi's indexes."""
        for key, value in tracks.panel_properties(kind, rows, first, places):
            self.set(key, value)
        if kind == "a":
            self.audio_indexes = [row.index for row in rows]
        else:
            self.subtitle_indexes = [row.index for row in rows]

    def pick(self, kind, position):
        """A row picked in the tracks panel (NotifyAll from the skin): audio rows count from 1,
        subtitle rows from 0, which turns subtitles off."""
        try:
            video = video_player()
            if video is None:
                return
            if kind == "audio" and 1 <= position <= len(self.audio_indexes):
                rpc("Player.SetAudioStream", {"playerid": video, "stream": self.audio_indexes[position - 1]})
            elif kind == "subtitles" and position == 0:
                rpc("Player.SetSubtitle", {"playerid": video, "subtitle": "off"})
            elif kind == "subtitles" and 0 < position < len(self.subtitle_indexes):
                rpc("Player.SetSubtitle", {"playerid": video, "subtitle": self.subtitle_indexes[position],
                                           "enable": True})
            else:
                return
        except (ValueError, TypeError, KeyError) as error:
            log("tracks: " + str(error), xbmc.LOGWARNING)
        # Read them again on the next tick, and once more a second later: Kodi applies the switch
        # on its player's thread, so JSON-RPC can still give the old tracks at first
        self.tracks_seen = None
        self.recheck_at = time.monotonic() + 1.0

    def on_notification(self, sender, method, data):
        """The skin's NotifyAll(service.kodyfin,audio.N) and NotifyAll(service.kodyfin,subtitles.N)."""
        if sender != "service.kodyfin":
            return
        kind, _, position = method.replace("Other.", "", 1).partition(".")
        if kind in ("audio", "subtitles") and position.isdigit():
            self.pick(kind, int(position))

    # ----- properties ------------------------------------------------------------------

    def set(self, key, value):
        """A property, written only when it changes: the loop sets some of them twice a second.
        It compares with the property itself, so whatever else wrote there is put right."""
        if HOME.getProperty(PREFIX + key) == value:
            return
        if value:
            HOME.setProperty(PREFIX + key, value)
        else:
            HOME.clearProperty(PREFIX + key)

    def clear(self):
        for key in DESCRIBED + MARKS + TRACKS:
            HOME.clearProperty(PREFIX + key)
        self.item_id = None
        self.segments = []
        self.marked_for = 0
        self.tracks_seen = None
        with self.lock:
            self.found = None
