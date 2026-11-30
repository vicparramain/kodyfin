"""Where a title's credits start when no source marks them for sure (spec: When a film ends): where
the file's own chapters say, else just after its last line of dialogue, read from its text
subtitles (kodyfin.subtitletext), else from a probable mark or its length. Pure: the service
passes the plan's probable mark, the cues it keeps and the file's length.

- Lines: the cues that are speech. Left out: sounds ("[Música]", subtitletext.is_sound), song
  lyrics (a credits song is written between ♪ or #), signs (a line in capitals: a place's name,
  "MARVEL TELEVISION / presenta", "FIN", read from pictures as "FlN" too; the title itself, the
  title card) and the subtitles' and the dub's own credits ("Subtítulos: ...", "Supervisión
  creativa ...").
- The film's end: its last line. A group of lines after a long silence that ends close to the
  file's end plays after the credits (a post-credits scene): the end panel steps aside for it,
  and the line before the silence is the film's last. Further from the end such a group may as
  well be the film's last scene after a long wordless one, so it counts as the film: the panel
  comes later rather than over the film (a song written without ♪, scenes inside the credits).
- The guess, in this order: a probable credits mark from the file's own chapters ("Credits" in
  a file of two chapters: the file names them, though not surely enough to act by itself); a
  probable mark from the other sources that starts within MARK_AFTER after the last line; OFFSET
  after the last line (on 24 of the server's films and episodes the credits came 0 to 90 s after
  it, half of them within 15 s: the panel comes as they start or a little before); without lines,
  a probable mark; else SHARE of a film's length before its end, at least SHORTEST (early rather
  than late), or an episode's last minute. A mark or a last line further than REACH from the end
  is not where credits are (another cut, a track that stops short, or an ending of five wordless
  minutes, which the panel must not cover: one episode measured).
"""

import re
import unicodedata
from collections import namedtuple

from . import subtitletext

OFFSET = 5.0  # s after the last line
MARK_AFTER = 120.0  # s: a probable credits mark this soon after the last line is taken
SPLIT = 30.0  # s of silence that part two groups of lines
CREDITS_SILENCE = 120.0  # s: a group of lines after this long a silence...
POST_END = 60.0  # ...ending this close to the end plays after the credits
SCENE_LEAD = 10.0  # s: the panel steps aside this long before such a scene's first line...
SCENE_TAIL = 5.0  # ...and comes back this long after its last
REACH = 0.12  # of the length: credits start within a file's last 12 % (the longest seen: 10.3 %)
SHARE = 0.07  # of a film's length before its end, without lines or a mark...
SHORTEST = 180.0  # ...and at least 3 minutes
EPISODE_LAST = 60.0  # s: an episode's last minute, without lines or a mark

# The guess: where the credits start, the scenes after them [(from, until)] that the end panel
# steps aside for, and what it comes from ("mark", "dialogue" or "length")
Ending = namedtuple("Ending", "start scenes source")

_LYRIC = re.compile(r"^[\s\-–—]*[♪♫#]|[♪♫#]\s*$")
_CREDIT = re.compile(r"^\W*(?:subt[ií]tul\w*|traduc\w*|subtitle\w*|translat\w*|sincroni\w*|sync\w*|ripped|"
                     r"adaptaci[oó]n)\b.*?(?::|\bpor\b|\bby\b)|www\.|https?://|opensubtitles|addic7ed|subdivx|"
                     r"doblaje|supervisi[oó]n creativa|dubbing", re.IGNORECASE | re.DOTALL)
_LETTERS = re.compile(r"[^\W\d_]")
_WORDS = re.compile(r"[^\W_]+")
SIGN_LETTERS = 3  # a line of this many letters or more, all capitals, is a sign ("FIN")...
CAPITAL_TRACK = 0.5  # ...unless the track writes this share of its cues so (old captions)
OCR_LOWER = "il"  # what a track read from pictures makes of I and ¡ ("FlN", "iNOS VEMOS")


