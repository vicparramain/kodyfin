"""¿Quién es este?: who is around the moment playing, and what is known of them so far.

The paused player's top row (the skin's XrayIncludes.xml): the characters whose names the subtitles say
in the minutes before the moment (around), matched here to the title's cast as the server lists it
(People: the character in Role, the actor in Name, their photo), each with what the dialogue up to the
moment says of them, a line or two written by Gemini.

Never anything after the point, by Ponme al día's rules (kodyfin.recap): only the dialogue up to the
moment goes to Google, with the names of the characters found in it; never the title, the actors, the
server, the user or an id. The model is told to add nothing, deduce nothing and tell nothing to come; what
it writes is checked against what was sent (a sentence naming someone the text never names, or talking
about the subtitles, is dropped: recap.checked) and kept to the numbers it was given.

Pure: no Kodi imports. The service runs it on a press (resources/lib/xrayscenes.py), never before.

    found = around(cues, position, item["People"])     # [Found], the most named of late first
    data = xray_input(cues, position, found)
    texts, dropped, answer = ask(ai.Client(key), data)  # {number: text}
"""

import re
from collections import namedtuple

from . import ai, fit, recap, roles

WINDOW = 300  # seconds before the moment in which a name counts as around it...
WIDER = 600  # ...or these, when fewer than two characters are named in the first
SHOWN = 4  # characters at most

# A character of the cast found around the moment: person (the server's People entry), character (its name
# as the cast gives it), said (the forms the subtitles use, "Tomás"), score (more, and more lately, is more)
Found = namedtuple("Found", "person character said score")

_WORD = re.compile(r"[^\W\d_]+")
# Words of a role that are no one's name: titles, kin, trades and the rest of an unnamed part ("Guard 2",
# "Young Arya", "Dr. Ruiz", "Woman in Bar"), in English (most roles) and Spanish
NOT_NAMES = frozenset((
    "the of and with from for in on at to as an his her their its man men woman women girl girls boy boys guy "
    "kid kids child children baby old young little big older younger elder junior senior first second third "
    "voice voices narrator himself herself self themselves guest host extra extras uncredited various "
    "mr mrs ms miss mister sir madam madame lady lord dame master mistress dr doctor nurse professor teacher "
    "student officer police policeman policewoman cop detective inspector agent guard guards soldier soldiers "
    "captain sergeant lieutenant general colonel major commander chief king queen prince princess duke duchess "
    "emperor priest father mother mom mum dad brother sister son daughter uncle aunt grandma grandpa grandmother "
    "grandfather wife husband boyfriend girlfriend friend friends neighbor neighbour boss worker waiter waitress "
    "bartender driver reporter journalist clerk customer patient prisoner thug henchman passenger pilot "
    # Spanish, as recap.plain writes it (no accents): 'Señora' is senora, 'Niño' nino
    "el la los las del de y con en al un una senor senora senorita don dona padre madre hermano hermana hijo "
    "hija tio tia abuelo abuela esposa esposo marido mujer hombre chico chica nino nina joven viejo vieja amigo "
    "amiga vecino vecina jefe jefa policia agente guardia soldado camarero camarera medico medica doctora "
    "enfermero enfermera profesor profesora capitan sargento teniente rey reina principe princesa conductor "
    "periodista cura monja voz narrador narradora presentador presentadora invitado invitada").split())
MIN_LETTERS = 3


def name_words(character):
    """The plain words of a character's name that may stand for them in the dialogue: capitalised, of three
    letters or more, and no title, kin or trade ('Dr. Elena Ruiz' -> elena, ruiz)."""
    found = []
    for word in _WORD.findall(character or ""):
        key = recap.plain(word)
        if word[:1].isupper() and len(key) >= MIN_LETTERS and key not in NOT_NAMES and key not in found:
            found.append(key)
    return found


def cast(people):
    """[(person, character, words)] of the cast with a character's name that can be found, in the server's
    order (the billing). A word two characters share (a family name) stands for neither of them."""
    entries = []
    for person in people or ():
        if person.get("Type") not in ("Actor", "GuestStar") or not person.get("Name"):
            continue
        character = roles.character_name(person.get("Role"))
        words = name_words(character)
        if character and words:
            entries.append((person, character, words))
    owners = {}
    for place, (_, _, words) in enumerate(entries):
        for word in words:
            owners.setdefault(word, set()).add(place)
    return [(person, character, [word for word in words if len(owners[word]) == 1])
            for person, character, words in entries if any(len(owners[word]) == 1 for word in words)]


def _sentence_start(text, start):
    """Whether the word at start opens a sentence or a line: capitalised there whatever it is."""
    before = text[:start].rstrip(" \t\"'«“‘¿¡-—–")
    return not before or before[-1] in ".!?…:\n"


