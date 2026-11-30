"""kodyfin.subtitletext: a title's text subtitles as timed cues. Invented samples, shaped as the
server gives them (SRT and WebVTT as it converts them, ASS as fansub releases write it)."""

import os

import pytest

from kodyfin import subtitletext as st
from kodyfin.jellyfin import JellyfinError

SRT = """﻿1
00:00:24,441 --> 00:00:26,943
[Gaviotas graznando]

2
00:02:38,909 --> 00:02:41,035
<i>What are you doing</i>
{\\an8}up there?

3
00:02:41,119 --> 00:02:42,829
I'm <font color="#ffff00">fed up</font> &amp; tired.
4
00:02:42,913 --> 00:02:44,664
42


5
00:02:45,374 --> 00:02:47,250
- Who's there?
- Only me.
"""

VTT = """WEBVTT
Kind: captions

NOTE invented for the tests,
two lines long

STYLE
::cue { color: yellow }

intro-1
00:01.000 --> 00:04.000 align:start position:10%
<v Ana>Hello <c.yellow>there</c></v>

00:00:04.000 --> 00:00:05.500
Same line
00:00:05.500 --> 00:00:07.000
Same line

00:08.250 --> 00:09.000
Tom &lt;3 Jerry&nbsp;now<00:08.500> later
"""

ASS = """[Script Info]
ScriptType: v4.00+
PlayResX: 1920

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Main,Arial,60,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,2,10,10,40,1
Style: Signs,Arial,40,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,8,10,10,40,1
Style: OP_Romaji,Arial,40,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,8,10,10,40,1
Style: Flashback,Arial,60,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,1,0,0,100,100,0,0,1,2,0,2,10,10,40,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
Comment: 0,0:00:00.00,0:00:05.00,Main,,0,0,0,,This is a comment
Dialogue: 0,0:00:01.50,0:00:04.00,Main,Ana,0,0,0,,{\\i1}Where are you going,{\\i0}\\Nat this hour?
Dialogue: 1,0:00:01.50,0:00:04.00,Main,Ana,0,0,0,,{\\i1}Where are you going,{\\i0}\\Nat this hour?
Dialogue: 0,0:00:02.00,0:00:06.00,Signs,,0,0,0,,{\\pos(960,100)}TOKYO STATION
Dialogue: 0,0:00:03.00,0:00:05.00,Main,,0,0,0,,{\\p1}m 0 0 l 100 0 100 100 0 100{\\p0}
Dialogue: 0,0:00:05.00,0:00:09.00,OP_Romaji,,0,0,0,,{\\k20}ko{\\k30}ko{\\k25}ro
Dialogue: 0,0:00:06.00,0:00:08.00,Main,,0,0,0,fx,Karaoke template
Dialogue: 0,0:00:10.00,0:00:12.25,Flashback,Ben,0,0,0,,I remember,\\hall of it.
Dialogue: 0,0:00:12.00,0:00:14.00,Main,Ben,0,0,0,,{\\an8\\pos(960,50)}Up here, a line placed\\non purpose.
Dialogue: 0,0:00:15.00,0:00:16.00,Flashback,,0,0,0,,{\\pos(100,100)}a placed sign in another style
"""


def test_srt_cues_keep_time_lines_and_drop_tags():
    cues = st.parse(SRT)
    assert [cue.text for cue in cues] == [
        "[Gaviotas graznando]", "What are you doing\nup there?", "I'm fed up & tired.", "42",
        "- Who's there?\n- Only me."]
    assert cues[0] == st.Cue(24.441, 26.943, "[Gaviotas graznando]")
    assert cues[1].start == pytest.approx(158.909) and cues[1].end == pytest.approx(161.035)


def test_srt_without_blank_lines_and_with_crlf():
    text = "1\r\n00:00:01,000 --> 00:00:02,000\r\nOne\r\n2\r\n00:00:03,000 --> 00:00:04,500\r\nTwo\r\nlines\r\n"
    assert [cue.text for cue in st.parse(text)] == ["One", "Two\nlines"]


def test_vtt_header_notes_ids_settings_and_entities():
    cues = st.parse(VTT)
    assert st.sniff(VTT) == "vtt"
    assert [cue.text for cue in cues] == ["Hello there", "Same line", "Tom <3 Jerry now later"]
    assert cues[0].start == 1.0 and cues[0].end == 4.0
    # The same text split in two cues that touch is one
    assert (cues[1].start, cues[1].end) == (4.0, 7.0)
    assert cues[2].start == 8.25


def test_ass_keeps_dialogue_only():
    cues = st.parse(ASS)
    assert st.sniff(ASS) == "ass"
    assert [cue.text for cue in cues] == [
        "Where are you going,\nat this hour?",  # its second layer is the same line
        "I remember, all of it.",  # another dialogue style, \h a space
        "Up here, a line placed on purpose.",  # placed, but in the dialogue's own style; \n a space
    ]
    assert (cues[0].start, cues[0].end) == (1.5, 4.0)
    assert cues[1].end == 12.25


