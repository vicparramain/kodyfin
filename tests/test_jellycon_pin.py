"""JellyCon pinned at its official 1.0.2 (CLAUDE.md): the one entry of the index repository.kodyfin's
second dir reads (pinned/jellycon.xml, which tools/build_repo.py publishes as it is), the setup
wizard's release, check_repo's offline view of it, and the wizard turning Jellyfin's own repository
off before it installs JellyCon, run with stand-ins for Kodi."""

import hashlib
import importlib.util
import json
import sqlite3
import sys
import types
import xml.etree.ElementTree as ET
from pathlib import Path

import kodicalls
import pytest

from kodyfin import wizard

ROOT = Path(__file__).resolve().parent.parent
PINNED = ROOT / "pinned" / "jellycon.xml"
REPOSITORY = ROOT / "addons" / "repository.kodyfin" / "addon.xml"
SETUP_LIB = ROOT / "addons" / "script.kodyfin.setup" / "resources" / "lib"
sys.path.insert(0, str(ROOT / "tools"))
import build_repo  # noqa: E402
import check_repo  # noqa: E402


def dirs():
    return [((folder.findtext("info") or "").strip(), (folder.findtext("datadir") or "").strip())
            for folder in ET.parse(REPOSITORY).getroot().iter("dir")]


def test_the_pin_is_the_wizards_release():
    entries = list(ET.parse(PINNED).getroot().iter("addon"))
    found = [(entry.get("id"), entry.get("version")) for entry in entries]
    assert found == [(wizard.JELLYCON, wizard.JELLYCON_VERSION)]
    # check_repo knows the zip of that release, to check it against Jellyfin's
    assert set(check_repo.PINNED_ZIPS[wizard.JELLYCON_VERSION]) == {"size", "md5", "sha256"}


def test_the_repository_reads_the_pin_and_never_jellyfins_whole_index():
    """Kodi installs the highest JellyCon any enabled repository offers: Jellyfin's own index lists
    every release up to 1.1.0, so it is no source of Kodyfin's repository; the pinned index is,
    over Jellyfin's server for the zip."""
    found = dirs()
    assert (check_repo.OUR_INDEX, "https://vicparramain.github.io/kodyfin/") in found
    assert [datadir for info, datadir in found if info == check_repo.PINNED_INDEX] == [
        "https://repo.jellyfin.org/releases/client/kodi"]
    assert not [info for info, _ in found if "jellyfin.org" in info]
    assert len(found) == 2
    assert check_repo.PINNED_INDEX == check_repo.OUR_INDEX.replace("addons.xml", build_repo.PINNED_INDEX)


def test_the_build_publishes_the_pin_as_it_is(tmp_path):
    assert build_repo.publish_pinned(tmp_path) == wizard.JELLYCON_VERSION
    published = (tmp_path / "jellycon" / "addons.xml").read_bytes()
    assert published == PINNED.read_bytes()
    assert (tmp_path / "jellycon" / "addons.xml.md5").read_text(encoding="utf-8") == hashlib.md5(published).hexdigest()


def test_a_pin_of_anything_but_jellycon_stops_the_build(tmp_path, monkeypatch):
    other = tmp_path / "other.xml"
    other.write_text('<addons><addon id="plugin.video.other" version="1.0.0"/></addons>', encoding="utf-8")
    monkeypatch.setattr(build_repo, "PINNED", other)
    with pytest.raises(SystemExit):
        build_repo.publish_pinned(tmp_path / "repo")


def test_check_repo_resolves_jellycon_from_the_pin_without_asking_anyone(monkeypatch):
    def no_network(url):
        raise AssertionError("fetched " + url)
    monkeypatch.setattr(check_repo, "fetch", no_network)
    sources = check_repo.other_sources()
    assert list(sources) == ["pinned"]
    assert [entry.get("version") for entry in sources["pinned"][wizard.JELLYCON]] == [wizard.JELLYCON_VERSION]
    official = {"script.module.requests": [ET.fromstring('<addon id="script.module.requests" version="2.31.0"/>')]}
    problems, where = check_repo.resolve("22 Piers", list(sources.items()) + [("Kodi's", official)], [wizard.JELLYCON])
    assert where[wizard.JELLYCON] == (wizard.JELLYCON_VERSION, "pinned")
    # Kodi's stand-in here holds one of JellyCon's modules: the others are missing, the pin found
    assert problems and all("plugin.video.jellycon needs" in problem for problem in problems)


