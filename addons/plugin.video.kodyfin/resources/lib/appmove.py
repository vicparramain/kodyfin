"""Mover (board L22): an app's tile lifted out of Inicio's Aplicaciones, moved with Left and Right, put
down with OK; Back leaves the row as it was.

The tile's menu (appsrow.menu) runs it, in the menu's own call. The window (the skin's
script-kodyfin-appmove.xml) draws its own copy of the row where Inicio draws it, on a band of the
page's ground over the rest of Inicio, dimmed, and moves the tiles there at once: Left and Right move
no control (the hidden button 50 keeps the focus) and reach onAction, which swaps the moving tile with
its neighbour in the list and selects it. OK writes the new order (appsrow.move: the row's file, and
Window(Home)'s kodyfin.apps lists Inicio's row again) and waits for Inicio's row to show it before the
window goes, so the old order never shows again; Back goes at once.
"""

import time

import xbmc
import xbmcaddon
import xbmcgui

from kodyfin import apps
from resources.lib import appsrow
# Window(Home) and conditions without the GUI lock: Mover waits for Inicio's row reading HOME, which also
# gives back the row's version appsrow.save has just written (the same HOME)
from resources.lib.nolock import HOME, holds

PLUGIN = "plugin.video.kodyfin"
XML = "script-kodyfin-appmove.xml"
BAND, ARROWS, HOLDER, ROW = 10, 20, 50, 100
# Inicio's geometry (Rows.xml, AppsIncludes.xml): the row's title at 506 under the carousel, 454 without;
# tiles 344 apart from 96, five in view; the focus walks a row of five (movement 4)
TOP_CAROUSEL, TOP_HERO = 506, 454
LEFT, STEP, IN_VIEW, MOVEMENT = 168, 344, 5, 4
ARROW_OFFSET, ARROW_TOP = 38, 110  # the discs' group, from the tile's left and the row's title
# Kodi's action ids
LEFT_ACTION, RIGHT_ACTION, SELECT, PREVIOUS_MENU, NAV_BACK = 1, 2, 7, 10, 92
SHOWN_WAIT = 3.0  # s Inicio's row has to list the new order before the window goes anyway
MOVING, MOVE_LINE = 30911, 30912


def cursor_of(index, count):
    """Where Kodi's fixedlist (focusposition 0, movement 4, five in view) shows its selected item:
    the focus walks along a row that fits, and in a longer one stays at the left edge until the row's
    last eight (CGUIFixedListContainer::SelectItem)."""
    if count <= IN_VIEW:
        return index
    if count - 1 - index <= MOVEMENT:
        return max(0, MOVEMENT + index - count + 1)
    return 0


class MoveWindow(xbmcgui.WindowXMLDialog):

    def start(self, package):
        self.state = appsrow.load()
        self.order = list(self.state["order"])
        self.package = package
        self.started_at = self.order.index(package)
        self.index = self.started_at
        self.done = False
        self.items = {tile.package: tile for tile in apps.tiles(self.state)}
        string = xbmcaddon.Addon(PLUGIN).getLocalizedString
        self.title = string(MOVING).format(name=self.items[package].label)
        self.line = string(MOVE_LINE)
        carousel = holds("Integer.IsGreater(Container(5050).NumItems,0) + !Skin.HasSetting(kodyfin.hiderow.pick)")
        self.top = TOP_CAROUSEL if carousel else TOP_HERO

    def onInit(self):
        self.getControl(BAND).setPosition(0, self.top)
        self.fill()
        self.setFocusId(HOLDER)  # a Python window's default control is focused before onInit fills it

    def item(self, package):
        tile = self.items[package]
        item = xbmcgui.ListItem(tile.label, offscreen=True)
        item.setArt(appsrow.tile_art(tile))
        item.setProperties(appsrow.tile_labels(tile))
        item.setProperties({"new": "true" if tile.new else "", "last": "true" if tile.last else "", "package": package})
        return item

    def fill(self):
        row = self.getControl(ROW)
        row.reset()
        row.addItems([self.item(package) for package in self.order])
        self.show_place()

    def show_place(self):
        row = self.getControl(ROW)
        row.selectItem(self.index)
        cursor = cursor_of(self.index, len(self.order))
        self.getControl(ARROWS).setPosition(LEFT + cursor * STEP - ARROW_OFFSET, ARROW_TOP)
        self.setProperty("kodyfin.move.title", self.title)
        self.setProperty("kodyfin.move.line", self.line.format(n=self.index + 1, total=len(self.order)))

    def step(self, offset):
        """The tile one place along, its neighbour into its place. At the row's ends nothing moves."""
        target = self.index + offset
        if not 0 <= target < len(self.order):
            return
        self.order[self.index], self.order[target] = self.order[target], self.order[self.index]
        row = self.getControl(ROW)
        for place in (self.index, target):
            fresh = self.item(self.order[place])
            item = row.getListItem(place)
            item.setLabel(fresh.getLabel())
            for key in ("thumb", "icon", "surface"):
                item.setArt({key: fresh.getArt(key)})
            for key in ("name", "title", "new", "last", "package"):
                item.setProperty(key, fresh.getProperty(key))
        self.index = target
        self.show_place()

    def onAction(self, action):
        action_id = action.getId()
        if action_id == LEFT_ACTION:
            self.step(-1)
        elif action_id == RIGHT_ACTION:
            self.step(1)
        elif action_id in (PREVIOUS_MENU, NAV_BACK):
            self.close()

    def onClick(self, control_id):
        if control_id == HOLDER:
            self.drop()

    def drop(self):
        """OK: the tile stays here. The row's file and Inicio's row get the new order, and the window
        waits until Inicio's row shows it, so the old order never shows again."""
        if self.done:
            return
        self.done = True
        if self.index != self.started_at:
            appsrow.move(self.package, self.index)
            # Inicio's row lists again (the plugin notes the version it listed): the window waits for
            # it, and a few frames for Kodi to show it, so the old order never shows again. From here
            # Container(5020) would read this window's controls, not Inicio's.
            version = HOME.getProperty(appsrow.ROW_VERSION)
            wait_until = time.monotonic() + SHOWN_WAIT
            while time.monotonic() < wait_until and HOME.getProperty(appsrow.LISTED) != version:
                xbmc.sleep(50)
            xbmc.sleep(120)
        self.close()


def run(package):
    """Mover for package's tile, from its menu: the window over Inicio until OK or Back."""
    state = appsrow.load()
    if package not in state["order"]:
        return
    window = MoveWindow(XML, xbmcaddon.Addon(PLUGIN).getAddonInfo("path"), "default", "1080i")
    window.start(package)
    window.doModal()
    del window
