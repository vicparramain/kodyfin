from kodyfin import segments
from kodyfin.segments import Mark

T = segments.TICKS_PER_SECOND
LENGTH = 1477.059  # the file plays 24:37, as an anime episode with a preview after its ending


def chapter(start, name):
    return {"StartPositionTicks": int(start * T), "Name": name}


# ----- the sources -----------------------------------------------------------------------------

def test_the_servers_segments_are_sure():
    found = segments.from_jellyfin([{"Type": "Intro", "StartTicks": 42 * T, "EndTicks": 112 * T},
                                    {"Type": "Outro", "StartTicks": 3010 * T, "EndTicks": 3120 * T},
                                    {"Type": "Commercial", "StartTicks": 10 * T, "EndTicks": 20 * T},
                                    {"Type": "Recap", "StartTicks": "x", "EndTicks": 5}])
    assert found == [Mark("intro", 42, 112, True, "jellyfin"), Mark("credits", 3010, 3120, True, "jellyfin")]


def test_chapter_names_as_releases_write_them():
    for name in ("Intro", "OP", "Opening 2", "Opening-1", "Skip Intro", "opening credits"):
        assert segments.chapter_kind(name) == "intro", name
    for name in ("Credits", "ED", "Ending", "End Credits", "Créditos", "Outro"):
        assert segments.chapter_kind(name) == "credits", name
    for name in ("Recap", "Previously on Orilla Norte", "Resumen"):
        assert segments.chapter_kind(name) == "recap", name
    for name in ("Preview", "Next Episode Preview", "NEP", "Avance"):
        assert segments.chapter_kind(name) == "preview", name
    for name in ("Part 01", "Chapter 3", "Prologue", "Introduction to the case", "", None, "Opening Scene"):
        assert segments.chapter_kind(name) is None, name


def test_chapters_are_sure_in_a_full_set():
    full = segments.from_chapters([chapter(0, "Part 01"), chapter(121.5, "Intro"), chapter(209.2, "Part 02"),
                                   chapter(1334.5, "Credits")], LENGTH)
    assert full == [Mark("intro", 121.5, 209.2, True, "chapters"), Mark("credits", 1334.5, LENGTH, True, "chapters")]
    # Two chapters only: a release that kept a mark or two, probable
    few = segments.from_chapters([chapter(0, "Part 01"), chapter(1348.5, "Credits")], LENGTH)
    assert few == [Mark("credits", 1348.5, LENGTH, False, "chapters")]
    # Adjacent chapters of one kind join
    joined = segments.from_chapters([chapter(0, "Prologue"), chapter(60, "OP"), chapter(100, "Opening 2"),
                                     chapter(150, "Part A")], 1400)
    assert joined == [Mark("intro", 60, 150, True, "chapters")]


def test_theintrodb_trusts_its_matched_release(fixture):
    answer = fixture("segments/theintrodb_episode")
    found = segments.from_theintrodb(answer, LENGTH)
    # Release matched (1477.1 s against 1477.059) with 3 and 2 submissions: sure; the recap with
    # end 0 is TheIntroDB's "no segment"; credits ending at null run to the file's end
    assert found == [Mark("intro", 121.4, 208.6, True, "theintrodb"),
                     Mark("credits", 1334.5, LENGTH, True, "theintrodb")]
    # Another release, or a single submission: probable
    assert not any(m.sure for m in segments.from_theintrodb(answer, 1500.0))
    answer["intro"][0]["submission_count"] = 1
    assert not segments.from_theintrodb(answer, LENGTH)[0].sure
    # A recap starting at null starts with the file
    two = segments.from_theintrodb(fixture("segments/theintrodb_two_pieces"), 3062.0)
    assert two[0] == Mark("recap", 0.0, 52.0, True, "theintrodb")
    assert [m.start for m in two if m.kind == "credits"] == [2900.0, 3030.0]


def test_introdb_is_probable(fixture):
    found = segments.from_introdb(fixture("segments/introdb_episode"))
    assert found == [Mark("intro", 120.996, 211.002, False, "introdb"),
                     Mark("credits", 1332.998, 1423.005, False, "introdb")]
    movie = fixture("segments/introdb_movie")
    assert segments.introdb_scene(movie) == (7200.0, 7262.0)
    assert segments.introdb_scene(fixture("segments/introdb_episode")) is None


