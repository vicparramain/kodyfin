"""People: the word for what someone is known for, and the person page (mockup 06) as plain data.

Pure: the caller passes the texts (localised by the plugin from its strings.po), TMDb's answer
for the person (tmdb.Client.person) and what the server has (serverindex.tmdb_titles).

The page shows a person's films and series in two rows, those on the server and those not,
one entry per title (cast and crew merged), the most popular first. Talk, news and reality
shows, appearances as themselves, adult titles and titles not out yet are left out.
"""

import re
import unicodedata
from collections import namedtuple

from . import roles

# The page's 200x300 photo when the server has it (TMDb's comes at its h632, the smallest that covers it)
PHOTO = {"fillWidth": 200, "fillHeight": 300}

# TMDb's gender codes: 0 not set, 1 female, 2 male, 3 non-binary
FEMALE, MALE = 1, 2
# TMDb's departments we name, besides acting and directing -> Texts attribute
DEPARTMENTS = {"Writing": "writing", "Production": "production", "Creator": "creator", "Sound": "sound",
               "Camera": "camera", "Editing": "editing"}

# TMDb's series genres that are no fiction: talk, news and reality shows
TALK, NEWS, REALITY = 10767, 10763, 10764
LEFT_OUT_GENRES = frozenset((TALK, NEWS, REALITY))
# Appearing as oneself, in TMDb's English words and the Spanish ones it may give ("Self - Host",
# "Herself (archive footage)", "Él mismo"), compared without case or accents
_SELF = re.compile(r"^(?:self|himself|herself|themselves|themself|yourself|el mismo|ella misma|si mismo|"
                   r"si misma|ellos mismos|ellas mismas|el propio|la propia)(?![a-z])")
# Crew "jobs" that are no work on the title
THANKS = frozenset(("Thanks", "Special Thanks"))
_DATE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
ROLE_LENGTH = 40  # the line about the focused title has room for this much of a role

# The page's filters, Todo first (the default): every title, films, series. Every title it shows can be
# watched (Jellyfin first, then the user's services: kodyfin.providers), so no filter tells them apart.
FILTERS = ("all", "movies", "shows")
ROW = 20  # titles a row shows, as every row

# One title of a filmography. kind: "Movie" or "Series" (Jellyfin's types); tmdb: TMDb's id;
# date: when it came out (YYYY-MM-DD); poster: TMDb's image path or ""; characters: the
# roles played in it; departments: what else they did (TMDb's crew departments).
Credit = namedtuple("Credit", "kind tmdb title year date poster popularity characters departments")
# What a filter shows: the first ROW of each part (Jellyfin's; the user's services') and how many each holds
Rows = namedtuple("Rows", "server services server_total services_total")

# TMDb's answer, trimmed to what the page reads, so the copy kept for a week stays small
_PERSON_KEYS = ("id", "name", "biography", "birthday", "place_of_birth", "known_for_department", "gender",
                "profile_path")
_CREDIT_KEYS = ("id", "title", "original_title", "name", "original_name", "character", "department", "job",
                "release_date", "first_air_date", "poster_path", "popularity", "genre_ids", "adult")
_EMPTY = (None, "", [], False)


class Texts(roles.Texts):
    """Role words, and the words for roles of roles.Texts. English here; the plugin fills them
    from strings.po."""
    actress = "Actress"
    actor = "Actor"
    performer = "Performer"  # acting, when TMDb gives no gender or a non-binary one
    director_female = "Director"
    director_male = "Director"
    directing = "Director"  # no gender: "Dirección" in Spanish
    writing = "Writer"
    production = "Producer"
    creator = "Creator"
    sound = "Sound"
    camera = "Cinematography"
    editing = "Editing"
    as_role = "as {role}"
    separator = " · "


def role(department, gender, texts):
    """Actriz, Actor or Intérprete for acting; Directora, Director or Dirección for directing;
    the department's word for the others we name; "" for the rest."""
    if department == "Acting":
        return texts.actress if gender == FEMALE else texts.actor if gender == MALE else texts.performer
    if department == "Directing":
        return (texts.director_female if gender == FEMALE else texts.director_male if gender == MALE
                else texts.directing)
    name = DEPARTMENTS.get(department)
    return getattr(texts, name) if name else ""


# ----- the person ----------------------------------------------------------------------

# Scripts the skin's fonts draw (Inter: Latin, Greek, Cyrillic). Kodi has no fallback font for its
# windows: a name in kanji, Hangul, Thai, Arabic or Hebrew came as a row of empty boxes ("▯▯▯")
DRAWN_SCRIPTS = ("LATIN", "GREEK", "CYRILLIC")
ALIASES = 5  # other names kept for a person whose name the fonts cannot draw


