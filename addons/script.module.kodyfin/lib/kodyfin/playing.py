"""What plays, for the player's OSD and its panels (mockups 07 to 09 and 17).

Pure: the service passes the item it fetched from Jellyfin (/Items/{id}: the film or episode,
with its people), for an episode its series (genres, rating and age come from there when the
episode has none), and the texts localised from the plugin's strings.po. It publishes the
result as Window(Home) properties kodyfin.np.<key> (PlayerIncludes.xml reads them).
"""

from . import fit, genres, pages
from .present import clean_title, duration_text, episode_reference, rating_text

TICKS_PER_SECOND = 10000000

# Every line of the Info panel (PlayerIncludes.xml's OsdInfoPanel, mockup 17) stays whole in its
# 656 px, a few px spare for Kodi's rendering: a line too long drops its least telling parts, and
# only when nothing else is left ends in whole words and an ellipsis (never a word or an icon cut).
# The sizes are the player's type scale (Font.xml's osd*, since 1 December 2026).
PANEL = 652
EYEBROW = ("jetbrainsmono-medium", 21)  # osdhint, as every player panel's eyebrow
HEADING = ("inter-semibold", 44)  # osdheading: one line, else two, the rest of the panel a line lower
HEADING_LINES = 2
META = ("jetbrainsmono-medium", 24)  # osdmeta
FACTS = ("jetbrainsmono-medium", 21)  # osdhint
RATING = ("inter-semibold", 28)  # osdrating
SOURCE = ("jetbrainsmono-medium", 21)  # osdhint: "TMDb" after the rating
AGE = ("jetbrainsmono-medium", 21)  # osdhint, in the age badge
# The row round the meta line: the star (28) and 10 px, the rating, 10, TMDb, 20, a rule of 1 and 20;
# 20 before the age badge, which is 22 px wider than its text (age_width)
STAR_ROOM, RULE_ROOM, AGE_GAP, AGE_PADDING = 28 + 10 + 10, 20 + 1 + 20, 20, 22
# The widths the skin draws the Info panel's age badge at (Kodi sizes no image to its text)
AGE_WIDTHS = (48, 56, 64, 72, 80, 88)
# The episode line under the title on the OSD (1300 px) and the pause screen (900 px): meta, 24 px
LINE = ("jetbrainsmono-medium", 24, 900)


def describe(item, texts, series=None):
    """{key: text} for the properties kodyfin.np.<key>:

    id, kind (movie or episode), series (the series id of an episode), title and line (the
    OSD's top: 'Orilla Norte' over 'T2 · E6 · La niebla'), eyebrow (the panels', in capitals as
    the menus' eyebrows: 'ORILLA NORTE · T2 E6' or 'PELÍCULA'), heading and heading2 (its second
    line, '' when it takes one), rating ('8,1'), meta ('2025 · 52 min · Drama'), age and agew (the
    badge and its width), facts (air date and direction, or a film's credits), plot (cut to the
    Info panel with an ellipsis) and plotlines (the lines it takes there), and cast (how many
    actors, '' for none). Each line of the Info panel fits its width (PANEL).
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
        reference = episode_reference(item, texts.episode_ref, texts)  # what the server numbered
        line = episode_line(item, texts, LINE)
        eyebrow = _eyebrow(title, [reference] if reference else [], texts)
        heading = name or title
        aired = pages.date_text(item.get("PremiereDate"), texts)
        directors = _names(item, "Director")  # two at most
        # The second director goes first, then direction
        facts = fit.first_fitting(
            [texts.separator.join(([texts.aired.format(date=aired)] if aired else [])
                                  + ([texts.directed.format(names=", ".join(directors[:most]))] if most else []))
             for most in range(len(directors), -1, -1)],
            *FACTS, PANEL)
        rating = item.get("CommunityRating") or series.get("CommunityRating")
        age = pages.age_text(item.get("OfficialRating") or series.get("OfficialRating"))
    else:
        title = clean_title(name, item.get("ProductionYear"))[0]
        line = texts.separator.join(meta[:2])
        eyebrow = _eyebrow(texts.movie, [], texts)
        heading = title
        # The second writer goes first, then the second director, then the writers
        facts = fit.first_fitting([pages.credits(item, texts, directors, writers)
                                   for directors, writers in ((2, 2), (2, 1), (1, 1), (2, 0), (1, 0))], *FACTS, PANEL)
        rating = item.get("CommunityRating")
        age = pages.age_text(item.get("OfficialRating"))

    rating = rating_text(rating, texts)
    if age and fit.width(age, *AGE) + AGE_PADDING > AGE_WIDTHS[-1]:
        age = ""  # no badge holds it ("Från 15 år"): it goes rather than spill out of its frame
    meta = info_meta(meta, rating, age_width(age) if age else 0, texts)
    headings = heading_lines(heading)
    # A heading on two lines takes one of the plot's
    plot_box = fit.INFO[:3] + (fit.INFO[3] - (len(headings) - 1),)

    actors = [person for person in item.get("People") or [] if person.get("Type") in ("Actor", "GuestStar")]
    plot = fit.clamp(item.get("Overview") or "", *plot_box)[0]
    pause_plot = fit.clamp(item.get("Overview") or series.get("Overview") or "", *fit.PAUSE)[0]
    return {
        "id": item.get("Id") or "",
        "kind": "episode" if episode else "movie",
        "series": (item.get("SeriesId") or "") if episode else "",
        "title": title or name,
        "line": line,
        "eyebrow": eyebrow,
        "heading": headings[0],
        "heading2": headings[1] if len(headings) > 1 else "",
        "rating": rating,
        "meta": meta,
        "age": age,
        "agew": str(age_width(age)) if age else "",
        "facts": facts,
        "plot": plot,
        "plotlines": str(len(fit.wrap(plot, *plot_box[:3]))) if plot else "",
        "pauseplot": pause_plot,
        "cast": str(len(actors)) if actors else "",
    }


def age_width(age):
    """The Info panel's age badge that holds the rating (JetBrains Mono 21 px with 11 px a side)."""
    needed = fit.width(age, *AGE) + AGE_PADDING
    return next((width for width in AGE_WIDTHS if width >= needed), AGE_WIDTHS[-1])


