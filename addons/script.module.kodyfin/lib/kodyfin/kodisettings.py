"""Kodi's own settings kodyfin wants for subtitles that set themselves, in our style (spec:
Experience additions). The setup wizard applies them; tools/dev.py subtitles does meanwhile.

- Kodi shows forced subtitles in the audio's language by itself (locale.subtitlelanguage
  forced_only); service.kodyfin adds the rest of the rule as each file starts (subtitles in the
  household's language when the audio is in another one: kodyfin.tracks.auto_subtitles), as Kodi
  has no setting that tells the audio's language from the household's.
- Our style (mockup 72): Inter Medium, our white, one band round the subtitle in the ground
  colour at 60 % (Kodi's square box). Kodi 21 and 22 take subtitle fonts only from
  special://home/media/Fonts/ (libass reads that folder; the setting lists it from Kodi's next
  start, and takes the name before), so the wizard copies the TV skin's font there first.
"""

SUBTITLE_FONT = "Inter-Medium.ttf"  # from skin.kodyfin.tv/fonts; its family is "Inter"
FONTS_FOLDER = "special://home/media/Fonts/"

# In order: a setting that depends on another (the box's colour and opacity on its type) can be
# set only once Kodi shows it. Sizes are Kodi's (42 draws Inter at about 44 px on a 1080p screen).
SUBTITLES = (
    ("locale.subtitlelanguage", "forced_only"),
    ("subtitles.fontname", "Inter"),
    ("subtitles.fontsize", 42),
    ("subtitles.style", 0),  # normal
    ("subtitles.colorpick", "FFF4F5F7"),
    ("subtitles.opacity", 100),
    ("subtitles.blur", 0),  # it blurs the letters, not the band
    ("subtitles.backgroundtype", 3),  # square box: one band round the whole subtitle
    ("subtitles.bordersize", 0),
    ("subtitles.bgcolorpick", "FF0A0B0E"),
    ("subtitles.bgopacity", 60),
)

# Buscar subtítulos (the player's Audio y subtítulos panel): Kodi's subtitle search with
# OpenSubtitles.com's own Kodi add-on, from Kodi's official repository (Omega and Piers). The setup
# wizard installs it, asks for the account (its username, not its email: OpenSubtitles' API
# refuses an email) for the add-on's settings (OSuser, OSpass), and applies these. Searching needs
# no account; downloading does.
SUBTITLE_SERVICE = "service.subtitles.opensubtitles-com"
SUBTITLE_SEARCH = (
    ("subtitles.languages", ["Spanish", "English"]),  # what it asks for, the household's language first
    ("subtitles.movie", SUBTITLE_SERVICE),  # the service it starts with, for films
    ("subtitles.tv", SUBTITLE_SERVICE),  # and for episodes
    ("subtitles.pauseonsearch", True),  # the picture waits while the list shows (Kodi's default)
    ("subtitles.downloadfirst", False),  # the user picks (Kodi's default)
)
