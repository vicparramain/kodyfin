"""kodyfin.recap: Ponme al día and ¿Qué me he perdido?. The series is invented (the boards' Orilla
Norte, tests/fixtures/recap_invented.json), whose episode in progress goes on after the point with
words no request may hold, and so are Gemini's answers to it (tools/recap_try.py invented --record):
nothing here comes from the server."""

import copy
import datetime
import json
import threading

import pytest

from kodyfin import ai, recap
from kodyfin import subtitletext as st


@pytest.fixture
def sample(fixture):
    data = fixture("recap_invented")
    data["cues"] = [st.Cue(*cue) for cue in data["cues"]]
    return data


def episode_of(sample, item_id):
    return next(episode for episode in sample["episodes"] if episode["Id"] == item_id)


# ----- where they left it -------------------------------------------------------------------

def test_a_series_is_left_at_the_furthest_point_seen(sample):
    point = recap.series_point(sample["episodes"], "series-orilla")
    assert (point.kind, point.title, point.item) == ("series", "series-orilla", "ep206")
    assert (point.season, point.episode, point.name) == (2, 6, "El faro")
    assert point.position == 2120 and not point.finished and point.next is None
    assert point.last_played == "2026-11-12T22:41:07.1234567Z"
    assert recap.point_key(point) == "ep206@2120"


def test_an_episode_seen_whole_closes_the_recap_and_names_the_next(sample):
    episodes = copy.deepcopy(sample["episodes"])
    episode_of({"episodes": episodes}, "ep206")["UserData"] = {"Played": True, "PlaybackPositionTicks": 0}
    point = recap.series_point(episodes)
    assert point.item == "ep206" and point.finished and point.next == "ep207"
    assert recap.point_key(point) == "ep206@end"


def test_an_episode_barely_begun_leaves_the_point_at_the_one_before(sample):
    episodes = copy.deepcopy(sample["episodes"])
    episode_of({"episodes": episodes}, "ep206")["UserData"]["PlaybackPositionTicks"] = 60 * 10000000
    point = recap.series_point(episodes)
    assert point.item == "ep205" and point.finished and point.next == "ep206"


def test_the_specials_and_a_rewatch_do_not_move_the_point(sample):
    episodes = copy.deepcopy(sample["episodes"])
    # The first episode watched again, half way: still seen whole, the furthest point stays
    episode_of({"episodes": episodes}, "ep101")["UserData"]["PlaybackPositionTicks"] = 900 * 10000000
    assert recap.series_point(episodes).item == "ep206"
    assert all(episode["ParentIndexNumber"] > 0 for episode in recap.regular(episodes))


def test_nothing_seen_is_no_point(sample):
    episodes = copy.deepcopy(sample["episodes"])
    for episode in episodes:
        episode["UserData"] = {"Played": False, "PlaybackPositionTicks": 0}
    assert recap.series_point(episodes) is None


def film(position, runtime=6000, played=False):
    return {"Id": "film", "Type": "Movie", "RunTimeTicks": runtime * 10000000,
            "UserData": {"PlaybackPositionTicks": position * 10000000, "Played": played,
                         "LastPlayedDate": "2026-11-20T21:00:00.0000000Z"}}


def test_a_film_is_left_where_it_was_stopped():
    point = recap.movie_point(film(2900))
    assert (point.kind, point.item, point.position, point.finished) == ("movie", "film", 2900, False)
    assert recap.movie_point(film(60)) is None  # barely begun
    assert recap.movie_point(film(2900, played=True)) is None  # seen whole, watched again
    assert recap.movie_point(film(6000)) is None


# ----- what is sent -------------------------------------------------------------------------

