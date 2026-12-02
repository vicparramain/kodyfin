"""Buscar's AI row (mockups 113 and 114): one search, and Gemini when the query reads as a request.

Typing works as it always has: the library rows follow every key. When the query reads like a
request rather than a title ("algo de miedo cortito", "terror japonés", "tío que revive el mismo
día") and no key has come for SETTLE seconds, one request goes to Gemini (kodyfin.ai.ask), which
decides itself whether the text describes one specific title or a mood. Its answer is a row of
available titles with their reasons and, for a title it recognised, "Es esta: …" at the top
when it is available; one that is not goes unnamed but for the row of titles like it ("Parecidas a
«…»"): a title nobody can watch is never shown, nor said to be missing (the user's rule).

What goes to Google is only what passes three checks, so a title being typed never does:
- wants_ai(text): the query's own words. A single word never; a request cue is needed: words that
  open a request (algo, una peli, la serie de…), name a genre, mood or form (terror, comedia,
  anime, documental…), an era (de los 90, antigua…), tell a plot (revive, viaja, se enamora…)
  or relate (como, sobre, donde, con, para, que…, from three words on);
- known_title(text, names): a title of the server index that the query is, or begins;
- famous_title(results, text): a title TMDb knows well that the query is, or begins (TMDb already
  gets what is typed, for the Personas row: Buscar asks it once more, for titles).

AskPacer decides when: SETTLE seconds with no key at all (arrows count: on the remote, letters are
far apart), sooner for text that came whole (the mic, a phone). Answers are kept by plain query.

The candidates go with their cards (cards(): the runtime, seasons and episodes, the premise), and
each reason ties its title to the request with one of them (kodyfin.reasons.settle).

Then, for a recognised title: TMDb's search by the title Gemini gave (pick_result), its TMDb id in
the server index, else its IMDb id (TMDb's external ids), else its name and year (by_name), so a
copy under a Spanish title is found too. outcome() and headlines() say what the window shows.

Pure: no Kodi imports.
"""

import bisect
import re
from collections import namedtuple

from . import ai, jobs, present

# ----- what may go to Google -----------------------------------------------------------------

WORDS_FROM = 2  # a query of fewer words is a title being typed, or a name
RELATION_FROM = 3  # relation words alone count from this many words on

