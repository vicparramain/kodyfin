"""The plugin's wrappedview.py on the computer, with stand-ins for Kodi's modules: a summary's cards are published
as Window(Home)'s kodyfin.wrapped.* (every name the skin's dialog reads, only what changed) before the dialog opens,
each card on a scene of its own, its row's ends and keys leading to the cards beside it, and OK to a page. The
summary is invented."""

import importlib
import re
import sys
import types
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
PLUGIN = ROOT / "addons" / "plugin.video.kodyfin"
DIALOG = ROOT / "addons" / "skin.kodyfin.tv" / "1080i" / "Custom_1137_Wrapped.xml"
KODI = {21 + 10: "November", 21 + 11: "December", 21 + 9: "October", 11 + 4: "Friday", 51 + 11: "Dec"}


def title(item_id, name, kind, minutes, genres=("Drama",)):
    return {"id": item_id, "name": name, "year": 2024, "kind": kind, "genres": list(genres), "anime": False,
            "minutes": minutes, "plays": 1, "episodes": 0}


SUMMARY = {"kind": "month", "key": "2026-11", "start": "2026-11-01", "end": "2026-12-01", "minutes": 657,
           "hours": 11, "films": 2, "episodes": 8, "series": 2, "days": [45, 24, 48, 0, 220, 155, 165], "weekday": 4,
           "weekday_share": 33, "streak": 3, "streak_from": "2026-11-13", "streak_to": "2026-11-15", "active_days": 5,
           "dates": ["2026-11-01", "2026-11-06", "2026-11-13", "2026-11-14", "2026-11-15"], "months": {"11": 657},
           "anime_share": 0, "genres": [{"name": "Drama", "share": 56}, {"name": "Misterio", "share": 18}],
           "titles": [title("s-0001", "Orilla Norte", "Series", 245), title("f-0001", "Faro del Norte", "Movie", 240),
                      title("f-0002", "Cobalto", "Movie", 100)],
           "top_series": {"id": "s-0001", "name": "Orilla Norte", "year": 2024, "kind": "Series", "genres": ["Drama"],
                          "episodes": 5, "hours": 4},
           "top_film": {"id": "f-0001", "name": "Faro del Norte", "year": 2021, "kind": "Movie", "genres": ["Drama"],
                        "plays": 2, "why": "again"},
           "genre_title": "s-0001", "anime_title": "", "unfinished": [["f-0002", "Movie"]],
           "suggest": {"title": "Bruma", "ids": ["x-0001"]}, "coming": [{"id": "s-0001", "date": "2026-12-12",
                                                                        "season": 2, "episode": 1}],
           "previous": {"minutes": 300, "genres": ["Comedia"]}, "saved": {"seconds": 900, "skips": 6, "credits": 2,
                                                                         "filler": 0},
           "art": {"s-0001": {"name": "Orilla Norte", "kind": "Series", "poster": "p1", "backdrop": "b1"},
                   "f-0001": {"name": "Faro del Norte", "kind": "Movie", "poster": "p2", "backdrop": "b2"},
                   "f-0002": {"name": "Cobalto", "kind": "Movie", "poster": "p3", "backdrop": ""},
                   "x-0001": {"name": "Niebla", "kind": "Movie", "year": 2019, "poster": "p4", "backdrop": "b4"}},
           "others": [], "texts": {"hours": "11 horas de buena compañía"}, "ai": {"state": "ok", "tries": 1}}


@pytest.fixture
def view(monkeypatch):
    posted, home = [], {}

    def run(command):
        posted.append(command)
        found = re.match(r'SetProperty\(([^,]+),"(.*)",home\)$', command)
        if found:
            home[found.group(1)] = found.group(2)
        found = re.match(r"ClearProperty\(([^,]+),home\)$", command)
        if found:
            home.pop(found.group(1), None)

    def module(name, **attributes):
        made = types.ModuleType(name)
        made.__dict__.update(attributes)
        monkeypatch.setitem(sys.modules, name, made)

    module("xbmc", ISO_639_1=0, getLanguage=lambda kind=None: "en", executebuiltin=run,
           getLocalizedString=lambda number: KODI.get(number, "K{}".format(number)),
           getInfoLabel=lambda label: home.get(label[len("Window(home).Property("):-1], ""))
    module("xbmcvfs", translatePath=lambda path: path)
    monkeypatch.syspath_prepend(str(PLUGIN))
    for name in ("resources.lib.wrappedview", "resources.lib", "resources"):
        monkeypatch.delitem(sys.modules, name, raising=False)
    return importlib.import_module("resources.lib.wrappedview"), posted, home


