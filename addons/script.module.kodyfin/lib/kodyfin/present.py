"""What a card shows: texts and artwork for the skin. Pure: the caller passes the texts
(localised by the plugin from its strings.po) and a function that builds image URLs."""

import re
import zlib

from . import genres, roles

TICKS_PER_SECOND = 10000000

# What the server sends of each picture: about what it is drawn at 1080p, the focus's zoom (1.06)
# included, as Kodi decodes each to a texture of the size it gets (spec: Performance). Posters and
# cards keep a quarter more: at exactly their drawn size they looked softer on the TV (the user,
# 30 November 2026: "la calidad en general de la interfaz ha empeorado"), and the smaller pictures
# did not cause the stutter that was measured (rows loading for the first time did).
# fill*: the picture covers the box (the skin's aspectratio scale crops it); max*: it fits inside.
POSTER = {"fillWidth": 300, "fillHeight": 450}  # posters of 240x360, zoomed 254x382, with headroom
LANDSCAPE = {"fillWidth": 480, "fillHeight": 270}  # cards and episodes of 352x198 (zoomed 373x210), tiles of 352x176
BACKDROP = {"fillWidth": 1280}  # the hero's 1400x820: a 16:9 backdrop comes at 1280x720
# A poster blurred for the hero of a title without a backdrop, whose box only its width covers:
# at three quarters of the size and of the blur it looks the same once drawn, a 960x1440 texture
# instead of 1280x1920
BLURRED = {"fillWidth": 960, "blur": 30}
# Kodyfin Wrapped's scenes, a backdrop full bleed (Custom_1137_Wrapped.xml): Kodi 22 decodes a picture at its
# control's size, so one sent smaller is drawn stretched, soft
SCENE = {"fillWidth": 1920, "fillHeight": 1080}
LOGO = {"maxWidth": 900, "maxHeight": 108}  # the hero's 900x96, the movie page's 900x108, the cards' 200x56


class Texts(roles.Texts):
    """Templates for the visible texts. English here; the plugin fills them from strings.po."""
    movie = "Movie"
    show = "Show"
    next_up = "Next"
    season_episode = "S{season} · E{episode}"
    episode_ref = "S{season} E{episode}"
    episode_title = "“{title}”"
    minutes = "{minutes} min"
    hours_minutes = "{hours} h {minutes} min"
    hours = "{hours} h"  # whole hours: "1 h", not "1 h 0 min"
    remaining = "{time} left"
    decimal = "."
    separator = " · "
    # Item pages
    play = "Play"
    resume_from = "Resume from {time}"
    from_start = "From the start"
    trailer = "Trailer"
    version = "Version"
    continue_with = "Continue with {ref}"
    watch_episode = "Watch {ref}"
    season = "Season {number}"
    specials = "Specials"
    seasons = "{count} seasons"
    one_season = "1 season"
    episode_label = "E{episode} · {title}"
    seen = "watched"
    aired = "Aired {date}"
    date = "{month} {day}, {year}"
    months = "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec"
    directed = "Directed by {names}"
    written = "Written by {names}"
    # (role, "as {role}", and the other words for cast roles come from roles.Texts)
    mark_seen = "Mark as watched"
    mark_unseen = "Mark as unwatched"
    my_list = "My list"  # the item pages' heart (Mi lista)
    cast_label = "Cast"  # Reparto, in the person page's eyebrow: "CAST · AMBER (2023)"
    # The player's Episodios and Capítulos panels
    watching_now = "Watching now"
    episodes_count = "{count} episodes"
    one_episode = "1 episode"
    chapter_number = "Chapter {number}"
    rate = "Rate"  # the item pages' Valorar: No me gusta, Me gusta, Me encanta (kodyfin.ratings)
    # Library and genre tiles: what they hold, and the newest of it
    thousands = ","
    movies_count = "{count} movies"
    one_movie = "1 movie"
    shows_count = "{count} shows"
    one_show = "1 show"
    latest = "Latest: {titles}."
    list_and = "and"


