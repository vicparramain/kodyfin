"""Kodyfin's Mi lista into Vesper, before Kodi stops being used: python tools/vesper_import.py [--yes]

Kodyfin keeps in its plugin's profile on the TV (Kodi's addon_data/plugin.video.kodyfin) what Jellyfin
cannot: mylist.json (when each favourite was saved: Mi lista's order), elsewhere.json (Mi lista's titles the
server lacks, which exist only there), ratings.json (what it rated, No me gusta included), dismissed.json
(the services' titles put aside) and approw.json (Inicio's Aplicaciones as the household arranged them);
and in its service's profile (addon_data/service.kodyfin) playlog.jsonl, each play of the server's titles
from December 2026 (kodyfin.playlog). Vesper (com.vesper.tv) takes them through its dev provider
(services/KodyfinImport.kt): the first two join Mi lista, ratings.json and dismissed.json wait under its
files for the stores that come later, approw.json waits there as it came for Vesper's apps row, which takes
it over, and the plays from 1 December 2026 on join Tu resumen's play log (once each).

Without --yes it only reads: adb copies the six files from the TV, unseen by whoever watches it, into
%LOCALAPPDATA%\\kodyfin-tv-backups\\<date>_<time>_mylist (never the repo), and it prints what they hold,
counted by Kodyfin's own readers, and the commands --yes would run. With --yes it copies them again and
writes each into Vesper (adb shell content write content://com.vesper.tv.dev/import/<name>, the file on
stdin), then reads back what Vesper holds (content call --method imports). Taking the same files twice
changes nothing. It prints counts only, never a title; the TV's address (.env's TV_ADB_ADDRESS) is never
printed, and the log (tvnight.log in that folder) names it $TV.

  python tools/vesper_import.py         read only: the files, their counts
  python tools/vesper_import.py --yes   the same, then into Vesper (installed and started once before:
                                        native/tools/tvspike.py install --yes)
"""

import argparse
import datetime
import json
import re
import shlex
import subprocess
import sys
from pathlib import Path

TOOLS = Path(__file__).resolve().parent
REPO = TOOLS.parent
sys.path.insert(0, str(TOOLS))
sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
import devenv  # noqa: E402  (prints UTF-8; .env)
import tvnight  # noqa: E402  (the backups' folder, the masked log, adb)
from kodyfin import apps, dismissed, elsewhere, mylist, playlog, ratings  # noqa: E402  (Kodyfin's own readers)

PROFILE = "/sdcard/Android/data/org.xbmc.kodi/files/.kodi/userdata/addon_data/plugin.video.kodyfin"
# The play log is the service's, in its own profile
SERVICE_PROFILE = "/sdcard/Android/data/org.xbmc.kodi/files/.kodi/userdata/addon_data/service.kodyfin"
FILES = (mylist.FILENAME, elsewhere.FILENAME, ratings.FILENAME, dismissed.FILENAME, apps.FILENAME, playlog.FILENAME)
# Vesper takes Kodyfin's plays from this day on (ResumenKeeper.KODYFIN_FROM), in the TV's time
PLAYS_FROM = datetime.datetime(2026, 12, 1)
APP = "com.vesper.tv"
DEV_URI = "content://com.vesper.tv.dev"
FOLDER_FORMAT = "%Y-%m-%d_%H%M"
SUFFIX = "_mylist"
WRITE_TIMEOUT = 60


# ----- pure ----------------------------------------------------------------------------------------------

def folder_name(now):
    """The run's folder under the backups: <date>_<time>_mylist, which tvnight never takes for a session."""
    return now.strftime(FOLDER_FORMAT) + SUFFIX


def free_folder(root, now):
    """folder_name(now), or with -2, -3... when a run of the same minute has it."""
    base = folder_name(now)
    name, number = base, 2
    while (Path(root) / name).exists():
        name = "{}-{}".format(base, number)
        number += 1
    return name


def stem(name):
    """The file's name without .json: how Vesper's counts call it (mylist_result)."""
    return name.rsplit(".", 1)[0]


def source(name):
    """Where Kodyfin keeps the file on the TV."""
    return (SERVICE_PROFILE if name == playlog.FILENAME else PROFILE) + "/" + name


def plays_valid(data):
    """The play log, one JSON object a line: empty, or with at least one line Kodyfin's reader takes (as
    Vesper's PlayLogFile.count, which refuses a file none of whose lines is a play)."""
    try:
        lines = [line for line in data.decode("utf-8").splitlines() if line.strip()]
    except ValueError:
        return False
    for line in lines:
        try:
            if playlog.valid(json.loads(line)):
                return True
        except ValueError:
            continue
    return not lines


