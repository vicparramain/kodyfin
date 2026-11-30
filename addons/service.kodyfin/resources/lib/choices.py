"""Audio, subtitles and delays: how each playback starts, and what the panel changes.

- What a series was watched with comes back in its next episode (kodyfin.trackmemory): the
  tracks picked in the panel and both delays, kept in the service's profile, for as long as the
  panel's Recordar para esta serie and service.kodyfin's remember_series stay on.
- Subtitles set themselves when nothing was picked (kodyfin.tracks.auto_subtitles): in Kodi's
  own language when the audio is in another one, the forced ones always.
- The panel's delays (mockup 56): Kodi's steps, the audio's set through JSON-RPC and the
  subtitles' through Kodi's actions (no JSON-RPC sets those), whose slider is closed at once.

The service's loop owns it (NowPlaying), so only its thread touches it.
"""

import time

import xbmc
import xbmcaddon

from kodyfin import trackmemory, tracks

MEMORY = "special://profile/addon_data/service.kodyfin/series.json"
# A JellyCon episode waits this long for its series to be known before subtitles set themselves
# without what the series was watched with (the server did not answer)
WAIT_FOR_SERIES = 8.0
# Kodi reports a video playing as soon as its picture's stream is open, before it opens the
# subtitles it picks (and a file's own saved choice): a choice made sooner is undone
SETTLE = 1.5


def setting(key):
    """service.kodyfin's own switches (Ajustes may show them), on unless turned off."""
    try:
        return xbmcaddon.Addon().getSettingBool(key)
    except (RuntimeError, TypeError):
        return True


