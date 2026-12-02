"""kodyfin.gamedats: Juegos' games known by their CRC in libretro's database, whatever their files are
called. Every game, name, dump and CRC here is invented."""

import gzip
import json
import os
import sys
import zipfile
import zlib

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "addons", "script.module.kodyfin", "lib"))

from kodyfin import gamedats, games  # noqa: E402

RED = b"invented dump: faro de estano, edicion roja"
BLUE = b"invented dump: isla bruma"
PINK = b"invented dump: never in any dat"
GBC_ONLY = b"invented dump: a colour game in a Game Boy folder"


def crc(data):
    return "{:08X}".format(zlib.crc32(data))


def dat(*games_):
    """A clrmamepro dat as libretro-database keeps them: (game name, [(rom name, CRC)])."""
    text = 'clrmamepro (\n\tname "Invented - Console"\n\tdescription "Invented - Console"\n)\n\n'
    for name, roms in games_:
        text += 'game (\n\tname "{}"\n\tregion "Europe"\n'.format(name)
        for rom, value in roms:
            text += '\trom ( name "{}" size 1024 crc {} md5 00 sha1 00 )\n'.format(rom, value)
        text += ")\n"
    return text


GBA_DAT = dat(("Faro de Estano - Edicion Roja (Spain)", [("Faro de Estano - Edicion Roja (Spain).gba", crc(RED))]),
              ("Isla Bruma (World)", [("Isla Bruma (World) (Aftermarket) (Unl).gba", crc(BLUE))]))


def test_a_dat_names_each_dump_by_its_own_file_name():
    table = gamedats.parse_dat(GBA_DAT + dat(("Vacio (World)", [("Vacio (World).gba", "00000000")])))
    assert table == {crc(RED): "Faro de Estano - Edicion Roja (Spain)",
                     crc(BLUE): "Isla Bruma (World) (Aftermarket) (Unl)"}  # the thumbnails follow the rom's name
    assert "Invented - Console" not in table.values()  # the header is no game
    shared = dat(("Gato Cartero (USA, Europe) (Virtual Console)", [("Gato Cartero (USA, Europe) (Virtual Console).gb",
                                                                   "c0ffee11")]),
                 ("Gato Cartero (USA, Europe)", [("Gato Cartero (USA, Europe).gb", "C0FFEE11")]),
                 ("Gato Cartero (USA, Europe) (Beta)", [("Gato Cartero (USA, Europe) (Beta).gb", "C0FFEE11")]))
    assert gamedats.parse_dat(shared) == {"C0FFEE11": "Gato Cartero (USA, Europe)"}  # one CRC, its best name


def test_redump_names_a_disc_by_its_first_track():
    text = dat(("Pico Pirata (Europe) (Disc 1)", [("Pico Pirata (Europe) (Disc 1) (Track 1).bin", "AAAA0001"),
                                                  ("Pico Pirata (Europe) (Disc 1) (Track 2).bin", "AAAA0002")]))
    assert gamedats.parse_dat(text, gamedats.REDUMP) == {"AAAA0001": "Pico Pirata (Europe) (Disc 1)"}


def test_what_a_files_crc_is_of(tmp_path):
    folder = tmp_path / "PlayStation"
    folder.mkdir()
    (folder / "Pico (Track 1).bin").write_bytes(b"data")
    (folder / "Pico.cue").write_text('FILE "Pico (Track 1).bin" BINARY\n  TRACK 01 MODE2/2352\n')
    (folder / "Pico.m3u").write_text("Pico.cue\n")
    track = str(folder / "Pico (Track 1).bin")
    assert gamedats.source_of(str(folder / "Pico.cue"), "ps1") == ("file", track)
    assert gamedats.source_of(str(folder / "Pico.m3u"), "ps1") == ("file", track)
    for name, system in (("Pico.chd", "ps1"), ("Pico.pbp", "ps1"), ("Pico.iso", "ps1"), ("set.7z", "arcade"),
                         ("set.zip", "arcade"), ("doom.wad", "doom")):
        assert gamedats.source_of(str(folder / name), system) is None
    assert gamedats.source_of("/j/GBA/x.zip", "gba") == ("zip", "/j/GBA/x.zip")
    assert gamedats.source_of("/j/GBA/x.gba", "gba") == ("file", "/j/GBA/x.gba")


def test_headers_give_a_second_crc(tmp_path, monkeypatch):
    monkeypatch.setattr(gamedats, "CHUNK", 7)  # bands smaller than a header
    body = bytes(range(256)) * 8
    nes = tmp_path / "x.nes"
    nes.write_bytes(b"NES\x1a" + bytes(12) + body)
    snes = tmp_path / "x.smc"
    snes.write_bytes(bytes(512) + body)
    plain = tmp_path / "x.gba"
    plain.write_bytes(body)
    identifier = gamedats.Identifier(str(tmp_path), str(tmp_path), get=None)
    for path, system, alt in ((nes, "nes", crc(body)), (snes, "snes", crc(body)), (plain, "gba", "")):
        stat = (path.stat().st_size, int(path.stat().st_mtime))
        assert identifier.hash_file(str(path), system, stat) == (crc(path.read_bytes()), alt)
    packed = tmp_path / "x.zip"
    with zipfile.ZipFile(packed, "w") as archive:
        archive.writestr("x.nes", b"NES\x1a" + bytes(12) + body)
    assert gamedats.zip_crcs(str(packed), "nes") == (crc(b"NES\x1a" + bytes(12) + body), crc(body))


