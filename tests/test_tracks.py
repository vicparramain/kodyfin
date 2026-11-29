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
