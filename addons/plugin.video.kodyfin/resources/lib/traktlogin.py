"""Trakt in Ajustes and for the setup wizard (spec: Ajustes, Cuentas; Playback service, Trakt).

- connect(): the Client ID of the user's own Trakt app (asked first when there is none: typed, or
  sent from the phone, as Kodi's keyboard takes text over JSON-RPC), then Trakt's device login in
  our dialog (DialogConfirm.xml, mockup 81): the address Trakt gives and its code large, a line
  that fills over the ten minutes the code lasts, until the code is approved on another device.
  The account goes to the service's trakt folder (kodyfin.trakt.FOLDER), which the service reads.
- disconnect(): asks first, Cancelar focused, then revokes the token and deletes everything
  kodyfin kept of the account: the token, what it sent, Trakt's lists and the ratings waiting.
- run(): RunScript(plugin.video.kodyfin,trakt), the setup wizard's step: connect(), its result in
  Window(Home).Property(kodyfin.trakt.login), "running" until it ends.

Nothing here asks for a Trakt password: the user approves kodyfin on Trakt's own page.
"""

import os
import time

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import trakt
from resources.lib.nolock import HOME  # Window(Home) without the GUI lock

PLUGIN = "plugin.video.kodyfin"
RESULT = "kodyfin.trakt.login"  # running, connected, cancelled, noapp or failed:<reason>
CODE = "kodyfin.dialog.code"  # DialogConfirm.xml shows it large under the text
STEP = 0.5  # s: the bar moves and a Cancelar is heard this often while Trakt is polled
# What kodyfin keeps of an account in the trakt folder, which Desconectar deletes
FILES = (trakt.ACCOUNT, "state.json", "watched.json", "ratings.json", "titles.json")

# The plugin's strings (resources/language)
(HEADING, TEXT, UNREACHABLE, REFUSED, EXPIRED, DENIED, CONNECTED, APP_ID, DISCONNECT_QUESTION, DISCONNECTED,
 NOT_CONNECTED, ID_SET, ID_NOT_SET, ID_SAVED, DISCONNECT) = range(30440, 30455)
CANCEL = 222  # Kodi's Cancelar


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-trakt: " + message, level)


def folder():
    return xbmcvfs.translatePath(trakt.FOLDER)


def address(url):
    """Trakt's address as the dialog says it: auth.trakt.tv/activate."""
    return (url or trakt.ACTIVATE).split("://", 1)[-1].rstrip("/")


def ask_client_id(addon):
    """ID de la app: the Client ID of the user's Trakt app, in Kodi's keyboard (the phone's text
    reaches it too). Kept in the plugin's settings; the empty string when nothing was typed."""
    string = addon.getLocalizedString
    typed = xbmcgui.Dialog().input(string(APP_ID), defaultt=addon.getSetting("trakt_client_id"),
                                   type=xbmcgui.INPUT_ALPHANUM)
    value = (typed or "").strip()
    if value:
        addon.setSetting("trakt_client_id", value)
        xbmcgui.Dialog().notification("Trakt", string(ID_SAVED), xbmcgui.NOTIFICATION_INFO, 3000, False)
    return value


