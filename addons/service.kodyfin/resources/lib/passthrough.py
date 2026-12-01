"""Passthrough per track (kodyfin.passthrough): Kodi passes a multichannel track at 48 kHz to the
soundbar and decodes the rest. NowPlaying owns it, so only the service's loop touches it.

- Each tick while a video plays, the track in use (JSON-RPC, as NowPlaying last read it). A track
  seen for the first time gets its codec's settings as the rule wants them at once: in a file's
  first half second that is before the display reset of the refresh-rate switch, at which Kodi
  follows them by itself. Its rate counts once Kodi tells it, as its sound starts.
- Once its sound has run a second, what Kodi does is checked (Player.Passthrough): a track that
  passes and may not, or one decoded that opened while the service held its settings off and may
  pass, opens again, once (kodyfin.passthrough.reopen_calls). One line in the log for each track.
- Before the service switches tracks itself (the panel's pick, the series' track), the new one's
  settings are set first (prepare), so it opens as it should.
- With nothing playing, what the service set off goes back on, unless the next episode is on its
  way: it most often has the same track, which then opens as it should. A marker file in the
  service's profile keeps what is off, so the service's start puts it back should Kodi end first.
"""

import json
import os
import time

import xbmc
import xbmcvfs

from kodyfin import passthrough as rule
from resources.lib.nolock import holds  # Kodi's conditions without the GUI lock

MARKER_PATH = "special://profile/addon_data/service.kodyfin/" + rule.MARKER


def batch(calls):
    """JSON-RPC requests [(method, params)] in one call, which Kodi runs in order."""
    requests = [{"jsonrpc": "2.0", "id": number, "method": method, "params": params}
                for number, (method, params) in enumerate(calls, 1)]
    return json.loads(xbmc.executeJSONRPC(json.dumps(requests)))


