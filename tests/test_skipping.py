from kodyfin import segments, skipping
from kodyfin.segments import Mark

LENGTH = 3060.0  # 51:00, as mockups 60 to 65
NEXT = skipping.Next("e7", 0, "El faro", "T2 · E7 · 49 min", "img://e7", 2, False)
DEFAULT = skipping.settings({})


def plan(*marks, length=LENGTH):
    return segments.plan(list(marks), length)


RECAP = Mark("recap", 0, 52, True, "chapters")
INTRO = Mark("intro", 118, 208, True, "chapters")
CREDITS = Mark("credits", 2952, 3060, True, "chapters")


def session(*marks, settings=DEFAULT, episode=True, following=NEXT, binge=None, recent=False, resumed=False,
            position=0.0, length=LENGTH):
    facts = skipping.Facts(episode, following, binge, recent, resumed)
    playing = skipping.Session(plan(*marks, length=length), settings, facts)
    actions = playing.start(position, now=0.0)
    return playing, actions


def play(playing, start, end, step=0.5, now=0.0, **flags):
    """Ticks from start to end as playback runs: every action returned."""
    actions, position = [], start
    while position <= end:
        actions += playing.tick(position, now + position - start, **flags)
        position += step
    return actions


def test_settings_fall_back_to_their_defaults():
    assert DEFAULT == skipping.Settings("binge", "recent", 10)
    assert skipping.settings({"intro_skip": "ask", "recap_skip": "off", "next_countdown": "off"}) == skipping.Settings(
        "ask", "off", 0)
    assert skipping.settings({"intro_skip": "sometimes", "next_countdown": "7"}) == DEFAULT


def test_the_button_opens_itself_for_ten_seconds():
    playing, actions = session(RECAP, INTRO, CREDITS)
    assert actions == []  # no recap skip: the episode before was not just seen
    values = playing.properties()
    assert (values["skip.recap.from"], values["skip.recap.until"]) == ("0", "10")
    assert (values["skip.intro.from"], values["skip.intro.until"]) == ("118", "128")
    assert (values["skip.intro.start"], values["skip.intro.end"]) == ("118", "208")  # the OSD's, while it runs
    assert values["seg.credits.start"] == "2952"
    assert values["skip.undo"] == ""


def test_a_seek_into_the_segment_opens_it_from_there_and_back_hides_it():
    playing, _ = session(INTRO, CREDITS)
    playing.pressed("back", "intro")
    assert playing.properties()["skip.intro.from"] == ""
    playing.seeked(150.0, now=5.0)
    values = playing.properties()
    assert (values["skip.intro.from"], values["skip.intro.until"]) == ("150", "160")
    playing.seeked(205.0, now=6.0)  # near its end: only as long as it runs
    assert playing.properties()["skip.intro.until"] == "208"
    playing.seeked(1000.0, now=7.0)
    assert playing.properties()["skip.intro.from"] == ""
    playing.seeked(20.0, now=8.0)  # back before it: as it starts again
    assert playing.properties()["skip.intro.from"] == "118"


def test_saltar_intro_lands_on_the_end_and_starts_the_binge():
    playing, _ = session(INTRO, CREDITS)
    assert playing.pressed("skip", "intro", now=1.0) == [("seek", 208), ("binge", "chapters")]
    assert playing.properties()["skip.intro.from"] == ""
    probable = Mark("intro", 118, 208, False, "introdb")
    playing, _ = session(probable, CREDITS)
    assert playing.pressed("skip", "intro", now=1.0) == [("seek", 207), ("binge", "introdb")]
    # Preguntar siempre: no binge
    playing, _ = session(INTRO, settings=skipping.Settings("ask", "recent", 10))
    assert playing.pressed("skip", "intro", now=1.0) == [("seek", 208)]


def test_a_seek_back_into_the_intro_takes_the_binge_back():
    playing, _ = session(INTRO, CREDITS)
    playing.pressed("skip", "intro", now=100.0)
    assert playing.seeked(190.0, now=110.0) == [("unbinge",)]
    playing, _ = session(INTRO, CREDITS)
    playing.pressed("skip", "intro", now=100.0)
    assert playing.seeked(190.0, now=200.0) == []  # long after: a rewatch, not a change of mind


