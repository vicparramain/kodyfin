"""Pages and page rows listed again at once (kodyfin.pagecache; spec: Performance, Pages at once).

default.py asks serve() first. A page or row kept and still good lists from its file here: no router,
no server, no json (json brings re, and in the PC's Kodi the standard library compiles anew in every
call). Anything else goes on to the router, which lists through Listing and Item, the same data this
lists again, and keeps it for next time.

Nothing here touches Kodi's GUI lock before the listing ends: a window property, a condition or an
xbmcgui.Window waits while the video window's drawing thread waits for this listing, which it does
holding that lock, so the call would last until the busy dialog shows (100 ms) whatever it did.
xbmc.getInfoLabel, xbmc.getLanguage, add-on settings and files take no such lock.
"""

import os
import time

import xbmc
import xbmcgui
import xbmcplugin
import xbmcvfs

from kodyfin import pagecache

PLUGIN = "plugin.video.kodyfin"
BASE = "plugin://plugin.video.kodyfin/"


def folder():
    """The plugin's kept listings (pages/fast in its profile)."""
    profile = xbmcvfs.translatePath("special://profile/addon_data/{}/".format(PLUGIN))
    return os.path.join(profile, "pages", pagecache.FOLDER)


def stamp():
    """What a kept listing must have been made with: this code (the times of the plugin's and the
    module's folders of code, which an install makes anew and Python then writes its __pycache__
    in), Kodi's language, the settings file's time and the colour theme."""
    profile = xbmcvfs.translatePath("special://profile/addon_data/{}/".format(PLUGIN))
    return pagecache.stamp_of(os.path.join(profile, "settings.xml"), os.path.dirname(os.path.abspath(__file__)),
                              os.path.dirname(os.path.abspath(pagecache.__file__)),
                              xbmc.getLanguage(xbmc.ISO_639_1), xbmc.getInfoLabel("Skin.CurrentColourTheme"))


SLOT = "artslot"  # in the kept listings' folder: the item page listed last and its set of pictures


def art_slot(item_id):
    """"a" or "b": which of an item page's two sets of pictures shows this page (Includes.xml's
    PagePictures). A page other than the last one listed takes the other set, whose pictures Kodi
    let go as they hid, so no picture of the last page shows on this one, even when the window goes
    from one page to the other with no frame drawn between (Back to a kept page, which lists within
    Kodi's wait). The same page listed again (in place) keeps its set and its pictures."""
    path = os.path.join(folder(), SLOT)
    try:
        with open(path, encoding="utf-8") as stored:
            last_id, _, last_slot = stored.read().partition(" ")
    except OSError:
        last_id, last_slot = "", ""
    if last_id == item_id and last_slot in ("a", "b"):
        return last_slot
    slot = "b" if last_slot == "a" else "a"
    try:
        os.makedirs(folder(), exist_ok=True)
        with open(path, "w", encoding="utf-8") as stored:
            stored.write(item_id + " " + slot)
    except OSError:
        pass
    return slot


def opening(found, params, properties):
    """The properties a page takes from how it was opened (pagecache.VOLATILE), never kept: the router's
    person and Mi lista pages set these too (person_page, mylist_page), and a kept page gets them here
    from its own query. properties: the page's others, kodyfin. names."""
    if found == ("page", "person"):
        opened = params.get("t", "")
        return {"kodyfin.t": opened,
                "kodyfin.filterkey": "{}|{}".format(properties.get("kodyfin.personkey", ""), opened),
                "kodyfin.eyebrow": params.get("from", ""), "kodyfin.castindex": params.get("ci", ""),
                "kodyfin.fromplayer": "true" if params.get("player") else ""}
    if found == ("page", "mylist"):
        return {"kodyfin.t": params.get("t", "")}
    return {}


# ----- what the router lists, as data ---------------------------------------------------------

class Tag(object):
    """The calls the router makes on a listed item's video tag."""

    __slots__ = ("title", "plot", "mediatype", "resume")

    def __init__(self):
        self.title, self.plot, self.mediatype, self.resume = None, None, None, None

    def setTitle(self, title):
        self.title = title

    def setPlot(self, plot):
        self.plot = plot

    def setMediaType(self, mediatype):
        self.mediatype = mediatype

    def setResumePoint(self, position, total=0.0):
        self.resume = (float(position), float(total))

    def data(self):
        return [self.title, self.plot, self.mediatype] + list(self.resume or (None, None))


