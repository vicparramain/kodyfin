"""En directo (spec: En directo; kodyfin.livetv): the free channels of Pluto TV and Samsung TV Plus, inside
Kodyfin. A page of the video window, as Juegos is: a hero for the channel in focus (what is on now, its
picture, how long is left and what comes next), then a row per category, each card the channel's logo over
the programme on now with its progress. OK plays the channel full screen in Kodi's player; there Up or Down
opens the player's channel strip (VideoOSD.xml's live branch), which lists from ?row=livestrip, the channel
playing first.

- ?page=live: the page's own item and its texts (container properties kodyfin.*), and each row's path
  (?page=live&row=<category>&v=<version>), so a row lists again only when the guide changed.
- ?row=live: Inicio's En directo, the channels watched last and one of each category.
- ?row=livestrip: the player's strip, the lineup the channel playing was started from turned to start at it.
- ?action=playlive&ch=<key>&from=<category, home or all>: plays a channel. Pluto's token is the plugin's
  own (live-session.json in its profile, about six hours a token); Samsung's redirect is followed here, so
  Kodi opens the stream itself. Home's kodyfin.live.* tell the skin and service.kodyfin what plays.

What it lists is the guide service.kodyfin keeps (live.json in its profile): no request but as a channel
starts. Opening the page asks the service for a pass (NotifyAll(service.kodyfin,live)), which refreshes a
guide gone stale whatever Kodi is doing. Without the router (default.py), and no GUI lock: items made
offscreen, Home's properties through nolock (tests/test_guilock.py)."""

import json
import os
import time
import urllib.parse

import xbmc
import xbmcaddon
import xbmcgui
import xbmcplugin
import xbmcvfs

from kodyfin import livetv
from resources.lib.nolock import HOME, holds

PLUGIN = "plugin.video.kodyfin"
BASE = "plugin://" + PLUGIN + "/"
SERVICE = "special://profile/addon_data/service.kodyfin/"
PROFILE = "special://profile/addon_data/" + PLUGIN + "/"
RECENT = "live-recent.json"  # [channel keys], the one watched last first
SESSION = "live-session.json"  # Pluto's anonymous session: its client id, token and how long it lasts
ASK = "NotifyAll(service.kodyfin,live)"
SLOTS = len(livetv.CATEGORIES)  # the page's rows (LiveIncludes.xml's 7600 on)
STRIP = 30  # channels the player's strip lists each side of the one playing
# The strip's focus position (LiveIncludes.xml's 9480): a wrapping list selects the item at its focus position
# as it fills, so the channel playing is listed there, the two before it above
STRIP_FOCUS = 2
ADAPTIVE = "inputstream.adaptive"
# Home's, for the player: the channel playing, the row it came from, the stream's address up to its
# query (service.kodyfin's liveservice.py clears them all once it no longer plays), the channel the strip
# lists round (set as a channel starts from a page, and as the OSD closes: VideoOSD.xml), its name
KEY, FROM, FILE, AT, NAME = ("kodyfin.live.key", "kodyfin.live.from", "kodyfin.live.file", "kodyfin.live.at",
                             "kodyfin.live.name")
# Strings (resources/language)
(LIVE, CHANNELS, ONE_CHANNEL, LEFT, NEXT_AT, NOTHING_YET, CANNOT_PLAY, GUIDE_SOON, ON_NOW) = range(30850, 30859)
CATEGORY_NAMES = dict(zip(livetv.CATEGORIES, range(30860, 30860 + len(livetv.CATEGORIES))))


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin live: " + message, level)


def read_json(path, default):
    try:
        with open(xbmcvfs.translatePath(path), encoding="utf-8") as handle:
            found = json.load(handle)
    except (OSError, ValueError):
        return default
    return found if isinstance(found, type(default)) else default


def write_json(path, data):
    target = xbmcvfs.translatePath(path)
    try:
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target + ".tmp", "w", encoding="utf-8") as handle:
            json.dump(data, handle, ensure_ascii=False)
        os.replace(target + ".tmp", target)
    except OSError as error:
        log("{} not kept: {}".format(os.path.basename(target), error), xbmc.LOGWARNING)


class Choices(object):
    """Ajustes › En directo (the plugin's live_pluto, live_samsung and live_hidden) and the channels
    watched last."""

    def __init__(self, addon=None):
        addon = addon or xbmcaddon.Addon(PLUGIN)
        self.services = livetv.services_on(addon.getSettingBool("live_pluto"), addon.getSettingBool("live_samsung"))
        self.hidden = livetv.hidden_categories(addon.getSetting("live_hidden"))
        self.home_on = addon.getSettingBool("row_live")
        self.recent = [key for key in read_json(PROFILE + RECENT, []) if isinstance(key, str)]
        self.string = addon.getLocalizedString


def load_guide():
    return livetv.load(xbmcvfs.translatePath(SERVICE + livetv.FILENAME))


