"""The player's Temporizador, from the OSD (RunScript(plugin.video.kodyfin,sleeptimer)): our select with
Al terminar este episodio (or esta película), 15, 30, 60 and 90 minutos and Desactivar, the one armed
marked; the choice goes to the service, which holds the timer (NotifyAll(service.kodyfin,sleep.<choice>),
kodyfin.sleeptimer). Nothing here pauses the video."""

import xbmc
import xbmcaddon
import xbmcgui

from kodyfin import sleeptimer

STRINGS = {"title": 31020, "episode": 31021, "film": 31022, "minutes": 31023, "off": 31024}


def options(string, episode):
    """[(choice, label)] in the menu's order."""
    end = string(STRINGS["episode"] if episode else STRINGS["film"])
    return ([("end", end)] + [(value, string(STRINGS["minutes"]).format(value)) for value in ("15", "30", "60", "90")]
            + [("off", string(STRINGS["off"]))])


def armed(left, end):
    """The choice marked: the service's moon (kodyfin.np.sleepleft, "23 min") and its end switch."""
    if end:
        return "end"
    minutes = left.split(" ")[0]
    if not minutes.isdigit():
        return "off"
    return next((value for value in ("15", "30", "60", "90") if int(minutes) <= int(value)), "90")


def run():
    string = xbmcaddon.Addon().getLocalizedString
    episode = xbmc.getInfoLabel("Window(Home).Property(kodyfin.np.kind)") == "episode"
    choices = options(string, episode)
    current = armed(xbmc.getInfoLabel("Window(Home).Property(kodyfin.np.sleepleft)"),
                    bool(xbmc.getInfoLabel("Window(Home).Property(kodyfin.np.sleep)")))
    keys = [choice for choice, _ in choices]
    picked = xbmcgui.Dialog().select(string(STRINGS["title"]), [label for _, label in choices],
                                     preselect=keys.index(current))
    if picked >= 0 and keys[picked] in sleeptimer.CHOICES:
        xbmc.executebuiltin("NotifyAll(service.kodyfin,sleep.{})".format(keys[picked]))
