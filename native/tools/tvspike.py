"""Vesper's spike on the TV, one step at a time: python native/tools/tvspike.py <step> [action] [--yes]

Run from the computer over adb with the user present: the household uses the TV. Nothing changes the
TV without --yes: without it a step reads what it needs and prints each command it would run, marked
"(prueba)". Every change writes its undo first, in tvsession.py's journal (journal.jsonl and
restore-<step>.sh in the session folder, %LOCALAPPDATA%\\kodyfin-tv-backups\\<date>_<time>, never the
repo), and "restore --yes" or "home restore --yes" puts it back, newest change first. Jellyfin's
address and token come from .env and reach the app through adb's stdin, never a command line; nothing
here prints them, nor the TV's address. The spike's runs are never reported to Jellyfin: the app reports
only what it plays from a page (PlayerArgs.reports), never a run this script starts, and "history"
proves it from this computer.

In this order (ask before each step):
  1  check                       read only: the device, its display modes and HDR, the sound chain, the home
  2  (this computer)             powershell -File native\\tools\\gradle.ps1 testDebugUnitTest assembleRelease assemblePlain
  3  install --yes [--variant plain] [--despite-playing]   the APK, one start, then compiled with its profile as an
                                 install would be (--despite-playing: even while something plays, with the household's OK);
                                 Panel rápido's permissions granted once (pm grant, journaled: restore revokes them)
  4  config --yes                Jellyfin's address, the dev token and its identity into the app
  5  items                       read only, from the server: 4K HDR HEVC with E-AC3 or Atmos, an anime episode
                                 with ASS, a DTS film, a 24p film; their resume points kept for step 10
  6  fluidity --yes [--trace] [--off glow,scrims,...] [--plan rows:120]
                                Inicio: the rows walked tapping (120 ms) and held (50 ms), the column;
                                --off leaves parts out to tell what a frame costs
     fluidity remote --yes       the user walks Inicio with the real remote for 20 s
  7  glass --yes                 plain, live blur (still), live blur (moving), cached blur, server blur;
                                 then a tinted panel over playing video
  8  player hdr|ass|dts|film24|all --yes    each file for 45 s; questions for the user after each
  9  live --yes [--channel NAME] Pluto TV's stitched HLS for two minutes (the live-TV risk check)
 10  history                     read only: the test titles' resume points again, compared
 11  apks                        read only: the deep links Atresplayer, Mediaset, YouTube, Netflix and the free services declare
 12  home check | home plan      read only: what replacing Google TV's home would do here
     home keys --yes             Vesper's key service (the remote's app buttons), launcherx still on
     home selfadb [--yes]        Vesper's own adb connection, which the TV asks for once (before apply); without
                                 --yes, the Cast keeper's state, counts and last run
     home pairing [--yes] [--code]   Vesper's way back after a reboot: WRITE_SECURE_SETTINGS granted (Vesper turns
                                 wireless debugging on again by itself), whether Android trusts this Wi-Fi for it,
                                 wireless debugging's TLS proved with Vesper's key, and the pairing if the TV does not
                                 trust it there (Vesper reads the code on the TV's pairing screen; --code: this
                                 computer reads it and hands it over)
     home apply --yes --replace-google-tv   NOT YET (native/docs/launcher.md): Vesper as the real home
     home cast --yes             Cast's credentials back now: through Vesper's keeper once selfadb is done, else
                                 from this computer, with launcherx shielding Home
     home restore --yes          Google TV's home back, in the safe order
 13  restore --yes               the spike's own changes undone (the config, the app)
"""

import argparse
import datetime
import hashlib
import json
import os
import re
import shlex
import subprocess
import sys
import time
import zipfile
from pathlib import Path

NATIVE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(Path(__file__).resolve().parent))
import devenv  # noqa: E402  (prints UTF-8; .env)


def main_checkout_env():
    """A worktree has no .env of its own (git ignores it): read the main checkout's."""
    if devenv.ENV_FILE.exists():
        return devenv.ENV_FILE
    try:
        common = subprocess.run(["git", "rev-parse", "--path-format=absolute", "--git-common-dir"], cwd=str(NATIVE),
                                capture_output=True, text=True, timeout=10).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return devenv.ENV_FILE
    candidate = Path(common).parent / ".env" if common else None
    return candidate if candidate and candidate.exists() else devenv.ENV_FILE


devenv.ENV_FILE = main_checkout_env()
import tvsession  # noqa: E402  (the session, its journal, adb; its secrets read the same .env)

APP = "com.vesper.tv"
ACTIVITY = APP + "/.MainActivity"
HOME_ALIAS = APP + "/.HomeAlias"
KEY_SERVICE = APP + "/com.vesper.tv.keys.KeyService"
SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
# Panel rápido (quick/QuickReader.kt): the paired Bluetooth devices and which are connected, and the Wi-Fi's name, which
# Android tells only an app with the location permission (COARSE beside FINE, as Android 12 wants them asked together)
PANEL_PERMISSIONS = ("android.permission.BLUETOOTH_CONNECT", "android.permission.ACCESS_FINE_LOCATION",
                     "android.permission.ACCESS_COARSE_LOCATION")
# Seguir viendo's cards of the household's services and Recomendado en YouTube (apps/TvListings.kt): what the TV's apps
# publish for Google TV's home, read on the TV alone; Ajustes › Inicio asks Android's own question where it is missing
LISTINGS_PERMISSION = "android.permission.READ_TV_LISTINGS"
# Vesper listening itself (ui/VoiceInput.kt): Google's speech service without its window needs the microphone, which
# the household allowed on 13 December 2026; without it Voz opens Google's window as before
VOICE_PERMISSION = "android.permission.RECORD_AUDIO"
GRANTED = PANEL_PERMISSIONS + (LISTINGS_PERMISSION, VOICE_PERMISSION)
DEV_URI = "content://com.vesper.tv.dev"
APK_ON_TV = "/data/local/tmp/vesper.apk"
LAUNCHERX = tvsession.LAUNCHERX
SETUPWRAITH = "com.google.android.tungsten.setupwraith"
AUDIOPROXY = "com.google.android.audioproxy"
HOME_QUERY = tvsession.HOME_QUERY
ROLE_HOME = tvsession.ROLE_HOME
TICKS = 100
RESULT = re.compile(r"VESPER_RESULT (\S+) (\d+)/(\d+) (.*)$")
STEP_SPIKE, STEP_HOME = "spike", "home"
PERFETTO_OUT = "/data/misc/perfetto-traces/vesper.perfetto-trace"
# Deep links: the apps whose manifests "apks" reads (any installed package matching these)
# and the free services' (Plex, Rakuten TV's tv.wuaki, Runtime's com.ammo.runtime, Pluto TV), for their titles' and channels' links
APK_PATTERNS = re.compile(r"atres|mitele|mediaset|youtube\.tv|netflix|rtve|apunt|telemadrid|3cat|ccma|eitb|canalsur|"
                          r"plexapp|wuaki|rakuten|ammo\.runtime|pluto")

FLUIDITY_PLANS = ("walk:rows:120:tap", "walk:rows:50:hold", "walk:column:120:tap")
GLASS_VARIANTS = ("plain", "live", "moving", "cached", "server")
QUESTION_SYNC = "¿El sonido va a la par con los labios, tarde o antes (a la par / tarde / antes)?"
PLAYER_CASES = {
    # case: (item key in picks.json, extras, seconds, questions for the user)
    "hdr": ("hdr", {"refresh": "mode", "subs": "none"}, 45, (
        "¿Se ve la imagen (no negra)? ¿Segundos de negro al empezar?",
        "¿La tele dice HDR (aviso al empezar, o el modo de imagen HDR)?",
        "¿La barra Sonos muestra Dolby Atmos (o Dolby Digital Plus)?",
        QUESTION_SYNC)),
    "ass": ("ass", {"refresh": "mode", "subs": "ass"}, 45, (
        "¿Se ven los subtítulos, con su estilo (fuentes, colores, posiciones, carteles)?",
        "¿Van sincronizados y sin parpadeos?")),
    "dts": ("dts", {"refresh": "mode", "subs": "none"}, 45, (
        "¿Se oye bien por la barra (5.1 PCM, sin cortes)?",
        QUESTION_SYNC)),
}
REFRESH_STRATEGIES = ("mode", "surface", "seamless")
QUESTIONS_24P = ("¿Segundos de imagen negra al cambiar de modo (0 si ninguno)?",
                 "¿Se ve fluido (sin tirones de 3:2) en un travelling?",
                 QUESTION_SYNC)
# The player's switches (PlayerArgs), passed as they are: tunneling, Dolby Vision, sound, ASS, subtitles, controls
PLAYER_SWITCHES = ("tunnel", "dv", "audio", "ass", "subs", "overlay")


# ----- small pure helpers (read on the computer) ------------------------------------------------------

def collect_results(text):
    """logcat lines -> {result id: parsed JSON} for every result whose parts all arrived."""
    parts = {}
    for line in text.splitlines():
        match = RESULT.search(line)
        if not match:
            continue
        ident, index, total, piece = match.group(1), int(match.group(2)), int(match.group(3)), match.group(4)
        parts.setdefault(ident, {"total": total, "pieces": {}})["pieces"][index] = piece
    done = {}
    for ident, found in parts.items():
        if len(found["pieces"]) == found["total"]:
            text_json = "".join(found["pieces"][index] for index in range(1, found["total"] + 1))
            try:
                done[ident] = json.loads(text_json)
            except ValueError:
                continue
    return done


def parse_gfxinfo(text):
    """dumpsys gfxinfo <package> -> the counters this spike prints (None when absent)."""
    def number(pattern, cast=int):
        match = re.search(pattern, text)
        return cast(match.group(1)) if match else None
    return {
        "frames": number(r"Total frames rendered: (\d+)"),
        "janky": number(r"Janky frames: (\d+)"),
        "janky_pct": number(r"Janky frames: \d+ \(([\d.]+)%\)", float),
        "p50": number(r"50th percentile: (\d+)ms"),
        "p90": number(r"90th percentile: (\d+)ms"),
        "p95": number(r"95th percentile: (\d+)ms"),
        "p99": number(r"99th percentile: (\d+)ms"),
        "missed_vsync": number(r"Number Missed Vsync: (\d+)"),
        "slow_ui": number(r"Number Slow UI thread: (\d+)"),
        "slow_bitmap": number(r"Number Slow bitmap uploads: (\d+)"),
        "slow_draw": number(r"Number Slow issue draw commands: (\d+)"),
        "deadline_missed": number(r"Number Frame deadline missed: (\d+)"),
        "gpu_p50": number(r"50th gpu percentile: (\d+)ms"),
        "gpu_p95": number(r"95th gpu percentile: (\d+)ms"),
    }


def cpu_ticks(stat_text):
    """/proc/<pid>/stat -> utime + stime in ticks (fields 14 and 15, after the command's parentheses)."""
    tail = stat_text.rsplit(")", 1)[-1].split()
    try:
        return int(tail[11]) + int(tail[12])
    except (IndexError, ValueError):
        return None


def parse_bundle(text):
    """`content call` prints Result: Bundle[{key=value, ...}] -> {key: value} (strings)."""
    match = re.search(r"Bundle\[\{(.*)\}\]", text or "")
    if not match:
        return {}
    found = {}
    for part in re.split(r",\s*(?=[A-Za-z_]+=)", match.group(1)):
        key, _, value = part.partition("=")
        found[key.strip()] = value.strip()
    return found


def home_priorities(text):
    """cmd package query-activities --brief (HOME) -> [(priority, component)] in Android's order."""
    found, priority = [], None
    for line in text.splitlines():
        match = re.search(r"priority=(-?\d+)", line)
        if match:
            priority = int(match.group(1))
            continue
        component = re.match(r"^\s*([A-Za-z0-9_.]+/[A-Za-z0-9_.$]+)\s*$", line)
        if component:
            found.append((priority, component.group(1)))
    return found


def would_win_home(candidates, disabled=()):
    """Which HOME Android picks, as ResolveIntentHelper.chooseBestActivity does: the highest priority
    alone wins outright, whatever the role or the preferred activity say; only a tie goes to them."""
    left = [(p if p is not None else 0, c) for p, c in candidates if c.split("/")[0] not in disabled]
    if not left:
        return None, False
    left.sort(key=lambda pair: -pair[0])
    if len(left) == 1 or left[0][0] != left[1][0]:
        return left[0][1], False
    return None, True  # a tie: the role holder or preferred activity decides


# ----- the server, read only, from this computer -------------------------------------------------------

def jellyfin():
    return devenv.Jellyfin()