# Words a request opens with (plain: no accents nor case), each a whole word or phrase
OPENERS = (
    "algo", "alguna", "alguno", "algun", "algunas", "algunos", "otra", "otro", "otras", "otros",
    "quiero", "queremos", "quisiera", "busco", "buscamos", "dame", "danos", "ponme", "ponnos",
    "me apetece", "nos apetece", "apetece", "recomiendame", "recomiendanos", "recomienda", "sugiereme",
    "una peli", "una pelicula", "unas pelis", "unas peliculas", "un peliculon", "una serie", "unas series",
    "un documental", "unos documentales", "un anime", "un dorama", "una de", "unas de",
    "peli", "pelis", "pelicula", "peliculas", "serie", "series", "documental", "documentales", "docu", "docus",
    "la peli", "la pelicula", "la serie", "el documental", "esa peli", "esa pelicula", "esa serie",
    "aquella peli", "aquella pelicula", "aquella serie", "la de", "el de", "esa de", "esa en", "esa que",
    "esa donde", "aquella de", "aquella en", "aquella que",
)
# Genre, mood and form words, anywhere; "*" ends a word's start ("romantic*": romántica, románticos)
GENRES = (
    "terror", "miedo", "susto*", "escalofri*", "horror", "comedia*", "romantic*", "romance*", "accion",
    "thriller*", "suspense", "intriga", "misterio*", "drama", "dramas", "dramatic*", "anime", "animes",
    "documental*", "docu", "docus", "animacion", "animad*", "dibujos", "infantil*", "familiar*", "aventura*",
    "fantasia", "fantastic*", "ciencia ficcion", "sci fi", "scifi", "policiac*", "policial*", "crimen*",
    "criminal*", "mafia*", "gangster*", "belic*", "western*", "vaquer*", "musical*", "biografi*", "biopic*",
    "historic*", "deporte*", "deportiv*", "zombi*", "vampir*", "fantasma*", "monstruo*", "superheroe*",
    "espacial*", "extraterrestre*", "alien*", "robot*", "navidad*", "naviden*", "halloween", "risa*", "reir",
    "divertid*", "gracios*", "humor", "emotiv*", "triste*", "llorar", "conmovedor*", "tiern*", "relajante*",
    "ligerit*", "cortit*", "adolescente*", "juvenil*", "coreana*", "coreano*", "japones*", "nordic*",
    "britanic*", "asiatic*", "dorama*", "sitcom*", "telenovela*", "miniserie*", "true crime", "reality*",
    "monologo*", "distopi*", "apocalipt*", "postapocalipt*", "desastre*", "catastrofe*", "atraco*", "robos",
    "espias", "abogados", "medicos", "policias", "detective*", "brujas", "dinosaurios", "tiburones",
    "nominada*", "premiada*", "oscar*",
)
# An era
ERAS = (
    "de los 50", "de los 60", "de los 70", "de los 80", "de los 90", "de los 2000", "anos 50", "anos 60",
    "anos 70", "anos 80", "anos 90", "de los cincuenta", "de los sesenta", "de los setenta", "de los ochenta",
    "de los noventa", "sesenter*", "setenter*", "ochenter*", "noventer*", "antigu*", "clasic*", "reciente*",
    "estreno*", "de este ano", "del ano pasado", "de siempre", "de mi infancia", "de cuando",
)
# A request for titles like another
LIKE = ("parecid*", "similar*", "del estilo de", "al estilo de", "rollo")
# A plot told in its verbs (the third person, as a plot is told) and the phrases that tell one
PLOTS = (
    "en la que", "en el que", "en los que", "en las que", "en la cual", "en el cual", "va de", "van de",
    "trata de", "trata sobre", "revive", "reviven", "viaja", "viajan", "busca", "buscan", "enamora", "enamoran", "huye", "huyen",
    "investiga", "investigan", "lucha", "luchan", "roba", "roban", "mata", "matan", "salva", "salvan",
    "rescata", "rescatan", "persigue", "persiguen", "escapa", "escapan", "sobrevive", "sobreviven",
    "descubre", "descubren", "intenta", "intentan", "vuelve", "vuelven", "caza", "cazan", "sale", "salen",
    "aparece", "aparecen", "protagoniza", "protagonizada", "protagonista", "vive", "viven", "trabaja",
    "trabajan", "encuentra", "encuentran", "pierde", "pierden", "juega", "juegan", "canta", "cantan",
    "baila", "bailan", "despierta", "despiertan", "conoce", "conocen", "llega", "llegan", "convierte",
    "convierten", "transforma", "enfrenta", "enfrentan", "defiende", "protege", "secuestra", "secuestran",
    "atrapa", "atrapan", "repite", "repiten", "muere", "mueren", "resucita", "crece", "crecen", "ayuda",
    "ayudan", "entrena", "compite", "compiten", "cambia", "cambian", "recuerda", "olvida", "regresa",
    "regresan", "cruza", "suena", "suenan", "cuida", "adopta", "hereda", "engana", "miente", "estafa",
    "venga", "atraca", "atracan", "asalta", "dispara", "conduce", "corre", "vuela", "vuelan", "naufraga",
    "invade", "invaden", "ataca", "atacan", "destruye", "construye", "inventa", "cocina", "pelea", "pelean",
    "se muda", "se mudan", "se separa", "se separan", "desaparece", "desaparecen", "envejece", "ve", "ven",
    "habla de", "hablan de", "cuenta como", "cuenta la", "cuenta el", "una y otra vez", "el mismo dia",
)
# Words that relate a request to something ("como Arcane", "sobre el espacio", "con niños"): weak
# alone, as titles hold them too, so they count from RELATION_FROM words on
RELATIONS = ("como", "tipo", "sobre", "donde", "con", "para", "que", "cuando", "sin")

Cues = namedtuple("Cues", "opener strong relation")


