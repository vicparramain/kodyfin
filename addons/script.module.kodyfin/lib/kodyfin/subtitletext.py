"""A title's text subtitles from Jellyfin, as timed cues (spec: Player additions, AI subtitles).

Jellyfin reads a file's external subtitle files and extracts its embedded text tracks, and
converts either: GET /Videos/{itemId}/{mediaSourceId}/Subtitles/{index}/Stream.{format}
(tools/check_server.py). The first request for an embedded track makes the server extract the
file's text tracks, which reads the whole file: 16 s for an anime episode, 118 s for a 112-minute
film (measured 30 November 2026); afterwards it answers at once (0.2 s). That is a read, as any
Jellyfin app's subtitle download is: nothing on the server changes. This device then keeps the
cues itself (Store), so a track is fetched once.

Image subtitles (PGS, VobSub, DVB) have no text: they are listed (Track.text False) and never
fetched (SubtitleError IMAGE).

Formats: SRT and WebVTT as the server converts them, ASS and SSA as they are (asked as .ass, so
signs, karaoke and drawings can be left out, which a conversion to SRT would keep as dialogue).
Every cue comes as plain text: tags gone, one line of the subtitle per line of text.

Pure: no Kodi imports. The service translates with it (kodyfin.aisubs); the recaps read it.

    api = jellyfin.Client(...)
    store = Store(folder)  # the plugin's profile, subtitles/ (FOLDER)
    item = api.item(item_id)  # with its MediaSources
    found = best(api, store, item, source_id, ["english", None])  # Subtitles, or None
    for cue in between(found.cues, 0, 600): print(cue.start, cue.end, cue.text)
"""

import html
import json
import os
import re
import time
from bisect import bisect_right
from collections import namedtuple

from . import tracks as track_names
from .jellyfin import JellyfinError

# Where the plugin and the service keep the cues: plugin.video.kodyfin's profile, this folder
FOLDER = "subtitles"
VERSION = 1
KEEP = 60  # tracks kept on the device, the newest
MAX_AGE = 60 * 86400  # seconds a kept track is trusted: a file replaced on the server gets a new one
FETCH_TIMEOUT = 300  # seconds for the server's first extraction of a film's tracks (two minutes seen)

# A cue on screen from start to end (seconds, to the millisecond), its text in lines ("\n")
Cue = namedtuple("Cue", "start end text")
# A subtitle track of a media source as the server lists it. index: the server's (the route's);
# language: a key of kodyfin.tracks.LANGUAGES or None, by its code, else its title's words; text:
# whether it has text (False: an image track, PGS or VobSub)
Track = namedtuple("Track", "index language codec title forced impaired external default text")
# A track's cues as fetched (or kept): language is the track's, else the one its text reads as
Subtitles = namedtuple("Subtitles", "item source index language cues")

# Codecs as ffprobe names them, and Jellyfin reports them
TEXT_CODECS = {"subrip", "srt", "ass", "ssa", "webvtt", "vtt", "mov_text", "text", "ttml", "smi", "sami", "microdvd",
               "subviewer", "jacosub", "realtext", "pjs", "mpl2", "vplayer", "stl"}
IMAGE_CODECS = {"pgssub", "hdmv_pgs_subtitle", "pgs", "dvdsub", "dvd_subtitle", "vobsub", "dvbsub", "dvb_subtitle",
                "xsub", "dvb_teletext"}

IMAGE, SERVER, EMPTY = "image", "server", "empty"


class SubtitleError(Exception):
    """No cues: kind IMAGE (an image track has no text), SERVER (the server did not give it) or
    EMPTY (nothing in it reads as a subtitle)."""

    def __init__(self, kind, message):
        super().__init__(message)
        self.kind = kind


# ----- the tracks -----------------------------------------------------------------------

