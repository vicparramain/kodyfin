import datetime
import json

import pytest

from kodyfin import filler
from kodyfin.segmentsources import AnimeMap

NOW = datetime.datetime(2026, 11, 30, 12, 0, tzinfo=datetime.timezone.utc).timestamp()
DAY = 86400


def weekly(start, count, step=7):
    first = datetime.date.fromisoformat(start)
    return [(first + datetime.timedelta(days=step * n)).isoformat() for n in range(count)]


def mal_list(dates, filler_numbers=(), recap_numbers=(), now=NOW):
    """A cache entry as Jikan's answers make it: dates by episode number (None for none)."""
    episodes = [(n, day, n in filler_numbers, n in recap_numbers) for n, day in enumerate(dates, 1)]
    return filler.entry_of(filler.FOUND, episodes, now=now)


def episode(item_id, season, number, date):
    return {"Id": item_id, "ParentIndexNumber": season, "IndexNumber": number,
            "PremiereDate": date + "T15:00:00.0000000Z" if date else None}


def server_days(dates, shift=-1):
    """The server's air dates are often a day off MyAnimeList's (time zones)."""
    return [(datetime.date.fromisoformat(day) + datetime.timedelta(days=shift)).isoformat() for day in dates]


# ----- Jikan ------------------------------------------------------------------------------------

def test_a_page_of_episodes(fixture):
    episodes, more = filler.read_page(fixture("jikan/episodes_page1"))
    assert more is True
    assert episodes[0] == (1, "2019-04-05", False, False)
    assert episodes[2] == (3, "2019-04-19", True, False)
    last, more = filler.read_page(fixture("jikan/episodes_page2"))
    assert more is False
    assert last[0] == (5, "2019-05-03", False, True)
    assert last[1] == (6, None, False, False)  # no air date
    assert filler.read_page({"data": [{"mal_id": "x"}, "nothing", {"mal_id": 0}]}) == ([], False)


def test_jikan_paged_and_paced(fixture):
    pages = {filler.jikan_url(990001, 1): fixture("jikan/episodes_page1"),
             filler.jikan_url(990001, 2): fixture("jikan/episodes_page2")}
    asked, paced = [], []

    def get(url, timeout):
        asked.append(url)
        return 200, pages[url]

    entry, requests = filler.fetch(990001, get=get, pace=lambda: paced.append(1) and False, now=NOW)
    assert requests == 2 and len(paced) == 2
    assert asked == ["https://api.jikan.moe/v4/anime/990001/episodes?page=1",
                     "https://api.jikan.moe/v4/anime/990001/episodes?page=2"]
    assert entry["state"] == "found" and entry["at"] == int(NOW)
    assert entry["aired"][:3] == ["2019-04-05", "2019-04-12", "2019-04-19"] and entry["aired"][5] is None
    assert entry["filler"] == [3, 4] and entry["recap"] == [5]
    assert entry["airing"] is False  # its last episode aired in 2019


@pytest.mark.parametrize("answer,state", [
    ((404, {"status": 404}), "none"),
    ((429, {"status": 429, "type": "RateLimitException"}), "limited"),
    ((500, None), "failed"),
    ((503, None), "failed"),
    ((200, ["not", "an", "answer"]), "failed"),
])
def test_jikan_answers(answer, state):
    entry, requests = filler.fetch(1, get=lambda url, timeout: answer, now=NOW)
    assert entry["state"] == state and requests == 1
    assert "aired" not in entry


def test_jikan_unreachable_or_empty(fixture):
    def down(url, timeout):
        raise OSError("timed out")
    assert filler.fetch(1, get=down, now=NOW)[0]["state"] == "failed"
    assert filler.fetch(1, get=lambda url, timeout: (200, fixture("jikan/episodes_empty")), now=NOW)[0]["state"] == "none"


def test_a_list_cut_short_is_not_kept(fixture):
    pages = [fixture("jikan/episodes_page1"), fixture("jikan/episodes_page2")]
    # Stopped by the daily work's pause before the first page, or by the run's budget between two
    assert filler.fetch(1, get=lambda url, timeout: (200, pages[0]), pace=lambda: True) == (None, 0)
    assert filler.fetch(1, get=lambda url, timeout: (200, pages[0]), budget=1) == (None, 1)
    # A failure on the second page: failed, never the first page alone
    answers = iter([(200, pages[0]), (500, None)])
    entry, requests = filler.fetch(1, get=lambda url, timeout: next(answers), now=NOW)
    assert entry["state"] == "failed" and requests == 2


def test_an_airing_show():
    recent = weekly("2026-09-01", 13)
    assert mal_list(recent)["airing"] is True
    assert mal_list(weekly("2026-01-01", 12))["airing"] is False


