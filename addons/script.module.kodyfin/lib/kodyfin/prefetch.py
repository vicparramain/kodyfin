"""A page made before its OK (spec: Performance, Page speed).

A page with a good kept listing (kodyfin.pagecache) opens within Kodi's own start of the call; one made
anew waits for the router's imports and the server's answers first, a second or more on the TV, and
every title's first opening of the day is made anew. So the focus resting REST seconds on a card that
opens a page (a film's or a series' of the server's) tells service.kodyfin the user may open it: the
plugin then makes that page and its rows and keeps them (the plugin's ?action=prefetch), with no change
on screen. Its opening lists them at once; an opening that comes while the page is being made waits for
it (pagecache.being_made) rather than asking the server the same again.

One page at a time, never while a video plays or once nobody has pressed a key for ACTIVE_FOR seconds,
and none for a page whose listing is kept and good. A title asked for and not kept (the server failed)
is not asked again for RETRY seconds.

No Kodi imports: service.kodyfin's resources/lib/prefetcher.py reads the focus and runs the plugin.
"""

REST = 0.8  # s the focus rests on one card before its page is made
# s since the last key after which nothing is made: a card the focus came to by itself (the carousel's
# picks moving on after 15 s, Inicio left on) is no sign of a user about to press OK
ACTIVE_FOR = 10.0
BUSY_FOR = 6.0  # s a prefetch is taken to be under way (one at a time), unless its page is kept sooner
RETRY = 120.0  # s before a title whose prefetch kept nothing is asked for again
KINDS = ("movie", "series")
# Lists whose OK plays rather than opening a page: Seguir viendo (Home's 5000)
PLAYS = {"Home.xml": ("5000",)}
# Windows whose lists open item pages with OK: Inicio, the video window's pages (Mi lista, a page's rows,
# a person's, a grid) and Buscar
WINDOWS = ("Home.xml", "MyVideoNav.xml", "script-kodyfin-search.xml")
# A control whose card is another list's item: the carousel's Ver ficha shows its list's pick
STANDS_FOR = {("Home.xml", "5091"): "5050"}
# The views of the video window's own listing (the page's item, the grid's posters are a view too: 52)
VIEWS = ("50", "51", "53", "57", "58", "500")


def card_list(window, control):
    """The list whose focused item is the card OK would open, for the window and control in focus, or
    None (a button, a view of the page itself, Seguir viendo)."""
    if window not in WINDOWS or not control or not control.isdigit():
        return None
    control = STANDS_FOR.get((window, control), control)
    if control in PLAYS.get(window, ()) or (window == "MyVideoNav.xml" and control in VIEWS and control != "52"):
        return None
    return control


def page_queries(item_id, kind, season=None):
    """The page's query, then its rows' as the skin asks for them (MyVideoNav.xml, Includes.xml's paths):
    a film's Reparto, saga and Más como esta; a series' seasons, episodes (of the season the page opens on,
    once known), Reparto and Más como esta."""
    if kind == "series":
        rows = ["row=seasons&id={}".format(item_id)]
        if season:
            rows.append("row=episodes&series={}&season={}".format(item_id, season))
        rows += ["row=cast&id={}".format(item_id), "row=similar&id={}".format(item_id)]
        return ["page=item&id={}&kind=series".format(item_id)] + rows
    return ["page=item&id={}&kind=movie".format(item_id), "row=cast&id={}".format(item_id),
            "row=saga&id={}".format(item_id), "row=similar&id={}".format(item_id)]


MYLIST_ICON = "9002"  # the rail's Mi lista: a rest on it makes Mi lista's page and rows (mylist_queries)


def mylist_queries(version=None, movies=True, shows=True):
    """Mi lista's page's query, then its rows' for the version the page lists (its kodyfin.v), as the skin
    asks for them (MyListIncludes.xml)."""
    rows = []
    if version:
        rows += ["row=mylist&kind=movies&v={}".format(version)] if movies else []
        rows += ["row=mylist&kind=shows&v={}".format(version)] if shows else []
    return ["page=mylist"] + rows


def mylist_path():
    return "plugin://plugin.video.kodyfin/?action=prefetch&page=mylist&control={}".format(MYLIST_ICON)


