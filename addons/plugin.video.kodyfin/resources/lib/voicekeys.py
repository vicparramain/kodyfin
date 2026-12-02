"""Kodi's keyboard dialog in our voice mode (DialogKeyboard.xml, tools/skin_keyboard.py): the only way Kodi
offers to Android's speech to text. Buscar's mic (searchwindow.py) and Buscar una escena (scenequery.py) open
it with Window(Home).Property(kodyfin.keyboard.voice) set, and a thread of theirs runs confirm_heard while it
is up. Infolabels, builtins and one GetInfoBooleans a look: no GUI lock (nolock.py)."""

import xbmc

from resources.lib import nolock

QUIET = 15  # s: the voice dialog closes when it heard nothing and no key came for this long
KEYBOARD_DIALOG = 10103  # Kodi's keyboard dialog (DialogKeyboard.xml)


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin-voice: " + message, level)


def confirm_heard(initial):
    """While the keyboard dialog is in voice mode, confirm it as soon as its text changes: Kodi
    writes what Android heard into the text and leaves the dialog open. Usar el teclado ends
    the voice mode, and then the user confirms. Heard nothing and no key for QUIET seconds: the
    dialog closes, as the remote's Back only deletes characters there (Kodi's keymap).

    Kodi's speech to text says Escuchando… and what came of it in toasts of its own, which the skin
    hides (DialogNotification.xml) but cannot read out: neither can Python. Their order tells: Android
    says Escuchando… first, and a second toast with no text heard is an outcome (most often nothing
    understood), which goes to the dialog's hint (kodyfin.keyboard.heard). Each toast is closed at once,
    so the next one opens the toast window again and is seen."""
    monitor = xbmc.Monitor()
    active = "Window.IsActive({})".format(KEYBOARD_DIALOG)
    for _ in range(40):
        if nolock.holds(active) or monitor.waitForAbort(0.05):
            break
    toasts, shown = 0, False  # the toasts of this listening, and whether one shows now
    # Ten looks a second with no GUI lock (resources/lib/nolock.py): the conditions in one call, Home's
    # properties as Kodi holds them (the skin sets them), the writes as builtins
    while True:
        on, showing, quiet = nolock.each(active, "Window.IsVisible(notification)", "System.IdleTime({})".format(QUIET))
        if not (on and nolock.home_property("kodyfin.keyboard.voice")):
            break
        if nolock.home_property("kodyfin.keyboard.again"):  # Volver a escuchar: a new listening
            nolock.HOME.clearProperty("kodyfin.keyboard.again")
            toasts = 0
        if showing and not shown:
            toasts += 1
            xbmc.executebuiltin("Dialog.Close(notification,true)")
            if toasts == 1:  # Escuchando…
                nolock.HOME.clearProperty("kodyfin.keyboard.heard")
            else:
                nolock.HOME.setProperty("kodyfin.keyboard.heard", "nomatch")
                log("speech to text: nothing heard")
        shown = showing
        text = xbmc.getInfoLabel("Control.GetLabel(312).index(1)")
        if text.strip() and text != initial:
            xbmc.executebuiltin("SendClick({},300)".format(KEYBOARD_DIALOG))  # Hecho
            return
        if quiet:
            xbmc.executebuiltin("SendClick({},301)".format(KEYBOARD_DIALOG))  # Cancelar
            return
        if monitor.waitForAbort(0.1):
            return
