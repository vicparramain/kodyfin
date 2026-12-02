"""En directo (spec: En directo): the free channels of Pluto TV and Samsung TV Plus, played inside Kodyfin.

No account, no DRM, nothing written anywhere. The household is in Spain, and both services pick the
country's channels by the network's address: nothing here names a region to them.

- Pluto TV, from its own endpoints: boot.pluto.tv's start gives an anonymous session (a token for
  about eight hours); its channels service gives the channels, their categories and the timelines
  (each programme with its pictures). A channel plays from Pluto's stitcher with that token: HLS,
  its segments under plain AES-128 (no DRM).
- Samsung TV Plus publishes no open interface: the channels and the guide come from i.mjh.nz, the
  public data SlyGuy's Samsung TV Plus add-on reads (Matt Huisman's), and a channel plays through
  that add-on's own redirect (jmp2.uk), which leads to the channel's HLS at Samsung's partners.
  The channels that need Widevine are left out (13 of Spain's 192 in December 2026).

What the service keeps (live.json in its profile) is the channels and, per channel, the programmes
from an hour ago to a few hours ahead: [start, stop, title, subtitle, plot, art], times in epoch
seconds. The plugin lists from it with no request, and asks only as a channel starts (Pluto's token
once in a while, Samsung's redirect).

A channel Kodyfin shows is one entry: a channel both services carry (Samsung lists some of Pluto's)
shows once, Pluto's, whose guide has pictures, unless Pluto is switched off in Ajustes.

No Kodi here: the service's resources/lib/liveservice.py asks and keeps, the plugin's livepage.py lists
and plays.
"""

import gzip
import json
import re
import time
import unicodedata
import urllib.parse

PLUTO, SAMSUNG = "pluto", "samsung"
SERVICES = (PLUTO, SAMSUNG)
REGION = "es"  # Samsung's data per country (Pluto picks by the network's address)
FILENAME = "live.json"

# Pluto TV's own endpoints. The channels service is the one boot names (servers.channels).
PLUTO_BOOT = "https://boot.pluto.tv/v4/start"
PLUTO_CHANNELS_SERVICE = "https://service-channels.clusters.pluto.tv"
PLUTO_CHANNELS = "/v2/guide/channels"
PLUTO_CATEGORIES = "/v2/guide/categories"
PLUTO_TIMELINES = "/v2/guide/timelines"
# The channel's HLS with the session's token alone in its address (the web player's stitcher takes the
# session's whole set of parameters, the device's rough place among them: never in an address Kodi logs)
PLUTO_STREAM = ("https://ipv4.pluto.tv/api/tn/video/playout/v2/stitch/hls/channel/{id}/master.m3u8"
                "?jwt={token}&includeExtendedEvents=true")
# What Pluto's web player says it is (boot asks for an app's name and version, never for a person)
PLUTO_APP = {"appName": "web", "appVersion": "9.20.0", "deviceVersion": "122.0.0", "deviceModel": "web",
             "deviceMake": "chrome", "deviceType": "web", "clientModelNumber": "1.0.0", "serverSideAds": "false",
             "drmCapabilities": "", "blockingMode": "", "notificationVersion": "1", "appLaunchCount": "",
             "lastAppLaunchDate": "", "DNT": "0"}
PLUTO_SESSION_FOR = 6 * 3600  # s a token is used for (boot says 8 h)
CHUNK = 40  # channels a timelines request asks for: 40 over 4 hours is about half a megabyte
DURATION = 240  # minutes of guide a timelines request asks for

# Samsung TV Plus: the public data and redirect (see above)
SAMSUNG_CHANNELS = "https://i.mjh.nz/SamsungTVPlus/.channels.json.gz"
SAMSUNG_GUIDE = "https://i.mjh.nz/SamsungTVPlus/{region}.xml.gz"
SAMSUNG_STREAM = "https://jmp2.uk/{slug}"
SAMSUNG_SLUG = "stvp-{id}"

CHANNELS_EVERY = 24 * 3600  # s: the channels and their categories
GUIDE_EVERY = 2 * 3600  # s: the timelines, so what is on now and next is always there
RETRY = 15 * 60  # s after a failed part before it is asked again
# What is kept of each channel's guide: from the programme on now (one that ended KEEP_BEFORE ago at most) to
# those starting within KEEP_AHEAD, each plot cut at PLOT (the hero shows three lines) and kept only for those
# that start within PLOT_AHEAD (the rest are never on now before the next refresh), Pluto's pictures without
# their sizes (sized() adds them). The plugin reads the whole file for each row it lists: about half a
# megabyte for Spain's 300-odd channels.
KEEP_BEFORE = 600  # s
KEEP_AHEAD = 4 * 3600  # s
PLOT = 240  # characters
PLOT_AHEAD = GUIDE_EVERY + 3600  # s

