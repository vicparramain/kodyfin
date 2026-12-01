"""Inicio's Aplicaciones from the plugin (kodyfin.apps; spec: Inicio, the apps row).

- ?row=apps&v=..: the row's tiles, from the row's file in the profile alone (the service keeps it
  in step with what is installed). default.py runs this without the router's imports: the row is
  listed on every Inicio and must cost little more than Python's start.
- RunPlugin(?action=menu) on a tile (the long press of OK, L21): Abrir, Mover, Quitar de Inicio and
  Ordenar en Ajustes, in our item menu's dialog.
- What the menu, Ajustes' Aplicaciones and the Mover window do to the row: each change is written to
  the row's file and Window(Home)'s kodyfin.apps (in the row's path) lists it again.

A tile opens its app from the skin itself (Rows.xml: StartAndroidActivity with the tile's launch
property, the service told through NotifyAll(service.kodyfin,app.<package>)), so OK opens it with no
Python in between. On a computer nothing opens: the service logs it.
"""

import os
import time
import zlib

import xbmc
import xbmcaddon
import xbmcgui
import xbmcplugin
import xbmcvfs

from kodyfin import apps, kodiimage
from resources.lib.nolock import HOME, holds  # Window(Home) and conditions without the GUI lock

PLUGIN = "plugin.video.kodyfin"
BASE = "plugin://{}/".format(PLUGIN)
# Window(Home)'s property in the row's path (Rows.xml): a new value lists the row again; LISTED says
# which version the row's last listing was for (Mover waits for it before it goes)
ROW_VERSION, LISTED = "kodyfin.apps", "kodyfin.apps.listed"
# Home's list of the row (tools/skin_assets.py's APPS_LIST)
APPS_LIST = 5020
TONES = 12
ANDROID = "System.Platform.Android"
# Ajustes' section (settingswindow.py): Ordenar en Ajustes opens it there
SECTION = "apps"

# The plugin's strings (resources/language)
(APP_EYEBROW, OPEN, MOVE, MOVE_NOTE, REMOVE, REMOVE_NOTE, ARRANGE, ARRANGE_NOTE, APP_META, APP_HINT,
 NEW_META) = range(30900, 30911)
# Añadir app (board L24): its line, its heading, when there is nothing to add, the tile's name
ADD_EYEBROW, ADD_HEADING, NOTHING_TO_ADD, ADD_APP_LABEL = 30915, 30916, 30917, 30918


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-apps: " + message, level)


def profile(addon=None):
    return xbmcvfs.translatePath((addon or xbmcaddon.Addon(PLUGIN)).getAddonInfo("profile"))


def state_path(addon=None):
    return os.path.join(profile(addon), apps.FILENAME)


def load(addon=None):
    return apps.load(state_path(addon))


def save(state, reason):
    """The row's file, and the row on Inicio listed again with it."""
    apps.save(state_path(), state)
    HOME.setProperty(ROW_VERSION, "{:.3f}".format(time.time()))
    log(reason)


def tone(package):
    return "{:02d}".format(zlib.crc32(package.encode("utf-8")) % TONES)


# The skin's own pictures for a tile (AppsIncludes.xml): an icon's surface, the Play Store's tile
SURFACE, STORE_TILE = "apps/surface.png", "apps/playstore.png"


# The sizes a tile's picture is drawn at, besides Inicio's (and the Mover's) 320x180 tile, which takes the
# banner as it is (the companion draws it at 640x360: the GUI halves it, and the focus's zoom stays a
# reduction): (banner, icon), Kodi's cache keeping a copy resized once for each (kodyfin.kodiimage), as the
# GUI's bilinear sampling, with no mipmaps, would skip texels drawing a big picture small
INICIO_ICON = (136, 76)  # the icon's 16:9 canvas in the tile's 160x76 icon place (AppTile)
AJUSTES = ((176, 99), (78, 44))  # Ajustes' tiles (AjustesAppTile)
PICKER = ((71, 40), (28, 16))  # Añadir app's mini tiles (DialogSelect.xml)