class Passthrough(object):
    def __init__(self, rpc, log, path=MARKER_PATH):
        self.rpc = rpc
        self.log = log
        self.path = xbmcvfs.translatePath(path)
        self.marked = rule.marked(self.read())  # the settings the service holds off
        self.major = rule.kodi_major(xbmc.getInfoLabel("System.BuildVersion"))
        self.changed_at = 0.0
        self.restored = False  # tried since playback stopped
        self.forget()

    def forget(self):
        """A new file, or none: nothing known of its tracks."""
        self.index = None  # the track in use
        self.key = None  # (index, codec, channels, rate) its settings were set for
        self.decision = None
        self.opened_off = set()  # what the service held off when the track opened
        self.rates = {}  # each track's rate, once Kodi told it in this file
        self.ran = 0.0  # seconds played with the track's sound on (a seek does not count)
        self.position = None  # where playback was at the last look
        self.checked = False
        self.reopened = set()

    # ----- the marker -------------------------------------------------------------------

    def read(self):
        try:
            with open(self.path, encoding="utf-8") as stored:
                return json.load(stored)
        except (OSError, ValueError):
            return None

    def save(self):
        try:
            if self.marked:
                os.makedirs(os.path.dirname(self.path), exist_ok=True)
                with open(self.path + ".tmp", "w", encoding="utf-8") as stored:
                    json.dump(rule.marker(self.marked), stored)
                os.replace(self.path + ".tmp", self.path)
            elif os.path.exists(self.path):
                os.remove(self.path)
        except OSError as error:
            self.log("audio: " + str(error), xbmc.LOGWARNING)

    # ----- Kodi's settings ----------------------------------------------------------------

    def setting(self, key):
        """A setting's value, None for one Kodi hides here (a format the device cannot pass)."""
        return (self.rpc("Settings.GetSettingValue", {"setting": key}) or {}).get("value")

    def apply(self, decision):
        """Kodi's settings as the rule wants them for a track (None: one with nothing to decide, so
        only what the service set off goes back). Returns what changed, as the log says it."""
        keys = set(decision.settings if decision else ()) | self.marked
        if not keys:
            return []
        current = {key: self.setting(key) for key in keys}
        if decision and not decision.passes and self.setting(rule.MASTER) is not True:
            decision = None  # Kodi passes nothing here: nothing to set off
        off, on = rule.plan(decision, current, self.marked)
        changed = []
        for key in off:
            self.marked.add(key)  # in the marker first, should Kodi end right after
            self.save()
            if self.rpc("Settings.SetSettingValue", {"setting": key, "value": False}) is True:
                changed.append(rule.short(key) + " passthrough off")
            else:
                self.marked.discard(key)
        for key in on:
            if current.get(key) is False:
                if self.rpc("Settings.SetSettingValue", {"setting": key, "value": True}) is not True:
                    continue  # kept, to try again
                changed.append(rule.short(key) + " passthrough back on")
            if current.get(key) is not None:  # on now; one Kodi hides is tried again later
                self.marked.discard(key)
        if changed:
            self.changed_at = time.monotonic()
        if off or on:
            self.save()
        return changed

    def restore(self, why):
        changed = self.apply(None)
        if changed:
            self.log("audio: {} ({})".format(", ".join(changed), why))

    # ----- what plays ---------------------------------------------------------------------

    def idle(self, switching):
        """Nothing plays: what the service set off goes back on, once, unless the next episode is on
        its way (switching)."""
        if self.index is not None:
            self.forget()
        if self.marked and not switching and not self.restored:
            self.restored = True
            self.restore("nothing plays")

    def tick(self, state, video, player):
        """The loop's look while a video plays. state: Kodi's streams as NowPlaying last read them."""
        self.restored = False
        audio = state.get("currentaudiostream") or None
        if video is None or not audio or audio.get("index") is None:
            return
        index = audio["index"]
        decoder = xbmc.getInfoLabel("Player.Process(audiodecoder)")
        running = rule.started(decoder)
        if index != self.index:  # another track, or a file's first: it opened as the settings are now
            self.index, self.opened_off = index, set(self.marked)
            self.ran, self.checked = 0.0, False
        if running:
            rate = rule.sample_rate(xbmc.getInfoLabel("Player.Process(audiosamplerate)"))
            if rate:
                self.rates[index] = rate
        codec, channels, rate = audio.get("codec"), audio.get("channels"), self.rates.get(index)
        key = (index, codec, channels, rate)
        if key != self.key:
            self.key = key
            decision = rule.decide(codec, channels, rate)
            if decision != self.decision:
                self.checked = False
            self.decision = decision
            changed = self.apply(decision)
            if changed:
                self.log("audio: {} {}: {}".format(rule.describe(codec, channels, rate), verdict(decision),
                                                   ", ".join(changed)))
        if not running or self.checked:
            self.position = None
            return
        try:
            position = player.getTime()
        except RuntimeError:
            return
        # Played, not jumped: a resume's seek or a skip does not count, and the clock stands still
        # while paused or while the display is lost
        if self.position is not None and 0 < position - self.position <= rule.STEP:
            self.ran += position - self.position
        self.position = position
        if self.ran >= rule.RUNNING and time.monotonic() - self.changed_at >= rule.SETTLE:
            self.check(state, video, decoder)

    def check(self, state, video, decoder):
        """Kodi's choice for the track, its sound running: as the rule says, or the track opens
        again (once)."""
        self.checked = True
        audio = state.get("currentaudiostream") or {}
        track = rule.describe(audio.get("codec"), audio.get("channels"), self.rates.get(self.index))
        decision = self.decision
        if decision is None:
            self.log("audio: {} left to Kodi, not a format it passes · {}".format(track, decoder))
            return
        # Player.Passthrough follows the decoder in use; Player.Process(audiodecoder) is the one
        # the sound started with, so it may still say pt- after a display reset decoded it
        passing = holds("Player.Passthrough")
        doing = "passed through" if passing else "decoded"
        decoder = named(decoder, passing)
        if rule.needs_reopen(decision, passing, self.opened_off):
            if self.index in self.reopened:
                self.log("audio: {} {} though opened again ({}) · {}".format(track, doing, rule.WHY, decoder),
                         xbmc.LOGWARNING)
                return
            current = {key: self.setting(key) for key in decision.settings}
            if not rule.ready(decision, current):
                self.log("audio: {} passed through ({}): Kodi kept {} on · {}".format(
                    track, rule.WHY, ", ".join(rule.short(key) for key in decision.settings if current.get(key)),
                    decoder), xbmc.LOGWARNING)
                return
            indexes = [stream.get("index") for stream in state.get("audiostreams") or []]
            calls = rule.reopen_calls(self.major, video, self.index, indexes, state.get("currentsubtitle"),
                                      bool(state.get("subtitleenabled")))
            if not calls:
                self.log("audio: {} passed through ({}), and Kodi {} cannot open its only track again · {}".format(
                    track, rule.WHY, self.major, decoder), xbmc.LOGWARNING)
                return
            batch(calls)
            self.reopened.add(self.index)
            self.opened_off = set(self.marked)
            self.ran, self.position, self.checked = 0.0, None, False
            self.log("audio: {} {}, so the track opens again{} · {}".format(
                track, doing, "" if len(calls) == 1 else " (track {} and back)".format(calls[0][1]["stream"]),
                decoder))
            return
        if passing or not decision.passes:
            self.log("audio: {} {} · {}".format(track, verdict(decision), decoder))
        else:
            self.log("audio: {} decoded · {}: Kodi's passthrough is off, or the device does not take it".format(
                track, decoder))

    def prepare(self, stream):
        """Before the service switches to another track itself: its settings as the rule wants them,
        so it opens as it should, and after a change a moment for Kodi's audio engine to read them.
        True when one changed."""
        if not stream:
            return False
        rate = self.rates.get(stream.get("index"))
        decision = rule.decide(stream.get("codec"), stream.get("channels"), rate)
        changed = self.apply(decision)
        if changed:
            self.log("audio: switching to {}, {}: {}".format(rule.describe(stream.get("codec"), stream.get("channels"),
                                                                        rate), verdict(decision), ", ".join(changed)))
            time.sleep(rule.SETTLE)
        return bool(changed)


def named(decoder, passing):
    """Kodi's decoder for the log: the name the sound started with, said so when a display reset
    has changed the decoder since (a pt- name while it decodes)."""
    if decoder.lower().startswith("pt-") != bool(passing):
        return decoder + " as it started"
    return decoder


def verdict(decision):
    """What the rule says, as the log says it."""
    if decision is None:
        return "left to Kodi"
    return "passthrough" if decision.passes else "decoded ({})".format(rule.WHY)
