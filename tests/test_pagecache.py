"""Pages and page rows listed again at once (kodyfin.pagecache, the plugin's resources/lib/fastpage.py):
what tells one listing from another, when a kept one may list again, and that the way it lists stays
free of the imports a cold call pays for."""

import ast
import os
import time
import urllib.parse
from pathlib import Path

import pytest

from kodyfin import pagecache

ROOT = Path(__file__).resolve().parent.parent
PLUGIN = ROOT / "addons" / "plugin.video.kodyfin"
STAMP = pagecache.stamp(1, 2, "es", 3, "Oscuro-azul")
ID = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
# The wall clock moved to today's local noon, still running, for the tests and for pagecache's own
# clock: a kept page ages by the day too, so a clock read just after midnight made a page kept twenty
# minutes before "yesterday's" (the suite failed between 00:00 and 00:20)
OFFSET = time.mktime(time.localtime()[:3] + (12, 0, 0, 0, 0, -1)) - time.time()


def clock():
    """For the tests that pass their own now: the others compare with files' times, the real clock's."""
    return time.time() + OFFSET


def made(found, minutes_ago=0.0, now=None):
    now = time.time() if now is None else now
    return pagecache.entry(found, "q", now - minutes_ago * 60, STAMP, {"kodyfin.page": "movie"}, "Título",
                           [["plugin://x/?a=1", True, "label", "", {"id": "1"}, {"poster": "p"}, None]])


# ----- names ------------------------------------------------------------------------------------

def test_a_title_page_is_named_by_its_id_whatever_way_it_opened():
    assert pagecache.key({"page": "item", "id": ID, "t": "1"}) == "item-" + ID + ".bin"
    assert pagecache.key({"page": "item", "id": ID, "kind": "series", "from": "grid", "t": "9"}) == "item-" + ID + ".bin"


def test_what_says_how_a_page_opened_never_names_another_entry():
    person = {"page": "person", "tmdb": "6384", "name": "Keanu Reeves"}
    assert pagecache.key(dict(person, t="10:00:00", **{"from": "Reparto de Matrix"}, ci="3")) == \
        pagecache.key(dict(person, t="11:00:00", player="1"))
    assert pagecache.key(person) != pagecache.key(dict(person, tmdb="6385"))
    row = {"row": "similar", "id": ID}
    assert pagecache.key(dict(row, w="1796062986.803")) == pagecache.key(row)
    assert pagecache.key({"row": "episodes", "series": ID, "season": "a"}) != \
        pagecache.key({"row": "episodes", "series": ID, "season": "b"})
    # A person's two rows, and each filter, are listings of their own; the opening (t) is none
    server = {"row": "person", "key": "6384", "part": "server", "filter": "all"}
    assert pagecache.key(dict(server, part="services")) != pagecache.key(server)
    assert pagecache.key(dict(server, filter="movies")) != pagecache.key(server)
    assert pagecache.key(dict(server, t="1", w="2")) == pagecache.key(dict(server, t="3"))


def test_a_grid_is_kept_by_what_it_shows_not_by_its_opening():
    grid = {"page": "library", "id": ID, "t": "10:00:00", "sort": "title"}
    assert pagecache.key(grid) == pagecache.key(dict(grid, t="10:05:00", u="10:06:00", w="5"))
    assert pagecache.key(grid) != pagecache.key(dict(grid, sort="added"))
    rail = {"page": "library", "kind": "movies", "t": "10:00:00"}
    assert pagecache.key(rail) == pagecache.key({"page": "library", "kind": "movies"})  # made ahead with no t
    assert pagecache.key(rail) != pagecache.key(dict(rail, show="shows"))


def test_a_kept_grids_pills_take_this_openings_time():
    kept = {"kodyfin.gridurl.added": "plugin://plugin.video.kodyfin/?page=library&kind=movies&sort=added&t=10%3A00%3A00",
            "kodyfin.page": "library"}
    now = pagecache.with_opening(kept, "10:00:00", "11:30:00")
    assert now["kodyfin.gridurl.added"].endswith("&t=11%3A30%3A00") and now["kodyfin.page"] == "library"
    assert pagecache.with_opening(kept, "", "11:30:00") == kept


def test_routes_never_kept():
    assert pagecache.key({"row": "saga"}) is None  # Inicio's Termina la saga
    assert pagecache.key({"row": "continue"}) is None
    assert pagecache.key({"action": "play", "id": ID}) is None
    assert pagecache.key({"page": "item", "id": "../../settings"}) is None  # an id, never a path
    assert pagecache.key({"page": "item"}) is None
    assert pagecache.route({"row": "saga", "id": ID}) == ("row", "saga")


