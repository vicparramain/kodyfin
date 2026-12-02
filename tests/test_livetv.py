"""En directo's guide (kodyfin.livetv): Pluto TV's and Samsung TV Plus' channels and programmes, read and kept,
shown once each, by category, round the channel playing. Every channel, programme and id here is invented."""

import gzip
import json

import pytest

from kodyfin import livetv

NOW = 1796200000  # an invented moment: every time below is around it


def pluto_answers():
    channels = {"data": [
        {"id": "p1", "name": "Pluto Noticias Inventadas", "number": 3, "featured": True, "featuredOrder": 2,
         "summary": "Noticias de un país que no existe.", "isStitched": True,
         "images": [{"type": "colorLogoPNG", "url": "https://images.pluto.tv/channels/p1/colorLogoPNG.png"},
                    {"type": "featuredImage", "url": "https://images.pluto.tv/channels/p1/featuredImage.jpg?w=1600"}]},
        {"id": "p2", "name": "Cine de Mentira", "number": 1, "isStitched": True, "images": []},
        {"id": "p3", "name": "Solo en la oficina", "number": 2, "plutoOfficeOnly": True, "images": []},
        {"id": "p4", "name": "Dibujos Falsos", "number": 4, "isStitched": True, "images": []},
    ]}
    categories = {"data": [
        {"name": "Nuevo en Pluto TV", "channelIDs": ["p2", "p4"]},  # says nothing of what they are
        {"name": "Noticias", "channelIDs": ["p1"]},
        {"name": "Cine", "channelIDs": ["p2"]},
        {"name": "Infantil", "channelIDs": ["p4"]},
    ]}
    timelines = {"data": [{"channelId": "p1", "timelines": [
        {"start": "2026-12-02T08:00:00.000Z", "stop": "2026-12-02T09:00:00.000Z", "title": "Boletín Uno",
         "episode": {"name": "Boletín Uno", "description": "Lo que pasó en ninguna parte.",
                     "featuredImage": {"path": "https://api.bluevo.com/plutotv/art/e1-featured.jpg"},
                     "thumbnail": {"path": "https://images.pluto.tv/episodes/e1/featuredImage.jpg?h=900&w=1600"},
                     "series": {"type": "film"}}},
        {"start": "2026-12-02T09:00:00.000Z", "stop": "2026-12-02T10:00:00.000Z", "title": "Serie X - T1",
         "episode": {"name": "El piloto", "description": "Empieza.",
                     "poster16_9": {"path": "https://images.pluto.tv/assets/images/default/vod.screenshot16_9-default.jpg"},
                     "series": {"type": "tv", "name": "Serie X",
                                "featuredImage": {"path": "https://images.pluto.tv/series/s1/featuredImage.jpg?x=1"}}}},
    ]}]}
    return channels, categories, timelines


SAMSUNG = {"slug": "stvp-{id}", "headers": {"user-agent": "okhttp/0.0"}, "regions": {"es": {"name": "Spain", "channels": {
    "S1": {"name": "Cine de mentira", "chno": 7, "logo": "https://logos.example/S1.png", "group": "Cine",
           "programs": [[NOW - 600, "Peli A"], [NOW + 1200, "Peli B"], [NOW + 4800, "Peli C"]]},
    "S2": {"name": "Canal con DRM", "chno": 8, "group": "Noticias", "license_url": "https://license.example/"},
    "S3": {"name": "Telenovela Eterna", "chno": 9, "group": "Telenovela", "programs": []},
}}, "gb": {"name": "UK", "channels": {"G1": {"name": "Elsewhere", "group": "News"}}}}}

XMLTV = """<?xml version="1.0" encoding="UTF-8"?>
<tv>
  <channel id="S1"><display-name>Cine de mentira</display-name></channel>
  <programme channel="S1" start="20261202075000 +0000" stop="20261202084000 +0000">
    <title>Peli A</title><desc>Una película que nadie rodó.</desc><icon src="https://pictures.example/a.png"/>
  </programme>
  <programme channel="S1" start="20261202094000 +0100" stop="20261202110000 +0100">
    <title>Peli B</title>
  </programme>
  <programme channel="S2" start="20261202075000 +0000" stop="20261202084000 +0000"><title>Con DRM</title></programme>
</tv>
""".encode("utf-8")