class Item(object):
    """A listed item as the router builds it, with the ListItem calls it makes, kept as data: Kodi's
    ListItem is made of it as the listing ends (real), and of the same data from the cache."""

    __slots__ = ("label", "label2", "properties", "art", "tag")

    def __init__(self, label="", label2="", offscreen=True):
        self.label, self.label2, self.properties, self.art, self.tag = label, label2, {}, {}, None

    def setArt(self, art):
        self.art.update(art)

    def setProperties(self, values):
        for name, value in values.items():
            self.properties[name.lower()] = value  # Kodi's names are not case-sensitive

    def setProperty(self, name, value):
        self.properties[name.lower()] = value

    def getProperty(self, name):
        return self.properties.get(name.lower(), "")

    def setLabel2(self, label):
        self.label2 = label

    def getVideoInfoTag(self):
        if self.tag is None:
            self.tag = Tag()
        return self.tag

    def data(self, url, folder):
        return [url, bool(folder), self.label, self.label2, dict(self.properties), dict(self.art),
                self.tag.data() if self.tag is not None else None]


def real(data):
    """Kodi's ListItem of an item's data (Item.data). offscreen: no GUI lock."""
    _, _, label, label2, properties, art, tag = data
    item = xbmcgui.ListItem(label, label2, offscreen=True)
    if art:
        item.setArt(art)
    if properties:
        item.setProperties(properties)
    if tag is not None:
        title, plot, mediatype, position, total = tag
        info = item.getVideoInfoTag()
        if title is not None:
            info.setTitle(title)
        if plot is not None:
            info.setPlot(plot)
        if mediatype is not None:
            info.setMediaType(mediatype)
        if position is not None:
            info.setResumePoint(position, total or 0.0)
    return item


class Listing(object):
    """The container properties and the category a call lists (the router's publish and category),
    passed on to Kodi as they come unless the call only makes a listing to keep (handle -1, a
    background refresh)."""

    def __init__(self, handle):
        self.handle, self.properties, self.category = handle, {}, ""

    def set(self, values):
        for name, value in values.items():
            self.properties["kodyfin." + name] = value
            if self.handle >= 0:
                xbmcplugin.setProperty(self.handle, "kodyfin." + name, value)

    def name(self, category):
        self.category = category
        if self.handle >= 0:
            xbmcplugin.setPluginCategory(self.handle, category)


def finish(handle, items, content=True):
    """Hand the items ([(url, data)]) to Kodi and end the listing."""
    if content:
        xbmcplugin.setContent(handle, "videos")
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    xbmcplugin.addDirectoryItems(handle, [(data[0], real(data), data[1]) for data in items])
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)


# ----- a page made anew: its first requests go out before the router loads ------------------------

AHEAD = {}  # {(request, item id): kodyfin.jobs.Job} started by ahead, taken by the router (taken)
ASKS = {"item": "item", "seasons": "seasons", "next": "next_episode"}  # request: Client method


def ahead(params):
    """An item page with no good kept listing: its first requests (the item, and a series' seasons
    and next episode) go to the server now, each in a thread, while the router loads, whose imports
    take as long as an answer or longer (the TV's CPU; the PC's Kodi compiles the standard library
    anew in every call). The router takes them (taken) and asks only for what is not here."""
    if params.get("page") != "item" or not params.get("id"):
        return
    import xbmcaddon

    from kodyfin import jobs
    addon = xbmcaddon.Addon(PLUGIN)
    server, token, user, device = (addon.getSetting(key) for key in ("server_url", "token", "user_id", "device_id"))
    if not (server and token and user):
        return
    version, item_id = addon.getAddonInfo("version"), params["id"]

    def ask(request):
        from kodyfin import jellyfin  # the first thread imports it; the others wait for that
        api = jellyfin.Client(server, token, user, device or "kodyfin", device="Kodi", version=version)
        value = getattr(api, ASKS[request])(item_id)
        if request == "next" and value and value.get("SeasonId"):
            # The season the page opens on is the next episode's: its episodes go out now too
            AHEAD[("episodes", value["SeasonId"])] = jobs.Job(api.episodes, item_id, value["SeasonId"])
        return value
    for request in ["item"] + (["seasons", "next"] if params.get("kind") == "series" else []):
        AHEAD[(request, item_id)] = jobs.Job(ask, request)


def taken(request, item_id):
    """The Job that ahead started for this request ("item", "seasons", "next" by the item's id, or
    "episodes" by the season's), or None: its result() waits for the answer, or raises its error."""
    return AHEAD.pop((request, item_id), None)


