"""Item pages as plain data: the movie page (mockup 13) and the series page (mockup 14).

Pure like present.py: the caller passes the texts (localised from strings.po) and a
function that builds image URLs. Buttons carry a kind; the plugin turns each kind
into an action.
"""

import datetime
import math
import re
from collections import namedtuple

from . import fit, genres, metrics, ratings, roles
from .present import (LANDSCAPE, TICKS_PER_SECOND, artwork, clean_title, duration_text, episode_reference,
                      quality, rating_text, season_name, series_years, title_size, tone)

# alike: the other labels the button takes on the same page (Marcar como vista and no vista): it is
# as wide as the widest of them, so the buttons after it never move as it changes (button_text)
Button = namedtuple("Button", "kind label value alike", defaults=((),))
Person = namedtuple("Person", "id name role photo initials tone")
# id: the media source; label: its resolution, for Elegir versión ('1080p'); item_id: the copy (a
# film can sit in several libraries), None for one copy; quality: as the rest of kodyfin says it
# ('HD', '4K HDR', present.quality), for the page's meta line and its Versión button
Version = namedtuple("Version", "id label height item_id quality", defaults=(None, ""))
# watched: the server's state, every episode watched (then it is never fresh)
Season = namedtuple("Season", "id label count fresh number watched", defaults=(False,))
Episode = namedtuple("Episode", "id number title meta plot aired percent seen resume_ticks thumb tone season_id")

# A season counts as fresh (accent dot) while episodes it got in this many days are unwatched.
FRESH_DAYS = 14
_YOUTUBE = re.compile(r"(?:youtube\.com/(?:watch\?(?:[^#]*&)?v=|embed/|shorts/)|youtu\.be/)([\w-]{11})")


# Kodi picks a list's layout for the whole list, never per item, so the season tabs of a
# page share one width: the widest tab's, in steps of WIDTH_STEP (one layout per step).
WIDTH_STEP = 10
TAB_WIDTHS = (100, 400)
KODI_WIDER = 1.02  # Kodi sets text about 1 % wider than the browser that drew the mockups

# Page buttons are Kodi buttons sized to their label. The icon sits in the button's
# background (MyVideoNav.xml), so the label starts with spaces that make room for it:
# the text offset is 26, the label begins at 60 (22 + 24 icon + 14 gap).
BUTTON_ICON_ROOM = 60 - 26
BUTTON_VALUE_GAP = 12


def _fit(width, limits):
    return max(limits[0], min(limits[1], int(math.ceil(width / float(WIDTH_STEP))) * WIDTH_STEP))


def _spaces(pixels, size=24):
    space = metrics.text_width(" ", "inter-semibold", size)
    return " " * max(1, int(round(pixels / space)))


def button_text(label, value="", alike=()):
    """A page button's label: room for its icon, the label, and the value in a quieter colour; then,
    when the button takes other labels on the same page (alike), spaces up to the widest one's width
    as Kodi draws it, so the button keeps one width and the buttons after it never move."""
    text = _spaces(BUTTON_ICON_ROOM) + label
    if value:
        text += _spaces(BUTTON_VALUE_GAP) + "[COLOR quiet]" + value + "[/COLOR]"
    if alike:
        text += _padding(max(_drawn(button_text(other)) for other in alike) - _drawn(text))
    return text


# The skin's button font (Font.xml's button), and the spaces a label is padded with, widest first:
# a space, a thin and a hair space (6, 4 and 2 px at 24 px in Kodi)
BUTTON_FONT, BUTTON_SIZE = "inter-semibold", 24
PAD_SPACES = (" ", "\u2009", "\u200a")


def _drawn(text):
    """A button label's width as Kodi draws it, its colour tags left out."""
    return fit.kodi_width(_COLOUR_TAGS.sub("", text), BUTTON_FONT, BUTTON_SIZE)


def _padding(pixels):
    """Spaces as wide as pixels as Kodi draws them (a pixel short at most where their widths cannot
    add up to it); none for nothing or less."""
    out = ""
    for space in PAD_SPACES:
        if pixels <= 0:
            break
        step = fit.kodi_width(space, BUTTON_FONT, BUTTON_SIZE)
        count = pixels // step
        out += space * count
        pixels -= count * step
    return out


