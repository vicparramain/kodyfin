"""The AI's daily pass (kodyfin.ai): Elegidas para ti, the reasons of the carousel's picks and the
themed rows (kodyfin.themes).

Once the daily rows are made, their AI input (what the rows left: the history sample, the
candidates, today's picks) goes to ai.json in the plugin's profile, with no answer yet: an answer
of another day would name titles today's rows may show. The themed rows are the exception: the
last good set stays meanwhile, less what today's rows show or was begun or disliked since, and
should today's request fail (kodyfin.themes.carry, a few days at most). Then, while Kodi is idle as
the rest of the daily work, one request to Gemini at the service's turn (kodyfin.ai.TURN, which
the translation of subtitles and the recaps take too), and again within the day when it failed (no
quota, Gemini busy: kodyfin.ai.due says when, a few times a day at most). With no key or the switch
off, the record says so and the rows fold away. A new key, model or the switch turned on asks at
the next minute's look, once Kodi is idle.

The plugin reads ai.json for Elegidas para ti (?row=chosen), the themed rows (?row=theme) and the
picks' reason line, and Buscar for the history and what to leave out. Window(Home)'s kodyfin.ai
changes when the answer does, so the rows, whose paths carry it, load again. Nothing personal is
logged: counts, tokens and times, never a title or a theme's name.
"""

import time
import traceback

import xbmc
import xbmcaddon
import xbmcvfs

from kodyfin import ai, serverindex, themes
from resources.lib.nolock import HOME  # Window(Home) without the GUI lock

PLUGIN = "plugin.video.kodyfin"
PATH = "special://profile/addon_data/{}/{}".format(PLUGIN, ai.FILENAME)
CHANGED = "kodyfin.ai"  # Window(Home): the answer changed; Elegidas para ti's path carries it
# Window(Home): Gemini may be asked (a key, the switch on), so Inicio shows ¿Qué vemos? (Home.xml's 5056)
ASKABLE = "kodyfin.aiask"


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-service: ai: " + message, level)


def path():
    return xbmcvfs.translatePath(PATH)


def settings():
    """(key, model, on): the plugin's gemini_key, gemini_model (empty: kodyfin.ai.DEFAULT_MODEL) and
    ai_on, Ajustes' switch."""
    try:
        plugin = xbmcaddon.Addon(PLUGIN)
    except RuntimeError:  # not installed
        return "", "", False
    try:
        on = plugin.getSettingBool("ai_on")
    except (RuntimeError, TypeError):
        on = True
    return plugin.getSetting("gemini_key").strip(), plugin.getSetting("gemini_model").strip(), on


def moment():
    """What asks again at once when it changes: the key (its mark), the model and the switch."""
    key, model, on = settings()
    return ai.key_mark(key), model, on


def changed():
    HOME.setProperty(CHANGED, str(int(time.time())))


def mark_askable():
    """Window(Home)'s kodyfin.aiask as the key and the switch say: at the service's start and when they change
    (its loop's moment), so Inicio's ¿Qué vemos? shows only where Gemini can answer."""
    key, _, on = settings()
    HOME.setProperty(ASKABLE, "1" if key and on else "")


def new_input(source, data):
    """The daily rows were made (source: serverindex.fingerprint): their AI input, nothing asked yet,
    with the last good themed rows of this server and user meanwhile."""
    if not data:
        return
    old = ai.read(path())
    previous = old if old and old.get("source") == source else None
    record = ai.fresh_record(source, data, serverindex.utcnow(), previous)
    ai.write(path(), record)
    if old and (old.get("chosen") or themes.shown(old) != themes.shown(record)):
        changed()  # yesterday's picks go now, the themed rows lose what today's rows show; the rest comes


def wants_input():
    """The daily rows should be made again for the AI's input: there is none, or it is from before the
    themed rows (no candidates of their own), so an update brings them within the hour."""
    record = ai.read(path())
    return not record or "more" not in (record.get("input") or {})


def run(quiet, now=None):
    """Ask Gemini when today's record is due, once Kodi is idle (quiet(): waits for it, False when Kodi
    closes meanwhile). Returns the record's state, or None without a record."""
    record = ai.read(path())
    if not record:
        return None
    key, model, on = settings()
    now = now or serverindex.utcnow()
    if not on or not key:
        if record.get("state") not in (ai.OFF, ai.NO_KEY):
            had = bool(record.get("chosen") or record.get("reasons") or record.get("themes"))
            ai.write(path(), ai.settle(record, key, model, now, on=on))
            log("switched off" if not on else "no key: Elegidas para ti and the themed rows fold away")
            if had:
                changed()
        return record.get("state")
    if not ai.due(record, key, model, on, now) or not quiet():
        return record.get("state")
    client = ai.Client(key, model)
    try:
        with ai.TURN:  # the service's turn: the translation of subtitles and the recaps ask with the same key
            result, answer = ai.daily(client, record["input"])
    except ai.AiError as error:
        ai.settle(record, key, model, serverindex.utcnow(), error=error)
        log("no answer ({}): {}; next try after {}; {} themed rows of {} kept meanwhile".format(
            error.kind, error, record.get("retry") or "a new key", len(themes.shown(record)),
            record.get("themes_day") or "no day"), xbmc.LOGWARNING)
    except Exception:  # a bug must not end the daily work
        log(traceback.format_exc(), xbmc.LOGERROR)
        return record.get("state")
    else:
        ai.settle(record, key, model, serverindex.utcnow(), result, answer)
        data = record["input"]
        proposed = answer.data.get("temas") if isinstance(answer.data.get("temas"), list) else []
        log("{} chosen of {} candidates, {} of {} reasons, {} themed rows of {} proposed ({} titles; {} more "
            "candidates); {} tokens in, {} out; {:.1f} s, {} tries ({})".format(
                len(result["chosen"]), len(data.get("candidates") or []), len(result["reasons"]),
                len(data.get("picks") or []), len(result["themes"]), len(proposed),
                ", ".join(str(len(theme["ids"])) for theme in result["themes"]) or "none",
                len(data.get("more") or []), answer.usage.get("prompt"), answer.usage.get("output"), answer.seconds,
                answer.tries, answer.model))
    finally:
        client.close()
    ai.write(path(), record)
    changed()
    return record.get("state")
