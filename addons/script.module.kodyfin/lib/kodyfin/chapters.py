"""Chapters on the seek bar (mockup 65): a thin tick where each chapter after the first starts;
and the OSD's Capítulos panel (mockup 126): each chapter's start and name, OK jumps there.

Kodi gives a file's chapters as Player.Chapters, "start1,end1,start2,end2,..." in percent of
the length. The skin draws the ticks with a ranges control from a property the service writes,
which Kodi parses with std::stof, so it only ever holds plain numbers. Kodi 22 also names them
(JSON-RPC Player.GetChapters, whole seconds); Kodi 21 has only the percentages. Pure.
"""

import re

from . import fit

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


ROWS = 50  # the Capítulos panel's places (PlayerIncludes.xml)
NAME = ("inter-semibold", 30, 380)  # a row's name (osdname), between its start and Ahora, less 4
# A name that says nothing a number would not: "Chapter 01", "Capítulo 3", "Kapitel 12", "Ch. 2",
# or a time ("00:05:12.000"), as files often name their chapters
_UNNAMED = re.compile(r"^\s*(?:(?:chapter|chapitre|cap[ií]tulo|capitolo|kapitel|hoofdstuk|chap|cap|ch)\.?\s*\d+"
                      r"|\d{1,3}|\d{1,2}(?::\d{2}){1,2}(?:[.,]\d+)?)\s*$", re.IGNORECASE)


def listed(answer, label, total):
    """[(start in seconds, name)] of the file's chapters, in order: Kodi 22's Player.GetChapters
    answer ({"chapters": [{"index", "name", "time"}]}), else (Kodi 21, or no answer) the starts of
    Player.Chapters (label) in percent of `total` seconds, without names. [] for fewer than two."""
    found = []
    for chapter in (answer or {}).get("chapters") or []:
        try:
            found.append((float(chapter["time"]), (chapter.get("name") or "").strip()))
        except (KeyError, TypeError, ValueError):
            continue
    if not found and total > 0:
        found = [(start * total / 100.0, "") for start in starts(label)]
    found.sort(key=lambda chapter: chapter[0])
    return found if len(found) >= 2 else []


def clock(seconds):
    """21:00, 1:11:00, 0:00: where a chapter starts, as the seek bar says times."""
    seconds = int(seconds)
    hours, rest = divmod(seconds, 3600)
    minutes, secs = divmod(rest, 60)
    return "{}:{:02d}:{:02d}".format(hours, minutes, secs) if hours else "{}:{:02d}".format(minutes, secs)


def panel(found, unnamed):
    """{key: text} for the Capítulos panel: c1 to c50 with .time and .start (seconds, where OK
    jumps) and ccount; each named as the file names it, else unnamed ('Capítulo {number}'), cut to
    whole words and an ellipsis where it would not fit its line."""
    rows = {"ccount": str(len(found)) if found else ""}
    for place in range(1, ROWS + 1):
        chapter = found[place - 1] if place <= len(found) else None
        key = "c{}".format(place)
        if chapter:
            start, name = chapter
            named = name if name and not _UNNAMED.match(name) else unnamed.format(number=place)
            rows[key] = fit.first_fitting([named], *NAME)
            rows[key + ".time"] = clock(start)
            rows[key + ".start"] = "{:.3f}".format(start)
        else:
            rows[key] = rows[key + ".time"] = rows[key + ".start"] = ""
    return rows
