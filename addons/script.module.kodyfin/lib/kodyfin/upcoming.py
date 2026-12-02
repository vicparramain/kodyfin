"""Próximamente (spec: Discovery additions): a row of Inicio with the next episodes of the series the
household follows and the coming releases of Mi lista's films, each card with its day and where it will
be, and Inicio's notice on the day ("Hoy: nuevo episodio de …").

The service makes it once a day with the daily rows (kodyfin.dailyrows.coming), idle-gated as they are,
into the plugin's profile (FILENAME), never on Inicio's load:
  - the series followed: the ledger's (kodyfin.following: in Mi lista or played in the last 60 days, with
    TMDb's next episode) and the Trakt account's watched shows, from Trakt's calendar (one request a day,
    read only, kept in service.kodyfin's trakt folder: CALENDAR). Its exact moment gives the day in the
    TV's own time, so it wins over TMDb's air date (the network's) for the same episode;
  - Mi lista's titles from elsewhere (kodyfin.elsewhere): a series' next episode, and a film's coming
    release in Spain (TMDb's release dates).
Jellyfin first: a series the server shows is Kodyfin's card with the K., before the services' cards. Its
new episodes reach the friend's server some time after they air, so the card says when it airs, never
that it is there. Any other title shows only with one of the user's services (kodyfin.providers.mine, or a
Spanish release whose note names one of them), that service's logo on its card, never one nobody can
watch, nor one put aside with No me interesa. Nothing is written to Jellyfin or Trakt.

The plugin lists the file with one request, the server's cards (kept: days passed and services switched
off since left out), says the day on each card's chip (chip) and when it comes in Inicio's hero (line);
Seguir viendo's listing names today's on the notice line under the clock (due, notice), each once.

Pure: no Kodi.
"""

import calendar
import datetime
import json

from . import following  # kodyfin.providers where it is used: Seguir viendo's notice needs it only on a day

VERSION = 1
FILENAME = "upcoming.json"  # in the plugin's profile, beside following.json
CALENDAR = "calendar.json"  # in service.kodyfin's trakt folder: Trakt's calendar as it was last read
CALENDAR_DAYS = 31  # Trakt's calendar, asked from yesterday (its days are UTC's) once a day
CALENDAR_KEEP = 2  # days a calendar read serves, should Trakt fail meanwhile
HORIZON = 90  # days ahead a card may be
LIMIT = 30  # cards kept: the row shows 20
LOOKUPS = 20  # titles asked of TMDb a day for where to watch them (a week in kodyfin.providers' cache)
RELEASES_A_DAY = 40  # Mi lista's films asked for their release dates (kept KEEP_RELEASES)
NEXT_A_DAY = 40  # Mi lista's series from elsewhere asked for their next episode (kept a day)
KEEP_RELEASES = datetime.timedelta(days=3)
# TMDb's release types: 1 premiere, 2 limited theatrical, 3 theatrical, 4 digital, 5 physical, 6 TV. A
# film comes to a service on a digital or TV release
HOME_RELEASES = (4, 6)
# What a release's note may call a service besides its own name ("Amazon Prime Video", "Max")
NOTE_NAMES = {"prime": ("amazon",), "max": ("max",), "movistar": ("movistar",), "rtve": ("rtve",),
              "rakuten": ("rakuten",), "atresplayer": ("atres",)}


# ----- the service ----------------------------------------------------------------------------

def epoch(stamp):
    """Trakt's moment ("2026-12-05T02:00:00.000Z") in Unix seconds, or None."""
    moment = following.parse(stamp)
    return calendar.timegm(moment.timetuple()) if moment else None


def local_day(seconds):
    """The day a moment falls on in the device's own time."""
    return datetime.date.fromtimestamp(seconds)


def calendar_shows(answer):
    """Trakt's calendar (GET /calendars/my/shows/{start_date}/{days}) as plain data, by when they air:
    [{"tmdb", "title", "year", "aired": Unix seconds, "season", "episode"}]. An entry without its show's
    TMDb id or its episode's numbers is left out."""
    found = []
    for entry in answer or ():
        if not isinstance(entry, dict):
            continue
        show, episode = entry.get("show") or {}, entry.get("episode") or {}
        tmdb_id = str((show.get("ids") or {}).get("tmdb") or "")
        aired = epoch(entry.get("first_aired"))
        season, number = episode.get("season"), episode.get("number")
        if not tmdb_id.isdigit() or aired is None or not isinstance(season, int) or not isinstance(number, int):
            continue
        found.append({"tmdb": tmdb_id, "title": show.get("title") or "", "year": show.get("year"),
                      "aired": aired, "season": season, "episode": number})
    return sorted(found, key=lambda shown: (shown["aired"], shown["tmdb"], shown["season"], shown["episode"]))


