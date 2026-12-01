"""Window properties and conditions without Kodi's GUI lock (spec: Performance; CLAUDE.md: the GUI lock).

Kodi's main loop (CApplication::FrameMove, Kodi 21 and 22) lets Python's GUI calls in once a frame:
xbmc.getCondVisibility, and every xbmcgui.ListItem not made offscreen, Control and WindowXML list call,
take the lock through CApplication::LockFrameMoveGuard, which counts them. In each frame one of them waits,
the loop sleeps max(2, min(count / 4, 80)) ms (10 while a video plays unpaused), and the count is reset only
after four frames with none waiting: a thread that calls every 100 ms while frames take longer than 25 ms
keeps it climbing, until Kodi draws ten frames a second for minutes. xbmcgui.Window's constructor, its
getProperty, setProperty and clearProperty, and xbmcgui.getCurrentWindowId and getCurrentWindowDialogId,
take the drawing lock (the graphics context) directly: they add nothing to the count, but wait for the frame
being processed or drawn.

What takes neither:
- xbmc.getInfoLabel: Window(home).Property(name) reads a property.
- xbmc.executebuiltin: SetProperty(name,"value",home) and ClearProperty(name,home) are posted to the main
  loop's queue and run in the order posted, a frame or so later: a read right after still gives the value
  before (Home, below, keeps what it wrote until then).
- xbmc.executeJSONRPC with XBMC.GetInfoBooleans: the main loop answers from the same queue, after the
  builtins posted before it, every condition of one call at once, in the context getCondVisibility uses
  (GUIINFO::GetWindow of the default context: the topmost modal dialog, else the active window).

This module holds the pure parts: a builtin's parameter quoted as Kodi's StringUtils::Paramify quotes it,
Kodi's own split (CUtil::SplitParams) for the tests, the builtins and labels of a property, the JSON-RPC
request and its answer, and Home. Each add-on's resources/lib/nolock.py binds them to xbmc.
"""

WINDOW = "home"
# What a property name may hold: Kodi reads Window(home).Property(name) through its own split, where
# commas, quotes, backslashes, parentheses and spaces would change the name
NAME_CHARACTERS = frozenset("abcdefghijklmnopqrstuvwxyz0123456789._-")


def quote(value):
    """A builtin's parameter as Kodi's StringUtils::Paramify quotes it: in double quotes, its backslashes and
    double quotes escaped with a backslash. CUtil::SplitParams then gives it back whole, commas, parentheses,
    quotes, newlines and spaces at its ends included; a quote left open would make Kodi log the whole
    parameter string as a warning."""
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"') + '"'


def name_of(name):
    """A property's name as xbmcgui.Window stores it, in lower case (Window.setProperty and getProperty
    lower it; the SetProperty builtin and the infolabel keep the case given)."""
    lowered = name.lower()
    if not lowered or not set(lowered) <= NAME_CHARACTERS:
        raise ValueError("not a plain property name: {!r}".format(name))
    return lowered


def set_property(name, value, window=WINDOW):
    """The builtin that sets a window's property; an empty value clears it, as Window.setProperty does."""
    if not value:
        return clear_property(name, window)
    return "SetProperty({},{},{})".format(name_of(name), quote(value), window)


def clear_property(name, window=WINDOW):
    return "ClearProperty({},{})".format(name_of(name), window)


def property_label(name, window=WINDOW):
    """The infolabel that reads a window's property."""
    return "Window({}).Property({})".format(window, name_of(name))


def booleans_request(conditions):
    """XBMC.GetInfoBooleans for these conditions, as executeJSONRPC takes it."""
    import json  # json brings re: only where a call asks a condition (spec: Performance)
    return json.dumps({"jsonrpc": "2.0", "id": 1, "method": "XBMC.GetInfoBooleans",
                       "params": {"booleans": list(conditions)}})


def booleans_answer(conditions, reply):
    """[whether each condition holds] from executeJSONRPC's reply text, in the order asked. Kodi keys its
    answer by each condition as sent; one it could not answer (Kodi closing, an error) reads False."""
    import json
    try:
        result = json.loads(reply).get("result")
    except (ValueError, AttributeError, TypeError):
        result = None
    if not isinstance(result, dict):
        result = {}
    return [result.get(condition) is True for condition in conditions]


# ----- Kodi's own split, for the tests (Kodi 21's ExecString.cpp and 22's Util.cpp) -------------------

def split_builtin(command):
    """(function in lower case, [parameters]) as Kodi's CExecString splits a builtin: the parameters are
    what lies between the first "(" and the last ")" (SplitExecFunction)."""
    start, end = command.find("("), command.rfind(")")
    if start >= 0 and end >= 0:
        function, text = command[:start], command[start + 1:end]
    else:
        function, text = command, ""
    return function.strip().lower(), split_params(text)[0]


