"""Spanish subtitles translated by Gemini for a title that has none (spec: Player additions, AI
subtitles).

When: a film or episode whose tracks hold no full Spanish subtitles (none in the file, none
external, none downloaded: whatever Kodi lists, and none the server lists) but a text track in
another language, English first. The Audio y subtítulos panel offers "Español · traducidos con
IA"; with the auto_subtitles rule and service.kodyfin's ai_subtitles on, it starts by itself as the
file starts, when the audio is in another language.

How (the service's resources/lib/aisubs.py drives it):
- The source track's cues (kodyfin.subtitletext) go to Gemini in runs of consecutive cues ahead of
  where playback is: a small one first, where it starts, so the first lines come in seconds, then
  larger ones (Translation.run), never more than LEAD ahead, one request at a time, paced for the
  free tier (Pacer). Each cue goes with its number and comes back with it (JSON keyed by the
  cue's index); its timing is the original's, exactly, and its line breaks are kept (fit_lines).
- What is translated is written as an SRT (Translation.srt) that Kodi loads as an external
  subtitle, named so the panel knows it (KODI_NAME). Kodi reads such a file when it opens its track,
  and giving it the path of the track it shows opens nothing (checked on Kodi 22): each load goes to
  the other of two paths with the same name (SLOTS), so Kodi switches tracks and reads the new file.
  The service does it in a quiet moment, no cue on screen (reload), so nothing flickers.
- If Gemini is slow, busy or out of quota, the subtitles stop where the translation reached and the
  panel says why (Pacer.paused); playback never waits.
- What is done is kept per item, track and file length (Store): the second time it loads at once.

What is sent to Google: the cues' text and the title's name and year, nothing else (no ids, no
server address); the log names counts, tokens and times.

Pure: no Kodi imports.
"""

import json
import os
import re
import shutil
import time
from collections import namedtuple

from . import ai, subtitletext, tracks

LANGUAGE = "spanish"  # what the household reads (the service passes Kodi's own language)
# The file Kodi loads: Kodi names a subtitle file by its words after the video's name, so this track
# is "kodyfin IA" with the language of the code before the extension (Spanish). Two folders hold it by
# turns: a new path makes Kodi open (and read) that track, the path it shows does nothing
KODI_NAME = "Kodyfin IA"
FILE_NAME = KODI_NAME + ".spa.srt"
SLOTS = ("a", "b")
FOLDER = "aisubs"  # in service.kodyfin's profile: a record and a folder with the SRT per track
VERSION = 1
KEEP = 40  # translations kept, the newest
LENGTH_SLACK = 3.0  # seconds a file's length may differ from the one a translation was made for

# Runs
FIRST = 30  # cues in a run playback is about to reach: a quick answer (about two minutes of film)
CHUNK = 250  # cues in the others: about 18 minutes of a film, 6,000 tokens out
URGENT = 90.0  # seconds: a run that starts sooner is a small one
LEAD = 30 * 60.0  # seconds of film translated ahead of playback at most: what a stop leaves unused
BACK = 2.0  # a cue that began this long before the position is still worth translating
CONTEXT = 3  # cues before a run go with it, with their translation, to keep the thread
TRIES = 2  # a cue left out of this many answers keeps its original text
MAX_OUTPUT = 32768  # tokens an answer may take at most (Flash-Lite allows 65,536)
TOKENS_PER_CUE = 64  # an answer's room per cue (a cue's JSON is about 25)

# Pacing for the free tier (its limits are per project and only shown in AI Studio)
GAP = 5.0  # seconds between two requests: twelve a minute at most, and one at a time
BUSY_WAITS = (20.0, 60.0, 120.0, 300.0)  # after Gemini failed even after its own tries (ai.Client)
QUOTA_WAIT = 60.0  # a per-minute 429 without Google's wait
DAY_WAIT = 3600.0  # the day's quota: look again in an hour (it resets at midnight Pacific)
TIMEOUT = 45  # seconds a request may take
BUDGET = 90.0  # seconds for a request and its tries again (ai.Client.generate)

# Loading the file into Kodi again, with what was translated since
RELOAD_AHEAD = 120.0  # seconds: new cues go to Kodi once playback is this near the first of them
QUIET_BEFORE = 0.5  # a reload needs no cue starting within this long...
QUIET_AFTER = 0.15  # ...nor one on screen or ended less than this before
FORCE = 3.0  # with no quiet moment, a cue needed this soon goes to Kodi anyway