def calendar_due(stored, today):
    """Whether Trakt's calendar is to be read again: none yet, or read another day."""
    return not isinstance(stored, dict) or stored.get("day") != today.isoformat()


def calendar_kept(stored, today):
    """The shows of a calendar read lately enough (CALENDAR_KEEP), else []."""
    if not isinstance(stored, dict) or not isinstance(stored.get("shows"), list):
        return []
    try:
        day = datetime.date.fromisoformat(str(stored.get("day")))
    except ValueError:
        return []
    return stored["shows"] if 0 <= (today - day).days <= CALENDAR_KEEP else []


def next_aired(shows, today, day_of=local_day):
    """{TMDb id: the show's first episode from today on, with its "date" in the device's own time}."""
    found = {}
    for shown in shows or ():
        if not isinstance(shown, dict) or not isinstance(shown.get("aired"), int) or shown.get("tmdb") in found:
            continue
        day = day_of(shown["aired"])
        if day >= today:
            found[shown["tmdb"]] = dict(shown, date=day.isoformat())
    return found


def releases(answer, region="ES"):
    """A film's release dates in a region, from TMDb's /movie/{id}/release_dates: [(day "2026-12-12",
    type, note)] by day."""
    found = []
    for country in (answer or {}).get("results") or ():
        if not isinstance(country, dict) or country.get("iso_3166_1") != region:
            continue
        for release in country.get("release_dates") or ():
            day = str((release or {}).get("release_date") or "")[:10]
            if following.parse(day):
                found.append((day, release.get("type") or 0, str(release.get("note") or "")))
    return sorted(found)


def named_service(note, services):
    """The key of one of services (Mis servicios' keys) that a release's note names, or ""."""
    from . import providers
    text = providers.plain(note)
    if not text:
        return ""
    for service in providers.SERVICES:
        names = (providers.plain(service.name),) + NOTE_NAMES.get(service.key, ())
        if service.key in services and any(name and name in text for name in names):
            return service.key
    return ""


def film_release(dates, today, services, offered=""):
    """(day, service key) of a film's coming release on one of the user's services, or None: the first
    Spanish release from today on whose note names one of them, else, when one of them offers it already
    (offered: its key; JustWatch lists some before they come out), its first digital or TV release."""
    coming = [release for release in dates if release[0] >= today.isoformat()]
    for day, _, note in coming:
        named = named_service(note, services)
        if named:
            return day, named
    if offered:
        for day, kind, _ in coming:
            if kind in HOME_RELEASES:
                return day, offered
    return None


def server_entry(key, item_id, title, date, season, episode):
    """A card of the server's: a series Kodyfin has (the K.), by its title key and the copy shown."""
    return {"key": key, "id": item_id, "kind": "Series", "title": title, "date": date, "season": season,
            "episode": episode}


def service_entry(found, date, season=None, episode=None, noted=False):
    """A card of one of the user's services: kodyfin.outside.entry's fields (its card, the service, its
    logo), when it comes, and for a film whose service only its release's note named (noted), no
    JustWatch credit (JustWatch did not say it)."""
    out = dict(found, date=date)
    if season is not None and episode is not None:
        out.update(season=season, episode=episode)
    if noted:
        out["noted"] = True
    return out


def ordered(entries, limit=LIMIT):
    """Jellyfin first, always: the server's cards by day, then the services' by day."""
    return sorted(entries, key=lambda found: (not found.get("id"), found.get("date") or "",
                                             (found.get("title") or "").casefold()))[:limit]


def write(path, data):
    following.write(path, data)


