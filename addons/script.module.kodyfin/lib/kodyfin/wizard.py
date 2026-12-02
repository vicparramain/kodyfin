"""The setup wizard's logic (script.kodyfin.setup; spec: Repo, build and setup): its steps and
what it remembers of them, and what it writes for JellyCon.

Steps, in order (STEPS): the language and the look (Spanish, España (24 horas), the TV skin),
Jellyfin (one Quick Connect approval signs in kodyfin and JellyCon), the TMDb key, Trakt (when
the installed kodyfin has its device login), OpenSubtitles, Kodi's settings, and the phone as a
remote. The optional ones can be skipped; Ajustes runs any of them again.

JellyCon (spec: JellyCon integration) stays unmodified: the wizard writes only its settings and
its own session file, as JellyCon would after a login. JellyCon's service checks its login as it
starts and, without one, searches the network for a server and asks in English, so on a device
without JellyCon the wizard writes them first and installs JellyCon after: it then starts signed
in. Its session is its own (its client name and device id), approved with kodyfin's token, so the
user approves one code for both. The JellyCon it installs is the official release Kodyfin pins
(JELLYCON_VERSION), the only one Kodyfin's repository offers.

Pure: no Kodi. The wizard passes the paths and the clock.
"""

import json
import os
import time
import uuid

# ----- the steps -------------------------------------------------------------------------------

STEPS = ("look", "jellyfin", "tmdb", "trakt", "opensubtitles", "kodi", "phone")
OPTIONAL = ("tmdb", "trakt", "opensubtitles")
# Steps that need nothing from the user; the wizard does them by itself
AUTOMATIC = ("look", "kodi")
DONE, SKIPPED, PENDING = "done", "skipped", "pending"
STATE_FILE = "state.json"  # in the wizard's profile: what was done, never a secret


def steps_on(available):
    """The steps this device shows: all but those whose add-on is missing (available: step ->
    bool, True when not named)."""
    return [step for step in STEPS if available.get(step, True)]


def read_state(folder):
    try:
        with open(os.path.join(folder, STATE_FILE), encoding="utf-8") as stored:
            data = json.load(stored)
    except (OSError, ValueError):
        return {"steps": {}}
    if not isinstance(data, dict) or not isinstance(data.get("steps"), dict):
        return {"steps": {}}
    return data


def write_state(folder, state):
    os.makedirs(folder, exist_ok=True)
    path = os.path.join(folder, STATE_FILE)
    temporary = "{}.{}.tmp".format(path, uuid.uuid4().hex[:8])
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(state, stored, ensure_ascii=False, indent=1, sort_keys=True)
    os.replace(temporary, path)


def mark(state, step, outcome, note="", now=None):
    """The state with a step done or skipped, and what its line says ("Hola, Marta")."""
    steps = dict(state.get("steps") or {})
    steps[step] = {"state": outcome, "note": note, "at": int(now or time.time())}
    return dict(state, steps=steps)


def outcome(state, step):
    return ((state.get("steps") or {}).get(step) or {}).get("state", PENDING)


def note(state, step):
    return ((state.get("steps") or {}).get(step) or {}).get("note", "")


def finished(state):
    return bool(state.get("finished"))


def finish(state, now=None):
    return dict(state, finished=int(now or time.time()))


def begin(state, now=None):
    """The state once the user pressed Empezar on the welcome: from then on the wizard comes back
    at Kodi's next start until it is finished, signed in or not."""
    return state if started(state) else dict(state, started=int(now or time.time()))


def started(state):
    return bool(state.get("started"))


def first_open(steps, state):
    """Where the wizard starts: the first step neither done nor skipped (None: all are)."""
    return next((step for step in steps if outcome(state, step) == PENDING), None)


def should_start(state, signed_in):
    """The wizard opens by itself (its service, as Kodi starts or right after installing it) until
    it is finished: on a device where kodyfin has no login yet, or where the user began it (signed
    in by it, then left before the end). The TV and the PC, signed in by hand, never began it."""
    return not finished(state) and (not signed_in or started(state))


def resumes(steps, state):
    """The welcome says "where you left off" rather than "welcome": the user began the setup here
    and some step after the language and the look is done or skipped."""
    return started(state) and any(outcome(state, step) != PENDING for step in steps if step != "look")


