"""What plays, for the player's OSD and its panels (mockups 07 to 09 and 17).

Pure: the service passes the item it fetched from Jellyfin (/Items/{id}: the film or episode,
with its people), for an episode its series (genres, rating and age come from there when the
episode has none), and the texts localised from the plugin's strings.po. It publishes the
result as Window(Home) properties kodyfin.np.<key> (PlayerIncludes.xml reads them).
"""

import re

from . import fit, genres, pages
from .present import clean_title, duration_text, rating_text

TICKS_PER_SECOND = 10000000


def describe(item, texts, series=None):
    """{key: text} for the properties kodyfin.np.<key>:

    id, kind (movie or episode), series (the series id of an episode), title and line (the
    OSD's top: 'Orilla Norte' over 'T2 · E6 · La niebla'), eyebrow (the panels', in capitals as
    the menus' eyebrows: 'ORILLA NORTE · T2 E6' or 'PELÍCULA'), heading, rating ('8,1'), meta
    ('2025 · 52 min · Drama'), age and agew (the badge and its width), facts (air date and
    direction, or a film's credits), plot (cut to the Info panel with an ellipsis) and plotlines
    (the lines it takes there), and cast (how many actors, '' for none).
    """
    series = series or {}
    episode = item.get("Type") == "Episode"
    runtime = (item.get("RunTimeTicks") or 0) / float(TICKS_PER_SECOND)
    year = item.get("ProductionYear") or _year(item.get("PremiereDate"))
    name = item.get("Name") or ""

    meta = [str(year)] if year else []
    if runtime:
        meta.append(duration_text(runtime, texts))
    # Named as the genre tiles and the hero name them: TMDb leaves some series genres in English
    # One genre: the Info panel's row also holds the rating and the age within its 544 px
    meta.extend(genres.distinct(item.get("Genres") or series.get("Genres"), 1))

    if episode:
        title = clean_title(item.get("SeriesName") or series.get("Name"), None)[0]
        season, number = item.get("ParentIndexNumber"), item.get("IndexNumber")
        numbered = season is not None and number is not None
        line = episode_line(item, texts)
        eyebrow = texts.separator.join(
            [title] + ([texts.episode_ref.format(season=season, episode=number)] if numbered else []))
        heading = name or title
        aired = pages.date_text(item.get("PremiereDate"), texts)
        directors = _names(item, "Director")
        facts = texts.separator.join(
            ([texts.aired.format(date=aired)] if aired else [])
            + ([texts.directed.format(names=", ".join(directors))] if directors else []))
        rating = item.get("CommunityRating") or series.get("CommunityRating")
        age = pages.age_text(item.get("OfficialRating") or series.get("OfficialRating"))
    else:
        title = clean_title(name, item.get("ProductionYear"))[0]
        line = texts.separator.join(meta[:2])
        eyebrow = texts.movie
        heading = title
        facts = pages.credits(item, texts)
        rating = item.get("CommunityRating")
        age = pages.age_text(item.get("OfficialRating"))

    actors = [person for person in item.get("People") or [] if person.get("Type") in ("Actor", "GuestStar")]
    plot = fit.clamp(item.get("Overview") or "", *fit.INFO)[0]
    pause_plot = fit.clamp(item.get("Overview") or series.get("Overview") or "", *fit.PAUSE)[0]
    return {
        "id": item.get("Id") or "",
        "kind": "episode" if episode else "movie",
        "series": (item.get("SeriesId") or "") if episode else "",
        "title": title or name,
        "line": line,
        "eyebrow": eyebrow.upper(),
        "heading": heading,
        "rating": rating_text(rating, texts),
        "meta": texts.separator.join(meta),
        "age": age,
        "agew": str(pages.age_width(age)) if age else "",
        "facts": facts,
        "plot": plot,
        "plotlines": str(len(fit.wrap(plot, *fit.INFO[:3]))) if plot else "",
        "pauseplot": pause_plot,
        "cast": str(len(actors)) if actors else "",
    }


def logo_url(item, image_url, dark=()):
    """The clear logo for the pause screen (an episode's is its series'), resized by the server,
    or '' when there is none or it is too dark for our ground (dark: logo tags measured so)."""
    from .present import logo_ref
    owner, tag = logo_ref(item)
    if not owner or not tag or tag in dark:
        return ""
    return image_url(owner, "Logo", tag, maxWidth=640)


# How JellyCon plays the item (its now_playing window property's playback_type)
DIRECT = ("DirectPlay", "DirectStream")
CONVERTING = ("Transcode",)


def method(playback_type):
    """'direct' or 'convert' for the Info panel's line, '' when JellyCon does not say."""
    if playback_type in DIRECT:
        return "direct"
    if playback_type in CONVERTING:
        return "convert"
    return ""


def quality_text(resolution, hdr=""):
    """'4K HDR', '1080p', '720p' or 'SD' from Kodi's VideoPlayer.VideoResolution ('4K', '1080',
    '720', '576', '480', 'SD') and VideoPlayer.HdrType ('hdr10', 'dolbyvision', 'hlg' or '')."""
    resolution = (resolution or "").strip().upper()
    if not resolution:
        return ""
    if resolution in ("4K", "2160", "8K", "4320"):
        text = "4K"
    elif resolution.isdigit() and int(resolution) >= 720:
        text = resolution + "p"
    else:
        text = "SD"
    return text + " HDR" if (hdr or "").strip() else text


def other_versions(item, copies=0):
    """How many other versions there are of what plays: its own other files (MediaSources) and its
    copies in other libraries the server index knows."""
    return max(0, len(item.get("MediaSources") or []) - 1) + max(0, copies)


