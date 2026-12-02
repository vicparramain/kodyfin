"""Buscar una escena: a moment of what plays, found in its subtitles by a quote or a description.

The paused player's top row (the skin's XrayIncludes.xml): the user says or types what they look for,
«cuando dicen "se acerca el invierno"» or «la escena del restaurante» (the plugin's scenequery.py, Kodi's
keyboard in Buscar's voice mode). Kodyfin offers the moments found, each with its time and its own subtitle
line, and OK jumps there (the service, resources/lib/xrayscenes.py).

Local first: the quote (between quotes, or after "dice", "dicen"...), else the whole request, is looked for
as a phrase in the cues, case, accents and punctuation aside, a cue read with the next (a line split in two):
found, that is the answer and nothing is asked. Only a request no cue holds (a description, a quote in other
words or another language) goes to Gemini, with the dialogue numbered by cue (local numbers) and the request,
and comes back as numbers alone, kept to those sent. Kodyfin shows the moments by their times and their own
subtitle line, never a word of the model's: nothing it shows tells what comes after the point but the moments
the user asked for (the spec's data rules for Gemini: subtitle text and the request, no title or id).

Pure: no Kodi imports.

    hits = local(cues, request)                              # cue indexes, or []
    hits, answer = ask(ai.Client(key), described(cues, request))  # when local finds none
    for moment in moments(cues, hits, position): ...
"""

import re
from collections import namedtuple

from . import ai, recap

SHOWN = 5  # moments offered at most
ASKED = 3  # moments Gemini may give
LEAD = 2.0  # seconds before its line that a jump lands
AHEAD = 5.0  # a moment that starts this far past the point is ahead of it
MAX_REQUEST = 200  # characters of the request kept
SAID_WORDS = 3  # words after "dice" that read as a quote ("cuando dice que se va" is a scene)

# A moment: index (its cue's), start (where a jump lands, seconds), line (its subtitle as one line), ahead
# (it comes after the point)
Moment = namedtuple("Moment", "index start line ahead")

_QUOTED = re.compile(r"[«\"“”„]([^«»\"“”„]{2,})[»\"“”]|(?:^|\s)['‘]([^'‘’]{2,})['’](?=\s|$|[.,;:!?])")
# A quote said: what follows "dice", "dicen que"... (the rest of the request)
_SAID = re.compile(r"\b(?:dice|dicen|dicho|digo|dijo|dijeron|decía|decian|decían|grita|gritan|gritó|pregunta|"
                   r"preguntan|preguntó|responde|contesta|says|say|said)\b[\s:,]*(?:que\s+)?(.+)$", re.I)
_NOT_WORD = re.compile(r"[^\w]+")


def normal(text):
    """Text as compared: no case, accents or punctuation, one space between words."""
    return " ".join(_NOT_WORD.sub(" ", recap.plain(text)).split())


def wanted(request):
    """(phrase, quoted): the words looked for in the cues, and whether the request quotes them (between
    quotes, or after "dice"...); otherwise the whole request, tried as a phrase all the same."""
    request = " ".join((request or "").split())[:MAX_REQUEST]
    match = _QUOTED.search(request)
    if match:
        return (match.group(1) or match.group(2)).strip(" .,;:"), True
    match = _SAID.search(request)
    if match and len(normal(match.group(1)).split()) >= SAID_WORDS:
        return match.group(1).strip(" .,;:\"'«»"), True
    return request.strip(" .,;:"), False


def line_of(cue):
    """A cue as one line of dialogue: its lines joined, sounds and songs out."""
    return recap.dialogue([cue], 0.0, None, marks=10 ** 9).split("\n")[-1] if cue else ""


def local(cues, request, limit=SHOWN):
    """The indexes of the cues where the request's phrase is said (a cue, or a cue and the next together),
    in their order, at most limit; [] when no cue holds it."""
    phrase, _ = wanted(request)
    phrase = normal(phrase)
    if not phrase or len(phrase.replace(" ", "")) < 3:
        return []
    texts = [normal(cue.text) for cue in cues or ()]
    needle = " {} ".format(phrase)
    hits = []
    for index, text in enumerate(texts):
        if needle in " {} ".format(text):
            hits.append(index)
        elif index + 1 < len(texts) and needle in " {} {} ".format(text, texts[index + 1]) \
                and needle not in " {} ".format(texts[index + 1]):
            hits.append(index)
        if len(hits) >= limit:
            break
    return hits


