"""plugin.video.kodyfin: rows for the skin's lists, the item pages, and the hand-off of playback to JellyCon.

Rows, for lists on Inicio and the item pages:
  ?row=continue                    Seguir viendo, with the cards of the household's other services
                                   (resources/lib/servicecards.py) by last activity
  ?row=latest_movies               Novedades en pelis (first movie library)
  ?row=libraries                   Bibliotecas: a tile per library (property path opens its grid,
                                   rowpath names its row of newest items), Home.xml
  ?row=library&id=..&kind=..       a library's row on Inicio: its newest 20
  ?row=cast&id=..                  the cast of an item page; each person opens their page
  ?row=similar&id=..               Más como esta
  ?row=saga&id=..                  a film's saga, in release order (kodyfin.saga); its first item
                                   carries rowtitle and rowcount, the film on show property here
  ?row=seasons&id=..               season tabs of a series page
  ?row=episodes&series=..&season=..
Novedades, the library rows and Más como esta show one card per film, 4K when any copy is, once the
service has built the server index; until then they show what the server sends.
The daily rows of Inicio, made by the service once a day (kodyfin.dailyrows), each with
its cards in one request and without those watched since; empty until the service made them:
  The recommendation rows (top10, because, recommended, unwatched, saga) show the titles of the user's
  services the service found after the server's, a third of the row at most (kodyfin.outside): their
  cards are kind elsewhere, and OK opens their dialog (action=missing)
  ?row=top10                       Top 10 de la semana: property rank "1".."10"
  ?row=because                     Porque viste: the first item has property rowtitle
  ?row=recommended                 Recomendado para ti
  ?row=unwatched                   De tus géneros, sin ver
  ?row=saga                        Termina la saga
  ?row=pick                        Inicio's carousel: today's picks, CAROUSEL at most, one on show at a
                                   time, each with Gemini's reason (property reason) when the AI has one
  ?row=chosen                      Elegidas para ti: the titles Gemini chose today, each with its reason
                                   (property reason), from the service's ai.json (kodyfin.ai)
                                   (Rows.xml); a card's caption names its kind and first genre
  ?row=theme&n=1..3                a themed row Gemini named (kodyfin.themes), today's or the last good
                                   day's: its first item has property rowtitle, the theme's name
  ?row=genres                      Explorar por género: tiles, property path opens the grid
Pages open in Kodi's video window, so Kodi keeps the history and Back works:
  ?page=item&id=..                 a movie or series page; its listed items are the page's buttons
  ?page=library&id=..&t=..         the library grid: every item, a page at a time, with its sort,
                                   filters and letter: &sort=..&unwatched=1&uhd=1&genre=..&at=..
  ?page=library&kind=movies|shows&t=..  the rail's Películas and Series: one grid of every library
                                   of that kind, a title in several once (the server index); the
                                   largest library alone until the index is whole (rows.rail_library)
  ?page=genre&name=..&kind=movies|shows&t=..  a genre's grid across libraries, the same grid
  ?page=person&tmdb=..[&name=..][&from=<eyebrow>]&t=..  a person (mockup 06), from Reparto and Buscar.
                                   A Reparto person comes with person=<server id> and ci=<place in
                                   the row>, and without tmdb when the server has no TMDb id: then
                                   with name and match=<type>:<id>; from the player's Reparto with
                                   player=1 too (kodyfin.playing.person_path): Back returns to the video
  ?row=person&key=..&part=server|services&filter=..&t=..  the person page's two rows
  ?page=mylist&t=..                Mi lista (mockups 34 and 36), from the top bar
  ?row=mylist&kind=movies|shows|top10&t=..&v=..  its rows: Películas and Series, from what the
                                   page kept (v: their version); top10 while the list is empty
Actions:
  ?action=play&id=..&ticks=..[&source=..][&ask=1]   through JellyCon; ask=1 asks where to start
  ?action=trailer&video=..         a YouTube trailer
  ?action=missing&kind=..&tmdb=..&title=..&year=..  a title from the user's services: its dialog (mockup
                                   L32): where to watch it, Añadir a Mi lista (or Quitar), Ver en <app>, its trailer
  ?action=elsewhere&kind=..&tmdb=..&title=..&year=..  OK on a title from elsewhere in Mi lista: opens it
                                   in its app (Mi lista para todo), else its dialog
  ?action=version&id=..            pick a version, then play it
  ?action=menu                     the item menu for the focused item (long press of OK)
  ?action=watched&id=..&played=1|0
  ?action=mylist&id=..&on=1|0       Añadir a Mi lista or Quitar de Mi lista (every copy), as the
                                   item pages' heart and the item menu do; Me encanta can too
  ?action=rate&id=..&rating=down|up|love|none   No me gusta, Me gusta, Me encanta, or the rating
                                   taken back: the end panel and the item pages' Valorar
                                   (kodyfin.ratings, the one way kodyfin rates)
  ?action=endopen&id=..[&kind=series]  OK on a card of the end panel: playback has stopped, and
                                   the title's page opens
  ?action=more&key=..              the grid on show shows one page more
"""

import datetime
import json
import os
import time
import urllib.parse

STARTED = time.perf_counter()  # this call's clock, from its first imports: run's debug line
BEGUN = time.time()  # when this call began: a listing kept from it is as old as its first request

import xbmc
import xbmcaddon
import xbmcgui
import xbmcplugin
import xbmcvfs

# Only what most calls use; the rest loads where it is needed (each import costs on the TV)
from kodyfin import fit, following, jellyfin, jobs, menu, pages, pagecache, present, rows

from resources.lib import fastpage
from resources.lib.fastpage import Item
from resources.lib.nolock import HOME, holds  # Window(Home) and conditions without the GUI lock

ADDON = xbmcaddon.Addon()
PROFILE = xbmcvfs.translatePath(ADDON.getAddonInfo("profile"))
LOGO_CACHE = os.path.join(PROFILE, "logos.json")
PAGE_CACHE = os.path.join(PROFILE, "pages")
MARKS = os.path.join(PROFILE, "marks")  # kodyfin.marks.FOLDER: the services' marks, made by service.kodyfin
SERVER_INDEX = os.path.join(PROFILE, "index.sqlite")  # serverindex.FILENAME, kept by service.kodyfin
DAILY_ROWS = os.path.join(PROFILE, "discovery.json")  # discovery.FILENAME, made by service.kodyfin
DAILY_ROW_NAMES = ("top10", "pick", "because", "recommended", "unwatched", "saga")
AI_PICKS = os.path.join(PROFILE, "ai.json")  # kodyfin.ai.FILENAME, made by service.kodyfin
# A reason under a poster: two lines of Inter 19 in 240 px (AiIncludes.xml); on the carousel, one line
# of Inter Medium 24 in 1100 px (CarouselIncludes.xml), measured as SemiBold, a little wider, as the
# metrics have no Medium
REASON_BOX = ("inter-regular", 19, 240, 2)
PICK_REASON_BOX = ("inter-semibold", 24, 1100, 1)
# Inicio's carousel (mockup 108): about 8 of today's picks, a dot each
CAROUSEL = 8
BASE = "plugin://plugin.video.kodyfin/"
JELLYCON = "plugin.video.jellycon"
YOUTUBE = "plugin.video.youtube"
LIMIT = 20
SIMILAR = 12
SPARE = 6  # rows that merge duplicates ask for a few more, so they stay full


# HOME (resources/lib/nolock.py) has xbmcgui.Window(10000)'s calls but takes no GUI lock: the video window
# holds that lock while it waits for a page's listing, and an xbmcgui.Window made as the router loaded held
# every page until the busy dialog showed, 100 ms on. Listings never use it all the same.
# What a call does once Kodi has its listing (run): the page never waits for it
AFTER_LISTING = []
# What this call lists: the container's properties and category as data (fastpage.Listing), so that a
# page and its rows are kept to list again at once (kodyfin.pagecache)
LISTING = fastpage.Listing(-1)


def publish(handle, properties):
    """The page's container properties (kodyfin.<name>), to Kodi and to what is kept of the page."""
    LISTING.set(properties)


def category(handle, name):
    LISTING.name(name)

# present.Texts attribute -> string id in resources/language
TEXT_IDS = {"movie": 30001, "show": 30002, "next_up": 30003, "season_episode": 30004, "episode_ref": 30005,
            "episode_title": 30006, "minutes": 30007, "hours_minutes": 30008, "hours": 30231, "remaining": 30009,
            "decimal": 30010,
            "play": 30012, "resume_from": 30013, "from_start": 30014, "trailer": 30015, "version": 30016,
            "continue_with": 30017, "watch_episode": 30018, "season": 30019, "specials": 30020, "seasons": 30021,
            "one_season": 30022, "episode_label": 30023, "seen": 30024, "aired": 30025, "date": 30026,
            "months": 30027, "directed": 30028, "written": 30029, "role": 30030,
            "mark_seen": 30044, "mark_unseen": 30046, "movies_count": 30061,
            "one_movie": 30062, "shows_count": 30063, "one_show": 30064, "thousands": 30065,
            "latest": 30180, "list_and": 30181, "my_list": 30240, "rate": 30400}
# kodyfin.roles.Texts: cast roles, on the item pages and the person page
ROLE_TEXT_IDS = {"role": 30030, "as_himself": 30220, "as_herself": 30221, "host": 30222, "cohost": 30223,
                 "narrator": 30224, "voice": 30225, "voiced": 30226, "additional_voices": 30227, "judge": 30228,
                 "contestant": 30229, "various": 30230}
TEXT_IDS.update(ROLE_TEXT_IDS)
# The menus' own texts
NO_JELLYCON, RESUME_QUESTION, POSITION_OF, WATCH_TRAILER, CHOOSE_VERSION = 30011, 30040, 30041, 30042, 30043
REMOVE_FROM_CONTINUE, SERIES_SEEN, SERIES_UNSEEN, SEASON_SEEN, SEASON_UNSEEN = 30050, 30051, 30052, 30053, 30054
SPECIALS_SEEN, SPECIALS_UNSEEN, WHAT_TO_MARK = 30055, 30056, 30057
READ_MORE = 30058
# Ponme al día (mockups 115 and 116; kodyfin.recap): the page's button and the item menu's line open
# Custom_1190_Recap.xml on its busy dots, which service.kodyfin fills (resources/lib/recaps.py)
RECAP, RECAP_DIALOG = 30720, 1190
BECAUSE = 30070
HIDDEN = os.path.join(PROFILE, "hidden.json")
# kodyfin.following: the series the user watches, kept by service.kodyfin (Nuevo episodio, Nueva
# temporada, Próximamente), and the episodes Inicio's notice has named, in the page cache
FOLLOWING = os.path.join(PROFILE, "following.json")
NOTIFIED = os.path.join(PROFILE, "pages", "notified.json")
NEW_EPISODE, NEW_SEASON = 30482, 30483
FOLLOWING_TEXT_IDS = {"episode": 30484, "season": 30485, "today": 30486, "tomorrow": 30487, "weekday": 30488,
                      "date": 30489, "date_year": 30490, "weekdays": 30491, "months": 30492, "reference": 30493,
                      "one": 30494, "one_season": 30495, "two": 30496, "more": 30497}
# Próximamente (kodyfin.upcoming): the row of what comes next of the series followed and of Mi lista's films,
# made by service.kodyfin, and the notice on the day
UPCOMING = os.path.join(PROFILE, "upcoming.json")
UPCOMING_TEXT_IDS = {"today": 31120, "tomorrow": 31121, "weekdays": 31122, "months": 31123, "date": 31124,
                     "film": 31125, "one": 31126, "one_season": 31127, "one_film": 31128, "two": 31129,
                     "more": 31130}
# Plan de maratón (kodyfin.marathon): the plan, its button's two labels and its words
MARATHON = os.path.join(PROFILE, "marathon.json")  # kodyfin.marathon.FILENAME
PLAN, PLAN_ON, OTHER_DATE, CHANGE_DATE, CANCEL_PLAN, WHEN_TITLE, REPLACES_PLAN = (31160, 31161, 31164, 31175,
                                                                                31176, 31178, 31179)
MARATHON_TEXT_IDS = {"premiere": 31162, "until": 31163, "per_day": 31165, "minutes": 31166, "hours": 31167,
                     "left": 31168, "one_a_day": 31169, "many_a_day": 31170, "to_go": 31171, "today": 31177,
                     "notice_one": 31172, "notice_many": 31173, "finished": 31174, "decimal": 30010}
MYLIST = os.path.join(PROFILE, "mylist.json")  # kodyfin.mylist.FILENAME: when kodyfin added each title
# kodyfin.filler: the anime's filler and recap episodes by MyAnimeList's flags, kept by service.kodyfin
FILLER = os.path.join(PROFILE, "filler.json")  # filler.FILENAME
FILLER_TEXT_IDS = {"filler": 30750, "recap": 30751, "skipped": 30752, "filler_skipped": 30753, "recap_skipped": 30754,
                   "filler_source": 30755, "recap_source": 30756, "episode": 30757, "episodes": 30758,
                   "episode_ref": 30005}
RATINGS = os.path.join(PROFILE, "ratings.json")  # kodyfin.ratings.FILENAME: what kodyfin rated
# Set on the dev computer only (tools/dev.py dryrun): ratings, Me encanta's favourite, Mi lista's
# heart and Marcar como vista are logged, not sent, as the server is a friend's
DRY_RUN = "kodyfin.dryrun"
LIST_ADD, LIST_REMOVE = 30241, 30242
# An outside card's menu (kodyfin.dismissed): No me interesa and Ya la he visto, and their toasts
NOT_INTERESTED, SEEN_IT, SUGGESTIONS_OUT, SEEN_ON_TRAKT = 30816, 30817, 30818, 30819
DISMISSED = os.path.join(PROFILE, "dismissed.json")  # kodyfin.dismissed.FILENAME
# The rows that show titles of the user's services after the server's (kodyfin.outside.ROWS)
OUTSIDE_ROWS = ("top10", "saga", "because", "recommended", "unwatched")
# Mi lista para todo (kodyfin.elsewhere, kodyfin.providers): the titles from elsewhere it keeps, and where
# each title the server lacks can be watched in Spain on the user's services (Mis servicios; JustWatch's
# data through TMDb). Jellyfin first, always, and a title no one can watch is never shown.
ELSEWHERE = os.path.join(PROFILE, "elsewhere.json")  # kodyfin.elsewhere.FILENAME
WATCH = os.path.join(PROFILE, "watch.json")  # kodyfin.providers.FILENAME
WHERE_TEXT_IDS = {"flatrate": 30800, "free": 30801, "ads": 30802, "rent": 30803, "buy": 30804, "also": 30805,
                  "opens": 30808, "source": 30809}
WATCH_ON, WITH_WHERE, WHERE_HINT, LIST_SAVED, LIST_LEFT = 30810, 30811, 30812, 30814, 30815
# Threads asking TMDb which of a person's titles are on the user's services, each with one connection for its
# share; and the person's series looked at one by one (TMDb finds no series by person on a service), the most
# popular alone
WHERE_AT_ONCE = 4
SERIES_LOOKUPS = 12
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


# kodyfin.people.Texts: what someone is known for, and a role ("como Lucía")
PEOPLE_TEXT_IDS = {"actress": 30080, "actor": 30081, "performer": 30082, "director_female": 30083,
                   "director_male": 30084, "directing": 30085, "writing": 30086, "production": 30087,
                   "creator": 30088, "sound": 30089, "camera": 30090, "editing": 30091, "as_role": 30030,
                   **ROLE_TEXT_IDS}
# The person page's own texts: Todo with its count, Películas, Series, and Reparto for the eyebrow
ALL_COUNT, MOVIES_PILL, SHOWS_PILL, CAST_LABEL = 30120, 30122, 30123, 30124


def people_texts():
    from kodyfin import people
    localised = people.Texts()
    for name, string_id in PEOPLE_TEXT_IDS.items():
        value = string(string_id)
        if value:
            setattr(localised, name, value)
    return localised


def where_texts():
    """kodyfin.providers.Texts: the lines about where to watch a title."""
    from kodyfin import providers
    words = providers.Texts()
    for name, string_id in WHERE_TEXT_IDS.items():
        value = string(string_id)
        if value:
            setattr(words, name, value)
    return words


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

def light_page():
    """Is the page light (Claro)? The mode comes with Kodi's colour theme, and a new one reloads the
    skin, so every list asks again."""
    from kodyfin import palette
    return palette.parse_theme(xbmc.getInfoLabel("Skin.CurrentColourTheme"))[0] == "light"


def dark_logos(api, items):
    """The logos that vanish where they are drawn (present.Logos): too dark for our dark ground, and
    on the page in Claro too light for it. Each logo is measured once, then cached."""
    try:
        with open(LOGO_CACHE, encoding="utf-8") as cached:
            measured = json.load(cached)
    except (OSError, ValueError):
        measured = {}
    from kodyfin import logo
    todo = {ref[1]: ref for ref in map(present.logo_ref, items) if all(ref) and ref[1] not in measured}
    if todo:
        def measure(ref):
            # 80 px tells dark from light as well as 160, with a quarter of the decoding on the TV
            address = api.image_url(ref[0], "Logo", ref[1], maxWidth=80, format="Png")
            try:
                return ref[1], logo.luminance(api.fetch(address)), True
            except jellyfin.JellyfinError:
                return ref[1], None, False  # try again next time
        for tag, value, done in jobs.each(measure, todo.values(), at_once=6):
            if done:
                measured[tag] = value
        os.makedirs(PROFILE, exist_ok=True)
        with open(LOGO_CACHE, "w", encoding="utf-8") as cache:
            json.dump(measured, cache)
    dark = {tag for tag, value in measured.items() if value is not None and value < logo.DARK}
    if not light_page():
        return present.Logos(dark)
    return present.Logos(dark, {tag for tag, value in measured.items() if value is not None and value > logo.LIGHT})


# ----- page cache: the page call keeps what its rows need a moment later ------------------

def remember(name, data):
    os.makedirs(PAGE_CACHE, exist_ok=True)
    with open(os.path.join(PAGE_CACHE, name + ".json"), "w", encoding="utf-8") as cache:
        json.dump(data, cache)


def recall(name, within=None, after=0.0):
    """What a call kept (remember), or None. within: only when written in the last so many seconds
    (a page's rows read what the page fetched a moment ago, never an old visit's); after: only when
    written after this Unix time (kodyfin.marks: a title marked as watched since)."""
    path = os.path.join(PAGE_CACHE, name + ".json")
    try:
        if within is not None or after:
            written = os.path.getmtime(path)
            if written < after or (within is not None and time.time() - written > within):
                return None
        with open(path, encoding="utf-8") as cached:
            return json.load(cached)
    except (OSError, ValueError):
        return None


# A page's rows trust what the page fetched for them this long (season tabs, episodes)
ROW_CACHE_SECONDS = 120


def marked_since(params):
    """The Unix time in a row's w (kodyfin.marks, as refresh_after_change set it), or 0."""
    try:
        return float(params.get("w") or 0)
    except ValueError:
        return 0.0


def keep_for_screensaver(row, items):
    """screensaver.kodyfin shows the titles of Seguir viendo and Novedades from here, as the rows
    last listed them, so it asks the server for nothing but images (Mi lista it reads from its
    page's own cache, Top 10 from top10.json). Only what a slide needs: a few hundred bytes a title."""
    from kodyfin import screensaver
    remember(row, {"items": [screensaver.trim(item) for item in items]})


# ----- filler and recap episodes (kodyfin.filler) -----------------------------------------------

def filler_texts():
    from kodyfin import filler
    words = filler.Texts()
    for name, string_id in FILLER_TEXT_IDS.items():
        value = string(string_id)
        if value:
            setattr(words, name, value)
    return words


def filler_series(api, series_id):
    """The series' entry in the marks file (its marks and runs), or None: no file yet, no anime, another
    user's."""
    if not os.path.exists(FILLER):
        return None
    from kodyfin import filler, stamps
    return filler.load(FILLER, stamps.fingerprint(api)).get(series_id)


def filler_skip_on():
    """Saltar episodios de relleno (Ajustes, Reproducción), off by default."""
    try:
        return ADDON.getSettingBool("filler_skip")
    except TypeError:  # a profile from before the setting
        return False


def past_filler(api, items):
    """Seguir viendo's next episodes and the series page's Seguir con with Saltar episodios de relleno
    on: each one that starts a run of filler or recaps, coming from the episode before it, which the
    viewer saw last, gives way to the first episode after the run (kodyfin.filler.run_from), all of
    them asked for in one request. Returns (the items, {its id: the run skipped})."""
    if not items or not filler_skip_on() or not os.path.exists(FILLER):
        return items, {}
    from kodyfin import filler, stamps
    marks = filler.load(FILLER, stamps.fingerprint(api))
    runs = {}
    for item in items:
        run = filler.run_from(marks.get(item.get("SeriesId")), item.get("Id"))
        if run and not (item.get("UserData") or {}).get("PlaybackPositionTicks"):
            runs[item["Id"]] = run
    if not runs:
        return items, {}
    try:
        found = {item["Id"]: item for item in api.items([run["after"] for run in runs.values()])}
    except jellyfin.JellyfinError as error:  # the row shows the episodes as they come
        log("filler: {}".format(error), xbmc.LOGWARNING)
        return items, {}
    swapped, skipped = [], {}
    for item in items:
        run = runs.get(item.get("Id"))
        after = found.get(run["after"]) if run else None
        if after and after.get("SeriesId") == item.get("SeriesId"):
            after.setdefault("Genres", item.get("Genres"))
            swapped.append(after)
            skipped[after["Id"]] = run
        else:
            swapped.append(item)
    return swapped, skipped


# ----- the series the user watches (kodyfin.following) ----------------------------------------

def following_texts():
    words = following.Texts()
    for name, string_id in FOLLOWING_TEXT_IDS.items():
        value = string(string_id)
        if value:
            setattr(words, name, value)
    return words


def marathon_texts():
    from kodyfin import marathon
    words = marathon.Texts()
    for name, string_id in MARATHON_TEXT_IDS.items():
        value = string(string_id)
        if value:
            setattr(words, name, value)
    words.days = following_texts()
    return words


class Marks(object):
    """What a row's cards say of the series the user watches: Nuevo episodio or Nueva temporada
    (mockup 83) and when the next episode comes (Próximamente, mockups 84 and 85), from the service's
    ledger and what the row already has, with no request."""

    def __init__(self, api):
        from kodyfin import stamps  # not serverindex: no sqlite3 for a row that never opens the index
        self.ledger = following.load(FOLLOWING, stamps.fingerprint(api))
        self.now = stamps.utcnow()
        self.today = datetime.date.today()
        self.words = following_texts() if self.ledger else None
        self.labels = {"episode": string(NEW_EPISODE), "season": string(NEW_SEASON)}

    def kind(self, item, next_up=False):
        """"episode", "season" or "" for a card: a series, or Seguir viendo's next episode (an
        episode started is no longer new)."""
        if not self.ledger:
            return ""
        if item.get("Type") == "Episode":
            if not next_up:
                return ""
            return following.label(self.ledger.get(item.get("SeriesId")), item.get("DateCreated"), self.now,
                                   season=item.get("ParentIndexNumber") or 0)
        if item.get("Type") != "Series":
            return ""
        user = item.get("UserData") or {}
        return following.label(self.ledger.get(item.get("Id")), item.get("DateLastMediaAdded"), self.now,
                               unplayed=user.get("UnplayedItemCount"), played=bool(user.get("Played")))

    def of(self, item, next_up=False):
        """(label text, (Próximamente's line, its episode)) for card_item."""
        kind = self.kind(item, next_up)
        coming = ("", "")
        if self.ledger and item.get("Type") == "Series":
            coming = following.upcoming(self.ledger.get(item.get("Id")), self.today, self.words)
        return self.labels.get(kind, ""), coming


def announce(cards, marks, api):
    """Inicio's notice (mockup 83): one line under the clock naming what arrived in Seguir viendo
    since its series was watched, each episode once (NOTIFIED); else, with Próximamente on, what comes
    today ("Hoy: nuevo episodio de …", kodyfin.upcoming), each title once on its day. The skin shows it
    for a few seconds (Timers.xml puts it away). cards: [(episode id, series title, label kind)] of the
    row."""
    soon = ADDON.getSettingBool("row_upcoming")
    if not marks.ledger and not soon:
        return
    notified = following.load_notified(NOTIFIED)
    found = following.arrivals(cards, set(notified)) if marks.ledger else []
    today = upcoming_today(api, set(notified)) if soon else []
    if found:
        line = following.notice(found, marks.words)
        # What comes today of a series whose episode the notice names now is named with it
        titles = {card[1] for card in found}
        named = [card[0] for card in found] + [key for key, title, _ in today if title in titles]
    elif today:
        from kodyfin import upcoming
        line, named = upcoming.notice(today, upcoming_texts()), [key for key, _, _ in today]
    else:
        return
    following.save_notified(NOTIFIED, notified + named)
    show_notice(line)