def test_xml_compares_but_for_whitespace():
    one = ET.fromstring('<addon id="a" version="1"><requires>\n  <import addon="b"/>\n</requires></addon>')
    other = ET.fromstring('<addon id="a" version="1"><requires><import addon="b" /></requires></addon>')
    assert check_repo.same_xml(one, other)
    assert not check_repo.same_xml(one, ET.fromstring('<addon id="a" version="2"><requires><import addon="b"/>'
                                                      '</requires></addon>'))


def addons_database(folder, rows):
    """Kodi's add-on database as Kodi 21 and 22 write it (AddonDatabase.cpp's installed table), with
    these (add-on id, origin) rows."""
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / "Addons33.db"
    connection = sqlite3.connect(str(path))
    connection.execute("CREATE TABLE installed (id INTEGER PRIMARY KEY, addonID TEXT UNIQUE, enabled BOOLEAN, "
                       "installDate TEXT, lastUpdated TEXT, lastUsed TEXT, origin TEXT NOT NULL DEFAULT '', "
                       "disabledReason INTEGER NOT NULL DEFAULT 0)")
    connection.executemany("INSERT INTO installed (addonID, enabled, origin) VALUES (?, 1, ?)", rows)
    connection.commit()
    connection.close()
    return path


def test_an_addons_origin_is_read_from_kodis_addon_database(tmp_path):
    names = ["MyVideos131.db", "Addons27.db", "Addons33.db", "Addons.db", "Textures13.db"]
    assert wizard.addons_database(names) == "Addons33.db"
    assert wizard.addons_database(["MyVideos131.db"]) is None
    path = addons_database(tmp_path / "Database", [(wizard.JELLYCON, wizard.JELLYFIN_REPOSITORY),
                                                   ("plugin.video.other", "")])
    assert wizard.addon_origin(str(path), wizard.JELLYCON) == wizard.JELLYFIN_REPOSITORY
    assert wizard.addon_origin(str(path), "plugin.video.other") == ""  # files copied in
    assert wizard.addon_origin(str(path), "plugin.video.missing") is None
    assert wizard.addon_origin(str(tmp_path / "none.db"), wizard.JELLYCON) is None
    other = tmp_path / "other.db"
    sqlite3.connect(str(other)).close()
    assert wizard.addon_origin(str(other), wizard.JELLYCON) is None  # not Kodi's schema
    path.unlink()  # read only, and closed: nothing holds the file


# ----- the wizard (script.kodyfin.setup's resources/lib/jellycon.py) ------------------------------------

class FakeKodi(object):
    """Kodi as the wizard asks it: which add-ons it has, enabled or not, and each request."""

    def __init__(self):
        self.addons = {wizard.JELLYFIN_REPOSITORY: True}  # id -> enabled
        self.versions = {}
        self.sets = []
        self.refuse = False
        self.logged = []

    def condition(self, condition):
        prefix = "System.HasAddon("
        return condition.startswith(prefix) and condition[len(prefix):-1] in self.addons

    def rpc(self, text):
        request = json.loads(text)
        method, params = request["method"], request["params"]
        if method == "Addons.GetAddonDetails":
            if params["addonid"] not in self.addons:
                return json.dumps({"id": 1, "jsonrpc": "2.0", "error": {"code": -32602, "message": "Invalid params."}})
            addon = {"addonid": params["addonid"], "enabled": self.addons[params["addonid"]]}
            return json.dumps({"id": 1, "jsonrpc": "2.0", "result": {"addon": addon}})
        if method == "Addons.SetAddonEnabled":
            if self.refuse:
                return json.dumps({"id": 1, "jsonrpc": "2.0", "error": {"code": -32602, "message": "Invalid params."}})
            self.sets.append((params["addonid"], params["enabled"]))
            self.addons[params["addonid"]] = params["enabled"]
            return json.dumps({"id": 1, "jsonrpc": "2.0", "result": "OK"})
        raise AssertionError(method)


