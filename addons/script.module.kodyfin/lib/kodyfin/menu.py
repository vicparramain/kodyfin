"""The item menu (mockup 15) as data that travels with each list item.

A long press of OK must open the menu at once, so nothing it shows may come from the
server then. Rows and pages describe each item as they list it (describe), the plugin
keeps that on the list item as its property "menu", and the menu reads it back (read)
and lays out its options (options). The server is asked only once something is picked.

Pure like present.py: the caller passes the texts.

A description is compact JSON, since every card on Inicio carries one. Its keys, each
left out when empty:
  t   Jellyfin's type: Movie, Episode, Series or Season
  id  the item's id
  n   the menu's title: the item's own (an episode's, whose series the line above names), or
      its series' for a season
  e   the line above it, in capitals but for a duration: 'PELÍCULA · 2024 · 1 h 58 min',
      'ORILLA NORTE · T2 E5', 'TEMPORADA 2'
  p   resume position in ticks, as the server has it
  r   runtime in ticks
  w   1 when watched
  y   YouTube id of the trailer
  v   how many versions, when more than one; q the quality of the one that plays ('4K HDR', 'HD')
  s   an episode's series
  k   a season's number (0 for the specials)
  c   1 on a Seguir viendo card, which offers Quitar de Seguir viendo
  x   a series' next episode, {"id", "l": label, "p": ticks, "v": value, "a": 1 when some of the
      series was seen}, or null when there is none. Absent when the lister did not know it: the
      menu asks the server then.
  f   1 when a film or series is in Mi lista (the server's favourite) as it was listed. An
      episode's line is about its series, which the plugin looks up in kodyfin.mylist's record.
"""

import json
from collections import namedtuple

from . import pages
from .present import Texts as _CardTexts
from .present import clean_title, duration_text, episode_reference, quality, season_name

Option = namedtuple("Option", "kind label icon value")


class Texts(_CardTexts):
    """present.Texts and the menu's own lines. English here; the plugin fills them from strings.po.

    mark_seen and mark_unseen (present.Texts) serve films and series; Spanish needs another
    form for an episode ("visto": el capítulo).
    """
    watch_trailer = "Watch the trailer"
    choose_version = "Choose a version"
    mark_seen_episode = "Mark as watched"
    mark_unseen_episode = "Mark as unwatched"
    go_to_series = "Go to the series"
    remove_from_continue = "Remove from Continue watching"
    season_seen = "Mark season {number} as watched"
    season_unseen = "Mark season {number} as unwatched"
    specials_seen = "Mark the specials as watched"
    specials_unseen = "Mark the specials as unwatched"
    list_add = "Add to My list"
    list_remove = "Remove from My list"
    recap = "Catch me up"


def eyebrow(item, texts):
    """'ORILLA NORTE · T2 E5' or 'PELÍCULA · 2024 · 1 h 58 min': the line above a dialog's title,
    in capitals but for the duration, which reads as everywhere else."""
    if item.get("Type") == "Episode":
        reference = episode_reference(item, texts.episode_ref, texts)  # none for an extra never numbered
        parts = [(item.get("SeriesName") or "").upper()] + ([reference.upper()] if reference else [])
    else:
        _, year = clean_title(item.get("Name"), item.get("ProductionYear"))
        runtime = pages.seconds(item.get("RunTimeTicks"))
        parts = [(texts.show if item.get("Type") == "Series" else texts.movie).upper()]
        if year:
            parts.append(str(year))
        if runtime:
            parts.append(duration_text(runtime, texts))
    return texts.separator.join(part for part in parts if part)


def _versions(item):
    """(how many versions, quality of the one that plays, as the page's Versión button says it).
    A page's item has its media sources; a row's has their count (MediaSourceCount, which the
    server leaves out when it is 1) and the streams of the version that plays, or only its size
    when the row skips the streams (present.quality reads either)."""
    if item.get("MediaSources"):
        found = pages.versions(item)
        return len(found), found[0].quality
    return item.get("MediaSourceCount") or 1, quality(item)


