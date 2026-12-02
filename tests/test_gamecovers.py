"""kodyfin.gamecovers: Juegos' pictures from libretro's thumbnails, matched by name, never a wrong game's.
Every game and picture name here is invented."""

import io
import json
import os
import sys

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "addons", "script.module.kodyfin", "lib"))

from kodyfin import gamecovers, games, pngscale  # noqa: E402

LISTED = gamecovers.Listing([
    "Faro de Estano (Europe)", "Faro de Estano (USA)", "Faro de Estano (Japan)", "Faro de Estano (Europe) (Beta)",
    "Faro de Estano 2 (Europe)", "Isla Bruma (USA, Europe)", "Isla Bruma (Japan)",
    "Legend of Nimbo, The - Torre del Viento (Europe)", "Brujas del Paramo (Europe) (Demo)",
    "Brujas del Paramo (Europe) (Rev 1)", "Brujas del Paramo (Europe)", "Ola Fantasma_ Segunda Marea (World)",
    "Gato Cartero (2019-02-04)(Polo)[Build 1320]", "Gato Cartero (2018-06-03)(Polo)[Build 1074]",
    "Pico Pirata (De)", "Pico Pirata (En)", "Pico Pirata (Es)", "Rally Cumbre (Germany)",
])


def test_the_files_own_name_first():
    assert gamecovers.best(LISTED, "Faro de Estano (Japan)") == "Faro de Estano (Japan)"


def test_libretros_substitutions():
    assert gamecovers.picture_name("Ola Fantasma: Segunda Marea (World)") == "Ola Fantasma_ Segunda Marea (World)"
    assert gamecovers.best(LISTED, "Ola Fantasma: Segunda Marea (World)") == "Ola Fantasma_ Segunda Marea (World)"
    assert gamecovers.best(LISTED, "ola_fantasma_segunda_marea") == "Ola Fantasma_ Segunda Marea (World)"


def test_a_title_takes_its_closest_version():
    assert gamecovers.best(LISTED, "Faro de Estano (U) [!]") == "Faro de Estano (USA)"
    assert gamecovers.best(LISTED, "faro de estano") == "Faro de Estano (Europe)"  # Spain's or Europe's first
    assert gamecovers.best(LISTED, "Isla Bruma (E)") == "Isla Bruma (USA, Europe)"
    assert gamecovers.best(LISTED, "Isla Bruma (J)") == "Isla Bruma (Japan)"
    assert gamecovers.best(LISTED, "Torre", "The Legend of Nimbo: Torre del Viento") == \
        "Legend of Nimbo, The - Torre del Viento (Europe)"


def test_never_another_game():
    assert gamecovers.best(LISTED, "Faro de Estano 3 (Europe)") is None
    assert gamecovers.best(LISTED, "Faro") is None
    assert gamecovers.best(LISTED, "Isla") is None
    assert gamecovers.best(gamecovers.Listing([]), "Faro de Estano (Europe)") is None


def test_no_beta_nor_demo_unless_it_is_one():
    assert gamecovers.best(LISTED, "brujas del paramo") == "Brujas del Paramo (Europe) (Rev 1)"
    assert gamecovers.best(LISTED, "Faro de Estano (Europe) (Beta)") == "Faro de Estano (Europe) (Beta)"


def test_the_latest_build_and_the_households_language():
    assert gamecovers.best(LISTED, "gatocartero") == "Gato Cartero (2019-02-04)(Polo)[Build 1320]"
    assert gamecovers.best(LISTED, "x", "Pico Pirata") == "Pico Pirata (Es)"
    # Another region alone is still that game's box
    assert gamecovers.best(LISTED, "Rally Cumbre (USA)") == "Rally Cumbre (Germany)"


def test_listings_round_trip():
    lines = LISTED.lines()
    again = gamecovers.Listing.from_lines(io.StringIO(lines))
    assert again.names == LISTED.names
    assert gamecovers.best(again, "Isla Bruma (E)") == "Isla Bruma (USA, Europe)"
    tree = {"tree": [{"path": "A (Europe).png", "type": "blob"}, {"path": "sub", "type": "tree"},
                     {"path": "notes.txt", "type": "blob"}, {"path": "B (USA).PNG", "type": "blob"}]}
    assert gamecovers.tree_names(tree) == ["A (Europe)", "B (USA)"]
    top = {"tree": [{"path": "Named_Boxarts", "type": "tree", "sha": "abc"}]}
    assert gamecovers.folder_tree(top, "Named_Boxarts") == "abc" and gamecovers.folder_tree(top, "Named_Snaps") is None


