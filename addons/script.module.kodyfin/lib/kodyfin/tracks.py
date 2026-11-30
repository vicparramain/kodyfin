"""Audio and subtitle tracks as the player shows them (mockups 07 and 09).

Pure: the service passes the streams Kodi's JSON-RPC Player.GetProperties gives (audio: index,
name, language, codec, channels, isdefault, isoriginal, isimpaired; subtitles: index, name,
language, isdefault, isforced, isimpaired) and Words localised from its strings.po.
Kodi 21 has no localised language names of its own (VideoPlayer.AudioName and the like are
Kodi 22's), so the names come from our strings.
"""

import re
from collections import namedtuple

# Language key -> the ISO 639-2 (bibliographic and terminology) and 639-1 codes Kodi reports.
LANGUAGES = {
    "spanish": ("spa", "es", "esl", "esp"),
    "english": ("eng", "en"),
    "catalan": ("cat", "ca"),
    "basque": ("eus", "baq", "eu"),
    "galician": ("glg", "gl"),
    "portuguese": ("por", "pt", "pob"),
    "french": ("fra", "fre", "fr"),
    "german": ("deu", "ger", "de"),
    "italian": ("ita", "it"),
    "dutch": ("nld", "dut", "nl"),
    "japanese": ("jpn", "ja"),
    "korean": ("kor", "ko"),
    "chinese": ("zho", "chi", "zh", "cmn", "yue"),
    "russian": ("rus", "ru"),
    "polish": ("pol", "pl"),
    "swedish": ("swe", "sv"),
    "danish": ("dan", "da"),
    "norwegian": ("nor", "nob", "nno", "no", "nb", "nn"),
    "finnish": ("fin", "fi"),
    "greek": ("ell", "gre", "el"),
    "turkish": ("tur", "tr"),
    "arabic": ("ara", "ar"),
    "hebrew": ("heb", "he"),
    "hindi": ("hin", "hi"),
    "czech": ("ces", "cze", "cs"),
    "hungarian": ("hun", "hu"),
    "romanian": ("ron", "rum", "ro"),
    "ukrainian": ("ukr", "uk"),
    "thai": ("tha", "th"),
    "vietnamese": ("vie", "vi"),
    "indonesian": ("ind", "id"),
    "croatian": ("hrv", "hr"),
    "serbian": ("srp", "sr"),
    "bulgarian": ("bul", "bg"),
    "slovak": ("slk", "slo", "sk"),
    "slovenian": ("slv", "sl"),
    "icelandic": ("isl", "ice", "is"),
    "persian": ("fas", "per", "fa"),
}
_BY_CODE = {code: key for key, codes in LANGUAGES.items() for code in codes}

CHANNELS = {2: "2.0", 3: "2.1", 4: "4.0", 5: "5.0", 6: "5.1", 7: "6.1", 8: "7.1"}
# FFmpeg's codec names, as Kodi reports them, the way the mockups write them
CODECS = {"ac3": "AC3", "eac3": "E-AC3", "dts": "DTS", "dca": "DTS", "dtshd_ma": "DTS-HD MA",
          "dtshd_hra": "DTS-HD HRA", "dtshd": "DTS-HD", "truehd": "TrueHD", "mlp": "TrueHD", "aac": "AAC",
          "aac_latm": "AAC", "mp3": "MP3", "mp2": "MP2", "flac": "FLAC", "opus": "Opus", "vorbis": "Vorbis",
          "alac": "ALAC", "wmapro": "WMA Pro", "wmav2": "WMA"}


class Words(object):
    """Texts the track labels use. English here; the service fills them from its strings.po.

    names: {language key: name}, for the keys of LANGUAGES.
    """
    off = "Off"
    full = "full"
    forced_only = "forced only"
    forced = "forced"
    deaf = "for the deaf"
    description = "audio description"
    original = "original"
    track = "Track {number}"
    mono = "mono"
    separator = " · "

    def __init__(self, names=None):
        self.names = dict(names or {})


def language_key(code):
    """'spa', 'es' or 'es-ES' -> 'spanish'; None when unknown or undetermined ('und', '')."""
    code = (code or "").strip().lower().replace("_", "-")
    return _BY_CODE.get(code) or _BY_CODE.get(code.split("-")[0])


