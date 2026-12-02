"""The soundbar's Modo noche and Mejora de diálogos (spec: Soundbar): the household's Sonos Beam, on the
TV's HDMI eARC, read and switched through the speaker's own local control on the home network, with no
account and no cloud.

Pure: no Kodi. service.kodyfin (resources/lib/sonosservice.py) finds the speaker, keeps its address
(FILENAME in its profile) and publishes Window(Home)'s kodyfin.sonos (a soundbar answers: the player's
Audio y subtítulos panel shows its two switches), kodyfin.sonos.night and kodyfin.sonos.speech.

The speaker: Sonos players answer UPnP on port 1400. An SSDP M-SEARCH for the ZonePlayer device (search)
brings each one's LOCATION, its device description (describe), where the MediaRenderer's
RenderingControl service takes SOAP's GetEQ and SetEQ with EQType NightMode and DialogLevel (Speech
enhancement), 0 or 1. Only a soundbar reads them: a speaker without HDMI answers a UPnP fault, so find()
takes the first that reads NightMode, the one kept first. tools/sonos_probe.py checks these routes
against a speaker's own description and its RenderingControl SCPD (check_scpd), read only.

Modo noche automático (the service's sonos_night, off by default; Nights): a film or an episode that
starts from NIGHT_FROM to NIGHT_UNTIL turns Night mode on when it is off, and Kodyfin puts it back
PUT_BACK_AFTER after the video ends (another one starting meanwhile keeps it), or as a film or an
episode starts by day. What the household sets stays theirs: a switch turned in the panel takes over
(turned off at night, the night leaves it off until the morning), as does a speaker found off after
Kodyfin had turned it on (Sonos' app), and one found on already is never put back.
"""

import json
import os
import socket
import time
import urllib.parse
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

PORT = 1400
SSDP = ("239.255.255.250", 1900)
ZONE_PLAYER = "urn:schemas-upnp-org:device:ZonePlayer:1"
MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
RENDERING = "urn:schemas-upnp-org:service:RenderingControl:1"
DEVICE = "{urn:schemas-upnp-org:device-1-0}"
SERVICE = "{urn:schemas-upnp-org:service-1-0}"
SOAP = "http://schemas.xmlsoap.org/soap/envelope/"
DESCRIPTION = "/xml/device_description.xml"  # where a speaker's LOCATION points

NIGHT, SPEECH = "NightMode", "DialogLevel"
SWITCHES = {"night": NIGHT, "speech": SPEECH}  # the panel's names, and the EQType each sets
# What the calls send and read, as the SCPD must list them (check_scpd)
ACTIONS = {"GetEQ": (("InstanceID", "in"), ("EQType", "in"), ("CurrentValue", "out")),
           "SetEQ": (("InstanceID", "in"), ("EQType", "in"), ("DesiredValue", "in"))}

SEARCH_FOR = 2.0  # s the replies to a search are awaited
SEARCH_SENDS = 2  # an M-SEARCH goes this many times: UDP may lose one
TIMEOUT = 1.5  # s for a request to a speaker on the home network
LARGEST = 256 * 1024  # bytes read of an answer at most

VERSION = 1
FILENAME = "sonos.json"  # the service's profile: the speaker found, and what the night turned on

NIGHT_FROM = 23 * 60  # minutes past midnight, local time: a film starting from then...
NIGHT_UNTIL = 7 * 60  # ...until this hour starts in Night mode
KINDS = ("movie", "episode")  # what the night turns it on for (NowPlaying's kind)
PUT_BACK_AFTER = 60  # s after the video ends: the next episode or film starting meanwhile keeps it on
RETRY = 10 * 60  # s before a put back the speaker did not take is tried again


class SonosError(Exception):
    """A speaker that did not answer, or answered a fault (code: UPnP's errorCode, as text)."""

    def __init__(self, message, code=None):
        super().__init__(message)
        self.code = code


def local(tag):
    return tag.rsplit("}", 1)[-1]