def stream_facts(item):
    """An item's first media source -> the facts the picks turn on (lower case)."""
    sources = item.get("MediaSources") or []
    source = sources[0] if sources else {}
    streams = source.get("MediaStreams") or item.get("MediaStreams") or []
    video = next((s for s in streams if s.get("Type") == "Video"), {})
    audios = [s for s in streams if s.get("Type") == "Audio"]
    default_index = source.get("DefaultAudioStreamIndex")
    audio = next((s for s in audios if s.get("Index") == default_index), audios[0] if audios else {})
    subs = [s for s in streams if s.get("Type") == "Subtitle"]
    return {
        "id": item.get("Id"), "name": item.get("Name") or "", "series": item.get("SeriesName") or "",
        "year": item.get("ProductionYear"), "type": item.get("Type"), "container": (source.get("Container") or "").lower(),
        "vcodec": (video.get("Codec") or "").lower(), "range": video.get("VideoRangeType") or video.get("VideoRange") or "",
        "width": video.get("Width") or 0, "height": video.get("Height") or 0,
        "fps": float(video.get("RealFrameRate") or video.get("AverageFrameRate") or 0),
        "acodec": (audio.get("Codec") or "").lower(), "aprofile": audio.get("Profile") or "",
        "channels": audio.get("Channels") or 0, "audio_tracks": len(audios),
        "subs": [((s.get("Codec") or "").lower(), bool(s.get("IsExternal"))) for s in subs],
        "attachments": len(source.get("MediaAttachments") or []),
    }


def is_24p(fps):
    return abs(fps - 23.976) < 0.01 or abs(fps - 24.0) < 0.01


def score_hdr(f):
    if f["vcodec"] != "hevc" or f["width"] < 3800 or not re.search(r"HDR10|HDR10Plus|DOVIWithHDR10", str(f["range"])):
        return None
    atmos = "atmos" in f["aprofile"].lower()
    return {"eac3": 30 if atmos else 20, "truehd": 15 if atmos else 5}.get(f["acodec"], -1) + (2 if is_24p(f["fps"]) else 0)


def score_dts(f):
    return (10 + (2 if f["channels"] >= 6 else 0)) if f["acodec"] == "dts" else None


def score_ass(f):
    embedded = any(codec in ("ass", "ssa") and not external for codec, external in f["subs"])
    external = any(codec in ("ass", "ssa") and external for codec, external in f["subs"])
    if not (embedded or external):
        return None
    return (10 if embedded else 5) + min(f["attachments"], 5)


def score_24p(f):
    if not is_24p(f["fps"]) or f["vcodec"] not in ("h264", "hevc"):
        return None
    return 10 + (3 if f["height"] <= 1080 else 0) + (2 if "hdr" not in str(f["range"]).lower() else 0)


def best(facts, score):
    scored = [(score(f), f) for f in facts]
    scored = [(s, f) for s, f in scored if s is not None and s >= 0]
    return max(scored, key=lambda pair: pair[0])[1] if scored else None


# ----- the TV ----------------------------------------------------------------------------------------------

class Spike(object):
    def __init__(self, ctx):
        self.ctx = ctx

    @property
    def device(self):
        return self.ctx.device

    def say(self, text=""):
        self.ctx.say(text)

    def shell(self, command, write=False, **kwargs):
        return self.device.shell(command, write=write, **kwargs)

    def mark(self):
        time.sleep(1)
        return self.shell(tvsession.LOGCAT_MARK).out.strip()

    def log_since(self, since):
        return self.shell("logcat -d -v time -T {} -s Vesper:V".format(shlex.quote(since)), quiet=True).out

    def wait_log(self, since, pattern, timeout):
        deadline = time.time() + timeout
        text = ""
        while time.time() < deadline:
            text = self.log_since(since)
            if re.search(pattern, text):
                return text
            time.sleep(1)
        return None

    def wait_result(self, since, kind, timeout):
        deadline = time.time() + timeout
        while time.time() < deadline:
            for ident, result in collect_results(self.log_since(since)).items():
                if result.get("kind") == kind:
                    return result
            time.sleep(1.5)
        return None

    def installed(self):
        return APP in tvsession.parse_pm_list(self.shell("pm list packages " + APP).out)

    def version(self):
        match = re.search(r"versionName=(\S+)", self.shell("dumpsys package {} | grep -m1 versionName".format(APP)).out)
        return match.group(1) if match else None

    def call(self, method, arg=None, write=False):
        command = "content call --uri {} --method {}{}".format(DEV_URI, method, " --arg " + shlex.quote(arg) if arg else "")
        result = self.shell(command, write=write)
        return parse_bundle(result.out), result

    def start(self, extras):
        parts = ["am start -W -n " + ACTIVITY]
        for key, value in extras.items():
            if isinstance(value, bool):
                parts.append("--ez {} {}".format(key, "true" if value else "false"))
            elif isinstance(value, int):
                parts.append("--ei {} {}".format(key, value))
            else:
                parts.append("--es {} {}".format(key, shlex.quote(str(value))))
        return self.shell(" ".join(parts), write=True, timeout=60)

    def pid(self):
        return (self.shell("pidof " + APP).out.strip().split() or [None])[0]

    def ticks(self, pid):
        return cpu_ticks(self.shell("cat /proc/{}/stat".format(pid)).out) if pid else None

    def playing(self):
        return tvsession.media_playing(self.shell("dumpsys media_session").out)

    def front(self):
        text = self.shell("dumpsys activity activities | grep -E 'topResumedActivity'").out
        match = re.search(r"topResumedActivity=\S+ \S+ (\S+)", text)
        return match.group(1) if match else "?"

    def guard_screen(self, despite=False):
        """
        Before taking the screen: nothing may be playing (tv-install-guard). [despite]: the household said to go on all
        the same, for this install alone (--despite-playing): what plays stops as Vesper starts.
        """
        if self.playing():
            if despite:
                self.say("Algo se está reproduciendo, pero sigo: lo has permitido (--despite-playing). Se parará al abrir Vesper.")
                self.ctx.session.log("despite-playing: the household's OK to go on while something played")
                return True
            self.say("Algo se está reproduciendo en la tele: no toco nada. Páralo y repite.")
            return False
        return True

    def ready(self, since, what, timeout=60):
        text = self.wait_log(since, r"VESPER_READY " + re.escape(what), timeout)
        if text is None:
            self.say("La app no dijo «listo» ({}) en {} s: mira la tele y el registro (logcat -s Vesper).".format(what, timeout))
        return text is not None


# ----- steps -----------------------------------------------------------------------------------------------

def cmd_check(spike, args):
    d = spike
    props = {key: d.shell("getprop " + key).out.strip() for key in
             ("ro.product.model", "ro.product.device", "ro.build.version.release", "ro.product.cpu.abilist",
              "ro.build.id")}
    d.say("Tele: {} ({}), Android {}, build {}, ABIs {}.".format(props["ro.product.model"], props["ro.product.device"],
                                                               props["ro.build.version.release"], props["ro.build.id"],
                                                               props["ro.product.cpu.abilist"]))
    display = d.shell("dumpsys display | grep -E 'mActiveSfDisplayMode|mUserPreferredMode|supportedModes|HdrCapabilities|mActiveColorMode' | head -8").out
    d.say("Pantalla:")
    for line in display.strip().splitlines()[:8]:
        d.say("  " + line.strip()[:220])
    match = d.shell("settings get secure match_content_frame_rate").out.strip()
    d.say("Ajustar a la frecuencia del contenido (secure match_content_frame_rate): {} (0 nunca, 1 sin cortes, 2 siempre).".format(match))
    audio = d.shell("dumpsys audio | grep -i -E 'surround|encodings|HDMI' | head -12").out
    d.say("Sonido (dumpsys audio):")
    for line in audio.strip().splitlines()[:12]:
        d.say("  " + line.strip()[:200])
    cmd_home_check(spike, args, short=True)
    if d.installed():
        state, _ = d.call("status")
        d.say("Vesper: instalada, versión {}; configurada: {}; alias HOME: {}; botones: {}.".format(
            d.version(), state.get("configured", "?"), state.get("home", "?"), state.get("keys", "?")))
    else:
        d.say("Vesper: no instalada.")
    d.say("Delante: {}. Algo se reproduce: {}.".format(d.front(), "sí" if d.playing() else "no"))
    return 0


def default_apk(variant):
    base = NATIVE / "app" / "build" / "outputs" / "apk" / variant
    found = sorted(base.glob("*.apk")) if base.is_dir() else []
    return found[0] if found else None


def cmd_install(spike, args):
    ctx = spike.ctx
    apk = Path(args.apk) if args.apk else default_apk(args.variant)
    if not apk or not apk.exists():
        spike.say("No encuentro el APK ({}): powershell -File native\\tools\\gradle.ps1 assembleRelease assemblePlain".format(
            args.variant))
        return 1
    with zipfile.ZipFile(apk) as archive:
        if "AndroidManifest.xml" not in archive.namelist():
            spike.say("No parece un APK: " + str(apk))
            return 1
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    ctx.session.log("APK {} ({} bytes, sha256 {})".format(apk, apk.stat().st_size, digest))
    ctx.dry_note()
    if ctx.writes and not spike.guard_screen(despite=args.despite_playing):
        return 1
    was = spike.installed()
    spike.say("APK: {} ({} MB). En la tele: {}.".format(apk.name, apk.stat().st_size // 1_000_000,
                                                      "ya instalada, versión " + str(spike.version()) if was else "no está"))
    # An update drops Vesper's key service from Android's accessibility list (the TV, 9 December 2026): what it was, to
    # put back after; and the computer's grant, which an update keeps, checked all the same
    keys_before = was and has_component(spike.shell("settings get secure enabled_accessibility_services").out, KEY_SERVICE)
    grant_before = was and has_grant(spike)
    ident = None
    if ctx.writes and not was:
        ident = ctx.session.journal.plan(ctx.session.run, STEP_SPIKE, "install", APP, ["adb push", "pm install -r"],
                                         [{"shell": "pm uninstall " + APP}], "absent")
        spike.say("Deshacer escrito antes de tocar nada: {}".format(tvsession.restore_script(ctx.session, STEP_SPIKE)))
        ctx.session.journal.mark(ident, "applying")
    spike.device.call(["push", str(apk), APK_ON_TV], write=True, timeout=300)
    result = spike.shell("pm install -r " + APK_ON_TV, write=True, timeout=300)
    spike.shell("rm -f " + APK_ON_TV, write=True)
    if result.dry:
        spike.say("  (prueba) después: am start (una vez, 8 s), am force-stop, cmd package compile -m speed-profile -f " + APP)
        spike.say("  (prueba) y los permisos que falten (Panel rápido, tus servicios y YouTube en Inicio): " + ", ".join(
            "pm grant {} {}".format(APP, permission) for permission in GRANTED))
        return 0
    ok = "Success" in result.out and spike.installed()
    if ident:
        ctx.session.journal.mark(ident, "done", ok, result.out.strip() + result.err.strip())
    if not ok:
        spike.say("FALLO al instalar: " + (result.out + result.err).strip()[:300])
        return 1
    spike.say("Instalada, versión {}. La abro una vez (su perfil de arranque) y la compilo como lo haría Android.".format(
        spike.version()))
    after_update(spike, keys_before or keys_journaled_on(ctx.session.path.parent), grant_before)
    panel_grants(spike)
    since = spike.mark()
    spike.start({"screen": "inicio"})
    time.sleep(8)
    spike.shell("am force-stop " + APP, write=True)
    compiled = spike.shell("cmd package compile -m speed-profile -f " + APP, write=True, timeout=300)
    state = spike.shell("dumpsys package {} | grep -A3 -i 'dexopt state' | head -6".format(APP)).out
    spike.say("Compilada: {}. {}".format(compiled.out.strip()[:80] or "(nada)", " ".join(state.split())[:200]))
    # The stop left whatever task lay under the app in front (Android's Apps screen of Ajustes, the TV, 9 December
    # 2026): the TV's home again, Vesper when it is the home. Starting an activity does not wake a TV asleep.
    spike.shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME", write=True)
    time.sleep(3)
    spike.say("Delante ahora: {}.".format(spike.front()))
    # Android drops the key service a moment after the update, not as pm install returns (the TV, 9 December 2026: still
    # listed right after it, gone once the app had started, stopped and compiled): looked at again here
    after_update(spike, keys_before or keys_journaled_on(ctx.session.path.parent), grant_before)
    crashes = spike.shell("logcat -d -b crash -v time -T {}".format(shlex.quote(since))).out
    if APP in crashes:
        spike.say("!! La app se cerró al arrancar (logcat -b crash). Prueba la variante sin R8: install --variant plain --yes")
        (ctx.session.folder("vesper") / "crash-{}.txt".format(ctx.session.run)).write_text(crashes, encoding="utf-8")
        return 1
    return 0


