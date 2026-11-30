"""Filas temáticas: Inicio's themed rows, Netflix's micro-genres, named by Gemini once a day (spec:
AI picks with Gemini).

In the daily request (kodyfin.ai.daily), beside Elegidas para ti and the carousel's reasons, Gemini
proposes 2 or 3 themes for the household, each a short Spanish name ("Thrillers que no te dejan
respirar", "Para una noche de lluvia") and 10 to 15 titles. It chooses only among the candidates
sent: Elegidas para ti's and POOL more of the daily scoring's best (kodyfin.discovery: never begun,
never rated No me gusta, in a library the recommendation rows take, so no children's library, and
none that another row of Inicio shows today). Nothing more is sent than the pass sends already
(title, year, genres and type, as local numbers), but the names of the last days' themes, so
today's are new.

What the model forgets is checked here, as kodyfin.ai checks the reasons:
- a name loses its quotes and full stop, speaks in the singular (kodyfin.reasons.singular: "para
  vuestras tardes" says "para tus tardes"), and goes when it is too short or too long, holds a banned
  word (kodyfin.ai.BANNED) or praise ("obra maestra", "imprescindible"), names a title the
  household watched, says no more than a genre or a kind, or says how many episodes; a name said
  in the last days, or twice today, goes too;
- a number outside the list, a title of Elegidas para ti, of an earlier theme or twice in one goes;
- a name that says what its titles are (series, films, anime, a genre, a decade, classic or recent)
  keeps only the titles the data sent says so of; one that says they are short keeps, as the
  plugin lists it, only those that run short (listed: the runtimes come with the posters);
- a theme left with fewer than LEAST titles goes, and MOST are kept at most.

Among the candidates, after the server's, may come titles of the user's services (kodyfin.outside, by
kodyfin.ai.outside_entry: only their title, year, type, genres and TMDb rating are sent). A theme keeps
their cards ("cards", by their ids, "Movie:603"), and the plugin lists them after the server's titles, a
third of the row at most (kodyfin.outside.share); a theme that says its titles are short takes none, as
the plugin checks only the server's runtimes.

While today's answer is missing (asked later, or failed), the last good set stays (carry): its
titles less those today's rows show or the household began or disliked since, for KEEP days at
most. No key or the switch off folds the rows away at once (kodyfin.ai.settle).

Pure: no Kodi imports. kodyfin.ai calls in at each step of the daily pass; the plugin lists a row
with shown() and listed().
"""

import datetime
import re
from collections import namedtuple

from . import ai

COUNT = 3  # themed rows at most: Inicio has three places for them (tools/skin_assets.py)
FEWEST = 2  # Gemini is asked for 2 or 3
LEAST, MOST = 10, 15  # titles a themed row holds
ASKED = 12  # titles asked for at least, so the checks may drop a few
POOL = 140  # candidates sent for the themes beyond Elegidas para ti's
PER_GENRE = 30  # at most this many of them led by one genre
SHORTEST, LONGEST = 8, 48  # characters of a name (the prompt asks for 15 to 40)
KEEP = datetime.timedelta(days=3)  # a last good set stays this long while the requests fail
MEMORY = 9  # names of the last days the model is told not to say again

