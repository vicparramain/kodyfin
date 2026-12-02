"""¿Quién es este? and Buscar una escena (kodyfin.xray, kodyfin.scenes): the service's side.

Both start on a press and do nothing before or after one: no look, no timer, no request ahead. They read
what plays as the recaps do (recaps.Recaps: its item with the cast, looked up as JellyCon's item starts, and
its dialogue, fetched PREFETCH seconds into the playback by the recaps' one fetch, or at the press when it
comes first), and ask Gemini at the service's turn (kodyfin.ai.TURN).

- ¿Quién es este? (NotifyAll(service.kodyfin,xray) from the paused player's top row, which opened the panel
  on its busy dots): the characters the dialogue names in the minutes before Kodi's position, matched to the
  cast (kodyfin.xray.around), and what the dialogue up to there says of each, one request; published as
  kodyfin.xray.* (state, span, message, note, ai; 1 to 4 each with name, actor, photo, initials, tone, text).
  No one named: said with no request. No key, or no answer: the characters alone, the note saying why.
- Buscar una escena: the plugin's script (scenequery.py) takes the request into kodyfin.scene.query and sends
  NotifyAll(service.kodyfin,scene): a quote is looked for in the dialogue, and only what no line holds goes to
  Gemini (kodyfin.scenes); published as kodyfin.scene.* (state, shown, message, ai; 1 to 5 each with line and
  time), the focus on the first moment. scene.N (OK on one): Kodi goes there and plays, as Capítulos' pick.

Logs name counts, tokens and times, never a name or a word of the text.
"""

import threading
import traceback

import xbmc

from kodyfin import ai, jellyfin, pages, people, present, scenes, xray
from resources.lib import recaps as r  # its strings, settings and publish (recaps.Recaps makes this)
from resources.lib.nolock import HOME, holds  # Window(Home) and conditions without the GUI lock

XRAY_ROWS = ("name", "actor", "photo", "initials", "tone", "text")
SCENE_ROWS = ("line", "time")
XRAY_FOCUS, SCENE_FOCUS, FIRST_MOMENT = 9451, 9471, 9481  # the panels' focus (XrayIncludes.xml)
BUCKET = 15  # seconds: a press within them asks nothing again
KEYBOARD_GONE = 40  # looks, 50 ms apart, for the keyboard dialog to go before the first moment takes the focus
# The line of a moment (XrayIncludes.xml's rows): Inter 26 in the row's 616 px, one line
MOMENT_LINE = ("inter-regular", 26, 612)
REQUEST_WIDTH = 652  # the request, in quotes over the moments: Inter 26 in the panel's 656 px
QUOTES = "«»\"“”"

# Our strings (resources/language)
NOBODY, NOT_FOUND, NOT_FOUND_NO_KEY, LATER, ASKING = 32820, 32821, 32822, 32823, 32824


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: xray: " + message, level)


def rows(count, parts, values=None):
    """{key: value} of a panel's rows, every key named, the ones not given empty."""
    found = {}
    for place in range(1, count + 1):
        for part in parts:
            found["{}.{}".format(place, part)] = (values or {}).get((place, part), "")
    return found