def needs(steps, state):
    """What the welcome asks to have at hand for the steps still to do, in order: "jellyfin" (the
    Jellyfin app to approve the code), "tmdb" (the key), and the accounts as one line:
    "trakt+opensubtitles", "trakt" or "opensubtitles"."""
    todo = [step for step in steps if outcome(state, step) == PENDING]
    found = [step for step in ("jellyfin", "tmdb") if step in todo]
    accounts = [step for step in ("trakt", "opensubtitles") if step in todo]
    if accounts:
        found.append("+".join(accounts))
    return found


# ----- what went wrong, for the screen -------------------------------------------------------

def address_problem(causes, has_network):
    """Why no Jellyfin answered at a typed address, from the errors under each try (the OSError a
    JellyfinError was raised from, or None for an answer that was not Jellyfin's): "nonetwork"
    when the TV has no address on a network, "notfound" when the name did not resolve (a typo, or
    no internet), else "noanswer"."""
    import socket
    if not has_network:
        return "nonetwork"
    if causes and all(isinstance(cause, socket.gaierror) for cause in causes):
        return "notfound"
    return "noanswer"


def opensubtitles_verdict(status):
    """The OpenSubtitles add-on's account_status after its own test (test_connection.py, in
    English): "ok", "refused" (401: user name or password), "email" (400: an email where the user
    name goes), "busy" (429), "unreachable", or "unknown"."""
    text = (status or "").strip()
    if text.startswith("OK"):
        return "ok"
    if "401" in text:
        return "refused"
    if "400" in text:
        return "email"
    if "429" in text:
        return "busy"
    if text.startswith("Error"):
        return "unreachable"
    return "unknown"


def looks_like_client_id(text):
    """A Trakt app's Client ID as pasted or typed: one word of 20 characters or more (Trakt's are
    64 hexadecimal characters, or 43 of letters, digits, - and _); Trakt itself says whether it
    knows it."""
    text = (text or "").strip()
    return len(text) >= 20 and not any(c.isspace() for c in text) and all(c.isalnum() or c in "-_." for c in text)


def position(steps, step):
    """"2 de 7": the step's place among those shown (1-based)."""
    return steps.index(step) + 1, len(steps)


# ----- JellyCon ----------------------------------------------------------------------------------

JELLYCON = "plugin.video.jellycon"
JELLYCON_CLIENT = "Kodi JellyCon"  # the client name JellyCon sends (jellyfin.py, 1.0.2 and 1.1.0)
JELLYCON_DEVICE = "JellyCon"  # its deviceName setting's default
# The official release Kodyfin pins (CLAUDE.md: 1.1.0's InfoDialogMonitor polls Kodi every 100 ms),
# the one entry of repository.kodyfin's JellyCon index (pinned/jellycon.xml), which the wizard
# installs; and the version the wizard sends as JellyCon's until JellyCon itself says (it sends
# its add-on version): the server takes JellyCon's own on its next request
JELLYCON_VERSION = "1.0.2+py3"
# Jellyfin's own repository, which offers every JellyCon release: Kodi installs the highest version
# any enabled repository offers and updates an add-on from the repository it came from, so the
# wizard turns it off before JellyCon installs, or where the JellyCon installed came from it
# (jellycon.py)
JELLYFIN_REPOSITORY = "repository.jellyfin.kodi"
# Kodi's databases: its add-on database (Addons33.db in Kodi 21 and 22) keeps the repository each
# add-on came from, which no JSON-RPC method or Python call tells
KODI_DATABASES = "special://database/"
JELLYCON_GUID = "special://temp/jellycon_guid"  # its client id, which it makes on its first run
JELLYCON_AUTH = "auth.json"  # in its profile: {user name: {user_id, token}} (utils.save_user_details)
# The settings of a login, besides kodisettings.JELLYCON_SETTINGS: the address, the user, keeping
# the session in auth.json (its default), and the first-connection speed test, which JellyCon offers
# in English for an address not in this setting: marked skipped, as its own "No" does
JELLYCON_LOGIN = ("server_address", "username", "save_user_to_settings", "server_speed_check_data")