def test_a_stopped_hash_resumes_where_it_left(tmp_path, monkeypatch):
    monkeypatch.setattr(gamedats, "CHUNK", 4)
    path = tmp_path / "x.gba"
    path.write_bytes(BLUE)
    stat = (path.stat().st_size, int(path.stat().st_mtime))
    calls = []
    identifier = gamedats.Identifier(str(tmp_path), str(tmp_path), get=None,
                                     between=lambda: calls.append(1) or len(calls) == 3)
    with pytest.raises(gamedats.Stopped):
        identifier.hash_file(str(path), "gba", stat)
    assert identifier.partial[str(path)][2].offset == 8
    assert identifier.hash_file(str(path), "gba", stat) == (crc(BLUE), "")
    assert not identifier.partial


class Web(object):
    """libretro-database's dats as GitHub serves them: gzip, an ETag, 304 for an unchanged one."""

    def __init__(self, dats):
        self.dats, self.asked, self.status = dict(dats), [], None

    def get(self, url, headers=None):
        self.asked.append((url, dict(headers or {})))
        if self.status:
            return self.status, {}, b""
        for name, text in self.dats.items():
            if url == gamedats.url_of(gamedats.NO_INTRO, name):
                etag = 'W/"{:08x}"'.format(zlib.crc32(text.encode()))
                if (headers or {}).get("If-None-Match") == etag:
                    return 304, {"ETag": etag}, b""
                return 200, {"Content-Encoding": "gzip", "ETag": etag}, gzip.compress(text.encode())
        return 404, {}, b""


class Clock(object):
    def __init__(self):
        self.now = 2 * 10 ** 9

    def __call__(self):
        return self.now


def library(tmp_path, files):
    root = tmp_path / "Juegos"
    for relative, data in files.items():
        path = root.joinpath(*relative.split("/"))
        path.parent.mkdir(parents=True, exist_ok=True)
        if relative.endswith(".zip"):
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr(os.path.basename(relative)[:-4] + ".gba", data)
        else:
            path.write_bytes(data)
    return str(root)


def identifier(root, web, clock):
    return gamedats.Identifier(os.path.join(root, games.META), root, web.get, now=clock)


def test_a_renamed_game_takes_its_official_name(tmp_path):
    """The household's Spanish name for a zip; its CRC, in the zip's own directory, is the database's
    Spanish dump: its title, its tags and its key follow, and only the dat was asked for."""
    root = library(tmp_path, {"Game Boy Advance/Faro Rojo.zip": RED, "Game Boy Advance/otro.gba": BLUE})
    web, clock = Web({"Nintendo - Game Boy Advance": GBA_DAT}), Clock()
    found = identifier(root, web, clock)
    assert found.run(gamedats.listed(games.make_index(root)))
    assert found.named
    assert [url for url, _ in web.asked] == [gamedats.url_of(gamedats.NO_INTRO, "Nintendo - Game Boy Advance")]
    assert web.asked[0][1].get("Accept-Encoding") == "gzip"
    assert not any("Faro" in url or "otro" in url or crc(RED) in url for url, _ in web.asked)  # nothing of theirs
    index = games.make_index(root)
    red, blue = sorted(index["games"], key=lambda game: game["title"])
    assert red["title"] == "Faro de Estano: Edicion Roja" and red["key"] == "gba:farodeestanoedicionroja"
    assert red["name"] == "Faro de Estano - Edicion Roja (Spain)" and red["dat"] == "Nintendo - Game Boy Advance"
    assert red["aka"] == ["gba:farorojo"]
    assert blue["title"] == "Isla Bruma" and blue["aka"] == ["gba:otro"]
    # Nothing more to do, nothing asked again
    assert not found.step(gamedats.listed(index)) and len(web.asked) == 1
    kept = json.load(open(os.path.join(root, games.META, games.FINGERPRINTS), encoding="utf-8"))
    assert kept["files"]["Game Boy Advance/Faro Rojo.zip"]["crc"] == crc(RED)


