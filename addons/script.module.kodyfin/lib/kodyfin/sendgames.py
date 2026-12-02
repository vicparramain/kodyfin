"""Enviar juegos: a page the TV serves on the home network, where any computer or phone of the house sends
game files straight into Juegos (boards 147 to 151; the user's choice, 1 December 2026: "un puente del
ordenador al streamer de donde guardarlo directamente").

The TV shows its address, a QR code of it and a four-digit code (the dialog Enviar juegos, Custom_1135); the
browser opens the page, and the first time it asks for the code. A right code gives the browser a random
token in an HttpOnly, SameSite=Strict cookie, and only the token's hash is kept (the service's profile,
DEVICES). The code lives only while the TV's dialog shows: someone has to be in front of the TV to pair a
browser. Without a token the server serves the page and the code's form, never an upload.

Each file goes as a raw body (PUT /api/upload?name=...&size=..., Content-Length the size), streamed to disk
a CHUNK at a time as <name>.part in Juegos' top level, and renamed to <name> once every byte has arrived;
a short body or a cut connection deletes the .part. The intake (service.kodyfin, kodyfin.games) ignores
.part files and dotfiles, sorts the rest into Juegos/<Consola> and installs a missing core: this module
never sorts. Once a batch ends (the page says so, or SCAN_QUIET s pass with nothing arriving) it asks the
intake to look at once, through its notification games.scan, naming the files it finished (the intake
then moves them with no wait for them to hold still). Juegos and what a game is are the intake's own
(kodyfin.games), so both agree by construction.

The rules, each its own function for the tests: names (basename only; no separators, "..", control
characters or leading dots; NAME_BYTES at most), what is a game (kodyfin.games.accepted), what is already there
(the same name and size: skipped) and what is another file of that name (" (2)"), the home network
(private, link-local and loopback clients only; the Host an address, against DNS rebinding), the code's
tries (WRONG_PER_CLIENT a minute each, WRONG_IN_ALL in all), the room left (never under KEEP_FREE), the
size (MAX_FILE), two uploads at a time (MAX_UPLOADS), and the pace while something plays (PLAYING_RATE).

Nothing that identifies the household goes to the log: no code, token, address or file name, only counts
and sizes (the Bridge's log is the host's).

Kodyfin en el móvil (kodyfin.phone, kodyfin.share): the same page is the phone's remote, keyboard and second
screen, Enviar juegos one of its tabs. A paired browser only, as for an upload: POST /api/key (one of
phone.KEYS), /api/text (into Buscar, phone.TEXT_MAX characters), /api/share (a link or a post's text,
SHARE_MAX characters, one at a time), GET /api/playing (what plays) and /api/art (its picture, by the name
/api/playing gave it). The host does each (Hooks); the bridge only checks who asks and what.

Pure: no Kodi. service.kodyfin's resources/lib/sendgamesservice.py binds it to Kodi: the thread, the
dialog's notifications, Window(Home)'s properties, the QR code, the strings and the scan, and its
phoneservice.py the phone's requests.
"""

import hashlib
import hmac
import ipaddress
import json
import os
import secrets
import shutil
import socket
import socketserver
import threading
import time
import unicodedata
import urllib.parse
from http.server import BaseHTTPRequestHandler, HTTPServer

from . import games, phone

# ----- what the bridge allows ------------------------------------------------------------------------

# 8090 first, then the next few. Taken on the TV (1 December 2026): 5555 (adb), 6466 and 6467 (Android TV
# Remote), 8008, 8009 and 8443 (Cast), 8080 (Kodi's web server), 9000, 9090, 10001 and 10042, and the
# ephemeral ports: none of them here.
PORTS = tuple(range(8090, 8100))
CHUNK = 1 << 20  # bytes read from the socket and written at a time
MAX_FILE = 4 << 30  # one file: a DVD's image fits, a dual-layer one does not
KEEP_FREE = 1 << 30  # the room an upload may never take
MAX_UPLOADS = 2  # files received at once; a third waits for a slot, up to SLOT_WAIT s
SLOT_WAIT = 30.0
MAX_CONNECTIONS = 16  # handler threads at once; more are closed unanswered
HEAD_TIMEOUT = 10.0  # a connection that sends no request this long goes (a browser's spare one)
SOCKET_TIMEOUT = 30.0  # an upload whose body stops this long goes, and its .part
READ_POLL = 0.25  # a body's reads wait this long at most, then look whether the bridge is stopping (Windows:
# a socket shut down from another thread does not wake a read; Android's does)
NAME_BYTES = 200  # a name's UTF-8 bytes, room left for " (99)" and ".part" under Android's 255
MAX_NUMBER = 99  # " (2)" to " (99)": past it the name is refused
PART = ".part"
# Pairing: the code's digits and the token's random bytes (secrets.token_urlsafe: 43 characters)
CODE_DIGITS = 4
TOKEN_BYTES = 32
COOKIE = "kodyfin_send"
COOKIE_AGE = 400 * 86400  # Chrome keeps no cookie longer
MAX_DEVICES = 20  # paired browsers kept; the oldest goes
WINDOW = 60.0  # seconds the wrong codes count for
WRONG_PER_CLIENT = 5  # wrong codes a client may type in WINDOW, then it waits
WRONG_IN_ALL = 20  # wrong codes from everyone in WINDOW, then everyone waits
MAX_CLIENTS = 256  # clients whose tries are remembered
DEVICES = "sendgames.json"  # the paired browsers' token hashes, in the service's profile
# While a video or a game plays, the files keep coming at this pace (bytes a second, all uploads together):
# the network and the storage stay the player's
PLAYING_RATE = 2 << 20
PLAYING_EVERY = 1.0  # how often the host is asked whether something plays
STATUS_EVERY = 1.0  # how often the TV is told how an upload goes
SCAN_QUIET = 20.0  # seconds with nothing arriving that end a batch the page never said was over
INVENTORY_FOR = 5.0  # seconds a listing of Juegos is trusted for (what each upload of a batch is checked against)
INVENTORY_DEPTH = 2  # Juegos' top level, its system folders and the folders in them (a game's discs)
INVENTORY_LIMIT = 50000  # entries listed at most
STOP_WITHIN = 2.0  # seconds stop() waits for the uploads under way to end
# The fonts the page takes from the skin (skin.kodyfin.tv/fonts), served by name only
FONTS = ("Inter-Regular.ttf", "Inter-Medium.ttf", "Inter-SemiBold.ttf", "Inter-Bold.ttf",
         "JetBrainsMono-Medium.ttf", "JetBrainsMono-SemiBold.ttf", "Archivo-ExpandedExtraBold.ttf")