def test_shapes_and_files():
    assert gamecovers.SHAPES[gamecovers.shape_of("snes")] == 414
    assert gamecovers.shape_of("arcade") == "screen" and gamecovers.shape_of("unknown") == "nes"
    assert gamecovers.repo_name("Sega - Mega Drive - Genesis") == "Sega_-_Mega_Drive_-_Genesis"
    paths = gamecovers.files_of("/j", "snes:farodeestano")
    assert paths["box"].replace("\\", "/") == "/j/.kodyfin/covers/snes/farodeestano.box.png"
    assert gamecovers.slug("arcade:set:rallyc")[1] == "set-rallyc"


def png(width, height):
    return pngscale.write(width, height, 3, [bytes(width * 3)] * height)


class Web(object):
    """GitHub as the fetcher sees it: one repository with a box and a shot of one game."""

    def __init__(self, files):
        self.files, self.asked = files, []

    def get(self, url):
        self.asked.append(url)
        for part, (status, body) in self.files.items():
            if url.endswith(part):
                return status, {}, body
        return 404, {}, b""


def tree(names):
    return json.dumps({"tree": [{"path": name + ".png", "type": "blob"} for name in names]}).encode()


def test_fetches_a_games_pictures(tmp_path):
    top = json.dumps({"tree": [{"path": "Named_Boxarts", "type": "tree", "sha": "box1"},
                               {"path": "Named_Snaps", "type": "tree", "sha": "snap1"}]}).encode()
    web = Web({"/git/trees/HEAD": (200, top), "/git/trees/box1": (200, tree(["Faro de Estano (Europe)", "Otro Juego (Europe)"])),
               "Named_Boxarts/Faro%20de%20Estano%20%28Europe%29.png": (200, png(600, 420)),
               # The shot is a link in the repository: its text names the picture it stands for
               "Named_Snaps/Faro%20de%20Estano%20%28Europe%29.png": (200, b"Faro de Estano (USA).png"),
               "Named_Snaps/Faro%20de%20Estano%20%28USA%29.png": (200, png(256, 224))})
    fetcher = gamecovers.Fetcher(str(tmp_path), web.get)
    entry = fetcher.game("snes:farodeestano", "snes", "faro de estano", "Faro de Estaño")
    assert entry["name"] == "Faro de Estano (Europe)" and entry["box"] and entry["shot"] and entry["hero"]
    paths = gamecovers.files_of(str(tmp_path), "snes:farodeestano")
    assert pngscale.size(open(paths["box"], "rb").read(32)) == (440, 308)
    assert pngscale.size(open(paths["hero"], "rb").read(32)) == (256 * 5, 224 * 5)
    assert not any("thumbnails.libretro.com" in url for url in web.asked)
    # The listing is kept: a second game of the system asks GitHub's API nothing (its pictures, gone
    # from the repository since, leave it with none)
    asked = len(web.asked)
    fetcher = gamecovers.Fetcher(str(tmp_path), web.get)
    entry = fetcher.game("snes:otro", "snes", "otro juego", "Otro Juego")
    assert entry["name"] == "Otro Juego (Europe)" and not (entry["box"] or entry["shot"] or entry["hero"])
    assert not any("/git/trees/" in url for url in web.asked[asked:])


def test_arcade_cards_show_their_screen(tmp_path):
    top = json.dumps({"tree": [{"path": "Named_Boxarts", "type": "tree", "sha": "b"}]}).encode()
    web = Web({"/git/trees/HEAD": (200, top), "/git/trees/b": (200, tree(["Meteoro 99 (World)"])),
               "Named_Titles/Meteoro%2099%20%28World%29.png": (200, png(320, 240)),
               "Named_Boxarts/Meteoro%2099%20%28World%29.png": (200, png(300, 500))})
    entry = gamecovers.Fetcher(str(tmp_path), web.get).game("arcade:set:met99", "arcade", "Meteoro 99 (World)", "")
    box = open(gamecovers.files_of(str(tmp_path), "arcade:set:met99")["box"], "rb").read(32)
    assert entry["box"] and pngscale.size(box) == (320, 240)  # its title screen at 4:3, not the flyer
    assert not any("Named_Boxarts/Meteoro" in url for url in web.asked)


