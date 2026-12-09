"""Check the OpenSubtitles.com routes Vesper uses against OpenSubtitles' own OpenAPI document.

Usage: python -I native/tools/check_opensubtitles.py <path to kodyfin's .env> [--live]

Reads the document OpenSubtitles publishes on Stoplight (one GET, no key) and checks each route the player's
«Buscar subtítulos» uses (subs/OpenSubtitles.kt): its method, the hosts it is served on (jellyfin/Guard.kt's
OPENSUBTITLES_API and OPENSUBTITLES_VIP, read from that file), the query parameters and body fields sent, the fields
read, and the Api-Key header. Nothing is sent to /login or /download from here: a login makes a token for the
household's account and a download counts against its daily quota.

With --live and OPENSUBTITLES_API_KEY in .env, three searches of public titles (a film by its IMDb id and by its TMDb
id, an episode by its series' IMDb id), sent as the app sends them: counts and fields only, never the key, and whether
OpenSubtitles answered without a redirect (its best practices ask for sorted, lower-case parameters with no defaults).
"""

import json
import pathlib
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

DOCUMENT = ("https://stoplight.io/api/v1/projects/opensubtitles/opensubtitles-api/nodes/open_api.json"
            "?fromExportButton=true&snapshotType=http_service&deref=optimizedBundle")
GUARD = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/java/com/vesper/tv/jellyfin/Guard.kt"
APP = pathlib.Path(__file__).resolve().parents[1] / "app/build.gradle.kts"

# (method, path, purpose, query sent, body fields sent, fields read), dotted through objects and lists.
ROUTES = [
    ("get", "/subtitles", "the search, one language at a time",
     ["imdb_id", "tmdb_id", "parent_imdb_id", "parent_tmdb_id", "season_number", "episode_number", "languages",
      "machine_translated"], [],
     ["data.attributes.language", "data.attributes.release", "data.attributes.download_count",
      "data.attributes.hearing_impaired", "data.attributes.machine_translated", "data.attributes.ai_translated",
      "data.attributes.foreign_parts_only", "data.attributes.files.file_id", "data.attributes.files.file_name"]),
    ("post", "/login", "the household's account, once for a token (not sent from here)", [],
     ["username", "password"], ["token", "base_url", "user.allowed_downloads"]),
    ("post", "/download", "a file's temporary link (not sent from here: it counts against the quota)", [],
     ["file_id", "sub_format"], ["link", "remaining", "reset_time_utc"]),
]

# Public titles for --live: The Matrix (IMDb tt0133093, TMDb 603) and Breaking Bad's first episode (series tt0903747).
LIVE = [
    ("a film by its IMDb id, in Spanish", {"imdb_id": "133093", "languages": "es"}),
    ("a film by its TMDb id, in English", {"tmdb_id": "603", "languages": "en"}),
    ("an episode by its series' IMDb id, in English",
     {"parent_imdb_id": "903747", "season_number": "1", "episode_number": "1", "languages": "en"}),
]


def read_env(path):
    values = {}
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip().strip('"')
    return values


def _resolve(schema, spec):
    """The schema a local $ref points to (followed until there is none)."""
    for _ in range(20):
        if not isinstance(schema, dict) or "$ref" not in schema:
            break
        node = spec
        for part in schema["$ref"].lstrip("#/").split("/"):
            node = node.get(part) if isinstance(node, dict) else None
        schema = node
    return schema if isinstance(schema, dict) else {}


def _field_in(schema, parts, spec):
    """Whether a schema declares a dotted field (parts), through $ref, oneOf, anyOf, allOf and lists."""
    schema = _resolve(schema, spec)
    branches = [schema] + [_resolve(s, spec) for key in ("oneOf", "anyOf", "allOf") for s in schema.get(key) or []]
    for branch in branches:
        if branch.get("type") == "array":
            if _field_in(branch.get("items") or {}, parts, spec):
                return True
            continue
        if not parts:
            return True
        child = (branch.get("properties") or {}).get(parts[0])
        if child is not None and _field_in(child, parts[1:], spec):
            return True
    return False


def guard_hosts():
    """The API hosts jellyfin/Guard.kt lets OpenSubtitles' writes through to."""
    text = GUARD.read_text(encoding="utf-8")
    return {name: value for name, value in re.findall(r'const val (OPENSUBTITLES_\w+) = "([^"]+)"', text)}


def app_agent():
    """The User-Agent the app sends ("Vesper v0.0.1"): OpenSubtitles refuses requests without an app's name and version."""
    match = re.search(r'versionName = "([^"]+)"', APP.read_text(encoding="utf-8"))
    return "Vesper v" + (match.group(1).split("-")[0] if match else "0.0.0")