def show_notice(line):
    """Inicio's line under the clock (mockup 83), for a few seconds once Inicio is on show."""
    # Not waited for, and no window touched from here: Kodi runs them on its own loop. Quotes keep the
    # commas of a title in the value. Timers.xml puts it away (noticeoff) 8 s after it shows.
    xbmc.executebuiltin("ClearProperty(kodyfin.noticeoff,home)")
    xbmc.executebuiltin('SetProperty(kodyfin.notice,"{}",home)'.format(line.replace('"', "\u201d")
                                                                          .replace("\\", "/")))


# ----- rows -----------------------------------------------------------------------

def card_item(card, menu_text="", marks=None):
    """menu_text: what the item menu needs (menu.describe), so it opens without the server. marks:
    (label, (line, reference)) of a series the user watches (Marks): Nuevo episodio or Nueva
    temporada on the card, and when its next episode comes in the hero, whose plot then keeps two
    lines."""
    label, (coming, reference) = marks or ("", ("", ""))
    item = Item(card.title, offscreen=True)
    item.setArt(card.art)
    item.setProperties({
        "id": card.item_id,
        "chip": card.chip,
        "meta": card.meta,
        "rating": card.rating,
        # Inicio's hero shows three lines, cut with an ellipsis (two under Próximamente's line); the
        # info tag keeps the whole plot
        "plot": fit.clamp(card.plot, *(fit.HERO_SHORT if coming else fit.HERO))[0],
        "new": label, "neww": str(following.label_width(label)) if label else "",
        "upcoming": coming, "upcomingref": reference,
        "remaining": card.remaining,
        "percent": str(card.percent),
        "titlemode": card.title_mode,
        "tone": card.tone,
        "titlesize": card.title_size,
        "postertitle": "true" if card.poster_title else "",
        "is4k": "true" if card.is4k else "",
        "watched": "true" if card.watched else "",
        "kind": card.kind,
        "menu": menu_text,
    })
    tag = item.getVideoInfoTag()
    tag.setTitle(card.title)
    tag.setPlot(card.plot)
    tag.setMediaType({"episode": "episode", "series": "tvshow"}.get(card.kind, "movie"))
    if card.resume_seconds:
        tag.setResumePoint(card.resume_seconds, card.total_seconds)
    item.setProperty("IsPlayable", "false")
    return item


def card_rows(api, row, params):
    localised = texts()
    if row == "continue":
        return continue_row(api, localised)
    if row not in ("latest_movies", "latest_shows", "similar"):
        log("unknown row " + row, xbmc.LOGWARNING)
        return []
    from kodyfin import serverindex
    index = serverindex.open_ready(SERVER_INDEX, api)  # None until the service has built it
    try:
        spare = SPARE if index else 0
        hidden = rows.hidden_ids(cached_views(api)) if index else set()
        if row == "latest_movies":
            novedades = rows.novedades_library(rows.libraries(cached_views(api)))
            items = api.latest(novedades.id, LIMIT + spare) if novedades else []
            items, badged = merge_copies(index, items, LIMIT, hidden=hidden)
        elif row == "latest_shows":
            items, badged = merge_copies(index, latest_shows(api, LIMIT + spare), LIMIT, hidden=hidden)
        else:
            items = without_saga(params["id"], without_disliked(index, api.similar(params["id"], SIMILAR + spare)))
            items, badged = merge_copies(index, items, SIMILAR, page_id=params["id"], hidden=hidden)
    finally:
        if index:
            index.close()
    # Only Novedades feeds the hero, which shows clear logos; posters never do, and measuring
    # a dozen logos is slow on the TV (pure-Python PNG decoding).
    dark = ()
    if row in ("latest_movies", "latest_shows"):
        keep_for_screensaver(row, items)
        dark = dark_logos(api, items)
    # A card 4K through another copy says so, badge and meta line alike
    cards = [present.card(item, localised, api.image_url, dark_logos=dark, is4k=item.get("Id") in badged)
             for item in items]
    marks = Marks(api)
    return [(page_url(c.item_id, "series" if item.get("Type") == "Series" else ""),
             card_item(c, menu.describe(item, localised), marks.of(item)), True)
            for item, c in zip(items, cards)]


def without_saga(item_id, items):
    """Más como esta less the films of the page's saga, which its own row shows right above (as
    kodyfin.saga has kept it: no request here, so a first opening may still show them)."""
    from kodyfin import saga
    page = recall("item-" + item_id)
    if not page or page.get("Type") != "Movie":
        return items
    found = saga.lookup(page, saga.Cache(SAGAS), None, datetime.date.today())
    films = set(found.films) if found else set()
    return [item for item in items if str((item.get("ProviderIds") or {}).get("Tmdb") or "") not in films]


def without_disliked(index, items):
    """Más como esta without the titles rated No me gusta (kodyfin's record of ratings), any copy
    of them, as no row that recommends offers one."""
    from kodyfin import ratings
    disliked = [item_id for item_id, entry in ratings.load(RATINGS).items() if entry.get("r") == ratings.DOWN]
    if not disliked:
        return items
    import sqlite3
    try:
        stored = index.keys(disliked + [item.get("Id") for item in items]) if index else {}
    except sqlite3.Error as error:
        log("server index: {}".format(error), xbmc.LOGWARNING)
        stored = {}
    banned = set(disliked) | {stored[item_id] for item_id in disliked if item_id in stored}
    return [item for item in items if item.get("Id") not in banned and stored.get(item.get("Id")) not in banned]


def continue_row(api, localised):
    """Seguir viendo (spec: Seguir viendo): Kodyfin's cards by Netflix's rules, and with Ajustes' Otros
    servicios en Seguir viendo the cards of the household's other services (resources/lib/servicecards.py),
    one row by the last activity (rows.by_activity). A service's card shows even when the server has its
    title (the user's choice, 1 December 2026: what is in progress there is that service's), unless Kodyfin's
    own cards in the row have it: one card a title. In a row that mixes them each card says where it is:
    Kodyfin's K., or its service's official logo (L17)."""
    hidden = load_hidden()
    plan = PlanRow(api)  # its requests go out with the row's own
    entries, others = continue_entries(api, hidden)
    plan.settle()
    entries = plan.first(one_copy_each(api, entries), hidden)
    keep_for_screensaver("continue", [entry.item for entry in entries])  # Kodyfin's alone: a slide asks the server
    shown, mixed = entries, False
    if others is not None:
        cards = others.kept([entry.item.get("SeriesName") if entry.item.get("Type") == "Episode"
                             else entry.item.get("Name") for entry in entries], hidden)
        if cards:
            shown = plan.lead(rows.by_activity(entries, cards, LIMIT))
            entries = [entry for entry in shown if isinstance(entry, rows.Entry)]
            mixed = len(entries) < len(shown)
    dark = dark_logos(api, [entry.item for entry in entries])
    marks = Marks(api)
    listed, labelled = [], []
    if mixed:
        from resources.lib import servicecards
        strings = servicecards.words(ADDON)
    for entry in shown:
        if not isinstance(entry, rows.Entry):
            listed.append(servicecards.item(entry, others, localised, strings))
            continue
        card = present.card(entry.item, localised, api.image_url, next_up=entry.next_up, dark_logos=dark,
                            in_continue=True)
        kind = marks.kind(entry.item, entry.next_up)
        listed_item = card_item(card, menu.describe(entry.item, localised, in_continue=True),
                                (marks.labels.get(kind, ""), ("", "")))
        listed_item.setProperty("continue", "true")  # the item menu offers Quitar de Seguir viendo
        if mixed:  # where it is, among the services' cards: Kodyfin's K. (SourceMark); what dates it, in ms
            listed_item.setProperties({"source": "kodyfin", "marked": "true",
                                       "activity": str(rows.epoch_ms(entry.when))})
        listed.append((url(action="play", id=card.item_id, ticks=card.resume_ticks), listed_item, False))
        labelled.append((card.item_id, card.title, kind))
    if not plan.announce():  # the arrivals wait for the row's next listing then
        announce(labelled, marks, api)
    return listed


