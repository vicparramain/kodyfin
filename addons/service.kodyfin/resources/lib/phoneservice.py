"""Kodyfin en el móvil, the service's side (kodyfin.phone and kodyfin.share; the page and its server are
kodyfin.sendgames'): the phone's keys, its text for Buscar, a shared title opened on the TV, and what plays for
its second screen.

Everything here runs in the Bridge's request threads, only as the phone asks, one request of each kind at a
time: JSON-RPC (xbmc.executeJSONRPC: the Input calls are posted to Kodi's main loop as a key is, conditions
through XBMC.GetInfoBooleans), infolabels and builtins, none of which takes the GUI lock (CLAUDE.md:
Performance). Input.SendText looks once at the window with the focus, which waits for the frame being drawn:
once per text the phone sends, never in a loop. The one wait is Buscar's opening for a text, a look every
TEXT_STEP s for TEXT_WAIT s at most.

A shared title opens only while nothing plays (the household's film is never cut): the phone hears what was
found. The log says what kind of answer a share had, never its text nor its title.
"""

import json
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

import xbmc
import xbmcvfs

from kodyfin import jellyfin, phone, providers, rows, serverindex, share, tmdb
from resources.lib.nolock import each, holds

PLUGIN = "plugin.video.kodyfin"
PLUGIN_PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
INDEX_PATH = PLUGIN_PROFILE + serverindex.FILENAME
VIEWS_PATH = PLUGIN_PROFILE + "pages/views.json"  # the plugin's copy of the user's libraries
SEARCH = "RunScript({},search)".format(PLUGIN)  # Buscar, as the rail opens it
SEARCH_WINDOW = "Window.IsActive(script-kodyfin-search.xml)"
KEYBOARD = "Window.IsActive(virtualkeyboard)"  # Kodi's keyboard dialog, which Input.SendText fills first
PLAYING = "Player.HasMedia"
TEXT_WAIT, TEXT_STEP = 8.0, 0.25  # s Buscar may take to open, and between two looks
TEXT_SETTLE = 0.6  # s after it shows: its onInit fills and focuses its keys, which take the text
# A key that wakes the screensaver and counts as one for System.IdleTime, as the remote's would, before a
# shared title opens (the Action builtin does neither)
WAKE = {"jsonrpc": "2.0", "id": 1, "method": "Input.ExecuteAction", "params": {"action": "noop"}}
# The pages a share may read, by HTTPS only: Netflix's titles, Letterboxd's short links, YouTube's oEmbed
# (kodyfin.share.ASK_YOUTUBE)
PAGE_HOSTS = ("netflix.com", "boxd.it", "youtube.com")
FETCH_TIMEOUT, FETCH_MAX = 8, 512 * 1024
ART_MAX = 2 << 20  # bytes of a picture for the second screen
USER_AGENT = "kodyfin"
SAID = {"server": "a title of the server opened", "elsewhere": "a title of the user's services shown",
        "none": "a title on none of the user's services", "unknown": "no title found",
        "playing": "found, not opened over what plays"}


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: phone: " + message, level)


def rpc(request):
    try:
        return json.loads(xbmc.executeJSONRPC(json.dumps(request)))
    except (ValueError, TypeError):
        return {}


