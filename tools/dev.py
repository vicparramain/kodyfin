"""Dev loop on the TV: push add-ons, reload, capture the screen, read the log.

Usage: python tools/dev.py <command> [args]

  status                  adb link, Kodi version, JSON-RPC, current skin and window
  push <addon_id>...      stage add-ons on the TV and install them through the dev bridge
  reload                  reload the skin
  shot [name]             capture the screen to captures/<time>-<name>.png
  log [lines] [filter]    tail kodi.log, optionally only lines containing filter
  skin <addon_id>         make a skin the active one
  estuary                 way back: switch to Estuary through JSON-RPC
  estuary --offline       way back when JSON-RPC is dead: stop Kodi, edit its
                          settings file over adb, start Kodi again
  rpc <method> [json]     call any Kodi JSON-RPC method
  front                   bring Kodi to the front of the TV (it takes over the screen)
  restart                 stop and start Kodi

Kodi must be the app in front: Android 14 freezes it in the background, and
then its JSON-RPC accepts connections but never answers.

Why the detour for push: on Android 14 adb can read Kodi's folder and rewrite
files that already exist, but cannot create files there. Kodi can read shared
storage, so add-ons are staged in /sdcard/kodyfin-dev/addons and the dev
bridge (tools/devbridge) copies them into place. It runs through JSON-RPC, so
Kodi's "Allow remote control via HTTP" must be on (credentials in .env).

The adb address comes from TV_ADB_ADDRESS in .env; adb is looked up on PATH,
then in %LOCALAPPDATA%\\Android\\platform-tools.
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

from devenv import REPO, read_env

KODI_PACKAGE = "org.xbmc.kodi"
KODI_HOME = "/sdcard/Android/data/org.xbmc.kodi/files/.kodi"
KODI_LOG = f"{KODI_HOME}/temp/kodi.log"
GUISETTINGS = f"{KODI_HOME}/userdata/guisettings.xml"
STAGING = "/sdcard/kodyfin-dev/addons"
BRIDGE = "script.kodyfin.devbridge"
ADDON_DIRS = [REPO / "addons", REPO / "tools" / "devbridge"]
CAPTURES = REPO / "captures"


# ----- adb -------------------------------------------------------------------

def adb_path():
    found = shutil.which("adb")
    if found:
        return found
    local = Path(os.environ.get("LOCALAPPDATA", "")) / "Android" / "platform-tools" / "adb.exe"
    if local.exists():
        return str(local)
    sys.exit("adb not found: unzip Android platform-tools into %LOCALAPPDATA%\\Android")


def tv_address():
    address = read_env().get("TV_ADB_ADDRESS", "")
    if not address:
        sys.exit("TV_ADB_ADDRESS is empty in .env")
    return address


def adb(*args, binary=False):
    """Run adb against the TV and return its output (bytes if binary).

    Connects first when the TV is not attached, as after a reboot of either side.
    """
    address = tv_address()
    command = [adb_path(), "-s", address, *args]

    def run():
        return subprocess.run(command, capture_output=True)

    result = run()
    if result.returncode != 0 and re.search(rb"not found|offline", result.stderr):
        subprocess.run([adb_path(), "connect", address], capture_output=True)
        result = run()
    if result.returncode != 0:
        sys.exit(f"adb {' '.join(args)} failed: {result.stderr.decode('utf-8', 'replace').strip()}")
    return result.stdout if binary else result.stdout.decode("utf-8", "replace")


def shell(command):
    return adb("shell", command)


# ----- Kodi JSON-RPC ---------------------------------------------------------

def foreground_package():
    out = shell("dumpsys activity activities | grep topResumedActivity")
    match = re.search(r"u0 ([\w.]+)/", out)
    return match.group(1) if match else "?"


def rpc(method, params=None, timeout=30):
    env = read_env()
    host = tv_address().split(":")[0]
    url = f"http://{host}:{env.get('KODI_HTTP_PORT') or '8080'}/jsonrpc"
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}}).encode("utf-8")
    credentials = f"{env.get('KODI_HTTP_USER', 'kodi')}:{env.get('KODI_HTTP_PASSWORD', '')}".encode("utf-8")
    request = urllib.request.Request(url, data=body, headers={
        "Content-Type": "application/json",
        "Authorization": "Basic " + base64.b64encode(credentials).decode("ascii"),
    })
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            reply = json.loads(response.read())
    except (TimeoutError, OSError) as error:
        front = foreground_package()
        if front != KODI_PACKAGE:
            raise RuntimeError(f"Kodi is in the background ({front} is in front) and Android freezes it there. "
                               "Run: python tools/dev.py front") from error
        raise
    if "error" in reply:
        raise RuntimeError(f"{method}: {reply['error']}")
    return reply.get("result")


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
                raise RuntimeError(f"dev bridge {' '.join(args)}: {result}")
            return result
        time.sleep(0.5)
    raise RuntimeError(f"the dev bridge did not answer within {timeout} s (python tools/dev.py log 50)")


# ----- commands --------------------------------------------------------------

def log_lines(count=40, contains=None):
    lines = shell(f"tail -n {int(count) * (20 if contains else 1)} {KODI_LOG}").splitlines()
    if contains:
        lines = [line for line in lines if contains.lower() in line.lower()][-int(count):]
    return lines


def cmd_status():
    print("adb:", adb("get-state").strip(), "|", tv_address())
    version = re.search(r"versionName=(\S+)", shell(f"dumpsys package {KODI_PACKAGE}"))
    print("Kodi:", version.group(1) if version else "not installed", "| in front:", foreground_package())
    try:
        app = rpc("Application.GetProperties", {"properties": ["version", "name"]})
        skin = rpc("Settings.GetSettingValue", {"setting": "lookandfeel.skin"})["value"]
        labels = rpc("XBMC.GetInfoLabels", {"labels": ["System.CurrentWindow", "System.CurrentControl"]})
        print(f"JSON-RPC: ok ({app['name']} {app['version']['major']}.{app['version']['minor']})")
        print("Skin:", skin)
        print("Window:", labels["System.CurrentWindow"], "| focus:", labels["System.CurrentControl"])
        addons = rpc("Addons.GetAddons", {"properties": ["version", "enabled"]}).get("addons", [])
        ours = [a for a in addons if "kodyfin" in a["addonid"] or "jellycon" in a["addonid"]]
        for addon in ours:
            print(f"  {addon['addonid']} {addon['version']}{'' if addon['enabled'] else ' (disabled)'}")
    except Exception as error:
        print("JSON-RPC: not reachable:", error)


def find_addon(addon_id):
    for base in ADDON_DIRS:
        path = base / addon_id
        if (path / "addon.xml").exists():
            return path
    sys.exit(f"no add-on {addon_id} under addons/ or tools/devbridge/")


def cmd_push(*addon_ids):
    if not addon_ids:
        sys.exit("push needs at least one add-on id")
    for addon_id in addon_ids:
        source = find_addon(addon_id)
        clean = REPO / "build" / "stage" / addon_id
        shutil.rmtree(clean, ignore_errors=True)
        shutil.copytree(source, clean, ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
        shell(f"rm -rf {STAGING}/{addon_id} && mkdir -p {STAGING}")
        adb("push", str(clean), f"{STAGING}/{addon_id}")
        started = time.time()
        print(bridge("install", addon_id))
        if addon_id.startswith("skin."):
            print(bridge("builtin", "ReloadSkin()"))
        print(f"{addon_id}: done in {time.time() - started:.1f} s")


def cmd_reload():
    print(bridge("builtin", "ReloadSkin()"))


def cmd_shot(name="screen"):
    CAPTURES.mkdir(exist_ok=True)
    path = CAPTURES / f"{datetime.now():%Y%m%d-%H%M%S}-{re.sub(r'[^A-Za-z0-9_-]', '_', name)}.png"
    path.write_bytes(adb("exec-out", "screencap", "-p", binary=True))
    print(path)


def cmd_log(count="40", contains=None):
    for line in log_lines(count, contains):
        print(line)


def cmd_skin(addon_id):
    rpc("Settings.SetSettingValue", {"setting": "lookandfeel.skin", "value": addon_id})
    # Kodi may ask whether to keep the new skin and revert if nobody answers.
    # Click its Yes button (control 11 of the yes/no dialog, window 10100).
    for _ in range(20):
        time.sleep(0.5)
        visible = rpc("XBMC.GetInfoBooleans", {"booleans": ["Window.IsVisible(yesnodialog)"]})
        if visible.get("Window.IsVisible(yesnodialog)"):
            bridge("builtin", "SendClick(10100,11)")
            break
    print("skin:", rpc("Settings.GetSettingValue", {"setting": "lookandfeel.skin"})["value"])


def cmd_estuary(*flags):
    if "--offline" not in flags:
        try:
            cmd_skin("skin.estuary")
            return
        except Exception as error:
            print("JSON-RPC failed, editing the settings file instead:", error)
    shell(f"am force-stop {KODI_PACKAGE}")
    settings = adb("exec-out", f"cat {GUISETTINGS}", binary=True)
    fixed = re.sub(rb'(<setting id="lookandfeel.skin"[^>]*>)[^<]*(</setting>)', rb"\1skin.estuary\2", settings)
    if fixed == settings:
        print("settings already point at Estuary")
    else:
        # adb cannot create files in Kodi's folder, but it can rewrite this one in place.
        temp = "/sdcard/kodyfin-dev/guisettings.xml"
        local = REPO / "build" / "guisettings.xml"
        local.parent.mkdir(exist_ok=True)
        local.write_bytes(fixed)
        adb("push", str(local), temp)
        shell(f"cat {temp} > {GUISETTINGS} && rm {temp}")
        local.unlink()
        print("settings now point at Estuary")
    cmd_restart(stop=False)


def cmd_rpc(method, params="{}"):
    print(json.dumps(rpc(method, json.loads(params)), indent=2, ensure_ascii=False))


def cmd_restart(stop=True):
    if stop:
        shell(f"am force-stop {KODI_PACKAGE}")
    cmd_front()


def cmd_front():
    # Same intent as the launcher icon: brings a running Kodi to the front, or starts it.
    shell(f"monkey -p {KODI_PACKAGE} -c android.intent.category.LAUNCHER 1")
    print("Kodi in front")


COMMANDS = {
    "status": cmd_status, "push": cmd_push, "reload": cmd_reload, "shot": cmd_shot, "log": cmd_log,
    "skin": cmd_skin, "estuary": cmd_estuary, "rpc": cmd_rpc, "restart": cmd_restart, "front": cmd_front,
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        print(__doc__)
        sys.exit(1)
    COMMANDS[sys.argv[1]](*sys.argv[2:])


if __name__ == "__main__":
    main()
