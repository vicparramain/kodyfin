"""The plugin's fastpage.py on the computer, with stand-ins for Kodi's modules: a kept page or row lists
as it was kept, with its opening's properties, its own path and a set of pictures other than the last
page's; one no longer good lists nothing here, and a page served old asks to be made again."""

import importlib
import sys
import time
import types
from pathlib import Path

import pytest

from kodyfin import pagecache

PLUGIN = Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin"
ID = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
OTHER = "0f1e2d3c4b5a69788796a5b4c3d2e1f0"
# The wall clock moved to today's local noon, still running, for the pages kept and for pagecache's own
# clock: a kept page ages by the day too, so the wall clock just after midnight made a page kept minutes
# before "yesterday's"
OFFSET = time.mktime(time.localtime()[:3] + (12, 0, 0, 0, 0, -1)) - time.time()


def clock():
    return time.time() + OFFSET


class NoonClock(object):
    """pagecache's time module, its time() moved to noon."""

    def __getattr__(self, name):
        return getattr(time, name)

    @staticmethod
    def time():
        return clock()


@pytest.fixture(autouse=True)
def noon(monkeypatch):
    monkeypatch.setattr(pagecache, "time", NoonClock())


class Recorded(object):
    """What Kodi was handed."""

    def __init__(self):
        self.properties, self.items, self.builtins, self.ended, self.category = {}, [], [], False, ""


@pytest.fixture
def kodi(tmp_path, monkeypatch):
    recorded = Recorded()
    profile = tmp_path / "profile"
    (profile / "pages").mkdir(parents=True)
    (profile / "settings.xml").write_text("<settings/>", encoding="utf-8")

    class ListItem(object):
        def __init__(self, label="", label2="", path="", offscreen=False):
            assert offscreen, "a listing never takes the GUI lock"
            self.label, self.label2, self.props, self.art, self.tag = label, label2, {}, {}, {}

        def setArt(self, art):
            self.art.update(art)

        def setProperties(self, values):
            self.props.update(values)

        def getVideoInfoTag(self):
            item = self

            class Tag(object):
                def __getattr__(self, name):
                    return lambda *args: item.tag.__setitem__(name, args)
            return Tag()

    def module(name, **attributes):
        made = types.ModuleType(name)
        made.__dict__.update(attributes)
        monkeypatch.setitem(sys.modules, name, made)

    module("xbmc", LOGDEBUG=0, LOGWARNING=2, ISO_639_1=1, log=lambda message, level=0: None,
           getLanguage=lambda form=0, region=False: "es", getInfoLabel=lambda label: "Oscuro-azul",
           executebuiltin=lambda command, wait=False: recorded.builtins.append(command))
    module("xbmcgui", ListItem=ListItem)
    module("xbmcplugin", SORT_METHOD_NONE=0,
           setProperty=lambda handle, key, value: recorded.properties.__setitem__(key, value),
           setPluginCategory=lambda handle, name: setattr(recorded, "category", name),
           setContent=lambda handle, content: None, addSortMethod=lambda handle, method: None,
           addDirectoryItems=lambda handle, items, total=0: recorded.items.extend(items),
           endOfDirectory=lambda handle, succeeded=True, cacheToDisc=True: setattr(recorded, "ended", True))
    module("xbmcvfs", translatePath=lambda path: str(profile) + "/")
    # No login: a page made anew sends nothing ahead (fastpage.ahead)
    module("xbmcaddon", Addon=lambda addon_id=None: types.SimpleNamespace(getSetting=lambda key: "",
                                                                          getAddonInfo=lambda key: "0.1.0"))
    monkeypatch.syspath_prepend(str(PLUGIN))
    for name in ("resources.lib.fastpage", "resources.lib", "resources"):
        monkeypatch.delitem(sys.modules, name, raising=False)
    fastpage = importlib.import_module("resources.lib.fastpage")
    return fastpage, recorded, profile