def read(path, source=None):
    """What the service made ({"version", "source", "made", "services", "titles"}), or {} when there is
    none, it is unreadable, of another layout or (with source) of another server or user."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return {}
    if not isinstance(data, dict) or data.get("version") != VERSION or not isinstance(data.get("titles"), list):
        return {}
    if source is not None and data.get("source") != source:
        return {}
    return data


# ----- the plugin -------------------------------------------------------------------------------

class Texts(object):
    """Templates. English here; the plugin fills them from its strings.po."""
    today = "TODAY"
    tomorrow = "TOMORROW"
    weekdays = "MONDAY TUESDAY WEDNESDAY THURSDAY FRIDAY SATURDAY SUNDAY"
    months = "JAN FEB MAR APR MAY JUN JUL AUG SEP OCT NOV DEC"
    date = "{month} {day}"
    film = "Premieres {when}"  # Inicio's hero for a film; a series says it as the series page does
    # The notice on Inicio, on the day
    one = "Today: new episode of {title}"
    one_season = "Today: new season of {title}"
    one_film = "Today: {title} premieres"
    two = "New today: {first} and {second}"
    more = "New today: {first} and {count} more"


def not_for_me(put_aside):
    """The title keys put aside with No me interesa (kodyfin.dismissed.load): a series watched elsewhere
    and marked Ya la he visto is still followed."""
    return {key for key, value in (put_aside or {}).items() if (value or {}).get("why") == "no"}


def kept(made, today, choices, rent_buy, put_aside=()):
    """The cards to list, with no request: from today on, a service's only while it is still one of the
    user's (choices: Mis servicios' switches, kodyfin.providers.parse_choices; a service counted that day
    stays unless switched off since), offered as it still counts (rentals and purchases only with
    rent_buy), and not put aside since (put_aside: not_for_me's keys). In the service's order: Jellyfin
    first."""
    from . import providers
    chosen = ({key for key in (made or {}).get("services") or () if choices.get(key, True)}
              | {key for key, on in choices.items() if on})
    out = []
    for found in (made or {}).get("titles") or ():
        if not isinstance(found, dict) or (found.get("date") or "") < today.isoformat():
            continue
        if found.get("id") or (found.get("service") in chosen
                               and (rent_buy or found.get("offer") not in providers.STORE)
                               and providers.key(found.get("kind"), found.get("tmdb")) not in put_aside):
            out.append(found)
    return out


def chip(date, today, texts):
    """The card's day: HOY, MAÑANA, the weekday within the week, else "12 DIC"; "" for a day passed."""
    moment = following.parse(date)
    if not moment:
        return ""
    day = moment.date()
    days = (day - today).days
    if days < 0:
        return ""
    if days == 0:
        return texts.today
    if days == 1:
        return texts.tomorrow
    if days < 7:
        return texts.weekdays.split()[day.weekday()]
    return texts.date.format(month=texts.months.split()[day.month - 1], day=day.day)


def kind_of(found):
    """"film", "season" (a season's first episode, but the first season's) or "episode"."""
    if found.get("kind") == "Movie":
        return "film"
    season, episode = found.get("season"), found.get("episode")
    return "season" if episode == 1 and isinstance(season, int) and season > 1 else "episode"


def line(found, today, texts, words):
    """(line, reference) for Inicio's hero: a series' as the series page says it ("Nuevo episodio el
    viernes 5", "T2 · E7": kodyfin.following, words its Texts), a film's "Se estrena el viernes 12"."""
    if found.get("kind") == "Movie":
        moment = following.parse(found.get("date"))
        when = following.day_words(moment.date(), today, words) if moment and moment.date() >= today else ""
        return (texts.film.format(when=when) if when else ""), ""
    return following.upcoming({"follow": True, "next": [found.get("date"), found.get("season"), found.get("episode")]},
                              today, words)


def notice_key(found):
    """What the notice names once: a title on its day."""
    return "soon:{}:{}".format(found.get("key") or "{}:{}".format(found.get("kind"), found.get("tmdb")),
                               found.get("date"))


def due(entries, today, named=()):
    """Today's cards no notice named yet: [(notice key, title, kind)], in the row's order."""
    return [(notice_key(found), found.get("title") or "", kind_of(found)) for found in entries
            if found.get("date") == today.isoformat() and found.get("title") and notice_key(found) not in named]


def notice(found, texts):
    """The notice's one line for today's cards ([(key, title, kind)]), or ""."""
    titles = []
    for _, title, _ in found:
        if title not in titles:
            titles.append(title)
    if not titles:
        return ""
    if len(titles) == 1:
        kinds = {kind for _, _, kind in found}
        template = (texts.one_film if kinds == {"film"} else texts.one_season if kinds == {"season"}
                    else texts.one)
        return template.format(title=titles[0])
    if len(titles) == 2:
        return texts.two.format(first=titles[0], second=titles[1])
    return texts.more.format(first=titles[0], count=len(titles) - 1)
