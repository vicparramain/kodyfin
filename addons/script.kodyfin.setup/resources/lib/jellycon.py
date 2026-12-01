"""JellyCon signed in with the user's one Quick Connect approval (spec: JellyCon integration).

JellyCon stays unmodified: the wizard writes only what JellyCon itself writes after a login (its
address, user and session file, kodyfin.wizard) and the settings kodyfin wants of it
(kodisettings.JELLYCON_SETTINGS). Its session is its own: JellyCon's client name and the device
id it sends, so the server sees JellyCon, and kodyfin's token approves its code as a Jellyfin app
would. On a device without JellyCon, its files are written first and JellyCon is installed after,
so its service starts signed in instead of searching the network and asking in English.

The JellyCon installed is the official release Kodyfin pins (wizard.JELLYCON_VERSION), the one
Kodyfin's repository offers: Kodi installs the highest version any enabled repository offers, so
Jellyfin's own repository, where a device has it on, is turned off first (hold_jellyfin_repository).
Kodi updates an add-on only from the repository it came from and reads nothing of a disabled one,
so JellyCon then stays at that release; and a JellyCon a device already had from Jellyfin's
repository stops updating from it the same way.
"""

import os

import xbmc

from kodyfin import jellyfin, kodisettings, wizard

from . import kodi

PROFILE = "special://profile/addon_data/plugin.video.jellycon/"
KEPT, SIGNED, INSTALLED = "kept", "signed", "installed"
# Why it is not ready: no session of its own (the server did not take its request), or not
# installed: refused (No to Kodi's question), unavailable (no repository offers it) or failed
NO_SESSION, REFUSED, UNAVAILABLE, FAILED = "nosession", kodi.REFUSED, kodi.UNAVAILABLE, kodi.FAILED
READY = (KEPT, SIGNED, INSTALLED)


def profile(*parts):
    return os.path.join(kodi.path(PROFILE), *parts)


def client_id():
    """JellyCon's client id: the one it made on its first run, or a new one written where it
    looks (special://temp/jellycon_guid), which it then takes."""
    guid = kodi.path(wizard.JELLYCON_GUID)
    found = kodi.read_text(guid).strip()
    if found:
        return found
    made = wizard.new_client_id()
    kodi.write_text(guid, made)
    return made


def version():
    addon = kodi.addon(wizard.JELLYCON)
    return addon.getAddonInfo("version") if addon else wizard.JELLYCON_VERSION


def current_settings():
    addon = kodi.addon(wizard.JELLYCON)
    if addon:
        return {key: addon.getSetting(key) for key in wizard.JELLYCON_LOGIN}
    return wizard.read_settings_file(kodi.read_text(profile("settings.xml")))


def client(address, token, user_name):
    return jellyfin.Client(address, token, "", wizard.jellycon_device_id(client_id(), user_name),
                           device=wizard.JELLYCON_DEVICE, client=wizard.JELLYCON_CLIENT, version=version(), timeout=15)


def session_works(address, token, user_name):
    """Whether JellyCon's session still opens Jellyfin (a read of the user, as JellyCon's own)."""
    try:
        client(address, token, user_name).me()
        return True
    except jellyfin.JellyfinError as error:
        # Only a refused token is a dead session; a moment without Jellyfin is not
        return error.status not in (401, 403)


def new_session(address, kodyfin_api, user_name):
    """A session of JellyCon's own: its request, approved with kodyfin's login. Its token."""
    theirs = client(address, "", user_name)
    started = theirs.quick_connect_start()
    if not kodyfin_api.quick_connect_authorize(started["Code"]):
        raise jellyfin.JellyfinError("the request was not approved")
    answer = theirs.authenticate_quick_connect(started["Secret"]) or {}
    token = answer.get("AccessToken")
    if not token:
        raise jellyfin.JellyfinError("no token")
    return token


def write(address, user_name, user_id, token):
    """JellyCon's address, user, session file, and the settings kodyfin wants of it."""
    auth = profile(wizard.JELLYCON_AUTH)
    kodi.write_text(auth, wizard.auth_file(kodi.read_text(auth), user_name, user_id, token))
    values = list(wizard.jellycon_login_settings(address, user_name)) + list(kodisettings.JELLYCON_SETTINGS)
    addon = kodi.addon(wizard.JELLYCON)
    if addon:
        for key, value in values:
            addon.setSetting(key, value)
    else:
        settings = profile("settings.xml")
        kodi.write_text(settings, wizard.merged_settings(kodi.read_text(settings), values))