# Kodyfin's categories, in the page's order, each a row (the plugin's strings name them)
CATEGORIES = ("news", "movies", "series", "crime", "comedy", "entertainment", "reality", "kids", "anime", "sports",
              "documentaries", "lifestyle", "music", "other")
# The services' own categories, as each names them in Spain and in English (accents and case aside)
RAW_CATEGORIES = {
    "noticias": "news", "news": "news", "informativos": "news", "actualidad": "news",
    "cine": "movies", "movies": "movies", "peliculas": "movies", "cine y series": "movies", "accion": "movies",
    "series": "series", "serie": "series", "drama": "series", "bingeable drama": "series", "classic tv": "series",
    "sci-fi & fantasy": "series", "ciencia ficcion": "series", "telenovela": "series", "telenovelas": "series",
    "series clasicas": "series",
    "policiacas": "crime", "crimen": "crime", "crimen y misterio": "crime", "crime": "crime",
    "crime drama": "crime", "true crime": "crime", "paranormal": "crime", "misterio": "crime",
    "comedia": "comedy", "comedy": "comedy", "humor": "comedy",
    "entretenimiento": "entertainment", "entertainment": "entertainment", "mtv en pluto tv": "entertainment",
    "reality": "reality", "realities": "reality", "reality shows": "reality",
    "infantil": "kids", "ninos": "kids", "kids": "kids", "familia": "kids", "family": "kids", "kids & family": "kids",
    "anime": "anime",
    "deportes": "sports", "deporte": "sports", "sports": "sports",
    "documentales": "documentaries", "documentaries": "documentaries", "cultura": "documentaries",
    "real life adventure": "documentaries", "historia": "documentaries", "ciencia": "documentaries",
    "naturaleza": "documentaries",
    "viajes y cocina": "lifestyle", "living": "lifestyle", "estilo de vida": "lifestyle", "cocina": "lifestyle",
    "viajes": "lifestyle", "hogar": "lifestyle",
    "musica": "music", "music": "music", "musica & ambiente": "music", "musica y ambiente": "music",
}
# Categories that say nothing of what a channel is (what is new, the season's): a channel goes by its next one
PROMOTIONAL = ("nuevo en pluto tv", "new on pluto tv", "navidad", "merry christmas!", "christmas", "destacados",
               "featured", "lo mas visto", "most popular")
# Programme pictures: what a card and the hero draw (present.LANDSCAPE's and BACKDROP's sizes)
CARD = (480, 270)
HERO = (1280, 720)
PLACEHOLDER = "default"  # Pluto's stand-in pictures carry it in their names
# Hosts whose pictures never come (a partner's of Pluto's answers 403 to anyone but Pluto's own apps)
NO_PICTURES = ("api.bluevo.com",)
HOME_ROW = 12  # Inicio's En directo: the channels watched last, then one of each category


class LiveError(Exception):
    """A request failed: which service and why (never what the session holds)."""


# ----- small things -------------------------------------------------------------------------------

def plain(text):
    """Lower case, accents gone, spaces single: how categories and names compare."""
    text = unicodedata.normalize("NFKD", text or "")
    text = "".join(c for c in text if not unicodedata.combining(c))
    return " ".join(text.lower().split())


def same_name(name):
    """A channel's name as both services' copies of it compare: letters and digits only."""
    return re.sub(r"[^a-z0-9]", "", plain(name).replace("pluto tv", ""))


def category_of(names):
    """Kodyfin's category for a channel filed under names (its service's, first first)."""
    for name in names:
        key = plain(name)
        if key in PROMOTIONAL:
            continue
        return RAW_CATEGORIES.get(key, "other")
    return "other"


def sized(url, size):
    """A Pluto picture at size (width, height), cropped to fill; any other address as it is."""
    if not url or "images.pluto.tv" not in url:
        return url or ""
    base = url.split("?", 1)[0]
    return "{}?fit=crop&fm=jpg&q=75&w={}&h={}".format(base, size[0], size[1])


