"""Dev loop: push add-ons to Kodi, reload the skin, capture the screen, read the log.

Usage: python tools/dev.py [--pc] <command> [args]

Two targets: the TV over adb (default), or the desktop Kodi on this computer (--pc).

  setup                   --pc only: enable JSON-RPC with the .env credentials, install
                          the dev bridge and send screenshots to captures/
  status                  Kodi version, JSON-RPC, current skin and window, our add-ons
  push <addon_id>...      install add-ons from addons/ (or tools/devbridge), reload the skin;
                          add --restart for a new add-on or changed strings.po
  reload                  reload the skin
  shot [name]             capture the screen to captures/<time>-<target>-<name>.png
  log [lines] [filter]    tail kodi.log, optionally only lines containing filter
  skin <addon_id>         make a skin the active one
  estuary                 way back: switch to Estuary through JSON-RPC
  estuary --offline       way back when JSON-RPC is dead: stop Kodi, edit its settings
                          file, start Kodi again
  login                   give plugin.video.kodyfin the dev login from .env
  screensaver [on|off|now]  show Kodi's screensaver settings; on: ours after 5 minutes, Kodi's
                          dim over a paused video (what the setup wizard will set); off: none,
                          the rest at Kodi's defaults (what --pc setup leaves); now: start it
  subtitles [off]         set Kodi's subtitle settings as the setup wizard will
                          (kodyfin.kodisettings: forced subtitles by Kodi, our font, size and
                          band; with OpenSubtitles' add-on installed, the subtitle search's
                          languages and service), copying the skin's font where Kodi takes it;
                          off: Kodi's defaults back. Prints what they are after
  jellycon                turn JellyCon's own segment skipper and play-next prompt off, as the
                          setup wizard does: kodyfin's skips and next-episode card would fight them
  kodisettings [show|restore]   the setup wizard's Kodi settings without its logins
                          (kodyfin.kodisettings): the subtitle font and style, seek steps, sounds,
                          parent items, the cache by the device's memory, refresh rate, passthrough
                          (the TV only), the screensaver, Kodi's update notices off, and JellyCon's
                          and YouTube's settings. What each was goes first into
                          build/kodisettings-<target>.json (kept from the first run), which
                          restore puts back; show only compares. The web server's password is
                          never changed here: see password
  password                make the web server's password strong (kodyfin.kodisettings), in Kodi and
                          in .env together, so the wizard keeps it; never printed (read .env)
  opensubtitles           put the OpenSubtitles.com account from .env (OPENSUBTITLES_USERNAME,
                          its username, not its email, and OPENSUBTITLES_PASSWORD) into the
                          subtitle add-on's settings, as the setup wizard will ask for it
  dryrun [on|off]         ratings, Me encanta's favourite, Mi lista's heart, Marcar como vista and
                          the watched mark after a test video are logged instead of sent
                          (Window(Home)'s kodyfin.dryrun, until Kodi restarts): the server is a
                          friend's. Without an argument, says which
  trakt                   give plugin.video.kodyfin the Client ID of the Trakt app (TRAKT_CLIENT_ID
                          in .env), never printed; the account itself is connected in Ajustes
  gemini [model]          give plugin.video.kodyfin the Gemini key (GEMINI_API_KEY in .env), never
                          printed, as Ajustes' Clave de Gemini would keep it, and the model when
                          named ("default" empties it); the service asks Gemini within a minute
  apps [fake [--banners <folder>] [--nocards] [--dup]|install|uninstall <package>|last <package>|clear|show]
                          --pc only: a stand-in for the companion APK's files (apps.json and its
                          banners, drawn here) in the plugin's profile, so Inicio's Aplicaciones can
                          be built and tested on the computer; fake: the household's usual apps
                          (one listed with a banner that is not there: its tile is its name), with
                          --banners the <package>.png pictures of a folder outside the repo instead
                          of the drawn ones (never commit apps' logos: the TV's come from the apps),
                          and the other services' Continue watching for Seguir viendo (invented
                          titles, dated from now: DEV_CARDS; --nocards: none; --dup: one more on
                          Netflix with the title of Seguir viendo's first Kodyfin card, read from
                          Inicio, which Jellyfin's card must win; Netflix, Prime Video and
                          atresplayer must be on in Mis servicios, as the computer has no apps);
                          install: RTVE Play arrives (a new install); uninstall and last change the
                          file as the companion would; each tells the service (Other.updated). clear
                          takes the stand-in and the row's file away; show prints the row
  weather [<city>|network]  the weather's city by hand, as Ajustes' El tiempo keeps it (the service
                          looks it up and asks at once), so the PC's captures, logs and reports never
                          hold the network's place; network goes back to it. Then prints what
                          Window(Home) holds of the weather, the city only when typed here
  rpc <method> [json]     call any Kodi JSON-RPC method
  front                   TV: bring Kodi to the front (it takes over the screen)
  restart                 stop and start Kodi (the TV: Kodi quits by itself first, as it saves its
                          settings only then, and is force-stopped after)

The TV: on Android 14 adb can read Kodi's folder and rewrite files that exist, but
cannot create files there. So add-ons are staged in /sdcard/kodyfin-dev/addons and
the dev bridge (tools/devbridge) copies them into place. Kodi must be the app in
front: Android freezes it in the background and its JSON-RPC stops answering.

The computer: Kodi from the Microsoft Store keeps its data under
%LOCALAPPDATA%\\Packages\\XBMCFoundation.Kodi_*\\LocalCache\\Roaming\\Kodi, which we
can write, so add-ons are copied straight in and the bridge only registers them.

Both use Kodi's JSON-RPC with KODI_HTTP_USER/PASSWORD/PORT from .env.
"""

import base64
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.request
from datetime import datetime
from pathlib import Path
from xml.sax.saxutils import escape

from devenv import Jellyfin, REPO, read_env

BRIDGE = "script.kodyfin.devbridge"
PLUGIN = "plugin.video.kodyfin"
JELLYCON = "plugin.video.jellycon"
# OpenSubtitles' own Kodi add-on, from Kodi's official repository (the player's Buscar subtítulos)
OPENSUBTITLES = "service.subtitles.opensubtitles-com"
# JellyCon's own skipper (its five *_skipper_action settings: 0 Ask, 1 Skip, 2 Do nothing) and
# its play-next prompt when an episode stops past this percentage (100: never), both off, as the
# setup wizard will set them (spec: JellyCon integration). kodyfin's skips and card replace them.
JELLYCON_SKIPS = {"intro_skipper_action": "2", "credit_skipper_action": "2", "recap_skipper_action": "2",
                  "commercial_skipper_action": "2", "preview_skipper_action": "2",
                  "promptPlayNextEpisodePercentage": "100"}
# Kodi's screensaver as the setup wizard will set it (spec: Visual system): ours after 5 minutes
# without a key. Kodi starts none while a video plays, and keeps its dim over a paused one.
SCREENSAVER = {"screensaver.mode": "screensaver.kodyfin", "screensaver.time": 5, "screensaver.usedimonpause": True}
SCREENSAVER_ON = "System.ScreenSaverActive"
ADDON_DIRS = [REPO / "addons", REPO / "tools" / "devbridge"]
CAPTURES = REPO / "captures"


