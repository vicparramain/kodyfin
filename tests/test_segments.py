from kodyfin import segments

T = segments.TICKS_PER_SECOND
RUNTIME = 52 * 60  # an episode of 52 minutes, as in mockup 07


def segment(kind, start, end):
    return {"Type": kind, "StartTicks": start * T, "EndTicks": end * T}


def test_intro_and_credits_as_in_mockup_07():
    found = segments.marks([segment("Intro", 42, 112), segment("Outro", 3010, 3120)], RUNTIME)
    assert found.ranges == "1.35,3.59,96.47,100.00"
    assert found.label == "intro"
    assert found.offset == 23  # px from the bar's start: the mockup's INTRO at 96 + 23
    assert found.credits
    assert segments.is_ranges(found.ranges)


def test_nothing_to_mark():
    assert segments.marks([], RUNTIME) == segments.NONE
    assert segments.marks(None, RUNTIME) == segments.NONE
    assert segments.marks([segment("Intro", 10, 20)], 0) == segments.NONE
    assert segments.marks([segment("Commercial", 10, 20), segment("Unknown", 30, 40)], RUNTIME).ranges == ""


def test_the_first_recap_or_intro_gets_the_label():
    found = segments.marks([segment("Intro", 120, 180), segment("Recap", 0, 60)], RUNTIME)
    assert found.label == "recap"
    assert found.offset == 0
    assert not found.credits
    assert found.ranges == "0.00,1.92,3.85,5.77"


def test_overlaps_merge_and_marks_stay_on_the_bar():
    found = segments.marks([segment("Recap", 0, 70), segment("Intro", 60, 120), segment("Outro", 3000, 4000),
                            segment("Preview", 3100, 3200)], RUNTIME)
    assert found.ranges == "0.00,3.85,96.15,100.00"
    assert segments.is_ranges(found.ranges)


def test_broken_segments_are_skipped():
    found = segments.marks([{"Type": "Intro", "StartTicks": "x", "EndTicks": 5}, segment("Intro", 50, 40),
                            {"Type": "Outro"}, segment("Outro", 3000, 3100)], RUNTIME)
    assert found.ranges == "96.15,99.36"
    assert found.label == ""
    assert found.credits


def test_a_label_near_the_end_keeps_clear_of_the_credits_label():
    found = segments.marks([segment("Intro", 3100, 3110)], RUNTIME)
    assert found.offset == segments.BAR_WIDTH - segments.LABEL_ROOM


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
    found = [segment("Recap", 0, 40), segment("Intro", 42, 112), segment("Outro", 3010, 3120),
             segment("Commercial", 200, 260)]
    assert segments.current(found, 84) == ("intro", 28)  # "Intro · termina en 0:28", as in mockup 07
    assert segments.current(found, 10.5) == ("recap", 30)
    assert segments.current(found, 3100) == ("outro", 20)
    assert segments.current(found, 41) == (None, 0)
    assert segments.current(found, 230) == (None, 0)
    assert segments.current([], 10) == (None, 0)
    assert segments.current([{"Type": "Intro", "StartTicks": "x"}], 10) == (None, 0)