def _pattern(words):
    """One regular expression for a tuple of words and phrases ("*" ends a word's start)."""
    parts = []
    for word in sorted(words, key=len, reverse=True):
        if word.endswith("*"):
            parts.append(re.escape(word[:-1]) + r"\w*")
        else:
            parts.append(re.escape(word))
    return r"(?:{})".format("|".join(parts))


_OPENER = re.compile(r"^{}\b".format(_pattern(OPENERS)))
_STRONG = re.compile(r"\b{}\b".format(_pattern(GENRES + ERAS + LIKE + PLOTS)))
_PLOT = re.compile(r"\b{}\b".format(_pattern(PLOTS)))
_RELATION = re.compile(r"\b{}\b".format(_pattern(RELATIONS)))


def cues(text):
    """What in a query (as typed) reads as a request: Cues(opener, strong, relation), each a count."""
    plain = ai.plain(text)
    return Cues(1 if _OPENER.search(plain) else 0, len(_STRONG.findall(plain)), len(_RELATION.findall(plain)))


def wants_ai(text):
    """Whether a query may go to Gemini, by its own words: two words or more, and a request's cue:
    a word that opens a request, a genre, mood or form, an era or a plot's verb anywhere, or from
    three words on a relation word. known_title and famous_title then keep the titles out."""
    words = ai.plain(text).split()
    if len(words) < WORDS_FROM:
        return False
    found = cues(text)
    return bool(found.opener or found.strong or (found.relation and len(words) >= RELATION_FROM))


# A description of one title opens so ("la peli de…", "esa en la que…") or tells a plot
DESCRIPTION_OPENERS = re.compile(r"^(?:la|el|esa|ese|aquella|aquel)\b")


def describes(text):
    """Whether a query reads as the description of one title rather than a mood: its words then say
    nothing of what titles are called ("la peli de los perros" is not after titles named Perros)."""
    plain = ai.plain(text)
    return bool(DESCRIPTION_OPENERS.search(plain) or _PLOT.search(plain))


def wish(pool, text):
    """The request read locally for its candidates (kodyfin.ai.Pool.wish), without the words that
    would bring titles named so when it describes one title."""
    found = pool.wish(text)
    return found._replace(words=(), minutes=None) if describes(text) else found


def cards(pool, keys, wish, api):
    """The candidates as Gemini is told of them (kodyfin.ai.Pool.entries), each with its card from the
    server (kodyfin.reasons.facts_of: the runtime, a series' seasons and episodes, the premise, the
    country; no people, the heavy part), so each reason can tie the title to the request with
    something of its own: "Hora y media de tensión en una casa encantada", not "Terror cortito para
    esta noche" (kodyfin.reasons.Check leaves out the request's words as a hook). The cards come in
    requests of 100 at once (0.3 s for 150 on the PC), kept for the window's other questions; a short
    wish has them already (Pool.short). Without an answer the candidates go as before."""
    from . import jellyfin
    try:
        pool.fetch(pool.shown(keys), api)
    except (jellyfin.JellyfinError, OSError, ValueError):
        pass  # the cards are a refinement
    return pool.entries(keys, wish)


def title_names(names):
    """The server index's titles as known_title() reads them: their plain names, sorted, and what
    follows a colon too ("Millennium 1: Los hombres que…" is typed from "los hombres")."""
    found = set()
    for name in names:
        found.update(title_parts(name))
    return sorted(found)


def title_parts(name):
    """A title's plain name and what follows each colon in it, as title_names() lists them."""
    return [plain for plain in (ai.plain(part) for part in [name or ""] + (name or "").split(":")[1:]) if plain]


def known_title(text, names):
    """Whether the query is a title of the server index, or the start of one (being typed):
    names is title_names()'s list."""
    plain = ai.plain(text)
    if not plain:
        return False
    place = bisect.bisect_left(names, plain)
    return place < len(names) and names[place].startswith(plain)


FAMOUS_EXACT = 20  # TMDb votes a title needs to keep the query local when the query is all of it
FAMOUS_START = 100  # and when the query is its start