# ----- targets -----------------------------------------------------------------

def adb_path():
    found = shutil.which("adb")
    if found:
        return found
    local = Path(os.environ.get("LOCALAPPDATA", "")) / "Android" / "platform-tools" / "adb.exe"
    if local.exists():
        return str(local)
    sys.exit("adb not found: unzip Android platform-tools into %LOCALAPPDATA%\\Android")


class Tv:
    label = "tv"
    package = "org.xbmc.kodi"
    home = "/sdcard/Android/data/org.xbmc.kodi/files/.kodi"
    staging = "/sdcard/kodyfin-dev/addons"

    def __init__(self):
        self.address = read_env().get("TV_ADB_ADDRESS", "")
        if not self.address:
            sys.exit("TV_ADB_ADDRESS is empty in .env")

    def host(self):
        return self.address.split(":")[0]

    def adb(self, *args, binary=False):
        """Run adb against the TV, connecting first when it is not attached."""
        command = [adb_path(), "-s", self.address, *args]
        result = subprocess.run(command, capture_output=True)
        if result.returncode != 0 and re.search(rb"not found|offline", result.stderr):
            subprocess.run([adb_path(), "connect", self.address], capture_output=True)
            result = subprocess.run(command, capture_output=True)
        if result.returncode != 0:
            sys.exit(f"adb {' '.join(args)} failed: {result.stderr.decode('utf-8', 'replace').strip()}")
        return result.stdout if binary else result.stdout.decode("utf-8", "replace")

    def shell(self, command):
        return self.adb("shell", command)

    def version(self):
        match = re.search(r"versionName=(\S+)", self.shell(f"dumpsys package {self.package}"))
        return match.group(1) if match else "not installed"

    def in_front(self):
        match = re.search(r"u0 ([\w.]+)/", self.shell("dumpsys activity activities | grep topResumedActivity"))
        return match.group(1) if match else "?"

    def log_tail(self, count):
        return self.shell(f"tail -n {int(count)} {self.home}/temp/kodi.log").splitlines()

    def install(self, addon_id, clean):
        self.shell(f"rm -rf {self.staging}/{addon_id} && mkdir -p {self.staging}")
        self.adb("push", str(clean), f"{self.staging}/{addon_id}")
        return bridge("install", addon_id)

    def capture(self, path):
        path.write_bytes(self.adb("exec-out", "screencap", "-p", binary=True))

    def read_settings(self):
        return self.adb("exec-out", f"cat {self.home}/userdata/guisettings.xml", binary=True).decode("utf-8")

    def write_settings(self, text):
        # adb cannot create files in Kodi's folder, but it can rewrite this one in place.
        temp = "/sdcard/kodyfin-dev/guisettings.xml"
        local = REPO / "build" / "guisettings.xml"
        local.parent.mkdir(exist_ok=True)
        local.write_text(text, encoding="utf-8", newline="")
        self.adb("push", str(local), temp)
        self.shell(f"cat {temp} > {self.home}/userdata/guisettings.xml && rm {temp}")
        local.unlink()

    def stop(self):
        self.shell(f"am force-stop {self.package}")

    def running(self):
        return bool(self.shell(f"pidof {self.package} || true").strip())

    def save_settings(self):
        """Kodi writes guisettings.xml as a settings screen closes. On the TV, Application.Quit
        alone did not save (1 Dec: E-AC3 passthrough set over JSON-RPC was lost across two
        restarts, then kept by this), so Kodi's settings screen opens and closes first, about two
        seconds on screen. Back is sent only once that screen is the active window."""
        shown = "Window.IsActive(systemsettings)"
        try:
            rpc("GUI.ActivateWindow", {"window": "systemsettings"}, timeout=10)
            for _ in range(10):
                time.sleep(0.3)
                if rpc("XBMC.GetInfoBooleans", {"booleans": [shown]}, timeout=10).get(shown):
                    break
            else:
                print("Kodi's settings screen did not open: its settings may not be saved")
                return False
            rpc("Input.Back", timeout=10)
            time.sleep(1.0)
            return True
        except (RuntimeError, OSError) as error:
            print("Kodi's settings were not saved through its settings screen:", error)
            return False

    def quit(self, seconds=30):
        """Kodi saves its settings (save_settings), quits by itself, then whatever is left is
        force-stopped. Settings.SetSettingValue over JSON-RPC changes them in memory only, so a
        forced stop alone loses what kodisettings set. On Android the process ends with Kodi's
        activity."""
        wait = seconds
        self.save_settings()
        try:
            rpc("Application.Quit", timeout=10)
        except RuntimeError as error:  # in the background Kodi takes nothing; it has nothing new to save
            print("Kodi did not take Application.Quit:", error)
            wait = 3
        except OSError:
            pass  # Kodi may drop the connection as it quits
        deadline = time.time() + wait
        while time.time() < deadline and self.running():
            time.sleep(1)
        self.stop()

    def start(self):
        # Same intent as the launcher icon: brings a running Kodi to the front, or starts it.
        self.shell(f"monkey -p {self.package} -c android.intent.category.LAUNCHER 1")

    def stage_secret(self, text):
        """Settings for the bridge's secret-settings, in shared storage where Kodi reads them."""
        local = REPO / "build" / "kodyfin-dev-settings.json"
        local.parent.mkdir(exist_ok=True)
        local.write_text(text, encoding="utf-8")
        try:
            self.adb("push", str(local), "/sdcard/kodyfin-dev/settings.json")
        finally:
            local.unlink()

    def unstage_secret(self):
        self.shell("rm -f /sdcard/kodyfin-dev/settings.json")


