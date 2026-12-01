"""Segments: where the recap, the intro, a preview and the credits are in what plays (spec: Skips
and the next episode). Pure: the service passes each source's answer and the file's length.

- Kinds: recap, intro, preview and credits. Credits get the next-episode card; the others the
  skip button. A preview right after the credits counts as credits; a scene after the credits is
  kept apart, so nothing covers it.
- Sources, in this order of preference: the server's media segments, chapter names in the file,
  TheIntroDB, IntroDB, AniSkip, and for credits alone the distance from the end that the series'
  other episodes agree on.
- Trust: a mark is sure from the server; from chapters in a file with three or more of them;
  from TheIntroDB with the release matched (its group's length within 3 s of the file) and two or
  more submissions; from AniSkip with the episode's length within 3 s; or when two sources agree
  within 2 s. Anything else is probable. Only sure marks act by themselves.
- Plausibility: marks that cannot be right are dropped (an intro under 10 s or over 3 min or in
  the last 40 %, a recap over 4 min, credits under 10 s, anything past the file's end).
- The seek bar: the marks as a ranges control's "start,end,..." percentages (Kodi reads them with
  std::stof, which aborts Kodi on anything but a number, so only numbers are ever written), and
  one label at the bar's start, moved by eleven conditional slides of 1, 2, 4 ... 1024 px, one
  per bit of its offset (Kodi places no control from a property).
"""

import re
import unicodedata
from collections import namedtuple

TICKS_PER_SECOND = 10000000
BAR_WIDTH = 1728  # px, the seek bar in PlayerIncludes.xml
LABEL_ROOM = 208  # px a label needs before the bar's end, where CRÉDITOS goes (both JetBrains Mono
                  # 21, 13 px a character: RESUMEN's 91 and CRÉDITOS' 104, and a gap)
BITS = 11  # 2 ** 11 > BAR_WIDTH

KINDS = ("recap", "intro", "preview", "credits")
BUTTONS = ("recap", "intro", "preview")  # what the skip button offers; credits get the card
SOURCES = ("jellyfin", "chapters", "theintrodb", "introdb", "aniskip", "series")

RELEASE_MATCH = 3.0  # s: a source's release this close to the file's length is the file's
AGREE = 2.0  # s: two sources this close agree
PAST_END = 2.0  # s: a mark ending this little past the file's end is cut there; more, dropped
SERIES_AGREE = 5.0  # s: the series' other episodes agree on their credits' distance from the end
SCENE = 20.0  # s: more picture than this after the credits is a scene, never covered
NEXT_TO = 2.0  # s: a preview this close after the credits is part of them

# A mark: kind, start and end in seconds, whether it is sure, and where it came from
Mark = namedtuple("Mark", "kind start end sure source")
# What one playback knows: the marks by kind, a scene after the credits (start, end) and the
# credits that follow it (start, end), each or None, and the file's length
Plan = namedtuple("Plan", "marks scene tail length")
EMPTY = Plan({}, None, None, 0.0)


# ----- the sources' answers --------------------------------------------------------------------

JELLYFIN_KINDS = {"Intro": "intro", "Recap": "recap", "Outro": "credits", "Preview": "preview"}


def from_jellyfin(segments):
    """The server's media segments (MediaSegmentDto: Type, StartTicks, EndTicks): all sure."""
    found = []
    for segment in segments or []:
        kind = JELLYFIN_KINDS.get(segment.get("Type"))
        try:
            start = float(segment.get("StartTicks") or 0) / TICKS_PER_SECOND
            end = float(segment.get("EndTicks") or 0) / TICKS_PER_SECOND
        except (TypeError, ValueError):
            continue
        if kind and end > start:
            found.append(Mark(kind, start, end, True, "jellyfin"))
    return found