def usable_picture(url):
    if not url or PLACEHOLDER in url.rsplit("/", 1)[-1]:
        return False
    return urllib.parse.urlsplit(url).hostname not in NO_PICTURES


def key_of(service, channel_id):
    return "{}:{}".format(service, channel_id)


def split_key(key):
    service, _, channel_id = (key or "").partition(":")
    return (service, channel_id) if service in SERVICES and channel_id else (None, None)


# ----- Pluto TV -----------------------------------------------------------------------------------

def pluto_boot_params(client_id, now):
    params = dict(PLUTO_APP)
    params["clientID"] = client_id
    params["clientTime"] = time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime(now))
    return params


def pluto_session(data, now):
    """What a boot answer gives Kodyfin: the token and the channels service, nothing of the session's
    place (boot answers with the network's city and rough coordinates: never kept, never logged)."""
    token = (data or {}).get("sessionToken")
    if not token:
        raise LiveError("Pluto TV: no session")
    servers = data.get("servers") or {}
    channels = servers.get("channels") or PLUTO_CHANNELS_SERVICE
    if not channels.startswith("https://"):
        channels = PLUTO_CHANNELS_SERVICE
    try:
        refresh = int(data.get("refreshInSec") or 0)
    except (TypeError, ValueError):
        refresh = 0
    lasts = min(PLUTO_SESSION_FOR, refresh) if refresh > 600 else PLUTO_SESSION_FOR
    return {"token": token, "channels": channels.rstrip("/"), "until": now + lasts}


def session_good(session, now):
    return bool(session and session.get("token") and now < session.get("until", 0))


def pluto_channels(channels_data, categories_data):
    """The channels of Pluto's guide, in its numbering, each with Kodyfin's category."""
    named = {}
    for category in (categories_data or {}).get("data") or []:
        for channel_id in category.get("channelIDs") or []:
            named.setdefault(channel_id, []).append(category.get("name") or "")
    found = []
    for channel in (channels_data or {}).get("data") or []:
        channel_id = channel.get("id")
        if not channel_id or channel.get("plutoOfficeOnly") or channel.get("isStitched") is False:
            continue
        images = {image.get("type"): image.get("url") for image in channel.get("images") or []}
        found.append({
            "key": key_of(PLUTO, channel_id), "service": PLUTO, "id": channel_id,
            "name": (channel.get("name") or "").strip(), "number": int(channel.get("number") or 0),
            "logo": images.get("colorLogoPNG") or images.get("logo") or "",
            "art": images.get("featuredImage") or "",
            "category": category_of(named.get(channel_id) or []),
            "featured": int(channel.get("featuredOrder") or 0) if channel.get("featured") else 0,
            "summary": (channel.get("summary") or "").strip()[:PLOT]})
    return [channel for channel in found if channel["name"]]


def pluto_programmes(timelines_data):
    """{channel key: [[start, stop, title, subtitle, plot, art], ...]} of a timelines answer."""
    found = {}
    for entry in (timelines_data or {}).get("data") or []:
        channel_id = entry.get("channelId")
        if not channel_id:
            continue
        listed = []
        for item in entry.get("timelines") or []:
            start, stop = iso_time(item.get("start")), iso_time(item.get("stop"))
            if start is None or stop is None or stop <= start:
                continue
            episode = item.get("episode") or {}
            series = episode.get("series") or {}
            title = (series.get("name") if series.get("type") == "tv" else "") or item.get("title") or \
                episode.get("name") or ""
            subtitle = episode.get("name") or ""
            if plain(subtitle) == plain(title):
                subtitle = ""
            plot = episode.get("description") or series.get("description") or ""
            art = ""
            for picture in (episode.get("featuredImage"), series.get("featuredImage"), episode.get("thumbnail"),
                            episode.get("poster16_9")):
                url = (picture or {}).get("path") or ""
                if usable_picture(url):
                    art = url
                    break
            listed.append([start, stop, title.strip(), subtitle.strip(), plot.strip()[:PLOT], art])
        found[key_of(PLUTO, channel_id)] = listed
    return found


def iso_time(text):
    """Epoch seconds of '2026-12-02T08:15:34.000Z', or None."""
    match = re.match(r"(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d):(\d\d)", text or "")
    if not match:
        return None
    import calendar
    return calendar.timegm(tuple(int(part) for part in match.groups()) + (0, 0, 0))


