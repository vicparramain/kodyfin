"""Ponme al día and ¿Qué me he perdido?, written by Gemini (spec: AI picks with Gemini, Recaps).

Ponme al día (mockups 115 to 117): what the household saw of a title up to where they left it, for
coming back to it after days or weeks. A series: the summaries of its episodes before the one they
reached (the server's overviews, which cost no extraction), then that episode's subtitles, whole
when they finished it, else up to where they left it. A film in progress: its subtitles up to there.

¿Qué me he perdido? (mockup 118): the last minutes of what plays, up to the moment playing, from
its subtitles, which the service fetched while it played.

Never anything after the point. The prompt only ever holds text from before it: an overview tells
more than the start of what it sums up, so the overview of a film or an episode not finished never
goes, and subtitles stop at the point. The model is told to add nothing (no names, facts, or what
it knows of the title elsewhere, which is why the title's name is not given it, though a summary
may hold it) and to end where the text ends; and a sentence naming someone the text never names
is dropped here (invented, or known from elsewhere), as is one that talks about the subtitles or
the server.

What is sent: subtitle text, the summaries, the episodes' numbers and names. Never the server, the
user or an id. Logs name counts, tokens and times only.

Pure: no Kodi imports. The service prepares Ponme al día ahead for Seguir viendo while Kodi is idle,
makes it when it is asked for and was not ready, and asks for ¿Qué me he perdido?.

    point = series_point(episodes)                     # where they left it
    data = recap_input(point, episodes, cues)          # cues: of point.item, or None
    paragraphs, answer = recap(ai.Client(key), data)
    found = Recaps(folder); found.put(record(point, data, paragraphs, answer, now))
"""

import datetime
import json
import os
import re
import time
import unicodedata
from collections import namedtuple

from . import ai, fit, subtitletext

FOLDER = "recaps"  # in the plugin's profile, one file a title
VERSION = 1
KEEP = 60  # titles kept, the newest

# ----- where they left it -----------------------------------------------------------------

# An episode begun counts once this much of it was seen; less, and the one before is the point
MIN_PART = 120
# A film counts as in progress from this far in (Seguir viendo's, roughly), and not past its end
MOVIE_MIN = 120

# kind: "movie" or "series"; title: the film's or the series' id; item: the film, or the episode
# whose text closes the recap; position: seconds into it where they left it (0 when finished:
# whole); finished: the episode was seen whole; season, episode: its numbers; name: its title;
# runtime: seconds; last_played: when the title was last played (ISO, the server's); next: the
# episode after a finished one (its id), which the offer at playback recognises
Point = namedtuple("Point", "kind title item position finished season episode name runtime last_played next")


def _seconds(ticks):
    return (ticks or 0) / 10000000.0


def _user(item):
    return (item or {}).get("UserData") or {}


def last_played(items):
    """The latest LastPlayedDate of items (ISO, as the server writes it), or ""."""
    return max((_user(item).get("LastPlayedDate") or "" for item in items or ()), default="")


def movie_point(item):
    """Where a film was left: in progress (begun MOVIE_MIN in, not finished), or None."""
    user = _user(item)
    position = _seconds(user.get("PlaybackPositionTicks"))
    runtime = _seconds((item or {}).get("RunTimeTicks"))
    if not item or position < MOVIE_MIN or (runtime and position >= runtime) or user.get("Played"):
        return None
    return Point("movie", item.get("Id"), item.get("Id"), position, False, None, None, "", runtime,
                 user.get("LastPlayedDate") or "", None)


def regular(episodes):
    """A series' episodes in its order, the specials (season 0) and the unnumbered left out."""
    found = [episode for episode in episodes or ()
             if (episode.get("ParentIndexNumber") or 0) > 0 and episode.get("IndexNumber") is not None]
    return sorted(found, key=lambda episode: (episode["ParentIndexNumber"], episode["IndexNumber"]))