def keep(fastpage, query, minutes_ago=0.0, properties=None):
    params = pagecache.parse(query)
    item = fastpage.Item("Paprika", offscreen=True)
    item.setProperties({"id": ID, "Kind": "movie"})
    item.getVideoInfoTag().setResumePoint(60, 5400)
    value = pagecache.entry(pagecache.route(params), query, clock() - minutes_ago * 60, fastpage.stamp(),
                            properties or {"kodyfin.page": "movie", "kodyfin.id": ID}, "Paprika",
                            [item.data("plugin://plugin.video.kodyfin/?action=noop", False)])
    pagecache.save(fastpage.folder(), pagecache.key(params), value)


def test_a_kept_page_lists_with_its_own_path_and_a_set_of_pictures(kodi):
    fastpage, recorded, _ = kodi
    keep(fastpage, "page=item&id=" + ID + "&t=10:00:00")
    argv = ["plugin://plugin.video.kodyfin/", "7", "?page=item&id=" + ID + "&t=10:05:00"]
    assert fastpage.attempt(argv) is True and recorded.ended
    assert recorded.properties["kodyfin.path"] == argv[0] + argv[2]
    assert recorded.properties["kodyfin.page"] == "movie" and recorded.category == "Paprika"
    assert recorded.properties["kodyfin.artslot"] in ("a", "b")
    url, item, folder = recorded.items[0]
    assert item.label == "Paprika" and item.props == {"id": ID, "kind": "movie"} and not folder
    assert item.tag["setResumePoint"] == (60.0, 5400.0)
    assert not recorded.builtins  # fresh: nothing made again


def test_an_old_page_lists_and_is_made_again_in_the_background(kodi):
    fastpage, recorded, _ = kodi
    keep(fastpage, "page=item&id=" + ID + "&t=1", minutes_ago=10)
    assert fastpage.attempt(["plugin://plugin.video.kodyfin/", "7", "?page=item&id=" + ID + "&t=2"])
    assert len(recorded.builtins) == 1 and "action=refresh" in recorded.builtins[0]
    assert "path=plugin%3A%2F%2Fplugin.video.kodyfin%2F%3Fpage%3Ditem" in recorded.builtins[0]


def test_a_page_kept_before_a_mark_lists_nothing(kodi):
    fastpage, recorded, _ = kodi
    keep(fastpage, "page=item&id=" + ID + "&t=1", minutes_ago=1)
    pagecache.forget(fastpage.folder(), [ID])
    assert fastpage.serve(["plugin://plugin.video.kodyfin/", "7", "?page=item&id=" + ID + "&t=2"]) is False
    assert not recorded.ended and not recorded.properties and not fastpage.AHEAD


def test_a_person_page_takes_how_it_was_opened_from_its_own_query(kodi):
    fastpage, recorded, _ = kodi
    keep(fastpage, "page=person&tmdb=6384&t=1", properties={"kodyfin.page": "person", "kodyfin.personkey": "6384"})
    argv = ["plugin://plugin.video.kodyfin/", "7", "?page=person&tmdb=6384&from=REPARTO&ci=3&player=1&t=11:00:00"]
    assert fastpage.attempt(argv)
    assert recorded.properties["kodyfin.filterkey"] == "6384|11:00:00"
    assert recorded.properties["kodyfin.eyebrow"] == "REPARTO" and recorded.properties["kodyfin.castindex"] == "3"
    assert recorded.properties["kodyfin.fromplayer"] == "true" and "kodyfin.artslot" not in recorded.properties


def test_each_title_takes_the_other_set_of_pictures_and_keeps_it_listed_again(kodi):
    fastpage, _, _ = kodi
    first = fastpage.art_slot(ID)
    assert fastpage.art_slot(ID) == first  # the same page in place
    second = fastpage.art_slot(OTHER)
    assert second != first
    assert fastpage.art_slot(ID) == first  # Back: the other set again


def test_routes_never_kept_go_to_the_router(kodi):
    fastpage, recorded, _ = kodi
    for query in ("?row=continue", "?action=play&id=" + ID, "?row=saga", "?page=item&id=" + ID):
        assert fastpage.attempt(["plugin://plugin.video.kodyfin/", "7", query]) is False
    assert not recorded.ended
