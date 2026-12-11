"""Log in to Jellyfin with Quick Connect and save the token in .env.

Usage: python native/tools/jellyfin_login.py

It prints a six-character code. Approve it in Jellyfin (user menu, Settings,
Quick Connect) within a few minutes. The token is then written to .env as
JELLYFIN_TOKEN and never printed, and no password is typed anywhere.
"""

import sys
import time
import urllib.error
import uuid

from devenv import Jellyfin, read_env, set_env_value

POLL_SECONDS = 3
TIMEOUT_SECONDS = 9 * 60


def main():
    if not read_env().get("JELLYFIN_DEVICE_ID"):
        set_env_value("JELLYFIN_DEVICE_ID", uuid.uuid4().hex)
    env = read_env()
    env["JELLYFIN_TOKEN"] = ""  # start a fresh login
    server = Jellyfin(env)

    if not server.get("/QuickConnect/Enabled"):
        sys.exit("Quick Connect is disabled on this server, so this tool cannot log in.")

    started = server.post("/QuickConnect/Initiate")
    secret = started["Secret"]
    print(f"Quick Connect code: {started['Code']}", flush=True)
    print("Approve it in Jellyfin: user menu > Settings > Quick Connect.", flush=True)

    deadline = time.monotonic() + TIMEOUT_SECONDS
    while True:
        if time.monotonic() > deadline:
            sys.exit("Timed out waiting for approval. Run the tool again for a new code.")
        time.sleep(POLL_SECONDS)
        try:
            if server.get("/QuickConnect/Connect", secret=secret).get("Authenticated"):
                break
        except urllib.error.HTTPError as error:
            sys.exit(f"The code expired or was rejected (HTTP {error.code}). Run the tool again.")

    result = server.post("/Users/AuthenticateWithQuickConnect", {"Secret": secret})
    set_env_value("JELLYFIN_TOKEN", result["AccessToken"])
    print(f"Logged in as {result['User']['Name']}. Token saved to .env as JELLYFIN_TOKEN.", flush=True)


if __name__ == "__main__":
    main()