# ----- listed again from the cache -------------------------------------------------------------

LISTED = []  # holds True once serve has handed its listing to Kodi
WAIT_STEP = 0.03  # s between two looks at a page a prefetch is making


def made_meanwhile(kept, name, found, item_id):
    """(entry, verdict) of a page a prefetch is making now (kodyfin.prefetch: the focus rested on its card
    before OK), waited for, as its requests are on their way already; (None, None) when none is under way
    or it kept nothing good. pagecache.MAKING_FOR bounds the wait."""
    if pagecache.being_made(kept, item_id) is None:
        return None, None
    now_stamp = stamp()
    while True:
        time.sleep(WAIT_STEP)
        under_way = pagecache.being_made(kept, item_id) is not None
        value = pagecache.load(kept, name)
        if value is not None and tuple(value.get("route") or ()) == found:
            state = pagecache.verdict(value, now_stamp, pagecache.epochs(kept))
            if state is not None:
                return value, state
        if not under_way:
            return None, None


def attempt(argv):
    """serve, for default.py: True when the listing went to Kodi. A kept listing that cannot be read
    or listed again goes on to the router, which makes it anew; once Kodi has the listing, never."""
    try:
        return serve(argv)
    except Exception as error:  # a kept listing must never keep a page from showing
        xbmc.log("kodyfin: kept listing: {!r}".format(error), xbmc.LOGWARNING)
        return bool(LISTED)


def serve(argv):
    """List what argv asks for from its kept entry, when it holds a good one. True when listed."""
    started = time.perf_counter()
    query = argv[2]
    params = pagecache.parse(query)
    found, name = pagecache.route(params), pagecache.key(params)
    if found is None or name is None:
        return False
    kept = folder()
    value = pagecache.load(kept, name)
    state = None
    if value is not None and tuple(value.get("route") or ()) == found:
        state = pagecache.verdict(value, stamp(), pagecache.epochs(kept))
    if state is None and found in (("page", "item"), ("page", "mylist")):
        value, state = made_meanwhile(kept, name, found, params.get("id", "") if found == ("page", "item")
                                      else pagecache.MYLIST)
    elif state is None and found == ("page", "games"):
        # Juegos being made ahead (its rail icon's rest): wait for it rather than both making it
        value, state = made_meanwhile(kept, name, found, "place-games")
    elif state is None and found == ("page", "library") and params.get("kind") and not params.get("id"):
        # The rail's grid being made ahead (kodyfin.prefetch.PLACE_PAGES): wait for it, then make it with
        # what it kept, rather than both working out every title at once
        made_meanwhile(kept, name, found, "place-" + params["kind"])
    if state is None:
        ahead(params)
        return False
    handle = int(argv[1])
    properties = dict(value["properties"])
    properties.update(opening(found, params, properties))
    if found[0] == "page":
        # The path this call came by: the skin draws a page only while it is the window's (PageCurrent)
        properties["kodyfin.path"] = argv[0] + query
    if found == ("page", "item"):
        properties["kodyfin.artslot"] = art_slot(properties.get("kodyfin.id", ""))
    if found in pagecache.GRIDS:
        properties = pagecache.with_opening(properties, pagecache.parse(value.get("query") or "").get("t", ""), params.get("t", ""))
    for prop, prop_value in properties.items():
        xbmcplugin.setProperty(handle, prop, prop_value)
    if value["category"]:
        xbmcplugin.setPluginCategory(handle, value["category"])
    for path, text in value.get("writes") or ():  # what its listing notes (Juegos' rows on show)
        try:
            with open(path + ".tmp", "w", encoding="utf-8") as written:
                written.write(text)
            os.replace(path + ".tmp", path)
        except OSError:
            pass
    finish(handle, value["items"], content=value.get("content", True))
    LISTED.append(True)
    if value.get("then"):
        xbmc.executebuiltin(value["then"])  # what its listing starts (Juegos' scan for new games)
    xbmc.log("kodyfin: {}={} listed {} at once in {:.0f} ms ({})".format(
        found[0], found[1], len(value["items"]), (time.perf_counter() - started) * 1000, state), xbmc.LOGDEBUG)
    if state == "stale":
        # Made again in the background, never waited for: shown in place should it have changed
        xbmc.executebuiltin("RunPlugin({}?action=refresh&q={}&path={})".format(
            BASE, pagecache.quote(query.lstrip("?")), pagecache.quote(argv[0] + query)))
    return True
