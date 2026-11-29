"""Check a skin before it reaches the TV: Kodi only reports these at run time.

Usage: python tools/lint_skin.py [skin_id]   (default skin.kodyfin.tv)

Checks that every XML file parses, and that every include, font, colour,
texture and $LOCALIZE string a window uses is defined. Exits 1 on problems.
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
# Kodi's own strings: below 30000 and from 33000 (36000s for settings help, 39000s and so on);
# 30000-30999 and 32000-32999 are add-ons', 31000-31999 the skin's
KODI_STRINGS = set(range(0, 30000)) | set(range(33000, 40000))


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

    for line in problems:
        print(line)
    print(f"{len(trees)} XML files, {len(problems)} problems")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