def picture(path, size=None):
    """A tile's picture as Kodi caches it: resized once to size (width, height) when given, and keyed by its
    file's time, so a banner the companion draws anew shows at once, not after Kodi's daily check."""
    try:
        version = int(os.stat(path).st_mtime)
    except (OSError, TypeError, ValueError):  # androidapp://, or gone: Kodi reads it as it is
        version = None
    width, height = size or (0, 0)
    return kodiimage.wrap(path, width, height, version)


def tile_art(tile, banner=None, icon=INICIO_ICON):
    """Each kind of tile its art, so the skin draws what a tile has with no condition: a banner
    fills it (thumb); an icon sits on the surface (surface, icon); a name alone has the surface; the
    Play Store without a banner is the skin's own tile. tile: an apps.Tile or apps.App. banner, icon: the
    sizes they are drawn at (Inicio's by default, the banner as it is)."""
    if tile.kind == apps.BANNER:
        return {"thumb": picture(tile.image, banner)}
    if tile.kind == apps.STORE:
        return {"thumb": STORE_TILE}
    if tile.kind == apps.TEXT:
        return {"surface": SURFACE}
    return {"surface": SURFACE, "icon": picture(tile.image, icon)}


def tile_labels(tile):
    """The words a tile draws over its surface: the name under an icon (name), or the name alone
    in its middle (title); a banner says its own."""
    return {"name": tile.label if tile.kind == apps.ICON else "",
            "title": tile.label if tile.kind == apps.TEXT else ""}


# ----- ?row=apps ---------------------------------------------------------------------------

def run(argv):
    """The row's tiles: label, picture (the app's banner, or its icon drawn on a tile), the marks
    (new: NUEVA; last: ÚLTIMA) and how OK opens it (launch: StartAndroidActivity's parameters). The
    hero's fields serve Inicio without the carousel, where the apps row is the first under the hero."""
    handle = int(argv[1])
    addon = xbmcaddon.Addon(PLUGIN)
    state = load(addon)
    tiles = apps.tiles(state)
    listed = []
    if tiles:
        string = addon.getLocalizedString
        meta, new_meta, hint = string(APP_META), string(NEW_META), string(APP_HINT)
        for tile in tiles:
            item = xbmcgui.ListItem(tile.label, offscreen=True)
            item.setArt(tile_art(tile))
            item.setProperties(dict(tile_labels(tile), kind="app", package=tile.package, tile=tile.kind,
                                    launch=tile.launch))
            item.setProperties({"new": "true" if tile.new else "", "last": "true" if tile.last else "",
                                "meta": new_meta if tile.new else meta, "plot": hint, "tone": tone(tile.package),
                                "titlesize": "l" if len(tile.label) <= 14 else "m" if len(tile.label) <= 22 else "s"})
            # A path of its own: a row listed again keeps the focus on the same app
            listed.append((BASE + "?action=noop&app=" + tile.package, item, False))
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    xbmcplugin.addDirectoryItems(handle, listed)
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)
    version = argv[2].partition("&v=")[2].partition("&")[0] if len(argv) > 2 else ""
    HOME.setProperty(LISTED, version)


# ----- opening -----------------------------------------------------------------------------

def open_app(package, launch):
    """Open an app as its tile does: the service hears of it first (the last app, its new mark),
    then Android opens it. On a computer nothing opens (the service logs it)."""
    xbmc.executebuiltin("NotifyAll(service.kodyfin,app.{})".format(package))
    if holds(ANDROID):
        xbmc.executebuiltin("StartAndroidActivity({})".format(launch))


def open_android_settings(page=None):
    """Ajustes de Android (L33), or one of its pages: through the companion when there is one."""
    launch = apps.settings_launch(load()["companion"], page)
    xbmc.executebuiltin("NotifyAll(service.kodyfin,android.settings)")
    if holds(ANDROID):
        xbmc.executebuiltin("StartAndroidActivity({})".format(launch))
    else:
        log("Android's settings{}: nothing to open on this platform".format(" ({})".format(page) if page else ""))


# ----- the tile's menu (L21) ---------------------------------------------------------------

