"""Compartir (Kodyfin en el móvil): a link or a post's text pasted on the phone's page (kodyfin.sendgames' Bridge,
service.kodyfin's resources/lib/phoneservice.py), read for the title it names, which then opens on the TV: its
page when the server has it (Jellyfin first, always), else the dialog of a title from elsewhere when one of the
user's services has it, else the phone says so (CLAUDE.md: outside titles only from the user's services).

What a text names a title by, the surest first:
- an id in a link: IMDb's (tt...), TMDb's (/movie/<id>, /tv/<id>);
- a link whose path spells it: Letterboxd's film (a year at its end when two films share a name), JustWatch's
  (its kind in the path);
- the words of the text: a quoted title (Netflix's share says Mira "X" en Netflix), the hashtags (#DunePartTwo),
  a short line, and any title of the server's written in it (named: capitalised, long enough not to be a
  phrase of everyday speech);
- what a link's own page calls it, asked only when nothing before named a title: a Netflix title (its page's
  title), a short link (boxd.it: where it leads). A YouTube link names nothing by itself: only YouTube's oEmbed
  tells its title, which sends that link, and nothing else, to YouTube (ASK_YOUTUBE: the user's choice,
  2 December 2026). Nor do
  Instagram's and TikTok's: their pages need a login or a script, and TikTok's oEmbed no longer gives a
  caption (2 December 2026), so only the post's text pasted counts.

Phrases go to TMDb's search, SEARCHES at most a share: a strong one (a link's slug, a quote, a page's title)
takes TMDb's first answer, of its year when the link gives one; a weak one (a hashtag, a line) only a title it
equals word for word, known to MIN_VOTES voters. Pure: the lookups are the caller's (Lookups).
"""

import html
import json
import re
import unicodedata
import urllib.parse
from collections import namedtuple

from . import duplicates

ASK_YOUTUBE = True  # the user's choice, 2 December 2026: a shared YouTube link goes to YouTube's oEmbed for its title
SEARCHES = 3  # TMDb searches a share may make
PAGES = 3  # pages a share may read (a short link, then the page it leads to)
MIN_VOTES = 20  # a weak phrase's title must be known to this many voters
INSIDE_CHARS, INSIDE_WORDS = 12, 2  # a server's title found inside a longer text: this long, and capitalised
LINE_WORDS = 8  # a line this short may be a title
TEXT_MAX = 4000  # characters read of a share
YEARS = (1870, 2035)  # what reads as a year (Blade Runner 2049's slug ends in its title, not a year)

YOUTUBE_OEMBED = "https://www.youtube.com/oembed?format=json&url="
NETFLIX_TITLE = "https://www.netflix.com/title/"

# how: imdb, tmdb (value its id, kind its type), phrase (value normalised words), or what needs a page:
# short (a link), netflix (a title id), youtube (a video id)
Clue = namedtuple("Clue", "how value kind year strong")
Reading = namedtuple("Reading", "clues text year")  # text: the words, normalised, links left out
Hit = namedtuple("Hit", "id kind title year")  # a title of the server: the copy to open

LINK = re.compile(r"https?://[^\s<>\"'«»“”‘’]+", re.IGNORECASE)
BARE_LINK = re.compile(r"(?<![\w/.@])((?:www\.|m\.)?(?:imdb\.com|themoviedb\.org|letterboxd\.com|boxd\.it|"
                       r"justwatch\.com|netflix\.com|youtube\.com|youtu\.be|tiktok\.com|instagram\.com)"
                       r"/[^\s<>\"'«»“”‘’]*)", re.IGNORECASE)
TRAILING = ".,;:!?)]}>»”’'\""
IMDB_ID = re.compile(r"(?<![a-z0-9])(tt\d{7,9})(?!\d)", re.IGNORECASE)
QUOTE = re.compile(r'"([^"\n]{2,90})"|«([^»\n]{2,90})»|“([^”\n]{2,90})”|‘([^’\n]{2,90})’')
HASHTAG = re.compile(r"(?<![\w&])#(\w{2,60})")
MENTION = re.compile(r"(?<![\w])@[\w.]+")
YEAR = re.compile(r"(?<!\d)(1[89]\d\d|20\d\d)(?!\d)")
SPLIT = re.compile(r"[\n\r]+|[.!?¡¿|•·]+(?:\s|$)|\s[-–—]\s")
APOSTROPHES = "'’`´"
JUSTWATCH_KINDS = {"pelicula": "Movie", "movie": "Movie", "film": "Movie", "filme": "Movie",
                   "serie": "Series", "tv-show": "Series", "tv-series": "Series", "series": "Series"}
