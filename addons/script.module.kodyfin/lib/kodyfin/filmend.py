"""The end of a film and of a series' last episode (mockups 38 and 39): over the credits, the
rating (kodyfin.ratings) and, for a film, Más como esta, titles the server has to watch next.

When the panel shows is the skips' plan's to say (kodyfin.skipping, Session.end_windows); what it
shows is worked out here, ahead, while the film plays: the service gathers it once the film is
half way through and publishes it as Window(Home) properties kodyfin.end.*, so nothing waits at
the moment the credits start and the skin draws it with no Python at all.

- Más como esta: Jellyfin's similar items for the film and TMDb's recommendations for it that
  the server has (the server index maps TMDb's ids), merged into one order: titles both name
  first, then TMDb's and Jellyfin's in turn. One card per title however many libraries hold it,
  4K when any copy is; watched titles, the film itself, titles rated No me gusta and those only
  in a hidden library are left out, and children's titles too after a film that is not one
  (rows.DISCOVERY_SKIP), unless nothing else is left.
- The series end: the series' name, the episode ("T3 E6"), whether the series has ended (Has
  terminado) or is still going (Estás al día), and its rating.

Pure but for gather(), which takes the clients; no Kodi imports.
"""

from . import duplicates, present

CARDS = 8  # Más como esta's cards, the panel's static items (Custom_1183_End.xml)
SIMILAR = 24  # Jellyfin's suggestions asked for, as many are watched or copies
RECOMMENDED = 20  # TMDb's recommendations kept, its first page
PREFIX = "end."
CARD_KEYS = ("", ".id", ".kind", ".meta", ".art", ".logo", ".mode", ".tone", ".is4k")


def merged(similar, recommended, key_of):
    """Jellyfin's similar items and TMDb's recommendations (items, each list in its own order) as
    one order, one item per title (key_of(item): its group): titles both name first, by their
    places in the two lists, then TMDb's and Jellyfin's in turn, TMDb's first."""
    places = {}
    for source, items in ((0, recommended), (1, similar)):
        for place, item in enumerate(items):
            key = key_of(item)
            if key is None:
                continue
            entry = places.setdefault(key, [None, None, item])
            if entry[source] is None:
                entry[source] = place

    def order(key):
        tmdb, jellyfin, _ = places[key]
        if tmdb is not None and jellyfin is not None:
            return (0, tmdb + jellyfin, tmdb)
        return (1, 2 * tmdb if tmdb is not None else 2 * jellyfin + 1, 0)
    return [places[key][2] for key in sorted(places, key=order)]


def related(film_key, similar, recommended, key_of, banned=(), grown_up=None, limit=CARDS):
    """Más como esta's items, in order: one per title, without the film (film_key), watched titles
    or titles in banned (keys: rated No me gusta, only in a hidden library). grown_up: the keys
    with a copy outside the children's libraries, after a film that is not for children; their
    others are left out unless that leaves nothing (None: no filter)."""
    banned = set(banned) | {film_key}
    kept = [item for item in merged(similar, recommended, key_of)
            if key_of(item) not in banned and not (item.get("UserData") or {}).get("Played")]
    if grown_up is not None:
        adult = [item for item in kept if key_of(item) in grown_up]
        kept = adult or kept
    return kept[:limit]


def card_line(item, texts):
    """The line under a card (mockup 38): 'Película · 2022 · 1 h 41 min', or for a series
    'Serie · 2019 – 2023'."""
    series = item.get("Type") == "Series"
    parts = [texts.show if series else texts.movie]
    if series:
        years = present.series_years(item)
        if years:
            parts.append(years)
    else:
        _, year = present.clean_title(item.get("Name"), item.get("ProductionYear"))
        if year:
            parts.append(str(year))
        runtime = (item.get("RunTimeTicks") or 0) / float(present.TICKS_PER_SECOND)
        if runtime:
            parts.append(present.duration_text(runtime, texts))
    return texts.separator.join(parts)


def card_values(item, texts, image_url, is4k=False, dark_logos=()):
    """{suffix: text} for one card of the panel (CARD_KEYS): its title, id, kind (movie or
    series: the page it opens), line, art (a landscape thumb, else a backdrop), clear logo over a
    backdrop, title mode (none: the thumb carries the title; logo; text), fallback tone and 4K."""
    card = present.card(item, texts, image_url, dark_logos=dark_logos, is4k=is4k)
    return {"": card.title, ".id": card.item_id, ".kind": "series" if card.kind == "series" else "movie",
            ".meta": card_line(item, texts), ".art": card.art.get("landscape", ""),
            ".logo": card.art.get("clearlogo", "") if card.title_mode == "logo" else "",
            ".mode": card.title_mode, ".tone": card.tone, ".is4k": "true" if card.is4k else ""}