def valid(name, data):
    """Whether data (bytes) is in the shape Kodyfin writes `name` in, as Vesper checks before it takes it."""
    if name == playlog.FILENAME:
        return plays_valid(data)
    try:
        parsed = json.loads(data.decode("utf-8"))
    except ValueError:
        return False
    if not isinstance(parsed, dict):
        return False
    if name == elsewhere.FILENAME:
        return isinstance(parsed.get("titles"), list)
    if name == dismissed.FILENAME:
        return isinstance(parsed.get("titles"), dict)
    if name == apps.FILENAME:
        version = parsed.get("version")
        return isinstance(version, (int, float)) and not isinstance(version, bool) and version == apps.VERSION
    return True


def counts(folder):
    """What Kodyfin's files in folder hold, read by Kodyfin's own readers: {name: {count: n}}, for those there."""
    folder = Path(folder)
    found = {}
    path = folder / mylist.FILENAME
    if path.exists():
        records = mylist.load(str(path))
        found[mylist.FILENAME] = {"favourites": len(records), "dated": sum(1 for when in records.values() if when)}
    path = folder / elsewhere.FILENAME
    if path.exists():
        titles = elsewhere.load(str(path))
        found[elsewhere.FILENAME] = {"titles": len(titles),
                                     "movies": sum(1 for entry in titles if entry.get("kind") == "Movie"),
                                     "series": sum(1 for entry in titles if entry.get("kind") == "Series")}
    path = folder / ratings.FILENAME
    if path.exists():
        records = ratings.load(str(path))
        found[ratings.FILENAME] = dict({"ratings": len(records)},
                                       **{choice: sum(1 for value in records.values() if value.get("r") == choice)
                                          for choice in ratings.CHOICES})
    path = folder / dismissed.FILENAME
    if path.exists():
        titles = dismissed.load(str(path))
        found[dismissed.FILENAME] = {"titles": len(titles),
                                     "no": sum(1 for value in titles.values() if value.get("why") == dismissed.NOT_FOR_ME),
                                     "seen": sum(1 for value in titles.values() if value.get("why") == dismissed.SEEN)}
    path = folder / apps.FILENAME
    if path.exists():
        state = apps.load(str(path))
        found[apps.FILENAME] = {"apps": len(state["order"]), "removed": len(state["removed"])}
    path = folder / playlog.FILENAME
    if path.exists():
        plays = playlog.read(str(path))
        taken = [entry for entry in plays if entry["start"] >= PLAYS_FROM.timestamp()]
        found[playlog.FILENAME] = {"plays": len(plays), "taken": len(taken),
                                   "hours": int(round(sum(entry["minutes"] for entry in taken) / 60.0))}
    return found


def count_lines(found, unread=None):
    """counts() in Spanish, one line a file; one the TV lacks, or adb could not read (unread: {name: why}),
    said so."""
    lines = []
    for name in FILES:
        held = found.get(name)
        if held is None and (unread or {}).get(name):
            lines.append("{}: adb no pudo leerlo ({}).".format(name, unread[name]))
        elif held is None:
            lines.append("{}: no está en la tele (Kodyfin no llegó a escribirlo).".format(name))
        elif name == mylist.FILENAME:
            lines.append("Mi lista ({}): {} favoritos anotados, {} con la fecha en que se guardaron.".format(
                name, held["favourites"], held["dated"]))
        elif name == elsewhere.FILENAME:
            lines.append("Títulos que Jellyfin no tiene ({}): {} ({} películas, {} series).".format(
                name, held["titles"], held["movies"], held["series"]))
        elif name == ratings.FILENAME:
            lines.append("Valoraciones ({}): {} ({} no me gusta, {} me gusta, {} me encanta).".format(
                name, held["ratings"], held["down"], held["up"], held["love"]))
        elif name == dismissed.FILENAME:
            lines.append("Descartados ({}): {} ({} no me interesa, {} ya vistos).".format(
                name, held["titles"], held["no"], held["seen"]))
        elif name == playlog.FILENAME:
            lines.append("Reproducciones ({}): {} anotadas, {} desde el 1 de diciembre ({} h), las que toma Tu "
                         "resumen.".format(name, held["plays"], held["taken"], held["hours"]))
        else:
            lines.append("Aplicaciones de Inicio ({}): {} apps en su orden, {} quitadas de Inicio.".format(
                name, held["apps"], held["removed"]))
    return lines