class PlanRow(object):
    """Plan de maratón in Seguir viendo (kodyfin.marathon): while a plan runs, its series comes first (its
    card asked for when the row lacks it) and Inicio's notice says the day's share once a day, or that the
    plan is done. Its two requests go out with the row's own, only while a plan runs."""

    def __init__(self, api):
        from kodyfin import marathon
        self.plan, self.line = marathon.load(MARATHON), ""
        self.series = self.plan["series"] if self.plan else None
        if self.plan:
            self.episodes = jobs.Job(api.plan_episodes, self.series, self.plan["start"])
            self.next = jobs.Job(api.next_episode, self.series)

    def settle(self):
        """Where the plan stands, once the server answers: a plan done or past its day ends (done in time,
        the notice says so); else the day's share, once a day."""
        if not self.plan:
            return
        from kodyfin import marathon
        try:
            episodes = self.episodes.result()
        except jellyfin.JellyfinError as error:  # the row still leads with it; the notice waits
            log("Plan de maratón: {}".format(error), xbmc.LOGWARNING)
            return
        today = datetime.date.today()
        state = marathon.progress(self.plan, episodes, today)
        title = self.plan.get("title") or ""
        if not episodes or marathon.over(state):  # no episodes: the one it began at is gone from the server
            marathon.clear(MARATHON)
            forget_kept([self.series])
            if episodes and marathon.finished(state):
                self.line = marathon_texts().finished.format(title=title)
            self.plan = None
            return
        if marathon.notice_due(self.plan, today):
            self.line = marathon.notice(state, title, marathon_texts())
            self.plan["noticed"] = today.isoformat()
            try:
                marathon.save(MARATHON, self.plan)
            except OSError as error:
                log("Plan de maratón: {}".format(error), xbmc.LOGWARNING)

    def _series_of(self, entry):
        item = entry.item if isinstance(entry, rows.Entry) else {}
        return item.get("SeriesId") if item.get("Type") == "Episode" else None

    def first(self, entries, hidden):
        """Kodyfin's cards with the plan's series first: its own card where the row has one, else its
        episode in progress or next (unless taken out of the row)."""
        if not self.plan:
            return entries
        from kodyfin import marathon
        entries, found = marathon.lead(entries, self.series, self._series_of)
        if found:
            return entries
        try:
            item = self.next.result()
        except jellyfin.JellyfinError as error:
            log("Plan de maratón: {}".format(error), xbmc.LOGWARNING)
            return entries
        if not item or item.get("SeriesId") != self.series:
            return entries
        key, marker = rows.hide_key(item)
        if hidden.get(key) == marker:
            return entries
        item.setdefault("Genres", [])
        started = ((item.get("UserData") or {}).get("PlaybackPositionTicks") or 0) > 0
        # Dated now: among the other services' cards (rows.by_activity) an undated card would come last
        now = rows.moment(datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S"))
        return ([rows.Entry(item, not started, now)] + entries)[:LIMIT]

    def lead(self, shown):
        """The row with the other services' cards: the plan's series first all the same."""
        if not self.plan:
            return shown
        from kodyfin import marathon
        return marathon.lead(shown, self.series, self._series_of)[0]

    def announce(self):
        """Inicio's notice of the plan, if it has one today: whether it said something."""
        if self.line:
            show_notice(self.line)
        return bool(self.line)


def continue_entries(api, hidden):
    """(entries, others): Seguir viendo's cards, the most recent activity first (rows.continue_watching):
    what is in progress, the next episode of each series, and the episodes watched last, which date the next
    ones, asked for together. Titles untouched for a year are let go, and those taken out of the row (hidden:
    load_hidden). others: the other services' cards that could show (servicecards.Found, or None), read from
    files while the server answers."""
    since = (datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(days=rows.CUTOFF_DAYS)).strftime(
        "%Y-%m-%dT%H:%M:%SZ")
    resume, next_up = jobs.Job(api.resume, LIMIT), jobs.Job(api.next_up, LIMIT, since)
    played = jobs.Job(api.played, "Episode", 0, rows.PLAYED_WINDOW)  # the slowest: the others meanwhile
    try:
        from resources.lib import servicecards
        others = servicecards.found(ADDON, PROFILE)
    except Exception as error:  # the companion's file must never keep Kodyfin's own cards from showing
        log("Seguir viendo: the other services: {!r}".format(error), xbmc.LOGWARNING)
        others = None
    return continue_after(api, hidden, since, resume, next_up, played), others


def continue_after(api, hidden, since, resume, next_up, played):
    """continue_entries' Kodyfin cards, once the server answers."""
    in_progress, upcoming = resume.result(), next_up.result()
    # Saltar episodios de relleno: a next episode that starts a run of filler gives way to the one after
    upcoming, _ = past_filler(api, upcoming)
    # Episodes carry no genres; their series do, fetched together in one call
    episodes = [item for item in in_progress + upcoming if item.get("Type") == "Episode" and item.get("SeriesId")
                and not item.get("Genres")]
    genres = jobs.Job(api.genres_of, [item["SeriesId"] for item in episodes])
    credits = credit_marks(in_progress)
    try:
        latest = played.result()
    except jellyfin.JellyfinError as error:  # the row still shows, in the server's orders
        log("Seguir viendo: {}".format(error), xbmc.LOGWARNING)
        latest = []
    try:
        found = genres.result()
    except jellyfin.JellyfinError as error:
        log("Seguir viendo: {}".format(error), xbmc.LOGWARNING)
        found = {}
    for item in episodes:
        item["Genres"] = found.get(item["SeriesId"], [])
    return rows.continue_watching(in_progress, upcoming, LIMIT, hidden=hidden, played=latest, credits=credits,
                                  since=rows.moment(since))


def credit_marks(items):
    """{item id: second its credits start} for the titles in progress already watched (a rewatch, or
    a stop in the credits after the service marked them), from the segment marks the service keeps
    (kodyfin.segmentcache): Seguir viendo tells one from the other so. Read only when one is there."""
    watched = [item for item in items if (item.get("UserData") or {}).get("Played")
               and (item.get("UserData") or {}).get("PlaybackPositionTicks")]
    if not watched:
        return {}
    from kodyfin import segmentcache
    cache = segmentcache.Cache(os.path.join(PROFILE, segmentcache.FILENAME))
    found = {}
    for item in watched:
        start = segmentcache.credits_start(cache, item)
        if start:
            found[item["Id"]] = start
    return found


def one_copy_each(api, entries):
    """Seguir viendo: a film started in two libraries' copies shows once, its latest play."""
    from kodyfin import serverindex
    films = [entry.item.get("Id") for entry in entries if entry.item.get("Type") == "Movie"]
    index = serverindex.open_ready(SERVER_INDEX, api) if len(films) > 1 else None
    if not index:
        return entries
    try:
        keys = index.keys(films)
    except Exception as error:  # sqlite3.Error
        log("server index: {}".format(error), xbmc.LOGWARNING)
        return entries
    finally:
        index.close()
    seen, kept = set(), []
    for entry in entries:  # latest first
        key = keys.get(entry.item.get("Id")) if entry.item.get("Type") == "Movie" else None
        if key and key in seen:
            continue
        seen.add(key)
        kept.append(entry)
    return kept


def copy_group(api, item_id):
    """(ids, {id: library name}): every copy of a film or series in the server index, the
    default one first; ([], {}) for one copy or without a whole index."""
    from kodyfin import serverindex
    index = serverindex.open_ready(SERVER_INDEX, api)
    if not index:
        return [], {}
    try:
        members = index.members(item_id)
    except Exception as error:  # sqlite3.Error; a broken index must not break the page
        log("server index: {}".format(error), xbmc.LOGWARNING)
        return [], {}
    finally:
        index.close()
    views = cached_views(api)
    hidden = rows.hidden_ids(views)
    visible = [member for member in members if member.library not in hidden]
    # Nothing better than what was opened (one copy, or only hidden others): the page plays it.
    # A hidden copy opened (from Más como esta, say) with another elsewhere: that one plays.
    if not visible or (len(visible) == 1 and visible[0].id == item_id):
        return [], {}
    names = {library.id: library.name for library in rows.libraries(views)}
    return [member.id for member in visible], {member.id: names.get(member.library, "") for member in visible}


def in_group_order(items, ids):
    order = {item_id: n for n, item_id in enumerate(ids)}
    return sorted(items, key=lambda item: order.get(item.get("Id"), len(order)))


def latest_shows(api, limit):
    """Novedades en series: the series with the newest episodes in the series libraries it takes
    (rows.latest_shows_libraries), asked for together and mixed, newest episode first."""
    sort_by, sort_order = rows.sort_params("added", "shows")
    asked = [jobs.Job(api.library_items, library.id, rows.ITEM_TYPES["shows"], 0, limit, sort_by, sort_order,
                      jellyfin.FIELDS)
             for library in rows.latest_shows_libraries(rows.libraries(cached_views(api)))]
    return rows.newest_first([item for job in asked for item in job.result()[0]])


def merge_copies(index, items, limit, page_id=None, hidden=()):
    """One card per film or series however many libraries hold it, where its first copy
    stood, with the 4K badge when any copy is 4K. page_id: the page whose Más como esta
    this is, whose own copies stay out. Without a whole server index the row stays as the
    server sent it. Returns (items, ids of the cards to badge)."""
    import sqlite3

    from kodyfin import duplicates
    if not index:
        return items[:limit], set()
    try:
        stored = index.keys([item.get("Id") for item in items] + [page_id])

        def key(item):
            return stored.get(item.get("Id")) or duplicates.group_key(item)
        skip = set()
        if page_id:
            skip.add(stored.get(page_id) or duplicates.group_key(recall("item-" + page_id) or {"Id": page_id}))
        # A film only in a hidden library (rows.HIDDEN_LIBRARIES) gets no card
        if hidden:
            known = {key(item) for item in items if item.get("Id") in stored}
            hidden_only = known - index.visible_groups(known, hidden)
            items = [item for item in items if key(item) not in hidden_only]
        kept = duplicates.drop_duplicates(items, key, index.groups_4k({key(item) for item in items}), skip)
    except sqlite3.Error as error:
        log("server index: {}".format(error), xbmc.LOGWARNING)
        return items[:limit], set()
    kept = kept[:limit]
    return [item for item, _ in kept], {item["Id"] for item, flag in kept if flag}


# ----- Inicio's daily rows (made by service.kodyfin) ---------------------------------------

def upcoming_texts():
    from kodyfin import upcoming
    words = upcoming.Texts()
    for name, string_id in UPCOMING_TEXT_IDS.items():
        value = string(string_id)
        if value:
            setattr(words, name, value)
    return words


def upcoming_entries(api, made=None):
    """Próximamente's cards as the service made them (kodyfin.upcoming; made: as read already), from today
    on, less those of a service switched off since or put aside since: with no request."""
    from kodyfin import stamps, upcoming
    made = upcoming.read(UPCOMING, stamps.fingerprint(api)) if made is None else made
    if not made.get("titles"):
        return []
    from kodyfin import dismissed, providers
    return upcoming.kept(made, datetime.date.today(), providers.parse_choices(ADDON.getSetting("services")),
                         ADDON.getSettingBool("rent_buy"), upcoming.not_for_me(dismissed.load(DISMISSED)))


def upcoming_today(api, named):
    """Today's cards of Próximamente no notice named yet: [(notice key, title, kind)]. Seguir viendo asks on
    every listing: the file alone unless something comes today."""
    from kodyfin import stamps, upcoming
    made, today = upcoming.read(UPCOMING, stamps.fingerprint(api)), datetime.date.today()
    if not upcoming.due(made.get("titles") or [], today, named):
        return []
    return upcoming.due(upcoming_entries(api, made), today, named)


def upcoming_row(api):
    """Próximamente (kodyfin.upcoming): the next episodes of the series the household follows and the
    coming releases of Mi lista's films, Jellyfin first, each with its day on its chip (HOY, MAÑANA,
    VIERNES, 12 DIC) and where it will be: Kodyfin's K. for a series the server has (its card opens its
    page; Inicio's hero says when it airs, as the series page does), else its service's official logo
    (OK opens its dialog; the hero says when it comes after the logo, with JustWatch's credit). The
    server's cards in one request; no other."""
    from kodyfin import upcoming
    entries = upcoming_entries(api)[:LIMIT]
    if not entries:
        return []
    ids = [found["id"] for found in entries if found.get("id")]
    items = {item["Id"]: item for item in api.items(ids)} if ids else {}
    localised, words, said = texts(), upcoming_texts(), following_texts()
    today = datetime.date.today()
    dark = dark_logos(api, list(items.values()))
    listed = []
    for found in entries:
        chip = upcoming.chip(found["date"], today, words)
        coming = upcoming.line(found, today, words, said)
        if found.get("id"):
            item = items.get(found["id"])
            if not item:  # gone from the server since the service made the row
                continue
            card = present.card(item, localised, api.image_url, dark_logos=dark)
            entry = card_item(card, menu.describe(item, localised), ("", coming))
            # Its day where a poster's chips go, Kodyfin's K. where Mi lista puts it; never the watched
            # mark, as what comes is not seen
            entry.setProperties({"tag": chip, "tagw": str(tag_width(chip)) if chip else "", "source": "kodyfin",
                                 "watched": ""})
            listed.append((card_url(card), entry, True))
            continue
        address, entry, folder = outside_item(found, localised)
        entry.setProperties({"tag": chip, "tagw": str(tag_width(chip)) if chip else "",
                             # When it comes, after its service's logo: the day before the place
                             "where": coming[0] or entry.getProperty("where"),
                             "whereref": "" if found.get("noted") else where_texts().source})
        listed.append((address, entry, folder))
    return listed


def daily_rows(api):
    """What the service made today for this server and user (kodyfin.discovery), or None."""
    from kodyfin import discovery, stamps
    return discovery.read(DAILY_ROWS, stamps.fingerprint(api))


def daily_row(api, row):
    """A poster row of the daily rows: its cards in one request, in the service's order, less
    those watched since it made them. Top 10 ranks its cards; the first card of Porque viste
    carries the row's title, which names the film it follows. Inicio's carousel (pick) shows CAROUSEL
    of today's picks, one at a time (CarouselIncludes.xml)."""
    from kodyfin import discovery
    made = daily_rows(api) or {}
    ids = (made.get("rows") or {}).get(row) or []
    if not ids:  # never a row of the user's services alone
        return []
    top = row == "top10"
    items = discovery.still_unwatched(discovery.in_order(api.items(ids), ids), finished_only=top)
    limit = discovery.TOP if top else CAROUSEL if row == "pick" else LIMIT
    # The titles of the user's services, after the server's: Jellyfin first, a third of the row at most
    others = outside_entries(made, row) if row in OUTSIDE_ROWS else []
    if others:
        from kodyfin import outside
        server_count, outside_count = outside.share(len(items), len(others), limit, ranked=top)
        items, others = items[:server_count], others[:outside_count]
    else:
        items = items[:limit]
    if top:  # Buscar shows them while nothing is typed, without asking the server (service.kodyfin)
        remember("top10", {"items": items, "4k": [i["Id"] for i in items if i.get("Id") in (made.get("4k") or ())]})
    localised = texts()
    dark = dark_logos(api, items)  # the service measured them already, as a rule
    badged = set(made.get("4k") or ())
    title = (made.get("because") or {}).get("title")
    marks = Marks(api)
    picked = ai_picks(api) if row == "pick" else None
    listed = []
    for position, item in enumerate(items):
        card = present.card(item, localised, api.image_url, dark_logos=dark, is4k=item.get("Id") in badged)
        entry = card_item(card, menu.describe(item, localised), marks.of(item))
        if top:
            entry.setProperty("rank", str(position + 1))
        if row == "because" and position == 0 and title:
            entry.setProperty("rowtitle", string(BECAUSE).format(title=title))
        if row == "pick":  # Gemini's reason, on the carousel (its line is the hero's, meta)
            entry.setProperty("reason", reason_text(ai_reason(picked, item.get("Id")), PICK_REASON_BOX))
            # Its plot in two lines (board L27), the apps row under it
            entry.setProperty("plot", fit.clamp(card.plot, *fit.CAROUSEL)[0])
        listed.append((card_url(card), entry, True))
    for position, found in enumerate(others):
        listed.append(outside_item(found, localised, len(items) + position + 1 if top else None))
    return listed


def outside_entries(made, row):
    """A row's titles of the user's services as the service kept them (kodyfin.outside), less those whose
    service is no longer theirs and those put aside since (kodyfin.outside.kept): with no request, and
    without reading the plugin's cache of where to watch."""
    entries = (made.get("outside") or {}).get(row) or []
    if not entries:
        return []
    from kodyfin import dismissed, outside, providers
    return outside.kept(entries, providers.parse_choices(ADDON.getSetting("services")), made.get("outside_services") or [],
                        ADDON.getSettingBool("rent_buy"), dismissed.keys(DISMISSED))


def outside_item(found, localised, rank=None):
    """A card of a recommendation row for a title of the user's services (kodyfin.outside): TMDb's poster
    with its service's official logo where the watched mark goes (SourceMark), and for Inicio's hero TMDb's
    backdrop, its meta line and rating as the server's cards say them, and above the plot where to watch it
    after the logo, with JustWatch's credit (Home.xml's where line, which takes the plot's first line). Its
    id is its key ("Movie:603"), which the row notes (kodyfin.shown), so putting it aside reloads the rows
    that show it. OK and the item menu open its dialog (action=missing). rank: its place in Top 10."""
    from kodyfin import elsewhere, outside, providers, tmdb
    key, title = outside.key_of(found), found.get("title") or ""
    item = Item(title, offscreen=True)
    art = {}
    if found.get("poster"):
        art["poster"] = tmdb.image_url(found["poster"], POSTER_SIZE)
    if found.get("backdrop"):
        art["fanart"] = tmdb.image_url(found["backdrop"], BACKDROP_SIZE)
    item.setArt(art)
    service = providers.service(found.get("service") or "")
    words = where_texts()
    where = providers.line(providers.Offer(found.get("offer") or "flatrate", 0, service.name, ""), words) if service else ""
    item.setProperties({
        "id": key, "kind": "elsewhere", "type": found["kind"], "tmdb": found["tmdb"],
        "year": str(found.get("year") or ""), "posterpath": found.get("poster") or "",
        "postertitle": "" if found.get("poster") else "true", "tone": present.tone({"Id": key}),
        "titlesize": present.title_size(title), "titlemode": "text",
        "source": "service", "logo": providers.mark_url(found.get("logo") or "", MARKS),
        "meta": elsewhere.meta(found, found, localised), "rating": elsewhere.rating(found, localised),
        "plot": fit.clamp(found.get("overview") or "", *fit.HERO_SHORT)[0],
        "where": where, "whereref": words.source if where else "", "rank": str(rank) if rank else ""})
    tag = item.getVideoInfoTag()
    tag.setTitle(title)
    tag.setPlot(found.get("overview") or "")
    tag.setMediaType("tvshow" if found["kind"] == "Series" else "movie")
    item.setProperty("IsPlayable", "false")
    address = url(action="missing", kind=found["kind"], tmdb=found["tmdb"], title=title, year=found.get("year") or "",
                  poster=found.get("poster") or "")
    return address, item, False


def ai_picks(api):
    """What the AI's daily pass made today for this server and user (kodyfin.ai), or None."""
    from kodyfin import ai, stamps
    return ai.read(AI_PICKS, stamps.fingerprint(api))


def ai_reason(picked, item_id):
    from kodyfin import ai
    return ai.reason_for(picked, item_id)


def reason_text(reason, box):
    """A reason cut to its box's lines with an ellipsis, where Kodi would cut it mid-word."""
    font, size, width, lines = box
    return fit.clamp(reason, font, size, width, lines)[0] if reason else ""


def chosen_row(api):
    """Elegidas para ti (mockup 100): the titles Gemini chose today, in its order, in one request, less
    those watched or begun since; each carries its reason under its poster. Empty without an answer
    (no key, the switch off, no quota): the row folds away."""
    from kodyfin import ai, discovery
    picked = ai_picks(api)
    picks = ai.chosen(picked)
    if not picks:
        return []
    ids = [item_id for item_id, _ in picks]
    reasons = dict(picks)
    items = discovery.still_unwatched(discovery.in_order(api.items(ids), ids))[:LIMIT]
    localised = texts()
    dark = dark_logos(api, items)
    badged = set((picked.get("input") or {}).get("4k") or ())
    marks = Marks(api)
    listed = []
    for item in items:
        card = present.card(item, localised, api.image_url, dark_logos=dark, is4k=item.get("Id") in badged)
        entry = card_item(card, menu.describe(item, localised), marks.of(item))
        entry.setProperty("reason", reason_text(reasons.get(item.get("Id")), REASON_BOX))
        listed.append((card_url(card), entry, True))
    return listed


def theme_row(api, params):
    """A themed row (mockup 119): the n-th of the rows Gemini named today, or the last good day's while
    today's answer is missing (kodyfin.themes), its posters in one request in Gemini's order, less
    those watched or begun since; one whose name says its titles are short keeps those that run short.
    Its first card carries the row's title (rowtitle), the theme's name. No reasons under the posters.
    Empty without one (no key, the switch off, nothing good lately): the row folds away."""
    from kodyfin import discovery, themes
    try:
        n = int(params.get("n") or 0)
    except ValueError:
        return []
    made = ai_picks(api)
    rows_ = themes.shown(made)
    if not 1 <= n <= len(rows_):
        return []
    theme = rows_[n - 1]
    # The titles of the user's services (kodyfin.outside) are their type and TMDb id, with their card in the
    # theme; the server's are copies' ids
    cards = theme.get("cards") or {}
    ids = [item_id for item_id in theme["ids"] if item_id not in cards]
    items = discovery.still_unwatched(themes.listed(theme, discovery.in_order(api.items(ids), ids) if ids else []))
    others = []
    if cards and items:
        from kodyfin import dismissed, outside, providers
        others = outside.kept([cards[item_id] for item_id in theme["ids"] if item_id in cards],
                              providers.parse_choices(ADDON.getSetting("services")),
                              (daily_rows(api) or {}).get("outside_services") or [], ADDON.getSettingBool("rent_buy"),
                              dismissed.keys(DISMISSED))
        server_count, outside_count = outside.share(len(items), len(others), LIMIT)
        items, others = items[:server_count], others[:outside_count]
    else:
        items = items[:LIMIT]
    localised = texts()
    dark = dark_logos(api, items)
    badged = set(theme.get("4k") or ())
    marks = Marks(api)
    listed = []
    for position, item in enumerate(items):
        card = present.card(item, localised, api.image_url, dark_logos=dark, is4k=item.get("Id") in badged)
        entry = card_item(card, menu.describe(item, localised), marks.of(item))
        if position == 0:
            entry.setProperty("rowtitle", theme["name"])
        listed.append((card_url(card), entry, True))
    for found in others:
        listed.append(outside_item(found, localised))
    return listed


def latest_text(titles, localised):
    """(text, lines) for the hero's "Lo último: …" of a library or genre tile: its newest three,
    as many as fit in two lines of the plot's box (fit.LATEST), the last one cut with an ellipsis
    should it still go on. lines is "2" when the text takes the second line: the hint then goes
    one line lower (Home.xml)."""
    font, size, width = fit.LATEST
    text = present.latest_text(titles, localised, lambda candidate: fit.fits(candidate, font, size, width, 2))
    text = fit.clamp(text, font, size, width, 2)[0]
    return text, "" if fit.fits(text, font, size, width, 1) else "2"


def genre_row(api):
    """Explorar por género: a tile per genre, its backdrop from a well-rated film of it. Its
    property path opens the genre's grid; the hero names its newest films (plot). No request
    goes to the server."""
    localised = texts()
    listed = []
    for tile in (daily_rows(api) or {}).get("genres") or []:
        name, count = tile["name"], tile.get("count") or 0
        path = url(page="genre", name=name, kind="movies")
        plot, lines = latest_text(tile.get("latest") or [], localised)
        entry = Item(name, offscreen=True)
        if tile.get("id") and tile.get("backdrop"):
            landscape = api.image_url(tile["id"], "Backdrop", tile["backdrop"], index=0, **present.LANDSCAPE)
            entry.setArt({"landscape": landscape, "thumb": landscape,
                          "fanart": api.image_url(tile["id"], "Backdrop", tile["backdrop"], index=0,
                                                  **present.BACKDROP)})
        entry.setProperties({"kind": "genre", "name": name, "path": path,
                             "tone": tile.get("tone") or present.tone({"Id": "genre:" + name}),
                             "titlesize": present.title_size(name), "count": present.count_text(count, localised),
                             "meta": present.library_meta("movies", count, localised),
                             "plot": plot, "plotlines": lines})
        listed.append((path, entry, True))
    return listed


SAGAS = os.path.join(PROFILE, "sagas.json")  # kodyfin.saga.FILENAME: TMDb's collections, kept
SAGA_TITLE, SAGA_PLAIN = 30480, 30481


def saga_row(api, params):
    """La saga (mockup 87): every film of the page's film's TMDb collection that the server has, in
    release order, the film on show in its place (property here), watched marks on. The first item
    carries the row's title and count (rowtitle, rowcount). TMDb is asked only for what the plugin
    has not kept (kodyfin.saga), in this row's own call, so the page never waits for it. No row
    without a TMDb key or a whole server index, or when the server has one film of the saga only."""
    import sqlite3

    from kodyfin import discovery, saga, serverindex
    from kodyfin import tmdb as tmdb_api
    item = recall("item-" + params["id"]) or api.item(params["id"])
    if item.get("Type") != "Movie":
        return []
    cache = saga.Cache(SAGAS)
    key = ADDON.getSetting("tmdb_key").strip()
    try:
        found = saga.lookup(item, cache, (lambda: tmdb_api.Client(key, timeout=saga.TIMEOUT)) if key else None,
                            datetime.date.today())
    except tmdb_api.TmdbError as error:
        log("saga: {}".format(error), xbmc.LOGWARNING)
        found = None
    try:
        cache.save()
    except OSError as error:
        log("saga: {}".format(error), xbmc.LOGWARNING)
    if not found:
        return []
    index = serverindex.open_ready(SERVER_INDEX, api)
    if not index:
        return []
    try:
        titles = index.tmdb_titles([("Movie", film) for film in found.films], rows.hidden_ids(cached_views(api)))
    except sqlite3.Error as error:
        log("server index: {}".format(error), xbmc.LOGWARNING)
        return []
    finally:
        index.close()
    shown = [(film, titles[("Movie", film.lower())]) for film in found.films if ("Movie", film.lower()) in titles]
    if len(shown) < saga.MINIMUM:
        return []
    ids = [copy.id for _, copy in shown]
    items = discovery.in_order(api.items(ids, fields=jellyfin.LIGHT_FIELDS), ids)
    badged = {copy.id for _, copy in shown if copy.is4k}
    own = {copy.id for film, copy in shown if film == str((item.get("ProviderIds") or {}).get("Tmdb") or "")}
    localised = texts()
    listed = []
    for position, entry_item in enumerate(items):
        card = present.card(entry_item, localised, api.image_url, is4k=entry_item.get("Id") in badged)
        entry = card_item(card, menu.describe(entry_item, localised))
        if entry_item.get("Id") in own or entry_item.get("Id") == item.get("Id"):
            entry.setProperty("here", "true")  # the film on show: OK goes back to its buttons
        if position == 0:
            entry.setProperty("rowtitle", string(SAGA_TITLE).format(name=found.name) if found.name
                              else string(SAGA_PLAIN))
            entry.setProperty("rowcount", str(len(items)))
        listed.append((card_url(card), entry, True))
    return listed


def cast_row(api, params):
    """Reparto: each person opens their page (MyVideoNav.xml adds a unique t). Their TMDb ids
    come from the server in one request; one the server lacks is looked for on TMDb by name
    when the page opens, among those credited with this title (match)."""
    from kodyfin import duplicates, people
    item = recall("item-" + params["id"]) or api.item(params["id"])
    cast = pages.cast(item, texts(), api.image_url)
    try:
        ids = api.provider_ids([person.id for person in cast if person.id])
    except jellyfin.JellyfinError as error:
        log(str(error), xbmc.LOGWARNING)
        ids = {}
    title, year = present.clean_title(item.get("Name"), item.get("ProductionYear"))
    eyebrow = people.eyebrow(string(CAST_LABEL), title, year)
    title_tmdb = duplicates.provider_id(item, "Tmdb")
    listed = []
    for index, person in enumerate(cast):
        tmdb_id = duplicates.provider_id({"ProviderIds": ids.get(person.id)}, "Tmdb")
        shown = person.name
        if tmdb_id and not people.drawn(shown):
            # A name the fonts cannot draw (kanji): another of the person's, from their page's copy of
            # TMDb's answer when one was kept (no request here; people.display_name)
            kept = kept_person(tmdb_id)
            if kept:
                shown = people.display_name(kept, shown)
        entry = Item(shown, person.role, offscreen=True)
        if person.photo:
            entry.setArt({"thumb": person.photo, "icon": person.photo})
        # index: the person page brings Back to this place in the row (ci)
        entry.setProperties({"id": person.id, "kind": "person", "tone": person.tone, "index": str(index),
                             "initials": pages.initials(shown) if shown != person.name else person.initials})
        link = {"page": "person"}
        if tmdb_id:
            link["tmdb"] = tmdb_id
        link.update({"name": person.name, "from": eyebrow})
        if not tmdb_id and title_tmdb:
            link["match"] = "{}:{}".format(item.get("Type"), title_tmdb)
        if person.id:
            link["person"] = person.id
        listed.append((url(**link), entry, False))
    return listed


# ----- the person page (mockup 06) ----------------------------------------------------------

PEOPLE_CACHE = os.path.join(PROFILE, "people")  # TMDb's answer per person (people.trim), kept a week
PERSON_TTL = 7 * 24 * 3600
TRAILERS = os.path.join(PROFILE, "trailers.json")  # TMDb's trailer per title the server lacks, a week
TRAILER_TTL = 7 * 24 * 3600
# TMDb's sizes for the 200x300 photo and the 240x360 posters: its smallest that cover them (its
# profiles come at w45, w185 and h632, its posters at w92 to w780); the server's: people.PHOTO
PHOTO_SIZE, POSTER_SIZE = "h632", "w342"
# A title from elsewhere in Mi lista's hero (1400x820): TMDb's backdrops come at w300, w780 and w1280
BACKDROP_SIZE = "w1280"
# What a server poster's card needs: art, the 4K badge (size) and the item menu's facts
PERSON_FIELDS = "ProviderIds,Width,Height,RemoteTrailers,MediaSourceCount"
# A poster's chip (SERIE) is a label on a pill of one of these widths (PersonIncludes.xml):
# JetBrains Mono SemiBold 15 is 9 px a character, with 8 px each side
TAG_WIDTHS = (64, 80, 96, 112, 128, 144)


def tmdb_client():
    """A TMDb client with the user's key (the setup wizard asks for it), or None without one."""
    from kodyfin import tmdb
    key = ADDON.getSetting("tmdb_key").strip()
    return tmdb.Client(key) if key else None


def tag_width(text):
    needed = 9 * len(text) + 16
    return next((width for width in TAG_WIDTHS if width >= needed), TAG_WIDTHS[-1])


def kept_person(tmdb_id):
    """The copy of TMDb's answer for a person cached_person kept, while under a week old, or None. A
    name the fonts cannot draw kept with no other names (a copy from before they were kept) is none."""
    from kodyfin import people
    try:
        path = os.path.join(PEOPLE_CACHE, "{}.json".format(int(tmdb_id)))  # an id, never a path
        if 0 <= time.time() - os.path.getmtime(path) < PERSON_TTL:
            with open(path, encoding="utf-8") as cached:
                data = json.load(cached)
            if isinstance(data, dict) and (people.drawn(data.get("name") or "") or "also_known_as" in data):
                return data
    except (OSError, ValueError):
        pass
    return None


def cached_person(client, tmdb_id):
    """TMDb's answer for a person, trimmed (people.trim), from the profile when under a week old."""
    from kodyfin import people
    data = kept_person(tmdb_id)
    if data is not None:
        return data
    path = os.path.join(PEOPLE_CACHE, "{}.json".format(int(tmdb_id)))  # an id, never a path
    data = people.trim(client.person(tmdb_id))
    os.makedirs(PEOPLE_CACHE, exist_ok=True)
    with open(path, "w", encoding="utf-8") as cache:
        json.dump(data, cache, ensure_ascii=False)
    return data


def find_person(params):
    """(TMDb's answer for the person, trimmed, or None; their TMDb id or "").

    Without an id (a Reparto person the server has no TMDb id for), TMDb's first people of
    that name are tried, and the first credited with the page's title (match) is the one.
    """
    from kodyfin import people, tmdb
    tmdb_id = params.get("tmdb", "")
    client = tmdb_client()
    if client is None:
        log("person page: no TMDb key in the settings", xbmc.LOGWARNING)
        return None, tmdb_id
    try:
        if tmdb_id:
            return cached_person(client, tmdb_id), tmdb_id
        kind, _, title_id = params.get("match", "").partition(":")
        if params.get("name") and title_id:
            for candidate in client.search_people(params["name"])[:3]:
                data = cached_person(client, candidate["id"])
                if people.has_credit(data, kind, title_id):
                    return data, candidate["id"]
    except (tmdb.TmdbError, ValueError) as error:
        log("person page: {}".format(error), xbmc.LOGWARNING)
    finally:
        client.close()
    return None, tmdb_id


def server_person(api, params):
    """The person as the server knows them (its id and photo): from Reparto's id, else by name."""
    if params.get("name"):
        try:
            return api.person(params["name"]) or {}
        except jellyfin.JellyfinError as error:
            log(str(error), xbmc.LOGWARNING)
    return {"Id": params["person"]} if params.get("person") else {}


def person_titles(api, params):
    """The server's own list of the person's films and series: slow, so only while there is no
    whole server index, or no TMDb answer."""
    person_id = params.get("person") or server_person(api, params).get("Id")
    return api.person_titles(person_id) if person_id else []


def server_titles(api, titles, params):
    """{(type, TMDb id): serverindex.Found} of the person's titles the server has, from the
    server index, else (while the service builds it) from the server's list of their titles."""
    import sqlite3
    from kodyfin import duplicates, serverindex
    index = serverindex.open_ready(SERVER_INDEX, api)
    if index:
        try:
            return index.tmdb_titles([(title.kind, title.tmdb) for title in titles],
                                     rows.hidden_ids(cached_views(api)))
        except sqlite3.Error as error:
            log("server index: {}".format(error), xbmc.LOGWARNING)
            return {}
        finally:
            index.close()
    found = {}
    for item in person_titles(api, params):
        key = (item.get("Type"), duplicates.provider_id(item, "Tmdb"))
        if all(key) and key not in found:
            found[key] = serverindex.Found(item["Id"], present.quality(item).startswith("4K"))
    return found


def server_only(api, params):
    """Without TMDb (no key, no answer, no namesake credited with the title): the person's titles
    on the server, all in the first row, newest first. (titles, found) as person_page uses them."""
    from kodyfin import duplicates, people, serverindex
    titles, found = [], {}
    for item in person_titles(api, params):
        kind, key = item.get("Type"), duplicates.group_key(item)
        if kind not in ("Movie", "Series") or (kind, key) in found:
            continue
        name, year = present.clean_title(item.get("Name"), item.get("ProductionYear"))
        titles.append(people.Credit(kind, key, name, year, (item.get("PremiereDate") or "")[:10], "", 0, (), ()))
        found[(kind, key)] = serverindex.Found(item["Id"], present.quality(item).startswith("4K"))
    titles.sort(key=lambda title: (title.year or 0, title.title), reverse=True)
    return titles, found


def person_page(handle, api, params):
    """The person page (mockup 06): photo, name, meta line and bio from TMDb, the filter pills with their
    counts, and two rows (?row=person): En Kodyfin, the titles the server has, then En tus servicios, those
    one of the user's services has (Mis servicios). Jellyfin first, always (a title the server has is its,
    whatever service has it too), and a title nobody can watch is not shown (the user's rules, 30 November
    2026). It lists one item, the person. Its rows read what this call keeps (recall "person-<key>"): a
    filter (chosen in the skin) asks the server only for its posters."""
    import zlib

    from kodyfin import metrics, people, providers, tmdb
    if not (params.get("tmdb") or params.get("name")):
        return []
    localised, words = texts(), people_texts()
    data, tmdb_id = find_person(params)
    setup = my_services()
    if data:
        titles = people.credits(data, time.strftime("%Y-%m-%d"))
        found = server_titles(api, titles, params)
        key = str(tmdb_id)
        elsewhere_found = on_services(titles, found, tmdb_id, setup)
    else:
        titles, found = server_only(api, params)
        key = "s" + (params.get("person") or str(zlib.crc32(params.get("name", "").encode("utf-8"))))
        elsewhere_found = {}
    shown = people.rows(titles, set(found), set(elsewhere_found))
    counts = people.counts(titles, set(found), set(elsewhere_found))

    def server_entry(title):
        copy = found[(title.kind, title.tmdb)]
        return {"id": copy.id, "is4k": copy.is4k, "line": people.line(title, words, localised.show)}

    def service_entry(title):
        return {"kind": title.kind, "tmdb": title.tmdb, "title": title.title, "year": title.year,
                "poster": title.poster, "line": people.line(title, words, localised.show),
                "service": elsewhere_found[(title.kind, title.tmdb)]}

    state = {"key": key, "rows": {
        name: {"server": [server_entry(title) for title in part.server],
               "services": [service_entry(title) for title in part.services]}
        for name, part in shown.items()}}
    remember("person-" + key, state)

    # A name the fonts cannot draw (kanji) gives way to one of the person's others (people.display_name)
    name = people.display_name(data, params.get("name", "")) if data else params.get("name", "")
    bio_full = people.biography(data) if data else ""
    bio, cut = fit.clamp(bio_full, *fit.PERSON)
    if data:
        photo = tmdb.image_url(data.get("profile_path"), PHOTO_SIZE)
    else:
        person = server_person(api, params)
        tag = (person.get("ImageTags") or {}).get("Primary")
        photo = api.image_url(person["Id"], "Primary", tag, **people.PHOTO) if tag else ""

    # Room before a pill's label (the pills' font, Inter 21): the icon of Leer más (24 px and a 10 px gap)
    def room(pixels):
        return " " * max(1, int(round(pixels / metrics.text_width(" ", "inter-semibold", 21))))

    def count(value):
        return present.count_text(value, localised)
    properties = {
        "page": "person", "personkey": key, "t": params.get("t", ""), "title": name, "name": name,
        # The filter on show belongs to this opening of the page: Back keeps it, a new one starts on Todo
        "filterkey": "{}|{}".format(key, params.get("t", "")),
        "eyebrow": params.get("from", ""), "meta": people.meta(data, words) if data else "",
        "castindex": params.get("ci", ""),  # the Reparto place Back returns to (MyVideoNav.xml, 9903)
        # Opened from the player's Reparto: Back returns to the video, paused (MyVideoNav.xml, 9903)
        "fromplayer": "true" if params.get("player") else "",
        "bio": bio, "biofull": bio_full, "biocut": "true" if cut else "",
        "photo": photo, "initials": pages.initials(name), "tone": present.tone({"Id": "person:" + key}),
        # The pills: Todo always, the others while they find something
        "pillall": string(ALL_COUNT).format(count=count(counts["all"])),
        "pillmovies": string(MOVIES_PILL) if counts["movies"] else "",
        "pillshows": string(SHOWS_PILL) if counts["shows"] else "",
        "pillmore": room(34) + string(READ_MORE) if cut else "",
    }
    # Each pill's label when it is the filter on show (the togglebutton's altlabel): a no-break
    # space longer, so switching state changes the label's width, which makes Kodi size the
    # button's other textures again (PersonIncludes.xml)
    for pill in ("pillall", "pillmovies", "pillshows"):
        properties[pill + "on"] = properties[pill] + " " if properties[pill] else ""
    # Each row's count for each filter: shown in its heading (n), and for the skin's choices (c)
    for filter_name, part in shown.items():
        properties["n1" + filter_name] = count(part.server_total)
        properties["c1" + filter_name] = str(part.server_total)
        properties["n2" + filter_name] = count(part.services_total)
        properties["c2" + filter_name] = str(part.services_total)
    publish(handle, properties)
    category(handle, name)
    entry = Item(name, offscreen=True)
    entry.setProperties({"kind": "person", "page": "person"})
    return [(url(action="noop"), entry, False)]


def on_services(titles, found, person_id, setup):
    """{(kind, TMDb id): service key} of a person's titles the server lacks that one of the user's services
    has (setup: my_services). Films come from TMDb's discover, a request per service for all the person's
    films at once (kept a week, PEOPLE_CACHE/<id>-services.json), its stores only with rentals and purchases
    on (providers.discover_ids); what the cache of where each title is says of a film itself, when it has
    it, wins over discover's match. Series one by one (TMDb finds no series by person on a service), the
    SERIES_LOOKUPS most popular, from that cache (a week) or asked now. All in WHERE_AT_ONCE threads, a
    connection each."""
    from kodyfin import dismissed, outside, providers, tmdb, trakt
    services, rent_buy, _, _ = setup
    # Never one the household watched (the Trakt account's history) or put aside (kodyfin.dismissed)
    seen = outside.trakt_titles(xbmcvfs.translatePath(trakt.FOLDER)) | dismissed.keys(DISMISSED)
    candidates = [title for title in titles if (title.kind, title.tmdb) not in found
                  and providers.key(title.kind, title.tmdb) not in seen]
    key = ADDON.getSetting("tmdb_key").strip()
    if not services or not candidates or not key:
        return {}
    kinds = providers.KINDS if rent_buy else tuple(kind for kind in providers.KINDS if kind not in providers.STORE)
    order = [entry for entry in providers.SERVICES if entry.key in services]
    asking = [entry for entry in order if providers.discover_ids(entry, rent_buy)]
    # 2: since the stores went in only with rentals and purchases on
    signature = "2|{}|{}".format(",".join(entry.key for entry in order), int(rent_buy))
    path = os.path.join(PEOPLE_CACHE, "{}-services.json".format(int(person_id)))
    stored = None
    try:
        if 0 <= time.time() - os.path.getmtime(path) < PERSON_TTL:
            with open(path, encoding="utf-8") as cached:
                stored = json.load(cached)
    except (OSError, ValueError):
        stored = None
    films = stored.get("films") if isinstance(stored, dict) and stored.get("signature") == signature else None
    cache = providers.load(WATCH)
    series, asked = {}, []
    # The person's most popular series alone: a page opened again asks for nothing more
    for title in [title for title in candidates if title.kind == "Series"][:SERIES_LOOKUPS]:
        known = providers.known(cache, providers.key("Series", title.tmdb))
        if known is None:
            asked.append(title.tmdb)
        else:
            series[title.tmdb] = providers.mine(known, services, rent_buy)
    tasks = ([("film", entry) for entry in asking] if films is None else []) + [("series", tmdb_id) for tmdb_id in asked]

    def share(part):
        made, out = tmdb.Client(key), []
        try:
            for task, what in part:
                try:
                    if task == "film":
                        ids, pages_ = made.discover_movies(person_id, providers.discover_ids(what, rent_buy), kinds)
                        if pages_ > 1:
                            ids += made.discover_movies(person_id, providers.discover_ids(what, rent_buy), kinds,
                                                        page=2)[0]
                        out.append((task, what.key, ids))
                    else:
                        out.append((task, what, providers.offers(made.watch_providers("Series", what))))
                except (tmdb.TmdbError, ValueError) as error:
                    log("person page: {}".format(error), xbmc.LOGWARNING)
        finally:
            made.close()
        return out
    learnt = {}
    if tasks:
        parts = [tasks[n::WHERE_AT_ONCE] for n in range(WHERE_AT_ONCE) if tasks[n::WHERE_AT_ONCE]]
        answers = [answer for part in jobs.each(share, parts, at_once=WHERE_AT_ONCE) for answer in part]
        if films is None:
            answered = {service_key: ids for task, service_key, ids in answers if task == "film"}
            films = {}
            # A film on several of the user's services goes with the first in Mis servicios' order
            for entry in order:
                for film_id in answered.get(entry.key) or ():
                    films.setdefault(film_id, entry.key)
            if len(answered) == len(asking):  # kept only whole: a service TMDb did not answer for is asked again
                try:
                    os.makedirs(PEOPLE_CACHE, exist_ok=True)
                    with open(path, "w", encoding="utf-8") as kept:
                        json.dump({"signature": signature, "films": films}, kept)
                except OSError as error:
                    log("person page: {}".format(error), xbmc.LOGWARNING)
        for task, tmdb_id, found_offers in answers:
            if task == "series":
                learnt[providers.key("Series", tmdb_id)] = providers.entry(found_offers)
                series[tmdb_id] = providers.mine(found_offers, services, rent_buy)
        if learnt:
            try:
                providers.merge(WATCH, learnt)
            except OSError as error:
                log("where to watch: {}".format(error), xbmc.LOGWARNING)
    out = {}
    for title in candidates:
        if title.kind == "Movie":
            known = providers.known(cache, providers.key("Movie", title.tmdb))
            if known is not None:
                mine = providers.mine(known, services, rent_buy)
                if mine:
                    out[("Movie", title.tmdb)] = providers.SERVICE_OF[mine[0].provider].key
            elif (films or {}).get(title.tmdb):
                out[("Movie", title.tmdb)] = films[title.tmdb]
        elif title.kind == "Series" and series.get(title.tmdb):
            out[("Series", title.tmdb)] = providers.SERVICE_OF[series[title.tmdb][0].provider].key
    return out


def person_row(api, params):
    """A row of the person page for one filter: part "server", En Kodyfin, the server's posters, which open
    their page (from=person brings Back to them), or "services", En tus servicios, TMDb's posters of the
    titles the user's services have, each with its service's official logo (OK: action=missing, their dialog).
    The server's posters come in one request, with the user's data: the row reloads when something is
    watched (w), and its marks are the server's own."""
    from kodyfin import people, providers, tmdb
    state = recall("person-" + params["key"]) or {}
    name = params.get("filter") if params.get("filter") in people.FILTERS else "all"
    part = params.get("part")
    person = urllib.parse.quote(params["key"], safe="")
    entries = ((state.get("rows") or {}).get(name) or {}).get(part) or []
    localised = texts()
    listed = []
    if part == "server":
        ids = [entry["id"] for entry in entries]
        items = {item["Id"]: item for item in api.items(ids, PERSON_FIELDS, "Primary")} if ids else {}
        series_tag = localised.show.upper()
        for entry in entries:
            item = items.get(entry["id"])
            if not item:  # gone from the server since the index saw it
                continue
            card = present.card(item, localised, api.image_url)
            tag = series_tag if card.kind == "series" else ""
            listed_item = Item(card.title, offscreen=True)
            if card.art.get("poster"):
                listed_item.setArt({"poster": card.art["poster"]})
            listed_item.setProperties({
                "id": card.item_id, "kind": card.kind, "tone": card.tone, "line": entry["line"],
                "postertitle": "true" if card.poster_title else "",
                "is4k": "true" if entry["is4k"] or card.is4k else "",
                "tag": tag, "tagw": str(tag_width(tag)) if tag else "",
                # The shared poster layouts mark what the user has seen (a series: every episode)
                "watched": "true" if card.watched else "",
                "menu": menu.describe(item, localised)})
            # The filter and the person in the path: a row that changes filter, or person (a film's
            # Reparto in turn: both often have the film), finds none of its old posters among the new
            # ones, so it stays at its first title (Kodi keeps a poster it finds)
            listed.append((card_url(card) + "&from=person&f=" + name + "&p=" + person, listed_item, True))
        return listed
    if part != "services":
        return listed
    # Not one put aside since the page was made (an outside card's menu: kodyfin.dismissed)
    if entries:
        from kodyfin import dismissed
        put_aside_keys = dismissed.keys(DISMISSED)
        entries = [entry for entry in entries if providers.key(entry["kind"], entry["tmdb"]) not in put_aside_keys]
    # The services' logos, TMDb's: asked here should the plugin have none (a month), as the page has shown
    logos = tmdb_logos(providers.load(WATCH)) if entries else None
    series_tag = localised.show.upper()
    for entry in entries:
        listed_item = Item(entry["title"], offscreen=True)
        poster = tmdb.image_url(entry["poster"], POSTER_SIZE)
        if poster:
            listed_item.setArt({"poster": poster})
        year = str(entry["year"] or "")
        tag = series_tag if entry["kind"] == "Series" else ""
        service = providers.service(entry.get("service") or "")
        logo = providers.service_logo(service, logos or {}) if service else ""
        listed_item.setProperties({
            "kind": "elsewhere", "type": entry["kind"], "tmdb": entry["tmdb"], "year": year, "line": entry["line"],
            "tone": present.tone({"Id": entry["kind"] + entry["tmdb"]}), "postertitle": "" if poster else "true",
            "posterpath": entry["poster"] or "", "tag": tag, "tagw": str(tag_width(tag)) if tag else "",
            # Its service's official logo where Mi lista puts it (SourceMark)
            "source": "service", "logo": providers.mark_url(logo, MARKS)})
        address = url(action="missing", kind=entry["kind"], tmdb=entry["tmdb"], title=entry["title"], year=year,
                      poster=entry["poster"] or "", f=name, p=params["key"])
        listed.append((address, listed_item, False))
    return listed


def my_services(cache=None):
    """(services, rent_buy, installed, logos): the user's services (Mis servicios, kodyfin.providers.chosen:
    each switch, else on where its app is on the TV, as the service last noted the apps), whether their
    rentals and purchases count (Mostrar alquiler y compra), the TV's apps, TMDb's logos of the providers as
    the cache has them (the service asks again monthly; an offer also comes with its own)."""
    from kodyfin import providers
    cache = providers.load(WATCH) if cache is None else cache
    installed = providers.installed_of(cache)
    services = providers.chosen(providers.parse_choices(ADDON.getSetting("services")), installed)
    return services, ADDON.getSettingBool("rent_buy"), installed, providers.logos_of(cache)


def tmdb_logos(cache):
    """TMDb's logos of the providers ({provider id: path}): the cache's while under a month old, else asked
    now (two requests) and kept; the cache's, however old, when TMDb cannot answer."""
    from kodyfin import providers, tmdb
    found = providers.logos_of(cache, fresh=providers.MONTH)
    if found:
        return found
    client = tmdb_client()
    if client is None:
        return providers.logos_of(cache)
    try:
        found = providers.catalog(client.providers("movie"), client.providers("tv"))
        providers.merge(WATCH, logos=found)
        return found
    except (tmdb.TmdbError, ValueError, OSError) as error:
        log("logos: {}".format(error), xbmc.LOGWARNING)
        return providers.logos_of(cache)
    finally:
        client.close()


def trailer_of(kind, tmdb_id):
    """The YouTube id of a title's trailer on TMDb, or "": asked once a week per title."""
    from kodyfin import tmdb
    key = "{}:{}".format(kind, tmdb_id)
    try:
        with open(TRAILERS, encoding="utf-8") as cached:
            known = json.load(cached)
    except (OSError, ValueError):
        known = {}
    entry = known.get(key)
    if entry and 0 <= time.time() - entry[1] < TRAILER_TTL:
        return entry[0]
    client = tmdb_client()
    if client is None or not tmdb_id:
        return ""
    try:
        video = client.trailer(kind, tmdb_id) or ""
    except tmdb.TmdbError as error:
        log("trailer: {}".format(error), xbmc.LOGWARNING)
        return ""
    finally:
        client.close()
    known[key] = [video, time.time()]
    known = dict(sorted(known.items(), key=lambda pair: pair[1][1])[-500:])  # the newest 500
    os.makedirs(PROFILE, exist_ok=True)
    with open(TRAILERS, "w", encoding="utf-8") as cache:
        json.dump(known, cache)
    return video


def where_now(kind, tmdb_id, cache, fresh):
    """A title's offers ([Offer]) from the cache when fresh enough, else asked of TMDb now (one
    request) and kept; [] when TMDb cannot say."""
    from kodyfin import providers, tmdb
    title_key = providers.key(kind, tmdb_id)
    found = providers.known(cache, title_key, fresh=fresh)
    if found is not None:
        return found
    client = tmdb_client()
    if client is None:
        return []
    try:
        found = providers.offers(client.watch_providers(kind, tmdb_id))
        providers.merge(WATCH, {title_key: providers.entry(found)})
        return found
    except (tmdb.TmdbError, ValueError, OSError) as error:
        log("where to watch: {}".format(error), xbmc.LOGWARNING)
        return []
    finally:
        client.close()


def tv_apps(cache):
    """The TV's apps ({package: label}) as Kodi lists them now (androidapp://, which Kodi lists again
    after it comes back from another app, as one may have been installed), noted in the cache for the
    pages' lines; the service's last note when Kodi cannot list them; None on the computer."""
    from kodyfin import providers
    if not holds("System.Platform.Android"):
        return None
    answer = json.loads(xbmc.executeJSONRPC(json.dumps({
        "jsonrpc": "2.0", "id": 1, "method": "Files.GetDirectory",
        "params": {"directory": "androidapp://sources/apps/", "media": "files"}})))
    files = (answer.get("result") or {}).get("files")
    if not files:
        return providers.installed_of(cache)
    installed = providers.installed_apps(files)
    try:
        providers.merge(WATCH, apps={"at": int(time.time()), "installed": installed})
    except OSError as error:
        log("where to watch: {}".format(error), xbmc.LOGWARNING)
    return installed


def open_in(app, title):
    """Opens title in app (kodyfin.providers.launch: its search for the title, or the app at its
    home). On the computer, where no Android app is, it is only logged."""
    from kodyfin import providers
    command = providers.launch(app, title)
    if not holds("System.Platform.Android"):
        log("not on Android: would run " + command)
        return
    log("opening {} in {}".format(title, app.package))
    xbmc.executebuiltin(command)


def save_elsewhere(kind, tmdb_id, title, year, poster):
    """Añadir a Mi lista for a title the server lacks (kodyfin.elsewhere): nothing goes to Jellyfin or
    Trakt. Its details and where to watch it are asked of TMDb now, in one request, so Mi lista shows it
    whole at once; should TMDb not answer, the service asks again with its daily work."""
    from kodyfin import elsewhere, providers, tmdb
    entry = elsewhere.made(kind, tmdb_id, title, year, poster, now=time.time())
    elsewhere.save(ELSEWHERE, elsewhere.added(elsewhere.load(ELSEWHERE), entry))
    client = tmdb_client()
    if client:
        try:
            details = client.details(kind, tmdb_id)
            providers.merge(WATCH, {providers.key(kind, tmdb_id): providers.entry(
                providers.offers(details.get("watch/providers")), providers.about(details, kind))})
        except (tmdb.TmdbError, ValueError, OSError) as error:
            log("Mi lista: {}".format(error), xbmc.LOGWARNING)
        finally:
            client.close()
    list_changed(LIST_SAVED)


def drop_elsewhere(title_keys):
    """Takes titles from elsewhere ('Movie:550') out of Mi lista; how many were in it."""
    from kodyfin import elsewhere
    others = elsewhere.load(ELSEWHERE)
    left = elsewhere.removed(others, title_keys)
    if len(left) != len(others):
        elsewhere.save(ELSEWHERE, left)
    return len(others) - len(left)


def unsave_elsewhere(title_key):
    """Quitar de Mi lista for a title from elsewhere."""
    if drop_elsewhere([title_key]):
        list_changed(LIST_LEFT)


def outside_changed():
    """What lists the titles of the user's services changed (Mi lista, the person page's En tus servicios):
    their kept listings list no more (kodyfin.pagecache's ROWS, as after a mark)."""
    try:
        pagecache.touch(fastpage.folder(), pagecache.ROWS)
    except OSError as error:
        log("kept pages: {}".format(error), xbmc.LOGWARNING)


def list_changed(text_id):
    """A toast that says it (the dialog has gone), and Mi lista loads again when it is on show."""
    xbmcgui.Dialog().notification("Kodyfin", string(text_id), xbmcgui.NOTIFICATION_INFO, 3000)
    outside_changed()
    if holds("Window.IsActive(videos) + String.IsEqual(Container.Property(kodyfin.page),mylist)"):
        xbmc.executebuiltin("Container.Refresh")


def missing_title(params):
    """A title from elsewhere (OK or a long press on the person page's En tus servicios, on Inicio's rows and
    in Buscar; a long press on one of Mi lista's titles from elsewhere): a small dialog in the item menu's
    style (mockup L32) that says
    where to watch it in Spain on the user's services, after the first one's logo (Dónde verla, según
    JustWatch), and offers Añadir a Mi lista (only for a title their services have, the only ones they
    see) or Quitar, Ver en <its app> when an app of the TV has it, and Ver tráiler when TMDb has one."""
    from kodyfin import elsewhere, providers
    localised, words = texts(), where_texts()
    kind = "Series" if params.get("kind") == "Series" else "Movie"
    tmdb_id, title, year = params.get("tmdb", ""), params.get("title", ""), params.get("year", "")
    if not tmdb_id.isdigit():
        return
    cache = providers.load(WATCH)
    services, rent_buy, _, logos = my_services(cache)
    found = providers.mine(where_now(kind, tmdb_id, cache, providers.WEEK), services, rent_buy)
    _, app = providers.opener(found, tv_apps(cache))
    title_key = providers.key(kind, tmdb_id)
    saved = elsewhere.has(elsewhere.load(ELSEWHERE), title_key)
    video = trailer_of(kind, tmdb_id)
    options, actions = [], []
    if saved:
        options.append((string(LIST_REMOVE), "heartfull", ""))
        actions.append(lambda: unsave_elsewhere(title_key))
    elif found:
        options.append((string(LIST_ADD), "heart", string(WITH_WHERE)))
        actions.append(lambda: save_elsewhere(kind, tmdb_id, title, year, params.get("poster", "")))
    if app:
        options.append((string(WATCH_ON).format(name=app.name), "play", "↗"))
        actions.append(lambda: open_in(app, title))
    if video:
        options.append((string(WATCH_TRAILER), "trailer", ""))
        actions.append(lambda: trailer({"video": video}))
    # Never suggested again: watched elsewhere (Trakt hears it), or not for the user
    options.append((string(SEEN_IT), "seen", ""))
    actions.append(lambda: put_aside(kind, tmdb_id, title, year, seen=True))
    options.append((string(NOT_INTERESTED), "remove", ""))
    actions.append(lambda: put_aside(kind, tmdb_id, title, year))
    eyebrow = elsewhere.eyebrow({"kind": kind, "year": year}, localised)
    mark = providers.mark_url(providers.logo_path(found[0], logos), MARKS) if found else ""
    choice = ask(title, options, eyebrow=eyebrow, where=providers.both(found, words), mark=mark,
                 hint=string(WHERE_HINT))
    if choice is not None:
        actions[choice]()


def put_aside(kind, tmdb_id, title, year, seen=False):
    """No me interesa (seen False) or Ya la he visto on a title of the user's services (kodyfin.dismissed):
    it never shows again as a suggestion, and the rows that show it load again without it. Ya la he visto
    also goes to the Trakt account's history through the service (kodyfin.trakt's outbox), which is how
    Kodyfin learns what was watched elsewhere; in the dev computer's dry run it is only logged. A toast
    says it, as the dialog has gone."""
    from kodyfin import dismissed, providers, trakt
    title_key = providers.key(kind, tmdb_id)
    dismissed.add(DISMISSED, title_key, dismissed.SEEN if seen else dismissed.NOT_FOR_ME)
    told = False
    if seen:
        folder = xbmcvfs.translatePath(trakt.FOLDER)
        if HOME.getProperty(DRY_RUN) == "1":
            log("Ya la he visto {}: to Trakt's history (dry run, not sent)".format(title_key))
            told = trakt.connected(folder)
        else:
            told = trakt.queue_seen(folder, kind, tmdb_id, title, year)
    refresh_after_change([title_key])
    outside_changed()
    # The person page's En tus servicios loads again without it (r in its path, PersonIncludes.xml), and
    # Buscar's rows lose it at once (searchwindow.py reads the key)
    HOME.setProperty("kodyfin.putasidekey", "{}|{:.3f}".format(title_key, time.time()))
    HOME.setProperty("kodyfin.putaside", str(xbmc.getInfoLabel("System.Time(hh:mm:ss)")))
    xbmcgui.Dialog().notification(ADDON.getAddonInfo("name"), string(SEEN_ON_TRAKT if told else SUGGESTIONS_OUT),
                                  ADDON.getAddonInfo("icon"), 3000, False)


def open_elsewhere(params):
    """OK on one of Mi lista's titles from elsewhere: opened in the first app of the TV, of the user's
    services, that has it (L31: "OK la abre en Netflix"); with none, its dialog."""
    from kodyfin import providers
    kind = "Series" if params.get("kind") == "Series" else "Movie"
    tmdb_id = params.get("tmdb", "")
    if not tmdb_id.isdigit():
        return
    cache = providers.load(WATCH)
    services, rent_buy, _, _ = my_services(cache)
    found = providers.mine(where_now(kind, tmdb_id, cache, providers.WEEK), services, rent_buy)
    _, app = providers.opener(found, tv_apps(cache))
    if app:
        open_in(app, params.get("title", ""))
    else:
        missing_title(params)


# ----- Mi lista (mockups 34, 36 and 37) -------------------------------------------------------

def mylist_page(handle, api, params):
    """Mi lista: the favourite films and series as two rows, Películas and Series, under a hero as
    on Inicio, the last added first (kodyfin.mylist), one card per title. One request lists them
    with what their cards need; the page keeps them (recall "mylist"), so its rows ask the server
    for nothing, and their paths carry the version of what they show (v), so they load again only
    when it changed. When nothing is saved, the page says how to save (mockup 36) over this week's
    Top 10. It lists one item, the page's own.

    Mi lista para todo (L31): the titles saved from elsewhere (kodyfin.elsewhere) come after the server's
    (Jellyfin first, always), each with where to watch it on the user's services, from kodyfin.providers'
    cache (the service refreshes it daily), so they cost two small files and no request. One none of their
    services has now is not shown, though it stays in the list; one the server has since shows as its card."""
    from kodyfin import elsewhere, mylist, serverindex
    others = elsewhere.load(ELSEWHERE)
    index = serverindex.open_ready(SERVER_INDEX, api)  # None until the service has built it
    try:
        hidden = rows.hidden_ids(cached_views(api)) if index else set()
        # Titles from elsewhere the server has since: its copy's card, at the date they were saved
        arrived = (index.tmdb_titles([(other["kind"], other["tmdb"]) for other in others], hidden)
                   if index and others else {})
        asked = jobs.Job(api.items, sorted({found.id for found in arrived.values()})) if arrived else None
        items = [item for item in api.favourites(mylist.FETCH) if mylist.kind_of(item)]
        records = mylist.load(MYLIST)
        if len(items) < mylist.FETCH:  # every favourite: the record learns which ones there are
            known = mylist.synced(records, [item["Id"] for item in items])
            if known != records:
                mylist.save(MYLIST, known)
                records = known
        dates = dict(records)
        if asked:
            listed_ids = {item["Id"] for item in items}
            for other in others:
                found = arrived.get((other["kind"], other["tmdb"]))
                if found and not dates.get(found.id):
                    dates[found.id] = other.get("added") or 0
            items += [item for item in asked.result() if mylist.kind_of(item) and item["Id"] not in listed_ids]
            others = [other for other in others if (other["kind"], other["tmdb"]) not in arrived]
        # Only those one of the user's services has: the others wait, unseen, for a service or the server
        described = elsewhere_cards(others) if others else {}
        others = [other for other in others if described.get(elsewhere.key_of(other))]
        order = mylist.mixed(items, dates, others)
        shown = {}
        for kind, _ in mylist.KINDS:
            mine = [entry for source, entry in order if source == "server" and mylist.kind_of(entry) == kind]
            kept, badged = merge_copies(index, mine, mylist.LIMIT, hidden=hidden)
            kept_ids = {item["Id"] for item in kept}
            part = []
            for source, entry in order:
                if source == "server" and entry["Id"] in kept_ids and mylist.kind_of(entry) == kind:
                    part.append(mylist.trim(entry))
                elif source == "elsewhere" and mylist.kind_of_other(entry) == kind:
                    part.append({"elsewhere": described[elsewhere.key_of(entry)]})
            shown[kind] = {"items": part[:mylist.LIMIT], "4k": sorted(badged)}
    finally:
        if index:
            index.close()
    server_items = [item for part in shown.values() for item in part["items"] if "elsewhere" not in item]
    dark = dark_logos(api, server_items)
    # The rows load again only when what they would list changed (v): the titles as kept, and what the
    # rows add to them, the logos drawn dark and the series' Nuevo episodio and Próximamente (Marks: the
    # service's ledger and today's date), each as the row's call will work it out
    marks = Marks(api)
    version = mylist.version(shown, extra=(sorted(dark), [[item["Id"], marks.of(item)] for item in server_items]))
    remember("mylist", {"rows": shown, "dark": sorted(dark), "v": version})

    localised = texts()
    counts = {kind: len(part["items"]) for kind, part in shown.items()}
    total = sum(counts.values())
    properties = {"page": "mylist", "t": params.get("t", ""), "v": version, "title": string(30240),
                  "count": present.count_text(total, localised) if total else "", "empty": "" if total else "true",
                  "cmovies": str(counts["movies"]), "cshows": str(counts["shows"]),
                  "nmovies": present.count_text(counts["movies"], localised),
                  "nshows": present.count_text(counts["shows"], localised)}
    publish(handle, properties)
    category(handle, string(30240))
    entry = Item(string(30240), offscreen=True)
    entry.setProperties({"kind": "mylist", "page": "mylist"})
    return [(url(action="noop"), entry, False)]


def mylist_row(api, params):
    """A row of Mi lista from what its page kept: kind movies or shows, posters that open their
    page, or top10, this week's Top 10 while the list is empty. A row loads again only when what it
    lists changed, not at each opening of the page: its path carries the page's version of it (v;
    Top 10, the household's watched stamp, w). Each poster's path names that version (as t, which
    the item page takes as its opening): a row that loads again for a new version finds none of its
    old posters, and Kodi keeps a poster it finds. from=mylist brings Back from a page to it. The
    posters carry the version too (property version): Mi lista shows once its rows hold the page's
    (the skin's ListRowsReady), never a row that will load again under the focus."""
    kind = params.get("kind")
    made = params.get("v", "")
    suffix = "&from=mylist&t=" + urllib.parse.quote(made or params.get("w", ""), safe="")
    if kind == "top10":
        return [(path + suffix, entry, folder) for path, entry, folder in daily_row(api, "top10")]
    state = recall("mylist") or {}
    part = (state.get("rows") or {}).get(kind) or {}
    badged, dark = set(part.get("4k") or ()), set(state.get("dark") or ())
    localised = texts()
    marks = Marks(api)
    listed = []
    for item in part.get("items") or ():
        if "elsewhere" in item:
            address, entry, folder = elsewhere_item(item["elsewhere"], suffix)
            entry.setProperty("version", made)
            listed.append((address, entry, folder))
            continue
        # A card 4K through another copy says so, badge and meta line alike
        card = present.card(item, localised, api.image_url, dark_logos=dark, is4k=item.get("Id") in badged)
        # Every title here is in Mi lista, a favourite or saved from elsewhere before the server had it:
        # its menu offers Quitar de Mi lista
        saved = dict(item, UserData=dict(item.get("UserData") or {}, IsFavorite=True))
        listed_item = card_item(card, menu.describe(saved, localised), marks.of(item))
        # Where it is (L31): Kodyfin's K., where the watched mark goes; a watched one keeps its mark
        listed_item.setProperty("source", "" if card.watched else "kodyfin")
        listed_item.setProperty("version", made)
        listed.append((card_url(card) + suffix, listed_item, True))
    return listed


def elsewhere_cards(others):
    """{key: what a card and the hero show, or None} of Mi lista's titles from elsewhere: TMDb's details and
    where to watch each on the user's services (kodyfin.providers' cache: the service refreshes it daily, and
    an addition asks at once), its service's logo, and the hero's lines; None for one none of their services
    has (kodyfin.elsewhere.described), which is not shown."""
    from kodyfin import elsewhere, providers
    cache = providers.load(WATCH)
    services, rent_buy, installed, logos = my_services(cache)
    localised, words = texts(), where_texts()
    return {elsewhere.key_of(other): elsewhere.described(other, cache["titles"].get(elsewhere.key_of(other)),
                                                        installed, localised, words, services, rent_buy, logos)
            for other in others}


def elsewhere_item(other, suffix):
    """A card of Mi lista for a title from elsewhere (L31): TMDb's poster, its service's official logo where
    the server's titles have Kodyfin's K., and for the hero its backdrop, the line of where to watch it after
    the logo, and under the plot the next offer, what OK does and JustWatch's credit. OK opens it in its
    service's app (action=elsewhere); a long press, its dialog (missing_title)."""
    from kodyfin import providers, tmdb
    item = Item(other["title"], offscreen=True)
    art = {}
    if other.get("poster"):
        art["poster"] = tmdb.image_url(other["poster"], POSTER_SIZE)
    if other.get("backdrop"):
        art["fanart"] = tmdb.image_url(other["backdrop"], BACKDROP_SIZE)
    item.setArt(art)
    plot = fit.clamp(other.get("plot") or "", *fit.HERO)[0]
    item.setProperties({
        "kind": "elsewhere", "type": other["kind"], "tmdb": other["tmdb"], "year": str(other.get("year") or ""),
        "posterpath": other.get("poster") or "", "postertitle": "" if other.get("poster") else "true",
        "tone": present.tone({"Id": other["key"]}), "titlesize": other["size"], "titlemode": "text",
        # Its service's official logo where the server's titles have Kodyfin's K. (SourceMark), and in the hero
        "source": "service", "logo": providers.mark_url(other.get("logo") or "", MARKS),
        "where": other.get("where") or "", "hint": other.get("hint") or "",
        "meta": other.get("meta") or "", "rating": other.get("rating") or "", "plot": plot,
        # The lines the plot takes: the hint under it follows the last (MyListIncludes.xml)
        "plotlines": str(len(fit.wrap(plot, *fit.HERO[:3])) if plot else 0)})
    tag = item.getVideoInfoTag()
    tag.setTitle(other["title"])
    tag.setPlot(other.get("plot") or "")
    tag.setMediaType("tvshow" if other["kind"] == "Series" else "movie")
    item.setProperty("IsPlayable", "false")
    address = url(action="elsewhere", kind=other["kind"], tmdb=other["tmdb"], title=other["title"],
                  year=other.get("year") or "")
    return address + suffix, item, False


def in_list_now(item_id, default):
    """Whether item_id is in Mi lista: as set_in_list left it in this session, else default."""
    state = HOME.getProperty("kodyfin.mylist." + item_id) if item_id else ""
    return state == "1" if state else default


def set_in_list(api, params):
    """Añadir a Mi lista (on=1) or Quitar de Mi lista (on=0), from the item pages' heart and the
    item menu; the end-of-film Me encanta can call it too. A film leaves the list in every copy.
    The skin learns at once: the page's heart reads kodyfin.favfor and kodyfin.fav (Home), the item
    menu kodyfin.mylist.<id>, and Mi lista loads again when it is on show. A title saved from
    elsewhere before the server had it (kodyfin.elsewhere) leaves that list too, and the server hears
    only of its copies that are favourites."""
    from kodyfin import mylist
    item_id, on = params.get("id", ""), params.get("on") == "1"
    if not item_id:
        return
    try:
        if on:
            changed = [item_id]
        else:
            group, _ = copy_group(api, item_id)
            changed = list(dict.fromkeys([item_id] + group))
        favourites = changed if on else unsave_copies(api, changed)
        if HOME.getProperty(DRY_RUN) == "1":  # the dev computer: the skin shows it, the server never hears
            log("Mi lista: {} {} (dry run)".format("add" if on else "remove", ", ".join(favourites)))
        elif on:
            mylist.add(api, MYLIST, item_id)
        elif favourites:
            mylist.remove(api, MYLIST, favourites)
    except jellyfin.JellyfinError:
        if HOME.getProperty("kodyfin.favfor") == item_id:  # the page's heart switched at once: back
            HOME.setProperty("kodyfin.fav", "0" if on else "1")
        raise
    forget_kept(changed)
    for changed_id in changed:
        HOME.setProperty("kodyfin.mylist." + changed_id, "1" if on else "0")
    HOME.setProperty("kodyfin.favfor", item_id)
    HOME.setProperty("kodyfin.fav", "1" if on else "0")
    if holds("Window.IsActive(videos) + String.IsEqual(Container.Property(kodyfin.page),mylist)"):
        xbmc.executebuiltin("Container.Refresh")


def marathon_plan(api, params):
    """Plan de maratón, the series page's button (kodyfin.marathon). With no plan of this series, the goals to
    pick, each with its pace: the eve of the next season's premiere when TMDb dates one, spans from today,
    and a day typed. With one, how it stands, to change its day or cancel it. The page's button switches at
    once (plan_changed) and the plan is a file of the plugin's profile alone: nothing goes to the server or
    Trakt. One plan at a time: a new one replaces another series' (its page's hint says so)."""
    from kodyfin import marathon
    series_id = params.get("id", "")
    if not series_id:
        return
    today = datetime.date.today()
    words = marathon_texts()
    item = recall("item-" + series_id) or api.item(series_id)
    title = pages.clean_title(item.get("Name"), item.get("ProductionYear"))[0] or item.get("Name") or ""
    plan = marathon.load(MARATHON)
    if plan and marathon.last_day(plan) < today:
        plan = None
    start = params.get("start", "")
    if plan and plan["series"] == series_id:
        state = marathon.progress(plan, api.plan_episodes(series_id, plan["start"]), today)
        choice = ask(string(PLAN), [(string(CHANGE_DATE), "plan", ""), (string(CANCEL_PLAN), "remove", "")],
                     eyebrow=title.upper(), hint=marathon.status(state, today, words))
        if choice is None:
            return
        if choice == 1:
            marathon.clear(MARATHON)
            plan_changed(series_id, False)
            return
        start = plan["start"]  # a new day for the plan begun: what was watched since still counts
    if not start:
        found = api.next_episode(series_id)
        start = found["Id"] if found else ""
    if not start:
        return
    asked = jobs.Job(api.plan_episodes, series_id, start)
    coming = marathon.premiere(next_air(series_id, item), today)
    minutes = marathon.durations(marathon.pending(asked.result()))
    if not minutes:
        return
    goals = marathon.goals(minutes, today, coming)
    other = plan if plan and plan["series"] != series_id else None
    choice = ask(string(PLAN), [(marathon.goal_label(goal, today, words), "plan", marathon.goal_value(goal, words))
                                for goal in goals] + [(string(OTHER_DATE), "plan", "")],
                 eyebrow=title.upper(), hint=string(REPLACES_PLAN).format(title=other.get("title") or "")
                 if other else marathon.left_line(minutes, words))
    if choice is None:
        return
    goal = goals[choice] if choice < len(goals) else typed_goal(minutes, today)
    if not goal:
        return
    made = marathon.make(series_id, title, start, goal, today)
    marathon.save(MARATHON, made)
    if other:
        forget_kept([other["series"]])
    plan_changed(series_id, True)
    xbmcgui.Dialog().notification(string(PLAN), marathon.summary(goal, today, words), xbmcgui.NOTIFICATION_INFO)


def typed_goal(minutes, today):
    """Otra fecha: a day typed in Kodi's date dialog (DialogNumeric.xml), today at the earliest, or None."""
    from kodyfin import marathon
    typed = xbmcgui.Dialog().numeric(1, string(WHEN_TITLE), (today + datetime.timedelta(days=6)).strftime("%d/%m/%Y"))
    try:
        day, month, year = (int(part) for part in typed.replace(" ", "").split("/"))
        return marathon.goal(minutes, today, datetime.date(year, month, day))
    except (TypeError, ValueError):
        return None


def next_air(series_id, item):
    """TMDb's next episode of a series to air, (air date, season, episode), or None: the ledger's for a series
    the household follows (kept a day, none when TMDb knows of none), else TMDb asked, 5 s at most; None
    with no TMDb key or id."""
    entry = following.load(FOLLOWING).get(series_id) or {}
    if entry.get("follow"):
        return entry.get("next")
    tmdb_id = (item.get("ProviderIds") or {}).get("Tmdb")
    key = ADDON.getSetting("tmdb_key").strip()
    if not (tmdb_id and key):
        return None
    from kodyfin import tmdb
    try:
        return tmdb.Client(key, timeout=5).next_episode(tmdb_id)
    except tmdb.TmdbError as error:
        log("Plan de maratón: TMDb: {}".format(error), xbmc.LOGWARNING)
        return None


def plan_changed(series_id, on):
    """A plan made (on) or cancelled from the series page: its button switches at once (MyVideoNav.xml's
    PagePlanOn reads Home's kodyfin.planfor, plan and planat, a second past the page's builtat), the series'
    kept pages list again, and Seguir viendo loads again, the series first or back in its place."""
    HOME.setProperty("kodyfin.planat", str(int(time.time()) + 1))
    HOME.setProperty("kodyfin.plan", "1" if on else "0")
    HOME.setProperty("kodyfin.planfor", series_id)
    forget_kept([series_id])
    HOME.setProperty("kodyfin.refresh", "{:.3f}".format(time.time()))


def unsave_copies(api, item_ids):
    """Quitar de Mi lista of a title the server has: the copies (item_ids) to stop being favourites.
    All of them, unless the title was saved from elsewhere before the server had it: that record goes
    (kodyfin.elsewhere), and the server hears only of the copies that are its favourites (one request,
    read only), as Mi lista never writes to it for a title from elsewhere."""
    from kodyfin import duplicates, elsewhere
    others = elsewhere.load(ELSEWHERE)
    if not others:
        return item_ids
    copies = api.items(item_ids, "ProviderIds", "")
    keys = {elsewhere.key(copy.get("Type"), duplicates.provider_id(copy, "Tmdb")) for copy in copies}
    if not drop_elsewhere([key for key in keys if elsewhere.has(others, key)]):
        return item_ids
    return [copy["Id"] for copy in copies if (copy.get("UserData") or {}).get("IsFavorite")]


def saved_elsewhere(item):
    """Whether a film or series the server has was saved in Mi lista from elsewhere, before the server
    had it (kodyfin.elsewhere): its page's heart is full then too."""
    if item.get("Type") not in ("Movie", "Series") or not os.path.exists(ELSEWHERE):
        return False
    from kodyfin import duplicates, elsewhere
    tmdb_id = duplicates.provider_id(item, "Tmdb")
    return bool(tmdb_id) and elsewhere.has(elsewhere.load(ELSEWHERE), elsewhere.key(item["Type"], tmdb_id))


def rated_now(item_id, server):
    """The rating a page or the end panel shows: the server's, Me gusta where kodyfin recorded Me
    gusta for a title that is a favourite anyway (kodyfin.ratings.reconcile)."""
    from kodyfin import ratings
    return ratings.reconcile(server or "", ratings.recorded(ratings.load(RATINGS), item_id))


def rate_title(api, params):
    """No me gusta, Me gusta or Me encanta (rating=down, up or love), or none: the rating taken
    back, from the end panel (Custom_1183_End.xml) and the item pages' Valorar. The skin works out
    which from what it shows, and shows it at once: kodyfin.ratefor names the title and kodyfin.rate
    says the rating (Home properties, as the heart's kodyfin.favfor and kodyfin.fav); should the
    server say no, the skin goes back to what it showed before. kodyfin.ratings.rate does the rest,
    for every copy of a film; Me encanta's favourite changes Mi lista as its heart does. Trakt
    hears of it too (kodyfin.ratings.others: queued for the service while an account is connected)."""
    from kodyfin import ratings, trakt
    item_id, after = params.get("id", ""), params.get("rating", "")
    after = ratings.NONE if after == "none" else after
    if not item_id or after not in ratings.CHOICES + (ratings.NONE,):
        return
    group, _ = copy_group(api, item_id)
    dry_run = HOME.getProperty(DRY_RUN) == "1"
    try:
        change = ratings.rate(api, item_id, after, RATINGS, MYLIST, copies=group, dry_run=dry_run,
                              log=lambda message: log("rating: " + message),
                              listeners=ratings.others(xbmcvfs.translatePath(trakt.FOLDER)))
    except jellyfin.JellyfinError:
        if HOME.getProperty("kodyfin.ratefor") == item_id:  # the skin showed it at once: back
            HOME.clearProperty("kodyfin.ratefor")
            HOME.clearProperty("kodyfin.rate")
        raise
    forget_kept(group or [item_id])
    HOME.setProperty("kodyfin.ratefor", item_id)
    HOME.setProperty("kodyfin.rate", after or "none")
    if after == ratings.DOWN and not dry_run:  # a dry run leaves today's rows as they are too
        drop_from_daily_rows(group or [item_id])
    if change.favourite is not None:  # Me encanta's favourite: Mi lista and the hearts follow
        on = "1" if change.favourite else "0"
        HOME.setProperty("kodyfin.mylist." + item_id, on)
        HOME.setProperty("kodyfin.favfor", item_id)
        HOME.setProperty("kodyfin.fav", on)
        if holds("Window.IsActive(videos) + String.IsEqual(Container.Property(kodyfin.page),mylist)"):
            xbmc.executebuiltin("Container.Refresh")


def drop_from_daily_rows(copies):
    """No me gusta: the title leaves today's recommendation rows now (Top 10, a ranking, keeps it),
    and they load again (kodyfin.watched is in their paths); the daily work leaves it out from then
    on (kodyfin.discovery)."""
    from kodyfin import ai, discovery
    data = discovery.read(DAILY_ROWS)
    changed = bool(data and discovery.without_disliked(data, copies))
    if changed:
        discovery.write(DAILY_ROWS, data)
    picked = ai.read(AI_PICKS)  # Elegidas para ti, the themed rows and the picks' reasons
    if picked and ai.without_disliked(picked, copies):
        ai.write(AI_PICKS, picked)
        changed = True
    if changed:
        HOME.setProperty("kodyfin.watched", str(xbmc.getInfoLabel("System.Time(hh:mm:ss)")))


END_STOP_WAIT = 4.0  # s the end panel's card waits at most for playback to stop


def end_open(params):
    """OK on a card of the end panel (Custom_1183_End.xml): the skin has stopped playback, and once
    Kodi has left the player the title's page opens over where the film was started from (a page of
    the video window, or Inicio), so Back returns there."""
    waited = 0.0
    while waited < END_STOP_WAIT and holds("Player.HasMedia | Window.IsActive(fullscreenvideo)"):
        xbmc.sleep(100)
        waited += 0.1
    xbmc.sleep(300)  # the window under the player is back: a page opened sooner goes under it
    if params.get("id"):
        open_page(params["id"], "series" if params.get("kind") == "series" else "")


def season_row(api, params):
    """Season tabs. Each knows its series, and the page's current season is marked, so the
    skin shows the right one before anyone moves through the tabs (MyVideoNav.xml)."""
    current = (recall("page-" + params["id"]) or {}).get("season")
    localised = texts()
    listed = []
    # The page has just fetched them, unless a mark came since (w)
    seasons = recall("seasons-" + params["id"], within=ROW_CACHE_SECONDS, after=marked_since(params))
    if seasons is None:
        seasons = api.seasons(params["id"])
    by_id = {season["Id"]: season for season in seasons}
    for index, season in enumerate(pages.season_list(seasons, localised)):
        entry = Item(season.label, str(season.count), offscreen=True)
        entry.setProperties({"id": season.id, "kind": "season", "index": str(index), "seriesid": params["id"],
                             "number": "" if season.number is None else str(season.number),  # seen_menu
                             "current": "true" if season.id == current else "",
                             "fresh": "true" if season.fresh else "",
                             "watched": "true" if season.watched else "",  # every episode watched
                             "w": str(pages.tab_width(season.label, season.count, season.fresh, season.watched)),
                             "menu": menu.describe(by_id[season.id], localised)})
        listed.append((url(action="noop"), entry, False))
    return listed


def episode_row(api, params):
    # The page fetched the season it opens on a moment ago, unless a mark came since (w)
    cached = recall("episodes-" + params["season"], within=ROW_CACHE_SECONDS, after=marked_since(params))
    items = cached if cached is not None else api.episodes(params["series"], params["season"])
    localised = texts()
    # An anime's filler and recap marks (kodyfin.filler), its module loaded only for a series that has some
    marks = (filler_series(api, params["series"]) or {}).get("marks") or {}
    if marks:
        from kodyfin import filler
        words = filler_texts()
    listed = []
    for item, episode in zip(items, pages.episodes(items, localised, api.image_url)):
        entry = Item(episode.title, episode.meta, offscreen=True)
        if episode.thumb:
            entry.setArt({"thumb": episode.thumb, "landscape": episode.thumb})
        # MyAnimeList's filler and recap flags (kodyfin.filler): the chip, and where the mark comes from
        # after the air date
        kind = marks.get(episode.id)
        chip = filler.label(kind, words) if kind else ""
        aired = localised.separator.join(part for part in (episode.aired, filler.source_text(kind, words) if kind
                                                           else "") if part)
        entry.setProperties({"id": episode.id, "kind": "episode", "plot": fit.clamp(episode.plot, *fit.EPISODE)[0],
                             "plotfull": episode.plot, "aired": aired,
                             "percent": str(episode.percent), "watched": "true" if episode.seen else "",
                             "tag": chip, "tagw": str(filler.tag_width(chip)) if chip else "",
                             "tone": episode.tone, "menu": menu.describe(item, localised)})
        tag = entry.getVideoInfoTag()
        tag.setMediaType("episode")
        tag.setPlot(episode.plot)
        if episode.resume_ticks and item.get("RunTimeTicks"):
            tag.setResumePoint(pages.seconds(episode.resume_ticks), pages.seconds(item["RunTimeTicks"]))
        listed.append((url(action="play", id=episode.id, ticks=episode.resume_ticks, ask=1), entry, False))
    return listed


# ----- Inicio's Bibliotecas and library rows, and the library grid ------------------------

GRID_PAGE = 126  # 18 rows of seven posters (21 of six beside the letters): whole rows either way;
                 # Down on the last row asks for the next page
GRID_TTL = 6 * 3600
# A grid shows posters and a line about the focused title: no plot and no streams (the item
# page has them), so its pages stay small. Width and Height give the 4K badge.
GRID_FIELDS = "Genres,ProviderIds,Width,Height"


def card_url(card):
    """The page a card opens; a series page starts its requests early (page_url)."""
    return page_url(card.item_id, "series" if card.kind == "series" else "")


LIBRARY_NEWEST = 6  # a tile asks for its library's newest few: three to name, one with a backdrop


def title_counts(api):
    """{library id: its titles}, a film or series in two copies counting once, as the library's
    grid counts them (kodyfin.grid); {} until the service has built the server index."""
    import sqlite3

    from kodyfin import serverindex
    index = serverindex.open_ready(SERVER_INDEX, api)
    if not index:
        return {}
    try:
        return index.title_counts()
    except sqlite3.Error as error:
        log("server index: {}".format(error), xbmc.LOGWARNING)
        return {}
    finally:
        index.close()


def libraries_row(api, params):
    """Bibliotecas on Inicio: a tile per library in server order, movies and series together,
    never Estrenos cine. One request each gives the library's newest titles: the tile shows the
    newest backdrop, its name (in lines, fit.tile_name) and count; the hero its name, count and
    "Lo último: …". The count is its grid's, one per title, from the server index; until there is
    one, the server's count of its items. Property path opens the library's grid; rowpath names
    the library's row of newest items, which Home.xml shows after Bibliotecas, but for the
    library Novedades en pelis already shows. A library left out of Inicio in Ajustes has
    neither (the setting hidden_libraries)."""
    from kodyfin import preferences
    shown = rows.shown_libraries(cached_views(api), preferences.hidden_ids(ADDON.getSetting("hidden_libraries")))
    with_row = rows.library_rows(shown)
    counts = title_counts(api)

    def newest(library):
        sort_by, sort_order = rows.sort_params("added", library.kind)
        try:
            return api.library_items(library.id, rows.ITEM_TYPES[library.kind], limit=LIBRARY_NEWEST,
                                     sort_by=sort_by, sort_order=sort_order, fields="",
                                     image_types="Backdrop", total=library.id not in counts)
        except jellyfin.JellyfinError as error:
            log("{}: {}".format(library.name, error), xbmc.LOGWARNING)
            return [], None

    localised = texts()
    listed = []
    for library, (items, total) in zip(shown, jobs.each(newest, shown, at_once=6)):
        total = counts.get(library.id, total)
        name = fit.tile_name(library.name)
        path = url(page="library", id=library.id)
        entry = Item(library.name, offscreen=True)
        backdrop = next((item for item in items if item.get("BackdropImageTags")), None)
        if backdrop:
            tag = backdrop["BackdropImageTags"][0]
            landscape = api.image_url(backdrop["Id"], "Backdrop", tag, index=0, **present.LANDSCAPE)
            entry.setArt({"landscape": landscape, "thumb": landscape,
                          "fanart": api.image_url(backdrop["Id"], "Backdrop", tag, index=0, **present.BACKDROP)})
        titles = [present.clean_title(item.get("Name"), item.get("ProductionYear"))[0] for item in items]
        plot, lines = latest_text(titles, localised)
        entry.setProperties({
            "id": library.id, "kind": "library", "path": path,
            "rowpath": url(row="library", id=library.id, kind=library.kind) if library in with_row else "",
            "name1": name[0] if name else "", "name2": name[1] if len(name) > 1 else "",
            "count": present.count_text(total, localised) if total is not None else "",
            "meta": present.library_meta(library.kind, total, localised) if total is not None else "",
            "plot": plot, "plotlines": lines,
            "tone": present.tone({"Id": library.id}),
            "titlesize": present.title_size(library.name),
        })
        listed.append((path, entry, True))
    return listed


def library_row(api, params):
    """A library's row on Inicio: its newest items as posters, like Novedades, one card per
    film or series (4K when any copy is) once the service has built the server index. OK opens
    their page."""
    kind = params.get("kind")
    if kind not in rows.ITEM_TYPES:
        return []
    from kodyfin import serverindex
    index = serverindex.open_ready(SERVER_INDEX, api)  # None until the service has built it
    try:
        sort_by, sort_order = rows.sort_params("added", kind)
        items, _ = api.library_items(params["id"], rows.ITEM_TYPES[kind], limit=LIMIT + (SPARE if index else 0),
                                     sort_by=sort_by, sort_order=sort_order)
        items, badged = merge_copies(index, items, LIMIT)
    finally:
        if index:
            index.close()
    dark = dark_logos(api, items)  # the hero shows their clear logos
    localised = texts()
    marks = Marks(api)
    listed = []
    for item in items:
        card = present.card(item, localised, api.image_url, dark_logos=dark, is4k=item.get("Id") in badged)
        listed.append((card_url(card), card_item(card, menu.describe(item, localised), marks.of(item)), True))
    return listed


def grid_item(card, letter=""):
    """A poster of the grid: lighter than card_item, as a grid holds hundreds. letter: where the
    jump by letter files it, so the letters show the focused poster's."""
    from kodyfin import grid
    item = Item(card.title, offscreen=True)
    if card.art.get("poster"):
        item.setArt({"poster": card.art["poster"]})
    item.setProperties({"id": card.item_id, "kind": card.kind, "meta": card.meta, "rating": card.rating,
                        "tone": card.tone, "postertitle": "true" if card.poster_title else "",
                        "is4k": "true" if card.is4k else "", "watched": "true" if card.watched else "",
                        "letter": letter, "letterindex": str(max(0, grid.LETTERS.find(letter)))})
    return item


# ----- the library grid and the genre grids: sort, filters and jump by letter (mockups 30 to 32) -----

GRID_SORTS = os.path.join(PROFILE, "grid_sorts.json")  # each library's sort (kodyfin.grid)
GRID_GENRES = 30  # rows of the Género panel after Todos (MyVideoNav.xml)
COUNT_OF, ALL_GENRES, GENRE_HINT, GENRE_HINT_NONE, UNWATCHED_NAME, BOTH = 30200, 30201, 30202, 30203, 30204, 30205


def grid_url(pairs):
    return BASE + "?" + urllib.parse.urlencode(pairs)


def grid_page(handle, api, params):
    """The library grid (?page=library&id=..), the rail's Películas and Series (?page=library&kind=..:
    every library of that kind in one grid) and the genre grids (?page=genre&name=..&kind=..):
    one poster per title, a bar of pills to sort and filter, and the jump by letter while sorted
    by title (kodyfin.grid, MyVideoNav.xml). A library grid's railplace (its kind) marks Películas
    or Series on the rail, wherever it was opened from.

    The URL says what the grid shows (sort, unwatched, uhd, genre, at): each pill opens its own
    URL, which Kodi keeps in its history, so Back from an item page comes back to it. The titles
    come from the server index, worked out once per URL and kept in the profile with the posters
    fetched so far: Down on the last row (action=more) asks for one page more and Kodi refreshes
    the same path, which keeps the poster in focus. A title in several libraries is one poster
    (kodyfin.grid.titles), its copy the one to play. Without a whole index a library grid pages
    the server as before, its filters applied there; Películas and Series then page the largest
    library of their kind (rows.rail_library), as merging the others' copies needs the index; a
    genre grid shows nothing."""
    from kodyfin import grid
    genre_scope = params.get("page") == "genre"
    every = not genre_scope and not params.get("id")  # the rail's Películas, Series, Anime or Documentales
    show = ""  # Anime's and Documentales' pill: Todo (""), Películas (movies) or Series (shows)
    if genre_scope:
        name = params.get("name") or ""
        kind = params.get("kind") if params.get("kind") in rows.ITEM_TYPES else "movies"
        library, title, scope = None, name, "genre:{}|{}".format(name, kind)
        base = [("page", "genre"), ("name", name), ("kind", kind)]
    elif every:
        kind = params.get("kind") if params.get("kind") in RAIL_GRIDS else "movies"
        if kind in grid.CATEGORIES and params.get("show") in rows.ITEM_TYPES:
            show = params["show"]
        library, name, title, scope = None, "", rail_grid_title(kind), "all:" + kind
        base = [("page", "library"), ("kind", kind)]
    else:
        library = next((lib for lib in rows.libraries(cached_views(api)) if lib.id == params.get("id")), None)
        if not library:
            return []
        name, kind, title, scope = "", library.kind, library.name, library.id
        base = [("page", "library"), ("id", library.id)]
    # What the grid keeps goes by the libraries Películas and Series leave out too (Ajustes), so a new
    # choice is never served what the last one worked out; the sort stays the grid's
    left_out = grid_left_out(api, kind) if every else []
    kept_scope = scope + ("|" + show if show else "") + ("|without:" + ",".join(left_out) if left_out else "")
    opened = params.get("t", "")
    pills = list(base)  # Todo, Películas and Series: the same grid, its sort and filters kept
    if show:
        base.append(("show", show))
    base.append(("t", opened))

    state = grid.parse(params, grid.remembered_sorts(GRID_SORTS).get(scope))
    if kind == "shows" or show == "shows":
        state = state._replace(uhd=False)  # no series is 4K
    if params.get("sort") in grid.SORTS:
        grid.remember_sort(GRID_SORTS, scope, state.sort)
    key = "|".join((kept_scope, opened, grid.key(state)))
    cached = recall("grid") or {}
    if cached.get("key") != key or not 0 <= time.time() - cached.get("time", 0) < GRID_TTL:
        if grid_again(cached, kept_scope, grid.key(state)):
            # The same grid in another opening (Bibliotecas again after a film): what the last one
            # worked out and the posters it fetched serve again, from its first page, with no index
            # query and no request (some 0.5 s on the PC, the request most of it)
            cached = dict(cached, shown=GRID_PAGE, key=key, opening=kept_scope + "|" + opened)
            kept = dict(cached)
            # The page more (more) goes by this opening's key: kept once Kodi has the listing
            AFTER_LISTING.append(lambda: remember("grid", kept))
        else:
            previous = cached if cached.get("opening") == kept_scope + "|" + opened else {}
            cached = grid_titles(api, library, name, kind, state, previous, every=every, left_out=left_out,
                                 show=show)
            if cached is None:
                if genre_scope or kind in grid.CATEGORIES:  # both need the index to know their titles
                    log("{} grid: the server index is not ready yet".format(kind), xbmc.LOGWARNING)
                    return []
                cached = server_grid()
            cached.update(key=key, time=time.time(), opening=kept_scope + "|" + opened, scope=kept_scope,
                          state=grid.key(state))
    if every and cached["mode"] == "server":
        library = largest_library(api, kind, left_out)  # no whole index yet: one library, as the server pages it
        if not library:
            return []
    fill_grid(api, library, state, cached)

    localised = texts()
    total = present.count_text(cached["total"], localised)
    count = string(COUNT_OF).format(count=present.count_text(cached["count"], localised), total=total) \
        if state.filtered else total
    properties = {
        "page": "library", "title": title, "kind": kind, "libraryid": library.id if library else scope,
        "count": count, "eyebrow": "{} · {}".format(title, count).upper(), "listed": str(cached["listed"]),
        "sort": state.sort, "sortindex": str(grid.SORTS.index(state.sort)),
        "unwatched": "1" if state.unwatched else "", "uhd": "1" if state.uhd else "", "genre": state.genre,
        "filtered": "1" if state.filtered else "", "uhdfilter": "1" if kind == "movies" else "",
        "moreurl": url(action="more", key=key),
        "gridurl.unwatched": grid_url(base + grid.query(state, unwatched=not state.unwatched, at="")),
        "gridurl.uhd": grid_url(base + grid.query(state, uhd=not state.uhd, at="")),
        "gridurl.clear": grid_url(base + grid.query(state, unwatched=False, uhd=False, genre="", at="")),
        # The skin adds the sort's name, or the letter
        "gridurl.sort": grid_url(base + grid.query(state, sort="", at="") + [("sort", "")]),
        "gridurl.at": grid_url(base + grid.query(state, at="") + [("at", "")]),
    }
    if cached.get("letters") is not None:  # the letters there are titles for; the others are dimmed
        for letter in grid.LETTERS:
            properties["lc." + (letter if letter != grid.OTHER else "0")] = \
                "quiet" if letter in cached["letters"] else "separator"
        properties["letters"] = "1"
    if cached.get("genres") is not None:
        properties.update(genre_panel(base, state, cached, localised))
    if not genre_scope:
        properties["railplace"] = kind
    if kind in grid.CATEGORIES:  # Todo, Películas, Series (GridIncludes.xml's 8303, 8301, 8302)
        properties.update({"mixed": "1", "kind": show or "all", "uhdfilter": "" if show == "shows" else "1",
                           "hasmovies": "1", "hasshows": "1"})
        for choice, value in (("all", ""), ("movies", "movies"), ("shows", "shows")):
            properties["gridurl." + choice] = grid_url(pills + ([("show", value)] if value else []) + [("t", opened)]
                                                       + grid.query(state, uhd=state.uhd and value != "shows", at=""))
    if genre_scope:
        # Películas or Series: the same genre among the other kind's titles, in its own sort
        properties["genrepage"] = name
        for other in rows.ITEM_TYPES:
            choice = [("page", "genre"), ("name", name), ("kind", other), ("t", opened)]
            properties["gridurl." + other] = grid_url(
                base + grid.query(state, at="") if other == kind
                else choice + grid.query(state, sort="", uhd=False, genre="", at=""))
        properties["has" + kind] = "1"
        if cached.get("other"):
            properties["has" + ("shows" if kind == "movies" else "movies")] = "1"
    publish(handle, properties)
    category(handle, title)

    badged = set(cached.get("4k") or ())
    listed = []
    for item in cached["items"][:cached["shown"]]:
        card = present.card(item, localised, api.image_url, is4k=item.get("Id") in badged)
        letter = grid.letter_of(grid.order_key(item.get("Name")))
        # from=grid: Back from these pages comes to the grid's poster (MyVideoNav.xml, 9902)
        listed.append((card_url(card) + "&from=grid", grid_item(card, letter), True))
    return listed


def largest_library(api, kind, left_out=()):
    """Películas' or Series' grid while the server index is not whole (none merges the libraries' copies
    then): the largest library of that kind Inicio's Bibliotecas shows (rows.rail_library), paged by the
    server; none Ajustes takes out of the grid (left_out) while another is left."""
    from kodyfin import preferences
    hidden = preferences.hidden_ids(ADDON.getSetting("hidden_libraries")) + list(left_out)
    return rows.rail_library(cached_views(api), kind, hidden, title_counts(api))


# The rail's grids of every library (?page=library&kind=..): their titles, and the setting that leaves
# libraries out of each (Ajustes › Inicio: Bibliotecas en Películas, en Series, en Anime, en Documentales)
RAIL_GRIDS = ("movies", "shows", "anime", "docs")
RAIL_GRID_TITLES = {"anime": 31981, "docs": 31982}  # the skin's strings, as the rail names them
GRID_LEFT_OUT = {"movies": "grid_left_out", "shows": "grid_left_out", "anime": "anime_left_out",
                 "docs": "docs_left_out"}


def rail_grid_title(kind):
    if kind in RAIL_GRID_TITLES:
        return xbmc.getLocalizedString(RAIL_GRID_TITLES[kind])
    return string(MOVIES_PILL if kind == "movies" else SHOWS_PILL)


def grid_left_out(api, kind):
    """The libraries Ajustes takes out of the rail's grid of this kind (Películas' and Series' of their
    kind, Anime's and Documentales' of both), sorted, those the server still has only."""
    from kodyfin import preferences
    chosen = set(preferences.hidden_ids(ADDON.getSetting(GRID_LEFT_OUT[kind])))
    return sorted(library.id for library in rows.libraries(cached_views(api))
                  if library.id in chosen and (library.kind == kind or kind not in rows.ITEM_TYPES)) if chosen else []


def grid_again(cached, scope, state_key):
    """Whether the grid kept (grid.json) is this one in another opening and still good: the same
    library or genre, sort, filters and letter, worked out from the server index, recently and after
    the last mark or sync (kodyfin.pagecache's ROW_MAX_AGE and its epochs), so its posters' marks and
    what Sin ver leaves out are as they are now."""
    made = cached.get("time") or 0
    if cached.get("mode") != "index" or cached.get("scope") != scope or cached.get("state") != state_key:
        return False
    return 0 <= time.time() - made < pagecache.ROW_MAX_AGE and made > max(pagecache.epochs(fastpage.folder()))


def grid_titles(api, library, genre, kind, state, previous, every=False, left_out=(), show=""):
    """What a grid's URL asks for, worked out from the server index: the titles in order from
    its letter on, the counts, the letters there are titles for and the Género panel's rows.
    previous: the state of the URL before, of the same grid, whose watched ids and posters serve
    again. every: every library of the kind (Películas, Series), whose copies are all there, so a
    4K one marks its title with no other query; left_out: the libraries Ajustes takes out of them,
    whose copies go as a hidden library's do, so a title another library has shows from that copy;
    show: Anime's and Documentales' films or series alone (kind anime or docs: kodyfin.grid.CATEGORIES).
    None without a whole index, or for a library the index does not have yet."""
    import sqlite3

    from kodyfin import genres, grid, serverindex
    index = serverindex.open_ready(SERVER_INDEX, api)
    if not index:
        return None
    item_types = [rows.ITEM_TYPES[show or kind]] if (show or kind) in rows.ITEM_TYPES else list(rows.ITEM_TYPES.values())
    item_type = item_types[0]
    other = False
    try:
        if every:
            copies, groups_4k = [row for each in item_types for row in index.grid_copies(each, every=True)], ()
        elif library:
            copies = index.grid_copies(item_type, library=library.id)
            groups_4k = index.groups_4k({row[7] for row in copies}) if copies and kind == "movies" else ()
        else:
            copies = index.grid_copies(item_type, raw_genres=[raw for raw in index.raw_genres(item_type)
                                                              if genres.name(raw) == genre])
            groups_4k = ()
            other_type = rows.ITEM_TYPES["shows" if kind == "movies" else "movies"]
            other = any(genres.name(raw) == genre for raw in index.raw_genres(other_type))
    except sqlite3.Error as error:
        log("server index: {}".format(error), xbmc.LOGWARNING)
        return None
    finally:
        index.close()
    if (library or every) and not copies:
        return None
    hidden = rows.hidden_ids(cached_views(api)) | set(left_out)
    if kind in grid.CATEGORIES:  # Anime, Documentales: the titles one of whose shown copies is of it
        named = set().union(*(rows.named_ids(cached_views(api), word) for word in grid.CATEGORIES[kind][0]))
        wanted = grid.category_groups([row for row in copies if row[1] not in hidden], kind, named)
        copies = [row for row in copies if row[7] in wanted]
    found = grid.titles(copies, groups_4k, hidden, genre=genre or None)
    played = previous.get("played")
    if state.unwatched and played is None:
        try:
            played = [item_id for each in item_types
                      for item_id in api.played_ids(each, library.id if library else None)]
        except jellyfin.JellyfinError as error:
            log("grid: what was watched: {}".format(error), xbmc.LOGWARNING)
    played = set(played or ())
    left = grid.matching(found, state.unwatched, state.uhd, state.genre, played)
    order = grid.ordered(left, state.sort)
    letters = grid.first_positions(order) if state.sort == "title" else None
    window = order[(letters or {}).get(state.at, 0):]
    total, counts = grid.genre_counts(found, state.unwatched, state.uhd, played, skip=genre or None)
    made = {"mode": "index", "ids": [title.id for title in window], "4k": [title.id for title in window if title.is4k],
            "total": len(found), "count": len(left), "listed": len(window), "genres": counts, "genretotal": total,
            "letters": "".join(sorted(letters)) if letters is not None else None, "other": other,
            "items": [], "next": 0, "shown": GRID_PAGE,
            # Posters fetched for the URL before serve again: a filter often keeps most of them
            "reuse": {item["Id"]: item for item in previous.get("items") or () if item.get("Id")}}
    if state.unwatched or previous.get("played") is not None:
        made["played"] = sorted(played)
    return made


def server_grid():
    """A library grid without a whole server index: the server's pages in the server's order,
    with Sin ver, 4K and Género applied there. No letters, and no Género panel to pick from."""
    return {"mode": "server", "items": [], "total": None, "count": None, "listed": 0, "shown": GRID_PAGE,
            "letters": None, "genres": None}


def fill_grid(api, library, state, cached):
    """Fetch the posters the grid shows and does not have yet; keep the grid in the profile."""
    from kodyfin import discovery
    wanted = cached["shown"] - len(cached["items"])
    if cached["mode"] == "index":
        reuse = cached.pop("reuse", None) or {}
        if wanted > 0 and cached["next"] < len(cached["ids"]):
            chunk = cached["ids"][cached["next"]:cached["next"] + wanted]
            found = {item_id: reuse[item_id] for item_id in chunk if item_id in reuse}
            missing = [item_id for item_id in chunk if item_id not in found]
            if missing:
                found.update((item["Id"], item) for item in api.items(missing, GRID_FIELDS, "Primary"))
            cached["items"].extend(discovery.in_order(list(found.values()), chunk))
            cached["next"] += len(chunk)
            if cached["next"] >= len(cached["ids"]):
                cached["listed"] = len(cached["items"])  # what the server still has of them
        elif not reuse:
            return
        remember("grid", cached)
        return
    first = cached["count"] is None
    gap = rows.missing(len(cached["items"]), cached["shown"], cached["count"])
    if not gap and not first:
        return
    sort_by, sort_order = rows.sort_params(state.sort, library.kind)
    item_type = rows.ITEM_TYPES[library.kind]
    page, count = api.library_items(library.id, item_type, start=len(cached["items"]),
                                    limit=gap[1] if gap else GRID_PAGE, sort_by=sort_by, sort_order=sort_order,
                                    fields=GRID_FIELDS, image_types="Primary", total=first,
                                    unplayed=state.unwatched, only_4k=state.uhd,
                                    genres=discovery.server_names(state.genre) if state.genre else ())
    cached["items"].extend(page)
    if first:
        cached["count"] = count if count is not None else len(page)
        cached["total"] = cached["count"]
        if state.filtered:  # the library's own total, for "412 de 5.214"
            cached["total"] = api.library_items(library.id, item_type, limit=0, fields="", image_types="",
                                                total=True)[1] or cached["count"]
    cached["listed"] = cached["count"]
    remember("grid", cached)


def genre_panel(base, state, cached, localised):
    """The Género panel's rows as container properties (kodyfin.g0 to g30: name, .n its count,
    .url what picking it opens), Todos first; the genre in use stays even with none left."""
    from kodyfin import grid
    counts = list(cached["genres"])[:GRID_GENRES]
    if state.genre and state.genre not in [genre for genre, _ in counts]:
        counts = counts[:GRID_GENRES - 1] + [(state.genre, 0)]
        counts.sort(key=lambda pair: (grid.order_key(pair[0]), pair[0]))
    others = ([string(UNWATCHED_NAME)] if state.unwatched else []) + (["4K"] if state.uhd else [])
    if len(others) > 1:
        hint = string(GENRE_HINT).format(filters=string(BOTH).format(first=others[0], second=others[1]))
    else:
        hint = string(GENRE_HINT).format(filters=others[0]) if others else string(GENRE_HINT_NONE)
    shown = [("", string(ALL_GENRES), cached["genretotal"])] + [(genre, genre, count) for genre, count in counts]
    properties = {"genres": "1" if counts else "", "genrehint": hint, "genreindex": "0"}
    for number, (genre, label, count) in enumerate(shown):
        properties["g{}".format(number)] = label
        properties["g{}.n".format(number)] = present.count_text(count, localised)
        properties["g{}.url".format(number)] = grid_url(base + grid.query(state, genre=genre, at=""))
        if genre == state.genre:
            properties["genreindex"] = str(number)
    return properties


def more(params):
    """Down on the grid's last row: one page more, if the grid has it. A grid listed again from what
    it kept (Back to it after another grid was opened) may find grid.json another grid's: it is made
    again for this opening, and the next Down pages on."""
    state = recall("grid")
    if not state or state.get("key") != params.get("key"):
        if pagecache.key(pagecache.parse(xbmc.getInfoLabel("Container.FolderPath").partition("?")[2])):
            forget_listing(xbmc.getInfoLabel("Container.FolderPath"))
            xbmc.executebuiltin("Container.Refresh")
        return
    if state.get("listed") is not None and state["shown"] >= state["listed"]:
        return
    state["shown"] += GRID_PAGE
    remember("grid", state)
    forget_listing(xbmc.getInfoLabel("Container.FolderPath"))  # it lists one page more now
    xbmc.executebuiltin("Container.Refresh")


# ----- pages ----------------------------------------------------------------------

BUTTON_PLACES = 8  # MyVideoNav.xml's places in a page's row of buttons
BUTTON_ICONS = {"resume": "play", "restart": "restart", "play": "play", "trailer": "trailer", "version": "versions",
                "next": "play", "seen": "seen", "unseen": "seen", "seenmenu": "seen", "more": "more",
                "mylist": "heart", "rate": "rate", "recap": "recap", "marathon": "plan"}
# The rows of buttons (MyVideoNav.xml): a place's id is its row's and its number (8040 the fourth of
# the movie page's); Valorar takes the place's id and 0, or 90 when the row goes round
BUTTON_ROWS = {"movie": 8000, "series": 8100}

def play_url(page, ticks):
    """Play the page's film: its best version, which may be another library's copy."""
    params = {"action": "play", "id": getattr(page, "play_id", None) or page.item_id, "ticks": ticks}
    if getattr(page, "play_source", ""):
        params["source"] = page.play_source
    return url(**params)


BUTTON_ACTIONS = {
    "resume": lambda page: play_url(page, page.resume_ticks),
    "restart": lambda page: play_url(page, 0),
    "play": lambda page: play_url(page, 0),
    "trailer": lambda page: url(action="trailer", video=page.trailer),
    "version": lambda page: url(action="version", id=page.item_id),
    "next": lambda page: url(action="play", id=page.next_episode_id, ticks=page.next_ticks, ask=0),
    # Marcar como vista and no vista: the skin adds played=1 or played=0, as the button says now
    # (MyVideoNav.xml, PageSeen), as it switches at once
    "seen": lambda page: url(action="watched", id=page.item_id),
    "unseen": lambda page: url(action="watched", id=page.item_id),
    "seenmenu": lambda page: url(action="seenmenu", id=page.item_id),
    # Mi lista: the skin adds on=1 or on=0, as its heart is empty or full (MyVideoNav.xml, PageInList)
    "mylist": lambda page: url(action="mylist", id=page.item_id),
    # Valorar opens its three in the row's place; each adds its rating (EndIncludes.xml, RateTray)
    "rate": lambda page: url(action="rate", id=page.item_id),
    "more": lambda page: url(action="noop"),  # the skin opens the panel (MyVideoNav.xml, PlotPanel)
    # The skin opens the dialog itself (Includes.xml, PageRecapSlot); this is its way from Python
    "recap": lambda page: url(action="recap", id=page.item_id),
    # Plan de maratón: from the episode Seguir con names (marathon_plan)
    "marathon": lambda page: url(action="marathon", id=page.item_id, start=page.next_episode_id or ""),
}


def gemini_key():
    return ADDON.getSetting("gemini_key").strip()


def with_recap(page, item, buttons):
    """The page's buttons with Ponme al día (mockup 115) right after the ones that play, when there is
    something to tell and a Gemini key: a film in progress with text subtitles (a film seen whole and
    watched again needs none), a series begun with a next episode."""
    if not gemini_key():
        return buttons
    if page.kind == "movie":
        from kodyfin import recap
        wanted = (page.resume_ticks and not any(button.kind == "unseen" for button in buttons)
                  and recap.has_text(item))
        after = ("resume", "restart")
    else:
        wanted = any(button.kind == "next" for button in buttons) and bool(
            page.next_ticks or ((item.get("UserData") or {}).get("PlayedPercentage") or 0) > 0)
        after = ("next",)
    if not wanted:
        return buttons
    place = max(index for index, button in enumerate(buttons) if button.kind in after) + 1
    return buttons[:place] + [pages.Button("recap", string(RECAP), "")] + buttons[place:]


def plan_of(series_id, today=None):
    """The plan of Plan de maratón (kodyfin.marathon) when it is this series' and its last day has not
    passed, else None."""
    from kodyfin import marathon
    plan = marathon.load(MARATHON)
    if not plan or plan["series"] != series_id or marathon.last_day(plan) < (today or datetime.date.today()):
        return None
    return plan


def with_plan(page, item, buttons):
    """A series page's buttons with Plan de maratón before Marcar como vista, while something is left to
    watch: labelled as whether a plan of this series runs, the other label padding it, so the button keeps
    its width as a plan starts or ends in place (PlanIncludes.xml)."""
    from kodyfin import marathon
    if page.kind != "series" or not page.next_episode_id:
        return buttons
    planned = plan_of(page.item_id) is not None
    unplayed = (item.get("UserData") or {}).get("UnplayedItemCount")
    if not planned and unplayed is not None and unplayed < marathon.MIN_LEFT:
        return buttons
    label, other = (string(PLAN_ON), string(PLAN)) if planned else (string(PLAN), string(PLAN_ON))
    place = next((index for index, button in enumerate(buttons) if button.kind == "seenmenu"), len(buttons))
    return buttons[:place] + [pages.Button("marathon", label, "", (other,))] + buttons[place:]


def open_recap(title_id, title="", logo=""):
    """Ponme al día (mockup 116): the dialog opens at once on its busy dots, and service.kodyfin fills it
    as its onload asks (NotifyAll), with the recap kept for where the title was left, or a new one."""
    values = (("want", title_id), ("title", title), ("logo", logo), ("point", ""), ("text", ""), ("lines", ""),
              ("message", ""), ("for", ""), ("state", "loading"))
    for key, value in values:
        if value:
            HOME.setProperty("kodyfin.recap." + key, value)
        else:
            HOME.clearProperty("kodyfin.recap." + key)
    xbmc.executebuiltin("ActivateWindow({})".format(RECAP_DIALOG))


def item_page(handle, api, params):
    page, item, episode_index = build_page(api, params)
    return list_page(handle, api, page, item, episode_index)


def build_page(api, params):
    """A series' seasons and next episode go out with the item when the link says "series",
    else as soon as the item says so; the page waits once for all of them. Those fastpage.ahead
    asked for before the router loaded are taken from there."""
    early = {}
    if params.get("kind") == "series":
        early = {"id": params["id"],
                 "seasons": fastpage.taken("seasons", params["id"]) or jobs.Job(api.seasons, params["id"]),
                 "next": fastpage.taken("next", params["id"]) or jobs.Job(api.next_episode, params["id"])}
    asked = fastpage.taken("item", params["id"])
    item = asked.result() if asked else api.item(params["id"])
    if item.get("Type") == "Episode" and item.get("SeriesId"):
        item = api.item(item["SeriesId"])
    if item.get("Type") == "Movie" and "copies" not in early:
        group, libraries = copy_group(api, item["Id"])
        if group:
            early.update(copies=jobs.Job(api.copies, group), group=group, libraries=libraries)
    if item.get("Type") == "Series" and early.get("id") != item["Id"]:
        early = {"id": item["Id"], "seasons": jobs.Job(api.seasons, item["Id"]),
                 "next": jobs.Job(api.next_episode, item["Id"])}
    dark = dark_logos(api, [item])
    remember("item-" + item["Id"], item)
    if item.get("Type") == "Series":
        seasons = early["seasons"].result()
        remember("seasons-" + item["Id"], seasons)
        next_episode = early["next"].result()
        # Saltar episodios de relleno: Seguir con past the filler after the last episode seen (mockup 122)
        swapped, skipped = past_filler(api, [next_episode] if next_episode else [])
        next_episode = swapped[0] if swapped else next_episode
        page = pages.series_page(item, seasons, next_episode, texts(), api.image_url, dark,
                                 skipped=filler_texts().skipped if skipped else "")
        episode_index = 0
        if page.current_season:
            asked = fastpage.taken("episodes", page.current_season)
            season = asked.result() if asked else api.episodes(item["Id"], page.current_season)
            remember("episodes-" + page.current_season, season)
            ids = [episode["Id"] for episode in season]
            episode_index = ids.index(page.next_episode_id) if page.next_episode_id in ids else 0
    else:
        copies = in_group_order(early["copies"].result(), early["group"]) if "copies" in early else ()
        page = pages.movie_page(item, texts(), api.image_url, dark, copies=copies,
                                library_of=early.get("libraries"))
        episode_index = 0
    if not page.in_list and saved_elsewhere(item):  # saved in Mi lista before the server had it
        page.in_list = True
    return page, item, episode_index


def list_page(handle, api, page, item, episode_index):
    coming, reference = ("", "")
    if page.kind == "series":  # Próximamente (mockup 84): in the plot's first line
        marks = Marks(api)
        if marks.ledger:
            coming, reference = following.upcoming(marks.ledger.get(page.item_id), marks.today, marks.words)
    box = (fit.SERIES_SHORT if coming else fit.SERIES) if page.kind == "series" else fit.MOVIE
    plot, cut = fit.clamp(page.plot, *box)
    buttons = with_plan(page, item, with_recap(page, item, list(page.buttons))) + (
        [pages.Button("more", string(READ_MORE), "")] if cut else [])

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
        # Mi lista's heart, full while the title is in it (any copy of a film)
        "inlist": "true" if page.in_list else "",
        "upcoming": coming, "upcomingref": reference,
        # Valorar: the rating given, Me gusta told from Me encanta by kodyfin's record (a favourite
        # saved in Mi lista apart from it)
        "rated": rated_now(page.item_id, page.rated),
        # When it was built: a Seguir con switched in place before (next_in_place) gives way to its own
        "builtat": str(int(time.time())),
    }
    # Marcar como vista and no vista switch at once (PageSeenSlot): the film page has both labels,
    # padded to one width (kodyfin.pages), and says whether the film is watched; the series page's
    # button opens a menu and keeps its one label
    seen = next((button for button in buttons if button.kind in ("seen", "unseen", "seenmenu")), None)
    if seen and seen.kind == "seenmenu":
        label = pages.button_text(seen.label, seen.value)
        # played: its menu opens without asking the server (seen_menu)
        properties.update(seenlabel=label, unseenlabel=label, seenname=seen.label, unseenname=seen.label,
                          played="true" if (item.get("UserData") or {}).get("Played") else "")
    elif seen:
        mark_seen, mark_unseen = (seen.label, seen.alike[0]) if seen.kind == "seen" else (seen.alike[0], seen.label)
        properties.update(seentoggle="true", played="true" if seen.kind == "unseen" else "",
                          seenlabel=pages.button_text(mark_seen, "", (mark_unseen,)),
                          unseenlabel=pages.button_text(mark_unseen, "", (mark_seen,)),
                          seenname=mark_seen, unseenname=mark_unseen)
    plan = next((button for button in buttons if button.kind == "marathon"), None)
    if plan:
        # Plan de maratón's two labels, padded to one width (PlanIncludes.xml), and whether a plan runs:
        # a press switches it at once through Home's kodyfin.planfor, plan and planat (marathon_plan)
        off, on = string(PLAN), string(PLAN_ON)
        properties.update(planned="true" if plan.label == on else "",
                          planlabel=pages.button_text(off, "", (on,)), planonlabel=pages.button_text(on, "", (off,)),
                          planname=off, planonname=on)
    if page.kind == "series":
        properties.update(season=page.current_season or "", seasonindex=str(page.season_index),
                          episodeindex=str(episode_index),
                          tabw=str(max([pages.tab_width(s.label, s.count, s.fresh, s.watched)
                                        for s in page.seasons] or [0])))
        # The season tabs mark the current one (season_row). Never touch a window from here:
        # while Kodi waits for this listing it can hold the GUI lock, and the call would hang.
        remember("page-" + item["Id"], {"season": page.current_season})
    # The buttons are Kodi buttons sized to their label (MyVideoNav.xml), up to seven. When their
    # labels do not fit, all but the first go round, and the line below names the focused one with
    # its value (name, note)
    buttons = buttons[:BUTTON_PLACES]
    properties["round"] = "true" if pages.round_buttons(buttons) else ""
    # Where Valorar is, so its three give it the focus back: its place's control, labelled or round
    place = next((index for index, button in enumerate(buttons, 1) if button.kind == "rate"), None)
    if place:
        properties["rateid"] = "{}{}".format(BUTTON_ROWS[page.kind] + 10 * place, "90" if properties["round"] else "0")
    for index, button in enumerate(buttons, 1):
        properties["b{}".format(index)] = pages.button_text(button.label, button.value, button.alike)
        properties["b{}name".format(index)] = button.label
        properties["b{}note".format(index)] = button.value
        properties["b{}icon".format(index)] = BUTTON_ICONS[button.kind]
        properties["b{}action".format(index)] = BUTTON_ACTIONS[button.kind](page)
    publish(handle, properties)
    category(handle, page.title)

    # One listed item: the page's own, for the item menu (ListItem.Property(menu)) and for
    # the progress bar, which Kodi draws only from a resume point, not from a property.
    entry = Item(page.title, offscreen=True)
    entry.setProperties({"id": page.item_id, "kind": page.kind, "page": page.kind,
                         "menu": menu.describe(item, texts(), page=page)})
    runtime = pages.seconds(item.get("RunTimeTicks"))
    if page.resume_ticks and runtime:
        entry.getVideoInfoTag().setResumePoint(pages.seconds(page.resume_ticks), runtime)
    return [(url(action="noop"), entry, False)]


