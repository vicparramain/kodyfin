"""kodyfin dev bridge, run by tools/dev.py through JSON-RPC (Addons.ExecuteAddon).

Development TV only, never published. adb cannot create files in Kodi's own
folder on Android 14, but it can write to shared storage, and Kodi can read
it. So the computer stages an add-on in /sdcard/kodyfin-dev/addons/<id> and
asks this script to copy it into place.

Commands (the params of Addons.ExecuteAddon):
  [id=<request>] install <addon_id>   replace the add-on with the staged copy,
                                      register it, enable it (only ids
                                      containing "kodyfin")
  [id=<request>] builtin <command>    run a Kodi built-in, e.g. ReloadSkin()

Kodi returns from ExecuteAddon before the script ends, so each run ends with
one line in kodi.log, "kodyfin-devbridge: [<request>] ok: ..." or
"... FAILED: ...", which tools/dev.py waits for.
"""

import json
import os
import re
import shutil
import sys

import xbmc
import xbmcvfs

STAGING = "/sdcard/kodyfin-dev/addons"
SAFE_ID = re.compile(r"^[a-z0-9._-]*kodyfin[a-z0-9._-]*$")


def log(message, level=xbmc.LOGINFO):
    xbmc.log(f"kodyfin-devbridge: {message}", level)


def rpc(method, **params):
    request = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params}
    return json.loads(xbmc.executeJSONRPC(json.dumps(request)))


def install(addon_id):
    if not SAFE_ID.match(addon_id):
        raise ValueError(f"refusing to install {addon_id!r}: only kodyfin add-ons")
    source = os.path.join(STAGING, addon_id)
    if not os.path.isfile(os.path.join(source, "addon.xml")):
        raise ValueError(f"nothing staged at {source}")
    target = xbmcvfs.translatePath(f"special://home/addons/{addon_id}")
    shutil.rmtree(target, ignore_errors=True)
    shutil.copytree(source, target)
    xbmc.executebuiltin("UpdateLocalAddons", True)
    result = rpc("Addons.SetAddonEnabled", addonid=addon_id, enabled=True)
    return f"installed {addon_id} (enable: {result.get('result', result.get('error'))})"


def run(command, rest):
    if command == "install" and len(rest) == 1:
        return install(rest[0])
    if command == "builtin" and rest:
        builtin = " ".join(rest)
        xbmc.executebuiltin(builtin, True)
        return f"ran {builtin}"
    raise ValueError(f"unknown command {[command, *rest]!r}")


def main(args):
    request = ""
    if args and args[0].startswith("id="):
        request, args = args[0][3:], args[1:]
    tag = f"[{request}] "
    try:
        if not args:
            raise ValueError("no command given")
        log(tag + "ok: " + run(args[0], args[1:]))
    except Exception as error:  # every failure goes back to the computer through the log
        log(f"{tag}FAILED: {error}", xbmc.LOGERROR)


if __name__ == "__main__":
    main(sys.argv[1:])