# What the panel's line says (the service's strings), and why it paused
PREPARING, TRANSLATING, DONE, ORIGINAL, PAUSED = "preparing", "translating", "done", "original", "paused"
DAILY, SOURCE, NO_KEY = "daily", "source", "nokey"  # with ai's kinds: quota, busy, key, region...

Run = namedtuple("Run", "first count")


# ----- whether to offer it --------------------------------------------------------------

def is_ours(stream):
    """The track Kodi lists for the file this writes (its name starts with KODI_NAME)."""
    return KODI_NAME.lower() in ((stream or {}).get("name") or "").lower()


# A track's title that says it is the full one ("Castellano Completos", "Full")
_FULL_TITLE = re.compile(r"\bcomplet|\bfull\b", re.I)


def has_language(kodi_subtitles, server_tracks, language=LANGUAGE, fullness=None):
    """Whether full subtitles in `language` are there already: True, False, or None while it rests on
    a track not read yet (to_check). A track of only the signs on screen, not flagged forced, does not
    count (kodyfin.subtitletext.full; fullness: {server track index: whether it is full} of those read).

    - The server's tracks in `language`, forced left out: an image one counts (it cannot be read);
      so does one read full, one whose title says it is full, and any when there are two or more
      (a file with two holds its full one, Smile's copy its signs and its dialogue); a lone one not
      read yet leaves the answer open, and one read as signs does not count.
    - Kodi's tracks mirror the server's for its file, so they count only when the server has none in
      `language`: a download, a file of the device's (ours left out)."""
    fullness = fullness or {}
    mine = [track for track in server_tracks or [] if track.language == language and not track.forced]
    if mine:
        if len(mine) >= 2 or any(not track.text or fullness.get(track.index) or _FULL_TITLE.search(track.title or "")
                                 for track in mine):
            return True
        return False if all(track.index in fullness for track in mine) else None
    return any(not is_ours(stream) and tracks.language_of(stream) == language and not tracks.is_forced(stream)
               for stream in kodi_subtitles or [])


def to_check(server_tracks, language=LANGUAGE, fullness=None):
    """The server's text tracks in `language` has_language() waits for: read them to know."""
    fullness = fullness or {}
    return [track for track in server_tracks or [] if track.language == language and not track.forced and track.text
            and track.index not in fullness]


def source_order(server_tracks, audio_language=None, language=LANGUAGE):
    """The languages to translate from, best first: English (Gemini translates it best, and it is the
    most common), then the audio's, then the others in the server's order, then a track whose
    language is unknown (None: its text tells, kodyfin.subtitletext.detect_language)."""
    order = ["english"]
    if audio_language and audio_language not in order + [language]:
        order.append(audio_language)
    for track in server_tracks or []:
        if track.text and not track.forced and track.language and track.language not in order + [language]:
            order.append(track.language)
    return order + [None]


def candidate(server_tracks, audio_language=None, language=LANGUAGE):
    """The first text track to translate, unread (the service reads them in source_order and takes
    the first full one, kodyfin.subtitletext.first_full), or None."""
    others = [track for track in server_tracks or [] if track.language != language]
    return subtitletext.pick(others, source_order(server_tracks, audio_language, language))


def source_track(kodi_subtitles, server_tracks, audio_language=None, language=LANGUAGE, fullness=None):
    """The server's text track to offer to translate, or None: none while full subtitles in
    `language` are there or may be (has_language), or no text track in another language is."""
    if has_language(kodi_subtitles, server_tracks, language, fullness) is not False:
        return None
    return candidate(server_tracks, audio_language, language)


def title_of(item, series=None):
    """How the title is named to Gemini, so names, the setting and who speaks come out right (Spanish
    needs a speaker's gender): '«Agnes», película de 1994' or '«Orilla Norte», serie: episodio 2x6,
    «La niebla»'. Nothing else of the item goes."""
    item, series = item or {}, series or {}
    if item.get("Type") == "Episode":
        show = item.get("SeriesName") or series.get("Name") or ""
        if not show:
            return ""
        season, number = item.get("ParentIndexNumber"), item.get("IndexNumber")
        text = "«{}», serie".format(show)
        if season is not None and number is not None:
            text += ": episodio {}x{}".format(season, number)
        if item.get("Name"):
            text += ", «{}»".format(item["Name"])
        return text
    if not item.get("Name"):
        return ""
    year = item.get("ProductionYear")
    return "«{}», película".format(item["Name"]) + (" de {}".format(year) if year else "")