def test_ass_without_format_line_uses_the_usual_fields():
    text = "[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hi, you.\n"
    assert st.parse(text, "ass") == [st.Cue(1.0, 2.0, "Hi, you.")]


def test_decode_utf8_utf16_and_western():
    assert st.decode("¿Qué?".encode("utf-8")) == "¿Qué?"
    assert st.decode("﻿¿Qué?".encode("utf-8")) == "¿Qué?"
    assert st.decode("¿Qué?".encode("utf-16")) == "¿Qué?"
    assert st.decode("¿Qué?".encode("cp1252")) == "¿Qué?"


def test_reading_by_time():
    cues = [st.Cue(1.0, 2.0, "a"), st.Cue(3.0, 4.0, "b"), st.Cue(5.0, 6.0, "c")]
    assert st.at(cues, 1.5).text == "a"
    assert st.at(cues, 2.5) is None
    assert st.index_at(cues, 2.5) == 1
    assert st.index_at(cues, 9) == 3
    assert [cue.text for cue in st.between(cues, 1.9, 5.0)] == ["a", "b"]


def test_sounds():
    assert st.is_sound("[Gaviotas graznando]")
    assert st.is_sound("♪ La la la ♪\n(Risas)")
    assert not st.is_sound("[Ana] ¿Vienes?\nYa voy.")
    assert not st.is_sound("¿Vienes?")


ENGLISH = ("What are you doing here? I don't know what you want. It's not that I'm afraid, "
           "but you have to go now. Where is he? Come with me, we can get there if we go right now.")
SPANISH = ("¿Qué haces aquí? No sé lo que quieres. No es que tenga miedo, pero tienes que irte ya. "
           "¿Dónde está? Ven conmigo, vamos, que todavía podemos llegar si nos vamos ahora mismo.")
CATALAN = ("Què fas aquí? No sé què vols. No és que tingui por, però has de marxar ara. On és? "
           "Vine amb mi, som-hi, que encara hi podem arribar si marxem ara mateix, doncs.")
GALICIAN = ("Que fas aquí? Non sei o que queres. Non é que teña medo, pero tes que marchar xa. Onde está? "
            "Ven comigo, imos, que aínda podemos chegar se marchamos agora mesmo.")


def _cues(text, times=4):
    return [st.Cue(float(i), i + 0.5, text) for i in range(times)]


def test_detect_language():
    assert st.detect_language(_cues(ENGLISH)) == "english"
    assert st.detect_language(_cues(SPANISH)) == "spanish"
    assert st.detect_language(_cues(CATALAN)) == "catalan"
    assert st.detect_language(_cues(GALICIAN)) == "galician"
    assert st.detect_language(_cues("おはよう、元気ですか")) is None
    assert st.detect_language([st.Cue(0, 1, "Hi there")]) is None  # too little to tell


SOURCE = {"Id": "s1", "MediaStreams": [
    {"Type": "Video", "Index": 0, "Codec": "h264"},
    {"Type": "Audio", "Index": 1, "Codec": "aac", "Language": "jpn"},
    {"Type": "Subtitle", "Index": 2, "Codec": "PGSSUB", "Language": "spa", "IsTextSubtitleStream": False},
    {"Type": "Subtitle", "Index": 3, "Codec": "subrip", "Language": None, "Title": "Forzados Castellano",
     "IsTextSubtitleStream": True},
    {"Type": "Subtitle", "Index": 4, "Codec": "subrip", "Language": None, "Title": "2.[Eng SDH].srt",
     "IsTextSubtitleStream": True},
    {"Type": "Subtitle", "Index": 5, "Codec": "ass", "Language": "eng", "Title": "Styled subs (ASS)",
     "IsTextSubtitleStream": True, "IsDefault": True},
    {"Type": "Subtitle", "Index": 6, "Codec": "subrip", "Language": None, "Title": "Juego de tronos - La",
     "IsTextSubtitleStream": True, "IsExternal": True},
]}


def test_tracks_and_their_languages():
    found = st.tracks(SOURCE)
    assert [track.index for track in found] == [2, 3, 4, 5, 6]
    image, forced, deaf, styled, unknown = found
    assert not image.text and image.language == "spanish"
    assert forced.forced and forced.language == "spanish"
    assert deaf.impaired and deaf.language == "english" and not deaf.forced
    assert styled.language == "english" and styled.codec == "ass" and styled.default
    # Two-letter words in a title ("de", "la") name no language
    assert unknown.language is None and unknown.external
    assert [track.index for track in st.text_tracks(SOURCE)] == [3, 4, 5, 6]


