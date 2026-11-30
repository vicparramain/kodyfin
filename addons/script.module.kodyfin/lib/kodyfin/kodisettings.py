"""Kodi's own settings kodyfin wants, and the few settings of other add-ons it sets (spec: Repo,
build and setup; Player additions; Experience additions). The setup wizard applies them
(script.kodyfin.setup), and tools/dev.py kodisettings does the same from the computer, without
the logins. Every id and value here was checked against Kodi 21's and 22's settings.xml and their
option fillers (system/settings/settings.xml, xbmc/settings/ServicesSettings.cpp...).

Subtitles that set themselves, in our style (mockup 72):
- Kodi shows forced subtitles in the audio's language by itself (locale.subtitlelanguage
  forced_only); service.kodyfin adds the rest of the rule as each file starts (subtitles in the
  household's language when the audio is in another one: kodyfin.tracks.auto_subtitles), as Kodi
  has no setting that tells the audio's language from the household's.
- Our style: Inter Medium, our white, one band round the subtitle in the ground colour at 60 %
  (Kodi's square box). Kodi 21 and 22 take subtitle fonts only from special://home/media/Fonts/
  (libass reads that folder; the setting lists it from Kodi's next start, and takes the name
  before), so the wizard copies the TV skin's font there first.

The rest, each a group of the wizard's Ajustes de Kodi step (GROUPS), in the order applied: a
setting that another one shows (a box's colour, a passthrough format) comes after it, as Kodi
takes a value over JSON-RPC only for a setting it shows.

Pure: no Kodi.
"""

import secrets
import string

SUBTITLE_FONT = "Inter-Medium.ttf"  # from skin.kodyfin.tv/fonts; its family is "Inter"
FONTS_FOLDER = "special://home/media/Fonts/"

# Sizes are Kodi's (42 draws Inter at about 44 px on a 1080p screen).
SUBTITLES = (
    ("locale.subtitlelanguage", "forced_only"),
    ("subtitles.fontname", "Inter"),
    ("subtitles.fontsize", 42),
    ("subtitles.style", 0),  # normal
    ("subtitles.colorpick", "FFF4F5F7"),
    ("subtitles.opacity", 100),
    ("subtitles.blur", 0),
    # No band: the user turned the dark box down on the TV (29 November 2026). A thin outline
    # and a light shadow, chosen there by eye; the shadow's settings show only with type 1.
    ("subtitles.backgroundtype", 1),  # shadow
    ("subtitles.bordersize", 6),
    ("subtitles.shadowopacity", 40),
    ("subtitles.shadowsize", 6),
)

# Buscar subtítulos (the player's Audio y subtítulos panel): Kodi's subtitle search with
# OpenSubtitles.com's own Kodi add-on (OPENSUBTITLES below, from Kodi's official repository for
# Omega and Piers), which the setup wizard installs (an import of script.kodyfin.setup) and whose
# account it asks for: the username, not the email, which OpenSubtitles' API refuses. Searching
# needs no account; downloading does. Applied with the subtitles group; a Kodi without the add-on
# refuses the two services and takes the rest.
SUBTITLE_SERVICE = "service.subtitles.opensubtitles-com"
SUBTITLE_SEARCH = (
    ("subtitles.languages", ["Spanish", "English"]),  # what it asks for, the household's language first
    ("subtitles.movie", SUBTITLE_SERVICE),  # the service it starts with, for films
    ("subtitles.tv", SUBTITLE_SERVICE),  # and for episodes
    ("subtitles.pauseonsearch", True),  # the picture waits while the list shows (Kodi's default)
    ("subtitles.downloadfirst", False),  # the user picks (Kodi's default)
)

# Netflix-style seeking: each Left or Right adds 10 s (Kodi's steps grow by default: 10 s, 30 s,
# 1 min...). Kodi lists the steps of its advanced settings, 10 s among them.
SEEK = (("videoplayer.seeksteps", [-10, 10]),)

# No navigation sounds (0: never) and no low-volume noise: with them every key press kept the
# Streamer's audio output busy for a minute (Android's audio service at 20 % of a core).
SOUNDS = (("audiooutput.guisoundmode", 0), ("audiooutput.streamnoise", False))

# No ".." item before an item page's buttons (service.kodyfin keeps it off too)
LISTS = (("filelists.showparentdiritems", False),)