def starts_by_itself(audio_language, language=LANGUAGE):
    """With the auto_subtitles rule, the translation starts as the file does when the audio is known
    to be in another language (an unknown one is left to the panel, as the rule leaves it to Kodi)."""
    return bool(audio_language) and audio_language != language


# ----- the translation ---------------------------------------------------------------------

SYSTEM = """Traduces subtítulos al español de España para una pareja que ve películas y series en casa.
Reglas:
1. Traduce cada subtítulo que te damos con su mismo número «i». Devuelve todos y solo esos números, uno por subtítulo: no juntes, partas, añadas ni quites ninguno, aunque sea muy corto, se repita o no se entienda solo.
2. Español de España, natural y hablado, como el buen doblaje y los subtítulos de aquí: «vosotros» para el plural (nunca «ustedes» en su lugar), «tú» o «usted» según el trato de los personajes, y palabras de España (coche, ordenador, móvil, vale, tío).
3. Mantén el tono y el registro de cada frase. Las palabrotas, los insultos y los tacos se traducen por los de aquí con la misma fuerza: no suavices ni censures nada.
4. Los nombres de personas, lugares, marcas y apodos se quedan como están. En el anime, conserva los honoríficos japoneses (-san, -kun, -chan, -sama, senpai, sensei).
5. Respeta los saltos de línea («\\n»): si un subtítulo tiene dos líneas, su traducción también, repartida igual. Si cada línea empieza con un guion porque hablan dos personas, mantén el guion de cada una.
6. Los sonidos entre corchetes o paréntesis se traducen igual, entre corchetes o paréntesis. Las canciones se traducen. Los números y las horas se quedan igual.
7. Sé breve, como un subtítulo: sin explicaciones, notas ni comillas que no estén en el original.
8. Si un subtítulo ya está en español, déjalo como está."""

TITLE_LINE = "Es de: {title}"
CONTEXT_HEADING = "Lo anterior, ya traducido, solo para que sigas el hilo (no lo devuelvas):"
TASK_HEADING = "Traduce estos {count} subtítulos, del {first} al {last}:"


def answer_schema(first, last):
    """[{"i": first..last, "t": text}]: the cues' numbers as sent (from 1), each with its text. No
    minItems or maxItems: Google compiles them into the answer's grammar, and large ones are refused;
    what is missing is asked again."""
    return {"type": "object", "properties": {
        "subtitulos": {"type": "array", "items": {
            "type": "object",
            "properties": {"i": {"type": "integer", "minimum": first, "maximum": last}, "t": {"type": "string"}},
            "required": ["i", "t"]}}},
        "required": ["subtitulos"]}


def stamp(seconds):
    """SRT's time: '01:02:03,456'."""
    total = int(round(max(0.0, seconds) * 1000))
    hours, rest = divmod(total, 3600000)
    minutes, rest = divmod(rest, 60000)
    secs, millis = divmod(rest, 1000)
    return "{:02d}:{:02d}:{:02d},{:03d}".format(hours, minutes, secs, millis)


_DASHES = ("-", "–", "—")
_QUOTES = ("\"", "«", "“", "'")


def _split_even(text, widths):
    """text in len(widths) lines at spaces, each about as long, in share, as the original's."""
    words = text.split(" ")
    if len(widths) <= 1 or len(words) < len(widths):
        return [text]
    total = float(sum(widths)) or 1.0
    lines, start = [], 0
    for place in range(len(widths) - 1):
        target = len(text) * sum(widths[:place + 1]) / total
        best, best_distance, length = None, None, 0
        for index in range(start, len(words) - (len(widths) - 1 - place)):
            length = len(" ".join(words[:index + 1]))
            distance = abs(length - target)
            if best_distance is None or distance < best_distance:
                best, best_distance = index, distance
        lines.append(" ".join(words[start:best + 1]))
        start = best + 1
    lines.append(" ".join(words[start:]))
    return [line for line in lines if line]


