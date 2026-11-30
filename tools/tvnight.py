"""Tonight's TV session, one step at a time: python tools/tvnight.py <step> <action> [--yes]

Nothing changes the TV without --yes. Without it, a step reads what it needs and prints each
command it would run, prefixed "(prueba)"; --dry-run keeps it so even with --yes. plan reads only
the session's backup, never the TV. Every change writes its undo first: journal.jsonl and
restore-<step>.sh in the session folder, and "<step> restore --yes" (companion: "undo") puts back
what that step changed, newest first. Short Spanish summaries go to the screen, the full English
log to tvnight.log. The session folder is %LOCALAPPDATA%\\kodyfin-tv-backups\\<date>_<time>, never
the repo: the newest one younger than 18 h is reused, --session <name> picks another. The TV's
address comes from .env (TV_ADB_ADDRESS) and is never printed.

Tonight, in this order (ask before each step: the household uses the TV):
  1  probe start --yes [--hours 8]   the silent idle-lag probe in the background (tools/tvprobe.py):
                                     counters, keys, frames, Kodi's log. Leave the TV still 30 min
                                     or more, press a few keys, then: probe stop, probe report
  2  backup                          read-only copies: packages, getprop, settings, HOME and roles,
                                     accessibility, meminfo, plan.md's display/HDMI/audio snapshot
                                     (backup --label after later; backup diff compares two)
  3  debloat plan                    batch A against the backup
     debloat apply --yes [--with play.games|videos|talkback|printspooler] [--reboot]
                                     one pm disable-user per package, each checked first; sync;
                                     --reboot waits 15 s, reboots and compares pm list packages -d
  4  settings plan                   the Streamer's adb-settable settings from plan.md
     settings apply --yes [--with animations|resolution|surround-manual] [--only k] [--skip k]
  5  kodi --yes                      dev.py kodisettings (DTS passthrough off, 5.1), the seven
                                     add-ons from main, a clean restart (Kodi saves its settings
                                     only as it quits), dev.py status
  6  companion install --yes         the companion APK (push, pm install -r)
     companion sync --yes            READ_TV_LISTINGS, SyncActivity, logcat counts
     companion home1 --yes           Home, try 1: set-home-activity (then press Home)
     companion home2 --yes           Home, try 2: the redirect accessibility service
     companion check | companion undo <install|sync|home1|home2|all> --yes
  7  measure home | measure netflix | measure jank [--send-keys --yes] | measure cpu
                                     the user presses the remote while it records
  8  apps                            the TV's apps (LEANBACK_LAUNCHER) for Inicio's apps row
Restores: debloat restore --yes, settings restore --yes, kodi restore --yes, companion undo all --yes.
"""

import argparse
import contextlib
import datetime
import hashlib
import io
import json
import os
import re
import shlex
import subprocess
import sys
import time
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from devenv import REPO, read_env  # noqa: E402  (prints UTF-8)
import tvprobe  # noqa: E402

ROOT_ENV = "TVNIGHT_ROOT"
SESSION_ENV = "TVNIGHT_SESSION"
SESSION_HOURS = 18
SESSION_FORMAT = "%Y-%m-%d_%H%M"

COMPANION = "com.kodyfin.home"
COMPANION_HOME = COMPANION + "/.HomeActivity"
COMPANION_REDIRECT = COMPANION + "/com.kodyfin.home.home.RedirectService"
COMPANION_FOLDER = "/sdcard/Android/media/com.kodyfin.home/kodyfin"
TV_LISTINGS = "android.permission.READ_TV_LISTINGS"
APK_ON_TV = "/data/local/tmp/kh.apk"
KODI = "org.xbmc.kodi"
HOME_QUERY = "-a android.intent.action.MAIN -c android.intent.category.HOME"
LEANBACK_QUERY = "-a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER"
ROLE_HOME = "android.app.role.HOME"
# The add-ons pushed from main, the module first and the skin last (its push reloads the skin)
ADDONS = ("script.module.kodyfin", "service.kodyfin", "plugin.video.kodyfin", "screensaver.kodyfin",
          "script.kodyfin.setup", "repository.kodyfin", "skin.kodyfin.tv")

# ----- debloat: the companion's report, batch A only; B by name; never the rest ---------------------
DEBLOAT_A = (
    "com.google.android.feedback",  # the bug-report sender
    "com.android.tv.feedbackconsent",
    "com.google.android.tv.remotecontrol.logging",  # remote usage logging, not the remote service
    "com.google.android.adservices.api",  # Privacy Sandbox ads
    "com.google.android.ext.adservices.api",
    "com.google.android.apps.tv.netoscope",  # network diagnostics reporting
    "com.google.android.federatedcompute",
    "com.google.android.ondevicepersonalization.services",
)
DEBLOAT_B = {  # ask first: only with --with <name>
    "play.games": "com.google.android.play.games",
    "videos": "com.google.android.videos",  # Google TV purchases
    "talkback": "com.google.android.marvin.talkback",
    "printspooler": "com.android.printspooler",
}
# launcherx (the remote's app buttons, the dashboard, voice results), setupwraith (Cast, updates,
# maybe the Wi-Fi), the Assistant, the phone remote, Cast, Play, Google's services, Android's
# settings, the remote's firmware updates, the providers (TvProvider holds Watch Next), core Android,
# Kodi and our companion
NEVER = re.compile(r"^(com\.google\.android\.apps\.tv\.launcherx|com\.google\.android\.tungsten\.setupwraith"
                   r"|com\.google\.android\.katniss|com\.google\.android\.tv\.remote\.service"
                   r"|com\.google\.android\.apps\.mediashell|com\.android\.vending|com\.google\.android\.gms(\..*)?"
                   r"|com\.google\.android\.gsf(\..*)?|com\.android\.tv\.settings|.*dfuservice.*|.*\.providers(\..*)?"
                   r"|android|android\.ext\..*|com\.android\.(systemui|shell|phone|settings|location\.fused)"
                   r"|com\.(google\.)?android\.(permissioncontroller|packageinstaller|ext\.services|ext\.shared"
                   r"|modulemetadata|sdksandbox)|com\.google\.android\.overlay\.modules.*"
                   r"|org\.xbmc\.kodi|com\.kodyfin\.home)$")
PACKAGE_NAME = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$")


# ----- the Streamer's settings (plan.md section 4): adb-settable only --------------------------------

class Item(object):
    """One setting: kind "settings" (namespace/name), "cec" (cmd hdmi_control cec_setting) or
    "display" (cmd display's user-preferred mode)."""

    def __init__(self, key, target, note, ref, group="default"):
        self.key, self.target, self.note, self.ref, self.group = key, target, note, ref, group
        self.kind, _, self.name = key.partition("/")
        if self.kind in ("global", "secure", "system"):
            self.namespace, self.kind = self.kind, "settings"
        else:
            self.namespace = None

    def read_command(self):
        if self.kind == "settings":
            return "settings get {} {}".format(self.namespace, self.name)
        if self.kind == "cec":
            return "cmd hdmi_control cec_setting get " + self.name
        return "cmd display get-user-preferred-display-mode"

    def write_command(self):
        if self.kind == "settings":
            return "settings put {} {} {}".format(self.namespace, self.name, shlex.quote(self.target))
        if self.kind == "cec":
            return "cmd hdmi_control cec_setting set {} {}".format(self.name, shlex.quote(self.target))
        return "cmd display set-user-preferred-display-mode " + self.target

    def parse(self, text):
        """What the read command printed -> the value ("null" when unset; None when unreadable)."""
        if self.kind == "settings":
            value = text.strip("\r\n")
            return value if value and "Exception" not in value else ("null" if not value else None)
        if self.kind == "cec":
            return parse_cec(text, self.name)
        return parse_preferred_mode(text)

    def undo(self, before, effective_pref=None):
        """The commands that put `before` back."""
        if self.kind == "settings":
            if before in (None, "null"):
                actions = [{"shell": "settings delete {} {}".format(self.namespace, self.name)}]
                if self.name == "match_content_frame_rate":
                    # Deleting the key leaves the display manager's live value as it is: set that too
                    pref = effective_pref if effective_pref in ("0", "1", "2") else "1"
                    actions.append({"shell": "cmd display set-match-content-frame-rate-pref " + pref})
                return actions
            return [{"shell": "settings put {} {} {}".format(self.namespace, self.name, shlex.quote(before))}]
        if self.kind == "cec":
            return [{"shell": "cmd hdmi_control cec_setting set {} {}".format(self.name, shlex.quote(before))}]
        if before in (None, "null"):
            return [{"shell": "cmd display clear-user-preferred-display-mode"}]
        return [{"shell": "cmd display set-user-preferred-display-mode " + before}]


