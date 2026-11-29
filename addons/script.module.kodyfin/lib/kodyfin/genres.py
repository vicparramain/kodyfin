"""One name per genre, in Spanish, for the meta line under the hero and the genre tiles.

The server has TMDb's genre names, and TMDb leaves several series genres in English even in
Spanish ("Sci-Fi & Fantasy", "Action & Adventure") and names some film and series genres
differently ("Thriller", "Suspense"). Names not listed here stay as they are.
"""

import re
import unicodedata

# The name a genre goes by -> the other names the server has for it
ALIASES = {
    "Acción": ("Action", "Action & Adventure", "Acción y aventura", "Martial Arts"),
    "Animación": ("Animation", "Anime"),
    "Aventura": ("Adventure", "Aventuras"),
    "Bélica": ("War", "War & Politics", "Bélica y política", "Guerra"),
    "Ciencia ficción": ("Science Fiction", "Sci-Fi", "Sci-Fi & Fantasy", "Ciencia ficción y fantasía"),
    "Comedia": ("Comedy",),
    "Concurso": ("Game Show", "Concurso de televisión"),
    "Crimen": ("Crime",),
    "Documental": ("Documentary",),
    "Entrevistas": ("Talk",),
    "Familia": ("Family", "Familiar", "Kids", "Infantil"),
    "Fantasía": ("Fantasy",),
    "Historia": ("History", "Histórica"),
    "Misterio": ("Mystery",),
    "Música": ("Music", "Musical"),
    "Noticias": ("News",),
    "Película de TV": ("TV Movie",),
    "Reality": ("Reality TV", "Telerrealidad"),
    "Romance": ("Romántica", "Romantic"),
    "Suspense": ("Thriller", "Suspenso"),
    "Telenovela": ("Soap",),
    "Terror": ("Horror",),
}


def _key(text):
    """'Sci-Fi & Fantasy' -> 'sci fi fantasy': no case, accents or punctuation."""
    plain = "".join(ch for ch in unicodedata.normalize("NFKD", text or "") if not unicodedata.combining(ch))
    return " ".join(re.sub(r"[\W_]+", " ", plain.casefold()).split())


_CANONICAL = {_key(alias): name for name, aliases in ALIASES.items() for alias in aliases + (name,)}


def name(raw):
    """The name a genre goes by: 'Action & Adventure' -> 'Acción'."""
    return _CANONICAL.get(_key(raw), (raw or "").strip())


def distinct(raws, limit=None):
    """The names of a title's genres, each once, in order: at most limit of them."""
    names = []
    for raw in raws or ():
        found = name(raw)
        if found and found not in names:
            names.append(found)
    return names[:limit] if limit else names