def test_the_dialogue_keeps_what_is_said_up_to_the_point():
    cues = [st.Cue(1, 3, "[Gaviotas graznando]"), st.Cue(4, 6, "- ¿Vienes?\n- Ahora voy."), st.Cue(6, 7, "- ¿Vienes?\n- Ahora voy."),
            st.Cue(301, 303, "♪ La mar ♪"), st.Cue(310, 312, "[Ana] Ya es tarde."), st.Cue(598, 601, "On screen at the end"),
            st.Cue(600, 602, "Starts at the end")]
    text = recap.dialogue(cues, 0, 600)
    assert text == "[0:00]\n¿Vienes? - Ahora voy.\n[5:00]\nYa es tarde.\nOn screen at the end"
    assert recap.spoken(text) == len("¿Vienes? - Ahora voy.") + len("Ya es tarde.") + len("On screen at the end")


def test_a_recap_never_holds_what_comes_after_the_point(sample):
    point = recap.series_point(sample["episodes"], "series-orilla")
    data = recap.recap_input(point, sample["episodes"], sample["cues"])
    system, prompt, schema = recap.recap_prompt(data)
    for word in sample["after"]:
        assert word.lower() not in (system + prompt).lower()
    # Nor the summary of the episode in progress (it tells its end), nor the next one's, nor a special
    assert "confiesa" not in prompt and "veinte años" not in prompt and "cámaras" not in prompt
    assert "Lo dejó en el minuto 35" in prompt and "Ha dicho tu nombre." in prompt
    assert [ref for ref, _, _ in data["older"]][-1] == "T2 · E5" and len(data["older"]) == 10
    assert data["last"] == {"ref": "T2 · E6", "name": "El faro", "season": 2, "episode": 6, "until": 35}
    assert schema["properties"]["parrafos"]["maxItems"] == 3


def test_an_episode_left_part_way_without_subtitles_ends_at_the_one_before(sample):
    point = recap.series_point(sample["episodes"], "series-orilla")
    data = recap.recap_input(point, sample["episodes"], None)
    _, prompt, _ = recap.recap_prompt(data)
    assert data["last"]["ref"] == "T2 · E5" and data["last"]["until"] is None
    assert data["summary"].startswith("En la cala encuentran") and "confiesa" not in prompt
    assert "El último capítulo que vio, entero: T2 · E5 «La llave»" in prompt


def test_an_episode_seen_whole_without_subtitles_is_told_by_its_summary(sample):
    episodes = copy.deepcopy(sample["episodes"])
    episode_of({"episodes": episodes}, "ep206")["UserData"] = {"Played": True, "PlaybackPositionTicks": 0}
    data = recap.recap_input(recap.series_point(episodes), episodes, None)
    assert data["summary"].startswith("Tomás confiesa") and data["last"]["until"] is None
    assert "Marcos vuelve" not in recap.recap_prompt(data)[1]  # the next episode's, never


def test_the_older_summaries_keep_the_latest_within_their_budget(sample, monkeypatch):
    monkeypatch.setattr(recap, "OVERVIEWS", 300)
    data = recap.recap_input(recap.series_point(sample["episodes"]), sample["episodes"], sample["cues"])
    assert [ref for ref, _, _ in data["older"]] == ["T2 · E3", "T2 · E4", "T2 · E5"]


def test_a_film_is_told_from_its_subtitles_only():
    cues = [st.Cue(100, 102, "Hola."), st.Cue(2800, 2802, "Ya casi."), st.Cue(2950, 2952, "El final, que no se cuenta.")]
    point = recap.movie_point(film(2900))
    assert recap.recap_input(point, (), None) is None  # its overview tells more than the start
    data = recap.recap_input(point, (), cues)
    _, prompt, _ = recap.recap_prompt(data)
    assert "Ya casi." in prompt and "no se cuenta" not in prompt
    assert prompt.startswith("Una película. La dejó en el minuto 48.")


def test_what_was_missed_is_the_last_minutes_and_who_was_there(sample):
    data = recap.missed_input(sample["cues"], sample["point"])
    assert (data["from"], data["to"]) == (1520, 2120)
    assert "Ha dicho tu nombre." in data["text"] and "Fui yo" not in data["text"]
    assert data["context"] and "Ha dicho tu nombre." not in data["context"]
    _, prompt, _ = recap.missed_prompt(data)
    assert "del minuto 25 al 35" in prompt
    assert not any(word.lower() in prompt.lower() for word in sample["after"])


