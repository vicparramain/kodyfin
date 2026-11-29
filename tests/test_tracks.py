from kodyfin import tracks


def spanish_words():
    words = tracks.Words({"spanish": "Español", "english": "Inglés", "french": "Francés"})
    words.off = "Desactivados"
    words.full = "completos"
    words.forced_only = "solo forzados"
    words.forced = "forzados"
    words.deaf = "para sordos"
    words.description = "audiodescripción"
    words.original = "original"
    words.track = "Pista {number}"
    return words


def audio(index, language, channels, codec, name="", impaired=False, original=False):
    return {"index": index, "language": language, "channels": channels, "codec": codec, "name": name,
            "isimpaired": impaired, "isoriginal": original, "isdefault": index == 0}


def subtitle(index, language, forced=False, impaired=False, name=""):
    return {"index": index, "language": language, "name": name, "isforced": forced, "isimpaired": impaired}


def test_language_codes():
    assert tracks.language_key("spa") == "spanish"
    assert tracks.language_key("es") == "spanish"
    assert tracks.language_key("es-ES") == "spanish"
    assert tracks.language_key("ger") == tracks.language_key("deu") == "german"
    assert tracks.language_key("und") is None
    assert tracks.language_key("") is None
    assert tracks.language_key(None) is None
    codes = [code for codes in tracks.LANGUAGES.values() for code in codes]
    assert len(codes) == len(set(codes))


def test_channels_and_codecs():
    words = spanish_words()
    assert tracks.channels_text(6, words) == "5.1"
    assert tracks.channels_text(2, words) == "2.0"
    assert tracks.channels_text(8, words) == "7.1"
    assert tracks.channels_text(1, words) == "mono"
    assert tracks.channels_text(0, words) == ""
    assert tracks.channels_text(12, words) == "12 ch"
    assert tracks.codec_text("eac3") == "E-AC3"
    assert tracks.codec_text("dca") == "DTS"
    assert tracks.codec_text("pcm_s24le") == "PCM"
    assert tracks.codec_text("weird") == "WEIRD"
    assert tracks.codec_text(None) == ""


def test_pill_values_as_in_mockup_07():
    words = spanish_words()
    assert tracks.audio_value(audio(0, "spa", 6, "eac3"), words) == "Español 5.1"
    assert tracks.audio_value(None, words) == ""
    assert tracks.subtitle_value(subtitle(1, "spa"), True, words) == "Español"
    assert tracks.subtitle_value(subtitle(2, "spa", forced=True), True, words) == "Español forzados"
    assert tracks.subtitle_value(subtitle(1, "spa"), False, words) == "Desactivados"
    assert tracks.subtitle_value(None, True, words) == "Desactivados"


def test_rows_as_in_mockup_09():
    words = spanish_words()
    assert tracks.audio_row(audio(0, "spa", 6, "eac3"), words) == ("Español", "5.1 · E-AC3")
    assert tracks.audio_row(audio(2, "eng", 2, "aac", impaired=True), words) == ("Inglés", "audiodescripción · 2.0")
    assert tracks.subtitle_row(subtitle(1, "spa"), words) == ("Español", "completos")
    assert tracks.subtitle_row(subtitle(2, "spa", forced=True), words) == ("Español", "solo forzados")
    assert tracks.subtitle_row(subtitle(3, "eng", impaired=True), words) == ("Inglés", "para sordos")


def test_unknown_languages_and_own_titles():
    words = spanish_words()
    # Two Spanish tracks: their own titles tell them apart
    assert tracks.audio_row(audio(0, "spa", 6, "ac3", name="Castellano"), words) == ("Español", "Castellano · 5.1 · AC3")
    assert tracks.audio_row(audio(1, "spa", 2, "aac", name="Latino"), words) == ("Español", "Latino · 2.0 · AAC")
    # A title that only repeats the language adds nothing
    assert tracks.audio_row(audio(0, "eng", 6, "ac3", name="English"), words) == ("Inglés", "5.1 · AC3")
    assert tracks.audio_row(audio(0, "fre", 6, "ac3", original=True), words) == ("Francés", "original · 5.1 · AC3")
    # No language we know: its own title, else its number
    assert tracks.audio_value(audio(0, "und", 2, "aac", name="Director"), words) == "Director 2.0"
    assert tracks.audio_value(audio(3, "", 2, "aac"), words) == "Pista 4 2.0"
    assert tracks.subtitle_value(subtitle(0, "swa"), True, words) == "Pista 1"


