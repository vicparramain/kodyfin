"""AI recommendations with Google's Gemini API (spec: AI recommendations).

Gemini is asked through Client.generate() and a JSON schema for its answer:
- Elegidas para ti, a daily row of Inicio: from the daily scoring's best unwatched titles,
  Gemini picks about 15 and writes a short reason for each ("Porque te encantó Arcane");
- in the same request, a reason for each of today's carousel picks, and 2 or 3 themed rows,
  Netflix's micro-genres, each a name and 10 to 15 titles (kodyfin.themes);
- Dime qué te apetece, Buscar's AI mode: up to 20 available titles for what the user typed or
  said, each with its reason.

What is sent is what the user approved, and nothing else: the title, year, genres and type
(film or series) of about 50 titles the household finished or rated lately, with the rating
where there is one (Me encanta, Me gusta, No me gusta, or Trakt's), and the director or actor a
candidate shares with one of them; the same fields of the candidates, and for those that get a
reason their card from the server's metadata (kodyfin.reasons: runtime or seasons and episodes,
TMDb's rating, director or creator and three actors, the country, the premise in a sentence, the
links to what was watched); the names Gemini gave the last days' themed rows (so it gives new
ones), and for Buscar the request itself, with titles of the user's services after the server's: their
title, year, type, genres and TMDb rating, and their premise from TMDb's overview (the user's choice of
1 December 2026: outside_entry). Never the server's address, user names, tokens, ids or
file details: candidates go as local numbers (1..N), mapped back here, and whatever number Gemini
gives outside the list is dropped, as only what is on the server may show. Every reason is checked
against what was sent (kodyfin.reasons.settle). Logs name counts, tokens and times, never a title
or a request.

The key travels in the x-goog-api-key header, never in a URL. The model is a setting
(DEFAULT_MODEL). 429 and 503 are retried with back-off within the caller's time budget. The
service's requests take turns (TURN).

Pure: no Kodi imports. The service calls daily() once a day, the plugin ask() from Buscar.
"""

import datetime
import json
import os
import re
import threading
import time
import unicodedata
from collections import namedtuple

from . import discovery, present, reasons

HOST = "generativelanguage.googleapis.com"
API = "/v1beta"
# The fastest model of the free tier (aistudio.google.com/docs/models, 29 November 2026): Gemini 3.5
# Flash-Lite, stable, which thinks minimally by default. The setting may name another.
DEFAULT_MODEL = "gemini-3.5-flash-lite"
# What thinking to ask of a model: the Flash-Lite models think minimally anyway and are left to their
# default; the larger ones think more by default, which costs seconds (thinkingLevel, Gemini 3 on;
# earlier models refuse the field)
THINKING = {"gemini-3.8-flash": "LOW", "gemini-3.6-flash": "MINIMAL", "gemini-4-hydrogen": "LOW",
            "gemini-3-flash-preview": "LOW"}

FILENAME = "ai.json"  # in the plugin's profile, next to discovery.json: written by the service
VERSION = 1

HISTORY = 50  # titles of what the household watched or rated, sent with every request
HISTORY_RATED = 20  # of which the rated ones, the most recent first, are sure to go
CANDIDATES = 60  # Elegidas para ti chooses among these...
CHOSEN = 15  # ...about this many
SERIES_SHARE = 0.3  # at least this share of the candidates are series, when there are
PER_GENRE = 8  # at most this many candidates led by one genre
ASK_CANDIDATES = 150  # Dime qué te apetece: titles sent with a request
# A short one: its runtime, which the index lacks, is asked of the server for this many of the likeliest
# (Client.facts, with their cards), and a film of up to SHORT_FILM minutes or a series of episodes up to
# SHORT_EPISODE kept: "corta" as the reasons' check reads it too (kodyfin.reasons).
SHORT_POOL = 300
SHORT_CHUNK = 100  # ids a request, the requests at once
SHORT_FILM = reasons.SHORT_FILM
SHORT_EPISODE = reasons.SHORT_EPISODE
# With a length the request sets (Wish.minutes), a film under this many minutes is a short subject, left out
# ("de menos de una hora" brought a 9-minute short among three picks for the evening, 2 December 2026)
SHORT_SUBJECT = 40
ASK_HISTORY = 30  # and of the history, only the most recent
ASK_LIMIT = 20  # titles it answers at most
# Buscar's request with titles of the user's services after the server's candidates: of those, chosen apart
# («servicios», ASK_THEIRS at most), as among 150 of the server's Gemini filled its 20 with them alone (two live
# requests of 1 December 2026, with and without the premises)
ASK_THEIRS = 6
REQUEST_LIMIT = 200  # characters of a request
REASON_LIMIT = 70  # characters a reason keeps at most; the plugin cuts it to its lines
GENRES_SENT = 3  # genres per title

# The ratings a title may carry in the history, as the three buttons name them (kodyfin.ratings)
RATING_WORDS = {"love": "Me encanta", "up": "Me gusta", "down": "No me gusta"}
KIND_WORDS = {"Movie": "película", "Series": "serie"}

# Words a reason may not hold: the UI never says "servidor" (the user's rule), and the rest give
# away how the list was made
BANNED = re.compile(r"servidor|cat[aá]logo|candidat|\blista\b|\bn[uú]mero\b", re.I)

# Time budgets, in seconds: the daily pass can wait for a busy Gemini; Buscar cannot
DAILY_BUDGET = 60.0
ASK_BUDGET = 12.0
DAILY_TIMEOUT = 45
ASK_TIMEOUT = 10
BACKOFF = (1.0, 3.0, 8.0)  # waits between tries after a 503 or a 500, while the budget lasts


# Why Gemini gave nothing
KEY, QUOTA, BUSY, REGION, BLOCKED, ANSWER, NETWORK, MODEL, REQUEST = (
    "key", "quota", "busy", "region", "blocked", "answer", "network", "model", "request")


class AiError(Exception):
    """Gemini gave no answer. kind: KEY (the key is refused: wrong, expired or not allowed), QUOTA
    (429: the free tier's limit; retry_after in seconds when Google says, daily when it is the day's
    quota), BUSY (500, 503, 504 after the tries), REGION (the free tier is not offered where the
    request comes from), BLOCKED (Google blocked the prompt or the answer), ANSWER (not the JSON
    asked for), NETWORK, MODEL (no such model) or REQUEST (Google refused the request: a bug here).
    The message never holds the key."""

    def __init__(self, kind, message, status=None, retry_after=None, daily=False):
        super().__init__(message)
        self.kind, self.status, self.retry_after, self.daily = kind, status, retry_after, daily


TURN_GAP = 4.0  # seconds from the end of one of the service's requests to the start of the next
TURN_WAIT = 10.0  # the longest a turn waits for its time; a longer wait is Google's 429, said at once


class Turn(object):
    """The service's turn to ask Gemini (TURN): the daily pass (kodyfin.ai.daily), the translation of
    subtitles (kodyfin.aisubs) and the recaps (kodyfin.recap) share the user's key and the free
    tier's quota per minute, so each holds the turn around its request (`with ai.TURN:`): one
    request at a time in the interpreter, TURN_GAP seconds after the last one ended (fifteen a
    minute at most); a per-minute 429 that ends a turn holds the next ones back for Google's wait,
    and a turn that would wait longer than TURN_WAIT raises that 429 at once (an AiError QUOTA with
    the seconds left), so no thread sleeps long. Buscar, in the plugin's interpreter, never takes
    it: a question goes at once. clock and sleep: for tests."""

    def __init__(self, gap=TURN_GAP, wait=TURN_WAIT, clock=None, sleep=None):
        self._lock = threading.Lock()
        self.gap, self.wait = gap, wait
        self.clock = clock or time.monotonic
        self.sleep = sleep or time.sleep
        self.next_at = None  # when the next turn may start (the clock's time), None: at once

    def locked(self):
        return self._lock.locked()

    def __enter__(self):
        self._lock.acquire()
        left = (self.next_at - self.clock()) if self.next_at is not None else 0.0
        if left > self.wait:
            self._lock.release()
            raise AiError(QUOTA, "the service's turn: Google's minute quota, {:.0f} s more".format(left), 429, left)
        if left > 0:
            self.sleep(left)
        return self

    def __exit__(self, kind, error, trace):
        moment = self.clock()
        later = moment + self.gap
        if isinstance(error, AiError) and error.kind == QUOTA and not error.daily and error.retry_after:
            later = max(later, moment + error.retry_after)
        self.next_at = later if self.next_at is None else max(self.next_at, later)
        self._lock.release()
        return False


TURN = Turn()


# data: the parsed JSON; usage: {"prompt", "output", "thoughts", "total"} tokens; seconds: from the
# first try to the answer, waits included; tries: how many requests it took; model: Google's version
Answer = namedtuple("Answer", "data usage seconds tries model")


def key_mark(key):
    """A short mark of the key the picks were made with, so a new key makes them again."""
    return discovery.key_mark((key or "").strip())


def thinking_for(model):
    return THINKING.get(model)