# ----- actions --------------------------------------------------------------------

def menu_item(label, icon, value=""):
    entry = xbmcgui.ListItem(label, value, offscreen=True)  # Kodi's own: a dialog's option
    entry.setProperty("icon", icon)
    return entry


def ask(heading, options, eyebrow="", resume=None, progress="", where="", mark="", hint=""):
    """Our menus: Kodi's select dialog in its detailed form, which the skin draws like mockups 10 and 15.

    options: [(label, icon, value)]. resume: (position, runtime) in seconds for the question
    where to start; the skin draws its bar from the first option. where: a title not here's line of
    where to watch it, after the mark of its app (kodyfin.providers.mark: netflix, prime, disney,
    other), mockup L32; hint: the line under the options instead of Atrás para cerrar. Returns the
    index picked, or None.
    """
    header = {"eyebrow": eyebrow, "progress": progress, "where": where, "mark": mark if where else "",
              "hint": hint}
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


def play(params):
    if not holds("System.HasAddon({})".format(JELLYCON)):
        HOME.clearProperty("kodyfin.switching")  # the service's cover for the next episode: none comes
        xbmcgui.Dialog().notification("Kodyfin", string(NO_JELLYCON), xbmcgui.NOTIFICATION_WARNING)
        return
    ticks = int(params.get("ticks") or 0)
    if params.get("ask") == "1" and ticks:
        localised = texts()
        data = focused_facts(params["id"])  # the card OK came from: the question needs no server
        if data is None:
            api = client()
            data = menu.facts(api.item(params["id"]), localised) if api else None
        if data:
            position = pages.seconds(ticks)
            runtime = pages.seconds(data.get("r"))
            choice = ask(string(RESUME_QUESTION),
                         [(localised.resume_from.format(time=pages.clock(position)), "play", ""),
                          (localised.from_start, "restart", "")],
                         eyebrow=data.get("e") or "",
                         resume=(position, runtime) if runtime else None,
                         progress=string(POSITION_OF).format(position=pages.clock(position),
                                                             total=pages.clock(runtime)) if runtime else "")
            if choice is None:
                return
            ticks = ticks if choice == 0 else 0
    address = "plugin://{}/?mode=PLAY&item_id={}&auto_resume={}".format(JELLYCON, params["id"], ticks)
    if params.get("source"):
        address += "&media_source_id=" + params["source"]
    # JellyCon resumes by starting at 0, pausing and seeking: the skin covers that with our busy
    # dots while this says where it goes (seconds); service.kodyfin clears it once playback is there.
    if ticks:
        HOME.setProperty("kodyfin.resuming", str(int(pages.seconds(ticks))))
    else:
        HOME.clearProperty("kodyfin.resuming")
    xbmc.executebuiltin("RunPlugin({})".format(address))


