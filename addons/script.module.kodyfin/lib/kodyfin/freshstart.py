"""Inicio fresh after hours asleep (spec: Experience additions), as Netflix does: after the device
slept, or Kodi sat with no key, for ASLEEP or more, the first wake brings Inicio back to its top,
Seguir viendo reloaded and the focus on its first card.

Watch follows the service's view of time; the service does the reset (service.kodyfin's
fresh_inicio) when it is due, never while a video plays or is paused, and never over a dialog.
Three ways to be due:
- the device slept ASLEEP or more: System.OnSleep then System.OnWake (wall clock between them);
- the service's own loop stopped that long (Android froze the process while the device slept,
  with or without the notifications): a gap in its ticks, by the wall clock;
- nobody pressed a key for ASLEEP (the screensaver showing, or the TV left on): the first key
  after it, or the screensaver ending, which swallows that key.

Pure: the service passes the wall clock and Kodi's idle time.
"""

ASLEEP = 4 * 3600  # seconds asleep, or with no key, after which Inicio starts again from its top
BACK = 5  # seconds of idle time under which someone is using Kodi again
WAIT = 60  # seconds a due reset waits for the player or a dialog to be gone, then lets go


class Watch(object):
    """Tells the service when Inicio is due to start again from its top (due)."""

    def __init__(self, wall):
        self.last_tick = wall
        self.slept_at = None
        self.idle_long = False
        self.due_since = None

    @property
    def due(self):
        return self.due_since is not None

    def _due(self, wall):
        if self.due_since is None:
            self.due_since = wall

    def tick(self, wall, idle):
        """A turn of the service's loop: the wall clock (s) and Kodi's idle time (s)."""
        if wall - self.last_tick >= ASLEEP:
            self._due(wall)  # the loop was frozen that long: the device slept
        self.last_tick = wall
        if idle >= ASLEEP:
            self.idle_long = True
        elif self.idle_long and idle < BACK:
            self.idle_long = False
            self._due(wall)

    def sleep(self, wall):
        """System.OnSleep."""
        self.slept_at = wall

    def wake(self, wall):
        """System.OnWake."""
        if self.slept_at is not None and wall - self.slept_at >= ASLEEP:
            self._due(wall)
        self.slept_at = None

    def screensaver_ended(self, wall):
        """Kodi's screensaver ended (the first key after a long idle, which it swallows)."""
        if self.idle_long:
            self.idle_long = False
            self._due(wall)

    def hold(self, wall):
        """The screensaver still shows: a due reset waits for it to end, however long, and comes a
        moment after (the screensaver swallows the key that ends it)."""
        if self.due_since is not None:
            self.due_since = wall

    def expired(self, wall):
        """A due reset that waited WAIT for the player or a dialog: let it go."""
        return self.due_since is not None and wall - self.due_since > WAIT

    def done(self):
        self.due_since = None