SCAN_NAMES = 200  # files a scan names as finished (the intake takes them at once); the rest wait their turn
# The phone's requests: a body's bytes at most, and a shared text's characters
PHONE_BODY = 16384
SHARE_MAX = 4000
# Characters FAT and Windows refuse in a name (Android's shared storage takes FAT's rules for some apps):
# each becomes "_", so a folder copied to a computer later keeps every file
FORBIDDEN = frozenset('<>:"|?*')

# The home network: who may even get an answer
HOME_NETWORKS = tuple(ipaddress.ip_network(network) for network in (
    "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",  # RFC 1918
    "169.254.0.0/16", "127.0.0.0/8",  # link-local, loopback
    "fc00::/7", "fe80::/10", "::1/128",  # IPv6's unique local, link-local, loopback
))

# Where files go and which are games: the intake's own (kodyfin.games' library_root, ACCEPTED and accepted:
# each system's extensions, and the ones systems share such as .bin, .cue and .zip), so what the page sends
# is what the intake sorts
games_root = games.library_root
accepted = games.accepted
extension = games.extension


# ----- names --------------------------------------------------------------------------------------

def split_name(name):
    """(stem, extension as written)."""
    ext = extension(name)
    return (name[:-len(ext)], name[-len(ext):]) if ext else (name, "")


def clean_name(raw):
    """A sent file's name as Juegos may hold it, or None: its last part only (whatever separators a browser or
    a client put before it), no control or format characters (a right-to-left mark could hide an extension),
    FAT's forbidden characters as "_", no leading dots (a dotfile, which the intake ignores) nor spaces, no
    trailing dots or spaces (which Windows drops), in NFC, and at most NAME_BYTES of UTF-8, the stem cut and
    the extension kept."""
    if not isinstance(raw, str):
        return None
    name = unicodedata.normalize("NFC", raw).replace("\\", "/").rsplit("/", 1)[-1]
    name = "".join(char for char in name if unicodedata.category(char)[0] != "C")
    name = "".join("_" if char in FORBIDDEN else char for char in name)
    name = name.strip().lstrip(".").strip().rstrip(". ")
    if not name or name in (".", ".."):
        return None
    if len(name.encode("utf-8")) > NAME_BYTES:
        stem, ext = split_name(name)
        room = NAME_BYTES - len(ext.encode("utf-8"))
        if room < 16:
            return None
        stem = stem.encode("utf-8")[:room].decode("utf-8", "ignore").rstrip(". ")
        if not stem:
            return None
        name = stem + ext
    if name.lower().endswith(PART):
        return None
    return name


def fold(name):
    """A name as Android's shared storage and Windows compare them: case and normal form aside."""
    return unicodedata.normalize("NFC", name).casefold()


def numbered(name, number):
    """The name of the number-th file called name: name itself, then "stem (2).ext" and on."""
    if number == 1:
        return name
    stem, ext = split_name(name)
    return "{} ({}){}".format(stem, number, ext)


def place(existing, name, size):
    """Where a file goes: ("exists", its name) when a file of that name and size is there already (or one
    numbered after it, as an earlier send of another file of the same name was), else ("new", the name to
    write: the name itself, or numbered " (2)", " (3)"...), or ("full", None) past MAX_NUMBER. existing:
    {fold(name): {sizes}} of what is there and on its way."""
    for number in range(1, MAX_NUMBER + 1):
        candidate = numbered(name, number)
        sizes = existing.get(fold(candidate))
        if not sizes:
            return "new", candidate
        if size in sizes:
            return "exists", candidate
    return "full", None


def inventory(root, depth=INVENTORY_DEPTH, limit=INVENTORY_LIMIT):
    """{fold(name): {sizes}} of the files in root and its folders, depth levels down: what Juegos holds, its
    sorted games included. Dot-folders (Juegos' own data) and .part files are left out."""
    found = {}
    count = 0
    folders = [(root, 0)]
    while folders and count < limit:
        folder, level = folders.pop()
        try:
            entries = list(os.scandir(folder))
        except OSError:
            continue
        for entry in entries:
            count += 1
            if entry.name.startswith("."):
                continue
            try:
                if entry.is_dir(follow_symlinks=False):
                    if level < depth:
                        folders.append((entry.path, level + 1))
                elif entry.is_file(follow_symlinks=False) and not entry.name.lower().endswith(PART):
                    found.setdefault(fold(entry.name), set()).add(entry.stat(follow_symlinks=False).st_size)
            except OSError:
                continue
    return found


def stale_parts(root):
    """The .part files left in Juegos' top level by uploads that never ended (Kodi stopped, the device
    slept): only ours, a game's name with .part after it."""
    try:
        names = os.listdir(root)
    except OSError:
        return []
    return [os.path.join(root, name) for name in names
            if name.lower().endswith(PART) and accepted(name[:-len(PART)])]


def room_for(free, size, reserved=0, keep=KEEP_FREE):
    """Whether a file of size bytes fits, the uploads under way (reserved: what they still have to write) and
    the room kept free counted."""
    return free - reserved - size >= keep


def usable(free, reserved=0, keep=KEEP_FREE):
    """The bytes the page may still send."""
    return max(0, free - reserved - keep)


def size_label(nbytes, decimal=","):
    """A size as the page writes it (binary units, as Windows shows them): "286 MB", "4,4 GB", "7,5 MB"."""
    value, unit = float(max(0, nbytes)), 0
    while value >= 1024 and unit < 3:
        value /= 1024
        unit += 1
    if unit == 3 or (unit == 2 and value < 10):
        text = "{:.1f}".format(value).replace(".", decimal)
        if text.endswith(decimal + "0"):
            text = text[:-2]
    else:
        text = "{:.0f}".format(value)
    return "{} {}".format(text, ("B", "KB", "MB", "GB")[unit])


