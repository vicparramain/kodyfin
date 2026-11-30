"""Check Google's Gemini API against what kodyfin.ai relies on.

Usage: python tools/check_gemini.py [--discovery local_copy.json] [--model name] [--live]

1. Every method, request field, enum value and answer field kodyfin.ai uses, against the API's
   own discovery document (the Google APIs' equivalent of an OpenAPI document, public): its
   generateContent and its models.get, the structured answer (generationConfig.responseFormat),
   the thinking level, store, the usage counts. A field marked deprecated is a warning.
2. With GEMINI_API_KEY in .env: the model (kodyfin.ai.DEFAULT_MODEL, or --model) as Google
   describes it to this key: that it exists, takes generateContent, and its token limits. Reading
   a model's description spends no quota.
3. With --live: one small daily request (invented titles), to see the key, the model and the
   JSON answer working, with its tokens and time. It spends one request of the day's quota.
   --record file keeps Google's whole answer, which holds invented titles only (the tests'
   tests/fixtures/gemini_daily.json comes from it). With --find "text", the request is Buscar's
   instead (kodyfin.ai.ask on the same invented titles): the tests' tests/fixtures/gemini_find.json
   comes from one that describes a film, whose answer names real, well-known titles and none of the
   household's.

Read-only. The key goes in the x-goog-api-key header and is never printed.
"""

import argparse
import json
import sys
import time
import urllib.request

from devenv import REPO, read_env

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin import ai  # noqa: E402

DISCOVERY = "https://generativelanguage.googleapis.com/$discovery/rest?version=v1beta"

# (purpose, method name under resources.models.methods, HTTP method, path)
METHODS = [
    ("Every request: Elegidas para ti, the picks' reasons, Dime qué te apetece", "generateContent", "POST",
     "v1beta/{+model}:generateContent"),
    ("The key's check (Ajustes, the setup wizard) and this tool: the model's description", "get", "GET",
     "v1beta/{+name}"),
    ("This tool: the models the key may use", "list", "GET", "v1beta/models"),
]

# Fields we send and read: schema -> properties
FIELDS = {
    "GenerateContentRequest": ["contents", "systemInstruction", "generationConfig", "store"],
    "Content": ["parts", "role"],
    "Part": ["text", "thought"],
    "GenerationConfig": ["responseFormat", "maxOutputTokens", "thinkingConfig"],
    "ResponseFormatConfig": ["text"],
    "TextResponseFormat": ["mimeType", "schema"],
    "ThinkingConfig": ["thinkingLevel"],
    "GenerateContentResponse": ["candidates", "promptFeedback", "usageMetadata", "modelVersion"],
    "Candidate": ["content", "finishReason"],
    "PromptFeedback": ["blockReason"],
    "UsageMetadata": ["promptTokenCount", "candidatesTokenCount", "thoughtsTokenCount", "totalTokenCount"],
    "Model": ["name", "version", "inputTokenLimit", "outputTokenLimit", "supportedGenerationMethods"],
}

# Enum values we depend on: (schema, property) -> values
ENUMS = {
    ("TextResponseFormat", "mimeType"): ["APPLICATION_JSON"],
    ("ThinkingConfig", "thinkingLevel"): sorted(set(ai.THINKING.values())),
    ("Candidate", "finishReason"): ["STOP", "MAX_TOKENS", "SAFETY"],
}

# JSON Schema keywords our answer schemas use (kodyfin.ai._picked, ask_prompt's), as the structured
# output guide lists them (aistudio.google.com/docs/structured-output, read 29 November 2026)
SCHEMA_KEYWORDS = ["type", "properties", "required", "items", "maxItems", "minimum", "maximum", "enum"]


def load_discovery(local):
    if local:
        return json.loads(open(local, encoding="utf-8").read())
    with urllib.request.urlopen(urllib.request.Request(DISCOVERY, headers={"User-Agent": "kodyfin-dev"}),
                                timeout=30) as response:
        return json.loads(response.read().decode("utf-8"))


