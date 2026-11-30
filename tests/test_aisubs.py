"""kodyfin.aisubs: Spanish subtitles translated by Gemini. Invented cues and fake answers: no request
leaves the computer."""

import json
import os

import pytest

from kodyfin import ai, aisubs, subtitletext, tracks
from kodyfin.subtitletext import Cue, Track


def track(index, language, codec="subrip", forced=False, impaired=False, text=True, default=False, title=""):
    return Track(index, language, codec, title, forced, impaired, False, default, text)


def kodi(index, language="", name="", forced=False):
    return {"index": index, "language": language, "name": name, "isforced": forced}


# ----- whether to offer it ---------------------------------------------------------------

def test_offered_only_without_spanish():
    english = track(3, "english")
    assert aisubs.source_track([kodi(0, "eng")], [english], "japanese") == english
    # Spanish in Kodi's list, by code or only by its title
    assert aisubs.source_track([kodi(0, "spa")], [english]) is None
    assert aisubs.source_track([kodi(0, "", "Castellano")], [english]) is None
    # ...but a forced Spanish track and our own translated one do not count
    assert aisubs.source_track([kodi(0, "spa", "Forzados", forced=True)], [english]) == english
    assert aisubs.source_track([kodi(5, "spa", "kodyfin IA Externo")], [english]) == english
    # Spanish on the server, even as images, which Kodi may not list while the server converts
    assert aisubs.source_track([], [english, track(2, "spanish", "pgssub", text=False)]) is None
    # Nothing in text to translate
    assert aisubs.source_track([], [track(2, "english", "pgssub", text=False)]) is None
    assert aisubs.source_track([], [track(2, "english", forced=True)]) is None


def test_a_track_of_signs_is_not_spanish():
    english = track(5, "english")
    lone = track(3, "spanish")  # unflagged, untitled: full or only the signs on screen?
    assert aisubs.has_language([kodi(0, "spa")], [lone, english]) is None
    assert aisubs.to_check([lone, english]) == [lone]
    assert aisubs.source_track([kodi(0, "spa")], [lone, english]) is None  # not offered until it is read
    # Read as signs only: not Spanish, though Kodi lists it (Kodi's tracks mirror the server's)
    assert aisubs.has_language([kodi(0, "spa")], [lone, english], fullness={3: False}) is False
    assert aisubs.source_track([kodi(0, "spa")], [lone, english], fullness={3: False}) == english
    assert aisubs.to_check([lone, english], fullness={3: False}) == []
    # Read full; or two of them (a file with two holds its full one); or a title that says so
    assert aisubs.has_language([], [lone, english], fullness={3: True}) is True
    assert aisubs.has_language([], [lone, track(4, "spanish"), english]) is True
    assert aisubs.has_language([], [track(3, "spanish", title="Castellano Completos [Planos]"), english]) is True
    # A forced one never counts, and one the server flags so needs no reading
    assert aisubs.has_language([], [track(3, "spanish", forced=True), english]) is False


def test_source_order_and_candidate():
    found = [track(2, None), track(3, "french"), track(4, "japanese"), track(5, "english"), track(6, "spanish")]
    assert aisubs.source_order(found, "japanese") == ["english", "japanese", "french", None]
    assert aisubs.source_order(found, "spanish") == ["english", "french", "japanese", None]
    assert aisubs.candidate(found, "japanese").index == 5
    assert aisubs.candidate([track(6, "spanish")]) is None


def test_source_order():
    found = [track(2, None), track(3, "french"), track(4, "japanese"), track(5, "english", impaired=True),
             track(6, "english")]
    assert aisubs.source_track([], found, "japanese").index == 6  # English first, plain before SDH
    assert aisubs.source_track([], found[:4], "japanese").index == 5  # English even for the deaf
    assert aisubs.source_track([], found[:3], "japanese").index == 4  # then the audio's
    assert aisubs.source_track([], found[:2], "japanese").index == 3  # then any known one
    assert aisubs.source_track([], found[:1]).index == 2  # then one whose language is unknown


def test_starts_by_itself_only_for_audio_in_another_language():
    assert aisubs.starts_by_itself("english")
    assert not aisubs.starts_by_itself("spanish")
    assert not aisubs.starts_by_itself(None)


def test_auto_rule_reads_titles_too():
    audio = {"index": 0, "language": "", "name": "Inglés AC3 5.1"}
    titled = {"index": 3, "language": "", "name": "español"}
    assert tracks.auto_subtitles(audio, [titled], "spanish") == (True, 3)
    spanish_audio = {"index": 0, "language": "", "name": "Castellano"}
    assert tracks.auto_subtitles(spanish_audio, [titled], "spanish") == (False, None)


