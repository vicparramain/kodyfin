"""Check that kodyfin installs from its repository on Kodi 21 and 22: every <import> of every
add-on in addons/ resolves, and so does everything they pull in, from the sources a Kodi with
repository.kodyfin has. Then check the JellyCon it pins against Jellyfin's live copies.

Usage: python tools/check_repo.py

The sources:
  ours        addons/ itself, as tools/build_repo.py publishes it;
  pinned      repository.kodyfin's second <dir>: JellyCon's index, pinned/jellycon.xml as
              tools/build_repo.py publishes it, one entry over Jellyfin's server as its datadir;
  Kodi's      the official repository every Kodi has (repository.xbmc.org): Omega's index for 21,
              Piers' for 22;
  built in    Kodi's own ABI add-ons (xbmc.python, xbmc.gui...), by their version and the oldest
              one they stay compatible with; the binary API (kodi.binary.*), which each Kodi's
              official index builds its binary add-ons for (inputstream.adaptive, for YouTube).
JellyCon is checked as well though no addon.xml imports it: the setup wizard installs it once it
has signed it in (script.kodyfin.setup's addon.xml says why).

The pin (CLAUDE.md: JellyCon is pinned at its official 1.0.2): Jellyfin's live index must list
the pinned entry unchanged, and the zip Kodi will download from the dir's datadir must have the
size and hashes PINNED_ZIPS recorded, Jellyfin's own .md5 beside it, and the entry as its
addon.xml: an unmodified official release. Jellyfin's server answers only to Kodi's User-Agent.
Read-only: GET requests only.
"""

import gzip
import hashlib
import io
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
ADDONS = REPO / "addons"
PINNED = REPO / "pinned" / "jellycon.xml"
OUR_INDEX = "https://vicparramain.github.io/kodyfin/addons.xml"
PINNED_INDEX = "https://vicparramain.github.io/kodyfin/jellycon/addons.xml"  # build_repo publishes PINNED there
# Jellyfin's own index (its repository.jellyfin.kodi's), every JellyCon release
JELLYFIN_INDEX = "https://repo.jellyfin.org/releases/client/kodi/addons.xml"
# The zip of each release pinned/jellycon.xml may name, as downloaded from Jellyfin (1 December 2026):
# its md5 equals Jellyfin's published .md5
PINNED_ZIPS = {
    "1.0.2+py3": {"size": 1591747, "md5": "494a98753e37f2f68fc9f9540044cdae",
                  "sha256": "82a3be0c127b723e52dd669ef43bafb9ac7305b18ecf0940a0bbe77e2ab46ba5"},
}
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


def repository_dirs():
    """repository.kodyfin's dirs: [(info URL, datadir URL)]."""
    repository = ET.parse(ADDONS / "repository.kodyfin" / "addon.xml").getroot()
    return [((folder.findtext("info") or "").strip(), (folder.findtext("datadir") or "").strip())
            for folder in repository.iter("dir")]


def other_sources():
    """Repository.kodyfin's other dirs: {name: index}. The pinned one as build_repo publishes it."""
    sources = {}
    for url, _ in repository_dirs():
        if url == OUR_INDEX:
            continue  # ours: addons/ itself
        if url == PINNED_INDEX:
            sources["pinned"] = index(ET.parse(PINNED).getroot())
        else:
            sources[url] = index(ET.fromstring(fetch(url)))
    return sources


def same_xml(one, other):
    """Two elements alike but for whitespace: tag, attributes, text and children."""
    def text(value):
        return " ".join((value or "").split())

    return (one.tag == other.tag and one.attrib == other.attrib and text(one.text) == text(other.text)
            and len(one) == len(other) and all(same_xml(a, b) for a, b in zip(one, other)))


def check_pin():
    """Problems with the pinned JellyCon, against Jellyfin's live index and zip; prints what holds."""
    entries = list(ET.parse(PINNED).getroot().iter("addon"))
    if len(entries) != 1 or entries[0].get("id") != RUNTIME[0]:
        return [f"{PINNED.name}: one entry, {RUNTIME[0]}, expected"]
    pinned = entries[0]
    addon_id, version = pinned.get("id"), pinned.get("version")
    datadirs = [datadir for url, datadir in repository_dirs() if url == PINNED_INDEX]
    if len(datadirs) != 1:
        return [f"repository.kodyfin: one dir reading {PINNED_INDEX} expected"]
    problems = []
    theirs = [entry for entry in index(ET.fromstring(fetch(JELLYFIN_INDEX))).get(addon_id, ())
              if entry.get("version") == version]
    if not theirs:
        problems.append(f"Jellyfin's index no longer lists {addon_id} {version}")
    elif not same_xml(theirs[0], pinned):
        problems.append(f"Jellyfin's index lists {addon_id} {version} otherwise than {PINNED.name}")
    # Where Kodi downloads it: the dir's datadir, <id>/<id>-<version>.zip
    url = "{}/{}/{}-{}.zip".format(datadirs[0].rstrip("/"), addon_id, addon_id, version)
    data = fetch(url)
    found = {"size": len(data), "md5": hashlib.md5(data).hexdigest(), "sha256": hashlib.sha256(data).hexdigest()}
    recorded = PINNED_ZIPS.get(version)
    if recorded is None:
        problems.append(f"PINNED_ZIPS has no record of {version}: {found}")
    elif found != recorded:
        problems.append(f"{url} is not the zip recorded: {found}")
    published = fetch(url + ".md5").decode("utf-8", "replace").split()
    if not published or published[0].lower() != found["md5"]:
        problems.append(f"{url}.md5 does not match the zip")
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        inside = ET.fromstring(archive.read(f"{addon_id}/addon.xml"))
    if not same_xml(inside, pinned):
        problems.append(f"the zip's addon.xml differs from {PINNED.name}")
    if not problems:
        print(f"Pinned {addon_id} {version}: Jellyfin's index lists the same entry; the zip Kodi downloads "
              f"({found['size']} bytes, sha256 {found['sha256'][:12]}...) is the one recorded, Jellyfin's .md5 "
              "agrees, and its addon.xml is the entry")
    return problems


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
    for problem in check_pin():
        problems += 1
        print("  PROBLEM", problem)
    print("no problems" if not problems else f"{problems} problems")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
