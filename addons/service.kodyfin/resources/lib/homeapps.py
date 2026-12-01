"""Inicio's Aplicaciones and the companion APK, Kodyfin Home, from the service (kodyfin.apps; spec:
Inicio, the apps row).

- The row's file kept in step with what is installed: at the service's start, when Kodi comes back
  to the front (the loop stood still while Android froze Kodi behind another app, or the device
  slept), and when the companion says it looked again (Other.updated). Its apps.json when it can be
  read; else Kodi's own listing of Android apps through JSON-RPC (androidapp://sources/apps/, which
  Kodi reads again after each return to the front), in a thread. A change lists the row again
  (Window(Home)'s kodyfin.apps); nothing is reordered.
- The companion asked to look again (its SyncActivity) when Kodi comes back and it said nothing
  itself within COMPANION_WAIT, at start when its file is older than STALE, and every IDLE_LOOK
  while Inicio sits idle (an app installed from the phone while Kodi stays in front): never while
  a video plays, never over the screensaver (Kodi pauses as an activity starts over it), at most
  every SYNC_GAP.
- A tile opened (the skin's NotifyAll(service.kodyfin,app.<package>)): the last app opened, its new
  mark gone; on a computer nothing opens, and this says so.
- Seguir viendo's cards of the other services (the plugin's servicecards.py, the companion's continue[]):
  when a look finds them changed (the companion read Android's Watch Next again: the household watched
  something in an app), Seguir viendo alone loads again (Window(Home)'s kodyfin.refresh), and no kept page
  is forgotten, as none holds it. A card opened (NotifyAll(service.kodyfin,card.<package>)) is an app
  opened from Inicio: coming back, the focus waits on that card, where Kodi keeps it.
- Coming back from an app opened from its tile: the focus waits on that tile, as it was, or put
  back there when Kodi left none or the companion's Home brings Inicio up. After hours away
  kodyfin.freshstart starts Inicio from its top instead (fresh_due).
- The companion's handshake (Window(Home)'s kodyfin.homeapp, 1 while the service answers its
  messages) and its messages, sender kodyfin.home: home (the remote's Home: Inicio), play (a card of
  its own Seguir viendo: our play route, the id checked) and updated (its files are new).
- What the control centre reads (Custom_1160_Control.xml, boards L29 and L30), as Window(Home)
  properties: how its rows open Android's Wi-Fi and sound pages (kodyfin.launch.*, through the
  companion when there is one), the Wi-Fi network when the companion names it (kodyfin.wifi), the
  date (kodyfin.today), and the companion's timer: its chips say sleep.<minutes> (0 cancels), the
  companion switches the TV off then, and kodyfin.sleep.minutes and .at say which and when until it
  is past. Without the companion the timer's chips hide (kodyfin.sleep.ok).
"""

import json
import os
import re
import threading
import time

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import apps
from resources.lib.nolock import HOME, holds  # Window(Home) and conditions without the GUI lock

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
HOME_ID = 10000
COMPANION_SENDER = "kodyfin.home"
OWN_SENDER = "service.kodyfin"
HANDSHAKE = "kodyfin.homeapp"
ROW_VERSION = "kodyfin.apps"
APPS_LIST = 5020
# Seguir viendo: its list on Home, and Window(Home)'s property in its path, which lists it again
CONTINUE_LIST, CONTINUE_REFRESH = 5000, "kodyfin.refresh"
# Home's 5091: Inicio from its start (every row at its first title, the focus on the carousel)
INICIO_FROM_START = 5091
AWAY = 10.0  # s the loop stood still: Android froze Kodi behind another app, or the device slept
COMPANION_WAIT = 4.0  # s after coming back for the companion to say it looked, else it is asked
SYNC_GAP = 60.0  # s between two asks to the companion
STALE = 600.0  # s: at start, a companion's file older than this is asked to look again
FOCUS_FOR = 8.0  # s after coming back while the focus may still be put on the last app's tile
# An app installed from the phone while Kodi stays in front: the companion is asked to look every half
# hour while Inicio sits idle (a minute without a key, before the screensaver), looked at every 30 s
IDLE_LOOK, IDLE_CHECK, IDLE_FOR = 1800.0, 30.0, 60
ITEM_ID = re.compile(r"^[0-9a-fA-F]{32}$")
SLEEP_CHOICES = (0, 15, 30, 60)  # the control centre's chips, in minutes (0: no timer)
# The skin's string for the date: "{weekday}, {day} de {month}"; Kodi's own names of days and months
DATE_FORMAT, WEEKDAYS, MONTHS = 31482, 11, 21
NOTHING_OVER = "!System.ScreenSaverActive + !System.HasActiveModalDialog"


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: apps: " + message, level)


