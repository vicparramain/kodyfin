"""The screensaver (screensaver.kodyfin, mockups 40 and 41): titles we have, each with the line
that says why it shows, its backdrop, its logo or name, one line of plot, and the order and
timing of the show.

The titles come from what Inicio already keeps in the plugin's profile, so the screensaver asks
the server for nothing but images:

  continue       pages/continue.json       Seguir viendo   SEGUIR VIENDO · T2 E5 · QUEDAN 17 MIN
  mylist         pages/mylist.json         Mi lista        EN TU LISTA
  top10          pages/top10.json          Top 10          N.º 2 DE LA SEMANA
  latest_movies  pages/latest_movies.json  Novedades       NUEVA ESTA SEMANA, else NOVEDADES EN PELIS
  latest_shows   pages/latest_shows.json   Novedades       NUEVA ESTA SEMANA, NUEVOS EPISODIOS ESTA
                                                           SEMANA, else NOVEDADES EN SERIES

Each file holds {"items": [...]}: the row's server items in its order, as the plugin last listed
them (router.keep_for_screensaver; trim() keeps what the screensaver needs), or a page of rows
(Mi lista's films and series, cached_items). Top 10 is ranked as discovery.json, the service's
daily rows, ranks it today (top10_order).

The show: a still backdrop each PERIOD, and a crossfade to the next. Nothing moves: the user found
a slow drift (scale and pan) erratic, and on the TV slow sub-pixel pans judder and keep the GPU
busy. Two image layers take turns: slide n lives on layer B (drawn over A) when n is even and on A
when odd. B fades in over A, or out to reveal A, so the crossfade never dips through the ground.
Each layer is prepared (old image dropped, next one loading) while it is out of sight, so at most
two images are in memory. Times are in seconds from a slide's start.

Everything stays in its place (the user's choice, 29 November 2026): the text bottom left, the time
and date top right. The text fades out as the crossfade starts and the next title's fades in, in
the same place, as it ends; two text places take turns (even and odd slides), so a logo loads out
of sight. The clock never fades. Its burn-in guard: each CLOCK_EVERY slides it takes the next of
CLOCK_SPOTS spots a few pixels apart (the skin holds them, 2 px steps round where it shows first),
and only under a crossfade: two copies take turns, the new one fading in fully over or under the
old before the old fades out, so the glyphs never dim and only their edges cross for a moment.

Giving way: while a screensaver is set, Kodi keeps the screen on (on Android FLAG_KEEP_SCREEN_ON,
through its OS screensaver inhibitor: CApplicationPowerHandling::CheckOSScreenSaverInhibitionSetting),
and only an empty screensaver.mode makes it let go; Kodi has no DPMS on Android. So after GIVE_WAY
minutes the add-on sets the mode aside (AWAY, a file in its profile) and Google TV's own screensaver
and sleep take over; it puts the mode back on the next key (mode_to_restore), and service.kodyfin
does at its start, should Kodi have ended meanwhile.

Mi lista: its page's cache, else the screensaver lists the favourites itself, once a day at most
(MYLIST_FRESH), so its titles show without Mi lista having been opened (mylist_rows).

Pure: no Kodi, no network. The add-on applies the window properties these functions return.
"""

import datetime
from collections import namedtuple

from . import duplicates, fit, present

SOURCES = ("continue", "mylist", "top10", "latest_movies", "latest_shows")

# The show (the skin's animations have the same times)
PERIOD = 20.0  # a slide's turn: from one start to the next
FADE = 1.5  # the crossfade of the backdrops
TEXT_FADE = 0.6  # the text fades out as the crossfade starts...
TEXT_IN = FADE - TEXT_FADE  # ...and the next title's fades in, in the same place, done with it
CLEAR = FADE + 0.5  # the next slide's layer, now out of sight, lets go of its old image...
LOAD = CLEAR + 0.5  # ...and starts loading the next one, some 17 s ahead
OPEN = 1.0  # the window fades in over the ground before the first slide comes up
CLOCK_EVERY = 6  # slides between two spots of the clock: two minutes
CLOCK_SPOTS = 9  # spots it takes in turn (screensaver-kodyfin.xml: 0 where it shows first)
CLOCK_FADE = FADE / 2  # the new copy fades in, then the old one out, both under the crossfade

