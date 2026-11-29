"""The AI's daily pass (kodyfin.ai): Elegidas para ti and the reasons of ¿No sabes qué ver?'s picks.

Once the daily rows are made, their AI input (what the rows left: the history sample, the
candidates, today's picks) goes to ai.json in the plugin's profile, with no answer yet: an answer
of another day would name titles today's rows may show. Then, while Kodi is idle as the rest of
the daily work, one request to Gemini, and again within the day when it failed (no quota, Gemini
busy: kodyfin.ai.due says when, a few times a day at most). With no key or the switch off, the
record says so and the row folds away. A new key, model or the switch turned on asks at the next
minute's look, once Kodi is idle.

The plugin reads ai.json for Elegidas para ti (?row=chosen) and the picks' reason line, and Buscar
for the history and what to leave out. Window(Home)'s kodyfin.ai changes when the answer does, so
the row, whose path carries it, loads again. Nothing personal is logged: counts, tokens and times.
"""

import time
import traceback

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import ai, serverindex

PLUGIN = "plugin.video.kodyfin"
PATH = "special://profile/addon_data/{}/{}".format(PLUGIN, ai.FILENAME)
CHANGED = "kodyfin.ai"  # Window(Home): the answer changed; Elegidas para ti's path carries it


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
    xbmcgui.Window(10000).setProperty(CHANGED, str(int(time.time())))


def new_input(source, data):
    """The daily rows were made (source: serverindex.fingerprint): their AI input, nothing asked yet."""
    if not data:
        return
    old = ai.read(path())
    ai.write(path(), ai.fresh_record(source, data, serverindex.utcnow()))
    if old and old.get("chosen"):
        changed()  # yesterday's picks go now; today's come with the answer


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
            had = bool(record.get("chosen") or record.get("reasons"))
            ai.write(path(), ai.settle(record, key, model, now, on=on))
            log("switched off" if not on else "no key: Elegidas para ti folds away")
            if had:
                changed()
        return record.get("state")
    if not ai.due(record, key, model, on, now) or not quiet():
        return record.get("state")
    client = ai.Client(key, model)
    try:
        result, answer = ai.daily(client, record["input"])
    except ai.AiError as error:
        ai.settle(record, key, model, serverindex.utcnow(), error=error)
        log("no answer ({}): {}; next try after {}".format(error.kind, error, record.get("retry") or "a new key"),
            xbmc.LOGWARNING)
    except Exception:  # a bug must not end the daily work
        log(traceback.format_exc(), xbmc.LOGERROR)
        return record.get("state")
    else:
        ai.settle(record, key, model, serverindex.utcnow(), result, answer)
        data = record["input"]
        log("{} chosen of {} candidates, {} of {} reasons; {} tokens in, {} out; {:.1f} s, {} tries ({})".format(
            len(result["chosen"]), len(data.get("candidates") or []), len(result["reasons"]),
            len(data.get("picks") or []), answer.usage.get("prompt"), answer.usage.get("output"), answer.seconds,
            answer.tries, answer.model))
    finally:
        client.close()
    ai.write(path(), record)
    changed()
    return record.get("state")
