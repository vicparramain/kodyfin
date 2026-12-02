"""Enviar juegos and Kodyfin en el móvil, the service's side (kodyfin.sendgames; boards 147 to 151): the
server's thread, the TV dialog's notifications, Window(Home)'s properties, the QR code and the strings; the
phone's requests are phoneservice.py's.

The server (kodyfin.sendgames.Bridge) listens on the home network START_AFTER s after the service starts when
a browser is paired (looked at every QUIET_CHECK s: the phone is a remote and a second screen while something
plays too, and a server waiting for requests costs nothing), or at once when the dialog opens; never on
Inicio's load. It runs until Kodi stops or updates the service, and then stops within a second or two: an
upload under way is cut and its .part deleted (kodyfin.sendgames' stop).

The dialog (Custom_1135_SendGames.xml, ActivateWindow(1135), from Ajustes › Cuentas › Kodyfin en el móvil,
Ajustes › Juegos and the Juegos page; Window(Home)'s kodyfin.sendgames.for says phone for the first, whose QR
code opens the remote, the others' Enviar juegos) says what it does with NotifyAll(service.kodyfin,...), which
reaches Monitor.onNotification as Other.sendgames.<what>: open (its <onload>: a new code, the server started if
it was not), close (its <onunload>: the code is gone) and forget (Olvidar dispositivos: every browser has to
pair again). Nothing looks at the dialog in a loop. While it shows, Window(Home)'s kodyfin.sendgames.* say what
it draws: the address, the QR code's picture, the four digits, the browsers paired and what arrives.

Window(Home) through resources/lib/nolock.py (no GUI lock); the address from Network.IPAddress, an
infolabel. The log says counts and sizes only: never the code, a token, the address or a file's name.
"""

import hashlib
import os
import queue
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import games, lockfree, palette, qr, sendgames
from resources.lib.nolock import HOME, holds  # Window(Home) and conditions without the GUI lock

PROFILE = "special://profile/addon_data/service.kodyfin/"
QR_FOLDER = PROFILE + "sendgames/"
QR_SIZE = 296  # px: the dialog's image control, drawn 1:1 (whole pixels a module)
SKIN_FONTS = "special://home/addons/skin.kodyfin.tv/fonts/"
PAGE = os.path.join("resources", "sendgames", "page.html")
DIALOG = 1135  # Custom_1135_SendGames.xml
PLUGIN, DECIMAL = "plugin.video.kodyfin", 30010  # the plugin's decimal mark ("," in Spanish)
PORTS, LISTEN = sendgames.PORTS, ""  # 8090 or the next free, on every interface (the page's address is the TV's)
# s the thread waits for the dialog's word before it looks whether Kodi stops: Kodi's GUI waits for a service
# it stops (an update), so this one ends within a quarter second (the PC: about 1 s for the whole service)
EVENT_WAIT = 0.25
ADDRESS_WAIT, ADDRESS_STEP = 5.0, 0.25  # s Kodi may answer "Busy" for its network labels, and between two reads
NOTIFY = {"Other.sendgames.open": "open", "Other.sendgames.close": "close", "Other.sendgames.forget": "forget"}
# The intake looks at Juegos now (resources/lib/gamesservice.py), the files named in its data moved at once
SCAN = "NotifyAll(service.kodyfin,games.scan,{})"
QUIET_CHECK = 30.0  # s between two looks whether to start, until the server runs
START_AFTER = 60.0  # s after the service starts: Kodi's own start-up work comes first
STOP_JOIN = 3.0  # s the service waits for this thread as it stops
PREFIX = "kodyfin.sendgames."
PHONE_FLAVOR = "phone"  # kodyfin.sendgames.for, Ajustes' Kodyfin en el móvil: the QR code opens the remote
GAMES_TAB = "#juegos"  # the page's tab the others' QR code opens
SHOWN = ("address", "qr", "code1", "code2", "code3", "code4", "devices", "state", "line", "file", "bytes",
         "range", "count", "hint")
