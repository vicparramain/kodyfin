"""Inicio's YouTube row on the computer: kodyfin.apps reads the videos of YouTube's recommended channel from
the companion's file, and the plugin's youtuberow.py lists them as cards, with stand-ins for Kodi's
modules. A card shows YouTube's own thumbnail at the card's size, the channel and the length under it,
and opens the video in YouTube through the companion; an older companion's file (0.8.0: no channel per
video) still lists, and anything odd is left out. Video ids, rows, titles and channels are invented."""

import importlib
import json
import sys
import types
from pathlib import Path

import pytest

from kodyfin import apps

PLUGIN = Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin"
LAUNCH = ("com.kodyfin.home,,,kodyfin-home://launch?target=preview&package=com.google.android.youtube.tv&row={},,,,,"
          "com.kodyfin.home.LaunchActivity")
VIDEOS = {"channel": "Recomendado", "items": [
    {"row": 31, "title": "Un barco de papel que flota", "duration": 754000, "author": "Taller Inventado",
     "image": "https://i.ytimg.com/vi/AbCdEfGh123/maxresdefault.jpg?sqp=-oaymwEmCIAKENAF&rs=AOn4CLB"},
    # As 0.8.0 writes it: no channel per video
    {"row": 32, "title": "Sopa de prueba en diez pasos", "duration": 3725000,
     "image": "https://i9.ytimg.com/vi_webp/Zz9-_yY8xQ0/sddefault.webp"},
    {"row": 33, "title": "Sin imagen ni duración", "image": "", "duration": None, "author": None},
    {"title": "Sin fila", "duration": 60000},
    {"row": 34, "title": "   "},
    {"row": True, "title": "Fila rara"},
    "nada",
]}


def companion_file(folder, youtube, version=2):
    """The companion's apps.json as 0.8.x writes it, YouTube's row in its youtube field."""
    folder.mkdir(parents=True, exist_ok=True)
    data = {"version": version, "apps": [], "continue": []}
    if youtube is not None:
        data["youtube"] = youtube
    (folder / apps.COMPANION_FILE).write_text(json.dumps(data), encoding="utf-8")


def test_the_companions_videos_are_read_with_youtubes_thumbnail_at_the_cards_size(tmp_path):
    companion_file(tmp_path, VIDEOS)
    channel, videos = apps.read_youtube(str(tmp_path))
    assert channel == "Recomendado"
    assert videos == [
        apps.Video(31, "Un barco de papel que flota", "https://i.ytimg.com/vi/AbCdEfGh123/hqdefault.jpg", 754000,
                   "Taller Inventado"),
        apps.Video(32, "Sopa de prueba en diez pasos", "https://i.ytimg.com/vi/Zz9-_yY8xQ0/hqdefault.jpg", 3725000,
                   ""),
        apps.Video(33, "Sin imagen ni duración", "", 0, ""),
    ]
    assert apps.youtube_launch(videos[0]) == LAUNCH.format(31)
    # Any other picture stays as it is
    assert apps.youtube_image("https://example.org/a/b.jpg", str(tmp_path)) == "https://example.org/a/b.jpg"


def test_no_file_an_unknown_version_or_no_videos_list_nothing(tmp_path):
    assert apps.read_youtube(str(tmp_path)) == ("", [])
    companion_file(tmp_path, VIDEOS, version=99)
    assert apps.read_youtube(str(tmp_path)) == ("", [])
    companion_file(tmp_path, None)  # a companion before 0.8.0
    assert apps.read_youtube(str(tmp_path)) == ("", [])
    companion_file(tmp_path, {"channel": "Recomendado", "items": "nada"})
    assert apps.read_youtube(str(tmp_path)) == ("", [])
    (tmp_path / apps.COMPANION_FILE).write_text("{roto", encoding="utf-8")
    assert apps.read_youtube(str(tmp_path)) == ("", [])


@pytest.fixture
def youtuberow(tmp_path, monkeypatch):
    profile = tmp_path / "profile"
    profile.mkdir()
    listed = {}

    class Addon(object):
        def __init__(self, addon_id=None):
            pass

        def getLocalizedString(self, string_id):
            return {30007: "{minutes} min", 30008: "{hours} h {minutes} min", 30231: "{hours} h",
                    31025: "OK lo abre en YouTube."}.get(string_id, "")

    def module(name, **attributes):
        made = types.ModuleType(name)
        made.__dict__.update(attributes)
        monkeypatch.setitem(sys.modules, name, made)

    module("xbmc", LOGINFO=1, log=lambda message, level=1: None, getInfoLabel=lambda label: "")
    module("xbmcgui")
    module("xbmcplugin")
    module("xbmcaddon", Addon=Addon)
    module("xbmcvfs", translatePath=lambda path: str(profile) + "/")
    monkeypatch.setattr(apps, "COMPANION_FOLDER", str(tmp_path / "no companion"))  # not the TV
    monkeypatch.syspath_prepend(str(PLUGIN))
    for name in ("resources.lib.youtuberow", "resources.lib.fastpage", "resources.lib", "resources"):
        monkeypatch.delitem(sys.modules, name, raising=False)
    row = importlib.import_module("resources.lib.youtuberow")
    fastpage = importlib.import_module("resources.lib.fastpage")
    monkeypatch.setattr(fastpage, "finish", lambda handle, items, content=True: listed.update(
        handle=handle, items=items, content=content))
    return row, profile / apps.DEV_FOLDER, listed


def test_each_video_is_a_card_that_opens_youtube_on_it(youtuberow):
    row, folder, listed = youtuberow
    companion_file(folder, VIDEOS)
    row.run(["plugin://plugin.video.kodyfin/", "7", "?row=youtube&v=1"])
    assert listed["handle"] == 7 and not listed["content"]
    (url, is_folder, label, _, properties, art, tag), old, bare = listed["items"]
    assert (url, is_folder, label) == ("plugin://plugin.video.kodyfin/?action=noop&youtube=31", False,
                                       "Un barco de papel que flota")
    assert art == {"landscape": "https://i.ytimg.com/vi/AbCdEfGh123/hqdefault.jpg",
                   "thumb": "https://i.ytimg.com/vi/AbCdEfGh123/hqdefault.jpg"}
    # A service's card, as Seguir viendo's: the skin opens it, the item menu has nothing for it
    assert {name: properties[name] for name in ("kind", "service", "package", "launch")} == {
        "kind": "service", "service": "YouTube", "package": apps.YOUTUBE_TV, "launch": LAUNCH.format(31)}
    assert (properties["chip"], properties["remaining"], properties["meta"], properties["plot"]) == (
        "Taller Inventado", "13 min", "Taller Inventado · 13 min", "OK lo abre en YouTube.")
    assert properties["titlemode"] == "none"  # the title shows in the hero, over the picture's frame
    assert tag[0] == "Un barco de papel que flota"
    # 0.8.0's video: YouTube where the channel goes; none with no picture draws its title on the tone
    old_properties = old[4]
    assert (old_properties["chip"], old_properties["meta"], old_properties["launch"]) == (
        "YouTube", "YouTube · 1 h 2 min", LAUNCH.format(32))
    bare_properties = bare[4]
    assert (bare[5], bare_properties["remaining"], bare_properties["meta"], bare_properties["titlemode"]) == (
        {}, "", "YouTube", "text")


def test_without_the_companions_videos_the_row_lists_nothing(youtuberow):
    row, folder, listed = youtuberow
    row.run(["plugin://plugin.video.kodyfin/", "3", "?row=youtube&v="])
    assert listed["items"] == []