def test_limits_and_stops(tmp_path):
    web = Web({"/git/trees/HEAD": (403, b"")})
    with pytest.raises(gamecovers.Unreachable):
        gamecovers.Fetcher(str(tmp_path), web.get).game("nes:x", "nes", "X (Europe)", "X")
    with pytest.raises(gamecovers.Stopped):
        gamecovers.Fetcher(str(tmp_path), web.get, pause=lambda: True).game("nes:x", "nes", "X (Europe)", "X")


def test_what_is_due():
    index = {"games": [{"key": "nes:faro", "system": "nes", "path": "/j/NES/Faro (Europe).nes", "title": "Faro"},
                       {"key": "psp:x", "system": "psp", "path": "/j/PSP/x.iso", "title": "X"}]}
    now = 10 ** 9
    assert gamecovers.wanted(index, {}, now=now, installed=lambda core: False) == [
        ("nes:faro", "nes", "Faro (Europe)", "Faro", None)]
    assert gamecovers.wanted(index, {"nes:faro": {"box": True, "at": 0}}, now=now, installed=lambda core: False) == []
    looked = {"nes:faro": {"box": False, "shot": False, "at": now - 86400}}
    assert gamecovers.wanted(index, looked, now=now, installed=lambda core: False) == []
    looked["nes:faro"]["at"] = now - (gamecovers.RETRY_DAYS + 1) * 86400
    assert len(gamecovers.wanted(index, looked, now=now, installed=lambda core: False)) == 1
    standalone = gamecovers.wanted({}, {}, now=now, installed=lambda core: core == "game.libretro.dinothawr")
    assert standalone == [("standalone:game.libretro.dinothawr", "standalone", "Dinothawr", "Dinothawr", None)]


def test_the_databases_name_and_its_repository_first():
    """A game its fingerprint named (kodyfin.gamedats) is looked for by its dump's name, in its dat's
    repository first, and again at once when an earlier look by its file's name found nothing."""
    index = {"games": [{"key": "gbc:farodeestano", "system": "gbc", "path": "/j/Game Boy Color/faro.gbc",
                        "title": "Faro de Estano", "name": "Faro de Estano (Spain)", "dat": "Nintendo - Game Boy"}]}
    now = 10 ** 9
    assert gamecovers.wanted(index, {}, now=now, installed=lambda core: False) == [
        ("gbc:farodeestano", "gbc", "Faro de Estano (Spain)", "Faro de Estano", "Nintendo - Game Boy")]
    in_vain = {"gbc:farodeestano": {"box": False, "shot": False, "at": now - 60, "by": "faro"}}
    assert len(gamecovers.wanted(index, in_vain, now=now, installed=lambda core: False)) == 1
    in_vain["gbc:farodeestano"]["by"] = "Faro de Estano (Spain)"
    assert gamecovers.wanted(index, in_vain, now=now, installed=lambda core: False) == []
    assert gamecovers.repos_for("gbc:x", "gbc", "Nintendo - Game Boy") == ("Nintendo - Game Boy",
                                                                           "Nintendo - Game Boy Color")
    assert gamecovers.repos_for("gbc:x", "gbc", "Nintendo - Wii") == gamecovers.REPOS["gbc"]


def test_art_comes_from_the_state_alone():
    state = {"nes:faro": {"box": True, "shot": False, "hero": True, "v": 7}}
    art, version = gamecovers.art_of("/j", "nes:faro", state)
    assert sorted(art) == ["box", "hero"] and version == 7
    assert gamecovers.art_of("/j", "nes:otro", state) == ({}, None)


def test_every_listed_system_has_its_repositories():
    for entry in games.SYSTEMS:
        if entry.status == games.PLAYS and entry.key not in ("pico8",):
            assert entry.key in gamecovers.REPOS, entry.key
    for game in games.STANDALONE:
        assert game.core in gamecovers.STANDALONE_REPOS or game.core == "game.libretro.2048"