# A language a track's title names (files often leave the code out: "español", "1.[Eng].srt",
# "Forzados Castellano"). Names in English, Spanish and their own language, and three-letter codes;
# not two-letter ones, nor codes that are Spanish words ("por", "fin", "dan").
_TITLE_LANGUAGES = {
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
_BY_TITLE = {word: key for key, words in _TITLE_LANGUAGES.items() for word in words}
_WORDS = re.compile(r"[^\W\d_]+")
# A track for the deaf, by its title
_IMPAIRED = {"sdh", "cc", "hoh", "sordos"}


def language_of(stream):
    """A stream's language as a key of kodyfin.tracks.LANGUAGES, or None: by its code (Jellyfin's
    Language, Kodi's language), else by what its title says (Title, or Kodi's name)."""
    stream = stream or {}
    key = track_names.language_key(stream.get("Language") or stream.get("language"))
    if key:
        return key
    for word in _WORDS.findall((stream.get("Title") or stream.get("name") or "").lower()):
        if word in _BY_TITLE:
            return _BY_TITLE[word]
    return None


def _is_text(stream):
    codec = (stream.get("Codec") or "").lower()
    if codec in IMAGE_CODECS:
        return False
    if stream.get("IsTextSubtitleStream") is not None:
        return bool(stream.get("IsTextSubtitleStream"))
    return codec in TEXT_CODECS


def track_of(stream):
    """A Track of one of Jellyfin's subtitle MediaStreams."""
    title = (stream.get("Title") or "").strip()
    words = {word.lower() for word in _WORDS.findall(title)}
    return Track(index=stream.get("Index"), language=language_of(stream), codec=(stream.get("Codec") or "").lower(),
                 title=title, forced=track_names.is_forced({"isforced": stream.get("IsForced"), "name": title}),
                 impaired=bool(stream.get("IsHearingImpaired")) or bool(words & _IMPAIRED),
                 external=bool(stream.get("IsExternal")), default=bool(stream.get("IsDefault")), text=_is_text(stream))


def media_source(item, source_id=None):
    """The media source that plays (JellyCon's now_playing names it, source_id), else the item's
    first; one built from the item's own streams when it lists no sources (the source's id is then
    the item's, as the server has it for one file)."""
    sources = (item or {}).get("MediaSources") or []
    for source in sources:
        if source_id and source.get("Id") == source_id:
            return source
    if sources:
        return sources[0]
    return {"Id": (item or {}).get("Id"), "MediaStreams": (item or {}).get("MediaStreams") or []}


def tracks(source):
    """Every subtitle track of a media source, text and image, in the server's order."""
    return [track_of(stream) for stream in (source or {}).get("MediaStreams") or []
            if stream.get("Type") == "Subtitle" and stream.get("Index") is not None]


def text_tracks(source):
    return [track for track in tracks(source) if track.text]


def pick(found, languages, forced=False):
    """The text track to read in the first of `languages` (keys of kodyfin.tracks.LANGUAGES; None
    names a track whose language is unknown) that has one: full tracks (not forced, unless forced),
    the plain one before one for the deaf, the file's default first among equals. None if none."""
    for language in languages:
        fitting = [track for track in found if track.text and track.language == language
                   and track.forced == bool(forced)]
        if fitting:
            fitting.sort(key=lambda track: (track.impaired, not track.default))
            return fitting[0]
    return None


def fetch_format(track):
    """How to ask the server for a track: ASS and SSA as they are (signs and karaoke are told
    apart by their styles), the rest converted to SRT."""
    return "ass" if track.codec in ("ass", "ssa") else "srt"


# ----- parsing ------------------------------------------------------------------------

_TIME = r"(?:(\d+):)?(\d{1,2}):(\d{1,2})(?:[,.](\d{1,3}))?"
_TIMING = re.compile(r"^\s*" + _TIME + r"\s*-->\s*" + _TIME)
_ASS_TIME = re.compile(r"^\s*(\d+):(\d{1,2}):(\d{1,2})(?:[.,](\d{1,3}))?\s*$")
_TAGS = re.compile(r"<[^>]*>")
_OVERRIDES = re.compile(r"\{[^}]*\}")
_SPACES = re.compile(r"[ \t\u00a0\u2000-\u200b\u202f]+")
_INVISIBLE = re.compile(r"[\u200e\u200f\u202a-\u202e\u2066-\u2069\ufeff]")


def _milliseconds(hours, minutes, seconds, fraction):
    fraction = (fraction or "0").ljust(3, "0")[:3]
    return ((int(hours or 0) * 60 + int(minutes)) * 60 + int(seconds)) * 1000 + int(fraction)


def clean(text, ass=False):
    """A subtitle's text as plain lines: tags ({\\an8}, <i>, <font>, <c.yellow>, <00:01.000>) and
    entities gone, \\N a new line, spaces evened, empty lines dropped."""
    text = text.replace("\\N", "\n").replace("\\h", " ")
    text = text.replace("\\n", " " if ass else "\n")
    text = _OVERRIDES.sub("", text)
    if not ass:
        text = html.unescape(_TAGS.sub("", text))
    text = _INVISIBLE.sub("", text)
    lines = (_SPACES.sub(" ", line).strip() for line in text.replace("\r", "").split("\n"))
    return "\n".join(line for line in lines if line)


def _tidy(found):
    """Cues in order, empty ones out, and the same text twice at once (an ASS track's layers, a
    WebVTT cue split in two) made one."""
    found = sorted((cue for cue in found if cue[2] and cue[1] > cue[0]), key=lambda cue: (cue[0], cue[1]))
    kept = []
    for start, end, text in found:
        same = next((k for k in range(len(kept) - 1, max(-1, len(kept) - 4), -1)
                     if kept[k][2] == text and start <= kept[k][1]), None)
        if same is not None:
            kept[same] = (kept[same][0], max(kept[same][1], end), text)
            continue
        kept.append((start, end, text))
    return [Cue(start / 1000.0, end / 1000.0, text) for start, end, text in kept]


_VTT_BLOCK = re.compile(r"^(WEBVTT|NOTE|STYLE|REGION)(\s|$)")


def parse_srt(text):
    """SRT or WebVTT: each timing line ("00:01:02,500 --> 00:01:04,000", WebVTT's with dots, its
    hours optional, its cue settings after) and the lines under it, until the next timing line.
    The line just above a timing line is that cue's name, not text, when it is a number (SRT's,
    blank lines missing or not) or a block of its own (a WebVTT cue's id). WebVTT's header and its
    NOTE, STYLE and REGION blocks are left out."""
    found = []
    current = None  # [start, end, lines]
    block = []  # the lines since the last blank line, or the last timing line
    after_blank = False  # whether that was a blank line
    skipping = False
    for line in text.replace("\r\n", "\n").replace("\r", "\n").split("\n"):
        stripped = line.strip()
        match = _TIMING.match(stripped)
        if match:
            if current is not None:
                named = block and current[2] and current[2][-1] == block[-1]
                if named and (block[-1].isdigit() or (after_blank and len(block) == 1)):
                    current[2].pop()
                found.append(current)
            numbers = match.groups()
            current = [_milliseconds(*numbers[:4]), _milliseconds(*numbers[4:]), []]
            block, after_blank, skipping = [], False, False
            continue
        if not stripped:
            block, after_blank, skipping = [], True, False
            continue
        if not block and _VTT_BLOCK.match(stripped):
            skipping = True
        block.append(stripped)
        if current is not None and not skipping:
            current[2].append(stripped)
    if current is not None:
        found.append(current)
    return _tidy((start, end, clean("\n".join(lines))) for start, end, lines in found)


# ASS styles of what is not dialogue: signs, typesetting, karaoke, song titles, credits
_SIGN_STYLES = re.compile(r"sign|typeset|^ts\b|\bts$|note|karaoke|\bkara|romaji|kanji|lyric|song|insert|credit|"
                          r"staff|logo|eyecatch|^op\b|^ed\b|^op[\W_\d]|^ed[\W_\d]|\btitle", re.I)
_DRAWING = re.compile(r"\\p[1-9]")
_KARAOKE = re.compile(r"\\[kK][fo]?\d")
_PLACED = re.compile(r"\\(?:pos|move)\s*\(")


def parse_ass(text):
    """ASS or SSA: the Dialogue lines of [Events] by its Format line, without what is not said:
    Comment lines, drawings (\\p1), karaoke (\\k), lines with an Effect, lines in styles named
    as signs, songs or credits, and lines placed on the picture (\\pos, \\move) in any style but
    the one most lines use (dialogue)."""
    events = False
    fields = None
    rows = []
    for raw in text.replace("\r\n", "\n").replace("\r", "\n").split("\n"):
        line = raw.strip()
        if line.startswith("["):
            events = line.lower() == "[events]"
            continue
        if not events:
            continue
        if line.lower().startswith("format:"):
            fields = [name.strip().lower() for name in line.split(":", 1)[1].split(",")]
            continue
        if not line.lower().startswith("dialogue:"):
            continue
        names = fields or ["layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text"]
        values = line.split(":", 1)[1].split(",", len(names) - 1)
        if len(values) < len(names):
            continue
        rows.append(dict(zip(names, (value if name == "text" else value.strip() for name, value in zip(names, values)))))
    counts = {}
    for row in rows:
        counts[row.get("style", "")] = counts.get(row.get("style", ""), 0) + 1
    main = max(counts, key=counts.get) if counts else ""
    found = []
    for row in rows:
        start, end = _ASS_TIME.match(row.get("start", "")), _ASS_TIME.match(row.get("end", ""))
        body = row.get("text", "")
        style = row.get("style", "")
        if not start or not end or row.get("effect"):
            continue
        if _DRAWING.search(body) or _KARAOKE.search(body):
            continue
        if style != main and (_SIGN_STYLES.search(style) or _PLACED.search(body)):
            continue
        found.append((_milliseconds(*start.groups()), _milliseconds(*end.groups()), clean(body, ass=True)))
    return _tidy(found)


def sniff(text):
    """'ass', 'vtt' or 'srt': what the text is."""
    head = text.lstrip("\ufeff \t\r\n")[:2000]
    if head.startswith("[Script Info]") or re.search(r"^\[Events\]", head, re.M) or "\nDialogue:" in head:
        return "ass"
    if head.startswith("WEBVTT"):
        return "vtt"
    return "srt"


def parse(text, fmt=None):
    """The cues of a subtitle text (fmt: 'srt', 'vtt' or 'ass'/'ssa'; None: seen from the text)."""
    fmt = (fmt or sniff(text)).lower()
    if fmt in ("ass", "ssa"):
        return parse_ass(text)
    return parse_srt(text)


def decode(data):
    """A subtitle file's bytes as text: UTF-8 (the server's), UTF-16 with its mark, else Windows'
    Western codepage, as older files were written."""
    if data.startswith(b"\xff\xfe") or data.startswith(b"\xfe\xff"):
        return data.decode("utf-16")
    try:
        return data.decode("utf-8-sig")
    except UnicodeDecodeError:
        return data.decode("cp1252", errors="replace")


# ----- reading ---------------------------------------------------------------------------

def index_at(cues, position):
    """The index of the first cue that ends after position (seconds): the one on screen, or the
    next to come; len(cues) past the last."""
    ends = [cue.end for cue in cues]
    return bisect_right(ends, position)


def at(cues, position):
    """The cue on screen at position, or None."""
    index = index_at(cues, position)
    if index < len(cues) and cues[index].start <= position:
        return cues[index]
    return None


def between(cues, start, end):
    """The cues on screen at some moment from start to end (seconds)."""
    return [cue for cue in cues if cue.end > start and cue.start < end]


_SOUND = re.compile(r"^\s*(?:\[[^\]]*\]|\([^)]*\)|[♪♫#].*)\s*$")


def is_sound(text):
    """A cue that only names a sound or music, as tracks for the deaf do ("[Gaviotas]", "(Risas)",
    "♪ ... ♪"); "[Ana] ¿Vienes?" is said."""
    lines = [line for line in (text or "").split("\n") if line.strip()]
    return bool(lines) and all(_SOUND.match(line) for line in lines)


# ----- what the text is written in -------------------------------------------------------

# Words common in one language and rare in the others it is mistaken for: enough to tell Spanish
# from its neighbours and English, for tracks whose code and title say nothing
_STOPWORDS = {
    "spanish": "que de no el la y a en lo los las un una por qué es se con para pero yo eso está esto muy ya "
               "sí aquí ahora tengo vamos bien hay nada usted también cómo dónde porque señor gracias quiero "
               "puedo estoy eres soy sé bueno siempre nunca algo todo del al le me te mi tu su",
    "english": "the you i to and it of that is what this we don't i'm it's your have be are know for on do "
               "not with he was can just get all my me so there here right well oh yeah go come like want "
               "now out up if think she they but him her will about how who why where got good",
    "catalan": "que de no el la i en els les un una per és amb això aquí ara tinc molt doncs perquè gràcies "
               "senyor vull puc estic ets sóc també com on res tot del al em et meu teu seu som són",
    "galician": "que de non o a e en os as un unha por é con para pero eu iso isto moi xa si aquí agora teño "
                "imos ben hai nada vostede tamén como onde porque señor grazas quero podo estou es son sei "
                "bo sempre nunca algo todo do da ao me te meu",
    "portuguese": "que de não o a e em os as um uma por é com para mas eu isso isto muito já sim aqui agora "
                  "tenho vamos bem há nada você também como onde porque senhor obrigado quero posso estou "
                  "sou sei bom sempre nunca algo tudo do da ao me te meu",
    "french": "que de ne pas le la et en les un une pour est c'est avec mais je ça ici maintenant très oui "
              "non bien rien vous aussi comment où parce merci veux peux suis es sais bon toujours jamais "
              "quelque tout du au me te mon ton son",
    "italian": "che di non il la e in lo gli le un una per è con ma io questo qui adesso molto già sì bene "
               "niente lei anche come dove perché signore grazie voglio posso sono sei so buono sempre mai "
               "qualcosa tutto del al mi ti mio tuo suo",
    "german": "der die das und ist nicht ich du er sie es wir ihr was wie wo warum ein eine zu mit auf für "
              "aber ja nein hier jetzt sehr gut nichts auch danke bin bist kann will weiß immer nie etwas "
              "alles mein dein sein",
    "basque": "eta da ez bai zer hau hori ni zu gu bat dago egin naiz zara duzu nire zure baina orain hemen "
              "oso ondo ezer eskerrik asko nahi dut daki beti inoiz",
}
_STOPSETS = {language: set(words.split()) for language, words in _STOPWORDS.items()}
_TOKENS = re.compile(r"[^\W\d_]+(?:'[^\W\d_]+)?")


def detect_language(cues, sample=400):
    """The language the cues read in, a key of kodyfin.tracks.LANGUAGES, or None when no language
    stands out (too little text, or one this does not know: Japanese, Korean...)."""
    words = []
    for cue in cues[:sample]:
        words.extend(token.lower() for token in _TOKENS.findall(cue.text))
    if len(words) < 30:
        return None
    scores = sorted(((sum(word in stopset for word in words) / float(len(words)), language)
                     for language, stopset in _STOPSETS.items()), reverse=True)
    (best, language), (second, _) = scores[0], scores[1]
    if best < 0.15 or best < second * 1.25:
        return None
    return language


# ----- kept on the device ---------------------------------------------------------------

class Store(object):
    """A track's cues kept on the device, one file a track in folder (the plugin's profile,
    FOLDER), the newest KEEP kept: fetched once from the server, read here afterwards. clock: for
    tests."""

    def __init__(self, folder, keep=KEEP, clock=None):
        self.folder = folder
        self.keep = keep
        self.clock = clock or time.time

    def path(self, item_id, source_id, index):
        return os.path.join(self.folder, "{}_{}_{}.json".format(item_id, source_id, index))

    def get(self, item_id, source_id, index):
        """The kept Subtitles of a track, or None."""
        try:
            with open(self.path(item_id, source_id, index), encoding="utf-8") as stored:
                record = json.load(stored)
        except (OSError, ValueError):
            return None
        if not isinstance(record, dict) or record.get("version") != VERSION:
            return None
        if self.clock() - (record.get("saved") or 0) > MAX_AGE:
            return None
        try:
            cues = [Cue(start / 1000.0, end / 1000.0, text) for start, end, text in record.get("cues") or []]
        except (TypeError, ValueError):
            return None
        return Subtitles(item_id, source_id, index, record.get("language"), cues)

    def put(self, found, fmt=""):
        record = {"version": VERSION, "saved": int(self.clock()), "format": fmt, "language": found.language,
                  "cues": [[int(round(cue.start * 1000)), int(round(cue.end * 1000)), cue.text] for cue in found.cues]}
        path = self.path(found.item, found.source, found.index)
        try:
            os.makedirs(self.folder, exist_ok=True)
            with open(path + ".tmp", "w", encoding="utf-8") as stored:
                json.dump(record, stored, ensure_ascii=False, separators=(",", ":"))
            os.replace(path + ".tmp", path)
        except OSError:
            return
        self.prune()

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
            try:
                os.remove(os.path.join(self.folder, name))
            except OSError:
                pass

    def fetch(self, client, item_id, source_id, track, timeout=FETCH_TIMEOUT):
        """A track's Subtitles: kept ones, else from the server (client: kodyfin.jellyfin.Client),
        then kept. SubtitleError when there are none."""
        if not track.text:
            raise SubtitleError(IMAGE, "track {} is an image track ({})".format(track.index, track.codec or "?"))
        kept = self.get(item_id, source_id, track.index)
        if kept is not None:
            return kept
        fmt = fetch_format(track)
        try:
            data = client.subtitle(item_id, source_id, track.index, fmt, timeout=timeout)
        except JellyfinError as error:
            raise SubtitleError(SERVER, str(error)) from error
        cues = parse(decode(data), fmt)
        if not cues:
            raise SubtitleError(EMPTY, "track {}: no cues in {} bytes".format(track.index, len(data)))
        found = Subtitles(item_id, source_id, track.index, track.language or detect_language(cues), cues)
        self.put(found, fmt)
        return found


def best(client, store, item, source_id, languages, forced=False):
    """The Subtitles of the playing source's text track in the first of `languages` it has (see
    pick), fetched or kept; None when it has none, or the server gave none."""
    source = media_source(item, source_id)
    track = pick(text_tracks(source), languages, forced)
    if not track:
        return None
    try:
        return store.fetch(client, (item or {}).get("Id"), source.get("Id"), track)
    except SubtitleError:
        return None
