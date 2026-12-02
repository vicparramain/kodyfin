"""What a cast member does in a title: the line under their name in Reparto (the item pages and
the player's panel), and the role on the person page's line about a title. Pure: the caller
passes the texts (Texts below, localised by the plugin; present.Texts and people.Texts have them).

Jellyfin and TMDb give roles in English for most titles: a character's name ('Columbus'), or
what someone does on a show of their own ('Self - Host', 'Himself', 'Narrator (voice)'). A
character keeps its name ('como Columbus'; a voice role adds the word for voice); the common
English words are said in Spanish ('Presentación', 'Narración', 'como él mismo'); and what
cannot be said well without knowing the person, such as 'Self' (Spanish needs the gender) or
'Self - Guest', is left out: the name shows alone.
"""

import re
import unicodedata


class Texts(object):
    """The words for roles. English here; the plugin fills them from strings.po."""
    role = "as {role}"
    as_himself = "as himself"
    as_herself = "as herself"
    host = "Host"
    cohost = "Co-host"
    narrator = "Narrator"
    voice = "Voice"
    voiced = "{role} (voice)"
    additional_voices = "Additional voices"
    judge = "Judge"
    contestant = "Contestant"
    various = "Various characters"


# Notes in brackets: those that say it is a voice role, and those that say nothing worth showing
_NOTE = re.compile(r"\s*\(([^()]*)\)")
_VOICE_NOTES = frozenset(("voice", "voices", "singing voice", "speaking voice", "v o", "vo", "voz"))
_EMPTY_NOTES = frozenset(("uncredited", "archive footage", "archival footage", "credit only", "unconfirmed",
                          "rumored", "rumoured", "scenes deleted", "sin acreditar", "imagenes de archivo"))
_EMPTY_NOTE_STARTS = ("segment ", "as ", "episode ", "episodes ")
# Parts of a role: 'Self - Host', 'Himself / Narrator'
_PARTS = re.compile(r"\s+[-–—/|]\s+")
# Appearing as oneself -> the gender the word gives ("" when it gives none)
_SELF = {"self": "", "themselves": "", "themself": "", "yourself": "", "himself": "m", "herself": "f",
         "el mismo": "m", "ella misma": "f", "si mismo": "m", "si misma": "f"}
# What someone does on a show, in TMDb's words (and the Spanish ones it may give) -> Texts attribute
_FUNCTIONS = {
    "host": "host", "presenter": "host", "presentador": "host", "presentadora": "host",
    "co host": "cohost", "cohost": "cohost", "co presenter": "cohost",
    "narrator": "narrator", "the narrator": "narrator", "narration": "narrator", "storyteller": "narrator",
    "narrador": "narrator", "narradora": "narrator",
    "voice": "voice", "voices": "voice", "voz": "voice",
    "additional voices": "additional_voices", "additional voice": "additional_voices",
    "voces adicionales": "additional_voices",
    "judge": "judge", "jurado": "judge",
    "contestant": "contestant", "concursante": "contestant",
    "various": "various", "various characters": "various", "various roles": "various",
}
# Taking part in someone else's show: nothing to say that the name does not
_LEFT_OUT = frozenset(("guest", "special guest", "musical guest", "guest star", "panelist", "panellist",
                       "interviewee", "participant", "audience member", "uncredited", "invitado", "invitada"))


def _plain(text):
    """'Él mismo' -> 'el mismo', 'Co-Host' -> 'co host': no case, accents or punctuation."""
    decomposed = unicodedata.normalize("NFKD", text or "")
    bare = "".join(ch for ch in decomposed if not unicodedata.combining(ch)).casefold()
    return " ".join(re.sub(r"[\W_]+", " ", bare).split())


def _clean(raw):
    """(the role without the notes that say nothing, whether a note says it is a voice role)."""
    voice = []

    def note(match):
        key = _plain(match.group(1))
        if key in _VOICE_NOTES:
            voice.append(True)
            return ""
        if not key or key in _EMPTY_NOTES or key.startswith(_EMPTY_NOTE_STARTS):
            return ""
        return match.group(0)

    text = _NOTE.sub(note, (raw or "").strip())
    return " ".join(text.split()).strip(" -–—/,;:"), bool(voice)


def _read(raw):
    """(kind, value, voice) for a role: ("character", its name), ("function", a Texts attribute),
    ("self", the gender the word gives), ("voice", None) for a bare voice credit, ("", None)."""
    role, voice = _clean(raw)
    if not role:
        return ("voice" if voice else ""), None, voice
    parts = [part for part in _PARTS.split(role) if part]
    first = _plain(parts[0])
    if first in _SELF:
        # On their own show: what they do there, else themselves
        function = next((_FUNCTIONS[_plain(part)] for part in parts[1:] if _plain(part) in _FUNCTIONS), None)
        return ("function", function, voice) if function else ("self", _SELF[first], voice)
    whole = _plain(role)
    if whole in _FUNCTIONS:
        return "function", _FUNCTIONS[whole], voice
    if whole in _LEFT_OUT:
        return "", None, voice
    return "character", role, voice


def character_name(raw):
    """The character a role names, without its notes: 'Woody (voice)' -> 'Woody'; "" when it names none
    (¿Quién es este? finds characters by it, kodyfin.xray)."""
    kind, value, _ = _read(raw)
    return value if kind == "character" else ""


def character(raw, texts):
    """The character a role names, as said after "como": 'Columbus', 'Woody (voz)'; "" when the
    role names none (what someone does on a show, themselves, nothing)."""
    kind, value, voice = _read(raw)
    if kind != "character":
        return ""
    return texts.voiced.format(role=value) if voice else value


def line(raw, texts):
    """The line under a cast member's name: 'como Columbus', 'como Woody (voz)', 'Presentación',
    'como él mismo', or "" when there is nothing to say well."""
    kind, value, _ = _read(raw)
    if kind == "character":
        return texts.role.format(role=character(raw, texts))
    if kind == "function":
        return getattr(texts, value)
    if kind == "self":
        return texts.as_himself if value == "m" else texts.as_herself if value == "f" else ""
    return texts.voice if kind == "voice" else ""