def test_the_intro_skips_by_itself_in_a_binge():
    playing, _ = session(INTRO, CREDITS, binge="chapters")
    assert playing.properties()["skip.intro.from"] == ""  # no button opens just before the jump
    assert play(playing, 100.0, 125.0) == [("seek", 208)]
    values = playing.properties()
    assert (values["skip.undo"], values["skip.undo.from"], values["skip.undo.until"]) == ("intro", "208", "213")
    # Ver la intro: back to its start, the binge over, no button for it
    assert playing.pressed("undo", now=30.0) == [("seek", 118), ("unbinge",)]
    values = playing.properties()
    assert values["skip.undo"] == "" and values["skip.intro.from"] == "" and values["skip.intro.start"] == ""
    assert play(playing, 118.0, 130.0) == []


def test_a_binge_trusts_a_probable_mark_only_from_the_source_it_confirmed():
    probable = Mark("intro", 118, 208, False, "introdb")
    playing, _ = session(probable, CREDITS, binge="introdb")
    assert play(playing, 110.0, 120.0) == [("seek", 207)]
    playing, _ = session(probable, CREDITS, binge="aniskip")
    assert play(playing, 110.0, 120.0) == []
    assert playing.properties()["skip.intro.from"] == "118"  # the button instead


def test_saltar_sola_and_no_avisar():
    probable = Mark("intro", 118, 208, False, "introdb")
    auto = skipping.Settings("auto", "auto", 10)
    playing, _ = session(INTRO, settings=auto)
    assert play(playing, 110.0, 120.0) == [("seek", 208)]
    playing, _ = session(probable, settings=auto)
    assert play(playing, 110.0, 120.0) == []  # only sure marks skip by themselves
    off = skipping.Settings("off", "off", 10)
    playing, _ = session(RECAP, INTRO, settings=off)
    values = playing.properties()
    assert values["skip.intro.start"] == "" and values["skip.recap.from"] == ""
    assert values["seg.intro.start"] == "118"  # still marked on the bar
    assert playing.pressed("skip", "intro") == []


def test_the_recap_skips_by_itself_after_the_episode_before():
    playing, actions = session(RECAP, INTRO, CREDITS, recent=True)
    assert actions == [("seek", 52)]
    assert playing.properties()["skip.undo"] == "recap"
    # Resumed into it: the viewer chose where to be
    playing, actions = session(RECAP, INTRO, CREDITS, recent=True, resumed=True, position=20.0)
    assert actions == []
    assert playing.properties()["skip.recap.from"] == "20"
    # Preguntar siempre
    playing, actions = session(RECAP, settings=skipping.Settings("binge", "ask", 10), recent=True)
    assert actions == []


def test_one_jump_over_a_recap_and_the_intro_after_it():
    recap = Mark("recap", 0, 60, True, "theintrodb")
    intro = Mark("intro", 60, 150, True, "theintrodb")
    playing, actions = session(recap, intro, CREDITS, recent=True, binge="theintrodb")
    assert actions == [("seek", 150)]
    assert playing.properties()["skip.undo"] == "intro"
    # The recap skipped and the intro asked: its button where the jump lands, no undo over it
    playing, actions = session(recap, intro, CREDITS, recent=True)
    assert actions == [("seek", 60)]
    values = playing.properties()
    assert values["skip.undo"] == ""
    playing.seeked(60.0, now=1.0)
    assert playing.properties()["skip.intro.from"] == "60"


def test_a_preview_mid_file_gets_its_button():
    preview = Mark("preview", 1200, 1230, True, "theintrodb")
    playing, _ = session(preview, CREDITS)
    assert playing.properties()["skip.preview.from"] == "1200"
    assert playing.pressed("skip", "preview", now=1.0) == [("seek", 1230)]


def test_a_glitch_to_zero_is_ignored():
    playing, _ = session(RECAP, INTRO, CREDITS, recent=True, position=500.0, resumed=True)
    assert playing.tick(500.0, 1.0) == []
    assert playing.tick(0.0, 1.5) == []  # a frame stamped 0: not the recap starting again
    assert playing.tick(501.0, 2.0) == []
    assert playing.position == 501.0