def test_title_of():
    film = {"Type": "Movie", "Name": "Agnes", "ProductionYear": 1994, "Id": "x"}
    assert aisubs.title_of(film) == "«Agnes», película de 1994"
    episode = {"Type": "Episode", "Name": "La niebla", "SeriesName": "Orilla Norte", "ParentIndexNumber": 2,
               "IndexNumber": 6}
    assert aisubs.title_of(episode) == "«Orilla Norte», serie: episodio 2x6, «La niebla»"
    assert aisubs.title_of({"Type": "Episode"}, {"Name": "Orilla Norte"}) == "«Orilla Norte», serie"
    assert aisubs.title_of({}) == ""


def test_ours():
    assert aisubs.is_ours({"name": "kodyfin IA Externo"})
    assert not aisubs.is_ours({"name": "Externo"})
    assert aisubs.FILE_NAME == "kodyfin IA.spa.srt"


# ----- runs -------------------------------------------------------------------------------

def cues(count, every=4.0, length=2.0):
    """A cue every few seconds from 10 s on."""
    return [Cue(10.0 + k * every, 10.0 + k * every + length, "Line {}".format(k)) for k in range(count)]


def test_first_run_is_small_and_where_playback_is():
    translation = aisubs.Translation(cues(1000))
    assert translation.run(0.0) == aisubs.Run(0, aisubs.FIRST)
    translation.done.update({k: "x" for k in range(aisubs.FIRST)})
    # The next one starts two minutes ahead: a large run
    assert translation.run(5.0) == aisubs.Run(aisubs.FIRST, aisubs.CHUNK)
    # A resume half way: from the cue on screen there (one that began less than BACK before counts)
    resumed = aisubs.Translation(cues(1000))
    assert resumed.run(10.0 + 500 * 4 + 1.0) == aisubs.Run(500, aisubs.FIRST)


def test_runs_stop_at_what_is_translated_and_wait_for_playback():
    translation = aisubs.Translation(cues(1000))
    translation.done.update({k: "x" for k in range(0, 40)})
    translation.done[45] = "x"
    assert translation.run(0.0) == aisubs.Run(40, 5)  # up to the next translated cue
    translation.done.update({k: "x" for k in range(0, 600)})
    # 600 cues are 40 minutes of film: more than LEAD ahead of the start, so nothing is asked yet
    assert translation.run(0.0) is None
    assert translation.run(1000.0) == aisubs.Run(600, aisubs.CHUNK)


def test_what_came_before_goes_once_the_rest_is_done():
    translation = aisubs.Translation(cues(100))
    translation.done.update({k: "x" for k in range(50, 100)})
    assert translation.run(10.0 + 50 * 4) == aisubs.Run(0, 50)
    translation.done.update({k: "x" for k in range(50)})
    assert translation.complete() and translation.run(0.0) is None


