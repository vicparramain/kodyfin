"""Inicio's rows' work a frame, counted from the skin: how many controls of the rows' items Kodi works
out every frame (CGUIBaseContainer::Process runs each item in view through its layout's controls,
their visibility, animations and colours), for a skin folder, with the focus on a given row.

  python tools/framecost.py [<skin folder>] [--against <git ref>] [--rows 0,2,6,10,16]

A list is worked out every frame while it is visible to Kodi: a row folded with a fade still is, and so
is one off the screen; one hidden by its own <visible> is not (Rows.xml's sleeping rows). Every row is
taken as holding items (the library rows as the household's four), each list's items in view as its
width over its layout's (one more, the one the edge cuts) and every control of a layout as worked out:
the count compares skins and focus places, it does not time them. The rest of Inicio (the hero, the
carousel, the top bar) is the same in both skins and is left out.
"""

import argparse
import io
import re
import subprocess
import sys
import tarfile
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
SKIN = "skin.kodyfin.tv"
LIBRARY_ROWS_HELD = 4  # the household's libraries: the library rows after them hold nothing
ROW = "Window(Home).Property(kodyfin.home.row)"


def includes_of(res_dir):
    """{name: element} of every include the skin defines."""
    found = {}
    for path in sorted(Path(res_dir).glob("*.xml")):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        if root.tag == "includes":
            for element in root.findall("include"):
                if element.get("name"):
                    found[element.get("name")] = element
    return found


def substitute(element, params):
    """A copy of element with $PARAM[...] replaced in its text and attributes."""
    def text(value):
        if value is None:
            return None
        return re.sub(r"\$PARAM\[(\w+)\]", lambda m: params.get(m.group(1), ""), value)
    copy = ET.Element(element.tag, {key: text(value) for key, value in element.attrib.items()})
    copy.text, copy.tail = text(element.text), element.tail
    for child in element:
        copy.append(substitute(child, params))
    return copy


def condition_holds(condition):
    """An include's condition, resolved as Kodi does as the window loads: the dark modes, Spanish, and
    the literal true or false an include's param gives (condition="$PARAM[sharp]": Kodi loads one of the
    two includes, so only one is counted)."""
    if not condition:
        return True
    negated = condition.startswith("!")
    core = condition.lstrip("!").strip()
    if core.lower() in ("true", "yes", "on"):
        value = True
    elif core.lower() in ("false", "no", "off"):
        value = False
    elif core.startswith("String.EndsWith(Skin.CurrentColourTheme,white)"):
        value = False
    elif core.startswith("String.IsEqual(System.Language,Spanish)"):
        value = True
    else:
        return True
    return value != negated


def expand(element, includes, params=None, depth=0, limit=40):
    """element's children with every <include> replaced by what it names (its params in), recursively;
    no include deeper than limit (a whole window nests deeper than a list's layouts)."""
    params = params or {}
    out = []
    for child in element:
        if child.tag != "include" or child.get("file"):
            if child.tag == "include":
                continue
            copy = substitute(child, params)
            expanded = expand(copy, includes, params, depth + 1, limit)
            for grandchild in list(copy):
                copy.remove(grandchild)
            for grandchild in expanded:
                copy.append(grandchild)
            out.append(copy)
            continue
        if not condition_holds(child.get("condition")):
            continue
        name = child.get("content") or (child.text or "").strip()
        definition = includes.get(name)
        if definition is None or depth > limit:
            continue
        given = {param.get("name"): param.get("value", "") for param in child.findall("param")}
        values = {param.get("name"): param.get("default", "") for param in definition.findall("param")}
        values.update({key: re.sub(r"\$PARAM\[(\w+)\]", lambda m: params.get(m.group(1), ""), value)
                       for key, value in given.items()})
        body = definition.find("definition")
        source = body if body is not None else definition
        holder = ET.Element("holder")
        for part in source:
            if part.tag != "param":
                holder.append(substitute(part, values))
        out += expand(holder, includes, values, depth + 1, limit)
    return out


def count_controls(elements):
    """Controls in a layout, nested ones included."""
    total = 0
    for element in elements:
        if element.tag == "control":
            total += 1 + count_controls(list(element))
        else:
            total += count_controls(list(element))
    return total