CAST_ROWS = 20  # the Reparto panel's places


def cast_rows(item, texts, image_url):
    """{key: text} for the Reparto panel (mockup 08): p1 to p20, each with .role ('como Inés'),
    .photo (resized by the server), .initials and .tone for one without a photo, and pcount."""
    people = pages.cast(item, texts, image_url, limit=CAST_ROWS)
    rows = {"pcount": str(len(people)) if people else ""}
    for place in range(1, CAST_ROWS + 1):
        person = people[place - 1] if place <= len(people) else None
        key = "p{}".format(place)
        rows[key] = person.name if person else ""
        rows[key + ".role"] = person.role if person else ""
        rows[key + ".photo"] = person.photo if person else ""
        rows[key + ".initials"] = person.initials if person else ""
        rows[key + ".tone"] = person.tone if person else ""
    return rows


def following(episodes, current_id):
    """The episode after current_id in the series' order (seasons included), or None at the end.

    episodes: /Shows/{series}/Episodes from current_id on (startItemId), at least two."""
    ids = [episode.get("Id") for episode in episodes or []]
    if current_id not in ids or ids.index(current_id) + 1 >= len(ids):
        return None
    return episodes[ids.index(current_id) + 1]


def next_episode(episodes, current_id):
    """(id, ticks) of the following episode, from where it was left if it was started and not
    finished; (None, 0) at the end of the series."""
    episode = following(episodes, current_id)
    if not episode:
        return None, 0
    user = episode.get("UserData") or {}
    ticks = user.get("PlaybackPositionTicks") or 0
    return episode.get("Id"), (ticks if ticks and not user.get("Played") else 0)


def episode_line(episode, texts):
    """'T1 · E4 · Título': an episode as the OSD's line and the play-next card name it."""
    if not episode:
        return ""
    season, number = episode.get("ParentIndexNumber"), episode.get("IndexNumber")
    parts = [texts.season_episode.format(season=season, episode=number)] if None not in (season, number) else []
    return texts.separator.join(parts + ([episode["Name"]] if episode.get("Name") else []))


# ----- Buscar subtítulos (Kodi's subtitle search with OpenSubtitles.com's add-on) -----------

VIDEO_EXTENSIONS = ("mkv", "mp4", "m4v", "avi", "ts", "m2ts", "mov", "wmv", "webm", "mpg", "mpeg", "iso")
# Words a release name can end with after a hyphen that are not a release group
NOT_GROUPS = {"dl", "rip", "hd", "sd", "uhd", "web", "webrip", "bluray", "hdtv", "remux", "x264", "x265", "h264",
              "h265", "hevc", "avc", "aac", "ac3", "eac3", "dts", "ddp", "dd", "atmos", "hdr", "sdr", "dv", "10bit",
              "8bit", "proper", "repack", "internal", "multi", "dual", "subs", "spa", "esp", "eng", "lat", "cast"}


def source_name(item, source_id=None):
    """The file name of the version playing (the server's path, else the version's name), without
    its folders and its extension; "" when the server says nothing."""
    sources = item.get("MediaSources") or []
    chosen = next((source for source in sources if source_id and source.get("Id") == source_id), None)
    chosen = chosen or (sources[0] if sources else {})
    name = re.split(r"[\\/]", chosen.get("Path") or chosen.get("Name") or "")[-1]
    stem, dot, extension = name.rpartition(".")
    return stem if dot and extension.lower() in VIDEO_EXTENSIONS else name


def release_marker(name):
    """What a subtitle made for the same release names too: the release group as file names write
    it, "-NTb" at the end of a scene name, or "[SubsPlease]" at the start of an anime one. "" when
    the name has none. Kodi compares it with each result's release (String.Contains, any case)."""
    name = re.sub(r"\s*\[[^\]]*\]\s*$", "", (name or "").strip())  # an indexer's tag at the end
    leading = re.match(r"^(\[[^\]]{2,30}\])", name)
    if leading and not re.fullmatch(r"\[[0-9a-fA-F]{8}\]", leading.group(1)):
        return leading.group(1)
    trailing = re.search(r"-([A-Za-z0-9]{3,20})$", name)
    if trailing and not trailing.group(1).isdigit() and trailing.group(1).lower() not in NOT_GROUPS:
        return "-" + trailing.group(1)
    return ""


def search_ids(item, series=None):
    """What Kodi's subtitle search needs beyond JellyCon's title and episode, for the playing item's
    video tag: {"original": a film's original title, "year", "ids": {"imdb", "tmdb", "tvdb"}}. An
    episode gives its series' ids (OpenSubtitles' add-on finds an episode by its show's id with the
    season and number); a film its own."""
    episode = item.get("Type") == "Episode"
    providers = ((series or {}).get("ProviderIds") if episode else item.get("ProviderIds")) or {}
    ids = {}
    for key, name in (("imdb", "Imdb"), ("tmdb", "Tmdb"), ("tvdb", "Tvdb")):
        value = providers.get(name) or providers.get(name.lower()) or providers.get(name.upper())
        if value:
            ids[key] = str(value)
    year = (series or {}).get("ProductionYear") if episode else item.get("ProductionYear")
    original = "" if episode else (item.get("OriginalTitle") or "")
    return {"original": original, "year": int(year) if year else 0, "ids": ids}


def _year(stamp):
    return int(stamp[:4]) if stamp and stamp[:4].isdigit() else None


def _names(item, kind, limit=2):
    found = []
    for person in item.get("People") or []:
        if person.get("Type") == kind and person.get("Name") and person["Name"] not in found:
            found.append(person["Name"])
    return found[:limit]