def trailer(params):
    if not holds("System.HasAddon({})".format(YOUTUBE)):
        xbmcgui.Dialog().notification("Kodyfin", string(NO_YOUTUBE), xbmcgui.NOTIFICATION_WARNING)
        return
    xbmc.executebuiltin("PlayMedia(plugin://{}/play/?video_id={})".format(YOUTUBE, params["video"]))


def open_page(item_id, kind=""):
    """An item page: inside the video window when it is already showing one, so Back comes here.

    Opening the window, the time makes the path new: with a path it has seen, Kodi's
    "return" keeps the window wherever it was left (see Home.xml).
    """
    if holds("Window.IsActive(videos)"):
        xbmc.executebuiltin("Container.Update({})".format(page_url(item_id, kind)))
    else:
        address = url(page="item", id=item_id, kind=kind, t=xbmc.getInfoLabel("System.Time(hh:mm:ss)"))
        xbmc.executebuiltin("ActivateWindow(Videos,{},return)".format(address))


def version(api, params):
    """Elegir versión: every version of every copy of the film, from where any copy was left; from
    the player's Info panel (at: seconds), from where playback is, without asking."""
    group, libraries = copy_group(api, params["id"])
    item = api.item(params["id"])
    copies = in_group_order(api.copies(group), group) if group else [item]
    found = pages.versions_of(copies, libraries)
    if not found:
        return
    choice = ask(string(CHOOSE_VERSION), [(v.label, "versions", "") for v in found],
                 eyebrow=menu.eyebrow(item, texts()))
    if choice is None:
        return
    if params.get("at"):
        ticks, question = int(float(params["at"]) * pages.TICKS_PER_SECOND), "0"
    else:
        ticks, question = pages.progress(copies)[0], "1"
    play({"id": found[choice].item_id or item["Id"], "ticks": ticks, "source": found[choice].id, "ask": question})