# What a name may say its titles are, in its own words (plain: no case or accents; a word ending in
# "*" matches as a start), and the genres one of which each title must then have. Series' genres
# merge fantasy into Ciencia ficción (TMDb's "Sci-Fi & Fantasy"), and a thriller may be filed under
# crime or mystery, so some claims take a neighbour.
GENRE_CLAIMS = (
    (("comedia*",), ("Comedia",)),
    (("thriller*", "suspense"), ("Suspense", "Crimen", "Misterio")),
    (("misterio*", "intriga*"), ("Misterio", "Suspense", "Crimen")),
    (("crimen*", "criminal*", "policiac*", "policial*", "mafia*", "gangster*"), ("Crimen",)),
    (("terror", "horror"), ("Terror",)),
    (("romantic*", "romance*"), ("Romance",)),
    (("accion",), ("Acción",)),
    (("aventura*",), ("Aventura",)),
    (("ciencia ficcion", "sci fi", "scifi"), ("Ciencia ficción",)),
    (("fantasia*", "fantastic*"), ("Fantasía", "Ciencia ficción")),
    (("drama*", "dramatic*"), ("Drama",)),
    (("documental*",), ("Documental",)),
    (("anime", "animacion", "animad*", "dibujos"), ("Animación",)),
    (("belic*", "guerra*"), ("Bélica", "Historia")),
    (("historic*", "de epoca"), ("Historia", "Bélica")),
    (("musical*",), ("Música",)),
    (("western*", "del oeste", "vaquer*"), ("Western",)),
)
SERIES_WORDS = ("serie", "series", "miniserie*")
MOVIE_WORDS = ("peli", "pelis", "pelicula*", "film*", "largometraje*")
# Short, as Buscar's "corta" means it (kodyfin.ai.SHORT_FILM, SHORT_EPISODE): checked as the row lists
SHORT_WORDS = ("corta", "cortas", "corto", "cortos", "cortit*", "breve", "breves")
# How many episodes or how long, which nothing sent or listed tells: such a name goes
COUNT_WORDS = ("pocos capitulos", "pocos episodios", "una temporada", "una sola temporada", "de una sentada",
               "en una tarde", "largas", "largos", "minutos")
OLD_WORDS = ("clasic*",)
NEW_WORDS = ("reciente*", "estreno*")
OLD_AGE, NEW_AGE = 25, 3  # years: a classic is older, a recent one younger
DECADES = {"cincuenta": 1950, "sesenta": 1960, "setenta": 1970, "ochenta": 1980, "noventa": 1990}
ERAS = {"sesenter": 1960, "setenter": 1970, "ochenter": 1980, "noventer": 1990}
PRAISE = re.compile(r"\b(obras? maestras?|joyas?|imprescindibles?|lo mejor|los mejores|las mejores|top)\b")
# Words that say nothing of the titles' own: a name of these and claims alone says only a genre or a kind
FILLER = {"de", "del", "la", "las", "el", "los", "lo", "y", "e", "o", "u", "con", "en", "un", "una", "unos", "unas",
          "a", "al", "mas", "muy", "otras", "otros", "todo", "toda", "todos", "todas", "buen", "buena", "buenas",
          "buenos", "gran", "grandes", "anos", "ano", "decada"}

# kinds: ("Movie",), ("Series",) or both; genres: [(genres, one of which each title has)]; years:
# (from, to) or None; short: the titles must run short (checked as the row lists)
Claim = namedtuple("Claim", "kinds genres years short")


def _has(text, words):
    for word in words:
        if word.endswith("*"):
            if re.search(r"\b" + re.escape(word[:-1]), text):
                return True
        elif re.search(r"\b" + re.escape(word) + r"\b", text):
            return True
    return False


def _matched(text, words):
    """The words of text that words match (as _has), for what a name says beyond its claims."""
    found = set()
    for word in words:
        pattern = r"\b" + re.escape(word[:-1]) + r"\w*" if word.endswith("*") else r"\b" + re.escape(word) + r"\b"
        found.update(match.group(0) for match in re.finditer(pattern, text))
    return found


ANIME = "Animación"
# Genres a name lists with a conjunction ("Misterio y suspense", "Acción o aventura") are a choice:
# each title has one of them; otherwise ("Comedias románticas") each has them all
LISTED = re.compile(r"\b(y|e|o|u)\b|,")