# The page's strings (resources/language), keyed as page.html reads them
PAGE_STRINGS = {
    "title": 32600, "eyebrow": 32601, "codeTitle": 32602, "codeLead": 32603, "codeDigit": 32604, "pair": 32605,
    "wrong": 32606, "wait": 32607, "closed": 32608, "offline": 32609, "sendTitle": 32610, "sendLead": 32611,
    "drag": 32612, "tap": 32613, "onlyGames": 32614, "chooseFiles": 32615, "chooseFolder": 32616, "keepOn": 32617,
    "free": 32618, "noGames": 32619, "sendingTitle": 32620, "progress": 32621, "leftMinutes": 32622,
    "leftSoon": 32623, "keepOpen": 32624, "already": 32625, "more": 32626, "skipped": 32627, "skippedOne": 32628,
    "cancel": 32629, "doneTitle": 32630, "doneTitleOne": 32631, "doneTitleNone": 32632, "doneLead": 32633,
    "doneLeadOne": 32634, "refusedHeading": 32635, "alreadyCount": 32636, "alreadyOne": 32637,
    "skippedDone": 32638, "skippedDoneOne": 32639, "again": 32640, "reason_big": 32641, "reason_space": 32642,
    "reason_cut": 32643, "reason_name": 32644, "reason_type": 32645, "reason_empty": 32646, "reason_pair": 32647,
    "reason_disk": 32648, "reason_busy": 32649, "reason_full": 32650, "reason_cancelled": 32651,
    # Kodyfin en el móvil: its tabs and the key names are lists split by "|"
    "phoneTitle": 32780, "tabs": 32781, "keys": 32782, "typeHint": 32783, "typeSend": 32784, "remoteNote": 32785,
    "shareTitle": 32786, "shareLead": 32787, "shareHint": 32788, "shareButton": 32789, "opened": 32790,
    "elsewhere": 32791, "notFound": 32792, "unknown": 32793, "busyTv": 32794, "nothingOn": 32795, "left": 32796,
    "looking": 32797,
}
# The dialog's lines
RECEIVING, RECEIVING_ALONE, BYTES = 32660, 32661, 32662
RECEIVED, RECEIVED_ONE = 32663, 32664
NO_DEVICE, ONE_DEVICE, DEVICES = 32665, 32666, 32667
LINES = (RECEIVING, RECEIVING_ALONE, BYTES, RECEIVED, RECEIVED_ONE, NO_DEVICE, ONE_DEVICE, DEVICES)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: sendgames: " + message, level)


class Host(sendgames.Hooks):
    """What the bridge asks of Kodi, from its own threads: no GUI lock in any of it."""

    def __init__(self, owner):
        self.owner = owner
        self.words, self.lines = {}, {}
        self.decimal = ","

    def refresh(self):
        """The page's strings and the dialog's lines, read again as the dialog opens (the language may have
        changed meanwhile)."""
        addon = xbmcaddon.Addon()
        self.words = {key: addon.getLocalizedString(string_id) for key, string_id in PAGE_STRINGS.items()}
        self.lines = {string_id: addon.getLocalizedString(string_id) for string_id in LINES}
        try:  # the language's decimal mark, the plugin's own string, as the player's texts take it
            self.decimal = xbmcaddon.Addon(PLUGIN).getLocalizedString(DECIMAL) or ","
        except RuntimeError:
            self.decimal = ","

    def texts(self):
        if not self.words:
            self.refresh()
        return self.words

    def line(self, string_id):
        if not self.lines:
            self.refresh()
        return self.lines.get(string_id, "")

    def palette(self):
        # The page is dark, as the player is, with the accent of the look in use
        _, accent = palette.parse_theme(xbmc.getInfoLabel("Skin.CurrentColourTheme"))
        return sendgames.css_colours(palette.colours("dark", accent))

    def language(self):
        return xbmc.getLanguage(xbmc.ISO_639_1) or "es"

    def playing(self):
        return xbmc.Player().isPlaying()

    def status(self, status):
        self.owner.status(status)

    def paired(self, count):
        self.owner.paired()

    # The phone's requests (phoneservice.py), "off" without one

    def key(self, name):
        return self.owner.phone.key(name) if self.owner.phone else "off"

    def text(self, text, done):
        return self.owner.phone.text(text, done) if self.owner.phone else "off"

    def share(self, text):
        return self.owner.phone.share(text) if self.owner.phone else {"status": "off"}

    def now(self):
        return self.owner.phone.now() if self.owner.phone else {"playing": False}

    def art(self, key):
        return self.owner.phone.art(key) if self.owner.phone else None

    def scan(self, names=()):
        """NotifyAll's data as JSON, quoted whole as Kodi's own split takes it back (names hold commas,
        parentheses and quotes); the intake reads its files and needs no wait for them to hold still."""
        import json  # json brings re: only as a batch ends
        xbmc.executebuiltin(SCAN.format(lockfree.quote(json.dumps({"files": list(names)}, ensure_ascii=False))))

    def log(self, message):
        log(message)