def series_point(episodes, series_id=None):
    """Where a series was left: the furthest point reached in its order, an episode seen whole
    (Played, rewatched or not) or one left part way (MIN_PART in at least). None when nothing was
    seen. episodes: the series' episodes with their user data (/Shows/{id}/Episodes)."""
    ordered = regular(episodes)
    reached = None
    for place, episode in enumerate(ordered):
        user = _user(episode)
        position = _seconds(user.get("PlaybackPositionTicks"))
        if user.get("Played"):
            reached = (place, 0.0)
        elif position >= MIN_PART:
            reached = (place, position)
    if reached is None:
        return None
    place, position = reached
    episode = ordered[place]
    finished = position == 0.0
    following = ordered[place + 1]["Id"] if finished and place + 1 < len(ordered) else None
    return Point("series", series_id or episode.get("SeriesId"), episode.get("Id"), position, finished,
                 episode.get("ParentIndexNumber"), episode.get("IndexNumber"), episode.get("Name") or "",
                 _seconds(episode.get("RunTimeTicks")), last_played(episodes), following)


def point_key(point):
    """What a recap is made for: the item and where in it ("end" when seen whole). A new point (they
    watched more, or less: a rewatch, a mark taken back) makes it again."""
    return "{}@{}".format(point.item, "end" if point.finished else int(point.position))


def earlier(point, episodes):
    """The point that closes before the point's own episode: the episode before it, seen whole for
    this purpose (its overview may go, as it comes before the point). None for a series' first."""
    ordered = regular(episodes)
    ids = [episode["Id"] for episode in ordered]
    if point.item not in ids or ids.index(point.item) == 0:
        return None
    before = ordered[ids.index(point.item) - 1]
    return point._replace(item=before["Id"], position=0.0, finished=True, season=before.get("ParentIndexNumber"),
                          episode=before.get("IndexNumber"), name=before.get("Name") or "",
                          runtime=_seconds(before.get("RunTimeTicks")), next=point.item)


# ----- the text sent -----------------------------------------------------------------------

MARK_EVERY = 300  # a time mark in the dialogue every five minutes
MAX_DIALOGUE = 100000  # characters of dialogue at most (a film of three hours has about 70,000)
OVERVIEWS = 12000  # characters of the older episodes' summaries at most, the most recent kept
LANGUAGES_AFTER = ("english",)  # after Kodi's own language, before any other: what to read


def reading_order(own="spanish"):
    """The order in which a title's text tracks are read (subtitletext.pick): Kodi's language, then
    English, then any other known language, then one whose language is unknown. Gemini reads any."""
    from . import tracks
    order = [own] if own else []
    order += [language for language in LANGUAGES_AFTER if language not in order]
    order += [language for language in tracks.LANGUAGES if language not in order]
    return order + [None]


