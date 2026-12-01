"""Check a skin before it reaches the TV: Kodi only reports these at run time.

Usage: python tools/lint_skin.py [skin_id]   (default skin.kodyfin.tv)

Checks that every XML file parses, and that every include, font, colour,
texture and $LOCALIZE string a window uses is defined, that no grouplist cuts the
descenders of a label it holds. Exits 1 on problems.
"""

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent

TEXTURE_TAGS = {"texture", "texturefocus", "texturenofocus", "texturebg", "midtexture", "lefttexture",
                "righttexture", "overlaytexture", "bordertexture", "textureslidernib", "textureslidernibfocus",
                "alttexturefocus", "alttexturenofocus"}
COLOR_TAGS = {"textcolor", "focusedcolor", "disabledcolor", "shadowcolor", "selectedcolor", "invalidcolor"}
# Textures drawn at their control's size (a progress control's fill and a slider's nib are not)
SIZED_TEXTURES = {"texture", "texturefocus", "texturenofocus", "alttexturefocus", "alttexturenofocus", "texturebg",
                  "texturesliderbar"}
# Elements whose text is a boolean condition (and every condition="..." attribute)
CONDITION_TAGS = {"visible", "enable", "usealttexture", "selected", "expression", "start", "stop"}
# Kodi's own strings: below 30000 and from 33000 (36000s for settings help, 39000s and so on);
# 30000-30999 and 32000-32999 are add-ons', 31000-31999 the skin's
KODI_STRINGS = set(range(0, 30000)) | set(range(33000, 40000))
# Per font file (by its family's prefix), in em: Kodi's ascent (the bounding box's top), the
# bounding box's depth, and the deepest common glyph under the baseline (g, p, q, y, ¿, the comma)
FONT_DEPTHS = {"Inter": (1.111, 0.331, 0.216), "Archivo": (1.104, 0.414, 0.205), "JetBrainsMono": (1.02, 0.3, 0.18)}


def descender_bottom(label, fonts):
    """How far under a label's top its deepest descender reaches, or None when unknown. Without
    aligny Kodi sets the baseline at the top plus the ascent; aligny center centres the bounding box."""
    font = fonts.get((label.findtext("font") or "font13").strip())
    try:
        height = float(label.findtext("height") or 0)
    except ValueError:
        return None
    if not font:
        return None
    filename, size = font
    family = next((name for name in FONT_DEPTHS if filename.startswith(name)), None)
    if not family:
        return None
    ascent, depth, deepest = FONT_DEPTHS[family]
    if (label.findtext("aligny") or "").strip() == "center":
        return (height - (ascent + depth) * size) / 2 + (ascent + deepest) * size
    return (ascent + deepest) * size


def borders(value):
    """A border attribute as left, top, right, bottom, or None for one Kodi only knows at run time."""
    try:
        numbers = [float(part) for part in (value or "").split(",")]
    except ValueError:
        return None
    return numbers * 4 if len(numbers) == 1 else (numbers if len(numbers) == 4 else None)


def border_overflows(control):
    """The borders of a control's textures (and of the Look* includes it holds) that its size cannot
    take: (where, border, width, height) for each, the size a number or None."""
    size = []
    for axis in ("width", "height"):
        try:
            size.append(float(control.findtext(axis)))
        except (TypeError, ValueError):
            size.append(None)
    width, height = size
    found = [("<{}>".format(child.tag), child.get("border")) for child in control if child.tag in SIZED_TEXTURES]
    found += [(child.get("content"), param.get("value")) for child in control.findall("include")
              if (child.get("content") or "").startswith("Look") for param in child.findall("param")
              if param.get("name") == "border"]
    overflows = []
    for where, value in found:
        edges = borders(value)
        if edges is None:
            continue
        left, top, right, bottom = edges
        if (width is not None and width < left + right) or (height is not None and height < top + bottom):
            overflows.append((where, value, width, height))
    return overflows


