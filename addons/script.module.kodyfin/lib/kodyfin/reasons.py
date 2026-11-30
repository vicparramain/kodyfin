"""What Gemini is told of each title, and what its reasons may say of them (spec: AI picks with
Gemini, Reasons).

The facts. For the titles that get a reason (Elegidas para ti's candidates, the carousel's picks,
Buscar's candidates) the prompt carries a short card from the server's own metadata (facts_of): the
runtime, or the seasons and episodes the server has (and their length); the TMDb rating (the
index's community rating); who directs or created it and the first three actors; the country; anime
when it is; the premise, the overview's first sentence cut to PREMISE_LIMIT characters; and, made
here, the links to what the household watched (the same director or creator, an actor they saw in
another title) and "the best rated of its year" among the titles of its kind kodyfin shows. People
go only in Latin script (Gemini writes Spanish), and the daily pass alone asks for them: they are
the heavy part of the server's answer (2.3 s for 150 titles, 0.3 s without). The history sample
names a person only where a link needs it.

The checks (check): what the model forgets, caught here. A reason may name only what was sent:
- a watched title, written as the history writes it (the year the model adds goes), in «»;
- a person, of the title's card, in the role the card gives (a director as a director); with a
  watched title, only the person who links both;
- a number: the runtime (5 minutes either way, or as "hora y media"), the seasons and episodes, the
  rating, the year, a decade, or one the premise holds, in digits or in words; "corta" only for what
  runs short;
- a country, a continent, "anime", "coreana" or "japonesa" only when the card says so, and as where
  the title comes from: where it happens only the premise tells;
- a proper name only of the card, the premise or the history;
- "te encantó" only for Me encanta, "te gustó" for Me gusta (or Trakt's), else it says "viste";
  how the viewer lived a title ("te enganchó", "disfrutaste") goes;
- no awards, critics, praise or superlatives, but "the best rated of its year" when it is.
kodyfin speaks to the viewer in the singular, tú, never vosotros (the user's rule, 30 November 2026):
the plural the model may still write turns to the singular in place, as do the texts kept from before
(singular: "Porque visteis «X»" reads "Porque viste «X»"); the checks know both.
And every reason holds a hook: a watched title, a person, a count, the rating, the country or a word
of the premise (for Buscar, not a word of the request), so a reason that only names genres or says
the request again goes. On the way a count or a year in words goes in digits and a name the card
writes in capitals gets them back. A reason that fails is replaced with a safe one made of the card
(safe_reasons: "Del director de «Hielo fino»", "Una temporada, 8 episodios", "Hora y media de
terror"), and no form ("Porque viste …", "Con …", the count first) takes more than a third of a row
but one that says more than its form; past its share, a count first turns last ("Terror en una
galería: 76 minutos") while that form has room (settle).

Pure: no Kodi imports.
"""

import math
import re
import unicodedata

PREMISE_LIMIT = 120  # characters of the premise sent
CAST = 3  # actors sent
LINK_CAST = 5  # actors that may link a title to one watched
PEOPLE = 2  # directors or creators sent
LINKS = 2  # links sent per title
SAME_TITLE = 2  # reasons that may name the same watched title
# "Corta": a film of up to 100 minutes, a series of episodes up to 30 or of 13 episodes at most (Buscar's
# short requests keep the first two: kodyfin.ai.SHORT_FILM, SHORT_EPISODE)
SHORT_FILM, SHORT_EPISODE, SHORT_SERIES = 100, 30, 13
MINUTES_SLACK = 5


def fold(text):
    """Lower case without accents, punctuation kept: '¡Vámonos, Peña! 7,5' -> '¡vamonos, pena! 7,5'."""
    decomposed = unicodedata.normalize("NFKD", text or "")
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch)).casefold()


def plain(text):
    """'¡Vámonos, Peña!' -> 'vamonos pena': no case, accents or punctuation."""
    return " ".join(re.sub(r"[\W_]+", " ", fold(text)).split())


def has_words(text, phrase):
    """Whether plain text holds the plain phrase as whole words."""
    return bool(phrase) and re.search(r"(?<!\w)" + re.escape(phrase) + r"(?!\w)", text) is not None


# ----- the facts ----------------------------------------------------------------------------------

def latin(name):
    """Whether a name is written in Latin letters (Gemini writes Spanish: 박지후 says nothing)."""
    letters = [ch for ch in name or "" if ch.isalpha()]
    return bool(letters) and all(unicodedata.name(ch, "").startswith("LATIN") for ch in letters)


def _script(text):
    """'kana', 'hangul' or None: what an original title is written in."""
    for ch in text or "":
        code = ord(ch)
        if 0x3040 <= code <= 0x30FF:
            return "kana"
        if 0xAC00 <= code <= 0xD7AF or 0x1100 <= code <= 0x11FF or 0x3130 <= code <= 0x318F:
            return "hangul"
    return None


# The server's production countries (TMDb's, in English) as Spanish says them
COUNTRIES = {
    "united states of america": "Estados Unidos", "united states": "Estados Unidos", "usa": "Estados Unidos",
    "united kingdom": "Reino Unido", "uk": "Reino Unido", "great britain": "Reino Unido", "england": "Reino Unido",
    "spain": "España", "france": "Francia", "germany": "Alemania", "italy": "Italia", "japan": "Japón",
    "south korea": "Corea del Sur", "korea": "Corea del Sur", "republic of korea": "Corea del Sur",
    "china": "China", "hong kong": "Hong Kong", "taiwan": "Taiwán", "india": "India", "mexico": "México",
    "argentina": "Argentina", "colombia": "Colombia", "chile": "Chile", "peru": "Perú", "brazil": "Brasil",
    "uruguay": "Uruguay", "venezuela": "Venezuela", "paraguay": "Paraguay", "cuba": "Cuba", "canada": "Canadá",
    "australia": "Australia", "new zealand": "Nueva Zelanda", "ireland": "Irlanda", "denmark": "Dinamarca",
    "sweden": "Suecia", "norway": "Noruega", "finland": "Finlandia", "iceland": "Islandia", "belgium": "Bélgica",
    "netherlands": "Países Bajos", "poland": "Polonia", "russia": "Rusia", "russian federation": "Rusia",
    "ukraine": "Ucrania", "turkey": "Turquía", "turkiye": "Turquía", "thailand": "Tailandia",
    "indonesia": "Indonesia", "philippines": "Filipinas", "israel": "Israel", "iran": "Irán",
    "saudi arabia": "Arabia Saudí", "egypt": "Egipto", "morocco": "Marruecos", "south africa": "Sudáfrica",
    "austria": "Austria", "switzerland": "Suiza", "greece": "Grecia", "portugal": "Portugal",
    "czech republic": "Chequia", "czechia": "Chequia", "hungary": "Hungría", "romania": "Rumanía",
    "united arab emirates": "Emiratos Árabes Unidos", "lebanon": "Líbano", "nigeria": "Nigeria",
}

# What a reason may call a title of a country, the masculine singular (the other forms are made by
# _forms): Spanish country -> its words
NATIONALITIES = {
    "Estados Unidos": ("estadounidense", "norteamericano", "americano", "hollywoodiense"),
    "Reino Unido": ("britanico", "ingles", "escoces", "gales"),
    "España": ("espanol",), "Francia": ("frances",), "Alemania": ("aleman",), "Italia": ("italiano",),
    "Japón": ("japones", "nipon"), "Corea del Sur": ("coreano", "surcoreano"), "China": ("chino",),
    "Hong Kong": ("hongkones",), "Taiwán": ("taiwanes",), "India": ("indio", "bollywood"),
    "México": ("mexicano",), "Argentina": ("argentino",), "Colombia": ("colombiano",), "Chile": ("chileno",),
    "Perú": ("peruano",), "Brasil": ("brasileno",), "Uruguay": ("uruguayo",), "Venezuela": ("venezolano",),
    "Paraguay": ("paraguayo",), "Cuba": ("cubano",), "Canadá": ("canadiense",), "Australia": ("australiano",),
    "Nueva Zelanda": ("neozelandes",), "Irlanda": ("irlandes",), "Dinamarca": ("danes",), "Suecia": ("sueco",),
    "Noruega": ("noruego",), "Finlandia": ("finlandes",), "Islandia": ("islandes",), "Bélgica": ("belga",),
    "Países Bajos": ("holandes", "neerlandes"), "Polonia": ("polaco",), "Rusia": ("ruso",),
    "Ucrania": ("ucraniano",), "Turquía": ("turco",), "Tailandia": ("tailandes",), "Indonesia": ("indonesio",),
    "Filipinas": ("filipino",), "Israel": ("israeli",), "Irán": ("irani",), "Arabia Saudí": ("saudi", "saudita"),
    "Egipto": ("egipcio",), "Marruecos": ("marroqui",), "Sudáfrica": ("sudafricano",), "Austria": ("austriaco",),
    "Suiza": ("suizo",), "Grecia": ("griego",), "Portugal": ("portugues",), "Chequia": ("checo",),
    "Hungría": ("hungaro",), "Rumanía": ("rumano",),
}
SPANISH_SPEAKING = ("España", "México", "Argentina", "Colombia", "Chile", "Perú", "Uruguay", "Venezuela",
                    "Paraguay", "Cuba")