class Client(object):
    """Gemini's REST API with the user's own key. transport(method, target, headers, body) ->
    (status, headers, body bytes), for tests; HTTPS by default. One kept-alive connection, so a
    client is not for several threads at once. sleep and clock: for tests."""

    def __init__(self, key, model=None, timeout=DAILY_TIMEOUT, transport=None, sleep=None, clock=None):
        self.key = (key or "").strip()
        self.model = (model or "").strip() or DEFAULT_MODEL
        self.timeout = timeout
        self.transport = transport or self._https
        self.sleep = sleep or time.sleep
        self.clock = clock or time.monotonic
        self._connection = None
        self.requests = 0

    def close(self):
        if self._connection:
            self._connection.close()
            self._connection = None

    def _https(self, method, target, headers, body):
        import http.client
        for attempt in (0, 1):
            reused = self._connection is not None
            if not reused:
                self._connection = http.client.HTTPSConnection(HOST, timeout=self.timeout)
            try:
                self._connection.request(method, target, body=body, headers=headers)
                response = self._connection.getresponse()
                data = response.read()
            except (http.client.HTTPException, OSError) as error:
                self.close()
                if reused and attempt == 0:
                    continue  # the kept connection had closed meanwhile: once more on a new one
                raise AiError(NETWORK, "{} {}: {}".format(method, target.split("?")[0], error)) from error
            if response.will_close:
                self.close()
            return response.status, {name.lower(): value for name, value in response.getheaders()}, data

    def call(self, method, path, body=None):
        """One request to API + path; the answer's JSON, or AiError by Google's error."""
        headers = {"x-goog-api-key": self.key, "Accept": "application/json", "User-Agent": "kodyfin"}
        data = None
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
        self.requests += 1
        status, answer_headers, raw = self.transport(method, API + path, headers, data)
        try:
            answer = json.loads(raw.decode("utf-8")) if raw else {}
        except ValueError:
            answer = None
        if status >= 400:
            raise error_of(status, answer if isinstance(answer, dict) else {}, answer_headers, path)
        if not isinstance(answer, dict):
            raise AiError(ANSWER, "{} {}: not JSON".format(method, path))
        return answer

    def model_info(self):
        """The model as Google describes it: name, version, token limits, supported methods."""
        return self.call("GET", "/models/{}".format(self.model))

    def models(self):
        """Every model the key may use: [{"name", "supportedGenerationMethods", ...}]."""
        found, token = [], None
        while True:
            answer = self.call("GET", "/models?pageSize=100" + ("&pageToken=" + token if token else ""))
            found.extend(answer.get("models") or [])
            token = answer.get("nextPageToken")
            if not token:
                return found

    def check_key(self):
        """True when Google takes the key for the model (Ajustes asks as the key is typed), False when
        it refuses it; AiError for anything else (no network, another region, no such model). Reading
        the model's description spends no quota."""
        try:
            self.model_info()
            return True
        except AiError as error:
            if error.kind == KEY:
                return False
            raise

    def generate(self, system, prompt, schema, max_output=2048, budget=DAILY_BUDGET, temperature=None):
        """Ask the model with its answer as JSON of the schema. Returns an Answer; AiError when there
        is none. A 503 or 500 is tried again after BACKOFF's waits, and a per-minute 429 after the
        wait Google names, while the budget (seconds) lasts. temperature: the model's own (1.0 for
        Gemini 3) unless given; the recaps ask for less, to keep to the text (kodyfin.recap)."""
        config = {"responseFormat": {"text": {"mimeType": "APPLICATION_JSON", "schema": schema}},
                  "maxOutputTokens": max_output}
        if temperature is not None:
            config["temperature"] = temperature
        level = thinking_for(self.model)
        if level:
            config["thinkingConfig"] = {"thinkingLevel": level}
        # store: false keeps the request out of the project's logs, should the user turn billing on
        body = {"systemInstruction": {"parts": [{"text": system}]},
                "contents": [{"role": "user", "parts": [{"text": prompt}]}],
                "generationConfig": config, "store": False}
        started = self.clock()
        tries = 0
        while True:
            tries += 1
            try:
                answer = self.call("POST", "/models/{}:generateContent".format(self.model), body)
                break
            except AiError as error:
                left = budget - (self.clock() - started)
                if error.kind in (BUSY, NETWORK) and tries <= len(BACKOFF):
                    import random  # a retry only: the rows that read ai.json never need it
                    wait = BACKOFF[tries - 1] * (0.8 + 0.4 * random.random())
                elif error.kind == QUOTA and not error.daily and error.retry_after is not None and tries == 1:
                    wait = error.retry_after + 0.5
                else:
                    raise
                if wait > left:
                    raise
                self.sleep(wait)
        seconds = self.clock() - started
        return Answer(parse_answer(answer), usage_of(answer), seconds, tries, answer.get("modelVersion") or self.model)


def _duration(text):
    """Google's "17s" or "0.5s" as seconds, or None."""
    match = re.match(r"^\s*(\d+(?:\.\d+)?)s\s*$", str(text or ""))
    return float(match.group(1)) if match else None


def error_of(status, answer, headers=None, path=""):
    """The AiError for an error answer of Google's API (google.rpc.Status in "error")."""
    error = (answer or {}).get("error") or {}
    state = error.get("status") or ""
    message = error.get("message") or ""
    details = error.get("details") or []
    reasons = {detail.get("reason") for detail in details if isinstance(detail, dict)}
    where = "{}: HTTP {} {}".format(path.split("?")[0], status, state).strip()
    if status == 429:
        retry = None
        daily = False
        for detail in details:
            if not isinstance(detail, dict):
                continue
            if str(detail.get("@type", "")).endswith("RetryInfo"):
                retry = _duration(detail.get("retryDelay"))
            for violation in detail.get("violations") or []:
                if "PerDay" in str(violation.get("quotaId") or "") + str(violation.get("quotaMetric") or ""):
                    daily = True
        if retry is None:
            retry = _duration(((headers or {}).get("retry-after") or "") + "s")
        quota = [violation.get("quotaId") for detail in details if isinstance(detail, dict)
                 for violation in detail.get("violations") or [] if violation.get("quotaId")]
        return AiError(QUOTA, where + (" " + ", ".join(quota) if quota else ""), status, retry, daily)
    if status in (500, 502, 503, 504):
        return AiError(BUSY, where, status)
    if status in (401, 403) or reasons & {"API_KEY_INVALID", "API_KEY_SERVICE_BLOCKED", "API_KEY_EXPIRED"} \
            or "api key" in message.lower():
        return AiError(KEY, where, status)
    if state == "FAILED_PRECONDITION" or "location is not supported" in message.lower() \
            or "not available in your country" in message.lower():
        return AiError(REGION, where, status)
    if status == 404:
        return AiError(MODEL, where, status)
    return AiError(REQUEST, where + (": " + message[:200] if message else ""), status)


def parse_answer(answer):
    """The JSON the model wrote, from a generateContent answer. AiError BLOCKED when Google blocked
    the prompt or the answer, ANSWER when it is not whole JSON."""
    feedback = (answer.get("promptFeedback") or {}).get("blockReason")
    if feedback:
        raise AiError(BLOCKED, "prompt blocked: {}".format(feedback))
    candidates = answer.get("candidates") or []
    if not candidates:
        raise AiError(ANSWER, "no candidates")
    first = candidates[0]
    reason = first.get("finishReason") or ""
    parts = ((first.get("content") or {}).get("parts")) or []
    text = "".join(part.get("text") or "" for part in parts if not part.get("thought"))
    if reason not in ("STOP", "MAX_TOKENS", "") and not text:
        raise AiError(BLOCKED, "answer stopped: {}".format(reason))
    try:
        data = json.loads(text)
    except ValueError as error:
        raise AiError(ANSWER, "not JSON ({}, {} characters)".format(reason or "no reason", len(text))) from error
    if not isinstance(data, dict):
        raise AiError(ANSWER, "not an object")
    return data


def usage_of(answer):
    usage = answer.get("usageMetadata") or {}
    return {"prompt": usage.get("promptTokenCount") or 0, "output": usage.get("candidatesTokenCount") or 0,
            "thoughts": usage.get("thoughtsTokenCount") or 0, "total": usage.get("totalTokenCount") or 0}


def check_key(key, model=None, timeout=10):
    """For Ajustes and the setup wizard: "ok" when Google takes the key, "refused" when it does not,
    "unreachable" when Google cannot be reached or answers with something else (another region, no
    such model). Spends no quota."""
    client = Client(key, model, timeout=timeout)
    try:
        return "ok" if client.check_key() else "refused"
    except AiError:
        return "unreachable"
    finally:
        client.close()


# ----- what is sent ---------------------------------------------------------------------

def plain(text):
    """'¡Vámonos, Peña!' -> 'vamonos pena': no case, accents or punctuation."""
    decomposed = unicodedata.normalize("NFKD", text or "")
    stripped = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    return " ".join(re.sub(r"[\W_]+", " ", stripped.casefold()).split())


def title_entry(title, copy_id=None, first=()):
    """What may be said of a title: its name without a year in it, its year, its type and its first
    genres in Spanish (kodyfin.discovery's names), those in first before the rest."""
    name, year = present.clean_title(title.name, title.year)
    genres = [name_ for name_ in title.genres if name_ in first] + [name_ for name_ in title.genres
                                                                     if name_ not in first]
    entry = {"title": " ".join((name or "").split()), "year": year or None, "kind": title.kind,
             "genres": genres[:GENRES_SENT], "key": title.key}
    if copy_id:
        entry["id"] = copy_id
    return entry


def outside_entry(found):
    """A title of the user's services (kodyfin.outside) among the themed rows' candidates, after the
    server's: in the prompt only its title, year, type, genres and TMDb rating (describe's "score"), as
    for any title, and for Buscar's request its premise too (kodyfin.searchservices.premise, from TMDb's
    overview: the user's choice of 1 December 2026), which only Buscar's entries carry; the card the plugin
    shows travels beside them in the input ("card"), never sent. Its key and id are its type and TMDb id
    ("Movie:603"), which no copy of the server has."""
    key = "{}:{}".format(found["kind"], found["tmdb"])
    entry = {"title": " ".join((found.get("title") or "").split()), "year": found.get("year") or None,
             "kind": found["kind"], "genres": list(found.get("genres") or [])[:GENRES_SENT], "key": key, "id": key,
             "card": found}
    if found.get("rating"):
        entry["score"] = round(float(found["rating"]), 1)
    if found.get("premise"):
        entry["premise"] = found["premise"]
    return entry


def line(entry, number=None, rating=None, facts=True, linked=()):
    """One title as the prompt names it: "12. Hielo fino (2024) · película · Drama, Suspense", and
    with facts its card (kodyfin.reasons.describe: "98 min · nota 7,3 en TMDb · …"). A history line
    names only its people a candidate's link needs (linked: [(name, role)])."""
    parts = [entry["title"] + (" ({})".format(entry["year"]) if entry.get("year") else ""),
             KIND_WORDS.get(entry.get("kind"), "película")]
    if entry.get("genres"):
        parts.append(", ".join(entry["genres"]))
    if rating:
        parts.append(rating)
    for role in ("director", "creator", "actor"):
        names = [name for name, said in linked if said == role]
        if names:
            parts.append({"director": "dirige ", "creator": "creada por ", "actor": "con "}[role] + ", ".join(names))
    card = reasons.describe(entry) if facts else ""
    if card:
        parts.append(card)
    return ("{}. ".format(number) if number is not None else "- ") + " · ".join(parts)


def rating_word(entry):
    """The rating a history entry carries, as the prompt says it: Me encanta, Me gusta, No me gusta,
    or Trakt's out of 10 when kodyfin's buttons said nothing."""
    if entry.get("rating") in RATING_WORDS:
        return RATING_WORDS[entry["rating"]]
    if isinstance(entry.get("trakt"), int):
        return "Trakt {}/10".format(entry["trakt"])
    return None


