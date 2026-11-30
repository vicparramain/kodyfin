"""The server's time stamps, and which server and user a file was made for.

What most rows need of the server index (kodyfin.serverindex, which imports these from here),
without sqlite3 and hashlib: a row reading the daily rows, the AI's picks or the ledger of the
series the user watches checks their fingerprint, and never opens the index. Kodi starts a new
interpreter for every plugin call, so each import is paid again (measured on the PC: 9 ms).
"""

import datetime
import re

try:  # the same SHA-1 as hashlib's, without OpenSSL's digest table
    from _sha1 import sha1 as _sha1
except ImportError:
    from hashlib import sha1 as _sha1

_STAMP = re.compile(r"(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})")


def utcnow():
    return datetime.datetime.now(datetime.timezone.utc).replace(tzinfo=None, microsecond=0)


def stamp(moment):
    """A naive UTC datetime as the server's ISO dates: 2026-11-29T10:00:00Z."""
    return moment.strftime("%Y-%m-%dT%H:%M:%SZ")


def parse(value):
    """stamp's text back as a datetime, or None. A regex: strptime fails in Kodi's threads."""
    match = _STAMP.match(value or "")
    return datetime.datetime(*(int(part) for part in match.groups())) if match else None


def fingerprint(client):
    """Which server and user a file describes, without keeping the address itself."""
    return _sha1("{}|{}".format(client.base, client.user_id).encode("utf-8")).hexdigest()
