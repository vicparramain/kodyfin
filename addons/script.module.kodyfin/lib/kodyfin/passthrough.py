"""Passthrough to the soundbar only where it helps and is safe: a multichannel track at 48 kHz
(spec: Player additions, Passthrough per track). Stereo gains nothing from it, and a track at
another rate broke on the Google TV Streamer: an AC3 2.0 track at 44.1 kHz, passed through Kodi's
IEC packer, played with short silences every few seconds, and played clean once Kodi decoded it.

Kodi has no such setting: it passes a format or not (audiooutput.ac3passthrough...), whatever the
track. So service.kodyfin decides per track (resources/lib/passthrough.py): while a track plays
that may not pass, its format's settings are off, and the service puts them back on as soon as no
such track plays (another track, playback stopped, the service's start after Kodi ended). What
Kodi does, from its source (Kodi 21 and 22):

- It chooses as an audio track opens (CVideoPlayerAudio::OpenStream): passthrough when the format's
  setting is on and the device takes the format at the track's rate (CActiveAE::SupportsRaw). The
  audio engine reads its settings again in its own thread after a change, a moment later.
- A playing track follows a new setting only when it opens again, or when the display resets
  (CVideoPlayerAudio::SwitchCodecIfNeeded): on Android, the refresh-rate switch as playback starts
  (videoplayer.adjustrefreshrate) loses the display and gets it back two seconds or more later. A
  setting changed in the first half second of a file, before that, is followed without a reopen.
- Kodi 21 opens a track asked for again (Player.SetAudioStream to the one playing); Kodi 22 skips
  one already playing ("Don't reopen a stream if it is already selected"). So on 22 the track is
  reopened by asking for another and then for it, in one batch: the other opens paused and is
  closed before the player has resynced, so it never sounds. A file with one track cannot be
  reopened on Kodi 22.
- What it tells: JSON-RPC gives each track's codec (ac3, eac3, eac3_ddp_atmos, truehd, dts,
  dtshd_ma, dtshd_ma_x... in 22; dca for DTS in 21) and channels, never its rate (0 for video).
  Player.Process(audiosamplerate) gives the rate once the sound starts, with the locale's grouping
  ("44.100" in Spanish), and Player.Process(audiodecoder) the decoder then (pt-ac3, ff-ac3...;
  "unknown" before). Player.Passthrough says at once whether it passes.

Pure: no Kodi.
"""

from collections import namedtuple

RATE = 48000  # Hz: the one rate that passes
WHY = "passthrough only for multichannel at 48 kHz"

# Kodi's settings for each family of codec names (CActiveAE::SupportsRaw, CAudioSinkAE::
# GetPassthroughStreamType): a DTS-HD track passes as DTS-HD, else as its DTS core
# (audiooutput.dtshdcorefallback), so both must be off for it to be decoded.
AC3 = ("audiooutput.ac3passthrough",)
EAC3 = ("audiooutput.eac3passthrough",)
DTS = ("audiooutput.dtspassthrough",)
DTSHD = ("audiooutput.dtshdpassthrough", "audiooutput.dtspassthrough")
TRUEHD = ("audiooutput.truehdpassthrough",)
SETTINGS = AC3 + EAC3 + DTS + DTSHD[:1] + TRUEHD  # every setting the service may set off
MASTER = "audiooutput.passthrough"  # off: Kodi passes nothing, and nothing is set

MARKER = "passthrough.json"  # in service.kodyfin's profile while it holds settings off
SETTLE = 0.3  # s: after a setting changes, before a track opens (the engine reads it in its thread)
RUNNING = 1.0  # s played with the sound on before Kodi's choice is checked: a start's display reset
# has come and gone by then (the clock stands still while the display is lost)
STEP = 2.0  # s: playback moving further than this between two looks (half a second apart) jumped

Decision = namedtuple("Decision", "settings passes")


def settings_for(codec):
    """Kodi's passthrough settings for a track's codec name, () for one Kodi never passes."""
    codec = (codec or "").lower()
    if codec == "ac3":
        return AC3
    if codec.startswith("eac3"):
        return EAC3
    if codec.startswith("truehd"):
        return TRUEHD
    if codec.startswith("dtshd"):
        return DTSHD
    if codec in ("dts", "dca") or codec.startswith("dts_"):
        return DTS
    return ()