NORDIC = ("Dinamarca", "Suecia", "Noruega", "Finlandia", "Islandia")
REGIONS = {  # words of a region: any of its countries
    "nordico": NORDIC, "escandinavo": NORDIC,
    "latinoamericano": SPANISH_SPEAKING[1:] + ("Brasil",), "latino": SPANISH_SPEAKING[1:] + ("Brasil",),
    "asiatico": ("Japón", "Corea del Sur", "China", "Hong Kong", "Taiwán", "India", "Tailandia", "Indonesia",
                 "Filipinas"),
    "europeo": ("España", "Francia", "Alemania", "Italia", "Reino Unido", "Irlanda", "Bélgica", "Países Bajos",
                "Polonia", "Austria", "Suiza", "Grecia", "Portugal", "Chequia", "Hungría", "Rumanía") + NORDIC,
}


def _forms(word):
    """The forms of a masculine singular: coreano -> coreano, coreana, coreanos, coreanas."""
    if word.endswith("o"):
        return (word, word[:-1] + "a", word + "s", word[:-1] + "as")
    if word.endswith("es"):  # japones (japonés)
        return (word, word + "a", word + "es", word + "as")
    if word.endswith("an") or word.endswith("ol"):  # aleman (alemán), espanol (español)
        return (word, word + "a", word + "es", word + "as")
    if word.endswith("i"):  # israeli, marroqui
        return (word, word + "s", word + "es")
    if word.endswith("e") or word.endswith("a"):
        return (word, word + "s")
    return (word,)


_NATIONALITY_WORDS = {}
for _country, _words in NATIONALITIES.items():
    for _word in _words:
        for _form in _forms(_word):
            _NATIONALITY_WORDS.setdefault(_form, set()).add(_country)
_NATIONALITY_WORDS["espanol"].update(SPANISH_SPEAKING)  # "en español" is the language too
for _word, _countries in REGIONS.items():
    for _form in _forms(_word):
        _NATIONALITY_WORDS.setdefault(_form, set()).update(_countries)


def countries_in(text):
    """The countries a request names by a nationality or a region, from its plain words
    (kodyfin.ai.plain): "terror japones" Japón, "algo nordico" the five Nordic ones, "en espanol" every
    Spanish-speaking one; "en ingles" is a language spoken in too many to name."""
    found, before = set(), ""
    for word in text.split():
        if not (before == "en" and word.startswith("ingles")):
            found.update(_NATIONALITY_WORDS.get(word, ()))
        before = word
    return tuple(sorted(found))


def is_nationality(word):
    """Whether a plain word is a nationality or a region's ("japonesa", "nordicos")."""
    return word in _NATIONALITY_WORDS


_COUNTRY_NAMES = sorted(set(NATIONALITIES) | set(COUNTRIES.values()), key=len, reverse=True)
# A continent a reason names: one of its countries is the title's
CONTINENTS = {"Europa": REGIONS["europeo"], "Asia": REGIONS["asiatico"],
              "Latinoamérica": REGIONS["latinoamericano"],
              "América": REGIONS["latinoamericano"] + ("Estados Unidos", "Canadá"),
              "África": ("Sudáfrica", "Egipto", "Marruecos", "Nigeria"), "Oceanía": ("Australia", "Nueva Zelanda")}


def countries_of(item):
    """A server item's countries in Spanish, two at most: its production countries, or for a series
    without them its original title's script (Hangul: Corea del Sur; kana: Japón)."""
    found = []
    for name in item.get("ProductionLocations") or ():
        spanish = COUNTRIES.get(plain(name), name if latin(name) else "")
        if spanish and spanish not in found:
            found.append(spanish)
    if not found:
        script = _script(item.get("OriginalTitle"))
        if script == "hangul":
            found.append("Corea del Sur")
        elif script == "kana":
            found.append("Japón")
    return found[:2]


# A full stop after these ends no sentence ("George R.R. Martin", "el Dr. Ruiz", "EE. UU.")
ABBREVIATIONS = {"sr", "sra", "srta", "dr", "dra", "st", "jr", "vs", "ee", "uu", "etc", "aprox", "mr", "mrs", "ms"}


def sentences_of(text):
    """A text's sentences: split after . ! ? or … before a capital, but not after an initial or an
    abbreviation."""
    found, start = [], 0
    for match in re.finditer(r"[.!?…]+\s+(?=[\"«¿¡A-ZÁÉÍÓÚÑ])", text):
        word = re.findall(r"[\w]+$", text[start:match.start()])
        if match.group(0)[0] == "." and word and (len(word[0]) == 1 or word[0].casefold() in ABBREVIATIONS):
            continue
        found.append(text[start:match.end()].strip())
        start = match.end()
    if text[start:].strip():
        found.append(text[start:].strip())
    return found


def premise_of(overview, limit=PREMISE_LIMIT):
    """The overview's first sentence (two when the first is a mere setting, "Isla de Chiloé, 1880."),
    cut at a word to limit characters with an ellipsis: what Gemini may tell of the plot."""
    text = " ".join((overview or "").replace(" · ", ", ").split())
    if not text:
        return ""
    sentences = sentences_of(text)
    premise = sentences[0]
    if len(premise) < 40 and len(sentences) > 1:
        premise += " " + sentences[1]
    if len(premise) > limit:
        premise = premise[:limit].rsplit(" ", 1)[0].rstrip(" ,;:.") + "…"
    return premise


def _names(people, kind, count):
    names = []
    for person in people or ():
        name = " ".join(str(person.get("Name") or "").split())
        if person.get("Type") == kind and latin(name) and name not in names:
            names.append(name)
    return names[:count]


def facts_of(item, genres=(), anime=False):
    """What the prompt may say of a server item (its People, Overview, ProductionLocations,
    OriginalTitle, RunTimeTicks, and a series' ChildCount and RecursiveItemCount): {"minutes",
    "seasons", "episodes", "directors", "creators", "cast", "premise", "countries", "anime"}, each
    only when known. genres: the title's (kodyfin.discovery's names); anime: a copy is in an anime
    library."""
    facts = {}
    minutes = int(round((item.get("RunTimeTicks") or 0) / 600000000.0))
    if minutes > 0:
        facts["minutes"] = minutes
    if item.get("Type") == "Series":
        if item.get("ChildCount"):
            facts["seasons"] = int(item["ChildCount"])
        if item.get("RecursiveItemCount"):
            facts["episodes"] = int(item["RecursiveItemCount"])
    people = item.get("People") or []
    for field, kind, count in (("directors", "Director", PEOPLE), ("creators", "Creator", PEOPLE),
                               ("cast", "Actor", LINK_CAST)):
        names = _names(people, kind, count)
        if names:
            facts[field] = names
    if facts.get("creators"):  # a series' episodes have many directors: its creators say more
        facts.pop("directors", None)
    premise = premise_of(item.get("Overview"))
    if premise:
        facts["premise"] = premise
    countries = countries_of(item)
    if countries:
        facts["countries"] = countries
    if "Animación" in (genres or ()) and (anime or "Japón" in countries or _script(item.get("OriginalTitle")) == "kana"):
        facts["anime"] = True
    return facts


def attach(entry, facts):
    """entry (kodyfin.ai.title_entry's) with the facts, the cast kept to what is sent."""
    for name, value in (facts or {}).items():
        entry[name] = value[:CAST] if name == "cast" else value
    return entry


def people_of(entry, cast=LINK_CAST):
    """{name: role} of a title's people: director, creator or actor."""
    found = {}
    for name in (entry.get("cast") or [])[:cast]:
        found.setdefault(name, "actor")
    for field, role in (("creators", "creator"), ("directors", "director")):
        for name in entry.get(field) or ():
            found[name] = role
    return found


def link(entries, history, facts=None):
    """Each entry's links to the history ("links": [[name, role, watched title]], LINKS at most): the
    same director, creator or actor, by the people of facts ({entry id: facts}, the whole cast) or of
    the entry. A watched title's own people stay in the history for the prompt to name."""
    watched = [(entry, people_of(entry)) for entry in history or () if entry.get("title")]
    for entry in entries:
        mine = people_of((facts or {}).get(entry.get("id")) or entry)
        found = []
        for seen, theirs in watched:
            for name, role in mine.items():
                if theirs.get(name) == role and [name, role, seen["title"]] not in found:
                    found.append([name, role, seen["title"]])
        found.sort(key=lambda one: {"director": 0, "creator": 1, "actor": 2}[one[1]])
        if found:
            entry["links"] = found[:LINKS]
    return entries