def drawn(text):
    """Whether the skin's fonts draw every letter of text."""
    return all(unicodedata.name(character, "").startswith(DRAWN_SCRIPTS)
               for character in text or "" if character.isalpha())


def display_name(data, fallback=""):
    """The name the page shows: TMDb's; when the fonts cannot draw it (a Japanese voice actor's in kanji),
    the first of their other names that they can (TMDb's also_known_as, as "Akari Mōrino" for "森野 灯"),
    else fallback (the server's name) when they can draw that; else TMDb's all the same."""
    name = (data.get("name") or "").strip()
    if drawn(name):
        return name or (fallback or "").strip()
    for alias in [alias.strip() for alias in data.get("also_known_as") or [] if alias] + [(fallback or "").strip()]:
        if alias and drawn(alias):
            return alias
    return name


def trim(data):
    """TMDb's answer for a person (tmdb.Client.person) with only what the page reads: the
    person, their credits and the Spanish and English bios; and, for a name the fonts cannot
    draw, the other names they can (an empty list when none: the copy holds them)."""
    kept = {key: data[key] for key in _PERSON_KEYS if data.get(key) not in _EMPTY}
    if not drawn(data.get("name") or ""):
        kept["also_known_as"] = [alias for alias in data.get("also_known_as") or []
                                 if alias and alias.strip() and drawn(alias)][:ALIASES]
    for part in ("movie_credits", "tv_credits"):
        block = data.get(part) or {}
        kept[part] = {side: [{key: credit[key] for key in _CREDIT_KEYS if credit.get(key) not in _EMPTY}
                             for credit in block.get(side) or []] for side in ("cast", "crew")}
    kept["translations"] = {"translations": [
        {"iso_639_1": entry.get("iso_639_1"), "iso_3166_1": entry.get("iso_3166_1"),
         "data": {"biography": entry["data"]["biography"]}}
        for entry in (data.get("translations") or {}).get("translations") or []
        if entry.get("iso_639_1") in ("es", "en") and ((entry.get("data") or {}).get("biography") or "").strip()]}
    return kept


def biography(data):
    """The bio in Spanish (Spain's before other Spanish), else in English (the United States'
    first); "" when TMDb has neither."""
    own = (data.get("biography") or "").strip()
    if own:
        return own
    entries = (data.get("translations") or {}).get("translations") or []
    for language, country in (("es", "ES"), ("en", "US")):
        found = [entry for entry in entries if entry.get("iso_639_1") == language and _bio(entry)]
        if found:
            found.sort(key=lambda entry: entry.get("iso_3166_1") != country)
            return _bio(found[0])
    return ""


def _bio(entry):
    return ((entry.get("data") or {}).get("biography") or "").strip()


def birthplace(text):
    """'Sevilla, Andalucía, España' -> 'Sevilla': the town says enough on one line."""
    return (text or "").split(",")[0].strip()


def meta(data, texts):
    """'Actriz · 1984 · Sevilla': what they are known for, the year they were born and where."""
    year = (data.get("birthday") or "")[:4]
    parts = [role(data.get("known_for_department") or "", data.get("gender") or 0, texts),
             year if year.isdigit() else "", birthplace(data.get("place_of_birth"))]
    return texts.separator.join(part for part in parts if part)


def eyebrow(label, title, year=None):
    """'REPARTO · ÁMBAR (2023)': where the page was opened from."""
    return ("{} · {} ({})".format(label, title, year) if year else "{} · {}".format(label, title)).upper()


# ----- the filmography -----------------------------------------------------------------

def _plain(text):
    decomposed = unicodedata.normalize("NFKD", text or "")
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch)).casefold().strip()


def is_self(character):
    """An appearance as oneself: 'Self', 'Herself (archive footage)', 'Él mismo'..."""
    return bool(_SELF.match(_plain(character)))