def focused_tile():
    """The package of the tile with the focus on Inicio, or ""."""
    if not holds("Window.IsActive(home) + Control.HasFocus({})".format(APPS_LIST)):
        return ""
    source = "Container({}).ListItem.Property".format(APPS_LIST)
    return xbmc.getInfoLabel(source + "(package)") if xbmc.getInfoLabel(source + "(kind)") == "app" else ""


def ask(heading, options, eyebrow=""):
    """Our item menu's dialog (DialogSelect.xml in its detailed form, as router.ask): options are
    (label, icon, value). The index picked, or None."""
    HOME.setProperty("kodyfin.menu.eyebrow", eyebrow)
    HOME.setProperty("kodyfin.menu.progress", "")
    HOME.setProperty("kodyfin.menu", "true")
    entries = []
    for label, icon, value in options:
        entry = xbmcgui.ListItem(label, value, offscreen=True)
        entry.setProperty("icon", icon)
        entries.append(entry)
    try:
        choice = xbmcgui.Dialog().select(heading, entries, useDetails=True)
    finally:
        for key in ("eyebrow", "progress"):
            HOME.clearProperty("kodyfin.menu." + key)
        HOME.clearProperty("kodyfin.menu")
    return None if choice < 0 else choice


def choose_app(choices, eyebrow, heading):
    """Añadir app (board L24): the TV's apps not on the row, each with its picture, in our select
    dialog. The index chosen, or None."""
    HOME.setProperty("kodyfin.menu.eyebrow", eyebrow)
    HOME.setProperty("kodyfin.menu", "true")
    entries = []
    for app in choices:
        # The same picture as on the row, small (DialogSelect.xml's app rows: Property(tile))
        entry = xbmcgui.ListItem(app.label, offscreen=True)
        entry.setArt(tile_art(app, *PICKER))
        entry.setProperties(dict(tile_labels(app), tile=app.kind))
        entries.append(entry)
    try:
        choice = xbmcgui.Dialog().select(heading, entries, useDetails=True)
    finally:
        HOME.clearProperty("kodyfin.menu.eyebrow")
        HOME.clearProperty("kodyfin.menu")
    return None if choice < 0 else choice


def menu(package=None):
    """The long press of OK on a tile: Abrir, Mover (the Mover window, L22), Quitar de Inicio (the
    app stays installed; never the Play Store) and Ordenar en Ajustes (Ajustes' Aplicaciones)."""
    package = package or focused_tile()
    state = load()
    index = apps.position(state, package)
    if index is None:
        return
    tile = apps.tiles(state)[index]
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    choices = [("open", string(OPEN), "open", ""), ("move", string(MOVE), "move", string(MOVE_NOTE))]
    if apps.removable(package):
        choices.append(("remove", string(REMOVE), "minus", string(REMOVE_NOTE)))
    choices.append(("arrange", string(ARRANGE), "order", string(ARRANGE_NOTE)))
    # In capitals, as the item menu's line over a title (L21: APLICACIÓN · 3 DE 6 EN INICIO)
    eyebrow = string(APP_EYEBROW).format(n=index + 1, total=len(state["order"])).upper()
    picked = ask(tile.label, [choice[1:] for choice in choices], eyebrow=eyebrow)
    if picked is None:
        return
    action = choices[picked][0]
    if action == "open":
        open_app(package, tile.launch)
    elif action == "move":
        from resources.lib import appmove
        xbmc.sleep(200)  # our menu's dialog is still closing: the window opens once it has gone
        appmove.run(package)
    elif action == "remove":
        remove(package)
    elif action == "arrange":
        xbmc.executebuiltin("RunScript({},settings,{})".format(PLUGIN, SECTION))


def remove(package):
    """Quitar de Inicio. The focus stays on the row, on the tile that takes the place."""
    state = load()
    changed = apps.remove(state, package)
    if changed is not state:
        save(changed, "{} off Inicio".format(package))
    return changed


def move(package, index):
    state = load()
    changed = apps.move(state, package, index)
    if changed["order"] != state["order"]:
        save(changed, "{} moved to place {}".format(package, index + 1))
    return changed


def add(package):
    """Añadir app: at the end of the household's apps."""
    state = load()
    changed = apps.add(state, package)
    if changed is not state:
        save(changed, "{} added to Inicio".format(package))
    return changed
