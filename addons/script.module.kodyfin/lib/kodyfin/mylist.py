"""Mi lista: the user's favourite films and series (Jellyfin's IsFavorite), the last added first.

Every Jellyfin app shows the same favourites, but Jellyfin keeps no date for one. So kodyfin
keeps its own record, a file in the plugin's profile (FILENAME): {item id: when kodyfin added
it, in Unix seconds, or 0 for a favourite a listing saw that was added elsewhere}. Titles with a
date come first, the last added first; the others follow in the server's order, the newest on
the server first (list them sorted by DateCreated, descending).

The record also knows the favourites the last listing saw, so the item menu can say whether an
episode's series is in the list without asking the server (listed).

Mi lista also keeps titles the server does not have (kodyfin.elsewhere, Mi lista para todo), each
with when it was added: mixed puts them among the favourites by that date.

add() and remove() change a favourite on the server and keep the record. The plugin calls them
(the item pages' heart, the item menu), and so can anything else that saves a title, such as the
end-of-film rating's Me encanta. The rest is pure: the caller passes the record.
"""

import json
import os
import time
import zlib

FILENAME = "mylist.json"
# Mi lista's rows, and the type of what each holds
KINDS = (("movies", "Movie"), ("shows", "Series"))
# How many favourites a listing asks for: when it gets fewer, it saw them all, and the record can
# drop the titles that stopped being favourites (synced)
FETCH = 400
# Titles a row of Mi lista holds, so a long list still opens quickly
LIMIT = 100


def load(path):
    """The record: {item id: when kodyfin added it, or 0}. Empty when there is none yet."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return {}
    if not isinstance(data, dict):
        return {}
    return {str(key): float(value) for key, value in data.items() if isinstance(value, (int, float))}


def save(path, records):
    """Write the record whole, through a temporary file: another plugin call may read it meanwhile."""
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(records, stored, separators=(",", ":"))
    os.replace(temporary, path)


def synced(records, ids):
    """The record after a listing that saw every favourite (ids): their dates kept, 0 for the ones
    added elsewhere, and none for titles that are no longer favourites."""
    return {item_id: records.get(item_id, 0.0) for item_id in ids}


def added(records, item_id, now):
    """The record once kodyfin has added item_id at now."""
    out = dict(records)
    out[item_id] = float(now)
    return out


def removed(records, item_ids):
    """The record once item_ids are out of the list."""
    gone = set(item_ids)
    return {item_id: when for item_id, when in records.items() if item_id not in gone}


def listed(records, item_id):
    """Whether item_id was a favourite when the record last heard of it."""
    return item_id in records


def ordered(items, records):
    """Items (the server's order: newest on the server first) as Mi lista shows them: those kodyfin
    added first, the last added first, then the rest in the order they came."""
    def key(position_item):
        position, item = position_item
        when = records.get(item.get("Id"), 0)
        return (0, -when, position) if when else (1, 0, position)
    return [item for _, item in sorted(enumerate(items), key=key)]


def mixed(items, records, others):
    """Mi lista's titles in order: the server's (items, in the server's order: favourites, and the
    titles from elsewhere the server has since, under their dates) and those from elsewhere (others,
    kodyfin.elsewhere's, each with when it was added). Those with a date first, the last added first,
    then the favourites added in another app in the server's order. [("server", item) or ("elsewhere",
    entry)]."""
    dated, undated = [], []
    for position, item in enumerate(items):
        when = records.get(item.get("Id"), 0)
        (dated if when else undated).append((when, position, ("server", item)))
    for position, entry in enumerate(others):
        dated.append((entry.get("added") or 0, len(items) + position, ("elsewhere", entry)))
    dated.sort(key=lambda found: (-found[0], found[1]))
    return [found[2] for found in dated + undated]


def kind_of(item):
    """'movies' or 'shows' for a film or a series, else None (an episode a favourite elsewhere)."""
    return next((kind for kind, item_type in KINDS if item.get("Type") == item_type), None)


def kind_of_other(entry):
    """'movies' or 'shows' for a title from elsewhere (kodyfin.elsewhere)."""
    return next((kind for kind, item_type in KINDS if entry.get("kind") == item_type), None)


def trim(item):
    """What a card of Mi lista needs of a listed item: its video stream alone of all its streams
    (present.quality reads it), so the page cache stays small."""
    out = dict(item)
    if out.get("MediaStreams"):
        video = next((stream for stream in out["MediaStreams"] if stream.get("Type") == "Video"), None)
        out["MediaStreams"] = [video] if video else []
    return out


def version(rows):
    """A short stamp of what the rows show: their titles in order, and what marks them (watched,
    4K; for a title from elsewhere, what is said of where to watch it). Mi lista's rows carry it in
    their paths, so they load again only when it changes."""
    parts = []
    for kind, _ in KINDS:
        part = rows.get(kind) or {}
        badged = set(part.get("4k") or ())
        for item in part.get("items") or ():
            other = item.get("elsewhere")
            if other:
                parts.append("{}:{}:{}".format(kind, other.get("key"), json.dumps(other, sort_keys=True)))
                continue
            played = bool((item.get("UserData") or {}).get("Played"))
            parts.append("{}:{}:{}:{}".format(kind, item.get("Id"), int(played), int(item.get("Id") in badged)))
    return "{:08x}".format(zlib.crc32("|".join(parts).encode("utf-8")))


def add(api, path, item_id, now=None):
    """Add a film or series to Mi lista: a favourite on the server, and kodyfin's date for it.
    Raises the client's error when the server says no; the record changes only after it agreed."""
    api.set_favourite(item_id, True)
    save(path, added(load(path), item_id, time.time() if now is None else now))


def remove(api, path, item_ids):
    """Take a film or series out of Mi lista: every copy of it (item_ids) stops being a favourite.
    Raises the client's error when the server says no for one; the ones done leave the record."""
    done = []
    try:
        for item_id in item_ids:
            api.set_favourite(item_id, False)
            done.append(item_id)
    finally:
        if done:
            save(path, removed(load(path), done))
