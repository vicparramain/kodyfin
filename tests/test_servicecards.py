"""The plugin's servicecards.py on the computer, with stand-ins for Kodi's modules: Seguir viendo's cards of
the household's other services come from the companion's file and Mis servicios, look like Kodyfin's (the
service's logo, the caption, the bar), open through the companion, and Ocultar keeps them out until the
app shows new activity. The stand-ins offer no call that takes Kodi's GUI lock (getCondVisibility,
xbmcgui.Window): Home's properties change only through builtins, as Kodi's main loop runs them."""

import importlib
import json
import sys
import time
import types
from pathlib import Path

import pytest

from kodyfin import apps, providers

PLUGIN = Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin"
NETFLIX, PRIME, ATRES = "com.netflix.ninja", "com.amazon.amazonvideo.livingroom", "com.atresmedia.atresplayertv"


class Kodi(object):
    """What the stand-ins were asked: builtins run (Home's properties apart), Home's properties, the settings."""

    def __init__(self):
        self.builtins, self.home, self.settings = [], {}, {}
        self.labels, self.picked = {}, None

    def run(self, command):
        """A builtin, as Kodi's main loop runs it, split as Kodi splits it: SetProperty and ClearProperty on
        Home change its properties."""
        from kodyfin import lockfree
        function, parameters = lockfree.split_builtin(command)
        if function == "setproperty" and parameters[2:] == ["home"]:
            self.home[parameters[0]] = parameters[1]
        elif function == "clearproperty" and parameters[1:] == ["home"]:
            self.home.pop(parameters[0], None)
        else:
            self.builtins.append(command)


@pytest.fixture
def kodi(tmp_path, monkeypatch):
    seen = Kodi()
    profile = tmp_path / "profile"
    profile.mkdir()

    class ListItem(object):
        def __init__(self, label="", label2="", path="", offscreen=False):
            self.label, self.label2, self.props = label, label2, {}

        def setProperty(self, key, value):
            self.props[key] = value

    class Dialog(object):
        def select(self, heading, entries, useDetails=False):
            seen.asked = (heading, [(entry.label, entry.label2, entry.props.get("icon")) for entry in entries],
                          dict(seen.home))
            return -1 if seen.picked is None else seen.picked

    class Addon(object):
        def __init__(self, addon_id=None):
            pass

        def getSetting(self, key):
            return seen.settings.get(key, "")

        def getSettingBool(self, key):
            return seen.settings.get(key, "true") == "true"

        def getLocalizedString(self, string_id):
            return {30940: "Seguir viendo en {name}", 30941: "OK la abre en {name}, donde la dejaste.",
                    30942: "Seguir en {name}", 30943: "Ocultar de Seguir viendo",
                    30944: "vuelve si sigues viéndola"}.get(string_id, "")

        def getAddonInfo(self, key):
            return str(profile) if key == "profile" else ""

    def module(name, **attributes):
        made = types.ModuleType(name)
        made.__dict__.update(attributes)
        monkeypatch.setitem(sys.modules, name, made)

    module("xbmc", LOGINFO=1, LOGWARNING=2, log=lambda message, level=1: None,
           executebuiltin=lambda command, wait=False: seen.run(command),
           getInfoLabel=lambda label: seen.labels.get(label, ""))
    module("xbmcgui", ListItem=ListItem, Dialog=Dialog)
    # Not the TV: the companion's folder is not there
    monkeypatch.setattr(apps, "COMPANION_FOLDER", str(tmp_path / "no companion"))
    module("xbmcplugin")
    module("xbmcaddon", Addon=Addon)
    module("xbmcvfs", translatePath=lambda path: path)
    monkeypatch.syspath_prepend(str(PLUGIN))
    for name in ("resources.lib.servicecards", "resources.lib.fastpage", "resources.lib.nolock", "resources.lib",
                 "resources"):
        monkeypatch.delitem(sys.modules, name, raising=False)
    servicecards = importlib.import_module("resources.lib.servicecards")
    return servicecards, seen, profile


def companion(profile, cards, apps_list=()):
    """The PC's stand-in for the companion's file (kodyfin.apps.DEV_FOLDER), as version 2 writes it."""
    folder = profile / apps.DEV_FOLDER
    folder.mkdir(exist_ok=True)
    (folder / apps.COMPANION_FILE).write_text(json.dumps({"version": 2, "apps": list(apps_list), "continue": cards}),
                                              encoding="utf-8")


def entry(title, package=NETFLIX, source="netflix", kind="continue", episode="", label="", progress=0, image="",
          last=1764600000000):
    return {"source": source, "package": package, "row": 7, "kind": kind, "title": title, "episode": episode,
            "label": label, "progress": progress, "image": image, "last": last}


