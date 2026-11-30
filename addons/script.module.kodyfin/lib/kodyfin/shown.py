"""What each of Inicio's rows lists, so a title just watched reloads only the rows that show it.

Every row of Inicio that shows watched marks carries Window(Home)'s kodyfin.watched in its path,
and each its own kodyfin.w.<list id> (the skin's Rows.xml, written by tools/skin_assets.py, with
list=<list id>). The row's plugin call notes the ids of the cards it lists (note); once a title
played is marked, the service sets kodyfin.w.<list id> of the rows that show it or one of its
copies (showing), and only those load again. Before, a film or an episode that ended watched
reloaded every row reached on Inicio at once, some twenty plugin calls three at a time, just as
the user came back to it (spec: Performance). kodyfin.watched still reloads them all, for what
changes every row: an account changed, Trakt's marks, the daily copies marked.

No Kodi imports: the caller passes the folder (the plugin's page cache, FOLDER in it).
"""

import json
import os

FOLDER = "shown"  # in the plugin's page cache (pages/shown)
PROPERTY = "kodyfin.w.{}"  # Window(Home)'s property of one row, by its list id


def _path(folder, list_id):
    return os.path.join(folder, "{}.json".format(int(list_id)))  # an id, never a path


def note(folder, list_id, ids):
    """The row of list_id lists these ids now (its cards' own; a film's other copies are found by
    the service). Written whole and then moved, as rows load several at once."""
    path = _path(folder, list_id)
    os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(sorted({item_id for item_id in ids if item_id}), stored)
    os.replace(temporary, path)


def showing(folder, ids):
    """The list ids (int) of the rows that last listed one of ids. A row's note that cannot be read
    counts as showing them: a reload too many costs less than a mark gone wrong."""
    wanted = {item_id for item_id in ids if item_id}
    if not wanted:
        return []
    try:
        names = os.listdir(folder)
    except OSError:
        return []
    found = []
    for name in names:
        stem, extension = os.path.splitext(name)
        if extension != ".json" or not stem.isdigit():
            continue
        try:
            with open(os.path.join(folder, name), encoding="utf-8") as stored:
                listed = json.load(stored)
            if not isinstance(listed, list):
                raise ValueError("not a list")
        except (OSError, ValueError):
            found.append(int(stem))
            continue
        if wanted.intersection(listed):
            found.append(int(stem))
    return sorted(found)