def rpc(method, **params):
    answer = json.loads(xbmc.executeJSONRPC(json.dumps({"jsonrpc": "2.0", "id": 1, "method": method,
                                                         "params": params})))
    if "error" in answer:
        raise RuntimeError("{}: {}".format(method, answer["error"]))
    return answer.get("result") or {}


def continue_on():
    """Ajustes' Otros servicios en Seguir viendo (the plugin's continue_services), read fresh."""
    try:
        return xbmcaddon.Addon(PLUGIN).getSettingBool("continue_services")
    except (RuntimeError, TypeError):
        return True


def continue_cards(listing):
    """What Seguir viendo shows of a listing: its cards of Continue watching (kodyfin.apps), as they are."""
    return tuple(card for card in (listing.cards if listing else ()) if card.kind in apps.CONTINUE_KINDS)


def join_on():
    """Ajustes' Apps nuevas a la fila (the plugin's apps_join), read fresh: Ajustes changes it."""
    try:
        return xbmcaddon.Addon(PLUGIN).getSettingBool("apps_join")
    except (RuntimeError, TypeError):
        return True


class HomeApps(object):
    """The service's part of the apps row. tick() runs on every turn of the service's loop (a wall clock
    compared, nothing more), on_notification() with the service's Monitor; the looks at the apps run in
    threads of their own."""

    def __init__(self, fresh_due=lambda: False, held=lambda: False):
        """held: whether the frame-rate diagnosis holds the apps (service.py's DIAG): no tick, no look."""
        self.held = held
        self.android = holds("System.Platform.Android")
        profile = xbmcvfs.translatePath(PROFILE)
        self.path = os.path.join(profile, apps.FILENAME)
        self.folder = apps.companion_folder(self.android, profile)
        self.home = HOME
        self.fresh_due = fresh_due
        self.lock = threading.Lock()  # one look at a time, and the file's writes in order
        self.last_tick = time.time()
        self.back_at = None  # monotonic: Kodi came back to the front
        self.heard_at = 0.0  # monotonic: the companion said it looked
        self.asked_at = -SYNC_GAP  # monotonic: we asked it to
        self.launched = None  # (package, wall clock): the last tile opened
        self.from_card = False  # that app was opened from a card of Seguir viendo, not from its tile
        self.cards = None  # Seguir viendo's cards of the other services at the last look (continue_cards)
        self.returning = False  # Kodi came back from that app, with no key in Kodi since it opened
        self.returned_at = 0.0  # wall clock: when it came back
        self.focus_until = 0.0  # monotonic: the focus may be put on the last app's tile until then
        self.ask_once_home = False  # at start, the companion's file was old: ask it once Inicio shows
        self.idle_check_at = time.monotonic() + IDLE_LOOK  # when to see whether Inicio sits idle
        self.today = None  # the date the control centre shows, as last published
        self.sleep_until = None  # wall clock: the companion's timer switches the TV off then

    # ----- start ---------------------------------------------------------------------------

    def start(self):
        self.home.setProperty(HANDSHAKE, "1")
        self.publish(None, apps.load(self.path)["companion"])
        threading.Thread(target=self.look, args=("start", True), name="kodyfin-apps", daemon=True).start()

    def stop(self):
        self.home.clearProperty(HANDSHAKE)

    # ----- the looks at the installed apps ------------------------------------------------

    def listing(self):
        """What is installed: the companion's file, else (on Android) Kodi's own listing."""
        listing = apps.read_companion(self.folder)
        if listing is not None or not self.android:
            return listing
        try:
            files = rpc("Files.GetDirectory", directory="androidapp://sources/apps/", media="files").get("files")
        except RuntimeError as error:
            log("Kodi's listing of the apps: {}".format(error), xbmc.LOGWARNING)
            return None
        return apps.from_kodi(files) if files else None

    def look(self, reason, ask_if_stale=False):
        """One look at the apps: the row's file reconciled with them, the row listed again if anything
        on it changed. Returns the listing (None when there is nothing to look at)."""
        if self.held():
            return None
        with self.lock:
            started = time.perf_counter()
            listing = self.listing()
            if listing is None:
                if os.path.isdir(self.folder) or self.android:
                    log("{}: nothing to read (the companion's files: {})".format(reason, self.folder),
                        xbmc.LOGWARNING)
                return None
            state = apps.load(self.path)
            changed_state, changed = apps.reconcile(state, listing, time.time(), join_on())
            if changed_state != state:
                apps.save(self.path, changed_state)
            if changed:
                self.home.setProperty(ROW_VERSION, "{:.3f}".format(time.time()))
            self.publish(listing, changed_state["companion"])
            cards, before = continue_cards(listing), self.cards
            self.cards = cards
            moved = before is not None and cards != before and continue_on()
            if moved:  # Seguir viendo alone loads again; the plugin keeps no page of it (a builtin: no GUI lock)
                xbmc.executebuiltin("SetProperty({},{:.3f},home)".format(CONTINUE_REFRESH, time.time()))
            log("{}: {} apps from {}, {} on the row{}, {} cards of other services{}, {:.0f} ms".format(
                reason, len(listing.apps), listing.source, len(changed_state["order"]),
                ", listed again" if changed else "", len(cards), ", Seguir viendo listed again" if moved else "",
                (time.perf_counter() - started) * 1000))
        if ask_if_stale and listing.source == "companion" and time.time() - listing.written / 1000.0 > STALE:
            self.ask_once_home = True  # not while Kodi starts: once Inicio shows, with nothing over it
        return listing

    def publish(self, listing, companion):
        """What the control centre reads: how its rows open Android's pages, the Wi-Fi network the
        companion names, whether its timer is there."""
        for page in ("wifi", "sound"):
            self.home.setProperty("kodyfin.launch." + page, apps.settings_launch(companion, page))
        self.home.setProperty("kodyfin.launch.settings", apps.settings_launch(companion))
        self.home.setProperty("kodyfin.wifi", listing.system.get("wifi", "") if listing else "")
        self.home.setProperty("kodyfin.sleep.ok", "1" if companion else "")

    def look_soon(self, reason):
        threading.Thread(target=self.look, args=(reason,), name="kodyfin-apps", daemon=True).start()

    def companion_known(self):
        return self.android and (os.path.exists(os.path.join(self.folder, apps.COMPANION_FILE))
                                 or apps.load(self.path)["companion"])

    def ask_companion(self, reason):
        """The companion's SyncActivity: it reads the apps again and says Other.updated when anything
        changed. Starting it pauses Kodi for a moment (an invisible activity over it)."""
        if not self.companion_known() or time.monotonic() - self.asked_at < SYNC_GAP:
            return
        if xbmc.Player().isPlayingVideo() or holds("System.ScreenSaverActive"):
            return
        self.asked_at = time.monotonic()
        xbmc.executebuiltin("StartAndroidActivity({})".format(apps.SYNC))
        log("the companion asked to look again ({})".format(reason))

    # ----- the service's loop ---------------------------------------------------------------

    def tick(self):
        if self.held():
            self.last_tick = time.time()  # held, not frozen: no "came back" as the hold ends
            return
        wall, now = time.time(), time.monotonic()
        gap, self.last_tick = wall - self.last_tick, wall
        if gap >= AWAY:
            self.came_back("the loop stood still {:.0f} s".format(gap))
        if self.back_at is not None and now - self.back_at >= COMPANION_WAIT:
            self.back_at = None
            if self.heard_at < now - COMPANION_WAIT:  # the companion said nothing since
                if self.companion_known():
                    self.ask_companion("Kodi came back")
                else:
                    self.look_soon("Kodi came back")
        if self.focus_until:
            self.focus_last_tile(now)
        if self.ask_once_home and holds("Window.IsActive(home) + " + NOTHING_OVER):
            self.ask_once_home = False
            self.ask_companion("its file was old as Kodi started")
        self.publish_date()
        if now >= self.idle_check_at:
            self.idle_check_at = now + IDLE_CHECK
            if (now - self.asked_at >= IDLE_LOOK and self.companion_known()
                    and holds("Window.IsActive(home) + System.IdleTime({}) + !Player.HasMedia + {}".format(
                        IDLE_FOR, NOTHING_OVER))):
                self.idle_check_at = now + IDLE_LOOK
                self.ask_companion("Inicio sat idle")
        if self.sleep_until and wall >= self.sleep_until:
            self.sleep_until = None
            self.home.clearProperty("kodyfin.sleep.minutes")
            self.home.clearProperty("kodyfin.sleep.at")

    def publish_date(self):
        """The control centre's date, "lunes, 30 de noviembre", Kodi's own names of days and months
        (lower case where the language writes them so), once a day."""
        today = time.localtime()
        key = (today.tm_year, today.tm_yday)
        if key == self.today:
            return
        self.today = key
        weekday = xbmc.getLocalizedString(WEEKDAYS + today.tm_wday)
        month = xbmc.getLocalizedString(MONTHS + today.tm_mon - 1)
        if xbmc.getLanguage(xbmc.ISO_639_1) == "es":
            weekday, month = weekday.lower(), month.lower()
        line = (xbmc.getLocalizedString(DATE_FORMAT) or "{weekday}, {day} {month}").format(
            weekday=weekday, day=today.tm_mday, month=month)
        self.home.setProperty("kodyfin.today", line)

    def sleep_in(self, minutes):
        """A chip of the control centre's Apagar en: the companion's timer (sleep&minutes, 0 cancels),
        and when it switches the TV off, for the chips and the line under them."""
        if minutes not in SLEEP_CHOICES:
            return
        if minutes:
            self.sleep_until = time.time() + minutes * 60
            self.home.setProperty("kodyfin.sleep.minutes", str(minutes))
            self.home.setProperty("kodyfin.sleep.at", time.strftime("%H:%M", time.localtime(self.sleep_until)))
        else:
            self.sleep_until = None
            self.home.clearProperty("kodyfin.sleep.minutes")
            self.home.clearProperty("kodyfin.sleep.at")
        if self.android and self.companion_known():
            xbmc.executebuiltin("StartAndroidActivity({})".format(apps.companion_target("sleep", minutes=minutes)))
            log("the TV switches off in {} min (the companion's timer)".format(minutes) if minutes
                else "the companion's timer cancelled")
        else:
            log("timer of {} min: no companion here to switch the TV off".format(minutes))

    def came_back(self, reason):
        """Kodi is in front again after a while away: the row is looked at again soon (the companion
        first), and the focus waits on the tile of the app opened from Inicio. Kodi counts its idle time
        through the while away, so its screensaver would start the moment it is back: a noop input
        counts as the household's (Kodi's JSON-RPC input resets both), as they are here again."""
        log("Kodi came back ({})".format(reason))
        self.back_at = time.monotonic()
        if self.from_app():
            self.returning, self.returned_at = True, time.time()
            self.focus_until = time.monotonic() + FOCUS_FOR
        if xbmc.Player().isPlayingVideo():
            return  # a video's own idle counts (¿Sigues ahí?, the pause screen) stay as they are
        try:
            rpc("Input.ExecuteAction", action="noop")
        except RuntimeError as error:
            log("noop: {}".format(error), xbmc.LOGWARNING)

    def from_app(self):
        """Kodi was left for the app opened from its tile, and nothing was pressed in Kodi since it
        opened, or since Kodi came back from it (the noop then counts as no key)."""
        idle, now = xbmc.getGlobalIdleTime() + 2, time.time()
        if self.returning:
            return idle >= now - self.returned_at
        return self.launched is not None and idle >= now - self.launched[1]

    def focus_last_tile(self, now):
        """Once, within FOCUS_FOR of coming back: Inicio on show with nothing over it and no key since,
        the focus on the tile of the app opened last from it, unless it is there already."""
        if now > self.focus_until or self.fresh_due() or not self.returning:
            self.focus_until = 0.0
            return
        if not holds("Window.IsActive(home) + " + NOTHING_OVER):
            return
        if xbmc.getGlobalIdleTime() + 1 < FOCUS_FOR - (self.focus_until - now):
            self.focus_until = 0.0  # a key came since Kodi came back: the household moved on
            return
        self.focus_until = 0.0
        self.focus_tile()

    def focus_tile(self):
        if self.from_card:
            # Back from a card of Seguir viendo: the focus stays on that card, where Kodi keeps it; on the
            # row's card in focus when Kodi left no control focused
            if xbmc.getInfoLabel("System.CurrentControlId") in ("", "0", "-1"):
                xbmc.executebuiltin("SetFocus({})".format(CONTINUE_LIST))
                log("the focus waits on Seguir viendo's card")
            return True
        state = apps.load(self.path)
        index = apps.position(state, state["last"]) if state["last"] else None
        if index is None:
            return False
        if (holds("Control.HasFocus({})".format(APPS_LIST))
                and xbmc.getInfoLabel("Container({}).CurrentItem".format(APPS_LIST)) == str(index + 1)):
            return True
        xbmc.executebuiltin("SetFocus({},{},absolute)".format(APPS_LIST, index))
        log("the focus waits on {}'s tile".format(state["last"]))
        return True

    # ----- notifications --------------------------------------------------------------------

    def on_notification(self, sender, method, data):
        if sender == OWN_SENDER and method.startswith("Other.app."):
            self.opened(method[len("Other.app."):])
        elif sender == OWN_SENDER and method.startswith("Other.card."):
            self.card_opened(method[len("Other.card."):])
        elif sender == OWN_SENDER and method == "Other.android.settings":
            self.launched = None  # Ajustes de Android: on coming back Ajustes is where it was
        elif sender == OWN_SENDER and method.startswith("Other.sleep."):
            minutes = method[len("Other.sleep."):]
            if minutes.isdigit():
                self.sleep_in(int(minutes))
        elif sender == "xbmc" and method == "System.OnWake":
            self.came_back("the device woke")
        elif sender == COMPANION_SENDER:
            self.heard_at = time.monotonic()
            if method == "Other.updated":
                self.look_soon("the companion looked again")
            elif method == "Other.home":
                self.home_pressed()
            elif method == "Other.play":
                self.play(data)

    def opened(self, package):
        """A tile opened its app (or its menu's Abrir did): the last app, no longer new."""
        if not apps.is_package(package):
            return
        self.launched, self.returning, self.from_card = (package, time.time()), False, False
        with self.lock:
            state = apps.load(self.path)
            if package in state["order"]:
                apps.save(self.path, apps.opened(state, package, time.time()))
                self.home.setProperty(ROW_VERSION, "{:.3f}".format(time.time()))
        log("{} opened{}".format(package, "" if self.android else " (not Android: nothing opens here)"))

    def card_opened(self, package):
        """A card of Seguir viendo opened its service's app (the skin, or its menu's Seguir en): an app opened
        from Inicio, so coming back the focus waits on that card. Kodi keeps it there, the row loading again
        with the app's news keeps it too (each card has its own path), and the companion names the app the
        last one opened as it looks again."""
        if not apps.is_package(package):
            return
        self.launched, self.returning, self.from_card = (package, time.time()), False, True
        log("{} opened from Seguir viendo{}".format(package, "" if self.android else " (not Android: nothing opens here)"))

    def home_pressed(self):
        """The remote's Home, through the companion (Kodyfin is the TV's home): Inicio. Back from an
        app opened from its tile, Inicio with the focus waiting on that tile; else Inicio from its start,
        as the top bar's Inicio. Whatever plays stops first, as Home leaves any app."""
        self.look("the companion's Home")  # its file is new: it looked before it said so
        if xbmc.Player().isPlaying():
            xbmc.executebuiltin("PlayerControl(Stop)")
            log("Home: playback stopped")
        from_app = self.from_app() and not self.fresh_due()
        self.returning = False
        if holds("System.HasActiveModalDialog"):
            xbmc.executebuiltin("Dialog.Close(all,true)")
        if not holds("Window.IsActive(home)"):
            # Home's 9900 puts the focus back on the row and title left (the apps, on the app's tile);
            # 5091 starts Inicio from its top
            if not from_app:
                self.home.setProperty("kodyfin.homefocus", str(INICIO_FROM_START))
            xbmc.executebuiltin("ActivateWindow(home)")
        elif from_app:
            self.focus_tile()
        else:
            xbmc.executebuiltin("SetFocus({})".format(INICIO_FROM_START))
        log("Home: Inicio{}".format(" on the last app's tile" if from_app else " from its start"))

    def play(self, data):
        """A card of the companion's own Seguir viendo (its fallback launcher): our play route, from
        where it was left, the id checked as a Jellyfin id."""
        try:
            payload = json.loads(data) if isinstance(data, str) else (data or {})
            item_id, ticks = str(payload.get("id") or ""), int(payload.get("ticks") or 0)
        except (ValueError, TypeError, AttributeError):
            item_id, ticks = "", 0
        if not ITEM_ID.match(item_id):
            log("play: not a Jellyfin id, nothing played", xbmc.LOGWARNING)
            return
        xbmc.executebuiltin("RunPlugin(plugin://{}/?action=play&id={}&ticks={})".format(PLUGIN, item_id, max(0, ticks)))
        log("play: {} from the companion".format(item_id))