class SendGames(object):
    """phone: the phone's requests (phoneservice.Phone), or None."""

    def __init__(self, phone=None):
        self.phone = phone
        self.started = time.monotonic()
        self.events = queue.Queue()
        self.host = Host(self)
        self.pairing = sendgames.Pairing(xbmcvfs.translatePath(PROFILE + sendgames.DEVICES))
        self.bridge = None
        self.failed = False
        self.dialog = False  # the dialog shows
        self.last = {"state": "idle"}  # what the bridge said last
        self.next_look = 0.0
        self.thread = None
        self.monitor = None  # the thread's own

    # ----- Kodi's notifications (service.py's Monitor) -------------------------------------------------

    def on_notification(self, sender, method, data):
        if sender == "service.kodyfin" and method in NOTIFY:
            self.events.put(NOTIFY[method])

    # ----- the thread -------------------------------------------------------------------------------

    def start(self):
        self.thread = threading.Thread(target=self.run, name="kodyfin-sendgames-service")
        self.thread.start()

    def join(self):
        if self.thread:
            self.thread.join(STOP_JOIN)

    def wait(self, seconds):
        """A pause in this thread; True when Kodi is stopping."""
        if self.monitor is None:
            time.sleep(seconds)
            return False
        return self.monitor.waitForAbort(seconds)

    def run(self):
        monitor = self.monitor = xbmc.Monitor()  # one per thread
        try:
            # The service started again (an update) with the dialog on show: as if it had just opened
            if holds("Window.IsVisible({})".format(DIALOG)):
                self.events.put("open")
        except Exception:  # Kodi may be closing
            pass
        while not monitor.abortRequested():
            try:
                event = self.events.get(timeout=EVENT_WAIT)
            except queue.Empty:
                event = None
            if monitor.abortRequested():
                break
            try:
                if event:
                    self.handle(event)
                elif self.bridge is None and not self.failed:
                    self.maybe_start()
            except Exception:  # a bug here must not end the thread
                log(traceback.format_exc(), xbmc.LOGERROR)
        self.stop()

    def maybe_start(self):
        """START_AFTER s after the service starts, when some browser is paired: it may ask at any time from
        then on, the phone while something plays too."""
        now = time.monotonic()
        if now < self.next_look:
            return
        self.next_look = now + QUIET_CHECK
        if self.pairing.count() and now - self.started >= START_AFTER:
            self.start_server()

    def start_server(self):
        if self.bridge is not None:
            return True
        root = games.library_root(xbmcvfs.translatePath)
        fonts = xbmcvfs.translatePath(SKIN_FONTS)
        try:
            with open(os.path.join(xbmcaddon.Addon().getAddonInfo("path"), PAGE), encoding="utf-8") as stored:
                page = stored.read()
            bridge = sendgames.Bridge(root, self.pairing, page, fonts if os.path.isdir(fonts) else None, self.host,
                                      ports=PORTS, host=LISTEN)
            port = bridge.start()
        except (OSError, RuntimeError) as error:
            self.failed = True
            log("could not start: {}".format(getattr(error, "strerror", None) or error), xbmc.LOGWARNING)
            return False
        self.bridge = bridge
        log("listening on port {} ({} browser(s) paired)".format(port, self.pairing.count()))
        return True

    def stop(self):
        if self.bridge is not None:
            self.bridge.stop()
            self.bridge = None
            log("stopped")
        self.pairing.close()
        HOME.clear([PREFIX + name for name in SHOWN])

    # ----- the dialog -------------------------------------------------------------------------------

    def handle(self, event):
        if event == "open":
            self.open()
        elif event == "close":
            self.dialog = False
            self.pairing.close()
            with HOME.batch():
                for name in ("code1", "code2", "code3", "code4", "hint"):
                    HOME.clearProperty(PREFIX + name)
                if self.last.get("state") != "receiving":
                    self.last = {"state": "idle"}
                    self.show_status(self.last)
        elif event == "forget":
            self.pairing.forget()
            log("every browser forgotten")
            HOME.setProperty(PREFIX + "devices", self.devices_label())

    def open(self):
        self.dialog = True
        self.failed = False  # the user asks again: try again
        self.host.refresh()
        started = self.start_server()
        code = self.pairing.open()
        receiving = self.last.get("state") == "receiving"
        with HOME.batch():
            for position, digit in enumerate(code, 1):
                HOME.setProperty("{}code{}".format(PREFIX, position), digit)
            HOME.setProperty(PREFIX + "devices", self.devices_label())
            if not receiving:  # no "no network" of an earlier opening while the address is looked up
                HOME.clearProperty(PREFIX + "state")
            # A phone's browser may first ask for the local network (Chrome on Android 16 and on iOS): the dialog
            # says to allow it until a browser pairs while it shows (the page cannot say it: it never loads)
            HOME.setProperty(PREFIX + "hint", "1")
        address = network_address(self.wait) if started else ""
        with HOME.batch():
            if not started:
                HOME.setProperty(PREFIX + "state", "failed")
            elif not address:
                HOME.clearProperty(PREFIX + "address")
                HOME.setProperty(PREFIX + "state", "nonet")
            else:
                # The phone's QR code opens the remote; Enviar juegos' its tab (the page's own choice when typed)
                url = "http://{}:{}/{}".format(address, self.bridge.port,
                                               "" if HOME.getProperty(PREFIX + "for") == PHONE_FLAVOR else GAMES_TAB)
                HOME.setProperty(PREFIX + "address", "{}:{}".format(address, self.bridge.port))
                HOME.setProperty(PREFIX + "qr", qr_picture(url))
                # What goes on, or else ready: a batch that ended while the dialog was closed is the intake's toast
                self.show_status(self.last if receiving else {"state": "idle"})

    def devices_label(self):
        count = self.pairing.count()
        if not count:
            return self.host.line(NO_DEVICE)
        return self.host.line(ONE_DEVICE) if count == 1 else self.host.line(DEVICES).format(count)

    # ----- what arrives -----------------------------------------------------------------------------

    def paired(self):
        """From the bridge's threads: a browser paired while the dialog shows its code, which counts it at once."""
        if self.dialog:
            with HOME.batch():
                HOME.setProperty(PREFIX + "devices", self.devices_label())
                HOME.clearProperty(PREFIX + "hint")  # whoever needed it is through

    def status(self, status):
        """From the bridge's threads: kept, and shown while the dialog is."""
        self.last = status
        if self.dialog:
            self.show_status(status)

    def show_status(self, status):
        state = status.get("state")
        decimal = self.host.decimal
        with HOME.batch():
            if state == "receiving":
                index, total = status.get("index") or 0, status.get("total") or 0
                done, size = status.get("done") or 0, max(1, status.get("size") or 1)
                percent = min(100, int(100 * done / size))
                HOME.setProperty(PREFIX + "line", self.host.line(RECEIVING).format(index, total) if index and total
                                 else self.host.line(RECEIVING_ALONE))
                HOME.setProperty(PREFIX + "file", status.get("name") or "")
                HOME.setProperty(PREFIX + "bytes", self.host.line(BYTES).format(sendgames.size_label(done, decimal),
                                                                         sendgames.size_label(size, decimal), percent))
                # The bar: a ranges control's "start,end" percentages, plain numbers only (Kodi aborts on
                # anything else), from 1 % on, as a fill narrower than its round ends cannot be round
                HOME.setProperty(PREFIX + "range", "0,{}".format(percent) if percent >= 1 else "")
                HOME.setProperty(PREFIX + "state", "receiving")
            elif state == "done":
                count = status.get("count") or 0
                HOME.setProperty(PREFIX + "count", self.host.line(RECEIVED_ONE) if count == 1
                                 else self.host.line(RECEIVED).format(count))
                HOME.setProperty(PREFIX + "range", "")
                HOME.setProperty(PREFIX + "state", "done")
            else:
                HOME.setProperty(PREFIX + "range", "")
                HOME.setProperty(PREFIX + "state", "ready")