# ----- Gemini, for what no cue holds ------------------------------------------------------------

SYSTEM = """Eres «Buscar una escena», de Kodyfin, la app con la que se ven series y películas en una casa de España. Te damos los subtítulos de un vídeo, uno por línea con su número delante (y entre corchetes el minuto, cada cinco minutos), y lo que busca alguien: una frase, quizá con otras palabras o en otro idioma, o una escena contada con sus palabras.
Reglas:
1. Devuelve los números de las líneas donde empieza lo que busca, la que mejor encaje primero: como mucho tres, y solo las que de verdad encajen. Si no está, ninguna.
2. Solo números de las líneas que te damos.
3. Busca por lo que se dice y por lo que pasa según los subtítulos; no uses lo que sepas del vídeo por otras fuentes."""

SCHEMA = {"type": "object",
          "properties": {"lineas": {"type": "array", "maxItems": ASKED, "items": {"type": "integer"}}},
          "required": ["lineas"]}
OUTPUT = 256
BUDGET = 20.0  # seconds: the panel's busy dots show meanwhile
TEMPERATURE = recap.TEMPERATURE
MARK_EVERY = 300


def described(cues, request):
    """What is sent: {"request", "text": every cue said as "number: line" (number: its index + 1), a minute
    mark every five minutes, "numbers": those used}. The whole track: what is looked for may come later."""
    lines, numbers, mark = [], [], None
    for index, cue in enumerate(cues or ()):
        text = line_of(cue)
        if not text:
            continue
        step = int(cue.start // MARK_EVERY) * MARK_EVERY
        if step != mark:
            lines.append("[{}:00]".format(step // 60))
            mark = step
        lines.append("{}: {}".format(index + 1, text))
        numbers.append(index + 1)
    return {"request": " ".join((request or "").split())[:MAX_REQUEST], "text": "\n".join(lines), "numbers": numbers}


def prompt(data):
    """(system, prompt, schema) of a request: data is described()'s."""
    text = "Los subtítulos:\n{}\n\nLo que busca: {}\n\nTarea: di en qué líneas está.".format(data["text"], data["request"])
    return SYSTEM, text, SCHEMA


def answered(answer_data, data):
    """The cue indexes of a Gemini answer ({"lineas": [numbers]}): only numbers sent, each once, at most
    ASKED, in the answer's order. AiError when the answer holds no list."""
    found = answer_data.get("lineas") if isinstance(answer_data, dict) else None
    if not isinstance(found, list):
        raise ai.AiError(ai.ANSWER, "no lines")
    sent = set(data["numbers"])
    indexes = []
    for number in found:
        if isinstance(number, int) and not isinstance(number, bool) and number in sent and number - 1 not in indexes:
            indexes.append(number - 1)
    return indexes[:ASKED]


def ask(client, data, budget=BUDGET):
    """(cue indexes, Answer). AiError when Gemini gives none."""
    system, text, schema = prompt(data)
    answer = client.generate(system, text, schema, max_output=OUTPUT, budget=budget, temperature=TEMPERATURE)
    return answered(answer.data, data), answer


# ----- what is offered ---------------------------------------------------------------------------

def moments(cues, indexes, position):
    """[Moment] of the cues found, in the order given: a jump lands LEAD seconds before the line."""
    found = []
    for index in indexes:
        if 0 <= index < len(cues or ()):
            cue = cues[index]
            found.append(Moment(index, max(0.0, cue.start - LEAD), line_of(cue), cue.start > position + AHEAD))
    return found


def clock(seconds):
    """'35:12', or '1:12:30' from an hour on."""
    seconds = int(seconds)
    hours, rest = divmod(seconds, 3600)
    return "{}:{:02d}:{:02d}".format(hours, rest // 60, rest % 60) if hours else "{}:{:02d}".format(rest // 60, rest % 60)
