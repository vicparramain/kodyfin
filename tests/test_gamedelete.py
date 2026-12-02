"""kodyfin.gamedelete: deleting a game from Juegos takes every file of it and nothing else, never outside
Juegos' systems' folders. Every game and file name here is invented."""

import json
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "addons", "script.module.kodyfin", "lib"))

from kodyfin import gamedelete, games  # noqa: E402


def write(path, data=b"x"):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return path


def entry(key, path, system, variants=()):
    return {"key": key, "system": system, "path": str(path), "variants": [[str(p), label] for p, label in variants]}


def names(paths, root):
    return sorted(os.path.relpath(path, root).replace("\\", "/") for path in paths)


def test_a_rom_alone_and_nothing_beside_it(tmp_path):
    root = tmp_path / "Juegos"
    rom = write(root / "NES" / "Faro de Estano (Europe).nes", b"x" * 300)
    write(root / "NES" / "Isla Bruma (Europe).nes")
    found = gamedelete.plan(str(root), entry("nes:faro", rom, "nes"))
    assert names(found.files, root) == ["NES/Faro de Estano (Europe).nes"] and not found.folders
    assert found.size == 300


def test_a_cue_with_its_tracks_and_an_image_of_its_name(tmp_path):
    root = tmp_path / "Juegos"
    folder = root / "PlayStation"
    write(folder / "Rally Cumbre (Track 1).bin", b"a" * 10)
    write(folder / "Rally Cumbre (Track 2).bin", b"b" * 20)
    cue = write(folder / "Rally Cumbre.cue", b'FILE "Rally Cumbre (Track 1).bin" BINARY\n  TRACK 01 MODE2/2352\n'
                                             b'FILE "Rally Cumbre (Track 2).bin" BINARY\n  TRACK 02 AUDIO\n')
    write(folder / "Rally Cumbre.bin", b"c")  # an image of the sheet's name, which it stands for
    write(folder / "Otro (Track 1).bin")  # another game's track
    found = gamedelete.plan(str(root), entry("ps1:rally", cue, "ps1"))
    assert names(found.files, root) == ["PlayStation/Rally Cumbre (Track 1).bin", "PlayStation/Rally Cumbre (Track 2).bin",
                                        "PlayStation/Rally Cumbre.bin", "PlayStation/Rally Cumbre.cue"]


def test_an_m3u_with_its_discs_and_their_tracks(tmp_path):
    root = tmp_path / "Juegos"
    folder = root / "PlayStation"
    for disc in (1, 2):
        write(folder / "discs" / "Brujas (Disc {}).bin".format(disc), b"d" * 5)
        write(folder / "discs" / "Brujas (Disc {}).cue".format(disc),
              'FILE "Brujas (Disc {}).bin" BINARY\n  TRACK 01 MODE2/2352\n'.format(disc).encode())
    playlist = write(folder / "Brujas.m3u", b"discs/Brujas (Disc 1).cue\ndiscs/Brujas (Disc 2).cue\n")
    found = gamedelete.plan(str(root), entry("ps1:brujas", playlist, "ps1"))
    assert names(found.files, root) == ["PlayStation/Brujas.m3u", "PlayStation/discs/Brujas (Disc 1).bin",
                                        "PlayStation/discs/Brujas (Disc 1).cue", "PlayStation/discs/Brujas (Disc 2).bin",
                                        "PlayStation/discs/Brujas (Disc 2).cue"]
    freed, failed = gamedelete.apply(str(root), found)
    assert not failed and freed == found.size
    assert not (folder / "discs").exists() and folder.is_dir()  # its emptied folder goes, the system's stays


def test_never_outside_juegos_systems_folders(tmp_path):
    root = tmp_path / "Juegos"
    outside = write(tmp_path / "Documentos" / "importante.bin", b"keep")
    own = write(root / ".kodyfin" / "titles.json", b"{}")
    loose = write(root / "suelto.nes", b"keep")  # Juegos' top level: the intake's, not a game yet
    cue = write(root / "PlayStation" / "Trampa.cue", b'FILE "../../Documentos/importante.bin" BINARY\n'
                                                     b'  TRACK 01 MODE1/2352\n')
    found = gamedelete.plan(str(root), entry("ps1:trampa", cue, "ps1"))
    assert names(found.files, root) == ["PlayStation/Trampa.cue"]
    for path in (outside, own, loose, tmp_path / "Documentos"):
        assert gamedelete.plan(str(root), entry("x:y", path, "nes")).files == []
        assert not gamedelete.system_folder(str(root), str(path))
    assert not gamedelete.system_folder(str(root), str(root)) and not gamedelete.system_folder(str(root), str(root / "NES"))
    # A plan made by hand with a path outside is refused as it is applied
    freed, failed = gamedelete.apply(str(root), gamedelete.Plan([str(outside)], [str(tmp_path / "Documentos")], [], 0))
    assert freed == 0 and len(failed) == 2 and outside.exists()