def test_aniskip_trusts_the_same_length(fixture):
    found = segments.from_aniskip(fixture("segments/aniskip_episode"), LENGTH)
    # An ending sung over the story (mixed-ed) gets no mark: skipping it skips the story
    assert found == [Mark("intro", 121.5, 208.5, True, "aniskip"), Mark("credits", 1334.45, 1477.163, True, "aniskip")]
    other = segments.from_aniskip(fixture("segments/aniskip_other_release"), LENGTH)
    assert [m.sure for m in other] == [False, False]


def test_the_series_agrees_on_its_credits():
    assert segments.from_series([92.0, 95.5, 93.0], 1440.0) == Mark("credits", 1440.0 - 93.0, 1440.0, False, "series")
    assert segments.from_series([92.0], 1440.0) is None
    assert segments.from_series([92.0, 140.0], 1440.0) is None  # they do not agree


# ----- the rules ---------------------------------------------------------------------------------

def test_marks_that_cannot_be_right_are_dropped():
    def ok(kind, start, end, length=2700.0):
        return segments.plausible(Mark(kind, start, end, True, "introdb"), length)

    assert ok("intro", 60, 150)
    assert not ok("intro", 60, 62)  # a 2 s intro
    assert not ok("intro", 60, 300)  # over 3 minutes
    assert not ok("intro", 2000, 2090)  # in the last 40 %
    assert not ok("recap", 0, 300)  # over 4 minutes
    assert not ok("credits", 2690, 2695)  # 5 s of credits
    assert not ok("credits", 2650, 2710)  # past the file's end, another release
    assert ok("credits", 2650, 2701.5).end == 2700.0  # a little past it: cut at the end
    assert not ok("credits", 2800, 2900)
    assert not ok("intro", 60, 150, length=0)


def test_the_surest_mark_wins_and_agreement_makes_it_sure(fixture):
    introdb = segments.from_introdb(fixture("segments/introdb_episode"))
    aniskip = segments.from_aniskip(fixture("segments/aniskip_episode"), LENGTH)
    plan = segments.plan(introdb + aniskip, LENGTH)
    # AniSkip's matched release is sure; IntroDB's intro ends 2.5 s away from it, so it stays
    # probable and AniSkip's wins. Their credits agree on the start: IntroDB's is sure too and
    # comes first in the sources' order, with the longest end of the two
    assert plan.marks["intro"] == Mark("intro", 121.5, 208.5, True, "aniskip")
    assert plan.marks["credits"] == Mark("credits", 1332.998, LENGTH, True, "introdb")
    assert plan.scene is None
    # Alone, IntroDB's mark stays probable, and its credits end 54 s before the end: a scene
    alone = segments.plan(introdb, LENGTH)
    assert not alone.marks["intro"].sure
    assert alone.scene == (1423.005, LENGTH)
    # Chapters in a full set beat the databases
    chapters = segments.from_chapters([chapter(0, "Part 01"), chapter(121.5, "Intro"), chapter(209.2, "Part 02"),
                                       chapter(1334.5, "Credits")], LENGTH)
    assert segments.plan(introdb + chapters, LENGTH).marks["intro"].source == "chapters"


def test_two_probable_sources_that_agree_are_sure(fixture):
    introdb = segments.from_introdb(fixture("segments/introdb_episode"))
    other = [Mark("intro", 122.0, 212.5, False, "theintrodb")]
    assert segments.plan(introdb + other, LENGTH).marks["intro"].sure
    far = [Mark("intro", 125.0, 212.5, False, "theintrodb")]
    assert not segments.plan(introdb + far, LENGTH).marks["intro"].sure


def test_a_preview_after_the_credits_counts_as_credits():
    plan = segments.plan([Mark("credits", 1330, 1420, True, "theintrodb"),
                          Mark("preview", 1421, 1476, True, "theintrodb")], 1477.0)
    assert "preview" not in plan.marks
    assert plan.marks["credits"].end == 1476
    assert plan.scene is None
    # Elsewhere a preview keeps its button (Saltar avance)
    plan = segments.plan([Mark("preview", 0, 30, True, "theintrodb"), Mark("credits", 1330, 1477, True, "theintrodb")],
                         1477.0)
    assert plan.marks["preview"].start == 0


