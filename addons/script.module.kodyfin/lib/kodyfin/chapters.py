"""Chapters on the seek bar (mockup 65): a thin tick where each chapter after the first starts.

Kodi gives a file's chapters as Player.Chapters, "start1,end1,start2,end2,..." in percent of
the length. The skin draws the ticks with a ranges control from a property the service writes,
which Kodi parses with std::stof, so it only ever holds plain numbers. Pure.
"""

BAR = 1728  # px: the seek bar's width (PlayerIncludes.xml)
TICK = 2  # px: each mark, centred on its chapter's start


def starts(label):
    """The chapters' starts in percent, in order, from Kodi's Player.Chapters ([] if none or
    unreadable). Each end is the next one's start: Kodi leaves the last chapter's pair out (a file
    of six chapters gave five pairs, Kodi 22), so the ends name it."""
    try:
        values = [float(part) for part in (label or "").split(",") if part.strip()]
    except ValueError:
        return []
    return sorted({round(value, 3) for value in values if 0 <= value < 100})


SEGMENT_NEAR = 0.15  # percent of the bar: a chapter this close to a segment's edge is that segment


def marks(label, bar=BAR, tick=TICK, segments=()):
    """The ranges text for the marks: a `tick` px range centred on each chapter start but the
    first (the bar's own start) and any at its very ends; '' for fewer than two chapters.
    segments: the edges of the segment marks (percent): a chapter that starts on one is the
    segment's (Intro, Credits), drawn as its band and not as a tick (mockup 65)."""
    half = 50.0 * tick / bar
    found = [start for start in starts(label) if half < start < 100 - half
             and not any(abs(start - edge) <= SEGMENT_NEAR for edge in segments)]
    return ",".join("{:.3f},{:.3f}".format(start - half, start + half) for start in found)


def jump(chapter, count, forward):
    """Whether a chapter jump can go that way: forward from any chapter but the last, back from
    any (Kodi then goes to the chapter's start, or the previous one within its first 5 s).
    Kodi's ChapterOrBigStep actions take a 10-minute step instead where no chapter is left."""
    if count < 2 or chapter < 1:
        return False
    return chapter < count if forward else True
