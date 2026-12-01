"""Seguir viendo's cards of the household's other services (boards L17, L18 and L25; spec: Seguir viendo,
Other services): what the companion APK read of Android's Watch Next (kodyfin.apps), merged with Kodyfin's
own cards by last activity in the router's ?row=continue (kodyfin.rows.by_activity).

- Read while the server answers the row's requests (found): the companion's file and, only when one of its
  cards could show, the plugin's watch.json (Mis servicios: the TV's apps and TMDb's logos). No request.
- Listed (item) as Kodyfin's cards are drawn (Includes.xml's CardBody): the app's picture, its service's
  official logo where Kodyfin's K. goes, its bar and its caption; for the hero, "Seguir viendo en Netflix"
  over the title (L18, Home.xml) and what OK does.
- OK opens it from the skin (Rows.xml: StartAndroidActivity with the card's launch, the companion opening
  the app on it), the service told first (NotifyAll(service.kodyfin,card.<package>)): no Python in between.
  On a computer nothing opens, and the service logs it.
- Its long press (default.py, without the router, as an app tile's): Seguir en Netflix, and Ocultar de
  Seguir viendo, kept on this device until the app shows new activity there (kodyfin.apps.hide_key), with
  Quitar de Seguir viendo's records (the router's hidden.json).
- No call that takes Kodi's GUI lock (getCondVisibility, a window's properties through xbmcgui.Window):
  Kodi's main loop waits for each, which held the TV at 10 frames a second when polled. Infolabels and
  builtins (SetProperty, which Kodi's main loop runs in order) instead.
"""

import json
import os
import time
import urllib.parse

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from kodyfin import apps

PLUGIN = "plugin.video.kodyfin"
BASE = "plugin://{}/".format(PLUGIN)
CONTINUE_LIST = 5000  # Home's Seguir viendo
# Ajustes › Aplicaciones' Otros servicios en Seguir viendo (on by default)
SETTING = "continue_services"
HIDDEN = "hidden.json"  # the router's HIDDEN: Quitar de Seguir viendo's records, and Ocultar's
REFRESH = "kodyfin.refresh"  # in Seguir viendo's path (Rows.xml): a new value lists it again
# The plugin's strings: the hero's line and what OK does, the menu's lines and its eyebrow
CONTINUE_IN, OPENS_HINT, OPEN_IN, HIDE, HIDE_NOTE = range(30940, 30945)
DEFAULTS = {CONTINUE_IN: "Continue watching on {name}", OPENS_HINT: "OK opens it in {name}, where you left it.",
            OPEN_IN: "Continue on {name}", HIDE: "Hide from Continue watching", HIDE_NOTE: "back when you watch more"}


def log(message, level=xbmc.LOGINFO):
    xbmc.log("kodyfin: services in Seguir viendo: " + message, level)


def profile(addon=None):
    return xbmcvfs.translatePath((addon or xbmcaddon.Addon(PLUGIN)).getAddonInfo("profile"))


def words(addon):
    """{string id: text} of this module's strings, English where the language has none."""
    return {string_id: addon.getLocalizedString(string_id) or text for string_id, text in DEFAULTS.items()}


# ----- the row ---------------------------------------------------------------------------------

class Found(object):
    """What found() read: the cards that could show (continue and next), the apps' names, the services of
    Mis servicios that are on, and TMDb's logos of their providers."""

    def __init__(self, cards, labels, services, logos):
        self.cards, self.labels, self.services, self.logos = cards, labels, services, logos or {}

    def kept(self, shown_titles, hidden):
        """The cards to merge: Mis servicios' latest, less the titles Jellyfin's cards show (Jellyfin wins)
        and those hidden here (kodyfin.apps.service_cards)."""
        return apps.service_cards(self.cards, self.services, shown_titles, self.labels, hidden)

    def without_server_titles(self, index):
        """Less the cards of titles the server has (the user's rule: a title Jellyfin has never shows as a
        service's), as the server index finds them for certain (kodyfin.apps.server_has: the same title,
        type and, when the card gives one, year, one title only, outside the libraries Kodyfin never
        shows). One query for every card. Returns how many went."""
        from kodyfin import rows
        patterns = [apps.like_pattern(card.title) for card in self.cards]
        copies = index.titles_like(patterns)
        hidden = index.library_ids(rows.HIDDEN_LIBRARIES)
        before = len(self.cards)
        self.cards = [card for card, pattern in zip(self.cards, patterns)
                      if not pattern or not apps.server_has(card, copies, hidden)]
        return before - len(self.cards)


