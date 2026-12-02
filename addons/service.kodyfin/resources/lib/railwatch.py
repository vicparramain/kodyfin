"""Resting on a rail icon opens its place (kodyfin.rail; the skin's Rail in Includes.xml).

The icon's NotifyAll reaches Monitor.onNotification as the service's loop waits; a timer then waits the
rest (kodyfin.rail.REST) in a thread of its own, so the place opens on time whatever the loop is doing,
and a newer focus makes an older timer do nothing. Nothing is polled. When the rest runs out, the focus
must still be on that icon in the window that sent it (System.CurrentControlId names a dialog's control
while one is over the rail): then the page fades out (kodyfin.rail.going), and once it is out, the focus
still there, two builtins name the place in kodyfin.rail.go and focus the rail's relay (9010), which opens
it unless it is on show. The relay does what OK on the icon does, so the skin
alone knows how each place opens.

Only xbmc.getInfoLabel reads, and builtins act: neither waits for Kodi's GUI lock, which getCondVisibility,
xbmcgui.Window's properties and getCurrentWindowId take (the TV's lag, 1 December 2026).
"""

import threading
import time

import xbmc

from kodyfin import rail

# The window on show, as its file names it (a Python window's too, whose id varies)
WINDOW = "Window.Property(xmlfile)"


def log(message, level=xbmc.LOGINFO):
    xbmc.log("[service.kodyfin] rail: {}".format(message), level)


class RailWatch:

    def __init__(self):
        self.rest = rail.Rest()
        self.lock = threading.Lock()
        self.timer = None

    on_focus = None  # service.py's: an icon that takes the focus (the prefetcher makes Mi lista ahead)

    def on_notification(self, sender, method, data):
        place = rail.place_of(sender, method)
        if place is None:
            return
        if self.on_focus:
            try:
                self.on_focus(place)
            except Exception as error:  # a bug there must not keep the place from opening
                log("on focus: {!r}".format(error), xbmc.LOGWARNING)
        window = xbmc.getInfoLabel(WINDOW)
        with self.lock:
            turn = self.rest.focused(place, window, time.monotonic())
            if self.timer:
                self.timer.cancel()
            self.timer = threading.Timer(rail.REST, self.rested, (turn,))
            self.timer.daemon = True
            self.timer.start()

    def rested(self, turn):
        with self.lock:
            place, window = self.rest.due(turn, time.monotonic()), self.rest.window
        if place is None:
            return
        try:
            if xbmc.getInfoLabel(WINDOW) != window:
                return  # the place opened meanwhile (OK on the icon), or another window came
            if xbmc.getInfoLabel("System.CurrentControlId") != str(rail.ICONS[place]):
                return  # the focus moved on, or a dialog came over the rail
            if xbmc.getInfoLabel("Window(Home).Property(kodyfin.rail.stay)") == place:
                return  # its window is on its way (OK on the icon): a second script would open a second one
            # The page fades out at once, as one; the switch once it is out
            xbmc.executebuiltin(rail.fading(place))
            if rail.waits(place):  # the place opens once the page is out; Buscar's script starts at once
                time.sleep(rail.FADE)
                with self.lock:
                    still = turn == self.rest.turn
                if (not still or xbmc.getInfoLabel(WINDOW) != window
                        or xbmc.getInfoLabel("System.CurrentControlId") != str(rail.ICONS[place])):
                    xbmc.executebuiltin(rail.unfading())  # the focus moved on: the page comes back
                    return
            for builtin in rail.opening(place):
                xbmc.executebuiltin(builtin)
            log("{} after a rest".format(place), xbmc.LOGDEBUG)
        except Exception as error:  # Kodi may be closing
            log("could not open {}: {}".format(place, error), xbmc.LOGWARNING)

    def stop(self):
        with self.lock:
            if self.timer:
                self.timer.cancel()
                self.timer = None
