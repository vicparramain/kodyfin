"""Buscar with the user's services (boards L39 and L39b, 1 December 2026): whatever a search finds on the
server comes first, then what the user's services (Mis servicios) have, each with its service's official
logo, so that Kodyfin is where everything is found.

The rules are those of the titles of the user's services everywhere (kodyfin.outside): Jellyfin first,
always; only the user's services, never a title nobody can watch (no "No disponible"); never one the
household watched as far as Kodyfin can know (the Trakt account's history) nor one put aside from an
outside card's menu (No me interesa, Ya la he visto: kodyfin.dismissed).

- Películas and Series: TMDb's search for the typed term (/search/multi, Spain's titles), sent with the
  library's search after the same pause (kodyfin.search.Pacer), from FROM_LETTERS letters on. Its first
  LOOKUPS films and series that the server lacks in any library, out by today, with a poster, not adult
  and known to a few voters, that nobody put aside or watched (candidates), are checked against where to
  watch them in Spain (kodyfin.providers: a week in its cache, else a request each, once the library's
  rows show and the term has settled); those one of the user's services offers (checked) follow the
  library's titles in their row, in TMDb's order, a title the library's answer has by TMDb id or by name
  and year left out (rest).
- A row's note counts both: "3 aquí · 2 en tus servicios" (note); a row of the library's alone has none,
  the count line over the rows saying it. Under each poster, its caption: the year and, for a title of
  the user's services, its service: "2024 · Netflix" (caption).
- The AI row (kodyfin.aisearch, only for a query read as a request: a title being typed never goes to
  Google): TMDb's search for the request's own words ("verano" of "algo de verano para reír":
  request_words), whose titles the user's services offer (checked as above), and TMDb's discover on their
  plans in Spain, by what the request was read as, its kinds, genres, years and countries (discover_plan),
  each well rated and lacking from the server, give up to AI_CANDIDATES titles (ai_candidates, merged: those
  named for the request first). They go among Gemini's candidates after the library's as
  kodyfin.ai.outside_entry sends them: the title, year, type, genres and TMDb rating, and their premise
  (premise: TMDb's overview in Spanish, else in English, cut to PREMISE characters; the user's choice of 1
  December 2026, so Gemini can tell what they are about, as the library's cards tell it). Those it picks are
  checked against where to watch them as above and follow the library's picks in the row, each with its
  reason, AI_SHOWN at most. A request for something short takes none, as only the server's runtimes are
  known (kodyfin.themes does the same).

Pure: no Kodi imports. Buscar's window and the AI row's work (plugin.video.kodyfin's searchwindow.py,
askai.py and onservices.py) pass what TMDb and the caches say.
"""

import re
import unicodedata
from collections import namedtuple

from . import providers, reasons

FROM_LETTERS = 3  # as Personas (kodyfin.search.FROM_LETTERS): a shorter term matches half of TMDb
LOOKUPS = 8  # titles of one search checked against where to watch them, at most
AT_ONCE = 4  # of them asked of TMDb at once, a connection each
SEARCH_VOTES = 5  # votes a title of TMDb's search needs: those unknown to anyone are seldom on a service
POSTER = "w342"  # TMDb's poster size for 240x360, as the person page's and Mi lista's (router.POSTER_SIZE)
ROW = 20  # the library's cards in a row (kodyfin.search.LIMIT), a full row's count said 20+

AI_CANDIDATES = 20  # the user's services' titles among Gemini's candidates, after the library's 150
AI_SHOWN = 8  # of those it picks, shown at most, after the library's picks
AI_PAGES = 2  # pages of discover a kind, the second only when the first leaves too few
AI_MIN_VOTES, AI_MIN_RATING = 50, 6.0  # well known and well rated, as Inicio's suggestions (kodyfin.outside)
AI_WORDS = 2  # the request's own words TMDb's search is asked for, at most
AI_WORD_TITLES = 8  # of their titles, checked against where to watch them, at most
# Characters of a premise sent with a title of the user's services: a little under the library's cards'
# (kodyfin.reasons.PREMISE_LIMIT, 120), so twenty of them keep the request near its size
PREMISE = 100
STEM = 5  # the letters of a word kodyfin.ai.read_wish keeps as its stem (ai.STEM)