def history_sample(catalog, found, rated=None, trakt=None, count=HISTORY, rated_count=HISTORY_RATED, keyed=False):
    """What Gemini is told of the household's taste: the titles they finished or rated, the most
    recent first, the rated ones (kodyfin's three buttons, else Trakt's) sure to go. found:
    discovery.History; rated: {item id: "love", "up" or "down"} (kodyfin.ratings.states_of);
    trakt: [{"kind", "tmdb", "rating", "at"}] while an account is connected. Titles the index
    does not know are left out. keyed: [(title key, entry)], for their people (add_facts)."""
    said, scored, when = {}, {}, {}
    for item_id, rating in (rated or {}).items():
        key = catalog.group_of.get(item_id)
        if key and rating in RATING_WORDS:
            said.setdefault(key, rating)
    for row in trakt or ():
        key = catalog.by_tmdb.get((row.get("kind"), str(row.get("tmdb") or "")))
        if key and isinstance(row.get("rating"), int):
            scored.setdefault(key, row["rating"])
            if row.get("at"):
                when.setdefault(key, discovery.EPOCH + datetime.timedelta(seconds=row["at"]))
    for key, moment in found.finished.items():
        if moment and (key not in when or moment > when[key]):
            when[key] = moment
    oldest = datetime.datetime.min

    def recent(keys):
        return sorted(keys, key=lambda key: (when.get(key) or oldest, key), reverse=True)

    rated_keys = recent(set(said) | set(scored))[:rated_count]
    rest = [key for key in recent(found.finished) if key not in rated_keys]
    chosen = recent(rated_keys + rest[:max(0, count - len(rated_keys))])
    sample = []
    for key in chosen:
        entry = title_entry(catalog.titles[key])
        entry.pop("key")
        if key in said:
            entry["rating"] = said[key]
        elif key in scored:
            entry["trakt"] = scored[key]
        sample.append((key, entry) if keyed else entry)
    return sample


def _score(catalog, profile, found, day, boosted, taken, skip, allow):
    """[(score, key)], the best first: the daily scoring (kodyfin.discovery's, De tus géneros' and
    ¿No sabes qué ver?'s) of the titles never begun, well rated and matching the user's genres,
    without those rated No me gusta."""
    return [(score, key) for score, key in discovery._by_taste(catalog, profile, found, day, boosted, taken, allow,
                                                              skip) if key not in found.disliked]


def varied(catalog, profile, scored, count, per_genre=PER_GENRE, series_share=SERIES_SHARE):
    """count keys of scored ([(score, key)], best first), at most per_genre led by one genre and,
    when there are enough, a series_share of series, so Gemini has films and series to choose from.
    Should the limits leave room, the best of the rest fill it."""
    return varied_by(scored, count, per_genre, series_share, lambda key: catalog.titles[key].kind == "Series",
                     lambda key: discovery.lead_genre(profile, catalog.titles[key].genres))


def varied_by(scored, count, per_genre, series_share, is_series, lead_of):
    """varied(), each title's kind and lead genre told by is_series(key) and lead_of(key) (Buscar's
    prepared pool has them worked out: kodyfin.searchpool)."""
    series_wanted = min(int(count * series_share), sum(1 for _, key in scored if is_series(key)))
    keys, led, series = [], {}, 0
    for _, key in scored:
        if len(keys) >= count:
            break
        serial = is_series(key)
        if not serial and count - len(keys) <= series_wanted - series:
            continue  # the room left is the series'
        lead = lead_of(key)
        if led.get(lead, 0) >= per_genre:
            continue
        led[lead] = led.get(lead, 0) + 1
        keys.append(key)
        series += serial
    if len(keys) < count:
        chosen = set(keys)
        keys += [key for _, key in scored if key not in chosen][:count - len(keys)]
    return keys


def add_facts(catalog, entries, history, facts, anime=(), shown=None, mini=()):
    """The cards of the titles that get a reason (entries: title_entry()'s with an id) and the people
    of the history's (history: [(title key, entry)]), from the server: facts(ids) gives its items with
    kodyfin.jellyfin.FACT_FIELDS and People. Then the links between them (kodyfin.reasons.link), the
    TMDb rating the index has, and the best rated of its year. anime and mini: the title keys with a
    copy in an anime or a miniseries library; shown(key): the copy to ask about for a history title."""
    shown = shown or (lambda key: catalog.shown_copy(key, False))
    best = reasons.best_of_year(catalog.titles, discovery.credible)
    asked = list(dict.fromkeys([entry["id"] for entry in entries if entry.get("id")]
                               + [shown(key) for key, _ in history]))
    items = {item.get("Id"): item for item in facts(asked) or () if item.get("Id")} if asked else {}
    cards = {}
    for entry in entries:
        title = catalog.titles.get(entry.get("key"))
        if title is None:
            continue
        item = items.get(entry.get("id"))
        cards[entry["id"]] = reasons.facts_of(item, title.genres, entry["key"] in anime) if item else {}
        reasons.attach(entry, cards[entry["id"]])
        score = discovery.credible(title.rating)
        if score:
            entry["score"] = round(score, 1)
        if best.get((title.kind, title.year)) == title.key:
            entry["best"] = True
        if title.kind == "Series" and title.key in mini:
            entry["mini"] = True
    for key, entry in history:
        item = items.get(shown(key))
        card = reasons.facts_of(item, catalog.titles[key].genres) if item else {}
        for field in ("directors", "creators", "cast"):
            if card.get(field):
                entry[field] = card[field]
    reasons.link(entries, [entry for _, entry in history], cards)
    return entries


def daily_input(catalog, found, profile, day, now, boosted=(), taken=(), skip=(), rated=None, trakt=None,
                picks=(), shown=None, count=CANDIDATES, uhd=None, facts=None, anime=(), mini=()):
    """What the daily pass knows before it asks (the service keeps it in ai.json, so a retry needs no
    new rows): the history sample, the candidates for Elegidas para ti (the best of the daily scoring
    the other rows left, never begun, never disliked, in a library the recommendation rows take, else
    any shown), the themed rows' further candidates ("more", kodyfin.themes.pool; none but from those
    libraries), today's carousel picks ([(key, the copy its card shows)]), what the other rows show
    ("elsewhere", title keys: a themed row carried to another day leaves them out), and for Buscar's
    AI mode what to leave out (begun or disliked) and the taste profile. shown(key, strict): the copy
    a card shows; uhd(key): whether a title has a 4K copy, for the badge ("4k", never sent). With
    facts (add_facts'), the candidates and the picks get their cards and the history its people;
    anime and mini: the title keys of the anime and the miniseries libraries."""
    from . import themes
    shown = shown or (lambda key, strict: catalog.shown_copy(key, strict))
    uhd = uhd or (lambda key: False)
    taken, skip = set(taken), set(skip)
    strict = True
    scored = _score(catalog, profile, found, day, boosted, taken, skip, discovery.eligible)
    if len(scored) < CHOSEN:
        strict = False
        scored = _score(catalog, profile, found, day, boosted, taken, skip, discovery.visible)
    keys = varied(catalog, profile, scored, count)
    candidates = [title_entry(catalog.titles[key], shown(key, strict)) for key in keys]
    more = [title_entry(catalog.titles[key], shown(key, True))
            for key in (themes.pool(catalog, profile, scored, keys) if strict else ())]
    picks = [title_entry(catalog.titles[key], copy_id) for key, copy_id in picks if key in catalog.titles]
    history = history_sample(catalog, found, rated, trakt, keyed=True)
    if facts:
        add_facts(catalog, candidates + picks, history, facts, set(anime), lambda key: shown(key, False), set(mini))
    return {
        "day": day.isoformat(),
        "made": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "history": [entry for _, entry in history],
        "candidates": candidates,
        "more": more,
        "picks": picks,
        "4k": [entry["id"] for entry in candidates + more + picks if uhd(entry["key"])],
        "elsewhere": sorted(taken | skip),
        "started": sorted(found.started),
        "disliked": sorted(found.disliked),
        "profile": {name: round(weight, 3) for name, weight in profile.items()},
    }


# ----- the prompts ------------------------------------------------------------------------

SYSTEM_RULES = """Recomiendas películas y series en kodyfin, la app con la que se ve la tele en una casa de España. Escribes los motivos como un amigo que sabe mucho de cine y series: concretos, variados y honestos.
Reglas:
1. {first}
2. Escribe en español de España y habla de tú, en singular, a quien ve la tele («te», «tu»), nunca en plural («os», «vuestro»).
3. Cada motivo es una frase corta y natural, sin punto final, del largo que pide cada tarea.
4. Cada motivo da un gancho concreto de su título, sacado de su ficha. Los mejores: un vínculo con algo que vio (la misma dirección, alguien del reparto) o lo más llamativo de qué va (un lugar, una situación, un personaje), con tus palabras y en pocas, sin copiar ni resumir la ficha, y si cabe con el tono o el formato. También valen cuánto dura o cuántos episodios tiene, de dónde es, su nota o que es la mejor valorada de su año, mejor junto a algo de qué va que solos. Cambia de tipo de gancho de un título a otro.
5. Di solo lo que está en los datos: la ficha de cada título y lo que ha visto o valorado. No inventes nada: ni nombres, ni cifras, ni lugares, ni premios, ni críticas. Del argumento, como mucho lo que cuenta «de qué va», sin destripar nada. Nada de «obra maestra», «joya», «imprescindible» ni superlativos.
6. Nunca te limites a nombrar géneros, el tipo o el año («Misterio y ciencia ficción», «Drama de 2021»), ni a decir con otras palabras lo que pide («Terror cortito para esta noche»), ni a prometer sin decir por qué («Te va a encantar», «Perfecta para esta noche»).
7. Varía la forma: ninguna, como «Porque viste …», «Si te gustó …» o «Con …», en más de un tercio de los motivos de una tarea, y ningún título visto en más de dos.
8. Si nombras algo que vio, escríbelo como en lo que ha visto, entre comillas latinas y sin el año («Hielo fino»), nunca el título que recomiendas, y solo si de verdad se parecen. Di «te encantó» solo si lo valoró con Me encanta, «te gustó» con Me gusta o Trakt de 6 a 8, y si no, «viste». No digas cómo lo vivió.
9. Las cifras, como en la ficha y en cifras, no en letras: los minutos, las temporadas y los episodios, el año, la nota de TMDb con su decimal («78 minutos», «12 episodios», «de 2019», «un 7,8 en TMDb»). Los nombres, con sus mayúsculas.
10. No uses las palabras «servidor», «catálogo», «candidato», «lista» ni «número».
Motivos del tipo que buscamos (no los copies):
- Del director de «Hielo fino»
- Con Ana Torres, como en «Orilla Norte»
- Hora y media de tensión en una casa encantada
- Anime corto: 12 episodios
- Un pueblo aislado por la nieve y un secreto
- La mejor nota de 2019 que tienes"""
FIRST_RULE = ("Elige solo entre los títulos numerados que te damos, por su número. No nombres ningún título que no "
              "esté en lo que te damos.")
# Buscar's request may describe a title that is not among them: only «busca» may name it
ASK_FIRST_RULE = ("En «titulos», elige solo entre los títulos numerados que te damos, por su número, y en los motivos "
                  "no nombres ningún título que no esté en lo que te damos. Solo en «busca» puedes nombrar el título "
                  "que describe, aunque no esté.")
SYSTEM = SYSTEM_RULES.format(first=FIRST_RULE)
ASK_SYSTEM = SYSTEM_RULES.format(first=ASK_FIRST_RULE)

