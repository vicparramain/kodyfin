"""Check that kodyfin installs from its repository on Kodi 21 and 22: every <import> of every
add-on in addons/ resolves, and so does everything they pull in, from the sources a Kodi with
repository.kodyfin has.

Usage: python tools/check_repo.py

The sources:
  ours        addons/ itself, as tools/build_repo.py publishes it;
  Jellyfin's  the other <dir> repository.kodyfin lists (JellyCon; its server answers only to
              Kodi's User-Agent);
  Kodi's      the official repository every Kodi has (repository.xbmc.org): Omega's index for 21,
              Piers' for 22;
  built in    Kodi's own ABI add-ons (xbmc.python, xbmc.gui...), by their version and the oldest
              one they stay compatible with; the binary API (kodi.binary.*), which each Kodi's
              official index builds its binary add-ons for (inputstream.adaptive, for YouTube).
JellyCon is checked as well though no addon.xml imports it: the setup wizard installs it once it
has signed it in (script.kodyfin.setup's addon.xml says why). Read-only: GET requests only.
"""

import gzip
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
ADDONS = REPO / "addons"
KODI_AGENT = "Kodi/21.2 (Windows NT 10.0; Win64; x64) App_Bitness/64 Version/21.2-(21.2.0)-Git:20250127-bc4e2c5"
OFFICIAL = {"21 Omega": "https://mirrors.kodi.tv/addons/omega/addons.xml.gz",
            "22 Piers": "https://mirrors.kodi.tv/addons/piers/addons.xml.gz"}
# Kodi's built-in add-ons: (version, oldest version still compatible), from addons/*/addon.xml of
# the Omega and Piers branches
BUILT_IN = {
    "21 Omega": {"xbmc.python": ("3.0.1", "3.0.0"), "xbmc.gui": ("5.17.0", "5.17.0"),
                 "xbmc.addon": ("21.0.0", "12.0.0"), "kodi.resource": ("1.0.0", "1.0"),
                 "xbmc.metadata": ("2.1.0", "1.0"), "xbmc.json": ("13.0.0", "6.0.0")},
    "22 Piers": {"xbmc.python": ("3.1.1", "3.0.0"), "xbmc.gui": ("5.18.0", "5.17.0"),
                 "xbmc.addon": ("22.0.0", "12.0.0"), "kodi.resource": ("1.0.0", "1.0"),
                 "xbmc.metadata": ("2.1.0", "1.0"), "xbmc.json": ("13.0.0", "6.0.0")},
}
# Installed by the wizard rather than imported (script.kodyfin.setup)
RUNTIME = ("plugin.video.jellycon",)


def version_key(text):
    """Kodi's order of add-on versions, closely enough: the dotted numbers, then a ~tag (a
    pre-release, before the version it tags), then a +revision."""
    text = (text or "0").strip()
    revision = ""
    if "+" in text:
        text, revision = text.split("+", 1)
    tag = None
    if "~" in text:
        text, tag = text.split("~", 1)
    numbers = [int(part) if part.isdigit() else 0 for part in re.split(r"[.\-]", text)]
    numbers += [0] * (6 - len(numbers))
    return tuple(numbers[:6]), (0, tag) if tag else (1, ""), revision


def at_least(version, minimum):
    return version_key(version)[:2] >= version_key(minimum)[:2]


def imports_of(addon):
    found = []
    for item in addon.iter("import"):
        found.append((item.get("addon"), item.get("version") or "0.0.0", item.get("optional") == "true"))
    return found


def index(root):
    """{id: [addon elements]} of an addons.xml."""
    found = {}
    for addon in root.iter("addon"):
        found.setdefault(addon.get("id"), []).append(addon)
    return found


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": KODI_AGENT})
    with urllib.request.urlopen(request, timeout=60) as response:
        data = response.read()
    return gzip.decompress(data) if url.endswith(".gz") else data


def ours():
    found = {}
    for path in sorted(ADDONS.glob("*/addon.xml")):
        addon = ET.parse(path).getroot()
        found.setdefault(addon.get("id"), []).append(addon)
    return found


def other_sources():
    """Repository.kodyfin's other dirs: {name: index}."""
    repository = ET.parse(ADDONS / "repository.kodyfin" / "addon.xml").getroot()
    sources = {}
    for info in repository.iter("info"):
        url = (info.text or "").strip()
        if "vicparramain.github.io" in url:
            continue  # ours: addons/ itself
        sources["Jellyfin" if "jellyfin" in url else url] = index(ET.fromstring(fetch(url)))
    return sources


def resolve(kodi, sources, roots):
    """Problems resolving every import from the roots (ids of ours, and RUNTIME) on one Kodi."""
    built_in = BUILT_IN[kodi]
    problems, seen, where = [], set(), {}

    def best(addon_id, minimum):
        candidates = []
        for name, entries in sources:
            for addon in entries.get(addon_id, ()):
                if at_least(addon.get("version"), minimum):
                    candidates.append((version_key(addon.get("version")), name, addon))
        return max(candidates, key=lambda c: c[0]) if candidates else None

    def visit(addon_id, minimum, needed_by, optional):
        if addon_id.startswith("kodi.binary."):
            return  # the binary add-on API: the official index has each binary built for its Kodi
        if addon_id in built_in:
            version, oldest = built_in[addon_id]
            if not (at_least(minimum, oldest) and at_least(version, minimum)):
                problems.append(f"{needed_by} needs {addon_id} {minimum}: Kodi {kodi} has {version} (from {oldest})")
            return
        found = best(addon_id, minimum)
        if found is None:
            if not optional:
                problems.append(f"{needed_by} needs {addon_id} {minimum}: in no source")
            return
        _, name, addon = found
        where[addon_id] = (addon.get("version"), name)
        if addon_id in seen:
            return
        seen.add(addon_id)
        for child, child_minimum, child_optional in imports_of(addon):
            visit(child, child_minimum, addon_id, child_optional)

    for addon_id in roots:
        visit(addon_id, "0.0.0", "(root)", False)
    return problems, where


def main():
    local = ours()
    others = other_sources()
    problems = 0
    for kodi, url in OFFICIAL.items():
        official = index(ET.fromstring(fetch(url)))
        sources = [("ours", local)] + list(others.items()) + [("Kodi's", official)]
        found, where = resolve(kodi, sources, sorted(local) + list(RUNTIME))
        print(f"Kodi {kodi}: {len(where)} add-ons resolve")
        for addon_id, (version, name) in sorted(where.items()):
            print(f"  {addon_id:42} {version:22} {name}")
        for problem in found:
            print("  PROBLEM", problem)
        problems += len(found)
    # Our own: the ABI kodyfin builds for (CLAUDE.md: Kodi 21 and 22 at once)
    for addon_id, entries in local.items():
        for item in imports_of(entries[0]):
            wanted = {"xbmc.python": "3.0.0", "xbmc.gui": "5.17.0"}.get(item[0])
            if wanted and item[1] != wanted:
                problems += 1
                print(f"  PROBLEM {addon_id} imports {item[0]} {item[1]}, not {wanted}")
    print("no problems" if not problems else f"{problems} problems")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
