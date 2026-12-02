"""Pages of the video window listed again at once (spec: Performance, Pages at once).

Kodi's video window waits for a page's plugin call on its drawing thread: nothing is drawn for up to
100 ms (CGUIDialogBusy::WaitOnEvent), then the busy dialog stays until the call lists. The plugin keeps
what each page and each of its rows listed, the container's properties and the items as data, and the
next opening lists that again (resources/lib/fastpage.py): no server, no router, nothing but this
module and a file read.

An entry is listed again while it is good:
- made by the same code (the times of the plugin's and this module's folders of code: an install
  makes them anew, and Python writes its __pycache__ in them after), in the same language, with the
  same settings (their file's time) and colour theme (dark logos are marked by it): the stamp;
- made after the last change it could show. Made is when its call began, so a listing whose server
  answers came before a change is never kept as good. The service touches EPOCH when everything may
  have changed (the server index synced, Trakt's marks, the daily rows); playback and the plugin's
  marks forget the pages of the titles they changed (forget) and touch ROWS, as any row may show their
  marks (Más como esta, the saga, an episode's progress, Mi lista's cards);
- made today and young enough: a page MAX_AGE, a row ROW_MAX_AGE (Próximamente says "mañana", and
  another device may have watched something).
A page older than FRESH is listed and made again in the background (router's refresh): what another
device changed shows in place when it is still on show, or at the next opening.

No Kodi imports: the plugin passes the folder and the stamp. Entries are marshal data (dicts, lists,
strings and numbers), which loads with no module to import (json brings re and its compiler).
"""

import marshal
import os
import time

FOLDER = "fast"  # in the plugin's page cache (pages/fast)
EPOCH = "epoch"  # its time: when everything kept may have changed
ROWS = "rows"  # its time: when the household's marks or saved titles last changed
LAYOUT = 1  # of an entry; another one is never read
FRESH = 120  # s: a page younger than this is listed as it is; older, it is made again in the background
MAX_AGE = 6 * 3600  # s: an older page is made again before it shows
ROW_MAX_AGE = 30 * 60  # s: rows and lists of cards, whose marks another device may have changed
KEEP = 400  # entries at most; the oldest go first

# What tells a listing from another, by route: the query's names whose values make the entry's name.
# The others say how the page was opened (t, from, ci, player) or reload a row whose entry is no longer
# good anyway (w, the marks' time). None: the whole query, as a grid's items carry its opening (t).
ROUTES = {
    ("page", "item"): ("id",),
    ("page", "person"): ("tmdb", "name", "match", "person"),
    ("page", "mylist"): (),
    ("page", "library"): None,
    ("page", "genre"): None,
    ("row", "cast"): ("id",),
    ("row", "similar"): ("id",),
    ("row", "saga"): ("id",),
    ("row", "seasons"): ("id",),
    ("row", "episodes"): ("series", "season"),
    ("row", "person"): ("key", "part", "filter"),
    # Mi lista's rows, by the version of the page they list (v): a new version is a new entry, made ahead
    # as the focus rests on Mi lista's rail icon (kodyfin.prefetch)
    ("row", "mylist"): ("kind", "v"),
    # Juegos (the plugin's gamespage.py) by its pills, and its rows by the page's version (v) too: each entry
    # holds the files it was made of (the games' index, the played and favourite marks, the covers), whose
    # times end it (verdict), so a game added, deleted, played or marked lists them anew
    ("page", "games"): ("sort", "fav"),
    ("row", "games"): ("row", "n", "sort", "fav", "v"),
}
# Listings that show the household's marks, whose entries ROWS ends; the others end only by EPOCH or
# by forget (a page of a title)
MARKED = {("page", "mylist"), ("row", "mylist"), ("page", "library"), ("page", "genre"), ("row", "similar"),
          ("row", "saga"),
          ("row", "seasons"), ("row", "episodes"), ("row", "person")}