def config_payload():
    env = devenv.read_env()
    missing = [key for key in ("JELLYFIN_URL", "JELLYFIN_TOKEN", "JELLYFIN_DEVICE_ID") if not env.get(key)]
    if missing:
        raise SystemExit("Faltan en .env: " + ", ".join(missing))
    # The identity the dev token was made with (devenv.py), so the server renames no device
    # The household's TMDb key, for Top 10 de la semana, and Gemini's, for Ponme al día and ¿Qué me he
    # perdido?, and their Trakt app's Client ID (no secret: the device sign-in takes it alone), for Ajustes'
    # Conectar Trakt: in the app's private files with the token. Never .env's Trakt tokens: the TV signs in
    # on its own, with the household's OK. And OpenSubtitles' app key with the household's account (the user
    # name, never the email), for the player's Buscar subtítulos: the key alone shows it, the account counts
    # the downloads. None of them is ever printed
    return json.dumps({"server": env["JELLYFIN_URL"].rstrip("/"), "token": env["JELLYFIN_TOKEN"],
                       "deviceId": env["JELLYFIN_DEVICE_ID"], "client": devenv.CLIENT, "device": devenv.DEVICE,
                       "version": devenv.VERSION, "tmdb": env.get("TMDB_API_KEY", "").strip(),
                       "gemini": env.get("GEMINI_API_KEY", "").strip(),
                       "trakt": env.get("TRAKT_CLIENT_ID", "").strip(),
                       "opensubtitles": env.get("OPENSUBTITLES_API_KEY", "").strip(),
                       "opensubtitlesUser": env.get("OPENSUBTITLES_USERNAME", "").strip(),
                       "opensubtitlesPassword": env.get("OPENSUBTITLES_PASSWORD", "")}).encode("utf-8")


def content_write(spike, payload):
    """adb shell content write, the payload on stdin: never in a command line, a log or the journal."""
    shown = "adb -s $TV shell content write --uri {}/config < (la config, por stdin)".format(DEV_URI)
    if not spike.ctx.writes:
        spike.say("  (prueba) " + shown)
        return True
    spike.ctx.session.log("WRITE " + shown)
    argv = tvsession.adb_argv() + ["shell", "content", "write", "--uri", DEV_URI + "/config"]
    done = subprocess.run(argv, input=payload, capture_output=True, timeout=60)
    spike.ctx.session.log("  exit {}".format(done.returncode))
    return done.returncode == 0


def cmd_config(spike, args):
    ctx = spike.ctx
    payload = config_payload()
    ctx.dry_note()
    if ctx.writes and not spike.installed():
        spike.say("Vesper no está instalada: install --yes primero.")
        return 1
    ident = None
    if ctx.writes:
        ident = ctx.session.journal.plan(ctx.session.run, STEP_SPIKE, "config", "jellyfin-config",
                                         ["content write " + DEV_URI + "/config (stdin)"],
                                         [{"shell": "content call --uri {} --method clear".format(DEV_URI)}], "none")
        tvsession.restore_script(ctx.session, STEP_SPIKE)
        ctx.session.journal.mark(ident, "applying")
    ok = content_write(spike, payload)
    if not ctx.writes:
        return 0
    time.sleep(1)
    state, _ = spike.call("status")
    configured = state.get("configured") == "true"
    ctx.session.journal.mark(ident, "done", ok and configured, "configured {}".format(configured))
    spike.say("Configuración: {} (cliente {}).".format("recibida" if configured else "NO recibida (mira logcat -s Vesper)",
                                                       state.get("client", "?")))
    return 0 if configured else 1


def cmd_items(spike, args):
    ctx = spike.ctx
    server = jellyfin()
    user = server.get("/Users/Me")["Id"]
    views = server.get("/UserViews", userId=user).get("Items") or []
    anime = [v for v in views if "anime" in (v.get("Name") or "").lower()]
    spike.say("Bibliotecas: {}; de anime: {}.".format(len(views), len(anime)))
    fields = "MediaSources,MediaStreams"

    def page(**params):
        params.update(userId=user, recursive="true", fields=fields, enableImages="false", enableUserData="true",
                      enableTotalRecordCount="false")
        return server.get("/Items", **params).get("Items") or []

    movies4k = page(includeItemTypes="Movie", is4K="true", limit=300, sortBy="DateCreated", sortOrder="Descending")
    movies = []
    for start in range(0, 1200, 300):
        batch = page(includeItemTypes="Movie", limit=300, startIndex=start, sortBy="DateCreated", sortOrder="Descending")
        movies += batch
        if len(batch) < 300 or (best(map(stream_facts, movies), score_dts) and best(map(stream_facts, movies), score_24p)):
            break
    episodes = []
    for view in anime[:2]:
        episodes += page(parentId=view["Id"], includeItemTypes="Episode", limit=300, sortBy="DateCreated",
                         sortOrder="Descending")
    if not episodes:
        episodes = page(includeItemTypes="Episode", limit=300, sortBy="DateCreated", sortOrder="Descending")
    facts4k, facts, factse = [stream_facts(i) for i in movies4k], [stream_facts(i) for i in movies], [stream_facts(i) for i in episodes]
    picks = {"hdr": best(facts4k, score_hdr), "dts": best(facts, score_dts), "ass": best(factse, score_ass),
             "film24": best([f for f in facts if f["width"] <= 1920] or facts, score_24p)}
    for key, override in (("hdr", args.hdr), ("dts", args.dts), ("ass", args.ass), ("film24", args.film24)):
        if override:
            picks[key] = stream_facts(server.get("/Items/" + override, userId=user))
    spike.say("Elegidos para las pruebas (leídos del servidor, solo lectura):")
    for key, f in picks.items():
        if not f:
            spike.say("  {}: ninguno encontrado (dale uno con --{} <id>)".format(key, key))
            continue
        spike.say("  {}: {}{} ({}) · {} {}x{} {} {:.3f} fps · audio {} {} {}ch ({} pistas) · subs {}".format(
            key, (f["series"] + " · ") if f["series"] else "", f["name"], f["year"], f["container"], f["width"],
            f["height"], f["range"] or "SDR", f["fps"], f["acodec"], f["aprofile"], f["channels"], f["audio_tracks"],
            ",".join(sorted({c + ("*" if e else "") for c, e in f["subs"]})) or "-"))
    folder = ctx.session.folder("vesper")
    (folder / "picks.json").write_text(json.dumps(picks, indent=1, ensure_ascii=False), encoding="utf-8")
    before = {key: user_data(server, user, f["id"]) for key, f in picks.items() if f}
    (folder / "userdata-before.json").write_text(json.dumps(before, indent=1), encoding="utf-8")
    spike.say("Guardado en {} (picks.json, userdata-before.json).".format(folder))
    return 0


def user_data(server, user, item_id):
    data = server.get("/Items/" + item_id, userId=user).get("UserData") or {}
    return {key: data.get(key) for key in ("PlaybackPositionTicks", "PlayCount", "Played", "LastPlayedDate",
                                            "IsFavorite", "PlayedPercentage")}


def load_picks(ctx):
    path = ctx.session.path / "vesper" / "picks.json"
    if not path.exists():
        raise SystemExit("Antes: python native/tools/tvspike.py items (elige los títulos de prueba).")
    return json.loads(path.read_text(encoding="utf-8"))


def bench(spike, plan, label, trace=False):
    """gfxinfo reset, the app's walk, gfxinfo again; CPU over the walk. Returns (app result, gfxinfo)."""
    pid = spike.pid()
    spike.shell("dumpsys gfxinfo {} reset".format(APP), write=True)
    before = spike.ticks(pid)
    started = time.time()
    since = spike.mark()
    tracer = None
    if trace and spike.ctx.writes:
        tracer = subprocess.Popen(tvsession.adb_argv() + ["shell", "perfetto", "-o", PERFETTO_OUT, "-t", "20s", "-b", "64mb",
                                                        "sched", "freq", "idle", "am", "wm", "gfx", "view", "input",
                                                        "dalvik", "hal"], stdout=subprocess.DEVNULL,
                                  stderr=subprocess.DEVNULL)
        time.sleep(2)
    answer, _ = spike.call("run", plan, write=True)
    if not spike.ctx.writes:
        return None, None
    if answer.get("run") != "started":
        spike.say("  {}: la app no empezó ({})".format(label, answer.get("run") or answer))
        return None, None
    result = spike.wait_result(since, "bench", 120)
    elapsed = time.time() - started
    after = spike.ticks(pid)
    gfx = parse_gfxinfo(spike.shell("dumpsys gfxinfo " + APP).out)
    if tracer:
        tracer.wait(timeout=60)
        local = spike.ctx.session.folder("vesper") / "trace-{}-{}.perfetto-trace".format(label.replace("/", "-"), spike.ctx.session.run)
        spike.device.call(["pull", PERFETTO_OUT, str(local)], timeout=120)
        spike.say("  traza: {} (ábrela en ui.perfetto.dev)".format(local))
    if result is not None and before is not None and after is not None:
        result["cpu_pct"] = round(100.0 * (after - before) / TICKS / max(elapsed, 0.1), 1)
    return result, gfx


def bench_line(label, result, gfx):
    if not result:
        return "  {:<26} sin resultado".format(label)
    f = result.get("frames", {})
    g = gfx or {}
    video = result.get("video")
    return ("  {:<26} {:>4} frames {:>5.1f} fps | p50 {:>5.1f} p95 {:>5.1f} p99 {:>5.1f} max {:>5.1f} ms | jank {:>4.1f}% "
            "| >33ms {:>3} >50ms {:>3} huecos>50 {:>2} | gfxinfo p95 {} jank {}% | CPU {}% | {} MB{}").format(
        label, f.get("frames", 0), f.get("fps", 0), f.get("total_p50", 0), f.get("total_p95", 0), f.get("total_p99", 0),
        f.get("total_max", 0), f.get("janky_pct", 0), f.get("over_33", 0), f.get("over_50", 0), f.get("gaps_over_50", 0),
        g.get("p95"), g.get("janky_pct"), result.get("cpu_pct", "?"), result.get("pss_kb", 0) // 1024,
        " | vídeo: {} pintados, {} perdidos".format(video.get("rendered"), video.get("dropped")) if video else "")


def save(spike, name, data):
    path = spike.ctx.session.folder("vesper") / "{}-{}.json".format(name, spike.ctx.session.run)
    path.write_text(json.dumps(data, indent=1, ensure_ascii=False), encoding="utf-8")
    return path


def cmd_fluidity(spike, args):
    ctx = spike.ctx
    ctx.dry_note()
    if ctx.writes and (not spike.installed() or not spike.guard_screen()):
        spike.say("Hace falta Vesper instalada y configurada (install, config) y nada reproduciéndose.")
        return 1
    # A start while Inicio already shows reuses the screen (MainActivity's route is the same), which then
    # never says ready again: close the app first, so every measurement starts from a fresh Inicio
    spike.shell("am force-stop " + APP, write=True)
    since = spike.mark()
    extras = {"screen": "inicio"}
    if args.off:
        extras["off"] = args.off
        spike.say("Inicio sin: {} (para ver lo que cuesta cada parte)".format(args.off))
    spike.start(extras)
    if ctx.writes and not spike.ready(since, "inicio", 90):
        return 1
    time.sleep(2)
    results = {"off": args.off or ""}
    if args.action == "remote":
        spike.call("mark", "start", write=True)
        window = args.seconds or 20
        spike.say("Ahora tú: recorre Inicio con el mando (abajo, derecha deprisa, arriba). Grabo los fotogramas {} s;"
                  " solo cuentan los que se dibujan, así que puedes empezar cuando quieras.".format(window))
        time.sleep(window)
        since = spike.mark()
        spike.call("mark", "stop", write=True)
        result = spike.wait_result(since, "bench", 20) if ctx.writes else None
        spike.say(bench_line("mando real", result, None))
        results["remote"] = result
    else:
        spike.say("Inicio, recorridos automáticos (fotogramas de la app y gfxinfo de Android):")
        # A whole plan (walk:rows:600:tap, rests long enough for the hero to change) runs as given
        if args.plan and args.plan.startswith("walk:"):
            plans = [args.plan]
        else:
            plans = [plan for plan in FLUIDITY_PLANS if not args.plan or args.plan in plan]
        for index, plan in enumerate(plans):
            result, gfx = bench(spike, plan, plan, trace=args.trace and index == 0)
            spike.say(bench_line(plan.replace("walk:", ""), result, gfx))
            results[plan] = {"app": result, "gfxinfo": gfx}
            time.sleep(2)
    if ctx.writes:
        name = "fluidity" + ("-sin-" + args.off.replace(",", "+") if args.off else "")
        spike.say("Guardado: {}".format(save(spike, name, results)))
    spike.say("Aprobado si: p95 ≤ 16.7 ms, jank ≤ 5 %, ningún hueco > 50 ms (Kodi: mediana 17-19 ms, 6-14 % > 25 ms).")
    return 0


