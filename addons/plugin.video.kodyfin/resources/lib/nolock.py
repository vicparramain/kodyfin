"""Window(Home)'s properties and Kodi's conditions without the GUI lock (kodyfin.lockfree says why): HOME
stands in for xbmcgui.Window(10000), reading through infolabels and writing through SetProperty and
ClearProperty, which Kodi runs in order before any window or dialog this call opens after them; a name this
call wrote reads as written. holds() and each() ask XBMC.GetInfoBooleans. Nothing here imports json or re
until a condition is asked: the apps row loads this on every Inicio."""

import xbmc

from kodyfin import lockfree

HOME = lockfree.Home(lambda command: xbmc.executebuiltin(command), lambda label: xbmc.getInfoLabel(label))


def each(*conditions):
    """[whether each condition holds], asked in one call, as getCondVisibility would answer each now."""
    return lockfree.booleans_answer(conditions, xbmc.executeJSONRPC(lockfree.booleans_request(conditions)))


def holds(condition):
    return each(condition)[0]