def load_hidden():
    """The cards taken out of Seguir viendo on this device ({key: marker}): Kodyfin's (Quitar de Seguir
    viendo, rows.hide_key) and the other services' (Ocultar, kodyfin.apps.hide_key)."""
    try:
        with open(HIDDEN, encoding="utf-8") as stored:
            hidden = json.load(stored)
    except (OSError, ValueError):
        return {}
    return hidden if isinstance(hidden, dict) else {}


def hide_from_continue(item):
    """Quitar de Seguir viendo, on this device only: the card comes back once its film or
    series moves on (rows.hide_key). The resume point on the server stays as it was."""
    hidden = rows.hidden_with(load_hidden(), *rows.hide_key(item))
    os.makedirs(PROFILE, exist_ok=True)
    with open(HIDDEN, "w", encoding="utf-8") as stored:
        json.dump(hidden, stored)
    refresh_after_change(())  # Seguir viendo alone


def season_option(season):
    """('Marcar la temporada 2 como vista', played now) for a season item."""
    return season_words(season.get("IndexNumber"), bool((season.get("UserData") or {}).get("Played")))


def season_words(number, played):
    if number == 0:
        return string(SPECIALS_UNSEEN if played else SPECIALS_SEEN), played
    if not isinstance(number, int):  # one the server could not number: the season on show, never 'None'
        return string(MARK_UNSEEN_F if played else MARK_SEEN_F), played
    return string(SEASON_UNSEEN if played else SEASON_SEEN).format(number=number), played