def test_a_category_is_kodyfins_whatever_the_service_calls_it():
    assert livetv.category_of(["Noticias"]) == "news"
    assert livetv.category_of(["Crimen y Misterio"]) == "crime"
    assert livetv.category_of(["Música & ambiente"]) == "music"
    assert livetv.category_of(["Niños"]) == "kids"
    # what is new says nothing: the next category decides, and none at all is Más canales
    assert livetv.category_of(["Nuevo en Pluto TV", "Cine"]) == "movies"
    assert livetv.category_of(["Nuevo en Pluto TV"]) == "other"
    assert livetv.category_of(["Pódcasts"]) == "other"


def test_pluto_channels_and_their_categories():
    channels, categories, _ = pluto_answers()
    found = {channel["id"]: channel for channel in livetv.pluto_channels(channels, categories)}
    assert set(found) == {"p1", "p2", "p4"}  # the office's own channel never shows
    assert found["p1"]["category"] == "news" and found["p1"]["featured"] == 2
    assert found["p1"]["logo"].endswith("colorLogoPNG.png") and found["p1"]["key"] == "pluto:p1"
    assert found["p2"]["category"] == "movies" and found["p4"]["category"] == "kids"


def test_pluto_programmes_take_the_series_name_and_skip_stand_in_pictures():
    *_, timelines = pluto_answers()
    listed = livetv.pluto_programmes(timelines)["pluto:p1"]
    first, second = listed
    assert first[:4] == [livetv.iso_time("2026-12-02T08:00:00.000Z"), livetv.iso_time("2026-12-02T09:00:00.000Z"),
                         "Boletín Uno", ""]
    assert first[5].startswith("https://images.pluto.tv/episodes/e1/")  # the partner's host never answers
    assert second[2:4] == ["Serie X", "El piloto"]
    assert "default" not in second[5] and "/series/s1/" in second[5]  # Pluto's stand-in passed over


def test_the_boot_answer_keeps_the_token_and_nothing_of_the_place():
    answer = {"sessionToken": "invented.token", "refreshInSec": 28800,
              "servers": {"channels": "https://service-channels.clusters.pluto.tv"},
              "session": {"city": "Invented City", "postalCode": "00000", "clientIP": "192.0.2.1"},
              "stitcherParams": "deviceLat=1.0&deviceLon=2.0"}
    session = livetv.pluto_session(answer, NOW)
    assert set(session) == {"token", "channels", "until"}
    assert "Invented" not in json.dumps(session) and "192.0.2.1" not in json.dumps(session)
    assert session["until"] == NOW + livetv.PLUTO_SESSION_FOR and livetv.session_good(session, NOW)
    assert not livetv.session_good(session, session["until"])
    with pytest.raises(livetv.LiveError):
        livetv.pluto_session({}, NOW)
    url = livetv.pluto_stream("p1", session)
    assert "jwt=invented.token" in url and "/channel/p1/master.m3u8" in url and "deviceLat" not in url


def test_samsung_leaves_drm_out_and_reads_its_schedule():
    found, programmes = livetv.samsung_channels(SAMSUNG)
    assert [channel["id"] for channel in found] == ["S1", "S3"]  # S2 needs Widevine; G1 is another country's
    first = found[0]
    assert first["category"] == "movies" and first["slug"] == "stvp-S1" and first["agent"] == "okhttp/0.0"
    assert found[1]["category"] == "series"  # Telenovela
    assert programmes["samsung:S1"] == [[NOW - 600, NOW + 1200, "Peli A", "", "", ""],
                                        [NOW + 1200, NOW + 4800, "Peli B", "", "", ""]]
    assert livetv.samsung_stream(first) == "https://jmp2.uk/stvp-S1"


def test_samsungs_xmltv_guide_with_its_offsets():
    guide = livetv.samsung_guide(XMLTV)
    a, b = guide["samsung:S1"]
    assert a[2:] == ["Peli A", "", "Una película que nadie rodó.", "https://pictures.example/a.png"]
    assert a[0] == livetv.xmltv_time("20261202075000 +0000")
    assert b[0] == livetv.xmltv_time("20261202084000 +0000")  # 09:40 at +01:00
    assert livetv.xmltv_time("rubbish") is None
    assert livetv.gunzip(gzip.compress(XMLTV)) == XMLTV


