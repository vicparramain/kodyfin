"""Window(Home)'s properties and Kodi's conditions without the GUI lock (kodyfin.lockfree says why: every
getCondVisibility, xbmcgui.Window and property call of a thread that looks often made Kodi's main loop
sleep, or wait, as it drew). HOME stands in for xbmcgui.Window(10000): reads through infolabels, writes
through SetProperty and ClearProperty, and what the service wrote reads back until Kodi has run it (the
mark, kodyfin.service.landed). holds() and each() ask XBMC.GetInfoBooleans."""

import time

import xbmc

from kodyfin import lockfree

HOME = lockfree.Home(lambda command: xbmc.executebuiltin(command), lambda label: xbmc.getInfoLabel(label),
                     mark="kodyfin.service.landed", token="{:x}".format(int(time.time() * 1000)))


def each(*conditions):
    """[whether each condition holds], asked in one call, as getCondVisibility would answer each now."""
    return lockfree.booleans_answer(conditions, xbmc.executeJSONRPC(lockfree.booleans_request(conditions)))


def holds(condition):
    return each(condition)[0]