def _http(method, url, body=None, headers=None, timeout=TIMEOUT):
    """(status, body) of one plain HTTP request on the home network."""
    import http.client
    parts = urllib.parse.urlsplit(url)
    connection = http.client.HTTPConnection(parts.hostname, parts.port or 80, timeout=timeout)
    try:
        connection.request(method, parts.path or "/", body, headers or {})
        response = connection.getresponse()
        return response.status, response.read(LARGEST)
    except (OSError, http.client.HTTPException) as error:
        raise SonosError("no answer ({})".format(type(error).__name__))
    finally:
        connection.close()


# ----- finding it --------------------------------------------------------------------------------------

def search_message(mx=1):
    return ('M-SEARCH * HTTP/1.1\r\nHOST: {}:{}\r\nMAN: "ssdp:discover"\r\nMX: {}\r\nST: {}\r\n\r\n'
            .format(SSDP[0], SSDP[1], mx, ZONE_PLAYER)).encode("ascii")


def location_of(reply):
    """The LOCATION of an SSDP reply from a Sonos ZonePlayer (an http URL), None for any other."""
    lines = reply.decode("latin-1").split("\r\n") if isinstance(reply, bytes) else reply.split("\r\n")
    if not lines[0].upper().startswith("HTTP/1.1 200"):
        return None
    headers = {}
    for line in lines[1:]:
        name, colon, value = line.partition(":")
        if colon:
            headers[name.strip().lower()] = value.strip()
    if headers.get("st") != ZONE_PLAYER:
        return None
    location = headers.get("location", "")
    parts = urllib.parse.urlsplit(location)
    return location if parts.scheme == "http" and parts.hostname else None


def local_addresses():
    """This device's own IPv4 addresses as the system names them, loopback left out: a search goes out
    on each too, for a computer with several networks (on Android: none, the default route alone)."""
    try:
        infos = socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)
    except OSError:
        return []
    return sorted({info[4][0] for info in infos if not info[4][0].startswith("127.")})


def search(timeout=SEARCH_FOR, interfaces=None, make_socket=None):
    """The device descriptions' URLs of the Sonos players that answer an M-SEARCH within timeout s, in
    the order they answered. interfaces: the addresses to send from besides the default route."""
    sock = make_socket() if make_socket else socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    found = []
    try:
        sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 2)
        message = search_message()
        routes = (None,) + tuple(local_addresses() if interfaces is None else interfaces)
        for _ in range(SEARCH_SENDS):
            for route in routes:
                try:
                    if route:
                        sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton(route))
                    sock.sendto(message, SSDP)
                except OSError:
                    continue
        end = time.monotonic() + timeout
        while True:
            left = end - time.monotonic()
            if left <= 0:
                break
            sock.settimeout(left)
            try:
                data, _ = sock.recvfrom(8192)
            except socket.timeout:
                break
            except OSError:  # Windows tells an ICMP unreachable as a reset: read on
                time.sleep(0.05)
                continue
            location = location_of(data)
            if location and location not in found:
                found.append(location)
    finally:
        sock.close()
    return found


def describe(text, location):
    """The speaker a device description tells, as kept: host, port, control (its RenderingControl's
    control path), scpd (that service's description), name (its room), model and udn. None without a
    MediaRenderer's RenderingControl (a Boost, a Bridge) or for anything else."""
    try:
        root = ET.fromstring(text)
    except ET.ParseError:
        return None
    device = root.find(DEVICE + "device")
    if device is None:
        return None
    control = scpd = None
    for inner in root.iter(DEVICE + "device"):
        if (inner.findtext(DEVICE + "deviceType") or "").strip() != MEDIA_RENDERER:
            continue
        for service in inner.iter(DEVICE + "service"):
            if (service.findtext(DEVICE + "serviceType") or "").strip() == RENDERING:
                control = (service.findtext(DEVICE + "controlURL") or "").strip()
                scpd = (service.findtext(DEVICE + "SCPDURL") or "").strip()
    parts = urllib.parse.urlsplit(location)
    if not control or not parts.hostname:
        return None
    return {"host": parts.hostname, "port": parts.port or 80,
            "control": urllib.parse.urlsplit(urllib.parse.urljoin(location, control)).path,
            "scpd": urllib.parse.urlsplit(urllib.parse.urljoin(location, scpd)).path if scpd else "",
            "name": (device.findtext(DEVICE + "roomName") or "").strip(),
            "model": (device.findtext(DEVICE + "modelName") or "").strip(),
            "udn": (device.findtext(DEVICE + "UDN") or "").strip()}