def check_document(spec):
    failures = 0
    hosts = guard_hosts()
    served = {server.get("url", "").split("://", 1)[-1].rstrip("/") for server in spec.get("servers") or []}
    for name in ("OPENSUBTITLES_API", "OPENSUBTITLES_VIP"):
        host = hosts.get(name)
        ok = host is not None and host + "/api/v1" in served
        print("ok     " if ok else "CHECK  ", "server", host or "(no " + name + " in Guard.kt)", "· Guard.kt's", name)
        failures += not ok
    schemes = (spec.get("components") or {}).get("securitySchemes") or {}
    key = schemes.get("Api-Key") or {}
    ok = key.get("in") == "header" and key.get("name") == "Api-Key" and "Bearer" in schemes
    print("ok     " if ok else "CHECK  ", "the Api-Key header and the Bearer token")
    failures += not ok
    paths = spec.get("paths") or {}
    for method, path, purpose, query, sent, read in ROUTES:
        operation = (paths.get(path) or {}).get(method)
        if not operation:
            print("MISSING", method.upper(), path, "·", purpose)
            failures += 1
            continue
        declared = {p.get("name") for p in operation.get("parameters", []) if p.get("in") == "query"}
        notes = ["no {} query".format(name) for name in query if name not in declared]
        content = ((operation.get("requestBody") or {}).get("content") or {}).get("application/json") or {}
        notes += ["no " + field + " to send" for field in sent if not _field_in(content.get("schema") or {},
                                                                                field.split("."), spec)]
        answer = (operation.get("responses") or {}).get("200") or {}
        schema = ((answer.get("content") or {}).get("application/json") or {}).get("schema") or {}
        notes += ["no field " + field for field in read if not _field_in(schema, field.split("."), spec)]
        if operation.get("deprecated"):
            notes.append("deprecated")
        print("ok     " if not notes else "CHECK  ", method.upper(), path, ("(" + ", ".join(notes) + ")") if notes else "",
              "·", purpose)
        failures += bool(notes)
    login = (((paths.get("/login") or {}).get("post") or {}).get("responses") or {}).get("200") or {}
    base = _resolve(((login.get("content") or {}).get("application/json") or {}).get("schema") or {}, spec)
    offered = set(((base.get("properties") or {}).get("base_url") or {}).get("enum") or [])
    ok = offered <= set(hosts.values())
    print("ok     " if ok else "CHECK  ", "the login's base_url hosts", sorted(offered), "are the Guard's")
    failures += not ok
    return failures


def check_live(key):
    """Three searches of public titles, as the app sends them (sorted parameters, machine translations included)."""
    failures = 0
    agent = app_agent()
    for index, (purpose, query) in enumerate(LIVE):
        if index:
            time.sleep(1.0)
        params = sorted({**query, "machine_translated": "include"}.items())
        url = "https://api.opensubtitles.com/api/v1/subtitles?" + urllib.parse.urlencode(params)
        request = urllib.request.Request(url, headers={"Api-Key": key, "User-Agent": agent, "Accept": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                moved = response.geturl() != url
                answer = json.loads(response.read())
        except urllib.error.HTTPError as error:
            print("FAILED  live search ·", purpose, "· HTTP", error.code)
            failures += 1
            continue
        except Exception as error:
            print("FAILED  live search ·", purpose, "·", type(error).__name__)
            failures += 1
            continue
        data = answer.get("data") or []
        languages = sorted({(item.get("attributes") or {}).get("language") for item in data} - {None})
        first = (data[0].get("attributes") or {}) if data else {}
        missing = [field.split(".", 2)[2] for field in ROUTES[0][5] if field.count(".") == 2 and data
                   and field.split(".", 2)[2] not in first]
        files = first.get("files") or [{}]
        missing += ["files." + name for name in ("file_id", "file_name") if data and name not in files[0]]
        notes = (["redirected"] if moved else []) + (["no " + ", ".join(missing)] if missing else []) + \
            ([] if data else ["nothing found"])
        print("ok     " if not notes else "CHECK  ", "live search ·", purpose, "·", answer.get("total_count", "?"),
              "found,", len(data), "on its first page, languages", languages, ("(" + "; ".join(notes) + ")") if notes else "")
        failures += bool(notes)
    return failures


def main():
    if len(sys.argv) < 2:
        print(__doc__.strip().splitlines()[2])
        sys.exit(2)
    request = urllib.request.Request(DOCUMENT, headers={"User-Agent": "vesper-spike-check"})
    with urllib.request.urlopen(request, timeout=60) as response:
        spec = json.loads(response.read())
    print("OpenSubtitles API document", spec.get("info", {}).get("version", "?"), "·", len(spec.get("paths") or {}), "paths")
    failures = check_document(spec)
    if "--live" in sys.argv[2:]:
        key = read_env(sys.argv[1]).get("OPENSUBTITLES_API_KEY", "").strip()
        if key:
            failures += check_live(key)
        else:
            print("Live searches skipped: no OPENSUBTITLES_API_KEY in .env")
    print("All routes check out." if not failures else "{} to check.".format(failures))
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