class Card(object):
    """One card of a row: everything the skin needs, already formatted."""

    def __init__(self, **fields):
        self.__dict__.update(fields)

    def __repr__(self):
        return "Card({})".format(self.title)


def duration_text(seconds, texts):
    minutes = int(round(seconds / 60.0))
    if minutes < 60:
        return texts.minutes.format(minutes=minutes)
    if not minutes % 60:
        return texts.hours.format(hours=minutes // 60)
    return texts.hours_minutes.format(hours=minutes // 60, minutes=minutes % 60)


def rating_text(value, texts):
    if not value:
        return ""
    return "{:.1f}".format(float(value)).replace(".", texts.decimal)


def count_text(count, texts):
    """6690 as '6,690', or '6.690' in Spanish: digits grouped by thousands."""
    return "{:,}".format(int(count or 0)).replace(",", texts.thousands)


def library_meta(kind, count, texts):
    """'802 películas' or '1 serie': what a library of this kind ("movies", "shows") holds."""
    if kind == "shows":
        return texts.one_show if count == 1 else texts.shows_count.format(count=count_text(count, texts))
    return texts.one_movie if count == 1 else texts.movies_count.format(count=count_text(count, texts))


LATEST_TITLES = 3


def latest_text(titles, texts, fits=lambda text: True):
    """'Lo último: Hielo Fino, Doce Lunas y Kilómetro 9.' for a library or genre tile's hero: its
    newest titles, newest first, as many of the first three as fits(text) allows on its line
    (the last one tried alone). '' without titles."""
    titles = [title for title in titles if title][:LATEST_TITLES]
    while titles:
        names = titles[0] if len(titles) == 1 else "{} {} {}".format(", ".join(titles[:-1]), texts.list_and,
                                                                     titles[-1])
        text = texts.latest.format(titles=names)
        if len(titles) == 1 or fits(text):
            return text
        titles = titles[:-1]
    return ""


def quality(item):
    """'4K HDR', '4K', 'HD HDR', 'HD' or '' from the first video stream."""
    video = next((s for s in item.get("MediaStreams") or [] if s.get("Type") == "Video"), None)
    if not video and (item.get("Width") or item.get("Height")):
        video = {"Width": item.get("Width"), "Height": item.get("Height")}  # rows with LIGHT_FIELDS: no HDR
    if not video:
        return ""
    width, height = video.get("Width") or 0, video.get("Height") or 0
    label = "4K" if width >= 3200 or height >= 2000 else "HD" if width >= 1200 or height >= 700 else ""
    hdr = (video.get("VideoRangeType") or video.get("VideoRange") or "SDR").upper() not in ("SDR", "UNKNOWN")
    return " ".join(part for part in (label, "HDR" if hdr else "") if part)


def logo_ref(item):
    """(item id, image tag) of the clear logo a card would use: the series' for episodes."""
    if item.get("Type") == "Episode":
        return item.get("ParentLogoItemId"), item.get("ParentLogoImageTag")
    return item.get("Id"), (item.get("ImageTags") or {}).get("Logo")


class Logos(frozenset):
    """The clear logos that vanish where they are drawn, by tag: the set itself, those too dark for
    the dark scrim over artwork (a card's backdrop); page, those that vanish on the page in the mode in
    use (the hero's, a page's title): the same dark ones in Oscuro and Negro, the light ones in Claro."""

    def __new__(cls, dark=(), page=None):
        logos = super().__new__(cls, dark)
        logos.page = logos if page is None else frozenset(page)
        return logos


def artwork(item, image_url, dark_logos=()):
    """Netflix-style art: poster, landscape for cards, fanart for the hero, clear logo.

    Episodes use their series' art. Returns (art dict, landscape_kind) where
    landscape_kind is "thumb" (art that usually carries the title), "backdrop",
    "still" or None. The clear logo comes twice: clearlogo for the page (the hero, a page's title),
    without the logos that vanish on the page in the mode in use, and cardlogo for a card's
    backdrop, without those too dark for its scrim (dark_logos: a Logos, or a plain set of the dark
    ones, which then rules both).
    """
    episode = item.get("Type") == "Episode"
    tags = item.get("ImageTags") or {}
    backdrops = item.get("BackdropImageTags") or []
    art = {}

    if episode and item.get("SeriesPrimaryImageTag"):
        art["poster"] = image_url(item["SeriesId"], "Primary", item["SeriesPrimaryImageTag"], **POSTER)
    elif not episode and tags.get("Primary"):
        art["poster"] = image_url(item["Id"], "Primary", tags["Primary"], **POSTER)

    if episode:
        thumb = (item.get("ParentThumbItemId"), item.get("ParentThumbImageTag"))
        backdrop = (item.get("ParentBackdropItemId"), (item.get("ParentBackdropImageTags") or [None])[0])
        logo = (item.get("ParentLogoItemId"), item.get("ParentLogoImageTag"))
    else:
        thumb = (item.get("Id"), tags.get("Thumb"))
        backdrop = (item.get("Id"), backdrops[0] if backdrops else None)
        logo = (item.get("Id"), tags.get("Logo"))

    kind = None
    if all(thumb):
        art["landscape"] = image_url(thumb[0], "Thumb", thumb[1], **LANDSCAPE)
        kind = "thumb"
    elif all(backdrop):
        art["landscape"] = image_url(backdrop[0], "Backdrop", backdrop[1], index=0, **LANDSCAPE)
        kind = "backdrop"
    elif episode and tags.get("Primary"):
        art["landscape"] = image_url(item["Id"], "Primary", tags["Primary"], **LANDSCAPE)
        kind = "still"
    if all(backdrop):
        art["fanart"] = image_url(backdrop[0], "Backdrop", backdrop[1], index=0, **BACKDROP)
    else:
        # No backdrop: the poster blurred by the server (no live blur on the TV), else the still.
        poster = ((item.get("SeriesId"), item.get("SeriesPrimaryImageTag")) if episode
                  else (item.get("Id"), tags.get("Primary")))
        if all(poster):
            art["fanart"] = image_url(poster[0], "Primary", poster[1], **BLURRED)
        elif kind == "still":
            art["fanart"] = image_url(item["Id"], "Primary", tags["Primary"], **BACKDROP)
    if all(logo):
        address = image_url(logo[0], "Logo", logo[1], **LOGO)
        if logo[1] not in getattr(dark_logos, "page", dark_logos):  # it would vanish on the page
            art["clearlogo"] = address
        if logo[1] not in dark_logos:  # a dark logo vanishes on a card's dark scrim
            art["cardlogo"] = address
    if "landscape" in art:
        art["thumb"] = art["landscape"]
    return art, kind


def _year_of(stamp):
    match = re.match(r"(\d{4})", stamp or "")
    return int(match.group(1)) if match else None


def series_years(item):
    """'2023 – 2025' for a series that ended, else its first year."""
    start = item.get("ProductionYear") or _year_of(item.get("PremiereDate"))
    end = _year_of(item.get("EndDate")) if item.get("Status") == "Ended" else None
    if start and end and end != start:
        return u"{} – {}".format(start, end)
    return str(start) if start else ""


_TRAILING_YEAR = re.compile(r"\s*\((\d{4})\)\s*$")


def clean_title(name, year):
    """'Vicentina pide disculpas (2026)' -> ('Vicentina pide disculpas', 2026).

    Some items carry their year in the name. Drop it when it matches the item's
    year, or when the item has no year (then it becomes the year).
    """
    name = name or ""
    match = _TRAILING_YEAR.search(name)
    if match and (not year or int(match.group(1)) == int(year)):
        return name[:match.start()].strip() or name, year or int(match.group(1))
    return name, year


# Hero title sizes: Archivo Expanded fills about 67 px per character at 84 px, so the
# 1100 px title box fits 16 characters at 84, 23 at 60 and about 31 at 44.
def title_size(title):
    length = len(title or "")
    return "l" if length <= 16 else "m" if length <= 23 else "s"


TONES = 12


def tone(item):
    """Fallback tone (00-11) shown where the server has no art, stable per series or title."""
    key = item.get("SeriesId") if item.get("Type") == "Episode" and item.get("SeriesId") else item.get("Id", "")
    return "{:02d}".format(zlib.crc32(key.encode("utf-8")) % TONES)


def service_card(found, texts, service_name, plot=""):
    """A card of another service in Seguir viendo (kodyfin.apps.Card, board L17) as Kodyfin's are: the
    caption under it ("T1 · E3 · quedan 38 min", "Siguiente · T1 E4", or the service and the time left
    when the companion names no episode: "Netflix · quedan 1 h 5 min"), its bar, and for the hero the
    meta line ("Serie · T1 E3 «La saeta»") and plot (what OK does: there is no other). The companion
    writes the episode and the time left in the TV's language: their numbers are read (kodyfin.apps)
    and said in Kodyfin's words; what cannot be read shows as the companion wrote it. The hero's title
    stays medium at most: the service's line goes over it (L18)."""
    from . import apps
    parts = apps.episode_parts(found.episode)
    minutes = apps.minutes_left(found.label) if found.kind == "continue" else None
    remaining = texts.remaining.format(time=duration_text(minutes * 60, texts)) if minutes else ""
    if found.kind == "next":
        chip = texts.next_up
        if parts:
            chip = texts.separator.join([chip, _reference(parts, texts.episode_ref)])
    elif parts:
        chip = _reference(parts, texts.season_episode)
        remaining = remaining or (_lower_first(found.label) if minutes is None else "")
    else:
        chip = service_name
        remaining = remaining or (_lower_first(found.label) if minutes is None else "")
    meta = []
    if parts:
        reference = _reference(parts, texts.episode_ref)
        if parts[2]:
            reference += " " + texts.episode_title.format(title=parts[2])
        meta = [texts.show, reference]
    elif found.episode:
        meta = [found.episode]
    size = title_size(found.title)
    return Card(
        title=found.title, chip=chip, remaining=remaining, meta=texts.separator.join(meta), plot=plot,
        percent=int(round(found.progress * 100)) if found.kind == "continue" and found.progress else 0,
        title_size="m" if size == "l" else size)


def _reference(parts, template):
    """'T1 · E3' or 'T1 E3' (template: season_episode or episode_ref), 'E5' without a season."""
    season, number, _ = parts
    if season is None:
        return "E{}".format(number)
    return template.format(season=season, episode=number)


def episode_reference(item, template, texts=None):
    """A Jellyfin episode's place, as far as the server numbers it: template's 'T1 E3' or 'T1 · E3'
    (episode_ref, season_episode); 'E3' without a season; without a number, its season's name when
    texts has one ('Temporada 13', 'Especiales'), else ''. The server leaves an extra it could not
    number (La que se avecina's '... - x - El trastero ...') in Temporada desconocida with neither:
    a caption said 'Siguiente · TNone ENone'."""
    season, number = item.get("ParentIndexNumber"), item.get("IndexNumber")
    if isinstance(number, int):
        return template.format(season=season, episode=number) if isinstance(season, int) else "E{}".format(number)
    if isinstance(season, int) and getattr(texts, "season", None):
        return season_name(season, texts)
    return ""


def season_name(number, texts, server_name=""):
    """A season as Kodyfin names it: 'Temporada 2', 'Especiales' (season 0); one the server could not
    number goes by the server's own name ('Temporada desconocida'), never 'Temporada None'."""
    if isinstance(number, int):
        return texts.specials if number == 0 else texts.season.format(number=number)
    return server_name or ""


def _lower_first(text):
    """'Quedan 38 min' as a caption's second part: 'quedan 38 min'."""
    return text[:1].lower() + text[1:] if text[1:2].islower() else text


def card(item, texts, image_url, next_up=False, dark_logos=(), is4k=False, in_continue=False):
    """Build the Card for one Jellyfin item: a movie, an episode or a series.

    is4k: another copy of the title is 4K (the server index says so, kodyfin.duplicates): the
    card is 4K, its badge and its meta line alike, though this copy's own streams are not.
    in_continue: a card of Seguir viendo, which carries no watched mark, as Netflix's row is about
    where you are: a rewatch shows its progress alone."""
    episode = item.get("Type") == "Episode"
    series = item.get("Type") == "Series"
    user = item.get("UserData") or {}
    runtime = (item.get("RunTimeTicks") or 0) / float(TICKS_PER_SECOND)
    position = (user.get("PlaybackPositionTicks") or 0) / float(TICKS_PER_SECOND)
    # The episode's numbers as far as the server has them (episode_reference): none for an extra it
    # could not number, so 'Siguiente' alone, and 'Serie' before an unnumbered episode's time left
    reference = episode_reference(item, texts.episode_ref, texts) if next_up or episode else ""

    if next_up:
        chip = texts.separator.join([texts.next_up, reference]) if reference else texts.next_up
    elif episode:
        chip = episode_reference(item, texts.season_episode, texts) or texts.show
    else:
        chip = texts.show if series else texts.movie

    title, year = clean_title(item.get("SeriesName") if episode else item.get("Name"), item.get("ProductionYear"))
    meta = [texts.show if episode or series else texts.movie]
    if series:
        # Its years, not the length of an episode; the season count is left out, as the
        # server counts the specials as a season too.
        if series_years(item):
            meta.append(series_years(item))
    elif year:
        meta.append(str(year))
    if episode:
        named = [reference] if reference else []
        if item.get("Name"):
            named.append(texts.episode_title.format(title=item["Name"]))
        if named:
            meta.append(" ".join(named))
    if runtime and not series:
        meta.append(duration_text(runtime, texts))
    # Genres: an episode's are its series' (the plugin fills them in); one, as its line is long.
    # Named as the genre tiles name them, in Spanish: TMDb leaves some series genres in English.
    meta.extend(genres.distinct(item.get("Genres"), 1 if episode else 2))
    shown_quality = quality(item)
    if is4k and not shown_quality.startswith("4K"):
        shown_quality = "4K"  # the other copy's: its HDR is not known here
    if shown_quality:
        meta.append(shown_quality)

    art, landscape_kind = artwork(item, image_url, dark_logos)
    if landscape_kind == "thumb":
        title_mode = "none"
    elif art.get("cardlogo"):  # the card's backdrop carries the logo (CardBody)
        title_mode = "logo"
    else:
        title_mode = "text"

    in_progress = position > 0 and not next_up
    return Card(
        item_id=item["Id"],
        kind="episode" if episode else "series" if series else "movie",
        title=title,
        chip=chip,
        meta=texts.separator.join(meta),
        rating=rating_text(item.get("CommunityRating"), texts),
        plot=item.get("Overview") or "",
        percent=int(round(user.get("PlayedPercentage") or 0)) if in_progress else 0,
        remaining=texts.remaining.format(time=duration_text(runtime - position, texts))
        if in_progress and runtime > position else "",
        resume_seconds=int(position) if in_progress else 0,
        total_seconds=int(runtime),
        resume_ticks=(user.get("PlaybackPositionTicks") or 0) if in_progress else 0,
        # The server's own state: a series is watched once all its episodes are
        watched=bool(user.get("Played")) and not in_continue,
        is4k=shown_quality.startswith("4K"),
        art=art,
        tone=tone(item),
        title_size=title_size(title),
        title_mode=title_mode,
        poster_title=not art.get("poster"),
        next_up=next_up,
    )
