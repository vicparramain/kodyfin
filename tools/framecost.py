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

A second count follows Kodi closer, for a typical card of each row (TYPICAL: its picture in, Seguir
viendo's started, nothing watched, new, 4K or marked): a list item's group works out its children only
while it is shown (CGUIListGroup::Process runs from DoProcess, after its own <visible>), so a control is
worked out when every group above it shows, and drawn when it shows itself. Conditions are read as that
card would answer them (ListItem's art, properties and progress); the rest (skin settings, other
windows' properties, $EXP) as false, but a list's own focus, true in the focused row's focused layout.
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
        card = dict(TYPICAL, **(STARTED if element.get("id") == "5000" else {}))
        rows.append({"id": int(element.get("id")), "width": float(element.findtext("width") or 0),
                     "item_width": float(item.get("width") or 1), "item": count_controls(list(item)),
                     "focused": count_controls(list(focused)),
                     "typical": worked_and_drawn(list(item), card),
                     "typical_focused": worked_and_drawn(list(focused), card, True),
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


def typical_cost(rows, focus_row):
    """(controls worked out, controls drawn, terms read) in a frame with typical cards (TYPICAL): the rows
    awake with the focus on focus_row, each row's current card in its focused layout (Kodi draws a list's
    current item so, focused or not)."""
    totals = [0, 0, 0]
    for row in rows:
        if row["id"] >= 6000 + LIBRARY_ROWS_HELD or not awake(row["visible"], focus_row):
            continue
        in_view = int(row["width"] // row["item_width"]) + 1
        for n in range(3):
            totals[n] += (in_view - 1) * row["typical"][n] + row["typical_focused"][n]
    return tuple(totals)


# A typical card of each kind, as the rows hold them most of the time: what its conditions read
TYPICAL = {"ListItem.Art(poster)": "p.jpg", "ListItem.Art(landscape)": "l.jpg", "ListItem.Art(fanart)": "f.jpg",
           "ListItem.Art(thumb)": "t.jpg", "ListItem.Art(icon)": "i.png", "ListItem.Label": "Title",
           "ListItem.Property(tone)": "3", "ListItem.Property(titlemode)": "text", "ListItem.Property(kind)": "movie"}
STARTED = {"ListItem.PercentPlayed": "40"}  # Seguir viendo's cards


def _split(inner):
    """A function's arguments: the commas outside brackets."""
    parts, depth, current = [], 0, ""
    for char in inner:
        if char == "," and depth == 0:
            parts.append(current.strip())
            current = ""
            continue
        depth += char in "(["
        depth -= char in ")]"
        current += char
    parts.append(current.strip())
    return parts


def _atom(text, item, focused):
    text = text.strip()
    if text.lower() in ("true", "yes"):
        return True
    match = re.match(r"^([\w.]+)\((.*)\)$", text)
    if not match:
        return False
    function, parts = match.group(1), _split(match.group(2))
    if function == "String.IsEmpty":
        return not item.get(parts[0], "")
    if function == "String.IsEqual" and len(parts) == 2:
        return item.get(parts[0], "").lower() == parts[1].lower()
    if function.startswith("Integer.Is") and len(parts) == 2:
        try:
            left, right = float(item.get(parts[0], "") or 0), float(parts[1])
        except ValueError:
            return False
        return {"Integer.IsEqual": left == right, "Integer.IsGreater": left > right, "Integer.IsLess": left < right,
                "Integer.IsGreaterOrEqual": left >= right, "Integer.IsLessOrEqual": left <= right}.get(function, False)
    if function == "Control.HasFocus":
        return focused
    return False


def _tokens(condition):
    """A condition's tokens: !, +, |, [, ] and its atoms (a function call keeps its brackets and commas)."""
    tokens, i = [], 0
    while i < len(condition):
        char = condition[i]
        if char in "!+|[]":
            tokens.append(char)
            i += 1
            continue
        if char.isspace():
            i += 1
            continue
        start, depth = i, 0
        while i < len(condition):
            char = condition[i]
            if char == "(":
                depth += 1
            elif char == ")":
                depth -= 1
            elif depth == 0 and char in "!+|[]":
                break
            i += 1
        tokens.append(condition[start:i].strip())
    return tokens


def holds(condition, item, focused=False):
    """A <visible> as a typical card (item) answers it: !, + (and), | (or) and [ ] (grouping), with the
    atoms _atom reads; anything else as false. No condition: shown."""
    if condition is None:
        return True
    tokens = _tokens(condition)
    position = [0]

    def expression():
        value = term()
        while position[0] < len(tokens) and tokens[position[0]] == "|":
            position[0] += 1
            value = term() or value
        return value

    def term():
        value = factor()
        while position[0] < len(tokens) and tokens[position[0]] == "+":
            position[0] += 1
            value = factor() and value
        return value

    def factor():
        if position[0] >= len(tokens):
            return False
        token = tokens[position[0]]
        position[0] += 1
        if token == "!":
            return not factor()
        if token == "[":
            value = expression()
            position[0] += 1  # its "]"
            return value
        return _atom(token, item, focused)

    return expression()


def terms(condition):
    """How many terms a condition reads (its atoms: every token but ! + | [ ])."""
    return len([token for token in _tokens(condition) if token not in "!+|[]"]) if condition else 0


def worked_and_drawn(elements, item, focused=False):
    """(controls worked out a frame, controls drawn, terms read) of a layout for a typical card: a group's
    children only while it shows (CGUIListGroup::Process), a control drawn when it shows, and the terms
    of the <visible> and Conditional animations of each control worked out."""
    worked = drawn = read = 0
    for element in elements:
        if element.tag != "control":
            more = worked_and_drawn(list(element), item, focused)
            worked, drawn, read = worked + more[0], drawn + more[1], read + more[2]
            continue
        worked += 1
        condition = element.findtext("visible")
        read += terms(condition) + sum(terms(animation.get("condition")) for animation in element.findall("animation")
                                       if (animation.text or "").strip() == "Conditional")
        shown = holds(condition, item, focused)
        if element.get("type") == "group":
            if shown:
                more = worked_and_drawn(list(element), item, focused)
                worked, drawn, read = worked + more[0], drawn + more[1], read + more[2]
        elif shown:
            drawn += 1
    return worked, drawn, read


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
    print()
    print("Con tarjetas típicas (TYPICAL): trabajados (los hijos de un grupo solo mientras se ve) / dibujados /"
          " términos de condición leídos:")
    print("  foco en la fila   {:>22}   {:>22}".format(args.against, "esta rama"))
    for focus_row in focus_rows:
        a, b = typical_cost(theirs, focus_row), typical_cost(mine, focus_row)
        print("  {:>15}   {:>6} / {:>4} / {:>6}   {:>6} / {:>4} / {:>6}".format(focus_row, *(a + b)))
    print("Por ítem típico (trabajados/dibujados/términos; la del foco): " + ", ".join(
        "{} {}/{}/{}; {}/{}/{}".format(row["id"], *(row["typical"] + row["typical_focused"])) for row in mine[:6]))
    return 0


if __name__ == "__main__":
    for _stream in (sys.stdout, sys.stderr):
        if hasattr(_stream, "reconfigure"):
            _stream.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