def string(number):
    return "s{}".format(number)


def image(item_id, kind, tag):
    return "{}/{}/{}".format(kind, item_id, tag)


def test_every_name_the_dialog_reads_is_published(view):
    wrappedview, _, _ = view
    published = set(wrappedview.values(SUMMARY, string, image))
    text = DIALOG.read_text(encoding="utf-8")
    read = set(re.findall(r"kodyfin\.wrapped\.([a-z0-9.]+?)\)", text))
    read |= set(re.findall(r"SetProperty\(kodyfin\.wrapped\.([a-z0-9.]+),", text))
    assert read and read <= published, sorted(read - published)


def test_the_cards_their_scenes_and_where_ok_and_the_keys_lead(view):
    wrappedview, posted, home = view
    wrappedview.show(SUMMARY, string, image)
    assert posted[-1] == "ActivateWindow(1137)"
    value = lambda name: home.get("kodyfin.wrapped." + name, "")  # noqa: E731
    shown = ["hours", "top", "favourites", "genres", "days", "unfinished", "suggest", "coming", "versus", "saved",
             "closing"]
    assert [value("at." + card) for card in shown] == [str(place) for place in range(1, 12)]
    assert value("at.mosaic") == value("at.anime") == "" and value("count") == "11"
    # Each card on a backdrop of its own while there are titles enough (Cobalto has none), the one after the first
    # drawn ahead; each card one idea: its head and one line, Gemini's where it wrote one
    assert (value("scene.hours"), value("scene.top"), value("scene.favourites")) ==         ("Backdrop/s-0001/b1", "Backdrop/f-0001/b2", "Backdrop/s-0001/b1")
    assert value("scene.suggest") == "Backdrop/x-0001/b4"
    assert (value("sceneat.2"), value("kindat.2"), value("ahead"), value("aheadkind")) ==         ("Backdrop/f-0001/b2", "top", "Backdrop/f-0001/b2", "top")
    assert (value("head.hours"), value("line.hours")) == ("s31202", "11 horas de buena compañía")
    assert (value("head.top"), value("line.top")) == ("K31252", "K31253")
    assert value("head.favourites") == "Orilla Norte" and value("line.favourites") == "s31219 · s31207"
    assert value("goat.1").startswith("plugin://plugin.video.kodyfin/?page=item&id=s-0001&kind=series&t=")
    assert value("goat.2") == "" and value("kindat.12") == ""
    assert value("top.2.path").startswith("plugin://plugin.video.kodyfin/?page=item&id=f-0001&kind=movie&t=")
    assert (value("top.1.rank"), value("top.1.poster"), value("top.3.note")) == ("1", "Primary/s-0001/p1", "s30008")
    assert (value("head.versus"), value("line.versus")) == ("+6 h", "s31223 · s31225")
    assert (value("head.saved"), value("line.saved")) == ("s30007", "K31266, K31267")
    assert (value("coming.1.name"), value("coming.1.note")) == ("Orilla Norte", "12 Dec · s30005")
    # The calendar: Monday first; per week row one band under the streak's days, circles on its ends, dots under
    # the other days watched; a day nothing was watched on is faint
    assert (value("cal.6"), value("cal.5"), value("weekday.0")) == ("1", "", "K41")
    assert (value("cal.18"), value("cal.19"), value("cal.7.off"), value("cal.6.off")) ==         ("[COLOR dark.ink]13[/COLOR]", "14", "1", "")
    assert (value("calrow.2.band"), value("calrow.2.ends")) == ("57.143,96.429", "57.143,67.857,85.714,96.429")
    assert (value("calrow.0.dots"), value("calrow.1.dots"), value("calrow.1.band")) ==         ("90.179,91.964", "61.607,63.393", "")
    assert value("line.genres") == "s31211"
    before = len(posted)
    wrappedview.show(SUMMARY, string, image)  # the same summary again: only the opening's stamps change
    # Only what carries the opening's stamp may go again: a page's link, whichever card holds it (the two
    # openings may fall in different seconds: CI's Python 3.13, 3 December 2026)
    assert all("page=item" in command or "Activate" in command for command in posted[before:])
    wrappedview.prepare(SUMMARY, string, image, now=100)  # made ahead as the focus rests on Ajustes' row...
    before = len(posted)
    wrappedview.show(SUMMARY, string, image, now=100)  # ...OK opens them with nothing left to send
    assert posted[before:] == ["ActivateWindow(1137)"]