def famous_title(results, text):
    """Whether the query is a title TMDb knows well, or the start of one: results is
    tmdb.Client.search_multi's. A title nobody votes for (a request's words can be one) does not count."""
    plain = ai.plain(text)
    for result in results or ():
        if result.get("kind") not in ("Movie", "Series"):
            continue
        votes = result.get("votes") or 0
        for full in (result.get("title"), result.get("original")):
            # "Millennium 1: Los hombres que no amaban a las mujeres" is typed by what follows its colon too
            for name in [ai.plain(part) for part in [full or ""] + (full or "").split(":")[1:]]:
                if not name:
                    continue
                if name == plain and votes >= FAMOUS_EXACT:
                    return True
                if name.startswith(plain) and votes >= FAMOUS_START:
                    return True
    return False


def strong_match(text, names):
    """Whether the library's results match the query strongly: a title or a person whose name is
    the query, or begins with it. names: the names of the rows' titles and people."""
    plain = ai.plain(text)
    return bool(plain) and any(ai.plain(name).startswith(plain) for name in names)


# ----- when a request goes out ----------------------------------------------------------------

SETTLE = 1.5  # s with no key at all before a typed query is asked
SPOKEN = 0.2  # s after the mic's text: it comes whole
PHONE = 0.6  # s after a phone's text: Kore sends it whole, Yatse as it is typed


class AskPacer(object):
    """When the query on show may be asked: once it has settled, that is no key at all (arrows and OK
    count) for its wait. typed(text, now, wait) for every change of the query, key(now) for every
    key; due(now) gives the text once, when it is time."""

    def __init__(self):
        self.text, self.since, self.wait, self.last_key, self.sent = "", 0.0, SETTLE, 0.0, True

    def typed(self, text, now, wait=SETTLE):
        self.text, self.since, self.wait, self.sent = text, now, wait, not text

    def key(self, now):
        self.last_key = now

    def due(self, now):
        if self.sent or now - max(self.since, self.last_key) < self.wait - 1e-6:
            return None
        self.sent = True
        return self.text

    def reset(self):
        self.text, self.sent = "", True


class Cache(object):
    """Answers by plain query, the newest kept: the same request typed again shows at once."""

    def __init__(self, keep=40):
        self.keep, self._answers = keep, {}

    def get(self, text):
        return self._answers.get(ai.plain(text))

    def put(self, text, answer):
        plain = ai.plain(text)
        self._answers.pop(plain, None)
        self._answers[plain] = answer
        while len(self._answers) > self.keep:
            self._answers.pop(next(iter(self._answers)))


# ----- the title Gemini recognised -------------------------------------------------------------

# A title recognised: Gemini's guess (ai.Guess), the title key of the server index when it is
# available, the name and year to say (TMDb's Spanish title, else Gemini's), whether TMDb knows it,
# and its TMDb id (None without one), for the titles TMDb recommends with it
Match = namedtuple("Match", "guess key name year known tmdb", defaults=(None,))


def pick_result(results, guess):
    """The TMDb result that is the guess (tmdb.Client.search_titles' answer), or None: its name (or
    original name) and year a year apart at most, else the first of that year, else, with no
    year to go by, the first."""
    names = {ai.plain(guess.title), ai.plain(guess.original)} - {""}
    near = [result for result in results or ()
            if guess.year is None or (result.get("year") and abs(result["year"] - guess.year) <= 1)]
    for result in near:
        if ai.plain(result.get("title")) in names or ai.plain(result.get("original")) in names:
            return result
    return near[0] if near else None


def find_on_tmdb(client, guess):
    """The guess on TMDb (a result of tmdb.Client.search_titles), by its original title, then by
    its Spanish one; None when neither finds it."""
    tried = set()
    for query in (guess.original, guess.title):
        if not query or ai.plain(query) in tried:
            continue
        tried.add(ai.plain(query))
        found = pick_result(client.search_titles(guess.kind, query), guess)
        if found:
            return found
    return None


