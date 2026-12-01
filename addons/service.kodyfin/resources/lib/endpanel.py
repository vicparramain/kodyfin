"""What the end panel shows (mockups 38, 39 and 77): the rating, and for a film Más como esta,
worked out ahead and published as Window(Home) properties kodyfin.end.* (kodyfin.filmend), so the
skin draws it with no Python when the credits start. When it shows is the skips' Session's to say
(kodyfin.end.from and .until, skips.py); Custom_1183_End.xml opens and closes itself by them.

- What: a film, or an episode the look-up found no next one for (the series' last on the server),
  whose series is then the title rated.
- When: once playback is half way through (or at once when it resumed later), a thread asks the
  server once. For a film: its copies' user data (the rating), Jellyfin's similar items, TMDb's
  recommendations the server has (the daily rows' kept answer while it is fresh, else TMDb with
  the user's key) and their cards, whose clear logos are measured once (the plugin's logos.json).
  For a series: its user data and whether it has ended.
- The rating shown is the server's, Me gusta told from Me encanta by the plugin's record of what
  kodyfin rated; a rating given in the panel shows at once (kodyfin.ratefor and kodyfin.rate, the
  plugin's rate action sends it).
- Everything clears as another item starts or playback stops.
"""

import json
import os
import threading
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import dailyrows, duplicates, filmend, jellyfin, logo, ratings, rows, serverindex, tmdb
from resources.lib.nolock import HOME  # Window(Home) without the GUI lock

PLUGIN = "plugin.video.kodyfin"
PLUGIN_PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
INDEX_PATH = PLUGIN_PROFILE + serverindex.FILENAME
VIEWS_PATH = PLUGIN_PROFILE + "pages/views.json"  # the plugin's copy of the user's libraries
LOGOS_PATH = PLUGIN_PROFILE + "logos.json"  # clear logos measured once (the plugin's dark_logos)
RATINGS_PATH = PLUGIN_PROFILE + ratings.FILENAME  # what kodyfin rated (the plugin's rate action)
TMDB_CACHE_PATH = PLUGIN_PROFILE + "tmdb.json"  # TMDb's answers the daily rows keep
PREFIX = "kodyfin."
AHEAD = 0.5  # share of the file played when the panel's content is asked for


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: end panel: " + message, level)


def read_json(path):
    try:
        with open(xbmcvfs.translatePath(path), encoding="utf-8") as stored:
            return json.load(stored)
    except (OSError, ValueError):
        return None


