"""Kodyfin's frame rate on the TV, one feature at a time: python tools/fpsdiag.py [--yes]

Builds diagnostic variants of Kodyfin from this checkout, each with one feature off (VARIANTS), into
%LOCALAPPDATA%\\kodyfin-diag\\variants, never the repo. Then, on the TV, each variant in turn, twice in
alternating order (A E B C F G, then G F C B E A; D on request): installs it (the skin's files that
differ, written in place, a skin reload, and service.kodyfin's hidden diag_quiet through the dev
bridge), waits until Inicio is
settled (no row updating, no background work, 120 s at most), and measures 20 s idle and two walks
from the carousel (six Down and six Up through JSON-RPC, 1.3 s apart; the second is the "warm" one):
SurfaceFlinger's frames on Kodi's layer, the frame gaps per key as tools/tvprobe.py counts them, and
Kodi's CPU per thread, each thread named (THREADS below). At the end, and whenever it stops, it puts
main's skin back, diag_quiet off and debug logging as it was.

Nothing changes on the TV without --yes: without it the tool builds the variants, lints them, and
prints the plan, the order and the total time. It never touches the Jellyfin server beyond what
Inicio's rows ask as they load. The household uses the TV: run it with their OK. Kodi must stay in
front (Android freezes it in the background): the tool stops and puts things back if it does not.

  python tools/fpsdiag.py                   dry run: the variants, the plan, the time
  python tools/fpsdiag.py --yes             the diagnosis on the TV
  python tools/fpsdiag.py restore --yes     after a run that stopped half way: main's skin whole,
                                            diag_quiet off, debug logging as it was
  python tools/fpsdiag.py report [<run>]    a run's summary again (the newest by default)
  python tools/fpsdiag.py pc --yes --lock <dir>   the PC's Kodi: each variant's skin loads and the
                                            service's switches answer (the PC lock: CLAUDE.md)
  options: --rounds N (2), --only B,F,D (A always; default A,E,B,C,F,G), --idle S (20), --gap S (1.3),
           --settle-max S (120), --no-naming, --any-branch

Each step prints a Spanish line. The English log, every recording, Kodi's log while it ran (without
addresses or tokens), threads.json and results.tsv (one line per variant and round) go to
%LOCALAPPDATA%\\kodyfin-diag\\<date>_<time>.

THREADS. Kodi 22 RC2 names none of its own threads on Android: CThreadImplLinux::SetThreadInfo calls
pthread_setname_np for glibc only until Piers' 7cc0a6acd0 (14 November 2026, after RC2), so a Kodi
thread inherits the name of the thread that made it. A thread that touches Java takes the JVM's
"Thread-N": libandroidjni's jnienv() attaches it with no name (AttachCurrentThread(&env, NULL)) and
ART names the native thread after its new java.lang.Thread; Kodi's main loop does so first of all.
Python 3.14 (Kodi 22's) names each threading.Thread after its own name ("kodyfin-index", or
"Thread-3 (run)" and plain "Thread-3" for unnamed ones). So the tool names threads by evidence:
  - Kodi's main loop, the interface and the drawing: the T:<tid> of Kodi's "Loading skin file" lines
    as the skin reloads (CGUIWindow::Load, at info level; the reload runs on that loop);
  - service.kodyfin's threads: the service's own list with their native ids (kodyfin.diag, asked
    with NotifyAll(service.kodyfin,diag.threads));
  - the rest: 10 s of Kodi's debug log (debug.showloginfo on, then back), each line's T:<tid> and
    what it is about (JellyCon, JSON-RPC, audio, pictures...), and the names Android gives.
"""

import argparse
import collections
import datetime
import difflib
import hashlib
import json
import os
import re
import shutil
import statistics
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from devenv import REPO  # noqa: E402  (prints UTF-8)
import tvprobe  # noqa: E402

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import diag  # noqa: E402

ROOT_ENV = "FPSDIAG_ROOT"
RUN_FORMAT = "%Y-%m-%d_%H%M"
KODI = "org.xbmc.kodi"
SKIN = "skin.kodyfin.tv"
SERVICE = "service.kodyfin"
# What Inicio runs, the module first and the skin last (its push reloads the skin)
BASE_ADDONS = ("script.module.kodyfin", "service.kodyfin", "plugin.video.kodyfin", SKIN)
# The PC's check pushes the six the household's Kodi runs, and main's back after
PC_ADDONS = ("script.module.kodyfin", "service.kodyfin", "plugin.video.kodyfin", "screensaver.kodyfin",
             "script.kodyfin.setup", SKIN)
KODI_HOME = "/sdcard/Android/data/org.xbmc.kodi/files/.kodi"
STAGING = "/sdcard/kodyfin-dev/addons"
FRAMES_STOP = "/sdcard/kodyfin-dev/fpsdiag.stop"
HZ = 100  # Android's USER_HZ: /proc's CPU ticks a second
CAROUSEL_BUTTON, CAROUSEL_LIST, INICIO_FROM_START = 5052, 5050, 5091
WALK = ("Input.Down",) * 6 + ("Input.Up",) * 6
IDLE_S, GAP_S, SETTLE_MAX_S = 20.0, 1.3, 120.0
SETTLE_QUIET_S = 4.0  # Inicio calm this long: settled
CALM_OTHERS = 40.0  # % of a core: Kodi's threads other than its main loop, calm (rows load, pictures decode above)
CALM_PROCESS = 70.0  # the same for the whole of Kodi, while the main loop is not named yet
NOOP_EVERY = 60.0  # s: a no-op action keeps the service's daily work (two minutes idle) from starting
NAMING_S = 10.0
SERVICE_RECENT_S = 3.0  # a service.kodyfin line this recent: it is at work
# The time per step the estimate counts (s), from the Streamer's pace of 30 November
PUSH_S, SETTLE_PRELOAD_S, SETTLE_NEAR_S, CHECK_S = 12.0, 65.0, 20.0, 10.0
WALK_OVERHEAD_S, IDLE_OVERHEAD_S, START_S, END_S = 5.0, 5.0, 150.0, 30.0


class DiagError(Exception):
    """A step failed: the run stops and puts things back."""


class Interrupted(DiagError):
    """The TV is wanted (Kodi left the front, something plays): the run stops and puts things back."""


# ----- the variants ---------------------------------------------------------------------------------

class PatchError(DiagError):
    pass


def sub_exactly(pattern, replacement, text, count, what):
    """re.sub with re.S, refusing anything but exactly count matches. replacement: text, taken as is,
    or a function of the match."""
    found = len(re.findall(pattern, text, re.S))
    if found != count:
        raise PatchError("{}: {} match(es), {} expected".format(what, found, count))
    function = replacement if callable(replacement) else (lambda match: replacement)
    return re.sub(pattern, function, text, flags=re.S)


def patch_include(text, name, change):
    """change(definition) on the one <include name="name"> at the file's top level (two spaces in)."""
    pattern = r'(?ms)^  <include name="{}">.*?^  </include>'.format(re.escape(name))
    matches = list(re.finditer(pattern, text))
    if len(matches) != 1:
        raise PatchError("include {}: {} definition(s), 1 expected".format(name, len(matches)))
    match = matches[0]
    return text[:match.start()] + change(match.group(0)) + text[match.end():]


def timers_off(*names):
    """Timers.xml: each named timer's start condition false, so Kodi never starts it (its stop and
    actions are never read)."""
    def apply(text):
        for name in names:
            pattern = r"<timer>\s*<name>{}</name>.*?</timer>".format(re.escape(name))
            blocks = re.findall(pattern, text, re.S)
            if len(blocks) != 1:
                raise PatchError("timer {}: {} found, 1 expected".format(name, len(blocks)))
            block = sub_exactly(r"(<start\b[^>]*>).*?(</start>)", lambda m: m.group(1) + "false" + m.group(2),
                                blocks[0], 1, "timer {}'s start".format(name))
            text = text.replace(blocks[0], block, 1)
        return text
    return apply


def apps_row_off(text):
    """Rows.xml: Inicio's Aplicaciones (5020) without its content, as on a TV with no apps: the row
    folds away and Up and Down pass over it."""
    return sub_exactly(r'<content target="videos">plugin://plugin\.video\.kodyfin/\?row=apps[^<]*</content>',
                       "<!-- fpsdiag C: no apps row -->", text, 1, "the apps row's content")


def weather_badge_off(text):
    """WeatherIncludes.xml: the badge beside the clock (and in the clock's pill) never shows."""
    return sub_exactly(r"<visible>!String\.IsEmpty\(Window\(Home\)\.Property\(kodyfin\.weather\.badge\)\)</visible>",
                       "<visible>false</visible>", text, 1, "WeatherBadge's visibility")


def control_weather_off(text):
    """ControlIncludes.xml: the control centre's weather never shows."""
    return patch_include(text, "ControlWeather", lambda body: sub_exactly(
        r"<visible>!String\.IsEmpty\(Window\(Home\)\.Property\(kodyfin\.weather\.temp\)\)</visible>",
        "<visible>false</visible>", body, 1, "ControlWeather's visibility"))


def poster_source_off(text):
    """Includes.xml: a poster's SourceMark (Mi lista's and the services' logos, new since midday)."""
    return patch_include(text, "PosterBody", lambda body: sub_exactly(
        r"\s*<include>SourceMark</include>", "", body, 1, "PosterBody's SourceMark"))


def top10_fill_off(text):
    """Includes.xml: Top 10's rank drawn in one layer (its line), not two (line and fill)."""
    return patch_include(text, "Top10Layouts", lambda body: sub_exactly(
        r'\s*<control type="image">\s*<left>4</left>\s*<top>110</top>\s*<width>244</width>\s*<height>236</height>'
        r'\s*<texture colordiffuse="rankfill">[^<]*</texture>\s*</control>', "", body, 2, "Top 10's fill"))


# The landscape card's progress as at midday: one control (CardBar's three, after it, cut its curve)
CARD_PROGRESS = ('<control type="progress"><left>0</left><top>192</top><width>352</width><height>6</height>'
                 '<reveal>true</reveal><texturebg colordiffuse="cardtrack">shapes/card-bar-track.png</texturebg>'
                 '<midtexture colordiffuse="dark.accent">shapes/card-bar.png</midtexture>'
                 '<info>ListItem.PercentPlayed</info><visible>Integer.IsGreater(ListItem.PercentPlayed,0)</visible>'
                 '</control>')


