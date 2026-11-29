"""Audio and subtitle tracks as the player shows them (mockups 07 and 09).

Pure: the service passes the streams Kodi's JSON-RPC Player.GetProperties gives (audio: index,
name, language, codec, channels, isdefault, isoriginal, isimpaired; subtitles: index, name,
language, isdefault, isforced, isimpaired) and Words localised from its strings.po.
Kodi 21 has no localised language names of its own (VideoPlayer.AudioName and the like are
Kodi 22's), so the names come from our strings.
"""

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


def _own_title(stream, words, label):
    """The track's own title ('Latino', 'Commentary') when it says more than its language."""
    title = (stream.get("name") or "").strip()
    if not title or title.lower() == label.lower():
        return ""
    known = {label.lower()}
    key = language_key(stream.get("language"))
    if key:
        known.update({key, words.names.get(key, "").lower()})
    return "" if title.lower() in known else title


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
    return "{} {}".format(name, words.forced) if stream.get("isforced") else name


def subtitle_row(stream, words):
    """(label, detail) of a subtitle track in the panel: ('Español', 'forced only')."""
    label = _name(stream, words)
    if stream.get("isforced"):
        kind = words.forced_only
    elif stream.get("isimpaired"):
        kind = words.deaf
    else:
        kind = words.full
    return label, words.separator.join(part for part in (_own_title(stream, words, label), kind) if part)