def url_of(speaker, path):
    return "http://{}:{}{}".format(speaker["host"], speaker["port"], path)


def find(kept=None, send=_http, searcher=search, pause=lambda: False):
    """The soundbar on the home network: each player that answers a search, described, and the first
    that reads its NightMode (the one kept first, by its udn, should there be several); None when none
    does. pause() runs before each request and stops the search when it returns True."""
    speakers = []
    for location in searcher():
        if pause():
            return None
        try:
            status, body = send("GET", location, None, {}, TIMEOUT)
        except SonosError:
            continue
        speaker = describe(body, location) if status == 200 else None
        if speaker:
            speakers.append(speaker)
    if kept:
        speakers.sort(key=lambda speaker: speaker["udn"] != kept.get("udn"))
    for speaker in speakers:
        if pause():
            return None
        try:
            get_eq(speaker, NIGHT, send)
        except SonosError:
            continue
        return speaker
    return None


def nearby(speaker):
    """Whether the speaker is this device itself (tools/sonos_probe.py fake): the dry run's writes reach
    only such a one."""
    return speaker.get("host", "").startswith("127.") or speaker.get("host") == "localhost"


# ----- its calls -----------------------------------------------------------------------------------

def envelope(action, arguments):
    inner = "".join("<{0}>{1}</{0}>".format(name, escape(str(value))) for name, value in arguments)
    return ('<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="{0}" s:encodingStyle='
            '"http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:{1} xmlns:u="{2}">{3}</u:{1}></s:Body>'
            '</s:Envelope>').format(SOAP, action, RENDERING, inner).encode("utf-8")


def answer(status, body, action):
    """The out arguments of a SOAP answer to action, by name; SonosError for a fault (with UPnP's
    errorCode) or anything else."""
    try:
        root = ET.fromstring(body)
    except ET.ParseError:
        raise SonosError("{}: HTTP {}, not XML".format(action, status))
    if status == 200:
        for element in root.iter():
            if local(element.tag) == action + "Response":
                return {local(child.tag): (child.text or "").strip() for child in element}
    codes = [(element.text or "").strip() for element in root.iter() if local(element.tag) == "errorCode"]
    code = codes[0] if codes else None
    raise SonosError("{}: HTTP {}{}".format(action, status, ", UPnP error " + code if code else ""), code)


def call(speaker, action, arguments, send=_http, timeout=TIMEOUT):
    headers = {"Content-Type": 'text/xml; charset="utf-8"', "SOAPACTION": '"{}#{}"'.format(RENDERING, action)}
    status, body = send("POST", url_of(speaker, speaker["control"]), envelope(action, arguments), headers, timeout)
    return answer(status, body, action)


def get_eq(speaker, kind, send=_http, timeout=TIMEOUT):
    """The speaker's value of an EQType (NIGHT, SPEECH), as a number."""
    values = call(speaker, "GetEQ", (("InstanceID", 0), ("EQType", kind)), send, timeout)
    try:
        return int(values.get("CurrentValue", ""))
    except ValueError:
        raise SonosError("GetEQ {}: no CurrentValue".format(kind))


def set_eq(speaker, kind, value, send=_http, timeout=TIMEOUT):
    call(speaker, "SetEQ", (("InstanceID", 0), ("EQType", kind), ("DesiredValue", int(value))), send, timeout)


