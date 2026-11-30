"""A title watched reloads only the rows of Inicio that show it (kodyfin.shown): each row notes the
cards it lists, the service finds the rows showing the title or a copy of it, and each row's path
carries its own property for that (Rows.xml)."""

import re
from pathlib import Path

from kodyfin import shown

ROWS = Path(__file__).resolve().parent.parent / "addons" / "skin.kodyfin.tv" / "1080i" / "Rows.xml"


def test_only_the_rows_that_list_a_copy_are_found(tmp_path):
    shown.note(str(tmp_path), 5300, ["top-1", "film-hd", "top-3"])
    shown.note(str(tmp_path), 5100, ["new-1", "new-2"])
    shown.note(str(tmp_path), 6001, ["film-4k", "", None])
    assert shown.showing(str(tmp_path), ["film-hd", "film-4k"]) == [5300, 6001]
    assert shown.showing(str(tmp_path), ["nothing"]) == []
    assert shown.showing(str(tmp_path), []) == []


def test_a_row_listing_again_replaces_what_it_listed(tmp_path):
    shown.note(str(tmp_path), 5400, ["a", "b"])
    shown.note(str(tmp_path), 5400, ["c"])
    assert shown.showing(str(tmp_path), ["a"]) == [] and shown.showing(str(tmp_path), ["c"]) == [5400]


def test_an_unreadable_note_counts_as_showing_and_strays_are_left_alone(tmp_path):
    (tmp_path / "5700.json").write_text("{broken", encoding="utf-8")
    (tmp_path / "5800.json").write_text('{"ids": ["a"]}', encoding="utf-8")
    (tmp_path / "notes.txt").write_text("a", encoding="utf-8")
    (tmp_path / "5900.json.tmp").write_text('["a"]', encoding="utf-8")
    assert shown.showing(str(tmp_path), ["a"]) == [5700, 5800]
    assert shown.showing(str(tmp_path / "missing"), ["a"]) == []


def test_a_list_id_is_an_id_never_a_path(tmp_path):
    import pytest
    with pytest.raises(ValueError):
        shown.note(str(tmp_path), "../5300", ["a"])


def test_every_row_that_reloads_on_watched_carries_its_own_property_and_list():
    """Rows.xml (tools/skin_assets.py rows): a row whose path carries kodyfin.watched also carries
    kodyfin.w.<its list id> and list=<its list id>, so the service can reload it alone. Inicio's rows
    carry copies of both (kodyfin.held.<list id>.watched and .w), which Timers.xml's steps copy over
    from the live ones, the row's own included (test_inicio_loading.py)."""
    import xml.etree.ElementTree as ET
    text = ROWS.read_text(encoding="utf-8")
    copies = {v.get("name"): [value.text for value in v.findall("value")]
              for v in ET.parse(ROWS).getroot().iter("variable")
              if v.get("name") in ("InicioNearCopyW", "InicioPreloadCopyW")}
    paths = re.findall(r'<variable name="(?:InicioRow(\d+)|(CarouselPath))"><value[^>]*>([^<]*)</value>', text)
    checked = 0
    for list_id, carousel, path in paths:
        list_id = list_id or "5050"
        live = "Property(kodyfin.watched)" in path
        held = "Property(kodyfin.held.{}.watched)".format(list_id) in path
        if not (live or held):
            continue
        own = "Property(kodyfin.w.{})" if live else "Property(kodyfin.held.{}.w)"
        assert own.format(list_id) in path, list_id
        assert "&amp;list={}&amp;".format(list_id) in path + "&amp;", list_id
        if held:
            for values in copies.values():
                assert "kodyfin.held.{0}.w,$INFO[Window(Home).Property(kodyfin.w.{0})]".format(list_id) in values, list_id
        checked += 1
    assert len(copies) == 2 and checked >= 28  # the carousel, eleven rows and sixteen library rows