def test_cache_keeps_what_it_found(tmp_path):
    path = str(tmp_path / "jikan.json")
    cache = filler.Cache(path)
    assert cache.due(5, NOW)
    cache.put(5, mal_list(weekly("2020-01-03", 3), filler_numbers={2}))
    cache.put(6, filler.entry_of(filler.NONE, now=NOW))
    cache.put(7, filler.entry_of(filler.FAILED, now=NOW))
    cache.put(8, mal_list(weekly("2026-11-01", 4)))  # airing
    cache.save()
    cache = filler.Cache(path)
    assert cache.episodes(5)["filler"] == [2] and cache.episodes(6) is None
    assert not cache.due(5, NOW + 29 * DAY) and cache.due(5, NOW + 30 * DAY)
    assert not cache.due(6, NOW + 6 * DAY) and cache.due(6, NOW + 7 * DAY)
    assert not cache.due(7, NOW + 3000) and cache.due(7, NOW + 3600)
    assert not cache.due(8, NOW + 2 * DAY) and cache.due(8, NOW + 3 * DAY)
    # Jikan down when it is asked again: the list found stays, and is tried again in an hour
    cache.put(5, filler.entry_of(filler.FAILED, now=NOW + 31 * DAY))
    assert cache.episodes(5)["filler"] == [2]
    assert not cache.due(5, NOW + 31 * DAY + 600) and cache.due(5, NOW + 31 * DAY + 3600)
    cache.keep_only([5])
    assert cache.get(6) is None and cache.get(5)
    assert filler.Cache(str(tmp_path / "missing.json")).entries == {}


# ----- matching -----------------------------------------------------------------------------------

def test_numbers_confirmed_by_the_air_date():
    # Fribb: TVDb season 1 is MyAnimeList's A, season 2 is B
    amap = AnimeMap([[11, 100, 1, 0, None, None, 0], [12, 100, 2, 0, None, None, 0]])
    a, b = weekly("2020-01-03", 4), weekly("2020-07-03", 3)
    lists = {11: mal_list(a, filler_numbers={3}), 12: mal_list(b, recap_numbers={2})}
    ours = [episode("e{}".format(n), 1, n, day) for n, day in enumerate(server_days(a), 1)]
    ours += [episode("f{}".format(n), 2, n, day) for n, day in enumerate(server_days(b), 1)]
    matched = filler.match(ours, amap, 100, None, lists)
    assert matched["e1"] == (11, 1) and matched["e4"] == (11, 4) and matched["f2"] == (12, 2)
    assert filler.flags(matched, lists) == {"e3": "filler", "f2": "recap"}


def test_a_number_the_date_contradicts_goes_by_the_date():
    # A Bleach: TVDb in its absolute order for the first entry, TMDb with season 2 for the sequel,
    # and the server numbering TVDb's seasons: S2E1 would be the sequel's first by TMDb's rows
    amap = AnimeMap([[21, 200, None, 0, 300, 1, 0], [22, 200, 17, 0, 300, 2, 0]])
    first, sequel = weekly("2004-10-05", 6), weekly("2022-10-11", 2)
    lists = {21: mal_list(first, filler_numbers={4}), 22: mal_list(sequel)}
    ours = [episode("s1e1", 1, 1, server_days(first)[0]), episode("s1e2", 1, 2, server_days(first)[1]),
            episode("s2e1", 2, 1, server_days(first)[2]), episode("s2e2", 2, 2, server_days(first)[3]),
            episode("s17e1", 17, 1, server_days(sequel)[0])]
    matched = filler.match(ours, amap, 200, 300, lists)
    assert matched["s2e1"] == (21, 3) and matched["s2e2"] == (21, 4)
    assert matched["s17e1"] == (22, 1)
    assert filler.flags(matched, lists) == {"s2e2": "filler"}


def test_absolute_entries_match_by_date_on_a_server_with_seasons():
    # One Piece: Fribb maps it in TVDb's absolute order only; the server shows seasons, its numbers
    # going on across them
    amap = AnimeMap([[31, 400, None, 0, None, None, 0], [32, 400, 0, 0, None, None, 0]])
    dates = weekly("1999-10-20", 6)
    lists = {31: mal_list(dates, filler_numbers={5}), 32: mal_list(dates)}  # 32: a special's, never used
    ours = [episode("a{}".format(n), 1 if n <= 3 else 2, n, day) for n, day in enumerate(server_days(dates), 1)]
    matched = filler.match(ours, amap, 400, None, lists)
    assert matched == {"a{}".format(n): (31, n) for n in range(1, 7)}
    # Shown in its absolute order, the numbers name them too, still checked by the date
    assert filler.match(ours, amap, 400, None, lists, absolute=True) == matched