def card_layers_one(text):
    """Includes.xml: Seguir viendo's card with one masked picture, one scrim and one progress control,
    as at midday, instead of three pictures, three scrims and CardBar's three controls."""
    def change(body):
        body = sub_exactly(r'\s*<include content="CardPicture">(?:(?!</include>).)*?masks/card-(?:cut|top)\.png'
                           r'(?:(?!</include>).)*?</include>', "", body, 2, "CardBody's cut pictures")
        body = sub_exactly(r'(<param name="mask" value="masks/card\.png"/><param name="shown" value=")[^"]*(")',
                           lambda m: m.group(1) + "true" + m.group(2), body, 1, "CardBody's picture")
        body = sub_exactly(r'\s*<control type="image">\s*<left>0</left>\s*<top>0</top>\s*<width>352</width>'
                           r'\s*<height>198</height>\s*<texture diffuse="masks/card-(?:cut|top)\.png">scrims/card\.png'
                           r'</texture>\s*<visible>[^<]*</visible>\s*</control>', "", body, 2, "CardBody's cut scrims")
        body = sub_exactly(r'(<texture diffuse="masks/card\.png">scrims/card\.png</texture>)\s*<visible>[^<]*</visible>',
                           lambda m: m.group(1), body, 1, "CardBody's scrim")
        return sub_exactly(r'<include content="CardBar">.*?</include>', CARD_PROGRESS, body, 1, "CardBody's bar")
    return patch_include(text, "CardBody", change)


def carousel_pill_off(text):
    """CarouselIncludes.xml: the carousel's gliding pill (15 Conditional slides) goes; the dots stay."""
    return patch_include(text, "CarouselDots", lambda body: sub_exactly(
        r'\s*<control type="group">\s*<left>332</left>\s*<top>447</top>\s*<animation .*?'
        r'shapes/dot-right\.png</texture>\s*</control>\s*</control>', "", body, 1, "the carousel's pill"))


def hero_where_off(text):
    """Home.xml: the hero's line of where to watch a title of the user's services (new since midday)."""
    return sub_exactly(r'\s*<include content="WhereLine">.*?</include>', "", text, 1, "the hero's WhereLine")


class Variant(object):
    """One feature off: patches of the skin's files [(path in the skin, function)], the service's
    diag_quiet, and whether Inicio's preload runs (the settle's guess)."""

    def __init__(self, letter, what, patches=(), quiet="off", preload=True):
        self.letter, self.what, self.patches, self.quiet, self.preload = letter, what, tuple(patches), quiet, preload

    def files(self):
        return sorted({path for path, _ in self.patches})


VARIANTS = collections.OrderedDict((variant.letter, variant) for variant in (
    Variant("A", "main tal cual (la referencia)"),
    Variant("E", "service.kodyfin en pausa: trabajo diario, Trakt, dónde verlo, apps, arranque y tiempo "
                 "(diag_quiet=all)", quiet="all"),
    Variant("B", "sin precarga: los temporizadores iniciopreload e inicionear apagados; las filas cargan solo "
                 "cerca del foco, como antes", [("1080i/Timers.xml", timers_off("iniciopreload", "inicionear"))],
            preload=False),
    Variant("C", "sin la fila de Aplicaciones (su lista sin contenido, como en una tele sin apps)",
            [("1080i/Rows.xml", apps_row_off)]),
    Variant("D", "sin el tiempo: ni la insignia junto al reloj ni el del centro de control, y el hilo del tiempo "
                 "del servicio quieto (diag_quiet=weather)",
            [("1080i/WeatherIncludes.xml", weather_badge_off), ("1080i/ControlIncludes.xml", control_weather_off)],
            quiet="weather"),
    Variant("F", "carrusel sin avance automático (el temporizador carousel apagado)",
            [("1080i/Timers.xml", timers_off("carousel"))]),
    Variant("G", "sin los extras por control añadidos desde el mediodía (38e8804): SourceMark de los pósters, "
                 "la segunda capa del Top 10, las tres capas de la tarjeta de Seguir viendo, la píldora del "
                 "carrusel y la línea de dónde verlo del hero",
            [("1080i/Includes.xml", poster_source_off), ("1080i/Includes.xml", top10_fill_off),
             ("1080i/Includes.xml", card_layers_one), ("1080i/CarouselIncludes.xml", carousel_pill_off),
             ("1080i/Home.xml", hero_where_off)]),
))
CANONICAL = "AEBCFGD"  # the order of a round
DEFAULT = "AEBCFG"  # what a run measures unless --only says otherwise (D: on request)


def read_text(path):
    with open(path, encoding="utf-8", newline="") as handle:
        return handle.read()


def write_text(path, text):
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as handle:
        handle.write(text)


def variant_texts(variant, skin_dir):
    """{path in the skin: the variant's text}, from the skin at skin_dir (line endings kept). Each
    file must still parse as XML."""
    texts = {}
    for path, function in variant.patches:
        texts[path] = function(texts[path] if path in texts else read_text(Path(skin_dir) / path))
    for path, text in texts.items():
        try:
            ET.fromstring(text.encode("utf-8"))
        except ET.ParseError as error:
            raise PatchError("{} {}: no longer XML ({})".format(variant.letter, path, error))
    return texts


def copy_addon(source, target):
    shutil.rmtree(target, ignore_errors=True)
    shutil.copytree(source, target, ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))


def changes_diff(variant, skin_dir, texts):
    lines = []
    for path, text in sorted(texts.items()):
        before = read_text(Path(skin_dir) / path).splitlines()
        lines += difflib.unified_diff(before, text.splitlines(), "a/" + path, "b/" + path, lineterm="", n=1)
    return "\n".join(lines) + "\n"


def build_variants(addons_dir, root, letters=DEFAULT, lint=True):
    """root/base: the checkout's add-ons as they are; root/<letter>: each variant's skin, whole, its
    manifest.json and changes.diff. Returns {letter: manifest}."""
    root = Path(root)
    addons_dir = Path(addons_dir)
    base = root / "base"
    for addon_id in PC_ADDONS:
        copy_addon(addons_dir / addon_id, base / addon_id)
    skin_dir = base / SKIN
    manifests = {}
    for letter in letters:
        variant = VARIANTS[letter]
        texts = variant_texts(variant, skin_dir)
        folder = root / letter
        copy_addon(skin_dir, folder / SKIN)
        for path, text in texts.items():
            write_text(folder / SKIN / path, text)
        manifest = {"letter": letter, "what": variant.what, "quiet": variant.quiet, "files": sorted(texts),
                    "md5": {path: md5_text(text) for path, text in texts.items()}}
        if lint and texts:
            manifest["lint"] = lint_skin(folder / SKIN)
        (folder / "changes.diff").write_text(changes_diff(variant, skin_dir, texts) if texts else "", encoding="utf-8")
        (folder / "manifest.json").write_text(json.dumps(manifest, indent=1, ensure_ascii=False), encoding="utf-8")
        manifests[letter] = manifest
    return manifests


def md5_text(text):
    return hashlib.md5(text.encode("utf-8")).hexdigest()


def md5_file(path):
    return hashlib.md5(Path(path).read_bytes()).hexdigest()


def local_md5s(folder):
    """{path: md5} of an add-on folder's files, as Tv.installed_md5s reads the TV's."""
    folder = Path(folder)
    return {path.relative_to(folder).as_posix(): md5_file(path) for path in folder.rglob("*")
            if path.is_file() and "__pycache__" not in path.parts and path.suffix not in (".pyc", ".pyo")}


def chosen_letters(only):
    """The variants a run measures: --only's (A always), else DEFAULT; in a round's order."""
    wanted = set((only or DEFAULT).upper()) | {"A"}
    return "".join(letter for letter in CANONICAL if letter in wanted)


def lint_skin(skin_dir):
    """tools/lint_skin.py on a variant's skin: its last line ("N XML files, 0 problems")."""
    done = subprocess.run([sys.executable, str(REPO / "tools" / "lint_skin.py"), str(skin_dir)], capture_output=True,
                          text=True, encoding="utf-8", errors="replace")
    lines = (done.stdout + done.stderr).strip().splitlines()
    return lines[-1] if lines else "exit {}".format(done.returncode)


def round_orders(letters, rounds):
    """Each round's order: the canonical one, then reversed, alternately, A and E side by side (same
    skin: no reload between them)."""
    chosen = [letter for letter in CANONICAL if letter in letters]
    return [chosen if index % 2 == 0 else chosen[::-1] for index in range(rounds)]


def skin_of(letter):
    """Two variants with the same skin need no reload between them."""
    return tuple(sorted(VARIANTS[letter].files())) or ("base",)


def estimate(orders, idle=IDLE_S, gap=GAP_S):
    """Seconds the whole run is expected to take, and each variant's share."""
    measure = idle + IDLE_OVERHEAD_S + 2 * (len(WALK) * gap + tvprobe.CAP_S + WALK_OVERHEAD_S)
    total, previous = START_S + END_S, ("base",)
    for order in orders:
        for letter in order:
            variant = VARIANTS[letter]
            if skin_of(letter) != previous:
                total += PUSH_S + (SETTLE_PRELOAD_S if variant.preload else SETTLE_NEAR_S)
            else:
                total += CHECK_S
            total += measure
            previous = skin_of(letter)
    return total


def inicio_lists(rows_xml_text):
    """The ids of Inicio's lists (Rows.xml's InicioRows and the carousel's), which load as it settles."""
    ids = {int(found) for found in re.findall(r'<control type="(?:fixedlist|list|panel|wraplist)" id="(\d+)"',
                                              rows_xml_text)}
    return sorted(ids)


# ----- /proc: threads and their CPU -----------------------------------------------------------------

SNAPSHOT_COMMAND = ("p=$(pidof -s " + KODI + "); if [ -z \"$p\" ]; then echo NOPID; exit 0; fi; "
                    "echo \"U $(cut -d' ' -f1 /proc/uptime)\"; echo \"P $p $(cat /proc/$p/stat)\"; "
                    "for t in /proc/$p/task/*; do read -r l < $t/stat && echo \"T $l\"; done")


