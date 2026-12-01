"""The skip button, its undo and the next-episode card for one playback: what they show, from
when to when, and what the service does for them (spec: Skips and the next episode). Pure: the
service feeds a Session Kodi's positions and events and carries out the actions it returns.

Nothing on screen waits for the service: the skin opens and closes its dialogs by comparing
Player.Time(secs) with the times the Session publishes (properties()), every frame. The service
acts where Python must: the seeks, the next episode, the binge memory.

- The button (mockups 60 and 61) opens itself as a segment starts and stays for 10 s of playback
  (Max: 10 s; less was found too short); a seek into the segment opens it again from there; Back
  hides it for this segment. With the controls on screen the OSD draws its own, for as long as
  the segment runs.
- A skip lands on a sure mark's end and a second before a probable one's (segments.landing).
  Only sure marks skip by themselves: the intro once Saltar intro was pressed in the series (the
  binge rule, for the next six hours, also with a probable mark from the source just confirmed)
  or with Saltar sola; the recap when the episode before ended under 12 hours ago, or with Saltar
  sola. What follows at once and would skip by itself too goes in the same jump. After a skip made
  by itself, "Intro saltada · Ver la intro" for 5 s (mockup 62): back to the start, the binge over.
- The card (mockups 63 and 64) shows at the credits (a sure or probable mark), else just after
  the last line of dialogue (kodyfin.endcredits), else for the last 20 s; a scene after the
  credits is never covered. Its countdown, 10 s of playback by default, runs only on a sure mark
  and never earlier than 5 minutes before the end; a pause holds it, a seek back before the
  credits hides the card until they come again. Without a countdown the next episode starts as
  this one ends, unless the setting has no countdown (no automatic play).
- ¿Sigues ahí? and Apagar al terminar come from the service (kodyfin.watching): the card asks
  instead of counting, or does not show, and nothing follows by itself.
- The end panel (mockups 38 and 39, kodyfin.filmend): for a film, and for a series' last episode
  (no next one on the server), from a sure credits mark, else from where kodyfin.endcredits puts
  the credits (the file's chapters, just after the last line of dialogue, a probable mark, or a
  share of a film's length), to the end; it steps aside while a scene after the credits plays,
  and Back hides it. Al acabar una película (film_end) turns it off.
"""

from collections import namedtuple

from . import endcredits, present, segments

# Ajustes › Reproducción › Saltos (mockups 66 and 67), kept in the plugin's settings
INTRO_MODES = ("binge", "ask", "auto", "off")  # Preguntar, y sola al ver seguidos (default) ...
RECAP_MODES = ("recent", "ask", "auto", "off")  # Solo si acabas de ver el anterior (default) ...
COUNTDOWNS = ("5", "10", "15", "off")  # En 5, 10 (default) or 15 s; Sin cuenta atrás: no autoplay
FILM_END = ("show", "hide")  # Al acabar una película: the end panel, Más como esta and the rating
DEFAULTS = {"intro_skip": "binge", "recap_skip": "recent", "next_countdown": "10", "film_end": "show",
            "still_there": True}

BUTTON_FOR = 10.0  # s of playback the button stays
UNDO_FOR = 5.0  # s of playback "Intro saltada · Ver la intro" stays
FRESH = 2.0  # s: a segment reached this recently by playing, not by a seek, may skip by itself
CARD_LAST = 20.0  # s: with no credits mark nor dialogue the card shows for the end's last 20 s
COUNT_FROM_END = 300.0  # s: no countdown earlier than this before the end
END_LEAD = 1.5  # s: the next episode starts this close to the end (as Apagar al terminar stops)
BINGE_HOURS = 6  # the intro skips by itself this long after Saltar intro in the series
RECENT_HOURS = 12  # the recap skips by itself when the episode before ended this recently
UNDONE = 30.0  # s: a seek back into the intro this soon after Saltar intro takes it back
JUMP = 1.5  # s of slack between two readings of the position, past what the time between them allows
MOST_COUNT = 15  # the longest countdown, s: as many thresholds are published
END_SHORTEST = 5.0  # s: a window of the end panel shorter than this (left by a scene) is none
END_PRELOAD = 90.0  # s: the end panel's pictures load out of sight this long before it opens

