"""¿Qué vemos?: three picks for the couple from what they feel like, typed or said (spec: ¿Qué vemos?).

The plugin's window (resources/lib/quevemos.py) asks Gemini once a request with Buscar's AI (kodyfin.ai.couple:
the request read locally, the prepared pool, the candidates' cards, the user's services' titles after the
server's) and shows the dozen it names three at a time; Otras tres shows the next three, and after the last
asks again without them. This module is what needs no Kodi:

- sets(): the picks as threes, Jellyfin first (CLAUDE.md, Outside titles): a three opens with the server's
  titles and takes one of the user's services' at most, after two of the server's, never a three of theirs
  alone;
- left_out(): the titles never offered, read at the question as the pool may be a day old: what the
  household watched as far as Kodyfin can know (the Trakt account's titles, titles.json), what was put aside
  (kodyfin.dismissed), the series under way and what earlier threes showed;
- watching(): the series under way, from Seguir viendo's kept cards, which go to Gemini as part of the
  household's history (the anime the household follows among them).

Pure: no Kodi imports.
"""

from . import providers

SIZE = 3  # a three
OUTSIDE_AFTER = 2  # the server's titles a three holds before one of the user's services'
# A card's picture, 528x297 drawn (AiIncludes.xml's QueVemosCard), with the focus's 1.06 and a third more for
# sharpness, as present's cards keep: the server's backdrop, and TMDb's for a title of the user's services
PICTURE = {"fillWidth": 720, "fillHeight": 405}
TMDB_BACKDROP = "w500"


def sets(server, outside=(), size=SIZE):
    """The picks as threes, in Gemini's order: two of the server's and one of the user's services' while both
    last, else the server's alone; the user's services' left once the server's run out go unshown (never a
    three of theirs alone, never their first place)."""
    server, outside = list(server), list(outside)
    found = []
    while server:
        if outside and len(server) >= OUTSIDE_AFTER:
            found.append(server[:OUTSIDE_AFTER] + [outside.pop(0)])
            server = server[OUTSIDE_AFTER:]
        else:
            found.append(server[:size])
            server = server[size:]
    return found


def tmdb_keys(catalog, refs):
    """The title keys of the catalog's titles a TMDb key names ("Movie:603", as Trakt's titles and the
    dismissed list name them). catalog.by_tmdb: {(kind, TMDb id): key}."""
    by_tmdb = catalog.by_tmdb
    found = set()
    for ref in refs or ():
        kind, _, tmdb_id = str(ref).partition(":")
        key = by_tmdb.get((kind, tmdb_id))
        if key:
            found.add(key)
    return found


def watching(items, group_of):
    """The title keys of the series under way and the films begun, from Seguir viendo's kept cards (the
    plugin's pages/continue.json: an episode names its series), in the row's order, each once. group_of:
    {item id: title key} (the pool's catalog)."""
    keys = []
    for item in items or ():
        item_id = item.get("SeriesId") if item.get("Type") == "Episode" else item.get("Id")
        key = group_of.get(item_id) if item_id else None
        if key and key not in keys:
            keys.append(key)
    return keys


def left_out(catalog, aside=(), under_way=(), shown=()):
    """The title keys the candidates leave out at a question, besides what the pool already does (begun and
    disliked as the daily pass knew): the server's titles the Trakt account watched or the dismissed list holds
    (aside: their TMDb keys, "Movie:603", as onservices.Services.put_aside gives them), the titles under way and
    those earlier threes showed."""
    return tmdb_keys(catalog, aside) | set(under_way) | set(shown)


def outside_key(entry):
    """'Movie:603' of a title of the user's services (kodyfin.searchservices' entry)."""
    return providers.key(entry.get("kind"), entry.get("tmdb"))

