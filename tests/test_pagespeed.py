"""tools/pagespeed.py reads a page's opening from Kodi's debug log: the steps it finds in a made-up log."""

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))

import dev  # noqa: E402
import pagespeed  # noqa: E402

ID = "0123456789abcdef0123456789abcdef"  # invented
SCRIPT = r"C:\Kodi\addons\plugin.video.kodyfin\default.py"


def line(ms, thread, message):
    return "2026-12-02 21:00:{:02d}.{:03d} T:{}   debug <general>: {}".format(ms // 1000, ms % 1000, thread, message)


def call(start_ms, thread, invoker, query, listed, ended_ms):
    """A plugin call's lines as Kodi 22 writes them: the runner, the invoker's steps and arguments, our line."""
    return [
        line(start_ms, 900, "CScriptRunner: running add-on script Kodyfin('plugin://plugin.video.kodyfin/', '12', "
                            "'{}')".format(query)),
        line(start_ms + 1, thread, "CPythonInvoker({}, {}): start processing".format(invoker, SCRIPT)),
        line(start_ms + 30, thread, 'CPythonInvoker({}, {}): the source file to load is "{}"'.format(
            invoker, SCRIPT, SCRIPT)),
        line(start_ms + 30, thread, "CPythonInvoker({}): adding args:".format(invoker)),
        line(start_ms + 30, thread, "CPythonInvoker({}):  plugin://plugin.video.kodyfin/".format(invoker)),
        line(start_ms + 30, thread, "CPythonInvoker({}):  12".format(invoker)),
        line(start_ms + 30, thread, "CPythonInvoker({}):  {}".format(invoker, query)),
        line(start_ms + 31, thread, 'CPythonInvoker({}, {}): instantiating addon using automatically obtained id of '
                                    '"plugin.video.kodyfin" dependent on version 3.0.0 of the xbmc.python api'.format(
                                        invoker, SCRIPT)),
        line(ended_ms - 1, thread, listed),
        line(ended_ms, thread, "CPythonInvoker({}, {}): script successfully run in 50ms".format(invoker, SCRIPT)),
    ]


def opening():
    page = "?page=item&id={}&kind=movie&t=21:00:00".format(ID)
    lines = [
        line(1000, 100, "CInputManager::HandleKey: return (0xf00d) pressed, window 10000, action is Select"),
        line(1001, 100, "Activating window ID: 10025"),
        line(1170, 100, "------ Window Deinit (Home.xml) ------"),
        line(1183, 100, "------ Window Init (MyVideoNav.xml) ------"),
        line(1300, 100, "CGUIMediaWindow::GetDirectory (plugin://plugin.video.kodyfin/{})".format(page)),
    ]
    lines += call(1310, 300, 7, page, "kodyfin: page=item listed 1 at once in 4 ms (fresh)", 1362)
    lines += call(1400, 301, 8, "?row=cast&id={}".format(ID),
                  "kodyfin: row=cast listed 10 in 420 ms (imports 80, made 330, handed to Kodi 10)", 1840)
    return lines


def test_the_log_gives_each_step_from_the_key():
    dev.TARGET = object.__new__(dev.Pc)
    transition = pagespeed.transitions()["page"]
    key = pagespeed.log_time("2026-12-02 21:00:01.000")
    focus = [(key - 0.016 + 0.05, "5300", "Inicio", False), (key - 0.016 + 0.38, "8000", "Vídeos", True)]
    record = pagespeed.summarise("page", transition, {"kind": "movie"}, key - 0.016, key + 0.37, focus,
                                 ("8000", "8100"), opening(), {"appear": 330.0})
    steps = record["steps"]
    assert steps["key_lag_ms"] == 16
    assert (steps["activate"], steps["old_deinit"], steps["new_init"], steps["getdir"]) == (1, 170, 183, 300)
    assert (steps["call_runner"], steps["call_start"], steps["call_interpreter"]) == (310, 311, 340)
    assert (steps["call_running"], steps["call_listed"], steps["call_ended"]) == (341, 361, 362)
    assert steps["call_path"] == "fresh" and steps["call_python_ms"] == 4
    assert steps["focus"] == 380  # from the key's sending, once the page listed (361 ms after the key)
    assert steps["frame_appear"] == 330
    assert steps["rows"] == 1 and steps["rows_listed_last"] == 839
    assert record["rows"][0]["path"] == "made" and "<id>" in record["rows"][0]["query"]


def test_a_focus_on_the_last_listings_hidden_buttons_does_not_count():
    dev.TARGET = object.__new__(dev.Pc)
    transition = pagespeed.transitions()["page"]
    key = pagespeed.log_time("2026-12-02 21:00:01.000")
    # Kodi focuses the old page's buttons as the window opens, its listing not yet the page's
    focus = [(key + 0.2, "8000", "Vídeos", False), (key + 0.3, "8000", "Vídeos", True),
             (key + 0.4, "8000", "Vídeos", True)]
    record = pagespeed.summarise("page", transition, {}, key, key + 0.4, focus, ("8000", "8100"), opening(), {})
    assert record["steps"]["focus"] == 400  # neither before the listing's own path nor before it listed (361)


def test_calls_are_told_apart_by_their_arguments():
    calls = pagespeed.calls_of(pagespeed.parse_log(opening()))
    assert sorted(call["query"].split("&")[0] for call in calls.values()) == ["?page=item", "?row=cast"]
    made = next(call for call in calls.values() if call["query"].startswith("?row="))
    assert made["path"] == "made" and made["detail"]["made_ms"] == 330


def test_inicio_holds_every_button_texture_the_video_window_allocates():
    """Includes.xml's PageTextures are what tools/skin_assets.py pagetextures writes today: a page button
    added without them would be decoded again as each page opens from Inicio."""
    import pytest
    pytest.importorskip("numpy")  # skin_assets needs it; CI installs only pytest and pillow
    import skin_assets
    text = (ROOT / "addons" / "skin.kodyfin.tv" / "1080i" / "Includes.xml").read_text(encoding="utf-8")
    begin = text.index(skin_assets.PAGE_TEXTURES_BEGIN)
    end = text.index(skin_assets.PAGE_TEXTURES_END) + len(skin_assets.PAGE_TEXTURES_END)
    assert text[begin:end] == skin_assets.page_textures_block()
    assert "<include>PageTexturesHeld</include>" in (ROOT / "addons" / "skin.kodyfin.tv" / "1080i" / "Home.xml").read_text(
        encoding="utf-8")


def test_a_rail_place_is_reached_past_the_icons_between(monkeypatch):
    """rail:<icon>: Down from Inicio's icon past every icon shown between, the last Down timed; Juegos' icon
    shows only once games are set up. One Down from Inicio's opened Películas once Películas and Series came
    between Inicio and Mi lista, and that was timed as Mi lista (the TV, 2 December 2026)."""
    transitions = pagespeed.transitions()
    for games in (False, True):
        monkeypatch.setattr(pagespeed, "holds", lambda condition: games or condition != "Control.IsVisible(9004)")
        # Mi lista right under Buscar, above Inicio (the user, 2 December 2026): one Up
        assert pagespeed.timed_keys(transitions["mylist"]) == ([], "up")
        assert pagespeed.timed_keys(transitions["mylist-ok"]) == (["up"], "return")
        # Películas, Series, Anime, Documentales, Juegos when shown
        assert pagespeed.timed_keys(transitions["settings"]) == (["down"] * (5 if games else 4), "down")
        assert pagespeed.timed_keys(transitions["search"]) == (["up"], "up")  # past Mi lista


def test_the_tools_rail_order_is_the_skins():
    """pagespeed.RAIL in the order the skin's Rail chains its icons with Down (Includes.xml's RailButton params)."""
    import xml.etree.ElementTree as ET
    root = ET.parse(ROOT / "addons" / "skin.kodyfin.tv" / "1080i" / "Includes.xml").getroot()
    rail = next(include for include in root.iter("include") if include.get("name") == "Rail")
    down = {}
    for button in rail.iter("control"):
        look = button.find("include[@content='RailButton']")
        if button.get("type") == "button" and look is not None:
            down[button.get("id")] = next(param.get("value") for param in look.findall("param")
                                          if param.get("name") == "down")
    chain, icon = [pagespeed.RAIL[0]], pagespeed.RAIL[0]
    while down.get(icon, "noop") != "noop":
        icon = down[icon]
        chain.append(icon)
    assert tuple(chain) == pagespeed.RAIL


def test_a_rail_switch_that_opened_another_place_is_not_timed_as_its_page():
    dev.TARGET = object.__new__(dev.Pc)
    transition = pagespeed.transitions()["mylist"]
    grid = "?page=library&kind=movies&t=21:00:00"
    lines = [line(700, 100, "CInputManager::HandleKey: down (0xf081) pressed, window 10000, action is Down"),
             line(850, 100, "CInputManager::HandleKey: down (0xf081) pressed, window 10000, action is Down"),
             line(1000, 100, "CInputManager::HandleKey: down (0xf081) pressed, window 10000, action is Down"),
             line(1600, 100, "Activating window ID: 10025")]
    lines += call(1700, 300, 9, grid, "kodyfin: page=library listed 126 in 840 ms (imports 78, made 760, "
                                      "handed to Kodi 2)", 2560)
    key = pagespeed.log_time("2026-12-02 21:00:01.000")
    record = pagespeed.summarise("mylist", transition, {"keys_before": 2}, key, None, [], (), lines, {})
    record["run"] = 1
    steps = record["steps"]
    assert steps["activate"] == 600  # from the last Down, the timed one
    assert "call_path" not in steps and "done" not in steps  # the grid's call is not Mi lista's
    kept = {"transition": "mylist", "run": 2, "steps": {"call_path": "fresh", "frame_appear": 800, "done": 700}}
    table = pagespeed.tabulate([[record, kept]], ["session"])
    assert "frame_appear" in table and "800 (800-800)" in table
    assert "never-reached fresh" in table and "left out: session: 1" in table
    assert "NEVER REACHED" in pagespeed.line_of(record)