# film_end: the end panel shows (Al acabar una película: Mostrar)
Settings = namedtuple("Settings", "intro recap countdown film_end", defaults=(True,))
# What the next episode is, for the card: its id, where to resume it (ticks), its title, its line
# ("T2 · E7 · 49 min"), its image, its season number and whether it starts a new one; skipped, the
# card's quiet line when it comes past filler ("Relleno saltado: E45–E47", kodyfin.filler)
Next = namedtuple("Next", "id ticks title line image season new_season skipped", defaults=("",))
# What the service knows as playback starts: an episode or a film, its next episode (Next or
# None), the source the series' binge confirmed (None: no binge), whether the episode before
# ended under 12 h ago, whether playback resumed rather than started from the beginning, and
# whether the episode is the series' last on the server (its look-up found none after it)
Facts = namedtuple("Facts", "episode next binge recent resumed last", defaults=(False,))


def settings(values):
    """Settings from the plugin's stored values ({key: text}), each back to its default when
    unknown: the skin and the service never meet a value they cannot read."""
    def value(key, choices):
        return values.get(key) if values.get(key) in choices else DEFAULTS[key]

    countdown = value("next_countdown", COUNTDOWNS)
    return Settings(value("intro_skip", INTRO_MODES), value("recap_skip", RECAP_MODES),
                    0 if countdown == "off" else int(countdown), value("film_end", FILM_END) == "show")


def _secs(value):
    return str(int(round(value)))


CARD_IMAGE = {"fillWidth": 288, "fillHeight": 162}  # the card's 288x162 picture, sized by the server


def next_of(episode, current, texts, image_url, skipped=""):
    """The card's Next for `episode`, which follows `current` (Jellyfin's episodes, as
    /Shows/{id}/Episodes gives them), or None: where to resume it (only if started and not
    finished), its title, "T2 · E7 · 49 min", its own picture (else its series' thumb), whether
    it starts a season, and skipped, the filler it comes past ("Relleno saltado: E45–E47")."""
    if not episode or not episode.get("Id"):
        return None
    user = episode.get("UserData") or {}
    ticks = user.get("PlaybackPositionTicks") or 0
    season = episode.get("ParentIndexNumber")
    reference = present.episode_reference(episode, texts.season_episode, texts)  # what the server numbered
    parts = [reference] if reference else []
    runtime = (episode.get("RunTimeTicks") or 0) / float(segments.TICKS_PER_SECOND)
    if runtime:
        parts.append(present.duration_text(runtime, texts))
    tags = episode.get("ImageTags") or {}
    if tags.get("Primary"):
        image = image_url(episode["Id"], "Primary", tags["Primary"], **CARD_IMAGE)
    elif episode.get("ParentThumbItemId") and episode.get("ParentThumbImageTag"):
        image = image_url(episode["ParentThumbItemId"], "Thumb", episode["ParentThumbImageTag"], **CARD_IMAGE)
    else:
        image = ""
    before = (current or {}).get("ParentIndexNumber")
    return Next(episode["Id"], ticks if ticks and not user.get("Played") else 0, episode.get("Name") or "",
                texts.separator.join(parts), image, season, season is not None and before is not None and season != before,
                skipped or "")


