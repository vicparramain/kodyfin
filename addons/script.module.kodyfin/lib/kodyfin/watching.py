"""¿Sigues ahí? and Apagar al terminar este episodio (spec: Experience additions). Pure.

- ¿Sigues ahí?: an episode that is the third in a row to play with no key pressed (the first one
  started by hand counts) asks, at its end, before the next starts by itself: the next-episode
  card (mockup 64) shows the question instead of its countdown, and playback stops at the end
  when nobody answers. Episodes chain only through the next episode the service found for the
  one before, so an episode started by hand starts the count again; a key does too.
- Apagar al terminar este episodio: playback stops at the end of the episode on show, so nothing
  plays next and Kodi stays idle: the TV sleeps by itself.
"""

IN_A_ROW = 3  # episodes played with no key before ¿Sigues ahí?
STOP_BEFORE_END = 1.5  # seconds: what stops at the end stops this close to it, before anything next


class Streak(object):
    """Episodes played one after the other with no key. Call next_known() once the service has
    found the episode after the one playing, and started() when a new item starts."""

    def __init__(self):
        self.count = 0  # episodes before the one playing that led to it with no key
        self.started_at = None
        self.expected = None  # the next episode of the one playing

    def next_known(self, next_id):
        self.expected = next_id or None

    def started(self, item_id, now, idle):
        """A new item started at `now` (seconds, monotonic), `idle` seconds after the last key."""
        through = (self.started_at is not None and item_id == self.expected
                   and self.untouched(now, idle))
        self.count = self.count + 1 if through else 0
        self.started_at = now
        self.expected = None

    def untouched(self, now, idle):
        """No key since the item playing started."""
        return self.started_at is not None and idle + 1 >= now - self.started_at

    def asking(self, now, idle):
        """¿Sigues ahí?: the episode playing is the third in a row and no key came since it started."""
        return self.count >= IN_A_ROW - 1 and self.untouched(now, idle)


def at_end(position, total):
    """Whether playback, at `position` of `total` seconds, is close enough to its end to stop."""
    return bool(total) and total - position <= STOP_BEFORE_END