def connect():
    """Connect a Trakt account with the device login. Returns "connected", "cancelled", "noapp"
    (no Client ID) or "failed:<reason>" (trakt.LoginError's reasons, or "account")."""
    addon = xbmcaddon.Addon(PLUGIN)  # a fresh copy: the Client ID may have come from elsewhere meanwhile
    string = addon.getLocalizedString
    client_id = addon.getSetting("trakt_client_id").strip() or ask_client_id(addon)
    if not client_id:
        return "noapp"
    api = trakt.Client(client_id, version=addon.getAddonInfo("version"), timeout=10)
    progress = xbmcgui.DialogProgress()
    progress.create(string(HEADING), string(TEXT).format(url=address(None)))
    monitor = xbmc.Monitor()
    started = time.monotonic()
    life = [600.0]

    def show_code(code):
        life[0] = float(code.expires_in or 600)
        HOME.setProperty(CODE, code.user_code)
        progress.update(0, string(TEXT).format(url=address(code.verification_url)))

    def wait(seconds):
        """Trakt's interval in short steps: the line fills, and a Cancelar ends the wait."""
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            progress.update(min(100, int((time.monotonic() - started) * 100 / life[0])))
            if monitor.waitForAbort(STEP):
                return True
            if progress.iscanceled():
                break
        return False

    failure, answer = None, None
    try:
        answer = trakt.login(api, show_code, wait, progress.iscanceled)
    except trakt.LoginError as error:
        failure = error.reason
        log("login: {} ({})".format(error.reason, error.status or "no answer"), xbmc.LOGWARNING)
    finally:
        progress.close()
        HOME.clearProperty(CODE)
    if failure:
        message = {"unreachable": UNREACHABLE, "refused": REFUSED, "expired": EXPIRED,
                   "denied": DENIED}.get(failure, EXPIRED)
        xbmcgui.Dialog().ok(string(HEADING), string(message))
        api.close()
        return "failed:" + failure
    if not answer:
        api.close()
        return "cancelled"
    api.access_token = answer["access_token"]
    try:
        settings = api.settings()
    except trakt.TraktError as error:  # the name only: the account works without it
        log("account settings: {}".format(error), xbmc.LOGWARNING)
        settings = {}
    finally:
        api.close()
    account = trakt.new_account(answer, settings)
    try:
        trakt.write_account(folder(), account)
    except OSError as error:
        log("account not saved: {}".format(error), xbmc.LOGERROR)
        return "failed:account"
    xbmcgui.Dialog().notification("Trakt", string(CONNECTED).format(name=trakt.name_of(account)),
                                  xbmcgui.NOTIFICATION_INFO, 4000, False)
    log("connected")
    return "connected"


def forget():
    """Everything kodyfin kept of the account, gone: Trakt's own data stays on Trakt."""
    path = folder()
    for name in FILES:
        try:
            os.remove(os.path.join(path, name))
        except OSError:
            pass
    for job, _ in trakt.pending_ratings(path) + trakt.pending_seen(path):
        try:
            os.remove(job)
        except OSError:
            pass


def disconnect():
    """Desconectar, asked first with Cancelar focused: the token is revoked (kodyfin leaves the
    account's connected apps) and what kodyfin kept is deleted. True when it disconnected."""
    addon = xbmcaddon.Addon(PLUGIN)  # a fresh copy, as connect()'s
    string = addon.getLocalizedString
    account = trakt.read_account(folder())
    if not account:
        return False
    HOME.setProperty("kodyfin.dialog.nofirst", "true")  # DialogConfirm.xml focuses Cancelar
    try:
        sure = xbmcgui.Dialog().yesno(string(DISCONNECT), string(DISCONNECT_QUESTION),
                                      nolabel=xbmc.getLocalizedString(CANCEL), yeslabel=string(DISCONNECT))
    finally:
        HOME.clearProperty("kodyfin.dialog.nofirst")
    if not sure:
        return False
    api = trakt.Client(addon.getSetting("trakt_client_id"), account.get("access_token"),
                       version=addon.getAddonInfo("version"), timeout=10)
    try:
        api.revoke()
    except trakt.TraktError as error:  # gone here anyway; Trakt's connected apps can remove it too
        log("revoke: {}".format(error), xbmc.LOGWARNING)
    finally:
        api.close()
    forget()
    xbmcgui.Dialog().notification("Trakt", string(DISCONNECTED), xbmcgui.NOTIFICATION_INFO, 3000, False)
    log("disconnected")
    return True


def run():
    """The setup wizard's step: RunScript(plugin.video.kodyfin,trakt). It waits for
    Window(Home).Property(kodyfin.trakt.login) to leave "running"."""
    HOME.setProperty(RESULT, "running")
    result = "failed:error"
    try:
        result = connect()
    finally:
        HOME.setProperty(RESULT, result)