# ----- requests -----------------------------------------------------------------------------------

class Refused(Exception):
    """A request the bridge answers with an error: its HTTP status and the reason the page puts in words."""

    def __init__(self, status, reason):
        super().__init__(reason)
        self.status, self.reason = status, reason


def whole(text, longest=20):
    """A non-negative integer written in plain digits, else None."""
    if not isinstance(text, str) or not text or len(text) > longest or not text.isdigit() or not text.isascii():
        return None
    return int(text)


def first(query, key):
    values = query.get(key)
    return values[0] if values else None


class Request(object):
    """An upload as asked: its clean name, size, and its place in the page's batch (index of total)."""

    def __init__(self, name, size, index=0, total=0):
        self.name, self.size, self.index, self.total = name, size, index, total

    def __repr__(self):
        return "Request({!r}, {}, {}, {})".format(self.name, self.size, self.index, self.total)


def file_request(query):
    """The file a check or an upload asks about, from its query ({key: [values]}): its name made clean and a
    game's, its size within MAX_FILE and not empty. Refused otherwise."""
    name = clean_name(first(query, "name"))
    if name is None:
        raise Refused(400, "name")
    if not accepted(name):
        raise Refused(415, "type")
    size = whole(first(query, "size"))
    if size is None:
        raise Refused(400, "size")
    if size == 0:
        raise Refused(400, "empty")
    if size > MAX_FILE:
        raise Refused(413, "big")
    index, total = whole(first(query, "index"), 9), whole(first(query, "total"), 9)
    return Request(name, size, index or 0, total or 0)


def upload_request(query, headers):
    """An upload's request: file_request's rules, and a body of exactly its size (Content-Length, never a
    chunked body)."""
    request = file_request(query)
    if headers.get("Transfer-Encoding"):
        raise Refused(411, "length")
    length = headers.get("Content-Length")
    if length is None:
        raise Refused(411, "length")
    if whole(length.strip()) != request.size:
        raise Refused(400, "length")
    return request


# ----- who may ask -----------------------------------------------------------------------------------

def home_client(address):
    """Whether a client's address is on the home network: private, link-local or loopback (an IPv4 address
    mapped into IPv6 counts as itself)."""
    try:
        ip = ipaddress.ip_address(str(address).split("%", 1)[0])
    except ValueError:
        return False
    if ip.version == 6 and ip.ipv4_mapped is not None:
        ip = ip.ipv4_mapped
    return any(ip.version == network.version and ip in network for network in HOME_NETWORKS)


def shown_address(address):
    """Whether an address can be the page's on the TV: an IPv4 address of a home network (a browser types it,
    a phone's camera reads it), not loopback nor link-local (a device whose network gave it no address)."""
    try:
        ip = ipaddress.ip_address(str(address).strip())
    except ValueError:
        return False
    return ip.version == 4 and home_client(str(ip)) and not (ip.is_loopback or ip.is_link_local)


def route_address(target="192.168.0.1"):
    """The address this device leaves by for a home network's (a UDP socket connected sends nothing: only the
    route is chosen), or ""."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect((target, 9))
            return probe.getsockname()[0]
    except OSError:
        return ""


def own_addresses():
    """The device's own IPv4 addresses, as its name resolves (a computer whose routes go through a VPN still
    has its home network's), or []."""
    try:
        return [info[4][0] for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)]
    except (OSError, UnicodeError):
        return []


def page_address(candidates):
    """The first of candidates (addresses, or callables giving one or a list) that can be the page's, or ""."""
    for candidate in candidates:
        found = candidate() if callable(candidate) else candidate
        for address in (found if isinstance(found, (list, tuple)) else [found]):
            if shown_address(address):
                return str(address).strip()
    return ""


def host_is_address(host):
    """Whether a request's Host names the TV by its address (or localhost), as the page's address does: a
    name that only resolves to it is a page of another site reaching in (DNS rebinding)."""
    if not host:
        return False
    host = host.strip()
    if host.startswith("["):  # [v6]:port
        end = host.find("]")
        if end < 0:
            return False
        name, rest = host[1:end], host[end + 1:]
        if rest and not (rest.startswith(":") and rest[1:].isdigit()):
            return False
    else:
        name, _, port = host.partition(":")
        if port and not port.isdigit():
            return False
    if name.lower() == "localhost":
        return True
    try:
        ipaddress.ip_address(name)
    except ValueError:
        return False
    return True


def same_origin(origin, host):
    """Whether a request's Origin, when the browser sent one, is the page's own: a page elsewhere never
    pairs nor sends (the cookie is SameSite=Strict too)."""
    if not origin:
        return True
    parts = urllib.parse.urlsplit(origin)
    return parts.scheme == "http" and parts.netloc.lower() == (host or "").strip().lower()


def cookie_token(header):
    """The token in a request's Cookie header, or ""."""
    for part in (header or "").split(";"):
        key, _, value = part.strip().partition("=")
        if key == COOKIE:
            return value.strip()
    return ""


def digest(token):
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


# ----- pairing ---------------------------------------------------------------------------------------

class Limits(object):
    """Wrong codes: WRONG_PER_CLIENT in WINDOW from one client, WRONG_IN_ALL from everyone, then a wait."""

    def __init__(self, per_client=WRONG_PER_CLIENT, in_all=WRONG_IN_ALL, window=WINDOW, clock=time.monotonic):
        self.per_client, self.in_all, self.window, self.clock = per_client, in_all, window, clock
        self.tries = {}  # client: [times of its wrong codes]
        self.everyone = []

    def prune(self, now):
        since = now - self.window
        self.everyone = [moment for moment in self.everyone if moment > since]
        for client in list(self.tries):
            kept = [moment for moment in self.tries[client] if moment > since]
            if kept:
                self.tries[client] = kept
            else:
                del self.tries[client]

    def wait(self, client):
        """Whole seconds the client must wait before another try (0: it may try now)."""
        now = self.clock()
        self.prune(now)
        waits = []
        mine = self.tries.get(client, [])
        if len(mine) >= self.per_client:
            waits.append(mine[-self.per_client] + self.window - now)
        if len(self.everyone) >= self.in_all:
            waits.append(self.everyone[-self.in_all] + self.window - now)
        longest = max(waits) if waits else 0
        return int(longest) + 1 if longest > 0 else 0

    def wrong(self, client):
        now = self.clock()
        if client not in self.tries and len(self.tries) >= MAX_CLIENTS:
            self.prune(now)
            if len(self.tries) >= MAX_CLIENTS:  # a flood of addresses: the oldest goes
                del self.tries[min(self.tries, key=lambda key: self.tries[key][-1])]
        self.tries.setdefault(client, []).append(now)
        self.everyone.append(now)

    def forgive(self, client):
        self.tries.pop(client, None)


