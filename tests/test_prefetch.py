"""A page made before its OK (kodyfin.prefetch, kodyfin.pagecache's marker): which card the focus rests on,
when its page is due, the queries made, and an opening waiting for a page being made."""

import os
import time

from kodyfin import pagecache, prefetch

ID = "0123456789abcdef0123456789abcdef"  # invented
OTHER = "fedcba9876543210fedcba9876543210"  # invented


def test_card_list_names_the_lists_whose_ok_opens_a_page():
    assert prefetch.card_list("Home.xml", "5300") == "5300"  # Top 10
    assert prefetch.card_list("Home.xml", "5091") == "5050"  # Ver ficha shows the carousel's pick
    assert prefetch.card_list("Home.xml", "5000") is None  # Seguir viendo: OK plays
    assert prefetch.card_list("MyVideoNav.xml", "810") == "810"  # Más como esta
    assert prefetch.card_list("MyVideoNav.xml", "7100") == "7100"  # Mi lista's films
    assert prefetch.card_list("MyVideoNav.xml", "52") == "52"  # a grid's posters
    assert prefetch.card_list("MyVideoNav.xml", "50") is None  # the page's own view
    assert prefetch.card_list("script-kodyfin-search.xml", "810") == "810"
    assert prefetch.card_list("VideoFullScreen.xml", "810") is None
    assert prefetch.card_list("Home.xml", "") is None


def test_page_queries_are_the_skins_paths():
    assert prefetch.page_queries(ID, "movie") == [
        "page=item&id={}&kind=movie".format(ID), "row=cast&id={}".format(ID), "row=saga&id={}".format(ID),
        "row=similar&id={}".format(ID)]
    assert prefetch.page_queries(ID, "series") == [
        "page=item&id={}&kind=series".format(ID), "row=seasons&id={}".format(ID), "row=cast&id={}".format(ID),
        "row=similar&id={}".format(ID)]
    assert "row=episodes&series={}&season={}".format(ID, OTHER) in prefetch.page_queries(ID, "series", OTHER)
    # Each names the entry its own opening reads: the page by its id, a row by what tells it apart
    for query in prefetch.page_queries(ID, "series", OTHER):
        assert pagecache.key(pagecache.parse(query)) is not None
    assert pagecache.key(pagecache.parse(prefetch.page_queries(ID, "series")[0])) == \
        pagecache.key({"page": "item", "id": ID, "kind": "series", "t": "21:00:00"})


def test_a_card_is_due_once_it_has_rested():
    rest = prefetch.Rest()
    card = (ID, "movie")
    assert rest.seen(card, 10.0) is None  # just focused
    assert rest.seen(card, 10.0 + prefetch.REST / 2) is None
    assert rest.seen(card, 10.0 + prefetch.REST) == card
    assert rest.seen(card, 10.0 + prefetch.REST + 0.5) == card  # until the caller settles it
    rest.started(card, 11.0)
    assert rest.seen(card, 11.5) is None  # once per rest


def test_passing_cards_makes_nothing():
    rest = prefetch.Rest()
    for step in range(10):  # a card every 300 ms, as Right held moves along a row
        card = ("{:032x}".format(step), "movie")
        assert rest.seen(card, step * 0.3) is None
        assert rest.seen(card, step * 0.3 + 0.25) is None


def test_one_prefetch_at_a_time_and_no_retry_soon():
    rest = prefetch.Rest()
    first, second = (ID, "movie"), (OTHER, "series")
    rest.seen(first, 0.0)
    assert rest.seen(first, 1.0) == first
    rest.started(first, 1.0)
    rest.seen(second, 1.2)
    assert rest.seen(second, 2.5) is None  # the first is still taken to be under way
    assert rest.seen(second, 1.0 + prefetch.BUSY_FOR) == second
    rest.started(second, 1.0 + prefetch.BUSY_FOR)
    # Back on the first within RETRY: not asked again (its page is kept, or the server failed)
    rest.seen(first, 20.0)
    assert rest.seen(first, 21.0) is None
    rest.seen(None, 22.0)
    rest.seen(first, 1.0 + prefetch.RETRY + 1)
    assert rest.seen(first, 1.0 + prefetch.RETRY + 2) == first


def test_a_kept_page_settles_the_rest():
    rest = prefetch.Rest()
    card = (ID, "series")
    rest.seen(card, 0.0)
    assert rest.seen(card, 1.0) == card
    rest.kept()
    assert rest.seen(card, 2.0) is None
    assert rest.busy_until == 0.0  # nothing runs: another card may go at once


def test_nothing_while_nothing_is_in_focus():
    rest = prefetch.Rest()
    assert rest.seen(None, 0.0) is None
    assert rest.seen(None, 5.0) is None


