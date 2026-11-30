"""Mi lista's titles from elsewhere: films and series the server does not have, saved with where to
watch them in Spain (Mi lista para todo, approved 30 November 2026).

Jellyfin keeps favourites of what it has only, and Trakt's watchlist is the user's own: neither is
written for these. Kodyfin keeps them in the plugin's profile (FILENAME): each title by its type and TMDb
id, with its name, year and poster as TMDb gave them when it was added, and when that was, so Mi lista
mixes them with the favourites, the last added first. Where to watch them, and what the hero says of
them, live in kodyfin.providers' cache.

Pure: no Kodi.
"""

import json
import os
import re

from . import genres, present

FILENAME = "elsewhere.json"
LIMIT = 300  # titles the list keeps, the newest

KINDS = ("Movie", "Series")


def key(kind, tmdb_id):
    """'Movie:550', as kodyfin.providers names a title."""
    return "{}:{}".format(kind, tmdb_id)


def key_of(entry):
    return key(entry.get("kind"), entry.get("tmdb"))


def group_key(entry):
    """The server index's key for the same title (kodyfin.duplicates.group_key): 'Movie:tmdb:550'."""
    return "{}:tmdb:{}".format(entry.get("kind"), entry.get("tmdb"))


def _valid(entry):
    return (isinstance(entry, dict) and entry.get("kind") in KINDS and re.match(r"^\d+$", str(entry.get("tmdb") or ""))
            and entry.get("title"))


def load(path):
    """The titles, the last added first: [{"kind", "tmdb", "title", "year", "poster", "added"}]. Empty
    when there is none yet."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return []
    titles = data.get("titles") if isinstance(data, dict) else None
    return [entry for entry in titles or () if _valid(entry)]


def save(path, titles):
    """Write the list whole, through a temporary file: a page may read it meanwhile."""
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = "{}.{}.tmp".format(path, os.getpid())
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump({"titles": titles}, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)


def made(kind, tmdb_id, title, year=None, poster="", now=0):
    """A title as the list keeps it."""
    entry = {"kind": kind, "tmdb": str(tmdb_id), "title": title, "added": int(now)}
    if year:
        entry["year"] = int(year)
    if poster:
        entry["poster"] = poster
    return entry


def added(titles, entry, limit=LIMIT):
    """The list once entry is in it, first (added again, it moves first)."""
    wanted = key_of(entry)
    return ([entry] + [other for other in titles if key_of(other) != wanted])[:limit]


def removed(titles, title_keys):
    """The list without the titles of title_keys ('Movie:550')."""
    gone = set(title_keys)
    return [entry for entry in titles if key_of(entry) not in gone]


def has(titles, title_key):
    return any(key_of(entry) == title_key for entry in titles)


def find(titles, title_key):
    return next((entry for entry in titles if key_of(entry) == title_key), None)


# ----- what a card and the hero show -------------------------------------------------------

def title_of(entry, details):
    """The name to show: TMDb's Spanish one as last refreshed, else the one kept when it was added."""
    return (details or {}).get("title") or entry.get("title") or ""


def meta(entry, details, texts):
    """'Película · 2024 · 1 h 52 min · Drama · Romance', or 'Serie · 2019 – 2023 · Crimen', as the
    server's cards say it (kodyfin.present.card): a series' years and no length."""
    details = details or {}
    series = entry.get("kind") == "Series"
    year = details.get("year") or entry.get("year")
    parts = [texts.show if series else texts.movie]
    if series and year and details.get("end") and details["end"] != year:
        parts.append(u"{} – {}".format(year, details["end"]))
    elif year:
        parts.append(str(year))
    if not series and details.get("runtime"):
        parts.append(present.duration_text(details["runtime"] * 60, texts))
    parts.extend(genres.distinct(details.get("genres"), 2))
    return texts.separator.join(parts)


# TMDb's average of a handful of votes says little: a rating shows from this many
MIN_VOTES = 10


def rating(details, texts):
    """'7,2', TMDb's average, as the server's cards show theirs; "" with too few votes."""
    details = details or {}
    if (details.get("votes") or 0) < MIN_VOTES:
        return ""
    return present.rating_text(details.get("rating"), texts)


def eyebrow(entry, texts, nowhere=""):
    """'PELÍCULA · 2021 · NO DISPONIBLE': the line above a dialog's title."""
    word = texts.show if entry.get("kind") == "Series" else texts.movie
    parts = [word, str(entry.get("year") or ""), nowhere]
    return texts.separator.join(part for part in parts if part).upper()


def described(entry, cached, installed, texts, words, services, rent_buy=False, logos=None):
    """What Mi lista's card and hero show of a title from elsewhere (L31), as its page keeps it, or None
    when none of the user's services has it (services: kodyfin.providers.chosen; rent_buy: Mostrar alquiler
    y compra): such a title stays in the list, unseen, and comes back once a service of theirs has it (or
    the server: Jellyfin's card then). cached is its entry in kodyfin.providers' cache (details in "about",
    offers), or None; installed the TV's apps as last noted (None: not known); texts present.Texts, words
    providers.Texts; logos TMDb's catalogue (providers.catalog), for its service's logo."""
    from . import providers
    cached = cached or {}
    details = cached.get("about") or {}
    found = providers.mine(providers.unpacked(cached.get("offers")), services, rent_buy)
    if not found:
        return None
    title = title_of(entry, details)
    return {
        "key": key_of(entry), "kind": entry["kind"], "tmdb": entry["tmdb"], "title": title,
        "year": details.get("year") or entry.get("year") or "",
        "poster": details.get("poster") or entry.get("poster") or "", "backdrop": details.get("backdrop") or "",
        "meta": meta(entry, details, texts), "rating": rating(details, texts), "plot": details.get("overview") or "",
        # Its name at the hero's middle size at most: the line of where sits above it
        "size": "s" if present.title_size(title) == "s" else "m",
        "logo": providers.logo_path(found[0], logos), "where": providers.where(found, words),
        "hint": providers.hint(found, installed, words)}
