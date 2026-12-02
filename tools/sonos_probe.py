"""Check the Sonos soundbar's local control against what kodyfin.sonos relies on, read only.

Usage:
  python tools/sonos_probe.py check [--host ADDRESS]
  python tools/sonos_probe.py fake [--port 1400] [--pc] [--night 0|1] [--speech 0|1]

check: an SSDP search for Sonos players (or the one at --host, port 1400, past a network that drops
multicast), then for each: its device description (/xml/device_description.xml), where the
MediaRenderer must offer RenderingControl; that service's own SCPD, which must list GetEQ (InstanceID,
EQType in, CurrentValue out) and SetEQ (InstanceID, EQType, DesiredValue in) (kodyfin.sonos.ACTIONS);
and GetEQ of NightMode and DialogLevel, which only a soundbar answers. Never SetEQ: that changes the
household's sound. Addresses print masked.

fake: a soundbar of its own on 127.0.0.1 for the PC's Kodi, from tests/fixtures/sonos (an invented
Beam), keeping Night mode and Speech enhancement in memory and printing each call. --pc writes the PC
Kodi's service.kodyfin/sonos.json pointing at it (the service reads it as it starts: restart the service
after), and puts back what was there when the fake stops (Ctrl+C). The service's writes reach such a
speaker even in a dry run (kodyfin.sonos.nearby).
"""

import argparse
import glob
import os
import re
import shutil
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "addons" / "script.module.kodyfin" / "lib"))

from kodyfin import sonos  # noqa: E402

FIXTURES = ROOT / "tests" / "fixtures" / "sonos"
CONTROL = "/MediaRenderer/RenderingControl/Control"


def masked(host):
    parts = host.split(".")
    return ".".join(parts[:2] + ["*"] * (len(parts) - 2)) if len(parts) == 4 else "<host>"


def check(host=None):
    locations = (["http://{}:{}{}".format(host, sonos.PORT, sonos.DESCRIPTION)] if host else
                 sonos.search(timeout=3.0))
    if not locations:
        print("No Sonos player answered the search (a network that drops multicast? try --host).")
        return 1
    print("{} Sonos player(s) answered.".format(len(locations)))
    failures = 0
    for location in locations:
        address = masked(location.split("//", 1)[1].split(":", 1)[0])
        try:
            status, body = sonos._http("GET", location)
        except sonos.SonosError as error:
            print("- {}: its description did not come ({})".format(address, error))
            failures += 1
            continue
        speaker = sonos.describe(body, location) if status == 200 else None
        if not speaker:
            print("- {}: HTTP {}, no MediaRenderer with RenderingControl".format(address, status))
            continue
        print("- {} at {}, room {!r}: RenderingControl at {}".format(speaker["model"], address, speaker["name"],
                                                                     speaker["control"]))
        try:
            status, scpd = sonos._http("GET", sonos.url_of(speaker, speaker["scpd"]))
            missing = sonos.check_scpd(scpd) if status == 200 else ["its SCPD: HTTP {}".format(status)]
        except sonos.SonosError as error:
            missing = ["its SCPD did not come ({})".format(error)]
        print("  SCPD {}: {}".format(speaker["scpd"], "; ".join(missing) if missing else "GetEQ and SetEQ as used"))
        failures += bool(missing)
        for name, kind in sonos.SWITCHES.items():
            try:
                print("  GetEQ {}: {}".format(kind, sonos.get_eq(speaker, kind)))
            except sonos.SonosError as error:
                print("  GetEQ {}: {} (not a soundbar?)".format(kind, error))
    return 1 if failures else 0


class FakeSoundbar(BaseHTTPRequestHandler):
    values = {sonos.NIGHT: 0, sonos.SPEECH: 0}
    files = {sonos.DESCRIPTION: "device_description.xml", "/xml/RenderingControl1.xml": "RenderingControl1.xml"}

    def log_message(self, *args):
        pass

    def reply(self, status, body, kind="text/xml; charset=\"utf-8\""):
        data = body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        name = self.files.get(self.path)
        if not name:
            self.reply(404, "")
            return
        print("GET", self.path)
        self.reply(200, (FIXTURES / name).read_text(encoding="utf-8"))

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode("utf-8")
        action = self.headers.get("SOAPACTION", "").strip('"').rpartition("#")[2]
        kind = (re.search(r"<EQType>([^<]*)</EQType>", body) or [None, ""])[1]
        if self.path != CONTROL or action not in sonos.ACTIONS or kind not in self.values:
            print("refused:", self.path, action, kind)
            self.reply(500, '<s:Envelope xmlns:s="{}"><s:Body><s:Fault><detail><UPnPError xmlns="urn:schemas-upnp-'
                       'org:control-1-0"><errorCode>402</errorCode></UPnPError></detail></s:Fault></s:Body>'
                       '</s:Envelope>'.format(sonos.SOAP))
            return
        if action == "SetEQ":
            self.values[kind] = int(re.search(r"<DesiredValue>(-?\d+)</DesiredValue>", body).group(1))
            out = ""
        else:
            out = "<CurrentValue>{}</CurrentValue>".format(self.values[kind])
        print(action, kind, self.values[kind])
        self.reply(200, '<s:Envelope xmlns:s="{0}"><s:Body><u:{1}Response xmlns:u="{2}">{3}</u:{1}Response>'
                        '</s:Body></s:Envelope>'.format(sonos.SOAP, action, sonos.RENDERING, out))


def pc_profile():
    homes = glob.glob(os.path.expandvars(r"%LOCALAPPDATA%\Packages\XBMCFoundation.Kodi_*\LocalCache\Roaming\Kodi"))
    if not homes:
        sys.exit("No PC Kodi found")
    return Path(homes[0]) / "userdata" / "addon_data" / "service.kodyfin" / sonos.FILENAME


def fake(port, pc, night, speech):
    FakeSoundbar.values = {sonos.NIGHT: night, sonos.SPEECH: speech}
    server = ThreadingHTTPServer(("127.0.0.1", port), FakeSoundbar)
    kept = None
    if pc:
        kept = pc_profile()
        if kept.exists():
            shutil.copyfile(kept, str(kept) + ".before")
        speaker = sonos.describe((FIXTURES / "device_description.xml").read_text(encoding="utf-8"),
                                 "http://127.0.0.1:{}{}".format(port, sonos.DESCRIPTION))
        sonos.save(str(kept), speaker, sonos.Nights())
        print("The PC Kodi's service keeps this fake now: restart service.kodyfin")
    print("A fake soundbar on 127.0.0.1:{} (Ctrl+C ends it)".format(port))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        if kept:
            before = Path(str(kept) + ".before")
            if before.exists():
                os.replace(before, kept)
            else:
                kept.unlink(missing_ok=True)
            print("The PC Kodi's sonos.json put back")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    checking = commands.add_parser("check")
    checking.add_argument("--host")
    faking = commands.add_parser("fake")
    faking.add_argument("--port", type=int, default=sonos.PORT)
    faking.add_argument("--pc", action="store_true")
    faking.add_argument("--night", type=int, default=0)
    faking.add_argument("--speech", type=int, default=0)
    arguments = parser.parse_args()
    if arguments.command == "check":
        return check(arguments.host)
    fake(arguments.port, arguments.pc, arguments.night, arguments.speech)
    return 0


if __name__ == "__main__":
    sys.exit(main())