def network_address(wait=lambda seconds: time.sleep(seconds) or False):
    """The TV's address on the home network, or "": Kodi's own (an infolabel: no lock), else the one the system
    routes to a home network by, else one of the device's own. Kodi works its network labels out in a job of
    its own and answers "Busy" (Ocupado) until it has run, or for good where that job never ends (the PC's
    Kodi behind a corporate network); while none will do, it looks again every ADDRESS_STEP s for ADDRESS_WAIT
    s. wait(seconds): True when Kodi is stopping."""
    end = time.monotonic() + ADDRESS_WAIT
    while True:
        address = sendgames.page_address((xbmc.getInfoLabel("Network.IPAddress"), sendgames.route_address,
                                          sendgames.own_addresses))
        if address or time.monotonic() >= end or wait(ADDRESS_STEP):
            return address


def qr_picture(url):
    """The QR code of the page's address, as a PNG in the service's profile drawn 1:1 by the dialog. Each
    address has its own file (Kodi keeps a picture by its path); the others go."""
    folder = xbmcvfs.translatePath(QR_FOLDER)
    name = "qr-{}.png".format(hashlib.sha1(url.encode("utf-8")).hexdigest()[:12])
    path = os.path.join(folder, name)
    if not os.path.exists(path):
        os.makedirs(folder, exist_ok=True)
        modules = qr.matrix(url)
        with open(path + ".tmp", "wb") as stored:
            stored.write(qr.png(modules, scale=qr.fitting_scale(modules, QR_SIZE), canvas=QR_SIZE))
        os.replace(path + ".tmp", path)
        for other in os.listdir(folder):
            if other != name and other.startswith("qr-"):
                try:
                    os.remove(os.path.join(folder, other))
                except OSError:
                    pass
    return path