# Chapter names as releases keep the streaming services' own marks, compared without case,
# accents, punctuation or a trailing number ("OP 2", "Opening-1")
CHAPTER_NAMES = {
    "intro": {"intro", "opening", "op", "skip intro", "opening credits", "opening theme", "opening song",
              "title sequence", "main title", "main titles", "intro song", "theme song", "opening titles"},
    "credits": {"credits", "end credits", "ending", "ed", "outro", "closing credits", "ending credits",
                "end titles", "ending song", "ending theme", "closing", "creditos", "creditos finales"},
    "recap": {"recap", "previously", "previously on", "resumen", "anteriormente", "summary"},
    "preview": {"preview", "next episode preview", "nep", "next episode", "next time", "avance",
                "next preview", "episode preview", "next ep preview", "next on"},
}


def chapter_kind(name):
    """The kind a chapter's name says (intro, credits, recap, preview), or None for a story part."""
    text = unicodedata.normalize("NFKD", name or "").encode("ascii", "ignore").decode("ascii").lower()
    text = re.sub(r"[^a-z0-9]+", " ", text).strip()
    text = re.sub(r"\s*\d+$", "", text).strip()
    if text.startswith("previously on "):
        text = "previously on"
    for kind, names in CHAPTER_NAMES.items():
        if text in names:
            return kind
    return None


def from_chapters(chapters, length):
    """The chapters the server read from the file (StartPositionTicks, Name), each to the next
    one's start or the file's end; those named as a kind become its mark, adjacent ones joined.
    Sure in a file with three or more chapters: a full set kept from the source."""
    starts = []
    for chapter in chapters or []:
        try:
            starts.append((float(chapter.get("StartPositionTicks") or 0) / TICKS_PER_SECOND, chapter.get("Name")))
        except (TypeError, ValueError):
            continue
    starts.sort(key=lambda pair: pair[0])
    sure = len(starts) >= 3
    found = []
    for k, (start, name) in enumerate(starts):
        kind = chapter_kind(name)
        end = starts[k + 1][0] if k + 1 < len(starts) else length
        if not kind or end <= start:
            continue
        if found and found[-1].kind == kind and abs(found[-1].end - start) < 0.5:
            found[-1] = found[-1]._replace(end=end)
        else:
            found.append(Mark(kind, start, end, sure, "chapters"))
    return found


def _seconds(ms):
    try:
        return None if ms is None else float(ms) / 1000.0
    except (TypeError, ValueError):
        return None


def from_theintrodb(answer, length):
    """TheIntroDB's /v4/media answer (details=true). Its intros and recaps may start at null (the
    file's start), credits and previews end at null (the file's end); a 0 there means no segment.
    Sure with the release matched (group_duration_ms within 3 s of the file) and two or more
    submissions. Credits in two pieces leave a scene between them (Plan.tail)."""
    answer = answer or {}
    group = _seconds(answer.get("group_duration_ms"))
    matched = group is not None and abs(group - length) <= RELEASE_MATCH
    found = []
    for kind in KINDS:
        for segment in answer.get(kind) or []:
            if not isinstance(segment, dict):
                continue
            start, end = _seconds(segment.get("start_ms")), _seconds(segment.get("end_ms"))
            if kind in ("intro", "recap"):
                start = 0.0 if start is None else start
                if not end:
                    continue
            else:
                if not start:
                    continue
                end = length if end is None else end
                if not end:
                    continue
            sure = matched and (segment.get("submission_count") or 0) >= 2
            found.append(Mark(kind, start, end, sure, "theintrodb"))
    return found


INTRODB_KINDS = {"intro": "intro", "recap": "recap", "outro": "credits"}


def from_introdb(answer):
    """IntroDB's /segments answer: one intro, recap and outro (credits) each or null, from any
    release: probable. A film's post_credits is the scene after its credits, returned apart."""
    answer = answer or {}
    found = []
    for key, kind in INTRODB_KINDS.items():
        segment = answer.get(key)
        if not isinstance(segment, dict):
            continue
        start, end = _seconds(segment.get("start_ms")), _seconds(segment.get("end_ms"))
        if start is not None and end and end > start:
            found.append(Mark(kind, start, end, False, "introdb"))
    return found