def test_pick_full_plain_default_first():
    found = st.tracks(SOURCE)
    assert st.pick(found, ["spanish"]) is None  # only an image track and a forced one
    assert st.pick(found, ["spanish"], forced=True).index == 3
    assert st.pick(found, ["spanish", "english"]).index == 5  # the plain one before the one for the deaf
    assert st.pick(found, ["french", None]).index == 6
    assert st.fetch_format(found[3]) == "ass" and st.fetch_format(found[2]) == "srt"


def test_language_of_kodi_streams_and_codes():
    assert st.language_of({"language": "spa", "name": "anything"}) == "spanish"
    assert st.language_of({"language": "", "name": "español"}) == "spanish"
    assert st.language_of({"language": "und", "name": "Inglés completos"}) == "english"
    assert st.language_of({"Language": None, "Title": "Subtítulos por Fulano"}) is None


def test_media_source_by_id_else_first_else_the_item():
    item = {"Id": "i1", "MediaSources": [{"Id": "a"}, {"Id": "b"}]}
    assert st.media_source(item, "b")["Id"] == "b"
    assert st.media_source(item, "zzz")["Id"] == "a"
    bare = st.media_source({"Id": "i2", "MediaStreams": [{"Type": "Subtitle", "Index": 2}]})
    assert bare["Id"] == "i2" and bare["MediaStreams"]


class FakeServer(object):
    """The server's subtitle route: SRT as it converts a track, ASS as an ASS track is."""

    def __init__(self, data=None, error=None):
        self.data, self.error, self.asked = data, error, []

    def subtitle(self, item_id, source_id, index, fmt="srt", timeout=None):
        self.asked.append((item_id, source_id, index, fmt, timeout))
        if self.error:
            raise self.error
        if self.data is not None:
            return self.data
        return (ASS if fmt == "ass" else SRT).encode("utf-8")


def test_store_fetches_once_and_keeps(tmp_path):
    store = st.Store(str(tmp_path / "subtitles"))
    server = FakeServer()
    track = st.tracks(SOURCE)[2]  # English SDH, an SRT
    found = store.fetch(server, "i1", "s1", track)
    assert found.language == "english" and len(found.cues) == 5
    again = store.fetch(server, "i1", "s1", track)
    assert again.cues == found.cues and again.language == "english"
    assert len(server.asked) == 1
    assert server.asked[0][3] == "srt" and server.asked[0][4] == st.FETCH_TIMEOUT


def test_store_detects_an_unknown_language_and_asks_ass_as_ass(tmp_path):
    store = st.Store(str(tmp_path))
    server = FakeServer(data=("[Events]\n" + "".join(
        "Dialogue: 0,0:00:{:02d}.00,0:00:{:02d}.50,Default,,0,0,0,,{}\n".format(i, i, SPANISH)
        for i in range(5))).encode("utf-8"))
    track = st.Track(7, None, "ass", "", False, False, False, False, True)
    found = store.fetch(server, "i1", "s1", track)
    assert found.language == "spanish"
    assert server.asked[0][3] == "ass"


def test_store_errors(tmp_path):
    store = st.Store(str(tmp_path))
    with pytest.raises(st.SubtitleError) as image:
        store.fetch(FakeServer(), "i1", "s1", st.tracks(SOURCE)[0])
    assert image.value.kind == st.IMAGE
    with pytest.raises(st.SubtitleError) as server:
        store.fetch(FakeServer(error=JellyfinError("GET /Videos: HTTP 500", 500)), "i1", "s1", st.tracks(SOURCE)[2])
    assert server.value.kind == st.SERVER
    with pytest.raises(st.SubtitleError) as empty:
        store.fetch(FakeServer(data=b"nothing here"), "i1", "s1", st.tracks(SOURCE)[2])
    assert empty.value.kind == st.EMPTY


def test_store_ages_and_prunes(tmp_path):
    now = [1000000.0]
    store = st.Store(str(tmp_path), keep=2, clock=lambda: now[0])
    for number in range(3):
        store.put(st.Subtitles("i{}".format(number), "s", 3, "english", [st.Cue(1.0, 2.0, "x")]))
        path = store.path("i{}".format(number), "s", 3)
        os.utime(path, (now[0] + number, now[0] + number))
    store.prune()
    assert sorted(os.listdir(str(tmp_path))) == ["i1_s_3.json", "i2_s_3.json"]
    assert store.get("i2", "s", 3).cues == [st.Cue(1.0, 2.0, "x")]
    now[0] += st.MAX_AGE + 1
    assert store.get("i2", "s", 3) is None


