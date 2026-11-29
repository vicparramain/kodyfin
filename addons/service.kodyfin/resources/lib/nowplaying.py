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

from kodyfin import jellyfin, jobs, playing, present, segments, tracks

HOME = xbmcgui.Window(10000)
JELLYCON_ID = "plugin.video.jellycon-currently_playing_id"
PLUGIN = "plugin.video.kodyfin"
PREFIX = "kodyfin.np."
DESCRIBED = ("id", "kind", "series", "title", "line", "eyebrow", "heading", "rating", "meta", "age", "agew", "facts",
             "plot", "cast", "next", "nextticks")
MARKS = ("segments", "mark", "credits") + tuple("markx{}".format(k) for k in range(segments.BITS))
TRACKS = ("audio", "subtitles")
RECHECK_TRACKS = 5.0  # seconds: JSON-RPC once in a while too, for a change the labels do not show

# plugin.video.kodyfin's strings these texts use (its router's TEXT_IDS): one translation for both
PLUGIN_TEXTS = {"movie": 30001, "show": 30002, "season_episode": 30004, "episode_ref": 30005, "minutes": 30007,
                "hours_minutes": 30008, "decimal": 30010, "aired": 30025, "date": 30026, "months": 30027,
                "directed": 30028, "written": 30029}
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


def rpc(method, params=None):
    reply = json.loads(xbmc.executeJSONRPC(json.dumps({"jsonrpc": "2.0", "id": 1, "method": method,
                                                         "params": params or {}})))
    return reply.get("result")


class NowPlaying(object):
    """Call tick() from the service's loop; client() gives a Jellyfin client or None."""

    def __init__(self, client):
        self.client = client
        self.item_id = None  # JellyCon's id we describe, or look up
        self.found = None  # (item id, properties, segments) from the look-up thread
        self.lock = threading.Lock()
        self.segments = []
        self.marked_for = 0  # the length the marks were worked out for
        self.tracks_seen = None
        self.tracks_checked = 0
        self.texts = None
        self.words = None

    def tick(self, player):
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
        self.show_tracks()

    # ----- the item --------------------------------------------------------------------

    def start(self, item_id):
        self.clear()
        self.item_id = item_id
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
            else:
                values, next_id, ticks = playing.describe(item, self.texts), None, 0
            values.update(next=next_id or "", nextticks=str(ticks) if next_id else "")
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

    # ----- tracks ----------------------------------------------------------------------

    def show_tracks(self):
        seen = (xbmc.getInfoLabel("VideoPlayer.AudioLanguage"), xbmc.getInfoLabel("VideoPlayer.AudioChannels"),
                xbmc.getInfoLabel("VideoPlayer.AudioCodec"), xbmc.getInfoLabel("VideoPlayer.SubtitlesLanguage"),
                xbmc.getCondVisibility("VideoPlayer.SubtitlesEnabled"))
        now = time.monotonic()
        if seen == self.tracks_seen and now - self.tracks_checked < RECHECK_TRACKS:
            return
        self.tracks_seen, self.tracks_checked = seen, now
        if self.words is None:
            self.words = track_words()
        try:
            video = next((p["playerid"] for p in rpc("Player.GetActivePlayers") or [] if p.get("type") == "video"),
                         None)
            if video is None:
                return
            state = rpc("Player.GetProperties", {"playerid": video, "properties": [
                "currentaudiostream", "currentsubtitle", "subtitleenabled"]}) or {}
        except (ValueError, TypeError, KeyError) as error:
            log("tracks: " + str(error), xbmc.LOGWARNING)
            return
        self.set("audio", tracks.audio_value(state.get("currentaudiostream") or None, self.words))
        subtitle = state.get("currentsubtitle") or None
        self.set("subtitles", tracks.subtitle_value(subtitle if subtitle and subtitle.get("language") is not None
                                                    else None, state.get("subtitleenabled"), self.words))

    # ----- properties ------------------------------------------------------------------

    def set(self, key, value):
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
