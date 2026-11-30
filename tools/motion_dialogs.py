"""Kodi's yes/no, OK and progress dialogs (DialogConfirm.xml) for tools/motion_probe.py, which copies this file into
the PC Kodi's profile and runs it there: RunScript(special://profile/kodyfin-dialogtest.py,<kind>), kind one of
warning (Kodi's own web server warning, #36632, never the setting itself), short, labels, ok or progress. Nothing
it asks changes anything: the answers are only logged."""
import sys
import time

import xbmc
import xbmcgui

kind = sys.argv[1] if len(sys.argv) > 1 else "warning"
dialog = xbmcgui.Dialog()
if kind == "warning":
    # Kodi's own warning as it enables the web server's remote control (#36632), never the setting itself
    answer = dialog.yesno("¡Advertencia!", xbmc.getLocalizedString(36632))
elif kind == "short":
    answer = dialog.yesno("Cerrar sesión", "¿Cerrar la sesión de Jellyfin en este dispositivo?")
elif kind == "labels":
    answer = dialog.yesno("Trakt", "¿Desconectar la cuenta de Trakt de Kodyfin?", nolabel="Cancelar",
                          yeslabel="Desconectar")
elif kind == "ok":
    answer = dialog.ok("Kodyfin", "Listo. Kodyfin ya tiene tu cuenta.")
elif kind == "progress":
    progress = xbmcgui.DialogProgress()
    progress.create("Conectar con Jellyfin", "Escribe este código en la app de Jellyfin del móvil.")
    for step in range(40):
        if progress.iscanceled():
            break
        progress.update(int(step * 2.5))
        time.sleep(0.25)
    progress.close()
    answer = None
else:
    answer = None
xbmc.log("kodyfin-dialogtest: {} -> {}".format(kind, answer), xbmc.LOGINFO)