# A language a track's title names, when it has no code (files often leave it out: "español",
# "1.[Eng].srt", "Forzados Castellano", "Castellano AC3 5.1"). Names in English, Spanish and their
# own language, and three-letter codes; not two-letter ones ("de", "la" are words), nor codes that
# are Spanish words ("por", "fin", "dan").
TITLE_LANGUAGES = {
    "spanish": ("español", "espanol", "castellano", "spanish", "latino", "latinoamericano", "spa", "esp"),
    "english": ("english", "inglés", "ingles", "eng"),
    "french": ("french", "francés", "frances", "français", "francais", "fre", "fra"),
    "italian": ("italian", "italiano", "ita"),
    "german": ("german", "alemán", "aleman", "deutsch", "ger", "deu"),
    "portuguese": ("portuguese", "portugués", "portugues", "português", "brasileño", "brazilian"),
    "catalan": ("catalan", "català", "catalán", "cat"),
    "basque": ("basque", "euskera", "euskara", "vasco", "eus", "baq"),
    "galician": ("galician", "gallego", "galego", "glg"),
    "japanese": ("japanese", "japonés", "japones", "jpn"),
    "korean": ("korean", "coreano", "kor"),
    "chinese": ("chinese", "chino", "chi", "zho"),
    "russian": ("russian", "ruso", "rus"),
    "dutch": ("dutch", "neerlandés", "holandés", "nld", "dut"),
    "swedish": ("swedish", "sueco", "swe"),
    "polish": ("polish", "polaco", "pol"),
    "romanian": ("romanian", "rumano", "ron", "rum"),
    "greek": ("greek", "griego", "ell", "gre"),
    "hebrew": ("hebrew", "hebreo", "heb"),
    "czech": ("czech", "checo", "cze", "ces"),
    "ukrainian": ("ukrainian", "ucraniano", "ukr"),
    "arabic": ("arabic", "árabe", "arabe"),
    "turkish": ("turkish", "turco"),
}
_BY_TITLE = {word: key for key, words in TITLE_LANGUAGES.items() for word in words}
_TITLE_WORDS = re.compile(r"[^\W\d_]+")


def language_of(stream):
    """A stream's language as a key of LANGUAGES, or None: by its code (Kodi's language, Jellyfin's
    Language), else by what its title says (Kodi's name, Jellyfin's Title)."""
    stream = stream or {}
    key = language_key(stream.get("language") or stream.get("Language"))
    if key:
        return key
    for word in _TITLE_WORDS.findall((stream.get("name") or stream.get("Title") or "").lower()):
        if word in _BY_TITLE:
            return _BY_TITLE[word]
    return None


def language_name(code, words):
    """The language's name in our strings, or '' when we have none for it."""
    key = language_key(code)
    return words.names.get(key, "") if key else ""


def channels_text(count, words):
    """6 -> '5.1', 2 -> '2.0', 1 -> 'mono'; '' when unknown."""
    if not count:
        return ""
    if count == 1:
        return words.mono
    return CHANNELS.get(count, "{} ch".format(count))


def codec_text(codec):
    """'eac3' -> 'E-AC3', 'pcm_s24le' -> 'PCM'; other names in capitals."""
    codec = (codec or "").strip().lower()
    if codec.startswith("pcm"):
        return "PCM"
    return CODECS.get(codec, codec.upper())


def _name(stream, words):
    """What the track is called: its language, else its own title, else its number."""
    return (language_name(stream.get("language"), words) or (stream.get("name") or "").strip()
            or words.track.format(number=(stream.get("index") or 0) + 1))


# Words a track's own title repeats from what its row already says (language, channels, codec,
# subtitle format and kind), in English and Spanish, as files name their tracks
_REPEATS = {"ac3", "eac3", "e-ac3", "dd", "dd+", "ddp", "dolby", "digital", "plus", "dts", "dts-hd", "dts-x", "hd", "ma",
            "hra", "truehd", "atmos", "aac", "he-aac", "mp3", "mp2", "flac", "opus", "vorbis", "pcm", "lpcm", "alac",
            "stereo", "estéreo", "estereo", "mono", "surround", "ch", "channels", "canales",
            "ass", "ssa", "srt", "subrip", "pgs", "sup", "vobsub", "webvtt", "vtt", "dvb", "dvd", "text", "texto",
            "forced", "forzados", "forzado", "forzadas", "forzada", "full", "complete", "completos", "completo",
            "completas", "sdh", "cc", "subs", "subtitles", "subtítulos", "subtitulos", "audio", "track", "pista"}