def info_meta(parts, rating, badge, texts):
    """The meta line as the Info panel's row holds it beside the rating ('8,1', '' for none) and
    the age badge (its width, 0 for none): the genre goes first, then the runtime; the year
    always fits."""
    room = PANEL - (AGE_GAP + badge if badge else 0)
    if rating:
        room -= STAR_ROOM + fit.width(rating, *RATING) + fit.width("TMDb", *SOURCE) + RULE_ROOM
    return fit.first_fitting([texts.separator.join(parts[:count]) for count in range(len(parts), 0, -1)],
                             *META, room)


def heading_lines(heading):
    """The Info panel's heading as the lines it takes: one, else two (the second ends in an
    ellipsis when even two are not enough)."""
    font, size = HEADING
    if fit.width(heading, font, size) <= PANEL:
        return [heading]
    text, _ = fit.clamp(heading, font, size, PANEL, HEADING_LINES)
    return fit.wrap(text, font, size, PANEL)[:HEADING_LINES]


def _eyebrow(title, after, texts):
    """'ORILLA NORTE · T2 E6' in capitals, the title shortened to whole words and an ellipsis when
    the line would not fit the panels (the episode's reference stays)."""
    tail = texts.separator.join([""] + after) if after else ""
    room = PANEL - fit.width(tail.upper(), *EYEBROW)
    return fit.first_fitting([title.upper()], *EYEBROW, room) + tail.upper()


# The pause screen's logo box (Custom_1170_Pause.xml): the server sends no more of it
LOGO = {"maxWidth": 600, "maxHeight": 84}


def logo_url(item, image_url, dark=()):
    """The clear logo for the pause screen (an episode's is its series'), resized by the server,
    or '' when there is none or it is too dark for our ground (dark: logo tags measured so)."""
    from .present import logo_ref
    owner, tag = logo_ref(item)
    if not owner or not tag or tag in dark:
        return ""
    return image_url(owner, "Logo", tag, **LOGO)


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
# A Reparto row's text beside its 84 px photo (PlayerIncludes.xml's OsdCastRow): 508 px, less 4 for
# Kodi's rendering; the name in Inter SemiBold 30 on two lines at most, the role in JetBrains Mono 24
CAST_NAME = ("inter-semibold", 30, 504)
CAST_ROLE = ("jetbrainsmono-medium", 24, 504)
CAST_NAME_LINES = 2
PLUGIN_URL = "plugin://plugin.video.kodyfin/"


def cast_name_lines(name):
    """A Reparto row's name as the lines it takes: one, else two (the second ends in whole words and
    an ellipsis when even two are not enough), so no name is cut at the row's edge."""
    font, size, width = CAST_NAME
    name = " ".join((name or "").split())
    if fit.width(name, font, size) <= width:
        return [name]
    text, _ = fit.clamp(name, font, size, width, CAST_NAME_LINES)
    return fit.wrap(text, font, size, width)[:CAST_NAME_LINES]