class EndPanel(object):
    """Owned by NowPlaying: prepare() from its look-up thread once the item is described, tick()
    from the loop, clear() as another item starts or playback stops."""

    def __init__(self, client, texts):
        self.client = client  # () -> a jellyfin.Client, or None
        self.texts = texts  # () -> present.Texts, the plugin's strings
        self.lock = threading.Lock()
        self.subject = None  # (item id, item, series or None) of what plays
        self.asked = False
        self.found = None  # (item id, properties) from the thread
        self.published_for = None

    def prepare(self, item, series=None, last=False):
        """What plays, as its look-up described it: a film, or the last episode of a series (last:
        the look-up found no episode after it). Anything else gets no panel."""
        film = item.get("Type") == "Movie"
        if not film and not (last and series):
            return
        with self.lock:
            self.subject = (item.get("Id"), item, None if film else series)

    def tick(self, playing_id, position, length):
        """The loop's look: past the middle of the file the content is asked for, once; what came
        is published."""
        with self.lock:
            subject, found = self.subject, self.found
            self.found = None
        if found and found[0] == playing_id:
            self.publish(found[1])
            self.published_for = found[0]
        if not subject or subject[0] != playing_id or self.asked or not length or position < AHEAD * length:
            return
        self.asked = True
        threading.Thread(target=self.gather, args=subject, name="kodyfin-endpanel", daemon=True).start()

    # ----- the thread --------------------------------------------------------------------------

    def gather(self, item_id, item, series):
        api = self.client()
        if not api:
            return
        try:
            records = ratings.load(xbmcvfs.translatePath(RATINGS_PATH))
            texts = self.texts()
            if series:
                values = self.series_end(api, item, series, records, texts)
            else:
                values = self.film_end(api, item, records, texts)
        except (jellyfin.JellyfinError, tmdb.TmdbError) as error:
            log(str(error), xbmc.LOGWARNING)
            return
        except Exception:  # a bug here must not end the service
            log(traceback.format_exc(), xbmc.LOGERROR)
            return
        with self.lock:
            if self.subject and self.subject[0] == item_id:
                self.found = (item_id, values)

    def series_end(self, api, episode, series, records, texts):
        """The series' last episode: the series rated, its name, the episode and whether it ended."""
        full = api.item(series["Id"])  # its user data and its status
        rated = ratings.reconcile(ratings.state(full.get("UserData")), ratings.recorded(records, full["Id"]))
        log("the last episode of {}: rated {}".format(full["Id"][:8], rated or "none"))
        return filmend.properties(filmend.describe(episode, texts, rated, series=full, episode=episode), [])

    def film_end(self, api, film, records, texts):
        """A film: its rating (any copy's) and Más como esta."""
        views = read_json(VIEWS_PATH)
        views = views if isinstance(views, list) else []
        hidden, kids = rows.hidden_ids(views), rows.discovery_skip_ids(views)
        index = serverindex.open_ready(xbmcvfs.translatePath(INDEX_PATH))
        try:
            copies = [member.id for member in index.members(film["Id"])] if index else []
            others = [copy for copy in copies if copy != film["Id"]]
            known = [film] + (api.items(others, fields="ProviderIds", image_types="") if others else [])
            rated = ratings.reconcile(ratings.state_of(known, film["Id"]), ratings.recorded(records, film["Id"]))
            disliked = [item_id for item_id, entry in records.items() if entry.get("r") == ratings.DOWN]
            kept, badged = filmend.gather(api, film, index, hidden, kids, disliked, self.recommendations(film))
        finally:
            if index:
                index.close()
        dark = self.dark_logos(api, kept)
        cards = [filmend.card_values(item, texts, api.image_url, item["Id"] in badged, dark) for item in kept]
        log("{}: rated {}, {} titles for Más como esta".format(film["Id"][:8], rated or "none", len(cards)))
        return filmend.properties(filmend.describe(film, texts, rated), cards)

    @staticmethod
    def recommendations(film):
        """TMDb's recommendations for the film, [(kind, TMDb id)]: the daily rows' answer while it is
        fresh, else TMDb asked with the user's key (none without one)."""
        tmdb_id = duplicates.provider_id(film, "Tmdb")
        if not tmdb_id:
            return []
        cache = dailyrows.TmdbCache(xbmcvfs.translatePath(TMDB_CACHE_PATH), serverindex.utcnow())
        fresh, value = cache.get("recs/Movie/" + tmdb_id, dailyrows.KEEP)
        if fresh:
            return [tuple(ref) for ref in value]
        try:
            key = xbmcaddon.Addon(PLUGIN).getSetting("tmdb_key").strip()
        except RuntimeError:
            key = ""
        if not key:
            return []
        client = tmdb.Client(key)
        try:
            return client.movie(tmdb_id, recommendations=True)[1]
        finally:
            client.close()

    @staticmethod
    def dark_logos(api, items):
        """The logo tags too dark for our ground among the cards' (measured once, kept with the
        plugin's measures), so a dark one gives way to the name, as on every card."""
        refs = {}
        for item in items:
            owner, tag = item.get("Id"), (item.get("ImageTags") or {}).get("Logo")
            if owner and tag and not (item.get("ImageTags") or {}).get("Thumb"):
                refs[tag] = owner  # a thumb carries its title: no logo over it
        measured = read_json(LOGOS_PATH)
        measured = measured if isinstance(measured, dict) else {}
        todo = {tag: owner for tag, owner in refs.items() if tag not in measured}
        for tag, owner in todo.items():
            try:
                measured[tag] = logo.luminance(api.fetch(api.image_url(owner, "Logo", tag, maxWidth=80, format="Png")))
            except jellyfin.JellyfinError:
                continue
        if todo:
            path = xbmcvfs.translatePath(LOGOS_PATH)
            try:
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path + ".tmp", "w", encoding="utf-8") as stored:
                    json.dump(measured, stored)
                os.replace(path + ".tmp", path)
            except OSError:
                pass
        return {tag for tag in refs if measured.get(tag) is not None and measured[tag] < logo.DARK}

    # ----- the skin's properties -----------------------------------------------------------------

    @staticmethod
    def publish(values):
        for key, value in values.items():
            name = PREFIX + key
            if HOME.getProperty(name) == value:
                continue
            if value:
                HOME.setProperty(name, value)
            else:
                HOME.clearProperty(name)

    def clear(self):
        """Another item starts, or playback stopped: nothing of the last one stays."""
        with self.lock:
            self.subject, self.found = None, None
        self.asked = False
        self.published_for = None
        HOME.clear(PREFIX + key for key in filmend.keys())