def season_tab(season_id):
    """(number, watched) of a season as its tab on the series page shows it (season_row), or None."""
    tabs = "Container(601)"
    for index in range(int(xbmc.getInfoLabel(tabs + ".NumItems") or 0)):
        item = "{}.ListItemAbsolute({}).Property".format(tabs, index)
        if xbmc.getInfoLabel(item + "(id)") == season_id:
            number = xbmc.getInfoLabel(item + "(number)")
            return (int(number), xbmc.getInfoLabel(item + "(watched)") == "true") if number.isdigit() else None
    return None


def seen_menu(api, params):
    """The series page's Marcar como vista: the whole series, or the season on show. The menu opens
    with what the page shows of them (the series' state, the season's tab), with no request to make
    first, as each costs on the TV; asked of the server when the page cannot tell."""
    series_id = params["id"]
    on_page = xbmc.getInfoLabel("Container.Property(kodyfin.seriesid)") == series_id
    # The season on show, as MyVideoNav.xml works it out (EpisodesSeason)
    if xbmc.getInfoLabel("Window(Videos).Property(kodyfin.seasonfor)") == series_id:
        season_id = xbmc.getInfoLabel("Window(Videos).Property(kodyfin.season)")
    else:
        season_id = xbmc.getInfoLabel("Container.Property(kodyfin.season)")
    if on_page:
        series_played = xbmc.getInfoLabel("Container.Property(kodyfin.played)") == "true"
        title = xbmc.getInfoLabel("Container.Property(kodyfin.title)")
    else:
        series = api.item(series_id)
        series_played = bool((series.get("UserData") or {}).get("Played"))
        title, _ = present.clean_title(series.get("Name"), series.get("ProductionYear"))
    options, actions = [], []
    options.append((string(SERIES_UNSEEN if series_played else SERIES_SEEN), "seen", ""))
    actions.append(lambda: watched(api, {"id": series_id, "played": "0" if series_played else "1"}))
    if season_id:
        tab = season_tab(season_id) if on_page else None
        label, season_played = season_words(*tab) if tab else season_option(api.item(season_id))
        options.append((label, "seen", ""))
        actions.append(lambda: watched(api, {"id": season_id, "played": "0" if season_played else "1",
                                             "series": series_id}))
    choice = ask(string(WHAT_TO_MARK), options, eyebrow=title.upper())
    if choice is not None:
        actions[choice]()


def refresh_after_change(item_ids=None, api=None):
    """Seguir viendo, the rows of Inicio that show the titles changed (item_ids: their ids, as
    kodyfin.shown knows what each row lists; None, every row) and the page on screen show the new
    state. Only the rows that show them load again, not every row reached. api: for a series page's
    Seguir con after a mark of its own (next_in_place)."""
    forget_kept(item_ids)
    stamp = str(xbmc.getInfoLabel("System.Time(hh:mm:ss)"))
    HOME.setProperty("kodyfin.refresh", stamp)
    if item_ids is None:
        HOME.setProperty("kodyfin.watched", stamp)
    else:
        from kodyfin import shown
        for list_id in shown.showing(os.path.join(PAGE_CACHE, shown.FOLDER), item_ids):
            HOME.setProperty(shown.PROPERTY.format(list_id), stamp)
    if not holds("Window.IsActive(videos)"):
        return
    page = xbmc.getInfoLabel("Container.Property(kodyfin.page)")
    if page in ("movie", "series"):
        # An item page never loads again for a mark: Kodi clears the window's listing as it asks for
        # the next, so the whole page went for a second and faded back. Its rows with watched marks
        # (the saga, Más como esta, the season tabs and the episodes) load again in place, keeping
        # their focus and pictures (kodyfin.marks in their paths, MyVideoNav.xml); a film's own
        # Marcar como vista switched at once (PageSeenSlot), and a series' own Seguir con follows
        # (next_in_place).
        HOME.setProperty("kodyfin.marks", "{:.3f}".format(time.time()))
        page_id = xbmc.getInfoLabel("Container.Property(kodyfin.id)")
        if page == "series" and page_id in (item_ids or ()) and api is not None:
            next_in_place(api, page_id)
        return
    xbmc.executebuiltin("Container.Refresh")


def next_in_place(api, series_id):
    """The series page's Seguir con as it is after a mark of its own series: the next episode the
    server gives now, in the first button's place (kodyfin.nextfor names the series, nextlabel and
    nextaction say it, empty when there is none left; nextat dates it, so a page built later, as
    after playback, shows its own: MyVideoNav.xml's PageNextSlot)."""
    item = api.item(series_id)
    next_episode = api.next_episode(series_id)
    swapped, skipped = past_filler(api, [next_episode] if next_episode else [])
    next_episode = swapped[0] if swapped else next_episode
    page = pages.series_page(item, [], next_episode, texts(), api.image_url,
                             skipped=filler_texts().skipped if skipped else "")
    first = page.buttons[0] if page.buttons and page.buttons[0].kind == "next" else None
    HOME.setProperty("kodyfin.nextlabel", pages.button_text(first.label, first.value) if first else "")
    HOME.setProperty("kodyfin.nextaction", BUTTON_ACTIONS["next"](page) if first else "")
    HOME.setProperty("kodyfin.nextat", str(int(time.time())))
    HOME.setProperty("kodyfin.nextfor", series_id)


def watched(api, params):
    """Marcar como vista / no vista; a film in several libraries is marked in all of them, so
    no copy turns up later as unwatched. series: the episode's or season's, whose card may change
    too (the item menu and the series page say it). The film page's button switches at once
    (kodyfin.seenfor names the title, kodyfin.seen says which way: Home properties, as the heart's)
    and the page stays as it is; should the server say no, it switches back. In the dev computer's
    dry run (kodyfin.dryrun) nothing is sent: the button switches, the rest stays."""
    item_id = params["id"]
    played = params.get("played") == "1"
    group, _ = copy_group(api, item_id)
    marked = group or [item_id]
    dry_run = HOME.getProperty(DRY_RUN) == "1"
    try:
        if dry_run:
            log("watched: {} {} (dry run)".format("played" if played else "unplayed", ", ".join(marked)))
        else:
            jobs.each(lambda copy: api.set_played(copy, played), marked)
    except jellyfin.JellyfinError:
        if HOME.getProperty("kodyfin.seenfor") == item_id:  # the page's button switched at once: back
            HOME.setProperty("kodyfin.seen", "0" if played else "1")
        raise
    HOME.setProperty("kodyfin.seenfor", item_id)
    HOME.setProperty("kodyfin.seen", "1" if played else "0")
    if dry_run:
        return  # the server's state is unchanged: nothing to load again
    shown_as = list(marked)
    if params.get("series"):
        shown_as = shown_as + (copy_group(api, params["series"])[0] or [params["series"]])
    refresh_after_change(shown_as, api)


# menu.Texts attribute -> string id: the item menu's own lines, on top of TEXT_IDS
MENU_TEXT_IDS = {"watch_trailer": WATCH_TRAILER, "choose_version": CHOOSE_VERSION, "mark_seen_episode": MARK_SEEN_M,
                 "mark_unseen_episode": MARK_UNSEEN_M, "go_to_series": GO_TO_SERIES,
                 "remove_from_continue": REMOVE_FROM_CONTINUE, "season_seen": SEASON_SEEN,
                 "season_unseen": SEASON_UNSEEN, "specials_seen": SPECIALS_SEEN, "specials_unseen": SPECIALS_UNSEEN,
                 "list_add": LIST_ADD, "list_remove": LIST_REMOVE, "recap": RECAP}

