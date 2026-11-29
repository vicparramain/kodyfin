from kodyfin import segmentcache


class Clock(object):
    def __init__(self):
        self.now = 1000000.0

    def __call__(self):
        return self.now


def aniskip(start, length):
    return {"results": [{"interval": {"startTime": start, "endTime": length}, "skipType": "ed",
                         "episodeLength": length}]}


def test_answers_keep_by_what_they_found(tmp_path):
    clock = Clock()
    cache = segmentcache.Cache(str(tmp_path / "segments.json"), clock=clock)
    cache.put("ep1", 1477.0, "introdb", "found", {"intro": {"start_ms": 1000, "end_ms": 90000}}, series="s1")
    cache.put("ep1", 1477.0, "aniskip", "none")
    cache.put("ep1", 1477.0, "theintrodb", "failed")
    assert set(cache.answers("ep1", 1477.5)) == {"introdb", "aniskip", "theintrodb"}
    clock.now += 2 * 3600  # a failure is asked again after an hour
    assert set(cache.answers("ep1", 1477.0)) == {"introdb", "aniskip"}
    clock.now += 3 * 86400  # nothing found: three days
    assert set(cache.answers("ep1", 1477.0)) == {"introdb"}
    clock.now += 30 * 86400  # found: thirty days
    assert cache.answers("ep1", 1477.0) == {}


def test_each_file_of_an_item_keeps_its_own(tmp_path):
    cache = segmentcache.Cache(str(tmp_path / "segments.json"))
    cache.put("ep1", 1477.0, "introdb", "none")
    assert set(cache.answers("ep1", 1479.4)) == {"introdb"}  # the same file, measured otherwise
    assert cache.answers("ep1", 1490.0) == {}  # another version of the episode
    cache.put("ep1", 1490.0, "aniskip", "none")
    assert set(cache.answers("ep1", 1490.0)) == {"aniskip"}
    assert set(cache.answers("ep1", 1477.0)) == {"introdb"}


def test_saved_and_read_again(tmp_path):
    path = str(tmp_path / "profile" / "segments.json")
    clock = Clock()
    cache = segmentcache.Cache(path, clock=clock)
    cache.put("ep1", 1477.0, "aniskip", "found", aniskip(1334.0, 1477.0), series="s1")
    cache.put("ep2", 1440.0, "theintrodb", "failed", series="s1")
    clock.now += 7200
    cache.save()  # the expired failure goes, and its item with it
    again = segmentcache.Cache(path, clock=clock)
    assert set(again.answers("ep1", 1477.0)) == {"aniskip"}
    assert again.answers("ep2", 1440.0) == {}
    # A file that cannot be read is an empty cache
    (tmp_path / "bad.json").write_text("{", encoding="utf-8")
    assert segmentcache.Cache(str(tmp_path / "bad.json")).answers("ep1", 1477.0) == {}


def test_the_series_other_episodes_say_where_credits_start(tmp_path):
    cache = segmentcache.Cache(str(tmp_path / "segments.json"))
    cache.put("ep1", 1440.0, "aniskip", "found", aniskip(1348.0, 1440.0), series="s1")
    cache.put("ep2", 1441.0, "aniskip", "found", aniskip(1350.0, 1441.0), series="s1")
    cache.put("ep3", 1500.0, "aniskip", "found", aniskip(1400.0, 1500.0), series="other")
    cache.put("ep4", 1442.0, "aniskip", "none", series="s1")
    assert sorted(cache.series_distances("s1", exclude="ep4")) == [91.0, 92.0]
    # The episode with nothing of its own gets them as a probable mark
    plan = segmentcache.plan_from(cache.answers("ep4", 1442.0), 1442.0, cache.series_distances("s1", exclude="ep4"))
    credits = plan.marks["credits"]
    assert (credits.source, credits.sure, round(credits.start)) == ("series", False, 1350)


def test_plan_from_every_source():
    answers = {
        "chapters": ("found", [{"StartPositionTicks": 0, "Name": "Part 01"},
                               {"StartPositionTicks": 1215000000, "Name": "Intro"},
                               {"StartPositionTicks": 2092000000, "Name": "Part 02"},
                               {"StartPositionTicks": 13345000000, "Name": "Credits"}]),
        "jellyfin": ("none", None),
        "introdb": ("found", {"recap": {"start_ms": 0, "end_ms": 30000}}),
        "theintrodb": ("failed", None),
    }
    plan = segmentcache.plan_from(answers, 1477.0)
    assert [plan.marks[kind].source for kind in ("recap", "intro", "credits")] == ["introdb", "chapters", "chapters"]


def test_a_file_written_meanwhile_is_read_again(tmp_path):
    import os
    path = str(tmp_path / "segments.json")
    first = segmentcache.Cache(path)
    first.put("ep1", 1477.0, "introdb", "none")
    first.save()
    other = segmentcache.Cache(path)
    other.put("ep2", 1440.0, "aniskip", "none")
    other.save()
    os.utime(path, (1, 1))  # another time than the one the first cache wrote
    assert set(first.answers("ep2", 1440.0)) == {"aniskip"}


def test_where_a_title_in_seguir_viendo_has_its_credits(tmp_path):
    cache = segmentcache.Cache(str(tmp_path / "segments.json"))
    cache.put("ep1", 1440.0, "aniskip", "found", aniskip(1348.0, 1440.0), series="s1")
    cache.put("ep3", 1441.0, "aniskip", "found", aniskip(1350.0, 1441.0), series="s1")

    def item(item_id, seconds, series=None):
        return dict({"Id": item_id, "RunTimeTicks": int(seconds * 10 ** 7)},
                    **({"Type": "Episode", "SeriesId": series} if series else {"Type": "Movie"}))
    # Its own marks, found for the file the server describes (within a few seconds of it)
    assert round(segmentcache.credits_start(cache, item("ep1", 1441.0, "s1"))) == 1348
    # An episode with nothing of its own: where its series' other episodes have theirs
    assert round(segmentcache.credits_start(cache, item("ep2", 1442.0, "s1"))) == 1350
    # Nothing known, or no length
    assert segmentcache.credits_start(cache, item("film", 5700.0)) is None
    assert segmentcache.credits_start(cache, {"Id": "ep1", "Type": "Episode", "SeriesId": "s1"}) is None