# TMDb's genre ids by kind, as kodyfin.genres names them (TMDb's series lists merge Action & Adventure,
# named Acción, and Sci-Fi & Fantasy, Ciencia ficción; its Kids are Familia)
GENRE_NAMES = {
    "Movie": {28: "Acción", 12: "Aventura", 16: "Animación", 35: "Comedia", 80: "Crimen", 99: "Documental",
              18: "Drama", 10751: "Familia", 14: "Fantasía", 36: "Historia", 27: "Terror", 10402: "Música",
              9648: "Misterio", 10749: "Romance", 878: "Ciencia ficción", 10770: "Película de TV", 53: "Suspense",
              10752: "Bélica", 37: "Western"},
    "Series": {10759: "Acción", 16: "Animación", 35: "Comedia", 80: "Crimen", 99: "Documental", 18: "Drama",
               10751: "Familia", 10762: "Familia", 9648: "Misterio", 10763: "Noticias", 10764: "Reality",
               10765: "Ciencia ficción", 10766: "Telenovela", 10767: "Entrevistas", 10768: "Bélica", 37: "Western"},
}
# The genres a request asks discover for, by kind: kodyfin's names to TMDb's ids (kodyfin.outside's table)
# and, for the genres TMDb's series never carry, what it files such series under (kodyfin.ai's stand-ins)
SERIES_STAND_INS = {"Romance": ("Drama", "Telenovela"), "Terror": ("Misterio", "Ciencia ficción"),
                    "Suspense": ("Misterio", "Crimen"), "Historia": ("Bélica", "Documental", "Drama"),
                    "Música": ("Documental", "Reality")}
# Talk and news shows are no title to suggest (as the person page leaves them out)
LEFT_OUT_GENRES = frozenset((10763, 10767))
# The countries a request names (kodyfin.reasons.countries_in: Spanish names), as TMDb's discover takes them
COUNTRY_CODES = {
    "Estados Unidos": "US", "Reino Unido": "GB", "España": "ES", "Francia": "FR", "Alemania": "DE", "Italia": "IT",
    "Japón": "JP", "Corea del Sur": "KR", "China": "CN", "Hong Kong": "HK", "Taiwán": "TW", "India": "IN",
    "México": "MX", "Argentina": "AR", "Colombia": "CO", "Chile": "CL", "Perú": "PE", "Brasil": "BR",
    "Uruguay": "UY", "Venezuela": "VE", "Paraguay": "PY", "Cuba": "CU", "Canadá": "CA", "Australia": "AU",
    "Nueva Zelanda": "NZ", "Irlanda": "IE", "Dinamarca": "DK", "Suecia": "SE", "Noruega": "NO", "Finlandia": "FI",
    "Islandia": "IS", "Bélgica": "BE", "Países Bajos": "NL", "Polonia": "PL", "Rusia": "RU", "Ucrania": "UA",
    "Turquía": "TR", "Tailandia": "TH", "Indonesia": "ID", "Filipinas": "PH", "Israel": "IL", "Irán": "IR",
    "Arabia Saudí": "SA", "Egipto": "EG", "Marruecos": "MA", "Sudáfrica": "ZA", "Austria": "AT", "Suiza": "CH",
    "Grecia": "GR", "Portugal": "PT", "Chequia": "CZ", "Hungría": "HU", "Rumanía": "RO",
}

# What discover is asked for one kind of a request: TMDb's genre ids (any of them), the years (from, to)
# or None, and the countries' codes (any of them)
Discover = namedtuple("Discover", "kind genres years countries")


class Texts(object):
    """A row's note and a caption's words. English here; the window fills them from strings.po."""
    here = "{count} here"
    services = "{count} on your services"
    full = "{count}+"
    separator = " · "