def guide_of(now=NOW):
    channels, categories, _ = pluto_answers()
    guide = livetv.empty()
    guide["channels"][livetv.PLUTO] = livetv.pluto_channels(channels, categories)
    guide["channels"][livetv.SAMSUNG], schedule = livetv.samsung_channels(SAMSUNG)
    livetv.merge_programmes(guide, schedule, now, replace=False)
    livetv.merge_programmes(guide, {"pluto:p1": [[now - 1800, now + 1800, "Ahora", "", "Trama", "https://images.pluto.tv/a.jpg"],
                                                 [now + 1800, now + 3600, "Luego", "", "Más", ""]]}, now)
    return guide


def test_a_channel_both_carry_shows_once_plutos_unless_pluto_is_off():
    guide = guide_of()
    shown = livetv.visible(guide, livetv.SERVICES, set())
    names = [channel["key"] for channel in shown]
    assert "pluto:p2" in names and "samsung:S1" not in names  # Cine de Mentira = Cine de mentira
    alone = [channel["key"] for channel in livetv.visible(guide, (livetv.SAMSUNG,), set())]
    assert alone == ["samsung:S1", "samsung:S3"]


def test_rows_follow_kodyfins_categories_and_leave_the_hidden_out():
    guide = guide_of()
    rows = livetv.rows(guide, livetv.SERVICES, set())
    assert [category for category, _ in rows] == ["news", "movies", "series", "kids"]
    assert [category for category, _ in livetv.rows(guide, livetv.SERVICES, {"kids"})] == ["news", "movies", "series"]
    assert livetv.hidden_categories("kids,nonsense,news") == {"kids", "news"}


def test_the_card_says_what_is_on_how_long_is_left_and_what_comes_next():
    guide = guide_of()
    card = livetv.card(livetv.channel_by_key(guide, "pluto:p1"), guide, NOW)
    assert (card["title"], card["plot"], card["next"]) == ("Ahora", "Trama", "Luego")
    assert (card["elapsed"], card["length"], card["left"]) == (1800, 3600, 30)
    assert card["card"].endswith("w=480&h=270") and card["hero"].endswith("w=1280&h=720")
    # a channel with no guide shows its own name and summary, no progress
    empty = livetv.card(livetv.channel_by_key(guide, "samsung:S3"), guide, NOW)
    assert (empty["title"], empty["length"], empty["next"]) == ("Telenovela Eterna", 0, "")


def test_the_strip_starts_at_the_channel_playing_and_wraps():
    guide = guide_of()
    lineup = livetv.lineup(guide, livetv.SERVICES, set())
    keys = [channel["key"] for channel in lineup]
    turned = [channel["key"] for channel in livetv.around(lineup, keys[2])]
    assert turned[0] == keys[2] and turned[-1] == keys[1] and sorted(turned) == sorted(keys)
    assert [c["key"] for c in livetv.lineup(guide, livetv.SERVICES, set(), "news")] == ["pluto:p1"]


def test_inicio_row_the_channels_watched_last_then_one_per_category():
    guide = guide_of()
    row = [channel["key"] for channel in livetv.home_row(guide, livetv.SERVICES, set(), ["samsung:S3", "gone:x"])]
    assert row[0] == "samsung:S3" and len(row) == len(set(row)) == 4
    assert livetv.remember(["a", "b", "c"], "b") == ["b", "a", "c"]


def test_inicio_row_lists_again_only_when_what_it_shows_changes():
    guide = guide_of()
    before = livetv.stamp(guide, livetv.SERVICES, set(), [], NOW)
    assert livetv.stamp(guide, livetv.SERVICES, set(), [], NOW + 60) == before
    assert livetv.stamp(guide, livetv.SERVICES, set(), [], NOW + 1801) != before  # "Ahora" gave way to "Luego"


