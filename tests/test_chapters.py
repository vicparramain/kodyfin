from kodyfin import chapters, watching


def test_marks_where_chapters_start():
    # Kodi's Player.Chapters: start,end pairs in percent; the first starts the bar
    label = "0.00000,8.48214,8.48214,18.75000,18.75000,100.00000"
    assert chapters.starts(label) == [0.0, 8.482, 18.75]
    assert chapters.marks(label) == "8.424,8.540,18.692,18.808"
    # Kodi left the last chapter's pair out (six chapters, five pairs): its start is the last end
    kodi = "0.00000,15.00000,15.00000,30.00000,30.00000,53.33333,53.33333,71.66666,71.66666,86.66666"
    assert chapters.starts(kodi) == [0.0, 15.0, 30.0, 53.333, 71.667, 86.667]
    # Numbers only, as std::stof reads them
    assert all(float(part) >= 0 for part in chapters.marks(label).split(","))


def test_chapters_of_segments_are_their_bands():
    label = "0.00000,8.48214,8.48214,18.75000,18.75000,100.00000"
    # The intro's band runs 8.48 to 18.75: its chapter starts are not ticks
    assert chapters.marks(label, segments=[8.48, 18.75]) == ""
    assert chapters.marks(label, segments=[8.48]) == "18.692,18.808"


def test_no_marks_without_chapters():
    assert chapters.marks("") == ""
    assert chapters.marks("0.0,100.0") == ""
    assert chapters.marks("garbage") == ""
    # A chapter that starts at the very end draws nothing
    assert chapters.marks("0,99.95,99.95,100") == ""


def test_chapter_jumps():
    assert chapters.jump(1, 6, forward=True)
    assert not chapters.jump(6, 6, forward=True)  # Kodi would step 10 minutes instead
    assert chapters.jump(1, 6, forward=False)
    assert not chapters.jump(0, 0, forward=True)
    assert not chapters.jump(1, 1, forward=False)


def test_the_third_episode_in_a_row_asks():
    streak = watching.Streak()
    streak.started("e1", now=0, idle=5)  # started by hand
    assert not streak.asking(now=2900, idle=2905)
    streak.next_known("e2")
    streak.started("e2", now=3000, idle=3010)
    assert not streak.asking(now=5900, idle=5910)
    streak.next_known("e3")
    streak.started("e3", now=6000, idle=6010)
    assert streak.asking(now=8900, idle=8910)  # the third: its end asks
    assert not streak.asking(now=8900, idle=30)  # a key during it: they are there


def test_a_key_or_another_item_breaks_the_chain():
    streak = watching.Streak()
    streak.started("e1", now=0, idle=0)
    streak.next_known("e2")
    streak.started("e2", now=3000, idle=1200)  # a key pressed during e1
    assert streak.count == 0
    streak.next_known("e3")
    streak.started("e3", now=6000, idle=6000)
    streak.next_known("e4")
    streak.started("x9", now=9000, idle=9000)  # not the episode that follows
    assert streak.count == 0 and not streak.asking(now=9500, idle=9500)


def test_stops_at_the_end():
    assert watching.at_end(2999, 3000)
    assert not watching.at_end(2990, 3000)
    assert not watching.at_end(10, 0)