class Choices(object):
    def __init__(self, rpc, memory, language, log):
        self.rpc = rpc
        self.memory = memory
        self.language = language
        self.log = log
        self.decimal = ","
        self.before_audio = None  # called with the track before the service switches to it
        self.reset(jellycon=False)

    # ----- a playback ----------------------------------------------------------------

    def reset(self, jellycon):
        """A new file plays: what a JellyCon file is waits for its item (kind and series)."""
        self.applied = False
        self.waiting = jellycon
        self.since = time.monotonic()
        self.episode = False
        self.series = None
        self.picked_subtitles = False  # by hand in this playback: the rule leaves them alone
        # The rule wanted subtitles in Kodi's language (the audio is in another one) as the file
        # started: the AI translates them when the file has no full ones (aisubs.py)
        self.rule_wanted = False
        self.audio_delay = None  # seconds as set, None until read
        self.subtitle_delay = None
        # The switches, read once a playback rather than on every tick
        self.remember_on = setting("remember_series")
        self.auto_on = setting("auto_subtitles")

    def item(self, kind, series):
        """The item playing is known (the service's look-up, or the episode it said came next)."""
        self.episode = kind == "episode"
        self.series = series or None
        self.waiting = False

    def remembering(self):
        return bool(self.episode and self.series and self.remember_on and self.memory.remembers(self.series))

    def due(self):
        waited = time.monotonic() - self.since
        return not self.applied and waited >= SETTLE and (not self.waiting or waited > WAIT_FOR_SERIES)

    def apply(self, state, video):
        """At the start of a playback, once Kodi lists its streams: the series' choices, else the
        subtitles that set themselves, and the series' delays. True when it changed something."""
        self.applied = True
        self.read_delays()
        audio_streams = state.get("audiostreams") or []
        subtitle_streams = state.get("subtitles") or []
        audio = state.get("currentaudiostream") or None
        entry = self.memory.get(self.series) if self.remembering() else {}
        changed = False
        index = trackmemory.match_audio(entry.get("audio"), audio_streams)
        if index is not None and index != (audio or {}).get("index"):
            audio = next(stream for stream in audio_streams if stream.get("index") == index)
            if self.before_audio:
                self.before_audio(audio)  # passthrough set for it first (NowPlaying's Passthrough)
            self.rpc("Player.SetAudioStream", {"playerid": video, "stream": index})
            changed = True
        wanted = trackmemory.match_subtitles(entry.get("subtitles"), subtitle_streams)
        if wanted is None and self.auto_on:
            wanted = tracks.auto_subtitles(audio, subtitle_streams, self.language)
            spoken = tracks.language_of(audio) if audio else None
            self.rule_wanted = bool(spoken) and spoken != self.language
        changed = self.show_subtitles(wanted, state, video) or changed
        self.log("choices: {} as the file starts: audio {}, subtitles {}".format(
            "the series'" if entry else "Kodi's" if wanted is None else "set by themselves",
            (audio or {}).get("index"), "as they were" if wanted is None
            else "{} {}".format("on" if wanted[0] else "off", "" if wanted[1] is None else wanted[1]).strip()))
        if entry.get("audio_delay"):
            self.set_audio_delay(entry["audio_delay"], video)
        if entry.get("subtitle_delay"):
            self.set_subtitle_delay(entry["subtitle_delay"])
        return changed

    def show_subtitles(self, wanted, state, video):
        """(enable, index) as Kodi should show subtitles; None leaves them. True when it changed."""
        if wanted is None:
            return False
        enable, index = wanted
        current = (state.get("currentsubtitle") or {}).get("index")
        if enable and (index != current or not state.get("subtitleenabled")):
            self.rpc("Player.SetSubtitle", {"playerid": video, "subtitle": index, "enable": True})
            return True
        if not enable and state.get("subtitleenabled"):
            self.rpc("Player.SetSubtitle", {"playerid": video, "subtitle": "off"})
            return True
        return False

    # ----- picks in the panel --------------------------------------------------------

    def picked_audio(self, stream, state, video):
        """An audio track picked: remembered for the series; and subtitles that set themselves
        follow the new language, unless they were picked too."""
        if self.remembering():
            self.memory.update(self.series, audio=trackmemory.audio_choice(stream, state.get("audiostreams")))
        if self.picked_subtitles or not self.auto_on:
            return
        if self.remembering() and self.memory.get(self.series).get("subtitles"):
            return
        self.show_subtitles(tracks.auto_subtitles(stream, state.get("subtitles"), self.language), state, video)

    def picked_subtitles_track(self, stream, enabled):
        self.picked_subtitles = True
        if self.remembering():
            self.memory.update(self.series, subtitles=trackmemory.subtitle_choice(stream, enabled))

    def toggle_remember(self, state):
        """Recordar para esta serie: off forgets the series' choices; on keeps what plays now."""
        if not (self.episode and self.series):
            return
        if self.memory.remembers(self.series):
            self.memory.forget(self.series)
            return
        audio = state.get("currentaudiostream") or None
        subtitle = state.get("currentsubtitle") or None
        self.memory.update(self.series, remember=None,
                           audio=trackmemory.audio_choice(audio, state.get("audiostreams")) if audio else None,
                           subtitles=trackmemory.subtitle_choice(subtitle, state.get("subtitleenabled")),
                           audio_delay=self.audio_delay or None, subtitle_delay=self.subtitle_delay or None)

    # ----- delays --------------------------------------------------------------------

    def read_delays(self):
        """Kodi's delays as the file starts (its default video settings, or the file's own)."""
        self.audio_delay = tracks.parse_delay(xbmc.getInfoLabel("Player.AudioDelay")) or 0.0
        self.subtitle_delay = tracks.parse_delay(xbmc.getInfoLabel("Player.SubtitleDelay")) or 0.0

    def set_audio_delay(self, seconds, video):
        self.rpc("Player.SetAudioDelay", {"playerid": video, "offset": seconds})
        self.audio_delay = seconds

    def set_subtitle_delay(self, seconds):
        """Kodi's subtitle delay moves only by its actions, a step each: as many as it takes. Each
        opens Kodi's slider for a second, which is closed at once (it would show the same value
        twice over the panel); both reach Kodi's loop together, so the slider is never drawn."""
        steps = round(((seconds or 0.0) - (self.subtitle_delay or 0.0)) / tracks.SUBTITLE_STEP)
        action = "Action(SubtitleDelayPlus)" if steps > 0 else "Action(SubtitleDelayMinus)"
        for _ in range(abs(steps)):
            xbmc.executebuiltin(action)
        if steps:
            xbmc.executebuiltin("Dialog.Close(sliderdialog,true)")
        self.subtitle_delay = seconds

    def step(self, kind, how, video):
        """Left (down), Right (up) or OK (zero) on a delay row of the panel."""
        if self.audio_delay is None:
            self.read_delays()
        if kind == "audio":
            current, step = self.audio_delay, tracks.AUDIO_STEP
        else:
            current, step = self.subtitle_delay, tracks.SUBTITLE_STEP
        target = 0.0 if how == "zero" else tracks.step_delay(current, step, 1 if how == "up" else -1)
        if target == current:
            return
        if kind == "audio":
            self.set_audio_delay(target, video)
        else:
            self.set_subtitle_delay(target)
        if self.remembering():
            self.memory.update(self.series, **{"audio_delay" if kind == "audio" else "subtitle_delay": target or None})

    def properties(self):
        """kodyfin.np.* for the panel: the delays said as mockup 56 says them, whether each is
        set, and the switch of the series (episodes only, while remember_series is on)."""
        audio = self.audio_delay or 0.0
        subtitles = self.subtitle_delay or 0.0
        rememberable = bool(self.episode and self.series and self.remember_on)
        return {"adelay": tracks.delay_text(audio, self.decimal), "adelayon": "1" if audio else "",
                "sdelay": tracks.delay_text(subtitles, self.decimal), "sdelayon": "1" if subtitles else "",
                "rememberable": "1" if rememberable else "",
                "remember": "1" if rememberable and self.memory.remembers(self.series) else ""}