class XrayScenes(object):
    """On the recaps' what plays (recaps: the service's recaps.Recaps, which makes this)."""

    def __init__(self, recaps):
        self.recaps = recaps
        self.answers = {}  # ¿Quién es este?'s last answer: (item, bucket) -> (found, texts, note)
        self.found = []  # Buscar una escena's moments on show

    def clear(self):
        self.found = []
        r.publish("kodyfin.xray.", dict(rows(xray.SHOWN, XRAY_ROWS), on="", state="", note="", ai=""))
        r.publish("kodyfin.scene.", dict(rows(scenes.SHOWN, SCENE_ROWS), on="", state="", ai=""))

    def on_notification(self, name):
        if name == "xray":
            self.xray()
        elif name == "scene":
            self.scene()
        elif name.startswith("scene.") and name[6:].isdigit():
            self.jump(int(name[6:]))

    @staticmethod
    def position():
        try:
            return xbmc.Player().getTime()
        except RuntimeError:
            return 0.0

    # ----- ¿Quién es este? ------------------------------------------------------------------------

    def xray(self):
        playing, position = self.recaps.playing, self.position()
        r.publish("kodyfin.xray.", dict(rows(xray.SHOWN, XRAY_ROWS), note="", ai="", message="",
                                        span=r.string(r.UP_TO_MINUTE).format(minute=int(position // 60)),
                                        state="loading"))
        threading.Thread(target=self.tell_xray, args=(playing, position), name="kodyfin-xray", daemon=True).start()

    def xray_message(self, text):
        r.publish("kodyfin.xray.", {"message": text, "state": "message"})

    def tell_xray(self, playing, position):
        try:
            if not playing or playing.item is None:
                return self.xray_message(r.string(r.NO_ANSWER))
            bucket = (playing.item_id, int(position // BUCKET))
            kept = self.answers.get(bucket)
            if kept is None:
                cues = self.recaps.dialogue_now(playing, lambda text: HOME.setProperty("kodyfin.xray.message", text),
                                                self.xray_message)
                if cues is None:
                    return None
                cast = self.cast_of(playing)
                found = xray.around(cues, position, cast)
                if not found:
                    return self.xray_message(r.string(NOBODY))
                texts, note = self.describe(cues, position, found, cast)
                kept = (found, texts, note)
                self.answers = {bucket: kept}
            if self.recaps.playing is playing:
                self.show_xray(*kept)
        except Exception:  # a bug must not end the service
            log(traceback.format_exc(), xbmc.LOGERROR)
            self.xray_message(r.string(r.NO_ANSWER))
        return None

    def cast_of(self, playing):
        """The cast of what plays: an episode's people, then its series' (one request, at the first press while
        it plays), as an episode may leave the regulars out; kept on the playing."""
        if playing.cast is None:
            cast = list(playing.item.get("People") or [])
            series = playing.item.get("SeriesId") if playing.item.get("Type") == "Episode" else None
            api = self.recaps.client() if series else None
            if api:
                try:
                    known = {person.get("Id") for person in cast}
                    cast += [person for person in api.item(series).get("People") or [] if person.get("Id") not in known]
                except jellyfin.JellyfinError as error:
                    log("the series' cast: " + str(error), xbmc.LOGWARNING)
            playing.cast = cast
        return playing.cast

    def describe(self, cues, position, found, cast):
        """({number: text}, note): what the dialogue says of each character, or why nothing does."""
        key, model = r.settings()
        if not key:
            return {}, r.string(r.NO_KEY)
        data = xray.xray_input(cues, position, found, cast)
        try:
            texts, dropped, answer = self.ask("xray", key, model, xray.ask, data)
        except ai.AiError as error:
            log("no answer ({}): {}".format(error.kind, error), xbmc.LOGWARNING)
            return {}, r.failure(error)
        log("{} characters, {} told, {} sentences dropped; {} tokens in, {} out; {:.1f} s".format(
            len(found), len(texts), dropped, answer.usage.get("prompt"), answer.usage.get("output"), answer.seconds))
        return texts, ""

    def ask(self, kind, key, model, run, data):
        with ai.TURN:
            client = ai.Client(key, model, timeout=r.GEMINI_TIMEOUT[kind])
            try:
                return run(client, data)
            finally:
                client.close()

    def show_xray(self, found, texts, note):
        api = self.recaps.client()
        values = {}
        for place, (entry, text) in enumerate(xray.fitted(found, texts), 1):
            person = entry.person
            actor = person.get("Name") or ""
            photo = (api.image_url(person["Id"], "Primary", person["PrimaryImageTag"], **pages.PHOTO)
                     if api and person.get("Id") and person.get("PrimaryImageTag") else "")
            values.update({(place, "name"): entry.character, (place, "actor"): actor if people.drawn(actor) else "",
                           (place, "photo"): photo, (place, "initials"): pages.initials(entry.character),
                           (place, "tone"): present.tone(person), (place, "text"): text})
        r.publish("kodyfin.xray.", dict(rows(xray.SHOWN, XRAY_ROWS, values), message="", note=note,
                                        ai="1" if texts else "", state="ready"))

    # ----- Buscar una escena ----------------------------------------------------------------------

    def scene(self):
        request = HOME.getProperty("kodyfin.scene.query").strip()
        playing, position = self.recaps.playing, self.position()
        if not request:
            return
        self.found = []
        from kodyfin import fit
        font, size, _ = MOMENT_LINE
        # In quotes, unless it quotes a line itself («cuando dice «…»» read badly on the PC)
        quoted = request if any(mark in request for mark in QUOTES) else "«{}»".format(request)
        shown = fit.first_fitting([quoted], font, size, REQUEST_WIDTH)
        r.publish("kodyfin.scene.", dict(rows(scenes.SHOWN, SCENE_ROWS), ai="", message="", shown=shown,
                                         state="loading"))
        threading.Thread(target=self.find, args=(playing, request, position), name="kodyfin-scene", daemon=True).start()

    def scene_message(self, text):
        r.publish("kodyfin.scene.", {"message": text, "state": "message"})

    def find(self, playing, request, position):
        try:
            if not playing or playing.item is None:
                return self.scene_message(r.string(r.NO_ANSWER))
            cues = self.recaps.dialogue_now(playing, lambda text: HOME.setProperty("kodyfin.scene.message", text),
                                            self.scene_message)
            if cues is None:
                return None
            hits, asked = scenes.local(cues, request), False
            if not hits:
                key, model = r.settings()
                if not key:
                    return self.scene_message(r.string(NOT_FOUND_NO_KEY))
                HOME.setProperty("kodyfin.scene.message", r.string(ASKING))
                data = scenes.described(cues, request)
                hits, answer = self.ask("scene", key, model, scenes.ask, data)
                asked = True
                log("a scene described: {} lines sent, {} found; {} tokens in, {} out; {:.1f} s".format(
                    len(data["numbers"]), len(hits), answer.usage.get("prompt"), answer.usage.get("output"),
                    answer.seconds))
            if not hits:
                return self.scene_message(r.string(NOT_FOUND))
            if self.recaps.playing is playing:
                self.show_scenes(scenes.moments(cues, hits, position), asked)
        except ai.AiError as error:
            log("no answer ({}): {}".format(error.kind, error), xbmc.LOGWARNING)
            self.scene_message(r.failure(error))
        except Exception:  # a bug must not end the service
            log(traceback.format_exc(), xbmc.LOGERROR)
            self.scene_message(r.string(r.NO_ANSWER))
        return None

    def show_scenes(self, found, asked):
        from kodyfin import fit
        later = r.string(LATER)
        values = {}
        for place, moment in enumerate(found[:scenes.SHOWN], 1):
            font, size, width = MOMENT_LINE
            values[(place, "line")] = fit.first_fitting(["«{}»".format(moment.line)], font, size, width)
            clock = scenes.clock(moment.start + scenes.LEAD)
            values[(place, "time")] = "{} · {}".format(clock, later) if moment.ahead else clock
        self.found = found[:scenes.SHOWN]
        r.publish("kodyfin.scene.", dict(rows(scenes.SHOWN, SCENE_ROWS, values), message="",
                                         ai="1" if asked else "", state="ready"))
        # The first moment takes the focus while the panel still waits on its busy dots, once the keyboard has
        # gone: a SetFocus while a dialog closes can go to it and be lost (a short wait, after a press only)
        monitor = xbmc.Monitor()
        for _ in range(KEYBOARD_GONE):
            if not holds("Window.IsVisible(virtualkeyboard)") or monitor.waitForAbort(0.05):
                break
        if not monitor.waitForAbort(0.1) and holds("Control.HasFocus({})".format(SCENE_FOCUS)):
            xbmc.executebuiltin("SetFocus({})".format(FIRST_MOMENT))

    def jump(self, place):
        """OK on a moment (1 first): Kodi goes there and plays, as a pick plays what it picks."""
        found = self.found
        if not 1 <= place <= len(found):
            return
        player = xbmc.Player()
        try:
            player.seekTime(found[place - 1].start)
        except RuntimeError:
            return
        if holds("Player.Paused"):
            player.pause()  # a toggle
        log("a moment picked, {} of {}".format(place, len(found)))