def _clock(seconds):
    seconds = int(seconds)
    return "{}:{:02d}".format(seconds // 60, seconds % 60)


_SOUND_PARTS = re.compile(r"\[[^\]]*\]|♪[^♪]*♪?|#[^#]*#")


def dialogue(cues, start=0.0, end=None, marks=MARK_EVERY):
    """The cues on screen from start to end (seconds; end None: to the last) as plain lines: one a
    cue, its lines joined, sounds and songs out ("[Gaviotas]", "♪ ... ♪"), a cue said again at once
    said once, and a time mark ("[35:00]") before the first cue of each `marks` seconds. A cue still
    on screen at end counts (it was read), one starting at end does not."""
    lines, last, mark = [], None, None
    for cue in cues or ():
        if cue.end <= start or (end is not None and cue.start >= end):
            continue
        text = " ".join(_SOUND_PARTS.sub(" ", " ".join(cue.text.split("\n"))).split()).strip(" -")
        if not text or text == last:
            continue
        step = int(max(cue.start, start) // marks) * marks
        if step != mark:
            lines.append("[{}]".format(_clock(step)))
            mark = step
        lines.append(text)
        last = text
    return "\n".join(lines)


def spoken(text):
    """Characters of dialogue in dialogue()'s text, its time marks left out."""
    return sum(len(line) for line in (text or "").split("\n") if not (line.startswith("[") and line.endswith("]")))


def _cut_start(text, limit):
    """The last `limit` characters of text from a line's start, marked as cut."""
    if len(text) <= limit:
        return text
    cut = text[-limit:]
    return "[…]\n" + cut[cut.find("\n") + 1:] if "\n" in cut else cut


def _ref(episode):
    return "T{} · E{}".format(episode.get("ParentIndexNumber"), episode.get("IndexNumber"))


def recap_input(point, episodes=(), cues=None):
    """What Ponme al día sends for a point: {"kind", "older": [(ref, name, overview)], "last": {"ref",
    "name", "season", "episode", "until": the minute it stops at, or None when seen whole}, "text":
    its subtitles up to the point, or "", "summary": its overview when it was seen whole and has no
    subtitles}. cues: the point's item's (subtitletext.Cue), or None without subtitles. An episode
    left part way without subtitles closes at the end of the one before it ("last" names that one).
    None when nothing can be told: a film without subtitles, or nothing seen before."""
    text = dialogue(cues, 0.0, None if point.finished else point.position) if cues else ""
    if point.kind == "movie":
        if not text:
            return None
        return {"kind": "movie", "older": [], "text": _cut_start(text, MAX_DIALOGUE), "summary": "",
                "last": {"ref": "", "name": "", "season": None, "episode": None, "until": int(point.position // 60)}}
    ordered = regular(episodes)
    ids = [episode["Id"] for episode in ordered]
    if point.item not in ids:
        return None
    place = ids.index(point.item)
    episode = ordered[place]
    summary = ""
    if not text:
        if not point.finished:  # its overview tells what comes after the point
            closer = earlier(point, episodes)
            return recap_input(closer, episodes, None) if closer else None
        summary = (episode.get("Overview") or "").strip()
    older, used = [], 0
    for before in reversed(ordered[:place]):
        overview = " ".join((before.get("Overview") or "").split())
        if not overview:
            continue
        if used + len(overview) > OVERVIEWS:
            break
        older.append((_ref(before), before.get("Name") or "", overview))
        used += len(overview)
    older.reverse()
    if not text and not summary and not older:
        return None
    return {"kind": "series", "older": older,
            "last": {"ref": _ref(episode), "name": episode.get("Name") or "", "season": episode.get("ParentIndexNumber"),
                     "episode": episode.get("IndexNumber"), "until": None if point.finished else int(point.position // 60)},
            "text": _cut_start(text, MAX_DIALOGUE), "summary": summary}


WINDOW = 600  # ¿Qué me he perdido?: the last ten minutes...
CONTEXT = 600  # ...and the ten before them, only to know who is who
QUIET = 80  # characters of dialogue below which the minutes are told as quiet, with no request


def missed_input(cues, position, window=WINDOW, context=CONTEXT):
    """What ¿Qué me he perdido? sends: {"from", "to" (seconds), "context", "text"}, the minutes from
    position - window to position and those before them; None without cues. "text" is "" when the
    minutes hold almost no dialogue (QUIET), which is said without asking."""
    if not cues:
        return None
    start = max(0.0, position - window)
    text = dialogue(cues, start, position)
    if spoken(text) < QUIET:
        text = ""
    return {"from": int(start), "to": int(position), "context": dialogue(cues, max(0.0, start - context), start),
            "text": text}


# ----- the prompts ------------------------------------------------------------------------

RECAP_SYSTEM = """Eres «Ponme al día», de kodyfin, la app con la que una pareja de España ve series y películas. Cuando vuelven a una serie o a una película tras días o semanas, les recuerdas lo que ya vieron, para que la retomen sin perderse.
Reglas:
1. Cuenta solo lo que dice el texto que te damos: los resúmenes de los capítulos y los subtítulos de lo que vieron. No añadas nada: ni nombres, ni hechos, ni motivos, ni lo que sepas de la serie o la película por otras fuentes, aunque la reconozcas. Si algo no queda claro en el texto, no lo cuentes.
2. No deduzcas: ni causas, ni culpables, ni qué tiene que ver una cosa con otra, ni quién dice algo si el texto no lo deja claro.
3. Nada de lo que viene después: ni lo que pasará, ni pistas, ni suposiciones, ni preguntas sobre lo que vendrá. Termina justo donde termina el texto.
4. Escribe en español de España, en pasado, con frases claras y bien escritas. La última frase dice dónde lo dejaron, hablando a la pareja en plural («Lo dejasteis cuando…»), y no repite lo ya dicho.
5. Como mucho tres párrafos cortos, de 60 palabras como máximo cada uno: lo de antes, en pocas pinceladas; lo último que vieron, con más detalle.
6. Los subtítulos pueden estar en otro idioma, cortados o con errores: cuéntalo en español y con tus palabras, sin citas largas. Ignora las canciones, los carteles y los ruidos.
7. Llama a los personajes como los llama el texto. No hables del título, de los actores, de los subtítulos, de los resúmenes ni de ti."""

MISSED_SYSTEM = """Eres «¿Qué me he perdido?», de kodyfin, la app con la que una pareja de España ve series y películas. Alguien se ha perdido los últimos minutos de lo que están viendo (ha ido a la cocina o se ha quedado dormido) y te pide que se los cuentes.
Reglas:
1. Cuenta solo lo que dicen los subtítulos de esos minutos. No añadas nada: ni nombres, ni hechos, ni motivos, ni lo que sepas de la serie o la película por otras fuentes, aunque la reconozcas.
2. No deduzcas lo que los subtítulos no dicen: ni causas, ni qué tiene que ver una cosa con otra, ni quién habla si no está claro (cuenta lo que se dice, sin atribuirlo).
3. El vídeo está parado justo después del último subtítulo: no cuentes ni insinúes nada posterior.
4. Cuéntalo como un narrador, en tercera persona y con tus palabras: quién está, qué dicen y qué hacen. No copies las frases de los subtítulos.
5. Escribe en español de España, en presente, con frases cortas, claras y bien escritas.
6. Dos o tres párrafos cortos, de 40 palabras como máximo cada uno, en orden. El último cuenta lo que está pasando justo ahora.
7. Lo de «Antes» solo sirve para saber quién es quién: no lo cuentes.
8. Los subtítulos pueden estar en otro idioma, cortados o con errores: cuéntalo en español. Ignora las canciones, los carteles y los ruidos.
9. Llama a los personajes como los llaman los subtítulos. No hables de los subtítulos, del título ni de ti."""

RECAP_TASK = "Tarea: ponles al día de lo que vieron hasta ese punto."
MISSED_TASK = "Tarea: cuéntale lo que se ha perdido."

PARAGRAPHS = {"type": "object",
              "properties": {"parrafos": {"type": "array", "maxItems": 3, "items": {"type": "string"}}},
              "required": ["parrafos"]}


def recap_prompt(data):
    """(system, prompt, schema) of a Ponme al día request: data is recap_input()'s."""
    last = data["last"]
    parts = []
    if data["kind"] == "movie":
        parts.append("Una película. La dejaron en el minuto {}. Sus subtítulos hasta ahí:\n{}".format(
            last["until"], data["text"]))
    else:
        if data["older"]:
            parts.append("Una serie. Los capítulos de antes, en orden:\n" + "\n".join(
                "{} «{}»: {}".format(ref, name, overview) if name else "{}: {}".format(ref, overview)
                for ref, name, overview in data["older"]))
        else:
            parts.append("Una serie.")
        title = "{} «{}»".format(last["ref"], last["name"]) if last["name"] else last["ref"]
        if data["text"] and last["until"] is not None:
            parts.append("El último capítulo que vieron: {}. Lo dejaron en el minuto {}. Sus subtítulos hasta ahí:\n{}"
                         .format(title, last["until"], data["text"]))
        elif data["text"]:
            parts.append("El último capítulo que vieron, entero: {}. Sus subtítulos:\n{}".format(title, data["text"]))
        elif data["summary"]:
            parts.append("El último capítulo que vieron, entero: {}: {}".format(title, data["summary"]))
    parts.append(RECAP_TASK)
    return RECAP_SYSTEM, "\n\n".join(parts), PARAGRAPHS


def missed_prompt(data):
    """(system, prompt, schema) of a ¿Qué me he perdido? request: data is missed_input()'s."""
    parts = []
    if data.get("context"):
        parts.append("Antes (solo para saber quién es quién):\n" + data["context"])
    parts.append("Lo que se ha perdido, del minuto {} al {}, hasta ahora:\n{}".format(
        data["from"] // 60, data["to"] // 60, data["text"]))
    parts.append(MISSED_TASK)
    return MISSED_SYSTEM, "\n\n".join(parts), PARAGRAPHS


# ----- the answer -------------------------------------------------------------------------

PARAGRAPH_LIMIT = 480  # characters a paragraph keeps at most (60 words are about 380)
# Sentences that talk about how the text was made, never shown: the UI never says "servidor"
META = re.compile(r"servidor|subt[ií]tul|transcrip|\bresúmenes\b|\bel texto\b|gemini|\bla ia\b", re.I)
_SENTENCES = re.compile(r"(?<=[.!?…])\s+(?=[«\"¿¡A-ZÁÉÍÓÚÑÜ0-9])")
_WORDS = re.compile(r"[^\W\d_]+(?:['’][^\W\d_]+)?")
# Capitalised words a sentence may hold though the text never wrote them so
COMMON_NAMES = {"dios", "navidad", "nochebuena", "nochevieja", "senor", "senora", "don", "dona", "san", "santa",
                "papa", "mama", "doctor", "doctora", "capitan", "sargento", "agente", "inspector", "inspectora",
                "detective", "profesor", "profesora", "rey", "reina", "principe", "princesa"}
# Punctuation after which a word starts a sentence of its own (a quote, a question, a clause)
_OPENERS = "«\"“‘(¿¡:—–-"


def plain(text):
    """No case or accents: 'Inés' and 'ines' read the same."""
    decomposed = unicodedata.normalize("NFKD", text or "")
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch)).casefold()


def source_words(*texts):
    """The plain words of the text sent, for unknown_names."""
    found = set()
    for text in texts:
        found.update(plain(word) for word in _WORDS.findall(text or ""))
    return found


def _distance(a, b, limit):
    """Levenshtein's distance of a and b, or limit + 1 once it is sure to be over limit."""
    previous = list(range(len(b) + 1))
    for i, char in enumerate(a, 1):
        current = [i]
        for j, other in enumerate(b, 1):
            current.append(min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + (char != other)))
        if min(current) > limit:
            return limit + 1
        previous = current
    return previous[-1]


def _near(word, known):
    """A known word one letter off (two for longer words): a name the model spelt as Spanish does
    ('Tokio' for 'Tokyo')."""
    limit = 2 if len(word) >= 8 else 1
    return any(abs(len(other) - len(word)) <= limit and other[:1] == word[:1] and _distance(word, other, limit) <= limit
               for other in known)


def unknown_names(sentence, known):
    """The capitalised words of a sentence that the text sent never holds (known: source_words):
    names the model invented, or knows from elsewhere. A word that starts the sentence, a quote or a
    clause is not counted, nor one a letter off a known word."""
    unknown = []
    for match in _WORDS.finditer(sentence):
        word = match.group(0)
        before = sentence[:match.start()].rstrip()
        if not before or before[-1] in _OPENERS or not word[:1].isupper():
            continue
        key = plain(word)
        if len(key) < 3 or key in known or key in COMMON_NAMES:
            continue
        if len(key) >= 5 and _near(key, known):
            continue
        unknown.append(word)
    return unknown


def clean(text):
    """A paragraph as it may show: one line of plain text, no markdown, no quotes around it."""
    text = re.sub(r"[*_#`]+", "", str(text or ""))
    text = re.sub(r"^\s*[-•·]\s+", "", text)
    text = " ".join(text.split()).strip(" \"'“”")
    return text


def sentences(paragraph):
    return [part for part in _SENTENCES.split(paragraph) if part.strip()]


def checked(paragraphs, known, limit=PARAGRAPH_LIMIT):
    """(paragraphs, dropped): the model's paragraphs cleaned, without the sentences that name what
    the text never names (unknown_names) or talk about how it was made (META), each cut to limit
    characters at a sentence's end; dropped counts the sentences left out."""
    kept, dropped = [], 0
    for paragraph in paragraphs or ():
        text = clean(paragraph)
        if not text:
            continue
        good = []
        for sentence in sentences(text):
            if META.search(sentence) or unknown_names(sentence, known):
                dropped += 1
                continue
            good.append(sentence)
        text = " ".join(good)
        while len(text) > limit and len(good) > 1:
            good.pop()
            text = " ".join(good)
        if len(text) > limit:
            text = text[:limit].rsplit(" ", 1)[0].rstrip(" ,;:") + "…"
        if text:
            if text[-1] not in ".!?…»\"":
                text += "."
            kept.append(text)
    return kept, dropped


# The boxes the skin shows them in: Custom_1190_Recap.xml (Inter 26, 860 px) and the OSD's panel
# (Inter 24, 544 px), lines counting one blank line between paragraphs
RECAP_BOX = ("inter-regular", 26, 860, 15)
MISSED_BOX = ("inter-regular", 24, 544, 18)


def lines_of(paragraphs, box):
    """How many lines the paragraphs take in a box, a blank one between two."""
    font, size, width, _ = box
    return sum(len(fit.wrap(paragraph, font, size, width)) for paragraph in paragraphs) + max(0, len(paragraphs) - 1)


def fitted(paragraphs, box):
    """The paragraphs cut to the box's lines, keeping how they end (where it was left, what happens
    now): the earlier paragraphs lose their last sentences first, the longest first, then whole;
    the last one then loses its first sentences, and only then is it clamped with an ellipsis."""
    paragraphs = list(paragraphs)
    font, size, width, room = box
    while lines_of(paragraphs, box) > room:
        if len(paragraphs) > 1:
            place = max(range(len(paragraphs) - 1), key=lambda index: len(paragraphs[index]))
            parts = sentences(paragraphs[place])
            if len(parts) > 1:
                paragraphs[place] = " ".join(parts[:-1])
            else:
                del paragraphs[place]
            continue
        parts = sentences(paragraphs[0])
        if len(parts) > 1:
            paragraphs[0] = " ".join(parts[1:])
            continue
        text, _ = fit.clamp(paragraphs[0], font, size, width, room)
        return [text]
    return paragraphs


def answered(answer_data, known, box):
    """(paragraphs, dropped) of a Gemini answer ({"parrafos": [...]}), checked and fitted."""
    found = answer_data.get("parrafos") if isinstance(answer_data, dict) else None
    if not isinstance(found, list):
        raise ai.AiError(ai.ANSWER, "no paragraphs")
    paragraphs, dropped = checked([text for text in found if isinstance(text, str)], known)
    if not paragraphs:
        raise ai.AiError(ai.ANSWER, "nothing left of {} paragraphs ({} sentences dropped)".format(len(found), dropped))
    return fitted(paragraphs, box), dropped


RECAP_BUDGET = 25.0  # seconds: the service's pass can wait, the button's loading shows meanwhile
MISSED_BUDGET = 12.0
RECAP_OUTPUT = 1024
MISSED_OUTPUT = 768
# Lower than Gemini 3's own 1.0: at 1.0 Flash-Lite misspelt words now and then ("encotraba") and
# guessed links the text never made, in the invented sample's tries (tools/recap_try.py invented)
TEMPERATURE = 0.4


def recap_known(data):
    """The words of what a recap sends, which a sentence's names must come from."""
    return source_words(data["text"], data["summary"], data["last"]["name"],
                        *[name + " " + overview for _, name, overview in data["older"]])


def recap(client, data, budget=RECAP_BUDGET):
    """Ponme al día: (paragraphs, dropped, Answer). AiError when Gemini gives none."""
    system, prompt, schema = recap_prompt(data)
    answer = client.generate(system, prompt, schema, max_output=RECAP_OUTPUT, budget=budget, temperature=TEMPERATURE)
    paragraphs, dropped = answered(answer.data, recap_known(data), RECAP_BOX)
    return paragraphs, dropped, answer


def missed(client, data, budget=MISSED_BUDGET):
    """¿Qué me he perdido?: (paragraphs, dropped, Answer). AiError when Gemini gives none."""
    system, prompt, schema = missed_prompt(data)
    answer = client.generate(system, prompt, schema, max_output=MISSED_OUTPUT, budget=budget, temperature=TEMPERATURE)
    paragraphs, dropped = answered(answer.data, source_words(data["text"], data["context"]), MISSED_BOX)
    return paragraphs, dropped, answer


def shown(paragraphs):
    """The paragraphs as one Kodi label: a blank line between them."""
    return "[CR][CR]".join(paragraphs)


# ----- the subtitles kept on the device ----------------------------------------------------

def kept(store, item_id, languages):
    """The Subtitles of item_id the device already keeps (subtitletext.Store, any source or track),
    the first of `languages` they read in first; None when none is kept. No request."""
    try:
        names = [name for name in os.listdir(store.folder)
                 if name.startswith("{}_".format(item_id)) and name.endswith(".json")]
    except OSError:
        return None
    found = []
    for name in names:
        parts = name[:-5].split("_")
        if len(parts) != 3:
            continue
        try:
            index = int(parts[2])
        except ValueError:
            continue
        subtitles = store.get(parts[0], parts[1], index)
        if subtitles and subtitles.cues:
            found.append(subtitles)
    if not found:
        return None
    order = list(languages)

    def rank(subtitles):  # the language first, then the fullest (a forced track holds a few lines)
        return (order.index(subtitles.language) if subtitles.language in order else len(order), -len(subtitles.cues))
    return min(found, key=rank)


def has_text(item, source_id=None):
    """Whether the item's source has a text subtitle track in any language, not only forced ones."""
    return any(not track.forced for track in subtitletext.text_tracks(subtitletext.media_source(item, source_id)))


# A track with fewer cues than this for its runtime holds signs and songs, not the dialogue: files
# often leave such a track unflagged, even as the default (the film Smile's default Spanish track:
# 11 cues in 117 minutes, the full one 1,400)
CUES_A_MINUTE = 1.5
FEWEST_CUES = 20


def enough(subtitles, runtime):
    """Whether a track holds the dialogue of something `runtime` seconds long."""
    return bool(subtitles) and len(subtitles.cues) >= max(FEWEST_CUES, CUES_A_MINUTE * (runtime or 0) / 60.0)


def candidates(item, source_id, languages):
    """The source's text tracks to read, in order: not forced, in one of `languages` (in their order),
    the plain one before the one for the deaf, the default first among equals."""
    order = list(languages)
    found = [track for track in subtitletext.text_tracks(subtitletext.media_source(item, source_id))
             if not track.forced and track.language in order]
    found.sort(key=lambda track: (order.index(track.language), track.impaired, not track.default))
    return found


def subtitles_for(client, store, item, source_id, languages, fetch=True, timeout=subtitletext.FETCH_TIMEOUT):
    """(Subtitles or None, asked): the dialogue of an item. One the device keeps when it is full
    enough (enough), else, with fetch, its candidates fetched in order until one is: the first
    request makes the server extract every text track of the file, so the next come at once. The
    fullest found otherwise. asked: whether the server was asked for a track."""
    runtime = _seconds((item or {}).get("RunTimeTicks"))
    found = kept(store, (item or {}).get("Id"), languages)
    if enough(found, runtime) or not fetch:
        return (found if enough(found, runtime) else None), False
    source = subtitletext.media_source(item, source_id)
    fullest, asked = found, False
    for track in candidates(item, source_id, languages):
        asked = asked or store.get(item.get("Id"), source.get("Id"), track.index) is None
        try:
            subtitles = store.fetch(client, item.get("Id"), source.get("Id"), track, timeout=timeout)
        except subtitletext.SubtitleError:
            continue
        if enough(subtitles, runtime):
            return subtitles, asked
        if not fullest or len(subtitles.cues) > len(fullest.cues):
            fullest = subtitles
    return (fullest if fullest and len(fullest.cues) >= FEWEST_CUES else None), asked


# ----- the recaps kept on the device -------------------------------------------------------

def record(point, data, paragraphs, answer, now, words=None):
    """What is kept of a recap: its point and text, and for the log its tokens and time."""
    return {"version": VERSION, "title": point.title, "key": point_key(point), "kind": point.kind,
            "item": point.item, "position": int(point.position), "finished": point.finished,
            "season": point.season, "episode": point.episode, "next": point.next,
            "last_played": point.last_played, "made": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
            "until": data["last"]["until"], "ref_season": data["last"]["season"],
            "ref_episode": data["last"]["episode"], "text": bool(data["text"]), "paragraphs": paragraphs,
            "model": answer.model if answer else "", "usage": answer.usage if answer else {},
            "seconds": round(answer.seconds, 2) if answer else 0}


class Recaps(object):
    """The recaps kept on the device, one file a title in folder (the plugin's profile, FOLDER), the
    newest KEEP kept. Written whole or not at all: the service and the plugin both read them."""

    def __init__(self, folder, keep=KEEP):
        self.folder = folder
        self.keep = keep

    def path(self, title_id):
        return os.path.join(self.folder, "{}.json".format(title_id))

    def get(self, title_id, key=None):
        """A title's recap, or None; with key (point_key), only one made for that point."""
        try:
            with open(self.path(title_id), encoding="utf-8") as stored:
                found = json.load(stored)
        except (OSError, ValueError):
            return None
        if not isinstance(found, dict) or found.get("version") != VERSION or not found.get("paragraphs"):
            return None
        if key is not None and found.get("key") != key:
            return None
        return found

    def put(self, found):
        path = self.path(found["title"])
        try:
            os.makedirs(self.folder, exist_ok=True)
            with open(path + ".tmp", "w", encoding="utf-8") as stored:
                json.dump(found, stored, ensure_ascii=False, separators=(",", ":"))
            os.replace(path + ".tmp", path)
        except OSError:
            return
        self.prune()

    def prune(self):
        try:
            names = [name for name in os.listdir(self.folder) if name.endswith(".json") and name != PACE]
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
            try:
                os.remove(os.path.join(self.folder, name))
            except OSError:
                pass


# ----- pacing: the free tier and the friend's server --------------------------------------

PACE = "pace.json"  # in FOLDER: what the service spent today
REQUESTS_A_DAY = 20  # recaps the service prepares a day at most (a button pressed is not counted)
EXTRACTIONS_A_DAY = 4  # subtitle tracks it has the server extract for them a day at most
GAP = 10.0  # seconds between two of its requests to Gemini


class Pace(object):
    """What the service's preparation spent today (requests to Gemini, extractions asked of the
    server), kept in FOLDER/PACE so a restart does not start again; clock: for tests."""

    def __init__(self, folder, clock=None):
        self.path = os.path.join(folder, PACE)
        self.clock = clock or time.time
        self.last = 0.0

    def _today(self):
        return datetime.datetime.fromtimestamp(self.clock(), datetime.timezone.utc).strftime("%Y-%m-%d")

    def read(self):
        try:
            with open(self.path, encoding="utf-8") as stored:
                found = json.load(stored)
        except (OSError, ValueError):
            found = {}
        if not isinstance(found, dict) or found.get("day") != self._today():
            found = {"day": self._today(), "requests": 0, "extractions": 0}
        return found

    def can(self, what):
        limit = REQUESTS_A_DAY if what == "requests" else EXTRACTIONS_A_DAY
        return self.read().get(what, 0) < limit

    def spend(self, what):
        found = self.read()
        found[what] = found.get(what, 0) + 1
        if what == "requests":
            self.last = self.clock()
        try:
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            with open(self.path + ".tmp", "w", encoding="utf-8") as stored:
                json.dump(found, stored)
            os.replace(self.path + ".tmp", self.path)
        except OSError:
            pass

    def wait(self):
        """Seconds to wait before the next request (GAP after the last one)."""
        return max(0.0, GAP - (self.clock() - self.last))


# ----- the offer at playback (mockup 117) -------------------------------------------------

OFFER_AFTER = 7 * 86400  # seconds since the title was last played
OFFER_NEAR = 60  # seconds: a resumed position this close to the recap's point is that point


def parse_date(value):
    """The server's ISO date ("2026-11-15T00:55:12.3456789Z") as a UTC datetime, or None."""
    match = re.match(r"(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})", value or "")
    return datetime.datetime(*(int(part) for part in match.groups())) if match else None


def offer(found, item_id, start, now):
    """Whether Ponme al día is offered as item_id starts playing from start (seconds): its title's
    recap (found, a Recaps record) closes right where this playback goes on (the same film or
    episode resumed at the recap's point, or the episode after one seen whole, from its start), and
    the title was last played OFFER_AFTER ago or more (now: UTC datetime)."""
    if not found or not found.get("paragraphs"):
        return False
    played = parse_date(found.get("last_played"))
    if not played or (now - played).total_seconds() < OFFER_AFTER:
        return False
    if found.get("finished"):
        return item_id == found.get("next") and start < OFFER_NEAR
    return item_id == found.get("item") and abs(start - (found.get("position") or 0)) <= OFFER_NEAR


def ago(found, now):
    """(count, unit) of how long ago the recap's title was last played: days under two weeks, then
    weeks, then months: (12, "days"), (3, "weeks"), (2, "months")."""
    played = parse_date(found.get("last_played")) if found else None
    days = max(0, int((now - played).total_seconds() // 86400)) if played else 0
    if days < 14:
        return days, "days"
    if days < 60:
        return int(round(days / 7.0)), "weeks"
    return int(round(days / 30.0)), "months"