def by_name(catalog, guess, extra=()):
    """The title key of a visible title of the catalog named as the guess (or as extra names, such as
    TMDb's), of its kind and a year apart at most; None when there is none."""
    names = {ai.plain(name) for name in (guess.title, guess.original) + tuple(extra)} - {""}
    find = getattr(catalog, "find_by_name", None)
    if find is not None:  # Buscar's prepared pool reads its columns (kodyfin.searchpool)
        return find(names, guess.kind, guess.year)
    for key, title in catalog.titles.items():
        if not title.visible or title.kind != guess.kind:
            continue
        name = ai.plain(present.clean_title(title.name, title.year)[0])
        if name in names and (guess.year is None or not title.year or abs(title.year - guess.year) <= 1):
            return key
    return None


def _visible(catalog, key):
    return key if key and key in catalog.titles and catalog.titles[key].visible else None


def resolve_one(guess, catalog, imdb_keys=None, client=None):
    """A guess as a Match: on TMDb (when there is a client), then in the server index by TMDb id,
    else by IMDb id (imdb_keys: {(kind, IMDb id): title key}), else by name and year."""
    imdb_keys = imdb_keys or {}
    found = find_on_tmdb(client, guess) if client is not None else None
    if found:
        key = _visible(catalog, catalog.by_tmdb.get((guess.kind, str(found["id"]))))
        if not key and imdb_keys:
            imdb = client.imdb_id(guess.kind, found["id"])
            key = _visible(catalog, imdb_keys.get((guess.kind, imdb))) if imdb else None
        key = key or by_name(catalog, guess, (found.get("title"), found.get("original")))
        return Match(guess, key, found.get("title") or guess.title, found.get("year") or guess.year, True,
                     str(found["id"]))
    return Match(guess, by_name(catalog, guess), guess.title, guess.year, client is None)


def resolve(guesses, catalog, imdb_keys=None, make_client=None):
    """Every guess as a Match, at once (a TMDb client each: make_client() or None without a key).
    A guess TMDb was asked about and does not know is left out: Gemini may have made it up."""
    def one(guess):
        client = make_client() if make_client else None
        try:
            return resolve_one(guess, catalog, imdb_keys, client)
        finally:
            if client is not None:
                client.close()

    matches = jobs.each(one, guesses, at_once=len(guesses) or 1)
    return [match for match in matches if match.known or match.key]


# ----- what a request leaves out, and the series under way -------------------------------------

def tmdb_keys(catalog, refs):
    """The title keys of the catalog's titles a TMDb key names ("Movie:603", as Trakt's titles and the
    dismissed list name them). catalog.by_tmdb: {(kind, TMDb id): key}."""
    by_tmdb = catalog.by_tmdb
    found = set()
    for ref in refs or ():
        kind, _, tmdb_id = str(ref).partition(":")
        key = by_tmdb.get((kind, tmdb_id))
        if key:
            found.add(key)
    return found


def under_way(items, group_of):
    """The title keys of the series under way and the films begun, from Seguir viendo's kept cards (the
    plugin's pages/continue.json: an episode names its series), in the row's order, each once. group_of:
    {item id: title key} (the pool's catalog)."""
    keys = []
    for item in items or ():
        item_id = item.get("SeriesId") if item.get("Type") == "Episode" else item.get("Id")
        key = group_of.get(item_id) if item_id else None
        if key and key not in keys:
            keys.append(key)
    return keys


def left_out(catalog, aside=(), begun=(), shown=()):
    """The title keys a request's candidates leave out besides what the pool does (begun and disliked as the
    daily pass knew): the server's titles the Trakt account watched or the dismissed list holds (aside: their
    TMDb keys, "Movie:603", as onservices.Services.put_aside gives them), those under way (begun), and for Más
    ideas those the row showed."""
    return tmdb_keys(catalog, aside) | set(begun) | set(shown)


ALIKE = 10  # titles like the one recognised, at most: TMDb's recommendations for it, then Gemini's