def test_a_dat_is_asked_again_a_week_later_only_for_a_game_it_lacks(tmp_path):
    root = library(tmp_path, {"Game Boy Advance/Faro Rojo.zip": RED, "Game Boy Advance/rosa.gba": PINK})
    web, clock = Web({"Nintendo - Game Boy Advance": GBA_DAT}), Clock()
    found = identifier(root, web, clock)
    listed = gamedats.listed(games.make_index(root))
    assert found.run(listed) and len(web.asked) == 1
    clock.now += 3 * 86400
    assert not found.step(listed) and len(web.asked) == 1
    clock.now += 5 * 86400
    found.named = False
    assert found.run(listed) and len(web.asked) == 2
    assert web.asked[1][1].get("If-None-Match")  # its ETag: unchanged, nothing read
    assert not found.named
    # The database lists it now: found at the next week's ask
    web.dats["Nintendo - Game Boy Advance"] = GBA_DAT + dat(("Rosa (Europe)", [("Rosa (Europe).gba", crc(PINK))]))
    clock.now += 8 * 86400
    assert found.run(listed) and found.named
    assert games.read_names(root)[os.path.join(root, "Game Boy Advance", "rosa.gba")] == \
        ("Rosa (Europe)", "Nintendo - Game Boy Advance")
    # Every game known: no dat is asked again, however old
    clock.now += 60 * 86400
    assert found.run(listed) and len(web.asked) == 3


def test_a_systems_second_dat_only_for_a_game_its_first_lacks(tmp_path):
    root = library(tmp_path, {"Game Boy/faro.gb": RED})
    web = Web({"Nintendo - Game Boy": dat(("Faro (Europe)", [("Faro (Europe).gb", crc(RED))])),
               "Nintendo - Game Boy Color": dat(("Color (Europe)", [("Color (Europe).gbc", crc(GBC_ONLY))]))})
    clock = Clock()
    found = identifier(root, web, clock)
    assert found.run(gamedats.listed(games.make_index(root)))
    assert [url for url, _ in web.asked] == [gamedats.url_of(gamedats.NO_INTRO, "Nintendo - Game Boy")]
    (tmp_path / "Juegos" / "Game Boy" / "color.gb").write_bytes(GBC_ONLY)
    assert found.run(gamedats.listed(games.make_index(root)))
    assert web.asked[-1][0] == gamedats.url_of(gamedats.NO_INTRO, "Nintendo - Game Boy Color")
    color = [game for game in games.make_index(root)["games"] if game["path"].endswith("color.gb")][0]
    assert color["title"] == "Color" and color["dat"] == "Nintendo - Game Boy Color"


def test_another_dump_under_the_same_name_loses_the_old_name(tmp_path):
    root = library(tmp_path, {"Game Boy Advance/juego.gba": RED})
    web, clock = Web({"Nintendo - Game Boy Advance": GBA_DAT}), Clock()
    found = identifier(root, web, clock)
    assert found.run(gamedats.listed(games.make_index(root)))
    path = tmp_path / "Juegos" / "Game Boy Advance" / "juego.gba"
    path.write_bytes(PINK)
    os.utime(path, (clock.now, clock.now))
    found.named = False
    assert found.run(gamedats.listed(games.make_index(root)))
    assert found.named and games.read_names(root) == {}
    assert games.make_index(root)["games"][0]["title"] == "Juego"


def test_github_out_of_reach_or_without_the_dat(tmp_path):
    root = library(tmp_path, {"Game Boy Advance/juego.gba": RED})
    web, clock = Web({}), Clock()
    found = identifier(root, web, clock)
    listed = gamedats.listed(games.make_index(root))
    web.status = 503
    assert found.step(listed)  # its fingerprint first
    with pytest.raises(gamedats.Unreachable):
        found.step(listed)
    web.status = None  # GitHub answers, without that dat: nothing to look in for a week
    assert found.run(listed) and len(web.asked) == 2
    clock.now += 86400
    assert not found.step(listed) and len(web.asked) == 2


def test_a_stop_before_a_request_asks_nothing(tmp_path):
    root = library(tmp_path, {"Game Boy Advance/juego.gba": RED})
    web, clock = Web({"Nintendo - Game Boy Advance": GBA_DAT}), Clock()
    found = gamedats.Identifier(os.path.join(root, games.META), root, web.get, pause=lambda: True, now=clock)
    listed = gamedats.listed(games.make_index(root))
    assert found.step(listed)
    with pytest.raises(gamedats.Stopped):
        found.step(listed)
    assert not web.asked


def test_marks_follow_a_game_its_fingerprint_named():
    index = {"games": [{"key": "gba:farodeestanoedicionroja", "aka": ["gba:farorojo"]}, {"key": "gba:otro"}]}
    played = {"gba:farorojo": 100, "gba:otro": 50}
    assert games.carry_marks(index, played)
    assert played == {"gba:farodeestanoedicionroja": 100, "gba:otro": 50}
    assert not games.carry_marks(index, played)


def test_each_dat_is_one_of_its_systems_picture_repositories():
    """A dat's name is its thumbnails' repository's, which the pictures look in first."""
    from kodyfin import gamecovers
    for system, dats in gamedats.DATS.items():
        assert games.BY_KEY[system].status in (games.PLAYS, games.BIOS), system
        for folder, name in dats:
            assert folder in (gamedats.NO_INTRO, gamedats.REDUMP)
            assert name in gamecovers.REPOS[system], (system, name)
    for system in ("nes", "snes", "n64", "gb", "gbc", "gba", "md", "sms", "gg", "pce", "ps1"):
        assert system in gamedats.DATS