def pluto_stream(channel_id, session):
    return PLUTO_STREAM.format(id=urllib.parse.quote(channel_id, safe=""),
                               token=urllib.parse.quote(session["token"], safe=""))


# ----- Samsung TV Plus ----------------------------------------------------------------------------

def samsung_channels(data, region=REGION):
    """The region's channels without DRM, and the short schedule the data carries ({key: programmes},
    each programme's end the next one's start)."""
    regions = (data or {}).get("regions") or {}
    channels = (regions.get(region) or {}).get("channels") or {}
    slug = (data or {}).get("slug") or SAMSUNG_SLUG
    agent = ((data or {}).get("headers") or {}).get("user-agent", "")
    found, programmes = [], {}
    for channel_id, channel in channels.items():
        if channel.get("license_url") or not channel.get("name"):
            continue  # Widevine: never played
        key = key_of(SAMSUNG, channel_id)
        found.append({"key": key, "service": SAMSUNG, "id": channel_id, "name": channel["name"].strip(),
                      "number": int(channel.get("chno") or 0), "logo": channel.get("logo") or "", "art": "",
                      "category": category_of([channel.get("group") or ""]), "featured": 0,
                      "summary": (channel.get("description") or "").strip()[:PLOT],
                      "slug": slug.replace("{id}", channel_id), "agent": agent})
        starts = [entry for entry in channel.get("programs") or [] if isinstance(entry, list) and len(entry) >= 2]
        listed = []
        for index, (start, title) in enumerate((entry[0], entry[1]) for entry in starts):
            stop = starts[index + 1][0] if index + 1 < len(starts) else None
            if stop and stop > start:
                listed.append([int(start), int(stop), (title or "").strip(), "", "", ""])
        programmes[key] = listed
    found.sort(key=lambda channel: channel["number"])
    return found, programmes


def xmltv_time(text):
    """Epoch seconds of XMLTV's '20261202075000 +0000', or None."""
    match = re.match(r"(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)\s*([+-])(\d\d)(\d\d)", (text or "").strip())
    if not match:
        return None
    import calendar
    parts = [int(part) for part in match.groups()[:6]]
    offset = (int(match.group(8)) * 60 + int(match.group(9))) * 60 * (1 if match.group(7) == "+" else -1)
    return calendar.timegm(tuple(parts) + (0, 0, 0)) - offset


def samsung_guide(xml_bytes, service=SAMSUNG):
    """{channel key: programmes} of an XMLTV guide (Samsung's: a description and a picture each)."""
    from xml.etree import ElementTree
    import io
    found = {}
    for _, element in ElementTree.iterparse(io.BytesIO(xml_bytes)):
        if element.tag != "programme":
            continue
        start, stop = xmltv_time(element.get("start")), xmltv_time(element.get("stop"))
        channel_id = element.get("channel")
        if channel_id and start is not None and stop is not None and stop > start:
            title = (element.findtext("title") or "").strip()
            subtitle = (element.findtext("sub-title") or "").strip()
            plot = (element.findtext("desc") or "").strip()[:PLOT]
            icon = element.find("icon")
            art = icon.get("src", "") if icon is not None else ""
            found.setdefault(key_of(service, channel_id), []).append([start, stop, title, subtitle, plot, art])
        element.clear()
    for listed in found.values():
        listed.sort()
    return found


def samsung_stream(channel):
    return SAMSUNG_STREAM.format(slug=channel.get("slug") or SAMSUNG_SLUG.format(id=channel["id"]))


def gunzip(body):
    """A body that may come gzipped (the .gz files), as bytes."""
    return gzip.decompress(body) if body[:2] == b"\x1f\x8b" else body


# ----- what the service keeps ----------------------------------------------------------------------

def empty():
    return {"version": 1, "made": 0, "at": {}, "tried": {}, "channels": {}, "programmes": {}}


def load(path):
    try:
        with open(path, encoding="utf-8") as handle:
            data = json.load(handle)
    except (OSError, ValueError):
        return empty()
    if not isinstance(data, dict) or data.get("version") != 1:
        return empty()
    for name, value in empty().items():
        data.setdefault(name, value)
    return data


def save(path, guide):
    import os
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    with open(path + ".tmp", "w", encoding="utf-8") as handle:
        json.dump(guide, handle, ensure_ascii=False, separators=(",", ":"))
    os.replace(path + ".tmp", path)