def introdb_scene(answer):
    """A film's scene after its credits from IntroDB (start, end), or None."""
    segment = (answer or {}).get("post_credits")
    if not isinstance(segment, dict):
        return None
    start, end = _seconds(segment.get("start_ms")), _seconds(segment.get("end_ms"))
    return (start, end) if start is not None and end and end > start else None


# AniSkip's kinds: openings and endings sung over the story (mixed-op, mixed-ed) get no mark, as
# skipping them skips the story
ANISKIP_KINDS = {"op": "intro", "ed": "credits", "recap": "recap"}


def from_aniskip(answer, length):
    """AniSkip's /v2/skip-times answer: the best voted mark of each type, each with the length of
    the release it was taken from. Sure when that length is within 3 s of the file's."""
    found = []
    for result in (answer or {}).get("results") or []:
        kind = ANISKIP_KINDS.get(result.get("skipType"))
        interval = result.get("interval") or {}
        try:
            start, end = float(interval.get("startTime")), float(interval.get("endTime"))
            release = float(result.get("episodeLength") or 0)
        except (TypeError, ValueError):
            continue
        if kind and end > start:
            sure = bool(release) and abs(release - length) <= RELEASE_MATCH
            found.append(Mark(kind, start, end, sure, "aniskip"))
    return found