# Pages made again in the background once they are FRESH no more; the others are made again when old
REFRESHED = {("page", "item"), ("page", "person"), ("page", "mylist")}
# A grid's (a library's, a genre's, the rail's merged ones): named without OPENING, kept as long as a page
# (MAX_AGE), never made again in the background on a reopening; what changes it ends it (MARKED, EPOCH, the
# library choice in the settings' stamp)
GRIDS = {("page", "library"), ("page", "genre"), ("page", "games"), ("row", "games")}
OPENING = ("t", "u", "w")
# Per opening, never kept: what fastpage.opening sets from the query
VOLATILE = ("t", "w", "from", "ci", "player")


def route(params):
    """(kind, name) of a query's route, or None for one never kept (actions, Inicio's rows)."""
    if params.get("page") == "games":  # Juegos' rows are ?page=games&...&row=<which>
        if params.get("self") or (params.get("row") and not params.get("v")):
            return None  # its own item's path; a row with no page version
        return ("row", "games") if params.get("row") else ("page", "games")
    for kind in ("page", "row"):
        name = params.get(kind)
        if name:
            found = (kind, name)
            if found not in ROUTES or (found == ("row", "saga") and not params.get("id")):
                return None  # ?row=saga without an id is Inicio's Termina la saga
            if found == ("row", "mylist") and (params.get("kind") not in ("movies", "shows") or not params.get("v")):
                return None  # its empty page's Top 10 follows the watched stamp, not a version
            return found
    return None


def key(params):
    """The entry's file name for a query's params ({name: value}), or None. A title's page is named by
    its id (forget finds it so); the others by a digest of what tells them apart."""
    found = route(params)
    if found is None:
        return None
    names = ROUTES[found]
    if found == ("page", "item"):
        item_id = params.get("id", "")
        return "item-" + item_id + ".bin" if _is_id(item_id) else None
    if names is None:
        # A grid by what it shows, not by its opening (t), its pills' stamp (u) or the marks' (w): opened again
        # it lists from here, its pills' URLs given this opening's t (fastpage.serve)
        parts = sorted((name, value) for name, value in params.items() if name not in OPENING)
    else:
        parts = [(name, params.get(name, "")) for name in names]
    text = "&".join("{}={}".format(name, value) for name, value in [found] + parts)
    return "{}-{}-{}.bin".format(found[0], found[1], _digest(text))


def _is_id(value):
    return 0 < len(value) <= 64 and all(character in "0123456789abcdefABCDEF-" for character in value)


def _digest(text):
    """A short, stable name for text (FNV-1a, 64 bits: no hashlib to import)."""
    value = 0xcbf29ce484222325
    for byte in text.encode("utf-8"):
        value = ((value ^ byte) * 0x100000001b3) & 0xffffffffffffffff
    return "{:016x}".format(value)


def stamp(plugin_code, module_code, language, settings_time, theme):
    """What an entry must have been made with to be listed again."""
    return (LAYOUT, plugin_code, module_code, language, settings_time, theme)


def stamp_of(settings_file, plugin_code_folder, module_code_folder, language, theme):
    """stamp() from the files' times: the plugin's settings file and its folders of code (the plugin's
    resources/lib and this module's folder), as the plugin's fastpage.stamp and service.kodyfin's prefetch
    read them alike."""
    times = []
    for path in (settings_file, plugin_code_folder, module_code_folder):
        try:
            times.append(int(os.stat(path).st_mtime))
        except OSError:
            times.append(0)
    settings, plugin, module = times
    return stamp(plugin, module, language, settings, theme)


# ----- a page being made (kodyfin.prefetch) ---------------------------------------------------------

MAKING = "making-"  # its marker's name before the page's id: a prefetch is making that page now
# s a marker holds, the longest an opening waits for it: a prefetch that left one behind (Kodi stopped it)
# is passed over then. The prefetch writes it again once the router has loaded, before its requests.
MAKING_FOR = 6.0