def cmd_glass(spike, args):
    ctx = spike.ctx
    ctx.dry_note()
    if ctx.writes and (not spike.installed() or not spike.guard_screen()):
        return 1
    results = {}
    spike.say("Cristal sobre un fondo fijo (6 paneles, el foco moviéndose entre ellos):")
    for variant in GLASS_VARIANTS:
        since = spike.mark()
        spike.start({"screen": "glass", "variant": variant})
        if ctx.writes and not spike.ready(since, "glass/" + variant, 60):
            continue
        time.sleep(1)
        result, gfx = bench(spike, "walk:glass:150:tap", "glass/" + variant)
        notes = (result or {}).get("notes") or {}
        extra = " | una vez: " + ", ".join("{} {}".format(k, v) for k, v in notes.items()) if notes else ""
        spike.say(bench_line(variant, result, gfx) + extra)
        results[variant] = {"app": result, "gfxinfo": gfx}
    picks = load_picks(ctx) if (ctx.session.path / "vesper" / "picks.json").exists() else {}
    video = (picks.get("film24") or picks.get("hdr") or {}).get("id")
    if video:
        spike.say("Panel teñido sobre vídeo en marcha (sin desenfoque: un SurfaceView no se puede desenfocar):")
        since = spike.mark()
        spike.start({"screen": "video", "item": video, "case": "video", "overlay": "tint", "muted": True,
                     "refresh": "off", "start": 600})
        if not ctx.writes or spike.ready(since, "player/video", 90):
            time.sleep(6)
            result, gfx = bench(spike, "walk:osd:150:tap", "video/tint")
            spike.say(bench_line("vídeo + panel", result, gfx))
            results["video-tint"] = {"app": result, "gfxinfo": gfx}
            since = spike.mark()
            spike.start({"screen": "inicio"})
            report = spike.wait_result(since, "player", 30) if ctx.writes else None
            if report:
                counters = report.get("video_counters") or {}
                spike.say("  el vídeo entero: {} pintados, {} perdidos, decodificador {}".format(
                    counters.get("rendered"), counters.get("dropped"), report.get("video_decoder")))
                results["video-report"] = report
    else:
        spike.say("Sin títulos elegidos no pruebo el vídeo: antes, items.")
    if ctx.writes:
        spike.say("Guardado: {}".format(save(spike, "glass", results)))
    return 0


def ask(spike, questions):
    answers = {}
    if not sys.stdin.isatty():
        return answers
    for question in questions:
        try:
            answers[question] = input("  " + question + " ").strip()
        except EOFError:
            break
        spike.ctx.session.log("ANSWER {} -> {}".format(question, answers[question]))
    return answers


def surface_summary(text):
    """What SurfaceFlinger's dump says of the video's layer: how the HWC composes each SurfaceView (DEVICE: an
    overlay plane, CLIENT: the GPU, SIDEBAND: tunneled), the dataspaces on screen and the HDR lines."""
    lines = text.splitlines()
    comps = []
    for i, line in enumerate(lines[:-1]):
        if "SurfaceView" in line and "|" in lines[i + 1]:
            fields = [f.strip() for f in lines[i + 1].split("|")]
            if len(fields) > 2:
                comps.append(fields[2])
    spaces = sorted(set(re.findall(r"dataspace=([A-Z0-9_]+)", text)))
    hdr = []
    for line in lines:
        if re.search(r"(?i)hdr", line) and re.search(r"(?i)type|output|conversion|ratio|metadata|capabilit", line):
            stripped = " ".join(line.split())[:160]
            if stripped not in hdr:
                hdr.append(stripped)
    return {"surfaceview_composition": comps, "dataspaces": spaces, "hdr_lines": hdr[:8]}


def audio_summary(text):
    """What AudioFlinger's dump says of the outputs: each one's flags and HAL format (a DIRECT one carries passthrough,
    HW_AV_SYNC a tunneled one), and the latencies it states."""
    outputs = []
    for match in re.finditer(r"HAL format: (\S+) \(([A-Z0-9_]+)\)(?:.|\n){0,600}?AudioStreamOut: \S+ flags \S+ \(([^)]*)\)", text):
        outputs.append("{} [{}]".format(match.group(2), match.group(3)))
    latency = []
    for line in text.splitlines():
        if re.search(r"(?i)latency", line) and "Bluetooth" not in line and "Type " not in line:
            stripped = " ".join(line.split())[:120]
            if stripped not in latency:
                latency.append(stripped)
    return {"outputs": sorted(set(outputs)), "latency_lines": latency[:8]}


def player_line(report):
    if not report:
        return "  sin resultado (mira la tele y logcat -s Vesper)"
    track = report.get("audio_track") or {}
    video = report.get("video_format") or {}
    counters = report.get("video_counters") or {}
    changes = report.get("mode_changes") or []
    output = report.get("video_output") or {}
    tunnel = report.get("tunnel") or {}
    args = report.get("args") or {}
    lines = [
        "  interruptores: túnel {} · dv {} · audio {} · ass {} · subs {}".format(
            args.get("tunnel"), args.get("dv"), args.get("audio"), args.get("ass"), args.get("subs")),
        "  vídeo: {} {} {} · decodificador {} · primer fotograma {} ms · pintados {} perdidos {}".format(
            video.get("mime"), video.get("size"), video.get("color"), report.get("video_decoder"),
            report.get("first_frame_ms"), counters.get("rendered"), counters.get("dropped")),
        "  salida del decodificador: {} {} · estándar {} transferencia {} rango {} (HDR10 = 6 6) · metadatos HDR {} · dv {}".format(
            output.get("mime"), output.get("size"), output.get("standard"), output.get("transfer"), output.get("range"),
            output.get("hdr_static_info"), output.get("dv")),
        "  túnel: pedido {} · activo {}{}".format(tunnel.get("asked"), tunnel.get("on"),
                                                 " · quitado tras " + tunnel["dropped_after"] if tunnel.get("dropped_after") else ""),
        "  audio: {} → {} ({}, {} Hz{}) · decodificador {}".format(
            (report.get("audio_format") or {}).get("mime"), track.get("encoding"),
            "PASSTHROUGH" if track.get("passthrough") else "decodificado a PCM", track.get("sample_rate"),
            ", túnel" if track.get("tunneling") else "", report.get("audio_decoder") or "-"),
        "  pantalla: antes {} · cambios {} · después {}".format(
            (report.get("mode_before") or {}).get("hz"),
            "; ".join("{} Hz a +{} ms ({} fotogramas en los 3 s siguientes)".format(
                c.get("mode", {}).get("hz"), c.get("t"), c.get("rendered_next_3s", "?")) for c in changes) or "ninguno",
            (report.get("mode_after") or {}).get("hz")),
        "  paradas {} ({} ms) · subdesbordamientos de audio {} · errores {} · fin: {}".format(
            report.get("stalls"), report.get("stall_ms"), report.get("audio_underruns"),
            ", ".join(report.get("errors") or []) or "ninguno", report.get("stop_reason")),
    ]
    if report.get("ass"):
        lines.append("  ASS (libass): {}".format(report["ass"]))
    if report.get("discontinuities"):
        lines.append("  discontinuidades (anuncios cosidos) que entraron en la ventana: {}".format(
            report["discontinuities"].get("entered_window")))
    return "\n".join(lines)


def run_player(spike, extras, seconds, label, questions):
    ctx = spike.ctx
    since = spike.mark()
    extras = dict(extras, screen="player", seconds=seconds)
    spike.start(extras)
    if not ctx.writes:
        return None
    spike.ready(since, "player/" + extras.get("case", "free"), 90)
    time.sleep(12)
    # The whole dumps go to the session folder (the old greps' first 40 lines missed the video's layer and the
    # direct output); what they say of the video and the sound is printed
    whole = {
        "audio_flinger": spike.shell("dumpsys media.audio_flinger", quiet=True).out,
        "surfaceflinger": spike.shell("dumpsys SurfaceFlinger", quiet=True).out,
        "display": spike.shell("dumpsys display", quiet=True).out,
    }
    folder = ctx.session.folder("vesper")
    for name, text in whole.items():
        (folder / "{}-{}-{}.txt".format(name, label, ctx.session.run)).write_text(text, encoding="utf-8")
    dumps = {
        "surface": surface_summary(whole["surfaceflinger"]),
        "audio": audio_summary(whole["audio_flinger"]),
        "display": [" ".join(line.split())[:160] for line in whole["display"].splitlines()
                    if re.search(r"mActiveSfDisplayMode|mActiveColorMode|HdrConversion|mUserDisabledHdrTypes|HdrCapabilities", line)][:6],
    }
    spike.say("  SurfaceFlinger: capa de vídeo {} · dataspaces {}".format(
        ", ".join(dumps["surface"]["surfaceview_composition"]) or "?", ", ".join(dumps["surface"]["dataspaces"]) or "?"))
    for line in dumps["surface"]["hdr_lines"][:4]:
        spike.say("    " + line)
    spike.say("  AudioFlinger: {}".format("; ".join(dumps["audio"]["outputs"]) or "?"))
    report = spike.wait_result(since, "player", seconds + 60)
    spike.say(player_line(report))
    answers = ask(spike, questions)
    return {"report": report, "answers": answers, "dumps": dumps}


def switch_extras(args):
    """The player's switches given on the command line (tvspike player --tunnel off ...), as the intent's extras."""
    extras = {}
    for name in PLAYER_SWITCHES:
        value = getattr(args, name, None)
        if value:
            extras[name] = value
    return extras


def switch_label(extras):
    """A run's label with the switches it was given: hdr-tunnel-off-dv-hevc (its dump files are named by it)."""
    return "-".join("{}-{}".format(name, extras[name]) for name in PLAYER_SWITCHES if name in extras)


def cmd_player(spike, args):
    ctx = spike.ctx
    ctx.dry_note()
    if ctx.writes and (not spike.installed() or not spike.guard_screen()):
        return 1
    picks = load_picks(ctx)
    cases = ["hdr", "ass", "dts", "film24"] if args.action == "all" else [args.action]
    switches = switch_extras(args)
    tag = switch_label(switches)
    if tag:
        spike.say("Interruptores: {}".format(", ".join("{}={}".format(k, v) for k, v in switches.items())))
    results = {}
    for case in cases:
        if case == "film24":
            item = (picks.get("film24") or {}).get("id")
            if not item:
                spike.say("film24: sin título.")
                continue
            for strategy in ([args.refresh] if args.refresh else REFRESH_STRATEGIES):
                spike.say("24p, estrategia «{}» ({}):".format(strategy, {"mode": "preferredDisplayModeId antes de empezar, como Kodi",
                                                                         "surface": "Surface.setFrameRate ALWAYS al conocer el formato",
                                                                         "seamless": "lo que Media3 hace solo",
                                                                         "off": "sin cambio de modo"}[strategy]))
                label = "-".join(filter(None, ("film24-" + strategy, tag)))
                results[label] = run_player(
                    spike, dict({"item": item, "case": "film24", "refresh": strategy, "start": args.start or 600, "subs": "none"},
                                **switches), args.seconds or 40, label, QUESTIONS_24P)
            continue
        key, extras, seconds, questions = PLAYER_CASES[case]
        item = (picks.get(key) or {}).get("id")
        if not item:
            spike.say("{}: sin título (items, o --{} <id>).".format(case, key))
            continue
        spike.say("{}:".format({"hdr": "4K HDR HEVC con E-AC3/Atmos, passthrough a la barra",
                                "ass": "anime con subtítulos ASS (libass)",
                                "dts": "DTS decodificado en la app (FFmpeg) a PCM"}[case]))
        if args.refresh:
            extras = dict(extras, refresh=args.refresh)
        label = "-".join(filter(None, (case, tag)))
        results[label] = run_player(spike, dict(extras, item=item, case=case, start=args.start or 300, **switches),
                                    args.seconds or seconds, label, questions)
    if ctx.writes:
        spike.say("Guardado: {}".format(save(spike, "player", results)))
        spike.say("Comprueba ahora el historial: python native/tools/tvspike.py history")
    return 0