def claims(name, today):
    """What a theme's name says its titles are (a Claim), or None when it says what nothing sent can
    show (how many episodes, how long but short). today: a date, for classic and recent. Anime is
    always claimed whole; other genres listed with a conjunction are a choice (LISTED)."""
    text = ai.plain(name)
    if _has(text, COUNT_WORDS):
        return None
    series, movies = _has(text, SERIES_WORDS), _has(text, MOVIE_WORDS)
    kinds = ("Series",) if series and not movies else ("Movie",) if movies and not series else ("Movie", "Series")
    genres = [allowed for words, allowed in GENRE_CLAIMS if _has(text, words)]
    anime = [allowed for allowed in genres if allowed == (ANIME,)]
    others = [allowed for allowed in genres if allowed != (ANIME,)]
    if len(others) > 1 and LISTED.search(text):
        others = [tuple(sorted({genre for allowed in others for genre in allowed}))]
    genres = anime + others
    years = None
    decade = re.search(r"\b(?:los|anos|decada de los)\s+(?:anos\s+)?(50|60|70|80|90|cincuenta|sesenta|setenta|"
                       r"ochenta|noventa)\b", text)
    era = re.search(r"\b(sesenter|setenter|ochenter|noventer)\w*", text)
    if decade:
        start = DECADES.get(decade.group(1)) or 1900 + int(decade.group(1))
        years = (start, start + 9)
    elif era:
        start = ERAS[era.group(1)]
        years = (start, start + 9)
    elif _has(text, OLD_WORDS):
        years = (1900, today.year - OLD_AGE)
    elif _has(text, NEW_WORDS):
        years = (today.year - NEW_AGE, today.year + 1)
    return Claim(kinds, genres, years, _has(text, SHORT_WORDS))


def fits(entry, claim):
    """Whether a title, as the data sent says it (its kind, first genres and year), is what the name
    claims."""
    if entry.get("kind") not in claim.kinds:
        return False
    genres = set(entry.get("genres") or ())
    if any(not genres & set(allowed) for allowed in claim.genres):
        return False
    if claim.years:
        year = entry.get("year")
        if not year or not claim.years[0] <= year <= claim.years[1]:
            return False
    return True


def says_more(name):
    """Whether a name says more than a genre, a kind or a decade ("Series de drama" does not)."""
    text = ai.plain(name)
    claimed = set()
    for words, _ in GENRE_CLAIMS:
        claimed |= _matched(text, words)
    for words in (SERIES_WORDS, MOVIE_WORDS, SHORT_WORDS, OLD_WORDS, NEW_WORDS):
        claimed |= _matched(text, words)
    claimed |= set(DECADES) | {word for word in text.split() if word.isdigit()}
    claimed |= {word for word in text.split() if any(word.startswith(era) for era in ERAS)}
    rest = [word for phrase in claimed for word in phrase.split()]
    return any(word not in FILLER and word not in rest for word in text.split())


def watched_names(history):
    """The plain names of the history's titles a theme's name may not hold: those of two words or
    more, or one long word, so a common word that happens to be a title ("Lluvia") does not count."""
    names = []
    for entry in history or ():
        name = ai.plain(entry.get("title"))
        if len(name) >= 8 or (" " in name and len(name) >= 4):
            names.append(name)
    return names


def clean_name(text, watched=()):
    """A theme's name as it may show: one line, no quotes around it nor a full stop after it, its first
    letter in capitals, in the singular (kodyfin.reasons.singular); "" when it is too short or too long,
    has a banned word or praise, names a title the household watched (watched: watched_names) or says
    no more than a genre or a kind."""
    from . import reasons
    # No brackets: Kodi reads [B] and the like in a label as formatting
    text = re.sub(r"\[/?[A-Za-z]+[^\]]*\]", " ", str(text or ""))
    text = " ".join(text.replace("[", " ").replace("]", " ").split()).strip(" \"'«»“”")
    while text.endswith(".") and not text.endswith("..."):
        text = text[:-1].rstrip()
    text = reasons.singular(text)
    if not SHORTEST <= len(text) <= LONGEST or ai.BANNED.search(text):
        return ""
    plain = ai.plain(text)
    if PRAISE.search(plain) or not says_more(text):
        return ""
    if any(re.search(r"\b" + re.escape(name) + r"\b", plain) for name in watched):
        return ""
    return text[:1].upper() + text[1:]


def _number(value):
    if isinstance(value, float) and value.is_integer():
        value = int(value)
    return value if isinstance(value, int) and not isinstance(value, bool) else None


def offered(data):
    """The titles the themes choose among, as numbered in the prompt: Elegidas para ti's candidates
    (1..N), then the themes' own (N+1..)."""
    return list(data.get("candidates") or []) + list(data.get("more") or [])


def key_of(entry):
    """A title's key (kodyfin.discovery's, the same for all its copies), else its copy's id."""
    return entry.get("key") or entry.get("id")


def wanted(data):
    """Whether the daily request asks for themes: enough titles for two rows."""
    return len(offered(data)) >= FEWEST * LEAST


