"""What a cast member does in a title: the line under their name in Reparto (the item pages and
the player's panel). Pure: the caller passes the texts (present.Texts, localised by the plugin).

Jellyfin passes on TMDb's roles, in English for most titles: a character's name ('Columbus'),
or what someone does on a show of their own ('Self - Host', 'Himself', 'Narrator (voice)').
A character keeps its name ('como Columbus'; a voice role adds the word for voice); the common
English words are said in Spanish ('Presentación', 'Narración', 'como él mismo'); and what
cannot be said well without knowing the person, such as 'Self' (Spanish needs the gender) or
'Self - Guest', is left out: the name shows alone.
"""

import re
import unicodedata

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


def line(raw, texts):
    """The line under a cast member's name for TMDb's role raw: 'como Columbus', 'como Woody (voz)',
    'Presentación', 'como él mismo', or "" when there is nothing to say well."""
    role, voice = _clean(raw)
    if not role:
        return texts.voice if voice else ""
    parts = [part for part in _PARTS.split(role) if part]
    first = _plain(parts[0])
    if first in _SELF:
        # On their own show: what they do there, else themselves when the word says who
        for part in parts[1:]:
            function = _FUNCTIONS.get(_plain(part))
            if function:
                return getattr(texts, function)
        gender = _SELF[first]
        return texts.as_himself if gender == "m" else texts.as_herself if gender == "f" else ""
    whole = _plain(role)
    if whole in _FUNCTIONS:
        return getattr(texts, _FUNCTIONS[whole])
    if whole in _LEFT_OUT:
        return ""
    return texts.role.format(role=texts.voiced.format(role=role) if voice else role)
