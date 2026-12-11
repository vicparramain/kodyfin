"""Juegos' arcade sets: the names Vesper's intake knows a zip by (games/Library.kt's ArcadeSet), from the two
arcade cores' own DATs, pinned to a commit each.

Usage: python native/tools/arcade_dat.py            (writes native/app/src/main/assets/games/arcade.tsv.gz)
       python native/tools/arcade_dat.py --check    (only says whether the file is what the DATs give)

An arcade game is a zip named as its emulator knows it (sf2.zip), its chips inside with no name a
person reads: the intake recognises one only by that name, offline, against these DATs (the
coordinator's rule, 1 December 2026), and leaves any other zip where it is. Each line: the set's name,
its parent (a clone's, for one entry per game), the BIOS set it needs (neogeo, pgm...: such games are
sorted but never listed, as no BIOS is handled yet), the cores that have it (f FinalBurn Neo, m MAME
2003-Plus; b first for a BIOS set itself) and the DAT's description, from which Juegos takes the title.

Sources (each project's own data, set names and titles only): FinalBurn Neo's "ClrMame Pro XML, Arcade
only" DAT (libretro/FBNeo, dats/) and MAME 2003-Plus' metadata/mame2003-plus.xml
(libretro/mame2003-plus-libretro). Nothing is downloaded at run time: the TV reads the file shipped in
Vesper's assets (games/arcade.tsv.gz)."""

import argparse
import gzip
import io
import sys
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
TARGET = REPO / "native" / "app" / "src" / "main" / "assets" / "games" / "arcade.tsv.gz"
DATS = (
    ("f", "https://raw.githubusercontent.com/libretro/FBNeo/14aea7034a4e1a738642c4e8d7f8b604ba020ce1/dats/"
          "FinalBurn%20Neo%20(ClrMame%20Pro%20XML,%20Arcade%20only).dat"),
    ("m", "https://raw.githubusercontent.com/libretro/mame2003-plus-libretro/22a87aff717652a1792d6fccab7b56567bbdce6f/"
          "metadata/mame2003-plus.xml"),
)
HEADER = ("# Juegos' arcade sets (tools/arcade_dat.py): name, parent, BIOS set, cores (f FinalBurn Neo, m MAME "
          "2003-Plus, b first for a BIOS set), description. From FinalBurn Neo's arcade DAT (libretro/FBNeo 14aea70) and MAME 2003-Plus' "
          "metadata (libretro/mame2003-plus-libretro 22a87af)\n")


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "kodyfin-tools"})
    with urllib.request.urlopen(request, timeout=120) as response:
        return response.read()


def games(data):
    """{name: (parent, romof, is_bios, description)} of one DAT."""
    found = {}
    for _, element in ET.iterparse(io.BytesIO(data), events=("end",)):
        if element.tag != "game":
            continue
        description = (element.findtext("description") or "").strip()
        bios = element.get("isbios") == "yes" or element.get("runnable") == "no"
        found[element.get("name")] = (element.get("cloneof") or "", element.get("romof") or "", bios,
                                      " ".join(description.split()))
        element.clear()
    return found


def bios_of(name, table):
    """The BIOS set a game needs: its romof chain's first BIOS set, if any."""
    seen = set()
    while name and name not in seen:
        seen.add(name)
        entry = table.get(name)
        if not entry:
            return ""
        romof = entry[1]
        if romof and romof in table and table[romof][2]:
            return romof
        name = romof
    return ""


def lines(tables):
    merged = {}
    for core, table in tables:
        for name, (parent, _, is_bios, description) in table.items():
            entry = merged.setdefault(name, {"parent": parent, "bios": "", "cores": "", "description": description})
            # A BIOS set (neogeo, pgm...) is no game: "b" before its cores, and the intake leaves it where it is
            entry["cores"] = ("b" if is_bios or entry["cores"].startswith("b") else "") +                 entry["cores"].lstrip("b") + core
            entry["bios"] = entry["bios"] or ("" if is_bios else bios_of(name, table))
            entry["parent"] = entry["parent"] or parent
    out = [HEADER]
    for name in sorted(merged):
        entry = merged[name]
        text = entry["description"].replace("\t", " ")
        out.append("\t".join((name, entry["parent"], entry["bios"], entry["cores"], text)) + "\n")
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    tables = [(core, games(fetch(url))) for core, url in DATS]
    text = "".join(lines(tables)).encode("utf-8")
    if args.check:
        current = gzip.decompress(TARGET.read_bytes()) if TARGET.exists() else b""
        print("arcade.tsv.gz is current" if current == text else "arcade.tsv.gz differs: run native/tools/arcade_dat.py")
        return 0 if current == text else 1
    TARGET.write_bytes(gzip.compress(text, compresslevel=9, mtime=0))
    print("{}: {} sets, {} KB".format(TARGET.relative_to(REPO), len(text.splitlines()) - 1,
                                     TARGET.stat().st_size // 1024))
    return 0


if __name__ == "__main__":
    sys.exit(main())