def test_minutes_with_hardly_a_word_are_told_without_asking(sample):
    quiet = [st.Cue(100, 102, "Hola."), st.Cue(500, 502, "[Disparos]")]
    assert recap.missed_input(quiet, 600)["text"] == ""
    assert recap.missed_input([], 600) is None


# ----- the answer -----------------------------------------------------------------------------

def test_a_name_the_text_never_holds_is_unknown():
    known = recap.source_words("Inés y Tomás suben al faro. Tokyo.")
    assert recap.unknown_names("Inés habla con Tomás y con Rod Serling.", known) == ["Rod", "Serling"]
    assert recap.unknown_names("Llegan a Tokio. Inés lee: «No respondas».", known) == []  # a letter off; a quote
    assert recap.unknown_names("Inés reza a Dios.", known) == []


def test_sentences_with_unknown_names_or_about_the_text_are_dropped():
    known = recap.source_words("Inés Tomás faro radio voz")
    paragraphs, dropped = recap.checked(["**Inés** sube al faro. Allí la espera Rod Serling.",
                                         "Según los subtítulos, la radio suena. Tomás oye la voz"], known)
    assert paragraphs == ["Inés sube al faro.", "Tomás oye la voz."]
    assert dropped == 2


def test_ponme_al_dia_speaks_to_the_viewer_in_the_singular():
    assert "«Lo dejaste cuando…»" in recap.RECAP_SYSTEM and recap.RECAP_TASK == "Tarea: ponle al día de lo que vio hasta ese punto."
    for text in (recap.RECAP_SYSTEM, recap.MISSED_SYSTEM):
        assert not any(word in text for word in ("pareja", "dejasteis", "vieron", "les recuerdas"))
    # What the model may still write in the plural reads in the singular; a character's words stay
    paragraphs, dropped = recap.checked(["Inés sube al faro. Tomás le dice: «Os esperaba». Lo dejasteis ahí."],
                                        recap.source_words("Inés Tomás faro"))
    assert paragraphs == ["Inés sube al faro. Tomás le dice: «Os esperaba». Lo dejaste ahí."] and dropped == 0


def test_cutting_to_the_box_keeps_where_it_was_left():
    first = " ".join("Inés hizo la cosa número {} en el pueblo del faro.".format(n) for n in range(12))
    last = "Más tarde subieron al faro. Lo dejaste cuando la voz dijo el nombre de Tomás."
    paragraphs = recap.fitted([first, last], recap.RECAP_BOX)
    assert paragraphs[-1].endswith("Lo dejaste cuando la voz dijo el nombre de Tomás.")
    assert recap.lines_of(paragraphs, recap.RECAP_BOX) <= recap.RECAP_BOX[3]
    alone = recap.fitted([first + " " + last], recap.RECAP_BOX)
    assert alone[0].endswith("el nombre de Tomás.")


def recorded(fixture, name):
    """A Gemini client whose transport replays a recorded answer and keeps what was sent."""
    answer = json.dumps(fixture(name)).encode("utf-8")
    sent = []

    def transport(method, target, headers, body):
        sent.append(json.loads(body.decode("utf-8")))
        return 200, {}, answer
    return ai.Client("key", transport=transport, sleep=lambda seconds: None), sent


def test_a_recap_from_the_recorded_answer(sample, fixture):
    client, sent = recorded(fixture, "gemini_recap")
    data = recap.recap_input(recap.series_point(sample["episodes"]), sample["episodes"], sample["cues"])
    paragraphs, dropped, answer = recap.recap(client, data)
    assert 1 <= len(paragraphs) <= 3 and dropped == 0
    assert paragraphs[-1].startswith("Lo dejaste ")  # recorded in the plural, it reads in the singular
    assert not any(word.lower() in " ".join(paragraphs).lower() for word in sample["after"])
    assert answer.usage["prompt"] > 0 and answer.model.startswith("gemini")
    body = sent[0]
    assert body["store"] is False and body["generationConfig"]["temperature"] == recap.TEMPERATURE
    assert not any(word in body["contents"][0]["parts"][0]["text"] for word in sample["after"])
    assert "[CR][CR]" in recap.shown(paragraphs) or len(paragraphs) == 1