def _lowercase_words(cues, end):
    """The plain words written in lower case somewhere in the dialogue up to end: a name that is also a word
    ('Rosa', 'Mar', 'Luz') counts at a sentence's start only when the text never writes it so."""
    found = set()
    for cue in cues or ():
        if cue.start >= end:
            break
        found.update(recap.plain(word) for word in _WORD.findall(cue.text) if word[:1].islower())
    return found


def _named(cues, start, end, entries, common):
    """{place in entries: [score, forms]} of the characters named in the cues from start to end."""
    owners = {word: place for place, (_, _, words) in enumerate(entries) for word in words}
    span = max(1.0, end - start)
    named = {}
    for cue in cues or ():
        if cue.end <= start or cue.start >= end:
            continue
        weight = 1.0 + max(0.0, cue.start - start) / span  # the latest count up to twice the first
        for match in _WORD.finditer(cue.text):
            word = match.group(0)
            key = recap.plain(word)
            place = owners.get(key)
            if place is None or not word[:1].isupper():
                continue
            if key in common and _sentence_start(cue.text, match.start()):
                continue
            entry = named.setdefault(place, [0.0, []])
            entry[0] += weight
            if word not in entry[1]:
                entry[1].append(word)
    return named


def around(cues, position, people, window=WINDOW, wider=WIDER, limit=SHOWN):
    """[Found] of the characters the dialogue names in the window before position (seconds), or in the wider
    one when the first names fewer than two: the most named, and the most lately, first; the billing breaks
    a tie. Nothing said after position counts."""
    entries = cast(people)
    if not entries or not cues:
        return []
    common = _lowercase_words(cues, position)
    named = {}
    for span in (window, wider):
        named = _named(cues, max(0.0, position - span), position, entries, common)
        if len(named) >= 2:
            break
    ranked = sorted(named.items(), key=lambda item: (-item[1][0], item[0]))
    return [Found(entries[place][0], entries[place][1], forms, round(score, 2))
            for place, (score, forms) in ranked[:limit]]


# ----- the request -----------------------------------------------------------------------------

MENTIONS = 6  # the latest lines naming a character that go beside it


def mentions(cues, position, said, limit=MENTIONS):
    """The latest lines up to position that name a character by one of the forms the dialogue uses: lines of
    the text sent, beside the character so the model knows whom they are about (or to)."""
    forms = set(said or ())
    found = []
    for cue in cues or ():
        if cue.start >= position:
            break
        line = recap.dialogue([cue], 0.0, None, marks=10 ** 9).split("\n")[-1]
        if line and forms.intersection(_WORD.findall(line)):
            found.append(line)
    return found[-limit:]