def test_no_mark_without_a_sure_match():
    amap = AnimeMap([[41, 500, None, 0, None, None, 0]])
    daily = weekly("2021-01-04", 10, step=1)  # a show airing every day: dates two days apart are near
    lists = {41: mal_list(daily, filler_numbers=set(range(1, 11)))}
    ours = [episode("d5", 1, 5, daily[4])]
    assert filler.match(ours, amap, 500, None, lists) == {}
    # No date on the server's side, or MyAnimeList's
    weekly_dates = weekly("2021-01-04", 4)
    lists = {41: mal_list([weekly_dates[0], None, weekly_dates[2], weekly_dates[3]])}
    ours = [episode("w1", 1, 1, None), episode("w2", 1, 2, weekly_dates[1])]
    assert filler.match(ours, amap, 500, None, lists) == {}
    # Specials never, and a series Fribb does not know
    assert filler.match([episode("sp", 0, 1, weekly_dates[0])], amap, 500, None, lists) == {}
    assert filler.match([episode("w3", 1, 3, weekly_dates[2])], amap, 999, None, lists) == {}


def test_an_episode_claimed_twice_is_no_match():
    amap = AnimeMap([[51, 600, 1, 0, None, None, 0]])
    dates = weekly("2018-04-01", 3)
    lists = {51: mal_list(dates, filler_numbers={2})}
    # The server has the second episode twice (another file, the same numbers)
    ours = [episode("x1", 1, 1, dates[0]), episode("x2", 1, 2, dates[1]), episode("x2b", 1, 2, dates[1])]
    assert filler.match(ours, amap, 600, None, lists) == {"x1": (51, 1)}


def test_a_recap_flagged_filler_too_is_a_recap():
    lists = {1: {"aired": ["2020-01-01"], "filler": [1], "recap": [1]}}
    assert filler.flags({"e": (1, 1)}, lists) == {"e": "recap"}


# ----- runs and the next episode ---------------------------------------------------------------------

ORDER = [episode("e{}".format(n), 3, 40 + n, None) for n in range(1, 9)] + [episode("n1", 4, 1, None)]
MARKED = {"e5": "filler", "e6": "filler", "e7": "recap", "n1": "filler"}


def test_runs_of_marked_episodes():
    found = filler.runs(ORDER, MARKED)
    assert found[0] == {"ids": ["e5", "e6", "e7"], "before": "e4", "after": "e8", "first": [3, 45], "last": [3, 47],
                        "recap": False}
    assert found[1] == {"ids": ["n1"], "before": "e8", "after": "", "first": [4, 1], "last": [4, 1], "recap": False}
    # Specials and unnumbered episodes are not in the order
    assert [e["Id"] for e in filler.regular([episode("sp", 0, 1, None), {"Id": "u", "ParentIndexNumber": 1}]
                                            + ORDER[:1])] == ["e1"]


def test_which_run_is_skipped():
    entry = {"marks": MARKED, "runs": filler.runs(ORDER, MARKED)}
    # Seguir viendo's next episode, the series page's Seguir con: a run's first episode
    assert filler.run_from(entry, "e5")["after"] == "e8"
    # Inside a run: the episode before it was filler, chosen by the viewer
    assert filler.run_from(entry, "e6") is None
    # Nothing after it on the server yet: no skip
    assert filler.run_from(entry, "n1") is None
    # The next-episode card: the run right after the episode playing
    assert filler.run_after(entry, "e4")["ids"] == ["e5", "e6", "e7"]
    assert filler.run_after(entry, "e5") is None and filler.run_after(entry, "e8") is None
    assert filler.run_from(None, "e5") is None and filler.marks_of(None) == {}


def test_what_the_skip_says():
    texts = filler.Texts()
    texts.filler_skipped, texts.recap_skipped = "Relleno saltado: {episodes}", "Resumen saltado: {episodes}"
    texts.episode_ref = "T{season} E{episode}"
    assert filler.skipped_text({"first": [3, 45], "last": [3, 47], "recap": False}, texts) == "Relleno saltado: E45–E47"
    assert filler.skipped_text({"first": [3, 47], "last": [3, 47], "recap": True}, texts) == "Resumen saltado: E47"
    assert filler.skipped_text({"first": [3, 64], "last": [4, 2], "recap": False}, texts) == \
        "Relleno saltado: T3 E64–T4 E2"
    # A run without its numbers says nothing rather than 'ENone' (runs are built from numbered episodes)
    assert filler.skipped_text({"first": [None, 45], "last": [3, 47], "recap": False}, texts) == ""
    assert filler.skipped_text({"recap": True}, texts) == ""
    assert filler.label("filler", texts) == "FILLER" and filler.label("", texts) == ""
    assert filler.source_text("recap", texts) == "recap, according to MyAnimeList"


# ----- the daily work -------------------------------------------------------------------------------