def test_a_scene_after_the_credits_is_kept_apart(fixture):
    pieces = segments.from_theintrodb(fixture("segments/theintrodb_two_pieces"), 3062.0)
    plan = segments.plan(pieces, 3062.0)
    assert plan.marks["credits"] == Mark("credits", 2900.0, 2980.0, True, "theintrodb")
    assert plan.scene == (2980.0, 3030.0)
    assert plan.tail == (3030.0, 3062.0)
    # A film's post-credits scene from IntroDB
    movie = fixture("segments/introdb_movie")
    film = segments.plan(segments.from_introdb(movie), 7380.0, scene=segments.introdb_scene(movie))
    assert film.scene == (7200.0, 7262.0)
    # The bar cuts the credits where the scene plays, and marks the tail after it
    assert segments.ranges(plan) == "0.00,1.70,3.85,6.79,94.71,97.32,98.95,100.00"


def test_landing():
    sure = Mark("intro", 120, 210, True, "chapters")
    assert segments.landing(sure) == 210
    assert segments.landing(sure._replace(sure=False)) == 209  # a second before a probable end
    assert segments.landing(Mark("recap", 0, 40, True, "theintrodb"), length=41) == 39  # 2 s clear of the end


def test_credits_distance_for_the_series():
    plan = segments.plan([Mark("credits", 1330, 1440, True, "aniskip")], 1440.0)
    assert segments.credits_distance(plan) == 110.0
    guessed = segments.plan([Mark("credits", 1330, 1440, False, "series")], 1440.0)
    assert segments.credits_distance(guessed) is None
    assert segments.credits_distance(segments.EMPTY) is None


# ----- the seek bar -------------------------------------------------------------------------------

RUNTIME = 3060.0  # 51:00, as mockup 65's first bars


def bar_plan():
    return segments.plan([Mark("recap", 0, 52, True, "chapters"), Mark("intro", 118, 208, True, "chapters"),
                          Mark("credits", 2952, 3060, True, "chapters")], RUNTIME)


def test_ranges_as_mockup_65():
    found = segments.ranges(bar_plan())
    assert found == "0.00,1.70,3.86,6.80,96.47,100.00"
    assert segments.is_ranges(found)
    assert segments.ranges(segments.EMPTY) == ""


def test_one_label_at_the_start():
    plan = bar_plan()
    # Before the intro, in the recap: the recap; after it the intro ahead; inside the intro, the
    # intro; past both, the last one passed
    assert segments.label(plan, 10).kind == "recap"
    assert segments.label(plan, 60) == segments.Label("intro", 67, 118, 208)  # 118 s of 3060 at 1728 px
    assert segments.label(plan, 161).kind == "intro"
    assert segments.label(plan, 1500).kind == "intro"
    assert segments.label(segments.EMPTY, 10) == segments.NO_LABEL
    late = segments.plan([Mark("preview", 1700, 1730, True, "theintrodb")], 1800.0)
    assert segments.label(late, 0).offset == segments.BAR_WIDTH - segments.LABEL_ROOM


def test_bits_rebuild_the_offset():
    for offset in (0, 1, 23, 1023, 1024, 1568, 1728):
        flags = segments.bits(offset)
        assert len(flags) == segments.BITS
        assert sum(2 ** k for k, on in enumerate(flags) if on) == offset
    assert segments.bits(-5) == [False] * segments.BITS


def test_only_plain_numbers_reach_the_skin():
    assert segments.is_ranges("")
    assert segments.is_ranges("0.00,1.50,90,100")
    for bad in ("1.5", "1,2,3", "a,b", "1,nan", "-1,2", "1e2,3", " 1,2", "5,1", "1,,2,3"):
        assert not segments.is_ranges(bad), bad


def test_the_segment_playing_and_its_time_left():
    plan = bar_plan()
    assert segments.current(plan, 161) == ("intro", 47)  # "Intro · termina en 0:47", as mockup 61
    assert segments.current(plan, 10.5) == ("recap", 42)
    assert segments.current(plan, 3000) == (None, 0)  # credits get the card, not the button
    assert segments.current(plan, 60) == (None, 0)
