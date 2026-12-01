"""Opens the setup wizard by itself on a device where it never finished (wizard.should_start): where
kodyfin has no login yet, or where the user began the setup and left it halfway, which then goes
on from the first step left. Right after it is installed (Kodi starts a service as it installs it)
or as Kodi starts. It only starts the wizard's script and ends: a service must never own a window,
as Kodi stops a service when it updates (CLAUDE.md)."""

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import lockfree, wizard

ADDON = xbmcaddon.Addon()
PLUGIN = "plugin.video.kodyfin"
# The windows it may open over: Home, the startup window, the add-on browser it was installed from
READY = "Window.IsActive(home) | Window.IsActive(startup) | Window.IsActive(addonbrowser) | Window.IsActive(addoninformation)"


def signed_in():
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
    except RuntimeError:
        return False
    return bool(plugin.getSetting("token") and plugin.getSetting("user_id"))


def ready():
    """A window it may open over, with no dialog up. Asked twice a second while Kodi starts on a new
    device: XBMC.GetInfoBooleans, which takes no GUI lock (kodyfin.lockfree), where getCondVisibility made
    Kodi's main loop sleep in every frame it waited."""
    conditions = (READY, "System.HasActiveModalDialog")
    where, dialog = lockfree.booleans_answer(conditions, xbmc.executeJSONRPC(lockfree.booleans_request(conditions)))
    return where and not dialog


def main():
    monitor = xbmc.Monitor()
    state = wizard.read_state(xbmcvfs.translatePath(ADDON.getAddonInfo("profile")))
    if not wizard.should_start(state, signed_in()):
        return
    # Kodi's own questions as it installs the dependencies (switch to Spanish? to this skin?) and
    # the install's progress go first; after two minutes it opens anyway, unless something plays
    waited = 0.0
    while not monitor.abortRequested() and waited < 120:
        if ready() and not xbmc.Player().isPlaying():
            break
        monitor.waitForAbort(0.5)
        waited += 0.5
    if monitor.waitForAbort(1.5) or xbmc.Player().isPlaying():
        return
    xbmc.log("kodyfin-setup: a new device: opening the wizard", xbmc.LOGINFO)
    xbmc.executebuiltin("RunScript(script.kodyfin.setup)")


main()
