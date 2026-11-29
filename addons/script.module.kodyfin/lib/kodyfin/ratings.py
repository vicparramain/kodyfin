"""No me gusta, Me gusta, Me encanta: the user's rating of a film or series, as Netflix asks for
it (spec: When a film ends). The end-of-film panel, the end of a series and the item pages'
Valorar all rate through rate(), the one function every caller uses.

- It is the user's own data in Jellyfin, so every Jellyfin app keeps it and no account is
  needed: No me gusta and Me gusta set the item's likes false or true (/UserItems/{id}/Rating),
  Me encanta sets a like and makes the title a favourite, which is Mi lista (kodyfin.mylist).
- The current rating shows as selected, and pressing it again takes it back: the caller passes
  the rating wanted (NONE to take it back), worked out from what it showed.
- Jellyfin keeps a like as a Rating of 10 and a dislike as 1 (its Likes is Rating >= 6.5), and
  cannot list what a user disliked: its Dislikes filter returns everything not liked (12.4.0:
  every item on the server). So kodyfin keeps its own record of what it rated (FILENAME, in the
  plugin's profile), which the daily work asks the server about again: the server's answer wins,
  so a rating changed in another app is followed.
- The record also knows whether Me encanta added the favourite: taking Me encanta back, or
  changing it, removes the favourite only then, and keeps one the user had saved in Mi lista
  before. And it tells Me gusta from Me encanta on a title that is a favourite anyway.
- Other services hear of each rating once Jellyfin has it: rate()'s listeners, which others()
  gives every caller. Trakt is one: with an account connected, the rating is queued for the
  service to send (kodyfin.trakt.queue_rating), as 3, 7 or 10, or its removal.

Pure: the caller passes the Jellyfin client, the paths and a log; no Kodi imports.
"""

import json
import os
import time
from collections import namedtuple

FILENAME = "ratings.json"

DOWN, UP, LOVE, NONE = "down", "up", "love", ""
CHOICES = (DOWN, UP, LOVE)
LIKE_FROM = 6.5  # Jellyfin's MinLikeValue: a Rating of 6.5 or more is a like

# What one rating changed, for the listeners: the item rated, its type ("Movie", "Series"), its
# ids at the other databases (Jellyfin's ProviderIds: Tmdb, Imdb, Tvdb), the rating before and
# after (one of CHOICES, or NONE), whether its favourite changed (True added, False removed, None
# untouched), dry_run (nothing was sent) and the item as the server gave it (name, year, ids)
Change = namedtuple("Change", "item_id kind ids before after favourite dry_run item")
# The three buttons as Trakt's hook names them (kodyfin.trakt.queue_rating); NONE takes it back
TRAKT_CHOICES = {DOWN: "dislike", UP: "like", LOVE: "love"}


def likes_of(user):
    """The item's likes from its user data: True, False or None (not rated)."""
    user = user or {}
    likes = user.get("Likes")
    if likes is None and user.get("Rating") is not None:
        try:
            likes = float(user["Rating"]) >= LIKE_FROM
        except (TypeError, ValueError):
            likes = None
    return likes


def state(user):
    """The rating an item's user data says: LOVE (a like and a favourite), UP, DOWN or NONE."""
    likes = likes_of(user)
    if likes is True:
        return LOVE if (user or {}).get("IsFavorite") else UP
    if likes is False:
        return DOWN
    return NONE


def state_of(items, first=None):
    """The rating of a title from its copies (items with UserData, as several libraries hold a
    film): the first copy that has likes speaks for it (`first`, the one rated, before the
    rest), and any copy that is a favourite makes a like Me encanta, as any copy puts it in Mi
    lista."""
    items = sorted(items or (), key=lambda item: item.get("Id") != first)
    likes = next((likes_of(item.get("UserData")) for item in items
                  if likes_of(item.get("UserData")) is not None), None)
    favourite = any((item.get("UserData") or {}).get("IsFavorite") for item in items)
    if likes is True:
        return LOVE if favourite else UP
    if likes is False:
        return DOWN
    return NONE


def reconcile(server, recorded):
    """The rating to show: the server's, but Me gusta where kodyfin recorded Me gusta for a title
    that is a favourite anyway (saved in Mi lista before or after it was rated)."""
    return UP if server == LOVE and recorded == UP else server


def target(shown, pressed):
    """What pressing a rating asks for: it, or NONE when it is the one shown (taken back)."""
    return NONE if pressed == shown else pressed


# ----- the record (FILENAME in the plugin's profile) -------------------------------------------