class Pairing(object):
    """The code while the TV's dialog shows, and the paired browsers' token hashes, kept in path (a JSON file in
    the service's profile, written whole each time)."""

    def __init__(self, path, clock=time.time, monotonic=time.monotonic, randbelow=secrets.randbelow,
                 token=secrets.token_urlsafe):
        self.path, self.clock, self.randbelow, self.new_token = path, clock, randbelow, token
        self.lock = threading.Lock()
        self.code = ""
        self.limits = Limits(clock=monotonic)
        self.devices = self.load()

    def load(self):
        try:
            with open(self.path, encoding="utf-8") as stored:
                devices = json.load(stored).get("devices")
        except (OSError, ValueError, AttributeError):
            return []
        if not isinstance(devices, list):
            return []
        return [device for device in devices if isinstance(device, dict) and isinstance(device.get("hash"), str)
                and len(device["hash"]) == 64][-MAX_DEVICES:]

    def save(self):
        folder = os.path.dirname(self.path)
        if folder:
            os.makedirs(folder, exist_ok=True)
        temporary = self.path + ".tmp"
        with open(temporary, "w", encoding="utf-8") as stored:
            json.dump({"devices": self.devices}, stored)
        os.replace(temporary, self.path)

    def open(self):
        """A new code: the dialog has opened. Every opening gets its own."""
        with self.lock:
            self.code = "{:0{}d}".format(self.randbelow(10 ** CODE_DIGITS), CODE_DIGITS)
            return self.code

    def close(self):
        with self.lock:
            self.code = ""

    @property
    def is_open(self):
        return bool(self.code)

    def count(self):
        with self.lock:
            return len(self.devices)

    def pair(self, client, typed):
        """("paired", token), ("wrong", None), ("wait", seconds) or ("closed", None): no dialog, no code."""
        with self.lock:
            wait = self.limits.wait(client)
            if wait:
                return "wait", wait
            if not self.code:
                return "closed", None
            typed = typed if isinstance(typed, str) else ""
            right = (len(typed) == CODE_DIGITS and typed.isdigit() and typed.isascii()
                     and hmac.compare_digest(typed, self.code))
            if not right:
                self.limits.wrong(client)
                wait = self.limits.wait(client)
                return ("wait", wait) if wait else ("wrong", None)
            self.limits.forgive(client)
            token = self.new_token(TOKEN_BYTES)
            self.devices = (self.devices + [{"hash": digest(token), "since": int(self.clock())}])[-MAX_DEVICES:]
            try:
                self.save()
            except OSError:  # kept for this run: paired until Kodi stops
                pass
            return "paired", token

    def valid(self, token):
        if not token or len(token) > 128:
            return False
        hashed = digest(token)
        with self.lock:
            found = False
            for device in self.devices:
                found = hmac.compare_digest(device["hash"], hashed) or found
            return found

    def forget(self):
        """Olvidar dispositivos: every browser has to pair again."""
        with self.lock:
            self.devices = []
            try:
                self.save()
            except OSError:
                pass


# ----- the pace while something plays ----------------------------------------------------------------

class Pace(object):
    """At most rate bytes a second over every upload together: wait(n) after n bytes written says how long
    to sleep. Starts afresh when it has not been used for a while (or when nothing plays: reset())."""

    def __init__(self, rate=PLAYING_RATE, clock=time.monotonic):
        self.rate, self.clock = rate, clock
        self.lock = threading.Lock()
        self.next = 0.0

    def reset(self):
        with self.lock:
            self.next = 0.0

    def wait(self, nbytes):
        with self.lock:
            now = self.clock()
            start = max(now, self.next)
            self.next = start + nbytes / float(self.rate)
            return max(0.0, self.next - now)


# ----- the page -------------------------------------------------------------------------------------

def css_colours(named, names=None):
    """CSS custom properties of a theme's colours (kodyfin.palette.colours: {name: AARRGGBB}): opaque ones as
    #RRGGBB, the rest as rgba()."""
    parts = []
    for name in sorted(names or named):
        value = named.get(name)
        if not value or len(value) != 8 or "." in name:
            continue
        alpha, rgb = int(value[:2], 16), value[2:]
        if alpha == 255:
            text = "#" + rgb.upper()
        else:
            red, green, blue = (int(rgb[i:i + 2], 16) for i in (0, 2, 4))
            text = "rgba({},{},{},{:.3f})".format(red, green, blue, alpha / 255.0)
        parts.append("--{}:{}".format(name, text))
    return ";".join(parts)


def render_page(template, nonce, palette, texts, lang="es"):
    """The page as served: its nonce for the inline style and script (the CSP's), the theme's colours and the
    strings in Kodi's language."""
    data = json.dumps(texts, ensure_ascii=False, sort_keys=True).replace("<", "\\u003c")
    return (template.replace("KODYFIN_NONCE", nonce).replace("/*KODYFIN_PALETTE*/", palette)
            .replace("KODYFIN_TEXTS", data).replace("KODYFIN_LANG", lang))


def page_policy(nonce):
    return ("default-src 'none'; style-src 'nonce-{0}'; script-src 'nonce-{0}'; font-src 'self'; "
            "connect-src 'self'; img-src 'self' data:; base-uri 'none'; form-action 'none'; "
            "frame-ancestors 'none'").format(nonce)


# ----- the bridge ------------------------------------------------------------------------------------