MYLIST = "mylist"  # Mi lista's marker name, beside the item pages' ids


def _is_marker(name):
    return name == MYLIST or _is_id(name) or (name.startswith("place-") and name[6:].isalpha() and len(name) < 32)


def making(folder, item_id):
    """A prefetch starts making this page: an opening meanwhile waits for it (made_by_now) rather than
    asking the server the same again."""
    if not _is_marker(item_id):
        return
    os.makedirs(folder, exist_ok=True)
    with open(os.path.join(folder, MAKING + item_id), "w", encoding="utf-8") as stored:
        stored.write("{:.3f}".format(time.time()))


def made(folder, item_id):
    """The prefetch is done with this page, kept or not."""
    try:
        os.remove(os.path.join(folder, MAKING + item_id))
    except OSError:
        pass


def being_made(folder, item_id, now=None):
    """Seconds a prefetch has been making this page, or None when none is (or its marker is too old)."""
    if not _is_marker(item_id):
        return None
    try:
        since = os.stat(os.path.join(folder, MAKING + item_id)).st_mtime
    except OSError:
        return None
    age = (time.time() if now is None else now) - since
    return age if -1.0 <= age < MAKING_FOR else None


# ----- entries ---------------------------------------------------------------------------------

def entry(found, query, made, stamp_now, properties, category, items):
    """An entry: properties {name: value} set on the container (kodyfin.*), the plugin category, and
    items [(url, folder, label, label2, properties, art, tag)], tag (title, plot, mediatype, resume
    position, resume total) or None."""
    return {"layout": LAYOUT, "route": list(found), "query": query, "made": made,
            "day": time.strftime("%Y-%m-%d", time.localtime(made)), "stamp": list(stamp_now),
            "properties": dict(properties), "category": category or "", "items": [list(item) for item in items]}


def save(folder, name, value):
    """Written whole and then moved: rows load several at once, and a reader never sees half a file.
    Over KEEP entries, the oldest go."""
    os.makedirs(folder, exist_ok=True)
    path = os.path.join(folder, name)
    temporary = path + ".tmp"
    with open(temporary, "wb") as stored:
        stored.write(marshal.dumps(value))
    os.replace(temporary, path)
    _prune(folder)


def load(folder, name):
    """The entry named so, or None (none kept, unreadable, another layout or Python's marshal format)."""
    try:
        with open(os.path.join(folder, name), "rb") as stored:
            value = marshal.loads(stored.read())
    except (OSError, ValueError, EOFError, TypeError):
        return None
    return value if isinstance(value, dict) and value.get("layout") == LAYOUT else None


def verdict(value, stamp_now, epochs, now=None):
    """"fresh" (list it), "stale" (list it and make it again in the background) or None (make it
    now). epochs: (EPOCH's time, ROWS' time), 0 for one never touched."""
    now = time.time() if now is None else now
    found = tuple(value.get("route") or ())
    made = value.get("made") or 0
    if tuple(value.get("stamp") or ()) != tuple(stamp_now) or made <= epochs[0]:
        return None
    if found in MARKED and made <= epochs[1]:
        return None
    for path, then in value.get("files") or ():
        if _changed(path) != then:
            return None  # a file it was made of changed since
    age = now - made
    longest = MAX_AGE if found in REFRESHED or found in GRIDS else ROW_MAX_AGE
    if not 0 <= age < longest or value.get("day") != time.strftime("%Y-%m-%d", time.localtime(now)):
        return None
    if found in REFRESHED and age >= FRESH:
        return "stale"
    return "fresh"


def files_of(paths):
    """[[path, its time]] of the files an entry is made of, taken before it is made: verdict ends the entry
    once one has another time (0: none there)."""
    return [[path, _changed(path)] for path in paths]


def _changed(path):
    try:
        return os.stat(path).st_mtime_ns  # to the nanosecond: a change in the same second counts
    except OSError:
        return 0