def parse_bundle(text):
    """`content call` prints Result: Bundle[{key=value, ...}] -> {key: value} (strings), as tvspike.py reads it."""
    match = re.search(r"Bundle\[\{(.*)\}\]", text or "")
    if not match:
        return {}
    found = {}
    for part in re.split(r",\s*(?=[A-Za-z_]+=)", match.group(1)):
        key, _, value = part.partition("=")
        found[key.strip()] = value.strip()
    return found


def number(bundle, key):
    try:
        return int(bundle.get(key, "0"))
    except ValueError:
        return 0


def outcome_lines(sent, before, after):
    """What Vesper says of each file sent, from its counts before and after (content call --method imports):
    (lines, every file taken or already there)."""
    lines, ok = [], True
    for name in sent:
        key = stem(name)
        result = after.get(key + "_result", "none")
        entries, added = number(after, key + "_entries"), number(after, key + "_added")
        if number(after, key + "_at") <= number(before, key + "_at"):
            lines.append("  {}: no llegó a Vesper (mira logcat -s Vesper).".format(name))
            ok = False
        elif result == "taken" and name == mylist.FILENAME:
            lines.append("  {}: tomado, {} favoritos, {} fechas nuevas.".format(name, entries, added))
        elif result == "taken" and name == elsewhere.FILENAME:
            lines.append("  {}: tomado, {} títulos, {} nuevos en Mi lista.".format(name, entries, added))
        elif result == "taken" and name == playlog.FILENAME:
            lines.append("  {}: tomado, {} reproducciones, {} nuevas en Tu resumen.".format(name, entries, added))
        elif result == "taken" and name == apps.FILENAME:
            lines.append("  {}: guardado tal cual, {} apps en su orden: la fila de Aplicaciones de Vesper lo "
                         "adopta.".format(name, entries))
        elif result == "taken":
            lines.append("  {}: guardado tal cual para después, {} entradas.".format(name, entries))
        elif result == "unchanged":
            lines.append("  {}: sin cambios, ya se había importado ({} entradas).".format(name, entries))
        else:
            lines.append("  {}: RECHAZADO (incompleto o no es de Kodyfin; mira logcat -s Vesper).".format(name))
            ok = False
    lines.append("En Vesper ahora: {} favoritos con fecha; {} títulos de fuera en Mi lista ({} de Kodyfin); "
                 "{} valoraciones y {} descartados guardados para después; {} reproducciones en Tu resumen; "
                 "Aplicaciones de Kodyfin: {} apps en su orden, {} quitadas.".format(
                     number(after, "dates"), number(after, "saved"), number(after, "saved_kodyfin"),
                     number(after, "ratings"), number(after, "dismissed"), number(after, "plays"),
                     number(after, "apps"), number(after, "apps_removed")))
    return lines, ok


# ----- the TV ----------------------------------------------------------------------------------------------

