"""Vesper's screens on this computer, as PNGs: python native/tools/shots.py [screen ...] [--keys "..."]

The app's own composables, drawn at the TV's 1920x1080 by Robolectric's native graphics with invented titles
and painted pictures (native/docs/pc-shots.md), into native/captures/shots (git ignores it), in Mono (the
household's theme) or the themes asked for, with captures/shots/index.html to look through them side by side.

  python native/tools/shots.py                      every screen of the suite (app/src/test/.../shots/Suite.kt)
  python native/tools/shots.py inicio serie         some of them
  python native/tools/shots.py serie --keys "down down right*3"
                                                    those keys on one screen: a shot at the start and after each
  python native/tools/shots.py --list               the screens
  python native/tools/shots.py ajustes --cost --keys "down*12 up*12"
                                                    what composing costs after each key, piece by piece (no shots)
  --themes ember,mono (or all)   --settle 600 (ms a key lets pass)   --clean (empty the folder first)

Keys: up down left right ok back menu, right*3 for three, right@0,60,120 for shots 60 and 120 ms after it;
shot:name, wait:15s, frames:name@0,150,300, settle:400. Nothing here reaches the server or the TV.
"""

import argparse
import html
import os
import pathlib
import re
import subprocess
import sys
import time

NATIVE = pathlib.Path(__file__).resolve().parent.parent
SHOTS = NATIVE / "captures" / "shots"
SUITE = NATIVE / "app" / "src" / "test" / "java" / "com" / "vesper" / "tv" / "shots" / "Suite.kt"
SCREENS = NATIVE / "app" / "src" / "test" / "java" / "com" / "vesper" / "tv" / "shots" / "Screens.kt"
# Vesper Home's eight themes (ui/look/Look.kt), in its order
THEMES = ["ember", "veil", "aurora", "haze", "glacier", "bloom", "mono", "gilded"]


def suite_tests():
    """The suite's test names: Suite.kt's functions."""
    return re.findall(r"fun (\w+)\(\) = play", SUITE.read_text(encoding="utf-8"))


def screens():
    """Each screen's name and what it shows, from Screens.kt."""
    found = re.findall(r'Screen\("([\w-]+)", Place\.\w+, "((?:[^"\\]|\\.)*)"\)', SCREENS.read_text(encoding="utf-8"))
    return [(name, about.replace('\\"', '"')) for name, about in found]


def test_name(screen):
    """buscar-faro -> buscarFaro, as Suite.kt names it."""
    head, *rest = screen.split("-")
    return head + "".join(part.capitalize() for part in rest)


def decoded(raw):
    """A line of Gradle's output: UTF-8, else the Windows code page the test's output may come in."""
    try:
        return raw.decode("utf-8")
    except UnicodeDecodeError:
        return raw.decode("cp1252", errors="replace")