def found(addon, folder):
    """The other services' cards that could show, or None: with Ajustes' switch off, without the
    companion's file or a card of Continue watching in it, or with none of Mis servicios on. Files only:
    the companion's, then (only for a card) watch.json. folder: the plugin's profile."""
    if not addon.getSettingBool(SETTING):
        return None
    cards, labels = apps.read_cards(apps.cards_folder(folder))
    cards = [card for card in cards if card.kind in apps.CONTINUE_KINDS]
    if not cards:
        return None
    from kodyfin import providers
    cache = providers.load(os.path.join(folder, providers.FILENAME))
    services = providers.chosen(providers.parse_choices(addon.getSetting("services")), providers.installed_of(cache))
    cards = [card for card in cards if apps.in_services(card, services, labels)]
    if not cards:
        return None
    return Found(cards, labels, services, providers.logos_of(cache))


def item(card, found_cards, localised, strings):
    """(path, Item, folder) of a service's card for the router's listing (fastpage.Item). Kodi keeps the
    focus on a card whose path it finds again as the row loads: each card's own path, its key."""
    from kodyfin import present, providers
    from resources.lib.fastpage import Item
    entry = apps.card_service(card, found_cards.labels)
    name = entry.name if entry else found_cards.labels.get(card.package) or card.package
    logo = providers.logo_url(providers.service_logo(entry, found_cards.logos)) if entry else ""
    shown = present.service_card(card, localised, name, plot=strings[OPENS_HINT].format(name=name))
    key, marker = apps.hide_key(card)
    listed = Item(card.title, offscreen=True)
    if card.image:
        # The app's picture on the card, cropped to it as Kodyfin's landscape art is, and behind the hero
        listed.setArt({"landscape": card.image, "thumb": card.image, "fanart": card.image})
    listed.setProperties({
        "kind": "service", "service": name, "package": card.package, "launch": apps.card_launch(card),
        # Where it is (L17, L25): its service's official logo where Kodyfin's cards have the K.
        "source": "service", "logo": logo, "marked": "true" if logo else "",
        "continuein": strings[CONTINUE_IN].format(name=name),
        "chip": shown.chip, "remaining": shown.remaining, "meta": shown.meta, "plot": shown.plot,
        # Its picture carries its title, as a thumb does; without one, the title over its tone
        "titlemode": "none" if card.image else "text", "titlesize": shown.title_size,
        "tone": present.tone({"Id": key}), "hidekey": key, "hidemark": marker,
        "activity": str(card.last),  # what the merge dated it by, in ms (Kodyfin's cards carry theirs)
    })
    tag = listed.getVideoInfoTag()
    tag.setTitle(card.title)
    tag.setMediaType("episode" if apps.episode_parts(card.episode) else "video")
    if shown.percent:
        tag.setResumePoint(shown.percent, 100)  # ListItem.PercentPlayed: the card's bar and the hero's
    listed.setProperty("IsPlayable", "false")
    return BASE + "?action=noop&card=" + urllib.parse.quote(key, safe=""), listed, False


# ----- opening and the long press ----------------------------------------------------------------