# The page's row of buttons (MyVideoNav.xml): 1700 px wide, buttons 16 apart, each 26 px of padding
# either side of its label; a round one is 64 px (mockup 37)
BUTTON_ROW = 1700
BUTTON_GAP = 16
BUTTON_PADDING = 2 * 26
ROUND_BUTTON = 64
_COLOUR_TAGS = re.compile(r"\[/?COLOR[^\]]*\]")


def button_width(label, value="", alike=()):
    """How wide Kodi draws a page button with this label and value (and the labels alike)."""
    text = _COLOUR_TAGS.sub("", button_text(label, value, alike))
    return metrics.text_width(text, "inter-semibold", 24) * KODI_WIDER + BUTTON_PADDING


def round_buttons(buttons, room=BUTTON_ROW):
    """Whether a page's buttons go round (mockup 37): when their labels do not fit in the row, the
    first, the main action, keeps its label and the others become round icons, the focused one's
    name on the line below, as Netflix and Prime Video do."""
    if len(buttons) < 2:
        return False
    return (sum(button_width(button.label, button.value, button.alike) for button in buttons)
            + BUTTON_GAP * (len(buttons) - 1) > room)


def tab_width(label, count, fresh=False, watched=False):
    """Season tab (mockups 14 and 29): 20 padding, [watched mark 22, gap 10], [dot 10, gap 10],
    label, 10 gap, count, 20 padding.

    Measured at the skin's sizes (Inter 21, JetBrains Mono 19), larger than the mockup's.
    """
    width = (20 + (32 if watched else 0) + (20 if fresh else 0)
             + metrics.text_width(label, "inter-semibold", 21) * KODI_WIDER + 10
             + metrics.text_width(str(count), "jetbrainsmono-medium", 19) * KODI_WIDER + 20)
    return _fit(width, TAB_WIDTHS)


class Page(object):
    """One item page: everything the skin shows, already formatted."""

    def __init__(self, **fields):
        self.__dict__.update(fields)

    def __repr__(self):
        return "Page({}, {})".format(self.kind, self.title)


def seconds(ticks):
    return (ticks or 0) / float(TICKS_PER_SECOND)


def clock(value):
    """Seconds as 1:05:12, or 35:20 under an hour."""
    value = int(value)
    hours, rest = divmod(value, 3600)
    minutes, secs = divmod(rest, 60)
    return "{}:{:02d}:{:02d}".format(hours, minutes, secs) if hours else "{}:{:02d}".format(minutes, secs)


def date_text(stamp, texts):
    """'2025-03-12T00:00:00Z' as '12 mar 2025' (or the English order). '' if unreadable."""
    match = re.match(r"(\d{4})-(\d{2})-(\d{2})", stamp or "")
    if not match:
        return ""
    year, month, day = (int(part) for part in match.groups())
    months = texts.months.split()
    if not 1 <= month <= len(months):
        return ""
    return texts.date.format(day=day, month=months[month - 1], year=year)


def version_label(source):
    """('4K HDR' | '1080p' | '720p' | 'SD', height rank) from a media source's video stream.

    Films are often letterboxed, so the width counts as much as the height.
    """
    video = next((s for s in source.get("MediaStreams") or [] if s.get("Type") == "Video"), None)
    if not video:
        return "", 0
    width, height = video.get("Width") or 0, video.get("Height") or 0
    if width >= 3200 or height >= 2000:
        label, rank = "4K", 2160
    elif width >= 1800 or height >= 1000:
        label, rank = "1080p", 1080
    elif width >= 1200 or height >= 700:
        label, rank = "720p", 720
    else:
        label, rank = "SD", height
    hdr = (video.get("VideoRangeType") or video.get("VideoRange") or "SDR").upper() not in ("SDR", "UNKNOWN")
    return (label + " HDR" if hdr else label), rank


def versions(item):
    """The item's versions, best first: highest resolution, then highest bitrate."""
    return versions_of([item])


def versions_of(copies, library_of=None):
    """Every version of every copy of a film (each library's file and its alternates), best
    first: highest resolution, then highest bitrate; a tie keeps the copies' order (the server
    index's default copy first). library_of: {copy id: library name}, added to labels that
    would otherwise read the same ("1080p · Películas")."""
    found = []
    for order, copy in enumerate(copies):
        for source in copy.get("MediaSources") or []:
            label, rank = version_label(source)
            found.append((rank, source.get("Bitrate") or 0, -order,
                          Version(source.get("Id"), label, rank, copy.get("Id"),
                                  quality({"MediaStreams": source.get("MediaStreams")}))))
    found.sort(key=lambda entry: entry[:3], reverse=True)
    out = [entry[3] for entry in found]
    labels = [version.label for version in out]
    if library_of:
        out = [version._replace(label="{} · {}".format(version.label, library_of[version.item_id]))
               if labels.count(version.label) > 1 and library_of.get(version.item_id) else version
               for version in out]
    return out