HISTORY_HEADING = "Lo que ha visto o valorado hace poco, lo más reciente primero:"
NO_HISTORY = "Aún no ha visto ni valorado nada."
CANDIDATES_HEADING = ("Disponibles y sin ver, con su ficha cuando la hay (duración, temporadas y episodios disponibles, "
                      "nota de TMDb, dirección o creación, reparto, país si no es Estados Unidos, vínculos con lo que "
                      "ha visto y de qué va). El país es de dónde es, no dónde pasa: «terror australiano», no «en "
                      "Australia», salvo que lo diga de qué va:")
PICKS_HEADING = "Hoy, en «¿No sabes qué ver?»:"

CHOSEN_TASK = "«Elegidas para ti»: elige unos {chosen} títulos del 1 al {last} que le vayan a encantar, el mejor primero, variados en géneros y con películas y series si las hay. Para cada uno, un motivo de cuatro a siete palabras (unos 40 caracteres: va en dos líneas bajo el póster) con su gancho concreto."
PICKS_TASK = "«¿No sabes qué ver?»: un motivo para cada título del {first_pick} al {last_pick}, de 25 a 60 caracteres (una línea junto a su título), con su gancho concreto."
DAILY_TASK = "Tareas:\n- " + CHOSEN_TASK + "\n- " + PICKS_TASK
DAILY_TASK_NO_PICKS = "Tarea: " + CHOSEN_TASK
# With the themed rows (kodyfin.themes.task), whose part follows
DAILY_TASK_THEMES = "Tareas:\n- " + CHOSEN_TASK

ASK_TASK = """Lo que pide: «{request}»

Primero decide qué pide («pide»):
- «titulo» si busca una película o serie concreta que existe: la describe sin saber cómo se llama (su historia, sus personajes, una escena, quién sale, cuándo salió) o da su título. En «busca», di cuál es por lo que sabes del cine y las series, esté o no entre los numerados (no la elijas de ellos solo porque se parezca): su título original («titulo»), su título en España («titulo_es»), su año de estreno y si es película o serie, y en «pista» unas pocas palabras que la distingan de otras parecidas, sin destripar nada. Si lo que describe encaja con varias, da hasta 3, la más conocida primero, y «seguro» en false; «seguro» es true solo si encaja con una sola. En «titulos», elige hasta {similar} de los numerados que se le parezcan, el más parecido primero, con un motivo de cuatro a siete palabras que diga con un dato de su ficha en qué se le parece, sin nombrarla ni hablar de lo que vio.
- «ganas» si dice lo que le apetece ver: un género, un plan, con quién lo verá, algo como otro título. Deja «busca» vacío y «seguro» en false. En «titulos», elige hasta {limit} de los numerados que encajen con lo que pide, el que mejor encaje primero. Cada motivo, de cuatro a siete palabras, une el título a lo que pide con un dato concreto de su ficha (cuánto dura, de qué va, quién sale, de dónde es, su nota) o con algo que vio, sin repetir ni parafrasear la petición: para «algo de miedo cortito», «Hora y media de tensión en una casa encantada», no «Terror cortito para esta noche». Varía cómo empiezan: no todos por la duración ni por los episodios. Si ninguno encaja, no elijas ninguno."""


def _picked(maximum, count):
    """The schema of a list of picks: [{"n": 1..maximum, "motivo": text}], count at most."""
    return {"type": "array", "maxItems": count,
            "items": {"type": "object",
                      "properties": {"n": {"type": "integer", "minimum": 1, "maximum": max(1, maximum)},
                                     "motivo": {"type": "string"}},
                      "required": ["n", "motivo"]}}


def history_block(history, count=HISTORY, linked=None):
    """The history's lines: each title with its rating, and the people a candidate's link names
    (linked: kodyfin.reasons.linked_people's), never the rest of its people."""
    linked = linked or {}
    lines = [line(entry, rating=rating_word(entry), facts=False, linked=linked.get(entry.get("title"), ()))
             for entry in (history or [])[:count]]
    return HISTORY_HEADING + "\n" + ("\n".join(lines) if lines else NO_HISTORY)


def daily_prompt(data, chosen=CHOSEN):
    """(system, prompt, schema) of the daily request: data is daily_input()'s. Candidates are
    numbered 1..N, the themed rows' further ones after them (kodyfin.themes: Elegidas para ti takes
    from the first N, the themes from all), and the picks last."""
    from . import themes
    candidates, picks = data.get("candidates") or [], data.get("picks") or []
    offered = themes.offered(data)
    themed = themes.wanted(data)
    numbered = [line(entry, number) for number, entry in enumerate(offered, 1)]
    parts = [history_block(data.get("history"), linked=reasons.linked_people(candidates + picks)),
             CANDIDATES_HEADING + "\n" + "\n".join(numbered)]
    schema = {"type": "object", "properties": {"elegidas": _picked(len(candidates), chosen + 3)},
              "required": ["elegidas"]}
    told = dict(chosen=min(chosen, len(candidates)), last=len(candidates))
    if picks:
        first = len(offered) + 1
        parts.append(PICKS_HEADING + "\n" + "\n".join(line(entry, number)
                                                    for number, entry in enumerate(picks, first)))
        task = DAILY_TASK.format(first_pick=first, last_pick=first + len(picks) - 1, **told)
        schema["properties"]["motivos"] = _picked(first + len(picks) - 1, len(picks))
        schema["properties"]["motivos"]["items"]["properties"]["n"]["minimum"] = first
        schema["required"].append("motivos")
    else:
        task = (DAILY_TASK_THEMES if themed else DAILY_TASK_NO_PICKS).format(**told)
    if themed:
        task += "\n" + themes.task(data)
        schema["properties"]["temas"] = themes.schema(len(offered))
        schema["required"].append("temas")
    parts.append(task)
    return SYSTEM, "\n\n".join(parts), schema


def clean_reason(text):
    """A short text of the model's (a reason, a clue) as it may show: one line, no quotes around it
    nor a full stop after it, at most REASON_LIMIT characters; "" when it has a banned word or nothing
    left. A «title» at either end keeps its quotes."""
    text = " ".join(str(text or "").split())
    if text.count("«") != text.count("»") or (text.startswith("«") and text.endswith("»") and text.count("«") == 1):
        text = text.strip(" «»")
    text = text.strip(" \"'“”")
    if text.endswith(".") and not text.endswith("..."):
        text = text[:-1].rstrip()
    if not text or BANNED.search(text):
        return ""
    if len(text) > REASON_LIMIT:
        text = text[:REASON_LIMIT].rsplit(" ", 1)[0].rstrip(" ,;:") + "…"
    return text[:1].upper() + text[1:]


# A reason that says the household watched something must name a title of the history: "viste", "te
# gustó", and the plural kodyfin spoke in before (kodyfin.reasons)
WATCHED_WORDS = reasons.WATCHED_WORDS


def plausible(reason, entry, seen):
    """Whether a reason may show: it does not name the title it recommends, and a reason that speaks
    of something watched names a title of the history (seen: their plain names). The model was told
    both; this catches the times it forgets."""
    text = plain(reason)
    own = plain(entry.get("title"))
    if len(own) >= 4 and re.search(r"\b" + re.escape(own) + r"\b", text):
        return False
    if WATCHED_WORDS.search(text):
        return any(name and re.search(r"\b" + re.escape(name) + r"\b", text) for name in seen)
    return True


def numbered(picks, first, entries):
    """[(entry, reason as written)] of the model's picks ([{"n", "motivo"}]) whose number names one
    of entries (numbered from first), each once and in the model's order; anything else is dropped.
    kodyfin.reasons.settle checks the reasons."""
    kept, taken = [], set()
    for pick in picks or ():
        if not isinstance(pick, dict):
            continue
        number = pick.get("n")
        if isinstance(number, float) and number.is_integer():
            number = int(number)
        if not isinstance(number, int) or isinstance(number, bool):
            continue
        place = number - first
        if place < 0 or place >= len(entries) or place in taken:
            continue
        taken.add(place)
        reason = pick.get("motivo")
        kept.append((entries[place], reason if isinstance(reason, str) else ""))
    return kept


# Where a reason shows, as the plugin draws it (router.REASON_BOX and PICK_REASON_BOX, searchwindow's
# AI_REASON): two lines of Inter 19 in 240 px under a poster, one of Inter SemiBold 24 in 1100 px
# beside the carousel's title. A reason that does not fit would lose its end, often its point.
CARD_REASON = ("inter-regular", 19, 240, 2)
PICK_REASON = ("inter-semibold", 24, 1100, 1)


def fits_in(box):
    """fits(reason) for kodyfin.reasons.settle: whether it fits box whole."""
    from . import fit
    font, size, width, lines = box
    return lambda reason: fit.fits(reason, font, size, width, lines)


def daily_result(answer, data, chosen=CHOSEN):
    """What the daily answer gives the plugin: {"chosen": [{"id", "reason"}], "reasons": {pick's
    copy id: reason}, "themes": [{"name", "ids", "keys", "4k", "short"?}]}. The reasons are checked
    against what was sent and varied (kodyfin.reasons.settle): one that fails gives way to one made of
    the title's card, and every carousel pick gets one so when the model gave none. A title of
    Elegidas para ti left without one is left out; the themed rows (kodyfin.themes.read) repeat none
    of its titles."""
    from . import themes
    candidates, picks = data.get("candidates") or [], data.get("picks") or []
    history = data.get("history") or []
    found = reasons.settle(numbered(answer.get("elegidas"), 1, candidates), history,
                           count=min(chosen, len(candidates)), fits=fits_in(CARD_REASON))
    kept = [{"id": entry["id"], "reason": reason} for entry, reason in found if reason][:chosen + 3]
    given = {entry["id"]: reason for entry, reason in numbered(answer.get("motivos"), len(themes.offered(data)) + 1,
                                                               picks)}
    lines = reasons.settle([(entry, given.get(entry["id"], "")) for entry in picks], history,
                           fits=fits_in(PICK_REASON))
    return {"chosen": kept, "reasons": {entry["id"]: reason for entry, reason in lines if reason},
            "themes": themes.read(answer.get("temas"), data, [pick["id"] for pick in kept])}


DAILY_OUTPUT = 4096  # tokens the daily answer may take: Elegidas para ti's reasons and the themes' numbers


def daily(client, data, budget=DAILY_BUDGET):
    """The daily request: (result, answer) of daily_result and the Answer (usage, seconds)."""
    system, prompt, schema = daily_prompt(data)
    answer = client.generate(system, prompt, schema, max_output=DAILY_OUTPUT, budget=budget)
    return daily_result(answer.data, data), answer


# ----- Dime qué te apetece --------------------------------------------------------------

