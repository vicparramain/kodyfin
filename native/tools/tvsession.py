"""The TV session behind tvspike.py: the session folder, its log and journal (undo first), and adb.

A session folder lives in %LOCALAPPDATA%\\kodyfin-tv-backups\\<date>_<time>, never in the repo: the newest one
younger than 18 h is reused, --session <name> picks another. Every change a step makes is planned in the
journal with its undo before it runs, and restore-<step>.sh beside it holds those undos as a plain script
(TV=<address> sh restore-<step>.sh), so a change can be put back even without these tools. The TV's address
comes from .env (TV_ADB_ADDRESS) and is never printed: the screen and the log say $TV.

Taken out of Kodyfin's tools/tvnight.py when Kodi left the repo (11 December 2026); the older sessions' folders
(debloat, settings and quiet, 30 November to 2 December) keep their own restore-<step>.sh.
"""

import datetime
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from devenv import REPO, read_env  # noqa: E402  (prints UTF-8)

ROOT_ENV = "TVSESSION_ROOT"
SESSION_ENV = "TVSESSION_SESSION"
TV_ENV = "TVSESSION_TV"
ADB_ENV = "TVSESSION_ADB"
SESSION_HOURS = 18
SESSION_FORMAT = "%Y-%m-%d_%H%M"
LOG_NAME = "tvsession.log"

LAUNCHERX = "com.google.android.apps.tv.launcherx"
HOME_QUERY = "-a android.intent.action.MAIN -c android.intent.category.HOME"
ROLE_HOME = "android.app.role.HOME"
PACKAGE_NAME = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$")
LOGCAT_MARK = "date +'%m-%d %H:%M:%S.000'"


# ----- the session folder, the log and the journal ---------------------------------------------------

def backups_root():
    if os.environ.get(ROOT_ENV):
        return Path(os.environ[ROOT_ENV])
    base = os.environ.get("LOCALAPPDATA")
    return (Path(base) if base else Path.home() / ".local" / "share") / "kodyfin-tv-backups"


def inside(path, folder):
    try:
        Path(path).resolve().relative_to(Path(folder).resolve())
        return True
    except ValueError:
        return False


def choose_session(root, name=None, now=None):
    """The session folder: `name` when given, else the newest one younger than SESSION_HOURS (a
    session that runs past midnight stays in one folder), else a new one for now."""
    root = Path(root)
    if name:
        return root / name
    now = now or datetime.datetime.now()
    newest = None
    if root.is_dir():
        for folder in root.iterdir():
            try:
                started = datetime.datetime.strptime(folder.name, SESSION_FORMAT)
            except ValueError:
                continue
            if folder.is_dir() and timedelta_hours(now - started) < SESSION_HOURS and (newest is None or started > newest[0]):
                newest = (started, folder)
    return newest[1] if newest else root / now.strftime(SESSION_FORMAT)


def timedelta_hours(delta):
    return delta.total_seconds() / 3600


SECRET_KEYS = re.compile(r"(ADDRESS|PASSWORD|TOKEN|KEY|URL|USERNAME|_ID)$")


def secret_values():
    """(value, stand-in) for every secret of .env, longest first: the TV's address (and its host alone),
    passwords, tokens, keys, the server's URL."""
    pairs = []
    env = dict(read_env())
    if os.environ.get(TV_ENV):
        env["TV_ADB_ADDRESS"] = os.environ[TV_ENV]
    for key, value in env.items():
        if SECRET_KEYS.search(key) and len(value) >= 4:
            pairs.append((value, "$TV" if key == "TV_ADB_ADDRESS" else "<{}>".format(key)))
            if key == "TV_ADB_ADDRESS" and ":" in value:
                pairs.append((value.rsplit(":", 1)[0], "$TV_HOST"))
    return sorted(pairs, key=lambda pair: -len(pair[0]))


