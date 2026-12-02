"""kodyfin dev bridge, run by tools/dev.py through JSON-RPC (Addons.ExecuteAddon).

Development TV only, never published. adb cannot create files in Kodi's own
folder on Android 14, but it can write to shared storage, and Kodi can read
it. So the computer stages an add-on in /sdcard/kodyfin-dev/addons/<id> and
asks this script to copy it into place.

Commands (the params of Addons.ExecuteAddon):
  [id=<request>] install <addon_id>   replace the add-on with the staged copy,
                                      register it, enable it (only ids
                                      containing "kodyfin")
  [id=<request>] register <addon_id>  register and enable an add-on the computer
                                      already copied into place (desktop Kodi)
  [id=<request>] setting <addon_id> <key> <value>   set a setting of a
                                      kodyfin add-on (dev login), or one the setup
                                      wizard sets of JellyCon's or YouTube's
  [id=<request>] getsetting <addon_id> <key>   read one of the latter
  [id=<request>] secret-settings <addon_id>   set the settings the computer
                                      staged in a one-shot JSON file (values
                                      that must not reach the log as arguments)
  [id=<request>] subtitle-file <special://temp/...>   add a subtitle file to
                                      what plays, as a finished subtitle
                                      download does (a test stand-in)
  [id=<request>] progress-bg <seconds>   show a background task's card (Kodi's extended
                                      progress bar) for that long, as an add-on download does
  [id=<request>] font <file>          copy one of the TV skin's fonts to Kodi's fonts
                                      folder (special://home/media/Fonts/), where Kodi
                                      takes subtitle fonts from
  [id=<request>] property <key> [<value>]   set (or with no value clear) a Home window
                                      property of kodyfin's or JellyCon's, whatever commas
                                      the value holds (a test stand-in for what plays)
  [id=<request>] builtin <command>    run a Kodi built-in, e.g. ReloadSkin()
  [id=<request>] async <command>      start a built-in without waiting, e.g. one
                                      that opens a dialog the computer answers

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
import xbmcaddon
import xbmcgui
import xbmcvfs

STAGING = "/sdcard/kodyfin-dev/addons"
SAFE_ID = re.compile(r"^[a-z0-9._-]*kodyfin[a-z0-9._-]*$")
# Another add-on the bridge may install and register, only as an official release copied
# unmodified: JellyCon pinned to 1.0.2 by the user's choice (1 December 2026). Its 1.1.0 asks
# getCondVisibility every 100 ms for ever (InfoDialogMonitor), which keeps Kodi's main loop
# asleep at its door on the TV (CLAUDE.md, Performance).
PINNED = {"plugin.video.jellycon"}


def log(message, level=xbmc.LOGINFO):
    xbmc.log(f"kodyfin-devbridge: {message}", level)


def rpc(method, **params):
    request = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params}
    return json.loads(xbmc.executeJSONRPC(json.dumps(request)))


def check_id(addon_id, pinned=False):
    if not SAFE_ID.match(addon_id) and not (pinned and addon_id in PINNED):
        raise ValueError(f"refusing {addon_id!r}: only kodyfin add-ons")


def install(addon_id):
    check_id(addon_id, pinned=True)
    source = os.path.join(STAGING, addon_id)
    if not os.path.isfile(os.path.join(source, "addon.xml")):
        raise ValueError(f"nothing staged at {source}")
    target = xbmcvfs.translatePath(f"special://home/addons/{addon_id}")
    shutil.rmtree(target, ignore_errors=True)
    shutil.copytree(source, target)
    return "installed, " + register(addon_id)


def register(addon_id):
    check_id(addon_id, pinned=True)
    xbmc.executebuiltin("UpdateLocalAddons", True)
    result = rpc("Addons.SetAddonEnabled", addonid=addon_id, enabled=True)
    return f"registered {addon_id} (enable: {result.get('result', result.get('error'))})"


# Settings of other add-ons that the setup wizard manages (spec: JellyCon integration;
# kodyfin.kodisettings). Nothing else outside kodyfin may be changed from the computer.
WIZARD_SETTINGS = {
    "plugin.video.jellycon": {
        "background_interval", "random_movie_refresh_interval", "new_content_check_interval",
        "cacheImagesOnScreenSaver", "override_contextmenu", "promptPlayNextEpisodePercentage",
        "intro_skipper_action", "credit_skipper_action", "recap_skipper_action",
        "commercial_skipper_action", "preview_skipper_action", "websocket_enabled",
    },
    "plugin.video.youtube": {"kodion.setup_wizard", "kodion.setup_wizard.forced_runs"},
}


# Game cores' options a TV session may try and put back (tools/tvnight.py games n64); none is a secret
CORE_SETTINGS = {
    "game.libretro.mupen64plus-nx": {"mupen64plus-cpucore", "mupen64plus-rsp-plugin", "mupen64plus-rdp-plugin",
                                     "mupen64plus-ThreadedRenderer", "mupen64plus-EnableCopyColorFromRDRAM"},
    "game.libretro.parallel_n64": {"parallel-n64-cpucore", "parallel-n64-rspplugin", "parallel-n64-gfxplugin"},
}


def known_setting(addon_id, key):
    return key in WIZARD_SETTINGS.get(addon_id, ()) or key in CORE_SETTINGS.get(addon_id, ())


def setting(addon_id, key, value):
    if not known_setting(addon_id, key):
        check_id(addon_id)
    xbmcaddon.Addon(addon_id).setSetting(key, value)
    return f"set {addon_id} {key}"


def get_setting(addon_id, key):
    """One of the settings above, read (none is a secret): tools/dev.py kodisettings keeps what
    they were, to put them back."""
    if not known_setting(addon_id, key):
        raise ValueError(f"refusing {addon_id} {key!r}: only the setup wizard's settings and the cores' tried ones")
    return f"value {json.dumps(xbmcaddon.Addon(addon_id).getSetting(key))}"


def remove(addon_id, name):
    """A leftover file in a Kodyfin add-on's own data folder (special://profile/addon_data/<id>/<name>),
    removed by Kodi, which owns it: on the TV, adb may not delete there. Only a plain file name in that
    folder, never a folder, a link or a path outside it."""
    check_id(addon_id)
    if not name or name != os.path.basename(name) or name.startswith("."):
        raise ValueError(f"refusing {name!r}: a plain file name only")
    path = os.path.join(xbmcvfs.translatePath(f"special://profile/addon_data/{addon_id}/"), name)
    if os.path.islink(path) or not os.path.isfile(path):
        return f"none {addon_id} {name}"
    os.remove(path)
    return f"removed {addon_id} {name}"


def remove_saves(folder):
    """One game's saves (special://profile/games/<folder>/: Kodi's savestates and the core's memory),
    removed by Kodi, which owns them: on the TV, adb may not delete there. Only a plain folder name there."""
    import shutil
    if not folder or folder != os.path.basename(folder) or folder.startswith("."):
        raise ValueError(f"refusing {folder!r}: a plain folder name only")
    path = os.path.join(xbmcvfs.translatePath("special://profile/games/"), folder)
    if os.path.islink(path) or not os.path.isdir(path):
        return f"none {folder}"
    shutil.rmtree(path)
    return f"removed saves {folder}"


# The games that are a core of their own (kodyfin.games.STANDALONE): the only add-ons the bridge uninstalls
UNINSTALLABLE = ("game.libretro.2048", "game.libretro.dinothawr", "game.libretro.mrboom", "game.libretro.nx")


def uninstall(addon_id):
    """One of UNINSTALLABLE gone for good: its folder, its downloaded packages and its data, then Kodi
    looks at its add-ons again (UpdateLocalAddons) and forgets it. The caller disables it first."""
    import glob
    import shutil
    if addon_id not in UNINSTALLABLE:
        raise ValueError(f"refusing {addon_id!r}: only the games that are cores of their own")
    gone = []
    for path in (xbmcvfs.translatePath("special://home/addons/" + addon_id),
                 xbmcvfs.translatePath("special://profile/addon_data/" + addon_id)):
        if os.path.isdir(path) and not os.path.islink(path):
            shutil.rmtree(path)
            gone.append(os.path.basename(os.path.dirname(path)))
    packages = xbmcvfs.translatePath("special://home/addons/packages/")
    for zipped in glob.glob(os.path.join(packages, glob.escape(addon_id) + "-*.zip")):
        os.remove(zipped)
        gone.append("package")
    xbmc.executebuiltin("UpdateLocalAddons")
    return f"uninstalled {addon_id}: {', '.join(gone) or 'nothing left'}"


# Settings whose values must not travel as arguments: Kodi logs a script's arguments at debug
# level (CPythonInvoker "adding args"), so the computer stages them in a one-shot JSON file
# ({key: value}), on the PC in Kodi's temp folder, on the TV in shared storage. The OpenSubtitles.com
# account (kodyfin.kodisettings.OPENSUBTITLES), which the setup wizard asks for, is written only so,
# and never read back (getsetting refuses it).
SECRET_SETTINGS = {"service.subtitles.opensubtitles-com": {"OSuser", "OSpass"}}
SECRET_FILES = ("special://temp/kodyfin-dev-settings.json", "/sdcard/kodyfin-dev/settings.json")


def secret_settings(addon_id):
    """The staged file's settings for addon_id, then the file goes. Only the account above, keys
    the wizard manages (WIZARD_SETTINGS) or a kodyfin add-on's."""
    path = next((p for p in (xbmcvfs.translatePath(f) for f in SECRET_FILES) if os.path.isfile(p)), None)
    if path is None:
        raise ValueError("no staged settings file")
    try:
        with open(path, encoding="utf-8") as staged:
            values = json.load(staged)
    finally:
        try:
            os.remove(path)
        except OSError:  # the TV's shared storage: the computer removes it over adb
            pass
    if not isinstance(values, dict) or not values:
        raise ValueError("the staged settings file holds no settings")
    for key in values:
        if key not in SECRET_SETTINGS.get(addon_id, ()) and key not in WIZARD_SETTINGS.get(addon_id, ()):
            check_id(addon_id)
    addon = xbmcaddon.Addon(addon_id)
    for key, value in values.items():
        addon.setSetting(key, str(value))
    return f"set {addon_id} {', '.join(sorted(values))}"