def open_card(package, launch):
    """Opens a card in its app as OK does (Rows.xml): the service hears of it first; the companion opens it,
    where it is (its folder on the TV: kodyfin.apps.COMPANION_FOLDER). On a computer nothing opens (the
    service logs it)."""
    xbmc.executebuiltin("NotifyAll(service.kodyfin,card.{})".format(package))
    if os.path.isdir(apps.COMPANION_FOLDER):
        xbmc.executebuiltin("StartAndroidActivity({})".format(launch))


FIELDS = ("service", "package", "launch", "logo", "continuein", "meta", "chip", "hidekey", "hidemark")


def focused():
    """The service's card with the focus on Inicio's Seguir viendo (Home's 5000, the one control of that id),
    its properties and title, or None."""
    if xbmc.getInfoLabel("System.CurrentControlId") != str(CONTINUE_LIST):
        return None
    source = "Container({}).ListItem.".format(CONTINUE_LIST)
    if xbmc.getInfoLabel(source + "Property(kind)") != "service":
        return None
    card = {name: xbmc.getInfoLabel(source + "Property({})".format(name)) for name in FIELDS}
    card["title"] = xbmc.getInfoLabel(source + "Label")
    return card


def home_property(name, value=None):
    """Window(Home)'s property set (or cleared, value None) by a builtin, which Kodi's main loop runs in turn
    (before a dialog opened after it): quoted, so a title's commas stay in the value."""
    if value is None:
        xbmc.executebuiltin("ClearProperty({},home)".format(name))
    else:
        xbmc.executebuiltin('SetProperty({},"{}",home)'.format(name, value.replace('"', "\u201d").replace("\\", "/")))


def ask(heading, options, eyebrow="", where="", mark=""):
    """Our item menu's dialog (DialogSelect.xml in its detailed form, as the router's ask): its eyebrow,
    the line of where it is after the service's logo, the options (label, icon, value). The index
    picked, or None."""
    header = {"eyebrow": eyebrow, "where": where, "mark": mark if where else ""}
    for name, value in header.items():
        home_property("kodyfin.menu." + name, value)
    home_property("kodyfin.menu", "true")
    entries = []
    for label, icon, value in options:
        entry = xbmcgui.ListItem(label, value, offscreen=True)
        entry.setProperty("icon", icon)
        entries.append(entry)
    try:
        choice = xbmcgui.Dialog().select(heading, entries, useDetails=True)
    finally:
        for name in list(header) + [""]:
            home_property("kodyfin.menu" + ("." + name if name else ""))
    return None if choice < 0 else choice


def menu(card=None):
    """The long press of OK on a service's card: Seguir en Netflix (as OK), and Ocultar de Seguir viendo,
    on this device until the app shows new activity. Returns whether a card had the focus."""
    card = card or focused()
    if not card:
        return False
    strings = words(xbmcaddon.Addon(PLUGIN))
    options = [(strings[OPEN_IN].format(name=card["service"]), "open", ""),
               (strings[HIDE], "remove", strings[HIDE_NOTE])]
    # The item menu's line over the title, in capitals ("SERIE · T1 E3 «LA SAETA»"), else the service's name
    eyebrow = (card["meta"] or card["service"]).upper()
    picked = ask(card["title"], options, eyebrow=eyebrow, where=card["continuein"], mark=card["logo"])
    if picked == 0:
        open_card(card["package"], card["launch"])
    elif picked == 1:
        hide(card["hidekey"], card["hidemark"])
    return True


def hide(key, marker):
    """Ocultar de Seguir viendo: kept with Quitar de Seguir viendo's records, and the row listed again."""
    from kodyfin import rows
    if not key:
        return
    path = os.path.join(profile(), HIDDEN)
    try:
        with open(path, encoding="utf-8") as stored:
            hidden = json.load(stored)
    except (OSError, ValueError):
        hidden = {}
    hidden = rows.hidden_with(hidden if isinstance(hidden, dict) else {}, key, marker)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(hidden, stored)
    os.replace(temporary, path)
    home_property(REFRESH, "{:.3f}".format(time.time()))
    log("{} hidden".format(key))