def jellycon_device_id(client_id, user_name):
    """The device id JellyCon sends for a user: its client id and the md5 of the name
    (utils.get_device_id), so the session the wizard makes is the one JellyCon goes on with."""
    import hashlib  # here, not at the top: Ajustes imports this module as it opens (as escape below)

    return "{}-{}".format(client_id, hashlib.md5((user_name or "").encode("utf-8")).hexdigest())


def new_client_id():
    return uuid.uuid4().hex


def jellycon_login_settings(address, user_name):
    return (("server_address", address), ("username", user_name), ("save_user_to_settings", "true"),
            ("server_speed_check_data", "{}-skipped".format(address)))


def settings_file(values):
    """An add-on's settings file as Kodi keeps it in its profile (settings.xml, values version 2,
    which Kodi 21 and 22 read), for an add-on not installed yet: Kodi reads it when it loads the
    add-on, and the settings left out keep their defaults."""
    # xml.sax.saxutils brings urllib.request and http.client: imported only where a file is written
    from xml.sax.saxutils import escape

    lines = ['<settings version="2">']
    for key, value in values:
        lines.append('    <setting id="{}">{}</setting>'.format(escape(key, {'"': "&quot;"}), escape(str(value))))
    lines.append("</settings>")
    return "\n".join(lines) + "\n"


def read_settings_file(text):
    """The values of an add-on's settings file in its profile: {id: value}, in the format Kodi
    writes from 19 on (<setting id="x">value</setting>) or the old one (value="..."). Empty when
    there is none or it does not read."""
    import xml.etree.ElementTree as ET
    try:
        root = ET.fromstring(text) if text and text.strip() else None
    except ET.ParseError:
        return {}
    values = {}
    for setting in (root.iter("setting") if root is not None else ()):
        key = setting.get("id")
        if key:
            values[key] = setting.get("value") if setting.get("value") is not None else (setting.text or "")
    return values


def merged_settings(existing_text, values):
    """An add-on's settings file with these values over what it already held (settings_file)."""
    merged = read_settings_file(existing_text)
    merged.update((key, str(value)) for key, value in values)
    return settings_file(sorted(merged.items()))


def auth_file(existing, user_name, user_id, token):
    """JellyCon's auth.json with this user's session, keeping its other users, written as
    JellyCon writes it (sorted, indented by 4)."""
    try:
        data = json.loads(existing) if existing else {}
    except ValueError:
        data = {}
    if not isinstance(data, dict):
        data = {}
    data[user_name] = {"user_id": user_id, "token": token}
    return json.dumps(data, sort_keys=True, indent=4, ensure_ascii=False)


def addons_database(names):
    """Kodi's add-on database among a folder's file names: Addons<N>.db with the highest N, or None."""
    found = []
    for name in names:
        number = name[len("Addons"):-len(".db")] if name.startswith("Addons") and name.endswith(".db") else ""
        if number.isdigit():
            found.append((int(number), name))
    return max(found)[1] if found else None


def addon_origin(path, addon_id):
    """The repository an installed add-on came from, as Kodi's add-on database keeps it (its
    installed table's origin: a repository's id; empty for files copied in), read only. None when
    the database does not say: missing, busy, not the schema Kodi 21 and 22 write, or no such add-on."""
    import pathlib
    import sqlite3
    try:
        connection = sqlite3.connect(pathlib.Path(path).as_uri() + "?mode=ro", uri=True, timeout=2)
    except (sqlite3.Error, ValueError):
        return None
    try:
        row = connection.execute("SELECT origin FROM installed WHERE addonID = ?", (addon_id,)).fetchone()
    except sqlite3.Error:
        return None
    finally:
        connection.close()
    return row[0] if row else None


def jellycon_session(settings, existing_auth, address, user_name):
    """The token JellyCon already has for this address and user (settings: its server_address,
    username and save_user_to_settings), or None: a device set up before keeps its session."""
    if (settings.get("server_address") or "").rstrip("/") != (address or "").rstrip("/"):
        return None
    if settings.get("username") != user_name or settings.get("save_user_to_settings", "true") != "true":
        return None
    try:
        data = json.loads(existing_auth) if existing_auth else {}
    except ValueError:
        return None
    entry = data.get(user_name) if isinstance(data, dict) else None
    return (entry or {}).get("token") or None
