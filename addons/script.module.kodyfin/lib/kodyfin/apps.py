"""Inicio's Aplicaciones (boards L21 to L28): the TV's apps as tiles under the carousel, in the
household's own order, opened with OK (spec: Inicio, the apps row).

Where the apps come from:
- Kodyfin Home, the companion APK (COMPANION), keeps COMPANION_FILE in its folder of shared storage
  (COMPANION_FOLDER): version 2, apps[{package, label, image, kind}] (the apps with a TV entry),
  last_app (the app in front last), written (ms), system (what it can open), continue[] (every app's
  Continue watching, which Seguir viendo merges with Kodyfin's own: service_cards, below) and, for a
  later step, youtube; beside it banners/<package>.png (the app's own TV banner, or its icon letterboxed:
  kind says which), 640x360 from 0.6.0 for Inicio's 320x180 tiles (352x198 before), and from 0.6.1
  banners/<package>-small.png, 352x198, for the tiles drawn at half that (small_banner). Kodi reads it
  with its All files access; unreadable, it counts as missing. From 0.7.0 COMPANION_STATUS beside it
  says the companion keeps them fresh by itself (read_status, syncs_itself): Kodyfin then starts no
  SyncActivity, which pauses Kodi for a moment, and only reads them.
- Without it, Kodi's own listing of Android apps (androidapp://sources/apps/: a label and an icon
  per app with a launcher entry, phone or TV; CAndroidAppDirectory). from_kodi turns it into the
  same Listing.

The row's state is one file in the plugin's profile (FILENAME), written by the service as it looks
at the apps and by the plugin as the user moves, removes or adds one: the order (never reshuffled),
the apps taken off Inicio, the new ones (NUEVA until first opened), every app installed at the last
look (a package not among them is a new install), the app opened last (ÚLTIMA) and what the last
look said of each app, so the plugin lists the row from this file alone.

The Play Store is always there: it moves, it never leaves, and new apps join before it while it
closes the row. Android's settings are no tile: they open from Kodyfin's Ajustes (L33). Pure: no
Kodi imports.
"""

import json
import os
import re
import urllib.parse
from collections import namedtuple

FILENAME = "approw.json"
VERSION = 1

# The companion APK and what it hands over (its Handoff.kt and Entries.kt)
COMPANION = "com.kodyfin.home"
COMPANION_FOLDER = "/storage/emulated/0/Android/media/com.kodyfin.home/kodyfin"
COMPANION_FILE = "apps.json"
# Version 2 (30 November 2026) gives its continue[] cards their fields; version 1 reads alike, so an
# older companion keeps working
COMPANION_VERSIONS = (1, 2)
# The PC's stand-in for the companion's folder, in the plugin's profile: tools/dev.py apps writes it
DEV_FOLDER = "devapps"

PLAY_STORE = "com.android.vending"
# Never a tile, never offered: Kodi itself, the companion (Kodyfin is its home), the TVs' own
# launchers and setup, and Android's settings, which open from Kodyfin's Ajustes (L33): nothing
# shows twice
EXCLUDED = frozenset((
    "org.xbmc.kodi", COMPANION,
    "com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher", "com.google.android.leanbacklauncher",
    "com.google.android.tungsten.setupwraith", "com.google.android.apps.tv.dreamx",
    "com.android.tv.settings", "com.google.android.tv.settings", "com.android.settings",
))
# The default row's first apps, in this order (the user's: Netflix, YouTube, then the rest); the
# other apps follow by name, and the Play Store closes the row
FIRST = ("com.netflix.ninja", "com.google.android.youtube.tv", "com.amazon.amazonvideo.livingroom",
         "com.disney.disneyplus", "com.wbd.stream", "com.hbo.hbonow", "com.apple.atve.androidtv.appletv")

# Kinds of tile: the app's own 16:9 banner (the companion's, from the app itself), its launcher icon
# (drawn on a surface with its name), its name alone on the surface when no picture came, and the
# Play Store's own tile where no listing gave it art (the skin draws it)
BANNER, ICON, TEXT, STORE = "banner", "icon", "text", "store"
PACKAGE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$")