# Hashtags that name no title: the platforms', the genres', the services' and the reach's
GENERIC = frozenset((
    "fyp", "fy", "foryou", "foryoupage", "parati", "paratii", "viral", "trending", "explore", "explorepage", "tiktok",
    "reels", "reel", "instagram", "instareels", "cine", "cinema", "cinefilo", "cinefila", "cinephile", "movie",
    "movies", "film", "films", "filmtok", "movietok", "cinetok", "pelicula", "peliculas", "peli", "pelis", "serie",
    "series", "seriestv", "tv", "streaming", "netflix", "netflixespana", "hbo", "hbomax", "max", "primevideo",
    "disney", "disneyplus", "movistarplus", "filmin", "recomendacion", "recomendaciones", "recomendaciondepeliculas",
    "trailer", "review", "resena", "critica", "anime", "terror", "horror", "comedia", "comedy", "drama",
    "thriller", "accion", "action", "scifi", "documental", "love", "humor", "meme", "memes", "fypシ"))
SERIES_WORDS = frozenset(("serie", "series", "temporada", "temporadas", "season", "seasons", "episodio",
                          "episodios", "episode", "capitulo", "capitulos", "miniserie", "docuserie"))
MOVIE_WORDS = frozenset(("pelicula", "peliculas", "peli", "pelis", "movie", "film", "filme", "largometraje"))
TRAILER_WORDS = re.compile(r"(?<!\w)(?:official|oficial|final|new|nuevo|teaser|trailer|tr[aá]iler|clip|promo|"
                           r"hd|4k|uhd|subtitulado|doblado|espa[nñ]ol|castellano|latino|vose|vos|sub|dub|"
                           r"#\d+)(?!\w)", re.IGNORECASE)


# ----- words ---------------------------------------------------------------------------------------

def _folded(text, lower):
    out = []
    for char in unicodedata.normalize("NFKD", text or ""):
        if char in APOSTROPHES:
            continue
        category = unicodedata.category(char)
        if category.startswith("M"):  # an accent, apart from its letter
            continue
        out.append((char.lower() if lower else char) if category[0] in "LN" else " ")
    return " ".join("".join(out).split())


def norm(text):
    """Words as titles are compared: no accents, apostrophes or punctuation, in lower case ("Schindler's List"
    and the slug schindlers-list read alike)."""
    return _folded(text, True)


def year_of(value):
    try:
        year = int(value)
    except (TypeError, ValueError):
        return None
    return year if YEARS[0] <= year <= YEARS[1] else None


def hashtag_words(tag):
    """#DunePartTwo as "dune part two", #dune_2 as "dune 2"."""
    spaced = re.sub(r"(?<=[a-zß-öø-ÿ])(?=[A-ZÀ-ÖØ-Þ])|(?<=[^\W\d_])(?=\d)|(?<=\d)(?=[^\W\d_])", " ",
                    tag.replace("_", " "))
    return norm(spaced)


# ----- links -----------------------------------------------------------------------------------------

def site(host, *domains):
    host = (host or "").lower().rstrip(".")
    return any(host == domain or host.endswith("." + domain) for domain in domains)


def links(text):
    """([links], the text without them): with a scheme, or a known site's written bare."""
    found = [match.group(0) for match in LINK.finditer(text)]
    rest = LINK.sub(" ", text)
    found += ["https://" + match.group(1) for match in BARE_LINK.finditer(rest)]
    rest = BARE_LINK.sub(" ", rest)
    return [link.rstrip(TRAILING) for link in found], rest


def slug_clue(slug, kind):
    """A title spelled in a link's path ("dune-part-two", "dune-2021": a year at its end tells two apart)."""
    words, year = slug.lower(), None
    match = re.match(r"^(.+)-(\d{4})$", words)
    if match and year_of(match.group(2)):
        words, year = match.group(1), year_of(match.group(2))
    words = norm(words.replace("-", " "))
    return [Clue("phrase", words, kind, year, True)] if words else []