# What a request may say, in the household's words: (words, genres). Words match whole, without
# accents or case, and a word ending in "*" matches as a start ("miedo*" matches miedosa).
GENRE_WORDS = (
    (("miedo", "terror", "susto*", "asust*", "horror", "escalofri*", "zombi*", "fantasma*"), ("Terror",)),
    (("reir", "risa*", "comedia*", "divertid*", "gracios*", "humor"), ("Comedia",)),
    (("romantic*", "romance", "amor", "enamora*"), ("Romance",)),
    (("accion", "tiros", "peleas", "explosiones"), ("Acción",)),
    (("aventura*",), ("Aventura",)),
    (("ciencia ficcion", "sci fi", "scifi", "espacio", "espacial", "futur*", "extraterrestre*", "alien*",
      "robot*"), ("Ciencia ficción",)),
    (("fantasia", "fantastic*", "magia", "magic*", "dragon*", "hechic*"), ("Fantasía",)),
    (("misterio*", "intriga", "detective*", "enigma*"), ("Misterio",)),
    (("suspense", "thriller", "tension", "angustia"), ("Suspense",)),
    (("crimen*", "policiac*", "policia*", "mafia*", "gangster*", "atraco*"), ("Crimen",)),
    (("drama*", "llorar", "emotiv*", "emocionante*", "lagrima*"), ("Drama",)),
    (("documental*",), ("Documental",)),
    (("animacion", "dibujos", "animad*", "anime"), ("Animación",)),
    (("familia*", "familiar*", "ninos", "ninas", "crios", "infantil*", "peques"), ("Familia",)),
    (("guerra*", "belic*", "soldado*"), ("Bélica",)),
    (("historic*", "historia real", "epoca"), ("Historia",)),
    (("musica*", "musical*", "canciones", "conciertos"), ("Música",)),
    (("western*", "vaquer*", "oeste"), ("Western",)),
    # Light: what is not dense nor heavy, most often a comedy (¿Qué vemos?'s "algo ligero")
    (("ligero", "ligera", "ligeros", "ligeras", "ligerit*", "desenfadad*", "para desconectar"), ("Comedia",)),
)
SERIES_WORDS = ("serie", "series", "miniserie*", "temporada*", "capitulo*", "episodio*")
MOVIE_WORDS = ("peli", "pelis", "pelicula*", "film*", "largometraje*", "peliculon*")
SHORT_WORDS = ("corta", "corto", "cortita", "cortito", "cortitas", "cortitos", "rapida", "rapidita",
               "breve", "poco tiempo")
DECADES = {"cincuenta": 1950, "sesenta": 1960, "setenta": 1970, "ochenta": 1980, "noventa": 1990}
OLD_WORDS = ("clasic*", "antigu*", "de siempre")
NEW_WORDS = ("reciente*", "nueva*", "nuevo*", "actual*", "estreno*", "de este ano", "ultim*")

KIDS_WORDS = ("ninos", "ninas", "nino", "nina", "crios", "infantil*", "peques", "pequenos", "chavales")
# A request's other words may name what titles are called ("navideño" finds "Navidad"): their first
# STEM letters, for words of STEM letters or more that say nothing of the sort
STEM = 5
COMMON_WORDS = {"pelicula", "peliculas", "serie", "series", "quiero", "tenga", "tengan", "sobre", "donde", "parecida",
                "parecido", "parecidas", "parecidos", "estilo", "juntos", "juntas", "tarde", "noche", "esta", "ahora",
                "bueno", "buena", "buenas", "buenos", "mucho", "mucha", "poder", "verla", "verlo", "algun", "alguna",
                "alguno", "madre", "padre", "familia", "pareja", "amigos", "cortito", "cortita", "largo", "larga",
                "despues", "antes", "nueva", "nuevo", "antigua", "antiguo", "clasica", "clasico", "reciente",
                "temporada", "capitulo", "capitulos", "episodio", "episodios", "hayamos", "hemos", "visto",
                "vista", "vistos", "vistas", "veamos", "apetece", "menos"}

# A request's wish: kinds ("Movie", "Series" or both), genres wanted, like: the key of a title
# named after "como" (its genres count as wanted), years: (from, to) or None, short: a short one
# wanted (Gemini is told; the index has no runtimes), kids: for children, so the children's
# libraries come in (rows.DISCOVERY_SKIP), which otherwise stay out, as in the recommendation rows;
# words: stems of its other words, for titles named so; countries: those its nationalities name
# (kodyfin.reasons.countries_in), whose titles Buscar's prepared pool puts first (kodyfin.searchpool);
# minutes: the longest a film or a series' episode may run, when the request says so (minutes_in)
Wish = namedtuple("Wish", "kinds genres like years short kids words countries minutes", defaults=((), (), None))

# A length the request sets ("de menos de una hora", "hora y media como mucho", "unos 90 minutos"): the
# longest a film, or a series' episode, may run. Said with a bound (UNDER) it is the limit; said loosely
# ("algo de media hora") a tenth more; "más de una hora" sets none. Its words name no title.
DURATIONS = (("tres cuartos de hora", 45), ("una hora y media", 90), ("una hora y cuarto", 75), ("hora y media", 90),
             ("hora y cuarto", 75), ("media hora", 30), ("una hora", 60), ("1 hora", 60), ("dos horas", 120),
             ("2 horas", 120), ("tres horas", 180), ("3 horas", 180))
UNDER = ("menos de", "como mucho", "como maximo", "maximo", "no mas de", "que no pase de", "que no pasen de", "hasta")
UNDER_AFTER = ("como mucho", "como maximo", "maximo", "o menos", "a lo sumo", "como tope")  # "hora y media como mucho"
_DURATION = re.compile(r"(?:\b(?P<under>{})\s+)?\b(?P<span>{}|(?P<count>\d{{2,3}})\s*min(?:uto)?s?)\b".format(
    "|".join(re.escape(words) for words in UNDER), "|".join(re.escape(words) for words, _ in DURATIONS)))


def minutes_in(text):
    """The longest a title may run for a request (plain text) that says so, in minutes: "de menos de una
    hora" 60, "hora y media como mucho" 90, "algo de media hora" 33; None when it names no length, or only a
    least ("más de una hora")."""
    for match in _DURATION.finditer(text):
        if text[:match.start()].rstrip().endswith(("mas de", "mas que", "minimo", "al menos", "por lo menos")):
            continue
        minutes = int(match.group("count")) if match.group("count") else dict(DURATIONS)[match.group("span")]
        bounded = match.group("under") or text[match.end():].lstrip().startswith(UNDER_AFTER)
        return minutes if bounded else minutes + minutes // 10
    return None
NATION = 4.0  # what a title of a country the request names adds to its score, where its card tells

# TMDb's series genres lack some of its film genres, so the server's series never carry them (on the
# PC's index, 30 November 2026: of 4,834 series, 6 Romance, 2 Terror, 10 Suspense, 3 Música and 3
# Historia), and "series coreanas de amor" found 6 candidates. A series meets a request for one of
# them by what TMDb files such series under (kodyfin.genres names its "Action & Adventure" Acción, its
# "Sci-Fi & Fantasy" Ciencia ficción, its "War & Politics" Bélica, its "Soap" Telenovela), counting
# STAND_IN of the genre, and Gemini judges each from its card. A series met by stand-ins alone goes
# after the titles that carry the genre itself (STAND_IN_TIER: more than a score for rating, taste
# and freshness can make up), unless a country the request names lifts it: a mixed request keeps its
# films, and "algo coreano de amor" brings K-dramas after Korean romance films. Among those, a series
# whose card's premise reads as the genre (SERIES_PREMISE_WORDS) goes above the others, which lose
# UNREAD_TIER besides, and the premise alone lets a series in: of some 108 series whose premise reads
# as horror, 17 ranked among the 150 that "serie de terror" sends by rating, taste and freshness
SERIES_STAND_INS = {
    "Romance": ("Drama", "Telenovela"),
    "Terror": ("Misterio", "Ciencia ficción"),
    "Suspense": ("Misterio", "Crimen"),
    "Aventura": ("Acción",),
    "Fantasía": ("Ciencia ficción",),
    "Historia": ("Bélica", "Documental", "Drama"),
    "Música": ("Documental", "Reality"),
}
STAND_IN = 0.5
STAND_IN_TIER = 2.5
UNREAD_TIER = 2.5

# Words of a premise that read as one of those genres: Spanish, and English for the overviews the
# server left untranslated; plain (kodyfin.ai.plain), "*" ending a stem. Short on purpose: they only
# order the stand-ins, and Gemini judges each title from its card all the same
SERIES_PREMISE_WORDS = {
    "Romance": ("amor", "amores", "enamor*", "romance", "romantic*", "boda*", "novio", "novia", "novios", "novias",
                "noviazgo", "flechazo", "amante*", "matrimonio*", "casarse", "love", "lover*", "wedding*", "marriage",
                "boyfriend*", "girlfriend*", "dating"),
    "Terror": ("terror", "terrorific*", "horror*", "fantasma*", "espiritus", "demonio*", "demoniac*", "diabolic*",
               "poseido", "poseida", "exorcis*", "maldicion*", "zombi*", "vampir*", "hombre lobo", "licantrop*",
               "monstruo*", "criatura*", "sobrenatural*", "paranormal*", "pesadilla*", "aterrador*", "siniestr*",
               "macabr*", "ghost*", "haunt*", "demon", "demons", "demonic", "possessed", "possession", "curse", "curses", "cursed",
               "undead", "werewol*", "monster*", "creature*", "supernatural*", "nightmare*", "terrifying"),
    "Suspense": ("asesin*", "secuestr*", "conspiracion*", "venganza", "thriller", "espia", "espias", "fugitiv*",
                 "rehen*", "chantaj*", "acecha*", "murder*", "killer*", "kidnap*", "conspiracy", "revenge",
                 "spy", "spies", "hostage*", "blackmail*", "stalk*", "assassin*"),
    "Fantasía": ("magia", "magic*", "mago", "magos", "maga", "hechic*", "hechiz*", "bruja*", "brujo*", "dragon*",
                 "hada", "hadas", "elfo*", "mitolog*", "mitic*", "profecia*", "encantamiento*", "superpoder*",
                 "wizard*", "witch*", "sorcer*", "fairy", "fairies", "elf", "elves", "spell", "spells", "realm",
                 "realms", "prophecy", "mythic*", "enchant*", "superpower*"),
    "Aventura": ("aventura*", "expedicion*", "tesoro*", "explorador*", "naufrag*", "travesia*", "pirata", "piratas",
                 "adventure*", "expedition*", "treasure*", "explorer*", "quest", "pirate", "pirates", "journey*"),
    "Historia": ("historic*", "de epoca", "siglo xi", "siglo xii", "siglo xiii", "siglo xiv", "siglo xv", "siglo xvi",
                 "siglo xvii", "siglo xviii", "siglo xix", "siglo xx", "imperio*", "dinastia*", "medieval*",
                 "edad media", "reinado*", "guerra mundial", "monarqu*", "historical", "period drama", "empire*",
                 "dynast*", "reign", "world war"),
    "Música": ("music*", "cancion*", "cantante*", "cantautor*", "concierto*", "rock", "rapero*", "orquesta*",
               "compositor*", "idol*", "song*", "singer*", "concert", "concerts", "orchestra*", "rapper*"),
}