NEW = datetime.timedelta(days=7)  # "this week"

GIVE_WAY = 60  # minutes before the screensaver lets the screen go (screensaver.kodyfin's give_way)
AWAY = "away.json"  # in screensaver.kodyfin's profile while Kodi's screensaver.mode is set aside
MYLIST_FRESH = 24 * 3600  # s: an older Mi lista is listed again, one light request
MYLIST_FETCH = 100  # favourites asked for
MYLIST_FIELDS = "Overview,ProviderIds,DateCreated"  # what a slide needs; images and user data come anyway

# The text block (skin: screensaver-kodyfin.xml): one line of plot in Inter 26 px, the name in
# the display font at 84, 60 or 44 px, whichever fits one line first, else in two lines at 44
TEXT_WIDTH = 1100
PLOT = ("inter-regular", 26, TEXT_WIDTH, 1)
TITLE_FONT = "archivo-expanded"
TITLE_SIZES = (84, 60, 44)
TWO_LINES = "44x2"
BACKDROP = {"fillWidth": 1920}  # full screen, sized by the server
# The logo's box (800x150, kept to its shape) and the heights the skin moves the line or plot
# for, so a wide logo, drawn less tall, keeps them as close as a tall one. The server sends no
# more than the box: each logo loads some 17 s before its slide shows (the hero's is smaller).
LOGO_BOX = (800, 150)
LOGO = {"maxWidth": LOGO_BOX[0], "maxHeight": LOGO_BOX[1]}
LOGO_HEIGHTS = (50, 70, 90, 110, 130, 150)

Slide = namedtuple("Slide", "key source line title size logo plot backdrop")


class Texts(object):
    """Templates for the visible texts. English here; the add-on fills them from its strings.po.
    The reason line is shown in capitals."""
    separator = " · "
    on_list = "On your list"
    continue_watching = "Continue watching"
    episode = "S{season} E{episode}"
    left = "{time} left"
    minutes = "{minutes} min"
    hours_minutes = "{hours} h {minutes} min"
    hours = "{hours} h"
    rank = "No. {rank} this week"
    new_this_week = "New this week"
    new_episodes = "New episodes this week"
    new_movies = "New movies"
    new_shows = "New shows"
    weekdays = "Monday Tuesday Wednesday Thursday Friday Saturday Sunday"
    months = "January February March April May June July August September October November December"
    date = "{weekday} {day} {month}"


# ----- what the page cache keeps -----------------------------------------------------------

def mylist_rows(items, records):
    """A listing of the favourites (jellyfin.Client.favourites) as Mi lista's page keeps it: its
    films and its series, each the last added first (kodyfin.mylist.ordered), trimmed."""
    from . import mylist
    rows = {kind: {"items": []} for kind, _ in mylist.KINDS}
    for item in mylist.ordered(items, records):
        kind = mylist.kind_of(item)
        if kind:
            rows[kind]["items"].append(trim(item))
    return {"rows": rows}


def still_listed(items, records):
    """Mi lista's cached titles less those taken out of it since: kodyfin's record (kodyfin.mylist)
    drops a title the moment the heart takes it out. Without a record, all of them."""
    if not records:
        return list(items)
    return [item for item in items if item.get("Id") in records]


def mode_to_restore(marker, current):
    """The screensaver.mode to put back after giving way (marker: what AWAY holds), or None: none
    was set aside, or Kodi's is no longer empty (someone chose one meanwhile)."""
    if not isinstance(marker, dict) or not marker.get("mode") or current:
        return None
    return marker["mode"]

def cached_items(data):
    """The items of a cached row: {"items": [...]}, or a page of rows such as Mi lista's
    {"rows": {"movies": {"items": [...]}, "shows": {...}}}, whose rows take turns. The server's
    alone: Mi lista's titles from elsewhere (kodyfin.elsewhere: {"elsewhere": ...}, no Id) stay out."""
    if not isinstance(data, dict):
        return []
    if isinstance(data.get("items"), list):
        return [item for item in data["items"] if isinstance(item, dict) and item.get("Id")]
    rows = data.get("rows") if isinstance(data.get("rows"), dict) else {}
    mixed = []
    for row in rows.values():
        mixed = _alternate(mixed, cached_items(row)) if mixed else cached_items(row)
    return mixed