def best_of_year(titles, credible, kind_of=lambda title: title.kind):
    """{(kind, year): key} of the best rated title of each year among titles ({key: Title} of
    kodyfin.discovery, those shown), by its credible rating (7 at least)."""
    best = {}
    for key, title in titles.items():
        rating = credible(title.rating)
        if not title.visible or not title.year or rating is None or rating < 7.0:
            continue
        slot = (kind_of(title), title.year)
        if slot not in best or rating > best[slot][0] or (rating == best[slot][0] and key < best[slot][1]):
            best[slot] = (rating, key)
    return {slot: key for slot, (_, key) in best.items()}


def score_text(score):
    return "{:.1f}".format(score).replace(".", ",")


def _join(names):
    return names[0] if len(names) == 1 else ", ".join(names[:-1]) + " y " + names[-1]


def describe(entry):
    """The facts of a title as the prompt's line adds them: "98 min · nota 7,3 · dirige Zach Cregger ·
    con Julia Garner, Josh Brolin · Estados Unidos · vínculo: Zach Cregger dirigió «Barbarian» · de
    qué va: …"; "" without facts."""
    parts = []
    if entry.get("kind") == "Series":
        counts = []
        if entry.get("seasons"):
            counts.append("{} temporada{}".format(entry["seasons"], "" if entry["seasons"] == 1 else "s"))
        if entry.get("episodes"):
            counts.append("{} episodios".format(entry["episodes"]) + (" de {} min".format(entry["minutes"])
                                                                    if entry.get("minutes") else ""))
        elif entry.get("minutes"):
            counts.append("episodios de {} min".format(entry["minutes"]))
        if counts:
            parts.append(", ".join(counts))
    elif entry.get("minutes"):
        parts.append("{} min".format(entry["minutes"]))
    if entry.get("score"):
        parts.append("TMDb {}".format(score_text(entry["score"])))
    if entry.get("best"):
        parts.append("la mejor nota de {} entre tus {}".format(
            entry.get("year"), "series" if entry.get("kind") == "Series" else "películas"))
    if entry.get("anime"):
        parts.append("anime")
    if entry.get("mini"):
        parts.append("miniserie")
    if entry.get("directors"):
        parts.append("dirige " + _join(entry["directors"]))
    if entry.get("creators"):
        parts.append("creada por " + _join(entry["creators"]))
    if entry.get("cast"):
        parts.append("con " + ", ".join(entry["cast"][:CAST]))
    countries = [name for name in entry.get("countries") or () if name != "Estados Unidos"]
    if countries:
        parts.append("país: " + " y ".join(countries))
    for name, role, title in entry.get("links") or ():
        said = {"director": "de {}, que dirigió «{}»", "creator": "de {}, que creó «{}»",
                "actor": "con {}, que sale en «{}»"}[role]
        parts.append("vínculo: " + said.format(name, title))
    if entry.get("premise"):
        parts.append("de qué va: " + entry["premise"])
    return " · ".join(parts)


def linked_people(entries):
    """{watched title: [(name, role)]} of the people the entries' links name, for the history's lines."""
    found = {}
    for entry in entries:
        for name, role, title in entry.get("links") or ():
            names = found.setdefault(title, [])
            if (name, role) not in names:
                names.append((name, role))
    return found


# ----- the checks -----------------------------------------------------------------------------------

REASON_LIMIT = 70
BANNED = re.compile(r"servidor|cat[aá]logo|candidat|\blista\b|\bn[uú]mero\b", re.I)
_PAIRS = {'"': '"', "“": "”", "«": "»", "'": "'"}


def clean(text, limit=REASON_LIMIT):
    """A reason as it may show: one line, no quotes around it nor a full stop after it, titles in «»,
    its first letter in capitals; "" when it has a banned word or brackets (Kodi's formatting), nothing
    left, or more than limit characters (a reason cut loses its point)."""
    text = " ".join(str(text or "").split()).strip()
    if len(text) >= 2 and text[0] in _PAIRS and text[-1] == _PAIRS[text[0]] \
            and text.count(text[0]) + (text.count(text[-1]) if text[-1] != text[0] else 0) == 2:
        text = text[1:-1].strip()  # the whole reason in quotes
    text = re.sub(r"[\"“]([^\"“”«»]{2,60})[\"”]", r"«\1»", text)  # titles in Spanish quotes
    text = text.strip(" \"'“”")
    if text.count("«") != text.count("»"):
        text = text.strip("«» ")
    while text.endswith(".") and not text.endswith("..."):
        text = text[:-1].rstrip()
    if not text or BANNED.search(text) or len(text) > limit or "[" in text or "]" in text:
        return ""
    return text[:1].upper() + text[1:]


# What was watched, said of a title (plain text): in the singular kodyfin speaks in, and in the plural
# it spoke in before ("viste" of dressing, "se viste de", is no watching)
WATCHED_WORDS = re.compile(r"\b(visteis|vistes|habeis visto|has visto|(?<!\bse )viste(?! de\b)|"
                           r"(?:os|te) (?:gusto|encanto|gustaron|encantaron|ha gustado|ha encantado|han gustado|"
                           r"han encantado)|tras ver|despues de ver|igual que)\b")
LOVED = re.compile(r"\b(?:os|te) (?:encanto|encantaron|ha encantado|han encantado)\b")
LIKED = re.compile(r"\b(?:os|te) (?:gusto|gustaron|ha gustado|han gustado)\b")
# How the viewer lived a title: not for kodyfin to say (the past only: "te atrapará" is a promise)
FELT = re.compile(r"\b(?:os|te) (engancho|engancharon|flipo|fliparon|chiflo|chiflaron|fascino|fascinaron|atrapo|"
                  r"atraparon|emociono|emocionaron|conquisto|conquistaron|marco|marcaron|dejo|dejaron|hizo|hicieron|"
                  r"asusto|asustaron|divirtio|divirtieron|sorprendio|sorprendieron|enamoro|enamoraron|volo|volaron|"
                  r"entusiasmo|entusiasmaron|encandilo|encandilaron)\b|\b(disfrutasteis|adorasteis|flipasteis|"
                  r"llorasteis|reisteis|gozasteis|devorasteis|amasteis|odiasteis|sufristeis|temblasteis|"
                  r"alucinasteis|vibrasteis|saltasteis|gritasteis|disfrutaste|adoraste|flipaste|lloraste|reiste|"
                  r"gozaste|devoraste|amaste|odiaste|sufriste|temblaste|alucinaste|vibraste|saltaste|gritaste)\b")
AWARDS = re.compile(r"\b(oscar|oscars|goya|goyas|emmy|emmys|globos? de oro|cannes|berlinale|sundance|premios?|"
                    r"premiad[ao]s?|galardon\w*|nominad[ao]s?|nominaciones?|la critica|los criticos|criticos|"
                    r"aclamad[ao]s?|rotten|taquiller[ao]s?|de culto|obras? maestras?|joyas?|imprescindibles?|"
                    r"lo mejor|top)\b")
SUPERLATIVE = re.compile(r"\b(?:la|el|las|los)\s+(?:mas|mejor|mejores)\s+(\w+)")
BEST_WORDS = ("valorada", "valorado", "valoradas", "valorados", "puntuada", "puntuado", "nota", "de")
SEQUEL = re.compile(r"\b(secuela|precuela|continuacion|spin ?off|entrega|segunda parte|tercera parte|"
                    r"universo de|mundo de)\b")
DIRECTOR_WORDS = re.compile(r"\b(dirige|dirigida|dirigido|dirigidas|dirigidos|director|directora|directores|"
                            r"directoras|direccion|realizador|realizadora|cineasta|de la mano de)\b")
CREATOR_WORDS = re.compile(r"\b(creada|creado|creador|creadora|creadores|creadoras|showrunner)\b")
ACTOR_WORDS = re.compile(r"\b(actor|actriz|actores|actrices|protagonista|protagonistas|protagoniza|protagonizada|"
                         r"protagonizado|reparto|interpreta|interpretada)\b")
OTHER_ROLES = re.compile(r"\b(guionista|guion|productor|productora|productores|autor|autora|novela|libro|basad[ao])\b")

NUMBERS = {"uno": 1, "un": 1, "una": 1, "dos": 2, "tres": 3, "cuatro": 4, "cinco": 5, "seis": 6, "siete": 7,
           "ocho": 8, "nueve": 9, "diez": 10, "once": 11, "doce": 12, "trece": 13, "catorce": 14, "quince": 15,
           "dieciseis": 16, "diecisiete": 17, "dieciocho": 18, "diecinueve": 19, "veinte": 20, "veintiuno": 21,
           "veintiun": 21, "veintidos": 22, "veintitres": 23, "veinticuatro": 24, "veinticinco": 25, "veintiseis": 26,
           "veintisiete": 27, "veintiocho": 28, "veintinueve": 29,
           "treinta": 30, "cuarenta": 40, "cincuenta": 50, "sesenta": 60, "setenta": 70, "ochenta": 80,
           "noventa": 90, "cien": 100}