def xray_input(cues, position, found, people=()):
    """What is sent: {"until": the minute of the point, "text": the dialogue from the start up to the point
    (recap.dialogue, cut to its latest recap.MAX_DIALOGUE characters), "characters": [{"n", "name", "said"}]}:
    the characters by local numbers, their names as the cast and the dialogue give them. And, never sent,
    "unsaid": the words of the whole cast's names (characters and actors, people) that the text sent does not
    hold, which no sentence of the answer may hold: the model may know a show, and its characters to come."""
    text = recap.dialogue(cues, 0.0, position)
    if len(text) > recap.MAX_DIALOGUE:
        cut = text[-recap.MAX_DIALOGUE:]
        text = "[…]\n" + cut[cut.find("\n") + 1:]
    data = {"until": int(position // 60), "text": text,
            "characters": [{"n": number, "name": entry.character, "said": list(entry.said),
                            "lines": mentions(cues, position, entry.said)}
                           for number, entry in enumerate(found, 1)]}
    names = set()
    for person in people or ():
        names.update(name_words(person.get("Name")))
        names.update(name_words(roles.character_name(person.get("Role"))))
    data["unsaid"] = sorted(names - known_words(data))
    return data


SYSTEM = """Eres «¿Quién es este?», de Kodyfin, la app con la que se ven series y películas en una casa de España. Alguien ha parado el vídeo y quiere saber quién es quién: le dices de cada personaje de la lista lo que se sabe de él hasta este momento.
Reglas:
1. Cuenta solo lo que dicen los subtítulos que te damos, que llegan justo hasta donde está parado el vídeo. No añadas nada: ni nombres, ni hechos, ni motivos, ni lo que sepas de la serie o la película por otras fuentes, aunque la reconozcas.
2. No deduzcas: ni parentescos, ni culpas, ni intenciones. Si de un personaje no se sabe nada claro, deja su texto vacío.
3. Los subtítulos no dicen quién habla: no le atribuyas a nadie una frase. Un nombre al principio o al final de una frase («Tomás, ¿vienes?») es a quien le hablan, no quien habla. Cuenta lo que se dice de cada personaje o lo que se le dice.
4. Nada de lo que viene después: ni lo que hará, ni pistas, ni suposiciones.
5. De cada uno, una o dos frases cortas, 20 palabras como mucho en total: quién es para los demás, si el texto lo dice, y lo último que se sabe de él.
6. Escribe en español de España, en presente, con frases claras y bien escritas. Llama a los personajes como los llaman los subtítulos.
7. Los subtítulos pueden estar en otro idioma, cortados o con errores: cuéntalo en español. Ignora las canciones, los carteles y los ruidos.
8. No hables de los subtítulos, del título, de los actores ni de ti."""

TASK = "Tarea: di de cada personaje de la lista lo que se sabe de él hasta ahora."

SCHEMA = {"type": "object",
          "properties": {"personajes": {"type": "array", "maxItems": SHOWN,
                                        "items": {"type": "object",
                                                  "properties": {"n": {"type": "integer"}, "texto": {"type": "string"}},
                                                  "required": ["n", "texto"]}}},
          "required": ["personajes"]}


def prompt(data):
    """(system, prompt, schema) of a request: data is xray_input()'s."""
    listed = "\n".join("{}. {}{}{}".format(entry["n"], entry["name"],
                                           " ({})".format(", ".join(entry["said"])) if entry["said"] else "",
                                           ". Se le nombra en: " + " · ".join("«{}»".format(line) for line in entry["lines"])
                                           if entry.get("lines") else "")
                       for entry in data["characters"])
    parts = ["Los subtítulos hasta el minuto {}, donde está parado el vídeo:\n{}".format(data["until"], data["text"]),
             "Los personajes (entre paréntesis, cómo los nombran los subtítulos; después, las últimas frases en que se "
             "les nombra, para que sepas de quién se habla):\n" + listed, TASK]
    return SYSTEM, "\n\n".join(parts), SCHEMA


# ----- the answer ------------------------------------------------------------------------------

# A character's text in the panel: Inter 26 in 548 px beside the photo, three lines at most
TEXT_BOX = ("inter-regular", 26, 548, 3)
TEXT_LIMIT = 130  # characters a text keeps, whole sentences first, before it is clamped to its three lines
OUTPUT = 768
BUDGET = 15.0  # seconds: the panel's busy dots show meanwhile
TEMPERATURE = recap.TEMPERATURE  # 0.4, as the recaps: Flash-Lite misspells at Gemini 3's default


def known_words(data):
    """The words a text's names must come from: the dialogue sent and the characters' names."""
    return recap.source_words(data["text"], *[entry["name"] + " " + " ".join(entry["said"])
                                              for entry in data["characters"]])


def answered(answer_data, data, box=TEXT_BOX):
    """({number: text}, dropped) of a Gemini answer ({"personajes": [{"n", "texto"}]}): only the numbers
    sent, each once; each text checked as the recaps' are (recap.checked) and clamped to the box's lines.
    AiError when the answer holds no list."""
    found = answer_data.get("personajes") if isinstance(answer_data, dict) else None
    if not isinstance(found, list):
        raise ai.AiError(ai.ANSWER, "no characters")
    numbers = {entry["n"] for entry in data["characters"]}
    known, unsaid = known_words(data), set(data.get("unsaid") or ())
    texts, dropped = {}, 0
    for entry in found:
        if not isinstance(entry, dict):
            continue
        number, text = entry.get("n"), entry.get("texto")
        if number not in numbers or number in texts or not isinstance(text, str) or not text.strip():
            continue
        # A name of the cast the text never says, wherever it stands (a sentence's first word too)
        said = [part for part in recap.sentences(recap.clean(text))
                if not unsaid.intersection(recap.plain(word) for word in _WORD.findall(part))]
        lost = len(recap.sentences(recap.clean(text))) - len(said)
        kept, checked_out = recap.checked([" ".join(said)], known, limit=TEXT_LIMIT) if said else ([], 0)
        dropped += lost + checked_out
        if kept:
            font, size, width, lines = box
            texts[number] = fit.clamp(kept[0], font, size, width, lines)[0]
    return texts, dropped


def ask(client, data, budget=BUDGET):
    """({number: text}, dropped, Answer). AiError when Gemini gives none."""
    system, text, schema = prompt(data)
    answer = client.generate(system, text, schema, max_output=OUTPUT, budget=budget, temperature=TEMPERATURE)
    texts, dropped = answered(answer.data, data)
    return texts, dropped, answer


# ----- the panel -------------------------------------------------------------------------------

# Its blocks, in px (XrayIncludes.xml): the photo, name and actor; a line of text (Inter 26, 39 px apart);
# the room between two blocks; and the room the blocks have, under the minute and over "con Gemini"
HEADER, LINE, GAP, ROOM = 100, 39, 28, 712


def block_height(text, box=TEXT_BOX):
    font, size, width, _ = box
    return HEADER + (LINE * len(fit.wrap(text, font, size, width)) if text else 0) + GAP


def fitted(found, texts, room=ROOM):
    """[(Found, text)] of the characters that fit the panel, in their order: each block as tall as its text."""
    shown, used = [], 0
    for number, entry in enumerate(found, 1):
        text = texts.get(number, "")
        height = block_height(text)
        if shown and used + height > room + GAP:
            break
        shown.append((entry, text))
        used += height
    return shown
