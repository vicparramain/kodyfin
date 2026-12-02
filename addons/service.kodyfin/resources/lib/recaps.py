"""Ponme al día and ¿Qué me he perdido? (kodyfin.recap): the service's side (mockups 115 to 118).

- What plays: JellyCon's item (its currently_playing_id), looked up once in a thread with its media
  sources. A text subtitle track in any language, forced ones aside, and a Gemini key show the
  OSD's ¿Qué me he perdido? pill (Window(Home)'s kodyfin.missed.on), and PREFETCH seconds into the
  playback its dialogue track is fetched, in a thread with the long timeout (the server's first
  extraction of a film's tracks took a minute or two), and kept (subtitletext.Store in the plugin's
  profile, which the AI translation shares): a press of the pill is then one request to Gemini.
- ¿Qué me he perdido? (NotifyAll(service.kodyfin,missed) from the pill, which paused the video and
  opened the panel on its busy dots): the last ten minutes up to Kodi's position, one request,
  published as kodyfin.missed.* (state, text, lines, span, message).
- Ponme al día asked for (NotifyAll(service.kodyfin,recap) as Custom_1190_Recap.xml opens on its busy
  dots, kodyfin.recap.want naming the title): the title's point from the server, and the recap kept
  for it at once; else it is made, kept, and shown while the dialog still wants it. An episode left
  part way, or a film, is read from its subtitles, kept or fetched; an episode seen whole by its
  summary when its subtitles are not kept, rather than wait for an extraction (the preparation
  below makes it again from them).
- The offer (mockup 117): as JellyCon's item starts, when its title's recap closes where this
  playback goes on and the title was last played 7 days ago or more (kodyfin.recap.offer), the
  recap is published ready, and once the resumed video plays with nothing else on screen,
  kodyfin.offer.from and .until (Kodi's seconds): Custom_1191_RecapOffer.xml opens itself for 10 s
  of playback. Its OK opens the dialog on the recap at once; its Back sets kodyfin.offer.gone.
- Ahead (prepare(), from the daily thread while Kodi is idle): recaps for Seguir viendo's first
  titles last played 6 hours ago or more, paced by kodyfin.recap.Pace (a few extractions and about
  twenty requests a day at most, ten seconds apart).
- ¿Quién es este? and Buscar una escena (xrayscenes.py, which service.py hangs on lookups) read this
  what plays and its dialogue on a press; look_up publishes whether their pills show.

Logs name counts, tokens and times, never a title or a word of the text.
"""

import datetime
import json
import os
import threading
import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import ai, jellyfin, logo, playing, present, recap, subtitletext, tracks, xray
from resources.lib.nolock import HOME, holds  # Window(Home) and conditions without the GUI lock

PLUGIN = "plugin.video.kodyfin"
PROFILE = "special://profile/addon_data/{}/".format(PLUGIN)
JELLYCON_ID = "plugin.video.jellycon-currently_playing_id"
JELLYCON_NOW = "plugin.video.jellycon-now_playing"
RESUMING = "kodyfin.resuming"  # the plugin's play action: where a resume goes (seconds)
LOGOS = PROFILE + "logos.json"  # clear logos measured once (the plugin's dark_logos, the pause screen's)

PREFETCH = 45.0  # seconds of playback before the dialogue is fetched
WAIT = 20.0  # seconds a press of the pill waits for a fetch under way...
SLOW = 6.0  # ...after which the busy line says the first time takes longer
OFFER_FOR = 10  # seconds of playback the offer stays
OFFER_WITHIN = 120.0  # seconds of playback in which it may still come, once nothing else shows
PREPARE = 8  # Seguir viendo's first titles prepared ahead...
PREPARE_AFTER = 6 * 3600  # ...once last played this long ago (seconds)
GEMINI_TIMEOUT = {"recap": 25, "missed": 10, "xray": 15, "scene": 20}

# Nothing else on screen over the video: what the offer waits for
FREE = ("Window.IsActive(fullscreenvideo) + !Window.IsActive(videoosd) + !System.HasActiveModalDialog"
        " + !Window.IsVisible(1180) + !Window.IsVisible(1181) + !Window.IsVisible(1182) + !Window.IsVisible(1183)"
        " + String.IsEmpty(Window(Home).Property(kodyfin.switching)) + !Player.Paused")