def read_json(path):
    try:
        with open(xbmcvfs.translatePath(path), encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def fetch(url, follow=True):
    """A known site's page (HTTPS, FETCH_MAX at most), or with follow False where its redirect leads: ""
    when it cannot say."""
    parts = urllib.parse.urlsplit(url)
    if parts.scheme != "https" or not share.site(parts.hostname, *PAGE_HOSTS):
        return ""
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept-Language": "es-ES,es;q=0.8"})
    opener = urllib.request.build_opener() if follow else urllib.request.build_opener(_NoRedirect)
    try:
        with opener.open(request, timeout=FETCH_TIMEOUT) as response:
            return response.read(FETCH_MAX).decode("utf-8", "replace") if follow else ""
    except urllib.error.HTTPError as error:
        if not follow and error.code in (301, 302, 303, 307, 308):
            return urllib.parse.urljoin(url, error.headers.get("Location") or "")
        return ""
    except (urllib.error.URLError, OSError, ValueError):
        return ""


class Look(share.Lookups):
    """kodyfin.share's lookups for one share: the server index (the plugin's, as the service keeps it), TMDb
    with the user's key, the user's services and where each title is (kodyfin.providers' cache)."""

    def __init__(self, outside, tmdb_key):
        self.index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH))
        views = read_json(VIEWS_PATH)
        self.hidden = rows.hidden_ids(views) if isinstance(views, list) else set()
        key = tmdb_key()
        self.tmdb = tmdb.Client(key) if key else None
        self.setup = outside()

    def close(self):
        if self.index:
            self.index.close()
        if self.tmdb:
            self.tmdb.close()

    def ask(self, call, *args):
        if not self.tmdb:
            return None
        try:
            return call(*args)
        except (tmdb.TmdbError, ValueError, OSError) as error:
            log("TMDb: {}".format(error), xbmc.LOGWARNING)
            return None

    def hit(self, found):
        described = self.index.title_of(found.id)
        return share.Hit(found.id, *described) if described else None

    def server_tmdb(self, kind, tmdb_id):
        if not self.index or kind not in ("Movie", "Series") or not tmdb_id:
            return None
        found = self.index.tmdb_titles([(kind, str(tmdb_id))], self.hidden).get((kind, str(tmdb_id).strip().lower()))
        if found:
            return self.hit(found)
        imdb = self.ask(self.tmdb.imdb_id, kind, tmdb_id) if self.tmdb else None  # a copy known by IMDb alone
        return self.server_imdb(imdb) if imdb else None

    def server_imdb(self, imdb_id):
        found = self.index.imdb_title(imdb_id, self.hidden) if self.index else None
        return self.hit(found[1]) if found else None

    def server_named(self, text, phrases, year):
        return share.named(text, phrases, self.index.catalog(), year, self.hidden) if self.index else None

    def tmdb_title(self, kind, tmdb_id):
        return self.ask(self.tmdb.title, kind, tmdb_id) if self.tmdb else None

    def tmdb_imdb(self, imdb_id):
        return self.ask(self.tmdb.find_imdb, imdb_id) if self.tmdb else None

    def tmdb_search(self, phrase):
        return (self.ask(self.tmdb.search_cards, phrase) if self.tmdb else None) or []

    def services(self, kind, tmdb_id):
        """Mis servicios that have it (CLAUDE.md: outside titles only from the user's services), as the
        plugin's dialog will say: the cache's offers while a week old, else TMDb's, kept."""
        setup = self.setup
        if not setup or not setup.get("services"):
            return []
        title_key = providers.key(kind, tmdb_id)
        found = providers.known(providers.load(setup["watch"]), title_key, fresh=providers.WEEK)
        if found is None:
            answer = self.ask(self.tmdb.watch_providers, kind, tmdb_id) if self.tmdb else None
            if answer is None:
                return []
            found = providers.offers(answer)
            try:
                providers.merge(setup["watch"], {title_key: providers.entry(found)})
            except OSError as error:
                log("where to watch: {}".format(error), xbmc.LOGWARNING)
        return [offer.name for offer in providers.mine(found, setup["services"], setup.get("rent_buy"))]

    def page(self, url):
        return fetch(url)

    def redirect(self, url):
        return fetch(url, follow=False)


