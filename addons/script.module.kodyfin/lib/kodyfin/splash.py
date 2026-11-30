"""Kodi's start-up picture follows the look in use (mockups 133 to 135).

While it loads, Kodi shows special://home/media/splash.jpg, else splash.png there, else its own
(CUtil::GetSplashPath, Kodi 21 and 22, Android too). The skin carries one picture per mode and
accent (media/splash/<mode>-<accent>.png, tools/skin_assets.py splash): the K. on the ground Inicio
opens on, the dot in the accent. service.kodyfin puts the one of the colour theme in use in
Kodi's folder whenever the theme changes, and takes it away while another skin is in use. Our
pictures carry a PNG text chunk saying so: a splash.png of the user's own is never replaced or
removed, and one of theirs as splash.jpg, which Kodi takes first, is left to show. The skin covers
Inicio's first frame with the picture only when the one Kodi showed is the look's (the skin string
SHOWN names the theme it was made for): never after Kodi's own.
"""

import os

from kodyfin import palette

TARGET = "splash.png"  # in special://home/media
FIRST = "splash.jpg"  # Kodi's first choice there: the user's own, if anything
SHOWN = "kodyfin.splash"  # the skin string: the colour theme whose picture Kodi shows at its next start
FOLDER = "splash"  # in the skin's media folder
# The PNG text chunk that marks our pictures (tEXt: keyword, a zero byte, the text), which PIL
# writes right after the header: within HEAD bytes of the start
KEYWORD, TEXT = "Software", "kodyfin"
MARK = KEYWORD.encode("latin-1") + b"\0" + TEXT.encode("latin-1")
HEAD = 256


def picture_name(mode, accent):
    """The skin's picture of a mode and an accent (in its media/splash)."""
    return "{}-{}.png".format(mode, accent)


def picture_for(theme):
    """The picture of a colour theme, as Skin.CurrentColourTheme or lookandfeel.skincolors names it."""
    return picture_name(*palette.parse_theme(theme))


def _read(path):
    try:
        with open(path, "rb") as picture:
            return picture.read()
    except OSError:
        return None


def is_ours(path):
    head = _read(path)
    return head is not None and MARK in head[:HEAD]


def update(source, target):
    """Put the picture at source in target unless it is already there. "written", "kept" (the same
    picture), "theirs" (a picture of the user's is there) or "missing" (no picture at source)."""
    data = _read(source)
    if data is None:
        return "missing"
    current = _read(target)
    if current == data:
        return "kept"
    if current is not None and MARK not in current[:HEAD]:
        return "theirs"
    os.makedirs(os.path.dirname(target), exist_ok=True)
    # Whole or not at all: Kodi reads it at its next start, whenever that comes
    part = target + ".part"
    with open(part, "wb") as picture:
        picture.write(data)
    os.replace(part, target)
    return "written"


def install(source, folder):
    """update() into Kodi's media folder, unless a splash.jpg of the user's there comes first."""
    if os.path.exists(os.path.join(folder, FIRST)):
        return "theirs"
    return update(source, os.path.join(folder, TARGET))


def remove(target):
    """Take our picture away (another skin is in use); True when there was one."""
    if not is_ours(target):
        return False
    os.remove(target)
    return True