# Our strings (resources/language)
UP_TO_MINUTE_OF, UP_TO_END_OF, UP_TO_MINUTE, EPISODE_REF = 32410, 32411, 32412, 32413
LAST_MINUTES, FROM_START = 32414, 32415
AGO = {"days": 32416, "weeks": 32417, "months": 32418}
RECAP_BUSY, MISSED_BUSY, FIRST_TIME, QUIET, NOTHING_YET, NO_TEXT = 32419, 32420, 32421, 32422, 32423, 32424
NO_QUOTA, KEY_REFUSED, NO_ANSWER, NO_KEY, STILL_READING = 32425, 32426, 32427, 32428, 32429

MISSED = ("state", "text", "lines", "span", "message")
OFFER = ("from", "until", "note", "gone")


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: recaps: " + message, level)


def string(string_id):
    return xbmcaddon.Addon().getLocalizedString(string_id)


def settings():
    """(key, model): the plugin's Gemini key and model (aipass.settings)."""
    from resources.lib.aipass import settings as ai_settings
    key, model, _ = ai_settings()
    return key, model


def reading_order():
    """The text tracks' languages in the order they are read: Kodi's own first (kodyfin.recap)."""
    own = (tracks.language_key(xbmc.getLanguage(xbmc.ISO_639_1))
           or tracks.language_key(xbmc.getLanguage(xbmc.ISO_639_2)))
    return recap.reading_order(own)


def store():
    return subtitletext.Store(xbmcvfs.translatePath(PROFILE + subtitletext.FOLDER))


def kept_recaps():
    return recap.Recaps(xbmcvfs.translatePath(PROFILE + recap.FOLDER))


def utcnow():
    return datetime.datetime.now(datetime.timezone.utc).replace(tzinfo=None)


def publish(prefix, values):
    """Properties set, or cleared when empty; in the order given (a state goes last)."""
    for key, value in values.items():
        if value:
            HOME.setProperty(prefix + key, value)
        else:
            HOME.clearProperty(prefix + key)


def failure(error):
    """What the dialog or the panel says when there is no text."""
    if isinstance(error, ai.AiError):
        return string({ai.QUOTA: NO_QUOTA, ai.KEY: KEY_REFUSED}.get(error.kind, NO_ANSWER))
    return string(NO_ANSWER)


def jellycon_source(item_id):
    """The media source JellyCon plays (its now_playing's source_id), when it is that item's."""
    try:
        data = json.loads(HOME.getProperty(JELLYCON_NOW) or "{}")
    except ValueError:
        return None
    return data.get("source_id") if isinstance(data, dict) and data.get("item_id") == item_id else None


def logo_of(api, item):
    """A title's clear logo for the dialog, '' when it has none or it is too dark for our ground:
    measured once from a small PNG and kept with the plugin's measures, as the pause screen's."""
    owner, tag = present.logo_ref(item)
    if not owner or not tag:
        return ""
    path = xbmcvfs.translatePath(LOGOS)
    try:
        with open(path, encoding="utf-8") as stored:
            measured = json.load(stored)
    except (OSError, ValueError):
        measured = {}
    measured = measured if isinstance(measured, dict) else {}
    if tag not in measured:
        try:
            measured[tag] = logo.luminance(api.fetch(api.image_url(owner, "Logo", tag, maxWidth=80, format="Png")))
        except jellyfin.JellyfinError:
            return ""
        try:
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path + ".tmp", "w", encoding="utf-8") as stored:
                json.dump(measured, stored)
            os.replace(path + ".tmp", path)
        except OSError:
            pass
    dark = {tag} if measured.get(tag) is not None and measured[tag] < logo.DARK else set()
    return playing.logo_url(item, api.image_url, dark)


def seguir_viendo(api):
    """[(title id, item)] of Seguir viendo's titles, as near its order as the service needs: the ones in
    progress, the latest first, then the series with a next episode."""
    found, seen = [], set()
    for item in api.resume(20) + api.next_up(20):
        title = item.get("SeriesId") if item.get("Type") == "Episode" else item.get("Id")
        if title and title not in seen:
            seen.add(title)
            found.append((title, item))
    return found


