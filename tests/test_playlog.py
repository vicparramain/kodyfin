"""kodyfin.playlog: the service's own record of each play's start, stop and minutes watched."""

from kodyfin import playlog


def test_a_play_counts_its_time_unpaused_and_ends_when_another_title_starts():
    tracker = playlog.Tracker()
    assert tracker.tick("a1", True, 1000, 10.0) is None
    for step in range(1, 121):  # two minutes playing, a look every second
        assert tracker.tick("a1", True, 1000 + step, 10.0 + step) is None
    for step in range(121, 181):  # a minute paused
        tracker.tick("a1", False, 1000 + step, 10.0 + step)
    entry = tracker.tick("b2", True, 1200, 210.0)
    assert entry == {"id": "a1", "start": 1000, "stop": 1180, "minutes": 2.0}
    assert tracker.item == "b2" and tracker.seconds == 0.0


def test_a_gap_between_two_looks_adds_little_and_a_short_play_is_not_noted():
    tracker = playlog.Tracker()
    tracker.tick("a1", True, 0, 0.0)
    tracker.tick("a1", True, 3600, 3600.0)  # the device slept between two looks
    assert tracker.seconds == playlog.STEP_MOST
    assert tracker.stop() is None  # 5 s: too little
    assert tracker.tick(None, False, 10, 10.0) is None


def test_the_file_keeps_a_line_a_play_reads_by_start_and_drops_the_old(tmp_path):
    path = str(tmp_path / "log" / playlog.FILENAME)
    old = {"id": "a1", "start": 100, "stop": 200, "minutes": 1.5}
    new = {"id": "b2", "start": 10 ** 6, "stop": 10 ** 6 + 60, "minutes": 1.0}
    playlog.append(path, new)
    playlog.append(path, old)
    with open(path, "a", encoding="utf-8") as log:
        log.write("not json\n{\"id\": 3}\n")
    assert playlog.read(path) == [old, new]
    assert playlog.read(path, since=1000) == [new]
    assert playlog.read(path, until=1000) == [old]
    assert playlog.prune(path, now=10 ** 6, keep_days=1) == 3  # the old play and the two bad lines
    assert playlog.read(path) == [new]
    assert playlog.prune(path, now=10 ** 6, keep_days=1) == 0
    assert playlog.read(str(tmp_path / "none.jsonl")) == []