def test_panel_rows_as_in_mockup_09():
    words = spanish_words()
    streams = [audio(0, "spa", 6, "eac3"), audio(1, "eng", 6, "eac3"), audio(2, "eng", 2, "aac", impaired=True)]
    rows = tracks.audio_rows(streams, streams[0], words)
    assert [(r.label, r.detail, r.on, r.index) for r in rows] == [
        ("Español", "5.1 · E-AC3", True, 0), ("Inglés", "5.1 · E-AC3", False, 1),
        ("Inglés", "audiodescripción · 2.0", False, 2)]
    subs = [subtitle(0, "spa"), subtitle(1, "spa", forced=True), subtitle(2, "eng")]
    rows = tracks.subtitle_rows(subs, subs[0], True, words)
    assert [(r.label, r.detail, r.on, r.index) for r in rows] == [
        ("Desactivados", "", False, None), ("Español", "completos", True, 0),
        ("Español", "solo forzados", False, 1), ("Inglés", "completos", False, 2)]


def test_panel_rows_when_off_or_empty():
    words = spanish_words()
    rows = tracks.subtitle_rows([subtitle(0, "spa")], {"index": 0}, False, words)
    assert [r.on for r in rows] == [True, False]
    assert [(r.label, r.on) for r in tracks.subtitle_rows(None, None, True, words)] == [("Desactivados", True)]
    assert tracks.audio_rows([], None, words) == []
    many = [audio(k, "spa", 2, "aac") for k in range(20)]
    assert len(tracks.audio_rows(many, many[0], words)) == tracks.AUDIO_ROWS
    assert len(tracks.subtitle_rows([subtitle(k, "spa") for k in range(30)], None, True, words)) == tracks.SUBTITLE_ROWS


def test_titles_that_repeat_the_row_add_nothing():
    words = spanish_words()
    # As one of the server's files names its tracks
    assert tracks.audio_row(audio(0, "es", 6, "ac3", name="Castellano AC3 5.1"), words) == ("Español", "Castellano · 5.1 · AC3")
    assert tracks.audio_row(audio(1, "en", 6, "eac3", name="Inglés EAC3 5.1"), words) == ("Inglés", "5.1 · E-AC3")
    assert tracks.subtitle_row(subtitle(0, "es", forced=True, name="Forzados ASS"), words) == ("Español", "solo forzados · ASS")
    assert tracks.subtitle_row(subtitle(1, "es", forced=True, name="Forzados SRT"), words) == ("Español", "solo forzados · SRT")
    assert tracks.subtitle_row(subtitle(2, "es", name="Completos ASS"), words) == ("Español", "completos · ASS")
    assert tracks.subtitle_row(subtitle(4, "en", forced=True, name="English [Forced]"), words) == ("Inglés", "solo forzados")
    assert tracks.audio_row(audio(2, "en", 2, "aac", name="Director's Commentary (2.0)"), words) == (
        "Inglés", "Director's Commentary · 2.0 · AAC")


def test_one_row_in_use_even_between_writes():
    """Subtitles off, then Español picked: the old 'on' empties before the new one is set."""
    words = spanish_words()
    subs = [subtitle(0, "es", forced=True), subtitle(1, "es")]
    before = tracks.panel_properties("s", tracks.subtitle_rows(subs, None, False, words), 0, tracks.SUBTITLE_ROWS)
    after = tracks.panel_properties("s", tracks.subtitle_rows(subs, subs[1], True, words), 0, tracks.SUBTITLE_ROWS)
    state = dict(before)
    assert [key for key, value in state.items() if key.endswith(".on") and value] == ["s0.on"]
    for key, value in after:  # as the service writes them, one at a time
        state[key] = value
        assert len([k for k, v in state.items() if k.endswith(".on") and v]) <= 1
    assert [key for key, value in state.items() if key.endswith(".on") and value] == ["s2.on"]
    assert state["son"] == "2" and state["scount"] == "3" and state["s3"] == ""


def test_no_audio_row_in_use_names_no_position():
    words = spanish_words()
    streams = [audio(0, "spa", 6, "eac3"), audio(1, "eng", 2, "aac")]
    values = dict(tracks.panel_properties("a", tracks.audio_rows(streams, None, words), 1, tracks.AUDIO_ROWS))
    assert values["aon"] == "" and values["acount"] == "2" and values["a1"] == "Español" and values["a3"] == ""
    values = dict(tracks.panel_properties("a", tracks.audio_rows(streams, streams[1], words), 1, tracks.AUDIO_ROWS))
    assert values["aon"] == "1" and values["a2.on"] == "1"