def parse_stat(line):
    """A /proc stat line -> {tid, comm, state, ticks (utime + stime), start, cpu} or None. The name
    sits in parentheses and may hold spaces and parentheses itself ("Thread-3 (run)")."""
    opening, closing = line.find("("), line.rfind(")")
    if opening < 0 or closing < opening:
        return None
    try:
        tid = int(line[:opening].strip())
        rest = line[closing + 1:].split()
        return {"tid": tid, "comm": line[opening + 1:closing], "state": rest[0],
                "ticks": int(rest[11]) + int(rest[12]), "start": int(rest[19]),
                "cpu": int(rest[36]) if len(rest) > 36 else None}
    except (ValueError, IndexError):
        return None


def parse_snapshot(text):
    """SNAPSHOT_COMMAND's output -> {uptime, pid, ticks (the whole process), threads {tid: stat}}, or
    None when Kodi does not run."""
    found = {"uptime": None, "pid": None, "ticks": None, "threads": {}}
    for raw in text.splitlines():
        kind, _, rest = raw.strip().partition(" ")
        if kind == "NOPID":
            return None
        if kind == "U":
            try:
                found["uptime"] = float(rest.split()[0])
            except (ValueError, IndexError):
                pass
        elif kind == "P":
            pid, _, stat = rest.partition(" ")
            parsed = parse_stat(stat)
            if parsed:
                found["pid"], found["ticks"] = int(pid), parsed["ticks"]
        elif kind == "T":
            parsed = parse_stat(rest)
            if parsed:
                found["threads"][parsed["tid"]] = parsed
    if found["uptime"] is None or found["ticks"] is None:
        return None
    return found


def cpu_between(before, after, hz=HZ):
    """Each thread's CPU between two snapshots, in % of one core, most first; the whole process's;
    and what threads that ended meanwhile took ("transient": a plugin's call, a job), which only the
    process's total keeps. None across a restart of Kodi."""
    if not before or not after or before["pid"] != after["pid"]:
        return None
    seconds = max(0.05, after["uptime"] - before["uptime"])

    def pct(ticks):
        return round(100.0 * ticks / (seconds * hz), 1)
    threads, counted = [], 0
    for tid, now in after["threads"].items():
        then = before["threads"].get(tid)
        fresh = then is None or then["start"] != now["start"]
        ticks = now["ticks"] - (0 if fresh else then["ticks"])
        counted += ticks
        threads.append({"tid": tid, "comm": now["comm"], "pct": pct(ticks), "ticks": ticks, "new": fresh})
    threads.sort(key=lambda entry: (-entry["ticks"], entry["tid"]))
    process = after["ticks"] - before["ticks"]
    gone = [tid for tid in before["threads"] if tid not in after["threads"]]
    return {"seconds": round(seconds, 2), "process": pct(process), "threads": threads,
            "transient": pct(max(0, process - counted)), "gone": len(gone)}


def thread_pct(cpu, tid):
    if not cpu or tid is None:
        return None
    return next((entry["pct"] for entry in cpu["threads"] if entry["tid"] == tid), 0.0)


# ----- naming threads -------------------------------------------------------------------------------

KODI_LINE = re.compile(r"^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} T:(\d+)\s+(\w+) <([^>]*)>: (.*)$")
PYTHON_PATH = re.compile(r"CPythonInvoker\(\d+, .*?addons[\\/]([^\\/]+)[\\/]")
# What a log line is about, in this order: the first that matches names its thread's work
LOG_ROLES = (
    ("main", re.compile(r"Loading skin file|Window Init|Window Deinit|load skin from|Skin loaded|CSkinInfo|"
                        r"CGUIWindowManager|CApplicationSkinHandling")),
    ("python", re.compile(r"CPythonInvoker|CLanguageInvoker|CScriptInvocationManager|XBPython")),
    ("service", re.compile(r"kodyfin-service:")),
    ("bridge", re.compile(r"kodyfin-devbridge:")),
    ("kodyfin", re.compile(r"kodyfin(?:-[a-z]+)?: ")),
    ("jellycon", re.compile(r"jellycon", re.I)),
    ("jsonrpc", re.compile(r"JSONRPC|CTCPServer|CWebServer|webserver", re.I)),
    ("audio", re.compile(r"ActiveAE|AESink|AudioTrack|AEDevice")),
    ("player", re.compile(r"VideoPlayer|CDVD|MediaCodec|InputStream")),
    ("images", re.compile(r"Texture|ImageLoader|JpegIO|ImageFactory|CPicture", re.I)),
    ("directory", re.compile(r"CDirectoryProvider|CDirectoryJob|CPluginDirectory|GetDirectory")),
    ("network", re.compile(r"CurlFile|CNetwork|Zeroconf|NsdManager|curl", re.I)),
    ("addons", re.compile(r"CAddonMgr|CAddonInstaller|CRepository|ADDON::|CServiceAddonManager")),
    ("settings", re.compile(r"CSettings|CSettingsManager|CSkinSettings")),
    ("peripherals", re.compile(r"Peripheral")),
)
ROLE_LABELS = {
    "main": "Kodi: bucle principal (interfaz y dibujo)",
    "service": "service.kodyfin",
    "bridge": "puente de desarrollo (script)",
    "kodyfin": "Kodyfin (plugin o script)",
    "jellycon": "JellyCon",
    "python": "Python: arranque de un script",
    "jsonrpc": "JSON-RPC / servidor web",
    "audio": "audio (ActiveAE)",
    "player": "reproductor",
    "images": "imágenes (carga y decodificación)",
    "directory": "listados (plugins, carpetas)",
    "network": "red",
    "addons": "gestor de add-ons",
    "settings": "ajustes",
    "peripherals": "periféricos",
}
# The names Android and its drivers give
COMM_LABELS = (
    (re.compile(r"^HeapTaskDaemon$"), "Android: recolector de memoria (ART)"),
    (re.compile(r"^(FinalizerDaemon|FinalizerWatchd|ReferenceQueueD)$"), "Android: finalizadores (ART)"),
    (re.compile(r"^Signal Catcher$"), "Android: señales (ART)"),
    (re.compile(r"^Jit thread pool$"), "Android: JIT (ART)"),
    (re.compile(r"^binder[:_]", re.I), "Android: binder (IPC)"),
    (re.compile(r"^(RenderThread|hwuiTask)"), "Android: dibujo de la vista Java (HWUI)"),
    (re.compile(r"^mali", re.I), "driver de la GPU (Mali)"),
    (re.compile(r"^AudioTrack"), "Android: audio (AudioTrack)"),
    (re.compile(r"^(MediaCodec|CodecLooper)"), "Android: códec de vídeo"),
    (re.compile(r"^(Profile Saver|perfetto_hprof_|ADB-JDWP|queued-work-loo|FileObserver|ConnectivityThr)"),
     "Android: servicio del sistema"),
)
UNNAMED = re.compile(r"^Thread-\d+")


def parse_kodi_line(line):
    """A kodi.log line -> (tid, level, message) or None."""
    match = KODI_LINE.match(line.strip())
    if not match:
        return None
    return int(match.group(1)), match.group(2), match.group(4)


def line_role(message):
    for role, pattern in LOG_ROLES:
        if pattern.search(message):
            if role == "python":
                found = PYTHON_PATH.search(message)
                return "python:" + found.group(1) if found else role
            return role
    return None


class Evidence(object):
    """What names each thread: Kodi's log lines (T:<tid>), the service's own list, /proc's names."""

    def __init__(self):
        self.roles = collections.defaultdict(collections.Counter)
        self.service = {}

    def add_line(self, line):
        parsed = parse_kodi_line(line)
        if not parsed:
            return
        tid, _, message = parsed
        if diag.THREADS in message:
            for native, name in diag.read_thread_line(message.split(diag.THREADS, 1)[1]).items():
                self.service[native] = name
        role = line_role(message)
        if role:
            self.roles[tid][role] += 1

    def main_tid(self):
        """The thread of Kodi's "Loading skin file" lines: its main loop (three lines at least)."""
        best = max(((counts["main"], tid) for tid, counts in self.roles.items() if counts["main"]), default=None)
        return best[1] if best and best[0] >= 3 else None

    def label(self, tid, comm, pid=None):
        """(label, why) for a thread."""
        if tid == pid:
            return "Android: hilo principal Java (org.xbmc.kodi)", "pid"
        if tid in self.service:
            return "service.kodyfin: " + self.service[tid], "lista del servicio"
        if tid == self.main_tid():
            return ROLE_LABELS["main"], "carga del skin en el log"
        counts = self.roles.get(tid)
        if counts:
            role = counts.most_common(1)[0][0]
            if role.startswith("python:"):
                return "Python: " + role.split(":", 1)[1], "log"
            return ROLE_LABELS.get(role, role), "log"
        for pattern, label in COMM_LABELS:
            if pattern.search(comm):
                return label, "nombre"
        if comm.startswith("kodyfin-"):
            return "Kodyfin: " + comm, "nombre (Python 3.14)"
        if UNNAMED.match(comm):
            return "sin identificar: «{}», hilo Java de ART o de Python sin nombre".format(comm), "nombre"
        return "sin identificar: «{}»".format(comm), "nombre"


def label_threads(cpu, evidence, pid):
    """cpu_between's threads with their labels: [{tid, comm, pct, label, why}]."""
    rows = []
    for entry in (cpu or {}).get("threads", []):
        label, why = evidence.label(entry["tid"], entry["comm"], pid)
        rows.append(dict(entry, label=label, why=why))
    return rows


# ----- frames ---------------------------------------------------------------------------------------

def to_mono(rec, host):
    """This computer's time -> the TV's CLOCK_MONOTONIC, by the recording's clock sample."""
    if not rec.clock:
        return None
    _, boot_offset, boot_minus_mono = rec.clock[-1]
    return host - boot_offset - boot_minus_mono


def idle_summary(frames, start, end):
    """Frames Kodi presented while nobody pressed a key: how many, a second, the longest gap, and how
    many bursts (runs of frames apart by less than half a second)."""
    inside = tvprobe.between(frames, start, end)
    gaps = tvprobe.gaps_ms(inside)
    bursts = (1 + sum(1 for gap in gaps if gap > 500)) if inside else 0
    return {"frames": len(inside), "per_s": round(len(inside) / max(0.1, end - start), 2), "bursts": bursts,
            "longest_ms": max(gaps) if gaps else None}