def plain(text):
    """'El Último Verano' -> 'el ultimo verano': no case, accents or signs."""
    decomposed = unicodedata.normalize("NFKD", text or "")
    stripped = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    return " ".join(re.sub(r"[\W_]+", " ", stripped.casefold()).split())


def key_of(found):
    """'Movie:603': a title of the user's services by its type and TMDb id, as the caches and the dismissed
    list name it."""
    return providers.key(found.get("kind"), found.get("tmdb"))


def genre_names(kind, ids, limit=3):
    """kodyfin's names of TMDb's genre ids of a film (kind "Movie") or series, each once, in TMDb's order."""
    table = GENRE_NAMES["Series" if kind == "Series" else "Movie"]
    names = []
    for number in ids or ():
        name = table.get(number) if isinstance(number, int) else None
        if name and name not in names:
            names.append(name)
    return names[:limit]


# ----- Películas and Series -------------------------------------------------------------------

def wants(term):
    """Whether a typed term is long enough for TMDb's search."""
    return len("".join((term or "").split())) >= FROM_LETTERS


def candidates(results, today, server_has=(), put_aside=(), limit=LOOKUPS, min_votes=SEARCH_VOTES):
    """The titles of TMDb's search worth checking against where to watch them, in its order, limit at most:
    films and series out by today ('YYYY-MM-DD'), with a poster, not adult, with min_votes, that the server
    lacks (server_has: (kind, TMDb id) of every title it has, in any library) and nobody put aside or
    watched (put_aside: title keys, 'Movie:603'). results: tmdb.Client.search_cards' answer."""
    server_has, put_aside = set(server_has or ()), set(put_aside or ())
    out, seen = [], set()
    for result in results or ():
        kind, tmdb_id = result.get("kind"), str(result.get("id") or "")
        if kind not in ("Movie", "Series") or not tmdb_id.isdigit() or (kind, tmdb_id) in seen:
            continue
        if result.get("adult") or not result.get("poster") or (result.get("votes") or 0) < min_votes:
            continue
        date = result.get("date") or ""
        if not date or date > today:
            continue
        if (kind, tmdb_id) in server_has or providers.key(kind, tmdb_id) in put_aside:
            continue
        seen.add((kind, tmdb_id))
        out.append(result)
        if len(out) >= limit:
            break
    return out


def entry(result, offer, logo=""):
    """A title of the user's services as Buscar shows it, from TMDb's card of it (search_cards',
    discover_cards') and the offer it is shown with (kodyfin.providers.Offer): its type and TMDb id, title,
    year, poster and backdrop, genres, rating, the service, how it offers it and that service's logo (TMDb's path)."""
    kind = "Series" if result.get("kind") == "Series" else "Movie"
    service = providers.SERVICE_OF.get(offer.provider)
    genres = result.get("genres") or []
    return {"kind": kind, "tmdb": str(result.get("id") or result.get("tmdb") or ""),
            "title": " ".join((result.get("title") or result.get("original") or "").split()),
            "year": result.get("year") or None, "poster": result.get("poster") or "",
            "backdrop": result.get("backdrop") or "",
            "genres": genre_names(kind, genres) if genres and isinstance(genres[0], int) else list(genres)[:3],
            "rating": float(result.get("rating") or 0), "votes": int(result.get("votes") or 0),
            "service": service.key if service else "", "offer": offer.kind, "logo": logo or offer.logo or ""}


def checked(found, offers_of, services, rent_buy=False, logos=None):
    """The titles of found (candidates', or the AI's picks) one of the user's services offers, as entries
    with the first such offer, in found's order. offers_of: {(kind, TMDb id): [Offer]} (where to watch each,
    kodyfin.providers.offers; a title not in it is not known, so not shown); services and rent_buy: the
    user's (Mis servicios); logos: TMDb's logos of the providers (kodyfin.providers.logos_of)."""
    out = []
    for result in found or ():
        kind = "Series" if result.get("kind") == "Series" else "Movie"
        tmdb_id = str(result.get("id") or result.get("tmdb") or "")
        mine = providers.mine(offers_of.get((kind, tmdb_id)) or [], services, rent_buy)
        if mine:
            out.append(entry(dict(result, kind=kind, id=tmdb_id), mine[0], providers.logo_path(mine[0], logos)))
    return out


