"""Ajustes, our settings screen (mockups 50 and 51): its sections, every row's choices, how a
stored value reads on screen, and the Quick Connect sign-in.

Pure: no Kodi. The plugin's settingswindow.py is the window around it: it reads and writes the
plugin's own settings, Kodi's settings over JSON-RPC and the skin's, and opens the dialogs.

Where a value lives:
  ours, in plugin.video.kodyfin's settings: the libraries Inicio leaves out, the rows of Inicio
    (mirrored to the skin's kodyfin.hiderow.<name>), Menos animaciones (mirrored to the skin's
    kodyfin.lessmotion) and the skips;
  service.kodyfin's, as the player reads them: the subtitles that set themselves, the memory of
    each series' tracks and ¿Sigues ahí?;
  Kodi's, as its own settings windows change them too: the audio and subtitle languages, the
    screensaver and its delay, the 12 or 24-hour clock and the colour theme (the mode and the accent);
  the skin's: a hidden clock (kodyfin.noclock).
"""

from collections import namedtuple

from kodyfin import palette, skipping, tracks

# In the order of mockups 50 and 51
SECTIONS = ("accounts", "playback", "home", "display", "kodi", "about")
# Sections with rows of their own: Ajustes de Kodi opens Kodi's hub, Acerca de its dialog
WITH_ROWS = ("accounts", "home", "playback", "display")

# ----- Reproducción ----------------------------------------------------------------------

# Preferred audio, Kodi's locale.audiolanguage: "original" (the film's own), "mediadefault"
# (the file's default track) or a language by its English name, as Kodi lists them. Original
# first: what most households pick, then the languages heard here, then the rest.
AUDIO = ("original", "spanish", "english", "catalan", "basque", "galician", "french", "italian", "german",
         "portuguese", "japanese", "korean", "mediadefault")
AUDIO_SPECIAL = ("original", "mediadefault", "default")

# Subtitles: what shows, as Kodi's locale.subtitlelanguage and subtitles.hidesameaudiolanguage
# and service.kodyfin's auto_subtitles say it. "default" is the interface's language, Spanish
# here. "foreign" is the service's rule (spec: Subtitles that set themselves): Kodi keeps the
# forced ones and the service adds the interface's language when the audio is in another one,
# finding forced tracks by their title too and the plain track before the one for the deaf.
SUBTITLES = ("forced", "foreign", "always", "none")
_SUBTITLE_SETTINGS = {"forced": ("forced_only", False, False), "foreign": ("forced_only", False, True),
                      "always": ("default", False, False), "none": ("none", False, False)}

# Saltos (mockups 66 and 67): each row's choices, as kodyfin.skipping reads them from the
# plugin's settings. ¿Sigues ahí? is the service's switch.
SKIPS = {"intro_skip": skipping.INTRO_MODES, "recap_skip": skipping.RECAP_MODES,
         "next_countdown": skipping.COUNTDOWNS, "film_end": skipping.FILM_END}


def kodi_language(key):
    """Kodi's value for a language of tracks.LANGUAGES: its English name ("spanish" -> "Spanish")."""
    return key.capitalize()


def audio_value(choice):
    return choice if choice in AUDIO_SPECIAL else kodi_language(choice)


def audio_choice(value):
    """Our choice for Kodi's locale.audiolanguage value; a language we do not list keeps Kodi's name."""
    value = value or "mediadefault"
    if value in AUDIO_SPECIAL:
        return value
    key = value.lower()
    return key if key in tracks.LANGUAGES else value


def subtitle_settings(choice):
    """(locale.subtitlelanguage, subtitles.hidesameaudiolanguage, the service's auto_subtitles)
    for a choice of SUBTITLES."""
    return _SUBTITLE_SETTINGS[choice]


def subtitle_choice(language, hide_same, auto=False):
    """The choice that reads Kodi's two subtitle settings and the service's rule, which decides
    whatever Kodi says while it is on. A language other than the interface's (set in Kodi's own
    window) reads as "always" or "foreign" too: subtitle_language names it."""
    if auto:
        return "foreign"
    if language == "forced_only":
        return "forced"
    if language == "none":
        return "none"
    return "foreign" if hide_same else "always"


def subtitle_language(language, interface):
    """The language key the subtitles show in: the interface's for "default" (interface: Kodi's
    English name of it, as xbmc.getLanguage gives it), else Kodi's value."""
    named = interface if language in ("default", "original", "forced_only", "none", "", None) else language
    return audio_choice(named)