FONTS = "special://home/media/Fonts/"
SKIN_FONTS = "special://home/addons/skin.kodyfin.tv/fonts/"


def font(name):
    """One of the TV skin's fonts, copied where Kodi takes subtitle fonts from (the setup wizard
    will do the same: kodyfin.kodisettings). Only a font file of that skin."""
    if not re.fullmatch(r"[A-Za-z0-9-]+\.ttf", name):
        raise ValueError(f"refusing {name!r}: a font file name only")
    source = xbmcvfs.translatePath(SKIN_FONTS + name)
    if not os.path.isfile(source):
        raise ValueError(f"the skin has no {name}")
    folder = xbmcvfs.translatePath(FONTS)
    os.makedirs(folder, exist_ok=True)
    shutil.copyfile(source, os.path.join(folder, name))
    return f"copied {name} to {FONTS}"


def subtitle_file(path):
    """Add a subtitle file to what plays, as Kodi's subtitle search does once a download is in
    (CGUIDialogSubtitles::SetSubtitles: the player adds it and picks it). Test files only, from
    Kodi's temp or profile folder."""
    if not path.startswith(("special://temp/", "special://profile/")) or ".." in path:
        raise ValueError(f"refusing {path!r}: special://temp/ or special://profile/ only")
    if not xbmc.Player().isPlayingVideo():
        raise ValueError("no video plays")
    xbmc.Player().setSubtitles(xbmcvfs.translatePath(path))
    return f"added the subtitle {path}"