def walk_summary(rec):
    """A walk's frames per key (tvprobe.jank_result): gaps over 50 ms, the longest, the median frame
    interval while the screen moves and its frame rate, key to frame."""
    result = tvprobe.jank_result(rec)
    intervals = [gap for row in result["rows"] for gap in row["gaps"]]
    median = statistics.median(intervals) if intervals else None
    latency = result["latency"]
    return {"keys": result["keys"], "over50": len(result["over"]), "over": result["over"][:12],
            "longest_ms": result["longest"], "median_ms": round(median, 1) if median else None,
            "fps": round(1000.0 / median, 1) if median else None, "frames": result["frames"],
            "first_p50_ms": latency["p50"], "first_p95_ms": latency["p95"],
            "per_key": [{"key": row["key"].name, "first_ms": row["first_ms"], "frames": row["frames"],
                         "longest_ms": row["longest"]} for row in result["rows"]]}


# ----- the run's folder, log and state --------------------------------------------------------------

def diag_root():
    if os.environ.get(ROOT_ENV):
        return Path(os.environ[ROOT_ENV])
    base = os.environ.get("LOCALAPPDATA")
    return (Path(base) if base else Path.home() / ".local" / "share") / "kodyfin-diag"


def inside(path, folder):
    try:
        Path(path).resolve().relative_to(Path(folder).resolve())
        return True
    except ValueError:
        return False


def newest_run(root):
    runs = sorted(folder for folder in Path(root).glob("20*") if folder.is_dir())
    return runs[-1] if runs else None


class Session(object):
    """The run's folder: fpsdiag.log (English, addresses and tokens masked), state.json (what to put
    back), results; say() prints the Spanish line and logs it."""

    def __init__(self, folder, out=print):
        import tvnight
        self.folder = Path(folder)
        if inside(self.folder, REPO):
            raise SystemExit("La carpeta de la diagnosis no puede estar dentro del repo: " + str(self.folder))
        self.folder.mkdir(parents=True, exist_ok=True)
        (self.folder / "recordings").mkdir(exist_ok=True)
        self.out = out
        self.secrets = tvnight.secret_values()
        self.lock = threading.Lock()

    def mask(self, text):
        text = str(text)
        for value, stand_in in self.secrets:
            text = text.replace(value, stand_in)
        return text

    def log(self, text):
        with self.lock, open(self.folder / "fpsdiag.log", "a", encoding="utf-8") as handle:
            for line in self.mask(text).splitlines() or [""]:
                handle.write("{} {}\n".format(time.strftime("%Y-%m-%d %H:%M:%S"), line))

    def say(self, text=""):
        text = self.mask(text)
        self.out(text)
        self.log("SAY " + text)

    def state(self):
        path = self.folder / "state.json"
        return json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}

    def save_state(self, **changes):
        state = dict(self.state(), **changes)
        (self.folder / "state.json").write_text(json.dumps(state, indent=1), encoding="utf-8")
        return state

    def result(self, row):
        with open(self.folder / "results.jsonl", "a", encoding="utf-8") as handle:
            handle.write(json.dumps(row, ensure_ascii=False) + "\n")
        new = not (self.folder / "results.tsv").exists()
        with open(self.folder / "results.tsv", "a", encoding="utf-8") as handle:
            if new:
                handle.write("\t".join(TSV_COLUMNS) + "\n")
            handle.write("\t".join(tsv_cell(row, column) for column in TSV_COLUMNS) + "\n")


TSV_COLUMNS = ("variant", "round", "settled", "settle_s", "idle.per_s", "idle.cpu", "idle.main", "walk.over50",
               "walk.longest_ms", "walk.median_ms", "walk.cpu", "walk.main", "warm.over50", "warm.longest_ms",
               "warm.median_ms", "warm.cpu", "warm.main", "remote_keys")


def tsv_cell(row, column):
    value = row
    for part in column.split("."):
        value = value.get(part) if isinstance(value, dict) else None
    return "" if value is None else str(value)


# ----- Kodi on the TV -------------------------------------------------------------------------------

class KodiLog(object):
    """Kodi's log while the run lasts (tail -F over adb): each line with this computer's time, without
    addresses or tokens, into kodi-log.txt and to the evidence."""

    def __init__(self, adb, path, evidence, session):
        self.adb, self.path, self.evidence, self.session = adb, Path(path), evidence, session
        self.lines = collections.deque(maxlen=200000)
        self.proc = None
        self.thread = None

    def start(self):
        self.proc = subprocess.Popen(self.adb + ["shell", "tail -n 0 -F " + KODI_HOME + "/temp/kodi.log"],
                                     stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                                     text=True, encoding="utf-8", errors="replace")
        self.thread = threading.Thread(target=self.read, daemon=True)
        self.thread.start()

    def read(self):
        with open(self.path, "a", encoding="utf-8") as handle:
            for raw in self.proc.stdout:
                line = self.session.mask(tvprobe.scrub(raw.rstrip("\r\n")))
                at = time.time()
                self.lines.append((at, line))
                self.evidence.add_line(line)
                handle.write("{:.3f} {}\n".format(at, line))
                handle.flush()

    def stop(self):
        if self.proc and self.proc.poll() is None:
            self.proc.kill()
        if self.thread:
            self.thread.join(timeout=3)

    def since(self, start, contains=None):
        return [(at, line) for at, line in list(self.lines) if at >= start and (contains is None or contains in line)]

    def service_busy(self, now, within=SERVICE_RECENT_S):
        """A service.kodyfin line came this recently: it is at work (the daily work logs as it goes)."""
        for at, line in reversed(list(self.lines)):
            if at < now - within:
                return False
            if "kodyfin-service:" in line and "diagnosis:" not in line:
                return True
        return False


class Tv(object):
    """The TV's Kodi through tools/dev.py: JSON-RPC, the dev bridge, adb. dev.py exits on adb's
    errors: they come back as DiagError."""

    def __init__(self, session):
        import dev
        self.dev = dev
        if not isinstance(dev.TARGET, dev.Tv):
            dev.TARGET = dev.Tv()  # TV_ADB_ADDRESS from .env, never printed
        self.session = session
        self.adb = [dev.adb_path(), "-s", dev.TARGET.address]

    def guard(self, function, *args, **kwargs):
        try:
            return function(*args, **kwargs)
        except SystemExit as error:
            raise DiagError(str(error))

    def shell(self, command, timeout=60):
        try:
            done = subprocess.run(self.adb + ["shell", command], capture_output=True, text=True, encoding="utf-8",
                                  errors="replace", timeout=timeout, stdin=subprocess.DEVNULL)
        except subprocess.TimeoutExpired:
            raise DiagError("adb shell did not answer in {} s".format(timeout))
        if done.returncode != 0 and re.search(r"not found|offline|no devices", done.stderr or ""):
            self.guard(self.dev.TARGET.adb, "shell", "echo ok")  # connects again
            return self.shell(command, timeout)
        return done.stdout

    def rpc(self, method, params=None, timeout=20):
        try:
            return self.dev.rpc(method, params, timeout=timeout)
        except RuntimeError as error:
            raise DiagError(str(error))
        except OSError as error:
            raise DiagError("JSON-RPC: {}".format(error))

    def bridge(self, *args, timeout=60):
        try:
            return self.guard(self.dev.bridge, *args, timeout=timeout)
        except RuntimeError as error:
            raise DiagError(str(error))

    def in_front(self):
        return self.guard(self.dev.TARGET.in_front)

    def booleans(self, names):
        return self.rpc("XBMC.GetInfoBooleans", {"booleans": list(names)})

    def labels(self, names):
        return self.rpc("XBMC.GetInfoLabels", {"labels": list(names)})

    def snapshot(self):
        return parse_snapshot(self.shell(SNAPSHOT_COMMAND, timeout=30))

    def noop(self):
        """Input.ExecuteAction noop: does nothing but count as a key, so the service's daily work (two
        minutes without one) never starts while the run measures."""
        try:
            self.rpc("Input.ExecuteAction", {"action": "noop"})
        except DiagError as error:
            self.session.log("noop refused: {}".format(error))

    def setting(self, key):
        return self.rpc("Settings.GetSettingValue", {"setting": key})["value"]

    def set_setting(self, key, value):
        self.rpc("Settings.SetSettingValue", {"setting": key, "value": value})

    def install(self, addon_id, folder):
        """The whole add-on: staged over adb, then the bridge copies it into place (dev.py push)."""
        return self.guard(self.dev.TARGET.install, addon_id, folder)

    def write_installed(self, addon_id, path, local):
        """One file of an installed add-on rewritten in place: adb may rewrite Kodi's files that exist
        (not create them), as dev.py does guisettings.xml. Every variant file exists in main's skin."""
        temp = "/sdcard/kodyfin-dev/fpsdiag.tmp"
        self.guard(self.dev.TARGET.adb, "push", str(local), temp)
        self.shell("cat {} > {}/addons/{}/{}; rm -f {}".format(temp, KODI_HOME, addon_id, path, temp))

    def installed_md5(self, addon_id, path):
        out = self.shell("md5sum {}/addons/{}/{} 2>/dev/null".format(KODI_HOME, addon_id, path))
        return out.split()[0] if out.strip() else None

    def installed_md5s(self, addon_id):
        """{path: md5} of an installed add-on's files (Python's caches left out)."""
        out = self.shell("cd {}/addons/{} 2>/dev/null && find . -type f -exec md5sum {{}} + 2>/dev/null".format(
            KODI_HOME, addon_id), timeout=120)
        found = {}
        for line in out.splitlines():
            parts = line.strip().split(None, 1)
            if len(parts) == 2 and "__pycache__" not in parts[1] and not parts[1].endswith((".pyc", ".pyo")):
                found[parts[1][2:] if parts[1].startswith("./") else parts[1]] = parts[0]
        return found

    def diag_quiet(self):
        """service.kodyfin's diag_quiet as its settings file holds it ("" when unset or default)."""
        text = self.shell("cat {}/userdata/addon_data/{}/settings.xml 2>/dev/null".format(KODI_HOME, SERVICE))
        match = re.search(r'<setting id="{}"[^>]*?(?:/>|>([^<]*)</setting>)'.format(diag.SETTING), text)
        return (match.group(1) or "").strip() if match else ""

    def set_diag_quiet(self, value):
        return self.bridge("setting", SERVICE, diag.SETTING, value or "off")