# ----- the next episode -----------------------------------------------------------------------------

def test_the_card_counts_down_on_a_sure_credits_mark():
    playing, _ = session(INTRO, CREDITS)
    values = playing.properties()
    assert (values["next.from"], values["next.until"]) == ("2952", "3061")
    assert values["next.count"] == "10" and values["next.kind"] == "next"
    assert [values["next.c{}".format(j)] for j in (0, 1, 10, 11)] == ["2952", "2953", "2962", ""]
    assert [values["next.n{}".format(j)] for j in (0, 9, 10)] == ["10", "1", ""]
    assert play(playing, 2950.0, 2961.5) == []
    assert play(playing, 2962.0, 2963.0) == [("next",)]


def test_a_pause_holds_the_countdown():
    playing, _ = session(INTRO, CREDITS)
    actions = []
    for second in range(30):  # paused at 2955 for half a minute
        actions += playing.tick(2955.0, float(second))
    assert actions == []
    assert play(playing, 2955.0, 2962.0, now=30.0) == [("next",)]


def test_no_countdown_on_a_probable_mark_and_the_next_at_the_end():
    probable = Mark("credits", 2952, 3060, False, "introdb")
    playing, _ = session(INTRO, probable)
    values = playing.properties()
    assert values["next.from"] == "2952" and values["next.count"] == "" and values["next.c0"] == ""
    assert play(playing, 2950.0, 3058.0) == []
    assert play(playing, 3058.5, 3059.0) == [("next",)]  # 1.5 s before the end


def test_no_countdown_earlier_than_five_minutes_before_the_end():
    early = Mark("credits", 2600, 3060, True, "chapters")
    playing, _ = session(INTRO, early)
    assert playing.properties()["next.count"] == ""


def test_without_credits_the_card_shows_for_the_last_twenty_seconds():
    playing, _ = session(INTRO)
    assert playing.properties()["next.from"] == "3040"
    assert playing.properties()["next.count"] == ""


def test_a_new_season_and_no_card_for_a_film_or_the_last_episode():
    new_season = NEXT._replace(season=3, new_season=True)
    playing, _ = session(CREDITS, following=new_season)
    assert playing.properties()["next.kind"] == "season"
    playing, _ = session(CREDITS, episode=False, following=None)
    assert playing.properties()["next.from"] == ""
    assert play(playing, 3050.0, 3060.0) == []
    playing, _ = session(CREDITS, following=None)
    assert playing.properties()["next.from"] == ""


def test_without_a_mark_the_card_follows_the_dialogue():
    playing, _ = session(INTRO)
    assert playing.properties()["next.from"] == "3040"  # the last 20 s, until it is read
    playing.lines = [(2900.0 + 4 * n, 2902.0 + 4 * n) for n in range(10)]  # the last line ends at 2938 s
    values = playing.properties()
    assert values["next.from"] == "2943" and values["next.count"] == ""  # no countdown without a sure mark
    assert playing.next_in(2950.0) == 3060 - skipping.END_LEAD - 2950.0  # the next starts at the end
    # Words after a long silence at the very end: a scene after the credits, the card after it
    playing.lines = [(2800.0 + 4 * n, 2802.0 + 4 * n) for n in range(10)] + [(3000.0, 3003.0), (3005.0, 3008.0)]
    assert playing.properties()["next.from"] == "3013"


def test_ver_creditos_hides_the_card_and_the_next_starts_at_the_end():
    playing, _ = session(INTRO, CREDITS)
    play(playing, 2950.0, 2955.0)
    playing.pressed("hide")
    values = playing.properties()
    assert values["next.from"] == "" and values["next.c0"] == ""
    assert play(playing, 2955.5, 3058.0) == []
    assert play(playing, 3058.5, 3059.0) == [("next",)]


def test_ver_ahora():
    playing, _ = session(INTRO, CREDITS)
    assert playing.pressed("now") == [("next",)]
    assert playing.pressed("now") == []
    assert play(playing, 2950.0, 3059.0) == []  # asked once