class Session(object):
    def __init__(self, root=None, name=None, out=print, now=None):
        root = Path(root or backups_root())
        if inside(root, REPO):
            raise SystemExit("La carpeta de la sesión no puede estar dentro del repo: " + str(root))
        self.path = choose_session(root, name or os.environ.get(SESSION_ENV), now)
        self.out = out
        self.run = time.strftime("%Y%m%d-%H%M%S")
        self.journal = Journal(self.path / "journal.jsonl")
        self.secrets = secret_values()

    def mask(self, text):
        text = str(text)
        for value, stand_in in self.secrets:
            text = text.replace(value, stand_in)
        return text

    def folder(self, *parts):
        path = self.path.joinpath(*parts)
        path.mkdir(parents=True, exist_ok=True)
        return path

    def log(self, text):
        self.path.mkdir(parents=True, exist_ok=True)
        with open(self.path / LOG_NAME, "a", encoding="utf-8") as handle:
            for line in self.mask(text).splitlines() or [""]:
                handle.write("{} {}\n".format(time.strftime("%Y-%m-%d %H:%M:%S"), line))

    def say(self, text=""):
        text = self.mask(text)
        self.out(text)
        self.log("SAY " + text)


class Journal(object):
    """Undo first: an entry is planned (its undo written) before its change runs, marked applying just
    before, then done; a restore undoes the entries that reached applying and were not undone, newest
    first. Undo actions: {"shell": cmd} (adb shell) and {"adb": [args]}."""

    def __init__(self, path):
        self.path = Path(path)
        self.counter = 0

    def append(self, entry):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        entry = dict(entry, at=time.strftime("%Y-%m-%d %H:%M:%S"))
        with open(self.path, "a", encoding="utf-8") as handle:
            handle.write(json.dumps(entry, ensure_ascii=False) + "\n")
            handle.flush()
            os.fsync(handle.fileno())

    def plan(self, run, step, part, name, change, undo, before=None):
        self.counter += 1
        ident = "{}/{}/{}/{}-{}".format(step, part, name, run, self.counter)
        self.append({"event": "planned", "id": ident, "step": step, "part": part, "name": name,
                     "change": change, "undo": undo, "before": before})
        return ident

    def mark(self, ident, event, ok=True, detail=""):
        self.append({"event": event, "id": ident, "ok": ok, "detail": str(detail)[:500]})

    def entries(self):
        found, order = {}, []
        if self.path.exists():
            for line in self.path.read_text(encoding="utf-8").splitlines():
                try:
                    event = json.loads(line)
                except ValueError:
                    continue
                ident = event.get("id")
                if event.get("event") == "planned":
                    found[ident] = dict(event, events=[])
                    order.append(ident)
                elif ident in found:
                    found[ident]["events"].append(event)
        return [found[ident] for ident in order]

    def to_undo(self, step, parts=None):
        """Entries of `step` (and `parts`) whose change started and was not undone, newest first."""
        chosen = []
        for entry in self.entries():
            kinds = [event["event"] for event in entry["events"]]
            if entry["step"] == step and (not parts or entry["part"] in parts) and "applying" in kinds \
                    and not any(event["event"] == "undone" and event.get("ok") for event in entry["events"]):
                chosen.append(entry)
        return list(reversed(chosen))

    def applied(self, step, part):
        return bool(self.to_undo(step, [part]))


def restore_script(session, step):
    """restore-<step>.sh: every undo the journal holds for `step` that was not undone, newest first,
    planned or applied (each is safe to run again). Git Bash: TV=<ip:port> sh restore-<step>.sh."""
    lines = ["#!/bin/sh",
             "# Puts back what the {} step changed (session {}), newest change first.".format(step, session.path.name),
             "# Usage: TV=<TV_ADB_ADDRESS> sh restore-{}.sh   (adb from PATH, or ADB=<path to adb>)".format(step),
             "# The usual way: python native/tools/tvspike.py {}restore --yes".format(
                 "" if step == "spike" else step + " "),
             "ADB=\"${ADB:-adb}\"",
             ": \"${TV:?set TV to the TV's adb address (TV_ADB_ADDRESS in .env)}\""]
    entries = [entry for entry in session.journal.entries() if entry["step"] == step
               and not any(event["event"] == "undone" and event.get("ok") for event in entry["events"])]
    for entry in reversed(entries):
        lines.append("# {} (before: {})".format(entry["name"], json.dumps(entry.get("before"), ensure_ascii=False)))
        for action in entry["undo"]:
            lines.append(script_line(action))
    path = session.path / "restore-{}.sh".format(step)
    session.path.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    return path