def check_free(tv, session):
    """The TV is ours for the moment: Kodi in front, nothing playing. Interrupted otherwise."""
    front = tv.in_front()
    if front != KODI:
        raise Interrupted("Kodi ya no está delante ({} lo está): alguien usa la tele".format(front))
    if tv.booleans(["Player.HasMedia"]).get("Player.HasMedia"):
        raise Interrupted("algo se está reproduciendo")


# ----- recording --------------------------------------------------------------------------------------

def record(tv, path, action, expected, interval=0.5):
    """Frames (SurfaceFlinger), the remote's keys (getevent) and Kodi's pid while action(recorder)
    runs; returns what action returned. The frames' loop ends by a stop file or after expected + 30 s."""
    tv.shell("mkdir -p /sdcard/kodyfin-dev && rm -f " + FRAMES_STOP)
    recorder = tvprobe.Recorder(tv.adb, path)
    recorder.write("P", "{} before".format(tv.shell(tvprobe.PID_COMMAND).strip() or "none"))
    polls = int((expected + 30) / interval)
    recorder.start([("K", tvprobe.KEYS_COMMAND, tvprobe.keep_key_line)],
                   tvprobe.frames_script(interval, polls, FRAMES_STOP))
    time.sleep(1.0)  # the streams start
    try:
        return action(recorder)
    finally:
        time.sleep(interval * 2 + 0.2)  # the last poll
        tv.shell("touch " + FRAMES_STOP)
        recorder.write("P", "{} after".format(tv.shell(tvprobe.PID_COMMAND).strip() or "none"))
        recorder.stop()


def clock_line(recorder, sample):
    """The clock sample (tvprobe.clock_sample, one per variant) that maps this computer's time to the TV's."""
    if sample:
        recorder.write("S", "{:.6f} {:.6f} {:.4f}".format(*sample))


def measure_idle(tv, path, seconds, sample):
    """seconds with no key: the frames, and the CPU per thread (snapshots at both ends)."""
    marks = {}

    def action(recorder):
        clock_line(recorder, sample)
        tv.noop()
        time.sleep(0.3)
        marks["before"] = tv.snapshot()
        marks["start"] = time.time()
        recorder.write("N", "idle start")
        time.sleep(seconds)
        marks["end"] = time.time()
        recorder.write("N", "idle end")
        marks["after"] = tv.snapshot()
    record(tv, path, action, seconds + 5)
    rec = tvprobe.read_recording(path)
    start, end = to_mono(rec, marks["start"]), to_mono(rec, marks["end"])
    frames = idle_summary(rec.frames, start, end) if start is not None else None
    remote = [key.name for key in rec.keys if not key.sent]
    return {"frames": frames, "cpu": cpu_between(marks["before"], marks["after"]), "remote_keys": remote,
            "pid": (marks["after"] or {}).get("pid")}


def measure_walk(tv, path, gap, sample):
    """Six Down and six Up through JSON-RPC, gap s apart, as tvnight.py's --send-keys does: the frames
    per key and the CPU per thread."""
    marks = {}

    def action(recorder):
        clock_line(recorder, sample)
        marks["before"] = tv.snapshot()
        started = time.time()
        for index, name in enumerate(WALK):
            wait = started + index * gap - time.time()
            if wait > 0:
                time.sleep(wait)
            recorder.write("N", "sent " + name)
            tv.rpc(name)
        time.sleep(tvprobe.CAP_S)
        marks["after"] = tv.snapshot()
    record(tv, path, action, len(WALK) * gap + 5)
    rec = tvprobe.read_recording(path)
    remote = [key.name for key in rec.keys if not key.sent]
    return {"walk": walk_summary(rec), "cpu": cpu_between(marks["before"], marks["after"]), "remote_keys": remote,
            "pid": (marks["after"] or {}).get("pid")}


# ----- the steps --------------------------------------------------------------------------------------

def git(*args):
    done = subprocess.run(["git", "-C", str(REPO)] + list(args), capture_output=True, text=True)
    return done.stdout.strip()


def checkout_facts():
    return {"branch": git("rev-parse", "--abbrev-ref", "HEAD"), "commit": git("rev-parse", "--short", "HEAD"),
            "dirty": bool(git("status", "--porcelain", "--", "addons"))}


def settle(tv, session, kodi_log, evidence, lists, cap):
    """Waits until Inicio is calm for SETTLE_QUIET_S: Home on show with nothing over it, none of its
    lists updating, no service.kodyfin line within SERVICE_RECENT_S, and Kodi's threads other than its
    main loop under CALM_OTHERS % (the whole of Kodi under CALM_PROCESS while the loop is unnamed).
    Returns (seconds, settled)."""
    started = last_noop = time.time()
    calm_since, last = None, tv.snapshot()
    names = ["Container({}).IsUpdating".format(list_id) for list_id in lists] + [
        "Window.IsActive(home)", "System.HasActiveModalDialog", "Window.IsVisible(busydialog)",
        "Window.IsVisible(busydialognocancel)", "Player.HasMedia"]
    while time.time() - started < cap:
        time.sleep(1.0)
        if time.time() - last_noop >= NOOP_EVERY:
            tv.noop()
            last_noop = time.time()
        state = tv.booleans(names)
        if state.get("Player.HasMedia"):
            raise Interrupted("algo se está reproduciendo")
        updating = [list_id for list_id in lists if state.get("Container({}).IsUpdating".format(list_id))]
        snap = tv.snapshot()
        cpu = cpu_between(last, snap)
        last = snap
        main = evidence.main_tid()
        if cpu is None:
            busy = True
        elif main is not None:
            busy = cpu["process"] - (thread_pct(cpu, main) or 0.0) > CALM_OTHERS
        else:
            busy = cpu["process"] > CALM_PROCESS
        calm = (state.get("Window.IsActive(home)") and not state.get("System.HasActiveModalDialog")
                and not state.get("Window.IsVisible(busydialog)") and not state.get("Window.IsVisible(busydialognocancel)")
                and not updating and not busy and not kodi_log.service_busy(time.time()))
        session.log("settle {:5.1f} s: updating {} cpu {} calm {}".format(
            time.time() - started, updating, cpu and cpu["process"], calm))
        if calm:
            calm_since = calm_since or time.time()
            if time.time() - calm_since >= SETTLE_QUIET_S:
                return round(time.time() - started, 1), True
        else:
            calm_since = None
    return round(time.time() - started, 1), False


def off_carousel(tv):
    """While Inicio settles, the focus one row under the carousel: its fades, every 9 s on Ver ficha,
    hold the row preload back (Timers.xml's iniciopreload waits for them)."""
    if tv.labels(["System.CurrentControlId"]).get("System.CurrentControlId") == str(CAROUSEL_BUTTON):
        tv.rpc("Input.Down")


def to_carousel(tv, session):
    """The walk starts on the carousel's Ver ficha, as the user's did: Home's 5091 (Inicio from its
    start, every row at its first title) when the focus is elsewhere. Without picks, from Inicio's own
    first focus."""
    labels = tv.labels(["System.CurrentControlId", "Container({}).NumItems".format(CAROUSEL_LIST)])
    if labels.get("System.CurrentControlId") == str(CAROUSEL_BUTTON):
        return True
    tv.bridge("builtin", "SetFocus({})".format(INICIO_FROM_START))
    time.sleep(2.5)  # the rows' moves back to their first titles end
    now = tv.labels(["System.CurrentControlId"]).get("System.CurrentControlId")
    session.log("focus for the walk: {} (carousel items: {})".format(
        now, labels.get("Container({}).NumItems".format(CAROUSEL_LIST))))
    return now == str(CAROUSEL_BUTTON)


class SkinState(object):
    """What the TV's staging folder and installed skin hold, file by file, so a variant sends only the
    files that differ from it."""

    def __init__(self, base_dir):
        self.base_dir = Path(base_dir)
        self.current = {}  # path in the skin -> md5 of what is installed, where it is not the base's

    def files_for(self, variant_dir, variant):
        """{path: local file} to send for the variant: its own files, and the base's back where the last
        variant changed one this one does not; only those that differ from what is installed."""
        wanted = {path: Path(variant_dir) / SKIN / path for path in variant.files()}
        for path in self.current:
            wanted.setdefault(path, self.base_dir / SKIN / path)
        return {path: local for path, local in wanted.items()
                if md5_file(local) != (self.current.get(path) or md5_file(self.base_dir / SKIN / path))}

    def sent(self, path, local):
        md5 = md5_file(local)
        if md5 == md5_file(self.base_dir / SKIN / path):
            self.current.pop(path, None)
        else:
            self.current[path] = md5


def apply_variant(tv, session, skin, root, variant):
    """The variant's skin files (only those that differ from what is installed) written in place, each
    checked by its md5, else the variant's whole skin installed by the bridge; then the skin reloaded.
    Returns whether it reloaded."""
    files = skin.files_for(root / variant.letter, variant)
    if not files:
        return False
    session.save_state(skin_dirty=True)
    for path, local in sorted(files.items()):
        tv.write_installed(SKIN, path, local)
    wrong = [path for path, local in sorted(files.items()) if tv.installed_md5(SKIN, path) != md5_file(local)]
    if wrong:
        session.log("in place failed for {}: installing the variant's whole skin".format(wrong))
        session.log(tv.install(SKIN, root / variant.letter / SKIN))
        wrong = [path for path, local in sorted(files.items()) if tv.installed_md5(SKIN, path) != md5_file(local)]
        if wrong:
            raise DiagError("the TV does not hold the variant's " + ", ".join(wrong))
    for path, local in files.items():
        skin.sent(path, local)
    session.log(tv.bridge("builtin", "ReloadSkin()"))
    wait_for_home(tv)
    if not skin.current:
        session.save_state(skin_dirty=False)
    return True