def progress(copies):
    """(ticks, copy): where the latest unfinished play of any copy was left, or (0, None).
    Copies are separate items on the server, each with its own resume point. A watched copy
    with a resume point is being watched again: the server keeps a position only for a play
    left halfway (finishing one, or marking it watched, sets it back to 0)."""
    best = None
    for copy in copies:
        user = copy.get("UserData") or {}
        ticks = user.get("PlaybackPositionTicks") or 0
        if ticks:
            moment = user.get("LastPlayedDate") or ""
            if best is None or moment > best[0]:
                best = (moment, ticks, copy)
    return (best[1], best[2]) if best else (0, None)


def trailer(item):
    """YouTube video id of the item's first remote trailer, or None."""
    for entry in item.get("RemoteTrailers") or []:
        match = _YOUTUBE.search(entry.get("Url") or "")
        if match:
            return match.group(1)
    return None


_COUNTRY_RATING = re.compile(r"^(?:ES|DE|FR|IT|PT|GB|UK|US|NL|AT|CH|MX|AR|BR)-(.+)$")
AGE_WIDTHS = (40, 48, 56, 64, 72)


def age_text(rating):
    """'ES-18' -> '18': the country prefix says nothing here. 'PG-13', 'TV-14' or 'R' stay."""
    rating = (rating or "").strip()
    match = _COUNTRY_RATING.match(rating)
    return match.group(1) if match else rating


def age_width(age):
    """The badge that fits the rating (JetBrains Mono 17 px with 9 px each side)."""
    needed = metrics.text_width(age, "jetbrainsmono-medium", 17) * KODI_WIDER + 18
    return next((width for width in AGE_WIDTHS if width >= needed), AGE_WIDTHS[-1])


def initials(name):
    """'Marta Solís' -> 'MS': first and last word, for people without a photo."""
    words = [word for word in (name or "").split() if word[:1].isalpha()]
    if not words:
        return ""
    return (words[0][0] + (words[-1][0] if len(words) > 1 else "")).upper()


# Reparto's round photo: 168 px (zoomed 178) on the item pages, 64 px in the player's panel
PHOTO = {"fillWidth": 180, "fillHeight": 180}


def cast(item, texts, image_url, limit=20):
    people = []
    for person in item.get("People") or []:
        if person.get("Type") not in ("Actor", "GuestStar") or not person.get("Name"):
            continue
        photo = (image_url(person["Id"], "Primary", person["PrimaryImageTag"], **PHOTO)
                 if person.get("PrimaryImageTag") and person.get("Id") else "")
        people.append(Person(person.get("Id"), person["Name"], roles.line(person.get("Role"), texts), photo,
                             initials(person["Name"]), tone(person)))
    return people[:limit]


def credits(item, texts, limit=2, writers=None):
    """'Dirección Mario Ibarra · Guion Lía Ferrer': up to `limit` directors and as many writers, or
    `writers` of them when given (0: none). A name the skin's fonts cannot draw (kanji: an anime's staff
    as the server names them) is left out, where it drew as a row of empty boxes (people.drawn)."""
    from .people import drawn

    def names(kind, most):
        found = []
        for person in item.get("People") or []:
            name = person.get("Name")
            if person.get("Type") == kind and name and name not in found and drawn(name):
                found.append(name)
        return found[:most]
    parts = []
    directors = names("Director", limit)
    if directors:
        parts.append(texts.directed.format(names=", ".join(directors)))
    written = names("Writer", limit if writers is None else writers)
    if written:
        parts.append(texts.written.format(names=", ".join(written)))
    return texts.separator.join(parts)


def _hero(item, texts, image_url, dark_logos):
    title, year = clean_title(item.get("Name"), item.get("ProductionYear"))
    art, _ = artwork(item, image_url, dark_logos)
    return dict(
        item_id=item["Id"],
        title=title,
        year=year,
        title_size=title_size(title),
        title_mode="logo" if art.get("clearlogo") else "text",
        art=art,
        tone=tone(item),
        rating=rating_text(item.get("CommunityRating"), texts),
        age=age_text(item.get("OfficialRating")),
        plot=item.get("Overview") or "",
        cast=cast(item, texts, image_url),
        trailer=trailer(item),
    )