class Hooks(object):
    """What the bridge asks of its host. Every call comes from one of its threads."""

    def texts(self):
        return {}

    def palette(self):
        return ""

    def language(self):
        return "es"

    def playing(self):
        return False

    def status(self, status):
        """What the TV's dialog shows: {"state": "receiving", index, total, name, done, size}, {"state": "done",
        "count"} or {"state": "idle"}."""

    def scan(self, names=()):
        """A batch has ended: the intake should look at Juegos now. names: the files it finished (whole, in
        Juegos' top level), SCAN_NAMES at most."""

    def paired(self, count):
        """A browser has just paired: count are paired now (the TV's dialog says so)."""

    def log(self, message):
        pass

    # The phone's (Kodyfin en el móvil): "off" when the host has none

    def key(self, name):
        """A key of phone.KEYS pressed: "ok", or "playing" (refused while something plays)."""
        return "off"

    def text(self, text, done):
        """A text typed for Buscar (or Kodi's keyboard on show): "ok" or "playing"."""
        return "off"

    def share(self, text):
        """A shared text: what was found and opened (kodyfin.share.resolve's answer, its status "playing"
        when it was found but not opened over what plays)."""
        return {"status": "off"}

    def now(self):
        """What plays, as kodyfin.phone.playing gives it."""
        return {"playing": False}

    def art(self, key):
        """(bytes, media type) of the picture of what plays, if key is its name; else None."""
        return None


class Upload(object):
    def __init__(self, request, name, started):
        self.request, self.name, self.started = request, name, started
        self.size, self.done = request.size, 0

    @property
    def left(self):
        return self.size - self.done


class _Server(socketserver.ThreadingMixIn, HTTPServer):
    # Linux and Android rebind a port its last connections still wait on; Windows would let two servers
    # share one, so a busy port is found there only without it
    allow_reuse_address = os.name != "nt"
    daemon_threads = True
    request_queue_size = 32

    def __init__(self, address, handler, bridge):
        self.bridge = bridge
        HTTPServer.__init__(self, address, handler)

    def server_bind(self):
        # HTTPServer's own looks up the host's name (socket.getfqdn), which can wait on DNS
        socketserver.TCPServer.server_bind(self)
        self.server_name, self.server_port = "kodyfin", self.server_address[1]

    def verify_request(self, request, client_address):
        return self.bridge.admit(client_address)

    def process_request_thread(self, request, client_address):
        try:
            socketserver.ThreadingMixIn.process_request_thread(self, request, client_address)
        finally:
            self.bridge.leave()


def wake(server):
    """A connection to the server's own port, so its loop looks at once whether to stop."""
    host, port = server.server_address[:2]
    try:
        socket.create_connection(("127.0.0.1" if host in ("", "0.0.0.0") else host, port), timeout=0.5).close()
    except OSError:
        pass