def wait_for_home(tv, seconds=30):
    deadline = time.time() + seconds
    while time.time() < deadline:
        time.sleep(1.0)
        try:
            if tv.booleans(["Window.IsActive(home)"]).get("Window.IsActive(home)"):
                return True
        except DiagError:
            continue
    raise DiagError("Inicio did not come back after the skin reload")


def set_quiet(tv, session, kodi_log, value):
    """service.kodyfin's diag_quiet through the bridge, and the service's word that it holds it
    (DIAG_EVERY s at most, at once through its onSettingsChanged)."""
    value = value or "off"
    if session.state().get("quiet") == value:
        return
    started = time.time()
    session.save_state(quiet=value)
    session.log(tv.set_diag_quiet(value))
    wanted = "diagnosis: holding " + diag.describe(diag.parse(value))
    while time.time() - started < 40:
        if kodi_log.since(started, wanted):
            session.log("the service says: " + wanted)
            return
        time.sleep(1.0)
    session.say("  Aviso: el servicio no ha confirmado diag_quiet={} (¿tiene la versión de esta rama?).".format(value))


def name_threads(tv, session, kodi_log, evidence):
    """NAMING_S of Kodi's debug log (debug.showloginfo on, then as it was) and the service's list of
    its threads: the evidence that names Kodi's threads (THREADS)."""
    original = tv.setting("debug.showloginfo")
    session.save_state(debug_original=original)
    started = time.time()
    try:
        if not original:
            tv.set_setting("debug.showloginfo", True)
            session.save_state(debug_changed=True)
        tv.rpc("JSONRPC.NotifyAll", {"sender": SERVICE, "message": "diag.threads"})
        time.sleep(NAMING_S)
    finally:
        if not original:
            tv.set_setting("debug.showloginfo", original)
            session.save_state(debug_changed=False)
    time.sleep(1.0)
    return len(kodi_log.since(started))


def say_cpu(cpu, evidence, pid, count=4):
    rows = label_threads(cpu, evidence, pid)[:count]
    return ", ".join("{} {:.0f} %".format(row["label"].split(" (")[0], row["pct"]) for row in rows)


def measure_variant(tv, session, kodi_log, evidence, args, variant, round_index, reloaded):
    """One variant's settle, idle and two walks: the row of results.tsv."""
    letter = variant.letter
    check_free(tv, session)
    off_carousel(tv)
    settle_s, settled = settle(tv, session, kodi_log, evidence, args.lists, args.settle_max)
    session.say("  Inicio {} tras {:.0f} s.".format("quieto" if settled else "AÚN NO quieto (sigo igualmente)", settle_s))
    check_free(tv, session)
    if not to_carousel(tv, session):
        session.say("  Aviso: el foco no está en el carrusel; el paseo sale de donde esté.")
    sample = tvprobe.clock_sample(tv.adb)
    stem = "{}-r{}".format(letter, round_index + 1)
    idle = measure_idle(tv, session.folder / "recordings" / (stem + "-idle.log"), args.idle, sample)
    main = evidence.main_tid()
    frames = idle["frames"] or {}
    session.say("  Reposo {:.0f} s: {:.1f} fotogramas/s ({} ráfagas), Kodi {} % (bucle principal {}) · {}".format(
        args.idle, frames.get("per_s") or 0, frames.get("bursts"), fmt(idle["cpu"] and idle["cpu"]["process"]),
        fmt(thread_pct(idle["cpu"], main)), say_cpu(idle["cpu"], evidence, idle["pid"])))
    walks = {}
    for kind in ("walk", "warm"):
        check_free(tv, session)
        if kind == "warm":
            to_carousel(tv, session)
            time.sleep(1.5)
        result = measure_walk(tv, session.folder / "recordings" / "{}-{}.log".format(stem, kind), args.gap, sample)
        walks[kind] = result
        walk = result["walk"]
        session.say("  {}: {} huecos > 50 ms (máx. {} ms), {} ms entre fotogramas (~{} fps), Kodi {} % "
                    "(bucle principal {}) · {}".format(
                        "Paseo" if kind == "walk" else "Repetido", walk["over50"], fmt(walk["longest_ms"]),
                        fmt(walk["median_ms"]), fmt(walk["fps"]), fmt(result["cpu"] and result["cpu"]["process"]),
                        fmt(thread_pct(result["cpu"], main)), say_cpu(result["cpu"], evidence, result["pid"])))
    remote = idle["remote_keys"] + walks["walk"]["remote_keys"] + walks["warm"]["remote_keys"]
    if remote:
        session.say("  OJO: se pulsó el mando durante la medida ({}): esta fila no vale.".format(", ".join(remote[:4])))
    row = {"variant": letter, "round": round_index + 1, "reloaded": reloaded, "settled": settled, "settle_s": settle_s,
           "main_tid": main, "remote_keys": len(remote),
           "idle": dict(frames, cpu=cpu_pct(idle["cpu"]), main=thread_pct(idle["cpu"], main),
                        transient=idle["cpu"] and idle["cpu"]["transient"],
                        threads=compact_threads(idle["cpu"], evidence, idle["pid"])),
           }
    for kind, result in walks.items():
        walk = result["walk"]
        row[kind] = {key: walk[key] for key in ("over50", "over", "longest_ms", "median_ms", "fps", "frames",
                                                 "first_p50_ms", "first_p95_ms", "per_key")}
        row[kind].update(cpu=cpu_pct(result["cpu"]), main=thread_pct(result["cpu"], main),
                         transient=result["cpu"] and result["cpu"]["transient"],
                         threads=compact_threads(result["cpu"], evidence, result["pid"]))
    session.result(row)
    session.say(one_line(row))
    return row


def cpu_pct(cpu):
    return cpu["process"] if cpu else None


def compact_threads(cpu, evidence, pid, count=8):
    return [{"tid": row["tid"], "comm": row["comm"], "pct": row["pct"], "label": row["label"], "why": row["why"]}
            for row in label_threads(cpu, evidence, pid)[:count]]


def fmt(value, digits=0):
    if value is None:
        return "-"
    return ("{:." + str(digits) + "f}").format(value).replace(".", ",")


def signed(value, digits=0):
    return ("+" if value > 0 else "") + fmt(value, digits)


def one_line(row):
    """A variant's round in one Spanish line."""
    idle, walk, warm = row.get("idle") or {}, row.get("walk") or {}, row.get("warm") or {}
    return ("{} r{} · reposo {} fps, Kodi {} % (principal {}) · paseo {} huecos (máx. {} ms, {} ms) · repetido {} "
            "huecos (máx. {} ms, {} ms) · Kodi en el paseo {} % (principal {}){}").format(
        row["variant"], row["round"], fmt(idle.get("per_s"), 1), fmt(idle.get("cpu")), fmt(idle.get("main")),
        walk.get("over50", "-"), fmt(walk.get("longest_ms")), fmt(walk.get("median_ms")), warm.get("over50", "-"),
        fmt(warm.get("longest_ms")), fmt(warm.get("median_ms")), fmt(walk.get("cpu")), fmt(walk.get("main")),
        "" if row.get("settled") else " · sin asentar")


# ----- the summary ------------------------------------------------------------------------------------

def mean(values):
    values = [value for value in values if value is not None]
    return round(sum(values) / len(values), 1) if values else None


def summarise(rows):
    """Per variant, the mean of its rounds (rows with the remote pressed left out): the walks' gaps
    over 50 ms, the longest, the median interval, the idle frames a second, Kodi's and its main loop's
    CPU idle and walking; and each against A."""
    by_variant = collections.OrderedDict()
    for row in rows:
        if not row.get("remote_keys"):
            by_variant.setdefault(row["variant"], []).append(row)
    table = collections.OrderedDict()
    for letter in CANONICAL:
        found = by_variant.get(letter)
        if not found:
            continue

        def pick(kind, key):
            return mean([(row.get(kind) or {}).get(key) for row in found])
        table[letter] = {
            "rounds": len(found),
            "gaps": mean([(row["walk"]["over50"] + row["warm"]["over50"]) / 2.0 for row in found]),
            "longest": mean([max(row["walk"]["longest_ms"] or 0, row["warm"]["longest_ms"] or 0) for row in found]),
            "median": mean([mean([row["walk"]["median_ms"], row["warm"]["median_ms"]]) for row in found]),
            "idle_fps": pick("idle", "per_s"), "idle_cpu": pick("idle", "cpu"), "idle_main": pick("idle", "main"),
            "walk_cpu": mean([mean([row["walk"]["cpu"], row["warm"]["cpu"]]) for row in found]),
            "walk_main": mean([mean([row["walk"]["main"], row["warm"]["main"]]) for row in found]),
        }
    return table


def summary_lines(table):
    lines = ["Variante  rondas  huecos/paseo  máx. ms  ms entre fotogramas  reposo fps  CPU reposo (principal)  "
             "CPU paseo (principal)"]
    base = table.get("A")
    for letter, values in table.items():
        delta = ""
        if base and letter != "A" and base["gaps"] is not None and values["gaps"] is not None:
            delta = "  ({} huecos, {} pts de CPU en reposo frente a A)".format(
                signed(values["gaps"] - base["gaps"], 1), signed((values["idle_cpu"] or 0) - (base["idle_cpu"] or 0)))
        lines.append("{:9} {:6} {:13} {:8} {:20} {:11} {:>8} ({:>4})       {:>8} ({:>4}){}".format(
            letter, values["rounds"], fmt(values["gaps"], 1), fmt(values["longest"]), fmt(values["median"], 1),
            fmt(values["idle_fps"], 1), fmt(values["idle_cpu"]), fmt(values["idle_main"]), fmt(values["walk_cpu"]),
            fmt(values["walk_main"]), delta))
    return lines


