"""Titles of the user's services put aside from an outside card's menu (spec: Discovery, Outside titles).

No me interesa: the title never shows again as a suggestion (Inicio's rows, the person page's En tus
servicios). Ya la he visto: the same, and the title goes to the Trakt account's history (kodyfin.trakt's
outbox, which the service sends), which is how Kodyfin learns what was watched on Netflix or another
service: Trakt's watched titles are left out of every suggestion too. Both are kept here, in the plugin's
profile, and No me interesa is never sent anywhere.

Mi lista is the user's own list, not a suggestion: what they saved stays there.

Pure: no Kodi imports.
"""

import json
import os
import time

FILENAME = "dismissed.json"  # in the plugin's profile
NOT_FOR_ME, SEEN = "no", "seen"
KEEP = 5000  # titles kept, the newest: years of No me interesa


def load(path):
    """{title key ("Movie:603"): {"why": NOT_FOR_ME or SEEN, "at": epoch seconds}}; {} when there is none."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return {}
    titles = data.get("titles") if isinstance(data, dict) else None
    if not isinstance(titles, dict):
        return {}
    return {str(key): value for key, value in titles.items() if isinstance(value, dict)}


def keys(path):
    """The title keys put aside, whatever the reason."""
    return set(load(path))


def add(path, title_key, why, now=None):
    """Put a title aside (why: NOT_FOR_ME or SEEN), read again right before writing so another call's
    stay. Through a temporary file, as a row may read it meanwhile. Returns the titles kept."""
    titles = load(path)
    titles[title_key] = {"why": why, "at": int(time.time() if now is None else now)}
    if len(titles) > KEEP:
        newest = sorted(titles.items(), key=lambda pair: pair[1].get("at", 0), reverse=True)[:KEEP]
        titles = dict(newest)
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = "{}.{}.tmp".format(path, os.getpid())
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump({"titles": titles}, stored, separators=(",", ":"))
    os.replace(temporary, path)
    return titles
