"""The rail (boards L41 to L43; the skin's Rail in Includes.xml): resting on a place's icon opens that place.

Each icon tells service.kodyfin as it takes the focus while its place is not on show (the skin's
NotifyAll(service.kodyfin,rail.<place>), which the service hears as Other.rail.<place>). Should the focus
still be on that icon REST seconds later, in the same window, the page fades out at once (fading: the skin's
PageClose reads kodyfin.rail.going), and FADE seconds later, the focus still there, the service names the
place in Window(Home)'s kodyfin.rail.go and focuses the rail's relay (GO) with two builtins (opening), which
opens it as OK on the icon does: the place opens under the rail, fades in as soon as it can draw, and the
focus stays on its icon, as on Google TV's tabs. A focus that moves on during the fade brings the page back. Passing an icon with Up and Down
opens nothing: each newer focus takes the place of the one before it.

No Kodi here: the service's resources/lib/railwatch.py does the waiting and the asking.
"""

REST = 0.35  # s the focus rests on an icon before its place starts to open
# s the page takes to fade out (PageClose in the skin's Includes.xml: 180 ms) before the switch, so the
# window leaves with nothing left to fade and the next place can draw at once
FADE = 0.13
GOING_PROPERTY = "kodyfin.rail.going"
# Places that start at once, their start hidden behind the page's fade: Buscar, whose script takes a
# second or so before its window opens, the old window on show meanwhile. Every other place waits for the
# fade: Inicio, Películas, Series, Mi lista, Juegos and En directo are Kodi's windows, which would cut the page as they
# open, and Ajustes' script,
# started during the fade, made it step as Kodi made the script's interpreter (the lead's choice: a smooth
# fade is worth its 200 ms there).
SCRIPTS = ("search",)
ICONS = {"search": 9001, "home": 9003, "movies": 9006, "shows": 9007, "anime": 9011, "docs": 9012,
         "mylist": 9002, "games": 9004, "live": 9013, "settings": 9005}
GO = 9010  # the rail's hidden relay: opens the place kodyfin.rail.go names, unless it is on show
GO_PROPERTY = "kodyfin.rail.go"
MESSAGE = "Other.rail."


def place_of(sender, method):
    """The place a notification names, or None when it is no rail icon's."""
    if sender != "service.kodyfin" or not method.startswith(MESSAGE):
        return None
    place = method[len(MESSAGE):]
    return place if place in ICONS else None


def fading(place):
    """The builtin that starts a rest's switch: the page fades out at once, as one (the skin's PageClose)."""
    return "SetProperty({},{},home)".format(GOING_PROPERTY, place)


def unfading():
    """The page back, the rest let go of (the focus moved on while the page faded)."""
    return "ClearProperty({},home)".format(GOING_PROPERTY)


def waits(place):
    """Whether the switch waits for the page's fade (FADE) before it opens the place."""
    return place not in SCRIPTS


def opening(place):
    """The builtins that open a place as OK on its icon does: name it, then focus the relay. Kodi runs
    them in this order, on its own thread, with no Python waiting for its GUI lock."""
    return ["SetProperty({},{},home)".format(GO_PROPERTY, place), "SetFocus({})".format(GO)]


class Rest:
    """The latest icon to take the focus and when its place is due. focused() notes one and answers
    its turn; due() says whether that turn is still the latest, so a check that comes for an older
    focus does nothing."""

    def __init__(self):
        self.turn = 0
        self.place = None
        self.window = None
        self.at = None

    def focused(self, place, window, now):
        self.turn += 1
        self.place, self.window, self.at = place, window, now + REST
        return self.turn

    def due(self, turn, now):
        """The place whose rest has run its time, if turn is still the latest focus, else None."""
        if turn != self.turn or self.at is None or now + 0.001 < self.at:
            return None
        self.at = None
        return self.place