def thread_lines(rows, count=10):
    """The threads that took most, over every measurement: tid, name, label, mean % idle and walking."""
    idle, walking, names = collections.defaultdict(list), collections.defaultdict(list), {}
    for row in rows:
        for entry in (row.get("idle") or {}).get("threads") or []:
            idle[entry["tid"]].append(entry["pct"])
            names[entry["tid"]] = (entry["comm"], entry["label"], entry["why"])
        for kind in ("walk", "warm"):
            for entry in (row.get(kind) or {}).get("threads") or []:
                walking[entry["tid"]].append(entry["pct"])
                names[entry["tid"]] = (entry["comm"], entry["label"], entry["why"])
    ranked = sorted(names, key=lambda tid: -(mean(walking.get(tid, [])) or 0) - (mean(idle.get(tid, [])) or 0))
    lines = []
    for tid in ranked[:count]:
        comm, label, why = names[tid]
        lines.append("  tid {:6} «{}» = {} [{}]: reposo {} %, paseo {} %".format(
            tid, comm, label, why, fmt(mean(idle.get(tid, []))), fmt(mean(walking.get(tid, [])))))
    return lines


def report(folder, out=print):
    path = Path(folder) / "results.jsonl"
    if not path.exists():
        out("No hay resultados en {}.".format(folder))
        return 1
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    out("Resultados de {} ({} medidas):".format(Path(folder).name, len(rows)))
    for row in rows:
        out("  " + one_line(row))
    out("")
    for line in summary_lines(summarise(rows)):
        out(line)
    out("")
    out("Los hilos que más gastan (media de todas las medidas):")
    for line in thread_lines(rows):
        out(line)
    return 0


# ----- plan, run, restore ---------------------------------------------------------------------------

def describe_plan(args, manifests, orders, out):
    for letter in CANONICAL:
        if letter not in manifests:
            continue
        manifest, variant = manifests[letter], VARIANTS[letter]
        files = ", ".join(manifest["files"]) or "ningún archivo del skin"
        out("  {}: {}".format(letter, variant.what))
        out("     cambia: {}; diag_quiet={}{}".format(
            files, variant.quiet, "; lint: " + manifest["lint"] if manifest.get("lint") else ""))
    for index, order in enumerate(orders):
        out("Ronda {}: {}".format(index + 1, " ".join(order)))
    out("Por variante: instala sus archivos del skin y recarga (si cambia), espera a que Inicio se asiente "
        "(máx. {:.0f} s), {:.0f} s de reposo, paseo de 6 abajo y 6 arriba cada {} s, y otro paseo igual.".format(
            args.settle_max, args.idle, fmt(args.gap, 1)))
    out("Tiempo total estimado: unos {:.0f} min (la espera a que Inicio se asiente manda: termina antes si "
        "Inicio se calma antes).".format(estimate(orders, args.idle, args.gap) / 60.0))


def restore(tv, session, root, full=False):
    """main's skin (only the files a variant changed, or whole), diag_quiet off and debug logging as it
    was, then the skin reloaded. True when all of it went back."""
    state = session.state()
    ok = True
    if state.get("skin_dirty") or full:
        session.say("Devuelvo el skin de main{}…".format(" entero" if full else ""))
        base = Path(root) / "base" / SKIN
        touched = sorted(set(file for letter in CANONICAL for file in VARIANTS[letter].files()))
        try:
            if full:
                session.log(tv.install(SKIN, base))
            else:
                for path in touched:
                    if tv.installed_md5(SKIN, path) != md5_file(base / path):
                        tv.write_installed(SKIN, path, base / path)
            wrong = [path for path in touched if tv.installed_md5(SKIN, path) != md5_file(base / path)]
            if wrong and not full:
                session.log("in place failed for {}: installing main's whole skin".format(wrong))
                session.log(tv.install(SKIN, base))
                wrong = [path for path in touched if tv.installed_md5(SKIN, path) != md5_file(base / path)]
            if wrong:
                raise DiagError("still the variant's: " + ", ".join(wrong))
            session.log(tv.bridge("builtin", "ReloadSkin()"))
            session.save_state(skin_dirty=False)
        except DiagError as error:
            ok = False
            session.say("  No pude devolver el skin: {}".format(error))
    if state.get("quiet") not in (None, "off"):
        try:
            session.log(tv.set_diag_quiet("off"))
            session.save_state(quiet="off")
        except DiagError as error:
            ok = False
            session.say("  No pude quitar diag_quiet: {}".format(error))
    if state.get("debug_changed"):
        try:
            tv.set_setting("debug.showloginfo", state.get("debug_original", False))
            session.save_state(debug_changed=False)
        except DiagError as error:
            ok = False
            session.say("  No pude devolver el registro de depuración: {}".format(error))
    session.say("Todo devuelto: el skin de main, diag_quiet apagado, el registro como estaba." if ok else
                "Falta devolver algo: con Kodi delante, python tools/fpsdiag.py restore --yes")
    return ok


def run(args, out=print):
    facts = checkout_facts()
    root = diag_root()
    if inside(root, REPO):
        raise SystemExit("FPSDIAG_ROOT no puede estar dentro del repo.")
    letters = chosen_letters(args.only)
    orders = round_orders(letters, args.rounds)
    out("Repo: {} en {}{}.".format(facts["branch"], facts["commit"], ", con cambios sin confirmar en addons/"
                                   if facts["dirty"] else ""))
    if (facts["dirty"] or facts["branch"] not in ("main", "agent/fps")) and not args.any_branch:
        out("Las variantes salen de main (o de agent/fps) sin cambios: cambia de rama o usa --any-branch.")
        return 1
    variants_root = root / "variants"
    out("Construyo las variantes en {} …".format(variants_root))
    manifests = build_variants(REPO / "addons", variants_root, letters)
    describe_plan(args, manifests, orders, out)
    bad = [letter for letter, manifest in manifests.items() if manifest.get("lint") and " 0 problems" not in manifest["lint"]]
    if bad:
        out("El lint del skin falla en: {}. Paro.".format(", ".join(bad)))
        return 1
    if not args.yes:
        out("Modo prueba (sin --yes): no he tocado la tele. Con --yes, y el permiso de casa:")
        out("  (prueba) python tools/dev.py push <los de " + ", ".join(BASE_ADDONS) + " que difieran>  (main, para empezar)")
        out("  (prueba) por variante: sus archivos del skin reescritos en su sitio (adb), ReloadSkin(); "
            "puente: setting {} {} <valor>".format(SERVICE, diag.SETTING))
        out("  (prueba) debug.showloginfo 10 s para nombrar los hilos, y vuelta a como estaba")
        out("  (prueba) al final: el skin de main, diag_quiet=off, el registro como estaba")
        return 0
    args.lists = inicio_lists(read_text(variants_root / "base" / SKIN / "1080i" / "Rows.xml"))
    session = Session(root / datetime.datetime.now().strftime(RUN_FORMAT), out)
    session.log("=== fpsdiag {} on {} {}".format(" ".join(sys.argv[1:]), facts["branch"], facts["commit"]))
    session.save_state(root=str(root), skin_dirty=False, quiet=None, debug_changed=False, started=time.time(),
                       commit=facts["commit"], branch=facts["branch"])
    session.say("Carpeta de la diagnosis: {}".format(session.folder))
    tv = Tv(session)
    evidence = Evidence()
    kodi_log = KodiLog(tv.adb, session.folder / "kodi-log.txt", evidence, session)
    rows = []
    try:
        check_free(tv, session)
        about = tv.labels(["System.BuildVersion", "System.ScreenResolution", "System.FPS"])
        session.say("Kodi {} · pantalla {}.".format(about.get("System.BuildVersion"), about.get("System.ScreenResolution")))
        try:
            session.log("videoscreen.limitguisize: {}".format(tv.setting("videoscreen.limitguisize")))
        except DiagError:
            pass
        before = tv.diag_quiet()
        if before not in ("", "off"):
            session.say("Aviso: diag_quiet estaba en «{}»; lo apago.".format(before))
        kodi_log.start()
        pushed = []
        for addon_id in BASE_ADDONS:
            folder = variants_root / "base" / addon_id
            if tv.installed_md5s(addon_id) != local_md5s(folder):
                if addon_id == SKIN:
                    session.save_state(skin_dirty=True)
                session.log(tv.install(addon_id, folder))
                pushed.append(addon_id)
        session.say("Main en la tele: {}.".format("instalado " + ", ".join(pushed) if pushed else "ya estaba"))
        session.save_state(skin_dirty=False, quiet=before or "off")
        session.log(tv.bridge("builtin", "ReloadSkin()"))  # its log names Kodi's main loop; Inicio starts afresh
        wait_for_home(tv, 60)
        skin = SkinState(variants_root / "base")
        set_quiet(tv, session, kodi_log, "off")
        off_carousel(tv)
        settle_s, settled = settle(tv, session, kodi_log, evidence, args.lists, args.settle_max)
        session.say("Main instalado; Inicio {} tras {:.0f} s.".format("quieto" if settled else "sin asentar", settle_s))
        if not args.no_naming:
            session.say("Nombro los hilos: {:.0f} s de registro de depuración y la lista del servicio…".format(NAMING_S))
            count = name_threads(tv, session, kodi_log, evidence)
            session.log("naming: {} log lines".format(count))
        threads_report(tv, session, evidence)
        previous = ("base",)
        for round_index, order in enumerate(orders):
            for letter in order:
                variant = VARIANTS[letter]
                check_free(tv, session)
                session.say("Variante {} (ronda {}/{}): {}".format(letter, round_index + 1, len(orders), variant.what))
                reloaded = apply_variant(tv, session, skin, variants_root, variant)
                set_quiet(tv, session, kodi_log, variant.quiet)
                rows.append(measure_variant(tv, session, kodi_log, evidence, args, variant, round_index, reloaded))
                previous = skin_of(letter)
        session.log("last skin: {}".format(previous))
        threads_report(tv, session, evidence)
    except Interrupted as error:
        session.say("Paro: {}. Devuelvo lo cambiado.".format(error))
    except DiagError as error:
        session.say("Paro por un fallo: {}. Devuelvo lo cambiado.".format(error))
    except KeyboardInterrupt:
        session.say("Parado a mano. Devuelvo lo cambiado.")
    finally:
        try:
            if tv.in_front() == KODI:
                restore(tv, session, variants_root)
            else:
                session.say("Kodi no está delante: no puedo devolver nada ahora. Con Kodi delante: "
                            "python tools/fpsdiag.py restore --yes")
        except DiagError as error:
            session.say("No pude devolver lo cambiado ({}): python tools/fpsdiag.py restore --yes".format(error))
        kodi_log.stop()
    session.say("")
    report(session.folder, out=session.say)
    return 0


