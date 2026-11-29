"""plugin.video.kodyfin: rows for the skin's lists, the item pages, and the hand-off of playback to JellyCon.

Rows, for lists on Inicio and on the item pages:
  ?row=continue                    Seguir viendo
  ?row=latest_movies               Novedades en pelis (first movie library)
  ?row=cast&id=..                  the cast of an item page
  ?row=similar&id=..               Más como esta
  ?row=seasons&id=..               season tabs of a series page
  ?row=episodes&series=..&season=..
Novedades and Más como esta show one card per film, 4K when any copy is, once the
service has built the server index; until then they show what the server sends.
Pages open in Kodi's video window, so Kodi keeps the history and Back works:
  ?page=item&id=..                 a movie or series page; its listed items are the page's buttons
Actions:
  ?action=play&id=..&ticks=..[&source=..][&ask=1]   through JellyCon; ask=1 asks where to start
  ?action=trailer&video=..         a YouTube trailer
  ?action=version&id=..            pick a version, then play it
  ?action=menu                     the item menu for the focused item (long press of OK)
  ?action=watched&id=..&played=1|0
"""

import json
import os
import sqlite3
import time
import urllib.parse
from concurrent.futures import ThreadPoolExecutor

import xbmc
import xbmcaddon
import xbmcgui
import xbmcplugin
import xbmcvfs

from kodyfin import duplicates, fit, jellyfin, logo, pages, present, rows, serverindex

ADDON = xbmcaddon.Addon()
PROFILE = xbmcvfs.translatePath(ADDON.getAddonInfo("profile"))
LOGO_CACHE = os.path.join(PROFILE, "logos.json")
PAGE_CACHE = os.path.join(PROFILE, "pages")
SERVER_INDEX = os.path.join(PROFILE, serverindex.FILENAME)  # kept by service.kodyfin
BASE = "plugin://plugin.video.kodyfin/"
JELLYCON = "plugin.video.jellycon"
YOUTUBE = "plugin.video.youtube"
LIMIT = 20
SIMILAR = 12
SPARE = 6  # rows that merge duplicates ask for a few more, so they stay full
HOME = xbmcgui.Window(10000)

# present.Texts attribute -> string id in resources/language
TEXT_IDS = {"movie": 30001, "show": 30002, "next_up": 30003, "season_episode": 30004, "episode_ref": 30005,
            "episode_title": 30006, "minutes": 30007, "hours_minutes": 30008, "remaining": 30009, "decimal": 30010,
            "play": 30012, "resume_from": 30013, "from_start": 30014, "trailer": 30015, "version": 30016,
            "continue_with": 30017, "watch_episode": 30018, "season": 30019, "specials": 30020, "seasons": 30021,
            "one_season": 30022, "episode_label": 30023, "seen": 30024, "aired": 30025, "date": 30026,
            "months": 30027, "directed": 30028, "written": 30029, "role": 30030,
            "mark_seen": 30044, "mark_unseen": 30046}
# The menus' own texts
NO_JELLYCON, RESUME_QUESTION, POSITION_OF, WATCH_TRAILER, CHOOSE_VERSION = 30011, 30040, 30041, 30042, 30043
REMOVE_FROM_CONTINUE, SERIES_SEEN, SERIES_UNSEEN, SEASON_SEEN, SEASON_UNSEEN = 30050, 30051, 30052, 30053, 30054
SPECIALS_SEEN, SPECIALS_UNSEEN, WHAT_TO_MARK = 30055, 30056, 30057
READ_MORE = 30058
HIDDEN = os.path.join(PROFILE, "hidden.json")
MARK_SEEN_F, MARK_SEEN_M, MARK_UNSEEN_F, MARK_UNSEEN_M, GO_TO_SERIES, NO_YOUTUBE = (30044, 30045, 30046, 30047,
                                                                                  30048, 30049)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin: " + message, level)


def string(string_id):
    return ADDON.getLocalizedString(string_id)


def texts():
    localised = present.Texts()
    for name, string_id in TEXT_IDS.items():
        value = string(string_id)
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


def url(**params):
    return BASE + "?" + urllib.parse.urlencode(params)


def page_url(item_id, kind=""):
    """An item page. kind "series" lets the page ask for seasons and next episode at once."""
    return url(page="item", id=item_id, kind=kind) if kind else url(page="item", id=item_id)