def test_what_was_missed_from_the_recorded_answer(sample, fixture):
    client, sent = recorded(fixture, "gemini_missed")
    paragraphs, dropped, _ = recap.missed(client, recap.missed_input(sample["cues"], sample["point"]))
    assert paragraphs and dropped == 0
    assert recap.lines_of(paragraphs, recap.MISSED_BOX) <= recap.MISSED_BOX[3]
    assert sent[0]["generationConfig"]["maxOutputTokens"] == recap.MISSED_OUTPUT


def test_an_answer_with_nothing_left_is_no_answer():
    with pytest.raises(ai.AiError) as raised:
        recap.answered({"parrafos": ["Rod Serling lo explica."]}, recap.source_words("Inés"), recap.RECAP_BOX)
    assert raised.value.kind == ai.ANSWER
    with pytest.raises(ai.AiError):
        recap.answered({"otra": []}, set(), recap.RECAP_BOX)


# ----- the subtitles ------------------------------------------------------------------------

def srt(count, start=60):
    return "\n".join("{}\n00:{:02d}:{:02d},000 --> 00:{:02d}:{:02d},500\nLínea {}\n".format(
        n + 1, (start + n * 20) // 60, (start + n * 20) % 60, (start + n * 20) // 60, (start + n * 20) % 60, n)
        for n in range(count)).encode("utf-8")


class Server(object):
    """A fake Jellyfin: the film's two Spanish tracks, the default one holding only signs."""

    def __init__(self):
        self.asked = []

    def subtitle(self, item_id, source_id, index, fmt="srt", timeout=None):
        self.asked.append(index)
        return srt(11) if index == 3 else srt(120)


FILM = {"Id": "film", "RunTimeTicks": 60 * 60 * 10000000,
        "MediaSources": [{"Id": "source", "MediaStreams": [
            {"Type": "Subtitle", "Index": 3, "Language": "spa", "Codec": "subrip", "IsDefault": True,
             "IsTextSubtitleStream": True},
            {"Type": "Subtitle", "Index": 4, "Language": "spa", "Codec": "subrip", "IsTextSubtitleStream": True},
            {"Type": "Subtitle", "Index": 5, "Language": "eng", "Codec": "pgssub", "IsTextSubtitleStream": False}]}]}


def test_a_track_of_signs_gives_way_to_the_dialogue(tmp_path):
    store, server = st.Store(str(tmp_path)), Server()
    found, asked = recap.subtitles_for(server, store, FILM, None, recap.reading_order())
    assert found.index == 4 and len(found.cues) == 120 and asked
    assert server.asked == [3, 4]  # the default first, as the file says, then the next
    again, asked = recap.subtitles_for(server, store, FILM, None, recap.reading_order())
    assert again.index == 4 and not asked and server.asked == [3, 4]  # kept: nothing asked


def test_two_readers_of_one_file_ask_the_server_once(tmp_path):
    # The recaps and the end panel's credits read what plays at the same moment: the second waits
    store, started, release = st.Store(str(tmp_path)), threading.Event(), threading.Event()

    class Slow(Server):
        def subtitle(self, item_id, source_id, index, fmt="srt", timeout=None):
            started.set()
            release.wait(5)
            return Server.subtitle(self, item_id, source_id, index, fmt, timeout)
    server, answers = Slow(), []

    def read():
        answers.append(recap.subtitles_for(server, store, FILM, None, recap.reading_order()))
    first = threading.Thread(target=read)
    first.start()
    assert started.wait(5)
    second = threading.Thread(target=read)
    second.start()
    release.set()
    first.join(5)
    second.join(5)
    assert server.asked == [3, 4]
    assert sorted(asked for _, asked in answers) == [False, True]
    assert all(found.index == 4 for found, _ in answers)


def test_without_fetching_only_what_is_kept_counts(tmp_path):
    store, server = st.Store(str(tmp_path)), Server()
    assert recap.subtitles_for(server, store, FILM, None, recap.reading_order(), fetch=False) == (None, False)
    assert server.asked == []


def test_text_tracks_and_the_reading_order():
    assert recap.has_text(FILM)
    forced_only = {"Id": "x", "MediaStreams": [{"Type": "Subtitle", "Index": 2, "Language": "spa", "Codec": "subrip",
                                                "IsForced": True, "IsTextSubtitleStream": True}]}
    assert not recap.has_text(forced_only)
    order = recap.reading_order("spanish")
    assert order[:2] == ["spanish", "english"] and order[-1] is None and len(order) == len(set(order))


# ----- kept, paced, offered ------------------------------------------------------------------

def made(sample, now=datetime.datetime(2026, 11, 30, 21, 0)):
    point = recap.series_point(sample["episodes"], "series-orilla")
    data = recap.recap_input(point, sample["episodes"], sample["cues"])
    answer = ai.Answer({}, {"prompt": 1109, "output": 246}, 1.29, 1, "gemini-3.5-flash-lite")
    return point, recap.record(point, data, ["Uno.", "Lo dejasteis cuando…"], answer, now)


def test_a_recap_is_kept_for_its_point(sample, tmp_path):
    point, found = made(sample)
    kept = recap.Recaps(str(tmp_path))
    kept.put(found)
    # Kept from before 30 November 2026, in the plural: it reads in the singular
    assert kept.get("series-orilla", "ep206@2120")["paragraphs"] == ["Uno.", "Lo dejaste cuando…"]
    assert kept.get("series-orilla", "ep206@end") is None  # watched further since: made again
    assert kept.get("series-orilla")["ref_episode"] == 6 and kept.get("series-orilla")["text"] is True


def test_the_newest_recaps_are_kept(sample, tmp_path):
    _, found = made(sample)
    kept = recap.Recaps(str(tmp_path), keep=3)
    for n in range(5):
        kept.put(dict(found, title="t{}".format(n)))
    pace = recap.Pace(str(tmp_path))
    pace.spend("requests")
    kept.put(dict(found, title="t5"))
    assert sorted(name for name in tmp_path.iterdir() if name.name.startswith("t")) == [
        tmp_path / "t3.json", tmp_path / "t4.json", tmp_path / "t5.json"]
    assert (tmp_path / recap.PACE).exists()


def test_the_preparation_is_paced_by_the_day(tmp_path):
    now = [1764500000.0]
    pace = recap.Pace(str(tmp_path), clock=lambda: now[0])
    for _ in range(recap.EXTRACTIONS_A_DAY):
        assert pace.can("extractions")
        pace.spend("extractions")
    assert not pace.can("extractions") and pace.can("requests")
    pace.spend("requests")
    assert pace.wait() == recap.GAP
    now[0] += 86400
    assert pace.can("extractions") and recap.Pace(str(tmp_path), clock=lambda: now[0]).read()["requests"] == 0


def test_the_offer_comes_where_the_recap_ends_after_a_week(sample):
    _, found = made(sample)
    later = datetime.datetime(2026, 11, 30, 21, 0)  # 17 days after the last play
    assert recap.offer(found, "ep206", 2120, later)  # resumed at the point
    assert recap.offer(found, "ep206", 2140, later)
    assert not recap.offer(found, "ep206", 0, later)  # from the start: not where it was left
    assert not recap.offer(found, "ep207", 0, later)
    assert not recap.offer(found, "ep206", 2120, datetime.datetime(2026, 11, 16, 21, 0))  # 4 days
    whole = dict(found, finished=True, next="ep207", position=0)
    assert recap.offer(whole, "ep207", 0, later) and not recap.offer(whole, "ep206", 0, later)
    assert recap.ago(found, later) == (2, "weeks")
    assert recap.ago(found, datetime.datetime(2026, 11, 24, 23, 0)) == (12, "days")
    assert recap.ago(found, datetime.datetime(2027, 2, 1, 23, 0)) == (3, "months")