def _next_episode(page):
    """A series page's next episode as the menu offers it: the page's own Seguir con button."""
    button = next((button for button in page.buttons if button.kind == "next"), None)
    if not button or not page.next_episode_id:
        return None
    upnext = {"id": page.next_episode_id, "l": button.label}
    if page.next_ticks:
        upnext["p"] = page.next_ticks
    if button.value:
        upnext["v"] = button.value
    return upnext


def facts(item, texts, in_continue=False, page=None):
    """What the item menu needs to know about a Jellyfin item, as a dict (keys above).

    in_continue: the item is a Seguir viendo card. page: the item's page (pages.series_page),
    which knows a series' next episode; without it a series' next episode stays unknown.
    """
    kind = item.get("Type") or ""
    user = item.get("UserData") or {}
    data = {"t": kind, "id": item.get("Id")}
    if user.get("Played"):
        data["w"] = 1
    if kind == "Season":
        number = item.get("IndexNumber")
        data["n"], _ = clean_title(item.get("SeriesName"), None)
        # The tab's own label, not the server's name for it (season_list), which one it could not
        # number keeps (Temporada desconocida)
        data["e"] = season_name(number, texts, item.get("Name")).upper()
        if isinstance(number, int):
            data["k"] = number
        return data

    episode = kind == "Episode"
    # An episode's own title, as it is: the line above already names its series
    if episode and item.get("Name"):
        data["n"] = item["Name"]
    else:
        data["n"], _ = clean_title(item.get("SeriesName") if episode else item.get("Name"),
                                   item.get("ProductionYear"))
    data["e"] = eyebrow(item, texts)
    video = pages.trailer(item)
    if video:
        data["y"] = video
    # In Mi lista: a page knows it of every copy of its film; a row of the copy it lists
    if (getattr(page, "in_list", None) if page is not None else user.get("IsFavorite")) and not episode:
        data["f"] = 1
    if kind == "Series":
        if page is not None:
            data["x"] = _next_episode(page)
            # Some of it seen: Ponme al día has something to tell (its own episode in progress, or
            # any watched)
            if data["x"] and (page.next_ticks or (user.get("PlayedPercentage") or 0) > 0):
                data["x"]["a"] = 1
        return data
    if user.get("PlaybackPositionTicks"):
        data["p"] = user["PlaybackPositionTicks"]
    if item.get("RunTimeTicks"):
        data["r"] = item["RunTimeTicks"]
    count, label = _versions(item)
    if count > 1:
        data["v"] = count
        if label:
            data["q"] = label
    if episode and item.get("SeriesId"):
        data["s"] = item["SeriesId"]
    if in_continue:
        data["c"] = 1
    return data


def describe(item, texts, in_continue=False, page=None):
    """facts() as the compact JSON a list item carries (its property "menu")."""
    return json.dumps(facts(item, texts, in_continue, page), ensure_ascii=False, separators=(",", ":"))


def read(text):
    """A list item's description back as a dict; None when it has none, or not a readable one."""
    try:
        data = json.loads(text or "")
    except (TypeError, ValueError):
        return None
    return data if isinstance(data, dict) and data.get("t") and data.get("id") else None


def complete(data):
    """Whether the menu can open on this description alone: a series needs its next episode."""
    return data.get("t") != "Series" or "x" in data


def list_target(data):
    """What the item menu's Mi lista line adds or removes: the film or series itself, an
    episode's series (Mi lista holds films and series), or None (a season, an episode without
    its series)."""
    kind = data.get("t")
    if kind in ("Movie", "Series"):
        return data.get("id")
    if kind == "Episode":
        return data.get("s")
    return None