def main():
    target = sys.argv[1] if len(sys.argv) > 1 else "skin.kodyfin.tv"
    skin = Path(target) if Path(target).is_dir() else REPO / "addons" / target
    problems = []

    def problem(path, message):
        problems.append(f"{path.relative_to(skin)}: {message}")

    trees = {}
    for path in sorted(skin.rglob("*.xml")):
        try:
            trees[path] = ET.parse(path)
        except ET.ParseError as error:
            problem(path, f"XML error: {error}")

    res_dir = skin / "1080i"
    unreadable = [res_dir / name for name in ("Font.xml", "Includes.xml") if res_dir / name not in trees]
    if unreadable or skin / "colors" / "defaults.xml" not in trees:
        # The checks below need these files; report what broke them and stop.
        for line in problems:
            print(line)
        sys.exit(f"cannot check further: {', '.join(p.name for p in unreadable) or 'colors/defaults.xml'} unreadable")
    fonts = {f.findtext("name") for f in trees[res_dir / "Font.xml"].iter("font")}
    font_files = {f.findtext("name"): (f.findtext("filename"), float(f.findtext("size")))
                  for f in trees[res_dir / "Font.xml"].iter("font")}
    for font in trees[res_dir / "Font.xml"].iter("font"):
        if not (skin / "fonts" / font.findtext("filename")).exists():
            problem(res_dir / "Font.xml", f"missing font file {font.findtext('filename')}")
    colors = {c.get("name") for c in trees[skin / "colors" / "defaults.xml"].iter("color")}
    # Includes.xml and the files it pulls in with <include file="..."/>
    include_trees = [trees[res_dir / "Includes.xml"]]
    for reference in trees[res_dir / "Includes.xml"].iter("include"):
        if reference.get("file"):
            if (res_dir / reference.get("file")) in trees:
                include_trees.append(trees[res_dir / reference.get("file")])
            else:
                problem(res_dir / "Includes.xml", f"missing include file {reference.get('file')}")
    includes = {i.get("name") for t in include_trees for i in t.iter("include") if i.get("name")}
    variables = {v.get("name") for t in include_trees for v in t.iter("variable")}
    expressions = {e.get("name") for t in include_trees for e in t.iter("expression")}
    strings = set()
    for po in skin.glob("language/resource.language.en_gb/strings.po"):
        strings |= {int(n) for n in re.findall(r'msgctxt "#(\d+)"', po.read_text(encoding="utf-8"))}
        # Kodi 22 reads a skin's strings only from 31000 to 31999 (ADDON::IsSkinStringId): $LOCALIZE and
        # Python's getLocalizedString take any other id from Kodi's own strings, empty there (Kodi 21
        # loads every id of the skin's file, so it shows only on 22)
        for number in sorted(n for n in strings if not 31000 <= n <= 31999):
            problem(po, f"string {number} is outside the skin's range, 31000 to 31999: Kodi 22 shows it empty")
    for po in skin.glob("language/*/strings.po"):
        text = po.read_text(encoding="utf-8").replace("\r\n", "\n")
        found = {int(n) for n in re.findall(r'msgctxt "#(\d+)"', text)}
        if found != strings:
            problem(po, f"string ids differ from en_gb: {sorted(found ^ strings)}")
        # Kodi reads an entry up to the next blank line: one run into the next loses the second,
        # and an entry without its msgstr is not gettext (a merge dropped three so)
        for block in re.split(r"\n[ \t]*\n", text):
            ids = re.findall(r'^msgctxt "#(\d+)"', block, re.M)
            if len(ids) > 1:
                problem(po, f"string {ids[1]} runs into the entry before it (no blank line between)")
            elif ids and not (re.search(r'^msgid "', block, re.M) and re.search(r'^msgstr "', block, re.M)):
                problem(po, f"string {ids[0]} lacks its msgid or msgstr")

    def color_ok(value):
        return not value or value in colors or re.fullmatch(r"(0x)?[0-9A-Fa-f]{8}", value) or "$" in value

    for path, tree in trees.items():
        if path.parent != res_dir:
            continue
        text = path.read_text(encoding="utf-8")
        for element in tree.iter():
            if element.tag == "include":
                name = element.get("content") or (element.text or "").strip()
                if name and element.get("name") is None and name not in includes:
                    problem(path, f"unknown include {name}")
            elif element.tag == "font" and path.name != "Font.xml":
                if element.text and "$" not in element.text and element.text not in fonts:
                    problem(path, f"unknown font {element.text}")
            elif element.tag in COLOR_TAGS and not color_ok((element.text or "").strip()):
                problem(path, f"unknown colour {element.text} in <{element.tag}>")
            if element.tag in TEXTURE_TAGS:
                if not color_ok(element.get("colordiffuse")):
                    problem(path, f"unknown colour {element.get('colordiffuse')} on <{element.tag}>")
                for value in (element.text, element.get("diffuse")):
                    value = (value or "").strip()
                    if value and "$" not in value and not value.startswith("special://"):
                        if not (skin / "media" / value).exists():
                            problem(path, f"missing texture media/{value}")
        # In a condition joined with + or |, Kodi's parser takes [ and ] for brackets: a $INFO[...]
        # there (String.IsEqual's second value) breaks the whole condition ("Error parsing boolean
        # expression", and the control never shows). Name the info bare: String.IsEqual(a,b) with b
        # an info compares the two.
        for element in tree.iter():
            values = [element.get("condition")]
            if element.tag in CONDITION_TAGS:
                values.append(element.text)
            for value in values:
                value = (value or "").strip()
                if re.search(r"\$(ESC)?INFO\[", value) and (
                        re.search(r"[+|]", value) or element.tag == "expression"):
                    problem(path, f"$INFO[...] in a joined condition, which Kodi cannot parse: {value[:90]}")
        # $VAR[name] or, as $INFO, $VAR[name,prefix,postfix]
        for name in re.findall(r"\$VAR\[([^\],]+)", text):
            if name not in variables:
                problem(path, f"unknown variable {name}")
        for name in re.findall(r"\$EXP\[([^\]]+)\]", text):
            if name not in expressions:
                problem(path, f"unknown expression {name}")
        for number in re.findall(r"\$LOCALIZE\[(\d+)\]", text):
            if int(number) not in strings and int(number) not in KODI_STRINGS:
                problem(path, f"undefined string {number}")
        for media in re.findall(r"special://skin/media/([^<\"]+)", text):
            if not (skin / "media" / media).exists():
                problem(path, f"missing file media/{media}")
        # A texture with a border is drawn in nine slices, each border whole: on a control lower than its
        # top and bottom borders (or narrower than its left and right ones) Kodi draws the two
        # overlapping, and the middle slice at a negative size over the same band. Opaque, nothing
        # shows; at any opacity under full (a page fading in or out) the band adds up to a light line
        # across the shape: the season pill's "línea fina" (1 December 2026). Where size and border
        # are numbers.
        for control in tree.iter("control"):
            for where, value, width, height in border_overflows(control):
                size = "x".join("{:g}".format(side) if side is not None else "?" for side in (width, height))
                problem(path, f"{where} border {value} does not fit its {size} control: its slices overlap, "
                              f"a line across it in a fade")
        # A grouplist cuts what it holds at its edges: a row title's ¿, g or p under its height
        for grouplist in tree.iter("control"):
            if grouplist.get("type") != "grouplist" or (grouplist.findtext("orientation") or "").strip() != "horizontal":
                continue
            try:
                room = float(grouplist.findtext("height"))
            except (TypeError, ValueError):
                continue
            for label in grouplist.findall("control"):
                if label.get("type") != "label":
                    continue
                bottom = descender_bottom(label, font_files)
                try:
                    top = float(label.findtext("top") or 0)
                except ValueError:
                    continue
                if bottom is not None and top + bottom > room + 0.5:
                    problem(path, f"grouplist {room:.0f} px tall cuts the descenders of "
                                  f"{(label.findtext('label') or '').strip()[:40]} (they reach {top + bottom:.1f})")

    for line in problems:
        print(line)
    print(f"{len(trees)} XML files, {len(problems)} problems")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
