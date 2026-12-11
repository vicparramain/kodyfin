"""Shared helpers for Vesper's dev tools: the repo's git-ignored .env and Jellyfin calls.

These tools run on the dev computer only and never print secrets.
"""

import json
import sys
import urllib.parse
import urllib.request
from pathlib import Path

# Library and title names are Spanish: print UTF-8 even when output is piped on Windows.
for _stream in (sys.stdout, sys.stderr):
    if hasattr(_stream, "reconfigure"):
        _stream.reconfigure(encoding="utf-8", errors="replace")

REPO = Path(__file__).resolve().parents[2]  # native/tools/devenv.py: the repo is two folders up
ENV_FILE = REPO / ".env"

# The identity the dev token was made with (jellyfin_login.py): Jellyfin keeps a token to its device, so these stay
CLIENT = "kodyfin-dev"
DEVICE = "kodyfin dev computer"
VERSION = "0.1.0"


def read_env():
    """Return the KEY=value pairs of .env as a dict."""
    values = {}
    if ENV_FILE.exists():
        for line in ENV_FILE.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip()
    return values


def set_env_value(key, value):
    """Set KEY=value in .env, keeping comments and order. Append the key if missing."""
    lines = ENV_FILE.read_text(encoding="utf-8").splitlines() if ENV_FILE.exists() else []
    for index, line in enumerate(lines):
        if not line.lstrip().startswith("#") and line.split("=", 1)[0].strip() == key:
            lines[index] = f"{key}={value}"
            break
    else:
        lines.append(f"{key}={value}")
    ENV_FILE.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")


class Jellyfin:
    """Minimal Jellyfin client for the dev tools. Vesper has its own."""

    def __init__(self, env=None):
        env = read_env() if env is None else env
        self.base = env.get("JELLYFIN_URL", "").rstrip("/")
        if not self.base:
            raise SystemExit("JELLYFIN_URL is empty in .env")
        self.token = env.get("JELLYFIN_TOKEN", "")
        self.device_id = env.get("JELLYFIN_DEVICE_ID", "")

    def auth_header(self):
        parts = [f'Client="{CLIENT}"', f'Device="{DEVICE}"', f'DeviceId="{self.device_id}"', f'Version="{VERSION}"']
        if self.token:
            parts.append(f'Token="{self.token}"')
        return "MediaBrowser " + ", ".join(parts)

    def request(self, method, path, params=None, body=None):
        url = self.base + path
        if params:
            url += "?" + urllib.parse.urlencode(params, doseq=True)
        headers = {"Authorization": self.auth_header(), "User-Agent": CLIENT, "Accept": "application/json"}
        data = None
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        elif method == "POST":
            data = b""
        request = urllib.request.Request(url, data=data, method=method, headers=headers)
        with urllib.request.urlopen(request, timeout=30) as response:
            payload = response.read()
        return json.loads(payload) if payload else None

    def get(self, path, **params):
        return self.request("GET", path, params)

    def post(self, path, body=None, **params):
        return self.request("POST", path, params, body)
