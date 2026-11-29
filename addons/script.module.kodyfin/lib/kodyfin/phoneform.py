"""A page on the phone for what is long to type with a remote: the setup wizard's TMDb key, an
OpenSubtitles account, Trakt's client id, Jellyfin's address. The TV shows a QR code of the page's
address (kodyfin.qr); the phone's camera opens it, the user pastes or types, and the values reach
the wizard, which checks them and says on both screens whether they were taken.

A small web server on the home network, open only while a step waits for the values, on a path
with a random part (TOKEN_LENGTH characters) that only someone who sees the TV knows. Plain HTTP,
as Kodi's own web server: the values cross the home network only. Nothing it receives is kept or
logged: the wizard hands each value to where it belongs.

Pure: no Kodi.
"""

import html
import os
import secrets
import threading
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# 8096 is Jellyfin's own port: left alone. 0: any free one, as a last resort.
PORTS = (8095, 8097, 8099, 0)
TOKEN_LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"
TOKEN_LENGTH = 6
MAX_BODY = 8192  # bytes: a v4 TMDb token is about 250 characters
DRAIN_LIMIT = 16 * MAX_BODY  # bytes of a refused body read before answering

# Our look on the phone: the ground, surface, line and text colours of the TV (spec: Visual system)
PAGE = """<!doctype html>
<html lang="{lang}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{title}</title>
<style>
:root{{color-scheme:dark}}
body{{margin:0; background:#0A0B0E; color:#F4F5F7; font:17px/1.45 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}}
main{{max-width:520px; margin:0 auto; padding:32px 20px 48px}}
.eyebrow{{margin:0; font:600 13px/1.2 ui-monospace,"JetBrains Mono",monospace; letter-spacing:.14em; color:#8A8F99}}
h1{{margin:10px 0 8px; font-size:28px; line-height:1.2; font-weight:650}}
p{{margin:0 0 20px; color:#C9CCD3}}
label{{display:block; margin:18px 0 8px; font-weight:600}}
input{{box-sizing:border-box; width:100%; padding:14px 16px; border:1.5px solid #2E323B; border-radius:14px;
  background:#15171C; color:#F4F5F7; font:17px ui-monospace,"JetBrains Mono",monospace}}
input:focus{{outline:none; border-color:#F4F5F7}}
button{{width:100%; margin-top:28px; padding:16px; border:0; border-radius:14px; background:#F4F5F7; color:#0A0B0E;
  font:600 18px system-ui,sans-serif}}
.note{{margin-top:16px; font-size:15px; color:#A3A7B0}}
.result{{padding:18px 20px; border-radius:14px; background:#15171C; border:1.5px solid #2E323B}}
.ok{{border-color:#5EE6B8}}
</style></head>
<body><main>{body}</main></body></html>
"""


class _Server(ThreadingHTTPServer):
    # Linux and Android rebind a port its last connections still wait on; Windows would let two
    # servers share one, so a busy port is found there only without it
    allow_reuse_address = os.name != "nt"
    daemon_threads = True


def new_token(choice=None):
    choice = choice or secrets.choice
    return "".join(choice(TOKEN_LETTERS) for _ in range(TOKEN_LENGTH))


class Field(object):
    """One value asked for: its name in the form, its label, and whether it is a password."""

    def __init__(self, name, label, secret=False, value="", hint=""):
        self.name, self.label, self.secret, self.value, self.hint = name, label, secret, value, hint


def form_page(texts, fields, message="", lang="es"):
    """The form. texts: eyebrow, title, intro, submit (and note, optional)."""
    rows = []
    for field in fields:
        kind = "password" if field.secret else "text"
        rows.append('<label for="{name}">{label}</label><input id="{name}" name="{name}" type="{kind}" '
                    'value="{value}" autocomplete="off" autocapitalize="off" spellcheck="false"{hint}>'
                    .format(name=html.escape(field.name), label=html.escape(field.label), kind=kind,
                            value=html.escape(field.value),
                            hint=' placeholder="{}"'.format(html.escape(field.hint)) if field.hint else ""))
    body = ('<p class="eyebrow">{eyebrow}</p><h1>{title}</h1><p>{intro}</p>{message}'
            '<form method="post">{rows}<button type="submit">{submit}</button></form>{note}').format(
        eyebrow=html.escape(texts.get("eyebrow", "")), title=html.escape(texts.get("title", "")),
        intro=html.escape(texts.get("intro", "")),
        message='<p class="result">{}</p>'.format(html.escape(message)) if message else "",
        rows="".join(rows), submit=html.escape(texts.get("submit", "OK")),
        note='<p class="note">{}</p>'.format(html.escape(texts["note"])) if texts.get("note") else "")
    return PAGE.format(lang=lang, title=html.escape(texts.get("title", "")), body=body)