KEPT = ("Id", "Type", "Name", "SeriesName", "SeriesId", "ProductionYear", "Overview", "ProviderIds",
        "ParentIndexNumber", "IndexNumber", "RunTimeTicks", "DateCreated", "DateLastMediaAdded",
        "ParentBackdropItemId", "ParentLogoItemId", "ParentLogoImageTag")


def trim(item):
    """What a row's item keeps for the screensaver: names, plot, dates, where it was left and
    the tags of its backdrop and logo. A few hundred bytes, against kilobytes with its streams."""
    kept = {key: item[key] for key in KEPT if item.get(key) is not None}
    logo = (item.get("ImageTags") or {}).get("Logo")
    if logo:
        kept["ImageTags"] = {"Logo": logo}
    for key in ("BackdropImageTags", "ParentBackdropImageTags"):
        if item.get(key):
            kept[key] = item[key][:1]
    user = item.get("UserData") or {}
    kept["UserData"] = {key: user[key] for key in ("PlaybackPositionTicks", "Played") if user.get(key)}
    return kept


# ----- one title ---------------------------------------------------------------------------

def backdrop_ref(item):
    """(item id, tag) of the backdrop: the series' for an episode. None without one: a blurred
    poster, Inicio's fallback, makes a poor screensaver."""
    if item.get("Type") == "Episode":
        ref = (item.get("ParentBackdropItemId"), (item.get("ParentBackdropImageTags") or [None])[0])
    else:
        ref = (item.get("Id"), (item.get("BackdropImageTags") or [None])[0])
    return ref if all(ref) else None


def keys(item):
    """What makes two items one title here: its duplicate group, and for an episode its series."""
    found = {duplicates.group_key(item)}
    if item.get("Type") == "Episode" and item.get("SeriesId"):
        found.add("series:" + item["SeriesId"])
    elif item.get("Type") == "Series":
        found.add("series:" + item.get("Id", ""))
    return found


def parse_date(stamp):
    """A server date ('2026-11-25T10:12:34.1234567Z') as a naive UTC datetime, or None."""
    try:
        return datetime.datetime.strptime((stamp or "")[:19], "%Y-%m-%dT%H:%M:%S")
    except ValueError:
        return None


def is_recent(stamp, now):
    when = parse_date(stamp)
    return when is not None and now - when <= NEW


def remaining(item, texts):
    """'17 min' left of an item started, '' for one not begun or without a length."""
    runtime = (item.get("RunTimeTicks") or 0) / float(present.TICKS_PER_SECOND)
    position = ((item.get("UserData") or {}).get("PlaybackPositionTicks") or 0) / float(present.TICKS_PER_SECOND)
    if position <= 0 or runtime <= position:
        return ""
    return present.duration_text(runtime - position, texts)


def reason(source, item, texts, now, rank=None):
    """The line over the title that says why it shows, in capitals."""
    if source == "continue":
        parts = [texts.continue_watching]
        reference = present.episode_reference(item, texts.episode) if item.get("Type") == "Episode" else ""
        if reference:  # 'E3' without a season, nothing without a number
            parts.append(reference)
        left = remaining(item, texts)
        if left:
            parts.append(texts.left.format(time=left))
        line = texts.separator.join(parts)
    elif source == "mylist":
        line = texts.on_list
    elif source == "top10":
        line = texts.rank.format(rank=rank)
    elif item.get("Type") == "Series":
        if is_recent(item.get("DateCreated"), now):
            line = texts.new_this_week
        elif is_recent(item.get("DateLastMediaAdded"), now):
            line = texts.new_episodes
        else:
            line = texts.new_shows
    else:
        line = texts.new_this_week if is_recent(item.get("DateCreated"), now) else texts.new_movies
    return line.upper()


def title_size(title):
    """'84', '60' or '44': the largest display size (px) at which the name, in capitals, fits
    one line; '44x2' when it takes two lines even then."""
    for pixels in TITLE_SIZES:
        if fit.fits(title.upper(), TITLE_FONT, pixels, TEXT_WIDTH, 1):
            return str(pixels)
    return TWO_LINES