_COUNT = r"(\d{1,4}|" + "|".join(sorted(NUMBERS, key=len, reverse=True)) + r")"
# How long, said in words: (phrase, fewest minutes, most), the longer phrases first
DURATIONS = (
    (r"menos de (?:una )?hora y media", 0, 89), (r"menos de (?:una )?hora", 0, 59), (r"menos de dos horas", 0, 119),
    (r"mas de tres horas", 181, 999), (r"mas de dos horas", 121, 999), (r"mas de (?:una )?hora", 61, 999),
    (r"casi tres horas", 160, 179), (r"casi dos horas", 105, 119), (r"casi (?:una )?hora y media", 80, 89),
    (r"casi (?:una )?hora", 50, 59), (r"dos horas y media", 140, 160), (r"dos horas y cuarto", 130, 145),
    (r"tres horas", 170, 195), (r"dos horas", 110, 130), (r"(?:una )?hora y tres cuartos", 100, 112),
    (r"(?:una )?hora y media", 80, 100), (r"(?:una )?hora y cuarto", 70, 84), (r"(?:una )?hora y pico", 61, 89),
    (r"(?:una )?hora larga", 61, 89), (r"media hora", 20, 40), (r"una hora", 50, 70),
)
SHORT_CLAIM = re.compile(r"\b(cortas?|cortos?|cortitas?|cortitos?|breves?|brevisim[ao]s?|en un rato)\b")
NOT_SHORT = re.compile(r"\bcorta (?:la|el) (?:respiracion|aliento)\b")
BINGE = re.compile(r"\b(de una sentada|en una tarde|en una noche|en un finde|en un fin de semana)\b")
DECADES = {"cincuenta": 1950, "sesenta": 1960, "setenta": 1970, "ochenta": 1980, "noventa": 1990}
ERAS = {"sesenter": 1960, "setenter": 1970, "ochenter": 1980, "noventer": 1990, "dosmiler": 2000}

# Words that are never a hook: what any reason may say (plain)
STOPWORDS = set("""
a al algo algun alguna alguno ante antes aqui asi aun bajo bien buen buena bueno buenas buenos cada casi
como con contra cual cuando de del desde donde dos durante e el ella ellos en entre era es esa ese eso esta
este esto estos estas fue gran grande grandes ha hace hacia han hasta hay la las le les lo los mas me mi
mismo misma mucha mucho muchas muchos muy nada ni no nos o os otra otro otras otros para pero poco por porque
pues que quien se sea ser si sin sobre solo su sus tal tambien tan tanto te tiene tienen todo toda todos todas
tras tu tus un una uno unos unas va vais van vez y ya
vuestro vuestra vuestros vuestras vosotros vosotras juntos juntas pareja tuyo tuya tuyos tuyas ti
ver veis visteis vereis mirar disfrutar disfrutad pasar pasareis dejar dejara deja hara haran haceros tener
ves viste vistes veras disfruta pasaras hacerte engancharte tienes
encanta encantan encantar encantara encantaran gusta gustan gustar gustara gustaran enganchar enganchara
engancharos sorprender sorprendera sorprenderan atrapar atrapara mantener mantendra mantendran ofrecer ofrecera
peli pelis pelicula peliculas serie series miniserie film filme cine historia historias
plan planazo opcion propuesta dosis toque toques mezcla ritmo tono estilo genero generos
perfecta perfecto ideal ideales genial geniales buenisima buenisimo increible increibles brutal tremenda
tremendo potente intensa intenso intensas intensos directa directo pura puro puras puros
oscura oscuro ligera ligero entretenida entretenido divertida divertido divertidas emocionante emocionantes
trepidante inquietante perturbadora perturbador original diferente distinta distinto curiosa curioso
nueva nuevo nuevas nuevos clasica clasico moderna moderno reciente recientes
noche noches tarde tardes hoy manana finde semana fin rato momento sofa manta palomitas casa
tension suspense sustos susto miedo terror risas risa humor drama accion aventura aventuras misterio
romance amor fantasia magia ciencia ficcion crimen thriller documental animacion anime familia guerra
emocion emociones adrenalina giros giro sorpresas sorpresa final principio vida mundo
""".split())
GENRE_WORDS = set("""
terror horror miedo comedia comedias drama dramas dramatico dramatica accion aventura aventuras misterio
misterios suspense thriller thrillers crimen criminal policiaco policiaca romance romantica romantico
fantasia fantastica fantastico ciencia ficcion documental documentales animacion animada animado anime
familiar familia historica historico belica belico guerra musical musica western oeste
""".split())
# What a reason may capitalise beyond the data: holidays, the rating's site, the buttons' words
ALWAYS = set("""
tmdb trakt me encanta gusta navidad halloween nochevieja nochebuena reyes carnaval san valentin semana santa
anime ee uu usa
""".split()) | GENRE_WORDS | {"serie", "series", "pelicula", "peliculas", "peli", "pelis", "miniserie"}


def _stem(word):
    return word[:5] if len(word) > 5 else word


_GENRE_STEMS = {_stem(word) for word in GENRE_WORDS}


def premise_hooks(words, entry, left_out=()):
    """The words, of four letters or more, that a title's premise holds (by their first five
    letters), but those left_out (a request's) and what any reason says (STOPWORDS)."""
    stems = {_stem(word) for word in plain(entry.get("premise")).split() if len(word) >= 4}
    out = {_stem(word) for word in left_out} | _GENRE_STEMS
    return [word for word in words
            if len(word) >= 4 and word not in STOPWORDS and _stem(word) in stems and _stem(word) not in out]


def _numbers_in(text):
    """Every number of a folded text, as digits (not "un", "una", "uno": articles too)."""
    found = []
    for match in re.finditer(r"\b\d+\b|\b[a-z]+\b", text):
        word = match.group(0)
        if word.isdigit():
            found.append(int(word))
        elif word in NUMBERS and word not in ("un", "una", "uno"):
            found.append(NUMBERS[word])
    return found


