"""Segment marks on the player's seek bar (mockup 07): intro, recap and credits.

Pure: the service passes the media segments Jellyfin has for what plays and its length, and
publishes the result for the skin (PlayerIncludes.xml):
- the marks as "start,end,start,end" percentages for a ranges control. Kodi reads them with
  std::stof, which aborts Kodi on anything but a number, so only numbers are ever written;
- the label over the first intro or recap ("intro" or "recap") and its offset from the bar's
  start in px. Kodi cannot place a control from a property, so the skin moves the label with
  conditional slides of 1, 2, 4 ... 1024 px, one per bit of the offset;
- whether the credits are marked: their label sits at the bar's end.
"""

from collections import namedtuple

TICKS_PER_SECOND = 10000000
BAR_WIDTH = 1728  # px, the seek bar in PlayerIncludes.xml
LABEL_ROOM = 160  # px a label needs before the bar's end, where CRÉDITOS goes
BITS = 11  # 2 ** 11 > BAR_WIDTH
# Jellyfin's MediaSegmentType values that get a mark, and those whose label goes over it
MARKED = ("Intro", "Recap", "Outro", "Preview")
LABELLED = {"Intro": "intro", "Recap": "recap"}

Marks = namedtuple("Marks", "ranges label offset credits")
NONE = Marks("", "", 0, False)


def _percent(ticks, total):
    return max(0.0, min(100.0, (ticks or 0) * 100.0 / total))


def marks(segments, runtime_seconds):
    """Marks for these segments (Jellyfin's MediaSegmentDto: Type, StartTicks, EndTicks) on a
    bar runtime_seconds long. Overlapping marks merge, so none is drawn twice."""
    if not runtime_seconds or runtime_seconds <= 0:
        return NONE
    total = runtime_seconds * TICKS_PER_SECOND
    spans = []
    for segment in segments or []:
        kind = segment.get("Type")
        if kind not in MARKED:
            continue
        try:
            start = _percent(float(segment.get("StartTicks") or 0), total)
            end = _percent(float(segment.get("EndTicks") or 0), total)
        except (TypeError, ValueError):
            continue
        if end > start:
            spans.append((start, end, kind))
    spans.sort()

    merged = []
    for start, end, _ in spans:
        if merged and start <= merged[-1][1]:
            merged[-1][1] = max(merged[-1][1], end)
        else:
            merged.append([start, end])
    ranges = ",".join("{:.2f},{:.2f}".format(start, end) for start, end in merged)

    label, offset = "", 0
    first = next((span for span in spans if span[2] in LABELLED), None)
    if first:
        label = LABELLED[first[2]]
        offset = min(int(round(first[0] * BAR_WIDTH / 100.0)), BAR_WIDTH - LABEL_ROOM)
    return Marks(ranges, label, offset, any(span[2] == "Outro" for span in spans))


def bits(offset):
    """The offset as BITS flags, lowest first: the skin slides the label 2 ** k px for each."""
    offset = max(0, min(int(offset), 2 ** BITS - 1))
    return [bool(offset >> k & 1) for k in range(BITS)]


def is_ranges(text):
    """True when text is safe for the ranges control: pairs of plain numbers, or nothing."""
    if text == "":
        return True
    values = text.split(",")
    if len(values) % 2:
        return False
    try:
        numbers = [float(value) for value in values]
    except ValueError:
        return False
    if any(not value.replace(".", "", 1).isdigit() for value in values):
        return False  # no signs, exponents, spaces or "nan"
    return all(numbers[k] <= numbers[k + 1] for k in range(0, len(numbers), 2))


# What a skip button says for each kind of segment (the skin names them: SkipDialog.xml)
SKIPPED = {"Intro": "intro", "Recap": "recap", "Outro": "outro", "Preview": "preview"}


def current(segments, position):
    """(kind, seconds left) of the segment playing at position (seconds), as JellyCon's skip
    button shows it: kind is intro, recap, outro or preview; (None, 0) outside them."""
    for segment in segments or []:
        kind = SKIPPED.get(segment.get("Type"))
        try:
            start = float(segment.get("StartTicks") or 0) / TICKS_PER_SECOND
            end = float(segment.get("EndTicks") or 0) / TICKS_PER_SECOND
        except (TypeError, ValueError):
            continue
        if kind and start <= position < end:
            return kind, int(end - position + 0.999)
    return None, 0