def check_discovery(document):
    problems = 0
    schemas = document.get("schemas", {})
    print("Discovery document {} {}, revision {}".format(document.get("name"), document.get("version"),
                                                         document.get("revision")))
    methods = document.get("resources", {}).get("models", {}).get("methods", {})
    for purpose, name, http_method, path in METHODS:
        method = methods.get(name)
        if not method:
            problems += 1
            print("  MISSING models.{:16} {}".format(name, purpose))
            continue
        notes = []
        if method.get("httpMethod") != http_method:
            notes.append("method {}".format(method.get("httpMethod")))
        if method.get("path") != path and method.get("flatPath") != path:
            notes.append("path {}".format(method.get("path")))
        if method.get("deprecated"):
            notes.insert(0, "deprecated")
        problems += bool(notes)
        print("  {:7} {:4} {:36} {}".format("WARN" if notes else "ok", http_method, method.get("path"), purpose)
              + ("  ({})".format(", ".join(notes)) if notes else ""))
    for schema, wanted in FIELDS.items():
        properties = schemas.get(schema, {}).get("properties", {})
        missing = [field for field in wanted if field not in properties]
        deprecated = [field for field in wanted if properties.get(field, {}).get("deprecated")]
        notes = ["missing " + ", ".join(missing)] if missing else []
        notes += ["deprecated " + ", ".join(deprecated)] if deprecated else []
        problems += bool(notes)
        print("  {:7} {}".format("WARN" if notes else "ok", schema) + ("  ({})".format("; ".join(notes)) if notes else ""))
    for (schema, field), wanted in ENUMS.items():
        values = schemas.get(schema, {}).get("properties", {}).get(field, {}).get("enum") or []
        missing = [value for value in wanted if value not in values]
        problems += bool(missing)
        print("  {:7} enum {}.{}".format("WARN" if missing else "ok", schema, field)
              + ("  (missing {})".format(missing) if missing else ""))
    # The schema itself is JSON Schema, which the document leaves as "any": its keywords come from
    # the guide, and the live request shows them taken
    print("  note    answer schemas use {} (the structured output guide's keywords)".format(", ".join(SCHEMA_KEYWORDS)))
    return problems


def check_model(key, model):
    client = ai.Client(key, model, timeout=20)
    try:
        info = client.model_info()
    except ai.AiError as error:
        print("  FAILED  {}: {} ({})".format(model, error.kind, error))
        return 1
    finally:
        client.close()
    methods = info.get("supportedGenerationMethods") or []
    ok = "generateContent" in methods
    print("  {:7} {} ({}): input {} tokens, output {}, thinking {}".format(
        "ok" if ok else "WARN", info.get("name"), info.get("version"), info.get("inputTokenLimit"),
        info.get("outputTokenLimit"), "yes" if info.get("thinking") else "no")
          + ("" if ok else "  (no generateContent)"))
    return 0 if ok else 1


# A small daily request with invented titles: is the answer the JSON asked for, both of its lists?
LIVE_INPUT = {
    "history": [
        {"title": "Orilla Norte", "year": 2023, "kind": "Series", "genres": ["Drama", "Misterio"], "rating": "love"},
        {"title": "Hielo fino", "year": 2024, "kind": "Movie", "genres": ["Suspense", "Drama"], "rating": "up"},
        {"title": "El faro de las ánimas", "year": 2021, "kind": "Movie", "genres": ["Terror"]},
        {"title": "Cuatro vientos", "year": 2022, "kind": "Series", "genres": ["Comedia"], "rating": "down"},
        {"title": "Ruta 66 al norte", "year": 2020, "kind": "Movie", "genres": ["Aventura", "Comedia"], "trakt": 8}],
    "candidates": [
        {"id": "c1", "title": "Kilómetro 9", "year": 2025, "kind": "Movie", "genres": ["Acción", "Drama"]},
        {"id": "c2", "title": "Doce lunas", "year": 2022, "kind": "Series", "genres": ["Misterio", "Drama"]},
        {"id": "c3", "title": "La risa del faro", "year": 2019, "kind": "Movie", "genres": ["Comedia"]},
        {"id": "c4", "title": "Marea negra", "year": 2024, "kind": "Series", "genres": ["Suspense", "Crimen"]},
        {"id": "c5", "title": "Los años de ceniza", "year": 2018, "kind": "Movie", "genres": ["Drama", "Historia"]},
        {"id": "c6", "title": "Casa Vela", "year": 2026, "kind": "Series", "genres": ["Terror", "Misterio"]},
        {"id": "c7", "title": "Órbita baja", "year": 2023, "kind": "Movie", "genres": ["Ciencia ficción"]},
        {"id": "c8", "title": "El último invierno", "year": 2021, "kind": "Movie", "genres": ["Drama", "Romance"]},
        {"id": "c9", "title": "Sal y cobre", "year": 2025, "kind": "Series", "genres": ["Drama", "Crimen"]},
        {"id": "c10", "title": "Noche de lobos", "year": 2020, "kind": "Movie", "genres": ["Terror", "Suspense"]}],
    "picks": [
        {"id": "p1", "title": "La casa del acantilado", "year": 2024, "kind": "Movie", "genres": ["Misterio", "Drama"]},
        {"id": "p2", "title": "Siete puertas", "year": 2023, "kind": "Series", "genres": ["Fantasía", "Aventura"]}],
}