# The rail's places whose page the plugin makes (Includes.xml's Rail, its relay 9010): made ahead as the
# focus comes to their icon, under the rail's own rest, and listed at once as they open. Mi lista keeps its
# page and rows (mylist_queries); a grid of every film or series keeps what it worked out and the posters
# it fetched (kodyfin.grid's own keeping), which its opening then reuses. Buscar and Ajustes are scripts:
# nothing to make ahead. A place to come (Anime, Documentales, En directo) adds its icon and its page here.
PLACE_PAGES = {"mylist": (MYLIST_ICON, "page=mylist"), "movies": ("9006", "page=library&kind=movies"),
               "shows": ("9007", "page=library&kind=shows"), "anime": ("9011", "page=library&kind=anime"),
               "docs": ("9012", "page=library&kind=docs"), "games": ("9004", "page=games")}
GRID_PLACES = ("movies", "shows", "anime", "docs")  # kept under their stable key, made ahead when Kodi is idle
IDLE_FOR = 20  # s with no key before a grid place no longer kept is made in the background
# s the focus stays on a rail icon before its place is made ahead: passing icons on the way to another place
# starts nothing (the TV: Mi lista's call took 1.2 s to start while the walk past four grids had begun theirs)
PLACE_REST = 0.2
# The niceness a prefetch's thread takes (os.nice, where there is one): what the user opens meanwhile, a page
# or another place, goes first on the CPU
NICE = 10
PLACE_AGAIN = 600.0  # s before a place made ahead with nothing kept to tell (a grid) is made again


def place_path(place, background=False):
    icon, _ = PLACE_PAGES[place]
    return "plugin://plugin.video.kodyfin/?action=prefetch&place={}&control={}{}".format(
        place, icon, "&bg=1" if background else "")


def place_marker(place):
    """The marker of a place being made (pagecache.making): Mi lista's, or the grid's by its kind."""
    return "mylist" if place == "mylist" else "place-" + place


def plugin_path(item_id, kind, control="", listed=""):
    """The plugin's call that makes the page: the card's id and kind, and where it was focused (the control
    with the focus and the list whose item it is), so the call stops once the user has moved on."""
    return "plugin://plugin.video.kodyfin/?action=prefetch&id={}&kind={}&control={}&list={}".format(
        item_id, kind, control, listed)


def still_wanted(item_id, control, listed, focused, focused_item, folder_path):
    """Whether a prefetch goes on with its next step: its page is opening or on show (the window's path
    names it: an OK came), or the focus is still on its card. Else the user moved on (to the rail, another
    row, another place), and the prefetch would only compete with what they opened instead (Mi lista on the
    TV: its interpreter took 348 ms, against 94, while a card's prefetch ran)."""
    if item_id and item_id in folder_path or (item_id == "mylist" and "page=mylist" in folder_path):
        return True
    if item_id.startswith("place-"):  # a grid of the rail's: its path names its kind
        kind = item_id[len("place-"):]
        return focused == control or ("page=library" in folder_path and "kind=" + kind in folder_path)
    if item_id == "mylist":  # the rail's icon, which no list holds
        return focused == control
    return bool(control) and focused == control and focused_item == item_id


class Rest:
    """The card in focus and since when. seen() names it once it has rested REST seconds, and again at
    each look until the caller settles it: started() (its prefetch runs) or kept() (nothing to make)."""

    def __init__(self):
        self.card, self.since, self.settled = None, None, False
        self.busy_until = 0.0  # no other prefetch starts before (the plugin's own marker holds after)
        self.tried = {}  # item id: when its prefetch was run

    def seen(self, card, now):
        """card: (item id, kind) in focus now, or None. Returns the card whose page is due now, or None."""
        if card != self.card:
            self.card, self.since, self.settled = card, now, False
            return None
        if card is None or self.settled or now - self.since < REST or now < self.busy_until:
            return None
        if now - self.tried.get(card[0], -RETRY) < RETRY:
            self.settled = True
            return None
        return card

    def started(self, card, now):
        """A prefetch runs for card from now: no other one starts for BUSY_FOR seconds."""
        self.settled = True
        self.busy_until = now + BUSY_FOR
        self.tried[card[0]] = now
        for item_id in [key for key, when in self.tried.items() if now - when >= RETRY]:
            del self.tried[item_id]

    def kept(self):
        """The card in focus needs nothing made: its page and rows are kept."""
        self.settled = True

    def succeeded(self, item_id):
        """A prefetch kept its page: should the page be forgotten later (a mark), the next rest makes it
        again at once. RETRY holds only a title whose prefetch kept nothing."""
        self.tried.pop(item_id, None)
        self.busy_until = 0.0