def gradle(properties):
    wrapper = NATIVE / ("gradlew.bat" if os.name == "nt" else "gradlew")
    command = [str(wrapper), "testDebugUnitTest", "-Pshots", "--console=plain"]
    command += [f"-Pshots.{name}={value}" for name, value in properties.items()]
    started = time.monotonic()
    shown = 0
    failed = []
    with subprocess.Popen(command, cwd=NATIVE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as process:
        for raw in process.stdout:
            line = decoded(raw).strip()
            if line.startswith(("shot ", "strip ", "focus ", "open ", "waited ", "log ", "cost")):
                shown += line.startswith("shot ")
                print("  " + line, flush=True)
            elif " FAILED" in line or line.startswith(("e: ", "FAILURE", "BUILD FAILED")) or "Exception" in line:
                failed.append(line)
                print(line, flush=True)
        process.wait()
    seconds = time.monotonic() - started
    return process.returncode, shown, seconds, failed


def index():
    """captures/shots/index.html: each screen's shots in order, the themes shot side by side."""
    groups = {}
    for png in sorted(SHOTS.glob("*.png")):
        match = re.fullmatch(r"(.+)-(" + "|".join(THEMES) + r")\.png", png.name)
        if not match:
            continue
        groups.setdefault(match.group(1), {})[match.group(2)] = png.name
    shown = [t for t in THEMES if any(t in themes for themes in groups.values())]
    rows = []
    for name, themes in groups.items():
        cells = "".join(
            f'<td><a href="{html.escape(themes[t])}"><img src="{html.escape(themes[t])}" loading="lazy"></a></td>'
            if t in themes else "<td></td>" for t in shown)
        rows.append(f"<tr><th>{html.escape(name)}</th>{cells}</tr>")
    width = 93 // max(1, len(shown))
    titles = [t.capitalize() for t in shown]
    page = ("<!DOCTYPE html><meta charset='utf-8'><title>Vesper shots</title><style>"
            "body{background:#16181c;color:#e8eaed;font:14px system-ui;margin:16px}"
            f"img{{width:100%;display:block;border-radius:4px}}td{{width:{width}%;vertical-align:top;padding:4px}}"
            "th{text-align:left;font-weight:500;padding:12px 4px 2px;width:7%}</style>"
            f"<p>{len(groups)} shots · {', '.join(titles)}</p><table>"
            "<tr><th></th>" + "".join(f"<th>{t}</th>" for t in titles) + "</tr>" + "".join(rows) + "</table>")
    (SHOTS / "index.html").write_text(page, encoding="utf-8")


def main():
    # A title's letters the console's code page lacks must not stop the run (output piped on Windows)
    sys.stdout.reconfigure(errors="replace")
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("screens", nargs="*", help="screens of the suite (all if none), or one with --keys")
    parser.add_argument("--keys", help='keys to play on the one screen, a shot after each: "down down right*3"')
    parser.add_argument("--themes", help=f"{','.join(THEMES)}, or all (Mono, the household's, if not said)")
    parser.add_argument("--settle", help="what each key lets pass, in ms (900)")
    parser.add_argument("--clean", action="store_true", help="empty captures/shots first")
    parser.add_argument("--cost", action="store_true",
                        help="time what composing costs after each of --keys on one screen (shots/PaneCost.kt), no shots")
    parser.add_argument("--list", action="store_true", help="the screens, and the suite's")
    args = parser.parse_args()

    known = dict(screens())
    if args.list:
        tests = set(suite_tests())
        for name, about in known.items():
            print(f"  {name:12} {about}{'' if test_name(name) in tests else '  (only with --keys)'}")
        return 0
    unknown = [name for name in args.screens if name not in known]
    if unknown:
        sys.exit(f"No screen {', '.join(unknown)}: {', '.join(known)}")
    properties = {}
    if args.cost:
        if len(args.screens) != 1:
            sys.exit('--cost times one screen: shots.py ajustes --cost --keys "down*12 up*12"')
        properties["cost"] = "1"
        properties["screen"] = args.screens[0]
        if args.keys:
            properties["keys"] = args.keys
    elif args.keys is not None:
        if len(args.screens) != 1:
            sys.exit("--keys plays on one screen: shots.py serie --keys \"down down\"")
        properties["screen"] = args.screens[0]
        properties["keys"] = args.keys
    elif args.screens:
        properties["only"] = ",".join(test_name(name) for name in args.screens)
    for name in ("themes", "settle"):
        if getattr(args, name):
            properties[name] = getattr(args, name)
    if args.clean and SHOTS.exists():
        for png in SHOTS.glob("*.png"):
            png.unlink()
    SHOTS.mkdir(parents=True, exist_ok=True)
    code, shown, seconds, failed = gradle(properties)
    index()
    print(f"{shown} shots in {seconds:.0f} s, in {SHOTS}")
    print(f"  side by side: {SHOTS / 'index.html'}")
    if code != 0:
        print("Gradle failed: app/build/reports/tests/testDebugUnitTest/index.html has the tests' output")
    return code


if __name__ == "__main__":
    sys.exit(main())