def done_page(texts, message, lang="es"):
    body = '<p class="eyebrow">{}</p><h1>{}</h1><p class="result ok">{}</p>'.format(
        html.escape(texts.get("eyebrow", "")), html.escape(texts.get("done", "")), html.escape(message))
    return PAGE.format(lang=lang, title=html.escape(texts.get("done", "")), body=body)


class PhoneForm(object):
    """The page while a step waits. receive(values) -> (taken, message) runs in the server's
    thread for each submission: taken True ends the form (the phone shows message as done),
    False shows the form again with message, as when a key is refused. Values are the fields'
    texts, stripped."""

    def __init__(self, fields, texts, receive, ports=PORTS, host="", token=None, lang="es"):
        self.fields, self.texts, self.receive, self.lang = list(fields), dict(texts), receive, lang
        self.token = token or new_token()
        self.taken = threading.Event()
        self.server = None
        for port in ports:
            try:
                self.server = _Server((host, port), self._handler())
                break
            except OSError:
                continue
        if self.server is None:
            raise OSError("no free port for the phone's page")
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.2},
                                       name="kodyfin-phoneform", daemon=True)
        self.thread.start()

    def url(self, address):
        """The page's address on the home network, for the TV's own address (Kodi's)."""
        return "http://{}:{}/{}".format(address, self.port, self.token)

    def close(self):
        if self.server is not None:
            self.server.shutdown()
            self.server.server_close()
            self.server = None

    def _handler(self):
        form = self

        class Handler(BaseHTTPRequestHandler):
            server_version = "kodyfin"
            sys_version = ""
            timeout = 15  # seconds: a phone that stops sending mid-request frees its thread

            def _drain(self, length):
                """Read a refused body before answering: a socket closed with unread data is
                reset (on Windows at once), and the phone would get no answer at all. Up to a
                bound; past it, the connection may drop."""
                left = min(length, DRAIN_LIMIT)
                while left > 0:
                    chunk = self.rfile.read(min(left, 65536))
                    if not chunk:
                        break
                    left -= len(chunk)

            def log_message(self, *args):  # nothing a phone sends is logged
                pass

            def _ours(self):
                return urllib.parse.urlsplit(self.path).path.strip("/") == form.token

            def _send(self, status, page):
                data = page.encode("utf-8")
                self.send_response(status)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.send_header("Cache-Control", "no-store")
                self.send_header("Referrer-Policy", "no-referrer")
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                if not self._ours():
                    self._send(404, PAGE.format(lang=form.lang, title="", body=""))
                elif form.taken.is_set():
                    self._send(200, done_page(form.texts, form.texts.get("already", ""), form.lang))
                else:
                    self._send(200, form_page(form.texts, form.fields, lang=form.lang))

            def do_POST(self):
                if not self._ours():
                    self._send(404, PAGE.format(lang=form.lang, title="", body=""))
                    return
                try:
                    length = int(self.headers.get("Content-Length") or 0)
                except ValueError:
                    length = 0
                if length <= 0 or length > MAX_BODY:
                    if length > MAX_BODY:
                        self._drain(length)
                        self.close_connection = True
                    self._send(400, form_page(form.texts, form.fields, form.texts.get("empty", ""), form.lang))
                    return
                body = self.rfile.read(length).decode("utf-8", "replace")
                posted = urllib.parse.parse_qs(body, keep_blank_values=True)
                values = {field.name: (posted.get(field.name) or [""])[0].strip() for field in form.fields}
                if form.taken.is_set():
                    self._send(200, done_page(form.texts, form.texts.get("already", ""), form.lang))
                    return
                if not any(values.values()):
                    self._send(200, form_page(form.texts, form.fields, form.texts.get("empty", ""), form.lang))
                    return
                try:
                    taken, message = form.receive(values)
                except Exception:  # the wizard's check failed: the phone may try again
                    taken, message = False, form.texts.get("failed", "")
                if taken:
                    form.taken.set()
                    self._send(200, done_page(form.texts, message, form.lang))
                else:
                    # The secret fields come back empty: nothing typed is sent back to the phone
                    kept = [Field(f.name, f.label, f.secret, "" if f.secret else values.get(f.name, ""), f.hint)
                            for f in form.fields]
                    self._send(200, form_page(form.texts, kept, message, form.lang))

        return Handler
