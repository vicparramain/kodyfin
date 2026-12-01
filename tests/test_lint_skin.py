"""tools/lint_skin.py's check that a texture's borders fit its control, on controls written here."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "tools"))
import lint_skin  # noqa: E402


def pill(border, height=44):
    return ET.fromstring('<control type="image"><width>200</width><height>{}</height>'
                         '<texture border="{}">shapes/r22.png</texture></control>'.format(height, border))


def test_borders_taller_than_their_control_are_found():
    """The season pill as it was (1 December 2026): 44 px tall, 24 at the top and the bottom, so the
    two slices overlapped by 4 px and the band showed as a line while the page faded."""
    assert lint_skin.border_overflows(pill("24")) == [("<texture>", "24", 200.0, 44.0)]
    assert lint_skin.border_overflows(pill("28", height=52))


def test_borders_that_meet_or_leave_room_pass():
    for border in ("24,22,24,22", "22", "0", "100,22,100,22"):
        assert lint_skin.border_overflows(pill(border)) == []


def test_a_look_include_counts_and_sizes_known_only_at_run_time_pass():
    button = ET.fromstring('<control type="button"><width>auto</width><height>52</height>'
                           '<include content="LookButton"><param name="focus" value="a.png"/>'
                           '<param name="border" value="56,30,52,30"/></include></control>')
    assert lint_skin.border_overflows(button) == [("LookButton", "56,30,52,30", None, 52.0)]
    later = ET.fromstring('<control type="image"><width>$PARAM[w]</width><height>$PARAM[h]</height>'
                          '<texture border="$PARAM[border]">a.png</texture></control>')
    assert lint_skin.border_overflows(later) == []


def test_a_progress_fill_and_a_slider_nib_are_not_drawn_at_the_controls_size():
    bar = ET.fromstring('<control type="progress"><width>280</width><height>6</height>'
                        '<texturebg border="3">shapes/bar.png</texturebg>'
                        '<midtexture border="30">shapes/bar.png</midtexture></control>')
    assert lint_skin.border_overflows(bar) == []
