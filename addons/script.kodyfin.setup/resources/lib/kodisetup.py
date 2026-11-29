"""The wizard's Ajustes de Kodi step (mockup 91) and the phone as a remote: kodyfin.kodisettings
applied group by group on this device."""

import xbmc
import xbmcvfs

from kodyfin import kodisettings

from . import kodi

SKIN_FONTS = "special://home/addons/skin.kodyfin.tv/fonts/"
DONE, SKIPPED, FAILED = "done", "skipped", "failed"


def apply(settings):
    """Kodi's settings in order; how many Kodi took, and how many it refused."""
    taken = refused = 0
    for name, value in settings:
        if kodi.set_setting(name, value):
            taken += 1
        else:
            refused += 1
    return taken, refused


def subtitle_font():
    """The skin's Inter Medium where Kodi takes subtitle fonts from (Kodi 21 and 22)."""
    source = SKIN_FONTS + kodisettings.SUBTITLE_FONT
    target = kodisettings.FONTS_FOLDER + kodisettings.SUBTITLE_FONT
    if xbmcvfs.exists(target):
        return True
    xbmcvfs.mkdirs(kodisettings.FONTS_FOLDER)
    return bool(xbmcvfs.copy(source, target))


def memory_mb():
    return kodisettings.total_memory_mb(xbmc.getInfoLabel("System.Memory(total)"))


def passthrough():
    """Passthrough for the soundbar (Android only): Kodi's IEC packer when it lists it, else
    Android's; the formats the Streamer passes on, the others off. DONE, or SKIPPED when this
    device is not Android or offers no passthrough device."""
    if not kodi.is_android():
        return SKIPPED, 0
    if not kodi.set_setting("audiooutput.passthrough", True):
        return SKIPPED, 0
    device = kodisettings.passthrough_device(
        kodi.options(kodisettings.PASSTHROUGH_DEVICE, "system", "audio"), kodi.setting(kodisettings.PASSTHROUGH_DEVICE))
    if device:
        kodi.set_setting(kodisettings.PASSTHROUGH_DEVICE, device)
    # The formats show once the device can pass them: set each, the core fallback after DTS-HD
    taken, refused = apply(kodisettings.PASSTHROUGH[1:])
    kodi.log("passthrough: {} set, {} not offered here".format(taken, refused))
    return DONE, taken + 1


def addons():
    """Kodi's update notices off; JellyCon's own skips, prompts and background work off; YouTube's
    setup wizard off. Each only where the add-on is installed."""
    count = 0
    if kodi.installed(kodisettings.VERSIONCHECK) and kodi.enabled(kodisettings.VERSIONCHECK):
        count += kodi.set_enabled(kodisettings.VERSIONCHECK, False)
    for addon_id, values in ((kodisettings.JELLYCON, kodisettings.JELLYCON_SETTINGS),
                             (kodisettings.YOUTUBE, kodisettings.YOUTUBE_SETTINGS)):
        addon = kodi.addon(addon_id)
        if addon:
            for key, value in values:
                addon.setSetting(key, value)
                count += 1
    return DONE, count


def apply_group(group):
    """One group of kodisettings.GROUPS: (DONE, SKIPPED or FAILED, settings set)."""
    if group == "passthrough":
        return passthrough()
    if group == "addons":
        return addons()
    if group == "subtitles" and not subtitle_font():
        kodi.log("the subtitle font could not be copied", xbmc.LOGWARNING)
    settings = kodisettings.cache(memory_mb()) if group == "cache" else kodisettings.FIXED[group]
    taken, refused = apply(settings)
    return (DONE if taken else FAILED), taken


# ----- the phone as a remote --------------------------------------------------------------------

def web_server():
    """(on, has a strong password) for Kodi's web server now."""
    password = kodi.setting("services.webserverpassword", "") or ""
    on = bool(kodi.setting("services.webserver", False))
    auth = bool(kodi.setting("services.webserverauthentication", True))
    return on and auth, kodisettings.strong(password)


def web_on(password):
    """The web server on with this password (Kodi asks the user before it turns the server on).
    True once it is on with it."""
    apply(kodisettings.web(password))
    return bool(kodi.setting("services.webserver", False)) and kodi.setting("services.webserverpassword") == password


def remote_address():
    address = kodi.ip_address()
    port = kodi.setting("services.webserverport", kodisettings.WEB_PORT) or kodisettings.WEB_PORT
    return "{}:{}".format(address, port) if address else ""