def movie_page(item, texts, image_url, dark_logos=(), copies=(), library_of=None):
    """copies: the film's copies in every library (the server index's default first), each with
    its versions and the user's data; empty for a film in one library. The best version of any
    copy plays, from where the latest unfinished play of any copy was left."""
    copies = list(copies) or [item]
    runtime = seconds(item.get("RunTimeTicks"))
    ticks, resumed = progress(copies)
    user = (resumed or item).get("UserData") or {}
    position = seconds(ticks)
    in_progress = position > 0
    hero = _hero(item, texts, image_url, dark_logos)
    found = versions_of(copies, library_of)

    meta = [texts.movie]
    if hero["year"]:
        meta.append(str(hero["year"]))
    if runtime:
        meta.append(duration_text(runtime, texts))
    # Named as Inicio names them: genres in Spanish, quality as HD or 4K (resolutions such as
    # 1080p only where a version is picked)
    meta.extend(genres.distinct(item.get("Genres"), 2))
    if len(found) == 1 and found[0].quality:
        meta.append(found[0].quality)  # one version: its quality says enough

    if in_progress:
        buttons = [Button("resume", texts.resume_from.format(time=clock(position)), ""),
                   Button("restart", texts.from_start, "")]
    else:
        buttons = [Button("play", texts.play, "")]
    if hero["trailer"]:
        buttons.append(Button("trailer", texts.trailer, ""))
    if len(found) > 1:
        buttons.append(Button("version", texts.version, found[0].quality))
    # Mi lista (mockup 37): the heart is full while any copy is a favourite
    in_list = any((copy.get("UserData") or {}).get("IsFavorite") for copy in copies + [item])
    buttons.append(Button("mylist", texts.my_list, ""))
    # Valorar (mockup 75): the rating of any copy, the opened one's first
    buttons.append(Button("rate", texts.rate, ""))
    played = any((copy.get("UserData") or {}).get("Played") for copy in copies)
    # Marcar como vista and no vista, which a press turns into the other: one width for both
    buttons.append(Button("unseen", texts.mark_unseen, "", (texts.mark_seen,)) if played
                   else Button("seen", texts.mark_seen, "", (texts.mark_unseen,)))

    # Play: the best version, in its own copy; the media source only when there is a choice
    best = found[0] if found else None
    return Page(kind="movie", meta=texts.separator.join(meta), credits=credits(item, texts),
                percent=int(round(user.get("PlayedPercentage") or 0)) if in_progress else 0,
                remaining=texts.remaining.format(time=duration_text(runtime - position, texts))
                if in_progress and runtime > position else "",
                resume_ticks=ticks if in_progress else 0,
                play_id=(best.item_id if best and best.item_id else item.get("Id")),
                play_source=best.id if best and len(found) > 1 else "",
                buttons=buttons, versions=found, in_list=in_list,
                rated=ratings.state_of(copies + [item], item.get("Id")), **hero)


def season_list(seasons, texts, now=None):
    """Seasons in order with the specials last, labelled by us (server names vary by language)."""
    now = now or datetime.datetime.now(datetime.timezone.utc).replace(tzinfo=None)
    out = []
    for season in seasons:
        number = season.get("IndexNumber")
        user = season.get("UserData") or {}
        added = re.match(r"(\d{4})-(\d{2})-(\d{2})", season.get("DateLastMediaAdded") or "")
        recent = bool(added) and (now - datetime.datetime(*(int(p) for p in added.groups()))).days <= FRESH_DAYS
        out.append(Season(season["Id"], season_name(number, texts, season.get("Name")),
                          season.get("ChildCount") or 0, recent and (user.get("UnplayedItemCount") or 0) > 0,
                          number, bool(user.get("Played"))))
    return sorted(out, key=lambda s: (s.number == 0, s.number if s.number is not None else 9999))