def due_parts(guide, services, now):
    """The parts to ask for, in order: each service's channels (daily) and guide (every GUIDE_EVERY, or
    sooner when what is kept runs out within the hour). A part that failed waits RETRY."""
    parts = []
    for service in services:
        for part, every in (("channels", CHANNELS_EVERY), ("guide", GUIDE_EVERY)):
            name = "{}.{}".format(service, part)
            if now - guide["tried"].get(name, 0) < RETRY and now - guide["at"].get(name, 0) >= RETRY:
                continue  # it failed lately: later
            since = now - guide["at"].get(name, 0)
            stale = since >= every
            if part == "guide" and not stale and since >= RETRY:
                stale = runs_out(guide, service, now)
            if part == "channels" and not guide["channels"].get(service):
                stale = True
            if stale:
                parts.append(name)
    return parts


def runs_out(guide, service, now, within=3600):
    """Whether most of a service's channels with a guide have no programme past now + within (a channel the
    service gives no guide for never asks for one again)."""
    keys = [channel["key"] for channel in guide["channels"].get(service) or [] if guide["programmes"].get(channel["key"])]
    if not keys:
        return False
    short = sum(1 for key in keys if not any(entry[1] > now + within for entry in guide["programmes"].get(key, [])))
    return short * 2 > len(keys)


def merge_programmes(guide, found, now, replace=True):
    """found's programmes into the guide, past ones (KEEP_BEFORE) dropped. replace: found is the whole
    of each channel's guide (Pluto's timelines, Samsung's XMLTV); else it only fills channels with none
    (Samsung's short schedule)."""
    programmes = guide["programmes"]
    for key, listed in found.items():
        if not replace and any(entry[1] > now for entry in programmes.get(key, [])):
            continue
        if replace:
            older = [entry for entry in programmes.get(key, []) if entry[1] > now - KEEP_BEFORE and
                     (not listed or entry[0] < listed[0][0])]
            listed = older + listed
        programmes[key] = kept(listed, now)


def kept(listed, now):
    found = []
    for entry in listed:
        if entry[1] > now - KEEP_BEFORE and entry[0] < now + KEEP_AHEAD:
            plot = entry[4] if entry[0] < now + PLOT_AHEAD else ""
            art = entry[5].split("?", 1)[0] if "images.pluto.tv" in entry[5] else entry[5]
            found.append([entry[0], entry[1], entry[2], entry[3], plot, art])
    return found


def forget_gone(guide, now):
    """The programmes of channels no longer listed, and the past ones, dropped."""
    keys = {channel["key"] for listed in guide["channels"].values() for channel in listed}
    guide["programmes"] = {key: kept(listed, now) for key, listed in guide["programmes"].items() if key in keys}


# ----- what a page shows ---------------------------------------------------------------------------

def now_and_next(listed, now):
    """(the programme on now, the one after it), each a programme or None."""
    current = following = None
    for index, entry in enumerate(listed or []):
        if entry[0] <= now < entry[1]:
            current = entry
            following = listed[index + 1] if index + 1 < len(listed) else None
            break
        if entry[0] > now:
            following = entry
            break
    return current, following


def progress(entry, now):
    """(seconds since it started, its length) of a programme, for the cards' bar."""
    if not entry:
        return 0, 0
    length = max(1, entry[1] - entry[0])
    return min(length, max(0, now - entry[0])), length


def minutes_left(entry, now):
    return max(1, int(round((entry[1] - now) / 60.0))) if entry else 0


def clock(moment):
    """'21:05' in the device's time."""
    return time.strftime("%H:%M", time.localtime(moment))


def visible(guide, services, hidden):
    """The channels Kodyfin shows: of the services on, in no hidden category, each once (Pluto's copy of
    a channel both carry), in each service's numbering, Pluto's first."""
    shown, names = [], set()
    for service in SERVICES:
        if service not in services:
            continue
        for channel in guide["channels"].get(service) or []:
            if channel["category"] in hidden:
                continue
            name = same_name(channel["name"])
            if name in names:
                continue
            names.add(name)
            shown.append(channel)
    return shown


def rows(guide, services, hidden):
    """[(category, [channels])] in CATEGORIES' order, the featured first within each, then by number."""
    by_category = {}
    for channel in visible(guide, services, hidden):
        by_category.setdefault(channel["category"], []).append(channel)
    found = []
    for category in CATEGORIES:
        listed = by_category.get(category)
        if listed:
            listed.sort(key=lambda channel: (channel["featured"] == 0, channel["featured"],
                                             SERVICES.index(channel["service"]), channel["number"]))
            found.append((category, listed))
    return found