def test_names_are_stable_across_runs():
    # FNV-1a 64 of the text: the same entry name in every interpreter, no hashlib
    assert pagecache._digest("") == "cbf29ce484222325"
    assert pagecache._digest("a") == "af63dc4c8601ec8c"


# ----- the query --------------------------------------------------------------------------------

@pytest.mark.parametrize("query", [
    "page=item&id=abc&t=12%3A34%3A56",
    "page=person&tmdb=6384&name=Pen%C3%A9lope+Cruz&from=REPARTO+DE+%C2%ABVOLVER%C2%BB&ci=2",
    "row=person&key=s%C3%B1&part=services&filter=all&t=&p=",
    "?page=genre&name=Ciencia%20ficci%C3%B3n&kind=movies&a=%2&b=%zz&c=%",
    "page=library&id=x&gridurl=a%3Db%26c",
])
def test_the_query_reads_as_urllib_reads_it(query):
    assert pagecache.parse(query) == dict(urllib.parse.parse_qsl(query.lstrip("?"), keep_blank_values=True))


def test_quote_reads_back():
    text = "page=item&id=1&t=12:34:56 ñ/«»?"
    assert urllib.parse.unquote(pagecache.quote(text)) == text
    assert pagecache.quote(text) == urllib.parse.quote(text, safe="")


# ----- entries ----------------------------------------------------------------------------------

def test_an_entry_reads_back_and_a_broken_one_is_none(tmp_path):
    entry = made(("page", "item"))
    pagecache.save(str(tmp_path), "item-" + ID + ".bin", entry)
    assert pagecache.load(str(tmp_path), "item-" + ID + ".bin") == entry
    (tmp_path / "item-broken.bin").write_bytes(b"\x00garbage")
    assert pagecache.load(str(tmp_path), "item-broken.bin") is None
    assert pagecache.load(str(tmp_path), "item-missing.bin") is None
    old = dict(entry, layout=pagecache.LAYOUT - 1)
    pagecache.save(str(tmp_path), "item-old.bin", old)
    assert pagecache.load(str(tmp_path), "item-old.bin") is None
    assert not [name for name in os.listdir(tmp_path) if name.endswith(".tmp")]


def test_a_page_lists_as_kept_then_again_while_made_anew_then_never():
    now = clock()
    page = ("page", "item")
    assert pagecache.verdict(made(page, 0.5, now), STAMP, (0, 0), now) == "fresh"
    assert pagecache.verdict(made(page, 10, now), STAMP, (0, 0), now) == "stale"
    assert pagecache.verdict(made(page, pagecache.MAX_AGE / 60 + 1, now), STAMP, (0, 0), now) is None


def test_a_list_of_cards_is_good_a_short_while_and_never_made_in_the_background():
    now = clock()
    row = ("row", "similar")
    assert pagecache.verdict(made(row, 20, now), STAMP, (0, 0), now) == "fresh"
    assert pagecache.verdict(made(row, pagecache.ROW_MAX_AGE / 60 + 1, now), STAMP, (0, 0), now) is None


def test_another_code_language_setting_or_theme_lists_nothing_kept():
    now = clock()
    entry = made(("page", "item"), 1, now)
    for other in (pagecache.stamp(9, 2, "es", 3, "Oscuro-azul"), pagecache.stamp(1, 2, "en", 3, "Oscuro-azul"),
                  pagecache.stamp(1, 2, "es", 4, "Oscuro-azul"), pagecache.stamp(1, 2, "es", 3, "Claro-azul")):
        assert pagecache.verdict(entry, other, (0, 0), now) is None


def test_a_change_ends_what_was_begun_before_it():
    now = clock()
    page, row = made(("page", "item"), 1, now), made(("row", "episodes"), 1, now)
    before, after = now - 120, now - 30
    # Everything (EPOCH)
    assert pagecache.verdict(page, STAMP, (after, 0), now) is None
    assert pagecache.verdict(row, STAMP, (after, 0), now) is None
    # The household's marks (ROWS): cards and lists of them, never another title's page
    assert pagecache.verdict(page, STAMP, (before, after), now) == "fresh"
    assert pagecache.verdict(row, STAMP, (before, after), now) is None
    assert pagecache.verdict(made(("page", "mylist"), 1, now), STAMP, (0, after), now) is None


def test_yesterdays_page_never_lists_again():
    # Próximamente says "mañana"
    now = time.mktime(time.strptime("2026-11-30 00:01", "%Y-%m-%d %H:%M"))
    assert pagecache.verdict(made(("page", "item"), 3, now), STAMP, (0, 0), now) is None