def cast_rows(item, texts, image_url, series=None, person_tmdb=None, names=None):
    """{key: text} for the Reparto panel (mockup 08): p1 to p20, each the name's first line with
    .name2 its second ('' for a name that takes one: cast_name_lines), .role ('como Inés', on its
    one line, whole words and an ellipsis when it must), .photo (resized by the server), .initials
    and .tone for one without a photo, and .path, their person page (person_path; person_tmdb:
    {server id: TMDb id} of the people); and pcount. names: {server id: name} for those whose server
    name the skin's fonts cannot draw (the service's, from the person pages' kept copies)."""
    people = pages.cast(item, texts, image_url, limit=CAST_ROWS)
    rows = {"pcount": str(len(people)) if people else ""}
    for place in range(1, CAST_ROWS + 1):
        person = people[place - 1] if place <= len(people) else None
        key = "p{}".format(place)
        shown = (names or {}).get(person.id) or person.name if person else ""
        lines = cast_name_lines(shown) if person else [""]
        rows[key] = lines[0]
        rows[key + ".name2"] = lines[1] if len(lines) > 1 else ""
        rows[key + ".role"] = fit.first_fitting([person.role], *CAST_ROLE) if person and person.role else ""
        rows[key + ".photo"] = person.photo if person else ""
        rows[key + ".initials"] = (pages.initials(shown) if shown != person.name else person.initials) if person else ""
        rows[key + ".tone"] = person.tone if person else ""
        rows[key + ".path"] = (person_path(person, place, item, texts, series, (person_tmdb or {}).get(person.id))
                               if person else "")
    return rows


def person_path(person, place, item, texts, series=None, tmdb_id=None):
    """The person page of a row of the player's Reparto: the plugin's ?page=person as the item
    pages' Reparto opens it (router.cast_row: their TMDb id, else their name and the title they are
    credited with, which TMDb is asked by), its eyebrow naming the film or the episode's series
    ('REPARTO · ÁMBAR (2023)'), with player=1, so Back there returns to the video, and ci, the row's
    place (0 first), where the panel opens again. The skin adds t, which makes each opening new."""
    from urllib.parse import urlencode

    from . import duplicates, people
    episode = item.get("Type") == "Episode"
    work = (series or {}) if episode else item
    if episode:
        title, year = clean_title(item.get("SeriesName") or work.get("Name"), None)[0], work.get("ProductionYear")
    else:
        title, year = clean_title(item.get("Name"), item.get("ProductionYear"))
    link = {"page": "person"}
    if tmdb_id:
        link["tmdb"] = tmdb_id
    link.update({"name": person.name, "from": people.eyebrow(texts.cast_label, title, year)})
    title_tmdb = duplicates.provider_id(work, "Tmdb")
    if not tmdb_id and title_tmdb:
        link["match"] = "{}:{}".format("Series" if episode else "Movie", title_tmdb)
    if person.id:
        link["person"] = person.id
    link.update({"player": "1", "ci": str(place - 1)})
    return PLUGIN_URL + "?" + urlencode(link)


# ----- the Episodios panel (mockup 125) ---------------------------------------------------------

EPISODE_ROWS = 60  # its places (PlayerIncludes.xml)
# A row's title, beside the 160 px still and before the playing mark: Inter SemiBold 30 (osdname) in
# its 409 px, less 4 for Kodi's rendering
EPISODE_TITLE = ("inter-semibold", 30, 656 - 191 - 56 - 4)


def season_row(seasons, shown, texts):
    """The Episodios panel's season row for the season at `shown` (pages.season_list's order):
    season ('Temporada 2', 'Especiales'), seasonsub ('8 episodios'), and sprev and snext when
    Left or Right lead to another."""
    season = seasons[shown] if 0 <= shown < len(seasons) else None
    count = season.count if season else 0
    return {"season": season.label if season else "",
            "seasonsub": (texts.one_episode if count == 1 else texts.episodes_count.format(count=count))
            if count else "",
            "sprev": "true" if season and shown > 0 else "",
            "snext": "true" if season and shown < len(seasons) - 1 else ""}