def run_with_input(argv, payload, timeout):
    """adb with the payload on its stdin: (exit code, stdout, stderr)."""
    try:
        done = subprocess.run(argv, input=payload, capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired as error:
        return 124, error.stdout or b"", (error.stderr or b"") + b"\n(timed out)"
    return done.returncode, done.stdout, done.stderr


class Importer(object):
    def __init__(self, session, device, writes, stdin_runner=run_with_input):
        self.session, self.device, self.writes, self.stdin_runner = session, device, writes, stdin_runner

    def say(self, text=""):
        self.session.say(text)

    def pull(self, folder):
        """Kodyfin's files into folder, read only: {name: why} of those adb could not read, the TV's missing
        files left out."""
        unread = {}
        for name in FILES:
            local = folder / name
            result = self.device.call(["pull", source(name), str(local)], timeout=60)
            if result.ok:
                continue
            if local.exists():
                local.unlink()
            why = (result.err or result.out or "").strip().splitlines()
            if not re.search(r"No such file", result.err or "", re.I):
                unread[name] = why[-1][:160] if why else "exit {}".format(result.code)
        return unread

    def call(self, method):
        result = self.device.shell("content call --uri {} --method {}".format(DEV_URI, method))
        return parse_bundle(result.out)

    def installed(self):
        return APP in tvnight.parse_pm_list(self.device.shell("pm list packages " + APP).out)

    def write(self, name, payload):
        """One file into Vesper, on adb's stdin: its content never goes in a command line or a log."""
        shown = "adb -s $TV shell content write --uri {}/import/{} < {} (por stdin)".format(DEV_URI, name, name)
        if not self.writes:
            self.say("  (prueba) " + shown)
            return True
        self.session.log("WRITE " + shown)
        argv = [self.device.adb, "-s", self.device.address, "shell", "content", "write", "--uri",
                "{}/import/{}".format(DEV_URI, name)]
        code, out, err = self.stdin_runner(argv, payload, WRITE_TIMEOUT)
        text = (err or b"").decode("utf-8", "replace").strip()
        self.session.log("  exit {}{}".format(code, ": " + text[:300] if text else ""))
        return code == 0


def into_vesper(importer, folder, found):
    """--yes: each file Kodyfin had, in its shape, written into Vesper; then what Vesper holds."""
    sent = [name for name in FILES if name in found]
    payloads = {name: (folder / name).read_bytes() for name in sent}
    for name in [name for name in sent if not valid(name, payloads[name])]:
        importer.say("{}: no tiene la forma de Kodyfin; no se envía.".format(name))
        sent.remove(name)
    if not sent:
        importer.say("Nada que llevar a Vesper.")
        return 0
    if not importer.writes:
        importer.say("Con --yes lo llevaría a Vesper (instalada antes: native/tools/tvspike.py install --yes):")
        for name in sent:
            importer.write(name, payloads[name])
        return 0
    if not importer.installed():
        importer.say("Vesper no está instalada en la tele: primero native/tools/tvspike.py install --yes.")
        return 1
    before = importer.call("imports")
    if "dates" not in before:
        importer.say("Esta Vesper no sabe importar todavía ({}): instala la versión nueva (tvspike.py install --yes).".format(
            before.get("error") or "sin respuesta"))
        return 1
    importer.say("A Vesper:")
    for name in sent:
        if not importer.write(name, payloads[name]):
            importer.say("  {}: adb no pudo escribirlo (mira tvnight.log).".format(name))
    after = importer.call("imports")
    lines, ok = outcome_lines(sent, before, after)
    for line in lines:
        importer.say(line)
    return 0 if ok else 1


def main(argv=None, device_factory=None, stdin_runner=run_with_input, out=print, now=None):
    parser = argparse.ArgumentParser(prog="vesper_import.py", description=__doc__.split("\n\n")[0], epilog=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--yes", action="store_true", help="write the files into Vesper (without it, only read)")
    args = parser.parse_args(argv)
    root = tvnight.backups_root()
    session = tvnight.Session(root=root, name=free_folder(root, now or datetime.datetime.now()), out=out)
    session.log("=== vesper_import.py {} (writes: {})".format(" ".join(shlex.quote(arg) for arg in (argv or [])), args.yes))
    if device_factory:
        device = device_factory(session, args.yes)
    else:
        device = tvnight.Device(session, tvnight.adb_path(), tvnight.tv_address(), args.yes)
    importer = Importer(session, device, args.yes, stdin_runner)
    if not args.yes:
        session.say("Modo prueba (sin --yes): solo leo los archivos de Kodyfin; no cambio nada en la tele.")
    folder = session.folder()
    try:
        unread = importer.pull(folder)
    except tvnight.TvUnreachable as error:
        session.say("No llego a la tele por adb ({}). ¿Encendida, en la red, con la depuración activada?".format(error))
        return 2
    found = counts(folder)
    session.say("Copia de Kodyfin, solo lectura, en {}".format(folder))
    for line in count_lines(found, unread):
        session.say(line)
    if not found:
        session.say("No encuentro nada de Kodyfin en la tele: ¿es la ruta de Kodi? Nada que importar.")
        return 1
    try:
        return into_vesper(importer, folder, found)
    except tvnight.TvUnreachable as error:
        session.say("No llego a la tele por adb ({}).".format(error))
        return 2


def use_main_checkout_env():
    """A worktree has no .env of its own (git ignores it): read the main checkout's, as tvspike.py does."""
    if devenv.ENV_FILE.exists():
        return
    try:
        common = subprocess.run(["git", "rev-parse", "--path-format=absolute", "--git-common-dir"], cwd=str(REPO),
                                capture_output=True, text=True, timeout=10).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return
    candidate = Path(common).parent / ".env" if common else None
    if candidate and candidate.exists():
        devenv.ENV_FILE = candidate


if __name__ == "__main__":
    use_main_checkout_env()
    sys.exit(main())
