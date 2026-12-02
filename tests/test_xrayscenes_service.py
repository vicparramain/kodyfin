"""¿Quién es este? and Buscar una escena, service.kodyfin's side (resources/lib/xrayscenes.py), on the recaps'
stand-ins for Kodi and the server (test_recaps_service.py): the invented episode plays, its dialogue is kept by
the recaps' one fetch, and a press asks for the rest. Gemini is never asked: its requests are stood in for."""

import importlib.util
import sys
import types
from pathlib import Path

import pytest
from test_recaps_service import kodi, play  # noqa: F401 (kodi is a fixture)
from test_xray import PEOPLE

from kodyfin import ai, scenes, xray

LOOKUPS = Path(__file__).resolve().parent.parent / "addons" / "service.kodyfin" / "resources" / "lib" / "xrayscenes.py"
MOMENT = 1830  # Tomás named a moment ago, Inés six minutes before


@pytest.fixture
def lookups(kodi, monkeypatch):  # noqa: F811
    lib = sys.modules["resources.lib"]
    monkeypatch.setitem(sys.modules, "resources.lib.recaps", kodi.module)
    monkeypatch.setattr(lib, "recaps", kodi.module, raising=False)
    spec = importlib.util.spec_from_file_location("xrayscenes_under_test", LOOKUPS)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.threading = kodi.module.threading  # threads that run as they start
    kodi.recaps.lookups = module.XrayScenes(kodi.recaps)
    builtins, seeks = [], []
    xbmc = sys.modules["xbmc"]
    install = xbmc.executebuiltin

    def builtin(command, wait=False):
        builtins.append(command)
        install(command)
    xbmc.executebuiltin = builtin
    xbmc.Monitor = lambda: types.SimpleNamespace(waitForAbort=lambda seconds: False)
    xbmc.Player.seekTime = lambda self, seconds: seeks.append(seconds)
    xbmc.Player.pause = lambda self: seeks.append("pause")
    server = type(kodi.server)
    item = server.item
    monkeypatch.setattr(server, "item", lambda self, item_id: dict(item(self, item_id), People=PEOPLE))
    kodi.server.image_url = lambda owner, kind, tag, **size: "photo/{}".format(owner)
    kodi.builtins, kodi.seeks, kodi.gemini = builtins, seeks, []

    def described(client, data):
        assert ai.TURN.locked()
        kodi.gemini.append(data)
        answer = ai.Answer({}, {"prompt": 900, "output": 60}, 0.8, 1, "gemini-3.5-flash-lite")
        if "characters" in data:
            return {1: "Oye la radio sin corriente.", 2: "Lee la nota de su padre."}, 0, answer
        return [18], answer
    monkeypatch.setattr(xray, "ask", described)
    monkeypatch.setattr(scenes, "ask", described)
    return kodi


def kept_dialogue(kodi):
    play(kodi, at=MOMENT)
    kodi.position += 50  # the recaps' fetch, PREFETCH seconds into the playback
    kodi.recaps.tick(kodi.player)
    kodi.position = MOMENT


def press(kodi, name):
    kodi.recaps.on_notification("service.kodyfin", "Other." + name, "")


def test_the_top_row_shows_what_the_file_allows(lookups):
    play(lookups, at=MOMENT)
    assert lookups.home["kodyfin.xray.on"] == "1" and lookups.home["kodyfin.scene.on"] == "1"
    lookups.playing = False
    lookups.recaps.tick(lookups.player)
    assert "kodyfin.xray.on" not in lookups.home and "kodyfin.scene.on" not in lookups.home


def test_who_is_this_names_the_characters_around_and_what_is_known(lookups):
    kept_dialogue(lookups)
    press(lookups, "xray")
    home = lookups.home
    assert home["kodyfin.xray.state"] == "ready" and home["kodyfin.xray.span"] == "Hasta el minuto 30"
    assert (home["kodyfin.xray.1.name"], home["kodyfin.xray.1.actor"], home["kodyfin.xray.1.photo"]) == (
        "Tomás Arrieta", "Daniel Grau", "photo/xr-person-1")
    assert home["kodyfin.xray.1.text"] == "Oye la radio sin corriente." and home["kodyfin.xray.ai"] == "1"
    assert home["kodyfin.xray.2.name"] == "Inés Salgado" and "kodyfin.xray.2.photo" not in home
    assert home["kodyfin.xray.2.initials"] == "IS" and "kodyfin.xray.3.name" not in home
    sent = lookups.gemini[0]
    assert "marcos" in sent["unsaid"] and "Y aun así se enciende." not in sent["text"]
    # Pressed again within the same quarter minute: nothing is asked again; the series' cast was asked once
    press(lookups, "xray")
    assert len(lookups.gemini) == 1 and home["kodyfin.xray.state"] == "ready"
    lookups.position += 60
    press(lookups, "xray")
    assert len(lookups.gemini) == 2 and lookups.server.asked.count(("item", "series-orilla")) == 1


def test_without_a_key_the_characters_show_alone(lookups):
    lookups.key = ""
    kept_dialogue(lookups)
    lookups.recaps.playing.has_text = True  # its dialogue kept from before the key went
    press(lookups, "xray")
    home = lookups.home
    assert home["kodyfin.xray.state"] == "ready" and home["kodyfin.xray.1.name"] == "Tomás Arrieta"
    assert "kodyfin.xray.1.text" not in home and "kodyfin.xray.ai" not in home
    assert home["kodyfin.xray.note"] == "Añade una clave de Gemini en Ajustes › Cuentas." and not lookups.gemini


def test_a_quote_is_found_without_asking_and_ok_jumps_there(lookups):
    kept_dialogue(lookups)
    lookups.conditions["Control.HasFocus(9471)"] = True
    lookups.home["kodyfin.scene.query"] = "cuando dice «no respondas»"
    press(lookups, "scene")
    home = lookups.home
    assert home["kodyfin.scene.state"] == "ready" and home["kodyfin.scene.shown"] == "cuando dice «no respondas»"
    assert home["kodyfin.scene.1.line"] == "«No respondas.»" and home["kodyfin.scene.1.time"] == "21:08"
    assert home["kodyfin.scene.2.line"] == "«¿No respondas a quién?»" and "kodyfin.scene.3.line" not in home
    assert "kodyfin.scene.ai" not in home and not lookups.gemini and "SetFocus(9481)" in lookups.builtins
    lookups.conditions["Player.Paused"] = True
    press(lookups, "scene.1")
    assert lookups.seeks == [pytest.approx(1266.824), "pause"]


def test_a_description_asks_gemini_and_a_later_moment_says_so(lookups):
    kept_dialogue(lookups)
    lookups.position = 600
    lookups.home["kodyfin.scene.query"] = "cuando encuentran la nota del padre"
    press(lookups, "scene")
    home = lookups.home
    assert home["kodyfin.scene.state"] == "ready" and home["kodyfin.scene.ai"] == "1"
    assert home["kodyfin.scene.shown"] == "«cuando encuentran la nota del padre»"
    assert home["kodyfin.scene.1.line"] == "«Hay una nota pegada. Es la letra de mi padre.»"
    assert home["kodyfin.scene.1.time"] == "19:07 · #32823"
    assert lookups.gemini[0]["request"] == "cuando encuentran la nota del padre"
    lookups.key = ""
    home["kodyfin.scene.query"] = "la escena del restaurante"
    press(lookups, "scene")
    assert home["kodyfin.scene.state"] == "message" and home["kodyfin.scene.message"] == "#32822"