def title_text(title, size):
    """The name as the skin draws it: in two lines at most, cut with an ellipsis past them."""
    if size != TWO_LINES:
        return title
    return fit.clamp(title.upper(), TITLE_FONT, TITLE_SIZES[-1], TEXT_WIDTH, 2)[0]


def slide(source, item, texts, image_url, now, rank=None, dark_logos=()):
    """The Slide for one item, or None without a backdrop."""
    ref = backdrop_ref(item)
    if not ref:
        return None
    episode = item.get("Type") == "Episode"
    title, _ = present.clean_title(item.get("SeriesName") if episode else item.get("Name"),
                                   item.get("ProductionYear"))
    logo = present.logo_ref(item)
    size = title_size(title)
    return Slide(
        key=sorted(keys(item))[0],
        source=source,
        line=reason(source, item, texts, now, rank),
        title=title_text(title, size),
        size=size,
        # A logo too dark for our ground (measured by the plugin) gives way to the name
        logo=image_url(logo[0], "Logo", logo[1], **LOGO)
        if all(logo) and logo[1] not in dark_logos else "",
        plot=fit.clamp(item.get("Overview") or "", *PLOT)[0],
        backdrop=image_url(ref[0], "Backdrop", ref[1], index=0, **BACKDROP),
    )


# ----- the titles and their order ----------------------------------------------------------

def top10_order(items, ids=None):
    """Top 10 as Inicio ranks it today: the cached row's items in the order of discovery.json's
    ids (the service's rows of today), those finished meanwhile left out, as the row leaves them
    out. Without ids, the cached row's own order."""
    if not ids:
        return list(items)
    by_id = {item.get("Id"): item for item in items}
    return [by_id[item_id] for item_id in ids
            if item_id in by_id and not (by_id[item_id].get("UserData") or {}).get("Played")]


def _alternate(first, second):
    mixed = []
    for pair in zip(first, second):
        mixed.extend(pair)
    longer = first if len(first) > len(second) else second
    return mixed + list(longer[min(len(first), len(second)):])


def slides(rows, texts, image_url, now, dark_logos=(), top10_ids=None):
    """The titles to show, in order: one from each source in turn (Seguir viendo, Mi lista,
    Top 10, then Novedades, films and series alternately), each title once, with the line of
    the first source that has it. rows: {source: [items]}; now: naive UTC datetime."""
    def entries(source, items, ranked=False):
        return [(source, item, rank if ranked else None) for rank, item in enumerate(items or [], 1)]

    queues = [
        entries("continue", rows.get("continue")),
        entries("mylist", rows.get("mylist")),
        entries("top10", top10_order(rows.get("top10") or [], top10_ids), ranked=True),
        _alternate(entries("latest_movies", rows.get("latest_movies")),
                   entries("latest_shows", rows.get("latest_shows"))),
    ]
    # Only what has a backdrop; a title in several rows goes with its first source's line,
    # wherever it comes in the turns
    queues = [[entry for entry in queue if backdrop_ref(entry[1])] for queue in queues]
    owner = {}
    for queue in queues:
        for source, item, _ in queue:
            for key in keys(item):
                owner.setdefault(key, (source, item.get("Id")))
    shown, seen = [], set()
    while any(queues):
        for queue in queues:
            while queue:
                source, item, rank = queue.pop(0)
                found = keys(item)
                if found & seen or any(owner[key] != (source, item.get("Id")) for key in found):
                    continue
                seen |= found
                shown.append(slide(source, item, texts, image_url, now, rank, dark_logos))
                break
    return shown


def rotate(shown, start):
    """The same titles from another one on: each time the screensaver starts, another first."""
    if not shown:
        return []
    start %= len(shown)
    return shown[start:] + shown[:start]


def date_text(when, texts):
    """'domingo, 29 de noviembre' (es_es's template; Kodi's own names are capitalised)."""
    return texts.date.format(weekday=texts.weekdays.split()[when.weekday()], day=when.day,
                             month=texts.months.split()[when.month - 1])


# ----- the show: window properties per step (screensaver-kodyfin.xml) ------------------------