def test_what_is_kept_drops_the_past_and_far_plots():
    listed = [[NOW - 7200, NOW - 3600, "old", "", "p", ""], [NOW - 300, NOW + 600, "now", "", "plot", "https://images.pluto.tv/x.jpg?w=1"],
              [NOW + livetv.PLOT_AHEAD + 60, NOW + livetv.PLOT_AHEAD + 600, "later", "", "far plot", ""],
              [NOW + livetv.KEEP_AHEAD + 60, NOW + livetv.KEEP_AHEAD + 600, "too far", "", "", ""]]
    kept = livetv.kept(listed, NOW)
    assert [entry[2] for entry in kept] == ["now", "later"]
    assert kept[0][4:] == ["plot", "https://images.pluto.tv/x.jpg"] and kept[1][4] == ""


class FakeGet(object):
    """Answers by address, as the services would, and notes each request."""

    def __init__(self, fail=()):
        self.asked, self.fail = [], fail

    def __call__(self, url, headers=None):
        self.asked.append(url.split("?", 1)[0])
        channels, categories, timelines = pluto_answers()
        for part in self.fail:
            if part in url:
                raise livetv.LiveError("invented failure")
        if url.startswith(livetv.PLUTO_BOOT):
            assert "clientID=client" in url and headers is None
            return json.dumps({"sessionToken": "t", "servers": {"channels": livetv.PLUTO_CHANNELS_SERVICE}}).encode()
        if livetv.PLUTO_CHANNELS in url:
            assert headers == {"Authorization": "Bearer t"}
            return json.dumps(channels).encode()
        if livetv.PLUTO_CATEGORIES in url:
            return json.dumps(categories).encode()
        if livetv.PLUTO_TIMELINES in url:
            return json.dumps(timelines).encode()
        if url == livetv.SAMSUNG_CHANNELS:
            return gzip.compress(json.dumps(SAMSUNG).encode())
        if url == livetv.SAMSUNG_GUIDE.format(region="es"):
            return gzip.compress(XMLTV)
        raise AssertionError(url)


def test_a_refresh_asks_each_part_once_one_request_at_a_time():
    guide, get, pauses = livetv.empty(), FakeGet(), []
    session, done, failed = livetv.refresh(guide, livetv.SERVICES, NOW, get, "client",
                                           pause=lambda: pauses.append(1) and False)
    assert done == ["pluto.channels", "pluto.guide", "samsung.channels", "samsung.guide"] and not failed
    assert len(pauses) == len(get.asked)  # a pause before every request
    assert get.asked.count(livetv.PLUTO_BOOT) == 1  # the session serves both of Pluto's parts
    assert guide["made"] == NOW and livetv.due_parts(guide, livetv.SERVICES, NOW + 60) == []
    # a guide running out asks again before its two hours (both invented guides end at 10:00 UTC)
    assert livetv.due_parts(guide, livetv.SERVICES, NOW + 3600) == ["pluto.guide", "samsung.guide"]
    assert "samsung:S2" not in guide["programmes"]  # the DRM channel's guide dropped with it
    # two hours on, the guides again, not the channels; a day on, everything
    assert livetv.due_parts(guide, livetv.SERVICES, NOW + livetv.GUIDE_EVERY) == ["pluto.guide", "samsung.guide"]
    assert len(livetv.due_parts(guide, livetv.SERVICES, NOW + livetv.CHANNELS_EVERY)) == 4


def test_a_failed_part_waits_and_the_rest_goes_on():
    guide = livetv.empty()
    _, done, failed = livetv.refresh(guide, livetv.SERVICES, NOW, FakeGet(fail=("SamsungTVPlus/.channels",)), "client")
    assert "samsung.channels" not in done and failed == ["invented failure"]
    assert "samsung.channels" not in livetv.due_parts(guide, livetv.SERVICES, NOW + 60)  # it waits RETRY
    assert "samsung.channels" in livetv.due_parts(guide, livetv.SERVICES, NOW + livetv.RETRY)


def test_a_pause_that_says_stop_asks_nothing_more():
    guide, get = livetv.empty(), FakeGet()
    _, done, _ = livetv.refresh(guide, livetv.SERVICES, NOW, get, "client", pause=lambda: True)
    assert get.asked == [] and done == [] and guide["made"] == 0


def test_saved_and_loaded_alike(tmp_path):
    guide = guide_of()
    path = str(tmp_path / "live.json")
    livetv.save(path, guide)
    assert livetv.load(path) == json.loads(json.dumps(guide))
    assert livetv.load(str(tmp_path / "none.json")) == livetv.empty()