def script_line(action):
    if "shell" in action:
        return "\"$ADB\" -s \"$TV\" shell {}".format(shlex.quote(action["shell"]))
    if "adb" in action:
        return "\"$ADB\" -s \"$TV\" {}".format(" ".join(shlex.quote(arg) for arg in action["adb"]))
    return "# not an adb action, left out: {}".format(json.dumps(action, ensure_ascii=False))


# ----- adb --------------------------------------------------------------------------------------------

class Result(object):
    def __init__(self, code, out, err="", dry=False, data=b""):
        self.code, self.out, self.err, self.dry, self.data = code, out, err, dry, data

    @property
    def ok(self):
        return self.code == 0


class TvUnreachable(Exception):
    pass


ADB_TROUBLE = re.compile(r"device '.*' not found|device offline|no devices/emulators found|device unauthorized"
                         r"|failed to connect|cannot connect to|unable to connect", re.I)


def adb_path():
    """adb: TVSESSION_ADB, else the PATH's, else Android's platform-tools unzipped into %LOCALAPPDATA%\\Android."""
    if os.environ.get(ADB_ENV):
        return os.environ[ADB_ENV]
    found = shutil.which("adb")
    if found:
        return found
    local = Path(os.environ.get("LOCALAPPDATA", "")) / "Android" / "platform-tools" / "adb.exe"
    if local.exists():
        return str(local)
    raise SystemExit("adb not found: unzip Android platform-tools into %LOCALAPPDATA%\\Android")


def tv_address():
    address = os.environ.get(TV_ENV) or read_env().get("TV_ADB_ADDRESS", "")
    if not address:
        raise SystemExit("TV_ADB_ADDRESS está vacío en .env")
    return address


def adb_argv():
    return [adb_path(), "-s", tv_address()]


def run_process(argv, timeout):
    try:
        done = subprocess.run(argv, capture_output=True, timeout=timeout, stdin=subprocess.DEVNULL)
    except subprocess.TimeoutExpired as error:
        return 124, error.stdout or b"", (error.stderr or b"") + b"\n(timed out)"
    return done.returncode, done.stdout, done.stderr


class Device(object):
    """adb against the TV. Every command is a read or a write; a write without --yes is only shown.
    The log names the TV $TV, never its address."""

    def __init__(self, session, adb, address, writes, runner=run_process):
        self.session, self.adb, self.address, self.writes, self.runner = session, adb, address, writes, runner

    def call(self, args, write=False, timeout=120, own=False, quiet=False):
        shown = "adb -s $TV " + " ".join(shlex.quote(arg) if " " in arg or "'" in arg else arg for arg in args)
        if write and not (self.writes or own):
            self.session.log("DRY RUN, not run: " + shown)
            self.session.say("  (prueba) " + shown)
            return Result(0, "", dry=True)
        self.session.log(("WRITE " if write else "READ ") + shown)
        argv = [self.adb, "-s", self.address] + list(args)
        code, out, err = self.runner(argv, timeout)
        text_err = err.decode("utf-8", "replace") if isinstance(err, bytes) else err
        if code != 0 and ADB_TROUBLE.search(text_err or ""):
            self.session.log("adb trouble, connecting again: " + text_err.strip().replace(self.address, "$TV"))
            self.runner([self.adb, "connect", self.address], 30)
            code, out, err = self.runner(argv, timeout)
            text_err = err.decode("utf-8", "replace") if isinstance(err, bytes) else err
            if code != 0 and ADB_TROUBLE.search(text_err or ""):
                raise TvUnreachable(text_err.strip().replace(self.address, "$TV"))
        data = out if isinstance(out, bytes) else out.encode("utf-8")
        text = data.decode("utf-8", "replace")
        if not quiet:
            self.session.log("  exit {}, {} bytes{}".format(code, len(data), (": " + text.strip()[:1500]) if len(text) < 1500 else ""))
            if text_err.strip():
                self.session.log("  stderr: " + text_err.strip()[:500])
        return Result(code, text, text_err, data=data)

    def shell(self, command, write=False, **kwargs):
        return self.call(["shell", command], write=write, **kwargs)


