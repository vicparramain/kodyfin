"""The player's Temporizador (kodyfin.sleeptimer): when it fires, warns and gives way to a key."""

from kodyfin import sleeptimer
from kodyfin.sleeptimer import Timer


def test_minutes_fire_when_they_are_up_fading_first():
    timer = Timer()
    timer.arm("15", 100.0)
    assert timer.armed and timer.minutes_left(100.0) == 15
    assert not timer.fading(100.0 + 15 * 60 - 2) and timer.fading(100.0 + 15 * 60 - 1)
    assert not timer.due(100.0 + 15 * 60 - 0.5) and timer.due(100.0 + 15 * 60)
    assert timer.choice(100.0) == "15" and timer.choice(100.0 + 10 * 60) == "15"


def test_the_end_fires_before_anything_next_starts():
    timer = Timer()
    timer.arm("end", 0.0)
    assert timer.left(0.0) is None  # the end not known yet
    assert timer.left(0.0, 1000.0, 1500.0) == 500.0 - sleeptimer.STOP_BEFORE_END
    assert timer.due(0.0, 1500.0 - sleeptimer.STOP_BEFORE_END, 1500.0)
    assert timer.minutes_left(0.0, 1000.0, 1500.0) == 9 and timer.choice(0.0) == "end"


def test_a_minute_before_one_toast_and_any_key_then_cancels():
    timer = Timer()
    timer.arm("30", 0.0)
    assert not timer.warn(30 * 60 - 61)
    assert timer.warn(30 * 60 - 59)
    assert not timer.warn(30 * 60 - 50)  # once
    warned = 30 * 60 - 59
    assert not timer.keyed(warned + 10, idle=200)  # no key since the toast
    assert timer.keyed(warned + 10, idle=3) and not timer.armed  # a key: watching on
    assert not timer.due(30 * 60)


def test_a_key_before_the_toast_changes_nothing():
    timer = Timer()
    timer.arm("60", 0.0)
    assert not timer.keyed(10.0, idle=0) and timer.armed


def test_off_and_anything_else_cancel():
    timer = Timer()
    timer.arm("90", 0.0)
    timer.arm("off", 1.0)
    assert not timer.armed and timer.choice(1.0) == "off" and timer.left(1.0) is None
    timer.arm("45", 1.0)
    assert not timer.armed
    assert not timer.warn(1.0) and not timer.due(1.0)


def test_the_osd_menu_marks_what_is_armed(monkeypatch):
    import importlib.util
    import sys
    import types
    from pathlib import Path
    for name in ("xbmc", "xbmcaddon", "xbmcgui"):
        monkeypatch.setitem(sys.modules, name, types.ModuleType(name))
    path = Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin" / "resources" / "lib" / "sleepmenu.py"
    spec = importlib.util.spec_from_file_location("sleepmenu_under_test", path)
    menu = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(menu)
    words = {31021: "Al terminar este episodio", 31022: "Al terminar esta película", 31023: "{0} minutos",
             31024: "Desactivar"}
    labels = [label for _, label in menu.options(words.get, episode=False)]
    assert labels == ["Al terminar esta película", "15 minutos", "30 minutos", "60 minutos", "90 minutos", "Desactivar"]
    assert [choice for choice, _ in menu.options(words.get, episode=True)] == list(sleeptimer.CHOICES)
    assert menu.armed("", True) == "end" and menu.armed("", False) == "off"
    assert menu.armed("23 min", False) == "30" and menu.armed("90 min", False) == "90"
    assert menu.armed("al terminar", False) == "off"