def from_jellyfin_repository():
    """Whether the JellyCon installed came from Jellyfin's own repository, as Kodi's add-on database
    keeps it (no JSON-RPC method or Python call tells an add-on's origin). False when it cannot say."""
    folder = kodi.path(wizard.KODI_DATABASES)
    try:
        database = wizard.addons_database(os.listdir(folder))
    except OSError:
        return False
    return bool(database) and wizard.addon_origin(os.path.join(folder, database),
                                                  wizard.JELLYCON) == wizard.JELLYFIN_REPOSITORY


def hold_jellyfin_repository():
    """Jellyfin's own repository turned off, where it is installed and on and would move JellyCon off
    the release Kodyfin pins: JellyCon still to install (Kodi installs the newest any enabled
    repository offers, and Jellyfin's offers every release) or installed from it (Kodi updates an
    add-on from the repository it came from). Off, Kodi reads nothing of it, for installs or updates.
    Only the wizard does it, its line saying so; never the service. True when it was turned off now
    (Addons.SetAddonEnabled: no dialog)."""
    repository = wizard.JELLYFIN_REPOSITORY
    if not kodi.installed(repository) or not kodi.enabled(repository):
        return False
    installed = kodi.installed(wizard.JELLYCON)
    if installed and not from_jellyfin_repository():
        return False  # from Kodyfin's repository (or files copied in): Jellyfin's never updates it
    if not kodi.set_enabled(repository, False):
        return False
    if installed:
        kodi.log("JellyCon: {} turned off, so Kodi no longer updates the JellyCon it installed from it ({}; Kodyfin "
                 "pins {})".format(repository, installed_version(), wizard.JELLYCON_VERSION))
    else:
        kodi.log("JellyCon: {} turned off, so Kodi installs and keeps the pinned {}".format(repository,
                                                                                           wizard.JELLYCON_VERSION))
    return True


def installed_version():
    addon = kodi.addon(wizard.JELLYCON)
    return addon.getAddonInfo("version") if addon else ""


def check_version():
    """Logs a JellyCon other than the release Kodyfin pins (installed before the pin, or by hand from
    another repository): the wizard leaves it, as Kodi never moves an add-on back. The version found."""
    found = installed_version()
    if found and found != wizard.JELLYCON_VERSION:
        kodi.log("JellyCon: {} installed, Kodyfin pins {}".format(found, wizard.JELLYCON_VERSION), xbmc.LOGWARNING)
    return found


def ready(address, user_name):
    """JellyCon installed and signed in on this address as this user, as far as its files say
    (no request): the setup wizard's Jellyfin step offers to get it ready otherwise."""
    if not kodi.installed(wizard.JELLYCON):
        return False
    return bool(wizard.jellycon_session(current_settings(), kodi.read_text(profile(wizard.JELLYCON_AUTH)), address,
                                        user_name))


def sign_in(address, kodyfin_api, user_name, user_id, monitor):
    """JellyCon signed in on this address as this user: its session kept when it still works,
    else a new one; installed after its files when missing. KEPT, SIGNED or INSTALLED when it is
    ready; NO_SESSION, REFUSED, UNAVAILABLE or FAILED when not. Run again, it picks up where it
    stopped: a session written before an install that failed is kept."""
    token = wizard.jellycon_session(current_settings(), kodi.read_text(profile(wizard.JELLYCON_AUTH)), address,
                                    user_name)
    outcome = KEPT
    if not token or not session_works(address, token, user_name):
        try:
            token = new_session(address, kodyfin_api, user_name)
        except (jellyfin.JellyfinError, KeyError, TypeError) as error:
            kodi.log("JellyCon: {}".format(error))
            return NO_SESSION
        outcome = SIGNED
    write(address, user_name, user_id, token)
    if not kodi.installed(wizard.JELLYCON):
        hold_jellyfin_repository()  # the wizard's screen does it first, to say so; nothing left then
        installed = kodi.install(wizard.JELLYCON, monitor)
        if installed != kodi.INSTALLED:
            kodi.log("JellyCon: not installed ({})".format(installed))
            return installed
        outcome = INSTALLED
    check_version()
    return outcome