def test_seeks_and_the_card():
    playing, _ = session(INTRO, CREDITS)
    play(playing, 2950.0, 2955.0)
    playing.pressed("hide")
    playing.seeked(2000.0, now=10.0)  # back before the credits: the card comes again with them
    assert playing.properties()["next.from"] == "2952"
    playing.seeked(3000.0, now=11.0)  # into the credits: the countdown counts from there
    values = playing.properties()
    assert values["next.c0"] == "3000" and values["next.c10"] == "3010"
    assert play(playing, 3000.0, 3009.5, now=11.0) == []
    assert play(playing, 3010.0, 3010.0, now=21.0) == [("next",)]


def test_sigues_ahi_asks_instead_and_nothing_follows():
    playing, _ = session(INTRO, CREDITS)
    assert play(playing, 2950.0, 3060.0, still=True) == []
    values = playing.properties()
    assert values["next.kind"] == "still" and values["next.count"] == ""
    # Seguir viendo plays the next one
    assert playing.pressed("now") == [("next",)]


def test_apagar_al_terminar_shows_nothing_and_nothing_follows():
    playing, _ = session(INTRO, CREDITS)
    assert play(playing, 2950.0, 3060.0, sleep=True) == []
    assert playing.properties()["next.from"] == ""


def test_sin_cuenta_atras_plays_nothing_by_itself():
    playing, _ = session(INTRO, CREDITS, settings=skipping.Settings("binge", "recent", 0))
    values = playing.properties()
    assert values["next.from"] == "2952" and values["next.count"] == ""
    assert play(playing, 2950.0, 3060.0) == []


def test_a_scene_after_the_credits_is_never_covered():
    pieces = [Mark("credits", 2900, 2980, True, "theintrodb"), Mark("credits", 3030, 3060, True, "theintrodb")]
    playing, _ = session(INTRO, *pieces)
    values = playing.properties()
    assert values["next.from"] == "3030"  # after the scene, with the credits that follow it
    assert values["seg.credits.end"] == "2980"
    scene_to_the_end = Mark("credits", 2900, 2980, True, "chapters")
    playing, _ = session(INTRO, scene_to_the_end)
    assert playing.properties()["next.from"] == ""
    assert play(playing, 3058.5, 3059.0) == [("next",)]  # the next one still follows it


def test_watched_once_past_a_sure_credits_mark():
    playing, _ = session(INTRO, CREDITS)
    play(playing, 2900.0, 2951.5)
    assert not playing.credits_reached
    play(playing, 2952.0, 2953.0)
    assert playing.credits_reached
    probable, _ = session(INTRO, Mark("credits", 2952, 3060, False, "introdb"))
    play(probable, 2950.0, 3000.0)
    assert not probable.credits_reached


def test_when_to_look_again():
    playing, _ = session(INTRO, CREDITS, binge="chapters")
    assert playing.next_in(100.0) == 18.0  # the intro skips by itself at 118
    playing, _ = session(INTRO, CREDITS)
    assert playing.next_in(100.0) == 2862.0  # the countdown's end, 2962
    assert playing.next_in(2965.0) is None  # nothing ahead: what is due happens at this look


# ----- memory ----------------------------------------------------------------------------------------

def test_the_binge_lasts_a_sitting():
    memory = skipping.Memory()
    memory.arm("s1", "aniskip", now=1000.0)
    assert memory.binge("s1", now=1000.0 + 5 * 3600) == "aniskip"
    assert memory.binge("s1", now=1000.0 + 7 * 3600) is None
    memory.arm("s1", "aniskip", now=1000.0)
    memory.disarm("s1")
    assert memory.binge("s1", now=1001.0) is None


def test_the_episode_before_ended_recently():
    memory = skipping.Memory()
    memory.ended("s1", "e7", now=1000.0)
    assert memory.recent("s1", "e7", now=1000.0 + 11 * 3600)
    assert not memory.recent("s1", "e8", now=1001.0)  # another episode
    assert not memory.recent("s1", "e7", now=1000.0 + 13 * 3600)
    assert memory.trimmed(now=1000.0 + 13 * 3600) == {}
    memory.arm("s2", "chapters", now=1000.0)
    assert set(memory.trimmed(now=1001.0)) == {"s1", "s2"}


