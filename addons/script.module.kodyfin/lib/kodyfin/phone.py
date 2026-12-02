"""Kodyfin en el móvil: the phone's page as a remote, a keyboard and a second screen (kodyfin.sendgames' Bridge
serves it; service.kodyfin's resources/lib/phoneservice.py does what it asks). The pure parts: the keys as
JSON-RPC calls, what plays as the page reads it, and the picture it shows.

The keys go through Kodi's keymaps as the remote's do (Input.ButtonEvent, the keyboard's map: Kodi on Android
reads the remote as a keyboard, its Back as backspace), so they do what the remote does wherever the TV is:
Back stops a video in full screen (service.kodyfin's keymap), a long press of OK opens the item menu. The
seeks are Kodi's own 10 s steps (Input.ExecuteAction, whatever has the focus, the OSD's buttons included);
Home is Input.Home, which wakes the screensaver first as a key would. Each is one call posted to Kodi's
main loop: no GUI lock (CLAUDE.md: Performance).
"""

import hashlib

KEYMAP = "KB"
HOLD = 1000  # ms: a long press (Input.ButtonEvent's holdtime)
KEYS = {
    "up": ("Input.ButtonEvent", {"button": "up", "keymap": KEYMAP}),
    "down": ("Input.ButtonEvent", {"button": "down", "keymap": KEYMAP}),
    "left": ("Input.ButtonEvent", {"button": "left", "keymap": KEYMAP}),
    "right": ("Input.ButtonEvent", {"button": "right", "keymap": KEYMAP}),
    "ok": ("Input.ButtonEvent", {"button": "return", "keymap": KEYMAP}),
    "menu": ("Input.ButtonEvent", {"button": "return", "keymap": KEYMAP, "holdtime": HOLD}),
    "back": ("Input.ButtonEvent", {"button": "backspace", "keymap": KEYMAP}),
    "playpause": ("Input.ButtonEvent", {"button": "play_pause", "keymap": KEYMAP}),
    "rewind": ("Input.ExecuteAction", {"action": "stepback"}),
    "forward": ("Input.ExecuteAction", {"action": "stepforward"}),
    "home": ("Input.Home", {}),
}
# Home leaves the player for Inicio with the video still on behind it, which Kodyfin never does: refused
# while something plays (the page says so)
NOT_WHILE_PLAYING = frozenset(("home",))
TEXT_MAX = 200  # characters a text into Buscar may hold
# What the second screen reads (infolabels: no lock): the title and lines the OSD shows (nowplaying.py's
# kodyfin.np.*), else Kodi's own, and the time in whole seconds
LABELS = {"title": "Window(home).Property(kodyfin.np.title)", "line": "Window(home).Property(kodyfin.np.line)",
          "eyebrow": "Window(home).Property(kodyfin.np.eyebrow)", "kodi": "Player.Title",
          "time": "Player.Time(secs)", "duration": "Player.Duration(secs)"}
CONDITIONS = ("Player.HasVideo", "Player.Paused")


def request(name):
    """The JSON-RPC request of a key of the page, or None."""
    found = KEYS.get(name)
    if not found:
        return None
    method, params = found
    return {"jsonrpc": "2.0", "id": 1, "method": method, "params": dict(params)}


def text_request(text, done=False):
    """Input.SendText: Kodi's keyboard dialog takes it when one is open, else the focused control of the
    window on show, which only an edit takes (Buscar's keys are edits: searchwindow.py)."""
    return {"jsonrpc": "2.0", "id": 1, "method": "Input.SendText", "params": {"text": text, "done": bool(done)}}


def clean_text(text):
    """A typed text as Buscar may take it: one line, no control characters, TEXT_MAX at most."""
    import unicodedata
    return "".join(" " if unicodedata.category(char)[0] == "C" else char for char in text or "")[:TEXT_MAX]


def seconds(label):
    """A whole number of seconds from Player.Time(secs) and the like ("" before Kodi knows: 0)."""
    label = (label or "").strip()
    return int(label) if label.isdigit() else 0


def art_key(url):
    """The page's name for a picture: a new one for each, so the phone's browser keeps each as long as it
    likes, and the address on the server never reaches the phone."""
    return hashlib.sha1(url.encode("utf-8")).hexdigest()[:16] if url else ""


def playing(video, paused, labels, art_url=""):
    """What the second screen shows: {"playing": False}, or what plays, its time and its picture's name."""
    if not video:
        return {"playing": False}
    title = labels.get("title") or labels.get("kodi") or ""
    return {"playing": True, "paused": bool(paused), "title": title,
            "line": labels.get("line", "") if labels.get("title") else "",
            "eyebrow": labels.get("eyebrow", "") if labels.get("title") else "",
            "time": seconds(labels.get("time")), "duration": seconds(labels.get("duration")),
            "art": art_key(art_url)}


def image_type(body):
    """A picture's media type by its first bytes, or "" for anything else."""
    if body[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if body[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if body[:4] == b"RIFF" and body[8:12] == b"WEBP":
        return "image/webp"
    return ""