_TOKENS = re.compile(r"[^\s()\[\]{}|/,;:·]+")
_LAYOUT = re.compile(r"^\d(\.\d)?(ch)?$")


def _own_title(stream, words, label):
    """What the track's own title says that its row does not ('Castellano', 'Commentary'):
    'Castellano AC3 5.1' gives 'Castellano', 'Inglés EAC3 5.1' or 'Forzados ASS' nothing."""
    title = (stream.get("name") or "").strip()
    known = set(_REPEATS) | {label.lower()} | set(LANGUAGES) | {name.lower() for name in words.names.values()}
    kept = [token for token in _TOKENS.findall(title)
            if token.lower() not in known and not _LAYOUT.match(token.lower())]
    return " ".join(kept)


def audio_value(stream, words):
    """The Audio pill's value (mockup 07): 'Español 5.1'."""
    if not stream:
        return ""
    return " ".join(part for part in (_name(stream, words), channels_text(stream.get("channels"), words)) if part)


def audio_row(stream, words):
    """(label, detail) of a track in the panel (mockup 09): ('Inglés', 'audio description · 2.0')."""
    label = _name(stream, words)
    parts = [_own_title(stream, words, label)]
    if stream.get("isimpaired"):
        parts.append(words.description)
    elif stream.get("isoriginal"):
        parts.append(words.original)
    parts.append(channels_text(stream.get("channels"), words))
    if not stream.get("isimpaired"):
        parts.append(codec_text(stream.get("codec")))
    return label, words.separator.join(part for part in parts if part)


def subtitle_value(stream, enabled, words):
    """The Subtítulos pill's value: 'Español', 'Español forzados' or 'Desactivados'."""
    if not stream or not enabled:
        return words.off
    name = _name(stream, words)
    return "{} {}".format(name, words.forced) if is_forced(stream) else name


# Titles that call a track forced when its flag does not: many files only name it so
_FORCED_WORDS = {"forced", "forzados", "forzado", "forzadas", "forzada", "forcés", "forcé", "erzwungen"}


def is_forced(stream):
    """A forced subtitle track (only what is not in the audio's language): by its flag or its title."""
    if (stream or {}).get("isforced"):
        return True
    return any(token.lower() in _FORCED_WORDS for token in _TOKENS.findall((stream or {}).get("name") or ""))


# Subtitle formats a track's title may name: Kodi 21 does not report them, and two tracks that
# differ only in format (an ASS and an SRT copy) would read the same without it
SUBTITLE_FORMATS = {"ass": "ASS", "ssa": "SSA", "srt": "SRT", "subrip": "SRT", "pgs": "PGS", "sup": "PGS",
                    "vobsub": "VobSub", "webvtt": "WebVTT", "vtt": "WebVTT", "dvb": "DVB"}


def subtitle_row(stream, words):
    """(label, detail) of a subtitle track in the panel: ('Español', 'forced only · SRT')."""
    label = _name(stream, words)
    if is_forced(stream):
        kind = words.forced_only
    elif stream.get("isimpaired"):
        kind = words.deaf
    else:
        kind = words.full
    tokens = [token.lower() for token in _TOKENS.findall(stream.get("name") or "")]
    found = next((SUBTITLE_FORMATS[token] for token in tokens if token in SUBTITLE_FORMATS), "")
    return label, words.separator.join(part for part in (_own_title(stream, words, label), kind, found) if part)


# The panel's rows (mockups 09 and 60): the skin has this many places for each kind. Some files
# carry thirty subtitle tracks; the household's own languages come first (subtitle_rows).
AUDIO_ROWS = 8
SUBTITLE_ROWS = 24  # "Off" included


Row = namedtuple("Row", "label detail on index")


def audio_rows(streams, current, words):
    """The audio tracks in Kodi's order as Rows: label, detail, whether it plays, Kodi's index."""
    current = (current or {}).get("index")
    return [Row(*audio_row(stream, words) + (stream.get("index") == current, stream.get("index")))
            for stream in (streams or [])[:AUDIO_ROWS]]


