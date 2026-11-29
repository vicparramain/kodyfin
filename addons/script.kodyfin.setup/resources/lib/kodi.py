"""Kodi's side of the wizard: JSON-RPC, settings, add-ons, paths."""

import json
import os
import time

import xbmc
import xbmcaddon
import xbmcvfs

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
    return xbmc.getCondVisibility("System.HasAddon({})".format(addon_id))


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
    return xbmc.getCondVisibility("System.Platform.Android")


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


def install(addon_id, monitor, confirm=True, timeout=300):
    """Install an add-on from the repositories, as Kodi's InstallAddon does. Kodi asks first; the
    wizard, which the user started for this, says Yes itself when confirm (the dialog stays for
    the user should the click be lost). True once Kodi has it."""
    if installed(addon_id):
        return True
    xbmc.executebuiltin("InstallAddon({})".format(addon_id))
    deadline = time.monotonic() + timeout
    clicked = False
    while time.monotonic() < deadline and not monitor.abortRequested():
        if installed(addon_id):
            return True
        if confirm and not clicked and xbmc.getCondVisibility("Window.IsActive(yesnodialog)"):
            monitor.waitForAbort(0.4)  # Kodi has the dialog's buttons ready
            xbmc.executebuiltin("SendClick({},11)".format(YES_NO))
            clicked = True
        monitor.waitForAbort(0.3)
    return installed(addon_id)