def lineup(guide, services, hidden, category=None):
    """The channels Up and Down walk in the player: the row it was started from, else every row's in turn."""
    found = rows(guide, services, hidden)
    if category and category != "all":
        for name, listed in found:
            if name == category:
                return listed
    return [channel for _, listed in found for channel in listed]


def around(channels, key):
    """The lineup turned to start at key (the player's strip: the channel playing first, the one before it
    last, as a wrapping list shows them round it)."""
    for index, channel in enumerate(channels):
        if channel["key"] == key:
            return channels[index:] + channels[:index]
    return list(channels)


def home_row(guide, services, hidden, recent, size=HOME_ROW):
    """Inicio's En directo: the channels watched last (recent: keys, newest first), then the first of each
    category in turn, each once."""
    by_key = {channel["key"]: channel for channel in visible(guide, services, hidden)}
    picked = [by_key[key] for key in recent if key in by_key][:size]
    seen = {channel["key"] for channel in picked}
    queues = [listed for _, listed in rows(guide, services, hidden)]
    depth = 0
    while len(picked) < size and any(depth < len(listed) for listed in queues):
        for listed in queues:
            if depth < len(listed) and listed[depth]["key"] not in seen and len(picked) < size:
                picked.append(listed[depth])
                seen.add(listed[depth]["key"])
        depth += 1
    return picked


def channel_by_key(guide, key):
    service, _ = split_key(key)
    for channel in guide["channels"].get(service) or []:
        if channel["key"] == key:
            return channel
    return None


def card(channel, guide, now):
    """What a channel's card and the hero show: the programme on now (or the channel itself when the guide
    has none), its picture at the card's and the hero's sizes, its progress, and what comes next."""
    current, following = now_and_next(guide["programmes"].get(channel["key"]), now)
    art = current[5] if current and current[5] else channel.get("art") or ""
    elapsed, length = progress(current, now)
    return {
        "key": channel["key"], "channel": channel["name"], "logo": channel.get("logo") or "",
        "title": current[2] if current and current[2] else channel["name"],
        "subtitle": current[3] if current else "",
        "plot": (current[4] if current and current[4] else channel.get("summary") or ""),
        "card": sized(art, CARD), "hero": sized(art, HERO),
        "start": current[0] if current else 0, "stop": current[1] if current else 0,
        "elapsed": elapsed, "length": length, "left": minutes_left(current, now),
        "next": following[2] if following else "", "nextstart": following[0] if following else 0,
        "category": channel["category"], "service": channel["service"]}


def stamp(guide, services, hidden, recent, now):
    """What Inicio's row shows, as text: it lists again only when a title in it changes."""
    parts = [guide.get("made", 0)]
    for channel in home_row(guide, services, hidden, recent):
        current, _ = now_and_next(guide["programmes"].get(channel["key"]), now)
        parts.append("{}={}".format(channel["key"], current[0] if current else 0))
    import zlib
    return "{:08x}".format(zlib.crc32("|".join(str(part) for part in parts).encode("utf-8")))


def hidden_categories(stored):
    return {part for part in (stored or "").split(",") if part in CATEGORIES}


def services_on(pluto=True, samsung=True):
    return tuple(service for service, on in ((PLUTO, pluto), (SAMSUNG, samsung)) if on)


def remember(recent, key, size=HOME_ROW):
    """recent with key first, once."""
    return ([key] + [other for other in recent if other != key])[:size]


# ----- requests -----------------------------------------------------------------------------------

# Lower case, and no "kodi" in it: Pluto's boot and channels service refuse a user agent naming Kodi (403)
AGENT = "kodyfin"
NAMES = {"boot.pluto.tv": "Pluto TV", "service-channels.clusters.pluto.tv": "Pluto TV", "ipv4.pluto.tv": "Pluto TV",
         "i.mjh.nz": "Samsung TV Plus's data", "raw.githubusercontent.com": "Samsung TV Plus's data",
         "jmp2.uk": "Samsung TV Plus's redirect"}
TIMEOUT = 20