def test_back_on_the_undo_lets_it_go():
    playing, _ = session(INTRO, CREDITS, binge="chapters")
    play(playing, 100.0, 125.0)
    assert playing.properties()["skip.undo"] == "intro"
    assert playing.pressed("dismiss") == []
    assert playing.properties()["skip.undo"] == ""
    assert playing.pressed("undo") == []


def test_never_a_jump_back():
    # Fast forward over a whole intro in a binge: it was passed, nothing to skip
    playing, _ = session(INTRO, CREDITS, binge="chapters")
    playing.tick(100.0, 0.0)
    playing.tick(150.0, 0.5)  # out of line: ignored once
    assert playing.tick(250.0, 1.0) == []  # still out of line: taken as where playback is, past the intro
    # Saltar intro in a probable intro's last second goes to its end, not back
    probable = Mark("intro", 118, 208, False, "introdb")
    playing, _ = session(probable, CREDITS)
    playing.seeked(207.5, now=0.0)
    assert playing.pressed("skip", "intro", now=1.0)[0] == ("seek", 208)


def test_resumed_in_the_credits_counts_from_there():
    playing, _ = session(INTRO, CREDITS, resumed=True, position=3000.0)
    values = playing.properties()
    assert values["next.c0"] == "3000" and values["next.c10"] == "3010"
    assert playing.tick(3000.5, 0.5) == []


# ----- the end panel (mockups 38 and 39) --------------------------------------------------------

FILM = 6300.0  # 1 h 45 min
FILM_CREDITS = Mark("credits", 5980, 6300, True, "chapters")


def end(values):
    return [(values["end.from"], values["end.until"]), (values["end.from2"], values["end.until2"])]


def test_the_end_panel_opens_at_a_films_credits():
    playing, _ = session(FILM_CREDITS, episode=False, following=None, length=FILM)
    assert end(playing.properties()) == [("5980", "6301"), ("", "")]
    assert playing.properties()["end.preload"] == "5890"  # its pictures load a minute and a half ahead
    assert playing.properties()["next.from"] == ""  # a film gets no next-episode card
    # A probable mark near the end, while the dialogue is not known: from it (kodyfin.endcredits)
    playing, _ = session(Mark("credits", 5980, 6300, False, "introdb"), episode=False, following=None, length=FILM)
    assert end(playing.properties())[0] == ("5980", "6301")
    # None: 7 % of the film before its end, early rather than late
    playing, _ = session(episode=False, following=None, length=FILM)
    assert end(playing.properties())[0] == ("5859", "6301")
    # Al acabar una película: No mostrar
    playing, _ = session(FILM_CREDITS, episode=False, following=None, length=FILM,
                         settings=skipping.settings({"film_end": "hide"}))
    assert end(playing.properties()) == [("", ""), ("", "")]


def test_only_a_series_last_episode_gets_it():
    playing, _ = session(INTRO, CREDITS)
    assert end(playing.properties())[0] == ("", "")  # the next-episode card instead
    facts = skipping.Facts(True, None, None, False, False, True)
    playing = skipping.Session(plan(INTRO, CREDITS), DEFAULT, facts)
    playing.start(0.0, now=0.0)
    values = playing.properties()
    assert end(values)[0] == ("2952", "3061") and values["next.from"] == ""
    # Not known yet to be the last (the look-up has not answered): nothing
    playing = skipping.Session(plan(INTRO, CREDITS), DEFAULT, skipping.Facts(True, None, None, False, False))
    assert end(playing.properties())[0] == ("", "")


def test_the_end_panel_steps_aside_for_a_scene():
    pieces = [Mark("credits", 5900, 6100, True, "theintrodb"), Mark("credits", 6200, 6300, True, "theintrodb")]
    playing, _ = session(*pieces, episode=False, following=None, length=FILM)
    assert end(playing.properties()) == [("5900", "6100"), ("6200", "6301")]
    # A scene to the end: the panel goes as it starts
    playing, _ = session(Mark("credits", 5900, 6100, True, "chapters"), episode=False, following=None, length=FILM)
    assert end(playing.properties()) == [("5900", "6100"), ("", "")]
    # A probable mark taken, with the plan's scene after it
    playing, _ = session(Mark("credits", 5900, 6100, False, "introdb"), episode=False, following=None, length=FILM)
    assert end(playing.properties()) == [("5900", "6100"), ("", "")]