def check_scpd(text):
    """What the RenderingControl SCPD lacks of ACTIONS (each action, and each argument with its
    direction), as lines; empty when everything is there."""
    try:
        root = ET.fromstring(text)
    except ET.ParseError:
        return ["the SCPD is not XML"]
    actions = {}
    for action in root.iter(SERVICE + "action"):
        arguments = {(argument.findtext(SERVICE + "name") or "").strip():
                     (argument.findtext(SERVICE + "direction") or "").strip()
                     for argument in action.iter(SERVICE + "argument")}
        actions[(action.findtext(SERVICE + "name") or "").strip()] = arguments
    missing = []
    for name, wanted in ACTIONS.items():
        if name not in actions:
            missing.append("no action " + name)
            continue
        for argument, direction in wanted:
            if actions[name].get(argument) != direction:
                missing.append("{}: no {} argument {}".format(name, direction, argument))
    return missing


# ----- what the service keeps -------------------------------------------------------------------------

def load(path):
    """What the service keeps ({"speaker": ..., "nights": Nights.kept()}), {} when none or of another
    version."""
    try:
        with open(path, encoding="utf-8") as stored:
            state = json.load(stored)
    except (OSError, ValueError):
        return {}
    return state if isinstance(state, dict) and state.get("version") == VERSION else {}


def save(path, speaker, nights):
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path + ".tmp", "w", encoding="utf-8") as stored:
        json.dump({"version": VERSION, "speaker": speaker, "nights": nights.kept()}, stored, ensure_ascii=False,
                  separators=(",", ":"))
    os.replace(path + ".tmp", path)


# ----- Modo noche automático ---------------------------------------------------------------------------

def is_night(wall):
    """Whether wall (time.time()) falls from NIGHT_FROM to NIGHT_UNTIL, local time."""
    moment = time.localtime(wall)
    minutes = moment.tm_hour * 60 + moment.tm_min
    return minutes >= NIGHT_FROM or minutes < NIGHT_UNTIL


def next_morning(wall):
    """The first NIGHT_UNTIL after wall, local time."""
    moment = time.localtime(wall)
    for days in (0, 1):
        morning = time.mktime((moment.tm_year, moment.tm_mon, moment.tm_mday + days, NIGHT_UNTIL // 60,
                               NIGHT_UNTIL % 60, 0, 0, 0, -1))
        if morning > wall:
            return morning
    return wall + 86400


class Nights(object):
    """Modo noche automático's memory and choices, apart from the speaker: the service reads and sets,
    and says what it found and did. Kept (kept()): auto, Kodyfin turned Night mode on by itself and puts
    it back; held, until when (wall clock) a switch turned off by hand keeps the night from turning it on
    again. back_at (monotonic, not kept): when to put back what the night turned on."""

    def __init__(self, state=None):
        state = state if isinstance(state, dict) else {}
        self.auto = bool(state.get("auto"))
        try:
            self.held = float(state.get("held") or 0)
        except (TypeError, ValueError):
            self.held = 0.0
        self.back_at = None

    def kept(self):
        return {"auto": self.auto, "held": self.held}

    def started(self, kind, wall, enabled):
        """A video of kind starts at wall: "read" (read Night mode, then found()), "back" (put it back off,
        then put_back()) or None."""
        if kind not in KINDS:
            return None
        self.back_at = None  # what was due waits for this one's end
        if is_night(wall):
            return "read" if enabled and wall >= self.held else None
        return "back" if self.auto else None

    def found(self, on, wall):
        """What the read said as a film or an episode starts at night: "set" to turn Night mode on."""
        if on:
            return None
        if self.auto:  # Kodyfin turned it on, and it is off: the household turned it off (Sonos' app)
            self.touched(False, wall)
            return None
        return "set"

    def turned_on(self):
        self.auto = True

    def stopped(self, now):
        """The video ended at now (monotonic): what the night turned on goes after PUT_BACK_AFTER."""
        if self.auto:
            self.back_at = now + PUT_BACK_AFTER

    def due(self, now):
        return self.auto and self.back_at is not None and now >= self.back_at

    def put_back(self):
        self.auto, self.back_at = False, None

    def retry(self, now):
        """The speaker did not take the put back: again after RETRY."""
        self.back_at = now + RETRY

    def touched(self, on, wall):
        """The household flipped Night mode: theirs from then on. Turned off at night, the night leaves it
        off until the morning."""
        self.auto, self.back_at = False, None
        self.held = next_morning(wall) if not on and is_night(wall) else 0.0
