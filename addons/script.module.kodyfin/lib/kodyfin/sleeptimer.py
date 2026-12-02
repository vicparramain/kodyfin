"""The player's Temporizador (spec: Experience additions): playback stops at the end of what plays, or
15, 30, 60 or 90 minutes from now, and the TV goes to sleep. Pure: service.kodyfin's nowplaying.py holds
one Timer and asks it as the video plays (its own clock, monotonic seconds).

- end: at the end of the item on show (watching.STOP_BEFORE_END before it, before anything next starts);
  it ends with that item.
- minutes: when they are up, whatever plays then (an episode that follows by itself keeps it).
- A minute before (WARN_AHEAD) a one-line toast; any key from then on cancels the timer.
- FADE seconds before, the picture fades to black; then playback stops and the device sleeps (the
  companion's accessibility service), or Kodyfin's screensaver shows where it cannot.
"""

CHOICES = ("end", "15", "30", "60", "90", "off")
WARN_AHEAD = 60.0  # s before it fires: the toast
FADE = 1.5  # s the picture takes to fade to black before playback stops
STOP_BEFORE_END = 1.5  # s: as watching.STOP_BEFORE_END, so nothing next starts


class Timer(object):
    def __init__(self):
        self.mode = None  # "end", "minutes" or None
        self.deadline = None  # monotonic s, for minutes
        self.warned_at = None

    @property
    def armed(self):
        return self.mode is not None

    def arm(self, choice, now):
        """A choice of CHOICES at now; "off" (or anything else) cancels."""
        if choice not in CHOICES or choice == "off":
            self.cancel()
            return
        self.mode = "end" if choice == "end" else "minutes"
        self.deadline = None if choice == "end" else now + int(choice) * 60
        self.warned_at = None

    def cancel(self):
        self.mode = self.deadline = self.warned_at = None

    def choice(self, now):
        """What the menu marks as chosen: end, the minutes it was set to (rounded up to a choice) or off."""
        if self.mode == "end":
            return "end"
        if self.mode == "minutes":
            left = (self.deadline - now) / 60.0
            return next((value for value in ("15", "30", "60", "90") if left <= int(value)), "90")
        return "off"

    def left(self, now, position=None, total=None):
        """Seconds until playback stops, or None: not armed, or an end not known yet."""
        if self.mode == "minutes":
            return max(0.0, self.deadline - now)
        if self.mode == "end" and total:
            return max(0.0, total - (position or 0.0) - STOP_BEFORE_END)
        return None

    def warn(self, now, position=None, total=None):
        """True once, as the toast goes up: a minute or less before it fires."""
        if self.warned_at is not None:
            return False
        left = self.left(now, position, total)
        if left is None or left > WARN_AHEAD or left <= FADE:
            return False
        self.warned_at = now
        return True

    def keyed(self, now, idle):
        """A key since the toast (idle: seconds since the last key) cancels the timer: True then."""
        if self.warned_at is None or idle + 1 >= now - self.warned_at:
            return False
        self.cancel()
        return True

    def fading(self, now, position=None, total=None):
        left = self.left(now, position, total)
        return left is not None and left <= FADE

    def due(self, now, position=None, total=None):
        left = self.left(now, position, total)
        return left is not None and left <= 0

    def minutes_left(self, now, position=None, total=None):
        """Whole minutes left, rounded up (the OSD's moon), or None."""
        left = self.left(now, position, total)
        return None if left is None else int((left + 59) // 60)