def _words_pattern(words):
    """One regex for a list of plain words: whole words, or stems where a word ends in "*"."""
    return re.compile(r"\b(?:{})".format("|".join(re.escape(word[:-1]) if word.endswith("*")
                                                  else re.escape(word) + r"\b" for word in words)))


_PREMISE_PATTERNS = {genre: _words_pattern(words) for genre, words in SERIES_PREMISE_WORDS.items()}


def premise_genres(premise):
    """The genres series never carry that a premise reads as (SERIES_PREMISE_WORDS), in their order."""
    text = plain(premise)
    return [genre for genre, pattern in _PREMISE_PATTERNS.items() if pattern.search(text)] if text else []


def series_terms(wanted, code=lambda name: name):
    """What a series meets a request's genres by: [(weight, the genre, its stand-ins)] in the order
    wanted ({genre: weight}) lists them; code(name) gives what a title's genres hold (None: none has
    it)."""
    return [(weight, code(name), tuple(found for found in (code(other) for other in SERIES_STAND_INS.get(name, ()))
                                       if found is not None)) for name, weight in wanted.items()]


def series_overlap(terms, genres, read=()):
    """(a series' overlap with the request, whether it carries a genre wanted itself, whether its premise
    reads as one it does not): each genre wanted counts its weight when the series carries it, else
    STAND_IN of it when its premise reads as it or for one of its stand-ins. genres: the series' (names,
    or their codes in one string); read: the genres its premise reads as (premise_genres, the same way)."""
    overlap, itself, by_premise = 0.0, False, False
    for weight, name, stand_ins in terms:
        if name is not None and name in genres:
            overlap += weight
            itself = True
        elif name is not None and name in read:
            overlap += weight * STAND_IN
            by_premise = True
        elif any(other in genres for other in stand_ins):
            overlap += weight * STAND_IN
    return overlap, itself, by_premise


def series_tier(wanted, itself, by_premise):
    """What a series' score loses for how it met the request: nothing when it carries a genre wanted
    (or none is), STAND_IN_TIER when its premise reads as one, else UNREAD_TIER more."""
    if itself or not wanted:
        return 0.0
    return STAND_IN_TIER if by_premise else STAND_IN_TIER + UNREAD_TIER


def series_must(genres):
    """The genres a series must carry one of for a request naming genres: theirs or their stand-ins."""
    return set(genres) | {other for name in genres for other in SERIES_STAND_INS.get(name, ())}


def _has(text, words):
    for word in words:
        if word.endswith("*"):
            if re.search(r"\b" + re.escape(word[:-1]), text):
                return True
        elif re.search(r"\b" + re.escape(word) + r"\b", text):
            return True
    return False


def read_wish(request, titles=None, today=None):
    """What a request says it wants, read locally to narrow the candidates (nothing is sent but the
    request itself). titles: {plain title: key} to find "como <title>"; today: for "reciente"."""
    text = plain(request)
    year = (today or datetime.date.today()).year
    series, movies = _has(text, SERIES_WORDS), _has(text, MOVIE_WORDS)
    kinds = ("Series",) if series and not movies else ("Movie",) if movies and not series else ("Movie", "Series")
    wanted = []
    for words, names in GENRE_WORDS:
        if _has(text, words):
            wanted.extend(name for name in names if name not in wanted)
    like = None
    match = re.search(r"\b(?:como|parecid[oa]s? a|del estilo de|tipo)\s+(.+)$", text)
    if match and titles:
        words = match.group(1).split()
        for end in range(len(words), 0, -1):  # the longest run of words that names a title
            key = titles.get(" ".join(words[:end]))
            if key:
                like = key
                break
    years = None
    decade = re.search(r"\b(?:los|anos|decada de los)\s+(?:anos\s+)?(50|60|70|80|90|cincuenta|sesenta|setenta|"
                       r"ochenta|noventa)\b", text)
    era = re.search(r"\b(sesenter|setenter|ochenter|noventer)\w*", text)
    if decade:
        value = decade.group(1)
        start = DECADES.get(value) or 1900 + int(value)
        years = (start, start + 9)
    elif era:
        start = {"sesenter": 1960, "setenter": 1970, "ochenter": 1980, "noventer": 1990}[era.group(1)]
        years = (start, start + 9)
    elif _has(text, OLD_WORDS):
        years = (1900, year - 30)
    elif _has(text, NEW_WORDS):
        years = (year - 3, year + 1)
    named = set()
    for words, _ in GENRE_WORDS:
        named.update(word.rstrip("*") for word in words)
    minutes = minutes_in(text)
    stems = tuple(sorted({word[:STEM] for word in _DURATION.sub(" ", text).split() if len(word) >= STEM
                          and word not in COMMON_WORDS
                          and not reasons.is_nationality(word)
                          and not any(word.startswith(known) for known in named if len(known) >= 4)}))
    if like:  # the words that named the liked title say nothing more
        stems = tuple(stem for stem in stems if stem not in plain(match.group(1)))
    return Wish(kinds, tuple(wanted), like, years, _has(text, SHORT_WORDS), _has(text, KIDS_WORDS), stems,
                reasons.countries_in(text), minutes)


def base_score(title, profile, this_year):
    """What a title scores for a request whatever it asks (Pool._scored): its rating, the household's
    taste and its freshness, to six decimals: Buscar's prepared pool keeps it ahead as whole millionths
    (kodyfin.searchpool), which read back as the very same number."""
    rating = discovery.credible(title.rating) or 0.0
    quality = max(0.0, min(1.0, (rating - 5.0) / 3.5))
    fresh = max(0.0, min(1.0, 1.0 - (this_year - (title.year or this_year - 30)) / 40.0))
    taste = discovery.match(profile, title.genres) if profile else 0.0
    return round(1.2 * quality + 0.6 * taste + 0.3 * fresh, 6)