def threads_report(tv, session, evidence):
    """threads.json: each thread of Kodi now, its name and what names it; Spanish lines for the
    unnamed ones (Thread-N) and the main loop."""
    snap = tv.snapshot()
    if not snap:
        return
    rows = []
    for tid, stat in sorted(snap["threads"].items()):
        label, why = evidence.label(tid, stat["comm"], snap["pid"])
        rows.append({"tid": tid, "comm": stat["comm"], "label": label, "why": why, "ticks": stat["ticks"]})
    (session.folder / "threads.json").write_text(json.dumps(
        {"pid": snap["pid"], "main_tid": evidence.main_tid(), "service": {str(k): v for k, v in evidence.service.items()},
         "threads": rows}, indent=1, ensure_ascii=False), encoding="utf-8")
    main = evidence.main_tid()
    if main is not None and main in snap["threads"]:
        session.say("Bucle principal de Kodi (interfaz y dibujo): tid {}, que Android llama «{}».".format(
            main, snap["threads"][main]["comm"]))
    for row in rows:
        if UNNAMED.match(row["comm"]):
            session.say("  «{}» (tid {}) = {} [{}]".format(row["comm"], row["tid"], row["label"], row["why"]))


def cmd_restore(args, out=print):
    root = diag_root()
    folder = Path(args.run) if args.run else newest_run(root)
    if not folder or not folder.exists():
        out("No hay ninguna diagnosis en {}.".format(root))
        return 1
    session = Session(folder, out)
    state = session.state()
    out("Diagnosis {}: skin cambiado {}, diag_quiet {}, registro de depuración cambiado {}.".format(
        folder.name, state.get("skin_dirty"), state.get("quiet"), state.get("debug_changed")))
    if not args.yes:
        out("(prueba) con --yes: el skin de main entero, diag_quiet=off, el registro como estaba.")
        return 0
    if not (Path(state.get("root") or root) / "variants" / "base" / SKIN).exists():
        out("Falta la copia de main en {}: python tools/fpsdiag.py (sin --yes) la construye.".format(root))
        return 1
    tv = Tv(session)
    if tv.in_front() != KODI:
        out("Kodi no está delante: python tools/dev.py front, si nadie usa la tele.")
        return 1
    session.save_state(quiet=state.get("quiet") or "unknown")
    return 0 if restore(tv, session, Path(state.get("root") or root) / "variants", full=True) else 1


# ----- the PC's Kodi ------------------------------------------------------------------------------------

def acquire_lock(lock, out, wait_s=600):
    """The PC Kodi's lock (CLAUDE.md): a folder made at once, its owner file naming this tool. One older
    than 20 minutes is taken over."""
    lock = Path(lock)
    deadline = time.time() + wait_s
    while True:
        try:
            lock.mkdir()
            (lock / "owner").write_text("fps {}\n".format(time.strftime("%Y-%m-%d %H:%M:%S")), encoding="utf-8")
            return lock
        except FileExistsError:
            owner = lock / "owner"
            age = time.time() - (owner.stat().st_mtime if owner.exists() else lock.stat().st_mtime)
            if age > 20 * 60:
                out("El candado del PC lleva {:.0f} min sin renovarse: lo tomo.".format(age / 60))
                shutil.rmtree(lock, ignore_errors=True)
                continue
            if time.time() > deadline:
                raise SystemExit("El Kodi del PC está ocupado (candado de {}).".format(
                    owner.read_text(encoding="utf-8").strip() if owner.exists() else "?"))
            time.sleep(15)


def main_addons(folder):
    """main's add-ons (git archive of main) into folder, for the PC's Kodi afterwards."""
    import io
    import tarfile
    data = subprocess.run(["git", "-C", str(REPO), "archive", "--format=tar", "main", "addons"], capture_output=True,
                          check=True).stdout
    shutil.rmtree(folder, ignore_errors=True)
    with tarfile.open(fileobj=io.BytesIO(data)) as archive:
        archive.extractall(folder)
    return Path(folder) / "addons"


def pc_check(args, out=print):
    """The PC's Kodi: the six add-ons from this checkout, then each variant's skin files and a reload,
    Kodi's log read for errors, the variant's own sign (its timers off, the apps row empty...), the
    service's switches answering; then main's six back. Under the PC's lock."""
    if not args.lock:
        out("pc necesita --lock <carpeta del candado> (CLAUDE.md: el Kodi del PC se comparte).")
        return 1
    root = diag_root()
    letters = chosen_letters(args.only)
    manifests = build_variants(REPO / "addons", root / "variants", letters)
    out("Variantes construidas: " + ", ".join("{} ({})".format(k, m.get("lint", "sin cambios")) for k, m in manifests.items()))
    if not args.yes:
        out("(prueba) con --yes: el candado, los seis add-ons, cada variante recargada en el Kodi del PC, y main de vuelta.")
        return 0
    import dev
    dev.TARGET = dev.Pc()
    lock = acquire_lock(args.lock, out)
    failures = []
    try:
        dev.wait_for_rpc(30)
        base = root / "variants" / "base"
        for addon_id in PC_ADDONS:
            out(dev.TARGET.install(addon_id, base / addon_id))
        installed = dev.TARGET.home / "addons" / SKIN
        dev.bridge("builtin", "ReloadSkin()")
        time.sleep(4)
        log_path = dev.TARGET.home / "kodi.log"
        for letter in letters:
            variant = VARIANTS[letter]
            (lock / "owner").write_text("fps {}\n".format(time.strftime("%Y-%m-%d %H:%M:%S")), encoding="utf-8")
            for path in sorted(set(file for other in CANONICAL for file in VARIANTS[other].files())):
                source = root / "variants" / letter / SKIN / path if path in variant.files() else base / SKIN / path
                shutil.copyfile(source, installed / path)
            mark = log_size(log_path)
            dev.bridge("builtin", "ReloadSkin()")
            dev.bridge("setting", SERVICE, diag.SETTING, variant.quiet or "off")
            time.sleep(6)
            problems = pc_problems(log_path, mark)
            signs = pc_signs(dev, variant)
            dev.rpc("JSONRPC.NotifyAll", {"sender": SERVICE, "message": "diag.threads"})
            time.sleep(2)
            service = [line for line in log_tail(log_path, mark) if "kodyfin-service: diagnosis" in line]
            out("{}: {} · {} · servicio: {}".format(letter, "sin errores del skin" if not problems else
                                                     "ERRORES: " + " | ".join(problems[:3]), signs,
                                                     " / ".join(line.split("kodyfin-service: ", 1)[1][:90]
                                                                for line in service[-2:]) or "nada"))
            if problems:
                failures.append(letter)
    finally:
        try:
            base = root / "variants" / "base"
            for path in sorted(set(file for letter in CANONICAL for file in VARIANTS[letter].files())):
                shutil.copyfile(base / SKIN / path, dev.TARGET.home / "addons" / SKIN / path)
            dev.bridge("setting", SERVICE, diag.SETTING, "off")
            main_dir = main_addons(diag_root() / "main-addons")
            for addon_id in PC_ADDONS:
                out(dev.TARGET.install(addon_id, main_dir / addon_id))
            dev.bridge("builtin", "ReloadSkin()")
            out("El Kodi del PC tiene otra vez los add-ons de main.")
        finally:
            shutil.rmtree(lock, ignore_errors=True)
    return 1 if failures else 0


def log_size(path):
    return Path(path).stat().st_size if Path(path).exists() else 0


def log_tail(path, start):
    with open(path, "rb") as handle:
        handle.seek(start)
        return handle.read().decode("utf-8", "replace").splitlines()


def pc_problems(path, start):
    """Kodi's skin errors since start: what lint_skin.py cannot see (an include Kodi refuses...)."""
    found = []
    for line in log_tail(path, start):
        parsed = parse_kodi_line(line)
        if parsed and parsed[1] in ("error", "fatal") and re.search(r"skin|include|xml|control|texture|font|window|GUI",
                                                                       parsed[2], re.I):
            found.append(tvprobe.scrub(parsed[2])[:160])
    return found


def pc_signs(dev, variant):
    """What shows the variant is in place, read from Kodi."""
    checks = {"B": ["Skin.TimerIsRunning(iniciopreload)", "Skin.TimerIsRunning(inicionear)"],
              "C": ["Integer.IsGreater(Container(5020).NumItems,0)"],
              "F": ["Skin.TimerIsRunning(carousel)"]}.get(variant.letter, ["Window.IsActive(home)"])
    found = dev.rpc("XBMC.GetInfoBooleans", {"booleans": checks})
    return ", ".join("{}={}".format(name, found.get(name)) for name in checks)


# ----- command line -----------------------------------------------------------------------------------

def build_parser():
    parser = argparse.ArgumentParser(prog="fpsdiag.py", description=__doc__.split("\n\n")[0],
                                     epilog=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("command", nargs="?", default="run", choices=("run", "restore", "report", "pc", "build"))
    parser.add_argument("run", nargs="?", help="report/restore: the run's folder (the newest by default)")
    parser.add_argument("--yes", action="store_true", help="act on the TV (without it, only show the plan)")
    parser.add_argument("--rounds", type=int, default=2)
    parser.add_argument("--only", type=lambda text: text.replace(",", "").upper(), default=None)
    parser.add_argument("--idle", type=float, default=IDLE_S)
    parser.add_argument("--gap", type=float, default=GAP_S)
    parser.add_argument("--settle-max", type=float, default=SETTLE_MAX_S)
    parser.add_argument("--no-naming", action="store_true")
    parser.add_argument("--any-branch", action="store_true")
    parser.add_argument("--lock", help="pc: the PC Kodi's lock folder")
    return parser


def main(argv=None, out=print):
    args = build_parser().parse_args(argv)
    if args.command == "report":
        folder = Path(args.run) if args.run else newest_run(diag_root())
        return report(folder, out) if folder else 1
    if args.command == "restore":
        return cmd_restore(args, out)
    if args.command == "pc":
        return pc_check(args, out)
    if args.command == "build":
        manifests = build_variants(REPO / "addons", diag_root() / "variants")
        describe_plan(args, manifests, round_orders(chosen_letters(args.only), args.rounds), out)
        return 0
    return run(args, out)


if __name__ == "__main__":
    sys.exit(main())