def _day(value):
    try:
        return datetime.date(*(int(part) for part in str(value)[:10].split("-")))
    except (TypeError, ValueError):
        return None


def read(raw, data, chosen_ids=()):
    """Today's themes from the model's answer (raw: [{"nombre", "titulos": [numbers]}]) on the daily
    input (data): [{"name", "ids", "keys", "4k", and "short" when the name says so}], at most COUNT,
    each of LEAST to MOST titles in the model's order. chosen_ids: Elegidas para ti's, which no theme
    repeats."""
    titles = offered(data)
    keys = {entry["id"]: key_of(entry) for entry in titles}
    taken = {keys[item_id] for item_id in chosen_ids if item_id in keys}
    watched = watched_names(data.get("history"))
    said = {ai.plain(name) for name in data.get("avoid") or ()}
    uhd = set(data.get("4k") or ())
    today = _day(data.get("day")) or datetime.date.today()
    kept = []
    for theme in raw or ():
        if len(kept) >= COUNT:
            break
        if not isinstance(theme, dict):
            continue
        name = clean_name(theme.get("nombre"), watched)
        claim = claims(name, today) if name else None
        if not claim or ai.plain(name) in said:
            continue
        entries, keys_in = [], set()
        for value in theme.get("titulos") or ():
            number = _number(value)
            if number is None or not 1 <= number <= len(titles):
                continue
            entry = titles[number - 1]
            if key_of(entry) in taken or key_of(entry) in keys_in or not fits(entry, claim):
                continue
            if claim.short and entry.get("card"):  # a title of the user's services: no runtime the plugin checks
                continue
            entries.append(entry)
            keys_in.add(key_of(entry))
            if len(entries) >= MOST:
                break
        if len(entries) < LEAST:
            continue
        taken |= keys_in
        said.add(ai.plain(name))
        made = {"name": name, "ids": [entry["id"] for entry in entries], "keys": [key_of(entry) for entry in entries],
                "4k": [entry["id"] for entry in entries if entry["id"] in uhd]}
        if claim.short:
            made["short"] = True
        cards = {entry["id"]: entry["card"] for entry in entries if entry.get("card")}
        if cards:  # titles of the user's services: what their cards show (kodyfin.outside)
            made["cards"] = cards
        kept.append(made)
    return kept


def without(themes, keys=(), copies=()):
    """themes less the titles of keys (title keys) and copies (ids); a theme left with fewer than
    LEAST goes when keys are given (a new day's or answer's), stays when only copies are (No me gusta
    takes one title out of a row on show)."""
    keys, copies = set(keys), set(copies)
    kept = []
    for theme in themes or ():
        pairs = [(item_id, key) for item_id, key in zip(theme.get("ids") or (), theme.get("keys") or ())
                 if key not in keys and item_id not in copies]
        if not pairs or (keys and len(pairs) < LEAST):
            continue
        ids = [item_id for item_id, _ in pairs]
        kept.append(dict(theme, ids=ids, keys=[key for _, key in pairs],
                         **{"4k": [item_id for item_id in theme.get("4k") or () if item_id in ids]}))
    return kept


def carry(previous, data):
    """(themes, day made) for a new day's record (data: its input) from the record before it: the
    last good set until today's answer comes, should it fail, less what today's rows show (data's
    "elsewhere") or the household began or disliked since. None once KEEP days old."""
    if not previous or not previous.get("themes"):
        return [], ""
    made, today = _day(previous.get("themes_day")), _day(data.get("day"))
    if not made or not today or today - made > KEEP:
        return [], ""
    gone = set(data.get("elsewhere") or ()) | set(data.get("started") or ()) | set(data.get("disliked") or ())
    kept = without(previous.get("themes"), gone)
    return (kept, previous["themes_day"]) if kept else ([], "")


def remembered(names, before=()):
    """The names the model is told not to say again: today's first, then the last days', MEMORY at most."""
    kept = []
    for name in list(names) + list(before or ()):
        if name and ai.plain(name) not in {ai.plain(other) for other in kept}:
            kept.append(name)
    return kept[:MEMORY]


