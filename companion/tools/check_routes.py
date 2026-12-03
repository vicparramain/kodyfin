"""Check every Jellyfin route the companion uses against the server's own OpenAPI document.

Usage: python -I tools/check_routes.py <path to kodyfin's .env>

Reads JELLYFIN_URL from that file and downloads /api-docs/openapi.json (one GET, no token).
Prints only route names and verdicts: never the address. Keep ROUTES in step with
app/src/main/java/com/kodyfin/home/jellyfin/Jellyfin.kt (Routes).
"""

import json
import sys
import urllib.request

# (method, path, query parameters sent)
ROUTES = [
    ("get", "/System/Info/Public", []),
    ("get", "/QuickConnect/Enabled", []),
    ("post", "/QuickConnect/Initiate", []),
    ("get", "/QuickConnect/Connect", ["secret"]),
    ("post", "/Users/AuthenticateWithQuickConnect", []),
    ("get", "/Users/Me", []),
    ("get", "/UserItems/Resume", ["userId", "limit", "mediaTypes", "fields", "enableUserData", "imageTypeLimit"]),
    ("get", "/Shows/NextUp", ["userId", "limit", "fields", "enableResumable", "enableRewatching", "enableUserData",
                              "imageTypeLimit", "nextUpDateCutoff"]),
    ("get", "/Items", ["userId", "recursive", "includeItemTypes", "isPlayed", "sortBy", "sortOrder", "startIndex",
                       "limit", "enableImages", "enableUserData", "enableTotalRecordCount"]),
    ("get", "/Items/{itemId}/Images/{imageType}", ["tag", "quality", "fillWidth", "fillHeight"]),
    ("get", "/Items/{itemId}/Images/{imageType}/{imageIndex}", ["tag", "quality", "fillWidth", "fillHeight"]),
]
FIELDS = ["DateCreated", "ProviderIds"]
LEGACY = "/Users/{userId}/"


def read_env(path):
    values = {}
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip()
    return values


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    base = read_env(sys.argv[1]).get("JELLYFIN_URL", "").rstrip("/")
    if not base:
        raise SystemExit("JELLYFIN_URL is empty")
    request = urllib.request.Request(base + "/api-docs/openapi.json", headers={"User-Agent": "kodyfin-home-check"})
    with urllib.request.urlopen(request, timeout=60) as response:
        spec = json.loads(response.read())
    print("server API version:", spec.get("info", {}).get("version", "?"))
    failures = 0
    for method, path, params in ROUTES:
        if path.startswith(LEGACY):
            print("LEGACY", method.upper(), path)
            failures += 1
            continue
        operation = spec.get("paths", {}).get(path, {}).get(method)
        if operation is None:
            print("MISSING", method.upper(), path)
            failures += 1
            continue
        known = {p.get("name") for p in operation.get("parameters", [])}
        unknown = [p for p in params if p not in known]
        deprecated = " (deprecated)" if operation.get("deprecated") else ""
        print("ok     " if not unknown else "PARAMS ", method.upper(), path, deprecated,
              ("unknown: " + ", ".join(unknown)) if unknown else "")
        failures += bool(unknown) or bool(deprecated)
    fields = spec.get("components", {}).get("schemas", {}).get("ItemFields", {}).get("enum", [])
    missing = [f for f in FIELDS if f not in fields]
    print("fields  ok" if not missing else "fields MISSING: " + ", ".join(missing))
    failures += bool(missing)
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