App = namedtuple("App", "package label image kind")
# What a look at the apps found. source: "companion", "kodi" or "dev"; last_app and written (ms)
# come from the companion; system: its targets; cards: its continue[] for Seguir viendo, parsed so the
# service sees them change
Listing = namedtuple("Listing", "apps source last_app written system cards")
Tile = namedtuple("Tile", "package label image kind new last launch")


def is_package(value):
    return isinstance(value, str) and bool(PACKAGE.match(value))


# ----- how Kodyfin opens things: StartAndroidActivity's parameters -------------------------
# StartAndroidActivity(package[,intent,dataType,dataURI,flags,extras,action,category,className]):
# Kodi prefers the package's leanback (TV) entry. The companion opens what needs knowing the device
# (LaunchActivity, its data URI free of commas, as Kodi splits a builtin's parameters on them).

# Android's settings and the Play Store without the companion (the feasibility notes)
SETTINGS_FALLBACK = "com.android.tv.settings,android.settings.SETTINGS"
PLAY_STORE_FALLBACK = PLAY_STORE
# The companion's pages of Android's settings (target=settings&page=...), and the standard action of
# each, which Google TV's settings answer, for a TV without the companion
SETTINGS_PAGES = ("wifi", "bluetooth", "display", "sound", "apps", "screensaver", "date", "accessibility")
SETTINGS_ACTIONS = {"wifi": "WIFI_SETTINGS", "bluetooth": "BLUETOOTH_SETTINGS", "display": "DISPLAY_SETTINGS",
                    "sound": "SOUND_SETTINGS", "apps": "MANAGE_APPLICATIONS_SETTINGS", "screensaver": "DREAM_SETTINGS",
                    "date": "DATE_SETTINGS", "accessibility": "ACCESSIBILITY_SETTINGS"}


def companion_target(target, **query):
    """StartAndroidActivity's parameters for one of the companion's targets (Entries.kt's
    LaunchActivity): app, watchnext, preview, settings, playstore, sleep, kodyfin."""
    pairs = [("target", target)] + sorted((key, str(value)) for key, value in query.items())
    uri = "kodyfin-home://launch?" + urllib.parse.urlencode(pairs)
    return "{0},,,{1},,,,,{0}.LaunchActivity".format(COMPANION, uri)


# The companion's sync: it reads the apps again, writes apps.json when anything changed and tells
# the service (Other.updated over JSON-RPC). Only for a companion that does not sync by itself
# (syncs_itself): an activity starting over Kodi pauses it, and a playing video, for a moment
SYNC = "{0},,,,,,,,{0}.SyncActivity".format(COMPANION)


def launch(package, companion):
    """How a tile opens its app: by package (Kodi takes its TV entry); the Play Store through the
    companion when there is one, which knows its TV activity."""
    if package == PLAY_STORE and companion:
        return companion_target("playstore")
    return package


def settings_launch(companion, page=None):
    """Ajustes de Android (L33), or one of its pages (the control centre's Wi-Fi and sound): through the
    companion, else Google TV's settings by the standard action."""
    if companion:
        return companion_target("settings", **({"page": page} if page in SETTINGS_PAGES else {}))
    if page in SETTINGS_ACTIONS:
        return "com.android.tv.settings,android.settings." + SETTINGS_ACTIONS[page]
    return SETTINGS_FALLBACK


# ----- reading the listings ----------------------------------------------------------------