class Bridge(object):
    """The server: root is Juegos; page the page's template (text); fonts the skin's fonts folder, or None."""

    def __init__(self, root, pairing, page, fonts=None, hooks=None, ports=PORTS, host="",
                 clock=time.monotonic, sleep=time.sleep):
        self.root, self.pairing, self.page, self.fonts = root, pairing, page, fonts
        self.hooks = hooks or Hooks()
        self.ports, self.host, self.clock, self.sleep = ports, host, clock, sleep
        self.lock = threading.Lock()
        self.sharing = threading.Lock()  # one shared text looked up at a time
        self.slots = threading.BoundedSemaphore(MAX_UPLOADS)
        self.stopping = threading.Event()
        self.pace = Pace(clock=clock)
        self.server = self.port = None
        self.threads = []
        self.connections = 0
        self.sockets = set()
        self.flight = {}  # fold(name): Upload, the files on their way
        self.listed, self.listed_at = None, -INVENTORY_FOR  # inventory(root) and when
        self.state = "idle"  # what the TV was last told
        self.received = 0  # files written in the batch on show
        self.unscanned = []  # the names of the files written since the intake last looked
        self.ended = False  # the page said its batch is over
        self.last_activity = clock()
        self.reported = -STATUS_EVERY
        self.playing_seen = (False, -PLAYING_EVERY)

    # ----- starting and stopping -----

    def start(self):
        """Listens on the first free port of ports, cleans what an earlier run left; the port."""
        os.makedirs(self.root, exist_ok=True)
        for path in stale_parts(self.root):
            try:
                os.remove(path)
            except OSError:
                pass
        last = None
        for port in self.ports:
            try:
                self.server = _Server((self.host, port), self.handler(), self)
                break
            except OSError as error:
                last = error
        if self.server is None:
            raise OSError("no free port for Enviar juegos: {}".format(last))
        self.port = self.server.server_address[1]
        self.server.timeout = 0.5
        serving = threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.5},
                                   name="kodyfin-sendgames", daemon=True)
        keeping = threading.Thread(target=self.housekeeping, name="kodyfin-sendgames-tick", daemon=True)
        self.threads = [serving, keeping]
        for thread in self.threads:
            thread.start()
        return self.port

    @property
    def running(self):
        return self.server is not None and not self.stopping.is_set()

    def stop(self, timeout=STOP_WITHIN):
        """Stops at once: uploads under way are cut (their .part files go) and the port is free again, all
        within timeout s."""
        if self.server is None:
            return
        self.stopping.set()
        with self.lock:
            sockets = list(self.sockets)
        for connection in sockets:
            try:
                connection.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
        server, self.server = self.server, None
        # serve_forever ends at its next look, which a connection of our own brings at once (refused: stopping)
        closing = threading.Thread(target=server.shutdown, name="kodyfin-sendgames-stop", daemon=True)
        closing.start()
        wake(server)
        closing.join(timeout)
        server.server_close()
        end = time.monotonic() + timeout
        for thread in self.threads:
            thread.join(max(0.0, end - time.monotonic()))
        # An upload hears the stop at its next read (READ_POLL s at most: on Windows a shutdown wakes no
        # blocked read) and deletes its .part; a connection that only waits, unanswered, ends by itself
        while time.monotonic() < end:
            with self.lock:
                if not self.flight:
                    break
            time.sleep(0.02)

    # ----- connections -----

    def admit(self, client_address):
        if self.stopping.is_set() or not home_client(client_address[0]):
            return False
        with self.lock:
            if self.connections >= MAX_CONNECTIONS:
                return False
            self.connections += 1
            return True

    def leave(self):
        with self.lock:
            self.connections -= 1

    # ----- what is there, and room -----

    def existing(self):
        """inventory(root), trusted for INVENTORY_FOR s, with what is on its way. Called holding lock."""
        now = self.clock()
        if self.listed is None or now - self.listed_at >= INVENTORY_FOR:
            self.listed, self.listed_at = inventory(self.root), now
        merged = dict(self.listed)
        for key, upload in self.flight.items():
            merged[key] = merged.get(key, set()) | {upload.size}
        return merged

    def free(self):
        try:
            return shutil.disk_usage(self.root).free
        except OSError:
            return 0

    def reserved(self):
        return sum(upload.left for upload in self.flight.values())

    def usable(self):
        with self.lock:
            reserved = self.reserved()
        return usable(self.free(), reserved)

    def check(self, request):
        """What an upload of request would meet now, reserving nothing: ("new", name), ("exists", name),
        ("space", None) or ("full", None)."""
        with self.lock:
            status, name = place(self.existing(), request.name, request.size)
            if status == "new" and not room_for(self.free(), request.size, self.reserved()):
                return "space", None
            return status, name

    def reserve(self, request):
        """As check, and a "new" one is on its way from then on: (status, Upload or name)."""
        with self.lock:
            status, name = place(self.existing(), request.name, request.size)
            if status != "new":
                return status, name
            if not room_for(self.free(), request.size, self.reserved()):
                return "space", None
            if self.state != "receiving":  # a new batch: the count starts again, and its end is still to come
                self.received, self.ended = 0, False
            upload = Upload(request, name, self.clock())
            self.flight[fold(name)] = upload
            self.state = "receiving"
            self.last_activity = self.clock()
        self.report(force=True)
        return "new", upload

    def finish(self, upload, written, name=None):
        """An upload over; written: whole, as name (its own, unless a file took it meanwhile)."""
        name = name or upload.name
        with self.lock:
            self.flight.pop(fold(upload.name), None)
            self.last_activity = self.clock()
            if written:
                self.received += 1
                self.unscanned.append(name)
                if self.listed is not None:
                    self.listed.setdefault(fold(name), set()).add(upload.size)

    # ----- while receiving -----

    def playing(self):
        value, at = self.playing_seen
        now = self.clock()
        if now - at >= PLAYING_EVERY:
            try:
                value = bool(self.hooks.playing())
            except Exception:  # the host cannot tell: as if something played
                value = True
            self.playing_seen = (value, now)
            if not value:
                self.pace.reset()
        return value

    def paced(self, nbytes):
        """After nbytes written: sleeps while something plays, by PLAYING_RATE (in short steps, so a stop is
        heard at once)."""
        if not self.playing():
            return
        wait = self.pace.wait(nbytes)
        end = self.clock() + wait
        while not self.stopping.is_set():
            left = end - self.clock()
            if left <= 0:
                break
            self.sleep(min(left, 0.1))

    def report(self, force=False):
        """The TV's status, at most every STATUS_EVERY s: the upload started last."""
        now = self.clock()
        with self.lock:
            if not force and now - self.reported < STATUS_EVERY:
                return
            self.reported = now
            uploads = sorted(self.flight.values(), key=lambda upload: upload.started)
            if not uploads:
                return
            upload = uploads[-1]
            status = {"state": "receiving", "index": upload.request.index, "total": upload.request.total,
                      "name": upload.name, "done": upload.done, "size": upload.size}
        self.hooks.status(status)

    def batch_over(self):
        """The page has sent the last file of its batch (one that sent nothing leaves no mark for the next)."""
        with self.lock:
            if self.state == "receiving":
                self.ended = True

    def tick(self):
        """Once a second: a batch that has ended (the page said so, or SCAN_QUIET s with nothing arriving)
        has the intake look, and the TV says how many came."""
        with self.lock:
            if self.flight or self.state != "receiving":
                return
            if not self.ended and self.clock() - self.last_activity < SCAN_QUIET:
                return
            count, names = self.received, self.unscanned[:SCAN_NAMES]
            self.unscanned, self.ended = [], False
            self.state = "done" if count else "idle"
        if names:
            self.hooks.log("{} file(s) received: asking the intake to look".format(count))
            self.hooks.scan(names)
        self.hooks.status({"state": "done", "count": count} if count else {"state": "idle"})

    def housekeeping(self):
        while not self.stopping.wait(1.0):
            try:
                self.tick()
            except Exception as error:  # a bug here must not stop the server
                self.hooks.log("tick: {!r}".format(error))

    # ----- the requests -----

    def handler(self):
        bridge = self

        class Handler(BaseHTTPRequestHandler):
            server_version = "Kodyfin"
            sys_version = ""
            timeout = HEAD_TIMEOUT
            # The head is read unbuffered, so no byte of a body waits in a buffer: copy() reads the body from the
            # socket itself, with reads that time out (a buffered reader loses what it read when one does)
            rbufsize = 0

            def setup(self):
                BaseHTTPRequestHandler.setup(self)
                with bridge.lock:
                    bridge.sockets.add(self.connection)

            def finish(self):
                try:
                    BaseHTTPRequestHandler.finish(self)
                finally:
                    with bridge.lock:
                        bridge.sockets.discard(self.connection)

            def log_message(self, *args):  # nothing a client sends reaches the log
                pass

            def handle_one_request(self):
                try:
                    BaseHTTPRequestHandler.handle_one_request(self)
                except (ConnectionError, socket.timeout, OSError):
                    self.close_connection = True

            # ----- answers -----

            def common_headers(self):
                self.send_header("X-Content-Type-Options", "nosniff")
                self.send_header("Referrer-Policy", "no-referrer")
                self.send_header("X-Frame-Options", "DENY")

            def send_body(self, status, body, kind, headers=()):
                self.send_response(status)
                self.send_header("Content-Type", kind)
                self.send_header("Content-Length", str(len(body)))
                self.send_header("Connection", "close")
                self.common_headers()
                for key, value in headers:
                    self.send_header(key, value)
                self.end_headers()
                if self.command != "HEAD":
                    self.wfile.write(body)
                self.close_connection = True

            def send_json(self, status, payload, headers=()):
                body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
                self.send_body(status, body, "application/json; charset=utf-8",
                               (("Cache-Control", "no-store"),) + tuple(headers))

            def refuse(self, status, reason, **extra):
                payload = {"error": reason}
                payload.update(extra)
                headers = (("Retry-After", str(extra.get("wait", 2))),) if status == 429 else ()
                self.send_json(status, payload, headers)

            # ----- what every request must be -----

            def allowed(self, writes):
                """The Host is the TV's address; a write comes from the page itself."""
                host = self.headers.get("Host", "")
                if not host_is_address(host):
                    return False
                return not writes or same_origin(self.headers.get("Origin"), host)

            def paired(self):
                return bridge.pairing.valid(cookie_token(self.headers.get("Cookie")))

            def route(self):
                parts = urllib.parse.urlsplit(self.path)
                return parts.path, urllib.parse.parse_qs(parts.query, keep_blank_values=True)

            # ----- methods -----

            def do_GET(self):
                if not self.allowed(False):
                    return self.refuse(403, "host")
                path, query = self.route()
                if path in ("/", "/index.html"):
                    return self.serve_page()
                if path.startswith("/fonts/"):
                    return self.serve_font(path[len("/fonts/"):])
                if path == "/api/state":
                    return self.send_json(200, self.state())
                if path == "/api/check":
                    return self.check(query)
                if path == "/api/playing":
                    return self.playing()
                if path == "/api/art":
                    return self.art(query)
                if path == "/favicon.ico":
                    return self.send_body(204, b"", "text/plain")
                return self.refuse(404, "missing")

            def do_HEAD(self):
                self.do_GET()

            def do_POST(self):
                if not self.allowed(True):
                    return self.drop(403, "origin")
                path, _ = self.route()
                if path == "/api/pair":
                    return self.pair()
                if path == "/api/done":
                    self.drop_body(4096)
                    if not self.paired():
                        return self.refuse(401, "pair")
                    bridge.batch_over()
                    return self.send_json(200, {"ok": True})
                if path in ("/api/key", "/api/text", "/api/share"):
                    return self.phone(path)
                return self.drop(404, "missing")

            def do_PUT(self):
                if not self.allowed(True):
                    return self.drop(403, "origin")
                path, query = self.route()
                if path != "/api/upload":
                    return self.drop(404, "missing")
                return self.upload(query)

            # ----- what each serves -----

            def state(self):
                """What the page needs to start: the room left only for a paired browser."""
                paired = self.paired()
                return {"paired": paired, "free": bridge.usable() if paired else 0, "max": MAX_FILE,
                        "keep": KEEP_FREE, "uploads": MAX_UPLOADS, "extensions": sorted(games.ACCEPTED),
                        "open": bridge.pairing.is_open}

            def serve_page(self):
                nonce = secrets.token_urlsafe(16)
                hooks = bridge.hooks
                body = render_page(bridge.page, nonce, hooks.palette(), hooks.texts(), hooks.language()).encode("utf-8")
                self.send_body(200, body, "text/html; charset=utf-8",
                               (("Cache-Control", "no-store"), ("Content-Security-Policy", page_policy(nonce))))

            def serve_font(self, name):
                if name not in FONTS or not bridge.fonts:
                    return self.refuse(404, "missing")
                try:
                    with open(os.path.join(bridge.fonts, name), "rb") as font:
                        body = font.read()
                except OSError:
                    return self.refuse(404, "missing")
                self.send_body(200, body, "font/ttf", (("Cache-Control", "public, max-age=604800"),))

            def check(self, query):
                if not self.paired():
                    return self.refuse(401, "pair")
                try:
                    request = file_request(query)
                except Refused as refused:
                    return self.send_json(200, {"status": "refused", "reason": refused.reason})
                status, name = bridge.check(request)
                if status in ("space", "full"):
                    return self.send_json(200, {"status": "refused", "reason": status, "free": bridge.usable()})
                return self.send_json(200, {"status": "ok" if status == "new" else status, "name": name})

            def pair(self):
                length = whole((self.headers.get("Content-Length") or "").strip(), 4)
                if length is None or length > 256:
                    return self.drop(400, "request")
                try:
                    typed = json.loads(self.read_exactly(length).decode("utf-8") or "{}").get("code")
                except (ValueError, AttributeError, UnicodeDecodeError):
                    typed = None
                outcome, value = bridge.pairing.pair(self.client_address[0], typed)
                if outcome == "paired":
                    count = bridge.pairing.count()
                    bridge.hooks.log("a browser was paired ({} in all)".format(count))
                    bridge.hooks.paired(count)
                    cookie = "{}={}; Max-Age={}; Path=/; HttpOnly; SameSite=Strict".format(COOKIE, value, COOKIE_AGE)
                    return self.send_json(200, {"paired": True}, (("Set-Cookie", cookie),))
                if outcome == "wait":
                    return self.refuse(429, "wait", wait=value)
                if outcome == "closed":
                    return self.refuse(409, "closed")
                return self.refuse(403, "wrong")

            # ----- the phone -----

            def phone(self, path):
                """A key, a text or a shared text from a paired browser, done by the host."""
                if not self.paired():
                    return self.drop(401, "pair")
                length = whole((self.headers.get("Content-Length") or "").strip(), 6)
                if length is None or length > PHONE_BODY:
                    return self.drop(413 if length else 411, "request")
                try:
                    body = json.loads(self.read_exactly(length).decode("utf-8") or "{}")
                except (ValueError, UnicodeDecodeError):
                    body = None
                if not isinstance(body, dict):
                    return self.refuse(400, "request")
                try:
                    if path == "/api/key":
                        if body.get("key") not in phone.KEYS:
                            return self.refuse(400, "key")
                        return self.done(bridge.hooks.key(body["key"]))
                    text = body.get("text")
                    if path == "/api/text":
                        if not isinstance(text, str) or len(text) > phone.TEXT_MAX:
                            return self.refuse(400, "text")
                        return self.done(bridge.hooks.text(phone.clean_text(text), body.get("done") is True))
                    if not isinstance(text, str) or not text.strip() or len(text) > SHARE_MAX:
                        return self.refuse(400, "text")
                    if not bridge.sharing.acquire(blocking=False):
                        return self.refuse(429, "busy", wait=2)
                    try:
                        answer = bridge.hooks.share(text)
                    finally:
                        bridge.sharing.release()
                    return self.send_json(200, answer if isinstance(answer, dict) else {"status": "unknown"})
                except Exception as error:  # the host's bug: the page hears of it, the server goes on
                    bridge.hooks.log("phone: {!r}".format(error))
                    return self.refuse(500, "tv")

            def done(self, outcome):
                if outcome == "off":
                    return self.refuse(503, "off")
                return self.send_json(409 if outcome == "playing" else 200, {"status": outcome or "ok"})

            def playing(self):
                if not self.paired():
                    return self.refuse(401, "pair")
                try:
                    state = bridge.hooks.now()
                except Exception as error:
                    bridge.hooks.log("phone: {!r}".format(error))
                    state = None
                return self.send_json(200, state if isinstance(state, dict) else {"playing": False})

            def art(self, query):
                if not self.paired():
                    return self.refuse(401, "pair")
                key = first(query, "v") or ""
                try:
                    found = bridge.hooks.art(key) if key.isalnum() and len(key) <= 40 else None
                except Exception as error:
                    bridge.hooks.log("phone: {!r}".format(error))
                    found = None
                if not found:
                    return self.refuse(404, "missing")
                body, kind = found
                self.send_body(200, body, kind, (("Cache-Control", "private, max-age=86400"),))

            # ----- an upload -----

            def read_exactly(self, length):
                """A small body whole (the reader is unbuffered: each read gives what has come)."""
                parts, left = [], length
                try:
                    while left > 0:
                        chunk = self.rfile.read(left)
                        if not chunk:
                            break
                        parts.append(chunk)
                        left -= len(chunk)
                except OSError:
                    pass
                return b"".join(parts)

            def drop_body(self, limit):
                """Reads a refused request's body up to limit: a socket closed with unread data is reset, and the
                browser would see no answer. Past the limit the answer goes anyway, and the connection closes."""
                length = whole((self.headers.get("Content-Length") or "").strip()) or 0
                left = min(length, limit)
                try:
                    while left > 0:
                        chunk = self.rfile.read(min(left, 65536))
                        if not chunk:
                            break
                        left -= len(chunk)
                except (OSError, ValueError):
                    pass

            def drop(self, status, reason, **extra):
                self.drop_body(1 << 20)
                self.refuse(status, reason, **extra)

            def upload(self, query):
                if not self.paired():
                    return self.drop(401, "pair")
                try:
                    request = upload_request(query, self.headers)
                except Refused as refused:
                    return self.drop(refused.status, refused.reason)
                # The body waits in the socket until a slot frees: two files at a time
                if not bridge.slots.acquire(timeout=SLOT_WAIT):
                    return self.drop(429, "busy", wait=2)
                try:
                    if bridge.stopping.is_set():
                        return self.refuse(503, "stopping")
                    status, upload = bridge.reserve(request)
                    if status == "exists":  # the page checks first: only a race gets here
                        self.drop_body(1 << 20)
                        return self.send_json(200, {"status": "exists", "name": upload})
                    if status in ("space", "full"):
                        return self.drop(507 if status == "space" else 409, status, free=bridge.usable())
                    self.receive(upload)
                finally:
                    bridge.slots.release()

            def receive(self, upload):
                final = os.path.join(bridge.root, upload.name)
                part = final + PART
                written = False
                try:
                    try:
                        os.remove(part)  # one an earlier run left: no upload of this name is under way
                    except OSError:
                        pass
                    with open(part, "xb") as handle:
                        self.copy(handle, upload)
                        handle.flush()
                        os.fsync(handle.fileno())
                        if handle.tell() != upload.size:
                            raise _Cut()
                    final = self.free_final(upload)
                    os.replace(part, final)
                    written = True
                except _Cut:
                    self.close_connection = True
                    bridge.hooks.log("an upload was cut short ({} of {} bytes)".format(upload.done, upload.size))
                    return  # the client is gone, or will see the connection close
                except OSError as error:
                    bridge.hooks.log("an upload could not be written: {}".format(error.strerror or error))
                    return self.refuse(500, "disk")
                finally:
                    if not written:
                        try:
                            os.remove(part)
                        except OSError:
                            pass
                    bridge.finish(upload, written, os.path.basename(final))
                name = os.path.basename(final)
                self.send_json(201, {"status": "sent", "name": name})

            def free_final(self, upload):
                """The name to give the file: its own, unless something put a file there meanwhile."""
                final = os.path.join(bridge.root, upload.name)
                number = 2
                while os.path.exists(final) and number <= MAX_NUMBER:
                    final = os.path.join(bridge.root, numbered(upload.name, number))
                    number += 1
                return final

            def copy(self, handle, upload):
                """The body to the file, a CHUNK at a time, straight from the socket (the head was read unbuffered:
                nothing of the body waits elsewhere), each read READ_POLL s at most so a stop is heard."""
                connection = self.connection
                connection.settimeout(READ_POLL)
                buffer = bytearray(CHUNK)
                view = memoryview(buffer)
                left, idle = upload.size, 0.0
                while left:
                    want, filled = min(CHUNK, left), 0
                    while filled < want:
                        if bridge.stopping.is_set():
                            raise _Cut()
                        try:
                            got = connection.recv_into(view[filled:want])
                        except socket.timeout:
                            idle += READ_POLL
                            if idle >= SOCKET_TIMEOUT:
                                raise _Cut()
                            continue
                        except OSError:
                            raise _Cut()
                        if not got:
                            raise _Cut()
                        idle = 0.0
                        filled += got
                    handle.write(view[:filled])
                    left -= filled
                    upload.done += filled
                    bridge.last_activity = bridge.clock()
                    bridge.report()
                    bridge.paced(filled)

        return Handler


class _Cut(Exception):
    """The body stopped before its end: the client left, timed out, or the bridge is stopping."""