def epochs(folder):
    return (_touched(os.path.join(folder, EPOCH)), _touched(os.path.join(folder, ROWS)))


def _touched(path):
    try:
        return os.stat(path).st_mtime
    except OSError:
        return 0.0


def touch(folder, which=EPOCH):
    """Everything kept may have changed (EPOCH), or the household's marks (ROWS): the entries made
    before list no more. Written, not only stamped, so its time is this moment's on every system."""
    os.makedirs(folder, exist_ok=True)
    with open(os.path.join(folder, which), "w", encoding="utf-8") as stored:
        stored.write("{:.3f}".format(time.time()))


def forget(folder, item_ids):
    """The pages of these titles list no more from here (a title watched, marked, rated or saved);
    ROWS goes with it, as rows show their marks."""
    for item_id in item_ids or ():
        if item_id and _is_id(item_id):
            try:
                os.remove(os.path.join(folder, "item-" + item_id + ".bin"))
            except OSError:
                pass
    touch(folder, ROWS)


def drop(folder, name):
    """One entry gone (a grid that lists one page more under the same path)."""
    try:
        os.remove(os.path.join(folder, name))
    except OSError:
        pass


def clear(folder):
    """Every entry gone (tools/dev.py push: new code)."""
    try:
        names = os.listdir(folder)
    except OSError:
        return
    for name in names:
        if name.endswith(".bin") or name.endswith(".tmp") or name.startswith(MAKING):
            try:
                os.remove(os.path.join(folder, name))
            except OSError:
                pass


def _prune(folder):
    try:
        names = [name for name in os.listdir(folder) if name.endswith(".bin")]
    except OSError:
        return
    if len(names) <= KEEP:
        return
    dated = []
    for name in names:
        try:
            dated.append((os.stat(os.path.join(folder, name)).st_mtime, name))
        except OSError:
            continue
    dated.sort()
    for _, name in dated[:len(dated) - KEEP * 3 // 4]:
        try:
            os.remove(os.path.join(folder, name))
        except OSError:
            pass


# ----- the query --------------------------------------------------------------------------------

def parse(query):
    """A plugin query's params, as urllib.parse.parse_qsl would read them, with no import (urllib.parse
    brings re and collections into an interpreter that has neither)."""
    params = {}
    for part in query.lstrip("?").split("&"):
        if not part:
            continue
        name, _, value = part.partition("=")
        params[_unquote(name)] = _unquote(value)
    return params


def _unquote(text):
    text = text.replace("+", " ")
    if "%" not in text:
        return text
    pieces, data, index = [], bytearray(), 0
    while index < len(text):
        character = text[index]
        if character == "%" and _hex(text[index + 1:index + 3]):
            data.append(int(text[index + 1:index + 3], 16))
            index += 3
            continue
        if data:
            pieces.append(data.decode("utf-8", "replace"))
            data = bytearray()
        pieces.append(character)
        index += 1
    if data:
        pieces.append(data.decode("utf-8", "replace"))
    return "".join(pieces)


def _hex(pair):
    return len(pair) == 2 and all(character in "0123456789abcdefABCDEF" for character in pair)


SAFE = frozenset("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_.-~")


def with_opening(properties, then, now):
    """A kept grid's properties with this opening's t where its pills' URLs (kodyfin.gridurl.*, the genre and
    letter URLs) carry the one it was made with."""
    if not then or not now or then == now:
        return properties
    from_text, to_text = "t=" + quote(then), "t=" + quote(now)
    return {name: (value.replace(from_text, to_text).replace("t=" + then, "t=" + now) if isinstance(value, str)
                   else value) for name, value in properties.items()}


def quote(text):
    """Percent-encoding of every byte but the unreserved ones (urllib.parse.quote with safe="")."""
    return "".join(chr(byte) if chr(byte) in SAFE else "%{:02X}".format(byte) for byte in text.encode("utf-8"))