# ----- parsers (pure) ----------------------------------------------------------------------------------

def parse_pm_list(text):
    """pm list packages [-f|-d|-e|-u] -> {package: APK path or None}. With -f a line is
    package:<path>=<name>, and the path itself may hold '=' (the base64 folders of /data/app)."""
    found = {}
    for line in text.splitlines():
        line = line.strip()
        if not line.startswith("package:"):
            continue
        body = line[len("package:"):]
        if body.startswith("/") and "=" in body:
            path, _, name = body.rpartition("=")
            found[name.split()[0]] = path
        elif body:
            found[body.split()[0]] = None
    return found


def parse_components(text):
    """cmd package query-activities / resolve-activity --brief -> ["package/activity", ...]."""
    return re.findall(r"^\s*([A-Za-z0-9_.]+/[A-Za-z0-9_.$]+)\s*$", text, re.M)


def parse_role_holders(text):
    return [name for name in re.split(r"[;\s]+", text.strip()) if PACKAGE_NAME.match(name)]


def parse_accessibility(text):
    value = text.strip("\r\n")
    return [part for part in value.split(":") if part and part != "null"] if value else []


def media_playing(text):
    """dumpsys media_session -> whether a session is playing (PlaybackState 3, PLAYING)."""
    return bool(re.search(r"PlaybackState \{state=(?:3\b|PLAYING)", text or ""))


# ----- a step's context and its restore -------------------------------------------------------------------

class Context(object):
    def __init__(self, args, session, device_factory=None):
        self.args = args
        self.session = session
        self.device_factory = device_factory
        self._device = None

    @property
    def writes(self):
        return bool(getattr(self.args, "yes", False)) and not getattr(self.args, "dry_run", False)

    @property
    def device(self):
        if self._device is None:
            if self.device_factory:
                self._device = self.device_factory(self.session, self.writes)
            else:
                self._device = Device(self.session, adb_path(), tv_address(), self.writes)
        return self._device

    def say(self, text=""):
        self.session.say(text)

    def dry_note(self):
        if not self.writes:
            self.say("Modo prueba{}: no cambio nada en la tele; esto es lo que haría.".format(
                " (--dry-run)" if getattr(self.args, "yes", False) else " (sin --yes)"))


def run_restore(ctx, step, parts=None):
    """Undoes the journal's entries of `step` that started and were not undone, newest first."""
    entries = ctx.session.journal.to_undo(step, parts)
    if not entries:
        ctx.say("Nada que deshacer en {}{}.".format(step, " (" + ", ".join(parts) + ")" if parts else ""))
        return 0
    ctx.dry_note()
    ctx.say("Deshago {} cambio(s) de {}, del más nuevo al más viejo:".format(len(entries), step))
    failed = 0
    for entry in entries:
        ok, details = True, []
        for action in entry["undo"]:
            if "adb" in action:
                result = ctx.device.call(action["adb"], write=True)
                good, text = result.ok, result.out
            elif "shell" in action:
                result = ctx.device.shell(action["shell"], write=True)
                good, text = result.ok and not re.search(r"Exception|Error:|Failure", result.out), result.out + result.err
            else:
                good, text = False, "not an adb action: " + json.dumps(action, ensure_ascii=False)
            ok = ok and good
            details.append(text.strip()[:200])
        if ctx.writes:
            ctx.session.journal.mark(entry["id"], "undone", ok, " | ".join(details))
            ctx.say("  {} {}".format(entry["name"], "devuelto a {}".format(json.dumps(entry.get("before"), ensure_ascii=False))
                                     if ok else "FALLO: " + " | ".join(details)))
        failed += 0 if ok else 1
    if ctx.writes:
        restore_script(ctx.session, step)
    return 1 if failed else 0