# The video cache for 4K from a server reached over the internet: Kodi keeps filecache.memorysize
# MB per file it plays (three quarters ahead, a quarter behind; FileCache.cpp, 21 and 22), from
# a list (16 to 1024 MB, and 2048 on 22; 0 would cache to disk). 192 is the listed size within the
# 150 to 200 MB approved; 64 is Kodi 22's default and 20 Kodi 21's. A device with less memory
# (Kodi's System.Memory(total)) keeps less: a 2 GB device reports about 1.8 GB and keeps 192,
# which leaves Android and Kodi most of it. Adaptive read factor (0, Kodi 22's default and in
# 21's list): up to 4x the bitrate while the cache is low, 1.5x once it is full. Buffer mode 4,
# every network file system, as both default to.
CACHE_SIZES = ((1700, 192), (1200, 128), (0, 64))  # (total MB at least, cache MB)
CACHE_BUFFER_MODE = 4
CACHE_READ_FACTOR = 0


def cache_size(total_mb):
    """The cache in MB for a device with total_mb of memory (None: unknown, the full size)."""
    if total_mb is None:
        return CACHE_SIZES[0][1]
    return next(size for least, size in CACHE_SIZES if total_mb >= least)


def cache(total_mb):
    return (("filecache.buffermode", CACHE_BUFFER_MODE), ("filecache.memorysize", cache_size(total_mb)),
            ("filecache.readfactor", CACHE_READ_FACTOR))


def total_memory_mb(label):
    """Kodi's System.Memory(total) ("3802MB", or "3,7GB" in some languages) in MB, None if unread."""
    text = (label or "").strip().upper().replace(" ", "")
    for unit, factor in (("GB", 1024), ("MB", 1), ("KB", 1 / 1024.0)):
        if text.endswith(unit):
            try:
                return int(float(text[:-len(unit)].replace(",", ".")) * factor)
            except ValueError:
                return None
    return None


# The TV changes its refresh rate to the video's when playback starts and back when it stops
# (2, Kodi 22's default; 21 has it off), after a wait so a soundbar or the TV does not lose the
# first sound on the HDMI handshake: Kodi counts it in tenths of a second (0 to 200), 15 is 1.5 s.
REFRESH_DELAY = 15
# Sync playback to display stays off (its default): on, Kodi stops passing audio through.
DISPLAY = (("videoplayer.adjustrefreshrate", 2), ("videoscreen.delayrefreshchange", REFRESH_DELAY),
           ("videoplayer.usedisplayasclock", False))

# Passthrough for the soundbar, on Android only: the Google TV Streamer passes Dolby Digital and
# Dolby Digital Plus (Atmos rides on it), and decodes TrueHD and DTS-HD to PCM whatever the app, so
# those two stay off. DTS stays off too: Samsung TVs (2018 on) pass no DTS over (e)ARC, and Kodi's
# IEC packer offers DTS to any sink without asking it, so a DTS track was silent; decoded, DTS and
# DTS-HD reach the soundbar as multichannel PCM, DTS-HD MA lossless. What Kodi decodes goes out as
# 5.1 (audiooutput.channels 8, AE_CH_LAYOUT_5_1; Kodi's default 2.0 downmixed TrueHD, DTS-HD and
# 5.1 AAC to stereo); a TV that cannot pass multichannel PCM (plain ARC) downmixes it itself. DTS-HD
# goes off before DTS, which hides it. Kodi 22 turns E-AC3, DTS, TrueHD and DTS-HD on by default,
# 21 only AC3: every value is set. The device (audiooutput.passthroughdevice) is Kodi's IEC packer
# when Kodi lists it (its own recommendation), else Android's (RAW): passthrough_device(). These are
# the formats Kodi may pass; service.kodyfin passes only a multichannel track at 48 kHz and sets a
# format off while any other track of it plays, then back on (kodyfin.passthrough): stereo AC3 at
# 44.1 kHz broke passed.
PASSTHROUGH = (
    ("audiooutput.passthrough", True),
    ("audiooutput.ac3passthrough", True),
    ("audiooutput.eac3passthrough", True),
    ("audiooutput.truehdpassthrough", False),
    ("audiooutput.dtshdpassthrough", False),  # before DTS goes off, which hides it
    ("audiooutput.dtspassthrough", False),
    ("audiooutput.channels", 8),  # 5.1
)
PASSTHROUGH_DEVICE = "audiooutput.passthroughdevice"
ANDROID_DEVICES = ("AudioTrack (IEC)", "AudioTrack (RAW)")  # Kodi's names, in our order


def passthrough_device(options, current):
    """The passthrough device to set, from the values Kodi lists ("AUDIOTRACK:AudioTrack (IEC)"):
    the first of ANDROID_DEVICES listed, else the current one (None: leave it)."""
    for name in ANDROID_DEVICES:
        for value in options or ():
            if value.split(":", 1)[-1] == name:
                return None if value == current else value
    return None