def from_series(distances, length):
    """For credits alone: the distance from the end (seconds) that the series' other episodes
    agree on within 5 s, at least two of them, as a probable mark for this file; else None."""
    distances = sorted(d for d in distances or [] if d and d > 0)
    if len(distances) < 2 or distances[-1] - distances[0] > SERIES_AGREE:
        return None
    middle = distances[len(distances) // 2]
    return Mark("credits", length - middle, length, False, "series")


# ----- the rules ---------------------------------------------------------------------------------

def plausible(mark, length):
    """The mark, cut at the file's end when it ends a little past it, or None when it cannot be
    right: an intro under 10 s or over 3 min, a recap under 5 s or over 4 min, an intro or recap in
    the last 40 %, credits under 10 s, a preview under 5 s, or anything past the file's end."""
    if not length or mark.start < 0 or mark.start >= length or mark.end > length + PAST_END:
        return None
    mark = mark._replace(end=min(mark.end, length))
    size = mark.end - mark.start
    if mark.kind == "intro" and not 10 <= size <= 180:
        return None
    if mark.kind == "recap" and not 5 <= size <= 240:
        return None
    if mark.kind in ("intro", "recap") and mark.start > 0.6 * length:
        return None
    if mark.kind == "credits" and size < 10:
        return None
    if mark.kind == "preview" and size < 5:
        return None
    return mark


def _agree(one, other):
    if abs(one.start - other.start) > AGREE:
        return False
    return one.kind == "credits" or abs(one.end - other.end) <= AGREE


def _order(mark):
    return (not mark.sure, SOURCES.index(mark.source) if mark.source in SOURCES else len(SOURCES))


def plan(candidates, length, scene=None):
    """The plan for a file of `length` seconds from every source's marks: per kind the surest
    (sure first, then the sources' order), made sure when another source agrees with it. A
    preview right after the credits joins them; more than 20 s of picture after the credits is a
    scene (or `scene`, a film's post-credits scene from IntroDB), and credits after it the tail."""
    if not length or length <= 0:
        return EMPTY
    kept = [mark for mark in (plausible(m, length) for m in candidates or []) if mark]
    marks, tail = {}, None
    for kind in KINDS:
        mine = [mark for mark in kept if mark.kind == kind]
        if kind == "credits" and len(mine) > 1:
            # TheIntroDB's credits in two pieces: the second is the tail after a scene
            pieces = sorted((m for m in mine if m.source == "theintrodb"), key=lambda m: m.start)
            if len(pieces) > 1:
                tail = (pieces[1].start, pieces[1].end)
                mine = [m for m in mine if m is not pieces[1]]
        if not mine:
            continue
        agreed = []
        for mark in mine:
            peers = [other for other in mine if other.source != mark.source and _agree(mark, other)]
            if peers:
                # Credits agree on their start; the longest of them says whether a scene follows
                end = max([mark.end] + [peer.end for peer in peers]) if kind == "credits" else mark.end
                mark = mark._replace(sure=True, end=end)
            agreed.append(mark)
        marks[kind] = min(agreed, key=_order)
    credits, preview = marks.get("credits"), marks.get("preview")
    if credits and preview and credits.end - NEXT_TO <= preview.start <= credits.end + NEXT_TO:
        marks["credits"] = credits = credits._replace(end=max(credits.end, preview.end))
        del marks["preview"]
    if credits and tail and tail[0] <= credits.end:
        tail = None
    if credits and not scene:
        if tail:
            scene = (credits.end, tail[0])
        elif length - credits.end > SCENE:
            scene = (credits.end, length)
    elif not credits:
        scene, tail = None, None
    return Plan(marks, scene, tail, float(length))


def landing(mark, length=None):
    """Where a skip lands: on a sure mark's end, a second before a probable one's (Max lands on
    the segment's last second), never before its start nor closer to the end than 2 s."""
    end = mark.end if mark.sure else max(mark.start, mark.end - 1.0)
    if length:
        end = min(end, length - 2.0)
    return end


def credits_distance(plan):
    """How far from the end the plan's credits start (seconds), for the series' other episodes;
    None without credits or with one only guessed from the series."""
    credits = plan.marks.get("credits")
    if not credits or credits.source == "series":
        return None
    return plan.length - credits.start


# ----- the seek bar ----------------------------------------------------------------------------------

def _percent(seconds, length):
    return max(0.0, min(100.0, seconds * 100.0 / length))


def ranges(plan):
    """The marks as "start,end,start,end" percentages for the ranges control: recap, intro,
    preview and credits, the credits cut where a scene plays after them; overlaps merge."""
    if not plan.length:
        return ""
    spans = []
    for kind in KINDS:
        mark = plan.marks.get(kind)
        if not mark:
            continue
        end = plan.scene[0] if kind == "credits" and plan.scene else mark.end
        spans.append((mark.start, end))
    if plan.tail:
        spans.append(plan.tail)
    spans.sort()
    merged = []
    for start, end in spans:
        start, end = _percent(start, plan.length), _percent(end, plan.length)
        if end <= start:
            continue
        if merged and start <= merged[-1][1]:
            merged[-1][1] = max(merged[-1][1], end)
        else:
            merged.append([start, end])
    return ",".join("{:.2f},{:.2f}".format(start, end) for start, end in merged)


Label = namedtuple("Label", "kind offset start end")
NO_LABEL = Label("", 0, 0, 0)


def label(plan, position):
    """The one label at the bar's start (mockup 65): the segment playing, else the next one ahead,
    else the last one passed (recap, intro or preview: credits keep the bar's end); its offset in
    px from the bar's start, kept clear of CRÉDITOS, and its span, for the skin to say it is on."""
    marks = sorted((plan.marks[kind] for kind in BUTTONS if kind in plan.marks), key=lambda m: m.start)
    if not marks or not plan.length:
        return NO_LABEL
    chosen = (next((m for m in marks if m.start <= position < m.end), None)
              or next((m for m in marks if m.start > position), None) or marks[-1])
    offset = min(int(round(chosen.start * BAR_WIDTH / plan.length)), BAR_WIDTH - LABEL_ROOM)
    return Label(chosen.kind, max(0, offset), chosen.start, chosen.end)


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


def current(plan, position):
    """(kind, seconds left) of the skippable segment playing at position, (None, 0) outside them:
    what the button's note says ("Intro · termina en 1:08")."""
    for kind in BUTTONS:
        mark = plan.marks.get(kind)
        if mark and mark.start <= position < mark.end:
            return kind, int(mark.end - position + 0.999)
    return None, 0