def load(path):
    """{item id: {"r": rating, "t": when (Unix seconds), "f": 1 when Me encanta added the
    favourite}}; empty when there is none yet or it cannot be read."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return {}
    if not isinstance(data, dict):
        return {}
    return {str(key): value for key, value in data.items()
            if isinstance(value, dict) and value.get("r") in CHOICES}


def save(path, records):
    """Write the record whole, through a temporary file: the service may read it meanwhile."""
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(records, stored, separators=(",", ":"))
    os.replace(temporary, path)


def recorded(records, item_id):
    """The rating kodyfin recorded for item_id, or NONE."""
    return (records.get(item_id) or {}).get("r") or NONE


def with_rating(records, item_id, rating, love_added, now):
    """The record once item_id is rated `rating` (NONE: no longer rated)."""
    out = dict(records)
    if rating == NONE:
        out.pop(item_id, None)
    else:
        out[item_id] = {"r": rating, "t": int(now), "f": 1 if love_added else 0}
    return out


# ----- what to send ----------------------------------------------------------------------------

def steps(item_id, after, copies, records):
    """What to send to Jellyfin for `item_id` to be rated `after`: [("likes", id, True | False |
    None)] and [("favourite", id, True | False)], and whether Me encanta's favourite stands after.

    copies: {id: user data} of every copy of the title, item_id among them. The likes go on the
    item rated, and a copy rated otherwise loses its rating, so one copy speaks for the title. Me
    encanta makes the item a favourite unless a copy is one already; leaving Me encanta removes
    that favourite only when Me encanta added it."""
    want = None if after == NONE else after != DOWN
    found = []
    if likes_of(copies.get(item_id)) != want:
        found.append(("likes", item_id, want))
    for copy, user in copies.items():
        if copy != item_id and likes_of(user) is not None and likes_of(user) != want:
            found.append(("likes", copy, None))
    favourite = any((user or {}).get("IsFavorite") for user in copies.values())
    entry = records.get(item_id) or {}
    added = bool(entry.get("f")) and entry.get("r") == LOVE
    if after == LOVE:
        if not favourite:
            found.append(("favourite", item_id, True))
            added = True
    elif added:
        if (copies.get(item_id) or {}).get("IsFavorite"):
            found.append(("favourite", item_id, False))
        added = False
    return found, added


def save_after(path, records, item_id, after, todo, done, love_added, now):
    """The record once rate() has sent what it could (done, of todo): unchanged when the server
    refused the item's own likes, the first step; else rated `after`, and Me encanta's favourite
    as it stands (a refused add was not made, a refused removal is still there)."""
    failed = todo[len(done)] if len(done) < len(todo) else None
    if failed and failed[0] == "likes" and failed[1] == item_id:
        return
    favourite = next((step for step in todo if step[0] == "favourite"), None)
    if favourite is not None:
        love_added = (favourite in done) == bool(favourite[2])
    final = with_rating(records, item_id, after, love_added, now)
    if final != records:
        save(path, final)


def others(trakt_folder=None):
    """The services that hear of each rating besides Jellyfin, as rate()'s listeners: callables
    taking the Change, called once Jellyfin has the rating (never in a dry run), so every caller
    (the end panel, the series' end, Valorar) reaches them. trakt_folder: the Trakt account's
    folder (kodyfin.trakt.FOLDER, translated): the rating, or its removal, is queued there for the
    service to send while an account is connected, and nothing is queued without one; no request
    is made here."""
    listeners = []
    if trakt_folder:
        from . import trakt

        def to_trakt(change):
            trakt.queue_rating(trakt_folder, change.item, TRAKT_CHOICES.get(change.after))
        listeners.append(to_trakt)
    return listeners


def rate(api, item_id, after, path, mylist_path, copies=(), dry_run=False, log=None, listeners=(), now=None):
    """Rate a film or series: `after` is one of CHOICES, or NONE to take the rating back.

    api: a jellyfin.Client; path: the record (FILENAME); mylist_path: Mi lista's record
    (kodyfin.mylist.FILENAME); copies: the ids of the title's other copies (the server index's
    group), whose ratings follow. One request reads the copies' user data, then what changes is
    sent. dry_run: it logs what it would send and sends nothing, the record untouched (tested on
    the dev computer, as the server is a friend's). Returns the Change. Raises the client's error
    when the server says no; what was done before stays done, and the record follows it."""
    from . import mylist
    log = log or (lambda message: None)
    now = time.time() if now is None else now
    ids = [item_id] + [copy for copy in copies if copy and copy != item_id]
    found = {item["Id"]: item for item in api.items(ids, fields="ProviderIds", image_types="") if item.get("Id")}
    users = {copy: (found.get(copy) or {}).get("UserData") or {} for copy in ids}
    records = load(path)
    item = found.get(item_id) or {"Id": item_id}
    before = reconcile(state_of([found[copy] for copy in ids if copy in found], item_id), recorded(records, item_id))
    todo, love_added = steps(item_id, after, users, records)
    done = []
    try:
        for what, target_id, value in todo:
            if dry_run:
                log("dry run: would set {} of {} to {}".format(what, target_id, value))
            elif what == "likes":
                api.set_rating(target_id, value)
            elif value:
                mylist.add(api, mylist_path, target_id, now=now)
            else:
                mylist.remove(api, mylist_path, [target_id])
            done.append((what, target_id, value))
    finally:
        if not dry_run:
            save_after(path, records, item_id, after, todo, done, love_added, now)
    favourite = next((bool(value) for what, _, value in done if what == "favourite"), None)
    change = Change(item_id, item.get("Type") or "", dict(item.get("ProviderIds") or {}), before, after, favourite,
                    dry_run, item)
    log("rated {} {}: {} -> {}{}".format(change.kind or "item", item_id, before or "none", after or "none",
                                          " (dry run)" if dry_run else ""))
    if not dry_run:
        for listener in listeners:
            try:
                listener(change)
            except Exception as error:  # another service failing must not undo the rating
                log("rating listener: {}".format(error))
    return change


# ----- what the daily rows read ------------------------------------------------------------------

def states_of(items, records):
    """{item id: rating} of items with their user data (the server's answers about liked,
    favourite and recorded titles, and what the user played), as the server says them, Me gusta
    told from Me encanta by the record; favourites without a like are left out (they are no
    rating)."""
    found = {}
    for item in items or ():
        item_id = item.get("Id")
        rating = reconcile(state(item.get("UserData")), recorded(records, item_id))
        if item_id and rating:
            found[item_id] = rating
    return found