SETTINGS = (
    # 4.1.2. plan.md names cmd display set-match-content-frame-rate-pref, but that only sets the
    # display manager's live value (DisplayModeDirector.setModeSwitchingType) and is lost at the next
    # boot; the secure setting is what TV Settings keeps, and the display manager observes it live.
    Item("secure/match_content_frame_rate", "2", "Adaptarse a la velocidad de fotogramas: Siempre (para las demás apps;"
         " Kodi cambia la frecuencia por su cuenta)", "4.1.2"),
    Item("secure/minimal_post_processing_allowed", "0", "Permitir modo de juego: no (ninguna app pasa la tele a Modo"
         " Juego)", "4.1.6"),
    Item("global/encoded_surround_output", "0", "Sonido envolvente: Automático (Ninguno quitaría el passthrough de"
         " Kodi)", "4.2.2"),
    Item("cec/hdmi_cec_enabled", "1", "HDMI-CEC activo", "4.3"),
    Item("cec/power_control_mode", "to_tv", "Al dormir, el Google TV apaga la tele (a Modo Arte)", "4.3"),
    Item("cec/power_state_change_on_active_source_lost", "none", "Si la tele cambia de entrada, el Google TV sigue"
         " despierto", "4.3"),
    Item("cec/volume_control_enabled", "1", "El volumen va por CEC a la tele y la barra", "4.3"),
    Item("system/screen_off_timeout", "900000", "Salvapantallas de Android a los 15 min (solo cuando el de Kodyfin"
         " cede, tras una hora)", "4.4.2"),
    Item("secure/sleep_timeout", "1800000", "Dormir tras 30 min sin uso", "4.4.2"),
    Item("secure/attentive_timeout", "14400000", "Dormir tras 4 h con algo en marcha sin tocar el mando", "4.4.2"),
    # Optional, by --with <group>
    Item("global/window_animation_scale", "0.5", "Animaciones de Android a 0,5 (las de Kodyfin no cambian)", "4.4.3",
         "animations"),
    Item("global/transition_animation_scale", "0.5", "Transiciones de Android a 0,5", "4.4.3", "animations"),
    Item("global/animator_duration_scale", "0.5", "Duración de animaciones de Android a 0,5", "4.4.3", "animations"),
    Item("display/user_preferred_mode", "3840 2160 60", "Forzar 4K a 60 Hz (solo si Automático elige menos)",
         "4.1.1", "resolution"),
    Item("global/encoded_surround_output", "3", "Sonido envolvente: Manual con DD, DD+ y Atmos en DD+ (solo si"
         " Android no ve DD+ tras ajustar la tele)", "4.2.2", "surround-manual"),
    Item("global/encoded_surround_output_enabled_formats", "5,6,18", "Formatos del modo Manual: DD, DD+, Atmos en"
         " DD+", "4.2.2", "surround-manual"),
)
GROUPS = ("default", "animations", "resolution", "surround-manual")
# Read here, changed on the TV's own screens (plan.md: boot-only keys, vendor keys, the user)
CHECKS = (
    ("global/hdr_conversion_mode", ("1",), "Adaptarse al rango dinámico del contenido: activado. En la tele (Pantalla"
     " y sonido): por adb solo cuenta al arrancar."),
    ("global/are_user_disabled_hdr_formats_allowed", ("1", "null"), "Selección de formato: Automático (en la tele)."),
    ("global/user_disabled_hdr_formats", ("", "null"), "Ningún formato HDR desactivado (en la tele)."),
    ("global/low_power_standby_enabled", ("0",), "Modos de energía: Funciones de red recomendadas (en la tele:"
     " Sistema > Alimentación y energía)."),
)
UI_ONLY = (
    "Opciones de audio > Formato de salida: Automático (ajuste del fabricante, sin clave conocida).",
    "Mandos y accesorios > Configurar botones del mando: Encendido, Entrada y Volumen a la tele (con el mando).",
    "La tele y la barra: checklist-es.md (la actualización de la tele primero).",
)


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
    """(value, stand-in) for every secret of .env, longest first: the TV's address (and its host, as
    dev.py's JSON-RPC URLs carry it), passwords, tokens, keys, the server's URL."""
    pairs = []
    env = dict(read_env())
    if os.environ.get("TVNIGHT_TV"):
        env["TV_ADB_ADDRESS"] = os.environ["TVNIGHT_TV"]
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
        with open(self.path / "tvnight.log", "a", encoding="utf-8") as handle:
            for line in self.mask(text).splitlines() or [""]:
                handle.write("{} {}\n".format(time.strftime("%Y-%m-%d %H:%M:%S"), line))

    def say(self, text=""):
        text = self.mask(text)
        self.out(text)
        self.log("SAY " + text)


class Journal(object):
    """Undo first: an entry is planned (its undo written) before its change runs, marked applying just
    before, then done; a restore undoes the entries that reached applying and were not undone, newest
    first. Undo actions: {"shell": cmd} (adb shell), {"adb": [args]}, {"kodi": "setting"|"addon"|
    "enabled", ...} (Kodi over JSON-RPC and the dev bridge)."""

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
             "# Puts back what tvnight.py's {} step changed (session {}), newest change first.".format(
                 step, session.path.name),
             "# Usage: TV=<TV_ADB_ADDRESS> sh restore-{}.sh   (adb from PATH, or ADB=<path to adb>)".format(step),
             "# The usual way: python tools/tvnight.py {} --yes".format(
                 "companion undo all" if step == "companion" else step + " restore"),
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
    if action.get("kodi") == "setting":
        return "python tools/dev.py rpc Settings.SetSettingValue {}".format(
            shlex.quote(json.dumps({"setting": action["key"], "value": action["value"]})))
    if action.get("kodi") == "enabled":
        return "python tools/dev.py rpc Addons.SetAddonEnabled {}".format(
            shlex.quote(json.dumps({"addonid": action["addon"], "enabled": action["value"]})))
    return "# {}: {} {} -> {} (python tools/tvnight.py kodi restore --yes)".format(
        action.get("addon"), action.get("kodi"), action.get("key"), json.dumps(action.get("value")))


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
    if os.environ.get("TVNIGHT_ADB"):
        return os.environ["TVNIGHT_ADB"]
    import dev
    return dev.adb_path()


def tv_address():
    address = os.environ.get("TVNIGHT_TV") or read_env().get("TV_ADB_ADDRESS", "")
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


def parse_settings_list(text):
    """settings list <namespace> -> {key: value}; a key set to nothing reads "null"."""
    found = {}
    for line in text.splitlines():
        line = line.rstrip("\r")
        if "=" not in line or line.startswith(" "):
            continue
        key, _, value = line.partition("=")
        if re.match(r"^[A-Za-z0-9_.:-]+$", key):
            found[key] = value
    return found


def parse_cec(text, name):
    match = re.search(r"^\s*" + re.escape(name) + r"\s*=\s*(\S*)\s*$", text, re.M)
    return match.group(1) if match else None


def parse_cec_file(text):
    return {name: value for name, value in re.findall(r"^\s*([a-z_]+)\s*=\s*(\S*)\s*$", text, re.M)}


def parse_preferred_mode(text):
    match = re.search(r"User preferred display mode:\s*(.+)", text)
    if not match:
        return None
    value = match.group(1).strip()
    return "null" if value == "null" else value


def parse_match_pref(text):
    match = re.search(r"Match content frame rate type:\s*(-?\d+)", text)
    return match.group(1) if match else None


def parse_components(text):
    """cmd package query-activities / resolve-activity --brief -> ["package/activity", ...]."""
    return re.findall(r"^\s*([A-Za-z0-9_.]+/[A-Za-z0-9_.$]+)\s*$", text, re.M)


def parse_role_holders(text):
    return [name for name in re.split(r"[;\s]+", text.strip()) if PACKAGE_NAME.match(name)]


def parse_accessibility(text):
    value = text.strip("\r\n")
    return [part for part in value.split(":") if part and part != "null"] if value else []


def merge_accessibility(before, ours=COMPANION_REDIRECT):
    """The enabled services with ours added, keeping the others (colon-separated)."""
    services = parse_accessibility(before or "")
    short = ours.replace(COMPANION + "/" + COMPANION, COMPANION + "/")
    if ours in services or short in services:
        return ":".join(services)
    return ":".join(services + [ours])


def values_equal(a, b):
    if a == b:
        return True
    try:
        return [float(x) for x in str(a).split()] == [float(x) for x in str(b).split()]
    except ValueError:
        return False


def find_never(packages):
    return [package for package in packages if NEVER.match(package) or not PACKAGE_NAME.match(package)]


def debloat_targets(extra=()):
    targets = list(DEBLOAT_A)
    for name in extra or ():
        package = DEBLOAT_B.get(name, name)
        if package not in DEBLOAT_B.values():
            raise SystemExit("--with solo admite el lote B: " + ", ".join(sorted(DEBLOAT_B)))
        if package not in targets:
            targets.append(package)
    forbidden = find_never(targets)
    if forbidden:
        raise SystemExit("Me niego: estos paquetes no se tocan nunca: " + ", ".join(forbidden))
    return targets


def debloat_states(targets, installed, disabled):
    return {package: ("missing" if package not in installed else "disabled" if package in disabled else "enabled")
            for package in targets}


def select_items(groups=(), only=(), skip=()):
    """The settings items: the defaults plus the --with groups (an optional group's item replaces a
    default one for the same key), cut by --only and --skip (full keys or their last part)."""
    for group in groups or ():
        if group not in GROUPS:
            raise SystemExit("--with admite: " + ", ".join(GROUPS[1:]))
    wanted = ("default",) + tuple(groups or ())
    chosen = {}
    for item in SETTINGS:
        if item.group in wanted and (item.key not in chosen or item.group != "default"):
            chosen[item.key] = item

    def named(item, names):
        return any(name in (item.key, item.name) for name in names)
    return [item for item in chosen.values() if (not only or named(item, only)) and not named(item, skip)]


def settings_rows(items, current):
    """[(item, current, action)]: action "same", "change" or "unknown" (could not be read)."""
    rows = []
    for item in items:
        value = current.get(item.key)
        if value is None:
            rows.append((item, value, "unknown"))
        elif values_equal(value, item.target):
            rows.append((item, value, "same"))
        else:
            rows.append((item, value, "change"))
    return rows


def current_from_backup(folder):
    """Current values of every item and check, read from a backup folder."""
    folder = Path(folder)
    lists = {namespace: parse_settings_list(read_text(folder / "settings-{}.txt".format(namespace)))
             for namespace in ("global", "secure", "system")}
    cec = parse_cec_file(read_text(folder / "cec-settings.txt"))
    prefs = read_text(folder / "display-prefs.txt")
    current = {}
    keys = [item.key for item in SETTINGS] + [key for key, _, _ in CHECKS]
    for key in keys:
        kind, _, name = key.partition("/")
        if kind in lists:
            current[key] = lists[kind].get(name, "null") if lists[kind] else None
        elif kind == "cec":
            current[key] = cec.get(name)
        elif kind == "display":
            current[key] = parse_preferred_mode(prefs)
    current["match_pref"] = parse_match_pref(prefs)
    return current


def check_rows(current):
    return [(key, current.get(key), current.get(key) in ok, note) for key, ok, note in CHECKS]


def read_text(path):
    path = Path(path)
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def companion_counts(text):
    """logcat -s KodyfinHome -> the lines worth printing (counts and timings, never titles) and how many
    others there were."""
    keep, others = [], 0
    for line in text.splitlines():
        match = re.search(r"KodyfinHome\s*(?:\(\s*\d+\))?\s*:\s*(.*)$", line)
        body = match.group(1).strip() if match else ""
        if not body:
            continue
        if re.match(r"listings (granted|not granted):", body) or re.match(r"(Kodi answered|sent \[)", body) \
                or body.startswith("Kodi's JSON-RPC"):
            keep.append(body)
        else:
            others += 1
    return keep, others


def apps_json_counts(text):
    try:
        data = json.loads(text)
    except ValueError:
        return None
    cards = {}
    for card in data.get("continue") or []:
        cards[card.get("source", "?")] = cards.get(card.get("source", "?"), 0) + 1
    youtube = data.get("youtube") or {}
    return {"apps": len(data.get("apps") or []), "continue": cards, "youtube": len(youtube.get("items") or []),
            "listings": data.get("listings")}