class Playing(object):
    """What plays, as the recaps see it."""

    def __init__(self, item_id, source_id, start):
        self.item_id, self.source_id, self.start = item_id, source_id, start
        self.item = None  # with its media sources, once looked up
        self.has_text = False  # a text subtitle track, and a Gemini key to tell anything from it
        self.fetching = False
        self.ready = threading.Event()  # its dialogue fetched, or found missing
        self.seen_from = None  # Kodi's position when the resumed playback was first seen running
        self.offer = None  # the recap to offer, until it is offered
        self.offered = False
        self.cast = None  # its cast with its series', for ¿Quién es este? (xrayscenes.py), once pressed


class Recaps(object):
    """tick() from the service's loop, on_notification() for the skin's NotifyAll, prepare() from the
    daily thread. client() gives a jellyfin.Client with the plugin's login, or None."""

    def __init__(self, client):
        self.client = client
        self.playing = None
        self.answers = {}  # ¿Qué me he perdido?'s last answer, by item and position (15 s)
        self.lookups = None  # ¿Quién es este? and Buscar una escena on what plays here (xrayscenes.py, service.py's)

    # ----- what plays ----------------------------------------------------------------------

    def tick(self, player):
        item_id = HOME.getProperty(JELLYCON_ID)
        if not item_id or not player.isPlayingVideo():
            if self.playing:
                self.clear()
            return
        playing = self.playing
        if not playing or playing.item_id != item_id:
            self.clear()
            playing = self.begin(item_id)
        if playing.item is None or HOME.getProperty(RESUMING) or holds("Player.Paused"):
            return
        try:
            position = player.getTime()
        except RuntimeError:
            return
        if playing.seen_from is None:
            playing.seen_from = position
        if playing.has_text and not playing.fetching and position - playing.seen_from >= PREFETCH:
            self.fetch(playing)
        if playing.offer and not playing.offered:
            self.offer(playing, position)

    def begin(self, item_id):
        try:
            start = float(HOME.getProperty(RESUMING) or 0)
        except ValueError:
            start = 0.0
        playing = Playing(item_id, jellycon_source(item_id), start)
        self.playing = playing
        threading.Thread(target=self.look_up, args=(playing,), name="kodyfin-recaps", daemon=True).start()
        return playing

    def look_up(self, playing):
        """The item with its media sources; whether the pill shows; whether Ponme al día is offered."""
        api = self.client()
        if not api:
            return
        try:
            item = api.item(playing.item_id)
        except jellyfin.JellyfinError as error:
            log("what plays: " + str(error), xbmc.LOGWARNING)
            return
        except Exception:  # a bug must not end the service
            log(traceback.format_exc(), xbmc.LOGERROR)
            return
        key, _ = settings()
        playing.has_text = bool(key) and recap.has_text(item, playing.source_id)
        title = item.get("SeriesId") if item.get("Type") == "Episode" else item.get("Id")
        found = kept_recaps().get(title) if key else None
        if found and recap.offer(found, item.get("Id"), playing.start, utcnow()):
            playing.offer = dict(found, wanted=title,
                                 name=present.clean_title(item.get("SeriesName") if item.get("SeriesId")
                                                          else item.get("Name"), None)[0])
        playing.item = item
        if self.playing is playing:
            publish("kodyfin.missed.", {"on": "1" if playing.has_text else ""})
            # The paused player's top row: Buscar una escena with any text track, ¿Quién es este? with a
            # key and a cast whose characters can be found (xrayscenes.py)
            dialogue = recap.has_text(item, playing.source_id)
            publish("kodyfin.scene.", {"on": "1" if dialogue else ""})
            findable = xray.cast(item.get("People")) or item.get("Type") == "Episode"  # or its series' cast
            publish("kodyfin.xray.", {"on": "1" if playing.has_text and findable else ""})

    def fetch(self, playing):
        """The dialogue of what plays, fetched and kept in a thread of its own."""
        playing.fetching = True

        def run():
            started = time.monotonic()
            try:
                api = self.client()
                found, asked = (recap.subtitles_for(api, store(), playing.item, playing.source_id, reading_order())
                                if api else (None, False))
                log("dialogue {} in {:.1f} s: {}".format("fetched" if asked else "kept", time.monotonic() - started,
                                                         "{} cues".format(len(found.cues)) if found else "none"))
            except Exception:  # a bug must not end the service
                log(traceback.format_exc(), xbmc.LOGERROR)
            finally:
                playing.ready.set()
        threading.Thread(target=run, name="kodyfin-recaps-fetch", daemon=True).start()

    def offer(self, playing, position):
        """Ponme al día offered (mockup 117) once nothing else shows over the resumed video: the recap
        published ready for the dialog, the offer's window in Kodi's seconds."""
        if position - playing.seen_from > OFFER_WITHIN:
            playing.offered = True  # too late: what the household watches has moved on
            return
        if not holds(FREE):
            return
        found = playing.offer
        publish("kodyfin.recap.", {"want": found["wanted"], "title": found["name"],
                                   "logo": HOME.getProperty("kodyfin.np.logo")})
        self.show_recap(found, found["wanted"])
        count, unit = recap.ago(found, utcnow())
        start = int(position)
        publish("kodyfin.offer.", {"note": string(AGO[unit]).format(count=count), "gone": "",
                                   "until": str(start + OFFER_FOR), "from": str(start)})
        playing.offered = True
        log("Ponme al día offered: last played {} {} ago".format(count, unit))

    def clear(self):
        self.playing = None
        publish("kodyfin.missed.", dict.fromkeys(("on",) + MISSED, ""))
        publish("kodyfin.offer.", dict.fromkeys(OFFER, ""))
        publish("kodyfin.xray.", {"on": ""})
        publish("kodyfin.scene.", {"on": ""})
        if self.lookups:
            self.lookups.clear()

    # ----- the skin's presses ---------------------------------------------------------------

    def on_notification(self, sender, method, data):
        if sender != "service.kodyfin":
            return
        name = method.replace("Other.", "", 1)
        if name == "missed":
            self.missed()
        elif name == "recap":
            self.recap_asked()
        elif self.lookups:
            self.lookups.on_notification(name)

    def missed(self):
        playing = self.playing
        try:
            position = xbmc.Player().getTime()
        except RuntimeError:
            position = 0.0
        span = (string(LAST_MINUTES).format(minutes=recap.WINDOW // 60) if position > recap.WINDOW
                else string(FROM_START))
        publish("kodyfin.missed.", {"text": "", "lines": "", "span": span, "message": string(MISSED_BUSY),
                                    "state": "loading"})
        threading.Thread(target=self.tell_missed, args=(playing, position), name="kodyfin-missed",
                         daemon=True).start()

    def missed_message(self, text):
        publish("kodyfin.missed.", {"text": "", "lines": "", "message": text, "state": "message"})

    def dialogue_now(self, playing, busy=None, message=None):
        """The cues of what plays for a press: kept, or the fetch under way waited for (WAIT seconds,
        the busy line saying the first time takes longer after SLOW), or fetched now. None, with
        the panel's message said, when there are none. busy(text) and message(text): the panel's busy
        line and its message (¿Qué me he perdido?'s by default; xrayscenes.py's for theirs)."""
        busy = busy or (lambda text: HOME.setProperty("kodyfin.missed.message", text))
        message = message or self.missed_message
        def kept():
            found, _ = recap.subtitles_for(None, store(), playing.item, playing.source_id, reading_order(), fetch=False)
            return found
        found = kept()
        if found:
            return found.cues
        if not playing.fetching:
            self.fetch(playing)
        if not playing.ready.wait(SLOW):
            busy(string(FIRST_TIME))
            if not playing.ready.wait(WAIT - SLOW):
                message(string(STILL_READING))
                return None
        found = kept()
        if not found:
            message(string(NO_TEXT))
            return None
        return found.cues

    def tell_missed(self, playing, position):
        key, model = settings()
        try:
            if not key:
                return self.missed_message(string(NO_KEY))
            if not playing or playing.item is None:
                return self.missed_message(string(NO_ANSWER))
            cues = self.dialogue_now(playing)
            if cues is None:
                return None
            data = recap.missed_input(cues, position)
            if not data:
                return self.missed_message(string(NO_TEXT))
            if not data["text"]:
                return self.missed_message(string(QUIET).format(minutes=max(1, (data["to"] - data["from"]) // 60)))
            bucket = (playing.item_id, int(position // 15))
            paragraphs = self.answers.get(bucket)
            if paragraphs is None:
                paragraphs, dropped, answer = self.ask("missed", key, model, recap.missed, data)
                self.answers = {bucket: paragraphs}
                log("¿Qué me he perdido?: {} paragraphs, {} sentences dropped; {} tokens in, {} out; {:.1f} s".format(
                    len(paragraphs), dropped, answer.usage.get("prompt"), answer.usage.get("output"), answer.seconds))
            if self.playing is not playing:
                return None
            publish("kodyfin.missed.", {"text": recap.shown(paragraphs), "message": "",
                                        "lines": str(recap.lines_of(paragraphs, recap.MISSED_BOX)), "state": "ready"})
        except ai.AiError as error:
            log("¿Qué me he perdido?: no answer ({}): {}".format(error.kind, error), xbmc.LOGWARNING)
            self.missed_message(failure(error))
        except Exception:  # a bug must not end the service
            log(traceback.format_exc(), xbmc.LOGERROR)
            self.missed_message(string(NO_ANSWER))
        return None

    def ask(self, kind, key, model, run, data):
        """One request to Gemini, at the service's turn (kodyfin.ai.TURN: the translation of subtitles
        asks with the same key): (paragraphs, dropped, Answer)."""
        with ai.TURN:
            client = ai.Client(key, model, timeout=GEMINI_TIMEOUT[kind])
            try:
                return run(client, data)
            finally:
                client.close()

    # ----- Ponme al día ---------------------------------------------------------------------

    def recap_asked(self):
        wanted = HOME.getProperty("kodyfin.recap.want")
        if not wanted:
            return
        if HOME.getProperty("kodyfin.recap.state") == "ready" and HOME.getProperty("kodyfin.recap.for") == wanted:
            return  # the offer's, shown already
        threading.Thread(target=self.tell_recap, args=(wanted,), name="kodyfin-recap", daemon=True).start()

    def recap_message(self, wanted, text):
        if HOME.getProperty("kodyfin.recap.want") == wanted:
            publish("kodyfin.recap.", {"text": "", "lines": "", "point": "", "message": text, "for": wanted,
                                       "state": "message"})

    def point_of(self, api, title_id):
        """(point, the title's item, its episodes) where the household left a film or a series."""
        item = api.item(title_id)
        if item.get("Type") == "Episode" and item.get("SeriesId"):
            item = api.item(item["SeriesId"])
        if item.get("Type") == "Series":
            episodes = api.story(item["Id"])
            return recap.series_point(episodes, item["Id"]), item, episodes
        return recap.movie_point(item), item, []

    def tell_recap(self, wanted):
        key, model = settings()
        if not key:
            return self.recap_message(wanted, string(NO_KEY))
        api = self.client()
        if not api:
            return self.recap_message(wanted, string(NO_ANSWER))
        try:
            point, item, episodes = self.point_of(api, wanted)
            if HOME.getProperty("kodyfin.recap.want") == wanted:  # the item menu knows no series' name
                publish("kodyfin.recap.", {"title": present.clean_title(item.get("Name"), None)[0],
                                           "logo": logo_of(api, item)})
            if not point:
                return self.recap_message(wanted, string(NOTHING_YET))
            kept = kept_recaps()
            found = kept.get(point.title, recap.point_key(point))
            if found is None:
                slow = threading.Timer(SLOW, self.slow, args=(wanted,))
                slow.start()
                try:
                    point_item = item if point.kind == "movie" else api.item(point.item)
                    # An episode seen whole is told by its summary rather than wait for an extraction
                    found, _ = self.make(api, kept, point, point_item, episodes, key, model, fetch=not point.finished)
                finally:
                    slow.cancel()
            if found is None:
                return self.recap_message(wanted, string(NO_TEXT if point.kind == "movie" else NOTHING_YET))
            self.show_recap(found, wanted)
        except (ai.AiError, jellyfin.JellyfinError) as error:
            log("Ponme al día: no recap ({})".format(getattr(error, "kind", "server")), xbmc.LOGWARNING)
            self.recap_message(wanted, failure(error))
        except Exception:  # a bug must not end the service
            log(traceback.format_exc(), xbmc.LOGERROR)
            self.recap_message(wanted, string(NO_ANSWER))
        return None

    def slow(self, wanted):
        if HOME.getProperty("kodyfin.recap.want") == wanted and HOME.getProperty("kodyfin.recap.state") == "loading":
            HOME.setProperty("kodyfin.recap.message", string(FIRST_TIME))

    def make(self, api, kept, point, point_item, episodes, key, model, fetch):
        """(record or None, asked): a recap made and kept for a point. fetch: whether the point's
        subtitles may be asked of the server when the device does not keep them; asked: whether
        they were."""
        found, asked = recap.subtitles_for(api, store(), point_item, None, reading_order(), fetch=fetch)
        data = recap.recap_input(point, episodes, found.cues if found else None)
        if not data:
            return None, asked
        paragraphs, dropped, answer = self.ask("recap", key, model, recap.recap, data)
        record = recap.record(point, data, paragraphs, answer, utcnow())
        kept.put(record)
        log("Ponme al día made: a {} from its {}, {} paragraphs, {} sentences dropped; {} tokens in, {} out; "
            "{:.1f} s".format(point.kind, "subtitles" if data["text"] else "summaries", len(paragraphs), dropped,
                              answer.usage.get("prompt"), answer.usage.get("output"), answer.seconds))
        return record, asked

    def show_recap(self, found, wanted):
        if HOME.getProperty("kodyfin.recap.want") != wanted:
            return  # another title was asked for meanwhile
        publish("kodyfin.recap.", {"point": self.point_label(found), "text": recap.shown(found["paragraphs"]),
                                   "lines": str(recap.lines_of(found["paragraphs"], recap.RECAP_BOX)), "message": "",
                                   "for": wanted, "state": "ready"})

    @staticmethod
    def point_label(found):
        """"Hasta T2 · E6, minuto 35", "Hasta el final de T2 · E5" or "Hasta el minuto 48"."""
        if found.get("kind") == "movie":
            return string(UP_TO_MINUTE).format(minute=found.get("until"))
        ref = present.episode_reference({"ParentIndexNumber": found.get("ref_season"),
                                         "IndexNumber": found.get("ref_episode")}, string(EPISODE_REF))
        if not ref:  # never 'TNone': the recap takes numbered episodes only (recap.regular)
            return string(UP_TO_MINUTE).format(minute=found.get("until")) if found.get("until") is not None else ""
        if found.get("until") is None:
            return string(UP_TO_END_OF).format(ref=ref)
        return string(UP_TO_MINUTE_OF).format(ref=ref, minute=found.get("until"))

    # ----- ahead, while Kodi is idle ---------------------------------------------------------

    def prepare(self, quiet, pause):
        """Recaps for Seguir viendo's first titles last played PREPARE_AFTER ago or more, so the
        button and the offer find them made. quiet(): waits until Kodi is idle (False when Kodi
        closes); pause(): between two steps, True when Kodi closes (it waits while a key is pressed or
        something plays). A recap from summaries is made again from subtitles when the day's
        extractions allow."""
        key, model = settings()
        api = self.client() if key else None
        if not api or not quiet():
            return
        folder = xbmcvfs.translatePath(PROFILE + recap.FOLDER)
        pace, kept = recap.Pace(folder), kept_recaps()
        made = asked_count = 0
        started = time.monotonic()
        try:
            titles = seguir_viendo(api)[:PREPARE]
        except jellyfin.JellyfinError as error:
            log("ahead: " + str(error), xbmc.LOGWARNING)
            return
        for title, item in titles:
            if pause() or not pace.can("requests"):
                break
            try:
                point, base, episodes = (recap.movie_point(item), item, []) if item.get("Type") == "Movie" \
                    else self.point_of(api, title)
                played = recap.parse_date(point.last_played) if point else None
                if not point or (played and (utcnow() - played).total_seconds() < PREPARE_AFTER):
                    continue
                found = kept.get(title, recap.point_key(point))
                point_item = base if point.kind == "movie" else api.item(point.item)
                if found and (found.get("text") or not recap.has_text(point_item)):
                    continue
                while pace.wait() > 0:
                    if pause():
                        return
                found, asked = self.make(api, kept, point, point_item, episodes, key, model,
                                         fetch=pace.can("extractions"))
                if asked:
                    pace.spend("extractions")
                    asked_count += 1
                if found:
                    pace.spend("requests")
                    made += 1
            except ai.AiError as error:
                log("ahead: no answer ({}): {}".format(error.kind, error), xbmc.LOGWARNING)
                if error.kind != ai.ANSWER:
                    break
            except jellyfin.JellyfinError as error:
                log("ahead: " + str(error), xbmc.LOGWARNING)
                break
            except Exception:  # a bug must not end the daily work
                log("ahead: " + traceback.format_exc(), xbmc.LOGERROR)
                break
        if made or asked_count:
            log("ahead: {} recaps made of {} titles, {} subtitle tracks asked for, {:.0f} s".format(
                made, len(titles), asked_count, time.monotonic() - started))
