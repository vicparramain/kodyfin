"""Kodi's side of the wizard: JSON-RPC, settings, add-ons, paths."""

import json
import os
import time

import xbmc
import xbmcaddon
import xbmcvfs

from . import nolock  # Kodi's conditions without the GUI lock: the install's wait looks three times a second

LOG = "kodyfin-setup: "
YES_NO = 10100  # Kodi's yes/no dialog (DialogConfirm.xml): 11 is Yes


def log(message, level=xbmc.LOGINFO):
    xbmc.log(LOG + message, level)


class RpcError(Exception):
    pass


def rpc(method, **params):
    request = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params}
    reply = json.loads(xbmc.executeJSONRPC(json.dumps(request)))
    if "error" in reply:
        raise RpcError("{}: {}".format(method, reply["error"].get("message", reply["error"])))
    return reply.get("result")


def setting(name, default=None):
    """One of Kodi's settings, or default when Kodi has none by that name or hides it."""
    try:
        return rpc("Settings.GetSettingValue", setting=name)["value"]
    except (RpcError, KeyError, TypeError):
        return default


def set_setting(name, value):
    """Set one of Kodi's settings; False when Kodi refuses (it hides the setting here, or the value
    is not one it lists). A value it already has counts as set."""
    try:
        return rpc("Settings.SetSettingValue", setting=name, value=value) is True or setting(name) == value
    except RpcError as error:
        log("{}: {}".format(name, error), xbmc.LOGWARNING)
        return False


def options(name, section, category):
    """The values Kodi lists for one of its list settings (Settings.GetSettings of its category)."""
    try:
        found = rpc("Settings.GetSettings", level="expert", filter={"section": section, "category": category})
    except RpcError as error:
        log("{}: {}".format(name, error), xbmc.LOGWARNING)
        return []
    for entry in (found or {}).get("settings", []):
        if entry.get("id") == name:
            return [option.get("value") for option in entry.get("options") or []]
    return []


def installed(addon_id):
    return nolock.holds("System.HasAddon({})".format(addon_id))


def addon(addon_id):
    """An installed add-on's settings, or None."""
    try:
        return xbmcaddon.Addon(addon_id)
    except RuntimeError:
        return None


def set_enabled(addon_id, enabled):
    try:
        rpc("Addons.SetAddonEnabled", addonid=addon_id, enabled=enabled)
        return True
    except RpcError as error:
        log("{}: {}".format(addon_id, error), xbmc.LOGWARNING)
        return False


def enabled(addon_id):
    try:
        return bool(rpc("Addons.GetAddonDetails", addonid=addon_id, properties=["enabled"])["addon"]["enabled"])
    except (RpcError, KeyError, TypeError):
        return False


def path(special):
    return xbmcvfs.translatePath(special)


def is_android():
    return nolock.holds("System.Platform.Android")


def ip_address():
    """The TV's address on the home network, as Kodi reads it."""
    address = xbmc.getIPAddress() or xbmc.getInfoLabel("Network.IPAddress")
    return "" if not address or address.startswith("127.") or address == "0.0.0.0" else address


def read_text(file_path):
    try:
        with open(file_path, encoding="utf-8") as stored:
            return stored.read()
    except OSError:
        return ""


def write_text(file_path, text):
    folder = os.path.dirname(file_path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = file_path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        stored.write(text)
    os.replace(temporary, file_path)


INSTALLED, REFUSED, UNAVAILABLE, FAILED = "installed", "refused", "unavailable", "failed"
ASKING = "Window.IsActive(yesnodialog)"
INSTALLING = "Window.IsActive(progressdialog) | Window.IsActive(extendedprogressdialog)"


def install(addon_id, monitor, confirm=True, timeout=300):
    """Install an add-on from the repositories, as Kodi's InstallAddon does
    (CAddonInstaller::InstallModal, 21 and 22): Kodi asks first, then installs with its progress
    dialog. The wizard, which the user started for this, says Yes itself when confirm (the
    question stays for the user should the click be lost).

    INSTALLED once Kodi has it; REFUSED when the question went away and nothing installed (No);
    UNAVAILABLE when Kodi asked nothing (no repository offers it, or Kodi cannot reach them);
    FAILED when the install ended without it."""
    if installed(addon_id):
        return INSTALLED
    xbmc.executebuiltin("InstallAddon({})".format(addon_id))
    started = time.monotonic()
    deadline = started + timeout
    asked = clicked = worked = False
    quiet_since = None
    while time.monotonic() < deadline and not monitor.abortRequested():
        present, asking, installing = nolock.each("System.HasAddon({})".format(addon_id), ASKING, INSTALLING)
        if present:
            return INSTALLED
        now = time.monotonic()
        if asking:
            asked, quiet_since = True, None
            if confirm and not clicked:
                monitor.waitForAbort(0.4)  # Kodi has the dialog's buttons ready
                xbmc.executebuiltin("SendClick({},11)".format(YES_NO))
                clicked = True
        elif installing:
            worked, quiet_since = True, None
        else:
            quiet_since = quiet_since or now
            if not asked and now - started > 12:
                log("{}: Kodi did not offer it".format(addon_id), xbmc.LOGWARNING)
                return UNAVAILABLE
            # Kodi registers the add-on as its progress closes: a moment's grace. Without a
            # progress seen, the install may still be starting after the wizard's own Yes: longer
            if worked and now - quiet_since > 3:
                log("{}: the install failed".format(addon_id), xbmc.LOGWARNING)
                return FAILED
            if asked and not worked and now - quiet_since > (20 if clicked else 3):
                log("{}: not installed (No)".format(addon_id), xbmc.LOGWARNING)
                return REFUSED
        monitor.waitForAbort(0.3)
    return INSTALLED if installed(addon_id) else FAILED