KNOWN_APPS = {
    "com.netflix.ninja": "Netflix", "com.google.android.youtube.tv": "YouTube",
    "com.google.android.youtube.tvmusic": "YouTube Music", "com.google.android.youtube.tvkids": "YouTube Kids",
    "com.amazon.amazonvideo.livingroom": "Prime Video", "com.disney.disneyplus": "Disney+",
    "com.spotify.tv.android": "Spotify", "tv.twitch.android.app": "Twitch", "org.xbmc.kodi": "Kodi",
    "com.android.vending": "Play Store", "com.plexapp.android": "Plex", "org.jellyfin.androidtv": "Jellyfin",
    "com.kodyfin.home": "Kodyfin Home",
}


def apps_rows(components, paths, labels):
    """One row per TV app: label (the companion's apps.json, else a known name), package, activity,
    whether it came with the system."""
    rows, seen = [], set()
    for component in components:
        package, _, activity = component.partition("/")
        if package in seen:
            continue
        seen.add(package)
        path = paths.get(package) or ""
        system = path.startswith(("/system", "/product", "/vendor", "/system_ext", "/apex"))
        rows.append({"label": labels.get(package) or KNOWN_APPS.get(package) or "", "package": package,
                     "activity": activity, "system": system})
    rows.sort(key=lambda row: (row["system"], (row["label"] or row["package"]).lower()))
    return rows


def backup_diff(a, b):
    """What changed between two backup folders: packages disabled or enabled, installed or gone,
    settings, HOME and its role, accessibility, the display preferences and CEC."""
    a, b = Path(a), Path(b)
    lines = []
    for name, label in (("packages-d.txt", "desactivados"), ("packages-f.txt", "instalados")):
        before, after = set(parse_pm_list(read_text(a / name))), set(parse_pm_list(read_text(b / name)))
        for package in sorted(after - before):
            lines.append("+ {} {}".format(label, package))
        for package in sorted(before - after):
            lines.append("- {} {}".format(label, package))
    for namespace in ("global", "secure", "system"):
        before = parse_settings_list(read_text(a / "settings-{}.txt".format(namespace)))
        after = parse_settings_list(read_text(b / "settings-{}.txt".format(namespace)))
        for key in sorted(set(before) | set(after)):
            if before.get(key) != after.get(key):
                lines.append("~ {}/{}: {} -> {}".format(namespace, key, before.get(key, "(no)"), after.get(key, "(no)")))
    for name in ("home-default.txt", "role-home.txt", "accessibility-settings.txt", "display-prefs.txt",
                 "cec-settings.txt"):
        before, after = read_text(a / name).strip(), read_text(b / name).strip()
        if before != after:
            lines.append("~ {}: {} -> {}".format(name, " | ".join(before.splitlines()[-3:]),
                                                  " | ".join(after.splitlines()[-3:])))
    return lines


AUDIO = {1: "LPCM", 2: "AC3", 3: "MPEG-1", 4: "MP3", 5: "MPEG-2", 6: "AAC-LC", 7: "DTS", 8: "ATRAC",
         9: "DSD", 10: "E-AC3", 11: "DTS-HD", 12: "MAT/TrueHD", 13: "DST", 14: "WMA Pro"}
RATES = ["32", "44.1", "48", "88.2", "96", "176.4", "192"]


def edid_summary(edid):
    """An EDID (raw bytes of dumpsys SurfaceFlinger --edid) -> lines: maker, name, audio blocks, HDR,
    the HDMI blocks (plan.md, appendix A)."""
    lines = []
    if len(edid) < 128 or edid[:8] != b"\x00\xff\xff\xff\xff\xff\xff\x00":
        return ["no EDID ({} bytes)".format(len(edid))]
    maker_code = (edid[8] << 8) | edid[9]
    maker = "".join(chr(((maker_code >> shift) & 0x1F) + 64) for shift in (10, 5, 0))
    lines.append("maker {}  product 0x{:04X}  week {}  year {}".format(maker, edid[10] | (edid[11] << 8), edid[16],
                                                                      1990 + edid[17]))
    for offset in (54, 72, 90, 108):
        block = edid[offset:offset + 18]
        if block[0] == 0 and block[1] == 0 and block[3] == 0xFC:
            lines.append("name " + block[5:18].split(b"\n")[0].decode("ascii", "replace").strip())
    for index in range(edid[126]):
        block = edid[128 * (index + 1):128 * (index + 2)]
        if len(block) == 128 and block[0] == 0x02:
            lines.append("-- CTA-861 extension {}".format(index + 1))
            try:
                lines.extend(cta_lines(block))
            except IndexError:
                lines.append("(a data block runs past the extension's end)")
    return lines


def cta_lines(block):
    lines, end, i = [], block[2], 4
    while i < end and i < len(block):
        tag, length = block[i] >> 5, block[i] & 0x1F
        payload = block[i + 1:i + 1 + length]
        if tag == 1:
            for k in range(0, length - 2, 3):
                code, channels = (payload[k] >> 3) & 0xF, (payload[k] & 7) + 1
                rates = ",".join(rate for bit, rate in enumerate(RATES) if payload[k + 1] >> bit & 1)
                extra = " +JOC (Atmos)" if code == 10 and payload[k + 2] & 1 else ""
                extra = extra or (" (MAT 2.0 / Atmos bit)" if code == 12 and payload[k + 2] & 1 else "")
                lines.append("audio {} {}ch {} kHz{}".format(AUDIO.get(code, code), channels, rates, extra))
        elif tag == 3 and length >= 3:
            oui = payload[0] | (payload[1] << 8) | (payload[2] << 16)
            if oui == 0x000C03 and length >= 5:
                lines.append("HDMI VSDB physical address {}.{}.{}.{}{}".format(
                    payload[3] >> 4, payload[3] & 15, payload[4] >> 4, payload[4] & 15,
                    "  max TMDS {} MHz".format(payload[6] * 5) if length >= 7 else ""))
            elif oui == 0xC45DD8 and length >= 5:
                lines.append("HDMI Forum VSDB max TMDS {} MHz".format(payload[4] * 5))
            else:
                lines.append("vendor block OUI 0x{:06X}".format(oui))
        elif tag == 7 and length >= 1:
            if payload[0] == 6 and length >= 2:
                eotf = [name for bit, name in enumerate(["SDR", "HDR (trad.)", "ST2084/HDR10", "HLG"]) if payload[1] >> bit & 1]
                lines.append("HDR static metadata, EOTFs: " + ", ".join(eotf))
            elif payload[0] == 1 and length >= 4:
                oui = payload[1] | (payload[2] << 8) | (payload[3] << 16)
                lines.append("vendor video block: " + {0x00D046: "Dolby Vision", 0x90848B: "HDR10+"}.get(oui, "OUI 0x{:06X}".format(oui)))
        i += 1 + length
    return lines


# ----- the steps ----------------------------------------------------------------------------------------

class Context(object):
    def __init__(self, args, session, device_factory=None, kodi_factory=None):
        self.args = args
        self.session = session
        self.device_factory = device_factory
        self.kodi_factory = kodi_factory
        self._device = None
        self._kodi = None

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

    @property
    def kodi(self):
        if self._kodi is None:
            self._kodi = (self.kodi_factory or KodiSide)(self.session)
        return self._kodi

    def say(self, text=""):
        self.session.say(text)

    def dry_note(self):
        if not self.writes:
            self.say("Modo prueba{}: no cambio nada en la tele; esto es lo que haría.".format(
                " (--dry-run)" if getattr(self.args, "yes", False) else " (sin --yes)"))


BACKUP = (
    ("packages-f.txt", "pm list packages -f"),
    ("packages-d.txt", "pm list packages -d"),
    ("packages-e.txt", "pm list packages -e"),
    ("packages-u.txt", "pm list packages -u"),
    ("getprop.txt", "getprop"),
    ("settings-global.txt", "settings list global"),
    ("settings-secure.txt", "settings list secure"),
    ("settings-system.txt", "settings list system"),
    ("home-activities.txt", "cmd package query-activities --brief " + HOME_QUERY),
    ("home-default.txt", "cmd package resolve-activity --brief " + HOME_QUERY),
    ("role-home.txt", "cmd role get-role-holders --user 0 " + ROLE_HOME),
    ("roles.txt", "dumpsys role"),
    ("accessibility-settings.txt", "settings get secure enabled_accessibility_services;"
                                   " settings get secure accessibility_enabled"),
    ("accessibility.txt", "dumpsys accessibility"),
    ("meminfo.txt", "dumpsys meminfo"),
    ("leanback-apps.txt", "cmd package query-activities --brief " + LEANBACK_QUERY),
    # plan.md 3.1, the display, HDMI and audio snapshot
    ("display.txt", "dumpsys display"),
    ("surfaceflinger-displays.txt", "dumpsys SurfaceFlinger --display-id"),
    ("hdmi_control.txt", "dumpsys hdmi_control"),
    ("audio_policy.txt", "dumpsys media.audio_policy"),
    ("audio.txt", "dumpsys audio"),
    ("display-prefs.txt", "cmd display get-match-content-frame-rate-pref; cmd display get-user-preferred-display-mode;"
                          " cmd display get-user-disabled-hdr-types"),
    ("cec-settings.txt", "for s in hdmi_cec_enabled hdmi_cec_version power_control_mode"
                         " power_state_change_on_active_source_lost volume_control_enabled system_audio_control"
                         " set_menu_language; do cmd hdmi_control cec_setting get $s 2>&1; done"),
    # the companion's checks (its report, step 1)
    ("kodi-storage.txt", "appops get " + KODI + " MANAGE_EXTERNAL_STORAGE"),
    ("settings-activities.txt", "cmd package query-activities --brief -a android.settings.SETTINGS"),
    ("dashboard-activities.txt", "cmd package query-activities --brief -a"
                                 " android.app.action.TOGGLE_NOTIFICATION_HANDLER_PANEL"),
    ("playstore-leanback.txt", "cmd package resolve-activity --brief " + LEANBACK_QUERY + " com.android.vending"),
    ("freezer.txt", "device_config get activity_manager_native_boot use_freezer"),
    ("front.txt", "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'"),
    ("kodi-pid.txt", "pidof " + KODI + " || true"),
    ("kodi-jsonrpc-tcp.txt", "printf '%s' '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"JSONRPC.Ping\"}'"
                             " | timeout 3 nc 127.0.0.1 9090"),
    ("launcherx.txt", "dumpsys package com.google.android.apps.tv.launcherx"
                      " | grep -iE 'versionName|enabled=|settings|account|profile|dashboard|button'"),
)