def test_forget_takes_a_titles_page_and_every_list_of_cards(tmp_path):
    folder = str(tmp_path)
    pagecache.save(folder, "item-" + ID + ".bin", made(("page", "item")))
    other = "item-" + "0" * 32 + ".bin"
    pagecache.save(folder, other, made(("page", "item")))
    time.sleep(0.02)
    pagecache.forget(folder, [ID, "../x", ""])
    assert not (tmp_path / ("item-" + ID + ".bin")).exists() and (tmp_path / other).exists()
    epoch, rows = pagecache.epochs(folder)
    assert epoch == 0 and rows > 0
    assert pagecache.verdict(pagecache.load(folder, other), STAMP, (epoch, rows)) == "fresh"
    pagecache.touch(folder)
    assert pagecache.verdict(pagecache.load(folder, other), STAMP, pagecache.epochs(folder)) is None


def test_the_oldest_go_beyond_keep(tmp_path, monkeypatch):
    for number in range(6):
        pagecache.save(str(tmp_path), "row-x-{}.bin".format(number), made(("row", "cast")))
        os.utime(tmp_path / "row-x-{}.bin".format(number), (1000 + number, 1000 + number))
    monkeypatch.setattr(pagecache, "KEEP", 4)
    pagecache.save(str(tmp_path), "row-x-6.bin", made(("row", "cast")))  # the newest: 7 over 4
    left = sorted(name for name in os.listdir(tmp_path) if name.endswith(".bin"))
    assert left == ["row-x-4.bin", "row-x-5.bin", "row-x-6.bin"]
    pagecache.clear(str(tmp_path))
    assert not [name for name in os.listdir(tmp_path) if name.endswith(".bin")]


# ----- what a kept listing loads ------------------------------------------------------------------

def imported(path):
    """What a module imports as it loads (a function's own imports load only when it runs: ahead's,
    on a page made anew)."""
    tree = ast.parse(path.read_text(encoding="utf-8"))
    names = set()
    for node in tree.body:
        if isinstance(node, ast.Import):
            names.update(alias.name for alias in node.names)
        elif isinstance(node, ast.ImportFrom):
            names.add(node.module)
    return names


def test_a_kept_listing_loads_nothing_a_cold_call_pays_for():
    # json, re, urllib.parse and the router are what a page call spent its time importing: in the PC's
    # Kodi the standard library compiles anew in every call (spec: Performance, Pages at once)
    assert imported(ROOT / "addons" / "script.module.kodyfin" / "lib" / "kodyfin" / "pagecache.py") == \
        {"marshal", "os", "time"}
    assert imported(PLUGIN / "resources" / "lib" / "fastpage.py") == \
        {"os", "time", "xbmc", "xbmcgui", "xbmcplugin", "xbmcvfs", "kodyfin"}


def test_a_kept_listing_takes_no_gui_lock_before_kodi_has_it():
    # While the video window waits for a page it holds Kodi's GUI lock: a window, a window property or
    # a condition would wait for the busy dialog (100 ms) whatever else the call did
    text = (PLUGIN / "resources" / "lib" / "fastpage.py").read_text(encoding="utf-8")
    serve = text[text.index("def serve("):]
    listed = serve[:serve.index("LISTED.append(True)")]
    for forbidden in ("xbmcgui.Window", "getCondVisibility", "getProperty(", ".setProperty(kodyfin", "Dialog"):
        assert forbidden not in listed
    router = (PLUGIN / "resources" / "lib" / "router.py").read_text(encoding="utf-8")
    assert "HOME = xbmcgui.Window(" not in router  # made when an action first uses it


def test_the_pages_opening_properties_are_the_ones_the_router_sets():
    # A kept person or Mi lista page gets them again from its own query (fastpage.opening): the router
    # must set no other property from how the page was opened
    router = (PLUGIN / "resources" / "lib" / "router.py").read_text(encoding="utf-8")
    person = router[router.index("def person_page("):router.index("def person_row(")]
    for name in ("t", "from", "ci", "player"):
        assert 'params.get("{}"'.format(name) in person
    for prop in ('"t": params.get("t", "")', '"filterkey"', '"eyebrow": params.get("from", "")',
                 '"castindex": params.get("ci", "")', '"fromplayer"'):
        assert prop in person
    fast = (PLUGIN / "resources" / "lib" / "fastpage.py").read_text(encoding="utf-8")
    for prop in ("kodyfin.t", "kodyfin.filterkey", "kodyfin.eyebrow", "kodyfin.castindex", "kodyfin.fromplayer"):
        assert prop in fast