def _capitals(text):
    """Whether a line of the cue is in capitals, an l or i read for I or ¡ aside."""
    for line in text.split("\n"):
        letters = _LETTERS.findall(line)
        sure = [letter for letter in letters if letter not in OCR_LOWER]
        if len(letters) >= SIGN_LETTERS and len(sure) >= 2 and not any(letter.islower() for letter in sure):
            return True
    return False


def _plain(text):
    text = unicodedata.normalize("NFKD", text or "").casefold()
    return " ".join(_WORDS.findall("".join(c for c in text if not unicodedata.combining(c))))


def lines(cues, titles=()):
    """[(start, end)] of the cues that are speech, in order (kodyfin.subtitletext's Cues); titles:
    the title's names (a cue that only says one is its title card)."""
    cues = list(cues or [])
    signs = sum(1 for cue in cues if _capitals(cue.text or "")) <= CAPITAL_TRACK * len(cues)
    names = {_plain(title) for title in titles if _plain(title)}
    found = []
    for cue in cues:
        text = (cue.text or "").strip()
        if not text or subtitletext.is_sound(text) or _LYRIC.search(text) or _CREDIT.search(text):
            continue
        if (signs and _capitals(text)) or _plain(text) in names:
            continue
        found.append((cue.start, cue.end))
    return sorted(found)


def _groups(found):
    groups = []  # [first start, last end]
    for start, end in found:
        if groups and start - groups[-1][1] < SPLIT:
            groups[-1][1] = max(groups[-1][1], end)
        else:
            groups.append([start, end])
    return groups


def film_end(found, length):
    """(the end of the film's last line, [(from, until)] of a scene after the credits that the
    panel steps aside for), or None without lines or when they stop short of the end."""
    groups = _groups(found or [])
    if not groups or not length:
        return None
    scenes = []
    first, last = groups[-1]
    if len(groups) > 1 and length - last <= POST_END and first - groups[-2][1] >= CREDITS_SILENCE:
        scenes.append((first - SCENE_LEAD, min(length, last + SCENE_TAIL)))
        groups = groups[:-1]
    end = groups[-1][1]
    if end > length or length - end > REACH * length:
        return None
    return end, scenes


def _within(mark, length):
    """A probable mark's start when it is where credits can be (the last REACH of the file)."""
    if mark is None or not length:
        return None
    return mark.start if length - REACH * length <= mark.start < length else None


def decided(length, mark=None):
    """Whether the plan's credits mark says where the credits start whatever the dialogue says: a
    sure one, or the file's own chapters near the end. The dialogue is read only when it is not
    (the first request for a file's subtitles has the server read the whole file)."""
    if mark is None:
        return False
    return mark.sure or (mark.source == "chapters" and _within(mark, length) is not None)


def guess(length, mark=None, scene=None, found=None, film=True):
    """The Ending of a file of `length` seconds without a sure credits mark, or None without a
    length. mark: the plan's probable credits mark (kodyfin.segments.Mark) or None; scene: the
    plan's scene after it, (from, until); found: the speech lines (lines()), None while unknown;
    film: else an episode."""
    if not length:
        return None
    at = _within(mark, length)
    ended = film_end(found, length)
    after = ended[1] if ended else []
    if at is not None and (mark.source == "chapters" or not ended or ended[0] - 1.0 <= at <= ended[0] + MARK_AFTER):
        start, source, steps = at, "mark", ([tuple(scene)] if scene else []) + after
    elif ended:
        start, source, steps = min(ended[0] + OFFSET, length), "dialogue", after
    elif film:
        start, source, steps = max(0.0, length - max(SHORTEST, SHARE * length)), "length", []
    else:
        start, source, steps = max(0.0, length - EPISODE_LAST), "length", []
    scenes = []
    for begin, end in sorted(steps):
        begin = max(begin, start)
        if end <= begin:
            continue
        if scenes and begin <= scenes[-1][1]:
            scenes[-1] = (scenes[-1][0], max(scenes[-1][1], end))
        else:
            scenes.append((begin, end))
    return Ending(start, scenes, source)