def library_marks(items):
    """What tells a title of the library's answer (Jellyfin's items): {(kind, TMDb id)} and
    {(kind, plain name)} with their years, for rest()."""
    ids, names = set(), {}
    for item in items or ():
        kind = item.get("Type")
        if kind not in ("Movie", "Series"):
            continue
        tmdb_id = str(((item.get("ProviderIds") or {}).get("Tmdb") or "")).strip()
        if tmdb_id:
            ids.add((kind, tmdb_id))
        for name in (item.get("Name"), item.get("OriginalTitle")):
            if plain(name):
                names.setdefault((kind, plain(name)), set()).add(item.get("ProductionYear"))
    return ids, names


def rest(entries, items, put_aside=()):
    """The entries a row adds after the library's answer (items: its Jellyfin items): without a title the
    answer has by TMDb id, or by name and year a year apart at most (a copy without a TMDb id), nor one put
    aside since (put_aside: title keys)."""
    ids, names = library_marks(items)
    put_aside = set(put_aside or ())
    out = []
    for found in entries or ():
        kind = found.get("kind")
        if (kind, str(found.get("tmdb"))) in ids or key_of(found) in put_aside:
            continue
        years = names.get((kind, plain(found.get("title"))))
        if years is not None and (not found.get("year") or any(not year or abs(year - found["year"]) <= 1
                                                                for year in years)):
            continue
        out.append(found)
    return out


def by_kind(entries):
    """(films, series) of entries, each in its order."""
    films = [found for found in entries or () if found.get("kind") != "Series"]
    series = [found for found in entries or () if found.get("kind") == "Series"]
    return films, series


def note(here, there, texts, full=ROW):
    """A row's note: '3 aquí · 2 en tus servicios', '20+ aquí · 1 en tus servicios', '2 en tus servicios'
    (here: the library's cards, there: the user's services'); "" without any of the user's services, the
    count line saying the rest."""
    if not there:
        return ""
    parts = []
    if here:
        parts.append(texts.here.format(count=texts.full.format(count=full) if here >= full else here))
    parts.append(texts.services.format(count=there))
    return texts.separator.join(parts)


def caption(year, texts, service_key=""):
    """The line under a poster: its year ('2021'), and for a title of the user's services its service
    ('2024 · Netflix'); either alone when the other is unknown."""
    service = providers.service(service_key) if service_key else None
    return texts.separator.join(part for part in (str(year or ""), service.name if service else "") if part)


# ----- the AI row ---------------------------------------------------------------------------------

def genre_ids(kind, names):
    """TMDb's ids for a request's genres (kodyfin's names) of films (kind "Movie") or series: for series,
    a genre TMDb's series never carry asks for what it files such series under."""
    from . import outside
    table = outside.TMDB_GENRES["Series" if kind == "Series" else "Movie"]
    found = []
    for name in names or ():
        for wanted in ((name,) if kind != "Series" or name in table else SERIES_STAND_INS.get(name, ())):
            number = table.get(wanted)
            if number and number not in found:
                found.append(number)
    return tuple(found)


def discover_plan(wish, like=None):
    """What TMDb's discover is asked for a request (wish: kodyfin.ai.Wish, as aisearch.wish reads it): a
    Discover per kind it admits, with its genres (and those of the title it is like: like, the catalog's
    title, else None), its years and its countries; [] for a request for something short, as only the
    server's runtimes are known."""
    if wish.short or wish.minutes:
        return []
    kinds = tuple(wish.kinds)
    names = list(wish.genres)
    if like is not None:
        if len(kinds) == 2 and like.kind in kinds:
            kinds = (like.kind,)
        names += [name for name in like.genres if name not in names]
    countries = tuple(sorted({COUNTRY_CODES[name] for name in wish.countries or () if name in COUNTRY_CODES}))
    return [Discover(kind, genre_ids(kind, names), wish.years, countries) for kind in kinds]