def backup_folder(session, label):
    base = "backup-" + label
    folder, number = session.path / base, 2
    while folder.exists():
        folder = session.path / "{}-{}".format(base, number)
        number += 1
    return folder


def backups(session):
    """The backup folders of the session, oldest first."""
    if not session.path.is_dir():
        return []
    found = [folder for folder in session.path.iterdir() if folder.is_dir() and folder.name.startswith("backup-")]
    return sorted(found, key=lambda folder: (folder / "index.json").stat().st_mtime if (folder / "index.json").exists()
                  else folder.stat().st_mtime)


def before_backup(session):
    found = backups(session)
    first = [folder for folder in found if folder.name == "backup-before"]
    return first[0] if first else (found[0] if found else None)


def cmd_backup(ctx):
    args = ctx.args
    if args.action == "diff":
        found = backups(ctx.session)
        if len(args.names) == 2:
            pair = [ctx.session.path / name for name in args.names]
        elif len(found) >= 2:
            pair = [before_backup(ctx.session), found[-1]]
        else:
            ctx.say("Hacen falta dos copias (backup y luego backup --label after).")
            return 1
        lines = backup_diff(*pair)
        ctx.say("Cambios de {} a {}: {}".format(pair[0].name, pair[1].name, len(lines) or "ninguno"))
        for line in lines:
            ctx.say("  " + line)
        return 0
    folder = backup_folder(ctx.session, args.label)
    folder.mkdir(parents=True)
    ctx.say("Copia de seguridad, solo lectura, en {}".format(folder))
    index, failed = [], []
    for name, command in BACKUP:
        started = time.time()
        result = ctx.device.shell(command, timeout=240, quiet=True)
        text = result.out + ("\n# stderr:\n" + result.err if result.err.strip() else "")
        (folder / name).write_text(text, encoding="utf-8")
        index.append({"file": name, "command": command, "exit": result.code, "bytes": len(result.data),
                      "seconds": round(time.time() - started, 2)})
        ctx.session.log("backup {}: exit {}, {} bytes".format(name, result.code, len(result.data)))
        if result.code != 0 and name not in ("kodi-pid.txt", "kodi-jsonrpc-tcp.txt", "freezer.txt", "launcherx.txt"):
            failed.append(name)
    displays = re.findall(r"^Display (\d+)", read_text(folder / "surfaceflinger-displays.txt"), re.M)
    for display in displays:
        result = ctx.device.call(["exec-out", "dumpsys SurfaceFlinger --edid " + display], quiet=True)
        (folder / "edid-{}.bin".format(display)).write_bytes(result.data)
        (folder / "edid-{}.txt".format(display)).write_text("\n".join(edid_summary(result.data)) + "\n", encoding="utf-8")
        index.append({"file": "edid-{}.bin".format(display), "exit": result.code, "bytes": len(result.data)})
    (folder / "index.json").write_text(json.dumps(index, indent=1), encoding="utf-8")
    for line in backup_facts(folder):
        ctx.say("  " + line)
    if failed:
        ctx.say("  Sin respuesta útil: " + ", ".join(failed) + " (ver tvnight.log)")
    return 0


def backup_facts(folder):
    folder = Path(folder)
    installed = parse_pm_list(read_text(folder / "packages-f.txt"))
    disabled = parse_pm_list(read_text(folder / "packages-d.txt"))
    home = parse_components(read_text(folder / "home-default.txt"))
    roles = parse_role_holders(read_text(folder / "role-home.txt"))
    access = read_text(folder / "accessibility-settings.txt").splitlines()
    services = parse_accessibility(access[0]) if access else []
    pong = "pong" in read_text(folder / "kodi-jsonrpc-tcp.txt")
    pid = read_text(folder / "kodi-pid.txt").strip().split()
    storage = re.search(r"MANAGE_EXTERNAL_STORAGE:\s*(\w+)", read_text(folder / "kodi-storage.txt"))
    front = re.search(r"topResumedActivity=\S+ \S+ (\S+)", read_text(folder / "front.txt"))
    edids = sorted(folder.glob("edid-*.txt"))
    return [
        "Paquetes: {} instalados, {} desactivados.".format(len(installed), len(disabled)),
        "Inicio (HOME): {}; rol HOME: {}.".format(home[-1] if home else "?", ", ".join(roles) or "nadie"),
        "Accesibilidad activa: {}.".format(", ".join(services) or "ninguna"),
        "Kodi: {}; JSON-RPC local (TCP 9090): {}; acceso a todos los archivos: {}.".format(
            "pid " + pid[0] if pid else "sin arrancar", "responde" if pong else "no responde",
            storage.group(1) if storage else "?"),
        "En pantalla: {}.".format(front.group(1) if front else "?"),
        "EDID: {} pantalla(s){}.".format(len(edids), " (" + ", ".join(e.name for e in edids) + ")" if edids else ""),
    ]


# ----- debloat ------------------------------------------------------------------------------------------

def cmd_debloat(ctx):
    args = ctx.args
    targets = debloat_targets(args.with_)
    if args.action == "plan":
        return debloat_plan(ctx, targets)
    if args.action == "check":
        return debloat_check(ctx)
    if args.action == "restore":
        return run_restore(ctx, "debloat")
    return debloat_apply(ctx, targets)


def debloat_plan(ctx, targets):
    folder = before_backup(ctx.session)
    if not folder:
        ctx.say("No hay copia en esta sesión: python tools/tvnight.py backup")
        return 1
    states = debloat_states(targets, parse_pm_list(read_text(folder / "packages-f.txt")),
                            parse_pm_list(read_text(folder / "packages-d.txt")))
    words = {"enabled": "activo -> se desactiva", "disabled": "ya desactivado -> nada", "missing": "no está -> nada"}
    ctx.say("Debloat, según {} (lote A{}):".format(folder.name, " + " + ", ".join(args_b(targets)) if args_b(targets) else ""))
    for package in targets:
        ctx.say("  {:52} {}".format(package, words[states[package]]))
    todo = [package for package in targets if states[package] == "enabled"]
    ctx.say("Lote B, solo si lo pides con --with: " + ", ".join(sorted(DEBLOAT_B)))
    ctx.say("Nunca: launcherx, setupwraith, katniss, tv.remote.service, mediashell, vending, gms, gsf, tv.settings,"
            " dfuservice, providers.")
    if todo:
        ctx.say("Con --yes, por paquete: pm list packages <p>, pm list packages -d <p>, pm disable-user --user 0 <p>;"
                " al final sync y pm list packages -d. Deshacer: pm enable --user 0 <p> (restore-debloat.sh).")
    return 0


def args_b(targets):
    return [name for name, package in DEBLOAT_B.items() if package in targets]


def live_states(ctx, targets):
    states = {}
    for package in targets:
        installed = parse_pm_list(ctx.device.shell("pm list packages " + package).out)
        if package not in installed:
            states[package] = "missing"
            continue
        disabled = parse_pm_list(ctx.device.shell("pm list packages -d " + package).out)
        states[package] = "disabled" if package in disabled else "enabled"
    return states


def debloat_apply(ctx, targets):
    ctx.dry_note()
    states = live_states(ctx, targets)
    todo = [package for package in targets if states[package] == "enabled"]
    for package in targets:
        if states[package] != "enabled":
            ctx.say("  {}: {}".format(package, "ya desactivado" if states[package] == "disabled" else "no está"))
    if not todo:
        ctx.say("Nada que desactivar.")
        return 0
    before = parse_pm_list(ctx.device.shell("pm list packages -d").out)
    ids = {}
    if ctx.writes:
        (ctx.session.path / "debloat-disabled-before-{}.txt".format(ctx.session.run)).write_text(
            "\n".join(sorted(before)) + "\n", encoding="utf-8")
        for package in todo:
            ids[package] = ctx.session.journal.plan(ctx.session.run, "debloat", "packages", package,
                                                    ["pm disable-user --user 0 " + package],
                                                    [{"shell": "pm enable --user 0 " + package}], "enabled")
        script = restore_script(ctx.session, "debloat")
        ctx.say("Deshacer escrito antes de tocar nada: {}".format(script))
    done = []
    for package in todo:
        if ctx.writes:
            ctx.session.journal.mark(ids[package], "applying")
        result = ctx.device.shell("pm disable-user --user 0 " + package, write=True)
        ok = result.dry or "disabled-user" in result.out
        if ctx.writes:
            ctx.session.journal.mark(ids[package], "done", ok, result.out.strip() or result.err.strip())
        if not result.dry:
            ctx.say("  {}: {}".format(package, "desactivado" if ok else "FALLO: " + (result.out + result.err).strip()[:200]))
        if not ok:
            ctx.say("Paro aquí. Lo ya desactivado se deshace con: python tools/tvnight.py debloat restore --yes")
            return 1
        done.append(package)
    ctx.device.shell("sync", write=True)
    if not ctx.writes:
        return 0
    compare_disabled(ctx, before, set(done))
    if ctx.args.reboot:
        reboot_and_compare(ctx, set(before) | set(done))
    return 0


def compare_disabled(ctx, before, expected_new):
    after = set(parse_pm_list(ctx.device.shell("pm list packages -d").out))
    new = after - set(before)
    missing = expected_new - after
    extra = new - expected_new
    ctx.say("pm list packages -d: {} antes, {} ahora; nuevos: {}.".format(len(before), len(after), len(new)))
    if missing:
        ctx.say("  OJO, siguen activos: " + ", ".join(sorted(missing)))
    if extra:
        ctx.say("  OJO, desactivados sin ser nuestros: " + ", ".join(sorted(extra)))
    if not missing and not extra:
        ctx.say("  Coinciden con lo previsto.")
    return after


def reboot_and_compare(ctx, expected):
    ctx.say("sync hecho; espero 15 s antes de reiniciar.")
    time.sleep(15)
    ctx.device.call(["reboot"], write=True, timeout=60)
    ctx.say("Reiniciando el Google TV; espero a que vuelva (hasta 4 min).")
    deadline = time.time() + 240
    time.sleep(20)
    while time.time() < deadline:
        try:
            ctx.device.runner([ctx.device.adb, "connect", ctx.device.address], 20)
            if ctx.device.shell("getprop sys.boot_completed").out.strip() == "1":
                break
        except TvUnreachable:
            pass
        time.sleep(5)
    else:
        ctx.say("No ha vuelto en 4 min: comprueba la tele y repite debloat check.")
        return
    after = set(parse_pm_list(ctx.device.shell("pm list packages -d").out))
    ctx.say("Tras reiniciar: {} desactivados; {}".format(
        len(after), "coinciden con lo previsto." if after == set(expected) else
        "difieren: faltan {} / sobran {}".format(sorted(set(expected) - after), sorted(after - set(expected)))))
    ctx.say("Kodi no arranca solo tras reiniciar (salvo con el companion de Inicio): python tools/dev.py front")