def options(data, texts, series_on_show="", listed=None):
    """The menu's lines for a description, in order: [Option(kind, label, icon, value)].

    kind says what picking it does: resume, restart, play, next, trailer, version, series,
    list, unlist, seen, unseen or remove. series_on_show: the series whose page is on screen,
    where Ir a la serie would go nowhere. listed: whether the Mi lista line's title (list_target)
    is in Mi lista, when the caller knows better than the description (a change since it was
    listed, an episode's series); by default the description's f.
    """
    kind = data.get("t")
    played = bool(data.get("w"))
    if kind == "Season":
        number = data.get("k")
        if number == 0:
            label = texts.specials_unseen if played else texts.specials_seen
        elif isinstance(number, int):
            label = (texts.season_unseen if played else texts.season_seen).format(number=number)
        else:  # a season the server could not number: the season on show, never 'temporada None'
            label = texts.mark_unseen if played else texts.mark_seen
        return [Option("unseen" if played else "seen", label, "seen", "")]

    out = []
    position, runtime = pages.seconds(data.get("p")), pages.seconds(data.get("r"))
    # Watched with a resume point: being watched again, so it resumes (pages.progress)
    in_progress = position > 0
    if kind == "Series":
        upnext = data.get("x")
        if upnext:
            out.append(Option("next", upnext.get("l") or texts.play, "play", upnext.get("v") or ""))
    elif in_progress:
        remaining = (texts.remaining.format(time=duration_text(runtime - position, texts))
                     if runtime > position else "")
        out.append(Option("resume", texts.resume_from.format(time=pages.clock(position)), "play", remaining))
        out.append(Option("restart", texts.from_start, "restart", ""))
    else:
        out.append(Option("play", texts.play, "play", ""))
    if recap_offered(data):
        out.append(Option("recap", texts.recap, "recap", ""))
    if data.get("y"):
        out.append(Option("trailer", texts.watch_trailer, "trailer", ""))
    if (data.get("v") or 0) > 1:
        out.append(Option("version", texts.choose_version, "versions", data.get("q") or ""))
    if kind == "Episode" and data.get("s") and data["s"] != series_on_show:
        out.append(Option("series", texts.go_to_series, "series", ""))
    # Mi lista (mockup 37): an empty heart adds, a full one removes; an episode's is its series'
    if list_target(data):
        if listed is None:
            listed = bool(data.get("f"))
        out.append(Option("unlist", texts.list_remove, "heartfull", "") if listed
                   else Option("list", texts.list_add, "heart", ""))
    female = kind in ("Movie", "Series")  # la película, la serie; el capítulo
    if played:
        out.append(Option("unseen", texts.mark_unseen if female else texts.mark_unseen_episode, "seen", ""))
    else:
        out.append(Option("seen", texts.mark_seen if female else texts.mark_seen_episode, "seen", ""))
    if kind in ("Movie", "Episode") and (data.get("c") or in_progress):
        out.append(Option("remove", texts.remove_from_continue, "remove", ""))
    return out


def recap_offered(data):
    """Whether Ponme al día (kodyfin.recap) has something to tell of an item: a film in progress, an
    episode in progress or Seguir viendo's next one (its series'), a series begun with a next episode."""
    kind = data.get("t")
    if kind == "Movie":
        return bool(data.get("p")) and not data.get("w")
    if kind == "Episode":
        return bool(data.get("s")) and bool(data.get("p") or data.get("c"))
    if kind == "Series":
        return bool((data.get("x") or {}).get("a"))
    return False


def recap_title(data):
    """The film or series a description's Ponme al día is about: the film, an episode's series, the
    series."""
    return data.get("s") if data.get("t") == "Episode" else data.get("id")


def as_item(data):
    """Just enough of the Jellyfin item for rows.hide_key (Quitar de Seguir viendo)."""
    item = {"Id": data.get("id"), "Type": data.get("t"), "UserData": {"PlaybackPositionTicks": data.get("p") or 0}}
    if data.get("s"):
        item["SeriesId"] = data["s"]
    return item