def sanitised(answer):
    """Google's answer without its request's own tokens (thoughtSignature, responseId), which say
    nothing the tests need."""
    for candidate in answer.get("candidates") or []:
        for part in (candidate.get("content") or {}).get("parts") or []:
            part.pop("thoughtSignature", None)
    if "responseId" in answer:
        answer["responseId"] = "recorded"
    return answer


def check_find(client, text):
    """One Buscar request on LIVE_INPUT's history and candidates: what Gemini made of text."""
    started = time.monotonic()
    try:
        reply = ai.ask(client, text, LIVE_INPUT["history"], LIVE_INPUT["candidates"])
    except ai.AiError as error:
        print("  FAILED  generateContent: {} ({}), {:.1f} s".format(error.kind, error, time.monotonic() - started))
        return 1
    finally:
        client.close()
    answer = reply.answer
    print("  ok      generateContent with {}: {}, {} guesses ({}), {} picks, {:.2f} s ({} tries), tokens {}".format(
        answer.model, answer.data.get("pide"), len(reply.guesses), "sure" if reply.sure else "not sure",
        len(reply.picks), answer.seconds, answer.tries, answer.usage))
    for guess in reply.guesses:
        print("          {} ({}) · {} · {}".format(guess.title, guess.year, guess.kind, guess.clue))
    for pick in reply.picks:
        print("          {} · {}".format(pick["entry"]["title"], pick["reason"]))
    return 0


def check_live(key, model, record=None, find=None):
    """One daily request on LIVE_INPUT (or, with find, one of Buscar's); record: a file for Google's
    whole answer (invented titles only), which the tests replay."""
    client = ai.Client(key, model, timeout=30)
    if record:
        def recording(method, target, headers, body, send=client.transport):
            status, answer_headers, raw = send(method, target, headers, body)
            with open(record, "w", encoding="utf-8", newline="\n") as kept:
                kept.write(json.dumps(sanitised(json.loads(raw.decode("utf-8"))), ensure_ascii=False, indent=1) + "\n")
            return status, answer_headers, raw
        client.transport = recording
    if find:
        return check_find(client, find)
    started = time.monotonic()
    try:
        result, answer = ai.daily(client, LIVE_INPUT)
    except ai.AiError as error:
        print("  FAILED  generateContent: {} ({}), {:.1f} s".format(error.kind, error, time.monotonic() - started))
        return 1
    finally:
        client.close()
    titles = {entry["id"]: entry["title"] for entry in LIVE_INPUT["candidates"] + LIVE_INPUT["picks"]}
    print("  ok      generateContent with {}: {} chosen of 10 and {} of 2 reasons, {:.2f} s ({} tries), tokens {}".format(
        answer.model, len(result["chosen"]), len(result["reasons"]), answer.seconds, answer.tries, answer.usage))
    for pick in result["chosen"]:
        print("          {} · {}".format(titles[pick["id"]], pick["reason"]))
    for item_id, reason in result["reasons"].items():
        print("          ¿No sabes qué ver? {} · {}".format(titles[item_id], reason))
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--discovery", help="a local copy of the discovery document")
    parser.add_argument("--model", default=None, help="the model to check (kodyfin.ai.DEFAULT_MODEL)")
    parser.add_argument("--live", action="store_true", help="one small request, which spends one of the day's quota")
    parser.add_argument("--record", help="with --live: save Google's whole answer there (invented titles only)")
    parser.add_argument("--find", help="with --live: Buscar's request for this text instead of the daily one")
    args = parser.parse_args()
    problems = check_discovery(load_discovery(args.discovery))
    key = read_env().get("GEMINI_API_KEY", "").strip()
    model = args.model or ai.DEFAULT_MODEL
    if not key:
        print("GEMINI_API_KEY is empty in .env: the model and the live request are not checked")
    else:
        print("Model, as Google describes it to this key")
        problems += check_model(key, model)
        if args.live:
            print("One live request")
            problems += check_live(key, model, args.record, args.find)
    print("{} problem(s)".format(problems) if problems else "no problems")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