def split_params(text):
    """([parameters], warned) as CUtil::SplitParams splits a builtin's parameters: a comma ends one outside
    quotes and parentheses; a backslash escapes a quote or a backslash after it; spaces around an unquoted
    parameter go; one quoted whole loses its quotes. warned: Kodi logs the whole text as a warning (a quote
    or a parenthesis left open). Kodi works on UTF-8 bytes, but every byte it looks at is ASCII."""
    in_quotes, last_escaped, in_function, white_space = False, False, 0, 0
    parameter, parameters = [], []
    for position, character in enumerate(text):
        escaped = position > 0 and text[position - 1] == "\\" and not last_escaped
        last_escaped = escaped
        if in_quotes:
            if character == '"' and not escaped:
                in_quotes = False
        else:
            if character == '"' and not escaped:
                in_quotes = True
            if in_function and character == ")":
                in_function -= 1
            if character == "(":
                in_function += 1
            if not in_function and character == ",":
                if white_space:
                    del parameter[white_space:]
                parameters.append(_unquoted("".join(parameter)))
                parameter, white_space = [], 0
                continue
        if character in ('"', "\\") and escaped:
            parameter[-1] = character
            continue
        if character == " " and not in_quotes:
            if not parameter:
                continue
            if not white_space:
                white_space = len(parameter)
        else:
            white_space = 0
        parameter.append(character)
    warned = bool(in_function or in_quotes)
    if white_space:
        del parameter[white_space:]
    last = _unquoted("".join(parameter))
    if last or parameters:
        parameters.append(last)
    return parameters, warned


def _unquoted(parameter):
    """A parameter without the quotes round it whole, or round the value of a name="value" (Kodi 22's)."""
    if len(parameter) > 1 and parameter[0] == '"' and parameter[-1] == '"':
        return parameter[1:-1]
    if len(parameter) > 3 and parameter[-1] == '"':
        position = parameter.find('"')
        if 1 < position < len(parameter) - 1 and parameter[position - 1] == "=":
            return parameter[:position] + parameter[position + 1:-1]
    return parameter


# ----- Window(Home), as xbmcgui.Window gives it ----------------------------------------------------------

class Home(object):
    """Window(Home)'s properties with xbmcgui.Window's calls (getProperty, setProperty, clearProperty),
    without the GUI lock. post(builtin) is xbmc.executebuiltin; read(label) is xbmc.getInfoLabel.

    A write is posted, and Kodi runs it a frame or so later: until then an infolabel still reads the value
    before. With mark (a property of the caller's own) each write is followed by one that sets mark to
    "token:count" (token: this run's), and a read of a name written since gives what was written until mark
    shows the write ran; from then on whatever the property holds is Kodi's, the skin's changes included, as
    Kodi runs builtins in the order posted. Without mark (a plugin call: short, several at once, and none
    waits for another writer on a name it wrote itself) a name written reads as written from then on, and
    any other at once from Kodi. batch() posts one mark after many writes."""

    PRUNE = 64  # names written and never read again are dropped once Kodi has them, past this many

    def __init__(self, post, read, mark=None, token=None):
        self.post, self.read = post, read
        self.mark = name_of(mark) if mark else None
        self.token = token or "run"
        self.count = 0  # writes posted
        self.marked = 0  # the count the last mark posted said
        self.depth = 0  # batch() levels open
        self.pending = {}  # name: (value, count) written and maybe not run yet
        self.lock = None
        if self.mark:
            import threading
            self.lock = threading.RLock()

    # ----- xbmcgui.Window's calls -----

    def getProperty(self, name):
        name = name_of(name)
        if not self.mark:
            entry = self.pending.get(name)
            return entry[0] if entry is not None else self.read(property_label(name))
        with self.lock:
            entry = self.pending.get(name)
            if entry is not None:
                if self.landed() < entry[1]:
                    return entry[0]
                del self.pending[name]
        return self.read(property_label(name))

    def setProperty(self, name, value):
        self.write(name_of(name), value)

    def clearProperty(self, name):
        self.write(name_of(name), "")

    # ----- the rest -----

    def clear(self, names):
        """Every one of names that holds anything cleared, one mark after them all: as playback stops some
        four hundred names are cleared, and only the few that show something need a builtin."""
        with self.batch():
            for name in names:
                if self.getProperty(name):
                    self.clearProperty(name)

    def write(self, name, value):
        command = set_property(name, value)
        if not self.mark:
            self.post(command)
            self.pending[name] = (value, 0)
            return
        with self.lock:
            self.post(command)
            self.count += 1
            self.pending[name] = (value, self.count)
            if not self.depth:
                self.post_mark()
            if len(self.pending) > self.PRUNE:
                self.prune()

    def post_mark(self):
        if self.marked != self.count:
            self.marked = self.count
            self.post(set_property(self.mark, "{}:{}".format(self.token, self.count)))

    def landed(self):
        """The count of the last write Kodi has run, by mark (0 before this run's first)."""
        token, _, count = self.read(property_label(self.mark)).partition(":")
        return int(count) if token == self.token and count.isdigit() else 0

    def prune(self):
        landed = self.landed()
        for name in [name for name, (_, count) in self.pending.items() if count <= landed]:
            del self.pending[name]

    def batch(self):
        """with home.batch(): many writes, one mark posted after them (each write is still in order)."""
        return _Batch(self)


class _Batch(object):
    def __init__(self, home):
        self.home = home

    def __enter__(self):
        if self.home.mark:
            self.home.lock.acquire()
            self.home.depth += 1
        return self.home

    def __exit__(self, *exc):
        home = self.home
        if home.mark:
            home.depth -= 1
            try:
                if not home.depth:
                    home.post_mark()
            finally:
                home.lock.release()
        return False