def series_page(item, seasons, next_episode, texts, image_url, dark_logos=(), now=None, skipped=""):
    """skipped: next_episode comes past filler (Saltar episodios de relleno, kodyfin.filler), and
    Seguir con says so in its quiet value ("relleno saltado", mockup 122), where the time left of an
    episode begun goes."""
    hero = _hero(item, texts, image_url, dark_logos)
    tabs = season_list(seasons, texts, now)
    regular = [season for season in tabs if season.number]

    meta = [texts.show]
    if series_years(item):
        meta.append(series_years(item))
    if regular:
        meta.append(texts.one_season if len(regular) == 1 else texts.seasons.format(count=len(regular)))
    meta.extend(genres.distinct(item.get("Genres"), 2))  # in Spanish, as Inicio names them

    buttons = []
    next_ticks = 0
    if next_episode:
        user = next_episode.get("UserData") or {}
        runtime = seconds(next_episode.get("RunTimeTicks"))
        position = seconds(user.get("PlaybackPositionTicks"))
        in_progress = position > 0 and not user.get("Played")
        started = in_progress or (item.get("UserData") or {}).get("PlayedPercentage") or 0
        # Ver T1 E1, Seguir con T2 E5; Reproducir for an episode the server could not number
        reference = episode_reference(next_episode, texts.episode_ref, texts)
        value = (texts.remaining.format(time=duration_text(runtime - position, texts))
                 if in_progress and runtime > position else skipped)
        label = texts.play
        if reference:
            label = (texts.continue_with if started else texts.watch_episode).format(ref=reference)
        buttons.append(Button("next", label, value))
        next_ticks = user.get("PlaybackPositionTicks") or 0 if in_progress else 0
    if hero["trailer"]:
        buttons.append(Button("trailer", texts.trailer, ""))
    buttons.append(Button("mylist", texts.my_list, ""))  # Mi lista (mockup 37)
    buttons.append(Button("rate", texts.rate, ""))  # Valorar (mockup 75)
    # The whole series or the season on show: the plugin asks which (it knows the season then)
    buttons.append(Button("seenmenu", texts.mark_seen, ""))

    current = next_episode.get("SeasonId") if next_episode else None
    if current not in [season.id for season in tabs]:
        current = (regular or tabs)[0].id if tabs else None
    return Page(kind="series", meta=texts.separator.join(meta), credits="", percent=0, remaining="",
                resume_ticks=0, buttons=buttons, versions=[], seasons=tabs, current_season=current,
                in_list=bool((item.get("UserData") or {}).get("IsFavorite")),
                rated=ratings.state(item.get("UserData")),
                season_index=[season.id for season in tabs].index(current) if current else 0,
                next_episode_id=next_episode["Id"] if next_episode else None, next_ticks=next_ticks, **hero)


def _still(item, image_url):
    """An episode's own frame, else its series' backdrop or thumb."""
    tag = (item.get("ImageTags") or {}).get("Primary")
    if tag:
        return image_url(item["Id"], "Primary", tag, **LANDSCAPE)
    backdrops = item.get("ParentBackdropImageTags") or []
    if item.get("ParentBackdropItemId") and backdrops:
        return image_url(item["ParentBackdropItemId"], "Backdrop", backdrops[0], index=0, **LANDSCAPE)
    if item.get("ParentThumbItemId") and item.get("ParentThumbImageTag"):
        return image_url(item["ParentThumbItemId"], "Thumb", item["ParentThumbImageTag"], **LANDSCAPE)
    return ""


def episodes(items, texts, image_url):
    """The cards of a season: 'E5 · El faro' over '52 min · quedan 17 min'."""
    out = []
    for item in items:
        user = item.get("UserData") or {}
        runtime = seconds(item.get("RunTimeTicks"))
        position = seconds(user.get("PlaybackPositionTicks"))
        seen = bool(user.get("Played"))
        # Watched and with a resume point: watched again, so the card shows the check and the bar
        in_progress = position > 0
        number = item.get("IndexNumber")
        name = item.get("Name") or ""
        title = texts.episode_label.format(episode=number, title=name) if number is not None else name
        meta = [duration_text(runtime, texts)] if runtime else []
        # Watched shows as the check on the card, as everywhere, not as a word here
        if in_progress and runtime > position:
            meta.append(texts.remaining.format(time=duration_text(runtime - position, texts)))
        aired = date_text(item.get("PremiereDate"), texts)
        out.append(Episode(item["Id"], number, title, texts.separator.join(meta), item.get("Overview") or "",
                           texts.aired.format(date=aired) if aired else "",
                           int(round(user.get("PlayedPercentage") or 0)) if in_progress else 0, seen,
                           user.get("PlaybackPositionTicks") or 0 if in_progress else 0,
                           _still(item, image_url), tone(item), item.get("SeasonId")))
    return out