VIEWS_CACHE_SECONDS = 6 * 3600


def cached_views(api):
    """The user's libraries: they hardly change, so a copy serves for a few hours."""
    path = os.path.join(PAGE_CACHE, "views.json")
    try:
        if time.time() - os.path.getmtime(path) < VIEWS_CACHE_SECONDS:
            with open(path, encoding="utf-8") as cached:
                return json.load(cached)
    except (OSError, ValueError):
        pass
    views = api.views()
    remember("views", views)
    return views


# ----- logos ----------------------------------------------------------------------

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
            address = api.image_url(ref[0], "Logo", ref[1], maxWidth=160, format="Png")
            try:
                return ref[1], logo.luminance(api.fetch(address)), True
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


# ----- page cache: the page call keeps what its rows need a moment later ------------------

def remember(name, data):
    os.makedirs(PAGE_CACHE, exist_ok=True)
    with open(os.path.join(PAGE_CACHE, name + ".json"), "w", encoding="utf-8") as cache:
        json.dump(data, cache)


def recall(name):
    try:
        with open(os.path.join(PAGE_CACHE, name + ".json"), encoding="utf-8") as cached:
            return json.load(cached)
    except (OSError, ValueError):
        return None


# ----- rows -----------------------------------------------------------------------

def card_item(card):
    item = xbmcgui.ListItem(card.title, offscreen=True)
    item.setArt(card.art)
    item.setProperties({
        "id": card.item_id,
        "chip": card.chip,
        "meta": card.meta,
        "rating": card.rating,
        # Inicio's hero shows three lines, cut with an ellipsis; the info tag keeps the whole plot
        "plot": fit.clamp(card.plot, *fit.HERO)[0],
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


def card_rows(api, row, params):
    localised = texts()
    if row == "continue":
        with ThreadPoolExecutor(max_workers=2) as pool:
            resume, next_up = pool.submit(api.resume, LIMIT), pool.submit(api.next_up, LIMIT)
            entries = rows.continue_watching(resume.result(), next_up.result(), LIMIT, hidden=load_hidden())
        # Episodes carry no genres; their series do, fetched together in one call
        genres = api.genres_of([e.item["SeriesId"] for e in entries if e.item.get("Type") == "Episode"
                                and e.item.get("SeriesId") and not e.item.get("Genres")])
        for entry in entries:
            if entry.item.get("Type") == "Episode" and not entry.item.get("Genres"):
                entry.item["Genres"] = genres.get(entry.item.get("SeriesId"), [])
        dark = dark_logos(api, [entry.item for entry in entries])
        listed = []
        for entry in entries:
            card = present.card(entry.item, localised, api.image_url, next_up=entry.next_up, dark_logos=dark)
            listed_item = card_item(card)
            listed_item.setProperty("continue", "true")  # the item menu offers Quitar de Seguir viendo
            listed.append((url(action="play", id=card.item_id, ticks=card.resume_ticks), listed_item, False))
        return listed
    if row not in ("latest_movies", "similar"):
        log("unknown row " + row, xbmc.LOGWARNING)
        return []
    index = serverindex.open_ready(SERVER_INDEX, api)  # None until the service has built it
    try:
        spare = SPARE if index else 0
        if row == "latest_movies":
            movies = [library for library in rows.libraries(cached_views(api)) if library.kind == "movies"]
            items = api.latest(movies[0].id, LIMIT + spare) if movies else []
            items, badged = merge_copies(index, items, LIMIT)
        else:
            items = api.similar(params["id"], SIMILAR + spare)
            items, badged = merge_copies(index, items, SIMILAR, page_id=params["id"])
    finally:
        if index:
            index.close()
    # Only Novedades feeds the hero, which shows clear logos; posters never do, and measuring
    # a dozen logos is slow on the TV (pure-Python PNG decoding).
    dark = dark_logos(api, items) if row == "latest_movies" else ()
    cards = [present.card(item, localised, api.image_url, dark_logos=dark) for item in items]
    for card in cards:
        card.is4k = card.is4k or card.item_id in badged
    return [(page_url(c.item_id, "series" if item.get("Type") == "Series" else ""), card_item(c), True)
            for item, c in zip(items, cards)]


def merge_copies(index, items, limit, page_id=None):
    """One card per film or series however many libraries hold it, where its first copy
    stood, with the 4K badge when any copy is 4K. page_id: the page whose Más como esta
    this is, whose own copies stay out. Without a whole server index the row stays as the
    server sent it. Returns (items, ids of the cards to badge)."""
    if not index:
        return items[:limit], set()
    try:
        stored = index.keys([item.get("Id") for item in items] + [page_id])

        def key(item):
            return stored.get(item.get("Id")) or duplicates.group_key(item)
        skip = set()
        if page_id:
            skip.add(stored.get(page_id) or duplicates.group_key(recall("item-" + page_id) or {"Id": page_id}))
        kept = duplicates.drop_duplicates(items, key, index.groups_4k({key(item) for item in items}), skip)
    except sqlite3.Error as error:
        log("server index: {}".format(error), xbmc.LOGWARNING)
        return items[:limit], set()
    kept = kept[:limit]
    return [item for item, _ in kept], {item["Id"] for item, flag in kept if flag}


def cast_row(api, params):
    item = recall("item-" + params["id"]) or api.item(params["id"])
    listed = []
    for person in pages.cast(item, texts(), api.image_url):
        entry = xbmcgui.ListItem(person.name, person.role, offscreen=True)
        if person.photo:
            entry.setArt({"thumb": person.photo, "icon": person.photo})
        entry.setProperties({"id": person.id, "kind": "person", "initials": person.initials, "tone": person.tone})
        listed.append((url(action="noop"), entry, False))  # person pages come with milestone 8
    return listed


def season_row(api, params):
    """Season tabs. Each knows its series, and the page's current season is marked, so the
    skin shows the right one before anyone moves through the tabs (MyVideoNav.xml)."""
    current = (recall("page-" + params["id"]) or {}).get("season")
    listed = []
    seasons = recall("seasons-" + params["id"])  # the page has just fetched them
    if seasons is None:
        seasons = api.seasons(params["id"])
    for index, season in enumerate(pages.season_list(seasons, texts())):
        entry = xbmcgui.ListItem(season.label, str(season.count), offscreen=True)
        entry.setProperties({"id": season.id, "kind": "season", "index": str(index), "seriesid": params["id"],
                             "current": "true" if season.id == current else "",
                             "fresh": "true" if season.fresh else "",
                             "w": str(pages.tab_width(season.label, season.count, season.fresh))})
        listed.append((url(action="noop"), entry, False))
    return listed


def episode_row(api, params):
    cached = recall("episodes-" + params["season"])
    items = cached if cached is not None else api.episodes(params["series"], params["season"])
    listed = []
    for item, episode in zip(items, pages.episodes(items, texts(), api.image_url)):
        entry = xbmcgui.ListItem(episode.title, episode.meta, offscreen=True)
        if episode.thumb:
            entry.setArt({"thumb": episode.thumb, "landscape": episode.thumb})
        entry.setProperties({"id": episode.id, "kind": "episode", "plot": fit.clamp(episode.plot, *fit.EPISODE)[0],
                             "plotfull": episode.plot, "aired": episode.aired,
                             "percent": str(episode.percent), "seen": "true" if episode.seen else "",
                             "tone": episode.tone})
        tag = entry.getVideoInfoTag()
        tag.setMediaType("episode")
        tag.setPlot(episode.plot)
        if episode.resume_ticks and item.get("RunTimeTicks"):
            tag.setResumePoint(pages.seconds(episode.resume_ticks), pages.seconds(item["RunTimeTicks"]))
        listed.append((url(action="play", id=episode.id, ticks=episode.resume_ticks, ask=1), entry, False))
    return listed


# ----- pages ----------------------------------------------------------------------

BUTTON_ICONS = {"resume": "play", "restart": "restart", "play": "play", "trailer": "trailer", "version": "versions",
                "next": "play", "seen": "seen", "unseen": "seen", "seenmenu": "seen", "more": "more"}

BUTTON_ACTIONS = {
    "resume": lambda page: url(action="play", id=page.item_id, ticks=page.resume_ticks),
    "restart": lambda page: url(action="play", id=page.item_id, ticks=0),
    "play": lambda page: url(action="play", id=page.item_id, ticks=0),
    "trailer": lambda page: url(action="trailer", video=page.trailer),
    "version": lambda page: url(action="version", id=page.item_id),
    "next": lambda page: url(action="play", id=page.next_episode_id, ticks=page.next_ticks, ask=0),
    "seen": lambda page: url(action="watched", id=page.item_id, played=1),
    "unseen": lambda page: url(action="watched", id=page.item_id, played=0),
    "seenmenu": lambda page: url(action="seenmenu", id=page.item_id),
    "more": lambda page: url(action="noop"),  # the skin opens the panel (MyVideoNav.xml, PlotPanel)
}


def item_page(handle, api, params):
    pool = ThreadPoolExecutor(max_workers=3)
    try:
        page, item, episode_index = build_page(pool, api, params)
    finally:
        pool.shutdown(wait=False)
    return list_page(handle, api, page, item, episode_index)


def build_page(pool, api, params):
    """A series' seasons and next episode go out with the item when the link says "series",
    else as soon as the item says so; the page waits once for all of them."""
    early = {}
    if params.get("kind") == "series":
        early = {"id": params["id"], "seasons": pool.submit(api.seasons, params["id"]),
                 "next": pool.submit(api.next_episode, params["id"])}
    item = api.item(params["id"])
    if item.get("Type") == "Episode" and item.get("SeriesId"):
        item = api.item(item["SeriesId"])
    if item.get("Type") == "Series" and early.get("id") != item["Id"]:
        early = {"id": item["Id"], "seasons": pool.submit(api.seasons, item["Id"]),
                 "next": pool.submit(api.next_episode, item["Id"])}
    dark = dark_logos(api, [item])
    remember("item-" + item["Id"], item)
    if item.get("Type") == "Series":
        seasons = early["seasons"].result()
        remember("seasons-" + item["Id"], seasons)
        page = pages.series_page(item, seasons, early["next"].result(), texts(), api.image_url, dark)
        episode_index = 0
        if page.current_season:
            season = api.episodes(item["Id"], page.current_season)
            remember("episodes-" + page.current_season, season)
            ids = [episode["Id"] for episode in season]
            episode_index = ids.index(page.next_episode_id) if page.next_episode_id in ids else 0
    else:
        page = pages.movie_page(item, texts(), api.image_url, dark)
        episode_index = 0
    return page, item, episode_index


def list_page(handle, api, page, item, episode_index):
    plot, cut = fit.clamp(page.plot, *(fit.SERIES if page.kind == "series" else fit.MOVIE))
    buttons = list(page.buttons) + ([pages.Button("more", string(READ_MORE), "")] if cut else [])

    properties = {
        # movieid or seriesid: Kodi loads hidden lists too, and each kind's rows read their own
        "page": page.kind, "id": page.item_id, page.kind + "id": page.item_id,
        "title": page.title, "titlemode": page.title_mode,
        "titlesize": page.title_size, "tone": page.tone, "meta": page.meta, "rating": page.rating,
        "age": page.age, "agew": str(pages.age_width(page.age)) if page.age else "",
        "plot": plot, "plotfull": page.plot, "credits": page.credits, "percent": str(page.percent),
        "remaining": page.remaining, "fanart": page.art.get("fanart", ""),
        "clearlogo": page.art.get("clearlogo", ""), "poster": page.art.get("poster", ""),
        "castcount": str(len(page.cast)),
    }
    if page.kind == "series":
        properties.update(season=page.current_season or "", seasonindex=str(page.season_index),
                          episodeindex=str(episode_index),
                          tabw=str(max([pages.tab_width(s.label, s.count, s.fresh) for s in page.seasons] or [0])))
        # The season tabs mark the current one (season_row). Never touch a window from here:
        # while Kodi waits for this listing it can hold the GUI lock, and the call would hang.
        remember("page-" + item["Id"], {"season": page.current_season})
    # The buttons are Kodi buttons sized to their label (MyVideoNav.xml), up to six
    for index, button in enumerate(buttons[:6], 1):
        properties["b{}".format(index)] = pages.button_text(button.label, button.value)
        properties["b{}icon".format(index)] = BUTTON_ICONS[button.kind]
        properties["b{}action".format(index)] = BUTTON_ACTIONS[button.kind](page)
    for key, value in properties.items():
        xbmcplugin.setProperty(handle, "kodyfin." + key, value)
    xbmcplugin.setPluginCategory(handle, page.title)

    # One listed item: the page's own, for the item menu (ListItem.Property(id)) and for
    # the progress bar, which Kodi draws only from a resume point, not from a property.
    entry = xbmcgui.ListItem(page.title, offscreen=True)
    entry.setProperties({"id": page.item_id, "kind": page.kind, "page": page.kind})
    runtime = pages.seconds(item.get("RunTimeTicks"))
    if page.resume_ticks and runtime:
        entry.getVideoInfoTag().setResumePoint(pages.seconds(page.resume_ticks), runtime)
    return [(url(action="noop"), entry, False)]


# ----- actions --------------------------------------------------------------------

def menu_item(label, icon, value=""):
    entry = xbmcgui.ListItem(label, value, offscreen=True)
    entry.setProperty("icon", icon)
    return entry


def ask(heading, options, eyebrow="", resume=None, progress=""):
    """Our menus: Kodi's select dialog in its detailed form, which the skin draws like mockups 10 and 15.

    options: [(label, icon, value)]. resume: (position, runtime) in seconds for the question
    where to start; the skin draws its bar from the first option. Returns the index picked, or None.
    """
    header = {"eyebrow": eyebrow, "progress": progress}
    for key, value in header.items():
        HOME.setProperty("kodyfin.menu." + key, value)
    HOME.setProperty("kodyfin.menu", "true")
    entries = [menu_item(*option) for option in options]
    if resume and entries:
        entries[0].getVideoInfoTag().setResumePoint(*resume)
    try:
        choice = xbmcgui.Dialog().select(heading, entries, useDetails=True)
    finally:
        for key in list(header) + [""]:
            HOME.clearProperty("kodyfin.menu" + ("." + key if key else ""))
    return None if choice < 0 else choice


def eyebrow(item, localised):
    """'ORILLA NORTE · T2 E5' or 'PELÍCULA · 2024 · 1 H 58 MIN' for the dialogs' header."""
    if item.get("Type") == "Episode":
        parts = [item.get("SeriesName") or "",
                 localised.episode_ref.format(season=item.get("ParentIndexNumber"), episode=item.get("IndexNumber"))]
    else:
        title, year = present.clean_title(item.get("Name"), item.get("ProductionYear"))
        runtime = pages.seconds(item.get("RunTimeTicks"))
        parts = [localised.show if item.get("Type") == "Series" else localised.movie]
        if year:
            parts.append(str(year))
        if runtime:
            parts.append(present.duration_text(runtime, localised))
    return localised.separator.join(part for part in parts if part).upper()


def play(params):
    if not xbmc.getCondVisibility("System.HasAddon({})".format(JELLYCON)):
        xbmcgui.Dialog().notification("kodyfin", string(NO_JELLYCON), xbmcgui.NOTIFICATION_WARNING)
        return
    ticks = int(params.get("ticks") or 0)
    if params.get("ask") == "1" and ticks:
        api = client()
        item = api.item(params["id"]) if api else None
        if item:
            localised = texts()
            position = pages.seconds(ticks)
            runtime = pages.seconds(item.get("RunTimeTicks"))
            choice = ask(string(RESUME_QUESTION),
                         [(localised.resume_from.format(time=pages.clock(position)), "play", ""),
                          (localised.from_start, "restart", "")],
                         eyebrow=eyebrow(item, localised),
                         resume=(position, runtime) if runtime else None,
                         progress=string(POSITION_OF).format(position=pages.clock(position),
                                                             total=pages.clock(runtime)) if runtime else "")
            if choice is None:
                return
            ticks = ticks if choice == 0 else 0
    address = "plugin://{}/?mode=PLAY&item_id={}&auto_resume={}".format(JELLYCON, params["id"], ticks)
    if params.get("source"):
        address += "&media_source_id=" + params["source"]
    xbmc.executebuiltin("RunPlugin({})".format(address))


def trailer(params):
    if not xbmc.getCondVisibility("System.HasAddon({})".format(YOUTUBE)):
        xbmcgui.Dialog().notification("kodyfin", string(NO_YOUTUBE), xbmcgui.NOTIFICATION_WARNING)
        return
    xbmc.executebuiltin("PlayMedia(plugin://{}/play/?video_id={})".format(YOUTUBE, params["video"]))


def open_page(item_id, kind=""):
    """An item page: inside the video window when it is already showing one, so Back comes here.

    Opening the window, the time makes the path new: with a path it has seen, Kodi's
    "return" keeps the window wherever it was left (see Home.xml).
    """
    if xbmc.getCondVisibility("Window.IsActive(videos)"):
        xbmc.executebuiltin("Container.Update({})".format(page_url(item_id, kind)))
    else:
        address = url(page="item", id=item_id, kind=kind, t=xbmc.getInfoLabel("System.Time(hh:mm:ss)"))
        xbmc.executebuiltin("ActivateWindow(Videos,{},return)".format(address))


def version(api, params):
    item = api.item(params["id"])
    found = pages.versions(item)
    if not found:
        return
    choice = ask(string(CHOOSE_VERSION), [(v.label, "versions", "") for v in found], eyebrow=eyebrow(item, texts()))
    if choice is None:
        return
    user = item.get("UserData") or {}
    ticks = 0 if user.get("Played") else user.get("PlaybackPositionTicks") or 0
    play({"id": item["Id"], "ticks": ticks, "source": found[choice].id, "ask": "1"})


def load_hidden():
    try:
        with open(HIDDEN, encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return {}


def hide_from_continue(item):
    """Quitar de Seguir viendo, on this device only: the card comes back once its film or
    series moves on (rows.hide_key). The resume point on the server stays as it was."""
    hidden = load_hidden()
    key, marker = rows.hide_key(item)
    hidden.pop(key, None)
    hidden[key] = marker
    hidden = dict(list(hidden.items())[-200:])  # the newest 200 are plenty
    os.makedirs(PROFILE, exist_ok=True)
    with open(HIDDEN, "w", encoding="utf-8") as stored:
        json.dump(hidden, stored)
    refresh_after_change()


def season_option(season):
    """('Marcar la temporada 2 como vista', played now) for a season item."""
    number = season.get("IndexNumber")
    played = bool((season.get("UserData") or {}).get("Played"))
    if number == 0:
        return string(SPECIALS_UNSEEN if played else SPECIALS_SEEN), played
    return string(SEASON_UNSEEN if played else SEASON_SEEN).format(number=number), played


def seen_menu(api, params):
    """The series page's Marcar como vista: the whole series, or the season on show."""
    series = api.item(params["id"])
    # The season on show, as MyVideoNav.xml works it out (EpisodesSeason)
    if xbmc.getInfoLabel("Window(Videos).Property(kodyfin.seasonfor)") == series["Id"]:
        season_id = xbmc.getInfoLabel("Window(Videos).Property(kodyfin.season)")
    else:
        season_id = xbmc.getInfoLabel("Container.Property(kodyfin.season)")
    options, actions = [], []
    series_played = bool((series.get("UserData") or {}).get("Played"))
    options.append((string(SERIES_UNSEEN if series_played else SERIES_SEEN), "seen", ""))
    actions.append(lambda: watched(api, {"id": series["Id"], "played": "0" if series_played else "1"}))
    if season_id:
        label, season_played = season_option(api.item(season_id))
        options.append((label, "seen", ""))
        actions.append(lambda: watched(api, {"id": season_id, "played": "0" if season_played else "1"}))
    title, _ = present.clean_title(series.get("Name"), series.get("ProductionYear"))
    choice = ask(string(WHAT_TO_MARK), options, eyebrow=title.upper())
    if choice is not None:
        actions[choice]()


def refresh_after_change():
    """Rows on Inicio and the page on screen show the new state."""
    HOME.setProperty("kodyfin.refresh", str(xbmc.getInfoLabel("System.Time(hh:mm:ss)")))
    if xbmc.getCondVisibility("Window.IsActive(videos)"):
        xbmc.executebuiltin("Container.Refresh")


def watched(api, params):
    api.set_played(params["id"], params.get("played") == "1")
    refresh_after_change()


def item_menu(api, params):
    """The item menu (mockup 15) for whatever card or page has focus."""
    item_id = xbmc.getInfoLabel("ListItem.Property(id)")
    kind = xbmc.getInfoLabel("ListItem.Property(kind)")
    in_continue = xbmc.getInfoLabel("ListItem.Property(continue)") == "true"
    if not item_id or kind == "person":
        return
    item = api.item(item_id)
    if kind == "season":
        label, played = season_option(item)
        heading, _ = present.clean_title(item.get("SeriesName"), None)
        if ask(heading, [(label, "seen", "")], eyebrow=(item.get("Name") or "").upper()) == 0:
            watched(api, {"id": item_id, "played": "0" if played else "1"})
        return
    localised = texts()
    user = item.get("UserData") or {}
    position = pages.seconds(user.get("PlaybackPositionTicks"))
    runtime = pages.seconds(item.get("RunTimeTicks"))
    in_progress = position > 0 and not user.get("Played")
    female = item.get("Type") in ("Movie", "Series")  # la película, la serie; el capítulo
    options, actions = [], []

    def add(label, icon, value, action):
        options.append((label, icon, value))
        actions.append(action)

    if item.get("Type") == "Series":
        page = pages.series_page(item, [], api.next_episode(item["Id"]), localised, api.image_url)
        for button in page.buttons:
            if button.kind == "next":
                add(button.label, "play", button.value,
                    lambda: play({"id": page.next_episode_id, "ticks": page.next_ticks}))
    elif in_progress:
        remaining = localised.remaining.format(time=present.duration_text(runtime - position, localised))
        add(localised.resume_from.format(time=pages.clock(position)), "play", remaining,
            lambda: play({"id": item_id, "ticks": user.get("PlaybackPositionTicks")}))
        add(localised.from_start, "restart", "", lambda: play({"id": item_id, "ticks": 0}))
    else:
        add(localised.play, "play", "", lambda: play({"id": item_id, "ticks": 0}))
    video = pages.trailer(item)
    if video:
        add(string(WATCH_TRAILER), "trailer", "", lambda: trailer({"video": video}))
    found = pages.versions(item)
    if len(found) > 1:
        add(string(CHOOSE_VERSION), "versions", found[0].label, lambda: version(api, {"id": item_id}))
    if item.get("Type") == "Episode" and item.get("SeriesId"):
        add(string(GO_TO_SERIES), "series", "", lambda: open_page(item["SeriesId"], "series"))
    played = bool(user.get("Played"))
    mark = (MARK_UNSEEN_F if female else MARK_UNSEEN_M) if played else (MARK_SEEN_F if female else MARK_SEEN_M)
    add(string(mark), "seen", "", lambda: watched(api, {"id": item_id, "played": "0" if played else "1"}))
    if item.get("Type") in ("Movie", "Episode") and (in_continue or in_progress):
        add(string(REMOVE_FROM_CONTINUE), "remove", "", lambda: hide_from_continue(item))

    title, _ = present.clean_title(item.get("SeriesName") if item.get("Type") == "Episode" else item.get("Name"),
                                   item.get("ProductionYear"))
    choice = ask(title, options, eyebrow=eyebrow(item, localised))
    if choice is not None:
        actions[choice]()


# ----- entry point ------------------------------------------------------------------

def run(argv):
    handle = int(argv[1])
    params = dict(urllib.parse.parse_qsl(argv[2].lstrip("?")))
    action = params.get("action")
    if action:
        if action == "play":
            play(params)
        elif action == "trailer":
            trailer(params)
        elif action != "noop":
            handler = {"version": version, "menu": item_menu, "watched": watched, "seenmenu": seen_menu}.get(action)
            api = client()
            if not handler:
                log("unknown action " + action, xbmc.LOGWARNING)
            elif api:
                try:
                    handler(api, params)
                except jellyfin.JellyfinError as error:
                    log(str(error), xbmc.LOGWARNING)
        return

    listed = []
    api = client()
    # Kodi loads a page's rows as soon as the window opens, before the page has set its
    # id; those first calls come without one and get an empty row.
    needs = {"cast": "id", "similar": "id", "seasons": "id", "episodes": "season"}
    missing = needs.get(params.get("row")) or ("id" if params.get("page") else None)
    if missing and not params.get(missing):
        api = None
    try:
        if api and params.get("page") == "item":
            listed = item_page(handle, api, params)
            xbmcplugin.setContent(handle, "videos")
        elif api and params.get("row"):
            row = params["row"]
            if row == "cast":
                listed = cast_row(api, params)
            elif row == "seasons":
                listed = season_row(api, params)
            elif row == "episodes":
                listed = episode_row(api, params)
            else:
                listed = card_rows(api, row, params)
            xbmcplugin.setContent(handle, "videos")
    except jellyfin.JellyfinError as error:
        log(str(error), xbmc.LOGWARNING)
    xbmcplugin.addSortMethod(handle, xbmcplugin.SORT_METHOD_NONE)
    xbmcplugin.addDirectoryItems(handle, listed)
    xbmcplugin.endOfDirectory(handle, succeeded=True, cacheToDisc=False)
