"""A page made before its OK (kodyfin.prefetch): the focus resting on a card that opens a page, the plugin
makes and keeps that page and its rows (RunPlugin ?action=prefetch), so its opening lists them at once.

Looked at with the service's loop, twice a second. Only xbmc.getInfoLabel reads and a builtin acts:
neither waits for Kodi's GUI lock, which getCondVisibility, xbmcgui.Window's properties and
getCurrentWindowId take (the TV's lag, 1 December 2026).
"""

import os
import threading
import time

import xbmc
import xbmcvfs

from kodyfin import pagecache, prefetch

PLUGIN = "plugin.video.kodyfin"
WINDOW = "Window.Property(xmlfile)"  # the window on show, as its file names it (Buscar's id varies)


def log(message, level=xbmc.LOGDEBUG):
    xbmc.log("[service.kodyfin] prefetch: {}".format(message), level)


class Prefetcher:

    def __init__(self):
        self.rest = prefetch.Rest()
        self.running = None  # the card whose page was asked for last, until it is kept or BUSY_FOR passed
        self.started_at = 0.0
        self.where = ("", "")  # the control with the focus and the list of the card last seen
        self.idle_next = 0.0  # when the idle look for grids not kept comes next
        self.lock = threading.Lock()
        self.rail_turn = 0  # the latest rail icon's focus: an older one's timer does nothing
        profile = xbmcvfs.translatePath("special://profile/addon_data/{}/".format(PLUGIN))
        self.kept = os.path.join(profile, "pages", pagecache.FOLDER)
        self.settings = os.path.join(profile, "settings.xml")
        self.plugin_code = xbmcvfs.translatePath("special://home/addons/{}/resources/lib".format(PLUGIN))
        self.module_code = os.path.dirname(os.path.abspath(pagecache.__file__))

    def card(self):
        """(item id, kind) of the card whose page OK would open, or None."""
        control = xbmc.getInfoLabel("System.CurrentControlId")
        listed = prefetch.card_list(xbmc.getInfoLabel(WINDOW), control)
        if listed is None:
            return None
        kind = xbmc.getInfoLabel("Container({}).ListItem.Property(kind)".format(listed))
        if kind not in prefetch.KINDS:
            return None
        item_id = xbmc.getInfoLabel("Container({}).ListItem.Property(id)".format(listed))
        self.where = (control, listed)
        return (item_id, kind) if pagecache.key({"page": "item", "id": item_id}) else None

    def stamp(self):
        """The plugin's stamp as its fastpage reads it: an entry made with another is made again."""
        return pagecache.stamp_of(self.settings, self.plugin_code, self.module_code,
                                  xbmc.getLanguage(xbmc.ISO_639_1), xbmc.getInfoLabel("Skin.CurrentColourTheme"))

    def good(self, query, stamp, epochs):
        """The good kept entry of a query, or None."""
        value = pagecache.load(self.kept, pagecache.key(pagecache.parse(query)))
        return value if value is not None and pagecache.verdict(value, stamp, epochs) is not None else None

    def kept_whole(self, item_id, kind):
        """Whether the page and the rows its opening asks for list from good kept entries."""
        stamp, epochs = self.stamp(), pagecache.epochs(self.kept)
        page = self.good(prefetch.page_queries(item_id, kind)[0], stamp, epochs)
        if page is None:
            return False
        season = (page.get("properties") or {}).get("kodyfin.season")
        return all(self.good(query, stamp, epochs) is not None
                   for query in prefetch.page_queries(item_id, kind, season)[1:])

    def grid_kept(self, place):
        """Whether a grid place's listing is kept and good under its stable key."""
        _, query = prefetch.PLACE_PAGES[place]
        return self.good(query, self.stamp(), pagecache.epochs(self.kept)) is not None

    def idle_grids(self, now, playing):
        """Kodi idle IDLE_FOR seconds: a grid place no longer kept (a sync, a mark, another library choice)
        is made in the background, one at a time, so even its first opening lists at once."""
        if playing or self.running or now < self.idle_next or xbmc.getGlobalIdleTime() < prefetch.IDLE_FOR:
            return
        self.idle_next = now + 5.0
        for place in prefetch.GRID_PLACES:
            if pagecache.being_made(self.kept, prefetch.place_marker(place)) is not None:
                return
            if not self.grid_kept(place):
                self.idle_next = now + 30.0  # its build (13,000 titles on the TV) comes before the next look
                xbmc.executebuiltin("RunPlugin({})".format(prefetch.place_path(place, background=True)))
                log("{} made in the background".format(place))
                return

    def mylist_kept(self):
        """Whether Mi lista's page and the rows of the version it lists are kept and good."""
        stamp, epochs = self.stamp(), pagecache.epochs(self.kept)
        page = self.good(prefetch.mylist_queries()[0], stamp, epochs)
        if page is None:
            return False
        properties = page.get("properties") or {}
        return all(self.good(query, stamp, epochs) is not None for query in prefetch.mylist_queries(
            properties.get("kodyfin.v"), properties.get("kodyfin.cmovies", "0") != "0",
            properties.get("kodyfin.cshows", "0") != "0")[1:])

    def rail_focus(self, place):
        """The rail's icon of a place took the focus: once it has stayed there PLACE_REST, its page (Mi
        lista's rows too) is made, under the rest that opens it (the call stops should the focus move on),
        unless it is kept. Passing icons on the way to another place starts nothing."""
        if place not in prefetch.PLACE_PAGES:
            return
        with self.lock:
            self.rail_turn += 1
            turn = self.rail_turn
        timer = threading.Timer(prefetch.PLACE_REST, self.rail_rested, (place, turn))
        timer.daemon = True
        timer.start()

    def rail_rested(self, place, turn):
        with self.lock:
            if turn != self.rail_turn:
                return  # the focus went on to another icon
        icon, _ = prefetch.PLACE_PAGES[place]
        if xbmc.getInfoLabel("System.CurrentControlId") != icon:
            return
        if self.running or xbmc.Player().isPlayingVideo():
            return
        if pagecache.being_made(self.kept, prefetch.place_marker(place)) is not None:
            return
        if place == "mylist":
            if self.mylist_kept():
                return
        elif self.grid_kept(place):
            return
        xbmc.executebuiltin("RunPlugin({})".format(prefetch.place_path(place)))
        log("{} on its icon".format(place))

    def tick(self, now, playing):
        """The loop's look: a card that rested long enough gets its page made, unless it is kept; with Kodi
        idle, a grid place no longer kept is made in the background."""
        self.idle_grids(now, playing)
        if self.running and pagecache.being_made(self.kept, self.running[0]) is None:
            # The last prefetch: its page kept, its title may be asked again at once (should a mark forget
            # it); nothing kept within BUSY_FOR, RETRY holds its title
            if self.good(prefetch.page_queries(*self.running)[0], self.stamp(), pagecache.epochs(self.kept)):
                self.rest.succeeded(self.running[0])
                self.running = None
            elif now >= self.started_at + prefetch.BUSY_FOR:
                self.running = None
        card = None if playing or xbmc.getGlobalIdleTime() >= prefetch.ACTIVE_FOR else self.card()
        due = self.rest.seen(card, now)
        if due is None or self.running:  # one at a time: the next look tries again
            return
        if self.kept_whole(*due):
            self.rest.kept()
            return
        self.rest.started(due, now)
        self.running, self.started_at = due, now
        xbmc.executebuiltin("RunPlugin({})".format(prefetch.plugin_path(due[0], due[1], *self.where)))
        log("{} after a rest".format(due[1]))
