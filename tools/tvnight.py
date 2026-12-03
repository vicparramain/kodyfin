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
                                     accessibility, meminfo, plan.md's display/HDMI/audio snapshot, the
                                     quiet step's state (backup --label after later; backup diff compares two)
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
     companion sync --yes            READ_TV_LISTINGS, SyncActivity, logcat counts, whether it
                                     syncs by itself (0.7.0 on: status.json)
     companion home1 --yes           Home, try 1: set-home-activity (then press Home)
     companion home2 --yes           Home, try 2: the redirect accessibility service
     companion check | companion undo <install|sync|home1|home2|all> --yes
  7  measure home | measure netflix | measure jank [--send-keys --yes] | measure cpu
                                     the user presses the remote while it records
  8  apps                            the TV's apps (LEANBACK_LAUNCHER) for Inicio's apps row
  9  quiet plan                      Google TV's own launcher as quiet as it can be (docs/quiet-launcher.md),
                                     from the newest backup: apps-only (a checklist for the user: no adb
                                     setting), screensaver, background, extra
     quiet verify [--launch --yes]   the remote's buttons, the dashboard, the Play Store, Settings, Home;
                                     --launch presses and opens each, then Home back to Kodyfin
     quiet apply --yes --with screensaver [--with background] [--with extra [--extra dreamx]]
     quiet check | quiet measure --label before|after | quiet report
 10 games plan                      Juegos (docs/retro.md, path A): Kodi's storage access, the 38 cores
                                     by group, the free games and Kodi's game settings, from the TV
     games apply --yes [--with <group>|all]
                                     the free games (pinned by SHA-256, each with its licence) into
                                     /sdcard/Juegos/<system> (those of /sdcard/kodyfin-dev/games moved
                                     there), the cores through Kodi's own installer (InstallAddon, Yes
                                     answered), Kodi's game settings. Groups: n64, ps1, arcade, handhelds,
                                     sega, atari, pce, computers, engines (Freedoom, ScummVM's freeware),
                                     included, fallbacks
     games add <folder> [--yes]      the household's own games from a folder of this computer to Juegos'
                                     top level (a system's folder when the file sits in one named so),
                                     where service.kodyfin sorts them
     games verify --yes [--with ...] starts a free game per core for a few seconds through Juegos, reads
                                     Kodi's log, stops it: path A or path B
Restores: debloat restore --yes, settings restore --yes, kodi restore --yes, companion undo all --yes,
quiet restore --yes [--with <group>], games restore --yes.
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
import urllib.parse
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
# maybe the Wi-Fi), the Assistant, Google's speech services (Android's speech recogniser, which
# Buscar's microphone uses), the phone remote, the remote's infrared codes for the TV (axel), Cast,
# Play, Google's services, Android's settings, the remote's firmware updates, the providers
# (TvProvider holds Watch Next), core Android, Kodi and our companion
NEVER = re.compile(r"^(com\.google\.android\.apps\.tv\.launcherx|com\.google\.android\.tungsten\.setupwraith"
                   r"|com\.google\.android\.katniss|com\.google\.android\.tts|com\.google\.android\.tv\.remote\.service"
                   r"|com\.google\.android\.tv\.axel"
                   r"|com\.google\.android\.apps\.mediashell|com\.android\.vending|com\.google\.android\.gms(\..*)?"
                   r"|com\.google\.android\.gsf(\..*)?|com\.android\.tv\.settings|.*dfuservice.*|.*\.providers(\..*)?"
                   r"|android|android\.ext\..*|com\.android\.(systemui|shell|phone|settings|location\.fused)"
                   r"|com\.(google\.)?android\.(permissioncontroller|packageinstaller|ext\.services|ext\.shared"
                   r"|modulemetadata|sdksandbox)|com\.google\.android\.overlay\.modules.*"
                   r"|org\.xbmc\.kodi|com\.kodyfin\.home)$")
PACKAGE_NAME = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$")

# ----- quiet: what it reads of Google TV's own launcher, in one call (the backup keeps it as quiet.txt) -----
LAUNCHERX = "com.google.android.apps.tv.launcherx"
DREAMX = "com.google.android.apps.tv.dreamx"
QUIET_OP = "RUN_ANY_IN_BACKGROUND"
QUIET_PROBE_PARTS = (
    ("screensaver_enabled", "settings get secure screensaver_enabled"),
    ("screensaver_components", "settings get secure screensaver_components"),
    ("appops", "cmd appops get {} {}".format(LAUNCHERX, QUIET_OP)),
    ("bucket", "am get-standby-bucket " + LAUNCHERX),
    ("autobucket", "device_config get activity_manager bg_auto_restricted_bucket_on_bg_restricted"),
    ("exempt", "cmd deviceidle whitelist"),
    ("disabled", "pm list packages -d"),
    ("installed", "pm list packages"),
)
QUIET_PROBE = "; ".join("echo '## {}'; {}".format(name, command) for name, command in QUIET_PROBE_PARTS)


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
                or body.startswith(("Kodi's JSON-RPC", "background sync:")):
            keep.append(body)
        else:
            others += 1
    return keep, others


def companion_status(text, now):
    """The companion's status.json (0.7.0 on) as one line: whether it syncs by itself, so Kodyfin starts no
    SyncActivity (kodyfin.apps.syncs_itself, as the service decides), its version, its last sign of life and
    its last sync of its own. now: epoch s, the PC's clock."""
    from kodyfin import apps
    try:
        status = apps.parse_status(json.loads(text)) if text.strip() else None
    except ValueError:
        status = None
    if status is None:
        return "Sincroniza sola: no (sin status.json: un companion anterior a 0.7.0); Kodyfin le pide SyncActivity."

    def ago(ms):
        if not ms:
            return "nunca"
        minutes = max(0, int(now - ms / 1000.0) // 60)
        return "hace {} min".format(minutes) if minutes < 120 else "hace {} h".format(minutes // 60)
    if apps.syncs_itself(status, now):
        return ("Sincroniza sola: sí ({}; última señal {}, último sync propio {}); Kodyfin no le pide "
                "SyncActivity.".format(status.app or "?", ago(status.alive), ago(status.synced)))
    why = "sin señal desde {}".format(ago(status.alive)) if status.background else "su accesibilidad está apagada"
    return "Sincroniza sola: no ({}; {}); Kodyfin le pide SyncActivity.".format(status.app or "?", why)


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
    quiet_a, quiet_b = read_text(a / "quiet.txt"), read_text(b / "quiet.txt")
    if quiet_a.strip() and quiet_b.strip():
        before, after = parse_quiet_probe(quiet_a)["appops"], parse_quiet_probe(quiet_b)["appops"]
        if before != after:
            lines.append("~ {} {}: {} -> {}".format(LAUNCHERX, QUIET_OP, before, after))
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
    # the quiet step's state: the screensaver, launcherx's background limit and standby bucket, the
    # power-save exemptions, the packages (docs/quiet-launcher.md)
    ("quiet.txt", QUIET_PROBE),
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
    ctx.say("Nunca: launcherx, setupwraith, katniss, tts, tv.remote.service, tv.axel, mediashell, vending, gms, gsf,"
            " tv.settings, dfuservice, providers.")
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
        if step == "debloat" or (step == "quiet" and any(entry["part"] == "extra" for entry in entries)):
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

    def booleans(self, names):
        found = self.dev.rpc("XBMC.GetInfoBooleans", {"booleans": list(names)}, timeout=10) or {}
        return [bool(found.get(name)) for name in names]

    def set_setting(self, key, value):
        return self.quietly(self.dev.rpc, "Settings.SetSettingValue", {"setting": key, "value": value})[0]

    def notify(self, message):
        """NotifyAll(service.kodyfin,<message>): the service's Monitor hears it as Other.<message>."""
        return self.quietly(self.dev.rpc, "JSONRPC.NotifyAll", {"sender": "service.kodyfin", "message": message})[0]

    def install_addon(self, addon_id, timeout=240):
        """Install an add-on from Kodi's repositories as the setup wizard does: InstallAddon asks first
        (21 and 22), Yes is answered with SendClick(10100,11), Kodi installs it and what it needs
        (game.libretro, the game.controller.* profiles) and registers it as its progress closes.
        False when Kodi offered nothing within 15 s or the add-on never came."""
        present = "System.HasAddon({})".format(addon_id)
        asking = "Window.IsActive(yesnodialog)"
        busy = "Window.IsActive(progressdialog) | Window.IsActive(extendedprogressdialog)"
        ok, _, _ = self.quietly(self.dev.bridge, "async", "InstallAddon({})".format(addon_id))
        if not ok:
            return False
        started = time.time()
        clicked = worked = False
        while time.time() - started < timeout:
            try:
                has, asks, installs = self.booleans([present, asking, busy])
            except Exception as error:  # Kodi busy installing: ask again
                self.session.log("install {}: {}".format(addon_id, error))
                time.sleep(1)
                continue
            if has:
                return True
            if asks and not clicked:
                time.sleep(0.4)  # Kodi has the dialog's buttons ready
                self.quietly(self.dev.bridge, "builtin", "SendClick(10100,11)")
                clicked = True
            worked = worked or installs
            if not clicked and not worked and time.time() - started > 15:
                self.session.log("install {}: Kodi offered nothing".format(addon_id))
                return False
            time.sleep(0.5)
        return False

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
    # The companion lives in the repo's companion/ (its own repo until 3 December 2026)
    for base in (main_checkout, REPO):
        candidate = base / "companion" / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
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
        ctx.say(companion_status(ctx.device.shell("cat {}/status.json 2>/dev/null".format(COMPANION_FOLDER)).out,
                                 time.time()))
    ctx.say("Inicio (HOME): {}; rol HOME: {}.".format(home[-1] if home else "?", ", ".join(roles) or "nadie"))
    ctx.say("Accesibilidad activa: {}.".format(", ".join(parse_accessibility(services)) or "ninguna"))
    ctx.say("En pantalla: {}.".format(front.group(1) if front else "?"))
    return 0


def companion_install(ctx):
    apk = Path(ctx.args.apk) if ctx.args.apk else default_apk()
    if not apk or not apk.exists():
        ctx.say("No encuentro el APK: dalo con --apk (companion: tools\\gradle.ps1 assembleRelease).")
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
    ctx.say(companion_status(ctx.device.shell("cat {}/status.json 2>/dev/null".format(COMPANION_FOLDER)).out,
                             time.time()))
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


# ----- quiet: Google TV's own launcher, as quiet as it can be (docs/quiet-launcher.md) --------------------
# launcherx stays enabled and Home (the remote's buttons, the dashboard, Accounts, the redirect's own
# trigger), so the step only turns down what launcherx and its screensaver do around it. Groups, each
# chosen by name: apps-only (Google TV's Apps only mode: no adb setting, a checklist for the user),
# screensaver (Android's screensaver off: Ambient mode never starts), background (launcherx's jobs and
# alarms only while it is on screen) and extra (a few packages more, disabled).

QUIET_GROUPS = ("apps-only", "screensaver", "background", "extra")
APPOPS_MODES = ("allow", "ignore", "deny", "default", "foreground")
BUCKETS = {"5": "EXEMPTED", "10": "ACTIVE", "20": "WORKING_SET", "30": "FREQUENT", "40": "RARE",
           "45": "RESTRICTED", "50": "NEVER"}
# The extra packages by name: (package, what it is, what it costs, how to check it); the reasons, and the
# packages left alone, in docs/quiet-launcher.md, section 4
QUIET_EXTRA = {
    "calendar": ("com.google.android.syncadapters.calendar",
                 "sincroniza el calendario de la cuenta de Google en la tele, que no lo muestra en ningún sitio",
                 "el Asistente dejaría de leer tu calendario",
                 "que el Asistente siga respondiendo"),
    "dsu": ("com.android.dynsystem",
            "Dynamic System Updates: probar imágenes de sistema (para desarrolladores)",
            "ninguno en el uso normal",
            "nada que probar"),
    "dreamx": (DREAMX,
               "el Modo Ambiente de Google (el salvapantallas de la tele)",
               "Ajustes > Sistema > Modo Ambiente deja de abrirse; solo con el salvapantallas apagado",
               "el botón ☆ y Ajustes > Sistema"),
}
QUIET_EXTRA_DEFAULT = ("calendar", "dsu")
APPS_ONLY_STEPS = (
    "Ajustes de Android > Cuentas y perfiles (o Cuentas e inicio de sesión) > tu perfil > Modo Solo aplicaciones"
    " > Activar; en cada perfil de Google TV, si hay más de uno.",
    "En esa página, si aparece la reproducción automática de tráileres, desactívala.",
    "Google dice que en este modo no hay Búsqueda ni Asistente: el micrófono del mando deja de buscar. El de"
    " Buscar en Kodyfin usa otro servicio (el reconocimiento de voz de Google), pero pruébalo enseguida; si falla,"
    " vuelve a desactivar el modo.",
    "Deshacer: la misma página, Modo Solo aplicaciones > Desactivar. Todo en docs/checklist-quiet-es.md.",
)
QUIET_NOT_DONE = (
    "am set-standby-bucket: cada Inicio pone launcherx delante un momento y eso lo devuelve a ACTIVE.",
    "cmd netpolicy (datos en segundo plano): solo actúa en redes medidas, y la wifi o el cable de casa no lo son.",
    "cmd package compile: launcherx ya está en speed-profile; --reset haría más lento cada Inicio.",
    "RUN_IN_BACKGROUND: solo limita apps hechas para Android 7 o antes, y launcherx no lo es.",
)
QUIET_NOTES = {
    "screensaver": "Sin salvapantallas de Android: tras el tiempo de salvapantallas sin tocar nada en otra app, la"
                   " tele se duerme (la Frame pasa a Modo Arte) en vez de mostrar el Modo Ambiente. El de Kodyfin"
                   " no cambia.",
    "background": "launcherx sin trabajos ni alarmas mientras no está en pantalla; su Inicio, el panel y los"
                  " botones siguen. Después: quiet verify --launch --yes.",
}


class QuietChange(object):
    """One change of the quiet step: kind "setting" (secure/<name>), "appop" (launcherx's
    RUN_ANY_IN_BACKGROUND) or "package" (pm disable-user), read before and read back after."""

    def __init__(self, part, kind, name, before, target, note=""):
        self.part, self.kind, self.name, self.before, self.target, self.note = part, kind, name, before, target, note

    @property
    def key(self):
        return "{}:{}".format(self.part, self.name)

    @property
    def label(self):
        if self.kind == "setting":
            return "secure/" + self.name
        if self.kind == "appop":
            return "{} {}".format(self.name, QUIET_OP)
        return self.name

    def write_command(self):
        if self.kind == "setting":
            return "settings put secure {} {}".format(self.name, shlex.quote(self.target))
        if self.kind == "appop":
            return "cmd appops set {} {} {}".format(self.name, QUIET_OP, self.target)
        return "pm disable-user --user 0 " + self.name

    def read_command(self):
        if self.kind == "setting":
            return "settings get secure " + self.name
        if self.kind == "appop":
            return "cmd appops get {} {}".format(self.name, QUIET_OP)
        return "pm list packages -d " + self.name

    def parse(self, text):
        if self.kind == "setting":
            return setting_value(text.splitlines())
        if self.kind == "appop":
            return parse_appops_mode(text)
        return "disabled" if self.name in parse_pm_list(text) else "enabled"

    def undo(self):
        if self.kind == "setting":
            if self.before in (None, "null"):
                return [{"shell": "settings delete secure " + self.name}]
            return [{"shell": "settings put secure {} {}".format(self.name, shlex.quote(self.before))}]
        if self.kind == "appop":
            return [{"shell": "cmd appops set {} {} {}".format(self.name, QUIET_OP, self.before)}]
        return [{"shell": "pm enable --user 0 " + self.name}]


def parse_sections(text):
    """QUIET_PROBE's answer -> {section: [lines]}; a backup's "# stderr:" tail belongs to none."""
    sections, name = {}, None
    for line in text.splitlines():
        match = re.match(r"^## ([a-z_]+)\s*$", line.strip())
        if match:
            name = match.group(1)
            sections[name] = []
        elif line.startswith("# stderr:"):
            name = None
        elif name is not None:
            sections[name].append(line.rstrip("\r"))
    return sections


def setting_value(lines):
    """The first line of a get: "null" when unset; None when nothing usable came back."""
    values = [line.strip() for line in lines if line.strip()]
    if not values or re.search(r"Exception|Error|not found", values[0]):
        return None
    return values[0]


def parse_appops_mode(text, op=QUIET_OP):
    """cmd appops get <package> <op> -> its mode: allow, ignore, deny, foreground, or default when the
    op was never set ("No operations."); None when the text says neither."""
    package_mode = uid_mode = None
    for line in (text or "").splitlines():
        match = re.match(r"^\s*(Uid mode:\s*)?" + re.escape(op) + r":\s*([a-z]+)", line)
        if match and match.group(2) in APPOPS_MODES:
            if match.group(1):
                uid_mode = uid_mode or match.group(2)
            else:
                package_mode = package_mode or match.group(2)
    if package_mode:
        return package_mode
    if re.search(r"No operations", text or ""):
        return "default"
    return uid_mode


def parse_exemptions(text):
    """cmd deviceidle whitelist -> {package: "system-excidle" | "system" | "user"}: the power-save
    exemptions. An exempt app's jobs and alarms run even when it is background-restricted
    (AppStateTrackerImpl)."""
    found = {}
    for line in (text or "").splitlines():
        match = re.match(r"^\s*(system-excidle|system|user),([A-Za-z0-9_.]+),\d+\s*$", line)
        if match:
            found.setdefault(match.group(2), match.group(1))
    return found


QUIET_KEYS = ("screensaver_enabled", "screensaver_components", "appops", "bucket", "autobucket", "exempt",
              "disabled", "installed")


def parse_quiet_probe(text):
    """QUIET_PROBE's answer -> the state quiet works from; a value it could not read is None."""
    sections = parse_sections(text or "")

    def joined(key):
        return "\n".join(sections[key]) if key in sections else None
    state = dict.fromkeys(QUIET_KEYS)
    for key in ("screensaver_enabled", "screensaver_components", "bucket", "autobucket"):
        state[key] = setting_value(sections.get(key, []))
    if joined("appops"):
        state["appops"] = parse_appops_mode(joined("appops"))
    state["exempt"] = parse_exemptions(joined("exempt")) or None  # Google's services are always there
    if "disabled" in sections:
        state["disabled"] = set(parse_pm_list(joined("disabled")))
    state["installed"] = set(parse_pm_list(joined("installed") or "")) or None
    return state


def quiet_state_from_backup(folder):
    """The state from a backup folder: quiet.txt when it has one, else what the older files tell
    (the screensaver from settings-secure.txt, the packages from the pm lists)."""
    folder = Path(folder)
    state = parse_quiet_probe(read_text(folder / "quiet.txt"))
    secure = parse_settings_list(read_text(folder / "settings-secure.txt"))
    if state["screensaver_enabled"] is None and secure:
        state["screensaver_enabled"] = secure.get("screensaver_enabled", "null")
        state["screensaver_components"] = secure.get("screensaver_components", "null")
    if state["installed"] is None:
        state["installed"] = set(parse_pm_list(read_text(folder / "packages-f.txt"))) or None
    if state["disabled"] is None and state["installed"] is not None and (folder / "packages-d.txt").exists():
        state["disabled"] = set(parse_pm_list(read_text(folder / "packages-d.txt")))
    return state


def quiet_groups(args):
    """--with groups and --extra names (comma-separated too); --extra implies the extra group."""
    groups = list(dict.fromkeys(args.with_ or []))
    extras = split_names(getattr(args, "extra", None))
    for name in extras:
        if name not in QUIET_EXTRA:
            raise SystemExit("--extra admite: " + ", ".join(sorted(QUIET_EXTRA)))
    if extras and "extra" not in groups:
        groups.append("extra")
    return groups, extras


def quiet_changes(groups, extras, state):
    """What quiet apply changes for the groups chosen, from the state read (live or a backup's):
    ([QuietChange], [notes for the screen]). apps-only changes nothing over adb."""
    changes, notes = [], []
    if "screensaver" in groups:
        value = state.get("screensaver_enabled")
        if value is None:
            notes.append("salvapantallas: no se pudo leer; no lo toco")
        elif value == "0":
            notes.append("salvapantallas: ya está apagado")
        else:
            changes.append(QuietChange("screensaver", "setting", "screensaver_enabled", value, "0",
                                       QUIET_NOTES["screensaver"]))
    if "background" in groups:
        mode, exempt = state.get("appops"), state.get("exempt")
        auto = (state.get("autobucket") or "").strip().lower()
        if mode is None:
            notes.append("segundo plano: sin dato del permiso de launcherx ({}); no lo toco".format(QUIET_OP))
        elif mode == "ignore":
            notes.append("segundo plano: launcherx ya está limitado")
        elif exempt and LAUNCHERX in exempt:
            notes.append("segundo plano: sin efecto, launcherx está exento del ahorro de energía ({}); no lo toco"
                         .format(exempt[LAUNCHERX]))
        elif auto == "true":
            notes.append("segundo plano: sin efecto aquí (bg_auto_restricted_bucket_on_bg_restricted: cada Inicio lo"
                         " deshace); no lo toco")
        else:
            if exempt is None:
                notes.append("segundo plano: no pude leer los exentos del ahorro de energía; puede no tener efecto")
            changes.append(QuietChange("background", "appop", LAUNCHERX, mode, "ignore", QUIET_NOTES["background"]))
    if "extra" in groups:
        screensaver_off = state.get("screensaver_enabled") == "0" or any(c.part == "screensaver" for c in changes)
        installed, disabled = state.get("installed"), state.get("disabled")
        for name in extras or QUIET_EXTRA_DEFAULT:
            package, what, cost, _ = QUIET_EXTRA[name]
            if find_never([package]):
                raise SystemExit("Me niego: {} no se toca nunca".format(package))
            if name == "dreamx" and not screensaver_off:
                notes.append("dreamx: solo con el salvapantallas apagado (añade --with screensaver)")
            elif installed is None or disabled is None:
                notes.append("{}: no sé si está instalado; no lo toco".format(package))
            elif package not in installed:
                notes.append("{}: no está".format(package))
            elif package in disabled:
                notes.append("{}: ya desactivado".format(package))
            else:
                changes.append(QuietChange("extra", "package", package, "enabled", "disabled",
                                           "{}. Coste: {}.".format(what[0].upper() + what[1:], cost)))
    return changes, notes


def show_quiet_state(ctx, state):
    enabled, components = state.get("screensaver_enabled"), state.get("screensaver_components")
    ctx.say("  Salvapantallas de Android: {}{}.".format(
        {"0": "apagado", None: "?"}.get(enabled, "activo"),
        " ({})".format(components) if enabled not in ("0", None) and components not in (None, "null") else ""))
    exempt = state.get("exempt")
    ctx.say("  launcherx: segundo plano {}; cubo {}; exento del ahorro: {}; bg_auto_restricted_bucket: {}.".format(
        state.get("appops") or "?", BUCKETS.get(state.get("bucket") or "", state.get("bucket") or "?"),
        "?" if exempt is None else (exempt.get(LAUNCHERX) or "no"), state.get("autobucket") or "?"))
    installed, disabled = state.get("installed"), state.get("disabled")
    words = []
    for name, (package, _, _, _) in sorted(QUIET_EXTRA.items()):
        if installed is None or disabled is None:
            words.append(name + " ?")
        else:
            words.append("{} {}".format(name, "no está" if package not in installed else
                                        "desactivado" if package in disabled else "activo"))
    ctx.say("  Paquetes extra: {}.".format(", ".join(words)))


def quiet_word(value):
    return {"enabled": "activo", "disabled": "desactivado"}.get(value, value)


def show_quiet_changes(ctx, changes, notes):
    for change in changes:
        ctx.say("  [{}] {}: {} -> {}".format(change.part, change.label, quiet_word(change.before),
                                             quiet_word(change.target)))
        if change.note:
            ctx.say("        " + change.note)
    for note in notes:
        ctx.say("  -- " + note)


def show_apps_only(ctx):
    ctx.say("[apps-only] Modo Solo aplicaciones, a mano (no tiene ajuste por adb):")
    for number, line in enumerate(APPS_ONLY_STEPS, 1):
        ctx.say("  {}. {}".format(number, line))


def cmd_quiet(ctx):
    action = ctx.args.action
    groups, extras = quiet_groups(ctx.args)
    if action == "restore":
        if groups == ["apps-only"]:
            show_apps_only(ctx)
            return 0
        return run_restore(ctx, "quiet", [group for group in groups if group != "apps-only"] or None)
    if action == "plan":
        return quiet_plan(ctx, groups or list(QUIET_GROUPS), extras)
    if action == "apply":
        return quiet_apply(ctx, groups, extras)
    if action == "check":
        return quiet_check(ctx)
    if action == "verify":
        return quiet_verify(ctx)
    if action == "measure":
        return quiet_measure(ctx)
    return quiet_report(ctx)


def quiet_plan(ctx, groups, extras):
    found = backups(ctx.session)
    if not found:
        ctx.say("No hay copia en esta sesión: python tools/tvnight.py backup")
        return 1
    folder = found[-1]
    state = quiet_state_from_backup(folder)
    ctx.say("El launcher de Google TV en silencio (docs/quiet-launcher.md), según {}:".format(folder.name))
    show_quiet_state(ctx, state)
    if not (folder / "quiet.txt").exists():
        ctx.say("  (copia sin quiet.txt: el segundo plano sale como ?; python tools/tvnight.py backup --label quiet)")
    if "apps-only" in groups:
        show_apps_only(ctx)
    changes, notes = quiet_changes([group for group in groups if group != "apps-only"], extras, state)
    ctx.say("Con adb ({}):".format(", ".join(group for group in groups if group != "apps-only") or "nada"))
    show_quiet_changes(ctx, changes, notes)
    ctx.say("No se tocan:")
    for line in QUIET_NOT_DONE:
        ctx.say("  -- " + line)
    ctx.say("Con --yes y --with <grupo>: cada valor se lee justo antes y su deshacer se apunta antes (restore-quiet.sh);"
            " después quiet verify --launch --yes y quiet measure --label after.")
    return 0


def quiet_apply(ctx, groups, extras):
    if not groups:
        ctx.say("Elige con --with: {} (quiet plan explica cada uno).".format(", ".join(QUIET_GROUPS)))
        return 1
    ctx.dry_note()
    if "apps-only" in groups:
        show_apps_only(ctx)
    adb_groups = [group for group in groups if group != "apps-only"]
    if not adb_groups:
        return 0
    state = parse_quiet_probe(ctx.device.shell(QUIET_PROBE).out)
    show_quiet_state(ctx, state)
    changes, notes = quiet_changes(adb_groups, extras, state)
    show_quiet_changes(ctx, changes, notes)
    if not changes:
        ctx.say("Nada que cambiar.")
        return 0
    ids = {}
    if ctx.writes:
        for change in changes:
            ids[change.key] = ctx.session.journal.plan(ctx.session.run, "quiet", change.part, change.label,
                                                       [change.write_command()], change.undo(), change.before)
        ctx.say("Deshacer escrito antes de tocar nada: {}".format(restore_script(ctx.session, "quiet")))
    for change in changes:
        if ctx.writes:
            ctx.session.journal.mark(ids[change.key], "applying")
        result = ctx.device.shell(change.write_command(), write=True)
        if result.dry:
            continue
        answer = (result.out + result.err).strip()
        after = change.parse(ctx.device.shell(change.read_command()).out)
        ok = result.ok and after == change.target and not re.search(r"Exception|Error:|Failure", answer)
        ctx.session.journal.mark(ids[change.key], "done", ok, "{} | now {}".format(answer, after))
        ctx.say("  {}: {} -> {}{}".format(change.label, quiet_word(change.before), quiet_word(after),
                                          "" if ok else "  FALLO: " + answer[:200]))
        if not ok:
            ctx.say("Paro aquí. Para deshacer lo ya cambiado: python tools/tvnight.py quiet restore --yes")
            return 1
    if any(change.kind == "package" for change in changes):
        ctx.device.shell("sync", write=True)
    if ctx.writes:
        ctx.say("Hecho: {} cambio(s). Ahora: python tools/tvnight.py quiet verify --launch --yes; luego quiet measure"
                " --label after.".format(len(changes)))
    return 0


def quiet_check(ctx):
    state = parse_quiet_probe(ctx.device.shell(QUIET_PROBE).out)
    ctx.say("El launcher de Google TV ahora:")
    show_quiet_state(ctx, state)
    applied = ctx.session.journal.to_undo("quiet")
    ctx.say("Puesto por quiet en esta sesión: {}.".format(", ".join(entry["name"] for entry in applied) or "nada"))
    ctx.say("Modo Solo aplicaciones: adb no lo lee; míralo en Ajustes > Cuentas y perfiles > tu perfil.")
    return 0


# ----- quiet verify: what launcherx must keep doing --------------------------------------------------------

VERIFY_KEEP = (LAUNCHERX, "com.google.android.tungsten.setupwraith", "com.google.android.katniss",
               "com.google.android.tts", "com.google.android.apps.mediashell", "com.android.vending",
               "com.google.android.gms",
               "com.google.android.tv.remote.service", "com.google.android.tv.dfuservice",
               "com.google.android.tv.axel", "com.android.providers.tv", KODI, COMPANION)
VERIFY_RESOLVE = (
    ("Inicio (HOME)", "cmd package resolve-activity --brief " + HOME_QUERY, LAUNCHERX + "/"),
    ("Botones del mando (GLOBAL_BUTTON)", "cmd package query-receivers --brief -a android.intent.action.GLOBAL_BUTTON",
     LAUNCHERX + "/"),
    ("Panel de ajustes (Inicio mantenido)", "cmd package query-activities --brief -a"
     " android.app.action.TOGGLE_NOTIFICATION_HANDLER_PANEL", LAUNCHERX + "/"),
    ("Play Store", "cmd package resolve-activity --brief " + LEANBACK_QUERY + " com.android.vending",
     "com.android.vending/"),
    ("Ajustes de Android", "cmd package resolve-activity --brief -a android.settings.SETTINGS",
     "com.android.tv.settings/"),
)
# name, label, command (None: the Play Store's own activity, resolved first), the package expected in
# front (None: whatever the button is set to), whether its absence from the log is a failure. The
# remote's app buttons by keycode (Vendor_18d1_Product_9451.kl: BUTTON_3 YouTube, BUTTON_4 Netflix,
# MACRO_1 the star), Home held as the remote holds it.
VERIFY_LAUNCH = (
    ("youtube", "Botón de YouTube", "input keyevent 190", "com.google.android.youtube.tv", True),
    ("netflix", "Botón de Netflix", "input keyevent 191", "com.netflix.ninja", True),
    ("star", "Botón ☆", "input keyevent 313", None, False),
    ("dashboard", "Panel (Inicio mantenido)", "input keyevent --longpress KEYCODE_HOME", LAUNCHERX, False),
    ("playstore", "Play Store", None, "com.android.vending", True),
    ("settings", "Ajustes de Android", "am start -a android.settings.SETTINGS", "com.android.tv.settings", True),
)
LOGCAT_MARK = "date +'%m-%d %H:%M:%S.000'"


def resumed_components(text):
    return tvprobe.RESUMED.findall(text or "")


def media_playing(text):
    """dumpsys media_session -> whether a session is playing (PlaybackState 3, PLAYING)."""
    return bool(re.search(r"PlaybackState \{state=(?:3\b|PLAYING)", text or ""))


def crashed_processes(text):
    """logcat -b crash -> the processes that crashed, in order, once each."""
    return list(dict.fromkeys(re.findall(r"Process: ([A-Za-z0-9_.:]+)", text or "")))


def verify_rows(ctx):
    """Read only: [(label, ok, what was found)] for what launcherx must keep doing."""
    rows = []
    for label, command, expected in VERIFY_RESOLVE:
        found = parse_components(ctx.device.shell(command).out)
        hit = [component for component in found if component.startswith(expected)]
        rows.append((label, bool(hit), (hit or found or ["nada"])[0]))
    disabled = set(parse_pm_list(ctx.device.shell("pm list packages -d").out))
    off = [package for package in VERIFY_KEEP if package in disabled]
    rows.append(("Imprescindibles activos", not off, "desactivados: " + ", ".join(off) if off else
                 "launcherx, setupwraith, Asistente, voz, Cast, Play, mando, TvProvider, Kodi, companion"))
    voice = setting_value(ctx.device.shell("settings get secure voice_interaction_service").out.splitlines())
    rows.append(("Asistente (voz)", "com.google.android.katniss" in (voice or ""), voice or "null"))
    # Android's speech recogniser, which Buscar's microphone uses: Google's speech services on this box
    recogniser = setting_value(ctx.device.shell("settings get secure voice_recognition_service").out.splitlines())
    usable = recogniser not in (None, "null", "") and recogniser.split("/")[0] not in disabled
    rows.append(("Reconocimiento de voz (micrófono de Buscar)", usable, recogniser or "null"))
    access = ctx.device.shell("settings get secure enabled_accessibility_services").out
    rows.append(("Redirección de Inicio a Kodyfin", COMPANION in access,
                 "activa" if COMPANION in access else "no está en enabled_accessibility_services"))
    return rows


def quiet_verify(ctx):
    rows = verify_rows(ctx)
    ctx.say("Lo que launcherx tiene que seguir haciendo (solo lectura):")
    for label, ok, found in rows:
        ctx.say("  {} {}: {}".format("OK" if ok else "!!", label, found))
    failed = sum(1 for _, ok, _ in rows if not ok)
    if not ctx.args.launch:
        ctx.say("Para pulsar y abrir cada uno de verdad: quiet verify --launch --yes (abre apps en la tele).")
        return 1 if failed else 0
    if not ctx.writes:
        ctx.say("--launch abre apps en la tele: hace falta --yes. Haría, cada uno seguido de Inicio:")
        for _, label, command, _, _ in VERIFY_LAUNCH:
            ctx.say("  (prueba) {}: {}".format(label, command or "am start -n <la actividad de la Play Store>"))
        return 1 if failed else 0
    if media_playing(ctx.device.shell("dumpsys media_session").out):
        ctx.say("Algo se está reproduciendo: no abro nada. Páralo y repite.")
        return 1
    store = parse_components(ctx.device.shell("cmd package resolve-activity --brief " + LEANBACK_QUERY +
                                              " com.android.vending").out)
    start = logcat_mark(ctx)
    ctx.say("Pulso y abro cada uno; Inicio después de cada uno vuelve a Kodyfin:")
    for _, label, command, expected, required in VERIFY_LAUNCH:
        if command is None:
            if not store:
                ctx.say("  !! {}: no encuentro su actividad".format(label))
                failed += 1
                continue
            command = "am start -n " + store[-1]
        since = logcat_mark(ctx)
        ctx.device.shell(command, write=True)
        hit, seen, tries = wait_resumed(ctx, since, expected, 10 if expected else 4)
        shown = hit or (seen[-1] if seen else None)
        since = logcat_mark(ctx)
        ctx.device.shell("input keyevent KEYCODE_HOME", write=True)
        back, _, back_tries = wait_resumed(ctx, since, KODI, 10)
        ok = bool(hit) or (not required and expected is None and bool(seen))
        state = "OK" if ok else ("!!" if required else "??")
        ctx.say("  {} {}: {}; Inicio: {}".format(
            state, label, "delante {} (~{} s)".format(shown, tries) if shown else "nada en el registro",
            "Kodyfin (~{} s)".format(back_tries) if back else "Kodyfin NO volvió"))
        if (required and not ok) or not back:
            failed += 1
    crashes = crashed_processes(ctx.device.shell("logcat -d -b crash -v time -T " + shlex.quote(start)).out)
    ctx.say("Cierres inesperados durante la prueba: {}.".format(", ".join(crashes) or "ninguno"))
    ctx.say("?? quiere decir que el registro no lo muestra: compruébalo con el mando (el ☆ abre lo que tenga asignado).")
    return 1 if failed or crashes else 0


def logcat_mark(ctx):
    time.sleep(1)  # a second apart: a mark never takes in what the step before it brought to the front
    return ctx.device.shell(LOGCAT_MARK).out.strip()


def wait_resumed(ctx, since, expected, tries):
    """Reads the activities resumed since `since` once a second: (the first of `expected`'s, all of
    them, the reads it took). Without `expected` it reads `tries` times and takes what came."""
    seen = []
    for attempt in range(1, tries + 1):
        text = ctx.device.shell("logcat -d -b events -v threadtime -T {} -s wm_set_resumed_activity:V".format(
            shlex.quote(since))).out
        seen = resumed_components(text)
        hit = next((component for component in seen if expected and component.startswith(expected + "/")), None)
        if hit:
            return hit, seen, attempt
        if attempt < tries:
            time.sleep(1)
    return None, seen, tries


# ----- quiet measure: the launcher's memory, CPU, alarms and jobs in the background, before and after ------

TICKS = 100  # Android's CLK_TCK
MEASURE_PROCESSES = (LAUNCHERX, LAUNCHERX + ":coreservices", DREAMX, DREAMX + ":smarthome")
MEASURE_PACKAGES = {"launcherx": LAUNCHERX, "dreamx": DREAMX}
MEASURE_DUMPS = (
    ("meminfo-launcherx.txt", "dumpsys meminfo --package " + LAUNCHERX),
    ("meminfo-dreamx.txt", "dumpsys meminfo --package " + DREAMX),
    ("alarm.txt", "dumpsys alarm"),
    ("jobs-launcherx.txt", "dumpsys jobscheduler " + LAUNCHERX),
    ("jobs-dreamx.txt", "dumpsys jobscheduler " + DREAMX),
    ("procstats-launcherx.txt", "dumpsys procstats --hours 24 " + LAUNCHERX),
    ("procstats-dreamx.txt", "dumpsys procstats --hours 24 " + DREAMX),
    ("batterystats-launcherx.txt", "dumpsys batterystats " + LAUNCHERX),
    ("quiet.txt", QUIET_PROBE),
)


def measure_proc_command():
    return ("cat /proc/uptime; for n in {}; do for p in $(pidof $n); do echo \"P $n $(cat /proc/$p/stat)\"; done;"
            " done".format(" ".join(MEASURE_PROCESSES)))


def duration_seconds(text):
    """Android's TimeUtils.formatDuration ("+1h2m3s45ms", "-12m", "0") -> seconds, without the sign."""
    units = {"d": 86400, "h": 3600, "m": 60, "s": 1, "ms": 0.001}
    return sum(int(value) * units[unit] for value, unit in re.findall(r"(\d+)(ms|d|h|m|s)", text or ""))


def parse_proc_snapshot(text):
    """cat /proc/uptime, then "P <name> <its /proc/<pid>/stat>" -> (uptime in s, {name: {"pid", "cpu_s",
    "start_s", "age_s"}}); CPU is utime + stime (stat fields 14 and 15), start the field 22."""
    uptime, processes = None, {}
    for line in (text or "").splitlines():
        line = line.strip()
        match = re.match(r"^(\d+(?:\.\d+)?)\s+\d+(?:\.\d+)?$", line)
        if match and uptime is None:
            uptime = float(match.group(1))
        elif line.startswith("P "):
            name, _, stat = line[2:].partition(" ")
            rest = stat.rpartition(")")[2].split()
            if len(rest) > 19 and stat.split()[0].isdigit():
                processes[name] = {"pid": int(stat.split()[0]), "cpu_s": (int(rest[11]) + int(rest[12])) / TICKS,
                                   "start_s": int(rest[19]) / TICKS}
    for info in processes.values():
        info["age_s"] = round(uptime - info["start_s"], 1) if uptime is not None else None
    return uptime, processes


def parse_meminfo_pss(text):
    """dumpsys meminfo --package <p> -> {process: its total PSS in KB}."""
    found, name = {}, None
    for line in (text or "").splitlines():
        header = re.match(r"^\*\* MEMINFO in pid \d+ \[([^\]]+)\] \*\*", line.strip())
        if header:
            name = header.group(1)
            continue
        match = re.search(r"TOTAL PSS:\s*(\d+)", line) or re.match(r"^\s+TOTAL\s+(\d+)\s", line)
        if name and match and name not in found:
            found[name] = int(match.group(1))
    return found


def parse_alarm_stats(text, packages):
    """dumpsys alarm's Alarm Stats -> {package: {"wakeups", "alarms", "running_s"}}, counted since boot."""
    found, current = {}, None
    for line in (text or "").splitlines():
        header = re.match(r"^\s+\S+:([A-Za-z0-9_.]+) \+(\S+) running, (\d+) wakeups:\s*$", line)
        if header:
            current = header.group(1) if header.group(1) in packages else None
            if current:
                entry = found.setdefault(current, {"wakeups": 0, "alarms": 0, "running_s": 0.0})
                entry["wakeups"] += int(header.group(3))
                entry["running_s"] = round(entry["running_s"] + duration_seconds(header.group(2)), 3)
            continue
        match = re.match(r"^\s+\+\S+ \d+ wakes (\d+) alarms", line)
        if current and match:
            found[current]["alarms"] += int(match.group(1))
    return found


def parse_job_history(text, package):
    """dumpsys jobscheduler <package> -> {"registered": its jobs, "started_last_hour": the START
    events of its jobs less than an hour old in the history}."""
    registered = len(re.findall(r"^\s*JOB #\S+: \S+ " + re.escape(package) + r"/", text or "", re.M))
    started = 0
    for line in (text or "").splitlines():
        match = re.match(r"^\s*-(\S+)\s+START\b", line)
        if match and package in line and duration_seconds(match.group(1)) <= 3600:
            started += 1
    return {"registered": registered, "started_last_hour": started}


def size_mb(value, unit):
    return float(value) * {"B": 1.0 / 1048576, "KB": 1.0 / 1024, "K": 1.0 / 1024, "MB": 1.0, "GB": 1024.0}.get(unit, 1.0)


def parse_procstats(text):
    """dumpsys procstats --hours N <package> -> {process: {"running_pct", "pss_avg_mb"}}: the share of
    the hours it ran and its average PSS (TOTAL: pct (min-avg-max PSS/USS/RSS over samples))."""
    found, name = {}, None
    for line in (text or "").splitlines():
        header = re.match(r"^\s*\* (\S+) / \S+ / v\S+:\s*$", line)
        if header:
            name = header.group(1)
            continue
        match = re.match(r"^\s*TOTAL: ([\d.]+)%(?: \(([\d.]+)([KMG]?B)-([\d.]+)([KMG]?B)-([\d.]+)([KMG]?B))?", line)
        if name and match and name not in found:
            found[name] = {"running_pct": float(match.group(1)),
                           "pss_avg_mb": round(size_mb(match.group(4), match.group(5)), 1) if match.group(4) else None}
    return found


def measure_summary(proc_text, texts, label, at):
    """One snapshot, from the proc lines and the dumps (MEASURE_DUMPS' names) -> what report compares."""
    uptime, processes = parse_proc_snapshot(proc_text)
    pss, procstats = {}, {}
    for short in MEASURE_PACKAGES:
        pss.update(parse_meminfo_pss(texts.get("meminfo-{}.txt".format(short), "")))
        procstats.update(parse_procstats(texts.get("procstats-{}.txt".format(short), "")))
    state = parse_quiet_probe(texts.get("quiet.txt", ""))
    return {"label": label, "at": at, "uptime": uptime, "processes": processes, "pss_kb": pss,
            "alarms": parse_alarm_stats(texts.get("alarm.txt", ""), set(MEASURE_PACKAGES.values())),
            "jobs": {package: parse_job_history(texts.get("jobs-{}.txt".format(short), ""), package)
                     for short, package in MEASURE_PACKAGES.items()},
            "procstats": procstats, "screensaver_enabled": state["screensaver_enabled"], "appops": state["appops"],
            "bucket": state["bucket"]}


def num(value, digits=1):
    return "?" if value is None else "{:.{}f}".format(value, digits).replace(".", ",")


def package_pss_mb(summary, package):
    """The PSS of a package's processes together, in MB (None when none ran)."""
    values = [kb for name, kb in summary["pss_kb"].items() if name == package or name.startswith(package + ":")]
    return sum(values) / 1024.0 if values else None


def measure_rates(summaries):
    """Between snapshots taken one after the other in the same boot: hours, the CPU of each process that
    kept its pid (% of one core), and each package's alarm wakeups and alarms per hour."""
    rates = []
    for a, b in zip(summaries, summaries[1:]):
        if a.get("uptime") is None or b.get("uptime") is None or b["uptime"] <= a["uptime"] + 180:
            continue
        seconds = b["uptime"] - a["uptime"]
        cpu = {name: round(100.0 * (info["cpu_s"] - a["processes"][name]["cpu_s"]) / seconds, 3)
               for name, info in b["processes"].items()
               if name in a["processes"] and a["processes"][name]["pid"] == info["pid"]}
        wakeups, alarms = {}, {}
        for package, after in b["alarms"].items():
            before = a["alarms"].get(package, {"wakeups": 0, "alarms": 0})
            if after["wakeups"] >= before["wakeups"]:
                wakeups[package] = round((after["wakeups"] - before["wakeups"]) * 3600.0 / seconds, 2)
                alarms[package] = round((after["alarms"] - before["alarms"]) * 3600.0 / seconds, 2)
        rates.append({"from": a["label"], "to": b["label"], "hours": round(seconds / 3600.0, 2), "cpu": cpu,
                      "wakeups": wakeups, "alarms": alarms})
    return rates


def mean(values):
    values = [value for value in values if value is not None]
    return sum(values) / len(values) if values else None


def launcherx_cpu(rate):
    """launcherx's processes together over one interval (% of one core); None when none kept its pid."""
    values = [value for name, value in rate["cpu"].items() if name == LAUNCHERX or name.startswith(LAUNCHERX + ":")]
    return sum(values) if values else None


def measure_report_lines(summaries):
    """The report: each snapshot, the rates between snapshots, then before against after (labels that
    start with before or after)."""
    lines = ["Medidas del launcher, de la más vieja a la más nueva:"]
    for summary in summaries:
        jobs = summary["jobs"].get(LAUNCHERX, {})
        dreamx = package_pss_mb(summary, DREAMX)
        lines.append("  {} {:<8} launcherx {} MB, dreamx {}; salvapantallas {}; segundo plano {}; cubo {};"
                     " trabajos en la última hora {}".format(
                         summary["at"][5:16], summary["label"], num(package_pss_mb(summary, LAUNCHERX), 0),
                         "sin proceso" if dreamx is None else num(dreamx, 0) + " MB",
                         summary.get("screensaver_enabled") or "?", summary.get("appops") or "?",
                         BUCKETS.get(summary.get("bucket") or "", "?"), jobs.get("started_last_hour", "?")))
    rates = measure_rates(summaries)
    if rates:
        lines.append("Entre medidas seguidas (mismo arranque):")
    for rate in rates:
        cpu = ", ".join("{} {} %".format(name.replace(LAUNCHERX, "launcherx").replace(DREAMX, "dreamx"),
                                         num(value, 2)) for name, value in sorted(rate["cpu"].items()))
        lines.append("  {} -> {} ({} h): CPU {}; despertares launcherx {}/h, alarmas {}/h".format(
            rate["from"], rate["to"], num(rate["hours"]), cpu or "?", num(rate["wakeups"].get(LAUNCHERX)),
            num(rate["alarms"].get(LAUNCHERX))))
    sides = {}
    for side in ("before", "after"):
        chosen = [summary for summary in summaries if summary["label"].startswith(side)]
        side_rates = [rate for rate in rates if rate["from"].startswith(side) and rate["to"].startswith(side)]
        sides[side] = {"pss": mean([package_pss_mb(summary, LAUNCHERX) for summary in chosen]),
                       "cpu": mean([launcherx_cpu(rate) for rate in side_rates]),
                       "wakeups": mean([rate["wakeups"].get(LAUNCHERX) for rate in side_rates]),
                       "count": len(chosen)}
    if sides["before"]["count"] and sides["after"]["count"]:
        lines.append("Antes -> después (launcherx): PSS {} -> {} MB; CPU {} -> {} %; despertares {} -> {} por hora.".format(
            num(sides["before"]["pss"], 0), num(sides["after"]["pss"], 0), num(sides["before"]["cpu"], 2),
            num(sides["after"]["cpu"], 2), num(sides["before"]["wakeups"]), num(sides["after"]["wakeups"])))
        if sides["before"]["cpu"] is None or sides["after"]["cpu"] is None:
            lines.append("  (CPU y despertares por hora salen de dos medidas seguidas del mismo lado, con una hora o más"
                         " entre ellas)")
    return lines


def quiet_measure(ctx):
    label = re.sub(r"[^A-Za-z0-9_-]", "", ctx.args.label or "") or "now"
    folder = ctx.session.folder("quiet", "measure-{}-{}".format(ctx.session.run, label))
    ctx.say("Midiendo el launcher (solo lectura) en {}".format(folder))
    proc = ctx.device.shell(measure_proc_command(), quiet=True)
    (folder / "proc.txt").write_text(proc.out, encoding="utf-8")
    texts = {}
    for name, command in MEASURE_DUMPS:
        texts[name] = ctx.device.shell(command, timeout=240, quiet=True).out
        (folder / name).write_text(texts[name], encoding="utf-8")
    summary = measure_summary(proc.out, texts, label, time.strftime("%Y-%m-%d %H:%M:%S"))
    (folder / "summary.json").write_text(json.dumps(summary, indent=1, sort_keys=True), encoding="utf-8")
    for line in measure_report_lines([summary])[1:]:
        ctx.say(line)
    ctx.say("Compara con: python tools/tvnight.py quiet report. CPU y despertares por hora piden dos medidas seguidas"
            " con una hora o más entre ellas; pasadas 18 h, añade --session {} para seguir en esta sesión.".format(
                ctx.session.path.name))
    return 0


def load_summaries(session):
    folder = session.path / "quiet"
    found = []
    for path in sorted(folder.glob("measure-*/summary.json")) if folder.is_dir() else []:
        try:
            found.append(json.loads(path.read_text(encoding="utf-8")))
        except ValueError:
            continue
    return sorted(found, key=lambda summary: summary.get("at") or "")


def quiet_report(ctx):
    summaries = load_summaries(ctx.session)
    if not summaries:
        ctx.say("No hay medidas en esta sesión: python tools/tvnight.py quiet measure --label before")
        return 1
    for line in measure_report_lines(summaries):
        ctx.say(line)
    return 0


# ----- command line ---------------------------------------------------------------------------------------

# ----- games: Juegos on the TV (docs/retro.md): the cores, the free games, the user's own, the verdict ------

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import games as juegos  # noqa: E402  (Juegos' systems and their folders' names)

# Juegos: the library and its drop zone ("Almacenamiento interno › Juegos"), a folder per system as
# people name them (kodyfin.games). service.kodyfin sorts what lands at its top level
GAMES_FOLDER = "/sdcard/Juegos"
OLD_GAMES_FOLDER = "/sdcard/kodyfin-dev/games"  # where this step copied them until 1 December 2026
META_FOLDER = GAMES_FOLDER + "/" + juegos.META  # titles.json of the free games, out of sight
KODI_LOG = "/sdcard/Android/data/org.xbmc.kodi/files/.kodi/temp/kodi.log"
# The cores in groups, as apply installs them (the base, and --with groups): every core Juegos names
# (kodyfin.games.CORES, the 38 on the TV since 1 December 2026). InstallAddon brings game.libretro and
# the game.controller.* profiles each needs
CORE_GROUPS = {group: tuple("game.libretro." + core for core in cores) for group, cores in (
    ("base", ("nestopia", "snes9x", "genplus", "gambatte", "mgba")),
    ("n64", ("mupen64plus-nx",)),
    ("ps1", ("pcsx-rearmed",)),
    ("arcade", ("fbneo", "mame2003_plus", "mame2003_midway")),
    ("handhelds", ("race", "beetle-wswan", "beetle-vb", "pokemini", "gw", "handy")),
    ("sega", ("picodrive",)),
    ("atari", ("stella", "prosystem", "vecx")),
    ("pce", ("beetle-pce-fast",)),
    ("computers", ("fuse", "cap32", "fmsx", "vice_x64", "uae4arm", "dosbox-pure")),
    ("engines", ("scummvm", "prboom", "nx", "tyrquake", "ecwolf", "retro8")),
    ("included", ("mrboom", "dinothawr", "2048")),
    ("fallbacks", ("snes9x2010", "vba-next")),
)}
GAME_CORES = CORE_GROUPS["base"]
ALL_CORES = tuple(core for cores in CORE_GROUPS.values() for core in cores)
WITH_GROUPS = tuple(group for group in CORE_GROUPS if group != "base") + ("all",)
# Free games whose licence allows copying them, each with its licence: never a commercial game, never a
# ROM site, never scraping. Pinned by size and SHA-256 (downloaded 1 December 2026 from their authors' or
# rights holders' own pages). system: kodyfin.games' key (its folder in Juegos); old: its folder in the
# old staging; group: the --with group that brings it (None: always)
FREE_GAMES = (
    {"system": "nes", "file": "nova.nes", "title": "Nova the Squirrel", "author": "NovaSquirrel",
     "licence": "GPL-3.0", "size": 262160, "group": None,
     "url": "https://github.com/NovaSquirrel/NovaTheSquirrel/releases/download/v1.0.6a/nova.nes",
     "sha256": "e4780e90b9d1587489bfb797d2ca395be21371ea9262fa9f87f99324ec6960ab"},
    {"system": "gbc", "old": "gb", "file": "ucity.gbc", "title": "µCity", "author": "Antonio Niño Díaz",
     "licence": "GPL-3.0-or-later (code), CC BY-SA 4.0 (graphics and music)", "size": 131072, "group": None,
     "url": "https://github.com/AntonioND/ucity/releases/download/v1.3/ucity.gbc",
     "sha256": "9422ee2ca7b7ea1d46b58b2a429fff3f354dfd3e732dee1e7ae6220f148ce6e0"},
    {"system": "gb", "file": "libbet.gb", "title": "Libbet and the Magic Floor", "author": "Damian Yerrick",
     "licence": "Zlib", "size": 32768, "group": None,
     "url": "https://github.com/pinobatch/libbet/releases/download/v0.08/libbet.gb",
     "sha256": "3607412031c8287cf878299ce96e581e85b852dde703806343b95576fa3ff1a9"},
    {"system": "gba", "file": "240pee_mb.gba", "title": "240p Test Suite (GBA)", "author": "Damian Yerrick",
     "licence": "GPL-2.0", "size": 61104, "group": None,
     "url": "https://github.com/pinobatch/240p-test-mini/releases/download/v0.23/240pee_mb.gba",
     "sha256": "47844f7140738a06f8f3bc09780da3ab095539a250b870f614feed561d9d6f34"},
    {"system": "nes", "file": "240pee.nes", "title": "240p Test Suite (NES)", "author": "Damian Yerrick",
     "licence": "GPL-2.0", "size": 65552, "group": None,
     "url": "https://github.com/pinobatch/240p-test-mini/releases/download/v0.23/240pee.nes",
     "sha256": "04f01d7372f66ea2befe325b9bd655a9fcc395a31fa46d9466286bb8f9d2e62e"},
    # The N64 test (docs/retro.md: N64 not offered, to measure): the N64brew Game Jam 2024's minigames
    {"system": "n64", "file": "gamejam2024.z64", "title": "N64brew Game Jam 2024", "author": "N64brew",
     "licence": "MIT (repository licence)", "size": 11943936, "group": "n64",
     "url": "https://github.com/n64brew/N64brew-GameJam2024/releases/download/1.2.1/gamejam2024.z64",
     "sha256": "6856206289fbfc9a79cae73c19f51fec9e383de550e058556e26dead925cfae1"},
    # The second N64 ROM (games n64): plain 2020 libdragon code, which tells a ROM's own trap for the
    # recompiler from a recompiler that fails everywhere; and the N64 pad's map, for the DualSense
    {"system": "n64", "file": "n64_controller_test.z64", "title": "N64 Controller Test", "author": "Ryzee119",
     "licence": "MIT", "size": 2097152, "group": "n64",
     "url": "https://github.com/Ryzee119/n64_controller_test/releases/download/build-202008190836/main.z64",
     "sha256": "6b042a945797401b2fb4f6dea11ace65ea07ebf6557830b7bda665826a0a2b2b"},
    # MAME's own free ROMs: their rights holders let mamedev.org offer them for non-commercial use. Both
    # sets match FinalBurn Neo's DAT and MAME 2003-Plus' to the last chip (Juegos plays them with FBNeo)
    {"system": "arcade", "file": "gridlee.zip", "title": "Gridlee", "author": "Videa (Howard Delman)",
     "licence": "Free for non-commercial use, by permission of its rights holders (mamedev.org)", "size": 25516,
     "group": "arcade", "url": "https://www.mamedev.org/roms/gridlee/gridlee.zip",
     "sha256": "df977ceba0ae1c8d0ecf489ae8423390ff5c7c76ce95f5ee6ba9bc892b18056e"},
    {"system": "arcade", "file": "robby.zip", "title": "Robby Roto", "author": "Bally Midway (Jay Fenton)",
     "licence": "Free for non-commercial use, by permission of its rights holders (mamedev.org)", "size": 27915,
     "group": "arcade", "url": "https://www.mamedev.org/roms/robby/robby.zip",
     "sha256": "d3f7ae3afeeedb7d2476ea05e326a6a6f6e851c969f07a1de36133fcb4d0a8d8"},
)
# Free games that come as an archive: its members go to a folder of Juegos (strip: the archive's own top
# folder; members: only these; rename: a file kept under another name, as two archives share a readme),
# with a .scummvm file naming a ScummVM game. Each archive's readme stays with its files, as its licence
# asks. Spanish where the game has it: Lure's Spanish release, Drascula with its Spanish voices (PACKET.004
# of the international pack, ScummVM's detection's Spanish set) and its music
FREE_ARCHIVES = (
    {"folder": "Doom/Freedoom", "title": "Freedoom", "author": "The Freedoom project", "licence": "BSD-3-Clause",
     "group": "engines", "size": 24143781, "strip": "freedoom-0.13.0/",
     "members": ("freedoom1.wad", "freedoom2.wad", "COPYING.txt", "CREDITS.txt", "CREDITS-MUSIC.txt"),
     "url": "https://github.com/freedoom/freedoom/releases/download/v0.13.0/freedoom-0.13.0.zip",
     "sha256": "3f9b264f3e3ce503b4fb7f6bdcb1f419d93c7b546f4df3e874dd878db9688f59",
     "titles": {"freedoom1.wad": "Freedoom: Phase 1", "freedoom2.wad": "Freedoom: Phase 2"}},
    {"folder": "ScummVM/Beneath a Steel Sky", "title": "Beneath a Steel Sky", "author": "Revolution Software",
     "licence": "Freeware: free distribution with its readme (Revolution Software)", "group": "engines",
     "size": 69377781, "strip": "bass-cd-1.2/", "scummvm": "sky",
     "url": "https://downloads.scummvm.org/frs/extras/Beneath%20a%20Steel%20Sky/bass-cd-1.2.zip",
     "sha256": "53209b9400eab6fd7fa71518b2f357c8de75cfeaa5ba57024575ab79cc974593"},
    {"folder": "ScummVM/Flight of the Amazon Queen", "title": "Flight of the Amazon Queen",
     "author": "John Passfield and Steve Stamatiadis",
     "licence": "Freeware: free distribution with its readme (its authors)", "group": "engines",
     "size": 33744817, "strip": "", "scummvm": "queen",
     "url": "https://downloads.scummvm.org/frs/extras/Flight%20of%20the%20Amazon%20Queen/FOTAQ_Talkie-1.1.zip",
     "sha256": "a25cdd5e003a0a5e402af99b218cc7ea81ad032cb36b8c05df3bd1167038d8a8"},
    {"folder": "ScummVM/Lure of the Temptress", "title": "Lure of the Temptress", "author": "Revolution Software",
     "licence": "Freeware: free distribution with its LICENSE.txt (Revolution Software)", "group": "engines",
     "size": 2176970, "strip": "lure-es/", "scummvm": "lure",
     "url": "https://downloads.scummvm.org/frs/extras/Lure%20of%20the%20Temptress/lure-es-1.1.zip",
     "sha256": "9306b9faad8c0a8189d3cbbfead511fc4d993655cc845cb8e15369baed2f7bb7"},
    {"folder": "ScummVM/Drascula", "title": "Drascula: The Vampire Strikes Back", "author": "Alcachofa Soft",
     "licence": "Freeware: free distribution with its readme (Alcachofa Soft)", "group": "engines",
     "size": 32842993, "strip": "", "scummvm": "drascula",
     "url": "https://downloads.scummvm.org/frs/extras/Drascula_%20The%20Vampire%20Strikes%20Back/drascula-1.0.zip",
     "sha256": "b731f6cb5a22ba8b4c3b3362f570b9a10a67b6cb0b395394b19a94b36e4e42de"},
    {"folder": "ScummVM/Drascula", "title": "Drascula (en español)", "author": "Alcachofa Soft",
     "licence": "Freeware: free distribution with its readme (Alcachofa Soft)", "group": "engines",
     "size": 34855203, "strip": "drascula-int-1.1/", "members": ("PACKET.004", "readme.txt"),
     "rename": {"readme.txt": "readme-int.txt"},
     "url": "https://downloads.scummvm.org/frs/extras/Drascula_%20The%20Vampire%20Strikes%20Back/drascula-int-1.1.zip",
     "sha256": "24d894925c02993d0cd59013cd228b5e5c68c77d0dc57045a2aa2aba4e344388"},
    {"folder": "ScummVM/Drascula", "title": "Drascula (música)", "author": "Alcachofa Soft",
     "licence": "Freeware: free distribution with its readme (Alcachofa Soft)", "group": "engines",
     "size": 36531704, "strip": "", "rename": {"readme.txt": "readme-audio.txt", "changelog": "changelog-audio.txt"},
     "url": "https://downloads.scummvm.org/frs/extras/Drascula_%20The%20Vampire%20Strikes%20Back/drascula-audio-2.0.zip",
     "sha256": "7e6afba36eed13dd02e0360119e9a6a8d0e7b334ddc11d7c46ab7faceb8fe401"},
)
for _archive in FREE_ARCHIVES:
    if _archive.get("scummvm"):
        _archive["titles"] = {_archive["scummvm"] + ".scummvm": _archive["title"]}
# The verdict's game, started through Juegos' own start with its core named (Nestopia)
GAME_VERDICT = "NES/nova.nes"
# One game per core that has a free one, for verify --with: (group, core, its path in Juegos or None for a
# game that is its core, title)
GAME_CHECKS = (
    ("base", "game.libretro.nestopia", "NES/nova.nes", "Nova the Squirrel"),
    ("base", "game.libretro.gambatte", "Game Boy/libbet.gb", "Libbet and the Magic Floor"),
    ("base", "game.libretro.mgba", "Game Boy Advance/240pee_mb.gba", "240p Test Suite (GBA)"),
    ("n64", "game.libretro.mupen64plus-nx", "Nintendo 64/gamejam2024.z64", "N64brew Game Jam 2024"),
    ("arcade", "game.libretro.fbneo", "Arcade/gridlee.zip", "Gridlee"),
    ("engines", "game.libretro.prboom", "Doom/Freedoom/freedoom1.wad", "Freedoom: Phase 1"),
    ("engines", "game.libretro.scummvm", "ScummVM/Lure of the Temptress/lure.scummvm", "Lure of the Temptress"),
    ("engines", "game.libretro.nx", None, "Cave Story"),
    ("included", "game.libretro.mrboom", None, "Mr.Boom"),
    ("included", "game.libretro.dinothawr", None, "Dinothawr"),
)
GAME_SETTINGS = (("gamesgeneral.enableautosave", True), ("gamesgeneral.enablerewind", False),
                 ("input.enablejoystick", True))
GAME_LOG = re.compile(r"GameClient|RetroPlayer|game\.libretro|ADDON: (caching|Could not)|Failed to play game|"
                      r"CPeripheralBusAndroid|appearance|Savestate|dlopen|internal error", re.I)
# What Kodi's log says once a core runs a game (Kodi 22 RC2 on the PC: "GameClient: ... declares 60.099 fps",
# "Running the core's first frame", "First software frame from the core: 256x224")
LOADED_MARKS = ("GameClient: Loading", "declares", "first frame", "First software frame", "First hardware frame")
GAME_FAIL = re.compile(r"Failed to play game|had an internal error|Could not locate|dlopen failed|"
                       r"can't be found|Failed to load", re.I)
ADD_CHUNK = 40  # files per undo command of games add


def juegos_path(*parts):
    return "/".join((GAMES_FOLDER,) + tuple(part for part in parts if part))


def game_path(game):
    return juegos_path(juegos.BY_KEY[game["system"]].name, game["file"])


def old_game_path(game):
    return "{}/{}/{}".format(OLD_GAMES_FOLDER, game.get("old", game["system"]), game["file"])


def archive_path(archive):
    return juegos_path(*archive["folder"].split("/"))


def game_lines(text):
    """Kodi's log lines about a game starting, and whether they say it loaded and what failed."""
    lines = [line for line in (text or "").splitlines() if GAME_LOG.search(line)]
    loaded = any(mark in line for line in lines for mark in LOADED_MARKS)
    failures = [line for line in lines if GAME_FAIL.search(line)]
    return lines, loaded, failures


def chosen_groups(args):
    groups = set(getattr(args, "with_", None) or ())
    return set(CORE_GROUPS) - {"base"} if "all" in groups else groups


def wanted_cores(groups):
    return GAME_CORES + tuple(core for group in CORE_GROUPS if group in groups for core in CORE_GROUPS[group])


def free_titles():
    """titles.json for Juegos: every free game's and archive's listed file, its title, licence and author
    (Juegos' hero says them: "De NovaSquirrel · Licencia GPL-3.0")."""
    titles = {game["file"]: {"title": game["title"], "licence": game["licence"], "author": game["author"]}
              for game in FREE_GAMES}
    for archive in FREE_ARCHIVES:
        for name, title in (archive.get("titles") or {}).items():
            titles[name] = {"title": title, "licence": archive["licence"], "author": archive["author"]}
    return titles


def download(ctx, entry, local):
    """An entry's file in the cache, downloaded once and checked against its pins; False when it does not
    check (then nothing of it is copied)."""
    import urllib.request
    data = local.read_bytes() if local.exists() else b""
    if hashlib.sha256(data).hexdigest() == entry["sha256"]:
        return True
    request = urllib.request.Request(entry["url"], headers={"User-Agent": "kodyfin-tvnight"})
    with urllib.request.urlopen(request, timeout=300) as response:
        data = response.read()
    if len(data) != entry["size"] or hashlib.sha256(data).hexdigest() != entry["sha256"]:
        ctx.say("  {}: no coincide con su huella; no lo copio".format(entry["url"].rsplit("/", 1)[-1]))
        return False
    local.write_bytes(data)
    return True


def unpack(archive, local, staging):
    """An archive's members, without its top folder, into staging/<its folder>, and its .scummvm file."""
    target = staging.joinpath(*archive["folder"].split("/"))
    target.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(local) as packed:
        for member in packed.infolist():
            name = member.filename
            if member.is_dir() or name.startswith("__MACOSX/") or not name.startswith(archive["strip"]):
                continue
            relative = name[len(archive["strip"]):]
            if archive.get("members") and relative not in archive["members"]:
                continue
            relative = (archive.get("rename") or {}).get(relative, relative)
            path = target.joinpath(*relative.split("/"))
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(packed.read(member))
    if archive.get("scummvm"):
        (target / (archive["scummvm"] + ".scummvm")).write_text(archive["scummvm"], encoding="utf-8")
    return target


def fetch_free_games(ctx, groups=()):
    """The free games of the chosen groups in the session's cache, checked against their pins, the archives
    unpacked into games-cache/staging; their licences in LICENCES.txt and titles.json for Juegos (each listed
    file's title and licence). Returns ([(game, local path)], [(archive's folder in Juegos, staged folder)])."""
    cache = ctx.session.folder("games-cache")
    staging = cache / "staging"
    files, folders, notes = [], [], []
    for game in FREE_GAMES:
        if game["group"] and game["group"] not in groups:
            continue
        local = cache / game["file"]
        if download(ctx, game, local):
            files.append((game, local))
            notes.append("{} ({}): {} · {} · {}".format(game["title"], game["file"], game["licence"],
                                                         game["author"], game["url"]))
    for archive in FREE_ARCHIVES:
        if archive["group"] not in groups:
            continue
        local = cache / urllib.parse.unquote(archive["url"].rsplit("/", 1)[-1])
        if download(ctx, archive, local):
            staged = unpack(archive, local, staging)
            if archive["folder"] not in [folder for folder, _ in folders]:
                folders.append((archive["folder"], staged))
            notes.append("{} ({}): {} · {} · {}".format(archive["title"], archive["folder"], archive["licence"],
                                                         archive["author"], archive["url"]))
    (cache / "LICENCES.txt").write_text("\n".join(notes) + "\n", encoding="utf-8")
    (cache / "titles.json").write_text(json.dumps(free_titles(), ensure_ascii=False, indent=1), encoding="utf-8")
    return files, folders


def games_state(ctx):
    """Kodi's storage access, and the files in Juegos and in the old staging folder."""
    storage = parse_appops_mode(ctx.device.shell("appops get {} MANAGE_EXTERNAL_STORAGE".format(KODI)).out,
                                "MANAGE_EXTERNAL_STORAGE")
    listing = ctx.device.shell("find {} {} -maxdepth 4 -type f 2>/dev/null || true".format(
        GAMES_FOLDER, OLD_GAMES_FOLDER)).out
    files = [line.strip() for line in listing.splitlines() if line.strip().startswith("/")]
    return {"storage": storage, "juegos": {path for path in files if path.startswith(GAMES_FOLDER + "/")},
            "old": {path for path in files if path.startswith(OLD_GAMES_FOLDER + "/")}}


def cmd_games(ctx):
    action = ctx.args.action
    if action == "restore":
        return run_restore(ctx, "games")
    if action == "add":
        return games_add(ctx)
    state = games_state(ctx)
    ctx.say("Acceso de Kodi a todos los archivos (MANAGE_EXTERNAL_STORAGE): {}".format(state["storage"] or "?"))
    ctx.say("Juegos ({}): {} archivos; en la carpeta vieja ({}): {}".format(
        GAMES_FOLDER, len(state["juegos"]), OLD_GAMES_FOLDER, len(state["old"])))
    try:
        installed = ctx.kodi.versions()
        settings = {key: ctx.kodi.setting(key) for key, _ in GAME_SETTINGS}
    except (SystemExit, Exception) as error:  # dev.py exits when Kodi or the bridge do not answer
        ctx.session.log("games: Kodi does not answer: {}".format(error))
        ctx.say("Kodi no responde por JSON-RPC ({}). ¿Kodi delante? python tools/dev.py front".format(str(error)[:120]))
        return 1
    groups = chosen_groups(ctx.args)
    ctx.say("Núcleos de Juegos instalados: {} de {}".format(sum(core in installed for core in ALL_CORES),
                                                            len(ALL_CORES)))
    for group, members in CORE_GROUPS.items():
        absent = [core.split(".", 2)[2] for core in members if core not in installed]
        ctx.say("  {:10} {}".format(group, "todos" if not absent else "faltan " + ", ".join(absent)))
    for key, value in GAME_SETTINGS:
        ctx.say("  {:32} {} {}".format(key, json.dumps(settings.get(key)),
                                       "" if settings.get(key) == value else "-> {}".format(json.dumps(value))))
    if action == "plan":
        for game in FREE_GAMES:
            ctx.say("  Juego libre: {} ({}, {}){}".format(game["title"], game_path(game), game["licence"],
                                                           " con --with " + game["group"] if game["group"] else ""))
        for archive in FREE_ARCHIVES:
            ctx.say("  Juego libre: {} ({}, {}) con --with {}".format(archive["title"], archive_path(archive),
                                                                       archive["licence"], archive["group"]))
        ctx.say("Siguiente: python tools/tvnight.py games apply --yes [--with <grupo>|all]")
        return 0
    if action == "verify":
        return games_verify(ctx, installed, groups)
    if action == "n64":
        return games_n64(ctx, installed)
    return games_apply(ctx, state, installed, settings, groups)


def games_apply(ctx, state, installed, settings, groups):
    """The old staging's free games moved into Juegos, the chosen groups' free games copied there, titles.json,
    the cores through Kodi's installer, Kodi's game settings; each with its undo written first."""
    ctx.dry_note()
    missing = [core for core in wanted_cores(groups) if core not in installed]
    present = state["juegos"]
    moves = [game for game in FREE_GAMES if old_game_path(game) in state["old"] and game_path(game) not in present]
    old_titles = OLD_GAMES_FOLDER + "/titles.json"
    if not ctx.writes:
        for game in moves:
            ctx.say("  (prueba) mv {} {}".format(old_game_path(game), game_path(game)))
        for game in FREE_GAMES:
            if (not game["group"] or game["group"] in groups) and game not in moves and game_path(game) not in present:
                ctx.say("  (prueba) adb push {} {}".format(game["file"], game_path(game)))
        for archive in FREE_ARCHIVES:
            if archive["group"] in groups:
                ctx.say("  (prueba) adb push {} {}".format(archive["title"], archive_path(archive)))
        ctx.say("  (prueba) adb push titles.json {}/titles.json".format(META_FOLDER))
        for core in missing:
            ctx.say("  (prueba) InstallAddon({}) y Sí con SendClick(10100,11)".format(core))
        return 0
    ok = True
    # The games the step copied to the old folder, renamed into Juegos (the same storage)
    for game in moves:
        old, new = old_game_path(game), game_path(game)
        ident = ctx.session.journal.plan(ctx.session.run, "games", "move", game["file"], [new], [
            {"shell": "mkdir -p {} && mv {} {}".format(shlex.quote(old.rsplit("/", 1)[0]), shlex.quote(new),
                                                     shlex.quote(old))}], old)
        restore_script(ctx.session, "games")
        ctx.session.journal.mark(ident, "applying")
        done = ctx.device.shell("mkdir -p {} && mv {} {}".format(shlex.quote(new.rsplit("/", 1)[0]), shlex.quote(old),
                                                               shlex.quote(new)), write=True).ok
        ctx.session.journal.mark(ident, "done", done)
        ok = ok and done
    if moves:
        ctx.say("Juegos de la carpeta vieja movidos a Juegos: {}".format(len(moves)))
    files, folders = fetch_free_games(ctx, groups)
    copies = [(game, local) for game, local in files if game not in moves and game_path(game) not in present]
    archives = [(folder, staged) for folder, staged in folders
                if not any(path.startswith(juegos_path(*folder.split("/")) + "/") for path in present)]
    paths = [game_path(game) for game, _ in copies] + [juegos_path(*folder.split("/")) for folder, _ in archives]
    titles_path = META_FOLDER + "/titles.json"
    undo = [{"shell": "rm -rf " + " ".join(shlex.quote(path) for path in paths)}] if paths else []
    if titles_path not in present:
        undo.append({"shell": "rm -f " + shlex.quote(titles_path)})
    ident = ctx.session.journal.plan(ctx.session.run, "games", "files", "juegos libres", paths + [titles_path], undo,
                                     {"juegos": len(present)})
    restore_script(ctx.session, "games")
    ctx.session.journal.mark(ident, "applying")
    for game, local in copies:
        ctx.device.shell("mkdir -p {}".format(shlex.quote(game_path(game).rsplit("/", 1)[0])), write=True)
        ok = ctx.device.call(["push", str(local), game_path(game)], write=True, timeout=120).ok and ok
    for folder, staged in archives:
        parent = juegos_path(*folder.split("/")[:-1])
        ctx.device.shell("mkdir -p {}".format(shlex.quote(parent)), write=True)
        ok = ctx.device.call(["push", str(staged), parent + "/"], write=True, timeout=900).ok and ok
    ctx.device.shell("mkdir -p {}".format(shlex.quote(META_FOLDER)), write=True)
    titles = ctx.session.path / "games-cache" / "titles.json"
    ok = ctx.device.call(["push", str(titles), titles_path], write=True).ok and ok
    if old_titles in state["old"]:
        ctx.device.shell("rm -f {}".format(shlex.quote(old_titles)), write=True)  # ours, now in Juegos
    ctx.session.journal.mark(ident, "done", ok)
    ctx.say("Juegos libres en la tele: {} archivos y {} carpetas nuevos: {}".format(
        len(copies), len(archives), "hecho" if ok else "FALLO (ver tvnight.log)"))
    failed = 0
    for core in missing:
        ident = ctx.session.journal.plan(ctx.session.run, "games", "cores", core, ["InstallAddon({})".format(core)],
                                         [{"kodi": "enabled", "addon": core, "value": False}], None)
        restore_script(ctx.session, "games")
        ctx.session.journal.mark(ident, "applying")
        done = ctx.kodi.install_addon(core)
        ctx.session.journal.mark(ident, "done", done)
        ctx.say("  {}: {}".format(core, "instalado" if done else "NO (Kodi no lo ofreció o no terminó)"))
        failed += 0 if done else 1
    for key, value in GAME_SETTINGS:
        now = settings.get(key)
        if now is None or now == value:
            continue
        ident = ctx.session.journal.plan(ctx.session.run, "games", "settings", key, [key],
                                         [{"kodi": "setting", "key": key, "value": now}], now)
        restore_script(ctx.session, "games")
        ctx.session.journal.mark(ident, "applying")
        ctx.session.journal.mark(ident, "done", ctx.kodi.set_setting(key, value))
    ctx.kodi.notify("games.scan")  # the service makes Juegos' index again
    ctx.say("Siguiente: python tools/tvnight.py games verify --yes (arranca un juego unos segundos)")
    return 0 if ok and not failed else 1


# ----- games add: the household's own games, from a folder of the computer ---------------------------------

def add_plan(folder):
    """[(local file, its path on the TV, size)] and [skipped local files]: each file Juegos may sort goes to
    its top level, where service.kodyfin sorts it (one sorter), or to a system's folder when it sits in a
    folder named as that system here (the user's sorting wins); any other file stays on the computer."""
    picked, skipped, taken = [], [], set()
    for path in sorted(folder.rglob("*")):
        if not path.is_file():
            continue
        relative = path.relative_to(folder).parts
        if not juegos.accepted(path.name):
            skipped.append(path)
            continue
        entry = next((juegos.folder_system(part) for part in relative[:-1] if juegos.folder_system(part)), None)
        remote = juegos_path(entry.name if entry else "", path.name)
        if remote in taken:
            skipped.append(path)  # another file of the same name goes there
            continue
        taken.add(remote)
        picked.append((path, remote, path.stat().st_size))
    return picked, skipped


def add_undo(picked):
    """Commands that take the copies away again wherever the service sorted them in Juegos: each by its
    name and size, ADD_CHUNK files a command."""
    commands = []
    for start in range(0, len(picked), ADD_CHUNK):
        chunk = picked[start:start + ADD_CHUNK]
        tests = " -o ".join("\\( -name {} -size {}c \\)".format(shlex.quote(remote.rsplit("/", 1)[1]), size)
                            for _, remote, size in chunk)
        commands.append({"shell": "find {} -type f \\( {} \\) -delete".format(GAMES_FOLDER, tests)})
    return commands


def games_add(ctx):
    folder = Path(ctx.args.folder or "").expanduser()
    if not ctx.args.folder or not folder.is_dir():
        ctx.say("Dime una carpeta del ordenador: python tools/tvnight.py games add <carpeta> [--yes]")
        return 1
    picked, skipped = add_plan(folder)
    total = sum(size for _, _, size in picked)
    ctx.say("{} juegos ({:.1f} MB) para Juegos de la tele; {} archivos se quedan en el ordenador".format(
        len(picked), total / 1e6, len(skipped)))
    for path in skipped[:20]:
        ctx.say("  se queda: {}".format(path.relative_to(folder)))
    if len(skipped) > 20:
        ctx.say("  ... y {} más".format(len(skipped) - 20))
    ctx.dry_note()
    if not ctx.writes:
        for local, remote, _ in picked[:30]:
            ctx.say("  (prueba) adb push {} {}".format(local.relative_to(folder), remote))
        if len(picked) > 30:
            ctx.say("  (prueba) ... y {} más".format(len(picked) - 30))
        return 0
    if not picked:
        return 0
    ident = ctx.session.journal.plan(ctx.session.run, "games", "add", folder.name or "carpeta",
                                     [remote for _, remote, _ in picked], add_undo(picked), None)
    restore_script(ctx.session, "games")
    ctx.session.journal.mark(ident, "applying")
    ok, made = True, set()
    for local, remote, _ in picked:
        parent = remote.rsplit("/", 1)[0]
        if parent not in made:
            ctx.device.shell("mkdir -p {}".format(shlex.quote(parent)), write=True)
            made.add(parent)
        ok = ctx.device.call(["push", str(local), remote], write=True, timeout=1800).ok and ok
    ctx.session.journal.mark(ident, "done", ok)
    ctx.kodi.notify("games.scan")  # the service sorts them now
    ctx.say("Copiados a Juegos: {}. La tele los ordena por consola en unos segundos.".format(
        "todos" if ok else "con FALLOS (ver tvnight.log)"))
    return 0 if ok else 1


# ----- games verify: a game started for a few seconds per core ------------------------------------------------

def start_game(ctx, core, path, title, platform, keep=False, alive=None):
    """Start a game through Juegos' own start (its core named, so Kodi asks nothing; afresh, past its saves);
    a game that is its core with none. keep: the core's options as they are (the plugin's options=keep), else
    the plugin sets those Kodyfin wants. Never PlayMedia: it names no core, and with cores still to install in
    Kodi's repository Kodi asks which emulator (TV, 1 December 2026). alive: a check that Kodi is the same
    process, else the wait ends (a core that took Kodi down). True once Kodi plays a game."""
    params = {"action": "playgame", "core": core, "title": title, "from": "start"}
    if keep:
        params["options"] = "keep"
    if path:
        params.update({"file": path, "platform": platform})
    ctx.kodi.quietly(ctx.kodi.dev.bridge, "async", "RunPlugin(plugin://plugin.video.kodyfin/?{})".format(
        urllib.parse.urlencode(params)))
    for attempt in range(40):
        time.sleep(0.5)
        if alive is not None and not alive():
            return False
        try:
            has_game, asking = ctx.kodi.booleans(["Player.HasGame", "Window.IsActive(selectdialog)"])
        except Exception as error:  # Kodi busy opening the game
            ctx.session.log("verify: {}".format(error))
            continue
        if has_game:
            return True
        if asking:
            ctx.kodi.quietly(ctx.kodi.dev.rpc, "Input.Select")
    return False


def stop_game(ctx):
    players = ctx.kodi.quietly(ctx.kodi.dev.rpc, "Player.GetActivePlayers")[1]
    for player in players if isinstance(players, list) else []:
        if isinstance(player, dict) and "playerid" in player:
            ctx.kodi.quietly(ctx.kodi.dev.rpc, "Player.Stop", {"playerid": player["playerid"]})
    time.sleep(2)


def games_verify(ctx, installed, groups):
    """Path A or B: the verdict's free game started for a few seconds through Juegos, Kodi's log read from
    before it started, then stopped; with --with, one game per core of those groups that has a free one
    (the others said installed or not). The lines in games-verify.log, a capture per game."""
    checks = [check for check in GAME_CHECKS if check[0] == "base" or check[0] in groups]
    if not ctx.writes:
        for _, core, path, title in checks:
            ctx.say("  (prueba) {} con {}, 8 s de juego, Player.Stop".format(title, core))
        return 0
    present = games_state(ctx)["juegos"]
    verdict = None
    kept = []
    for group, core, relative, title in checks:
        path = juegos_path(*relative.split("/")) if relative else None
        if core not in installed:
            ctx.say("  {}: {} no está instalado".format(title, core))
            continue
        if path and path not in present:
            ctx.say("  {}: no está en Juegos (games apply --yes{})".format(
                title, "" if group == "base" else " --with " + group))
            continue
        mark = int((re.findall(r"\d+", ctx.device.shell("wc -l < {}".format(KODI_LOG)).out) or ["0"])[0])
        entry = juegos.folder_system(relative.split("/")[0]) if relative else None
        seen_game = start_game(ctx, core, path, title, entry.name if entry else "")
        if seen_game:
            time.sleep(8)  # a few seconds of frames and sound, and the pad's map in the log
            result = ctx.device.call(["exec-out", "screencap", "-p"], write=True, quiet=True)
            if result.ok and result.data:
                (ctx.session.path / "games-verify-{}.png".format(core.split(".", 2)[2])).write_bytes(result.data)
        stop_game(ctx)
        lines, loaded, failures = game_lines(ctx.device.shell("tail -n +{} {}".format(mark + 1, KODI_LOG), quiet=True).out)
        kept.extend(["== " + title] + lines)
        good = seen_game and loaded and not failures
        ctx.say("  {}: {}".format(title, "juega ({})".format(core) if good else "NO ({}{})".format(
            "abrió" if seen_game else "no abrió", ", con errores" if failures else "")))
        for line in failures[-4:]:
            ctx.say("    " + line[-200:])
        if verdict is None:
            verdict = good
    (ctx.session.path / "games-verify.log").write_text(ctx.session.mask("\n".join(kept)) + "\n", encoding="utf-8")
    others = [core for core in ALL_CORES if core not in {check[1] for check in checks}]
    ctx.say("Núcleos sin juego libre para probarlos: {} instalados de {}".format(
        sum(core in installed for core in others), len(others)))
    if verdict:
        ctx.say("VEREDICTO: camino A. Kodi juega en la tele (Player.HasGame, el núcleo cargado). Capturas en {}".format(
            ctx.session.path))
        return 0
    ctx.say("VEREDICTO: camino B (o C). Líneas en {}".format(ctx.session.path / "games-verify.log"))
    return 1


# ----- games n64: Nintendo 64 that never takes Kodi down ------------------------------------------------------
# Mupen64Plus-Next's recompiler ends Kodi's process on code it cannot block (new_dynarec.c's exit(1), seen with
# the N64brew Game Jam 2024 on 1 December 2026). Kodyfin now picks the CPU core per game
# (kodyfin.games.core_options: the recompiler only for a licensed cartridge). Each case starts a ROM, watches
# Kodi's process, captures the screen and keeps the log's lines on the CPU core, the RSP, the RDP and the
# first frame; a Kodi that went down is started again.
N64_CORE = "game.libretro.mupen64plus-nx"
N64_TRIED = ("mupen64plus-cpucore", "mupen64plus-rsp-plugin", "mupen64plus-rdp-plugin")
N64_JAM = "Nintendo 64/gamejam2024.z64"
N64_PADS = "Nintendo 64/n64_controller_test.z64"
# (label, ROM in Juegos, the core's options set first, seconds watched, only with --crash). Every case starts
# through Juegos' own start, the core named (PlayMedia names none: with N64 cores still to install in Kodi's
# repository, Kodi asked which emulator and the game never started, TV, 1 December 2026). No options: Kodyfin's
# rule picks the CPU core; options: set through the bridge and kept (the plugin's options=keep)
N64_CASES = (
    ("jam con la regla de Kodyfin (intérprete, RSP HLE)", N64_JAM, {}, 45, False),
    ("test de mandos con la regla de Kodyfin (intérprete)", N64_PADS, {}, 30, False),
    ("jam con intérprete y RSP cxd4 (LLE)", N64_JAM,
     {"mupen64plus-cpucore": "cached_interpreter", "mupen64plus-rsp-plugin": "cxd4"}, 60, False),
    ("jam con el recompilador a la fuerza (Kodi cae; Kodyfin debe recordarlo)", N64_JAM,
     {"mupen64plus-cpucore": "dynamic_recompiler"}, 30, True),
)
SERVICE_DATA = "/sdcard/Android/data/org.xbmc.kodi/files/.kodi/userdata/addon_data/service.kodyfin"
N64_LOG = re.compile(r"R4300|dynarec|oops|Unknown CIC|RSP|GLideN64|angrylion|First (software|hardware) frame|"
                     r"Failed to play game|internal error|kodyfin games|GameClient", re.I)


def n64_settings(ctx):
    """The tried options' values on the TV's Mupen64Plus-Next, or None when the bridge refuses them."""
    found = {}
    for key in N64_TRIED:
        ok, value, _ = ctx.kodi.quietly(ctx.kodi.dev.bridge, "getsetting", N64_CORE, key)
        if not ok or "value " not in str(value):
            return None
        found[key] = ctx.kodi.dev.bridge_value(value)
    return found


def n64_set(ctx, options):
    return all(ctx.kodi.quietly(ctx.kodi.dev.bridge, "setting", N64_CORE, key, value)[0]
               for key, value in options.items())


def kodi_pid(ctx):
    return ctx.device.shell("pidof {} || true".format(KODI), quiet=True).out.strip()


def first_frame_after(lines):
    """Seconds from Juegos' start to the core's first frame in Kodi's log lines, or None."""
    def stamp(line):
        found = re.search(r"(\d\d):(\d\d):(\d\d\.\d+)", line)
        return int(found.group(1)) * 3600 + int(found.group(2)) * 60 + float(found.group(3)) if found else None
    begun = next((stamp(line) for line in lines if "kodyfin games: playing" in line), None)
    frame = next((stamp(line) for line in lines if re.search(r"First (software|hardware) frame", line)), None)
    return round(frame - begun, 1) if begun is not None and frame is not None else None


def n64_case(ctx, number, label, rom, options, seconds):
    """One case: (outcome, log lines). The capture is games-n64-<number>.png in the session."""
    mark = int((re.findall(r"\d+", ctx.device.shell("wc -l < {}".format(KODI_LOG), quiet=True).out) or ["0"])[0])
    pid = kodi_pid(ctx)
    if options and not n64_set(ctx, options):
        return "no se pudieron poner las opciones (ver tvnight.log)", []
    title = rom.rsplit("/", 1)[-1]
    playing = start_game(ctx, N64_CORE, rom, title, "Nintendo 64", keep=bool(options),
                         alive=lambda: kodi_pid(ctx) == pid)
    went_down = kodi_pid(ctx) != pid
    started = time.time()
    while time.time() - started < seconds:
        time.sleep(2)
        if kodi_pid(ctx) != pid:
            went_down = True
            break
        if time.time() - started > 8 and not (ctx.session.path / "games-n64-{}.png".format(number)).exists():
            shot = ctx.device.call(["exec-out", "screencap", "-p"], write=True, quiet=True)
            if shot.ok and shot.data:
                (ctx.session.path / "games-n64-{}.png".format(number)).write_bytes(shot.data)
    if not went_down:
        stop_game(ctx)
        went_down = kodi_pid(ctx) != pid
    if went_down:
        log_text = ctx.device.shell("tail -n 60 {}".format(KODI_LOG.replace("kodi.log", "kodi.old.log")), quiet=True).out
        crash = ctx.device.shell("logcat -b crash -d -t 40", quiet=True).out
        lines = [line for line in log_text.splitlines() if N64_LOG.search(line)] + ["-- logcat -b crash"] + \
            crash.splitlines()[-25:]
        ctx.kodi.quietly(ctx.kodi.dev.wait_for_rpc, 60)  # Android starts Kodi again by itself
        if kodi_pid(ctx) == "":
            ctx.kodi.quietly(ctx.kodi.dev.TARGET.start)
            ctx.kodi.quietly(ctx.kodi.dev.wait_for_rpc, 120)
        time.sleep(5)  # the service's start: a recompiler start's note left behind becomes an unsafe game
        unsafe = ctx.device.shell("cat {}/{} 2>/dev/null || true".format(SERVICE_DATA, juegos.UNSAFE), quiet=True).out
        remembered = title in unsafe
        lines.append("-- {}: {}".format(juegos.UNSAFE, unsafe.strip() or "(none)"))
        return "CERRÓ KODI (Kodi ha vuelto a arrancar; {})".format(
            "Kodyfin lo recuerda: la próxima vez, intérprete" if remembered else "Kodyfin NO lo recuerda"), lines
    lines = [line for line in ctx.device.shell("tail -n +{} {}".format(mark + 1, KODI_LOG), quiet=True).out.splitlines()
             if N64_LOG.search(line)]
    mode = next((line.split("emulator:", 1)[1].strip() for line in lines if "Starting R4300 emulator:" in line), "?")
    after = first_frame_after(lines)
    return "Kodi sigue vivo; CPU: {}; {}{}".format(
        mode, "primera imagen a los {} s".format(after) if after is not None else "sin primera imagen en el log",
        "" if playing else "; no llegó a jugar"), lines


def games_n64(ctx, installed):
    """Nintendo 64 on the TV without Kodi going down: the cases above one by one, the core's options put back
    after them (and by games restore --yes). Lines in games-n64.log, a capture per case."""
    if N64_CORE not in installed:
        ctx.say("{} no está instalado: python tools/tvnight.py games apply --yes --with n64".format(N64_CORE))
        return 1
    present = games_state(ctx)["juegos"]
    crash = getattr(ctx.args, "crash", False)
    cases = [case for case in N64_CASES if juegos_path(*case[1].split("/")) in present and (crash or not case[4])]
    for case in N64_CASES:
        if juegos_path(*case[1].split("/")) not in present:
            ctx.say("  {}: falta {} en Juegos (games apply --yes --with n64)".format(case[0], case[1]))
    if not crash:
        ctx.say("  (sin --crash no se prueba el recompilador a la fuerza con el jam, que cierra Kodi)")
    if not ctx.writes:
        for label, rom, options, seconds, _ in cases:
            ctx.say("  (prueba) {}: desde Juegos, {} s{}".format(label, seconds, "; antes " + ", ".join(
                "{}={}".format(key, value) for key, value in options.items()) if options else ""))
        return 0
    before = n64_settings(ctx)
    if before is None:
        ctx.say("El puente no lee las opciones del núcleo: instalo el puente nuevo (dev.py push script.kodyfin.devbridge)")
        ctx.kodi.push(["script.kodyfin.devbridge"])
        before = n64_settings(ctx)
        if before is None:
            ctx.say("Sigue sin leerlas: python tools/dev.py push script.kodyfin.devbridge, y otra vez games n64 --yes")
            return 1
    ctx.say("Opciones de {} ahora: {}".format(N64_CORE, ", ".join("{}={}".format(k, v) for k, v in before.items())))
    ident = ctx.session.journal.plan(ctx.session.run, "games", "n64", N64_CORE, list(N64_TRIED),
                                     [{"kodi": "addon", "addon": N64_CORE, "key": key, "value": value}
                                      for key, value in before.items()], before)
    restore_script(ctx.session, "games")
    ctx.session.journal.mark(ident, "applying")
    results, kept = [], []
    for number, (label, rom, options, seconds, _) in enumerate(cases, 1):
        ctx.say("  {}. {}...".format(number, label))
        outcome, lines = n64_case(ctx, number, label, juegos_path(*rom.split("/")), options, seconds)
        n64_set(ctx, before)  # each case from the same place
        results.append((number, label, outcome))
        kept.extend(["== {}. {}: {}".format(number, label, outcome)] + lines)
        ctx.say("     {}".format(outcome))
    ctx.session.journal.mark(ident, "done", True)
    (ctx.session.path / "games-n64.log").write_text(ctx.session.mask("\n".join(kept)) + "\n", encoding="utf-8")
    ctx.say("Opciones devueltas a como estaban. Líneas en {}, capturas games-n64-<n>.png".format(
        ctx.session.path / "games-n64.log"))
    return 0 if all(not outcome.startswith("CERRÓ") for _, _, outcome in results) else 1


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

    quiet = sub.add_parser("quiet", parents=[common], help="Google TV's own launcher as quiet as it can be")
    quiet.add_argument("action", choices=("plan", "apply", "restore", "check", "verify", "measure", "report"))
    quiet.add_argument("--with", dest="with_", action="append", choices=QUIET_GROUPS, default=[])
    quiet.add_argument("--extra", action="append", default=[], help="extra packages by name: " +
                       ", ".join(sorted(QUIET_EXTRA)) + " (default: " + ", ".join(QUIET_EXTRA_DEFAULT) + ")")
    quiet.add_argument("--launch", action="store_true", help="verify: press and open each, then Home")
    quiet.add_argument("--label", help="measure: before, after...")

    games = sub.add_parser("games", parents=[common], help="Juegos: cores, free games, the user's own, the verdict")
    games.add_argument("action", choices=("plan", "apply", "verify", "restore", "add", "n64"))
    games.add_argument("folder", nargs="?", help="add: a folder of this computer with the household's own games")
    games.add_argument("--with", dest="with_", action="append", choices=WITH_GROUPS, default=[],
                       help="more cores and their free games: " + ", ".join(WITH_GROUPS))
    games.add_argument("--crash", action="store_true",
                       help="n64: also the jam on the recompiler, which takes Kodi down (Kodyfin must remember it)")
    return parser


STEPS = {"backup": cmd_backup, "debloat": cmd_debloat, "settings": cmd_settings, "kodi": cmd_kodi,
         "companion": cmd_companion, "measure": cmd_measure, "apps": cmd_apps, "quiet": cmd_quiet,
         "games": cmd_games}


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