def test_best_reads_the_playing_source(tmp_path):
    item = {"Id": "i1", "MediaSources": [{"Id": "other", "MediaStreams": []}, SOURCE]}
    styled = ("[Events]\n" + "".join("Dialogue: 0,0:00:{:02d}.00,0:00:{:02d}.50,Main,,0,0,0,,Line {}\n".format(k, k, k)
                                     for k in range(25))).encode("utf-8")
    server = TracksServer({5: styled, 4: _srt(25), 6: _srt(25)})
    found = st.best(server, st.Store(str(tmp_path)), item, "s1", ["french", "english"])
    assert found.index == 5 and found.source == "s1" and server.asked == [5]
    assert st.best(server, st.Store(str(tmp_path)), item, "other", ["english"]) is None
    failing = FakeServer(error=JellyfinError("down"))
    assert st.best(failing, st.Store(str(tmp_path / "x")), item, "s1", ["english"]) is None


def _srt(count, every=30.0):
    """An SRT of count cues, one every few seconds."""
    blocks = []
    for k in range(count):
        start = 10.0 + k * every
        blocks.append("{}\n{} --> {}\nLine {}\n".format(k + 1, _stamp(start), _stamp(start + 2), k))
    return "\n".join(blocks).encode("utf-8")


def _stamp(seconds):
    millis = int(seconds * 1000)
    return "{:02d}:{:02d}:{:02d},{:03d}".format(millis // 3600000, millis // 60000 % 60, millis // 1000 % 60,
                                                millis % 1000)


class TracksServer(object):
    """The subtitle route with a body per track index; an error for some."""

    def __init__(self, bodies, errors=None):
        self.bodies, self.errors, self.asked = bodies, errors or {}, []

    def subtitle(self, item_id, source_id, index, fmt="srt", timeout=None):
        self.asked.append(index)
        if index in self.errors:
            raise self.errors[index]
        return self.bodies[index]


# As a copy of Smile on the server: Spanish 3, the default, only the signs (11 cues), Spanish 4 the
# full one, English 5; 117 minutes, so a full track has at least 176 cues
SIGNS = {"Id": "smile", "RunTimeTicks": 117 * st.TICKS_PER_MINUTE, "MediaSources": [{"Id": "copy", "MediaStreams": [
    {"Type": "Subtitle", "Index": 3, "Codec": "subrip", "Language": "spa", "IsDefault": True},
    {"Type": "Subtitle", "Index": 4, "Codec": "subrip", "Language": "spa"},
    {"Type": "Subtitle", "Index": 5, "Codec": "subrip", "Language": "eng"},
    {"Type": "Subtitle", "Index": 6, "Codec": "subrip", "Language": "spa", "Title": "Forzados"}]}]}


def test_full_tracks():
    assert st.full([st.Cue(0, 1, "x")] * 20)
    assert not st.full([st.Cue(0, 1, "x")] * 19)
    assert st.minutes_of(SIGNS) == 117
    assert not st.full([st.Cue(0, 1, "x")] * 175, 117) and st.full([st.Cue(0, 1, "x")] * 176, 117)


def test_best_passes_over_a_track_of_signs(tmp_path):
    server = TracksServer({3: _srt(11), 4: _srt(180), 5: _srt(190), 6: _srt(4)})
    store = st.Store(str(tmp_path))
    assert st.pick(st.tracks(SIGNS["MediaSources"][0]), ["spanish"]).index == 3  # the default, unread
    found = st.best(server, store, SIGNS, "copy", ["spanish"])
    assert found.index == 4 and server.asked == [3, 4]
    # Forced tracks are short by nature: taken as they are
    assert st.best(server, store, SIGNS, "copy", ["spanish"], forced=True).index == 6


def test_best_goes_on_to_the_next_language(tmp_path):
    server = TracksServer({3: _srt(11), 4: _srt(12), 5: _srt(190)})
    found = st.best(server, st.Store(str(tmp_path)), SIGNS, "copy", ["spanish", "english"])
    assert found.index == 5 and server.asked == [3, 4, 5]
    with pytest.raises(st.SubtitleError) as thin:
        st.first_full(server, st.Store(str(tmp_path)), SIGNS, "copy", ["spanish"])
    assert thin.value.kind == st.THIN
    assert st.best(server, st.Store(str(tmp_path)), SIGNS, "copy", ["spanish"]) is None


def test_best_skips_a_broken_track_but_stops_when_the_server_does_not_answer(tmp_path):
    broken = TracksServer({4: _srt(180)}, errors={3: JellyfinError("GET /Videos: HTTP 500", 500)})
    assert st.best(broken, st.Store(str(tmp_path / "a")), SIGNS, "copy", ["spanish"]).index == 4
    down = TracksServer({4: _srt(180)}, errors={3: JellyfinError("GET /Videos: timed out")})
    with pytest.raises(st.SubtitleError) as server:
        st.first_full(down, st.Store(str(tmp_path / "b")), SIGNS, "copy", ["spanish"])
    assert server.value.kind == st.SERVER and down.asked == [3]