def test_a_scummvm_game_is_its_folder_but_never_its_systems(tmp_path):
    root = tmp_path / "Juegos"
    game = write(root / "ScummVM" / "Torre Nimbo" / "torre.scummvm", b"torre")
    write(root / "ScummVM" / "Torre Nimbo" / "DATA.001", b"y" * 100)
    other = write(root / "ScummVM" / "Pico Pirata" / "pico.scummvm", b"pico")
    loose = write(root / "ScummVM" / "suelto.scummvm", b"suelto")
    listed = [entry("scummvm:torre", game, "scummvm"), entry("scummvm:pico", other, "scummvm"),
              entry("scummvm:suelto", loose, "scummvm")]
    found = gamedelete.plan(str(root), listed[0], listed)
    assert names(found.folders, root) == ["ScummVM/Torre Nimbo"] and not found.files and found.size == 105
    gamedelete.apply(str(root), found)
    assert not (root / "ScummVM" / "Torre Nimbo").exists() and other.exists() and loose.exists()
    assert names(gamedelete.plan(str(root), listed[2], listed).files, root) == ["ScummVM/suelto.scummvm"]
    assert gamedelete.plan(str(root), listed[2], listed).folders == []


def test_an_engines_folder_of_two_games_keeps_the_other(tmp_path):
    root = tmp_path / "Juegos"
    one = write(root / "Doom" / "Libre" / "libre1.wad", b"IWAD" + bytes(10))
    two = write(root / "Doom" / "Libre" / "libre2.wad", b"IWAD" + bytes(10))
    write(root / "Doom" / "Libre" / "LEEME.txt")
    listed = [entry("doom:libre1", one, "doom"), entry("doom:libre2", two, "doom")]
    found = gamedelete.plan(str(root), listed[0], listed)
    assert names(found.files, root) == ["Doom/Libre/libre1.wad"] and not found.folders
    gamedelete.apply(str(root), found)
    assert two.exists() and (root / "Doom" / "Libre" / "LEEME.txt").exists()


def test_quakes_game_folder_past_its_id1(tmp_path):
    root = tmp_path / "Juegos"
    pak = write(root / "Quake" / "Mision" / "id1" / "pak0.pak", b"PACK")
    write(root / "Quake" / "Mision" / "id1" / "config.cfg")
    found = gamedelete.plan(str(root), entry("quake:mision", pak, "quake"))
    assert names(found.folders, root) == ["Quake/Mision"]


def test_every_version_goes(tmp_path):
    root = tmp_path / "Juegos"
    europe = write(root / "Super Nintendo" / "Faro (Europe).sfc")
    usa = write(root / "Super Nintendo" / "Faro (USA).sfc")
    found = gamedelete.plan(str(root), entry("snes:faro", europe, "snes", variants=[(europe, "Europe"), (usa, "USA")]))
    assert names(found.files, root) == ["Super Nintendo/Faro (Europe).sfc", "Super Nintendo/Faro (USA).sfc"]


def test_copies_waiting_for_the_intake_go_too(tmp_path):
    root = tmp_path / "Juegos"
    download = tmp_path / "Download"
    rom = write(root / "Game Boy" / "Cueva Clara (World).gb", b"g" * 64)
    same = write(root / "Cueva Clara (World).gb", b"g" * 64)  # left at the top: its name was taken
    sent = write(download / "Cueva Clara (World).gb", b"g" * 64)
    other_size = write(download / "sub" / "Cueva Clara (World).gb", b"g" * 10)
    unrelated = write(download / "foto.jpg", b"jpg")
    boxes = [(str(root), 2, True), (str(download), 2, False)]
    found = gamedelete.plan(str(root), entry("gb:cueva", rom, "gb"), boxes=boxes)
    assert sorted(found.leftovers) == sorted([str(same), str(sent)])
    gamedelete.apply(str(root), found)
    assert not rom.exists() and not same.exists() and not sent.exists()
    assert other_size.exists() and unrelated.exists()


def test_kodis_saves_by_name_and_crc(tmp_path):
    saves = tmp_path / "games"
    path = str(tmp_path / "Juegos" / "NES" / "Faro (Europe).nes")
    mine = saves / "Faro (Europe).nes_{:08x}".format(games.kodi_crc(games.save_key(path)))
    mine.mkdir(parents=True)
    other = saves / "Faro (Europe).nes_{:08x}".format(games.kodi_crc("otra/ruta/Faro (Europe).nes"))
    other.mkdir()
    (saves / "Isla.nes_{:08x}".format(games.kodi_crc(games.save_key(path)))).mkdir()  # another name, same sum
    assert gamedelete.save_folders(str(saves), [path]) == [str(mine)]


def test_the_index_forgets_the_game(tmp_path):
    index = tmp_path / "games.json"
    index.write_text(json.dumps({"games": [{"key": "nes:a"}, {"key": "nes:b"}], "root": "x"}), encoding="utf-8")
    assert gamedelete.forget(str(index), "nes:a")
    assert json.loads(index.read_text(encoding="utf-8"))["games"] == [{"key": "nes:b"}]
    assert not gamedelete.forget(str(index), "nes:a")


def test_sizes_as_the_household_reads_them():
    assert gamedelete.size_text(262160) == "0,3 MB"
    assert gamedelete.size_text(48 * 1000 ** 2) == "48 MB"
    assert gamedelete.size_text(1234 * 1000 ** 2) == "1,2 GB"
    assert gamedelete.size_text(0) == "0,0 MB"