# What picking each line of the item menu does (menu.options kinds). Only now is the server asked.
MENU_ACTIONS = {
    "resume": lambda api, data: play({"id": data["id"], "ticks": data.get("p") or 0}),
    "restart": lambda api, data: play({"id": data["id"], "ticks": 0}),
    "play": lambda api, data: play({"id": data["id"], "ticks": 0}),
    "next": lambda api, data: play({"id": data["x"]["id"], "ticks": data["x"].get("p") or 0}),
    "trailer": lambda api, data: trailer({"video": data["y"]}),
    "version": lambda api, data: version(api, {"id": data["id"]}),
    "series": lambda api, data: open_page(data["s"], "series"),
    "seen": lambda api, data: watched(api, {"id": data["id"], "played": "1", "series": data.get("s") or ""}),
    "unseen": lambda api, data: watched(api, {"id": data["id"], "played": "0", "series": data.get("s") or ""}),
    "remove": lambda api, data: hide_from_continue(menu.as_item(data)),
    "list": lambda api, data: set_in_list(api, {"id": menu.list_target(data), "on": "1"}),
    "unlist": lambda api, data: set_in_list(api, {"id": menu.list_target(data), "on": "0"}),
    "more": lambda api, data: show_plot(),
    "recap": lambda api, data: recap_from_menu(data),
}


def recap_from_menu(data):
    """Ponme al día from the item menu: its dialog, once the menu's has gone."""
    xbmc.sleep(200)
    open_recap(menu.recap_title(data), data.get("n") if data.get("t") != "Episode" else "")


def menu_texts():
    """texts() and the item menu's own lines."""
    localised = menu.Texts()
    for name, string_id in list(TEXT_IDS.items()) + list(MENU_TEXT_IDS.items()):
        value = string(string_id)
        if value:
            setattr(localised, name, value)
    return localised


# An item page's rows, by their ?row= name, whose items say the page they are for (property for)
PAGE_ROWS = ("cast", "similar", "saga", "seasons")

# Buttons that stand for a list's item: the carousel's Ver ficha, for its list of picks (Rows.xml: the
# list never takes the focus)
STAND_INS = {"5052": "5050"}


def focused_item():
    """Where the item menu reads its item: the focused list's, else the window's own.

    In Kodi's video window ListItem always means the view's item, never another list's:
    on an item page that is the page's listed item (views 50 and 51), right for its
    buttons, while its season tabs and episodes are lists of their own. So a focused list
    of ours (its items have a kind) is read by its id.
    """
    control = xbmc.getInfoLabel("System.CurrentControlId")
    control = STAND_INS.get(control, control)
    focused = "Container({}).ListItem".format(control)
    if control and xbmc.getInfoLabel(focused + ".Property(kind)"):
        return focused
    return "ListItem"


def focused_facts(item_id):
    """The focused list item's menu description (menu.facts), when it is item_id's."""
    data = menu.read(xbmc.getInfoLabel(focused_item() + ".Property(menu)"))
    return data if data and data["id"] == item_id else None


def facts_from_server(api, item_id, localised, in_continue=False):
    """menu.facts for a list item that came without them: the server's item first."""
    item = api.item(item_id)
    page = None
    if item.get("Type") == "Series":
        page = pages.series_page(item, [], api.next_episode(item["Id"]), localised, api.image_url)
    return menu.facts(item, localised, in_continue=in_continue, page=page)


def show_plot():
    """The episode's PlotPanel (MyVideoNav.xml). The menu's dialog is still closing when this
    runs, and a focus asked for meanwhile would go to it and be lost."""
    xbmc.sleep(300)
    xbmc.executebuiltin("SetFocus(9710)")


def item_menu(api, params):
    """The item menu (mockup 15) for whatever card, episode, season tab or page has focus.

    Everything it shows travels on the list item (property menu, made by menu.describe), so
    it opens without asking the server, which hears from us once something is picked. A list
    item without it, or a series whose next episode its lister did not know, asks first.
    """
    source = focused_item()
    # Cast, "Ver las N" and the genre tiles have no menu
    if xbmc.getInfoLabel(source + ".Property(kind)") in ("person", "library", "genre"):
        return
    # A game of Juegos: its other versions (resources/lib/gamespage.py), with no server
    if xbmc.getInfoLabel(source + ".Property(kind)") == "game":
        from resources.lib import gamespage
        gamespage.menu(source, ask)
        return
    # Another service's card in Seguir viendo (default.py sends it to its own menu, which needs no server)
    if xbmc.getInfoLabel(source + ".Property(kind)") == "service":
        from resources.lib import servicecards
        servicecards.menu()
        return
    # A title not on the server (the person page's, or one of Mi lista's from elsewhere): its own small
    # dialog, as OK opens on the person page
    if xbmc.getInfoLabel(source + ".Property(kind)") in ("missing", "elsewhere"):
        missing_title({"kind": xbmc.getInfoLabel(source + ".Property(type)"),
                       "tmdb": xbmc.getInfoLabel(source + ".Property(tmdb)"),
                       "title": xbmc.getInfoLabel(source + ".Label"),
                       "year": xbmc.getInfoLabel(source + ".Property(year)"),
                       "poster": xbmc.getInfoLabel(source + ".Property(posterpath)")})
        return
    localised = menu_texts()
    data = menu.read(xbmc.getInfoLabel(source + ".Property(menu)"))
    if data is None or not menu.complete(data):
        item_id = data["id"] if data else xbmc.getInfoLabel(source + ".Property(id)")
        if not item_id:
            return
        in_continue = xbmc.getInfoLabel(source + ".Property(continue)") == "true"
        data = facts_from_server(api, item_id, localised, in_continue)
    # Marcar como vista switched since the item was listed (a film page's button, which loads
    # nothing again, or this menu before the row came back)
    if HOME.getProperty("kodyfin.seenfor") == data.get("id"):
        if HOME.getProperty("kodyfin.seen") == "1":
            data["w"] = 1
        else:
            data.pop("w", None)
    # Mi lista's line: a title as it was listed, an episode's series as the record last saw it,
    # either as changed since in this session
    target, listed = menu.list_target(data), None
    if target:
        from kodyfin import mylist
        listed = in_list_now(target, bool(data.get("f")) if target == data.get("id")
                             else mylist.listed(mylist.load(MYLIST), target))
    # On a series' own page, Ir a la serie would go nowhere
    options = menu.options(data, localised, series_on_show=xbmc.getInfoLabel("Container.Property(kodyfin.seriesid)"),
                           listed=listed)
    if not gemini_key():  # Ponme al día asks Gemini
        options = [option for option in options if option.kind != "recap"]
    # An episode whose plot the series page cut: Leer más opens the whole of it
    full = xbmc.getInfoLabel(source + ".Property(plotfull)")
    if source == "Container(700).ListItem" and full and full != xbmc.getInfoLabel(source + ".Property(plot)"):
        options.append(menu.Option("more", string(READ_MORE), "more", ""))
    choice = ask(data.get("n") or "", [(o.label, o.icon, o.value) for o in options], eyebrow=data.get("e") or "")
    if choice is not None:
        MENU_ACTIONS[options[choice].kind](api, data)


# ----- entry point ------------------------------------------------------------------

def run(argv):
    # Settings through a new Addon on every call, should the interpreter ever outlive one
    # (reuselanguageinvoker, off: see addon.xml): a kept Addon keeps the settings of its time.
    global ADDON, LISTING
    ADDON = xbmcaddon.Addon()
    handle = int(argv[1])
    params = dict(urllib.parse.parse_qsl(argv[2].lstrip("?")))
    action = params.get("action")
    if action:
        if action == "play":
            play(params)
        elif action == "trailer":
            trailer(params)
        elif action == "missing":
            missing_title(params)
        elif action == "elsewhere":
            open_elsewhere(params)
        elif action == "more":
            more(params)
        elif action == "endopen":
            end_open(params)
        elif action == "recap":
            open_recap(params.get("id", ""), params.get("title", ""), params.get("logo", ""))
        elif action == "refresh":
            refresh(params)
        elif action == "prefetch":
            prefetch_page(params)
        elif action != "noop":
            handler = {"version": version, "menu": item_menu, "watched": watched, "seenmenu": seen_menu,
                       "mylist": set_in_list, "rate": rate_title, "marathon": marathon_plan}.get(action)
            api = client()
            if not handler:
                log("unknown action " + action, xbmc.LOGWARNING)
            elif api:
                try:
                    handler(api, params)
                except jellyfin.JellyfinError as error:
                    log(str(error), xbmc.LOGWARNING)
        return

    LISTING = fastpage.Listing(handle)
    begun = time.perf_counter()
    listed, done = build(params, handle)
    built = time.perf_counter()
    if params.get("page"):
        # The path this page was called with: the skin draws a page only while it is the window's
        # (MyVideoNav.xml's PageCurrent), as the window keeps the last page's properties meanwhile
        LISTING.set({"path": argv[0] + argv[2]})
    if params.get("page") == "item" and LISTING.properties.get("kodyfin.id"):
        # Its set of pictures: the other one than the last page's (fastpage.art_slot, PagePictures)
        LISTING.set({"artslot": fastpage.art_slot(LISTING.properties["kodyfin.id"])})
    items = [entry.data(address, folder) for address, entry, folder in listed]
    if done:
        xbmcplugin.setContent(handle, "videos")
    fastpage.finish(handle, items, content=False)
    # Kodi's debug log dates this line: from "start processing" to here is what the window waited for
    now = time.perf_counter()
    log("{} listed {} in {:.0f} ms (imports {:.0f}, made {:.0f}, handed to Kodi {:.0f})".format(
        params.get("page") and "page=" + params["page"] or "row=" + params.get("row", ""), len(listed),
        (now - STARTED) * 1000, (begun - STARTED) * 1000, (built - begun) * 1000, (now - built) * 1000), xbmc.LOGDEBUG)
    if params.get("row") and params.get("list", "").isdigit():
        note_shown(params["list"], listed)
    if done:  # Kodi shows the listing meanwhile
        keep(params, items, argv[2].lstrip("?"))
    # Kodi shows the listing as soon as it ends: what is left runs meanwhile
    while AFTER_LISTING:
        try:
            AFTER_LISTING.pop(0)()
        except Exception as error:  # a bug here must not look like the row's
            log("after the listing: {!r}".format(error), xbmc.LOGWARNING)


def build(params, handle):
    """(listed, done) for a page or a row: [(url, Item, folder)], and whether its route ran to the end
    (a server, an id, no error), the only listings kept (keep). handle -1 lists nothing to Kodi (a
    background refresh)."""
    listed = []
    api = client()
    # Kodi loads a page's rows as soon as the window opens, before the page has set its
    # id; those first calls come without one and get an empty row. ?row=saga is two rows: with an
    # id, a film page's La saga (its path is empty until the page has one: MyVideoNav.xml); without,
    # Inicio's Termina la saga, a daily row.
    needs = {"cast": "id", "similar": "id", "seasons": "id", "episodes": "season", "library": "id",
             "person": "key", "mylist": "kind"}
    # A person page checks its own (tmdb or name); Mi lista needs nothing
    page_needs = {"genre": "name", "person": "", "mylist": "",
                  "library": "id" if params.get("id") else "kind"}  # the rail's Películas and Series: a kind
    missing = needs.get(params.get("row")) or (page_needs.get(params["page"], "id") if params.get("page") else None)
    if missing and not params.get(missing):
        api = None
    done = False
    try:
        if api and params.get("page") == "item":
            listed = item_page(handle, api, params)
        elif api and params.get("page") in ("library", "genre"):
            listed = grid_page(handle, api, params)
        elif api and params.get("page") == "person":
            listed = person_page(handle, api, params)
        elif api and params.get("page") == "mylist":
            listed = mylist_page(handle, api, params)
        elif api and params.get("row"):
            row = params["row"]
            if row == "cast":
                listed = cast_row(api, params)
            elif row == "saga" and params.get("id"):
                listed = saga_row(api, params)
            elif row == "person":
                listed = person_row(api, params)
            elif row == "mylist":
                listed = mylist_row(api, params)
            elif row == "seasons":
                listed = season_row(api, params)
            elif row == "episodes":
                listed = episode_row(api, params)
            elif row == "libraries":
                listed = libraries_row(api, params)
            elif row == "library":
                listed = library_row(api, params)
            elif row in DAILY_ROW_NAMES:
                listed = daily_row(api, row)
            elif row == "chosen":
                listed = chosen_row(api)
            elif row == "theme":
                listed = theme_row(api, params)
            elif row == "genres":
                listed = genre_row(api)
            elif row == "upcoming":
                listed = upcoming_row(api)
            else:
                listed = card_rows(api, row, params)
        done = bool(api) and bool(params.get("page") or params.get("row"))
    except jellyfin.JellyfinError as error:
        log(str(error), xbmc.LOGWARNING)
    row = params.get("row")
    page_of_row = (params.get("series") if row == "episodes" else params.get("key") if row == "person"
                   else params.get("id") if row in PAGE_ROWS else None)
    if page_of_row:
        # Whose page a row's items are for: a row keeps its last items while its new path loads, and
        # the skin hides them meanwhile when they are another page's (MyVideoNav.xml; the person
        # page's rows by its person, PersonIncludes.xml)
        for _, entry, _ in listed:
            entry.setProperty("for", page_of_row)
    return listed, done


# ----- pages listed again at once (kodyfin.pagecache, resources/lib/fastpage.py) -------------

REFRESH_WAIT = 2.0  # s a background refresh lets pass first: the page's rows load meanwhile


def keep(params, items, query):
    """What a page or one of its rows listed, kept to list again at once (fastpage.serve), dated from
    this call's start. Returns the entry, or None for a listing never kept."""
    found, name = pagecache.route(params), pagecache.key(params)
    if found is None or name is None or (found[0] == "page" and not items):
        return None
    kept = fastpage.folder()
    if BEGUN <= max(pagecache.epochs(kept)):
        return None  # a mark or a sync came while this call listed: what it got may be from before it
    properties = {key: value for key, value in LISTING.properties.items()
                  if key not in ("kodyfin.path", "kodyfin.artslot")}
    for key in fastpage.opening(found, params, properties):
        properties.pop(key, None)
    value = pagecache.entry(found, query, BEGUN, fastpage.stamp(), properties, LISTING.category, items)
    try:
        pagecache.save(kept, name, value)
    except OSError as error:
        log("kept pages: {}".format(error), xbmc.LOGWARNING)
        return None
    return value


def refresh(params):
    """A kept page listed again older than pagecache.FRESH (fastpage.serve): made again from the
    server for the next opening, and listed again in place when what it shows changed (another device
    watched or saved something) and it is still on show, where the window then lists the new one at
    once. q: its query; path: the window's path it was listed for."""
    global BEGUN, LISTING
    query, path = params.get("q", ""), params.get("path", "")
    inner = pagecache.parse(query)
    found, name = pagecache.route(inner), pagecache.key(inner)
    if found is None or name is None or xbmc.Monitor().waitForAbort(REFRESH_WAIT):
        return
    before = pagecache.load(fastpage.folder(), name)
    BEGUN, LISTING = time.time(), fastpage.Listing(-1)
    listed, done = build(inner, -1)
    if not done:
        return
    after = keep(inner, [entry.data(address, folder) for address, entry, folder in listed], query)
    if before is None or after is None or not changed(before, after):
        log("kept page {}={} made again, as it was".format(*found), xbmc.LOGDEBUG)
        return
    if xbmc.getInfoLabel("Container.FolderPath") == path:
        log("kept page {}={} changed: listed again in place".format(*found))
        xbmc.executebuiltin("Container.Refresh")


def prefetch_page(params):
    """A page the focus rests on (service.kodyfin's prefetch, kodyfin.prefetch): made from the server with
    its rows and kept before OK, so its opening lists at once. Only what has no good kept listing is asked
    for; an opening that comes meanwhile waits for the page (pagecache.making). The rows stop once the page
    is on show, whose own calls make them then."""
    global BEGUN, LISTING
    from kodyfin import prefetch
    if hasattr(os, "nice"):
        try:
            os.nice(prefetch.NICE)  # this thread's (Linux and Android: niceness is a thread's)
        except OSError:
            pass
    if params.get("page") == "mylist" or params.get("place") == "mylist":
        return prefetch_mylist(params)
    if params.get("place") == "games":
        marker = prefetch.place_marker("games")

        def wanted():
            return params.get("bg") or prefetch.still_wanted(
                marker, params.get("control", "9004"), "", xbmc.getInfoLabel("System.CurrentControlId"), "",
                xbmc.getInfoLabel("Container.FolderPath"))
        if wanted():
            from resources.lib import gamespage
            gamespage.prefetch(marker, wanted)
        return
    if params.get("place") in prefetch.PLACE_PAGES:
        return prefetch_place(params)
    item_id, kind = params.get("id", ""), params.get("kind", "movie")
    began = time.perf_counter()
    kept, now_stamp = fastpage.folder(), fastpage.stamp()
    if kind not in prefetch.KINDS or pagecache.key({"page": "item", "id": item_id}) is None:
        pagecache.made(kept, item_id)
        return

    def entry_of(query):
        inner = pagecache.parse(query)
        value = pagecache.load(kept, pagecache.key(inner))
        good = value is not None and pagecache.verdict(value, now_stamp, pagecache.epochs(kept)) is not None
        return inner, value, good

    control, listed_in = params.get("control", ""), params.get("list", "")

    def wanted():
        """Its page opening, or the focus still on its card (infolabels: no GUI lock)"""
        return prefetch.still_wanted(item_id, control, listed_in, xbmc.getInfoLabel("System.CurrentControlId"),
                                     xbmc.getInfoLabel("Container({}).ListItem.Property(id)".format(listed_in)),
                                     xbmc.getInfoLabel("Container.FolderPath"))

    made, skipped = [], []
    page_query = prefetch.page_queries(item_id, kind)[0]
    # Marked once the router is loaded: an opening waits only for a prefetch already making its page, never for
    # one still importing (the first call after an update compiles them: 7 s on the PC)
    pagecache.making(kept, item_id)
    try:
        inner, page, good = entry_of(page_query)
        season = (page or {}).get("properties", {}).get("kodyfin.season") if good else None
        if not good and not wanted():
            skipped.append("all: the user moved on")
            good, season = True, None
            inner = None
        if not good:
            fastpage.ahead(inner)  # the item, and a series' seasons and next episode, at once
            BEGUN, LISTING = time.time(), fastpage.Listing(-1)
            listed, done = build(inner, -1)
            if done and keep(inner, [entry.data(address, folder) for address, entry, folder in listed], page_query):
                made.append("page")
                season = LISTING.properties.get("kodyfin.season")
        for query in prefetch.page_queries(item_id, kind, season)[1:] if inner is not None else ():
            if xbmc.getInfoLabel("Container.Property(kodyfin.id)") == item_id:
                skipped.append("the rest: the page is on show")
                break
            if not wanted():
                skipped.append("the rest: the user moved on")
                break
            inner, _, good = entry_of(query)
            if good:
                continue
            BEGUN, LISTING = time.time(), fastpage.Listing(-1)
            listed, done = build(inner, -1)
            if done and keep(inner, [entry.data(address, folder) for address, entry, folder in listed], query):
                made.append(inner.get("row", "?"))
    finally:
        pagecache.made(kept, item_id)
    log("prefetch {} made {} in {:.0f} ms{}".format(kind, ", ".join(made) or "nothing (kept already)",
                                                   (time.perf_counter() - began) * 1000,
                                                   "; " + ", ".join(skipped) if skipped else ""), xbmc.LOGDEBUG)


def prefetch_place(params):
    """A rail place's grid made ahead as the focus comes to its icon (kodyfin.prefetch.PLACE_PAGES): the
    grid works out its titles and fetches its posters, which it keeps for its opening (kodyfin.grid), only
    while the focus is on the icon or the grid opens; an opening meanwhile waits for it."""
    global BEGUN, LISTING
    from kodyfin import prefetch
    place = params.get("place")
    control, query = prefetch.PLACE_PAGES[place]
    marker = prefetch.place_marker(place)
    kept = fastpage.folder()
    began = time.perf_counter()
    if not params.get("bg") and not prefetch.still_wanted(
            marker, params.get("control", control), "", xbmc.getInfoLabel("System.CurrentControlId"), "",
            xbmc.getInfoLabel("Container.FolderPath")):
        return
    inner = pagecache.parse(query)
    value = pagecache.load(kept, pagecache.key(inner))
    if value is not None and pagecache.verdict(value, fastpage.stamp(), pagecache.epochs(kept)) is not None:
        return  # kept and good: its opening lists it at once
    pagecache.making(kept, marker)
    listed = []
    try:
        BEGUN, LISTING = time.time(), fastpage.Listing(-1)
        listed, done = build(inner, -1)
        if done:  # kept under the grid's stable key: its opening lists it at once
            keep(inner, [entry.data(address, folder) for address, entry, folder in listed], query)
    finally:
        pagecache.made(kept, marker)
    log("prefetch {} listed {} in {:.0f} ms".format(place, len(listed), (time.perf_counter() - began) * 1000),
        xbmc.LOGDEBUG)


def prefetch_mylist(params):
    """Mi lista made ahead as the focus rests on its rail icon (kodyfin.prefetch.mylist_path): its page,
    then its rows for the version the page lists, kept (pagecache's row=mylist by kind and version), so its
    opening lists them all at once. Each step only while the focus is on the icon or Mi lista opens; an
    opening meanwhile waits for the page (pagecache.making, MYLIST)."""
    global BEGUN, LISTING
    from kodyfin import prefetch
    began = time.perf_counter()
    kept, now_stamp = fastpage.folder(), fastpage.stamp()
    control = params.get("control", prefetch.MYLIST_ICON)

    def wanted():
        return prefetch.still_wanted(pagecache.MYLIST, control, "", xbmc.getInfoLabel("System.CurrentControlId"), "",
                                     xbmc.getInfoLabel("Container.FolderPath"))

    def good(query):
        value = pagecache.load(kept, pagecache.key(pagecache.parse(query)))
        return value if value is not None and pagecache.verdict(value, now_stamp, pagecache.epochs(kept)) else None

    made = []
    pagecache.making(kept, pagecache.MYLIST)
    try:
        page_query = prefetch.mylist_queries()[0]
        page = good(page_query)
        if page is None and wanted():
            inner = pagecache.parse(page_query)
            BEGUN, LISTING = time.time(), fastpage.Listing(-1)
            listed, done = build(inner, -1)
            page = keep(inner, [entry.data(address, folder) for address, entry, folder in listed], page_query)                 if done else None
            if page:
                made.append("page")
        properties = (page or {}).get("properties") or {}
        rows = prefetch.mylist_queries(properties.get("kodyfin.v"), properties.get("kodyfin.cmovies", "0") != "0",
                                       properties.get("kodyfin.cshows", "0") != "0")[1:]
        for query in rows:
            if not wanted():
                break
            if good(query) is not None:
                continue
            inner = pagecache.parse(query)
            BEGUN, LISTING = time.time(), fastpage.Listing(-1)
            listed, done = build(inner, -1)
            if done and keep(inner, [entry.data(address, folder) for address, entry, folder in listed], query):
                made.append(inner.get("kind", "?"))
    finally:
        pagecache.made(kept, pagecache.MYLIST)
    log("prefetch mylist made {} in {:.0f} ms".format(", ".join(made) or "nothing", (time.perf_counter() - began) * 1000),
        xbmc.LOGDEBUG)


def forget_kept(item_ids=None):
    """The kept pages of these titles, and every kept list of cards, list no more (a mark, a heart or
    a rating changed what they show); None: nothing kept does. () forgets nothing (Quitar de Seguir
    viendo changes no page)."""
    try:
        if item_ids is None:
            pagecache.touch(fastpage.folder())
        elif item_ids:
            pagecache.forget(fastpage.folder(), item_ids)
    except OSError as error:
        log("kept pages: {}".format(error), xbmc.LOGWARNING)


def forget_listing(path):
    """The kept listing of one path (a grid that lists a page more)."""
    query = path.partition("?")[2]
    name = pagecache.key(pagecache.parse(query)) if query else None
    if name:
        pagecache.drop(fastpage.folder(), name)


def changed(before, after):
    """Whether two entries of one page show something different (builtat dates each build)."""
    def shown(value):
        properties = dict(value.get("properties") or {})
        properties.pop("kodyfin.builtat", None)
        return properties, value.get("category"), value.get("items")
    return shown(before) != shown(after)


def note_shown(list_id, listed):
    """An Inicio row (list=<its list id>) notes the cards it lists, once Kodi has them: a title
    watched then reloads only the rows that show it (kodyfin.shown, the service)."""
    from kodyfin import shown
    try:
        shown.note(os.path.join(PAGE_CACHE, shown.FOLDER), list_id,
                   [item.getProperty("id") for _, item, _ in listed])
    except OSError as error:
        log("shown: {}".format(error), xbmc.LOGWARNING)