def properties(head, cards):
    """{key: text} for Window(Home).Property(kodyfin.end.<key>), every key always present ('' when
    off). head: the panel's own values (id, kind, rated, title, line, ended, fav: see describe());
    cards: [{suffix: text}] in order, at most CARDS; cards says how many."""
    values = {key: head.get(key, "") for key in ("id", "kind", "rated", "title", "line", "ended", "fav")}
    values["cards"] = str(len(cards[:CARDS])) if cards else ""
    for place in range(1, CARDS + 1):
        card = cards[place - 1] if place <= len(cards) else {}
        for suffix in CARD_KEYS:
            values["c{}{}".format(place, suffix)] = card.get(suffix, "")
    return {PREFIX + key: value for key, value in values.items()}


def keys():
    """Every property properties() writes (kodyfin.end.*, without "kodyfin."), to clear them."""
    return list(properties({}, []))


def describe(item, texts, rated, series=None, episode=None):
    """The panel's own values: for a film (item), or for a series' last episode (series, and the
    episode that ends it): id (the title rated: the film, or the series), kind (movie or series),
    rated (the rating shown, kodyfin.ratings), title, line ("T3 E6"), ended (the series has ended:
    Has terminado, else Estás al día) and fav (a favourite already: no note about Mi lista)."""
    if series is not None:
        title, _ = present.clean_title(series.get("Name"), None)
        season, number = (episode or {}).get("ParentIndexNumber"), (episode or {}).get("IndexNumber")
        line = texts.episode_ref.format(season=season, episode=number) if None not in (season, number) else ""
        rated_item = series
        kind, ended = "series", "1" if series.get("Status") == "Ended" else ""
    else:
        title, _ = present.clean_title(item.get("Name"), item.get("ProductionYear"))
        line, rated_item, kind, ended = "", item, "movie", ""
    return {"id": rated_item.get("Id") or "", "kind": kind, "rated": rated or "", "title": title, "line": line,
            "ended": ended,
            "fav": "1" if (rated_item.get("UserData") or {}).get("IsFavorite") else ""}


def gather(api, film, index=None, hidden=(), kids=(), disliked=(), tmdb_refs=(), image_fields=None):
    """Más como esta for a film, from the server: (items in order, ids of those to badge 4K).

    api: jellyfin.Client; index: a ready serverindex.ServerIndex, or None (then Jellyfin's
    suggestions alone, copies merged by their ids at the other databases); hidden and kids: the
    ids of the libraries kodyfin never shows and of the children's ones; disliked: the ids rated
    No me gusta (the ratings record); tmdb_refs: TMDb's recommendations for the film,
    [(kind, TMDb id)] in its order. Two or three requests: the suggestions, the recommended
    titles by id, and nothing else."""
    from .jellyfin import LIGHT_FIELDS
    fields = image_fields or LIGHT_FIELDS
    similar = api.similar(film["Id"], SIMILAR, fields)
    recommended = []
    if index is not None and tmdb_refs:
        found = index.tmdb_titles(list(tmdb_refs)[:RECOMMENDED], hidden)
        ids = [found[ref].id for ref in tmdb_refs if ref in found]
        if ids:
            by_id = {item.get("Id"): item for item in api.items(list(dict.fromkeys(ids)), fields=fields)}
            recommended = [by_id[item_id] for item_id in ids if item_id in by_id]
    if index is None:  # copies merged by their ids at the other databases; a dislike by its id
        disliked = set(disliked)
        similar = [item for item in similar if item.get("Id") not in disliked]
        kept = related(duplicates.group_key(film), similar, recommended, duplicates.group_key)
        return kept, {item["Id"] for item in kept if duplicates.is_4k(item)}
    stored = index.keys([item.get("Id") for item in similar + recommended] + [film["Id"]] + list(disliked))

    def key_of(item):
        return stored.get(item.get("Id")) or duplicates.group_key(item)
    film_key = key_of(film)
    known = {key_of(item) for item in similar + recommended if item.get("Id") in stored}
    banned = {stored[item_id] for item_id in disliked if item_id in stored}
    banned |= known - index.visible_groups(known, hidden)  # only in a hidden library: no card
    grown_up = None
    outside = set(hidden) | set(kids)
    # A film for grown-ups has a copy outside the children's libraries: then only such titles
    if kids and index.visible_groups({film_key}, outside):
        grown_up = index.visible_groups(known, outside)
    kept = related(film_key, similar, recommended, key_of, banned, grown_up)
    badged = index.groups_4k({key_of(item) for item in kept})
    return kept, {item["Id"] for item in kept if key_of(item) in badged or duplicates.is_4k(item)}