def query_of(argv):
    return dict(urllib.parse.parse_qsl((argv[2] if len(argv) > 2 else "").lstrip("?")))


def play_address(key, came_from, strip=False):
    params = {"action": "playlive", "ch": key, "from": came_from}
    if strip:
        params["strip"] = "1"
    return BASE + "?" + urllib.parse.urlencode(params)


def title_size(title):
    length = len(title or "")
    return "l" if length <= 16 else "m" if length <= 23 else "s"


def card_item(info, string, came_from, version="", strip=False, now=None, playing=""):
    """A channel's card: the programme on now over its picture, the channel's logo at its corner, its
    progress as the card's bar (the resume point), the hero's lines, and OK's address."""
    now = time.time() if now is None else now
    item = xbmcgui.ListItem(info["title"], offscreen=True)
    art = {"landscape": info["card"], "fanart": info["hero"], "cardlogo": info["logo"], "thumb": info["logo"]}
    item.setArt({name: url for name, url in art.items() if url})
    tag = item.getVideoInfoTag()
    tag.setTitle(info["title"])
    tag.setPlot(info["plot"])
    tag.setMediaType("video")
    if info["length"]:
        tag.setResumePoint(info["elapsed"], info["length"])
    left = string(LEFT).format(minutes=info["left"]) if info["length"] else ""
    times = "{} – {}".format(livetv.clock(info["start"]), livetv.clock(info["stop"])) if info["length"] else ""
    following = string(NEXT_AT).format(title=info["next"]) if info["next"] else ""
    item.setProperties({
        "kind": "live", "key": info["key"], "channel": info["channel"], "service": info["service"],
        "titlemode": "logo" if info["logo"] else "text", "titlesize": title_size(info["title"]),
        "chip": info["channel"], "remaining": left, "subtitle": info["subtitle"],
        "meta": " · ".join(part for part in (info["channel"], times, left) if part),
        "times": times, "plot": info["plot"], "upcoming": following,
        "upcomingref": livetv.clock(info["nextstart"]) if info["next"] else "",
        "next": info["next"], "nextat": livetv.clock(info["nextstart"]) if info["next"] else "",
        "range": "0,{:.1f}".format(100.0 * info["elapsed"] / info["length"]) if info["length"] else "",
        "category": string(CATEGORY_NAMES[info["category"]]), "version": version,
        "playing": "true" if playing and info["key"] == playing else ""})
    return play_address(info["key"], came_from, strip), item, False


def page(argv):
    handle = int(argv[1])
    query = query_of(argv)
    if query.get("row"):
        return row(handle, query)
    xbmc.executebuiltin(ASK)  # a guide gone stale is asked for now, whatever Kodi is doing
    choices = Choices()
    string = choices.string
    guide = load_guide()
    now = time.time()
    listed = livetv.rows(guide, choices.services, choices.hidden)
    # The rows list again when the guide changes and every five minutes (what is on moves on)
    version = "{:x}{:x}".format(int(guide.get("made", 0)), int(now // 300))
    count = sum(len(channels) for _, channels in listed)
    url = BASE + "?page=live"
    properties = {"page": "live", "title": string(LIVE), "path": argv[0] + argv[2], "v": version,
                  "count": (string(CHANNELS).format(count=count) if count != 1 else string(ONE_CHANNEL)) if count
                  else string(GUIDE_SOON if choices.services else NOTHING_YET),
                  "rows": str(len(listed)), "firstrow": "7600" if listed else ""}
    for slot in range(SLOTS):
        if slot < len(listed):
            category, channels = listed[slot]
            properties["r{}.title".format(slot)] = string(CATEGORY_NAMES[category])
            properties["r{}.count".format(slot)] = str(len(channels))
            properties["r{}.path".format(slot)] = "{}&row={}&v={}".format(url, category, version)
        else:
            for part in ("title", "count", "path"):
                properties["r{}.{}".format(slot, part)] = ""
    for name, value in properties.items():
        xbmcplugin.setProperty(handle, "kodyfin." + name, value)
    xbmcplugin.setPluginCategory(handle, string(LIVE))
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    if listed:  # the page's own item (view 59 takes the focus and gives it to the first row)
        item = xbmcgui.ListItem(string(LIVE), offscreen=True)
        item.setProperties({"kind": "page"})
        xbmcplugin.addDirectoryItems(handle, [(url + "&self=1", item, False)])
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)
    log("listed {} channels in {} rows".format(count, len(listed)))


def row(handle, query):
    """One of the page's rows: a category's channels."""
    choices = Choices()
    guide = load_guide()
    category = query.get("row")
    now = time.time()
    found = []
    for name, channels in livetv.rows(guide, choices.services, choices.hidden):
        if name == category:
            found = [card_item(livetv.card(channel, guide, now), choices.string, category, query.get("v", ""), now=now)
                     for channel in channels]
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    xbmcplugin.addDirectoryItems(handle, found)
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)