# skips: the Saltos choices' names, by "<setting>.<choice>" (intro_skip.binge...) and, for the
# intro's default as its row says it, "intro_skip.binge.row"
Texts = namedtuple("Texts", "languages original media_default interface forced none foreign always "
                            "skips all_libraries some_libraries minutes")


def language_name(key, texts):
    """A language's name on screen: ours (tracks' names, localised), or Kodi's English name."""
    if key == "original":
        return texts.original
    if key == "mediadefault":
        return texts.media_default
    if key == "default":
        return texts.interface
    return texts.languages.get(key) or key


def subtitle_label(choice, language_key, texts):
    """"Solo forzados", "Español si el audio es otro", "Español siempre" or "Ninguno"."""
    if choice == "forced":
        return texts.forced
    if choice == "none":
        return texts.none
    name = language_name(language_key, texts)
    return (texts.foreign if choice == "foreign" else texts.always).format(language=name)


def skip_choice(setting, stored):
    """A Saltos row's value: the stored one, or the row's default when it is none of its choices."""
    return stored if stored in SKIPS[setting] else skipping.DEFAULTS[setting]


def skip_label(setting, choice, texts, row=False):
    """How a Saltos choice reads in the select dialog ("Preguntar, y sola al ver seguidos"), or on
    its row (row: "Preguntar · sola al ver seguidos", as mockup 66 shortens the intro's default)."""
    choice = skip_choice(setting, choice)
    key = "{}.{}".format(setting, choice)
    return texts.skips.get(key + ".row" if row else key) or texts.skips.get(key) or choice


# ----- Pantalla ----------------------------------------------------------------------------

# Our screensaver first when it is installed, then Kodi's two; "" is none (Kodi's value)
SCREENSAVERS = ("screensaver.kodyfin", "screensaver.xbmc.builtin.dim", "screensaver.xbmc.builtin.black", "")
DELAYS = (1, 2, 3, 5, 10, 15, 20, 30, 60)  # minutes; Kodi takes 1 to 60
CLOCKS = ("24", "12", "hidden")
# Kodi's locale.use24hourclock: "regional" follows the region, which the Spanish language pack
# sets to Canarias (12 horas); "24hours" and "12hours" force one (Kodi's LangInfo.cpp)
CLOCK_VALUES = {"24": "24hours", "12": "12hours"}
# The look: a mode (Oscuro, Negro, Claro) and an accent, together one of Kodi's colour themes of the
# skin (colors/*.xml, lookandfeel.skincolors), named by kodyfin.palette; Oscuro with Menta is the
# skin's default. Ajustes offers them as Modo's cards and Color de acento's swatches.
MODES = palette.MODES
ACCENTS = palette.ACCENTS


def delay_choice(minutes):
    """The listed delay nearest to Kodi's (it may hold any minute from 1 to 60)."""
    try:
        minutes = int(minutes)
    except (TypeError, ValueError):
        return 5
    return min(DELAYS, key=lambda listed: (abs(listed - minutes), listed))


def clock_choice(value, hidden, regional_is_24):
    """Our choice for Kodi's locale.use24hourclock, the skin's hidden clock and the region's own
    format (when the value is "regional")."""
    if hidden:
        return "hidden"
    if value == CLOCK_VALUES["24"]:
        return "24"
    if value == CLOCK_VALUES["12"]:
        return "12"
    return "24" if regional_is_24 else "12"


def look_of(theme):
    """(mode, accent) of Kodi's lookandfeel.skincolors value (with or without .xml): the themes picked
    before the modes came (Blue, Lavender, Amber) are Oscuro with that accent; anything else is the
    default."""
    return palette.parse_theme(theme)


def theme_for(mode, accent):
    """Kodi's colour theme for a mode and an accent."""
    return palette.theme_name(mode, accent)


def pick_theme(theme, mode=None, accent=None):
    """The theme after a pick in Ajustes: the new mode or accent with the other one kept, or None
    when nothing changes."""
    current_mode, current_accent = look_of(theme)
    wanted = theme_for(mode or current_mode, accent or current_accent)
    return None if wanted == theme_for(current_mode, current_accent) else wanted


# ----- Inicio ------------------------------------------------------------------------------