def cmd_live(spike, args):
    ctx = spike.ctx
    ctx.dry_note()
    if ctx.writes and (not spike.installed() or not spike.guard_screen()):
        return 1
    extras = {"screen": "live", "case": "live", "refresh": args.refresh or "surface", "subs": "none"}
    if args.channel:
        extras["channel"] = args.channel
    spike.say("Pluto TV en el reproductor HLS de Media3, {} s (estrategia de frecuencia «{}»):".format(
        args.seconds or 120, extras["refresh"]))
    result = run_player(spike, extras, args.seconds or 120, "live", (
        "¿Arrancó rápido (segundos hasta ver imagen)?", "¿Pasaron los cortes de anuncios sin quedarse en negro?",
        "¿Imagen negra tras el cambio de frecuencia (si lo hubo)?"))
    if result and result.get("report"):
        live = result["report"].get("live") or {}
        spike.say("  canal {} {} · arranque y lista {} ms".format(live.get("number"), live.get("channel"),
                                                                  live.get("boot_and_list_ms")))
    if ctx.writes:
        spike.say("Guardado: {}".format(save(spike, "live", result)))
    return 0


def cmd_history(spike, args):
    ctx = spike.ctx
    path = ctx.session.path / "vesper" / "userdata-before.json"
    if not path.exists():
        spike.say("No hay foto de antes: items primero.")
        return 1
    before = json.loads(path.read_text(encoding="utf-8"))
    picks = load_picks(ctx)
    server = jellyfin()
    user = server.get("/Users/Me")["Id"]
    changed = 0
    for key, old in before.items():
        new = user_data(server, user, picks[key]["id"])
        diff = {k: (old.get(k), new.get(k)) for k in old if old.get(k) != new.get(k)}
        changed += bool(diff)
        spike.say("  {}: {}".format(key, "sin cambios (posición {}, visto {}, reproducciones {})".format(
            new.get("PlaybackPositionTicks"), new.get("Played"), new.get("PlayCount")) if not diff else "CAMBIÓ: {}".format(diff)))
    spike.say("Historial de Jellyfin: {}.".format("intacto" if not changed else "{} título(s) cambiaron".format(changed)))
    return 1 if changed else 0


def intent_filters(xmltree):
    """aapt2 dump xmltree of a manifest -> [(activity, [filters])] for the activities that take links:
    each filter's actions, categories and data (scheme, host, path...)."""
    found, activity, current, element = [], None, None, None
    for line in xmltree.splitlines():
        stripped = line.strip()
        if stripped.startswith("E: "):
            element = stripped[3:].split(" ")[0]
            if element in ("activity", "activity-alias"):
                activity = {"name": None, "filters": []}
                found.append(activity)
                current = None
            elif element == "intent-filter" and activity is not None:
                current = {"actions": [], "categories": [], "data": []}
                activity["filters"].append(current)
            elif element in ("service", "receiver", "provider"):
                activity, current = None, None
            continue
        attribute = re.match(r'A: http://schemas.android.com/apk/res/android:([A-Za-z]+)\(0x[0-9a-f]+\)="([^"]*)"', stripped)
        if not attribute:
            continue
        key, value = attribute.groups()
        if element in ("activity", "activity-alias") and key == "name" and activity is not None and activity["name"] is None:
            activity["name"] = value
        elif current is not None and element == "action" and key == "name":
            current["actions"].append(value)
        elif current is not None and element == "category" and key == "name":
            current["categories"].append(value)
        elif current is not None and element == "data":
            current["data"].append("{}={}".format(key, value))
    return [(a["name"], a["filters"]) for a in found
            if any(f["data"] or "android.intent.action.VIEW" in f["actions"] for f in a["filters"])]


def aapt2():
    tools = Path(os.environ.get("LOCALAPPDATA", "")) / "kodyfin-launcher-tools" / "android-sdk" / "build-tools"
    found = sorted(tools.glob("*/aapt2.exe")) + sorted(tools.glob("*/aapt2"))
    return str(found[-1]) if found else None


def cmd_apks(spike, args):
    ctx = spike.ctx
    tool = aapt2()
    packages = [p for p in tvsession.parse_pm_list(spike.shell("pm list packages").out) if APK_PATTERNS.search(p)]
    spike.say("Apps con enlaces que leer: {}.".format(", ".join(packages) or "ninguna"))
    folder = ctx.session.folder("vesper", "apks")
    summary = {}
    for package in packages:
        paths = re.findall(r"package:(\S+)", spike.shell("pm path " + package).out)
        if not paths:
            continue
        local = folder / (package + ".apk")
        spike.device.call(["pull", paths[0], str(local)], timeout=300)  # a read: the APK as installed
        if not tool or not local.exists():
            spike.say("  {}: copiado ({}), sin aapt2 para leerlo".format(package, local))
            continue
        dump = subprocess.run([tool, "dump", "xmltree", "--file", "AndroidManifest.xml", str(local)],
                              capture_output=True, text=True, encoding="utf-8", errors="replace").stdout
        (folder / (package + ".manifest.txt")).write_text(dump, encoding="utf-8")
        filters = intent_filters(dump)
        summary[package] = filters
        spike.say("  {} ({} actividades con enlaces):".format(package, len(filters)))
        for name, entries in filters[:12]:
            for entry in entries:
                if entry["data"]:
                    spike.say("    {} · {} · {}".format(name, ",".join(a.split(".")[-1] for a in entry["actions"]),
                                                       " ".join(entry["data"])[:200]))
    (folder / "deeplinks.json").write_text(json.dumps(summary, indent=1), encoding="utf-8")
    spike.say("Guardado en {}. Probar uno (abre la app en la tele): adb shell am start -a android.intent.action.VIEW"
              " -d '<enlace>' -p <paquete>".format(folder))
    return 0


# ----- home: replacing Google TV's launcher ---------------------------------------------------------------

def network_facts(spike):
    transports = re.findall(r"Transports: ([A-Z|]+)", spike.shell("dumpsys connectivity | grep -m4 -o -E 'Transports: [A-Z|]+'").out)
    creators = re.findall(r"cname=([^ \n]+)", spike.shell("dumpsys wifi | grep -o -E 'cname=[^ ]+' | sort -u").out)
    return transports, sorted(set(creators))


def rescue_facts(spike):
    count = spike.shell("getprop sys.rescue_boot_count").out.strip() or "0"
    crashes = spike.shell("dumpsys dropbox | grep -c -E 'system_app_crash|system_server_crash'").out.strip() or "0"
    return count, crashes


# PackageWatchdog counts every start of the system in its window: the TV reads 1 on a normal day (seen 30 November,
# 1 and 7 December 2026), 2 after a restart of the system without a reboot. Vesper's keeper uses the same rule
# (CastRitual).
RESCUE_ALARM = 2


def rescue_number(text):
    try:
        return int(str(text).strip() or 0)
    except ValueError:
        return 0


def rescue_alarm(count):
    """RescueParty's boot count read before a change: a restart of the system already in its window."""
    return rescue_number(count) >= RESCUE_ALARM


def rescue_moved(base, count, crashes):
    """RescueParty's boot count or the dropbox's system crashes went up since `base`, (count, crashes) as read before."""
    return rescue_number(count) > rescue_number(base[0]) or rescue_number(crashes) > rescue_number(base[1])


def cmd_home_check(spike, args, short=False):
    candidates = home_priorities(spike.shell("cmd package query-activities --brief " + HOME_QUERY).out)
    current = tvsession.parse_components(spike.shell("cmd package resolve-activity --brief " + HOME_QUERY).out)
    roles = tvsession.parse_role_holders(spike.shell("cmd role get-role-holders --user 0 " + ROLE_HOME).out)
    disabled = set(tvsession.parse_pm_list(spike.shell("pm list packages -d").out))
    spike.say("Inicio (HOME): {}; rol HOME: {}.".format(current[-1] if current else "?", ", ".join(roles) or "nadie"))
    spike.say("Candidatos HOME (prioridad, Android elige la más alta sin mirar el rol):")
    for priority, component in candidates:
        spike.say("  {:>6}  {}{}".format(priority, component, " (desactivado)" if component.split("/")[0] in disabled else ""))
    for label, off in (("sin launcherx", {LAUNCHERX}), ("sin launcherx ni setupwraith", {LAUNCHERX, SETUPWRAITH})):
        winner, tie = would_win_home(candidates, disabled | off)
        spike.say("  {}: {}".format(label, winner or ("empate: decide el rol / la actividad preferida" if tie else "nadie")))
    if short:
        return 0
    for package in (LAUNCHERX, SETUPWRAITH, AUDIOPROXY):
        spike.say("  {}: {}".format(package, "DESACTIVADO" if package in disabled else "activo"))
    transports, creators = network_facts(spike)
    spike.say("Red: {}; redes Wi-Fi guardadas creadas por: {}.".format(", ".join(transports) or "?", ", ".join(creators) or "ninguna"))
    if any("setupwraith" in c or "tungsten" in c for c in creators):
        spike.say("  !! Una red guardada es de setupwraith: desactivarlo la borraría (tele sin red ni adb). Vuelve a unirte"
                  " a la red desde Ajustes (queda de android.uid.system) o usa Ethernet antes de home apply.")
    count, crashes = rescue_facts(spike)
    spike.say("RescueParty: arranques del sistema en su ventana {} (1 es lo normal){}; cierres de sistema en dropbox {}.".format(
        count, ", !! un reinicio reciente" if rescue_alarm(count) else "", crashes))
    keys = spike.shell("cmd package query-receivers --brief -a android.intent.action.GLOBAL_BUTTON").out
    spike.say("Botones globales del mando (GLOBAL_BUTTON): {}.".format(", ".join(tvsession.parse_components(keys)) or "nadie"))
    panel = spike.shell("cmd package query-activities --brief -a android.app.action.TOGGLE_NOTIFICATION_HANDLER_PANEL").out
    spike.say("Panel al mantener Inicio: {}.".format(", ".join(tvsession.parse_components(panel)) or "nadie"))
    access = tvsession.parse_accessibility(spike.shell("settings get secure enabled_accessibility_services").out)
    spike.say("Accesibilidad activa: {}.".format(", ".join(access) or "ninguna"))
    if spike.installed():
        for line in keeper_lines(keeper_status(spike)):
            spike.say(line)
    return 0


HOME_PLAN = (
    "Antes, con Google TV aún de inicio: home selfadb --yes (la conexión adb propia de Vesper, que la tele pregunta"
    " una vez; con ella Vesper devuelve a Cast sus credenciales tras cada reinicio).",
    "Y home pairing --yes: el permiso con el que Vesper enciende la depuración inalámbrica tras un reinicio (Android olvida"
    " el puerto 5555 al reiniciar), su entrada por ella probada, y el emparejamiento si la tele no reconoce su clave.",
    "Vesper como inicio de verdad (sin redirección), en este orden, cada paso con su deshacer escrito antes:",
    "  1. alias HOME de Vesper encendido (la app lo enciende ella misma; deshacer: apagado)",
    "  2. cmd package set-home-activity com.vesper.tv/.HomeAlias (rol HOME; deshacer: el de launcherx)",
    "  3. pm disable-user com.google.android.audioproxy (si no, se cuelga en bucle sin setupwraith y RescueParty"
    " acaba proponiendo un reset de fábrica; coste: altavoces Nest como sonido de la tele)",
    "  4. pm disable-user com.google.android.tungsten.setupwraith (si no, su RecoveryActivity, prioridad 1, gana HOME"
    " y tumba el sistema cada ~47 s; coste: Cast pierde sus credenciales en cada reinicio, que Vesper le devuelve"
    " sola con su conexión adb; las actualizaciones)",
    "  5. pm disable-user com.google.android.apps.tv.launcherx (prioridad 2: mientras esté, nadie más es HOME)",
    "  6. set-home-activity otra vez, comprobar HOME, una pulsación de Inicio, RescueParty, la red y adb",
    "Deshacer (home restore): launcherx primero (vuelve a ganar HOME), luego setupwraith, audioproxy, el rol, la"
    " accesibilidad y el alias.",
)