def layer(index):
    """'b' (drawn over 'a') for even slides, 'a' for odd ones."""
    return "b" if index % 2 == 0 else "a"


def place(index):
    """The text place of slide index, 'even' or 'odd': both bottom left, taking turns so the next
    title's logo loads while the other one shows."""
    return "even" if index % 2 == 0 else "odd"


def clock_copy(turn):
    """'clock0' or 'clock1': the copy of the clock that shows the turn-th spot."""
    return "clock{}".format(turn % 2)


def clock_opening():
    """As the window opens: the first copy on its first spot, the other out of sight on the next."""
    return {"clock0.on": "1", "clock0.spot": "0", "clock1.on": "", "clock1.spot": str(1 % CLOCK_SPOTS)}


def clock(index):
    """[(seconds from slide index's start, properties)]: on a slide that moves the clock, the copy
    on the new spot fades in, then the old one out, both under the crossfade; once it is out of
    sight the old copy takes the spot after, for the next move. Nothing on other slides."""
    if not index or index % CLOCK_EVERY:
        return []
    turn = index // CLOCK_EVERY
    new, old = clock_copy(turn), clock_copy(turn + 1)
    return [(0.0, {new + ".on": "1"}), (CLOCK_FADE, {old + ".on": ""}),
            (CLEAR, {old + ".spot": str((turn + 1) % CLOCK_SPOTS)})]


def start(index):
    """At a slide's start: its layer comes up (B fades in over A, or fades out to show A, which
    comes on beneath it at once), and the last slide's text fades out."""
    name = layer(index)
    props = {"front": name}
    if name == "a":
        props["a.on"] = "1"
    if index:
        props[place(index - 1) + ".on"] = ""
    return props


def text(index):
    """TEXT_IN after the start: the slide's text fades in."""
    return {place(index) + ".on": "1"}


def clear(index):
    """CLEAR after the start of slide index - 1: the layer of slide index is out of sight (B has
    faded out, or covers A whole), so it lets go of its old image."""
    name = layer(index)
    props = {name + ".image": ""}
    if name == "a":
        props["a.on"] = ""
    return props


def load(index, shown):
    """LOAD after the start of slide index - 1: the next image starts loading, hidden, and the
    text of its place (faded out since that start) takes the next title. shown: the Slide, or
    None when there is nothing to show (the clock alone then stays)."""
    where = place(index)
    values = {"image": "", "line": "", "title": "", "size": "", "logo": "", "logoh": "", "plot": ""}
    if shown is not None:
        values.update(image=shown.backdrop, line=shown.line, title=shown.title, size=shown.size,
                      logo=shown.logo, logoh=str(LOGO_HEIGHTS[-1]) if shown.logo else "", plot=shown.plot)
    props = {layer(index) + ".image": values.pop("image")}
    props.update({"{}.{}".format(where, key): value for key, value in values.items()})
    return props


def logo_height(width, height):
    """How tall a logo of that size is drawn in its box, to the nearest of LOGO_HEIGHTS, as the
    window property <place>.logoh. A logo of unknown size counts as filling the box."""
    box_width, box_height = LOGO_BOX
    if not width or not height:
        return str(box_height)
    drawn = height * min(float(box_width) / width, float(box_height) / height)
    return str(min(LOGO_HEIGHTS, key=lambda step: abs(step - drawn)))


def kodi_image(url):
    """url as Kodi keeps list items' art, image://<encoded url>/ (CURL::Encode: lowercase hex,
    letters, digits and -._!() as they are): the same picture asked for so shares Kodi's cached
    copy, here the logos Inicio's hero has shown."""
    if not url:
        return ""
    safe = frozenset(b"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._!()")
    return "image://" + "".join(chr(b) if b in safe else "%{:02x}".format(b) for b in url.encode("utf-8")) + "/"


def steps(index, upcoming):
    """[(seconds from slide index's start, properties)] for one turn, in order: its start, its
    text, the clock's move when it has one, and the layer of the next slide made ready with
    upcoming (a Slide or None)."""
    turn = [(0.0, start(index)), (TEXT_IN, text(index)), (CLEAR, clear(index + 1)),
            (LOAD, load(index + 1, upcoming))] + clock(index)
    return sorted(turn, key=lambda step: step[0])