def credits(data, today):
    """One Credit per film or series in TMDb's answer, the most popular first (then the newest).

    Cast and crew of the same title make one entry. Left out: adult titles, talk, news and
    reality shows, appearances as themselves, thanks, and titles not out by today (no date, or a
    later one). today: 'YYYY-MM-DD' (or a date).
    """
    today = today if isinstance(today, str) else today.isoformat()
    found = {}
    for part, kind, title_key, original_key, date_key in (
            ("movie_credits", "Movie", "title", "original_title", "release_date"),
            ("tv_credits", "Series", "name", "original_name", "first_air_date")):
        block = data.get(part) or {}
        for side in ("cast", "crew"):
            for credit in block.get(side) or []:
                if not credit.get("id") or credit.get("adult"):
                    continue
                if kind == "Series" and LEFT_OUT_GENRES.intersection(credit.get("genre_ids") or ()):
                    continue
                if side == "cast" and is_self(credit.get("character")):
                    continue
                if side == "crew" and credit.get("job") in THANKS:
                    continue
                date = (credit.get(date_key) or "")[:10]
                if not _DATE.match(date) or date > today:
                    continue
                key = (kind, str(credit["id"]))
                entry = found.get(key)
                if entry is None:
                    entry = found[key] = {"title": credit.get(title_key) or credit.get(original_key) or "",
                                          "date": date, "poster": "", "popularity": 0, "characters": [],
                                          "departments": []}
                entry["poster"] = entry["poster"] or credit.get("poster_path") or ""
                entry["popularity"] = max(entry["popularity"], credit.get("popularity") or 0)
                if side == "cast":
                    character = (credit.get("character") or "").strip()
                    if character and character not in entry["characters"]:
                        entry["characters"].append(character)
                elif credit.get("department") and credit["department"] not in entry["departments"]:
                    entry["departments"].append(credit["department"])
    titles = [Credit(kind, tmdb_id, entry["title"], int(entry["date"][:4]), entry["date"], entry["poster"],
                     entry["popularity"], tuple(entry["characters"]), tuple(entry["departments"]))
              for (kind, tmdb_id), entry in found.items()]
    titles.sort(key=lambda title: title.title)
    titles.sort(key=lambda title: (title.popularity, title.date), reverse=True)
    return titles


def has_credit(data, kind, tmdb_id):
    """Whether TMDb's answer for a person credits them with this film or series (kind "Movie"
    or "Series"), in its cast or crew: how a Reparto row tells which of several namesakes it is."""
    block = data.get("movie_credits" if kind == "Movie" else "tv_credits") or {}
    return any(str(credit.get("id")) == str(tmdb_id) for side in ("cast", "crew") for credit in block.get(side) or [])


def role_text(credit, texts):
    """'como Lucía' for a role (said as Reparto says it, kodyfin.roles: 'como Woody (voz)'), else
    what they do on a show ('Narración'), else what they did, as their departments' words
    ('Dirección, Guion'); "" when TMDb names none of it. A long role is cut at a word, with an
    ellipsis."""
    names = [name for name in (roles.character(raw, texts) for raw in credit.characters) if name]
    if names:
        text = texts.as_role.format(role=" / ".join(names[:2]))
        if len(text) <= ROLE_LENGTH:
            return text
        cut = text[:ROLE_LENGTH - 1]
        if " " in cut[len(cut) // 2:]:  # at a word, unless that loses half of it
            cut = cut[:cut.rfind(" ")]
        return cut.rstrip(" /,;:.-") + "…"
    said = next((roles.line(raw, texts) for raw in credit.characters if roles.line(raw, texts)), "")
    if said:
        return said
    words = []
    for department in credit.departments:
        name = "directing" if department == "Directing" else DEPARTMENTS.get(department)
        word = getattr(texts, name) if name else ""
        if word and word not in words:
            words.append(word)
    return ", ".join(words[:2])


def line(credit, texts, kind_word=""):
    """The line about the focused title: 'Ámbar · 2023 · como Lucía'. kind_word: said after
    the title for a series ('Serie'), when given."""
    parts = [credit.title, kind_word if credit.kind == "Series" else "", str(credit.year or ""),
             role_text(credit, texts)]
    return texts.separator.join(part for part in parts if part)


# ----- filters and the two rows ---------------------------------------------------------

def matches(credit, name):
    """Whether a title belongs to the filter name (FILTERS)."""
    if name == "movies":
        return credit.kind == "Movie"
    if name == "shows":
        return credit.kind == "Series"
    return True


def rows(titles, server_keys, service_keys=(), limit=ROW):
    """What each filter shows: {filter: Rows}. server_keys: the (kind, TMDb id) of the titles the server
    has, which always go in the first row, whatever service has them too (Jellyfin first); service_keys:
    those one of the user's services has, the second row. A title in neither is not shown."""
    out = {}
    for name in FILTERS:
        chosen = [title for title in titles if matches(title, name)]
        server = [title for title in chosen if (title.kind, title.tmdb) in server_keys]
        services = [title for title in chosen if (title.kind, title.tmdb) not in server_keys
                    and (title.kind, title.tmdb) in service_keys]
        out[name] = Rows(server[:limit], services[:limit], len(server), len(services))
    return out


def counts(titles, server_keys, service_keys=()):
    """Titles each filter shows, both rows: {"all": 34, "movies": 20, "shows": 14}."""
    return {name: sum(1 for title in titles if matches(title, name) and ((title.kind, title.tmdb) in server_keys
                                                                         or (title.kind, title.tmdb) in service_keys))
            for name in FILTERS}
