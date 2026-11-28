"""service.kodyfin: runs inside Kodi for as long as Kodi runs.

Milestone 3:
- Back during full-screen playback stops it and goes back, instead of Kodi's
  default of leaving the video playing behind the menus. A keymap does it, so
  only the remote's Back does it; nothing else that leaves the player.
- Seguir viendo refreshes after playback stops. The skin's row path carries
  Window(Home).Property(kodyfin.refresh), so a new value reloads it. JellyCon
  reports the stop to Jellyfin by itself; we wait a moment so the server has
  the new position before the row asks again.
"""

import os
import time

import xbmc
import xbmcgui
import xbmcvfs

HOME_WINDOW = 10000
REFRESH_DELAY = 3.0

# Android's Back key reaches Kodi as backspace; escape and browser_back cover keyboards.
KEYMAP = """<?xml version="1.0" encoding="UTF-8"?>
<!-- Written by service.kodyfin: Back during playback stops it. -->
<keymap>
  <FullscreenVideo>
    <keyboard>
      <backspace>Stop</backspace>
      <escape>Stop</escape>
      <browser_back>Stop</browser_back>
    </keyboard>
    <remote>
      <back>Stop</back>
    </remote>
  </FullscreenVideo>
</keymap>
"""


def log(message):
    xbmc.log("kodyfin-service: " + message, xbmc.LOGINFO)


def ensure_keymap():
    folder = xbmcvfs.translatePath("special://profile/keymaps/")
    path = os.path.join(folder, "kodyfin.xml")
    try:
        with open(path, encoding="utf-8") as current:
            if current.read() == KEYMAP:
                return
    except OSError:
        pass
    os.makedirs(folder, exist_ok=True)
    with open(path, "w", encoding="utf-8") as keymap:
        keymap.write(KEYMAP)
    xbmc.executebuiltin("Action(reloadkeymaps)")
    log("keymap installed: Back stops playback")


class Player(xbmc.Player):
    def __init__(self):
        super().__init__()
        self.refresh_at = None

    def schedule_refresh(self):
        self.refresh_at = time.monotonic() + REFRESH_DELAY

    def onPlayBackStopped(self):
        self.schedule_refresh()

    def onPlayBackEnded(self):
        self.schedule_refresh()


def main():
    monitor = xbmc.Monitor()
    ensure_keymap()
    player = Player()
    log("started")
    while not monitor.abortRequested():
        if player.refresh_at and time.monotonic() >= player.refresh_at:
            player.refresh_at = None
            xbmcgui.Window(HOME_WINDOW).setProperty("kodyfin.refresh", str(int(time.time())))
            log("rows refreshed after playback")
        if monitor.waitForAbort(0.5):
            break


if __name__ == "__main__":
    main()