def youtube_id(host, segments, query):
    if site(host, "youtu.be"):
        candidate = segments[0] if segments else ""
    elif segments[:1] and segments[0] in ("shorts", "embed", "live", "v"):
        candidate = segments[1] if len(segments) > 1 else ""
    else:
        candidate = (query.get("v") or [""])[0]
    return candidate if re.fullmatch(r"[A-Za-z0-9_-]{11}", candidate or "") else ""


def link_clues(link):
    """What one link says of a title."""
    try:
        parts = urllib.parse.urlsplit(link)
        host = parts.hostname or ""
    except ValueError:
        return []
    path = urllib.parse.unquote(parts.path)
    query = urllib.parse.parse_qs(parts.query)
    segments = [segment for segment in path.split("/") if segment]
    if site(host, "imdb.com"):
        match = IMDB_ID.search(path)
        return [Clue("imdb", match.group(1).lower(), None, None, True)] if match else []
    if site(host, "themoviedb.org"):
        match = re.search(r"/(movie|tv)/(\d+)", path)
        return ([Clue("tmdb", match.group(2), "Movie" if match.group(1) == "movie" else "Series", None, True)]
                if match else [])
    if site(host, "letterboxd.com"):
        if "film" in segments[:-1]:
            return slug_clue(segments[segments.index("film") + 1], "Movie")
        return []
    if site(host, "justwatch.com"):
        for position, segment in enumerate(segments[:-1]):
            kind = JUSTWATCH_KINDS.get(segment.lower())
            if kind:
                return slug_clue(segments[position + 1], kind)
        return []
    if site(host, "netflix.com"):
        match = re.search(r"/(?:title|watch)/(\d+)", path)
        number = match.group(1) if match else (query.get("jbv") or [""])[0]
        return [Clue("netflix", number, None, None, True)] if number.isdigit() else []
    if site(host, "youtube.com", "youtu.be"):
        video = youtube_id(host, segments, query)
        return [Clue("youtube", video, None, None, True)] if video else []
    if site(host, "boxd.it"):
        return [Clue("short", link, None, None, True)]
    return []


# ----- a text --------------------------------------------------------------------------------------

def read(text):
    """A shared text as clues, the surest first, and its words for the server's titles named in it."""
    text = (text or "")[:TEXT_MAX]
    found, rest = links(text)
    clues = []
    for link in found:
        clues += link_clues(link)
    for match in IMDB_ID.finditer(rest):  # an id written alone
        clues.append(Clue("imdb", match.group(1).lower(), None, None, True))
    folded = norm(rest).split()
    kind = ("Series" if SERIES_WORDS.intersection(folded) else "Movie" if MOVIE_WORDS.intersection(folded) else None)
    years = {year_of(value) for value in YEAR.findall(rest)} - {None}
    year = years.pop() if len(years) == 1 else None
    for match in QUOTE.finditer(rest):
        words = norm(next(group for group in match.groups() if group))
        if words:
            clues.append(Clue("phrase", words, kind, None, True))
    for tag in HASHTAG.findall(rest):
        words = hashtag_words(tag)
        if words and words.replace(" ", "") not in GENERIC and tag.lower() not in GENERIC:
            clues.append(Clue("phrase", words, kind, None, False))
    plain = MENTION.sub(" ", HASHTAG.sub(" ", rest))
    for line in SPLIT.split(plain):
        words = norm(line)
        if (words and len(words.split()) <= LINE_WORDS and any(char.isalpha() for char in words)
                and not IMDB_ID.fullmatch(words)):
            clues.append(Clue("phrase", words, kind, None, False))
    seen, unique = set(), []
    for clue in clues:
        if (clue.how, clue.value) not in seen:
            seen.add((clue.how, clue.value))
            unique.append(clue)
    return Reading(unique, _folded(plain, False), year)


def page_title(page):
    """What a title's page calls it (Netflix's: "Ver Stranger Things | Netflix", og:title first)."""
    for tag in re.findall(r"<meta\b[^>]*>", page or "", re.IGNORECASE):
        if re.search(r"""(?:property|name)\s*=\s*["']og:title["']""", tag, re.IGNORECASE):
            match = re.search(r"""content\s*=\s*"([^"]*)"|content\s*=\s*'([^']*)'""", tag, re.IGNORECASE)
            if match:
                return _site_title(html.unescape(match.group(1) or match.group(2) or ""))
    match = re.search(r"<title[^>]*>([^<]+)</title>", page or "", re.IGNORECASE)
    return _site_title(html.unescape(match.group(1))) if match else ""


