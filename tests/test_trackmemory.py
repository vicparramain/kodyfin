from kodyfin import trackmemory, tracks


def audio(index, language, channels=6, codec="eac3", name="", impaired=False, original=False):
    return {"index": index, "language": language, "channels": channels, "codec": codec, "name": name,
            "isimpaired": impaired, "isoriginal": original}


def subtitle(index, language, forced=False, impaired=False, name="", default=False):
    return {"index": index, "language": language, "name": name, "isforced": forced, "isimpaired": impaired,
            "isdefault": default}


def test_the_same_audio_is_found_in_the_next_episode():
    picked = [audio(0, "spa"), audio(1, "eng", original=True)]
    choice = trackmemory.audio_choice(picked[1], picked)
    # The next episode lists them the other way round, and adds a commentary in English
    following = [audio(0, "eng", 2, "aac", name="Commentary"), audio(1, "eng", original=True), audio(2, "spa")]
    assert trackmemory.match_audio(choice, following) == 1
    # ISO 639-1 or -2: the same language
    assert trackmemory.match_audio(choice, [audio(4, "en"), audio(5, "es")]) == 4
    # Not there: Kodi's own choice stays
    assert trackmemory.match_audio(choice, [audio(0, "spa"), audio(1, "fre")]) is None
    assert trackmemory.match_audio(None, following) is None


def test_audio_description_stays_audio_description():
    picked = audio(2, "eng", 2, "aac", impaired=True)
    choice = trackmemory.audio_choice(picked, [audio(0, "spa"), audio(1, "eng"), picked])
    assert trackmemory.match_audio(choice, [audio(0, "eng"), audio(1, "eng", 2, "aac", impaired=True)]) == 1


def test_a_track_with_no_language_is_found_by_its_place():
    picked = [audio(0, "und"), audio(1, "")]
    choice = trackmemory.audio_choice(picked[1], picked)
    assert trackmemory.match_audio(choice, [audio(7, ""), audio(8, "und")]) == 8
    # Another number of tracks: no guess
    assert trackmemory.match_audio(choice, [audio(7, ""), audio(8, ""), audio(9, "")]) is None


def test_subtitles_by_language_and_kind():
    off = trackmemory.subtitle_choice(subtitle(1, "spa"), enabled=False)
    assert trackmemory.match_subtitles(off, [subtitle(0, "spa")]) == (False, None)
    forced = trackmemory.subtitle_choice(subtitle(1, "spa", name="Forzados"), enabled=True)
    assert forced["forced"] is True
    following = [subtitle(0, "spa"), subtitle(1, "spa", forced=True), subtitle(2, "eng")]
    assert trackmemory.match_subtitles(forced, following) == (True, 1)
    full = trackmemory.subtitle_choice(subtitle(3, "eng"), enabled=True)
    assert trackmemory.match_subtitles(full, following) == (True, 2)
    # Only a forced English track in the next one: not what was picked, Kodi's choice stays
    assert trackmemory.match_subtitles(full, [subtitle(0, "eng", forced=True)]) is None
    assert trackmemory.match_subtitles({}, following) is None


def test_the_memory_file(tmp_path):
    path = str(tmp_path / "service" / "series.json")
    memory = trackmemory.Memory(path, keep=2)
    assert memory.get("s1") == {} and memory.remembers("s1")
    memory.update("s1", audio_delay=-0.075, subtitles={"off": True})
    memory.update("s1", subtitle_delay=0.3)
    again = trackmemory.Memory(path)
    entry = again.get("s1")
    assert entry["audio_delay"] == -0.075 and entry["subtitle_delay"] == 0.3 and entry["subtitles"] == {"off": True}
    memory.update("s1", subtitle_delay=None)
    assert "subtitle_delay" not in trackmemory.Memory(path).get("s1")
    memory.forget("s1")
    assert not trackmemory.Memory(path).remembers("s1") and "audio_delay" not in trackmemory.Memory(path).get("s1")
    # Only the newest series stay
    memory.update("s2", audio_delay=0.1)
    memory.update("s3", audio_delay=0.2)
    kept = trackmemory.Memory(path)
    assert kept.get("s1") == {} and kept.get("s2")["audio_delay"] == 0.1 and kept.get("s3")["audio_delay"] == 0.2


def test_a_broken_file_is_an_empty_memory(tmp_path):
    path = tmp_path / "series.json"
    path.write_text("{not json", encoding="utf-8")
    assert trackmemory.Memory(str(path)).get("s1") == {}


def test_subtitles_that_set_themselves():
    full_es, forced_es, sdh_es = subtitle(0, "spa"), subtitle(1, "spa", forced=True), subtitle(2, "spa", impaired=True)
    english = subtitle(3, "eng")
    # English audio: Spanish subtitles, the plain ones before those for the deaf
    assert tracks.auto_subtitles(audio(0, "eng"), [sdh_es, english, full_es, forced_es], "spanish") == (True, 0)
    # Spanish audio: its forced track, by flag or by title, else none
    assert tracks.auto_subtitles(audio(0, "spa"), [full_es, forced_es], "spanish") == (True, 1)
    assert tracks.auto_subtitles(audio(0, "es"), [full_es, subtitle(5, "spa", name="Forzados")], "spanish") == (True, 5)
    assert tracks.auto_subtitles(audio(0, "spa"), [full_es, english], "spanish") == (False, None)
    # Nothing to say: an unknown audio language, or no Spanish track for English audio
    assert tracks.auto_subtitles(audio(0, "und"), [full_es], "spanish") is None
    assert tracks.auto_subtitles(audio(0, "eng"), [english, subtitle(4, "eng", forced=True)], "spanish") is None
    assert tracks.auto_subtitles(audio(0, "eng"), [forced_es], "spanish") is None
    assert tracks.auto_subtitles(None, [full_es], "spanish") is None


def test_delays_in_kodis_steps():
    assert tracks.step_delay(0, tracks.AUDIO_STEP, -3) == -0.075
    assert tracks.step_delay(0.2, tracks.SUBTITLE_STEP, 1) == 0.3
    assert tracks.step_delay(9.95, tracks.SUBTITLE_STEP, 5) == 10.0
    assert tracks.step_delay(-10, tracks.AUDIO_STEP, -1) == -10.0
    # Off the grid (a float Kodi accumulated): back on it
    assert tracks.step_delay(0.30000001, tracks.SUBTITLE_STEP, 0) == 0.3
    assert tracks.parse_delay("-0.075 s") == -0.075
    assert tracks.parse_delay("0.000 s") == 0.0
    assert tracks.parse_delay("") is None
    assert tracks.parse_delay("abc") is None


def test_delays_said_as_in_mockup_56():
    assert tracks.delay_text(-0.075) == "−0,075 s"
    assert tracks.delay_text(0.2) == "+0,2 s"
    assert tracks.delay_text(0.0) == "0 s"
    assert tracks.delay_text(None) == "0 s"
    assert tracks.delay_text(10.0) == "+10 s"
    assert tracks.delay_text(1.5, decimal=".") == "+1.5 s"


def test_the_households_subtitles_come_first():
    words = tracks.Words({"spanish": "Español", "english": "Inglés", "french": "Francés"})
    streams = [subtitle(0, "fre"), subtitle(1, "eng"), subtitle(2, "spa"), subtitle(3, "spa", forced=True)]
    rows = tracks.subtitle_rows(streams, None, False, words, first=("spanish", "english"))
    assert [row.index for row in rows] == [None, 2, 3, 1, 0]
    # Without a preference, Kodi's order
    assert [row.index for row in tracks.subtitle_rows(streams, None, False, words)] == [None, 0, 1, 2, 3]