def fit_lines(lines, original):
    """A translation's lines as many as the original's (its line breaks are for reading): the
    model's own when they match; else, for a dialogue (each original line after a dash), one speaker
    a line; else the text cut at the spaces nearest the original's proportions."""
    wanted = [line for line in original if line.strip()]
    if len(lines) == len(wanted) or not wanted:
        return lines
    joined = " ".join(lines)
    if len(wanted) == 1:
        return [joined]
    if all(line.lstrip().startswith(_DASHES) for line in wanted):
        parts = [part.strip() for part in re.split(r"\s+(?=[-–—]\s?\S)", joined) if part.strip()]
        if len(parts) == len(wanted):
            return parts
    return _split_even(joined, [len(line) for line in wanted])


def tidy(text, original):
    """A cue's translation as it goes on screen: spaces evened, quotes the model put around a line
    that had none dropped, as many lines as the original."""
    text = (text or "").replace("\r", "").replace("\\n", "\n").strip()
    if (len(text) >= 2 and text.startswith(_QUOTES) and text[-1] in "\"»”'"
            and not original.strip().startswith(_QUOTES)):
        text = text[1:-1].strip()
    lines = [" ".join(line.split()) for line in text.split("\n") if line.strip()]
    if not lines:
        return ""
    return "\n".join(fit_lines(lines, original.split("\n")))


def fingerprint(cues):
    """What a translation was made from: the cues' count and timing (a track changed on the server
    starts over)."""
    import hashlib
    digest = hashlib.sha1()
    for cue in cues:
        digest.update("{:.3f}-{:.3f};".format(cue.start, cue.end).encode("ascii"))
    return "{}:{}".format(len(cues), digest.hexdigest()[:16])


