"""Switches for tools/fpsdiag.py, the frame-rate diagnosis on the TV, and for nothing else.

Pure: no Kodi. service.kodyfin's hidden setting diag_quiet names the background work it holds while
the diagnosis measures Inicio (the daily work, Trakt, where to watch, the apps' looks, the start-up
picture's watch, the weather, Juegos' intake, En directo's guide), and the service names its threads in its log when the
diagnosis asks (NotifyAll(service.kodyfin,diag.threads)), so the tool can tell Kodi's threads apart:
Python 3.14 names a thread after threading's name, Kodi 22 RC2 leaves its own threads unnamed on
Android, and a thread that touches Java takes the JVM's "Thread-N".

Off by default: with the setting empty (or "off") the service runs as always.
"""

SETTING = "diag_quiet"
# What diag_quiet can hold, by name; "all" holds every one
PARTS = ("daily", "trakt", "where", "apps", "splash", "weather", "games", "prefetch", "live")
ALL = "all"
# Values that hold nothing: the dev bridge cannot pass an empty argument, so the tool sends "off"
OFF = ("", "off", "none", "no", "false", "0")
# JSONRPC.NotifyAll {"sender": "service.kodyfin", "message": "diag.threads"} reaches the service's
# Monitor.onNotification as this method
NOTIFY = "Other.diag.threads"
THREADS = "diagnosis: threads "  # the log line's marker, before thread_line's text
SEPARATOR = " | "


def parse(value):
    """diag_quiet's text -> the frozenset of PARTS it holds: names separated by commas, "all" for every
    one; unknown names are left out, and OFF holds nothing."""
    words = {word.strip().lower() for word in (value or "").replace(";", ",").split(",")}
    words.discard("")
    if not words or words <= set(OFF):
        return frozenset()
    if ALL in words:
        return frozenset(PARTS)
    return frozenset(word for word in words if word in PARTS)


def describe(parts):
    """The parts held, in PARTS' order, for the log: "daily, weather", or "nothing"."""
    return ", ".join(part for part in PARTS if part in parts) or "nothing"


def thread_line(threads):
    """[(name, native id)] -> "name=id | name=id", by id; names may hold spaces ("Thread-3 (run)")."""
    entries = sorted((native, str(name)) for name, native in threads if native is not None)
    return SEPARATOR.join("{}={}".format(name.replace(SEPARATOR, " / "), native) for native, name in entries)


def read_thread_line(text):
    """thread_line's text (what follows THREADS in the log) -> {native id: name}."""
    found = {}
    for entry in (text or "").split(SEPARATOR):
        name, _, native = entry.strip().rpartition("=")
        if name and native.isdigit():
            found[int(native)] = name
    return found