class FakeApi(object):
    def __init__(self, series, episodes):
        self.series, self.episodes = series, episodes
        self.asked = []

    def items(self, ids, fields=None, image_types=None):
        self.asked.append(("items", tuple(ids)))
        return [self.series[item_id] for item_id in ids if item_id in self.series]

    def series_episodes(self, series_id):
        self.asked.append(("episodes", series_id))
        return self.episodes[series_id]


def daily_setup():
    amap = AnimeMap([[61, 700, 1, 0, None, None, 0]])
    dates = weekly("2023-01-06", 5)
    series = {"anime": {"Id": "anime", "Type": "Series", "ProviderIds": {"Tvdb": "700"}},
              "drama": {"Id": "drama", "Type": "Series", "ProviderIds": {"Tvdb": "701"}}}
    episodes = {"anime": [episode("s0", 0, 1, dates[0])] + [episode("a{}".format(n), 1, n, day)
                                                            for n, day in enumerate(server_days(dates), 1)]}
    page = {"pagination": {"has_next_page": False},
            "data": [{"mal_id": n, "aired": day + "T00:00:00+00:00", "filler": n in (3, 4), "recap": False}
                     for n, day in enumerate(dates, 1)]}
    return amap, FakeApi(series, episodes), page


def test_the_daily_work_writes_the_marks(tmp_path):
    amap, api, page = daily_setup()
    path, cache = str(tmp_path / filler.FILENAME), str(tmp_path / filler.CACHE)
    asked = []

    def get(url, timeout):
        asked.append(url)
        return 200, page

    summary = filler.refresh(api, ["anime", "drama", "anime", "gone"], amap, path, cache, "src", get=get, now=NOW)
    assert summary == filler.Summary(3, 1, 2, 2, 1, "ok")
    assert asked == ["https://api.jikan.moe/v4/anime/61/episodes?page=1"]
    entry = filler.load(path, "src")["anime"]
    assert entry["marks"] == {"a3": "filler", "a4": "filler"} and entry["mal"] == [61]
    assert entry["runs"][0]["before"] == "a2" and entry["runs"][0]["after"] == "a5"
    assert filler.load(path, "another user") == {} and filler.made(path) == int(NOW)
    assert not filler.due(path, NOW + 3600) and filler.due(path, NOW + DAY)
    assert filler.due(str(tmp_path / "none.json"))
    # The next day: Jikan's answer is still fresh, the server's episodes are read again
    asked.clear()
    summary = filler.refresh(api, ["anime"], amap, path, cache, "src", get=get, now=NOW + DAY)
    assert asked == [] and summary.marked == 2


def test_the_daily_work_gives_way(tmp_path):
    amap, api, page = daily_setup()
    path, cache = str(tmp_path / filler.FILENAME), str(tmp_path / filler.CACHE)
    # Jikan's limit: the run stops asking, and writes what it has (no list yet: no marks)
    summary = filler.refresh(api, ["anime"], amap, path, cache, "src",
                             get=lambda url, timeout: (429, None), now=NOW)
    assert summary.state == "limited" and filler.load(path)["anime"]["marks"] == {}
    # Asked again within the hour, not the next day
    assert not filler.due(path, NOW + 600) and filler.due(path, NOW + 3600)
    # Kodi closing (the pause says stop): nothing written over what was there
    json.dump({"version": 1, "source": "src", "made": 1, "series": {"old": {}}}, open(path, "w"))
    summary = filler.refresh(api, ["anime"], amap, path, str(tmp_path / "other.json"), "src",
                             get=lambda url, timeout: (200, page), pace=lambda: True, now=NOW)
    assert summary.state == "stopped" and list(filler.load(path)) == ["old"]
    # Jikan down: one try, no more this run, and the next within the hour
    tries = []

    def down(url, timeout):
        tries.append(url)
        raise OSError("timed out")
    two = AnimeMap([[61, 700, 1, 0, None, None, 0], [62, 700, 2, 0, None, None, 0]])
    summary = filler.refresh(api, ["anime"], two, path, str(tmp_path / "down.json"), "src", get=down, now=NOW)
    assert summary.state == "failed" and len(tries) == 1 and filler.due(path, NOW + 3600)
    # The daily work's pause before a request to the server says stop: nothing written, nothing asked
    asked_before = list(api.asked)
    summary = filler.refresh(api, ["anime"], amap, str(tmp_path / "paused.json"), str(tmp_path / "p.json"), "src",
                             get=lambda url, timeout: (200, page), pause=lambda: True, now=NOW)
    assert summary.state == "stopped" and api.asked == asked_before
    assert not (tmp_path / "paused.json").exists()
    # The budget spent: the rest waits for the next run
    summary = filler.refresh(api, ["anime"], amap, path, str(tmp_path / "third.json"), "src",
                             get=lambda url, timeout: (200, page), now=NOW, most_requests=0)
    assert summary.state == "partial" and summary.jikan == 0