class Session(object):
    """One playback of one film or episode. Times are playback seconds; `now` is the service's
    monotonic clock, for what depends on wall time (the binge's undo)."""

    def __init__(self, plan, settings, facts):
        self.plan = plan
        self.length = plan.length
        self.settings = settings
        self.facts = facts
        self.windows = {}  # kind -> (from, until): when the button opens itself
        self.dismissed = set()  # Back on the button
        self.watched = set()  # Ver la intro: the viewer chose to watch it
        self.handled = set()  # reached or skipped: skips by itself once at most
        self.undo = None  # (kind, from, until)
        self.card_dismissed = False
        self.end_dismissed = False  # Back on the end panel
        self.lines = None  # the dialogue's lines [(start, end)] (kodyfin.endcredits.lines), once read
        self.count_from = None  # where the countdown starts, when a seek moved it
        self.next_asked = False
        self.credits_reached = False
        self.manual_intro = None  # when Saltar intro was pressed (now)
        self.position = 0.0
        self.last_now = None
        self.odd = False  # the last reading was out of line
        self.still = False
        self.sleep = False

    # ----- what it offers ---------------------------------------------------------------------

    def offered(self, kind):
        """The mark the button offers for this kind, or None (none, or the setting is No avisar).
        A preview mid-file goes with the intro's setting: Saltar avance, like an intro."""
        mark = self.plan.marks.get(kind)
        if not mark or kind not in segments.BUTTONS:
            return None
        mode = self.settings.recap if kind == "recap" else self.settings.intro
        return None if mode == "off" else mark

    def automatic(self, kind):
        """Whether this kind skips by itself now."""
        mark = self.offered(kind)
        if not mark or kind in self.watched:
            return False
        if kind == "intro":
            if self.settings.intro == "auto":
                return mark.sure
            if self.settings.intro == "binge":
                return self.facts.binge is not None and (mark.sure or mark.source == self.facts.binge)
        elif kind == "recap":
            if self.settings.recap == "auto":
                return mark.sure
            if self.settings.recap == "recent":
                return bool(self.facts.recent) and mark.sure
        return False

    def card_from(self):
        """When the card shows: at the credits, after a scene that follows them (its tail);
        without a mark just after the last line of dialogue (or after a scene with words at the
        very end), else for the last 20 s; None for a film, without a next episode, or when the
        scene runs to the end."""
        if not self.facts.episode or not self.facts.next or not self.length:
            return None
        if self.plan.scene:
            return self.plan.tail[0] if self.plan.tail else None
        credits = self.plan.marks.get("credits")
        if credits:
            return credits.start
        ended = endcredits.film_end(self.lines, self.length)
        if ended:
            last, scenes = ended
            return scenes[-1][1] if scenes else min(last + endcredits.OFFSET, self.length)
        return max(0.0, self.length - CARD_LAST)

    def counting(self):
        """Whether the card counts down: a countdown set, a sure credits mark no earlier than 5
        minutes before the end, and nobody asked otherwise (Back, ¿Sigues ahí?, Apagar al terminar)."""
        start = self.card_from()
        credits = self.plan.marks.get("credits")
        return bool(self.settings.countdown and start is not None and credits and credits.sure
                    and start >= self.length - COUNT_FROM_END and not self.card_dismissed
                    and not self.still and not self.sleep)

    def end_windows(self, dismissed=None):
        """When the end panel shows, [(from, until)] in playback seconds, at most two: for a film or
        a series' last episode, from a sure credits mark (else from kodyfin.endcredits' guess) to
        the end, stepping aside while a scene after the credits plays, and back for the credits
        after it; none with Al acabar una película off, or once Back hid it."""
        if dismissed is None:
            dismissed = self.end_dismissed
        if dismissed or not self.settings.film_end or not self.length:
            return []
        if self.facts.episode and not self.facts.last:
            return []
        start, scenes = self.credits_start()
        end = self.length + 1
        windows = []
        for scene_start, scene_end in scenes:
            windows.append((start, min(scene_start, end)))
            start = max(scene_end, start)
        windows.append((start, end))
        return [window for window in windows if window[1] - window[0] >= END_SHORTEST][:2]

    def credits_start(self):
        """(where the credits start, [(from, until)] of the scenes after them): a sure mark's, else
        kodyfin.endcredits' guess from the plan's probable mark, the dialogue and the length."""
        credits = self.plan.marks.get("credits")
        if credits and credits.sure:
            return credits.start, [self.plan.scene] if self.plan.scene else []
        ending = endcredits.guess(self.length, credits, self.plan.scene, self.lines, film=not self.facts.episode)
        return ending.start, ending.scenes

    def autoplay(self):
        return bool(self.settings.countdown and self.facts.episode and self.facts.next
                    and not self.still and not self.sleep)

    # ----- events ---------------------------------------------------------------------------------

    def start(self, position, now):
        """Playback of the file is under way at `position` (its start, a resume, or later when the
        plan came late). A segment it is just starting may skip by itself."""
        self.position, self.last_now = position, now
        actions = []
        for kind in sorted(segments.BUTTONS, key=self._start_of):
            mark = self.offered(kind)
            if not mark or kind in self.handled:
                continue
            if position < mark.start:
                self.windows[kind] = self._natural(mark)
            elif position < mark.end:
                self.handled.add(kind)
                if not self.facts.resumed and position - mark.start < FRESH and self.automatic(kind):
                    actions += self._skip(kind, now, by_itself=True)
                    position = self.position
                else:
                    self.windows[kind] = (position, min(position + BUTTON_FOR, mark.end))
            else:
                self.handled.add(kind)
        card = self.card_from()
        if card is not None and position > card:  # resumed in the credits: the count starts here
            self.count_from = position
        self._reached(position)
        return actions

    def tick(self, position, now, still=False, sleep=False):
        """The service's look at the position: segments reached by playing skip by themselves
        when they should, and the next episode starts when its time comes. A position out of line
        with the last one and no seek (a frame stamped 0) is ignored once."""
        self.still, self.sleep = still, sleep
        if self.last_now is not None:
            gap = max(0.0, now - self.last_now)
            if not self.position - JUMP <= position <= self.position + gap + JUMP and not self.odd:
                self.odd = True
                return []
        self.odd = False
        previous, self.position, self.last_now = self.position, position, now
        actions = []
        for kind in sorted(segments.BUTTONS, key=self._start_of):
            mark = self.offered(kind)
            if not mark or kind in self.handled:
                continue
            if previous < mark.start <= position:
                self.handled.add(kind)
                # Not when it was passed whole (fast forward): a skip would go back
                if position < mark.end and self.automatic(kind):
                    actions += self._skip(kind, now, by_itself=True)
                    return actions
        for kind, window in list(self.windows.items()):
            if window and position >= window[1] + 1:
                self.windows[kind] = None
        if self.undo and position >= self.undo[2] + 1:
            self.undo = None
        self._reached(position)
        if not self.next_asked and self._due(position):
            self.next_asked = True
            actions.append(("next",))
        return actions

    def seeked(self, position, now):
        """A seek landed at `position`: the button opens again in a segment it lands in, a seek
        back before a segment arms it again, and the card counts from where it lands in the
        credits, or hides until they come again. A seek back into the intro right after Saltar
        intro takes the binge back."""
        actions = []
        self.position, self.last_now, self.odd = position, now, False
        for kind in segments.BUTTONS:
            mark = self.offered(kind)
            if not mark:
                continue
            self.dismissed.discard(kind)
            if position < mark.start:
                self.handled.discard(kind)
                self.windows[kind] = self._natural(mark)
            elif position < mark.end:
                self.handled.add(kind)
                self.windows[kind] = None if kind in self.watched else (position, min(position + BUTTON_FOR,
                                                                                     mark.end))
                if kind == "intro" and self.manual_intro is not None and now - self.manual_intro < UNDONE:
                    self.manual_intro = None
                    actions.append(("unbinge",))
            else:
                self.handled.add(kind)
                self.windows[kind] = None
        if self.undo and not self.undo[1] <= position < self.undo[2]:
            self.undo = None
        start = self.card_from()
        if start is not None:
            if position < start:
                self.card_dismissed = False
                self.count_from = None
            else:
                self.count_from = position
        windows = self.end_windows(dismissed=False)
        if windows and position < windows[0][0]:  # back before the panel: it comes again
            self.end_dismissed = False
        self._reached(position)
        return actions

    def pressed(self, what, kind=None, now=0.0):
        """The viewer's keys, from the skin: skip (OK on the button), back (Back on it), undo (Ver
        la intro), dismiss (Back on it), hide (Back or Ver créditos on the card), now (Ver ahora,
        Seguir viendo), endhide (Back on the end panel)."""
        if what == "skip":
            mark = self.offered(kind)
            if not mark:
                return []
            actions = self._skip(kind, now, by_itself=False)
            if kind == "intro" and self.settings.intro == "binge":
                self.manual_intro = now
                actions.append(("binge", mark.source))
            return actions
        if what == "back" and kind in segments.BUTTONS:
            self.dismissed.add(kind)
            self.windows[kind] = None
        elif what == "undo" and self.undo:
            kind = self.undo[0]
            mark = self.plan.marks[kind]
            self.undo = None
            self.watched.add(kind)
            self.windows[kind] = None
            self.position = mark.start
            return [("seek", mark.start)] + ([("unbinge",)] if kind == "intro" else [])
        elif what == "dismiss":
            self.undo = None
        elif what == "hide":
            self.card_dismissed = True
        elif what == "endhide":
            self.end_dismissed = True
        elif what == "now" and self.facts.next and not self.next_asked:
            self.next_asked = True
            return [("next",)]
        return []

    def next_in(self, position):
        """Seconds of playback until the Session has something to do (a segment that skips by
        itself, the next episode), so the service can look then rather than half a second late."""
        times = [self.offered(kind).start for kind in segments.BUTTONS
                 if self.offered(kind) and kind not in self.handled and self.automatic(kind)]
        times.append(self._due_at())
        ahead = [moment - position for moment in times if moment is not None and moment > position]
        return min(ahead) if ahead else None

    # ----- what the skin reads ------------------------------------------------------------------

    def properties(self):
        """{key: text} for Window(Home).Property(kodyfin.<key>), every key always present ('' when
        off), times in whole playback seconds as the skin compares them with Player.Time(secs):
        seg.<kind>.start/end (the seek bar's ' · Intro'); skip.<kind>.start/end (the OSD's button,
        while the segment runs) and .from/.until (the button opening itself); skip.undo with its
        .from/.until; next.from/until (the card), next.c0 to c15 (the countdown's seconds) with
        next.n0 to n14 (the seconds left in each), next.count and next.kind (next, season, still);
        end.from/until and end.from2/until2, the end panel's windows, and end.preload, when its
        pictures start loading out of sight."""
        values = {}
        for kind in segments.KINDS:
            mark = self.plan.marks.get(kind)
            end = (self.plan.scene[0] if kind == "credits" and mark and self.plan.scene else mark.end) if mark else 0
            values["seg.{}.start".format(kind)] = _secs(mark.start) if mark else ""
            values["seg.{}.end".format(kind)] = _secs(end) if mark else ""
        for kind in segments.BUTTONS:
            mark = self.offered(kind)
            on = bool(mark) and kind not in self.watched
            # A segment that will skip by itself as playback reaches it opens no button: the skin,
            # rounding Player.Time, would open it half a second before the jump
            ahead = kind not in self.handled and self.automatic(kind)
            window = self.windows.get(kind) if on and kind not in self.dismissed and not ahead else None
            values["skip.{}.start".format(kind)] = _secs(mark.start) if on else ""
            values["skip.{}.end".format(kind)] = _secs(mark.end) if on else ""
            values["skip.{}.from".format(kind)] = _secs(window[0]) if window else ""
            values["skip.{}.until".format(kind)] = _secs(window[1]) if window else ""
        values["skip.undo"] = self.undo[0] if self.undo else ""
        values["skip.undo.from"] = _secs(self.undo[1]) if self.undo else ""
        values["skip.undo.until"] = _secs(self.undo[2]) if self.undo else ""
        start = self.card_from()
        shown = start is not None and not self.card_dismissed and not self.sleep
        values["next.from"] = _secs(start) if shown else ""
        values["next.until"] = _secs(self.length + 1) if shown else ""
        counting = shown and self.counting()
        base = int(round(self.count_from if self.count_from is not None else start)) if counting else 0
        count = self.settings.countdown if counting else 0
        for j in range(MOST_COUNT + 1):
            values["next.c{}".format(j)] = str(base + j) if j <= count and counting else ""
        for j in range(MOST_COUNT):
            values["next.n{}".format(j)] = str(count - j) if j < count else ""
        values["next.count"] = str(count) if counting else ""
        following = self.facts.next
        values["next.kind"] = ("" if not shown else "still" if self.still else
                               "season" if following and following.new_season else "next")
        windows = self.end_windows()
        for place, suffix in enumerate(("", "2")):
            window = windows[place] if place < len(windows) else None
            values["end.from" + suffix] = _secs(window[0]) if window else ""
            values["end.until" + suffix] = _secs(window[1]) if window else ""
        values["end.preload"] = _secs(max(0.0, windows[0][0] - END_PRELOAD)) if windows else ""
        return values

    # ----- helpers ---------------------------------------------------------------------------------

    def _start_of(self, kind):
        mark = self.plan.marks.get(kind)
        return mark.start if mark else 0.0

    @staticmethod
    def _natural(mark):
        return mark.start, min(mark.start + BUTTON_FOR, mark.end)

    def _reached(self, position):
        credits = self.plan.marks.get("credits")
        if credits and credits.sure and position >= credits.start:
            self.credits_reached = True

    def _due_at(self):
        """When the next episode starts by itself (playback seconds), or None."""
        if not self.autoplay() or self.next_asked:
            return None
        end = self.length - END_LEAD
        if self.counting():
            start = self.count_from if self.count_from is not None else self.card_from()
            return min(end, start + self.settings.countdown)
        return end

    def _due(self, position):
        moment = self._due_at()
        return moment is not None and position >= moment

    def _skip(self, kind, now, by_itself):
        """The jump over `kind`'s segment, and over what follows at once and would skip by itself
        too; after a jump made by itself, the undo, unless a button opens where it lands."""
        mark = self.plan.marks[kind]
        target = segments.landing(mark, self.length)
        if target < self.position:  # past a probable mark's last second already: its end, never back
            target = max(self.position, min(mark.end, self.length - 2.0))
        skipped = [(kind, by_itself)]
        self.handled.add(kind)
        self.windows[kind] = None
        for other in sorted(segments.BUTTONS, key=self._start_of):
            following = self.offered(other)
            if (following and other not in self.handled and following.start - segments.NEXT_TO <= target
                    < following.end and self.automatic(other)):
                target = segments.landing(following, self.length)
                skipped.append((other, True))
                self.handled.add(other)
                self.windows[other] = None
        last, automatic = skipped[-1]
        clash = any(self.offered(other) and other not in self.handled
                    and target - 1 <= self.offered(other).start < target + UNDO_FOR + 1
                    for other in segments.BUTTONS)
        self.undo = (last, target, target + UNDO_FOR) if automatic and not clash else None
        self.position = target
        return [("seek", target)]