class Pc:
    label = "pc"

    def __init__(self):
        local = Path(os.environ.get("LOCALAPPDATA", ""))
        packages = sorted(local.glob("Packages/XBMCFoundation.Kodi_*"))
        if not packages:
            sys.exit("No Kodi from the Microsoft Store found on this computer")
        self.package = packages[0].name
        self.home = packages[0] / "LocalCache" / "Roaming" / "Kodi"

    def host(self):
        return "127.0.0.1"

    def version(self):
        log = self.home / "kodi.log"
        match = re.search(r"Starting Kodi \(([^ )]+)", log.read_text("utf-8", "replace")) if log.exists() else None
        return match.group(1) if match else "?"

    def in_front(self):
        return "n/a"

    def log_tail(self, count):
        lines = (self.home / "kodi.log").read_text("utf-8", "replace").splitlines()
        return lines[-int(count):]

    def install(self, addon_id, clean):
        target = self.home / "addons" / addon_id
        shutil.rmtree(target, ignore_errors=True)
        # Over what rmtree could not take: a __pycache__ Kodi's running Python holds stays, and
        # copytree into it raised, leaving the add-on with no code at all (1 December 2026)
        shutil.copytree(clean, target, dirs_exist_ok=True)
        return bridge("register", addon_id)

    def capture(self, path):
        # Kodi saves where debug.screenshotpath says, which setup pointed at one checkout's
        # captures/; a worktree takes its shots from there into its own.
        folder = Path(rpc("Settings.GetSettingValue", {"setting": "debug.screenshotpath"})["value"] or CAPTURES)
        before = set(folder.glob("screenshot*.png"))
        if rpc("XBMC.GetInfoBooleans", {"booleans": [SCREENSAVER_ON]})[SCREENSAVER_ON]:
            # Any input over JSON-RPC, this action too, first ends the screensaver, and Kodi drops
            # it (CInputOperations::SendAction). The built-in leaves the screensaver on.
            bridge("builtin", "TakeScreenshot")
        else:
            rpc("Input.ExecuteAction", {"action": "screenshot"})
        for _ in range(40):
            new = set(folder.glob("screenshot*.png")) - before
            if new:
                time.sleep(0.5)  # let Kodi finish writing
                new.pop().replace(path)
                return
            time.sleep(0.25)
        sys.exit("Kodi took no screenshot: is debug.screenshotpath set? Run: python tools/dev.py --pc setup")

    def read_settings(self):
        return (self.home / "userdata" / "guisettings.xml").read_text("utf-8")

    def write_settings(self, text):
        (self.home / "userdata" / "guisettings.xml").write_text(text, encoding="utf-8", newline="")

    def running(self):
        out = subprocess.run(["tasklist", "/FI", "IMAGENAME eq kodi.exe", "/NH"], capture_output=True, text=True)
        return "kodi.exe" in out.stdout.lower()

    def stop(self):
        subprocess.run(["taskkill", "/IM", "kodi.exe"], capture_output=True)
        for _ in range(40):
            if not self.running():
                return
            time.sleep(0.5)
        subprocess.run(["taskkill", "/F", "/IM", "kodi.exe"], capture_output=True)
        time.sleep(1)

    def start(self):
        subprocess.Popen(["explorer.exe", f"shell:AppsFolder\\{self.package}!Kodi"])

    def stage_secret(self, text):
        """Settings for the bridge's secret-settings, in Kodi's temp folder (special://temp, which
        desktop Kodi on Windows keeps in its cache folder)."""
        (self.home / "cache" / "kodyfin-dev-settings.json").write_text(text, encoding="utf-8")

    def unstage_secret(self):
        (self.home / "cache" / "kodyfin-dev-settings.json").unlink(missing_ok=True)


TARGET = None


# ----- Kodi JSON-RPC and the dev bridge ------------------------------------------

def password_key():
    """The .env key of the target's web server password: the TV may have one of its own
    (KODI_TV_HTTP_PASSWORD, set by `dev.py password`), the PC and the agents' worktrees keep
    KODI_HTTP_PASSWORD."""
    return "KODI_TV_HTTP_PASSWORD" if isinstance(TARGET, Tv) else "KODI_HTTP_PASSWORD"


def http_password(env):
    return env.get(password_key()) or env.get("KODI_HTTP_PASSWORD", "")


def rpc(method, params=None, timeout=30):
    env = read_env()
    url = f"http://{TARGET.host()}:{env.get('KODI_HTTP_PORT') or '8080'}/jsonrpc"
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}}).encode("utf-8")
    credentials = f"{env.get('KODI_HTTP_USER', 'kodi')}:{http_password(env)}".encode("utf-8")
    request = urllib.request.Request(url, data=body, headers={
        "Content-Type": "application/json",
        "Authorization": "Basic " + base64.b64encode(credentials).decode("ascii"),
    })
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            reply = json.loads(response.read())
    except (TimeoutError, OSError) as error:
        if isinstance(TARGET, Tv) and TARGET.in_front() != Tv.package:
            raise RuntimeError(f"Kodi is in the background ({TARGET.in_front()} is in front) and Android "
                               "freezes it there. Run: python tools/dev.py front") from error
        raise
    if "error" in reply:
        raise RuntimeError(f"{method}: {reply['error']}")
    return reply.get("result")


def wait_for_rpc(seconds=60):
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            rpc("JSONRPC.Ping", timeout=3)
            return
        except Exception:
            time.sleep(1)
    sys.exit("Kodi's JSON-RPC did not come up")


def log_lines(count=40, contains=None):
    lines = TARGET.log_tail(int(count) * (20 if contains else 1))
    if contains:
        lines = [line for line in lines if contains.lower() in line.lower()][-int(count):]
    return lines


def bridge(*args, timeout=60):
    """Run a dev bridge command and wait for its result line in kodi.log."""
    request = f"{time.time():.3f}"
    marker = f"kodyfin-devbridge: [{request}] "
    rpc("Addons.ExecuteAddon", {"addonid": BRIDGE, "params": [f"id={request}", *args]})
    deadline = time.time() + timeout
    while time.time() < deadline:
        for line in log_lines(5, marker):
            result = line.split(marker, 1)[1]
            if result.startswith("FAILED"):
                raise RuntimeError(f"dev bridge {args[0]}: {result}")
            return result
        time.sleep(0.5)
    raise RuntimeError(f"the dev bridge did not answer within {timeout} s (python tools/dev.py log 50)")


def set_setting(xml, key, value):
    """Set a setting in a guisettings.xml text, adding it when missing."""
    new = f'<setting id="{key}">{escape(value)}</setting>'
    pattern = re.compile(r'<setting id="%s"(?:[^>]*/>|[^>]*>.*?</setting>)' % re.escape(key), re.S)
    if pattern.search(xml):
        return pattern.sub(lambda _: new, xml, count=1)
    return xml.replace("</settings>", f"    {new}\n</settings>")


# ----- commands ------------------------------------------------------------------