PROPERTY_PREFIXES = ("kodyfin.", "plugin.video.jellycon-")


def home_property(key, value=None):
    if not key.startswith(PROPERTY_PREFIXES):
        raise ValueError(f"refusing {key!r}: kodyfin's or JellyCon's properties only")
    home = xbmcgui.Window(10000)
    if value is None:
        home.clearProperty(key)
        return f"cleared {key}"
    home.setProperty(key, value)
    return f"set {key}"


def run(command, rest):
    if command == "install" and len(rest) == 1:
        return install(rest[0])
    if command == "register" and len(rest) == 1:
        return register(rest[0])
    if command == "setting" and len(rest) == 3:
        return setting(*rest)
    if command == "getsetting" and len(rest) == 2:
        return get_setting(*rest)
    if command == "remove" and len(rest) == 2:
        return remove(*rest)
    if command == "remove-saves" and len(rest) == 1:
        return remove_saves(rest[0])
    if command == "uninstall" and len(rest) == 1:
        return uninstall(rest[0])
    if command == "secret-settings" and len(rest) == 1:
        return secret_settings(rest[0])
    if command == "subtitle-file" and len(rest) == 1:
        return subtitle_file(rest[0])
    if command == "progress-bg" and len(rest) == 1 and rest[0].isdigit():
        # A background task's card (Kodi's extended progress bar, DialogExtendedProgressBar.xml)
        # for a few seconds, as an add-on download shows it: a test stand-in
        progress = xbmcgui.DialogProgressBG()
        progress.create("Instalando OpenSubtitles.com", "Descargando el add-on")
        steps = int(rest[0]) * 4
        for step in range(steps):
            progress.update(int(100 * step / steps))
            xbmc.sleep(250)
        progress.close()
        return "showed a background task"
    if command == "font" and len(rest) == 1:
        return font(rest[0])
    if command == "property" and len(rest) in (1, 2):
        return home_property(*rest)
    if command == "builtin" and rest:
        builtin = " ".join(rest)
        xbmc.executebuiltin(builtin, True)
        return f"ran {builtin}"
    if command == "async" and rest:
        # For built-ins that open a dialog, which the computer then answers, and for any that
        # runs a Python add-on (Container.Refresh, Container.Update, RunPlugin): waiting for
        # those from this script deadlocks Kodi.
        builtin = " ".join(rest)
        xbmc.executebuiltin(builtin)
        return f"started {builtin}"
    # Never echo the arguments: a setting may carry a token.
    raise ValueError(f"unknown command {command!r} with {len(rest)} arguments")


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