def http_get(url, headers=None, timeout=TIMEOUT, follow=3, answer_redirect=False):
    """GET url, its body (bytes), following redirects; with answer_redirect, the address a redirect
    names instead of following it. LiveError names the service and the failure only (never the address,
    which may hold a token)."""
    from . import transport  # not http.client (kodyfin.transport says why)
    for _ in range(follow + 1):
        parts = urllib.parse.urlsplit(url)
        name = NAMES.get(parts.hostname, parts.hostname)
        target = parts.path + ("?" + parts.query if parts.query else "")
        connection = transport.Connection(parts.scheme, parts.hostname, parts.port, timeout=timeout)
        try:
            connection.request("GET", target or "/", headers=dict({"User-Agent": AGENT, "Accept": "*/*"},
                                                                    **(headers or {})))
            response = connection.getresponse()
            status, body, location = response.status, response.read(), response.getheader("location")
        except OSError as error:  # the transport's errors, the socket's and TLS's
            raise LiveError("{}: {}".format(name, type(error).__name__)) from None
        finally:
            connection.close()
        if status in (301, 302, 303, 307, 308) and location:
            url = urllib.parse.urljoin(url, location)
            if answer_redirect:
                return url
            continue
        if status != 200:
            raise LiveError("{}: HTTP {}".format(name, status))
        return url if answer_redirect else body
    raise LiveError("{}: too many redirects".format(name))


def get_json(get, url, headers=None):
    try:
        return json.loads(gunzip(get(url, headers)).decode("utf-8"))
    except ValueError:
        raise LiveError("{}: not JSON".format(NAMES.get(urllib.parse.urlsplit(url).hostname, "?"))) from None


def boot(get, client_id, now):
    """A new Pluto session (pluto_session's)."""
    query = urllib.parse.urlencode(pluto_boot_params(client_id, now))
    return pluto_session(get_json(get, PLUTO_BOOT + "?" + query), now)


def refresh(guide, services, now, get, client_id, session=None, pause=lambda: False):
    """The due parts asked for, one request at a time, pause() before each (True stops: a key, a video,
    Kodi closing). Returns (the Pluto session used, [parts done], [failures]). Each part changes the
    guide only once whole."""
    done, failed = [], []
    for part in due_parts(guide, services, now):
        service, what = part.split(".")
        guide["tried"][part] = now
        try:
            if service == PLUTO:
                if not session_good(session, now):
                    if pause():
                        break
                    session = boot(get, client_id, now)
                auth = {"Authorization": "Bearer " + session["token"]}
                if what == "channels":
                    if pause():
                        break
                    channels = get_json(get, session["channels"] + PLUTO_CHANNELS +
                                        "?channelIds=&offset=0&limit=1000&sort=number%3Aasc", auth)
                    if pause():
                        break
                    categories = get_json(get, session["channels"] + PLUTO_CATEGORIES, auth)
                    listed = pluto_channels(channels, categories)
                    if not listed:
                        raise LiveError("Pluto TV: no channels")
                    guide["channels"][PLUTO] = listed
                else:
                    keys = [channel["id"] for channel in guide["channels"].get(PLUTO) or []]
                    start = time.strftime("%Y-%m-%dT%H:00:00.000Z", time.gmtime(now))
                    found, stopped = {}, False
                    for first in range(0, len(keys), CHUNK):
                        if pause():
                            stopped = True
                            break
                        query = urllib.parse.urlencode({"start": start, "channelIds": ",".join(keys[first:first + CHUNK]),
                                                        "duration": DURATION})
                        found.update(pluto_programmes(get_json(get, session["channels"] + PLUTO_TIMELINES + "?" + query,
                                                               auth)))
                    if stopped:
                        break
                    merge_programmes(guide, found, now)
            else:
                if what == "channels":
                    if pause():
                        break
                    listed, schedule = samsung_channels(get_json(get, SAMSUNG_CHANNELS))
                    if not listed:
                        raise LiveError("Samsung TV Plus: no channels for the region")
                    guide["channels"][SAMSUNG] = listed
                    merge_programmes(guide, schedule, now, replace=False)
                else:
                    if pause():
                        break
                    merge_programmes(guide, samsung_guide(gunzip(get(SAMSUNG_GUIDE.format(region=REGION), None))), now)
        except LiveError as error:
            failed.append(str(error))
            continue
        guide["at"][part] = now
        done.append(part)
    if done:
        forget_gone(guide, now)
        guide["made"] = now
    return session, done, failed
