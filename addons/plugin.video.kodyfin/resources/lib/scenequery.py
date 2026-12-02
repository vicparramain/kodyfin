"""Buscar una escena's request, from the paused player's top row (RunScript(plugin.video.kodyfin,scene),
XrayIncludes.xml): Kodi's keyboard dialog in Buscar's voice mode (voicekeys.py), its hint asking for a line or
a scene, and Usar el teclado to type it instead (a phone's keyboard types there too). What is said or typed
goes to the service (Window(Home).Property(kodyfin.scene.query) and NotifyAll(service.kodyfin,scene)), which
looks for it in the subtitles and shows the moments in the panel (service.kodyfin's xrayscenes.py).

Nothing is read or sent here but the request. A keyboard closed with nothing leaves the panel for its pill,
playing the video again when the pill paused it (kodyfin.pausedby scene), as Back there does."""

import threading

import xbmc
import xbmcaddon

from resources.lib import nolock
from resources.lib.nolock import HOME
from resources.lib.voicekeys import confirm_heard

HEADING = 31230  # Buscar una escena (this add-on's strings)
PILL, PANEL_FOCUS = 9222, 9471  # the pill and the panel's focus while it waits (XrayIncludes.xml)
VOICE = ("kodyfin.keyboard.voice", "kodyfin.keyboard.scene", "kodyfin.keyboard.heard", "kodyfin.keyboard.again")
SETTLE = 0.2  # s after the keyboard has gone before the focus moves: a SetFocus at once can go to the closing dialog
KEYBOARD_GONE = 40  # looks, 50 ms apart, for the keyboard dialog to go


def run():
    for name in VOICE[2:]:
        HOME.clearProperty(name)
    HOME.setProperty("kodyfin.keyboard.scene", "true")  # the voice hint asks for a line or a scene
    HOME.setProperty("kodyfin.keyboard.voice", "true")
    text = ""
    try:
        keyboard = xbmc.Keyboard("", xbmcaddon.Addon().getLocalizedString(HEADING))
        threading.Thread(target=confirm_heard, args=("",), name="kodyfin-heard", daemon=True).start()
        keyboard.doModal()
        if keyboard.isConfirmed():
            text = " ".join(keyboard.getText().split())
    finally:
        for name in VOICE:
            HOME.clearProperty(name)
    if text:
        HOME.setProperty("kodyfin.scene.query", text)
        xbmc.executebuiltin("NotifyAll(service.kodyfin,scene)")
        return
    # Nothing to look for: back to the pill, as Back would, once the keyboard has gone
    monitor = xbmc.Monitor()
    for _ in range(KEYBOARD_GONE):
        if not nolock.holds("Window.IsVisible(virtualkeyboard)") or monitor.waitForAbort(0.05):
            break
    if monitor.waitForAbort(SETTLE) or not nolock.holds("Control.HasFocus({})".format(PANEL_FOCUS)):
        return
    if nolock.home_property("kodyfin.pausedby") == "scene":
        HOME.clearProperty("kodyfin.pausedby")
        if nolock.holds("Player.Paused"):
            xbmc.executebuiltin("PlayerControl(Play)")
    HOME.clearProperty("kodyfin.scene.state")
    xbmc.executebuiltin("SetFocus({})".format(PILL))