def debloat_check(ctx):
    folder = before_backup(ctx.session)
    before = set(parse_pm_list(read_text(folder / "packages-d.txt"))) if folder else set()
    ours = {entry["name"] for entry in ctx.session.journal.to_undo("debloat")}
    compare_disabled(ctx, before, ours)
    return 0


# ----- restore (any step) ------------------------------------------------------------------------------

def run_restore(ctx, step, parts=None):
    entries = ctx.session.journal.to_undo(step, parts)
    if not entries:
        ctx.say("Nada que deshacer en {}{}.".format(step, " (" + ", ".join(parts) + ")" if parts else ""))
        return 0
    ctx.dry_note()
    ctx.say("Deshago {} cambio(s) de {}, del más nuevo al más viejo:".format(len(entries), step))
    failed = 0
    kodi_touched = False
    for entry in entries:
        ok, details = True, []
        for action in entry["undo"]:
            if "kodi" in action:
                kodi_touched = True
                if not ctx.writes:
                    ctx.say("  (prueba) Kodi: {} {} = {}".format(action["kodi"], action.get("key") or action.get("addon"),
                                                                 json.dumps(action.get("value"))))
                    continue
                good, text = ctx.kodi.undo(action)
            elif "adb" in action:
                result = ctx.device.call(action["adb"], write=True)
                good, text = result.ok, result.out
            else:
                result = ctx.device.shell(action["shell"], write=True)
                good, text = result.ok and not re.search(r"Exception|Error:|Failure", result.out), result.out + result.err
            ok = ok and good
            details.append(text.strip()[:200])
        if ctx.writes:
            ctx.session.journal.mark(entry["id"], "undone", ok, " | ".join(details))
            ctx.say("  {} {}".format(entry["name"], "devuelto a {}".format(json.dumps(entry.get("before"), ensure_ascii=False))
                                     if ok else "FALLO: " + " | ".join(details)))
        failed += 0 if ok else 1
    if ctx.writes:
        restore_script(ctx.session, step)
        if kodi_touched:
            ctx.kodi.clean_restart()
        if step == "debloat":
            ctx.device.shell("sync", write=True)
    return 1 if failed else 0


# ----- the Streamer's settings -------------------------------------------------------------------------

def cmd_settings(ctx):
    args = ctx.args
    if args.action == "restore":
        return run_restore(ctx, "settings")
    items = select_items(args.with_, split_names(args.only), split_names(args.skip))
    if args.action == "plan":
        return settings_plan(ctx, items)
    return settings_apply(ctx, items, check_only=args.action == "check")


def split_names(values):
    return [name for value in values or () for name in value.split(",") if name]


def settings_plan(ctx, items):
    folder = before_backup(ctx.session)
    if not folder:
        ctx.say("No hay copia en esta sesión: python tools/tvnight.py backup")
        return 1
    current = current_from_backup(folder)
    ctx.say("Ajustes del Google TV por adb (plan.md, sección 4), según {}:".format(folder.name))
    show_rows(ctx, settings_rows(items, current))
    show_checks(ctx, current)
    ctx.say("Opcionales con --with: animations (4.4.3), resolution (4.1.1), surround-manual (4.2.2, solo si hace falta).")
    ctx.say("Con --yes: cada valor se lee justo antes de escribirlo y su deshacer se apunta antes (restore-settings.sh).")
    return 0


def show_rows(ctx, rows):
    words = {"change": "->", "same": "= ya está", "unknown": "? no se pudo leer"}
    for item, value, action in rows:
        ctx.say("  {:5} {:46} {:>10} {} {}".format(item.ref, item.key, str(value), words[action],
                                                   item.target if action == "change" else ""))
        ctx.say("        " + item.note)


def show_checks(ctx, current):
    ctx.say("Solo se miran (se cambian en la tele):")
    for key, value, ok, note in check_rows(current):
        ctx.say("  {} {:44} {:>8}  {}".format("OK" if ok else "!!", key, str(value), "" if ok else note))
    for line in UI_ONLY:
        ctx.say("  -- " + line)


def read_live(ctx, items):
    current = {}
    for item in items:
        result = ctx.device.shell(item.read_command())
        current[item.key] = item.parse(result.out) if result.ok or item.kind == "settings" else None
    for key, _, _ in CHECKS:
        namespace, _, name = key.partition("/")
        current[key] = ctx.device.shell("settings get {} {}".format(namespace, name)).out.strip() or "null"
    return current


def settings_apply(ctx, items, check_only=False):
    if not check_only:
        ctx.dry_note()
    current = read_live(ctx, items)
    rows = settings_rows(items, current)
    show_rows(ctx, rows)
    if check_only:
        show_checks(ctx, current)
        return 0
    changes = [(item, value) for item, value, action in rows if action == "change"]
    if not changes:
        ctx.say("Nada que cambiar.")
        show_checks(ctx, current)
        return 0
    effective = None
    if any(item.name == "match_content_frame_rate" and value == "null" for item, value in changes):
        effective = parse_match_pref(ctx.device.shell("cmd display get-match-content-frame-rate-pref").out)
    ids = {}
    if ctx.writes:
        for item, value in changes:
            ids[item.key] = ctx.session.journal.plan(ctx.session.run, "settings", item.kind, item.key,
                                                     [item.write_command()], item.undo(value, effective), value)
        ctx.say("Deshacer escrito antes de tocar nada: {}".format(restore_script(ctx.session, "settings")))
    failed = 0
    for item, value in changes:
        if ctx.writes:
            ctx.session.journal.mark(ids[item.key], "applying")
        result = ctx.device.shell(item.write_command(), write=True)
        if result.dry:
            continue
        after = item.parse(ctx.device.shell(item.read_command()).out)
        ok = result.ok and values_equal(after, item.target)
        ctx.session.journal.mark(ids[item.key], "done", ok, "{} | now {}".format((result.out + result.err).strip(), after))
        ctx.say("  {}: {} -> {}{}".format(item.key, value, after, "" if ok else "  FALLO: " + (result.out + result.err).strip()[:200]))
        if not ok:
            failed += 1
            ctx.say("Paro aquí. Para deshacer lo ya cambiado: python tools/tvnight.py settings restore --yes")
            return 1
    if ctx.writes:
        ctx.say("Hecho: {} cambio(s). Tras tocar el sonido hay que reiniciar Kodi: lo hace el paso kodi.".format(
            len(changes) - failed))
    show_checks(ctx, current)
    return 0


# ----- Kodi: dev.py kodisettings, the add-ons, a clean restart ------------------------------------------

class KodiSide(object):
    """Kodi on the TV through dev.py: JSON-RPC, the dev bridge, kodisettings, push, restart. dev.py's own
    output (English) goes to the session's log; dev.py exits on errors, which come back as False."""

    def __init__(self, session):
        import dev
        self.dev = dev
        self.session = session
        if dev.TARGET is None:
            dev.TARGET = dev.Tv()

    def quietly(self, function, *args):
        buffer = io.StringIO()
        ok = True
        try:
            with contextlib.redirect_stdout(buffer):
                value = function(*args)
        except SystemExit as error:
            ok, value = False, str(error)
            buffer.write("\nexit: {}".format(error))
        except Exception as error:  # a JSON-RPC or bridge failure: report it, keep the session going
            ok, value = False, "{}: {}".format(type(error).__name__, error)
            buffer.write("\nerror: " + value)
        self.session.log(buffer.getvalue())
        return ok, value, buffer.getvalue()

    def snapshot(self):
        """What kodisettings would set and what each is now, the add-on settings it touches, versioncheck."""
        dev = self.dev
        kodisettings = dev.kodisettings_module()
        wanted = dev.wanted_settings(kodisettings)
        addons = dev.installed_addons()
        extra = [(addon, key, value) for addon, key, value in dev.addon_settings(kodisettings) if addon in addons]
        return {
            "wanted": wanted,
            "current": {key: dev.get_kodi_setting(key) for _, key, _ in wanted},
            "extra": [(addon, key, value, dev.bridge_value(dev.bridge("getsetting", addon, key)))
                      for addon, key, value in extra],
            "versioncheck": addons.get(kodisettings.VERSIONCHECK),
            "versioncheck_id": kodisettings.VERSIONCHECK,
            "passthrough_device": kodisettings.PASSTHROUGH_DEVICE,
            "device_now": dev.get_kodi_setting(kodisettings.PASSTHROUGH_DEVICE),
        }

    def versions(self):
        found = self.dev.rpc("Addons.GetAddons", {"properties": ["version", "enabled"]}).get("addons", [])
        return {addon["addonid"]: addon.get("version") for addon in found}

    def apply(self):
        return self.quietly(self.dev.cmd_kodisettings, "apply")

    def push(self, addon_ids):
        return self.quietly(self.dev.cmd_push, *addon_ids)

    def clean_restart(self):
        ok, _, _ = self.quietly(self.dev.cmd_restart)
        if ok:
            ok, _, _ = self.quietly(self.dev.wait_for_rpc, 120)
        return ok

    def status(self):
        return self.quietly(self.dev.cmd_status)[2]

    def setting(self, key):
        return self.dev.get_kodi_setting(key)

    def undo(self, action):
        dev = self.dev
        if action["kodi"] == "setting":
            ok, value, text = self.quietly(dev.rpc, "Settings.SetSettingValue", {"setting": action["key"], "value": action["value"]})
        elif action["kodi"] == "addon":
            ok, value, text = self.quietly(dev.bridge, "setting", action["addon"], action["key"], action["value"])
        else:
            ok, value, text = self.quietly(dev.rpc, "Addons.SetAddonEnabled", {"addonid": action["addon"],
                                                                               "enabled": action["value"]})
        return ok, text


def git(*args):
    done = subprocess.run(["git", "-C", str(REPO)] + list(args), capture_output=True, text=True)
    return done.stdout.strip()


def local_versions():
    found = {}
    for addon_id in ADDONS:
        match = re.search(r'<addon[^>]*\sversion="([^"]+)"', read_text(REPO / "addons" / addon_id / "addon.xml"))
        found[addon_id] = match.group(1) if match else "?"
    return found


