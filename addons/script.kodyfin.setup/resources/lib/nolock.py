"""Kodi's conditions without the GUI lock (kodyfin.lockfree says why: a getCondVisibility makes Kodi's main
loop sleep in every frame one waits, and xbmcgui.getCurrentWindowId waits for the frame being drawn). The
wizard's loops look many times a second, as its service does while a new device starts: holds() and each()
ask XBMC.GetInfoBooleans, which Kodi answers in getCondVisibility's context. The wizard's own window
properties and Home's stay xbmcgui.Window's (Kodi's dialogs and the skin's reloads follow them)."""

import xbmc

from kodyfin import lockfree


def each(*conditions):
    """[whether each condition holds], asked in one call, as getCondVisibility would answer each now."""
    return lockfree.booleans_answer(conditions, xbmc.executeJSONRPC(lockfree.booleans_request(conditions)))


def holds(condition):
    return each(condition)[0]


def home_property(name):
    """Window(Home)'s property through an infolabel: what Kodi holds now, written by this script (whose
    xbmcgui.Window writes at once) or another (the plugin's, through builtins Kodi has run)."""
    return xbmc.getInfoLabel(lockfree.property_label(name))


def window_active(window_id):
    """Whether this window is the one on show (Kodi's Window.IsActive: a window, not a dialog, so it is
    xbmcgui.getCurrentWindowId() == window_id). No id yet: False, as Window.IsActive(0) would read Home's."""
    return bool(window_id) and holds("Window.IsActive({})".format(int(window_id)))