def episode_rows(items, texts, image_url, playing_id, marks=None, words=None):
    """{key: text} for the Episodios panel: e1 to e60, each 'E5 · El faro' (cut to its line) with
    .meta as the series page says it ('52 min · quedan 17 min'; 'Viendo ahora' for the one
    playing), .thumb, .percent and .seen (the bar and the watched mark), .playing, .id and .ticks
    (where OK resumes it: where it was left unless it was finished, as Seguir viendo does), and .tag
    and .tagw, RELLENO or RESUMEN and its badge's width (mockup 123: marks, {episode id: "filler" or
    "recap"} from kodyfin.filler, words its texts); ecount, and eat, the place of the one playing (0
    first; '' when this season does not hold it). A season longer than the panel shows the 60 round
    the one playing."""
    from . import filler
    cards = pages.episodes(items, texts, image_url)
    ids = [card.id for card in cards]
    at = ids.index(playing_id) if playing_id in ids else -1
    first = 0 if at < EPISODE_ROWS else min(at - EPISODE_ROWS // 2, len(cards) - EPISODE_ROWS)
    shown = cards[first:first + EPISODE_ROWS]
    rows = {"ecount": str(len(shown)) if shown else "", "eat": str(at - first) if at >= 0 else ""}
    for place in range(1, EPISODE_ROWS + 1):
        card = shown[place - 1] if place <= len(shown) else None
        key = "e{}".format(place)
        playing = bool(card) and card.id == playing_id
        rows[key] = fit.first_fitting([card.title], *EPISODE_TITLE) if card else ""
        rows[key + ".meta"] = (texts.watching_now if playing else card.meta) if card else ""
        rows[key + ".thumb"] = card.thumb if card else ""
        rows[key + ".percent"] = str(card.percent) if card and card.percent else ""
        rows[key + ".seen"] = "true" if card and card.seen else ""
        rows[key + ".playing"] = "true" if playing else ""
        rows[key + ".id"] = card.id if card else ""
        rows[key + ".ticks"] = str(card.resume_ticks if card and not card.seen else 0) if card else ""
        tag = filler.label((marks or {}).get(card.id), words) if card and words else ""
        rows[key + ".tag"] = tag
        rows[key + ".tagw"] = str(filler.tag_width(tag)) if tag else ""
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
    return resume_point(following(episodes, current_id))


def resume_point(episode):
    """(id, ticks) of an episode, from where it was left if it was started and not finished; (None,
    0) for none."""
    if not episode:
        return None, 0
    user = episode.get("UserData") or {}
    ticks = user.get("PlaybackPositionTicks") or 0
    return episode.get("Id"), (ticks if ticks and not user.get("Played") else 0)


def episode_line(episode, texts, box=None):
    """'T1 · E4 · Título': an episode as the OSD's line and the play-next card name it. With box
    (font, size, width), the title is shortened to whole words and an ellipsis when the line would
    not fit."""
    if not episode:
        return ""
    reference = episode_reference(episode, texts.season_episode, texts)  # 'E4' without a season
    parts = [reference] if reference else []
    name = episode.get("Name") or ""
    if name and box:
        font, size, room = box
        name = fit.first_fitting([name], font, size, room - fit.width(texts.separator.join(parts + [""]), font, size))
    return texts.separator.join(parts + ([name] if name else []))


# ----- Buscar subtítulos (Kodi's subtitle search with OpenSubtitles.com's add-on) -----------

def _provider_ids(providers, suffix=""):
    ids = {}
    for key, name in (("imdb", "Imdb"), ("tmdb", "Tmdb"), ("tvdb", "Tvdb")):
        value = (providers or {}).get(name) or (providers or {}).get(name.lower())
        if value:
            ids[key + suffix] = str(value)
    return ids


def search_ids(item, series=None):
    """What Kodi's subtitle search needs beyond JellyCon's tag, for the playing item's video tag:
    {"original": a film's original title, "year", "ids", and "title", "show", "season" and
    "episode" for a tag Kodi has bare (a file JellyCon did not describe)}.

    OpenSubtitles' add-on finds a film by its imdb or tmdb uniqueid (with its original title), and
    an episode by the episode's own: Kodi's uniqueids imdbepisode and tmdbepisode, as it reads no
    show id from the player. An episode's ids are its series' (imdb, tmdb, tvdb) and its own (the
    same with "episode" after them)."""
    episode = item.get("Type") == "Episode"
    series = series or {}
    if episode:
        ids = dict(_provider_ids(series.get("ProviderIds")), **_provider_ids(item.get("ProviderIds"), "episode"))
        year = series.get("ProductionYear")
    else:
        ids = _provider_ids(item.get("ProviderIds"))
        year = item.get("ProductionYear")
    return {"original": "" if episode else (item.get("OriginalTitle") or ""), "year": int(year) if year else 0,
            "ids": ids, "title": item.get("Name") or "",
            "show": (item.get("SeriesName") or series.get("Name") or "") if episode else "",
            "season": item.get("ParentIndexNumber") if episode else None,
            "episode": item.get("IndexNumber") if episode else None}


def _year(stamp):
    return int(stamp[:4]) if stamp and stamp[:4].isdigit() else None


def _names(item, kind, limit=2):
    found = []
    for person in item.get("People") or []:
        if person.get("Type") == kind and person.get("Name") and person["Name"] not in found:
            found.append(person["Name"])
    return found[:limit]
