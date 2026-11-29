"""Duplicates: the same film or series in several libraries is one entry.

The server keeps copies in thematic libraries (a film in Novedades, in Películas and in
Películas 4K), each with its own Jellyfin id. Copies group by TMDb id, then IMDb id, then
title and year, always within one type: TMDb numbers films and series separately.

Pure functions: no Kodi, no network, no database. The server index (serverindex.py)
stores each item's group key and which copies are 4K.
"""

import re
import unicodedata
from collections import namedtuple

from .present import clean_title, quality

GROUPED = ("Movie", "Series")

# One copy of a group, as the server index knows it.
Member = namedtuple("Member", "id library is4k added")


def provider_id(item, provider):
    """The item's id at a provider ('Tmdb', 'Imdb', 'Tvdb'), whatever the key's case, or None."""
    for key, value in (item.get("ProviderIds") or {}).items():
        if key.lower() == provider.lower():
            value = str(value or "").strip().lower()
            return value if value.strip("0") else None  # '' and '0' mean no id
    return None


def normal_title(name):
    """'¡Vámonos, Peña!' -> 'vamonos pena': no case, accents or punctuation."""
    decomposed = unicodedata.normalize("NFKD", name or "")
    plain = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    return " ".join(re.sub(r"[\W_]+", " ", plain.casefold()).split())


def group_key(item):
    """What makes two items one entry: 'Movie:tmdb:1001', else 'Movie:imdb:tt9000001', else
    'Movie:title:hielo fino:2024'. Anything else stays on its own: 'id:' and its Jellyfin id."""
    kind = item.get("Type")
    if kind in GROUPED:
        for provider in ("Tmdb", "Imdb"):
            value = provider_id(item, provider)
            if value:
                return "{}:{}:{}".format(kind, provider.lower(), value)
        title, year = clean_title(item.get("Name"), item.get("ProductionYear"))
        title = normal_title(title)
        if title and year:
            return "{}:title:{}:{}".format(kind, title, year)
    return "id:{}".format(item.get("Id"))


def is_4k(item):
    """A row item that is 4K by its own video stream (present.quality's rule)."""
    return quality(item).startswith("4K")


def drop_duplicates(items, key=group_key, groups_4k=(), skip=()):
    """One card per group, where its first member stood in the row.

    key: the group key of an item (the index's stored one, else group_key).
    groups_4k: keys of the groups that have a 4K copy anywhere on the server.
    skip: keys left out altogether, such as the film whose Más como esta this is.
    Returns [(item, is4k)]: is4k when any copy is 4K, in the row or on the server.
    """
    kept, where = [], {}
    for item in items:
        group = key(item)
        if group in skip:
            continue
        if group in where:
            if is_4k(item):
                kept[where[group]][1] = True
            continue
        where[group] = len(kept)
        kept.append([item, is_4k(item) or group in groups_4k])
    return [(item, flag) for item, flag in kept]


def best_first(members, preferred=None):
    """The copies of a group in the order to offer them: the one to play by default first.

    The highest resolution wins, and the index knows it as the 4K flag. Between equals,
    the copy the user opened (preferred), then the newest file.
    """
    return sorted(members, key=lambda m: (bool(m.is4k), m.id == preferred, m.added or "", m.id), reverse=True)


def default_version(members, preferred=None):
    """The id to play when the user picks no version, or preferred when the group is unknown."""
    ordered = best_first(members, preferred)
    return ordered[0].id if ordered else preferred