class Pool(object):
    """The titles Dime qué te apetece may offer: every title of the server index in a library
    kodyfin shows, but those begun or disliked (the daily pass's record). catalog: a
    discovery.Catalog; started and disliked: title keys; profile: the taste profile. cards: the
    server's items of the copies asked about (fetch), kept for the window's other questions."""

    def __init__(self, catalog, started=(), disliked=(), profile=None, hidden=(), skipped=()):
        self.catalog, self.profile = catalog, profile or {}
        self.hidden, self.skipped = set(hidden), set(skipped)
        self.cards = {}
        self._best = None
        left_out = set(started) | set(disliked)
        self.keys = [key for key, title in catalog.titles.items() if title.visible and key not in left_out]
        self.names, self.words = {}, {}
        for key, title in catalog.titles.items():
            name = plain(present.clean_title(title.name, title.year)[0])
            self.words[key] = name.split()
            if name and (name not in self.names or title.visible):
                self.names[name] = key

    def wish(self, request, today=None):
        return read_wish(request, self.names, today)

    def candidates(self, wish, count=ASK_CANDIDATES):
        """The keys to send for a wish, the likeliest first: of its kinds and years, sharing its
        genres (or the liked title's) when it names any, ranked by how many they share, their
        rating, the household's taste and freshness; varied by genre when it names none."""
        titles = self.catalog.titles
        wanted = {name: 1.0 for name in wish.genres}
        like = titles.get(wish.like) if wish.like else None
        if like:
            for name in like.genres:
                wanted[name] = max(wanted.get(name, 0.0), 0.8)
        kinds = wish.kinds
        if like and len(kinds) == 2:
            kinds = (like.kind,)
        scored = self._scored(wish, wanted, kinds, wish.kids)
        if not scored and not wish.kids:
            scored = self._scored(wish, wanted, kinds, True)
        if wanted:
            return [key for _, key in scored[:count]]
        return self.varied(scored, count, max(PER_GENRE, count // 8), SERIES_SHARE if len(kinds) == 2 else 0.0)

    def varied(self, scored, count, per_genre, series_share):
        return varied(self.catalog, self.profile, scored, count, per_genre, series_share)

    def _scored(self, wish, wanted, kinds, kids):
        """[(score, key)], the best first, of the titles a wish may get; kids: the children's
        libraries too."""
        titles = self.catalog.titles
        this_year = datetime.date.today().year
        terms, must = series_terms(wanted), series_must(wish.genres)  # for a series (SERIES_STAND_INS)
        scored = []
        for key in self.keys:
            title = titles[key]
            if key == wish.like or title.kind not in kinds or not (kids or title.eligible):
                continue
            if wish.years and not (title.year and wish.years[0] <= title.year <= wish.years[1]):
                continue
            tier = 0.0
            if title.kind == "Series":
                overlap, itself, by_premise = series_overlap(terms, title.genres)
                tier = series_tier(wanted, itself, by_premise)
            else:
                overlap = sum(wanted.get(name, 0.0) for name in title.genres)
            if wanted and not overlap:
                continue
            if wish.genres and not (must if title.kind == "Series" else set(wish.genres)) & set(title.genres):
                continue
            named = wish.words and any(word.startswith(stem) for stem in wish.words for word in self.words.get(key, ()))
            score = 1.5 * overlap + base_score(title, self.profile, this_year) + (2.5 if named else 0.0)
            scored.append((score - tier if tier else score, key))
        scored.sort(key=lambda pair: (-pair[0], pair[1]))
        return scored

    def short_only(self, keys, runtimes, count=ASK_CANDIDATES, minutes=None, short=True):
        """The keys of a short wish whose copy shown runs short: runtimes is {copy id: RunTimeTicks},
        as the server gives them for the shown copies (Client.items). A title the server gave no
        runtime for is left out. minutes: a length the request set (Wish.minutes), for a film and a
        series' episode alike, the shorter of it and "corta"'s (short) where both are said."""
        kept = []
        for key in keys:
            ticks = runtimes.get(self.catalog.shown_copy(key, False, self.hidden, self.skipped))
            if not ticks:
                continue
            film = self.catalog.titles[key].kind != "Series"
            limits = [SHORT_FILM if film else SHORT_EPISODE] if short else []
            limit = min(limits + ([minutes] if minutes else []) or [SHORT_FILM])
            if film and minutes and ticks / 600000000.0 < SHORT_SUBJECT:
                continue  # a length asks for an evening's film or episodes, not a short subject
            if ticks / 600000000.0 <= limit:
                kept.append(key)
            if len(kept) >= count:
                break
        return kept

    def shown(self, keys):
        """The copy each key's card shows, for asking the server about them."""
        return [self.catalog.shown_copy(key, False, self.hidden, self.skipped) for key in keys]

    def fetch(self, copies, api):
        """The server's items of these copies with what their cards need (jellyfin.Client.facts,
        without people: the heavy part), those not kept yet, SHORT_CHUNK a request, the requests at
        once. A copy the server leaves out is kept as asked, with nothing."""
        from . import jobs
        missing = [copy for copy in dict.fromkeys(copies) if copy and copy not in self.cards]
        chunks = [missing[start:start + SHORT_CHUNK] for start in range(0, len(missing), SHORT_CHUNK)]
        for found in jobs.each(lambda chunk: api.facts(chunk, people=False), chunks, at_once=len(chunks) or 1):
            for item in found or ():
                if item.get("Id"):
                    self.cards[item["Id"]] = item
        for copy in missing:
            self.cards.setdefault(copy, {})

    def facts(self, key, copy):
        """A title's card (kodyfin.reasons.facts_of) from the server's item of its copy shown, when
        fetched; None otherwise."""
        if self.cards.get(copy):
            return reasons.facts_of(self.cards[copy], self.catalog.titles[key].genres)
        return None

    def short(self, keys, api, minutes=None, short=True):
        """short_only() with the runtimes the server gives (fetch: the cards come with them)."""
        copies = self.shown(keys)
        self.fetch(copies, api)
        return self.short_only(keys, {copy: (self.cards.get(copy) or {}).get("RunTimeTicks") or 0 for copy in copies},
                               minutes=minutes, short=short)

    def entries(self, keys, wish=None):
        """What is sent of each title, the genres the wish names first, with its card when the
        server's item is kept (fetch; kodyfin.reasons.facts_of), its TMDb rating and whether it is
        the best rated of its year."""
        first = set(wish.genres) if wish else ()
        if wish and wish.like and wish.like in self.catalog.titles:
            first = set(first) | set(self.catalog.titles[wish.like].genres)
        if self._best is None:
            self._best = reasons.best_of_year(self.catalog.titles, discovery.credible)
        found = []
        for key in keys:
            title = self.catalog.titles[key]
            copy = self.catalog.shown_copy(key, False, self.hidden, self.skipped)
            entry = title_entry(title, copy, first)
            facts = self.facts(key, copy)
            if facts:
                reasons.attach(entry, facts)
            score = discovery.credible(title.rating)
            if score:
                entry["score"] = round(score, 1)
            if self._best.get((title.kind, title.year)) == key:
                entry["best"] = True
            found.append(entry)
        return found


# Buscar's query field for a query too long for one line of Inter SemiBold 56 (mockups 113 and 114):
# two lines of Inter SemiBold 34 in 496 px
REQUEST_FIELD = ("inter-semibold", 34, 496, 2)
CARET = "|"


def request_shown(text, field=REQUEST_FIELD):
    """A long query as its field shows it, with the caret: one that does not fit its two lines loses
    its start to an ellipsis, so the words being typed stay in sight, as a short query does."""
    from . import fit
    font, size, width, lines = field
    if fit.fits(text + CARET, font, size, width, lines):
        return text + CARET
    while text and not fit.fits(fit.ELLIPSIS + text + CARET, font, size, width, lines):
        text = text[1:]
    return fit.ELLIPSIS + text.lstrip() + CARET


SIMILAR_LIMIT = 10  # titles like the one recognised, at most
GUESSES = 3  # titles Gemini may name for a description it is unsure of
TITLE_LIMIT = 120  # characters of a title Gemini names
KIND_OF = {"pelicula": "Movie", "serie": "Series"}

# A title Gemini recognised in a request: its title in Spain (else the original), its original title,
# the year it came out (None when not plausible), "Movie" or "Series", and a few words of what the
# request said that tell it (a reason, cleaned as one: "" when none is left)
Guess = namedtuple("Guess", "title original year kind clue")
# picks: [{"id", "reason", "entry"}] of the numbered titles (what fits the mood, or what is like the
# title recognised); guesses: [Guess], empty for a mood; sure: Gemini has no doubt of the first
Reply = namedtuple("Reply", "picks guesses sure answer")


# A request for a genre series never carry (SERIES_STAND_INS): its series come filed under others,
# and Gemini, told only their genres, kept 8 of the PC's horror series for "serie de terror", leaving
# out others plainly so (Kingdom, filed as Drama and Misterio)
SERIES_NOTE = ("Las series no llevan nunca {genres} en sus datos: TMDb no {pronoun} da a ninguna, y {filed}. Decide si "
               "una serie es de {either} por lo que sabes de ella y por de qué va, no por los géneros que lleva, y "
               "elige todas las que lo sean y solo esas.")


def _listed(names, last=" o "):
    """«A», «B» o «C»."""
    quoted = ["«{}»".format(name) for name in names]
    return quoted[0] if len(quoted) == 1 else ", ".join(quoted[:-1]) + last + quoted[-1]


def series_note(wish, candidates):
    """The line a request gets when it names genres series never carry, admits series and has some
    among its candidates (SERIES_NOTE, naming what TMDb files such series under), else ""."""
    gaps = [name for name in (wish.genres if wish else ()) if name in SERIES_STAND_INS]
    if not gaps or "Series" not in wish.kinds or not any(entry.get("kind") == "Series" for entry in candidates):
        return ""
    if len(gaps) == 1:
        return SERIES_NOTE.format(genres="el género " + _listed(gaps), pronoun="se lo", either=_listed(gaps),
                                  filed="las archiva como " + _listed(SERIES_STAND_INS[gaps[0]]))
    filed = ", y ".join("las de {} como {}".format(_listed([name]), _listed(SERIES_STAND_INS[name])) for name in gaps)
    return SERIES_NOTE.format(genres="los géneros " + _listed(gaps, " ni "), pronoun="se los",
                              either=_listed(gaps, " o de ").replace("», «", "», de «"), filed="archiva " + filed)


# The last numbered titles are on the user's services (Buscar with them): chosen apart, so the server's never
# crowd them out, and only those that fit
ASK_THEIRS_TASK = ("Los títulos del {first} al {last} no están aquí: están en sus plataformas. En «titulos» elige "
                   "solo del 1 al {mine}, y aparte, en «servicios», hasta {count} del {first} al {last} que encajen "
                   "tan bien como los de «titulos», el que mejor encaje primero, con su motivo como los demás. Si "
                   "ninguno encaja, deja «servicios» vacío.")


def ask_prompt(request, history, candidates, wish=None, limit=ASK_LIMIT, theirs=0):
    """(system, prompt, schema) of a Buscar request: Gemini says whether it describes one title
    («titulo»: which, by its own knowledge, and the numbered titles like it) or a mood («ganas»: the
    numbered titles that fit). wish (read_wish's): a genre series never carry adds series_note. theirs: how
    many of the last candidates are titles of the user's services, which Gemini chooses apart («servicios»:
    ASK_THEIRS at most), its other picks staying among the server's."""
    request = " ".join((request or "").replace("«", "\"").replace("»", "\"").split())[:REQUEST_LIMIT]
    numbered_lines = [line(entry, number) for number, entry in enumerate(candidates, 1)]
    theirs = max(0, min(theirs, len(candidates)))
    mine = len(candidates) - theirs
    parts = [history_block(history, ASK_HISTORY), CANDIDATES_HEADING + "\n" + "\n".join(numbered_lines),
             ASK_TASK.format(request=request, limit=min(limit, mine or len(candidates)),
                             similar=min(SIMILAR_LIMIT, mine or len(candidates)))]
    if theirs and mine:
        parts.append(ASK_THEIRS_TASK.format(first=mine + 1, last=len(candidates), mine=mine,
                                            count=min(ASK_THEIRS, theirs)))
    note = series_note(wish, candidates)
    if note:
        parts.append(note)
    guess = {"type": "object",
             "properties": {"titulo": {"type": "string"}, "titulo_es": {"type": "string"},
                            "año": {"type": "integer"}, "tipo": {"type": "string", "enum": ["película", "serie"]},
                            "pista": {"type": "string"}},
             "required": ["titulo", "titulo_es", "año", "tipo"]}
    schema = {"type": "object",
              "properties": {"pide": {"type": "string", "enum": ["titulo", "ganas"]},
                             "busca": {"type": "array", "maxItems": GUESSES, "items": guess},
                             "seguro": {"type": "boolean"},
                             "titulos": _picked(len(candidates), limit)},
              "required": ["pide", "busca", "seguro", "titulos"]}
    if theirs and mine:
        schema["properties"]["servicios"] = _picked(len(candidates), min(ASK_THEIRS, theirs))
        schema["required"].append("servicios")
    return ASK_SYSTEM, "\n\n".join(parts), schema


def guesses_of(data, this_year=None, request=""):
    """The titles Gemini recognised (answer «busca»), when it says the request names one («pide»
    titulo): [Guess], at most GUESSES, each once. A clue that only repeats the request is dropped."""
    if not isinstance(data, dict) or data.get("pide") != "titulo":
        return []
    latest = (this_year or datetime.date.today().year) + 2
    found, seen = [], set()
    for entry in data.get("busca") or ():
        if not isinstance(entry, dict):
            continue
        original = " ".join(str(entry.get("titulo") or "").split())[:TITLE_LIMIT]
        spanish = " ".join(str(entry.get("titulo_es") or "").split())[:TITLE_LIMIT]
        if not (original or spanish):
            continue
        kind = KIND_OF.get(plain(entry.get("tipo")), "Movie")
        year = entry.get("año")
        if isinstance(year, float) and year.is_integer():
            year = int(year)
        if not isinstance(year, int) or isinstance(year, bool) or not 1880 <= year <= latest:
            year = None
        mark = (plain(original or spanish), kind)
        if mark in seen:
            continue
        seen.add(mark)
        clue = clean_reason(entry.get("pista"))
        if clue and not all(plausible(clue, {"title": name}, []) for name in (spanish, original) if name):
            clue = ""  # it gives the title away
        if clue and plain(clue) in plain(request):
            clue = ""  # it says nothing the request did not
        found.append(Guess(spanish or original, original or spanish, year, kind, clue))
        if len(found) >= GUESSES:
            break
    return found


def ask(client, request, history, candidates, budget=ASK_BUDGET, wish=None, theirs=0):
    """Buscar's request: Reply(picks, guesses, sure, answer). candidates: Pool.entries(), and theirs of the
    user's services after them (outside_entry), chosen apart; wish: what the request was read as
    (aisearch.wish), for series_note. A request with no candidates still goes: it may name a title. The
    picks: the server's first, then those of the user's services, each list checked to its own numbers."""
    theirs = max(0, min(theirs, len(candidates)))
    mine = len(candidates) - theirs
    system, prompt, schema = ask_prompt(request, history, candidates, wish, theirs=theirs if mine else 0)
    answer = client.generate(system, prompt, schema, max_output=1536, budget=budget)
    guesses = guesses_of(answer.data, request=request)
    limit = SIMILAR_LIMIT if guesses else ASK_LIMIT
    if theirs and mine:
        server = numbered(answer.data.get("titulos"), 1, candidates[:mine])[:limit]
        found = server + numbered(answer.data.get("servicios"), mine + 1, candidates[mine:])[:ASK_THEIRS]
    else:
        found = numbered(answer.data.get("titulos"), 1, candidates)[:limit]
    picks = [{"id": entry["id"], "reason": reason, "entry": entry}
             for entry, reason in reasons.settle(found, history, request=request, fits=fits_in(CARD_REASON))]
    return Reply(picks, guesses, bool(guesses) and answer.data.get("seguro") is True, answer)


# ----- ¿Qué vemos? ----------------------------------------------------------------------------

# Three titles for the couple at a time, from what they feel like (plugin.video.kodyfin's quevemos.py): one
# request names a dozen in order, which show three by three (kodyfin.quevemos.sets), with Buscar's candidates
# (the request read locally, the prepared pool, the cards) and the user's services' titles after them,
# chosen apart as Buscar's are. The whole history sample goes, and the series they are in the middle of.
COUPLE_PICKS = 12  # «titulos»: four threes, the best first
COUPLE_THEIRS = 4  # «servicios»: one a three at most
COUPLE_TEMPERATURE = 0.4  # text the household reads: at Gemini 3's default 1.0 Flash-Lite misspelt Spanish
COUPLE_OUTPUT = 2048
COUPLE_REASON = ("inter-regular", 24, 496, 2)  # under a ¿Qué vemos? card (script-kodyfin-quevemos.xml)
WATCHING = 10  # series they are in the middle of, sent after the history
WATCHING_HEADING = "Lo que están viendo ahora, series a medias:"
COUPLE_TASK = """Lo que les apetece ver esta vez: «{request}»

Ven la tele en pareja y con el mismo usuario: lo que ha visto o valorado es de los dos, películas, series y anime. En «titulos», elige de los numerados los {limit} que mejor encajen con lo que piden y les puedan gustar a los dos por lo que han visto (menos solo si no hay tantos que encajen), el que mejor encaje primero: salen de tres en tres, así que los tres primeros son lo mejor que tienes, y cada tres va variado (no tres del mismo género si lo que piden no lo pide). Cada motivo, de cinco a diez palabras (va en dos líneas bajo el título), dice por qué ese título con un dato concreto de su ficha (de qué va, cuánto dura, quién sale, de dónde es, su nota) o con algo que vieron, sin repetir ni parafrasear la petición. Si ninguno encaja, no elijas ninguno."""


def couple_prompt(request, history, candidates, wish=None, theirs=0, watching=()):
    """(system, prompt, schema) of a ¿Qué vemos? request: the history and the series under way, the
    candidates (the server's, then theirs of the user's services, chosen apart in «servicios» as Buscar's
    are: ASK_THEIRS_TASK) and the task."""
    request = " ".join((request or "").replace("«", "\"").replace("»", "\"").split())[:REQUEST_LIMIT]
    theirs = max(0, min(theirs, len(candidates)))
    mine = len(candidates) - theirs
    parts = [history_block(history, HISTORY)]
    if watching:
        parts.append(WATCHING_HEADING + "\n" + "\n".join(line(entry, facts=False) for entry in watching[:WATCHING]))
    parts += [CANDIDATES_HEADING + "\n" + "\n".join(line(entry, number) for number, entry in enumerate(candidates, 1)),
              COUPLE_TASK.format(request=request, limit=min(COUPLE_PICKS, mine or len(candidates)))]
    schema = {"type": "object", "properties": {"titulos": _picked(len(candidates), COUPLE_PICKS)},
              "required": ["titulos"]}
    if theirs and mine:
        parts.append(ASK_THEIRS_TASK.format(first=mine + 1, last=len(candidates), mine=mine,
                                            count=min(COUPLE_THEIRS, theirs)))
        schema["properties"]["servicios"] = _picked(len(candidates), min(COUPLE_THEIRS, theirs))
        schema["required"].append("servicios")
    note = series_note(wish, candidates)
    if note:
        parts.append(note)
    return SYSTEM, "\n\n".join(parts), schema


def couple(client, request, history, candidates, wish=None, theirs=0, watching=(), budget=ASK_BUDGET):
    """¿Qué vemos?'s request: ([{"id", "reason", "entry"}], Answer), the server's picks in Gemini's order, then
    those of the user's services (theirs: the last candidates, outside_entry's), each checked to its own
    numbers and its reason against what was sent (kodyfin.reasons.settle, the series under way counting as
    watched). Written at COUPLE_TEMPERATURE. No server candidate: nothing is asked ([], None), as a three is
    never theirs alone."""
    theirs = max(0, min(theirs, len(candidates)))
    mine = len(candidates) - theirs
    if not mine:
        return [], None
    system, prompt, schema = couple_prompt(request, history, candidates, wish, theirs, watching)
    answer = client.generate(system, prompt, schema, max_output=COUPLE_OUTPUT, budget=budget,
                             temperature=COUPLE_TEMPERATURE)
    found = numbered(answer.data.get("titulos"), 1, candidates[:mine])[:COUPLE_PICKS]
    if theirs:
        found += numbered(answer.data.get("servicios"), mine + 1, candidates[mine:])[:COUPLE_THEIRS]
    seen = list(history or []) + list(watching or [])
    return [{"id": entry["id"], "reason": reason, "entry": entry}
            for entry, reason in reasons.settle(found, seen, request=request, fits=fits_in(COUPLE_REASON))], answer


# ----- the cache: written by the service, read by the plugin -----------------------------

def write(path, data):
    """Write ai.json whole or not at all: the plugin may read it at any moment."""
    discovery.write(path, data)


def read(path, source=None):
    """ai.json, or None: none yet, unreadable, of another layout or (with source,
    serverindex.fingerprint) of another server or user."""
    try:
        with open(path, encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return None
    if not isinstance(data, dict) or data.get("version") != VERSION:
        return None
    if source is not None and data.get("source") != source:
        return None
    return data


def chosen(data):
    """Elegidas para ti: [(copy id, reason)] of today's answer, empty without one; a reason written in
    the plural before 30 November 2026 reads in the singular (kodyfin.reasons.singular)."""
    if not data or data.get("state") != "ok":
        return []
    return [(pick["id"], reasons.singular(pick.get("reason") or "")) for pick in data.get("chosen") or []
            if pick.get("id")]


def reason_for(data, item_id):
    """The reason line of a ¿No sabes qué ver? pick, or "" (in the singular, as chosen's)."""
    if not data or data.get("state") != "ok":
        return ""
    return reasons.singular((data.get("reasons") or {}).get(item_id) or "")


def without_disliked(data, copies):
    """Today's picks once a title is rated No me gusta (copies: the ids of all its copies): it leaves
    Elegidas para ti and the themed rows, and loses its reason. Returns whether anything changed."""
    from . import themes
    copies = set(copies)
    picks = data.get("chosen") or []
    kept = [pick for pick in picks if pick.get("id") not in copies]
    reasons = data.get("reasons") or {}
    rows = data.get("themes") or []
    left = themes.without(rows, copies=copies)
    changed = (len(kept) != len(picks) or any(item_id in reasons for item_id in copies)
               or [theme["ids"] for theme in left] != [theme.get("ids") for theme in rows])
    data["chosen"] = kept
    data["reasons"] = {item_id: reason for item_id, reason in reasons.items() if item_id not in copies}
    data["themes"] = left
    return changed


# ----- the daily pass's bookkeeping (service.kodyfin) -------------------------------------

RETRY = datetime.timedelta(hours=1)  # after a failure, the hourly look tries again...
TRIES_A_DAY = 6  # ...this many times a day at most
OK, PENDING, NO_KEY, OFF = "ok", "pending", "nokey", "off"


def fresh_record(source, data, now, previous=None):
    """ai.json for a new day's input: nothing asked yet. previous: the record before it, of this
    server and user, whose last good themed rows stay meanwhile (kodyfin.themes.carry) and whose
    names the model is told not to say again (data's "avoid")."""
    from . import themes
    carried, made = themes.carry(previous, data)
    names = list((previous or {}).get("names") or [])[:themes.MEMORY]
    data["avoid"] = names
    return {"version": VERSION, "source": source, "day": data["day"], "made": data["made"], "input": data,
            "state": PENDING, "tries": 0, "tried": "", "retry": "", "model": "", "key": "", "chosen": [],
            "reasons": {}, "themes": carried, "themes_day": made, "names": names, "usage": {}, "seconds": 0}


def due(record, key, model, on, now):
    """Whether the daily pass should ask Gemini now for this record (ai.json): there is a key and the
    switch is on; today's answer is missing (pending, or a failure whose wait is over, a few times a
    day at most) or was made with another key or model."""
    if not record or not on or not (key or "").strip():
        return False
    if record.get("state") == OK:
        return record.get("key") != key_mark(key) or record.get("model") != (model or DEFAULT_MODEL)
    if record.get("state") in (PENDING, NO_KEY, OFF):
        return True
    if record.get("key") != key_mark(key) or record.get("model") != (model or DEFAULT_MODEL):
        return True  # a new key or model may get past what failed
    if (record.get("tries") or 0) >= TRIES_A_DAY:
        return False
    retry = _parse(record.get("retry"))
    return not retry or now >= retry


def _parse(value):
    match = re.match(r"(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})", value or "")
    return datetime.datetime(*(int(part) for part in match.groups())) if match else None


def _stamp(moment):
    return moment.strftime("%Y-%m-%dT%H:%M:%SZ")


def settle(record, key, model, now, result=None, answer=None, error=None, on=True):
    """record (ai.json) after a try: its answer (result and Answer), or the AiError that stopped it,
    or no key or the switch off. The themed rows: today's when the answer has some, else the last
    good set's (less Elegidas para ti's new titles), which a failed try keeps too; none with no key or
    the switch off. Returns the record."""
    from . import themes
    record["tried"] = _stamp(now)
    record["key"] = key_mark(key)
    record["model"] = model or DEFAULT_MODEL
    if not on or not (key or "").strip():
        record.update(state=OFF if not on else NO_KEY, chosen=[], reasons={}, themes=[], themes_day="")
        return record
    record["tries"] = (record.get("tries") or 0) + 1
    if error is not None:
        wait = RETRY
        if error.kind == QUOTA and error.retry_after:
            wait = max(RETRY, datetime.timedelta(seconds=error.retry_after))
        record.update(state=error.kind, chosen=[], reasons={}, retry=_stamp(now + wait))
        return record
    made = result.get("themes") or []
    if made:
        record.update(themes=made, themes_day=record.get("day") or "",
                      names=themes.remembered([theme["name"] for theme in made], record.get("names")))
    else:
        keys = {entry["id"]: themes.key_of(entry) for entry in themes.offered(record.get("input") or {})}
        record["themes"] = themes.without(record.get("themes"), [keys[pick["id"]] for pick in result["chosen"]
                                                                 if pick["id"] in keys])
        if not record["themes"]:
            record["themes_day"] = ""
    record.update(state=OK, chosen=result["chosen"], reasons=result["reasons"], retry="",
                  usage=answer.usage if answer else {}, seconds=round(answer.seconds, 2) if answer else 0)
    return record