def logos(profile):
    """watch.json with TMDb's logos of Netflix's and Prime Video's providers, as the service keeps them."""
    providers.merge(str(profile / providers.FILENAME), logos={8: "/netflix.jpg", 119: "/prime.jpg"})


def test_nothing_is_read_without_the_switch_the_file_a_card_or_a_service_on(kodi):
    servicecards, seen, profile = kodi
    assert servicecards.found(sys.modules["xbmcaddon"].Addon(), str(profile)) is None  # no file
    companion(profile, [entry("Doce lunas", kind="watchlist")])
    seen.settings["services"] = "netflix:1"
    assert servicecards.found(sys.modules["xbmcaddon"].Addon(), str(profile)) is None  # Mi lista's, not ours
    companion(profile, [entry("Sombras de Triana")])
    seen.settings["services"] = ""
    assert servicecards.found(sys.modules["xbmcaddon"].Addon(), str(profile)) is None  # the computer: none on
    seen.settings["services"] = "netflix:1"
    found = servicecards.found(sys.modules["xbmcaddon"].Addon(), str(profile))
    assert [card.title for card in found.kept([], {})] == ["Sombras de Triana"]
    seen.settings["continue_services"] = "false"  # Ajustes' Otros servicios en Seguir viendo, off
    assert servicecards.found(sys.modules["xbmcaddon"].Addon(), str(profile)) is None


def test_a_card_looks_like_kodyfins_with_its_services_logo(kodi, spanish):
    servicecards, seen, profile = kodi
    logos(profile)
    companion(profile, [entry("Sombras de Triana", episode="T1 E3 · La saeta", label="Quedan 38 min", progress=24,
                              image="https://occ.example/a.jpg"),
                        entry("Código Atlas", ATRES, ATRES, "next", "T2 E8", "Siguiente", image="content://x/1")],
              [{"package": ATRES, "label": "atresplayer"}])
    seen.settings["services"] = "netflix:1,atresplayer:1"
    addon = sys.modules["xbmcaddon"].Addon()
    found = servicecards.found(addon, str(profile))
    triana, atlas = found.kept(["Orilla Norte"], {})
    words = servicecards.words(addon)
    path, item, folder = servicecards.item(triana, found, spanish, words)
    assert path.startswith("plugin://plugin.video.kodyfin/?action=noop&card=") and folder is False
    shown = item.properties
    assert (shown["kind"], shown["source"], shown["marked"]) == ("service", "service", "true")
    assert shown["logo"] == "https://image.tmdb.org/t/p/w45/netflix.jpg"
    assert (shown["chip"], shown["remaining"], shown["meta"]) == ("T1 · E3", "quedan 38 min", "Serie · T1 E3 «La saeta»")
    assert shown["continuein"] == "Seguir viendo en Netflix"
    assert shown["plot"] == "OK la abre en Netflix, donde la dejaste."
    assert shown["titlemode"] == "none" and item.art["landscape"] == "https://occ.example/a.jpg"
    assert "fanart" not in item.art  # the hero keeps its tone: a card's picture, its title in it, came out huge
    assert item.tag.resume == (24.0, 100.0)  # ListItem.PercentPlayed: the bar
    assert shown["launch"] == apps.card_launch(triana)
    # Without a picture Kodi can open: the title over its tone, no bar for a next episode; no logo known
    _, item, _ = servicecards.item(atlas, found, spanish, words)
    assert (item.properties["titlemode"], item.properties["chip"], item.art) == ("text", "Siguiente · T2 E8", {})
    assert item.tag.resume is None and item.properties["logo"] == "" and item.properties["marked"] == ""
    assert item.properties["continuein"] == "Seguir viendo en atresplayer"