# ----- what the service remembers across playbacks (service.kodyfin's skips.json) -------------------

class Memory(object):
    """The binge rule (series -> {binge: until, source}) and the episode each series last ended
    (series -> {ended: when, next: the episode after it}). `data` is the stored dict; times are
    epoch seconds."""

    def __init__(self, data=None):
        self.data = data if isinstance(data, dict) else {}

    def _series(self, series):
        entry = self.data.get(series)
        if not isinstance(entry, dict):
            entry = self.data[series] = {}
        return entry

    def binge(self, series, now):
        """The source the series' binge confirmed while it lasts, else None."""
        entry = self.data.get(series) or {}
        return entry.get("source") if (entry.get("binge") or 0) > now else None

    def arm(self, series, source, now):
        entry = self._series(series)
        entry["binge"], entry["source"] = now + BINGE_HOURS * 3600, source

    def disarm(self, series):
        entry = self.data.get(series)
        if isinstance(entry, dict):
            entry.pop("binge", None)
            entry.pop("source", None)

    def ended(self, series, next_id, now):
        """An episode of the series ended (it reached its credits or its end); next_id follows it."""
        entry = self._series(series)
        entry["ended"], entry["next"] = now, next_id

    def recent(self, series, item_id, now):
        """Whether the episode before this one ended under 12 hours ago: its recap is what was
        just seen."""
        entry = self.data.get(series) or {}
        return entry.get("next") == item_id and now - (entry.get("ended") or 0) < RECENT_HOURS * 3600

    def trimmed(self, now, keep=200):
        """The data without what is over (binges past, episodes that ended over 12 h ago), the
        newest `keep` series."""
        alive = {}
        for series, entry in self.data.items():
            if not isinstance(entry, dict):
                continue
            entry = dict(entry)
            if (entry.get("binge") or 0) <= now:
                entry.pop("binge", None)
                entry.pop("source", None)
            if now - (entry.get("ended") or 0) >= RECENT_HOURS * 3600:
                entry.pop("ended", None)
                entry.pop("next", None)
            if entry:
                alive[series] = entry
        newest = sorted(alive, key=lambda key: max(alive[key].get("ended") or 0, alive[key].get("binge") or 0))
        return {key: alive[key] for key in newest[-keep:]}
