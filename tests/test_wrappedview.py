"""The plugin's wrappedview.py on the computer, with stand-ins for Kodi's modules: a summary's cards are published
as Window(Home)'s kodyfin.wrapped.* (every name the skin's dialog reads, each time) before the dialog opens, and a
card the summary has not is passed over. The summary is invented."""

import importlib
import re
import sys
import types
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
PLUGIN = ROOT / "addons" / "plugin.video.kodyfin"
DIALOG = ROOT / "addons" / "skin.kodyfin.tv" / "1080i" / "Custom_1137_Wrapped.xml"
KODI = {21 + 10: "November", 21 + 11: "December", 11 + 4: "Friday"}

SUMMARY = {"kind": "month", "key": "2026-11", "start": "2026-11-01", "end": "2026-12-01", "minutes": 657,
           "hours": 11, "films": 2, "episodes": 8, "series": 2, "days": [45, 24, 48, 0, 220, 155, 165], "weekday": 4,
           "weekday_share": 33, "streak": 6, "active_days": 9, "anime_share": 0,
           "genres": [{"name": "Drama", "share": 56}, {"name": "Misterio", "share": 18}],
           "top_series": {"id": "s-0001", "name": "Orilla Norte", "year": 2024, "kind": "Series", "genres": ["Drama"],
                          "episodes": 5, "hours": 4, "poster": "tag1"},
           "top_film": {"id": "f-0001", "name": "Faro del Norte", "year": 2021, "kind": "Movie", "genres": ["Drama"],
                        "plays": 2, "why": "again"},
           "others": [], "texts": {"hours": "11 horas de buena compañía"}, "ai": {"state": "ok", "tries": 1}}


@pytest.fixture
def view(monkeypatch):
    posted = []

    def module(name, **attributes):
        made = types.ModuleType(name)
        made.__dict__.update(attributes)
        monkeypatch.setitem(sys.modules, name, made)

    module("xbmc", ISO_639_1=0, getLanguage=lambda kind=None: "en", executebuiltin=posted.append,
           getLocalizedString=lambda number: KODI.get(number, "Day{}".format(number)))
    module("xbmcvfs", translatePath=lambda path: path)
    monkeypatch.syspath_prepend(str(PLUGIN))
    for name in ("resources.lib.wrappedview", "resources.lib", "resources"):
        monkeypatch.delitem(sys.modules, name, raising=False)
    return importlib.import_module("resources.lib.wrappedview"), posted


def string(number):
    return "s{}".format(number)


def test_every_name_the_dialog_reads_is_published(view):
    wrappedview, _ = view
    published = set(wrappedview.values(SUMMARY, string, lambda item_id, tag: "url/" + item_id))
    read = set(re.findall(r"kodyfin\.wrapped\.([a-z0-9.]+?)\)", DIALOG.read_text(encoding="utf-8")))
    read |= set(re.findall(r"SetProperty\(kodyfin\.wrapped\.([a-z0-9.]+),", DIALOG.read_text(encoding="utf-8")))
    assert read and read <= published, sorted(read - published)


def test_a_summary_without_anime_skips_its_card_and_opens_after_its_values(view):
    wrappedview, posted = view
    wrappedview.show(SUMMARY, string, lambda item_id, tag: "url/{}/{}".format(item_id, tag))
    assert posted[-1] == "ActivateWindow(1137)"
    values = dict(re.match(r'SetProperty\(kodyfin\.wrapped\.([^,]+),"(.*)",home\)$', command).groups()
                  for command in posted if command.startswith("SetProperty"))
    cleared = {re.match(r"ClearProperty\(kodyfin\.wrapped\.([^,]+),home\)$", command).group(1)
               for command in posted if command.startswith("ClearProperty")}
    assert (values["count"], values["at.closing"], values["card"]) == ("6", "6", "1")
    assert {"at.anime", "anime", "anime.range", "film.poster", "genre.3.name"} <= cleared
    assert values["series.poster"] == "url/s-0001/tag1" and values["eyebrow"] == "S31200 · NOVEMBER 2026"
    assert values["line.hours"] == "11 horas de buena compañía" and "line.counts" in cleared
    assert values["genre.2.range"] == "0,32" and values["day.4.range"] == "0,100" and "day.3.range" in cleared
    assert values["weekday"] == "Friday" and values["day.4.top"] == "true"