def _site_title(name):
    name = re.split(r"\s+[|–—-]\s+", name.strip())[0]
    name = re.sub(r"^(?:ver|watch|mira)\s+", "", name, flags=re.IGNORECASE).strip()
    return "" if norm(name) in ("", "netflix") else name


def trailer_title(name):
    """(title, year) from a trailer's name: "DUNE: PART TWO | Official Trailer 3" is Dune: Part Two."""
    year = year_of(next(iter(YEAR.findall(name or "")), None))
    name = re.sub(r"[(\[][^)\]]*[)\]]", " ", name or "")
    for part in re.split(r"\s*[|]\s*|\s+[–—-]\s+", name):
        cleaned = " ".join(TRAILER_WORDS.sub(" ", part).split()).strip(" :-")
        if norm(cleaned):
            return cleaned, year
    return "", year


def caption_of(answer):
    """An oEmbed answer's title (YouTube's video name), or ""."""
    try:
        found = json.loads(answer or "")
    except ValueError:
        return ""
    title = found.get("title") if isinstance(found, dict) else ""
    return title if isinstance(title, str) else ""


# ----- the server's titles named in a text ---------------------------------------------------------------

def named(text, phrases, rows, year=None, hidden=()):
    """The server's title a text names, as a Hit, or None. rows: the index's copies as ServerIndex.catalog
    gives them (id, library, type, title, year, tmdb, added, is4k, group, ...). A phrase equal to a title
    names it, whatever its length; a title inside the text only when INSIDE_CHARS long, of INSIDE_WORDS
    words and capitalised there (Interstellar in "Acabo de ver Interstellar", never "un lugar tranquilo" in
    "busco un lugar tranquilo"). The longest name wins; then the text's year, then the newest."""
    wanted = set(phrases)
    padded = " " + text.lower() + " "
    best, members = None, {}
    for row in rows:
        item_id, library, kind, title, row_year, _, added, is4k, group = row[:9]
        if library in hidden or kind not in ("Movie", "Series"):
            continue
        name = norm(title)
        if not name:
            continue
        if name in wanted:
            strength = 2
        elif len(name) >= INSIDE_CHARS and len(name.split()) >= INSIDE_WORDS:
            at = padded.find(" " + name + " ")
            if at < 0 or not (text[at:at + 1].isupper() or text[at:at + 1].isdigit()):
                continue
            strength = 1
        else:
            continue
        members.setdefault(group, {})[item_id] = duplicates.Member(item_id, library, bool(is4k), added)
        score = (strength, len(name), bool(year) and row_year == year, row_year or 0)
        if best is None or score > best[0]:
            best = (score, group, kind, title, row_year)
    if best is None:
        return None
    _, group, kind, title, row_year = best
    return Hit(duplicates.best_first(members[group].values())[0].id, kind, title, row_year)


# ----- TMDb's answers --------------------------------------------------------------------------------

def pick(results, clue, year=None):
    """The title of TMDb's search results (tmdb.card's) a phrase names, or None."""
    wanted = clue.year or year
    ordered = sorted(results, key=lambda found: clue.kind is not None and found.get("kind") != clue.kind)
    exact = [found for found in ordered if clue.value in (norm(found.get("title")), norm(found.get("original")))]
    if not clue.strong:
        exact = [found for found in exact if (found.get("votes") or 0) >= MIN_VOTES]
    for group in (exact, ordered if clue.strong else []):
        if not group:
            continue
        if wanted:
            dated = [found for found in group if found.get("year") == wanted]
            if dated:
                return dated[0]
            if clue.year:  # the link's year is part of its name: no other will do
                continue
        return group[0]
    return None


# ----- the whole -----------------------------------------------------------------------------------