def subtitle_rows(streams, current, enabled, words, first=()):
    """'Off' first, then the subtitle tracks; index is None for 'Off'. Tracks in the languages
    of `first` (keys of LANGUAGES: the household's, then the audio's) come before the rest, each
    group in Kodi's order, so a file with thirty tracks still shows them within the places."""
    current = (current or {}).get("index") if enabled else None
    order = {key: rank for rank, key in reversed(list(enumerate(key for key in first if key)))}
    streams = sorted(streams or [], key=lambda stream: order.get(language_key(stream.get("language")), len(order)))
    rows = [Row(words.off, "", current is None, None)]
    rows += [Row(*subtitle_row(stream, words) + (stream.get("index") == current, stream.get("index")))
             for stream in streams[:SUBTITLE_ROWS - 1]]
    return rows


def auto_subtitles(audio, subtitles, language):
    """The subtitles that set themselves (spec: Experience additions), as (enable, index):
    in `language` (a key of LANGUAGES, the household's) when the audio is in another one, and
    the forced ones always: with audio in `language`, its forced track if it has one, else none.
    None leaves Kodi's choice: the audio's language is unknown, or nothing is in `language`.
    A track without a language code goes by its title ("Castellano AC3 5.1", "español").

    audio: Kodi's current audio stream; subtitles: its subtitle streams (JSON-RPC)."""
    spoken = language_of(audio) if audio else None
    if not spoken or not language:
        return None
    mine = [stream for stream in subtitles or [] if language_of(stream) == language]
    if spoken == language:
        forced = [stream for stream in mine if is_forced(stream)]
        return (True, forced[0].get("index")) if forced else (False, None)
    full = [stream for stream in mine if not is_forced(stream)]
    if not full:
        return None
    # The plain track before one for the deaf, the file's default first among equals
    full.sort(key=lambda stream: (bool(stream.get("isimpaired")), not stream.get("isdefault")))
    return True, full[0].get("index")


# Delays as Kodi steps them (its AudioDelayPlus and SubtitleDelayPlus actions), within its range
AUDIO_STEP = 0.025
SUBTITLE_STEP = 0.1
DELAY_RANGE = 10.0


def step_delay(seconds, step, steps):
    """The delay `steps` steps of `step` away, on the step grid and within ±DELAY_RANGE."""
    count = round((seconds or 0.0) / step) + steps
    limit = round(DELAY_RANGE / step)
    return round(max(-limit, min(limit, count)) * step, 3)


def parse_delay(label):
    """Kodi's Player.AudioDelay or Player.SubtitleDelay ('-0.075 s', '0.000 s') in seconds; None if
    it is not a number."""
    try:
        return round(float((label or "").replace("s", "").strip().replace(",", ".")), 3)
    except ValueError:
        return None


def delay_text(seconds, decimal=","):
    """'+0,2 s', '−0,075 s' or '0 s' (mockup 56): the sign always, no trailing zeros."""
    seconds = round(seconds or 0.0, 3)
    if not seconds:
        return "0 s"
    number = "{:.3f}".format(abs(seconds)).rstrip("0").rstrip(".")
    return "{}{} s".format("+" if seconds > 0 else "−", number.replace(".", decimal))


def panel_properties(kind, rows, first, places):
    """[(key, value)] for one kind of the panel's rows (a counts places from 1, s from 0, off):
    each place's label, .detail and .on, then the count and the position of the row in use ('' if
    none is: the skin checks the row at that position).
    Emptied values come first: the skin reads them once a second, and a read between two writes
    must never find the old row and the new one both in use."""
    values = {}
    for offset in range(places):
        row = rows[offset] if offset < len(rows) else None
        key = "{}{}".format(kind, first + offset)
        values[key] = row.label if row else ""
        values[key + ".detail"] = row.detail if row else ""
        values[key + ".on"] = "1" if row and row.on else ""
    values[kind + "count"] = str(len(rows)) if rows else ""
    values[kind + "on"] = next((str(k) for k, row in enumerate(rows) if row.on), "")
    return sorted(values.items(), key=lambda pair: pair[1] != "")