@pytest.fixture
def kodi(monkeypatch, tmp_path):
    fake = FakeKodi()
    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
    xbmc.log = lambda message, level=1: fake.logged.append((level, message))
    kodicalls.install(xbmc, {}, fake.condition, rpc=fake.rpc)
    xbmcaddon = types.ModuleType("xbmcaddon")

    class Addon(object):
        def __init__(self, addon_id=None):
            if addon_id not in fake.versions:
                raise RuntimeError("Unknown addon id '{}'.".format(addon_id))
            self.addon_id = addon_id

        def getAddonInfo(self, key):
            return fake.versions[self.addon_id] if key == "version" else ""
    xbmcaddon.Addon = Addon
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / path.replace("special://", ""))
    resources, lib = types.ModuleType("resources"), types.ModuleType("resources.lib")
    for name, module in (("xbmc", xbmc), ("xbmcaddon", xbmcaddon), ("xbmcvfs", xbmcvfs), ("resources", resources),
                         ("resources.lib", lib)):
        monkeypatch.setitem(sys.modules, name, module)
    kodicalls.load_nolock(monkeypatch, "script.kodyfin.setup", lib)
    for name in ("kodi", "jellycon"):
        spec = importlib.util.spec_from_file_location("resources.lib." + name, SETUP_LIB / (name + ".py"))
        module = importlib.util.module_from_spec(spec)
        monkeypatch.setitem(sys.modules, "resources.lib." + name, module)
        spec.loader.exec_module(module)
        setattr(lib, name, module)
    fake.jellycon = sys.modules["resources.lib.jellycon"]
    fake.databases = tmp_path / "database"  # special://database/, as translatePath above gives it
    return fake


def test_jellyfins_repository_is_turned_off_before_jellycon_installs(kodi):
    assert kodi.jellycon.hold_jellyfin_repository()
    assert kodi.sets == [(wizard.JELLYFIN_REPOSITORY, False)]
    assert any(wizard.JELLYFIN_REPOSITORY in message and wizard.JELLYCON_VERSION in message
               for _, message in kodi.logged)
    # Asked again (Probar otra vez), it is off already: nothing more, and nothing to say
    assert not kodi.jellycon.hold_jellyfin_repository()
    assert len(kodi.sets) == 1


def test_a_device_without_jellyfins_repository_or_with_it_off_is_left_alone(kodi):
    kodi.addons = {}
    assert not kodi.jellycon.hold_jellyfin_repository()
    kodi.addons = {wizard.JELLYFIN_REPOSITORY: False}
    assert not kodi.jellycon.hold_jellyfin_repository()
    assert kodi.sets == []


def test_a_refused_turn_off_says_nothing_was_done(kodi):
    kodi.refuse = True
    assert not kodi.jellycon.hold_jellyfin_repository()
    assert kodi.addons[wizard.JELLYFIN_REPOSITORY] is True


def test_a_jellycon_other_than_the_pin_is_logged_and_left(kodi):
    kodi.versions[wizard.JELLYCON] = "1.1.0+py3"
    assert kodi.jellycon.check_version() == "1.1.0+py3"
    assert [level for level, message in kodi.logged if "1.1.0+py3" in message] == [2]
    kodi.logged.clear()
    kodi.versions[wizard.JELLYCON] = wizard.JELLYCON_VERSION
    assert kodi.jellycon.check_version() == wizard.JELLYCON_VERSION
    assert kodi.logged == []


def test_a_jellycon_from_jellyfins_repository_stops_updating_from_it(kodi):
    """A device that had JellyCon from Jellyfin's own repository before Kodyfin: Kodi would update it
    from there, so the wizard turns that repository off too, with the same line."""
    kodi.addons[wizard.JELLYCON] = True
    kodi.versions[wizard.JELLYCON] = "1.1.0+py3"
    addons_database(kodi.databases, [(wizard.JELLYCON, wizard.JELLYFIN_REPOSITORY)])
    assert kodi.jellycon.hold_jellyfin_repository()
    assert kodi.sets == [(wizard.JELLYFIN_REPOSITORY, False)]
    assert any("no longer updates" in message and "1.1.0+py3" in message for _, message in kodi.logged)


def test_a_jellycon_from_kodyfins_repository_leaves_jellyfins_alone(kodi):
    kodi.addons[wizard.JELLYCON] = True
    kodi.versions[wizard.JELLYCON] = wizard.JELLYCON_VERSION
    addons_database(kodi.databases, [(wizard.JELLYCON, "repository.kodyfin")])
    assert not kodi.jellycon.hold_jellyfin_repository()
    assert kodi.sets == [] and kodi.addons[wizard.JELLYFIN_REPOSITORY] is True


def test_a_jellycon_whose_origin_cannot_be_read_changes_nothing(kodi):
    kodi.addons[wizard.JELLYCON] = True
    kodi.versions[wizard.JELLYCON] = "1.1.0+py3"
    assert not kodi.jellycon.hold_jellyfin_repository()  # no database folder at all
    kodi.databases.mkdir()
    sqlite3.connect(str(kodi.databases / "Addons33.db")).close()
    assert not kodi.jellycon.hold_jellyfin_repository()  # a database without Kodi's tables
    assert kodi.sets == []