def cmd_home(spike, args):
    action = args.action
    if action in (None, "check"):
        return cmd_home_check(spike, args)
    if action == "plan":
        for line in HOME_PLAN:
            spike.say(line)
        return cmd_home_check(spike, args)
    if action == "restore":
        return tvsession.run_restore(spike.ctx, STEP_HOME)
    if action == "keys":
        return home_keys(spike, args.seconds or 40)
    if action == "apply":
        return home_apply(spike, args)
    if action == "cast":
        return home_cast(spike)
    if action == "selfadb":
        return home_selfadb(spike)
    if action == "pairing":
        return home_pairing(spike, args)
    spike.say("home check|plan|keys|apply|cast|selfadb|pairing|restore")
    return 1


def journal(spike, part, name, change, undo, before):
    ctx = spike.ctx
    if not ctx.writes:
        return None
    ident = ctx.session.journal.plan(ctx.session.run, STEP_HOME, part, name, change, undo, before)
    tvsession.restore_script(ctx.session, STEP_HOME)
    ctx.session.journal.mark(ident, "applying")
    return ident


def done(spike, ident, ok, detail=""):
    if ident:
        spike.ctx.session.journal.mark(ident, "done", ok, detail)


def accessibility_undo(before, enabled):
    return [{"shell": "settings delete secure enabled_accessibility_services" if before in ("", "null") else
             "settings put secure enabled_accessibility_services " + shlex.quote(before)},
            {"shell": "settings delete secure accessibility_enabled" if enabled in ("", "null") else
             "settings put secure accessibility_enabled " + shlex.quote(enabled)}]


def home_keys(spike, seconds=40):
    ctx = spike.ctx
    ctx.dry_note()
    before = spike.shell("settings get secure enabled_accessibility_services").out.strip() or "null"
    enabled = spike.shell("settings get secure accessibility_enabled").out.strip() or "null"
    services = tvsession.parse_accessibility(before)
    if KEY_SERVICE in services:
        spike.say("El servicio de botones de Vesper ya está activo.")
    else:
        value = ":".join(services + [KEY_SERVICE])
        ident = journal(spike, "keys", "accessibility", ["settings put secure enabled_accessibility_services ...",
                                                         "settings put secure accessibility_enabled 1"],
                        accessibility_undo(before, enabled), {"enabled_accessibility_services": before,
                                                             "accessibility_enabled": enabled})
        first = spike.shell("settings put secure enabled_accessibility_services " + shlex.quote(value), write=True)
        second = spike.shell("settings put secure accessibility_enabled 1", write=True)
        if first.dry:
            return 0
        done(spike, ident, first.ok and second.ok)
    since = spike.mark()
    spike.say("Ahora tú, con el mando: el botón de YouTube, Inicio; el de Netflix, Inicio; el ☆; y mantén subir volumen"
              " 5 s (cuenta los pasos: sin el servicio, la barra sube sin pararse). {} s.".format(seconds))
    time.sleep(seconds)
    for line in spike.log_since(since).splitlines():
        if "keys:" in line:
            spike.say("  " + line.split("keys:", 1)[1].strip())
    ask(spike, ("¿Cuántos pasos subió el volumen manteniendo 5 s?", "¿Notaste retraso en las flechas o el volumen?"))
    spike.say("Quitarlo: python native/tools/tvspike.py home restore --yes (deshace también lo demás de home).")
    return 0


def home_apply(spike, args):
    ctx = spike.ctx
    if not args.replace_google_tv:
        spike.say("home apply cambia el inicio de la tele de verdad (native/docs/launcher.md). Hace falta"
                  " --replace-google-tv además de --yes, con la persona delante. Para verlo: home plan.")
        return 1
    ctx.dry_note()
    problems = []
    if not spike.installed():
        problems.append("Vesper no está instalada")
    disabled = set(tvsession.parse_pm_list(spike.shell("pm list packages -d").out))
    if LAUNCHERX in disabled or SETUPWRAITH in disabled:
        problems.append("launcherx o setupwraith ya están desactivados: home restore primero")
    transports, creators = network_facts(spike)
    if any("setupwraith" in c or "tungsten" in c for c in creators):
        problems.append("una red Wi-Fi guardada es de setupwraith (se borraría)")
    base = rescue_facts(spike)
    if rescue_alarm(base[0]):
        problems.append("RescueParty cuenta {} arranques del sistema en su ventana (1 es lo normal)".format(base[0]))
    if spike.playing():
        problems.append("algo se está reproduciendo")
    if problems:
        spike.say("No sigo: " + "; ".join(problems) + ".")
        return 1
    current = tvsession.parse_components(spike.shell("cmd package resolve-activity --brief " + HOME_QUERY).out)
    old_home = current[-1] if current else LAUNCHERX + "/.home.HomeActivity"

    ident = journal(spike, "alias", "vesper-home-alias", ["content call home on"],
                    [{"shell": "content call --uri {} --method home --arg off".format(DEV_URI)}], "off")
    _, result = spike.call("home", "on", write=True)
    done(spike, ident, result.ok)

    ident = journal(spike, "role", "home-activity", ["cmd package set-home-activity " + HOME_ALIAS],
                    [{"shell": "cmd package set-home-activity --user 0 " + old_home}], {"home": old_home})
    result = spike.shell("cmd package set-home-activity --user 0 " + HOME_ALIAS, write=True)
    done(spike, ident, result.ok, result.out.strip())

    for package in (AUDIOPROXY, SETUPWRAITH, LAUNCHERX):
        if package == LAUNCHERX and ctx.writes:
            spike.start({"screen": "inicio"})  # Vesper in front: no home transition on screen as launcherx goes
            time.sleep(3)
        ident = journal(spike, "packages", package, ["pm disable-user --user 0 " + package],
                        [{"shell": "pm enable --user 0 " + package}], "enabled")
        result = spike.shell("pm disable-user --user 0 " + package, write=True)
        done(spike, ident, result.ok and "disabled" in result.out.lower(), result.out.strip())
        if result.dry:
            continue
        time.sleep(5)
        count, crashes = rescue_facts(spike)
        spike.say("  {} desactivado: {} · RescueParty {} · cierres {}".format(package, result.out.strip()[:80], count, crashes))
        if rescue_moved(base, count, crashes):
            spike.say("!! RescueParty se ha movido: deshago todo ya (home restore).")
            return tvsession.run_restore(ctx, STEP_HOME)
    if not ctx.writes:
        return 0
    spike.shell("cmd package set-home-activity --user 0 " + HOME_ALIAS, write=True)
    home = tvsession.parse_components(spike.shell("cmd package resolve-activity --brief " + HOME_QUERY).out)
    since = spike.mark()
    spike.shell("am start -a android.intent.action.MAIN -c android.intent.category.HOME", write=True)
    time.sleep(3)
    transports, _ = network_facts(spike)
    spike.say("HOME ahora: {}; delante tras Inicio: {}; red: {}.".format(home[-1] if home else "?", spike.front(),
                                                                         ", ".join(transports) or "?"))
    spike.say("Prueba ahora con el mando: Inicio, mantener Inicio, YouTube, Netflix, ☆, voz, Ajustes; luego un"
              " reinicio (adb reboot) y home cast --yes si queréis Cast. Deshacer: home restore --yes.")
    return 0


def keeper_status(spike):
    """Vesper's Cast keeper as it tells it (content call cast status): {} for a Vesper without one."""
    state, _ = spike.call("cast", "status")
    return state if "cast_state" in state else {}


KEEPER_STATES = {"hidden": "Vesper no es el inicio", "google_tv": "lo lleva Google TV", "ready": "listo",
                 "fixing": "arreglándose", "asking": "la tele está preguntando", "needs_permission":
                 "necesita tu permiso en la tele", "failed": "no se puede"}
KEEPER_RUNS = (("runs_boot", "al arrancar"), ("runs_watch", "por la vigilancia"), ("runs_now", "con Arreglar ahora"),
               ("runs_pc", "desde el ordenador"))
KEEPER_ENDS = (("fixed", "arreglados"), ("had_them", "con el receptor ya listo"), ("failed", "fallidos"),
               ("recovered", "deshechos tras un corte"))