def kodi_undo_actions(snapshot):
    """Undo for kodisettings: each Kodi setting it changes, back to what it is now."""
    actions = []
    for group, key, value in snapshot["wanted"]:
        now = snapshot["current"].get(key)
        if now is not None and now != value:
            actions.append({"kodi": "setting", "key": key, "value": now})
    device = snapshot.get("device_now")
    if device is not None:
        actions.append({"kodi": "setting", "key": snapshot["passthrough_device"], "value": device})
    for addon, key, value, now in snapshot["extra"]:
        if now != value:
            actions.append({"kodi": "addon", "addon": addon, "key": key, "value": now})
    if snapshot.get("versioncheck"):
        actions.append({"kodi": "enabled", "addon": snapshot["versioncheck_id"], "value": True})
    return actions


def cmd_kodi(ctx):
    args = ctx.args
    if args.action == "restore":
        return run_restore(ctx, "kodi")
    branch, commit = git("rev-parse", "--abbrev-ref", "HEAD"), git("rev-parse", "--short", "HEAD")
    dirty = git("status", "--porcelain", "--", "addons")
    ctx.say("Repo: {} en {}{}.".format(branch, commit, ", con cambios sin confirmar en addons/" if dirty else ""))
    if (branch != "main" or dirty) and not args.any_branch:
        ctx.say("Los add-ons van desde main y limpio: cámbiate a main (o --any-branch si lo quieres así).")
        return 1
    ctx.dry_note()
    kodi = ctx.kodi
    try:
        snapshot = kodi.snapshot()
        installed = kodi.versions()
    except (SystemExit, Exception) as error:  # dev.py exits when Kodi or the bridge do not answer
        ctx.session.log("kodi snapshot failed: {}".format(error))
        ctx.say("Kodi no responde por JSON-RPC o el puente ({}). ¿Kodi delante? python tools/dev.py front".format(
            str(error)[:120]))
        return 1
    changes = [(key, snapshot["current"].get(key), value) for _, key, value in snapshot["wanted"]
               if snapshot["current"].get(key) != value]
    ctx.say("Ajustes de Kodi que cambiará dev.py kodisettings: {}".format(len(changes) or "ninguno"))
    for key, now, value in changes:
        ctx.say("  {:40} {} -> {}".format(key, json.dumps(now), json.dumps(value)))
    for addon, key, value, now in snapshot["extra"]:
        if now != value:
            ctx.say("  {} {}: {} -> {}".format(addon, key, json.dumps(now), json.dumps(value)))
    local = local_versions()
    ctx.say("Add-ons desde {} ({}):".format(branch, commit))
    for addon_id in ADDONS:
        ctx.say("  {:24} en la tele {:10} -> {}".format(addon_id, installed.get(addon_id) or "(no)", local[addon_id]))
    if not ctx.writes:
        ctx.say("  (prueba) python tools/dev.py kodisettings")
        ctx.say("  (prueba) python tools/dev.py push " + " ".join(ADDONS))
        ctx.say("  (prueba) reinicio limpio de Kodi: Application.Quit (guarda sus ajustes), espera, force-stop, arranque")
        ctx.say("  (prueba) python tools/dev.py status")
        return 0
    ident = ctx.session.journal.plan(ctx.session.run, "kodi", "settings", "kodisettings", ["dev.py kodisettings"],
                                     kodi_undo_actions(snapshot),
                                     {key: now for key, now, _ in changes})
    (ctx.session.path / "kodi-before-{}.json".format(ctx.session.run)).write_text(json.dumps(
        {"settings": snapshot["current"], "addons": [list(row) for row in snapshot["extra"]],
         "versions": installed}, indent=1, ensure_ascii=False), encoding="utf-8")
    ctx.say("Deshacer escrito antes de tocar nada: {}".format(restore_script(ctx.session, "kodi")))
    ctx.session.journal.mark(ident, "applying")
    ok, _, _ = kodi.apply()
    ctx.session.journal.mark(ident, "done", ok)
    ctx.say("dev.py kodisettings: {}".format("hecho" if ok else "FALLO (ver tvnight.log)"))
    if not ok:
        return 1
    ok, _, text = kodi.push(ADDONS)
    pushed = re.findall(r"^(\S+): done in", text, re.M)
    ctx.say("Add-ons instalados: {} de {}{}".format(len(pushed), len(ADDONS), "" if ok else " (FALLO: ver tvnight.log)"))
    ctx.say("Reinicio limpio: Kodi guarda sus ajustes al salir (un force-stop sin más los perdería).")
    if not kodi.clean_restart():
        ctx.say("Kodi no ha vuelto a responder: python tools/dev.py front, y luego python tools/dev.py status")
        return 1
    wrong = []
    for _, key, value in snapshot["wanted"]:
        now = kodi.setting(key)
        if now is not None and now != value:
            wrong.append("{} = {} (quería {})".format(key, json.dumps(now), json.dumps(value)))
    ctx.say("Tras el reinicio: {}".format("todos los ajustes de kodisettings siguen puestos." if not wrong else
                                          "no han quedado: " + "; ".join(wrong)))
    ctx.say(kodi.status().strip())
    return 0 if ok and not wrong else 1


# ----- the companion APK -------------------------------------------------------------------------------

def default_apk():
    common = git("rev-parse", "--path-format=absolute", "--git-common-dir")
    main_checkout = Path(common).parent if common else REPO
    for base in (main_checkout.parent, REPO.parent):
        candidate = base / "kodyfin-launcher" / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
        if candidate.exists():
            return candidate
    return None