class Lookups(object):
    """What resolve() asks; each answers None or [] when it cannot say."""

    def server_tmdb(self, kind, tmdb_id):
        """The server's copy of a title TMDb knows (a Hit), by its TMDb id (else its IMDb id)."""
        return None

    def server_imdb(self, imdb_id):
        return None

    def server_named(self, text, phrases, year):
        """named() on the index."""
        return None

    def tmdb_title(self, kind, tmdb_id):
        """A title TMDb knows, as tmdb.card gives it."""
        return None

    def tmdb_imdb(self, imdb_id):
        return None

    def tmdb_search(self, phrase):
        """[tmdb.card] for a phrase, films and series."""
        return []

    def services(self, kind, tmdb_id):
        """The names of the user's services that have a title, theirs first."""
        return []

    def page(self, url):
        """A page's text (a known site's, HTTPS), or ""."""
        return ""

    def redirect(self, url):
        """Where a short link leads, or ""."""
        return ""


def server_answer(hit):
    return {"status": "server", "id": hit.id, "kind": hit.kind, "title": hit.title, "year": hit.year}


class _Search(object):
    def __init__(self, look):
        self.look, self.searches, self.titles = look, 0, []

    def note(self, found):
        if found and found.get("id") and all(found["id"] != title["id"] for title in self.titles):
            self.titles.append(found)

    def server(self, found):
        return self.look.server_tmdb(found.get("kind"), found.get("id")) if found else None

    def run(self, reading):
        for clue in reading.clues:
            if clue.how == "tmdb":
                hit = self.look.server_tmdb(clue.kind, clue.value)
                if hit:
                    return server_answer(hit)
                self.note(self.look.tmdb_title(clue.kind, clue.value))
            elif clue.how == "imdb":
                hit = self.look.server_imdb(clue.value)
                found = None if hit else self.look.tmdb_imdb(clue.value)
                hit = hit or self.server(found)
                if hit:
                    return server_answer(hit)
                self.note(found)
        phrases = [clue for clue in reading.clues if clue.how == "phrase"]
        hit = self.look.server_named(reading.text, [clue.value for clue in phrases], reading.year)
        if hit:
            return server_answer(hit)
        if self.titles:
            return None  # an id named it: no search for more
        for clue in phrases:
            if self.searches >= SEARCHES:
                break
            self.searches += 1
            found = pick(self.look.tmdb_search(clue.value) or [], clue, reading.year)
            if found:
                hit = self.server(found)
                if hit:
                    return server_answer(hit)
                self.note(found)
                return None
        return None


def expand(clue, look, ask_youtube=ASK_YOUTUBE):
    """A Reading of what a link's own page says, or None (asked only when the text named nothing)."""
    if clue.how == "short":
        target = look.redirect(clue.value)
        return read(target) if target and LINK.match(target) else None
    if clue.how == "netflix":
        name = page_title(look.page(NETFLIX_TITLE + clue.value))
        words = norm(name)
        return Reading([Clue("phrase", words, None, None, True)], _folded(name, False), None) if words else None
    if clue.how == "youtube" and ask_youtube:
        video = "https://www.youtube.com/watch?v=" + clue.value
        name, year = trailer_title(caption_of(look.page(YOUTUBE_OEMBED + urllib.parse.quote(video, safe=""))))
        words = norm(name)
        return Reading([Clue("phrase", words, None, year, True)], _folded(name, False), year) if words else None
    return None


def resolve(text, look, ask_youtube=ASK_YOUTUBE):
    """What a shared text names: {"status": "server", id, kind, title, year} (the server has it),
    {"status": "elsewhere", kind, tmdb, title, year, poster, service} (one of the user's services has it),
    {"status": "none", title, year} (neither) or {"status": "unknown"} (no title found)."""
    reading = read(text)
    search = _Search(look)
    answer = search.run(reading)
    if answer:
        return answer
    pending, pages = ([] if search.titles else list(reading.clues)), 0
    while pending and pages < PAGES:
        more = expand(pending.pop(0), look, ask_youtube)
        if more is None:
            continue
        pages += 1
        answer = search.run(more)
        if answer:
            return answer
        if search.titles:
            break
        pending = list(more.clues) + pending  # a short link's target may be a page to read in turn
    for found in search.titles:
        names = look.services(found["kind"], found["id"])
        if names:
            return {"status": "elsewhere", "kind": found["kind"], "tmdb": found["id"], "title": found.get("title") or "",
                    "year": found.get("year"), "poster": found.get("poster") or "", "service": names[0]}
    if search.titles:
        found = search.titles[0]
        return {"status": "none", "title": found.get("title") or "", "year": found.get("year")}
    return {"status": "unknown"}