def test_the_long_press_opens_it_or_hides_it_until_new_activity(kodi, tmp_path, monkeypatch):
    servicecards, seen, profile = kodi
    card = apps.Card("netflix", NETFLIX, 7, "continue", "Sombras de Triana", "", "", 0.2, "", 1764600000000)
    key, marker = apps.hide_key(card)
    focused = {"service": "Netflix", "package": NETFLIX, "launch": apps.card_launch(card), "logo": "l.png",
               "continuein": "Seguir viendo en Netflix", "meta": "", "chip": "", "hidekey": key, "hidemark": marker,
               "title": "Sombras de Triana"}
    seen.picked = 0
    assert servicecards.menu(dict(focused))
    heading, options, header = seen.asked
    assert heading == "Sombras de Triana" and header["kodyfin.menu.eyebrow"] == "NETFLIX"
    assert header["kodyfin.menu.where"] == "Seguir viendo en Netflix" and header["kodyfin.menu.mark"] == "l.png"
    assert options == [("Seguir en Netflix", "", "open"), ("Ocultar de Seguir viendo", "vuelve si sigues viéndola",
                                                            "remove")]
    assert seen.builtins == ["NotifyAll(service.kodyfin,card.{})".format(NETFLIX)]  # the computer: nothing opens
    # The TV, with the companion's folder: it opens the app on the card
    (tmp_path / "companion").mkdir()
    monkeypatch.setattr(apps, "COMPANION_FOLDER", str(tmp_path / "companion"))
    seen.builtins = []
    servicecards.menu(dict(focused))
    assert seen.builtins == ["NotifyAll(service.kodyfin,card.{})".format(NETFLIX),
                             "StartAndroidActivity({})".format(apps.card_launch(card))]
    assert not [name for name in seen.home if name.startswith("kodyfin.menu")]
    # A title's commas, quotes and backslashes reach the property whole, quoted as Kodi quotes a parameter
    seen.picked = None
    servicecards.menu(dict(focused, meta='Serie · T1 E3 «Uno, dos" y \\tres»'))
    assert seen.asked[2]["kodyfin.menu.eyebrow"] == 'SERIE · T1 E3 «UNO, DOS" Y \\TRES»'
    # Ocultar: kept with Quitar de Seguir viendo's records, and the row listed again
    (profile / "hidden.json").write_text(json.dumps({"series": "e1:0"}), encoding="utf-8")
    seen.picked = 1
    before = time.time()
    servicecards.menu(dict(focused))
    assert json.loads((profile / "hidden.json").read_text(encoding="utf-8")) == {"series": "e1:0", key: marker}
    assert float(seen.home["kodyfin.refresh"]) >= before - 1
    assert not servicecards.menu()  # no service's card has the focus
    seen.labels.update({"System.CurrentControlId": "5000", "Container(5000).ListItem.Property(kind)": "service",
                        "Container(5000).ListItem.Label": "Sombras de Triana",
                        "Container(5000).ListItem.Property(service)": "Netflix"})
    assert servicecards.focused()["title"] == "Sombras de Triana"  # infolabels only: no GUI lock taken

def server_index(tmp_path, copies):
    """A server index holding these copies ((id, library, type, title, year), each its own title but those
    sharing an id's stem) and the libraries' names, as the service writes them."""
    from kodyfin import serverindex
    index = serverindex.ServerIndex(str(tmp_path / serverindex.FILENAME))
    with index.db:
        for item_id, library, item_type, title, year in copies:
            index.db.execute("INSERT INTO items (id, library, type, title, year, grp) VALUES (?, ?, ?, ?, ?, ?)",
                             (item_id, library, item_type, title, year, "group-" + item_id.split("-")[0]))
        for library, name in (("pelis", "Películas"), ("series", "Series"), ("estrenos", "Estrenos cine")):
            index.db.execute("INSERT INTO libraries (id, name, type, built, synced) VALUES (?, ?, 'Movie', '', '')",
                             (library, name))
    return index


def test_a_title_the_server_has_never_shows_as_a_services(kodi, tmp_path):
    servicecards, seen, profile = kodi
    companion(profile, [entry("El Último Verano", last=9), entry("Sombras de Triana", episode="T1 E3", last=8),
                        entry("Dune (2021)", last=7), entry("Matrix", last=6), entry("Cierzo", last=5),
                        entry("Estreno", last=4)])
    seen.settings["services"] = "netflix:1"
    addon = sys.modules["xbmcaddon"].Addon()
    # No index (the service has not built it yet): today's rule, Kodyfin's cards' titles alone
    found = servicecards.found(addon, str(profile))
    assert len(found.kept([], {})) == 6
    index = server_index(tmp_path, [
        ("verano-1", "pelis", "Movie", "El último verano", 2024), ("verano-2", "k4", "Movie", "El último verano", 2024),
        ("triana", "series", "Movie", "Sombras de Triana", 2024),  # the same title, a film: not the series
        ("dune84", "pelis", "Movie", "Dune", 1984), ("dune21", "pelis", "Movie", "Dune", 2021),
        ("matrix99", "pelis", "Movie", "Matrix", 1999), ("matrix21", "pelis", "Movie", "Matrix", 2021),
        ("estreno", "estrenos", "Movie", "Estreno", 2026)])  # only where Kodyfin never shows it
    try:
        assert found.without_server_titles(index) == 2
    finally:
        index.close()
    # The film in two libraries is one title: it goes. Dune (2021) is the one of that year: it goes. Matrix,
    # with no year, could be either: it stays, as do the series the server has only as a film, a title it
    # lacks and the one only its cinema library holds
    assert [card.title for card in found.kept([], {})] == ["Sombras de Triana", "Matrix", "Cierzo", "Estreno"]