class Phone(object):
    """client(): a Jellyfin client or None (service.py's plugin_client); outside(): the user's services
    (service.py's outside_setup); tmdb_key(): the user's TMDb key; art_url(): the picture of what plays
    (nowplaying.py's phone_art)."""

    def __init__(self, client, outside, tmdb_key, art_url):
        self.client, self.outside, self.tmdb_key, self.art_url = client, outside, tmdb_key, art_url
        self.keys = threading.Lock()  # keys in the order pressed
        self.typing = threading.Lock()
        self.picture_lock = threading.Lock()
        self.picture = ("", b"", "")  # (name, bytes, media type) of the picture last asked for

    # ----- the remote ----------------------------------------------------------------------------------

    def key(self, name):
        if name in phone.NOT_WHILE_PLAYING and holds(PLAYING):
            return "playing"
        with self.keys:
            rpc(phone.request(name))
        return "ok"

    def text(self, text, done):
        """Into Kodi's keyboard or Buscar when either shows; else Buscar opens for it, unless something plays."""
        with self.typing:
            keyboard, search, playing = each(KEYBOARD, SEARCH_WINDOW, PLAYING)
            if not (keyboard or search):
                if playing:
                    return "playing"
                rpc(WAKE)
                # A dialog up (the pairing dialog as the phone starts, the item menu) would make Kodi refuse
                # Buscar's window: closed first, as for a shared title; builtins run in the order posted
                xbmc.executebuiltin("Dialog.Close(all,true)")
                xbmc.executebuiltin(SEARCH)
                if not self.wait_for(SEARCH_WINDOW):
                    return "ok"  # Buscar never showed (no login yet): the phone's next text tries again
            rpc(phone.text_request(text, done))
            return "ok"

    @staticmethod
    def wait_for(condition):
        monitor, end = xbmc.Monitor(), time.monotonic() + TEXT_WAIT
        while time.monotonic() < end:
            if monitor.waitForAbort(TEXT_STEP):
                return False
            if holds(condition):
                return not monitor.waitForAbort(TEXT_SETTLE)
        return False

    # ----- a shared title -------------------------------------------------------------------------------

    def share(self, text):
        look = Look(self.outside, self.tmdb_key)
        try:
            answer = share.resolve(text, look)
        finally:
            look.close()
        status = answer.get("status")
        if status in ("server", "elsewhere"):
            if holds(PLAYING):
                status = "playing"
            else:
                self.open(answer)
        log("a shared text: " + SAID.get(status, status))
        return {"status": status, "title": answer.get("title") or "", "year": answer.get("year"),
                "service": answer.get("service") or ""}

    @staticmethod
    def open(answer):
        """Its page (the server's title), or the dialog of a title from elsewhere, over whatever shows: the
        screensaver woken first and any dialog closed (the pairing dialog, as the phone starts)."""
        rpc(WAKE)
        xbmc.executebuiltin("Dialog.Close(all,true)")
        if answer["status"] == "server":
            address = "plugin://{}/?{}".format(PLUGIN, urllib.parse.urlencode(
                {"page": "item", "id": answer["id"], "kind": answer["kind"], "t": "{:.3f}".format(time.time())}))
            xbmc.executebuiltin("ActivateWindow(Videos,{},return)".format(address))
        else:
            address = "plugin://{}/?{}".format(PLUGIN, urllib.parse.urlencode(
                {"action": "missing", "kind": answer["kind"], "tmdb": answer["tmdb"], "title": answer["title"],
                 "year": answer.get("year") or "", "poster": answer.get("poster") or ""}))
            xbmc.executebuiltin("RunPlugin({})".format(address))

    # ----- the second screen ------------------------------------------------------------------------------

    def now(self):
        video, paused = each(*phone.CONDITIONS)
        labels = {key: xbmc.getInfoLabel(label) for key, label in phone.LABELS.items()} if video else {}
        return phone.playing(video, paused, labels, self.art_url() if video else "")

    def art(self, key):
        """The picture of what plays, asked of the server once (the phone's browser keeps it)."""
        url = self.art_url()
        if not url or phone.art_key(url) != key:
            return None
        with self.picture_lock:
            if self.picture[0] != key:
                api = self.client()
                if api is None:
                    return None
                try:
                    body = api.fetch(url)
                except jellyfin.JellyfinError as error:
                    log("picture: {}".format(error), xbmc.LOGWARNING)
                    return None
                kind = phone.image_type(body or b"")
                if not kind or len(body) > ART_MAX:
                    return None
                self.picture = (key, body, kind)
            return self.picture[1], self.picture[2]