def apk_facts(path):
    path = Path(path)
    with zipfile.ZipFile(path) as archive:
        names = set(archive.namelist())
    if "AndroidManifest.xml" not in names or not any(name.startswith("classes") for name in names):
        raise SystemExit("No parece un APK: " + str(path))
    return {"size": path.stat().st_size, "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}


def installed_companion(ctx):
    return COMPANION in parse_pm_list(ctx.device.shell("pm list packages " + COMPANION).out)


def companion_version(ctx):
    match = re.search(r"versionName=(\S+)", ctx.device.shell("dumpsys package {} | grep -m1 versionName".format(COMPANION)).out)
    return match.group(1) if match else None


def listings_granted(ctx):
    text = ctx.device.shell("dumpsys package {} | grep {}".format(COMPANION, TV_LISTINGS)).out
    return "granted=true" in text


def cmd_companion(ctx):
    action = ctx.args.action
    if action == "undo":
        part = ctx.args.part or "all"
        parts = None if part == "all" else [part]
        return run_restore(ctx, "companion", parts)
    if action == "check":
        return companion_check(ctx)
    if action != "install" and not installed_companion(ctx) and ctx.writes:
        ctx.say("El companion no está instalado: python tools/tvnight.py companion install --yes")
        return 1
    return {"install": companion_install, "sync": companion_sync, "home1": companion_home1,
            "home2": companion_home2}[action](ctx)


def companion_check(ctx):
    home = parse_components(ctx.device.shell("cmd package resolve-activity --brief " + HOME_QUERY).out)
    roles = parse_role_holders(ctx.device.shell("cmd role get-role-holders --user 0 " + ROLE_HOME).out)
    services = ctx.device.shell("settings get secure enabled_accessibility_services").out
    front = re.search(r"topResumedActivity=\S+ \S+ (\S+)",
                      ctx.device.shell("dumpsys activity activities | grep -E 'topResumedActivity'").out)
    installed = installed_companion(ctx)
    ctx.say("Companion: {}.".format("instalado, versión " + str(companion_version(ctx)) if installed else "no instalado"))
    if installed:
        ctx.say("READ_TV_LISTINGS: {}.".format("concedido" if listings_granted(ctx) else "no concedido"))
    ctx.say("Inicio (HOME): {}; rol HOME: {}.".format(home[-1] if home else "?", ", ".join(roles) or "nadie"))
    ctx.say("Accesibilidad activa: {}.".format(", ".join(parse_accessibility(services)) or "ninguna"))
    ctx.say("En pantalla: {}.".format(front.group(1) if front else "?"))
    return 0


def companion_install(ctx):
    apk = Path(ctx.args.apk) if ctx.args.apk else default_apk()
    if not apk or not apk.exists():
        ctx.say("No encuentro el APK: dalo con --apk (kodyfin-launcher: tools\\gradle.ps1 assembleRelease).")
        return 1
    facts = apk_facts(apk)
    ctx.session.log("APK {} ({} bytes, sha256 {})".format(apk, facts["size"], facts["sha256"]))
    ctx.dry_note()
    was = installed_companion(ctx)
    ctx.say("APK: {} ({} KB). En la tele: {}.".format(apk.name, facts["size"] // 1024,
                                                     "ya instalado, versión " + str(companion_version(ctx)) if was else "no está"))
    undo = [{"shell": "pm uninstall " + COMPANION}]
    if was:
        old = ctx.device.shell("pm path " + COMPANION).out
        paths = re.findall(r"package:(\S+)", old)
        if paths:
            local = ctx.session.folder("companion") / "companion-before-{}.apk".format(ctx.session.run)
            ctx.device.call(["pull", paths[0], str(local)])
            undo = [{"adb": ["push", str(local), APK_ON_TV]}, {"shell": "pm install -r -d " + APK_ON_TV},
                    {"shell": "rm -f " + APK_ON_TV}]
    ident = None
    if ctx.writes:
        ident = ctx.session.journal.plan(ctx.session.run, "companion", "install", COMPANION,
                                         ["adb push", "pm install -r"], undo, "installed" if was else "absent")
        ctx.say("Deshacer escrito antes de tocar nada: {}".format(restore_script(ctx.session, "companion")))
        ctx.session.journal.mark(ident, "applying")
    ctx.device.call(["push", str(apk), APK_ON_TV], write=True, timeout=300)
    result = ctx.device.shell("pm install -r " + APK_ON_TV, write=True, timeout=300)
    ctx.device.shell("rm -f " + APK_ON_TV, write=True)
    if result.dry:
        return 0
    ok = "Success" in result.out and installed_companion(ctx)
    ctx.session.journal.mark(ident, "done", ok, result.out.strip() + result.err.strip())
    ctx.say("Companion: {}".format("instalado, versión " + str(companion_version(ctx)) if ok else
                                   "FALLO: " + (result.out + result.err).strip()[:300]))
    return 0 if ok else 1


def companion_sync(ctx):
    ctx.dry_note()
    granted = listings_granted(ctx) if installed_companion(ctx) else False
    ident = None
    if ctx.writes and not granted:
        ident = ctx.session.journal.plan(ctx.session.run, "companion", "sync", TV_LISTINGS,
                                         ["pm grant {} {}".format(COMPANION, TV_LISTINGS)],
                                         [{"shell": "pm revoke {} {}".format(COMPANION, TV_LISTINGS)}], "not granted")
        restore_script(ctx.session, "companion")
        ctx.session.journal.mark(ident, "applying")
    if not granted:
        result = ctx.device.shell("pm grant {} {}".format(COMPANION, TV_LISTINGS), write=True)
        if ident:
            ctx.session.journal.mark(ident, "done", result.ok, result.out + result.err)
    since = ctx.device.shell("date +'%m-%d %H:%M:%S.000'").out.strip()
    result = ctx.device.shell("am start -n {}/.SyncActivity".format(COMPANION), write=True)
    if result.dry:
        ctx.say("  (prueba) espero 8 s y leo logcat -s KodyfinHome (solo recuentos)")
        return 0
    time.sleep(8)
    log = ctx.device.shell("logcat -d -v time -T {} -s KodyfinHome:V".format(shlex.quote(since))).out
    (ctx.session.folder("companion") / "logcat-sync-{}.txt".format(ctx.session.run)).write_text(log, encoding="utf-8")
    keep, others = companion_counts(log)
    ctx.say("logcat KodyfinHome ({} línea(s) más sin mostrar):".format(others))
    for line in keep or ["(nada del companion todavía)"]:
        ctx.say("  " + line)
    counts = apps_json_counts(ctx.device.shell("cat {}/apps.json".format(COMPANION_FOLDER)).out)
    if counts:
        cards = ", ".join("{} {}".format(source, number) for source, number in sorted(counts["continue"].items()))
        ctx.say("apps.json: {} apps, Seguir viendo {}, YouTube {} vídeos, listados {}.".format(
            counts["apps"], cards or "0", counts["youtube"], "concedidos" if counts["listings"] else "no"))
    else:
        ctx.say("apps.json: todavía no está o no se puede leer.")
    return 0


def companion_home1(ctx):
    ctx.dry_note()
    home = parse_components(ctx.device.shell("cmd package resolve-activity --brief " + HOME_QUERY).out)
    roles = parse_role_holders(ctx.device.shell("cmd role get-role-holders --user 0 " + ROLE_HOME).out)
    ctx.say("Ahora: HOME {}; rol HOME {}.".format(home[-1] if home else "?", ", ".join(roles) or "nadie"))
    undo = []
    if home and not home[-1].startswith("android/") and not home[-1].startswith(COMPANION + "/"):
        undo.append({"shell": "cmd package set-home-activity --user 0 " + home[-1]})
    holders = [role for role in roles if role != COMPANION]
    if holders:
        undo.append({"shell": "cmd role add-role-holder --user 0 {} {}".format(ROLE_HOME, holders[0])})
    else:
        undo.append({"shell": "cmd role remove-role-holder --user 0 {} {}".format(ROLE_HOME, COMPANION)})
    ident = None
    if ctx.writes:
        ident = ctx.session.journal.plan(ctx.session.run, "companion", "home1", "HOME",
                                         ["cmd package set-home-activity " + COMPANION_HOME], undo,
                                         {"home": home[-1] if home else None, "roles": roles})
        ctx.say("Deshacer escrito antes de tocar nada: {}".format(restore_script(ctx.session, "companion")))
        ctx.session.journal.mark(ident, "applying")
    result = ctx.device.shell("cmd package set-home-activity --user 0 " + COMPANION_HOME, write=True)
    if result.dry:
        return 0
    home = parse_components(ctx.device.shell("cmd package resolve-activity --brief " + HOME_QUERY).out)
    roles = parse_role_holders(ctx.device.shell("cmd role get-role-holders --user 0 " + ROLE_HOME).out)
    took = bool(home) and home[-1].startswith(COMPANION + "/")
    ctx.session.journal.mark(ident, "done", result.ok, "{} | home {} | roles {}".format(result.out.strip(), home, roles))
    ctx.say("set-home-activity dijo: {}. Ahora: HOME {}; rol HOME {}.".format(
        (result.out + result.err).strip()[:120] or "(nada)", home[-1] if home else "?", ", ".join(roles) or "nadie"))
    ctx.say("Pulsa Inicio en el mando y mira: python tools/tvnight.py measure home. {}".format(
        "Si sale Google TV, el intento 1 no sirve: companion undo home1 --yes antes del intento 2." if took else
        "Android no lo ha tomado (lo esperado con launcherx activo): companion undo home1 --yes y el intento 2."))
    return 0


def companion_home2(ctx):
    if ctx.session.journal.applied("companion", "home1") and not ctx.args.keep_home1:
        ctx.say("El intento 1 sigue puesto. Deshazlo antes (companion undo home1 --yes) o usa --keep-home1.")
        return 1
    ctx.dry_note()
    before = ctx.device.shell("settings get secure enabled_accessibility_services").out.strip() or "null"
    enabled = ctx.device.shell("settings get secure accessibility_enabled").out.strip() or "null"
    value = merge_accessibility(before)
    ctx.say("Accesibilidad ahora: {} (activada: {}).".format(", ".join(parse_accessibility(before)) or "ninguna", enabled))
    if value == ":".join(parse_accessibility(before)) and enabled == "1":
        ctx.say("La redirección ya está activa.")
        return 0
    undo = [{"shell": "settings delete secure enabled_accessibility_services" if before == "null" else
             "settings put secure enabled_accessibility_services " + shlex.quote(before)},
            {"shell": "settings delete secure accessibility_enabled" if enabled == "null" else
             "settings put secure accessibility_enabled " + shlex.quote(enabled)}]
    ident = None
    if ctx.writes:
        ident = ctx.session.journal.plan(ctx.session.run, "companion", "home2", "accessibility",
                                         ["settings put secure enabled_accessibility_services ...",
                                          "settings put secure accessibility_enabled 1"], undo,
                                         {"enabled_accessibility_services": before, "accessibility_enabled": enabled})
        ctx.say("Deshacer escrito antes de tocar nada: {}".format(restore_script(ctx.session, "companion")))
        ctx.session.journal.mark(ident, "applying")
    first = ctx.device.shell("settings put secure enabled_accessibility_services " + shlex.quote(value), write=True)
    second = ctx.device.shell("settings put secure accessibility_enabled 1", write=True)
    if first.dry:
        return 0
    dump = ctx.device.shell("dumpsys accessibility").out
    (ctx.session.folder("companion") / "accessibility-{}.txt".format(ctx.session.run)).write_text(dump, encoding="utf-8")
    bound, filters = redirect_state(dump)
    ok = first.ok and second.ok and bound
    ctx.session.journal.mark(ident, "done", ok, "bound {} filters {}".format(bound, filters))
    ctx.say("Redirección: {}; filtra teclas: {}.".format("activa" if bound else "NO aparece en dumpsys accessibility",
                                                        {True: "SÍ (mal: corta la repetición)", False: "no",
                                                         None: "no lo sé (ver accessibility-*.txt)"}[filters]))
    ctx.say("Prueba: Inicio desde Kodyfin, Netflix y YouTube; mantener ◀/▶ y el volumen 5 s; la voz; los botones."
            " Medir: python tools/tvnight.py measure home")
    return 0 if ok else 1


def redirect_state(dump):
    """dumpsys accessibility -> (our service bound or enabled, whether it may filter keys: capability
    bit 8, CAN_REQUEST_FILTER_KEY_EVENTS; None when the dump does not say)."""
    names = ("com.kodyfin.home/.home.RedirectService", COMPANION_REDIRECT)
    bound = any(name in dump for name in names)
    filters = None
    for line in dump.splitlines():
        if any(name in line for name in names) or "Kodyfin Home" in line:
            match = re.search(r"capabilities=(\d+)", line)
            if match:
                filters = bool(int(match.group(1)) & 8)
    return bound, filters


# ----- measurements ------------------------------------------------------------------------------------

PROMPTS = {
    "home": ("Pulsa Inicio (la casita) una vez, desde una página de Kodyfin o desde otra app.", 15),
    "netflix": ("Abre Netflix con su botón, espera 15 s dentro y luego pulsa Inicio una vez.", 45),
    "jank": ("En Inicio, con calma (una por segundo): Abajo seis veces y luego Arriba seis veces.", 25),
}


def cmd_measure(ctx):
    args = ctx.args
    if args.kind == "report":
        if not args.log:
            ctx.say("measure report <log> [--as home|netflix|jank]")
            return 1
        kind = args.as_kind or next((k for k in ("home", "netflix", "jank") if k in Path(args.log).name), "jank")
        tvprobe.measure_report(args.log, kind, out=ctx.say)
        return 0
    if args.kind == "cpu":
        return measure_cpu(ctx)
    prompt, seconds = PROMPTS[args.kind]
    seconds = args.seconds or seconds
    if args.send_keys and args.kind != "jank":
        ctx.say("--send-keys solo vale para jank.")
        return 1
    if args.send_keys and not ctx.writes:
        ctx.say("--send-keys mueve el foco en la tele: hace falta --yes. (prueba) Input.Down x6, Input.Up x6, cada 0,6 s")
        return 0
    path = ctx.session.folder("measure") / "{}-{}{}.log".format(time.strftime("%Y%m%d-%H%M%S"), args.kind,
                                                                 "-" + args.label if args.label else "")
    ctx.device.shell("echo ok")  # adb connects again here if it has to: the streams below do not
    ctx.session.log("measure {} -> {}".format(args.kind, path))
    sender = make_sender(ctx) if args.send_keys else None

    def ready():
        ctx.say("Grabando {:.0f} s (solo lectura){}".format(seconds, ": envío las teclas." if args.send_keys else
                                                             ". Ahora: " + prompt))
    tvprobe.record_measure(adb_argv(), path, seconds, "prompt " + args.kind, logcat=args.kind != "jank", sender=sender,
                           ready=ready)
    result = tvprobe.measure_report(path, args.kind, out=ctx.say)
    keep = {key: value for key, value in result.items() if key != "rows"}
    if "latency" in keep:
        keep["latency"] = dict(keep["latency"])
    path.with_suffix(".json").write_text(json.dumps(keep, indent=1, default=str), encoding="utf-8")
    return 0


def make_sender(ctx):
    def send(recorder):
        sample = tvprobe.clock_sample(adb_argv())
        if sample:
            recorder.write("S", "{:.6f} {:.6f} {:.4f}".format(*sample))
        kodi = ctx.kodi
        for name in ["Input.Down"] * 6 + ["Input.Up"] * 6:
            recorder.write("N", "sent " + name)
            kodi.dev.rpc(name)
            time.sleep(0.6)
    return send


def measure_cpu(ctx):
    seconds = ctx.args.seconds or 10
    command = ("p=$(pidof -s {kodi}); [ -n \"$p\" ] || exit 3; i=0; while [ $i -le {n} ]; do "
               "echo \"$(cut -d' ' -f1 /proc/uptime) $(cut -d' ' -f14,15 /proc/$p/stat)\"; sleep 1; i=$((i + 1)); done"
               ).format(kodi=KODI, n=int(seconds))
    result = ctx.device.shell(command, timeout=seconds + 30)
    if result.code == 3:
        ctx.say("Kodi no está en marcha.")
        return 1
    values = tvprobe.cpu_from_samples(result.out)
    if not values:
        ctx.say("No pude leer la CPU de Kodi.")
        return 1
    ctx.say("CPU de Kodi sin tocar nada, {} s: media {:.0f} %, mín. {:.0f}, máx. {:.0f} (100 % = un núcleo).".format(
        len(values), sum(values) / len(values), min(values), max(values)))
    return 0


# ----- the probe ---------------------------------------------------------------------------------------

def spawn_detached(argv, log_path):
    """A process that outlives this one (and the terminal that started it)."""
    kwargs = {"stdin": subprocess.DEVNULL, "stdout": open(log_path, "ab"), "stderr": subprocess.STDOUT,
              "close_fds": True, "env": dict(os.environ, PYTHONIOENCODING="utf-8")}
    if os.name == "nt":
        flags = subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.DETACHED_PROCESS
        try:
            return subprocess.Popen(argv, creationflags=flags | subprocess.CREATE_BREAKAWAY_FROM_JOB, **kwargs)
        except OSError:
            return subprocess.Popen(argv, creationflags=flags, **kwargs)
    return subprocess.Popen(argv, start_new_session=True, **kwargs)


def probe_logs(session):
    folder = session.path / "probe"
    return sorted(folder.glob("*.log")) if folder.is_dir() else []


def cmd_probe(ctx):
    args = ctx.args
    folder = ctx.session.path / "probe"
    state = folder / "recorder.json"
    if args.action == "report":
        logs = [Path(args.log)] if args.log else [log for log in probe_logs(ctx.session) if log.name != "recorder.log"]
        if not logs:
            ctx.say("No hay grabaciones en esta sesión.")
            return 1
        lines = []

        def out(text=""):
            lines.append(text)
            ctx.say(text)
        tvprobe.probe_report(logs[-1], args.idle, out=out)
        logs[-1].with_suffix(".report.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
        return 0
    if args.action == "status":
        if not state.exists():
            ctx.say("La sonda no está grabando.")
            return 0
        info = json.loads(state.read_text(encoding="utf-8"))
        size = Path(info["log"]).stat().st_size if Path(info["log"]).exists() else 0
        ctx.say("La sonda graba desde {} en {} ({} KB).".format(info["started"], info["log"], size // 1024))
        return 0
    if args.action == "stop":
        (folder / "stop").parent.mkdir(parents=True, exist_ok=True)
        (folder / "stop").write_text("stop\n", encoding="utf-8")
        ctx.device.shell("touch " + tvprobe.STOP_FILE, write=True, own=True)
        for _ in range(20):
            if not state.exists():
                break
            time.sleep(1)
        ctx.say("Sonda parada{}. Informe: python tools/tvnight.py probe report".format(
            "" if not state.exists() else " (el proceso aún no ha confirmado; mira probe status)"))
        return 0
    if state.exists():
        ctx.say("Ya hay una sonda grabando (probe status / probe stop).")
        return 1
    hours = args.hours
    ctx.dry_note()
    ctx.device.shell("mkdir -p {} && rm -f {}".format(tvprobe.DEV_DIR, tvprobe.STOP_FILE), write=True)
    if not ctx.writes:
        ctx.say("  (prueba) en la tele, solo lectura, {} h: el bucle de contadores, getevent -lt,"
                " SurfaceFlinger --latency cada segundo, tail -F de kodi.log".format(hours))
        return 0
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "stop").unlink(missing_ok=True)
    log = folder / "{}.log".format(time.strftime("%Y%m%d-%H%M%S"))
    if args.foreground:
        ctx.say("Grabando en primer plano (Ctrl+C o probe stop para acabar): {}".format(log))
        tvprobe.record_probe(adb_argv(), log, hours, folder / "stop", say=ctx.say)
        return 0
    argv = [sys.executable, str(Path(__file__).resolve().parent / "tvnight.py"), "probe", "record", str(log),
            "--hours", str(hours), "--session", ctx.session.path.name]
    proc = spawn_detached(argv, folder / "recorder.log")
    state.write_text(json.dumps({"pid": proc.pid, "log": str(log), "started": time.strftime("%H:%M")}), encoding="utf-8")
    ctx.say("Sonda grabando en segundo plano (pid {}), {} h como mucho: {}".format(proc.pid, hours, log))
    ctx.say("Deja la tele quieta 30 min o más con Kodyfin en Inicio; luego unas teclas (seis Abajo, seis Arriba),"
            " y: python tools/tvnight.py probe stop, probe report")
    return 0


def probe_record(ctx):
    """The background half of probe start: records until the hours pass or probe stop."""
    folder = ctx.session.path / "probe"
    try:
        tvprobe.record_probe(adb_argv(), ctx.args.log, ctx.args.hours, folder / "stop", say=ctx.session.log)
    finally:
        (folder / "recorder.json").unlink(missing_ok=True)
        (folder / "stop").unlink(missing_ok=True)
    return 0


# ----- the TV's apps -------------------------------------------------------------------------------------

def cmd_apps(ctx):
    components = parse_components(ctx.device.shell("cmd package query-activities --brief " + LEANBACK_QUERY).out)
    paths = parse_pm_list(ctx.device.shell("pm list packages -f").out)
    labels = {}
    text = ctx.device.shell("cat {}/apps.json 2>/dev/null".format(COMPANION_FOLDER)).out
    try:
        labels = {app["package"]: app.get("label") for app in json.loads(text).get("apps") or []}
    except (ValueError, AttributeError, KeyError, TypeError):
        pass
    rows = apps_rows(components, paths, labels)
    ctx.say("Apps de la tele ({}), las instaladas primero{}:".format(
        len(rows), "" if labels else "; sin apps.json del companion, los nombres son los que conozco"))
    for row in rows:
        ctx.say("  {:22} {:44} {}".format(row["label"] or "?", row["package"], "sistema" if row["system"] else ""))
    (ctx.session.path / "apps-{}.json".format(ctx.session.run)).write_text(json.dumps(rows, indent=1, ensure_ascii=False),
                                                                           encoding="utf-8")
    return 0


# ----- command line ---------------------------------------------------------------------------------------

def build_parser():
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--yes", action="store_true", help="make the changes (without it, only show them)")
    common.add_argument("--dry-run", action="store_true", help="show only, even with --yes")
    common.add_argument("--session", help="session folder name (default: the newest under 18 h, or a new one)")
    parser = argparse.ArgumentParser(prog="tvnight.py", description=__doc__.split("\n\n")[0],
                                     epilog=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="step")

    probe = sub.add_parser("probe", parents=[common], help="the idle-lag probe")
    probe.add_argument("action", choices=("start", "stop", "report", "status", "record"))
    probe.add_argument("log", nargs="?")
    probe.add_argument("--hours", type=float, default=8)
    probe.add_argument("--idle", type=float, default=tvprobe.IDLE_MINUTES)
    probe.add_argument("--foreground", action="store_true")

    backup = sub.add_parser("backup", parents=[common], help="read-only copies of the TV's state")
    backup.add_argument("action", nargs="?", default="take", choices=("take", "diff"))
    backup.add_argument("names", nargs="*")
    backup.add_argument("--label", default="before")

    debloat = sub.add_parser("debloat", parents=[common], help="batch A, one package at a time")
    debloat.add_argument("action", choices=("plan", "apply", "restore", "check"))
    debloat.add_argument("--with", dest="with_", action="append", choices=sorted(DEBLOAT_B), default=[])
    debloat.add_argument("--reboot", action="store_true")

    settings = sub.add_parser("settings", parents=[common], help="the Streamer's settings (plan.md 4)")
    settings.add_argument("action", choices=("plan", "apply", "restore", "check"))
    settings.add_argument("--with", dest="with_", action="append", choices=GROUPS[1:], default=[])
    settings.add_argument("--only", action="append", default=[])
    settings.add_argument("--skip", action="append", default=[])

    kodi = sub.add_parser("kodi", parents=[common], help="kodisettings, the add-ons, a clean restart")
    kodi.add_argument("action", nargs="?", default="apply", choices=("apply", "restore"))
    kodi.add_argument("--any-branch", action="store_true")

    companion = sub.add_parser("companion", parents=[common], help="the companion APK and Home")
    companion.add_argument("action", choices=("check", "install", "sync", "home1", "home2", "undo"))
    companion.add_argument("part", nargs="?", choices=("install", "sync", "home1", "home2", "all"))
    companion.add_argument("--apk")
    companion.add_argument("--keep-home1", action="store_true")

    measure = sub.add_parser("measure", parents=[common], help="timed measurements with the user")
    measure.add_argument("kind", choices=("home", "netflix", "jank", "cpu", "report"))
    measure.add_argument("log", nargs="?")
    measure.add_argument("--as", dest="as_kind", choices=("home", "netflix", "jank"))
    measure.add_argument("--seconds", type=float)
    measure.add_argument("--send-keys", action="store_true")
    measure.add_argument("--label")

    sub.add_parser("apps", parents=[common], help="the TV's apps for Inicio's apps row")
    return parser


STEPS = {"backup": cmd_backup, "debloat": cmd_debloat, "settings": cmd_settings, "kodi": cmd_kodi,
         "companion": cmd_companion, "measure": cmd_measure, "apps": cmd_apps}


def main(argv=None, device_factory=None, kodi_factory=None, out=print):
    parser = build_parser()
    args = parser.parse_args(argv)
    if not args.step:
        parser.print_help()
        return 1
    session = Session(name=args.session, out=out)
    ctx = Context(args, session, device_factory, kodi_factory)
    session.log("=== tvnight.py {} (writes: {})".format(" ".join(argv if argv is not None else sys.argv[1:]), ctx.writes))
    try:
        if args.step == "probe":
            return probe_record(ctx) if args.action == "record" else cmd_probe(ctx)
        return STEPS[args.step](ctx)
    except TvUnreachable as error:
        session.say("No llego a la tele por adb ({}). ¿Encendida, en la red, con la depuración activada?".format(error))
        return 2


if __name__ == "__main__":
    sys.exit(main())