_TENS = ("treinta", "cuarenta", "cincuenta", "sesenta", "setenta", "ochenta", "noventa")
_UNITS = ("uno", "una", "un", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve")


def in_digits(text):
    """A folded text with its numbers said in words as digits, years too: "dos mil veintitres" ->
    "2023", "mil novecientos ochenta y cinco" -> "1985", "ciento veinte" -> "120", "noventa y cinco"
    -> "95" (the model writes them so when asked for words). Single words ("doce") stay."""
    text = years_in_digits(text)
    text = re.sub(r"\bciento (?:(" + "|".join(_TENS) + r") y (" + "|".join(_UNITS) + r")|(\w+))\b",
                  lambda match: str(100 + (NUMBERS[match.group(1)] + NUMBERS[match.group(2)] if match.group(1)
                                           else NUMBERS.get(match.group(3), 0))) +
                  ("" if match.group(1) or match.group(3) in NUMBERS else " " + match.group(3)), text)
    text = re.sub(r"\b(" + "|".join(_TENS) + r") y (" + "|".join(_UNITS) + r")\b",
                  lambda match: str(NUMBERS[match.group(1)] + NUMBERS[match.group(2)]), text)
    return re.sub(r"\bcien\b", "100", text)


def _year_spans(text):
    """[(start, end, "2023")] of the years a folded text says in words."""
    found = []
    for match in re.finditer(r"\b(dos mil|mil novecientos)\b((?: [a-z]+){0,3})", text):
        value = 2000 if match.group(1) == "dos mil" else 1900
        words = (match.group(2) or "").split()
        used = 0
        if len(words) >= 3 and words[0] in NUMBERS and NUMBERS[words[0]] >= 10 and words[1] == "y" \
                and words[2] in NUMBERS and NUMBERS[words[2]] < 10:
            value, used = value + NUMBERS[words[0]] + NUMBERS[words[2]], 3
        elif words and words[0] in NUMBERS and words[0] not in ("un", "una"):
            value, used = value + NUMBERS[words[0]], 1
        end = match.end(1) + sum(len(word) + 1 for word in words[:used])
        found.append((match.start(), end, str(value)))
    return found


def years_in_digits(text):
    """A folded text with its years said in words as digits: "dos mil veintitres" -> "2023", "mil
    novecientos ochenta y cinco" -> "1985" (the model writes them so when asked for words)."""
    def year(match):
        value = 2000 if match.group(1) == "dos mil" else 1900
        words = (match.group(2) or "").split()
        if words and words[0] in NUMBERS and NUMBERS[words[0]] >= 10 and len(words) >= 3 and words[1] == "y" \
                and words[2] in NUMBERS and NUMBERS[words[2]] < 10:
            return str(value + NUMBERS[words[0]] + NUMBERS[words[2]]) + " " + " ".join(words[3:])
        if words and words[0] in NUMBERS and words[0] not in ("un", "una"):
            return str(value + NUMBERS[words[0]]) + " " + " ".join(words[1:])
        return str(value) + " " + " ".join(words)
    return re.sub(r"\b(dos mil|mil novecientos)\b((?: [a-z]+){0,3})", year, text)


def _count(word):
    return int(word) if word.isdigit() else NUMBERS.get(word)


def _blank(text, match):
    return text[:match.start()] + " " * (match.end() - match.start()) + text[match.end():]


def liking(entry):
    """What the household said of a history title: "love" (Me encanta, Trakt 9 or 10), "like" (Me gusta,
    Trakt 6 to 8) or None."""
    if entry.get("rating") == "love" or (isinstance(entry.get("trakt"), int) and entry["trakt"] >= 9):
        return "love"
    if entry.get("rating") == "up" or (isinstance(entry.get("trakt"), int) and entry["trakt"] >= 6):
        return "like"
    return None


# What a title's card holds beyond the index: with one, a reason needs a hook
CARD_FIELDS = ("premise", "directors", "creators", "cast", "minutes", "seasons", "episodes", "countries")


class Check(object):
    """One reason against what was sent of its title. Check(reason, entry, history, request).ok()
    is the reason to show, or "" when it says what the data does not (why: what failed). On the
    way the plural turns to the singular (singular), a watched title loses the year the model added
    and goes in «», and a "te encantó" or "te gustó" the ratings do not back says "viste". kinds: its
    hooks (watched, person, count, rating, country, best, premise); a reason with none goes. request:
    Buscar's, whose words are no hook."""

    def __init__(self, reason, entry, history=(), request=None):
        self.entry, self.history, self.request = entry, [seen for seen in history or () if seen.get("title")], request
        self.raw = reason
        self.text = clean(reason)
        self.kinds = set()
        self.why = ""

    def no(self, why):
        self.why = why
        return False

    def ok(self):
        if not self.text:
            self.why = "cleaned away"
            return ""
        text = self._tidy(self.text)
        if len(text) > REASON_LIMIT:
            self.why = "too long"
            return ""
        mentions = self._mentions(text)
        named = []
        for seen, _, _, words in mentions:
            if seen is None and not self._quotable(words):
                self.why = "a title not watched: " + words
                return ""
            if seen is not None and seen not in named:
                named.append(seen)
        flat, folded = plain(text), fold(text)
        own = plain(self.entry.get("title"))
        if len(own) >= 4 and has_words(flat, own) and not (" " not in own
                                                           and has_words(plain(self.entry.get("premise")), own)):
            self.why = "names its own title"
            return ""
        checks = (lambda: self._names_known(text, mentions), lambda: self._watched(flat, named),
                  lambda: self._people(flat, named))
        if not all(check() for check in checks):
            return ""
        text = self._ratings(text, named)
        if not text:
            return ""
        flat, folded = plain(text), fold(text)
        for check in (self._counts, self._places, self._praise, self._sequels, self._alike):
            if not check(text, folded, flat, named):
                return ""
        asked = plain(self.request or "").split()
        if premise_hooks(flat.split(), self.entry, asked):
            self.kinds.add("premise")
        if not self.kinds and any(self.entry.get(field) for field in CARD_FIELDS):
            self.why = "no hook"
            return ""
        if not self.kinds and not [word for word in flat.split() if len(word) >= 4 and not word.isdigit()
                                   and word not in STOPWORDS and word not in GENRE_WORDS and word not in asked]:
            self.why = "says no more than genres or the request"  # a title without its card
            return ""
        return text

    # ----- on the way -----

    def _tidy(self, text):
        """The plural turns to the singular, the years the model adds to a watched title go, a watched
        title written bare goes in «», a name the card writes in capitals gets them back ("desde
        argentina"), and a count of 13 or more said in words before its unit is written in digits
        ("setenta y ocho minutos": 78 minutos)."""
        text = self._recased(singular(text))
        text = self._digits(text)
        for seen in self.history:
            title = seen["title"]
            text = re.sub("(«?" + re.escape(title) + "»?)" + r"\s*(?:,\s*)?(?:de\s+|\()(?:19|20)\d\d\)?", r"\1", text,
                          flags=re.I)
        for seen, start, end, _ in reversed(self._mentions(text)):
            if seen is not None and text[start] != "«":
                text = text[:start] + "«" + seen["title"] + "»" + text[end:]
        return text

    def _recased(self, text):
        entry = self.entry
        # A country or a continent after its preposition: "argentina" alone is the adjective
        for name in sorted(set(entry.get("countries") or ()) | set(_COUNTRY_NAMES) | set(CONTINENTS), key=len,
                           reverse=True):
            text = re.sub(r"\b(en|desde|de|a|por|hacia|y|el|los) " + re.escape(name.lower()) + r"(?![\w»])",
                          lambda match: match.group(1) + " " + name, text)
        names = list(entry.get("directors") or ()) + list(entry.get("creators") or ()) + list(
            entry.get("cast") or ()) + [name for name, _, _ in entry.get("links") or ()]
        names += re.findall(r"(?<![.!?¿¡]\s)(?<!^)\b([A-ZÁÉÍÓÚÑ][\w'’-]*(?:\s+(?:de\s+|del\s+)?[A-ZÁÉÍÓÚÑ][\w'’-]*)*)",
                            entry.get("premise") or "")
        for name in sorted(set(names), key=len, reverse=True):
            if len(name) >= 3 and name.lower() != name and plain(name) not in _NATIONALITY_WORDS:
                text = re.sub(r"(?<![\w«])" + re.escape(name.lower()) + r"(?![\w»])", name, text)
        return text

    def _digits(self, text):
        units = r"(minutos|min|episodios|capitulos|capítulos|temporadas)"
        folded = fold(text)
        if len(folded) != len(text):
            return text
        for start, end, year in reversed(_year_spans(folded)):
            text, folded = text[:start] + year + text[end:], folded[:start] + year + folded[end:]
        for match in reversed(list(re.finditer(r"\b([a-z]+(?: y [a-z]+)?)\s+" + units + r"\b", folded))):
            words = match.group(1)
            value = in_digits(words)
            if value.isdigit() and int(value) >= 13 or (words in NUMBERS and NUMBERS[words] >= 13):
                number = value if value.isdigit() else str(NUMBERS[words])
                start, end = match.start(1), match.end(1)
                text = text[:start] + number + text[end:]
        return text[:1].upper() + text[1:]

    def _mentions(self, text):
        """[(history entry or None, start, end, words)] of a text's «quoted» spans, and of the watched
        titles written bare as the history writes them (capitalised; a lone word not at the start)."""
        found, spans = [], []
        for match in re.finditer(r"«([^«»]+)»", text):
            spans.append((match.start(), match.end()))
            name = plain(match.group(1))
            seen = next((one for one in self.history if plain(one["title"]) == name), None)
            found.append((seen, match.start(), match.end(), match.group(1)))
        folded = fold(text)
        if len(folded) == len(text):  # positions hold
            for seen in self.history:
                title = seen["title"]
                if len(plain(title)) < 3:
                    continue
                for match in re.finditer(r"(?<![\w«])" + re.escape(fold(title)) + r"(?![\w»])", folded):
                    if any(start <= match.start() < end for start, end in spans):
                        continue
                    if not text[match.start()].isupper() or (match.start() == 0 and " " not in title.strip()):
                        continue
                    found.append((seen, match.start(), match.end(), text[match.start():match.end()]))
        return sorted(found, key=lambda one: one[1])

    def _quotable(self, words):
        """A quoted span that is no watched title may still be the premise's or the request's words."""
        words = plain(words)
        return bool(words) and (words in plain(self.entry.get("premise")) or words in plain(self.request or ""))

    # ----- what may be named -----

    def _vocabulary(self):
        entry = self.entry
        words = set(plain(entry.get("premise")).split()) | set(plain(self.request or "").split()) | ALWAYS
        for field in ("directors", "creators", "cast", "countries"):
            for name in entry.get(field) or ():
                words.update(plain(name).split())
        for name, _, _ in entry.get("links") or ():
            words.update(plain(name).split())
        for seen in self.history:
            words.update(plain(seen["title"]).split())
        for country in list(NATIONALITIES) + list(CONTINENTS):
            words.update(plain(country).split())
        return words

    def _names_known(self, text, mentions):
        """Every capitalised word but a sentence's first, outside «», is one the data holds."""
        spans = [(start, end) for _, start, end, _ in mentions]
        known = self._vocabulary()
        for match in re.finditer(r"[^\W\d_][\w'’-]*", text):
            word = match.group(0)
            if not word[:1].isupper() or any(start <= match.start() < end for start, end in spans):
                continue
            before = text[:match.start()].rstrip(" ")
            if not before or before[-1] in ".!?¿¡:;—–(\"":
                continue
            if any(part not in known for part in plain(word).split()):
                return self.no("an unknown name: " + word)
        return True

    def _watched(self, flat, named):
        if WATCHED_WORDS.search(flat) and not named:
            return self.no("says watched, names nothing watched")
        if FELT.search(flat):
            return self.no("says how they lived it")
        if named:
            self.kinds.add("watched")
        return True

    def _people(self, flat, named):
        """A person named is of the card, in its role; with a watched title, the one who links them.
        A role said of a watched title ("Del director de «X»") needs that link."""
        entry = self.entry
        roles = {}
        for field, role in (("cast", "actor"), ("creators", "creator"), ("directors", "director")):
            for name in (entry.get(field) or [])[:CAST if field == "cast" else PEOPLE]:
                roles[name] = role
        links = [one for one in entry.get("links") or () if len(one) == 3]
        for name, role, _ in links:
            roles.setdefault(name, role)
        said = []
        for name in roles:
            words = plain(name).split()
            if has_words(flat, " ".join(words)) or (len(words) > 1 and len(words[-1]) >= 5 and has_words(flat, words[-1])):
                said.append(name)
        titles = [seen["title"] for seen in named]
        premise = set(plain(entry.get("premise")).split())
        for match in OTHER_ROLES.finditer(flat):
            if match.group(1) not in premise:
                return self.no("a role the card does not give: " + match.group(1))
        directing = next((match for match in DIRECTOR_WORDS.finditer(flat) if match.group(1) not in premise), None)
        creating = next((match for match in CREATOR_WORDS.finditer(flat) if match.group(1) not in premise), None)
        acting = next((match for match in ACTOR_WORDS.finditer(flat) if match.group(1) not in premise), None)
        if directing or creating:
            wanted = {"director"} if directing and entry.get("kind") != "Series" else {"director", "creator"}
            if said and not any(roles[name] in wanted for name in said):
                return self.no("a person in another role")
            if not said and not any(role in wanted and title in titles for _, role, title in links):
                return self.no("a director or creator not linked")
        if acting and not said and not any(role == "actor" and title in titles for _, role, title in links):
            return self.no("an actor not linked")
        for name in said:
            if titles and not any(one == name and title in titles for one, _, title in links):
                return self.no("a person and a watched title not linked")
        if said:
            self.kinds.add("person")
        return True

    def _ratings(self, text, named):
        """ "te encantó" for a title rated Me encanta, "te gustó" for Me gusta or more: else "viste"."""
        for pattern, needed in ((LOVED, ("love",)), (LIKED, ("love", "like"))):
            folded = fold(text)
            for match in reversed(list(pattern.finditer(folded))):
                after = [seen for seen in named if fold(seen["title"]) in folded[match.end():]]
                before = [seen for seen in named if fold(seen["title"]) in folded[:match.start()]]
                target = (after or before or [None])[0]
                if target is None:
                    self.why = "a liking of nothing watched"
                    return ""
                if liking(target) not in needed:
                    word = "Viste" if text[match.start()].isupper() else "viste"
                    text = text[:match.start()] + word + text[match.end():]
        return text

    # ----- what the card says -----

    def _counts(self, text, folded, flat, named):
        """Runtimes, seasons, episodes, the rating, years and decades as the card has them; any other
        number, as the premise has it."""
        entry = self.entry
        line = " " + in_digits(re.sub(r"«[^«»]*»", " ", folded)) + " "  # titles hold numbers of their own
        line = re.sub(r"[^\w,./]+", " ", line)
        minutes, seasons, episodes, score = (entry.get("minutes"), entry.get("seasons"), entry.get("episodes"),
                                             entry.get("score"))
        for match in list(re.finditer(r"\b(\d{1,2})[,.](\d)\b", line)):
            if not score or abs(round(score, 1) - float(match.group(1) + "." + match.group(2))) > 0.051:
                return self.no("a rating not sent")
            self.kinds.add("rating")
            line = _blank(line, match)
        for pattern in (r"\b(\d{1,2})\s*(?:/\s*10\s*)?(?:en|de)\s+tmdb\b", r"\bnota\s+(?:de\s+)?(?:un\s+)?(\d{1,2})\b",
                        r"\bun\s+(\d{1,2})\b(?=.*\btmdb\b)"):
            for match in list(re.finditer(pattern, line)):
                if not score or int(match.group(1)) not in (math.floor(score), int(round(score))):
                    return self.no("a rating not sent")
                self.kinds.add("rating")
                line = _blank(line, match)
        for phrase, low, high in DURATIONS:
            for match in list(re.finditer(r"\b" + phrase + r"\b", line)):
                if not minutes or not low <= minutes <= high:
                    return self.no("a length not sent")
                self.kinds.add("count")
                line = _blank(line, match)
        for match in list(re.finditer(r"\b" + _COUNT + r"\s*(?:minutos|min)\b", line)):
            if not minutes or abs(_count(match.group(1)) - minutes) > MINUTES_SLACK:
                return self.no("minutes not sent")
            self.kinds.add("count")
            line = _blank(line, match)
        for match in list(re.finditer(r"\b" + _COUNT + r"\s+(?:episodios|capitulos|caps|episodio|capitulo)\b", line)):
            if not episodes or _count(match.group(1)) != episodes:
                return self.no("episodes not sent")
            self.kinds.add("count")
            line = _blank(line, match)
        for match in list(re.finditer(r"\b(?:una sola temporada|temporada unica|una temporada|" + _COUNT
                                      + r"\s+temporadas?)\b", line)):
            said = _count(match.group(1)) if match.group(1) else 1
            if not seasons or said != seasons:
                return self.no("seasons not sent")
            self.kinds.add("count")
            line = _blank(line, match)
        if re.search(r"\bminiseries?\b", line) and not (entry.get("mini") or (seasons == 1 and episodes
                                                                             and episodes <= 10)):
            return self.no("not a miniseries")
        # "Corta" or "de una sentada" must be true, and is no hook when the request said it already
        asked = " " + plain(self.request or "") + " "
        if SHORT_CLAIM.search(line) and not NOT_SHORT.search(line):
            if entry.get("kind") == "Series":
                short = (episodes and episodes <= SHORT_SERIES) or (minutes and minutes <= SHORT_EPISODE)
            else:
                short = minutes and minutes <= SHORT_FILM
            if not short:
                return self.no("not short")
            if not SHORT_CLAIM.search(asked):
                self.kinds.add("count")
        binge = BINGE.search(line)
        if binge and entry.get("kind") == "Series":
            hours = 15 if "fin" in binge.group(1) else 5
            if not (episodes and ((minutes and episodes * minutes <= hours * 60) or episodes <= hours + 1)):
                return self.no("too long for that")
            if not BINGE.search(asked):
                self.kinds.add("count")
        premise_years = [int(year) for year in re.findall(r"\b(1[89]\d\d|20\d\d)\b", fold(entry.get("premise")))]
        for match in list(re.finditer(r"\b(1[89]\d\d|20\d\d)\b", line)):
            if int(match.group(1)) != entry.get("year") and int(match.group(1)) not in premise_years:
                return self.no("a year not sent")
            line = _blank(line, match)
        decade = re.search(r"\b(?:anos|decada de los|los)\s+(?:anos\s+)?(20|30|40|50|60|70|80|90|cincuenta|sesenta|"
                           r"setenta|ochenta|noventa)\b", line)
        era = re.search(r"\b(sesenter|setenter|ochenter|noventer|dosmiler)\w*", line)
        start = None
        if decade:
            start = DECADES.get(decade.group(1)) or 1900 + int(decade.group(1))
            line = _blank(line, decade)
        elif era:
            start = ERAS[era.group(1)]
        if start is not None and not any(start <= year <= start + 9 for year in [entry.get("year") or 0] + premise_years):
            return self.no("a decade not sent")
        held = set(_numbers_in(in_digits(fold(entry.get("premise")))))
        if any(number not in held for number in _numbers_in(line)):
            return self.no("a number not sent")
        return True

    def _places(self, text, folded, flat, named):
        """A country, "anime" or "dorama" as the card says it."""
        entry = self.entry
        countries = set(entry.get("countries") or ())
        premise = set(plain(entry.get("premise")).split())
        for word in flat.split():
            places = _NATIONALITY_WORDS.get(word)
            if not places or word in premise or (word in ("china", "chinas") and "China" not in countries):
                continue  # the premise's own word; "china" is a pebble too
            if not places & countries:
                return self.no("a country not sent: " + word)
            self.kinds.add("country")
        story = plain(entry.get("premise"))
        for name, places in CONTINENTS.items():
            if has_words(flat, plain(name)) and not has_words(story, plain(name)):
                if not set(places) & countries:
                    return self.no("a continent not sent: " + name)
                if has_words(flat, "en " + plain(name)):
                    return self.no("a setting the premise does not give: " + name)
                self.kinds.add("country")
        for name in _COUNTRY_NAMES + sorted(countries - set(_COUNTRY_NAMES)):  # by its name: the card's or the premise's
            if has_words(flat, plain(name)) and not has_words(story, plain(name)):
                if name not in countries:
                    return self.no("a country not sent: " + name)
                if has_words(flat, "en " + plain(name)) or has_words(flat, "en el " + plain(name)):
                    return self.no("a setting the premise does not give: " + name)  # made there, not set there
                self.kinds.add("country")
        if has_words(flat, "anime") or has_words(flat, "animes"):
            if not entry.get("anime"):
                return self.no("not anime")
            self.kinds.add("country")
        if re.search(r"\b(dorama|k ?drama|kdrama)s?\b", flat):
            if "Corea del Sur" not in countries:
                return self.no("not Korean")
            self.kinds.add("country")
        return True

    def _praise(self, text, folded, flat, named):
        """No awards, critics or praise; a superlative only for the best rated of its year."""
        found = AWARDS.search(flat)
        if found:
            return self.no("awards, critics or praise: " + found.group(1))
        for match in SUPERLATIVE.finditer(flat):
            if match.group(1) not in BEST_WORDS:
                return self.no("a superlative")
            if not self.entry.get("best"):
                return self.no("not the best rated of its year")
            year = str(self.entry.get("year") or "")
            if not (has_words(flat, "de su ano") or has_words(flat, "del ano")
                    or (year and year in in_digits(folded))):
                return self.no("the best rated, not said of its year")
            self.kinds.add("best")
        return True

    def _sequels(self, text, folded, flat, named):
        """ "La secuela de «X»" only of a title whose name begins as X's does."""
        if not named or not SEQUEL.search(flat):
            return True
        own = plain(self.entry.get("title")).split()
        for seen in named:
            theirs = plain(seen["title"]).split()
            if own[:2] == theirs[:2] and len(own) >= 2 or (own and theirs and own[0] == theirs[0] and len(own[0]) >= 6):
                return True
        return self.no("a saga the card does not give")

    def _alike(self, text, folded, flat, named):
        """A watched title named is like this one: a genre in common, or a person who links them."""
        links = {title for _, _, title in self.entry.get("links") or ()}
        genres = set(self.entry.get("genres") or ())
        for seen in named:
            if seen["title"] not in links and not genres & set(seen.get("genres") or ()):
                return self.no("a watched title unlike it: " + seen["title"])
        return True


def check(reason, entry, history=(), request=None):
    """The reason as it may show, or "" (Check)."""
    return Check(reason, entry, history, request).ok()


# ----- the patterns, and safe reasons ----------------------------------------------------------------

def pattern(reason):
    """The form a reason takes, for variety: "visto" (Porque viste …, Si te gustó …), "vinculo" (Con
    X, que sale en …), "con", "autor" (Del director de …, Dirigida por …), "otra", "como", "formato" (a
    length, seasons), "nota", "pais", or None for one of its own."""
    text = plain(reason)
    if re.match(r"(porque|si|como|tras|despues de|ya que|igual que)\b(\s+\w+){0,2}?\s+(visteis|viste|has visto|"
                r"(?:os|te) (?:gusto|encanto|gustaron|encantaron)|ver)\b", text) \
            or re.match(r"(visteis|viste|(?:os|te) (?:gusto|encanto))\b", text):
        return "visto"
    if re.search(r"\b(sale en|salia en|que dirigio|que creo|dirigio|creo)\b", text):
        return "vinculo"  # "Con X, que sale en «Y»", "X dirigió «Y»"
    if text.startswith("con "):
        return "con"
    if re.match(r"(del|de la|de los|de las|de quien|mismo|misma)\s+(director|directora|directores|creador|creadora|"
                r"creadores|guionista|dirigio)\b", text) or re.match(r"(dirige|dirigida|dirigido|creada|creado)\b", text):
        return "autor"
    if re.match(r"(otra|otro)\b", text):
        return "otra"
    if " como " in " " + text + " ":
        return "como"
    if re.match(r"(\d|una hora|dos horas|hora y|media hora|una temporada|anime de|anime corto|\w+ temporadas|"
                r"\w+ episodios)", text):
        return "formato"
    if re.search(r" \d+ (minutos|min|episodios|capitulos|temporadas)$", text) and ":" in reason:
        return "cola"  # "Terror en un sótano: 75 minutos"
    if "tmdb" in text.split() or text.startswith("la mejor nota"):
        return "nota"
    if any(word in _NATIONALITY_WORDS for word in text.split()[1:2]):
        return "pais"  # "Película argentina de terror", "Terror colombiano de 81 min"
    return None


def turned(reason):
    """A reason that opens with its count, the count last: "76 minutos de terror en una galería" ->
    "Terror en una galería: 76 minutos", "73 minutos en una cárcel" -> "En una cárcel: 73 minutos";
    None for any other."""
    match = re.match(r"^(\d+) (minutos|min|episodios|capítulos|temporadas) (de|en|sobre|con|para) (.{6,})$",
                     reason or "")
    if not match:
        return None
    rest = match.group(4) if match.group(3) == "de" else match.group(3) + " " + match.group(4)
    return rest[:1].upper() + rest[1:] + ": {} {}".format(match.group(1), match.group(2))


# The hooks a form is made of: a reason of that form with another hook says more than the form
FORM_KINDS = {"visto": {"watched"}, "vinculo": {"person", "watched"}, "con": {"person", "watched"},
              "autor": {"person", "watched"}, "como": {"person", "watched"}, "otra": set(),
              "formato": {"count", "rating"}, "cola": {"count", "rating"}, "nota": {"rating", "best", "count"},
              "pais": {"country", "count", "rating"}}


def quota(count):
    """How many reasons of a row of count may take one pattern: a third, two at least."""
    return max(2, int(math.ceil(count / 3.0)))


NOUNS = {"Terror": "terror", "Suspense": "suspense", "Misterio": "misterio", "Comedia": "risas", "Drama": "drama",
         "Acción": "acción", "Aventura": "aventuras", "Ciencia ficción": "ciencia ficción", "Fantasía": "fantasía",
         "Romance": "romance", "Crimen": "intriga", "Animación": "animación", "Documental": "documental",
         "Familia": "cine familiar", "Historia": "historia", "Bélica": "guerra", "Western": "western",
         "Música": "música"}
FEMININE = {"España": "española", "Francia": "francesa", "Alemania": "alemana", "Italia": "italiana",
            "Japón": "japonesa", "Corea del Sur": "coreana", "México": "mexicana", "Argentina": "argentina",
            "Colombia": "colombiana", "Chile": "chilena", "Reino Unido": "británica", "Irlanda": "irlandesa",
            "Dinamarca": "danesa", "Suecia": "sueca", "Noruega": "noruega", "Islandia": "islandesa",
            "Bélgica": "belga", "Australia": "australiana", "Canadá": "canadiense", "Brasil": "brasileña",
            "Perú": "peruana", "Tailandia": "tailandesa", "Polonia": "polaca", "Turquía": "turca",
            "Estados Unidos": "estadounidense"}


def _length(minutes):
    """A film's length as a friend says it: "Hora y media", "Casi tres horas", else "98 minutos"."""
    for words, low, high in (("Hora y media", 85, 95), ("Dos horas", 115, 125), ("Una hora", 55, 65),
                             ("Dos horas y media", 145, 155), ("Casi tres horas", 165, 179),
                             ("Hora y cuarto", 73, 78), ("Casi dos horas", 106, 112)):
        if low <= minutes <= high:
            return words
    return "{} minutos".format(minutes)


def safe_reasons(entry, history=()):
    """[(pattern, reason)] made of a title's card, each true by what was sent (check), the likeliest
    first: a link to what was watched, its format (seasons and episodes, its length), the best rated
    of its year, the country, who directs it, the cast, the rating."""
    found = []
    genres = entry.get("genres") or []
    noun = NOUNS.get(genres[0]) if genres else None
    for name, role, title in entry.get("links") or ():
        found.append(("con" if role == "actor" else "como",
                      ("Con {}, como en «{}»" if role == "actor" else "De {}, como «{}»").format(name, title)))
    if entry.get("kind") == "Series":
        seasons, episodes, minutes = entry.get("seasons"), entry.get("episodes"), entry.get("minutes")
        if entry.get("anime") and episodes:
            found.append(("formato", ("Anime corto: {} episodios" if episodes <= SHORT_SERIES
                                      else "Anime de {} episodios").format(episodes)))
        if seasons == 1 and episodes:
            found.append(("formato", "Una temporada, {} episodios".format(episodes)))
        elif seasons and episodes:
            found.append(("formato", "{} temporadas, {} episodios".format(seasons, episodes)))
        if minutes and episodes:
            found.append(("formato", "{} episodios de {} minutos".format(episodes, minutes)))
    elif entry.get("minutes") and noun:
        found.append(("formato", "{} de {}".format(_length(entry["minutes"]), noun)))
    if entry.get("best") and entry.get("year"):
        found.append(("nota", "La mejor nota de {} que tienes".format(entry["year"])))
    countries = entry.get("countries") or []
    if countries and countries[0] in FEMININE and countries[0] != "Estados Unidos":
        kind = "Serie" if entry.get("kind") == "Series" else "Película"
        found.append(("pais", "{} {}{}".format(kind, FEMININE[countries[0]], " de " + noun if noun else "")))
    if entry.get("directors"):
        found.append(("autor", "Dirigida por " + _join(entry["directors"][:PEOPLE])))
    elif entry.get("creators"):
        found.append(("autor", "Creada por " + _join(entry["creators"][:PEOPLE])))
    cast = (entry.get("cast") or [])[:2]
    if cast:
        found.append(("con", "Con " + _join(cast)))
    if entry.get("score") and entry["score"] >= 7.0:
        found.append(("nota", "Un {} en TMDb".format(score_text(entry["score"]))))
    return [(form, reason) for form, reason in found if check(reason, entry, history)]


def settle(pairs, history=(), request=None, count=None, fits=None):
    """[(entry, reason)] of a row, each reason checked (check) and the forms varied: no pattern in
    more than quota(count) reasons (one that opens with its count turns it last when that form has
    room: "Terror en una galería: 76 minutos"; one that says more than its form stays: "Veinticuatro
    episodios en una ciudad flotante"), no watched title in more than SAME_TITLE, none said twice, and
    with fits(reason) each fits its place. A reason that fails is replaced with a safe one: of the form
    least used yet, or for Buscar's request the likeliest (a link, then the runtime or the episodes).
    With no safe one of a form left, a true reason of a form used up stays, else a safe one of a form
    used up, rather than none; "" when the card holds nothing to say."""
    pairs = list(pairs)
    limit = quota(count or len(pairs))
    used, named, said, kept = {}, {}, set(), []

    def new(text):
        return plain(text) not in said and (fits is None or fits(text))

    def free(text):
        form = pattern(text)
        return (new(text) and not (form and used.get(form, 0) >= limit)
                and not any(named.get(title, 0) >= SAME_TITLE for title in _watched_in(text, history)))
    def rich(check, text):
        """A true reason over its form's share that says more than the form (its own hooks)."""
        form = pattern(text)
        return bool(form) and new(text) and bool(check.kinds - FORM_KINDS.get(form, set())) and not any(
            named.get(title, 0) >= SAME_TITLE for title in _watched_in(text, history))
    for entry, reason in pairs:
        checked = Check(reason, entry, history, request)
        true = checked.ok() if reason else ""
        if true and not free(true) and turned(true) and free(turned(true)):
            true = turned(true)  # its count last, a form of its own: the same words, the row varied
        good = true if true and (free(true) or rich(checked, true)) else ""
        if not good:
            safe = list(enumerate(safe_reasons(entry, history)))
            options = [((used.get(form, 0) if form else 0) if request is None else 0, index, text)
                       for index, (form, text) in safe if free(text)]
            if options:
                good = min(options)[2]
            elif true and new(true):
                good = true  # a true reason of a form used up, rather than a safe one of a form used up
            else:
                good = next((text for _, (_, text) in safe if new(text)), "")  # rather than none
        if good:
            form = pattern(good)
            if form:
                used[form] = used.get(form, 0) + 1
            for title in _watched_in(good, history):
                named[title] = named.get(title, 0) + 1
            said.add(plain(good))
        kept.append((entry, good))
    return kept


def _watched_in(reason, history):
    return [seen["title"] for seen in history or () if seen.get("title") and "«{}»".format(seen["title"]) in reason]


# ----- the singular -------------------------------------------------------------------------------

# kodyfin speaks to the viewer in the singular, tú, never vosotros (the user's rule, 30 November 2026).
# The plural's words and verbs, as a reason, a row's name or a recap may say them, with their tú: the
# preterite, the imperfect and the conditional turn by their ending instead (SINGULAR_ENDINGS)
SINGULAR = {
    "os": "te", "vosotros": "tú", "vosotras": "tú", "vuestro": "tu", "vuestra": "tu", "vuestros": "tus",
    "vuestras": "tus",
    "habéis": "has", "hayáis": "hayas", "sois": "eres", "seáis": "seas", "estáis": "estás", "estéis": "estés",
    "tenéis": "tienes", "tengáis": "tengas", "podéis": "puedes", "podáis": "puedas", "queréis": "quieres",
    "queráis": "quieras", "sabéis": "sabes", "vais": "vas", "vayáis": "vayas", "veis": "ves", "veáis": "veas",
    "hacéis": "haces", "dais": "das", "decís": "dices", "venís": "vienes", "seguís": "sigues", "volvéis": "vuelves",
    "buscáis": "buscas", "miráis": "miras", "dejáis": "dejas", "quedáis": "quedas", "pasáis": "pasas",
    "disfrutáis": "disfrutas", "recordáis": "recuerdas", "conocéis": "conoces",
    "veréis": "verás", "tendréis": "tendrás", "podréis": "podrás", "querréis": "querrás", "sabréis": "sabrás",
    "habréis": "habrás", "haréis": "harás", "diréis": "dirás", "pasaréis": "pasarás", "disfrutaréis": "disfrutarás",
    "reiréis": "reirás", "recordaréis": "recordarás",
    "haceros": "hacerte", "engancharos": "engancharte", "encantaros": "encantarte", "gustaros": "gustarte",
    "sorprenderos": "sorprenderte", "dejaros": "dejarte", "atraparos": "atraparte", "recordaros": "recordarte",
}
SINGULAR_ENDINGS = (("steis", "ste"), ("abais", "abas"), ("íais", "ías"))  # visteis, estabais, habíais
# Words that end as a plural verb but are none: a verb of the plural not known here leaves a text whole
NOT_VERBS = {"samuráis", "bonsáis", "jerséis", "espráis", "país", "parís", "anís"}
_QUOTED = re.compile(r"«[^«»]*»|\"[^\"]*\"|“[^”]*”")  # a title, a character's words: as written
_LETTERS = re.compile(r"[^\W\d_]+")
_OPENERS = ".!?¿¡…:;—–(\"«“"  # after these a word starts a sentence of its own
_WITH_YOU = re.compile(r"\b([Cc])on vosotr(?:os|as)\b")
_TO_YOU = re.compile(r"\b(para|a|de|en|sin|por|sobre|hacia|desde|hasta|ante|tras) vosotr(?:os|as)\b", re.I)
_THE_YOURS = re.compile(r"\b(el|la|lo|los|las) vuestr(o|a|os|as)\b", re.I)


def _cased(old, new):
    return new[:1].upper() + new[1:] if old[:1].isupper() else new


def _singular_stretch(stretch, opens):
    """A stretch of text outside quotes in the singular, or None when it holds a verb of the plural
    not known here. opens: the stretch begins a sentence."""
    stretch = _WITH_YOU.sub(lambda match: match.group(1) + "ontigo", stretch)
    stretch = _TO_YOU.sub(lambda match: match.group(1) + " ti", stretch)
    stretch = _THE_YOURS.sub(lambda match: match.group(1) + " tuy" + match.group(2).lower(), stretch)
    unknown = []

    def word(match):
        found = match.group(0)
        lower = found.lower()
        before = stretch[:match.start()].rstrip()
        if found.isupper() and len(found) > 1:
            return found  # a word in capitals: an acronym ("OS")
        if found[:1].isupper() and not (before[-1:] in _OPENERS if before else opens):
            return found  # a name mid-sentence ("Os Mutantes")
        if lower in SINGULAR and lower.startswith("vuestr") and not re.match(r"\s+[^\W\d_]", stretch[match.end():]):
            new = "tuy" + lower[6:]  # "es vuestra": "es tuya"
        elif lower in SINGULAR:
            new = SINGULAR[lower]
        else:
            new = next((lower[:-len(old)] + ending for old, ending in SINGULAR_ENDINGS
                        if lower.endswith(old) and len(lower) > len(old) + 1), None)
        if new is None:
            if lower.endswith(("áis", "éis", "ís")) and lower not in NOT_VERBS:
                unknown.append(found)
            return found
        return _cased(found, new)
    turned = _LETTERS.sub(word, stretch)
    return None if unknown else turned


def singular(text):
    """A text that speaks to the viewer in the plural, in the singular: "Porque visteis «X»" ->
    "Porque viste «X»", "Si os gustó" -> "Si te gustó", "La mejor nota de 2019 que tenéis" -> "… que
    tienes", "Lo dejasteis cuando…" -> "Lo dejaste cuando…", "para vuestras tardes" -> "para tus
    tardes", "con vosotros" -> "contigo". Whole words, outside «» and quotes; a capitalised word mid-
    sentence is a name and stays. A text with a verb of the plural not known here ("No os perdáis")
    stays whole rather than half turned; one in the singular comes back as it was."""
    text = text or ""
    parts, last = [], 0
    for match in _QUOTED.finditer(text):
        parts += [(text[last:match.start()], False), (match.group(0), True)]
        last = match.end()
    parts.append((text[last:], False))
    said = ""
    for part, quoted in parts:
        if part and not quoted:
            before = said.rstrip()
            part = _singular_stretch(part, not before or before[-1] in _OPENERS)
            if part is None:
                return text
        said += part
    return said