def keeper_lines(state):
    """The keeper's state, its counts and its last run, as Vesper tells them: never a key, never an address."""
    if not state:
        return ["Chromecast (Vesper): esta Vesper no tiene el guardián de Cast (install --yes con la nueva)."]
    reason = state.get("cast_reason") or ""
    pending = rescue_number(state.get("pending"))
    lines = ["Chromecast (Vesper): {}{}; permiso de adb: {}; credenciales en este arranque: {}{}.".format(
        KEEPER_STATES.get(state.get("cast_state"), state.get("cast_state", "?")), " ({})".format(reason) if reason else "",
        "sí" if state.get("allowed") == "true" else "no", state.get("known", "?"),
        "; {} paquete(s) que un ritual cortado dejó encendidos".format(pending) if pending else "")]
    def counted(pairs):
        return ", ".join("{} {}".format(state.get(key, "0"), label) for key, label in pairs)
    lines.append("  Rituales: {} ({}); {} vistazos.".format(counted(KEEPER_RUNS), counted(KEEPER_ENDS), state.get("looks", "0")))
    if state.get("last_result"):
        lines.append("  Último: {} ({}), {} s, {} reintentos del receptor vistos, hace {} min.".format(
            state["last_result"], state.get("last_why", "?"), state.get("last_seconds", "?"), state.get("last_retries", "0"),
            rescue_number(state.get("last_ago_s")) // 60))
    if state.get("link"):
        lines.append("  Conexión con la tele: {}; depuración inalámbrica {}; permiso del ordenador: {}; última entrada: {};"
                     " puerto 5555: {}; botones del mando: {}.".format(
                         LINK_STATES.get(state["link"], state["link"]), "encendida" if state.get("wireless") == "true" else "apagada",
                         "sí" if state.get("may_write") == "true" else "no", VIAS.get(state.get("via", ""), "ninguna aún"),
                         "escucha" if state.get("legacy_listening") == "true" else
                         ("por devolver" if state.get("legacy_due") == "true" else "callado"),
                         "activos" if state.get("keys") == "true" else "apagados"))
        lines.append("  Entradas por depuración inalámbrica {}; encendida por Vesper {}; puerto 5555 devuelto {}"
                     " (sin volver {}); emparejamientos {} (fallidos {}).".format(
                         state.get("tls", "0"), state.get("wireless_on", "0"), state.get("legacy_back", "0"),
                         state.get("legacy_not_back", "0"), state.get("paired", "0"), state.get("pair_failed", "0")))
    return lines


LINK_STATES = {"paired": "emparejado", "not_paired": "sin emparejar", "no_permission": "falta el permiso del ordenador",
               "wireless_off": "depuración inalámbrica apagada", "no_network": "sin red",
               "not_found": "la depuración inalámbrica no responde", "pairing": "emparejando"}
VIAS = {"legacy": "el puerto 5555", "tls": "la depuración inalámbrica"}


SELFADB_ASK = ("En la tele sale «¿Permitir la depuración por USB?» (o «inalámbrica»), con la huella de una clave RSA:"
               " es la de Vesper. Marca «Permitir siempre desde este ordenador» y pulsa «Permitir». Hay 90 s.")
SELFADB_OUTCOMES = {
    "allowed": "Hecho: Vesper tiene su propia conexión adb. Desde ahora devuelve a Cast sus credenciales tras cada"
               " reinicio, sola (Ajustes › Ajustes de Android › Chromecast).",
    "no_answer": "Nadie contestó en la tele en 90 s: repite el paso y acepta el aviso.",
    "refused": "La tele lo rechazó: repite el paso y esta vez marca «Permitir siempre» y pulsa «Permitir».",
    "debugging_off": "Nadie escucha en el puerto 5555 de la tele: la depuración por USB está apagada (Opciones para"
                     " desarrolladores).",
    "closed": "adb cortó la conexión a medias: repite el paso.",
    "busy": "Vesper está a mitad de otro arreglo: repite en un minuto.",
}


def home_selfadb(spike):
    """Vesper's own adb connection (apps/SelfAdb.kt), made once with the household at the TV: Android asks there
    whether to allow Vesper's key, and from then on Vesper's Cast keeper runs the ritual by itself after every reboot
    (native/docs/launcher.md: Cast). Without --yes it reads the keeper's state, its counts and its last run."""
    ctx = spike.ctx
    ctx.dry_note()
    if not spike.installed():
        spike.say("Vesper no está instalada: install --yes primero.")
        return 1
    state = keeper_status(spike)
    for line in keeper_lines(state):
        spike.say(line)
    if not state:
        return 1
    if state.get("allowed") == "true" and state.get("key") == "true":
        spike.say("Vesper ya tiene permiso de adb en la tele: nada que hacer.")
        return 0
    spike.say(SELFADB_ASK)
    ident = journal(spike, "selfadb", "vesper-adb-key", ["content call cast connect"],
                    [{"shell": "content call --uri {} --method cast --arg forget".format(DEV_URI)}],
                    {"allowed": state.get("allowed", "false")})
    answer, result = spike.call("cast", "connect", write=True)
    if result.dry:
        return 0
    outcome = answer.get("connect", "?")
    done(spike, ident, outcome == "allowed", outcome)
    spike.say(SELFADB_OUTCOMES.get(outcome, "Vesper dice: " + outcome))
    return 0 if outcome == "allowed" else 1


def holds(spike, permission):
    """Whether Vesper holds `permission`: its line with a grant in dumpsys package (runtime or install permissions)."""
    text = spike.shell("dumpsys package {} | grep -m1 '{}: granted='".format(APP, permission)).out
    return "granted=true" in text


def panel_grants(spike):
    """Panel rápido's permissions (PANEL_PERMISSIONS) and the TV's listings (LISTINGS_PERMISSION: Seguir viendo's cards of
    the household's services, Recomendado en YouTube), granted from this computer as Android's own questions would grant
    them, each journaled first with its undo (restore revokes it, before the uninstall); an update keeps them. Where one
    is missing on the TV Vesper still works: the panel asks Android's question for the devices, and shows the Wi-Fi without
    its name; Ajustes › Inicio asks for the listings. Nothing it grants reads the screen or sends anything anywhere."""
    ctx = spike.ctx
    if not ctx.writes:
        return
    missing = [permission for permission in GRANTED if not holds(spike, permission)]
    if not missing:
        spike.say("Vesper ya tiene sus permisos (el Panel rápido, y tus servicios y YouTube en Inicio).")
        return
    for permission in missing:
        command = "pm grant {} {}".format(APP, permission)
        ident = ctx.session.journal.plan(ctx.session.run, STEP_SPIKE, "install", "vesper-" + permission.rsplit(".", 1)[-1].lower(),
                                         [command], [{"shell": "pm revoke {} {}".format(APP, permission)}], "revoked")
        tvsession.restore_script(ctx.session, STEP_SPIKE)
        ctx.session.journal.mark(ident, "applying")
        result = spike.shell(command, write=True)
        granted = holds(spike, permission)
        ctx.session.journal.mark(ident, "done", result.ok and granted, (result.out + result.err).strip())
        if not granted:
            spike.say("Android no concedió {}: {}".format(permission, (result.out + result.err).strip()[:200]))
    spike.say("Permisos de Vesper (Panel rápido, tus servicios, YouTube en Inicio y la voz): {} de {} concedidos.".format(
        sum(1 for permission in GRANTED if holds(spike, permission)), len(GRANTED)))


def has_grant(spike):
    """
    Whether Vesper holds WRITE_SECURE_SETTINGS for the TV's own user. dumpsys package names the permission as requested
    first, then its grant for user 0, then for each other user with its userId: the TV's second profile reads
    "granted=false, userId=10" (9 December 2026), and the first line alone never said granted.
    """
    text = spike.shell("dumpsys package {} | grep '{}: granted='".format(APP, SECURE_SETTINGS)).out
    return any("granted=true" in line and "userId=" not in line.replace("userId=0", "") for line in text.splitlines())


def same_component(a, b):
    """"pkg/.cls" and "pkg/pkg.cls" are one component."""
    def normal(name):
        package, _, cls = name.strip().partition("/")
        return package + "/" + (package + cls if cls.startswith(".") else cls)
    return normal(a) == normal(b)


def has_component(text, component):
    return any(same_component(entry, component) for entry in tvsession.parse_accessibility(text))


def keys_journaled_on(root):
    """Whether the home journals, every session's under `root`, leave Vesper's key service on: the last home keys
    change applied and not undone since."""
    root = Path(root)
    state, last = False, ""
    folders = sorted(folder for folder in root.iterdir() if folder.is_dir()) if root.is_dir() else []
    for folder in folders:
        for entry in tvsession.Journal(folder / "journal.jsonl").entries():
            if entry.get("step") != STEP_HOME or entry.get("part") != "keys":
                continue
            kinds = [event["event"] for event in entry["events"]]
            if "applying" not in kinds:
                continue
            undone = any(event["event"] == "undone" and event.get("ok") for event in entry["events"])
            stamp = (entry["events"][-1].get("at") or entry.get("at") or "") if entry["events"] else entry.get("at", "")
            if stamp >= last:
                state, last = not undone, stamp
    return state


def after_update(spike, keys_wanted, grant_before):
    """After pm install -r: Vesper's key service back among the accessibility services when it was on (the others
    kept), and the computer's grant again should the update have dropped it."""
    if not spike.ctx.writes:
        return
    if keys_wanted:
        listed = spike.shell("settings get secure enabled_accessibility_services").out.strip() or "null"
        if not has_component(listed, KEY_SERVICE):
            services = tvsession.parse_accessibility(listed)
            spike.shell("settings put secure enabled_accessibility_services " + shlex.quote(":".join(services + [KEY_SERVICE])),
                        write=True)
            spike.shell("settings put secure accessibility_enabled 1", write=True)
            spike.say("El servicio de botones del mando se apagó con la actualización: encendido otra vez ({} en total).".format(
                len(services) + 1))
    if grant_before and not has_grant(spike):
        spike.shell("pm grant {} {}".format(APP, SECURE_SETTINGS), write=True)
        spike.say("La actualización quitó el permiso WRITE_SECURE_SETTINGS: concedido otra vez.")


PAIRING_ON_SCREEN = ("En la tele, con el mando: en Vesper, Ajustes › Ajustes de Android › Chromecast › Emparejar. Se abren las"
                     " opciones para desarrolladores: Depuración inalámbrica (si está apagada, actívala; si Android pregunta,"
                     " «Permitir siempre en esta red») › «Vincular dispositivo con código de vinculación». Quédate en esa"
                     " pantalla: Vesper lee el código y vuelve sola. Hay 4 minutos.")
PAIRING_BY_CODE = ("En la tele, con el mando: Ajustes de Android › Opciones para desarrolladores › Depuración inalámbrica"
                   " (actívala si está apagada; si Android pregunta, «Permitir siempre en esta red») › «Vincular dispositivo con"
                   " código de vinculación». Deja esa pantalla abierta hasta que esto diga «Hecho».")
TLS_OUTCOMES = {
    "not_paired": "La depuración inalámbrica no reconoce la clave de Vesper: hay que emparejarla.",
    "no_permission": "Vesper no tiene el permiso para encender la depuración inalámbrica (el grant no llegó).",
    "wireless_off": "Vesper encendió la depuración inalámbrica y Android la volvió a apagar: en la tele, actívala a mano y"
                    " marca «Permitir siempre en esta red»; luego repite este paso.",
    "no_network": "La tele no tiene red: Wi-Fi o Ethernet antes de repetir.",
    "not_found": "La depuración inalámbrica está encendida pero su puerto no responde: apágala y enciéndela en las opciones"
                 " para desarrolladores y repite.",
    "busy": "Vesper está a mitad de otro arreglo: repite en un minuto.",
}
PAIR_OUTCOMES = {
    "paired": "Hecho: Vesper está emparejada.",
    "wrong_code": "La tele rechazó el código: repite el paso con la pantalla de vinculación recién abierta.",
    "not_found": "No encontré la pantalla de vinculación abierta (su puerto no responde): ábrela y repite.",
    "no_permission": "Vesper no puede encender su lector sin el permiso: repite este paso (concede el permiso primero).",
}
PAIRING_WAIT_S = 240
CODE_LINE = re.compile(r"pairing code: (\d{6})")
PORT_LINE = re.compile(r"pairing code port=(\d+)|port=(\d+)")
# Android trusts a Wi-Fi network for wireless debugging by its access point's BSSID, which «Permitir siempre en esta
# red» keeps in adbd's keystore (dumpsys adb prints it, as XML or as Android's binary XML): on any other access point
# it turns wireless debugging off and asks on the TV (AdbDebuggingManager), so a reboot onto another one of a mesh
# leaves Vesper outside until someone answers
BSSID_LINE = re.compile(r"BSSID: ([0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5})")
# An access point's address, never part of a longer fingerprint; in Android's binary XML the next token's byte may
# be a digit ("3" on the TV, 9 December 2026), so only another ":xx" after it rules it out
MAC = re.compile(r"(?<![0-9a-f:])[0-9a-f]{2}(?::[0-9a-f]{2}){5}(?!:[0-9a-f]{2})")
HIDDEN_BSSID = "02:00:00:00:00:00"
TRUST_LINES = {
    "trusted": "Red Wi-Fi de confianza para la depuración inalámbrica («Permitir siempre en esta red»): tras un reinicio"
               " Vesper la enciende sin que la tele pregunte nada.",
    "untrusted": "Ojo: Android no tiene esta red Wi-Fi (su punto de acceso) como de confianza para la depuración inalámbrica."
                 " Tras un reinicio, cuando Vesper la encienda, la tele preguntará «¿Permitir la depuración inalámbrica en"
                 " esta red?» y la dejará apagada hasta que alguien diga que sí.",
    "no_wifi": "Ojo: la tele no está en Wi-Fi. La depuración inalámbrica solo va por Wi-Fi: tras un reinicio Vesper no podría"
               " entrar ni devolver el puerto 5555.",
    "unknown": "No pude leer si esta red Wi-Fi es de confianza para la depuración inalámbrica. Si tras un reinicio la tele"
               " pregunta «¿Permitir la depuración inalámbrica en esta red?», marca «Permitir siempre en esta red».",
}
TRUST_TODO = {
    "untrusted": "Falta una cosa antes de reiniciar, en la tele con el mando: Opciones para desarrolladores › Depuración"
                 " inalámbrica: apágala, vuelve a encenderla y marca «Permitir siempre en esta red» (el adb del ordenador se"
                 " corta un momento: adb connect otra vez). Luego repite home pairing: debe decir «de confianza».",
    "no_wifi": "Falta una cosa antes de reiniciar: la tele en Wi-Fi (Ajustes de Android › Red e Internet); luego repite home"
               " pairing.",
}


def network_trust(spike):
    """Whether wireless debugging comes back on by itself on the TV's Wi-Fi after a reboot: "trusted" when the access
    point the TV is on now is one the household allowed always, "untrusted", "no_wifi" (Ethernet, or none), or "unknown"
    when either side cannot be read. Read only; nothing of the network is printed or kept."""
    status = spike.shell("cmd wifi status", quiet=True).out
    if re.search(r"(?i)wi-?fi is (disabled|not connected)", status):
        return "no_wifi"
    found = BSSID_LINE.search(status) or BSSID_LINE.search(
        spike.shell("dumpsys wifi | grep -m1 -o -E 'BSSID: [0-9a-fA-F:]{17}'", quiet=True).out)
    bssid = found.group(1).lower() if found else ""
    if not bssid or bssid == HIDDEN_BSSID:
        return "unknown"
    text = spike.shell("dumpsys adb", quiet=True).out.lower()
    at = text.find("keystore")
    if at < 0:
        return "unknown"
    return "trusted" if bssid in MAC.findall(text[at:]) else "untrusted"


def trust_said(spike, trust):
    """The pairing's end: what is left before a reboot, if anything (1), else 0."""
    if trust in TRUST_TODO:
        spike.say(TRUST_TODO[trust])
        return 1
    return 0


def tls_check(spike):
    """Vesper's way in by wireless debugging alone, proved now: "tls" when it got in, else why not."""
    answer, result = spike.call("cast", "tls", write=True)
    return "dry" if result.dry else answer.get("tls", "?")


def read_code(spike, since, seconds=90):
    """The pairing code and port Android's TV settings log as their pairing screen opens (WirelessDebuggingFrag), else
    (None, None)."""
    deadline = time.time() + seconds
    while time.time() < deadline:
        text = spike.shell("logcat -d -v brief -T {} -s WirelessDebuggingFrag:V".format(shlex.quote(since)), quiet=True).out
        codes = CODE_LINE.findall(text)
        ports = [a or b for a, b in PORT_LINE.findall(text)]
        if codes and ports:
            return codes[-1], int(ports[-1])
        time.sleep(2)
    return None, None


def home_pairing(spike, args):
    """Vesper's way back after a reboot (apps/AdbRoute.kt, native/docs/launcher.md: Cast). Android forgets the legacy port
    at every reboot; wireless debugging stays, or Vesper turns it on again with WRITE_SECURE_SETTINGS, which only this
    computer grants (journaled first, home restore revokes it). Then Vesper proves its way in by TLS with its key: a key
    the TV trusts (the «Permitir siempre» of home selfadb) needs no pairing. If wireless debugging refuses it, the
    pairing: Vesper reads the code on the TV's own pairing screen (Ajustes › Chromecast › Emparejar), or, with --code,
    this computer reads the code Android logs and hands it to Vesper, which pairs itself. It also reads whether Android
    trusts the TV's Wi-Fi access point for wireless debugging always: on another one, a reboot leaves wireless debugging
    off until someone answers on the TV, and the step says what is left (exit 1). Without --yes it only reads."""
    ctx = spike.ctx
    ctx.dry_note()
    if not spike.installed():
        spike.say("Vesper no está instalada: install --yes primero.")
        return 1
    state = keeper_status(spike)
    for line in keeper_lines(state):
        spike.say(line)
    if not state:
        return 1
    if state.get("key") != "true":
        spike.say("Vesper aún no tiene su clave de adb: home selfadb --yes primero.")
        return 1
    if has_grant(spike):
        spike.say("Vesper ya tiene el permiso WRITE_SECURE_SETTINGS.")
    else:
        ident = journal(spike, "pairing", "vesper-secure-settings", ["pm grant {} {}".format(APP, SECURE_SETTINGS)],
                        [{"shell": "pm revoke {} {}".format(APP, SECURE_SETTINGS)}], "revoked")
        result = spike.shell("pm grant {} {}".format(APP, SECURE_SETTINGS), write=True)
        if not result.dry:
            granted = has_grant(spike)
            done(spike, ident, result.ok and granted, (result.out + result.err).strip())
            if not granted:
                spike.say("Android no concedió el permiso: {}".format((result.out + result.err).strip()[:200]))
                return 1
            spike.say("Permiso concedido: Vesper puede encender la depuración inalámbrica tras un reinicio.")
    wireless = spike.shell("settings get global adb_wifi_enabled").out.strip() or "null"
    if wireless != "1":
        # Vesper turns it on for its check: as it was, on the way back
        ident = journal(spike, "pairing", "wireless-debugging", ["(Vesper) settings put global adb_wifi_enabled 1"],
                        [{"shell": "settings put global adb_wifi_enabled 0"}], wireless)
        done(spike, ident, True, "Vesper turns it on as it needs it")
    trust = network_trust(spike)
    spike.say(TRUST_LINES[trust])
    spike.say("Vesper prueba su entrada por la depuración inalámbrica (sin tocar el puerto 5555)…")
    outcome = tls_check(spike)
    if outcome == "dry":
        spike.say("  (prueba) después, si la tele no reconoce la clave: " + (PAIRING_BY_CODE if args.code else PAIRING_ON_SCREEN))
        return 0
    if outcome == "tls":
        spike.say("Hecho: Vesper entra por la depuración inalámbrica con su clave. Tras un reinicio la enciende si hace falta,"
                  " entra, devuelve a Cast sus credenciales y deja el puerto 5555 escuchando otra vez.")
        return trust_said(spike, trust)
    if outcome != "not_paired":
        spike.say(TLS_OUTCOMES.get(outcome, "Vesper dice: " + outcome))
        return 1
    spike.say(TLS_OUTCOMES["not_paired"])
    if args.code:
        spike.say(PAIRING_BY_CODE)
        since = spike.mark()
        code, port = read_code(spike, since)
        if code is None:
            typed = input("Código de 6 cifras y puerto que muestra la tele (p. ej. 123456 41234): ").split()
            code, port = (typed[0], int(typed[1])) if len(typed) == 2 and typed[1].isdigit() else (typed[0] if typed else "", None)
        if not re.match(r"^\d{6}$", code or ""):
            spike.say("Eso no es un código de 6 cifras: repite el paso.")
            return 1
        # The code lives as long as its screen: never in the log all the same
        ctx.session.secrets.insert(0, (code, "<código>"))
        answer, _ = spike.call("cast", "pair:{}{}".format(code, ":{}".format(port) if port else ""), write=True)
        word = answer.get("pair", "?")
    else:
        spike.say(PAIRING_ON_SCREEN)
        word = "timeout"
        deadline = time.time() + PAIRING_WAIT_S
        while time.time() < deadline:
            time.sleep(3)
            now = keeper_status(spike)
            if now.get("pairing") == "paired":
                word = "paired"
                break
            if now.get("pairing") == "failed":
                word = now.get("pairing_reason") or "failed"
                break
    if word != "paired":
        spike.say(PAIR_OUTCOMES.get(word, "No se emparejó ({}). Con el ordenador: home pairing --yes --code".format(word)))
        return 1
    spike.say(PAIR_OUTCOMES["paired"])
    proved = tls_check(spike)
    spike.say("Entrada por la depuración inalámbrica: {}.".format("sí" if proved == "tls" else "no (" + proved + ")"))
    return trust_said(spike, trust) if proved == "tls" else 1


def home_cast(spike):
    """Cast's credentials live in setupwraith's memory: after a reboot it must run once. launcherx comes
    back first, so a Home press meanwhile lands on Google TV (priority 2), never on setupwraith's
    RecoveryActivity (priority 1), which crash-loops the system. Vesper's keeper does it through its own adb
    once home selfadb gave it one; else the computer does it."""
    ctx = spike.ctx
    ctx.dry_note()
    state = keeper_status(spike) if spike.installed() else {}
    if state.get("allowed") == "true":
        spike.say("Lo hace Vesper con su propia conexión, como tras cada reinicio (unos 30 s; no pulséis Inicio).")
        answer, result = spike.call("cast", "fix", write=True)
        if result.dry:
            return 0
        spike.say("Vesper: {}.".format(answer.get("fix", "?")))
        for line in keeper_lines(keeper_status(spike)):
            spike.say(line)
        # had_them: the ritual found the receiver with its credentials all along (CastRitual.Outcome.hadThem)
        return 0 if answer.get("fix") in ("fixed", "ready", "had_them") else 1
    disabled = set(tvsession.parse_pm_list(spike.shell("pm list packages -d").out))
    if not {LAUNCHERX, SETUPWRAITH} <= disabled and ctx.writes:
        spike.say("Esto es para cuando Vesper es el inicio (launcherx y setupwraith desactivados).")
        return 1
    spike.say("Durante unos 40 s no toquéis Inicio (si alguien lo pulsa sale Google TV, nada grave).")
    since = spike.mark()
    for command in ("pm enable --user 0 " + LAUNCHERX, "pm enable --user 0 " + SETUPWRAITH):
        spike.shell(command, write=True)
    signed = None
    if ctx.writes:
        deadline = time.time() + 40
        while time.time() < deadline and not signed:
            text = spike.shell("logcat -d -v time -T {} | grep -m1 'ClientAuthSigner'".format(shlex.quote(since))).out
            signed = text.strip() or None
            time.sleep(2)
    spike.shell("pm disable-user --user 0 " + SETUPWRAITH, write=True)
    # Never setupwraith on while launcherx is off: launcherx goes only once the list says setupwraith is off
    if ctx.writes and SETUPWRAITH not in tvsession.parse_pm_list(spike.shell("pm list packages -d").out):
        spike.say("!! setupwraith sigue encendido: dejo launcherx encendido (Google TV de inicio, que es seguro)."
                  " Repite home cast --yes, o home restore --yes.")
        return 1
    for command in ("pm disable-user --user 0 " + LAUNCHERX, "cmd package set-home-activity --user 0 " + HOME_ALIAS):
        spike.shell(command, write=True)
    if ctx.writes:
        spike.say("Credenciales de Cast: {}. HOME: {}.".format(
            "listas" if signed else "no vi «ClientAuthSigner» en 40 s (probad a enviar algo desde el móvil)",
            ", ".join(tvsession.parse_components(spike.shell("cmd package resolve-activity --brief " + HOME_QUERY).out))))
    return 0


def cmd_restore(spike, args):
    return tvsession.run_restore(spike.ctx, STEP_SPIKE)


# ----- the command line ---------------------------------------------------------------------------------

def build_parser():
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--yes", action="store_true", help="make the changes (without it, only show them)")
    common.add_argument("--dry-run", action="store_true", help="show only, even with --yes")
    common.add_argument("--session", help="session folder name (default: the newest under 18 h, or a new one)")
    parser = argparse.ArgumentParser(prog="tvspike.py", description=__doc__.split("\n\n")[0], epilog=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="step")
    sub.add_parser("check", parents=[common])
    install = sub.add_parser("install", parents=[common])
    install.add_argument("--variant", default="release", choices=("release", "plain"))
    install.add_argument("--apk")
    install.add_argument("--despite-playing", action="store_true",
                         help="install even while something plays: only with the household's OK for this install, "
                              "as what plays stops when Vesper starts")
    sub.add_parser("config", parents=[common])
    items = sub.add_parser("items", parents=[common])
    for key in ("hdr", "dts", "ass", "film24"):
        items.add_argument("--" + key, help="this item id instead of the pick")
    fluidity = sub.add_parser("fluidity", parents=[common])
    fluidity.add_argument("action", nargs="?", default="walk", choices=("walk", "remote"))
    fluidity.add_argument("--trace", action="store_true", help="a perfetto trace of the first walk")
    fluidity.add_argument("--off", help="parts of Inicio left out, comma-separated: glow, border, scrims, hero, pictures, "
                                        "atmosphere")
    fluidity.add_argument("--seconds", type=int, help="remote: how long to record (frames count only while something moves)")
    fluidity.add_argument("--plan", help="only the walks whose plan contains this (rows:120, hold, column), or a whole plan (walk:rows:600:tap)")
    sub.add_parser("glass", parents=[common])
    player = sub.add_parser("player", parents=[common])
    player.add_argument("action", choices=("hdr", "ass", "dts", "film24", "all"))
    player.add_argument("--seconds", type=int)
    player.add_argument("--start", type=int, help="where to start, in seconds")
    player.add_argument("--tunnel", choices=("on", "off"), help="tunneled playback (the app's default: on)")
    player.add_argument("--dv", choices=("auto", "hevc", "media3", "dolby"),
                        help="Dolby Vision 8: hevc as plain HEVC (auto on a display without DV), media3's own, the DV decoder")
    player.add_argument("--audio", choices=("passthrough", "pcm"), help="pcm: everything decoded in the app")
    player.add_argument("--ass", choices=("canvas", "gl", "text"), help="libass on a canvas (default), on GL, or as plain text")
    player.add_argument("--subs", choices=("none", "auto", "ass"), help="auto: the subtitles the rules pick, as from a page")
    player.add_argument("--overlay", choices=("none", "osd"), help="osd: the real controls over the video (keys work)")
    player.add_argument("--refresh", choices=("mode", "surface", "seamless", "off"), help="one display-mode strategy only")
    live = sub.add_parser("live", parents=[common])
    live.add_argument("--channel")
    live.add_argument("--seconds", type=int)
    live.add_argument("--refresh", choices=("surface", "mode", "seamless", "off"))
    sub.add_parser("history", parents=[common])
    sub.add_parser("apks", parents=[common])
    home = sub.add_parser("home", parents=[common])
    home.add_argument("action", nargs="?", default="check",
                      choices=("check", "plan", "keys", "apply", "cast", "selfadb", "pairing", "restore"))
    home.add_argument("--replace-google-tv", action="store_true", help="apply: yes, really replace Google TV's home")
    home.add_argument("--seconds", type=int, help="keys: how long to listen for the remote's buttons")
    home.add_argument("--code", action="store_true",
                      help="pairing: this computer reads the code the TV logs (or asks for it) and hands it to Vesper")
    sub.add_parser("restore", parents=[common])
    return parser


STEPS = {"check": cmd_check, "install": cmd_install, "config": cmd_config, "items": cmd_items,
         "fluidity": cmd_fluidity, "glass": cmd_glass, "player": cmd_player, "live": cmd_live,
         "history": cmd_history, "apks": cmd_apks, "home": cmd_home, "restore": cmd_restore}


def main(argv=None, device_factory=None, out=print):
    parser = build_parser()
    args = parser.parse_args(argv)
    if not args.step:
        parser.print_help()
        return 1
    session = tvsession.Session(name=args.session, out=out)
    ctx = tvsession.Context(args, session, device_factory)
    session.log("=== tvspike.py {} (writes: {})".format(" ".join(argv if argv is not None else sys.argv[1:]), ctx.writes))
    try:
        return STEPS[args.step](Spike(ctx), args)
    except tvsession.TvUnreachable as error:
        session.say("No llego a la tele por adb ({}). ¿Encendida, en la red, con la depuración activada?".format(error))
        return 2


if __name__ == "__main__":
    sys.exit(main())