def test_a_broken_answer_halves_the_runs_and_a_good_one_restores_them():
    translation = aisubs.Translation(cues(1000))
    translation.done.update({k: "x" for k in range(30)})
    run = translation.run(0.0)
    translation.broke(run)
    assert translation.run(0.0) == aisubs.Run(30, aisubs.CHUNK // 2)
    translation.take({"subtitulos": [{"i": 31, "t": "Línea"}]}, aisubs.Run(30, 1))
    assert translation.limit == aisubs.CHUNK


def test_a_cue_that_breaks_alone_keeps_its_original():
    translation = aisubs.Translation(cues(3))
    for _ in range(aisubs.TRIES):
        translation.broke(aisubs.Run(1, 1))
    assert translation.done[1] == "Line 1"


# ----- the request and the answer ------------------------------------------------------------

def test_prompt_numbers_from_one_with_context():
    translation = aisubs.Translation([Cue(1, 2, "Hi."), Cue(3, 4, "Who's there?\nMe."), Cue(5, 6, "Go!")])
    translation.done[0] = "Hola."
    system, prompt, schema = translation.prompt(aisubs.Run(1, 2), "«Agnes», película de 1994")
    assert "vosotros" in system and "palabrotas" in system and "-san" in system
    lines = prompt.split("\n")
    assert lines[0] == "Es de: «Agnes», película de 1994"
    assert json.loads(lines[2]) == {"i": 1, "t": "Hi.", "es": "Hola."}
    assert lines[3] == "Traduce estos 2 subtítulos, del 2 al 3:"
    assert json.loads(lines[4]) == {"i": 2, "t": "Who's there?\nMe."}
    number = schema["properties"]["subtitulos"]["items"]["properties"]["i"]
    assert (number["minimum"], number["maximum"]) == (2, 3)
    assert "maxItems" not in schema["properties"]["subtitulos"]
    assert translation.max_output(aisubs.Run(0, 250)) == 250 * aisubs.TOKENS_PER_CUE
    assert translation.max_output(aisubs.Run(0, 3)) == 1024


def test_take_keeps_what_fits_and_asks_again_for_the_rest():
    translation = aisubs.Translation([Cue(1, 2, "Hi."), Cue(3, 4, "Bye."), Cue(5, 6, "Go!"), Cue(7, 8, "Run!")])
    missing = translation.take({"subtitulos": [
        {"i": 1, "t": "Hola."}, {"i": 1, "t": "Otra vez."}, {"i": 9, "t": "Fuera."}, {"i": "3", "t": "¡Vamos!"},
        {"i": 2, "t": "   "}, "nonsense"]}, aisubs.Run(0, 3))
    assert translation.done == {0: "Hola.", 2: "¡Vamos!"}
    assert missing == [1]
    # Left out again: it keeps its original, so the subtitles never have a hole
    assert translation.take({"subtitulos": []}, aisubs.Run(1, 1)) == [1]
    assert translation.done[1] == "Bye."


def test_line_breaks_follow_the_original():
    two = "What are you doing\nup there at this hour?"
    # Cut where the original's share of the text ends (18 of its 40 characters)
    assert aisubs.tidy("¿Qué haces ahí arriba a estas horas?", two) == "¿Qué haces ahí\narriba a estas horas?"
    assert aisubs.tidy("¿Qué haces\nahí arriba a estas horas?", two) == "¿Qué haces\nahí arriba a estas horas?"
    assert aisubs.tidy("Uno\ndos", "One two") == "Uno dos"
    dialogue = "- Who's there?\n- Only me."
    assert aisubs.tidy("- ¿Quién anda ahí? - Solo yo.", dialogue) == "- ¿Quién anda ahí?\n- Solo yo."
    assert aisubs.tidy("«Hola.»", "Hello.") == "Hola."
    assert aisubs.tidy("«Hola», dijo.", "\"Hello\", he said.") == "«Hola», dijo."
    assert aisubs.tidy("Primera\\nsegunda", "First\nsecond") == "Primera\nsegunda"
    assert aisubs.tidy("  ", "Hi") == ""


def test_srt_has_the_original_timing_exactly():
    translation = aisubs.Translation([Cue(24.441, 26.943, "[Seagulls]"), Cue(3600.5, 3602.0, "One\nTwo"),
                                      Cue(4000.0, 4001.0, "Later")])
    translation.done.update({0: "[Gaviotas]", 1: "Una\nDos"})
    assert translation.srt() == ("1\n00:00:24,441 --> 00:00:26,943\n[Gaviotas]\n\n"
                                 "2\n01:00:00,500 --> 01:00:02,000\nUna\nDos\n")
    assert translation.srt([1]) == "1\n01:00:00,500 --> 01:00:02,000\nUna\nDos\n"
    # Kodi's subrip parser reads it back as it was
    assert subtitletext.parse(translation.srt()) == [Cue(24.441, 26.943, "[Gaviotas]"), Cue(3600.5, 3602.0, "Una\nDos")]


def test_reach():
    translation = aisubs.Translation(cues(10), length=100.0)
    translation.done.update({k: "x" for k in range(5)})
    assert translation.reach(0.0) == pytest.approx(30.0)  # the sixth cue starts at 30 s
    translation.done.update({k: "x" for k in range(10)})
    assert translation.reach(20.0) == pytest.approx(80.0)


def test_original_needs_no_translation():
    found = aisubs.original([Cue(1, 2, "Hola")])
    assert found.complete() and found.done == {0: "Hola"}


# ----- pacing ------------------------------------------------------------------------------------

def test_pacer():
    now = [100.0]
    pacer = aisubs.Pacer(clock=lambda: now[0])
    assert pacer.wait() == 0.0
    pacer.went()
    assert pacer.wait() == aisubs.GAP and pacer.paused is None
    pacer.failed(ai.AiError(ai.BUSY, "503"))
    pacer.failed(ai.AiError(ai.BUSY, "503"))
    assert pacer.wait() == aisubs.BUSY_WAITS[1] and pacer.paused == ai.BUSY
    pacer.went()
    assert pacer.busy == 0 and pacer.paused is None
    pacer.failed(ai.AiError(ai.QUOTA, "429", retry_after=17.0))
    assert pacer.wait() == 18.0 and pacer.paused == ai.QUOTA
    pacer.failed(ai.AiError(ai.QUOTA, "429", daily=True))
    assert pacer.wait() == aisubs.DAY_WAIT and pacer.paused == aisubs.DAILY
    pacer.failed(ai.AiError(ai.ANSWER, "not JSON"))
    assert pacer.wait() == aisubs.GAP
    pacer.failed(ai.AiError(ai.KEY, "403"))
    assert pacer.wait() is None and pacer.stopped == ai.KEY == pacer.paused


# ----- giving Kodi what is new ---------------------------------------------------------------

def test_reload_in_a_quiet_moment():
    timed = [Cue(10, 12, "a"), Cue(12.2, 14, "b"), Cue(20, 22, "c"), Cue(400, 402, "d")]
    # Nothing new: nothing to do
    assert aisubs.reload(timed, {0, 1}, set(), 5.0) == (False, None)
    # The first load: at once, even mid-cue (nothing of the file is on screen yet)
    assert aisubs.reload(timed, set(), {0, 1}, 11.0) == (True, None)
    # Later: once the cue on screen and the one right after it are over
    now, wait = aisubs.reload(timed, {0, 1}, {2}, 11.0)
    assert not now and wait == pytest.approx(14.15 - 11.0)
    assert aisubs.reload(timed, {0, 1}, {2}, 15.0) == (True, None)
    # A cue about to start counts as on screen
    assert aisubs.reload(timed, {0}, {2}, 9.8)[0] is False
    # New cues far ahead wait until playback nears them
    now, wait = aisubs.reload(timed, {0, 1, 2}, {3}, 30.0)
    assert not now and wait == pytest.approx(400 - 30.0 - aisubs.RELOAD_AHEAD)
    assert aisubs.reload(timed, {0, 1, 2}, {3}, 300.0) == (True, None)
    # With no quiet moment left, a cue needed in a moment goes anyway
    assert aisubs.reload(timed, {0}, {1}, 11.5) == (True, None)
    # Only cues behind playback are new: they wait for the next reload
    assert aisubs.reload(timed, {2, 3}, {0}, 30.0) == (False, None)


# ----- kept on the device -----------------------------------------------------------------------

def test_store_keeps_a_translation_by_track_and_length(tmp_path):
    store = aisubs.Store(str(tmp_path))
    source = cues(5)
    key = store.key("item", "source", 3)
    fresh = store.load(key, source, 1500.0, "english")
    assert fresh.done == {} and fresh.language == "english"
    fresh.done.update({0: "Uno", 1: "Dos"})
    store.save(key, fresh, "gemini-3.5-flash-lite")
    kept = store.load(key, source, 1501.5, "english")
    assert kept.done == {0: "Uno", 1: "Dos"}
    # Another length (another version of the file), or other cues: from the start
    assert store.load(key, source, 1600.0).done == {}
    assert store.load(key, cues(6), 1500.0).done == {}
    path = store.write_srt(key, fresh.srt())
    assert path.endswith(os.path.join(key, "a", "kodyfin IA.spa.srt"))
    assert open(path, encoding="utf-8").read() == fresh.srt()
    # The other path, with the same name: Kodi opens (and reads) the track it is given only when it
    # is not the one on show, so loads go by turns
    other = store.write_srt(key, "x", "b")
    assert other.endswith(os.path.join(key, "b", "kodyfin IA.spa.srt")) and other != path


def test_store_prunes_records_and_their_files(tmp_path):
    store = aisubs.Store(str(tmp_path), keep=1)
    first, second = store.key("a", "s", 1), store.key("b", "s", 1)
    translation = aisubs.Translation(cues(2))
    store.save(first, translation)
    store.write_srt(first, "x")
    store.write_srt(first, "x", "b")
    os.utime(store.record_path(first), (1, 1))
    store.save(second, translation)
    assert sorted(os.listdir(str(tmp_path))) == ["b_s_1.json"]


# ----- one run end to end, against a fake Gemini ------------------------------------------------

def test_a_run_through_gemini_with_a_fake_answer():
    translation = aisubs.Translation([Cue(1, 2, "Hi."), Cue(3, 4, "What are you doing\nup there?")])
    run = translation.run(0.0)
    system, prompt, schema = translation.prompt(run, "«Agnes», película de 1994")
    sent = []

    def transport(method, target, headers, body):
        sent.append(json.loads(body.decode("utf-8")))
        text = json.dumps({"subtitulos": [{"i": 1, "t": "Hola."}, {"i": 2, "t": "¿Qué haces ahí arriba?"}]})
        answer = {"candidates": [{"content": {"parts": [{"text": text}]}, "finishReason": "STOP"}],
                  "usageMetadata": {"promptTokenCount": 120, "candidatesTokenCount": 30, "totalTokenCount": 150}}
        return 200, {}, json.dumps(answer).encode("utf-8")

    client = ai.Client("key", transport=transport)
    answer = client.generate(system, prompt, schema, max_output=translation.max_output(run), budget=aisubs.BUDGET)
    assert translation.take(answer.data, run) == []
    assert translation.done == {0: "Hola.", 1: "¿Qué haces ahí\narriba?"}
    body = sent[0]
    assert body["store"] is False
    assert body["generationConfig"]["responseFormat"]["text"]["schema"] == schema
    # Only the cues' text and the title go
    assert "Agnes" in body["contents"][0]["parts"][0]["text"]