def test_the_end_panel_follows_the_dialogue_without_a_sure_mark():
    playing, _ = session(episode=False, following=None, length=FILM)
    assert end(playing.properties())[0] == ("5859", "6301")  # the share of the length, until it is read
    # The last line ends at 5954 s: the credits 5 s after it; a scene with words at the very end
    playing.lines = [(5900.0 + 4 * n, 5902.0 + 4 * n) for n in range(14)] + [(6270.0, 6272.0), (6275.0, 6280.0)]
    values = playing.properties()
    assert end(values) == [("5959", "6260"), ("6285", "6301")]
    assert values["end.preload"] == "5869"
    # A probable mark soon after the last line says where exactly; one from the chapters always
    playing, _ = session(Mark("credits", 5990, 6300, False, "theintrodb"), episode=False, following=None,
                         length=FILM)
    playing.lines = [(5900.0 + 4 * n, 5902.0 + 4 * n) for n in range(14)]
    assert end(playing.properties())[0] == ("5990", "6301")
    playing, _ = session(Mark("credits", 5800, 6300, False, "chapters"), episode=False, following=None, length=FILM)
    playing.lines = [(5900.0 + 4 * n, 5902.0 + 4 * n) for n in range(14)]
    assert end(playing.properties())[0] == ("5800", "6301")
    # A sure mark goes first, whatever the dialogue says
    playing, _ = session(FILM_CREDITS, episode=False, following=None, length=FILM)
    playing.lines = [(5900.0 + 4 * n, 5902.0 + 4 * n) for n in range(14)]
    assert end(playing.properties())[0] == ("5980", "6301")


def test_a_series_last_episode_without_a_mark_follows_its_dialogue_else_its_last_minute():
    facts = skipping.Facts(True, None, None, False, False, True)
    playing = skipping.Session(plan(INTRO), DEFAULT, facts)
    playing.start(0.0, now=0.0)
    assert end(playing.properties())[0] == ("3000", "3061")
    playing.lines = [(2900.0 + 4 * n, 2902.0 + 4 * n) for n in range(10)]
    assert end(playing.properties())[0] == ("2943", "3061")


def test_back_hides_the_end_panel_until_a_seek_before_it():
    playing, _ = session(FILM_CREDITS, episode=False, following=None, length=FILM)
    playing.pressed("endhide")
    assert end(playing.properties())[0] == ("", "")
    playing.seeked(6100.0, now=5.0)  # still in the credits: it stays hidden
    assert end(playing.properties())[0] == ("", "")
    playing.seeked(3000.0, now=6.0)
    assert end(playing.properties())[0] == ("5980", "6301")


def test_the_film_end_setting_is_read():
    assert DEFAULT.film_end is True
    assert skipping.settings({"film_end": "hide"}).film_end is False
    assert skipping.settings({"film_end": "maybe"}).film_end is True


def test_the_next_episode_past_filler(spanish):
    """Mockup 124: the card's next episode is the one past the filler, its quiet line saying so."""
    image = lambda item_id, kind, tag, **size: "img://" + item_id  # noqa: E731
    canon = {"Id": "e48", "Name": "La isla del faro", "ParentIndexNumber": 3, "IndexNumber": 48,
             "RunTimeTicks": 24 * 60 * 10 ** 7, "ImageTags": {"Primary": "t48"}, "UserData": {}}
    playing_now = {"Id": "e44", "ParentIndexNumber": 3, "IndexNumber": 44}
    upcoming = skipping.next_of(canon, playing_now, spanish, image, skipped="Relleno saltado: E45–E47")
    assert upcoming.line == "T3 · E48 · 24 min" and upcoming.skipped == "Relleno saltado: E45–E47"
    assert upcoming.new_season is False
    assert skipping.next_of(canon, playing_now, spanish, image).skipped == ""
    assert NEXT.skipped == ""  # made before the field, as the service's old values were
    # An extra the server could not number: its length alone, never 'TNone · ENone'
    extra = dict(canon, Id="extra-12", ParentIndexNumber=None, IndexNumber=None)
    upcoming = skipping.next_of(extra, playing_now, spanish, image)
    assert upcoming.line == "24 min" and upcoming.season is None and upcoming.new_season is False
