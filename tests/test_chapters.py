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


def test_kodi_22_names_its_chapters():
    answer = {"chapters": [{"index": 1, "name": "Intro", "time": 0}, {"index": 2, "name": "Chapter 02", "time": 45},
                           {"index": 3, "name": "La niebla", "time": 90}, {"index": 4, "time": 160}]}
    found = chapters.listed(answer, "", 300)
    assert found == [(0.0, "Intro"), (45.0, "Chapter 02"), (90.0, "La niebla"), (160.0, "")]
    rows = chapters.panel(found, "Capítulo {number}")
    assert rows["ccount"] == "4"
    # A name that is only a number (or none) says "Capítulo N"
    assert [rows["c{}".format(n)] for n in range(1, 5)] == ["Intro", "Capítulo 2", "La niebla", "Capítulo 4"]
    assert [rows["c{}.time".format(n)] for n in range(1, 5)] == ["0:00", "0:45", "1:30", "2:40"]
    assert rows["c2.start"] == "45.000" and rows["c5"] == "" and rows["c50.start"] == ""
    assert len(rows) == 1 + 3 * chapters.ROWS


def test_kodi_21_gives_the_starts_alone():
    # Kodi 21 has no Player.GetChapters: the starts in percent of the length, Kodi's last pair left out
    label = "0.00000,15.00000,15.00000,30.00000,30.00000,53.33333,53.33333,71.66666,71.66666,86.66666"
    found = chapters.listed(None, label, 300)
    assert [round(start) for start, _ in found] == [0, 45, 90, 160, 215, 260]
    assert all(name == "" for _, name in found)
    assert chapters.panel(found, "Capítulo {number}")["c6"] == "Capítulo 6"


def test_fewer_than_two_chapters_list_none():
    assert chapters.listed({"chapters": [{"index": 1, "name": "Uno", "time": 0}]}, "", 100) == []
    assert chapters.listed({}, "", 0) == []
    assert chapters.panel([], "Capítulo {number}")["ccount"] == ""


def test_names_that_only_number_a_chapter():
    for name in ("Chapter 1", "chapter 01", "Capítulo 3", "Kapitel 12", "Ch. 2", "00:05:12.000", "1:02:03", "7"):
        assert chapters.panel([(0, name), (10, "Otro")], "C{number}")["c1"] == "C1", name
    for name in ("Créditos", "Chapter One", "El capítulo 3 de la vida", "1984"):
        assert chapters.panel([(0, name), (10, "Otro")], "C{number}")["c1"] == name, name
    assert chapters.clock(3725) == "1:02:05" and chapters.clock(59.9) == "0:59"


def test_a_long_name_ends_in_whole_words():
    from kodyfin import fit
    name = "La batalla de los cinco ejércitos y lo que vino después"
    shown = chapters.panel([(0, name), (10, "Otro")], "C{number}")["c1"]
    assert shown.endswith(fit.ELLIPSIS) and name.startswith(shown[:-1].rstrip())
    assert fit.width(shown, *chapters.NAME[:2]) <= chapters.NAME[2]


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
