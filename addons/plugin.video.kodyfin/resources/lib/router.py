"""plugin.video.kodyfin: rows for the skin's widgets, and the hand-off of playback to JellyCon.

plugin://plugin.video.kodyfin/?row=continue        Seguir viendo
plugin://plugin.video.kodyfin/?row=latest_movies   Novedades en pelis (first movie library)
plugin://plugin.video.kodyfin/?action=play&id=..   play through JellyCon
"""

import json
import os
import urllib.parse
from concurrent.futures import ThreadPoolExecutor

import xbmc
import xbmcaddon
import xbmcgui
import xbmcplugin
import xbmcvfs

from kodyfin import jellyfin, logo, present, rows

ADDON = xbmcaddon.Addon()
PROFILE = xbmcvfs.translatePath(ADDON.getAddonInfo("profile"))
LOGO_CACHE = os.path.join(PROFILE, "logos.json")
JELLYCON = "plugin.video.jellycon"
LIMIT = 20

# present.Texts attribute -> string id in resources/language
TEXT_IDS = {"movie": 30001, "show": 30002, "next_up": 30003, "season_episode": 30004, "episode_ref": 30005,
            "episode_title": 30006, "minutes": 30007, "hours_minutes": 30008, "remaining": 30009, "decimal": 30010}


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin: " + message, level)


def texts():
    localised = present.Texts()
    for name, string_id in TEXT_IDS.items():
        value = ADDON.getLocalizedString(string_id)
        if value:
            setattr(localised, name, value)
    return localised


def client():
    settings = {key: ADDON.getSetting(key) for key in ("server_url", "token", "user_id", "device_id")}
    if not (settings["server_url"] and settings["token"] and settings["user_id"]):
        log("no server login yet", xbmc.LOGWARNING)
        return None
    return jellyfin.Client(settings["server_url"], settings["token"], settings["user_id"],
                           settings["device_id"] or "kodyfin", device="Kodi",
                           version=ADDON.getAddonInfo("version"))


def dark_logos(api, items):
    """Logo tags too dark for our ground. Each logo is measured once, then cached."""
    try:
        with open(LOGO_CACHE, encoding="utf-8") as cached:
            measured = json.load(cached)
    except (OSError, ValueError):
        measured = {}
    todo = {ref[1]: ref for ref in map(present.logo_ref, items) if all(ref) and ref[1] not in measured}
    if todo:
        def measure(ref):
            url = api.image_url(ref[0], "Logo", ref[1], maxWidth=160, format="Png")
            try:
                return ref[1], logo.luminance(api.fetch(url)), True
            except jellyfin.JellyfinError:
                return ref[1], None, False  # try again next time
        with ThreadPoolExecutor(max_workers=6) as pool:
            for tag, value, done in pool.map(measure, todo.values()):
                if done:
                    measured[tag] = value
        os.makedirs(PROFILE, exist_ok=True)
        with open(LOGO_CACHE, "w", encoding="utf-8") as cache:
            json.dump(measured, cache)
    return {tag for tag, value in measured.items() if value is not None and value < logo.DARK}


def build_row(api, row):
    localised = texts()
    if row == "continue":
        entries = rows.continue_watching(api.resume(LIMIT), api.next_up(LIMIT), LIMIT)
        dark = dark_logos(api, [entry.item for entry in entries])
        return [present.card(entry.item, localised, api.image_url, next_up=entry.next_up, dark_logos=dark)
                for entry in entries]
    if row == "latest_movies":
        movies = [library for library in rows.libraries(api.views()) if library.kind == "movies"]
        if not movies:
            return []
        items = api.latest(movies[0].id, LIMIT)
        dark = dark_logos(api, items)
        return [present.card(item, localised, api.image_url, dark_logos=dark) for item in items]
    log("unknown row " + row, xbmc.LOGWARNING)
    return []


def list_item(card):
    item = xbmcgui.ListItem(card.title, offscreen=True)
    item.setArt(card.art)
    item.setProperties({
        "chip": card.chip,
        "meta": card.meta,
        "rating": card.rating,
        "plot": card.plot,
        "remaining": card.remaining,
        "percent": str(card.percent),
        "titlemode": card.title_mode,
        "tone": card.tone,
        "titlesize": card.title_size,
        "postertitle": "true" if card.poster_title else "",
        "is4k": "true" if card.is4k else "",
        "kind": card.kind,
    })
    tag = item.getVideoInfoTag()
    tag.setTitle(card.title)
    tag.setPlot(card.plot)
    tag.setMediaType("episode" if card.kind == "episode" else "movie")
    if card.resume_seconds:
        tag.setResumePoint(card.resume_seconds, card.total_seconds)
    item.setProperty("IsPlayable", "false")
    return item


def play_url(base, card):
    return base + "?" + urllib.parse.urlencode({"action": "play", "id": card.item_id, "ticks": card.resume_ticks})


def play(params):
    """Resume where it was left, as Seguir viendo does. The item page asks first (milestone 4)."""
    if not xbmc.getCondVisibility("System.HasAddon({})".format(JELLYCON)):
        xbmcgui.Dialog().notification("kodyfin", ADDON.getLocalizedString(30011), xbmcgui.NOTIFICATION_WARNING)
        return
    url = "plugin://{}/?mode=PLAY&item_id={}&auto_resume={}".format(JELLYCON, params["id"], params.get("ticks", "0"))
    xbmc.executebuiltin("RunPlugin({})".format(url))


def run(argv):
    base, handle = argv[0], int(argv[1])
    params = dict(urllib.parse.parse_qsl(argv[2].lstrip("?")))
    if params.get("action") == "play":
        play(params)
        return
    cards = []
    api = client()
    if api and params.get("row"):
        try:
            cards = build_row(api, params["row"])
        except jellyfin.JellyfinError as error:
            log(str(error), xbmc.LOGWARNING)
    xbmcplugin.setContent(handle, "videos")
    xbmcplugin.addDirectoryItems(handle, [(play_url(base, card), list_item(card), False) for card in cards])
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)