def usable(result, today):
    """A title of discover worth sending: a film or series out by today, with a poster, not adult, no talk
    or news show, AI_MIN_VOTES votes rating it AI_MIN_RATING or more."""
    if result.get("kind") not in ("Movie", "Series") or not str(result.get("id") or "").isdigit():
        return False
    if result.get("adult") or not result.get("poster") or LEFT_OUT_GENRES.intersection(result.get("genres") or ()):
        return False
    date = result.get("date") or ""
    if not date or date > today:
        return False
    return (result.get("votes") or 0) >= AI_MIN_VOTES and (result.get("rating") or 0) >= AI_MIN_RATING


def picked(answers, today, server_has=(), put_aside=(), count=AI_CANDIDATES):
    """The cards of answers ([[card]], each list in TMDb's order: a Discover's pages, or a word's search)
    worth sending (usable) that the server lacks and nobody put aside or watched, each once, the lists taken in
    turns, count at most."""
    server_has, put_aside = set(server_has or ()), set(put_aside or ())

    def wanted(result):
        ref = (result.get("kind"), str(result.get("id")))
        return usable(result, today) and ref not in server_has and providers.key(*ref) not in put_aside
    lists = [[result for result in answer or () if wanted(result)] for answer in answers or ()]
    out, seen = [], set()
    for row in range(max([len(found) for found in lists] or [0])):
        for found in lists:
            if row >= len(found) or len(out) >= count:
                continue
            ref = (found[row]["kind"], str(found[row]["id"]))
            if ref not in seen:
                seen.add(ref)
                out.append(found[row])
    return out


def premise(overview, limit=PREMISE):
    """What a title of the user's services is about, as Gemini is told it: its overview's first sentence (two
    when the first is a mere setting), cut at a word to limit characters (kodyfin.reasons.premise_of)."""
    return reasons.premise_of(overview, limit)


def ai_entry(result):
    """A card as Gemini's candidates take it (kodyfin.ai.outside_entry): its type, TMDb id, title, year,
    poster, genres, rating and votes, and its premise from its overview ("" without one: the caller asks for
    it in English)."""
    kind = result["kind"]
    return {"kind": kind, "tmdb": str(result["id"]), "title": " ".join((result.get("title") or "").split()),
            "year": result.get("year") or None, "poster": result.get("poster") or "",
            "backdrop": result.get("backdrop") or "",
            "genres": genre_names(kind, result.get("genres")), "rating": round(float(result.get("rating") or 0), 1),
            "votes": int(result.get("votes") or 0), "premise": premise(result.get("overview"))}


def ai_candidates(answers, today, server_has=(), put_aside=(), count=AI_CANDIDATES, named=()):
    """The user's services' titles among Gemini's candidates, count at most: first named, the titles of the
    request's own words one of the user's services offers (cards, checked already), then those of discover's
    answers ([[card]], one list per Discover of the plan) worth sending (picked: the kinds taken in turns), each
    once and as ai_entry makes it."""
    out, seen = [], set()
    for result in list(named or ()) + picked(answers, today, server_has, put_aside, count):
        ref = (result["kind"], str(result["id"]))
        if ref not in seen and len(out) < count:
            seen.add(ref)
            out.append(ai_entry(result))
    return out


def request_words(text, wish):
    """The request's own words TMDb's search is asked for, as they were written ("verano" of "algo de verano
    para reír"): those whose stems kodyfin.ai.read_wish kept (wish.words: five letters or more, no common
    word, no genre, mood or kind, no nationality, not the title it is like; none for the description of one
    title), each once, AI_WORDS at most."""
    stems, out, seen = set(wish.words or ()), [], set()
    for raw in (text or "").split():
        word = raw.strip(".,;:¡!¿?«»\"'()")
        written = plain(word)
        if not written or " " in written or len(written) < STEM or written[:STEM] not in stems or written in seen:
            continue
        seen.add(written)
        out.append(word)
        if len(out) >= AI_WORDS:
            break
    return out