def cmd_setup():
    if not isinstance(TARGET, Pc):
        sys.exit("setup is for the desktop Kodi (--pc); the TV is set up by hand once")
    env = read_env()
    if not env.get("KODI_HTTP_PASSWORD"):
        sys.exit("KODI_HTTP_PASSWORD is empty in .env")
    CAPTURES.mkdir(exist_ok=True)
    print("stopping Kodi")
    TARGET.stop()
    settings = TARGET.read_settings()
    for key, value in {
        "services.webserver": "true",
        "services.webserverauthentication": "true",
        "services.webserverusername": env.get("KODI_HTTP_USER", "kodi"),
        "services.webserverpassword": env["KODI_HTTP_PASSWORD"],
        "services.webserverport": env.get("KODI_HTTP_PORT") or "8080",
        "debug.screenshotpath": str(CAPTURES) + os.sep,
        # A 16:9 window that fits a 1920x1200 screen at 125 %; captures are compared
        # with the mockups after scaling to 1920x1080, the TV gives the exact pixels.
        "window.width": "1600",
        "window.height": "900",
        # Kodi 22 RC2 leaves the Dim screensaver's 20 % layer on after waking, in
        # Estuary too, and it spoils captures. `reload` clears a stuck one.
        "screensaver.mode": "",
    }.items():
        settings = set_setting(settings, key, value)
    TARGET.write_settings(settings)
    shutil.rmtree(TARGET.home / "addons" / BRIDGE, ignore_errors=True)
    shutil.copytree(find_addon(BRIDGE), TARGET.home / "addons" / BRIDGE,
                    ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
    print("starting Kodi")
    TARGET.start()
    wait_for_rpc()
    rpc("Addons.SetAddonEnabled", {"addonid": BRIDGE, "enabled": True})
    print(bridge("builtin", "Notification(kodyfin,dev bridge ready,3000)"))
    cmd_status()


def cmd_status():
    print(f"target: {TARGET.label} | Kodi {TARGET.version()} | in front: {TARGET.in_front()}")
    try:
        app = rpc("Application.GetProperties", {"properties": ["version", "name"]})
        skin = rpc("Settings.GetSettingValue", {"setting": "lookandfeel.skin"})["value"]
        labels = rpc("XBMC.GetInfoLabels", {"labels": ["System.CurrentWindow", "System.CurrentControl"]})
        print(f"JSON-RPC: ok ({app['name']} {app['version']['major']}.{app['version']['minor']})")
        print("Skin:", skin)
        print("Window:", labels["System.CurrentWindow"], "| focus:", labels["System.CurrentControl"])
        addons = rpc("Addons.GetAddons", {"properties": ["version", "enabled"]}).get("addons", [])
        for addon in addons:
            if "kodyfin" in addon["addonid"] or "jellycon" in addon["addonid"]:
                print(f"  {addon['addonid']} {addon['version']}{'' if addon['enabled'] else ' (disabled)'}")
    except Exception as error:
        print("JSON-RPC: not reachable:", error)


def find_addon(addon_id):
    for base in ADDON_DIRS:
        path = base / addon_id
        if (path / "addon.xml").exists():
            return path
    sys.exit(f"no add-on {addon_id} under addons/ or tools/devbridge/")


def cmd_push(*args):
    """Install add-ons. --restart restarts Kodi afterwards: Kodi loads an add-on's
    strings.po only at start, so a new add-on or changed strings need it."""
    restart = "--restart" in args
    addon_ids = [arg for arg in args if arg != "--restart"]
    if not addon_ids:
        sys.exit("push needs at least one add-on id")
    for addon_id in addon_ids:
        clean = REPO / "build" / "stage" / addon_id
        shutil.rmtree(clean, ignore_errors=True)
        shutil.copytree(find_addon(addon_id), clean, ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
        started = time.time()
        print(TARGET.install(addon_id, clean))
        if addon_id.startswith("skin.") and not restart:
            print(bridge("builtin", "ReloadSkin()"))
        print(f"{addon_id}: done in {time.time() - started:.1f} s")
    if restart:
        cmd_restart()
        wait_for_rpc(120)


def cmd_reload():
    print(bridge("builtin", "ReloadSkin()"))


def cmd_shot(name="screen"):
    CAPTURES.mkdir(exist_ok=True)
    path = CAPTURES / f"{datetime.now():%Y%m%d-%H%M%S}-{TARGET.label}-{re.sub(r'[^A-Za-z0-9_-]', '_', name)}.png"
    TARGET.capture(path)
    print(path)


def cmd_log(count="40", contains=None):
    for line in log_lines(count, contains):
        print(line)


def keep_skin(seconds=15):
    """Answer Yes to Kodi's "keep this skin?" question, which reverts the skin when
    nobody answers within 10 s. A click on Yes (control 11 of the yes/no dialog,
    window 10100) can be lost, so check the question went away and fall back to
    focusing Yes and pressing Select."""
    def asking():
        state = rpc("XBMC.GetInfoBooleans", {"booleans": ["Window.IsVisible(yesnodialog)"]})
        return state["Window.IsVisible(yesnodialog)"]

    deadline = time.time() + seconds
    while not asking():
        if time.time() > deadline:
            return  # no question: the skin was already active
        time.sleep(0.3)
    bridge("builtin", "SendClick(10100,11)")
    for _ in range(6):
        time.sleep(0.5)
        if not asking():
            return
    print("the click on Yes was lost; pressing Select on it")
    bridge("builtin", "SetFocus(11)")
    rpc("Input.Select")


def cmd_skin(addon_id):
    rpc("Settings.SetSettingValue", {"setting": "lookandfeel.skin", "value": addon_id})
    keep_skin()
    time.sleep(1)  # a revert takes a moment to reach the setting
    skin = rpc("Settings.GetSettingValue", {"setting": "lookandfeel.skin"})["value"]
    print("skin:", skin)
    if skin != addon_id:
        sys.exit(f"Kodi went back to {skin}: run this again, or answer Yes on the screen")


def cmd_estuary(*flags):
    if "--offline" not in flags:
        try:
            cmd_skin("skin.estuary")
            return
        except Exception as error:
            print("JSON-RPC failed, editing the settings file instead:", error)
    TARGET.stop()
    settings = TARGET.read_settings()
    TARGET.write_settings(set_setting(settings, "lookandfeel.skin", "skin.estuary"))
    print("settings now point at Estuary")
    TARGET.start()


def cmd_login():
    server = Jellyfin()
    if not server.token:
        sys.exit("JELLYFIN_TOKEN is empty in .env: run python tools/jellyfin_login.py")
    me = server.get("/Users/Me")
    for key, value in (("server_url", server.base), ("user_id", me["Id"]), ("token", server.token),
                       ("device_id", server.device_id)):
        print(bridge("setting", PLUGIN, key, value))


def cmd_screensaver(action=""):
    """Kodi's screensaver settings: as they are, ours (on), none (off), or the screensaver now."""
    def current():
        return {key: rpc("Settings.GetSettingValue", {"setting": key})["value"] for key in SCREENSAVER}

    if action == "now":
        # ActivateScreensaver runs our Python: never wait for it from the bridge
        print(bridge("async", "ActivateScreensaver"))
        return
    if action not in ("", "on", "off"):
        sys.exit("screensaver takes on, off or now")
    before = current()
    if action == "on":
        for key, value in SCREENSAVER.items():
            rpc("Settings.SetSettingValue", {"setting": key, "value": value})
    elif action == "off":
        # No screensaver, and Kodi's defaults for the rest, as --pc setup leaves them
        rpc("Settings.SetSettingValue", {"setting": "screensaver.mode", "value": ""})
        for key in SCREENSAVER:
            if key != "screensaver.mode":
                rpc("Settings.ResetSettingValue", {"setting": key})
    if action:
        print("was:", json.dumps(before))
    print("now:" if action else "screensaver:", json.dumps(current()))


def cmd_subtitles(action="set"):
    """Kodi's subtitle settings as the setup wizard will set them (kodyfin.kodisettings), or back
    to Kodi's defaults (off). The font goes to special://home/media/Fonts/ through the dev bridge
    (on the TV adb cannot create files there); Kodi lists it in its settings from its next start,
    but libass reads that folder as each file opens, so subtitles use it at once."""
    sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
    from kodyfin import kodisettings
    if action not in ("set", "off"):
        sys.exit("subtitles takes off, or nothing")
    if action == "set":
        print(bridge("font", kodisettings.SUBTITLE_FONT))
    for key, value in kodisettings.SUBTITLES:
        if action == "set":
            rpc("Settings.SetSettingValue", {"setting": key, "value": value})
        else:
            rpc("Settings.ResetSettingValue", {"setting": key})
    # The subtitle search (Buscar subtítulos): Kodi takes a default service it has installed only
    search = ()
    try:
        rpc("Addons.GetAddonDetails", {"addonid": kodisettings.SUBTITLE_SERVICE})
        search = kodisettings.SUBTITLE_SEARCH
    except RuntimeError:
        print(f"{kodisettings.SUBTITLE_SERVICE} is not installed: the subtitle search settings stay as they are")
    for key, value in search:
        if action == "set":
            rpc("Settings.SetSettingValue", {"setting": key, "value": value})
        else:
            rpc("Settings.ResetSettingValue", {"setting": key})
    for key, _ in kodisettings.SUBTITLES + search:
        try:
            print(key, json.dumps(rpc("Settings.GetSettingValue", {"setting": key})["value"]))
        except RuntimeError:  # a setting Kodi hides (the box's colour without a box)
            print(key, "(hidden)")


def cmd_jellycon():
    """JellyCon's skipper and play-next prompt off (JELLYCON_SKIPS), through the dev bridge, which
    may set these settings of JellyCon's and no others. JellyCon reads them as each playback starts."""
    for key, value in JELLYCON_SKIPS.items():
        print(bridge("setting", JELLYCON, key, value))


def cmd_opensubtitles():
    """The OpenSubtitles.com account from .env into the subtitle add-on's own settings (OSuser,
    OSpass), as the setup wizard will ask for it. The values go through a one-shot file, never
    as arguments (Kodi logs a script's arguments at debug level), and are never printed."""
    env = read_env()
    user, password = env.get("OPENSUBTITLES_USERNAME", ""), env.get("OPENSUBTITLES_PASSWORD", "")
    if not (user and password):
        sys.exit("OPENSUBTITLES_USERNAME or OPENSUBTITLES_PASSWORD is empty in .env")
    if "@" in user:
        # The add-on maps the API's 400 to "username, not email" (its BadUsernameError)
        sys.exit("OPENSUBTITLES_USERNAME holds an email: OpenSubtitles' API logs in with the account's "
                 "username only (it answers 400 to an email). Put the username in .env.")
    try:
        rpc("Addons.GetAddonDetails", {"addonid": OPENSUBTITLES})
    except RuntimeError:
        sys.exit(f"{OPENSUBTITLES} is not installed in this Kodi")
    TARGET.stage_secret(json.dumps({"OSuser": user, "OSpass": password}))
    try:
        print(bridge("secret-settings", OPENSUBTITLES))
    finally:
        TARGET.unstage_secret()


def kodisettings_module():
    sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
    from kodyfin import kodisettings
    return kodisettings


def get_kodi_setting(key):
    try:
        return rpc("Settings.GetSettingValue", {"setting": key})["value"]
    except RuntimeError:
        return None  # a setting Kodi hides here


def passthrough_device(kodisettings):
    found = rpc("Settings.GetSettings", {"level": "expert", "filter": {"section": "system", "category": "audio"}})
    for entry in found.get("settings", []):
        if entry.get("id") == kodisettings.PASSTHROUGH_DEVICE:
            return kodisettings.passthrough_device([option.get("value") for option in entry.get("options") or []],
                                                   entry.get("value"))
    return None


def wanted_settings(kodisettings):
    """[(group, key, value)] as the wizard sets them on this target."""
    memory = rpc("XBMC.GetInfoLabels", {"labels": ["System.Memory(total)"]})["System.Memory(total)"]
    wanted = []
    for group in kodisettings.GROUPS:
        if group == "cache":
            settings = kodisettings.cache(kodisettings.total_memory_mb(memory))
        elif group == "passthrough":
            settings = kodisettings.PASSTHROUGH if isinstance(TARGET, Tv) else ()
        else:
            settings = kodisettings.FIXED.get(group, ())
        wanted += [(group, key, value) for key, value in settings]
    return wanted


def addon_settings(kodisettings):
    return [(kodisettings.JELLYCON, key, value) for key, value in kodisettings.JELLYCON_SETTINGS] + \
        [(kodisettings.YOUTUBE, key, value) for key, value in kodisettings.YOUTUBE_SETTINGS]


def installed_addons():
    return {addon["addonid"]: addon.get("enabled") for addon in
            rpc("Addons.GetAddons", {"properties": ["enabled"]}).get("addons", [])}


def bridge_value(result):
    return json.loads(result.split("value ", 1)[1])


def cmd_kodisettings(action="apply"):
    """The setup wizard's Kodi settings, without its logins (kodyfin.kodisettings)."""
    if action not in ("apply", "show", "restore"):
        sys.exit("kodisettings takes show or restore, or nothing")
    kodisettings = kodisettings_module()
    saved = REPO / "build" / "kodisettings-{}.json".format(TARGET.label)
    if action == "restore":
        if not saved.exists():
            sys.exit(f"nothing to put back: {saved} is missing")
        before = json.loads(saved.read_text(encoding="utf-8"))
        for key, value in before["kodi"].items():
            if value is not None:
                rpc("Settings.SetSettingValue", {"setting": key, "value": value})
                print("put back", key, json.dumps(value))
        for addon_id, values in before["addons"].items():
            for key, value in values.items():
                print(bridge("setting", addon_id, key, value))
        if before.get("versioncheck") is not None:
            rpc("Addons.SetAddonEnabled", {"addonid": kodisettings.VERSIONCHECK, "enabled": before["versioncheck"]})
            print("versioncheck enabled:", before["versioncheck"])
        saved.unlink()
        return
    wanted = wanted_settings(kodisettings)
    addons = installed_addons()
    extra = [(addon_id, key, value) for addon_id, key, value in addon_settings(kodisettings) if addon_id in addons]
    current = {key: get_kodi_setting(key) for _, key, _ in wanted}
    if action == "show":
        for group, key, value in wanted:
            mark = "=" if current[key] == value else "*"
            print(f"{mark} {group:12} {key:40} {json.dumps(current[key])} -> {json.dumps(value)}")
        for addon_id, key, value in extra:
            now = bridge_value(bridge("getsetting", addon_id, key))
            print(f"{'=' if now == value else '*'} {addon_id:12} {key:40} {json.dumps(now)} -> {json.dumps(value)}")
        password = get_kodi_setting("services.webserverpassword") or ""
        print("web server password:", "strong" if kodisettings.strong(password) else "weak (python tools/dev.py password)")
        return
    if not saved.exists():
        saved.parent.mkdir(exist_ok=True)
        before = {"kodi": current, "addons": {},
                  "versioncheck": addons.get(kodisettings.VERSIONCHECK)}
        for addon_id, key, _ in extra:
            before["addons"].setdefault(addon_id, {})[key] = bridge_value(bridge("getsetting", addon_id, key))
        saved.write_text(json.dumps(before, indent=1, ensure_ascii=False), encoding="utf-8")
        print("what each was:", saved)
    print(bridge("font", kodisettings.SUBTITLE_FONT))
    for group, key, value in wanted:
        if group == "passthrough" and key == "audiooutput.ac3passthrough":
            device = passthrough_device(kodisettings)
            if device:
                rpc("Settings.SetSettingValue", {"setting": kodisettings.PASSTHROUGH_DEVICE, "value": device})
                print("set", kodisettings.PASSTHROUGH_DEVICE, json.dumps(device))
        try:
            rpc("Settings.SetSettingValue", {"setting": key, "value": value})
            print("set", key, json.dumps(value))
        except RuntimeError as error:
            print("not set", key, error)
    if addons.get(kodisettings.VERSIONCHECK):
        rpc("Addons.SetAddonEnabled", {"addonid": kodisettings.VERSIONCHECK, "enabled": False})
        print("versioncheck disabled")
    for addon_id, key, value in extra:
        print(bridge("setting", addon_id, key, value))


def cmd_password():
    """A strong web server password in Kodi and .env together, never printed: the wizard keeps a
    strong one, and the dev tools read it from .env.

    The TV: Kodi on Android could not start its web server again when the password changed while it
    ran (the server stayed off until Kodi started again), so the TV's Kodi is stopped, its settings
    file gets the password and Kodi starts. Its password goes to KODI_TV_HTTP_PASSWORD, so the PC's
    Kodi and the agents' worktrees keep theirs. The PC: changed over JSON-RPC, KODI_HTTP_PASSWORD."""
    from devenv import set_env_value
    kodisettings = kodisettings_module()
    env = read_env()
    key = password_key()
    if kodisettings.strong(http_password(env)):
        sys.exit("the password in .env for this target is already strong")
    new = kodisettings.new_password()
    old = env.get(key)
    original = None
    if isinstance(TARGET, Tv):
        TARGET.stop()  # a forced stop: Kodi saves no settings over the file on its way out
        original = TARGET.read_settings()
        settings = set_setting(original, "services.webserverauthentication", "true")
        TARGET.write_settings(set_setting(settings, "services.webserverpassword", new))
        TARGET.start()
    else:
        try:
            rpc("Settings.SetSettingValue", {"setting": "services.webserverpassword", "value": new}, timeout=10)
        except (RuntimeError, OSError) as error:
            print("the call did not answer (Kodi restarts its web server):", type(error).__name__)
    set_env_value(key, new)
    for _ in range(60):
        try:
            rpc("JSONRPC.Ping", timeout=3)
            print("Kodi takes the new password, now in .env as", key)
            return
        except Exception:
            time.sleep(1.5)
    set_env_value(key, old or "")
    if original is not None:
        TARGET.stop()
        TARGET.write_settings(original)
        TARGET.start()
    sys.exit("Kodi did not answer with the new password: Kodi and .env keep the old one")


def cmd_dryrun(action=""):
    """kodyfin.dryrun on Kodi's Home window, through the dev bridge: the plugin's rate, Mi lista and
    Marcar como vista actions and the service's watched mark log what they would send instead of
    sending it."""
    if action == "on":
        print(bridge("property", "kodyfin.dryrun", "1"))
    elif action == "off":
        print(bridge("property", "kodyfin.dryrun"))
    value = rpc("XBMC.GetInfoLabels", {"labels": ["Window(Home).Property(kodyfin.dryrun)"]})
    print("dry run:", "on" if list(value.values())[0] == "1" else "off")


def cmd_trakt():
    """The Trakt app's Client ID from .env into the plugin's setting, as Ajustes' ID de la app would
    keep it (the bridge logs the setting's name, never its value). Connecting the account stays a
    step on screen: Ajustes › Cuentas › Conectar Trakt."""
    client_id = read_env().get("TRAKT_CLIENT_ID", "").strip()
    if not client_id:
        sys.exit("TRAKT_CLIENT_ID is empty in .env (docs/trakt.md says where to find it)")
    print(bridge("setting", PLUGIN, "trakt_client_id", client_id))


def cmd_gemini(model=""):
    """Gemini's key from .env into the plugin's setting (the bridge logs the setting's name, never its
    value), and the model when one is named; the service's daily pass notices the new key within a
    minute (kodyfin.ai, service.kodyfin's aipass)."""
    key = read_env().get("GEMINI_API_KEY", "").strip()
    if not key:
        sys.exit("GEMINI_API_KEY is empty in .env (aistudio.google.com gives one)")
    print(bridge("setting", PLUGIN, "gemini_key", key))
    if model:
        print(bridge("setting", PLUGIN, "gemini_model", "" if model == "default" else model))


# Inicio's Aplicaciones on the computer (cmd_apps): the companion's file as it writes it (version 1) and
# banners drawn here in the boards' manner (L25), the apps' names in Inter over their colours: never a
# logo. RTVE Play is the app `install` brings; the Play Store stays out, so its tile is the skin's own.
DEV_APPS = [
    ("com.netflix.ninja", "Netflix", "banner", ("#e50914", "#3a0407"), "NETFLIX"),
    ("com.google.android.youtube.tv", "YouTube", "banner", ("#2c2c2c", "#0f0f0f"), "YouTube"),
    ("com.amazon.amazonvideo.livingroom", "Prime Video", "banner", ("#1d8fe1", "#062b4f"), "Prime Video"),
    ("com.disney.disneyplus", "Disney+", "banner", ("#13246b", "#070d2a"), "Disney+"),
    ("com.atresmedia.atresplayertv", "atresplayer", "icon", ("#f39200", "#b35f00"), "A"),
    ("com.yablio.sendfilestotv", "Send Files to TV", "icon", ("#2f80ed", "#1b4f9c"), "S"),
    # Listed with a banner the TV could not give: its tile is its name alone
    ("es.plus.movistar.tv", "Movistar Plus+", "missing", ("#0b6cd5", "#032a5c"), "M+"),
]
DEV_FOLDER_NAME = "devapps"  # kodyfin.apps.DEV_FOLDER
DEV_NEW_APP = ("com.rtve.androidtv", "RTVE Play", "banner", ("#f2662b", "#4a1408"), "RTVE Play")
# Seguir viendo's cards of the other services, as the companion writes its continue[] (version 2: its words in
# the TV's language, a whole percentage, the last activity in ms): invented titles, each dated so many minutes
# ago, its picture drawn here with its title on it as an app's carries it (colours), or None for an address
# Kodi cannot open (Android's content://: the card shows its tone and title). The last five never show: Mi
# lista's watchlist, Jellyfin's own apps (the official one, Wholphin), YouTube (no service of Mis servicios)
# and Disney+ (switched off there).
DEV_CARDS = [
    # (source, package, kind, title, episode, label, progress, minutes ago, colours)
    ("netflix", "com.netflix.ninja", "continue", "Sombras de Triana", "T1 E3 · La saeta", "Quedan 38 min", 24, 25,
     ("#2b1636", "#c4573f")),
    ("netflix", "com.netflix.ninja", "continue", "El último verano", "", "Quedan 1 h 5 min", 41, 60 * 26,
     ("#f2a65e", "#1d5f7a")),
    ("com.atresmedia.atresplayertv", "com.atresmedia.atresplayertv", "next", "Código Atlas", "T2 E8 · Frecuencia",
     "Siguiente", 0, 60 * 24 * 3, None),
    ("primevideo", "com.amazon.amazonvideo.livingroom", "continue", "Marea viva", "T1 E2", "Quedan 21 min", 55,
     60 * 24 * 9, ("#1b7fc9", "#0a2238")),
    ("netflix", "com.netflix.ninja", "watchlist", "Doce lunas", "", "", 0, 5, ("#4b2a7a", "#120a24")),
    ("jellyfin", "org.jellyfin.androidtv", "continue", "Orilla norte", "T2 E5", "Quedan 17 min", 60, 10,
     ("#203a4c", "#0b1520")),
    ("com.github.damontecres.wholphin", "com.github.damontecres.wholphin", "continue", "Cierzo", "", "Quedan 20 min",
     70, 15, ("#405a40", "#101810")),
    ("youtube", "com.google.android.youtube.tv", "continue", "Pan de masa madre en casa", "", "Quedan 8 min", 50, 30,
     ("#6a4a2a", "#1a120a")),
    ("disneyplus", "com.disney.disneyplus", "continue", "Los años dorados", "T1 E1", "Quedan 30 min", 30, 40,
     ("#13246b", "#070d2a")),
]
DEV_DUP_MINUTES = 5  # the --dup card: the most recent of all, so it would lead the row if Jellyfin's did not win


def dev_apps_folder():
    if not isinstance(TARGET, Pc):
        sys.exit("apps works on the computer only (--pc): on the TV the companion writes its own files")
    return TARGET.home / "userdata" / "addon_data" / PLUGIN / DEV_FOLDER_NAME


def draw_banner(path, kind, colours, text):
    """352x198 as the companion's: a banner fills it; an icon is letterboxed, a rounded square."""
    from PIL import Image, ImageDraw, ImageFont
    fonts = REPO / "addons" / "skin.kodyfin.tv" / "fonts"
    w, h = 352, 198

    def gradient(size, top, bottom):
        a, b = [tuple(int(c[i:i + 2], 16) for i in (1, 3, 5)) for c in (top, bottom)]
        image = Image.new("RGB", size)
        for y in range(size[1]):
            mix = y / max(1, size[1] - 1)
            ImageDraw.Draw(image).line([(0, y), (size[0], y)], fill=tuple(round(a[k] + (b[k] - a[k]) * mix) for k in range(3)))
        return image
    if kind == "banner":
        image = gradient((w, h), *colours).convert("RGBA")
        size = 46 if len(text) <= 8 else 38
        font = ImageFont.truetype(str(fonts / "Inter-Bold.ttf"), size)
        draw = ImageDraw.Draw(image)
        box = draw.textbbox((0, 0), text, font=font)
        draw.text(((w - box[2] - box[0]) / 2, (h - box[3] - box[1]) / 2), text, font=font, fill=(255, 255, 255))
    else:
        image = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        square = gradient((h, h), *colours).convert("RGBA")
        mask = Image.new("L", (h, h), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, h - 1, h - 1], radius=40, fill=255)
        square.putalpha(mask)
        font = ImageFont.truetype(str(fonts / "Inter-Bold.ttf"), 110)
        draw = ImageDraw.Draw(square)
        box = draw.textbbox((0, 0), text, font=font)
        draw.text(((h - box[2] - box[0]) / 2, (h - box[3] - box[1]) / 2), text, font=font, fill=(255, 255, 255))
        image.alpha_composite(square, ((w - h) // 2, 0))
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path)


def draw_card(path, colours, title):
    """A service's picture for a card of Seguir viendo, 480x270 (the row's card size, as Kodyfin asks the
    server for its own): a gradient with a glow, and the title at the bottom left in the display font, as
    the boards draw the apps' pictures (L17)."""
    from PIL import Image, ImageDraw, ImageFilter, ImageFont
    w, h = 480, 270
    top, bottom = [tuple(int(c[i:i + 2], 16) for i in (1, 3, 5)) for c in colours]
    image = Image.new("RGB", (w, h))
    draw = ImageDraw.Draw(image)
    for y in range(h):
        mix = y / (h - 1)
        draw.line([(0, y), (w, y)], fill=tuple(round(top[k] + (bottom[k] - top[k]) * mix) for k in range(3)))
    glow = Image.new("L", (w, h), 0)
    ImageDraw.Draw(glow).ellipse([w * 0.55, h * 0.12, w * 0.85, h * 0.62], fill=120)
    image = Image.composite(Image.new("RGB", (w, h), (255, 236, 200)), image, glow.filter(ImageFilter.GaussianBlur(28)))
    font = ImageFont.truetype(str(REPO / "addons" / "skin.kodyfin.tv" / "fonts" / "Archivo-ExpandedExtraBold.ttf"), 30)
    draw = ImageDraw.Draw(image)
    lines = [""]
    for word in title.upper().split():
        trial = (lines[-1] + " " + word).strip()
        if lines[-1] and draw.textlength(trial, font=font) > w - 48:
            lines.append(word)
        else:
            lines[-1] = trial
    for n, line in enumerate(reversed(lines)):
        draw.text((24, h - 30 - n * 34), line, font=font, fill=(255, 255, 255), anchor="ls")
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path)


def dev_cards(folder, dup_title=None):
    """The companion's continue[] for the stand-in (DEV_CARDS), dated from now, their pictures drawn in
    folder/cards; dup_title: one more on Netflix with this title (--dup)."""
    import unicodedata
    now = int(time.time() * 1000)
    entries = list(DEV_CARDS)
    if dup_title:
        entries.append(("netflix", "com.netflix.ninja", "continue", dup_title, "", "Quedan 12 min", 80, DEV_DUP_MINUTES,
                        ("#3a3a3a", "#101010")))
    cards = []
    for row, (source, package, kind, title, episode, label, progress, ago, colours) in enumerate(entries):
        plain = unicodedata.normalize("NFKD", title.lower()).encode("ascii", "ignore").decode("ascii")
        slug = re.sub(r"[^a-z0-9]+", "-", plain).strip("-") or "card"
        image = "content://{}.provider/art/{}".format(package, row)
        if colours:
            image = "cards/{}-{}.png".format(row, slug)
            draw_card(folder / image, colours, title)
        cards.append({"source": source, "package": package, "row": 100 + row, "kind": kind, "title": title,
                      "episode": episode, "label": label, "progress": progress, "image": image,
                      "last": now - ago * 60 * 1000})
    return cards


def write_dev_apps(folder, entries, last_app=None, banners=None, fresh=False, cards=None):
    """apps.json and its pictures as the companion writes them. banners: a folder of <package>.png
    pictures to use instead of the drawn ones (real-looking ones for captures, kept outside the repo:
    the TV's come from the apps themselves); fresh: draw or copy every picture again; cards: its
    continue[] (dev_cards), else the file's own, kept."""
    apps = []
    for package, label, kind, colours, text in entries:
        image = "banners/{}.png".format(package)
        target = folder / image
        if kind == "missing":
            target.unlink(missing_ok=True)
            apps.append({"package": package, "label": label, "image": image, "kind": "banner"})
            continue
        own = Path(banners) / "{}.png".format(package) if banners else None
        if own is not None and own.is_file():
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(own, target)
        elif fresh or not target.exists():
            draw_banner(target, kind, colours, text)
        apps.append({"package": package, "label": label, "image": image, "kind": kind})
    if cards is None:  # the cards the file has: an install, an uninstall or the last app changes none
        try:
            cards = json.loads((folder / "apps.json").read_text(encoding="utf-8")).get("continue") or []
        except (OSError, ValueError):
            cards = []
    data = {"version": 2, "written": int(time.time() * 1000), "listings": True, "apps": apps, "continue": cards,
            "youtube": None, "system": {}, "last_app": last_app}
    (folder / "apps.json").write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")


def continue_first_title():
    """The title of Seguir viendo's first card of Kodyfin's own on Inicio (--dup), or None."""
    labels = ["Container(5000).ListItemAbsolute({}).{}".format(n, field) for n in range(8)
              for field in ("Label", "Property(kind)")]
    values = rpc("XBMC.GetInfoLabels", {"labels": labels})
    for n in range(8):
        title = values.get("Container(5000).ListItemAbsolute({}).Label".format(n)) or ""
        if title and values.get("Container(5000).ListItemAbsolute({}).Property(kind)".format(n)) != "service":
            return title
    return None


def read_dev_apps(folder):
    try:
        data = json.loads((folder / "apps.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return [], None
    known = {entry[0]: entry for entry in DEV_APPS + [DEV_NEW_APP]}
    entries = [known.get(app["package"]) or (app["package"], app["label"], app["kind"], ("#333333", "#111111"), "?")
               for app in data.get("apps") or []]
    return entries, data.get("last_app")


def cmd_apps(action="fake", *args):
    """The companion's files stood in for on the computer (kodyfin.apps.DEV_FOLDER): the service reads them
    as the TV's would be, and hears Other.updated as the companion says it. fake --banners <folder> takes
    <package>.png pictures from a folder outside the repo (never commit apps' logos: the TV's come from
    the apps), else draws stand-ins."""
    args = list(args)
    banners = None
    nocards, dup = "--nocards" in args, "--dup" in args
    args = [arg for arg in args if arg not in ("--nocards", "--dup")]
    if "--banners" in args:
        at = args.index("--banners")
        banners = args[at + 1] if at + 1 < len(args) else sys.exit("--banners needs a folder")
        del args[at:at + 2]
    package = args[0] if args else ""
    folder = dev_apps_folder()
    entries, last_app = read_dev_apps(folder)
    if action == "fake":
        dup_title = continue_first_title() if dup else None
        if dup and not dup_title:
            sys.exit("--dup: Seguir viendo shows no card of Kodyfin's on Inicio (open Inicio first)")
        shutil.rmtree(folder / "cards", ignore_errors=True)
        write_dev_apps(folder, DEV_APPS, banners=banners, fresh=True,
                       cards=[] if nocards else dev_cards(folder, dup_title))
    elif action == "install":
        write_dev_apps(folder, [e for e in entries if e[0] != DEV_NEW_APP[0]] + [DEV_NEW_APP], last_app, banners)
    elif action == "uninstall":
        write_dev_apps(folder, [e for e in entries if e[0] != package], last_app)
    elif action == "last":
        write_dev_apps(folder, entries, package or None)
    elif action == "clear":
        shutil.rmtree(folder, ignore_errors=True)
        (folder.parent / "approw.json").unlink(missing_ok=True)
        print(bridge("property", "kodyfin.apps", "{:.3f}".format(time.time())))
        print("the stand-in and the row's file are gone")
        return
    elif action != "show":
        sys.exit("apps: fake, install, uninstall <package>, last <package>, clear or show")
    if action in ("fake", "install"):
        # Kodi keeps a picture it has cached under the same path for a day before it looks at the file
        # again: drop the stand-in's, so new banners show at once
        cached = rpc("Textures.GetTextures", {"properties": ["url"], "filter": {
            "field": "url", "operator": "contains", "value": DEV_FOLDER_NAME}}).get("textures") or []
        for texture in cached:
            rpc("Textures.RemoveTexture", {"textureid": texture["textureid"]})
        if cached:
            print("{} cached pictures of the stand-in dropped".format(len(cached)))
    if action != "show":
        rpc("JSONRPC.NotifyAll", {"sender": "kodyfin.home", "message": "updated"})
        print("the stand-in written ({} apps); the service told".format(len(read_dev_apps(folder)[0])))
        time.sleep(1.5)
    try:
        state = json.loads((folder.parent / "approw.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        print("no row yet")
        return
    print("row:", " ".join("{}{}{}".format(p.rsplit(".", 1)[-1], "*" if p in state["new"] else "",
                                        "<" if p == state["last"] else "") for p in state["order"]))
    print("(* new, < last opened); source:", state["source"], "; companion:", state["companion"])
    try:
        cards = json.loads((folder / "apps.json").read_text(encoding="utf-8")).get("continue") or []
    except (OSError, ValueError):
        cards = []
    if cards:
        print("{} cards of other services for Seguir viendo: they show with Netflix, Prime Video and atresplayer "
              "on in Mis servicios".format(len(cards)))


def cmd_weather(*city):
    """The weather's city, as Ajustes' El tiempo keeps it: a city by hand (looked up by the service,
    which asks at once), so the PC's captures, logs and reports never hold the network's place; network
    goes back to the network's. Then what Window(Home) holds of the weather, the city only when typed."""
    name = " ".join(city).strip()
    if name:
        # A space for none: an empty argument may not reach the bridge (kodyfin.weather strips both)
        print(bridge("setting", PLUGIN, "weather_city", " " if name == "network" else name))
        print(bridge("setting", PLUGIN, "weather_place", " "))
        print(bridge("async", "NotifyAll(service.kodyfin,weather)"))
        time.sleep(4)  # a geocoding and a forecast, one after the other
    labels =["Window(Home).Property(kodyfin.weather.{})".format(part) for part in
              ("temp", "badge", "icon", "condition", "min", "max", "hours", "stamp", "city")]
    values = rpc("XBMC.GetInfoLabels", {"labels": labels})
    for label in labels:
        part = label.split("kodyfin.weather.", 1)[1].rstrip(")")
        value = values.get(label, "")
        if part == "city" and not (name and name != "network"):
            value = "(not shown: the network's place)" if value else ""
        print(f"{part:10} {value}")


def cmd_rpc(method, params="{}"):
    print(json.dumps(rpc(method, json.loads(params)), indent=2, ensure_ascii=False))


def cmd_front():
    TARGET.start()
    print("Kodi in front")


def cmd_restart():
    if isinstance(TARGET, Tv):
        TARGET.quit()  # so Kodi saves what JSON-RPC set (kodisettings): a forced stop alone loses it
    else:
        TARGET.stop()  # taskkill without /F: Kodi closes and saves
    TARGET.start()
    print("Kodi restarted")


COMMANDS = {
    "setup": cmd_setup, "status": cmd_status, "push": cmd_push, "reload": cmd_reload, "shot": cmd_shot,
    "log": cmd_log, "skin": cmd_skin, "estuary": cmd_estuary, "login": cmd_login, "rpc": cmd_rpc,
    "front": cmd_front, "restart": cmd_restart, "screensaver": cmd_screensaver, "subtitles": cmd_subtitles,
    "jellycon": cmd_jellycon, "kodisettings": cmd_kodisettings, "password": cmd_password, "dryrun": cmd_dryrun,
    "trakt": cmd_trakt, "opensubtitles": cmd_opensubtitles, "gemini": cmd_gemini, "apps": cmd_apps,
    "weather": cmd_weather,
}


def main():
    global TARGET
    args = sys.argv[1:]
    pc = "--pc" in args
    args = [a for a in args if a != "--pc"]
    if not args or args[0] not in COMMANDS:
        print(__doc__)
        sys.exit(1)
    TARGET = Pc() if pc else Tv()
    COMMANDS[args[0]](*args[1:])


if __name__ == "__main__":
    main()