def passes(channels, rate):
    """The rule: passthrough only for a multichannel track at 48 kHz. rate None: not known yet (Kodi
    tells it once the sound starts), taken as 48 kHz, as nearly every multichannel track is."""
    return (channels or 0) > 2 and rate in (None, RATE)


def decide(codec, channels, rate=None):
    """What the rule says for a track: None when there is nothing to decide (a codec Kodi never
    passes, or channels not known), else Decision(its codec's settings, whether it may pass)."""
    settings = settings_for(codec)
    if not settings or not channels:
        return None
    return Decision(settings, passes(channels, rate))


def plan(decision, current, marked):
    """The settings to change for the track in use: (off, on). current: {setting: value} as Kodi
    has them now (None for one it hides); marked: those the service set off. A track that may not
    pass sets off its codec's settings that are on; every setting the service set off that this
    track does not need off goes back on. Only what the service set off is ever turned on."""
    wanted_off = set(decision.settings) if decision and not decision.passes else set()
    off = [key for key in (decision.settings if decision else ()) if key in wanted_off and current.get(key) is True]
    on = [key for key in sorted(marked) if key not in wanted_off]
    return off, on


def ready(decision, current):
    """Kodi's settings say what the rule says for the track: none of its codec's settings on when it
    may not pass. False when Kodi kept one (a setting it hides here refuses a value)."""
    if decision is None or decision.passes:
        return True
    return not any(current.get(key) is True for key in decision.settings)


def needs_reopen(decision, passing, opened_off):
    """Whether the track must open again for Kodi to follow the rule: it passes and may not, or it
    is decoded, may pass, and opened while the service held its codec's settings off."""
    if decision is None:
        return False
    if passing and not decision.passes:
        return True
    return not passing and decision.passes and bool(set(decision.settings) & set(opened_off))


def reopen_calls(major, player, current, indexes, subtitle=None, subtitle_on=False):
    """The JSON-RPC requests [(method, params)] that open the audio track in use again, so Kodi
    chooses anew whether it passes; None when Kodi cannot. Kodi 21 opens a track asked for again;
    22 skips the one playing, so it is asked for another track and then this one, in one batch (the
    other never sounds). Each switch makes Kodi put a forced subtitle in the new audio's language,
    or none (CVideoPlayer::AdaptForcedSubtitles), so a forced one in use is put back as it was."""
    if major and major < 22:
        return [("Player.SetAudioStream", {"playerid": player, "stream": current})]
    others = [index for index in indexes or () if index != current]
    if not others:
        return None
    calls = [("Player.SetAudioStream", {"playerid": player, "stream": others[0]}),
             ("Player.SetAudioStream", {"playerid": player, "stream": current})]
    if subtitle and subtitle.get("isforced"):
        if subtitle_on:
            calls.append(("Player.SetSubtitle", {"playerid": player, "subtitle": subtitle.get("index"),
                                                 "enable": True}))
        else:
            calls.append(("Player.SetSubtitle", {"playerid": player, "subtitle": "off"}))
    return calls


def sample_rate(label):
    """Player.Process(audiosamplerate) in Hz ("44.100", "48,000", "48000"), None while not known
    (Kodi says 0 before the sound starts)."""
    digits = "".join(c for c in label or "" if c.isdigit())
    return int(digits) or None if digits else None


def started(decoder):
    """Player.Process(audiodecoder) names a decoder: the track's sound has started."""
    return bool(decoder) and decoder.lower() != "unknown"


def kodi_major(label):
    """Kodi's major version from System.BuildVersion ("22.0-RC2 (22.0.0) Git:..."), 0 if unread."""
    head = (label or "").strip().split(".", 1)[0]
    return int(head) if head.isdigit() else 0


def describe(codec, channels, rate=None):
    """A track for the log: "ac3 2ch 44100 Hz" ("ac3 2ch" while its rate is not known)."""
    parts = [codec or "?", "{}ch".format(channels or "?")]
    if rate:
        parts.append("{} Hz".format(rate))
    return " ".join(parts)


def short(setting):
    """audiooutput.ac3passthrough as the log says it: ac3."""
    return setting.replace("audiooutput.", "").replace("passthrough", "")


def marked(data):
    """The settings the marker file says the service set off (only ones it may set)."""
    off = data.get("off") if isinstance(data, dict) else None
    return {key for key in off or () if key in SETTINGS}


def marker(settings):
    """What the marker file holds."""
    return {"off": sorted(settings)}