# Our screensaver after 5 minutes without a key, and Kodi's dim over a paused video (spec: Visual
# system > Screensaver). screensaver.kodyfin gives way after its own give_way minutes.
SCREENSAVER = (("screensaver.mode", "screensaver.kodyfin"), ("screensaver.time", 5),
               ("screensaver.usedimonpause", True))

# The groups of the wizard's Ajustes de Kodi step, in order: (key, settings or None when the
# wizard works them out on the device: the cache by its memory, the passthrough by its devices)
GROUPS = ("subtitles", "seek", "sounds", "lists", "cache", "display", "passthrough", "screensaver",
          "addons")
FIXED = {"subtitles": SUBTITLES + SUBTITLE_SEARCH, "seek": SEEK, "sounds": SOUNDS, "lists": LISTS, "display": DISPLAY,
         "screensaver": SCREENSAVER}
ANDROID_ONLY = ("passthrough",)

# Kodi's update notices: kodyfin updates itself from its repository, and Kodi from the store
VERSIONCHECK = "service.xbmc.versioncheck"

# ----- other add-ons' settings ---------------------------------------------------------------

# JellyCon (spec: JellyCon integration), as strings, as JellyCon's old-style settings store them:
# its five skippers to 2 (Do nothing) and its play-next prompt at 100 % (never): kodyfin's skips
# and next-episode card replace them; no background work (its widgets' refreshes, its image
# caching while a screensaver runs, its context menu monitor and its websocket), which came back
# as stutters every few seconds on the Streamer.
JELLYCON = "plugin.video.jellycon"
JELLYCON_SETTINGS = (
    ("intro_skipper_action", "2"), ("credit_skipper_action", "2"), ("recap_skipper_action", "2"),
    ("commercial_skipper_action", "2"), ("preview_skipper_action", "2"),
    ("promptPlayNextEpisodePercentage", "100"),
    ("websocket_enabled", "false"), ("cacheImagesOnScreenSaver", "false"), ("override_contextmenu", "false"),
    ("background_interval", "0"), ("random_movie_refresh_interval", "0"),
)

# YouTube plays the trailers: its setup wizard would open at the first one. 7.4.x also forces it
# once per release (kodion.setup_wizard.forced_runs below its release's date): the largest int
# Kodi stores keeps every later release from forcing it again.
YOUTUBE = "plugin.video.youtube"
YOUTUBE_SETTINGS = (("kodion.setup_wizard", "false"), ("kodion.setup_wizard.forced_runs", "2147483647"))

# OpenSubtitles.com's official add-on: the account, which only its own settings keep
OPENSUBTITLES = SUBTITLE_SERVICE
OPENSUBTITLES_USER = "OSuser"
OPENSUBTITLES_PASSWORD = "OSpass"
OPENSUBTITLES_TEST = "special://home/addons/service.subtitles.opensubtitles-com/test_connection.py"
OPENSUBTITLES_STATUS = "account_status"  # "OK (...)" once its own test passed

# ----- the web server, for Kore or Yatse on a phone ---------------------------------------------

WEB_USER = "kodi"
WEB_PORT = 8080
# Easy to read off the TV and type on a phone: no 0/o, 1/l/i
PASSWORD_LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"
PASSWORD_GROUPS, PASSWORD_GROUP = 4, 4  # about 79 bits


def new_password(choice=None):
    """A strong password in four groups of four: "k7vq-m3xd-9ptr-w2hf"."""
    choice = choice or secrets.choice
    while True:
        password = "-".join("".join(choice(PASSWORD_LETTERS) for _ in range(PASSWORD_GROUP))
                            for _ in range(PASSWORD_GROUPS))
        if strong(password):  # sixteen draws nearly always are; a few equal letters are not
            return password


def strong(password):
    """Strong enough for a remote control on the home network: 12 characters or more of at least
    three kinds (lower, upper, digits, others), or 16 or more of two, and not one character
    repeated. Kodi's empty default and short ones ("kodi", "1234") are not."""
    password = password or ""
    kinds = sum(any(test(c) for c in password)
                for test in (str.islower, str.isupper, str.isdigit, lambda c: c in string.punctuation + " "))
    if len(set(password)) < 6:
        return False
    return (len(password) >= 12 and kinds >= 3) or (len(password) >= 16 and kinds >= 2)


def web(password):
    """The web server on with a login, the port Kore and Yatse expect, and announced on the network
    (Zeroconf), so a phone finds the TV by itself and asks only for the password. The password
    goes first: Kodi starts the server with it."""
    return (("services.webserverauthentication", True), ("services.webserverusername", WEB_USER),
            ("services.webserverpassword", password), ("services.webserver", True), ("services.zeroconf", True))