class Translation(object):
    """One track's translation: the source cues and what is translated of them (done: cue index ->
    text). Not for several threads at once: the service copies what it reads under its lock."""

    def __init__(self, cues, length=0.0, language=None, done=None, tries=None):
        self.cues = list(cues)
        self.length = float(length or 0.0)
        self.language = language  # the source's, when known
        self.done = dict(done or {})
        self.tries = dict(tries or {})
        self.limit = CHUNK  # the longest run the next request may be: halved after a broken answer

    def complete(self):
        return len(self.done) >= len(self.cues)

    def _run_from(self, first, size):
        count = 0
        while first + count < len(self.cues) and count < size and first + count not in self.done:
            count += 1
        return Run(first, count)

    def run(self, position, lead=LEAD):
        """The next cues to ask for, playback at position (seconds), or None while what is ahead is
        done to `lead`: the first untranslated cue from the one on screen on, in a small run when
        playback is about to reach it; once all to the end is done, what came before the start."""
        if self.complete():
            return None
        start = subtitletext.index_at(self.cues, position - BACK)
        ahead = next((index for index in range(start, len(self.cues)) if index not in self.done), None)
        if ahead is not None:
            coming = self.cues[ahead].start - position
            if coming > lead:
                return None
            return self._run_from(ahead, min(FIRST if coming < URGENT else CHUNK, self.limit))
        behind = next((index for index in range(start) if index not in self.done), None)
        if behind is None:
            return None
        return self._run_from(behind, min(CHUNK, self.limit))

    def prompt(self, run, title=""):
        """(system, prompt, schema) of one run: the cues as JSON lines numbered from 1 across the
        track, after the few before it with their translation."""
        lines = [TITLE_LINE.format(title=title)] if title else []
        before = range(max(0, run.first - CONTEXT), run.first)
        if before:
            lines.append(CONTEXT_HEADING)
            for index in before:
                entry = {"i": index + 1, "t": self.cues[index].text}
                if index in self.done:
                    entry["es"] = self.done[index]
                lines.append(json.dumps(entry, ensure_ascii=False))
        first, last = run.first + 1, run.first + run.count
        lines.append(TASK_HEADING.format(count=run.count, first=first, last=last))
        for index in range(run.first, run.first + run.count):
            lines.append(json.dumps({"i": index + 1, "t": self.cues[index].text}, ensure_ascii=False))
        return SYSTEM, "\n".join(lines), answer_schema(first, last)

    def max_output(self, run):
        return min(MAX_OUTPUT, max(1024, run.count * TOKENS_PER_CUE))

    def take(self, data, run):
        """What an answer translated of the run (data: {"subtitulos": [{"i", "t"}]}); the cues it left
        out are asked again, and keep their original after TRIES answers without them. Returns the
        indexes left out."""
        wanted = range(run.first, run.first + run.count)
        got = {}
        for entry in (data or {}).get("subtitulos") or []:
            if not isinstance(entry, dict):
                continue
            try:
                index = int(entry.get("i")) - 1
            except (TypeError, ValueError):
                continue
            if index in wanted and index not in got and isinstance(entry.get("t"), str):
                text = tidy(entry["t"], self.cues[index].text)
                if text:
                    got[index] = text
        self.done.update(got)
        missing = [index for index in wanted if index not in got]
        for index in missing:
            self.tries[index] = self.tries.get(index, 0) + 1
            if self.tries[index] >= TRIES:
                self.done[index] = self.cues[index].text
        if got:
            self.limit = min(CHUNK, self.limit * 2)
        return missing

    def broke(self, run):
        """An answer that was not the JSON asked for (cut short, blocked): the next runs are half as
        long; a cue alone that breaks TRIES times keeps its original."""
        if run.count <= 1:
            index = run.first
            self.tries[index] = self.tries.get(index, 0) + 1
            if self.tries[index] >= TRIES:
                self.done[index] = self.cues[index].text
        self.limit = max(1, run.count // 2)

    def srt(self, indexes=None):
        """The SRT of what is translated (or of these cue indexes), in order, numbered from 1."""
        chosen = sorted(self.done if indexes is None else indexes)
        blocks = ["{}\n{} --> {}\n{}\n".format(number, stamp(self.cues[index].start), stamp(self.cues[index].end),
                                                self.done[index])
                  for number, index in enumerate(chosen, 1)]
        return "\n".join(blocks)

    def reach(self, position):
        """Seconds of film translated without a gap from position on (to the end: the rest's length)."""
        index = subtitletext.index_at(self.cues, position)
        while index < len(self.cues) and index in self.done:
            index += 1
        if index >= len(self.cues):
            return max(0.0, (self.length or (self.cues[-1].end if self.cues else 0.0)) - position)
        return max(0.0, self.cues[index].start - position)


def original(cues, length=0.0, language=None):
    """A Translation that needs none: the source is in Spanish already (an untagged track's text
    read so), shown as it is."""
    return Translation(cues, length, language, done={index: cue.text for index, cue in enumerate(cues)})


# ----- pacing ------------------------------------------------------------------------------------

class Pacer(object):
    """When the next request may go, and why it waits: one at a time, GAP apart, longer after Gemini
    failed. clock: for tests."""

    def __init__(self, clock=None):
        self.clock = clock or time.monotonic
        self.next_at = 0.0
        self.busy = 0
        self.paused = None  # why it waits (ai's kinds, DAILY), None while it goes on
        self.stopped = None  # why it stops for this playback: a refused key, another region...

    def wait(self):
        """Seconds until the next request may go; None once stopped."""
        if self.stopped:
            return None
        return max(0.0, self.next_at - self.clock())

    def went(self):
        self.busy = 0
        self.paused = None
        self.next_at = self.clock() + GAP

    def failed(self, error):
        """After Gemini gave no answer (ai.AiError): wait, or stop."""
        kind = error.kind
        if kind in (ai.BUSY, ai.NETWORK):
            wait = BUSY_WAITS[min(self.busy, len(BUSY_WAITS) - 1)]
            self.busy += 1
            self.paused = kind
        elif kind == ai.QUOTA and error.daily:
            wait, self.paused = DAY_WAIT, DAILY
        elif kind == ai.QUOTA:
            wait, self.paused = (error.retry_after or QUOTA_WAIT) + 1.0, ai.QUOTA
        elif kind in (ai.ANSWER, ai.BLOCKED):
            wait = GAP  # the run is halved (Translation.broke) and asked again
        else:  # KEY, REGION, MODEL, REQUEST: nothing changes within this playback
            self.stopped = self.paused = kind
            return
        self.next_at = self.clock() + wait


# ----- giving Kodi what is new ----------------------------------------------------------------

def reload(cues, loaded, pending, position):
    """Whether to give Kodi the file again now, with the pending cues (indexes translated since it
    was loaded), playback at position (seconds, the subtitle delay taken off). Returns (now, wait),
    wait the seconds until the next look is worth it, or None.

    - The first load goes at once: nothing of this file is on screen to flicker.
    - Later ones once the first pending cue ahead is within RELOAD_AHEAD, in a quiet moment: none
      of the cues Kodi has on screen or about to start (a reload closes the track and opens it
      again). With no quiet moment left, a cue needed within FORCE goes anyway.
    - Cues only behind playback (what came before the start) wait for the next reload."""
    if not pending:
        return False, None
    if not loaded:
        return True, None
    ahead = [cues[index] for index in pending if cues[index].end > position]
    if not ahead:
        return False, None
    coming = min(cue.start for cue in ahead) - position
    if coming > RELOAD_AHEAD:
        return False, coming - RELOAD_AHEAD
    if coming <= FORCE:
        return True, None
    near = sorted((cues[index] for index in loaded if cues[index].end + QUIET_AFTER >= position
                   and cues[index].start - QUIET_BEFORE <= position + 30), key=lambda cue: cue.start)
    busy = [cue for cue in near if cue.start - QUIET_BEFORE <= position <= cue.end + QUIET_AFTER]
    if not busy:
        return True, None
    # The next quiet moment: once the cue on screen ends, unless another follows at once
    moment = max(cue.end for cue in busy) + QUIET_AFTER
    for cue in near:
        if cue.start - QUIET_BEFORE <= moment <= cue.end + QUIET_AFTER:
            moment = max(moment, cue.end + QUIET_AFTER)
    return False, max(0.05, moment - position)


# ----- kept on the device -----------------------------------------------------------------------

class Store(object):
    """Translations kept on the device (service.kodyfin's profile, FOLDER): a record a track
    (<item>_<source>_<index>.json) with the file's length and what is done, and a folder with the
    SRTs Kodi loads (one in each of SLOTS), the newest KEEP kept. clock: for tests."""

    def __init__(self, folder, keep=KEEP, clock=None):
        self.folder = folder
        self.keep = keep
        self.clock = clock or time.time

    @staticmethod
    def key(item_id, source_id, index):
        return "{}_{}_{}".format(item_id, source_id, index)

    def record_path(self, key):
        return os.path.join(self.folder, key + ".json")

    def srt_path(self, key, slot=SLOTS[0]):
        return os.path.join(self.folder, key, slot, FILE_NAME)

    def load(self, key, cues, length, language=None):
        """The kept translation of a track for a file this long (within LENGTH_SLACK), made from
        these cues; else a new one."""
        try:
            with open(self.record_path(key), encoding="utf-8") as stored:
                record = json.load(stored)
        except (OSError, ValueError):
            record = None
        fresh = Translation(cues, length, language)
        if not isinstance(record, dict) or record.get("version") != VERSION:
            return fresh
        if record.get("source") != fingerprint(cues):
            return fresh
        if length and record.get("length") and abs(float(record["length"]) - float(length)) > LENGTH_SLACK:
            return fresh
        try:
            done = {int(index): text for index, text in (record.get("done") or {}).items()
                    if 0 <= int(index) < len(cues) and isinstance(text, str)}
        except (TypeError, ValueError):
            return fresh
        return Translation(cues, length, record.get("language") or language, done)

    def save(self, key, translation, model=""):
        record = {"version": VERSION, "saved": int(self.clock()), "length": round(translation.length, 3),
                  "language": translation.language, "model": model, "source": fingerprint(translation.cues),
                  "complete": translation.complete(),
                  "done": {str(index): text for index, text in sorted(translation.done.items())}}
        self._write(self.record_path(key), json.dumps(record, ensure_ascii=False, separators=(",", ":")))
        self.prune()

    def write_srt(self, key, text, slot=SLOTS[0]):
        """The SRT Kodi loads, in one of SLOTS, written whole before it replaces the last one; its
        path."""
        path = self.srt_path(key, slot)
        self._write(path, text)
        return path

    def _write(self, path, text):
        try:
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path + ".tmp", "w", encoding="utf-8", newline="\n") as stored:
                stored.write(text)
            os.replace(path + ".tmp", path)
        except OSError:
            pass

    def prune(self):
        try:
            names = [name for name in os.listdir(self.folder) if name.endswith(".json")]
        except OSError:
            return
        if len(names) <= self.keep:
            return
        dated = []
        for name in names:
            try:
                dated.append((os.path.getmtime(os.path.join(self.folder, name)), name))
            except OSError:
                pass
        for _, name in sorted(dated)[:len(dated) - self.keep]:
            key = name[:-len(".json")]
            try:
                os.remove(os.path.join(self.folder, name))
            except OSError:
                pass
            shutil.rmtree(os.path.join(self.folder, key), ignore_errors=True)