def read_companion(folder):
    """The companion's apps.json in folder as a Listing, or None when there is none, it cannot be
    read (Kodi without All files access) or it is not a version this knows."""
    try:
        with open(os.path.join(folder, COMPANION_FILE), encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return None
    return parse_companion(data, folder)


def parse_companion(data, folder):
    if (not isinstance(data, dict) or data.get("version") not in COMPANION_VERSIONS
            or isinstance(data.get("version"), bool) or not isinstance(data.get("apps"), list)):
        return None
    apps = []
    for entry in data["apps"]:
        if not isinstance(entry, dict) or not is_package(entry.get("package")):
            continue
        image = entry.get("image")
        image = os.path.join(folder, *image.split("/")) if isinstance(image, str) and image and ".." not in image else ""
        if image and not os.path.isfile(image):  # listed but not there (unreadable): no empty tile
            image = ""
        kind = entry.get("kind") if entry.get("kind") in (BANNER, ICON) else ICON
        apps.append(App(entry["package"], str(entry.get("label") or entry["package"]), image, kind if image else TEXT))
    last_app = data.get("last_app") if is_package(data.get("last_app")) else None
    written = data.get("written") if isinstance(data.get("written"), (int, float)) else 0
    system = {key: value for key, value in (data.get("system") or {}).items()
              if isinstance(key, str) and isinstance(value, str)} if isinstance(data.get("system"), dict) else {}
    return Listing(apps, "companion", last_app, written, system, parse_cards(data.get("continue"), folder))


# ----- the companion's status (status.json, 0.7.0 on) ---------------------------------------------

# Beside its apps.json, the companion from 0.7.0 says what it is and whether it syncs by itself: its
# accessibility service observes Android's Watch Next and preview channels and hears apps installed,
# removed and updated, rewrites the files within seconds of a change and says Other.updated to a Kodi in
# front (its BackgroundSync). "alive" (epoch ms) is written at each of its syncs, at wake, when the clock is
# set and hourly while it runs, "background" false as its service stops. An older companion writes none.
COMPANION_STATUS = "status.json"
STATUS_VERSIONS = (1,)
# How long its last sign of life holds (s): three of its hourly ones, so a late one never brings SyncActivity
# back, and a companion stopped without a word (force-stopped, which also turns its service off) is asked
# again as before within three hours
ALIVE_FOR = 3 * 3600.0

# app: its versionName; code: its versionCode; background: it syncs by itself; since, alive, synced: epoch
# ms (its observers up, its last sign of life, its last sync of its own; 0 when it has none)
Status = namedtuple("Status", "app code background since alive synced")


def read_status(folder):
    """The companion's status.json in folder as a Status, or None: an older companion writes none, and one
    that cannot be read or is not a version this knows counts as missing."""
    try:
        with open(os.path.join(folder, COMPANION_STATUS), encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return None
    return parse_status(data)


def parse_status(data):
    if not isinstance(data, dict) or isinstance(data.get("version"), bool) or data.get("version") not in STATUS_VERSIONS:
        return None
    code = _number(data.get("code"))
    return Status(str(data.get("app") or ""), int(code or 0), data.get("background") is True,
                  *(int(_number(data.get(key)) or 0) for key in ("since", "alive", "synced")))


def syncs_itself(status, now):
    """Whether the companion keeps its files fresh by itself, so Kodyfin starts no SyncActivity and only
    reads them: its status says so and its last sign of life is under ALIVE_FOR old. now: epoch s, the
    clock the companion writes by (a sign from the future, after the clock went back, still counts)."""
    return (status is not None and status.background and status.alive > 0
            and now - status.alive / 1000.0 <= ALIVE_FOR)


# ----- other services' cards for Seguir viendo (apps.json version 2's continue[]) ---------------------

# What each app publishes to Android's Watch Next, as the companion reads it (its Timeline.fromWatchNext).
# source: a service's key (netflix, primevideo, disneyplus, max, jellyfin, plex, youtube) or, for other
# apps, its package; kind: continue, next, new or watchlist; episode and label in the TV's language
# ("T1 E3 · La saeta", "Quedan 38 min", "Siguiente"); progress a whole percentage (0 to 1 here); image the
# app's picture (thumbnailUri, else posterUri); last: its last activity, epoch ms. The household's own
# Jellyfin is Kodyfin's: its apps' cards (the official app, Wholphin, Findroid: titles of the same server,
# which Kodyfin's Seguir viendo already has) and the companion's own are left out.
CARD_KINDS = ("continue", "next", "new", "watchlist")
# Seguir viendo takes these; the watchlist is Mi lista's
CONTINUE_KINDS = ("continue", "next")
Card = namedtuple("Card", "source package row kind title episode label progress image last")
URL = re.compile(r"^[a-z][a-z0-9+.-]*://", re.I)
JELLYFIN_APPS = re.compile(r"jellyfin|wholphin|findroid", re.I)


def _number(value):
    return value if isinstance(value, (int, float)) and not isinstance(value, bool) else None


def _progress(value):
    """0 to 1, or None: the companion writes a whole percentage (an Int); a fraction is taken as one."""
    number = _number(value)
    if number is None:
        return None
    if isinstance(number, int) or number > 1:
        number = number / 100.0
    return min(max(float(number), 0.0), 1.0)


def _image(value, folder):
    """A card's picture as Kodi can open it: an http(s) address, or a file (a path in the companion's
    folder, or file://). Android's content:// and android.resource:// addresses, which apps publish to
    Watch Next too, open only through Android's own resolver: none, and the card shows its tone."""
    if not isinstance(value, str) or not value or ".." in value:
        return ""
    lowered = value.lower()
    if lowered.startswith(("http://", "https://")):
        return value
    if lowered.startswith("file://"):
        path = urllib.parse.unquote(value[len("file://"):])
        return path if path.startswith("/") else ""
    if URL.match(value):
        return ""
    return os.path.join(folder, *value.split("/"))


def parse_cards(entries, folder):
    cards = []
    for entry in entries if isinstance(entries, list) else []:
        if not isinstance(entry, dict) or not is_package(entry.get("package")) or entry["package"] == COMPANION:
            continue
        source = str(entry.get("source") or entry["package"])
        title = str(entry.get("title") or "").strip()
        if source == "jellyfin" or JELLYFIN_APPS.search(entry["package"]) or not title:
            continue
        row = _number(entry.get("row"))
        cards.append(Card(source, entry["package"], int(row) if row is not None else None,
                          entry.get("kind") if entry.get("kind") in CARD_KINDS else "continue", title,
                          str(entry.get("episode") or ""), str(entry.get("label") or ""),
                          _progress(entry.get("progress")), _image(entry.get("image"), folder),
                          int(_number(entry.get("last")) or 0)))
    return cards


def read_cards(folder):
    """(cards, labels) of the companion's file for Seguir viendo, as light as it can be: its continue[]
    (parse_cards) and each app's name ({package: label}, which finds a service's app by its name, as Mis
    servicios does), without looking at the banners. ([], {}) without the file."""
    try:
        with open(os.path.join(folder, COMPANION_FILE), encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return [], {}
    if not isinstance(data, dict) or data.get("version") not in COMPANION_VERSIONS or isinstance(data.get("version"),
                                                                                                    bool):
        return [], {}
    labels = {entry["package"]: str(entry.get("label") or "") for entry in data.get("apps") or ()
              if isinstance(entry, dict) and is_package(entry.get("package"))}
    return parse_cards(data.get("continue"), folder), labels


def cards_folder(profile):
    """Where the companion's file is, for a call that must not ask Kodi (a listing: Kodi's conditions take
    its GUI lock): its folder on the TV when it is there, else the dev stand-in in the plugin's profile."""
    return COMPANION_FOLDER if os.path.isdir(COMPANION_FOLDER) else os.path.join(profile, DEV_FOLDER)


def card_launch(card):
    """StartAndroidActivity's parameters for another service's card: the companion opens its app on
    it, as Android's Watch Next row would."""
    query = {"package": card.package}
    if card.row is not None:
        query["row"] = card.row
    return companion_target("watchnext", **query)


# ----- YouTube's row (the companion's youtube: YouTube's recommended channel on the TV) ----------------

YOUTUBE_TV = "com.google.android.youtube.tv"
Video = namedtuple("Video", "row title image duration author")
# YouTube's own thumbnails: i.ytimg.com/vi/<id>/<size>.jpg (or vi_webp/<id>/<size>.webp, i1 to i9 hosts,
# a signed custom one with its query)
YTIMG = re.compile(r"^https?://i\d?\.ytimg\.com/vi(?:_webp)?/([\w-]+)/[\w-]+\.(?:jpg|webp)(?:\?.*)?$", re.I)


def youtube_image(value, folder):
    """A video's picture as Kodi opens it (_image). One of YouTube's own goes at hqdefault, 480x360 with the
    16:9 picture 480x270 between bars that the card's crop takes away: the size of the focused card's box
    (480x270), every public video has one at i.ytimg.com with no signature, and maxresdefault (1280x720)
    is missing on many."""
    image = _image(value, folder)
    found = YTIMG.match(image)
    return "https://i.ytimg.com/vi/{}/hqdefault.jpg".format(found.group(1)) if found else image


def parse_youtube(entry, folder):
    """(channel, [Video]) of the companion's youtube ({channel, items[{row, title, image, duration, author}]},
    author from 0.8.1 on), or ("", []): a video needs its row (the companion opens it by it) and a title."""
    if not isinstance(entry, dict) or not isinstance(entry.get("items"), list):
        return "", []
    videos = []
    for item in entry["items"]:
        if not isinstance(item, dict):
            continue
        row, title = _number(item.get("row")), str(item.get("title") or "").strip()
        if row is None or not title:
            continue
        duration = _number(item.get("duration"))
        author = item.get("author")
        videos.append(Video(int(row), title, youtube_image(item.get("image"), folder),
                            int(duration) if duration and duration > 0 else 0,
                            author.strip() if isinstance(author, str) else ""))
    channel = entry.get("channel")
    return (channel.strip() if isinstance(channel, str) else ""), videos


def read_youtube(folder):
    """The companion's YouTube row from its file in folder: (channel, [Video]), ("", []) without it."""
    try:
        with open(os.path.join(folder, COMPANION_FILE), encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return "", []
    if not isinstance(data, dict) or data.get("version") not in COMPANION_VERSIONS or isinstance(data.get("version"),
                                                                                                    bool):
        return "", []
    return parse_youtube(data.get("youtube"), folder)


def youtube_launch(video):
    """StartAndroidActivity's parameters for a video: the companion reads that program's own intent back by
    its row and starts it (its LaunchActivity's preview target), so YouTube opens on the video."""
    return companion_target("preview", package=YOUTUBE_TV, row=video.row)


def title_key(title):
    """A title as the merge compares them: case, accents, punctuation and a trailing "(year)" aside."""
    import unicodedata
    text = re.sub(r"\s*\(\d{4}\)\s*$", "", title or "")
    text = "".join(c for c in unicodedata.normalize("NFKD", text) if not unicodedata.combining(c))
    return " ".join(re.sub(r"[^\w\s]", " ", text.casefold()).split())


# The companion's keys for the services it names (its TvRows.provider), as Mis servicios keys them
SOURCE_SERVICES = {"netflix": "netflix", "primevideo": "prime", "disneyplus": "disney", "max": "max"}


def card_service(card, labels=None):
    """The service of Mis servicios (kodyfin.providers.Service) whose app published a card: by its app's
    package, else by the companion's key, else by the app's name on the TV (labels: {package: label}), as
    Mis servicios finds a service's app (providers.package_on_tv). None for an app of no service there
    (YouTube, Plex, another Jellyfin app)."""
    from . import providers
    for entry in providers.SERVICES:
        if card.package in entry.packages:
            return entry
    if card.source in SOURCE_SERVICES:
        return providers.service(SOURCE_SERVICES[card.source])
    label = (labels or {}).get(card.package)
    if label:
        for entry in providers.SERVICES:
            if providers.package_on_tv(entry, {card.package: label}) == card.package:
                return entry
    return None


def in_services(card, services, labels=None):
    """Whether a card's app is one of Mis servicios' that are on (services: their keys, or a source or
    package named there)."""
    entry = card_service(card, labels)
    return (entry is not None and entry.key in services) or card.source in services or card.package in services


def hide_key(card):
    """What Ocultar de Seguir viendo keeps of another service's card, as rows.hide_key does of Kodyfin's:
    (key, marker). The card comes back with new activity there: its app dates it anew (last)."""
    return "app:{}:{}".format(card.package, title_key(card.title)), str(card.last)


def service_cards(cards, services, shown_titles=(), labels=None, hidden=None):
    """Seguir viendo's cards of the household's other services, the latest first: those of Mis servicios
    (services: its keys, kodyfin.providers.chosen; a card counts by its service, card_service, or by its
    source or package named there), continue and next only, one per title (its latest), less the titles
    Kodyfin's own cards in the row show (one card a title, Kodyfin's: titles compared without case, accents,
    punctuation or a trailing year) and those hidden here (hidden: {key: marker}, hide_key). A title the
    server has but Kodyfin's row does not stays the service's: what is in progress there is that service's
    (the user's choice, 1 December 2026). What the merge by last activity puts among Kodyfin's own cards
    (rows.by_activity)."""
    shown = {title_key(title) for title in shown_titles}
    hidden = hidden or {}
    kept, seen = [], set()
    for card in sorted(cards, key=lambda card: -card.last):
        if card.kind not in CONTINUE_KINDS or not in_services(card, services, labels):
            continue
        name = title_key(card.title)
        if name in shown or name in seen:
            continue
        key, marker = hide_key(card)
        if hidden.get(key) == marker:
            continue
        seen.add(name)
        kept.append(card)
    return kept


# What a card says, from the companion's words in the TV's language: its episode ("T1 E3 · La saeta",
# "S1 E3 · The arrow", "E5") and the time left ("Quedan 1 h 5 min", "38 min left"). Its strings.xml's
# episode_ref, episode_only, remaining_minutes and remaining_hours.
_EPISODE = re.compile(r"^\s*(?:[^\W\d_]{1,2}\s*(\d+)\s*(?:·\s*)?)?[^\W\d_]{1,2}\s*(\d+)\s*(?:[·:\-–—]\s*(.*?))?\s*$")
_LEFT = re.compile(r"(?:(\d+)\s*h\b)?\s*(?:(\d+)\s*min\b)?", re.I)


def episode_parts(text):
    """(season or None, number, its title) of the companion's episode, or None when it says none or
    cannot be read."""
    match = _EPISODE.match(text or "")
    if not match:
        return None
    season, number, name = match.groups()
    return int(season) if season else None, int(number), (name or "").strip()


def minutes_left(text):
    """The minutes the companion's label says are left ("Quedan 1 h 5 min": 65), or None."""
    for match in _LEFT.finditer(text or ""):
        hours, minutes = match.groups()
        if hours or minutes:
            return int(hours or 0) * 60 + int(minutes or 0)
    return None


def from_kodi(files):
    """Files.GetDirectory's files for androidapp://sources/apps/ as a Listing: each app's icon is
    Kodi's own (androidapp://sources/apps/<package>.png, read from the app as Kodi draws it)."""
    apps = []
    for entry in files or []:
        if not isinstance(entry, dict):
            continue
        path = str(entry.get("file") or "").rstrip("/")
        package = path.rsplit("/", 1)[-1]
        if not path.startswith("androidapp://") or not is_package(package):
            continue
        apps.append(App(package, str(entry.get("label") or package), path + ".png", ICON))
    return Listing(apps, "kodi", None, 0, {}, [])


# ----- the row's state ---------------------------------------------------------------------

def empty():
    return {"version": VERSION, "order": [], "removed": [], "new": [], "known": [], "last": "", "last_at": 0.0,
            "apps": {}, "companion": False, "source": "", "seeded": 0.0, "checked": 0.0}


def load(path):
    """The row's state, or an empty one (no row yet: the service makes it at its first look)."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return empty()
    state = empty()
    if not isinstance(data, dict) or data.get("version") != VERSION:
        return state
    for key in ("order", "removed", "new", "known"):
        values = data.get(key)
        state[key] = [value for value in values if is_package(value)] if isinstance(values, list) else []
    state["last"] = data.get("last") if is_package(data.get("last")) else ""
    for key in ("last_at", "seeded", "checked"):
        state[key] = float(data.get(key) or 0) if isinstance(data.get(key), (int, float)) else 0.0
    apps = data.get("apps") if isinstance(data.get("apps"), dict) else {}
    state["apps"] = {package: {"label": str(info.get("label") or package), "image": str(info.get("image") or ""),
                               "kind": info.get("kind") if info.get("kind") in (BANNER, ICON, TEXT, STORE) else ICON}
                     for package, info in apps.items() if is_package(package) and isinstance(info, dict)}
    state["companion"] = data.get("companion") is True
    state["source"] = str(data.get("source") or "")
    return state


def save(path, state):
    """Written whole through a temporary file: a plugin call may read it meanwhile."""
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(state, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)


def _sort_key(app):
    return (FIRST.index(app.package) if app.package in FIRST else len(FIRST), app.label.casefold(), app.package)


def default_order(apps):
    """The first row: the installed apps (Netflix, YouTube and the other big ones first, the rest by
    name), then the Play Store."""
    order = [app.package for app in sorted(apps, key=_sort_key) if app.package != PLAY_STORE]
    return order + [PLAY_STORE]


def _store_info(apps):
    """The Play Store's tile: what the listing gave it, else the skin's own."""
    found = apps.get(PLAY_STORE)
    if found and found.image:
        return {"label": found.label, "image": found.image, "kind": found.kind}
    return {"label": found.label if found else "Play Store", "image": "", "kind": STORE}


def _insert(order, package):
    """A package at the end of the user's apps: before the Play Store while it closes the row."""
    if order and order[-1] == PLAY_STORE:
        return order[:-1] + [package, PLAY_STORE]
    return order + [package]


def reconcile(state, listing, now, join=True):
    """The state after a look at the installed apps (listing). The first look makes the default row;
    later ones drop the apps no longer installed and, with join (Ajustes' Apps nuevas a la fila, on by
    default), add a new install at the end of the user's apps, marked new. Nothing is reordered.
    Returns (state, changed): changed when the row would list anything else."""
    apps = {app.package: app for app in listing.apps if app.package not in EXCLUDED}
    before = tiles(state)
    out = dict(state)
    if not state["seeded"]:
        order, new = default_order(apps.values()), []
        out["seeded"] = float(now)
    else:
        order = [package for package in state["order"] if package in apps or package == PLAY_STORE]
        known, removed = set(state["known"]), set(state["removed"])
        arrivals = sorted((app for package, app in apps.items()
                           if package not in known and package not in removed and package not in order),
                          key=lambda app: (app.label.casefold(), app.package))
        new = [package for package in state["new"] if package in order]
        if join:
            for app in arrivals:
                order = _insert(order, app.package)
                new.append(app.package)
    if PLAY_STORE not in order:
        order = order + [PLAY_STORE]
    out["order"] = order
    out["new"] = new
    # Apps taken off Inicio stay off while installed; one uninstalled and installed again is a new one
    out["removed"] = [package for package in state["removed"] if package in apps and package not in order]
    out["known"] = sorted(apps)
    info = {package: {"label": app.label, "image": app.image, "kind": app.kind} for package, app in apps.items()}
    info[PLAY_STORE] = _store_info(apps)
    out["apps"] = info
    out["source"] = listing.source
    out["companion"] = listing.source == "companion" or (COMPANION in {app.package for app in listing.apps})
    out["checked"] = float(now)
    # The app in front last, as the companion saw it, when that is newer than Kodyfin's own record
    if listing.last_app and listing.written / 1000.0 > out["last_at"] and listing.last_app in apps:
        out["last"] = listing.last_app
        out["last_at"] = listing.written / 1000.0
    if out["last"] in out["new"]:
        out["new"] = [package for package in out["new"] if package != out["last"]]
    return out, tiles(out) != before


def opened(state, package, now):
    """An app opened from its tile: the last one opened (ÚLTIMA), no longer new."""
    out = dict(state)
    out["last"], out["last_at"] = package, float(now)
    out["new"] = [other for other in state["new"] if other != package]
    return out


def move(state, package, index):
    """The app put at index of the row (clamped); the others keep their order."""
    if package not in state["order"]:
        return state
    order = [other for other in state["order"] if other != package]
    index = max(0, min(int(index), len(order)))
    out = dict(state)
    out["order"] = order[:index] + [package] + order[index:]
    return out


def remove(state, package):
    """Quitar de Inicio: the app leaves the row and stays installed (Añadir app offers it again).
    The Play Store never leaves."""
    if package == PLAY_STORE or package not in state["order"]:
        return state
    out = dict(state)
    out["order"] = [other for other in state["order"] if other != package]
    out["new"] = [other for other in state["new"] if other != package]
    out["removed"] = state["removed"] + [package] if package not in state["removed"] else list(state["removed"])
    return out


def add(state, package):
    """Añadir app: at the end of the user's apps, before the Play Store while it closes the row."""
    if package in state["order"] or package not in state["apps"] or package in EXCLUDED:
        return state
    out = dict(state)
    out["order"] = _insert(state["order"], package)
    out["removed"] = [other for other in state["removed"] if other != package]
    return out


def addable(state):
    """The installed apps not on the row, by name, for Añadir app (L24)."""
    return sorted((App(package, info["label"], info["image"], look(info["kind"], info["image"]))
                   for package, info in state["apps"].items()
                   if package not in state["order"] and package not in EXCLUDED and package in state["known"]),
                  key=lambda app: (app.label.casefold(), app.package))


# The companion's second copy of a banner (0.6.1 on), beside the first: 352x198, for Ajustes' 176x99 tiles and
# Añadir app's 71x40. Kodi 22 resizes nothing as it caches a picture and its GUI has no mipmaps, so the
# 640x360 banner drawn there skipped texels; drawn at half its size, a picture is only halved.
SMALL = "-small"


def small_banner(image, exists=os.path.isfile):
    """The companion's small copy of a banner (banners/<package>-small.png) when it wrote one, else the
    banner itself: an older companion's, or a picture that is not the companion's."""
    if not image or "://" in image:
        return image
    root, extension = os.path.splitext(image)
    if extension.lower() != ".png" or root.endswith(SMALL):
        return image
    small = root + SMALL + extension
    return small if exists(small) else image


def look(kind, image):
    """How a tile draws an app, whichever list shows it (Inicio's row, Mover, Ajustes, Añadir app):
    "banner" its own picture, "icon" its icon on the surface with its name under it, "text" its name
    alone on the surface (no picture, or none readable), "store" the Play Store's tile of the skin's."""
    if kind == STORE:
        return STORE
    if not image:
        return TEXT
    return kind if kind in (BANNER, ICON) else ICON


def tiles(state):
    """The row as the plugin lists it: the order, each app with its label, picture and marks."""
    out = []
    for package in state["order"]:
        info = state["apps"].get(package)
        if info is None:
            if package != PLAY_STORE:
                continue
            info = {"label": "Play Store", "image": "", "kind": STORE}
        out.append(Tile(package, info["label"], info["image"], look(info["kind"], info["image"]),
                        package in state["new"], package == state["last"], launch(package, state["companion"])))
    return out


def position(state, package):
    """Where package is on the row (0 first), or None."""
    return state["order"].index(package) if package in state["order"] else None


def removable(package):
    return package != PLAY_STORE


def companion_folder(platform_android, profile):
    """Where the companion's files are: its folder on the TV; on the computer, the dev stand-in in
    the plugin's profile (tools/dev.py apps), so the row can be built and tested there."""
    return COMPANION_FOLDER if platform_android else os.path.join(profile, DEV_FOLDER)