def test_the_marker_says_a_page_is_being_made(tmp_path):
    folder = str(tmp_path)
    assert pagecache.being_made(folder, ID) is None
    pagecache.making(folder, ID)
    assert 0.0 <= pagecache.being_made(folder, ID) < 1.0
    assert pagecache.being_made(folder, OTHER) is None
    pagecache.made(folder, ID)
    assert pagecache.being_made(folder, ID) is None
    pagecache.made(folder, ID)  # twice: nothing to remove


def test_an_old_marker_is_passed_over(tmp_path):
    folder = str(tmp_path)
    pagecache.making(folder, ID)
    path = os.path.join(folder, pagecache.MAKING + ID)
    then = time.time() - pagecache.MAKING_FOR - 1
    os.utime(path, (then, then))
    assert pagecache.being_made(folder, ID) is None  # a prefetch Kodi stopped holds no opening for long


def test_a_marker_needs_an_id(tmp_path):
    folder = str(tmp_path)
    pagecache.making(folder, "../settings.xml")
    assert os.listdir(folder) == []
    assert pagecache.being_made(folder, "../settings.xml") is None


def test_clear_takes_markers_too(tmp_path):
    folder = str(tmp_path)
    pagecache.making(folder, ID)
    pagecache.clear(folder)
    assert os.listdir(folder) == []


def test_stamp_of_reads_the_files_times(tmp_path):
    settings = tmp_path / "settings.xml"
    settings.write_text("<settings/>", encoding="utf-8")
    code = tmp_path / "lib"
    code.mkdir()
    made = pagecache.stamp_of(str(settings), str(code), str(code), "es", "Oscuro")
    assert made == pagecache.stamp(int(code.stat().st_mtime), int(code.stat().st_mtime), "es",
                                   int(settings.stat().st_mtime), "Oscuro")
    assert pagecache.stamp_of(str(tmp_path / "none.xml"), str(code), str(code), "es", "Oscuro")[4] == 0


def test_a_kept_prefetch_lets_its_title_be_asked_again():
    rest = prefetch.Rest()
    card = (ID, "movie")
    rest.seen(card, 0.0)
    assert rest.seen(card, 1.0) == card
    rest.started(card, 1.0)
    rest.succeeded(ID)  # its page was kept: a mark that forgets it later must not hold the next rest
    rest.seen(None, 3.0)
    rest.seen(card, 4.0)
    assert rest.seen(card, 5.0) == card


def test_a_prefetch_goes_on_only_while_its_card_has_the_focus_or_its_page_opens():
    path = "plugin://plugin.video.kodyfin/?page=item&id={}&kind=movie&t=10:00:00".format(ID)
    assert prefetch.still_wanted(ID, "5300", "5300", "5300", ID, "")  # still resting on it
    assert prefetch.still_wanted(ID, "5091", "5050", "5091", ID, "")  # the carousel's Ver ficha
    assert prefetch.still_wanted(ID, "5300", "5300", "9002", "", path)  # OK came: its page opens
    assert not prefetch.still_wanted(ID, "5300", "5300", "9002", "", "")  # on to the rail (Mi lista)
    assert not prefetch.still_wanted(ID, "5300", "5300", "5300", OTHER, "")  # another card of the row
    assert not prefetch.still_wanted(ID, "", "", "5300", ID, "")  # an older call, with no place named


def test_the_prefetch_call_names_where_its_card_was():
    assert prefetch.plugin_path(ID, "series", "5091", "5050").endswith("&kind=series&control=5091&list=5050")


def test_mi_listas_rows_are_kept_by_kind_and_version():
    movies = pagecache.key(pagecache.parse("row=mylist&kind=movies&v=6a56b855"))
    assert movies and movies != pagecache.key(pagecache.parse("row=mylist&kind=movies&v=0badf00d"))
    assert movies != pagecache.key(pagecache.parse("row=mylist&kind=shows&v=6a56b855"))
    assert pagecache.key(pagecache.parse("row=mylist&kind=top10&w=1")) is None  # the empty page's Top 10
    assert ("row", "mylist") in pagecache.MARKED
    assert prefetch.mylist_queries("6a56b855", True, False) == ["page=mylist", "row=mylist&kind=movies&v=6a56b855"]
    assert prefetch.mylist_queries() == ["page=mylist"]


def test_mi_listas_prefetch_goes_on_while_its_icon_has_the_focus_or_it_opens(tmp_path):
    assert prefetch.still_wanted("mylist", "9002", "", "9002", "", "")
    assert prefetch.still_wanted("mylist", "9002", "", "", "", "plugin://plugin.video.kodyfin/?page=mylist&t=1")
    assert not prefetch.still_wanted("mylist", "9002", "", "9005", "", "")  # on to Ajustes
    pagecache.making(str(tmp_path), pagecache.MYLIST)
    assert pagecache.being_made(str(tmp_path), pagecache.MYLIST) is not None