# Rows of Inicio a switch can hide (stored as row_<name>; Seguir viendo always shows, "themes" hides
# the themed rows together, and "libraries" hides Bibliotecas' tiles only). The skin hides a row while
# its setting kodyfin.hiderow.<name> is set (Skin.HasSetting; tools/skin_assets.py), kept in step by
# Ajustes.
ROWS = ("pick", "youtube", "top10", "chosen", "themes", "because", "recommended", "latest_movies", "latest_shows", "genres",
        "unwatched", "saga", "libraries", "upcoming")
HIDE_ROW = "kodyfin.hiderow."


def hidden_ids(stored):
    """The library ids Inicio leaves out, from their stored text (ids joined by commas)."""
    return [part for part in (stored or "").split(",") if part.strip()]


def stored_ids(ids):
    return ",".join(sorted(set(ids)))


def libraries_label(shown, total, texts):
    """"Todas" or "9 de 12"."""
    if shown >= total:
        return texts.all_libraries
    return texts.some_libraries.format(shown=shown, total=total)


# ----- Cuentas: Quick Connect -------------------------------------------------------------

class SignInError(Exception):
    """Why a sign-in stopped: "off" (Quick Connect disabled), "expired" or "unreachable"."""

    def __init__(self, reason):
        super().__init__(reason)
        self.reason = reason


def sign_in(api, show_code, wait, cancelled, every=3.0, give_up=600.0, clock=None):
    """Quick Connect, as tools/jellyfin_login.py: start a request, show its code, poll until it
    is approved in a Jellyfin app, then log in with it. Returns Jellyfin's answer ({AccessToken,
    User: {Id, Name}}), or None when cancelled.

    api: a kodyfin.jellyfin.Client (its token may be empty). show_code(code) puts the code on
    screen; wait(seconds) sleeps and returns True when Kodi is quitting; cancelled() is True once
    the user closed the code's dialog. Raises SignInError.
    """
    from kodyfin import jellyfin
    import time
    clock = clock or time.monotonic
    try:
        if not api.quick_connect_enabled():
            raise SignInError("off")
        started = api.quick_connect_start()
    except jellyfin.JellyfinError as error:
        raise SignInError("unreachable") from error
    show_code(started["Code"])
    deadline = clock() + give_up
    while True:
        if wait(every) or cancelled():
            return None
        if clock() > deadline:
            raise SignInError("expired")
        try:
            if api.quick_connect_state(started["Secret"]).get("Authenticated"):
                break
        except jellyfin.JellyfinError as error:
            # Jellyfin forgets a request that waited too long: it answers 404 or 401 then
            raise SignInError("expired" if error.status in (401, 404) else "unreachable") from error
    try:
        return api.authenticate_quick_connect(started["Secret"])
    except jellyfin.JellyfinError as error:
        raise SignInError("unreachable") from error


def login_values(address, device, answer):
    """The plugin's settings after a sign-in (Ajustes' and the setup wizard's): (key, value)."""
    user = (answer or {}).get("User") or {}
    return (("server_url", address), ("device_id", device), ("token", (answer or {}).get("AccessToken") or ""),
            ("user_id", user.get("Id") or ""), ("user_name", user.get("Name") or ""))


# What a new user or a sign-out leaves behind in the plugin's profile: the rows' caches (pages/)
# and what was listed for the old user, Buscar's recent searches too (kodyfin.suggest.FILENAME). The
# server index is the server's, and stays.
USER_FILES = ("discovery.json", "mylist.json", "hidden.json", "searches.json")


def forget_user_files(profile):
    """Delete what the plugin kept for the user who leaves, in its profile folder."""
    import os
    pages = os.path.join(profile, "pages")
    try:
        names = [os.path.join(pages, name) for name in os.listdir(pages) if name.endswith(".json")]
    except OSError:
        names = []
    for path in names + [os.path.join(profile, name) for name in USER_FILES]:
        try:
            os.remove(path)
        except OSError:
            pass


def host_of(address):
    """The address's host for the screen ("jellyfin.example.org"), without scheme or port."""
    import urllib.parse
    parts = urllib.parse.urlsplit(address if "//" in (address or "") else "//" + (address or ""))
    return parts.hostname or ""


def normal_address(text):
    """A typed Jellyfin address with its scheme (https unless written) and no trailing slash."""
    text = (text or "").strip().rstrip("/")
    if text and "://" not in text:
        text = "https://" + text
    return text