def row_lists(res_dir, includes):
    """Inicio's rows, top to bottom: (list id, width, item width, controls an item, controls the focused
    item, the list's own <visible> text and whether it hides with allowhiddenfocus)."""
    rows = []
    inicio = includes["InicioRows"]
    for element in inicio.iter("control"):
        if element.get("type") != "fixedlist":
            continue
        layouts = ET.Element("holder")
        for child in element:
            if child.tag in ("include", "itemlayout", "focusedlayout"):
                layouts.append(child)
        expanded = expand(layouts, includes)
        item = next((e for e in expanded if e.tag == "itemlayout"), None)
        focused = next((e for e in expanded if e.tag == "focusedlayout"), None)
        if item is None or focused is None:
            continue
        visible = element.find("visible")
        rows.append({"id": int(element.get("id")), "width": float(element.findtext("width") or 0),
                     "item_width": float(item.get("width") or 1), "item": count_controls(list(item)),
                     "focused": count_controls(list(focused)),
                     "visible": visible.text if visible is not None else None})
    return rows


def awake(visible, focus_row):
    """A row's own <visible> with the focus on focus_row (Rows.xml's plain comparisons), else True."""
    if not visible or "kodyfin.home.row" not in visible:
        return True
    upper = re.search(r"!Integer\.IsGreater\(" + re.escape(ROW) + r",(\d+)\)", visible)
    lower = re.search(r"(?<!!)Integer\.IsGreaterOrEqual\(" + re.escape(ROW) + r",(\d+)\)", visible)
    held = (not upper or focus_row <= int(upper.group(1))) and (not lower or focus_row >= int(lower.group(1)))
    return held


def frame_cost(rows, focus_row):
    """Controls of the rows' items worked out in a frame, and the rows worked out."""
    total, worked = 0, 0
    for index, row in enumerate(rows):
        if row["id"] >= 6000 + LIBRARY_ROWS_HELD:
            continue  # a library row with nothing: no items
        if not awake(row["visible"], focus_row):
            continue
        in_view = int(row["width"] // row["item_width"]) + 1
        total += (in_view - 1) * row["item"] + row["focused"]
        worked += 1
    return total, worked


def skin_rows(skin_dir):
    res_dir = Path(skin_dir) / "1080i"
    includes = includes_of(res_dir)
    return row_lists(res_dir, includes)


def git_skin(ref):
    data = subprocess.run(["git", "-C", str(REPO), "archive", "--format=tar", ref, "addons/" + SKIN],
                          capture_output=True, check=True).stdout
    folder = Path(tempfile.mkdtemp(prefix="framecost-"))
    with tarfile.open(fileobj=io.BytesIO(data)) as archive:
        try:
            archive.extractall(folder, filter="data")
        except TypeError:
            archive.extractall(folder)
    return folder / "addons" / SKIN


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("skin", nargs="?", default=str(REPO / "addons" / SKIN))
    parser.add_argument("--against", default="main")
    parser.add_argument("--rows", default="0,2,6,10,16")
    args = parser.parse_args(argv)
    focus_rows = [int(value) for value in args.rows.split(",")]
    mine, theirs = skin_rows(args.skin), skin_rows(git_skin(args.against))
    print("Inicio, controles de los ítems de las filas trabajados en cada fotograma (y filas trabajadas):")
    print("  foco en la fila   {:>18}   {:>18}".format(args.against, "esta rama"))
    for focus_row in focus_rows:
        a, b = frame_cost(theirs, focus_row), frame_cost(mine, focus_row)
        print("  {:>15}   {:>12} ({:>2})   {:>12} ({:>2})".format(focus_row, a[0], a[1], b[0], b[1]))
    print("Por ítem (una tarjeta / la del foco): " + ", ".join(
        "{} {}/{}".format(row["id"], row["item"], row["focused"]) for row in mine[:6]))
    return 0


if __name__ == "__main__":
    for _stream in (sys.stdout, sys.stderr):
        if hasattr(_stream, "reconfigure"):
            _stream.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