def pool(catalog, profile, scored, first, count=POOL):
    """The keys sent for the themes beyond Elegidas para ti's candidates (first): the next best of the
    daily scoring (scored: [(score, key)], the best first), at most PER_GENRE led by one genre and a
    share of series when there are, so two or three themes can each find their own."""
    chosen = set(first)
    return ai.varied(catalog, profile, [(score, key) for score, key in scored if key not in chosen], count,
                     per_genre=PER_GENRE)


# ----- the prompt ------------------------------------------------------------------------------

TASK = """- «Filas temáticas»: {fewest} o {count} temas para quien ve la tele, como las filas temáticas de Netflix, que sigan lo que ha visto y valorado. Para cada tema, un nombre y de {asked} a {most} títulos del 1 al {last}, el que mejor encaje primero; ninguno de «Elegidas para ti» y ninguno en dos temas.
  El nombre, en español de España, de tú si le habla, y de 15 a 40 caracteres: evocador pero honesto, que diga un plan, un tono o un momento y no solo un género, del estilo de «Thrillers que no te dejan respirar», «Para una noche de lluvia» o «Comedias para desconectar», sin copiarlos.
  Todo lo que diga el nombre tiene que ser cierto para cada uno de sus títulos según los datos que te damos: si dice series, películas, anime, un género, una década, clásicas o recientes, que lo sean todos. Lo comprobamos: un título que no encaje se quita, y un tema que se quede con menos de {least} se descarta. Si sus títulos no comparten un género, que el nombre hable de lo que sí compartan.
  Si dice que son cortas, que lo sean: películas de hasta 100 minutos o series de capítulos de hasta media hora. No digas cuántos capítulos o temporadas tienen.
  En el nombre, ni títulos ni personas ni premios, y nada de «obra maestra», «joya», «imprescindible» ni «lo mejor».
  Si ha visto anime, uno de los temas puede ser de anime."""
AVOID = "  Nombres de días anteriores, que no debes repetir: {names}."


def task(data):
    """The themes' part of the daily request's tasks."""
    text = TASK.format(fewest=FEWEST, count=COUNT, asked=ASKED, most=MOST, least=LEAST, last=len(offered(data)))
    avoid = [name for name in data.get("avoid") or () if name]
    if avoid:
        text += "\n" + AVOID.format(names=", ".join("«{}»".format(name) for name in avoid))
    return text


def schema(last):
    """The answer's "temas": [{"nombre": text, "titulos": [1..last]}], COUNT at most."""
    return {"type": "array", "maxItems": COUNT,
            "items": {"type": "object",
                      "properties": {"nombre": {"type": "string"},
                                     "titulos": {"type": "array", "maxItems": MOST,
                                                 "items": {"type": "integer", "minimum": 1, "maximum": max(1, last)}}},
                      "required": ["nombre", "titulos"]}}


# ----- on Inicio (the plugin) ---------------------------------------------------------------

def shown(record):
    """The themed rows on show: [{"name", "ids", "4k", "short"?}] of ai.json (kodyfin.ai): today's, or
    the last good set's while today's answer is missing; none without a key or with the switch off. A
    name given in the plural before 30 November 2026 reads in the singular (kodyfin.reasons.singular)."""
    from . import reasons
    if not record or record.get("state") in (ai.OFF, ai.NO_KEY):
        return []
    return [dict(theme, name=reasons.singular(theme["name"])) for theme in record.get("themes") or []
            if theme.get("name") and theme.get("ids")]


def runs_short(item):
    """Whether a server item runs short, as Buscar's "corta" means it: a film of up to ai.SHORT_FILM
    minutes, a series of episodes up to ai.SHORT_EPISODE (its RunTimeTicks)."""
    ticks = item.get("RunTimeTicks") or 0
    if not ticks:
        return False
    limit = ai.SHORT_EPISODE if item.get("Type") == "Series" else ai.SHORT_FILM
    return ticks / 600000000.0 <= limit


def listed(theme, items):
    """A themed row's items as it lists them (the server's, in the theme's order): one whose name says
    its titles are short keeps those that run short, and none when fewer than LEAST do."""
    if not theme.get("short"):
        return list(items)
    kept = [item for item in items if runs_short(item)]
    return kept if len(kept) >= LEAST else []