def home_row(argv):
    """Inicio's En directo (?row=live) and the player's strip (?row=livestrip)."""
    handle = int(argv[1])
    query = query_of(argv)
    choices = Choices()
    guide = load_guide()
    now = time.time()
    found = []
    if query.get("row") == "livestrip":
        came_from = query.get("from") or "all"
        lineup = livetv.lineup(guide, choices.services, choices.hidden, None if came_from == "home" else came_from)
        turned = livetv.around(lineup, query.get("ch", ""))
        if len(turned) > 2 * STRIP:
            turned = turned[:STRIP] + turned[-STRIP:]
        if turned:
            cut = len(turned) - STRIP_FOCUS % len(turned)
            turned = turned[cut:] + turned[:cut]
        playing = HOME.getProperty(KEY)
        found = [card_item(livetv.card(channel, guide, now), choices.string, came_from, strip=True, now=now,
                           playing=playing) for channel in turned]
    elif choices.home_on and choices.services:
        found = [card_item(livetv.card(channel, guide, now), choices.string, "home", now=now)
                 for channel in livetv.home_row(guide, choices.services, choices.hidden, choices.recent)]
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    xbmcplugin.addDirectoryItems(handle, found)
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)


# ----- playing ------------------------------------------------------------------------------------

def pluto_session(now):
    """The plugin's Pluto session, a new one when it ran out (its client id kept, as an app keeps one)."""
    kept = read_json(PROFILE + SESSION, {})
    if livetv.session_good(kept, now):
        return kept
    client = kept.get("client") or __import__("uuid").uuid4().hex
    session = livetv.boot(livetv.http_get, client, now)
    session["client"] = client
    write_json(PROFILE + SESSION, session)
    return session


def stream_of(channel, now):
    """(the address Kodi opens, the headers it sends): Pluto's with the session's token, Samsung's where
    its redirect leads."""
    if channel["service"] == livetv.PLUTO:
        return livetv.pluto_stream(channel["id"], pluto_session(now)), {}
    headers = {"User-Agent": channel["agent"]} if channel.get("agent") else {}
    return livetv.http_get(livetv.samsung_stream(channel), headers, answer_redirect=True), headers


def play(query):
    key, came_from = query.get("ch", ""), query.get("from") or "all"
    string = xbmcaddon.Addon(PLUGIN).getLocalizedString
    guide = load_guide()
    channel = livetv.channel_by_key(guide, key)
    now = time.time()
    if channel is None:
        log("no channel {}".format(key), xbmc.LOGWARNING)
        return
    try:
        url, headers = stream_of(channel, now)
    except livetv.LiveError as error:
        log("{} does not start: {}".format(channel["name"], error), xbmc.LOGWARNING)
        xbmcgui.Dialog().notification(channel["name"], string(CANNOT_PLAY), xbmcgui.NOTIFICATION_WARNING, 4000)
        return
    info = livetv.card(channel, guide, now)
    item = xbmcgui.ListItem(channel["name"], offscreen=True)
    item.setArt({"thumb": channel.get("logo") or "", "icon": channel.get("logo") or ""})
    tag = item.getVideoInfoTag()
    tag.setTitle(info["title"])
    tag.setPlot(info["plot"])
    tag.setMediaType("video")
    item.setContentLookup(False)
    item.setMimeType("application/vnd.apple.mpegurl")
    adaptive = holds("System.AddonIsEnabled({})".format(ADAPTIVE))
    if adaptive:
        # Pluto's stitched ads are periods of their own; the end of a live playlist is no end
        item.setProperty("inputstream", ADAPTIVE)
        item.setProperty(ADAPTIVE + ".manifest_config", '{"hls_ignore_endlist":true}')
        if headers:
            text = urllib.parse.urlencode(headers)
            item.setProperty(ADAPTIVE + ".manifest_headers", text)
            item.setProperty(ADAPTIVE + ".stream_headers", text)
        address = url
    else:  # Kodi's own HLS (ffmpeg): the headers after a bar
        address = url + ("|" + urllib.parse.urlencode(headers) if headers else "")
    HOME.setProperty(KEY, key)
    HOME.setProperty(FROM, came_from)
    HOME.setProperty(NAME, channel["name"])
    HOME.setProperty(FILE, url.split("?", 1)[0])
    if query.get("strip") != "1":
        HOME.setProperty(AT, key)
    write_json(PROFILE + RECENT, livetv.remember(read_json(PROFILE + RECENT, []), key))
    log("plays {} ({}, {})".format(channel["name"], channel["service"], "adaptive" if adaptive else "Kodi's HLS"))
    xbmc.Player().play(address, item)


def run(argv):
    query = argv[2] if len(argv) > 2 else ""
    if query.startswith("?action=playlive"):
        play(query_of(argv))
    elif query.startswith("?row=live"):
        home_row(argv)
    else:
        page(argv)