def alike_keys(catalog, recommended, skip=(), count=ALIKE):
    """The title keys of TMDb's recommendations for a title ([(kind, TMDb id)], tmdb.Client's) that a
    library kodyfin shows holds, in TMDb's order, each once, those in skip left out."""
    keys, skip = [], set(skip)
    for kind, tmdb_id in recommended or ():
        key = _visible(catalog, catalog.by_tmdb.get((kind, str(tmdb_id))))
        if key and key not in skip and key not in keys:
            keys.append(key)
        if len(keys) >= count:
            break
    return keys


# ----- what the window shows -------------------------------------------------------------------

MOOD, FOUND, MISSING, UNSURE = "mood", "found", "missing", "unsure"

# kind: MOOD (no title recognised), FOUND (sure, and available: its card at the top), MISSING (sure,
# not available: only the row of titles like it) or UNSURE (several, or not sure: the available ones
# as cards); found: the title keys of the matches available, in Gemini's order; missing: the matches
# not available, which the window never names
Outcome = namedtuple("Outcome", "kind matches found missing")


def outcome(matches, sure):
    """What a reply comes to, from its matches (resolve()) and whether Gemini was sure."""
    if not matches:
        return Outcome(MOOD, [], [], [])
    found, seen = [], set()
    for match in matches:
        if match.key and match.key not in seen:
            seen.add(match.key)
            found.append(match.key)
    missing = [match for match in matches if not match.key]
    if sure or len(matches) == 1:
        lead = matches[0]
        return Outcome(FOUND if lead.key else MISSING, matches[:1], [lead.key] if lead.key else [],
                       [] if lead.key else [lead])
    return Outcome(UNSURE, matches, found, missing)


class Texts(object):
    """The AI row's words. English here; the window fills them from strings.po."""
    for_request = "For “{request}”"
    found = "It's this one: {title}"
    alike = "Like “{title}”"
    which = "Is it one of these?"
    which_one = "Is it this one?"
    year = " ({year})"


Headlines = namedtuple("Headlines", "top row")


def plain_fit(place, template, **values):
    """headlines()' fit when nothing needs fitting: the template filled in."""
    return template.format(**values)


def headlines(result, request, texts, found_names=None, fit=plain_fit):
    """The words of an answer: top (the title of the row of what was recognised, "" for none) and row
    (the AI row's title). What is not available is never named: a title recognised that the server
    lacks leaves only "Parecidas a «…»", and of several it may be only the available ones show.
    result: an Outcome; found_names: {title key: (name, year)} as the server has them, for "Es esta";
    fit(place, template, **values): the text of a template at its place ("top" or "row"), which the
    window fits."""
    found_names = found_names or {}
    for_request = fit("row", texts.for_request, request=request)
    if result.kind == MOOD:
        return Headlines("", for_request)
    lead = result.matches[0]
    if result.kind == FOUND:
        name, year = found_names.get(lead.key) or (lead.name, lead.year)
        return Headlines(fit("top", texts.found, title=name + (texts.year.format(year=year) if year else "")),
                         fit("row", texts.alike, title=name))
    if result.found:
        return Headlines(texts.which if len(result.found) > 1 else texts.which_one, for_request)
    return Headlines("", fit("row", texts.alike, title=lead.name))


def fit_to(width, font, size, template, **values):
    """template.format(**values) in one line of width px: its free text (request, title or titles)
    loses its end to an ellipsis until it fits; the rest (a year) stays."""
    name = next((key for key in ("request", "title", "titles") if key in values), None)
    if name is None:
        return template.format(**values)
    return fitted(lambda shown: template.format(**dict(values, **{name: shown})), values[name], font, size, width)


def fitted(make, value, font, size, width):
    """make(value) in one line of width px (a row's title, the line over the rows): value loses its end
    to an ellipsis until it fits, the words around it kept ("Para «la peli en la que un tío…»")."""
    from . import fit, metrics

    def fits(text):
        return metrics.text_width(text, font, size) * fit.KODI_WIDER <= width
    text = make(value)
    if fits(text):
        return text
    value = value.rstrip()
    while value:
        value = value[:-1].rstrip(" ,;:.")
        text = make(value + fit.ELLIPSIS)
        if fits(text):
            return text
    return make(fit.ELLIPSIS)
